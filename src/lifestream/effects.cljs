(ns lifestream.effects
  (:require [lifestream.google :as google]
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
    (set! (.. node -style -height) (str (max 40 (.-scrollHeight node)) "px"))))

(defn- focus-end-node! [node]
  (when node
    (js/requestAnimationFrame
     (fn []
       (when (.-isConnected node)
         (.focus node (clj->js {"preventScroll" true}))
         (let [len (if (string? (.-value node)) (.-length (.-value node)) 0)]
           (when (fn? (.-setSelectionRange node))
             (try
               (.setSelectionRange node len len)
               (catch :default _ nil))))
         (auto-resize-node! node))))))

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
  (let [{:keys [storage-mode access-token spreadsheet-id sheet-title entries sheet-row-count]} @state-atom]
    (cond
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
      (storage/save-prefs! (merge (storage/load-prefs) prefs)))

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
    (let [[{:keys [access-token spreadsheet-id]}] args]
      (when-not spreadsheet-id
        (swap! runtime assoc :initial-scroll-done? false :today-node nil))
      (-> (google/load-or-create-lifestream! access-token spreadsheet-id)
          (.then (fn [sheet-data]
                   (dispatch! [[:sheet/loaded sheet-data]])))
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
