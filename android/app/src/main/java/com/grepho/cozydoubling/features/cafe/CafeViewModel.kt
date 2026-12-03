package com.grepho.cozydoubling.features.cafe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.grepho.cozydoubling.core.cafe.CafeRepository
import com.grepho.cozydoubling.core.di.ServiceLocator
import com.grepho.cozydoubling.core.notifications.NotificationNudgePolicy
import com.grepho.cozydoubling.core.notifications.NotificationNudgeStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The shared focus hour on Home ([CAFE-08]): the compact card, its details sheet, the room line and
 * what Start Focus says. One seat ("I'll be there") whether it is changed on the card or in the sheet.
 */
class CafeViewModel(
    private val cafeRepository: CafeRepository = ServiceLocator.cafeRepository,
    private val nudgeStore: NotificationNudgeStore = ServiceLocator.notificationNudgeStore,
    private val clock: () -> Long = System::currentTimeMillis
) : ViewModel() {

    constructor() : this(
        ServiceLocator.cafeRepository,
        ServiceLocator.notificationNudgeStore,
        System::currentTimeMillis
    )

    companion object {
        const val TICK_MS = CafeRefresh.TICK_MS
        /**
         * How fresh "people in the room" and "said they'll be there" stay on an open screen. Only
         * while the card or room line is on screen.
         */
        const val REFRESH_MS = CafeRefresh.REFRESH_MS
        const val MIN_RETRY_MS = CafeRefresh.MIN_RETRY_MS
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
        initialValue = CafePresenter.present(cafeRepository.status.value, clock(), true, nudgeState.value, false, false)
    )

    /** The screen reports whether the system lets this app show notifications (re-checked on resume). */
    fun onNotificationsEnabledChanged(enabled: Boolean) {
        notificationsEnabled.value = enabled
        if (enabled) nudgeRequestedBySeat.value = false
    }

    /** "I'll be there" / "✓ You'll be there", from the card or the sheet: the same seat either way. */
    fun onToggleSeat() {
        if (seatBusy.value) return
        val hadSeat = cafeRepository.status.value?.mySeat == true
        seatBusy.value = true
        viewModelScope.launch {
            val result = if (hadSeat) cafeRepository.cancelSeat() else cafeRepository.saveSeat()
            seatBusy.value = false
            if (result.isSuccess) nudgeRequestedBySeat.value = !hadSeat
        }
    }

    /** "Not now" in the sheet, or ✕ on the card's one-line nudge: both snooze it ([CAFE-04]). */
    fun onNudgeNotNow() {
        val updated = NotificationNudgePolicy.dismissed(nudgeState.value, clock())
        nudgeStore.save(updated)
        nudgeState.value = updated
        nudgeRequestedBySeat.value = false
    }
}
