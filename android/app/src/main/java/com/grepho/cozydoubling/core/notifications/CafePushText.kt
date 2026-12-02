package com.grepho.cozydoubling.core.notifications

/** A café hour ("The Long Table") push, read from the FCM data the server sends ("cafe_heads_up" / "cafe_opening"). */
sealed class CafePush {
    /** [multiplier] is the Long Table Leaves multiplier (1 from servers that predate it). */
    data class HeadsUp(val minutes: Int, val seats: Int, val multiplier: Int = 1) : CafePush()
    data class Opening(val people: Int, val multiplier: Int = 1) : CafePush()
}

object CafePushText {
    /** Null for anything that is not a café push (friend pushes keep their own path). */
    fun parse(data: Map<String, String>): CafePush? = when (data["type"]) {
        "cafe_heads_up" -> CafePush.HeadsUp(
            minutes = data["minutes"]?.toIntOrNull()?.takeIf { it > 0 } ?: 15,
            seats = data["seats"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            multiplier = multiplier(data)
        )
        "cafe_opening" -> CafePush.Opening(
            people = data["people"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            multiplier = multiplier(data)
        )
        else -> null
    }

    private fun multiplier(data: Map<String, String>): Int = data["multiplier"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
}
