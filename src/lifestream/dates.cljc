(ns lifestream.dates
  (:require [clojure.string :as str]))

(def ^:private weekday-short
  ["SUN" "MON" "TUE" "WED" "THU" "FRI" "SAT"])

(def ^:private weekday-long
  ["Sunday" "Monday" "Tuesday" "Wednesday" "Thursday" "Friday" "Saturday"])

(def ^:private month-names
  [nil
   "January" "February" "March" "April" "May" "June"
   "July" "August" "September" "October" "November" "December"])

(def ^:private month-short
  [nil
   "Jan" "Feb" "Mar" "Apr" "May" "Jun"
   "Jul" "Aug" "Sep" "Oct" "Nov" "Dec"])

(defn parse-int [s]
  #?(:clj (try (Integer/parseInt s) (catch Exception _ nil))
     :cljs (let [n (js/parseInt s 10)]
             (when-not (js/isNaN n) n))))

(defn pad2 [n]
  (let [s (str n)]
    (if (< (count s) 2) (str "0" s) s)))

(defn pad4 [n]
  (let [s (str n)]
    (case (count s)
      1 (str "000" s)
      2 (str "00" s)
      3 (str "0" s)
      s)))

(defn days-from-civil
  "Returns days since 1970-01-01 for a proleptic Gregorian date."
  [y m d]
  (let [y (if (<= m 2) (dec y) y)
        era (quot (if (>= y 0) y (- y 399)) 400)
        yoe (- y (* era 400))
        doy (+ (quot (+ (* 153 (+ m (if (> m 2) -3 9))) 2) 5) d -1)
        doe (+ (* yoe 365) (quot yoe 4) (- (quot yoe 100)) doy)]
    (+ (* era 146097) doe -719468)))

(defn civil-from-days
  "Converts days since 1970-01-01 back to {:year :month :day}."
  [z]
  (let [z (+ z 719468)
        era (quot (if (>= z 0) z (- z 146096)) 146097)
        doe (- z (* era 146097))
        yoe (quot (+ (- doe (quot doe 1460))
                     (quot doe 36524)
                     (- (quot doe 146096)))
                  365)
        y (+ yoe (* era 400))
        doy (- doe (+ (* 365 yoe) (quot yoe 4) (- (quot yoe 100))))
        mp (quot (+ (* 5 doy) 2) 153)
        d (+ (- doy (quot (+ (* 153 mp) 2) 5)) 1)
        m (+ mp (if (< mp 10) 3 -9))
        y (if (<= m 2) (inc y) y)]
    {:year y :month m :day d}))

(defn parse-date
  "Parses an ISO date string 'YYYY-MM-DD' into {:year :month :day}, or nil."
  [s]
  (when (string? s)
    (when-let [[_ ys ms ds] (re-matches #"^(\d{4})-(\d{2})-(\d{2})$" (str/trim s))]
      (let [y (parse-int ys)
            m (parse-int ms)
            d (parse-int ds)]
        (when (and y m d (<= 1 m 12) (<= 1 d 31))
          (let [roundtrip (civil-from-days (days-from-civil y m d))]
            (when (= {:year y :month m :day d} roundtrip)
              roundtrip)))))))

(defn valid-date? [s]
  (boolean (parse-date s)))

(defn normalize-date
  "Accepts 'YYYY-MM-DD', 'YYYY/MM/DD', or 'M/D/YYYY' and returns canonical 'YYYY-MM-DD', or nil."
  [s]
  (when (string? s)
    (let [trimmed (str/trim s)]
      (cond
        (valid-date? trimmed) trimmed

        :else
        (or (when-let [[_ ys ms ds] (re-matches #"^(\d{4})/(\d{1,2})/(\d{1,2})$" trimmed)]
              (let [cand (str ys "-" (pad2 (parse-int ms)) "-" (pad2 (parse-int ds)))]
                (when (valid-date? cand) cand)))
            (when-let [[_ ms ds ys] (re-matches #"^(\d{1,2})/(\d{1,2})/(\d{4})$" trimmed)]
              (let [cand (str ys "-" (pad2 (parse-int ms)) "-" (pad2 (parse-int ds)))]
                (when (valid-date? cand) cand))))))))

(defn days-in-month [year month]
  (let [next-y (if (= month 12) (inc year) year)
        next-m (if (= month 12) 1 (inc month))]
    (- (days-from-civil next-y next-m 1)
       (days-from-civil year month 1))))

(defn format-date [{:keys [year month day]}]
  (str (pad4 year) "-" (pad2 month) "-" (pad2 day)))

(defn iso->days [iso]
  (when-let [{:keys [year month day]} (parse-date iso)]
    (days-from-civil year month day)))

(defn days->iso [z]
  (format-date (civil-from-days z)))

(defn add-days [iso n]
  (when-let [z (iso->days iso)]
    (days->iso (+ z n))))

(defn diff-days
  "Returns integer number of days from iso-a to iso-b (positive if b is after a)."
  [iso-a iso-b]
  (when-let [za (iso->days iso-a)]
    (when-let [zb (iso->days iso-b)]
      (- zb za))))

(defn date-range
  "Returns a vector of ISO date strings from start-iso to end-iso inclusive."
  [start-iso end-iso]
  (if-let [za (iso->days start-iso)]
    (if-let [zb (iso->days end-iso)]
      (if (<= za zb)
        (mapv days->iso (range za (inc zb)))
        [])
      [])
    []))

(defn weekday-index
  "0 = Sunday .. 6 = Saturday"
  [iso]
  (when-let [z (iso->days iso)]
    (mod (+ z 4) 7)))

(defn weekday-short-name [iso]
  (when-let [idx (weekday-index iso)]
    (nth weekday-short idx)))

(defn weekday-long-name [iso]
  (when-let [idx (weekday-index iso)]
    (nth weekday-long idx)))

(defn month-year-key [iso]
  (when-let [{:keys [year month]} (parse-date iso)]
    (str (pad4 year) "-" (pad2 month))))

(defn format-month-year [iso]
  (when-let [{:keys [year month]} (parse-date iso)]
    (str (nth month-names month) " " year)))

(defn format-short-date [iso]
  (when-let [{:keys [month day]} (parse-date iso)]
    (str (nth month-short month) " " day)))

(defn format-full-date [iso]
  (when-let [{:keys [year month day]} (parse-date iso)]
    (str (weekday-long-name iso) ", " (nth month-names month) " " day ", " year)))

(defn day-number [iso]
  (:day (parse-date iso)))

(defn normalize-time
  "Normalizes 'H:MM' or 'HH:MM' to 'HH:MM', or returns empty string if invalid/blank."
  [s]
  (if (or (nil? s) (str/blank? s))
    ""
    (if-let [[_ hs ms] (re-matches #"^(\d{1,2}):(\d{2})(?::\d{2})?$" (str/trim s))]
      (let [h (parse-int hs)
            m (parse-int ms)]
        (if (and h m (<= 0 h 23) (<= 0 m 59))
          (str (pad2 h) ":" (pad2 m))
          ""))
      "")))

(defn format-time-12h
  "Formats '14:30' -> '2:30 PM', '09:05' -> '9:05 AM', '' -> ''."
  [t]
  (let [norm (normalize-time t)]
    (if (str/blank? norm)
      ""
      (let [[hs ms] (str/split norm #":")
            h (parse-int hs)
            period (if (< h 12) "AM" "PM")
            h12 (cond
                  (zero? h) 12
                  (> h 12) (- h 12)
                  :else h)]
        (str h12 ":" ms " " period)))))

(defn today-iso []
  #?(:clj (str (java.time.LocalDate/now))
     :cljs (let [d (js/Date.)]
             (format-date {:year (.getFullYear d)
                           :month (inc (.getMonth d))
                           :day (.getDate d)}))))

(defn now-iso []
  #?(:clj (str (java.time.Instant/now))
     :cljs (.toISOString (js/Date.))))

(defn current-time-hhmm []
  #?(:clj (let [t (java.time.LocalTime/now)]
            (str (pad2 (.getHour t)) ":" (pad2 (.getMinute t))))
     :cljs (let [d (js/Date.)]
             (str (pad2 (.getHours d)) ":" (pad2 (.getMinutes d))))))

(def recurrence-options
  ["" "daily" "weekdays" "weekly" "custom-days" "monthly" "yearly"])

(def recurrence-labels
  {"" "Does not repeat"
   "daily" "Daily"
   "weekdays" "Weekdays"
   "weekly" "Weekly"
   "custom-days" "Specific days…"
   "monthly" "Monthly"
   "yearly" "Yearly"})

(def weekday-keys
  ["sun" "mon" "tue" "wed" "thu" "fri" "sat"])

(def weekday-display
  [{:key "sun" :short "Sun" :letter "S" :long "Sunday"}
   {:key "mon" :short "Mon" :letter "M" :long "Monday"}
   {:key "tue" :short "Tue" :letter "T" :long "Tuesday"}
   {:key "wed" :short "Wed" :letter "W" :long "Wednesday"}
   {:key "thu" :short "Thu" :letter "T" :long "Thursday"}
   {:key "fri" :short "Fri" :letter "F" :long "Friday"}
   {:key "sat" :short "Sat" :letter "S" :long "Saturday"}])

(def ^:private weekday-short-by-key
  (into {} (map (juxt :key :short) weekday-display)))

(def ^:private weekday-key-order
  (into {} (map-indexed (fn [i k] [k i]) weekday-keys)))

(defn weekday-key [iso]
  (when-let [idx (weekday-index iso)]
    (nth weekday-keys idx)))

(defn custom-days-recurrence? [r]
  (and (string? r) (str/starts-with? (str/lower-case (str/trim r)) "days:")))

(defn parse-recurrence-days
  "Extracts the set of weekday keys (e.g. #{\"mon\" \"tue\" \"thu\"}) from 'days:mon,tue,thu'."
  [r]
  (if-not (custom-days-recurrence? r)
    #{}
    (let [body (subs (str/lower-case (str/trim r)) 5)]
      (->> (str/split body #",")
           (map str/trim)
           (filter #(contains? weekday-key-order %))
           set))))

(defn format-recurrence-days
  "Formats a set/seq of weekday keys into canonical 'days:mon,tue,thu', or '' if empty."
  [day-keys]
  (let [valid (->> day-keys
                   (map #(str/lower-case (str/trim (str %))))
                   (filter #(contains? weekday-key-order %))
                   distinct
                   (sort-by weekday-key-order))]
    (if (empty? valid)
      ""
      (str "days:" (str/join "," valid)))))

(defn normalize-recurrence [r]
  (let [s (if (string? r) (str/lower-case (str/trim r)) "")]
    (cond
      (contains? #{"daily" "weekdays" "weekly" "monthly" "yearly"} s) s
      (str/starts-with? s "days:") (format-recurrence-days (parse-recurrence-days s))
      :else "")))

(defn recurrence-select-value
  "Maps a stored recurrence value to the <select> dropdown option key."
  [r]
  (let [norm (normalize-recurrence r)]
    (if (custom-days-recurrence? norm)
      "custom-days"
      norm)))

(defn format-recurrence-label
  "Returns a human-readable badge label for any recurrence rule."
  [r]
  (let [norm (normalize-recurrence r)]
    (cond
      (str/blank? norm) ""
      (custom-days-recurrence? norm)
      (->> (parse-recurrence-days norm)
           (sort-by weekday-key-order)
           (map weekday-short-by-key)
           (str/join ", "))
      :else (get recurrence-labels norm norm))))

(defn recurrence-matches?
  "Returns true if an entry starting on `start-iso` with `recurrence` occurs on `target-iso`."
  [start-iso recurrence target-iso]
  (let [rec (normalize-recurrence recurrence)]
    (cond
      (or (not (valid-date? start-iso)) (not (valid-date? target-iso)))
      false

      (str/blank? rec)
      (= start-iso target-iso)

      (neg? (compare target-iso start-iso))
      false

      (custom-days-recurrence? rec)
      (contains? (parse-recurrence-days rec) (weekday-key target-iso))

      :else
      (let [{sy :year sm :month sd :day} (parse-date start-iso)
            {ty :year tm :month td :day} (parse-date target-iso)]
        (case rec
          "daily" true
          "weekdays" (contains? #{1 2 3 4 5} (weekday-index target-iso))
          "weekly" (= (weekday-index start-iso) (weekday-index target-iso))
          "monthly" (= td (min sd (days-in-month ty tm)))
          "yearly" (and (= sm tm) (= td (min sd (days-in-month ty tm))))
          false)))))
