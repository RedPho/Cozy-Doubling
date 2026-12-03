package com.grepho.cozydoubling

import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.NextCardReward
import com.grepho.cozydoubling.core.cafe.CafeFace
import com.grepho.cozydoubling.core.notifications.CafePush
import com.grepho.cozydoubling.core.notifications.CafePushText
import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import com.grepho.cozydoubling.data.remote.CafeStatusDto
import com.grepho.cozydoubling.data.remote.FocusSessionDto
import com.grepho.cozydoubling.features.cafe.CafePresenter
import com.grepho.cozydoubling.features.cafe.PeopleLine
import com.grepho.cozydoubling.features.cafe.StampRow
import com.grepho.cozydoubling.features.room.CardReward
import com.grepho.cozydoubling.features.room.LongTableResult
import com.grepho.cozydoubling.features.summary.LongTableSummaryLine
import com.grepho.cozydoubling.features.summary.resolveLongTableSummary
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/** [CAFE-06] 3× Leaves, [CAFE-07] the stamp card and [CAFE-08] the shared focus hour data and wording, on the phone. */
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

    @Test
    fun presenterFillsLineChipsAndCupsFromTheStatus() {
        val state = CafePresenter.present(
            status(seats = 3, mySeat = true, onCard = 4), opens - 3 * hour, true, NotificationNudgeState(), false, false
        )
        assertEquals(PeopleLine.MeAndOthers(2), state.peopleLine)
        assertEquals(3, state.leafMultiplier)
        assertEquals(StampRow(filled = 4, total = 10, stampMinutes = 15), state.stamps)
    }

    @Test
    fun theRemovedSinceYouSavedChipLeavesNoTrace() {
        // [CAFE-08]: no string, test, preference or code refers to the "+N since you saved" chip any more.
        val roots = listOf(File("src/main"), File("app/src/main")).filter { it.isDirectory }
        val hits = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
                .filter { f -> f.readText().let { it.contains("since_saved") || it.contains("SinceSaved") || it.contains("SeatMemory") || it.contains("since you saved") } }
                .map { it.path }.toList()
        }
        assertTrue("Still refers to the removed chip: $hits", hits.isEmpty())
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
    fun statusParsesFacesAndOlderServersShowTheCountOnly() {
        val s = json.decodeFromString<CafeStatusDto>(statusJson(
            ""","people_in_room":7,"faces":[{"initials":"AL","color_seed":3},{"initials":"g","color_seed":-1},
               {"initials":"","color_seed":2},{"initials":"BKX","color_seed":12},{"initials":"M","color_seed":0},
               {"initials":"Z","color_seed":1}]"""
        )).toDomain(opens)
        // At most 4, never empty initials, at most two letters, colour seeds kept in range.
        assertEquals(listOf(CafeFace("AL", 3), CafeFace("g", 7), CafeFace("BK", 4), CafeFace("M", 0)), s.faces)

        val old = json.decodeFromString<CafeStatusDto>(statusJson(""","people_in_room":7""")).toDomain(opens)
        assertEquals(emptyList<CafeFace>(), old.faces)
        val during = old.copy(isOpen = true, current = today, next = today)
        val state = CafePresenter.present(during, opens + 20 * minute, true, NotificationNudgeState(), false, false)
        assertEquals(PeopleLine.Focusing(7), state.peopleLine)
        assertEquals(emptyList<CafeFace>(), state.faces)
        assertEquals(0, state.moreFaces)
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

        // [CAFE-08]: a new account's first session; older servers never say so.
        val first = json.decodeFromString<FocusSessionDto>("""{$base,"first_session":true}""").toDomain()
        assertTrue(first.longTable.firstSession)
        assertTrue(!old.longTable.firstSession)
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

    @Test
    fun aNewAccountsFirstSummaryMentionsTheSharedFocusHourOnce() {
        val first = LongTableResult(firstSession = true)
        assertEquals(listOf(LongTableSummaryLine.SharedHourInvite(opens)), resolveLongTableSummary(first, opens))
        // Not on later sessions, and not when the hour is not known yet.
        assertEquals(emptyList<LongTableSummaryLine>(), resolveLongTableSummary(LongTableResult(), opens))
        assertEquals(emptyList<LongTableSummaryLine>(), resolveLongTableSummary(first, null))
        // After the rewards, never instead of them.
        assertEquals(
            listOf(LongTableSummaryLine.Bonus(40), LongTableSummaryLine.SharedHourInvite(opens)),
            resolveLongTableSummary(LongTableResult(bonusLeaves = 40, firstSession = true), opens)
        )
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
        // [CAFE-08]: the end of the hour, so the phone can say "until 22:00" in its own time zone.
        assertEquals(
            CafePush.Opening(3, opens + hour),
            CafePushText.parse(mapOf("type" to "cafe_opening", "multiplier" to "3", "hour_end_ms" to "${opens + hour}"))
        )
        assertEquals(CafePush.Opening(3, null), CafePushText.parse(mapOf("type" to "cafe_opening", "multiplier" to "3", "hour_end_ms" to "x")))
    }

    // ── Every language ─────────────────────────────────────────────────────

    private val locales = listOf("values", "values-tr", "values-de", "values-es", "values-fr", "values-it")
    private val newKeys = listOf(
        "cafe_name", "cafe_next_tonight", "cafe_next_today", "cafe_next_tomorrow", "cafe_starts_in", "cafe_on_now",
        "cafe_people_said", "cafe_me_and_others_said", "cafe_reward_between", "cafe_reward_until", "cafe_focusing_now",
        "cafe_more_faces", "cafe_save_seat", "cafe_seat_saved", "cafe_leaves_chip", "cafe_stamp_chip", "cafe_new_person_hint",
        "cafe_nudge_line", "cafe_nudge_turn_on", "cafe_nudge_not_now", "cafe_sheet_description", "cafe_sheet_cities",
        "cafe_city_london", "cafe_city_berlin", "cafe_city_istanbul", "cafe_city_new_york", "cafe_city_los_angeles", "cafe_city_tokyo",
        "cafe_sheet_whos_coming", "cafe_sheet_why_come", "cafe_why_leaves", "cafe_why_stamp", "cafe_stamps_count",
        "cafe_card_reward_theme", "cafe_card_reward_leaves", "cafe_room_open", "cafe_room_next",
        "home_start_focusing", "home_prompt_soon", "home_prompt_on",
        "settings_label_cafe_push", "settings_cafe_push_subtitle", "settings_notifications_off",
        "notif_channel_cafe_name", "notif_channel_cafe_desc", "cafe_push_heads_up_title", "cafe_push_open_title",
        "cafe_push_heads_up_body", "cafe_push_heads_up_body_leaves", "cafe_push_open_body", "cafe_push_open_body_leaves",
        "summary_long_table_bonus", "summary_stamp_collected", "summary_card_theme", "summary_long_table_bonus_value",
        "summary_card_leaves", "summary_shared_hour_invite"
    )
    /** Counts that are words go through plurals ([CAFE-08]). */
    private val pluralKeys = listOf(
        "cafe_people_said", "cafe_me_and_others_said", "cafe_focusing_now", "cafe_nudge_line", "cafe_why_stamp",
        "cafe_push_heads_up_title", "cafe_card_reward_leaves", "summary_long_table_bonus_value", "summary_card_leaves"
    )
    /** The event's old name in each language; the reward theme keeps it. */
    private val oldEventName = mapOf(
        "values" to "Long Table", "values-tr" to "Uzun Masa", "values-de" to "Tisch", "values-es" to "mesa larga",
        "values-fr" to "grande table", "values-it" to "tavola lunga"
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
            for (key in pluralKeys) {
                assertTrue("$locale $key is not a plural", strings.getValue(key).size >= 2)
            }
            // "The Long Table" no longer names the event; it still names the reward theme.
            val oldName = oldEventName.getValue(locale)
            val named = Regex("""\b${Regex.escape(oldName)}""", RegexOption.IGNORE_CASE)
            val stillNamed = strings.filter { (key, values) -> key != "summary_card_theme" && values.any { named.containsMatchIn(it) } }.keys
            assertTrue("$locale still calls the event $oldName in $stillNamed", stillNamed.isEmpty())
            assertTrue("$locale lost the theme name", named.containsMatchIn(strings.getValue("summary_card_theme").single()))
            // No "chair" metaphor or "+N since you saved" left.
            for (gone in listOf("cafe_new_since_saved", "cafe_line_coming", "cafe_cancel_seat", "cafe_stamps_caption")) {
                assertTrue("$locale still has $gone", gone !in strings)
            }
            // Pushes never carry a head count: one wording each, no plurals, at most the multiplier.
            for (key in listOf("cafe_push_heads_up_body", "cafe_push_open_body")) {
                assertEquals("$locale $key is a single string", 1, strings.getValue(key).size)
                assertTrue("$locale $key has a count", !placeholder.containsMatchIn(strings.getValue(key).single()))
            }
        }
    }
}
