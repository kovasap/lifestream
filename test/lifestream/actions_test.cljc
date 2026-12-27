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
        (is (some #(= [:effect/load-or-create-sheet {:access-token "tok123"
                                                     :user-email "user@example.com"}] %) eff3))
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

(deftest day-rollover-and-proactive-token-refresh-test
  (testing "day rollover updates :today, scrolls to today when idle, and refreshes Google Sheet"
    (let [s0 (assoc (actions/initial-state {:today "2026-12-09" :client-id "cid-1"})
                    :storage-mode :google
                    :auth-status :ready
                    :access-token "tok"
                    :token-expired? false
                    :user-email "user@example.com"
                    :spreadsheet-id "sheet-1")
          ;; Same day is a no-op
          {s-same :state eff-same :effects} (actions/plan-action s0 [:system/check-day-rollover "2026-12-09"])
          ;; Next morning after sleep updates :today, scrolls, and refreshes
          {s-next :state eff-next :effects} (actions/plan-action s0 [:system/check-day-rollover "2026-12-10"])
          ;; While editing, updates :today without stealing scroll position
          {s-edit :state eff-edit :effects} (actions/plan-action (assoc s0 :editing-id "e1")
                                                                 [:system/check-day-rollover "2026-12-10"])]
      (is (= s0 s-same))
      (is (empty? eff-same))
      (is (= "2026-12-10" (:today s-next)))
      (is (some #(= [:effect/scroll-to-today {:behavior "smooth"}] %) eff-next))
      (is (some #(= :effect/load-or-create-sheet (first %)) eff-next))
      (is (= "2026-12-10" (:today s-edit)))
      (is (not (some #(= :effect/scroll-to-today (first %)) eff-edit)))))

  (testing "token refresh uses email hint, schedules next refresh, and ignores early proactive failure"
    (let [s0 (actions/initial-state {:today "2026-12-09" :client-id "cid-1"})
          {s1 :state eff1 :effects} (actions/plan-action s0 [:auth/restore-session
                                                             {:storage-mode :google
                                                              :access-token "tok"
                                                              :expires-at 9999999999999
                                                              :token-valid? true
                                                              :user-email "user@example.com"
                                                              :spreadsheet-id "sheet-1"
                                                              :sheet-title "Entries"
                                                              :cached-entries []}])
          {s-still :state} (actions/plan-action s1 [:auth/silent-refresh-failed {:token-still-valid? true :popup-blocked? true}])
          {s-exp :state} (actions/plan-action s1 [:auth/silent-refresh-failed {:token-still-valid? false}])
          {s-blocked :state} (actions/plan-action s1 [:auth/silent-refresh-failed {:token-still-valid? false :popup-blocked? true}])
          {s-loading-blocked :state} (actions/plan-action (assoc s0 :storage-mode :google :auth-status :loading-sheet)
                                                          [:auth/silent-refresh-failed {:token-still-valid? false :popup-blocked? true}])
          {eff-reauth :effects} (actions/plan-action s-exp [:auth/reauthorize-google])
          {eff-refresh :effects} (actions/plan-action s1 [:auth/token-refresh-needed])
          {s-skip :state eff-skip :effects} (actions/plan-action s-blocked [:auth/google-token-received
                                                                            {:access-token "tok-2"
                                                                             :expires-at 9999999999999
                                                                             :silent? true
                                                                             :skip-reload? true}])]
      (is (= "user@example.com" (:user-email s1)))
      (is (some #(= [:effect/schedule-token-refresh {:expires-at 9999999999999}] %) eff1))
      ;; Proactive refresh failing while token is still valid does NOT mark expired
      (is (false? (:token-expired? s-still)))
      (is (false? (:auth-popup-blocked? s-still)))
      ;; Failing when token is expired marks expired and sets error
      (is (true? (:token-expired? s-exp)))
      (is (false? (:auth-popup-blocked? s-exp)))
      (is (= :error (:sync-status s-exp)))
      ;; Popup-blocked silent refresh sets :auth-popup-blocked? so banner prompts click-anywhere reconnect
      (is (true? (:token-expired? s-blocked)))
      (is (true? (:auth-popup-blocked? s-blocked)))
      ;; Popup-blocked silent refresh before initial load falls back to :signed-out instead of hanging on :loading-sheet
      (is (= :signed-out (:auth-status s-loading-blocked)))
      (is (true? (:auth-popup-blocked? s-loading-blocked)))
      ;; Manual re-sign-in passes email hint and prompt "" (skips account chooser)
      (is (= [[:effect/google-sign-in {:client-id "cid-1" :prompt "" :hint "user@example.com"}]]
             eff-reauth))
      ;; Proactive refresh passes email hint
      (is (= [[:effect/google-silent-refresh {:client-id "cid-1" :hint "user@example.com"}]]
             eff-refresh))
      ;; Token received clears expired + popup-blocked state and with :skip-reload? true does NOT overwrite dirty edits
      (is (false? (:token-expired? s-skip)))
      (is (false? (:auth-popup-blocked? s-skip)))
      (is (some #(= :effect/schedule-token-refresh (first %)) eff-skip))
      (is (not (some #(= :effect/load-or-create-sheet (first %)) eff-skip))))))

(deftest aspirational-ideas-actions-and-cross-list-moves-test
  (testing "creating, sizing, manually reordering, and moving items between Stream and Aspirational"
    (let [s0 (base-state)
          {s1 :state} (actions/plan-action s0 [:idea/open-composer])
          {s2 :state} (actions/plan-action s1 [:idea/composer-update :text "Write a sci-fi novella"])
          {s3 :state} (actions/plan-action s2 [:idea/composer-update :size :xl])
          {s4 :state eff4 :effects} (actions/plan-action s3 [:idea/composer-submit])
          idea1 (first (:ideas s4))
          ;; Move main stream entry tk1 -> Aspirational list
          {s5 :state eff5 :effects} (actions/plan-action s4 [:entry/move-to-ideas "tk1"])
          ;; Reorder second idea above first
          idea2-id (:id (second (:ideas s5)))
          {s6 :state eff6 :effects} (actions/plan-action s5 [:idea/move-direction idea2-id :up])
          ;; Move idea1 back to Stream on 2026-12-05
          {s7 :state eff7 :effects} (actions/plan-action s6 [:idea/move-to-stream (:id idea1) "2026-12-05"])
          ;; Undo move back to Stream
          {s8 :state} (actions/plan-action s7 [:ui/undo-move-to-stream])
          ;; Mobile swipe pane switching
          {s9 :state} (actions/plan-action s8 [:ui/set-mobile-pane :ideas])]
      (is (= 1 (count (:ideas s4))))
      (is (= :xl (:size idea1)))
      (is (= "Write a sci-fi novella" (:text idea1)))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff4))
      ;; tk1 removed from entries and added to ideas
      (is (nil? (model/find-entry (:entries s5) "tk1")))
      (is (= 2 (count (:ideas s5))))
      (is (some #(= [:effect/sync-entries {:immediate? true}] %) eff5))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff5))
      ;; Manual reorder swapped order
      (is (= [idea2-id (:id idea1)] (mapv :id (:ideas s6))))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff6))
      ;; Moving idea1 to Stream removed from ideas and created scheduled task
      (is (= 1 (count (:ideas s7))))
      (is (some #(and (= "Write a sci-fi novella" (:text %))
                      (= "2026-12-05" (:date %))
                      (= :task (:type %)))
                (:entries s7)))
      (is (some #(= [:effect/sync-entries {:immediate? true}] %) eff7))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff7))
      ;; Undo restored idea1
      (is (= 2 (count (:ideas s8))))
      (is (= :ideas (:active-mobile-pane s9))))))

(deftest offline-editing-and-reconnect-sync-test
  (testing "editing is allowed when disconnected in Google Sheet mode and auto-syncs on reconnect"
    (let [t1 (model/make-entry {:id "t1" :type :task :date "2026-12-14" :text "Ship" :updated-at "2026-12-14T08:00:00Z"})
          connected (assoc (actions/initial-state {:today "2026-12-14" :client-id "cid-1"})
                           :storage-mode :google
                           :auth-status :ready
                           :access-token "tok"
                           :spreadsheet-id "sheet-1"
                           :sync-status :synced
                           :entries [t1]
                           :synced-entries [t1])
          signed-out (assoc connected :auth-status :signed-out)
          expired (assoc connected :token-expired? true)
          offline (assoc connected :offline? true)
          sync-err (assoc connected :sync-status :error)
          no-sheet (assoc connected :spreadsheet-id nil)]
      (is (false? (model/disconnected? connected)))
      (is (true? (model/disconnected? expired)))
      (is (true? (model/disconnected? offline)))
      (is (true? (model/disconnected? sync-err)))
      (is (true? (model/disconnected? no-sheet)))
      ;; Editing stays unlocked once signed in, even when offline or expired
      (is (false? (model/read-only? connected)))
      (is (false? (model/read-only? expired)))
      (is (false? (model/read-only? offline)))
      (is (false? (model/read-only? sync-err)))
      (is (false? (model/read-only? no-sheet)))
      (is (true? (model/read-only? signed-out)))
      ;; Mutating actions work offline and preserve open editors
      (let [{s-toggled :state} (actions/plan-action offline [:entry/toggle-task "t1" "2026-12-14"])
            {s-edited :state} (actions/plan-action offline [:entry/update-field "t1" :text "Ship offline"])
            {s-comp :state} (actions/plan-action offline [:composer/open-top :task])
            {s-idea :state} (actions/plan-action offline [:idea/open-composer])
            {s-off :state} (actions/plan-action (assoc connected :editing-id "t1") [:system/set-online false])
            {s-fail :state} (actions/plan-action (assoc s-edited :editing-id "t1")
                                                 [:sheet/sync-failed {:message "Network error" :unauthorized? false}])
            {s-online :state eff-online :effects} (actions/plan-action (assoc s-fail :offline? true)
                                                                       [:system/set-online true])]
        (is (true? (:completed (model/find-entry (:entries s-toggled) "t1"))))
        (is (= "Ship offline" (:text (model/find-entry (:entries s-edited) "t1"))))
        (is (some? (:composer s-comp)))
        (is (some? (:idea-composer s-idea)))
        ;; Going offline or failing sync does NOT kick user out of open editor
        (is (true? (:offline? s-off)))
        (is (= "t1" (:editing-id s-off)))
        (is (= "t1" (:editing-id s-fail)))
        (is (true? (:dirty? s-fail)))
        ;; Reconnecting immediately flushes dirty local edits via 3-way merge sync
        (is (false? (:offline? s-online)))
        (is (some #(= [:effect/sync-entries {:immediate? true}] %) eff-online)))
      ;; Re-sign in remains allowed
      (is (seq (:effects (actions/plan-action expired [:auth/reauthorize-google]))))))

  (testing "android state push 3-way merges incoming remote changes with unsaved local WebView typing"
    (let [t1 (model/make-entry {:id "t1" :type :task :date "2026-12-14" :text "Desktop edit" :completed false :updated-at "2026-12-14T08:00:00Z"})
          t2 (model/make-entry {:id "t2" :type :task :date "2026-12-14" :text "Phone edit" :completed false :updated-at "2026-12-14T08:00:00Z"})
          s0 (assoc (actions/initial-state {:today "2026-12-14" :android? true})
                    :storage-mode :google
                    :auth-status :ready
                    :entries [t1 (assoc t2 :text "Phone edit typing..." :updated-at "2026-12-14T09:05:00Z")]
                    :synced-entries [t1 t2]
                    :dirty? true)
          remote-push [(assoc t1 :completed true :updated-at "2026-12-14T09:00:00Z") t2]
          {s1 :state} (actions/plan-action s0 [:android/state-pushed {:storage-mode :google
                                                                      :auth-status :ready
                                                                      :entries remote-push
                                                                      :offline? false
                                                                      :pending-sync? false
                                                                      :sync-status :synced}])]
      (is (true? (:completed (model/find-entry (:entries s1) "t1"))))
      (is (= "Phone edit typing..." (:text (model/find-entry (:entries s1) "t2"))))
      (is (true? (:dirty? s1))))))

(deftest complete-and-end-recurring-task-series-test
  (testing "completing and stopping a recurring task keeps past data and removes future occurrences"
    (let [rec-task (model/make-entry {:id "rec-1"
                                      :type :task
                                      :date "2026-12-01"
                                      :recurrence "daily"
                                      :completed-dates #{"2026-12-01" "2026-12-02"}
                                      :text "Take antibiotics"})
          s0 (assoc (base-state) :today "2026-12-03" :entries [rec-task])
          {s1 :state eff1 :effects} (actions/plan-action s0 [:entry/complete-and-end-series "rec-1" "2026-12-03"])
          ended (model/find-entry (:entries s1) "rec-1")
          days (model/build-feed-days (:entries s1) {:today "2026-12-03"
                                                     :window-before 2
                                                     :window-after 2
                                                     :hide-completed? false})
          by-date (into {} (map (juxt :date #(count (:tasks %))) days))
          {s2 :state} (actions/plan-action s1 [:ui/undo-end-series])]
      (is (= "daily|until:2026-12-03" (:recurrence ended)))
      (is (= #{"2026-12-01" "2026-12-02" "2026-12-03"} (:completed-dates ended)))
      ;; Past and today kept; future (Dec 4 & Dec 5) removed
      (is (= 1 (get by-date "2026-12-01")))
      (is (= 1 (get by-date "2026-12-02")))
      (is (= 1 (get by-date "2026-12-03")))
      (is (= 0 (get by-date "2026-12-04")))
      (is (= 0 (get by-date "2026-12-05")))
      (is (some #(= [:effect/sync-entries {:immediate? true}] %) eff1))
      ;; Undo restores original ongoing recurrence
      (is (= "daily" (:recurrence (model/find-entry (:entries s2) "rec-1"))))
      (is (= #{"2026-12-01" "2026-12-02"} (:completed-dates (model/find-entry (:entries s2) "rec-1")))))))

(deftest background-refresh-and-silent-merge-test
  (testing "silent sheet load merges remote updates instead of clobbering unsynced local task toggles"
    (let [t1 (model/make-entry {:id "t1" :type :task :date "2026-12-15" :text "Desktop task" :completed false :updated-at "2026-12-15T08:00:00Z"})
          t2 (model/make-entry {:id "t2" :type :task :date "2026-12-15" :text "Local task" :completed false :updated-at "2026-12-15T08:00:00Z"})
          s0 (assoc (actions/initial-state {:today "2026-12-15" :client-id "cid-1"})
                    :storage-mode :google
                    :auth-status :ready
                    :access-token "tok"
                    :spreadsheet-id "sheet-1"
                    :sync-status :synced
                    :entries [t1 t2]
                    :synced-entries [t1 t2])
          ;; Clean state allows background refresh
          {eff-bg :effects} (actions/plan-action s0 [:sheet/background-refresh])
          ;; Local user checks off t2 (immediate mutation, doesn't set :dirty? explicitly)
          {s1 :state} (actions/plan-action s0 [:entry/toggle-task "t2" "2026-12-15"])
          ;; Background refresh should NOT fire while local entries diverge from :synced-entries
          {eff-bg-blocked :effects} (actions/plan-action s1 [:sheet/background-refresh])
          ;; If a silent :sheet/loaded arrives with t1 completed remotely, both t1 and t2 stay completed
          remote-entries [(assoc t1 :completed true :updated-at "2026-12-15T09:00:00Z") t2]
          {s2 :state} (actions/plan-action s1 [:sheet/loaded {:spreadsheet-id "sheet-1"
                                                              :sheet-title "Entries"
                                                              :entries remote-entries
                                                              :row-count 3
                                                              :silent? true}])]
      (is (= :effect/load-or-create-sheet (ffirst eff-bg)))
      (is (empty? eff-bg-blocked))
      (is (true? (:completed (model/find-entry (:entries s2) "t1"))))
      (is (true? (:completed (model/find-entry (:entries s2) "t2"))))
      (is (true? (:dirty? s2))))))

(deftest ideas-panel-collapse-position-and-settings-sheet-test
  (testing "toggling collapse and left/right position updates prefs and syncs to Google Sheet Settings tab"
    (let [s0 (assoc (actions/initial-state {:today "2026-12-15" :client-id "cid-1"})
                    :storage-mode :google
                    :auth-status :ready
                    :access-token "tok"
                    :spreadsheet-id "sheet-1"
                    :sync-status :synced)
          {s1 :state eff1 :effects} (actions/plan-action s0 [:ui/toggle-ideas-panel-position])
          {s2 :state eff2 :effects} (actions/plan-action s1 [:ui/toggle-ideas-panel-collapsed])
          ;; Loading settings from Google Sheet restores saved position & collapsed state
          {s-loaded :state eff-loaded :effects}
          (actions/plan-action s0 [:sheet/loaded {:spreadsheet-id "sheet-1"
                                                  :sheet-title "Entries"
                                                  :entries []
                                                  :row-count 1
                                                  :settings-sheet-title "Settings"
                                                  :settings {"ideas_panel_position" {:value "left" :updated-at "2026-12-15T12:00:00Z"}
                                                             "ideas_panel_collapsed" {:value "true" :updated-at "2026-12-15T12:00:00Z"}}
                                                  :settings-row-count 3}])]
      (is (= :right (:ideas-panel-position s0)))
      (is (false? (:ideas-panel-collapsed? s0)))
      (is (= :left (:ideas-panel-position s1)))
      (is (= "left" (get-in (:sheet-settings s1) ["ideas_panel_position" :value])))
      (is (some #(= [:effect/sync-settings] %) eff1))
      (is (some #(= :effect/save-prefs (first %)) eff1))
      (is (true? (:ideas-panel-collapsed? s2)))
      (is (= "true" (get-in (:sheet-settings s2) ["ideas_panel_collapsed" :value])))
      (is (some #(= [:effect/sync-settings] %) eff2))
      (is (= :left (:ideas-panel-position s-loaded)))
      (is (true? (:ideas-panel-collapsed? s-loaded)))
      (is (some #(= :effect/save-prefs (first %)) eff-loaded)))))

(deftest habit-stack-lifecycle-and-collapsed-default-test
  (testing "habit stack persists expanded/collapsed state to Settings (including offline reconnect) and supports After/Before timing + multi-step CRUD"
    (let [s0 (assoc (actions/initial-state {:today "2026-12-18" :client-id "cid-1"})
                    :storage-mode :google
                    :auth-status :ready
                    :access-token "tok"
                    :spreadsheet-id "sheet-1"
                    :sync-status :synced)
          ;; Collapsed by default; expanding updates sheet-settings and marks settings dirty
          {s-exp :state eff-exp :effects} (actions/plan-action s0 [:ui/toggle-habits-panel-collapsed])
          {s-exp-synced :state} (actions/plan-action s-exp [:sheet/settings-sync-succeeded {:row-count 4 :settings (:sheet-settings s-exp)}])
          ;; Reconnecting with dirty settings flushes :effect/sync-settings
          {s-off-col :state} (actions/plan-action (assoc s-exp-synced :offline? true) [:ui/toggle-habits-panel-collapsed])
          {_s-reconn :state eff-reconn :effects} (actions/plan-action s-off-col [:system/set-online true])
          ;; Loading sheet settings restores expanded state
          {s-restored :state} (actions/plan-action s0 [:sheet/loaded {:spreadsheet-id "sheet-1"
                                                                      :sheet-title "Entries"
                                                                      :entries []
                                                                      :settings {"habits_panel_collapsed" {:value "false" :updated-at "2026-12-18T12:00:00Z"}}}])
          {s1 :state} (actions/plan-action s-exp [:habit/open-composer])
          {s1b :state} (actions/plan-action s1 [:habit/composer-update-timing "before"])
          {s2 :state} (actions/plan-action s1b [:habit/composer-update-trigger "pour coffee"])
          {s3 :state} (actions/plan-action s2 [:habit/composer-update-action 0 "drink water"])
          {s4 :state} (actions/plan-action s3 [:habit/composer-add-action])
          {s5 :state} (actions/plan-action s4 [:habit/composer-update-action 1 "review tasks"])
          {s6 :state eff6 :effects} (actions/plan-action s5 [:habit/composer-submit])
          h-id (:id (first (:habits s6)))
          {s6b :state eff6b :effects} (actions/plan-action s6 [:habit/update-timing h-id "after"])
          {s7 :state eff7 :effects} (actions/plan-action s6b [:habit/delete h-id])
          {s8 :state} (actions/plan-action s7 [:ui/undo-delete-habit])
          ;; Allowed when offline/expired; blocked only when signed out
          offline-state (assoc s6b :offline? true)
          signed-out (assoc s6b :auth-status :signed-out)]
      (is (true? (:habits-panel-collapsed? s0)))
      (is (false? (:habits-panel-collapsed? s-exp)))
      (is (true? (:settings-dirty? s-exp)))
      (is (false? (:settings-dirty? s-exp-synced)))
      (is (true? (:settings-dirty? s-off-col)))
      (is (some #(= [:effect/sync-settings] %) eff-reconn))
      (is (false? (:habits-panel-collapsed? s-restored)))
      (is (= "false" (get-in (:sheet-settings s-exp) ["habits_panel_collapsed" :value])))
      (is (some #(= [:effect/sync-settings] %) eff-exp))
      (is (= 1 (count (:habits s6))))
      (is (= "before" (:timing (first (:habits s6)))))
      (is (= "pour coffee" (:trigger (first (:habits s6)))))
      (is (= ["drink water" "review tasks"] (:actions (first (:habits s6)))))
      (is (some #(= [:effect/sync-habits {:immediate? true}] %) eff6))
      (is (= "after" (:timing (first (:habits s6b)))))
      (is (some #(= [:effect/sync-habits {:immediate? true}] %) eff6b))
      (is (empty? (:habits s7)))
      (is (some #(= [:effect/sync-habits {:immediate? true}] %) eff7))
      (is (= 1 (count (:habits s8))))
      (is (some? (:habit-composer (:state (actions/plan-action offline-state [:habit/open-composer])))))
      (is (= signed-out (:state (actions/plan-action signed-out [:habit/open-composer])))))))

(deftest aspirational-idea-done-and-collapsed-done-list-test
  (testing "marking an aspirational idea done closes editor, persists completed flag, and toggles Done ideas section"
    (let [i1 (model/make-idea {:id "i1" :text "Build kayak" :size :xl :order 0})
          i2 (model/make-idea {:id "i2" :text "Roast coffee" :size :small :order 1})
          s0 (assoc (base-state) :ideas [i1 i2] :editing-idea-id "i1")
          {s1 :state eff1 :effects} (actions/plan-action s0 [:idea/toggle-done "i1"])
          {s2 :state} (actions/plan-action s1 [:ui/toggle-done-ideas])
          {s3 :state eff3 :effects} (actions/plan-action s2 [:idea/toggle-done "i1"])]
      (is (false? (:done-ideas-expanded? s0)))
      (is (true? (:completed (model/find-idea (:ideas s1) "i1"))))
      (is (false? (:completed (model/find-idea (:ideas s1) "i2"))))
      (is (nil? (:editing-idea-id s1)))
      (is (= "i1" (get-in s1 [:toast :undo-toggle-done-idea-id])))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff1))
      (is (true? (:done-ideas-expanded? s2)))
      ;; Restoring flips completed back to false and syncs
      (is (false? (:completed (model/find-idea (:ideas s3) "i1"))))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff3)))))

(deftest aspirational-icebox-toggle-and-section-test
  (testing "moving an idea to/from the icebox persists iceboxed flag, closes editor, and toggles Icebox section"
    (let [i1 (model/make-idea {:id "i1" :text "Build kayak" :size :xl :order 0})
          i2 (model/make-idea {:id "i2" :text "Roast coffee" :size :small :order 1})
          s0 (assoc (base-state) :ideas [i1 i2] :editing-idea-id "i1")
          {s1 :state eff1 :effects} (actions/plan-action s0 [:idea/toggle-icebox "i1"])
          {s2 :state} (actions/plan-action s1 [:ui/toggle-icebox-ideas])
          {s3 :state eff3 :effects} (actions/plan-action s2 [:idea/toggle-icebox "i1"])]
      (is (false? (:icebox-ideas-expanded? s0)))
      (is (true? (:iceboxed (model/find-idea (:ideas s1) "i1"))))
      (is (false? (:iceboxed (model/find-idea (:ideas s1) "i2"))))
      (is (nil? (:editing-idea-id s1)))
      (is (= "i1" (get-in s1 [:toast :undo-toggle-icebox-idea-id])))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff1))
      (is (true? (:icebox-ideas-expanded? s2)))
      ;; Removing from icebox flips iceboxed back to false and syncs
      (is (false? (:iceboxed (model/find-idea (:ideas s3) "i1"))))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff3)))))

(deftest type-filter-actions-test
  (testing "setting, clearing, and clear-all-filters update :active-type cleanly"
    (let [s0 (assoc (base-state) :active-tags #{"work"} :open-dropdown :type-filter)
          {s1 :state} (actions/plan-action s0 [:ui/set-type-filter :event])
          {s2 :state} (actions/plan-action s1 [:ui/set-type-filter :observation])
          {s3 :state} (actions/plan-action s2 [:ui/clear-type-filter])
          {s4 :state} (actions/plan-action s2 [:ui/clear-all-filters])]
      (is (= :event (:active-type s1)))
      (is (nil? (:open-dropdown s1)))
      (is (= :observation (:active-type s2)))
      (is (nil? (:active-type s3)))
      (is (= #{"work"} (:active-tags s3)))
      (is (nil? (:active-type s4)))
      (is (empty? (:active-tags s4))))))

(deftest theme-selection-and-settings-sheet-sync-test
  (testing "selecting a theme updates state, saves local prefs, syncs to Google Sheet Settings, and restores on sheet load"
    (let [s0 (assoc (actions/initial-state {:today "2027-01-01" :client-id "cid-1"})
                    :storage-mode :google
                    :auth-status :ready
                    :access-token "tok"
                    :spreadsheet-id "sheet-1"
                    :sync-status :synced)
          {s1 :state eff1 :effects} (actions/plan-action s0 [:ui/set-theme "terminal"])
          {s2 :state} (actions/plan-action s0 [:sheet/loaded {:spreadsheet-id "sheet-1"
                                                              :sheet-title "Entries"
                                                              :entries []
                                                              :settings {"theme" {:value "roots" :updated-at "2027-01-01T12:00:00Z"}}}])
          {s3 :state} (actions/plan-action s0 [:ui/set-theme "invalid-theme"])]
      (is (= "air" (:theme s0)))
      (is (= "terminal" (:theme s1)))
      (is (= "terminal" (get-in (:sheet-settings s1) ["theme" :value])))
      (is (some #(= [:effect/sync-settings] %) eff1))
      (is (some #(= :effect/save-prefs (first %)) eff1))
      (is (= "roots" (:theme s2)))
      (is (= "air" (:theme s3))))))

(deftest aspirational-hover-leave-panel-closes-details-test
  (testing "hovering off the aspirational panel closes idea detail views and flushes pending edits"
    (let [i1 (model/make-idea {:id "i1" :text "Build kayak" :size :xl :order 0})
          s0 (assoc (base-state)
                    :ideas [i1]
                    :editing-idea-id "i1"
                    :editing-idea-pinned? true
                    :open-dropdown :idea-tags
                    :ideas-dirty? true)
          {s1 :state eff1 :effects} (actions/plan-action s0 [:idea/hover-leave-panel])
          ;; On Android touch mode, mouseleave does not dismiss
          {s-android :state} (actions/plan-action (assoc s0 :android-mode? true) [:idea/hover-leave-panel])]
      (is (nil? (:editing-idea-id s1)))
      (is (false? (:editing-idea-pinned? s1)))
      (is (nil? (:open-dropdown s1)))
      (is (false? (:ideas-dirty? s1)))
      (is (some #(= [:effect/sync-ideas {:immediate? true}] %) eff1))
      (is (= "i1" (:editing-idea-id s-android))))))
