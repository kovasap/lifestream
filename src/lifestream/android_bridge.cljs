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
(defn gtasks-load-lists! [] (call-native! "loadGoogleTaskLists"))
(defn gtasks-import! [list-id list-name include-completed?]
  (call-native! "importGoogleTasks" (str list-id) (str (or list-name "")) (boolean include-completed?)))
(defn gcal-load-calendars! [] (call-native! "loadGoogleCalendars"))
(defn gcal-import! [calendar-id calendar-name range-min-date]
  (call-native! "importGoogleCalendarEvents" (str calendar-id) (str (or calendar-name "")) (str (or range-min-date ""))))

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
             "tags" (vec (or (:tags e) []))
             "recurrence" (or (:recurrence e) "")
             "completedDates" (vec (sort (or (:completed-dates e) #{})))
             "createdAt" (or (:created-at e) "")
             "updatedAt" (or (:updated-at e) "")})
          entries))))

(defn save-entries! [entries]
  (call-native! "saveEntries" (entries->json entries)))

(defn ideas->json [ideas]
  (.stringify
   js/JSON
   (clj->js
    (mapv (fn [idea]
            {"id" (:id idea)
             "text" (or (:text idea) "")
             "size" (get model/idea-size-wire (model/normalize-idea-size (:size idea)) "medium")
             "tags" (vec (or (:tags idea) []))
             "order" (or (:order idea) 0.0)
             "completed" (boolean (:completed idea))
             "iceboxed" (boolean (:iceboxed idea))
             "createdAt" (or (:created-at idea) "")
             "updatedAt" (or (:updated-at idea) "")})
          ideas))))

(defn save-ideas! [ideas]
  (call-native! "saveIdeas" (ideas->json ideas)))

(defn habits->json [habits]
  (.stringify
   js/JSON
   (clj->js
    (mapv (fn [h]
            {"id" (:id h)
             "timing" (model/normalize-habit-timing (:timing h))
             "trigger" (or (:trigger h) "")
             "actions" (vec (or (:actions h) [""]))
             "order" (or (:order h) 0.0)
             "createdAt" (or (:created-at h) "")
             "updatedAt" (or (:updated-at h) "")})
          habits))))

(defn save-habits! [habits]
  (call-native! "saveHabits" (habits->json habits)))

(defn save-settings! [{:keys [ideas-panel-position ideas-panel-collapsed? habits-panel-collapsed? theme]}]
  (call-native! "saveSettings"
                (.stringify js/JSON
                            (clj->js {"ideasPanelPosition" (name (model/normalize-ideas-panel-position ideas-panel-position))
                                      "ideasPanelCollapsed" (boolean ideas-panel-collapsed?)
                                      "habitsPanelCollapsed" (if (some? habits-panel-collapsed?)
                                                               (boolean habits-panel-collapsed?)
                                                               true)
                                      "theme" (model/normalize-theme theme)}))))

(defn- json-habit->habit [m]
  (model/make-habit
   {:id (get m "id")
    :timing (get m "timing")
    :trigger (get m "trigger")
    :actions (get m "actions")
    :order (get m "order")
    :created-at (get m "createdAt")
    :updated-at (get m "updatedAt")}))

(defn- json-idea->idea [m]
  (model/make-idea
   {:id (get m "id")
    :text (get m "text")
    :size (get m "size")
    :tags (get m "tags")
    :order (get m "order")
    :completed (boolean (get m "completed"))
    :iceboxed (boolean (get m "iceboxed"))
    :created-at (get m "createdAt")
    :updated-at (get m "updatedAt")}))

(defn- json-entry->entry [m]
  (model/make-entry
   {:id (get m "id")
    :type (get m "type")
    :date (get m "date")
    :time (get m "time")
    :order (get m "order")
    :text (get m "text")
    :completed (get m "completed")
    :tags (get m "tags")
    :recurrence (get m "recurrence")
    :completed-dates (get m "completedDates")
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
                        ideas (when-let [is (get raw "ideas")]
                                (mapv json-idea->idea is))
                        habits (when-let [hs (get raw "habits")]
                                 (mapv json-habit->habit hs))
                        payload (cond-> {}
                                  (contains? raw "storageMode")
                                  (assoc :storage-mode (parse-kw (get raw "storageMode")))
                                  (contains? raw "authStatus")
                                  (assoc :auth-status (parse-kw (get raw "authStatus")))
                                  (some? entries)
                                  (assoc :entries entries)
                                  (some? ideas)
                                  (assoc :ideas ideas)
                                  (some? habits)
                                  (assoc :habits habits)
                                  (contains? raw "spreadsheetId")
                                  (assoc :spreadsheet-id (get raw "spreadsheetId"))
                                  (contains? raw "sheetTitle")
                                  (assoc :sheet-title (get raw "sheetTitle"))
                                  (contains? raw "ideasSheetTitle")
                                  (assoc :ideas-sheet-title (get raw "ideasSheetTitle"))
                                  (contains? raw "habitsSheetTitle")
                                  (assoc :habits-sheet-title (get raw "habitsSheetTitle"))
                                  (contains? raw "settingsSheetTitle")
                                  (assoc :settings-sheet-title (get raw "settingsSheetTitle"))
                                  (contains? raw "ideasPanelPosition")
                                  (assoc :ideas-panel-position (model/normalize-ideas-panel-position (get raw "ideasPanelPosition")))
                                  (contains? raw "ideasPanelCollapsed")
                                  (assoc :ideas-panel-collapsed? (boolean (get raw "ideasPanelCollapsed")))
                                  (contains? raw "habitsPanelCollapsed")
                                  (assoc :habits-panel-collapsed? (boolean (get raw "habitsPanelCollapsed")))
                                  (contains? raw "theme")
                                  (assoc :theme (model/normalize-theme (get raw "theme")))
                                  (contains? raw "offline")
                                  (assoc :offline? (boolean (get raw "offline")))
                                  (contains? raw "pendingSync")
                                  (assoc :pending-sync? (boolean (get raw "pendingSync")))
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
    (gobj/set receiver "openIdeas"
              (fn []
                (dispatch! [[:ui/set-mobile-pane :ideas]])))
    (gobj/set receiver "openIdeaComposer"
              (fn []
                (dispatch! [[:idea/open-composer]])))
    (gobj/set receiver "selectIdea"
              (fn [idea-id]
                (if (and (string? idea-id) (not (str/blank? idea-id)))
                  (dispatch! [[:idea/select idea-id]])
                  (dispatch! [[:ui/set-mobile-pane :ideas]]))))
    (gobj/set receiver "receiveTaskLists"
              (fn [json-str]
                (try
                  (let [lists (js->clj (.parse js/JSON json-str) :keywordize-keys true)]
                    (dispatch! [[:gtasks/lists-loaded {:lists lists}]]))
                  (catch :default e
                    (dispatch! [[:gtasks/error (or (.-message e) "Failed to parse Google Task lists.")]])))))
    (gobj/set receiver "receiveImportedTasks"
              (fn [json-str list-name include-completed]
                (try
                  (let [parsed (js->clj (.parse js/JSON json-str) :keywordize-keys true)]
                    (if (map? parsed)
                      (dispatch! [[:gtasks/import-completed {:takeout parsed
                                                             :list-name list-name
                                                             :include-completed? (boolean include-completed)}]])
                      (dispatch! [[:gtasks/import-completed {:tasks parsed
                                                             :list-name list-name
                                                             :include-completed? (boolean include-completed)}]])))
                  (catch :default e
                    (dispatch! [[:gtasks/error (or (.-message e) "Failed to parse imported tasks.")]])))))
    (gobj/set receiver "receiveTasksError"
              (fn [msg]
                (dispatch! [[:gtasks/error (or msg "Google Tasks import failed.")]])))
    (gobj/set receiver "receiveCalendarList"
              (fn [json-str]
                (try
                  (let [cals (js->clj (.parse js/JSON json-str) :keywordize-keys true)]
                    (dispatch! [[:gcal/calendars-loaded {:calendars cals}]]))
                  (catch :default e
                    (dispatch! [[:gcal/error (or (.-message e) "Failed to parse Google Calendars.")]])))))
    (gobj/set receiver "receiveImportedCalendarEvents"
              (fn [json-str calendar-name range-min-date]
                (try
                  (let [events (js->clj (.parse js/JSON json-str) :keywordize-keys true)
                        min-d (when (and (string? range-min-date) (not (str/blank? range-min-date)))
                                range-min-date)]
                    (dispatch! [[:gcal/events-loaded {:events events
                                                      :calendar-name calendar-name
                                                      :range-min-date min-d}]]))
                  (catch :default e
                    (dispatch! [[:gcal/error (or (.-message e) "Failed to parse imported calendar events.")]])))))
    (gobj/set receiver "receiveCalendarError"
              (fn [msg]
                (dispatch! [[:gcal/error (or msg "Google Calendar import failed.")]])))
    (gobj/set receiver "scrollFocusedIntoView"
              (fn []
                (when-let [el (.-activeElement js/document)]
                  (let [target (or (when (fn? (.-closest el))
                                     (.closest el ".entry-row-wrap, .composer-card"))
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
                                                    (.closest el ".entry-row-wrap, .composer-card"))
                                                  el)]
                                   (when (and target (fn? (.-scrollIntoView target)))
                                     (.scrollIntoView target (clj->js {"block" "center"
                                                                       "behavior" "smooth"}))))))))))
    (gobj/set js/window "lifestreamBridge" receiver)))
