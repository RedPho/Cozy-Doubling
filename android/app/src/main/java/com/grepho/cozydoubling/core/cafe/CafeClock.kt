package com.grepho.cozydoubling.core.cafe

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Where we are relative to café hours, from the phone's point of view. */
sealed class CafePhase {
    /** No status yet, or the status is so old its "next" hour is already over. */
    object Unknown : CafePhase()

    data class Open(val endsAtMs: Long, val msUntilEnd: Long) : CafePhase()

    /** Opens within [CafeClock.HIGHLIGHT_BEFORE_MS]: the home card turns into a warm banner. */
    data class Soon(val startsAtMs: Long, val msUntilStart: Long) : CafePhase()

    data class Later(val startsAtMs: Long, val msUntilStart: Long) : CafePhase()
}

/** A countdown broken into whole hours and minutes (minutes rounded up, never "in 0 min"). */
data class Countdown(val hours: Int, val minutes: Int)

enum class CafeDay { TODAY, TOMORROW, LATER }

/**
 * Pure café-hour time logic: no Android or java.time APIs (minSdk 24), so it runs in JVM tests.
 */
object CafeClock {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS
    const val HIGHLIGHT_BEFORE_MS = 60 * MINUTE_MS

    fun serverNow(status: CafeStatus, deviceNowMs: Long): Long = deviceNowMs + status.clockOffsetMs

    fun phase(status: CafeStatus?, deviceNowMs: Long): CafePhase {
        if (status == null) return CafePhase.Unknown
        val now = serverNow(status, deviceNowMs)

        // An open hour from the server, or a "next" hour that has started since the last refresh.
        val open = listOfNotNull(status.current, status.next).firstOrNull { now >= it.startsAtMs && now < it.endsAtMs }
        if (open != null) return CafePhase.Open(open.endsAtMs, open.endsAtMs - now)

        val upcoming = listOfNotNull(status.current, status.next)
            .filter { it.startsAtMs > now }
            .minByOrNull { it.startsAtMs }
            ?: return CafePhase.Unknown

        val until = upcoming.startsAtMs - now
        return if (until <= HIGHLIGHT_BEFORE_MS) {
            CafePhase.Soon(upcoming.startsAtMs, until)
        } else {
            CafePhase.Later(upcoming.startsAtMs, until)
        }
    }

    /** True when the status no longer describes the present and should be fetched again. */
    fun needsRefresh(status: CafeStatus?, deviceNowMs: Long): Boolean {
        if (status == null) return true
        val now = serverNow(status, deviceNowMs)
        val seatHourOver = now >= status.seatHour.endsAtMs
        val openStateChanged = status.isOpen != (phase(status, deviceNowMs) is CafePhase.Open)
        return phase(status, deviceNowMs) == CafePhase.Unknown || seatHourOver || openStateChanged
    }

    fun countdown(ms: Long): Countdown {
        val totalMinutes = ((ms.coerceAtLeast(0) + MINUTE_MS - 1) / MINUTE_MS).toInt().coerceAtLeast(1)
        return Countdown(hours = totalMinutes / 60, minutes = totalMinutes % 60)
    }

    /** "21:00" or "9:00 PM" in the given timezone. */
    fun localTime(epochMs: Long, timeZone: TimeZone, is24Hour: Boolean, locale: Locale = Locale.getDefault()): String {
        val format = SimpleDateFormat(if (is24Hour) "HH:mm" else "h:mm a", locale)
        format.timeZone = timeZone
        return format.format(Date(epochMs))
    }

    fun dayOf(epochMs: Long, nowMs: Long, timeZone: TimeZone): CafeDay {
        val diff = startOfDay(epochMs, timeZone) - startOfDay(nowMs, timeZone)
        // Days are 23-25 hours long around DST switches, so compare by rounded day count.
        return when (Math.round(diff.toDouble() / (24 * HOUR_MS))) {
            0L -> CafeDay.TODAY
            1L -> CafeDay.TOMORROW
            else -> CafeDay.LATER
        }
    }

    private fun startOfDay(epochMs: Long, timeZone: TimeZone): Long =
        Calendar.getInstance(timeZone).apply {
            timeInMillis = epochMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
}

/**
 * When to show the small "turn on notifications" banner. Calm on purpose: it shows only while
 * notifications are off, hides for a week after "Not now", and stops for good after 3 of them.
 */
object NotificationNudgePolicy {
    const val SNOOZE_MS = 7 * 24 * CafeClock.HOUR_MS
    const val MAX_DISMISSALS = 3

    fun shouldShow(notificationsEnabled: Boolean, state: NotificationNudgeState, nowMs: Long): Boolean {
        if (notificationsEnabled || state.dismissCount >= MAX_DISMISSALS) return false
        return state.lastDismissedAtMs == 0L || nowMs - state.lastDismissedAtMs >= SNOOZE_MS
    }

    /** Right after "Save me a seat" the reminder matters most, so the weekly snooze is skipped. */
    fun shouldShowAfterSavingSeat(notificationsEnabled: Boolean, state: NotificationNudgeState): Boolean =
        !notificationsEnabled && state.dismissCount < MAX_DISMISSALS

    fun dismissed(state: NotificationNudgeState, nowMs: Long): NotificationNudgeState =
        state.copy(dismissCount = state.dismissCount + 1, lastDismissedAtMs = nowMs)
}
