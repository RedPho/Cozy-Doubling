package com.grepho.cozydoubling.features.cafe

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.cafe.CafeClock
import com.grepho.cozydoubling.core.cafe.CafeFace
import com.grepho.cozydoubling.core.cafe.CafePhase
import com.grepho.cozydoubling.core.cafe.NextCardReward
import com.grepho.cozydoubling.core.components.NotificationsEnabledEffect
import com.grepho.cozydoubling.core.components.rememberTurnOnNotifications
import com.grepho.cozydoubling.core.theming.ThemePalette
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

/**
 * A time in the phone's time zone and 12/24-hour setting. Its spaces don't break, so a wrapping line
 * never leaves "PM" alone on the next one.
 */
@Composable
fun cafeLocalTimeText(epochMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
    val context = LocalContext.current
    return CafeClock.localTime(epochMs, timeZone, DateFormat.is24HourFormat(context)).replace(' ', ' ')
}

/**
 * The shared focus hour on Home ([CAFE-08]): a compact card (line 1, who is coming, the chips and
 * "I'll be there"), and a details sheet one tap away. Start Focus stays the first thing on Home.
 */
@Composable
fun CafeHomeCard(
    viewModel: CafeViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    NotificationsEnabledEffect(viewModel::onNotificationsEnabledChanged)
    val onTurnOn = rememberTurnOnNotifications(viewModel::onNotificationsEnabledChanged)
    var detailsOpen by rememberSaveable { mutableStateOf(false) }
    // Material's compact window height (e.g. a phone in landscape), from the window's own size.
    val windowHeightDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp().value.toInt() }
    val compactHeight = CafeLayout.isCompactHeight(windowHeightDp)

    CafeHomeCardContent(
        state = state,
        compactHeight = compactHeight,
        onOpenDetails = { detailsOpen = true },
        onToggleSeat = viewModel::onToggleSeat,
        onNudgeTurnOn = onTurnOn,
        onNudgeNotNow = viewModel::onNudgeNotNow,
        modifier = modifier
    )

    if (detailsOpen && state.phase != CafePhase.Unknown) {
        CafeDetailsSheet(
            state = state,
            onDismiss = { detailsOpen = false },
            onToggleSeat = viewModel::onToggleSeat,
            onNudgeTurnOn = onTurnOn,
            onNudgeNotNow = viewModel::onNudgeNotNow
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CafeHomeCardContent(
    state: CafeUiState,
    onOpenDetails: () -> Unit,
    onToggleSeat: () -> Unit,
    onNudgeTurnOn: () -> Unit,
    onNudgeNotNow: () -> Unit,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false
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
        onClick = onOpenDetails,
        modifier = modifier.fillMaxWidth().testTag("cafe_home_card"),
        shape = RoundedCornerShape(24.dp),
        color = container,
        contentColor = onContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (highlighted) 0f else 0.4f)),
        shadowElevation = if (highlighted) 3.dp else 0.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CardTitleLine(state)

            // Line 2: who is coming, or who is here. Left out in a compact height (landscape).
            if (!compactHeight) {
                WhoLine(state, lineTag = "cafe_people_line")
            }

            val chips: @Composable () -> Unit = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (state.leafMultiplier > 1) {
                        CafeChip(
                            stringResource(R.string.cafe_leaves_chip, state.leafMultiplier),
                            highlighted,
                            "cafe_leaves_chip",
                            Modifier.align(Alignment.CenterVertically)
                        )
                    }
                    CafeChip(
                        stringResource(R.string.cafe_stamp_chip, state.stamps.filled, state.stamps.total),
                        highlighted,
                        "cafe_stamp_chip",
                        Modifier.align(Alignment.CenterVertically)
                    )
                }
            }
            if (state.canSaveSeat) {
                ChipsAndButton(chips) { CompactSeatButton(state, highlighted, onToggleSeat, "cafe_seat_button") }
            } else {
                chips()
            }

            if (state.showNewPersonHint && !compactHeight) {
                Text(
                    text = stringResource(R.string.cafe_new_person_hint),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = LocalContentColor.current.copy(alpha = 0.8f),
                    modifier = Modifier.testTag("cafe_reward_hint")
                )
            }

            if (state.showNudgeOnCard) {
                NudgeLine(state.headsUpMinutes, onNudgeTurnOn, onNudgeNotNow, "cafe_card_nudge")
            }
        }
    }
}

/**
 * The chips and "I'll be there" in one of two tidy arrangements, never a button floating alone:
 * - both fit on one line (one-line widths): chips at the left, the button at the right, centred;
 * - otherwise: the chips (wrapping if they must), and under them the button, full width.
 * The choice uses one-line widths, so it holds in every language and at every font size.
 */
@Composable
private fun ChipsAndButton(chips: @Composable () -> Unit, button: @Composable () -> Unit) {
    val gap = 8.dp
    Layout(contents = listOf(chips, button), modifier = Modifier.fillMaxWidth()) { (chipsPart, buttonPart), constraints ->
        val chipsMeasurable = chipsPart.first()
        val buttonMeasurable = buttonPart.first()
        val gapPx = gap.roundToPx()
        val width = constraints.maxWidth
        val buttonWidth = buttonMeasurable.maxIntrinsicWidth(Constraints.Infinity)
        val chipsWidth = chipsMeasurable.maxIntrinsicWidth(Constraints.Infinity)
        if (chipsWidth + gapPx + buttonWidth <= width) {
            val buttonPlaceable = buttonMeasurable.measure(Constraints(maxWidth = buttonWidth))
            val chipsPlaceable = chipsMeasurable.measure(Constraints(maxWidth = width - buttonWidth - gapPx))
            val height = maxOf(buttonPlaceable.height, chipsPlaceable.height)
            layout(width, height) {
                chipsPlaceable.place(0, (height - chipsPlaceable.height) / 2)
                buttonPlaceable.place(width - buttonPlaceable.width, (height - buttonPlaceable.height) / 2)
            }
        } else {
            val chipsPlaceable = chipsMeasurable.measure(Constraints(maxWidth = width))
            val buttonPlaceable = buttonMeasurable.measure(Constraints.fixedWidth(width))
            layout(width, chipsPlaceable.height + gapPx + buttonPlaceable.height) {
                chipsPlaceable.place(0, 0)
                buttonPlaceable.place(0, chipsPlaceable.height + gapPx)
            }
        }
    }
}

/** "Shared focus hour · tonight at 21:00 ›", "· starts in 25 min ›" or "· on now, until 22:00 ›". */
@Composable
private fun CardTitleLine(state: CafeUiState) {
    val title = when (val phase = state.phase) {
        is CafePhase.Later -> {
            val time = cafeLocalTimeText(phase.startsAtMs)
            val serverNow = phase.startsAtMs - phase.msUntilStart
            when (CafeDayWord.of(phase.startsAtMs, serverNow, TimeZone.getDefault())) {
                HourDay.TONIGHT -> stringResource(R.string.cafe_next_tonight, time)
                HourDay.TODAY -> stringResource(R.string.cafe_next_today, time)
                HourDay.TOMORROW -> stringResource(R.string.cafe_next_tomorrow, time)
            }
        }
        is CafePhase.Soon -> stringResource(R.string.cafe_starts_in, cafeCountdownText(phase.msUntilStart))
        is CafePhase.Open -> stringResource(R.string.cafe_on_now, cafeLocalTimeText(phase.endsAtMs))
        CafePhase.Unknown -> return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).testTag("cafe_title")
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

/** The people line, or during the hour the initials, "+N" and "5 focusing now". Nothing when hidden. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhoLine(state: CafeUiState, lineTag: String) {
    val line = state.peopleLine ?: return
    if (line is PeopleLine.Focusing) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (state.faces.isNotEmpty()) {
                Faces(state.faces, state.moreFaces, Modifier.align(Alignment.CenterVertically))
            }
            Text(
                text = peopleLineText(line),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.CenterVertically).testTag(lineTag)
            )
        }
    } else {
        Text(
            text = peopleLineText(line),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.testTag(lineTag)
        )
    }
}

/** The words for a [PeopleLine]; every count goes through plurals so each language reads right. */
@Composable
fun peopleLineText(line: PeopleLine): String = when (line) {
    is PeopleLine.OthersSaid -> pluralStringResource(R.plurals.cafe_people_said, line.people, line.people)
    is PeopleLine.MeAndOthers -> pluralStringResource(R.plurals.cafe_me_and_others_said, line.others, line.others)
    is PeopleLine.RewardBetween -> stringResource(
        R.string.cafe_reward_between, line.multiplier, cafeLocalTimeText(line.startsAtMs), cafeLocalTimeText(line.endsAtMs)
    )
    is PeopleLine.Focusing -> pluralStringResource(R.plurals.cafe_focusing_now, line.people, line.people)
    is PeopleLine.RewardUntil -> stringResource(R.string.cafe_reward_until, line.multiplier, cafeLocalTimeText(line.endsAtMs))
}

/** Up to 4 initials of people in the room, then "+N". Initials only: never a name. */
@Composable
private fun Faces(faces: List<CafeFace>, more: Int, modifier: Modifier = Modifier) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.testTag("cafe_faces")
    ) {
        faces.forEach { face ->
            val (background, foreground) = FACE_COLOURS[Math.floorMod(face.colorSeed, FACE_COLOURS.size)]
            // A minimum size, not a fixed one: the initials grow with the font scale.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(background)
                    .defaultMinSize(minWidth = 28.dp, minHeight = 28.dp)
                    .padding(horizontal = 4.dp)
            ) {
                Text(text = face.initials, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = foreground)
            }
        }
        if (more > 0) {
            Text(
                text = stringResource(R.string.cafe_more_faces, more),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** Soft backgrounds with dark text, readable in light and dark themes alike. */
private val FACE_COLOURS = listOf(
    Color(0xFFF6D6AD) to Color(0xFF3D2A12),
    Color(0xFFCFE3C3) to Color(0xFF1F3317),
    Color(0xFFC9DDF2) to Color(0xFF15283D),
    Color(0xFFF2CBD3) to Color(0xFF3D1520),
    Color(0xFFE0D3F0) to Color(0xFF2A1A3D),
    Color(0xFFF3E6A8) to Color(0xFF3A3210),
    Color(0xFFBFE3DF) to Color(0xFF123532),
    Color(0xFFEAD7C7) to Color(0xFF3B2618)
)

@Composable
private fun CafeChip(text: String, highlighted: Boolean, tag: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (highlighted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (highlighted) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.testTag(tag)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            // 8dp sides keep both chips and "I'll be there" on one line on a 360dp phone.
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * The card's "I'll be there". It must read as a button, not as one more chip: a filled rounded
 * rectangle (chips are stadiums) in a colour the chips never use, raised a little, about 36dp tall so
 * it does not tower over the chip row. Saved, it is an outlined rectangle. Surface(onClick) keeps the
 * tap target at least 48×48dp (minimum interactive size) around it.
 */
@Composable
private fun CompactSeatButton(state: CafeUiState, highlighted: Boolean, onClick: () -> Unit, tag: String) {
    val ink = LocalContentColor.current
    val saved = state.mySeat
    // Calm card: olive on the cream card, next to peach chips. Warm card: a raised cream button next
    // to dark-brown chips.
    val container = when {
        saved -> Color.Transparent
        highlighted -> MaterialTheme.colorScheme.surface
        else -> MaterialTheme.colorScheme.primary
    }
    val content = when {
        saved -> ink
        highlighted -> ink
        else -> MaterialTheme.colorScheme.onPrimary
    }
    Surface(
        onClick = onClick,
        enabled = !state.seatBusy,
        shape = RoundedCornerShape(10.dp),
        color = container,
        contentColor = content,
        border = if (saved) BorderStroke(1.dp, ink.copy(alpha = 0.6f)) else null,
        shadowElevation = if (saved) 0.dp else 2.dp,
        modifier = Modifier.semantics { role = Role.Button }.testTag(tag)
    ) {
        Text(
            text = stringResource(if (saved) R.string.cafe_seat_saved else R.string.cafe_save_seat),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            // Centred when the button spans the card (see ChipsAndButton).
            textAlign = TextAlign.Center,
            modifier = Modifier
                .alpha(if (state.seatBusy) 0.6f else 1f)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

/** "I'll be there", or an outlined "✓ You'll be there" that gives the place up when tapped again. */
@Composable
private fun SeatButton(state: CafeUiState, highlighted: Boolean, onClick: () -> Unit, tag: String) {
    val modifier = Modifier.heightIn(min = 48.dp).testTag(tag)
    if (state.mySeat) {
        // In the card's (or sheet's) own text colour, so it stays readable on the warm highlight.
        val ink = LocalContentColor.current
        OutlinedButton(
            onClick = onClick,
            enabled = !state.seatBusy,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = ink),
            border = BorderStroke(1.dp, ink.copy(alpha = 0.5f)),
            modifier = modifier
        ) {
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
        Button(onClick = onClick, enabled = !state.seatBusy, colors = colors, modifier = modifier) {
            Text(stringResource(R.string.cafe_save_seat))
        }
    }
}

/**
 * "🔔 Get a reminder 15 min before · Turn on · ✕" on one line where it fits; with a long language or a
 * large font, "Turn on" and ✕ move to the next line instead of squeezing the text. ✕ counts as "Not now" ([CAFE-04]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NudgeLine(minutes: Int, onTurnOn: () -> Unit, onNotNow: () -> Unit, tag: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().testTag(tag)
    ) {
        FlowRow(modifier = Modifier.fillMaxWidth().padding(start = 12.dp)) {
            Text(
                text = pluralStringResource(R.plurals.cafe_nudge_line, minutes, minutes),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f).align(Alignment.CenterVertically).padding(vertical = 8.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.CenterVertically)) {
                TextButton(onClick = onTurnOn, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cafe_nudge_turn_on), fontWeight = FontWeight.Bold)
                }
                // IconButton keeps a 48×48dp tap target.
                IconButton(onClick = onNotNow) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cafe_nudge_not_now), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** The quiet "Notifications are off · Turn on" line at the bottom of Home, wired to the card's view model ([NOTIF-02]). */
@Composable
fun HomeNotificationsOffLine(viewModel: CafeViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val onTurnOn = rememberTurnOnNotifications(viewModel::onNotificationsEnabledChanged)
    if (state.showNotificationsOffLine) NotificationsOffLine(onTurnOn)
}

/**
 * One muted line, no background and no ✕: it stays while notifications are off but never competes with
 * Start Focus. "Turn on" moves under the text when a long language or a large font needs it ([NOTIF-02]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationsOffLine(onTurnOn: () -> Unit, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        horizontalArrangement = Arrangement.Center,
        modifier = modifier.fillMaxWidth().testTag(HOME_NOTIFICATIONS_OFF_TAG)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.CenterVertically)) {
            Icon(
                imageVector = Icons.Outlined.NotificationsOff,
                contentDescription = null,
                tint = muted.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.home_notifications_off),
                style = MaterialTheme.typography.bodySmall,
                color = muted
            )
        }
        TextButton(
            onClick = onTurnOn,
            modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically)
        ) {
            Text(stringResource(R.string.cafe_nudge_turn_on), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The details sheet ([CAFE-08]): what the hour is, when, who is coming, why come, the nudge and the button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CafeDetailsSheet(
    state: CafeUiState,
    onDismiss: () -> Unit,
    onToggleSeat: () -> Unit,
    onNudgeTurnOn: () -> Unit,
    onNudgeNotNow: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        CafeDetailsContent(state, onToggleSeat, onNudgeTurnOn, onNudgeNotNow)
    }
}

@Composable
fun CafeDetailsContent(
    state: CafeUiState,
    onToggleSeat: () -> Unit,
    onNudgeTurnOn: () -> Unit,
    onNudgeNotNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
            .testTag("cafe_details_sheet")
    ) {
        Text(
            text = stringResource(R.string.cafe_name),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(text = stringResource(R.string.cafe_sheet_description), style = MaterialTheme.typography.bodyMedium)
        state.hour?.let { CitiesLine(it.startsAtMs) }

        if (state.peopleLine != null) {
            SectionHeading(stringResource(R.string.cafe_sheet_whos_coming))
            WhoLine(state, lineTag = "cafe_seat_line")
        }

        SectionHeading(stringResource(R.string.cafe_sheet_why_come))
        if (state.leafMultiplier > 1) {
            Text(
                text = stringResource(R.string.cafe_why_leaves, state.leafMultiplier),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        StampCups(state.stamps)
        state.stamps.reward?.let { CardRewardPreview(it) }

        if (state.showNudgeInSheet) {
            NudgeLine(state.headsUpMinutes, onNudgeTurnOn, onNudgeNotNow, "cafe_notification_nudge")
        }
        if (state.canSaveSeat) {
            SeatButton(state, state.highlighted, onToggleSeat, "cafe_sheet_seat_button")
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 4.dp)
    )
}

/** "21:00 for you · 20:00 in Berlin · 15:00 in New York", from the phone's time zone setting only. */
@Composable
private fun CitiesLine(startsAtMs: Long) {
    val phoneZone = TimeZone.getDefault()
    val cities = SharedHourCities.pick(phoneZone, startsAtMs)
    if (cities.size < 2) return
    Text(
        text = stringResource(
            R.string.cafe_sheet_cities,
            cafeLocalTimeText(startsAtMs, phoneZone),
            cafeLocalTimeText(startsAtMs, cities[0].timeZone),
            stringResource(cityName(cities[0])),
            cafeLocalTimeText(startsAtMs, cities[1].timeZone),
            stringResource(cityName(cities[1]))
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = LocalContentColor.current.copy(alpha = 0.8f),
        modifier = Modifier.testTag("cafe_cities")
    )
}

private fun cityName(city: SharedHourCity): Int = when (city) {
    SharedHourCity.BERLIN -> R.string.cafe_city_berlin
    SharedHourCity.NEW_YORK -> R.string.cafe_city_new_york
    SharedHourCity.LONDON -> R.string.cafe_city_london
    SharedHourCity.TOKYO -> R.string.cafe_city_tokyo
    SharedHourCity.ISTANBUL -> R.string.cafe_city_istanbul
    SharedHourCity.LOS_ANGELES -> R.string.cafe_city_los_angeles
}

/** The loyalty card ([CAFE-07]): "Focus 15 min in an hour to collect a stamp.", 10 cups and "4/10". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StampCups(stamps: StampRow) {
    val count = stringResource(R.string.cafe_stamps_count, stamps.filled, stamps.total)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.testTag("cafe_stamp_row")
    ) {
        Text(
            text = pluralStringResource(R.plurals.cafe_why_stamp, stamps.stampMinutes, stamps.stampMinutes),
            style = MaterialTheme.typography.bodyMedium
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = count }
        ) {
            repeat(stamps.total) { index ->
                val filled = index < stamps.filled
                Icon(
                    Icons.Default.LocalCafe,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp).align(Alignment.CenterVertically),
                    tint = if (filled) LocalContentColor.current else LocalContentColor.current.copy(alpha = 0.25f)
                )
            }
            Text(
                text = count,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 4.dp).align(Alignment.CenterVertically)
            )
        }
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
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
            is NextCardReward.Leaves -> Text(
                text = pluralStringResource(R.plurals.cafe_card_reward_leaves, reward.amount, reward.amount),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/** A tiny screen painted in the theme: its background, a primary top bar, a card and two accents. No text. */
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

/** What Start Focus says on Home ([CAFE-08]): "Start focusing" while the hour is on. */
@Composable
fun startFocusLabel(state: CafeUiState): String =
    if (HomeFocus.saysStartFocusing(state)) stringResource(R.string.home_start_focusing) else stringResource(R.string.home_start_focus)

/** The prompt under the ring ([CAFE-08]); the ring itself stays plain. */
@Composable
fun homePromptText(state: CafeUiState): String = when (val prompt = HomeFocus.prompt(state)) {
    FocusPrompt.Usual -> stringResource(R.string.home_ready_prompt)
    is FocusPrompt.StartsSoon -> stringResource(R.string.home_prompt_soon, cafeLocalTimeText(prompt.startsAtMs))
    is FocusPrompt.EarnsLeaves -> stringResource(R.string.home_prompt_on, cafeLocalTimeText(prompt.endsAtMs), prompt.multiplier)
}

/** One slim line under the room title: the next shared focus hour, or that it is on now (with its multiplier). */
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

/** The quiet "Notifications are off" line at the bottom of Home ([NOTIF-02]). */
const val HOME_NOTIFICATIONS_OFF_TAG = "home_notifications_off"
