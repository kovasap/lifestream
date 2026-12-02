# lifestream
A view onto life events

## Architecture

### Data Model

Lifestream is a tool to create, read, update, and delete (CRUD) life log entries that fit into three categories:

1. **Events:** These are things that are going to happen at a specific time no matter what, usually coordinated with other people.
2. **Observations:** These are free-form notes about things that happened on a specific day.  They can be ordered relative to each other on that day.
3. **Tasks:** These are things that should be done on a specific day and can be checked off.

### Data Storage

All life log entries are stored in a single Google sheets spreadsheet called "Lifestream".  When using any lifestream frontend the user will be prompted to log into their Google account.  Then the frontend will look for a spreadsheet with this name and load it.  Or create one if one doesn't exist.  

This sheet should have column-specific styling.  To be specific:

 - the "text" column should be wider and wrap text
 - date fields should be formatted as dates 
 - the "type" field should have a dropdown menu where you can see the different type options (data validation)

Do other styling as appropriate.

The fields should also be ordered like:

1. Date
2. text
3. completed
4. other fields 

Fields that a user may care about viewing / editing should be placed first in the sheet.

### Import from Google Tasks

Add functionality to import tasks from a specific google tasks list (reminders by default) into the spreadsheet.

### Web App

The web app should be coded in cljs using replicant as the data model, like https://github.com/kovasap/yatg.  It should be a pure static website with no backend (it should talk directly to the google sheet to get data).

It should show a single vertical scrolling feed like the Google calendar "schedule" feature with life log entries being laid out across all time.  The current day should be shown in the center.  

Clicking on an entry should allow you to edit or delete it.  It should get bigger in the UI when you do this and a cursor should appear letting you start typing with one click.  

You should be able to click and drag entries to move them to different dates.

Tasks should have a checkbox on them that lets you easily mark them as completed.

There should be a toggle on the screen to let you hide completed tasks.

TODO add support for recurring tasks.  These should behave like those in google tasks / calendar.  They should always be visible on every day that they recur.

TODO add brief but stylish animations when a task is checked off, and when any entry is moved from one day to another.

TODO when dragging / dropping entries, they should re-order themselves on a specific day when the user is dragging within a single day.

TODO when refreshing the page you shouldn't need to sign in again.

### Android App

There should also be a companion android app.  This app should include a widget that can be placed on the home screen and interacted with like the Google calendar schedule widget.

The app should send push notifications when new events are coming up.

It should also send push notifications for all tasks that occur on that day.  These push notifications should include an option to mark the task as complete, like the google tasks app.

When opening the app, you should see the same UI as the web app, but with larger buttons that are easier to interact with from a phone.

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

1. In [Google Cloud Console](https://console.cloud.google.com/), enable **Google Sheets API** and **Google Drive API**.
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


