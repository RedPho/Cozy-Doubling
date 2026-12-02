package com.grepho.cozydoubling.features.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.grepho.cozydoubling.core.auth.AuthRepository
import com.grepho.cozydoubling.core.billing.BillingRepository
import com.grepho.cozydoubling.core.di.ServiceLocator
import com.grepho.cozydoubling.core.notifications.NotificationRepository
import com.grepho.cozydoubling.core.profile.ProfileRepository
import com.grepho.cozydoubling.core.room.FocusSessionLifecycleController
import com.grepho.cozydoubling.core.safety.SafetyRepository
import com.grepho.cozydoubling.core.validation.TextLimits
import com.grepho.cozydoubling.features.friends.FriendsRepository
import com.grepho.cozydoubling.features.room.FocusRoomRepository
import com.grepho.cozydoubling.features.room.LocalTaskDataSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val profileRepository: ProfileRepository = ServiceLocator.profileRepository,
    private val billingRepository: BillingRepository = ServiceLocator.billingRepository,
    private val authRepository: AuthRepository = ServiceLocator.authRepository,
    private val notificationRepository: NotificationRepository = ServiceLocator.notificationRepository,
    private val safetyRepository: SafetyRepository = ServiceLocator.safetyRepository,
    private val friendsRepository: FriendsRepository = ServiceLocator.friendsRepository,
    private val focusSessionController: FocusSessionLifecycleController = ServiceLocator.focusSessionController,
    private val focusRoomRepository: FocusRoomRepository = ServiceLocator.focusRoomRepository
) : ViewModel() {

    constructor() : this(
        profileRepository = ServiceLocator.profileRepository,
        billingRepository = ServiceLocator.billingRepository,
        authRepository = ServiceLocator.authRepository,
        notificationRepository = ServiceLocator.notificationRepository,
        safetyRepository = ServiceLocator.safetyRepository,
        friendsRepository = ServiceLocator.friendsRepository,
        focusSessionController = ServiceLocator.focusSessionController,
        focusRoomRepository = ServiceLocator.focusRoomRepository
    )

    // Switches show their new position at once while the server saves them; cleared afterwards.
    private val pendingNotifications = MutableStateFlow(PendingNotificationChanges())
    // Whether the phone lets the app notify at all; reported by the screen on every resume.
    private val systemNotificationsEnabled = MutableStateFlow(true)

    private val notificationsUi = combine(
        systemNotificationsEnabled,
        notificationRepository.preferences,
        pendingNotifications,
        NotificationSettingsPresenter::present
    )

    // Map profile, blocked users, PiP and notification preferences into Settings UI State
    val uiState: StateFlow<SettingsUiState> = combine(
        profileRepository.profile,
        safetyRepository.blockedUsers,
        focusSessionController.isPipEnabled,
        notificationsUi
    ) { profile, blockedUsers, isPipEnabled, notifications ->
        SettingsUiState(
            username = profile?.displayName ?: "Loading...",
            isSupporter = profile?.isSupporter ?: false,
            blockedUsers = blockedUsers,
            isPipEnabled = isPipEnabled,
            notifications = notifications
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState(username = "Loading...")
    )

    fun onOpenBlockedUsers() {
        viewModelScope.launch {
            try {
                safetyRepository.refreshBlockedUsers()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun onUnblockUser(targetId: String) {
        viewModelScope.launch {
            try {
                safetyRepository.unblockUser(targetId)
                friendsRepository.fetchFriendsWithStories()
                friendsRepository.fetchIncomingRequests()
                profileRepository.refreshProfile()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun onTogglePip(enabled: Boolean) {
        focusSessionController.setPipEnabled(enabled)
    }

    fun onNotificationsEnabledChanged(enabled: Boolean) {
        systemNotificationsEnabled.value = enabled
    }

    fun onToggleCafeReminders(enabled: Boolean) {
        pendingNotifications.update { it.copy(cafeReminders = enabled) }
        viewModelScope.launch {
            // On failure the switch falls back to what the server last said.
            notificationRepository.updatePreferences(cafeReminders = enabled)
            pendingNotifications.update { NotificationSettingsPresenter.settled(it, cafeReminders = enabled) }
        }
    }

    fun onToggleFriendActivity(enabled: Boolean) {
        pendingNotifications.update { it.copy(friendActivity = enabled) }
        viewModelScope.launch {
            notificationRepository.updatePreferences(friendActivity = enabled)
            pendingNotifications.update { NotificationSettingsPresenter.settled(it, friendActivity = enabled) }
        }
    }

    fun onOpenSettings() {
        viewModelScope.launch { notificationRepository.refreshPreferences() }
    }

    fun onUpdateUsername(newName: String) {
        val sanitized = TextLimits.sanitizeDisplayName(newName)
        if (sanitized.isBlank()) return
        viewModelScope.launch {
            try {
                profileRepository.updateDisplayName(sanitized)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun onSignOut() {
        viewModelScope.launch {
            try {
                focusSessionController.stopSession()
                focusSessionController.clearInterruptedSession()
                focusRoomRepository.leaveRoom()
                notificationRepository.clearToken()
                LocalTaskDataSource.clear()
                // ProfileRepository.signOut() ends the auth session (single owner of teardown).
                profileRepository.signOut()
            } catch (e: Exception) {
                e.printStackTrace()
                authRepository.signOut()
            }
        }
    }

    /**
     * Deletes the account on the server first ([AUTH-07]). Local data is only wiped after the server
     * confirms; on failure the user stays signed in and [onError] receives a message to display.
     */
    fun onDeleteAccount(onError: (String) -> Unit) {
        viewModelScope.launch {
            focusSessionController.stopSession()
            focusRoomRepository.leaveRoom()
            val result = profileRepository.deleteAccount()
            if (result.isSuccess) {
                focusSessionController.clearInterruptedSession()
                LocalTaskDataSource.clear()
            } else {
                onError(result.exceptionOrNull()?.message ?: "Could not delete your account. Please try again.")
            }
        }
    }

    fun onManageSubscription(context: Context) {
        val packageName = context.packageName
        val url = "https://play.google.com/store/account/subscriptions?package=$packageName"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = Uri.parse(url)
            setPackage("com.android.vending")
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            // Fallback if Play Store is not installed
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    fun onRestorePurchases(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val success = billingRepository.restorePurchases()
            if (success) {
                profileRepository.syncRestoredPurchases()
                repeat(2) {
                    delay(500)
                    profileRepository.refreshProfile()
                }
                onResult("Purchases restored successfully!")
            } else {
                onResult("No active purchases found to restore.")
            }
        }
    }

    fun onOpenUrl(context: Context, url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
