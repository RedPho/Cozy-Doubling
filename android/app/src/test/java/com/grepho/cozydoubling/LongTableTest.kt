package com.grepho.cozydoubling

import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.NextCardReward
import com.grepho.cozydoubling.core.cafe.SeatMemory
import com.grepho.cozydoubling.core.notifications.CafePush
import com.grepho.cozydoubling.core.notifications.CafePushText
import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import com.grepho.cozydoubling.data.fake.FakeCafeRepository
import com.grepho.cozydoubling.data.fake.InMemorySeatMemoryStore
import com.grepho.cozydoubling.data.remote.CafeStatusDto
import com.grepho.cozydoubling.data.remote.FocusSessionDto
import com.grepho.cozydoubling.features.cafe.CafePresenter
import com.grepho.cozydoubling.features.cafe.SeatLine
import com.grepho.cozydoubling.features.cafe.StampRow
import com.grepho.cozydoubling.features.room.CardReward
import com.grepho.cozydoubling.features.room.LongTableResult
import com.grepho.cozydoubling.features.summary.LongTableSummaryLine
import com.grepho.cozydoubling.features.summary.resolveLongTableSummary
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/** [CAFE-05] seat lines and chips, [CAFE-06] 3× Leaves, [CAFE-07] the stamp card, on the phone. */
class LongTableTest {

    private val minute = CafeClock.MINUTE_MS
    private val hour = CafeClock.HOUR_MS
    private val opens = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(2026, 11, 2, 18, 0, 0)
    }.timeInMillis
    private val today = CafeHourWindow(opens, opens + hour)

    private val later = CafePhase.Later(opens, 3 * hour)
    private val soon = CafePhase.Soon(opens, 20 * minute)
    private val open = CafePhase.Open(opens + hour, 40 * minute)

    private fun status(seats: Int = 0, mySeat: Boolean = false, people: Int = 0, multiplier: Int = 3,
                       onCard: Int = 0, perCard: Int = 10) = CafeStatus(
        isOpen = false, current = null, next = today, headsUpMinutes = 15, peopleInRoom = people,
        seatHour = today, seatsSaved = seats, mySeat = mySeat, leafMultiplier = multiplier,
        stampMinutes = 15, stampsOnCard = onCard, stampsPerCard = perCard
    )

    // ── Seat lines ─────────────────────────────────────────────────────────

    @Test
    fun seatLineBeforeOpeningIsDirectAndNeverABareZero() {
        for (phase in listOf(later, soon)) {
            assertEquals(SeatLine.NobodyYet, CafePresenter.seatLine(phase, 0, false, 5))
            assertEquals(SeatLine.FirstIsMe, CafePresenter.seatLine(phase, 1, true, 0))
            assertEquals(SeatLine.OneComing, CafePresenter.seatLine(phase, 1, false, 0))
            assertEquals(SeatLine.MeAndOthers(1), CafePresenter.seatLine(phase, 2, true, 0))
            assertEquals(SeatLine.MeAndOthers(6), CafePresenter.seatLine(phase, 7, true, 0))
            assertEquals(SeatLine.Coming(2), CafePresenter.seatLine(phase, 2, false, 0))
            assertEquals(SeatLine.Coming(12), CafePresenter.seatLine(phase, 12, false, 0))
        }
    }

    @Test
    fun seatLineWhileOpenCountsPeopleAtTheTable() {
        assertEquals(SeatLine.TableSet(opens + hour), CafePresenter.seatLine(open, 4, true, 0))
        assertEquals(SeatLine.AtTable(1, opens + hour), CafePresenter.seatLine(open, 0, false, 1))
        assertEquals(SeatLine.AtTable(9, opens + hour), CafePresenter.seatLine(open, 0, false, 9))
        assertNull(CafePresenter.seatLine(CafePhase.Unknown, 3, true, 3))
    }

    @Test
    fun presenterFillsLineChipAndCupsFromTheStatus() {
        val state = CafePresenter.present(
            status(seats = 3, mySeat = true, onCard = 4), opens - 3 * hour, true, NotificationNudgeState(), false, false
        )
        assertEquals(SeatLine.MeAndOthers(2), state.seatLine)
        assertEquals(3, state.leafMultiplier)
        assertEquals(StampRow(filled = 4, total = 10, stampMinutes = 15), state.stamps)
        assertEquals(0, state.newSinceSaved)
    }

    // ── "+N since you saved" ───────────────────────────────────────────────

    @Test
    fun newSinceSavedCountsOnlyNewChairsForMyHour() {
        val memory = SeatMemory(hourStartMs = opens, seatsWhenSaved = 2)
        assertEquals(3, CafePresenter.newSinceSaved(status(seats = 5, mySeat = true), memory))
        assertEquals(0, CafePresenter.newSinceSaved(status(seats = 2, mySeat = true), memory))
        // Someone left: never a negative chip.
        assertEquals(0, CafePresenter.newSinceSaved(status(seats = 1, mySeat = true), memory))
        // I gave up my chair, or the memory is from yesterday's table.
        assertEquals(0, CafePresenter.newSinceSaved(status(seats = 5, mySeat = false), memory))
        assertEquals(0, CafePresenter.newSinceSaved(status(seats = 5, mySeat = true), memory.copy(hourStartMs = opens - 24 * hour)))
        assertEquals(0, CafePresenter.newSinceSaved(status(seats = 5, mySeat = true), null))
        assertEquals(0, CafePresenter.newSinceSaved(null, memory))
    }

    @Test
    fun savingRemembersTheCountAndCancellingForgetsIt() = runBlocking {
        val repo = FakeCafeRepository(clock = { opens - 3 * hour })
        repo.otherSeats = 2
        val store = InMemorySeatMemoryStore()

        store.save(CafePresenter.memoryAfterToggle(repo.saveSeat().getOrThrow()))
        assertEquals(SeatMemory(opens, 3), store.load())

        repo.otherSeats = 4
        val later = repo.refresh().getOrThrow()
        assertEquals(2, CafePresenter.newSinceSaved(later, store.load()))
        val state = CafePresenter.present(later, opens - 3 * hour, true, NotificationNudgeState(), false, false, store.load())
        assertEquals(2, state.newSinceSaved)

        store.save(CafePresenter.memoryAfterToggle(repo.cancelSeat().getOrThrow()))
        assertNull(store.load())
    }

    // ── Server data ────────────────────────────────────────────────────────

    private val json = Json { ignoreUnknownKeys = true }

    private fun statusJson(extra: String) = """
        {"server_time_ms":$opens,"is_open":false,
         "next":{"starts_at_ms":$opens,"ends_at_ms":${opens + hour}},
         "seat_hour":{"starts_at_ms":$opens,"ends_at_ms":${opens + hour}}$extra}
    """.trimIndent()

    @Test
    fun statusParsesRewardsAndOlderServersStillWork() {
        val s = json.decodeFromString<CafeStatusDto>(statusJson(
            ""","leaf_multiplier":3,"stamp_minutes":15,"stamps_on_card":4,"stamps_per_card":10"""
        )).toDomain(opens)
        assertEquals(listOf(3, 15, 4, 10), listOf(s.leafMultiplier, s.stampMinutes, s.stampsOnCard, s.stampsPerCard))

        val old = json.decodeFromString<CafeStatusDto>(statusJson("")).toDomain(opens)
        assertEquals(listOf(1, 0, 10), listOf(old.leafMultiplier, old.stampsOnCard, old.stampsPerCard))

        val odd = json.decodeFromString<CafeStatusDto>(statusJson(
            ""","leaf_multiplier":0,"stamps_on_card":40,"stamps_per_card":10"""
        )).toDomain(opens)
        assertEquals(1, odd.leafMultiplier)
        assertEquals(10, odd.stampsOnCard)
    }

    @Test
    fun statusTellsWhatTheFullCardGivesAheadOfTime() {
        val palette = """{"primary":"#8B5A2B","on_primary":"#FFFFFF","primary_container":"#F3D9B9",
            "on_primary_container":"#2E1700","secondary":"#B7791F","on_secondary":"#FFFFFF",
            "secondary_container":"#FCE3B4","on_secondary_container":"#2B1A00","tertiary":"#6B7F4A",
            "on_tertiary":"#FFFFFF","tertiary_container":"#DCE8C3","on_tertiary_container":"#1A2600",
            "surface":"#FFFBF5","on_surface":"#2A2119","background":"#FAF3E8","on_background":"#2A2119",
            "surface_variant":"#EFE2D0","on_surface_variant":"#54473A"}"""
        val theme = json.decodeFromString<CafeStatusDto>(statusJson(
            ""","next_card_reward":"theme","card_leaves":500,"reward_theme_palette":$palette"""
        )).toDomain(opens).nextCardReward
        assertTrue(theme is NextCardReward.Theme)
        assertEquals(Color(0xFF8B5A2B), (theme as NextCardReward.Theme).palette?.primary)

        val leaves = json.decodeFromString<CafeStatusDto>(statusJson(
            ""","next_card_reward":"leaves","card_leaves":500"""
        )).toDomain(opens).nextCardReward
        assertEquals(NextCardReward.Leaves(500), leaves)

        // Older server, or a theme without colours: no preview tile, but never a crash.
        assertNull(json.decodeFromString<CafeStatusDto>(statusJson("")).toDomain(opens).nextCardReward)
        assertEquals(
            NextCardReward.Theme(null),
            json.decodeFromString<CafeStatusDto>(statusJson(""","next_card_reward":"theme"""")).toDomain(opens).nextCardReward
        )

        // The presenter hands it to the stamp row.
        val state = CafePresenter.present(
            status().copy(nextCardReward = NextCardReward.Leaves(500)), opens - 3 * hour, true,
            NotificationNudgeState(), false, false
        )
        assertEquals(NextCardReward.Leaves(500), state.stamps.reward)
    }

    @Test
    fun finishedSessionParsesTheLongTableResult() {
        val base = """"id":"s","user_id":"u","start_time":"t","is_processed":true,"earned_leaves":126"""
        val session = json.decodeFromString<FocusSessionDto>(
            """{$base,"cafe_bonus_leaves":60,"stamp_earned":true,"card_reward":"leaves","card_reward_leaves":500,
               "stamps_on_card":10,"stamps_per_card":10}"""
        ).toDomain()
        assertEquals(LongTableResult(60, true, CardReward.LEAVES, 500, 10, 10), session.longTable)

        val old = json.decodeFromString<FocusSessionDto>("{$base}").toDomain()
        assertEquals(LongTableResult(), old.longTable)
        val theme = json.decodeFromString<FocusSessionDto>("""{$base,"card_reward":"theme","stamp_earned":true}""").toDomain()
        assertEquals(CardReward.THEME, theme.longTable.cardReward)
        val unknown = json.decodeFromString<FocusSessionDto>("""{$base,"card_reward":"hat"}""").toDomain()
        assertNull(unknown.longTable.cardReward)
    }

    // ── Summary ────────────────────────────────────────────────────────────

    @Test
    fun summaryShowsBonusAndStampOrTheCardReward() {
        assertEquals(emptyList<LongTableSummaryLine>(), resolveLongTableSummary(LongTableResult()))
        assertEquals(
            listOf(LongTableSummaryLine.Bonus(40), LongTableSummaryLine.Stamp(4, 10)),
            resolveLongTableSummary(LongTableResult(bonusLeaves = 40, stampEarned = true, stampsOnCard = 4, stampsPerCard = 10))
        )
        // Bonus without a stamp (under 15 minutes at the table).
        assertEquals(listOf(LongTableSummaryLine.Bonus(20)), resolveLongTableSummary(LongTableResult(bonusLeaves = 20)))
        // A full card replaces the stamp line with its reward.
        assertEquals(
            listOf(LongTableSummaryLine.Bonus(40), LongTableSummaryLine.CardTheme),
            resolveLongTableSummary(LongTableResult(40, true, CardReward.THEME, 0, 10, 10))
        )
        assertEquals(
            listOf(LongTableSummaryLine.CardLeaves(500)),
            resolveLongTableSummary(LongTableResult(0, true, CardReward.LEAVES, 500, 10, 10))
        )
        // A stamp without card numbers (older server) shows nothing rather than "0/0".
        assertEquals(emptyList<LongTableSummaryLine>(), resolveLongTableSummary(LongTableResult(stampEarned = true)))
    }

    // ── Pushes ─────────────────────────────────────────────────────────────

    @Test
    fun pushesCarryTheMultiplierAndOldOnesDefaultToOne() {
        assertEquals(
            CafePush.HeadsUp(15, 3),
            CafePushText.parse(mapOf("type" to "cafe_heads_up", "minutes" to "15", "multiplier" to "3"))
        )
        assertEquals(CafePush.Opening(3), CafePushText.parse(mapOf("type" to "cafe_opening", "multiplier" to "3")))
        // An older server's head counts are ignored: most people join after the push, so they mislead.
        assertEquals(
            CafePush.Opening(1),
            CafePushText.parse(mapOf("type" to "cafe_opening", "people" to "1", "seats" to "1"))
        )
        assertEquals(CafePush.Opening(1), CafePushText.parse(mapOf("type" to "cafe_opening", "multiplier" to "-1")))
    }

    // ── Every language ─────────────────────────────────────────────────────

    private val locales = listOf("values", "values-tr", "values-de", "values-es", "values-fr", "values-it")
    private val newKeys = listOf(
        "cafe_push_heads_up_body", "cafe_push_heads_up_body_leaves", "cafe_push_open_body",
        "cafe_push_open_body_leaves", "cafe_line_nobody_yet", "cafe_line_first_is_me", "cafe_line_one_coming",
        "cafe_line_table_set", "cafe_leaves_chip", "cafe_stamps_caption", "cafe_card_reward_theme", "cafe_card_reward_leaves", "summary_long_table_bonus",
        "summary_stamp_collected", "summary_card_theme", "cafe_line_me_and_others", "cafe_line_coming",
        "cafe_line_at_table", "cafe_new_since_saved", "summary_long_table_bonus_value", "summary_card_leaves"
    )
    private val placeholder = Regex("""%(\d\$)?[ds]""")

    private fun entries(locale: String): Map<String, List<String>> {
        val xml = File("src/main/res/$locale/strings.xml").readText()
        val out = mutableMapOf<String, List<String>>()
        Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(xml)
            .forEach { out[it.groupValues[1]] = listOf(it.groupValues[2]) }
        Regex("""<plurals name="([^"]+)">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            out[m.groupValues[1]] = Regex("""<item quantity="[a-z]+">(.*?)</item>""").findAll(m.groupValues[2]).map { it.groupValues[1] }.toList()
        }
        return out
    }

    @Test
    fun everyLanguageHasTheLongTableStringsWithTheSamePlaceholders() {
        val english = entries("values")
        for (locale in locales) {
            val strings = entries(locale)
            for (key in newKeys) {
                val values = strings[key]
                assertTrue("$locale is missing $key", values != null && values.isNotEmpty())
                val expected = placeholder.findAll(english.getValue(key).last()).map { it.value }.toSet()
                for (value in values!!) {
                    assertEquals("$locale $key placeholders", expected, placeholder.findAll(value).map { it.value }.toSet())
                    // An unescaped apostrophe breaks the build (aapt) in French and Italian.
                    assertTrue("$locale $key has an unescaped apostrophe", !Regex("""(?<!\\)'""").containsMatchIn(value))
                }
            }
            assertTrue("$locale still has the old seat count", "cafe_seats_saved" !in strings)
            // Pushes never carry a head count: one wording each, no plurals, at most the multiplier.
            for (key in listOf("cafe_push_heads_up_body", "cafe_push_open_body")) {
                assertEquals("$locale $key is a single string", 1, strings.getValue(key).size)
                assertTrue("$locale $key has a count", !placeholder.containsMatchIn(strings.getValue(key).single()))
            }
        }
    }
}
