package com.grepho.cozydoubling

import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeDay
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.Countdown
import com.grepho.cozydoubling.core.cafe.NotificationNudgePolicy
import com.grepho.cozydoubling.core.cafe.NotificationNudgeState
import com.grepho.cozydoubling.core.notifications.CafePush
import com.grepho.cozydoubling.core.notifications.CafePushText
import com.grepho.cozydoubling.data.fake.FakeCafeRepository
import com.grepho.cozydoubling.data.remote.ApiClient
import com.grepho.cozydoubling.data.remote.RemoteCafeRepository
import com.grepho.cozydoubling.data.fake.FakeAuthRepository
import com.grepho.cozydoubling.features.cafe.CafePresenter
import com.grepho.cozydoubling.features.cafe.CafeViewModel
import kotlinx.coroutines.runBlocking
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
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class CafeHoursTest {

    private val minute = CafeClock.MINUTE_MS
    private val hour = CafeClock.HOUR_MS

    private fun utc(year: Int, month: Int, day: Int, h: Int, m: Int = 0): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, h, m, 0)
        }.timeInMillis

    private val opens = utc(2026, 12, 2, 18)
    private val today = CafeHourWindow(opens, opens + hour)
    private val tomorrow = CafeHourWindow(opens + 24 * hour, opens + 25 * hour)

    private fun status(
        isOpen: Boolean = false,
        current: CafeHourWindow? = null,
        next: CafeHourWindow = today,
        offset: Long = 0,
        seats: Int = 0,
        mySeat: Boolean = false,
        people: Int = 0
    ) = CafeStatus(
        isOpen = isOpen,
        current = current,
        next = next,
        headsUpMinutes = 15,
        peopleInRoom = people,
        seatHour = current ?: next,
        seatsSaved = seats,
        mySeat = mySeat,
        pushEnabled = true,
        clockOffsetMs = offset
    )

    // ── Phase ───────────────────────────────────────────────────────────────

    @Test
    fun phaseIsLaterSoonOpenThenUnknownWhenStale() {
        val s = status()
        assertEquals(CafePhase.Later(opens, 2 * hour + 15 * minute), CafeClock.phase(s, opens - 2 * hour - 15 * minute))
        assertEquals(CafePhase.Later(opens, hour + 1), CafeClock.phase(s, opens - hour - 1))
        assertEquals(CafePhase.Soon(opens, hour), CafeClock.phase(s, opens - hour))
        assertEquals(CafePhase.Soon(opens, 1), CafeClock.phase(s, opens - 1))
        // The "next" hour starting before the next refresh still counts as open.
        assertEquals(CafePhase.Open(opens + hour, hour), CafeClock.phase(s, opens))
        assertEquals(CafePhase.Open(opens + hour, 1), CafeClock.phase(s, opens + hour - 1))
        // Status from before the hour, read after it ended: nothing reliable to show.
        assertEquals(CafePhase.Unknown, CafeClock.phase(s, opens + hour))
        assertEquals(CafePhase.Unknown, CafeClock.phase(null, opens))
    }

    @Test
    fun openStatusMovesOnToTomorrowAfterClosing() {
        val s = status(isOpen = true, current = today, next = tomorrow)
        assertEquals(CafePhase.Open(opens + hour, 30 * minute), CafeClock.phase(s, opens + 30 * minute))
        assertEquals(CafePhase.Later(tomorrow.startsAtMs, 23 * hour), CafeClock.phase(s, opens + hour))
    }

    @Test
    fun wrongPhoneClockIsCorrectedByServerOffset() {
        // The phone runs 10 minutes slow; the server says it is already 17:50.
        val s = status(offset = 10 * minute)
        val phoneSays = opens - 20 * minute
        assertEquals(CafePhase.Soon(opens, 10 * minute), CafeClock.phase(s, phoneSays))
        assertEquals(CafePhase.Open(opens + hour, 55 * minute), CafeClock.phase(s, opens - 5 * minute))
    }

    @Test
    fun needsRefreshWhenStatusNoLongerMatchesThePresent() {
        assertTrue(CafeClock.needsRefresh(null, opens))
        assertFalse(CafeClock.needsRefresh(status(), opens - hour))
        // Said "closed", but the hour has begun: fetch the open state and counts.
        assertTrue(CafeClock.needsRefresh(status(), opens + minute))
        // Said "open", but it has closed.
        assertTrue(CafeClock.needsRefresh(status(isOpen = true, current = today, next = tomorrow), opens + hour))
        assertFalse(CafeClock.needsRefresh(status(isOpen = true, current = today, next = tomorrow), opens + 10 * minute))
    }

    // ── Countdown and local time ───────────────────────────────────────────

    @Test
    fun countdownRoundsMinutesUpAndNeverShowsZero() {
        assertEquals(Countdown(2, 15), CafeClock.countdown(2 * hour + 15 * minute))
        assertEquals(Countdown(2, 15), CafeClock.countdown(2 * hour + 14 * minute + 1))
        assertEquals(Countdown(1, 0), CafeClock.countdown(hour))
        assertEquals(Countdown(0, 1), CafeClock.countdown(1))
        assertEquals(Countdown(0, 1), CafeClock.countdown(0))
        assertEquals(Countdown(0, 1), CafeClock.countdown(-5_000))
        assertEquals(Countdown(23, 59), CafeClock.countdown(24 * hour - minute))
    }

    private fun local(ms: Long, zone: String, is24: Boolean = true, locale: Locale = Locale.US) =
        CafeClock.localTime(ms, TimeZone.getTimeZone(zone), is24, locale).replace(' ', ' ')

    @Test
    fun localTimeFollowsTheTimezone() {
        assertEquals("21:00", local(opens, "Europe/Istanbul"))
        assertEquals("19:00", local(opens, "Europe/Berlin"))
        assertEquals("13:00", local(opens, "America/New_York"))
        assertEquals("10:00", local(opens, "America/Los_Angeles"))
        assertEquals("23:30", local(opens, "Asia/Kolkata"))
        assertEquals("1:00 PM", local(opens, "America/New_York", is24 = false))
    }

    @Test
    fun localTimeShiftsAcrossDaylightSavingButTurkeyStaysPut() {
        // Europe switches to summer time on 29 March 2026, the US on 8 March 2026.
        assertEquals("19:00", local(utc(2026, 3, 28, 18), "Europe/Berlin"))
        assertEquals("20:00", local(utc(2026, 3, 30, 18), "Europe/Berlin"))
        assertEquals("13:00", local(utc(2026, 3, 7, 18), "America/New_York"))
        assertEquals("14:00", local(utc(2026, 3, 9, 18), "America/New_York"))
        assertEquals("21:00", local(utc(2026, 3, 28, 18), "Europe/Istanbul"))
        assertEquals("21:00", local(utc(2026, 7, 1, 18), "Europe/Istanbul"))
    }

    @Test
    fun dayLabelUsesTheLocalCalendarDay() {
        val istanbul = TimeZone.getTimeZone("Europe/Istanbul")
        assertEquals(CafeDay.TODAY, CafeClock.dayOf(opens, utc(2026, 12, 2, 10), istanbul))
        // 22:00 UTC is already 3 December 01:00 in Istanbul: tomorrow's 18:00 UTC hour is "today" there.
        assertEquals(CafeDay.TODAY, CafeClock.dayOf(tomorrow.startsAtMs, utc(2026, 12, 2, 22), istanbul))
        assertEquals(CafeDay.TOMORROW, CafeClock.dayOf(tomorrow.startsAtMs, utc(2026, 12, 2, 19), istanbul))
        // Across the 23-hour spring-forward day in Berlin.
        val berlin = TimeZone.getTimeZone("Europe/Berlin")
        assertEquals(CafeDay.TOMORROW, CafeClock.dayOf(utc(2026, 3, 29, 18), utc(2026, 3, 28, 21), berlin))
        assertEquals(CafeDay.LATER, CafeClock.dayOf(utc(2026, 3, 30, 18), utc(2026, 3, 28, 21), berlin))
    }

    // ── Notifications nudge ────────────────────────────────────────────────

    @Test
    fun nudgeOnlyWhileNotificationsAreOffAndSnoozesForAWeek() {
        val now = opens
        val fresh = NotificationNudgeState()
        assertTrue(NotificationNudgePolicy.shouldShow(false, fresh, now))
        assertFalse(NotificationNudgePolicy.shouldShow(true, fresh, now))

        val once = NotificationNudgePolicy.dismissed(fresh, now)
        assertEquals(NotificationNudgeState(1, now), once)
        assertFalse(NotificationNudgePolicy.shouldShow(false, once, now + 6 * 24 * hour))
        assertTrue(NotificationNudgePolicy.shouldShow(false, once, now + 7 * 24 * hour))
        // Saving a seat is the moment it matters, so it skips the snooze...
        assertTrue(NotificationNudgePolicy.shouldShowAfterSavingSeat(false, once))
        assertFalse(NotificationNudgePolicy.shouldShowAfterSavingSeat(true, once))

        // ...but three "Not now"s end it for good.
        val thrice = NotificationNudgePolicy.dismissed(NotificationNudgePolicy.dismissed(once, now), now)
        assertFalse(NotificationNudgePolicy.shouldShow(false, thrice, now + 365 * 24 * hour))
        assertFalse(NotificationNudgePolicy.shouldShowAfterSavingSeat(false, thrice))
    }

    // ── Presenter ──────────────────────────────────────────────────────────

    @Test
    fun presenterHighlightsFromAnHourBeforeAndHidesSeatButtonWhileOpen() {
        val s = status(seats = 3, mySeat = true, people = 2)
        val later = CafePresenter.present(s, opens - 3 * hour, true, NotificationNudgeState(), false, false)
        assertFalse(later.highlighted)
        assertTrue(later.canSaveSeat)
        assertEquals(3, later.seatsSaved)
        assertTrue(later.mySeat)
        assertEquals(2, later.peopleInRoom)
        assertFalse(later.showNotificationNudge)

        val soon = CafePresenter.present(s, opens - 40 * minute, true, NotificationNudgeState(), false, false)
        assertTrue(soon.highlighted)
        assertTrue(soon.canSaveSeat)

        val open = CafePresenter.present(s, opens + minute, true, NotificationNudgeState(), false, false)
        assertTrue(open.highlighted)
        assertFalse(open.canSaveSeat)

        val unknown = CafePresenter.present(null, opens, false, NotificationNudgeState(), false, false)
        assertEquals(CafePhase.Unknown, unknown.phase)
        assertFalse(unknown.canSaveSeat)
    }

    @Test
    fun presenterShowsNudgeAfterSavingSeatEvenWhileSnoozed() {
        val snoozed = NotificationNudgeState(dismissCount = 1, lastDismissedAtMs = opens - hour)
        assertFalse(CafePresenter.present(status(), opens - 3 * hour, false, snoozed, false, false).showNotificationNudge)
        assertTrue(CafePresenter.present(status(), opens - 3 * hour, false, snoozed, true, false).showNotificationNudge)
        assertFalse(CafePresenter.present(status(), opens - 3 * hour, true, snoozed, true, false).showNotificationNudge)
    }

    @Test
    fun refreshesOnASteadyBeatAndRightAwayWhenStale() {
        val s = status()
        val now = opens - 3 * hour
        assertTrue(CafePresenter.shouldRefresh(null, now, 0))
        assertFalse(CafePresenter.shouldRefresh(s, now, now - 30_000))
        assertTrue(CafePresenter.shouldRefresh(s, now, now - CafeViewModel.REFRESH_MS))
        // Stale status: retry soon, but not in a tight loop when the server is unreachable.
        assertFalse(CafePresenter.shouldRefresh(s, opens + minute, opens + minute - 5_000))
        assertTrue(CafePresenter.shouldRefresh(s, opens + minute, opens + minute - 15_000))
    }

    // ── Push parsing ───────────────────────────────────────────────────────

    @Test
    fun cafePushDataIsParsedAndFriendPushesAreLeftAlone() {
        assertEquals(CafePush.HeadsUp(15, 3), CafePushText.parse(mapOf("type" to "cafe_heads_up", "minutes" to "15", "seats" to "3")))
        assertEquals(CafePush.HeadsUp(15, 0), CafePushText.parse(mapOf("type" to "cafe_heads_up", "minutes" to "x", "seats" to "-2")))
        assertEquals(CafePush.Opening(4), CafePushText.parse(mapOf("type" to "cafe_opening", "people" to "4")))
        assertEquals(CafePush.Opening(0), CafePushText.parse(mapOf("type" to "cafe_opening")))
        assertNull(CafePushText.parse(mapOf("title" to "Friend Focusing!")))
        assertNull(CafePushText.parse(emptyMap()))
    }

    // ── Repositories ───────────────────────────────────────────────────────

    @Test
    fun fakeRepositorySeatTogglesAndRollsOver() = runBlocking {
        var now = utc(2026, 12, 2, 12)
        val repo = FakeCafeRepository(clock = { now })
        repo.otherSeats = 2
        var s = repo.refresh().getOrThrow()
        assertEquals(today, s.next)
        assertFalse(s.isOpen)
        assertEquals(2, s.seatsSaved)

        s = repo.saveSeat().getOrThrow()
        assertTrue(s.mySeat)
        assertEquals(3, s.seatsSaved)
        assertEquals(s, repo.status.value)

        now = opens + 10 * minute
        s = repo.refresh().getOrThrow()
        assertTrue(s.isOpen)
        assertTrue(s.mySeat)

        now = opens + 2 * hour
        s = repo.refresh().getOrThrow()
        assertEquals(tomorrow, s.seatHour)
        assertFalse(s.mySeat)

        assertFalse(repo.setPushEnabled(false).getOrThrow().pushEnabled)
    }

    @Test
    fun remoteRepositoryCallsTheApiAndMeasuresClockOffset() = runBlocking {
        val calls = mutableListOf<String>()
        val serverNow = opens - 20 * minute
        fun body(mySeat: Boolean, push: Boolean) = """
            {"server_time_ms":$serverNow,"is_open":false,"current":null,
             "next":{"starts_at":"2026-12-02T18:00:00Z","ends_at":"2026-12-02T19:00:00Z","starts_at_ms":$opens,"ends_at_ms":${opens + hour}},
             "heads_up_minutes":15,"people_in_room":2,
             "seat_hour":{"starts_at":"2026-12-02T18:00:00Z","ends_at":"2026-12-02T19:00:00Z","starts_at_ms":$opens,"ends_at_ms":${opens + hour}},
             "seats_saved":${if (mySeat) 4 else 3},"my_seat":$mySeat,"push_enabled":$push}
        """.trimIndent()
        var mySeat = false
        var push = true
        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val sent = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() } ?: ""
            calls.add("${request.method} ${request.url.encodedPath} $sent".trim())
            when ("${request.method} ${request.url.encodedPath}") {
                "POST /api/cafe/seat" -> mySeat = true
                "DELETE /api/cafe/seat" -> mySeat = false
                "PUT /api/cafe/preferences" -> push = sent.contains("false").not()
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body(mySeat, push).toResponseBody("application/json".toMediaType()))
                .build()
        }
        val apiClient = ApiClient(
            baseUrl = "http://localhost:8000",
            customOkHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()
        )
        apiClient.authToken = "jwt"
        // The phone's clock is 5 minutes behind the server.
        val repo = RemoteCafeRepository(apiClient, FakeAuthRepository(), deviceClock = { serverNow - 5 * minute })

        val first = repo.refresh().getOrThrow()
        assertEquals(5 * minute, first.clockOffsetMs)
        assertEquals(today, first.next)
        assertEquals(2, first.peopleInRoom)
        assertEquals(CafePhase.Soon(opens, 20 * minute), CafeClock.phase(first, serverNow - 5 * minute))

        assertTrue(repo.saveSeat().getOrThrow().mySeat)
        assertEquals(4, repo.status.value?.seatsSaved)
        assertFalse(repo.cancelSeat().getOrThrow().mySeat)
        assertFalse(repo.setPushEnabled(false).getOrThrow().pushEnabled)

        assertEquals(
            listOf(
                "GET /api/cafe/status",
                "POST /api/cafe/seat",
                "DELETE /api/cafe/seat",
                "PUT /api/cafe/preferences {\"push_enabled\":false}"
            ),
            // The auth-status collector may refresh on its own too; compare the order of first use.
            calls.filter { it.contains("/api/cafe/") }.distinct()
        )
    }

    @Test
    fun remoteRepositoryKeepsLastStatusOnFailure() = runBlocking {
        val apiClient = ApiClient(
            baseUrl = "http://localhost:8000",
            customOkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Unavailable")
                    .body("{\"detail\":\"down\"}".toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
        )
        apiClient.authToken = "jwt"
        val repo = RemoteCafeRepository(apiClient, FakeAuthRepository())
        assertTrue(repo.refresh().isFailure)
        assertTrue(repo.saveSeat().isFailure)
        assertNull(repo.status.value)
    }
}
