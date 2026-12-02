package com.grepho.cozydoubling.features.cafe

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import com.grepho.cozydoubling.core.theming.ThemePalette
import com.grepho.cozydoubling.core.cafe.NextCardReward
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeDay
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.components.NotificationsEnabledEffect
import com.grepho.cozydoubling.core.components.rememberTurnOnNotifications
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

/**
 * The home card for The Long Table ([CAFE-01], [CAFE-05]). Quiet most of the day; from an hour before
 * it starts until it ends it turns into a warm banner, so people who keep notifications off still see
 * that everyone is gathering. It says who is coming, shows the Leaves multiplier and the stamp card.
 */
@Composable
fun CafeHomeCard(
    viewModel: CafeViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    NotificationsEnabledEffect(viewModel::onNotificationsEnabledChanged)
    val onTurnOn = rememberTurnOnNotifications(viewModel::onNotificationsEnabledChanged)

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
            // While the table is open the seat line already says who is here.
            if (state.phase !is CafePhase.Open) {
                PeopleNowLine(state.peopleInRoom)
                Spacer(modifier = Modifier.height(10.dp))
            }

            when (val phase = state.phase) {
                is CafePhase.Open -> {
                    CardTitle(stringResource(R.string.cafe_open_title))
                }
                is CafePhase.Soon -> {
                    CardTitle(stringResource(R.string.cafe_opens_in, cafeCountdownText(phase.msUntilStart)))
                    CardDetail(stringResource(R.string.cafe_opens_at, cafeLocalTimeText(phase.startsAtMs)))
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
                    CardDetail(stringResource(R.string.cafe_in, cafeCountdownText(phase.msUntilStart)))
                }
                CafePhase.Unknown -> Unit
            }

            state.seatLine?.let { line ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = seatLineText(line),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("cafe_seat_line")
                )
            }

            if (state.leafMultiplier > 1 || state.newSinceSaved > 0) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.leafMultiplier > 1) {
                        CafeChip(stringResource(R.string.cafe_leaves_chip, state.leafMultiplier), highlighted, "cafe_leaves_chip")
                    }
                    if (state.newSinceSaved > 0) {
                        CafeChip(
                            pluralStringResource(R.plurals.cafe_new_since_saved, state.newSinceSaved, state.newSinceSaved),
                            highlighted,
                            "cafe_new_since_saved"
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            StampCups(state.stamps)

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

/** The words for a [SeatLine]; all counts go through plurals so every language reads right. */
@Composable
fun seatLineText(line: SeatLine): String = when (line) {
    SeatLine.NobodyYet -> stringResource(R.string.cafe_line_nobody_yet)
    SeatLine.FirstIsMe -> stringResource(R.string.cafe_line_first_is_me)
    SeatLine.OneComing -> stringResource(R.string.cafe_line_one_coming)
    is SeatLine.MeAndOthers -> pluralStringResource(R.plurals.cafe_line_me_and_others, line.others, line.others)
    is SeatLine.Coming -> pluralStringResource(R.plurals.cafe_line_coming, line.people, line.people)
    is SeatLine.TableSet -> stringResource(R.string.cafe_line_table_set, cafeLocalTimeText(line.endsAtMs))
    is SeatLine.AtTable -> pluralStringResource(
        R.plurals.cafe_line_at_table, line.people, line.people, cafeLocalTimeText(line.endsAtMs)
    )
}

@Composable
private fun CafeChip(text: String, highlighted: Boolean, tag: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (highlighted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (highlighted) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.testTag(tag)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/** The loyalty card ([CAFE-07]): one cup per stamp, filled for the ones collected. */
@Composable
private fun StampCups(stamps: StampRow) {
    val caption = stringResource(R.string.cafe_stamps_caption, stamps.filled, stamps.total, stamps.stampMinutes)
    Column(modifier = Modifier.testTag("cafe_stamp_row").semantics(mergeDescendants = true) { contentDescription = caption }) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(stamps.total) { index ->
                val filled = index < stamps.filled
                Icon(
                    Icons.Default.LocalCafe,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (filled) LocalContentColor.current else LocalContentColor.current.copy(alpha = 0.25f)
                )
            }
        }
        Text(
            text = caption,
            style = MaterialTheme.typography.labelSmall,
            color = LocalContentColor.current.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 4.dp)
        )
    }
    stamps.reward?.let { reward ->
        Spacer(modifier = Modifier.height(8.dp))
        CardRewardPreview(reward)
    }
}

/** What the full card gives, before it is earned ([CAFE-07]): the theme in its real colours, or the Leaves. */
@Composable
private fun CardRewardPreview(reward: NextCardReward) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.testTag("cafe_card_reward").semantics(mergeDescendants = true) {}
    ) {
        when (reward) {
            is NextCardReward.Theme -> {
                reward.palette?.let {
                    ThemeTile(it)
                    Spacer(modifier = Modifier.width(10.dp))
                }
                Text(
                    text = stringResource(R.string.cafe_card_reward_theme),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }
            is NextCardReward.Leaves -> Text(
                text = pluralStringResource(R.plurals.cafe_card_reward_leaves, reward.amount, reward.amount),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/** A tiny screen painted in the theme: its background, a primary top bar, a card and two accents. */
@Composable
private fun ThemeTile(palette: ThemePalette) {
    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.background)
            .border(1.dp, palette.surfaceVariant, RoundedCornerShape(10.dp))
            .testTag("cafe_card_reward_tile")
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(9.dp).background(palette.primary))
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 5.dp, bottom = 5.dp)
                .size(width = 24.dp, height = 18.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(palette.primaryContainer)
        )
        Row(
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(palette.secondary))
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(palette.tertiary))
        }
    }
}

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

/** One slim line under the room title: the next Long Table, or that it is on now (with its multiplier). */
@Composable
fun CafeRoomLine(viewModel: CafeViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val leaves = if (state.leafMultiplier > 1) " · " + stringResource(R.string.cafe_leaves_chip, state.leafMultiplier) else ""
    val text = when (val phase = state.phase) {
        is CafePhase.Open -> stringResource(R.string.cafe_room_open, cafeLocalTimeText(phase.endsAtMs)) + leaves
        is CafePhase.Soon -> stringResource(R.string.cafe_room_next, cafeLocalTimeText(phase.startsAtMs), cafeCountdownText(phase.msUntilStart)) + leaves
        is CafePhase.Later -> stringResource(R.string.cafe_room_next, cafeLocalTimeText(phase.startsAtMs), cafeCountdownText(phase.msUntilStart)) + leaves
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
