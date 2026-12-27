(ns lifestream.model
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [lifestream.dates :as dates]))

(def entry-types [:event :observation :task])

(def type-labels
  {:event "Event"
   :observation "Observation"
   :task "Task"})

(def idea-sizes [:small :medium :large :xl])

(def idea-size-labels
  {:small "Small"
   :medium "Medium"
   :large "Large"
   :xl "XL"})

(def idea-size-short-labels
  {:small "S"
   :medium "M"
   :large "L"
   :xl "XL"})

(def idea-size-wire
  {:small "small"
   :medium "medium"
   :large "large"
   :xl "XL"})

(defn normalize-idea-size [s]
  (let [v (cond
            (keyword? s) (str/lower-case (name s))
            (string? s) (str/lower-case (str/trim s))
            :else "")]
    (case v
      ("s" "small") :small
      ("m" "medium" "med") :medium
      ("l" "large" "lg") :large
      ("xl" "x-large" "xlarge" "extra-large" "extra large") :xl
      :medium)))

(def ideas-sheet-headers
  ["text" "size" "tags" "order" "id" "created_at" "updated_at" "completed" "iceboxed"])

(def habits-sheet-headers
  ["trigger" "actions" "order" "id" "created_at" "updated_at" "timing"])

(def habit-timing-options
  [{:value "after" :label "After"}
   {:value "before" :label "Before"}])

(defn normalize-habit-timing [v]
  (let [s (cond
            (keyword? v) (str/lower-case (name v))
            (string? v) (str/lower-case (str/trim v))
            :else "")]
    (if (= s "before") "before" "after")))

(defn habit-timing-label [timing]
  (if (= (normalize-habit-timing timing) "before") "Before" "After"))

(def settings-sheet-headers
  ["key" "value" "updated_at"])

(def themes
  [{:id "air"
    :label "Air"
    :swatches ["#fafaf9" "#0284c7" "#059669"]}
   {:id "roots"
    :label "Roots"
    :swatches ["#f5efe6" "#8b5a2b" "#4d7c3f"]}
   {:id "ocean"
    :label "Ocean"
    :swatches ["#eef6fb" "#0284c7" "#0e7490"]}
   {:id "terminal"
    :label "Terminal"
    :swatches ["#1d1808" "#d2bd25" "#8b5990"]}
   {:id "forest"
    :label "Forest"
    :swatches ["#eff5f0" "#2f6f4e" "#84a98c"]}])

(def ^:private valid-theme-ids (set (map :id themes)))

(defn normalize-theme [v]
  (let [s (cond
            (keyword? v) (str/lower-case (name v))
            (string? v) (str/lower-case (str/trim v))
            :else "")]
    (if (contains? valid-theme-ids s) s "air")))

(defn normalize-ideas-panel-position [v]
  (let [s (cond
            (keyword? v) (str/lower-case (name v))
            (string? v) (str/lower-case (str/trim v))
            :else "")]
    (if (= s "left") :left :right)))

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
  ([entries tag-mru] (sorted-tags-by-mru entries tag-mru nil))
  ([entries tag-mru ideas]
   (let [all-items (concat entries ideas)
         from-entries (reduce
                       (fn [acc e]
                         (let [ts (or (:updated-at e) (:created-at e) "")]
                           (reduce (fn [m tag]
                                     (update m tag (fn [prev]
                                                     (if (and prev (pos? (compare prev ts))) prev ts))))
                                   acc
                                   (:tags e))))
                       {}
                       all-items)
         merged (merge-with (fn [a b] (if (pos? (compare (or a "") (or b ""))) a b))
                            from-entries
                            (or tag-mru {}))]
     (->> merged
          (sort (fn [[t1 ts1] [t2 ts2]]
                  (let [c (compare (or ts2 "") (or ts1 ""))]
                    (if (zero? c) (compare t1 t2) c))))
          (mapv first)))))

(def type-filter-options
  [{:value nil :label "All"}
   {:value :event :label "Events"}
   {:value :task :label "Tasks"}
   {:value :observation :label "Observations"}])

(defn normalize-type-filter [v]
  (let [kw (cond
             (keyword? v) v
             (and (string? v) (not (str/blank? v))) (keyword (str/lower-case (str/trim v)))
             :else nil)]
    (when (contains? #{:event :task :observation} kw) kw)))

(defn matches-type-filter? [entry active-type]
  (or (nil? active-type)
      (= (:type entry) active-type)))

(defn matches-tag-filter? [entry active-tags]
  (if (empty? active-tags)
    true
    (let [entry-tags (set (:tags entry))]
      (every? entry-tags active-tags))))

(defn visible-entries
  [entries {:keys [hide-completed? editing-id active-tags active-type animating-completed]}]
  (vec (filter (fn [e]
                 (and (matches-type-filter? e active-type)
                      (matches-tag-filter? e active-tags)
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

(defn disconnected?
  "Returns true when in Google Sheet mode and not currently connected/synced to the Google Sheet
   (e.g. offline, session expired, sync error, or missing web access token).
   Editing remains allowed locally and will 3-way merge when reconnected."
  [state]
  (and (= (:storage-mode state) :google)
       (or (not= (:auth-status state) :ready)
           (nil? (:spreadsheet-id state))
           (true? (:token-expired? state))
           (= (:sync-status state) :error)
           (true? (:offline? state))
           (and (not (:android-mode? state))
                (str/blank? (or (:access-token state) ""))))))

(defn read-only?
  "Editing is allowed even when temporarily offline or disconnected from Google Sheets
   (edits are saved locally and 3-way merged on reconnect). Only blocks mutations before
   initial sign-in/load completes."
  [state]
  (and (= (:storage-mode state) :google)
       (not= (:auth-status state) :ready)))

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

(defn complete-and-end-recurring-task
  "Checks off a recurring task on `display-date` and ends its recurrence on that date
   so all future occurrences are removed while preserving all past occurrences and
   completion history."
  ([entries id display-date] (complete-and-end-recurring-task entries id display-date (dates/now-iso)))
  ([entries id display-date now]
   (update-entry-by-id
    entries id
    (fn [e]
      (if-not (recurring-task? e)
        e
        (let [d (or (dates/normalize-date display-date) (:date e))
              next-dates (conj (or (:completed-dates e) #{}) d)
              ended-rec (dates/with-recurrence-until (:recurrence e) d)]
          (assoc e
                 :recurrence ended-rec
                 :completed-dates next-dates
                 :updated-at now)))))))

(defn build-feed-days
  "Builds the ordered chronological list of day models for the vertical schedule feed
   within [today - window-before .. today + window-after] (plus `composer-date` if active
   outside that window). Expands recurring tasks and events onto matching days in the window."
  [entries {:keys [today window-before window-after hide-completed? editing-id editing-occ-key
                   composer-date active-tags active-type animating-completed]}]
  (let [wb (or window-before 14)
        wa (or window-after 14)
        start-date (dates/add-days today (- wb))
        end-date (dates/add-days today wa)
        window-dates (dates/date-range start-date end-date)
        tag-filtered (filter #(and (matches-type-filter? % active-type)
                                   (matches-tag-filter? % active-tags))
                             entries)
        non-recurring (remove recurring-entry? tag-filtered)
        recurring (vec (filter recurring-entry? tag-filtered))
        vis-non-rec (visible-entries non-recurring {:hide-completed? hide-completed?
                                                    :editing-id editing-id
                                                    :active-tags nil
                                                    :animating-completed animating-completed})
        by-date (group-by :date vis-non-rec)
        all-dates (-> (set window-dates)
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
                                           (= (:occurrence-key e) editing-occ-key)
                                           (and (nil? editing-occ-key)
                                                (= (:id e) editing-id)
                                                (not (:virtual-occurrence? e)))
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

(defn feed-edge-counts
  "Returns {:earlier-count n :later-count m} counting visible non-recurring entries strictly
   outside [today - window-before .. today + window-after]."
  [entries {:keys [today window-before window-after hide-completed? editing-id active-tags active-type animating-completed]}]
  (let [wb (or window-before 14)
        wa (or window-after 14)
        start-date (dates/add-days today (- wb))
        end-date (dates/add-days today wa)
        vis (visible-entries (remove recurring-entry? entries)
                             {:hide-completed? hide-completed?
                              :editing-id editing-id
                              :active-tags active-tags
                              :active-type active-type
                              :animating-completed animating-completed})]
    (reduce
     (fn [acc e]
       (let [d (:date e)]
         (cond
           (neg? (compare d start-date)) (update acc :earlier-count inc)
           (pos? (compare d end-date)) (update acc :later-count inc)
           :else acc)))
     {:earlier-count 0 :later-count 0}
     vis)))

(defn overdue-tasks-from-days
  "Collects all uncompleted task occurrences from days strictly prior to today (preserving
   chronological order) with distinct `overdue::` occurrence keys so they can be shown in
   a dedicated overdue section right before today while still appearing on their past days."
  [days {:keys [animating-completed]}]
  (->> days
       (filter :past?)
       (mapcat :tasks)
       (filter (fn [t]
                 (let [orig-occ (or (:occurrence-key t) (:id t))]
                   (or (not (:display-completed? t))
                       (contains? animating-completed orig-occ)))))
       (mapv (fn [t]
               (let [orig-occ (or (:occurrence-key t) (:id t))]
                 (assoc t
                        :overdue? true
                        :overdue-source-date (:display-date t)
                        :orig-occurrence-key orig-occ
                        :occurrence-key (str "overdue::" orig-occ)))))))

(def ^:private recurring-overdue-lookback-days 14)

(defn overdue-tasks
  "Collects uncompleted tasks strictly prior to `today`:
   - ALL uncompleted non-recurring tasks from any past date (even before the visible window).
   - Uncompleted recurring task occurrences within the past 14 days (capped so multi-year
     recurring series never flood the overdue section or DOM)."
  [entries {:keys [today active-tags active-type animating-completed]}]
  (if (and (some? active-type) (not= active-type :task))
    []
    (let [tag-filtered (filter #(and (= :task (:type %))
                                     (matches-tag-filter? % active-tags))
                               entries)
        non-rec-overdue
        (->> tag-filtered
             (remove recurring-entry?)
             (filter (fn [t]
                       (and (neg? (compare (:date t) today))
                            (or (not (:completed t))
                                (contains? animating-completed (:id t))))))
             (map (fn [t]
                    (let [orig-occ (:id t)]
                      (assoc t
                             :display-date (:date t)
                             :display-completed? (boolean (:completed t))
                             :virtual-occurrence? false
                             :overdue? true
                             :overdue-source-date (:date t)
                             :orig-occurrence-key orig-occ
                             :occurrence-key (str "overdue::" orig-occ))))))
        rec-tasks (vec (filter recurring-entry? tag-filtered))
        rec-dates (if (seq rec-tasks)
                    (dates/date-range (dates/add-days today (- recurring-overdue-lookback-days))
                                      (dates/add-days today -1))
                    [])
        rec-overdue
        (for [d rec-dates
              t rec-tasks
              :when (dates/recurrence-matches? (:date t) (:recurrence t) d)
              :let [orig-occ (occurrence-key t d)
                    done? (completed-on-date? t d)]
              :when (or (not done?) (contains? animating-completed orig-occ))]
          (assoc t
                 :display-date d
                 :display-completed? done?
                 :virtual-occurrence? (not= d (:date t))
                 :overdue? true
                 :overdue-source-date d
                 :orig-occurrence-key orig-occ
                 :occurrence-key (str "overdue::" orig-occ)))]
      (->> (concat non-rec-overdue rec-overdue)
           (sort-by (fn [t] (into [(:display-date t)] (day-item-sort-key t))))
           vec))))

;; --- Google Tasks Import (with Recurrence Detection) ---

(def ^:private rrule-day->key
  {"SU" "sun" "MO" "mon" "TU" "tue" "WE" "wed" "TH" "thu" "FR" "fri" "SA" "sat"})

(defn parse-rrule
  "Parses an RFC 5545 RRULE string (e.g. 'RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH' or
   'RRULE:FREQ=MONTHLY;INTERVAL=3;BYDAY=1TH') into Lifestream recurrence."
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
            interval (min 99 (max 1 (or (dates/parse-int (get parts "INTERVAL")) 1)))
            byday (get parts "BYDAY")
            bymonthday (dates/parse-int (get parts "BYMONTHDAY"))]
        (case freq
          "DAILY"
          (dates/format-custom-recurrence {:interval interval :unit :days})

          "WEEKLY"
          (let [days (if-not (str/blank? byday)
                       (->> (str/split byday #",")
                            (keep #(get rrule-day->key (str/trim %)))
                            set)
                       #{})]
            (dates/format-custom-recurrence {:interval interval :unit :weeks :days days}))

          "MONTHLY"
          (if-let [[_ nth-s wd-code] (when-not (str/blank? byday)
                                       (re-find #"^(-1|\+?[1-5])(SU|MO|TU|WE|TH|FR|SA)$"
                                                (str/trim (first (str/split byday #",")))))]
            (let [nth-val (dates/parse-int (str/replace nth-s #"^\+" ""))
                  wd-key (get rrule-day->key wd-code)]
              (dates/format-custom-recurrence {:interval interval
                                               :unit :months
                                               :month-mode :nth-weekday
                                               :nth nth-val
                                               :weekday wd-key}))
            (if (and (= interval 1) (nil? bymonthday))
              "monthly"
              (dates/format-custom-recurrence {:interval interval
                                               :unit :months
                                               :month-mode :day-of-month
                                               :day (when (and bymonthday (<= 1 bymonthday 31))
                                                      (when (> interval 1) bymonthday))})))

          "YEARLY"
          (dates/format-custom-recurrence {:interval interval :unit :years})

          nil)))))

(defn parse-rrule-until
  "Extracts the UNTIL date from an RRULE string as 'YYYY-MM-DD', or nil."
  [s]
  (when (string? s)
    (when-let [[_ y m d] (re-find #"(?i)UNTIL=(\d{4})(\d{2})(\d{2})" s)]
      (dates/normalize-date (str y "-" m "-" d)))))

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

(defn- ratio-matching [pred coll]
  (if (empty? coll)
    0.0
    (/ (double (count (filter pred coll)))
       (double (count coll)))))

(defn- median-val [nums]
  (when (seq nums)
    (let [s (vec (sort nums))]
      (nth s (quot (count s) 2)))))

(defn infer-recurrence-from-dates
  "Infers a Lifestream recurrence cadence from a sequence of ISO dates for repeated
   Google Tasks instances sharing the same title. Tolerates occasional skipped days,
   holidays, or 1-day reschedules."
  [iso-dates]
  (let [distinct-sorted (vec (sort (distinct (keep dates/normalize-date iso-dates))))
        recent (if (> (count distinct-sorted) 12)
                 (subvec distinct-sorted (- (count distinct-sorted) 12))
                 distinct-sorted)]
    (if (< (count recent) 2)
      ""
      (let [pairs (map vector recent (rest recent))
            diffs (mapv (fn [[a b]] (dates/diff-days a b)) pairs)
            n-diffs (count diffs)
            avg-diff (/ (double (reduce + 0 diffs)) (double n-diffs))
            day-keys (mapv dates/weekday-key recent)
            freq-map (frequencies day-keys)
            dominant-days (set (keep (fn [[d c]] (when (>= c 2) d)) freq-map))]
        (cond
          ;; 1. Exact matches take priority over gap-tolerant fallbacks
          (every? #(= 1 %) diffs)
          "daily"

          (every? #(= 7 %) diffs)
          "weekly"

          (monthly-series? recent)
          "monthly"

          (yearly-series? recent)
          "yearly"

          ;; Exact weekdays (Mon-Fri)
          (and (>= (count recent) 3)
               (every? #(contains? #{"mon" "tue" "wed" "thu" "fri"} %) day-keys)
               (every? (fn [[a b]] (= b (next-weekday-in-set a #{"mon" "tue" "wed" "thu" "fri"}))) pairs))
          "weekdays"

          ;; Exact custom days of week
          (and (>= (count recent) 3)
               (every? #(<= 1 % 6) diffs)
               (let [day-set (set day-keys)]
                 (and (>= (count day-set) 2)
                      (some #(>= % 2) (vals freq-map))
                      (every? (fn [[a b]] (= b (next-weekday-in-set a day-set))) pairs))))
          (let [day-set (set day-keys)]
            (if (= day-set #{"mon" "tue" "wed" "thu" "fri"})
              "weekdays"
              (dates/format-recurrence-days day-set)))

          ;; 2. Gap- & jitter-tolerant fallbacks (handles skipped days, holidays, reschedules)
          ;; Weekdays / custom days of week with occasional holiday/skip gaps
          (and (>= (count recent) 4)
               (<= 2 (count dominant-days) 5)
               (>= (ratio-matching #(contains? dominant-days %) day-keys) 0.75)
               (>= (ratio-matching (fn [[a b]] (= b (next-weekday-in-set a dominant-days))) pairs) 0.5))
          (if (= dominant-days #{"mon" "tue" "wed" "thu" "fri"})
            "weekdays"
            (dates/format-recurrence-days dominant-days))

          ;; Daily with occasional skipped day(s)
          (and (>= n-diffs 2)
               (>= (ratio-matching #(= 1 %) diffs) 0.5)
               (= 1 (median-val diffs))
               (<= avg-diff 2.5))
          "daily"

          ;; Weekly with skipped weeks (multiples of 7) or ±2d reschedule jitter
          (or (and (>= n-diffs 2)
                   (some #(= 7 %) diffs)
                   (>= (ratio-matching #(and (pos? %) (zero? (rem % 7))) diffs) 0.55))
              (and (>= n-diffs 2)
                   (>= (ratio-matching #(<= 5 % 9) diffs) 0.55)
                   (<= 5.5 avg-diff 8.5)))
          "weekly"

          ;; Monthly (including Nth-weekday-of-month 28/35d intervals or occasional skipped month)
          (and (>= n-diffs 2)
               (some #(<= 27 % 35) diffs)
               (>= (ratio-matching #(or (<= 27 % 35) (<= 56 % 64)) diffs) 0.6))
          "monthly"

          ;; Yearly (including slight leap-year or Nth-weekday-of-month jitter)
          (and (>= n-diffs 1)
               (>= (ratio-matching #(<= 358 % 372) diffs) 0.6))
          "yearly"

          :else "")))))

(defn recurrence-stale-days
  "Number of days past the latest completed occurrence before a completed-only
   recurring task is considered old/stopped compared to its cadence."
  [recurrence]
  (let [rec (dates/normalize-recurrence recurrence)]
    (cond
      (= rec "daily") 14
      (= rec "weekdays") 21
      (dates/custom-days-recurrence? rec) 28
      (= rec "weekly") 42
      (= rec "monthly") 120
      (= rec "yearly") 550
      (dates/custom-recurrence? rec)
      (let [{:keys [interval unit]} (dates/parse-custom-recurrence rec)]
        (case unit
          :days (max 14 (* 7 interval))
          :weeks (max 42 (* 21 interval))
          :months (max 120 (* 90 interval))
          :years (max 550 (* 450 interval))
          42))
      :else 42)))

(defn stale-completed-series?
  "Returns true if `latest-date` is older than `today` by more than the staleness
   threshold for `recurrence`."
  [latest-date recurrence today]
  (when-let [d (and (not (str/blank? recurrence))
                    (dates/valid-date? latest-date)
                    (dates/valid-date? today)
                    (dates/diff-days latest-date today))]
    (> d (recurrence-stale-days recurrence))))

(defn- extract-gtask-scheduled-date [gtask]
  (let [sched (:scheduled_time gtask)]
    (when (sequential? sched)
      (let [entry (or (some #(when (:current %) %) sched)
                      (first sched))
            start-raw (when (map? entry) (:start entry))]
        (when (string? start-raw)
          (or (:date (dates/parse-iso-datetime-local start-raw))
              (when (>= (count start-raw) 10)
                (dates/normalize-date (subs start-raw 0 10)))))))))

(defn- extract-gtask-due-date [gtask]
  (or (let [due-raw (:due gtask)]
        (when (and (string? due-raw) (>= (count due-raw) 10))
          (dates/normalize-date (subs due-raw 0 10))))
      (extract-gtask-scheduled-date gtask)))

(defn- extract-gtask-completed-date [gtask]
  (let [comp-raw (:completed gtask)]
    (when (and (string? comp-raw) (>= (count comp-raw) 10))
      (or (:date (dates/parse-iso-datetime-local comp-raw))
          (dates/normalize-date (subs comp-raw 0 10))))))

(defn- extract-gtask-instance-date [gtask]
  (or (extract-gtask-due-date gtask)
      (extract-gtask-completed-date gtask)))

(def ^:private takeout-day->key
  {"SUNDAY" "sun"
   "MONDAY" "mon"
   "TUESDAY" "tue"
   "WEDNESDAY" "wed"
   "THURSDAY" "thu"
   "FRIDAY" "fri"
   "SATURDAY" "sat"})

(defn parse-takeout-recurrence
  "Parses a Google Takeout tasks#taskRecurrence object into {:id :recurrence :anchor-weekday :first-date :end-date :stopped? :ended?}."
  [rec-obj eff-today]
  (when (map? rec-obj)
    (let [schedule (:schedule rec-obj)
          interval (:interval schedule)
          mult (min 99 (max 1 (or (when (number? (:interval_multiplier interval))
                                    (int (:interval_multiplier interval)))
                                  (dates/parse-int (str (:interval_multiplier interval)))
                                  1)))
          first-raw (:first_instance_date schedule)
          first-date (when (and (string? first-raw) (>= (count first-raw) 10))
                       (dates/normalize-date (subs first-raw 0 10)))
          end-raw (get-in schedule [:end_condition :date_boundary])
          end-date (when (and (string? end-raw) (>= (count end-raw) 10))
                     (dates/normalize-date (subs end-raw 0 10)))
          stopped? (boolean (:stopped rec-obj))
          ended? (or stopped?
                     (boolean (and end-date eff-today (neg? (compare end-date eff-today)))))
          {:keys [recurrence anchor-weekday]}
          (cond
            (contains? interval :daily)
            {:recurrence (dates/format-custom-recurrence {:interval mult :unit :days})}

            (contains? interval :weekly)
            (let [raw-days (get-in interval [:weekly :day_of_week])
                  days (->> raw-days
                            (keep #(get takeout-day->key (str/upper-case (str %))))
                            set)]
              (if (and (= mult 1) (= (count days) 1))
                {:recurrence "weekly" :anchor-weekday (first days)}
                {:recurrence (dates/format-custom-recurrence {:interval mult :unit :weeks :days days})
                 :anchor-weekday (when (= (count days) 1) (first days))}))

            (contains? interval :monthly)
            (let [m-obj (:monthly interval)
                  mdow (:monthly_day_of_week m-obj)
                  dom (:day_of_month m-obj)]
              (cond
                (map? mdow)
                (let [wn (or (when (number? (:week_number mdow)) (int (:week_number mdow)))
                             (when (:last_week mdow) -1)
                             1)
                      wd (get takeout-day->key (str/upper-case (str (:day_of_week mdow))))]
                  {:recurrence (dates/format-custom-recurrence
                                {:interval mult
                                 :unit :months
                                 :month-mode :nth-weekday
                                 :nth wn
                                 :weekday (or wd (when first-date (dates/weekday-key first-date)) "mon")})})

                (and (number? dom) (<= 1 (int dom) 31))
                (if (= mult 1)
                  {:recurrence "monthly"}
                  {:recurrence (dates/format-custom-recurrence
                                {:interval mult
                                 :unit :months
                                 :month-mode :day-of-month
                                 :day (int dom)})})

                :else
                {:recurrence (dates/format-custom-recurrence
                              {:interval mult :unit :months :month-mode :day-of-month :day nil})}))

            (contains? interval :yearly)
            {:recurrence (dates/format-custom-recurrence {:interval mult :unit :years})}

            :else {:recurrence ""})]
      {:id (:id rec-obj)
       :title (:title rec-obj)
       :recurrence (or recurrence "")
       :anchor-weekday anchor-weekday
       :first-date first-date
       :end-date end-date
       :stopped? stopped?
       :ended? ended?})))

(defn- next-date-on-weekday [min-iso weekday-key]
  (or (some (fn [offset]
              (let [cand (dates/add-days min-iso offset)]
                (when (= (dates/weekday-key cand) weekday-key) cand)))
            (range 0 8))
      min-iso))

(defn- gtask-visible-active? [t]
  (and (not= "completed" (:status t))
       (not= "PAST_HIDDEN" (:visibility t))))

(defn- extract-gtask-explicit-recurrence [gtask]
  (or (when-let [r (or (:recurrence gtask) (:rrule gtask) (:recurrence_schedule gtask) (:schedule gtask))]
        (let [rules (if (sequential? r) r [r])]
          (or (some #(parse-rrule (str %)) rules)
              (some (fn [x]
                      (let [norm (dates/normalize-recurrence (str x))]
                        (when-not (str/blank? norm) norm)))
                    rules))))
      (parse-rrule (:notes gtask))))

(defn google-task->entry
  "Converts a single Google Tasks API v1 task map into a Lifestream :task entry."
  [gtask {:keys [today list-name now recurrence completed-dates override-id override-date source-gtask-ids]}]
  (let [title (str/trim (or (:title gtask) ""))
        notes (str/trim (or (:notes gtask) ""))
        full-text (cond
                    (and (not (str/blank? title)) (not (str/blank? notes)))
                    (str title "\n" notes)
                    (not (str/blank? title)) title
                    :else notes)
        due-date (or override-date (extract-gtask-instance-date gtask))
        done? (= "completed" (:status gtask))
        ts (or now (dates/now-iso))
        rec (or recurrence (extract-gtask-explicit-recurrence gtask) "")
        tag (when (and (string? list-name) (not (str/blank? list-name)))
              (normalize-tag (str/lower-case list-name)))
        entry (when-not (str/blank? full-text)
                (make-entry {:id (or override-id (str "gtask-" (:id gtask)))
                             :type :task
                             :date (or due-date today (dates/today-iso))
                             :text full-text
                             :completed (if (str/blank? rec) done? false)
                             :recurrence rec
                             :completed-dates (if (str/blank? rec) #{} (or completed-dates #{}))
                             :tags (if tag [tag] [])
                             :created-at (or (:updated gtask) ts)
                             :updated-at ts}))]
    (cond-> entry
      (and entry (seq source-gtask-ids))
      (assoc :source-gtask-ids source-gtask-ids))))

(defn convert-google-tasks
  "Converts a list of Google Tasks API v1 / Takeout items into Lifestream entries.
   - Always collapses all tasks with the exact same title and description into a single task.
   - Uses Google Takeout's exact `:recurrences` schedules (via `:task_recurrence_id`) when present,
     falling back to explicit RRULE metadata or inferred due/completion date history.
   - Excludes stopped/ended or stale completed-only recurring series unless `:include-stale-recurring?` is true."
  [gtasks {:keys [today list-name recurrences include-completed? include-stale-recurring? now]}]
  (let [eff-today (or today (dates/today-iso))
        rec-by-id (into {}
                        (keep (fn [r]
                                (when-let [parsed (parse-takeout-recurrence r eff-today)]
                                  (when (:id parsed) [(:id parsed) parsed])))
                              (or recurrences [])))
        non-empty (filter #(not (and (str/blank? (:title %)) (str/blank? (:notes %)))) gtasks)
        groups (vals (group-by (fn [t]
                                 [(str/lower-case (str/trim (or (:title t) "")))
                                  (str/lower-case (str/trim (or (:notes t) "")))])
                               non-empty))]
    (vec
     (mapcat
      (fn [grp]
        (let [sorted-grp (sort-by #(or (extract-gtask-instance-date %) "9999-99-99") grp)
              instance-dates (vec (keep extract-gtask-instance-date sorted-grp))
              ;; Pick the most recent linked Takeout recurrence object if present
              linked-recs (->> sorted-grp
                               (keep #(when-let [rid (:task_recurrence_id %)] (get rec-by-id rid)))
                               vec)
              takeout-rec (or (some #(when-not (:ended? %) %) (reverse linked-recs))
                              (last linked-recs))
              explicit-rec (some extract-gtask-explicit-recurrence sorted-grp)
              inferred-rec (cond
                             (and takeout-rec (not (str/blank? (:recurrence takeout-rec))))
                             (:recurrence takeout-rec)

                             (not (str/blank? explicit-rec))
                             explicit-rec

                             :else
                             (infer-recurrence-from-dates instance-dates))
              member-ids (set (keep #(when (:id %) (str "gtask-" (:id %))) sorted-grp))
              active (filter gtask-visible-active? sorted-grp)
              completed (filter #(= "completed" (:status %)) sorted-grp)
              has-active? (boolean (seq active))]
          (if-not (str/blank? inferred-rec)
            (let [earliest (first sorted-grp)
                  latest (last sorted-grp)
                  latest-date (or (extract-gtask-instance-date latest) (last instance-dates))
                  stale? (cond
                           (and takeout-rec (:ended? takeout-rec))
                           true

                           (not has-active?)
                           (boolean (stale-completed-series? latest-date inferred-rec eff-today))

                           :else false)]
              (if (and stale? (not include-stale-recurring?))
                []
                (let [anchor-task (if (and include-completed? has-active?)
                                    earliest
                                    (or (first active) latest))
                      raw-date (or (extract-gtask-instance-date anchor-task)
                                   (:first-date takeout-rec)
                                   eff-today)
                      start-date (cond
                                   (or has-active? include-completed?)
                                   raw-date

                                   (and (= inferred-rec "weekly") (:anchor-weekday takeout-rec))
                                   (next-date-on-weekday eff-today (:anchor-weekday takeout-rec))

                                   :else
                                   (dates/next-matching-recurrence-date
                                    (or (:first-date takeout-rec) raw-date)
                                    inferred-rec
                                    eff-today))
                      done-dates (->> completed
                                      (keep extract-gtask-instance-date)
                                      (filter #(not (neg? (compare % start-date))))
                                      set)
                      series-id (if-let [rid (:id takeout-rec)]
                                  (str "gtask-rec-" rid)
                                  (str "gtask-rec-" (:id earliest)))]
                  (if-let [entry (google-task->entry anchor-task
                                                     {:today eff-today
                                                      :list-name list-name
                                                      :now now
                                                      :recurrence inferred-rec
                                                      :completed-dates done-dates
                                                      :override-id series-id
                                                      :override-date start-date
                                                      :source-gtask-ids (conj member-ids series-id)})]
                    [(cond-> entry
                       (and (not has-active?) (not stale?) (nil? takeout-rec))
                       (assoc :gtask-recovered-series? true)
                       stale?
                       (assoc :gtask-stale-series? true))]
                    []))))
            ;; Non-recurring (or irregular) group: ALWAYS collapse exact same title + description
            ;; into a single task rather than importing duplicate copies!
            (let [chosen (cond
                           has-active? (first active)
                           include-completed? (last completed)
                           :else nil)]
              (if-let [entry (when chosen
                               (google-task->entry chosen {:today eff-today
                                                           :list-name list-name
                                                           :now now
                                                           :source-gtask-ids member-ids}))]
                [entry]
                [])))))
      groups))))

(defn extract-takeout-task-lists
  "Extracts normalized task lists [{:id :title :items :recurrences}] from a parsed Google Takeout Tasks.json."
  [parsed]
  (let [raw-lists (cond
                    (and (map? parsed) (sequential? (:items parsed))
                         (some #(or (= "tasks#tasks" (:kind %)) (sequential? (:items %))) (:items parsed)))
                    (:items parsed)

                    (and (map? parsed) (sequential? (:items parsed)))
                    [{:id "takeout-0" :title (or (:title parsed) "Tasks")
                      :items (:items parsed)
                      :recurrences (:recurrences parsed)}]

                    (sequential? parsed)
                    [{:id "takeout-0" :title "Tasks" :items parsed :recurrences []}]

                    :else [])]
    (vec
     (map-indexed
      (fn [idx lst]
        {:id (or (when-not (str/blank? (str (:id lst))) (str (:id lst)))
                 (str "takeout-list-" idx))
         :title (let [t (str/trim (or (:title lst) ""))]
                  (if (str/blank? t) (str "List " (inc idx)) t))
         :items (vec (remove :deleted (or (:items lst) [])))
         :recurrences (vec (or (:recurrences lst) []))})
      raw-lists))))

(defn convert-google-takeout-tasks
  "Converts a parsed Google Takeout Tasks.json object ({:items [{:title :items :recurrences}]})
   or flat vector of tasks into Lifestream entries. When `:selected-list-ids` is provided,
   only tasks from those lists are included."
  [parsed {:keys [today include-completed? include-stale-recurring? now selected-list-ids]}]
  (let [task-lists (extract-takeout-task-lists parsed)
        chosen-lists (if (some? selected-list-ids)
                       (let [id-set (set selected-list-ids)]
                         (filter #(contains? id-set (:id %)) task-lists))
                       task-lists)]
    (vec
     (mapcat (fn [lst]
               (convert-google-tasks (:items lst) {:today today
                                                   :list-name (:title lst)
                                                   :recurrences (:recurrences lst)
                                                   :include-completed? include-completed?
                                                   :include-stale-recurring? include-stale-recurring?
                                                   :now now}))
             chosen-lists))))

(defn find-matching-imported-entry
  "Finds an existing Lifestream entry matching an imported Google Task candidate by ID
   or by any constituent Google Task member ID."
  [existing-entries candidate]
  (let [id-set (conj (set (:source-gtask-ids candidate)) (:id candidate))]
    (some #(when (contains? id-set (:id %)) %) existing-entries)))

(defn- strip-import-meta [entry]
  (dissoc entry :source-gtask-ids :force-recurrence? :gtask-recovered-series? :gtask-stale-series?))

(defn merge-imported-tasks
  "Merges imported Google Tasks into existing entries, skipping duplicates and upgrading
   existing entries when recurrence or completed-dates are added or explicitly updated.
   Returns {:entries updated-entries :imported-count n :updated-count u :skipped-count m :recurring-count r}."
  [existing-entries imported-entries]
  (let [res
        (reduce
         (fn [{:keys [entries imported-count updated-count skipped-count recurring-count]} candidate]
           (if-let [prev (find-matching-imported-entry entries candidate)]
             (let [prev-rec (or (:recurrence prev) "")
                   cand-rec (dates/normalize-recurrence (:recurrence candidate))
                   new-rec (cond
                             (:force-recurrence? candidate) cand-rec
                             (str/blank? prev-rec) cand-rec
                             :else prev-rec)
                   merged-dates (if (str/blank? new-rec)
                                  #{}
                                  (into (or (:completed-dates prev) #{}) (:completed-dates candidate)))
                   updated? (or (not= merged-dates (or (:completed-dates prev) #{}))
                                (not= new-rec prev-rec))
                   became-recurring? (and (str/blank? prev-rec) (not (str/blank? new-rec)))]
               (if updated?
                 {:entries (update-entry-by-id
                            entries (:id prev)
                            #(assoc %
                                    :recurrence new-rec
                                    :completed (if (and (= (:type %) :task) (str/blank? new-rec))
                                                 (:completed %)
                                                 false)
                                    :completed-dates (if (= (:type %) :task) merged-dates #{})))
                  :imported-count imported-count
                  :updated-count (inc updated-count)
                  :skipped-count skipped-count
                  :recurring-count (if became-recurring? (inc recurring-count) recurring-count)}
                 {:entries entries
                  :imported-count imported-count
                  :updated-count updated-count
                  :skipped-count (inc skipped-count)
                  :recurring-count recurring-count}))
             (let [ord (next-order-for-day entries (:date candidate))
                   cand-rec (dates/normalize-recurrence (:recurrence candidate))
                   is-task? (= (:type candidate) :task)
                   clean (-> candidate
                             strip-import-meta
                             (assoc :order ord
                                    :recurrence cand-rec
                                    :completed (if (and is-task? (str/blank? cand-rec))
                                                 (boolean (:completed candidate))
                                                 false)
                                    :completed-dates (if (and is-task? (not (str/blank? cand-rec)))
                                                       (normalize-completed-dates (:completed-dates candidate))
                                                       #{})))]
               {:entries (conj entries clean)
                :imported-count (inc imported-count)
                :updated-count updated-count
                :skipped-count skipped-count
                :recurring-count (if (recurring-entry? clean) (inc recurring-count) recurring-count)})))
         {:entries (vec existing-entries) :imported-count 0 :updated-count 0 :skipped-count 0 :recurring-count 0}
         imported-entries)]
    (update res :entries sort-entries)))

;; --- Google Calendar Events Import ---

(defn- extract-gcal-start [ev]
  (let [start (:start ev)]
    (cond
      (and (string? (:date start)) (dates/valid-date? (:date start)))
      {:date (dates/normalize-date (:date start)) :time ""}

      (string? (:dateTime start))
      (dates/parse-iso-datetime-local (:dateTime start))

      :else nil)))

(defn- extract-gcal-recurrence [ev start-date]
  (let [rules (let [r (:recurrence ev)]
                (cond
                  (sequential? r) r
                  (string? r) [r]
                  :else []))
        raw-rec (some parse-rrule rules)
        until (some parse-rrule-until rules)
        ;; Normalize single-day BYDAY matching start-date to clean "weekly"
        rec (if (and raw-rec (dates/custom-days-recurrence? raw-rec))
              (let [days (dates/parse-recurrence-days raw-rec)]
                (if (and (= (count days) 1)
                         (= (first days) (dates/weekday-key start-date)))
                  "weekly"
                  raw-rec))
              (or raw-rec ""))]
    {:recurrence rec :until until}))

(defn- calendar-tag [calendar-name]
  (let [s (str/trim (or calendar-name ""))]
    (if (or (str/blank? s) (str/includes? s "@"))
      "calendar"
      (or (normalize-tag (str/lower-case s)) "calendar"))))

(defn google-calendar-event->entry
  "Converts a single Google Calendar API v3 event map into a Lifestream :event entry,
   preserving local start date/time and RRULE recurrence."
  [ev {:keys [today calendar-name range-min-date now]}]
  (when (and (not= "cancelled" (:status ev))
             (nil? (:recurringEventId ev)))
    (let [summary (str/trim (or (:summary ev) ""))
          loc (str/trim (or (:location ev) ""))
          text (if (and (not (str/blank? loc))
                        (not (str/starts-with? (str/lower-case loc) "http")))
                 (str summary " — " loc)
                 summary)
          {:keys [date time]} (extract-gcal-start ev)]
      (when (and (not (str/blank? text)) date)
        (let [{:keys [recurrence until]} (extract-gcal-recurrence ev date)
              rec? (not (str/blank? recurrence))
              ended-before-range? (and rec? until range-min-date
                                       (neg? (compare until range-min-date)))
              nonrec-before-range? (and (not rec?) range-min-date
                                        (neg? (compare date range-min-date)))]
          (when-not (or ended-before-range? nonrec-before-range?)
            (let [eff-date (if (and rec? range-min-date (neg? (compare date range-min-date)))
                             (dates/next-matching-recurrence-date date recurrence range-min-date)
                             date)
                  ts (or now (dates/now-iso))
                  tag (calendar-tag calendar-name)]
              (make-entry {:id (str "gcal-" (:id ev))
                           :type :event
                           :date (or eff-date today (dates/today-iso))
                           :time (or time "")
                           :text text
                           :recurrence recurrence
                           :tags [tag]
                           :created-at (or (:created ev) (:updated ev) ts)
                           :updated-at ts}))))))))

(defn convert-google-calendar-events
  "Converts a sequence of Google Calendar API v3 events into Lifestream :event entries."
  [events opts]
  (->> events
       (keep #(google-calendar-event->entry % opts))
       sort-entries))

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

;; --- Aspirational Project Ideas (Separate Sheet Tab, Dateless, Manually Ordered, Sized) ---

(defn make-idea
  [{:keys [id text size tags order completed iceboxed created-at updated-at]}]
  (let [now (or created-at (dates/now-iso))]
    {:id (if (and (string? id) (not (str/blank? id))) id (str "idea-" (new-id)))
     :text (if (string? text) text "")
     :size (normalize-idea-size size)
     :tags (normalize-tags tags)
     :order (parse-order order)
     :completed (boolean completed)
     :iceboxed (boolean iceboxed)
     :created-at now
     :updated-at (or updated-at now)}))

(defn idea-sort-key [idea]
  [(or (:order idea) 0.0)
   (or (:created-at idea) "")
   (or (:id idea) "")])

(defn sort-ideas [ideas]
  (vec (sort-by idea-sort-key ideas)))

(defn next-idea-order [ideas]
  (if (empty? ideas)
    0.0
    (inc (apply max (map #(or (:order %) 0.0) ideas)))))

(defn find-idea [ideas id]
  (some #(when (= (:id %) id) %) ideas))

(defn update-idea-by-id [ideas id f]
  (mapv (fn [item] (if (= (:id item) id) (f item) item)) ideas))

(defn remove-idea-by-id [ideas id]
  (vec (remove #(= (:id %) id) ideas)))

(defn- apply-ideas-order [ordered-ideas now]
  (vec
   (map-indexed
    (fn [idx item]
      (let [new-ord (double idx)]
        (if (== new-ord (or (:order item) 0.0))
          item
          (assoc item :order new-ord :updated-at now))))
    ordered-ideas)))

(defn reorder-idea-to-target
  "Moves `dragged-id` to `target-id`'s position in the manually ordered aspirational list."
  ([ideas dragged-id target-id] (reorder-idea-to-target ideas dragged-id target-id (dates/now-iso)))
  ([ideas dragged-id target-id now]
   (let [sorted (sort-ideas ideas)
         dragged (find-idea sorted dragged-id)
         target (find-idea sorted target-id)]
     (if (and dragged target (not= dragged-id target-id))
       (let [without-dragged (vec (remove #(= (:id %) dragged-id) sorted))
             target-idx (first (keep-indexed (fn [i item] (when (= (:id item) target-id) i)) sorted))
             clamped-idx (min (max 0 (or target-idx 0)) (count without-dragged))
             reordered (vec (concat (subvec without-dragged 0 clamped-idx)
                                    [dragged]
                                    (subvec without-dragged clamped-idx)))]
         (apply-ideas-order reordered now))
       sorted))))

(defn reorder-idea-direction
  "Moves aspirational idea `idea-id` :up or :down by one position among peers in the same section."
  ([ideas idea-id direction] (reorder-idea-direction ideas idea-id direction (dates/now-iso)))
  ([ideas idea-id direction now]
   (let [sorted (sort-ideas ideas)
         target-item (find-idea sorted idea-id)]
     (if-not target-item
       sorted
       (let [bucket (fn [item] [(boolean (:completed item)) (boolean (:iceboxed item))])
             target-bucket (bucket target-item)
             peers (vec (filter #(= (bucket %) target-bucket) sorted))
             idx (first (keep-indexed (fn [i item] (when (= (:id item) idea-id) i)) peers))
             swap-idx (case direction
                        :up (when (and idx (> idx 0)) (dec idx))
                        :down (when (and idx (< idx (dec (count peers)))) (inc idx))
                        nil)]
         (if (nil? swap-idx)
           sorted
           (reorder-idea-to-target sorted idea-id (:id (nth peers swap-idx)) now)))))))

(defn insert-idea-at-target
  "Inserts a new `idea` at `target-id`'s position (or appends at end if `target-id` is nil/not found)."
  ([ideas idea target-id] (insert-idea-at-target ideas idea target-id (dates/now-iso)))
  ([ideas idea target-id now]
   (let [sorted (sort-ideas ideas)
         target-idx (when target-id
                      (first (keep-indexed (fn [i item] (when (= (:id item) target-id) i)) sorted)))]
     (if (some? target-idx)
       (let [reordered (vec (concat (subvec sorted 0 target-idx)
                                    [idea]
                                    (subvec sorted target-idx)))]
         (apply-ideas-order reordered now))
       (sort-ideas (conj sorted (assoc idea :order (next-idea-order sorted))))))))

(defn entry->idea
  "Converts a main-stream entry into a dateless aspirational idea (preserving text and tags)."
  ([entry next-order] (entry->idea entry next-order (dates/now-iso)))
  ([entry next-order now]
   (make-idea {:text (:text entry)
               :size :medium
               :tags (:tags entry)
               :order next-order
               :created-at (or (:created-at entry) now)
               :updated-at now})))

(defn idea->entry
  "Converts an aspirational idea into a main-stream task scheduled on `target-date`."
  ([idea target-date next-order] (idea->entry idea target-date next-order (dates/now-iso)))
  ([idea target-date next-order now]
   (make-entry {:type :task
                :date target-date
                :order next-order
                :text (:text idea)
                :completed false
                :tags (:tags idea)
                :created-at (or (:created-at idea) now)
                :updated-at now})))

(defn visible-ideas [ideas {:keys [active-tags]}]
  (vec (filter #(matches-tag-filter? % active-tags) (sort-ideas ideas))))

(defn idea->row [idea]
  [(or (:text idea) "")
   (get idea-size-wire (normalize-idea-size (:size idea)) "medium")
   (format-tags (:tags idea))
   (format-order-cell (:order idea))
   (str (:id idea))
   (or (:created-at idea) "")
   (or (:updated-at idea) "")
   (if (:completed idea) "TRUE" "FALSE")
   (if (:iceboxed idea) "TRUE" "FALSE")])

(defn ideas->rows
  "Converts aspirational ideas into a 2D vector of strings with the canonical header row first."
  [ideas]
  (into [ideas-sheet-headers]
        (map idea->row (sort-ideas ideas))))

(defn ideas-header-row? [row]
  (when (sequential? row)
    (let [names (set (keep normalize-header-name row))]
      (and (contains? names "text")
           (or (contains? names "size") (contains? names "order"))))))

(defn row->idea
  ([row] (row->idea row 0 (build-header-index ideas-sheet-headers)))
  ([row row-idx] (row->idea row row-idx (build-header-index ideas-sheet-headers)))
  ([row row-idx header-idx]
   (when (sequential? row)
     (let [get-col (fn [col-name]
                     (if-let [i (get header-idx col-name)]
                       (if (< i (count row)) (str (or (nth row i) "")) "")
                       ""))
           id (str/trim (get-col "id"))
           text-str (get-col "text")
           size-str (str/trim (get-col "size"))
           tags-str (get-col "tags")
           order-str (str/trim (get-col "order"))
           created-str (str/trim (get-col "created_at"))
           updated-str (str/trim (get-col "updated_at"))
           completed-str (str/trim (get-col "completed"))
           iceboxed-str (str/trim (get-col "iceboxed"))]
       (when (not (and (str/blank? id) (str/blank? text-str) (str/blank? size-str)))
         (let [now (dates/now-iso)]
           {:id (if (str/blank? id) (str "idea-row-" row-idx "-" (new-id)) id)
            :text text-str
            :size (normalize-idea-size size-str)
            :tags (normalize-tags tags-str)
            :order (if (str/blank? order-str) (double row-idx) (parse-order order-str))
            :completed (parse-bool completed-str)
            :iceboxed (parse-bool iceboxed-str)
            :created-at (if (str/blank? created-str) now created-str)
            :updated-at (if (str/blank? updated-str) (if (str/blank? created-str) now created-str) updated-str)}))))))

(defn rows->ideas
  "Parses spreadsheet rows from the Aspirational tab into sorted idea maps."
  [rows]
  (if (empty? rows)
    []
    (let [first-row (first rows)
          has-header? (ideas-header-row? first-row)
          header-idx (if has-header?
                       (build-header-index first-row)
                       (build-header-index ideas-sheet-headers))
          data-rows (if has-header? (rest rows) rows)]
      (->> data-rows
           (map-indexed (fn [idx r] (row->idea r idx header-idx)))
           (filter some?)
           sort-ideas))))

(defn sample-demo-ideas
  "Sample aspirational project ideas spanning all four sizes (Small, Medium, Large, XL)."
  []
  (let [now (dates/now-iso)]
    (sort-ideas
     [(make-idea {:id "demo-idea-xl"
                  :text "Build a cedar-strip kayak from scratch in the garage"
                  :size :xl
                  :tags ["craft" "outdoors"]
                  :order 0
                  :created-at now})
      (make-idea {:id "demo-idea-large"
                  :text "Design and publish an interactive personal atlas of favorite hikes"
                  :size :large
                  :tags ["outdoors" "creative"]
                  :order 1
                  :created-at now})
      (make-idea {:id "demo-idea-med"
                  :text "Learn to roast espresso beans at home and dial in a house blend"
                  :size :medium
                  :tags ["cooking"]
                  :order 2
                  :created-at now})
      (make-idea {:id "demo-idea-small"
                  :text "Organize old film scans into a printed year-in-review zine"
                  :size :small
                  :tags ["creative"]
                  :order 3
                  :created-at now})])))

;; --- Multi-Device 3-Way Sync Merge (Entries & Aspirational Ideas) ---

(defn- entry-content-signature [e]
  [(:type e)
   (:date e)
   (or (:time e) "")
   (double (or (:order e) 0.0))
   (or (:text e) "")
   (boolean (:completed e))
   (vec (or (:tags e) []))
   (or (:recurrence e) "")
   (set (or (:completed-dates e) #{}))])

(defn- entry-same-content? [a b]
  (and (some? a)
       (some? b)
       (= (entry-content-signature a)
          (entry-content-signature b))))

(defn- merge-completed-dates-3way [base-dates local-dates remote-dates]
  (let [b (set (or base-dates #{}))
        l (set (or local-dates #{}))
        r (set (or remote-dates #{}))
        added-l (set/difference l b)
        added-r (set/difference r b)
        removed-l (set/difference b l)
        removed-r (set/difference b r)]
    (-> (set/union b added-l added-r)
        (set/difference (set/difference removed-l added-r))
        (set/difference (set/difference removed-r added-l)))))

(defn- newer-timestamp?
  "Returns true if ISO timestamp `a` is >= `b`."
  [a b]
  (>= (compare (or a "") (or b "")) 0))

(defn merge-entries
  "3-way merges `local` and `remote` entry lists relative to last-synced `base`.
   - Unchanged local items automatically pick up remote edits (e.g. tasks checked off on desktop).
   - Unchanged remote items keep local edits.
   - Creations on either side are preserved; deletions on either side are respected unless the other side modified the item.
   - Concurrent edits to the same entry resolve scalar fields by latest :updated-at while 3-way merging recurring :completed-dates."
  [base local remote]
  (let [base-by-id (into {} (map (juxt :id identity)) (or base []))
        local-by-id (into {} (map (juxt :id identity)) (or local []))
        remote-by-id (into {} (map (juxt :id identity)) (or remote []))
        all-ids (set/union (set (keys local-by-id)) (set (keys remote-by-id)))]
    (sort-entries
     (keep
      (fn [id]
        (let [b (get base-by-id id)
              l (get local-by-id id)
              r (get remote-by-id id)]
          (cond
            (and l r)
            (cond
              (entry-same-content? l r)
              (if (newer-timestamp? (:updated-at l) (:updated-at r)) l r)

              (and b (entry-same-content? l b))
              r

              (and b (entry-same-content? r b))
              l

              :else
              (let [winner (if (newer-timestamp? (:updated-at l) (:updated-at r)) l r)]
                (if (and (recurring-task? winner)
                         (recurring-task? l)
                         (recurring-task? r)
                         (some? b))
                  (assoc winner
                         :completed-dates
                         (merge-completed-dates-3way (:completed-dates b)
                                                     (:completed-dates l)
                                                     (:completed-dates r)))
                  winner)))

            (some? l)
            (if (and b (entry-same-content? l b))
              nil
              l)

            (some? r)
            (if (and b (entry-same-content? r b))
              nil
              r)

            :else nil)))
      all-ids))))

(defn- idea-content-signature [idea]
  [(or (:text idea) "")
   (normalize-idea-size (:size idea))
   (vec (or (:tags idea) []))
   (double (or (:order idea) 0.0))
   (boolean (:completed idea))
   (boolean (:iceboxed idea))])

(defn- idea-same-content? [a b]
  (and (some? a)
       (some? b)
       (= (idea-content-signature a)
          (idea-content-signature b))))

(defn merge-ideas
  "3-way merges `local` and `remote` aspirational idea lists relative to last-synced `base`."
  [base local remote]
  (let [base-by-id (into {} (map (juxt :id identity)) (or base []))
        local-by-id (into {} (map (juxt :id identity)) (or local []))
        remote-by-id (into {} (map (juxt :id identity)) (or remote []))
        all-ids (set/union (set (keys local-by-id)) (set (keys remote-by-id)))]
    (sort-ideas
     (keep
      (fn [id]
        (let [b (get base-by-id id)
              l (get local-by-id id)
              r (get remote-by-id id)]
          (cond
            (and l r)
            (cond
              (idea-same-content? l r)
              (if (newer-timestamp? (:updated-at l) (:updated-at r)) l r)

              (and b (idea-same-content? l b))
              r

              (and b (idea-same-content? r b))
              l

              :else
              (if (newer-timestamp? (:updated-at l) (:updated-at r)) l r))

            (some? l)
            (if (and b (idea-same-content? l b))
              nil
              l)

            (some? r)
            (if (and b (idea-same-content? r b))
              nil
              r)

            :else nil)))
      all-ids))))

;; --- Synced Settings Tab ("Settings": key | value | updated_at) ---

(defn settings-header-row? [row]
  (when (sequential? row)
    (let [names (set (keep normalize-header-name row))]
      (and (contains? names "key")
           (contains? names "value")))))

(defn rows->settings
  "Parses rows from the Settings Google Sheet tab into a map of
   {key-str {:value val-str :updated-at ts-str}}."
  [rows]
  (if (empty? rows)
    {}
    (let [first-row (first rows)
          has-header? (settings-header-row? first-row)
          header-idx (if has-header?
                       (build-header-index first-row)
                       (build-header-index settings-sheet-headers))
          data-rows (if has-header? (rest rows) rows)
          k-idx (get header-idx "key" 0)
          v-idx (get header-idx "value" 1)
          u-idx (get header-idx "updated_at" 2)]
      (reduce
       (fn [acc row]
         (if (sequential? row)
           (let [k (str/trim (str (or (when (< k-idx (count row)) (nth row k-idx)) "")))
                 v (str/trim (str (or (when (< v-idx (count row)) (nth row v-idx)) "")))
                 u (str/trim (str (or (when (< u-idx (count row)) (nth row u-idx)) "")))]
             (if (str/blank? k)
               acc
               (assoc acc k {:value v :updated-at u})))
           acc))
       {}
       data-rows))))

(defn settings->rows
  "Converts a settings map {key-str {:value val-str :updated-at ts-str}} into sorted
   spreadsheet rows with the canonical header row first."
  [settings-map]
  (into [settings-sheet-headers]
        (for [k (sort (keys settings-map))
              :let [{:keys [value updated-at]} (get settings-map k)]
              :when (not (str/blank? (str k)))]
          [(str k) (str (or value "")) (str (or updated-at ""))])))

(defn settings-map->ui-prefs
  "Extracts typed UI preferences from a parsed Settings sheet map (only keys present in the sheet)."
  [settings-map]
  (let [pos-entry (get settings-map "ideas_panel_position")
        col-entry (get settings-map "ideas_panel_collapsed")
        habits-col-entry (get settings-map "habits_panel_collapsed")
        theme-entry (get settings-map "theme")]
    (cond-> {}
      pos-entry
      (assoc :ideas-panel-position (normalize-ideas-panel-position (:value pos-entry)))
      col-entry
      (assoc :ideas-panel-collapsed? (parse-bool (:value col-entry)))
      habits-col-entry
      (assoc :habits-panel-collapsed? (parse-bool (:value habits-col-entry)))
      theme-entry
      (assoc :theme (normalize-theme (:value theme-entry))))))

(defn merge-settings
  "Per-key merge of Settings sheet maps {key {:value :updated-at}}."
  [local remote]
  (let [l-map (or local {})
        r-map (or remote {})
        all-keys (set/union (set (keys l-map)) (set (keys r-map)))]
    (reduce
     (fn [acc k]
       (let [l (get l-map k)
             r (get r-map k)]
         (assoc acc k
                (cond
                  (and l r)
                  (if (newer-timestamp? (:updated-at l) (:updated-at r)) l r)
                  l l
                  :else r))))
     {}
     all-keys)))

;; --- Habit Stack ("Habit Stacks" tab: trigger | actions | order | id | created_at | updated_at) ---

(defn parse-habit-actions
  "Parses habit stack steps from a vector/sequence or a spreadsheet cell string
   (splitting on newlines, '→', or '->'). Drops blank entries unless `keep-blanks?` is true."
  ([raw] (parse-habit-actions raw false))
  ([raw keep-blanks?]
   (let [parts (cond
                 (string? raw) (str/split raw #"\r?\n|\s*→\s*|\s*->\s*")
                 (sequential? raw) (map #(if (string? %) % (str (or % ""))) raw)
                 :else [])]
     (if keep-blanks?
       (vec parts)
       (->> parts
            (map str/trim)
            (remove str/blank?)
            vec)))))

(defn format-habit-actions [actions]
  (str/join " → " (parse-habit-actions actions false)))

(defn make-habit
  [{:keys [id timing trigger actions order created-at updated-at]}]
  (let [now (or created-at (dates/now-iso))
        parsed-actions (parse-habit-actions actions true)
        eff-actions (if (seq parsed-actions) parsed-actions [""])]
    {:id (if (and (string? id) (not (str/blank? id))) id (new-id))
     :timing (normalize-habit-timing timing)
     :trigger (if (string? trigger) trigger "")
     :actions eff-actions
     :order (parse-order order)
     :created-at now
     :updated-at (or updated-at now)}))

(defn habit-sort-key [h]
  [(or (:order h) 0.0)
   (or (:created-at h) "")
   (or (:id h) "")])

(defn sort-habits [habits]
  (vec (sort-by habit-sort-key habits)))

(defn find-habit [habits id]
  (some #(when (= (:id %) id) %) habits))

(defn next-habit-order [habits]
  (if (empty? habits)
    0.0
    (inc (apply max (map #(or (:order %) 0.0) habits)))))

(defn add-habit [habits habit-map]
  (let [ord (if (some? (:order habit-map))
              (parse-order (:order habit-map))
              (next-habit-order habits))
        item (make-habit (assoc habit-map :order ord))]
    (sort-habits (conj (vec habits) item))))

(defn update-habit-by-id [habits id f]
  (sort-habits
   (mapv (fn [h] (if (= (:id h) id) (f h) h)) habits)))

(defn delete-habit-by-id [habits id]
  (vec (remove #(= (:id %) id) habits)))

(defn- reindex-habits [ordered-habits now]
  (vec (map-indexed (fn [idx h]
                      (let [new-ord (double idx)]
                        (if (== new-ord (or (:order h) 0.0))
                          h
                          (assoc h :order new-ord :updated-at now))))
                    ordered-habits)))

(defn reorder-habit-direction [habits id direction now]
  (let [ordered (sort-habits habits)
        idx (first (keep-indexed (fn [i h] (when (= (:id h) id) i)) ordered))]
    (if (nil? idx)
      ordered
      (let [target-idx (case direction :up (dec idx) :down (inc idx) idx)]
        (if (or (< target-idx 0) (>= target-idx (count ordered)) (= target-idx idx))
          ordered
          (let [swapped (-> ordered
                            (assoc idx (nth ordered target-idx))
                            (assoc target-idx (nth ordered idx)))]
            (reindex-habits swapped now)))))))

(defn reorder-habit-to-target [habits dragged-id target-id now]
  (if (or (nil? dragged-id) (nil? target-id) (= dragged-id target-id))
    (sort-habits habits)
    (let [ordered (sort-habits habits)
          dragged (find-habit ordered dragged-id)
          without (vec (remove #(= (:id %) dragged-id) ordered))
          target-idx (first (keep-indexed (fn [i h] (when (= (:id h) target-id) i)) without))]
      (if (or (nil? dragged) (nil? target-idx))
        ordered
        (let [reordered (into (conj (subvec without 0 target-idx) dragged)
                              (subvec without target-idx))]
          (reindex-habits reordered now))))))

(defn habit->row [h]
  [(or (:trigger h) "")
   (format-habit-actions (:actions h))
   (format-order-cell (:order h))
   (str (:id h))
   (or (:created-at h) "")
   (or (:updated-at h) "")
   (normalize-habit-timing (:timing h))])

(defn habits->rows [habits]
  (into [habits-sheet-headers]
        (map habit->row (sort-habits habits))))

(defn habits-header-row? [row]
  (when (sequential? row)
    (let [names (set (keep normalize-header-name row))]
      (and (contains? names "trigger")
           (contains? names "actions")))))

(defn row->habit
  ([row] (row->habit row 0 (build-header-index habits-sheet-headers)))
  ([row row-idx] (row->habit row row-idx (build-header-index habits-sheet-headers)))
  ([row row-idx header-idx]
   (when (sequential? row)
     (let [get-col (fn [col-name]
                     (if-let [i (get header-idx col-name)]
                       (if (< i (count row)) (str (or (nth row i) "")) "")
                       ""))
           id (str/trim (get-col "id"))
           timing-str (str/trim (get-col "timing"))
           trigger-str (get-col "trigger")
           actions-str (get-col "actions")
           order-str (str/trim (get-col "order"))
           created-str (str/trim (get-col "created_at"))
           updated-str (str/trim (get-col "updated_at"))]
       (when (not (and (str/blank? id) (str/blank? trigger-str) (str/blank? actions-str)))
         (let [now (dates/now-iso)
               acts (parse-habit-actions actions-str false)]
           {:id (if (str/blank? id) (str "habit-row-" row-idx "-" (new-id)) id)
            :timing (normalize-habit-timing timing-str)
            :trigger trigger-str
            :actions (if (seq acts) acts [""])
            :order (if (str/blank? order-str) (double row-idx) (parse-order order-str))
            :created-at (if (str/blank? created-str) now created-str)
            :updated-at (if (str/blank? updated-str) (if (str/blank? created-str) now created-str) updated-str)}))))))

(defn rows->habits [rows]
  (if (empty? rows)
    []
    (let [first-row (first rows)
          has-header? (habits-header-row? first-row)
          header-idx (if has-header?
                       (build-header-index first-row)
                       (build-header-index habits-sheet-headers))
          data-rows (if has-header? (rest rows) rows)]
      (->> data-rows
           (map-indexed (fn [idx r] (row->habit r idx header-idx)))
           (filter some?)
           sort-habits))))

(defn- habit-content-signature [h]
  [(normalize-habit-timing (:timing h))
   (or (:trigger h) "")
   (parse-habit-actions (:actions h) false)
   (double (or (:order h) 0.0))])

(defn- habit-same-content? [a b]
  (and (some? a)
       (some? b)
       (= (habit-content-signature a)
          (habit-content-signature b))))

(defn merge-habits
  "3-way merges `local` and `remote` habit stack lists relative to last-synced `base`."
  [base local remote]
  (let [base-by-id (into {} (map (juxt :id identity)) (or base []))
        local-by-id (into {} (map (juxt :id identity)) (or local []))
        remote-by-id (into {} (map (juxt :id identity)) (or remote []))
        all-ids (set/union (set (keys local-by-id)) (set (keys remote-by-id)))]
    (sort-habits
     (keep
      (fn [id]
        (let [b (get base-by-id id)
              l (get local-by-id id)
              r (get remote-by-id id)]
          (cond
            (and l r)
            (cond
              (habit-same-content? l r)
              (if (newer-timestamp? (:updated-at l) (:updated-at r)) l r)

              (and b (habit-same-content? l b))
              r

              (and b (habit-same-content? r b))
              l

              :else
              (if (newer-timestamp? (:updated-at l) (:updated-at r)) l r))

            (some? l)
            (if (and b (habit-same-content? l b))
              nil
              l)

            (some? r)
            (if (and b (habit-same-content? r b))
              nil
              r)

            :else nil)))
      all-ids))))

(defn sample-demo-habits
  "Sample habit stacks demonstrating 'After/Before I <trigger>, I should <step>, <step>...'."
  []
  (let [now (dates/now-iso)]
    (sort-habits
     [(make-habit {:id "demo-habit-1"
                   :timing "after"
                   :trigger "pour my morning coffee"
                   :actions ["drink a glass of water" "review today's tasks"]
                   :order 0
                   :created-at now})
      (make-habit {:id "demo-habit-2"
                   :timing "before"
                   :trigger "close my laptop for the day"
                   :actions ["tidy my desk" "lay out workout clothes" "write one observation"]
                   :order 1
                   :created-at now})])))
