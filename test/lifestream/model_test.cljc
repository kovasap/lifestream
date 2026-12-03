(ns lifestream.model-test
  (:require [clojure.test :refer [deftest is testing]]
            [lifestream.model :as model]))

(deftest sheet-serialization-roundtrip-test
  (let [entries [(model/make-entry {:id "e1" :type :event :date "2026-12-01" :time "14:30" :order 0
                                    :tags ["health" "personal"]
                                    :text "Dentist" :created-at "2026-12-01T10:00:00Z"})
                 (model/make-entry {:id "t1" :type :task :date "2026-12-01" :order 1
                                    :tags ["errands"]
                                    :text "Buy milk" :completed true :created-at "2026-12-01T10:01:00Z"})
                 (model/make-entry {:id "t2" :type :task :date "2026-12-01" :order 2
                                    :recurrence "daily" :completed-dates #{"2026-12-01"}
                                    :text "Take vitamins" :created-at "2026-12-01T10:01:30Z"})
                 (model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 3
                                    :text "Sunny morning\nWalked in park" :created-at "2026-12-01T10:02:00Z"})]
        rows (model/entries->rows entries)
        parsed (model/rows->entries rows)]
    (is (= ["date" "text" "completed"] (subvec (first rows) 0 3)))
    (is (= model/sheet-headers (first rows)))
    (is (= 5 (count rows)))
    (is (= (model/sort-entries entries) parsed)))

  (testing "handles legacy Google Sheet column ordering and truncated rows"
    (let [raw-rows [["id" "type" "date" "time" "order" "text" "completed"]
                    ["row-1" "TASK" "2026-12-01" "" "0" "Call mom" "TRUE"]
                    ["row-2" "observation" "2026-12-01" "" "2" "Saw a rainbow"]
                    ["" "" "" "" "" ""]]
          parsed (model/rows->entries raw-rows)]
      (is (= 2 (count parsed)))
      (is (= :task (:type (first parsed))))
      (is (true? (:completed (first parsed))))
      (is (= :observation (:type (second parsed))))
      (is (= 2.0 (:order (second parsed)))))))

(deftest observation-reordering-test
  (let [entries [(model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 0 :text "First"})
                 (model/make-entry {:id "o2" :type :observation :date "2026-12-01" :order 1 :text "Second"})
                 (model/make-entry {:id "o3" :type :observation :date "2026-12-01" :order 2 :text "Third"})
                 (model/make-entry {:id "other" :type :observation :date "2026-12-02" :order 0 :text "Next day"})]]
    (testing "move observation up"
      (let [res (model/reorder-observation entries "o2" :up "2026-12-01T12:00:00Z")
            ids (mapv :id (model/day-observations-sorted res "2026-12-01"))]
        (is (= ["o2" "o1" "o3"] ids))))

    (testing "move observation down"
      (let [res (model/reorder-observation entries "o1" :down "2026-12-01T12:00:00Z")
            ids (mapv :id (model/day-observations-sorted res "2026-12-01"))]
        (is (= ["o2" "o1" "o3"] ids))))

    (testing "boundary move is no-op"
      (is (= entries (model/reorder-observation entries "o1" :up "2026-12-01T12:00:00Z")))
      (is (= entries (model/reorder-observation entries "o3" :down "2026-12-01T12:00:00Z"))))

    (testing "drag-and-drop move to target index"
      (let [res (model/move-observation-to-target entries "o3" "o1" "2026-12-01T12:00:00Z")
            ids (mapv :id (model/day-observations-sorted res "2026-12-01"))]
        (is (= ["o3" "o1" "o2"] ids))))))

(deftest move-entry-across-dates-test
  (let [entries [(model/make-entry {:id "e1" :type :event :date "2026-12-01" :time "14:00" :text "Dentist"})
                 (model/make-entry {:id "t1" :type :task :date "2026-12-01" :order 0 :text "Pay bills" :completed false})
                 (model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 0 :text "Note A"})
                 (model/make-entry {:id "o2" :type :observation :date "2026-12-03" :order 0 :text "Note B"})]]
    (testing "moving event preserves time and updates date"
      (let [res (model/move-entry-to-date entries "e1" "2026-12-05" "2026-12-01T12:00:00Z")
            moved (model/find-entry res "e1")]
        (is (= "2026-12-05" (:date moved)))
        (is (= "14:00" (:time moved)))))

    (testing "moving observation to another day appends order after existing observations on target day"
      (let [res (model/move-entry-to-date entries "o1" "2026-12-03" "2026-12-01T12:00:00Z")
            obs (model/day-observations-sorted res "2026-12-03")]
        (is (= ["o2" "o1"] (mapv :id obs)))))

    (testing "dropping observation onto observation on another day places it at target position"
      (let [res (model/move-entry-to-target entries "o1" "o2" "2026-12-01T12:00:00Z")
            obs (model/day-observations-sorted res "2026-12-03")]
        (is (= ["o1" "o2"] (mapv :id obs)))))

    (testing "dropping task onto entry on another day moves task to that day"
      (let [res (model/move-entry-to-target entries "t1" "o2" "2026-12-01T12:00:00Z")
            moved (model/find-entry res "t1")]
        (is (= "2026-12-03" (:date moved)))))

    (testing "within-day drag-and-drop reorders any entries on the same day"
      (let [same-day [(model/make-entry {:id "e1" :type :event :date "2026-12-01" :time "09:00" :order 0 :text "Morning"})
                      (model/make-entry {:id "t1" :type :task :date "2026-12-01" :order 1 :text "Task 1"})
                      (model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 2 :text "Note 1"})]
            reordered (model/move-entry-to-target same-day "o1" "e1" "2026-12-01T12:00:00Z")]
        (is (= ["o1" "e1" "t1"] (mapv :id (model/day-entries-sorted reordered "2026-12-01"))))))))

(deftest recurring-tasks-tags-and-google-tasks-import-test
  (testing "recurring tasks appear on every matching day with per-day completion"
    (let [entries [(model/make-entry {:id "rec1" :type :task :date "2026-12-01" :recurrence "daily"
                                      :completed-dates #{"2026-12-01"} :text "Meditate"})]
          days (model/build-feed-days entries {:today "2026-12-02" :window-before 1 :window-after 1 :hide-completed? false})
          d1 (first days)
          d2 (second days)
          d3 (nth days 2)]
      (is (= 1 (count (:tasks d1))))
      (is (true? (:display-completed? (first (:tasks d1)))))
      (is (= 1 (count (:tasks d2))))
      (is (false? (:display-completed? (first (:tasks d2)))))
      (is (= 1 (count (:tasks d3)))))

    (let [entries [(model/make-entry {:id "rec1" :type :task :date "2026-12-01" :recurrence "daily"
                                      :completed-dates #{"2026-12-01"} :text "Meditate"})]
          days (model/build-feed-days entries {:today "2026-12-02" :window-before 1 :window-after 1 :hide-completed? true})]
      (is (= 0 (count (:tasks (first days)))))
      (is (= 1 (count (:tasks (second days)))))))

  (testing "recurring events expand like recurring tasks; observations cannot recur"
    (let [ev (model/make-entry {:id "rec-ev" :type :event :date "2026-12-01" :time "09:30"
                                :recurrence "days:mon,tue,thu" :text "Standup"})
          obs (model/make-entry {:id "obs-no-rec" :type :observation :date "2026-12-01"
                                 :recurrence "daily" :text "Note"})
          days (model/build-feed-days [ev obs] {:today "2026-12-02" :window-before 1 :window-after 2})]
      (is (= "" (:recurrence obs)))
      ;; 12-01=Tue (yes), 12-02=Wed (no), 12-03=Thu (yes), 12-04=Fri (no)
      (is (= [1 0 1 0] (mapv #(count (:events %)) days)))
      ;; Observation only appears on its own day
      (is (= [1 0 0 0] (mapv #(count (:observations %)) days)))))

  (testing "customizable tag colors and sequential color assignment with wraparound"
    (is (contains? (set model/tag-color-palette) (model/tag-color "work" {})))
    (is (= :rose (model/tag-color "work" {"work" :rose})))
    (is (not= :rose (model/next-tag-color "work" {"work" :rose})))

    (let [n (count model/tag-color-palette)
          tag-names (mapv #(str "tag-" %) (range (inc n)))
          assigned (reduce (fn [colors t]
                             (model/assign-tag-color-if-new [] colors t))
                           {}
                           tag-names)]
      ;; First N tags each get a distinct color in palette order
      (is (= model/tag-color-palette (mapv #(get assigned %) (subvec tag-names 0 n))))
      ;; (N+1)th tag wraps back to the first color in the palette
      (is (= (first model/tag-color-palette) (get assigned (last tag-names))))))

  (testing "MRU tag sorting and tag filtering"
    (let [entries [(model/make-entry {:id "a" :type :task :date "2026-12-01" :tags ["work" "urgent"]
                                      :text "Ship" :updated-at "2026-12-01T08:00:00Z"})
                   (model/make-entry {:id "b" :type :observation :date "2026-12-01" :tags ["health"]
                                      :text "Run" :updated-at "2026-12-01T10:00:00Z"})]
          mru {"work" "2026-12-02T12:00:00Z"}
          sorted (model/sorted-tags-by-mru entries mru)]
      (is (= ["work" "health" "urgent"] sorted))
      (is (= 1 (count (model/visible-entries entries {:active-tags #{"work"}}))))
      (is (= 1 (count (model/visible-entries entries {:active-tags #{"work" "urgent"}}))))
      (is (= 0 (count (model/visible-entries entries {:active-tags #{"work" "health"}}))))))

  (testing "Google Tasks import detects repeating schedules and deduplicates"
    (is (= "daily" (model/infer-recurrence-from-dates ["2026-12-01" "2026-12-02" "2026-12-03"])))
    (is (= "weekly" (model/infer-recurrence-from-dates ["2026-11-17" "2026-11-24" "2026-12-01"])))
    (is (= "weekdays" (model/infer-recurrence-from-dates ["2026-12-03" "2026-12-04" "2026-12-07" "2026-12-08"])))
    (is (= "days:mon,tue,thu" (model/infer-recurrence-from-dates ["2026-11-30" "2026-12-01" "2026-12-03" "2026-12-07"])))
    (is (= "monthly" (model/infer-recurrence-from-dates ["2026-01-31" "2026-02-28" "2026-03-31"])))
    (is (= "yearly" (model/infer-recurrence-from-dates ["2025-12-01" "2026-12-01"])))
    (is (= "" (model/infer-recurrence-from-dates ["2026-12-01" "2026-12-04" "2026-12-19"])))
    (is (= "days:mon,tue,thu" (model/parse-rrule "RRULE:FREQ=WEEKLY;BYDAY=MO,TU,TH")))

    (let [gtasks [{:id "v1" :title "Take vitamins" :due "2026-12-01T00:00:00.000Z" :status "completed"}
                  {:id "v2" :title "Take vitamins" :due "2026-12-02T00:00:00.000Z" :status "completed"}
                  {:id "v3" :title "Take vitamins" :due "2026-12-03T00:00:00.000Z" :status "needsAction"}
                  {:id "abc" :title "Buy tea" :notes "Green tea" :due "2026-12-03T00:00:00.000Z" :status "needsAction"}
                  {:id "def" :title "One-off done" :status "completed"}]
          converted (model/convert-google-tasks gtasks {:today "2026-12-02"
                                                        :list-name "Reminders"
                                                        :include-completed? false})
          res1 (model/merge-imported-tasks [] converted)
          res2 (model/merge-imported-tasks (:entries res1) converted)
          vitamins (model/find-entry (:entries res1) "gtask-rec-v1")]
      (is (= 2 (:imported-count res1)))
      (is (= 1 (:recurring-count res1)))
      (is (some? vitamins))
      (is (= "daily" (:recurrence vitamins)))
      (is (= "2026-12-03" (:date vitamins)))
      (is (= "2026-12-03" (:date (model/find-entry (:entries res1) "gtask-abc"))))
      (is (= ["reminders"] (:tags (model/find-entry (:entries res1) "gtask-abc"))))
      (is (nil? (model/find-entry (:entries res1) "gtask-def")))
      (is (= 0 (:imported-count res2)))
      (is (= 2 (:skipped-count res2))))))

(deftest hide-completed-and-feed-layout-test
  (let [entries [(model/make-entry {:id "old" :type :event :date "2025-05-10" :time "09:00" :text "Past trip"})
                 (model/make-entry {:id "t-done" :type :task :date "2026-12-01" :order 0 :text "Done" :completed true})
                 (model/make-entry {:id "t-open" :type :task :date "2026-12-01" :order 1 :text "Open" :completed false})
                 (model/make-entry {:id "fut" :type :event :date "2027-06-15" :time "18:00" :text "Future gala"})]]
    (testing "hide-completed? filters completed tasks unless actively editing"
      (is (= 4 (count (model/visible-entries entries {:hide-completed? false}))))
      (is (= 3 (count (model/visible-entries entries {:hide-completed? true}))))
      (is (= 4 (count (model/visible-entries entries {:hide-completed? true :editing-id "t-done"})))))

    (testing "build-feed-days includes window around today PLUS distant past/future entries across all time"
      (let [days (model/build-feed-days entries {:today "2026-12-01"
                                                 :window-before 2
                                                 :window-after 2
                                                 :hide-completed? true})
            dates (mapv :date days)
            today-day (first (filter :today? days))]
        (is (= ["2025-05-10"
                "2026-11-29" "2026-11-30" "2026-12-01" "2026-12-02" "2026-12-03"
                "2027-06-15"]
               dates))
        (is (= "May 2025" (:month-header (first days))))
        (is (pos? (:gap-days (second days))))
        (is (= "December 2026" (:month-header today-day)))
        (is (= ["t-open"] (mapv :id (:tasks today-day))))))))
