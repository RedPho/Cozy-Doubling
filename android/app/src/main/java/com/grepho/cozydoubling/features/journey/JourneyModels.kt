package com.grepho.cozydoubling.features.journey

/** What the Journey tab shows. A blank [username] means the profile has not loaded yet. */
data class ProfileUiState(
    val username: String,
    val totalLeaves: Int,
    val totalFocusMinutes: Int
)
