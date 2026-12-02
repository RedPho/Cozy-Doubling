package com.grepho.cozydoubling

import com.grepho.cozydoubling.core.notifications.CafePushText
import com.grepho.cozydoubling.core.notifications.FriendRequestPush
import com.grepho.cozydoubling.core.notifications.FriendRequestPushText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [SOC-09] Friend request pushes are read from FCM data and kept apart from café and room-entry pushes. */
class FriendRequestPushTest {

    @Test
    fun readsARequestAndAnAcceptanceWithTheSendersName() {
        assertEquals(
            FriendRequestPush.Received(name = "Alice", tag = "friend:id-a"),
            FriendRequestPushText.parse(mapOf("type" to "friend_request", "name" to " Alice ", "tag" to "friend:id-a"))
        )
        assertEquals(
            FriendRequestPush.Accepted(name = "Bob", tag = "friend:id-b"),
            FriendRequestPushText.parse(mapOf("type" to "friend_accepted", "name" to "Bob", "tag" to "friend:id-b"))
        )
    }

    @Test
    fun aMissingNameOrTagStillGivesAPush() {
        assertEquals(
            FriendRequestPush.Received(name = null, tag = "friend"),
            FriendRequestPushText.parse(mapOf("type" to "friend_request", "name" to "  "))
        )
        assertEquals(
            FriendRequestPush.Accepted(name = null, tag = "friend"),
            FriendRequestPushText.parse(mapOf("type" to "friend_accepted", "tag" to ""))
        )
    }

    @Test
    fun otherPushesAreLeftAlone() {
        assertNull(FriendRequestPushText.parse(mapOf("type" to "cafe_opening", "people" to "3")))
        assertNull(FriendRequestPushText.parse(mapOf("title" to "Friend Focusing!")))
        assertNull(FriendRequestPushText.parse(mapOf("type" to "friend_declined", "name" to "Alice")))
        assertNull(FriendRequestPushText.parse(emptyMap()))
        // And the café parser does not claim friend request pushes.
        assertNull(CafePushText.parse(mapOf("type" to "friend_request", "name" to "Alice")))
    }
}
