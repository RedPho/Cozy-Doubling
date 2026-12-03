package com.grepho.cozydoubling.features.cafe

import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeDay
import com.grepho.cozydoubling.core.cafe.CafeFace
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.NextCardReward
import com.grepho.cozydoubling.core.notifications.NotificationNudgePolicy
import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import java.util.Calendar
import java.util.TimeZone

/*
 * Shared focus hour ([CAFE-08]): what the compact Home card, its details sheet and Start Focus say.
 * Pure Kotlin (no Android or Compose), so all of it runs in JVM tests.
 */

/**
 * The second line of the card, and "Who's coming" in the sheet. Copy never claims that everyone takes
 * part: counts are real people who said they'll come, or who are focusing now.
 */
sealed class PeopleLine {
    /** Before the hour: [people] others said they'll be there, I didn't. */
    data class OthersSaid(val people: Int) : PeopleLine()
    /** Before the hour: I said I'll be there, and [others] more did too. */
    data class MeAndOthers(val others: Int) : PeopleLine()
    /** Before the hour, nobody or only me: "3× Leaves between 21:00 and 22:00!". */
    data class RewardBetween(val multiplier: Int, val startsAtMs: Long, val endsAtMs: Long) : PeopleLine()
    /** During the hour: [people] focusing now (shown with up to 4 initials and "+N"). */
    data class Focusing(val people: Int) : PeopleLine()
    /** During the hour, nobody in the room yet: "3× Leaves until 22:00!". */
    data class RewardUntil(val multiplier: Int, val endsAtMs: Long) : PeopleLine()
}

/** The cups in the sheet: filled for stamps on the card in use ([CAFE-07]). */
data class StampRow(
    val filled: Int,
    val total: Int,
    val stampMinutes: Int,
    /** What filling the card gives, shown ahead of time so people know what they collect for. */
    val reward: NextCardReward? = null
)

data class CafeUiState(
    val phase: CafePhase = CafePhase.Unknown,
    /** The hour the card is about (the one on now, else the next one). */
    val hour: CafeHourWindow? = null,
    val peopleInRoom: Int = 0,
    val seatsSaved: Int = 0,
    val mySeat: Boolean = false,
    val headsUpMinutes: Int = 15,
    val seatBusy: Boolean = false,
    /** Null hides the line (nobody coming and a multiplier of 1). */
    val peopleLine: PeopleLine? = null,
    /** Up to 4 people in the room, while the hour is on. Empty from older servers. */
    val faces: List<CafeFace> = emptyList(),
    /** People in the room beyond [faces] ("+N"). */
    val moreFaces: Int = 0,
    /** "3× Leaves" chip; 1 hides it. */
    val leafMultiplier: Int = 1,
    val stamps: StampRow = StampRow(0, 10, 15),
    /** The one-line nudge on the card: only right after "I'll be there" with notifications off. */
    val showNudgeOnCard: Boolean = false,
    /** The nudge in the details sheet, under the snooze rules of [CAFE-04]. */
    val showNudgeInSheet: Boolean = false,
    /** The quiet line at the bottom of Home while notifications are off ([NOTIF-02]). */
    val showNotificationsOffLine: Boolean = false
) {
    /** From an hour before the start until the end, the card is warm ([CAFE-04]). */
    val highlighted: Boolean get() = phase is CafePhase.Open || phase is CafePhase.Soon

    /** "I'll be there" is for an upcoming hour; once it is on you just drop in. */
    val canSaveSeat: Boolean get() = phase is CafePhase.Soon || phase is CafePhase.Later

    /** A new person (no stamps yet, the theme is next) gets one line about the reward. */
    val showNewPersonHint: Boolean get() = stamps.filled == 0 && stamps.reward is NextCardReward.Theme
}

/** How often the live counts refresh on an open screen. */
object CafeRefresh {
    const val TICK_MS = 5_000L
    /** Someone else's "I'll be there" shows up on an open screen within this long. */
    const val REFRESH_MS = 15_000L
    /** A stale status retries no faster than this, so an unreachable server is not hammered. */
    const val MIN_RETRY_MS = 10_000L
}

/** Pure mapping from what we know to what the card and the sheet show. */
object CafePresenter {
    const val MAX_FACES = 4

    fun present(
        status: CafeStatus?,
        deviceNowMs: Long,
        notificationsEnabled: Boolean,
        nudge: NotificationNudgeState,
        nudgeRequestedBySeat: Boolean,
        seatBusy: Boolean
    ): CafeUiState {
        val phase = CafeClock.phase(status, deviceNowMs)
        val seats = status?.seatsSaved ?: 0
        val mySeat = status?.mySeat ?: false
        val people = status?.peopleInRoom ?: 0
        val multiplier = status?.leafMultiplier ?: 1
        val hour = hourOf(phase, status)
        val faces = if (phase is CafePhase.Open) status?.faces.orEmpty().take(MAX_FACES) else emptyList()
        val (onCard, inSheet) = nudgePlacement(notificationsEnabled, nudge, nudgeRequestedBySeat, deviceNowMs)
        return CafeUiState(
            phase = phase,
            hour = hour,
            peopleInRoom = people,
            seatsSaved = seats,
            mySeat = mySeat,
            headsUpMinutes = status?.headsUpMinutes ?: 15,
            seatBusy = seatBusy,
            peopleLine = peopleLine(phase, hour, seats, mySeat, people, multiplier),
            faces = faces,
            moreFaces = if (faces.isEmpty()) 0 else (people - faces.size).coerceAtLeast(0),
            leafMultiplier = multiplier,
            stamps = StampRow(
                filled = status?.stampsOnCard ?: 0,
                total = status?.stampsPerCard ?: 10,
                stampMinutes = status?.stampMinutes ?: 15,
                reward = status?.nextCardReward
            ),
            showNudgeOnCard = onCard,
            showNudgeInSheet = inSheet,
            showNotificationsOffLine = NotificationNudgePolicy.shouldShowOnHome(notificationsEnabled, onCard)
        )
    }

    /** The window the phase is about, so "between 21:00 and 22:00" names the right end. */
    fun hourOf(phase: CafePhase, status: CafeStatus?): CafeHourWindow? {
        val known = listOfNotNull(status?.current, status?.next, status?.seatHour)
        return when (phase) {
            CafePhase.Unknown -> null
            is CafePhase.Open -> known.firstOrNull { it.endsAtMs == phase.endsAtMs }
            is CafePhase.Soon -> known.firstOrNull { it.startsAtMs == phase.startsAtMs }
            is CafePhase.Later -> known.firstOrNull { it.startsAtMs == phase.startsAtMs }
        }
    }

    /**
     * Who is coming, or who is here ([CAFE-08]). Before the hour: others who said they'll come, me and
     * others, or (nobody, or only me) the reward. During: the people focusing now, or the reward.
     * Null hides the line: nobody yet and a multiplier of 1, or the phase is unknown.
     */
    fun peopleLine(
        phase: CafePhase,
        hour: CafeHourWindow?,
        seats: Int,
        mySeat: Boolean,
        peopleNow: Int,
        multiplier: Int
    ): PeopleLine? = when (phase) {
        CafePhase.Unknown -> null
        is CafePhase.Open -> when {
            peopleNow > 0 -> PeopleLine.Focusing(peopleNow)
            multiplier > 1 -> PeopleLine.RewardUntil(multiplier, phase.endsAtMs)
            else -> null
        }
        is CafePhase.Soon, is CafePhase.Later -> {
            // My own "I'll be there" always counts, even if a slow refresh says 0.
            val others = if (mySeat) (seats - 1).coerceAtLeast(0) else seats.coerceAtLeast(0)
            when {
                mySeat && others > 0 -> PeopleLine.MeAndOthers(others)
                !mySeat && others > 0 -> PeopleLine.OthersSaid(others)
                multiplier > 1 && hour != null -> PeopleLine.RewardBetween(multiplier, hour.startsAtMs, hour.endsAtMs)
                else -> null
            }
        }
    }

    /**
     * Where the notifications nudge goes ([CAFE-08]): on the card only right after "I'll be there"
     * while notifications are off; otherwise in the sheet, under the snooze rules of [CAFE-04].
     * Returns (on the card, in the sheet).
     */
    fun nudgePlacement(
        notificationsEnabled: Boolean,
        nudge: NotificationNudgeState,
        requestedBySeat: Boolean,
        deviceNowMs: Long
    ): Pair<Boolean, Boolean> {
        val afterSeat = requestedBySeat && NotificationNudgePolicy.shouldShowAfterSavingSeat(notificationsEnabled, nudge)
        val inSheet = afterSeat || NotificationNudgePolicy.shouldShow(notificationsEnabled, nudge, deviceNowMs)
        return afterSeat to inSheet
    }

    /** Refresh on a steady beat for the live count, and at once when the status went stale. */
    fun shouldRefresh(status: CafeStatus?, deviceNowMs: Long, lastAttemptMs: Long): Boolean {
        val sinceLast = deviceNowMs - lastAttemptMs
        if (sinceLast < CafeRefresh.MIN_RETRY_MS) return false
        return sinceLast >= CafeRefresh.REFRESH_MS || CafeClock.needsRefresh(status, deviceNowMs)
    }
}

/** What line 1 of the card says before the hour: tonight, today (a morning or afternoon hour) or tomorrow. */
enum class HourDay { TONIGHT, TODAY, TOMORROW }

object CafeDayWord {
    /** From this local hour on, a start time today reads "tonight". */
    const val EVENING_FROM_HOUR = 17

    fun of(startsAtMs: Long, serverNowMs: Long, timeZone: TimeZone): HourDay {
        if (CafeClock.dayOf(startsAtMs, serverNowMs, timeZone) != CafeDay.TODAY) {
            return HourDay.TOMORROW
        }
        val localHour = Calendar.getInstance(timeZone).apply { timeInMillis = startsAtMs }.get(Calendar.HOUR_OF_DAY)
        return if (localHour >= EVENING_FROM_HOUR) HourDay.TONIGHT else HourDay.TODAY
    }
}

/** What Start Focus and the prompt under the ring say ([CAFE-08]); the ring itself stays plain. */
sealed class FocusPrompt {
    /** The usual prompt. */
    object Usual : FocusPrompt()
    /** Soon: "Start now, or at 21:00 with the others." */
    data class StartsSoon(val startsAtMs: Long) : FocusPrompt()
    /** On: "Every minute until 22:00 earns 3× Leaves." */
    data class EarnsLeaves(val endsAtMs: Long, val multiplier: Int) : FocusPrompt()
}

object HomeFocus {
    fun prompt(state: CafeUiState): FocusPrompt = when (val phase = state.phase) {
        is CafePhase.Soon -> FocusPrompt.StartsSoon(phase.startsAtMs)
        is CafePhase.Open -> if (state.leafMultiplier > 1) FocusPrompt.EarnsLeaves(phase.endsAtMs, state.leafMultiplier) else FocusPrompt.Usual
        else -> FocusPrompt.Usual
    }

    /** During the hour the button reads "Start focusing" instead of "Start Focus". */
    fun saysStartFocusing(state: CafeUiState): Boolean = state.phase is CafePhase.Open
}

/** Material's compact window height (a phone in landscape): under 480dp. */
object CafeLayout {
    const val COMPACT_HEIGHT_BELOW_DP = 480

    fun isCompactHeight(windowHeightDp: Int): Boolean = windowHeightDp < COMPACT_HEIGHT_BELOW_DP

    /** In a compact height the card keeps line 1 and the chip row; no people line, no extra lines. */
    fun showsPeopleLine(windowHeightDp: Int): Boolean = !isCompactHeight(windowHeightDp)
}

/** Well-known cities for "21:00 for you · 20:00 in Berlin · 15:00 in New York" in the sheet. */
enum class SharedHourCity(val zoneId: String) {
    BERLIN("Europe/Berlin"),
    NEW_YORK("America/New_York"),
    LONDON("Europe/London"),
    TOKYO("Asia/Tokyo"),
    ISTANBUL("Europe/Istanbul"),
    LOS_ANGELES("America/Los_Angeles");

    val timeZone: TimeZone get() = TimeZone.getTimeZone(zoneId)
}

object SharedHourCities {
    /**
     * Two cities whose local time at [atMs] differs from the phone's and from each other, in the
     * order of [SharedHourCity]. Only the phone's time zone setting is used, never its location.
     */
    fun pick(phoneZone: TimeZone, atMs: Long): List<SharedHourCity> {
        val taken = mutableSetOf(phoneZone.getOffset(atMs))
        val picked = mutableListOf<SharedHourCity>()
        for (city in SharedHourCity.entries) {
            if (picked.size == 2) break
            if (taken.add(city.timeZone.getOffset(atMs))) picked += city
        }
        return picked
    }
}
