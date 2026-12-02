package com.grepho.cozydoubling.features.settings

import com.grepho.cozydoubling.core.notifications.NotificationNudgePolicy
import com.grepho.cozydoubling.core.notifications.NotificationPreferences
import com.grepho.cozydoubling.core.safety.BlockedUser

data class SettingsUiState(
    val username: String,
    val isSupporter: Boolean = false,
    val blockedUsers: List<BlockedUser> = emptyList(),
    val isPipEnabled: Boolean = true,
    val notifications: NotificationSettingsUi = NotificationSettingsUi()
)

/** Settings > Notifications ([NOTIF-01]). */
data class NotificationSettingsUi(
    /** "Notifications are off" banner: shown every time while the phone blocks the app's notifications. */
    val showOffBanner: Boolean = false,
    val cafeReminders: Boolean = true,
    val friendActivity: Boolean = true
)

/** A switch the person just flipped, shown at once while the server saves it. */
data class PendingNotificationChanges(
    val cafeReminders: Boolean? = null,
    val friendActivity: Boolean? = null
)

object NotificationSettingsPresenter {
    /**
     * Pending taps win over the server's last answer; with no answer yet the switches show the
     * server's defaults (on).
     */
    fun present(
        systemNotificationsEnabled: Boolean,
        saved: NotificationPreferences?,
        pending: PendingNotificationChanges
    ): NotificationSettingsUi {
        val known = saved ?: NotificationPreferences()
        return NotificationSettingsUi(
            showOffBanner = NotificationNudgePolicy.shouldShowInSettings(systemNotificationsEnabled),
            cafeReminders = pending.cafeReminders ?: known.cafeReminders,
            friendActivity = pending.friendActivity ?: known.friendActivity
        )
    }

    /** Clears a pending switch once its save finished, unless a newer tap is already waiting. */
    fun settled(
        pending: PendingNotificationChanges,
        cafeReminders: Boolean? = null,
        friendActivity: Boolean? = null
    ): PendingNotificationChanges = pending.copy(
        cafeReminders = if (cafeReminders != null && pending.cafeReminders == cafeReminders) null else pending.cafeReminders,
        friendActivity = if (friendActivity != null && pending.friendActivity == friendActivity) null else pending.friendActivity
    )
}
