package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.R
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.ElitesRepository
import com.example.data.PreferencesStore
import com.example.data.UiState
import com.example.security.BiometricAuthHelper
import com.example.security.CryptoEngine
import com.example.transport.TransportMeshEngine
import com.example.ui.components.BiometricLockOverlay
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChatsListScreen
import com.example.ui.screens.ConversationScreen
import com.example.ui.screens.LedgerScreen
import com.example.ui.screens.MeshTransportScreen
import com.example.ui.screens.OnboardingProfileScreen
import com.example.ui.screens.VaultSettingsScreen
import com.example.ui.theme.ElitesChatTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.serialization.Serializable

@Serializable
data object RouteChats

@Serializable
data object RouteMesh

@Serializable
data object RouteLedger

@Serializable
data object RouteVault

@Serializable
data class RouteConversation(val conversationId: String)

private data class TopTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val route: Any,
    val testTag: String
)

@Composable
fun ElitesChatRoot(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val context = LocalContext.current
    val prefsStore = remember(context) { PreferencesStore(context) }
    val prefs by prefsStore.preferences.collectAsStateWithLifecycle(initialValue = com.example.data.VaultPreferences())

    ElitesChatTheme(darkTheme = prefs.darkThemeEnabled) {
        val user = currentUser
        if (user == null) {
            AuthScreen(onAuthSuccess = {})
        } else {
            val uid = user.uid
            key(uid) {
                AuthenticatedElitesShell(
                    currentUserId = uid,
                    prefsStore = prefsStore
                )
            }
        }
    }
}

@Composable
private fun AuthenticatedElitesShell(
    currentUserId: String,
    prefsStore: PreferencesStore
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: ElitesViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val keys = CryptoEngine.getOrCreateIdentityKeys(app, currentUserId)
                ElitesViewModel(
                    repository = ElitesRepository(db),
                    preferencesStore = prefsStore,
                    transportEngine = TransportMeshEngine(app),
                    identityKeys = keys,
                    currentUserId = currentUserId
                )
            }
        }
    )

    val vaultState by viewModel.vaultState.collectAsStateWithLifecycle()
    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val contactsState by viewModel.contactsState.collectAsStateWithLifecycle()
    val ledgerState by viewModel.ledgerState.collectAsStateWithLifecycle()
    val webSessionsState by viewModel.webSessionsState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val transportState by viewModel.transportState.collectAsStateWithLifecycle()
    val chainVerification by viewModel.chainVerification.collectAsStateWithLifecycle()
    val activeMessagesState by viewModel.activeMessagesState.collectAsStateWithLifecycle()
    val pendingAttachment by viewModel.pendingAttachment.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val tamperSimulation by viewModel.tamperSimulationActive.collectAsStateWithLifecycle()

    var isUnlocked by rememberSaveable(currentUserId) { mutableStateOf(false) }
    var bioError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(preferences.biometricLockEnabled) {
        if (!preferences.biometricLockEnabled) {
            isUnlocked = true
        }
    }

    if (preferences.biometricLockEnabled && !isUnlocked) {
        val activity = context as? FragmentActivity
        LaunchedEffect(Unit) {
            if (activity != null && BiometricAuthHelper.canAuthenticate(context)) {
                BiometricAuthHelper.authenticate(
                    activity = activity,
                    onSuccess = {
                        bioError = null
                        isUnlocked = true
                    },
                    onError = { msg -> bioError = msg }
                )
            }
        }
        BiometricLockOverlay(
            errorText = bioError,
            onUnlockClick = {
                if (activity != null && BiometricAuthHelper.canAuthenticate(context)) {
                    BiometricAuthHelper.authenticate(
                        activity = activity,
                        onSuccess = {
                            bioError = null
                            isUnlocked = true
                        },
                        onError = { msg -> bioError = msg }
                    )
                } else {
                    isUnlocked = true
                }
            }
        )
        return
    }

    when (val vState = vaultState) {
        is UiState.Loading -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }

        is UiState.Error -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(vState.message, color = MaterialTheme.colorScheme.error)
            }
        }

        is UiState.Success -> {
            val vault = vState.data
            if (vault == null) {
                OnboardingProfileScreen(
                    identityKeys = viewModel.keys,
                    isBusy = isBusy,
                    statusBanner = statusBanner,
                    onCreateIdentity = { handle, name, bio, avatarIdx, ttl ->
                        viewModel.registerProfile(handle, name, bio, avatarIdx, ttl)
                    }
                )
            } else {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentDestination = backStackEntry?.destination
                val snackbarHostState = remember { SnackbarHostState() }

                LaunchedEffect(statusBanner) {
                    statusBanner?.let {
                        snackbarHostState.showSnackbar(it)
                        viewModel.clearStatusBanner()
                    }
                }

                val tabs = listOf(
                    TopTab(
                        label = stringResource(R.string.nav_chats),
                        selectedIcon = Icons.AutoMirrored.Filled.Chat,
                        unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
                        route = RouteChats,
                        testTag = "tab_chats"
                    ),
                    TopTab(
                        label = stringResource(R.string.nav_mesh),
                        selectedIcon = Icons.Filled.BluetoothConnected,
                        unselectedIcon = Icons.Outlined.BluetoothConnected,
                        route = RouteMesh,
                        testTag = "tab_mesh"
                    ),
                    TopTab(
                        label = stringResource(R.string.nav_ledger),
                        selectedIcon = Icons.Filled.Hub,
                        unselectedIcon = Icons.Outlined.Hub,
                        route = RouteLedger,
                        testTag = "tab_ledger"
                    ),
                    TopTab(
                        label = stringResource(R.string.nav_vault),
                        selectedIcon = Icons.Filled.Security,
                        unselectedIcon = Icons.Outlined.Security,
                        route = RouteVault,
                        testTag = "tab_vault"
                    )
                )

                val isTopLevel = currentDestination?.hasRoute(RouteChats::class) == true ||
                    currentDestination?.hasRoute(RouteMesh::class) == true ||
                    currentDestination?.hasRoute(RouteLedger::class) == true ||
                    currentDestination?.hasRoute(RouteVault::class) == true

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 600.dp
                    val useSplitPane = maxWidth >= 840.dp
                    val selectedConvId by viewModel.selectedConversationId.collectAsStateWithLifecycle()

                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
                            if (isTopLevel && !useRail) {
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                                ) {
                                    tabs.forEach { tab ->
                                        val selected = currentDestination.hasRoute(tab.route::class)
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = {
                                                navController.navigate(tab.route) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = tab.label
                                                )
                                            },
                                            label = { Text(tab.label) },
                                            modifier = Modifier.testTag(tab.testTag)
                                        )
                                    }
                                }
                            }
                        }
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            if (isTopLevel && useRail) {
                                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                    tabs.forEach { tab ->
                                        val selected = currentDestination.hasRoute(tab.route::class)
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = {
                                                navController.navigate(tab.route) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = tab.label
                                                )
                                            },
                                            label = { Text(tab.label) },
                                            modifier = Modifier.testTag(tab.testTag)
                                        )
                                    }
                                }
                            }

                            NavHost(
                                navController = navController,
                                startDestination = RouteChats,
                                modifier = Modifier.weight(1f)
                            ) {
                                composable<RouteChats> {
                                    if (useSplitPane) {
                                        Row(modifier = Modifier.fillMaxSize()) {
                                            Box(modifier = Modifier.width(360.dp).fillMaxHeight()) {
                                                ChatsListScreen(
                                                    vault = vault,
                                                    conversationsState = conversationsState,
                                                    contactsState = contactsState,
                                                    transportState = transportState,
                                                    isBusy = isBusy,
                                                    onOpenConversation = { convId ->
                                                        viewModel.selectConversation(convId)
                                                    },
                                                    onOpenSelfVault = {
                                                        viewModel.openSelfVault { convId ->
                                                            viewModel.selectConversation(convId)
                                                        }
                                                    },
                                                    onAddContactAndChat = { handle ->
                                                        viewModel.addContactAndOpenChat(handle) { convId ->
                                                            viewModel.selectConversation(convId)
                                                        }
                                                    },
                                                    onCreateGroup = { title, members, ttl ->
                                                        viewModel.createEphemeralGroup(title, members, ttl) { convId ->
                                                            viewModel.selectConversation(convId)
                                                        }
                                                    }
                                                )
                                            }
                                            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                                val convList = (conversationsState as? UiState.Success)?.data.orEmpty()
                                                val activeConv = convList.firstOrNull { it.id == selectedConvId }
                                                    ?: convList.firstOrNull()
                                                if (activeConv != null) {
                                                    LaunchedEffect(activeConv.id) {
                                                        if (selectedConvId != activeConv.id) {
                                                            viewModel.selectConversation(activeConv.id)
                                                        }
                                                    }
                                                    ConversationScreen(
                                                        conversation = activeConv,
                                                        messagesState = activeMessagesState,
                                                        pendingAttachment = pendingAttachment,
                                                        transportState = transportState,
                                                        isBusy = isBusy,
                                                        onBack = { viewModel.selectConversation(null) },
                                                        onSend = { text, allowSave ->
                                                            viewModel.sendMessage(activeConv, text, allowSave)
                                                        },
                                                        onAttachUri = { uri, type ->
                                                            viewModel.attachMediaUri(context, uri, type)
                                                        },
                                                        onClearAttachment = { viewModel.clearPendingAttachment() },
                                                        onToggleMediaPermission = { msgId, allow ->
                                                            viewModel.toggleMediaPermission(activeConv.id, msgId, allow)
                                                        },
                                                        onShredMessage = { msgId ->
                                                            viewModel.shredMessageNow(activeConv.id, msgId)
                                                        },
                                                        onUpdateAutoDelete = { sec ->
                                                            viewModel.updateConversationAutoDelete(activeConv.id, sec)
                                                        },
                                                        showBackButton = false
                                                    )
                                                } else {
                                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                        Text(
                                                            text = "Select an encrypted thread or open Self Vault",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        ChatsListScreen(
                                            vault = vault,
                                            conversationsState = conversationsState,
                                            contactsState = contactsState,
                                            transportState = transportState,
                                            isBusy = isBusy,
                                            onOpenConversation = { convId ->
                                                viewModel.selectConversation(convId)
                                                navController.navigate(RouteConversation(convId))
                                            },
                                            onOpenSelfVault = {
                                                viewModel.openSelfVault { convId ->
                                                    navController.navigate(RouteConversation(convId))
                                                }
                                            },
                                            onAddContactAndChat = { handle ->
                                                viewModel.addContactAndOpenChat(handle) { convId ->
                                                    navController.navigate(RouteConversation(convId))
                                                }
                                            },
                                            onCreateGroup = { title, members, ttl ->
                                                viewModel.createEphemeralGroup(title, members, ttl) { convId ->
                                                    navController.navigate(RouteConversation(convId))
                                                }
                                            }
                                        )
                                    }
                                }

                                composable<RouteConversation> { entry ->
                                    val args = entry.toRoute<RouteConversation>()
                                    DisposableEffect(args.conversationId) {
                                        viewModel.selectConversation(args.conversationId)
                                        onDispose {
                                            viewModel.selectConversation(null)
                                        }
                                    }
                                    val convList = (conversationsState as? UiState.Success)?.data.orEmpty()
                                    val conv = convList.firstOrNull { it.id == args.conversationId }
                                    if (conv != null) {
                                        ConversationScreen(
                                            conversation = conv,
                                            messagesState = activeMessagesState,
                                            pendingAttachment = pendingAttachment,
                                            transportState = transportState,
                                            isBusy = isBusy,
                                            onBack = { navController.popBackStack() },
                                            onSend = { text, allowSave ->
                                                viewModel.sendMessage(conv, text, allowSave)
                                            },
                                            onAttachUri = { uri, type ->
                                                viewModel.attachMediaUri(context, uri, type)
                                            },
                                            onClearAttachment = { viewModel.clearPendingAttachment() },
                                            onToggleMediaPermission = { msgId, allow ->
                                                viewModel.toggleMediaPermission(conv.id, msgId, allow)
                                            },
                                            onShredMessage = { msgId ->
                                                viewModel.shredMessageNow(conv.id, msgId)
                                            },
                                            onUpdateAutoDelete = { sec ->
                                                viewModel.updateConversationAutoDelete(conv.id, sec)
                                            }
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator()
                                        }
                                    }
                                }

                                composable<RouteMesh> {
                                    MeshTransportScreen(
                                        transportState = transportState,
                                        onRefreshHardware = { viewModel.refreshTransportHardware() },
                                        onSetFailoverOverride = { viewModel.setFailoverOverride(it) },
                                        onFlushSatelliteOutbox = { viewModel.flushSatelliteOutbox() }
                                    )
                                }

                                composable<RouteLedger> {
                                    LedgerScreen(
                                        ledgerState = ledgerState,
                                        chainVerification = chainVerification,
                                        tamperSimulationActive = tamperSimulation,
                                        onToggleTamperSimulation = { viewModel.toggleTamperSimulation() }
                                    )
                                }

                                composable<RouteVault> {
                                    VaultSettingsScreen(
                                        vault = vault,
                                        preferences = preferences,
                                        webSessionsState = webSessionsState,
                                        isBusy = isBusy,
                                        onSaveProfile = { handle, name, bio, avatarIdx, ttl ->
                                            viewModel.registerProfile(handle, name, bio, avatarIdx, ttl)
                                        },
                                        onSetDefaultAutoDelete = { sec ->
                                            viewModel.setDefaultAutoDeleteSeconds(sec)
                                        },
                                        onToggleBiometricLock = { enabled ->
                                            viewModel.setBiometricLockEnabled(enabled)
                                        },
                                        onToggleDarkTheme = { enabled ->
                                            viewModel.setDarkThemeEnabled(enabled)
                                        },
                                        onUpdateNotifications = { stealth, sound, vib, destruct, mesh ->
                                            viewModel.updateNotificationPrefs(stealth, sound, vib, destruct, mesh)
                                        },
                                        onCreateWebSession = { label ->
                                            viewModel.createWebSession(label)
                                        },
                                        onRevokeWebSession = { sessionId ->
                                            viewModel.revokeWebSession(sessionId)
                                        },
                                        onSignOut = {
                                            signOut(credentialManager, scope)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
