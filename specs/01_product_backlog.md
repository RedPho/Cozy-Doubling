# Cozy Doubling — Product Backlog & Specification

> **Source of Truth:** Clean, product-level backlog describing implemented system behavior, client/backend readiness, and prioritized upcoming Product Backlog Items (PBIs).  
> **Status Legend:** `Implemented` | `Backend Ready — Client UI Needed` | `Planned`

---

# Epic: Authentication & Account Lifecycle

**Goal:** Enable users to seamlessly register, authenticate across devices, maintain persistent sessions, customize profile identity, and control their account lifecycle up to complete deletion.  
**Scope:**
- Google One-Tap/Native Authentication
- Email & Password Login and Self-Serve Registration
- Password Reset (planned)
- Migration of 1.x (Supabase) accounts (planned, release-blocking)
- Automatic Profile and Player Tag Provisioning
- Session Persistence and Graceful Session Recovery
- Display Name Customization
- Clean Sign-Out and Local Data Sanitization
- Permanent Account Deletion

---

## [AUTH-01] Sign In with Google
**Priority:** High

### Description
As a Cozy Doubling user, I want to authenticate using my Google account so that I can instantly access the app without remembering a separate password.

### Business Rules & Constraints
- Authenticating via Google is supported for both returning users and first-time users.
- Each Google account maps to exactly one user account.
- If the Google account has never signed in before, the system must automatically provision a new user profile (see [AUTH-03]).
- If the account already exists, the user's existing profile, balance, inventory, and stats are restored.
- An unverified or expired Google identity credential must be rejected.
- **Credential verification (server-side):** The app obtains a Google ID token via Android Credential Manager ("Sign in with Google") and the backend verifies its signature, issuer, expiry, and that its audience is the app's OAuth *web* client ID before trusting any claim.
- **Account matching:** Accounts are matched on the stable Google account ID (`sub`), never on the email claim alone.
- **Linking to an existing email account:** If no account has that Google ID but an email/password account uses the same email, the Google identity is linked to it only when Google reports the email as verified. Otherwise sign-in is refused with `"An account with this email already exists. Please sign in with your email and password."`
- Developer mock tokens (`mock:google:…`) are accepted only by non-production backends and only sent by debug builds without a configured web client ID.

### Acceptance Criteria
- [ ] Given a user with an existing account linked to Google, when they authenticate with Google, then their active session is restored and they are routed to the Home screen.
- [ ] Given a first-time user, when they authenticate with Google, then an account and profile are created immediately and they are routed to the Home screen.
- [ ] Given invalid, expired, or cancelled Google credentials, when sign-in is attempted, then authentication is rejected, an error message is displayed, and the user remains on the Login screen.
- [ ] Given two simultaneous sign-in requests for the same new Google account, then exactly one user account is created and both requests resolve to that account.
- [ ] Given a forged or mock Google token sent to the production backend, then sign-in is rejected with `401`.
- [ ] Given a Google ID token issued for another app's client ID, then sign-in is rejected.
- [ ] Given the user dismisses the Google account picker, then no error dialog is shown and the user stays on the Login screen.

### Open Questions
- None.

---

## [AUTH-02] Sign In with Email & Password
**Priority:** High

### Description
As a user who prefers not to use Google (or whose device has no Google services), I want to sign in with an email address and password so that I can access my account.

### Business Rules & Constraints
- Email sign-in is a first-class, clearly visible option on the Login screen ("Continue with email"), not a hidden reviewer path. Google Play reviewers use the same flow with a provided demo account.
- Signing in never creates an account implicitly. An unknown email returns the generic error; account creation happens only through [AUTH-08].
- Email addresses must be handled case-insensitively and trimmed of leading/trailing whitespace. Passwords are sent exactly as typed (never trimmed).
- Passwords must be securely stored and verified.
- Generic error messaging must be returned on failure to prevent user enumeration (an external party cannot determine whether the email exists or the password was wrong).
- Repeated consecutive failed attempts must trigger temporary rate limiting to protect against brute-force attacks.

### Acceptance Criteria
- [ ] Given a registered user, when they provide their exact registered email and password, then authentication succeeds and they are navigated to the Home screen.
- [ ] Given an email entered in uppercase or with surrounding whitespace (e.g., `" USER@DOMAIN.COM "`), when submitted with the correct password, then authentication succeeds.
- [ ] Given an incorrect password for a registered email, when login is attempted, then authentication fails with `"Invalid email or password"`.
- [ ] Given an unregistered email address, when login is attempted, then authentication fails with the identical `"Invalid email or password"` message.
- [ ] Given an empty email, empty password, or malformed email format, when submitted, then client validation fails with a clear message and no login attempt is dispatched.
- [ ] Given repeated consecutive failed login attempts (5 within 15 minutes for the same email and IP), then further attempts are rate-limited for 15 minutes (`429`) and the user is shown `"Too many failed sign-in attempts. Please try again in N minute(s)."`
- [ ] Given an email that has never registered, when the user signs in, then no account is created.

### Open Questions
- None. (Registration: [AUTH-08]. Forgotten passwords: [AUTH-10].)

---

## [AUTH-08] Self-Serve Email Registration
**Priority:** High
**Status:** `Implemented`

### Description
As a new visitor without (or not wanting to use) a Google account, I want to create a Cozy Doubling account with my email and a password so that I can start focusing right away.

### Business Rules & Constraints
- The Login screen offers **Continue with Google** and **Continue with email**. The email dialog has two modes, toggled by `"New here? Create an account"` / `"Already have an account? Sign in"`.
- Registration form: email, optional display name, password, confirm password.
- **Validation (client and server):**
  - Email must be a syntactically valid address (`"Please enter a valid email address."`).
  - Password: minimum 8 characters, maximum 128 (`"Password must be at least 8 characters."`).
  - Password and confirmation must match (client only: `"Passwords do not match."`).
  - Duplicate email → `"Email already registered"`.
- Successful registration provisions the profile and player tag exactly as [AUTH-03] and signs the user in (token persisted per [AUTH-09]).
- Display name defaults to `"Cozy Doubler"` when left blank; capped at 30 characters.
- Email ownership is **not** verified yet; see Open Questions.

### Acceptance Criteria
- [ ] Given a new email and a valid matching password, when the user taps "Create account", then the account and profile are created and the Home screen opens.
- [ ] Given a password shorter than 8 characters or a mismatched confirmation, then the form shows the validation message and no request is sent.
- [ ] Given an email that is already registered, then `"Email already registered"` is shown inside the dialog and the user stays on the Login screen.
- [ ] Given a registered account, when the user later signs in with Google using the same verified email, then both methods open the same account ([AUTH-01]).

### Open Questions
- Should email ownership be verified (confirmation link) before the account can add friends or appear in rooms? Needed before [AUTH-10] can send reset emails safely; requires a transactional email provider.

---

## [AUTH-10] Password Reset ("Forgot password?")
**Priority:** High
**Status:** `Planned`

### Description
As an email/password user who forgot my password, I want to reset it from the Login screen so that I don't lose my account, streak, and leaves.

### Business Rules & Constraints
- "Forgot password?" link in the email sign-in dialog opens an email field.
- Backend `POST /api/auth/password-reset/request` always returns the same success message (no user enumeration) and, for existing email accounts, emails a single-use token valid for 30 minutes (stored hashed).
- `POST /api/auth/password-reset/confirm` with token + new password (same rules as [AUTH-08]) sets the password, invalidates the token and every existing session token for that account.
- Rate-limited per email and per IP.
- Requires a transactional email provider (e.g. Postmark, SES, Resend) and a sender domain with SPF/DKIM.

### Acceptance Criteria
- [ ] Given any email, when a reset is requested, then the UI shows `"If an account exists for this email, we've sent a reset link."`
- [ ] Given a valid reset token, when a new valid password is set, then sign-in works with the new password and fails with the old one.
- [ ] Given an expired or already-used token, then the reset is rejected.

---

## [AUTH-11] Guest Access Mode
**Priority:** Low
**Status:** `Planned`

### Description
As a new visitor, I want to try a focus session as a guest before creating an account.

### Business Rules & Constraints
- Guests get a temporary server identity with no friends, no purchases, and leaves held until they upgrade to a full account (Google or email) which keeps their progress.
- Open Design Question: how guest moderation, blocking, and reporting work for users without persistent identities (ephemeral IDs vs. device-bound identities).

### Acceptance Criteria
- [ ] *(To be finalized upon technical design approval)*

---

## [AUTH-12] Migrate 1.x (Supabase) Accounts to the New Backend
**Priority:** High (was the release blocker for 2.0)
**Status:** `Implemented`

Done for 2.0.0 (production 2026-11-29) with `backend/scripts/import_supabase.py` (how to run it: `backend/README.md`; tests: `backend/tests/test_supabase_import.py`). Left: delete the Supabase project a few weeks after release ([04 §4](04_release_machine_inventory.md)).

### Description
As an existing user of the Play Store version 1.1.0 (Supabase backend), I want to keep my profile, player tag, leaves, focus minutes, friends, themes, and Supporter status after updating to 2.0 so that the update doesn't wipe my progress.

### Business Rules & Constraints
- Export from Supabase: `auth.users` (id, email, Google identity `sub`), `profiles`, focus sessions, friendships, inventory, blocks, reports.
- Import keeps user IDs (RevenueCat `app_user_id` is the Supabase user ID; keeping it preserves subscriptions without RevenueCat aliasing).
- Google users: populate `users.google_sub` from the Supabase Google identity so the first 2.0 Google sign-in resolves to the migrated account ([AUTH-01]).
- Email/password users: Supabase password hashes are bcrypt and can be imported as-is, or users are asked to reset their password ([AUTH-10]).
- Cut-over: freeze writes on Supabase, run the import, then publish 2.0. Keep Supabase read-only until 2.0 adoption is high enough; 1.x clients should be shown a "please update" message (Play in-app update / minimum version check).
- Accounts deleted on Supabase before migration must not be resurrected.

### Acceptance Criteria
- [ ] Given a 1.1.0 user who signed in with Google, when they update to 2.0 and sign in with the same Google account, then their player tag, leaves, minutes, friends, and themes are unchanged.
- [ ] Given a 1.1.0 Supporter, when they update to 2.0, then Supporter status is still active without restoring purchases.

---

## [AUTH-03] Automatic Profile & Player Tag Initialization
**Priority:** High

### Description
As a newly registered user, I want my profile and identity to be automatically set up upon first sign-in so that I can immediately start focusing and connecting with friends.

### Business Rules & Constraints
- Profile creation occurs automatically and atomically upon account creation.
- Initial profile attributes must be:
  - Display Name: Extracted from the sign-in provider (e.g., Google full name); if blank or unavailable, defaults to `"Cozy Doubler"`.
  - Leaf Balance: Initial balance of 0 leaves.
  - Lifetime Focus Minutes: Initial count of 0 minutes.
  - Supporter Status: Free/standard user (`false`).
  - Equipped Theme: System default theme.
- **Player Tag Constraints:**
  - Must be exactly 8 uppercase alphanumeric characters.
  - Allowed characters: `23456789ABCDEFGHJKLMNPQRSTUVWXYZ` (ambiguous characters `0`, `1`, `I`, `O` are excluded to avoid confusion when sharing).
  - Must be globally unique across all players.
  - Player tags are immutable once assigned and cannot be modified by the user.

### Acceptance Criteria
- [ ] Given a new user account creation, when the account is created, then a profile is created with 0 leaves, 0 focus minutes, and free supporter status.
- [ ] Given a new user with Google name "Sam Cozy", when the profile is generated, then `display_name` is set to "Sam Cozy".
- [ ] Given a new user with no name provided, when the profile is generated, then `display_name` falls back to `"Cozy Doubler"`.
- [ ] Given a generated player tag, then it contains exactly 8 characters from the allowed charset and never contains `0`, `1`, `I`, or `O`.
- [ ] Every generated player tag is verified to be globally unique before being assigned to a user.

### Open Questions
- None.

---

## [AUTH-04] Session Persistence & Automatic Re-authentication
**Priority:** High

### Description
As a returning user, I want my session to stay logged in across app restarts so that I can jump into focus rooms without signing in every time.

### Business Rules & Constraints
- An authenticated session remains valid across app kills and device reboots.
- During app startup, the app validates session state and navigates directly to the Home screen if valid, preventing screen flashing.
- Transient connection drops or background session renewals must not prematurely log the user out.
- If a session is definitively revoked or expired on the server, the user must be redirected to the Login screen.

### Acceptance Criteria
- [ ] Given a user with a valid stored session, when the app is launched, then the Home screen loads directly and the Login screen is never shown.
- [ ] Given a user in an active session, when session credentials refresh in the background, then active focus timers and task states continue undisturbed.
- [ ] Given a session that has been revoked or expired on the server, when confirmed, then the app navigates to the Login screen and clears local profile state.
- [ ] Given a brief network drop while using the app, then the session is retained and an offline banner/dialog is presented instead of logging out.

### Open Questions
- None.

---

## [AUTH-05] Update Display Name
**Priority:** Medium

### Description
As a user, I want to edit my display name in Settings so that my friends and co-working participants see my preferred name.

### Business Rules & Constraints
- Only the user's display name may be updated by this action.
- The update must not allow changing player tag, leaf balance, focus minutes, or supporter status.
- Blank or whitespace-only names must be rejected.
- Updating the display name immediately refreshes the active profile state across the app (Settings, Home, Focus Room, Friends).

### Acceptance Criteria
- [ ] Given an authenticated user, when they enter a non-blank name `"Flora"` and submit, then their display name updates in the system.
- [ ] Given an updated display name, when the user navigates through the app, then all screens immediately display `"Flora"`.
- [ ] Given an empty string or whitespace-only input, when submitted, then the update is rejected and the existing name is preserved.
- [ ] Given an update request, the system strictly disallows modifying leaf balance or player tag.

### Open Questions
- Resolved: Display name is capped at 30 characters across Android inputs, backend API validation, and `/ws/room` presence (`[UI-01]`).

---

## [AUTH-06] Sign Out & Device Data Sanitization
**Priority:** High

### Description
As a user, I want to sign out from Settings so that my account is disconnected from the device and another person using the device cannot see my private information.

### Business Rules & Constraints
- Signing out immediately terminates the active session on the device and invalidates it on the server.
- **Privacy Sanitization Rules:**
  1. The device's push notification registration must be immediately cleared on the server to prevent future friend notifications from being delivered to this device.
  2. Locally cached unfinished focus tasks must be deleted from device storage.
  3. Cached in-memory profile state, friends lists, and inventory must be cleared.
- Pressing the device Back button after sign-out must not allow the user to return to authenticated screens.

### Acceptance Criteria
- [ ] Given a logged-in user, when they tap "Sign Out" in Settings, then the server session is terminated, local tasks are wiped, and the user is redirected to the Login screen.
- [ ] Given a user has signed out, when the device Back button is pressed on the Login screen, then the app exits rather than navigating back into the app.
- [ ] Given user A signed out and user B signs in on the same device, then user B sees zero unfinished tasks from user A and receives only their own notifications.
- [ ] Given an offline device, when "Sign Out" is tapped, then local credentials and caches are purged immediately and the Login screen is shown.

### Open Questions
- None.

---

## [AUTH-07] Permanent Account Deletion
**Priority:** High

### Description
As a user, I want to permanently delete my account and data from Settings so that my personal information is completely removed in accordance with Google Play privacy requirements.

### Business Rules & Constraints
- Account deletion is a destructive, irreversible action requiring user confirmation.
- **Ordered Data Teardown** (`DELETE /api/auth/account`):
  1. All records in user inventory are deleted.
  2. All friendships and friend requests involving the user (as sender or receiver) are deleted.
  3. All focus sessions associated with the user are deleted.
  4. All blocks by or against the user are deleted.
  5. Reports against the user are deleted; reports the user filed are kept with the reporter unlinked.
  6. All Long Table (café hour) seats of the user are deleted (`[CAFE-02]`).
  7. All Long Table stamps of the user are deleted (`[CAFE-07]`).
  8. The user profile is deleted (including its notification preferences, `[NOTIF-01]`).
  9. The underlying authentication record is deleted.
- After server-side deletion, the app executes the local sign-out and cleanup sequence ([AUTH-06]).

### Acceptance Criteria
- [ ] Given an authenticated user, when they confirm account deletion in Settings, then all inventory items, friendships, focus sessions, and profile records are deleted.
- [ ] Given successful account deletion, then local session credentials, local task caches, and push tokens are wiped and the user is placed on the Login screen.
- [ ] Given a deleted user account, when attempting to sign in again with the old credentials, then the account is treated as non-existent.
- [ ] Given existing friends of the deleted user, when they view their Friends list, then the deleted user no longer appears.

### Open Questions
- When a user is deleted, should their submitted violation reports be retained anonymously for moderation audit? (The system currently unlinks the reporter identity on delete, preserving the report reason).

---

## [AUTH-09] Persistent Encrypted Token Storage & Cold-Start Auto-Login
**Priority:** High  
**Status:** `Implemented`

### Description
As a returning user, I want my authentication session token to be securely persisted on my device so that closing or force-stopping the app does not log me out on the next launch.

### Business Rules & Constraints
- Store the JWT/session token in Android encrypted local storage (Jetpack Security `EncryptedSharedPreferences` or encrypted DataStore) inside `data/local/` (never exposed outside `data/`).
- On app cold start, `RemoteAuthRepository` reads the stored token, validates it against `GET /api/auth/me`, and transitions directly to `AuthStatus.Authenticated` if valid.
- If `GET /api/auth/me` returns `401 Unauthorized`, clear the stored token and transition cleanly to `AuthStatus.NotAuthenticated` (Login screen).
- If the device is offline on cold start with a stored token, retain the token and display the offline recovery dialog rather than logging the user out ([AUTH-04]).
- **The connection page is for real outages, not blips.**
  - When checking the saved login fails for any reason other than a rejected token (no network yet, timeout, server error), the app retries quietly behind the splash screen after 1, 2 and 4 seconds. Only after that does the connection page appear. Checks never run twice at once.
  - "No Internet" shows only after the phone has been offline for 3 seconds. The app follows the phone's default network and re-reads it on every change, so a late "lost" for an old network (switching Wi-Fi and mobile data, waking up) never leaves it stuck offline. When the default network is lost with nothing to replace it (Wi-Fi and mobile data both off), it is offline, even while Android still names the lost network as active.
  - The page clears by itself: it retries after 3, 10 and then every 30 seconds, at once when the network comes back or the app comes to the front, and goes away as soon as the login check succeeds. "Try again" stays for the impatient.
- Signing out or deleting the account immediately wipes the persisted token ([AUTH-06], [AUTH-07]).

### Acceptance Criteria
- [ ] Given a logged-in user force-closes and relaunches the app while online, then they land directly on Home without seeing the Login screen.
- [ ] Given an expired or revoked stored token on cold start, then the stored token is cleared and the user is routed to Login.
- [x] Given the first login check after opening the app fails twice and then works, the user lands on Home without seeing the connection page (`ConnectionRecoveryTest.aSlowNetworkRightAfterOpeningTheAppIsRetriedQuietly`).
- [x] Given a network blip under 3 seconds, no page shows; given a server problem, the page clears by itself once the server answers, and on coming back to the app (`ConnectionRecoveryTest`).
- [ ] Given a user signs out or deletes their account, then the persisted token is completely removed from device storage.
- [ ] Clean architecture check (`ArchitectureBoundaryTest`) continues to pass with token storage encapsulated inside `data/`.

---
---

# Epic: Live Focus Room & Body Doubling

**Goal:** Provide an engaging, real-time virtual body-doubling room where users can focus on their personal tasks alongside other active participants, broadcast live progress, and stay motivated.  
**Scope:**
- Focus Session Initialization
- Task CRUD (Add, Toggle Status, Delete, Active Task Selection)
- Local Offline Task Persistence & Recovery
- Live Room Presence and Real-Time Task Broadcasting
- Live Participant Presence & Activity Tracking
- Friend Notification Trigger on Entry

---

## [ROOM-01] Enter Focus Room & Start Session
**Priority:** High

### Description
As a user, I want to enter the Focus Room from the Home screen so that a new tracked focus session begins and I can start working.

### Business Rules & Constraints
- Entering the room initiates a focus session with the current start time, unprocessed status, and initial zeroed counters (0 tasks completed, 0 minutes, 0 leaves earned).
- If a session is already active (e.g., returning from an app process restoration), the existing session ID must be restored rather than starting a duplicate.
- Entering the room automatically triggers push notifications to all accepted friends (see [SOC-05]).
- A user can rapidly exit and re-enter a focus session without creating duplicate presences or phantom participants.

### Acceptance Criteria
- [ ] Given the user is on the Home screen, when they tap "Start Focus", then a focus session is created with the current timestamp and they are navigated to the Focus Room.
- [ ] Given the room is opened, then the user joins the live focus room and broadcasts their active presence to other participants.
- [ ] Given the user has accepted friends with registered push tokens, when the session starts, then a notification is dispatched to those friends.
- [ ] Given an active ongoing session, when the user returns to the room after momentary app interruption or navigation, then the existing session is resumed without creating a new duplicate session.

### Open Questions
- None.

---

## [ROOM-02] Manage Session Tasks
**Priority:** High

### Description
As a user in the Focus Room, I want to add, select, complete, and delete tasks so that I can track what I am accomplishing during my focus period.

### Business Rules & Constraints
- **Adding Tasks:**
  - Tasks require a non-blank text description and are sanitized and capped at **120 characters** (`TextLimits.MAX_TASK_TEXT_LENGTH` on Android and clamped on backend completion / WebSocket presence).
  - Adding a task when no active task is selected automatically designates the new task as the active task.
  - New tasks default to unfinished status.
- **Selecting Active Task:**
  - Tapping any task designates it as the currently active task.
  - The active task's text is broadcast to other participants in the room.
- **Completing Tasks:**
  - Toggling a task updates its completion status between finished and unfinished.
  - Completed task count directly impacts the session's reward formula at completion.
- **Deleting Tasks:**
  - Only unfinished tasks can be deleted. Once a task is completed, it cannot be deleted (preserves earned reward accountability).
  - If the active task is deleted, the active selection falls back to the next remaining task, or `null` if none remain.
- Every task mutation immediately triggers a real-time broadcast to room participants and updates local persistent storage.

### Acceptance Criteria
- [ ] Given the user enters text `"Read Chapter 4"` and adds it, then the task appears in the task list.
- [ ] Given a user with no active task, when they add their first task, then that task is automatically set as active.
- [ ] Given an active task, when the user taps a different task in the list, then the active selection changes to that task.
- [ ] Given an unfinished task, when the user checks its checkbox, then its status becomes completed.
- [ ] Given a completed task, when viewing the task options, then the delete button is disabled or unavailable.
- [ ] Given an unfinished active task, when the user deletes it, then the task is removed from the list and the active selection shifts to the first available task.

### Open Questions
- None.

---

## [ROOM-03] Local Task Persistence & Cache Recovery
**Priority:** Medium

### Description
As a user, I want my unfinished tasks to be saved locally so that if I exit the room or restart the app, my to-do items are not lost.

### Business Rules & Constraints
- Unfinished tasks are automatically synchronized to local device storage whenever tasks are added, modified, or deleted.
- Completed tasks are excluded from the local persistent cache (they are finalized upon session completion).
- When entering a new focus session, any saved unfinished tasks from previous sessions are automatically restored into the task list.
- If the user explicitly signs out or deletes their account, the local task cache must be wiped immediately ([AUTH-06]).

### Acceptance Criteria
- [ ] Given 3 tasks where 1 is completed and 2 are unfinished, when saved, then only the 2 unfinished tasks are written to local persistent storage.
- [ ] Given the user closes the app while having unfinished tasks, when they reopen the app and start a focus session, then those unfinished tasks are restored in the task list.
- [ ] Given the user completes all tasks in a session and finishes, then the local task cache is empty for the next session.
- [ ] Given the user signs out, when checked, the local task storage is completely cleared.

### Open Questions
- None.

---

## [ROOM-04] Real-Time Participant Presence & Status Broadcasting
**Priority:** High

### Description
As a user in the Focus Room, I want to see other participants and what they are working on in real time so that I feel the accountability and energy of a live study room.

### Business Rules & Constraints
- Participants in the room share:
  - Display name
  - Active task description (or `"No active task"` if none selected)
  - Completed task count
  - Total task count
- **Live Presence & Task Synchronization:**
  - Participant task updates and room presence are synchronized in real time so active participants observe each other's progress promptly.
  - Updates are handled efficiently to maintain room stability and smooth performance.
- The user's own card is excluded from the list of other participants.
- Participants on the user's blocked list must be filtered out immediately and must never appear in the room ([SAFE-02]).
- When a participant leaves or disconnects, their card is removed from the list.
- **Room Capacity & Future Custom Rooms:**
  - The application operates with a single global focus room. Private rooms with custom titles are planned for future releases.
  - A room capacity limit is enforced to maintain high performance and prevent room over-saturation.

### Acceptance Criteria
- [ ] Given another user joins the room, when their presence is detected, then an avatar card showing their name, active task text, and task count appears in the UI.
- [ ] Given a remote participant changes their active task or marks a task complete, then their card updates in real time.
- [ ] Given a remote participant is on the current user's blocked list, then their presence is hidden and not displayed in the room.
- [ ] Given the user leaves the room, then their presence is removed from other participants' screens promptly.
- [ ] Given the global focus room reaches its active participant capacity ceiling, then additional join requests are rejected gracefully with a capacity notice.

### Open Questions
- None.

---

## [ROOM-05] Notify Friends Upon Entering Room
**Priority:** Medium

### Description
As a focusing user, I want my friends to be notified when I enter a focus room so that they know I am studying and can join me.

### Business Rules & Constraints
- Notification is dispatched when the user starts a session upon entering the room.
- Only friends with accepted friendship status are notified.
- Friends without push notifications enabled on their device are gracefully skipped.
- Notification content format:
  - Title: `"Friend Focusing!"`
  - Body: `"[Display Name] just entered the focus room."` (Falls back to `"A friend just entered the focus room."` if name is unavailable).
- Users who have blocked the entering player or are blocked by the entering player must not receive the notification.
- Friends who turned off **Settings > Notifications > Friend activity** are skipped (`[SOC-07]`).
- The Long Table (café hour) never mutes friend pushes: a friend sitting down notifies as usual before, during and after it (`[CAFE-03]`).
- Sent on the Android `"Friend Activity"` notification channel. Targeted invites to one friend are planned in `[SOC-08]`.

### Acceptance Criteria
- [ ] Given user A starts a session and has accepted friend user B with a valid push token, when user A enters the room, then user B receives the `"Friend Focusing!"` notification.
- [ ] Given user A and user C have a pending (unaccepted) friendship request, when user A enters the room, then user C receives no notification.
- [ ] Given user A and user D are mutual friends but user D has blocked user A, then user D receives no notification.
- [x] Given friend B turned Friend activity off, when user A starts a session, then B receives no notification; turned back on, B receives it again (`backend/tests/test_notification_preferences.py`).
- [x] Given The Long Table starts in 5 minutes, has just started, or is 6 hours away, then every friend with Friend activity on is notified, Long Table reminders on or off (`backend/tests/test_cafe_hours.py`).

### Open Questions
- None.

---

## [ROOM-06] Robust Background Focus Continuity (Foreground Service, Persistent Notification & Floating Mini-Widget)
**Priority:** High  
**Status:** `Implemented`

### Description
As a user who switches to another app (e.g., notes, PDF reader, Anki, browser) or locks my screen during a focus session, I want my focus session and live Focus Room connection to stay reliably active in the background with a persistent notification and optional floating mini-widget so that Android does not drop my session and I can glance at or control my focus progress from anywhere.

### Business Rules & Constraints
- **Foreground Service & Persistent Notification (Core Reliability):**
  - Entering the Focus Room starts a dedicated Android Foreground Service (`FocusSessionService`, `foregroundServiceType="specialUse"` / `dataSync` compliant with Android 14+ / API 34–37) that binds to the active session lifecycle.
  - Displays a low-noise, ongoing (non-swipeable) notification while a session is active showing:
    - Elapsed session duration (live chronometer)
    - Current active task title (or `"Focusing in Cozy Room"`)
    - Current participant count (`"X focusing now"`)
  - Notification quick actions:
    - **Return to Room** (tap notification body → brings Focus Room to foreground without creating a duplicate session)
    - **Complete Active Task** (marks active task done and syncs progress without leaving the current app)
    - **Finish Session** (cleanly stops service, calls `finishSession`, and opens Summary)
  - Keeps the `/ws/room` WebSocket connection alive with heartbeat pings and automatic exponential-backoff reconnection if the OS briefly throttles network access.
- **Optional Floating Mini-Widget / Picture-in-Picture (PiP) Overlay:**
  - Users can opt in (via a toggle in Settings or a Focus Room top-bar button) to show a compact floating focus pill when backgrounding the app.
  - Preferred implementation: Android **Picture-in-Picture (PiP)** mode (requires zero special overlay permissions and works cleanly across Android 12–17), displaying elapsed time, active task title, and co-worker count, with tap-to-expand back into the room.
  - Optional enhancement: Home-screen Glance widget showing active session status or quick `"Start Focus"` launcher.
- **Live Room Time Sync & Connection Status:**
  - Server pushes verified `active_seconds` on `/ws/room` connect/reconnect (`session_sync`) and heartbeats (`pong`) so the room timer, PiP overlay, and persistent notification chronometer remain synchronized after network drops.
  - Focus Room shows a subtle `Connecting…` / `Reconnecting…` indicator whenever WebSocket status is not `CONNECTED`.
- **Unexpected Closure & Process-Death Recovery:**
  - Persist active session state synchronously (`.commit()`) while a session is active, and clear it upon normal `finishSession()`, sign-out, or account deletion.
  - Keeping `CozyDoublingApp` mounted during PiP ensures expanding PiP back to fullscreen returns directly to the active Focus Room without losing the backstack.
  - If the app is swiped away (`onTaskRemoved` / `onCleared`) or killed mid-session, `InterruptedSessionRecoveryCoordinator` detects the interrupted session on next cold start, finalizes verified progress idempotently on the server (`end_reason = "app_closed"`), and presents the Summary screen clearly explaining what happened.
- **Clean Architecture & Privacy Constraints:**
  - `FocusRoomViewModel` interacts only with domain interfaces (`FocusSessionLifecycleController`, `TextLimits`) in `core/` — never importing Android `Service`, `NotificationManager`, or `data.*` classes directly.
  - Explicit "Start Focus" clears any leftover persisted session ID so stale sessions never hijack a brand-new focus session (`recovery = false` vs `recovery = true`).
  - Stopping or finishing a session, signing out, or deleting the account immediately stops the foreground service and dismisses the persistent notification.

### Acceptance Criteria
- [ ] Given a user enters the Focus Room and switches to another app for 5+ minutes, then the session stays connected in `/ws/room`, other participants still see the user, and no duplicate session is created upon returning.
- [ ] Given an active Focus Room session, then a persistent ongoing notification displays the live elapsed timer, active task, and quick actions (`Return`, `Complete Task`, `Finish`).
- [ ] Given the user taps `"Complete Task"` on the persistent notification while in another app, then the active task is marked completed and peers in the Focus Room see the updated completion count.
- [ ] Given PiP / floating mini-widget mode is enabled, when the user navigates home from Focus Room, then a compact floating pill displays elapsed time and active task and expands back to Focus Room when tapped.
- [ ] Given the user finishes the session or signs out, then the foreground service stops immediately and the persistent notification is dismissed.
- [ ] Given the app process is killed mid-session by the OS, when relaunched, then the app cleanly resumes the active Focus Room session ID.

---

## [ROOM-07] Structured Focus Timer & Pomodoro Interval Modes
**Priority:** High  
**Status:** `Planned`

### Description
As a user in the Focus Room, I want to choose between open-ended focus or structured timer presets (e.g., 25/5 Pomodoro, 50/10 Deep Work, or custom duration) with gentle completion chimes so that I can pace my work and breaks effectively.

### Business Rules & Constraints
- Users can pick **Open Focus** (default count-up) or a **Timed Interval** (25m, 50m, custom 5–120m) before or inside the Focus Room.
- When a countdown finishes, play a gentle optional chime/vibration and prompt to either **Take a Break**, **Extend +10m**, or **Finish Session**.
- Server-side leaf calculation remains strictly based on verified server timestamps ([ECON-01]), unaffected by local countdown presets.

### Acceptance Criteria
- [ ] Given a user selects a 25-minute preset, then the Focus Room displays a live countdown ring/timer alongside the participant grid.
- [ ] Given the countdown reaches 0, then a gentle notification/prompt offers Extend, Break, or Finish without abruptly discarding active tasks.

---

## [ROOM-08] Private / Friend-Only Focus Rooms with Invite Codes
**Priority:** Medium  
**Status:** `Planned`

### Description
As a user studying with specific friends, I want to create or join a private focus room with a short room code and optional topic so that we can focus together in a quiet, invite-only space.

### Business Rules & Constraints
- Users can join the default **Global Cozy Room** or create a **Private Room** with a 6-character invite code and optional room title (e.g., `"Finals Prep"`).
- Backend WebSocket `/ws/room` scopes presence state, updates, and capacity limits by `room_id` (default `"global"`).
- Empty private rooms are cleaned up automatically once the last participant disconnects.

### Acceptance Criteria
- [ ] Given user A creates a private room, then only users who join with that room's invite code appear in its participant grid.
- [ ] Given user B is in the global room and user A is in a private room, then neither sees the other's presence.

---

## [ROOM-09] Task Editing, Reordering & Ambient Cozy Soundscapes
**Priority:** Low  
**Status:** `Planned`

### Description
As a focusing user, I want to edit typos in unfinished tasks, reorder my task list, and optionally toggle subtle ambient sounds (rain, fireplace, cafe) so that my workspace feels calm and frictionless.

### Business Rules & Constraints
- Unfinished tasks support inline text editing and drag-to-reorder; completed tasks remain immutable.
- Ambient soundscapes play locally with independent volume control and pause cleanly on audio focus loss.

### Acceptance Criteria
- [ ] Given an unfinished task, when the user edits its text, then the updated text persists locally and broadcasts to room peers if active.
- [ ] Given ambient sound is enabled, when the user exits the Focus Room, then playback fades out and stops cleanly.

---

## [ROOM-10] Home-Screen Focus Glance Widget
**Priority:** Low  
**Status:** `Planned`

### Description
As a user, I want an optional Android home-screen Glance widget showing my active session elapsed time or a one-tap `"Start Focus"` shortcut so that entering or checking a session feels effortless.

### Business Rules & Constraints
- Displays current active task & elapsed session timer when `FocusSessionLifecycleController.activeSession` is active, or a calm `"Start Focus"` CTA when idle.
- Reads state cleanly via `core/` abstractions and deep-links into the Focus Room without creating duplicate sessions.

### Acceptance Criteria
- [ ] Given an active focus session, the home-screen widget reflects the current active task and links directly back to the Focus Room.
- [ ] Given no active session, tapping `"Start Focus"` on the widget opens Cozy Doubling directly into a fresh session.

---
---

# Epic: Session Completion & Leaf Economy

**Goal:** Reward users for productive focus time by accurately computing and granting Leaf currency, updating verified focus statistics, and displaying an accomplishment summary.  
**Scope:**
- Finish Focus Session Action
- Server-Derived Leaf & Duration Calculation Formula
- Account Balance & Focus Milestone Updates
- Post-Session Summary Display
- Anti-Cheat & Single-Processing Enforcement

---

## [ECON-01] End Focus Session & Server-Side Verification
**Priority:** High

### Description
As a user who has finished working, I want to end my focus session so that my time and completed tasks are tallied and converted into Leaves.

### Business Rules & Constraints
- Tapping "Finish Work" disconnects from the live room, finalizes the session, and triggers reward calculation.
- **Server-Side Duration & Reward Verification:**
  - Session duration in minutes is derived exclusively on the server using verified start and completion timestamps to prevent client clock manipulation.
  - Focus duration cannot be modified or overridden by the client device.
- A focus session can only be finalized and rewarded once. Subsequent completion attempts for an already completed session must be rejected.

### Acceptance Criteria
- [ ] Given an active focus session, when the user taps "Finish Work", then the session is finalized with verified duration and rewards.
- [ ] Given a session started 25 minutes ago according to server time, when finalized, then the verified duration is 25 minutes regardless of device clock settings.
- [ ] Given a session has already been finalized, when another finish request is received for the same session, then the request is rejected with `"Session not found or already processed."`
- [ ] Given successful session completion, then the app transitions immediately to the Summary screen displaying the session accomplishment.

### Open Questions
- None.

---

## [ECON-02] Leaf & Minutes Calculation Formula
**Priority:** High

### Description
As a user, I want to earn Leaves and accumulate focus minutes based on my focus duration and task completions so that I can buy shop items and track my milestone growth.

### Business Rules & Constraints
- **Anti-farming limits:** at most `MAX_REWARDED_TASKS_PER_SESSION` (default 20) completed tasks earn leaves per session; finishing a session ID that was never started returns `404` (`"Session not found or already processed."`).
- **Reward Formula:**
  $$\text{earned\_leaves} = (\text{duration\_minutes} \times 1) + (\text{tasks\_completed} \times 3)$$
- **Minimum Reward Floor:**
  - If `earned_leaves < 1`, `earned_leaves` is set to `1` (ensures even brief or 0-task test sessions grant at least 1 Leaf).
- **Profile Statistics Update:**
  - The user's leaf balance is incremented by the earned leaves.
  - The user's lifetime focus minutes counter is incremented by the verified session duration.
- Balance and statistic updates are performed exclusively on the server and cannot be modified directly by client devices.

### Acceptance Criteria
- [ ] Given a 30-minute session with 3 completed tasks, when finalized, then the earned leaves equal $(30 \times 1) + (3 \times 3) = 39$ leaves.
- [ ] Given a 0-minute session with 0 completed tasks, when finalized, then the earned leaves equal 1 leaf (minimum floor).
- [ ] Given a user with an initial balance of 50 leaves and 100 focus minutes, when finishing a 20-minute session with 2 tasks ($20 + 6 = 26$ leaves), then their new balance is 76 leaves and total focus minutes is 120.

### Open Questions
- Resolved: Rewardable duration per session is capped at 720 minutes (12 hours) in `[ECON-04]`.

---

## [ECON-03] Post-Session Summary Screen
**Priority:** High

### Description
As a user who just finished a session, I want to see a celebration summary of my minutes, tasks, and leaves earned so that I feel a sense of completion.

### Business Rules & Constraints
- The Summary screen loads the finalized session data.
- Displays:
  - Focused Minutes
  - Tasks Finished
  - Leaves Earned
- Tapping "Continue" navigates back to the Home screen, and the user cannot navigate back into the finished focus room.

### Acceptance Criteria
- [ ] Given a finished session with 45 minutes, 4 tasks, and 57 leaves, when the Summary screen opens, then all three values match the recorded session data.
- [ ] Given the user taps "Continue" on the Summary screen, then they are returned to the Home screen.
- [ ] Given the user is on the Home screen after viewing the Summary, when pressing device Back, then the app exits rather than reopening the finished Focus Room.

### Open Questions
- None.

---

## [ECON-04] Session Duration Cap & Abandoned Session Auto-Finalize
**Priority:** Medium  
**Status:** `Implemented`

### Description
As a product owner protecting the fairness of the Leaf economy while welcoming marathon deep-work studiers, I want focus sessions to track server-verified connected time with fair disconnect grace, automatic abandonment closure, and a 12-hour per-session cap so honest 12-hour studiers earn uninterrupted full rewards while users who leave early or disconnect cannot farm passive Leaves.

### Business Rules & Constraints
- **12-Hour Hard Cap:** Rewardable duration per session is capped at **720 minutes (12 hours)** (`end_reason = "capped_max_duration"`).
- **Brief-Disconnect Grace (`<= 10 minutes`):** Short network drops count seamlessly toward verified active focus time (`0` minutes lost).
- **Offline Gap Exclusion (`10–30 minutes`):** Reconnecting or finishing after a 10–30 minute offline gap excludes the unpaid gap, sets `was_capped = true`, and records `end_reason = "completed_with_offline_gap"` (distinct from `"capped_max_duration"` so Summary displays an accurate offline-gap notice rather than the 12-hour cap message).
- **Abandonment Timeout (`> 30 minutes`):** Disconnecting for `> 30` minutes (or never connecting to `/ws/room`) auto-finalizes the session cleanly at `last_disconnected_at` (`end_reason = "abandoned_disconnect"`), granting `0` leaves if both verified minutes and completed tasks equal `0`.
- **Unexpected App Closure (`app_closed`):** Closing/swiping away the app mid-session triggers idempotent finalization on next launch using server-verified connected seconds (`end_reason = "app_closed"`), granting `0` leaves if `0m` and `0` tasks, and explaining what happened on Summary.
- **Single Active Session:** Starting a new session automatically finalizes any prior unprocessed session for that user.
- The Summary screen displays an accurate header and notice banner driven by `resolveSummaryPresentation` (`app_closed`, `abandoned_disconnect`, `completed_with_offline_gap`, `capped_max_duration`, or `loadError`).

### Acceptance Criteria
- [x] Given an uninterrupted 5h–12h marathon session (even without clicks in background), all verified minutes up to 720m are rewarded.
- [x] Given an 18-hour session, rewarded duration is capped at 720 minutes (`was_capped = true`, `end_reason = "capped_max_duration"`).
- [x] Given a user disconnects after 25m and is gone for 3 hours, the session auto-finalizes at 25m (`end_reason = "abandoned_disconnect"`), and a 0m/0-task immediate abandon grants `0` leaves.

---
---

# Epic: Friends & Social Activity

**Goal:** Help users stay connected and motivated with study buddies by exchanging player tags, tracking friend activity, and observing friends' focus accomplishments.  
**Scope:**
- Search Player by Unique Tag
- Send & Manage Friend Requests
- Mutual Request Auto-Acceptance
- View Friends List with Recent Session Stories
- Push Notifications on Friend Room Entry

---

## [SOC-01] Search Players by Tag & Send Friend Request
**Priority:** High

### Description
As a user, I want to search for another player using their 8-character player tag and send a friend request so that we can become focus buddies.

### Business Rules & Constraints
- Search is performed against `player_tag` (case-insensitive, optional leading `#` ignored).
- **Validation Rules:**
  - Users cannot send a friend request to themselves. Attempting to add one's own tag returns `"You can't add yourself!"`.
  - If the player tag does not exist, the system returns `"User not found"`.
- **Relationship Uniqueness:**
  - A friendship between two users is bidirectional and unique; duplicate relationships or duplicate requests between the same two users are prevented.
  - If the users are already friends, the request fails with `"Already friends!"`.
  - If the current user has an outstanding sent request to this player, the request fails with `"Request already sent!"`.
  - A valid request creates a pending friend invitation.
- **Codes for the app's language ([UI-02]).** A refused request answers `{"detail": <English>, "code": ...}` with one of `friend_code_empty`, `friend_code_not_found`, `friend_self`, `friend_you_blocked`, `friend_unavailable`, `friend_already_friends`, `friend_already_sent`; a successful one adds `"result": "sent"` or `"accepted"` ([SOC-02]). The app shows its own translated message for each; `detail` and `message` stay for 2.0.0 apps.

### Acceptance Criteria
- [ ] Given player tag `"k7m2p9x4"` or `"#K7M2P9X4"`, when searched, then the target user profile is correctly matched.
- [ ] Given a user enters their own player tag, when submitting, then the request is blocked with `"You can't add yourself!"`.
- [ ] Given a non-existent tag `"ZZZZZZZZ"`, when submitting, then the system returns `"User not found"`.
- [ ] Given an existing pending request already sent by the user, when attempting to send again, then `"Request already sent!"` is returned.
- [ ] Given a valid, unlinked player tag, when submitted, then a pending friendship is created and the UI notifies `"Friend request sent!"`.

### Open Questions
- None.

---

## [SOC-02] Automatic Mutual Request Acceptance
**Priority:** Medium

### Description
As a user whose friend already sent me a request, I want the system to automatically accept our friendship if I send a request back to them, so that we don't have duplicate pending states.

### Business Rules & Constraints
- When user A attempts to send a friend request to user B:
  - If an incoming pending request already exists from user B, the system treats user A's action as an acceptance.
  - The friendship status becomes accepted immediately.
  - Both users become friends immediately without requiring user A to manually locate the request in their incoming requests list.

### Acceptance Criteria
- [ ] Given user B has an outstanding pending request sent to user A, when user A attempts to send a request to user B's player tag, then the friendship is immediately marked `accepted`.
- [ ] Given mutual auto-acceptance occurs, then both user A and user B see each other in their Friends list immediately.

### Open Questions
- None.

---

## [SOC-03] Accept or Decline Pending Friend Requests
**Priority:** High

### Description
As a user with incoming friend requests, I want to review, accept, or decline pending requests so that I control who can view my focus activity.

### Business Rules & Constraints
- **Viewing Requests:**
  - The incoming requests list displays pending friend requests sent by other players.
  - Requests from blocked users are excluded ([SAFE-02]).
- **Accept Request:**
  - Confirms the friendship as accepted.
  - Both players become friends and can view each other's focus stories.
- **Decline Request:**
  - Rejects and removes the pending request.
  - The sender is not notified of the decline.

### Acceptance Criteria
- [ ] Given an incoming request from user "Leo", when the user taps "Accept", then the request moves to the active Friends list with status `accepted`.
- [ ] Given an incoming request from user "Leo", when the user taps "Decline", then the request is removed from the pending list and deleted.
- [ ] Given an accepted friendship, then both users start receiving room entry push notifications for each other.

### Open Questions
- Resolved: Bidirectional block enforcement returns `HTTP 403` with clear user error messages on send/accept (`BUG-1`), and real-time `/ws/friends` updates + pull-to-refresh + tab badge keep requests synced immediately (`Bug-2`).

---

## [SOC-04] View Friends List with Recent Session Stories
**Priority:** High

### Description
As a user, I want to view my list of friends along with their most recent focus achievements so that I can see when they last focused and celebrate their progress.

### Business Rules & Constraints
- Only friendships with `status == 'accepted'` are displayed.
- For each friend, the list displays:
  - Display name and player tag
  - Duration of their most recent completed session in minutes (if available)
  - When their most recent completed session ended (if available), as a relative time in the phone's language ("2 hours ago", "vor 2 Stunden"). The server sends `end_time` as UTC ISO-8601 (Python `isoformat()`, no zone); the app reads it as UTC.
  - The task description of their last completed task (if available)
  - Date they became friends (`accepted_at`)
- If a friend has not yet completed any sessions, their card displays gracefully without session statistics (fields are nullable).
- Friends on the user's blocked list are automatically hidden from this list.

### Acceptance Criteria
- [ ] Given friend "Daisy" whose last session was 45 minutes on "Math Homework", then Daisy's card displays her name, tag, 45m duration, and "Math Homework".
- [ ] Given a newly added friend who has never run a focus session, then their card displays their name and tag without crashing or showing error text.
- [ ] Given a friend is added to the user's blocked list, then that friend vanishes from the Friends list immediately.

### Open Questions
- None.

---

## [SOC-05] Remove / Unfriend an Existing Friend
**Priority:** High  
**Status:** `Implemented`

### Description
As a user, I want to remove an existing friend from my Friends list so that we no longer share focus activity or receive each other's focus notifications, without having to block them.

### Business Rules & Constraints
- Backend endpoint `DELETE /api/friends/{friend_id}` is already implemented and tested; Android client needs:
  - `FriendsRepository.removeFriend(friendId: String)` + `RemoteFriendsRepository` calling `DELETE /api/friends/$friendId` and refreshing friends list.
  - `FriendsViewModel.onRemoveFriend(friendId: String)` emitting a snackbar confirmation (`"Friend removed"`).
  - `FriendCard` `"More options"` dropdown menu item `"Remove Friend"` (distinct from `"Report User"` and `"Block User"`) opening a confirmation `AlertDialog` (`"Remove [Name]?"` with `"Remove"` / `"Cancel"`).
- Upon confirmation:
  - Both users are removed from each other's Friends lists (no block is created).
  - Room entry push notifications are no longer dispatched between the two users ([ROOM-05]).
  - Either user may send a new friend request in the future using the standard player tag flow ([SOC-01]).

### Acceptance Criteria
- [ ] Given user A and user B are accepted friends, when user A opens `"More options"` → `"Remove Friend"` and confirms, then `DELETE /api/friends/{friend_id}` succeeds and user B disappears immediately from user A's Friends list.
- [ ] Given user A taps `"Remove Friend"` and taps `"Cancel"` in the confirmation dialog, then user B remains in user A's Friends list.
- [ ] Given user A unfriends user B, when user B refreshes Friends, then user A no longer appears in user B's Friends list.
- [ ] Given user A unfriends user B, then either user can later send a new friend request to the other without being blocked.
- [ ] Covered by real 2-device E2E test in `TwoDeviceFriendsAndSafetyE2eTest`.

---

## [SOC-06] View & Cancel Outgoing Pending Friend Requests
**Priority:** Medium  
**Status:** `Planned`

### Description
As a user who sent a friend request by mistake or to someone who hasn't responded, I want to view and cancel my outgoing pending requests so that my pending connections stay tidy.

### Business Rules & Constraints
- Backend adds `GET /api/friends/requests/outgoing` and `DELETE /api/friends/requests/{target_id}` (restricted to rows where `requester_id == my_id` and `status == 'pending'`).
- Friends screen displays an optional `"Sent Requests (N)"` section with a `"Cancel"` button per pending outgoing request.

### Acceptance Criteria
- [ ] Given user A sent a pending request to user B, then user A sees user B under `"Sent Requests (1)"` with a `"Cancel"` action.
- [ ] Given user A cancels the outgoing request, then the pending row is deleted and user B no longer sees an incoming request from user A.

---

## [SOC-07] Friend Activity Notification Switch
**Priority:** Medium  
**Status:** `Implemented`

### Description
As a user with many friends, I want to turn off the "a friend sat down in the room" pushes in Settings, so the app stays calm when I need it to.

### Business Rules & Constraints
- Stored on the server as `profiles.friend_push_enabled` (default `true`), so it follows the account to every phone. Added to existing databases on boot by `ensure_schema_migrations`.
- Read and changed through `GET`/`PATCH /api/profile/notification-preferences` as `friend_activity` (`[NOTIF-01]`).
- `/api/sessions/start` skips friends with the switch off, on top of the block rules in `[ROOM-05]`. Café hour never mutes them.
- Shown in **Settings > Notifications > Friend activity** ("When a friend sits down in the room").

### Acceptance Criteria
- [x] Given user B turns Friend activity off, when user A starts a focus session, then user B receives no push notification (`backend/tests/test_notification_preferences.py`).
- [x] Given user B turns it back on, then the next session start notifies B again.
- [x] Given user B turns Long Table reminders off, then friend pushes to B are unchanged.
- [x] Given an existing database without the column, then boot adds it with every account switched on.

### Open Questions
- None.

---

## [SOC-08] Targeted "Invite to Focus" Nudges
**Priority:** Medium  
**Status:** `Planned`

### Description
As a user about to focus, I want to invite one specific friend to join me, instead of every friend getting a broadcast.

### Business Rules & Constraints
- Optional `"Invite to Focus"` action on `FriendCard` sends a rate-limited targeted push notification to that friend.
- Respects blocks and the friend's Friend activity switch (`[SOC-07]`).

### Acceptance Criteria
- [ ] Given user A taps `"Invite to Focus"` on friend B, then friend B receives a targeted invite notification (unless B turned Friend activity off or either blocked the other).

---

## [SOC-09] Friend Request Push Notifications
**Priority:** High  
**Status:** `Implemented`

### Description
As someone who just got a friend request, I want my phone to tell me, so I don't find it days later. As someone who sent one, I want to know when it was accepted.

### Business Rules & Constraints
- **New request** (`POST /api/friends/request` creates a pending request): the person it is for gets `"New friend request"` / `"[Name] wants to focus with you."`.
- **Accepted** (`POST /api/friends/{sender_id}/accept`, or asking back so it is accepted at once, `[SOC-02]`): the person who sent the first request gets `"Friend request accepted"` / `"[Name] is now your friend."`. The person who accepted gets nothing.
- **Never pushed:** a decline (`[SOC-03]`: the sender is not told), a repeated request (`"Request already sent!"`), and anything between blocked people (they can neither send nor accept, `[SAFE-02]`).
- No push token, no push; the request itself always works.
- Not affected by the Friend activity switch (`[SOC-07]`), which is only about friends sitting down in the room. Turned off per phone through Android's own **"Friend requests"** channel, reached from **Settings > Notifications > Phone notification settings** (`[NOTIF-01]`).
- FCM data message, sent after the response as a background task. Carries `type` (`friend_request` / `friend_accepted`), the sender's display name, and an English `title`/`body` fallback for older app versions. The phone words it in its own language. TTL 3 days.
- Tag `friend:<sender id>`: a request and its acceptance from the same person replace each other on the phone instead of stacking.
- A token FCM says is gone is forgotten, as for café pushes (`[CAFE-03]`).
- Tapping the notification opens the app on Home; the Oasis tab badge leads to the request.

### Acceptance Criteria
- [x] Given A sends B a request and B has a push token, then B gets a "friend_request" push naming A (`backend/tests/test_friend_request_pushes.py`).
- [x] Given B accepts, or asks A back, then A gets a "friend_accepted" push naming B, and B gets none.
- [x] Given B declines, or A repeats the request, or B blocked A, then nobody is pushed.
- [x] Given B turned Friend activity off, then B still gets friend request pushes.
- [x] Given FCM says B's token is gone, then it is forgotten and no other account's token changes.
- [x] The app reads both kinds, tolerates a missing name or tag, and leaves café and room-entry pushes alone (`FriendRequestPushTest`).
- [ ] On a phone: the notification shows on the "Friend requests" channel in the phone's language (manual check).

### Open Questions
- None. Decided December 2026: tapping opens Home, not the Friends tab; the Oasis tab badge is enough.

---

## [SOC-10] Add a Friend from the Focus Room
**Priority:** Medium  
**Status:** `Implemented`

### Description
As someone who just focused next to a stranger in the room, I want to add them as a friend from their card, without asking for their friend code.

### Business Rules & Constraints
- **Where:** the ⋮ menu on another person's card in the focus room, above Report and Block. Not on your own card.
- **What it says:** "Add friend" while nothing is pending; "Request sent" (not tappable) after asking from the room or when the server answers `friend_already_sent`; "Friends" (not tappable) when you are already friends. The room refreshes the friends list when it opens so the label is right.
- **Server:** `POST /api/friends/request-user` with `{"user_id": ...}`. Same rules, outcomes and codes as a request by friend code ([SOC-01], [UI-02]): self, blocks in either direction ([SAFE-02]), already friends, already sent, and asking back accepts at once ([SOC-02]). An unknown id answers `friend_code_not_found` without saying more. The new request sends the usual push ([SOC-09]).
- **Why an id is safe here:** room cards carry the user id the server took from the signed-in socket (presence keys are namespaced by the authenticated user, [ROOM-04]), so a card cannot point at someone else.
- **Feedback:** a snackbar in the room, in the phone's language, with the same messages as the Friends tab.

### Acceptance Criteria
- [x] Server: a request by user id is sent, refused as already sent, accepted when asked back, refused for self, an unknown id, signed-out callers and blocks in both directions (`test_add_friend_from_the_focus_room_by_user_id`, `test_add_friend_from_the_room_respects_blocks`).
- [x] App: the card offers Add friend / Request sent / Friends correctly; the app sends `{"user_id": ...}` and reads `result` and `code` (`RoomAddFriendTest`).
- [ ] On two phones in one room: Add friend on the other card sends a request; the other phone gets the push and sees it in Friends (manual check).

---
---

# Epic: Shop & Supporter Subscriptions

**Goal:** Offer a monetized economy where users can purchase aesthetic themes using earned Leaves or subscribe to a Supporter Pass to unlock premium perks.  
**Scope:**
- Browse Theme & Supporter Pass Catalog
- Purchase Themes with In-App Leaf Currency
- Purchase Supporter Pass Subscriptions (Monthly, Yearly, Lifetime)
- Real-Time Subscription Status Evaluation
- Restore Purchases
- External Subscription Management

---

## [SHOP-01] Browse the Themes Tab
**Priority:** High

### Description
As a user, I want one Oasis **Themes** tab where I see every theme, can buy it and can use it, so I never have to guess whether a theme is applied somewhere else.

> Changed December 2026: the separate Shop and Inventory tabs were merged into one Themes tab, because people tried to use themes in the Shop where only buying was possible.

### Business Rules & Constraints
- Items in the shop are categorized as:
  - **Themes:** Visual color palettes. Can be either standard (purchasable with Leaves) or premium (Supporter Pass only).
  - **Supporter Passes:** Real-money subscription products (e.g., Monthly, Yearly, Lifetime) that unlock all premium themes.
- Each theme card displays its full Material color palette preview (primary, container, background, surface, etc.).
- Each theme card has **one** button, decided by `ThemeShelfPresenter` (`features/shop/ShopModels.kt`):

  | State | Button |
  |---|---|
  | in use | "In use" (not tappable) |
  | owned, or premium while Supporter | **"Use"**: applies it ([THEME-02]) |
  | buyable with Leaves, balance ≥ price | the price: confirm "Unlock and use?", then buy **and** apply ([SHOP-02]) |
  | buyable with Leaves, balance < price | the price, not tappable, with "N more Leaves needed" |
  | premium, not Supporter | "Get Pass": scrolls to the Cozy Supporter card |
- **Order (fixed):** System Default, themes bought with Leaves (cheapest first), Supporter themes, then the Cozy Supporter card. Using or buying a theme, the balance or a Supporter Pass never moves a card (`ThemeShelfTest.orderIsFixedDefaultThenCheapestLeafThemesThenSupporter`).
- System Default is always listed once, always owned ([THEME-01]).
- The top bar's Leaves counter opens this tab.
- Supporter passes display real localized pricing retrieved from Google Play Billing.

### Acceptance Criteria
- [x] Given the user opens Oasis, then there is one Themes tab and no Inventory tab, and it lists every theme once plus the supporter pass tiers (`ShopInventoryJourneyE2eTest`).
- [ ] Given a theme item, its color palette preview renders the identical color values used when equipped in the app.
- [x] Given a user who already owns a theme, the card shows "Use" (or "In use") instead of a price (`ThemeShelfTest`).
- [x] Given an active supporter viewing premium themes, they show "Use"; for a non-supporter they show "Get Pass" (`ThemeShelfTest`).
- [x] Given a balance one Leaf short of the price, the price is not tappable and says "1 more Leaf needed"; at exactly the price it can be bought (`ThemeShelfTest`).

### Open Questions
- None.

---

## [SHOP-02] Purchase Themes with Earned Leaves
**Priority:** High

### Description
As a user with accumulated Leaves, I want to buy a non-premium theme on the Themes tab and have it applied straight away.

### Business Rules & Constraints
- **Eligibility Checks:**
  1. The item must NOT be premium (`is_premium == false`). Premium items cannot be purchased with Leaves under any circumstance and return `"Premium items are unlocked via a Supporter Pass and cannot be bought with leaves."`
  2. The user must not already own the item. Attempting to repurchase returns `"You already own this item."`
  3. The user must have a Leaf balance greater than or equal to `leaf_price`. Insufficient balance returns `"Not enough leaves."`
- **Atomic Purchase:**
  - If all checks pass, the purchase is processed atomically: the leaf price is deducted from the user's balance and the theme is unlocked in their inventory simultaneously.
- Once purchased, the app applies it at once (equip right after a successful buy). A refused purchase applies nothing and shows "Couldn't unlock this theme. Please try again."

### Acceptance Criteria
- [x] Given a theme costing 100 leaves and a user with 150 leaves, when purchased, then 100 leaves are deducted, the theme is owned and in use, and the new balance is 50 leaves (`ThemeShelfTest`, `ShopInventoryJourneyE2eTest`).
- [x] Given a refused purchase (premium theme, unknown item), then nothing is applied and no Leaves are spent (`ThemeShelfTest`).
- [ ] Given a theme costing 100 leaves and a user with 60 leaves, when purchase is attempted, then the transaction fails with `"Not enough leaves"` and the balance remains 60.
- [ ] Given a premium theme, when a user attempts to buy it with leaves, then the transaction fails with `"Premium items are unlocked via a Supporter Pass..."`.
- [ ] Given an already owned theme, when purchase is attempted, then the transaction fails with `"You already own this item."`.

### Open Questions
- None.

---

## [SHOP-03] Purchase Supporter Pass Subscription
**Priority:** High

### Description
As a user, I want to subscribe to a Supporter Pass using Google Play Billing so that I can unlock all premium themes and support app development.

### Business Rules & Constraints
- Purchasing a Supporter Pass initiates the Google Play Billing flow for the selected package (Monthly, Yearly, or Lifetime).
- Upon successful payment:
  - The supporter entitlement becomes active for the account.
  - The user's profile is updated with supporter status.
  - All premium themes show "Use" on the Themes tab right away.
- If a subscription expires or is revoked:
  - Supporter status is deactivated.
  - **Auto-Revert on Expiration:** If the user currently has a premium theme equipped, the system automatically unequips the premium theme and reverts to the system default theme upon the next profile synchronization.

### Acceptance Criteria
- [ ] Given a free user, when they complete a Supporter Pass purchase, then their account gains active supporter status.
- [ ] Given an active supporter, then all premium themes on the Themes tab show "Use".
- [ ] Given a purchase attempt that is cancelled by the user in the Google Play dialog, then no charges occur and supporter status remains inactive.
- [ ] Given a user with a premium theme equipped whose subscription expires, when profile status syncs, then supporter status is deactivated and the equipped theme automatically reverts to the System Default.

### Open Questions
- None.

---

## [SHOP-04] Restore Previous In-App Purchases
**Priority:** Medium

### Description
As a returning user or user on a new device, I want to restore my purchases from Settings so that my active Supporter status is recognized without paying again.

### Business Rules & Constraints
- Tapping "Restore Purchases" in Settings checks Google Play for active subscription entitlements under the user's Google Play account.
- If an active supporter pass is found:
  - The active entitlement is verified and linked to the user's profile.
  - The user's supporter status is activated.
  - The UI displays `"Purchases restored successfully!"`.
- If no active entitlement is found, the UI displays `"No active purchases found to restore."`.

### Acceptance Criteria
- [ ] Given a user with an active subscription on Google Play, when they tap "Restore Purchases", then supporter status is activated and a success confirmation is shown.
- [ ] Given a user with no active subscriptions on Google Play, when they tap "Restore Purchases", then the UI notifies `"No active purchases found to restore."`.

### Open Questions
- None.

---

## [SHOP-05] Manage Subscription Deep-Linking
**Priority:** Low

### Description
As a supporter, I want a direct link to manage or cancel my subscription in Google Play from Settings so that I have full control over my recurring payments.

### Business Rules & Constraints
- Settings provides a "Manage Subscription" option for supporters.
- Tapping opens the Google Play Store subscription management page targeted directly to this app's package (`https://play.google.com/store/account/subscriptions?package=[package_name]`).
- If the Play Store app is not installed, it falls back to opening the URL in an external web browser.

### Acceptance Criteria
- [ ] Given a user taps "Manage Subscription", then the device launches Google Play directly to the subscription management page for Cozy Doubling.
- [ ] Given Google Play is disabled or unavailable, then the fallback browser opens the Play Store subscriptions URL.

### Open Questions
- None.

---
---

# Epic: Theme Customization

**Goal:** Allow users to use their acquired themes from the Themes tab ([SHOP-01]), preview cohesive color schemes, and customize the visual aesthetic of the entire application.  
**Scope:**
- Owned & Unlocked Theme List
- Theme Preview & Color Schemes
- Dynamic Theme Equipping
- Resetting to System Default Theme
- Flicker-Free Theme Presentation

---

## [THEME-01] View Owned and Supporter-Unlocked Themes
**Priority:** High

### Description
As a user on the Oasis Themes tab, I want the themes I own or have unlocked marked "Use", in a list that keeps its order, so that I can choose which look to apply to my app.

### Business Rules & Constraints
- Owned themes (shown with "Use"; the list keeps its fixed order, see [SHOP-01]):
  1. **System Default Theme:** Always owned and available.
  2. **Purchased Themes:** Themes acquired with leaves by this user.
  3. **Supporter Themes:** Premium themes unlocked via an active Supporter Pass.
- If a user is not a supporter, unpurchased premium themes show "Get Pass" instead of "Use".
- The theme in use stays in its place in the list, outlined and marked "In use".
- The server-side ownership table is still called `user_inventory`; only the separate Inventory screen is gone.

### Acceptance Criteria
- [x] Given any user, the "System Default" theme is always listed once and can be used (`ThemeShelfTest`).
- [x] Given a user who bought a theme with leaves, it shows "Use" or "In use".
- [x] Given an active supporter, all premium themes show "Use".
- [x] Given a non-supporter who has not purchased premium themes, premium themes show "Get Pass", even if one is still marked as equipped after the pass expired.

### Open Questions
- None.

---

## [THEME-02] Equip Theme Palette & App-Wide Dynamic Theming
**Priority:** High

### Description
As a user, I want to equip an owned theme so that the entire app's color palette (buttons, backgrounds, avatars, and cards) changes to that theme's aesthetic.

### Business Rules & Constraints
- **Eligibility Validation:**
  - The item must be a valid theme.
  - The user must either own the theme or have an active Supporter Pass for premium themes.
  - If validation fails, the action is rejected with `"You do not own this item or have an active Supporter Pass."`
- **Application:**
  - Upon equipping, the theme is saved as the user's active theme.
  - The application dynamically updates its complete color palette to match the equipped theme.
  - All screens across the application update immediately without requiring an app restart.
  - Destructive action colors (such as "Delete Account" red) intentionally remain fixed and are not recolored by theme palettes.
- **Lapsed Supporter Auto-Reversion:**
  - If a user has a premium theme equipped and their Supporter Pass lapses or is cancelled, the system automatically unequips the premium theme and resets to System Default ([SHOP-03]).

### Acceptance Criteria
- [ ] Given an owned theme, when the user taps "Use" on the Themes tab, then the theme becomes active across the app.
- [ ] Given a theme not owned by a free user, when equipping is attempted, then the action is rejected.
- [ ] Given a newly equipped theme, then buttons, top bars, bottom bars, and card containers throughout the app immediately adopt the new color scheme.
- [ ] Given an equipped premium theme, when the user's Supporter Pass lapses, then upon next session check the theme automatically resets to System Default.

### Open Questions
- None.

---

## [THEME-03] Unequip Theme & Revert to System Default
**Priority:** Medium

### Description
As a user with a custom theme equipped, I want to unequip it so that the app returns to its original warm cream and sage system default colors.

### Business Rules & Constraints
- Selecting the "System Default" theme unequips any custom theme.
- The app immediately reverts its visual color palette to the default brand theme (cream background and sage primary).

### Acceptance Criteria
- [ ] Given a custom theme currently equipped, when the user selects "System Default", then the custom theme is unequipped.
- [ ] Given the system default theme is active, then the app renders using the default brand colors (cream background and sage primary).

### Open Questions
- None.

---

## [THEME-04] Flicker-Free Theme Presentation
**Priority:** Medium

### Description
As a user navigating between screens or resuming the app, I want my selected theme to remain visually stable so that screens do not flash between default and custom colors.

### Business Rules & Constraints
- The active visual theme is preserved seamlessly across app navigation, tab switching, and backgrounding.
- Network revalidations or profile refreshes must not cause the UI to flash or temporarily fall back to a default theme.
- When a user explicitly equips a new theme, the visual style transitions smoothly to the newly selected theme.

### Acceptance Criteria
- [ ] Given a user with a custom theme equipped, when navigating between tabs or resuming the app from background, then the interface remains visually stable without flickering to default colors.
- [ ] Given an initial cold launch, the app displays a solid brand splash until the active session and theme styling are ready for presentation.

### Open Questions
- None.

---
---

# Epic: User Safety & Moderation

**Goal:** Protect users from harassment and inappropriate conduct by providing instant blocking and formal violation reporting tools.  
**Scope:**
- Block User Action (from Room or Friends)
- Real-Time Block Synchronization & Filtering
- Report User Conduct Violation

---

## [SAFE-01] Block User from Focus Room or Friends List
**Priority:** High

### Description
As a user, I want to block another user if they behave inappropriately so that they cannot interact with me or see me in focus rooms.

### Business Rules & Constraints
- A user can block another player directly from:
  - The Focus Room participant card options
  - The Friends list or incoming request cards
- Blocking establishes an active block between the two users.
- If the blocked user was an accepted friend, the active block overrides and hides the relationship.
- Blocking is idempotent: attempting to block an already-blocked user maintains the blocked status without errors.

### Acceptance Criteria
- [ ] Given user A taps "Block" on participant user B in the Focus Room, then user B is recorded as blocked by user A.
- [ ] Given user A blocks user B, then user B's participant card immediately disappears from user A's Focus Room.
- [ ] Given user A blocks user B who is an existing friend, then user B no longer appears in user A's active Friends list.

### Open Questions
- Resolved: Manage Blocked Users & Unblock UI implemented in Settings (`[SAFE-04]`).

---

## [SAFE-02] Real-Time Filtering of Blocked Users
**Priority:** High

### Description
As a user, I want blocked user filtering to apply in real time so that blocked players are instantly hidden without restarting the app.

### Business Rules & Constraints
- The app maintains an active blocked set including users blocked by the current user and users who have blocked the current user.
- When a block occurs, a real-time event updates the active blocked user set immediately.
- **Filter Enforcements:**
  1. *Focus Room:* Participants in the blocked set are filtered out of the participant list.
  2. *Friends List:* Friends or incoming requests matching the blocked set are filtered out.
  3. *Push Notifications:* Notifications from blocked users are suppressed.

### Acceptance Criteria
- [ ] Given user A and user B are in the same Focus Room, when user A blocks user B, then user B's card is immediately removed from user A's room view.
- [ ] Given user A has blocked user B, when user B sends a friend request, then user A never sees the request in their incoming list.
- [ ] Given user A has blocked user B, when user B enters a focus room, then user A receives no notification.

### Open Questions
- None.

---

## [SAFE-03] Report Inappropriate User Conduct
**Priority:** Medium

### Description
As a user, I want to report a player who has an offensive display name or inappropriate active task text so that administrators can review and moderate their account.

### Business Rules & Constraints
- A report can be filed directly from the Focus Room or Friends list.
- Requires:
  - The identified target player.
  - A non-blank description of the violation provided by the reporter.
- The report is recorded with reporter attribution and submission timestamp for administrative moderation review.
- After submitting a report, the UI confirms with `"Report submitted. Thank you."`.

### Acceptance Criteria
- [ ] Given a user taps "Report" on a participant and provides reason `"Offensive name"`, then the violation report is submitted with the target, reason, and reporter details.
- [ ] Given a successful report submission, then the UI displays `"Report submitted. Thank you."`.
- [ ] Given an empty report reason, then submission is prevented until text is entered.

### Open Questions
- None.

---

## [SAFE-04] Manage & Unblock Blocked Users in Settings
**Priority:** High  
**Status:** `Implemented`

### Description
As a user who previously blocked someone (accidentally or after resolving a misunderstanding), I want to view my list of blocked users in Settings and unblock them so that I can manage my safety list without needing support intervention.

### Business Rules & Constraints
- Backend endpoint `POST /api/safety/unblock` and real-time `/ws/safety` `block_removed` broadcast are already implemented; backend adds `GET /api/safety/blocked-profiles` (returning `id`, `display_name`, `player_tag` for users blocked by the current user, never revealing users who blocked them).
- Settings adds a `"Blocked Users"` row opening a sheet/screen listing blocked accounts with an `"Unblock"` action and confirmation dialog.
- Unblocking immediately updates the active blocked set in `SafetyRepository` via `/ws/safety` (`block_removed`) so the user can appear in Focus Rooms and receive friend requests again.

### Acceptance Criteria
- [ ] Given user A blocked user B, when user A opens Settings → `"Blocked Users"`, then user B appears in the list with an `"Unblock"` button.
- [ ] Given user A unblocks user B, then user B disappears from `"Blocked Users"` and both users can see each other in the Focus Room again without restarting the app.
- [ ] Given user B blocked user A, then user B does NOT appear in user A's `"Blocked Users"` list.

---
---

# Epic: Journey & Personal Progress

**Goal:** Give users visibility into their long-term focus habits, accumulated wealth, and milestones through an inspiring personal dashboard.  
**Scope:**
- Lifetime Focus Minutes Display
- Accumulated Leaf Balance Display
- Member Since / Account Longevity Display

---

## [JOURN-01] View Personal Journey Dashboard
**Priority:** Medium

### Description
As a user navigating to the Oasis Journey tab, I want to see my lifetime stats and member longevity so that I can feel proud of my focus consistency over time.

### Business Rules & Constraints
- The Journey tab displays:
  - **Username:** Current display name.
  - **Account Longevity Bio:** Formatted as `"Cozy Doubler since [YYYY-MM]"` derived from the account's creation date.
  - **Total Leaves:** Current accumulated leaf balance.
  - **Total Focus Minutes:** Lifetime verified focus minutes counter.
- Stats update automatically whenever profile sync events occur (such as completing a focus session or buying a theme).

### Acceptance Criteria
- [ ] Given a user created their account in March 2026, then the bio displays `"Cozy Doubler since 2026-03"`.
- [ ] Given a user with 250 leaves and 1,420 total focus minutes, then both figures are accurately rendered on the dashboard.
- [ ] Given the user completes a 30-minute focus session, when they return to Journey, then total focus minutes reflects the 30-minute increase.

### Open Questions
- Restore `"Cozy Doubler since YYYY-MM"` bio line in `JourneyPage.kt` (currently commented out in UI).

---

## [JOURN-02] Focus Session History, Daily Streaks & Milestones
**Priority:** Medium  
**Status:** `Planned`

### Description
As a regular user, I want to see my recent completed focus sessions, my daily focus streak, and gentle milestone badges in the Journey tab so that I stay motivated over weeks and months.

### Business Rules & Constraints
- Backend adds `GET /api/sessions/history?limit=20` returning the authenticated user's processed sessions (date, duration, tasks completed, leaves earned, last task text) and computed current/longest daily streak.
- Journey tab renders a calm streak indicator, weekly focus summary, and scrollable recent session list without harsh "streak-broken" shame messaging (staying true to Cozy Doubling's calm brand).

### Acceptance Criteria
- [ ] Given a user completes 3 focus sessions across 3 consecutive days, then Journey displays a 3-day focus streak and lists all 3 recent sessions.
- [ ] Given a new user with 0 completed sessions, then Journey displays a warm empty state encouraging their first session.

---
---

# Epic: UX Polish, Accessibility & Localization

**Goal:** Ensure layouts stay resilient across device accessibility settings and screen sizes, prevent oversized user text from breaking cards, and deliver consistent multilingual translations.  
**Scope:**
- Font Scale Bounds (`TextLimits`)
- Input Character Caps Across Client & Server
- Localization String Parity

---

## [UI-01] Typography Font-Scale Cap & Input Length Guardrails
**Priority:** High  
**Status:** `Implemented`

### Description
As a user with large system accessibility font sizes or entering long text, I want Cozy Doubling to cap extreme font scaling and enforce sensible input length bounds so cards, pills, and buttons never overlap or overflow awkwardly.

### Business Rules & Constraints
- **Font Scale Cap (`CozyDoublingTheme`):** `LocalDensity.fontScale` is bounded via `TextLimits.clampFontScale` (`0.85f..1.25f`).
- **Top bar:** "Cozy Doubling" stays on one line and clear of the Leaves pill; on a small phone at large font sizes it shrinks a little (down to 14sp) instead of wrapping.
- **Input & Server Bounds:**
  - Display Name: max **30** characters (`ProfileUpdateRequest`, `UserRegisterRequest`, `SettingsPage`, `SettingsViewModel`, `/ws/room`).
  - Focus Task Text: max **120** characters (`FinishSessionRequest`, `FocusRoomPage`, `FocusRoomViewModel`, `/ws/room`).
  - Connect / Friend Code: max **9** chars in UI input (`16` max on API to allow optional formatting/whitespace).
  - Report Reason: **1–200** characters (`ReportUserRequest`).
  - Auth Email / Password: max **254** / **128** characters.

### Acceptance Criteria
- [x] Given OS font scale is set to `2.0x`, `CozyDoublingTheme` clamps effective `fontScale` to `1.25f`.
- [x] Given a user types or sends a 50-char display name or 200-char task/report, UI and backend enforce limits cleanly without layout breakage.
- [x] On a 360dp phone at 100% and 125% font with a five-digit Leaves balance, the app name in the top bar is one line, not cut off, and at least 4dp clear of the Leaves pill (`TopBarLayoutTest`; passes on an emulator, 2026-12-03).

---

## [UI-02] Multi-Language Localization Parity
**Priority:** Medium  
**Status:** `Implemented`

### Description
As an international user whose device uses Turkish, German, Spanish, French, or Italian, I want all newer UI notices, status badges, and settings strings to appear in my selected language rather than falling back to English.

### Business Rules & Constraints
- Every translatable key in base `values/strings.xml` exists in `values-tr`, `values-de`, `values-es`, `values-fr`, and `values-it`, including the focus notification shown during a session, PiP, Blocked Users, the friend-removal dialog, Focus Room connection status, and the Session Summary closure/offline-gap notices.
- Translations follow each locale's existing terms (Leaves = yaprak / Blätter / hojas / feuilles / foglie; French calls a session *séance*) and the locale's form of address (`sen` / `du` / `tú` / `vous` / `tu`), worded gender-neutrally where the language allows.
- A translation keeps the English placeholders (`%1$s`, `%1$d` …); counts are phrased as "Label: %1$d" where a language would otherwise need a plural.
- Apostrophes are escaped (`\'`); a bare one fails the resource build.
- `StringResourcesTest` (Android unit test) reads every `values*/strings.xml` and fails on a missing, empty or stale key, a placeholder mismatch, or an unescaped apostrophe. Languages are discovered from the `values-*` folders, so a new language is checked too.
- **No English in code.** Screens, ViewModels and notifications take every word from `strings.xml`: ViewModels hand screens string resources (snackbars, toasts), never English text, and a profile that has not loaded shows a blank name, not `"Loading..."`.
- **Server outcomes have codes.** An outcome the user reads comes with a stable `code` (errors) or `result` (success) that the app maps to its own strings; the English `detail`/`message` stays only for 2.0.0 apps. Codes are never renamed, only added. First user: the friend request ([SOC-01]).
- **Shared values are shown in the reader's language.** A value another phone sends (the room's "No active task") keeps its English wire value for 2.0.0 apps; 2.1+ shows it in the reader's language.
- **Nothing is cut off on short screens.** Pages scroll when their content is taller than the screen (a tablet or phone in landscape, a large font): Journey, Home, Settings, Sign-in, Session Summary and the connection screen. Dialog lists scroll, and the room's task list takes at most a quarter of the screen (240dp max), so the room stays visible on a landscape phone.
- French uses `vous` everywhere, including The Long Table and friend pushes.
- **Counts sit beside their label.** A count on a label (pending friend requests on the Oasis "Friends" tab) goes next to the text, not in Material's `BadgedBox`, which draws the badge over the label's end ("Frien①").

### Acceptance Criteria
- [x] Zero untranslated non-brand string keys missing from any supported locale `strings.xml` (`StringResourcesTest.everyEnglishStringIsTranslatedIntoEveryLanguage`; `lintDebug` reports no `MissingTranslation`).
- [x] Every translation keeps the English placeholders (`translationsKeepTheEnglishPlaceholders`).
- [x] No locale keeps a key the English file no longer has (`noLanguageKeepsStringsTheAppNoLongerHas`).
- [x] No string in any language has an unescaped apostrophe (`apostrophesAreEscapedEverywhere`).
- [x] Screens and ViewModels contain no hard-coded English (`PhoneLanguageAndSmallScreenTest.screensAndViewModelsHaveNoHardCodedEnglish`); the Journey labels, friend snackbars, purchase and restore toasts, and the friend activity notification channel are translated.
- [x] Every refused friend request has a server code and its own translated message (`everyServerFriendRequestCodeBecomesAFailureTheAppTranslates`, `everyFriendRequestOutcomeHasItsOwnMessage`; backend `test_friend_request_outcomes_carry_a_code_the_app_translates`).
- [x] On a 260dp-tall screen the Journey focus time and the Home prompt can be scrolled into view (`SmallScreenLayoutTest`, on a device); full-screen pages scroll (`fullScreenPagesScroll`).
- [x] On a 360dp phone, in all 6 languages at 100% and the largest font the app allows, the Friends count sits beside its label and no Oasis tab label is cut off (`OasisTabsLayoutTest`, on a device, 2026-12-03).

---
---

# Epic: The Long Table (Café Hours)

**Goal:** Turn a quiet room into a shared moment. Once a day everyone is invited to sit down at one long café table at the same time, so nobody body-doubles alone, and the design works without the developer being there. Something is in it for the people who come: 3× Leaves and a loyalty stamp card.  
**Scope:**
- Server-configured daily Long Table hour(s) and countdown
- "Pull up a chair" (a saved seat), direct seat lines and a live, counts-only "people in the café" line
- Heads-up and seat pushes that are never sent twice
- Home card, room line and a calm notifications nudge
- 3× Leaves for focus minutes at the table and a stamp card with rewards

**Renamed by `[CAFE-08]` (implemented after 2.1.0, not yet released):** the event is now **"Shared focus hour"** and the Home card is a compact card with a details sheet. `[CAFE-08]` replaces the Home card, seat button, seat lines, "+N since you saved" chip and wording rules of `[CAFE-01]`–`[CAFE-07]`; their server rules, pushes (apart from wording), Leaves and stamps still apply as written. 2.1.0 on Google Play still shows "The Long Table".

**Naming rule:** people read **"Shared focus hour"** (`tr` Ortak odak saati, `de` Gemeinsame Fokusstunde, `es` Hora de enfoque compartida, `fr` Heure de concentration partagée, `it` Ora di concentrazione condivisa; `[CAFE-08]`). The reward theme keeps the name **"The Long Table"** (`tr` Uzun Masa, `de` Der lange Tisch, `es` La mesa larga, `fr` La grande table, `it` La tavola lunga). Code, API paths, tables and the Android channel id keep `cafe` (`/api/cafe/*`, `cafe_seats`, `cafe_hours_channel`).

**Wording rule:** the focus room never closes. The shared focus hour is an event that *starts*, *is on* and *has started*; copy never says the café "opens" or "is open".

---

## [CAFE-01] Daily Long Table Schedule & Countdown
**Priority:** High  
**Status:** `Implemented`

### Description
As someone who body-doubles, I want one shared time each day when everyone sits down together, so the room isn't empty when I come.

### Business Rules & Constraints
- Server config: `CAFE_HOURS_UTC` (default `18:00`; a comma-separated list adds more hours without an app release), `CAFE_HOUR_MINUTES` (default `60`), `CAFE_HEADS_UP_MINUTES` (default `15`). An invalid value refuses to boot.
- `GET /api/cafe/status` returns `server_time_ms`, `is_open`, `current`, `next` (ISO and epoch ms), `heads_up_minutes`, `people_in_room`, `seat_hour`, `seats_saved`, `my_seat`, and the rewards (`leaf_multiplier`, `stamp_minutes`, and the caller's own `stamps_on_card` / `stamps_per_card`, `[CAFE-06]`, `[CAFE-07]`). Counts only; it never says who.
- The app shows times in the phone's timezone and 12/24-hour setting, corrects a wrong phone clock with the server time offset, and refreshes at once when the status no longer matches the present.
- Live counts (people in the café, seats saved) refresh every 15 s while the café card or room line is on screen and the app is in the foreground, and on the first tick after coming back. Nothing polls in the background. The phone that saves or cancels a seat sees its own change at once.
- Home card:
  - Later: `"The Long Table · today at 21:00"` / `"…tomorrow at 21:00"`, `"in 2h 15m"`.
  - Within an hour: `"The Long Table starts in 25 min"`, `"Everyone sits down together at 21:00"`.
  - During: `"The Long Table is on"`.
  - Then the seat line (`[CAFE-05]`), the `"3× Leaves"` chip (`[CAFE-06]`) and the stamp cups (`[CAFE-07]`).
- Focus room line under the title: `"Next Long Table at 21:00 · in 2h 15m · 3× Leaves"` or `"The Long Table now · until 22:00 · 3× Leaves"` (the Leaves part only when the multiplier is above 1).
- All copy in the 6 app languages (`en`, `tr`, `de`, `es`, `fr`, `it`).

### Acceptance Criteria
- [x] Next/current hour maths is right on ordinary days, around midnight and with several hours a day (`backend/tests/test_cafe_hours.py`).
- [x] An invalid `CAFE_*` value refuses to boot.
- [x] Given the phone clock is 5 minutes behind the server, then the countdown is still right (`CafeHoursTest`).
- [x] Local time is right in Istanbul, Berlin, New York, Los Angeles and Kolkata, across both daylight-saving switches; "today"/"tomorrow" follows the local day.
- [x] Countdowns round minutes up and never show 0.
- [ ] Given the table is about 3 hours away, then Home shows `"The Long Table · …"`, the seat line, the `"3× Leaves"` chip and `"0/10 stamps"` (`[E2E-12]`, automated; first emulator run pending). Superseded by `[CAFE-08]`: `[E2E-12]` now checks the compact card and the details sheet instead.

### Open Questions
- Is one café hour a day the right number? A second hour is a config change.

---

## [CAFE-02] Pull Up a Chair (Saved Seat) & Live "People in the Café" Count
**Priority:** High  
**Status:** `Implemented`

### Description
As someone planning to come to The Long Table, I want to save a chair and see that others are coming, so showing up feels like meeting people rather than hoping someone is there.

### Business Rules & Constraints
- `POST`/`DELETE /api/cafe/seat` save or cancel a seat for the hour that is on, else the next one. Both are idempotent and return the café status.
- The button says `"Pull up a chair"`; once saved, `"Your chair is saved"` (tapping it again gives the chair up). It shows before the table starts and hides while it is on.
- After a café hour ends, seats refer to the next one. Seats are deleted a day after their hour and on account deletion (`[AUTH-07]`, step 6).
- Home shows `"N people in the café now"` (distinct people in the room) all day, or `"The café is quiet right now"`.
- Seat counts are shown, never who saved them.

### Acceptance Criteria
- [x] Saving twice keeps one seat; cancelling twice is harmless; the response never identifies others (`backend/tests/test_cafe_hours.py`).
- [x] Given today's café hour has ended, then seats refer to tomorrow's.
- [x] Given the account is deleted, then its seats are gone.
- [x] Given another phone has Home open, then a seat saved elsewhere shows there within 15 s; nothing polls while the app is in the background (`CafeHoursTest` cadence; lifecycle-aware collection in `CafeUi.kt`).
- [ ] Given a signed-in user taps "Pull up a chair", then it shows `"Your chair is saved"` and the seat line counts them in; tapping again gives the chair up (`[E2E-12]`, automated; first emulator run pending). Superseded by `[CAFE-08]`: `[E2E-12]` now checks the compact card and the details sheet instead.

### Open Questions
- None.

---

## [CAFE-03] Heads-Up & Seat Pushes, Sent Once and Never Twice
**Priority:** High  
**Status:** `Implemented`

### Description
As someone who wants to join The Long Table, I want one calm reminder before it starts, and a "your chair is ready" ping if I saved one, without ever being buzzed twice.

### Business Rules & Constraints
- Heads-up `CAFE_HEADS_UP_MINUTES` before the table starts, to everyone with Long Table reminders on and a push token, except people already in the room.
- When café hour starts, only to people who saved a seat (with reminders on), except people already in the room.
- **Only to apps that have The Long Table** (versionCode 11 = 2.1.0 and newer, `LONG_TABLE_MIN_APP_VERSION`). 2.0.0 shows any push as a plain notification, for a screen it doesn't have, so those phones never get these pushes. The app sends its `versionCode` with its push token on every signed-in start (`POST /api/profile/fcm-token` `app_version`), stored as `profiles.fcm_app_version`; a token sent without a version (2.0.0) clears it. A phone gets the pushes from its first start on 2.1.0. Friend pushes go to every version.
- A scheduler runs every 30 s and claims `(hour, kind)` in `cafe_pushes` (composite primary key) **before** sending: only the claim that succeeds sends, across restarts, redeploys and several workers. If the server dies mid-send, that push is skipped rather than doubled.
- Server down at the time? A late heads-up still goes out until café hour starts; a late start ping until 10 minutes after; anything later is skipped.
- FCM data messages with TTL and collapse key; the phone also replaces by tag. Own Android channel, named `"The Long Table"` (id `cafe_hours_channel` unchanged, so people who muted it stay muted).
- A push token FCM says no longer exists (`UNREGISTERED`, sender mismatch) is forgotten right away, so it stops failing; the app sends its current token on every start. Other failures (payload, quota, FCM down) keep tokens. The log names failure reasons by type, never tokens. A push that failed is not retried (never twice wins over late).
- **No head counts in pushes.** They go out before most people sit down, and many join *because* of the push, so a count would nearly always read "1 person" and make the table look empty. The live count belongs on the Home card (`[CAFE-05]`), which refreshes while people arrive.
- Pushes carry `minutes` and the Leaves `multiplier` so the phone words them in its own language; no `seats` or `people` (app versions before The Long Table then fall back to their own count-free wording). English fallback: `"The Long Table starts in 15 minutes"` / `"Pull up a chair. 3× Leaves for every focus minute at the table."`, and `"The Long Table has started"` / `"Your chair is ready. 3× Leaves for every focus minute at the table."`. With a multiplier of 1 the second sentence is `"Everyone sits down together."` / `"Come sit down."`.
- Friend pushes are separate and never muted by café hour: people want to know when a friend sits down, café hour or not (`[ROOM-05]`).
- Switched by **Settings > Notifications > Long Table reminders** (`[NOTIF-01]`), stored as `profiles.cafe_push_enabled` (default `true`).

### Acceptance Criteria
- [x] Repeated ticks, a restart and 8 concurrent workers on one database send each push once (`backend/tests/test_cafe_hours.py`; breaking the claim on purpose makes these fail).
- [x] The heads-up reaches reminder-on users not in the room; the start ping reaches only seat holders.
- [x] Given phones on 2.0.0 (no version) or versionCode 10, then neither push reaches them, while 11 and newer get both; a phone gets them from its first token sync on the new app; a token without a version clears the stored one, and a bad version is rejected (`backend/tests/test_cafe_hours.py`; removing either filter on purpose fails them). The app sends its `versionCode` with the token, and it is at least 11 (`NotificationSettingsTest`).
- [x] Late pushes inside the grace windows go out; later ones are skipped.
- [x] Fallback wording matches the event framing and never carries a head count; push data has no `seats` or `people` (`backend/tests/test_cafe_hours.py`).
- [x] The app parses café push data (with the multiplier, 1 when an older server leaves it out), ignores any head count an older server sends, words pushes without counts in all 6 languages, and leaves friend pushes alone (`CafeHoursTest`, `LongTableTest`).
- [x] Given café hour is about to start, has just started, or is hours away, when a friend starts a session, then every friend with Friend activity on is notified, Long Table reminders on or off (`backend/tests/test_cafe_hours.py`).
- [x] Given a seat holder's token is gone, then the start ping still reaches the others, counts only them, and forgets that token; a payload or quota error never wipes tokens (`backend/tests/test_cafe_hours.py`).

### Open Questions
- None.

---

## [CAFE-04] Home Long Table Banner & Calm Notifications Nudge
**Priority:** Medium  
**Status:** `Implemented`

### Description
As someone who keeps notifications off, I still want to notice The Long Table, and to be asked about notifications at the right moment without being nagged.

### Business Rules & Constraints
- The Home card turns into a warm highlighted banner from 60 minutes before the table starts until it ends.
- Inside the card, a small banner offers to turn notifications on, only while the phone blocks the app's notifications: hidden for a week after "Not now", gone for good after 3 "Not now"s, and shown again right after saving a seat (the moment it matters). The snooze is stored on the phone only.
- "Turn on" asks for the Android 13+ permission, and opens the app's notification settings only when Android skipped its prompt (answered in under 600 ms). Older Android opens the settings directly.
- Settings has its own, always-on banner (`[NOTIF-01]`).

### Acceptance Criteria
- [x] Highlight starts an hour before and the seat button hides while the table is on (`CafeHoursTest`).
- [x] The nudge shows only while notifications are off, snoozes for a week, stops after 3 dismissals, and returns after saving a seat.
- [ ] On a real phone with notifications off, the nudge appears and "Turn on" leads to the prompt or settings (manual check pending).

### Open Questions
- None.

## [CAFE-05] The Long Table Name & Direct Seat Lines
**Priority:** High  
**Status:** `Implemented`

### Description
As someone new, I want the daily café hour to feel like an invitation with real people behind it, so I don't ignore it like any other reminder.

### Business Rules & Constraints
- User-facing name everywhere (Home card, room line, Settings, Android channel name, pushes, privacy policy): **The Long Table**, translated per the naming rule above.
- A seat line replaces the bare seat count. Small numbers become an invitation, never "0 seats":

  | When | Seats | Mine? | Line |
  |---|---|---|---|
  | before | 0 | – | `"Nobody at the table yet. Be the first to pull up a chair."` |
  | before | 1 | yes | `"You're first at the table. We'll keep your chair warm."` |
  | before | 1 | no | `"1 person is coming. Don't let them sit alone."` |
  | before | N ≥ 2 | yes | `"You and N−1 others are coming."` |
  | before | N ≥ 2 | no | `"N people are coming. Join them?"` |
  | during | 0 in the room | – | `"The table is set until 22:00. Be the first to sit down."` |
  | during | N in the room | – | `"N people at the table now · until 22:00"` |

  "Before" is both the calm and the highlighted state; "during" counts people in the room, not seats. While the table is on, the separate "people in the café" line is hidden (the seat line says it).
- Every count goes through Android plurals in all 6 languages; the copy is gender-neutral where the language allows.
- **"+N since you saved"** chip: the phone remembers how many chairs were saved right after it saved its own (on this phone only, per hour). While my chair is saved, new chairs since then show as a chip; it never goes negative and is forgotten when I give the chair up or the hour changes.

### Acceptance Criteria
- [x] Every row of the table, mine and not mine, before (calm and highlighted) and during (`LongTableTest`; breaking the one-seat rule on purpose makes it fail).
- [x] The chip counts only new chairs for my hour, never negative, and disappears after giving the chair up (`LongTableTest`).
- [x] Every new string exists in all 6 languages with the same placeholders and escaped apostrophes (`LongTableTest`).
- [ ] On two phones, one pulls up a chair: it reads "You're first at the table…", the other "1 person is coming…" within 15 s (manual check pending).

### Open Questions
- None.

---

## [CAFE-06] 3× Leaves at The Long Table
**Priority:** High  
**Status:** `Implemented`

### Description
As someone deciding whether to come, I want a real reason to focus at the shared time, so the hour is worth planning around.

### Business Rules & Constraints
- Focus minutes inside a Long Table hour earn `CAFE_LEAF_MULTIPLIER` (default `3`, 1–10) Leaves instead of 1. Task Leaves are unchanged.
- Worked out on the server when a session is finalized (`finalize_session`), from verified minutes only (`[ECON-01]`): the session's verified minutes are spread evenly over its wall-clock time, and the share that fell inside an hour is "at the table". It never pays more than the verified minutes, including after the 12-hour cap; sessions across midnight or two hours count each part.
- Bonus = minutes at the table × (multiplier − 1). It is part of `earned_leaves` and also stored as `focus_sessions.cafe_bonus_leaves` (added on boot to existing databases, default 0).
- Session responses (`POST …/finish` and `GET /api/sessions/{id}`) return `cafe_bonus_leaves`. The summary shows `"Long Table bonus · +N Leaves"`.
- The Home card shows a `"3× Leaves"` chip all day (from `leaf_multiplier` in the status); hidden when the multiplier is 1.

### Acceptance Criteria
- [x] Inside, partly inside, after closing, before, a whole hour inside a longer session, offline time, across midnight, two hours, the 12-hour cap, an abandoned session with no verified time, and the multiplier read from config (`backend/tests/test_long_table_rewards.py`; removing the multiplier on purpose makes 5 tests fail).
- [x] Unrelated backend tests pin the multiplier to 1, so a test run across 18:00 UTC never changes their Leaves (`backend/tests/conftest.py`).
- [x] The app parses the bonus, and an older server without it reads as no bonus (`LongTableTest`).
- [ ] Focusing through the start of a table shows the bonus on the summary (manual check pending).

### Open Questions
- Is 3× too generous for the economy? It is one config value.

---

## [CAFE-07] Long Table Stamp Card
**Priority:** Medium  
**Status:** `Implemented`

### Description
As a regular, I want my visits to add up to something, without a streak that punishes a missed day.

### Business Rules & Constraints
- At least `CAFE_STAMP_MINUTES` (default `15`, at most the hour's length) of verified focus inside one Long Table hour earns that hour's stamp. One stamp per hour, however many sessions.
- Stored as `cafe_stamps(user_id, hour_start)`; the composite primary key is the never-twice guard. Granted right after the session's Leaves are committed, in its own transaction with its card reward; the losing insert of a race is rolled back whole. A stamp problem never fails finishing the session.
- A card holds `CAFE_STAMPS_PER_CARD` (default `10`) stamps. The **first full card** unlocks the **"The Long Table"** theme (warm wood and amber); every later card gives `CAFE_CARD_LEAVES` (default `500`) Leaves. Then a fresh card starts. Missing a day costs nothing.
- The Long Table theme is `reward_only` (`items.reward_only`, added on boot): `GET /api/shop/items` lists it only to its owner, `POST /api/shop/buy` refuses it with `403`, and once earned it equips like any owned theme.
- `GET /api/cafe/status` returns the caller's own `stamps_on_card` and `stamps_per_card`, and `stamp_minutes`. Session responses return `stamp_earned`, `stamps_on_card`, `stamps_per_card`, `card_reward` (`"theme"`, `"leaves"` or null) and `card_reward_leaves`; a card this session filled shows as full (`10/10`), not as the fresh card.
- Home shows a row of cups, filled for stamps on the card, with `"4/10 stamps · 15 min at the table earns one"`, and **what the full card gives, before it is earned**, so people know what they collect for: `"Fill the card to unlock The Long Table theme"` next to a small tile painted in the theme's real colours (background, primary bar, card, accents); once the theme is owned, `"Fill the card: +500 Leaves"`.
- `GET /api/cafe/status` also returns `next_card_reward` (`"theme"` or `"leaves"`), `card_leaves`, and `reward_theme_palette` (the theme's colours, only while the theme is next). Promise and grant use one rule (`next_card_reward` in `services/long_table.py`), so the card never promises something else than it gives. The summary shows `"Stamp collected · 4/10"`, or `"Card complete! The Long Table theme is yours."` / `"Card complete! +500 Leaves"`.
- Stamps are the user's own data: nobody else sees them. Kept while the account exists; deleted with it (`[AUTH-07]`, step 7).

### Acceptance Criteria
- [x] 14 minutes give no stamp, 15 give one; two sessions in one hour give one; 8 racing finalizes in one hour give one (`backend/tests/test_long_table_rewards.py`; removing the key on purpose makes these fail).
- [x] The first full card unlocks the theme once; later cards give Leaves; the status shows only the caller's card.
- [x] A new person's status shows the theme and its colours before the first stamp, half-way through, and switches to Leaves once the theme is earned (`backend/tests/test_long_table_rewards.py`); the app parses it, and an older server shows no preview (`LongTableTest`).
- [x] The theme is hidden and refused by the shop until earned, then listed as owned and usable.
- [x] An invalid `CAFE_*` reward value refuses to boot; an existing database gets the new columns on boot.
- [x] Deleting the account deletes its stamps.
- [x] The app maps bonus, stamp and card rewards to summary lines, and an older server to none (`LongTableTest`).
- [ ] Given a fresh account, then Home shows `"0/10 stamps"` and `"Fill the card to unlock The Long Table theme"` with the colour tile (`[E2E-12]`, automated; first emulator run pending). Superseded by `[CAFE-08]`: `[E2E-12]` now checks the compact card and the details sheet instead.

### Open Questions
- A locked "N/10 stamps" card for the theme on the Themes tab too, once the Themes tab and this branch are both merged (the Home card already previews it). Moved to the backlog by `[CAFE-08]`, which puts the reward in the details sheet.

---

## [CAFE-08] Shared Focus Hour: Compact Home Card, Details Sheet & Rename
**Priority:** High  
**Status:** `Implemented` (2.2.0, `versionCode 12`)

### Description
As someone opening the app, I want Start Focus to be the first thing I see, and the daily shared hour to read as a short, honest invitation that anyone can take up, with the details one tap away.

2.1.0's Home card stacks up to nine blocks (people now, title and countdown, seat line, chips, stamp cups, reward preview, seat button, notifications nudge), about 450dp, and pushes Start Focus below the fold on a normal phone all day. The name "The Long Table" and lines like "Pull up a chair" read as a metaphor, not as an invitation. Mockups: the "Shared focus hour on Home" artifact (claude.ai) shared with this spec.

When this ships, it replaces the Home card rules of `[CAFE-01]`, the seat button and "people in the café" line of `[CAFE-02]`, the card layout and nudge placement of `[CAFE-04]`, the seat lines and "+N since you saved" chip of `[CAFE-05]`, and the stamp cups and reward preview on Home of `[CAFE-07]`. Server rules, pushes (apart from their wording), Leaves and stamps are unchanged.

### Business Rules & Constraints

**Name**
- People read **"Shared focus hour"** everywhere "The Long Table" named the event: Home card, details sheet, room line, pushes, Settings > Notifications ("Shared focus hour reminders"), the Android channel name (id `cafe_hours_channel` unchanged, so muted channels stay muted) and the privacy policy.
- Proposed translations, to be checked by a native speaker: `tr` Ortak odak saati, `de` Gemeinsame Fokusstunde, `es` Hora de enfoque compartida, `fr` Heure de concentration partagée, `it` Ora di concentrazione condivisa.
- The reward theme keeps its name **"The Long Table"**: it is a theme, and a cozy name suits it.
- Code, API paths and tables keep `cafe`.

**Honesty rule**
- Copy never claims that everyone takes part. It says what is true: the hour is open to anyone, and counts are real people who said they'll come or are focusing now. No "we all", "join us" or group-voice copy.

**Home card (compact)**

| State | Line 1 | Line 2 | Row |
|---|---|---|---|
| Later (more than 60 min away) | `"Shared focus hour · tonight at 21:00"` (or `"…tomorrow at 21:00"`) and `›` | People line (below) | `3× Leaves` chip, `☕ 4/10` chip, **I'll be there** button at the right |
| Soon (last 60 min, warm highlight from `[CAFE-04]`) | `"Shared focus hour · starts in 25 min"` and `›` | People line | Same chips; the button at the right |
| On (during the hour) | `"Shared focus hour · on now, until 22:00"` and `›` | Up to 4 initials of people in the room, then `+N`, and `"5 focusing now"` | `3× Leaves` and `☕ 4/10` chips; no button |

- **People line** (before the hour):
  - Others said they'll come, I didn't: `"4 people said they'll be there"` / `"1 person said they'll be there"`.
  - I said I'll come and others did too: `"You and 3 others said you'll be there"`.
  - Nobody, or only me: the reward line `"3× Leaves between 21:00 and 22:00!"`. With a multiplier of 1 the line is hidden.
- **On, nobody in the room yet:** line 2 is `"3× Leaves until 22:00!"` (hidden with a multiplier of 1).
- **Button:** `"I'll be there"`; once saved, an outlined `"✓ You'll be there"`. Tapping it again gives the place up (same server calls as `[CAFE-02]`). Hidden while the hour is on.
- **Chips:**
  - `3× Leaves` shows in every state while the multiplier is above 1.
  - `☕ N/10` shows the caller's stamps on the card.
  - "+N since you saved" is removed, together with the count the phone kept for it.
- **New person** (0 stamps, theme is the next reward): one extra line, `"Fill the card to unlock a special theme ›"`, which opens the details sheet.
- **Notifications nudge:** on the card only right after "I'll be there" while the phone blocks the app's notifications, as one line: `"🔔 Get a reminder 15 min before · Turn on · ✕"`. Otherwise it is in the details sheet. Snooze and dismissal rules of `[CAFE-04]` are unchanged; ✕ counts as "Not now".
- **Times** follow the phone's time zone and 12/24-hour setting, as in `[CAFE-01]`.

**Initials during the hour**
- The card shows the initials of up to 4 people who are in the room now, the same people anyone opening the room would see. People the caller blocked, or who blocked the caller, are never shown (`[SAFE-01]`, `[SAFE-02]`).
- Needs `GET /api/cafe/status` to return `faces`: up to 4 entries of initials (and a colour seed, no user id or name) of people in the room, after block filtering. Older servers send none, and the card then shows only the count.

**Start Focus and the ring**
- The ring stays plain in every state: no countdown arc or text inside it.
- Soon: the prompt under the ring reads `"Start now, or at 21:00 with the others."`.
- On: the button reads `"Start focusing"` and the prompt `"Every minute until 22:00 earns 3× Leaves."` (with a multiplier of 1: the usual prompt).

**Details sheet** (tap anywhere on the card; a Material bottom sheet)
1. Title `"Shared focus hour"`.
2. `"One hour every day when people on Cozy Doubling focus at the same time. Anyone can drop in."`
3. The same moment in two other cities: `"21:00 for you · 20:00 in Berlin · 15:00 in New York"`. Worked out from the phone's time zone setting only, never from location: no location permission is asked. The two cities come from a fixed list of well-known cities (for example London, Berlin, Istanbul, New York, Los Angeles, Tokyo); the app picks two whose local time differs from the phone's and from each other.
4. **Who's coming:** the people line as on the card, or the initials and count during the hour.
5. **Why come:**
   - `"Every focus minute during the hour earns 3× Leaves."`
   - `"Focus 15 min in an hour to collect a stamp."` with the 10 cups and `"4/10"`
   - the reward: the theme tile and `"Fill the card to unlock a special theme"`, or `"Fill the card: +500 Leaves"` once the theme is owned.
6. The notifications nudge (rules of `[CAFE-04]`).
7. The I'll be there / ✓ You'll be there button (hidden while the hour is on).

All existing test tags keep their meaning and move with their content: `cafe_seat_line`, `cafe_stamp_row`, `cafe_card_reward`, `cafe_card_reward_tile`, `cafe_notification_nudge` in the sheet; `cafe_home_card`, `cafe_leaves_chip`, `cafe_seat_button` on the card. New: `cafe_details_sheet`, `cafe_stamp_chip`, `cafe_faces`.

**Wording of other places**
- Room line: `"Next shared focus hour at 21:00 · in 2h 15m · 3× Leaves"` / `"Shared focus hour now · until 22:00 · 3× Leaves"`.
- Pushes (`[CAFE-03]`, rules unchanged): `"Shared focus hour starts in 15 minutes"` / `"3× Leaves for every focus minute during the hour."`, and `"Shared focus hour has started"` / `"Drop in when you're ready. 3× Leaves until 22:00."`. With a multiplier of 1 the second sentences are `"Anyone can drop in."` / `"Drop in when you're ready."`.
- First session summary of a new account: one line, `"Every day at 21:00 there's a shared focus hour. Anyone can drop in."`

**Layout**
- No fixed heights on anything holding text; the card grows with the font scale and Home scrolls, as it already does. The app caps the font scale at 125% ([UI-01]); the card is still checked at 200%, so it holds if that cap is ever raised.
- Chips and the button never overflow (long languages, large fonts, small phones): when chips and button fit on one line, the chips sit at the left and the button at the right; otherwise the chips wrap in a `FlowRow` and the button spans the card's width under them. The button never floats alone at the right of its own line.
- With a compact window height (Material window size class, e.g. a phone in landscape) the card always uses the Later layout without the people line, even while highlighted.
- Every tap target is at least 48×48dp, including the button and the nudge's ✕.
- All copy in the 6 app languages, through plurals for every count; French uses "vous".

### Acceptance Criteria
- [x] On a 360×640dp phone at 100% font, Start Focus is fully visible without scrolling in Later, Soon and On, with the nudge showing, and "I'll be there" keeps its label on one line (`SharedFocusHourLayoutTest.startFocusIsFullyVisibleWithoutScrollingOnA360x640PhoneInEveryState`; passes on an emulator, 2026-12-03).
- [x] At 200% font, in landscape and in German, no text in the card is cut off, overlaps or sticks out of the card, and Start Focus is reachable by scrolling (`SharedFocusHourLayoutTest`; passes on an emulator, 2026-12-03; screenshots checked by eye).
- [x] Every row of the people line: others only (1 and N), me and others, only me, nobody, nobody with a multiplier of 1 (`SharedFocusHourTest.peopleLineBeforeTheHourHasARowForEveryCase`, `peopleLineDuringTheHourCountsPeopleInTheRoom`).
- [x] During the hour the card shows at most 4 initials and `+N`; a blocked person (either direction) is never among them (`backend/tests/test_cafe_hours.py::test_faces_*`; removing the block filter on purpose makes them fail); an older server without `faces` shows the count only (`LongTableTest.statusParsesFacesAndOlderServersShowTheCountOnly`, `SharedFocusHourTest.duringTheHourAtMostFourInitialsThenPlusN`).
- [x] The cities in the sheet follow the phone's time zone setting (Istanbul phone: no Istanbul; New York phone: no New York), and the app never asks for location (`CafeHoursTest.citiesFollowThePhonesTimeZoneSetting`, `theAppNeverAsksForLocation`).
- [x] Tapping the card opens the sheet with the description, cities, people line, 10 cups, reward and nudge; "I'll be there" in the sheet and on the card change the same seat (`[E2E-12]`, passes on an emulator, 2026-12-03; both buttons call the same `CafeViewModel.onToggleSeat`). The E2E runs with notifications allowed, so it checks the nudge stays hidden; the sheet's nudge itself is covered by the placement tests and was seen in the sheet screenshots.
- [x] The nudge is on the card only right after "I'll be there" with notifications off; ✕ snoozes it like "Not now" (`SharedFocusHourTest.nudgeIsOnTheCardOnlyRightAfterIllBeThereWithNotificationsOff`). Seeing it on a real phone with notifications off is a manual check (pending).
- [x] "+N since you saved" and its stored count are gone; no string, test or preference refers to them (`LongTableTest.theRemovedSinceYouSavedChipLeavesNoTrace`; 2.1.0's preferences file is deleted on start).
- [x] "The Long Table" no longer names the event in any language (strings, pushes, Settings, channel name, privacy policy), and still names the reward theme (`LongTableTest.everyLanguageHasTheLongTableStringsWithTheSamePlaceholders`; backend `test_message_wording*`; `docs/privacy-policy.html`).
- [x] `[E2E-12]` finds every element in its new place (card or sheet) and passes (emulator, 2026-12-03; 4 runs in a row).

### Implementation Notes
- **Line 1 before the hour:** `"…tonight at 21:00"` when the hour starts at 17:00 or later on the phone's today, `"…today at 09:00"` for an earlier hour today, `"…tomorrow at 21:00"` otherwise, so a Tokyo phone never reads "tonight at 03:00".
- **Pushes:** the opening push carries `hour_end_ms`, so the app says `"3× Leaves until 22:00."` in the phone's own time zone. The server does not know that time zone, so its English fallback names no clock time: `"Drop in when you're ready. 3× Leaves for every focus minute during the hour."` An older server without `hour_end_ms` gets the same wording from the app. The heads-up title goes through plurals.
- **`faces`** is sent only while the hour is on (empty otherwise): initials (at most two letters, `"?"` for an empty name) and a colour seed `0..7` from a hash of the user id. The caller never sees their own face; the server checks blocks in the database and in the room's own block sets.
- **Nudge copy:** the sheet uses the same one-line nudge as the card (`"🔔 Get a reminder 15 min before · Turn on · ✕"`); ✕ reads "Not now" to screen readers. It wraps under the text when a long language or large font needs it.
- **First session:** session responses carry `first_session` (no earlier finished session for the account); the summary then shows the invite line with the next hour's local time. Older servers leave it out and the line is not shown.
- **Compact height:** the window height under 480dp (Material's compact height class) keeps line 1 and the chip row; the people line and the reward hint are left out.
- **Test tags added beyond the list above:** `cafe_title`, `cafe_people_line` (the card's line 2), `cafe_reward_hint`, `cafe_card_nudge` (the card's one-line nudge), `cafe_cit- **Button and chips:** `ChipsAndButton` in `CafeUi.kt` picks one of two arrangements from one-line widths: one row (chips left, button right, both centred) or stacked (chips, then a full-width button with a centred label). A `FlowRow` with a weighted button was tried first and left "✓ You'll be there" floating alone at the right of its own line. The card's button is a compact filled button (outlined with the card's text colour once saved), with a 48dp tap target that the layout test checks. Chips have 8dp sides so Later fits on one line at 360dp. Clock times use non-breaking spaces, so "PM" never wraps alone.ater fits on one line at 360dp. Clock times use non-breaking spaces, so "PM" never wraps alone. The outlined "✓ You'll be there" uses the card's text colour, readable on the warm highlight.
- **Checking for cut-off text:** `TextLayoutResult.hasVisualOverflow` reports every text narrower than its parent as overflowing (the paragraph is laid out at the full width, then the box shrinks), so `SharedFocusHourLayoutTest` checks ellipsized lines, height overflow, glyphs wider than the box, and text outside the card, using unclipped bounds because Home may be scrolled.
- **Retired data:** 2.1.0's `cozy_long_table_seat` preferences file (the "+N since you saved" count) is deleted when the app starts.
- **Translations** are proposals for a native speaker to check, including the city names and the renamed Settings, channel and banner texts (`"A heads-up before the shared focus hour starts"`).

### Open Questions
- None.

---
---

# Epic: Notifications

**Goal:** Let people choose what the app may send them, in one obvious place, and make it plain when the phone itself blocks notifications.  
**Scope:**
- Server-side notification preferences
- Settings Notifications section
- Always-on "notifications off" banner in Settings

---

## [NOTIF-01] Settings Notifications Section & Always-On "Notifications Off" Banner
**Priority:** High  
**Status:** `Implemented`

### Description
As a user, I want one place in Settings to see whether notifications reach me and to choose which ones I get.

### Business Rules & Constraints
- **Settings > Notifications** sits above Focus & Safety and contains, in order:
  1. A banner, shown every time Settings is open while the phone blocks the app's notifications (no snooze, no dismissal count): `"Notifications are off for Cozy Doubling. Turn them on for a heads-up before the shared focus hour starts and to know when a friend sits down."` with **Turn on** (same permission flow as `[CAFE-04]`).
  2. **Shared focus hour reminders** switch (`[CAFE-03]`; "Long Table reminders" in 2.1.0, renamed by `[CAFE-08]`).
  3. **Friend activity** switch (`[SOC-07]`).
  4. **Phone notification settings** row, opening Android's settings for the app (sound, vibration, and the `"Shared focus hour"` (2.1.0: `"The Long Table"`), `"Friend Activity"` and `"Friend requests"` channels).
- The phone's own setting is re-checked every time the app resumes, so coming back from Android settings updates the banner at once.
- Both switches are stored on the server: `GET /api/profile/notification-preferences` → `{cafe_reminders, friend_activity}`; `PATCH` changes only the fields sent (an empty body is `422`). Both default to on.
- A switch moves at once while saving and falls back to the server's last answer if saving fails. Preferences are forgotten on sign-out, so the next account never sees the last one's.
- The shared focus hour nudge keeps its own calmer rules (`[CAFE-04]`); Home also has a quiet, always-on line while notifications are off (`[NOTIF-02]`).

### Acceptance Criteria
- [x] Defaults are on; `PATCH` changes only the switch sent; an empty or wrong body is rejected; sign-in is required (`backend/tests/test_notification_preferences.py`).
- [x] An existing database gets both columns on boot, keeping a café choice made before (`backend/tests/test_notification_preferences.py`).
- [x] The Settings banner shows whenever notifications are off, even after Home gave up (`NotificationSettingsTest`).
- [x] A pending tap wins over the last server answer and is cleared only by its own save.
- [x] The app sends only the changed switch, keeps the last answer on failure, and forgets it on sign-out.
- [x] Given notifications are allowed, then no banner shows and both switches round-trip to the server (`[E2E-12]`, passes on an emulator, 2026-12-03).
- [ ] On a real phone with notifications off, the banner shows each time Settings opens and disappears after Turn on (manual check pending).

### Open Questions
- None.

---

## [NOTIF-02] Quiet "Notifications Are Off" Line on Home
**Priority:** Medium
**Status:** `Implemented` (2.2.0)

### Description
As someone whose notifications are off, I want Home to quietly remind me, so I can turn them on when I'm ready, without it pulling attention from Start Focus.

### Business Rules & Constraints
- One muted line at the very bottom of Home, under the prompt: a small bell-off icon, `"Hear when the focus hour starts or a friend joins"` (what turning them on gets you) and a **Turn on** text button (the same permission flow as `[CAFE-04]`).
- No background, no card and no ✕. It shows whenever the phone blocks the app's notifications, with no snooze and no dismissal count: "Not now" on the shared focus hour nudge never hides it. It goes away as soon as notifications are on (re-checked on every resume).
- Never two reminders at once: while the card's own nudge shows (right after "I'll be there", `[CAFE-08]`), the line steps aside.
- On short screens it sits below the fold and Home scrolls to it; Start Focus never moves for it. "Turn on" moves under the text when a long language or a large font needs it, and keeps a 48dp tap target.
- Translations: `tr` Odak saati başlayınca ya da bir arkadaşın katılınca haber al, `de` Erfahre, wann die Fokusstunde beginnt oder ein Freund dazukommt, `es` Entérate cuando empiece la hora de enfoque o llegue un amigo, `fr` Sachez quand l'heure de concentration commence ou qu'un ami arrive, `it` Sappi quando inizia l'ora di concentrazione o arriva un amico. "Turn on" reuses the nudge's string.
- Test tag: `home_notifications_off`.

### Acceptance Criteria
- [x] The line shows while notifications are off, even after 3 "Not now"s; never while they are on; never next to the card's nudge (`SharedFocusHourTest.homeNotificationsOffLineStaysWhileOffButNeverNextToTheCardNudge`).
- [x] On a 360×640dp phone the line sits under the prompt and Start Focus stays fully visible without scrolling in Later, Soon and On; in German at 200% font the line is whole and "Turn on" keeps a 48dp tap target (`SharedFocusHourLayoutTest`; passes on an emulator, 2026-12-03; screenshot checked by eye).
- [ ] On a real phone with notifications off, the line shows and "Turn on" leads to the prompt or settings (manual check pending).
