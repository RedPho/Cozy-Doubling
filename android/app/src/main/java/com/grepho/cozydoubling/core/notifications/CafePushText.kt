package com.grepho.cozydoubling.core.notifications

/**
 * A café hour ("Shared focus hour", [CAFE-08]) push, read from the FCM data the server sends ("cafe_heads_up" /
 * "cafe_opening").
 *
 * No head counts: the pushes go out before most people sit down (many join because of the push),
 * so a count would nearly always read "1 person". [multiplier] is the Leaves multiplier at the
 * table (1 from servers that predate it); any "seats"/"people" an older server sends is ignored.
 */
sealed class CafePush {
    data class HeadsUp(val minutes: Int, val multiplier: Int = 1) : CafePush()
    /** [endsAtMs] lets the phone say "until 22:00" in its own time zone; null from older servers. */
    data class Opening(val multiplier: Int = 1, val endsAtMs: Long? = null) : CafePush()
}

object CafePushText {
    /** Null for anything that is not a café push (friend pushes keep their own path). */
    fun parse(data: Map<String, String>): CafePush? = when (data["type"]) {
        "cafe_heads_up" -> CafePush.HeadsUp(
            minutes = data["minutes"]?.toIntOrNull()?.takeIf { it > 0 } ?: 15,
            multiplier = multiplier(data)
        )
        "cafe_opening" -> CafePush.Opening(
            multiplier = multiplier(data),
            endsAtMs = data["hour_end_ms"]?.toLongOrNull()?.takeIf { it > 0 }
        )
        else -> null
    }

    private fun multiplier(data: Map<String, String>): Int = data["multiplier"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
}
