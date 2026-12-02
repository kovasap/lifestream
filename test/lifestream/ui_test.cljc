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

(deftest expanded-entry-renders-autofocus-textarea-and-delete-test
  (let [st (assoc (actions/initial-state {:today "2026-12-01"})
                  :storage-mode :demo
                  :auth-status :ready
                  :editing-id "o1"
                  :window-before 0
                  :window-after 0
                  :entries [(model/make-entry {:id "o1" :type :observation :date "2026-12-01" :order 0 :text "Hello"})])
        tree (ui/root-view st)
        expanded (find-nodes tree #(= :div.entry-card.is-expanded (first %)))
        textareas (find-nodes tree #(= :textarea.editor-textarea (first %)))
        delete-btns (find-nodes tree #(= :button.btn.btn-danger-ghost.btn-sm (first %)))]
    (is (= 1 (count expanded)))
    (is (= 1 (count textareas)))
    (is (= [[:dom/focus-end :dom/node]]
           (:replicant/on-mount (node-attrs (first textareas)))))
    (is (= 1 (count delete-btns)))))
