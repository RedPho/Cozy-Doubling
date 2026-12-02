package com.grepho.cozydoubling.features.friends

import com.grepho.cozydoubling.core.profile.Profile
import kotlinx.coroutines.flow.StateFlow

interface FriendsRepository {
    val friends: StateFlow<List<FriendUiState>>
    val pendingRequests: StateFlow<List<Profile>>

    /** Throws [FriendRequestException] when the request is refused for a reason the user can act on. */
    suspend fun sendFriendRequest(playerTag: String): FriendRequestResult
    /** "Add friend" on a focus room card, where only the user id is known ([SOC-10]). Same outcomes as [sendFriendRequest]. */
    suspend fun sendFriendRequestToUser(userId: String): FriendRequestResult
    suspend fun acceptFriendRequest(senderId: String)
    suspend fun rejectFriendRequest(senderId: String)
    suspend fun removeFriend(friendId: String)
    suspend fun refresh()
    suspend fun fetchIncomingRequests(): List<Profile>
    suspend fun fetchFriendsWithStories(): List<FriendUiState>
}
