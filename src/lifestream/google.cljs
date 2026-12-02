(ns lifestream.google
  (:require [clojure.string :as str]
            [goog.object :as gobj]
            [lifestream.model :as model]))

(def ^:private spreadsheet-name "Lifestream")
(def ^:private default-sheet-title "Entries")

(def ^:private oauth-scopes
  "https://www.googleapis.com/auth/drive.file")

(defn- escape-sheet-title [title]
  (str "'" (str/replace (or title default-sheet-title) #"'" "''") "'"))

(defn- a1-range [sheet-title range-spec]
  (str (escape-sheet-title sheet-title) "!" range-spec))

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

(defn sign-in!
  "Prompts the user to sign into Google via Google Identity Services OAuth2 token flow."
  [{:keys [client-id prompt on-success on-error]}]
  (let [oauth2 (gis-oauth2)]
    (if-not oauth2
      (on-error "Google Identity Services failed to load. Check your internet connection and reload the page.")
      (try
        (let [cfg (clj->js
                   {"client_id" client-id
                    "scope" oauth-scopes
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
                           "Google sign-in could not be completed."))))})
              client (js-invoke oauth2 "initTokenClient" cfg)]
          (js-invoke client "requestAccessToken" (clj->js {"prompt" (or prompt "select_account")})))
        (catch :default e
          (on-error (or (.-message e) "Failed to initialize Google sign-in.")))))))

(defn revoke-token! [access-token]
  (when-let [oauth2 (gis-oauth2)]
    (when (and access-token (fn? (gobj/get oauth2 "revoke")))
      (try
        (js-invoke oauth2 "revoke" access-token (fn [] nil))
        (catch :default _ nil)))))

(defn- write-header-row [access-token spreadsheet-id sheet-title]
  (let [rng (a1-range sheet-title "A1:I1")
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
                       title (or (get-in sheet [:sheets 0 :properties :title])
                                 default-sheet-title)]
                   (-> (write-header-row access-token sid title)
                       (.then (fn [_]
                                {:spreadsheet-id sid
                                 :sheet-title title
                                 :entries []
                                 :row-count 1
                                 :created? true})))))))))

(defn- load-existing-spreadsheet [access-token spreadsheet-id]
  (let [meta-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                      (js/encodeURIComponent spreadsheet-id)
                      "?fields="
                      (js/encodeURIComponent "properties.title,sheets.properties"))]
    (-> (api-fetch access-token meta-url {})
        (.then (fn [meta]
                 (let [sheets (:sheets meta)
                       entries-sheet (some #(when (= (get-in % [:properties :title]) default-sheet-title) %) sheets)
                       chosen-title (or (get-in entries-sheet [:properties :title])
                                        (get-in (first sheets) [:properties :title])
                                        default-sheet-title)
                       rng (a1-range chosen-title "A1:I")
                       vals-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                                     (js/encodeURIComponent spreadsheet-id)
                                     "/values/"
                                     (js/encodeURIComponent rng))]
                   (-> (api-fetch access-token vals-url {})
                       (.then (fn [val-res]
                                (let [rows (or (:values val-res) [])]
                                  (if (empty? rows)
                                    (-> (write-header-row access-token spreadsheet-id chosen-title)
                                        (.then (fn [_]
                                                 {:spreadsheet-id spreadsheet-id
                                                  :sheet-title chosen-title
                                                  :entries []
                                                  :row-count 1
                                                  :created? false})))
                                    {:spreadsheet-id spreadsheet-id
                                     :sheet-title chosen-title
                                     :entries (model/rows->entries rows)
                                     :row-count (count rows)
                                     :created? false})))))))))))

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
  "Writes all entries cleanly to the Lifestream Google Sheet and clears any trailing deleted rows."
  [access-token spreadsheet-id sheet-title entries prev-row-count]
  (let [rows (model/entries->rows entries)
        new-count (count rows)
        write-rng (a1-range sheet-title (str "A1:I" new-count))
        write-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                       (js/encodeURIComponent spreadsheet-id)
                       "/values/"
                       (js/encodeURIComponent write-rng)
                       "?valueInputOption=RAW")]
    (-> (api-fetch access-token write-url
                   {:method "PUT"
                    :body {:range write-rng
                           :majorDimension "ROWS"
                           :values rows}})
        (.then (fn [_]
                 (if (> (or prev-row-count 0) new-count)
                   (let [clear-rng (a1-range sheet-title (str "A" (inc new-count) ":I" prev-row-count))
                         clear-url (str "https://sheets.googleapis.com/v4/spreadsheets/"
                                        (js/encodeURIComponent spreadsheet-id)
                                        "/values/"
                                        (js/encodeURIComponent clear-rng)
                                        ":clear")]
                     (-> (api-fetch access-token clear-url {:method "POST" :body {}})
                         (.then (fn [_] {:row-count new-count}))))
                   {:row-count new-count}))))))
