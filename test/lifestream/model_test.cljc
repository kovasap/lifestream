(ns lifestream.model-test
  (:require [clojure.test :refer [deftest is testing]]
            [lifestream.model :as model]))

(deftest sheet-serialization-roundtrip-test
  (let [entries [(model/make-entry {:id "e1" :type :event :date "2026-12-01" :time "14:30"
                                    :text "Dentist" :created-at "2026-12-01T10:00:00Z"})
                 (model/make-entry {:id "t1" :type :task :date "2026-12-01" :order 0
                                    :text "Buy milk" :completed true :created-at "2026-12-01T10:01:00Z"})
                 (model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 1
                                    :text "Sunny morning\nWalked in park" :created-at "2026-12-01T10:02:00Z"})]
        rows (model/entries->rows entries)
        parsed (model/rows->entries rows)]
    (is (= model/sheet-headers (first rows)))
    (is (= 4 (count rows)))
    (is (= (model/sort-entries entries) parsed)))

  (testing "handles Google Sheets truncated rows and case-insensitive values"
    (let [raw-rows [["id" "type" "date" "time" "order" "text" "completed"]
                    ["row-1" "TASK" "2026-12-01" "" "" "Call mom" "TRUE"]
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
        (is (= "2026-12-03" (:date moved)))))))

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
