(ns lifestream.actions-test
  (:require [clojure.test :refer [deftest is testing]]
            [lifestream.actions :as actions]
            [lifestream.model :as model]))

(defn- base-state []
  (assoc (actions/initial-state {:today "2026-12-01"})
         :storage-mode :demo
         :auth-status :ready
         :entries [(model/make-entry {:id "ev1" :type :event :date "2026-12-01" :time "10:00" :text "Standup"})
                   (model/make-entry {:id "tk1" :type :task :date "2026-12-01" :order 0 :text "Ship app" :completed false})
                   (model/make-entry {:id "ob1" :type :observation :date "2026-12-01" :order 0 :text "First note"})
                   (model/make-entry {:id "ob2" :type :observation :date "2026-12-01" :order 1 :text "Second note"})]))

(deftest select-edit-and-close-entry-test
  (let [s0 (base-state)
        {:keys [state]} (actions/plan-action s0 [:entry/select "ev1"])]
    (is (= "ev1" (:editing-id state)))
    (is (false? (:editing-pinned? state)))

    (testing "updating text marks dirty and schedules debounced sync"
      (let [{s2 :state eff2 :effects} (actions/plan-action state [:entry/update-field "ev1" :text "Daily standup"])]
        (is (= "Daily standup" (:text (model/find-entry (:entries s2) "ev1"))))
        (is (true? (:dirty? s2)))
        (is (= [[:effect/sync-entries {:debounced? true}]] eff2))

        (testing "closing editor flushes pending sync immediately"
          (let [{s3 :state eff3 :effects} (actions/plan-action s2 [:entry/close-editor])]
            (is (nil? (:editing-id s3)))
            (is (false? (:dirty? s3)))
            (is (= [[:effect/sync-entries {:immediate? true}]] eff3))))))))

(deftest hover-to-edit-and-pin-behavior-test
  (let [s0 (base-state)
        {s1 :state} (actions/plan-action s0 [:entry/hover-enter "ev1" "ev1"])]
    (is (= "ev1" (:editing-id s1)))
    (is (false? (:editing-pinned? s1)))

    (testing "moving pointer off an entry onto another part of the page keeps it active"
      (let [{s2 :state} (actions/plan-action s1 [:entry/hover-leave "ev1"])]
        (is (= "ev1" (:editing-id s2)))))

    (testing "hovering another entry un-hovers the first and flushes dirty changes"
      (let [{s-dirty :state} (actions/plan-action s1 [:entry/update-field "ev1" :text "Updated"])
            {s-next :state eff-next :effects} (actions/plan-action s-dirty [:entry/hover-enter "tk1" "tk1"])]
        (is (= "tk1" (:editing-id s-next)))
        (is (false? (:dirty? s-next)))
        (is (= [[:effect/sync-entries {:immediate? true}]] eff-next))))

    (testing "temporary pin while native date/tag input is focused blocks hover-stealing until unpinned"
      (let [{s-pin :state} (actions/plan-action s1 [:entry/pin-editor])
            {s-after-other-hover :state} (actions/plan-action s-pin [:entry/hover-enter "tk1" "tk1"])
            {s-unpinned :state} (actions/plan-action s-pin [:entry/unpin-editor])
            {s-switched :state} (actions/plan-action s-unpinned [:entry/hover-enter "tk1" "tk1"])]
        (is (= "ev1" (:editing-id s-after-other-hover)))
        (is (= "tk1" (:editing-id s-switched)))))

    (testing "dragging keeps card mounted until drop or drag-end"
      (let [{s-drag :state} (actions/plan-action s1 [:entry/drag-start "ev1"])
            {s-leave-during-drag :state} (actions/plan-action s-drag [:entry/hover-leave "ev1"])
            {s-end :state} (actions/plan-action s-drag [:entry/drag-end])]
        (is (= "ev1" (:dragging-id s-drag)))
        (is (= "ev1" (:editing-id s-leave-during-drag)))
        (is (nil? (:dragging-id s-end)))
        (is (nil? (:editing-id s-end)))))))

(deftest task-toggle-and-hide-completed-test
  (let [s0 (base-state)
        {s1 :state eff1 :effects} (actions/plan-action s0 [:ui/toggle-hide-completed])]
    (is (true? (:hide-completed? s1)))
    (is (= [[:effect/save-prefs {:hide-completed? true}]] eff1))

    (let [{s2 :state eff2 :effects} (actions/plan-action s1 [:entry/toggle-task "tk1" "2026-12-01"])]
      (is (true? (:completed (model/find-entry (:entries s2) "tk1"))))
      (is (= "tk1" (get-in s2 [:toast :undo-task-id])))
      (is (contains? (:animating-completed s2) "tk1"))
      (is (= [:effect/sync-entries {:immediate? true}] (first eff2)))
      (is (= :effect/clear-animation (first (second eff2))))

      (let [{s3 :state} (actions/plan-action s2 [:ui/undo-complete-task "tk1" "2026-12-01"])]
        (is (false? (:completed (model/find-entry (:entries s3) "tk1"))))))))

(deftest delete-and-undo-test
  (let [s0 (assoc (base-state) :editing-id "ev1")
        {s1 :state eff1 :effects} (actions/plan-action s0 [:entry/delete "ev1"])]
    (is (nil? (model/find-entry (:entries s1) "ev1")))
    (is (nil? (:editing-id s1)))
    (is (true? (get-in s1 [:toast :undo-delete?])))
    (is (= [[:effect/sync-entries {:immediate? true}]] eff1))

    (let [{s2 :state eff2 :effects} (actions/plan-action s1 [:ui/undo-delete])]
      (is (some? (model/find-entry (:entries s2) "ev1")))
      (is (nil? (:toast s2)))
      (is (= [[:effect/sync-entries {:immediate? true}]] eff2)))))

(deftest composer-create-entry-test
  (let [s0 (base-state)
        {s1 :state} (actions/plan-action s0 [:composer/open "2026-12-02" :event])
        {s2 :state} (actions/plan-action s1 [:composer/update-field :time "15:30"])
        {s3 :state} (actions/plan-action s2 [:composer/update-field :text "Flight to SFO"])
        {s4 :state eff4 :effects} (actions/plan-action s3 [:composer/submit])
        created (first (filter #(= "Flight to SFO" (:text %)) (:entries s4)))]
    (is (nil? (:composer s4)))
    (is (some? created))
    (is (= :event (:type created)))
    (is (= "2026-12-02" (:date created)))
    (is (= "15:30" (:time created)))
    (is (= [[:effect/sync-entries {:immediate? true}]] eff4))))

(deftest observation-move-action-test
  (let [s0 (base-state)
        {s1 :state eff1 :effects} (actions/plan-action s0 [:entry/move-observation "ob2" :up])]
    (is (= ["ob2" "ob1"]
           (mapv :id (model/day-observations-sorted (:entries s1) "2026-12-01"))))
    (is (= [[:effect/sync-entries {:immediate? true}]] eff1))))

(deftest drag-entry-to-different-day-and-undo-test
  (let [s0 (base-state)
        {s1 :state} (actions/plan-action s0 [:entry/drag-start "ev1"])
        {s2 :state} (actions/plan-action s1 [:entry/drag-over-day "2026-12-04"])]
    (is (= "ev1" (:dragging-id s2)))
    (is (= "2026-12-04" (:drag-over-date s2)))
    (let [{s3 :state eff3 :effects} (actions/plan-action s2 [:entry/drop-on-day "2026-12-04"])
          moved (model/find-entry (:entries s3) "ev1")]
      (is (= "2026-12-04" (:date moved)))
      (is (= "10:00" (:time moved)))
      (is (nil? (:dragging-id s3)))
      (is (nil? (:drag-over-date s3)))
      (is (true? (get-in s3 [:toast :undo-move?])))
      (is (contains? (:animating-moved s3) "ev1"))
      (is (= [:effect/sync-entries {:immediate? true}] (first eff3)))
      (is (= :effect/clear-animation (first (second eff3))))
      (let [{s4 :state eff4 :effects} (actions/plan-action s3 [:ui/undo-move])]
        (is (= "2026-12-01" (:date (model/find-entry (:entries s4) "ev1"))))
        (is (nil? (:toast s4)))
        (is (= [[:effect/sync-entries {:immediate? true}]] eff4))))))

(deftest tags-recurrence-session-and-gtasks-actions-test
  (testing "adding tags updates MRU, cycles next available color, and filters"
    (let [s0 (base-state)
          {s1 :state} (actions/plan-action s0 [:entry/add-tag "tk1" "focus"])
          {s1b :state} (actions/plan-action s1 [:entry/add-tag "tk1" "health"])
          {s2 :state} (actions/plan-action s1b [:ui/toggle-tag-filter "focus"])
          {s3 :state eff3 :effects} (actions/plan-action s2 [:tag/set-color "focus" :purple])]
      (is (= ["focus"] (:tags (model/find-entry (:entries s1) "tk1"))))
      (is (= :blue (get-in s1 [:tag-colors "focus"])))
      (is (= :emerald (get-in s1b [:tag-colors "health"])))
      (is (contains? (:tag-mru s1) "focus"))
      (is (contains? (:active-tags s2) "focus"))
      (is (= :purple (get-in s3 [:tag-colors "focus"])))
      (is (= [[:effect/save-tag-colors {"focus" :purple "health" :emerald}]] eff3))))

  (testing "changing recurrence cadence and custom weekdays works for tasks & events, ignored on observations"
    (let [s0 (base-state)
          {s1 :state} (actions/plan-action s0 [:entry/set-recurrence-mode "tk1" "custom-days" "2026-12-01"])
          {s2 :state} (actions/plan-action s1 [:entry/toggle-recurrence-day "tk1" "thu" "2026-12-01"])
          {s3 :state} (actions/plan-action s2 [:entry/set-recurrence-mode "ev1" "weekly" "2026-12-01"])
          {s4 :state} (actions/plan-action s3 [:entry/set-recurrence-mode "ob1" "daily" "2026-12-01"])]
      (is (= "days:tue,thu" (:recurrence (model/find-entry (:entries s2) "tk1"))))
      (is (= "weekly" (:recurrence (model/find-entry (:entries s3) "ev1"))))
      (is (= "" (:recurrence (model/find-entry (:entries s4) "ob1"))))
      ;; Turning off recurrence from a future occurrence keeps it on that date and clears recurrence
      (let [{s5 :state} (actions/plan-action s2 [:entry/set-recurrence-mode "tk1" "" "2026-12-03"])]
        (is (= "" (:recurrence (model/find-entry (:entries s5) "tk1"))))
        (is (= "2026-12-03" (:date (model/find-entry (:entries s5) "tk1")))))))

  (testing "restoring valid Google session avoids re-signing in"
    (let [s0 (actions/initial-state {:today "2026-12-01" :client-id "cid-1"})
          {s1 :state eff1 :effects} (actions/plan-action s0 [:auth/restore-session
                                                             {:storage-mode :google
                                                              :access-token "tok"
                                                              :expires-at 9999999999999
                                                              :token-valid? true
                                                              :spreadsheet-id "sheet-1"
                                                              :sheet-title "Entries"
                                                              :cached-entries []}])]
      (is (= :ready (:auth-status s1)))
      (is (= :google (:storage-mode s1)))
      (is (some #(= :effect/load-or-create-sheet (first %)) eff1))))

  (testing "Google Tasks lists-loaded defaults to Reminders list and preview allows setting repeat"
    (let [s0 (base-state)
          {s1 :state} (actions/plan-action s0 [:gtasks/lists-loaded
                                               {:lists [{:id "l1" :title "My Tasks"}
                                                        {:id "l2" :title "Reminders"}]
                                                :tasks-token "ttok"}])
          {s2 :state} (actions/plan-action s1 [:gtasks/import-completed
                                               {:tasks [{:id "g1" :title "Water plants" :due "2026-12-03T00:00:00.000Z" :status "needsAction"}]
                                                :list-name "Reminders"
                                                :include-completed? false}])
          {s3 :state} (actions/plan-action s2 [:gtasks/set-preview-recurrence "gtask-g1" "weekly"])
          {s4 :state eff4 :effects} (actions/plan-action s3 [:gtasks/confirm-import])
          imported (model/find-entry (:entries s4) "gtask-g1")]
      (is (= "l2" (get-in s1 [:tasks-import :selected-list-id])))
      (is (= :preview (get-in s2 [:tasks-import :status])))
      (is (= "weekly" (:recurrence (first (get-in s3 [:tasks-import :preview-items])))))
      (is (nil? (:tasks-import s4)))
      (is (= "weekly" (:recurrence imported)))
      (is (some #(= [:effect/sync-entries {:immediate? true}] %) eff4))))

  (testing "Google Takeout Tasks.json lets user pick specific lists before previewing"
    (let [s0 (assoc (base-state) :tasks-import {:status :ready :lists [] :include-completed? false})
          takeout {:kind "tasks#taskLists"
                   :items [{:id "l-rem" :title "Reminders"
                            :items [{:id "t1" :title "Vlog" :due "2026-12-09T00:00:00.000Z" :status "needsAction"}]}
                           {:id "l-shop" :title "Shopping"
                            :items [{:id "t2" :title "Milk" :due "2026-12-09T00:00:00.000Z" :status "needsAction"}]}]}
          {s1 :state} (actions/plan-action s0 [:gtasks/takeout-parsed {:takeout takeout :file-name "Tasks.json"}])
          {s2 :state} (actions/plan-action s1 [:gtasks/preview-takeout-selected])
          {s3 :state} (actions/plan-action s2 [:gtasks/back-to-lists])
          {s4 :state} (actions/plan-action s3 [:gtasks/toggle-takeout-list "l-shop"])
          {s5 :state} (actions/plan-action s4 [:gtasks/preview-takeout-selected])]
      (is (= :takeout-lists (get-in s1 [:tasks-import :status])))
      ;; Defaults to Reminders only
      (is (= #{"l-rem"} (get-in s1 [:tasks-import :takeout-selected-ids])))
      (is (= :preview (get-in s2 [:tasks-import :status])))
      (is (= ["Vlog"] (mapv #(get-in % [:entry :text]) (get-in s2 [:tasks-import :preview-items]))))
      ;; Back returns to takeout list picker; selecting Shopping includes both lists
      (is (= :takeout-lists (get-in s3 [:tasks-import :status])))
      (is (= #{"Vlog" "Milk"} (set (map #(get-in % [:entry :text]) (get-in s5 [:tasks-import :preview-items])))))))

  (testing "Google Calendar import selects primary calendar, previews RRULEs, and imports events"
    (let [s0 (base-state)
          {s1 :state} (actions/plan-action s0 [:gcal/calendars-loaded
                                               {:calendars [{:id "work@group" :summary "Work" :primary? false}
                                                            {:id "me@gmail.com" :summary "me@gmail.com" :primary? true}]
                                                :calendar-token "ctok"}])
          {s2 :state} (actions/plan-action s1 [:gcal/events-loaded
                                               {:events [{:id "c1"
                                                          :summary "Piano Lesson"
                                                          :start {:dateTime "2026-12-03T16:00:00-08:00"}
                                                          :recurrence ["RRULE:FREQ=WEEKLY"]}]
                                                :calendar-name "me@gmail.com"
                                                :range-min-date "2026-12-01"}])
          {s3 :state eff3 :effects} (actions/plan-action s2 [:gcal/confirm-import])
          imported (model/find-entry (:entries s3) "gcal-c1")]
      (is (= "me@gmail.com" (get-in s1 [:calendar-import :selected-calendar-id])))
      (is (= :preview (get-in s2 [:calendar-import :status])))
      (is (nil? (:calendar-import s3)))
      (is (= :event (:type imported)))
      (is (= "16:00" (:time imported)))
      (is (= "weekly" (:recurrence imported)))
      (is (= ["calendar"] (:tags imported)))
      (is (some #(= [:effect/sync-entries {:immediate? true}] %) eff3)))))

(deftest google-auth-and-sheet-load-flow-test
  (let [s0 (actions/initial-state {:today "2026-12-01"})
        {s-err :state} (actions/plan-action s0 [:auth/sign-in-google])]
    (is (some? (:auth-error s-err)))
    (let [{s1 :state} (actions/plan-action s0 [:auth/set-client-id "my-client-id"])
          {s2 :state eff2 :effects} (actions/plan-action s1 [:auth/sign-in-google])]
      (is (= :signing-in (:auth-status s2)))
      (is (= :effect/google-sign-in (ffirst eff2)))
      (let [{s3 :state eff3 :effects} (actions/plan-action s2 [:auth/google-token-received
                                                              {:access-token "tok123"
                                                               :email "user@example.com"}])]
        (is (= :loading-sheet (:auth-status s3)))
        (is (some #(= [:effect/load-or-create-sheet {:access-token "tok123"}] %) eff3))
        (let [{s4 :state eff4 :effects} (actions/plan-action s3 [:sheet/loaded
                                                                {:spreadsheet-id "sheet-1"
                                                                 :sheet-title "Entries"
                                                                 :entries []
                                                                 :row-count 1
                                                                 :created? true}])]
          (is (= :ready (:auth-status s4)))
          (is (= "sheet-1" (:spreadsheet-id s4)))
          (is (some? (:toast s4)))
          (is (some #(= [:effect/scroll-to-today {:behavior "auto"}] %) eff4)))))))
