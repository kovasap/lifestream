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

### Web App

The web app should be coded in cljs using replicant as the data model, like https://github.com/kovasap/yatg.  It should be a pure static website with no backend (it should talk directly to the google sheet to get data).

It should show a single vertical scrolling feed like the Google calendar "schedule" feature with life log entries being laid out across all time.  The current day should be shown in the center.  

Clicking on an entry should allow you to edit or delete it.  It should get bigger in the UI when you do this and a cursor should appear letting you start typing with one click.  

Tasks should have a checkbox on them that lets you easily mark them as completed.

There should be a toggle on the screen to let you hide completed tasks.
