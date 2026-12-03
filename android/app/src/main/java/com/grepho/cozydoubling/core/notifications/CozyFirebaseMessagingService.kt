package com.grepho.cozydoubling.core.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.MainActivity
import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.di.ServiceLocator
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.TimeZone

class CozyFirebaseMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        println("DEBUG: FCM - New registration token generated")
        serviceScope.launch {
            ServiceLocator.notificationRepository.updateToken(token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        println("DEBUG: FCM - Message received from: ${message.from}")

        val cafePush = CafePushText.parse(message.data)
        if (cafePush != null) {
            showCafeNotification(cafePush, message.data)
            return
        }

        val friendRequestPush = FriendRequestPushText.parse(message.data)
        if (friendRequestPush != null) {
            showFriendRequestNotification(friendRequestPush)
            return
        }

        // Handle data payload
        val title = message.notification?.title ?: message.data["title"] ?: getString(R.string.app_name)
        val body = message.notification?.body ?: message.data["body"] ?: getString(R.string.notif_friend_focusing_fallback)

        showNotification(
            title,
            body,
            channelName = getString(R.string.notif_channel_friend_activity_name),
            channelDescription = getString(R.string.notif_channel_friend_activity_desc)
        )
    }

    /** Shared focus hour pushes ([CAFE-08]): own channel (mutable on its own in system settings), wording in the phone's language. */
    private fun showCafeNotification(push: CafePush, data: Map<String, String>) {
        val (title, body) = when (push) {
            is CafePush.HeadsUp -> resources.getQuantityString(R.plurals.cafe_push_heads_up_title, push.minutes, push.minutes) to
                if (push.multiplier > 1) getString(R.string.cafe_push_heads_up_body_leaves, push.multiplier)
                else getString(R.string.cafe_push_heads_up_body)
            is CafePush.Opening -> getString(R.string.cafe_push_open_title) to when {
                push.multiplier <= 1 -> getString(R.string.cafe_push_open_body)
                push.endsAtMs != null -> getString(
                    R.string.cafe_push_open_body_leaves,
                    push.multiplier,
                    CafeClock.localTime(push.endsAtMs, TimeZone.getDefault(), DateFormat.is24HourFormat(this))
                )
                // An older server sends no end time: name no clock time.
                else -> getString(R.string.cafe_push_open_body) + " " +
                    getString(R.string.cafe_push_heads_up_body_leaves, push.multiplier)
            }
        }
        // The same tag replaces rather than stacks, so a repeated delivery never shows twice.
        showNotification(
            title = title,
            body = body,
            channelId = CAFE_CHANNEL_ID,
            channelName = getString(R.string.notif_channel_cafe_name),
            channelDescription = getString(R.string.notif_channel_cafe_desc),
            tag = data["tag"] ?: "cafe",
            notificationId = CAFE_NOTIFICATION_ID
        )
    }

    /** Friend requests ([SOC-09]): own channel, wording in the phone's language, one per sender. */
    private fun showFriendRequestNotification(push: FriendRequestPush) {
        val name = push.name
        val (title, body) = when (push) {
            is FriendRequestPush.Received -> getString(R.string.friend_request_push_title) to
                if (name != null) getString(R.string.friend_request_push_body, name)
                else getString(R.string.friend_request_push_body_unnamed)
            is FriendRequestPush.Accepted -> getString(R.string.friend_accepted_push_title) to
                if (name != null) getString(R.string.friend_accepted_push_body, name)
                else getString(R.string.friend_accepted_push_body_unnamed)
        }
        showNotification(
            title = title,
            body = body,
            channelId = FRIEND_REQUESTS_CHANNEL_ID,
            channelName = getString(R.string.notif_channel_friend_requests_name),
            channelDescription = getString(R.string.notif_channel_friend_requests_desc),
            tag = push.tag,
            notificationId = FRIEND_REQUEST_NOTIFICATION_ID
        )
    }

    private fun showNotification(
        title: String,
        body: String,
        channelId: String = FRIEND_CHANNEL_ID,
        channelName: String,
        channelDescription: String,
        tag: String? = null,
        notificationId: Int = CAFE_NOTIFICATION_ID
    ) {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                channelName,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = channelDescription
            }
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.primary_sage))
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        if (tag != null) {
            notificationManager.notify(tag, notificationId, notification)
        } else {
            notificationManager.notify(System.currentTimeMillis().toInt(), notification)
        }
    }

    private companion object {
        const val FRIEND_CHANNEL_ID = "friend_activity_channel"
        const val CAFE_CHANNEL_ID = "cafe_hours_channel"
        const val CAFE_NOTIFICATION_ID = 7_001
        const val FRIEND_REQUESTS_CHANNEL_ID = "friend_requests_channel"
        const val FRIEND_REQUEST_NOTIFICATION_ID = 7_002
    }
}
