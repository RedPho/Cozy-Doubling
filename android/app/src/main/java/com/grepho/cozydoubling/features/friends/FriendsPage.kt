package com.grepho.cozydoubling.features.friends

import android.text.format.DateUtils
import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.grepho.cozydoubling.R
import com.grepho.cozydoubling.core.profile.Profile
import com.grepho.cozydoubling.core.validation.TextLimits
import kotlinx.coroutines.launch

// --- THE SCREEN ENTRY POINT ---
@Composable
fun FriendsScreen(
    snackbarHostState: SnackbarHostState,
    viewModel: FriendsViewModel = viewModel()
) {
    // 1. Collect both flows from the ViewModel
    val friendsList by viewModel.friends.collectAsState()
    val pendingRequests by viewModel.pendingRequests.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()

    val profile by viewModel.profile.collectAsState()
    val resources = LocalResources.current

    LaunchedEffect(Unit) {
        viewModel.onRefresh(showErrorOnFailure = false)
    }

    LaunchedEffect(Unit) {
        viewModel.uiEvents.collect { messageRes ->
            snackbarHostState.showSnackbar(resources.getString(messageRes))
        }
    }


    FriendsPage(
        myTag = profile?.playerTag ?: "", // Pass your tag
        friendsList = friendsList,
        pendingRequests = pendingRequests,
        isRefreshing = isRefreshing,
        onRefresh = { viewModel.onRefresh(showErrorOnFailure = true) },
        onAddFriend = { tag -> viewModel.onSendRequest(tag) },
        onAcceptRequest = { id -> viewModel.onAcceptRequest(id) },
        onRejectRequest = { id -> viewModel.onRejectRequest(id) },
        onRemoveFriend = { id -> viewModel.onRemoveFriend(id) },
        onBlockUser = { id -> viewModel.onBlockUser(id) },
        onReportUser = { id, reason -> viewModel.onReportUser(id, reason) }
    )
}

// --- THE UI COMPONENT ---
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsPage(
    myTag: String,
    friendsList: List<FriendUiState>,
    pendingRequests: List<Profile>,
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onAddFriend: (String) -> Unit,
    onAcceptRequest: (String) -> Unit,
    onRejectRequest: (String) -> Unit,
    onRemoveFriend: (String) -> Unit,
    onBlockUser: (String) -> Unit,
    onReportUser: (String, String) -> Unit
) {
    // 1. Add state for the Add Friend dialog
    var showAddDialog by remember { mutableStateOf(false) }
    var newFriendTag by remember { mutableStateOf("") }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val clipboardLabel = stringResource(R.string.friends_friend_code_clipboard)

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
                .testTag("friends_list"),
            contentPadding = PaddingValues(top = 24.dp, bottom = 100.dp) // Extra padding for the FAB
        ) {
            // --- 1. Connect Code Capsule ---
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(32.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = stringResource(R.string.friends_connect_code_label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.clickable {
                                scope.launch {
                                    val clipData = ClipData.newPlainText(clipboardLabel, myTag)
                                    clipboard.setClipEntry(ClipEntry(clipData))
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = myTag,
                                    modifier = Modifier.testTag("friends_connect_code"),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.action_ok), modifier = Modifier.size(18.dp), tint = Color.Gray)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(32.dp))
            }

            // --- 2. Pending Requests ---
            if (pendingRequests.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.MailOutline, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.Gray)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.friends_pending_requests, pendingRequests.size), style = MaterialTheme.typography.titleSmall)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
                items(pendingRequests) { request ->
                    PendingRequestCard(
                        name = request.displayName,
                        tag = request.playerTag,
                        onAccept = { onAcceptRequest(request.id) },
                        onReject = { onRejectRequest(request.id) }
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }
                item { Spacer(modifier = Modifier.height(24.dp)) }
            }

            // --- 3. Your Neighbourhood (Friend List) ---
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Groups, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.Gray)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.friends_neighbourhood_title, friendsList.size), style = MaterialTheme.typography.titleSmall)
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
            items(friendsList) { friend ->
                FriendCard(
                    friend = friend,
                    onRemove = { onRemoveFriend(friend.id) },
                    onBlock = { onBlockUser(friend.id) },
                    onReport = { reason -> onReportUser(friend.id, reason) }
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
        }

        // 2. Add the Floating Action Button
        FloatingActionButton(
            onClick = { showAddDialog = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
                .testTag(FRIENDS_ADD_BUTTON_TAG),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = CircleShape
        ) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.friends_add_title))
        }
    }

    // 3. Add Friend Dialog
    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(stringResource(R.string.friends_add_title)) },
            text = {
                OutlinedTextField(
                    value = newFriendTag,
                    onValueChange = { newFriendTag = TextLimits.limitInput(it, TextLimits.MAX_FRIEND_CODE_LENGTH) },
                    placeholder = { Text(stringResource(R.string.friends_enter_code_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("friends_add_input"),
                    shape = RoundedCornerShape(16.dp)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddFriend(newFriendTag)
                        newFriendTag = ""
                        showAddDialog = false
                    },
                    enabled = newFriendTag.isNotBlank(),
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.friends_send_request))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        newFriendTag = ""
                        showAddDialog = false
                    }
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}


@Composable
fun PendingRequestCard(
    name: String,
    tag: String,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_request_card_$tag"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = name, style = MaterialTheme.typography.titleSmall)
                Text(text = "#$tag", style = MaterialTheme.typography.labelSmall)
            }
            TextButton(
                onClick = onReject,
                modifier = Modifier.testTag("pending_reject_$tag")
            ) {
                Text(stringResource(R.string.action_reject), color = MaterialTheme.colorScheme.error)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onAccept,
                shape = CircleShape,
                modifier = Modifier.testTag("pending_accept_$tag")
            ) {
                Text(stringResource(R.string.action_accept))
            }
        }
    }
}


@Composable
fun FriendCard(
    friend: FriendUiState,
    onRemove: () -> Unit,
    onBlock: () -> Unit,
    onReport: (String) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var showRemoveDialog by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("friends_card_${friend.id}"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // --- 1. Simple Avatar (Just the initial) ---
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = friend.name.take(1).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            // --- 2. Identity & The Story ---
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${friend.name} #${friend.playerTag}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(4.dp))

                // The "Story" logic
                val storyText = if (friend.lastTaskText != null) {
                    stringResource(
                        R.string.friends_last_focus,
                        friend.lastSessionEndedAtMs?.let {
                            DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                        } ?: "",
                        friend.lastSessionDuration ?: 0,
                        friend.lastTaskText
                    )
                } else {
                    stringResource(R.string.friends_no_sessions)
                }

                Text(
                    text = storyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // --- 3. More Menu ---
            Box {
                IconButton(
                    onClick = { showMenu = true },
                    modifier = Modifier.testTag("friends_more_${friend.id}")
                ) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.action_more_options))
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.friends_remove_friend)) },
                        onClick = {
                            showMenu = false
                            showRemoveDialog = true
                        },
                        leadingIcon = { Icon(Icons.Default.PersonRemove, contentDescription = null) }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.friends_report_user)) },
                        onClick = {
                            showMenu = false
                            showReportDialog = true
                        },
                        leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.friends_block_user)) },
                        onClick = {
                            showMenu = false
                            onBlock()
                        },
                        leadingIcon = { Icon(Icons.Default.Block, contentDescription = null) }
                    )
                }
            }
        }
    }

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveDialog = false },
            title = { Text(stringResource(R.string.friends_remove_confirm_title, friend.name)) },
            text = { Text(stringResource(R.string.friends_remove_confirm_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        showRemoveDialog = false
                        onRemove()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.action_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showReportDialog) {
        ReportDialog(
            onDismiss = { showReportDialog = false },
            onReport = { reasonRes ->
                onReport(reasonRes)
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

/** The "+" button that opens the Add a Friend dialog. */
const val FRIENDS_ADD_BUTTON_TAG = "friends_add_button"
