(ns lifestream.google
  (:require [clojure.string :as str]
            [goog.object :as gobj]
            [lifestream.model :as model]))

(def ^:private spreadsheet-name "Lifestream")
(def ^:private default-sheet-title "Entries")
(def ^:private last-col "L")

(def ^:private oauth-scopes
  "https://www.googleapis.com/auth/drive.file")

(def ^:private tasks-readonly-scope
  "https://www.googleapis.com/auth/tasks.readonly")

(def ^:private calendar-readonly-scope
  "https://www.googleapis.com/auth/calendar.readonly")

(defn- escape-sheet-title [title]
  (str "'" (str/replace (or title default-sheet-title) #"'" "''") "'"))

(defn- a1-range [sheet-title range-spec]
  (str (escape-sheet-title sheet-title) "!" range-spec))

(defn- safe-user-entered-text [s]
  (let [v (or s "")]
    (if (re-find #"^[=+\-@]" v)
      (str "'" v)
      v)))

(defn- rows-for-user-entered [rows]
  (let [[header & data-rows] rows]
    (into [header]
          (map (fn [r]
                 (-> (vec r)
                     (update 1 safe-user-entered-text)
                     (update 5 safe-user-entered-text)))
               data-rows))))

(defn- api-fetch [access-token url {:keys [method body] :or {method "GET"}}]
  (let [headers (cond-> {"Authorization" (str "Bearer " access-token)}
                  body (assoc "Content-Type" "application/json"))
        opts (cond-> {:method method
                      :headers (clj->js headers)}
               body (assoc :body (.stringify js/JSON (clj->js body))))]
    (-> (js/fetch url (clj->js opts))
        (.then (fn [resp]
                 (-> (.text resp)
                     (.then (fn [txt]
                              (let [data (when-not (str/blank? txt)
                                           (try
                                             (js->clj (.parse js/JSON txt) :keywordize-keys true)
                                             (catch :default _ nil)))]
                                (if (.-ok resp)
                                  data
                                  (let [status (.-status resp)
                                        err-msg (or (get-in data [:error :message])
                                                    (str "Google API request failed (HTTP " status ")"))]
                                    (js/Promise.reject
                                     (ex-info err-msg
                                              {:status status
                                               :unauthorized? (= status 401)
                                               :data data})))))))))))))

(defn- gis-oauth2 []
  (when-let [g (gobj/get js/window "google")]
    (when-let [accounts (gobj/get g "accounts")]
      (gobj/get accounts "oauth2"))))

(defn- wait-for-gis [max-wait-ms on-ready on-timeout]
  (if-let [oauth2 (gis-oauth2)]
    (on-ready oauth2)
    (let [start (.now js/Date)]
      (letfn [(poll []
                (if-let [oauth2 (gis-oauth2)]
                  (on-ready oauth2)
                  (if (< (- (.now js/Date) start) max-wait-ms)
                    (js/setTimeout poll 120)
                    (on-timeout))))]
        (js/setTimeout poll 120)))))

(defn- request-oauth-token!
  [{:keys [client-id scope prompt include-granted? on-success on-error]}]
  (wait-for-gis
   4000
   (fn [oauth2]
     (try
       (let [cfg (clj->js
                  (cond-> {"client_id" client-id
                           "scope" scope
                           "callback"
                           (fn [resp]
                             (if-let [err (gobj/get resp "error")]
                               (on-error (or (gobj/get resp "error_description")
                                             (str "Google sign-in error: " err)))
                               (let [token (gobj/get resp "access_token")
                                     expires-in (or (gobj/get resp "expires_in") 3600)
                                     expires-at (+ (.now js/Date) (* expires-in 1000))]
                                 (on-success {:access-token token
                                              :expires-at expires-at}))))
                           "error_callback"
                           (fn [err]
                             (let [t (when err (gobj/get err "type"))]
                               (on-error
                                (case t
                                  "popup_closed" "Google sign-in window was closed before completing."
                                  "popup_failed_to_open" "Sign-in popup was blocked by your browser. Please allow popups for this site."
                                  "Google sign-in could not be completed."))))}
                    include-granted? (assoc "include_granted_scopes" true)))
             client (js-invoke oauth2 "initTokenClient" cfg)]
         (js-invoke client "requestAccessToken" (clj->js {"prompt" (or prompt "")})))
       (catch :default e
         (on-error (or (.-message e) "Failed to initialize Google sign-in.")))))
   (fn []
     (on-error "Google Identity Services failed to load. Check your internet connection and reload the page."))))

(defn sign-in!
  "Prompts the user to sign into Google via Google Identity Services OAuth2 token flow."
  [{:keys [client-id prompt on-success on-error]}]
  (request-oauth-token!
   {:client-id client-id
    :scope oauth-scopes
    :prompt (or prompt "select_account")
    :on-success on-success
    :on-error on-error}))

(defn silent-refresh!
  "Attempts a non-interactive token refresh after page reload when the cached token expired."
  [{:keys [client-id on-success on-error]}]
  (request-oauth-token!
   {:client-id client-id
    :scope oauth-scopes
    :prompt ""
    :on-success #(on-success (assoc % :silent? true))
    :on-error on-error}))

(defn request-tasks-token!
  "Requests incremental read-only access to Google Tasks only when importing tasks."
  [{:keys [client-id on-success on-error]}]
  (request-oauth-token!
   {:client-id client-id
    :scope tasks-readonly-scope
    :prompt ""
    :include-granted? true
    :on-success on-success
    :on-error on-error}))

(defn request-calendar-token!
  "Requests incremental read-only access to Google Calendar only when importing events."
  [{:keys [client-id on-success on-error]}]
  (request-oauth-token!
   {:client-id client-id
    :scope calendar-readonly-scope
    :prompt ""
    :include-granted? true
    :on-success on-success
    :on-error on-error}))

(defn revoke-token! [access-token]
  (when-let [oauth2 (gis-oauth2)]
    (when (and access-token (fn? (gobj/get oauth2 "revoke")))
      (try
        (js-invoke oauth2 "revoke" access-token (fn [] nil))
        (catch :default _ nil)))))

;; --- Google Sheet Styling ---

(defn- col-width-req [sheet-id col-idx px]
  {:updateDimensionProperties
   {:range {:sheetId sheet-id
            :dimension "COLUMNS"
            :startIndex col-idx
            :endIndex (inc col-idx)}
    :properties {:pixelSize px}
    :fields "pixelSize"}})

(defn- build-sheet-styling-requests [sheet-id]
  (let [grid (fn [r1 r2 c1 c2]
               (cond-> {:sheetId sheet-id
                        :startRowIndex r1
                        :startColumnIndex c1
                        :endColumnIndex c2}
                 r2 (assoc :endRowIndex r2)))]
    [;; Freeze header row
     {:updateSheetProperties
      {:properties {:sheetId sheet-id
                    :gridProperties {:frozenRowCount 1}}
       :fields "gridProperties.frozenRowCount"}}

     ;; Header row styling (bold, soft slate background, subtle bottom border)
     {:repeatCell
      {:range (grid 0 1 0 12)
       :cell {:userEnteredFormat
              {:backgroundColor {:red 0.945 :green 0.961 :blue 0.976}
               :textFormat {:bold true
                            :fontSize 10
                            :foregroundColor {:red 0.11 :green 0.098 :blue 0.09}}
               :verticalAlignment "MIDDLE"
               :borders {:bottom {:style "SOLID"
                                  :color {:red 0.80 :green 0.82 :blue 0.85}}}}}
       :fields "userEnteredFormat(backgroundColor,textFormat,verticalAlignment,borders)"}}

     ;; Data rows base vertical alignment (top-aligned for wrapped multi-line entries)
     {:repeatCell
      {:range (grid 1 nil 0 12)
       :cell {:userEnteredFormat {:verticalAlignment "TOP"}}
       :fields "userEnteredFormat.verticalAlignment"}}

     ;; Column A (date): formatted as YYYY-MM-DD date
     {:repeatCell
      {:range (grid 1 nil 0 1)
       :cell {:userEnteredFormat {:numberFormat {:type "DATE" :pattern "yyyy-mm-dd"}}}
       :fields "userEnteredFormat.numberFormat"}}

     ;; Column B (text): wrap text cleanly
     {:repeatCell
      {:range (grid 1 nil 1 2)
       :cell {:userEnteredFormat {:wrapStrategy "WRAP"}}
       :fields "userEnteredFormat.wrapStrategy"}}

     ;; Column C (completed): centered boolean formatting
     {:repeatCell
      {:range (grid 1 nil 2 3)
       :cell {:userEnteredFormat {:horizontalAlignment "CENTER"}}
       :fields "userEnteredFormat.horizontalAlignment"}}

     ;; Column D (type): dropdown data validation for event / observation / task
     {:setDataValidation
      {:range (grid 1 nil 3 4)
       :rule {:condition {:type "ONE_OF_LIST"
                          :values [{:userEnteredValue "event"}
                                   {:userEnteredValue "observation"}
                                   {:userEnteredValue "task"}]}
              :showCustomUi true
              :strict false}}}

     ;; Column E (time): time format HH:MM
     {:repeatCell
      {:range (grid 1 nil 4 5)
       :cell {:userEnteredFormat {:numberFormat {:type "TIME" :pattern "hh:mm"}}}
       :fields "userEnteredFormat.numberFormat"}}

     ;; Column F (tags): wrap text
     {:repeatCell
      {:range (grid 1 nil 5 6)
       :cell {:userEnteredFormat {:wrapStrategy "WRAP"}}
       :fields "userEnteredFormat.wrapStrategy"}}

     ;; Column G (recurrence): dropdown data validation
     {:setDataValidation
      {:range (grid 1 nil 6 7)
       :rule {:condition {:type "ONE_OF_LIST"
                          :values [{:userEnteredValue "daily"}
                                   {:userEnteredValue "weekdays"}
                                   {:userEnteredValue "weekly"}
                                   {:userEnteredValue "monthly"}
                                   {:userEnteredValue "yearly"}]}
              :showCustomUi true
              :strict false}}}

     ;; Columns H-L (secondary/metadata columns): subtle muted text color
     {:repeatCell
      {:range (grid 1 nil 7 12)
       :cell {:userEnteredFormat
              {:textFormat {:foregroundColor {:red 0.45 :green 0.43 :blue 0.41}
                            :fontSize 9}}}
       :fields "userEnteredFormat.textFormat"}}

     ;; Column widths (text wide; user-facing fields spacious; metadata compact)
     (col-width-req sheet-id 0 115)  ;; date
     (col-width-req sheet-id 1 420)  ;; text
     (col-width-req sheet-id 2 95)   ;; completed
     (col-width-req sheet-id 3 125)  ;; type
     (col-width-req sheet-id 4 85)   ;; time
     (col-width-req sheet-id 5 180)  ;; tags
     (col-width-req sheet-id 6 120)  ;; recurrence
     (col-width-req sheet-id 7 150)  ;; completed_dates
     (col-width-req sheet-id 8 70)   ;; order
     (col-width-req sheet-id 9 180)  ;; id
     (col-width-req sheet-id 10 165) ;; created_at
     (col-width-req sheet-id 11 165) ;; updated_at
     ]))

(defn apply-sheet-styling!
  "Applies column widths, text wrapping, date/time formatting, dropdown validation, and header styling."
  [access-token spreadsheet-id sheet-id]
  (if (nil? sheet-id)
    (js/Promise.resolve nil)
    (let [url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                   (js/encodeURIComponent spreadsheet-id)
                   ":batchUpdate")]
      (-> (api-fetch access-token url
                     {:method "POST"
                      :body {:requests (build-sheet-styling-requests sheet-id)}})
          (.catch (fn [_] nil))))))

(defn- write-header-row [access-token spreadsheet-id sheet-title]
  (let [rng (a1-range sheet-title (str "A1:" last-col "1"))
        url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                 (js/encodeURIComponent spreadsheet-id)
                 "/values/"
                 (js/encodeURIComponent rng)
                 "?valueInputOption=RAW")]
    (api-fetch access-token url
               {:method "PUT"
                :body {:range rng
                       :majorDimension "ROWS"
                       :values [model/sheet-headers]}})))

(defn- find-lifestream-spreadsheet [access-token]
  (let [q (str "name = '" spreadsheet-name "' and mimeType = 'application/vnd.google-apps.spreadsheet' and trashed = false")
        url (str "https://www.googleapis.com/drive/v3/files?q="
                 (js/encodeURIComponent q)
                 "&fields="
                 (js/encodeURIComponent "files(id,name,modifiedTime)")
                 "&orderBy="
                 (js/encodeURIComponent "modifiedTime desc")
                 "&pageSize=5")]
    (-> (api-fetch access-token url {})
        (.then (fn [res]
                 (first (:files res)))))))

(defn- create-lifestream-spreadsheet [access-token]
  (let [url "https://sheets.googleapis.com/v4/spreadsheets"]
    (-> (api-fetch access-token url
                   {:method "POST"
                    :body {:properties {:title spreadsheet-name}
                           :sheets [{:properties {:title default-sheet-title
                                                  :gridProperties {:frozenRowCount 1}}}]}})
        (.then (fn [sheet]
                 (let [sid (:spreadsheetId sheet)
                       props (get-in sheet [:sheets 0 :properties])
                       title (or (:title props) default-sheet-title)
                       sheet-id (:sheetId props)]
                   (-> (write-header-row access-token sid title)
                       (.then (fn [_] (apply-sheet-styling! access-token sid sheet-id)))
                       (.then (fn [_]
                                {:spreadsheet-id sid
                                 :sheet-title title
                                 :entries []
                                 :row-count 1
                                 :created? true})))))))))

(declare save-entries!)

(defn- load-existing-spreadsheet [access-token spreadsheet-id]
  (let [meta-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                      (js/encodeURIComponent spreadsheet-id)
                      "?fields="
                      (js/encodeURIComponent "properties.title,sheets.properties"))]
    (-> (api-fetch access-token meta-url {})
        (.then (fn [meta]
                 (let [sheets (:sheets meta)
                       entries-sheet (or (some #(when (= (get-in % [:properties :title]) default-sheet-title) %) sheets)
                                         (first sheets))
                       props (:properties entries-sheet)
                       chosen-title (or (:title props) default-sheet-title)
                       sheet-id (:sheetId props)
                       rng (a1-range chosen-title (str "A1:" last-col))
                       vals-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                                     (js/encodeURIComponent spreadsheet-id)
                                     "/values/"
                                     (js/encodeURIComponent rng))]
                   (-> (api-fetch access-token vals-url {})
                       (.then (fn [val-res]
                                (let [rows (or (:values val-res) [])]
                                  (if (empty? rows)
                                    (-> (write-header-row access-token spreadsheet-id chosen-title)
                                        (.then (fn [_] (apply-sheet-styling! access-token spreadsheet-id sheet-id)))
                                        (.then (fn [_]
                                                 {:spreadsheet-id spreadsheet-id
                                                  :sheet-title chosen-title
                                                  :entries []
                                                  :row-count 1
                                                  :created? false})))
                                    (let [entries (model/rows->entries rows)
                                          needs-migration? (not= (first rows) model/sheet-headers)]
                                      (if needs-migration?
                                        ;; Upgrade legacy column order & apply column-specific styling
                                        (-> (save-entries! access-token spreadsheet-id chosen-title entries (count rows))
                                            (.then (fn [save-res]
                                                     (-> (apply-sheet-styling! access-token spreadsheet-id sheet-id)
                                                         (.then (fn [_]
                                                                  {:spreadsheet-id spreadsheet-id
                                                                   :sheet-title chosen-title
                                                                   :entries entries
                                                                   :row-count (:row-count save-res)
                                                                   :created? false}))))))
                                        {:spreadsheet-id spreadsheet-id
                                         :sheet-title chosen-title
                                         :entries entries
                                         :row-count (count rows)
                                         :created? false})))))))))))))

(defn load-or-create-lifestream!
  "Finds the user's 'Lifestream' Google Sheet and loads it, or creates one if it doesn't exist."
  [access-token existing-spreadsheet-id]
  (if existing-spreadsheet-id
    (load-existing-spreadsheet access-token existing-spreadsheet-id)
    (-> (find-lifestream-spreadsheet access-token)
        (.then (fn [file]
                 (if-let [sid (:id file)]
                   (load-existing-spreadsheet access-token sid)
                   (create-lifestream-spreadsheet access-token)))))))

(defn save-entries!
  "Writes all entries cleanly to the Lifestream Google Sheet with USER_ENTERED formatting
   (so dates format as Dates and booleans as booleans) and clears any trailing deleted rows."
  [access-token spreadsheet-id sheet-title entries prev-row-count]
  (let [rows (rows-for-user-entered (model/entries->rows entries))
        new-count (count rows)
        write-rng (a1-range sheet-title (str "A1:" last-col new-count))
        write-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                       (js/encodeURIComponent spreadsheet-id)
                       "/values/"
                       (js/encodeURIComponent write-rng)
                       "?valueInputOption=USER_ENTERED")]
    (-> (api-fetch access-token write-url
                   {:method "PUT"
                    :body {:range write-rng
                           :majorDimension "ROWS"
                           :values rows}})
        (.then (fn [_]
                 (if (> (or prev-row-count 0) new-count)
                   (let [clear-rng (a1-range sheet-title (str "A" (inc new-count) ":" last-col prev-row-count))
                         clear-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                                        (js/encodeURIComponent spreadsheet-id)
                                        "/values/"
                                        (js/encodeURIComponent clear-rng)
                                        ":clear")]
                     (-> (api-fetch access-token clear-url {:method "POST" :body {}})
                         (.then (fn [_] {:row-count new-count}))))
                   {:row-count new-count}))))))

;; --- Google Tasks API v1 Client (Import) ---

(defn fetch-task-lists! [tasks-token]
  (-> (api-fetch tasks-token "https://tasks.googleapis.com/tasks/v1/users/@me/lists?maxResults=100" {})
      (.then (fn [res]
               (mapv (fn [item]
                       {:id (:id item)
                        :title (or (:title item) "Untitled list")})
                     (or (:items res) []))))))

(defn- fetch-tasks-page [tasks-token list-id query-params page-token acc max-items]
  (let [base (str "https://tasks.googleapis.com/tasks/v1/lists/"
                  (js/encodeURIComponent list-id)
                  "/tasks?maxResults=100&" query-params)
        url (if (str/blank? page-token)
              base
              (str base "&pageToken=" (js/encodeURIComponent page-token)))]
    (-> (api-fetch tasks-token url {})
        (.then (fn [res]
                 (let [items (remove :deleted (or (:items res) []))
                       next-acc (into acc items)
                       next-token (:nextPageToken res)]
                   (if (and (not (str/blank? next-token)) (< (count next-acc) max-items))
                     (fetch-tasks-page tasks-token list-id query-params next-token next-acc max-items)
                     next-acc)))))))

(defn fetch-tasks-in-list!
  "Fetches all active tasks PLUS completed/hidden/assigned history so Lifestream can infer
   and recover repeating cadences even in large multi-year lists without truncating active items."
  [tasks-token list-id _include-completed?]
  (-> (js/Promise.all
       #js [(fetch-tasks-page tasks-token list-id "showCompleted=false&showHidden=false&showAssigned=true" nil [] 2000)
            (fetch-tasks-page tasks-token list-id "showCompleted=true&showHidden=true&showAssigned=true" nil [] 5000)])
      (.then (fn [pair]
               (let [active (aget pair 0)
                     all-items (aget pair 1)
                     by-id (reduce (fn [m item]
                                     (if-let [id (:id item)]
                                       (assoc m id item)
                                       m))
                                   {}
                                   (concat all-items active))]
                 (vec (vals by-id)))))))

(defn fetch-tasks-across-lists!
  "Fetches tasks across all given Google Task lists, returning Takeout-shaped {:items [{:title :items}]}."
  [tasks-token lists include-completed?]
  (-> (js/Promise.all
       (clj->js
        (mapv (fn [lst]
                (-> (fetch-tasks-in-list! tasks-token (:id lst) include-completed?)
                    (.then (fn [items]
                             {:kind "tasks#tasks"
                              :id (:id lst)
                              :title (:title lst)
                              :items items}))))
              lists)))
      (.then (fn [arr]
               {:kind "tasks#taskLists"
                :items (vec arr)}))))

;; --- Google Calendar API v3 Client (Import) ---

(defn fetch-calendar-list! [calendar-token]
  (-> (api-fetch calendar-token "https://www.googleapis.com/calendar/v3/users/me/calendarList?maxResults=100" {})
      (.then (fn [res]
               (mapv (fn [item]
                       {:id (:id item)
                        :summary (or (:summaryOverride item) (:summary item) (:id item) "Calendar")
                        :primary? (boolean (:primary item))})
                     (or (:items res) []))))))

(defn- fetch-calendar-events-page [calendar-token calendar-id time-min-iso page-token acc]
  (let [base (str "https://www.googleapis.com/calendar/v3/calendars/"
                  (js/encodeURIComponent calendar-id)
                  "/events?maxResults=250&showDeleted=false"
                  (when-not (str/blank? time-min-iso)
                    (str "&timeMin=" (js/encodeURIComponent (str time-min-iso "T00:00:00Z")))))
        url (if (str/blank? page-token)
              base
              (str base "&pageToken=" (js/encodeURIComponent page-token)))]
    (-> (api-fetch calendar-token url {})
        (.then (fn [res]
                 (let [items (remove #(= "cancelled" (:status %)) (or (:items res) []))
                       next-acc (into acc items)
                       next-token (:nextPageToken res)]
                   (if (and (not (str/blank? next-token)) (< (count next-acc) 2500))
                     (fetch-calendar-events-page calendar-token calendar-id time-min-iso next-token next-acc)
                     next-acc)))))))

(defn fetch-calendar-events!
  "Fetches Google Calendar events (with singleEvents=false so recurring series keep their RRULEs)."
  [calendar-token calendar-id time-min-iso]
  (fetch-calendar-events-page calendar-token calendar-id time-min-iso nil []))
