package com.grepho.cozydoubling

import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeFace
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.NextCardReward
import com.grepho.cozydoubling.core.notifications.NotificationNudgePolicy
import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import com.grepho.cozydoubling.features.cafe.CafeDayWord
import com.grepho.cozydoubling.features.cafe.CafeLayout
import com.grepho.cozydoubling.features.cafe.CafePresenter
import com.grepho.cozydoubling.features.cafe.FocusPrompt
import com.grepho.cozydoubling.features.cafe.HomeFocus
import com.grepho.cozydoubling.features.cafe.HourDay
import com.grepho.cozydoubling.features.cafe.PeopleLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** [CAFE-08] The compact card's logic: the people line, faces, the nudge, Start Focus and the layout switch. */
class SharedFocusHourTest {

    private val minute = CafeClock.MINUTE_MS
    private val hour = CafeClock.HOUR_MS
    private val starts = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(2026, 11, 2, 18, 0, 0)
    }.timeInMillis
    private val window = CafeHourWindow(starts, starts + hour)

    private val later = CafePhase.Later(starts, 3 * hour)
    private val soon = CafePhase.Soon(starts, 25 * minute)
    private val on = CafePhase.Open(starts + hour, 40 * minute)

    private fun status(
        seats: Int = 0,
        mySeat: Boolean = false,
        people: Int = 0,
        multiplier: Int = 3,
        open: Boolean = false,
        faces: List<CafeFace> = emptyList(),
        onCard: Int = 0,
        reward: NextCardReward? = NextCardReward.Theme(null)
    ) = CafeStatus(
        isOpen = open, current = if (open) window else null, next = window, headsUpMinutes = 15, peopleInRoom = people,
        seatHour = window, seatsSaved = seats, mySeat = mySeat, leafMultiplier = multiplier,
        stampsOnCard = onCard, nextCardReward = reward, faces = faces
    )

    // ── People line ────────────────────────────────────────────────────────

    @Test
    fun peopleLineBeforeTheHourHasARowForEveryCase() {
        for (phase in listOf(later, soon)) {
            // Others said they'll come, I didn't: 1 and N.
            assertEquals(PeopleLine.OthersSaid(1), CafePresenter.peopleLine(phase, window, 1, false, 0, 3))
            assertEquals(PeopleLine.OthersSaid(4), CafePresenter.peopleLine(phase, window, 4, false, 0, 3))
            // Me and others.
            assertEquals(PeopleLine.MeAndOthers(1), CafePresenter.peopleLine(phase, window, 2, true, 0, 3))
            assertEquals(PeopleLine.MeAndOthers(3), CafePresenter.peopleLine(phase, window, 4, true, 0, 3))
            // Only me, or nobody: the reward line, "3× Leaves between 21:00 and 22:00!".
            val reward = PeopleLine.RewardBetween(3, starts, starts + hour)
            assertEquals(reward, CafePresenter.peopleLine(phase, window, 1, true, 0, 3))
            assertEquals(reward, CafePresenter.peopleLine(phase, window, 0, false, 0, 3))
            // Nobody with a multiplier of 1: no line at all.
            assertNull(CafePresenter.peopleLine(phase, window, 0, false, 0, 1))
            assertNull(CafePresenter.peopleLine(phase, window, 1, true, 0, 1))
            // But people coming are always said, multiplier or not.
            assertEquals(PeopleLine.OthersSaid(2), CafePresenter.peopleLine(phase, window, 2, false, 0, 1))
            // A slow refresh that still says 0 never makes my own place negative.
            assertEquals(reward, CafePresenter.peopleLine(phase, window, 0, true, 0, 3))
            // People in the room before the hour don't count as coming.
            assertEquals(reward, CafePresenter.peopleLine(phase, window, 0, false, 9, 3))
        }
    }

    @Test
    fun peopleLineDuringTheHourCountsPeopleInTheRoom() {
        assertEquals(PeopleLine.Focusing(5), CafePresenter.peopleLine(on, window, 2, true, 5, 3))
        assertEquals(PeopleLine.Focusing(1), CafePresenter.peopleLine(on, window, 0, false, 1, 1))
        // Nobody in the room yet: "3× Leaves until 22:00!", hidden with a multiplier of 1.
        assertEquals(PeopleLine.RewardUntil(3, starts + hour), CafePresenter.peopleLine(on, window, 4, true, 0, 3))
        assertNull(CafePresenter.peopleLine(on, window, 4, true, 0, 1))
        assertNull(CafePresenter.peopleLine(CafePhase.Unknown, window, 3, true, 3, 3))
    }

    @Test
    fun presenterNamesTheRightHourForTheRewardLine() {
        val state = CafePresenter.present(status(), starts - 3 * hour, true, NotificationNudgeState(), false, false)
        assertEquals(window, state.hour)
        assertEquals(PeopleLine.RewardBetween(3, starts, starts + hour), state.peopleLine)
    }

    // ── Faces ──────────────────────────────────────────────────────────────

    @Test
    fun duringTheHourAtMostFourInitialsThenPlusN() {
        val faces = listOf(CafeFace("AL", 1), CafeFace("G", 2), CafeFace("BK", 3), CafeFace("MZ", 4), CafeFace("Q", 5))
        val state = CafePresenter.present(status(open = true, people = 9, faces = faces), starts + 20 * minute, true,
            NotificationNudgeState(), false, false)
        assertEquals(faces.take(4), state.faces)
        assertEquals(5, state.moreFaces)
        assertEquals(PeopleLine.Focusing(9), state.peopleLine)

        // Fewer people than faces (a block hid some, or the count lags): never a negative "+N".
        val few = CafePresenter.present(status(open = true, people = 2, faces = faces.take(3)), starts + 20 * minute, true,
            NotificationNudgeState(), false, false)
        assertEquals(0, few.moreFaces)

        // Before the hour no faces show, whatever the server sends.
        val before = CafePresenter.present(status(people = 3, faces = faces), starts - hour - minute, true,
            NotificationNudgeState(), false, false)
        assertTrue(before.faces.isEmpty())
    }

    // ── New person ─────────────────────────────────────────────────────────

    @Test
    fun newPersonHintOnlyBeforeTheFirstStampWhileTheThemeIsNext() {
        fun hint(onCard: Int, reward: NextCardReward?) =
            CafePresenter.present(status(onCard = onCard, reward = reward), starts - 3 * hour, true, NotificationNudgeState(), false, false)
                .showNewPersonHint
        assertTrue(hint(0, NextCardReward.Theme(null)))
        assertFalse(hint(1, NextCardReward.Theme(null)))
        assertFalse(hint(0, NextCardReward.Leaves(500)))
        assertFalse(hint(0, null))
    }

    // ── Notifications nudge ────────────────────────────────────────────────

    @Test
    fun nudgeIsOnTheCardOnlyRightAfterIllBeThereWithNotificationsOff() {
        val now = starts - 3 * hour
        val fresh = NotificationNudgeState()
        // Notifications off, nothing just saved: only in the sheet.
        assertEquals(false to true, CafePresenter.nudgePlacement(false, fresh, false, now))
        // Right after "I'll be there": on the card too.
        assertEquals(true to true, CafePresenter.nudgePlacement(false, fresh, true, now))
        // Notifications on: nowhere.
        assertEquals(false to false, CafePresenter.nudgePlacement(true, fresh, true, now))

        // ✕ counts as "Not now": snoozed for a week in the sheet, still shown right after saving a seat.
        val dismissed = NotificationNudgePolicy.dismissed(fresh, now)
        assertEquals(false to false, CafePresenter.nudgePlacement(false, dismissed, false, now + minute))
        assertEquals(true to true, CafePresenter.nudgePlacement(false, dismissed, true, now + minute))
        assertEquals(false to true, CafePresenter.nudgePlacement(false, dismissed, false, now + NotificationNudgePolicy.SNOOZE_MS))
        // Three of them end it for good, on the card and in the sheet.
        val thrice = NotificationNudgePolicy.dismissed(NotificationNudgePolicy.dismissed(dismissed, now), now)
        assertEquals(false to false, CafePresenter.nudgePlacement(false, thrice, true, now + 365 * 24 * hour))

        val state = CafePresenter.present(status(seats = 1, mySeat = true), now, false, fresh, true, false)
        assertTrue(state.showNudgeOnCard)
        assertTrue(state.showNudgeInSheet)
    }

    @Test
    fun homeNotificationsOffLineStaysWhileOffButNeverNextToTheCardNudge() {
        val now = starts - 3 * hour
        val fresh = NotificationNudgeState()
        fun line(enabled: Boolean, nudge: NotificationNudgeState, bySeat: Boolean = false, at: Long = now) =
            CafePresenter.present(status(), at, enabled, nudge, bySeat, false).showNotificationsOffLine

        assertTrue("off: the line is there", line(false, fresh))
        assertFalse("on: no line", line(true, fresh))
        // "Not now" on the card or in the sheet never hides it: no snooze, no dismissal count.
        val thrice = (1..3).fold(fresh) { s, _ -> NotificationNudgePolicy.dismissed(s, now) }
        assertTrue(line(false, NotificationNudgePolicy.dismissed(fresh, now), at = now + minute))
        assertTrue(line(false, thrice, at = now + minute))
        // Right after "I'll be there" the card has its own nudge, so the line steps aside.
        val afterSeat = CafePresenter.present(status(seats = 1, mySeat = true), now, false, fresh, true, false)
        assertTrue(afterSeat.showNudgeOnCard)
        assertFalse(afterSeat.showNotificationsOffLine)
        // Once that nudge is gone for good, the line is back even right after "I'll be there".
        assertTrue(line(false, thrice, bySeat = true))
    }

    // ── Start Focus ────────────────────────────────────────────────────────

    @Test
    fun startFocusPromptFollowsTheHourAndTheRingStaysPlain() {
        fun at(now: Long, multiplier: Int = 3) =
            CafePresenter.present(status(multiplier = multiplier, open = now >= starts), now, true, NotificationNudgeState(), false, false)

        assertEquals(FocusPrompt.Usual, HomeFocus.prompt(at(starts - 3 * hour)))
        assertFalse(HomeFocus.saysStartFocusing(at(starts - 3 * hour)))

        assertEquals(FocusPrompt.StartsSoon(starts), HomeFocus.prompt(at(starts - 25 * minute)))
        assertFalse(HomeFocus.saysStartFocusing(at(starts - 25 * minute)))

        assertEquals(FocusPrompt.EarnsLeaves(starts + hour, 3), HomeFocus.prompt(at(starts + 20 * minute)))
        assertTrue(HomeFocus.saysStartFocusing(at(starts + 20 * minute)))
        // With a multiplier of 1 the usual prompt, but still "Start focusing".
        assertEquals(FocusPrompt.Usual, HomeFocus.prompt(at(starts + 20 * minute, multiplier = 1)))
        assertTrue(HomeFocus.saysStartFocusing(at(starts + 20 * minute, multiplier = 1)))

        assertEquals(FocusPrompt.Usual, HomeFocus.prompt(CafePresenter.present(null, starts, true, NotificationNudgeState(), false, false)))
    }

    // ── Line 1 and layout ──────────────────────────────────────────────────

    @Test
    fun lineOneSaysTonightTodayOrTomorrowInThePhonesTimeZone() {
        val istanbul = TimeZone.getTimeZone("Europe/Istanbul") // 18:00 UTC is 21:00 there
        val tokyo = TimeZone.getTimeZone("Asia/Tokyo") // 18:00 UTC is 03:00 the next day there
        val kolkata = TimeZone.getTimeZone("Asia/Kolkata")
        assertEquals(HourDay.TONIGHT, CafeDayWord.of(starts, starts - 3 * hour, istanbul))
        assertEquals(HourDay.TOMORROW, CafeDayWord.of(starts, starts - 23 * hour, istanbul))
        assertEquals(HourDay.TOMORROW, CafeDayWord.of(starts, starts - 4 * hour, tokyo))
        assertEquals(HourDay.TODAY, CafeDayWord.of(starts, starts - 2 * hour, tokyo))
        // 23:30 in Kolkata is still "tonight".
        assertEquals(HourDay.TONIGHT, CafeDayWord.of(starts, starts - hour, kolkata))
    }

    @Test
    fun compactWindowHeightDropsThePeopleLine() {
        assertTrue(CafeLayout.isCompactHeight(360)) // a phone in landscape
        assertTrue(CafeLayout.isCompactHeight(479))
        assertFalse(CafeLayout.isCompactHeight(480))
        assertFalse(CafeLayout.isCompactHeight(640))
        assertFalse(CafeLayout.showsPeopleLine(360))
        assertTrue(CafeLayout.showsPeopleLine(640))
    }
}
