package com.grepho.cozydoubling.core.network

import com.grepho.cozydoubling.core.network.ConnectionStateManager.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Decides when the full-screen connection page shows ([AUTH-04], [AUTH-09]).
 *
 * The page is for real outages, not blips:
 * - The phone must stay offline for [offlineGraceMs] before "No Internet" shows; coming back sooner shows nothing.
 * - A server problem retries by itself ([autoRetryDelaysMs], the last delay repeating), so the page clears
 *   without "Try again" as soon as the server answers.
 * - Coming back online or bringing the app to the front retries at once.
 */
class ConnectionMonitor(
    private val scope: CoroutineScope,
    /** What a retry does: check the saved login again, or refresh the profile. Reports its own failure. */
    private val refresh: suspend () -> Unit,
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val offlineGraceMs: Long = 3_000L,
    private val autoRetryDelaysMs: List<Long> = listOf(3_000L, 10_000L, 30_000L),
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Available)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _retryEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val retryEvents: SharedFlow<Unit> = _retryEvents.asSharedFlow()

    private var online = true
    private var offlineJob: Job? = null
    private var autoRetryJob: Job? = null
    private var retryJob: Job? = null
    private var autoRetries = 0

    fun updateConnectivity(isOnline: Boolean) {
        online = isOnline
        if (!isOnline) {
            if (offlineJob?.isActive != true && _state.value !is ConnectionState.Offline) {
                offlineJob = scope.launch {
                    wait(offlineGraceMs)
                    if (!online) {
                        autoRetryJob?.cancel()
                        _state.value = ConnectionState.Offline
                    }
                }
            }
            return
        }
        offlineJob?.cancel()
        when (_state.value) {
            // Back online after a real outage, or a server problem: check again now.
            ConnectionState.Offline, ConnectionState.ServerError -> retry()
            else -> Unit
        }
    }

    /** A request that should have worked failed (not a rejected login). */
    fun reportServerError() {
        if (_state.value is ConnectionState.Offline) return
        _state.value = ConnectionState.ServerError
        scheduleAutoRetry()
    }

    /** The server answered: whatever page was up goes away. */
    fun reportServerReachable() {
        autoRetryJob?.cancel()
        autoRetries = 0
        if (_state.value !is ConnectionState.Offline || online) {
            _state.value = ConnectionState.Available
        }
    }

    /** The app came to the front: if the page is up, try again instead of waiting for a tap. */
    fun onAppForeground() {
        if (_state.value != ConnectionState.Available && _state.value != ConnectionState.Refreshing) retry()
    }

    /** "Try again", and every automatic retry. */
    fun retry() {
        if (!online) {
            offlineJob?.cancel()
            _state.value = ConnectionState.Offline
            return
        }
        if (retryJob?.isActive == true) return
        autoRetryJob?.cancel()
        retryJob = scope.launch {
            _state.value = ConnectionState.Refreshing
            refresh()
            _retryEvents.emit(Unit)
            // refresh() reports a failure itself (ServerError); still Refreshing means it worked.
            if (_state.value is ConnectionState.Refreshing) reportServerReachable()
        }
    }

    private fun scheduleAutoRetry() {
        if (autoRetryJob?.isActive == true) return
        val delayMs = autoRetryDelaysMs.getOrElse(autoRetries) { autoRetryDelaysMs.last() }
        autoRetries++
        autoRetryJob = scope.launch {
            wait(delayMs)
            if (_state.value is ConnectionState.ServerError) retry()
        }
    }
}
