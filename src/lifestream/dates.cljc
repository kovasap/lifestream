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

(defn parse-iso-datetime-local
  "Parses an RFC 3339 dateTime string (e.g. '2026-12-10T14:30:00-08:00' or '...Z')
   into {:date 'YYYY-MM-DD' :time 'HH:MM'}. Preserves explicit local offsets as-is;
   converts UTC 'Z' timestamps to local time in CLJS."
  [dt-str]
  (when (string? dt-str)
    (let [s (str/trim dt-str)]
      (cond
        #?@(:cljs
            [(and (str/ends-with? (str/upper-case s) "Z")
                  (re-find #"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}" s))
             (let [d (js/Date. s)]
               (if (js/isNaN (.getTime d))
                 nil
                 {:date (format-date {:year (.getFullYear d)
                                      :month (inc (.getMonth d))
                                      :day (.getDate d)})
                  :time (str (pad2 (.getHours d)) ":" (pad2 (.getMinutes d)))}))])

        :else
        (when-let [[_ d-part t-part] (re-find #"^(\d{4}-\d{2}-\d{2})T(\d{2}:\d{2})" s)]
          (when (valid-date? d-part)
            {:date d-part :time (normalize-time t-part)}))))))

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
  ["" "daily" "weekdays" "weekly" "custom-days" "monthly" "yearly" "custom"])

(def recurrence-labels
  {"" "Does not repeat"
   "daily" "Daily"
   "weekdays" "Weekdays"
   "weekly" "Weekly"
   "custom-days" "Specific days…"
   "monthly" "Monthly"
   "yearly" "Yearly"
   "custom" "Custom…"})

(def nth-weekday-options
  [[1 "1st"]
   [2 "2nd"]
   [3 "3rd"]
   [4 "4th"]
   [-1 "Last"]])

(def ^:private nth-weekday-labels
  {1 "1st" 2 "2nd" 3 "3rd" 4 "4th" 5 "5th" -1 "last"})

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

(defn split-recurrence-until
  "Splits an optional '|until:YYYY-MM-DD' suffix from a recurrence string, returning
   {:base <rule-without-until> :until <normalized-iso-or-nil>}."
  [r]
  (if-not (string? r)
    {:base "" :until nil}
    (let [s (str/trim r)]
      (if-let [[_ base until-raw] (re-matches #"(?i)^(.*?)\|until:([^\s|]+)$" s)]
        {:base (str/trim base)
         :until (normalize-date until-raw)}
        {:base s :until nil}))))

(defn recurrence-until [r]
  (:until (split-recurrence-until r)))

(defn recurrence-base [r]
  (:base (split-recurrence-until r)))

(defn custom-days-recurrence? [r]
  (let [b (recurrence-base r)]
    (and (string? b) (str/starts-with? (str/lower-case (str/trim b)) "days:"))))

(defn parse-recurrence-days
  "Extracts the set of weekday keys (e.g. #{\"mon\" \"tue\" \"thu\"}) from 'days:mon,tue,thu'."
  [r]
  (let [b (recurrence-base r)]
    (if-not (custom-days-recurrence? b)
      #{}
      (let [body (subs (str/lower-case (str/trim b)) 5)]
        (->> (str/split body #",")
             (map str/trim)
             (filter #(contains? weekday-key-order %))
             set)))))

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

(defn nth-weekday-day-of-month
  "Returns the day-of-month (1..31) for the `nth` (1..5 or -1 for last) `wd-key`
   in `(year, month)`, or nil if it does not exist."
  [year month nth-val wd-key]
  (when-let [wd-idx (get weekday-key-order wd-key)]
    (let [dim (days-in-month year month)]
      (if (= nth-val -1)
        (let [last-wd (weekday-index (format-date {:year year :month month :day dim}))]
          (- dim (mod (- last-wd wd-idx) 7)))
        (when (and (integer? nth-val) (<= 1 nth-val 5))
          (let [first-wd (weekday-index (format-date {:year year :month month :day 1}))
                first-match (inc (mod (- wd-idx first-wd) 7))
                dom (+ first-match (* (dec nth-val) 7))]
            (when (<= dom dim) dom)))))))

(defn parse-custom-recurrence
  "Parses a custom recurrence string 'every:<N><unit>[:<spec>]' into a map:
   - {:interval N :unit :days}
   - {:interval N :unit :weeks :days #{\"sun\" ...}}
   - {:interval N :unit :months :month-mode :day-of-month :day 4} (or :day nil)
   - {:interval N :unit :months :month-mode :nth-weekday :nth 1 :weekday \"sat\"}
   - {:interval N :unit :years}
   Returns nil if `r` is not an `every:` rule."
  [r]
  (let [b (recurrence-base r)]
    (when (and (string? b) (not (str/blank? b)))
      (let [s (str/lower-case (str/trim b))]
      (when-let [[_ n-str u-str spec] (re-matches #"^every:(\d{1,2})([dwmy])(?::([a-z0-9,-]+))?$" s)]
        (let [n (parse-int n-str)]
          (when (and n (<= 1 n 99))
            (case u-str
              "d" {:interval n :unit :days}

              "w" (let [days (if (str/blank? spec)
                               #{}
                               (->> (str/split spec #",")
                                    (map str/trim)
                                    (filter #(contains? weekday-key-order %))
                                    set))]
                    {:interval n :unit :weeks :days days})

              "m" (cond
                    (str/blank? spec)
                    {:interval n :unit :months :month-mode :day-of-month :day nil}

                    (re-matches #"^\d{1,2}$" spec)
                    (let [d (parse-int spec)]
                      (when (and d (<= 1 d 31))
                        {:interval n :unit :months :month-mode :day-of-month :day d}))

                    :else
                    (when-let [[_ nth-s wd] (re-matches #"^(-1|[1-5])(sun|mon|tue|wed|thu|fri|sat)$" spec)]
                      {:interval n :unit :months :month-mode :nth-weekday
                       :nth (parse-int nth-s) :weekday wd}))

              "y" {:interval n :unit :years}

              nil))))))))

(defn format-custom-recurrence
  "Formats a custom recurrence map into its canonical storage string."
  [{:keys [interval unit days month-mode day nth weekday]}]
  (let [n (min 99 (max 1 (or (when (number? interval) (int interval))
                             (parse-int (str interval))
                             1)))]
    (case unit
      :days
      (if (= n 1) "daily" (str "every:" n "d"))

      :weeks
      (let [valid-days (->> (or days #{})
                            (map #(str/lower-case (str/trim (str %))))
                            (filter #(contains? weekday-key-order %))
                            distinct
                            (sort-by weekday-key-order)
                            vec)
            day-set (set valid-days)]
        (cond
          (and (= n 1) (empty? valid-days)) "weekly"
          (and (= n 1) (= day-set #{"mon" "tue" "wed" "thu" "fri"})) "weekdays"
          (and (= n 1) (= (count day-set) 7)) "daily"
          (= n 1) (str "days:" (str/join "," valid-days))
          (empty? valid-days) (str "every:" n "w")
          :else (str "every:" n "w:" (str/join "," valid-days))))

      :months
      (if (= month-mode :nth-weekday)
        (let [safe-nth (if (contains? #{1 2 3 4 5 -1} nth) nth 1)
              safe-wd (if (contains? weekday-key-order weekday) weekday "mon")]
          (str "every:" n "m:" safe-nth safe-wd))
        (let [safe-day (when-let [d (or (when (number? day) (int day)) (parse-int (str day)))]
                         (when (<= 1 d 31) d))]
          (cond
            (and (= n 1) (nil? safe-day)) "monthly"
            (some? safe-day) (str "every:" n "m:" safe-day)
            :else (str "every:" n "m"))))

      :years
      (if (= n 1) "yearly" (str "every:" n "y"))

      "")))

(defn custom-recurrence? [r]
  (boolean (parse-custom-recurrence r)))

(defn- normalize-base-recurrence [r]
  (let [s (if (string? r) (str/lower-case (str/trim r)) "")]
    (cond
      (contains? #{"daily" "weekdays" "weekly" "monthly" "yearly"} s) s
      (str/starts-with? s "days:") (format-recurrence-days (parse-recurrence-days s))
      (str/starts-with? s "every:") (if-let [parsed (parse-custom-recurrence s)]
                                      (format-custom-recurrence parsed)
                                      "")
      :else "")))

(defn normalize-recurrence [r]
  (let [{:keys [base until]} (split-recurrence-until r)
        norm-base (normalize-base-recurrence base)]
    (cond
      (str/blank? norm-base) ""
      until (str norm-base "|until:" until)
      :else norm-base)))

(defn with-recurrence-until
  "Attaches (or replaces) an inclusive '|until:YYYY-MM-DD' end date on a recurrence rule."
  [r until-iso]
  (let [base (normalize-base-recurrence (recurrence-base r))
        u (normalize-date until-iso)]
    (if (and (not (str/blank? base)) u)
      (str base "|until:" u)
      (normalize-recurrence r))))

(defn recurrence-select-value
  "Maps a stored recurrence value to the <select> dropdown option key."
  [r]
  (let [norm (normalize-base-recurrence (recurrence-base r))]
    (cond
      (custom-days-recurrence? norm) "custom-days"
      (custom-recurrence? norm) "custom"
      :else norm)))

(defn format-recurrence-label
  "Returns a human-readable badge label for any recurrence rule."
  [r]
  (let [{:keys [base until]} (split-recurrence-until (normalize-recurrence r))
        norm base
        base-label
        (cond
          (str/blank? norm) ""

          (custom-days-recurrence? norm)
          (->> (parse-recurrence-days norm)
               (sort-by weekday-key-order)
               (map weekday-short-by-key)
               (str/join ", "))

          (custom-recurrence? norm)
          (let [{:keys [interval unit days month-mode day nth weekday]} (parse-custom-recurrence norm)]
            (case unit
              :days (str "Every " interval " days")
              :weeks
              (if (seq days)
                (let [ds (->> days (sort-by weekday-key-order) (map weekday-short-by-key) (str/join ", "))]
                  (str "Every " interval " wks (" ds ")"))
                (str "Every " interval " weeks"))
              :months
              (let [prefix (if (= interval 1) "Monthly" (str "Every " interval " mos"))]
                (cond
                  (= month-mode :nth-weekday)
                  (str prefix " (" (get nth-weekday-labels nth (str nth)) " "
                       (get weekday-short-by-key weekday weekday) ")")

                  (some? day)
                  (str prefix " (day " day ")")

                  :else
                  (if (= interval 1) "Monthly" (str "Every " interval " months"))))
              :years (str "Every " interval " years")
              norm))

          :else (get recurrence-labels norm norm))]
    (if (and (not (str/blank? base-label)) until)
      (str base-label " · ends " (format-short-date until))
      base-label)))

(defn- week-sunday-epoch [iso]
  (when-let [z (iso->days iso)]
    (- z (weekday-index iso))))

(defn recurrence-matches?
  "Returns true if an entry starting on `start-iso` with `recurrence` occurs on `target-iso`."
  [start-iso recurrence target-iso]
  (let [{:keys [base until]} (split-recurrence-until (normalize-recurrence recurrence))
        rec base]
    (cond
      (or (not (valid-date? start-iso)) (not (valid-date? target-iso)))
      false

      (str/blank? rec)
      (= start-iso target-iso)

      (neg? (compare target-iso start-iso))
      false

      (and until (pos? (compare target-iso until)))
      false

      (custom-days-recurrence? rec)
      (contains? (parse-recurrence-days rec) (weekday-key target-iso))

      (custom-recurrence? rec)
      (let [{:keys [interval unit days month-mode day nth weekday]} (parse-custom-recurrence rec)
            {sy :year sm :month sd :day} (parse-date start-iso)
            {ty :year tm :month td :day} (parse-date target-iso)]
        (case unit
          :days
          (zero? (rem (diff-days start-iso target-iso) interval))

          :weeks
          (let [weeks-apart (quot (- (week-sunday-epoch target-iso)
                                     (week-sunday-epoch start-iso))
                                  7)]
            (and (>= weeks-apart 0)
                 (zero? (rem weeks-apart interval))
                 (if (seq days)
                   (contains? days (weekday-key target-iso))
                   (= (weekday-index start-iso) (weekday-index target-iso)))))

          :months
          (let [months-apart (+ (* (- ty sy) 12) (- tm sm))]
            (and (>= months-apart 0)
                 (zero? (rem months-apart interval))
                 (if (= month-mode :nth-weekday)
                   (= td (nth-weekday-day-of-month ty tm nth weekday))
                   (let [target-dom (or day sd)]
                     (= td (min target-dom (days-in-month ty tm)))))))

          :years
          (let [years-apart (- ty sy)]
            (and (>= years-apart 0)
                 (zero? (rem years-apart interval))
                 (= sm tm)
                 (= td (min sd (days-in-month ty tm)))))

          false))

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

(defn- add-months-ym [y m delta]
  (let [total (+ (* y 12) (dec m) delta)
        ny (quot total 12)
        nm (inc (mod total 12))]
    {:year ny :month nm}))

(defn next-matching-recurrence-date
  "Advances `start-iso` to the first date >= `min-iso` that matches `recurrence`.
   Returns `start-iso` unchanged if it is already >= `min-iso` or non-recurring."
  [start-iso recurrence min-iso]
  (let [{:keys [base until]} (split-recurrence-until (normalize-recurrence recurrence))
        rec base]
    (cond
      (or (str/blank? rec)
          (not (valid-date? start-iso))
          (not (valid-date? min-iso))
          (not (neg? (compare start-iso min-iso)))
          (and until (pos? (compare min-iso until))))
      start-iso

      (= rec "daily")
      min-iso

      (or (= rec "weekdays") (= rec "weekly") (custom-days-recurrence? rec))
      (or (some (fn [offset]
                  (let [cand (add-days min-iso offset)]
                    (when (recurrence-matches? start-iso rec cand) cand)))
                (range 0 8))
          min-iso)

      (= rec "monthly")
      (let [{sd :day} (parse-date start-iso)
            {my :year mm :month} (parse-date min-iso)
            cand1 (format-date {:year my :month mm :day (min sd (days-in-month my mm))})]
        (if (neg? (compare cand1 min-iso))
          (let [{ny :year nm :month} (add-months-ym my mm 1)]
            (format-date {:year ny :month nm :day (min sd (days-in-month ny nm))}))
          cand1))

      (= rec "yearly")
      (let [{sm :month sd :day} (parse-date start-iso)
            {my :year} (parse-date min-iso)
            cand1 (format-date {:year my :month sm :day (min sd (days-in-month my sm))})]
        (if (neg? (compare cand1 min-iso))
          (let [ny (inc my)]
            (format-date {:year ny :month sm :day (min sd (days-in-month ny sm))}))
          cand1))

      (custom-recurrence? rec)
      (let [{:keys [interval unit days month-mode day nth weekday]} (parse-custom-recurrence rec)]
        (case unit
          :days
          (let [diff (diff-days start-iso min-iso)
                r (mod diff interval)
                add-d (if (zero? r) 0 (- interval r))]
            (add-days min-iso add-d))

          :weeks
          (let [start-sun (week-sunday-epoch start-iso)
                min-sun (week-sunday-epoch min-iso)
                w-diff (quot (- min-sun start-sun) 7)
                r (mod w-diff interval)
                first-w (if (zero? r) w-diff (+ w-diff (- interval r)))
                find-in-week (fn [w]
                               (let [sun-z (+ start-sun (* w 7))]
                                 (some (fn [d-off]
                                         (let [cand (days->iso (+ sun-z d-off))]
                                           (when (and (not (neg? (compare cand min-iso)))
                                                      (recurrence-matches? start-iso rec cand))
                                             cand)))
                                       (range 0 7))))]
            (or (find-in-week first-w)
                (find-in-week (+ first-w interval))
                min-iso))

          :months
          (let [{sy :year sm :month sd :day} (parse-date start-iso)
                {my :year mm :month} (parse-date min-iso)
                m-diff (+ (* (- my sy) 12) (- mm sm))
                r (mod m-diff interval)
                first-m (if (zero? r) m-diff (+ m-diff (- interval r)))
                cand-for-m (fn [m-off]
                             (let [{cy :year cm :month} (add-months-ym sy sm m-off)
                                   dom (if (= month-mode :nth-weekday)
                                         (nth-weekday-day-of-month cy cm nth weekday)
                                         (min (or day sd) (days-in-month cy cm)))]
                               (when dom
                                 (let [iso (format-date {:year cy :month cm :day dom})]
                                   (when (not (neg? (compare iso min-iso))) iso)))))]
            (or (some #(cand-for-m (+ first-m (* % interval))) (range 0 12))
                min-iso))

          :years
          (let [{sy :year sm :month sd :day} (parse-date start-iso)
                {my :year} (parse-date min-iso)
                y-diff (- my sy)
                r (mod y-diff interval)
                first-y (+ sy (if (zero? r) y-diff (+ y-diff (- interval r))))
                cand-for-y (fn [cy]
                             (let [iso (format-date {:year cy :month sm :day (min sd (days-in-month cy sm))})]
                               (when (not (neg? (compare iso min-iso))) iso)))]
            (or (cand-for-y first-y)
                (cand-for-y (+ first-y interval))
                min-iso))

          min-iso))

      :else start-iso)))
