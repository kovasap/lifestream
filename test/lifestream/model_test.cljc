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

  (testing "Google Tasks import detects repeating schedules (even with gaps/jitter/completed dates) and deduplicates"
    (is (= "daily" (model/infer-recurrence-from-dates ["2026-12-01" "2026-12-02" "2026-12-03"])))
    ;; Daily with a skipped day
    (is (= "daily" (model/infer-recurrence-from-dates ["2026-12-01" "2026-12-02" "2026-12-04" "2026-12-05" "2026-12-06"])))
    (is (= "weekly" (model/infer-recurrence-from-dates ["2026-11-17" "2026-11-24" "2026-12-01"])))
    ;; Weekly with a skipped week or 1-day reschedule jitter
    (is (= "weekly" (model/infer-recurrence-from-dates ["2026-11-03" "2026-11-10" "2026-11-24" "2026-12-01"])))
    (is (= "weekly" (model/infer-recurrence-from-dates ["2026-11-03" "2026-11-10" "2026-11-18" "2026-11-24" "2026-12-01"])))
    (is (= "weekdays" (model/infer-recurrence-from-dates ["2026-12-03" "2026-12-04" "2026-12-07" "2026-12-08"])))
    (is (= "days:mon,tue,thu" (model/infer-recurrence-from-dates ["2026-11-30" "2026-12-01" "2026-12-03" "2026-12-07"])))
    ;; Custom weekdays with a skipped holiday
    (is (= "days:mon,wed,fri" (model/infer-recurrence-from-dates ["2026-11-16" "2026-11-18" "2026-11-20" "2026-11-23" "2026-11-27" "2026-11-30" "2026-12-02"])))
    (is (= "monthly" (model/infer-recurrence-from-dates ["2026-01-31" "2026-02-28" "2026-03-31"])))
    (is (= "monthly" (model/infer-recurrence-from-dates ["2026-01-15" "2026-02-15" "2026-04-15" "2026-05-15"])))
    ;; Nth-weekday monthly (e.g. 1st Monday: diffs 28, 28, 35)
    (is (= "monthly" (model/infer-recurrence-from-dates ["2026-01-05" "2026-02-02" "2026-03-02" "2026-04-06"])))
    (is (= "yearly" (model/infer-recurrence-from-dates ["2025-12-01" "2026-12-01"])))
    (is (= "" (model/infer-recurrence-from-dates ["2026-12-01" "2026-12-04" "2026-12-19"])))
    (is (= "days:mon,tue,thu" (model/parse-rrule "RRULE:FREQ=WEEKLY;BYDAY=MO,TU,TH")))
    (is (= "every:2w:sun" (model/parse-rrule "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=SU")))
    (is (= "every:3m:1thu" (model/parse-rrule "RRULE:FREQ=MONTHLY;INTERVAL=3;BYDAY=1TH")))
    (is (= "every:2m:28" (model/parse-rrule "RRULE:FREQ=MONTHLY;INTERVAL=2;BYMONTHDAY=28")))
    (is (= "every:3d" (model/parse-rrule "RRULE:FREQ=DAILY;INTERVAL=3")))

    ;; Completed instances missing :due fall back to :completed date; exact same title+notes collapses to 1 task
    (let [gtasks [{:id "v1" :title "Take vitamins" :completed "2026-12-01T15:00:00.000Z" :status "completed"}
                  {:id "v2" :title "Take vitamins" :due "2026-12-02T00:00:00.000Z" :status "completed"}
                  {:id "v3" :title "Take vitamins" :due "2026-12-03T00:00:00.000Z" :status "needsAction"}
                  ;; Repeated irregular copies with exact same title + description MUST collapse into 1 single task!
                  {:id "dup1" :title "Buy tea" :notes "Green tea" :due "2026-11-01T00:00:00.000Z" :status "completed"}
                  {:id "dup2" :title "Buy tea" :notes "Green tea" :due "2026-11-12T00:00:00.000Z" :status "needsAction"}
                  {:id "abc" :title "Buy tea" :notes "Green tea" :due "2026-12-03T00:00:00.000Z" :status "needsAction"}
                  {:id "def" :title "One-off done" :status "completed"}]
          converted (model/convert-google-tasks gtasks {:today "2026-12-02"
                                                        :list-name "Reminders"
                                                        :include-completed? false})
          res1 (model/merge-imported-tasks [] converted)
          res2 (model/merge-imported-tasks (:entries res1) converted)
          vitamins (model/find-entry (:entries res1) "gtask-rec-v1")
          tea (first (filter #(= "Buy tea\nGreen tea" (:text %)) (:entries res1)))
          ;; Previously imported single non-repeating instance upgrades in place without duplication
          existing-single [(model/make-entry {:id "gtask-v3" :type :task :date "2026-12-03" :text "Take vitamins" :recurrence ""})]
          upgraded (model/merge-imported-tasks existing-single converted)
          upgraded-vitamins (model/find-entry (:entries upgraded) "gtask-v3")]
      (is (= 2 (:imported-count res1)))
      (is (= 1 (:recurring-count res1)))
      (is (some? vitamins))
      (is (= "daily" (:recurrence vitamins)))
      (is (= "2026-12-03" (:date vitamins)))
      (is (some? tea))
      (is (= ["reminders"] (:tags tea)))
      (is (nil? (model/find-entry (:entries res1) "gtask-def")))
      (is (= 0 (:imported-count res2)))
      (is (= 2 (:skipped-count res2)))
      ;; Upgraded in place!
      (is (= 1 (:updated-count upgraded)))
      (is (= 1 (:imported-count upgraded)))
      (is (= 1 (:recurring-count upgraded)))
      (is (= "daily" (:recurrence upgraded-vitamins)))
      (is (nil? (model/find-entry (:entries upgraded) "gtask-rec-v1"))))

    ;; Recent completed-only recurring series recovers; old/stopped series is skipped unless opted in
    (let [recent-vlog [{:id "vl1" :title "Vlog" :due "2026-11-11T00:00:00.000Z" :status "completed"}
                       {:id "vl2" :title "Vlog" :due "2026-11-18T00:00:00.000Z" :status "completed"}
                       {:id "vl3" :title "Vlog" :due "2026-11-25T00:00:00.000Z" :status "completed"}]
          stale-vlog [{:id "ov1" :title "Old Vlog" :due "2026-09-02T00:00:00.000Z" :status "completed"}
                      {:id "ov2" :title "Old Vlog" :due "2026-09-09T00:00:00.000Z" :status "completed"}
                      {:id "ov3" :title "Old Vlog" :due "2026-09-16T00:00:00.000Z" :status "completed"}]
          default-res (model/convert-google-tasks (concat recent-vlog stale-vlog)
                                                  {:today "2026-12-08"
                                                   :list-name "Reminders"
                                                   :include-completed? false
                                                   :include-stale-recurring? false})
          with-stale-res (model/convert-google-tasks (concat recent-vlog stale-vlog)
                                                     {:today "2026-12-08"
                                                      :list-name "Reminders"
                                                      :include-completed? false
                                                      :include-stale-recurring? true})
          vlog (first default-res)
          takeout {:kind "tasks#taskLists"
                   :items [{:kind "tasks#tasks" :title "Reminders" :items recent-vlog}
                           {:kind "tasks#tasks" :title "My Tasks" :items [{:id "mt1" :title "Call mom" :due "2026-12-09T00:00:00.000Z" :status "needsAction"}]}]}
          from-takeout (model/convert-google-takeout-tasks takeout {:today "2026-12-08" :include-completed? false})]
      (is (= 1 (count default-res)))
      (is (= "Vlog" (:text vlog)))
      (is (= "weekly" (:recurrence vlog)))
      ;; Today is Tue 2026-12-08 -> advanced to next Wednesday 2026-12-09!
      (is (= "2026-12-09" (:date vlog)))
      (is (true? (:gtask-recovered-series? vlog)))
      ;; Stale/stopped series only included when opted in
      (is (= 2 (count with-stale-res)))
      (is (= #{"Vlog" "Old Vlog"} (set (map :text with-stale-res))))
      (is (= 2 (count from-takeout)))
      (is (= #{"reminders" "my tasks"} (set (mapcat :tags from-takeout)))))

    ;; Real Google Takeout Tasks.json schema: scheduled_time, recurrences[], task_recurrence_id, PAST_HIDDEN, stopped, end_condition
    (let [takeout-real
          {:kind "tasks#taskLists"
           :items
           [{:kind "tasks#tasks"
             :id "list-rem"
             :title "Reminders"
             :recurrences
             [{:id "rec-mail"
               :title "Check mail"
               :schedule {:first_instance_date "2025-05-03T00:00:00Z"
                          :interval {:interval_multiplier 1
                                     :weekly {:day_of_week ["SATURDAY"]}}}}
              {:id "rec-game"
               :title "Work on game"
               :schedule {:first_instance_date "2026-08-29T00:00:00Z"
                          :interval {:interval_multiplier 1
                                     :weekly {:day_of_week ["TUESDAY" "THURSDAY" "SATURDAY"]}}}}
              {:id "rec-recycle"
               :title "Recycle"
               :schedule {:first_instance_date "2021-09-19T00:00:00Z"
                          :interval {:interval_multiplier 2
                                     :weekly {:day_of_week ["SUNDAY"]}}}}
              {:id "rec-backups"
               :title "Backups!"
               :schedule {:first_instance_date "2023-08-05T00:00:00Z"
                          :interval {:interval_multiplier 2
                                     :monthly {:monthly_day_of_week {:week_number 1 :day_of_week "SATURDAY"}}}}}
              {:id "rec-stopped"
               :title "Old doctor appt"
               :stopped true
               :schedule {:first_instance_date "2022-03-11T00:00:00Z"
                          :interval {:interval_multiplier 1 :yearly {}}}}
              {:id "rec-ended"
               :title "Ended task"
               :schedule {:first_instance_date "2023-08-06T00:00:00Z"
                          :end_condition {:date_boundary "2026-10-31T00:00:00Z"}
                          :interval {:interval_multiplier 1 :weekly {:day_of_week ["SUNDAY"]}}}}]
             :items
             [{:id "cm-old-hidden" :title "Check mail" :status "needsAction" :visibility "PAST_HIDDEN"
               :task_recurrence_id "rec-mail" :scheduled_time [{:current true :start "2022-07-25T05:00:00Z"}]}
              {:id "cm-recent" :title "Check mail" :status "completed"
               :task_recurrence_id "rec-mail" :scheduled_time [{:current true :start "2026-12-05T08:00:00Z"}]}
              {:id "gm-1" :title "Work on game" :status "completed"
               :task_recurrence_id "rec-game" :scheduled_time [{:current true :start "2026-12-08T08:00:00Z"}]}
              {:id "rc-1" :title "Recycle" :status "completed"
               :task_recurrence_id "rec-recycle" :scheduled_time [{:current true :start "2026-12-06T08:00:00Z"}]}
              {:id "bk-1" :title "Backups!" :status "completed"
               :task_recurrence_id "rec-backups" :scheduled_time [{:current true :start "2026-12-05T08:00:00Z"}]}
              {:id "doc-1" :title "Old doctor appt" :status "needsAction"
               :task_recurrence_id "rec-stopped" :scheduled_time [{:current true :start "2027-01-01T08:00:00Z"}]}
              {:id "end-1" :title "Ended task" :status "completed"
               :task_recurrence_id "rec-ended" :scheduled_time [{:current true :start "2026-10-18T08:00:00Z"}]}
              {:id "nonrec-1" :title "Create Netrunner decklist" :status "needsAction"
               :scheduled_time [{:current true :start "2026-12-10T08:00:00Z"}]}
              {:id "nonrec-hidden" :title "Ancient hidden task" :status "needsAction" :visibility "PAST_HIDDEN"
               :scheduled_time [{:current true :start "2022-04-01T08:00:00Z"}]}]}]}
          res (model/convert-google-takeout-tasks takeout-real {:today "2026-12-08"
                                                                :include-completed? false
                                                                :include-stale-recurring? false})
          by-text (into {} (map (juxt :text identity) res))]
      (is (= #{"Check mail" "Work on game" "Recycle" "Backups!" "Create Netrunner decklist"} (set (keys by-text))))
      ;; Check mail -> Saturday 2026-12-12, weekly!
      (is (= "2026-12-12" (:date (get by-text "Check mail"))))
      (is (= "weekly" (:recurrence (get by-text "Check mail"))))
      ;; Recycle -> every 2 weeks on Sun, next is Sun 2026-12-20 (NOT Dec 13!)
      (is (= "2026-12-20" (:date (get by-text "Recycle"))))
      (is (= "every:2w:sun" (:recurrence (get by-text "Recycle"))))
      ;; Backups! -> every 2 months on 1st Sat, next is Sat 2027-02-06!
      (is (= "2027-02-06" (:date (get by-text "Backups!"))))
      (is (= "every:2m:1sat" (:recurrence (get by-text "Backups!"))))
      ;; Work on game -> Tue 2026-12-08 (completed today), repeating Tue/Thu/Sat!
      (is (= "2026-12-08" (:date (get by-text "Work on game"))))
      (is (= "days:tue,thu,sat" (:recurrence (get by-text "Work on game"))))
      ;; Non-recurring task preserves scheduled_time date (Dec 10, NOT today Dec 8!)
      (is (= "2026-12-10" (:date (get by-text "Create Netrunner decklist"))))
      (is (= "" (:recurrence (get by-text "Create Netrunner decklist"))))))

  (testing "Google Calendar import converts timed, all-day, and RRULE recurring events"
    (let [cal-events [{:id "ev-timed"
                       :summary "Team Sync"
                       :location "Room 4B"
                       :start {:dateTime "2025-01-06T09:30:00-08:00"}
                       :recurrence ["RRULE:FREQ=WEEKLY;BYDAY=MO,WE,FR"]}
                      {:id "ev-allday"
                       :summary "Company Holiday"
                       :start {:date "2026-12-25"}}
                      {:id "ev-ended"
                       :summary "Old Class"
                       :start {:dateTime "2025-01-07T14:00:00-08:00"}
                       :recurrence ["RRULE:FREQ=WEEKLY;UNTIL=20250601T000000Z"]}
                      {:id "ev-cancelled"
                       :status "cancelled"
                       :summary "Canceled"
                       :start {:date "2026-12-10"}}
                      {:id "ev-override"
                       :recurringEventId "ev-timed"
                       :summary "Team Sync"
                       :start {:dateTime "2026-12-09T10:00:00-08:00"}}]
          converted (model/convert-google-calendar-events cal-events {:today "2026-12-08"
                                                                      :calendar-name "Work"
                                                                      :range-min-date "2026-12-08"})
          merged (model/merge-imported-tasks [] converted)
          sync-ev (model/find-entry (:entries merged) "gcal-ev-timed")
          holiday-ev (model/find-entry (:entries merged) "gcal-ev-allday")]
      (is (= 2 (:imported-count merged)))
      (is (= 1 (:recurring-count merged)))
      (is (= :event (:type sync-ev)))
      (is (= "Team Sync — Room 4B" (:text sync-ev)))
      (is (= "09:30" (:time sync-ev)))
      (is (= "days:mon,wed,fri" (:recurrence sync-ev)))
      ;; Advanced from 2025-01-06 to first matching Mon/Wed/Fri >= 2026-12-08 (Tue -> Wed 2026-12-09)
      (is (= "2026-12-09" (:date sync-ev)))
      (is (= ["work"] (:tags sync-ev)))
      (is (= "" (:time holiday-ev)))
      (is (= "2026-12-25" (:date holiday-ev)))
      (is (nil? (model/find-entry (:entries merged) "gcal-ev-ended")))
      (is (nil? (model/find-entry (:entries merged) "gcal-ev-cancelled")))
      (is (nil? (model/find-entry (:entries merged) "gcal-ev-override"))))))

(deftest hide-completed-and-feed-layout-test
  (let [entries [(model/make-entry {:id "old" :type :event :date "2025-05-10" :time "09:00" :text "Past trip"})
                 (model/make-entry {:id "t-done" :type :task :date "2026-12-01" :order 0 :text "Done" :completed true})
                 (model/make-entry {:id "t-open" :type :task :date "2026-12-01" :order 1 :text "Open" :completed false})
                 (model/make-entry {:id "fut" :type :event :date "2027-06-15" :time "18:00" :text "Future gala"})]]
    (testing "hide-completed? filters completed tasks unless actively editing"
      (is (= 4 (count (model/visible-entries entries {:hide-completed? false}))))
      (is (= 3 (count (model/visible-entries entries {:hide-completed? true}))))
      (is (= 4 (count (model/visible-entries entries {:hide-completed? true :editing-id "t-done"})))))

    (testing "build-feed-days bounds rendered days to the window around today and reports earlier/later edge counts"
      (let [opts {:today "2026-12-01"
                  :window-before 2
                  :window-after 2
                  :hide-completed? true}
            days (model/build-feed-days entries opts)
            edge (model/feed-edge-counts entries opts)
            dates (mapv :date days)
            today-day (first (filter :today? days))]
        (is (= ["2026-11-29" "2026-11-30" "2026-12-01" "2026-12-02" "2026-12-03"]
               dates))
        (is (= {:earlier-count 1 :later-count 1} edge))
        (is (= "November 2026" (:month-header (first days))))
        (is (= "December 2026" (:month-header today-day)))
        (is (= ["t-open"] (mapv :id (:tasks today-day)))))))

  (testing "overdue-tasks collects all past uncompleted one-off tasks plus recent recurring occurrences without exploding"
    (let [entries [(model/make-entry {:id "p-ancient" :type :task :date "2025-05-10" :text "Ancient open task" :completed false})
                   (model/make-entry {:id "p-open" :type :task :date "2026-11-29" :text "Past open task" :completed false})
                   (model/make-entry {:id "p-done" :type :task :date "2026-11-30" :text "Past done task" :completed true})
                   (model/make-entry {:id "p-rec" :type :task :date "2025-01-01" :recurrence "daily"
                                      :completed-dates #{} :text "Daily vitamins"})
                   (model/make-entry {:id "t-open" :type :task :date "2026-12-01" :text "Today task" :completed false})
                   (model/make-entry {:id "p-ev" :type :event :date "2026-11-29" :text "Past event"})]
          days (model/build-feed-days entries {:today "2026-12-01"
                                               :window-before 2
                                               :window-after 1
                                               :hide-completed? false})
          overdue (model/overdue-tasks entries {:today "2026-12-01" :animating-completed #{}})
          nov29-day (first (filter #(= "2026-11-29" (:date %)) days))
          rec-overdue (filter #(= "p-rec" (:id %)) overdue)]
      ;; Still appears on its original past day inside the window
      (is (= #{"p-open" "p-rec"} (set (map :id (:tasks nov29-day)))))
      ;; Non-recurring overdue tasks include BOTH recent and ancient uncompleted tasks
      (is (= ["p-ancient" "p-open"] (mapv :id (remove #(= "p-rec" (:id %)) overdue))))
      ;; Recurring overdue occurrences are capped to 14 days (not 700 days back to 2025!)
      (is (= 14 (count rec-overdue)))
      (is (every? #(clojure.string/starts-with? (:occurrence-key %) "overdue::") overdue)))))

(deftest aspirational-ideas-model-and-sheet-roundtrip-test
  (testing "size normalization and Google Sheet row roundtrip for Aspirational tab"
    (is (= :small (model/normalize-idea-size "S")))
    (is (= :medium (model/normalize-idea-size "medium")))
    (is (= :large (model/normalize-idea-size "Large")))
    (is (= :xl (model/normalize-idea-size "XL")))
    (is (= :medium (model/normalize-idea-size "unknown")))

    (let [ideas [(model/make-idea {:id "i1" :text "Build kayak" :size :xl :tags ["craft"] :order 0 :completed true :iceboxed false :created-at "2026-12-01T10:00:00Z"})
                 (model/make-idea {:id "i2" :text "Roast coffee" :size :small :tags ["cooking"] :order 1 :completed false :iceboxed true :created-at "2026-12-01T10:01:00Z"})]
          rows (model/ideas->rows ideas)
          parsed (model/rows->ideas rows)
          legacy-rows [["text" "size" "tags" "order" "id" "created_at" "updated_at"]
                       ["Legacy idea" "medium" "" "0" "i-leg" "2026-12-01T10:00:00Z" "2026-12-01T10:00:00Z"]]
          parsed-legacy (model/rows->ideas legacy-rows)]
      (is (= model/ideas-sheet-headers (first rows)))
      (is (= "XL" (second (second rows))))
      (is (= (model/sort-ideas ideas) parsed))
      (is (true? (:completed (first parsed))))
      (is (false? (:iceboxed (first parsed))))
      (is (false? (:completed (second parsed))))
      (is (true? (:iceboxed (second parsed))))
      (is (false? (:completed (first parsed-legacy))))
      (is (false? (:iceboxed (first parsed-legacy))))))

  (testing "manual reordering and entry <-> idea conversion"
    (let [ideas [(model/make-idea {:id "i1" :text "First" :size :small :order 0})
                 (model/make-idea {:id "i2" :text "Second" :size :medium :order 1})
                 (model/make-idea {:id "i3" :text "Third" :size :large :order 2})]
          moved-up (model/reorder-idea-direction ideas "i3" :up "2026-12-01T12:00:00Z")
          dragged (model/reorder-idea-to-target ideas "i3" "i1" "2026-12-01T12:00:00Z")
          entry (model/make-entry {:id "e1" :type :task :date "2026-12-10" :time "" :tags ["craft"] :text "Build kayak"})
          as-idea (model/entry->idea entry 0.0 "2026-12-10T12:00:00Z")
          back-entry (model/idea->entry as-idea "2026-12-14" 0.0 "2026-12-14T12:00:00Z")]
      (is (= ["i1" "i3" "i2"] (mapv :id moved-up)))
      (is (= ["i3" "i1" "i2"] (mapv :id dragged)))
      (is (= "Build kayak" (:text as-idea)))
      (is (= ["craft"] (:tags as-idea)))
      (is (= :medium (:size as-idea)))
      (is (nil? (:date as-idea)))
      (is (= :task (:type back-entry)))
      (is (= "2026-12-14" (:date back-entry)))
      (is (= "Build kayak" (:text back-entry)))
      (is (= ["craft"] (:tags back-entry))))))

(deftest multi-device-3way-sync-merge-test
  (testing "preserves desktop task completions when Android pushes a different local edit"
    (let [t1 (model/make-entry {:id "t1" :type :task :date "2026-12-15" :text "Buy milk" :completed false :updated-at "2026-12-15T08:00:00Z"})
          t2 (model/make-entry {:id "t2" :type :task :date "2026-12-15" :text "Send email" :completed false :updated-at "2026-12-15T08:00:00Z"})
          t3 (model/make-entry {:id "t3" :type :task :date "2026-12-15" :text "Walk dog" :completed false :updated-at "2026-12-15T08:00:00Z"})
          base [t1 t2 t3]
          ;; Desktop checked off t1 and t2
          remote [(assoc t1 :completed true :updated-at "2026-12-15T09:00:00Z")
                  (assoc t2 :completed true :updated-at "2026-12-15T09:01:00Z")
                  t3]
          ;; Android had stale t1/t2 (unchecked) and checked off t3
          local [t1
                 t2
                 (assoc t3 :completed true :updated-at "2026-12-15T09:05:00Z")]
          merged (model/merge-entries base local remote)
          by-id (into {} (map (juxt :id identity)) merged)]
      (is (true? (:completed (get by-id "t1"))))
      (is (true? (:completed (get by-id "t2"))))
      (is (true? (:completed (get by-id "t3"))))))

  (testing "3-way merges recurring task completed-dates and respects creations & deletions"
    (let [rec (model/make-entry {:id "rec1" :type :task :date "2026-12-01" :recurrence "daily"
                                 :text "Meditate" :completed-dates #{"2026-12-10"}
                                 :updated-at "2026-12-10T08:00:00Z"})
          del-remote (model/make-entry {:id "dr" :type :task :date "2026-12-15" :text "Deleted on desktop"
                                        :updated-at "2026-12-15T08:00:00Z"})
          del-local (model/make-entry {:id "dl" :type :task :date "2026-12-15" :text "Deleted on phone"
                                       :updated-at "2026-12-15T08:00:00Z"})
          base [rec del-remote del-local]
          remote [(assoc rec :completed-dates #{"2026-12-10" "2026-12-14"} :updated-at "2026-12-14T10:00:00Z")
                  del-local
                  (model/make-entry {:id "new-r" :type :task :date "2026-12-15" :text "Added on desktop"})]
          local [(assoc rec :completed-dates #{"2026-12-10" "2026-12-15"} :updated-at "2026-12-15T10:00:00Z")
                 del-remote
                 (model/make-entry {:id "new-l" :type :task :date "2026-12-15" :text "Added on phone"})]
          merged (model/merge-entries base local remote)
          by-id (into {} (map (juxt :id identity)) merged)]
      (is (= #{"2026-12-10" "2026-12-14" "2026-12-15"} (:completed-dates (get by-id "rec1"))))
      (is (nil? (get by-id "dr")))
      (is (nil? (get by-id "dl")))
      (is (some? (get by-id "new-r")))
      (is (some? (get by-id "new-l")))))

  (testing "3-way merges aspirational ideas across devices"
    (let [i1 (model/make-idea {:id "i1" :text "Kayak" :size :large :order 0 :updated-at "2026-12-15T08:00:00Z"})
          i2 (model/make-idea {:id "i2" :text "Coffee" :size :small :order 1 :updated-at "2026-12-15T08:00:00Z"})
          base [i1 i2]
          remote [(assoc i1 :size :xl :updated-at "2026-12-15T09:00:00Z") i2]
          local [i1 (assoc i2 :text "Roast espresso" :updated-at "2026-12-15T09:05:00Z")]
          merged (model/merge-ideas base local remote)
          by-id (into {} (map (juxt :id identity)) merged)]
      (is (= :xl (:size (get by-id "i1"))))
      (is (= "Roast espresso" (:text (get by-id "i2")))))))

(deftest settings-sheet-roundtrip-and-merge-test
  (testing "settings rows serialize, parse, extract typed UI prefs, and merge by updated-at"
    (let [settings {"ideas_panel_position" {:value "left" :updated-at "2026-12-15T10:00:00Z"}
                    "ideas_panel_collapsed" {:value "true" :updated-at "2026-12-15T10:05:00Z"}
                    "custom_flag" {:value "42" :updated-at "2026-12-15T09:00:00Z"}}
          rows (model/settings->rows settings)
          parsed (model/rows->settings rows)
          prefs (model/settings-map->ui-prefs parsed)
          merged (model/merge-settings
                  {"ideas_panel_position" {:value "left" :updated-at "2026-12-15T12:00:00Z"}}
                  {"ideas_panel_position" {:value "right" :updated-at "2026-12-15T10:00:00Z"}
                   "ideas_panel_collapsed" {:value "true" :updated-at "2026-12-15T11:00:00Z"}})]
      (is (= model/settings-sheet-headers (first rows)))
      (is (= settings parsed))
      (is (= {:ideas-panel-position :left :ideas-panel-collapsed? true} prefs))
      (is (= "left" (get-in merged ["ideas_panel_position" :value])))
      (is (= "true" (get-in merged ["ideas_panel_collapsed" :value]))))))

(deftest hovering-recurring-task-with-hide-completed-does-not-reveal-past-completed-occurrences-test
  (testing "hovering today's occurrence of a recurring task does not unhide completed past occurrences"
    (let [rec (model/make-entry {:id "rec-daily"
                                 :type :task
                                 :date "2026-12-01"
                                 :recurrence "daily"
                                 :completed-dates #{"2026-12-12" "2026-12-13" "2026-12-14"}
                                 :text "Stretch"})
          base-opts {:today "2026-12-15"
                     :window-before 3
                     :window-after 1
                     :hide-completed? true}
          days-before (model/build-feed-days [rec] base-opts)
          days-hovered (model/build-feed-days [rec] (assoc base-opts
                                                           :editing-id "rec-daily"
                                                           :editing-occ-key "rec-daily@2026-12-15"))
          days-overdue-hovered (model/build-feed-days [rec] (assoc base-opts
                                                                   :editing-id "rec-daily"
                                                                   :editing-occ-key "overdue::rec-daily@2026-12-11"))
          counts-by-date (fn [ds] (into {} (map (juxt :date #(count (:tasks %)))) ds))]
      ;; Before hover: past completed days (12, 13, 14) are hidden; today (15) and tomorrow (16) are shown
      (is (= {"2026-12-12" 0 "2026-12-13" 0 "2026-12-14" 0 "2026-12-15" 1 "2026-12-16" 1}
             (counts-by-date days-before)))
      ;; Hovering today's occurrence MUST keep the exact same visible task count per day (0 height change!)
      (is (= (counts-by-date days-before) (counts-by-date days-hovered)))
      ;; Hovering an overdue occurrence also must NOT reveal completed past occurrences
      (is (= (counts-by-date days-before) (counts-by-date days-overdue-hovered))))))

(deftest habit-stack-sheet-roundtrip-and-3way-merge-test
  (testing "habit stacks serialize to/from sheet rows (including After/Before timing) and 3-way merge across devices"
    (let [h1 (model/make-habit {:id "h1" :timing "after" :trigger "pour my morning coffee"
                                :actions ["drink a glass of water" "review today's tasks"]
                                :order 0 :created-at "2026-12-18T08:00:00Z"})
          h2 (model/make-habit {:id "h2" :timing "before" :trigger "finish dinner"
                                :actions ["load dishwasher" "wipe counters" "floss"]
                                :order 1 :created-at "2026-12-18T08:01:00Z"})
          rows (model/habits->rows [h1 h2])
          parsed (model/rows->habits rows)
          legacy-rows [["trigger" "actions" "order" "id" "created_at" "updated_at"]
                       ["wake up" "stretch" "0" "h-leg" "2026-12-18T08:00:00Z" "2026-12-18T08:00:00Z"]]
          parsed-legacy (model/rows->habits legacy-rows)
          reordered (model/reorder-habit-direction [h1 h2] "h2" :up "2026-12-18T09:00:00Z")
          remote [(assoc h1 :actions ["drink water" "stretch" "review tasks"] :updated-at "2026-12-18T09:00:00Z") h2]
          local [h1 (assoc h2 :timing "after" :trigger "finish evening meal" :updated-at "2026-12-18T09:05:00Z")]
          merged (model/merge-habits [h1 h2] local remote)
          by-id (into {} (map (juxt :id identity)) merged)]
      (is (= model/habits-sheet-headers (first rows)))
      (is (= "drink a glass of water → review today's tasks" (second (second rows))))
      (is (= [h1 h2] parsed))
      (is (= "after" (:timing (first parsed))))
      (is (= "before" (:timing (second parsed))))
      ;; Legacy 6-column sheets without timing column default to "after"
      (is (= "after" (:timing (first parsed-legacy))))
      (is (= ["h2" "h1"] (mapv :id reordered)))
      (is (= ["drink water" "stretch" "review tasks"] (:actions (get by-id "h1"))))
      (is (= "finish evening meal" (:trigger (get by-id "h2"))))
      (is (= "after" (:timing (get by-id "h2")))))))

(deftest entry-type-filter-test
  (testing "build-feed-days and overdue-tasks filter to events, tasks, or observations"
    (let [entries [(model/make-entry {:id "e1" :type :event :date "2027-01-01" :time "10:00" :text "Standup"})
                   (model/make-entry {:id "t1" :type :task :date "2027-01-01" :text "Buy milk"})
                   (model/make-entry {:id "t-old" :type :task :date "2026-12-30" :text "Overdue task"})
                   (model/make-entry {:id "o1" :type :observation :date "2027-01-01" :text "Sunny day"})]
          today-entries (fn [active-type]
                          (:entries (first (model/build-feed-days entries {:today "2027-01-01"
                                                                           :window-before 0
                                                                           :window-after 0
                                                                           :active-type active-type}))))]
      (is (= #{"e1" "t1" "o1"} (set (map :id (today-entries nil)))))
      (is (= ["e1"] (mapv :id (today-entries :event))))
      (is (= ["t1"] (mapv :id (today-entries :task))))
      (is (= ["o1"] (mapv :id (today-entries :observation))))
      ;; Overdue tasks show for nil or :task, and are hidden for :event or :observation
      (is (= 1 (count (model/overdue-tasks entries {:today "2027-01-01" :active-type nil}))))
      (is (= 1 (count (model/overdue-tasks entries {:today "2027-01-01" :active-type :task}))))
      (is (= 0 (count (model/overdue-tasks entries {:today "2027-01-01" :active-type :event}))))
      (is (= 0 (count (model/overdue-tasks entries {:today "2027-01-01" :active-type :observation})))))))
