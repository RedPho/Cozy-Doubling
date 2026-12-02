package com.grepho.cozydoubling

import com.grepho.cozydoubling.core.auth.AuthStatus
import com.grepho.cozydoubling.core.notifications.NotificationNudgePolicy
import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import com.grepho.cozydoubling.core.notifications.NotificationPreferences
import com.grepho.cozydoubling.data.fake.FakeAuthRepository
import com.grepho.cozydoubling.data.fake.FakeNotificationRepository
import com.grepho.cozydoubling.data.remote.ApiClient
import com.grepho.cozydoubling.data.remote.RemoteNotificationRepository
import com.grepho.cozydoubling.features.settings.NotificationSettingsPresenter
import com.grepho.cozydoubling.features.settings.NotificationSettingsUi
import com.grepho.cozydoubling.features.settings.PendingNotificationChanges
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [NOTIF-01] Settings > Notifications, [SOC-07] friend activity switch. */
class NotificationSettingsTest {

    // ── Banner policy ──────────────────────────────────────────────────────

    @Test
    fun settingsBannerAlwaysShowsWhileNotificationsAreOff() {
        assertTrue(NotificationNudgePolicy.shouldShowInSettings(notificationsEnabled = false))
        assertFalse(NotificationNudgePolicy.shouldShowInSettings(notificationsEnabled = true))

        // Home has given up after three "Not now"s, Settings still shows it.
        val thrice = NotificationNudgeState(dismissCount = 3, lastDismissedAtMs = 1L)
        assertFalse(NotificationNudgePolicy.shouldShow(false, thrice, 2L))
        assertTrue(NotificationNudgePolicy.shouldShowInSettings(false))
    }

    // ── Presenter ──────────────────────────────────────────────────────────

    @Test
    fun presenterUsesServerDefaultsUntilItAnswers() {
        assertEquals(
            NotificationSettingsUi(showOffBanner = false, cafeReminders = true, friendActivity = true),
            NotificationSettingsPresenter.present(true, null, PendingNotificationChanges())
        )
        assertEquals(
            NotificationSettingsUi(showOffBanner = true, cafeReminders = false, friendActivity = true),
            NotificationSettingsPresenter.present(
                false,
                NotificationPreferences(cafeReminders = false, friendActivity = true),
                PendingNotificationChanges()
            )
        )
    }

    @Test
    fun pendingTapsWinOverTheServersLastAnswer() {
        val saved = NotificationPreferences(cafeReminders = true, friendActivity = true)
        val ui = NotificationSettingsPresenter.present(true, saved, PendingNotificationChanges(friendActivity = false))
        assertEquals(true, ui.cafeReminders)
        assertEquals(false, ui.friendActivity)
    }

    @Test
    fun aFinishedSaveClearsOnlyItsOwnPendingTap() {
        val pending = PendingNotificationChanges(cafeReminders = false, friendActivity = false)
        assertEquals(
            PendingNotificationChanges(cafeReminders = null, friendActivity = false),
            NotificationSettingsPresenter.settled(pending, cafeReminders = false)
        )
        // A newer tap (back on) is waiting, so the older save (off) finishing must not clear it.
        val newer = PendingNotificationChanges(cafeReminders = true)
        assertEquals(newer, NotificationSettingsPresenter.settled(newer, cafeReminders = false))
    }

    // ── Repositories ───────────────────────────────────────────────────────

    @Test
    fun fakeRepositoryChangesOnlyTheSwitchThatWasSent() = runBlocking {
        val repo = FakeNotificationRepository()
        assertNull(repo.preferences.value)
        assertEquals(NotificationPreferences(true, true), repo.refreshPreferences().getOrThrow())
        assertEquals(NotificationPreferences(true, false), repo.updatePreferences(friendActivity = false).getOrThrow())
        assertEquals(NotificationPreferences(false, false), repo.updatePreferences(cafeReminders = false).getOrThrow())
        assertEquals(NotificationPreferences(false, false), repo.preferences.value)
    }

    private class FakeServer(var cafe: Boolean = true, var friend: Boolean = true, var failing: Boolean = false) {
        val calls = mutableListOf<String>()
        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val sent = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() } ?: ""
            calls.add("${request.method} ${request.url.encodedPath} $sent".trim())
            if (failing) {
                return@Interceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(503).message("Unavailable")
                    .body("{\"detail\":\"down\"}".toResponseBody("application/json".toMediaType())).build()
            }
            if (request.method == "PATCH") {
                if (sent.contains("\"cafe_reminders\":false")) cafe = false
                if (sent.contains("\"cafe_reminders\":true")) cafe = true
                if (sent.contains("\"friend_activity\":false")) friend = false
                if (sent.contains("\"friend_activity\":true")) friend = true
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("{\"cafe_reminders\":$cafe,\"friend_activity\":$friend}".toResponseBody("application/json".toMediaType()))
                .build()
        }

        fun apiClient() = ApiClient(
            baseUrl = "http://localhost:8000",
            customOkHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()
        ).also { it.authToken = "jwt" }
    }

    @Test
    fun remoteRepositoryReadsAndSendsOnlyTheChangedSwitch() = runBlocking {
        val server = FakeServer()
        val repo = RemoteNotificationRepository(server.apiClient())

        assertEquals(NotificationPreferences(true, true), repo.refreshPreferences().getOrThrow())
        assertEquals(NotificationPreferences(true, false), repo.updatePreferences(friendActivity = false).getOrThrow())
        assertEquals(NotificationPreferences(false, false), repo.updatePreferences(cafeReminders = false).getOrThrow())
        assertEquals(NotificationPreferences(false, false), repo.preferences.value)
        assertTrue(repo.updatePreferences().isFailure)  // nothing to change, nothing sent

        assertEquals(
            listOf(
                "GET /api/profile/notification-preferences",
                "PATCH /api/profile/notification-preferences {\"friend_activity\":false}",
                "PATCH /api/profile/notification-preferences {\"cafe_reminders\":false}"
            ),
            server.calls
        )
    }

    @Test
    fun remoteRepositorySendsTheAppVersionWithThePushToken() = runBlocking {
        val server = FakeServer()
        RemoteNotificationRepository(server.apiClient(), appVersion = 42).updateToken("tok-phone")
        RemoteNotificationRepository(server.apiClient()).updateToken("tok-phone")

        assertEquals(
            listOf(
                "POST /api/profile/fcm-token {\"fcm_token\":\"tok-phone\",\"app_version\":42}",
                "POST /api/profile/fcm-token {\"fcm_token\":\"tok-phone\",\"app_version\":${BuildConfig.VERSION_CODE}}"
            ),
            server.calls
        )
    }

    @Test
    fun thisAppGetsTheLongTablePushes() {
        // The server sends The Long Table's pushes only to versionCode 11 and newer
        // (LONG_TABLE_MIN_APP_VERSION in backend/app/services/cafe_hours.py): 2.1.0 is the first.
        assertTrue("versionCode ${BuildConfig.VERSION_CODE}", BuildConfig.VERSION_CODE >= 11)
    }

    @Test
    fun remoteRepositoryKeepsTheLastAnswerWhenTheServerFails() = runBlocking {
        val server = FakeServer()
        val repo = RemoteNotificationRepository(server.apiClient())
        repo.refreshPreferences().getOrThrow()

        server.failing = true
        assertTrue(repo.updatePreferences(cafeReminders = false).isFailure)
        assertTrue(repo.refreshPreferences().isFailure)
        assertEquals(NotificationPreferences(true, true), repo.preferences.value)
    }

    @Test
    fun remoteRepositoryLoadsOnSignInAndForgetsOnSignOut() = runBlocking {
        val server = FakeServer(friend = false)
        val auth = FakeAuthRepository(initialStatus = AuthStatus.Authenticated("user_a"))
        val repo = RemoteNotificationRepository(server.apiClient(), auth)

        val loaded = withTimeout(5_000) { repo.preferences.first { it != null } }
        assertEquals(NotificationPreferences(cafeReminders = true, friendActivity = false), loaded)

        auth.signOut()
        // The next account must never see the last account's switches.
        withTimeout(5_000) { repo.preferences.first { it == null } }
        assertNull(repo.preferences.value)
    }
}
