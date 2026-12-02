package com.grepho.cozydoubling.features.friends

/** What a successful friend request did ([SOC-01]): it was sent, or it accepted the other person's request. */
enum class FriendRequestResult { SENT, ACCEPTED }

/** Why a friend request was refused. The app shows each one in the phone's language ([UI-02]). */
enum class FriendRequestFailure { EMPTY_CODE, NOT_FOUND, SELF, YOU_BLOCKED, UNAVAILABLE, ALREADY_FRIENDS, ALREADY_SENT }

class FriendRequestException(val failure: FriendRequestFailure) : Exception("Friend request refused: $failure")

/** What "Add friend" on someone's focus room card offers ([SOC-10]). */
enum class RoomFriendAction { ADD, REQUESTED, FRIENDS }

/** Already friends wins; then a request sent from the room this session; otherwise the card offers "Add friend". */
fun roomFriendAction(userId: String, friendIds: Set<String>, requestedIds: Set<String>): RoomFriendAction = when (userId) {
    in friendIds -> RoomFriendAction.FRIENDS
    in requestedIds -> RoomFriendAction.REQUESTED
    else -> RoomFriendAction.ADD
}
