package com.sharyar.pulseshare.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import com.sharyar.pulseshare.ui.components.IconPalettes
import com.sharyar.pulseshare.ui.components.VibrantIconBadge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.sharyar.pulseshare.data.local.ContactEntity
import com.sharyar.pulseshare.data.local.MessageEntity
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.NetworkMode
import com.sharyar.pulseshare.domain.model.PairingStatus
import androidx.compose.ui.text.style.TextAlign
import com.sharyar.pulseshare.ui.PulseViewModel
import com.sharyar.pulseshare.ui.components.CameraQrScannerDialog
import com.sharyar.pulseshare.ui.components.ConnectionTypeBadge
import com.sharyar.pulseshare.ui.components.EmptyStateCard
import com.sharyar.pulseshare.ui.components.PeerAvatar
import com.sharyar.pulseshare.ui.components.QrCodeImage
import com.sharyar.pulseshare.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun QuickActionStoryItem(
    title: String,
    icon: ImageVector,
    gradient: Brush,
    badgeText: String? = null,
    isActive: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tokens = PulseTheme.tokens
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 2.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .size(44.dp)
                    .background(gradient, RoundedCornerShape(16.dp))
                    .border(
                        1.dp,
                        if (isActive) (if (tokens.isDark) NeonGreen else Color(0xFF059669))
                        else Color.White.copy(alpha = 0.28f),
                        RoundedCornerShape(16.dp)
                    )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = Color.White,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            if (isActive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (tokens.isDark) NeonGreen else Color(0xFF059669))
                        .border(1.2.dp, tokens.surfaceCard, CircleShape)
                )
            }
        }

        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun HomeDashboardScreen(
    vm: PulseViewModel,
    onNavigate: (String) -> Unit,
    onOpenChat: (String) -> Unit
) {
    val settings by vm.settings.collectAsState()
    val selfNet by vm.selfNetwork.collectAsState()
    val contacts by vm.contacts.collectAsState()
    val transitions by vm.transitions.collectAsState()
    val pendingCount by vm.pendingOutboxCount.collectAsState()
    val hotspotState by vm.hotspotState.collectAsState()
    val context = LocalContext.current

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        vm.container.startEngines()
    }
    val runtimePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(Unit) {
        vm.container.startEngines()
        val permsToAsk = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.CAMERA)
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.BLUETOOTH_CONNECT)
                    add(Manifest.permission.BLUETOOTH_SCAN)
                    add(Manifest.permission.BLUETOOTH_ADVERTISE)
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.NEARBY_WIFI_DEVICES)
                }
            }
        }
        if (permsToAsk.isNotEmpty()) {
            runtimePermLauncher.launch(permsToAsk.toTypedArray())
        }
    }

    val powerMgr = remember { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var ignoreBatteryOpt by remember {
        mutableStateOf(powerMgr?.isIgnoringBatteryOptimizations(context.packageName) ?: true)
    }
    val tokens = PulseTheme.tokens
    var showNetworkModal by remember { mutableStateOf(false) }
    var showNotificationsModal by remember { mutableStateOf(false) }
    var showQuickActionsModal by remember { mutableStateOf(false) }
    val notificationFeed by vm.notificationFeed.collectAsState()

    val incomingReqs = remember(contacts) {
        contacts.filter { it.pairingStatus == PairingStatus.PENDING_INCOMING.name || it.pairingStatus == PairingStatus.PENDING.name }
    }
    val notifBadgeCount = incomingReqs.size + notificationFeed.size + (if (pendingCount > 0) 1 else 0)

    if (showNotificationsModal) {
        AlertDialog(
            onDismissRequest = { showNotificationsModal = false },
            icon = { Icon(Icons.Default.Notifications, null, tint = MaterialTheme.colorScheme.primary) },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Notifications")
                    if (notificationFeed.isNotEmpty()) {
                        TextButton(onClick = { vm.clearNotificationFeed() }) {
                            Text("Clear", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (incomingReqs.isEmpty() && notificationFeed.isEmpty() && pendingCount == 0) {
                        Text(
                            "No new notifications. Incoming messages, calls, screen shares, and requests appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (pendingCount > 0) {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Sync, null, tint = MaterialTheme.colorScheme.primary)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("$pendingCount Outbox Item(s)", style = MaterialTheme.typography.titleSmall)
                                    Text("Waiting for peer route connectivity", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    incomingReqs.forEach { c ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showNotificationsModal = false
                                    onOpenChat(c.peerId)
                                },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    PeerAvatar(c.displayName, true, peerId = c.peerId)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(c.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text("@${c.username} sent connection request", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            vm.approvePeer(c.peerId)
                                            showNotificationsModal = false
                                            onOpenChat(c.peerId)
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Accept")
                                    }
                                    OutlinedButton(
                                        onClick = { vm.rejectPeer(c.peerId) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Close, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Decline")
                                    }
                                }
                            }
                        }
                    }

                    notificationFeed.forEach { item ->
                        val itemIcon = when (item.type) {
                            "call" -> Icons.Default.Call
                            "screen" -> Icons.AutoMirrored.Filled.ScreenShare
                            "video" -> Icons.Default.Videocam
                            "file" -> Icons.Default.AttachFile
                            "pairing" -> Icons.Default.PersonAdd
                            else -> Icons.Default.ChatBubble
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (!item.peerId.isNullOrBlank()) {
                                        showNotificationsModal = false
                                        onOpenChat(item.peerId)
                                    }
                                },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(itemIcon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(item.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(item.timestamp)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNotificationsModal = false }) { Text("Close") }
            }
        )
    }

    if (showNetworkModal) {
        com.sharyar.pulseshare.ui.components.NetworkArchitectureModal(
            currentMode = settings.selectedNetworkMode,
            activeRoute = selfNet.activeRoute,
            latencyMs = null,
            onSelectMode = { vm.setNetworkMode(it) },
            onProbeNow = { vm.refreshRoutesNow() },
            onDismiss = { showNetworkModal = false }
        )
    }

    if (showQuickActionsModal) {
        Dialog(
            onDismissRequest = { showQuickActionsModal = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = tokens.surfaceCard,
                border = androidx.compose.foundation.BorderStroke(1.2.dp, tokens.borderGlass),
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .fillMaxHeight(0.85f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp)
                ) {
                    // Modal Header with Glowing Circular Orb
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = (if (tokens.isDark) NeonCyan else Color(0xFF0284C7)).copy(alpha = 0.16f),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.2.dp,
                                    (if (tokens.isDark) NeonCyan else Color(0xFF0284C7)).copy(alpha = 0.45f)
                                ),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.Widgets,
                                        contentDescription = null,
                                        tint = if (tokens.isDark) NeonCyan else Color(0xFF0284C7),
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    "Quick Actions Hub",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                    color = tokens.textPrimary
                                )
                                Text(
                                    "Touch any circular node to launch",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                        IconButton(
                            onClick = { showQuickActionsModal = false },
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(tokens.surfaceElevated)
                        ) {
                            Icon(Icons.Default.Close, "Close", tint = tokens.textMuted, modifier = Modifier.size(18.dp))
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = tokens.borderGlass, thickness = 0.8.dp)
                    Spacer(Modifier.height(10.dp))

                    val clusters = listOf(
                        CircularActionCluster(
                            name = "Web & Cross-Device",
                            themeColor = if (tokens.isDark) NeonCyan else Color(0xFF0284C7),
                            nodes = listOf(
                                CircularActionNode(
                                    title = "PC Web Share",
                                    subtitle = "Browser Direct",
                                    icon = Icons.Default.LaptopMac,
                                    palette = IconPalettes.PcShare,
                                    route = "pc_web"
                                ),
                                CircularActionNode(
                                    title = "Hotspot APK",
                                    subtitle = if (hotspotState.active) "Active AP" else "Host Portal",
                                    icon = Icons.Default.WifiTethering,
                                    palette = IconPalettes.Hotspot,
                                    route = "hotspot_share",
                                    isActive = hotspotState.active,
                                    activeLabel = "ON"
                                ),
                                CircularActionNode(
                                    title = "Files & Media",
                                    subtitle = "Downloads",
                                    icon = Icons.Default.FolderCopy,
                                    palette = IconPalettes.Files,
                                    route = "received_files"
                                )
                            )
                        ),
                        CircularActionCluster(
                            name = "Calling & Media",
                            themeColor = if (tokens.isDark) CyberViolet else Color(0xFF9333EA),
                            nodes = listOf(
                                CircularActionNode(
                                    title = "Screen Share",
                                    subtitle = "Low-Latency",
                                    icon = Icons.AutoMirrored.Filled.ScreenShare,
                                    palette = IconPalettes.ScreenShare,
                                    route = "screen_share"
                                ),
                                CircularActionNode(
                                    title = "Video Stream",
                                    subtitle = "Live Stream",
                                    icon = Icons.Default.OndemandVideo,
                                    palette = IconPalettes.TempVideo,
                                    route = "temp_video"
                                ),
                                CircularActionNode(
                                    title = "Pair Peer",
                                    subtitle = "QR & PIN",
                                    icon = Icons.Default.QrCode2,
                                    palette = IconPalettes.PairPeer,
                                    route = "pairing"
                                )
                            )
                        ),
                        CircularActionCluster(
                            name = "Mesh & Privacy",
                            themeColor = if (tokens.isDark) NeonGreen else Color(0xFF059669),
                            nodes = listOf(
                                CircularActionNode(
                                    title = "Live Location",
                                    subtitle = "E2E Beacon",
                                    icon = Icons.Default.LocationOn,
                                    palette = IconPalettes.Location,
                                    route = "live_location"
                                ),
                                CircularActionNode(
                                    title = "Mesh Groups",
                                    subtitle = "Multi-Peer",
                                    icon = Icons.Default.Groups,
                                    palette = IconPalettes.Groups,
                                    route = "groups"
                                ),
                                CircularActionNode(
                                    title = "Backup",
                                    subtitle = "Cloud Snapshot",
                                    icon = Icons.Default.CloudUpload,
                                    palette = IconPalettes.Backup,
                                    route = "google_backup"
                                )
                            )
                        )
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        clusters.forEach { cluster ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // Cluster circular capsule pill
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(cluster.themeColor.copy(alpha = 0.12f))
                                        .border(1.dp, cluster.themeColor.copy(alpha = 0.3f), CircleShape)
                                        .padding(horizontal = 12.dp, vertical = 5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(cluster.themeColor)
                                    )
                                    Text(
                                        cluster.name,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = cluster.themeColor
                                    )
                                }

                                // 3 Circular Action Nodes side by side
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceAround,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    cluster.nodes.forEach { node ->
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier
                                                .width(92.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .clickable {
                                                    showQuickActionsModal = false
                                                    onNavigate(node.route)
                                                }
                                                .padding(vertical = 4.dp)
                                        ) {
                                            // Glowing Circular Action Orb
                                            Box(contentAlignment = Alignment.Center) {
                                                // Outer glowing orbital ring
                                                Surface(
                                                    shape = CircleShape,
                                                    color = Color.Transparent,
                                                    border = androidx.compose.foundation.BorderStroke(
                                                        1.5.dp,
                                                        cluster.themeColor.copy(alpha = 0.45f)
                                                    ),
                                                    modifier = Modifier.size(66.dp)
                                                ) {}

                                                // Inner vibrant circular icon container
                                                Surface(
                                                    shape = CircleShape,
                                                    color = Color.Transparent,
                                                    modifier = Modifier
                                                        .size(56.dp)
                                                        .background(node.palette, CircleShape)
                                                        .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = node.icon,
                                                            contentDescription = node.title,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(26.dp)
                                                        )
                                                    }
                                                }

                                                // Active beacon badge
                                                if (node.isActive) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = NeonGreen,
                                                        border = androidx.compose.foundation.BorderStroke(1.5.dp, tokens.surfaceCard),
                                                        modifier = Modifier
                                                            .size(14.dp)
                                                            .align(Alignment.TopEnd)
                                                    ) {}
                                                }
                                            }

                                            // Node Labels
                                            Text(
                                                node.title,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = tokens.textPrimary,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                node.subtitle,
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                                color = tokens.textSecondary,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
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
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = if (tokens.isDark) {
                        listOf(Color(0xFF062044), Color(0xFF110D35), Color(0xFF040814), Color(0xFF040814))
                    } else {
                        listOf(Color(0xFFD6EEFF), Color(0xFFEAE2FF), Color(0xFFEBF3FF), Color(0xFFEBF3FF))
                    }
                )
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Aurora Prism Glass Header Bar
            Surface(
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tokens.heroGradient)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // App Title + Live Pulse Dot
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "PulseShare",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-0.3).sp,
                                fontSize = 19.sp
                            ),
                            color = tokens.textPrimary
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (tokens.isDark) NeonCyan else Color(0xFF0284C7))
                        )
                    }

                    // Right Controls: Manual Network Switcher Pill + QR + Notif Bell + Menu
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val activeColor = when (selfNet.activeRoute) {
                            ConnectionType.LAN -> if (tokens.isDark) NeonGreen else Color(0xFF047857)
                            ConnectionType.HOTSPOT -> if (tokens.isDark) PlasmaOrange else Color(0xFFC2410C)
                            ConnectionType.WAN, ConnectionType.RELAY -> if (tokens.isDark) Color(0xFF818CF8) else Color(0xFF4338CA)
                            ConnectionType.DIRECT_P2P -> if (tokens.isDark) NeonCyan else Color(0xFF0284C7)
                            ConnectionType.BLUETOOTH -> if (tokens.isDark) Color(0xFF00E5FF) else Color(0xFF0891B2)
                            else -> tokens.textMuted
                        }

                        // Interactive Network Switcher Pill (WAN / LAN / Hotspot / Auto)
                        Surface(
                            onClick = { showNetworkModal = true },
                            shape = RoundedCornerShape(999.dp),
                            color = activeColor.copy(alpha = if (tokens.isDark) 0.18f else 0.12f),
                            border = androidx.compose.foundation.BorderStroke(1.2.dp, activeColor.copy(alpha = if (tokens.isDark) 0.55f else 0.40f)),
                            modifier = Modifier.padding(end = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(activeColor)
                                )
                                Text(
                                    text = selfNet.activeRoute.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold, fontSize = 10.sp),
                                    color = activeColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Icon(
                                    Icons.Default.ArrowDropDown,
                                    contentDescription = "Switch Network",
                                    tint = activeColor,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        // QR Scanner Icon
                        IconButton(
                            onClick = { onNavigate("pairing") },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan QR", tint = tokens.textPrimary, modifier = Modifier.size(19.dp))
                        }

                        // Quick Network-Wide Radar Scan Icon (next to notifications)
                        IconButton(
                            onClick = { onNavigate("radar") },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Radar, contentDescription = "Scan Radar", tint = tokens.accentPrimary, modifier = Modifier.size(20.dp))
                        }

                        // Notifications Bell with Badge
                        Box {
                            IconButton(
                                onClick = { showNotificationsModal = true },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Notifications, contentDescription = "Notifications", tint = tokens.textPrimary, modifier = Modifier.size(19.dp))
                            }
                            if (notifBadgeCount > 0) {
                                val notifPulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "notifBadge")
                                val badgeScale by notifPulse.animateFloat(
                                    initialValue = 0.92f,
                                    targetValue = 1.18f,
                                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                        animation = androidx.compose.animation.core.tween(800),
                                        repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                                    ),
                                    label = "badgeScale"
                                )
                                Surface(
                                    color = NeonRose,
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 1.dp, y = 1.dp)
                                        .size(14.dp * badgeScale)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = if (notifBadgeCount > 9) "9+" else "$notifBadgeCount",
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }
                            }
                        }

                        // Overflow Menu
                        var showMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = { showMenu = true },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More", tint = tokens.textPrimary, modifier = Modifier.size(19.dp))
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("New Group") },
                                    leadingIcon = { Icon(Icons.Default.Groups, null) },
                                    onClick = { showMenu = false; onNavigate("groups") }
                                )
                                DropdownMenuItem(
                                    text = { Text("Web & Hotspot Hub") },
                                    leadingIcon = { Icon(Icons.Default.WifiTethering, null) },
                                    onClick = { showMenu = false; onNavigate("pc_web") }
                                )
                                DropdownMenuItem(
                                    text = { Text("Switch Network Mode") },
                                    leadingIcon = { Icon(Icons.Default.Public, null) },
                                    onClick = { showMenu = false; showNetworkModal = true }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Settings") },
                                    leadingIcon = { Icon(Icons.Default.Settings, null) },
                                    onClick = { showMenu = false; onNavigate("settings") }
                                )
                            }
                        }
                    }
                }
            }

            var showConnectHub by remember { mutableStateOf(false) }
            var showWebHotspotHub by remember { mutableStateOf(false) }
            var showMoreToolsHub by remember { mutableStateOf(false) }

            if (showConnectHub) {
                Dialog(onDismissRequest = { showConnectHub = false }) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = tokens.surfaceCard,
                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Connect & Pair", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                            Text("Scan nearby devices, share your code, pair a peer, or start a chat.", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)

                            // Featured Dedicated Radar Scan Button inside Connect
                            Surface(
                                onClick = {
                                    showConnectHub = false
                                    onNavigate("radar")
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = tokens.accentPrimary.copy(alpha = 0.14f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(Icons.Default.Radar, null, tint = tokens.accentPrimary, modifier = Modifier.size(26.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Scan Radar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = tokens.textPrimary)
                                        Text("Find LAN, Hotspot, Bluetooth & Web devices", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = tokens.accentPrimary
                                    ) {
                                        Text(
                                            "Scan",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            listOf(
                                Triple("My Code & Pair", "QR code, 6-digit PIN & pair peer", Icons.Default.QrCode2 to "pairing"),
                                Triple("Start New Chat", "Pick an approved contact to message", Icons.Default.Chat to "contacts")
                            ).forEach { (title, sub, iconRoute) ->
                                Surface(
                                    onClick = {
                                        showConnectHub = false
                                        onNavigate(iconRoute.second)
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    color = tokens.surfaceElevated,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(iconRoute.first, null, tint = tokens.accentPrimary, modifier = Modifier.size(24.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                            Text(sub, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                        }
                                        Icon(Icons.Default.ChevronRight, null, tint = tokens.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showWebHotspotHub) {
                Dialog(onDismissRequest = { showWebHotspotHub = false }) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = tokens.surfaceCard,
                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Web & Hotspot Portal", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                            Text("Connect PC browsers or share the offline PulseShare APK over Hotspot.", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                            Surface(
                                onClick = { showWebHotspotHub = false; onNavigate("pc_web") },
                                shape = RoundedCornerShape(16.dp),
                                color = tokens.surfaceElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(Icons.Default.LaptopMac, null, tint = tokens.accentPrimary, modifier = Modifier.size(24.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("PC Web & Public Live Portal", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                        Text("Browser chat, PC-to-PC codes & public link", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = tokens.textSecondary)
                                }
                            }
                            Surface(
                                onClick = { showWebHotspotHub = false; onNavigate("hotspot_share") },
                                shape = RoundedCornerShape(16.dp),
                                color = tokens.surfaceElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(Icons.Default.WifiTethering, null, tint = NeonGreen, modifier = Modifier.size(24.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Offline Hotspot APK Share", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                        Text(if (hotspotState.active) "Active • ${hotspotState.serverUrl}" else "Zero-internet APK & file drop", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = tokens.textSecondary)
                                }
                            }
                        }
                    }
                }
            }

            if (showMoreToolsHub) {
                Dialog(onDismissRequest = { showMoreToolsHub = false }) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = tokens.surfaceCard,
                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Quick Tools", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                            Surface(
                                onClick = { showMoreToolsHub = false; onNavigate("temp_video") },
                                shape = RoundedCornerShape(16.dp),
                                color = tokens.surfaceElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(Icons.Default.OndemandVideo, null, tint = tokens.accentPrimary, modifier = Modifier.size(24.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Video Stream", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                        Text("Stream private video live", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = tokens.textSecondary)
                                }
                            }
                            Surface(
                                onClick = { showMoreToolsHub = false; onNavigate("live_location") },
                                shape = RoundedCornerShape(16.dp),
                                color = tokens.surfaceElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(Icons.Default.LocationOn, null, tint = NeonGreen, modifier = Modifier.size(24.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Live GPS Location", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                        Text("Share real-time encrypted location", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = tokens.textSecondary)
                                }
                            }
                        }
                    }
                }
            }

            var searchQuery by remember { mutableStateOf("") }
            val filteredContacts = remember(contacts, searchQuery) {
                val q = searchQuery.trim()
                if (q.isBlank()) contacts
                else contacts.filter {
                    it.displayName.contains(q, ignoreCase = true) ||
                        it.username.contains(q, ignoreCase = true) ||
                        it.connectionType.contains(q, ignoreCase = true)
                }
            }

            // Sleek Pill Search Bar
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = tokens.surfaceCard,
                border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Search, null, tint = tokens.textMuted, modifier = Modifier.size(18.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = tokens.textPrimary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            if (searchQuery.isEmpty()) {
                                Text("Search chats, PCs, or codes...", style = MaterialTheme.typography.bodySmall, color = tokens.textMuted)
                            }
                            innerTextField()
                        }
                    )
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Clear",
                            tint = tokens.textMuted,
                            modifier = Modifier.size(16.dp).clickable { searchQuery = "" }
                        )
                    }
                }
            }

            // Floating Frosted Glass Quick-Dock Capsule (strictly inside screen padding, zero shadow artifact)
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = tokens.surfaceCard,
                border = androidx.compose.foundation.BorderStroke(
                    1.2.dp,
                    Brush.linearGradient(
                        listOf(
                            tokens.accentPrimary.copy(alpha = 0.65f),
                            CyberViolet.copy(alpha = 0.55f)
                        )
                    )
                ),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    QuickActionStoryItem(
                        title = "Connect",
                        icon = Icons.Default.QrCode2,
                        gradient = IconPalettes.PairPeer,
                        badgeText = "Pair",
                        modifier = Modifier.weight(1f),
                        onClick = { showConnectHub = true }
                    )
                    QuickActionStoryItem(
                        title = "Web/Host",
                        icon = Icons.Default.WifiTethering,
                        gradient = IconPalettes.Hotspot,
                        badgeText = if (hotspotState.active) "Live" else "Portal",
                        isActive = hotspotState.active,
                        modifier = Modifier.weight(1f),
                        onClick = { showWebHotspotHub = true }
                    )
                    QuickActionStoryItem(
                        title = "Groups",
                        icon = Icons.Default.Groups,
                        gradient = IconPalettes.Groups,
                        badgeText = "Mesh",
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate("groups") }
                    )
                    QuickActionStoryItem(
                        title = "Screen",
                        icon = Icons.AutoMirrored.Filled.ScreenShare,
                        gradient = IconPalettes.ScreenShare,
                        badgeText = "Live",
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate("screen_share") }
                    )
                    QuickActionStoryItem(
                        title = "More",
                        icon = Icons.Default.GridView,
                        gradient = IconPalettes.TempVideo,
                        badgeText = "Tools",
                        modifier = Modifier.weight(1f),
                        onClick = { showMoreToolsHub = true }
                    )
                }
            }

            var selectedChatIds by remember { mutableStateOf<Set<String>>(emptySet()) }
            var showDeleteChatsConfirm by remember { mutableStateOf(false) }

            // Messenger-style Active Chats Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (selectedChatIds.isEmpty()) "Active Chats" else "${selectedChatIds.size} Selected",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = tokens.textPrimary
                )
                if (selectedChatIds.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            onClick = { showDeleteChatsConfirm = true },
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0x28FF4D6D),
                            border = androidx.compose.foundation.BorderStroke(0.8.dp, Color(0xFFFF4D6D))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Delete, null, tint = Color(0xFFFF4D6D), modifier = Modifier.size(14.dp))
                                Text("Delete", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF4D6D), fontWeight = FontWeight.Bold)
                            }
                        }
                        Surface(
                            onClick = { selectedChatIds = emptySet() },
                            shape = RoundedCornerShape(999.dp),
                            color = tokens.surfaceCard,
                            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderSubtle)
                        ) {
                            Text(
                                "Cancel",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = tokens.accentPrimary.copy(alpha = 0.14f),
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.accentPrimary.copy(alpha = 0.35f))
                    ) {
                        Text(
                            "${filteredContacts.count { it.pairingStatus == PairingStatus.APPROVED.name }} active",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            if (showDeleteChatsConfirm) {
                AlertDialog(
                    onDismissRequest = { showDeleteChatsConfirm = false },
                    title = { Text("Delete Selected Chats?") },
                    text = { Text("This will delete all messages and media in ${selectedChatIds.size} selected chat(s) from this device.") },
                    confirmButton = {
                        Button(
                            onClick = {
                                vm.deleteChats(selectedChatIds)
                                selectedChatIds = emptySet()
                                showDeleteChatsConfirm = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4D6D))
                        ) { Text("Delete", color = Color.White) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteChatsConfirm = false }) { Text("Cancel") }
                    }
                )
            }

            // Chat Feed (The Messenger Core)
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 80.dp)
            ) {
                if (contacts.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(26.dp),
                                color = tokens.surfaceCard,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.2.dp,
                                    Brush.linearGradient(
                                        listOf(
                                            tokens.accentPrimary.copy(alpha = 0.55f),
                                            CyberViolet.copy(alpha = 0.45f)
                                        )
                                    )
                                ),
                                shadowElevation = 0.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(IconPalettes.PairPeer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.ChatBubbleOutline,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(32.dp)
                                        )
                                    }
                                    Text(
                                        "Welcome to PulseShare",
                                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        "Direct, decentralized messaging and high-speed offline file transfers. Tap below or scan a friend's QR code to start.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = tokens.textSecondary,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = { onNavigate("pairing") },
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (tokens.isDark) NeonCyan else Color(0xFF0284C7)
                                        )
                                    ) {
                                        Icon(Icons.Default.PersonAdd, null, modifier = Modifier.size(18.dp), tint = Color.Black)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Start New Chat", color = Color.Black, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(filteredContacts, key = { it.peerId }) { c ->
                        val route = runCatching { ConnectionType.valueOf(c.connectionType) }.getOrDefault(ConnectionType.OFFLINE)
                        val isOnline = route != ConnectionType.OFFLINE
                        val isSelected = selectedChatIds.contains(c.peerId)

                        @OptIn(ExperimentalFoundationApi::class)
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (isSelected) tokens.accentPrimary.copy(alpha = 0.14f) else tokens.surfaceCard,
                            border = androidx.compose.foundation.BorderStroke(
                                if (isSelected) 1.4.dp else 0.8.dp,
                                when {
                                    isSelected -> tokens.accentPrimary
                                    isOnline -> tokens.borderGlass
                                    else -> tokens.borderSubtle
                                }
                            ),
                            shadowElevation = 2.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 5.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (selectedChatIds.isNotEmpty()) {
                                            selectedChatIds = if (isSelected) selectedChatIds - c.peerId else selectedChatIds + c.peerId
                                        } else {
                                            onOpenChat(c.peerId)
                                        }
                                    },
                                    onLongClick = {
                                        selectedChatIds = if (isSelected) selectedChatIds - c.peerId else selectedChatIds + c.peerId
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // Avatar with online ring
                                PeerAvatar(c.displayName, isOnline, peerId = c.peerId)

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            c.displayName,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = tokens.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)
                                        )
                                        Text(
                                            if (c.lastSeenMs > 0) {
                                                val diff = System.currentTimeMillis() - c.lastSeenMs
                                                when {
                                                    diff < 60_000L -> "Just now"
                                                    diff < 3600_000L -> "${diff / 60_000L}m ago"
                                                    diff < 86400_000L -> "${diff / 3600_000L}h ago"
                                                    else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(c.lastSeenMs))
                                                }
                                            } else "",
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                            color = tokens.textMuted
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            if (isOnline) "${route.label} • Ready for instant transfer" else "Offline • Tap to queue messages",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isOnline) (if (tokens.isDark) NeonGreen else Color(0xFF047857)) else tokens.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        ConnectionTypeBadge(route, showLatency = false, onClick = { showNetworkModal = true })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickTile(
    icon: ImageVector,
    palette: androidx.compose.ui.graphics.Brush,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tokens = PulseTheme.tokens
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = tokens.surfaceCard,
        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            com.sharyar.pulseshare.ui.components.VibrantIconBadge(
                icon = icon,
                gradient = palette,
                contentDescription = label,
                badgeSize = 44.dp,
                iconSize = 22.dp
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ContactsScreen(
    vm: PulseViewModel,
    onOpenChat: (String) -> Unit,
    onOpenPairing: () -> Unit
) {
    val tokens = PulseTheme.tokens
    val contacts by vm.contacts.collectAsState()
    var showArchived by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }

    val filtered = contacts.filter {
        (showArchived || !it.isArchived) &&
            (search.isBlank() || it.displayName.contains(search, true) || it.username.contains(search, true))
    }

    Column(modifier = Modifier.fillMaxSize().background(tokens.canvasBackground)) {
        Surface(
            color = Color.Transparent,
            modifier = Modifier.fillMaxWidth().background(tokens.heroGradient)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Contacts", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Row {
                    FilterChip(
                        selected = showArchived,
                        onClick = { showArchived = !showArchived },
                        label = { Text("Archived") }
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(onClick = onOpenPairing) {
                        Icon(Icons.Default.PersonAdd, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pair")
                    }
                }
            }
        }
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Search contacts by name or username...") },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = NeonCyan) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = if (tokens.isDark) NeonCyan else Color(0xFF0284C7),
                unfocusedBorderColor = if (tokens.isDark) Color(0x3300F2FE) else Color(0x26000000),
                focusedContainerColor = if (tokens.isDark) Color(0x660B1220) else Color(0xFFF1F5F9),
                unfocusedContainerColor = if (tokens.isDark) Color(0x660B1220) else Color(0xFFF1F5F9),
                focusedTextColor = tokens.textPrimary,
                unfocusedTextColor = tokens.textPrimary
            )
        )
        Spacer(Modifier.height(14.dp))

        if (filtered.isEmpty()) {
            EmptyStateCard(Icons.Default.Contacts, "No contacts match", "Tap Pair to connect via QR code or 6-digit Pairing Code.")
        } else {
            val incomingRequests = filtered.filter {
                it.pairingStatus == PairingStatus.PENDING_INCOMING.name || it.pairingStatus == PairingStatus.PENDING.name
            }
            val outboundRequests = filtered.filter { it.pairingStatus == PairingStatus.PENDING_OUTBOUND.name }
            val friends = filtered.filter { it.pairingStatus == PairingStatus.APPROVED.name }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (incomingRequests.isNotEmpty()) {
                    item {
                        Text(
                            "Friend Requests (${incomingRequests.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (tokens.isDark) NeonCyan else Color(0xFF0284C7),
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(incomingRequests, key = { "in_${it.peerId}" }) { c ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenChat(c.peerId) },
                            shape = RoundedCornerShape(18.dp),
                            color = tokens.surfaceCard,
                            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    PeerAvatar(c.displayName, true, peerId = c.peerId)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(c.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                        Text("@${c.username} wants to connect • Tap to open", style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = {
                                            vm.approvePeer(c.peerId)
                                             onOpenChat(c.peerId)
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (tokens.isDark) NeonCyan else Color(0xFF0284C7),
                                            contentColor = if (tokens.isDark) Color(0xFF02131D) else Color.White
                                        )
                                    ) {
                                        Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Accept", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { vm.rejectPeer(c.peerId) },
                                        modifier = Modifier.weight(1f),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderSubtle)
                                    ) {
                                        Icon(Icons.Default.Close, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Reject", color = tokens.textPrimary)
                                    }
                                }
                            }
                        }
                    }
                }

                if (outboundRequests.isNotEmpty()) {
                    item {
                        Text("Sent Requests (${outboundRequests.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    }
                    items(outboundRequests, key = { "out_${it.peerId}" }) { c ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = tokens.surfaceCard,
                            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderSubtle)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(c.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                    Text("Waiting for approval...", style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
                                }
                                TextButton(onClick = { vm.rejectPeer(c.peerId) }) { Text("Cancel", color = NeonRose) }
                            }
                        }
                    }
                }

                if (friends.isNotEmpty()) {
                    item {
                        Text("Friends (${friends.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    }
                }
                items(friends, key = { it.peerId }) { c ->
                    val route = runCatching { ConnectionType.valueOf(c.connectionType) }.getOrDefault(ConnectionType.OFFLINE)
                    var expanded by remember(c.peerId) { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChat(c.peerId) },
                        shape = RoundedCornerShape(18.dp),
                        color = tokens.surfaceCard,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (route != ConnectionType.OFFLINE) Color(0x3300F2FE) else tokens.borderSubtle
                        )
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                PeerAvatar(c.displayName, route != ConnectionType.OFFLINE && route != ConnectionType.FAILED, peerId = c.peerId)
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            c.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (c.isPinned) Icon(Icons.Default.PushPin, null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                                        if (c.isMuted) Icon(Icons.Default.NotificationsOff, null, modifier = Modifier.size(13.dp))
                                    }
                                    Text("@${c.username}", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                ConnectionTypeBadge(route, showLatency = false)
                                IconButton(
                                    modifier = Modifier.size(30.dp),
                                    onClick = { expanded = !expanded }
                                ) {
                                    Icon(
                                        if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = "Details",
                                        tint = tokens.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            androidx.compose.animation.AnimatedVisibility(visible = expanded) {
                                Column(modifier = Modifier.padding(top = 8.dp)) {
                                    HorizontalDivider(color = tokens.borderSubtle, thickness = 0.6.dp)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Route: ${c.activeRouteDetail}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.accentPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(onClick = { vm.togglePin(c.peerId) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text(if (c.isPinned) "Unpin" else "Pin", maxLines = 1, softWrap = false)
                                        }
                                        TextButton(onClick = { vm.toggleMute(c.peerId) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text(if (c.isMuted) "Unmute" else "Mute", maxLines = 1, softWrap = false)
                                        }
                                        TextButton(onClick = { vm.toggleArchive(c.peerId) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text(if (c.isArchived) "Unarchive" else "Archive", maxLines = 1, softWrap = false)
                                        }
                                        TextButton(onClick = { vm.revokePeer(c.peerId) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text("Revoke", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
fun PairingScreen(
    vm: PulseViewModel,
    onWriteNfcTag: (String) -> Unit,
    onPairingComplete: (String?) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val activeCode by vm.activeSixDigitCode.collectAsState()
    val selfNet by vm.selfNetwork.collectAsState()
    val contacts by vm.contacts.collectAsState()
    var codeInput by remember { mutableStateOf("") }
    var showScanner by remember { mutableStateOf(false) }

    val initialApprovedCount = remember {
        contacts.count { it.pairingStatus == com.sharyar.pulseshare.domain.model.PairingStatus.APPROVED.name }
    }
    val initialTotalCount = remember { contacts.size }

    LaunchedEffect(contacts) {
        val currentApprovedCount = contacts.count { it.pairingStatus == com.sharyar.pulseshare.domain.model.PairingStatus.APPROVED.name }
        if (currentApprovedCount > initialApprovedCount || contacts.size > initialTotalCount) {
            onPairingComplete(null)
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showScanner = true
        else vm.postBanner("Camera permission is required to scan QR codes.")
    }

    LaunchedEffect(Unit) {
        vm.generateFreshSixDigitCode()
        vm.refreshRoutesNow()
    }

    val sixDigitCode = activeCode?.first ?: ""
    val localQrPayload = remember(sixDigitCode, selfNet.localEndpoints) {
        vm.container.repository.buildLocalQrPairingPayload()
    }

    if (showScanner) {
        CameraQrScannerDialog(
            onScanned = { scanned ->
                showScanner = false
                vm.pairWithInput(scanned) { _ ->
                    onPairingComplete(null)
                }
            },
            onDismiss = { showScanner = false }
        )
    }

    val tokens = PulseTheme.tokens
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.canvasBackground)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.heroGradient)
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(onClick = { onPairingComplete(null) }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back to Home", tint = tokens.textPrimary)
                    }
                    Column {
                        Text("Pair New Contact", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                        Text("QR Code or 6-Digit Pairing Code", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                    }
                }
                TextButton(onClick = { onPairingComplete(null) }) {
                    Text("Done", color = tokens.accentPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
        // Option 1: Your Glowing QR & Scanner
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(1.dp, Brush.linearGradient(listOf(NeonCyan.copy(alpha = 0.55f), VioletAccent.copy(alpha = 0.55f))))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("1. Aurora QR Identity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White)
                        .border(2.dp, Brush.linearGradient(listOf(CyanBright, VioletAccent)), RoundedCornerShape(18.dp))
                        .padding(10.dp)
                ) {
                    QrCodeImage(localQrPayload, sizeDp = 164)
                }
                Text(
                    "Peer ID: ${vm.identity.peerId.take(18)}...",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                Button(
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            showScanner = true
                        } else {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.QrCodeScanner, null, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("Scan Friend's QR Code", fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        // Option 2: Connect by @Username or 6-Digit PIN
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("2. Connect by Code or @Username", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (tokens.isDark) Color(0xFF08101E) else tokens.surfaceElevated,
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Your 6-Digit Pairing Code", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            Text(
                                sixDigitCode.ifBlank { "------" },
                                style = MaterialTheme.typography.headlineMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                                color = tokens.accentPrimary
                            )
                        }
                        Row {
                            IconButton(onClick = {
                                clipboard.setText(AnnotatedString(sixDigitCode))
                                vm.postBanner("Pairing code copied")
                            }) {
                                Icon(Icons.Default.ContentCopy, "Copy Code", tint = tokens.accentPrimary)
                            }
                            IconButton(onClick = { vm.generateFreshSixDigitCode() }) {
                                Icon(Icons.Default.Refresh, "Refresh Code", tint = tokens.accentPrimary)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { input ->
                        codeInput = input.replace("\n", "").take(32)
                    },
                    label = { Text("Enter 6-Digit Code or @username") },
                    placeholder = { Text("e.g. 482915 or @alex") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tokens.accentPrimary,
                        unfocusedBorderColor = tokens.borderGlass,
                        focusedContainerColor = if (tokens.isDark) Color(0x660B1220) else tokens.surfaceElevated,
                        unfocusedContainerColor = if (tokens.isDark) Color(0x660B1220) else tokens.surfaceElevated
                    )
                )

                val cleanInput = codeInput.trim()
                val isSixDigit = cleanInput.length == 6 && cleanInput.all { it.isDigit() }
                val isUsername = !cleanInput.all { it.isDigit() } && cleanInput.removePrefix("@").length in 3..32
                val codeReady = isSixDigit || isUsername
                Button(
                    enabled = codeReady,
                    onClick = {
                        val code = codeInput
                        codeInput = ""
                        vm.pairWithInput(code) { res ->
                            if (res.isSuccess) {
                                onPairingComplete(null)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent
                    ),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (codeReady) Brush.horizontalGradient(listOf(CyanBright, VioletAccent))
                            else Brush.horizontalGradient(listOf(tokens.surfaceElevated, tokens.surfaceElevated))
                        ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Link, null, tint = if (codeReady) Color.White else tokens.textMuted)
                    Spacer(Modifier.width(8.dp))
                    Text("Pair with Code", fontWeight = FontWeight.Bold, color = if (codeReady) Color.White else tokens.textMuted)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        }
    }
}

private data class CircularActionNode(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val palette: androidx.compose.ui.graphics.Brush,
    val route: String,
    val isActive: Boolean = false,
    val activeLabel: String? = null
)

private data class CircularActionCluster(
    val name: String,
    val themeColor: Color,
    val nodes: List<CircularActionNode>
)
