package com.grepho.cozydoubling.features.journey

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.grepho.cozydoubling.core.di.ServiceLocator
import com.grepho.cozydoubling.core.profile.Profile
import com.grepho.cozydoubling.core.profile.ProfileRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class JourneyViewModel(
    private val profileRepository: ProfileRepository = ServiceLocator.profileRepository
) : ViewModel() {

    val uiState: StateFlow<ProfileUiState> = profileRepository.profile
        .map(::toUiState)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = toUiState(profileRepository.profile.value)
        )
}

/** A profile that has not loaded yet shows a blank name (the page says "Oasis") instead of English "Loading...". */
internal fun toUiState(profile: Profile?): ProfileUiState = ProfileUiState(
    username = profile?.displayName.orEmpty(),
    totalLeaves = profile?.leaves?.toInt() ?: 0,
    totalFocusMinutes = profile?.totalMinutesFocused?.toInt() ?: 0
)
