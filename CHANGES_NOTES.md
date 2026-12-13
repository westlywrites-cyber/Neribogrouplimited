# Phase 1d: start-up memory and a Back crash in the OPay window (NOT yet compiled or tested on a phone)

Backend: NOT touched. No SQL. Data format unchanged.

- Freeze report (Storage Room, on the PIN screen, just after start): the main thread again waited for memory cleaning. At start-up the app read
  and parsed the whole company file twice at the same time (the loader, and the reminder check that runs on every resume) and then ran the sync
  check, so the memory filled up.
  - The reminder check now waits until the company is loaded and uses it from memory instead of reading the file again.
  - Turning the whole company into text or back (load, peek, toJsonShared) now goes one at a time (LedgerStorage.heavy), so these big jobs never pile up.
  - The start-up sync check starts 2.5 seconds after the company is loaded.
- Crash report (NCO, OPay window): IndexOutOfBoundsException in androidx.navigation.compose NavHost (version 2.8.0, a known bug with two Back
  presses in a row). The Dell Back (right mouse button and Esc) now ignores a second Back within 350 ms.
  If it still happens, the library version in gradle/libs.versions.toml (navigationCompose) needs to be raised; that file is outside app/.
- Changed: data/LedgerStorage.kt, notify/ReminderNotifier.kt, MainActivity.kt, AppViewModel.kt, feature/dell/DellOfficeScreen.kt.
- Not measured on a phone.

# Phase 1c: less memory churn after an edit (NOT yet compiled or tested on a phone)

Backend: NOT touched. No SQL. Data format unchanged.

- Cause (from the freeze report of the NCO freeze at 08:20): the main thread was "WaitingForGcToComplete". Every edit made the phone turn
  the whole company (94,236 users) into text several times (saving, sync, the sync safety check), each time creating a huge amount of
  temporary memory, so the screen had to wait for memory cleaning.
- The text of the whole company is now built once per edit and shared by saving and sync (LedgerStorage.toJsonShared, kept softly,
  dropped when memory is short). The sync safety check still runs exactly as before.
- Saving to the file: a burst of edits is written once (1.5 s wait), and it is written at once when the app goes to the background, when a
  Claude roll needs it, and when the app is closed. The file is streamed to the disk without a second copy of the text in memory.
- Money and date formatters are created once per thread instead of for every number drawn.
- Changed: data/LedgerStorage.kt, data/LedgerWriter.kt, cloud/SyncEngine.kt, ui/FormatMoney.kt, AppViewModel.kt.
- Not measured on a phone. The biggest fix (sending only the changed records instead of whole documents) is still phase 4.

# Freeze reporter (NOT yet compiled or tested on a phone)

Backend: NOT touched. No SQL.

- "NCO isn't responding" is a freeze, not a crash, so the crash box could not show it. On Android 11 or newer, the app now also reads
  the freeze record Android keeps (where the main thread was stuck) the next time it opens, and shows it in the same box with Copy and Close.
- The saved error or freeze is read in the background when the app opens.
- Changed: data/CrashLog.kt, MainActivity.kt (together with data/Models.kt from the previous note). Shared by all three apps.

# Phase 1b: the screen no longer re-counts all users on every redraw (NOT yet compiled or tested on a phone)

Backend: NOT touched. No SQL. Stored data and the cloud format are exactly the same; only how the totals are worked out changes.

- Cause found by reading the code: the user totals (total, Premium, Pro, Free, channels, new today, active today, not seen 7 days,
  plans ending soon, income and expenses) were recounted from the whole user list every time a screen redrew. With 94,236 user rows
  (one app has 22,078), every edit made the screens recount them many times on the main thread, so the screen hardly responded.
- Now each total is worked out once for each version of the app (an edit makes a new version) and reused. Day-based counts are worked
  out once per day per version. The numbers shown are the same.
- Changed: data/Models.kt only (shared by Neribo Group, NCO and Storage Room).
- Not measured on a phone. If a screen is still slow after an edit, the next suspects are the sync work in the background and the
  Dell desktop drawing; tell which screen it is.

# Phase 1 follow-up: Dell boot start screen for NCO + crash reporter (NOT yet compiled or tested on a phone)

Backend: NOT touched. No SQL.

- NCO: while the company file loads, the screen now looks like the Dell starting (black, Dell logo, spinner, "Starting Windows...")
  instead of "Loading your company...". Neribo Group and Storage Room keep the plain loading screen.
- Crash reporter (all three apps): if the app ever stops, the error is saved in a small file inside the app. The next time the app
  opens, a box shows the error with Copy and Close buttons, so it can be sent for fixing. Nothing is sent anywhere by itself.
- Changed: MainActivity.kt. New: data/CrashLog.kt.
- This does NOT fix the crash that happened when a phone call arrived; it is there to find out why. Not compiled here.

# Speed fix, phase 1: no more freezing (NOT yet compiled or tested on a phone)

Backend: NOT touched. No SQL in this update. The data format is the same (ledger.json), so old backups still import.

- Saving: every save of ledger.json now runs on ONE ordered background thread (new data/LedgerWriter.kt). The main thread
  only hands over the ledger. Close saves are merged (only the newest ledger is written). The file is forced onto the disk
  (fsync) before the rename, so a crash in the middle leaves the old complete file.
- Claude rolls and cloud apply: the roll is still saved BEFORE its job is marked applied. The job thread waits until the
  disk really holds the roll (flush), and the main thread no longer writes or builds JSON.
- Start-up: ledger.json is read in the background. A "Loading your company..." screen shows until it is read. Nothing is
  saved or synced before that, so an empty company can never replace the real one.
- Opening a page: the three clocks (Cases, Software, Hosting) stay up to date in memory at once, but are saved (and so synced)
  only when they moved 10 minutes or into a new day. Turning the phone clock back still changes nothing.
- Claude jobs: checked every 20 seconds only while a job is waiting, or for 2 minutes after a roll or when the app opens.
  Otherwise every 3 minutes (less mobile data).
- Export backup and Import backup: the file reading, JSON work and writing now run in the background.
- Changed: AppViewModel.kt, MainActivity.kt, data/LedgerStorage.kt. New: data/LedgerWriter.kt.
- Not in phase 1: per-record sync, local database, server changes, AI gateway, dice and totals recalculation while drawing,
  Dell screen drawing. These are phases 2 to 4.
- Not compiled here (no Android SDK). The GitHub build is the first compile. Not run on a phone.

# Solar Room (new 4th app)

- New flavor "solar" (com.westly.neribogroup.solar), code, pictures and alarm sounds in app/src/solar/. No sign-in, no internet.
- NEPA light: random each day, 2 to 15 hours, 1 to 4 blocks. Sunny, cloudy and rainy days. Batteries, panels, generator (25 L, 2.5 L an hour).
- Three 3-second alarms (NEPA back, NEPA gone, battery low or no power), exact alarms while the app is closed.
- Storage Room: a power cut shuts the server down on the UPS (5 minutes); power back in time cancels it. PWR needs power.
- The two apps talk through read-only providers protected by a signature permission.
- Assumed office load: 12 kW by day on weekdays (6 kW at weekends), 4.5 kW at other times. Generator covers up to 8 kW. Change in SolarSim.kt.
- Changed: app/build.gradle.kts, RoomPower.kt, StorageRoomScreen.kt. New: PowerCutRules.kt, SolarLink.kt, link/, app/src/room/AndroidManifest.xml.
- Needs by hand: the "Upload Solar Room APK" step in .github/workflows/build.yml.
- Power rules were tested on a computer. The Android app itself is not compiled yet: the GitHub build is the first compile.

# NeriboGroup update: Staff copy buttons, Adverts, Claude-only Software roll

Backend: NOT applied. backend/001_rulebook_v5_software_roll.sql waits for the owner's approval.

## Part A: Staff detail
Copy buttons for Email, Phone, Bank, Account number, plus "Copy bank details". (StaffDetailScreen.kt)

## Part B: Adverts (Google Play apps)
New: data/Advert.kt, feature/appdetail/AdvertUi.kt. Changed: Models.kt, LedgerStorage.kt, PlayStore.kt,
DiceEngine.kt, AppUsersScreen.kt, AppDashboardScreen.kt, DiceUi.kt, SelfCheck.kt, AppViewModel.kt, MainActivity.kt.
Row ceiling: MAX_STORED_USER_ROWS_PER_APP = 20,000 (worst-case row 258 bytes -> 5.16 MB + 1.5 MB reserve).
No schema version bump: old files simply have no adverts.

## Part C: Software roll only by Claude (one SOFTWARE_ROLL job a day)
Changed: SoftwareAi.kt (extended, it already existed), SoftwareGenerator.kt, Software.kt, SoftwareJson.kt,
SoftwareEngine.kt (pruneOffers internal), AiJobs.kt, SoftwareAiJobs.kt, SyncStore.kt, SoftwareDiceUi.kt,
SoftwareClientsScreen.kt, AppViewModel.kt, MainActivity.kt.

## Cross-file notes (code differed from the brief)
- The code already had Phase 6 (two dice jobs + WRITE_PROPOSAL jobs, built-in fallback after ~48 h, rulebook v4).
  Part C replaces it: the old publishing and fallback are no longer reachable (old private functions remain, unused).
  Old submitted jobs of the older kinds are rejected; pending ones are left to expire.
- data/SoftwareAi.kt already existed (slots/presets), so SoftwareAi was appended to it, not created.
- Claims go through agent_claim_next_app (priority, sort_order, created_at; no day filter), not agent_claim_next_job.
  SOFTWARE_ROLL priority 50 is always first. No SQL or Edge Function change is needed except rulebook v5.
- Not compiled here (no Kotlin compiler in this environment): the GitHub Actions build is the first compile.

## Storage room: off-site rotating drives (local to this phone)
- New feature: two 25 TB off-site drives, A (blue) and B (orange). Plug one into the backup server, it copies (time follows the live data size and runs in real time: 27 h really takes 27 h, even while the app is closed), then take it home. A table of the last backup of each day is on the Copies page.
- Frontend only. State is a private file (storage_room_drives.txt, not backed up). Console lines stay in memory. Nothing is written to the ledger, the cloud sync or Supabase.
- New: feature/storageroom/RoomDrive.kt, res/drawable-nodpi/room_dock.png, room_drive_a.png, room_drive_b.png.
- Changed: RoomController.kt (drive lines on Copies, Enter), StorageRoomScreen.kt (drive and cable on the room photo, tap dialog, Copies rows and history).
- Copies page labels now say "Main server" and "Backup server".

## Off-site copy removed (drives A and B replace it)
- The "Off-site copy" row is gone from the Storage room Copies page and from the Company Storage screen, with the "Back up off-site now" button. Copies now show Live, Standby, Drive A and Drive B only.
- Copies total = live + standby (the old off-site figure is no longer counted). Warning texts no longer mention off-site; the shares hint now says "with the standby copy" (x2, not x3).
- Drive copy time is real: COPY_SCALE = 1 in RoomDrive.kt (it was 60). The 8-second minimum for tiny copies stays.
- Changed: StorageRoomScreen.kt, RoomController.kt (drive rows are now 2 and 3), RoomDrive.kt (console line now /mnt/drive-A ready), StorageScreens.kt, AppViewModel.kt (backUpOffsiteNow removed), MainActivity.kt, StorageRules.kt, StorageRoomRules.kt.
- Kept on purpose: offsiteKb and offsiteMillis in Channels.kt and LedgerStorage.kt, so old backups still import. They are never shown or counted.
- Not compiled here: the GitHub Actions build is the first compile.

## Storage room: new photos and the storage upgrade (16 main drives, 11 backup drives)
- The room photos are new (1536 x 1024): the rack now holds the main server, its drive box, the backup server, its drive box and the AI server, with four UPS units. The four power states (on, s1, s2, off) were replaced: res/drawable-nodpi/room_desk.jpg, room_pwr_s1.jpg, room_pwr_s2.jpg, room_pwr_off.jpg.
- Changed: StorageRoomScreen.kt only. The picture space is 1536 x 1024 (DESK_W, DESK_H). Moved to the new photo: the sync lines, the drive table and its USB cable to the backup server, the drive lights (now also on the two drive boxes), the tap areas (the drive boxes open Copies like the servers) and the tap area of the drive on the table.
- Company Storage cards: Main Storage says "IronWolf Pro 24 TB x 16" with 261 TB of room (two groups of 8, 12 drives hold files); Backup Storage says "x 11" with 196 TB (one group of 11, 9 hold files). SsdCard now takes the drive count.
- Not changed: the company storage total lives in the ledger (assets.storageTotalMb), not in the code.
- Not compiled here (no Kotlin compiler in this environment): the GitHub Actions build is the first compile.

## Storage room: off-site cloud, MTN FibreX router, backup of 14 drives
- New room photos (on, s1, s2, off): the MTN FibreX router is now on the table beside the Wi-Fi router and the Starlink dish, with its green fibre cable and the blue cable to the rack. res/drawable-nodpi/room_desk.jpg, room_pwr_s1.jpg, room_pwr_s2.jpg, room_pwr_off.jpg.
- The off-site copy is now the cloud (Backblaze B2, 100 TB plan), not drives. The drive table, the dock, drive A and B, the USB cable, the "on desk" badge and the drive tap area are gone from the room picture. The Drive A and Drive B rows and the drive history are gone from the Copies page, and the "Drive backup due" pill and the drive warning are gone too.
- New RoomCloud.kt: the cloud copy starts from 0 KB the first time it is shown and fills at the speed of the fibre line (106 MB/s) until it has caught up with the live data. After that each new file goes up by itself. The waiting amount and the time left are always worked out from the real live data of the company (more data shows more, less data shows less). The numbers are kept on this phone only, never in the ledger.
- Copies page: one "Off-site cloud · Backblaze B2" row (uploaded of the 100 TB plan, free, status line). Its row is number 3 (Enter says it uploads by itself); the Run backup now row moved to number 4.
- Company Storage page: Backup Storage now says IronWolf Pro 24 TB x 14 with 261 TB of room (12 of the 14 drives hold files). A new Off-site Cloud card shows the uploaded amount against the plan. The chips say Fibre online / Fibre weak instead of Router online / Starlink weak, and the nightly backup wording says fibre instead of Starlink.
- Room picture: the wire lines start at the MTN FibreX router; the drive lights, tap areas (the rack, the servers, the drive boxes) and a new tap area on the MTN router (opens Copies) are measured on the new photo.
- StorageRoomScreen.kt, RoomController.kt, RoomBackup.kt changed. The old drive code (RoomDrive.kt and the controller drive functions) is still in the project but no longer reachable from the screen.
- Not compiled here (no Kotlin compiler in this environment): the GitHub Actions build is the first compile.
