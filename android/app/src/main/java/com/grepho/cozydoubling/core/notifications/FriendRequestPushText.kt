package com.grepho.cozydoubling.core.notifications

/** A friend request push ([SOC-09]), read from the FCM data the server sends. */
sealed class FriendRequestPush {
    /** Shown on the phone; null when the sender has no usable name. */
    abstract val name: String?

    /** Replaces an earlier push from the same person instead of stacking ("friend:<sender id>"). */
    abstract val tag: String

    data class Received(override val name: String?, override val tag: String) : FriendRequestPush()
    data class Accepted(override val name: String?, override val tag: String) : FriendRequestPush()
}

object FriendRequestPushText {
    /** Null for anything that is not a friend request push (café and room-entry pushes keep their own path). */
    fun parse(data: Map<String, String>): FriendRequestPush? {
        val name = data["name"]?.trim()?.takeIf { it.isNotEmpty() }
        val tag = data["tag"]?.takeIf { it.isNotBlank() } ?: "friend"
        return when (data["type"]) {
            "friend_request" -> FriendRequestPush.Received(name, tag)
            "friend_accepted" -> FriendRequestPush.Accepted(name, tag)
            else -> null
        }
    }
}
