package com.grepho.cozydoubling

import com.grepho.cozydoubling.data.fake.FakeFriendsRepository
import com.grepho.cozydoubling.data.fake.FakeProfileRepository
import com.grepho.cozydoubling.data.fake.FakeSafetyRepository
import com.grepho.cozydoubling.data.remote.ApiClient
import com.grepho.cozydoubling.data.remote.RemoteAuthRepository
import com.grepho.cozydoubling.data.remote.RemoteFriendsRepository
import com.grepho.cozydoubling.data.remote.RemoteProfileRepository
import com.grepho.cozydoubling.features.friends.FriendRequestException
import com.grepho.cozydoubling.features.friends.FriendRequestFailure
import com.grepho.cozydoubling.features.friends.FriendRequestResult
import com.grepho.cozydoubling.features.friends.RoomFriendAction
import com.grepho.cozydoubling.features.friends.roomFriendAction
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SOC-10] "Add friend" on someone's card in the focus room. */
class RoomAddFriendTest {

    @Test
    fun theCardOffersAddFriendUntilAskedOrAlreadyFriends() {
        val friends = setOf("u_friend")
        val requested = setOf("u_asked")
        assertEquals(RoomFriendAction.ADD, roomFriendAction("u_new", friends, requested))
        assertEquals(RoomFriendAction.REQUESTED, roomFriendAction("u_asked", friends, requested))
        assertEquals(RoomFriendAction.FRIENDS, roomFriendAction("u_friend", friends, requested))
        // Became friends after asking (they accepted): "Friends" wins.
        assertEquals(RoomFriendAction.FRIENDS, roomFriendAction("u_friend", friends, requested + "u_friend"))
    }

    @Test
    fun addFriendSendsTheRoomUserIdAndReadsTheOutcome() = runBlocking {
        val sentBodies = mutableListOf<String>()
        val interceptor = Interceptor { chain ->
            val request = chain.request()
            fun respond(code: Int, body: String) = Response.Builder()
                .request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
            when (request.url.encodedPath) {
                "/api/friends/request-user" -> {
                    val buffer = okio.Buffer()
                    request.body?.writeTo(buffer)
                    val body = buffer.readUtf8()
                    sentBodies += body
                    when {
                        "u_mutual" in body -> respond(200, """{"ok":true,"message":"Friend request accepted!","result":"accepted"}""")
                        "u_blocked" in body -> respond(403, """{"detail":"You have blocked this user.","code":"friend_you_blocked"}""")
                        else -> respond(200, """{"ok":true,"message":"Friend request sent!","result":"sent"}""")
                    }
                }
                "/api/friends", "/api/friends/requests" -> respond(200, "[]")
                else -> respond(200, """{"ok":true}""")
            }
        }
        val apiClient = ApiClient(
            baseUrl = "http://mockserver:8000",
            customOkHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()
        )
        val profileRepo = RemoteProfileRepository(apiClient, RemoteAuthRepository(apiClient))
        val friendsRepo = RemoteFriendsRepository(apiClient, profileRepo, authRepository = null)

        assertEquals(FriendRequestResult.SENT, friendsRepo.sendFriendRequestToUser("u_new"))
        assertEquals("""{"user_id":"u_new"}""", sentBodies.first())
        assertEquals(FriendRequestResult.ACCEPTED, friendsRepo.sendFriendRequestToUser("u_mutual"))

        val failure = try {
            friendsRepo.sendFriendRequestToUser("u_blocked")
            null
        } catch (e: FriendRequestException) {
            e.failure
        }
        assertEquals(FriendRequestFailure.YOU_BLOCKED, failure)
    }

    @Test
    fun offlineStandInAcceptsTheirRequestAndRefusesFriendsAndSelf() = runBlocking {
        val profileRepo = FakeProfileRepository()
        val safetyRepo = FakeSafetyRepository()
        val friendsRepo = FakeFriendsRepository(profileRepo, safetyRepo)

        val pendingId = friendsRepo.pendingRequests.value.first().id
        assertEquals(FriendRequestResult.ACCEPTED, friendsRepo.sendFriendRequestToUser(pendingId))
        assertTrue(friendsRepo.friends.value.any { it.id == pendingId })

        fun failureOf(userId: String): FriendRequestFailure? = runBlocking {
            try {
                friendsRepo.sendFriendRequestToUser(userId)
                null
            } catch (e: FriendRequestException) {
                e.failure
            }
        }
        assertEquals(FriendRequestFailure.ALREADY_FRIENDS, failureOf(pendingId))
        assertEquals(FriendRequestFailure.SELF, failureOf(profileRepo.profile.value!!.id))
        safetyRepo.blockUser("u_someone")
        assertEquals(FriendRequestFailure.YOU_BLOCKED, failureOf("u_someone"))
        assertEquals(FriendRequestResult.SENT, friendsRepo.sendFriendRequestToUser("u_stranger"))
    }
}
