package com.grepho.cozydoubling.features.cafe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.CafeRepository
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.NextCardReward
import com.grepho.cozydoubling.core.cafe.SeatMemory
import com.grepho.cozydoubling.core.cafe.SeatMemoryStore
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

/**
 * The line that says who is coming to The Long Table ([CAFE-05]). Direct and warm, never a bare
 * "0 seats": small numbers are turned into an invitation instead of an empty room.
 */
sealed class SeatLine {
    /** Before opening, nobody has pulled up a chair. */
    object NobodyYet : SeatLine()
    /** Before opening, mine is the only chair. */
    object FirstIsMe : SeatLine()
    /** Before opening, one other person's chair. */
    object OneComing : SeatLine()
    /** Before opening, me and [others] more. */
    data class MeAndOthers(val others: Int) : SeatLine()
    /** Before opening, [people] chairs, none mine. */
    data class Coming(val people: Int) : SeatLine()
    /** Open, nobody in the room yet: the table is set until [endsAtMs]. */
    data class TableSet(val endsAtMs: Long) : SeatLine()
    /** Open, [people] focusing right now, until [endsAtMs]. */
    data class AtTable(val people: Int, val endsAtMs: Long) : SeatLine()
}

/** The cups on the card: filled for stamps on the card in use ([CAFE-07]). */
data class StampRow(
    val filled: Int,
    val total: Int,
    val stampMinutes: Int,
    /** What filling the card gives, shown ahead of time so people know what they collect for. */
    val reward: NextCardReward? = null
)

data class CafeUiState(
    val phase: CafePhase = CafePhase.Unknown,
    val peopleInRoom: Int = 0,
    val seatsSaved: Int = 0,
    val mySeat: Boolean = false,
    val headsUpMinutes: Int = 15,
    val showNotificationNudge: Boolean = false,
    val seatBusy: Boolean = false,
    val seatLine: SeatLine? = null,
    /** "3× Leaves" chip; 1 hides it. */
    val leafMultiplier: Int = 1,
    /** "+2 since you saved": chairs pulled up after mine, while mine is saved. 0 hides it. */
    val newSinceSaved: Int = 0,
    val stamps: StampRow = StampRow(0, 10, 15)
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
        seatBusy: Boolean,
        seatMemory: SeatMemory? = null
    ): CafeUiState {
        val showNudge = if (nudgeRequestedBySeat) {
            NotificationNudgePolicy.shouldShowAfterSavingSeat(notificationsEnabled, nudge)
        } else {
            NotificationNudgePolicy.shouldShow(notificationsEnabled, nudge, deviceNowMs)
        }
        val phase = CafeClock.phase(status, deviceNowMs)
        val seats = status?.seatsSaved ?: 0
        val mySeat = status?.mySeat ?: false
        val people = status?.peopleInRoom ?: 0
        return CafeUiState(
            phase = phase,
            peopleInRoom = people,
            seatsSaved = seats,
            mySeat = mySeat,
            headsUpMinutes = status?.headsUpMinutes ?: 15,
            showNotificationNudge = showNudge,
            seatBusy = seatBusy,
            seatLine = seatLine(phase, seats, mySeat, people),
            leafMultiplier = status?.leafMultiplier ?: 1,
            newSinceSaved = newSinceSaved(status, seatMemory),
            stamps = StampRow(
                filled = status?.stampsOnCard ?: 0,
                total = status?.stampsPerCard ?: 10,
                stampMinutes = status?.stampMinutes ?: 15,
                reward = status?.nextCardReward
            )
        )
    }

    /** Who is coming, or who is at the table ([CAFE-05]). Null while the phase is unknown. */
    fun seatLine(phase: CafePhase, seats: Int, mySeat: Boolean, peopleNow: Int): SeatLine? = when (phase) {
        CafePhase.Unknown -> null
        is CafePhase.Open -> if (peopleNow > 0) SeatLine.AtTable(peopleNow, phase.endsAtMs) else SeatLine.TableSet(phase.endsAtMs)
        is CafePhase.Soon, is CafePhase.Later -> when {
            seats <= 0 -> SeatLine.NobodyYet
            // My own chair always counts, even if a slow refresh says 0 or 1 other.
            mySeat && seats == 1 -> SeatLine.FirstIsMe
            mySeat -> SeatLine.MeAndOthers(seats - 1)
            seats == 1 -> SeatLine.OneComing
            else -> SeatLine.Coming(seats)
        }
    }

    /** What to remember after the server answered a seat toggle: the count right after mine, or nothing. */
    fun memoryAfterToggle(status: CafeStatus): SeatMemory? =
        if (status.mySeat) SeatMemory(status.seatHour.startsAtMs, status.seatsSaved) else null

    /** Chairs pulled up since I saved mine, for the same hour; 0 when not mine or none new. */
    fun newSinceSaved(status: CafeStatus?, memory: SeatMemory?): Int {
        if (status == null || memory == null || !status.mySeat) return 0
        if (memory.hourStartMs != status.seatHour.startsAtMs) return 0
        return (status.seatsSaved - memory.seatsWhenSaved).coerceAtLeast(0)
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
    private val clock: () -> Long = System::currentTimeMillis,
    private val seatMemoryStore: SeatMemoryStore = ServiceLocator.seatMemoryStore
) : ViewModel() {

    constructor() : this(
        ServiceLocator.cafeRepository,
        ServiceLocator.notificationNudgeStore,
        System::currentTimeMillis,
        ServiceLocator.seatMemoryStore
    )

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
    private val seatMemory = MutableStateFlow(seatMemoryStore.load())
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

    private val seatInputs = combine(seatBusy, seatMemory) { busy, memory -> busy to memory }

    val uiState: StateFlow<CafeUiState> = combine(
        cafeRepository.status,
        ticker,
        nudgeInputs,
        seatInputs
    ) { status, now, (enabled, nudge, bySeat), (busy, memory) ->
        CafePresenter.present(status, now, enabled, nudge, bySeat, busy, memory)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CafePresenter.present(
            cafeRepository.status.value, clock(), true, nudgeState.value, false, false, seatMemory.value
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
            result.onSuccess { status -> rememberSeat(CafePresenter.memoryAfterToggle(status)) }
            seatBusy.value = false
            if (result.isSuccess && !hadSeat) nudgeRequestedBySeat.value = true
        }
    }

    private fun rememberSeat(memory: SeatMemory?) {
        seatMemoryStore.save(memory)
        seatMemory.value = memory
    }

    fun onNudgeNotNow() {
        val updated = NotificationNudgePolicy.dismissed(nudgeState.value, clock())
        nudgeStore.save(updated)
        nudgeState.value = updated
        nudgeRequestedBySeat.value = false
    }
}
