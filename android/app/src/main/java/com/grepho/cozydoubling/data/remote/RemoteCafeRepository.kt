package com.grepho.cozydoubling.data.remote

import com.grepho.cozydoubling.core.auth.AuthRepository
import com.grepho.cozydoubling.core.auth.AuthStatus
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafeRepository
import com.grepho.cozydoubling.core.cafe.CafeStatus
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

@Serializable
data class CafeHourDto(
    @SerialName("starts_at_ms") val startsAtMs: Long,
    @SerialName("ends_at_ms") val endsAtMs: Long
) {
    fun toDomain() = CafeHourWindow(startsAtMs = startsAtMs, endsAtMs = endsAtMs)
}

@Serializable
data class CafeStatusDto(
    @SerialName("server_time_ms") val serverTimeMs: Long,
    @SerialName("is_open") val isOpen: Boolean,
    val current: CafeHourDto? = null,
    val next: CafeHourDto,
    @SerialName("heads_up_minutes") val headsUpMinutes: Int = 15,
    @SerialName("people_in_room") val peopleInRoom: Int = 0,
    @SerialName("seat_hour") val seatHour: CafeHourDto,
    @SerialName("seats_saved") val seatsSaved: Int = 0,
    @SerialName("my_seat") val mySeat: Boolean = false,
    @SerialName("push_enabled") val pushEnabled: Boolean = true
) {
    fun toDomain(deviceNowMs: Long) = CafeStatus(
        isOpen = isOpen,
        current = current?.toDomain(),
        next = next.toDomain(),
        headsUpMinutes = headsUpMinutes,
        peopleInRoom = peopleInRoom,
        seatHour = seatHour.toDomain(),
        seatsSaved = seatsSaved,
        mySeat = mySeat,
        pushEnabled = pushEnabled,
        clockOffsetMs = serverTimeMs - deviceNowMs
    )
}

@Serializable
data class CafePreferencesDto(
    @SerialName("push_enabled") val pushEnabled: Boolean
)

class RemoteCafeRepository(
    private val apiClient: ApiClient,
    authRepository: AuthRepository,
    private val deviceClock: () -> Long = System::currentTimeMillis
) : CafeRepository {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _status = MutableStateFlow<CafeStatus?>(null)
    override val status: StateFlow<CafeStatus?> = _status.asStateFlow()

    init {
        scope.launch {
            authRepository.authStatus.collect { auth ->
                when (auth) {
                    is AuthStatus.Authenticated -> refresh()
                    is AuthStatus.NotAuthenticated -> _status.value = null
                    AuthStatus.Initializing -> Unit
                }
            }
        }
    }

    private fun decode(body: String): CafeStatus =
        apiClient.json.decodeFromString<CafeStatusDto>(body).toDomain(deviceClock())

    private fun Result<CafeStatus>.publish(): Result<CafeStatus> = onSuccess { _status.value = it }

    override suspend fun refresh(): Result<CafeStatus> {
        if (apiClient.authToken == null) return Result.failure(IllegalStateException("Not signed in"))
        return apiClient.get("/api/cafe/status", ::decode).publish()
    }

    override suspend fun saveSeat(): Result<CafeStatus> =
        apiClient.post("/api/cafe/seat", null, ::decode).publish()

    override suspend fun cancelSeat(): Result<CafeStatus> =
        apiClient.delete("/api/cafe/seat", ::decode).publish()

    override suspend fun setPushEnabled(enabled: Boolean): Result<CafeStatus> {
        val body = apiClient.json.encodeToString(CafePreferencesDto(pushEnabled = enabled))
        return apiClient.put("/api/cafe/preferences", body, ::decode).publish()
    }
}
