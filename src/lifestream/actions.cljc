(ns lifestream.actions
  (:require [clojure.string :as str]
            [lifestream.dates :as dates]
            [lifestream.model :as model]))

(defn initial-state
  ([] (initial-state {}))
  ([{:keys [today client-id hide-completed? android-mode?]}]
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
    ;; Feed view
    :window-before 14
    :window-after 14
    :hide-completed? (boolean hide-completed?)
    ;; Editing & creation
    :editing-id nil
    :composer nil               ;; nil | {:date :type :time :text :mode}
    ;; Drag & drop (cross-day move & observation reordering)
    :dragging-id nil
    :drag-over-id nil
    :drag-over-date nil
    ;; Undo & notifications
    :last-deleted nil
    :last-moved nil
    :toast nil}))

(defn- flush-dirty-effects [state]
  (if (:dirty? state)
    [[:effect/sync-entries {:immediate? true}]]
    []))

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
      (let [[{:keys [access-token email expires-at]}] args
            already-loaded? (and (= (:storage-mode state) :google)
                                 (some? (:spreadsheet-id state)))]
        (if already-loaded?
          ;; Re-authorized after token expiration: keep local state and retry sync!
          {:state (assoc state
                         :access-token access-token
                         :token-expires-at expires-at
                         :token-expired? false
                         :user-email (or email (:user-email state))
                         :auth-status :ready
                         :auth-error nil
                         :sync-error nil)
           :effects [[:effect/sync-entries {:immediate? true}]]}
          {:state (assoc state
                         :storage-mode :google
                         :auth-status :loading-sheet
                         :auth-error nil
                         :access-token access-token
                         :token-expires-at expires-at
                         :token-expired? false
                         :user-email email)
           :effects [[:effect/load-or-create-sheet {:access-token access-token}]]}))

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
       :effects [(if (:android-mode? state)
                   [:effect/android-enter-demo]
                   [:effect/load-demo-entries {:today (:today state)}])]}

      :demo/entries-loaded
      (let [[entries] args]
        {:state (assoc state
                       :entries (model/sort-entries entries)
                       :sync-status :synced)
         :effects [[:effect/scroll-to-today {:behavior "auto"}]]})

      :auth/sign-out
      {:state (assoc (initial-state {:today (:today state)
                                     :client-id (:google-client-id state)
                                     :hide-completed? (:hide-completed? state)
                                     :android-mode? (:android-mode? state)})
                     :auth-status :signed-out)
       :effects (cond
                  (:android-mode? state) [[:effect/android-sign-out]]
                  (:access-token state) [[:effect/google-revoke-token (:access-token state)]]
                  :else [])}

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
                                 (= next-status :ready))]
        {:state (cond-> state
                  (some? storage-mode) (assoc :storage-mode storage-mode)
                  (some? auth-status) (assoc :auth-status auth-status)
                  (some? entries) (assoc :entries (model/sort-entries entries))
                  (some? spreadsheet-id) (assoc :spreadsheet-id spreadsheet-id)
                  (some? sheet-title) (assoc :sheet-title sheet-title)
                  (some? sync-status) (assoc :sync-status sync-status)
                  (contains? (first args) :sync-error) (assoc :sync-error sync-error)
                  (contains? (first args) :auth-error) (assoc :auth-error auth-error)
                  (= sync-status :synced) (assoc :dirty? false))
         :effects (if (or becoming-ready? scroll-to-today?)
                    [[:effect/scroll-to-today {:behavior "auto"}]]
                    [])})

      ;; --- Google Sheet Lifecycle ---
      :sheet/loaded
      (let [[{:keys [spreadsheet-id sheet-title entries row-count created?]}] args]
        {:state (cond-> (assoc state
                               :auth-status :ready
                               :spreadsheet-id spreadsheet-id
                               :sheet-title (or sheet-title "Entries")
                               :entries (model/sort-entries entries)
                               :sheet-row-count (or row-count (inc (count entries)))
                               :sync-status :synced
                               :sync-error nil
                               :dirty? false)
                  created? (assoc :toast {:message "Created new \"Lifestream\" Google Sheet"}))
         :effects [[:effect/scroll-to-today {:behavior "auto"}]]})

      :sheet/refresh
      (cond
        (:android-mode? state)
        {:state (assoc state :sync-status :saving :sync-error nil)
         :effects [[:effect/android-refresh]]}

        (and (= (:storage-mode state) :google) (:access-token state))
        {:state (assoc state :sync-status :saving :sync-error nil)
         :effects [[:effect/load-or-create-sheet {:access-token (:access-token state)
                                                  :spreadsheet-id (:spreadsheet-id state)}]]}

        :else
        {:state state :effects []})

      :sheet/sync-started
      {:state (assoc state :sync-status :saving :sync-error nil)
       :effects []}

      :sheet/sync-succeeded
      (let [[{:keys [row-count]}] args]
        {:state (cond-> (assoc state :sync-status :synced :sync-error nil :dirty? false)
                  row-count (assoc :sheet-row-count row-count))
         :effects []})

      :sheet/sync-failed
      (let [[{:keys [message unauthorized?]}] args]
        {:state (assoc state
                       :sync-status :error
                       :sync-error message
                       :token-expired? (boolean unauthorized?))
         :effects []})

      ;; --- Feed View Controls ---
      :ui/toggle-hide-completed
      (let [next-val (not (:hide-completed? state))]
        {:state (assoc state :hide-completed? next-val)
         :effects [[:effect/save-prefs {:hide-completed? next-val}]]})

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
      (let [[id] args]
        {:state (assoc state
                       :entries (model/update-entry-by-id
                                 (:entries state) id
                                 #(assoc % :completed false :updated-at now))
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

      ;; --- Entry Selection & Editing ---
      :entry/select
      (let [[id] args]
        (if (= (:editing-id state) id)
          {:state state :effects []}
          {:state (assoc state
                         :editing-id id
                         :composer nil
                         :dirty? false)
           :effects (flush-dirty-effects state)}))

      :entry/close-editor
      (if (nil? (:editing-id state))
        {:state state :effects []}
        {:state (assoc state :editing-id nil :dirty? false)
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
          (let [updated-entries
                (model/update-entry-by-id
                 entries id
                 (fn [e]
                   (case field
                     :text
                     (assoc e :text (or value "") :updated-at now)

                     :date
                     (if (dates/valid-date? value)
                       (let [changed? (not= value (:date e))
                             new-order (if (and changed? (not= (:type e) :event))
                                         (model/next-order-for-day entries value (:type e))
                                         (:order e))]
                         (assoc e :date value :order new-order :updated-at now))
                       e)

                     :time
                     (assoc e :time (dates/normalize-time value) :updated-at now)

                     :type
                     (let [new-type (model/normalize-type value)]
                       (if (= new-type (:type e))
                         e
                         (let [new-order (if (= new-type :event)
                                           0.0
                                           (model/next-order-for-day entries (:date e) new-type))]
                           (assoc e
                                  :type new-type
                                  :order new-order
                                  :time (if (= new-type :event) (:time e) "")
                                  :completed (if (= new-type :task) (boolean (:completed e)) false)
                                  :updated-at now))))

                     :completed
                     (assoc e :completed (boolean value) :updated-at now)

                     e)))
                text-edit? (= field :text)]
            {:state (assoc state
                           :entries (model/sort-entries updated-entries)
                           :dirty? (if text-edit? true (:dirty? state)))
             :effects [[:effect/sync-entries (if text-edit?
                                               {:debounced? true}
                                               {:immediate? true})]]})))

      :entry/toggle-task
      (let [[id] args
            entry (model/find-entry (:entries state) id)]
        (if (and entry (= (:type entry) :task))
          (let [next-completed (not (:completed entry))
                updated (model/update-entry-by-id
                         (:entries state) id
                         #(assoc % :completed next-completed :updated-at now))
                hidden-toast (when (and next-completed
                                        (:hide-completed? state)
                                        (not= (:editing-id state) id))
                               {:message "Task completed (hidden)"
                                :undo-task-id id})]
            {:state (cond-> (assoc state :entries updated)
                      hidden-toast (assoc :toast hidden-toast))
             :effects [[:effect/sync-entries {:immediate? true}]]})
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

      ;; --- Observation Ordering & Cross-Day Drag-and-Drop ---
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
                       :drag-over-date nil)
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
            {:state (assoc state
                           :entries updated
                           :dragging-id nil
                           :drag-over-id nil
                           :drag-over-date nil
                           :last-moved {:id dragged-id
                                        :from-date (:date dragged)
                                        :from-order (:order dragged)}
                           :toast {:message (str "Moved to " (dates/format-short-date target-date))
                                   :undo-move? true})
             :effects [[:effect/sync-entries {:immediate? true}]]})
          {:state (assoc state :dragging-id nil :drag-over-id nil :drag-over-date nil)
           :effects []}))

      :entry/drag-over
      (let [[target-id] args
            dragged (model/find-entry (:entries state) (:dragging-id state))
            target (model/find-entry (:entries state) target-id)]
        (cond
          (or (nil? dragged) (nil? target) (= (:id dragged) (:id target)))
          {:state state :effects []}

          (and (= (:date dragged) (:date target))
               (= (:type dragged) :observation)
               (= (:type target) :observation))
          {:state (assoc state :drag-over-id target-id :drag-over-date nil)
           :effects []}

          (not= (:date dragged) (:date target))
          {:state (assoc state :drag-over-date (:date target) :drag-over-id nil)
           :effects []}

          :else
          {:state state :effects []}))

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
                               :drag-over-date nil)
                  date-changed?
                  (assoc :last-moved {:id dragged-id
                                      :from-date (:date dragged)
                                      :from-order (:order dragged)}
                         :toast {:message (str "Moved to " (dates/format-short-date (:date target)))
                                 :undo-move? true}))
         :effects (if changed?
                    [[:effect/sync-entries {:immediate? true}]]
                    [])})

      :entry/drag-end
      {:state (assoc state :dragging-id nil :drag-over-id nil :drag-over-date nil)
       :effects []}

      ;; --- Entry Composer (Create) ---
      :composer/open
      (let [[date entry-type] args
            t (model/normalize-type (or entry-type :observation))
            d (if (dates/valid-date? date) date (:today state))]
        {:state (assoc state
                       :editing-id nil
                       :dirty? false
                       :composer {:date d
                                  :type t
                                  :time (if (= t :event) "09:00" "")
                                  :text ""
                                  :mode :inline})
         :effects (flush-dirty-effects state)})

      :composer/open-top
      (let [[entry-type] args
            t (model/normalize-type (or entry-type :observation))]
        {:state (assoc state
                       :editing-id nil
                       :dirty? false
                       :composer {:date (:today state)
                                  :type t
                                  :time (if (= t :event) "09:00" "")
                                  :text ""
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
                                         "")))
                  :date (if (dates/valid-date? value)
                          (assoc (:composer state) :date value)
                          (:composer state))
                  :time (assoc (:composer state) :time (or value ""))
                  :text (assoc (:composer state) :text (or value ""))
                  (:composer state))]
            {:state (assoc state :composer next-composer)
             :effects []})))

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
      (let [{:keys [date type time text]} (:composer state)]
        (if (or (nil? (:composer state)) (str/blank? text))
          {:state state :effects []}
          (let [t (model/normalize-type type)
                ord (if (= t :event)
                      0.0
                      (model/next-order-for-day (:entries state) date t))
                entry (model/make-entry {:type t
                                         :date date
                                         :time (if (= t :event) time "")
                                         :order ord
                                         :text (str/trim text)
                                         :completed false
                                         :created-at now
                                         :updated-at now})]
            {:state (assoc state
                           :entries (model/sort-entries (conj (:entries state) entry))
                           :composer nil)
             :effects [[:effect/sync-entries {:immediate? true}]]})))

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

      ;; --- Event Modifier Pseudo-Actions (handled in dispatcher too) ---
      :event/stop-propagation
      {:state state :effects []}

      :event/prevent-default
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
