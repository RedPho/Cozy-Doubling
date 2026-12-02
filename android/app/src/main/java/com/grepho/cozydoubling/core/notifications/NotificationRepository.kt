package com.grepho.cozydoubling.core.notifications

import kotlinx.coroutines.flow.StateFlow

/**
 * What the server may push to this account ([NOTIF-01]). Whether the phone shows anything at all
 * is the phone's own setting, which the app can only read and link to.
 */
data class NotificationPreferences(
    /** Café hour heads-up and "your seat is ready" ([CAFE-03]). */
    val cafeReminders: Boolean = true,
    /** "A friend sat down in the room" ([SOC-07]). */
    val friendActivity: Boolean = true
)

interface NotificationRepository {
    fun syncToken()
    suspend fun updateToken(token: String)
    suspend fun clearToken()

    /** Last preferences the server confirmed; null until the first successful load. */
    val preferences: StateFlow<NotificationPreferences?>

    suspend fun refreshPreferences(): Result<NotificationPreferences>

    /** Changes only the switches that are not null. On failure [preferences] keeps the last value. */
    suspend fun updatePreferences(
        cafeReminders: Boolean? = null,
        friendActivity: Boolean? = null
    ): Result<NotificationPreferences>
}
