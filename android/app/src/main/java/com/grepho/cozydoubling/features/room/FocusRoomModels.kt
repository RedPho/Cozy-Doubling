package com.grepho.cozydoubling.features.room

import kotlinx.serialization.Serializable

@Serializable
data class FocusTask(
    val id: String,
    val text: String,
    val isCompleted: Boolean = false
)

/**
 * Presence payload — full participant identity + task state.
 * Tracked via room presence updates and received via participant streams.
 * Updated throttled (at most once per ~10 s) to avoid flooding.
 */
data class ParticipantPresence(
    val id: String,
    val name: String = "Cozy Doubler",
    val activeTaskText: String? = "",
    val completedTasks: Int = 0,
    val totalTasks: Int = 0
) {
    val displayTaskText: String get() = if (activeTaskText.isNullOrBlank()) "Focusing" else activeTaskText
}


data class RoomParticipant(
    val id: String,
    val name: String,
    val activeTaskText: String,
    val completedTasks: Int,
    val totalTasks: Int,
)

data class FocusSession(
    val id: String,
    val userId: String,
    val startTime: String,
    val endTime: String? = null,
    val tasksCompleted: Int = 0,
    val earnedLeaves: Long = 0,
    val isProcessed: Boolean = false,
    val durationMinutes: Int = 0,
    val endReason: String? = null,
    val wasCapped: Boolean = false,
    val longTable: LongTableResult = LongTableResult()
)

enum class CardReward { THEME, LEAVES }

/** What a finished session earned at The Long Table ([CAFE-06], [CAFE-07]). */
data class LongTableResult(
    /** Extra Leaves for minutes at the table; already counted in earnedLeaves. */
    val bonusLeaves: Long = 0,
    val stampEarned: Boolean = false,
    /** Set when this session filled the card. */
    val cardReward: CardReward? = null,
    val cardRewardLeaves: Long = 0,
    val stampsOnCard: Int? = null,
    val stampsPerCard: Int? = null
)

sealed class RoomSessionEvent {
    data class SessionEndedByServer(
        val sessionId: String,
        val reason: String
    ) : RoomSessionEvent()

    data class SessionTimeSynced(
        val sessionId: String,
        val activeSeconds: Int,
        val forceSync: Boolean = false
    ) : RoomSessionEvent()
}

data class FocusRoomUiState(
    val tasks: List<FocusTask> = emptyList(),
    val activeTaskId: String? = null,
    val otherParticipants: List<RoomParticipant> = emptyList(),
    val sessionStartEpochMs: Long = System.currentTimeMillis(),
    val connectionStatus: RoomConnectionStatus = RoomConnectionStatus.CONNECTING
)
