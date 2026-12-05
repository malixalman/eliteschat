package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Conversation
import com.example.data.SavedContact
import com.example.data.UiState
import com.example.data.UserVault
import com.example.transport.FailoverTestOverride
import com.example.transport.TransportUiState
import com.example.ui.components.AvatarBadge
import com.example.ui.components.SecurityShieldBanner
import com.example.ui.components.TransportStatusPill
import com.example.ui.formatTtlLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsListScreen(
    vault: UserVault,
    conversationsState: UiState<List<Conversation>>,
    contactsState: UiState<List<SavedContact>>,
    transportState: TransportUiState,
    isBusy: Boolean,
    onOpenConversation: (String) -> Unit,
    onOpenSelfVault: () -> Unit,
    onAddContactAndChat: (String) -> Unit,
    onCreateGroup: (title: String, members: List<SavedContact>, ttlSec: Long) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var showAddHandleDialog by remember { mutableStateOf(false) }
    var showCreateGroupDialog by remember { mutableStateOf(false) }

    val contacts = (contactsState as? UiState.Success)?.data.orEmpty()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text(
                            text = "ElitesChat",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "@${vault.handle} · Default TTL ${formatTtlLabel(vault.defaultAutoDeleteSeconds)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showCreateGroupDialog = true },
                        modifier = Modifier.testTag("new_group_button")
                    ) {
                        Icon(Icons.Default.GroupAdd, contentDescription = "Create Ephemeral Group")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddHandleDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("new_chat_fab")
            ) {
                Icon(Icons.Default.AddComment, contentDescription = "New Encrypted Chat")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TransportStatusPill(
                    transport = transportState.activeTransport,
                    isTestOverride = transportState.failoverOverride != FailoverTestOverride.AUTO_REAL
                )
                Text(
                    text = "${transportState.discoveredPeers.size} BLE peer(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            SecurityShieldBanner()
            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Filter encrypted threads or @handles...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chats_search_input")
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (contacts.isNotEmpty()) {
                Text(
                    text = "Verified Key Contacts",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(contacts, key = { it.contactUid }) { contact ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable { onAddContactAndChat(contact.handle) }
                                .padding(4.dp)
                        ) {
                            AvatarBadge(
                                avatarIndex = contact.avatarIndex,
                                label = contact.handle,
                                size = 48.dp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "@${contact.handle}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            when (conversationsState) {
                is UiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is UiState.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = conversationsState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                is UiState.Success -> {
                    val filtered = conversationsState.data.filter { conv ->
                        searchQuery.isBlank() ||
                            conv.title.contains(searchQuery, ignoreCase = true) ||
                            conv.memberHandles.any { it.contains(searchQuery, ignoreCase = true) }
                    }

                    if (filtered.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.empty_chats_title),
                                style = MaterialTheme.typography.titleLarge
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.empty_chats_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onOpenSelfVault,
                                    enabled = !isBusy,
                                    modifier = Modifier.testTag("open_self_vault_button")
                                ) {
                                    Text("Open Self Vault")
                                }
                                TextButton(onClick = { showAddHandleDialog = true }) {
                                    Text("Add @handle")
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 88.dp)
                        ) {
                            items(filtered, key = { it.id }) { conv ->
                                ConversationRowCard(
                                    conversation = conv,
                                    onClick = { onOpenConversation(conv.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddHandleDialog) {
        AddByHandleDialog(
            isBusy = isBusy,
            onDismiss = { showAddHandleDialog = false },
            onConnect = { handle ->
                showAddHandleDialog = false
                onAddContactAndChat(handle)
            }
        )
    }

    if (showCreateGroupDialog) {
        CreateEphemeralGroupDialog(
            contacts = contacts,
            defaultTtl = vault.defaultAutoDeleteSeconds,
            onDismiss = { showCreateGroupDialog = false },
            onCreate = { title, selected, ttl ->
                showCreateGroupDialog = false
                onCreateGroup(title, selected, ttl)
            }
        )
    }
}

@Composable
private fun ConversationRowCard(
    conversation: Conversation,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("conversation_card_${conversation.id}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarBadge(
                avatarIndex = if (conversation.groupChat) 4L else 1L,
                label = conversation.title,
                size = 48.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "E2EE",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = conversation.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = conversation.lastMessagePreview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(50)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoDelete,
                            contentDescription = "Auto-delete timer",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = formatTtlLabel(conversation.autoDeleteSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = conversation.lastTransportChannel.replace("_", " "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

@Composable
private fun AddByHandleDialog(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConnect: (String) -> Unit
) {
    var handle by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PersonSearch, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Start Encrypted Chat")
            }
        },
        text = {
            Column {
                Text(
                    text = "Enter a peer's unique ElitesChat @handle. Zero phone numbers or emails are used.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = handle,
                    onValueChange = { handle = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) },
                    label = { Text("Peer @handle") },
                    prefix = { Text("@") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_handle_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConnect(handle) },
                enabled = !isBusy && handle.length >= 3,
                modifier = Modifier.testTag("confirm_add_handle_button")
            ) {
                Text("Connect E2EE")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun CreateEphemeralGroupDialog(
    contacts: List<SavedContact>,
    defaultTtl: Long,
    onDismiss: () -> Unit,
    onCreate: (title: String, selected: List<SavedContact>, ttl: Long) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var ttl by remember { mutableLongStateOf(defaultTtl) }
    val selectedIds = remember { mutableStateListOf<String>() }
    val ttlOptions = listOf(10L, 30L, 60L, 300L, 3600L)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Ephemeral Group") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(80) },
                    label = { Text("Confidential Group Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("group_title_input")
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text("Auto-Delete Timer", style = MaterialTheme.typography.labelLarge)
                Spacer(modifier = Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ttlOptions) { sec ->
                        FilterChip(
                            selected = ttl == sec,
                            onClick = { ttl = sec },
                            label = { Text(formatTtlLabel(sec)) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (contacts.isEmpty()) "Add @handle contacts to invite peers (or create an encrypted solo room now)." else "Select Contacts",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                contacts.forEach { contact ->
                    val checked = selectedIds.contains(contact.contactUid)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (checked) selectedIds.remove(contact.contactUid)
                                else selectedIds.add(contact.contactUid)
                            }
                            .padding(vertical = 4.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                if (isChecked) selectedIds.add(contact.contactUid)
                                else selectedIds.remove(contact.contactUid)
                            }
                        )
                        Text("@${contact.handle} (${contact.displayName})", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chosen = contacts.filter { selectedIds.contains(it.contactUid) }
                    onCreate(title.ifBlank { "Ephemeral Group" }, chosen, ttl)
                },
                modifier = Modifier.testTag("confirm_create_group_button")
            ) {
                Text("Create Group")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
