(ns lifestream.android-bridge
  (:require [clojure.string :as str]
            [goog.object :as gobj]
            [lifestream.model :as model]))

(defn- bridge-obj []
  (gobj/get js/window "LifestreamAndroid"))

(defn available? []
  (some? (bridge-obj)))

(defn android-mode? []
  (or (available?)
      (let [search (try (.-search js/window.location) (catch :default _ ""))]
        (and (string? search) (str/includes? search "android=1")))))

(defn- call-native! [method & args]
  (when-let [b (bridge-obj)]
    (when (fn? (gobj/get b method))
      (apply js-invoke b method args))))

(defn request-initial-state! [] (call-native! "requestInitialState"))
(defn sign-in-with-google! [] (call-native! "signInWithGoogle"))
(defn sign-out! [] (call-native! "signOut"))
(defn enter-demo-mode! [] (call-native! "enterDemoMode"))
(defn refresh-from-sheets! [] (call-native! "refreshFromSheets"))
(defn open-settings! [] (call-native! "openSettings"))
(defn set-hide-completed! [hide?] (call-native! "setHideCompleted" (boolean hide?)))
(defn send-all-today-notifications! [] (call-native! "sendAllTodayNotifications"))

(defn entries->json [entries]
  (.stringify
   js/JSON
   (clj->js
    (mapv (fn [e]
            {"id" (:id e)
             "type" (name (:type e))
             "date" (:date e)
             "time" (or (:time e) "")
             "order" (or (:order e) 0.0)
             "text" (or (:text e) "")
             "completed" (boolean (:completed e))
             "createdAt" (or (:created-at e) "")
             "updatedAt" (or (:updated-at e) "")})
          entries))))

(defn save-entries! [entries]
  (call-native! "saveEntries" (entries->json entries)))

(defn- json-entry->entry [m]
  (model/make-entry
   {:id (get m "id")
    :type (get m "type")
    :date (get m "date")
    :time (get m "time")
    :order (get m "order")
    :text (get m "text")
    :completed (get m "completed")
    :created-at (get m "createdAt")
    :updated-at (get m "updatedAt")}))

(defn- parse-kw [s]
  (when (and (string? s) (not (str/blank? s)))
    (keyword s)))

(defn install-js-receiver!
  "Exposes window.lifestreamBridge so the Android Kotlin host can push state & deep links into CLJS."
  [dispatch!]
  (let [receiver #js {}]
    (gobj/set receiver "receiveState"
              (fn [json-str]
                (try
                  (let [raw (js->clj (.parse js/JSON json-str))
                        entries (when-let [es (get raw "entries")]
                                  (mapv json-entry->entry es))
                        payload (cond-> {}
                                  (contains? raw "storageMode")
                                  (assoc :storage-mode (parse-kw (get raw "storageMode")))
                                  (contains? raw "authStatus")
                                  (assoc :auth-status (parse-kw (get raw "authStatus")))
                                  (some? entries)
                                  (assoc :entries entries)
                                  (contains? raw "spreadsheetId")
                                  (assoc :spreadsheet-id (get raw "spreadsheetId"))
                                  (contains? raw "sheetTitle")
                                  (assoc :sheet-title (get raw "sheetTitle"))
                                  (contains? raw "syncStatus")
                                  (assoc :sync-status (parse-kw (get raw "syncStatus")))
                                  (contains? raw "syncError")
                                  (assoc :sync-error (get raw "syncError"))
                                  (contains? raw "authError")
                                  (assoc :auth-error (get raw "authError"))
                                  (get raw "scrollToToday")
                                  (assoc :scroll-to-today? true))]
                    (dispatch! [[:android/state-pushed payload]]))
                  (catch :default e
                    (js/console.error "Lifestream Android bridge parse error:" e)))))
    (gobj/set receiver "openComposer"
              (fn [date entry-type]
                (let [t (or (parse-kw entry-type) :observation)]
                  (if (and (string? date) (not (str/blank? date)))
                    (dispatch! [[:composer/open date t]])
                    (dispatch! [[:composer/open-top t]])))))
    (gobj/set receiver "selectEntry"
              (fn [entry-id]
                (when (and (string? entry-id) (not (str/blank? entry-id)))
                  (dispatch! [[:entry/select entry-id]]))))
    (gobj/set receiver "scrollFocusedIntoView"
              (fn []
                (when-let [el (.-activeElement js/document)]
                  (let [target (or (when (fn? (.-closest el))
                                     (.closest el ".entry-card.is-expanded, .composer-card"))
                                   el)]
                    (when (and target (fn? (.-scrollIntoView target)))
                      (.scrollIntoView target (clj->js {"block" "center"
                                                        "behavior" "smooth"})))))))
    (when-let [vv (gobj/get js/window "visualViewport")]
      (.addEventListener vv "resize"
                         (fn []
                           (when-let [el (.-activeElement js/document)]
                             (let [tag (some-> (.-tagName el) (.toUpperCase))]
                               (when (contains? #{"INPUT" "TEXTAREA"} tag)
                                 (let [target (or (when (fn? (.-closest el))
                                                    (.closest el ".entry-card.is-expanded, .composer-card"))
                                                  el)]
                                   (when (and target (fn? (.-scrollIntoView target)))
                                     (.scrollIntoView target (clj->js {"block" "center"
                                                                       "behavior" "smooth"}))))))))))
    (gobj/set js/window "lifestreamBridge" receiver)))
