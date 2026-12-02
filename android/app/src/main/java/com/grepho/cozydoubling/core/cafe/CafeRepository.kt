package com.grepho.cozydoubling.core.cafe

import com.grepho.cozydoubling.core.theming.ThemePalette
import kotlinx.coroutines.flow.StateFlow

/** One café hour, as epoch milliseconds (UTC instants; shown in the phone's own timezone). */
data class CafeHourWindow(
    val startsAtMs: Long,
    val endsAtMs: Long
)

/**
 * What the server said about café hours ("The Long Table" in the app), plus how far the phone's clock is off from the server's,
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
    val clockOffsetMs: Long = 0,
    /** The Long Table rewards ([CAFE-06], [CAFE-07]): Leaves per focus minute at the table. */
    val leafMultiplier: Int = 1,
    /** Focus minutes at the table that earn that hour's stamp. */
    val stampMinutes: Int = 15,
    /** The caller's own loyalty card. */
    val stampsOnCard: Int = 0,
    val stampsPerCard: Int = 10,
    /** What filling this card gives, shown ahead of time ([CAFE-07]); null from older servers. */
    val nextCardReward: NextCardReward? = null
)

sealed class NextCardReward {
    /** The Long Table theme; [palette] lets the card show its real colours (null if unknown). */
    data class Theme(val palette: ThemePalette?) : NextCardReward()
    data class Leaves(val amount: Int) : NextCardReward()
}

/** How many chairs were saved when I saved mine, for "+2 since you saved" ([CAFE-05]). Phone only. */
data class SeatMemory(val hourStartMs: Long, val seatsWhenSaved: Int)

interface SeatMemoryStore {
    fun load(): SeatMemory?
    fun save(memory: SeatMemory?)
}

interface CafeRepository {
    /** Latest known status; null until the first successful refresh. */
    val status: StateFlow<CafeStatus?>

    suspend fun refresh(): Result<CafeStatus>
    suspend fun saveSeat(): Result<CafeStatus>
    suspend fun cancelSeat(): Result<CafeStatus>
}
