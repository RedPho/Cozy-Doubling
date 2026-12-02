package com.grepho.cozydoubling.data.fake

import com.grepho.cozydoubling.core.cafe.CafeHourWindow
import com.grepho.cozydoubling.core.cafe.CafeRepository
import com.grepho.cozydoubling.core.cafe.CafeStatus
import com.grepho.cozydoubling.core.cafe.NotificationNudgeState
import com.grepho.cozydoubling.core.cafe.NotificationNudgeStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-memory café hours: one 60 minute hour a day at 18:00 UTC, like the default server config. */
class FakeCafeRepository(
    private val clock: () -> Long = System::currentTimeMillis,
    private val openAtUtcMinute: Int = 18 * 60,
    private val minutes: Int = 60
) : CafeRepository {

    var peopleInRoom: Int = 0
    /** Seats saved by other (pretend) people, for previews and tests. */
    var otherSeats: Int = 0
    private val seatStarts = mutableSetOf<Long>()
    private var pushEnabled = true

    private val _status = MutableStateFlow<CafeStatus?>(null)
    override val status: StateFlow<CafeStatus?> = _status.asStateFlow()

    private fun hoursAround(now: Long): List<CafeHourWindow> {
        val day = 24 * 60 * 60_000L
        val todayStart = now - Math.floorMod(now, day)
        return (-1..1).map { offset ->
            val start = todayStart + offset * day + openAtUtcMinute * 60_000L
            CafeHourWindow(start, start + minutes * 60_000L)
        }
    }

    private fun build(): CafeStatus {
        val now = clock()
        val hours = hoursAround(now)
        val current = hours.firstOrNull { now >= it.startsAtMs && now < it.endsAtMs }
        val next = hours.first { it.startsAtMs > now }
        val seatHour = current ?: next
        val mine = seatHour.startsAtMs in seatStarts
        return CafeStatus(
            isOpen = current != null,
            current = current,
            next = next,
            headsUpMinutes = 15,
            peopleInRoom = peopleInRoom,
            seatHour = seatHour,
            seatsSaved = otherSeats + if (mine) 1 else 0,
            mySeat = mine,
            pushEnabled = pushEnabled
        )
    }

    private fun publish(): Result<CafeStatus> = Result.success(build().also { _status.value = it })

    override suspend fun refresh(): Result<CafeStatus> = publish()

    override suspend fun saveSeat(): Result<CafeStatus> {
        seatStarts.add(build().seatHour.startsAtMs)
        return publish()
    }

    override suspend fun cancelSeat(): Result<CafeStatus> {
        seatStarts.remove(build().seatHour.startsAtMs)
        return publish()
    }

    override suspend fun setPushEnabled(enabled: Boolean): Result<CafeStatus> {
        pushEnabled = enabled
        return publish()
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
