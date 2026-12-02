package com.grepho.cozydoubling.core.network

import com.grepho.cozydoubling.core.auth.AuthStatus
import com.grepho.cozydoubling.core.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** The app-wide connection page state; the rules live in [ConnectionMonitor]. */
object ConnectionStateManager {

    sealed class ConnectionState {
        object Available : ConnectionState()
        object Offline : ConnectionState()
        object ServerError : ConnectionState()
        object Refreshing : ConnectionState()
    }

    private val monitor = ConnectionMonitor(
        scope = CoroutineScope(Dispatchers.Main + SupervisorJob()),
        refresh = {
            // Still checking the saved login: check it again (it reports its own failure).
            if (ServiceLocator.authRepository.authStatus.value is AuthStatus.Initializing) {
                ServiceLocator.authRepository.restoreSession()
            } else {
                ServiceLocator.profileRepository.refreshProfile()
            }
        }
    )

    val state: StateFlow<ConnectionState> = monitor.state

    /** Fired after each retry so screens (like the focus room) can reconnect too. */
    val retryEvents: SharedFlow<Unit> = monitor.retryEvents

    fun updateConnectivity(isOnline: Boolean) = monitor.updateConnectivity(isOnline)

    fun reportServerError() = monitor.reportServerError()

    fun reportServerReachable() = monitor.reportServerReachable()

    fun onAppForeground() = monitor.onAppForeground()

    fun retry() = monitor.retry()
}
