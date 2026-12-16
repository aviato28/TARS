# TARS — spec (agreed plan, do not re-plan)

Small offline-first Android capture app for Naman (airline pilot, Samsung phone, often offline). Named after the robot in Interstellar.

## Ground rules
- Keep Claude usage minimal: cheapest model per piece; delegate building to Haiku/Sonnet helpers where possible.
- In-app updates required: app checks this repo's GitHub releases and installs itself (approach copied from CrewBrew, aviato28/av-caffiene). No manual sideloading.
- Small phases. One short report after each (what works, what to test on phone, what's left).
- No screenshots/renders unless unavoidable. Unit tests only for logic (tagging, clash checks).

## App
- Kotlin, Jetpack Compose, dark theme like a modern dark home-screen widget (teal accent). Offline-first, Room.
- Capture: big text box at top of main screen, keyboard open on launch; Android share-sheet target (YouTube, Maps, Instagram links); mic button with on-device Whisper (whisper.cpp, small model downloaded on first use, not in repo), audio kept with the note.
- Everything lands in Inbox. Local rule-based tagger guesses the tab (book, film/show, place, plan, task, health); one tap to fix.
- Tabs (swipe): Inbox, Tasks, Plans, Places, Books, Watch, Health. Tasks: tick circles, due dates, recurring options, alerts (replaces Samsung Reminders).
- Quick taps: water +250 ml, coffee +1, mood (5 faces), logged to Health.
- Home-screen widget (wide, fills space under another widget): last few notes today, "+ jot" bar that opens app ready to type, water/coffee/mood taps.
- Plan check (offline): read phone calendar (CalendarContract) for duty events; flag a plan too close to a duty, allowing travel + getting-ready buffers, e.g. "Sunday 11:00 brunch, tight before 14:10 report".
- Timed reminders go on a local "TARS" calendar on the phone.
- Sync: one JSON file to Naman's Google Drive whenever there's signal. A Claude assistant reads it from Drive and files things elsewhere; the Watch tab will later be read by his Penumbra+ app.
- Tap a note: change tab, set reminder, share out (Android share sheet, e.g. BeeN app).
- Settings: Drive account, reminder sound, update check. Nothing else.

## Phases
1. App shell, capture box, Inbox + local storage, widget (with quick taps), in-app updater, GitHub release workflow. **(this one)**
2. Tabs, tagger, Tasks with alerts.
3. Drive sync, share-sheet target.
4. Calendar plan check, TARS calendar reminders.
5. Whisper mic.

## Release / update mechanics
- Repo is public, so the updater reads `releases/latest` with no token.
- Push a tag `vX.Y.Z` → `release.yml` builds a signed APK (versionName = tag, versionCode = run number) and attaches it to the release. The app compares tag to its versionName.
- Signing key lives in repo secrets `KEYSTORE_BASE64` + `KEYSTORE_PASSWORD`; it must never change or updates stop installing.
