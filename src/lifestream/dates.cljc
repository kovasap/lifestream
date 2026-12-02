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
