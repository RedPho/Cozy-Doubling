# Cozy Doubling — System Architecture & Technical Inventory

> **Purpose:** Living architectural inventory of the Cozy Doubling native Android client, independent FastAPI backend, database schema, WebSocket channels, and automated test pyramid.

---

## 1. Repository & Clean Architecture Overview

Cozy Doubling is structured as two decoupled codebases in one monorepo:

- **`android/`** — Native Android app (Kotlin, Jetpack Compose, Material 3, Coroutines/Flow).
- **`backend/`** — Independent Python FastAPI service (SQLAlchemy ORM, SQLite/PostgreSQL, JWT/Bcrypt auth, native WebSockets).
- **`scripts/`** — Automation scripts (including `run_e2e.py` for 1-device and real 2-device Android + Backend E2E execution).
- **`specs/`** — Product epics (`epics.md`), prioritized product backlog (`01_product_backlog.md`), E2E test tickets (`02_e2e_test_tickets.md`), and this technical inventory (`00_inventory.md`).

### Clean Architecture Boundary (Enforced Automatically)
`ArchitectureBoundaryTest.kt` enforces strict separation on every Android unit test run:
- `features/**`, `core/**` (except `core/di/`), and `ui/**` **must never** import `com.grepho.cozydoubling.data.*`, `okhttp3.*`, or wire-protocol annotations (`@SerialName`).
- All HTTP/WebSocket transport and wire DTO mapping (`RemoteModels.kt`, `ApiClient.kt`, `Remote*Repository.kt`) live exclusively in `android/app/src/main/java/com/grepho/cozydoubling/data/remote/`.
- All ViewModels depend only on domain repository interfaces injected via `ServiceLocator` (`DefaultAppContainer` in production, `FakeAppContainer` in unit tests).

---

## 2. Android Client Module Breakdown

| Domain | Screens / Components | ViewModel / Manager | Domain Repository Interface | Remote Implementation |
|---|---|---|---|---|
| **Auth** | `LoginPage.kt`, `AppNavHost.kt` | `LoginViewModel` | `core/auth/AuthRepository` | `RemoteAuthRepository` |
| **Profile** | `HomePage.kt`, `CozyTopBar.kt` | `HomeViewModel` | `core/profile/ProfileRepository` | `RemoteProfileRepository` |
| **Focus Room** | `FocusRoomPage.kt`, `LocalTaskDataSource.kt` | `FocusRoomViewModel` | `features/room/FocusRoomRepository` | `RemoteFocusRoomRepository` |
| **Summary** | `SummaryPage.kt` | `SummaryViewModel` | `FocusRoomRepository` | `RemoteFocusRoomRepository` |
| **Friends** | `FriendsPage.kt` (Oasis tab) | `FriendsViewModel` | `features/friends/FriendsRepository` | `RemoteFriendsRepository` |
| **Themes (shop + theming)** | `ShopPage.kt` (Oasis Themes tab), `CozyDoublingTheme` | `ShopViewModel`, pure `ThemeShelfPresenter` / `ThemeActions` | `core/economy/EconomyRepository`, `ProfileRepository` | `RemoteEconomyRepository` |
| **Billing / Subscriptions** | `ShopPage.kt`, `SettingsPage.kt` | `ShopViewModel`, `SettingsViewModel` | `core/billing/BillingRepository` | `RemoteBillingRepository` |
| **Journey** | `JourneyPage.kt` (Oasis tab) | `JourneyViewModel` | `ProfileRepository` | `RemoteProfileRepository` |
| **Safety** | `FocusRoomPage.kt`, `FriendsPage.kt` | `FocusRoomViewModel`, `FriendsViewModel` | `core/safety/SafetyRepository` | `RemoteSafetyRepository` |
| **Notifications** | `CozyFirebaseMessagingService.kt`, `SettingsPage.kt` (Notifications group), `core/components/NotificationPermission.kt` | `MainActivity`, `SettingsViewModel`, `NotificationNudgePolicy`, `NotificationSettingsPresenter` | `core/notifications/NotificationRepository` (push token + preferences), `NotificationNudgeStore` | `RemoteNotificationRepository`, `SharedPrefsNotificationNudgeStore` |
| **Shared focus hour (café hours; "The Long Table" in 2.1.0)** | `HomePage.kt` (compact `CafeHomeCard`, Start Focus label and prompt), `CafeDetailsSheet` (Material bottom sheet), `FocusRoomPage.kt` (`CafeRoomLine`), `CafeUi.kt`, Summary (`LongTableSummaryRows`, first-session invite) | `CafeViewModel`, `CafePresenter.kt` (`peopleLine`, `nudgePlacement`, `HomeFocus`, `CafeDayWord`, `CafeLayout`, `SharedHourCities`), `CafeClock`, `resolveLongTableSummary` | `core/cafe/CafeRepository` (`CafeStatus.faces`) | `RemoteCafeRepository` |
| **Connectivity** | `ConnectionErrorDialog.kt` | `ConnectionStateManager`, `ConnectivityObserver` | *(Local Android `ConnectivityManager`)* | — |

---

## 3. FastAPI Backend API & WebSocket Surface

### 3.1 REST Endpoints

| Router (`backend/app/routers/`) | Endpoints | Responsibility |
|---|---|---|
| `auth.py` (`/api/auth`) | `POST /register`, `POST /login`, `POST /google`, `GET /me`, `POST /logout`, `DELETE /account` | JWT issuance, Bcrypt hashing, profile & 8-char tag provisioning, 8-step ordered cascade account deletion (`[AUTH-07]`) |
| `profile.py` (`/api/profile`) | `GET ""`, `PATCH ""`, `POST /fcm-token`, `DELETE /fcm-token`, `GET /notification-preferences`, `PATCH /notification-preferences` | Profile read, whitelisted display-name update (non-blank validated), push token registration (with the app's `app_version`) and sign-out clearing, Long Table reminders & friend activity switches (`[NOTIF-01]`) |
| `sessions.py` (`/api/sessions`) | `POST /start`, `POST /{session_id}/finish`, `GET /{session_id}` | Server-timestamped session creation, friend push notification dispatch (respects blocks and the friend activity switch, never muted by café hour, `[ROOM-05]`), single-processing reward calculation (`max(1, duration_min * 1 + tasks * 3)` plus the Long Table bonus, `[CAFE-06]`), stamps right after (`services/long_table.py`, `[CAFE-07]`); finish and get return the bonus and the caller's card |
| `cafe.py` (`/api/cafe`) | `GET /status`, `POST /seat`, `DELETE /seat` | The shared focus hour schedule and live counts (people in the room, "I'll be there" count, never who), `faces` while the hour is on (initials and a colour seed of up to 4 people in the room, blocks filtered both ways, `[CAFE-08]`), idempotent seat save/cancel, Leaves multiplier and the caller's own stamp card with what filling it gives (`next_card_reward`, `reward_theme_palette`) (`[CAFE-01]`, `[CAFE-02]`, `[CAFE-06]`, `[CAFE-07]`). The café push scheduler runs in `main.py` every 30 s (`services/cafe_hours.py`, `[CAFE-03]`). Config: `CAFE_HOURS_UTC`, `CAFE_HOUR_MINUTES`, `CAFE_HEADS_UP_MINUTES`, `CAFE_LEAF_MULTIPLIER` (3), `CAFE_STAMP_MINUTES` (15), `CAFE_STAMPS_PER_CARD` (10), `CAFE_CARD_LEAVES` (500) |
| `friends.py` (`/api/friends`) | `POST /request`, `POST /{sender_id}/accept`, `POST /{sender_id}/reject`, `DELETE /{friend_id}`, `GET ""`, `GET /requests` | Tag lookup (case/`#` normalized), canonical `(user_id_1 < user_id_2)` uniqueness, mutual auto-accept, unfriend, block-filtered friend stories & incoming requests, phone pushes for a new request and an acceptance (`[SOC-09]`) |
| `shop.py` (`/api/shop`) | `GET /items`, `POST /buy` | Seeded catalog with Material 3 palettes (`System Default`, `Peach Blossom`, `Midnight Velvet`, supporter passes), atomic leaf purchase. `reward_only` items (The Long Table theme) are listed only to their owner and refused by `/buy` with `403` (`[CAFE-07]`) |
| `inventory.py` (`/api/inventory`) | `GET ""`, `POST /equip`, `POST /unequip` | Owned + supporter-unlocked themes, ownership-validated equipping, revert to `system_default` |
| `subscriptions.py` (`/api/subscriptions`) | `POST /webhook`, `POST /sync` | Entitlement activation (`INITIAL_PURCHASE`/`RENEWAL`/`RESTORE`/`TRANSFER`) & expiration (`EXPIRATION`/`REVOCATION`) with automatic premium-theme reversion |
| `safety.py` (`/api/safety`) | `POST /block`, `POST /unblock`, `GET /blocks`, `GET /blocked-profiles`, `POST /report` | Idempotent blocking/unblocking, real-time WebSocket notifications to both users, room separation, conduct violation reporting |

### 3.2 Real-Time WebSockets (`backend/app/main.py` & `websockets/`)

| Endpoint | Manager | Protocol Events |
|---|---|---|
| `WS /ws/room?token=&presence_key=&name=` | `FocusRoomManager` | `presence_state`, `presence_update`, `presence_leave`, `ping`/`pong`; enforces `ROOM_CAPACITY_LIMIT`, 25s keepalive, bidirectional block filtering, and immediate removal on block |
| `WS /ws/safety?token=` | `SafetyManager` | `block_added`, `block_removed`, `ping`/`pong`; pushes live block updates to both blocker and blocked user |

### 3.3 Core Database Tables (`backend/app/models/`)

| Table | Key Columns & Constraints |
|---|---|
| `users` | `id` (PK), `email` (unique, normalized lowercase), `hashed_password` (nullable for Google) |
| `profiles` | `id` (PK/FK `users.id`), `display_name`, `player_tag` (unique 8-char charset `23456789ABCDEFGHJKLMNPQRSTUVWXYZ`), `equipped_theme_id`, `leaves`, `total_minutes_focused`, `is_supporter`, `fcm_token`, `fcm_app_version` (versionCode of the app that sent the token; null for 2.0.0, which never gets Long Table pushes), `cafe_push_enabled` (default `true`), `friend_push_enabled` (default `true`), `created_at`. New columns are added to existing databases on boot by `ensure_schema_migrations` |
| `focus_sessions` | `id` (PK), `user_id`, `start_time`, `end_time`, `duration_minutes`, `tasks_completed`, `earned_leaves` (includes `cafe_bonus_leaves`), `last_task_text`, `is_processed`, `cafe_bonus_leaves`, `cafe_stamps_earned`, `cafe_card_reward` (`[CAFE-06]`, `[CAFE-07]`) |
| `friendships` | Composite PK `(user_id_1, user_id_2)` with canonical `user_id_1 < user_id_2`, `requester_id`, `status` (`pending`/`accepted`), `accepted_at` |
| `item_categories`, `items`, `theme_details`, `user_inventory` | Seeded catalog + 18-token Material 3 palette + per-user owned items. `items.reward_only` marks themes that are earned, never sold |
| `user_blocks`, `user_reports` | Bidirectional block filtering + conduct violation audit trail |
| `cafe_seats` | Composite PK `(user_id, hour_start)`, `user_id` FK `users.id` `ON DELETE CASCADE`, `created_at`; deleted a day after the hour (`[CAFE-02]`) |
| `cafe_pushes` | Composite PK `(hour_start, kind)` claimed **before** sending so each push goes out at most once, `claimed_at`, `recipients` (`[CAFE-03]`) |
| `cafe_stamps` | Composite PK `(user_id, hour_start)`, one stamp per shared focus hour, `user_id` FK `users.id` `ON DELETE CASCADE`, `created_at`; kept for the account's life, deleted with it (`[CAFE-07]`) |

---

## 4. Automated Verification Pyramid

| Layer | Command | Coverage |
|---|---|---|
| **Backend API & Live WebSocket** | `python backend/run_tests.py` | 189 tests (December 2026) covering auth, profile, push token app version, notification preferences, sessions, friends (with the codes the app translates, and adding a friend from the room by user id), friend request pushes, shop, inventory, subscriptions, safety, the shared focus hour (schedule, seats, `faces` with block filtering, never-twice pushes only to apps that have it, 3× Leaves, stamp card, first-session flag), migrations, and live Uvicorn WebSocket concurrency/pool checks |
| **Android Unit & Architecture** | `cd android && ./gradlew testDebugUnitTest` | 139 tests (December 2026, all passing on 2026-12-03): ViewModel and presenter logic (including the Themes tab `ThemeShelfTest`), connection page recovery (`ConnectionRecoveryTest`, [AUTH-09]), "Add friend" in the focus room (`RoomAddFriendTest`, [SOC-10]), café clock and nudge policy, the shared focus hour's people line, faces, nudge placement, cities from the time zone, Start Focus prompt and summary (`SharedFocusHourTest`, `LongTableTest`, `CafeHoursTest`, [CAFE-08]), string parity across 6 languages (`StringResourcesTest`, [UI-02]), no hard-coded English and pages that scroll on short screens (`PhoneLanguageAndSmallScreenTest`, [UI-02]), push parsing, the server's session times for friends' "2 hours ago" (`RemoteRepositoriesTest`, [SOC-04]), repository integration, and `ArchitectureBoundaryTest` clean-architecture guard |
| **Full-Stack 1- & 2-Device E2E** | `python scripts/run_e2e.py` | 12 suites/scenarios (5 single-device + 7 real 2-emulator concurrent pairs) against live FastAPI backend ([docs/e2e_testing_guide.md](../docs/e2e_testing_guide.md)) |

---

## 5. Known Gaps Tracked in Backlog
- **2.2.0 not released yet:** the code is on `main` (`versionCode 12`), but the live server still runs 2.1 (status and steps: [03_play_release_readiness.md](03_play_release_readiness.md)).
- **Supabase shutdown (`[AUTH-12]`):** 1.1.0 accounts were imported for 2.0.0; delete the Supabase project a few weeks after release ([04 §4](04_release_machine_inventory.md)).
- **Password reset (`[AUTH-10]`):** no "Forgot password?" flow yet.
- **Targeted invites (`[SOC-08]`):** friend pushes are broadcast on session start only.
- **Server text outside friend requests (`[UI-02]`):** other API errors (sign-in, shop, safety) still carry English `detail` only, and sign-in can show that English text. Friends, Settings and Shop show their own translated messages instead.
- **Device runs:** `[E2E-12]`, `SmallScreenLayoutTest` (`[UI-02]`), `OasisTabsLayoutTest` (`[UI-02]`: the Friends badge beside its label in 6 languages at 360dp), `TopBarLayoutTest` (`[UI-01]`: the app name on one line, clear of the Leaves pill, at 360dp and 125% font) and `SharedFocusHourLayoutTest` (`[CAFE-08]`: 360×640dp, 200% font, landscape, German; `[NOTIF-02]`: the Home notifications line) pass on an emulator (2026-12-03). The notifications-off banners in `[CAFE-04]`, `[NOTIF-01]` and `[NOTIF-02]` still need a manual check on a phone.
- Every other `Planned` story is listed in [epics.md](epics.md).
