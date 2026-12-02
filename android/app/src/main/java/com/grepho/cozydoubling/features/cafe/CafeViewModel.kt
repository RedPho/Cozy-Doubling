package com.grepho.cozydoubling.features.cafe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.CafeRepository
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.notifications.NotificationNudgePolicy
import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import com.grepho.cozydoubling.core.notifications.NotificationNudgeStore
import com.grepho.cozydoubling.core.di.ServiceLocator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CafeUiState(
    val phase: CafePhase = CafePhase.Unknown,
    val peopleInRoom: Int = 0,
    val seatsSaved: Int = 0,
    val mySeat: Boolean = false,
    val headsUpMinutes: Int = 15,
    val showNotificationNudge: Boolean = false,
    val seatBusy: Boolean = false
) {
    /** From an hour before opening until closing, the home card becomes a warm banner. */
    val highlighted: Boolean get() = phase is CafePhase.Open || phase is CafePhase.Soon

    /** Seats are for an upcoming hour; once it is open you just walk in. */
    val canSaveSeat: Boolean get() = phase is CafePhase.Soon || phase is CafePhase.Later
}

/** Pure mapping from what we know to what the café card shows. */
object CafePresenter {
    fun present(
        status: CafeStatus?,
        deviceNowMs: Long,
        notificationsEnabled: Boolean,
        nudge: NotificationNudgeState,
        nudgeRequestedBySeat: Boolean,
        seatBusy: Boolean
    ): CafeUiState {
        val showNudge = if (nudgeRequestedBySeat) {
            NotificationNudgePolicy.shouldShowAfterSavingSeat(notificationsEnabled, nudge)
        } else {
            NotificationNudgePolicy.shouldShow(notificationsEnabled, nudge, deviceNowMs)
        }
        return CafeUiState(
            phase = CafeClock.phase(status, deviceNowMs),
            peopleInRoom = status?.peopleInRoom ?: 0,
            seatsSaved = status?.seatsSaved ?: 0,
            mySeat = status?.mySeat ?: false,
            headsUpMinutes = status?.headsUpMinutes ?: 15,
            showNotificationNudge = showNudge,
            seatBusy = seatBusy
        )
    }

    /** Refresh on a steady beat for the live count, and at once when the status went stale. */
    fun shouldRefresh(status: CafeStatus?, deviceNowMs: Long, lastAttemptMs: Long): Boolean {
        val sinceLast = deviceNowMs - lastAttemptMs
        if (sinceLast < CafeViewModel.MIN_RETRY_MS) return false
        return sinceLast >= CafeViewModel.REFRESH_MS || CafeClock.needsRefresh(status, deviceNowMs)
    }
}

class CafeViewModel(
    private val cafeRepository: CafeRepository = ServiceLocator.cafeRepository,
    private val nudgeStore: NotificationNudgeStore = ServiceLocator.notificationNudgeStore,
    private val clock: () -> Long = System::currentTimeMillis
) : ViewModel() {

    constructor() : this(ServiceLocator.cafeRepository, ServiceLocator.notificationNudgeStore, System::currentTimeMillis)

    companion object {
        const val TICK_MS = 5_000L
        /**
         * How fresh "people in the café" and "seats saved" stay on an open screen: someone else's
         * seat shows up here within this long. Only while the card or room line is on screen.
         */
        const val REFRESH_MS = 15_000L
        /** A stale status retries no faster than this, so an unreachable server is not hammered. */
        const val MIN_RETRY_MS = 10_000L
    }

    private val notificationsEnabled = MutableStateFlow(true)
    private val nudgeState = MutableStateFlow(nudgeStore.load())
    private val nudgeRequestedBySeat = MutableStateFlow(false)
    private val seatBusy = MutableStateFlow(false)
    private var lastRefreshAttemptMs = 0L

    // Ticks only while the screen is shown and the app is in the foreground (the UI collects with
    // the lifecycle, and WhileSubscribed stops it), refreshing the live counts as it goes. Coming
    // back after REFRESH_MS or more refreshes on the first tick.
    private val ticker = flow {
        while (true) {
            val now = clock()
            if (CafePresenter.shouldRefresh(cafeRepository.status.value, now, lastRefreshAttemptMs)) {
                lastRefreshAttemptMs = now
                cafeRepository.refresh()
            }
            emit(clock())
            delay(TICK_MS)
        }
    }

    private val nudgeInputs = combine(notificationsEnabled, nudgeState, nudgeRequestedBySeat) { enabled, state, bySeat ->
        Triple(enabled, state, bySeat)
    }

    val uiState: StateFlow<CafeUiState> = combine(
        cafeRepository.status,
        ticker,
        nudgeInputs,
        seatBusy
    ) { status, now, (enabled, nudge, bySeat), busy ->
        CafePresenter.present(status, now, enabled, nudge, bySeat, busy)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CafePresenter.present(
            cafeRepository.status.value, clock(), true, nudgeState.value, false, false
        )
    )

    /** The screen reports whether the system lets this app show notifications (re-checked on resume). */
    fun onNotificationsEnabledChanged(enabled: Boolean) {
        notificationsEnabled.value = enabled
        if (enabled) nudgeRequestedBySeat.value = false
    }

    fun onToggleSeat() {
        if (seatBusy.value) return
        val hadSeat = cafeRepository.status.value?.mySeat == true
        seatBusy.value = true
        viewModelScope.launch {
            val result = if (hadSeat) cafeRepository.cancelSeat() else cafeRepository.saveSeat()
            seatBusy.value = false
            if (result.isSuccess && !hadSeat) nudgeRequestedBySeat.value = true
        }
    }

    fun onNudgeNotNow() {
        val updated = NotificationNudgePolicy.dismissed(nudgeState.value, clock())
        nudgeStore.save(updated)
        nudgeState.value = updated
        nudgeRequestedBySeat.value = false
    }
}
