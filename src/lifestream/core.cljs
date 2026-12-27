(ns lifestream.core
  (:require [clojure.walk :as walk]
            [replicant.dom :as r]
            [lifestream.actions :as actions]
            [lifestream.android-bridge :as android]
            [lifestream.dates :as dates]
            [lifestream.effects :as effects]
            [lifestream.model :as model]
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

(defn- sync-header-height! []
  (when-let [hdr (.querySelector js/document ".app-header")]
    (let [h (.-offsetHeight hdr)]
      (when (and (number? h) (pos? h))
        (.setProperty (.-style (.-documentElement js/document))
                      "--header-height"
                      (str h "px"))))))

(defn- sync-theme-attr! [theme]
  (.setAttribute (.-documentElement js/document) "data-theme" (model/normalize-theme theme)))

(defn ^:dev/after-load render! []
  (when-let [el (.getElementById js/document "app")]
    (when-let [st @state]
      (sync-theme-attr! (:theme st))
      (r/render el (ui/root-view st))
      (js/requestAnimationFrame sync-header-height!))))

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

             (and (= k "Escape") (:idea-composer @state))
             (dispatch! [[:idea/composer-cancel]])

             (and (= k "Escape") (:habit-composer @state))
             (dispatch! [[:habit/composer-cancel]])

             (and (= k "Escape") (or (:editing-id @state) (:editing-idea-id @state) (:editing-habit-id @state)))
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
       (effects/flush-pending-sync! state dispatch!)))

    (let [last-bg-pull-at (atom 0)
          check-wake!
          (fn []
            (when-let [st @state]
              (let [cur-today (dates/today-iso)
                    rolled-over? (not= cur-today (:today st))]
                (when rolled-over?
                  (dispatch! [[:system/check-day-rollover cur-today]]))
                (let [st2 @state
                      exp (:token-expires-at st2)
                      now-ms (.now js/Date)
                      soon-ms (* 5 60 1000)
                      needs-refresh? (or (nil? (:access-token st2))
                                         (:token-expired? st2)
                                         (and (number? exp)
                                              (<= (- exp now-ms) soon-ms)))]
                  (cond
                    (and (= (:storage-mode st2) :google)
                         (not (:android-mode? st2))
                         (= (:auth-status st2) :ready)
                         needs-refresh?)
                    (do
                      (effects/reset-gesture-refresh!)
                      (dispatch! [[:auth/token-refresh-needed]]))

                    ;; Pull fresh remote changes from Google Sheets when returning to the desktop tab
                    ;; (throttled to 10s so rapid tab switching doesn't spam the Sheets API).
                    (and (not rolled-over?)
                         (= (:storage-mode st2) :google)
                         (not (:android-mode? st2))
                         (= (:auth-status st2) :ready)
                         (not (:offline? st2))
                         (> (- now-ms @last-bg-pull-at) 10000))
                    (do
                      (reset! last-bg-pull-at now-ms)
                      (dispatch! [[:sheet/background-refresh]])))))))
          skip-gesture-target?
          (fn [target]
            (boolean
             (and target
                  (fn? (.-closest target))
                  (.closest target ".read-only-action-btn, .sync-pill, .header-more-dropdown, .is-danger"))))
          non-activating-keys #{"Shift" "Control" "Alt" "Meta" "CapsLock" "Tab" "Escape"}]
      ;; Capture-phase user-gesture listeners: if background silent refresh was blocked
      ;; by the browser's popup blocker, the user's very first click or keypress runs a
      ;; synchronous non-interactive silent refresh (prompt='none' + hint) with user activation.
      (.addEventListener
       js/document "pointerdown"
       (fn [ev]
         (when-not (skip-gesture-target? (.-target ev))
           (effects/maybe-refresh-on-user-gesture! state dispatch!)))
       true)
      (.addEventListener
       js/document "keydown"
       (fn [ev]
         (when-not (or (contains? non-activating-keys (.-key ev))
                       (skip-gesture-target? (.-target ev)))
           (effects/maybe-refresh-on-user-gesture! state dispatch!)))
       true)
      (.addEventListener
       js/document "visibilitychange"
       (fn [_]
         (when (not= (.-visibilityState js/document) "hidden")
           (check-wake!))))
      (.addEventListener js/window "focus" (fn [_] (check-wake!)))
      (.addEventListener js/window "online"
                         (fn [_]
                           (dispatch! [[:system/set-online true]])
                           (check-wake!)))
      (.addEventListener js/window "offline"
                         (fn [_]
                           (dispatch! [[:system/set-online false]])))
      ;; Lightweight 1-minute check so an open tab rolls over cleanly at midnight
      (js/setInterval
       (fn []
         (when-let [st @state]
           (let [cur-today (dates/today-iso)]
             (when (not= cur-today (:today st))
               (dispatch! [[:system/check-day-rollover cur-today]])))))
       60000))

    ;; Reveal Stream/Aspirational switcher immediately on scroll-up (and hide while scrolling down)
    (let [last-y (atom (max 0 (or (.-scrollY js/window) 0)))]
      (.addEventListener
       js/window "scroll"
       (fn []
         (let [st @state]
           (when (and (= (:auth-status st) :ready)
                      (or (:android-mode? st) (<= (.-innerWidth js/window) 960)))
             (sync-header-height!)
             (let [y (max 0 (or (.-scrollY js/window) 0))
                   prev @last-y
                   dy (- y prev)
                   cl (.-classList (.-documentElement js/document))]
               (reset! last-y y)
               (cond
                 (or (<= y 20) (< dy -3))
                 (.remove cl "pane-switcher-hidden")

                 (and (> y 64) (> dy 6))
                 (.add cl "pane-switcher-hidden"))))))
       #js {:passive true})
      (.addEventListener
       js/window "resize"
       (fn [] (sync-header-height!))
       #js {:passive true}))

    ;; Horizontal touch swipe between Main Stream and Aspirational Ideas on Android / mobile
    (let [swipe (atom nil)]
      (.addEventListener
       js/window "touchstart"
       (fn [ev]
         (let [st @state]
           (when (and (= (:auth-status st) :ready)
                      (or (:android-mode? st) (<= (.-innerWidth js/window) 960))
                      (= (.-length (.-touches ev)) 1)
                      (not (editable-target? (.-target ev)))
                      (not (some-> (.-target ev) (.closest ".modal-backdrop"))))
             (let [t (aget (.-touches ev) 0)]
               (reset! swipe {:x (.-clientX t)
                              :y (.-clientY t)
                              :t (.now js/Date)})))))
       #js {:passive true})
      (.addEventListener
       js/window "touchend"
       (fn [ev]
         (when-let [{:keys [x y t]} @swipe]
           (reset! swipe nil)
           (when (pos? (.-length (.-changedTouches ev)))
             (let [touch (aget (.-changedTouches ev) 0)
                   dx (- (.-clientX touch) x)
                   dy (- (.-clientY touch) y)
                   dt (- (.now js/Date) t)]
               (when (and (< dt 700)
                          (>= (js/Math.abs dx) 56)
                          (> (js/Math.abs dx) (* 1.35 (js/Math.abs dy))))
                 (if (neg? dx)
                   (dispatch! [[:ui/set-mobile-pane :ideas]])
                   (dispatch! [[:ui/set-mobile-pane :stream]])))))))
       #js {:passive true}))))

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
                      :ideas-panel-position (:ideas-panel-position prefs)
                      :ideas-panel-collapsed? (:ideas-panel-collapsed? prefs)
                      :habits-panel-collapsed? (if (contains? prefs :habits-panel-collapsed?)
                                                 (:habits-panel-collapsed? prefs)
                                                 true)
                      :theme (:theme prefs)
                      :android-mode? android?
                      :offline? (false? (.-onLine js/navigator))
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
