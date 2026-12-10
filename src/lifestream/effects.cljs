(ns lifestream.effects
  (:require [lifestream.android-bridge :as android]
            [lifestream.google :as google]
            [lifestream.storage :as storage]))

(defonce ^:private runtime
  (atom {:today-node nil
         :initial-scroll-done? false
         :debounce-timer nil
         :sync-in-flight? false
         :sync-pending? false}))

(defn- auto-resize-node! [node]
  (when node
    (set! (.. node -style -height) "auto")
    (let [min-h (if (and (.-classList node) (.contains (.-classList node) "inline-entry-textarea"))
                  21
                  40)]
      (set! (.. node -style -height) (str (max min-h (.-scrollHeight node)) "px")))))

(defn scroll-focused-into-view!
  "Scrolls the currently focused input/textarea (or its enclosing editor card) into the
   visible viewport so the Android soft keyboard never obscures it."
  ([] (scroll-focused-into-view! (.-activeElement js/document)))
  ([node]
   (when (and node (.-isConnected node))
     (let [target (or (when (fn? (.-closest node))
                        (.closest node ".entry-row-wrap, .composer-card"))
                      node)]
       (.scrollIntoView target (clj->js {"block" "center"
                                         "behavior" "smooth"}))))))

(defn- focus-end-node! [node]
  (when node
    ;; Resize synchronously before first paint so multi-line entries never flicker at 1 row
    (auto-resize-node! node)
    (js/requestAnimationFrame
     (fn []
       (when (.-isConnected node)
         (.focus node (clj->js {"preventScroll" (not (android/android-mode?))}))
         (let [len (if (string? (.-value node)) (.-length (.-value node)) 0)]
           (when (fn? (.-setSelectionRange node))
             (try
               (.setSelectionRange node len len)
               (catch :default _ nil))))
         (auto-resize-node! node)
         (when (android/android-mode?)
           (scroll-focused-into-view! node)
           ;; Re-center once the Android soft keyboard finishes animating open
           (js/setTimeout #(scroll-focused-into-view! node) 320)))))))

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

(defn- run-sync! [state-atom dispatch!]
  (let [{:keys [android-mode? storage-mode access-token spreadsheet-id sheet-title entries sheet-row-count]} @state-atom]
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

      (and (= storage-mode :google) access-token spreadsheet-id)
      (if (:sync-in-flight? @runtime)
        (swap! runtime assoc :sync-pending? true)
        (do
          (swap! runtime assoc :sync-in-flight? true :sync-pending? false)
          (dispatch! [[:sheet/sync-started]])
          (-> (google/save-entries! access-token spreadsheet-id sheet-title entries sheet-row-count)
              (.then (fn [res]
                       (swap! runtime assoc :sync-in-flight? false)
                       (dispatch! [[:sheet/sync-succeeded res]])
                       (when (:sync-pending? @runtime)
                         (swap! runtime assoc :sync-pending? false)
                         (run-sync! state-atom dispatch!))))
              (.catch (fn [err]
                        (swap! runtime assoc :sync-in-flight? false :sync-pending? false)
                        (let [data (ex-data err)]
                          (dispatch! [[:sheet/sync-failed
                                       {:message (or (.-message err) "Failed to save to Google Sheets.")
                                        :unauthorized? (boolean (:unauthorized? data))}]]))))))))))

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

    :effect/google-silent-refresh
    (let [[{:keys [client-id]}] args]
      (google/silent-refresh!
       {:client-id client-id
        :on-success (fn [token-info]
                      (dispatch! [[:auth/google-token-received token-info]]))
        :on-error (fn [_]
                    (dispatch! [[:auth/silent-refresh-failed]]))}))

    :effect/gtasks-load-lists
    (let [[{:keys [client-id]}] args]
      (google/request-tasks-token!
       {:client-id client-id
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
    (let [[{:keys [client-id]}] args]
      (google/request-calendar-token!
       {:client-id client-id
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
          entries (storage/load-demo-entries today)]
      (swap! runtime assoc :initial-scroll-done? false :today-node nil)
      (dispatch! [[:demo/entries-loaded entries]]))

    :effect/google-sign-in
    (let [[{:keys [client-id prompt]}] args]
      (google/sign-in!
       {:client-id client-id
        :prompt prompt
        :on-success (fn [token-info]
                      (dispatch! [[:auth/google-token-received token-info]]))
        :on-error (fn [msg]
                    (dispatch! [[:auth/google-error msg]]))}))

    :effect/google-revoke-token
    (let [[token] args]
      (clear-debounce!)
      (swap! runtime assoc :initial-scroll-done? false :today-node nil)
      (google/revoke-token! token))

    :effect/load-or-create-sheet
    (let [[{:keys [access-token spreadsheet-id silent?]}] args]
      (when (and (not spreadsheet-id) (not silent?))
        (swap! runtime assoc :initial-scroll-done? false :today-node nil))
      (-> (google/load-or-create-lifestream! access-token spreadsheet-id)
          (.then (fn [sheet-data]
                   (dispatch! [[:sheet/loaded (assoc sheet-data :silent? (boolean silent?))]])))
          (.catch (fn [err]
                    (let [data (ex-data err)
                          msg (or (.-message err) "Could not load Lifestream spreadsheet.")]
                      (if (= (:auth-status @state-atom) :ready)
                        (dispatch! [[:sheet/sync-failed {:message msg
                                                         :unauthorized? (boolean (:unauthorized? data))}]])
                        (dispatch! [[:auth/google-error msg]])))))))

    :effect/sync-entries
    (let [[opts] args]
      (schedule-sync! state-atom dispatch! opts))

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

    :effect/scroll-to-today
    (let [[{:keys [behavior]}] args]
      (scroll-today-into-center! behavior))

    nil))

(defn flush-pending-sync! [state-atom dispatch!]
  (when (or (:debounce-timer @runtime) (:dirty? @state-atom))
    (clear-debounce!)
    (run-sync! state-atom dispatch!)))
