(ns lifestream.model
  (:require [clojure.string :as str]
            [lifestream.dates :as dates]))

(def entry-types [:event :observation :task])

(def type-labels
  {:event "Event"
   :observation "Observation"
   :task "Task"})

(def sheet-headers
  ["id" "type" "date" "time" "order" "text" "completed" "created_at" "updated_at"])

(defn new-id []
  #?(:clj (str (java.util.UUID/randomUUID))
     :cljs (if (and (exists? js/crypto) (fn? (.-randomUUID js/crypto)))
             (.randomUUID js/crypto)
             (str "ls-" (.now js/Date) "-" (.toString (js/Math.random) 36)))))

(defn normalize-type [t]
  (let [s (cond
            (keyword? t) (name t)
            (string? t) (str/lower-case (str/trim t))
            :else "")]
    (case s
      "event" :event
      "observation" :observation
      "task" :task
      :observation)))

(defn parse-order [v]
  (cond
    (number? v) (double v)
    (string? v) (let [trimmed (str/trim v)]
                  (if (str/blank? trimmed)
                    0.0
                    #?(:clj (try (Double/parseDouble trimmed) (catch Exception _ 0.0))
                       :cljs (let [n (js/parseFloat trimmed)]
                               (if (js/isNaN n) 0.0 n)))))
    :else 0.0))

(defn parse-bool [v]
  (cond
    (boolean? v) v
    (string? v) (contains? #{"true" "1" "yes" "y" "x"} (str/lower-case (str/trim v)))
    (number? v) (not (zero? v))
    :else false))

(defn make-entry
  [{:keys [id type date time order text completed created-at updated-at]}]
  (let [t (normalize-type type)
        now (or created-at (dates/now-iso))
        safe-date (if (dates/valid-date? date) date (dates/today-iso))]
    {:id (if (and (string? id) (not (str/blank? id))) id (new-id))
     :type t
     :date safe-date
     :time (if (= t :event) (dates/normalize-time time) "")
     :order (parse-order order)
     :text (if (string? text) text "")
     :completed (if (= t :task) (boolean completed) false)
     :created-at now
     :updated-at (or updated-at now)}))

(defn type-rank [t]
  (case t
    :event 0
    :task 1
    :observation 2
    3))

(defn entry-sort-key [e]
  (let [t (:type e)]
    [(:date e)
     (type-rank t)
     (if (= t :event)
       (if (str/blank? (:time e)) "99:99" (:time e))
       "")
     (if (= t :event) 0.0 (or (:order e) 0.0))
     (or (:created-at e) "")
     (or (:id e) "")]))

(defn sort-entries [entries]
  (vec (sort-by entry-sort-key entries)))

(defn format-order-cell [o]
  (let [d (parse-order o)]
    #?(:clj (if (== d (Math/floor d)) (str (long d)) (str d))
       :cljs (if (== d (js/Math.floor d)) (str (js/Math.trunc d)) (str d)))))

(defn entry->row [e]
  [(str (:id e))
   (name (normalize-type (:type e)))
   (str (:date e))
   (if (= (:type e) :event) (dates/normalize-time (:time e)) "")
   (format-order-cell (:order e))
   (or (:text e) "")
   (if (= (:type e) :task) (if (:completed e) "true" "false") "")
   (or (:created-at e) "")
   (or (:updated-at e) "")])

(defn entries->rows
  "Converts entries into a 2D vector of strings with the header row first."
  [entries]
  (into [sheet-headers]
        (map entry->row (sort-entries entries))))

(defn header-row? [row]
  (when (sequential? row)
    (let [c0 (some-> (first row) str str/trim str/lower-case)
          c1 (some-> (second row) str str/trim str/lower-case)]
      (and (= c0 "id") (= c1 "type")))))

(defn row->entry
  "Parses a single spreadsheet row vector into an entry map, or nil if blank."
  ([row] (row->entry row 0))
  ([row row-idx]
   (when (sequential? row)
     (let [get-col (fn [i] (if (< i (count row)) (str (or (nth row i) "")) ""))
           id (str/trim (get-col 0))
           type-str (str/trim (get-col 1))
           date-str (str/trim (get-col 2))
           time-str (str/trim (get-col 3))
           order-str (str/trim (get-col 4))
           text-str (get-col 5)
           completed-str (str/trim (get-col 6))
           created-str (str/trim (get-col 7))
           updated-str (str/trim (get-col 8))]
       (when (not (and (str/blank? id)
                       (str/blank? type-str)
                       (str/blank? date-str)
                       (str/blank? text-str)))
         (let [t (normalize-type type-str)
               now (dates/now-iso)]
           {:id (if (str/blank? id) (str "row-" row-idx "-" (new-id)) id)
            :type t
            :date (if (dates/valid-date? date-str) date-str (dates/today-iso))
            :time (if (= t :event) (dates/normalize-time time-str) "")
            :order (parse-order order-str)
            :text text-str
            :completed (if (= t :task) (parse-bool completed-str) false)
            :created-at (if (str/blank? created-str) now created-str)
            :updated-at (if (str/blank? updated-str) (if (str/blank? created-str) now created-str) updated-str)}))))))

(defn rows->entries
  "Parses spreadsheet value rows (with or without header row) into a vector of entries."
  [rows]
  (if (empty? rows)
    []
    (let [data-rows (if (header-row? (first rows)) (rest rows) rows)]
      (->> data-rows
           (map-indexed (fn [idx r] (row->entry r idx)))
           (filter some?)
           sort-entries))))

(defn next-order-for-day
  "Computes the next numeric :order value for entries of `type` on `date`."
  [entries date type]
  (let [matching (filter #(and (= (:date %) date) (= (:type %) type)) entries)]
    (if (empty? matching)
      0.0
      (inc (apply max (map #(or (:order %) 0.0) matching))))))

(defn find-entry [entries id]
  (some #(when (= (:id %) id) %) entries))

(defn update-entry-by-id [entries id f]
  (mapv (fn [e] (if (= (:id e) id) (f e) e)) entries))

(defn remove-entry-by-id [entries id]
  (vec (remove #(= (:id %) id) entries)))

(defn day-observations-sorted [entries date]
  (->> entries
       (filter #(and (= (:date %) date) (= (:type %) :observation)))
       (sort-by (fn [e] [(or (:order e) 0.0) (or (:created-at e) "") (:id e)]))
       vec))

(defn- apply-observation-order [entries ordered-obs now]
  (let [order-by-id (into {} (map-indexed (fn [idx e] [(:id e) (double idx)]) ordered-obs))]
    (mapv (fn [e]
            (if-let [new-ord (get order-by-id (:id e))]
              (if (== new-ord (or (:order e) 0.0))
                e
                (assoc e :order new-ord :updated-at now))
              e))
          entries)))

(defn reorder-observation
  "Moves observation `entry-id` :up or :down relative to other observations on the same day."
  ([entries entry-id direction] (reorder-observation entries entry-id direction (dates/now-iso)))
  ([entries entry-id direction now]
   (if-let [entry (find-entry entries entry-id)]
     (if (not= (:type entry) :observation)
       entries
       (let [obs (day-observations-sorted entries (:date entry))
             idx (first (keep-indexed (fn [i e] (when (= (:id e) entry-id) i)) obs))
             swap-idx (case direction
                        :up (when (and idx (> idx 0)) (dec idx))
                        :down (when (and idx (< idx (dec (count obs)))) (inc idx))
                        nil)]
         (if (nil? swap-idx)
           entries
           (let [reordered (-> obs
                               (assoc idx (nth obs swap-idx))
                               (assoc swap-idx (nth obs idx)))]
             (apply-observation-order entries reordered now)))))
     entries)))

(defn move-observation-to-target
  "Moves `dragged-id` to the position of `target-id` among observations on the same day."
  ([entries dragged-id target-id] (move-observation-to-target entries dragged-id target-id (dates/now-iso)))
  ([entries dragged-id target-id now]
   (let [dragged (find-entry entries dragged-id)
         target (find-entry entries target-id)]
     (if (and dragged target
              (not= dragged-id target-id)
              (= (:type dragged) :observation)
              (= (:type target) :observation)
              (= (:date dragged) (:date target)))
       (let [obs (day-observations-sorted entries (:date dragged))
             without-dragged (vec (remove #(= (:id %) dragged-id) obs))
             target-idx (first (keep-indexed (fn [i e] (when (= (:id e) target-id) i)) obs))
             clamped-idx (min (max 0 (or target-idx 0)) (count without-dragged))
             reordered (vec (concat (subvec without-dragged 0 clamped-idx)
                                    [dragged]
                                    (subvec without-dragged clamped-idx)))]
         (apply-observation-order entries reordered now))
       entries))))

(defn move-entry-to-date
  "Moves any entry (event, observation, or task) to `target-date`."
  ([entries entry-id target-date] (move-entry-to-date entries entry-id target-date (dates/now-iso)))
  ([entries entry-id target-date now]
   (let [entry (find-entry entries entry-id)]
     (if (and entry
              (dates/valid-date? target-date)
              (not= (:date entry) target-date))
       (let [new-order (if (= (:type entry) :event)
                         0.0
                         (next-order-for-day entries target-date (:type entry)))]
         (sort-entries
          (update-entry-by-id
           entries entry-id
           #(assoc % :date target-date :order new-order :updated-at now))))
       entries))))

(defn move-entry-to-target
  "Handles dropping `dragged-id` onto `target-id`:
   - If both are observations on the same day, reorders them relative to each other.
   - If they are on different days, moves `dragged-id` to `target-id`'s date
     (and inserts at `target-id`'s position if both are observations)."
  ([entries dragged-id target-id] (move-entry-to-target entries dragged-id target-id (dates/now-iso)))
  ([entries dragged-id target-id now]
   (let [dragged (find-entry entries dragged-id)
         target (find-entry entries target-id)]
     (cond
       (or (nil? dragged) (nil? target) (= dragged-id target-id))
       entries

       (= (:date dragged) (:date target))
       (if (and (= (:type dragged) :observation)
                (= (:type target) :observation))
         (move-observation-to-target entries dragged-id target-id now)
         entries)

       (and (= (:type dragged) :observation)
            (= (:type target) :observation))
       (let [moved (move-entry-to-date entries dragged-id (:date target) now)]
         (move-observation-to-target moved dragged-id target-id now))

       :else
       (move-entry-to-date entries dragged-id (:date target) now)))))

(defn visible-entries
  [entries {:keys [hide-completed? editing-id]}]
  (if-not hide-completed?
    (vec entries)
    (vec (filter (fn [e]
                   (or (= (:id e) editing-id)
                       (not (and (= (:type e) :task)
                                 (true? (:completed e))))))
                 entries))))

(defn completed-task-count [entries]
  (count (filter #(and (= (:type %) :task) (true? (:completed %))) entries)))

(defn build-feed-days
  "Builds the ordered chronological list of day models for the vertical schedule feed.
   Always includes [today - window-before .. today + window-after], plus any date across
   all time that has at least one visible entry (or an active inline composer)."
  [entries {:keys [today window-before window-after hide-completed? editing-id composer-date]}]
  (let [wb (or window-before 14)
        wa (or window-after 14)
        start-date (dates/add-days today (- wb))
        end-date (dates/add-days today wa)
        window-dates (dates/date-range start-date end-date)
        vis (visible-entries entries {:hide-completed? hide-completed?
                                      :editing-id editing-id})
        by-date (group-by :date vis)
        all-dates (-> (into (set window-dates) (keys by-date))
                      (cond-> (dates/valid-date? composer-date) (conj composer-date))
                      sort
                      vec)]
    (first
     (reduce
      (fn [[acc prev-date prev-month] date]
        (let [day-items (sort-entries (get by-date date []))
              events (vec (filter #(= (:type %) :event) day-items))
              tasks (vec (filter #(= (:type %) :task) day-items))
              observations (vec (filter #(= (:type %) :observation) day-items))
              m-key (dates/month-year-key date)
              month-header (when (not= m-key prev-month)
                             (dates/format-month-year date))
              gap (if prev-date
                    (max 0 (dec (or (dates/diff-days prev-date date) 1)))
                    0)]
          [(conj acc {:date date
                      :entries day-items
                      :events events
                      :tasks tasks
                      :observations observations
                      :today? (= date today)
                      :past? (neg? (compare date today))
                      :future? (pos? (compare date today))
                      :month-header month-header
                      :gap-days gap})
           date
           m-key]))
      [[] nil nil]
      all-dates))))

(defn sample-demo-entries
  "Provides a clean set of sample entries centered around `today` for demo/local mode."
  [today]
  (let [now (dates/now-iso)
        d (fn [offset] (dates/add-days today offset))]
    (sort-entries
     [(make-entry {:id "demo-past-month"
                   :type :observation
                   :date (d -35)
                   :order 0
                   :text "Started tracking daily events, observations, and tasks in a single chronological stream."
                   :created-at now})
      (make-entry {:id "demo-yest-event"
                   :type :event
                   :date (d -1)
                   :time "10:30"
                   :text "Coffee with Maya at Stumptown"
                   :created-at now})
      (make-entry {:id "demo-yest-obs-1"
                   :type :observation
                   :date (d -1)
                   :order 0
                   :text "Rain cleared up in the afternoon; walked around the lake before sunset."
                   :created-at now})
      (make-entry {:id "demo-yest-obs-2"
                   :type :observation
                   :date (d -1)
                   :order 1
                   :text "Finished reading chapter 4 of Designing Data-Intensive Applications."
                   :created-at now})
      (make-entry {:id "demo-yest-task-1"
                   :type :task
                   :date (d -1)
                   :order 0
                   :text "Pick up groceries for the week"
                   :completed true
                   :created-at now})
      (make-entry {:id "demo-today-event-1"
                   :type :event
                   :date today
                   :time "09:30"
                   :text "Team sync & sprint planning"
                   :created-at now})
      (make-entry {:id "demo-today-event-2"
                   :type :event
                   :date today
                   :time "17:00"
                   :text "Dentist appointment — Dr. Patel"
                   :created-at now})
      (make-entry {:id "demo-today-task-1"
                   :type :task
                   :date today
                   :order 0
                   :text "Review quarterly budget spreadsheet"
                   :completed false
                   :created-at now})
      (make-entry {:id "demo-today-task-2"
                   :type :task
                   :date today
                   :order 1
                   :text "Water the indoor plants"
                   :completed true
                   :created-at now})
      (make-entry {:id "demo-today-obs-1"
                   :type :observation
                   :date today
                   :order 0
                   :text "Slept really well — morning espresso hit the spot."
                   :created-at now})
      (make-entry {:id "demo-today-obs-2"
                   :type :observation
                   :date today
                   :order 1
                   :text "Click any entry to expand it and start typing immediately, or reorder observations with the arrows or drag-and-drop."
                   :created-at now})
      (make-entry {:id "demo-tom-event"
                   :type :event
                   :date (d 1)
                   :time "12:00"
                   :text "Lunch with Alex"
                   :created-at now})
      (make-entry {:id "demo-tom-task"
                   :type :task
                   :date (d 1)
                   :order 0
                   :text "Send flight confirmation to parents"
                   :completed false
                   :created-at now})
      (make-entry {:id "demo-next-week"
                   :type :event
                   :date (d 6)
                   :time "19:30"
                   :text "Symphony concert downtown"
                   :created-at now})
      (make-entry {:id "demo-next-month"
                   :type :event
                   :date (d 35)
                   :time "08:00"
                   :text "Annual physical checkup"
                   :created-at now})])))
