package com.grepho.cozydoubling.features.friends

data class FriendUiState(
    val id: String,
    val name: String,
    val playerTag: String,
    val lastSessionDuration: Int? = null,
    /** When the friend's last focus session ended, epoch ms; shown as "2 hours ago" in the phone's language. */
    val lastSessionEndedAtMs: Long? = null,
    val lastTaskText: String? = null,
    val friendsSince: String? = null
)