package com.grepho.cozydoubling.features.friends

import com.grepho.cozydoubling.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.grepho.cozydoubling.core.di.ServiceLocator
import com.grepho.cozydoubling.core.profile.Profile
import com.grepho.cozydoubling.core.profile.ProfileRepository
import com.grepho.cozydoubling.core.safety.SafetyRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class FriendsViewModel(
    private val friendsRepository: FriendsRepository = ServiceLocator.friendsRepository,
    private val safetyRepository: SafetyRepository = ServiceLocator.safetyRepository,
    private val profileRepository: ProfileRepository = ServiceLocator.profileRepository
) : ViewModel() {

    constructor() : this(
        friendsRepository = ServiceLocator.friendsRepository,
        safetyRepository = ServiceLocator.safetyRepository,
        profileRepository = ServiceLocator.profileRepository
    )

    // Filter out blocked users in real time across friends and incoming requests
    val friends: StateFlow<List<FriendUiState>> = combine(
        friendsRepository.friends,
        safetyRepository.blockedUserIds
    ) { list, blockedIds ->
        list.filter { it.id !in blockedIds }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = friendsRepository.friends.value.filter { it.id !in safetyRepository.blockedUserIds.value }
    )

    val pendingRequests: StateFlow<List<Profile>> = combine(
        friendsRepository.pendingRequests,
        safetyRepository.blockedUserIds
    ) { list, blockedIds ->
        list.filter { it.id !in blockedIds }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = friendsRepository.pendingRequests.value.filter { it.id !in safetyRepository.blockedUserIds.value }
    )

    val profile: StateFlow<Profile?> = profileRepository.profile

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    /** Snackbar messages as string resources, so they show in the phone's language ([UI-02]). */
    private val _uiEvents = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val uiEvents: SharedFlow<Int> = _uiEvents.asSharedFlow()

    fun refresh() = onRefresh(showErrorOnFailure = false)

    fun onRefresh(showErrorOnFailure: Boolean = false) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                friendsRepository.refresh()
                profileRepository.refreshProfile()
            } catch (e: Exception) {
                e.printStackTrace()
                if (showErrorOnFailure) {
                    _uiEvents.emit(R.string.friends_msg_refresh_failed)
                }
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun onSendRequest(tag: String) {
        if (tag.isBlank()) {
            _uiEvents.tryEmit(R.string.friends_msg_enter_code)
            return
        }
        viewModelScope.launch {
            try {
                val result = friendsRepository.sendFriendRequest(tag)
                profileRepository.refreshProfile()
                _uiEvents.emit(messageFor(result))
            } catch (e: FriendRequestException) {
                _uiEvents.emit(messageFor(e.failure))
            } catch (e: Exception) {
                e.printStackTrace()
                _uiEvents.emit(R.string.friends_msg_send_failed)
            }
        }
    }

    private val _requestedInRoom = MutableStateFlow<Set<String>>(emptySet())

    /** What each room card's menu offers: "Add friend", "Request sent" or "Friends" ([SOC-10]). */
    val roomFriendActions: StateFlow<(String) -> RoomFriendAction> = combine(friends, _requestedInRoom) { list, requested ->
        val friendIds = list.map { it.id }.toSet()
        val action: (String) -> RoomFriendAction = { userId -> roomFriendAction(userId, friendIds, requested) }
        action
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = { userId -> roomFriendAction(userId, emptySet(), emptySet()) }
    )

    /** "Add friend" on someone's focus room card: same messages as a request by friend code. */
    fun onAddFriendFromRoom(userId: String) {
        viewModelScope.launch {
            try {
                val result = friendsRepository.sendFriendRequestToUser(userId)
                _requestedInRoom.value = _requestedInRoom.value + userId
                _uiEvents.emit(messageFor(result))
            } catch (e: FriendRequestException) {
                if (e.failure == FriendRequestFailure.ALREADY_SENT) _requestedInRoom.value = _requestedInRoom.value + userId
                _uiEvents.emit(messageFor(e.failure))
            } catch (e: Exception) {
                e.printStackTrace()
                _uiEvents.emit(R.string.friends_msg_send_failed)
            }
        }
    }

    fun onAcceptRequest(senderId: String) = act(R.string.friends_msg_request_accepted, R.string.friends_msg_accept_failed) {
        friendsRepository.acceptFriendRequest(senderId)
        profileRepository.refreshProfile()
    }

    fun onRejectRequest(senderId: String) = act(R.string.friends_msg_request_declined, R.string.friends_msg_decline_failed) {
        friendsRepository.rejectFriendRequest(senderId)
        profileRepository.refreshProfile()
    }

    fun onRemoveFriend(friendId: String) = act(R.string.friends_msg_removed, R.string.friends_msg_remove_failed) {
        friendsRepository.removeFriend(friendId)
        profileRepository.refreshProfile()
    }

    fun onBlockUser(userId: String) = act(R.string.friends_msg_blocked, R.string.friends_msg_block_failed) {
        safetyRepository.blockUser(userId)
        friendsRepository.fetchFriendsWithStories()
        friendsRepository.fetchIncomingRequests()
    }

    fun onReportUser(userId: String, reason: String) = act(R.string.friends_report_success, R.string.friends_msg_report_failed) {
        safetyRepository.reportUser(userId, reason)
    }

    private fun act(doneRes: Int, failedRes: Int, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
                _uiEvents.emit(doneRes)
            } catch (e: Exception) {
                e.printStackTrace()
                _uiEvents.emit(failedRes)
            }
        }
    }
}

internal fun messageFor(result: FriendRequestResult): Int = when (result) {
    FriendRequestResult.SENT -> R.string.friends_request_sent
    FriendRequestResult.ACCEPTED -> R.string.friends_msg_request_accepted
}

internal fun messageFor(failure: FriendRequestFailure): Int = when (failure) {
    FriendRequestFailure.EMPTY_CODE -> R.string.friends_msg_enter_code
    FriendRequestFailure.NOT_FOUND -> R.string.friends_msg_not_found
    FriendRequestFailure.SELF -> R.string.friends_msg_self
    FriendRequestFailure.YOU_BLOCKED -> R.string.friends_msg_you_blocked
    FriendRequestFailure.UNAVAILABLE -> R.string.friends_msg_unavailable
    FriendRequestFailure.ALREADY_FRIENDS -> R.string.friends_msg_already_friends
    FriendRequestFailure.ALREADY_SENT -> R.string.friends_msg_already_sent
}
