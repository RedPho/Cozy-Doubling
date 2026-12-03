package com.grepho.cozydoubling.features.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.components.CozyTopBar
import com.grepho.cozydoubling.features.cafe.CafeHomeCard
import com.grepho.cozydoubling.features.cafe.HomeNotificationsOffLine
import com.grepho.cozydoubling.features.cafe.CafeViewModel
import com.grepho.cozydoubling.features.cafe.homePromptText
import com.grepho.cozydoubling.features.cafe.startFocusLabel

// --- THE SCREEN ENTRY POINT ---
@Composable
fun HomeScreen(
    onNavigateToFocus: () -> Unit,
    onNavigateToShop: () -> Unit,
    onNavigateToSettings: () -> Unit,
    viewModel: HomeViewModel = viewModel(),
    cafeViewModel: CafeViewModel = viewModel()
) {
    // 1. Collect the profile state from the ViewModel
    // We use a default value while it's loading
    val profile by viewModel.profile.collectAsState()
    // The shared focus hour changes what Start Focus and the prompt under the ring say ([CAFE-08]).
    val cafeState by cafeViewModel.uiState.collectAsStateWithLifecycle()

    HomePage(
        topBar = {
            CozyTopBar(
                appName = stringResource(R.string.app_name),
                // 2. Use the real leaves count!
                currencyCount = profile?.leaves?.toInt() ?: 0,
                onShopClick = onNavigateToShop,
                onSettingsClick = onNavigateToSettings
            )
        },
        onFocusClick = onNavigateToFocus,
        cafeCard = { CafeHomeCard(cafeViewModel, modifier = Modifier.padding(top = 8.dp)) },
        footer = { HomeNotificationsOffLine(cafeViewModel) },
        startLabel = startFocusLabel(cafeState),
        prompt = homePromptText(cafeState)
    )
}

// --- THE UI COMPONENT ---
@Composable
fun HomePage(
    topBar: @Composable () -> Unit,
    onFocusClick: () -> Unit,
    cafeCard: @Composable () -> Unit = {},
    /** Quiet things at the very bottom, under the prompt: the "Notifications are off" line ([NOTIF-02]). */
    footer: @Composable () -> Unit = {},
    startLabel: String = stringResource(R.string.home_start_focus),
    prompt: String = stringResource(R.string.home_ready_prompt),
) {

    val ringColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    Scaffold(
        topBar = topBar,
        containerColor = Color.Transparent
    ) { innerPadding ->
        // Scrolls on short screens (landscape phones and tablets, large font) so the café card,
        // the ring and the prompt are always reachable; on tall screens it fills and centres as before.
        BoxWithConstraints(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
        ) {
            val ringSize = minOf(300.dp, maxWidth - 64.dp, maxHeight * 0.6f).coerceAtLeast(160.dp)
            Column(
                modifier = Modifier
                    .testTag(HOME_SCROLL_TAG)
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // The compact shared focus hour card; its details are one tap away in a sheet.
                cafeCard()

                Spacer(modifier = Modifier.weight(1f))

                // The Central Ring
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(top = 24.dp)
                        .size(ringSize)
                ) {
                    // Outer Ring: plain in every state, no countdown in it ([CAFE-08]).
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            color = ringColor,
                            style = Stroke(width = 12.dp.toPx())
                        )
                    }

                    // Start Focus Capsule Button
                    Button(
                        onClick = onFocusClick,
                        modifier = Modifier.testTag(HOME_START_FOCUS_TAG),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary
                        ),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = startLabel,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onTertiary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(32.dp))

                // Description Text
                Text(
                    text = prompt,
                    modifier = Modifier.testTag(HOME_PROMPT_TAG),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )

                Spacer(modifier = Modifier.weight(1f))
                footer()
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

const val HOME_SCROLL_TAG = "home_scroll"
const val HOME_START_FOCUS_TAG = "home_start_focus"
const val HOME_PROMPT_TAG = "home_prompt"
