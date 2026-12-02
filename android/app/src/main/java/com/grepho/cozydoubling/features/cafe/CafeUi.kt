package com.grepho.cozydoubling.features.cafe

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeDay
import com.grepho.cozydoubling.core.cafe.CafePhase
import java.util.TimeZone

@Composable
fun cafeCountdownText(ms: Long): String {
    val countdown = CafeClock.countdown(ms)
    return when {
        countdown.hours == 0 -> stringResource(R.string.cafe_duration_m, countdown.minutes)
        countdown.minutes == 0 -> stringResource(R.string.cafe_duration_h, countdown.hours)
        else -> stringResource(R.string.cafe_duration_hm, countdown.hours, countdown.minutes)
    }
}

@Composable
fun cafeLocalTimeText(epochMs: Long): String {
    val context = LocalContext.current
    return CafeClock.localTime(epochMs, TimeZone.getDefault(), DateFormat.is24HourFormat(context))
}

/** Re-checks on every resume, so coming back from system settings updates the banner at once. */
@Composable
fun NotificationsEnabledEffect(onChanged: (Boolean) -> Unit) {
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        onChanged(NotificationManagerCompat.from(context).areNotificationsEnabled())
        onPauseOrDispose { }
    }
}

/** A permission result faster than this means no prompt was shown (a person can't answer that fast). */
private const val PROMPT_SKIPPED_WITHIN_MS = 600L

private fun openAppNotificationSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

/**
 * The home café card. Quiet most of the day; from an hour before opening until closing it turns
 * into a warm banner, so people who keep notifications off still see that the café is gathering.
 */
@Composable
fun CafeHomeCard(
    viewModel: CafeViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    NotificationsEnabledEffect(viewModel::onNotificationsEnabledChanged)

    // Android skips its prompt once notifications were refused for good and answers "no" at once.
    // Only then do we open the app's notification settings; a "no" typed into the prompt is respected.
    var askedAtMs by remember { mutableLongStateOf(0L) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onNotificationsEnabledChanged(granted)
        val promptWasSkipped = System.currentTimeMillis() - askedAtMs < PROMPT_SKIPPED_WITHIN_MS
        if (!granted && promptWasSkipped) openAppNotificationSettings(context)
    }
    val onTurnOn = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedAtMs = System.currentTimeMillis()
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openAppNotificationSettings(context)
        }
    }

    CafeHomeCardContent(
        state = state,
        onToggleSeat = viewModel::onToggleSeat,
        onNudgeTurnOn = onTurnOn,
        onNudgeNotNow = viewModel::onNudgeNotNow,
        modifier = modifier
    )
}

@Composable
fun CafeHomeCardContent(
    state: CafeUiState,
    onToggleSeat: () -> Unit,
    onNudgeTurnOn: () -> Unit,
    onNudgeNotNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.phase == CafePhase.Unknown) return

    val highlighted = state.highlighted
    val container = if (highlighted) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
    }
    val onContainer = if (highlighted) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("cafe_home_card"),
        shape = RoundedCornerShape(28.dp),
        color = container,
        contentColor = onContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (highlighted) 0f else 0.4f)),
        shadowElevation = if (highlighted) 3.dp else 0.dp
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            PeopleNowLine(state.peopleInRoom)
            Spacer(modifier = Modifier.height(10.dp))

            when (val phase = state.phase) {
                is CafePhase.Open -> {
                    CardTitle(stringResource(R.string.cafe_open_title))
                    CardDetail(stringResource(R.string.cafe_open_until, cafeLocalTimeText(phase.endsAtMs)))
                }
                is CafePhase.Soon -> {
                    CardTitle(stringResource(R.string.cafe_opens_in, cafeCountdownText(phase.msUntilStart)))
                    CardDetail(withSeats(stringResource(R.string.cafe_opens_at, cafeLocalTimeText(phase.startsAtMs)), state.seatsSaved))
                }
                is CafePhase.Later -> {
                    val time = cafeLocalTimeText(phase.startsAtMs)
                    val serverNow = phase.startsAtMs - phase.msUntilStart
                    val day = CafeClock.dayOf(phase.startsAtMs, serverNow, TimeZone.getDefault())
                    val title = if (day == CafeDay.TODAY) {
                        stringResource(R.string.cafe_next_today, time)
                    } else {
                        stringResource(R.string.cafe_next_tomorrow, time)
                    }
                    Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    CardDetail(withSeats(stringResource(R.string.cafe_in, cafeCountdownText(phase.msUntilStart)), state.seatsSaved))
                }
                CafePhase.Unknown -> Unit
            }

            if (state.canSaveSeat) {
                Spacer(modifier = Modifier.height(12.dp))
                SeatButton(mySeat = state.mySeat, busy = state.seatBusy, highlighted = highlighted, onClick = onToggleSeat)
            }

            if (state.showNotificationNudge) {
                Spacer(modifier = Modifier.height(12.dp))
                NotificationNudge(onTurnOn = onNudgeTurnOn, onNotNow = onNudgeNotNow)
            }
        }
    }
}

@Composable
private fun withSeats(base: String, seatsSaved: Int): String =
    if (seatsSaved > 0) "$base · ${pluralStringResource(R.plurals.cafe_seats_saved, seatsSaved, seatsSaved)}" else base

@Composable
private fun PeopleNowLine(people: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(
                    color = if (people > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    shape = CircleShape
                )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = if (people > 0) {
                pluralStringResource(R.plurals.cafe_people_now, people, people)
            } else {
                stringResource(R.string.cafe_quiet_now)
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("cafe_people_now")
        )
    }
}

@Composable
private fun CardTitle(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.LocalCafe, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CardDetail(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = LocalContentColor.current.copy(alpha = 0.75f),
        modifier = Modifier.padding(top = 2.dp)
    )
}

@Composable
private fun SeatButton(mySeat: Boolean, busy: Boolean, highlighted: Boolean, onClick: () -> Unit) {
    if (mySeat) {
        val cancelLabel = stringResource(R.string.cafe_cancel_seat)
        OutlinedButton(
            onClick = onClick,
            enabled = !busy,
            modifier = Modifier.testTag("cafe_seat_button").semantics { contentDescription = cancelLabel }
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.cafe_seat_saved))
        }
    } else {
        val colors = if (highlighted) {
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.tertiary,
                contentColor = MaterialTheme.colorScheme.onTertiary
            )
        } else {
            ButtonDefaults.filledTonalButtonColors()
        }
        Button(
            onClick = onClick,
            enabled = !busy,
            colors = colors,
            modifier = Modifier.testTag("cafe_seat_button")
        ) {
            Text(stringResource(R.string.cafe_save_seat))
        }
    }
}

@Composable
private fun NotificationNudge(onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().testTag("cafe_notification_nudge")
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.cafe_nudge_text), style = MaterialTheme.typography.bodySmall)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onNotNow) { Text(stringResource(R.string.cafe_nudge_not_now)) }
                TextButton(onClick = onTurnOn) { Text(stringResource(R.string.cafe_nudge_turn_on), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** One slim line under the room title: the next café hour, or that it is open now. */
@Composable
fun CafeRoomLine(viewModel: CafeViewModel) {
    val state by viewModel.uiState.collectAsState()
    val text = when (val phase = state.phase) {
        is CafePhase.Open -> stringResource(R.string.cafe_room_open, cafeLocalTimeText(phase.endsAtMs))
        is CafePhase.Soon -> stringResource(R.string.cafe_room_next, cafeLocalTimeText(phase.startsAtMs), cafeCountdownText(phase.msUntilStart))
        is CafePhase.Later -> stringResource(R.string.cafe_room_next, cafeLocalTimeText(phase.startsAtMs), cafeCountdownText(phase.msUntilStart))
        CafePhase.Unknown -> return
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp).testTag("cafe_room_line")) {
        Icon(
            Icons.Default.LocalCafe,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = if (state.highlighted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (state.highlighted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (state.highlighted) FontWeight.Medium else FontWeight.Normal
        )
    }
}
