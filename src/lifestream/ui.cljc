(ns lifestream.ui
  (:require [clojure.string :as str]
            [lifestream.dates :as dates]
            [lifestream.model :as model]))

;; --- Inline SVG Icons (crisp, zero external icon dependencies) ---

(defn- icon-plus []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M8 3.25v9.5M3.25 8h9.5"
           :stroke "currentColor" :stroke-width "1.75" :stroke-linecap "round"}]])

(defn- icon-trash []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M2.75 4.25h10.5M6 4.25V3a1 1 0 0 1 1-1h2a1 1 0 0 1 1 1v1.25M4.25 4.25l.65 8.6a1 1 0 0 0 1 .9h4.2a1 1 0 0 0 1-.9l.65-8.6"
           :stroke "currentColor" :stroke-width "1.4" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-arrow-up []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M8 12V4M4.5 7.5L8 4l3.5 3.5"
           :stroke "currentColor" :stroke-width "1.6" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-arrow-down []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M8 4v8M4.5 8.5L8 12l3.5-3.5"
           :stroke "currentColor" :stroke-width "1.6" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-refresh []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M13.25 8a5.25 5.25 0 1 1-1.35-3.52M13.25 2.75v2.75H10.5"
           :stroke "currentColor" :stroke-width "1.5" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-external []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M9.5 2.75h3.75V6.5M13 3L7.5 8.5M11.5 9.25v3a1 1 0 0 1-1 1h-6.75a1 1 0 0 1-1-1V5.5a1 1 0 0 1 1-1h3"
           :stroke "currentColor" :stroke-width "1.4" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-google []
  [:svg.google-icon {:viewBox "0 0 18 18" :aria-hidden "true"}
   [:path {:fill "#4285F4" :d "M17.64 9.2c0-.64-.06-1.25-.16-1.84H9v3.48h4.84a4.14 4.14 0 0 1-1.8 2.72v2.26h2.92c1.7-1.57 2.68-3.88 2.68-6.62z"}]
   [:path {:fill "#34A853" :d "M9 18c2.43 0 4.47-.8 5.96-2.18l-2.92-2.26c-.8.54-1.84.86-3.04.86-2.34 0-4.33-1.58-5.04-3.71H.96v2.33A9 9 0 0 0 9 18z"}]
   [:path {:fill "#FBBC05" :d "M3.96 10.71a5.41 5.41 0 0 1 0-3.42V4.96H.96a9 9 0 0 0 0 8.08l3-2.33z"}]
   [:path {:fill "#EA4335" :d "M9 3.58c1.32 0 2.5.45 3.44 1.35l2.58-2.59C13.46.89 11.43 0 9 0A9 9 0 0 0 .96 4.96l3 2.33C4.67 5.16 6.66 3.58 9 3.58z"}]])

(defn- icon-grip []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "currentColor" :aria-hidden "true"}
   [:circle {:cx "5.5" :cy "4.5" :r "1.1"}]
   [:circle {:cx "10.5" :cy "4.5" :r "1.1"}]
   [:circle {:cx "5.5" :cy "8" :r "1.1"}]
   [:circle {:cx "10.5" :cy "8" :r "1.1"}]
   [:circle {:cx "5.5" :cy "11.5" :r "1.1"}]
   [:circle {:cx "10.5" :cy "11.5" :r "1.1"}]])

(defn- icon-settings []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:circle {:cx "8" :cy "8" :r "2.25" :stroke "currentColor" :stroke-width "1.4"}]
   [:path {:d "M8 2.25v1.4M8 12.35v1.4M2.25 8h1.4M12.35 8h1.4M3.93 3.93l1 1M11.07 11.07l1 1M12.07 3.93l-1 1M4.93 11.07l-1 1"
           :stroke "currentColor" :stroke-width "1.4" :stroke-linecap "round"}]])

;; --- Auth / Onboarding Screen ---

(defn auth-view [state]
  (let [{:keys [google-client-id auth-status auth-error android-mode?]} state
        busy? (contains? #{:signing-in :loading-sheet} auth-status)]
    [:div.auth-shell {:class (when android-mode? "is-android-app")}
     [:div.auth-card
      [:div.auth-brand
       [:div.brand-dot]
       [:div
        [:h1.auth-title "Lifestream"]
        [:p.auth-subtitle "A chronological view onto life events, observations, and tasks."]]]

      [:div.auth-categories
       [:div.auth-cat.cat-event
        [:span.cat-badge "Event"]
        [:span.cat-desc "Timed commitments & appointments"]]
       [:div.auth-cat.cat-observation
        [:span.cat-badge "Observation"]
        [:span.cat-desc "Ordered daily notes & reflections"]]
       [:div.auth-cat.cat-task
        [:span.cat-badge "Task"]
        [:span.cat-desc "Checkable daily to-dos"]]]

      [:div.auth-section
       (when-not android-mode?
         [:div.auth-client-id-fields
          [:label.field-label {:for "google-client-id"} "Google OAuth Client ID"]
          [:input#google-client-id.text-input
           {:type "text"
            :placeholder "1234567890-abc.apps.googleusercontent.com"
            :value (or google-client-id "")
            :disabled busy?
            :on {:input [[:auth/set-client-id :event/target.value]]
                 :keydown [[:auth/client-id-keydown :event/key]]}}]
          [:p.field-hint
           "Pure static app — uses the minimal "
           [:code "drive.file"]
           " scope so it can only access the "
           [:strong "\"Lifestream\""]
           " spreadsheet it creates."]

          [:details.setup-help
           [:summary "How to get a Google OAuth Client ID"]
           [:ol
            [:li "Open Google Cloud Console → APIs & Services → Library and enable "
             [:strong "Google Sheets API"] " and " [:strong "Google Drive API"] "."]
            [:li "Under OAuth consent screen → Audience, add your Google account under "
             [:strong "Test users"] " (or publish the app; " [:code "drive.file"] " is a non-sensitive scope)."]
            [:li "Create an OAuth 2.0 Client ID (type: " [:strong "Web application"] ") and add this page's origin (e.g. "
             [:code "http://localhost:8080"] ") under Authorized JavaScript origins."]
            [:li "Paste the Client ID above (or set it in " [:code "public/config.js"] ") and sign in."]]]])

       (when android-mode?
         [:p.field-hint
          "Connect your Google account to sync with your "
          [:strong "\"Lifestream\""]
          " spreadsheet (only files created by Lifestream can be accessed)."])

       (when auth-error
         [:div.auth-error {:role "alert"} auth-error])

       [:button.btn.btn-google
        {:type "button"
         :disabled busy?
         :on {:click [[:auth/sign-in-google]]}}
        (icon-google)
        [:span (case auth-status
                 :signing-in "Signing in with Google…"
                 :loading-sheet "Loading \"Lifestream\" spreadsheet…"
                 "Sign in with Google")]]]

      [:div.auth-divider [:span "or"]]

      [:div.auth-demo
       [:button.btn.btn-secondary.btn-full
        {:type "button"
         :disabled busy?
         :on {:click [[:auth/enter-demo-mode]]}}
        "Try Demo Mode (saved in this browser)"]
       [:p.demo-note "Explore the full schedule feed immediately with sample data stored locally."]]]]))

;; --- Top Header Toolbar ---

(defn- sync-status-view [state]
  (let [{:keys [storage-mode sync-status sync-error spreadsheet-id token-expired?]} state]
    (if (= storage-mode :demo)
      [:div.sync-group
       [:span.sync-pill.is-demo "Local Demo"]
       [:button.btn.btn-ghost.btn-sm
        {:type "button"
         :on {:click [[:event/stop-propagation] [:auth/sign-out]]}}
        "Connect Google Sheet"]]
      [:div.sync-group
       (case sync-status
         :saving
         [:span.sync-pill.is-saving [:span.status-dot] "Saving…"]

         :error
         [:span.sync-pill.is-error
          {:title (or sync-error "Sync failed")}
          [:span.status-dot]
          (if token-expired? "Session expired" "Sync error")
          [:button.inline-link-btn
           {:type "button"
            :on {:click [(if token-expired?
                           [:auth/reauthorize-google]
                           [:sheet/refresh])]}}
           (if token-expired? "Re-sign in" "Retry")]]

         [:span.sync-pill.is-synced [:span.status-dot] "Synced"])

       (when spreadsheet-id
         [:a.icon-btn
          {:href (str "https://docs.google.com/spreadsheets/d/" spreadsheet-id "/edit")
           :target "_blank"
           :rel "noopener noreferrer"
           :title "Open Lifestream Google Sheet"}
          (icon-external)])

       [:button.icon-btn
        {:type "button"
         :title "Refresh from Google Sheet"
         :on {:click [[:sheet/refresh]]}}
        (icon-refresh)]

       [:button.btn.btn-ghost.btn-sm
        {:type "button"
         :title (or (:user-email state) "Sign out")
         :on {:click [[:auth/sign-out]]}}
        "Sign out"]])))

(defn header-bar [state]
  (let [hide-completed? (:hide-completed? state)
        done-count (model/completed-task-count (:entries state))]
    [:header.app-header
     [:div.header-inner
      [:div.header-left
       [:button.brand-btn
        {:type "button"
         :on {:click [[:ui/scroll-to-today]]}}
        [:span.brand-dot]
        [:span.brand-name "Lifestream"]]
       [:button.btn.btn-today
        {:type "button"
         :on {:click [[:ui/scroll-to-today]]}}
        "Today"]]

      [:div.header-right
       [:button.toggle-pill
        {:type "button"
         :role "switch"
         :aria-checked (if hide-completed? "true" "false")
         :class (when hide-completed? "is-active")
         :on {:click [[:event/stop-propagation] [:ui/toggle-hide-completed]]}}
        [:span.toggle-track
         [:span.toggle-thumb]]
        [:span.toggle-label "Hide completed"]
        (when (pos? done-count)
          [:span.toggle-count (str done-count)])]

       [:button.btn.btn-primary
        {:type "button"
         :on {:click [[:event/stop-propagation] [:composer/open-top :observation]]}}
        (icon-plus)
        [:span "New"]]

       (when (:android-mode? state)
         [:button.icon-btn.btn-android-settings
          {:type "button"
           :title "Notification & Sync Settings"
           :aria-label "Settings"
           :on {:click [[:event/stop-propagation] [:android/open-settings]]}}
          (icon-settings)])

       (sync-status-view state)]]]))

;; --- Entry Type Selector Pills ---

(defn- type-pills [current-type on-select-fn]
  [:div.type-pills {:role "radiogroup" :aria-label "Entry category"}
   (for [t model/entry-types]
     [:button.type-pill
      {:replicant/key t
       :type "button"
       :role "radio"
       :aria-checked (if (= current-type t) "true" "false")
       :class [(str "type-" (name t))
               (when (= current-type t) "is-selected")]
       :on {:click [[:event/stop-propagation] (on-select-fn t)]}}
      (get model/type-labels t)])])

;; --- Entry Card (Compact & One-Click Expanded Edit Mode) ---

(defn- expanded-entry-card [entry {:keys [obs-index obs-count]}]
  (let [{:keys [id type date time text completed]} entry
        can-up? (and (= type :observation) (number? obs-index) (> obs-index 0))
        can-down? (and (= type :observation) (number? obs-index) (< obs-index (dec (or obs-count 0))))]
    [:div.entry-card.is-expanded
     {:replicant/key (str "expanded-" id)
      :class (str "entry-" (name type))
      :on {:click [[:event/stop-propagation]]}}
     [:div.editor-top-row
      (type-pills type (fn [t] [:entry/update-field id :type t]))
      [:div.editor-meta-inputs
       [:input.meta-input.date-input
        {:type "date"
         :aria-label "Date"
         :value date
         :on {:change [[:entry/update-field id :date :event/target.value]]}}]
       (when (= type :event)
         [:input.meta-input.time-input
          {:type "time"
           :aria-label "Time"
           :value (or time "")
           :on {:change [[:entry/update-field id :time :event/target.value]]}}])]]

     [:div.editor-body-row
      (when (= type :task)
        [:label.task-checkbox-wrap.is-expanded
         {:on {:click [[:event/stop-propagation]]}}
         [:input.task-checkbox
          {:type "checkbox"
           :checked (boolean completed)
           :aria-label "Mark task completed"
           :on {:click [[:event/stop-propagation]]
                :change [[:event/stop-propagation]
                         [:entry/update-field id :completed :event/target.checked]]}}]
         [:span.checkbox-box]])
      [:textarea.editor-textarea
       {:replicant/key (str "editor-ta-" id)
        :rows 2
        :placeholder (case type
                       :event "What's happening?"
                       :task "What needs to be done?"
                       "Write an observation…")
        :value (or text "")
        :replicant/on-mount [[:dom/focus-end :dom/node]]
        :on {:input [[:entry/update-field id :text :event/target.value]
                     [:dom/auto-resize :dom/node]]
             :keydown [[:entry/editor-keydown :event/key :event/meta-or-ctrl?]]}}]]

     [:div.editor-footer
      [:div.editor-footer-left
       [:button.btn.btn-danger-ghost.btn-sm
        {:type "button"
         :on {:click [[:event/stop-propagation] [:entry/delete id]]}}
        (icon-trash)
        [:span "Delete"]]
       (when (and (= type :observation) (> (or obs-count 0) 1))
         [:div.reorder-group
          [:button.icon-btn.btn-xs
           {:type "button"
            :disabled (not can-up?)
            :title "Move observation up"
            :on {:click [[:event/stop-propagation] [:entry/move-observation id :up]]}}
           (icon-arrow-up)]
          [:button.icon-btn.btn-xs
           {:type "button"
            :disabled (not can-down?)
            :title "Move observation down"
            :on {:click [[:event/stop-propagation] [:entry/move-observation id :down]]}}
           (icon-arrow-down)]])]

      [:div.editor-footer-right
       [:span.editor-hint "Esc to close"]
       [:button.btn.btn-primary.btn-sm
        {:type "button"
         :on {:click [[:event/stop-propagation] [:entry/close-editor]]}}
        "Done"]]]]))

(defn- compact-entry-card [entry {:keys [obs-index obs-count dragging-id drag-over-id]}]
  (let [{:keys [id type time text completed]} entry
        is-obs? (= type :observation)
        is-task? (= type :task)
        is-event? (= type :event)
        multi-obs? (and is-obs? (> (or obs-count 0) 1))
        can-up? (and multi-obs? (> obs-index 0))
        can-down? (and multi-obs? (< obs-index (dec obs-count)))
        formatted-time (when is-event? (dates/format-time-12h time))]
    [:div.entry-card.is-compact
     {:replicant/key id
      :class [(str "entry-" (name type))
              (when (and is-task? completed) "is-completed")
              (when (= dragging-id id) "is-dragging")
              (when (= drag-over-id id) "is-drag-over")]
      :draggable "true"
      :title "Click to edit · Drag to move to another date"
      :on {:click [[:event/stop-propagation] [:entry/select id]]
           :dragstart [[:event/set-drag-data id] [:entry/drag-start id]]
           :dragover [[:event/prevent-default] [:event/stop-propagation] [:entry/drag-over id]]
           :drop [[:event/prevent-default] [:event/stop-propagation] [:entry/drop id]]
           :dragend [[:entry/drag-end]]}}

     ;; Drag handle grip (all entries can be dragged to another date)
     [:span.drag-grip {:aria-hidden "true"} (icon-grip)]

     ;; Category-specific leading marker
     (cond
       is-event?
       [:div.entry-leading.event-leading
        [:span.event-dot]
        [:span.event-time (if (str/blank? formatted-time) "All day" formatted-time)]]

       is-task?
       [:label.task-checkbox-wrap
        {:on {:click [[:event/stop-propagation]]}}
        [:input.task-checkbox
         {:type "checkbox"
          :checked (boolean completed)
          :aria-label (str "Mark \"" text "\" as " (if completed "incomplete" "completed"))
          :on {:click [[:event/stop-propagation]]
               :change [[:event/stop-propagation] [:entry/toggle-task id]]}}]
        [:span.checkbox-box]]

       is-obs?
       [:div.entry-leading.obs-leading
        [:span.obs-bullet]])

     ;; Entry text
     [:div.entry-content
      [:div.entry-text
       (if (str/blank? text)
         [:span.entry-placeholder "(Empty entry — click to edit)"]
         text)]]

     ;; Subtle trailing controls for observation ordering
     (when multi-obs?
       [:div.entry-actions
        {:on {:click [[:event/stop-propagation]]}}
        [:button.icon-btn.btn-xs
         {:type "button"
          :disabled (not can-up?)
          :title "Move up"
          :aria-label "Move observation up"
          :on {:click [[:event/stop-propagation] [:entry/move-observation id :up]]}}
         (icon-arrow-up)]
        [:button.icon-btn.btn-xs
         {:type "button"
          :disabled (not can-down?)
          :title "Move down"
          :aria-label "Move observation down"
          :on {:click [[:event/stop-propagation] [:entry/move-observation id :down]]}}
         (icon-arrow-down)]])]))

;; --- Inline & Modal Composer ---

(defn- composer-card [{:keys [date type time text mode]} modal?]
  [:div.composer-card
   {:class [(str "entry-" (name type))
            (when modal? "is-modal")]
    :on {:click [[:event/stop-propagation]]}}
   [:div.editor-top-row
    (type-pills type (fn [t] [:composer/update-field :type t]))
    [:div.editor-meta-inputs
     [:input.meta-input.date-input
      {:type "date"
       :aria-label "Date"
       :value date
       :on {:change [[:composer/update-field :date :event/target.value]]}}]
     (when (= type :event)
       [:input.meta-input.time-input
        {:type "time"
         :aria-label "Time"
         :value (or time "")
         :on {:change [[:composer/update-field :time :event/target.value]]}}])]]

   [:textarea.editor-textarea.composer-textarea
    {:replicant/key (str "composer-" (name mode) "-" date)
     :rows (if (= type :observation) 2 1)
     :placeholder (case type
                    :event "Event title (e.g., Dinner with Sam)…"
                    :task "Task to get done…"
                    "Observation or note about the day…")
     :value (or text "")
     :replicant/on-mount [[:dom/focus-end :dom/node]]
     :on {:input [[:composer/update-field :text :event/target.value]
                  [:dom/auto-resize :dom/node]]
          :keydown [[:composer/keydown :event/key :event/meta-or-ctrl? :event/shift?]]}}]

   [:div.editor-footer
    [:span.editor-hint
     (if (= type :observation)
       "⌘/Ctrl + Enter to save · Esc to cancel"
       "Enter to save · Esc to cancel")]
    [:div.editor-footer-right
     [:button.btn.btn-ghost.btn-sm
      {:type "button"
       :on {:click [[:event/stop-propagation] [:composer/cancel]]}}
      "Cancel"]
     [:button.btn.btn-primary.btn-sm
      {:type "button"
       :disabled (str/blank? text)
       :on {:click [[:event/stop-propagation] [:composer/submit]]}}
      "Add"]]]])

(defn- modal-composer [composer]
  (when (and composer (= (:mode composer) :modal))
    [:div.modal-backdrop
     {:on {:click [[:event/stop-propagation] [:composer/cancel]]}}
     [:div.modal-dialog
      {:role "dialog"
       :aria-modal "true"
       :aria-label "New life log entry"
       :on {:click [[:event/stop-propagation]]}}
      [:div.modal-header
       [:h2.modal-title "New Entry"]]
      (composer-card composer true)]]))

;; --- Day Row in the Vertical Schedule Feed ---

(defn- day-row [day state]
  (let [{:keys [date events tasks observations today? past? month-header gap-days]} day
        {:keys [editing-id composer dragging-id drag-over-id drag-over-date]} state
        has-entries? (or (seq events) (seq tasks) (seq observations))
        inline-composer? (and composer
                              (= (:mode composer) :inline)
                              (= (:date composer) date))
        is-drop-target? (= drag-over-date date)
        obs-count (count observations)
        day-num (dates/day-number date)
        weekday (dates/weekday-short-name date)]
    [:div.day-block {:replicant/key date}
     (when (pos? gap-days)
       [:div.timeline-gap
        [:span.gap-line]
        [:span.gap-label (str gap-days (if (= gap-days 1) " day" " days"))]
        [:span.gap-line]])

     (when month-header
       [:div.month-header
        [:span.month-header-label month-header]])

     [:section.day-row
      (cond-> {:data-date date
               :class [(when today? "is-today")
                       (when past? "is-past")
                       (when (and (not has-entries?) (not inline-composer?)) "is-empty")
                       (when is-drop-target? "is-drop-target")]
               :on {:dragover [[:event/prevent-default] [:entry/drag-over-day date]]
                    :drop [[:event/prevent-default] [:entry/drop-on-day date]]}}
        today? (assoc :replicant/on-mount [[:dom/register-today-node :dom/node]]))

      [:div.day-gutter
       [:span.day-weekday weekday]
       [:span.day-number
        {:class (when today? "is-today-badge")}
        (str day-num)]
       (when today?
         [:span.today-tag "TODAY"])]

      [:div.day-body
       (when is-drop-target?
         [:div.drop-day-banner
          (str "Drop to move to " (dates/format-short-date date))])
       (when has-entries?
         [:div.entries-stack
          ;; 1. Events (sorted chronologically by time)
          (for [e events]
            (if (= editing-id (:id e))
              (expanded-entry-card e {})
              (compact-entry-card e {:dragging-id dragging-id
                                     :drag-over-id drag-over-id})))
          ;; 2. Tasks (with checkable checkboxes)
          (for [e tasks]
            (if (= editing-id (:id e))
              (expanded-entry-card e {})
              (compact-entry-card e {:dragging-id dragging-id
                                     :drag-over-id drag-over-id})))
          ;; 3. Observations (ordered relative to each other on this day)
          (map-indexed
           (fn [idx e]
             (if (= editing-id (:id e))
               (expanded-entry-card e {:obs-index idx :obs-count obs-count})
               (compact-entry-card e {:obs-index idx
                                      :obs-count obs-count
                                      :dragging-id dragging-id
                                      :drag-over-id drag-over-id})))
           observations)])

       (when inline-composer?
         (composer-card composer false))

       (when-not inline-composer?
         [:div.day-quick-add
          [:button.quick-add-btn.qa-event
           {:type "button"
            :on {:click [[:event/stop-propagation] [:composer/open date :event]]}}
           "+ Event"]
          [:button.quick-add-btn.qa-obs
           {:type "button"
            :on {:click [[:event/stop-propagation] [:composer/open date :observation]]}}
           "+ Observation"]
          [:button.quick-add-btn.qa-task
           {:type "button"
            :on {:click [[:event/stop-propagation] [:composer/open date :task]]}}
           "+ Task"]])]]]))

;; --- Toast Notification ---

(defn- toast-banner [toast]
  (when toast
    [:div.toast-banner {:role "status" :aria-live "polite"}
     [:span.toast-message (:message toast)]
     (when (:undo-delete? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-delete]]}}
        "Undo"])
     (when (:undo-move? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-move]]}}
        "Undo"])
     (when-let [tid (:undo-task-id toast)]
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-complete-task tid]]}}
        "Undo"])
     [:button.toast-close
      {:type "button"
       :aria-label "Dismiss"
       :on {:click [[:event/stop-propagation] [:ui/dismiss-toast]]}}
      "×"]]))

;; --- Main Schedule View ---

(defn schedule-view [state]
  (let [days (model/build-feed-days
              (:entries state)
              {:today (:today state)
               :window-before (:window-before state)
               :window-after (:window-after state)
               :hide-completed? (:hide-completed? state)
               :editing-id (:editing-id state)
               :composer-date (when (= :inline (get-in state [:composer :mode]))
                                (get-in state [:composer :date]))})]
    [:div.app-shell
     {:class (when (:android-mode? state) "is-android-app")
      :on {:click [[:entry/close-editor]]}}
     (header-bar state)

     [:main.feed-container
      [:div.feed-edge-control.edge-top
       [:button.btn.btn-subtle
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/load-earlier-days]]}}
        "↑ Load earlier days"]]

      [:div.schedule-feed
       (for [day days]
         (day-row day state))]

      [:div.feed-edge-control.edge-bottom
       [:button.btn.btn-subtle
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/load-later-days]]}}
        "↓ Load later days"]]]

     (modal-composer (:composer state))
     (toast-banner (:toast state))]))

;; --- Root App Component ---

(defn root-view [state]
  (if (= (:auth-status state) :ready)
    (schedule-view state)
    (auth-view state)))
