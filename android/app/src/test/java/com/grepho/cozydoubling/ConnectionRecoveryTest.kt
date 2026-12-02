package com.grepho.cozydoubling

import com.grepho.cozydoubling.core.auth.AuthStatus
import com.grepho.cozydoubling.core.network.ConnectionMonitor
import com.grepho.cozydoubling.core.network.ConnectionStateManager.ConnectionState
import com.grepho.cozydoubling.data.local.InMemoryTokenStore
import com.grepho.cozydoubling.data.remote.ApiClient
import com.grepho.cozydoubling.data.remote.RemoteAuthRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [AUTH-04] [AUTH-09] The connection page is for real outages: blips and a slow first request after
 * opening the app never show it, and it clears by itself once the server answers.
 */
class ConnectionRecoveryTest {

    /** Waits that the test releases one by one, so timing is exact and instant. */
    private class ManualWaits {
        val requested = mutableListOf<Long>()
        private val pending = ArrayDeque<CompletableDeferred<Unit>>()
        suspend fun wait(ms: Long) {
            requested += ms
            val gate = CompletableDeferred<Unit>()
            pending.addLast(gate)
            gate.await()
        }
        fun releaseNext() = pending.removeFirst().complete(Unit)
        val waiting: Int get() = pending.count { !it.isCompleted }
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val waits = ManualWaits()
    private var refreshes = 0
    private var serverUp = true
    private lateinit var monitor: ConnectionMonitor

    private fun newMonitor() = ConnectionMonitor(
        scope = scope,
        refresh = {
            refreshes++
            if (!serverUp) monitor.reportServerError()
        },
        wait = waits::wait,
        offlineGraceMs = 3_000,
        autoRetryDelaysMs = listOf(3_000, 10_000),
    ).also { monitor = it }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun aShortNetworkBlipShowsNoPage() {
        newMonitor()
        monitor.updateConnectivity(false)
        assertEquals(ConnectionState.Available, monitor.state.value)
        monitor.updateConnectivity(true)
        assertEquals(ConnectionState.Available, monitor.state.value)
        assertEquals(0, refreshes)
    }

    @Test
    fun aLastingOutageShowsNoInternetAndClearsByItselfWhenBack() {
        newMonitor()
        monitor.updateConnectivity(false)
        waits.releaseNext() // 3 s offline
        assertEquals(ConnectionState.Offline, monitor.state.value)

        monitor.updateConnectivity(true)
        assertEquals(1, refreshes)
        assertEquals(ConnectionState.Available, monitor.state.value)
    }

    @Test
    fun aServerProblemRetriesByItselfUntilTheServerAnswers() {
        newMonitor()
        serverUp = false
        monitor.reportServerError()
        assertEquals(ConnectionState.ServerError, monitor.state.value)

        waits.releaseNext() // first automatic retry, still down
        assertEquals(1, refreshes)
        assertEquals(ConnectionState.ServerError, monitor.state.value)

        serverUp = true
        waits.releaseNext() // second automatic retry, back up
        assertEquals(2, refreshes)
        assertEquals(ConnectionState.Available, monitor.state.value)
        assertEquals(listOf(3_000L, 10_000L), waits.requested)
    }

    @Test
    fun theServerAnsweringClearsThePageAndStopsRetrying() {
        newMonitor()
        monitor.reportServerError()
        monitor.reportServerReachable()
        assertEquals(ConnectionState.Available, monitor.state.value)
        assertEquals(0, refreshes)
    }

    @Test
    fun comingBackToTheAppRetriesWithoutATap() {
        newMonitor()
        monitor.reportServerError()
        monitor.onAppForeground()
        assertEquals(1, refreshes)
        assertEquals(ConnectionState.Available, monitor.state.value)

        monitor.onAppForeground() // nothing to fix: no extra request
        assertEquals(1, refreshes)
    }

    @Test
    fun tryAgainWhileOfflineSaysOfflineWithoutARequest() {
        newMonitor()
        monitor.updateConnectivity(false)
        monitor.retry()
        assertEquals(ConnectionState.Offline, monitor.state.value)
        assertEquals(0, refreshes)
    }

    // --- Checking the saved login when the app opens ---

    private fun authRepoFailing(times: Int, calls: IntArray, transient: () -> Unit, waited: MutableList<Long>): Pair<RemoteAuthRepository, InMemoryTokenStore> {
        val client = ApiClient(
            baseUrl = "http://mockserver:8000",
            customOkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
                calls[0]++
                if (calls[0] <= times) throw java.net.UnknownHostException("network not ready yet")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"id":"u1","display_name":"Ada","player_tag":"ADA12345"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
        )
        // Token saved after construction so only the test's own check runs.
        val store = InMemoryTokenStore()
        val repo = RemoteAuthRepository(
            apiClient = client,
            tokenStore = store,
            onTransientRestoreFailure = transient,
            restoreRetryDelaysMs = listOf(1_000, 2_000, 4_000),
            wait = { waited += it }
        )
        store.saveToken("saved_token")
        return repo to store
    }

    @Test
    fun aSlowNetworkRightAfterOpeningTheAppIsRetriedQuietly() = runBlocking {
        val calls = intArrayOf(0)
        var pageShown = false
        val waited = mutableListOf<Long>()
        val (repo, store) = authRepoFailing(times = 2, calls = calls, transient = { pageShown = true }, waited = waited)

        repo.restoreSession()

        assertEquals(AuthStatus.Authenticated("u1"), repo.authStatus.value)
        assertFalse("no connection page for a blip", pageShown)
        assertEquals(listOf(1_000L, 2_000L), waited)
        assertEquals(3, calls[0])
        assertEquals("saved_token", store.loadToken())
    }

    @Test
    fun aRealOutageShowsThePageAfterTheQuietRetriesAndKeepsTheLogin() = runBlocking {
        val calls = intArrayOf(0)
        var pageShown = false
        val waited = mutableListOf<Long>()
        val (repo, store) = authRepoFailing(times = 100, calls = calls, transient = { pageShown = true }, waited = waited)

        repo.restoreSession()

        assertTrue(pageShown)
        assertEquals(AuthStatus.Initializing, repo.authStatus.value)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), waited)
        assertEquals(4, calls[0])
        assertEquals("saved_token", store.loadToken())
    }
}
