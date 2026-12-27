(ns lifestream.actions
  (:require [clojure.string :as str]
            [lifestream.dates :as dates]
            [lifestream.model :as model]))

(defn initial-state
  ([] (initial-state {}))
  ([{:keys [today client-id hide-completed? ideas-panel-position ideas-panel-collapsed?
            habits-panel-collapsed? theme android-mode? offline? tag-mru tag-colors]}]
   {:today (or today (dates/today-iso))
    :android-mode? (boolean android-mode?)
    :offline? (boolean offline?)
    ;; Auth & storage
    :storage-mode nil           ;; nil | :google | :demo
    :auth-status :signed-out    ;; :signed-out | :signing-in | :loading-sheet | :ready
    :auth-error nil
    :google-client-id (or client-id "")
    :access-token nil
    :token-expires-at nil
    :token-expired? false
    :auth-popup-blocked? false
    :user-email nil
    :spreadsheet-id nil
    :sheet-title "Entries"
    :sheet-row-count 1
    :ideas-sheet-title "Aspirational"
    :ideas-row-count 1
    :habits-sheet-title "Habit Stacks"
    :habits-row-count 1
    :settings-sheet-title "Settings"
    :settings-row-count 1
    :sheet-settings {}
    :settings-dirty? false
    :sync-status :idle          ;; :idle | :saving | :synced | :error
    :sync-error nil
    :dirty? false
    :ideas-dirty? false
    :habits-dirty? false
    ;; Data
    :entries []
    :synced-entries nil
    :ideas []
    :synced-ideas nil
    :habits []
    :synced-habits nil
    ;; Feed view & filters
    :window-before 14
    :window-after 14
    :hide-completed? (boolean hide-completed?)
    :ideas-panel-position (model/normalize-ideas-panel-position ideas-panel-position)
    :ideas-panel-collapsed? (boolean ideas-panel-collapsed?)
    :icebox-ideas-expanded? false
    :done-ideas-expanded? false
    :habits-panel-collapsed? (if (some? habits-panel-collapsed?) (boolean habits-panel-collapsed?) true)
    :theme (model/normalize-theme theme)
    :active-type nil            ;; nil | :event | :task | :observation
    :active-tags #{}
    :tag-filter-open? false
    :tag-mru (or tag-mru {})
    :tag-colors (or tag-colors {})
    :color-picker-tag nil
    :active-mobile-pane :stream ;; :stream | :ideas (Android / mobile swipe panes)
    ;; Editing & creation
    :editing-id nil
    :editing-occ-key nil
    :editing-pinned? false
    :editing-idea-id nil
    :editing-idea-pinned? false
    :editing-habit-id nil
    :editing-habit-pinned? false
    :open-dropdown nil          ;; nil | :entry-repeat | :entry-tags | :composer-repeat | :composer-tags | :idea-tags | :idea-composer-tags
    :entry-tag-input ""
    :idea-tag-input ""
    :composer nil               ;; nil | {:date :type :time :text :tags :tag-input :recurrence :mode}
    :idea-composer nil          ;; nil | {:text :size :tags :tag-input}
    :habit-composer nil         ;; nil | {:timing :trigger :actions}
    ;; Drag & drop (cross-day move, within-day reordering, & cross-list Stream <-> Aspirational)
    :dragging-id nil
    :drag-over-id nil
    :drag-over-date nil
    :dragging-idea-id nil
    :drag-over-idea-id nil
    :drag-over-ideas-panel? false
    :dragging-habit-id nil
    :drag-over-habit-id nil
    ;; Ephemeral animations
    :animating-completed #{}    ;; set of occurrence-keys
    :animating-moved #{}        ;; set of entry ids
    ;; Google Tasks & Calendar import modals
    :tasks-import nil
    :calendar-import nil
    ;; Undo & notifications
    :last-deleted nil
    :last-deleted-idea nil
    :last-deleted-habit nil
    :last-ended-series nil
    :last-moved nil
    :last-moved-to-ideas nil
    :last-moved-to-stream nil
    :toast nil}))

(defn- close-open-editors [state]
  (assoc state
         :editing-id nil
         :editing-occ-key nil
         :editing-pinned? false
         :editing-idea-id nil
         :editing-idea-pinned? false
         :editing-habit-id nil
         :editing-habit-pinned? false
         :composer nil
         :idea-composer nil
         :habit-composer nil
         :open-dropdown nil
         :dragging-id nil
         :dragging-idea-id nil
         :dragging-habit-id nil
         :drag-over-id nil
         :drag-over-date nil
         :drag-over-idea-id nil
         :drag-over-ideas-panel? false
         :drag-over-habit-id nil))

(def ^:private read-only-blocked-actions
  #{:entry/hover-enter
    :entry/select
    :entry/pin-editor
    :entry/update-field
    :entry/set-recurrence-mode
    :entry/update-custom-recurrence
    :entry/toggle-recurrence-day
    :entry/add-tag
    :entry/tag-keydown
    :entry/remove-tag
    :entry/toggle-task
    :entry/complete-and-end-series
    :entry/delete
    :entry/move-observation
    :entry/move-to-ideas
    :entry/drag-start
    :entry/drag-over-day
    :entry/drop-on-day
    :entry/drag-over
    :entry/drop
    :composer/open
    :composer/open-top
    :composer/update-field
    :composer/set-recurrence-mode
    :composer/update-custom-recurrence
    :composer/toggle-recurrence-day
    :composer/add-tag
    :composer/tag-keydown
    :composer/remove-tag
    :composer/keydown
    :composer/submit
    :idea/open-composer
    :idea/composer-update
    :idea/composer-add-tag
    :idea/composer-tag-keydown
    :idea/composer-remove-tag
    :idea/composer-keydown
    :idea/composer-submit
    :idea/hover-enter
    :idea/select
    :idea/pin-editor
    :idea/update-field
    :idea/set-tag-input
    :idea/add-tag
    :idea/tag-keydown
    :idea/remove-tag
    :idea/toggle-done
    :idea/toggle-icebox
    :idea/delete
    :idea/move-direction
    :idea/move-to-stream
    :idea/drag-start
    :idea/drag-over
    :idea/drop
    :ideas/drag-over-panel
    :ideas/drop-on-panel
    :habit/open-composer
    :habit/composer-update-timing
    :habit/composer-update-trigger
    :habit/composer-update-action
    :habit/composer-add-action
    :habit/composer-remove-action
    :habit/composer-keydown
    :habit/composer-submit
    :habit/hover-enter
    :habit/select
    :habit/pin-editor
    :habit/update-timing
    :habit/update-trigger
    :habit/update-action
    :habit/add-action
    :habit/remove-action
    :habit/delete
    :habit/move-direction
    :habit/drag-start
    :habit/drag-over
    :habit/drop
    :ui/undo-delete
    :ui/undo-delete-idea
    :ui/undo-delete-habit
    :ui/undo-complete-task
    :ui/undo-end-series
    :ui/undo-move
    :ui/undo-move-to-ideas
    :ui/undo-move-to-stream
    :gtasks/open
    :gtasks/confirm-import
    :gcal/open
    :gcal/confirm-import})

(defn- unsynced-entries? [state]
  (or (boolean (:dirty? state))
      (and (some? (:synced-entries state))
           (not= (:entries state) (:synced-entries state)))))

(defn- unsynced-ideas? [state]
  (or (boolean (:ideas-dirty? state))
      (and (some? (:synced-ideas state))
           (not= (:ideas state) (:synced-ideas state)))))

(defn- unsynced-habits? [state]
  (or (boolean (:habits-dirty? state))
      (and (some? (:synced-habits state))
           (not= (:habits state) (:synced-habits state)))))

(defn- flush-dirty-effects [state]
  (cond-> []
    (:dirty? state) (conj [:effect/sync-entries {:immediate? true}])
    (:ideas-dirty? state) (conj [:effect/sync-ideas {:immediate? true}])
    (:habits-dirty? state) (conj [:effect/sync-habits {:immediate? true}])))

(defn- apply-panel-pref [state {:keys [position ideas-collapsed? habits-collapsed? theme]} now]
  (let [next-pos (if (some? position)
                   (model/normalize-ideas-panel-position position)
                   (:ideas-panel-position state))
        next-ideas-col (if (some? ideas-collapsed?)
                         (boolean ideas-collapsed?)
                         (boolean (:ideas-panel-collapsed? state)))
        next-habits-col (if (some? habits-collapsed?)
                          (boolean habits-collapsed?)
                          (boolean (:habits-panel-collapsed? state)))
        next-theme (if (some? theme)
                     (model/normalize-theme theme)
                     (model/normalize-theme (:theme state)))
        existing-settings (or (:sheet-settings state) {})
        next-settings (cond-> existing-settings
                        (or (some? position) (not (contains? existing-settings "ideas_panel_position")))
                        (assoc "ideas_panel_position" {:value (name next-pos) :updated-at now})
                        (or (some? ideas-collapsed?) (not (contains? existing-settings "ideas_panel_collapsed")))
                        (assoc "ideas_panel_collapsed" {:value (if next-ideas-col "true" "false") :updated-at now})
                        (or (some? habits-collapsed?) (not (contains? existing-settings "habits_panel_collapsed")))
                        (assoc "habits_panel_collapsed" {:value (if next-habits-col "true" "false") :updated-at now})
                        (or (some? theme) (not (contains? existing-settings "theme")))
                        (assoc "theme" {:value next-theme :updated-at now}))
        google-mode? (= (:storage-mode state) :google)
        can-sync-sheet? (and google-mode?
                             (not (model/read-only? state)))]
    {:state (assoc state
                   :ideas-panel-position next-pos
                   :ideas-panel-collapsed? next-ideas-col
                   :habits-panel-collapsed? next-habits-col
                   :theme next-theme
                   :sheet-settings next-settings
                   :settings-dirty? (if google-mode? true (:settings-dirty? state)))
     :effects (cond-> [[:effect/save-prefs {:ideas-panel-position next-pos
                                            :ideas-panel-collapsed? next-ideas-col
                                            :habits-panel-collapsed? next-habits-col
                                            :theme next-theme}]]
                google-mode? (conj [:effect/save-session {:sheet-settings next-settings
                                                          :settings-dirty? true}])
                can-sync-sheet? (conj [:effect/sync-settings]))}))

(defn- bump-tag-mru [state tag now]
  (let [next-mru (assoc (or (:tag-mru state) {}) tag now)]
    [(assoc state :tag-mru next-mru)
     [:effect/save-tag-mru next-mru]]))

(defn- pick-default-task-list-id [lists]
  (or (some #(when (= "reminders" (str/lower-case (str/trim (or (:title %) "")))) (:id %)) lists)
      (:id (first lists))))

(defn- pick-default-calendar-id [calendars]
  (or (some #(when (:primary? %) (:id %)) calendars)
      (:id (first calendars))))

(defn- calendar-range->min-date [today range-key]
  (case range-key
    "upcoming" today
    "past-30d" (dates/add-days today -30)
    "past-year" (dates/add-days today -365)
    "all" nil
    today))

(defn- default-custom-recurrence [anchor-date]
  (let [wd (or (dates/weekday-key anchor-date) "mon")]
    (dates/format-custom-recurrence {:interval 2 :unit :weeks :days #{wd}})))

(defn- resolve-recurrence-mode [curr-rec mode anchor-date]
  (case mode
    "custom-days"
    (if (dates/custom-days-recurrence? curr-rec)
      curr-rec
      (dates/format-recurrence-days [(or (dates/weekday-key anchor-date) "mon")]))

    "custom"
    (if (dates/custom-recurrence? curr-rec)
      curr-rec
      (default-custom-recurrence anchor-date))

    (dates/normalize-recurrence mode)))

(defn- apply-custom-recurrence-edit [curr-rec anchor-date field val]
  (let [parsed-anchor (dates/parse-date anchor-date)
        anchor-day (or (:day parsed-anchor) 1)
        anchor-wd (or (dates/weekday-key anchor-date) "mon")
        anchor-nth (min 4 (inc (quot (dec anchor-day) 7)))
        base (or (dates/parse-custom-recurrence curr-rec)
                 {:interval 2 :unit :weeks :days #{anchor-wd}})
        next-map
        (case field
          :interval
          (let [n (min 99 (max 1 (or (dates/parse-int (str val)) (:interval base) 2)))]
            (assoc base :interval n))

          :unit
          (let [u (keyword val)]
            (case u
              :days {:interval (max 2 (:interval base)) :unit :days}
              :weeks {:interval (max 2 (:interval base))
                      :unit :weeks
                      :days (if (seq (:days base)) (:days base) #{anchor-wd})}
              :months {:interval (max 1 (:interval base))
                       :unit :months
                       :month-mode :day-of-month
                       :day anchor-day}
              :years {:interval (max 2 (:interval base)) :unit :years}
              base))

          :toggle-day
          (let [curr-days (set (:days base))
                next-days (if (contains? curr-days val)
                            (if (> (count curr-days) 1) (disj curr-days val) curr-days)
                            (conj curr-days val))]
            (assoc base :days next-days))

          :month-mode
          (let [mm (keyword val)]
            (if (= mm :nth-weekday)
              (assoc base :month-mode :nth-weekday
                     :nth (or (:nth base) anchor-nth)
                     :weekday (or (:weekday base) anchor-wd))
              (assoc base :month-mode :day-of-month
                     :day (or (:day base) anchor-day))))

          :day
          (let [d (min 31 (max 1 (or (dates/parse-int (str val)) anchor-day)))]
            (assoc base :month-mode :day-of-month :day d))

          :nth
          (let [n (or (dates/parse-int (str val)) 1)]
            (assoc base :month-mode :nth-weekday :nth n :weekday (or (:weekday base) anchor-wd)))

          :weekday
          (assoc base :month-mode :nth-weekday :nth (or (:nth base) anchor-nth) :weekday (str val))

          base)]
    (dates/format-custom-recurrence next-map)))

(declare plan-action)

(defn- plan-idea-action [state action-type args now]
  (case action-type
    :idea/open-composer
    {:state (assoc state
                   :editing-id nil
                   :editing-occ-key nil
                   :editing-pinned? false
                   :editing-idea-id nil
                   :editing-idea-pinned? false
                   :composer nil
                   :tag-filter-open? false
                   :open-dropdown nil
                   :active-mobile-pane :ideas
                   :dirty? false
                   :ideas-dirty? false
                   :idea-composer {:text ""
                                   :size :medium
                                   :tags (vec (:active-tags state))
                                   :tag-input ""})
     :effects (flush-dirty-effects state)}

    :idea/composer-update
    (let [[field value] args]
      (if-not (:idea-composer state)
        {:state state :effects []}
        (let [next-c (case field
                       :text (assoc (:idea-composer state) :text (or value ""))
                       :size (assoc (:idea-composer state) :size (model/normalize-idea-size value))
                       :tag-input (assoc (:idea-composer state) :tag-input (or value ""))
                       (:idea-composer state))]
          {:state (assoc state :idea-composer next-c)
           :effects []})))

    :idea/composer-add-tag
    (let [[raw-tag] args
          tag (model/normalize-tag raw-tag)]
      (if (and (:idea-composer state) tag)
        (let [next-colors (model/assign-tag-color-if-new (concat (:entries state) (:ideas state)) (:tag-colors state) tag)
              colors-changed? (not= next-colors (:tag-colors state))
              [next-state mru-eff] (bump-tag-mru state tag now)]
          {:state (-> next-state
                      (assoc :tag-colors next-colors :open-dropdown nil)
                      (update-in [:idea-composer :tags] #(model/normalize-tags (conj (or % []) tag)))
                      (assoc-in [:idea-composer :tag-input] ""))
           :effects (cond-> [mru-eff]
                      colors-changed? (conj [:effect/save-tag-colors next-colors]))})
        {:state (cond-> state (:idea-composer state) (assoc-in [:idea-composer :tag-input] ""))
         :effects []}))

    :idea/composer-tag-keydown
    (let [[key] args]
      (if (= key "Enter")
        (plan-action state [:idea/composer-add-tag (get-in state [:idea-composer :tag-input])])
        {:state state :effects []}))

    :idea/composer-remove-tag
    (let [[tag] args]
      (if-not (:idea-composer state)
        {:state state :effects []}
        {:state (update-in state [:idea-composer :tags] (fn [ts] (vec (remove #(= % tag) ts))))
         :effects []}))

    :idea/composer-keydown
    (let [[key meta-or-ctrl? shift?] args]
      (cond
        (= key "Escape")
        (plan-action state [:idea/composer-cancel])

        (and (= key "Enter") (or meta-or-ctrl? (not shift?)))
        (plan-action state [:idea/composer-submit])

        :else
        {:state state :effects []}))

    :idea/composer-submit
    (let [{:keys [text size tags]} (:idea-composer state)]
      (if (or (nil? (:idea-composer state)) (str/blank? text))
        {:state state :effects []}
        (let [clean-tags (model/normalize-tags tags)
              ord (model/next-idea-order (:ideas state))
              idea (model/make-idea {:text (str/trim text)
                                     :size size
                                     :tags clean-tags
                                     :order ord
                                     :created-at now
                                     :updated-at now})
              next-mru (reduce (fn [m tg] (assoc m tg now)) (or (:tag-mru state) {}) clean-tags)]
          {:state (assoc state
                         :ideas (model/sort-ideas (conj (:ideas state) idea))
                         :tag-mru next-mru
                         :idea-composer nil)
           :effects (cond-> [[:effect/sync-ideas {:immediate? true}]]
                      (seq clean-tags) (conj [:effect/save-tag-mru next-mru]))})))

    :idea/composer-cancel
    {:state (assoc state :idea-composer nil)
     :effects []}

    :idea/hover-enter
    (let [[id] args]
      (cond
        (or (:editing-pinned? state)
            (:editing-idea-pinned? state)
            (some? (:dragging-id state))
            (some? (:dragging-idea-id state))
            (some? (:composer state))
            (some? (:idea-composer state))
            (:android-mode? state))
        {:state state :effects []}

        (and (= (:editing-idea-id state) id) (nil? (:editing-id state)))
        {:state state :effects []}

        :else
        {:state (assoc state
                       :editing-idea-id id
                       :editing-idea-pinned? false
                       :editing-id nil
                       :editing-occ-key nil
                       :editing-pinned? false
                       :open-dropdown nil
                       :entry-tag-input ""
                       :idea-tag-input ""
                       :tag-filter-open? false
                       :dirty? false
                       :ideas-dirty? false)
         :effects (flush-dirty-effects state)}))

    :idea/select
    (let [[id] args
          pin? (boolean (:android-mode? state))]
      (if (and (= (:editing-idea-id state) id) (nil? (:editing-id state)))
        {:state (assoc state :editing-idea-pinned? pin? :tag-filter-open? false :active-mobile-pane :ideas) :effects []}
        {:state (assoc state
                       :editing-idea-id id
                       :editing-idea-pinned? pin?
                       :editing-id nil
                       :editing-occ-key nil
                       :editing-pinned? false
                       :open-dropdown nil
                       :entry-tag-input ""
                       :idea-tag-input ""
                       :composer nil
                       :idea-composer nil
                       :tag-filter-open? false
                       :active-mobile-pane :ideas
                       :dirty? false
                       :ideas-dirty? false)
         :effects (flush-dirty-effects state)}))

    :idea/pin-editor
    {:state (assoc state :editing-idea-pinned? true)
     :effects []}

    :idea/unpin-editor
    {:state (assoc state :editing-idea-pinned? false)
     :effects []}

    :idea/hover-leave-panel
    (if (or (nil? (:editing-idea-id state))
            (some? (:dragging-idea-id state))
            (:android-mode? state))
      {:state state :effects []}
      {:state (assoc state
                     :editing-idea-id nil
                     :editing-idea-pinned? false
                     :idea-tag-input ""
                     :open-dropdown (when (not= (:open-dropdown state) :idea-tags)
                                      (:open-dropdown state))
                     :ideas-dirty? false)
       :effects (flush-dirty-effects state)})

    :idea/editor-keydown
    (let [[key meta-or-ctrl?] args]
      (cond
        (= key "Escape")
        (plan-action state [:entry/close-editor])

        (and (= key "Enter") meta-or-ctrl?)
        (plan-action state [:entry/close-editor])

        :else
        {:state state :effects []}))

    :idea/update-field
    (let [[id field value] args
          idea (model/find-idea (:ideas state) id)]
      (if-not idea
        {:state state :effects []}
        (let [updated (model/update-idea-by-id
                       (:ideas state) id
                       (fn [item]
                         (case field
                           :text (assoc item :text (or value "") :updated-at now)
                           :size (assoc item :size (model/normalize-idea-size value) :updated-at now)
                           item)))
              text-edit? (= field :text)]
          {:state (assoc state
                         :ideas (model/sort-ideas updated)
                         :ideas-dirty? (if text-edit? true (:ideas-dirty? state)))
           :effects [[:effect/sync-ideas (if text-edit?
                                           {:debounced? true}
                                           {:immediate? true})]]})))

    :idea/set-tag-input
    (let [[val] args]
      {:state (assoc state :idea-tag-input (or val ""))
       :effects []})

    :idea/add-tag
    (let [[id raw-tag] args
          tag (model/normalize-tag raw-tag)
          idea (model/find-idea (:ideas state) id)]
      (if (and idea tag)
        (let [updated (model/update-idea-by-id
                       (:ideas state) id
                       #(assoc % :tags (model/normalize-tags (conj (:tags %) tag)) :updated-at now))
              next-colors (model/assign-tag-color-if-new (concat (:entries state) (:ideas state)) (:tag-colors state) tag)
              colors-changed? (not= next-colors (:tag-colors state))
              [next-state mru-eff] (bump-tag-mru state tag now)]
          {:state (assoc next-state
                         :ideas updated
                         :tag-colors next-colors
                         :open-dropdown nil
                         :idea-tag-input "")
           :effects (cond-> [mru-eff [:effect/sync-ideas {:immediate? true}]]
                      colors-changed? (conj [:effect/save-tag-colors next-colors]))})
        {:state (assoc state :idea-tag-input "") :effects []}))

    :idea/tag-keydown
    (let [[id key] args]
      (if (= key "Enter")
        (plan-action state [:idea/add-tag id (:idea-tag-input state)])
        {:state state :effects []}))

    :idea/remove-tag
    (let [[id tag] args
          updated (model/update-idea-by-id
                   (:ideas state) id
                   #(assoc % :tags (vec (remove (fn [t] (= t tag)) (:tags %))) :updated-at now))]
      {:state (assoc state :ideas updated)
       :effects [[:effect/sync-ideas {:immediate? true}]]})

    :idea/toggle-done
    (let [[id] args
          idea (model/find-idea (:ideas state) id)]
      (if-not idea
        {:state state :effects []}
        (let [next-done? (not (boolean (:completed idea)))
              updated (model/update-idea-by-id
                       (:ideas state) id
                       #(assoc % :completed next-done? :updated-at now))]
          {:state (assoc state
                         :ideas (model/sort-ideas updated)
                         :editing-idea-id (when (not= (:editing-idea-id state) id) (:editing-idea-id state))
                         :editing-idea-pinned? false
                         :ideas-dirty? false
                         :toast (if next-done?
                                  {:message "Moved to Done ideas" :undo-toggle-done-idea-id id}
                                  {:message "Restored to Aspirational"}))
           :effects [[:effect/sync-ideas {:immediate? true}]]})))

    :idea/toggle-icebox
    (let [[id] args
          idea (model/find-idea (:ideas state) id)]
      (if-not idea
        {:state state :effects []}
        (let [next-icebox? (not (boolean (:iceboxed idea)))
              updated (model/update-idea-by-id
                       (:ideas state) id
                       #(assoc % :iceboxed next-icebox? :updated-at now))]
          {:state (assoc state
                         :ideas (model/sort-ideas updated)
                         :editing-idea-id (when (not= (:editing-idea-id state) id) (:editing-idea-id state))
                         :editing-idea-pinned? false
                         :ideas-dirty? false
                         :toast (if next-icebox?
                                  {:message "Moved to Icebox" :undo-toggle-icebox-idea-id id}
                                  {:message "Removed from Icebox" :undo-toggle-icebox-idea-id id}))
           :effects [[:effect/sync-ideas {:immediate? true}]]})))

    :idea/delete
    (let [[id] args
          idea (model/find-idea (:ideas state) id)]
      (if-not idea
        {:state state :effects []}
        {:state (assoc state
                       :ideas (model/remove-idea-by-id (:ideas state) id)
                       :editing-idea-id (when (not= (:editing-idea-id state) id) (:editing-idea-id state))
                       :ideas-dirty? false
                       :last-deleted-idea idea
                       :toast {:message "Idea deleted" :undo-delete-idea? true})
         :effects [[:effect/sync-ideas {:immediate? true}]]}))

    :idea/move-direction
    (let [[id direction] args
          updated (model/reorder-idea-direction (:ideas state) id direction now)]
      (if (= updated (:ideas state))
        {:state state :effects []}
        {:state (assoc state :ideas updated)
         :effects [[:effect/sync-ideas {:immediate? true}]]}))

    :idea/move-to-stream
    (let [[id target-date] args
          idea (model/find-idea (:ideas state) id)
          eff-date (if (dates/valid-date? target-date) target-date (:today state))]
      (if-not idea
        {:state state :effects []}
        (let [ord (model/next-order-for-day (:entries state) eff-date)
              entry (model/idea->entry idea eff-date ord now)
              next-entries (model/sort-entries (conj (:entries state) entry))
              next-ideas (model/remove-idea-by-id (:ideas state) id)]
          {:state (-> state
                      (assoc :entries next-entries
                             :ideas next-ideas
                             :editing-idea-id nil
                             :editing-idea-pinned? false
                             :dragging-id nil
                             :dragging-idea-id nil
                             :drag-over-id nil
                             :drag-over-date nil
                             :drag-over-idea-id nil
                             :drag-over-ideas-panel? false
                             :dirty? false
                             :ideas-dirty? false
                             :last-moved-to-stream {:idea idea :entry-id (:id entry)}
                             :toast {:message (str "Moved to " (dates/format-short-date eff-date))
                                     :undo-move-to-stream? true})
                      (update :animating-moved conj (:id entry)))
           :effects [[:effect/sync-ideas {:immediate? true}]
                     [:effect/sync-entries {:immediate? true}]
                     [:effect/clear-animation :moved (:id entry) 650]]})))

    :idea/drag-start
    (let [[id] args]
      {:state (assoc state
                     :dragging-idea-id id
                     :dragging-id nil
                     :drag-over-id nil
                     :drag-over-date nil
                     :drag-over-idea-id nil
                     :drag-over-ideas-panel? false
                     :open-dropdown nil)
       :effects []})

    :ideas/drag-over-panel
    (if (some? (:dragging-id state))
      {:state (assoc state :drag-over-ideas-panel? true :drag-over-date nil :drag-over-id nil)
       :effects []}
      {:state state :effects []})

    :ideas/drag-leave-panel
    (if (:drag-over-ideas-panel? state)
      {:state (assoc state :drag-over-ideas-panel? false :drag-over-idea-id nil)
       :effects []}
      {:state state :effects []})

    :ideas/drop-on-panel
    (if-let [dragged-entry-id (:dragging-id state)]
      (plan-action state [:entry/move-to-ideas dragged-entry-id nil])
      {:state (assoc state
                     :dragging-idea-id nil
                     :drag-over-idea-id nil
                     :drag-over-ideas-panel? false)
       :effects []})

    :idea/drag-over
    (let [[target-id] args]
      (cond
        (some? (:dragging-id state))
        {:state (assoc state :drag-over-ideas-panel? true :drag-over-idea-id target-id :drag-over-date nil :drag-over-id nil)
         :effects []}

        (and (some? (:dragging-idea-id state)) (not= (:dragging-idea-id state) target-id))
        {:state (assoc state :drag-over-idea-id target-id :drag-over-date nil :drag-over-id nil)
         :effects []}

        :else
        {:state state :effects []}))

    :idea/drop
    (let [[target-id] args]
      (cond
        (some? (:dragging-id state))
        (plan-action state [:entry/move-to-ideas (:dragging-id state) target-id])

        (some? (:dragging-idea-id state))
        (let [updated (model/reorder-idea-to-target (:ideas state) (:dragging-idea-id state) target-id now)
              changed? (not= updated (:ideas state))]
          {:state (assoc state
                         :ideas updated
                         :dragging-idea-id nil
                         :drag-over-idea-id nil
                         :drag-over-ideas-panel? false
                         :editing-idea-id nil
                         :editing-idea-pinned? false)
           :effects (if changed? [[:effect/sync-ideas {:immediate? true}]] [])})

        :else
        {:state (assoc state :dragging-idea-id nil :drag-over-idea-id nil :drag-over-ideas-panel? false)
         :effects []}))

    :idea/drag-end
    {:state (assoc state
                   :dragging-idea-id nil
                   :dragging-id nil
                   :drag-over-idea-id nil
                   :drag-over-ideas-panel? false
                   :drag-over-id nil
                   :drag-over-date nil
                   :editing-idea-id nil
                   :editing-idea-pinned? false)
     :effects []}

    {:state state :effects []}))

(defn- plan-habit-action [state action-type args now]
  (case action-type
    :habit/open-composer
    (let [was-collapsed? (boolean (:habits-panel-collapsed? state))
          {s-pref :state pref-effects :effects} (if was-collapsed?
                                                  (apply-panel-pref state {:habits-collapsed? false} now)
                                                  {:state state :effects []})]
      {:state (assoc s-pref
                     :editing-id nil
                     :editing-occ-key nil
                     :editing-pinned? false
                     :editing-idea-id nil
                     :editing-idea-pinned? false
                     :editing-habit-id nil
                     :editing-habit-pinned? false
                     :composer nil
                     :idea-composer nil
                     :tag-filter-open? false
                     :open-dropdown nil
                     :habits-panel-collapsed? false
                     :dirty? false
                     :ideas-dirty? false
                     :habits-dirty? false
                     :habit-composer {:timing "after" :trigger "" :actions [""]})
       :effects (into (flush-dirty-effects state) pref-effects)})

    :habit/composer-cancel
    {:state (assoc state :habit-composer nil) :effects []}

    :habit/composer-update-timing
    (let [[val] args]
      (if-not (:habit-composer state)
        {:state state :effects []}
        {:state (assoc-in state [:habit-composer :timing] (model/normalize-habit-timing val))
         :effects []}))

    :habit/composer-update-trigger
    (let [[val] args]
      (if-not (:habit-composer state)
        {:state state :effects []}
        {:state (assoc-in state [:habit-composer :trigger] (or val "")) :effects []}))

    :habit/composer-update-action
    (let [[idx val] args
          acts (vec (or (get-in state [:habit-composer :actions]) [""]))]
      (if (and (:habit-composer state) (<= 0 idx) (< idx (count acts)))
        {:state (assoc-in state [:habit-composer :actions idx] (or val "")) :effects []}
        {:state state :effects []}))

    :habit/composer-add-action
    (if-not (:habit-composer state)
      {:state state :effects []}
      {:state (update-in state [:habit-composer :actions] #(conj (vec (or % [""])) ""))
       :effects []})

    :habit/composer-remove-action
    (let [[idx] args
          acts (vec (or (get-in state [:habit-composer :actions]) [""]))]
      (if (and (:habit-composer state) (<= 0 idx) (< idx (count acts)))
        (let [next-acts (into (subvec acts 0 idx) (subvec acts (inc idx)))
              safe-acts (if (seq next-acts) next-acts [""])]
          {:state (assoc-in state [:habit-composer :actions] safe-acts) :effects []})
        {:state state :effects []}))

    :habit/composer-keydown
    (let [[idx key meta-or-ctrl?] args
          acts (vec (or (get-in state [:habit-composer :actions]) [""]))]
      (cond
        (= key "Escape")
        {:state (assoc state :habit-composer nil) :effects []}

        (and (= key "Enter") meta-or-ctrl?)
        (plan-action state [:habit/composer-submit])

        (and (= key "Enter") (= idx (dec (count acts))) (not (str/blank? (nth acts idx ""))))
        (plan-action state [:habit/composer-add-action])

        :else
        {:state state :effects []}))

    :habit/composer-submit
    (if-let [{:keys [timing trigger actions]} (:habit-composer state)]
      (let [t (str/trim (or trigger ""))
            clean-acts (model/parse-habit-actions actions false)]
        (if (and (str/blank? t) (empty? clean-acts))
          {:state state :effects []}
          (let [updated (model/add-habit (:habits state)
                                         {:timing (model/normalize-habit-timing timing)
                                          :trigger t
                                          :actions (if (seq clean-acts) clean-acts [""])
                                          :created-at now
                                          :updated-at now})]
            {:state (assoc state :habits updated :habit-composer nil)
             :effects [[:effect/sync-habits {:immediate? true}]]})))
      {:state state :effects []})

    :habit/hover-enter
    (let [[id] args]
      (cond
        (or (:editing-pinned? state)
            (:editing-idea-pinned? state)
            (:editing-habit-pinned? state)
            (some? (:dragging-id state))
            (some? (:dragging-idea-id state))
            (some? (:dragging-habit-id state))
            (some? (:composer state))
            (some? (:idea-composer state))
            (some? (:habit-composer state))
            (:android-mode? state))
        {:state state :effects []}

        (= (:editing-habit-id state) id)
        {:state state :effects []}

        :else
        {:state (assoc state
                       :editing-id nil
                       :editing-occ-key nil
                       :editing-pinned? false
                       :editing-idea-id nil
                       :editing-idea-pinned? false
                       :editing-habit-id id
                       :editing-habit-pinned? false
                       :open-dropdown nil
                       :tag-filter-open? false
                       :dirty? false
                       :ideas-dirty? false
                       :habits-dirty? false)
         :effects (flush-dirty-effects state)}))

    :habit/select
    (let [[id] args]
      (if (= (:editing-habit-id state) id)
        {:state state :effects []}
        {:state (assoc state
                       :editing-id nil
                       :editing-occ-key nil
                       :editing-pinned? false
                       :editing-idea-id nil
                       :editing-idea-pinned? false
                       :editing-habit-id id
                       :editing-habit-pinned? false
                       :composer nil
                       :idea-composer nil
                       :habit-composer nil
                       :open-dropdown nil
                       :tag-filter-open? false
                       :dirty? false
                       :ideas-dirty? false
                       :habits-dirty? false)
         :effects (flush-dirty-effects state)}))

    :habit/pin-editor
    {:state (assoc state :editing-habit-pinned? true) :effects []}

    :habit/unpin-editor
    {:state (assoc state :editing-habit-pinned? false) :effects []}

    :habit/editor-keydown
    (let [[key meta-or-ctrl?] args]
      (cond
        (= key "Escape")
        (plan-action state [:entry/close-editor])

        (and (= key "Enter") meta-or-ctrl?)
        (plan-action state [:entry/close-editor])

        :else
        {:state state :effects []}))

    :habit/update-timing
    (let [[id val] args]
      (if-not (model/find-habit (:habits state) id)
        {:state state :effects []}
        {:state (assoc state
                       :habits (model/update-habit-by-id (:habits state) id
                                                         #(assoc %
                                                                 :timing (model/normalize-habit-timing val)
                                                                 :updated-at now))
                       :habits-dirty? false)
         :effects [[:effect/sync-habits {:immediate? true}]]}))

    :habit/update-trigger
    (let [[id val] args]
      (if-not (model/find-habit (:habits state) id)
        {:state state :effects []}
        {:state (assoc state
                       :habits (model/update-habit-by-id (:habits state) id
                                                         #(assoc % :trigger (or val "") :updated-at now))
                       :habits-dirty? true)
         :effects [[:effect/sync-habits {:debounced? true}]]}))

    :habit/update-action
    (let [[id idx val] args
          h (model/find-habit (:habits state) id)]
      (if-not h
        {:state state :effects []}
        (let [acts (vec (or (:actions h) [""]))]
          (if (and (<= 0 idx) (< idx (count acts)))
            {:state (assoc state
                           :habits (model/update-habit-by-id (:habits state) id
                                                             #(assoc % :actions (assoc acts idx (or val "")) :updated-at now))
                           :habits-dirty? true)
             :effects [[:effect/sync-habits {:debounced? true}]]}
            {:state state :effects []}))))

    :habit/add-action
    (let [[id] args
          h (model/find-habit (:habits state) id)]
      (if-not h
        {:state state :effects []}
        (let [acts (conj (vec (or (:actions h) [""])) "")]
          {:state (assoc state
                         :habits (model/update-habit-by-id (:habits state) id
                                                           #(assoc % :actions acts :updated-at now)))
           :effects []})))

    :habit/remove-action
    (let [[id idx] args
          h (model/find-habit (:habits state) id)]
      (if-not h
        {:state state :effects []}
        (let [acts (vec (or (:actions h) [""]))]
          (if (and (<= 0 idx) (< idx (count acts)))
            (let [next-acts (into (subvec acts 0 idx) (subvec acts (inc idx)))
                  safe-acts (if (seq next-acts) next-acts [""])]
              {:state (assoc state
                             :habits (model/update-habit-by-id (:habits state) id
                                                               #(assoc % :actions safe-acts :updated-at now)))
               :effects [[:effect/sync-habits {:immediate? true}]]})
            {:state state :effects []}))))

    :habit/delete
    (let [[id] args
          target (model/find-habit (:habits state) id)]
      (if-not target
        {:state state :effects []}
        {:state (assoc state
                       :habits (model/delete-habit-by-id (:habits state) id)
                       :editing-habit-id (when (not= (:editing-habit-id state) id) (:editing-habit-id state))
                       :editing-habit-pinned? false
                       :habits-dirty? false
                       :last-deleted-habit target
                       :toast {:message "Habit stack deleted" :undo-delete-habit? true})
         :effects [[:effect/sync-habits {:immediate? true}]]}))

    :habit/move-direction
    (let [[id direction] args
          updated (model/reorder-habit-direction (:habits state) id direction now)]
      (if (= updated (:habits state))
        {:state state :effects []}
        {:state (assoc state :habits updated)
         :effects [[:effect/sync-habits {:immediate? true}]]}))

    :habit/drag-start
    (let [[id] args]
      {:state (assoc state :dragging-habit-id id :drag-over-habit-id nil)
       :effects []})

    :habit/drag-over
    (let [[target-id] args]
      (if (and (:dragging-habit-id state)
               (not= (:dragging-habit-id state) target-id)
               (not= (:drag-over-habit-id state) target-id))
        {:state (assoc state :drag-over-habit-id target-id) :effects []}
        {:state state :effects []}))

    :habit/drop
    (let [[target-id] args]
      (if-let [dragged (:dragging-habit-id state)]
        (let [updated (model/reorder-habit-to-target (:habits state) dragged target-id now)
              changed? (not= updated (:habits state))]
          {:state (assoc state
                         :habits updated
                         :dragging-habit-id nil
                         :drag-over-habit-id nil
                         :editing-habit-id nil
                         :editing-habit-pinned? false)
           :effects (if changed? [[:effect/sync-habits {:immediate? true}]] [])})
        {:state (assoc state :dragging-habit-id nil :drag-over-habit-id nil)
         :effects []}))

    :habit/drag-end
    {:state (assoc state
                   :dragging-habit-id nil
                   :drag-over-habit-id nil
                   :editing-habit-id nil
                   :editing-habit-pinned? false)
     :effects []}

    {:state state :effects []}))

(defn- plan-sheet-action [state action-type args]
  (case action-type
    :sheet/loaded
    (let [[{:keys [spreadsheet-id sheet-title entries row-count
                   ideas-sheet-title ideas ideas-row-count
                   habits-sheet-title habits habits-row-count
                   settings-sheet-title settings settings-row-count
                   created? silent? user-email]}] args
          sorted (model/sort-entries entries)
          sorted-ideas (if (some? ideas) (model/sort-ideas ideas) (:ideas state))
          sorted-habits (if (some? habits) (model/sort-habits habits) (:habits state))
          keep-local-entries? (and silent? (unsynced-entries? state))
          keep-local-ideas? (and silent? (unsynced-ideas? state))
          keep-local-habits? (and silent? (unsynced-habits? state))
          eff-entries (if keep-local-entries?
                        (model/merge-entries (:synced-entries state) (:entries state) sorted)
                        sorted)
          eff-ideas (if keep-local-ideas?
                      (model/merge-ideas (:synced-ideas state) (:ideas state) sorted-ideas)
                      sorted-ideas)
          eff-habits (if keep-local-habits?
                       (model/merge-habits (:synced-habits state) (:habits state) sorted-habits)
                       sorted-habits)
          eff-email (or user-email (:user-email state))
          eff-ideas-title (or ideas-sheet-title (:ideas-sheet-title state) "Aspirational")
          eff-ideas-rc (or ideas-row-count (inc (count sorted-ideas)))
          eff-habits-title (or habits-sheet-title (:habits-sheet-title state) "Habit Stacks")
          eff-habits-rc (or habits-row-count (inc (count sorted-habits)))
          eff-settings-title (or settings-sheet-title (:settings-sheet-title state) "Settings")
          eff-settings (if (map? settings)
                         (model/merge-settings (:sheet-settings state) settings)
                         (or (:sheet-settings state) {}))
          eff-settings-rc (or settings-row-count (inc (count eff-settings)))
          ui-prefs (model/settings-map->ui-prefs eff-settings)
          next-pos (or (:ideas-panel-position ui-prefs) (:ideas-panel-position state))
          next-col (if (contains? ui-prefs :ideas-panel-collapsed?)
                     (:ideas-panel-collapsed? ui-prefs)
                     (:ideas-panel-collapsed? state))
          next-habits-col (if (contains? ui-prefs :habits-panel-collapsed?)
                            (:habits-panel-collapsed? ui-prefs)
                            (:habits-panel-collapsed? state))
          next-theme (if (contains? ui-prefs :theme)
                       (:theme ui-prefs)
                       (model/normalize-theme (:theme state)))
          prefs-changed? (or (not= next-pos (:ideas-panel-position state))
                             (not= next-col (:ideas-panel-collapsed? state))
                             (not= next-habits-col (:habits-panel-collapsed? state))
                             (not= next-theme (:theme state)))
          next-colors (model/ensure-tag-colors (concat eff-entries eff-ideas) (:tag-colors state))]
      {:state (cond-> (assoc state
                             :auth-status :ready
                             :auth-popup-blocked? false
                             :spreadsheet-id spreadsheet-id
                             :sheet-title (or sheet-title "Entries")
                             :ideas-sheet-title eff-ideas-title
                             :habits-sheet-title eff-habits-title
                             :settings-sheet-title eff-settings-title
                             :settings-row-count eff-settings-rc
                             :sheet-settings eff-settings
                             :ideas-panel-position next-pos
                             :ideas-panel-collapsed? next-col
                             :habits-panel-collapsed? next-habits-col
                             :theme next-theme
                             :user-email eff-email
                             :entries eff-entries
                             :synced-entries sorted
                             :ideas eff-ideas
                             :synced-ideas sorted-ideas
                             :habits eff-habits
                             :synced-habits sorted-habits
                             :tag-colors next-colors
                             :sheet-row-count (or row-count (inc (count sorted)))
                             :ideas-row-count eff-ideas-rc
                             :habits-row-count eff-habits-rc
                             :sync-status (if (or keep-local-entries? keep-local-ideas? keep-local-habits?) :saving :synced)
                             :sync-error nil
                             :dirty? keep-local-entries?
                             :ideas-dirty? keep-local-ideas?
                             :habits-dirty? keep-local-habits?)
                created? (assoc :toast {:message "Created new \"Lifestream\" Google Sheet"}))
       :effects (cond-> [[:effect/save-session
                          (cond-> {:storage-mode :google
                                   :access-token (:access-token state)
                                   :expires-at (:token-expires-at state)
                                   :spreadsheet-id spreadsheet-id
                                   :sheet-title (or sheet-title "Entries")
                                   :sheet-row-count (or row-count (inc (count sorted)))
                                   :cached-entries eff-entries
                                   :synced-entries sorted
                                   :ideas-sheet-title eff-ideas-title
                                   :ideas-row-count eff-ideas-rc
                                   :cached-ideas eff-ideas
                                   :synced-ideas sorted-ideas
                                   :habits-sheet-title eff-habits-title
                                   :habits-row-count eff-habits-rc
                                   :cached-habits eff-habits
                                   :synced-habits sorted-habits
                                   :sheet-settings eff-settings
                                   :settings-dirty? (boolean (:settings-dirty? state))}
                            eff-email (assoc :user-email eff-email))]]
                  (:settings-dirty? state) (conj [:effect/sync-settings])
                  prefs-changed? (conj [:effect/save-prefs {:ideas-panel-position next-pos
                                                            :ideas-panel-collapsed? next-col
                                                            :habits-panel-collapsed? next-habits-col
                                                            :theme next-theme}])
                  (not= next-colors (:tag-colors state)) (conj [:effect/save-tag-colors next-colors])
                  (not silent?) (conj [:effect/scroll-to-today {:behavior "auto"}]))})

    :sheet/background-refresh
    (if (and (= (:storage-mode state) :google)
             (not (:android-mode? state))
             (= (:auth-status state) :ready)
             (not (:offline? state))
             (some? (:access-token state))
             (not (:token-expired? state))
             (not= (:sync-status state) :saving)
             (not (unsynced-entries? state))
             (not (unsynced-ideas? state))
             (not (unsynced-habits? state))
             (nil? (:editing-id state))
             (nil? (:editing-idea-id state))
             (nil? (:editing-habit-id state))
             (nil? (:composer state))
             (nil? (:idea-composer state))
             (nil? (:habit-composer state)))
      {:state state
       :effects [[:effect/load-or-create-sheet {:access-token (:access-token state)
                                                :spreadsheet-id (:spreadsheet-id state)
                                                :user-email (:user-email state)
                                                :silent? true}]]}
      {:state state :effects []})

    :sheet/refresh
    (cond
      (:android-mode? state)
      {:state (assoc state :sync-status :saving :sync-error nil)
       :effects [[:effect/android-refresh]]}

      (and (= (:storage-mode state) :google) (:access-token state))
      (let [entries-dirty? (unsynced-entries? state)
            ideas-dirty? (unsynced-ideas? state)
            habits-dirty? (unsynced-habits? state)
            settings-dirty? (boolean (:settings-dirty? state))
            any-dirty? (or entries-dirty? ideas-dirty? habits-dirty? settings-dirty?)]
        {:state (assoc state :sync-status :saving :sync-error nil)
         :effects (if any-dirty?
                    (cond-> []
                      entries-dirty? (conj [:effect/sync-entries {:immediate? true}])
                      ideas-dirty? (conj [:effect/sync-ideas {:immediate? true}])
                      habits-dirty? (conj [:effect/sync-habits {:immediate? true}])
                      settings-dirty? (conj [:effect/sync-settings]))
                    [[:effect/load-or-create-sheet {:access-token (:access-token state)
                                                    :spreadsheet-id (:spreadsheet-id state)
                                                    :user-email (:user-email state)
                                                    :silent? true}]])})

      :else
      {:state state :effects []})

    :sheet/sync-started
    {:state (assoc state :sync-status :saving :sync-error nil)
     :effects []}

    :sheet/sync-succeeded
    (let [[{:keys [row-count entries synced-entries still-dirty?]}] args
          next-rc (or row-count (:sheet-row-count state))
          next-entries (if (some? entries) (model/sort-entries entries) (:entries state))
          next-synced (if (some? synced-entries) (model/sort-entries synced-entries) next-entries)
          next-colors (if (some? entries)
                        (model/ensure-tag-colors (concat next-entries (:ideas state)) (:tag-colors state))
                        (:tag-colors state))]
      {:state (assoc state
                     :entries next-entries
                     :synced-entries next-synced
                     :tag-colors next-colors
                     :sync-status (if still-dirty? :saving :synced)
                     :sync-error nil
                     :dirty? (boolean still-dirty?)
                     :sheet-row-count next-rc)
       :effects (cond-> []
                  (= (:storage-mode state) :google)
                  (conj [:effect/save-session
                         (cond-> {:storage-mode :google
                                  :access-token (:access-token state)
                                  :expires-at (:token-expires-at state)
                                  :spreadsheet-id (:spreadsheet-id state)
                                  :sheet-title (:sheet-title state)
                                  :sheet-row-count next-rc
                                  :cached-entries next-entries
                                  :synced-entries next-synced
                                  :ideas-sheet-title (:ideas-sheet-title state)
                                  :ideas-row-count (:ideas-row-count state)
                                  :cached-ideas (:ideas state)
                                  :synced-ideas (or (:synced-ideas state) (:ideas state))}
                           (:user-email state) (assoc :user-email (:user-email state)))])
                  (not= next-colors (:tag-colors state))
                  (conj [:effect/save-tag-colors next-colors]))})

    :sheet/ideas-sync-succeeded
    (let [[{:keys [row-count ideas synced-ideas still-dirty?]}] args
          next-rc (or row-count (:ideas-row-count state))
          next-ideas (if (some? ideas) (model/sort-ideas ideas) (:ideas state))
          next-synced (if (some? synced-ideas) (model/sort-ideas synced-ideas) next-ideas)
          next-colors (if (some? ideas)
                        (model/ensure-tag-colors (concat (:entries state) next-ideas) (:tag-colors state))
                        (:tag-colors state))]
      {:state (assoc state
                     :ideas next-ideas
                     :synced-ideas next-synced
                     :tag-colors next-colors
                     :sync-status (if still-dirty? :saving :synced)
                     :sync-error nil
                     :ideas-dirty? (boolean still-dirty?)
                     :ideas-row-count next-rc)
       :effects (cond-> []
                  (= (:storage-mode state) :google)
                  (conj [:effect/save-session
                         (cond-> {:storage-mode :google
                                  :access-token (:access-token state)
                                  :expires-at (:token-expires-at state)
                                  :spreadsheet-id (:spreadsheet-id state)
                                  :sheet-title (:sheet-title state)
                                  :sheet-row-count (:sheet-row-count state)
                                  :cached-entries (:entries state)
                                  :synced-entries (or (:synced-entries state) (:entries state))
                                  :ideas-sheet-title (:ideas-sheet-title state)
                                  :ideas-row-count next-rc
                                  :cached-ideas next-ideas
                                  :synced-ideas next-synced}
                           (:user-email state) (assoc :user-email (:user-email state)))])
                  (not= next-colors (:tag-colors state))
                  (conj [:effect/save-tag-colors next-colors]))})

    :sheet/habits-sync-succeeded
    (let [[{:keys [row-count habits synced-habits still-dirty?]}] args
          next-rc (or row-count (:habits-row-count state))
          next-habits (if (some? habits) (model/sort-habits habits) (:habits state))
          next-synced (if (some? synced-habits) (model/sort-habits synced-habits) next-habits)]
      {:state (assoc state
                     :habits next-habits
                     :synced-habits next-synced
                     :sync-status (if still-dirty? :saving :synced)
                     :sync-error nil
                     :habits-dirty? (boolean still-dirty?)
                     :habits-row-count next-rc)
       :effects (if (= (:storage-mode state) :google)
                  [[:effect/save-session
                    (cond-> {:storage-mode :google
                             :access-token (:access-token state)
                             :expires-at (:token-expires-at state)
                             :spreadsheet-id (:spreadsheet-id state)
                             :sheet-title (:sheet-title state)
                             :sheet-row-count (:sheet-row-count state)
                             :cached-entries (:entries state)
                             :synced-entries (or (:synced-entries state) (:entries state))
                             :ideas-sheet-title (:ideas-sheet-title state)
                             :ideas-row-count (:ideas-row-count state)
                             :cached-ideas (:ideas state)
                             :synced-ideas (or (:synced-ideas state) (:ideas state))
                             :habits-sheet-title (:habits-sheet-title state)
                             :habits-row-count next-rc
                             :cached-habits next-habits
                             :synced-habits next-synced}
                      (:user-email state) (assoc :user-email (:user-email state)))]]
                  [])})

    :sheet/sync-failed
    (let [[{:keys [message unauthorized? target]}] args]
      {:state (cond-> (assoc state
                             :sync-status :error
                             :sync-error message
                             :token-expired? (if (some? unauthorized?)
                                               (boolean unauthorized?)
                                               (:token-expired? state)))
                (not (contains? #{:ideas :habits} target)) (assoc :dirty? true)
                (= target :ideas) (assoc :ideas-dirty? true)
                (= target :habits) (assoc :habits-dirty? true))
       :effects []})

    :sheet/settings-sync-succeeded
    (let [[{:keys [row-count settings]}] args
          eff-settings (or settings (:sheet-settings state) {})
          ui-prefs (model/settings-map->ui-prefs eff-settings)]
      {:state (cond-> (assoc state
                             :sheet-settings eff-settings
                             :settings-dirty? false
                             :settings-row-count (or row-count (:settings-row-count state)))
                (:ideas-panel-position ui-prefs)
                (assoc :ideas-panel-position (:ideas-panel-position ui-prefs))
                (contains? ui-prefs :ideas-panel-collapsed?)
                (assoc :ideas-panel-collapsed? (:ideas-panel-collapsed? ui-prefs))
                (contains? ui-prefs :habits-panel-collapsed?)
                (assoc :habits-panel-collapsed? (:habits-panel-collapsed? ui-prefs))
                (contains? ui-prefs :theme)
                (assoc :theme (:theme ui-prefs)))
       :effects (if (= (:storage-mode state) :google)
                  [[:effect/save-session {:sheet-settings eff-settings
                                          :settings-dirty? false}]]
                  [])})

    {:state state :effects []}))

(defn- plan-import-action
  [state action-type args now]
  (case action-type
    ;; --- Google Tasks Import ---
    :gtasks/open
    {:state (assoc state
                   :tag-filter-open? false
                   :tasks-import {:status :loading-lists
                                  :lists []
                                  :selected-list-id nil
                                  :include-completed? false
                                  :include-stale-recurring? false
                                  :tasks-token nil
                                  :error nil
                                  :result nil})
     :effects [(if (:android-mode? state)
                 [:effect/android-gtasks-load-lists]
                 [:effect/gtasks-load-lists {:client-id (:google-client-id state)
                                             :hint (:user-email state)}])]}

    :gtasks/lists-loaded
    (let [[{:keys [lists tasks-token]}] args
          default-id (pick-default-task-list-id lists)]
      {:state (assoc state :tasks-import
                     {:status :ready
                      :lists (vec lists)
                      :selected-list-id default-id
                      :include-completed? (boolean (get-in state [:tasks-import :include-completed?]))
                      :include-stale-recurring? (boolean (get-in state [:tasks-import :include-stale-recurring?]))
                      :tasks-token tasks-token
                      :error nil
                      :result nil})
       :effects []})

    :gtasks/select-list
    (let [[list-id] args]
      {:state (assoc-in state [:tasks-import :selected-list-id] list-id)
       :effects []})

    :gtasks/toggle-include-completed
    {:state (update-in state [:tasks-import :include-completed?] not)
     :effects []}

    :gtasks/toggle-include-stale-recurring
    {:state (update-in state [:tasks-import :include-stale-recurring?] not)
     :effects []}

    :gtasks/run-import
    (let [{:keys [selected-list-id lists include-completed? tasks-token]} (:tasks-import state)
          list-name (if (= selected-list-id "__all__")
                      "All lists"
                      (:title (some #(when (= (:id %) selected-list-id) %) lists)))]
      (if (str/blank? selected-list-id)
        {:state (assoc-in state [:tasks-import :error] "Please select a Google Tasks list.")
         :effects []}
        {:state (assoc-in state [:tasks-import :status] :importing)
         :effects [(if (:android-mode? state)
                     [:effect/android-gtasks-import {:list-id selected-list-id
                                                     :list-name list-name
                                                     :include-completed? include-completed?}]
                     [:effect/gtasks-import {:tasks-token tasks-token
                                             :list-id selected-list-id
                                             :list-name list-name
                                             :lists lists
                                             :include-completed? include-completed?}])]}))

    :gtasks/load-takeout-file
    (let [[file] args]
      (if-not file
        {:state state :effects []}
        {:state (assoc-in state [:tasks-import :status] :importing)
         :effects [[:effect/gtasks-read-takeout-file file]]}))

    :gtasks/takeout-parsed
    (let [[{:keys [takeout file-name]}] args
          parsed-lists (model/extract-takeout-task-lists takeout)]
      (if (empty? parsed-lists)
        {:state (-> state
                    (assoc-in [:tasks-import :status] :error)
                    (assoc-in [:tasks-import :error] "No task lists were found in that Tasks.json file."))
         :effects []}
        (let [reminders-id (some #(when (= "reminders" (str/lower-case (str/trim (or (:title %) "")))) (:id %))
                                 parsed-lists)
              default-selected (if reminders-id
                                 #{reminders-id}
                                 (set (map :id parsed-lists)))]
          {:state (assoc state :tasks-import
                         (merge (or (:tasks-import state) {})
                                {:status :takeout-lists
                                 :takeout-file-name (or file-name "Tasks.json")
                                 :takeout-lists parsed-lists
                                 :takeout-selected-ids default-selected
                                 :error nil}))
           :effects []})))

    :gtasks/toggle-takeout-list
    (let [[list-id] args]
      {:state (update-in state [:tasks-import :takeout-selected-ids]
                         (fn [sel]
                           (let [s (set sel)]
                             (if (contains? s list-id)
                               (disj s list-id)
                               (conj s list-id)))))
       :effects []})

    :gtasks/select-all-takeout-lists
    (let [all-ids (set (map :id (get-in state [:tasks-import :takeout-lists])))]
      {:state (assoc-in state [:tasks-import :takeout-selected-ids] all-ids)
       :effects []})

    :gtasks/clear-takeout-lists
    {:state (assoc-in state [:tasks-import :takeout-selected-ids] #{})
     :effects []}

    :gtasks/preview-takeout-selected
    (let [{:keys [takeout-lists takeout-selected-ids include-completed? include-stale-recurring? takeout-file-name]} (:tasks-import state)
          sel-ids (set takeout-selected-ids)
          chosen-lists (vec (filter #(contains? sel-ids (:id %)) takeout-lists))
          label (if (= 1 (count chosen-lists))
                  (:title (first chosen-lists))
                  (str (count chosen-lists) " lists from " (or takeout-file-name "Tasks.json")))]
      (if (empty? chosen-lists)
        {:state state :effects []}
        (plan-action state [:gtasks/import-completed
                            {:takeout {:kind "tasks#taskLists" :items chosen-lists}
                             :list-name label
                             :include-completed? (boolean include-completed?)
                             :include-stale-recurring? (boolean include-stale-recurring?)
                             :back-status :takeout-lists}])))

    :gtasks/import-completed
    (let [[{:keys [tasks takeout list-name include-completed? include-stale-recurring? back-status]}] args
          inc-done? (if (some? include-completed?)
                      (boolean include-completed?)
                      (boolean (get-in state [:tasks-import :include-completed?])))
          inc-stale? (if (some? include-stale-recurring?)
                       (boolean include-stale-recurring?)
                       (boolean (get-in state [:tasks-import :include-stale-recurring?])))
          all-raw-tasks (if takeout
                          (mapcat :items (model/extract-takeout-task-lists takeout))
                          (or tasks []))
          convert-fn (fn [with-stale?]
                       (if takeout
                         (model/convert-google-takeout-tasks takeout {:today (:today state)
                                                                      :include-completed? inc-done?
                                                                      :include-stale-recurring? with-stale?
                                                                      :now now})
                         (model/convert-google-tasks tasks {:today (:today state)
                                                            :list-name list-name
                                                            :include-completed? inc-done?
                                                            :include-stale-recurring? with-stale?
                                                            :now now})))
          converted (convert-fn inc-stale?)
          stale-skipped (if inc-stale?
                          0
                          (max 0 (- (count (convert-fn true)) (count converted))))
          completed-scanned (count (filter #(= "completed" (:status %)) all-raw-tasks))
          preview-items (vec
                         (map (fn [cand]
                                (let [existing (model/find-matching-imported-entry (:entries state) cand)
                                      cand-rec (or (:recurrence cand) "")
                                      existing-rec (or (:recurrence existing) "")
                                      eff-rec (if (and existing (str/blank? cand-rec))
                                                existing-rec
                                                cand-rec)
                                      gains-rec? (and existing
                                                      (str/blank? existing-rec)
                                                      (not (str/blank? cand-rec)))]
                                  {:id (:id cand)
                                   :entry cand
                                   :selected? (or (nil? existing) gains-rec?)
                                   :already-imported? (some? existing)
                                   :auto-detected? (not (str/blank? cand-rec))
                                   :recovered? (boolean (:gtask-recovered-series? cand))
                                   :stale? (boolean (:gtask-stale-series? cand))
                                   :recurrence eff-rec
                                   :recurrence-modified? false}))
                              (sort-by (juxt :date #(str/lower-case (or (:text %) ""))) converted)))]
      {:state (assoc state :tasks-import
                     (merge (or (:tasks-import state) {})
                            {:status :preview
                             :back-status (or back-status :ready)
                             :list-name list-name
                             :preview-items preview-items
                             :completed-scanned completed-scanned
                             :stale-skipped-count stale-skipped
                             :raw-count (count all-raw-tasks)
                             :error nil}))
       :effects []})

    :gtasks/toggle-preview-item
    (let [[item-id] args]
      {:state (update-in state [:tasks-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (update it :selected? not)
                                     it))
                                 items)))
       :effects []})

    :gtasks/set-preview-recurrence
    (let [[item-id mode] args]
      {:state (update-in state [:tasks-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (let [anchor (or (get-in it [:entry :date]) (:today state))
                                           new-rec (resolve-recurrence-mode (:recurrence it) mode anchor)]
                                       (assoc it
                                              :recurrence new-rec
                                              :recurrence-modified? true
                                              :selected? true))
                                     it))
                                 items)))
       :effects []})

    :gtasks/update-preview-custom-recurrence
    (let [[item-id field val] args]
      {:state (update-in state [:tasks-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (let [anchor (or (get-in it [:entry :date]) (:today state))
                                           new-rec (apply-custom-recurrence-edit (:recurrence it) anchor field val)]
                                       (assoc it
                                              :recurrence new-rec
                                              :recurrence-modified? true
                                              :selected? true))
                                     it))
                                 items)))
       :effects []})

    :gtasks/toggle-preview-day
    (let [[item-id day-key] args]
      {:state (update-in state [:tasks-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (let [curr-days (dates/parse-recurrence-days (:recurrence it))
                                           next-days (if (contains? curr-days day-key)
                                                       (disj curr-days day-key)
                                                       (conj curr-days day-key))
                                           new-rec (dates/format-recurrence-days next-days)]
                                       (assoc it
                                              :recurrence new-rec
                                              :recurrence-modified? true
                                              :selected? true))
                                     it))
                                 items)))
       :effects []})

    :gtasks/back-to-lists
    (let [curr-status (get-in state [:tasks-import :status])
          back-status (get-in state [:tasks-import :back-status])
          target (if (and (= curr-status :preview) (= back-status :takeout-lists))
                   :takeout-lists
                   :ready)]
      {:state (assoc-in state [:tasks-import :status] target)
       :effects []})

    :gtasks/confirm-import
    (let [items (get-in state [:tasks-import :preview-items])
          chosen (->> items
                      (filter :selected?)
                      (mapv (fn [{:keys [entry recurrence recurrence-modified?]}]
                              (cond-> (assoc entry :recurrence (or recurrence ""))
                                recurrence-modified? (assoc :force-recurrence? true)))))
          {:keys [entries imported-count updated-count skipped-count recurring-count]}
          (model/merge-imported-tasks (:entries state) chosen)
          next-colors (model/ensure-tag-colors entries (:tag-colors state))
          msg (cond
                (and (zero? imported-count) (pos? updated-count))
                (str "Updated " updated-count " task" (when (not= updated-count 1) "s")
                     (when (pos? recurring-count)
                       (str " (" recurring-count " repeating)")))

                :else
                (str "Imported " imported-count " task" (when (not= imported-count 1) "s")
                     (when (pos? recurring-count)
                       (str " (" recurring-count " repeating)"))
                     (when (pos? updated-count)
                       (str " · " updated-count " updated"))
                     (when (pos? skipped-count)
                       (str " · " skipped-count " already imported"))))]
      {:state (assoc state
                     :entries entries
                     :tag-colors next-colors
                     :tasks-import nil
                     :toast {:message msg})
       :effects (cond-> []
                  (not= entries (:entries state)) (conj [:effect/sync-entries {:immediate? true}])
                  (not= next-colors (:tag-colors state)) (conj [:effect/save-tag-colors next-colors]))})

    :gtasks/error
    (let [[message] args]
      {:state (if (:tasks-import state)
                (-> state
                    (assoc-in [:tasks-import :status] :error)
                    (assoc-in [:tasks-import :error] message))
                state)
       :effects []})

    :gtasks/close
    {:state (assoc state :tasks-import nil)
     :effects []}

    ;; --- Google Calendar Import ---
    :gcal/open
    {:state (assoc state
                   :tag-filter-open? false
                   :tasks-import nil
                   :calendar-import {:status :loading-calendars
                                     :calendars []
                                     :selected-calendar-id nil
                                     :range "upcoming"
                                     :calendar-token nil
                                     :error nil})
     :effects [(if (:android-mode? state)
                 [:effect/android-gcal-load-calendars]
                 [:effect/gcal-load-calendars {:client-id (:google-client-id state)
                                               :hint (:user-email state)}])]}

    :gcal/calendars-loaded
    (let [[{:keys [calendars calendar-token]}] args
          default-id (pick-default-calendar-id calendars)]
      {:state (assoc state :calendar-import
                     {:status :ready
                      :calendars (vec calendars)
                      :selected-calendar-id default-id
                      :range (or (get-in state [:calendar-import :range]) "upcoming")
                      :calendar-token calendar-token
                      :error nil})
       :effects []})

    :gcal/select-calendar
    (let [[cal-id] args]
      {:state (assoc-in state [:calendar-import :selected-calendar-id] cal-id)
       :effects []})

    :gcal/select-range
    (let [[range-key] args]
      {:state (assoc-in state [:calendar-import :range] range-key)
       :effects []})

    :gcal/run-import
    (let [{:keys [selected-calendar-id calendars range calendar-token]} (:calendar-import state)
          cal-name (:summary (some #(when (= (:id %) selected-calendar-id) %) calendars))
          min-date (calendar-range->min-date (:today state) range)]
      (if (str/blank? selected-calendar-id)
        {:state (assoc-in state [:calendar-import :error] "Please select a Google Calendar.")
         :effects []}
        {:state (assoc-in state [:calendar-import :status] :importing)
         :effects [(if (:android-mode? state)
                     [:effect/android-gcal-import {:calendar-id selected-calendar-id
                                                   :calendar-name cal-name
                                                   :range-min-date min-date}]
                     [:effect/gcal-import {:calendar-token calendar-token
                                           :calendar-id selected-calendar-id
                                           :calendar-name cal-name
                                           :range-min-date min-date}])]}))

    :gcal/events-loaded
    (let [[{:keys [events calendar-name range-min-date]}] args
          converted (model/convert-google-calendar-events
                     events {:today (:today state)
                             :calendar-name calendar-name
                             :range-min-date range-min-date
                             :now now})
          preview-items (vec
                         (map (fn [cand]
                                (let [existing (model/find-matching-imported-entry (:entries state) cand)
                                      cand-rec (or (:recurrence cand) "")
                                      existing-rec (or (:recurrence existing) "")
                                      eff-rec (if (and existing (str/blank? cand-rec))
                                                existing-rec
                                                cand-rec)
                                      gains-rec? (and existing
                                                      (str/blank? existing-rec)
                                                      (not (str/blank? cand-rec)))]
                                  {:id (:id cand)
                                   :entry cand
                                   :selected? (or (nil? existing) gains-rec?)
                                   :already-imported? (some? existing)
                                   :auto-detected? (not (str/blank? cand-rec))
                                   :recurrence eff-rec
                                   :recurrence-modified? false}))
                              converted))]
      {:state (assoc state :calendar-import
                     (merge (or (:calendar-import state) {})
                            {:status :preview
                             :calendar-name calendar-name
                             :preview-items preview-items
                             :error nil}))
       :effects []})

    :gcal/toggle-preview-item
    (let [[item-id] args]
      {:state (update-in state [:calendar-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (update it :selected? not)
                                     it))
                                 items)))
       :effects []})

    :gcal/set-preview-recurrence
    (let [[item-id mode] args]
      {:state (update-in state [:calendar-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (let [anchor (or (get-in it [:entry :date]) (:today state))
                                           new-rec (resolve-recurrence-mode (:recurrence it) mode anchor)]
                                       (assoc it
                                              :recurrence new-rec
                                              :recurrence-modified? true
                                              :selected? true))
                                     it))
                                 items)))
       :effects []})

    :gcal/update-preview-custom-recurrence
    (let [[item-id field val] args]
      {:state (update-in state [:calendar-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (let [anchor (or (get-in it [:entry :date]) (:today state))
                                           new-rec (apply-custom-recurrence-edit (:recurrence it) anchor field val)]
                                       (assoc it
                                              :recurrence new-rec
                                              :recurrence-modified? true
                                              :selected? true))
                                     it))
                                 items)))
       :effects []})

    :gcal/toggle-preview-day
    (let [[item-id day-key] args]
      {:state (update-in state [:calendar-import :preview-items]
                         (fn [items]
                           (mapv (fn [it]
                                   (if (= (:id it) item-id)
                                     (let [curr-days (dates/parse-recurrence-days (:recurrence it))
                                           next-days (if (contains? curr-days day-key)
                                                       (disj curr-days day-key)
                                                       (conj curr-days day-key))
                                           new-rec (dates/format-recurrence-days next-days)]
                                       (assoc it
                                              :recurrence new-rec
                                              :recurrence-modified? true
                                              :selected? true))
                                     it))
                                 items)))
       :effects []})

    :gcal/back-to-calendars
    {:state (assoc-in state [:calendar-import :status] :ready)
     :effects []}

    :gcal/confirm-import
    (let [items (get-in state [:calendar-import :preview-items])
          chosen (->> items
                      (filter :selected?)
                      (mapv (fn [{:keys [entry recurrence recurrence-modified?]}]
                              (cond-> (assoc entry :recurrence (or recurrence ""))
                                recurrence-modified? (assoc :force-recurrence? true)))))
          {:keys [entries imported-count updated-count skipped-count recurring-count]}
          (model/merge-imported-tasks (:entries state) chosen)
          next-colors (model/ensure-tag-colors entries (:tag-colors state))
          msg (cond
                (and (zero? imported-count) (pos? updated-count))
                (str "Updated " updated-count " event" (when (not= updated-count 1) "s")
                     (when (pos? recurring-count)
                       (str " (" recurring-count " repeating)")))

                :else
                (str "Imported " imported-count " event" (when (not= imported-count 1) "s")
                     (when (pos? recurring-count)
                       (str " (" recurring-count " repeating)"))
                     (when (pos? updated-count)
                       (str " · " updated-count " updated"))
                     (when (pos? skipped-count)
                       (str " · " skipped-count " already imported"))))]
      {:state (assoc state
                     :entries entries
                     :tag-colors next-colors
                     :calendar-import nil
                     :toast {:message msg})
       :effects (cond-> []
                  (not= entries (:entries state)) (conj [:effect/sync-entries {:immediate? true}])
                  (not= next-colors (:tag-colors state)) (conj [:effect/save-tag-colors next-colors]))})

    :gcal/error
    (let [[message] args]
      {:state (if (:calendar-import state)
                (-> state
                    (assoc-in [:calendar-import :status] :error)
                    (assoc-in [:calendar-import :error] message))
                state)
       :effects []})

    :gcal/close
    {:state (assoc state :calendar-import nil)
     :effects []}

    {:state state :effects []}))

(defn plan-action
  "Pure state transition function: takes [state action] and returns {:state new-state :effects [...]}.
   All side effects are returned as data vectors for the imperative shell to execute."
  [state [action-type & args]]
  (let [now (dates/now-iso)]
    (cond
      (and (model/read-only? state)
           (contains? read-only-blocked-actions action-type))
      {:state state :effects []}

      (and (keyword? action-type)
           (contains? #{"idea" "ideas"} (namespace action-type)))
      (plan-idea-action state action-type args now)

      (and (keyword? action-type)
           (contains? #{"habit" "habits"} (namespace action-type)))
      (plan-habit-action state action-type args now)

      (and (keyword? action-type)
           (= "sheet" (namespace action-type)))
      (plan-sheet-action state action-type args)

      (and (keyword? action-type)
           (contains? #{"gtasks" "gcal"} (namespace action-type)))
      (plan-import-action state action-type args now)

      :else
      (case action-type
      ;; --- Auth & Storage ---
      :auth/set-client-id
      (let [[client-id] args
            trimmed (str/trim (or client-id ""))]
        {:state (assoc state :google-client-id trimmed :auth-error nil)
         :effects [[:effect/save-client-id trimmed]]})

      :auth/client-id-keydown
      (let [[key] args]
        (if (= key "Enter")
          (plan-action state [:auth/sign-in-google])
          {:state state :effects []}))

      :auth/sign-in-google
      (if (:android-mode? state)
        {:state (assoc state :auth-status :signing-in :auth-error nil :token-expired? false :auth-popup-blocked? false)
         :effects [[:effect/android-sign-in]]}
        (let [cid (str/trim (or (:google-client-id state) ""))]
          (if (str/blank? cid)
            {:state (assoc state :auth-error "Please enter your Google OAuth Client ID first.")
             :effects []}
            {:state (assoc state :auth-status :signing-in :auth-error nil :token-expired? false :auth-popup-blocked? false)
             :effects [[:effect/google-sign-in {:client-id cid :prompt "select_account"}]]})))

      :auth/reauthorize-google
      (if (:android-mode? state)
        {:state (assoc state :auth-error nil :sync-error nil :auth-popup-blocked? false)
         :effects [[:effect/android-sign-in]]}
        (let [cid (str/trim (or (:google-client-id state) ""))]
          {:state (assoc state :auth-error nil :sync-error nil :auth-popup-blocked? false)
           :effects [[:effect/google-sign-in {:client-id cid
                                              :prompt ""
                                              :hint (:user-email state)}]]}))

      :auth/token-refresh-needed
      (if (and (= (:storage-mode state) :google)
               (not (:android-mode? state))
               (= (:auth-status state) :ready)
               (not (str/blank? (:google-client-id state))))
        {:state state
         :effects [[:effect/google-silent-refresh {:client-id (:google-client-id state)
                                                   :hint (:user-email state)}]]}
        {:state state :effects []})

      :auth/google-token-received
      (let [[{:keys [access-token email expires-at silent? skip-reload?]}] args
            eff-email (or email (:user-email state))
            already-loaded? (and (= (:storage-mode state) :google)
                                 (some? (:spreadsheet-id state)))
            session-effect [:effect/save-session
                            (cond-> {:storage-mode :google
                                     :access-token access-token
                                     :expires-at expires-at
                                     :spreadsheet-id (:spreadsheet-id state)
                                     :sheet-title (:sheet-title state)
                                     :sheet-row-count (:sheet-row-count state)
                                     :ideas-sheet-title (:ideas-sheet-title state)
                                     :ideas-row-count (:ideas-row-count state)
                                     :habits-sheet-title (:habits-sheet-title state)
                                     :habits-row-count (:habits-row-count state)}
                              eff-email (assoc :user-email eff-email))]
            schedule-effect (when expires-at
                              [:effect/schedule-token-refresh {:expires-at expires-at}])
            entries-dirty? (unsynced-entries? state)
            ideas-dirty? (unsynced-ideas? state)
            habits-dirty? (unsynced-habits? state)
            settings-dirty? (boolean (:settings-dirty? state))
            any-dirty? (or entries-dirty? ideas-dirty? habits-dirty? settings-dirty?)]
        (if already-loaded?
          {:state (assoc state
                         :access-token access-token
                         :token-expires-at expires-at
                         :token-expired? false
                         :auth-popup-blocked? false
                         :user-email eff-email
                         :auth-status :ready
                         :auth-error nil
                         :sync-error nil
                         :sync-status (if (= (:sync-status state) :error) :synced (:sync-status state)))
           :effects (cond-> [session-effect]
                      schedule-effect (conj schedule-effect)
                      (and (not skip-reload?) entries-dirty?)
                      (conj [:effect/sync-entries {:immediate? true}])
                      (and (not skip-reload?) ideas-dirty?)
                      (conj [:effect/sync-ideas {:immediate? true}])
                      (and (not skip-reload?) habits-dirty?)
                      (conj [:effect/sync-habits {:immediate? true}])
                      (and (not skip-reload?) settings-dirty?)
                      (conj [:effect/sync-settings])
                      (and (not skip-reload?) (not any-dirty?))
                      (conj [:effect/load-or-create-sheet
                             {:access-token access-token
                              :spreadsheet-id (:spreadsheet-id state)
                              :user-email eff-email
                              :silent? (boolean silent?)}]))}
          {:state (assoc state
                         :storage-mode :google
                         :auth-status :loading-sheet
                         :auth-error nil
                         :access-token access-token
                         :token-expires-at expires-at
                         :token-expired? false
                         :auth-popup-blocked? false
                         :user-email eff-email)
           :effects (cond-> [session-effect
                             [:effect/load-or-create-sheet {:access-token access-token
                                                            :user-email eff-email}]]
                      schedule-effect (conj schedule-effect))}))

      :auth/restore-session
      (let [[{:keys [storage-mode access-token expires-at token-valid? user-email
                     spreadsheet-id sheet-title sheet-row-count cached-entries synced-entries
                     ideas-sheet-title ideas-row-count cached-ideas synced-ideas
                     habits-sheet-title habits-row-count cached-habits synced-habits
                     sheet-settings settings-dirty?]}] args]
        (cond
          (= storage-mode :demo)
          {:state (assoc state
                         :storage-mode :demo
                         :auth-status :ready
                         :sync-status :synced)
           :effects [[:effect/load-demo-entries {:today (:today state)}]]}

          (= storage-mode :google)
          (let [entries (if (seq cached-entries) (model/sort-entries cached-entries) [])
                base-entries (if (some? synced-entries) (model/sort-entries synced-entries) entries)
                ideas (if (seq cached-ideas) (model/sort-ideas cached-ideas) [])
                base-ideas (if (some? synced-ideas) (model/sort-ideas synced-ideas) ideas)
                habits (if (seq cached-habits) (model/sort-habits cached-habits) [])
                base-habits (if (some? synced-habits) (model/sort-habits synced-habits) habits)
                has-cache? (or (some? spreadsheet-id) (seq entries) (seq ideas) (seq habits))
                base-state (assoc state
                                  :storage-mode :google
                                  :auth-status (if (or token-valid? has-cache?) :ready :loading-sheet)
                                  :access-token (when token-valid? access-token)
                                  :token-expires-at (when token-valid? expires-at)
                                  :token-expired? (not token-valid?)
                                  :user-email (or user-email (:user-email state))
                                  :spreadsheet-id spreadsheet-id
                                  :sheet-title (or sheet-title "Entries")
                                  :sheet-row-count (or sheet-row-count (inc (count entries)))
                                  :ideas-sheet-title (or ideas-sheet-title "Aspirational")
                                  :ideas-row-count (or ideas-row-count (inc (count ideas)))
                                  :habits-sheet-title (or habits-sheet-title "Habit Stacks")
                                  :habits-row-count (or habits-row-count (inc (count habits)))
                                  :entries entries
                                  :synced-entries base-entries
                                  :ideas ideas
                                  :synced-ideas base-ideas
                                  :habits habits
                                  :synced-habits base-habits
                                  :sheet-settings (if (map? sheet-settings) sheet-settings (:sheet-settings state))
                                  :settings-dirty? (boolean settings-dirty?)
                                  :sync-status (if token-valid? :saving :idle))]
            (cond
              token-valid?
              {:state base-state
               :effects (cond-> [[:effect/scroll-to-today {:behavior "auto"}]
                                 [:effect/load-or-create-sheet {:access-token access-token
                                                                :spreadsheet-id spreadsheet-id
                                                                :user-email user-email
                                                                :silent? has-cache?}]]
                          expires-at (conj [:effect/schedule-token-refresh {:expires-at expires-at}]))}

              (not (str/blank? (:google-client-id state)))
              {:state (assoc base-state :sync-status :idle)
               :effects [[:effect/scroll-to-today {:behavior "auto"}]
                         [:effect/google-silent-refresh {:client-id (:google-client-id state)
                                                         :hint (or user-email (:user-email state))}]]}

              :else
              {:state (assoc base-state :auth-status :signed-out)
               :effects []}))

          :else
          {:state state :effects []}))

      :auth/silent-refresh-failed
      (let [[{:keys [token-still-valid? popup-blocked?]}] args
            ready? (= (:auth-status state) :ready)
            blocked? (boolean popup-blocked?)]
        (if token-still-valid?
          {:state state :effects []}
          {:state (cond-> (assoc state
                                 :token-expired? true
                                 :auth-popup-blocked? blocked?
                                 :sync-status (if ready? :error :idle)
                                 :sync-error (when ready?
                                               (if blocked?
                                                 "Session expired — click anywhere to reconnect and sync."
                                                 "Session expired — click Re-sign in to sync.")))
                    (not ready?)
                    (assoc :auth-status :signed-out
                           :auth-error (when blocked?
                                         "Session expired — click Sign in with Google to reconnect (allow popups for this site for automatic background refresh).")))
           :effects []}))

      :system/set-online
      (let [[online?] args
            is-offline? (not (boolean online?))
            next-state (assoc state :offline? is-offline?)]
        (if (or is-offline?
                (not= (:storage-mode state) :google)
                (not= (:auth-status state) :ready))
          {:state next-state :effects []}
          (let [entries-dirty? (unsynced-entries? next-state)
                ideas-dirty? (unsynced-ideas? next-state)
                habits-dirty? (unsynced-habits? next-state)
                settings-dirty? (boolean (:settings-dirty? next-state))
                any-dirty? (or entries-dirty? ideas-dirty? habits-dirty? settings-dirty?)]
            {:state next-state
             :effects (cond
                        (:android-mode? state)
                        [[:effect/android-refresh]]

                        (or (:token-expired? state) (str/blank? (or (:access-token state) "")))
                        [[:effect/google-silent-refresh {:client-id (:google-client-id state)
                                                         :hint (:user-email state)}]]

                        any-dirty?
                        (cond-> []
                          entries-dirty? (conj [:effect/sync-entries {:immediate? true}])
                          ideas-dirty? (conj [:effect/sync-ideas {:immediate? true}])
                          habits-dirty? (conj [:effect/sync-habits {:immediate? true}])
                          settings-dirty? (conj [:effect/sync-settings]))

                        :else
                        [[:effect/load-or-create-sheet {:access-token (:access-token state)
                                                        :spreadsheet-id (:spreadsheet-id state)
                                                        :user-email (:user-email state)
                                                        :silent? true}]])})))

      :system/check-day-rollover
      (let [[new-today] args]
        (if (or (not (dates/valid-date? new-today))
                (= new-today (:today state)))
          {:state state :effects []}
          (let [ready? (= (:auth-status state) :ready)
                idle-editor? (and (nil? (:editing-id state)) (nil? (:composer state)))
                can-refresh? (and ready?
                                  (= (:storage-mode state) :google)
                                  (not (:android-mode? state))
                                  (not (:dirty? state))
                                  (some? (:access-token state))
                                  (not (:token-expired? state)))]
            {:state (assoc state :today new-today)
             :effects (cond-> []
                        (and ready? idle-editor?)
                        (conj [:effect/scroll-to-today {:behavior "smooth"}])
                        can-refresh?
                        (conj [:effect/load-or-create-sheet
                               {:access-token (:access-token state)
                                :spreadsheet-id (:spreadsheet-id state)
                                :user-email (:user-email state)
                                :silent? true}]))})))

      :auth/google-error
      (let [[message] args]
        {:state (assoc state
                       :auth-status (if (= (:auth-status state) :ready) :ready :signed-out)
                       :auth-error message)
         :effects []})

      :auth/enter-demo-mode
      {:state (assoc state
                     :storage-mode :demo
                     :auth-status :ready
                     :auth-error nil
                     :sync-status :synced
                     :sync-error nil)
       :effects [[:effect/save-session {:storage-mode :demo}]
                 (if (:android-mode? state)
                   [:effect/android-enter-demo]
                   [:effect/load-demo-entries {:today (:today state)}])]}

      :demo/entries-loaded
      (let [[entries ideas habits] args
            sorted (model/sort-entries entries)
            sorted-ideas (model/sort-ideas (or ideas []))
            sorted-habits (model/sort-habits (or habits []))
            next-colors (model/ensure-tag-colors (concat sorted sorted-ideas) (:tag-colors state))]
        {:state (assoc state
                       :entries sorted
                       :ideas sorted-ideas
                       :habits sorted-habits
                       :tag-colors next-colors
                       :sync-status :synced)
         :effects (cond-> [[:effect/scroll-to-today {:behavior "auto"}]]
                    (not= next-colors (:tag-colors state))
                    (conj [:effect/save-tag-colors next-colors]))})

      :auth/sign-out
      {:state (assoc (initial-state {:today (:today state)
                                     :client-id (:google-client-id state)
                                     :hide-completed? (:hide-completed? state)
                                     :ideas-panel-position (:ideas-panel-position state)
                                     :ideas-panel-collapsed? (:ideas-panel-collapsed? state)
                                     :habits-panel-collapsed? (:habits-panel-collapsed? state)
                                     :android-mode? (:android-mode? state)
                                     :tag-mru (:tag-mru state)
                                     :tag-colors (:tag-colors state)})
                     :auth-status :signed-out)
       :effects (into [[:effect/clear-session]]
                      (cond
                        (:android-mode? state) [[:effect/android-sign-out]]
                        (:access-token state) [[:effect/google-revoke-token (:access-token state)]]
                        :else []))}

      :android/open-settings
      {:state state
       :effects [[:effect/android-open-settings]]}

      :android/send-test-notifications
      {:state state
       :effects [[:effect/android-send-test-notifications]]}

      :android/state-pushed
      (let [[{:keys [storage-mode auth-status entries ideas habits spreadsheet-id sheet-title
                     ideas-sheet-title habits-sheet-title settings-sheet-title ideas-panel-position
                     ideas-panel-collapsed? habits-panel-collapsed? theme offline? pending-sync?
                     sync-status sync-error auth-error scroll-to-today?]}] args
            next-status (or auth-status (:auth-status state))
            becoming-ready? (and (not= (:auth-status state) :ready)
                                 (= next-status :ready))
            sorted-entries (when (some? entries) (model/sort-entries entries))
            sorted-ideas (when (some? ideas) (model/sort-ideas ideas))
            sorted-habits (when (some? habits) (model/sort-habits habits))
            ;; Preserve in-progress debounced typing in the WebView via 3-way merge when Kotlin pushes updates
            eff-entries (when (some? sorted-entries)
                          (if (and (:dirty? state) (some? (:synced-entries state)))
                            (model/merge-entries (:synced-entries state) (:entries state) sorted-entries)
                            sorted-entries))
            eff-ideas (when (some? sorted-ideas)
                        (if (and (:ideas-dirty? state) (some? (:synced-ideas state)))
                          (model/merge-ideas (:synced-ideas state) (:ideas state) sorted-ideas)
                          sorted-ideas))
            eff-habits (when (some? sorted-habits)
                         (if (and (:habits-dirty? state) (some? (:synced-habits state)))
                           (model/merge-habits (:synced-habits state) (:habits state) sorted-habits)
                           sorted-habits))
            entries-still-dirty? (boolean (and (some? eff-entries) (not= eff-entries sorted-entries)))
            ideas-still-dirty? (boolean (and (some? eff-ideas) (not= eff-ideas sorted-ideas)))
            habits-still-dirty? (boolean (and (some? eff-habits) (not= eff-habits sorted-habits)))
            all-for-colors (concat (or eff-entries (:entries state))
                                   (or eff-ideas (:ideas state)))
            next-colors (if (or (some? eff-entries) (some? eff-ideas))
                          (model/ensure-tag-colors all-for-colors (:tag-colors state))
                          (:tag-colors state))]
        {:state (cond-> state
                  (some? storage-mode) (assoc :storage-mode storage-mode)
                  (some? auth-status) (assoc :auth-status auth-status)
                  (some? eff-entries) (assoc :entries eff-entries)
                  (some? sorted-entries) (assoc :synced-entries sorted-entries)
                  (some? eff-ideas) (assoc :ideas eff-ideas)
                  (some? sorted-ideas) (assoc :synced-ideas sorted-ideas)
                  (some? eff-habits) (assoc :habits eff-habits)
                  (some? sorted-habits) (assoc :synced-habits sorted-habits)
                  (or (some? eff-entries) (some? eff-ideas)) (assoc :tag-colors next-colors)
                  (some? spreadsheet-id) (assoc :spreadsheet-id spreadsheet-id)
                  (some? sheet-title) (assoc :sheet-title sheet-title)
                  (some? ideas-sheet-title) (assoc :ideas-sheet-title ideas-sheet-title)
                  (some? habits-sheet-title) (assoc :habits-sheet-title habits-sheet-title)
                  (some? settings-sheet-title) (assoc :settings-sheet-title settings-sheet-title)
                  (some? ideas-panel-position) (assoc :ideas-panel-position (model/normalize-ideas-panel-position ideas-panel-position))
                  (some? ideas-panel-collapsed?) (assoc :ideas-panel-collapsed? (boolean ideas-panel-collapsed?))
                  (some? habits-panel-collapsed?) (assoc :habits-panel-collapsed? (boolean habits-panel-collapsed?))
                  (some? theme) (assoc :theme (model/normalize-theme theme))
                  (some? offline?) (assoc :offline? (boolean offline?))
                  (some? sync-status) (assoc :sync-status sync-status)
                  (contains? (first args) :sync-error) (assoc :sync-error sync-error)
                  (contains? (first args) :auth-error) (assoc :auth-error auth-error)
                  (and (= sync-status :synced) (not pending-sync?))
                  (assoc :dirty? entries-still-dirty?
                         :ideas-dirty? ideas-still-dirty?
                         :habits-dirty? habits-still-dirty?))
         :effects (cond-> []
                    (not= next-colors (:tag-colors state)) (conj [:effect/save-tag-colors next-colors])
                    (or becoming-ready? scroll-to-today?) (conj [:effect/scroll-to-today {:behavior "auto"}]))})

      ;; --- Feed View Controls & Tag Filter ---
      :ui/toggle-ideas-panel-collapsed
      (apply-panel-pref state {:ideas-collapsed? (not (:ideas-panel-collapsed? state))} now)

      :ui/toggle-icebox-ideas
      {:state (update state :icebox-ideas-expanded? not)
       :effects []}

      :ui/toggle-done-ideas
      {:state (update state :done-ideas-expanded? not)
       :effects []}

      :ui/toggle-habits-panel-collapsed
      (apply-panel-pref state {:habits-collapsed? (not (:habits-panel-collapsed? state))} now)

      :ui/toggle-ideas-panel-position
      (apply-panel-pref state
                        {:position (if (= (:ideas-panel-position state) :left) :right :left)}
                        now)

      :ui/set-ideas-panel-position
      (let [[pos] args]
        (apply-panel-pref state {:position pos} now))

      :ui/set-theme
      (let [[theme-id] args]
        (apply-panel-pref state {:theme theme-id} now))

      :ui/toggle-hide-completed
      (let [next-val (not (:hide-completed? state))]
        {:state (assoc state :hide-completed? next-val)
         :effects [[:effect/save-prefs {:hide-completed? next-val}]]})

      :ui/toggle-tag-filter-menu
      {:state (assoc state
                     :tag-filter-open? (not (:tag-filter-open? state))
                     :open-dropdown nil)
       :effects []}

      :ui/open-tag-filter-menu
      {:state (assoc state :tag-filter-open? true :open-dropdown nil)
       :effects []}

      :ui/close-tag-filter-menu
      {:state (assoc state :tag-filter-open? false :color-picker-tag nil)
       :effects []}

      :ui/open-dropdown
      (let [[which] args]
        {:state (assoc state :open-dropdown which :tag-filter-open? false)
         :effects []})

      :ui/close-dropdown
      (let [[which] args]
        {:state (if (or (nil? which) (= (:open-dropdown state) which))
                  (assoc state :open-dropdown nil)
                  state)
         :effects []})

      :ui/toggle-dropdown
      (let [[which] args]
        {:state (assoc state
                       :open-dropdown (if (= (:open-dropdown state) which) nil which)
                       :tag-filter-open? false)
         :effects []})

      :ui/set-type-filter
      (let [[raw-type] args]
        {:state (assoc state
                       :active-type (model/normalize-type-filter raw-type)
                       :open-dropdown nil)
         :effects []})

      :ui/clear-type-filter
      {:state (assoc state :active-type nil :open-dropdown nil)
       :effects []}

      :ui/clear-all-filters
      {:state (assoc state
                     :active-type nil
                     :active-tags #{}
                     :tag-filter-open? false
                     :open-dropdown nil
                     :color-picker-tag nil)
       :effects []}

      :ui/toggle-tag-filter
      (let [[raw-tag] args
            tag (model/normalize-tag raw-tag)]
        (if-not tag
          {:state state :effects []}
          (let [active (:active-tags state)
                adding? (not (contains? active tag))
                next-active (if adding? (conj active tag) (disj active tag))
                [next-state mru-eff] (if adding?
                                       (bump-tag-mru state tag now)
                                       [state nil])]
            {:state (assoc next-state :active-tags next-active)
             :effects (if mru-eff [mru-eff] [])})))

      :ui/clear-tag-filter
      {:state (assoc state :active-tags #{} :tag-filter-open? false :color-picker-tag nil)
       :effects []}

      :tag/toggle-color-picker
      (let [[tag] args]
        {:state (update state :color-picker-tag #(if (= % tag) nil tag))
         :effects []})

      :tag/set-color
      (let [[raw-tag color-key] args
            tag (model/normalize-tag raw-tag)
            norm-color (model/normalize-tag-color color-key)]
        (if (and tag norm-color)
          (let [next-colors (assoc (or (:tag-colors state) {}) tag norm-color)]
            {:state (assoc state :tag-colors next-colors :color-picker-tag nil)
             :effects [[:effect/save-tag-colors next-colors]]})
          {:state state :effects []}))

      :tag/cycle-color
      (let [[raw-tag] args
            tag (model/normalize-tag raw-tag)]
        (if tag
          (let [next-c (model/next-tag-color tag (:tag-colors state))
                next-colors (assoc (or (:tag-colors state) {}) tag next-c)]
            {:state (assoc state :tag-colors next-colors)
             :effects [[:effect/save-tag-colors next-colors]]})
          {:state state :effects []}))

      :ui/scroll-to-today
      {:state (assoc state :active-mobile-pane :stream)
       :effects [[:effect/scroll-to-today {:behavior "smooth"}]]}

      :ui/set-mobile-pane
      (let [[pane] args
            safe-pane (if (= pane :ideas) :ideas :stream)]
        (if (= safe-pane (:active-mobile-pane state))
          {:state state :effects []}
          {:state (assoc state
                         :active-mobile-pane safe-pane
                         :open-dropdown nil
                         :tag-filter-open? false)
           :effects (flush-dirty-effects state)}))

      :ui/load-earlier-days
      {:state (update state :window-before + 30)
       :effects []}

      :ui/load-later-days
      {:state (update state :window-after + 30)
       :effects []}

      :ui/dismiss-toast
      {:state (assoc state :toast nil)
       :effects []}

      :ui/undo-delete
      (if-let [deleted (:last-deleted state)]
        {:state (assoc state
                       :entries (model/sort-entries (conj (:entries state) deleted))
                       :last-deleted nil
                       :toast nil)
         :effects [[:effect/sync-entries {:immediate? true}]]}
        {:state state :effects []})

      :ui/undo-delete-idea
      (if-let [deleted (:last-deleted-idea state)]
        {:state (assoc state
                       :ideas (model/sort-ideas (conj (:ideas state) deleted))
                       :last-deleted-idea nil
                       :toast nil)
         :effects [[:effect/sync-ideas {:immediate? true}]]}
        {:state state :effects []})

      :ui/undo-delete-habit
      (if-let [deleted (:last-deleted-habit state)]
        {:state (assoc state
                       :habits (model/sort-habits (conj (:habits state) deleted))
                       :last-deleted-habit nil
                       :toast nil)
         :effects [[:effect/sync-habits {:immediate? true}]]}
        {:state state :effects []})

      :ui/undo-move-to-ideas
      (if-let [{:keys [entry idea-id]} (:last-moved-to-ideas state)]
        {:state (assoc state
                       :entries (model/sort-entries (conj (:entries state) entry))
                       :ideas (model/remove-idea-by-id (:ideas state) idea-id)
                       :last-moved-to-ideas nil
                       :toast nil)
         :effects [[:effect/sync-entries {:immediate? true}]
                   [:effect/sync-ideas {:immediate? true}]]}
        {:state state :effects []})

      :ui/undo-move-to-stream
      (if-let [{:keys [idea entry-id]} (:last-moved-to-stream state)]
        {:state (assoc state
                       :ideas (model/sort-ideas (conj (:ideas state) idea))
                       :entries (model/remove-entry-by-id (:entries state) entry-id)
                       :last-moved-to-stream nil
                       :toast nil)
         :effects [[:effect/sync-ideas {:immediate? true}]
                   [:effect/sync-entries {:immediate? true}]]}
        {:state state :effects []})

      :ui/undo-complete-task
      (let [[id display-date] args]
        {:state (assoc state
                       :entries (model/toggle-task-completion (:entries state) id display-date now)
                       :toast nil)
         :effects [[:effect/sync-entries {:immediate? true}]]})

      :ui/undo-end-series
      (if-let [prev-entry (:last-ended-series state)]
        {:state (assoc state
                       :entries (model/sort-entries
                                 (model/update-entry-by-id (:entries state) (:id prev-entry) (constantly prev-entry)))
                       :last-ended-series nil
                       :toast nil)
         :effects [[:effect/sync-entries {:immediate? true}]]}
        {:state state :effects []})

      :ui/undo-move
      (if-let [{:keys [id from-date from-order]} (:last-moved state)]
        {:state (assoc state
                       :entries (model/sort-entries
                                 (model/update-entry-by-id
                                  (:entries state) id
                                  #(assoc % :date from-date :order from-order :updated-at now)))
                       :last-moved nil
                       :toast nil)
         :effects [[:effect/sync-entries {:immediate? true}]]}
        {:state state :effects []})

      ;; --- Animations ---
      :anim/clear-completed
      (let [[occ-key] args]
        {:state (update state :animating-completed disj occ-key)
         :effects []})

      :anim/clear-moved
      (let [[id] args]
        {:state (update state :animating-moved disj id)
         :effects []})

      ;; --- Entry Selection, Hover-to-Edit & Editing ---
      :entry/hover-enter
      (let [[id occ-key] args
            eff-occ (or occ-key id)]
        (cond
          ;; Never steal focus while typing in a pinned editor, while dragging, or while composing
          (or (:editing-pinned? state)
              (:editing-idea-pinned? state)
              (:editing-habit-pinned? state)
              (some? (:dragging-id state))
              (some? (:dragging-idea-id state))
              (some? (:dragging-habit-id state))
              (some? (:composer state))
              (some? (:idea-composer state))
              (some? (:habit-composer state))
              (:android-mode? state))
          {:state state :effects []}

          (and (= (:editing-id state) id)
               (= (:editing-occ-key state) eff-occ)
               (nil? (:editing-idea-id state))
               (nil? (:editing-habit-id state)))
          {:state state :effects []}

          :else
          {:state (assoc state
                         :editing-id id
                         :editing-occ-key eff-occ
                         :editing-pinned? false
                         :editing-idea-id nil
                         :editing-idea-pinned? false
                         :editing-habit-id nil
                         :editing-habit-pinned? false
                         :open-dropdown nil
                         :entry-tag-input ""
                         :idea-tag-input ""
                         :tag-filter-open? false
                         :dirty? false
                         :ideas-dirty? false
                         :habits-dirty? false)
           :effects (flush-dirty-effects state)}))

      :entry/hover-leave
      ;; Entries stay active when moving onto other parts of the page and only
      ;; unhover when another entry is hovered (or explicitly closed).
      {:state state :effects []}

      :entry/pin-editor
      {:state (assoc state :editing-pinned? true)
       :effects []}

      :entry/unpin-editor
      {:state (assoc state :editing-pinned? false)
       :effects []}

      :entry/select
      (let [[id occ-key] args
            eff-occ (or occ-key id)
            pin? (boolean (:android-mode? state))]
        (if (and (= (:editing-id state) id)
                 (= (:editing-occ-key state) eff-occ)
                 (nil? (:editing-idea-id state))
                 (nil? (:editing-habit-id state)))
          {:state (assoc state :editing-pinned? pin? :tag-filter-open? false :active-mobile-pane :stream) :effects []}
          {:state (assoc state
                         :editing-id id
                         :editing-occ-key eff-occ
                         :editing-pinned? pin?
                         :editing-idea-id nil
                         :editing-idea-pinned? false
                         :editing-habit-id nil
                         :editing-habit-pinned? false
                         :open-dropdown nil
                         :entry-tag-input ""
                         :idea-tag-input ""
                         :composer nil
                         :idea-composer nil
                         :habit-composer nil
                         :tag-filter-open? false
                         :active-mobile-pane :stream
                         :dirty? false
                         :ideas-dirty? false
                         :habits-dirty? false)
           :effects (flush-dirty-effects state)}))

      :entry/close-editor
      (if (and (nil? (:editing-id state))
               (nil? (:editing-idea-id state))
               (nil? (:editing-habit-id state))
               (not (:tag-filter-open? state))
               (nil? (:open-dropdown state)))
        {:state state :effects []}
        {:state (assoc state
                       :editing-id nil
                       :editing-occ-key nil
                       :editing-pinned? false
                       :editing-idea-id nil
                       :editing-idea-pinned? false
                       :editing-habit-id nil
                       :editing-habit-pinned? false
                       :open-dropdown nil
                       :entry-tag-input ""
                       :idea-tag-input ""
                       :tag-filter-open? false
                       :color-picker-tag nil
                       :dirty? false
                       :ideas-dirty? false
                       :habits-dirty? false)
         :effects (flush-dirty-effects state)})

      :entry/editor-keydown
      (let [[key meta-or-ctrl?] args]
        (cond
          (= key "Escape")
          (plan-action state [:entry/close-editor])

          (and (= key "Enter") meta-or-ctrl?)
          (plan-action state [:entry/close-editor])

          :else
          {:state state :effects []}))

      :entry/update-field
      (let [[id field value] args
            entries (:entries state)
            entry (model/find-entry entries id)]
        (if-not entry
          {:state state :effects []}
          (let [date-changed? (and (= field :date)
                                   (dates/valid-date? value)
                                   (not= value (:date entry)))
                updated-entries
                (model/update-entry-by-id
                 entries id
                 (fn [e]
                   (case field
                     :text
                     (assoc e :text (or value "") :updated-at now)

                     :date
                     (if (dates/valid-date? value)
                       (let [changed? (not= value (:date e))
                             new-order (if changed?
                                         (model/next-order-for-day entries value)
                                         (:order e))]
                         (assoc e :date value :order new-order :updated-at now))
                       e)

                     :time
                     (assoc e :time (dates/normalize-time value) :updated-at now)

                     :type
                     (let [new-type (model/normalize-type value)]
                       (if (= new-type (:type e))
                         e
                         (assoc e
                                :type new-type
                                :time (if (= new-type :event) (:time e) "")
                                :completed (if (= new-type :task) (boolean (:completed e)) false)
                                :recurrence (if (model/recurrence-supported? new-type) (or (:recurrence e) "") "")
                                :completed-dates (if (= new-type :task) (or (:completed-dates e) #{}) #{})
                                :updated-at now)))

                     :recurrence
                     (let [rec (if (model/recurrence-supported? (:type e))
                                 (dates/normalize-recurrence value)
                                 "")]
                       (assoc e
                              :recurrence rec
                              :completed (if (and (= (:type e) :task) (str/blank? rec)) (boolean (:completed e)) false)
                              :completed-dates (if (and (= (:type e) :task) (not (str/blank? rec)))
                                                 (or (:completed-dates e) #{})
                                                 #{})
                              :updated-at now))

                     :completed
                     (assoc e :completed (boolean value) :updated-at now)

                     e)))
                text-edit? (= field :text)]
            {:state (cond-> (assoc state
                                   :entries (model/sort-entries updated-entries)
                                   :dirty? (if text-edit? true (:dirty? state)))
                      date-changed? (update :animating-moved conj id))
             :effects (cond-> [[:effect/sync-entries (if text-edit?
                                                       {:debounced? true}
                                                       {:immediate? true})]]
                        date-changed? (conj [:effect/clear-animation :moved id 650]))})))

      :entry/set-recurrence-mode
      (let [[id mode display-date] args
            entry (model/find-entry (:entries state) id)]
        (if (or (nil? entry) (not (model/recurrence-supported? (:type entry))))
          {:state state :effects []}
          (let [anchor (or (dates/normalize-date display-date) (:date entry))
                new-rec (resolve-recurrence-mode (:recurrence entry) mode anchor)
                turning-off? (str/blank? new-rec)
                updated (model/update-entry-by-id
                         (:entries state) id
                         (fn [e]
                           (assoc e
                                  :date (if turning-off? anchor (:date e))
                                  :recurrence new-rec
                                  :completed (if (and (= (:type e) :task) turning-off?)
                                               (model/completed-on-date? e anchor)
                                               false)
                                  :completed-dates (if (and (= (:type e) :task) (not turning-off?))
                                                     (or (:completed-dates e) #{})
                                                     #{})
                                  :updated-at now)))
                was-overdue? (and (string? (:editing-occ-key state))
                                  (str/starts-with? (:editing-occ-key state) "overdue::"))
                next-occ (let [base (if turning-off? id (str id "@" anchor))]
                           (if was-overdue? (str "overdue::" base) base))]
            {:state (assoc state
                           :entries (model/sort-entries updated)
                           :open-dropdown nil
                           :editing-occ-key (if (= (:editing-id state) id) next-occ (:editing-occ-key state)))
             :effects [[:effect/sync-entries {:immediate? true}]]})))

      :entry/update-custom-recurrence
      (let [[id field val display-date] args
            entry (model/find-entry (:entries state) id)]
        (if (or (nil? entry) (not (model/recurrence-supported? (:type entry))))
          {:state state :effects []}
          (let [anchor (or (dates/normalize-date display-date) (:date entry))
                new-rec (apply-custom-recurrence-edit (:recurrence entry) anchor field val)
                updated (model/update-entry-by-id
                         (:entries state) id
                         #(assoc % :recurrence new-rec :updated-at now))]
            {:state (assoc state :entries (model/sort-entries updated))
             :effects [[:effect/sync-entries {:immediate? true}]]})))

      :entry/toggle-recurrence-day
      (let [[id day-key display-date] args
            entry (model/find-entry (:entries state) id)]
        (if (or (nil? entry) (not (model/recurrence-supported? (:type entry))))
          {:state state :effects []}
          (let [anchor (or (dates/normalize-date display-date) (:date entry))
                curr-days (dates/parse-recurrence-days (:recurrence entry))
                next-days (if (contains? curr-days day-key)
                            (disj curr-days day-key)
                            (conj curr-days day-key))
                new-rec (dates/format-recurrence-days next-days)
                turning-off? (str/blank? new-rec)
                updated (model/update-entry-by-id
                         (:entries state) id
                         (fn [e]
                           (assoc e
                                  :date (if turning-off? anchor (:date e))
                                  :recurrence new-rec
                                  :completed (if (and (= (:type e) :task) turning-off?)
                                               (model/completed-on-date? e anchor)
                                               false)
                                  :completed-dates (if (and (= (:type e) :task) (not turning-off?))
                                                     (or (:completed-dates e) #{})
                                                     #{})
                                  :updated-at now)))
                was-overdue? (and (string? (:editing-occ-key state))
                                  (str/starts-with? (:editing-occ-key state) "overdue::"))
                next-occ (let [base (if turning-off? id (str id "@" anchor))]
                           (if was-overdue? (str "overdue::" base) base))]
            {:state (assoc state
                           :entries (model/sort-entries updated)
                           :open-dropdown nil
                           :editing-occ-key (if (= (:editing-id state) id) next-occ (:editing-occ-key state)))
             :effects [[:effect/sync-entries {:immediate? true}]]})))

      :entry/set-tag-input
      (let [[val] args]
        {:state (assoc state :entry-tag-input (or val ""))
         :effects []})

      :entry/add-tag
      (let [[id raw-tag] args
            tag (model/normalize-tag raw-tag)
            entry (model/find-entry (:entries state) id)]
        (if (and entry tag)
          (let [updated (model/update-entry-by-id
                         (:entries state) id
                         #(assoc % :tags (model/normalize-tags (conj (:tags %) tag)) :updated-at now))
                next-colors (model/assign-tag-color-if-new (:entries state) (:tag-colors state) tag)
                colors-changed? (not= next-colors (:tag-colors state))
                [next-state mru-eff] (bump-tag-mru state tag now)]
            {:state (assoc next-state
                           :entries updated
                           :tag-colors next-colors
                           :open-dropdown nil
                           :entry-tag-input "")
             :effects (cond-> [mru-eff [:effect/sync-entries {:immediate? true}]]
                        colors-changed? (conj [:effect/save-tag-colors next-colors]))})
          {:state (assoc state :entry-tag-input "") :effects []}))

      :entry/tag-keydown
      (let [[id key] args]
        (if (= key "Enter")
          (plan-action state [:entry/add-tag id (:entry-tag-input state)])
          {:state state :effects []}))

      :entry/remove-tag
      (let [[id tag] args
            updated (model/update-entry-by-id
                     (:entries state) id
                     #(assoc % :tags (vec (remove (fn [t] (= t tag)) (:tags %))) :updated-at now))]
        {:state (assoc state :entries updated)
         :effects [[:effect/sync-entries {:immediate? true}]]})

      :entry/toggle-task
      (let [[id display-date] args
            entry (model/find-entry (:entries state) id)]
        (if (and entry (= (:type entry) :task))
          (let [d (or (dates/normalize-date display-date) (:date entry))
                was-done? (model/completed-on-date? entry d)
                now-done? (not was-done?)
                occ-key (model/occurrence-key entry d)
                updated (model/toggle-task-completion (:entries state) id d now)
                hidden-toast (when (and now-done?
                                        (:hide-completed? state)
                                        (not= (:editing-id state) id))
                               {:message "Task completed (hidden)"
                                :undo-task-id id
                                :undo-task-date d})]
            {:state (cond-> (assoc state :entries updated)
                      now-done? (update :animating-completed conj occ-key)
                      hidden-toast (assoc :toast hidden-toast))
             :effects (cond-> [[:effect/sync-entries {:immediate? true}]]
                        now-done? (conj [:effect/clear-animation :completed occ-key 420]))})
          {:state state :effects []}))

      :entry/complete-and-end-series
      (let [[id display-date] args
            entry (model/find-entry (:entries state) id)]
        (if (and entry (model/recurring-task? entry))
          (let [d (or (dates/normalize-date display-date) (:date entry))
                occ-key (model/occurrence-key entry d)
                updated (model/complete-and-end-recurring-task (:entries state) id d now)]
            {:state (-> state
                        (assoc :entries (model/sort-entries updated)
                               :editing-id nil
                               :editing-occ-key nil
                               :editing-pinned? false
                               :open-dropdown nil
                               :dirty? false
                               :last-ended-series entry
                               :toast {:message (str "Completed & stopped after " (dates/format-short-date d))
                                       :undo-end-series? true})
                        (update :animating-completed conj occ-key))
             :effects [[:effect/sync-entries {:immediate? true}]
                       [:effect/clear-animation :completed occ-key 420]]})
          {:state state :effects []}))

      :entry/delete
      (let [[id] args
            entry (model/find-entry (:entries state) id)]
        (if-not entry
          {:state state :effects []}
          {:state (assoc state
                         :entries (model/remove-entry-by-id (:entries state) id)
                         :editing-id (when (not= (:editing-id state) id) (:editing-id state))
                         :dirty? false
                         :last-deleted entry
                         :toast {:message "Entry deleted" :undo-delete? true})
           :effects [[:effect/sync-entries {:immediate? true}]]}))

      :entry/move-to-ideas
      (let [[id target-idea-id] args
            entry (model/find-entry (:entries state) id)]
        (if-not entry
          {:state state :effects []}
          (let [idea (model/entry->idea entry (model/next-idea-order (:ideas state)) now)
                next-ideas (model/insert-idea-at-target (:ideas state) idea target-idea-id now)
                next-entries (model/remove-entry-by-id (:entries state) id)]
            {:state (assoc state
                           :entries next-entries
                           :ideas next-ideas
                           :editing-id nil
                           :editing-occ-key nil
                           :editing-pinned? false
                           :dragging-id nil
                           :drag-over-id nil
                           :drag-over-date nil
                           :drag-over-idea-id nil
                           :drag-over-ideas-panel? false
                           :dirty? false
                           :ideas-dirty? false
                           :last-moved-to-ideas {:entry entry :idea-id (:id idea)}
                           :toast {:message "Moved to Aspirational" :undo-move-to-ideas? true})
             :effects [[:effect/sync-entries {:immediate? true}]
                       [:effect/sync-ideas {:immediate? true}]]})))

      ;; --- Observation Ordering & Universal Drag-and-Drop (Within-Day, Cross-Day, & Cross-List) ---
      :entry/move-observation
      (let [[id direction] args
            updated (model/reorder-observation (:entries state) id direction now)]
        (if (= updated (:entries state))
          {:state state :effects []}
          {:state (assoc state :entries (model/sort-entries updated))
           :effects [[:effect/sync-entries {:immediate? true}]]}))

      :entry/drag-start
      (let [[id] args]
        {:state (assoc state
                       :dragging-id id
                       :dragging-idea-id nil
                       :drag-over-id nil
                       :drag-over-date nil
                       :drag-over-idea-id nil
                       :drag-over-ideas-panel? false
                       :open-dropdown nil)
         :effects []})

      :entry/drag-over-day
      (let [[target-date] args
            dragged (model/find-entry (:entries state) (:dragging-id state))
            dragged-idea (model/find-idea (:ideas state) (:dragging-idea-id state))]
        (cond
          (and dragged-idea (dates/valid-date? target-date))
          {:state (assoc state :drag-over-date target-date :drag-over-id nil :drag-over-ideas-panel? false)
           :effects []}

          (and dragged
               (dates/valid-date? target-date)
               (not= (:date dragged) target-date))
          {:state (assoc state :drag-over-date target-date :drag-over-id nil :drag-over-ideas-panel? false)
           :effects []}

          :else
          {:state (assoc state :drag-over-date nil)
           :effects []}))

      :entry/drag-leave-day
      (let [[date] args]
        (if (= (:drag-over-date state) date)
          {:state (assoc state :drag-over-date nil)
           :effects []}
          {:state state :effects []}))

      :entry/drop-on-day
      (let [[target-date] args
            dragged-idea-id (:dragging-idea-id state)
            dragged-id (:dragging-id state)
            dragged (model/find-entry (:entries state) dragged-id)]
        (cond
          (and dragged-idea-id (dates/valid-date? target-date))
          (plan-action state [:idea/move-to-stream dragged-idea-id target-date])

          (and dragged
               (dates/valid-date? target-date)
               (not= (:date dragged) target-date))
          (let [updated (model/move-entry-to-date (:entries state) dragged-id target-date now)]
            {:state (-> state
                        (assoc :entries updated
                               :dragging-id nil
                               :dragging-idea-id nil
                               :drag-over-id nil
                               :drag-over-date nil
                               :drag-over-idea-id nil
                               :drag-over-ideas-panel? false
                               :editing-id nil
                               :editing-occ-key nil
                               :editing-pinned? false
                               :last-moved {:id dragged-id
                                            :from-date (:date dragged)
                                            :from-order (:order dragged)}
                               :toast {:message (str "Moved to " (dates/format-short-date target-date))
                                       :undo-move? true})
                        (update :animating-moved conj dragged-id))
             :effects [[:effect/sync-entries {:immediate? true}]
                       [:effect/clear-animation :moved dragged-id 650]]})

          :else
          {:state (assoc state
                         :dragging-id nil
                         :dragging-idea-id nil
                         :drag-over-id nil
                         :drag-over-date nil
                         :drag-over-idea-id nil
                         :drag-over-ideas-panel? false
                         :editing-id nil
                         :editing-occ-key nil
                         :editing-pinned? false)
           :effects []}))

      :entry/drag-over
      (let [[target-id] args
            dragged (model/find-entry (:entries state) (:dragging-id state))
            dragged-idea (model/find-idea (:ideas state) (:dragging-idea-id state))
            target (model/find-entry (:entries state) target-id)]
        (cond
          (and dragged-idea target)
          {:state (assoc state :drag-over-date (:date target) :drag-over-id target-id :drag-over-ideas-panel? false)
           :effects []}

          (or (nil? dragged) (nil? target) (= (:id dragged) (:id target)))
          {:state state :effects []}

          (= (:date dragged) (:date target))
          {:state (assoc state :drag-over-id target-id :drag-over-date nil :drag-over-ideas-panel? false)
           :effects []}

          :else
          {:state (assoc state :drag-over-date (:date target) :drag-over-id target-id :drag-over-ideas-panel? false)
           :effects []}))

      :entry/drop
      (let [[target-id] args
            dragged-idea-id (:dragging-idea-id state)
            target (model/find-entry (:entries state) target-id)]
        (if (and dragged-idea-id target)
          (plan-action state [:idea/move-to-stream dragged-idea-id (:date target)])
          (let [dragged-id (:dragging-id state)
                dragged (model/find-entry (:entries state) dragged-id)
                updated (model/move-entry-to-target (:entries state) dragged-id target-id now)
                changed? (not= updated (:entries state))
                date-changed? (and changed? dragged target (not= (:date dragged) (:date target)))]
            {:state (cond-> (assoc state
                                   :entries (model/sort-entries updated)
                                   :dragging-id nil
                                   :dragging-idea-id nil
                                   :drag-over-id nil
                                   :drag-over-date nil
                                   :drag-over-idea-id nil
                                   :drag-over-ideas-panel? false
                                   :editing-id nil
                                   :editing-occ-key nil
                                   :editing-pinned? false)
                      date-changed?
                      (-> (assoc :last-moved {:id dragged-id
                                              :from-date (:date dragged)
                                              :from-order (:order dragged)}
                                 :toast {:message (str "Moved to " (dates/format-short-date (:date target)))
                                         :undo-move? true})
                          (update :animating-moved conj dragged-id)))
             :effects (cond-> []
                        changed? (conj [:effect/sync-entries {:immediate? true}])
                        date-changed? (conj [:effect/clear-animation :moved dragged-id 650]))})))

      :entry/drag-end
      {:state (assoc state
                     :dragging-id nil
                     :dragging-idea-id nil
                     :drag-over-id nil
                     :drag-over-date nil
                     :drag-over-idea-id nil
                     :drag-over-ideas-panel? false
                     :editing-id nil
                     :editing-occ-key nil
                     :editing-pinned? false)
       :effects []}

      ;; --- Entry Composer (Create) ---
      :composer/open
      (let [[date entry-type] args
            t (model/normalize-type (or entry-type :observation))
            d (if (dates/valid-date? date) date (:today state))]
        {:state (assoc state
                       :editing-id nil
                       :tag-filter-open? false
                       :dirty? false
                       :composer {:date d
                                  :type t
                                  :time (if (= t :event) "09:00" "")
                                  :text ""
                                  :tags (vec (:active-tags state))
                                  :tag-input ""
                                  :recurrence ""
                                  :mode :inline})
         :effects (flush-dirty-effects state)})

      :composer/open-top
      (let [[entry-type] args
            t (model/normalize-type (or entry-type :observation))]
        {:state (assoc state
                       :editing-id nil
                       :tag-filter-open? false
                       :dirty? false
                       :composer {:date (:today state)
                                  :type t
                                  :time (if (= t :event) "09:00" "")
                                  :text ""
                                  :tags (vec (:active-tags state))
                                  :tag-input ""
                                  :recurrence ""
                                  :mode :modal})
         :effects (flush-dirty-effects state)})

      :composer/update-field
      (let [[field value] args]
        (if-not (:composer state)
          {:state state :effects []}
          (let [next-composer
                (case field
                  :type (let [t (model/normalize-type value)
                              prev-time (get-in state [:composer :time])]
                          (assoc (:composer state)
                                 :type t
                                 :time (if (= t :event)
                                         (if (str/blank? prev-time) "09:00" prev-time)
                                         "")
                                 :recurrence (if (model/recurrence-supported? t)
                                               (or (get-in state [:composer :recurrence]) "")
                                               "")))
                  :date (if (dates/valid-date? value)
                          (assoc (:composer state) :date value)
                          (:composer state))
                  :time (assoc (:composer state) :time (or value ""))
                  :text (assoc (:composer state) :text (or value ""))
                  :tag-input (assoc (:composer state) :tag-input (or value ""))
                  :recurrence (assoc (:composer state) :recurrence (dates/normalize-recurrence value))
                  (:composer state))]
            {:state (assoc state :composer next-composer)
             :effects []})))

      :composer/set-recurrence-mode
      (let [[mode] args
            comp (:composer state)]
        (if (or (nil? comp) (not (model/recurrence-supported? (:type comp))))
          {:state state :effects []}
          (let [new-rec (resolve-recurrence-mode (:recurrence comp) mode (:date comp))]
            {:state (-> state
                        (assoc-in [:composer :recurrence] new-rec)
                        (assoc :open-dropdown nil))
             :effects []})))

      :composer/update-custom-recurrence
      (let [[field val] args
            comp (:composer state)]
        (if (or (nil? comp) (not (model/recurrence-supported? (:type comp))))
          {:state state :effects []}
          (let [new-rec (apply-custom-recurrence-edit (:recurrence comp) (:date comp) field val)]
            {:state (assoc-in state [:composer :recurrence] new-rec)
             :effects []})))

      :composer/toggle-recurrence-day
      (let [[day-key] args
            comp (:composer state)]
        (if (or (nil? comp) (not (model/recurrence-supported? (:type comp))))
          {:state state :effects []}
          (let [curr (dates/parse-recurrence-days (:recurrence comp))
                next-days (if (contains? curr day-key) (disj curr day-key) (conj curr day-key))]
            {:state (assoc-in state [:composer :recurrence] (dates/format-recurrence-days next-days))
             :effects []})))

      :composer/add-tag
      (let [[raw-tag] args
            tag (model/normalize-tag raw-tag)]
        (if (and (:composer state) tag)
          (let [next-colors (model/assign-tag-color-if-new (:entries state) (:tag-colors state) tag)
                colors-changed? (not= next-colors (:tag-colors state))
                [next-state mru-eff] (bump-tag-mru state tag now)]
            {:state (-> next-state
                        (assoc :tag-colors next-colors :open-dropdown nil)
                        (update-in [:composer :tags] #(model/normalize-tags (conj (or % []) tag)))
                        (assoc-in [:composer :tag-input] ""))
             :effects (cond-> [mru-eff]
                        colors-changed? (conj [:effect/save-tag-colors next-colors]))})
          {:state (cond-> state (:composer state) (assoc-in [:composer :tag-input] ""))
           :effects []}))

      :composer/tag-keydown
      (let [[key] args]
        (if (= key "Enter")
          (plan-action state [:composer/add-tag (get-in state [:composer :tag-input])])
          {:state state :effects []}))

      :composer/remove-tag
      (let [[tag] args]
        (if-not (:composer state)
          {:state state :effects []}
          {:state (update-in state [:composer :tags] (fn [ts] (vec (remove #(= % tag) ts))))
           :effects []}))

      :composer/keydown
      (let [[key meta-or-ctrl? shift?] args
            comp-type (get-in state [:composer :type])]
        (cond
          (= key "Escape")
          (plan-action state [:composer/cancel])

          (and (= key "Enter") meta-or-ctrl?)
          (plan-action state [:composer/submit])

          (and (= key "Enter") (not shift?) (not= comp-type :observation))
          (plan-action state [:composer/submit])

          :else
          {:state state :effects []}))

      :composer/submit
      (let [{:keys [date type time text tags recurrence]} (:composer state)]
        (if (or (nil? (:composer state)) (str/blank? text))
          {:state state :effects []}
          (let [t (model/normalize-type type)
                ord (model/next-order-for-day (:entries state) date)
                clean-tags (model/normalize-tags tags)
                entry (model/make-entry {:type t
                                         :date date
                                         :time (if (= t :event) time "")
                                         :order ord
                                         :text (str/trim text)
                                         :tags clean-tags
                                         :recurrence (if (model/recurrence-supported? t) recurrence "")
                                         :completed false
                                         :created-at now
                                         :updated-at now})
                next-mru (reduce (fn [m tg] (assoc m tg now)) (or (:tag-mru state) {}) clean-tags)]
            {:state (assoc state
                           :entries (model/sort-entries (conj (:entries state) entry))
                           :tag-mru next-mru
                           :composer nil)
             :effects (cond-> [[:effect/sync-entries {:immediate? true}]]
                        (seq clean-tags) (conj [:effect/save-tag-mru next-mru]))})))

      :composer/cancel
      {:state (assoc state :composer nil)
       :effects []}

      ;; --- DOM Lifecycle Actions ---
      :dom/focus-end
      (let [[node] args]
        {:state state
         :effects [[:effect/focus-end node]]})

      :dom/auto-resize
      (let [[node] args]
        {:state state
         :effects [[:effect/auto-resize node]]})

      :dom/register-today-node
      (let [[node] args]
        {:state state
         :effects [[:effect/register-today-node node]]})

      :dom/position-idea-panel
      (let [[node] args]
        {:state state
         :effects [[:effect/position-idea-panel node]]})

      ;; --- Event Modifier Pseudo-Actions ---
      :event/stop-propagation
      {:state state :effects []}

      :event/prevent-default
      {:state state :effects []}

      :event/set-drag-data
      {:state state :effects []}

      ;; Fallback
      {:state state :effects []}))))

(defn plan-actions
  "Reduces a sequence of actions through `plan-action`, returning {:state :effects}."
  [state actions]
  (reduce
   (fn [{:keys [state effects]} action]
     (let [res (plan-action state action)]
       {:state (:state res)
        :effects (into effects (:effects res))}))
   {:state state :effects []}
   actions))
