package com.grepho.cozydoubling.data.fake

import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import com.grepho.cozydoubling.core.notifications.NotificationNudgeStore
import com.grepho.cozydoubling.core.notifications.NotificationPreferences
import com.grepho.cozydoubling.core.notifications.NotificationRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class FakeNotificationRepository : NotificationRepository {
    private val _preferences = MutableStateFlow<NotificationPreferences?>(null)
    override val preferences: StateFlow<NotificationPreferences?> = _preferences.asStateFlow()
    private var saved = NotificationPreferences()

    override fun syncToken() {
        println("FakeNotificationRepository: syncToken called")
    }

    override suspend fun updateToken(token: String) {
        println("FakeNotificationRepository: updateToken called with: $token")
    }

    override suspend fun clearToken() {
        println("FakeNotificationRepository: clearToken called")
    }

    override suspend fun refreshPreferences(): Result<NotificationPreferences> =
        Result.success(saved.also { _preferences.value = it })

    override suspend fun updatePreferences(
        cafeReminders: Boolean?,
        friendActivity: Boolean?
    ): Result<NotificationPreferences> {
        saved = saved.copy(
            cafeReminders = cafeReminders ?: saved.cafeReminders,
            friendActivity = friendActivity ?: saved.friendActivity
        )
        return refreshPreferences()
    }
}

class InMemoryNotificationNudgeStore(
    private var state: NotificationNudgeState = NotificationNudgeState()
) : NotificationNudgeStore {
    override fun load(): NotificationNudgeState = state
    override fun save(state: NotificationNudgeState) {
        this.state = state
    }
}
