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
    /** serverTime - deviceTime when this status arrived. Add it to the device clock. */
    val clockOffsetMs: Long = 0
)

interface CafeRepository {
    /** Latest known status; null until the first successful refresh. */
    val status: StateFlow<CafeStatus?>

    suspend fun refresh(): Result<CafeStatus>
    suspend fun saveSeat(): Result<CafeStatus>
    suspend fun cancelSeat(): Result<CafeStatus>
}
