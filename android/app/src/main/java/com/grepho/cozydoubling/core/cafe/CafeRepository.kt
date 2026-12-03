package com.grepho.cozydoubling.core.cafe

import com.grepho.cozydoubling.core.theming.ThemePalette
import kotlinx.coroutines.flow.StateFlow

/** One café hour, as epoch milliseconds (UTC instants; shown in the phone's own timezone). */
data class CafeHourWindow(
    val startsAtMs: Long,
    val endsAtMs: Long
)

/**
 * What the server said about café hours ("Shared focus hour" in the app, [CAFE-08]), plus how far the phone's clock is off from the server's,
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
    /** Shared focus hour rewards ([CAFE-06], [CAFE-07]): Leaves per focus minute during the hour. */
    val leafMultiplier: Int = 1,
    /** Focus minutes at the table that earn that hour's stamp. */
    val stampMinutes: Int = 15,
    /** The caller's own loyalty card. */
    val stampsOnCard: Int = 0,
    val stampsPerCard: Int = 10,
    /** What filling this card gives, shown ahead of time ([CAFE-07]); null from older servers. */
    val nextCardReward: NextCardReward? = null,
    /**
     * Initials of up to 4 people in the room, after blocks both ways ([CAFE-08]). The server sends
     * them only while the hour is on; empty from older servers, and the card then shows the count only.
     */
    val faces: List<CafeFace> = emptyList()
)

/** One person in the room as the Home card shows them: initials and a colour, never a name or id. */
data class CafeFace(val initials: String, val colorSeed: Int)

sealed class NextCardReward {
    /** The Long Table theme (the reward keeps that name); [palette] shows its real colours (null if unknown). */
    data class Theme(val palette: ThemePalette?) : NextCardReward()
    data class Leaves(val amount: Int) : NextCardReward()
}

interface CafeRepository {
    /** Latest known status; null until the first successful refresh. */
    val status: StateFlow<CafeStatus?>

    suspend fun refresh(): Result<CafeStatus>
    suspend fun saveSeat(): Result<CafeStatus>
    suspend fun cancelSeat(): Result<CafeStatus>
}
