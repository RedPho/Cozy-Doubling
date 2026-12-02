package com.grepho.cozydoubling.features.friends

/** What a successful friend request did ([SOC-01]): it was sent, or it accepted the other person's request. */
enum class FriendRequestResult { SENT, ACCEPTED }

/** Why a friend request was refused. The app shows each one in the phone's language ([UI-02]). */
enum class FriendRequestFailure { EMPTY_CODE, NOT_FOUND, SELF, YOU_BLOCKED, UNAVAILABLE, ALREADY_FRIENDS, ALREADY_SENT }

class FriendRequestException(val failure: FriendRequestFailure) : Exception("Friend request refused: $failure")
