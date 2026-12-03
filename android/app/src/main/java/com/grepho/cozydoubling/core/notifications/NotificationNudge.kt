package com.grepho.cozydoubling.core.notifications

/** Remembers when the home "turn on notifications" banner was waved away (local to this phone). */
data class NotificationNudgeState(
    val dismissCount: Int = 0,
    val lastDismissedAtMs: Long = 0
)

interface NotificationNudgeStore {
    fun load(): NotificationNudgeState
    fun save(state: NotificationNudgeState)
}

/**
 * When to ask people to turn notifications on ([CAFE-04], [NOTIF-01], [NOTIF-02]).
 *
 * The shared focus hour's nudge is calm on purpose: it shows only while notifications are off, hides
 * for a week after "Not now", and stops for good after 3 of them. Home's bottom line and Settings are
 * quieter, so they always show while notifications are off.
 */
object NotificationNudgePolicy {
    const val SNOOZE_MS = 7 * 24 * 60 * 60 * 1000L
    const val MAX_DISMISSALS = 3

    fun shouldShow(notificationsEnabled: Boolean, state: NotificationNudgeState, nowMs: Long): Boolean {
        if (notificationsEnabled || state.dismissCount >= MAX_DISMISSALS) return false
        return state.lastDismissedAtMs == 0L || nowMs - state.lastDismissedAtMs >= SNOOZE_MS
    }

    /** Right after "Save me a seat" the reminder matters most, so the weekly snooze is skipped. */
    fun shouldShowAfterSavingSeat(notificationsEnabled: Boolean, state: NotificationNudgeState): Boolean =
        !notificationsEnabled && state.dismissCount < MAX_DISMISSALS

    /**
     * The quiet "Notifications are off" line at the bottom of Home ([NOTIF-02]): always there while
     * notifications are off, with no snooze and no dismissal count, but never next to the card's own nudge.
     */
    fun shouldShowOnHome(notificationsEnabled: Boolean, nudgeOnCard: Boolean): Boolean =
        !notificationsEnabled && !nudgeOnCard

    /** Settings > Notifications: no snooze and no dismissal count, ever. */
    fun shouldShowInSettings(notificationsEnabled: Boolean): Boolean = !notificationsEnabled

    fun dismissed(state: NotificationNudgeState, nowMs: Long): NotificationNudgeState =
        state.copy(dismissCount = state.dismissCount + 1, lastDismissedAtMs = nowMs)
}
