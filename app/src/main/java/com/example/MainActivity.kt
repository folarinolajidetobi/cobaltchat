package com.example

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.credentials.CredentialManager
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import com.example.auth.signOutUser
import com.example.crypto.E2eeCryptoManager
import com.example.data.BotsRepository
import com.example.data.CallRepository
import com.example.data.ChatRepository
import com.example.data.UserPreferencesStore
import com.example.media.VoiceRecorderPlayer
import com.example.media.WebRtcCallEngine
import com.example.model.UiState
import com.example.security.ChatNotificationManager
import com.example.ui.screens.ActiveCallScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BiometricLockOverlay
import com.example.ui.screens.BotsScreen
import com.example.ui.screens.CallsScreen
import com.example.ui.screens.ChatThreadScreen
import com.example.ui.screens.ChatsListScreen
import com.example.ui.screens.IncomingCallBanner
import com.example.ui.screens.ProfileScreen
import com.example.ui.theme.CobaltChatTheme
import com.example.viewmodel.BotsViewModel
import com.example.viewmodel.CallsViewModel
import com.example.viewmodel.ChatThreadViewModel
import com.example.viewmodel.MainViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.serialization.Serializable

@Serializable
data object ChatsRoute

@Serializable
data object CallsRoute

@Serializable
data object BotsRoute

@Serializable
data object ProfileRoute

@Serializable
data class ChatThreadRoute(val chatId: String)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ChatNotificationManager.ensureChannels(this)
        setContent {
            CobaltChatApp()
        }
    }
}

@Composable
fun CobaltChatApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        CobaltChatTheme {
            AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
        }
    } else {
        val uid = user.uid
        key(uid) {
            AuthenticatedCobaltRoot(currentUserId = uid)
        }
    }
}

@Composable
private fun AuthenticatedCobaltRoot(currentUserId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val mainViewModel: MainViewModel = viewModel(
        key = "main_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                val crypto = E2eeCryptoManager(app)
                MainViewModel(
                    appContext = app,
                    chatRepo = ChatRepository(db, crypto),
                    prefsStore = UserPreferencesStore(app),
                    crypto = crypto,
                    currentUserId = currentUserId
                )
            }
        }
    )

    val botsViewModel: BotsViewModel = viewModel(
        key = "bots_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                BotsViewModel(
                    botsRepo = BotsRepository(db, E2eeCryptoManager(app), UserPreferencesStore(app)),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val callsViewModel: CallsViewModel = viewModel(
        key = "calls_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                CallsViewModel(
                    appContext = app,
                    callRepo = CallRepository(db),
                    prefsStore = UserPreferencesStore(app),
                    crypto = E2eeCryptoManager(app),
                    rtcEngine = WebRtcCallEngine(app),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val prefs by mainViewModel.localPreferences.collectAsStateWithLifecycle()
    val isLocked by mainViewModel.isLocked.collectAsStateWithLifecycle()
    val myProfile by mainViewModel.myProfile.collectAsStateWithLifecycle()
    val privateAccount by mainViewModel.privateAccount.collectAsStateWithLifecycle()
    val discoverableUsers by mainViewModel.discoverableUsers.collectAsStateWithLifecycle()
    val chatsState by mainViewModel.chatsState.collectAsStateWithLifecycle()
    val statusMessage by mainViewModel.statusMessage.collectAsStateWithLifecycle()
    val botsState by botsViewModel.botsState.collectAsStateWithLifecycle()
    val callHistoryState by callsViewModel.callHistoryState.collectAsStateWithLifecycle()
    val activeCall by callsViewModel.activeCall.collectAsStateWithLifecycle()
    val incomingCall by callsViewModel.incomingRingingCall.collectAsStateWithLifecycle()
    val rtcConnectionState by callsViewModel.rtcConnectionState.collectAsStateWithLifecycle()
    val elapsedSec by callsViewModel.elapsedSec.collectAsStateWithLifecycle()
    val verificationEmojis by callsViewModel.verificationEmojis.collectAsStateWithLifecycle()
    val isMuted by callsViewModel.isMuted.collectAsStateWithLifecycle()
    val isSpeakerOn by callsViewModel.isSpeakerOn.collectAsStateWithLifecycle()

    var suppressNextAutoLock by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var stoppedInBackground = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!suppressNextAutoLock) {
                        stoppedInBackground = true
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (stoppedInBackground && !suppressNextAutoLock) {
                        mainViewModel.lockIfEnabled()
                    }
                    stoppedInBackground = false
                    suppressNextAutoLock = false
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val botsList = (botsState as? UiState.Success)?.data ?: emptyList()

    CobaltChatTheme(
        themeMode = prefs.themeMode,
        bubbleStyle = prefs.bubbleStyle
    ) {
        val navController = rememberNavController()
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        val showBottomBar = currentDestination?.hasRoute<ChatThreadRoute>() != true

        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                bottomBar = {
                    if (showBottomBar) {
                        NavigationBar {
                            val items = listOf(
                                Triple(ChatsRoute, "Chats", Icons.AutoMirrored.Filled.Chat to Icons.AutoMirrored.Outlined.Chat),
                                Triple(CallsRoute, "Calls", Icons.Filled.Call to Icons.Outlined.Call),
                                Triple(BotsRoute, "Bots", Icons.Filled.SmartToy to Icons.Outlined.SmartToy),
                                Triple(ProfileRoute, "Profile", Icons.Filled.Person to Icons.Outlined.Person)
                            )
                            items.forEach { (route, label, icons) ->
                                val selected = currentDestination?.hasRoute(route::class) == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        navController.navigate(route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) icons.first else icons.second,
                                            contentDescription = label
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("nav_${label.lowercase()}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = ChatsRoute,
                    modifier = if (showBottomBar) Modifier.padding(bottom = innerPadding.calculateBottomPadding()) else Modifier
                ) {
                    composable<ChatsRoute> {
                        ChatsListScreen(
                            chatsState = chatsState,
                            discoverableUsers = discoverableUsers,
                            bots = botsList,
                            currentUserId = currentUserId,
                            onOpenChat = { chatId ->
                                navController.navigate(ChatThreadRoute(chatId))
                            },
                            onStartDirectChat = { peer ->
                                mainViewModel.startDirectChat(peer) { chatId ->
                                    navController.navigate(ChatThreadRoute(chatId))
                                }
                            },
                            onCreateGroupChat = { title, members ->
                                mainViewModel.createGroupChat(title, members) { chatId ->
                                    navController.navigate(ChatThreadRoute(chatId))
                                }
                            },
                            onOpenBotChat = { bot ->
                                mainViewModel.openBotChat(bot.id, bot.name) { chatId ->
                                    navController.navigate(ChatThreadRoute(chatId))
                                }
                            }
                        )
                    }

                    composable<CallsRoute> {
                        CallsScreen(
                            callHistoryState = callHistoryState,
                            discoverableUsers = discoverableUsers,
                            currentUserId = currentUserId,
                            onStartAudioCall = { peer ->
                                callsViewModel.startOutgoingCall(
                                    callee = peer,
                                    callerName = myProfile?.displayName ?: "Cobalt User"
                                )
                            }
                        )
                    }

                    composable<BotsRoute> {
                        BotsScreen(
                            viewModel = botsViewModel,
                            onOpenBotChat = { bot ->
                                mainViewModel.openBotChat(bot.id, bot.name) { chatId ->
                                    navController.navigate(ChatThreadRoute(chatId))
                                }
                            }
                        )
                    }

                    composable<ProfileRoute> {
                        ProfileScreen(
                            profile = myProfile,
                            privateAccount = privateAccount,
                            preferences = prefs,
                            keyFingerprint = mainViewModel.getMyKeyFingerprint(),
                            statusMessage = statusMessage,
                            onClearStatusMessage = { mainViewModel.clearStatusMessage() },
                            onSaveProfile = { name, handle, bio, emoji, statusText, presence ->
                                mainViewModel.updateProfile(name, handle, bio, emoji, statusText, presence)
                            },
                            onUpdateTheme = { themeMode, bubbleStyle ->
                                mainViewModel.updateAppearanceAndSecurity(
                                    themeMode = themeMode,
                                    bubbleStyle = bubbleStyle
                                )
                            },
                            onToggleBiometric = { enabled ->
                                mainViewModel.updateAppearanceAndSecurity(biometricLockEnabled = enabled)
                            },
                            onToggleNotifications = { enabled ->
                                mainViewModel.updateAppearanceAndSecurity(notificationsEnabled = enabled)
                            },
                            onLockNow = {
                                mainViewModel.lockIfEnabled()
                            },
                            onSignOut = {
                                signOutUser(credentialManager, scope)
                            }
                        )
                    }

                    composable<ChatThreadRoute> { backStackEntry ->
                        val route = backStackEntry.toRoute<ChatThreadRoute>()
                        val threadViewModel: ChatThreadViewModel = viewModel(
                            key = "thread_${currentUserId}_${route.chatId}",
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY])
                                    val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                                    val crypto = E2eeCryptoManager(app)
                                    val prefsStore = UserPreferencesStore(app)
                                    ChatThreadViewModel(
                                        appContext = app,
                                        chatRepo = ChatRepository(db, crypto),
                                        botsRepo = BotsRepository(db, crypto, prefsStore),
                                        crypto = crypto,
                                        voiceEngine = VoiceRecorderPlayer(app),
                                        chatId = route.chatId,
                                        currentUserId = currentUserId
                                    )
                                }
                            }
                        )
                        ChatThreadScreen(
                            viewModel = threadViewModel,
                            myProfile = myProfile,
                            discoverableUsers = discoverableUsers,
                            onBack = { navController.popBackStack() },
                            onStartAudioCall = { peer ->
                                callsViewModel.startOutgoingCall(
                                    callee = peer,
                                    callerName = myProfile?.displayName ?: "Cobalt User"
                                )
                            },
                            onSuppressAutoLock = {
                                suppressNextAutoLock = true
                            }
                        )
                    }
                }
            }

            // Incoming Call Banner
            val ringing = incomingCall
            if (ringing != null && activeCall == null && !isLocked) {
                IncomingCallBanner(
                    call = ringing,
                    onAccept = { callsViewModel.acceptIncomingCall(ringing) },
                    onDecline = { callsViewModel.declineIncomingCall(ringing) }
                )
            }

            // Fullscreen E2EE Active Audio Call Overlay
            val currentCall = activeCall
            if (currentCall != null && !isLocked) {
                ActiveCallScreen(
                    call = currentCall,
                    currentUserId = currentUserId,
                    rtcConnectionState = rtcConnectionState,
                    elapsedSec = elapsedSec,
                    verificationEmojis = verificationEmojis,
                    isMuted = isMuted,
                    isSpeakerOn = isSpeakerOn,
                    onToggleMute = { callsViewModel.toggleMute() },
                    onToggleSpeaker = { callsViewModel.toggleSpeaker() },
                    onHangUp = { callsViewModel.hangUpActiveCall() }
                )
            }

            // Biometric Lock Overlay
            if (isLocked) {
                BiometricLockOverlay(
                    onUnlocked = {
                        suppressNextAutoLock = true
                        mainViewModel.unlock()
                    }
                )
            }
        }
    }
}
