(ns lifestream.ui-test
  (:require [clojure.test :refer [deftest is testing]]
            [lifestream.actions :as actions]
            [lifestream.model :as model]
            [lifestream.ui :as ui]))

(defn- hiccup-nodes [tree]
  (tree-seq sequential?
            (fn [node]
              (if (and (vector? node) (keyword? (first node)))
                (let [children (if (map? (second node)) (subvec node 2) (subvec node 1))]
                  (mapcat (fn [c] (if (and (sequential? c) (not (vector? c))) c [c])) children))
                node))
            tree))

(defn- find-nodes [tree pred]
  (filter (fn [n] (and (vector? n) (keyword? (first n)) (pred n)))
          (hiccup-nodes tree)))

(defn- node-attrs [node]
  (if (map? (second node)) (second node) {}))

(deftest auth-view-renders-google-sign-in-test
  (let [tree (ui/root-view (actions/initial-state {:today "2026-12-01"}))
        google-btns (find-nodes tree #(= :button.btn.btn-google (first %)))]
    (is (= 1 (count google-btns)))))

(deftest schedule-view-renders-today-tasks-and-hide-completed-test
  (let [st (assoc (actions/initial-state {:today "2026-12-01"})
                  :storage-mode :demo
                  :auth-status :ready
                  :window-before 1
                  :window-after 1
                  :entries [(model/make-entry {:id "e1" :type :event :date "2026-12-01" :time "14:00" :text "Meet Alice"})
                            (model/make-entry {:id "t1" :type :task :date "2026-12-01" :order 0 :text "Done task" :completed true})
                            (model/make-entry {:id "t2" :type :task :date "2026-12-01" :order 1 :text "Open task" :completed false})
                            (model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 0 :text "Great day"})])
        tree (ui/root-view st)
        checkboxes (find-nodes tree #(= :input.task-checkbox (first %)))
        today-sections (find-nodes tree #(and (= :section.day-row (first %))
                                              (= "2026-12-01" (:data-date (node-attrs %)))))]
    (is (= 2 (count checkboxes)))
    (is (= 1 (count today-sections)))
    (is (= [[:dom/register-today-node :dom/node]]
           (:replicant/on-mount (node-attrs (first today-sections)))))

    (testing "hide-completed? removes completed task checkbox from feed"
      (let [hidden-tree (ui/root-view (assoc st :hide-completed? true))
            hidden-checkboxes (find-nodes hidden-tree #(= :input.task-checkbox (first %)))]
        (is (= 1 (count hidden-checkboxes)))))))

(deftest hovered-entry-keeps-compact-size-with-inline-textarea-and-side-panel-test
  (let [st (assoc (actions/initial-state {:today "2026-12-01"})
                  :storage-mode :demo
                  :auth-status :ready
                  :editing-id "o1"
                  :window-before 0
                  :window-after 0
                  :entries [(model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 0 :text "Hello"})])
        tree (ui/root-view st)
        cards (find-nodes tree #(= :div.entry-card.is-compact (first %)))
        textareas (find-nodes tree #(= :textarea.inline-entry-textarea (first %)))
        side-panels (find-nodes tree #(= :div.entry-side-panel (first %)))
        delete-btns (find-nodes (first side-panels) #(= :button.btn.btn-danger-ghost.btn-sm (first %)))
        dragging-tree (ui/root-view (assoc st :dragging-id "o1"))]
    (is (= 1 (count cards)))
    (is (some #(= "is-editing" %) (:class (node-attrs (first cards)))))
    (is (= "true" (:draggable (node-attrs (first cards)))))
    (is (= 1 (count textareas)))
    (is (= [[:dom/focus-end :dom/node]]
           (:replicant/on-mount (node-attrs (first textareas)))))
    (is (= 1 (count (find-nodes tree #(= :div.entry-text.is-sizer (first %))))))
    (is (= "Hello" (last (first (find-nodes tree #(= :div.entry-text.is-sizer (first %)))))))
    (is (= 1 (count side-panels)))
    (is (= 1 (count delete-btns)))
    (is (= 0 (count (find-nodes dragging-tree #(= :div.entry-side-panel (first %))))))))

(deftest all-compact-entries-draggable-and-day-drop-target-test
  (let [st (assoc (actions/initial-state {:today "2026-12-01"})
                  :storage-mode :demo
                  :auth-status :ready
                  :window-before 0
                  :window-after 1
                  :dragging-id "e1"
                  :drag-over-date "2026-12-02"
                  :entries [(model/make-entry {:id "e1" :type :event :date "2026-12-01" :time "14:00" :text "Meet Alice"})
                            (model/make-entry {:id "t1" :type :task :date "2026-12-01" :order 0 :text "Do laundry"})
                            (model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 0 :text "Sunny"})])
        tree (ui/root-view st)
        cards (find-nodes tree #(= :div.entry-card.is-compact (first %)))
        banners (find-nodes tree #(= :div.drop-day-banner (first %)))]
    (is (= 3 (count cards)))
    (is (every? #(= "true" (:draggable (node-attrs %))) cards))
    (is (= 1 (count banners)))))

(deftest android-mode-renders-settings-button-and-touch-class-test
  (let [demo-st (assoc (actions/initial-state {:today "2026-12-01" :android-mode? true})
                       :storage-mode :demo
                       :auth-status :ready
                       :window-before 0
                       :window-after 0)
        google-st (assoc demo-st :storage-mode :google)
        demo-tree (ui/root-view demo-st)
        google-tree (ui/root-view google-st)]
    (is (some #(= "is-android-app" %) (:class (node-attrs demo-tree))))
    (is (= 1 (count (find-nodes demo-tree #(= :button.icon-btn.btn-android-settings (first %))))))
    (is (= 1 (count (find-nodes google-tree #(= :button.icon-btn.btn-android-settings (first %))))))))

(deftest tags-no-hash-prefix-and-custom-color-test
  (let [st (assoc (actions/initial-state {:today "2026-12-01" :tag-colors {"work" :purple}})
                  :storage-mode :demo
                  :auth-status :ready
                  :window-before 0
                  :window-after 0
                  :entries [(model/make-entry {:id "e1" :type :event :date "2026-12-01" :time "10:00"
                                               :tags ["work"] :recurrence "days:mon,tue,thu" :text "Sync"})])
        tree (ui/root-view st)
        tag-chips (find-nodes tree #(= :button.tag-chip (first %)))]
    (is (= 1 (count tag-chips)))
    (is (= "work" (last (first tag-chips))))
    (is (some #(= "tag-color-purple" %) (:class (node-attrs (first tag-chips)))))))

(deftest weekday-picker-shown-for-recurring-events-and-tasks-not-observations-test
  (let [base (assoc (actions/initial-state {:today "2026-12-01"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0)
        ev-st (assoc base
                     :editing-id "e1"
                     :open-dropdown :entry-repeat
                     :entries [(model/make-entry {:id "e1" :type :event :date "2026-12-01"
                                                  :recurrence "days:mon,thu" :text "Standup"})])
        obs-st (assoc base
                      :editing-id "o1"
                      :entries [(model/make-entry {:id "o1" :type :observation :date "2026-12-01"
                                                   :text "Just a note"})])
        ev-tree (ui/root-view ev-st)
        selected-items (find-nodes ev-tree #(and (= :button.hover-menu-item (first %))
                                                 (= "true" (:aria-checked (node-attrs %)))))]
    (is (= 1 (count (find-nodes ev-tree #(= :div.weekday-picker (first %))))))
    (is (= ["custom-days"] (mapv #(:replicant/key (node-attrs %)) selected-items)))
    (is (= 0 (count (find-nodes (ui/root-view obs-st) #(= :div.hover-dropdown.recurrence-dropdown (first %))))))))

(deftest gtasks-preview-repeat-select-renders-full-labels-test
  (let [st (assoc (actions/initial-state {:today "2026-12-01"})
                  :storage-mode :demo
                  :auth-status :ready
                  :window-before 0
                  :window-after 0
                  :tasks-import {:status :preview
                                 :list-name "Reminders"
                                 :completed-scanned 0
                                 :preview-items [{:id "gtask-1"
                                                  :entry (model/make-entry {:id "gtask-1" :type :task :date "2026-12-01" :text "Water plants"})
                                                  :selected? true
                                                  :already-imported? false
                                                  :auto-detected? false
                                                  :recurrence "weekly"
                                                  :recurrence-modified? false}]})
        tree (ui/root-view st)
        selects (find-nodes tree #(= :select.meta-input.gtasks-repeat-select (first %)))
        options (find-nodes (first selects) #(= :option (first %)))]
    (is (= 1 (count selects)))
    (is (= ["" "daily" "weekdays" "weekly" "custom-days" "monthly" "yearly" "custom"]
           (mapv #(:value (node-attrs %)) options)))
    (is (= ["Does not repeat" "Daily" "Weekdays" "Weekly" "Specific days…" "Monthly" "Yearly" "Custom…"]
           (mapv last options)))))

(deftest gtasks-takeout-link-and-list-picker-test
  (let [base (assoc (actions/initial-state {:today "2026-12-01"})
                    :storage-mode :google
                    :auth-status :ready
                    :window-before 0
                    :window-after 0)
        ready-tree (ui/root-view (assoc base :tasks-import {:status :ready
                                                            :lists [{:id "l1" :title "Reminders"}]
                                                            :selected-list-id "l1"}))
        takeout-links (find-nodes ready-tree #(= "https://takeout.google.com/settings/takeout/custom/tasks"
                                                 (:href (node-attrs %))))
        picker-tree (ui/root-view (assoc base :tasks-import {:status :takeout-lists
                                                             :takeout-file-name "Tasks.json"
                                                             :takeout-lists [{:id "l1" :title "Reminders" :items [{:id "a" :status "needsAction"}]}
                                                                             {:id "l2" :title "Shopping" :items [{:id "b" :status "needsAction"}]}]
                                                             :takeout-selected-ids #{"l1"}}))
        list-rows (find-nodes picker-tree #(= :label.gtasks-takeout-list-row (first %)))]
    (is (>= (count takeout-links) 1))
    (is (= 2 (count list-rows)))))

(deftest gcal-import-modal-and-header-overflow-menu-test
  (let [st (assoc (actions/initial-state {:today "2026-12-01"})
                  :storage-mode :google
                  :auth-status :ready
                  :access-token "tok"
                  :spreadsheet-id "sheet-1"
                  :open-dropdown :header-more
                  :window-before 0
                  :window-after 0
                  :calendar-import {:status :preview
                                    :calendar-name "Work"
                                    :preview-items [{:id "gcal-1"
                                                     :entry (model/make-entry {:id "gcal-1" :type :event :date "2026-12-03" :time "10:00" :recurrence "weekly" :text "Standup"})
                                                     :selected? true
                                                     :already-imported? false
                                                     :auto-detected? true
                                                     :recurrence "weekly"
                                                     :recurrence-modified? false}]})
        tree (ui/root-view st)
        header-left (first (find-nodes tree #(= :div.header-left (first %))))
        sync-pills-in-left (find-nodes header-left #(= :span.sync-pill.is-synced (first %)))
        more-menu (first (find-nodes tree #(= :div.hover-dropdown-menu.header-more-menu (first %))))
        cal-items (find-nodes more-menu #(= "Import from Google Calendar" (:aria-label (node-attrs %))))
        tasks-items (find-nodes more-menu #(= "Import from Google Tasks" (:aria-label (node-attrs %))))
        dialogs (find-nodes tree #(and (= :div.modal-dialog.gtasks-dialog (first %))
                                       (= "Import from Google Calendar" (:aria-label (node-attrs %)))))]
    (is (= 1 (count sync-pills-in-left)))
    (is (= 1 (count cal-items)))
    (is (= 1 (count tasks-items)))
    (is (= 1 (count dialogs)))))

(deftest overdue-section-renders-before-today-and-keeps-past-day-entry-test
  (let [st (assoc (actions/initial-state {:today "2026-12-08"})
                  :storage-mode :demo
                  :auth-status :ready
                  :window-before 2
                  :window-after 1
                  :entries [(model/make-entry {:id "t-old" :type :task :date "2026-12-06" :text "Return headphones" :completed false})
                            (model/make-entry {:id "t-done" :type :task :date "2026-12-07" :text "Done yesterday" :completed true})
                            (model/make-entry {:id "t-today" :type :task :date "2026-12-08" :text "Today task" :completed false})])
        tree (ui/root-view st)
        feed (first (find-nodes tree #(= :div.schedule-feed (first %))))
        ;; Flatten direct children of .schedule-feed (for loops return seqs)
        feed-children (mapcat #(if (and (sequential? %) (not (vector? %))) % [%]) (subvec feed 1))
        feed-tags (keep #(when (vector? %) [(:replicant/key (node-attrs %)) (first %)]) feed-children)
        overdue-idx (.indexOf (vec (map first feed-tags)) "overdue-section")
        today-idx (.indexOf (vec (map first feed-tags)) "2026-12-08")
        overdue-cards (find-nodes tree #(and (= :div.entry-card.is-compact (first %))
                                             (some #{"is-overdue"} (:class (node-attrs %)))))
        all-checkboxes (find-nodes tree #(= :input.task-checkbox (first %)))
        no-overdue-tree (ui/root-view (assoc st :entries [(model/make-entry {:id "t-today" :type :task :date "2026-12-08" :text "Today task"})]))]
    ;; Overdue section sits immediately before Today
    (is (pos? overdue-idx))
    (is (= (inc overdue-idx) today-idx))
    ;; 1 overdue card in the overdue section, AND t-old also stays on 2026-12-06 (3 tasks + 1 overdue copy = 4 checkboxes)
    (is (= 1 (count overdue-cards)))
    (is (= 4 (count all-checkboxes)))
    ;; No overdue section when there are no uncompleted past tasks
    (is (= 0 (count (find-nodes no-overdue-tree #(= :div.overdue-block (first %))))))))

(deftest aspirational-panel-renders-size-styled-cards-and-mobile-switcher-test
  (let [st (assoc (actions/initial-state {:today "2026-12-08"})
                  :storage-mode :demo
                  :auth-status :ready
                  :window-before 0
                  :window-after 0
                  :ideas [(model/make-idea {:id "i-xl" :text "Build kayak" :size :xl :order 0})
                          (model/make-idea {:id "i-sm" :text "Sort photos" :size :small :order 1})])
        tree (ui/root-view st)
        panel (find-nodes tree #(= :aside.ideas-panel (first %)))
        cards (find-nodes tree #(= :div.idea-card (first %)))
        xl-badges (find-nodes tree #(and (= :span.idea-size-badge (first %))
                                         (= "XL" (last %))))
        tabs (find-nodes tree #(= :button.mobile-pane-tab (first %)))]
    (is (= 1 (count panel)))
    (is (= 2 (count cards)))
    (is (some #(= "size-xl" %) (:class (node-attrs (first cards)))))
    (is (some #(= "size-small" %) (:class (node-attrs (second cards)))))
    (is (= 1 (count xl-badges)))
    (is (= 2 (count tabs)))))

(deftest read-only-banner-and-complete-end-series-button-test
  (let [disconnected (assoc (actions/initial-state {:today "2026-12-14"})
                            :storage-mode :google
                            :auth-status :ready
                            :token-expired? true
                            :spreadsheet-id "sheet-1"
                            :window-before 0
                            :window-after 0
                            :entries [(model/make-entry {:id "t1" :type :task :date "2026-12-14" :text "Check"})])
        ro-tree (ui/root-view disconnected)
        rec-editing (assoc (actions/initial-state {:today "2026-12-14"})
                           :storage-mode :demo
                           :auth-status :ready
                           :editing-id "r1"
                           :window-before 0
                           :window-after 0
                           :entries [(model/make-entry {:id "r1" :type :task :date "2026-12-14" :recurrence "daily" :text "Meds"})])
        rec-tree (ui/root-view rec-editing)
        ev-editing (assoc rec-editing
                          :entries [(model/make-entry {:id "r1" :type :event :date "2026-12-14" :recurrence "daily" :text "Sync"})])
        ev-tree (ui/root-view ev-editing)]
    (is (= 1 (count (find-nodes ro-tree #(= :div.read-only-banner (first %))))))
    ;; Editing remains enabled when disconnected (changes queue locally and merge on reconnect)
    (is (every? #(not (:disabled (node-attrs %)))
                (find-nodes ro-tree #(= :input.task-checkbox (first %)))))
    (is (= 1 (count (find-nodes ro-tree #(= :div.day-quick-add (first %))))))
    ;; Recurring task shows "Complete & stop future" button; recurring event does not
    (is (= 1 (count (find-nodes rec-tree #(= :button.btn.btn-secondary.btn-sm.btn-end-series (first %))))))
    (is (= 0 (count (find-nodes ev-tree #(= :button.btn.btn-secondary.btn-sm.btn-end-series (first %))))))))

(deftest aspirational-panel-collapsible-and-left-position-ui-test
  (let [base (assoc (actions/initial-state {:today "2026-12-15"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0
                    :ideas [(model/make-idea {:id "i1" :text "Kayak" :size :xl :order 0})])
        expanded-left (assoc base :ideas-panel-position :left :ideas-panel-collapsed? false)
        collapsed-left (assoc base :ideas-panel-position :left :ideas-panel-collapsed? true)
        exp-tree (ui/root-view expanded-left)
        col-tree (ui/root-view collapsed-left)
        exp-track (first (find-nodes exp-tree #(= :div.workspace-track (first %))))
        col-track (first (find-nodes col-tree #(= :div.workspace-track (first %))))]
    (is (some #(= "is-ideas-left" %) (:class (node-attrs exp-track))))
    (is (= 1 (count (find-nodes exp-tree #(= :button.icon-btn.ideas-pos-btn (first %))))))
    (is (= 1 (count (find-nodes exp-tree #(= :button.icon-btn.ideas-collapse-btn (first %))))))
    (is (= 0 (count (find-nodes exp-tree #(= :div.ideas-collapsed-rail (first %))))))
    (is (some #(= "is-ideas-left" %) (:class (node-attrs col-track))))
    (is (some #(= "is-ideas-collapsed" %) (:class (node-attrs col-track))))
    (is (= 1 (count (find-nodes col-tree #(= :div.ideas-collapsed-rail (first %))))))
    (is (= 0 (count (find-nodes col-tree #(= :div.idea-card (first %))))))))

(deftest entry-side-panel-avoids-aspirational-and-preserves-layout-test
  (let [obs1 (model/make-entry {:id "o1" :type :observation :date "2026-12-15" :order 0 :text "First note"})
        obs2 (model/make-entry {:id "o2" :type :observation :date "2026-12-15" :order 1 :text "Second note"})
        base (assoc (actions/initial-state {:today "2026-12-15"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0
                    :editing-id "o1"
                    :entries [obs1 obs2])
        right-ideas-tree (ui/root-view (assoc base :ideas-panel-position :right))
        left-ideas-tree (ui/root-view (assoc base :ideas-panel-position :left))
        bridge-when-ideas-right (first (find-nodes right-ideas-tree #(= :div.entry-side-panel-bridge (first %))))
        bridge-when-ideas-left (first (find-nodes left-ideas-tree #(= :div.entry-side-panel-bridge (first %))))
        sizers (find-nodes right-ideas-tree #(= :div.entry-text-stack (first %)))
        actions-nodes (find-nodes right-ideas-tree #(= :div.entry-actions (first %)))]
    ;; Side panel opens on the opposite side of the Aspirational list
    (is (= "is-side-left" (:class (node-attrs bridge-when-ideas-right))))
    (is (= "is-side-right" (:class (node-attrs bridge-when-ideas-left))))
    ;; Inline edit uses CSS Grid sizer and keeps multi-obs .entry-actions mounted (hidden) for 0px shift
    (is (= 1 (count sizers)))
    (is (= 2 (count actions-nodes)))
    (is (= "is-hidden-while-editing" (:class (node-attrs (first actions-nodes)))))))

(deftest habit-stack-panel-collapsed-default-and-sentence-rendering-test
  (let [h (model/make-habit {:id "h1" :timing "before" :trigger "pour coffee" :actions ["drink water" "stretch"] :order 0})
        base (assoc (actions/initial-state {:today "2026-12-18"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0
                    :habits [h])
        default-tree (ui/root-view base)
        expanded-tree (ui/root-view (assoc base :habits-panel-collapsed? false))
        editing-tree (ui/root-view (assoc base :habits-panel-collapsed? false :editing-habit-id "h1"))
        composer-tree (ui/root-view (assoc base :habits-panel-collapsed? false :habits [] :habit-composer {:timing "after" :trigger "" :actions [""]}))
        empty-tree (ui/root-view (assoc base :habits-panel-collapsed? false :habits []))
        both-col-tree (ui/root-view (assoc base :ideas-panel-collapsed? true :habits-panel-collapsed? true))
        phrases (map last (find-nodes expanded-tree #(= :span.habit-phrase (first %))))]
    ;; Collapsed by default as bottom bar inside .side-panels-column
    (is (= 1 (count (find-nodes default-tree #(= :div.side-panels-column (first %))))))
    (is (= 1 (count (find-nodes default-tree #(= :div.habits-collapsed-bar (first %))))))
    (is (= 0 (count (find-nodes default-tree #(= :div.habit-card (first %))))))
    ;; Expanded shows "Before I <trigger>, I should <step>, <step>"
    (is (= 1 (count (find-nodes expanded-tree #(= :div.habit-card (first %))))))
    (is (= ["Before I " ", I should "] (vec phrases)))
    (is (= 1 (count (find-nodes expanded-tree #(= :span.habit-blank.habit-trigger (first %))))))
    (is (= 2 (count (find-nodes expanded-tree #(= :span.habit-blank.habit-step (first %))))))
    ;; Editing and composer both render the After/Before dropdown
    (is (= 1 (count (find-nodes editing-tree #(= :select.meta-select.habit-timing-select (first %))))))
    (is (= 1 (count (find-nodes composer-tree #(= :select.meta-select.habit-timing-select (first %))))))
    ;; No "Chain habits together" empty helper text below
    (is (= 0 (count (find-nodes empty-tree #(= :div.habits-empty (first %))))))
    (is (= 0 (count (find-nodes composer-tree #(= :div.habits-empty (first %))))))
    ;; When both Aspirational and Habit Stack are collapsed, renders vertical rail
    (is (= 1 (count (find-nodes both-col-tree #(= :div.habits-collapsed-rail (first %))))))))

(deftest aspirational-done-button-and-collapsed-done-ideas-section-test
  (let [active (model/make-idea {:id "i-act" :text "Build kayak" :size :xl :order 0 :completed false})
        done (model/make-idea {:id "i-done" :text "Roast coffee" :size :small :order 1 :completed true})
        base (assoc (actions/initial-state {:today "2026-12-21"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0
                    :ideas [active done])
        collapsed-tree (ui/root-view (assoc base :editing-idea-id "i-act"))
        expanded-tree (ui/root-view (assoc base :done-ideas-expanded? true))
        done-btn (first (find-nodes collapsed-tree #(= :button.btn.btn-secondary.btn-sm.btn-idea-done (first %))))]
    ;; Editing card shows Done button wired to [:idea/toggle-done "i-act"]
    (is (some? done-btn))
    (is (= [[:event/stop-propagation] [:idea/toggle-done "i-act"]]
           (get-in (node-attrs done-btn) [:on :click])))
    ;; Active stack only shows the active idea; Done ideas section is collapsed by default
    (is (= 1 (count (find-nodes collapsed-tree #(= :div.idea-card (first %))))))
    (is (= 1 (count (find-nodes collapsed-tree #(= :button.done-ideas-toggle (first %))))))
    (is (= 0 (count (find-nodes collapsed-tree #(= :div.done-idea-card (first %))))))
    ;; Expanding Done ideas reveals the completed idea with a Restore button
    (is (= 1 (count (find-nodes expanded-tree #(= :div.done-idea-card (first %))))))
    (is (= 1 (count (find-nodes expanded-tree #(= :button.btn.btn-ghost.btn-xs.done-idea-restore-btn (first %))))))))

(deftest aspirational-icebox-section-and-buttons-test
  (let [active (model/make-idea {:id "i-act" :text "Build kayak" :size :xl :order 0 :iceboxed false})
        active2 (model/make-idea {:id "i-act2" :text "Paint mural" :size :small :order 1 :iceboxed false})
        iced (model/make-idea {:id "i-ice" :text "Learn pottery" :size :medium :order 2 :iceboxed true})
        base (assoc (actions/initial-state {:today "2026-12-26"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0
                    :ideas [active active2 iced])
        collapsed-tree (ui/root-view (assoc base :editing-idea-id "i-act"))
        android-tree (ui/root-view (assoc base :android-mode? true :editing-idea-id "i-act"))
        expanded-tree (ui/root-view (assoc base :icebox-ideas-expanded? true :editing-idea-id "i-ice"))
        move-btn (first (find-nodes collapsed-tree #(= :button.btn.btn-ghost.btn-sm.btn-idea-icebox (first %))))
        remove-btn (first (find-nodes expanded-tree #(= :button.btn.btn-ghost.btn-sm.btn-idea-icebox (first %))))]
    ;; Icebox section is collapsed by default, hiding iceboxed cards
    (is (= 1 (count (find-nodes collapsed-tree #(= :button.icebox-ideas-toggle (first %))))))
    (is (= 2 (count (find-nodes collapsed-tree #(= :div.idea-card (first %))))))
    ;; Desktop removes up/down reorder arrows on aspirational ideas; Android keeps them
    (is (= 0 (count (find-nodes collapsed-tree #(= :div.reorder-group (first %))))))
    (is (= 0 (count (find-nodes collapsed-tree #(= :div.entry-actions.idea-reorder-quick (first %))))))
    (is (= 1 (count (find-nodes android-tree #(= :div.reorder-group (first %))))))
    ;; Editing an active idea shows compact snowflake emoji button with "Move to icebox" label/tooltip
    (is (some? move-btn))
    (is (= "Move to icebox" (:aria-label (node-attrs move-btn))))
    (is (= "❄️" (last (last move-btn))))
    (is (= [[:event/stop-propagation] [:idea/toggle-icebox "i-act"]]
           (get-in (node-attrs move-btn) [:on :click])))
    ;; Expanding Icebox shows iceboxed card, and editing it shows "Remove from icebox" label/tooltip
    (is (= 3 (count (find-nodes expanded-tree #(= :div.idea-card (first %))))))
    (is (some? remove-btn))
    (is (= "Remove from icebox" (:aria-label (node-attrs remove-btn))))
    (is (= "❄️" (last (last remove-btn))))
    (is (= [[:event/stop-propagation] [:idea/toggle-icebox "i-ice"]]
           (get-in (node-attrs remove-btn) [:on :click])))))

(deftest type-filter-dropdown-and-stream-filtering-ui-test
  (let [entries [(model/make-entry {:id "e1" :type :event :date "2027-01-01" :time "10:00" :text "Standup"})
                 (model/make-entry {:id "t1" :type :task :date "2027-01-01" :text "Buy milk"})
                 (model/make-entry {:id "t-old" :type :task :date "2026-12-30" :text "Old task"})
                 (model/make-entry {:id "o1" :type :observation :date "2027-01-01" :text "Clear sky"})]
        base (assoc (actions/initial-state {:today "2027-01-01"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0
                    :entries entries)
        open-menu-tree (ui/root-view (assoc base :open-dropdown :type-filter))
        events-tree (ui/root-view (assoc base :active-type :event))
        tasks-tree (ui/root-view (assoc base :active-type :task))
        obs-tree (ui/root-view (assoc base :active-type :observation))]
    ;; Dropdown renders all 4 options (All, Events, Tasks, Observations)
    (is (= 1 (count (find-nodes open-menu-tree #(= :div.type-filter-menu (first %))))))
    (is (= 4 (count (find-nodes open-menu-tree #(= :button.tag-menu-item.type-filter-item (first %))))))
    ;; Filtering to Events renders only event cards, hides overdue tasks, and shows active filter chip
    (is (= 1 (count (find-nodes events-tree #(= :div.entry-card.is-compact (first %))))))
    (is (= 0 (count (find-nodes events-tree #(= :div.overdue-block (first %))))))
    (is (= 1 (count (find-nodes events-tree #(= :button.type-filter-chip (first %))))))
    ;; Filtering to Tasks shows task card + overdue block
    (is (= 1 (count (find-nodes tasks-tree #(= :div.overdue-block (first %))))))
    ;; Filtering to Observations renders only the observation card and hides overdue tasks
    (is (= 1 (count (find-nodes obs-tree #(= :div.entry-card.is-compact (first %))))))
    (is (= 0 (count (find-nodes obs-tree #(= :div.overdue-block (first %))))))))

(deftest aspirational-idea-hover-side-panel-and-checkboxes-test
  (let [idea (model/make-idea {:id "i1" :text "Build kayak" :size :xl :order 0})
        done-idea (model/make-idea {:id "i2" :text "Roast coffee" :size :small :order 1 :completed true})
        base (assoc (actions/initial-state {:today "2027-01-01"})
                    :storage-mode :demo
                    :auth-status :ready
                    :window-before 0
                    :window-after 0
                    :editing-idea-id "i1"
                    :done-ideas-expanded? true
                    :ideas [idea done-idea])
        right-panel-tree (ui/root-view (assoc base :ideas-panel-position :right))
        left-panel-tree (ui/root-view (assoc base :ideas-panel-position :left))
        ideas-panel (first (find-nodes right-panel-tree #(= :aside.ideas-panel (first %))))
        bridge-right (first (find-nodes right-panel-tree #(= :div.idea-side-panel-bridge (first %))))
        bridge-left (first (find-nodes left-panel-tree #(= :div.idea-side-panel-bridge (first %))))
        sizers (find-nodes right-panel-tree #(= :div.entry-text-stack.idea-text-stack (first %)))
        checkboxes (find-nodes right-panel-tree #(= :input.task-checkbox (first %)))]
    ;; Hovering off the Aspirational panel triggers :idea/hover-leave-panel
    (is (= [[:idea/hover-leave-panel]] (get-in (node-attrs ideas-panel) [:on :mouseleave])))
    ;; Detail panel floats on the inward side of the Aspirational panel (never inline drawer)
    (is (= 0 (count (find-nodes right-panel-tree #(= :div.idea-editor-drawer (first %))))))
    (is (= "is-side-left" (:class (node-attrs bridge-right))))
    (is (= "is-side-right" (:class (node-attrs bridge-left))))
    ;; Zero-shift CSS Grid sizer stack is rendered when editing
    (is (= 1 (count sizers)))
    ;; Both active idea and done idea render checkboxes wired to [:idea/toggle-done id]
    (is (= 2 (count checkboxes)))
    (is (= [[:event/stop-propagation] [:idea/toggle-done "i1"]]
           (get-in (node-attrs (first checkboxes)) [:on :change])))
    (is (false? (:checked (node-attrs (first checkboxes)))))
    (is (= [[:event/stop-propagation] [:idea/toggle-done "i2"]]
           (get-in (node-attrs (second checkboxes)) [:on :change])))
    (is (true? (:checked (node-attrs (second checkboxes)))))))

(deftest theme-picker-in-header-more-menu-and-data-theme-attr-test
  (let [st (assoc (actions/initial-state {:today "2027-01-01" :theme "terminal"})
                  :storage-mode :demo
                  :auth-status :ready
                  :open-dropdown :header-more
                  :window-before 0
                  :window-after 0)
        tree (ui/root-view st)
        shell (first (find-nodes tree #(= :div.app-shell (first %))))
        items (find-nodes tree #(= :button.hover-menu-item.theme-menu-item (first %)))
        selected (filter #(some #{"is-selected"} (let [c (:class (node-attrs %))] (if (coll? c) c [c]))) items)]
    (is (= "terminal" (:data-theme (node-attrs shell))))
    (is (= (count model/themes) (count items)))
    (is (= 1 (count selected)))
    (is (= "true" (:aria-checked (node-attrs (first selected)))))))
