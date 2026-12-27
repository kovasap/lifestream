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

(defn- icon-filter []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M2.25 3.5h11.5L9.5 8.25v4l-3 1.25v-5.25L2.25 3.5z"
           :stroke "currentColor" :stroke-width "1.35" :stroke-linejoin "round"}]])

(defn- icon-tag []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M2.5 8.2V3.5a1 1 0 0 1 1-1h4.7a1 1 0 0 1 .7.3l4.6 4.6a1 1 0 0 1 0 1.4l-4.7 4.7a1 1 0 0 1-1.4 0L2.8 8.9a1 1 0 0 1-.3-.7z"
           :stroke "currentColor" :stroke-width "1.35" :stroke-linejoin "round"}]
   [:circle {:cx "5.75" :cy "5.75" :r "1" :fill "currentColor"}]])

(defn- icon-repeat []
  [:svg.icon.icon-xs {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M11.5 3.25l2 2-2 2M13.25 5.25H5.5a2.75 2.75 0 0 0-2.75 2.75v.25M4.5 12.75l-2-2 2-2M2.75 10.75h7.75a2.75 2.75 0 0 0 2.75-2.75v-.25"
           :stroke "currentColor" :stroke-width "1.35" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-import []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M8 2.5v7.25M5.25 7.25L8 10l2.75-2.75M3 12.75h10"
           :stroke "currentColor" :stroke-width "1.45" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-calendar []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:rect {:x "2.25" :y "3.25" :width "11.5" :height "10.5" :rx "1.75"
           :stroke "currentColor" :stroke-width "1.4"}]
   [:path {:d "M5.25 1.75v2.5M10.75 1.75v2.5M2.25 6.5h11.5"
           :stroke "currentColor" :stroke-width "1.4" :stroke-linecap "round"}]])

(defn- icon-more []
  [:svg.icon {:viewBox "0 0 16 16" :fill "currentColor" :aria-hidden "true"}
   [:circle {:cx "3.5" :cy "8" :r "1.35"}]
   [:circle {:cx "8" :cy "8" :r "1.35"}]
   [:circle {:cx "12.5" :cy "8" :r "1.35"}]])

(defn- icon-sparkle []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M8 1.75l1.45 4.05L13.5 7.25l-4.05 1.45L8 12.75 6.55 8.7 2.5 7.25l4.05-1.45L8 1.75z"
           :stroke "currentColor" :stroke-width "1.35" :stroke-linejoin "round"}]])

(defn- icon-arrow-right []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M3.5 8h9M9 4.5L12.5 8 9 11.5"
           :stroke "currentColor" :stroke-width "1.5" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-arrow-left []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M12.5 8h-9M7 4.5L3.5 8 7 11.5"
           :stroke "currentColor" :stroke-width "1.5" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-check []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M3 8.5l3.2 3.2L13 4.8"
           :stroke "currentColor" :stroke-width "1.6" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-icebox []
  [:span.icebox-emoji {:aria-hidden "true"} "❄️"])

(defn- icon-check-stop []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M2.75 8.5l2.75 2.75L11 5.75M13.25 4v8"
           :stroke "currentColor" :stroke-width "1.5" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-lock []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:rect {:x "3.25" :y "7.25" :width "9.5" :height "6.5" :rx "1.5"
           :stroke "currentColor" :stroke-width "1.4"}]
   [:path {:d "M5.5 7.25V5.25a2.5 2.5 0 0 1 5 0v2"
           :stroke "currentColor" :stroke-width "1.4" :stroke-linecap "round"}]])

(defn- icon-chevron-left []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M10 3.75L5.75 8 10 12.25"
           :stroke "currentColor" :stroke-width "1.6" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-chevron-right []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M6 3.75L10.25 8 6 12.25"
           :stroke "currentColor" :stroke-width "1.6" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-chevron-up []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M3.75 10L8 5.75 12.25 10"
           :stroke "currentColor" :stroke-width "1.6" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-chevron-down []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M3.75 6L8 10.25 12.25 6"
           :stroke "currentColor" :stroke-width "1.6" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-layers []
  [:svg.icon {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:path {:d "M8 2.25L2.25 5.5 8 8.75 13.75 5.5 8 2.25z"
           :stroke "currentColor" :stroke-width "1.35" :stroke-linejoin "round"}]
   [:path {:d "M2.25 8.5L8 11.75 13.75 8.5M2.25 11.25L8 14.5 13.75 11.25"
           :stroke "currentColor" :stroke-width "1.35" :stroke-linecap "round" :stroke-linejoin "round"}]])

(defn- icon-panel-left []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:rect {:x "2" :y "2.75" :width "12" :height "10.5" :rx "1.75"
           :stroke "currentColor" :stroke-width "1.35"}]
   [:path {:d "M6 2.75v10.5" :stroke "currentColor" :stroke-width "1.35"}]
   [:rect {:x "3.3" :y "4.1" :width "1.5" :height "7.8" :rx "0.5" :fill "currentColor"}]])

(defn- icon-panel-right []
  [:svg.icon.icon-sm {:viewBox "0 0 16 16" :fill "none" :aria-hidden "true"}
   [:rect {:x "2" :y "2.75" :width "12" :height "10.5" :rx "1.75"
           :stroke "currentColor" :stroke-width "1.35"}]
   [:path {:d "M10 2.75v10.5" :stroke "currentColor" :stroke-width "1.35"}]
   [:rect {:x "11.2" :y "4.1" :width "1.5" :height "7.8" :rx "0.5" :fill "currentColor"}]])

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
        [:span.cat-desc "Checkable & recurring to-dos"]]]

      [:div.auth-section
       [:p.field-hint
        (if android-mode?
          "Connect your Google account to sync with your \"Lifestream\" spreadsheet (only files created by Lifestream can be accessed)."
          "Pure static app — uses the minimal drive.file scope so it can only access the \"Lifestream\" spreadsheet it creates.")]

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
       [:p.demo-note "Explore the full schedule feed immediately with sample data stored locally."]]

      (when-not android-mode?
        [:details.setup-help.auth-advanced
         [:summary "Use a custom Google OAuth Client ID"]
         [:div.auth-client-id-fields
          [:label.field-label {:for "google-client-id"} "Google OAuth Client ID"]
          [:input#google-client-id.text-input
           {:type "text"
            :placeholder "1234567890-abc.apps.googleusercontent.com"
            :value (or google-client-id "")
            :disabled busy?
            :on {:input [[:auth/set-client-id :event/target.value]]
                 :keydown [[:auth/client-id-keydown :event/key]]}}]
          [:p.field-hint "How to create your own Google OAuth Client ID:"]
          [:ol
           [:li "Open Google Cloud Console → APIs & Services → Library and enable "
            [:strong "Google Sheets API"] ", " [:strong "Google Drive API"] ", and optionally " [:strong "Google Tasks API"] "."]
           [:li "Under OAuth consent screen → Audience, add your Google account under "
            [:strong "Test users"] " (or publish the app; " [:code "drive.file"] " is a non-sensitive scope)."]
           [:li "Create an OAuth 2.0 Client ID (type: " [:strong "Web application"] ") and add this page's origin (e.g. "
            [:code "http://localhost:8080"] ") under Authorized JavaScript origins."]
           [:li "Paste the Client ID above (or set it in " [:code "public/config.js"] ") and sign in."]]]])]]))

;; --- Top Header Toolbar & Tag Filter ---

(defn- sync-status-pill [state]
  (let [{:keys [storage-mode sync-status sync-error token-expired? offline?]} state]
    (if (= storage-mode :demo)
      [:span.sync-pill.is-demo "Local Demo"]
      (cond
        offline?
        [:span.sync-pill.is-error
         {:title "Offline — edits are saved locally and will merge with Google Sheets when back online"}
         [:span.status-dot]
         "Offline"]

        (= sync-status :saving)
        [:span.sync-pill.is-saving [:span.status-dot] "Syncing…"]

        (or (= sync-status :error) token-expired?)
        [:span.sync-pill.is-error
         {:title (or sync-error "Not synced with Google Sheets — edits saved locally")}
         [:span.status-dot]
         (if token-expired? "Session expired" "Pending sync")
         [:button.inline-link-btn
          {:type "button"
           :on {:click [[:event/stop-propagation]
                        (if token-expired?
                          [:auth/reauthorize-google]
                          [:sheet/refresh])]}}
          (if token-expired? "Re-sign in" "Sync now")]]

        (model/disconnected? state)
        [:span.sync-pill.is-error
         {:title "Not connected to Google Sheet — edits saved locally"}
         [:span.status-dot]
         "Offline"]

        :else
        [:span.sync-pill.is-synced [:span.status-dot] "Synced"]))))

(defn- read-only-banner [state]
  (when (model/disconnected? state)
    (let [{:keys [token-expired? auth-popup-blocked? offline? sync-error access-token android-mode?]} state
          needs-auth? (or token-expired?
                          (and (not android-mode?) (str/blank? (or access-token ""))))
          popup-blocked? (and (not offline?) (not android-mode?) (boolean auth-popup-blocked?))
          reason (cond
                   offline? "Offline — edits are saved locally and will automatically merge with Google Sheets when connection is restored."
                   popup-blocked? "Session expired — edits are saved locally. Click anywhere to reconnect and sync automatically (allow popups for hands-free background refresh)."
                   needs-auth? "Session expired — edits are saved locally and will merge with Google Sheets once you reconnect."
                   (not (str/blank? sync-error)) (str sync-error " Edits are saved locally and will merge automatically on reconnect.")
                   :else "Not connected to Google Sheets — edits are saved locally and will merge automatically on reconnect.")]
      [:div.read-only-banner
       {:role "status"
        :aria-live "polite"
        :on {:click [[:event/stop-propagation]]}}
       [:div.read-only-banner-text
        (icon-refresh)
        [:span [:strong "Local sync queue: "] reason]]
       (when-not offline?
         [:button.btn.btn-sm.read-only-action-btn
          {:type "button"
           :on {:click [[:event/stop-propagation]
                        (if needs-auth?
                          [:auth/reauthorize-google]
                          [:sheet/refresh])]}}
          (cond
            popup-blocked? "Reconnect now"
            needs-auth? "Re-sign in"
            :else "Sync now")])])))

(defn- theme-menu-section [current-theme]
  (let [active (model/normalize-theme current-theme)]
    [:div.theme-menu-section
     [:div.theme-menu-heading "Theme"]
     [:div.theme-menu-list {:role "radiogroup" :aria-label "Color theme"}
      (for [{:keys [id label swatches]} model/themes]
        (let [selected? (= active id)]
          [:button.hover-menu-item.theme-menu-item
           {:replicant/key id
            :type "button"
            :role "menuitemradio"
            :aria-checked (if selected? "true" "false")
            :class (when selected? "is-selected")
            :on {:click [[:event/stop-propagation] [:ui/set-theme id]]}}
           [:span.tag-check (if selected? "✓" "")]
           [:span.theme-swatches {:aria-hidden "true"}
            (map-indexed
             (fn [i hex]
               [:span.theme-swatch-dot {:replicant/key i :style {:background-color hex}}])
             swatches)]
           [:span label]]))]]))

(defn- header-more-menu [state read-only?]
  (let [{:keys [storage-mode spreadsheet-id open-dropdown android-mode? theme]} state
        open? (= open-dropdown :header-more)]
    [:div.hover-dropdown.header-more-dropdown
     {:on (cond-> {:click [[:event/stop-propagation]]}
            (not android-mode?) (assoc :mouseenter [[:ui/open-dropdown :header-more]]
                                       :mouseleave [[:ui/close-dropdown :header-more]]))}
     [:button.icon-btn.header-more-btn
      {:type "button"
       :title "More actions & themes"
       :aria-label "More actions"
       :aria-expanded (if open? "true" "false")
       :class (when open? "is-active")
       :on {:click [[:event/stop-propagation] [:ui/toggle-dropdown :header-more]]}}
      (icon-more)]
     (when open?
       [:div.dropdown-panel-bridge
        [:div.hover-dropdown-menu.header-more-menu {:role "menu"}
         (theme-menu-section theme)
         [:div.header-more-divider]
         (if (= storage-mode :demo)
           [:button.hover-menu-item
            {:type "button"
             :role "menuitem"
             :on {:click [[:event/stop-propagation] [:ui/close-dropdown :header-more] [:auth/sign-out]]}}
            [:span "Connect Google Sheet"]]
           [:div.header-more-items
            [:button.hover-menu-item
             {:type "button"
              :role "menuitem"
              :disabled read-only?
              :aria-label "Import from Google Tasks"
              :on {:click [[:event/stop-propagation] [:ui/close-dropdown :header-more] [:gtasks/open]]}}
             (icon-import)
             [:span "Import Google Tasks"]]
            [:button.hover-menu-item
             {:type "button"
              :role "menuitem"
              :disabled read-only?
              :aria-label "Import from Google Calendar"
              :on {:click [[:event/stop-propagation] [:ui/close-dropdown :header-more] [:gcal/open]]}}
             (icon-calendar)
             [:span "Import Google Calendar"]]
            (when spreadsheet-id
              [:a.hover-menu-item.header-more-link
               {:href (str "https://docs.google.com/spreadsheets/d/" spreadsheet-id "/edit")
                :target "_blank"
                :rel "noopener noreferrer"
                :role "menuitem"}
               (icon-external)
               [:span "Open Google Sheet"]])
            [:button.hover-menu-item
             {:type "button"
              :role "menuitem"
              :on {:click [[:event/stop-propagation] [:ui/close-dropdown :header-more] [:sheet/refresh]]}}
             (icon-refresh)
             [:span "Refresh from Sheet"]]
            [:div.header-more-divider]
            [:button.hover-menu-item.is-danger
             {:type "button"
              :role "menuitem"
              :title (or (:user-email state) "Sign out")
              :on {:click [[:event/stop-propagation] [:ui/close-dropdown :header-more] [:auth/sign-out]]}}
             [:span "Sign out"]]])]])]))

(defn- tag-color-class [tag tag-colors]
  (str "tag-color-" (name (model/tag-color tag tag-colors))))

(defn- type-filter-label [active-type]
  (case active-type
    :event "Events"
    :task "Tasks"
    :observation "Observations"
    "All"))

(defn- type-filter-dropdown [state]
  (let [{:keys [active-type open-dropdown]} state
        open? (= open-dropdown :type-filter)
        filtered? (some? active-type)]
    [:div.type-filter-wrap
     {:on {:click [[:event/stop-propagation]]}}
     [:button.btn.btn-secondary.btn-sm.type-filter-btn
      {:type "button"
       :class [(when filtered? "is-filtered")
               (when filtered? (str "type-" (name active-type)))]
       :title "Filter main stream by entry type"
       :aria-label "Filter by entry type"
       :aria-expanded (if open? "true" "false")
       :on {:click [[:event/stop-propagation] [:ui/toggle-dropdown :type-filter]]}}
      (icon-filter)
      [:span (type-filter-label active-type)]
      [:span.dropdown-caret "▾"]]

     (when open?
       [:div.dropdown-panel-bridge
        [:div.type-filter-menu {:role "menu"}
         [:div.tag-menu-header
          [:span.tag-menu-title "Show in stream"]]
         [:div.tag-menu-list
          (for [{:keys [value label]} model/type-filter-options]
            (let [selected? (= active-type value)]
              [:button.tag-menu-item.type-filter-item
               {:replicant/key (if value (name value) "all")
                :type "button"
                :role "menuitemradio"
                :aria-checked (if selected? "true" "false")
                :class (when selected? "is-selected")
                :on {:click [[:event/stop-propagation] [:ui/set-type-filter value]]}}
               [:span.tag-check (if selected? "✓" "")]
               (if value
                 [:span.type-dot {:class (str "type-" (name value))}]
                 [:span.type-dot.type-all])
               [:span.tag-menu-name label]]))]]])]))

(defn- tag-filter-dropdown [state mru-tags]
  (let [{:keys [active-tags tag-filter-open? tag-colors color-picker-tag]} state
        active-count (count active-tags)]
    [:div.tag-filter-wrap
     {:on {:click [[:event/stop-propagation]]}}
     [:button.btn.btn-secondary.btn-sm.tag-filter-btn
      {:type "button"
       :class (when (pos? active-count) "is-filtered")
       :aria-expanded (if tag-filter-open? "true" "false")
       :on {:click [[:event/stop-propagation] [:ui/toggle-tag-filter-menu]]}}
      (icon-tag)
      [:span (if (pos? active-count) (str "Tags (" active-count ")") "Tags")]
      [:span.dropdown-caret "▾"]]

     (when tag-filter-open?
       [:div.dropdown-panel-bridge
        [:div.tag-filter-menu {:role "menu"}
         [:div.tag-menu-header
          [:span.tag-menu-title "Filter by tag"]
          (when (pos? active-count)
            [:button.inline-link-btn.tag-clear-btn
             {:type "button"
              :on {:click [[:event/stop-propagation] [:ui/clear-tag-filter]]}}
             "Clear"])]
         (if (empty? mru-tags)
           [:div.tag-menu-empty "No tags yet — add tags inside any entry."]
           [:div.tag-menu-list
            (for [tag mru-tags]
              (let [selected? (contains? active-tags tag)
                    curr-color (model/tag-color tag tag-colors)
                    picker-open? (= color-picker-tag tag)]
                [:div.tag-menu-row {:replicant/key tag}
                 [:div.tag-menu-row-main
                  [:button.tag-menu-item
                   {:type "button"
                    :class (when selected? "is-selected")
                    :on {:click [[:event/stop-propagation] [:ui/toggle-tag-filter tag]]}}
                   [:span.tag-check (if selected? "✓" "")]
                   [:span.tag-dot {:class (tag-color-class tag tag-colors)}]
                   [:span.tag-menu-name tag]]
                  [:button.tag-color-trigger
                   {:type "button"
                    :title "Choose tag color"
                    :aria-label (str "Change color for " tag)
                    :class [(tag-color-class tag tag-colors)
                            (when picker-open? "is-open")]
                    :on {:click [[:event/stop-propagation] [:tag/toggle-color-picker tag]]}}]]
                 (when picker-open?
                   [:div.tag-color-palette
                    (for [c model/tag-color-palette]
                      [:button.palette-swatch
                       {:replicant/key c
                        :type "button"
                        :title (get model/tag-color-labels c (name c))
                        :aria-label (str "Set " tag " color to " (get model/tag-color-labels c (name c)))
                        :class [(str "tag-color-" (name c))
                                (when (= curr-color c) "is-current")]
                        :on {:click [[:event/stop-propagation] [:tag/set-color tag c]]}}])])]))])]])]))

(defn header-bar [state mru-tags read-only?]
  (let [hide-completed? (:hide-completed? state)
        done-count (model/completed-task-count (:entries state))
        active-type (:active-type state)
        active-tags (:active-tags state)
        tag-colors (:tag-colors state)]
    [:header.app-header
     [:div.header-inner
      [:div.header-left
       [:button.brand-btn
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/scroll-to-today]]}}
        [:span.brand-dot]
        [:span.brand-name "Lifestream"]]
       [:button.btn.btn-today
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/scroll-to-today]]}}
        "Today"]
       (sync-status-pill state)]

      [:div.header-right
       (type-filter-dropdown state)
       (tag-filter-dropdown state mru-tags)

       [:button.toggle-pill
        {:type "button"
         :role "switch"
         :aria-checked (if hide-completed? "true" "false")
         :class (when hide-completed? "is-active")
         :on {:click [[:event/stop-propagation] [:ui/toggle-hide-completed]]}}
        [:span.toggle-track
         [:span.toggle-thumb]]
        [:span.toggle-label "Hide done"]
        (when (pos? done-count)
          [:span.toggle-count (str done-count)])]

       [:button.btn.btn-primary.header-new-btn
        {:type "button"
         :disabled read-only?
         :title (when read-only? "Connect to Google Sheets to add entries")
         :on {:click [[:event/stop-propagation] [:composer/open-top (or active-type :observation)]]}}
        (icon-plus)
        [:span "New"]]

       (when (:android-mode? state)
         [:button.icon-btn.btn-android-settings
          {:type "button"
           :title "Notification & Sync Settings"
           :aria-label "Settings"
           :on {:click [[:event/stop-propagation] [:android/open-settings]]}}
          (icon-settings)])

       (header-more-menu state read-only?)]]

     (when (or (some? active-type) (seq active-tags))
       [:div.active-filter-bar
        [:span.active-filter-label "Filtered by:"]
        (when active-type
          [:button.type-filter-chip
           {:type "button"
            :class (str "type-" (name active-type))
            :on {:click [[:event/stop-propagation] [:ui/clear-type-filter]]}}
           [:span.type-dot {:class (str "type-" (name active-type))}]
           [:span (type-filter-label active-type)]
           [:span.tag-remove-x "×"]])
        (for [t (filter active-tags mru-tags)]
          [:button.tag-chip.is-removable.is-active
           {:replicant/key t
            :type "button"
            :class (tag-color-class t tag-colors)
            :on {:click [[:event/stop-propagation] [:ui/toggle-tag-filter t]]}}
           [:span t]
           [:span.tag-remove-x "×"]])
        [:button.inline-link-btn.active-filter-clear
         {:type "button"
          :on {:click [[:event/stop-propagation] [:ui/clear-all-filters]]}}
         "Clear all"]])]))

;; --- Entry Type Selector Pills, Recurrence Controls & Tags Editor ---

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

(defn- weekday-picker [recurrence on-toggle-day]
  (when (dates/custom-days-recurrence? recurrence)
    (let [selected-days (dates/parse-recurrence-days recurrence)]
      [:div.weekday-picker {:role "group" :aria-label "Repeat on days of week"}
       [:span.weekday-picker-label "Repeat on:"]
       [:div.weekday-pills
        (for [{:keys [key letter long]} dates/weekday-display]
          (let [active? (contains? selected-days key)]
            [:button.weekday-pill
             {:replicant/key key
              :type "button"
              :title long
              :aria-label long
              :aria-pressed (if active? "true" "false")
              :class (when active? "is-selected")
              :on {:click [[:event/stop-propagation] (on-toggle-day key)]}}
             letter]))]])))

(defn- custom-recurrence-editor
  [{:keys [recurrence anchor-date on-update pin-on-focus?]}]
  (when-let [{:keys [interval unit days month-mode day nth weekday]} (dates/parse-custom-recurrence recurrence)]
    (let [anchor-day (or (:day (dates/parse-date anchor-date)) 1)
          focus-events (when pin-on-focus?
                         {:focus [[:entry/pin-editor]]
                          :blur [[:entry/unpin-editor]]})]
      [:div.custom-rec-editor
       {:on {:click [[:event/stop-propagation]]}}
       [:div.custom-rec-row
        [:span.custom-rec-label "Every"]
        [:input.meta-input.custom-rec-num
         {:type "number"
          :min 1
          :max 99
          :aria-label "Repeat interval"
          :value (str interval)
          :on (merge focus-events
                     {:change [[:event/stop-propagation] (on-update :interval :event/target.value)]})}]
        [:select.meta-input.custom-rec-unit
         {:aria-label "Repeat unit"
          :value (name unit)
          :on (merge focus-events
                     {:change [[:event/stop-propagation] (on-update :unit :event/target.value)]})}
         (for [[u-val u-label] [["days" "days"] ["weeks" "weeks"] ["months" "months"] ["years" "years"]]]
           [:option {:replicant/key u-val
                     :value u-val
                     :selected (= u-val (name unit))}
            u-label])]]

       (when (= unit :weeks)
         [:div.weekday-picker {:role "group" :aria-label "Repeat on days of week"}
          [:span.weekday-picker-label "On:"]
          [:div.weekday-pills
           (for [{:keys [key letter long]} dates/weekday-display]
             (let [active? (contains? days key)]
               [:button.weekday-pill
                {:replicant/key key
                 :type "button"
                 :title long
                 :aria-label long
                 :aria-pressed (if active? "true" "false")
                 :class (when active? "is-selected")
                 :on {:click [[:event/stop-propagation] (on-update :toggle-day key)]}}
                letter]))]])

       (when (= unit :months)
         [:div.custom-rec-month-row
          [:select.meta-input.custom-rec-mode
           {:aria-label "Monthly repeat mode"
            :value (name (or month-mode :day-of-month))
            :on (merge focus-events
                       {:change [[:event/stop-propagation] (on-update :month-mode :event/target.value)]})}
           [:option {:replicant/key "day-of-month"
                     :value "day-of-month"
                     :selected (not= month-mode :nth-weekday)}
            "On day"]
           [:option {:replicant/key "nth-weekday"
                     :value "nth-weekday"
                     :selected (= month-mode :nth-weekday)}
            "On the"]]

          (if (= month-mode :nth-weekday)
            [:div.custom-rec-nth-group
             [:select.meta-input.custom-rec-nth
              {:aria-label "Which week of month"
               :value (str (or nth 1))
               :on (merge focus-events
                          {:change [[:event/stop-propagation] (on-update :nth :event/target.value)]})}
              (for [[n-val n-label] dates/nth-weekday-options]
                [:option {:replicant/key (str n-val)
                          :value (str n-val)
                          :selected (= n-val (or nth 1))}
                 n-label])]
             [:select.meta-input.custom-rec-wd
              {:aria-label "Weekday of month"
               :value (or weekday "mon")
               :on (merge focus-events
                          {:change [[:event/stop-propagation] (on-update :weekday :event/target.value)]})}
              (for [{:keys [key short]} dates/weekday-display]
                [:option {:replicant/key key
                          :value key
                          :selected (= key (or weekday "mon"))}
                 short])]]
            [:input.meta-input.custom-rec-num
             {:type "number"
              :min 1
              :max 31
              :aria-label "Day of month"
              :value (str (or day anchor-day))
              :on (merge focus-events
                         {:change [[:event/stop-propagation] (on-update :day :event/target.value)]})}])])])))

(defn- repeat-hover-dropdown
  [{:keys [recurrence dropdown-id open-dropdown on-select]}]
  (let [selected-rec (dates/recurrence-select-value recurrence)
        open? (= open-dropdown dropdown-id)
        button-label (if (str/blank? recurrence)
                       "Does not repeat"
                       (dates/format-recurrence-label recurrence))]
    [:div.hover-dropdown.recurrence-dropdown
     {:on {:click [[:event/stop-propagation]]}}
     [:button.meta-input.dropdown-trigger.recurrence-select
      {:type "button"
       :aria-label "Repeat"
       :aria-expanded (if open? "true" "false")
       :class (when-not (str/blank? recurrence) "is-active")
       :on {:click [[:event/stop-propagation] [:ui/toggle-dropdown dropdown-id]]}}
      (icon-repeat)
      [:span.dropdown-trigger-label button-label]
      [:span.dropdown-caret "▾"]]
     (when open?
       [:div.dropdown-panel-bridge
        [:div.hover-dropdown-menu {:role "menu"}
         (for [opt dates/recurrence-options]
           (let [selected? (= opt selected-rec)]
             [:button.hover-menu-item
              {:replicant/key opt
               :type "button"
               :role "menuitemradio"
               :aria-checked (if selected? "true" "false")
               :class (when selected? "is-selected")
               :on {:click [[:event/stop-propagation] (on-select opt)]}}
              [:span.tag-check (if selected? "✓" "")]
              [:span (get dates/recurrence-labels opt)]]))]])]))

(defn- tags-editor
  [{:keys [current-tags all-mru-tags tag-colors input-val dropdown-id open-dropdown
           on-add on-remove on-input on-keydown on-focus on-blur]}]
  (let [current-set (set current-tags)
        available-tags (vec (remove current-set all-mru-tags))
        open? (= open-dropdown dropdown-id)]
    [:div.tags-editor
     (when (seq current-tags)
       [:div.tags-editor-chips
        (for [t current-tags]
          [:span.tag-chip.is-editable
           {:replicant/key t
            :class (tag-color-class t tag-colors)}
           [:button.tag-swatch-dot
            {:type "button"
             :class (tag-color-class t tag-colors)
             :title "Click to change tag color"
             :aria-label (str "Cycle color for " t)
             :on {:click [[:event/stop-propagation] [:tag/cycle-color t]]}}]
           [:span.tag-chip-text t]
           [:button.tag-remove-btn
            {:type "button"
             :title "Remove tag"
             :aria-label (str "Remove " t)
             :on {:click [[:event/stop-propagation] (on-remove t)]}}
            "×"]])])
     [:div.tags-editor-controls
      (when (seq available-tags)
        [:div.hover-dropdown.tag-select-dropdown
         {:on {:click [[:event/stop-propagation]]}}
         [:button.meta-input.dropdown-trigger.tag-select
          {:type "button"
           :aria-label "Add existing tag"
           :aria-expanded (if open? "true" "false")
           :on {:click [[:event/stop-propagation] [:ui/toggle-dropdown dropdown-id]]}}
          (icon-tag)
          [:span.dropdown-trigger-label "Add tag"]
          [:span.dropdown-caret "▾"]]
         (when open?
           [:div.dropdown-panel-bridge
            [:div.hover-dropdown-menu.align-left {:role "menu"}
             (for [t available-tags]
               [:button.hover-menu-item
                {:replicant/key t
                 :type "button"
                 :role "menuitem"
                 :on {:click [[:event/stop-propagation] (on-add t)]}}
                [:span.tag-dot {:class (tag-color-class t tag-colors)}]
                [:span t]])]])])
      [:div.tag-custom-input-group
       [:input.meta-input.tag-text-input
        {:type "text"
         :placeholder "New tag…"
         :aria-label "New custom tag"
         :value (or input-val "")
         :on (cond-> {:click [[:event/stop-propagation]]
                      :input [[:event/stop-propagation] (on-input :event/target.value)]
                      :keydown [[:event/stop-propagation] (on-keydown :event/key)]}
               on-focus (assoc :focus [on-focus])
               on-blur (assoc :blur [on-blur]))}]
       [:button.btn.btn-ghost.btn-xs-inline
        {:type "button"
         :disabled (str/blank? input-val)
         :on {:click [[:event/stop-propagation] (on-add input-val)]}}
        "Add"]]]]))

;; --- Floating Side Inspector Panel (Appears to the Right of Hovered Entry) ---

(defn- entry-side-panel
  [entry {:keys [obs-index obs-count mru-tags tag-colors entry-tag-input open-dropdown ideas-panel-position]}]
  (let [{:keys [id type date time tags recurrence display-date]} entry
        rec-supported? (model/recurrence-supported? type)
        can-up? (and (= type :observation) (number? obs-index) (> obs-index 0))
        can-down? (and (= type :observation) (number? obs-index) (< obs-index (dec (or obs-count 0))))
        panel-side-class (if (= :left (model/normalize-ideas-panel-position ideas-panel-position))
                           "is-side-right"
                           "is-side-left")]
    [:div.entry-side-panel-bridge
     {:class panel-side-class
      :on {:click [[:event/stop-propagation]]}}
     [:div.entry-side-panel
      {:class (str "entry-" (name type))
       :role "region"
       :aria-label "Entry options"
       :on {:click [[:event/stop-propagation] [:ui/close-dropdown nil]]}}
      [:div.side-panel-section
       (type-pills type (fn [t] [:entry/update-field id :type t]))]

      [:div.side-panel-row
       [:input.meta-input.date-input
        {:type "date"
         :aria-label "Date"
         :value date
         :on {:focus [[:entry/pin-editor]]
              :blur [[:entry/unpin-editor]]
              :change [[:entry/update-field id :date :event/target.value]]}}]
       (when (= type :event)
         [:input.meta-input.time-input
          {:type "time"
           :aria-label "Time"
           :value (or time "")
           :on {:focus [[:entry/pin-editor]]
                :blur [[:entry/unpin-editor]]
                :change [[:entry/update-field id :time :event/target.value]]}}])]

      (when rec-supported?
        [:div.side-panel-section
         (repeat-hover-dropdown
          {:recurrence recurrence
           :dropdown-id :entry-repeat
           :open-dropdown open-dropdown
           :on-select (fn [opt] [:entry/set-recurrence-mode id opt (or display-date date)])})
         (weekday-picker recurrence (fn [day-key] [:entry/toggle-recurrence-day id day-key (or display-date date)]))
         (custom-recurrence-editor
          {:recurrence recurrence
           :anchor-date (or display-date date)
           :pin-on-focus? true
           :on-update (fn [field val] [:entry/update-custom-recurrence id field val (or display-date date)])})
         (when (model/recurring-task? entry)
           [:button.btn.btn-secondary.btn-sm.btn-end-series
            {:type "button"
             :title "Check off this occurrence and remove all future occurrences while keeping past history"
             :on {:click [[:event/stop-propagation]
                          [:entry/complete-and-end-series id (or display-date date)]]}}
            (icon-check-stop)
            [:span "Complete & stop future"]])])

      [:div.side-panel-section
       (tags-editor
        {:current-tags tags
         :all-mru-tags mru-tags
         :tag-colors tag-colors
         :input-val entry-tag-input
         :dropdown-id :entry-tags
         :open-dropdown open-dropdown
         :on-focus [:entry/pin-editor]
         :on-blur [:entry/unpin-editor]
         :on-add (fn [tag] [:entry/add-tag id tag])
         :on-remove (fn [tag] [:entry/remove-tag id tag])
         :on-input (fn [val] [:entry/set-tag-input val])
         :on-keydown (fn [k] [:entry/tag-keydown id k])})]

      [:div.side-panel-footer
       [:div.editor-footer-left
        [:button.btn.btn-danger-ghost.btn-sm
         {:type "button"
          :on {:click [[:event/stop-propagation] [:entry/delete id]]}}
         (icon-trash)
         [:span "Delete"]]
        [:button.btn.btn-ghost.btn-sm.btn-move-to-ideas
         {:type "button"
          :title "Move to Aspirational list (removes date/time)"
          :on {:click [[:event/stop-propagation] [:entry/move-to-ideas id]]}}
         [:span "Ideas"]
         (icon-arrow-right)]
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
       [:button.btn.btn-ghost.btn-sm
        {:type "button"
         :on {:click [[:event/stop-propagation] [:entry/close-editor]]}}
        "Done"]]]]))

;; --- Unified Entry Card (Fixed Normal Size; In-Place Cursor on Hover + Floating Right Panel) ---

(defn- entry-row-card
  [entry {:keys [is-editing? read-only? obs-index obs-count dragging-id drag-over-id
                 animating-completed animating-moved active-tags tag-colors
                 mru-tags entry-tag-input open-dropdown ideas-panel-position]}]
  (let [{:keys [id type time text tags recurrence display-date display-completed?
                occurrence-key orig-occurrence-key overdue? overdue-source-date]} entry
        occ-key (or occurrence-key id)
        is-obs? (= type :observation)
        is-task? (= type :task)
        is-event? (= type :event)
        is-overdue? (boolean overdue?)
        rec? (model/recurring-entry? entry)
        completed? (if is-task? (boolean display-completed?) false)
        just-completed? (or (contains? animating-completed occ-key)
                            (and orig-occurrence-key (contains? animating-completed orig-occurrence-key)))
        just-moved? (contains? animating-moved id)
        multi-obs? (and is-obs? (> (or obs-count 0) 1))
        can-up? (and multi-obs? (> obs-index 0))
        can-down? (and multi-obs? (< obs-index (dec obs-count)))
        formatted-time (when is-event? (dates/format-time-12h time))
        editing-active? (and is-editing? (not read-only?))]
    [:div.entry-row-wrap
     (cond-> {:replicant/key occ-key
              :class (when editing-active? "is-active-row")}
       (not read-only?) (assoc :on {:mouseenter [[:entry/hover-enter id occ-key]]}))

     [:div.entry-card.is-compact
      {:class [(str "entry-" (name type))
               (when is-overdue? "is-overdue")
               (when editing-active? "is-editing")
               (when read-only? "is-read-only")
               (when (and is-task? completed?) "is-completed")
               (when (= dragging-id id) "is-dragging")
               (when (= drag-over-id id) "is-drag-over")
               (when just-completed? "is-just-completed")
               (when just-moved? "is-just-moved")]
       :draggable (if read-only? "false" "true")
       :title (if read-only?
                "Read-only — connect to Google Sheets to edit"
                "Hover to type · Drag grip to reorder or move to another date")
       :on (if read-only?
             {:click [[:event/stop-propagation]]}
             {:click [[:event/stop-propagation] [:entry/select id occ-key]]
              :dragstart [[:event/set-drag-data id] [:entry/drag-start id]]
              :dragover [[:event/prevent-default] [:event/stop-propagation] [:entry/drag-over id]]
              :drop [[:event/prevent-default] [:event/stop-propagation] [:entry/drop id]]
              :dragend [[:entry/drag-end]]})}

      ;; Drag handle grip (always available when editable)
      (when-not read-only?
        [:span.drag-grip {:aria-hidden "true"} (icon-grip)])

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
           :checked completed?
           :disabled read-only?
           :aria-label (str "Mark \"" text "\" as " (if completed? "incomplete" "completed"))
           :on {:click [[:event/stop-propagation]]
                :change [[:event/stop-propagation] [:entry/toggle-task id (or display-date (:date entry))]]}}]
         [:span.checkbox-box]]

        is-obs?
        [:div.entry-leading.obs-leading
         [:span.obs-bullet]])

      ;; Entry text — CSS Grid sizer guarantees 0px height/width shift on hover!
      [:div.entry-content
       (if editing-active?
         [:div.entry-text-stack
          [:div.entry-text.is-sizer {:aria-hidden "true"}
           (cond
             (str/blank? text) "\u00A0"
             (str/ends-with? text "\n") (str text "\u200B")
             :else text)]
          [:textarea.inline-entry-textarea
           {:replicant/key (str "inline-ta-" occ-key)
            :rows 1
            :autocomplete "off"
            :data-1p-ignore "true"
            :data-lpignore "true"
            :data-bwignore "true"
            :data-form-type "other"
            :data-gramm "false"
            :data-gramm_editor "false"
            :data-enable-grammarly "false"
            :placeholder (case type
                           :event "What's happening?"
                           :task "What needs to be done?"
                           "Write an observation…")
            :value (or text "")
            :replicant/on-mount [[:dom/focus-end :dom/node]]
            :on {:click [[:event/stop-propagation]]
                 :input [[:entry/update-field id :text :event/target.value]]
                 :keydown [[:entry/editor-keydown :event/key :event/meta-or-ctrl?]]}}]]
         [:div.entry-text
          (if (str/blank? text)
            [:span.entry-placeholder (if read-only? "(Empty entry)" "(Empty entry — hover to type)")]
            text)])
       (when (or is-overdue? rec? (seq tags))
         [:div.entry-meta-badges
          (when (and is-overdue? overdue-source-date)
            [:span.overdue-date-badge
             (dates/format-short-date overdue-source-date)])
          (when rec?
            [:span.recurrence-badge
             {:class (when is-event? "is-event")}
             (icon-repeat)
             [:span (dates/format-recurrence-label recurrence)]])
          (for [tag tags]
            [:button.tag-chip
             {:replicant/key tag
              :type "button"
              :class [(tag-color-class tag tag-colors)
                      (when (contains? active-tags tag) "is-active")]
              :title (str "Filter by " tag)
              :on {:click [[:event/stop-propagation] [:ui/toggle-tag-filter tag]]}}
             tag])])]

      ;; Keep observation reorder controls mounted (visually hidden when editing) so entry-content width never shifts
      (when (and multi-obs? (not read-only?))
        [:div.entry-actions
         {:class (when editing-active? "is-hidden-while-editing")
          :aria-hidden (when editing-active? "true")
          :on {:click [[:event/stop-propagation]]}}
         [:button.icon-btn.btn-xs
          {:type "button"
           :disabled (or editing-active? (not can-up?))
           :tabIndex (when editing-active? -1)
           :title "Move up"
           :aria-label "Move observation up"
           :on {:click [[:event/stop-propagation] [:entry/move-observation id :up]]}}
          (icon-arrow-up)]
         [:button.icon-btn.btn-xs
          {:type "button"
           :disabled (or editing-active? (not can-down?))
           :tabIndex (when editing-active? -1)
           :title "Move down"
           :aria-label "Move observation down"
           :on {:click [[:event/stop-propagation] [:entry/move-observation id :down]]}}
          (icon-arrow-down)]])]

     ;; Floating inspector panel positioned on the opposite side of the Aspirational list
     (when (and editing-active? (nil? dragging-id))
       (entry-side-panel entry {:obs-index obs-index
                                :obs-count obs-count
                                :mru-tags mru-tags
                                :tag-colors tag-colors
                                :entry-tag-input entry-tag-input
                                :open-dropdown open-dropdown
                                :ideas-panel-position ideas-panel-position}))]))

;; --- Inline & Modal Composer ---

(defn- composer-card
  [{:keys [date type time text tags tag-input recurrence mode]} mru-tags tag-colors open-dropdown modal?]
  (let [rec-supported? (model/recurrence-supported? type)]
    [:div.composer-card
     {:class [(str "entry-" (name type))
              (when modal? "is-modal")]
      :on {:click [[:event/stop-propagation] [:ui/close-dropdown nil]]}}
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
           :on {:change [[:composer/update-field :time :event/target.value]]}}])
       (when rec-supported?
         (repeat-hover-dropdown
          {:recurrence recurrence
           :dropdown-id :composer-repeat
           :open-dropdown open-dropdown
           :on-select (fn [opt] [:composer/set-recurrence-mode opt])}))]]

     (when rec-supported?
       (weekday-picker recurrence (fn [day-key] [:composer/toggle-recurrence-day day-key])))
     (when rec-supported?
       (custom-recurrence-editor
        {:recurrence recurrence
         :anchor-date date
         :on-update (fn [field val] [:composer/update-custom-recurrence field val])}))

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

     (tags-editor
      {:current-tags tags
       :all-mru-tags mru-tags
       :tag-colors tag-colors
       :input-val tag-input
       :dropdown-id :composer-tags
       :open-dropdown open-dropdown
       :on-add (fn [tag] [:composer/add-tag tag])
       :on-remove (fn [tag] [:composer/remove-tag tag])
       :on-input (fn [val] [:composer/update-field :tag-input val])
       :on-keydown (fn [k] [:composer/tag-keydown k])})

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
        "Add"]]]]))

(defn- modal-composer [composer mru-tags tag-colors open-dropdown]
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
      (composer-card composer mru-tags tag-colors open-dropdown true)]]))

;; --- Google Tasks Import Modal ---

(def ^:private google-takeout-tasks-url
  "https://takeout.google.com/settings/takeout/custom/tasks")

(defn- gtasks-import-modal [tasks-import]
  (when tasks-import
    (let [{:keys [status lists selected-list-id include-completed? include-stale-recurring? error
                  preview-items completed-scanned stale-skipped-count list-name
                  takeout-lists takeout-selected-ids takeout-file-name]} tasks-import
          selected-count (count (filter :selected? preview-items))
          auto-rec-count (count (filter :auto-detected? preview-items))
          takeout-sel-count (count (or takeout-selected-ids #{}))]
      [:div.modal-backdrop
       {:on {:click [[:event/stop-propagation] [:gtasks/close]]}}
       [:div.modal-dialog.gtasks-dialog
        {:class (when (= status :preview) "is-wide")
         :role "dialog"
         :aria-modal "true"
         :aria-label "Import from Google Tasks"
         :on {:click [[:event/stop-propagation]]}}
        [:div.modal-header
         [:h2.modal-title "Import from Google Tasks"]
         [:p.modal-subtitle
          (case status
            :preview
            (str "Review tasks from \"" (or list-name "Google Tasks") "\" and adjust any repeat cadences before importing.")

            :takeout-lists
            (str "Select which task lists from " (or takeout-file-name "Tasks.json") " to import.")

            "Import tasks from a Google Tasks list or a Google Takeout Tasks.json export.")]]

        (case status
          :loading-lists
          [:div.gtasks-status "Connecting to Google Tasks and loading your lists…"]

          :error
          [:div.gtasks-body
           [:div.auth-error {:role "alert"} (or error "Could not load Google Tasks.")]
           [:div.gtasks-takeout-row
            [:a.btn.btn-secondary.btn-sm.gtasks-takeout-link
             {:href google-takeout-tasks-url
              :target "_blank"
              :rel "noopener noreferrer"}
             (icon-external)
             [:span "Open Google Takeout (Tasks)"]]
            [:label.btn.btn-secondary.btn-sm.gtasks-file-label
             [:span "Load Tasks.json"]
             [:input.gtasks-file-input
              {:type "file"
               :accept ".json,application/json"
               :on {:change [[:event/stop-propagation]
                             [:gtasks/load-takeout-file :event/first-file]]}}]]]
           [:div.editor-footer
            [:span]
            [:div.editor-footer-right
             [:button.btn.btn-ghost.btn-sm
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gtasks/close]]}}
              "Close"]
             [:button.btn.btn-primary.btn-sm
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gtasks/open]]}}
              "Retry"]]]]

          :takeout-lists
          [:div.gtasks-body
           [:div.gtasks-takeout-list-header
            [:span.gtasks-takeout-count
             (str takeout-sel-count " of " (count takeout-lists) " list"
                  (when (not= (count takeout-lists) 1) "s") " selected")]
            [:div.gtasks-takeout-list-actions
             [:button.inline-link-btn
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gtasks/select-all-takeout-lists]]}}
              "Select all"]
             [:button.inline-link-btn
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gtasks/clear-takeout-lists]]}}
              "Clear"]]]

           [:div.gtasks-preview-list
            (for [{:keys [id title items recurrences]} takeout-lists]
              (let [checked? (contains? (set takeout-selected-ids) id)
                    total-n (count items)
                    active-n (count (filter #(and (not= "completed" (:status %))
                                                  (not= "PAST_HIDDEN" (:visibility %))
                                                  (not (and (str/blank? (:title %))
                                                            (str/blank? (:notes %)))))
                                            items))
                    rec-n (count (remove :stopped recurrences))]
                [:label.gtasks-takeout-list-row
                 {:replicant/key id
                  :class (when-not checked? "is-unselected")}
                 [:input {:type "checkbox"
                          :checked checked?
                          :on {:change [[:event/stop-propagation] [:gtasks/toggle-takeout-list id]]}}]
                 [:div.gtasks-preview-info
                  [:span.gtasks-preview-title title]
                  [:span.gtasks-preview-meta
                   (str active-n " active"
                        (when (pos? rec-n) (str " · " rec-n " repeating"))
                        " · " total-n " total")]]]))]

           [:label.gtasks-checkbox-row
            [:input {:type "checkbox"
                     :checked (boolean include-completed?)
                     :on {:change [[:event/stop-propagation] [:gtasks/toggle-include-completed]]}}]
            [:span "Include already-completed one-off tasks"]]

           [:label.gtasks-checkbox-row
            [:input {:type "checkbox"
                     :checked (boolean include-stale-recurring?)
                     :on {:change [[:event/stop-propagation] [:gtasks/toggle-include-stale-recurring]]}}]
            [:span "Include old/stopped repeating tasks (completed long ago)"]]

           [:div.editor-footer
            [:button.btn.btn-ghost.btn-sm
             {:type "button"
              :on {:click [[:event/stop-propagation] [:gtasks/back-to-lists]]}}
             "← Back"]
            [:div.editor-footer-right
             [:button.btn.btn-ghost.btn-sm
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gtasks/close]]}}
              "Cancel"]
             [:button.btn.btn-primary.btn-sm
              {:type "button"
               :disabled (zero? takeout-sel-count)
               :on {:click [[:event/stop-propagation] [:gtasks/preview-takeout-selected]]}}
              (str "Preview " takeout-sel-count " List" (when (not= takeout-sel-count 1) "s"))]]]]

          :preview
          [:div.gtasks-body
           [:div.gtasks-preview-summary
            [:strong (str (count preview-items) " task" (when (not= (count preview-items) 1) "s") " found")]
            [:span
             (str " · " auto-rec-count " auto-detected repeating"
                  (when (pos? (or stale-skipped-count 0))
                    (str " · " stale-skipped-count " old/stopped skipped"))
                  " (scanned " (or completed-scanned 0) " completed record"
                  (when (not= completed-scanned 1) "s") ")")]]

           [:p.field-hint
            "Tasks with the exact same title and description are collapsed into a single task. "
            "Adjust any task's repeat cadence below before importing."]

           (if (empty? preview-items)
             [:div.gtasks-status "No tasks found in this selection."]
             [:div.gtasks-preview-list
              (for [{:keys [id entry selected? already-imported? auto-detected? recovered? stale? recurrence]} preview-items]
                (let [sel-val (dates/recurrence-select-value recurrence)]
                  [:div.gtasks-preview-row
                   {:replicant/key id
                    :class (when-not selected? "is-unselected")}
                   [:div.gtasks-preview-row-top
                    [:label.gtasks-preview-check
                     [:input {:type "checkbox"
                              :checked (boolean selected?)
                              :on {:change [[:event/stop-propagation] [:gtasks/toggle-preview-item id]]}}]
                     [:div.gtasks-preview-info
                      [:span.gtasks-preview-title (:text entry)]
                      [:span.gtasks-preview-meta
                       (dates/format-short-date (:date entry))
                       (when stale?
                         [:span.gtasks-badge.is-existing "Old/stopped repeating"])
                       (when (and recovered? (not stale?))
                         [:span.gtasks-badge.is-recovered "Recovered repeating"])
                       (when (and auto-detected? (not recovered?) (not stale?))
                         [:span.gtasks-badge.is-detected "Auto-detected repeat"])
                       (when already-imported?
                         [:span.gtasks-badge.is-existing "Already imported"])]]]
                    [:select.meta-input.gtasks-repeat-select
                     {:aria-label (str "Repeat cadence for " (:text entry))
                      :value sel-val
                      :on {:change [[:event/stop-propagation]
                                    [:gtasks/set-preview-recurrence id :event/target.value]]}}
                     (for [opt dates/recurrence-options]
                       [:option {:replicant/key (if (str/blank? opt) "none" opt)
                                 :value opt
                                 :selected (= opt sel-val)}
                        (get dates/recurrence-labels opt opt)])]]
                   (when (dates/custom-days-recurrence? recurrence)
                     [:div.gtasks-preview-weekdays
                      (weekday-picker recurrence (fn [day-key] [:gtasks/toggle-preview-day id day-key]))])
                   (when (dates/custom-recurrence? recurrence)
                     [:div.gtasks-preview-weekdays
                      (custom-recurrence-editor
                       {:recurrence recurrence
                        :anchor-date (:date entry)
                        :on-update (fn [field val] [:gtasks/update-preview-custom-recurrence id field val])})])]))])

           [:div.editor-footer
            [:button.btn.btn-ghost.btn-sm
             {:type "button"
              :on {:click [[:event/stop-propagation] [:gtasks/back-to-lists]]}}
             "← Back"]
            [:div.editor-footer-right
             [:button.btn.btn-ghost.btn-sm
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gtasks/close]]}}
              "Cancel"]
             [:button.btn.btn-primary.btn-sm
              {:type "button"
               :disabled (zero? selected-count)
               :on {:click [[:event/stop-propagation] [:gtasks/confirm-import]]}}
              (str "Import " selected-count " Task" (when (not= selected-count 1) "s"))]]]]

          [:div.gtasks-body
           [:label.field-label {:for "gtasks-list-select"} "Google Tasks list"]
           [:select#gtasks-list-select.text-input
            {:value (or selected-list-id "")
             :disabled (= status :importing)
             :on {:change [[:event/stop-propagation] [:gtasks/select-list :event/target.value]]}}
            (when (> (count lists) 1)
              [:option {:replicant/key "__all__"
                        :value "__all__"
                        :selected (= "__all__" selected-list-id)}
               (str "All lists (" (count lists) ")")])
            (for [lst lists]
              [:option {:replicant/key (:id lst)
                        :value (:id lst)
                        :selected (= (:id lst) selected-list-id)}
               (:title lst)])]

           [:label.gtasks-checkbox-row
            [:input {:type "checkbox"
                     :checked (boolean include-completed?)
                     :disabled (= status :importing)
                     :on {:change [[:event/stop-propagation] [:gtasks/toggle-include-completed]]}}]
            [:span "Include already-completed one-off tasks"]]

           [:label.gtasks-checkbox-row
            [:input {:type "checkbox"
                     :checked (boolean include-stale-recurring?)
                     :disabled (= status :importing)
                     :on {:change [[:event/stop-propagation] [:gtasks/toggle-include-stale-recurring]]}}]
            [:span "Include old/stopped repeating tasks (completed long ago)"]]

           [:div.gtasks-takeout-box
            [:p.field-hint
             "Google's Tasks API omits some long-running repeating tasks (Google Issue #273870211). "
             "For a complete import, export Tasks from "
             [:a.gtasks-inline-link
              {:href google-takeout-tasks-url
               :target "_blank"
               :rel "noopener noreferrer"}
              "Google Takeout"]
             " and load the downloaded Tasks.json file:"]

            [:div.gtasks-takeout-row
             [:a.btn.btn-secondary.btn-sm.gtasks-takeout-link
              {:href google-takeout-tasks-url
               :target "_blank"
               :rel "noopener noreferrer"}
              (icon-external)
              [:span "Export on Google Takeout"]]
             [:label.btn.btn-secondary.btn-sm.gtasks-file-label
              [:span "Load Tasks.json"]
              [:input.gtasks-file-input
               {:type "file"
                :accept ".json,application/json"
                :disabled (= status :importing)
                :on {:change [[:event/stop-propagation]
                              [:gtasks/load-takeout-file :event/first-file]]}}]]]]

           [:div.editor-footer
            [:span]
            [:div.editor-footer-right
             [:button.btn.btn-ghost.btn-sm
              {:type "button"
               :disabled (= status :importing)
               :on {:click [[:event/stop-propagation] [:gtasks/close]]}}
              "Cancel"]
             [:button.btn.btn-primary.btn-sm
              {:type "button"
               :disabled (or (= status :importing) (str/blank? selected-list-id))
               :on {:click [[:event/stop-propagation] [:gtasks/run-import]]}}
              (if (= status :importing) "Loading Tasks…" "Preview & Import")]]]])]])))

;; --- Google Calendar Import Modal ---

(def ^:private calendar-range-options
  [["upcoming" "Today & upcoming"]
   ["past-30d" "Last 30 days & upcoming"]
   ["past-year" "Last year & upcoming"]
   ["all" "All events"]])

(defn- gcal-import-modal [calendar-import]
  (when calendar-import
    (let [{:keys [status calendars selected-calendar-id range error
                  preview-items calendar-name]} calendar-import
          selected-count (count (filter :selected? preview-items))
          repeating-count (count (filter #(not (str/blank? (:recurrence %))) preview-items))]
      [:div.modal-backdrop
       {:on {:click [[:event/stop-propagation] [:gcal/close]]}}
       [:div.modal-dialog.gtasks-dialog
        {:class (when (= status :preview) "is-wide")
         :role "dialog"
         :aria-modal "true"
         :aria-label "Import from Google Calendar"
         :on {:click [[:event/stop-propagation]]}}
        [:div.modal-header
         [:h2.modal-title "Import from Google Calendar"]
         [:p.modal-subtitle
          (if (= status :preview)
            (str "Review events from \"" (or calendar-name "Google Calendar") "\" before importing.")
            "Import events (including repeating rules and times) from a Google Calendar into Lifestream.")]]

        (case status
          :loading-calendars
          [:div.gtasks-status "Connecting to Google Calendar and loading your calendars…"]

          :error
          [:div.gtasks-body
           [:div.auth-error {:role "alert"} (or error "Could not load Google Calendar.")]
           [:div.editor-footer
            [:span]
            [:div.editor-footer-right
             [:button.btn.btn-ghost.btn-sm
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gcal/close]]}}
              "Close"]
             [:button.btn.btn-primary.btn-sm
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gcal/open]]}}
              "Retry"]]]]

          :preview
          [:div.gtasks-body
           [:div.gtasks-preview-summary
            [:strong (str (count preview-items) " event" (when (not= (count preview-items) 1) "s") " found")]
            [:span (str " · " repeating-count " repeating")]]

           (if (empty? preview-items)
             [:div.gtasks-status "No events found in this time range."]
             [:div.gtasks-preview-list
              (for [{:keys [id entry selected? already-imported? auto-detected? recurrence]} preview-items]
                (let [sel-val (dates/recurrence-select-value recurrence)
                      t-label (let [ft (dates/format-time-12h (:time entry))]
                                (if (str/blank? ft) "All day" ft))]
                  [:div.gtasks-preview-row
                   {:replicant/key id
                    :class (when-not selected? "is-unselected")}
                   [:div.gtasks-preview-row-top
                    [:label.gtasks-preview-check
                     [:input {:type "checkbox"
                              :checked (boolean selected?)
                              :on {:change [[:event/stop-propagation] [:gcal/toggle-preview-item id]]}}]
                     [:div.gtasks-preview-info
                      [:span.gtasks-preview-title (:text entry)]
                      [:span.gtasks-preview-meta
                       (str (dates/format-short-date (:date entry)) " · " t-label)
                       (when auto-detected?
                         [:span.gtasks-badge.is-detected "Repeating"])
                       (when already-imported?
                         [:span.gtasks-badge.is-existing "Already imported"])]]]
                    [:select.meta-input.gtasks-repeat-select
                     {:aria-label (str "Repeat cadence for " (:text entry))
                      :value sel-val
                      :on {:change [[:event/stop-propagation]
                                    [:gcal/set-preview-recurrence id :event/target.value]]}}
                     (for [opt dates/recurrence-options]
                       [:option {:replicant/key (if (str/blank? opt) "none" opt)
                                 :value opt
                                 :selected (= opt sel-val)}
                        (get dates/recurrence-labels opt opt)])]]
                   (when (dates/custom-days-recurrence? recurrence)
                     [:div.gtasks-preview-weekdays
                      (weekday-picker recurrence (fn [day-key] [:gcal/toggle-preview-day id day-key]))])
                   (when (dates/custom-recurrence? recurrence)
                     [:div.gtasks-preview-weekdays
                      (custom-recurrence-editor
                       {:recurrence recurrence
                        :anchor-date (:date entry)
                        :on-update (fn [field val] [:gcal/update-preview-custom-recurrence id field val])})])]))])

           [:div.editor-footer
            [:button.btn.btn-ghost.btn-sm
             {:type "button"
              :on {:click [[:event/stop-propagation] [:gcal/back-to-calendars]]}}
             "← Back"]
            [:div.editor-footer-right
             [:button.btn.btn-ghost.btn-sm
              {:type "button"
               :on {:click [[:event/stop-propagation] [:gcal/close]]}}
              "Cancel"]
             [:button.btn.btn-primary.btn-sm
              {:type "button"
               :disabled (zero? selected-count)
               :on {:click [[:event/stop-propagation] [:gcal/confirm-import]]}}
              (str "Import " selected-count " Event" (when (not= selected-count 1) "s"))]]]]

          [:div.gtasks-body
           [:label.field-label {:for "gcal-select"} "Google Calendar"]
           [:select#gcal-select.text-input
            {:value (or selected-calendar-id "")
             :disabled (= status :importing)
             :on {:change [[:event/stop-propagation] [:gcal/select-calendar :event/target.value]]}}
            (for [cal calendars]
              [:option {:replicant/key (:id cal)
                        :value (:id cal)
                        :selected (= (:id cal) selected-calendar-id)}
               (str (:summary cal) (when (:primary? cal) " (Primary)"))])]

           [:label.field-label {:for "gcal-range-select"} "Time range"]
           [:select#gcal-range-select.text-input
            {:value (or range "upcoming")
             :disabled (= status :importing)
             :on {:change [[:event/stop-propagation] [:gcal/select-range :event/target.value]]}}
            (for [[rval rlabel] calendar-range-options]
              [:option {:replicant/key rval
                        :value rval
                        :selected (= rval (or range "upcoming"))}
               rlabel])]

           [:p.field-hint "Recurring events keep their repeat rules automatically (daily, weekdays, weekly, specific days, monthly, or yearly). Already-imported events are deduplicated."]

           [:div.editor-footer
            [:span]
            [:div.editor-footer-right
             [:button.btn.btn-ghost.btn-sm
              {:type "button"
               :disabled (= status :importing)
               :on {:click [[:event/stop-propagation] [:gcal/close]]}}
              "Cancel"]
             [:button.btn.btn-primary.btn-sm
              {:type "button"
               :disabled (or (= status :importing) (str/blank? selected-calendar-id))
               :on {:click [[:event/stop-propagation] [:gcal/run-import]]}}
              (if (= status :importing) "Loading Events…" "Preview & Import")]]]])]])))

;; --- Day Row in the Vertical Schedule Feed ---

(defn- day-row [day state mru-tags read-only?]
  (let [{:keys [date entries observations today? past? month-header gap-days]} day
        {:keys [editing-id editing-occ-key open-dropdown entry-tag-input composer
                dragging-id drag-over-id drag-over-date
                animating-completed animating-moved active-tags tag-colors]} state
        has-entries? (boolean (seq entries))
        inline-composer? (and (not read-only?)
                              composer
                              (= (:mode composer) :inline)
                              (= (:date composer) date))
        is-drop-target? (= drag-over-date date)
        obs-count (count observations)
        obs-idx-by-id (into {} (map-indexed (fn [i o] [(:id o) i]) observations))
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
               :on (if read-only?
                     {}
                     {:dragover [[:event/prevent-default] [:entry/drag-over-day date]]
                      :drop [[:event/prevent-default] [:entry/drop-on-day date]]})}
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
          (for [e entries]
            (let [obs-idx (get obs-idx-by-id (:id e))
                  occ-key (or (:occurrence-key e) (:id e))
                  is-editing? (and (= editing-id (:id e))
                                   (or (nil? editing-occ-key)
                                       (= editing-occ-key occ-key)
                                       (and (= editing-occ-key (:id e)) (not (:virtual-occurrence? e)))))]
              (entry-row-card e {:is-editing? is-editing?
                                 :read-only? read-only?
                                 :obs-index obs-idx
                                 :obs-count obs-count
                                 :mru-tags mru-tags
                                 :tag-colors tag-colors
                                 :entry-tag-input entry-tag-input
                                 :open-dropdown open-dropdown
                                 :dragging-id dragging-id
                                 :drag-over-id drag-over-id
                                 :animating-completed animating-completed
                                 :animating-moved animating-moved
                                 :active-tags active-tags
                                 :ideas-panel-position (:ideas-panel-position state)})))])

       (when inline-composer?
         (composer-card composer mru-tags tag-colors open-dropdown false))

       (when (and (not inline-composer?) (not read-only?))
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

;; --- Overdue Tasks Section (Right Before Today) ---

(defn- overdue-section [overdue-tasks state mru-tags read-only?]
  (let [{:keys [editing-id editing-occ-key open-dropdown entry-tag-input
                dragging-id drag-over-id animating-completed animating-moved
                active-tags tag-colors]} state
        cnt (count overdue-tasks)]
    [:div.overdue-block {:replicant/key "overdue-section"}
     [:section.day-row.is-overdue-section
      {:aria-label "Overdue tasks"}
      [:div.day-gutter.overdue-gutter
       [:span.overdue-gutter-label "OVERDUE"]
       [:span.overdue-count-badge (str cnt)]]
      [:div.day-body
       [:div.entries-stack
        (for [t overdue-tasks]
          (let [occ-key (:occurrence-key t)
                is-editing? (and (= editing-id (:id t))
                                 (= editing-occ-key occ-key))]
            (entry-row-card t {:is-editing? is-editing?
                               :read-only? read-only?
                               :obs-index nil
                               :obs-count 0
                               :mru-tags mru-tags
                               :tag-colors tag-colors
                               :entry-tag-input entry-tag-input
                               :open-dropdown open-dropdown
                               :dragging-id dragging-id
                               :drag-over-id drag-over-id
                               :animating-completed animating-completed
                               :animating-moved animating-moved
                               :active-tags active-tags
                               :ideas-panel-position (:ideas-panel-position state)})))]]]]))

;; --- Aspirational Project Ideas Panel (Dateless, Sized, Manually Orderable) ---

(defn- size-pills [current-size on-select-fn]
  [:div.size-pills {:role "radiogroup" :aria-label "Project size"}
   (for [sz model/idea-sizes]
     (let [selected? (= current-size sz)]
       [:button.size-pill
        {:replicant/key sz
         :type "button"
         :role "radio"
         :title (get model/idea-size-labels sz)
         :aria-label (str "Size " (get model/idea-size-labels sz))
         :aria-checked (if selected? "true" "false")
         :class [(str "size-" (name sz))
                 (when selected? "is-selected")]
         :on {:click [[:event/stop-propagation] (on-select-fn sz)]}}
        (get model/idea-size-short-labels sz)]))])

(defn- idea-composer-card
  [{:keys [text size tags tag-input]} mru-tags tag-colors open-dropdown]
  (let [sz (model/normalize-idea-size size)]
    [:div.idea-composer-card
     {:class (str "size-" (name sz))
      :on {:click [[:event/stop-propagation] [:ui/close-dropdown nil]]}}
     [:div.idea-composer-top
      [:span.idea-size-field-label "Size"]
      (size-pills sz (fn [s] [:idea/composer-update :size s]))]
     [:textarea.editor-textarea.idea-composer-textarea
      {:replicant/key "idea-composer-ta"
       :rows 2
       :placeholder "Aspirational project idea…"
       :value (or text "")
       :replicant/on-mount [[:dom/focus-end :dom/node]]
       :on {:input [[:idea/composer-update :text :event/target.value]
                    [:dom/auto-resize :dom/node]]
            :keydown [[:idea/composer-keydown :event/key :event/meta-or-ctrl? :event/shift?]]}}]
     (tags-editor
      {:current-tags tags
       :all-mru-tags mru-tags
       :tag-colors tag-colors
       :input-val tag-input
       :dropdown-id :idea-composer-tags
       :open-dropdown open-dropdown
       :on-add (fn [tag] [:idea/composer-add-tag tag])
       :on-remove (fn [tag] [:idea/composer-remove-tag tag])
       :on-input (fn [val] [:idea/composer-update :tag-input val])
       :on-keydown (fn [k] [:idea/composer-tag-keydown k])})
     [:div.editor-footer
      [:span.editor-hint "Enter to save · Esc to cancel"]
      [:div.editor-footer-right
       [:button.btn.btn-ghost.btn-sm
        {:type "button"
         :on {:click [[:event/stop-propagation] [:idea/composer-cancel]]}}
        "Cancel"]
       [:button.btn.btn-primary.btn-sm
        {:type "button"
         :disabled (str/blank? text)
         :on {:click [[:event/stop-propagation] [:idea/composer-submit]]}}
        "Add"]]]]))

(defn- idea-side-panel
  [idea {:keys [idx total-count mru-tags tag-colors idea-tag-input open-dropdown today
                android-mode? ideas-panel-position]}]
  (let [{:keys [id size tags iceboxed]} idea
        sz (model/normalize-idea-size size)
        size-cls (str "size-" (name sz))
        iceboxed? (boolean iceboxed)
        can-up? (> idx 0)
        can-down? (< idx (dec total-count))
        on-left? (= :left (model/normalize-ideas-panel-position ideas-panel-position))]
    [:div.idea-side-panel-bridge
     {:class (if on-left? "is-side-right" "is-side-left")
      :replicant/on-mount [[:dom/position-idea-panel :dom/node]]
      :replicant/on-update [[:dom/position-idea-panel :dom/node]]
      :on {:click [[:event/stop-propagation] [:ui/close-dropdown nil]]}}
     [:div.entry-side-panel.idea-side-panel
      {:class [size-cls (when iceboxed? "is-iceboxed")]}
      [:div.side-panel-section
       [:div.idea-editor-row
        [:span.idea-size-field-label "Size"]
        (size-pills sz (fn [s] [:idea/update-field id :size s]))]]
      [:div.side-panel-section
       (tags-editor
        {:current-tags tags
         :all-mru-tags mru-tags
         :tag-colors tag-colors
         :input-val idea-tag-input
         :dropdown-id :idea-tags
         :open-dropdown open-dropdown
         :on-focus [:idea/pin-editor]
         :on-blur [:idea/unpin-editor]
         :on-add (fn [tag] [:idea/add-tag id tag])
         :on-remove (fn [tag] [:idea/remove-tag id tag])
         :on-input (fn [val] [:idea/set-tag-input val])
         :on-keydown (fn [k] [:idea/tag-keydown id k])})]
      [:div.side-panel-footer.idea-editor-footer
       [:div.editor-footer-left
        [:button.btn.btn-danger-ghost.btn-sm
         {:type "button"
          :on {:click [[:event/stop-propagation] [:idea/delete id]]}}
         (icon-trash)
         [:span "Delete"]]
        [:button.btn.btn-ghost.btn-sm.btn-move-to-stream
         {:type "button"
          :title "Schedule on Today in the main stream"
          :on {:click [[:event/stop-propagation] [:idea/move-to-stream id today]]}}
         (icon-arrow-left)
         [:span "Today"]]
        [:button.btn.btn-ghost.btn-sm.btn-idea-icebox
         {:type "button"
          :class (when iceboxed? "is-in-icebox")
          :title (if iceboxed? "Remove from icebox" "Move to icebox")
          :aria-label (if iceboxed? "Remove from icebox" "Move to icebox")
          :on {:click [[:event/stop-propagation] [:idea/toggle-icebox id]]}}
         (icon-icebox)]
        (when (and android-mode? (> total-count 1))
          [:div.reorder-group
           [:button.icon-btn.btn-xs
            {:type "button"
             :disabled (not can-up?)
             :title "Move idea up"
             :on {:click [[:event/stop-propagation] [:idea/move-direction id :up]]}}
            (icon-arrow-up)]
           [:button.icon-btn.btn-xs
            {:type "button"
             :disabled (not can-down?)
             :title "Move idea down"
             :on {:click [[:event/stop-propagation] [:idea/move-direction id :down]]}}
            (icon-arrow-down)]])]
       [:button.btn.btn-secondary.btn-sm.btn-idea-done
        {:type "button"
         :title "Mark idea as done"
         :on {:click [[:event/stop-propagation] [:idea/toggle-done id]]}}
        (icon-check)
        [:span "Done"]]]]]))

(defn- idea-card
  [idea {:keys [idx total-count is-editing? read-only? dragging-idea-id drag-over-idea-id
                active-tags tag-colors mru-tags idea-tag-input open-dropdown today
                android-mode? ideas-panel-position]}]
  (let [{:keys [id text size tags completed iceboxed]} idea
        sz (model/normalize-idea-size size)
        size-cls (str "size-" (name sz))
        completed? (boolean completed)
        iceboxed? (boolean iceboxed)
        can-up? (> idx 0)
        can-down? (< idx (dec total-count))
        editing-active? (and is-editing? (not read-only?))]
    [:div.idea-row-wrap
     (cond-> {:replicant/key id
              :class (when editing-active? "is-active-row")}
       (not read-only?) (assoc :on {:mouseenter [[:idea/hover-enter id]]}))

     [:div.idea-card
      {:class [size-cls
               (when editing-active? "is-editing")
               (when iceboxed? "is-iceboxed")
               (when read-only? "is-read-only")
               (when (= dragging-idea-id id) "is-dragging")
               (when (= drag-over-idea-id id) "is-drag-over")]
       :draggable (if read-only? "false" "true")
       :title (if read-only?
                "Read-only — connect to Google Sheets to edit"
                "Hover to edit · Drag to reorder or drop onto a day in the stream")
       :on (if read-only?
             {:click [[:event/stop-propagation]]}
             {:click [[:event/stop-propagation] [:idea/select id]]
              :dragstart [[:event/set-drag-data id] [:idea/drag-start id]]
              :dragover [[:event/prevent-default] [:event/stop-propagation] [:idea/drag-over id]]
              :drop [[:event/prevent-default] [:event/stop-propagation] [:idea/drop id]]
              :dragend [[:idea/drag-end]]})}
      [:div.idea-card-main
       (when-not read-only?
         [:span.drag-grip {:aria-hidden "true"} (icon-grip)])
       [:label.task-checkbox-wrap.idea-checkbox-wrap
        {:on {:click [[:event/stop-propagation]]}}
        [:input.task-checkbox
         {:type "checkbox"
          :checked completed?
          :disabled read-only?
          :aria-label (str "Mark \"" text "\" as " (if completed? "incomplete" "done"))
          :on {:click [[:event/stop-propagation]]
               :change [[:event/stop-propagation] [:idea/toggle-done id]]}}]
        [:span.checkbox-box]]
       [:span.idea-size-badge
        {:class size-cls
         :title (str "Size: " (get model/idea-size-labels sz))}
        (get model/idea-size-short-labels sz)]
       [:div.idea-card-content
        (if editing-active?
          [:div.entry-text-stack.idea-text-stack
           [:div.idea-text.is-sizer {:class size-cls :aria-hidden "true"}
            (cond
              (str/blank? text) "\u00A0"
              (str/ends-with? text "\n") (str text "\u200B")
              :else text)]
           [:textarea.inline-entry-textarea.idea-inline-textarea
            {:replicant/key (str "idea-ta-" id)
             :class size-cls
             :rows 1
             :autocomplete "off"
             :data-1p-ignore "true"
             :data-lpignore "true"
             :data-bwignore "true"
             :data-form-type "other"
             :data-gramm "false"
             :data-gramm_editor "false"
             :data-enable-grammarly "false"
             :placeholder "Describe your project idea…"
             :value (or text "")
             :replicant/on-mount [[:dom/focus-end :dom/node]]
             :on {:click [[:event/stop-propagation]]
                  :input [[:idea/update-field id :text :event/target.value]]
                  :keydown [[:idea/editor-keydown :event/key :event/meta-or-ctrl?]]}}]]
          [:div.idea-text
           {:class size-cls}
           (if (str/blank? text)
             [:span.entry-placeholder (if read-only? "(Empty idea)" "(Empty idea — hover to type)")]
             text)])
        (when (seq tags)
          [:div.entry-meta-badges
           (for [tag tags]
             [:button.tag-chip
              {:replicant/key tag
               :type "button"
               :class [(tag-color-class tag tag-colors)
                       (when (contains? active-tags tag) "is-active")]
               :title (str "Filter by " tag)
               :on {:click [[:event/stop-propagation] [:ui/toggle-tag-filter tag]]}}
              tag])])]
       (when (and android-mode? (> total-count 1) (not read-only?))
         [:div.entry-actions.idea-reorder-quick
          {:class (when editing-active? "is-hidden-while-editing")
           :aria-hidden (when editing-active? "true")
           :on {:click [[:event/stop-propagation]]}}
          [:button.icon-btn.btn-xs
           {:type "button"
            :disabled (or editing-active? (not can-up?))
            :tabIndex (when editing-active? -1)
            :title "Move up"
            :aria-label "Move idea up"
            :on {:click [[:event/stop-propagation] [:idea/move-direction id :up]]}}
           (icon-arrow-up)]
          [:button.icon-btn.btn-xs
           {:type "button"
            :disabled (or editing-active? (not can-down?))
            :tabIndex (when editing-active? -1)
            :title "Move down"
            :aria-label "Move idea down"
            :on {:click [[:event/stop-propagation] [:idea/move-direction id :down]]}}
           (icon-arrow-down)]])]]

     (when (and editing-active? (nil? dragging-idea-id))
       (idea-side-panel idea {:idx idx
                              :total-count total-count
                              :mru-tags mru-tags
                              :tag-colors tag-colors
                              :idea-tag-input idea-tag-input
                              :open-dropdown open-dropdown
                              :today today
                              :android-mode? android-mode?
                              :ideas-panel-position ideas-panel-position}))]))

(defn- done-idea-card
  [idea {:keys [read-only? active-tags tag-colors]}]
  (let [{:keys [id text size tags]} idea
        sz (model/normalize-idea-size size)
        size-cls (str "size-" (name sz))]
    [:div.done-idea-card
     {:replicant/key id
      :class [size-cls]}
     [:label.task-checkbox-wrap.idea-checkbox-wrap
      {:on {:click [[:event/stop-propagation]]}}
      [:input.task-checkbox
       {:type "checkbox"
        :checked true
        :disabled read-only?
        :aria-label (str "Restore \"" text "\" to Aspirational")
        :on {:click [[:event/stop-propagation]]
             :change [[:event/stop-propagation] [:idea/toggle-done id]]}}]
      [:span.checkbox-box]]
     [:span.idea-size-badge
      {:class size-cls
       :title (str "Size: " (get model/idea-size-labels sz))}
      (get model/idea-size-short-labels sz)]
     [:div.done-idea-content
      [:div.done-idea-text
       (if (str/blank? text) "(Empty idea)" text)]
      (when (seq tags)
        [:div.entry-meta-badges
         (for [tag tags]
           [:button.tag-chip
            {:replicant/key tag
             :type "button"
             :class [(tag-color-class tag tag-colors)
                     (when (contains? active-tags tag) "is-active")]
             :title (str "Filter by " tag)
             :on {:click [[:event/stop-propagation] [:ui/toggle-tag-filter tag]]}}
            tag])])]
     (when-not read-only?
       [:div.done-idea-actions
        [:button.btn.btn-ghost.btn-xs.done-idea-restore-btn
         {:type "button"
          :title "Restore to Aspirational"
          :on {:click [[:event/stop-propagation] [:idea/toggle-done id]]}}
         "Restore"]
        [:button.icon-btn.btn-xs
         {:type "button"
          :title "Delete idea"
          :aria-label "Delete done idea"
          :on {:click [[:event/stop-propagation] [:idea/delete id]]}}
         (icon-trash)]])]))

(defn- aspirational-panel [state mru-tags read-only?]
  (let [{:keys [ideas active-tags editing-idea-id dragging-id dragging-idea-id
                drag-over-idea-id drag-over-ideas-panel? idea-composer
                tag-colors idea-tag-input open-dropdown today android-mode?
                ideas-panel-position ideas-panel-collapsed?
                icebox-ideas-expanded? done-ideas-expanded?]} state
        visible (model/visible-ideas ideas {:active-tags active-tags})
        active-ideas (vec (remove #(or (:completed %) (:iceboxed %)) visible))
        icebox-ideas (vec (filter #(and (:iceboxed %) (not (:completed %))) visible))
        done-ideas (vec (filter :completed visible))
        total (count active-ideas)
        icebox-total (count icebox-ideas)
        pos (model/normalize-ideas-panel-position ideas-panel-position)
        on-left? (= pos :left)
        collapsed? (and (not android-mode?) (boolean ideas-panel-collapsed?))
        dragging-from-stream? (and (not read-only?) (some? dragging-id))
        dnd-handlers (if read-only?
                       {}
                       {:dragover [[:event/prevent-default] [:ideas/drag-over-panel]]
                        :dragleave [[:ideas/drag-leave-panel]]
                        :drop [[:event/prevent-default] [:ideas/drop-on-panel]]})]
    [:aside.ideas-panel
     {:aria-label "Aspirational project ideas"
      :class [(when drag-over-ideas-panel? "is-drop-target")
              (when dragging-from-stream? "is-receiving-stream-drag")
              (when collapsed? "is-collapsed")
              (if on-left? "is-pos-left" "is-pos-right")]
      :on (cond-> dnd-handlers
            collapsed? (assoc :click [[:event/stop-propagation] [:ui/toggle-ideas-panel-collapsed]])
            (and (not android-mode?) (not collapsed?))
            (assoc :mouseleave [[:idea/hover-leave-panel]]))}
     (if collapsed?
       [:div.ideas-collapsed-rail
        [:button.icon-btn.ideas-expand-btn
         {:type "button"
          :title "Expand Aspirational panel"
          :aria-label "Expand Aspirational panel"
          :on {:click [[:event/stop-propagation] [:ui/toggle-ideas-panel-collapsed]]}}
         (if on-left? (icon-chevron-right) (icon-chevron-left))]
        [:span.ideas-rail-sparkle (icon-sparkle)]
        [:span.ideas-count-pill (str total)]
        [:span.ideas-rail-label "Aspirational"]
        [:button.icon-btn.ideas-rail-pos-btn
         {:type "button"
          :title (if on-left? "Move Aspirational panel to right" "Move Aspirational panel to left")
          :aria-label (if on-left? "Move Aspirational panel to right" "Move Aspirational panel to left")
          :on {:click [[:event/stop-propagation] [:ui/toggle-ideas-panel-position]]}}
         (if on-left? (icon-panel-right) (icon-panel-left))]]
       [:div.ideas-panel-body
        [:div.ideas-panel-header
         [:div.ideas-panel-title-group
          (icon-sparkle)
          [:h2.ideas-panel-title "Aspirational"]
          [:span.ideas-count-pill (str total)]]
         [:div.ideas-panel-header-actions
          [:button.btn.btn-secondary.btn-sm.ideas-add-btn
           {:type "button"
            :disabled read-only?
            :title (when read-only? "Connect to Google Sheets to add ideas")
            :on {:click [[:event/stop-propagation] [:idea/open-composer]]}}
           (icon-plus)
           [:span "Idea"]]
          [:div.ideas-panel-desktop-controls
           [:button.icon-btn.ideas-pos-btn
            {:type "button"
             :title (if on-left? "Move panel to right" "Move panel to left")
             :aria-label (if on-left? "Move Aspirational panel to right" "Move Aspirational panel to left")
             :on {:click [[:event/stop-propagation] [:ui/toggle-ideas-panel-position]]}}
            (if on-left? (icon-panel-right) (icon-panel-left))]
           [:button.icon-btn.ideas-collapse-btn
            {:type "button"
             :title "Collapse Aspirational panel"
             :aria-label "Collapse Aspirational panel"
             :on {:click [[:event/stop-propagation] [:ui/toggle-ideas-panel-collapsed]]}}
            (if on-left? (icon-chevron-left) (icon-chevron-right))]]]]

        (when (or drag-over-ideas-panel? dragging-from-stream?)
          [:div.ideas-drop-banner
           {:class (when drag-over-ideas-panel? "is-active")}
           "Drop here to move to Aspirational (removes date/time)"])

        (when (and idea-composer (not read-only?))
          (idea-composer-card idea-composer mru-tags tag-colors open-dropdown))

        (cond
          (seq active-ideas)
          [:div.ideas-stack
           (map-indexed
            (fn [idx idea]
              (idea-card idea {:idx idx
                               :total-count total
                               :is-editing? (= editing-idea-id (:id idea))
                               :read-only? read-only?
                               :dragging-idea-id dragging-idea-id
                               :drag-over-idea-id drag-over-idea-id
                               :active-tags active-tags
                               :tag-colors tag-colors
                               :mru-tags mru-tags
                               :idea-tag-input idea-tag-input
                               :open-dropdown open-dropdown
                               :today today
                               :android-mode? android-mode?
                               :ideas-panel-position pos}))
            active-ideas)]

          (and (empty? icebox-ideas) (empty? done-ideas))
          [:div.ideas-empty
           (if (seq active-tags)
             "No aspirational ideas match the selected tags."
             "Collect dateless project ideas here. Drag any entry over from your stream or click + Idea.")])

        [:div.icebox-ideas-section
         {:class (when icebox-ideas-expanded? "is-expanded")}
         [:button.icebox-ideas-toggle
          {:type "button"
           :aria-expanded (boolean icebox-ideas-expanded?)
           :on {:click [[:event/stop-propagation] [:ui/toggle-icebox-ideas]]}}
          (if icebox-ideas-expanded? (icon-chevron-down) (icon-chevron-right))
          (icon-icebox)
          [:span.icebox-ideas-label "Icebox"]
          [:span.icebox-ideas-count (str icebox-total)]]
         (when icebox-ideas-expanded?
           (if (seq icebox-ideas)
             [:div.icebox-ideas-list
              (map-indexed
               (fn [idx idea]
                 (idea-card idea {:idx idx
                                  :total-count icebox-total
                                  :is-editing? (= editing-idea-id (:id idea))
                                  :read-only? read-only?
                                  :dragging-idea-id dragging-idea-id
                                  :drag-over-idea-id drag-over-idea-id
                                  :active-tags active-tags
                                  :tag-colors tag-colors
                                  :mru-tags mru-tags
                                  :idea-tag-input idea-tag-input
                                  :open-dropdown open-dropdown
                                  :today today
                                  :android-mode? android-mode?
                                  :ideas-panel-position pos}))
               icebox-ideas)]
             [:div.icebox-ideas-empty "No ideas in the icebox."]))]

        (when (seq done-ideas)
          [:div.done-ideas-section
           {:class (when done-ideas-expanded? "is-expanded")}
           [:button.done-ideas-toggle
            {:type "button"
             :aria-expanded (boolean done-ideas-expanded?)
             :on {:click [[:event/stop-propagation] [:ui/toggle-done-ideas]]}}
            (if done-ideas-expanded? (icon-chevron-down) (icon-chevron-right))
            [:span.done-ideas-label "Done ideas"]
            [:span.done-ideas-count (str (count done-ideas))]]
           (when done-ideas-expanded?
             [:div.done-ideas-list
              (for [idea done-ideas]
                (done-idea-card idea {:read-only? read-only?
                                      :active-tags active-tags
                                      :tag-colors tag-colors}))])])])]))

;; --- Habit Stack Panel (Clamped to Bottom on Same Side as Aspirational, Collapsed by Default) ---

(defn- habit-composer-card [{:keys [timing trigger actions]}]
  (let [eff-timing (model/normalize-habit-timing timing)
        acts (vec (if (seq actions) actions [""]))
        can-submit? (or (not (str/blank? trigger))
                        (boolean (some #(not (str/blank? %)) acts)))]
    [:div.habit-composer-card
     {:on {:click [[:event/stop-propagation]]}}
     [:div.habit-form-row
      [:select.meta-select.habit-timing-select
       {:aria-label "Habit timing"
        :value eff-timing
        :on {:click [[:event/stop-propagation]]
             :change [[:habit/composer-update-timing :event/target.value]]}}
       (for [{:keys [value label]} model/habit-timing-options]
         [:option {:replicant/key value
                   :value value
                   :selected (= value eff-timing)}
          label])]
      [:span.habit-phrase "I"]
      [:input.meta-input.habit-trigger-input
       {:type "text"
        :placeholder "e.g. pour my morning coffee"
        :aria-label "Habit trigger"
        :value (or trigger "")
        :replicant/on-mount [[:dom/focus-end :dom/node]]
        :on {:input [[:habit/composer-update-trigger :event/target.value]]
             :keydown [[:habit/composer-keydown -1 :event/key :event/meta-or-ctrl?]]}}]]
     [:div.habit-steps-header
      [:span.habit-phrase ", I should:"]]
     [:div.habit-steps-editor
      (map-indexed
       (fn [idx step]
         [:div.habit-step-row {:replicant/key idx}
          [:span.habit-step-num (str (inc idx) ".")]
          [:input.meta-input.habit-step-input
           {:type "text"
            :placeholder (if (zero? idx) "e.g. drink a glass of water" "next stacked habit…")
            :aria-label (str "Habit step " (inc idx))
            :value (or step "")
            :on {:input [[:habit/composer-update-action idx :event/target.value]]
                 :keydown [[:habit/composer-keydown idx :event/key :event/meta-or-ctrl?]]}}]
          (when (> (count acts) 1)
            [:button.icon-btn.btn-xs.habit-step-remove
             {:type "button"
              :title "Remove step"
              :aria-label (str "Remove step " (inc idx))
              :on {:click [[:event/stop-propagation] [:habit/composer-remove-action idx]]}}
             "×"])])
       acts)
      [:button.inline-link-btn.habit-add-step-btn
       {:type "button"
        :on {:click [[:event/stop-propagation] [:habit/composer-add-action]]}}
       "+ Add step"]]
     [:div.editor-footer
      [:span.editor-hint "⌘/Ctrl + Enter to save"]
      [:div.editor-footer-right
       [:button.btn.btn-ghost.btn-sm
        {:type "button"
         :on {:click [[:event/stop-propagation] [:habit/composer-cancel]]}}
        "Cancel"]
       [:button.btn.btn-primary.btn-sm
        {:type "button"
         :disabled (not can-submit?)
         :on {:click [[:event/stop-propagation] [:habit/composer-submit]]}}
        "Add"]]]]))

(defn- habit-card
  [habit {:keys [idx total-count is-editing? read-only? dragging-habit-id drag-over-habit-id]}]
  (let [{:keys [id timing trigger actions]} habit
        eff-timing (model/normalize-habit-timing timing)
        acts (vec (if (seq actions) actions [""]))
        non-blank-acts (model/parse-habit-actions acts false)
        can-up? (> idx 0)
        can-down? (< idx (dec total-count))
        editing-active? (and is-editing? (not read-only?))]
    [:div.habit-card
     {:replicant/key id
      :class [(when editing-active? "is-editing")
              (when read-only? "is-read-only")
              (when (= dragging-habit-id id) "is-dragging")
              (when (= drag-over-habit-id id) "is-drag-over")]
      :draggable (if read-only? "false" "true")
      :title (if read-only?
               "Read-only — connect to Google Sheets to edit"
               "Click or hover to edit · Drag to reorder")
      :on (if read-only?
            {:click [[:event/stop-propagation]]}
            {:mouseenter [[:habit/hover-enter id]]
             :click [[:event/stop-propagation] [:habit/select id]]
             :dragstart [[:event/set-drag-data id] [:habit/drag-start id]]
             :dragover [[:event/prevent-default] [:event/stop-propagation] [:habit/drag-over id]]
             :drop [[:event/prevent-default] [:event/stop-propagation] [:habit/drop id]]
             :dragend [[:habit/drag-end]]})}
     (if editing-active?
       [:div.habit-card-editor
        {:on {:click [[:event/stop-propagation]]}}
        [:div.habit-form-row
         [:select.meta-select.habit-timing-select
          {:aria-label "Habit timing"
           :value eff-timing
           :on {:click [[:event/stop-propagation]]
                :focus [[:habit/pin-editor]]
                :blur [[:habit/unpin-editor]]
                :change [[:habit/update-timing id :event/target.value]]}}
          (for [{:keys [value label]} model/habit-timing-options]
            [:option {:replicant/key value
                      :value value
                      :selected (= value eff-timing)}
             label])]
         [:span.habit-phrase "I"]
         [:input.meta-input.habit-trigger-input
          {:type "text"
           :placeholder "trigger habit…"
           :aria-label "Habit trigger"
           :value (or trigger "")
           :on {:focus [[:habit/pin-editor]]
                :blur [[:habit/unpin-editor]]
                :input [[:habit/update-trigger id :event/target.value]]
                :keydown [[:habit/editor-keydown :event/key :event/meta-or-ctrl?]]}}]]
        [:div.habit-steps-header
         [:span.habit-phrase ", I should:"]]
        [:div.habit-steps-editor
         (map-indexed
          (fn [step-idx step]
            [:div.habit-step-row {:replicant/key step-idx}
             [:span.habit-step-num (str (inc step-idx) ".")]
             [:input.meta-input.habit-step-input
              {:type "text"
               :placeholder "stacked habit…"
               :aria-label (str "Habit step " (inc step-idx))
               :value (or step "")
               :on {:focus [[:habit/pin-editor]]
                    :blur [[:habit/unpin-editor]]
                    :input [[:habit/update-action id step-idx :event/target.value]]
                    :keydown [[:habit/editor-keydown :event/key :event/meta-or-ctrl?]]}}]
             (when (> (count acts) 1)
               [:button.icon-btn.btn-xs.habit-step-remove
                {:type "button"
                 :title "Remove step"
                 :aria-label (str "Remove step " (inc step-idx))
                 :on {:click [[:event/stop-propagation] [:habit/remove-action id step-idx]]}}
                "×"])])
          acts)
         [:button.inline-link-btn.habit-add-step-btn
          {:type "button"
           :on {:click [[:event/stop-propagation] [:habit/add-action id]]}}
          "+ Add step"]]
        [:div.habit-editor-footer
         [:div.editor-footer-left
          [:button.btn.btn-danger-ghost.btn-sm
           {:type "button"
            :on {:click [[:event/stop-propagation] [:habit/delete id]]}}
           (icon-trash)
           [:span "Delete"]]
          (when (> total-count 1)
            [:div.reorder-group
             [:button.icon-btn.btn-xs
              {:type "button"
               :disabled (not can-up?)
               :title "Move habit stack up"
               :on {:click [[:event/stop-propagation] [:habit/move-direction id :up]]}}
              (icon-arrow-up)]
             [:button.icon-btn.btn-xs
              {:type "button"
               :disabled (not can-down?)
               :title "Move habit stack down"
               :on {:click [[:event/stop-propagation] [:habit/move-direction id :down]]}}
              (icon-arrow-down)]])]
         [:button.btn.btn-ghost.btn-sm
          {:type "button"
           :on {:click [[:event/stop-propagation] [:entry/close-editor]]}}
          "Done"]]]
       [:div.habit-card-main
        (when-not read-only?
          [:span.drag-grip {:aria-hidden "true"} (icon-grip)])
        [:div.habit-sentence
         [:span.habit-phrase (str (model/habit-timing-label eff-timing) " I ")]
         [:span.habit-blank.habit-trigger
          (if (str/blank? trigger) "…" trigger)]
         [:span.habit-phrase ", I should "]
         (if (empty? non-blank-acts)
           [:span.habit-blank.habit-step "…"]
           (interpose
            [:span.habit-sep ", "]
            (map-indexed
             (fn [i step]
               [:span.habit-blank.habit-step {:replicant/key i} step])
             non-blank-acts)))]
        (when (and (> total-count 1) (not read-only?))
          [:div.entry-actions.idea-reorder-quick
           {:on {:click [[:event/stop-propagation]]}}
           [:button.icon-btn.btn-xs
            {:type "button"
             :disabled (not can-up?)
             :title "Move up"
             :aria-label "Move habit stack up"
             :on {:click [[:event/stop-propagation] [:habit/move-direction id :up]]}}
            (icon-arrow-up)]
           [:button.icon-btn.btn-xs
            {:type "button"
             :disabled (not can-down?)
             :title "Move down"
             :aria-label "Move habit stack down"
             :on {:click [[:event/stop-propagation] [:habit/move-direction id :down]]}}
            (icon-arrow-down)]])])]))

(defn- habit-stack-panel [state read-only? both-collapsed?]
  (let [{:keys [habits editing-habit-id habit-composer dragging-habit-id drag-over-habit-id
                ideas-panel-position habits-panel-collapsed?]} state
        total (count habits)
        pos (model/normalize-ideas-panel-position ideas-panel-position)
        on-left? (= pos :left)
        collapsed? (if (some? habits-panel-collapsed?) (boolean habits-panel-collapsed?) true)]
    [:aside.habits-panel
     {:aria-label "Habit stack"
      :class [(when collapsed? "is-collapsed")
              (when (and collapsed? both-collapsed?) "is-rail")
              (if on-left? "is-pos-left" "is-pos-right")]
      :on (when collapsed?
            {:click [[:event/stop-propagation] [:ui/toggle-habits-panel-collapsed]]})}
     (cond
       (and collapsed? both-collapsed?)
       [:div.habits-collapsed-rail
        [:button.icon-btn.habits-expand-btn
         {:type "button"
          :title "Expand Habit Stack"
          :aria-label "Expand Habit Stack"
          :on {:click [[:event/stop-propagation] [:ui/toggle-habits-panel-collapsed]]}}
         (if on-left? (icon-chevron-right) (icon-chevron-left))]
        [:span.habits-rail-icon (icon-layers)]
        [:span.habits-count-pill (str total)]
        [:span.habits-rail-label "Habit Stack"]]

       collapsed?
       [:div.habits-collapsed-bar
        [:div.habits-panel-title-group
         (icon-layers)
         [:h2.habits-panel-title "Habit Stack"]
         [:span.habits-count-pill (str total)]]
        [:button.icon-btn.habits-expand-btn
         {:type "button"
          :title "Expand Habit Stack"
          :aria-label "Expand Habit Stack"
          :on {:click [[:event/stop-propagation] [:ui/toggle-habits-panel-collapsed]]}}
         (icon-chevron-up)]]

       :else
       [:div.habits-panel-body
        [:div.habits-panel-header
         [:div.habits-panel-title-group
          (icon-layers)
          [:h2.habits-panel-title "Habit Stack"]
          [:span.habits-count-pill (str total)]]
         [:div.habits-panel-header-actions
          [:button.btn.btn-secondary.btn-sm.habits-add-btn
           {:type "button"
            :disabled read-only?
            :title (when read-only? "Connect to Google Sheets to add habit stacks")
            :on {:click [[:event/stop-propagation] [:habit/open-composer]]}}
           (icon-plus)
           [:span "Stack"]]
          [:button.icon-btn.habits-collapse-btn
           {:type "button"
            :title "Collapse Habit Stack"
            :aria-label "Collapse Habit Stack"
            :on {:click [[:event/stop-propagation] [:ui/toggle-habits-panel-collapsed]]}}
           (icon-chevron-down)]]]

        (when (and habit-composer (not read-only?))
          (habit-composer-card habit-composer))

        (when (seq habits)
          [:div.habits-stack
           (map-indexed
            (fn [idx h]
              (habit-card h {:idx idx
                             :total-count total
                             :is-editing? (= editing-habit-id (:id h))
                             :read-only? read-only?
                             :dragging-habit-id dragging-habit-id
                             :drag-over-habit-id drag-over-habit-id}))
            habits)])])]))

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
     (when (:undo-delete-idea? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-delete-idea]]}}
        "Undo"])
     (when-let [idea-id (:undo-toggle-done-idea-id toast)]
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:idea/toggle-done idea-id]]}}
        "Undo"])
     (when-let [idea-id (:undo-toggle-icebox-idea-id toast)]
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:idea/toggle-icebox idea-id]]}}
        "Undo"])
     (when (:undo-delete-habit? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-delete-habit]]}}
        "Undo"])
     (when (:undo-end-series? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-end-series]]}}
        "Undo"])
     (when (:undo-move? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-move]]}}
        "Undo"])
     (when (:undo-move-to-ideas? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-move-to-ideas]]}}
        "Undo"])
     (when (:undo-move-to-stream? toast)
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-move-to-stream]]}}
        "Undo"])
     (when-let [tid (:undo-task-id toast)]
       [:button.toast-action
        {:type "button"
         :on {:click [[:event/stop-propagation] [:ui/undo-complete-task tid (:undo-task-date toast)]]}}
        "Undo"])
     [:button.toast-close
      {:type "button"
       :aria-label "Dismiss"
       :on {:click [[:event/stop-propagation] [:ui/dismiss-toast]]}}
      "×"]]))

;; --- Animated Flowing & Spiraling Air Wisps Backdrop ---

(def ^:private stream-wisp-paths
  [{:cls "wisp-1"  :tone "t1" :width 1.45
    :d "M86 28 C114 96 64 166 94 238 C112 282 134 292 126 268 C120 250 98 256 106 278"}
   {:cls "wisp-2"  :tone "t2" :width 1.15
    :d "M196 86 C174 168 224 248 188 336 C172 376 150 382 158 362 C164 348 180 354 174 370"}
   {:cls "wisp-3"  :tone "t3" :width 1.5
    :d "M304 18 C336 104 274 194 312 286 C332 332 358 340 348 314 C340 292 316 300 324 322"}
   {:cls "wisp-4"  :tone "t1" :width 1.35
    :d "M454 72 C420 162 480 244 442 340 C426 382 402 394 412 370 C418 354 440 362 430 380"}
   {:cls "wisp-5"  :tone "t2" :width 1.45
    :d "M614 36 C584 112 638 184 602 260 C584 298 560 304 570 282 C576 266 596 274 588 292"}
   {:cls "wisp-6"  :tone "t3" :width 1.1
    :d "M696 136 C670 222 714 304 684 398 C672 434 654 438 660 420"}
   {:cls "wisp-7"  :tone "t2" :width 1.45
    :d "M134 388 C164 464 110 534 144 616 C160 658 186 664 176 640 C170 620 148 628 156 648"}
   {:cls "wisp-8"  :tone "t1" :width 1.5
    :d "M364 406 C332 492 394 574 356 666 C338 712 312 716 322 690 C328 672 350 680 342 700"}
   {:cls "wisp-9"  :tone "t3" :width 1.4
    :d "M538 368 C570 454 514 534 552 626 C568 668 592 672 582 648 C576 632 556 640 564 658"}
   {:cls "wisp-10" :tone "t1" :width 1.15
    :d "M62 468 C86 554 46 634 78 730 C88 762 106 766 100 748"}
   {:cls "wisp-11" :tone "t2" :width 1.25
    :d "M252 518 C224 594 272 664 242 746 C230 780 208 784 216 764 C222 750 238 756 232 770"}
   {:cls "wisp-12" :tone "t3" :width 1.35
    :d "M648 476 C618 558 674 634 636 726 C620 766 596 770 606 746 C612 730 632 738 622 756"}])

(defn- stream-backdrop []
  [:div.stream-backdrop {:aria-hidden "true"}
   [:svg.stream-backdrop-svg
    {:viewBox "0 0 760 820"
     :preserveAspectRatio "xMidYMin slice"
     :fill "none"}
    (for [{:keys [cls tone width d]} stream-wisp-paths]
      [:path.stream-wisp
       {:replicant/key cls
        :class [cls tone]
        :d d
        :pathLength "100"
        :stroke-width (str width)
        :stroke-linecap "round"}])]])

;; --- Main Schedule View ---

(defn schedule-view [state]
  (let [read-only? (model/read-only? state)
        mru-tags (model/sorted-tags-by-mru (:entries state) (:tag-mru state) (:ideas state))
        feed-opts {:today (:today state)
                   :window-before (:window-before state)
                   :window-after (:window-after state)
                   :hide-completed? (:hide-completed? state)
                   :editing-id (:editing-id state)
                   :editing-occ-key (:editing-occ-key state)
                   :active-type (:active-type state)
                   :active-tags (:active-tags state)
                   :animating-completed (:animating-completed state)
                   :composer-date (when (= :inline (get-in state [:composer :mode]))
                                    (get-in state [:composer :date]))}
        days (model/build-feed-days (:entries state) feed-opts)
        {:keys [earlier-count later-count]} (model/feed-edge-counts (:entries state) feed-opts)
        overdue-tasks (model/overdue-tasks (:entries state)
                                           {:today (:today state)
                                            :active-type (:active-type state)
                                            :active-tags (:active-tags state)
                                            :animating-completed (:animating-completed state)})
        past-days (filter :past? days)
        from-today-days (remove :past? days)
        active-pane (or (:active-mobile-pane state) :stream)
        ideas-count (count (model/visible-ideas (:ideas state) {:active-tags (:active-tags state)}))
        ideas-pos (model/normalize-ideas-panel-position (:ideas-panel-position state))
        on-left? (= ideas-pos :left)
        ideas-collapsed? (and (not (:android-mode? state)) (boolean (:ideas-panel-collapsed? state)))
        habits-collapsed? (if (some? (:habits-panel-collapsed? state))
                            (boolean (:habits-panel-collapsed? state))
                            true)
        both-collapsed? (and (not (:android-mode? state)) ideas-collapsed? habits-collapsed?)]
    [:div.app-shell
     {:data-theme (model/normalize-theme (:theme state))
      :class [(when (:android-mode? state) "is-android-app")
              (when read-only? "is-read-only")]
      :on {:click [[:entry/close-editor]]}}
     (header-bar state mru-tags read-only?)
     (read-only-banner state)

     ;; Mobile / Android swipeable pane indicator bar
     [:div.mobile-pane-switcher
      {:role "tablist"
       :aria-label "Switch between Stream and Aspirational ideas"
       :on {:click [[:event/stop-propagation]]}}
      [:button.mobile-pane-tab
       {:type "button"
        :role "tab"
        :aria-selected (if (= active-pane :stream) "true" "false")
        :class (when (= active-pane :stream) "is-active")
        :on {:click [[:event/stop-propagation] [:ui/set-mobile-pane :stream]]}}
       "Stream"]
      [:button.mobile-pane-tab
       {:type "button"
        :role "tab"
        :aria-selected (if (= active-pane :ideas) "true" "false")
        :class (when (= active-pane :ideas) "is-active")
        :on {:click [[:event/stop-propagation] [:ui/set-mobile-pane :ideas]]}}
       [:span "Aspirational"]
       (when (pos? ideas-count)
         [:span.mobile-pane-count (str ideas-count)])]]

     [:div.workspace-viewport
      {:class (if (= active-pane :ideas) "is-pane-ideas" "is-pane-stream")}
      [:div.workspace-track
       {:class [(when on-left? "is-ideas-left")
                (when both-collapsed? "is-ideas-collapsed")]}
       [:main.feed-container
        (stream-backdrop)
        [:div.feed-edge-control.edge-top
         [:button.btn.btn-subtle
          {:type "button"
           :on {:click [[:event/stop-propagation] [:ui/load-earlier-days]]}}
          (if (pos? earlier-count)
            (str "↑ Load earlier days (" earlier-count " earlier)")
            "↑ Load earlier days")]]

        [:div.schedule-feed
         (for [day past-days]
           (day-row day state mru-tags read-only?))
         (when (seq overdue-tasks)
           (overdue-section overdue-tasks state mru-tags read-only?))
         (for [day from-today-days]
           (day-row day state mru-tags read-only?))]

        [:div.feed-edge-control.edge-bottom
         [:button.btn.btn-subtle
          {:type "button"
           :on {:click [[:event/stop-propagation] [:ui/load-later-days]]}}
          (if (pos? later-count)
            (str "↓ Load later days (" later-count " later)")
            "↓ Load later days")]]]

       [:div.side-panels-column
        {:class [(when both-collapsed? "is-both-collapsed")
                 (when ideas-collapsed? "is-ideas-collapsed")
                 (when habits-collapsed? "is-habits-collapsed")
                 (if on-left? "is-pos-left" "is-pos-right")]}
        (aspirational-panel state mru-tags read-only?)
        (habit-stack-panel state read-only? both-collapsed?)]]]

     (when-not read-only?
       (modal-composer (:composer state) mru-tags (:tag-colors state) (:open-dropdown state)))
     (gtasks-import-modal (:tasks-import state))
     (gcal-import-modal (:calendar-import state))
     (toast-banner (:toast state))]))

;; --- Root App Component ---

(defn root-view [state]
  (if (= (:auth-status state) :ready)
    (schedule-view state)
    (auth-view state)))
