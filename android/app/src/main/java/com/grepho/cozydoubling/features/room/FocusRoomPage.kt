package com.grepho.cozydoubling.features.room

import com.grepho.cozydoubling.features.friends.RoomFriendAction
import com.grepho.cozydoubling.features.friends.FriendsViewModel
import androidx.compose.ui.platform.LocalResources
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.room.ActiveFocusSessionSnapshot
import com.grepho.cozydoubling.core.validation.TextLimits
import com.grepho.cozydoubling.features.cafe.CafeRoomLine
import com.grepho.cozydoubling.features.cafe.CafeViewModel
import kotlinx.coroutines.delay

// --- THE SCREEN ENTRY POINT ---
@Composable
fun FocusRoomScreen(
    onNavigateToSummary: (String) -> Unit,
    onEnterPipClick: (() -> Unit)? = null,
    viewModel: FocusRoomViewModel = viewModel(),
    cafeViewModel: CafeViewModel = viewModel(),
    friendsViewModel: FriendsViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val friendActionFor by friendsViewModel.roomFriendActions.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    // "Add friend" on a card ([SOC-10]): the result shows here, in the phone's language.
    LaunchedEffect(friendsViewModel) {
        friendsViewModel.refresh() // so cards of people who are already friends say "Friends"
        friendsViewModel.uiEvents.collect { messageRes ->
            snackbarHostState.showSnackbar(resources.getString(messageRes))
        }
    }
    val profile by viewModel.profile.collectAsState()
    val myName = profile?.displayName ?: "You"

    LaunchedEffect(viewModel) {
        viewModel.autoFinishEvents.collect { finishedSessionId ->
            onNavigateToSummary(finishedSessionId)
        }
    }

    val handleExit = {
        println("DEBUG: FocusRoomScreen - User requested exit")
        viewModel.finishWork { id ->
            println("DEBUG: FocusRoomScreen - Session finished, navigating to summary: $id")
            onNavigateToSummary(id)
        }
    }

    // Purely UI-driven states
    var newTaskText by remember { mutableStateOf("") }

    // Dynamically calculate your own avatar stats based on the current task list
    val currentUserParticipant = RoomParticipant(
        id = "self",
        name = myName,
        activeTaskText = uiState.tasks.find { it.id == uiState.activeTaskId }?.text ?: stringResource(R.string.room_no_active_task),
        completedTasks = uiState.tasks.count { it.isCompleted },
        totalTasks = uiState.tasks.size
    )

    BackHandler(onBack = handleExit)

    // Combine users with yourself
    val allParticipants = uiState.otherParticipants + currentUserParticipant

    FocusRoomPage(
        uiState = uiState,
        allParticipants = allParticipants,
        newTaskText = newTaskText,
        onNewTaskTextChange = { newTaskText = it },
        onTaskClick = { viewModel.onTaskClick(it) },
        onTaskToggleStatus = { viewModel.onTaskToggleStatus(it) },
        onDeleteTask = { viewModel.onDeleteTask(it) },
        onAddTask = {
            viewModel.onAddTask(newTaskText)
            newTaskText = ""
        },
        onBlockUser = { viewModel.onBlockUser(it) },
        onReportUser = { id, reason -> viewModel.onReportUser(id, reason) },
        onEnterPipClick = onEnterPipClick,
        onExitClick = handleExit,
        cafeLine = { CafeRoomLine(cafeViewModel) },
        snackbarHostState = snackbarHostState,
        friendActionFor = friendActionFor,
        onAddFriend = { friendsViewModel.onAddFriendFromRoom(it) }
    )
}

@Composable
fun rememberElapsedTimeLabel(startTimeEpochMs: Long): String {
    var elapsedSeconds by remember(startTimeEpochMs) {
        mutableStateOf(maxOf(0L, (System.currentTimeMillis() - startTimeEpochMs) / 1000L))
    }
    LaunchedEffect(startTimeEpochMs) {
        while (true) {
            elapsedSeconds = maxOf(0L, (System.currentTimeMillis() - startTimeEpochMs) / 1000L)
            delay(1000L)
        }
    }
    val hours = elapsedSeconds / 3600
    val minutes = (elapsedSeconds % 3600) / 60
    val seconds = elapsedSeconds % 60
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

@Composable
fun FocusPipOverlay(snapshot: ActiveFocusSessionSnapshot) {
    val elapsedLabel = rememberElapsedTimeLabel(snapshot.startTimeEpochMs)
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = elapsedLabel,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                ) {
                    Text(
                        text = stringResource(R.string.room_focusing_now, snapshot.participantCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                text = snapshot.activeTaskText.ifBlank { stringResource(R.string.room_cozy_room) },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.room_tasks_done, snapshot.completedTasks, snapshot.totalTasks),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// --- THE UI COMPONENT ---
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusRoomPage(
    uiState: FocusRoomUiState,
    allParticipants: List<RoomParticipant>,
    newTaskText: String,
    onNewTaskTextChange: (String) -> Unit,
    onTaskClick: (String) -> Unit,
    onTaskToggleStatus: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onAddTask: () -> Unit,
    onBlockUser: (String) -> Unit,
    onReportUser: (String, String) -> Unit,
    onEnterPipClick: (() -> Unit)? = null,
    onExitClick: () -> Unit,
    cafeLine: @Composable () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    friendActionFor: (String) -> RoomFriendAction = { RoomFriendAction.ADD },
    /** Null hides "Add friend" on the cards. */
    onAddFriend: ((String) -> Unit)? = null
) {
    val elapsedLabel = rememberElapsedTimeLabel(uiState.sessionStartEpochMs)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { /* Minimal as per design */ },
                navigationIcon = {
                    IconButton(onClick = onExitClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.room_leave_label), tint = MaterialTheme.colorScheme.primary)
                    }
                },
                actions = {
                    if (onEnterPipClick != null) {
                        IconButton(onClick = onEnterPipClick) {
                            Icon(
                                imageVector = Icons.Default.PictureInPictureAlt,
                                contentDescription = stringResource(R.string.room_enter_pip_label),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        },
        bottomBar = {
            TaskBottomSheet(
                tasks = uiState.tasks,
                activeTaskId = uiState.activeTaskId,
                onTaskClick = onTaskClick,
                onTaskToggleStatus = onTaskToggleStatus,
                onDeleteTask = onDeleteTask,
                newTaskText = newTaskText,
                onNewTaskTextChange = onNewTaskTextChange,
                onAddTask = onAddTask
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.room_cozy_room),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary
            )
            cafeLine()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Groups,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.room_focusing_now, allParticipants.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (uiState.connectionStatus != RoomConnectionStatus.CONNECTED) {
                        val statusRes = if (uiState.connectionStatus == RoomConnectionStatus.CONNECTING) {
                            R.string.room_status_connecting
                        } else {
                            R.string.room_status_reconnecting
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                        ) {
                            Text(
                                text = stringResource(statusRes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = elapsedLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // The Grid (2 columns as per user request to keep styles)
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(allParticipants, key = { it.id }) { participant ->
                    ParticipantCard(
                        participant = participant,
                        onBlock = { onBlockUser(participant.id) },
                        onReport = { reason -> onReportUser(participant.id, reason) },
                        friendAction = friendActionFor(participant.id),
                        onAddFriend = onAddFriend?.let { add -> { add(participant.id) } }
                    )
                }
            }
        }
    }
}

@Composable
fun ParticipantCard(
    participant: RoomParticipant,
    onBlock: () -> Unit,
    onReport: (String) -> Unit,
    friendAction: RoomFriendAction = RoomFriendAction.ADD,
    /** Null hides the friend item ([SOC-10]). */
    onAddFriend: (() -> Unit)? = null
) {
    val progress = if (participant.totalTasks > 0) {
        participant.completedTasks.toFloat() / participant.totalTasks.toFloat()
    } else 0f

    var showMenu by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    val isSelf = participant.id == "self"

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("room_participant_card_${participant.id}"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // --- More Menu (Top Right) ---
            if (!isSelf) {
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("room_participant_options_${participant.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.room_options_label),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        if (onAddFriend != null) {
                            // Friends already, or asked from this room: shown, but nothing to tap.
                            val (labelRes, icon) = when (friendAction) {
                                RoomFriendAction.ADD -> R.string.room_add_friend to Icons.Default.PersonAdd
                                RoomFriendAction.REQUESTED -> R.string.room_friend_requested to Icons.Default.Schedule
                                RoomFriendAction.FRIENDS -> R.string.room_already_friends to Icons.Default.Check
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(labelRes)) },
                                enabled = friendAction == RoomFriendAction.ADD,
                                onClick = {
                                    showMenu = false
                                    onAddFriend()
                                },
                                leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                modifier = Modifier.testTag("room_participant_add_friend_${participant.id}")
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.friends_report_user)) },
                            onClick = {
                                showMenu = false
                                showReportDialog = true
                            },
                            leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null, modifier = Modifier.size(18.dp)) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.friends_block_user)) },
                            onClick = {
                                showMenu = false
                                onBlock()
                            },
                            leadingIcon = { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(18.dp)) }
                        )
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    // Progress Ring
                    CircularProgressIndicator(
                        progress = { 1f },
                        modifier = Modifier.size(80.dp),
                        color = Color.LightGray.copy(alpha = 0.2f),
                        strokeWidth = 6.dp
                    )
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(80.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 6.dp,
                        strokeCap = StrokeCap.Round
                    )
                    // Initials Circle
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = participant.name.take(2).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = participant.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = stringResource(R.string.room_participant_stats, participant.activeTaskText.ifBlank { stringResource(R.string.room_no_active_task) }, participant.completedTasks, participant.totalTasks),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (showReportDialog) {
        ReportDialog(
            onDismiss = { showReportDialog = false },
            onReport = { reason ->
                onReport(reason)
                showReportDialog = false
            }
        )
    }
}

@Composable
fun ReportDialog(
    onDismiss: () -> Unit,
    onReport: (String) -> Unit
) {
    val reasons = listOf(
        R.string.report_reason_name,
        R.string.report_reason_task,
        R.string.report_reason_harassment,
        R.string.report_reason_spam,
        R.string.report_reason_other
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.friends_report_user)) },
        text = {
            // Scrolls so every reason is reachable on a landscape phone.
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                reasons.forEach { reasonRes ->
                    val reason = stringResource(reasonRes)
                    TextButton(
                        onClick = { onReport(reason) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(reason, textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun TaskBottomSheet(
    tasks: List<FocusTask>,
    activeTaskId: String?,
    onTaskClick: (String) -> Unit,
    onTaskToggleStatus: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    newTaskText: String,
    onNewTaskTextChange: (String) -> Unit,
    onAddTask: () -> Unit
) {
    val completedCount = tasks.count { it.isCompleted }

    Surface(
        modifier = Modifier.fillMaxWidth().imePadding(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        shadowElevation = 16.dp
    ) {
        Column(modifier = Modifier.padding(24.dp)) {
            // --- Title & Progress Pill ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.room_my_tasks),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                    shape = CircleShape
                ) {
                    Text(
                        text = stringResource(R.string.room_tasks_done, completedCount, tasks.size),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // --- Task List ---
            // At most a quarter of the screen (and 240dp), so on a landscape phone the room above stays visible.
            val screenHeight = LocalConfiguration.current.screenHeightDp.dp
            LazyColumn(modifier = Modifier.heightIn(max = taskListMaxHeight(screenHeight))) {
                items(tasks) { task ->
                    val isActive = task.id == activeTaskId

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("room_task_row_${task.text}")
                            .clickable { onTaskClick(task.id) },
                        shape = RoundedCornerShape(16.dp),
                        color = when {
                            isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
                            task.isCompleted -> Color.Transparent
                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.1f)
                        },
                        border = if (isActive)
                            BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                        else BorderStroke(1.dp, Color.LightGray.copy(alpha = 0.2f))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = task.isCompleted,
                                onCheckedChange = { onTaskToggleStatus(task.id) },
                                modifier = Modifier.testTag("room_task_checkbox_${task.text}")
                            )
                            Text(
                                text = task.text,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal
                                ),
                                color = if (task.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface
                            )

                            if (isActive && !task.isCompleted) {
                                Icon(
                                    imageVector = Icons.Default.FlashOn,
                                    contentDescription = stringResource(R.string.room_active_task_label),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }

                            if (!task.isCompleted) {
                                IconButton(
                                    onClick = { onDeleteTask(task.id) },
                                    modifier = Modifier
                                        .size(24.dp)
                                        .testTag("room_task_delete_${task.text}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_delete),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // --- Input Area ---
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = newTaskText,
                    onValueChange = { onNewTaskTextChange(TextLimits.limitInput(it, TextLimits.MAX_TASK_TEXT_LENGTH)) },
                    placeholder = { Text(stringResource(R.string.room_next_task_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .testTag("room_task_input"),
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                )
                Spacer(modifier = Modifier.width(12.dp))
                FloatingActionButton(
                    onClick = onAddTask,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("room_add_task_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.friends_add_title))
                }
            }
        }
    }
}

/** The task list's height cap: a quarter of the screen, never more than 240dp, never less than one row (72dp). */
internal fun taskListMaxHeight(screenHeight: Dp): Dp = (screenHeight / 4).coerceIn(72.dp, 240.dp)
