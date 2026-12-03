# Cozy Doubling — E2E Test Automation Work Items & Tickets

This backlog defines the ticket-style work items for full-stack **Android + FastAPI Backend End-to-End (E2E) Test Automation** across **1 and 2 real Android devices/emulators**. Each ticket maps directly to the product backlog stories in [01_product_backlog.md](01_product_backlog.md) and [epics.md](epics.md), enumerates both **happy paths** and **critical edge cases**, and enforces **Clean Architecture** compliance.

---

## [E2E-01] Multi-Device E2E Harness, Coordinator, Isolated Backend & Clean Architecture Compliance
**Priority:** Critical  
**Type:** Infrastructure / Enabler  
**Linked Specs:** All Epics  
**Automated In:** `scripts/run_e2e.py`, `android/app/src/androidTest/java/com/grepho/cozydoubling/e2e/E2eTestHarness.kt`, `android/app/src/test/java/com/grepho/cozydoubling/ArchitectureBoundaryTest.kt`

### Description
As an engineer, I need a reproducible, one-command E2E test harness that boots an isolated live FastAPI backend plus 2 real Android emulators (with Wi-Fi disabled on the 2nd emulator to avoid the `AndroidWifi` collision) and synchronizes real 2-device instrumentation tests without violating clean architecture boundaries.

### Scope & Rules
- Starts Uvicorn (`app.main:app`) backed by a fresh ephemeral SQLite DB (`DATABASE_URL`) seeded via standard startup catalog seeding (`sync_catalog`).
- Runs a test-only `ThreadingHTTPServer` coordinator (`E2eCoordinator`) offering `/kv`, `/barrier`, and `/abort` endpoints over `adb reverse`.
- Boots/attaches 2 dedicated emulators (`Medium_Phone_API_37.0` and `Medium_Phone_API_37.0_2`), disables Wi-Fi and enables cellular data on the 2nd emulator, disables animations, and grants `POST_NOTIFICATIONS`.
- Builds debug + androidTest APKs once with `-PapiBaseUrl=http://127.0.0.1:<port>` and `-PrevenueCatPublicKey=` (empty: the build uses simulated Supporter purchases even when `local.properties` holds the real key, which would open the Google Play sheet over the app) and `-PgoogleWebClientId=` (empty: Google Sign-In uses the debug mock token instead of the real Google sheet), and installs across both devices.
- Pins the isolated backend's RevenueCat settings: `REVENUECAT_SECRET_KEY` empty (so `/api/subscriptions/sync` trusts the debug client instead of asking the real RevenueCat about test users, even when `backend/.env` holds the key) and `REVENUECAT_WEBHOOK_AUTH` at the development default that `BackendTestHelper` sends.
- Waits until `dumpsys connectivity` shows a connected network with `INTERNET`; it reads both `CONNECTED/CONNECTED` (older images) and `CONNECTED extra` (API 37). Unit tests: `scripts/tests/test_run_e2e.py`.
- Uses **no simulated peer clients** for multi-user tests: all multi-user tests run real Android apps on both emulators concurrently.
- Production code outside `data/` and `core/di/` must never import `data.*`, `okhttp3.*`, or `@SerialName`.

### Acceptance Criteria
- [x] Running `python scripts/run_e2e.py` executes 1-device and real 2-device suites and cleans up all temporary resources.
- [x] `ArchitectureBoundaryTest` passes with zero violations after any semantic `testTag` / UI updates.
- [x] Every E2E test resets `ServiceLocator` and `LocalTaskDataSource` cleanly before running, and starts signed out: `resetAppState()` clears the saved login token, so a test never opens Home as the previous test's user.

---

## [E2E-02] Authentication & Account Lifecycle E2E
**Priority:** Critical  
**Type:** Feature E2E (Single Device)  
**Linked Specs:** `[AUTH-01]`, `[AUTH-02]`, `[AUTH-03]`, `[AUTH-06]`, `[AUTH-07]`  
**Automated In:** `e2e/single/AuthAndSettingsE2eTest.kt`  
**Status:** Passes on an emulator (`Medium_Phone_API_37.0`, 2026-12-03). It had failed three steps: Google Sign-In opened the real Google sheet when `local.properties` holds `GOOGLE_WEB_CLIENT_ID` (the harness now builds with it empty); the leaf-shortcut step waited for `"Cozy Supporter"` without scrolling to the end of the Themes list; and the Settings checks expected the old version `"1.1.0 (9)"` (now read from `BuildConfig`) and a tappable Save for a blank name (Save is now disabled while the name is blank).

### Happy Path Scenarios
1. **New Email Auto-Registration & Login:** Open Reviewer Access dialog → enter new email & password → submit → lands on Home screen with `"Start Focus"` visible.
2. **Returning User Login (Case & Whitespace Normalization):** Sign out → re-open Reviewer Access dialog → enter same email with uppercase letters and leading/trailing whitespace → successfully authenticates into the same account.
3. **Google Sign-In:** Tap `"Sign in with Google"` on Login screen → authenticates via `/api/auth/google` → lands on Home screen.
4. **Sign Out & Local Task Wiping:** Add an unfinished task in Focus Room → leave room → open Settings → tap `"Sign Out"` → returns to Login screen; signing back in shows `"0/0 Done"` in Focus Room.
5. **Permanent Account Deletion:** Confirm `"Delete Account"` → returns to Login screen; re-registering the same email with a brand-new password succeeds.

### Edge Cases
1. **Blank / Whitespace Credentials Validation:** `"Login"` button remains disabled when email or password is blank or whitespace-only.
2. **Cancel Reviewer Dialog:** Tapping `"Cancel"` dismisses dialog cleanly with no error dialog.
3. **Wrong Password Rejection:** Incorrect password displays `"Incorrect password for this account."` and keeps user on Login screen.
4. **Cancel Account Deletion:** Tapping `"Cancel"` keeps user authenticated on Settings screen.

---

## [E2E-03] Live Focus Room — Task Management & Local Persistence E2E
**Priority:** Critical  
**Type:** Feature E2E (Single Device)  
**Linked Specs:** `[ROOM-01]`, `[ROOM-02]`, `[ROOM-03]`  
**Automated In:** `e2e/single/FocusRoomAndSummaryE2eTest.kt`

### Happy Path Scenarios
1. **Enter Focus Room:** Tap `"Start Focus"` → `"Cozy Room"`, `"1 focusing now"`.
2. **Add Tasks & Auto-Active Selection:** First added task becomes active; progress updates (`"0/1 Done"`, `"0/2 Done"`).
3. **Switch Active Task:** Tap another task row → self card updates active task text.
4. **Toggle Task Completion & Delete Unfinished Task:** Check checkbox → `"1/2 Done"`; delete unfinished task → active falls back cleanly.
5. **Unfinished Task Persistence Across Re-entry:** Leave room with unfinished task → re-enter → unfinished task restored, completed tasks cleared.
6. **Hardware Back Press (`BackHandler`):** Pressing system Back exits Focus Room cleanly via `finishWork()` and opens Summary.

### Edge Cases
1. **Blank / Whitespace Task Guard:** Submitting `"   "` does not create a task.
2. **Completed Task Delete Lock & Uncheck Unlock:** Completed task hides its delete button; unchecking it restores the delete button so it can be deleted.
3. **Delete All Tasks Fallback:** Deleting the last remaining task restores `"No active task • 0/0 done"` and `"0/0 Done"`.

---

## [E2E-04] Live Focus Room — Real 2-Device Presence & Sync E2E
**Priority:** Critical  
**Type:** Feature E2E (Real 2 Devices)  
**Linked Specs:** `[ROOM-01]`, `[ROOM-04]`  
**Automated In:** `e2e/twodevice/TwoDeviceFocusRoomE2eTest.kt`

### Happy Path Scenarios
1. **Real 2-Phone Mutual Presence:** Device A and Device B log into separate real Android apps and enter Focus Room → BOTH show `"2 focusing now"` and render each other's card.
2. **Bidirectional Live Task Sync:** Device B adds/completes/switches tasks via real Compose UI → Device A updates live; Device A adds/completes a task → Device B updates live.
3. **Leave & Re-Entry:** Device B exits to Summary → Device A drops to `"1 focusing now"`; Device B immediately re-enters → Device A updates back to `"2 focusing now"`.
4. **Display Name Change Reflected on Re-Entry:** Device B updates display name in Settings UI (`"BobRenamed"`, `"BobRenamedAgain"`) and enters Focus Room → Device A sees the updated name.

### Edge Cases
1. **Rapid Re-entry Deduplication:** Device B's card count on Device A remains `1` (`room_participant_card_<bobId>`) with zero duplicate ghost cards.
2. **Same Account on Two Devices Simultaneously:** Device A and Device B log into the exact same account and enter Focus Room together → both filter out own `userId` (`"1 focusing now"`), zero duplicate self cards, and session leaves accumulate cleanly across both devices.

---

## [E2E-05] Session Completion, Leaf Economy & Journey Stats E2E
**Priority:** High  
**Type:** Feature E2E (Single Device)  
**Linked Specs:** `[ECON-01]`, `[ECON-02]`, `[ECON-03]`, `[JOURN-01]`  
**Automated In:** `e2e/single/FocusRoomAndSummaryE2eTest.kt`, `e2e/single/ShopInventoryJourneyE2eTest.kt`

### Happy Path Scenarios
1. **Task-Based Reward Calculation:** 2 completed tasks → Summary displays `"6"` leaves and `"2 tasks"`.
2. **Cumulative Balance & Journey Reflection:** Multiple sessions accumulate leaves (`3 + 6 = 9`) visible on both Home top bar and Oasis `"Journey"` tab (`"Total Leaves"`, `"Time in Deep Focus"`).
3. **Home Leaf Capsule Shortcut:** Tapping the Home top bar leaf capsule navigates straight to Oasis → `"Themes"`.

### Edge Cases
1. **Minimum 1-Leaf Floor (0 Tasks, 0 Minutes):** Leaving immediately awards `1` leaf (`"0 tasks"`).

---

## [E2E-06] Friends & Social Activity E2E (Real 2 Devices)
**Priority:** High  
**Type:** Feature E2E (Real 2 Devices & Single Edge Cases)  
**Linked Specs:** `[SOC-01]`, `[SOC-02]`, `[SOC-03]`, `[SOC-04]`  
**Automated In:** `e2e/twodevice/TwoDeviceFriendsAndSafetyE2eTest.kt`, `e2e/single/FriendsSingleDeviceEdgeCasesE2eTest.kt`

### Happy Path Scenarios
1. **Display Own 8-Char Connect Code:** `"YOUR CONNECT CODE"` renders 8-character uppercase tag.
2. **Send Friend Request (Lowercase & `#` Normalization):** Device A sends `#<bobTag.lowercase()>` → `"Friend request sent!"`.
3. **Reject & Accept Flows on Real 2nd Phone:** Device B sees `"Pending Requests (1)"`, rejects → `"Your Neighbourhood (0)"`; Device A re-sends → Device B accepts → both see `"Your Neighbourhood (1)"` and `"Just joined! No sessions yet."`.
4. **Friend Completed Session Story:** Device B completes a real Focus Room session on Device B with `"Study algorithms"` → Device A refreshes Friends and sees `"Study algorithms"` on Device B's card.
5. **Mutual Request Auto-Acceptance:** Device A sends request to Device B; Device B sends request back to Device A without clicking Accept → both see `"Your Neighbourhood (1)"`.

### Edge Cases
1. **Self-Add, Non-Existent Tag, Duplicate Outgoing & `"Already friends!"` Rejections:** Verified end-to-end against live backend responses.
2. **Blank Code Ignored & Cancel Resets Input:** Submitting whitespace does not emit a snackbar; canceling clears the draft text.
3. **Cascade Account Deletion Removes Friend:** When Device B deletes its account in Settings UI, Device A refreshes Friends and sees `"Your Neighbourhood (0)"`.

---

## [E2E-07] Themes Tab & Supporter Subscriptions E2E
**Priority:** High  
**Type:** Feature E2E (Single Device)  
**Linked Specs:** `[SHOP-01]`, `[SHOP-02]`, `[SHOP-03]`, `[SHOP-04]`  
**Automated In:** `e2e/single/ShopInventoryJourneyE2eTest.kt`  
**Status:** Passes on an emulator (`Medium_Phone_API_37.0`, 2026-12-03, 4 runs in a row, the last within the full single-device tier; also covers E2E-08 and the E2E-11 theme items). It had failed both tests: the second test started signed in as the first test's user (saved token), so the Login screen never came; the build used the real RevenueCat key, so a pass opened Google Play over the app; the debug build's simulated store offered `pass_monthly`/`pass_yearly`/`pass_lifetime` while the catalog's `iap_id`s are the live IDs (`cozy_supporter:monthly`, `cozy_supporter:yearly`, `cozy_supporter_lifetime`), so the Supporter card was hidden; and the backend used the real RevenueCat secret from `backend/.env`, so `/api/subscriptions/sync` answered 503. See `[E2E-01]` for the harness rules that now prevent each.

### Happy Path Scenarios
1. **Browse Seeded Catalog:** `"Cozy Supporter"` (`"Monthly"`, `"Yearly"`, `"Lifetime"`), `"Peach Blossom"`, `"Midnight Velvet"`.
2. **Purchase Basic Theme with Leaves:** Purchase `"Peach Blossom"` for `100` leaves → balance deducted, and it is applied at once (`"In use"`).
3. **Purchase Monthly & Yearly Supporter Passes:** Syncs with `/api/subscriptions/sync`, unlocks `"Midnight Velvet"`, enables `"Manage Subscription"`.
4. **Restore Purchases in Settings:** Calls `/api/subscriptions/sync` and maintains supporter perks.

### Edge Cases
1. **Not Enough Leaves & Cancel Dialog:** with 0 leaves the price is not tappable and reads `"100 more Leaves needed"`; once affordable, Cancel in `"Unlock and use?"` aborts without buying.
2. **`"Get Pass"` Shortcut:** Tapping `"Get Pass"` on a premium theme scrolls the Themes tab to the `"Cozy Supporter"` card.
3. **Supporter Pass Expiration Webhook Auto-Revert:** `POST /api/subscriptions/webhook` (`EXPIRATION`) turns `"Midnight Velvet"` back to `"Get Pass"`, auto-reverts equipped theme to `"System Default"`, preserves leaf-purchased `"Peach Blossom"`, and hides `"Manage Subscription"`.

---

## [E2E-08] Theme Customization E2E (Themes Tab)
**Priority:** High  
**Type:** Feature E2E (Single Device)  
**Linked Specs:** `[THEME-01]`, `[THEME-02]`, `[THEME-03]`, `[THEME-04]`  
**Automated In:** `e2e/single/ShopInventoryJourneyE2eTest.kt`

### Happy Path & Edge Case Scenarios
1. **Default State:** one Themes tab, no Inventory tab; `"System Default"` is `"In use"`.
2. **Use Purchased & Premium Themes + Revert:** buy-and-use `"Peach Blossom"` → `"Use"` on `"System Default"` → `"Use"` on `"Midnight Velvet"` after the pass.
3. **Persistence Across Navigation, Sign-Out & Sign-In:** `"Peach Blossom"` stays `"In use"` after switching tabs, signing out cleanly, and signing back in.

---

## [E2E-09] User Safety, Moderation & Real-Time Block Filtering E2E (Real 2 Devices)
**Priority:** High  
**Type:** Feature E2E (Real 2 Devices)  
**Linked Specs:** `[AUTH-05]`, `[SAFE-01]`, `[SAFE-02]`, `[SAFE-03]`  
**Automated In:** `e2e/single/AuthAndSettingsE2eTest.kt`, `e2e/twodevice/TwoDeviceFriendsAndSafetyE2eTest.kt`

### Happy Path & Edge Case Scenarios
1. **Display Name Update, Blank Rejection & Cancel Discard:** Verified in Settings + Home + Journey.
2. **Report User & Cancel Report Dialog:** Verified from Friends options menu (`"Report submitted. Thank you."`).
3. **Bidirectional Real-Time Block from Friends & Focus Room:** When Device A blocks Device B in Friends UI, **both Device A and Device B** update immediately to `"Your Neighbourhood (0)"` via `/ws/safety`, neither sees the other in Focus Room, and Device B's new friend requests to Device A remain suppressed. When Device A blocks Device B inside a live Focus Room, **both Device A and Device B** immediately drop to `"1 focusing now"`.

---

## [E2E-10] Offline Connectivity Recovery & Cross-Cutting Edge Cases E2E
**Priority:** High  
**Type:** Resilience & Edge Cases  
**Linked Specs:** Network / Connectivity Observer, `[AUTH-04]`  
**Automated In:** `e2e/single/FriendsSingleDeviceEdgeCasesE2eTest.kt`

### Happy Path & Edge Case Scenarios
1. **Device Offline & Automatic Recovery (`ConnectionErrorDialog`):** While authenticated on Home, disable Wi-Fi and mobile data via ADB shell (`svc wifi disable`, `svc data disable`) → `"No Internet"` blocking dialog with `"Retry Connection"` appears automatically → re-enable data and Wi-Fi → `"No Internet"` dialog disappears automatically and `"Start Focus"` returns to interactive state.

---

## [E2E-11] Extended Single- and Two-Device Edge Cases
**Priority:** Medium  
**Type:** Edge Cases (already automated; this ticket records what the test classes refer to as E2E-11)  
**Linked Specs:** `[AUTH-02]`, `[AUTH-05]`, `[AUTH-07]`, `[SOC-05]`, `[THEME-02]`, `[SHOP-03]`  
**Automated In:** `e2e/single/AuthAndSettingsE2eTest.kt`, `e2e/single/FriendsSingleDeviceEdgeCasesE2eTest.kt`, `e2e/single/ShopInventoryJourneyE2eTest.kt`, `e2e/twodevice/TwoDeviceFriendsAndSafetyE2eTest.kt`  
**Status (2026-12-03):** passes on an emulator. `FriendsSingleDeviceEdgeCasesE2eTest` had failed three steps: it looked for the content description `"Add Friend"` (the button reads `"Add a Friend"`; tests now find it by the `friends_add_button` tag); it tapped "Send Request" with a blank code (the button is now disabled while the code is blank); and "No Internet" never showed with Wi-Fi and data off, a real app bug: `ConnectivityObserver` asked `activeNetwork` while it still named the network just lost, so it reported online. It now treats that network as offline.

### Happy Path & Edge Case Scenarios
1. **Login & Settings UI Edge Cases:** cancel the email dialog, whitespace-only input keeps submit disabled, unknown email does not create an account, duplicate registration and wrong password show generic errors.
2. **Offline `ConnectionErrorDialog` & Automatic Network Recovery.**
3. **Theme Persistence & Expiration Webhook Auto-Revert.**
4. **Account Deletion Cascade Friend Removal** (real 2 devices).

---

## [E2E-12] Shared Focus Hour & Notification Settings E2E
**Priority:** High  
**Type:** Feature E2E (Single Device)  
**Linked Specs:** `[CAFE-08]`, `[CAFE-01]`, `[CAFE-02]`, `[CAFE-06]`, `[CAFE-07]`, `[NOTIF-01]`, `[SOC-07]`  
**Automated In:** `e2e/single/CafeHoursE2eTest.kt`  
**Status:** Updated for `[CAFE-08]` (compact card and details sheet); passes on an emulator (2026-12-03, 4 runs in a row).

### Setup
`scripts/run_e2e.py` starts the isolated backend with `CAFE_HOURS_UTC` about 3 hours ahead, so Home is always in the calm Later state (`"Shared focus hour · … at …"`) and no café push fires during the run. The harness grants `POST_NOTIFICATIONS`, and the runner turns autofill off on the emulator (`autofill_service null`): otherwise "Save password to Google Password Manager" opens over the app after registering and takes window focus, and Espresso's back press fails at random. The card is one clickable surface, so the test finds its chips and lines in the unmerged semantics tree; a chip's tag is on its surface and its words are the text inside it.

### Happy Path & Edge Case Scenarios
1. **Compact Home Card:** after registering, Home shows `cafe_home_card` with `"Shared focus hour · …"`, the `"3× Leaves"` chip (`cafe_leaves_chip`), `"☕ 0/10"` (`cafe_stamp_chip`), **I'll be there** (`cafe_seat_button`) and, for a new person, `"Fill the card to unlock a special theme ›"`.
2. **Details Sheet:** tapping the card opens `cafe_details_sheet` with the description (`"…Anyone can drop in."`), the two cities (`cafe_cities`), the stamp row with `"0/10"` (`cafe_stamp_row`), and the reward `"Fill the card to unlock a special theme"` with its colour tile (`cafe_card_reward_tile`).
3. **I'll Be There & Give It Up:** **I'll be there** in the sheet (`cafe_sheet_seat_button`) → `"✓ You'll be there"`, and the sheet's line (`cafe_seat_line`) counts me in (`"You and N others…"`, or `"3× Leaves between …"` when I am the only one). Closing the sheet, the card's button reads `"✓ You'll be there"` too (one seat); tapping it gives the place up → **I'll be there**.
4. **No Nagging When Allowed:** with notifications allowed, neither the card's nudge (`cafe_card_nudge`), the sheet's nudge (`cafe_notification_nudge`) nor the Settings `"Notifications are off"` banner shows.
5. **Settings > Notifications Round Trip:** Friend activity off, then Shared focus hour reminders off, then both on; after each step the server's `GET /api/profile/notification-preferences` matches. The Phone notification settings row is shown.

### Not Covered Here (manual)
- The Settings banner and Home nudge with notifications blocked (revoking the permission restarts the app process); covered by `NotificationSettingsTest` / `CafeHoursTest` policy tests and the manual checks in `[CAFE-04]` and `[NOTIF-01]`.
- Push delivery itself (needs FCM); covered by backend tests with a recording sender.
