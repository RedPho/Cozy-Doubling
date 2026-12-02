package com.grepho.cozydoubling.core.notifications

/** A café hour push, read from the FCM data the server sends ("cafe_heads_up" / "cafe_opening"). */
sealed class CafePush {
    data class HeadsUp(val minutes: Int, val seats: Int) : CafePush()
    data class Opening(val people: Int) : CafePush()
}

object CafePushText {
    /** Null for anything that is not a café push (friend pushes keep their own path). */
    fun parse(data: Map<String, String>): CafePush? = when (data["type"]) {
        "cafe_heads_up" -> CafePush.HeadsUp(
            minutes = data["minutes"]?.toIntOrNull()?.takeIf { it > 0 } ?: 15,
            seats = data["seats"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        )
        "cafe_opening" -> CafePush.Opening(
            people = data["people"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        )
        else -> null
    }
}
