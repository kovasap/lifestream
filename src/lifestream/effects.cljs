(ns lifestream.effects
  (:require [goog.object :as gobj]
            [lifestream.android-bridge :as android]
            [lifestream.google :as google]
            [lifestream.model :as model]
            [lifestream.storage :as storage]))

(defonce ^:private runtime
  (atom {:today-node nil
         :initial-scroll-done? false
         :debounce-timer nil
         :ideas-debounce-timer nil
         :habits-debounce-timer nil
         :refresh-timer nil
         :sync-in-flight? false
         :sync-pending? false
         :ideas-sync-in-flight? false
         :ideas-sync-pending? false
         :habits-sync-in-flight? false
         :habits-sync-pending? false
         :settings-sync-in-flight? false
         :settings-sync-pending? false
         :silent-refresh-in-flight? false
         :last-silent-fail-at 0
         :needs-gesture-refresh? false
         :gesture-refresh-tried? false}))

(def ^:private silent-refresh-cooldown-ms 60000)
(def ^:private refresh-lead-ms (* 5 60 1000))

(defn- token-expired-or-soon? [access-token expires-at margin-ms]
  (or (nil? access-token)
      (and (number? expires-at)
           (<= (- expires-at (.now js/Date)) margin-ms))))

(defn- clear-refresh-timer! []
  (when-let [t (:refresh-timer @runtime)]
    (js/clearTimeout t)
    (swap! runtime assoc :refresh-timer nil)))

(defn- schedule-token-refresh! [state-atom dispatch! expires-at]
  (clear-refresh-timer!)
  (when (number? expires-at)
    (let [delay-ms (max 10000 (- expires-at (.now js/Date) refresh-lead-ms))
          timer (js/setTimeout
                 (fn []
                   (swap! runtime assoc :refresh-timer nil)
                   (let [st @state-atom]
                     (when (and (= (:storage-mode st) :google)
                                (not (:android-mode? st))
                                (= (:auth-status st) :ready)
                                (not= (.-visibilityState js/document) "hidden"))
                       (dispatch! [[:auth/token-refresh-needed]]))))
                 delay-ms)]
      (swap! runtime assoc :refresh-timer timer))))

(defn- attempt-silent-refresh!
  [state-atom dispatch! {:keys [client-id hint force? on-refreshed on-failed]}]
  (let [st @state-atom
        cid (or client-id (:google-client-id st))
        eff-hint (or hint (:user-email st))
        now (.now js/Date)
        {:keys [silent-refresh-in-flight? last-silent-fail-at]} @runtime
        in-cooldown? (and (not force?)
                          (< (- now (or last-silent-fail-at 0)) silent-refresh-cooldown-ms))]
    (cond
      (or (nil? cid) (= "" cid))
      (when on-failed (on-failed))

      silent-refresh-in-flight?
      nil

      in-cooldown?
      (when on-failed (on-failed))

      :else
      (do
        (swap! runtime assoc :silent-refresh-in-flight? true)
        (google/silent-refresh!
         {:client-id cid
          :hint eff-hint
          :on-success (fn [token-info]
                        (swap! runtime assoc
                               :silent-refresh-in-flight? false
                               :last-silent-fail-at 0
                               :needs-gesture-refresh? false
                               :gesture-refresh-tried? false)
                        (dispatch! [[:auth/google-token-received
                                     (cond-> token-info
                                       on-refreshed (assoc :skip-reload? true))]])
                        (when on-refreshed (on-refreshed token-info)))
          :on-error (fn [err]
                      (let [popup-blocked? (= (:type err) :popup-blocked)
                            cur @state-atom
                            still-valid? (not (token-expired-or-soon?
                                               (:access-token cur)
                                               (:token-expires-at cur)
                                               60000))]
                        (swap! runtime assoc
                               :silent-refresh-in-flight? false
                               :last-silent-fail-at (.now js/Date)
                               :needs-gesture-refresh? popup-blocked?)
                        (dispatch! [[:auth/silent-refresh-failed
                                     {:token-still-valid? still-valid?
                                      :popup-blocked? popup-blocked?}]])
                        (when on-failed (on-failed))))})))))

(defn reset-gesture-refresh!
  "Allows one fresh automatic silent refresh on the next user gesture after wake/focus/online."
  []
  (swap! runtime assoc :gesture-refresh-tried? false))

(defn maybe-refresh-on-user-gesture!
  "Synchronously triggers a non-interactive silent refresh (prompt='none' + hint) inside a
   direct user gesture (pointerdown/keydown) when the Google session is expired or expiring.
   Running synchronously inside transient user activation lets browsers permit the
   auto-closing OAuth check even when background popups are blocked."
  [state-atom dispatch!]
  (when-let [st @state-atom]
    (let [{:keys [silent-refresh-in-flight? gesture-refresh-tried?]} @runtime]
      (when (and (= (:storage-mode st) :google)
                 (not (:android-mode? st))
                 (= (:auth-status st) :ready)
                 (not (:offline? st))
                 (or (:token-expired? st)
                     (token-expired-or-soon? (:access-token st) (:token-expires-at st) 30000))
                 (not silent-refresh-in-flight?)
                 (not gesture-refresh-tried?))
        (swap! runtime assoc
               :gesture-refresh-tried? true
               :needs-gesture-refresh? false)
        (attempt-silent-refresh! state-atom dispatch! {:force? true})))))

(defn- inline-entry-textarea? [node]
  (boolean (and node (.-classList node) (.contains (.-classList node) "inline-entry-textarea"))))

(defn- auto-resize-node! [node]
  (when (and node (not (inline-entry-textarea? node)))
    (let [sx (.-scrollX js/window)
          sy (.-scrollY js/window)]
      (set! (.. node -style -height) "auto")
      (set! (.. node -style -height) (str (max 40 (.-scrollHeight node)) "px"))
      (when (and (not (android/android-mode?))
                 (or (not= sx (.-scrollX js/window))
                     (not= sy (.-scrollY js/window))))
        (.scrollTo js/window sx sy)))))

(defn scroll-focused-into-view!
  "Scrolls the currently focused input/textarea (or its enclosing editor card) into the
   visible viewport so the Android soft keyboard never obscures it."
  ([] (scroll-focused-into-view! (.-activeElement js/document)))
  ([node]
   (when (and node (.-isConnected node))
     (let [target (or (when (fn? (.-closest node))
                        (.closest node ".entry-row-wrap, .idea-row-wrap, .composer-card"))
                      node)]
       (.scrollIntoView target (clj->js {"block" "center"
                                         "behavior" "smooth"}))))))

(defn- position-idea-panel! [node]
  (when (and node (.-isConnected node))
    (let [apply-pos!
          (fn []
            (when (and node (.-isConnected node))
              (let [android? (android/android-mode?)
                    wide? (>= (.-innerWidth js/window) 1180)
                    style (.-style node)]
                (if (and (not android?) wide?)
                  (when-let [row (.closest node ".idea-row-wrap")]
                    (let [rect (.getBoundingClientRect row)
                          vw (.-innerWidth js/window)
                          vh (.-innerHeight js/window)
                          panel-h (max 160 (or (.-offsetHeight node) 220))
                          clamped-top (max 64 (min (- (.-top rect) 6) (- vh panel-h 12)))
                          side-right? (.contains (.-classList node) "is-side-right")]
                      (set! (.-top style) (str clamped-top "px"))
                      (if side-right?
                        (do
                          (set! (.-left style) (str (max 8 (.-right rect)) "px"))
                          (set! (.-right style) "auto"))
                        (do
                          (set! (.-right style) (str (max 8 (- vw (.-left rect))) "px"))
                          (set! (.-left style) "auto")))))
                  (do
                    (set! (.-top style) "")
                    (set! (.-left style) "")
                    (set! (.-right style) ""))))))]
      (apply-pos!)
      (js/requestAnimationFrame (fn [] (apply-pos!)))
      (when-not (gobj/get node "__lsPosBound")
        (gobj/set node "__lsPosBound" true)
        (let [panel (when (fn? (.-closest node)) (.closest node ".ideas-panel"))
              on-reposition (fn self []
                              (if (.-isConnected node)
                                (apply-pos!)
                                (do
                                  (when panel (.removeEventListener panel "scroll" self))
                                  (.removeEventListener js/window "resize" self))))]
          (when panel
            (.addEventListener panel "scroll" on-reposition #js {:passive true}))
          (.addEventListener js/window "resize" on-reposition #js {:passive true}))))))

(defn- focus-end-node! [node]
  (when node
    (when-not (inline-entry-textarea? node)
      (auto-resize-node! node))
    (js/requestAnimationFrame
     (fn []
       (when (.-isConnected node)
         (let [android? (android/android-mode?)
               sx (.-scrollX js/window)
               sy (.-scrollY js/window)
               ideas-panel (when (fn? (.-closest node)) (.closest node ".ideas-panel"))
               ideas-sy (when ideas-panel (.-scrollTop ideas-panel))]
           (.focus node (clj->js {"preventScroll" (not android?)}))
           (let [len (if (string? (.-value node)) (.-length (.-value node)) 0)]
             (when (fn? (.-setSelectionRange node))
               (try
                 (.setSelectionRange node len len)
                 (catch :default _ nil))))
           (when-not (inline-entry-textarea? node)
             (auto-resize-node! node))
           ;; Guard against Chrome/Blink scrolling the page or ideas panel when setSelectionRange runs on hover
           (when (and (not android?)
                      (or (not= sx (.-scrollX js/window))
                          (not= sy (.-scrollY js/window))))
             (.scrollTo js/window sx sy))
           (when (and (not android?) ideas-panel (number? ideas-sy)
                      (not= ideas-sy (.-scrollTop ideas-panel)))
             (set! (.-scrollTop ideas-panel) ideas-sy))
           (when android?
             (scroll-focused-into-view! node)
             ;; Re-center once the Android soft keyboard finishes animating open
             (js/setTimeout #(scroll-focused-into-view! node) 320))))))))

(defn- scroll-today-into-center! [behavior]
  (js/requestAnimationFrame
   (fn []
     (let [node (or (:today-node @runtime)
                    (.querySelector js/document ".day-row.is-today"))]
       (when (and node (.-isConnected node))
         (.scrollIntoView node (clj->js {"block" "center"
                                         "behavior" (or behavior "auto")})))))))

(defn- clear-debounce! []
  (when-let [t (:debounce-timer @runtime)]
    (js/clearTimeout t)
    (swap! runtime assoc :debounce-timer nil)))

(defn- clear-ideas-debounce! []
  (when-let [t (:ideas-debounce-timer @runtime)]
    (js/clearTimeout t)
    (swap! runtime assoc :ideas-debounce-timer nil)))

(defn- clear-habits-debounce! []
  (when-let [t (:habits-debounce-timer @runtime)]
    (js/clearTimeout t)
    (swap! runtime assoc :habits-debounce-timer nil)))

(defn- run-sync! [state-atom dispatch!]
  (let [{:keys [android-mode? storage-mode access-token token-expires-at offline?
                spreadsheet-id sheet-title entries synced-entries sheet-row-count]} @state-atom]
    (cond
      (and android-mode? (android/available?))
      (do
        (when (= storage-mode :google)
          (dispatch! [[:sheet/sync-started]]))
        (android/save-entries! entries))

      (= storage-mode :demo)
      (do
        (storage/save-demo-entries! entries)
        (dispatch! [[:sheet/sync-succeeded {}]]))

      (and (= storage-mode :google) spreadsheet-id)
      (cond
        (:sync-in-flight? @runtime)
        (swap! runtime assoc :sync-pending? true)

        offline?
        (do
          (storage/save-session! {:cached-entries entries})
          (dispatch! [[:sheet/sync-failed
                       {:message "Offline — saved locally."
                        :unauthorized? false}]]))

        (token-expired-or-soon? access-token token-expires-at 30000)
        ;; Keep edits safely cached in localStorage while attempting silent refresh
        (do
          (storage/save-session! {:cached-entries entries})
          (attempt-silent-refresh!
           state-atom dispatch!
           {:on-refreshed (fn [_] (run-sync! state-atom dispatch!))
            :on-failed (fn []
                         (dispatch! [[:sheet/sync-failed
                                      {:message "Session expired — saved locally."
                                       :unauthorized? true}]]))}))

        :else
        (let [local-at-start entries
              base-at-start synced-entries]
          (swap! runtime assoc :sync-in-flight? true :sync-pending? false)
          (dispatch! [[:sheet/sync-started]])
          (-> (google/fetch-entries! access-token spreadsheet-id sheet-title)
              (.then (fn [{remote-entries :entries remote-rc :row-count}]
                       (let [merged (model/merge-entries base-at-start local-at-start remote-entries)
                             clear-from (max (or sheet-row-count 0) (or remote-rc 0))]
                         (-> (google/save-entries! access-token spreadsheet-id sheet-title merged clear-from)
                             (.then (fn [res]
                                      (assoc res :merged merged)))))))
              (.then (fn [{:keys [row-count merged]}]
                       (let [live-entries (:entries @state-atom)
                             changed-during-flight? (or (:sync-pending? @runtime)
                                                        (not= live-entries local-at-start))
                             next-entries (if changed-during-flight?
                                            (model/merge-entries local-at-start live-entries merged)
                                            merged)]
                         (swap! runtime assoc :sync-in-flight? false :sync-pending? false)
                         (dispatch! [[:sheet/sync-succeeded
                                      {:row-count row-count
                                       :entries next-entries
                                       :synced-entries merged
                                       :still-dirty? changed-during-flight?}]])
                         (when changed-during-flight?
                           (run-sync! state-atom dispatch!)))))
              (.catch (fn [err]
                        (swap! runtime assoc :sync-in-flight? false :sync-pending? false)
                        (storage/save-session! {:cached-entries (:entries @state-atom)})
                        (let [data (ex-data err)
                              unauth? (boolean (:unauthorized? data))
                              msg (or (.-message err) "Failed to save to Google Sheets.")]
                          (if unauth?
                            (attempt-silent-refresh!
                             state-atom dispatch!
                             {:on-refreshed (fn [_] (run-sync! state-atom dispatch!))
                              :on-failed (fn []
                                           (dispatch! [[:sheet/sync-failed
                                                        {:message "Session expired — saved locally."
                                                         :unauthorized? true}]]))})
                            (dispatch! [[:sheet/sync-failed
                                         {:message msg
                                          :unauthorized? false}]])))))))))))

(defn- schedule-sync! [state-atom dispatch! {:keys [debounced? immediate?]}]
  (clear-debounce!)
  (if (and debounced? (not immediate?))
    (let [timer (js/setTimeout
                 (fn []
                   (swap! runtime assoc :debounce-timer nil)
                   (run-sync! state-atom dispatch!))
                 600)]
      (swap! runtime assoc :debounce-timer timer))
    (run-sync! state-atom dispatch!)))

(defn- run-ideas-sync! [state-atom dispatch!]
  (let [{:keys [android-mode? storage-mode access-token token-expires-at offline?
                spreadsheet-id ideas-sheet-title ideas synced-ideas ideas-row-count]} @state-atom]
    (cond
      (and android-mode? (android/available?))
      (do
        (when (= storage-mode :google)
          (dispatch! [[:sheet/sync-started]]))
        (android/save-ideas! ideas))

      (= storage-mode :demo)
      (do
        (storage/save-demo-ideas! ideas)
        (dispatch! [[:sheet/ideas-sync-succeeded {}]]))

      (and (= storage-mode :google) spreadsheet-id)
      (cond
        (:ideas-sync-in-flight? @runtime)
        (swap! runtime assoc :ideas-sync-pending? true)

        offline?
        (do
          (storage/save-session! {:cached-ideas ideas})
          (dispatch! [[:sheet/sync-failed
                       {:message "Offline — saved locally."
                        :unauthorized? false
                        :target :ideas}]]))

        (token-expired-or-soon? access-token token-expires-at 30000)
        (do
          (storage/save-session! {:cached-ideas ideas})
          (attempt-silent-refresh!
           state-atom dispatch!
           {:on-refreshed (fn [_] (run-ideas-sync! state-atom dispatch!))
            :on-failed (fn []
                         (dispatch! [[:sheet/sync-failed
                                      {:message "Session expired — saved locally."
                                       :unauthorized? true
                                       :target :ideas}]]))}))

        :else
        (let [local-at-start ideas
              base-at-start synced-ideas]
          (swap! runtime assoc :ideas-sync-in-flight? true :ideas-sync-pending? false)
          (dispatch! [[:sheet/sync-started]])
          (-> (google/fetch-ideas! access-token spreadsheet-id ideas-sheet-title)
              (.then (fn [{remote-ideas :ideas remote-rc :row-count}]
                       (let [merged (model/merge-ideas base-at-start local-at-start remote-ideas)
                             clear-from (max (or ideas-row-count 0) (or remote-rc 0))]
                         (-> (google/save-ideas! access-token spreadsheet-id ideas-sheet-title merged clear-from)
                             (.then (fn [res]
                                      (assoc res :merged merged)))))))
              (.then (fn [{:keys [row-count merged]}]
                       (let [live-ideas (:ideas @state-atom)
                             changed-during-flight? (or (:ideas-sync-pending? @runtime)
                                                        (not= live-ideas local-at-start))
                             next-ideas (if changed-during-flight?
                                          (model/merge-ideas local-at-start live-ideas merged)
                                          merged)]
                         (swap! runtime assoc :ideas-sync-in-flight? false :ideas-sync-pending? false)
                         (dispatch! [[:sheet/ideas-sync-succeeded
                                      {:row-count row-count
                                       :ideas next-ideas
                                       :synced-ideas merged
                                       :still-dirty? changed-during-flight?}]])
                         (when changed-during-flight?
                           (run-ideas-sync! state-atom dispatch!)))))
              (.catch (fn [err]
                        (swap! runtime assoc :ideas-sync-in-flight? false :ideas-sync-pending? false)
                        (storage/save-session! {:cached-ideas (:ideas @state-atom)})
                        (let [data (ex-data err)
                              unauth? (boolean (:unauthorized? data))
                              msg (or (.-message err) "Failed to save Aspirational ideas to Google Sheets.")]
                          (if unauth?
                            (attempt-silent-refresh!
                             state-atom dispatch!
                             {:on-refreshed (fn [_] (run-ideas-sync! state-atom dispatch!))
                              :on-failed (fn []
                                           (dispatch! [[:sheet/sync-failed
                                                        {:message "Session expired — saved locally."
                                                         :unauthorized? true
                                                         :target :ideas}]]))})
                            (dispatch! [[:sheet/sync-failed
                                         {:message msg
                                          :unauthorized? false
                                          :target :ideas}]])))))))))))

(defn- schedule-ideas-sync! [state-atom dispatch! {:keys [debounced? immediate?]}]
  (clear-ideas-debounce!)
  (if (and debounced? (not immediate?))
    (let [timer (js/setTimeout
                 (fn []
                   (swap! runtime assoc :ideas-debounce-timer nil)
                   (run-ideas-sync! state-atom dispatch!))
                 600)]
      (swap! runtime assoc :ideas-debounce-timer timer))
    (run-ideas-sync! state-atom dispatch!)))

(defn- run-habits-sync! [state-atom dispatch!]
  (let [{:keys [android-mode? storage-mode access-token token-expires-at offline?
                spreadsheet-id habits-sheet-title habits synced-habits habits-row-count]} @state-atom]
    (cond
      (and android-mode? (android/available?))
      (do
        (when (= storage-mode :google)
          (dispatch! [[:sheet/sync-started]]))
        (android/save-habits! habits))

      (= storage-mode :demo)
      (do
        (storage/save-demo-habits! habits)
        (dispatch! [[:sheet/habits-sync-succeeded {}]]))

      (and (= storage-mode :google) spreadsheet-id)
      (cond
        (:habits-sync-in-flight? @runtime)
        (swap! runtime assoc :habits-sync-pending? true)

        offline?
        (do
          (storage/save-session! {:cached-habits habits})
          (dispatch! [[:sheet/sync-failed
                       {:message "Offline — saved locally."
                        :unauthorized? false
                        :target :habits}]]))

        (token-expired-or-soon? access-token token-expires-at 30000)
        (do
          (storage/save-session! {:cached-habits habits})
          (attempt-silent-refresh!
           state-atom dispatch!
           {:on-refreshed (fn [_] (run-habits-sync! state-atom dispatch!))
            :on-failed (fn []
                         (dispatch! [[:sheet/sync-failed
                                      {:message "Session expired — saved locally."
                                       :unauthorized? true
                                       :target :habits}]]))}))

        :else
        (let [local-at-start habits
              base-at-start synced-habits]
          (swap! runtime assoc :habits-sync-in-flight? true :habits-sync-pending? false)
          (dispatch! [[:sheet/sync-started]])
          (-> (google/fetch-habits! access-token spreadsheet-id habits-sheet-title)
              (.catch (fn [_] {:habits [] :row-count 1}))
              (.then (fn [{remote-habits :habits remote-rc :row-count}]
                       (let [merged (model/merge-habits base-at-start local-at-start remote-habits)
                             clear-from (max (or habits-row-count 0) (or remote-rc 0))]
                         (-> (google/save-habits! access-token spreadsheet-id habits-sheet-title merged clear-from)
                             (.then (fn [res]
                                      (assoc res :merged merged)))))))
              (.then (fn [{:keys [row-count merged]}]
                       (let [live-habits (:habits @state-atom)
                             changed-during-flight? (or (:habits-sync-pending? @runtime)
                                                        (not= live-habits local-at-start))
                             next-habits (if changed-during-flight?
                                           (model/merge-habits local-at-start live-habits merged)
                                           merged)]
                         (swap! runtime assoc :habits-sync-in-flight? false :habits-sync-pending? false)
                         (dispatch! [[:sheet/habits-sync-succeeded
                                      {:row-count row-count
                                       :habits next-habits
                                       :synced-habits merged
                                       :still-dirty? changed-during-flight?}]])
                         (when changed-during-flight?
                           (run-habits-sync! state-atom dispatch!)))))
              (.catch (fn [err]
                        (swap! runtime assoc :habits-sync-in-flight? false :habits-sync-pending? false)
                        (storage/save-session! {:cached-habits (:habits @state-atom)})
                        (let [data (ex-data err)
                              unauth? (boolean (:unauthorized? data))
                              msg (or (.-message err) "Failed to save Habit Stacks to Google Sheets.")]
                          (if unauth?
                            (attempt-silent-refresh!
                             state-atom dispatch!
                             {:on-refreshed (fn [_] (run-habits-sync! state-atom dispatch!))
                              :on-failed (fn []
                                           (dispatch! [[:sheet/sync-failed
                                                        {:message "Session expired — saved locally."
                                                         :unauthorized? true
                                                         :target :habits}]]))})
                            (dispatch! [[:sheet/sync-failed
                                         {:message msg
                                          :unauthorized? false
                                          :target :habits}]])))))))))))

(defn- schedule-habits-sync! [state-atom dispatch! {:keys [debounced? immediate?]}]
  (clear-habits-debounce!)
  (if (and debounced? (not immediate?))
    (let [timer (js/setTimeout
                 (fn []
                   (swap! runtime assoc :habits-debounce-timer nil)
                   (run-habits-sync! state-atom dispatch!))
                 600)]
      (swap! runtime assoc :habits-debounce-timer timer))
    (run-habits-sync! state-atom dispatch!)))

(defn- run-settings-sync! [state-atom dispatch!]
  (let [{:keys [android-mode? storage-mode access-token token-expires-at offline?
                spreadsheet-id settings-sheet-title sheet-settings settings-row-count
                ideas-panel-position ideas-panel-collapsed? habits-panel-collapsed? theme]} @state-atom]
    (cond
      (and android-mode? (android/available?))
      (android/save-settings! {:ideas-panel-position ideas-panel-position
                               :ideas-panel-collapsed? ideas-panel-collapsed?
                               :habits-panel-collapsed? habits-panel-collapsed?
                               :theme (model/normalize-theme theme)})

      (and (= storage-mode :google) spreadsheet-id)
      (cond
        (:settings-sync-in-flight? @runtime)
        (swap! runtime assoc :settings-sync-pending? true)

        offline?
        (storage/save-session! {:sheet-settings (or sheet-settings {})
                                :settings-dirty? true})

        (token-expired-or-soon? access-token token-expires-at 30000)
        (do
          (storage/save-session! {:sheet-settings (or sheet-settings {})
                                  :settings-dirty? true})
          (attempt-silent-refresh!
           state-atom dispatch!
           {:on-refreshed (fn [_] (run-settings-sync! state-atom dispatch!))}))

        :else
        (let [local-settings (or sheet-settings {})]
          (swap! runtime assoc :settings-sync-in-flight? true :settings-sync-pending? false)
          (-> (google/fetch-settings! access-token spreadsheet-id settings-sheet-title)
              (.catch (fn [_] {:settings {} :row-count 1}))
              (.then (fn [{remote-settings :settings remote-rc :row-count}]
                       (let [merged (model/merge-settings local-settings remote-settings)
                             clear-from (max (or settings-row-count 0) (or remote-rc 0))]
                         (-> (google/save-settings! access-token spreadsheet-id settings-sheet-title merged clear-from)
                             (.then (fn [res] (assoc res :settings merged)))))))
              (.then (fn [{:keys [row-count settings]}]
                       (let [pending? (:settings-sync-pending? @runtime)]
                         (swap! runtime assoc :settings-sync-in-flight? false :settings-sync-pending? false)
                         (dispatch! [[:sheet/settings-sync-succeeded
                                      {:row-count row-count :settings settings}]])
                         (when pending?
                           (run-settings-sync! state-atom dispatch!)))))
              (.catch (fn [err]
                        (swap! runtime assoc :settings-sync-in-flight? false :settings-sync-pending? false)
                        (storage/save-session! {:sheet-settings (or (:sheet-settings @state-atom) {})
                                                :settings-dirty? true})
                        (when (:unauthorized? (ex-data err))
                          (attempt-silent-refresh!
                           state-atom dispatch!
                           {:on-refreshed (fn [_] (run-settings-sync! state-atom dispatch!))}))))))))))

(defn execute-effect!
  [state-atom dispatch! [effect-type & args]]
  (case effect-type
    :effect/save-client-id
    (let [[client-id] args]
      (storage/save-client-id! client-id))

    :effect/save-prefs
    (let [[prefs] args]
      (storage/save-prefs! (merge (storage/load-prefs) prefs))
      (when (and (contains? prefs :hide-completed?) (android/available?))
        (android/set-hide-completed! (:hide-completed? prefs))))

    :effect/save-tag-mru
    (let [[mru] args]
      (storage/save-tag-mru! mru))

    :effect/save-tag-colors
    (let [[colors] args]
      (storage/save-tag-colors! colors))

    :effect/save-session
    (let [[session] args]
      (storage/save-session! session))

    :effect/clear-session
    (storage/clear-session!)

    :effect/clear-animation
    (let [[kind key-or-id ms] args]
      (js/setTimeout
       (fn []
         (dispatch! [[(case kind
                        :completed :anim/clear-completed
                        :moved :anim/clear-moved
                        :anim/clear-moved)
                      key-or-id]]))
       (or ms 450)))

    :effect/android-sign-in
    (android/sign-in-with-google!)

    :effect/android-sign-out
    (do
      (clear-debounce!)
      (clear-refresh-timer!)
      (swap! runtime assoc :initial-scroll-done? false :today-node nil)
      (android/sign-out!))

    :effect/android-enter-demo
    (do
      (swap! runtime assoc :initial-scroll-done? false :today-node nil)
      (android/enter-demo-mode!))

    :effect/android-refresh
    (android/refresh-from-sheets!)

    :effect/android-open-settings
    (android/open-settings!)

    :effect/android-send-test-notifications
    (android/send-all-today-notifications!)

    :effect/android-gtasks-load-lists
    (android/gtasks-load-lists!)

    :effect/android-gtasks-import
    (let [[{:keys [list-id list-name include-completed?]}] args]
      (android/gtasks-import! list-id list-name include-completed?))

    :effect/schedule-token-refresh
    (let [[{:keys [expires-at]}] args]
      (schedule-token-refresh! state-atom dispatch! expires-at))

    :effect/google-silent-refresh
    (let [[{:keys [client-id hint]}] args]
      (attempt-silent-refresh! state-atom dispatch! {:client-id client-id :hint hint}))

    :effect/gtasks-load-lists
    (let [[{:keys [client-id hint]}] args]
      (google/request-tasks-token!
       {:client-id client-id
        :hint hint
        :on-success (fn [{:keys [access-token]}]
                      (-> (google/fetch-task-lists! access-token)
                          (.then (fn [lists]
                                   (dispatch! [[:gtasks/lists-loaded {:lists lists
                                                                      :tasks-token access-token}]])))
                          (.catch (fn [err]
                                    (dispatch! [[:gtasks/error (or (.-message err)
                                                                   "Failed to load Google Task lists. Make sure Google Tasks API is enabled in Google Cloud Console.")]])))))
        :on-error (fn [msg]
                    (dispatch! [[:gtasks/error msg]]))}))

    :effect/gtasks-import
    (let [[{:keys [tasks-token list-id list-name lists include-completed?]}] args]
      (if (= list-id "__all__")
        (-> (google/fetch-tasks-across-lists! tasks-token lists include-completed?)
            (.then (fn [multi]
                     (dispatch! [[:gtasks/import-completed {:takeout multi
                                                            :list-name "All lists"
                                                            :include-completed? include-completed?}]])))
            (.catch (fn [err]
                      (dispatch! [[:gtasks/error (or (.-message err) "Failed to fetch tasks from Google Tasks.")]]))))
        (-> (google/fetch-tasks-in-list! tasks-token list-id include-completed?)
            (.then (fn [tasks]
                     (dispatch! [[:gtasks/import-completed {:tasks tasks
                                                            :list-name list-name
                                                            :include-completed? include-completed?}]])))
            (.catch (fn [err]
                      (dispatch! [[:gtasks/error (or (.-message err) "Failed to fetch tasks from Google Tasks.")]]))))))

    :effect/gtasks-read-takeout-file
    (let [[file] args]
      (when file
        (-> (.text file)
            (.then (fn [txt]
                     (let [parsed (js->clj (.parse js/JSON txt) :keywordize-keys true)]
                       (dispatch! [[:gtasks/takeout-parsed {:takeout parsed
                                                            :file-name (or (.-name file) "Tasks.json")}]]))))
            (.catch (fn [err]
                      (dispatch! [[:gtasks/error (str "Could not read Tasks.json: " (or (.-message err) "invalid JSON"))]]))))))

    :effect/android-gcal-load-calendars
    (android/gcal-load-calendars!)

    :effect/android-gcal-import
    (let [[{:keys [calendar-id calendar-name range-min-date]}] args]
      (android/gcal-import! calendar-id calendar-name range-min-date))

    :effect/gcal-load-calendars
    (let [[{:keys [client-id hint]}] args]
      (google/request-calendar-token!
       {:client-id client-id
        :hint hint
        :on-success (fn [{:keys [access-token]}]
                      (-> (google/fetch-calendar-list! access-token)
                          (.then (fn [calendars]
                                   (dispatch! [[:gcal/calendars-loaded {:calendars calendars
                                                                        :calendar-token access-token}]])))
                          (.catch (fn [err]
                                    (dispatch! [[:gcal/error (or (.-message err)
                                                                 "Failed to load Google Calendars. Make sure Google Calendar API is enabled in Google Cloud Console.")]])))))
        :on-error (fn [msg]
                    (dispatch! [[:gcal/error msg]]))}))

    :effect/gcal-import
    (let [[{:keys [calendar-token calendar-id calendar-name range-min-date]}] args]
      (-> (google/fetch-calendar-events! calendar-token calendar-id range-min-date)
          (.then (fn [events]
                   (dispatch! [[:gcal/events-loaded {:events events
                                                     :calendar-name calendar-name
                                                     :range-min-date range-min-date}]])))
          (.catch (fn [err]
                    (dispatch! [[:gcal/error (or (.-message err) "Failed to fetch events from Google Calendar.")]])))))

    :effect/load-demo-entries
    (let [[{:keys [today]}] args
          entries (storage/load-demo-entries today)
          ideas (storage/load-demo-ideas)
          habits (storage/load-demo-habits)]
      (swap! runtime assoc :initial-scroll-done? false :today-node nil)
      (dispatch! [[:demo/entries-loaded entries ideas habits]]))

    :effect/google-sign-in
    (let [[{:keys [client-id prompt hint]}] args]
      (swap! runtime assoc
             :last-silent-fail-at 0
             :needs-gesture-refresh? false
             :gesture-refresh-tried? false)
      (google/sign-in!
       {:client-id client-id
        :prompt prompt
        :hint hint
        :on-success (fn [token-info]
                      (dispatch! [[:auth/google-token-received token-info]]))
        :on-error (fn [msg]
                    (dispatch! [[:auth/google-error msg]]))}))

    :effect/google-revoke-token
    (let [[token] args]
      (clear-debounce!)
      (clear-refresh-timer!)
      (swap! runtime assoc
             :initial-scroll-done? false
             :today-node nil
             :silent-refresh-in-flight? false
             :last-silent-fail-at 0
             :needs-gesture-refresh? false
             :gesture-refresh-tried? false)
      (google/revoke-token! token))

    :effect/load-or-create-sheet
    (let [[{:keys [access-token spreadsheet-id user-email silent?]}] args]
      (when (and (not spreadsheet-id) (not silent?))
        (swap! runtime assoc :initial-scroll-done? false :today-node nil))
      (-> (google/load-or-create-lifestream! access-token spreadsheet-id user-email)
          (.then (fn [sheet-data]
                   (dispatch! [[:sheet/loaded (assoc sheet-data :silent? (boolean silent?))]])))
          (.catch (fn [err]
                    (let [data (ex-data err)
                          unauth? (boolean (:unauthorized? data))
                          msg (or (.-message err) "Could not load Lifestream spreadsheet.")]
                      (if (= (:auth-status @state-atom) :ready)
                        (if unauth?
                          (attempt-silent-refresh!
                           state-atom dispatch!
                           {:on-failed (fn []
                                         (dispatch! [[:sheet/sync-failed
                                                      {:message "Session expired — click Re-sign in to sync."
                                                       :unauthorized? true}]]))})
                          (dispatch! [[:sheet/sync-failed {:message msg
                                                           :unauthorized? false}]]))
                        (dispatch! [[:auth/google-error msg]])))))))

    :effect/sync-entries
    (let [[opts] args]
      (schedule-sync! state-atom dispatch! opts))

    :effect/sync-ideas
    (let [[opts] args]
      (schedule-ideas-sync! state-atom dispatch! opts))

    :effect/sync-habits
    (let [[opts] args]
      (schedule-habits-sync! state-atom dispatch! opts))

    :effect/sync-settings
    (run-settings-sync! state-atom dispatch!)

    :effect/focus-end
    (let [[node] args]
      (focus-end-node! node))

    :effect/auto-resize
    (let [[node] args]
      (auto-resize-node! node))

    :effect/register-today-node
    (let [[node] args]
      (swap! runtime assoc :today-node node)
      (when-not (:initial-scroll-done? @runtime)
        (swap! runtime assoc :initial-scroll-done? true)
        (scroll-today-into-center! "auto")))

    :effect/position-idea-panel
    (let [[node] args]
      (position-idea-panel! node))

    :effect/scroll-to-today
    (let [[{:keys [behavior]}] args]
      (scroll-today-into-center! behavior))

    nil))

(defn flush-pending-sync! [state-atom dispatch!]
  (when (or (:debounce-timer @runtime) (:dirty? @state-atom))
    (clear-debounce!)
    (run-sync! state-atom dispatch!))
  (when (or (:ideas-debounce-timer @runtime) (:ideas-dirty? @state-atom))
    (clear-ideas-debounce!)
    (run-ideas-sync! state-atom dispatch!))
  (when (or (:habits-debounce-timer @runtime) (:habits-dirty? @state-atom))
    (clear-habits-debounce!)
    (run-habits-sync! state-atom dispatch!))
  (when (:settings-dirty? @state-atom)
    (run-settings-sync! state-atom dispatch!)))
