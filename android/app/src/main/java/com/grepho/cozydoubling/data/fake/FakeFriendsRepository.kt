package com.grepho.cozydoubling.data.fake

import com.grepho.cozydoubling.features.friends.FriendRequestException
import com.grepho.cozydoubling.features.friends.FriendRequestFailure
import com.grepho.cozydoubling.features.friends.FriendRequestResult
import com.grepho.cozydoubling.core.profile.Profile
import com.grepho.cozydoubling.core.profile.ProfileRepository
import com.grepho.cozydoubling.core.safety.SafetyRepository
import com.grepho.cozydoubling.features.friends.FriendUiState
import com.grepho.cozydoubling.features.friends.FriendsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class FakeFriendsRepository(
    private val profileRepository: ProfileRepository,
    private val safetyRepository: SafetyRepository? = null
) : FriendsRepository {

    private val now = System.currentTimeMillis()

    private val _friends = MutableStateFlow(
        listOf(
            FriendUiState(
                id = "friend_sam",
                name = "Sam",
                playerTag = "SAMM9999",
                lastSessionDuration = 45,
                lastSessionEndedAtMs = now - 2 * HOUR_MS,
                lastTaskText = "Reviewing system architecture",
                friendsSince = "2026-02-01"
            ),
            FriendUiState(
                id = "friend_aria",
                name = "Aria",
                playerTag = "ARIA7777",
                lastSessionDuration = 60,
                lastSessionEndedAtMs = now - 26 * HOUR_MS,
                lastTaskText = "Writing product roadmap",
                friendsSince = "2026-02-10"
            ),
            FriendUiState(
                id = "friend_milo",
                name = "Milo",
                playerTag = "MILO5555",
                lastSessionDuration = 30,
                lastSessionEndedAtMs = now - 74 * HOUR_MS,
                lastTaskText = "Practicing French vocabulary",
                friendsSince = "2026-02-14"
            )
        )
    )
    override val friends: StateFlow<List<FriendUiState>> = _friends.asStateFlow()

    private val _pendingRequests = MutableStateFlow(
        listOf(
            Profile(
                id = "pending_robin",
                displayName = "Robin",
                playerTag = "ROBN1111"
            )
        )
    )
    override val pendingRequests: StateFlow<List<Profile>> = _pendingRequests.asStateFlow()

    override suspend fun sendFriendRequest(playerTag: String): FriendRequestResult {
        val cleanTag = playerTag.trim().uppercase().removePrefix("#")
        if (cleanTag.isBlank()) {
            throw FriendRequestException(FriendRequestFailure.EMPTY_CODE)
        }
        val myTag = profileRepository.profile.value?.playerTag?.uppercase()
        if (myTag != null && cleanTag == myTag) {
            throw FriendRequestException(FriendRequestFailure.SELF)
        }

        val blockedUsers = safetyRepository?.blockedUsers?.value.orEmpty()
        val blockedIds = safetyRepository?.blockedUserIds?.value.orEmpty()
        val isBlocked = blockedUsers.any {
            it.playerTag.equals(cleanTag, ignoreCase = true) ||
                it.id.equals(cleanTag, ignoreCase = true) ||
                it.id == "friend_$cleanTag"
        } || blockedIds.any {
            it.equals(cleanTag, ignoreCase = true) ||
                it.removePrefix("friend_").equals(cleanTag, ignoreCase = true) ||
                it.take(8).equals(cleanTag, ignoreCase = true)
        }
        if (isBlocked) {
            throw FriendRequestException(FriendRequestFailure.YOU_BLOCKED)
        }

        if (_friends.value.any { it.playerTag.equals(cleanTag, ignoreCase = true) }) {
            throw FriendRequestException(FriendRequestFailure.ALREADY_FRIENDS)
        }

        val pendingMatch = _pendingRequests.value.find { it.playerTag.equals(cleanTag, ignoreCase = true) }
        if (pendingMatch != null) {
            acceptFriendRequest(pendingMatch.id)
            return FriendRequestResult.ACCEPTED
        }

        // Add mock friend for offline testing
        val newFriend = FriendUiState(
            id = "friend_$cleanTag",
            name = "Cozy Buddy ($cleanTag)",
            playerTag = cleanTag,
            lastSessionDuration = 25,
            lastSessionEndedAtMs = System.currentTimeMillis(),
            lastTaskText = "Getting things done",
            friendsSince = "Today"
        )
        _friends.update { it + newFriend }
        return FriendRequestResult.SENT
    }

    /** Offline stand-in for [SOC-10]: friends by id, accepts their pending request, else "sent" (no friend yet). */
    override suspend fun sendFriendRequestToUser(userId: String): FriendRequestResult {
        if (userId == profileRepository.profile.value?.id) throw FriendRequestException(FriendRequestFailure.SELF)
        if (safetyRepository?.blockedUserIds?.value.orEmpty().contains(userId)) {
            throw FriendRequestException(FriendRequestFailure.YOU_BLOCKED)
        }
        if (_friends.value.any { it.id == userId }) throw FriendRequestException(FriendRequestFailure.ALREADY_FRIENDS)
        if (_pendingRequests.value.any { it.id == userId }) {
            acceptFriendRequest(userId)
            return FriendRequestResult.ACCEPTED
        }
        return FriendRequestResult.SENT
    }

    override suspend fun acceptFriendRequest(senderId: String) {
        val request = _pendingRequests.value.find { it.id == senderId } ?: return
        _pendingRequests.update { it.filter { p -> p.id != senderId } }
        val newFriend = FriendUiState(
            id = request.id,
            name = request.displayName,
            playerTag = request.playerTag,
            lastSessionDuration = 20,
            lastSessionEndedAtMs = System.currentTimeMillis() - 3 * HOUR_MS,
            lastTaskText = "Focusing cozy",
            friendsSince = "Today"
        )
        _friends.update { it + newFriend }
    }

    override suspend fun rejectFriendRequest(senderId: String) {
        _pendingRequests.update { it.filter { p -> p.id != senderId } }
    }

    override suspend fun removeFriend(friendId: String) {
        _friends.update { list -> list.filter { it.id != friendId } }
    }

    override suspend fun refresh() {
        // Fake data is already live in memory
    }

    override suspend fun fetchIncomingRequests(): List<Profile> {
        return pendingRequests.value
    }

    override suspend fun fetchFriendsWithStories(): List<FriendUiState> {
        return friends.value
    }
}

private const val HOUR_MS = 3_600_000L
