package com.sharyar.pulseshare

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Bundle
import android.view.WindowManager
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.sharyar.pulseshare.domain.model.CallState
import com.sharyar.pulseshare.domain.model.CallType
import com.sharyar.pulseshare.ui.PulseViewModel
import com.sharyar.pulseshare.ui.screens.*
import com.sharyar.pulseshare.ui.theme.PulseShareTheme

class MainActivity : ComponentActivity() {

    private var pendingNfcPayloadToWrite: String? = null
    private var nfcAdapter: NfcAdapter? = null
    private var deepLinkQueue = mutableStateOf<String?>(null)
    private var navigateRouteQueue = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager)?.cancel(1001)
        }
        wakeWindow()
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        handleIncomingIntent(intent)

        val app = application as PulseShareApp

        setContent {
            val vm: PulseViewModel = viewModel(factory = PulseViewModel.Factory(app.container))
            val settings by vm.settings.collectAsState()
            val callSession by vm.callSession.collectAsState()
            val banner by vm.statusBanner.collectAsState()
            val pendingDeepLink by deepLinkQueue

            LaunchedEffect(Unit) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }

            LaunchedEffect(pendingDeepLink) {
                val link = pendingDeepLink
                if (!link.isNullOrBlank()) {
                    vm.pairWithInput(link)
                    deepLinkQueue.value = null
                }
            }

            PulseShareTheme(themePreference = settings.themePreference) {
                PulseMainNavHost(
                    vm = vm,
                    banner = banner,
                    callState = callSession.state,
                    pendingRoute = navigateRouteQueue.value,
                    onConsumedPendingRoute = { navigateRouteQueue.value = null },
                    onWriteNfc = { payload ->
                        pendingNfcPayloadToWrite = payload
                        vm.postBanner("Hold another NFC-enabled Android device near yours to write pairing tag.")
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        wakeWindow()
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager)?.cancel(1001)
        }
        com.sharyar.pulseshare.service.ChatHeadOverlayService.dismiss(this)
        val adapter = nfcAdapter ?: return
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_MUTABLE
        )
        runCatching { adapter.enableForegroundDispatch(this, pi, null, null) }
    }

    override fun onPause() {
        super.onPause()
        runCatching { nfcAdapter?.disableForegroundDispatch(this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        wakeWindow()
        handleIncomingIntent(intent)
    }

    private fun wakeWindow() {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
                val km = getSystemService(android.app.KeyguardManager::class.java)
                km?.requestDismissKeyguard(this, null)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                )
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        intent.getStringExtra("navigate_to")?.takeIf { it.isNotBlank() }?.let { dest ->
            navigateRouteQueue.value = dest
        }
        if (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "pulseshare") {
            deepLinkQueue.value = intent.data.toString()
            return
        }
        val tag: Tag? = @Suppress("DEPRECATION") intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        val payloadToWrite = pendingNfcPayloadToWrite
        if (tag != null && payloadToWrite != null) {
            runCatching {
                val record = NdefRecord.createMime(
                    "application/vnd.com.sharyar.pulseshare.pair",
                    payloadToWrite.toByteArray(Charsets.UTF_8)
                )
                val msg = NdefMessage(arrayOf(record))
                val ndef = Ndef.get(tag)
                ndef?.connect()
                ndef?.writeNdefMessage(msg)
                ndef?.close()
                pendingNfcPayloadToWrite = null
            }
            return
        }

        if (intent.action == NfcAdapter.ACTION_NDEF_DISCOVERED) {
            @Suppress("DEPRECATION")
            val rawMsgs = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
            val msg = rawMsgs?.firstOrNull() as? NdefMessage
            val rec = msg?.records?.firstOrNull()
            if (rec != null) {
                deepLinkQueue.value = String(rec.payload, Charsets.UTF_8)
            }
        }
    }
}

@Composable
private fun PulseMainNavHost(
    vm: PulseViewModel,
    banner: String?,
    callState: CallState,
    pendingRoute: String?,
    onConsumedPendingRoute: () -> Unit,
    onWriteNfc: (String) -> Unit
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val appLockBypass by vm.appLockBypassForSession.collectAsState()
    var isAppUnlocked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    if (settings.appLockEnabled && settings.appLockPin.isNotBlank() && !isAppUnlocked && !appLockBypass && callState == CallState.IDLE) {
        AppLockScreen(
            expectedPin = settings.appLockPin,
            allowBiometric = settings.appLockBiometricEnabled,
            onUnlocked = { isAppUnlocked = true }
        )
        return
    }

    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: "splash"

    LaunchedEffect(pendingRoute) {
        if (!pendingRoute.isNullOrBlank()) {
            navController.navigate(pendingRoute) { launchSingleTop = true }
            onConsumedPendingRoute()
        }
    }

    val mediaProjectionMgr = remember {
        context.getSystemService(MediaProjectionManager::class.java)
    }
    val screenSharePeer by vm.pendingScreenSharePeer.collectAsState()
    val incomingScreenReq by vm.incomingScreenShare.collectAsState()

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val peer = screenSharePeer
        if (result.resultCode == Activity.RESULT_OK && result.data != null && peer != null) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, com.sharyar.pulseshare.service.CallForegroundService::class.java)
                        .putExtra("title", "Screen Share with ${peer.second}")
                        .putExtra("screenShare", true)
                )
            }
            vm.startCall(peer.first, peer.second, CallType.SCREEN_SHARE, result.data)
            navController.navigate("calls")
        } else {
            vm.postBanner("Screen capture permission denied.")
        }
        vm.clearPendingScreenSharePeer()
    }

    LaunchedEffect(callState) {
        if (callState == CallState.OUTGOING_RINGING || callState == CallState.OUTGOING_CALLING || callState == CallState.CONNECTED) {
            if (currentRoute != "calls") navController.navigate("calls")
        }
    }

    incomingScreenReq?.let { req ->
        AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.AutoMirrored.Filled.ScreenShare, null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Screen Share Request") },
            text = {
                Text("${req.fromName} wants to share their phone screen with you. Approve to open the live viewer.")
            },
            confirmButton = {
                Button(onClick = {
                    vm.approveIncomingScreenShare()
                    navController.navigate("calls")
                }) {
                    Text("Approve & View")
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.declineIncomingScreenShare() }) {
                    Text("Decline")
                }
            }
        )
    }

    val incomingPairing by vm.incomingPairingRequest.collectAsState()
    incomingPairing?.let { peer ->
        AlertDialog(
            onDismissRequest = { vm.dismissIncomingPairingRequest() },
            icon = { Icon(Icons.Default.PersonAdd, null, tint = com.sharyar.pulseshare.ui.theme.NeonCyan) },
            title = { Text("Connection Request", fontWeight = FontWeight.Bold) },
            text = {
                Text("${peer.displayName} wants to connect with your phone. Accept to enable live messaging and direct file sharing.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.approvePeer(peer.peerId)
                        vm.dismissIncomingPairingRequest()
                        vm.postBanner("Connected with ${peer.displayName}!")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = com.sharyar.pulseshare.ui.theme.NeonCyan)
                ) {
                    Text("Accept Request", color = androidx.compose.ui.graphics.Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    vm.rejectPeer(peer.peerId)
                    vm.dismissIncomingPairingRequest()
                }) {
                    Text("Decline")
                }
            }
        )
    }

    val liveCallSession by vm.callSession.collectAsState()
    val isFullScreenCallActive = (currentRoute == "calls" && liveCallSession.state != CallState.IDLE)
    val topLevelRoutes = setOf("home", "contacts", "calls", "received_files", "settings")
    val showBottomBar = currentRoute in topLevelRoutes && !isFullScreenCallActive

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(banner) {
        if (!banner.isNullOrBlank()) {
            snackbarHostState.showSnackbar(banner)
            vm.clearBanner()
        }
    }

    var pendingCallAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val callPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            pendingCallAction?.invoke()
        } else {
            vm.postBanner("Microphone permission is required for calls.")
        }
        pendingCallAction = null
    }

    var activeMsgPopup by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var popupReplyText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        vm.incomingMessagePopup.collect { msg ->
            val activePeer = backStack?.arguments?.getString("peerId")
            if (currentRoute?.startsWith("chat/") != true || activePeer != msg.first) {
                activeMsgPopup = msg
                popupReplyText = ""
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.statusBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                val tokens = com.sharyar.pulseshare.ui.theme.PulseTheme.tokens
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
                        color = tokens.dockBackground,
                        border = androidx.compose.foundation.BorderStroke(
                            1.2.dp,
                            if (tokens.isDark) com.sharyar.pulseshare.ui.theme.NeonCyan.copy(alpha = 0.45f)
                            else androidx.compose.ui.graphics.Color(0x330284C7)
                        ),
                        shadowElevation = 0.dp
                    ) {
                        val activeAccent = if (tokens.isDark) com.sharyar.pulseshare.ui.theme.NeonCyan else androidx.compose.ui.graphics.Color(0xFF0284C7)
                        val unreadChatCount by vm.unreadIncomingCount.collectAsState()
                        data class DockTab(
                            val route: String,
                            val label: String,
                            val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector,
                            val unselectedIcon: androidx.compose.ui.graphics.vector.ImageVector
                        )
                        val navItems = listOf(
                            DockTab("home", "Chats", Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline),
                            DockTab("contacts", "Contacts", Icons.Rounded.Group, Icons.Outlined.Group),
                            DockTab("calls", "Calls", Icons.Rounded.Call, Icons.Outlined.Call),
                            DockTab("received_files", "Files", Icons.Rounded.Folder, Icons.Outlined.Folder),
                            DockTab("settings", "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(62.dp)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            navItems.forEach { tab ->
                                val route = tab.route
                                val label = tab.label
                                val isSelected = currentRoute == route
                                val itemColor by androidx.compose.animation.animateColorAsState(
                                    targetValue = if (isSelected) activeAccent else tokens.textMuted,
                                    label = "tabColor"
                                )
                                val pillBgColor by androidx.compose.animation.animateColorAsState(
                                    targetValue = if (isSelected) activeAccent.copy(alpha = if (tokens.isDark) 0.18f else 0.12f) else androidx.compose.ui.graphics.Color.Transparent,
                                    label = "tabBg"
                                )
                                val iconScale by androidx.compose.animation.core.animateFloatAsState(
                                    targetValue = if (isSelected) 1.08f else 1.0f,
                                    animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.65f),
                                    label = "tabScale"
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                                        .clickable {
                                            if (currentRoute != route) {
                                                navController.navigate(route) {
                                                    popUpTo("home") {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Box(
                                                modifier = Modifier
                                                    .width(48.dp)
                                                    .height(28.dp)
                                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                                                    .background(pillBgColor),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = label,
                                                    tint = itemColor,
                                                    modifier = Modifier.size((20.dp * iconScale))
                                                )
                                            }
                                            if (route == "home" && unreadChatCount > 0) {
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .offset(x = 2.dp, y = (-3).dp)
                                                        .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                                        .background(tokens.dockBackground)
                                                        .padding(1.5.dp)
                                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                                        .background(if (tokens.isDark) com.sharyar.pulseshare.ui.theme.NeonGreen else androidx.compose.ui.graphics.Color(0xFF059669))
                                                        .padding(horizontal = 3.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = if (unreadChatCount > 9) "9+" else "$unreadChatCount",
                                                        color = androidx.compose.ui.graphics.Color.White,
                                                        fontSize = 8.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 10.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                            ),
                                            color = itemColor,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            NavHost(navController = navController, startDestination = "splash") {
                composable("splash") {
                    val context = LocalContext.current
                    SplashScreen(
                        vm = vm,
                        onReady = { done ->
                            val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            val dest = when {
                                !done -> "onboarding"
                                !(micOk && camOk) -> "permissions_setup"
                                else -> "home"
                            }
                            navController.navigate(dest) {
                                popUpTo("splash") { inclusive = true }
                            }
                        }
                    )
                }
                composable("onboarding") {
                    OnboardingScreen(
                        vm = vm,
                        onContinue = {
                            navController.navigate("permissions_setup") {
                                popUpTo("onboarding") { inclusive = true }
                            }
                        }
                    )
                }
                composable("permissions_setup") {
                    PermissionsSetupScreen(
                        vm = vm,
                        onDone = {
                            navController.navigate("identity_setup") {
                                popUpTo("permissions_setup") { inclusive = true }
                            }
                        }
                    )
                }
                composable("identity_setup") {
                    IdentitySetupScreen(
                        vm = vm,
                        onComplete = {
                            navController.navigate("home") {
                                popUpTo("identity_setup") { inclusive = true }
                            }
                        }
                    )
                }
                composable("home") {
                    HomeDashboardScreen(
                        vm = vm,
                        onNavigate = { navController.navigate(it) },
                        onOpenChat = { peerId -> navController.navigate("chat/$peerId") }
                    )
                }
                composable("contacts") {
                    ContactsScreen(
                        vm = vm,
                        onOpenChat = { peerId -> navController.navigate("chat/$peerId") },
                        onOpenPairing = { navController.navigate("pairing") }
                    )
                }
                composable("pairing") {
                    PairingScreen(
                        vm = vm,
                        onWriteNfcTag = onWriteNfc,
                        onPairingComplete = {
                            navController.navigate("home") {
                                popUpTo("home") { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    )
                }
                composable(
                    route = "chat/{peerId}",
                    arguments = listOf(navArgument("peerId") { type = NavType.StringType })
                ) { entry ->
                    val peerId = entry.arguments?.getString("peerId") ?: ""
                    ChatScreen(
                        vm = vm,
                        targetId = peerId,
                        isGroup = false,
                        onBack = { navController.popBackStack() },
                        onStartAudioCall = { id, name ->
                            val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (micOk) {
                                vm.startCall(id, name, CallType.AUDIO)
                                navController.navigate("calls")
                            } else {
                                pendingCallAction = {
                                    vm.startCall(id, name, CallType.AUDIO)
                                    navController.navigate("calls")
                                }
                                callPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            }
                        },
                        onStartVideoCall = { id, name ->
                            val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            if (micOk && camOk) {
                                vm.startCall(id, name, CallType.VIDEO)
                                navController.navigate("calls")
                            } else {
                                pendingCallAction = {
                                    vm.startCall(id, name, CallType.VIDEO)
                                    navController.navigate("calls")
                                }
                                callPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
                            }
                        },
                        onStartScreenShare = { id, name ->
                            val mgr = mediaProjectionMgr
                            if (mgr == null) {
                                vm.postBanner("Screen sharing is unavailable on this device.")
                            } else {
                                vm.setPendingScreenSharePeer(id, name)
                                runCatching { screenCaptureLauncher.launch(mgr.createScreenCaptureIntent()) }
                                    .onFailure { vm.postBanner("Unable to start screen capture: ${it.message}") }
                            }
                        },
                        onOpenLocation = { pId -> navController.navigate("live_location/$pId") },
                        onOpenTempVideo = { pId -> navController.navigate("temp_video/$pId") }
                    )
                }
                composable("groups") {
                    GroupsScreen(vm = vm, onOpenGroupChat = { gid -> navController.navigate("group_chat/$gid") })
                }
                composable(
                    route = "group_chat/{groupId}",
                    arguments = listOf(navArgument("groupId") { type = NavType.StringType })
                ) { entry ->
                    val gid = entry.arguments?.getString("groupId") ?: ""
                    ChatScreen(
                        vm = vm,
                        targetId = gid,
                        isGroup = true,
                        onBack = { navController.popBackStack() },
                        onStartAudioCall = { _, _ -> },
                        onStartVideoCall = { _, _ -> },
                        onStartScreenShare = { _, _ -> },
                        onOpenLocation = {},
                        onOpenTempVideo = {}
                    )
                }
                composable("file_transfers") { FileTransfersScreen(vm) }
                composable("received_files") { ReceivedFilesScreen(vm) }
                composable("calls") { CallsScreen(vm, onMinimize = { navController.navigate("home") { launchSingleTop = true } }) }
                composable("live_location") { LiveLocationScreen(vm) }
                composable(
                    route = "live_location/{peerId}?lat={lat}&lon={lon}",
                    arguments = listOf(
                        navArgument("peerId") { type = NavType.StringType },
                        navArgument("lat") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("lon") { type = NavType.StringType; nullable = true; defaultValue = null }
                    )
                ) { entry ->
                    val rawPId = entry.arguments?.getString("peerId").orEmpty()
                    val pId = if (rawPId.contains("?")) rawPId.substringBefore("?") else rawPId
                    val lat = entry.arguments?.getString("lat")?.toDoubleOrNull()
                        ?: if (rawPId.contains("lat=")) rawPId.substringAfter("lat=").substringBefore("&").toDoubleOrNull() else null
                    val lon = entry.arguments?.getString("lon")?.toDoubleOrNull()
                        ?: if (rawPId.contains("lon=")) rawPId.substringAfter("lon=").substringBefore("&").toDoubleOrNull() else null
                    LiveLocationScreen(vm, initialPeerId = pId.ifBlank { null }, initialLat = lat, initialLon = lon)
                }
                composable("screen_share") {
                    ScreenShareScreen(vm) { peerId, peerName ->
                        val mgr = mediaProjectionMgr
                        if (mgr == null) {
                            vm.postBanner("Screen sharing is unavailable on this device.")
                        } else {
                            vm.setPendingScreenSharePeer(peerId, peerName)
                            runCatching { screenCaptureLauncher.launch(mgr.createScreenCaptureIntent()) }
                                .onFailure { vm.postBanner("Unable to start screen capture: ${it.message}") }
                        }
                    }
                }
                composable("temp_video") { TempVideoScreen(vm) }
                composable(
                    route = "temp_video/{peerId}",
                    arguments = listOf(navArgument("peerId") { type = NavType.StringType })
                ) { entry ->
                    TempVideoScreen(vm, initialPeerId = entry.arguments?.getString("peerId"))
                }
                composable("hotspot_share") { HotspotShareScreen(vm) }
                composable("pc_web") { PcWebPortalScreen(vm) }
                composable("radar") {
                    NearbyRadarScreen(
                        vm = vm,
                        onOpenChat = { peerId -> navController.navigate("chat/$peerId") },
                        onNavigate = { route -> navController.navigate(route) }
                    )
                }
                composable("connection_manager") { ConnectionManagerScreen(vm) }
                composable("google_backup") { GoogleBackupScreen(vm) }
                composable("privacy_security") { PrivacySecurityScreen(vm) }
                composable("settings") { SettingsScreen(vm) { navController.navigate(it) } }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = liveCallSession.state != CallState.IDLE &&
                    liveCallSession.state != CallState.INCOMING_RINGING &&
                    currentRoute != "calls",
                enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut(),
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 92.dp)
            ) {
                val mins = liveCallSession.durationSec / 60
                val secs = liveCallSession.durationSec % 60
                val timeText = String.format("%02d:%02d", mins, secs)
                Surface(
                    onClick = { navController.navigate("calls") { launchSingleTop = true } },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                    color = androidx.compose.ui.graphics.Color(0xEE0B1324),
                    border = androidx.compose.foundation.BorderStroke(
                        1.4.dp,
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            listOf(com.sharyar.pulseshare.ui.theme.NeonGreen, com.sharyar.pulseshare.ui.theme.NeonCyan)
                        )
                    ),
                    shadowElevation = 12.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(com.sharyar.pulseshare.ui.theme.NeonGreen)
                        )
                        Icon(
                            if (liveCallSession.callType == com.sharyar.pulseshare.domain.model.CallType.VIDEO) Icons.Default.Videocam else Icons.Default.Call,
                            contentDescription = "Return to Call",
                            tint = com.sharyar.pulseshare.ui.theme.NeonCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (liveCallSession.state == CallState.CONNECTED) "On Call • $timeText" else "Return to Call",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = androidx.compose.ui.graphics.Color.White
                        )
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = liveCallSession.state == CallState.INCOMING_RINGING && currentRoute != "calls",
                enter = androidx.compose.animation.slideInVertically { -it } + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.slideOutVertically { -it } + androidx.compose.animation.fadeOut(),
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.TopCenter)
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                val callPulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "incomingCallPulse")
                val acceptScale by callPulse.animateFloat(
                    initialValue = 0.94f,
                    targetValue = 1.08f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = androidx.compose.animation.core.tween(700),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                    ),
                    label = "acceptScale"
                )
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                    color = androidx.compose.ui.graphics.Color(0xF50B1221),
                    border = androidx.compose.foundation.BorderStroke(
                        1.2.dp,
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            listOf(com.sharyar.pulseshare.ui.theme.NeonCyan, com.sharyar.pulseshare.ui.theme.CyberViolet)
                        )
                    ),
                    shadowElevation = 14.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(
                                    androidx.compose.ui.graphics.Brush.linearGradient(
                                        listOf(com.sharyar.pulseshare.ui.theme.NeonCyan, com.sharyar.pulseshare.ui.theme.CyberViolet)
                                    )
                                ),
                            contentAlignment = androidx.compose.ui.Alignment.Center
                        ) {
                            Icon(
                                if (liveCallSession.callType == com.sharyar.pulseshare.domain.model.CallType.VIDEO) Icons.Default.Videocam else Icons.Default.Call,
                                contentDescription = null,
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                liveCallSession.peerName.ifBlank { "Incoming Call" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = androidx.compose.ui.graphics.Color.White,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                            Text(
                                if (liveCallSession.callType == com.sharyar.pulseshare.domain.model.CallType.VIDEO) "Incoming Video Call..." else "Incoming Audio Call...",
                                style = MaterialTheme.typography.bodySmall,
                                color = com.sharyar.pulseshare.ui.theme.NeonCyan
                            )
                        }
                        IconButton(
                            onClick = { vm.rejectCall() },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(com.sharyar.pulseshare.ui.theme.NeonRose)
                        ) {
                            Icon(Icons.Default.CallEnd, "Decline", tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = {
                                val isVideo = liveCallSession.callType == com.sharyar.pulseshare.domain.model.CallType.VIDEO
                                val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                val camOk = !isVideo || ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                val acceptAndNav = {
                                    vm.acceptCall()
                                    if (currentRoute != "calls") navController.navigate("calls")
                                }
                                if (micOk && camOk) {
                                    acceptAndNav()
                                } else {
                                    pendingCallAction = acceptAndNav
                                    val perms = if (isVideo) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                                    else arrayOf(Manifest.permission.RECORD_AUDIO)
                                    callPermissionsLauncher.launch(perms)
                                }
                            },
                            modifier = Modifier
                                .size((44.dp * acceptScale))
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(com.sharyar.pulseshare.ui.theme.NeonGreen)
                        ) {
                            Icon(Icons.Default.Call, "Accept", tint = androidx.compose.ui.graphics.Color(0xFF041627), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = activeMsgPopup != null &&
                    liveCallSession.state != CallState.INCOMING_RINGING &&
                    currentRoute != "chat/${activeMsgPopup?.first}",
                enter = androidx.compose.animation.slideInVertically { -it } + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.slideOutVertically { -it } + androidx.compose.animation.fadeOut(),
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.TopEnd)
                    .padding(top = 14.dp, end = 10.dp, start = 10.dp)
            ) {
            activeMsgPopup?.let { (pId, sName, preview) ->
                var expandedReply by remember(pId, preview) { mutableStateOf(false) }
                LaunchedEffect(pId, preview, expandedReply) {
                    if (!expandedReply) {
                        kotlinx.coroutines.delay(5500)
                        if (activeMsgPopup?.first == pId && activeMsgPopup?.third == preview) {
                            activeMsgPopup = null
                        }
                    }
                }
                Column(
                    horizontalAlignment = androidx.compose.ui.Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                            color = androidx.compose.ui.graphics.Color(0xF20F172A),
                            border = androidx.compose.foundation.BorderStroke(1.dp, com.sharyar.pulseshare.ui.theme.NeonCyan.copy(alpha = 0.45f)),
                            shadowElevation = 6.dp,
                            onClick = {
                                activeMsgPopup = null
                                navController.navigate("chat/$pId")
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(modifier = Modifier.widthIn(max = 180.dp)) {
                                    Text(
                                        sName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = androidx.compose.ui.graphics.Color.White,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                    Text(
                                        preview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = androidx.compose.ui.graphics.Color(0xFF94A3B8),
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = { expandedReply = !expandedReply },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) { Text("Reply", color = com.sharyar.pulseshare.ui.theme.NeonCyan, maxLines = 1, softWrap = false) }
                                IconButton(
                                    onClick = { activeMsgPopup = null },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(Icons.Default.Close, "Dismiss", tint = androidx.compose.ui.graphics.Color(0xFF94A3B8), modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        // Floating circular Chat Head button
                        Box {
                            Surface(
                                modifier = Modifier.size(52.dp),
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = androidx.compose.ui.graphics.Color.Transparent,
                                border = androidx.compose.foundation.BorderStroke(1.5.dp, com.sharyar.pulseshare.ui.theme.NeonCyan),
                                onClick = {
                                    activeMsgPopup = null
                                    navController.navigate("chat/$pId")
                                }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            androidx.compose.ui.graphics.Brush.linearGradient(
                                                listOf(com.sharyar.pulseshare.ui.theme.NeonCyan, com.sharyar.pulseshare.ui.theme.CyberViolet)
                                            )
                                        ),
                                    contentAlignment = androidx.compose.ui.Alignment.Center
                                ) {
                                    com.sharyar.pulseshare.ui.components.PeerAvatar(
                                        name = sName,
                                        isOnline = true,
                                        sizeDp = 50,
                                        peerId = pId
                                    )
                                }
                            }
                        }
                    }

                    if (expandedReply) {
                        Surface(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                            color = androidx.compose.ui.graphics.Color(0xF50F172A),
                            border = androidx.compose.foundation.BorderStroke(1.dp, com.sharyar.pulseshare.ui.theme.NeonCyan.copy(alpha = 0.35f)),
                            modifier = Modifier.widthIn(max = 310.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = popupReplyText,
                                    onValueChange = { popupReplyText = it },
                                    placeholder = { Text("Quick reply...") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    enabled = popupReplyText.isNotBlank(),
                                    onClick = {
                                        vm.sendText(pId, popupReplyText.trim())
                                        activeMsgPopup = null
                                        popupReplyText = ""
                                        vm.postBanner("Reply sent to $sName")
                                    }
                                ) { Text("Send") }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}
