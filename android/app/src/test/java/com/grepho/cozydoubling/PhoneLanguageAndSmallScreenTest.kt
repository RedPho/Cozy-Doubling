package com.grepho.cozydoubling

import androidx.compose.ui.unit.dp
import com.grepho.cozydoubling.core.profile.Profile
import com.grepho.cozydoubling.data.remote.ActionMessageDto
import com.grepho.cozydoubling.data.remote.friendRequestFailureOf
import com.grepho.cozydoubling.data.remote.friendRequestResultOf
import com.grepho.cozydoubling.features.friends.FriendRequestFailure
import com.grepho.cozydoubling.features.friends.FriendRequestResult
import com.grepho.cozydoubling.features.friends.messageFor
import com.grepho.cozydoubling.features.journey.toUiState
import com.grepho.cozydoubling.features.room.taskListMaxHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [UI-02] Everything the app says shows in the phone's language, and every screen fits short screens
 * (landscape phones and tablets, large font): nothing is cut off under the bottom bar.
 */
class PhoneLanguageAndSmallScreenTest {

    @Test
    fun everyServerFriendRequestCodeBecomesAFailureTheAppTranslates() {
        val codes = mapOf(
            "friend_code_empty" to FriendRequestFailure.EMPTY_CODE,
            "friend_code_not_found" to FriendRequestFailure.NOT_FOUND,
            "friend_self" to FriendRequestFailure.SELF,
            "friend_you_blocked" to FriendRequestFailure.YOU_BLOCKED,
            "friend_unavailable" to FriendRequestFailure.UNAVAILABLE,
            "friend_already_friends" to FriendRequestFailure.ALREADY_FRIENDS,
            "friend_already_sent" to FriendRequestFailure.ALREADY_SENT,
        )
        codes.forEach { (code, failure) -> assertEquals(code, failure, friendRequestFailureOf(code)) }
        assertEquals("every failure has a server code", FriendRequestFailure.entries.toSet(), codes.values.toSet())
        assertNull(friendRequestFailureOf("something_new"))
    }

    @Test
    fun everyFriendRequestOutcomeHasItsOwnMessage() {
        val failureMessages = FriendRequestFailure.entries.map { messageFor(it) }
        assertEquals(failureMessages.size, failureMessages.toSet().size)
        val resultMessages = FriendRequestResult.entries.map { messageFor(it) }
        assertEquals(resultMessages.size, resultMessages.toSet().size)
        assertTrue((failureMessages + resultMessages).all { it != 0 })
        assertEquals(R.string.friends_request_sent, messageFor(FriendRequestResult.SENT))
    }

    @Test
    fun friendRequestResultReadsTheServerResultAndFallsBackForOlderServers() {
        assertEquals(FriendRequestResult.SENT, friendRequestResultOf(ActionMessageDto(result = "sent")))
        assertEquals(FriendRequestResult.ACCEPTED, friendRequestResultOf(ActionMessageDto(result = "accepted")))
        assertEquals(FriendRequestResult.ACCEPTED, friendRequestResultOf(ActionMessageDto(message = "Friend request accepted!")))
        assertEquals(FriendRequestResult.SENT, friendRequestResultOf(ActionMessageDto(message = "Friend request sent!")))
        assertEquals(FriendRequestResult.SENT, friendRequestResultOf(ActionMessageDto()))
    }

    @Test
    fun journeyShowsNoEnglishPlaceholderBeforeTheProfileLoads() {
        val loading = toUiState(null)
        assertEquals("", loading.username)
        assertEquals(0, loading.totalLeaves)
        assertEquals(0, loading.totalFocusMinutes)

        val loaded = toUiState(
            Profile(id = "u1", displayName = "İlayda", playerTag = "ILAY0001", leaves = 2984, totalMinutesFocused = 125)
        )
        assertEquals("İlayda", loaded.username)
        assertEquals(2984, loaded.totalLeaves)
        assertEquals(125, loaded.totalFocusMinutes)
    }

    @Test
    fun theTaskListLeavesRoomForTheFocusRoomOnShortScreens() {
        assertEquals(90.dp, taskListMaxHeight(360.dp)) // landscape phone
        assertEquals(240.dp, taskListMaxHeight(2000.dp)) // tall phone: unchanged
        assertEquals(72.dp, taskListMaxHeight(200.dp)) // always room for one task row
    }

    @Test
    fun fullScreenPagesScroll() {
        // Pages whose content is a plain Column must scroll, or text falls off short screens.
        val pages = listOf(
            "features/journey/JourneyPage.kt",
            "features/home/HomePage.kt",
            "features/settings/SettingsPage.kt",
            "features/auth/LoginPage.kt",
            "features/summary/SummaryPage.kt",
            "core/components/ConnectionErrorDialog.kt",
        )
        val missing = pages.filterNot { sourceRoot.resolve(it).readText().contains(".verticalScroll(") }
        assertTrue("These pages do not scroll: $missing", missing.isEmpty())
    }

    @Test
    fun screensAndViewModelsHaveNoHardCodedEnglish() {
        val patterns = listOf(
            Regex("""\bText\(\s*"[A-Za-z]"""),
            Regex("""\b(text|title|contentDescription|placeholder)\s*=\s*"[A-Za-z]"""),
            Regex("""\b(tryEmit|emit|onResult|onError)\(\s*""""),
            Regex("""\?:\s*"[A-Z][a-z]+[ .!]"""),
        )
        // A default display name is a name, not a sentence to translate.
        val allowed = listOf(""""Cozy Doubler"""")
        val violations = sourceRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.relativeTo(sourceRoot).invariantSeparatorsPath.let { p -> p.startsWith("features/") || p.startsWith("core/") } }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    val code = line.trim()
                    val isComment = code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")
                    val hit = !isComment && !code.contains("println(") && allowed.none { code.contains(it) } &&
                        patterns.any { it.containsMatchIn(code) }
                    if (hit) "${file.relativeTo(sourceRoot).invariantSeparatorsPath}:${index + 1}: $code" else null
                }
            }
            .toList()
        assertTrue("Move these to strings.xml:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    private val sourceRoot: File by lazy {
        listOf(File("src/main/java/com/grepho/cozydoubling"), File("app/src/main/java/com/grepho/cozydoubling"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate Android source root from ${File(".").absolutePath}")
    }
}
