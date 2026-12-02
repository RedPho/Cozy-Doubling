package com.grepho.cozydoubling.data.remote

import com.grepho.cozydoubling.BuildConfig
import com.grepho.cozydoubling.core.auth.AuthRepository
import com.grepho.cozydoubling.core.auth.AuthStatus
import com.grepho.cozydoubling.core.notifications.NotificationPreferences
import com.grepho.cozydoubling.core.notifications.NotificationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@Serializable
data class NotificationPreferencesDto(
    @SerialName("cafe_reminders") val cafeReminders: Boolean = true,
    @SerialName("friend_activity") val friendActivity: Boolean = true
) {
    fun toDomain() = NotificationPreferences(cafeReminders = cafeReminders, friendActivity = friendActivity)
}

class RemoteNotificationRepository(
    private val apiClient: ApiClient,
    authRepository: AuthRepository? = null,
    /** Sent with the push token, so the server knows which pushes this app can open. */
    private val appVersion: Int = BuildConfig.VERSION_CODE
) : NotificationRepository {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _preferences = MutableStateFlow<NotificationPreferences?>(null)
    override val preferences: StateFlow<NotificationPreferences?> = _preferences.asStateFlow()

    init {
        if (authRepository != null) {
            scope.launch {
                authRepository.authStatus.collect { auth ->
                    when (auth) {
                        is AuthStatus.Authenticated -> refreshPreferences()
                        // Never show the last account's switches to the next one.
                        is AuthStatus.NotAuthenticated -> _preferences.value = null
                        AuthStatus.Initializing -> Unit
                    }
                }
            }
        }
    }

    override fun syncToken() {
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    task.result?.let { token ->
                        scope.launch {
                            updateToken(token)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            println("RemoteNotificationRepository: Firebase messaging token sync error: ${e.message}")
        }
    }

    override suspend fun updateToken(token: String) {
        val body = apiClient.json.encodeToString(FcmTokenRequestDto(fcmToken = token, appVersion = appVersion))
        apiClient.post("/api/profile/fcm-token", body) { }
    }

    override suspend fun clearToken() {
        apiClient.delete("/api/profile/fcm-token") { }
    }

    private fun decode(body: String): NotificationPreferences =
        apiClient.json.decodeFromString<NotificationPreferencesDto>(body).toDomain()

    override suspend fun refreshPreferences(): Result<NotificationPreferences> {
        if (apiClient.authToken == null) return Result.failure(IllegalStateException("Not signed in"))
        return apiClient.get(PATH, ::decode).onSuccess { _preferences.value = it }
    }

    override suspend fun updatePreferences(
        cafeReminders: Boolean?,
        friendActivity: Boolean?
    ): Result<NotificationPreferences> {
        // Only the switches that changed, so two quick taps on different switches can't undo each other.
        val body = buildJsonObject {
            cafeReminders?.let { put("cafe_reminders", JsonPrimitive(it)) }
            friendActivity?.let { put("friend_activity", JsonPrimitive(it)) }
        }
        if (body.isEmpty()) return Result.failure(IllegalArgumentException("Nothing to change"))
        return apiClient.patch(PATH, body.toString(), ::decode).onSuccess { _preferences.value = it }
    }

    private companion object {
        const val PATH = "/api/profile/notification-preferences"
    }
}
