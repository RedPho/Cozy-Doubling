package com.grepho.cozydoubling.data.local

import android.content.Context
import androidx.core.content.edit
import com.grepho.cozydoubling.core.notifications.NotificationNudgeState
import com.grepho.cozydoubling.core.notifications.NotificationNudgeStore

/** Keeps the "turn on notifications" banner's snooze on this phone only. */
class SharedPrefsNotificationNudgeStore(context: Context) : NotificationNudgeStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): NotificationNudgeState = NotificationNudgeState(
        dismissCount = prefs.getInt(KEY_COUNT, 0),
        lastDismissedAtMs = prefs.getLong(KEY_LAST, 0L)
    )

    override fun save(state: NotificationNudgeState) {
        prefs.edit {
            putInt(KEY_COUNT, state.dismissCount)
            putLong(KEY_LAST, state.lastDismissedAtMs)
        }
    }

    private companion object {
        const val PREFS_NAME = "cozy_notification_nudge"
        const val KEY_COUNT = "dismiss_count"
        const val KEY_LAST = "last_dismissed_at_ms"
    }
}
