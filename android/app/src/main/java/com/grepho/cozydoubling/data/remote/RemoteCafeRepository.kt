package com.grepho.cozydoubling.data.remote

import com.grepho.cozydoubling.core.auth.AuthRepository
import com.grepho.cozydoubling.core.auth.AuthStatus
import com.grepho.cozydoubling.core.cafe.CafeFace
import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafeRepository
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.NextCardReward
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CafeHourDto(
    @SerialName("starts_at_ms") val startsAtMs: Long,
    @SerialName("ends_at_ms") val endsAtMs: Long
) {
    fun toDomain() = CafeHourWindow(startsAtMs = startsAtMs, endsAtMs = endsAtMs)
}

@Serializable
data class CafeFaceDto(
    val initials: String = "",
    @SerialName("color_seed") val colorSeed: Int = 0
)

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
    // Shared focus hour rewards; defaults keep an older server readable.
    @SerialName("leaf_multiplier") val leafMultiplier: Int = 1,
    @SerialName("stamp_minutes") val stampMinutes: Int = 15,
    @SerialName("stamps_on_card") val stampsOnCard: Int = 0,
    @SerialName("stamps_per_card") val stampsPerCard: Int = 10,
    @SerialName("next_card_reward") val nextCardReward: String? = null,
    @SerialName("card_leaves") val cardLeaves: Int = 0,
    @SerialName("reward_theme_palette") val rewardThemePalette: ThemePaletteDto? = null,
    // [CAFE-08]; older servers leave it out and the card shows the count only.
    val faces: List<CafeFaceDto> = emptyList()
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
        clockOffsetMs = serverTimeMs - deviceNowMs,
        leafMultiplier = leafMultiplier.coerceAtLeast(1),
        stampMinutes = stampMinutes.coerceAtLeast(1),
        stampsPerCard = stampsPerCard.coerceAtLeast(1),
        stampsOnCard = stampsOnCard.coerceIn(0, stampsPerCard.coerceAtLeast(1)),
        nextCardReward = when (nextCardReward) {
            "theme" -> NextCardReward.Theme(rewardThemePalette?.let { runCatching { it.toThemePalette() }.getOrNull() })
            "leaves" -> NextCardReward.Leaves(cardLeaves.coerceAtLeast(0))
            else -> null
        },
        faces = faces
            .map { CafeFace(it.initials.trim().take(MAX_INITIALS), Math.floorMod(it.colorSeed, FACE_COLOURS)) }
            .filter { it.initials.isNotEmpty() }
            .take(MAX_FACES)
    )

    companion object {
        const val MAX_FACES = 4
        const val MAX_INITIALS = 2
        const val FACE_COLOURS = 8
    }
}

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
}
