(ns lifestream.actions
  (:require [clojure.string :as str]
            [lifestream.dates :as dates]
            [lifestream.model :as model]))

(defn initial-state
  ([] (initial-state {}))
  ([{:keys [today client-id hide-completed? android-mode? tag-mru tag-colors]}]
   {:today (or today (dates/today-iso))
    :android-mode? (boolean android-mode?)
    ;; Auth & storage
    :storage-mode nil           ;; nil | :google | :demo
    :auth-status :signed-out    ;; :signed-out | :signing-in | :loading-sheet | :ready
    :auth-error nil
    :google-client-id (or client-id "")
    :access-token nil
    :token-expires-at nil
    :token-expired? false
    :user-email nil
    :spreadsheet-id nil
    :sheet-title "Entries"
    :sheet-row-count 1
    :sync-status :idle          ;; :idle | :saving | :synced | :error
    :sync-error nil
    :dirty? false
    ;; Data
    :entries []
    ;; Feed view & filters
    :window-before 14
    :window-after 14
    :hide-completed? (boolean hide-completed?)
    :active-tags #{}
    :tag-filter-open? false
    :tag-mru (or tag-mru {})
    :tag-colors (or tag-colors {})
    :color-picker-tag nil
    ;; Editing & creation
    :editing-id nil
    :editing-occ-key nil
    :editing-pinned? false
    :open-dropdown nil          ;; nil | :entry-repeat | :entry-tags | :composer-repeat | :composer-tags
    :entry-tag-input ""
    :composer nil               ;; nil | {:date :type :time :text :tags :tag-input :recurrence :mode}
    ;; Drag & drop (cross-day move & within-day reordering)
    :dragging-id nil
    :drag-over-id nil
    :drag-over-date nil
    ;; Ephemeral animations
    :animating-completed #{}    ;; set of occurrence-keys
    :animating-moved #{}        ;; set of entry ids
    ;; Google Tasks & Calendar import modals
    :tasks-import nil
    :calendar-import nil
    ;; Undo & notifications
    :last-deleted nil
    :last-moved nil
    :toast nil}))

(defn- flush-dirty-effects [state]
  (if (:dirty? state)
    [[:effect/sync-entries {:immediate? true}]]
    []))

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

(defn plan-action
  "Pure state transition function: takes [state action] and returns {:state new-state :effects [...]}.
   All side effects are returned as data vectors for the imperative shell to execute."
  [state [action-type & args]]
  (let [now (dates/now-iso)]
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
        {:state (assoc state :auth-status :signing-in :auth-error nil :token-expired? false)
         :effects [[:effect/android-sign-in]]}
        (let [cid (str/trim (or (:google-client-id state) ""))]
          (if (str/blank? cid)
            {:state (assoc state :auth-error "Please enter your Google OAuth Client ID first.")
             :effects []}
            {:state (assoc state :auth-status :signing-in :auth-error nil :token-expired? false)
             :effects [[:effect/google-sign-in {:client-id cid :prompt "select_account"}]]})))

      :auth/reauthorize-google
      (if (:android-mode? state)
        {:state (assoc state :auth-error nil :sync-error nil)
         :effects [[:effect/android-sign-in]]}
        (let [cid (str/trim (or (:google-client-id state) ""))]
          {:state (assoc state :auth-error nil :sync-error nil)
           :effects [[:effect/google-sign-in {:client-id cid :prompt ""}]]}))

      :auth/google-token-received
      (let [[{:keys [access-token email expires-at silent?]}] args
            already-loaded? (and (= (:storage-mode state) :google)
                                 (some? (:spreadsheet-id state)))
            session-effect [:effect/save-session
                            {:storage-mode :google
                             :access-token access-token
                             :expires-at expires-at
                             :spreadsheet-id (:spreadsheet-id state)
                             :sheet-title (:sheet-title state)
                             :sheet-row-count (:sheet-row-count state)}]]
        (if already-loaded?
          {:state (assoc state
                         :access-token access-token
                         :token-expires-at expires-at
                         :token-expired? false
                         :user-email (or email (:user-email state))
                         :auth-status :ready
                         :auth-error nil
                         :sync-error nil)
           :effects [session-effect
                     (if (:dirty? state)
                       [:effect/sync-entries {:immediate? true}]
                       [:effect/load-or-create-sheet {:access-token access-token
                                                      :spreadsheet-id (:spreadsheet-id state)
                                                      :silent? (boolean silent?)}])]}
          {:state (assoc state
                         :storage-mode :google
                         :auth-status :loading-sheet
                         :auth-error nil
                         :access-token access-token
                         :token-expires-at expires-at
                         :token-expired? false
                         :user-email email)
           :effects [session-effect
                     [:effect/load-or-create-sheet {:access-token access-token}]]}))

      :auth/restore-session
      (let [[{:keys [storage-mode access-token expires-at token-valid?
                     spreadsheet-id sheet-title sheet-row-count cached-entries]}] args]
        (cond
          (= storage-mode :demo)
          {:state (assoc state
                         :storage-mode :demo
                         :auth-status :ready
                         :sync-status :synced)
           :effects [[:effect/load-demo-entries {:today (:today state)}]]}

          (= storage-mode :google)
          (let [entries (if (seq cached-entries) (model/sort-entries cached-entries) [])
                has-cache? (or (some? spreadsheet-id) (seq entries))
                base-state (assoc state
                                  :storage-mode :google
                                  :auth-status (if (or token-valid? has-cache?) :ready :loading-sheet)
                                  :access-token (when token-valid? access-token)
                                  :token-expires-at (when token-valid? expires-at)
                                  :token-expired? (not token-valid?)
                                  :spreadsheet-id spreadsheet-id
                                  :sheet-title (or sheet-title "Entries")
                                  :sheet-row-count (or sheet-row-count (inc (count entries)))
                                  :entries entries
                                  :sync-status (if token-valid? :saving :idle))]
            (cond
              token-valid?
              {:state base-state
               :effects [[:effect/scroll-to-today {:behavior "auto"}]
                         [:effect/load-or-create-sheet {:access-token access-token
                                                        :spreadsheet-id spreadsheet-id
                                                        :silent? has-cache?}]]}

              (not (str/blank? (:google-client-id state)))
              {:state (assoc base-state :sync-status :idle)
               :effects [[:effect/scroll-to-today {:behavior "auto"}]
                         [:effect/google-silent-refresh {:client-id (:google-client-id state)}]]}

              :else
              {:state (assoc base-state :auth-status :signed-out)
               :effects []}))

          :else
          {:state state :effects []}))

      :auth/silent-refresh-failed
      {:state (assoc state
                     :token-expired? true
                     :sync-status (if (= (:auth-status state) :ready) :error :idle)
                     :sync-error (when (= (:auth-status state) :ready)
                                   "Session expired — click Re-sign in to sync."))
       :effects []}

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
      (let [[entries] args
            sorted (model/sort-entries entries)
            next-colors (model/ensure-tag-colors sorted (:tag-colors state))]
        {:state (assoc state
                       :entries sorted
                       :tag-colors next-colors
                       :sync-status :synced)
         :effects (cond-> [[:effect/scroll-to-today {:behavior "auto"}]]
                    (not= next-colors (:tag-colors state))
                    (conj [:effect/save-tag-colors next-colors]))})

      :auth/sign-out
      {:state (assoc (initial-state {:today (:today state)
                                     :client-id (:google-client-id state)
                                     :hide-completed? (:hide-completed? state)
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
      (let [[{:keys [storage-mode auth-status entries spreadsheet-id sheet-title
                     sync-status sync-error auth-error scroll-to-today?]}] args
            next-status (or auth-status (:auth-status state))
            becoming-ready? (and (not= (:auth-status state) :ready)
                                 (= next-status :ready))
            sorted-entries (when (some? entries) (model/sort-entries entries))
            next-colors (if (some? sorted-entries)
                          (model/ensure-tag-colors sorted-entries (:tag-colors state))
                          (:tag-colors state))]
        {:state (cond-> state
                  (some? storage-mode) (assoc :storage-mode storage-mode)
                  (some? auth-status) (assoc :auth-status auth-status)
                  (some? sorted-entries) (assoc :entries sorted-entries :tag-colors next-colors)
                  (some? spreadsheet-id) (assoc :spreadsheet-id spreadsheet-id)
                  (some? sheet-title) (assoc :sheet-title sheet-title)
                  (some? sync-status) (assoc :sync-status sync-status)
                  (contains? (first args) :sync-error) (assoc :sync-error sync-error)
                  (contains? (first args) :auth-error) (assoc :auth-error auth-error)
                  (= sync-status :synced) (assoc :dirty? false))
         :effects (cond-> []
                    (not= next-colors (:tag-colors state)) (conj [:effect/save-tag-colors next-colors])
                    (or becoming-ready? scroll-to-today?) (conj [:effect/scroll-to-today {:behavior "auto"}]))})

      ;; --- Google Sheet Lifecycle ---
      :sheet/loaded
      (let [[{:keys [spreadsheet-id sheet-title entries row-count created? silent?]}] args
            sorted (model/sort-entries entries)
            next-colors (model/ensure-tag-colors sorted (:tag-colors state))]
        {:state (cond-> (assoc state
                               :auth-status :ready
                               :spreadsheet-id spreadsheet-id
                               :sheet-title (or sheet-title "Entries")
                               :entries sorted
                               :tag-colors next-colors
                               :sheet-row-count (or row-count (inc (count sorted)))
                               :sync-status :synced
                               :sync-error nil
                               :dirty? false)
                  created? (assoc :toast {:message "Created new \"Lifestream\" Google Sheet"}))
         :effects (cond-> [[:effect/save-session
                            {:storage-mode :google
                             :access-token (:access-token state)
                             :expires-at (:token-expires-at state)
                             :spreadsheet-id spreadsheet-id
                             :sheet-title (or sheet-title "Entries")
                             :sheet-row-count (or row-count (inc (count sorted)))
                             :cached-entries sorted}]]
                    (not= next-colors (:tag-colors state)) (conj [:effect/save-tag-colors next-colors])
                    (not silent?) (conj [:effect/scroll-to-today {:behavior "auto"}]))})

      :sheet/refresh
      (cond
        (:android-mode? state)
        {:state (assoc state :sync-status :saving :sync-error nil)
         :effects [[:effect/android-refresh]]}

        (and (= (:storage-mode state) :google) (:access-token state))
        {:state (assoc state :sync-status :saving :sync-error nil)
         :effects [[:effect/load-or-create-sheet {:access-token (:access-token state)
                                                  :spreadsheet-id (:spreadsheet-id state)
                                                  :silent? true}]]}

        :else
        {:state state :effects []})

      :sheet/sync-started
      {:state (assoc state :sync-status :saving :sync-error nil)
       :effects []}

      :sheet/sync-succeeded
      (let [[{:keys [row-count]}] args
            next-rc (or row-count (:sheet-row-count state))]
        {:state (assoc state
                       :sync-status :synced
                       :sync-error nil
                       :dirty? false
                       :sheet-row-count next-rc)
         :effects (if (= (:storage-mode state) :google)
                    [[:effect/save-session
                      {:storage-mode :google
                       :access-token (:access-token state)
                       :expires-at (:token-expires-at state)
                       :spreadsheet-id (:spreadsheet-id state)
                       :sheet-title (:sheet-title state)
                       :sheet-row-count next-rc
                       :cached-entries (:entries state)}]]
                    [])})

      :sheet/sync-failed
      (let [[{:keys [message unauthorized?]}] args]
        {:state (assoc state
                       :sync-status :error
                       :sync-error message
                       :token-expired? (boolean unauthorized?))
         :effects []})

      ;; --- Feed View Controls & Tag Filter ---
      :ui/toggle-hide-completed
      (let [next-val (not (:hide-completed? state))]
        {:state (assoc state :hide-completed? next-val)
         :effects [[:effect/save-prefs {:hide-completed? next-val}]]})

      :ui/toggle-tag-filter-menu
      {:state (update state :tag-filter-open? not)
       :effects []}

      :ui/open-tag-filter-menu
      {:state (assoc state :tag-filter-open? true)
       :effects []}

      :ui/close-tag-filter-menu
      {:state (assoc state :tag-filter-open? false :color-picker-tag nil)
       :effects []}

      :ui/open-dropdown
      (let [[which] args]
        {:state (assoc state :open-dropdown which)
         :effects []})

      :ui/close-dropdown
      (let [[which] args]
        {:state (if (or (nil? which) (= (:open-dropdown state) which))
                  (assoc state :open-dropdown nil)
                  state)
         :effects []})

      :ui/toggle-dropdown
      (let [[which] args]
        {:state (update state :open-dropdown #(if (= % which) nil which))
         :effects []})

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
      {:state state
       :effects [[:effect/scroll-to-today {:behavior "smooth"}]]}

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

      :ui/undo-complete-task
      (let [[id display-date] args]
        {:state (assoc state
                       :entries (model/toggle-task-completion (:entries state) id display-date now)
                       :toast nil)
         :effects [[:effect/sync-entries {:immediate? true}]]})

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
              (some? (:dragging-id state))
              (some? (:composer state))
              (:android-mode? state))
          {:state state :effects []}

          (and (= (:editing-id state) id) (= (:editing-occ-key state) eff-occ))
          {:state state :effects []}

          :else
          {:state (assoc state
                         :editing-id id
                         :editing-occ-key eff-occ
                         :editing-pinned? false
                         :open-dropdown nil
                         :entry-tag-input ""
                         :tag-filter-open? false
                         :dirty? false)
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
        (if (and (= (:editing-id state) id) (= (:editing-occ-key state) eff-occ))
          {:state (assoc state :editing-pinned? pin? :tag-filter-open? false) :effects []}
          {:state (assoc state
                         :editing-id id
                         :editing-occ-key eff-occ
                         :editing-pinned? pin?
                         :open-dropdown nil
                         :entry-tag-input ""
                         :composer nil
                         :tag-filter-open? false
                         :dirty? false)
           :effects (flush-dirty-effects state)}))

      :entry/close-editor
      (if (and (nil? (:editing-id state))
               (not (:tag-filter-open? state))
               (nil? (:open-dropdown state)))
        {:state state :effects []}
        {:state (assoc state
                       :editing-id nil
                       :editing-occ-key nil
                       :editing-pinned? false
                       :open-dropdown nil
                       :entry-tag-input ""
                       :tag-filter-open? false
                       :color-picker-tag nil
                       :dirty? false)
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

      ;; --- Observation Ordering & Universal Drag-and-Drop (Within-Day & Cross-Day) ---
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
                       :drag-over-id nil
                       :drag-over-date nil
                       :open-dropdown nil)
         :effects []})

      :entry/drag-over-day
      (let [[target-date] args
            dragged (model/find-entry (:entries state) (:dragging-id state))]
        (if (and dragged
                 (dates/valid-date? target-date)
                 (not= (:date dragged) target-date))
          {:state (assoc state :drag-over-date target-date :drag-over-id nil)
           :effects []}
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
            dragged-id (:dragging-id state)
            dragged (model/find-entry (:entries state) dragged-id)]
        (if (and dragged
                 (dates/valid-date? target-date)
                 (not= (:date dragged) target-date))
          (let [updated (model/move-entry-to-date (:entries state) dragged-id target-date now)]
            {:state (-> state
                        (assoc :entries updated
                               :dragging-id nil
                               :drag-over-id nil
                               :drag-over-date nil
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
          {:state (assoc state
                         :dragging-id nil
                         :drag-over-id nil
                         :drag-over-date nil
                         :editing-id nil
                         :editing-occ-key nil
                         :editing-pinned? false)
           :effects []}))

      :entry/drag-over
      (let [[target-id] args
            dragged (model/find-entry (:entries state) (:dragging-id state))
            target (model/find-entry (:entries state) target-id)]
        (cond
          (or (nil? dragged) (nil? target) (= (:id dragged) (:id target)))
          {:state state :effects []}

          (= (:date dragged) (:date target))
          {:state (assoc state :drag-over-id target-id :drag-over-date nil)
           :effects []}

          :else
          {:state (assoc state :drag-over-date (:date target) :drag-over-id target-id)
           :effects []}))

      :entry/drop
      (let [[target-id] args
            dragged-id (:dragging-id state)
            dragged (model/find-entry (:entries state) dragged-id)
            target (model/find-entry (:entries state) target-id)
            updated (model/move-entry-to-target (:entries state) dragged-id target-id now)
            changed? (not= updated (:entries state))
            date-changed? (and changed? dragged target (not= (:date dragged) (:date target)))]
        {:state (cond-> (assoc state
                               :entries (model/sort-entries updated)
                               :dragging-id nil
                               :drag-over-id nil
                               :drag-over-date nil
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
                    date-changed? (conj [:effect/clear-animation :moved dragged-id 650]))})

      :entry/drag-end
      {:state (assoc state
                     :dragging-id nil
                     :drag-over-id nil
                     :drag-over-date nil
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
                   [:effect/gtasks-load-lists {:client-id (:google-client-id state)}])]}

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
                   [:effect/gcal-load-calendars {:client-id (:google-client-id state)}])]}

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

      ;; --- Event Modifier Pseudo-Actions ---
      :event/stop-propagation
      {:state state :effects []}

      :event/prevent-default
      {:state state :effects []}

      :event/set-drag-data
      {:state state :effects []}

      ;; Fallback
      {:state state :effects []})))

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
