(ns lifestream.model
  (:require [clojure.string :as str]
            [lifestream.dates :as dates]))

(def entry-types [:event :observation :task])

(def type-labels
  {:event "Event"
   :observation "Observation"
   :task "Task"})

(def tag-color-palette
  [:blue :emerald :amber :rose :purple :teal :orange :slate])

(def tag-color-labels
  {:blue "Blue"
   :emerald "Green"
   :amber "Amber"
   :rose "Rose"
   :purple "Purple"
   :teal "Teal"
   :orange "Orange"
   :slate "Slate"})

(defn default-tag-color [tag]
  (let [s (str (or tag ""))
        h (reduce (fn [acc ch] (unchecked-add-int (unchecked-multiply-int 31 acc) (int ch)))
                  7
                  s)
        idx (mod (if (neg? h) (- h) h) (count tag-color-palette))]
    (nth tag-color-palette idx)))

(defn normalize-tag-color [c]
  (let [k (cond
            (keyword? c) c
            (string? c) (keyword (str/lower-case (str/trim c)))
            :else nil)]
    (when (contains? (set tag-color-palette) k) k)))

(defn tag-color [tag tag-colors]
  (or (normalize-tag-color (get tag-colors tag))
      (default-tag-color tag)))

(defn next-tag-color [tag tag-colors]
  (let [curr (tag-color tag tag-colors)
        idx (or (first (keep-indexed (fn [i c] (when (= c curr) i)) tag-color-palette)) 0)]
    (nth tag-color-palette (mod (inc idx) (count tag-color-palette)))))

(defn pick-next-available-tag-color
  "Picks the next unused color in `tag-color-palette` across existing tags,
   or wraps back to the least-used color (starting from the beginning of the palette)
   once all colors have been used."
  [entries tag-colors]
  (let [existing-tags (->> (concat (keys tag-colors) (mapcat :tags entries))
                           distinct)
        counts (reduce (fn [acc t]
                         (let [c (tag-color t tag-colors)]
                           (update acc c (fnil inc 0))))
                       {}
                       existing-tags)
        min-count (apply min (map #(get counts % 0) tag-color-palette))]
    (first (filter #(= min-count (get counts % 0)) tag-color-palette))))

(declare normalize-tag)

(defn assign-tag-color-if-new
  "If `tag` does not yet have an assigned color in `tag-colors`, assigns the next available color."
  [entries tag-colors tag]
  (let [t (normalize-tag tag)]
    (if (or (nil? t) (normalize-tag-color (get tag-colors t)))
      (or tag-colors {})
      (assoc (or tag-colors {}) t (pick-next-available-tag-color entries tag-colors)))))

(defn ensure-tag-colors
  "Assigns sequential available colors to any tags in `entries` not yet present in `tag-colors`."
  [entries tag-colors]
  (let [all-tags (->> entries (mapcat :tags) distinct)]
    (reduce (fn [colors t]
              (if (normalize-tag-color (get colors t))
                colors
                (assoc colors t (pick-next-available-tag-color [] colors))))
            (or tag-colors {})
            all-tags)))

(defn recurrence-supported? [entry-type]
  (contains? #{:task :event} entry-type))

;; User-facing columns first, metadata columns last
(def sheet-headers
  ["date" "text" "completed" "type" "time" "tags" "recurrence" "completed_dates"
   "order" "id" "created_at" "updated_at"])

(def ^:private legacy-sheet-headers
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

(defn normalize-tag [s]
  (when (string? s)
    (let [cleaned (-> s str/trim (str/replace #"^#+" "") (str/replace #"," "") str/trim)]
      (when-not (str/blank? cleaned)
        cleaned))))

(defn normalize-tags [tags]
  (let [raw-seq (cond
                  (string? tags) (str/split tags #",")
                  (sequential? tags) tags
                  (set? tags) (seq tags)
                  :else [])]
    (->> raw-seq
         (keep normalize-tag)
         distinct
         vec)))

(defn format-tags [tags]
  (str/join ", " (normalize-tags tags)))

(defn normalize-completed-dates [v]
  (let [raw-seq (cond
                  (string? v) (str/split v #",")
                  (sequential? v) v
                  (set? v) (seq v)
                  :else [])]
    (->> raw-seq
         (keep #(dates/normalize-date (str %)))
         set)))

(defn format-completed-dates [date-set]
  (str/join "," (sort (normalize-completed-dates date-set))))

(defn make-entry
  [{:keys [id type date time order text completed tags recurrence completed-dates created-at updated-at]}]
  (let [t (normalize-type type)
        now (or created-at (dates/now-iso))
        safe-date (or (dates/normalize-date date) (dates/today-iso))
        rec (if (recurrence-supported? t) (dates/normalize-recurrence recurrence) "")]
    {:id (if (and (string? id) (not (str/blank? id))) id (new-id))
     :type t
     :date safe-date
     :time (if (= t :event) (dates/normalize-time time) "")
     :order (parse-order order)
     :text (if (string? text) text "")
     :completed (if (and (= t :task) (str/blank? rec)) (boolean completed) false)
     :tags (normalize-tags tags)
     :recurrence rec
     :completed-dates (if (and (= t :task) (not (str/blank? rec)))
                        (normalize-completed-dates completed-dates)
                        #{})
     :created-at now
     :updated-at (or updated-at now)}))

(defn recurring-entry? [e]
  (and (recurrence-supported? (:type e))
       (not (str/blank? (:recurrence e)))))

(defn recurring-task? [e]
  (and (= :task (:type e))
       (not (str/blank? (:recurrence e)))))

(defn completed-on-date? [e date]
  (cond
    (not= :task (:type e)) false
    (recurring-task? e) (contains? (:completed-dates e) date)
    :else (boolean (:completed e))))

(defn occurrence-key [e display-date]
  (if (recurring-entry? e)
    (str (:id e) "@" display-date)
    (:id e)))

(defn type-rank [t]
  (case t
    :event 0
    :task 1
    :observation 2
    3))

(defn entry-sort-key [e]
  (let [t (:type e)]
    [(:date e)
     (or (:order e) 0.0)
     (type-rank t)
     (if (= t :event)
       (if (str/blank? (:time e)) "99:99" (:time e))
       "")
     (or (:created-at e) "")
     (or (:id e) "")]))

(defn day-item-sort-key [e]
  (let [t (:type e)]
    [(or (:order e) 0.0)
     (type-rank t)
     (if (= t :event)
       (if (str/blank? (:time e)) "99:99" (:time e))
       "")
     (or (:created-at e) "")
     (or (:id e) "")]))

(defn sort-entries [entries]
  (vec (sort-by entry-sort-key entries)))

(defn format-order-cell [o]
  (let [d (parse-order o)]
    #?(:clj (if (== d (Math/floor d)) (str (long d)) (str d))
       :cljs (if (== d (js/Math.floor d)) (str (js/Math.trunc d)) (str d)))))

(defn entry->row [e]
  (let [t (normalize-type (:type e))
        rec (if (recurrence-supported? t) (dates/normalize-recurrence (:recurrence e)) "")]
    [(str (:date e))
     (or (:text e) "")
     (if (and (= t :task) (str/blank? rec))
       (if (:completed e) "TRUE" "FALSE")
       "")
     (name t)
     (if (= t :event) (dates/normalize-time (:time e)) "")
     (format-tags (:tags e))
     rec
     (if (and (= t :task) (not (str/blank? rec)))
       (format-completed-dates (:completed-dates e))
       "")
     (format-order-cell (:order e))
     (str (:id e))
     (or (:created-at e) "")
     (or (:updated-at e) "")]))

(defn entries->rows
  "Converts entries into a 2D vector of strings with the canonical header row first."
  [entries]
  (into [sheet-headers]
        (map entry->row (sort-entries entries))))

(defn- normalize-header-name [cell]
  (some-> cell str str/trim str/lower-case (str/replace #"[\s-]+" "_")))

(defn header-row? [row]
  (when (sequential? row)
    (let [names (set (keep normalize-header-name row))]
      (and (contains? names "date")
           (contains? names "text")
           (contains? names "type")))))

(defn- build-header-index [headers]
  (into {}
        (keep-indexed (fn [idx h]
                        (when-let [k (normalize-header-name h)]
                          (when-not (str/blank? k) [k idx])))
                      headers)))

(defn row->entry
  "Parses a single spreadsheet row vector into an entry map using header-index, or nil if blank."
  ([row] (row->entry row 0 (build-header-index sheet-headers)))
  ([row row-idx] (row->entry row row-idx (build-header-index sheet-headers)))
  ([row row-idx header-idx]
   (when (sequential? row)
     (let [get-col (fn [col-name]
                     (if-let [i (get header-idx col-name)]
                       (if (< i (count row)) (str (or (nth row i) "")) "")
                       ""))
           id (str/trim (get-col "id"))
           type-str (str/trim (get-col "type"))
           date-str (str/trim (get-col "date"))
           time-str (str/trim (get-col "time"))
           order-str (str/trim (get-col "order"))
           text-str (get-col "text")
           completed-str (str/trim (get-col "completed"))
           tags-str (get-col "tags")
           recurrence-str (str/trim (get-col "recurrence"))
           completed-dates-str (get-col "completed_dates")
           created-str (str/trim (get-col "created_at"))
           updated-str (str/trim (get-col "updated_at"))]
       (when (not (and (str/blank? id)
                       (str/blank? type-str)
                       (str/blank? date-str)
                       (str/blank? text-str)))
         (let [t (normalize-type type-str)
               now (dates/now-iso)
               rec (if (recurrence-supported? t) (dates/normalize-recurrence recurrence-str) "")]
           {:id (if (str/blank? id) (str "row-" row-idx "-" (new-id)) id)
            :type t
            :date (or (dates/normalize-date date-str) (dates/today-iso))
            :time (if (= t :event) (dates/normalize-time time-str) "")
            :order (parse-order order-str)
            :text text-str
            :completed (if (and (= t :task) (str/blank? rec)) (parse-bool completed-str) false)
            :tags (normalize-tags tags-str)
            :recurrence rec
            :completed-dates (if (and (= t :task) (not (str/blank? rec)))
                               (normalize-completed-dates completed-dates-str)
                               #{})
            :created-at (if (str/blank? created-str) now created-str)
            :updated-at (if (str/blank? updated-str) (if (str/blank? created-str) now created-str) updated-str)}))))))

(defn rows->entries
  "Parses spreadsheet value rows (supporting both new and legacy column orderings) into entries."
  [rows]
  (if (empty? rows)
    []
    (let [first-row (first rows)
          has-header? (header-row? first-row)
          header-idx (if has-header?
                       (build-header-index first-row)
                       (let [c1 (some-> (second first-row) str str/trim str/lower-case)]
                         (if (contains? #{"event" "observation" "task"} c1)
                           (build-header-index legacy-sheet-headers)
                           (build-header-index sheet-headers))))
          data-rows (if has-header? (rest rows) rows)]
      (->> data-rows
           (map-indexed (fn [idx r] (row->entry r idx header-idx)))
           (filter some?)
           sort-entries))))

(defn next-order-for-day
  "Computes the next numeric :order value for entries on `date`."
  ([entries date]
   (let [matching (filter #(= (:date %) date) entries)]
     (if (empty? matching)
       0.0
       (inc (apply max (map #(or (:order %) 0.0) matching))))))
  ([entries date _type]
   (next-order-for-day entries date)))

(defn find-entry [entries id]
  (some #(when (= (:id %) id) %) entries))

(defn update-entry-by-id [entries id f]
  (mapv (fn [e] (if (= (:id e) id) (f e) e)) entries))

(defn remove-entry-by-id [entries id]
  (vec (remove #(= (:id %) id) entries)))

(defn day-entries-sorted [entries date]
  (->> entries
       (filter #(= (:date %) date))
       (sort-by day-item-sort-key)
       vec))

(defn day-observations-sorted [entries date]
  (->> entries
       (filter #(and (= (:date %) date) (= (:type %) :observation)))
       (sort-by day-item-sort-key)
       vec))

(defn- apply-day-order [entries ordered-day-entries now]
  (let [order-by-id (into {} (map-indexed (fn [idx e] [(:id e) (double idx)]) ordered-day-entries))]
    (mapv (fn [e]
            (if-let [new-ord (get order-by-id (:id e))]
              (if (== new-ord (or (:order e) 0.0))
                e
                (assoc e :order new-ord :updated-at now))
              e))
          entries)))

(defn reorder-day-entry
  "Reorders `dragged-id` to the position of `target-id` among ALL entries on the same day."
  ([entries dragged-id target-id] (reorder-day-entry entries dragged-id target-id (dates/now-iso)))
  ([entries dragged-id target-id now]
   (let [dragged (find-entry entries dragged-id)
         target (find-entry entries target-id)]
     (if (and dragged target
              (not= dragged-id target-id)
              (= (:date dragged) (:date target)))
       (let [day-items (day-entries-sorted entries (:date dragged))
             without-dragged (vec (remove #(= (:id %) dragged-id) day-items))
             target-idx (first (keep-indexed (fn [i e] (when (= (:id e) target-id) i)) day-items))
             clamped-idx (min (max 0 (or target-idx 0)) (count without-dragged))
             reordered (vec (concat (subvec without-dragged 0 clamped-idx)
                                    [dragged]
                                    (subvec without-dragged clamped-idx)))]
         (sort-entries (apply-day-order entries reordered now)))
       entries))))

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
           (let [target-id (:id (nth obs swap-idx))]
             (reorder-day-entry entries entry-id target-id now)))))
     entries)))

(defn move-observation-to-target
  "Moves `dragged-id` to the position of `target-id` among entries on the same day."
  ([entries dragged-id target-id] (reorder-day-entry entries dragged-id target-id))
  ([entries dragged-id target-id now] (reorder-day-entry entries dragged-id target-id now)))

(defn move-entry-to-date
  "Moves any entry (event, observation, or task) to `target-date`."
  ([entries entry-id target-date] (move-entry-to-date entries entry-id target-date (dates/now-iso)))
  ([entries entry-id target-date now]
   (let [entry (find-entry entries entry-id)]
     (if (and entry
              (dates/valid-date? target-date)
              (not= (:date entry) target-date))
       (let [new-order (next-order-for-day entries target-date)]
         (sort-entries
          (update-entry-by-id
           entries entry-id
           #(assoc % :date target-date :order new-order :updated-at now))))
       entries))))

(defn move-entry-to-target
  "Handles dropping `dragged-id` onto `target-id`:
   - On the same day: reorders `dragged-id` to `target-id`'s position within that day.
   - On a different day: moves `dragged-id` to `target-id`'s date and places it at `target-id`'s position."
  ([entries dragged-id target-id] (move-entry-to-target entries dragged-id target-id (dates/now-iso)))
  ([entries dragged-id target-id now]
   (let [dragged (find-entry entries dragged-id)
         target (find-entry entries target-id)]
     (cond
       (or (nil? dragged) (nil? target) (= dragged-id target-id))
       entries

       (= (:date dragged) (:date target))
       (reorder-day-entry entries dragged-id target-id now)

       :else
       (let [moved (move-entry-to-date entries dragged-id (:date target) now)]
         (reorder-day-entry moved dragged-id target-id now))))))

;; --- Tag helpers & MRU ordering ---

(defn sorted-tags-by-mru
  "Returns a vector of unique tags sorted by most-recently-used timestamp descending, then alphabetically."
  [entries tag-mru]
  (let [from-entries (reduce
                      (fn [acc e]
                        (let [ts (or (:updated-at e) (:created-at e) "")]
                          (reduce (fn [m tag]
                                    (update m tag (fn [prev]
                                                    (if (and prev (pos? (compare prev ts))) prev ts))))
                                  acc
                                  (:tags e))))
                      {}
                      entries)
        merged (merge-with (fn [a b] (if (pos? (compare (or a "") (or b ""))) a b))
                           from-entries
                           (or tag-mru {}))]
    (->> merged
         (sort (fn [[t1 ts1] [t2 ts2]]
                 (let [c (compare (or ts2 "") (or ts1 ""))]
                   (if (zero? c) (compare t1 t2) c))))
         (mapv first))))

(defn matches-tag-filter? [entry active-tags]
  (if (empty? active-tags)
    true
    (let [entry-tags (set (:tags entry))]
      (every? entry-tags active-tags))))

(defn visible-entries
  [entries {:keys [hide-completed? editing-id active-tags animating-completed]}]
  (vec (filter (fn [e]
                 (and (matches-tag-filter? e active-tags)
                      (or (not hide-completed?)
                          (= (:id e) editing-id)
                          (contains? animating-completed (:id e))
                          (recurring-task? e)
                          (not (and (= (:type e) :task)
                                    (true? (:completed e)))))))
               entries)))

(defn completed-task-count [entries]
  (count (filter (fn [e]
                   (and (= (:type e) :task)
                        (if (recurring-task? e)
                          (seq (:completed-dates e))
                          (true? (:completed e)))))
                 entries)))

(defn toggle-task-completion
  "Toggles completion on a task for `display-date` (per-occurrence for recurring tasks)."
  ([entries id display-date] (toggle-task-completion entries id display-date (dates/now-iso)))
  ([entries id display-date now]
   (update-entry-by-id
    entries id
    (fn [e]
      (if (not= (:type e) :task)
        e
        (if (recurring-task? e)
          (let [d (or (dates/normalize-date display-date) (:date e))
                done? (contains? (:completed-dates e) d)
                next-dates (if done?
                             (disj (:completed-dates e) d)
                             (conj (:completed-dates e) d))]
            (assoc e :completed-dates next-dates :updated-at now))
          (assoc e :completed (not (:completed e)) :updated-at now)))))))

(defn build-feed-days
  "Builds the ordered chronological list of day models for the vertical schedule feed.
   Always includes [today - window-before .. today + window-after], plus any date across
   all time that has at least one visible entry (or an active inline composer).
   Expands recurring tasks and events onto every matching day in the feed."
  [entries {:keys [today window-before window-after hide-completed? editing-id editing-occ-key
                   composer-date active-tags animating-completed]}]
  (let [wb (or window-before 14)
        wa (or window-after 14)
        start-date (dates/add-days today (- wb))
        end-date (dates/add-days today wa)
        window-dates (dates/date-range start-date end-date)
        tag-filtered (filter #(matches-tag-filter? % active-tags) entries)
        non-recurring (remove recurring-entry? tag-filtered)
        recurring (vec (filter recurring-entry? tag-filtered))
        vis-non-rec (visible-entries non-recurring {:hide-completed? hide-completed?
                                                    :editing-id editing-id
                                                    :active-tags nil
                                                    :animating-completed animating-completed})
        by-date (group-by :date vis-non-rec)
        all-dates (-> (into (set window-dates) (keys by-date))
                      (into (map :date recurring))
                      (cond-> (dates/valid-date? composer-date) (conj composer-date))
                      sort
                      vec)]
    (first
     (reduce
      (fn [[acc prev-date prev-month] date]
        (let [base-items (map (fn [e]
                                (assoc e
                                       :display-date date
                                       :occurrence-key (:id e)
                                       :display-completed? (boolean (:completed e))
                                       :virtual-occurrence? false))
                              (get by-date date []))
              rec-items (->> recurring
                             (filter (fn [e]
                                       (or (dates/recurrence-matches? (:date e) (:recurrence e) date)
                                           (= editing-occ-key (occurrence-key e date))
                                           (and (= editing-id (:id e))
                                                (nil? editing-occ-key)
                                                (= date (:date e))))))
                             (map (fn [e]
                                    (let [occ-key (occurrence-key e date)
                                          done? (completed-on-date? e date)]
                                      (assoc e
                                             :display-date date
                                             :occurrence-key occ-key
                                             :display-completed? done?
                                             :virtual-occurrence? (not= date (:date e))))))
                             (filter (fn [e]
                                       (or (not= (:type e) :task)
                                           (not hide-completed?)
                                           (not (:display-completed? e))
                                           (= (:id e) editing-id)
                                           (contains? animating-completed (:occurrence-key e))))))
              day-items (vec (sort-by day-item-sort-key (concat base-items rec-items)))
              observations (vec (filter #(= (:type %) :observation) day-items))
              m-key (dates/month-year-key date)
              month-header (when (not= m-key prev-month)
                             (dates/format-month-year date))
              gap (if prev-date
                    (max 0 (dec (or (dates/diff-days prev-date date) 1)))
                    0)]
          [(conj acc {:date date
                      :entries day-items
                      :events (vec (filter #(= (:type %) :event) day-items))
                      :tasks (vec (filter #(= (:type %) :task) day-items))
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

;; --- Google Tasks Import (with Recurrence Detection) ---

(def ^:private rrule-day->key
  {"SU" "sun" "MO" "mon" "TU" "tue" "WE" "wed" "TH" "thu" "FR" "fri" "SA" "sat"})

(defn parse-rrule
  "Parses an RFC 5545 RRULE string (e.g. 'RRULE:FREQ=WEEKLY;BYDAY=MO,TU,TH') into Lifestream recurrence."
  [s]
  (when (string? s)
    (when-let [[_ body] (re-find #"(?i)RRULE:([^\r\n]+)" s)]
      (let [parts (into {}
                        (keep (fn [seg]
                                (let [[k v] (str/split seg #"=" 2)]
                                  (when (and k v)
                                    [(str/upper-case (str/trim k)) (str/upper-case (str/trim v))])))
                              (str/split body #";")))
            freq (get parts "FREQ")
            byday (get parts "BYDAY")]
        (case freq
          "DAILY" "daily"
          "WEEKLY"
          (if-not (str/blank? byday)
            (let [days (->> (str/split byday #",")
                            (keep #(get rrule-day->key (str/trim %)))
                            set)]
              (cond
                (= days #{"mon" "tue" "wed" "thu" "fri"}) "weekdays"
                (= (count days) 7) "daily"
                (seq days) (dates/format-recurrence-days days)
                :else "weekly"))
            "weekly")
          "MONTHLY" "monthly"
          "YEARLY" "yearly"
          nil)))))

(defn- monthly-series? [recent]
  (let [parsed (mapv dates/parse-date recent)
        anchor-day (apply max (map :day parsed))]
    (and (every? (fn [{:keys [year month day]}]
                   (= day (min anchor-day (dates/days-in-month year month))))
                 parsed)
         (every? (fn [[{y1 :year m1 :month} {y2 :year m2 :month}]]
                   (let [exp-y (if (= m1 12) (inc y1) y1)
                         exp-m (if (= m1 12) 1 (inc m1))]
                     (and (= y2 exp-y) (= m2 exp-m))))
                 (map vector parsed (rest parsed))))))

(defn- yearly-series? [recent]
  (let [parsed (mapv dates/parse-date recent)
        anchor-day (apply max (map :day parsed))
        anchor-month (:month (first parsed))]
    (and (every? (fn [{:keys [year month day]}]
                   (and (= month anchor-month)
                        (= day (min anchor-day (dates/days-in-month year month)))))
                 parsed)
         (every? (fn [[{y1 :year} {y2 :year}]] (= y2 (inc y1)))
                 (map vector parsed (rest parsed))))))

(defn- next-weekday-in-set [iso day-set]
  (first
   (keep (fn [offset]
           (let [cand (dates/add-days iso offset)]
             (when (contains? day-set (dates/weekday-key cand))
               cand)))
         (range 1 8))))

(defn infer-recurrence-from-dates
  "Infers a Lifestream recurrence cadence from a sequence of ISO due dates for repeated
   Google Tasks instances sharing the same title."
  [iso-dates]
  (let [distinct-sorted (vec (sort (distinct (keep dates/normalize-date iso-dates))))
        recent (if (> (count distinct-sorted) 8)
                 (subvec distinct-sorted (- (count distinct-sorted) 8))
                 distinct-sorted)]
    (if (< (count recent) 2)
      ""
      (let [pairs (map vector recent (rest recent))
            diffs (mapv (fn [[a b]] (dates/diff-days a b)) pairs)]
        (cond
          (every? #(= 1 %) diffs)
          "daily"

          (every? #(= 7 %) diffs)
          "weekly"

          (monthly-series? recent)
          "monthly"

          (yearly-series? recent)
          "yearly"

          (and (>= (count recent) 3)
               (every? #(contains? #{"mon" "tue" "wed" "thu" "fri"} (dates/weekday-key %)) recent)
               (every? (fn [[a b]] (= b (next-weekday-in-set a #{"mon" "tue" "wed" "thu" "fri"}))) pairs))
          "weekdays"

          (and (>= (count recent) 3)
               (every? #(<= 1 % 6) diffs))
          (let [day-keys (mapv dates/weekday-key recent)
                day-set (set day-keys)
                freq-map (frequencies day-keys)]
            (if (and (>= (count day-set) 2)
                     (some #(>= % 2) (vals freq-map))
                     (every? (fn [[a b]] (= b (next-weekday-in-set a day-set))) pairs))
              (if (= day-set #{"mon" "tue" "wed" "thu" "fri"})
                "weekdays"
                (dates/format-recurrence-days day-set))
              ""))

          :else "")))))

(defn- extract-gtask-due-date [gtask]
  (let [due-raw (:due gtask)]
    (when (and (string? due-raw) (>= (count due-raw) 10))
      (dates/normalize-date (subs due-raw 0 10)))))

(defn- extract-gtask-explicit-recurrence [gtask]
  (or (when-let [r (:recurrence gtask)]
        (or (parse-rrule (if (sequential? r) (first r) (str r)))
            (let [norm (dates/normalize-recurrence (str r))]
              (when-not (str/blank? norm) norm))))
      (parse-rrule (:notes gtask))))

(defn google-task->entry
  "Converts a single Google Tasks API v1 task map into a Lifestream :task entry."
  [gtask {:keys [today list-name now recurrence completed-dates override-id override-date]}]
  (let [title (str/trim (or (:title gtask) ""))
        notes (str/trim (or (:notes gtask) ""))
        full-text (cond
                    (and (not (str/blank? title)) (not (str/blank? notes)))
                    (str title "\n" notes)
                    (not (str/blank? title)) title
                    :else notes)
        due-date (or override-date (extract-gtask-due-date gtask))
        done? (= "completed" (:status gtask))
        ts (or now (dates/now-iso))
        rec (or recurrence (extract-gtask-explicit-recurrence gtask) "")
        tag (when (and (string? list-name) (not (str/blank? list-name)))
              (normalize-tag (str/lower-case list-name)))]
    (when-not (str/blank? full-text)
      (make-entry {:id (or override-id (str "gtask-" (:id gtask)))
                   :type :task
                   :date (or due-date today (dates/today-iso))
                   :text full-text
                   :completed (if (str/blank? rec) done? false)
                   :recurrence rec
                   :completed-dates (if (str/blank? rec) #{} (or completed-dates #{}))
                   :tags (if tag [tag] [])
                   :created-at (or (:updated gtask) ts)
                   :updated-at ts}))))

(defn convert-google-tasks
  "Converts a list of Google Tasks API v1 items into Lifestream entries.
   Detects repeating tasks via explicit RRULE metadata or repeated due-date history across
   completed + active instances sharing the same title, collapsing each repeating series
   into a single recurring Lifestream task."
  [gtasks {:keys [today list-name include-completed? now]}]
  (let [non-empty (filter #(not (and (str/blank? (:title %)) (str/blank? (:notes %)))) gtasks)
        groups (vals (group-by (fn [t]
                                 [(str/lower-case (str/trim (or (:title t) "")))
                                  (str/trim (or (:notes t) ""))])
                               non-empty))]
    (vec
     (mapcat
      (fn [grp]
        (let [sorted-grp (sort-by #(or (extract-gtask-due-date %) "9999-99-99") grp)
              due-dates (keep extract-gtask-due-date sorted-grp)
              explicit-rec (some extract-gtask-explicit-recurrence sorted-grp)
              inferred-rec (or explicit-rec (infer-recurrence-from-dates due-dates))]
          (if-not (str/blank? inferred-rec)
            (let [active (filter #(not= "completed" (:status %)) sorted-grp)
                  completed (filter #(= "completed" (:status %)) sorted-grp)]
              (if (and (not include-completed?) (empty? active))
                []
                (let [earliest (first sorted-grp)
                      anchor-task (if include-completed?
                                    earliest
                                    (or (first active) earliest))
                      start-date (or (extract-gtask-due-date anchor-task) today (dates/today-iso))
                      done-dates (->> completed
                                      (keep extract-gtask-due-date)
                                      (filter #(not (neg? (compare % start-date))))
                                      set)
                      series-id (str "gtask-rec-" (:id earliest))]
                  (if-let [entry (google-task->entry anchor-task
                                                     {:today today
                                                      :list-name list-name
                                                      :now now
                                                      :recurrence inferred-rec
                                                      :completed-dates done-dates
                                                      :override-id series-id
                                                      :override-date start-date})]
                    [entry]
                    []))))
            (->> sorted-grp
                 (filter #(or include-completed? (not= "completed" (:status %))))
                 (keep #(google-task->entry % {:today today :list-name list-name :now now}))))))
      groups))))

(defn merge-imported-tasks
  "Merges imported Google Tasks into existing entries, skipping duplicates and updating
   recurrence/completed-dates if a previously imported series gained new occurrences.
   Returns {:entries updated-entries :imported-count n :skipped-count m :recurring-count r}."
  [existing-entries imported-entries]
  (let [existing-by-id (into {} (map (juxt :id identity) existing-entries))]
    (reduce
     (fn [{:keys [entries imported-count skipped-count recurring-count]} candidate]
       (if-let [prev (get existing-by-id (:id candidate))]
         (let [merged-dates (into (or (:completed-dates prev) #{}) (:completed-dates candidate))
               new-rec (if (str/blank? (:recurrence prev)) (:recurrence candidate) (:recurrence prev))
               updated? (or (not= merged-dates (:completed-dates prev))
                            (not= new-rec (:recurrence prev)))]
           (if updated?
             {:entries (sort-entries
                        (update-entry-by-id
                         entries (:id candidate)
                         #(assoc % :recurrence new-rec :completed-dates merged-dates)))
              :imported-count imported-count
              :skipped-count (inc skipped-count)
              :recurring-count recurring-count}
             {:entries entries
              :imported-count imported-count
              :skipped-count (inc skipped-count)
              :recurring-count recurring-count}))
         (let [ord (next-order-for-day entries (:date candidate))
               with-ord (assoc candidate :order ord)]
           {:entries (sort-entries (conj entries with-ord))
            :imported-count (inc imported-count)
            :skipped-count skipped-count
            :recurring-count (if (recurring-task? with-ord) (inc recurring-count) recurring-count)})))
     {:entries (vec existing-entries) :imported-count 0 :skipped-count 0 :recurring-count 0}
     imported-entries)))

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
                   :tags ["journal"]
                   :text "Started tracking daily events, observations, and tasks in a single chronological stream."
                   :created-at now})
      (make-entry {:id "demo-yest-event"
                   :type :event
                   :date (d -1)
                   :time "10:30"
                   :order 0
                   :tags ["social"]
                   :text "Coffee with Maya at Stumptown"
                   :created-at now})
      (make-entry {:id "demo-yest-obs-1"
                   :type :observation
                   :date (d -1)
                   :order 1
                   :tags ["outdoors"]
                   :text "Rain cleared up in the afternoon; walked around the lake before sunset."
                   :created-at now})
      (make-entry {:id "demo-yest-obs-2"
                   :type :observation
                   :date (d -1)
                   :order 2
                   :tags ["reading"]
                   :text "Finished reading chapter 4 of Designing Data-Intensive Applications."
                   :created-at now})
      (make-entry {:id "demo-yest-task-1"
                   :type :task
                   :date (d -1)
                   :order 3
                   :tags ["errands"]
                   :text "Pick up groceries for the week"
                   :completed true
                   :created-at now})
      (make-entry {:id "demo-today-event-1"
                   :type :event
                   :date today
                   :time "09:30"
                   :order 0
                   :tags ["work"]
                   :text "Team sync & sprint planning"
                   :created-at now})
      (make-entry {:id "demo-today-event-2"
                   :type :event
                   :date today
                   :time "17:00"
                   :order 1
                   :tags ["health"]
                   :text "Dentist appointment — Dr. Patel"
                   :created-at now})
      (make-entry {:id "demo-today-task-1"
                   :type :task
                   :date today
                   :order 2
                   :tags ["finance" "personal"]
                   :text "Review quarterly budget spreadsheet"
                   :completed false
                   :created-at now})
      (make-entry {:id "demo-today-task-rec"
                   :type :task
                   :date (d -1)
                   :order 3
                   :tags ["health"]
                   :recurrence "daily"
                   :completed-dates #{(d -1)}
                   :text "Take daily vitamins"
                   :created-at now})
      (make-entry {:id "demo-today-task-2"
                   :type :task
                   :date today
                   :order 4
                   :tags ["home"]
                   :text "Water the indoor plants"
                   :completed true
                   :created-at now})
      (make-entry {:id "demo-today-obs-1"
                   :type :observation
                   :date today
                   :order 5
                   :tags ["journal"]
                   :text "Slept really well — morning espresso hit the spot."
                   :created-at now})
      (make-entry {:id "demo-today-obs-2"
                   :type :observation
                   :date today
                   :order 6
                   :tags ["journal"]
                   :text "Click any entry to edit, drag entries within a day to reorder or across days to reschedule."
                   :created-at now})
      (make-entry {:id "demo-tom-event"
                   :type :event
                   :date (d 1)
                   :time "12:00"
                   :order 0
                   :tags ["social"]
                   :text "Lunch with Alex"
                   :created-at now})
      (make-entry {:id "demo-tom-task"
                   :type :task
                   :date (d 1)
                   :order 1
                   :tags ["travel" "family"]
                   :text "Send flight confirmation to parents"
                   :completed false
                   :created-at now})
      (make-entry {:id "demo-next-week"
                   :type :event
                   :date (d 6)
                   :time "19:30"
                   :order 0
                   :tags ["social"]
                   :text "Symphony concert downtown"
                   :created-at now})
      (make-entry {:id "demo-next-month"
                   :type :event
                   :date (d 35)
                   :time "08:00"
                   :order 0
                   :tags ["health"]
                   :text "Annual physical checkup"
                   :created-at now})])))
