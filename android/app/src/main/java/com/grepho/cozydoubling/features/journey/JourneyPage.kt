package com.grepho.cozydoubling.features.journey

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.grepho.cozydoubling.R

// --- THE SCREEN ENTRY POINT ---
@Composable
fun JourneyScreen(
    modifier: Modifier = Modifier,
    viewModel: JourneyViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    JourneyPage(
        uiState = uiState,
        modifier = modifier
    )
}

// --- THE UI COMPONENT ---
@Composable
fun JourneyPage(
    uiState: ProfileUiState,
    modifier: Modifier = Modifier
) {
    val totalMinutes = uiState.totalFocusMinutes
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val timeString = if (hours > 0) {
        stringResource(R.string.summary_time_format_hours, hours, minutes)
    } else {
        stringResource(R.string.summary_time_format_minutes, minutes)
    }

    // Scrolls so both cards stay reachable on short screens (landscape tablets and phones, large font).
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(JOURNEY_SCROLL_TAG)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(32.dp))

        // --- 1. Avatar Section ---
        Surface(
            modifier = Modifier.size(140.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
            shadowElevation = 4.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                // Background image/gradient circle
                Box(
                    modifier = Modifier
                        .fillMaxSize(0.98f)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                )
                // Existing initial avatar logic
                Text(
                    text = uiState.username.take(1).uppercase(),
                    style = MaterialTheme.typography.displayMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = if (uiState.username.isBlank()) {
                stringResource(R.string.tab_oasis)
            } else {
                stringResource(R.string.journey_oasis_of, uiState.username)
            },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(40.dp))

        // --- 2. Stats Cards (Vertical Stack) ---
        JourneyStatCard(
            title = stringResource(R.string.journey_total_leaves),
            value = String.format("%,d", uiState.totalLeaves),
            icon = Icons.Default.Eco
        )

        Spacer(modifier = Modifier.height(16.dp))

        JourneyStatCard(
            title = stringResource(R.string.journey_focus_time),
            value = timeString,
            icon = Icons.Default.AccessTime
        )

        Spacer(modifier = Modifier.height(24.dp))
    }
}

const val JOURNEY_SCROLL_TAG = "journey_scroll"

@Composable
fun JourneyStatCard(
    title: String,
    value: String,
    icon: ImageVector
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.tertiary),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiary, modifier = Modifier.size(24.dp))
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(text = value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(text = title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

// --- Mock Preview ---
@Preview(showBackground = true)
@Composable
fun ProfilePagePreview() {
    MaterialTheme {
        JourneyPage(
            uiState = ProfileUiState(
                username = "CozyPanda",
                totalLeaves = 1450,
                totalFocusMinutes = 124
            )
        )
    }
}