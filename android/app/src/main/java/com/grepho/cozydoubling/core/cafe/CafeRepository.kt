package com.grepho.cozydoubling.core.cafe

import kotlinx.coroutines.flow.StateFlow

/** One café hour, as epoch milliseconds (UTC instants; shown in the phone's own timezone). */
data class CafeHourWindow(
    val startsAtMs: Long,
    val endsAtMs: Long
)

/**
 * What the server said about café hours, plus how far the phone's clock is off from the server's,
 * so countdowns stay right on phones with a wrong clock.
 */
data class CafeStatus(
    val isOpen: Boolean,
    val current: CafeHourWindow?,
    val next: CafeHourWindow,
    val headsUpMinutes: Int,
    val peopleInRoom: Int,
    val seatHour: CafeHourWindow,
    val seatsSaved: Int,
    val mySeat: Boolean,
    val pushEnabled: Boolean,
    /** serverTime - deviceTime when this status arrived. Add it to the device clock. */
    val clockOffsetMs: Long = 0
)

interface CafeRepository {
    /** Latest known status; null until the first successful refresh. */
    val status: StateFlow<CafeStatus?>

    suspend fun refresh(): Result<CafeStatus>
    suspend fun saveSeat(): Result<CafeStatus>
    suspend fun cancelSeat(): Result<CafeStatus>
    suspend fun setPushEnabled(enabled: Boolean): Result<CafeStatus>
}

/** Remembers when the "turn on notifications" banner was waved away (local to this phone). */
data class NotificationNudgeState(
    val dismissCount: Int = 0,
    val lastDismissedAtMs: Long = 0
)

interface NotificationNudgeStore {
    fun load(): NotificationNudgeState
    fun save(state: NotificationNudgeState)
}
