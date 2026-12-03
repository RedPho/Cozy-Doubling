package com.grepho.cozydoubling.features.summary

import com.grepho.cozydoubling.features.room.CardReward
import com.grepho.cozydoubling.features.room.LongTableResult

data class SummaryUiState(
    val focusedMinutes: Int = 0,
    val tasksFinished: Int = 0,
    val leavesEarned: Int = 0,
    val endReason: String? = null,
    val wasCapped: Boolean = false,
    val isLoading: Boolean = false,
    val wasInterrupted: Boolean = false,
    val loadError: Boolean = false,
    val longTable: LongTableResult = LongTableResult(),
    /** When the shared focus hour starts, for a new account's first summary ([CAFE-08]); null hides it. */
    val sharedHourStartsAtMs: Long? = null
)

/** What the summary says about the shared focus hour ([CAFE-06], [CAFE-07], [CAFE-08]), in order. */
sealed class LongTableSummaryLine {
    data class Bonus(val leaves: Int) : LongTableSummaryLine()
    data class Stamp(val onCard: Int, val perCard: Int) : LongTableSummaryLine()
    object CardTheme : LongTableSummaryLine()
    data class CardLeaves(val leaves: Int) : LongTableSummaryLine()
    /** "Every day at 21:00 there's a shared focus hour. Anyone can drop in." (first session only). */
    data class SharedHourInvite(val startsAtMs: Long) : LongTableSummaryLine()
}

/** A full card replaces the stamp line with its reward; nothing at all for a session away from the table. */
fun resolveLongTableSummary(result: LongTableResult, sharedHourStartsAtMs: Long? = null): List<LongTableSummaryLine> {
    val lines = mutableListOf<LongTableSummaryLine>()
    if (result.bonusLeaves > 0) lines += LongTableSummaryLine.Bonus(result.bonusLeaves.toInt())
    when (result.cardReward) {
        CardReward.THEME -> lines += LongTableSummaryLine.CardTheme
        CardReward.LEAVES -> lines += LongTableSummaryLine.CardLeaves(result.cardRewardLeaves.toInt())
        null -> {
            val onCard = result.stampsOnCard
            val perCard = result.stampsPerCard
            if (result.stampEarned && onCard != null && perCard != null && perCard > 0) {
                lines += LongTableSummaryLine.Stamp(onCard.coerceIn(0, perCard), perCard)
            }
        }
    }
    if (result.firstSession && sharedHourStartsAtMs != null) {
        lines += LongTableSummaryLine.SharedHourInvite(sharedHourStartsAtMs)
    }
    return lines
}

enum class SummaryHeaderKind {
    NORMAL,
    APP_CLOSED,
    ABANDONED
}

enum class SummaryNoticeKind {
    NONE,
    APP_CLOSED,
    ABANDONED_DISCONNECT,
    OFFLINE_GAP,
    CAPPED_MAX_DURATION,
    LOAD_ERROR
}

data class SummaryPresentation(
    val headerKind: SummaryHeaderKind,
    val noticeKind: SummaryNoticeKind,
    val showNoticeAtTop: Boolean
)

fun resolveSummaryPresentation(uiState: SummaryUiState): SummaryPresentation {
    val headerKind = when {
        uiState.endReason == "abandoned_disconnect" -> SummaryHeaderKind.ABANDONED
        uiState.endReason == "app_closed" || uiState.wasInterrupted -> SummaryHeaderKind.APP_CLOSED
        else -> SummaryHeaderKind.NORMAL
    }
    val noticeKind = when {
        uiState.loadError -> SummaryNoticeKind.LOAD_ERROR
        uiState.endReason == "app_closed" -> SummaryNoticeKind.APP_CLOSED
        uiState.endReason == "abandoned_disconnect" -> SummaryNoticeKind.ABANDONED_DISCONNECT
        uiState.endReason == "capped_max_duration" -> SummaryNoticeKind.CAPPED_MAX_DURATION
        uiState.endReason == "completed_with_offline_gap" || uiState.wasCapped -> SummaryNoticeKind.OFFLINE_GAP
        uiState.wasInterrupted -> SummaryNoticeKind.APP_CLOSED
        else -> SummaryNoticeKind.NONE
    }
    val showNoticeAtTop = noticeKind in setOf(
        SummaryNoticeKind.APP_CLOSED,
        SummaryNoticeKind.ABANDONED_DISCONNECT,
        SummaryNoticeKind.LOAD_ERROR
    )
    return SummaryPresentation(
        headerKind = headerKind,
        noticeKind = noticeKind,
        showNoticeAtTop = showNoticeAtTop
    )
}