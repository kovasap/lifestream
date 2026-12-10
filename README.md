# lifestream
A view onto life events

## Architecture

### Data Model

Lifestream is a tool to create, read, update, and delete (CRUD) life log entries that fit into three categories:

1. **Events:** These are things that are going to happen at a specific time no matter what, usually coordinated with other people.
2. **Observations:** These are free-form notes about things that happened on a specific day.  They can be ordered relative to each other on that day.
3. **Tasks:** These are things that should be done on a specific day and can be checked off.

### Data Storage

All life log entries are stored in a single Google Sheets spreadsheet called "Lifestream". When using any Lifestream frontend, the user logs into their Google account and the frontend loads the spreadsheet named "Lifestream" or creates one if it does not exist.

The sheet uses column-specific styling:

- The `text` column is wide and wraps text.
- The `date` column is formatted as dates (`yyyy-mm-dd`).
- The `type` and `recurrence` columns include dropdown data validation.
- The header row is frozen and styled, `time` is formatted as time, `completed` is centered, and metadata columns are muted.

Columns are ordered with user-facing fields first: `date`, `text`, `completed`, `type`, `time`, `tags`, `recurrence`, `completed_dates`, `order`, `id`, `created_at`, `updated_at`.

### Import from Google Tasks & Google Calendar

Lifestream imports tasks from a chosen Google Tasks list (defaulting to "Reminders") and events (including times and repeating rules) from a chosen Google Calendar directly into the spreadsheet, deduplicating previously imported items automatically.

### Web App

The web app is written in ClojureScript using Replicant as the data-driven rendering model (similar to https://github.com/kovasap/yatg). It is a pure static website with no backend that talks directly to the Google Sheet.

It displays a single vertical scrolling feed like the Google Calendar "schedule" view, laying out life log entries across all time with the current day centered.

Hovering over an entry (or tapping it on touch devices) places a live cursor directly in the text without resizing the card—growing automatically if text wraps—and opens a floating panel to the right for tags, date, recurrence, type, and delete.

You can click and drag entries across days to reschedule them, or drag entries within a single day to reorder them.

Tasks have a checkbox to mark them completed. Both tasks and events can recur (daily, weekdays, weekly, specific days of the week, monthly, or yearly), appearing on every matching day with shared cadence edits and per-day task completion; observations do not recur.

A toggle in the header hides completed tasks. Checking off a task or moving an entry between days plays a brief transition animation.

Entries support multiple custom-colored string tags, and the feed can be filtered by tag; both the filter menu and entry tag dropdowns sort tags by most recently used.

Your sign-in session is persisted across page refreshes so you do not need to sign in again on reload.

### Android App

The companion Android app embeds the web app UI with larger touch-friendly controls and includes an interactive home screen Schedule widget modeled after the Google Calendar schedule widget.

It sends notifications before upcoming events and daily notifications for all incomplete tasks due that day, with **Mark Complete** and **Reschedule** actions directly on each task notification.

Both the home screen widget and popup dialogs support Android dark mode automatically.

The app and widget sync continuously with the Google Sheet in the background via WorkManager (every 15 minutes, on widget updates, on resume, and before daily task notifications) so new data arrives without opening the app manually.

## Running the Web App

### Prerequisites

- Node.js & npm
- Java & Clojure CLI (`clojure`)

### Development

```bash
npm install
npm run dev
```

Then open [http://localhost:8080](http://localhost:8080).

### Production Static Build

```bash
npm run build
```

This outputs a pure static site in `public/` (`index.html`, `config.js`, `css/styles.css`, and `js/main.js`) that can be hosted on any static file host (GitHub Pages, Netlify, Cloudflare Pages, S3, etc.).

### Google Sheets Setup

1. In [Google Cloud Console](https://console.cloud.google.com/), enable **Google Sheets API**, **Google Drive API**, and (for Google Tasks import) **Google Tasks API**.
2. Under **Google Auth Platform → Audience** (OAuth consent screen), add your Google account as a **Test user** while the app is in Testing mode (or publish the app — Lifestream requests only the non-sensitive `https://www.googleapis.com/auth/drive.file` scope, which restricts access strictly to the `"Lifestream"` spreadsheet created by this app).
3. Under **APIs & Services → Credentials**, create an **OAuth 2.0 Client ID** of type **Web application**.
4. Add your app's origin (e.g., `http://localhost:8080` for local dev, or your deployed HTTPS origin) to **Authorized JavaScript origins**.
5. Paste the Client ID into the sign-in screen (saved in `localStorage`) or pre-fill it in `public/config.js`.
6. Sign in with Google — Lifestream will look for a Google Sheet named `"Lifestream"` created by the app and load it, or create one automatically if it does not exist.

You can also click **Try Demo Mode** on the sign-in screen to explore the app immediately with local browser storage.

### Tests

```bash
npm test
```

## Running the Android Companion App

The Android companion app lives in `android/`. It bundles the compiled static web app inside a native Kotlin shell with touch-sized controls, an interactive home screen Schedule widget, and upcoming event & daily task notifications (with a **Mark Complete** action button).

### Prerequisites

- Android SDK installed (set `ANDROID_HOME` or `sdk.dir` in `android/local.properties`; installed locally at `/home/kovas/android-sdk`).
- Build the static web app first (`npm run build`) so `public/js/main.js` is up to date before packaging the APK.

### Build & Test

```bash
npm run build
cd android
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Install it on a USB-connected Android device with:

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

### Android Google OAuth Setup

For native Google Sign-In on Android (using the same Google Cloud project and `drive.file` scope as the web app):

1. Print your debug keystore SHA-1 fingerprint:
   ```bash
   keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
   ```
2. In Google Cloud Console → **APIs & Services → Credentials**, create an **OAuth 2.0 Client ID** of type **Android**:
   - **Package name:** `com.lifestream.app`
   - **SHA-1 certificate fingerprint:** paste the SHA-1 from step 1.
3. Because both the Web and Android OAuth Client IDs live in the same Google Cloud project, both frontends automatically share access to the same `"Lifestream"` Google Sheet via the `drive.file` scope.

### Widget & Notifications

- **Home Screen Widget:** Long-press your home screen → **Widgets** → add **Lifestream Schedule**. You can scroll upcoming days, check off tasks directly on the widget, tap entries to open them, tap **+** to add an entry, or tap **↻** to refresh from Google Sheets.
- **Notifications:** Tap the gear icon in the Android app header to configure the upcoming event reminder lead time (default **15 minutes before**), the daily task reminder time (default **9:00 AM**), or send test notifications.


