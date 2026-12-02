package com.grepho.cozydoubling.features.home

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.PaintingStyle.Companion.Stroke
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.components.CozyTopBar
import com.grepho.cozydoubling.features.cafe.CafeHomeCard
import com.grepho.cozydoubling.features.cafe.CafeViewModel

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
        cafeCard = { CafeHomeCard(cafeViewModel, modifier = Modifier.padding(top = 8.dp)) }
    )
}

// --- THE UI COMPONENT ---
@Composable
fun HomePage(
    topBar: @Composable () -> Unit,
    onFocusClick: () -> Unit,
    cafeCard: @Composable () -> Unit = {},
) {

    val ringColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    Scaffold(
        topBar = topBar,
        containerColor = Color.Transparent
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Café hours banner: the next café hour, who is here now, "Save me a seat".
            cafeCard()

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // The Central Ring (shrinks on short screens so the café banner always fits)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .sizeIn(maxWidth = 300.dp, maxHeight = 300.dp)
                        .aspectRatio(1f)
                ) {
                    // Outer Ring
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            color = ringColor,
                            style = Stroke(width = 12.dp.toPx())
                        )
                    }

                    // Start Focus Capsule Button
                    Button(
                        onClick = onFocusClick,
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
                                text = stringResource(R.string.home_start_focus),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onTertiary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(40.dp))

                // Description Text
                Text(
                    text = stringResource(R.string.home_ready_prompt),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }
    }
}