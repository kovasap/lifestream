(ns lifestream.core
  (:require [clojure.walk :as walk]
            [replicant.dom :as r]
            [lifestream.actions :as actions]
            [lifestream.android-bridge :as android]
            [lifestream.effects :as effects]
            [lifestream.storage :as storage]
            [lifestream.ui :as ui]))

(defonce state
  (atom nil))

(defonce ^:private toast-timer (atom nil))
(defonce ^:private listeners-installed? (atom false))

(defn- interpolate-actions [replicant-data action-list]
  (let [ev (:replicant/dom-event replicant-data)
        node (:replicant/node replicant-data)]
    (walk/postwalk
     (fn [x]
       (case x
         :event/target.value (some-> ev .-target .-value)
         :event/target.checked (boolean (some-> ev .-target .-checked))
         :event/first-file (when-let [files (some-> ev .-target .-files)]
                             (when (pos? (.-length files))
                               (aget files 0)))
         :event/key (some-> ev .-key)
         :event/meta-or-ctrl? (boolean (and ev (or (.-metaKey ev) (.-ctrlKey ev))))
         :event/shift? (boolean (and ev (.-shiftKey ev)))
         :dom/node node
         x))
     action-list)))

(defn- handle-dom-modifiers! [replicant-data action-list]
  (when-let [ev (:replicant/dom-event replicant-data)]
    (doseq [[action-type arg1] action-list]
      (case action-type
        :event/stop-propagation (.stopPropagation ev)
        :event/prevent-default (.preventDefault ev)
        :event/set-drag-data (when-let [dt (.-dataTransfer ev)]
                               (set! (.-effectAllowed dt) "move")
                               (.setData dt "text/plain" (str arg1)))
        nil))))

(defn- schedule-toast-dismiss! [dispatch!]
  (when-let [t @toast-timer]
    (js/clearTimeout t)
    (reset! toast-timer nil))
  (when (:toast @state)
    (reset! toast-timer
            (js/setTimeout
             (fn []
               (reset! toast-timer nil)
               (dispatch! [[:ui/dismiss-toast]]))
             5000))))

(defn dispatch!
  ([action-list] (dispatch! {} action-list))
  ([replicant-data action-list]
   (when (sequential? action-list)
     (handle-dom-modifiers! replicant-data action-list)
     (let [resolved (interpolate-actions replicant-data action-list)
           prev-state @lifestream.core/state
           prev-toast (:toast prev-state)
           {:keys [state effects]} (actions/plan-actions prev-state resolved)]
       (when (not= prev-state state)
         (reset! lifestream.core/state state))
       (when (and (:toast state) (not= (:toast state) prev-toast))
         (schedule-toast-dismiss! dispatch!))
       (doseq [eff effects]
         (effects/execute-effect! lifestream.core/state dispatch! eff))))))

(defn ^:dev/after-load render! []
  (when-let [el (.getElementById js/document "app")]
    (when-let [st @state]
      (r/render el (ui/root-view st)))))

(defn- editable-target? [target]
  (when target
    (let [tag (some-> (.-tagName target) (.toUpperCase))]
      (or (contains? #{"INPUT" "TEXTAREA" "SELECT"} tag)
          (true? (.-isContentEditable target))))))

(defn- install-global-listeners! []
  (when-not @listeners-installed?
    (reset! listeners-installed? true)
    (.addEventListener
     js/window "keydown"
     (fn [ev]
       (when (= (:auth-status @state) :ready)
         (let [k (.-key ev)]
           (cond
             (and (= k "Escape") (:composer @state))
             (dispatch! [[:composer/cancel]])

             (and (= k "Escape") (:editing-id @state))
             (dispatch! [[:entry/close-editor]])

             (and (not (editable-target? (.-target ev)))
                  (not (.-metaKey ev))
                  (not (.-ctrlKey ev))
                  (not (.-altKey ev)))
             (case k
               "t" (do (.preventDefault ev)
                       (dispatch! [[:ui/scroll-to-today]]))
               "n" (do (.preventDefault ev)
                       (dispatch! [[:composer/open-top :observation]]))
               nil))))))

    (.addEventListener
     js/window "beforeunload"
     (fn [_]
       (effects/flush-pending-sync! state dispatch!)))))

(defn ^:export init []
  (let [prefs (storage/load-prefs)
        client-id (storage/load-client-id)
        tag-mru (storage/load-tag-mru)
        tag-colors (storage/load-tag-colors)
        android? (android/android-mode?)
        fresh-boot? (nil? @state)]
    (when fresh-boot?
      (reset! state (actions/initial-state
                     {:client-id client-id
                      :hide-completed? (:hide-completed? prefs)
                      :android-mode? android?
                      :tag-mru tag-mru
                      :tag-colors tag-colors})))
    (r/set-dispatch! dispatch!)
    (let [rendered? (atom false)]
      (add-watch state ::render
                 (fn [_ _ old-state new-state]
                   (when (not= old-state new-state)
                     (reset! rendered? true)
                     (render!))))
      (install-global-listeners!)
      (if android?
        (do
          (android/install-js-receiver! dispatch!)
          (android/request-initial-state!))
        (when fresh-boot?
          (when-let [saved-session (storage/load-session)]
            (dispatch! [[:auth/restore-session saved-session]]))))
      (when-not @rendered?
        (render!)))))
