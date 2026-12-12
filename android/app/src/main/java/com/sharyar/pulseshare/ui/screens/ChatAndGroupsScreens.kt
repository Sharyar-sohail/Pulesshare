package com.sharyar.pulseshare.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sharyar.pulseshare.ui.components.PeerAvatar
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.sharyar.pulseshare.data.local.FileTransferEntity
import com.sharyar.pulseshare.data.local.MessageEntity
import com.sharyar.pulseshare.domain.model.*
import com.sharyar.pulseshare.service.LocationSharingService
import com.sharyar.pulseshare.ui.PulseViewModel
import com.sharyar.pulseshare.ui.components.ConnectionTypeBadge
import com.sharyar.pulseshare.ui.components.DualShareLinksDialog
import com.sharyar.pulseshare.ui.components.EmptyStateCard
import com.sharyar.pulseshare.ui.components.PeerProfileDialog
import com.sharyar.pulseshare.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

fun resolveFileWithFallbacks(context: Context, rawPath: String?, friendDisplayName: String? = null): File {
    val f = File(rawPath ?: "")
    if (f.exists() && f.length() > 0) return f
    val fileName = f.name
    if (fileName.isBlank()) return f

    val candidates = mutableListOf<File>()
    candidates.add(File(context.filesDir, "received/$fileName"))
    candidates.add(File(context.filesDir, "received_files/$fileName"))
    candidates.add(File(context.filesDir, "sent_media/$fileName"))
    candidates.add(File(context.filesDir, "PulseShare/$fileName"))
    candidates.add(File(context.cacheDir, fileName))

    val safeFriend = friendDisplayName?.replace(Regex("[^a-zA-Z0-9._ -]"), "_")?.trim()
    if (!safeFriend.isNullOrBlank()) {
        candidates.add(File(context.filesDir, "PulseShare/$safeFriend/$fileName"))
    }

    val appExt = context.getExternalFilesDir(null)
    if (appExt != null) {
        candidates.add(File(appExt, fileName))
        candidates.add(File(File(appExt, "PulseShare"), fileName))
        if (!safeFriend.isNullOrBlank()) {
            candidates.add(File(File(File(appExt, "PulseShare"), safeFriend), fileName))
        }
    }

    val pubDownloads = runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }.getOrNull()
    if (pubDownloads != null) {
        val basePulse = File(pubDownloads, "PulseShare")
        candidates.add(File(basePulse, fileName))
        candidates.add(File(File(basePulse, "PC_Uploads"), fileName))
        if (!safeFriend.isNullOrBlank()) {
            candidates.add(File(File(basePulse, safeFriend), fileName))
        }
        candidates.add(File(pubDownloads, fileName))
    }

    val existing = candidates.firstOrNull { it.exists() && it.length() > 0 }
    if (existing != null) return existing

    val baseNameOnly = if (fileName.contains('_')) fileName.substringAfterLast('_') else fileName
    val searchRoots = listOfNotNull(
        File(context.filesDir, "received"),
        File(context.filesDir, "sent_media"),
        appExt?.let { File(it, "PulseShare") },
        pubDownloads?.let { File(it, "PulseShare") }
    )
    for (root in searchRoots) {
        if (root.exists() && root.isDirectory) {
            val matched = root.walkTopDown().maxDepth(3).firstOrNull { sub ->
                sub.isFile && (sub.name == fileName || sub.name.endsWith(baseNameOnly))
            }
            if (matched != null) return matched
        }
    }

    return f
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    vm: PulseViewModel,
    targetId: String,
    isGroup: Boolean,
    onBack: () -> Unit,
    onStartAudioCall: (String, String) -> Unit,
    onStartVideoCall: (String, String) -> Unit,
    onStartScreenShare: (String, String) -> Unit,
    onOpenLocation: (String) -> Unit,
    onOpenTempVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val tokens = PulseTheme.tokens
    val clipboard = LocalClipboardManager.current
    val contacts by vm.contacts.collectAsState()
    val groups by vm.groups.collectAsState()
    val typingMap by vm.typingPeers.collectAsState()

    val contact = if (!isGroup) contacts.firstOrNull { it.peerId == targetId } else null
    val group = if (isGroup) groups.firstOrNull { it.groupId == targetId } else null
    val conversationId = remember(targetId, isGroup) {
        if (isGroup) targetId else vm.container.repository.conversationIdForPeer(targetId)
    }
    val messages by vm.observeConversation(conversationId).collectAsState(initial = emptyList())
    val transfers by vm.transfers.collectAsState()

    LaunchedEffect(targetId, messages.size) {
        vm.markConversationAsRead(targetId, isGroup)
    }
    LaunchedEffect(targetId, isGroup) {
        if (!isGroup) vm.preWarmForPeer(targetId)
    }

    var draft by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showEmojiDrawer by remember { mutableStateOf(false) }
    var replyTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var editingTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var selectedMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var forwardTargetMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var messageToDelete by remember { mutableStateOf<MessageEntity?>(null) }
    var recording by remember { mutableStateOf(false) }
    var recordingStartedAtMs by remember { mutableLongStateOf(0L) }
    var mediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedAudioFile by remember { mutableStateOf<File?>(null) }
    var pendingVoiceNote by remember { mutableStateOf<Pair<File, Int>?>(null) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPreviewPlaying by remember { mutableStateOf(false) }
    var previewProgressFrac by remember { mutableFloatStateOf(0f) }
    var previewElapsedSec by remember { mutableIntStateOf(0) }

    var playingMsgId by remember { mutableStateOf<String?>(null) }
    var activeAudioPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var audioProgressFrac by remember { mutableFloatStateOf(0f) }
    var audioElapsedSec by remember { mutableIntStateOf(0) }
    var audioTotalSec by remember { mutableIntStateOf(0) }

    var previewImagePath by remember { mutableStateOf<String?>(null) }
    var shareLinkTitle by remember { mutableStateOf<String?>(null) }
    var shareLinkLoading by remember { mutableStateOf(false) }
    var shareLinkResult by remember { mutableStateOf<DualShareLinks?>(null) }
    var showPeerProfileDialog by remember { mutableStateOf(false) }
    var showGroupSettingsDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(isPreviewPlaying) {
        while (isPreviewPlaying) {
            val mp = previewPlayer
            if (mp != null && runCatching { mp.isPlaying }.getOrDefault(false)) {
                val pos = runCatching { mp.currentPosition }.getOrDefault(0)
                val dur = runCatching { mp.duration }.getOrDefault(1).coerceAtLeast(1)
                previewElapsedSec = pos / 1000
                previewProgressFrac = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
            delay(200)
        }
    }

    LaunchedEffect(playingMsgId) {
        while (playingMsgId != null) {
            val mp = activeAudioPlayer
            if (mp != null && runCatching { mp.isPlaying }.getOrDefault(false)) {
                val pos = runCatching { mp.currentPosition }.getOrDefault(0)
                val dur = runCatching { mp.duration }.getOrDefault(1).coerceAtLeast(1)
                audioElapsedSec = pos / 1000
                audioTotalSec = dur / 1000
                audioProgressFrac = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
            delay(250)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { mediaRecorder?.release() }
            runCatching { activeAudioPlayer?.release() }
            runCatching { previewPlayer?.release() }
        }
    }

    val liveLocPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fine && !isGroup) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, LocationSharingService::class.java)) }
            vm.startLiveLocationInChat(targetId)
        } else {
            vm.postBanner("Location permission is required for live location sharing.")
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            if (isGroup) {
                uris.forEach { uri -> vm.sendGroupFile(targetId, uri) }
                vm.postBanner(if (uris.size == 1) "Sending file to group..." else "Sending ${uris.size} files to group...")
            } else {
                vm.sendMultipleFiles(targetId, uris)
                vm.postBanner(if (uris.size == 1) "Queued 1 file for transfer..." else "Queued ${uris.size} files for sequential transfer...")
            }
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.postBanner("Microphone permission required.")
    }

    var pendingCallIsVideo by remember { mutableStateOf<Boolean?>(null) }
    val callPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val needCam = pendingCallIsVideo == true
        val camOk = !needCam || grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val peerDisplay = group?.name ?: contact?.displayName ?: targetId.take(12)
        if (micOk && camOk) {
            if (needCam) onStartVideoCall(targetId, peerDisplay)
            else onStartAudioCall(targetId, peerDisplay)
        } else {
            vm.postBanner("Microphone & Camera permissions are required for calling.")
        }
        pendingCallIsVideo = null
    }

    val title = group?.name ?: contact?.displayName ?: targetId.take(12)
    val route = contact?.let { runCatching { ConnectionType.valueOf(it.connectionType) }.getOrDefault(ConnectionType.OFFLINE) }
        ?: ConnectionType.WAN
    val selfNet by vm.selfNetwork.collectAsState()
    val canCall = !isGroup &&
        selfNet.selectedMode != com.sharyar.pulseshare.domain.model.NetworkMode.BLUETOOTH &&
        (selfNet.hasWifi || selfNet.hasCellular || selfNet.signalingConnected || route != ConnectionType.OFFLINE)
    var showDeleteChatDialog by remember { mutableStateOf(false) }
    val isPeerTyping = !isGroup && (System.currentTimeMillis() - (typingMap[targetId] ?: 0L) < 5000L)

    val displayedMessages = remember(messages, searchQuery) {
        if (searchQuery.isBlank()) messages
        else messages.filter { it.body.contains(searchQuery, ignoreCase = true) }
    }
    val pinnedMessage = messages.lastOrNull { it.isPinned && !it.isDeleted }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val imeBottom = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
    LaunchedEffect(displayedMessages.size, imeBottom) {
        if (displayedMessages.isNotEmpty()) {
            listState.animateScrollToItem(displayedMessages.size - 1)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        containerColor = tokens.canvasBackground,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tokens.heroGradient)
            ) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = tokens.textPrimary,
                    navigationIconContentColor = tokens.textPrimary,
                    actionIconContentColor = tokens.textPrimary
                ),
                navigationIcon = {
                    IconButton(modifier = Modifier.size(36.dp), onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", modifier = Modifier.size(20.dp))
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { if (!isGroup && contact != null) showPeerProfileDialog = true }
                    ) {
                        PeerAvatar(
                            name = title,
                            isOnline = !isGroup && (route == ConnectionType.LAN || route == ConnectionType.WAN),
                            sizeDp = 34,
                            peerId = if (isGroup) null else targetId
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!isGroup) {
                                    ConnectionTypeBadge(route, showLatency = false)
                                    if (isPeerTyping) {
                                        Text("typing...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false)
                                    }
                                } else {
                                    Text("Encrypted Group", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                                }
                            }
                        }
                    }
                },
                actions = {
                    if (!isGroup) {
                        IconButton(
                            modifier = Modifier.size(34.dp),
                            onClick = {
                                if (!canCall) {
                                    vm.postBanner("Audio calling requires Wi-Fi, LAN, or Internet. Calling is unavailable on Bluetooth.")
                                    return@IconButton
                                }
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                    onStartAudioCall(targetId, title)
                                } else {
                                    pendingCallIsVideo = false
                                    callPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.Call,
                                "Audio Call",
                                modifier = Modifier.size(19.dp),
                                tint = LocalContentColor.current.copy(alpha = if (canCall) 1f else 0.38f)
                            )
                        }
                        IconButton(
                            modifier = Modifier.size(34.dp),
                            onClick = {
                                if (!canCall) {
                                    vm.postBanner("Video calling requires Wi-Fi, LAN, or Internet. Calling is unavailable on Bluetooth.")
                                    return@IconButton
                                }
                                val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                if (micOk && camOk) {
                                    onStartVideoCall(targetId, title)
                                } else {
                                    pendingCallIsVideo = true
                                    callPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.Videocam,
                                "Video Call",
                                modifier = Modifier.size(19.dp),
                                tint = LocalContentColor.current.copy(alpha = if (canCall) 1f else 0.38f)
                            )
                        }
                        IconButton(
                            modifier = Modifier.size(34.dp),
                            onClick = {
                                if (!canCall) {
                                    vm.postBanner("Screen sharing requires high-speed Wi-Fi, LAN, or Internet.")
                                    return@IconButton
                                }
                                onStartScreenShare(targetId, title)
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ScreenShare,
                                "Screen Share",
                                modifier = Modifier.size(19.dp),
                                tint = LocalContentColor.current.copy(alpha = if (canCall) 1f else 0.38f)
                            )
                        }
                        var moreMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(modifier = Modifier.size(32.dp), onClick = { moreMenu = true }) {
                                Icon(Icons.Default.MoreVert, "More", modifier = Modifier.size(19.dp))
                            }
                            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Search Messages") },
                                    leadingIcon = { Icon(Icons.Default.Search, null) },
                                    onClick = { moreMenu = false; searchOpen = !searchOpen }
                                )
                                DropdownMenuItem(
                                    text = { Text("Share Screen (MediaProjection)") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ScreenShare, null) },
                                    onClick = {
                                        moreMenu = false
                                        if (canCall) onStartScreenShare(targetId, title)
                                        else vm.postBanner("Screen sharing requires high-speed Wi-Fi or Internet.")
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Share Live Location") },
                                    leadingIcon = { Icon(Icons.Default.LocationOn, null) },
                                    onClick = { moreMenu = false; onOpenLocation(targetId) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Video Stream") },
                                    leadingIcon = { Icon(Icons.Default.OndemandVideo, null) },
                                    onClick = {
                                        moreMenu = false
                                        if (canCall) onOpenTempVideo(targetId)
                                        else vm.postBanner("Video Stream requires Wi-Fi or Internet.")
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete Chat", color = Color(0xFFFF4D6D)) },
                                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = Color(0xFFFF4D6D)) },
                                    onClick = {
                                        moreMenu = false
                                        showDeleteChatDialog = true
                                    }
                                )
                            }
                        }
                    } else {
                        IconButton(onClick = { searchOpen = !searchOpen }) {
                            Icon(Icons.Default.Search, "Search")
                        }
                        IconButton(onClick = { showGroupSettingsDialog = true }) {
                            Icon(Icons.Default.Tune, "Group Settings")
                        }
                        IconButton(onClick = { showDeleteChatDialog = true }) {
                            Icon(Icons.Default.DeleteOutline, "Delete Group Chat", tint = Color(0xFFFF4D6D))
                        }
                    }
                }
            )
            HorizontalDivider(thickness = 0.8.dp, color = tokens.borderGlass)
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search messages...") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            pinnedMessage?.let { pin ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.PushPin, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Pinned: ${pin.body}", maxLines = 1, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
            }

            val isPendingRequest = !isGroup && contact != null &&
                (contact.pairingStatus == PairingStatus.PENDING_INCOMING.name || contact.pairingStatus == PairingStatus.PENDING.name)
            if (isPendingRequest) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.PersonAdd, null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "${contact?.displayName ?: "This user"} sent you a connection request",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            "Accept to verify mutual encryption keys and start exchanging messages and media.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    vm.approvePeer(targetId)
                                    vm.postBanner("Connection accepted with ${contact?.displayName}!")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Accept Request")
                            }
                            OutlinedButton(
                                onClick = {
                                    vm.revokePeer(targetId)
                                    onBack()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Decline")
                            }
                        }
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                items(displayedMessages, key = { it.messageId }) { msg ->
                    val transferId = if (msg.messageId.startsWith("file_")) msg.messageId.removePrefix("file_") else null
                    val activeTransfer = remember(transfers, transferId) {
                        if (transferId != null) transfers.firstOrNull { it.transferId == transferId } else null
                    }
                    var swipeOffsetX by remember(msg.messageId) { mutableFloatStateOf(0f) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                            .offset { IntOffset(swipeOffsetX.toInt(), 0) }
                            .pointerInput(msg.messageId) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        if (swipeOffsetX > 65f) {
                                            replyTarget = msg
                                        }
                                        swipeOffsetX = 0f
                                    },
                                    onDragCancel = { swipeOffsetX = 0f },
                                    onHorizontalDrag = { _, dragAmount ->
                                        swipeOffsetX = (swipeOffsetX + dragAmount).coerceIn(0f, 110f)
                                    }
                                )
                            }
                    ) {
                        ChatBubbleItem(
                        msg = msg,
                        activeTransfer = activeTransfer,
                        isPlayingAudio = playingMsgId == msg.messageId,
                        audioProgress = if (playingMsgId == msg.messageId) audioProgressFrac else 0f,
                        audioElapsedSec = if (playingMsgId == msg.messageId) audioElapsedSec else 0,
                        audioTotalSec = if (playingMsgId == msg.messageId) audioTotalSec else 0,
                        onToggleVoicePlay = { path ->
                            val file = resolveFileWithFallbacks(context, path, contact?.displayName)
                            if (!file.exists()) {
                                vm.postBanner("Audio file not downloaded yet.")
                            } else if (playingMsgId == msg.messageId) {
                                runCatching { activeAudioPlayer?.stop(); activeAudioPlayer?.release() }
                                activeAudioPlayer = null
                                playingMsgId = null
                                audioProgressFrac = 0f
                            } else {
                                runCatching { activeAudioPlayer?.stop(); activeAudioPlayer?.release() }
                                val mp = MediaPlayer()
                                runCatching {
                                    mp.setDataSource(file.absolutePath)
                                    mp.prepare()
                                    mp.setOnCompletionListener {
                                        playingMsgId = null
                                        audioProgressFrac = 0f
                                        runCatching { it.release() }
                                        if (activeAudioPlayer === it) activeAudioPlayer = null
                                    }
                                    mp.start()
                                    activeAudioPlayer = mp
                                    audioTotalSec = (mp.duration / 1000).coerceAtLeast(1)
                                    audioElapsedSec = 0
                                    playingMsgId = msg.messageId
                                }.onFailure {
                                    runCatching { mp.release() }
                                    vm.postBanner("Unable to play audio: ${it.message}")
                                }
                            }
                        },
                        onOpenMedia = { path, mime ->
                            val f = resolveFileWithFallbacks(context, path, contact?.displayName)
                            if (!f.exists()) {
                                vm.postBanner("File is missing or still downloading.")
                            } else if (mime?.startsWith("image/") == true) {
                                previewImagePath = f.absolutePath
                            } else {
                                runCatching {
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, mime ?: "*/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(viewIntent)
                                }.onFailure {
                                    vm.postBanner("No app installed to open ${f.name}")
                                }
                            }
                        },
                        onShareFileLinks = { path, name, mime ->
                            val f = File(path)
                            if (!f.exists()) {
                                vm.postBanner("File is not available on disk.")
                            } else {
                                shareLinkTitle = name
                                shareLinkLoading = true
                                shareLinkResult = null
                                scope.launch {
                                    shareLinkResult = vm.shareFileDualLinks(f, name, mime ?: "application/octet-stream", includePublic = true)
                                    shareLinkLoading = false
                                }
                            }
                        },
                        onStopLiveLocation = {
                            vm.stopLocationSharing()
                            context.stopService(Intent(context, LocationSharingService::class.java))
                        },
                        onOpenMapLocation = { lat, lon ->
                            if (lat != 0.0 || lon != 0.0) {
                                onOpenLocation("$targetId?lat=$lat&lon=$lon")
                            } else {
                                onOpenLocation(targetId)
                            }
                        },
                        onRetryDownload = {
                            vm.retryMediaDownload(msg.messageId, targetId, msg.mediaPath)
                        },
                        onPauseResumeTransfer = { ft ->
                            if (ft.status == "PAUSED") vm.resumeTransfer(ft.transferId)
                            else vm.pauseTransfer(ft.transferId)
                        },
                        onStopTransfer = { tid ->
                            vm.cancelTransfer(tid)
                        },
                        onDeleteTransferMsg = {
                            if (msg.isIncoming) vm.deleteMessageForMe(msg.messageId)
                            else vm.deleteMessageForEveryone(msg.messageId, if (isGroup) null else targetId)
                        },
                        onOpenVideoStream = {
                            onOpenTempVideo(targetId)
                        },
                        onClick = {
                            if (msg.msgType == MessageType.LOCATION.name) {
                                val locJson = runCatching { JSONObject(msg.body) }.getOrNull()
                                val lat = locJson?.optDouble("lat") ?: 0.0
                                val lon = locJson?.optDouble("lon") ?: 0.0
                                if (lat != 0.0 || lon != 0.0) {
                                    onOpenLocation("$targetId?lat=$lat&lon=$lon")
                                } else {
                                    onOpenLocation(targetId)
                                }
                            } else {
                                selectedMessage = msg
                            }
                        }
                    )
                    }
                }
            }

            // Reply or Edit bar
            (replyTarget ?: editingTarget)?.let { target ->
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (editingTarget != null) "Editing: ${target.body}" else "Replying to: ${target.body}",
                            maxLines = 1,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { replyTarget = null; editingTarget = null }) {
                            Icon(Icons.Default.Close, "Cancel", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            if (showEmojiDrawer) {
                val emojis = listOf("👍", "❤️", "😂", "🔥", "🎉", "🙏", "🚀", "✅", "👀", "⚡", "🛡️", "📡")
                val stickers = listOf(
                    "[STICKER:PULSE_WAVE]" to "👋 Pulse Wave",
                    "[STICKER:P2P_LOCKED]" to "🔒 P2P Locked",
                    "[GIF:HIGH_FIVE]" to "🙌 High Five",
                    "[GIF:CELEBRATE]" to "🎉 Celebrate",
                    "[STICKER:ROCKET]" to "🚀 Launch",
                    "[STICKER:FIRE]" to "🔥 Fire"
                )
                Surface(color = tokens.surfaceCard, tonalElevation = 2.dp) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(emojis) { e ->
                                TextButton(onClick = { draft += e }) { Text(e, fontSize = 20.sp) }
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(stickers) { (code, label) ->
                                AssistChip(
                                    onClick = {
                                        val mType = if (code.startsWith("[GIF")) MessageType.GIF else MessageType.STICKER
                                        if (isGroup) vm.sendGroupMessage(targetId, code, mType)
                                        else vm.sendTypedMessage(targetId, code, mType)
                                        showEmojiDrawer = false
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            }

            // Voice Note Preview Bar (Listen before sending)
            pendingVoiceNote?.let { (audioFile, durSec) ->
                Surface(
                    color = PulseTheme.tokens.dockBackground,
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, PulseTheme.tokens.dockBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            modifier = Modifier.size(38.dp),
                            onClick = {
                                if (isPreviewPlaying) {
                                    runCatching { previewPlayer?.pause() }
                                    isPreviewPlaying = false
                                } else {
                                    runCatching {
                                        if (previewPlayer == null) {
                                            val mp = MediaPlayer().apply {
                                                setDataSource(audioFile.absolutePath)
                                                prepare()
                                                setOnCompletionListener {
                                                    isPreviewPlaying = false
                                                    previewProgressFrac = 0f
                                                    previewElapsedSec = 0
                                                }
                                            }
                                            previewPlayer = mp
                                        }
                                        previewPlayer?.start()
                                        isPreviewPlaying = true
                                    }.onFailure {
                                        runCatching { previewPlayer?.release() }
                                        previewPlayer = null
                                        isPreviewPlaying = false
                                        vm.postBanner("Unable to play voice preview.")
                                    }
                                }
                            }
                        ) {
                            Icon(
                                if (isPreviewPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                                contentDescription = if (isPreviewPlaying) "Pause" else "Play",
                                tint = NeonCyan,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Voice Note Preview (${durSec}s)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = PulseTheme.tokens.textPrimary
                            )
                            LinearProgressIndicator(
                                progress = { previewProgressFrac },
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                                color = NeonCyan,
                                trackColor = PulseTheme.tokens.dockBorder
                            )
                            Text(
                                if (isPreviewPlaying) "${previewElapsedSec}s / ${durSec}s" else "${durSec}s • Tap play to preview",
                                style = MaterialTheme.typography.labelSmall,
                                color = PulseTheme.tokens.textMuted
                            )
                        }
                        IconButton(
                            modifier = Modifier.size(36.dp),
                            onClick = {
                                runCatching { previewPlayer?.stop(); previewPlayer?.release() }
                                previewPlayer = null
                                isPreviewPlaying = false
                                runCatching { audioFile.delete() }
                                pendingVoiceNote = null
                            }
                        ) {
                            Icon(Icons.Default.DeleteOutline, "Discard", tint = NeonRose, modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            modifier = Modifier.size(38.dp),
                            onClick = {
                                runCatching { previewPlayer?.stop(); previewPlayer?.release() }
                                previewPlayer = null
                                isPreviewPlaying = false
                                val noteToSend = pendingVoiceNote
                                pendingVoiceNote = null
                                noteToSend?.let { (f, d) ->
                                    if (isGroup) vm.sendGroupFile(targetId, f, "audio/m4a")
                                    else vm.sendVoiceNote(targetId, f, d)
                                }
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, "Send Voice Note", tint = Color(0xFF10B981), modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val imeBottomDp = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
            val composerBottomPadding = if (imeBottomDp > 0.dp) 0.dp else navBottom
            val isFriendApproved = isGroup || contact?.pairingStatus == PairingStatus.APPROVED.name

            if (!isFriendApproved && contact != null) {
                Surface(
                    color = PulseTheme.tokens.dockBackground,
                    border = androidx.compose.foundation.BorderStroke(1.dp, PulseTheme.tokens.dockBorder),
                    modifier = Modifier.fillMaxWidth().padding(bottom = composerBottomPadding)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                when (contact.pairingStatus) {
                                    PairingStatus.PENDING_INCOMING.name, PairingStatus.PENDING.name -> "Friend Request Received"
                                    PairingStatus.PENDING_OUTBOUND.name -> "Friend Request Sent"
                                    else -> "Friendship Required"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                when (contact.pairingStatus) {
                                    PairingStatus.PENDING_INCOMING.name, PairingStatus.PENDING.name -> "Accept to start chatting & sharing files."
                                    PairingStatus.PENDING_OUTBOUND.name -> "Waiting for ${contact.displayName} to accept."
                                    else -> "Send a Friend Request to reconnect & chat."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = PulseTheme.tokens.textSecondary
                            )
                        }
                        when (contact.pairingStatus) {
                            PairingStatus.PENDING_INCOMING.name, PairingStatus.PENDING.name -> {
                                Button(onClick = { vm.approvePeer(contact.peerId) }) {
                                    Text("Accept", maxLines = 1, softWrap = false)
                                }
                            }
                            else -> {
                                Button(onClick = {
                                    vm.sendFriendRequestToNearbyPeer(contact.peerId, contact.displayName, contact.username)
                                    vm.postBanner("Friend request sent!")
                                }) {
                                    Text("Send Request", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            } else {
            // Composer bar - sleek 48dp pill-shaped frosted dark glass container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .padding(bottom = composerBottomPadding)
            ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = if (tokens.isDark) Color(0xCC101726) else tokens.surfaceCard,
                border = androidx.compose.foundation.BorderStroke(
                    0.8.dp,
                    if (tokens.isDark) Color(0x28FFFFFF) else tokens.borderGlass
                ),
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        modifier = Modifier.size(36.dp),
                        onClick = { showEmojiDrawer = !showEmojiDrawer }
                    ) {
                        Icon(Icons.Default.EmojiEmotions, "Emojis & Stickers", modifier = Modifier.size(20.dp), tint = NeonCyan)
                    }
                    var attachMenuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(
                            modifier = Modifier.size(36.dp),
                            onClick = { attachMenuOpen = true }
                        ) {
                            Icon(
                                Icons.Default.AddCircleOutline,
                                "Attach Media or Location",
                                modifier = Modifier.size(20.dp),
                                tint = if (tokens.isDark) NeonCyan else Color(0xFF0284C7)
                            )
                        }
                        DropdownMenu(expanded = attachMenuOpen, onDismissRequest = { attachMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Photos & Videos") },
                                leadingIcon = { Icon(Icons.Default.PhotoLibrary, null, tint = Color(0xFFE879F9)) },
                                onClick = {
                                    attachMenuOpen = false
                                    filePicker.launch(arrayOf("image/*", "video/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Documents & Files") },
                                leadingIcon = { Icon(Icons.Default.AttachFile, null, tint = Color(0xFF38BDF8)) },
                                onClick = {
                                    attachMenuOpen = false
                                    filePicker.launch(arrayOf("*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Audio & Music") },
                                leadingIcon = { Icon(Icons.Default.AudioFile, null, tint = Color(0xFFFB923C)) },
                                onClick = {
                                    attachMenuOpen = false
                                    filePicker.launch(arrayOf("audio/*"))
                                }
                            )
                            if (!isGroup) {
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Send Current Location (Pin)") },
                                    leadingIcon = { Icon(Icons.Default.PinDrop, null, tint = Color(0xFF10B981)) },
                                    onClick = {
                                        attachMenuOpen = false
                                        val okFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                        val okCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                        if (okFine || okCoarse) {
                                            vm.sendCurrentLocation(targetId)
                                        } else {
                                            liveLocPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Share Live Location (Real-Time)") },
                                    leadingIcon = { Icon(Icons.Default.MyLocation, null, tint = Color(0xFF38BDF8)) },
                                    onClick = {
                                        attachMenuOpen = false
                                        val okFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                        val okCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                        if (okFine || okCoarse) {
                                            runCatching { ContextCompat.startForegroundService(context, Intent(context, LocationSharingService::class.java)) }
                                            vm.startLiveLocationInChat(targetId)
                                        } else {
                                            liveLocPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Video Stream") },
                                    leadingIcon = { Icon(Icons.Default.OndemandVideo, null, tint = Color(0xFFF43F5E)) },
                                    onClick = {
                                        attachMenuOpen = false
                                        onOpenTempVideo(targetId)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Share Screen") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ScreenShare, null, tint = Color(0xFFA855F7)) },
                                    onClick = {
                                        attachMenuOpen = false
                                        onStartScreenShare(targetId, title)
                                    }
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 34.dp, max = 96.dp)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = if (recording) "Recording voice note..." else "Message...",
                                color = tokens.textMuted,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        androidx.compose.foundation.text.BasicTextField(
                            value = draft,
                            onValueChange = {
                                draft = it
                                if (!isGroup && it.isNotEmpty()) vm.setTyping(targetId, true)
                            },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = tokens.textPrimary),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(if (tokens.isDark) NeonCyan else Color(0xFF0284C7)),
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (draft.isNotBlank() && !recording) {
                        IconButton(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(CyanBright, VioletAccent))),
                            onClick = {
                                val text = draft.trim()
                                if (text.isBlank()) return@IconButton
                                val edit = editingTarget
                                if (edit != null) {
                                    vm.editMessage(edit.messageId, if (isGroup) null else targetId, text)
                                    editingTarget = null
                                } else if (isGroup) {
                                    vm.sendGroupMessage(targetId, text)
                                } else {
                                    vm.sendText(targetId, text, replyTarget?.messageId, replyTarget?.body)
                                    vm.setTyping(targetId, false)
                                    replyTarget = null
                                }
                                draft = ""
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                    } else {
                        IconButton(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    if (recording) NeonRose.copy(alpha = 0.22f)
                                    else (if (tokens.isDark) NeonCyan else Color(0xFF0284C7)).copy(alpha = 0.14f)
                                ),
                            onClick = {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                    audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else if (!recording) {
                                    val out = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
                                    var rec: MediaRecorder? = null
                                    runCatching {
                                        rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                            MediaRecorder(context)
                                        } else {
                                            @Suppress("DEPRECATION")
                                            MediaRecorder()
                                        }
                                        rec?.apply {
                                            setAudioSource(MediaRecorder.AudioSource.MIC)
                                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                                            setOutputFile(out.absolutePath)
                                            prepare()
                                            start()
                                        }
                                        mediaRecorder = rec
                                        recordedAudioFile = out
                                        recordingStartedAtMs = System.currentTimeMillis()
                                        recording = true
                                    }.onFailure {
                                        runCatching { rec?.release() }
                                        mediaRecorder = null
                                        recording = false
                                        vm.postBanner("Microphone unavailable for recording.")
                                    }
                                } else {
                                    runCatching { mediaRecorder?.stop() }
                                    runCatching { mediaRecorder?.release() }
                                    mediaRecorder = null
                                    recording = false
                                    val elapsedSec = (((System.currentTimeMillis() - recordingStartedAtMs).coerceAtLeast(1000L)) / 1000L).toInt()
                                    recordedAudioFile?.let { file ->
                                        if (file.exists() && file.length() > 0) {
                                            pendingVoiceNote = Pair(file, elapsedSec)
                                        }
                                    }
                                }
                            }
                        ) {
                            Icon(
                                if (recording) Icons.Default.StopCircle else Icons.Default.Mic,
                                "Voice Note",
                                modifier = Modifier.size(20.dp),
                                tint = if (recording) NeonRose else if (tokens.isDark) NeonCyan else Color(0xFF0284C7)
                            )
                        }
                    }
                }
            }
            }
            }
        }
    }

    // Message Action Bottom/Dialog Menu
    selectedMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { selectedMessage = null },
            title = { Text("Message Options") },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("👍", "❤️", "😂", "🔥", "🎉").forEach { em ->
                            TextButton(onClick = {
                                vm.reactToMessage(msg.messageId, if (isGroup) null else targetId, em)
                                selectedMessage = null
                            }) { Text(em) }
                        }
                    }
                    ListItem(
                        headlineContent = { Text("Reply") },
                        leadingContent = { Icon(Icons.Default.Reply, null) },
                        modifier = Modifier.clickable { replyTarget = msg; selectedMessage = null }
                    )
                    ListItem(
                        headlineContent = { Text("Copy Text") },
                        leadingContent = { Icon(Icons.Default.ContentCopy, null) },
                        modifier = Modifier.clickable {
                            clipboard.setText(AnnotatedString(msg.body))
                            selectedMessage = null
                        }
                    )
                    ListItem(
                        headlineContent = { Text("Forward") },
                        leadingContent = { Icon(Icons.Default.Forward, null) },
                        modifier = Modifier.clickable {
                            forwardTargetMessage = msg
                            selectedMessage = null
                        }
                    )
                    ListItem(
                        headlineContent = { Text(if (msg.isPinned) "Unpin" else "Pin Message") },
                        leadingContent = { Icon(Icons.Default.PushPin, null) },
                        modifier = Modifier.clickable {
                            vm.togglePinMessage(msg.messageId)
                            selectedMessage = null
                        }
                    )
                    if (!msg.isIncoming && !msg.isDeleted) {
                        ListItem(
                            headlineContent = { Text("Edit") },
                            leadingContent = { Icon(Icons.Default.Edit, null) },
                            modifier = Modifier.clickable {
                                editingTarget = msg
                                draft = msg.body
                                selectedMessage = null
                            }
                        )
                    }
                    ListItem(
                        headlineContent = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        leadingContent = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                        modifier = Modifier.clickable {
                            messageToDelete = msg
                            selectedMessage = null
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedMessage = null }) { Text("Close") }
            }
        )
    }

    messageToDelete?.let { delMsg ->
        AlertDialog(
            onDismissRequest = { messageToDelete = null },
            icon = { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete message?") },
            text = {
                Text(
                    if (!delMsg.isIncoming && !delMsg.isDeleted)
                        "You can delete this message for everyone or delete it only for yourself."
                    else
                        "Delete this message from your chat history?"
                )
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!delMsg.isIncoming && !delMsg.isDeleted) {
                        Button(
                            onClick = {
                                vm.deleteMessageForEveryone(delMsg.messageId, if (isGroup) null else targetId)
                                messageToDelete = null
                                vm.postBanner("Deleted for everyone")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Delete for Everyone")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            vm.deleteMessageForMe(delMsg.messageId)
                            messageToDelete = null
                            vm.postBanner("Deleted for you")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Delete for Me")
                    }
                    TextButton(
                        onClick = { messageToDelete = null },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel")
                    }
                }
            },
            dismissButton = {}
        )
    }

    forwardTargetMessage?.let { fwd ->
        AlertDialog(
            onDismissRequest = { forwardTargetMessage = null },
            title = { Text("Forward Message To") },
            text = {
                Column {
                    contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }.forEach { c ->
                        ListItem(
                            headlineContent = { Text(c.displayName) },
                            modifier = Modifier.clickable {
                                vm.sendText(c.peerId, "[Forwarded] ${fwd.body}")
                                forwardTargetMessage = null
                                vm.postBanner("Forwarded to ${c.displayName}")
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { forwardTargetMessage = null }) { Text("Cancel") }
            }
        )
    }

    previewImagePath?.let { imgPath ->
        Dialog(onDismissRequest = { previewImagePath = null }) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(model = File(imgPath), contentDescription = "Image", modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp))
                    TextButton(onClick = { previewImagePath = null }) { Text("Close") }
                }
            }
        }
    }

    shareLinkTitle?.let { fTitle ->
        DualShareLinksDialog(
            fileName = fTitle,
            loading = shareLinkLoading,
            links = shareLinkResult,
            onDismiss = {
                shareLinkTitle = null
                shareLinkResult = null
            }
        )
    }

    if (showDeleteChatDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteChatDialog = false },
            title = { Text("Delete Chat?") },
            text = { Text("Delete all messages and media in this chat from this device?") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteChatDialog = false
                        vm.deleteChat(targetId, isGroup)
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4D6D))
                ) { Text("Delete", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteChatDialog = false }) { Text("Cancel") }
            }
        )
    }
    if (showGroupSettingsDialog && isGroup && group != null) {
        var gName by remember(group.groupId, group.name) { mutableStateOf(group.name) }
        var gDesc by remember(group.groupId, group.description) { mutableStateOf(group.description) }
        val initialMembers = remember(group.memberPeerIdsJson) {
            runCatching {
                val arr = org.json.JSONArray(group.memberPeerIdsJson)
                (0 until arr.length()).map { arr.getString(it) }.toSet()
            }.getOrDefault(emptySet())
        }
        val selectedMembers = remember(group.groupId, initialMembers) {
            mutableStateListOf<String>().apply { addAll(initialMembers) }
        }
        val approvedContacts = remember(contacts) {
            contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }
        }
        AlertDialog(
            onDismissRequest = { showGroupSettingsDialog = false },
            containerColor = tokens.surfaceCard,
            titleContentColor = tokens.textPrimary,
            textContentColor = tokens.textPrimary,
            title = { Text("Group Settings & E2EE", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = gName,
                        onValueChange = { gName = it },
                        label = { Text("Group Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = gDesc,
                        onValueChange = { gDesc = it },
                        label = { Text("Description") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = group.isPinned,
                            onClick = { vm.toggleGroupPin(group.groupId) },
                            label = { Text(if (group.isPinned) "Pinned" else "Pin Group") }
                        )
                        FilterChip(
                            selected = group.isMuted,
                            onClick = { vm.toggleGroupMute(group.groupId) },
                            label = { Text(if (group.isMuted) "Muted" else "Mute Alerts") }
                        )
                    }
                    Text("Members (${selectedMembers.size})", style = MaterialTheme.typography.labelMedium, color = tokens.accentPrimary)
                    approvedContacts.forEach { c ->
                        val isIn = selectedMembers.contains(c.peerId)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (isIn) selectedMembers.remove(c.peerId) else selectedMembers.add(c.peerId)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isIn,
                                onCheckedChange = { checked ->
                                    if (checked) {
                                        if (!selectedMembers.contains(c.peerId)) selectedMembers.add(c.peerId)
                                    } else {
                                        selectedMembers.remove(c.peerId)
                                    }
                                }
                            )
                            Text(c.displayName, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(
                        onClick = {
                            vm.leaveGroup(group.groupId)
                            showGroupSettingsDialog = false
                            onBack()
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, null, tint = NeonRose, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Leave Group", color = NeonRose)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.updateGroupSettings(group.groupId, gName, gDesc, selectedMembers.toList())
                        showGroupSettingsDialog = false
                    }
                ) { Text("Save & Sync") }
            },
            dismissButton = {
                TextButton(onClick = { showGroupSettingsDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPeerProfileDialog && contact != null) {
        PeerProfileDialog(
            contact = contact,
            onDismiss = { showPeerProfileDialog = false },
            onStartAudioCall = {
                showPeerProfileDialog = false
                onStartAudioCall(targetId, title)
            },
            onStartVideoCall = {
                showPeerProfileDialog = false
                onStartVideoCall(targetId, title)
            },
            onStartScreenShare = {
                showPeerProfileDialog = false
                onStartScreenShare(targetId, title)
            }
        )
    }
}

@Composable
private fun ChatBubbleItem(
    msg: MessageEntity,
    activeTransfer: com.sharyar.pulseshare.data.local.FileTransferEntity? = null,
    isPlayingAudio: Boolean,
    audioProgress: Float,
    audioElapsedSec: Int,
    audioTotalSec: Int,
    onToggleVoicePlay: (String) -> Unit,
    onOpenMedia: (String, String?) -> Unit,
    onShareFileLinks: (String, String, String?) -> Unit,
    onStopLiveLocation: () -> Unit,
    onOpenMapLocation: (Double, Double) -> Unit,
    onRetryDownload: () -> Unit = {},
    onPauseResumeTransfer: (FileTransferEntity) -> Unit = {},
    onStopTransfer: (String) -> Unit = {},
    onDeleteTransferMsg: () -> Unit = {},
    onOpenVideoStream: () -> Unit = {},
    onClick: () -> Unit
) {
    val align = if (msg.isIncoming) Alignment.Start else Alignment.End
    val isDark = PulseTheme.tokens.isDark
    val outBrush = androidx.compose.ui.graphics.Brush.linearGradient(
        listOf(Color(0xFF00D2FF), Color(0xFF6366F1))
    )
    val inBg = if (isDark) Color(0xFF141C2B) else Color(0xFFFFFFFF)
    val borderStroke = if (msg.isIncoming) {
        androidx.compose.foundation.BorderStroke(0.9.dp, PulseTheme.tokens.borderSubtle)
    } else {
        androidx.compose.foundation.BorderStroke(0.8.dp, Color(0x40FFFFFF))
    }
    val contentCol = if (msg.isIncoming) {
        PulseTheme.tokens.textPrimary
    } else {
        Color.White
    }
    val timeStr = remember(msg.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestampMs))
    }
    val reactions = remember(msg.reactionsJson) {
        runCatching {
            val obj = JSONObject(msg.reactionsJson)
            obj.keys().asSequence().map { obj.getString(it) }.toList()
        }.getOrDefault(emptyList())
    }

    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (msg.isIncoming) inBg else Color.Transparent,
            contentColor = contentCol,
            border = borderStroke,
            modifier = Modifier
                .widthIn(max = 310.dp)
                .then(
                    if (!msg.isIncoming) Modifier.background(outBrush, RoundedCornerShape(18.dp))
                    else Modifier
                )
                .clickable(onClick = onClick)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (msg.isIncoming) {
                    Text(msg.senderName, style = MaterialTheme.typography.labelMedium, color = NeonCyan, fontWeight = FontWeight.Bold)
                }
                msg.replyPreview?.let { rp ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        Text(rp, maxLines = 1, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(6.dp))
                    }
                }
                val mPath = msg.mediaPath
                if (msg.isDeleted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Icon(
                            Icons.Default.Block,
                            contentDescription = null,
                            tint = PulseTheme.tokens.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            if (msg.isIncoming) "This message was deleted" else "You deleted this message",
                            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                            color = PulseTheme.tokens.textMuted
                        )
                    }
                } else if (activeTransfer != null && (activeTransfer.status == "TRANSFERRING" || activeTransfer.status == "PENDING" || activeTransfer.status == "PAUSED" || (msg.status == "RECEIVING" && activeTransfer.status != "COMPLETED"))) {
                    val isPending = activeTransfer.status == "PENDING"
                    val isPaused = activeTransfer.status == "PAUSED"
                    val progress = if (activeTransfer.totalBytes > 0) {
                        (activeTransfer.transferredBytes.toFloat() / activeTransfer.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val mbSent = String.format(Locale.US, "%.1f", activeTransfer.transferredBytes / (1024.0 * 1024.0))
                    val mbTotal = String.format(Locale.US, "%.1f", activeTransfer.totalBytes / (1024.0 * 1024.0))
                    val speedMb = String.format(Locale.US, "%.1f", activeTransfer.speedBytesPerSec / (1024.0 * 1024.0))
                    val isVideoTransfer = msg.msgType == "VIDEO" || activeTransfer.mimeType.startsWith("video/", ignoreCase = true)
                    val vidAnim = rememberInfiniteTransition(label = "vidSendPulse")
                    val vidPulse by vidAnim.animateFloat(
                        initialValue = 0.88f,
                        targetValue = 1.12f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(750),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "vidPulse"
                    )
                    Column(
                        modifier = Modifier
                            .widthIn(min = 200.dp, max = 280.dp)
                            .padding(4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isVideoTransfer) NeonCyan.copy(alpha = 0.18f)
                                        else Color.Transparent
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when {
                                        isVideoTransfer -> Icons.Default.Videocam
                                        isPending -> Icons.Default.HourglassTop
                                        msg.isIncoming -> Icons.Default.Download
                                        else -> Icons.Default.Upload
                                    },
                                    contentDescription = null,
                                    tint = if (isDark) NeonCyan else Color(0xFF0284C7),
                                    modifier = Modifier.size(if (isVideoTransfer) (22.dp * vidPulse) else 24.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    if (isVideoTransfer && !msg.isIncoming) "Sending Video • ${msg.body.ifBlank { activeTransfer.fileName }}"
                                    else msg.body.ifBlank { activeTransfer.fileName },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    if (isPaused) "⏸ Paused ($mbSent / $mbTotal MB)"
                                    else if (isPending) "⏳ In Queue • Waiting for previous file..."
                                    else if (msg.isIncoming) "Receiving $mbSent of $mbTotal MB • $speedMb MB/s"
                                    else "Sending $mbSent of $mbTotal MB • $speedMb MB/s",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PulseTheme.tokens.textMuted
                                )
                            }
                        }
                        if (isPending) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = (if (isDark) NeonCyan else Color(0xFF0284C7)).copy(alpha = 0.6f),
                                trackColor = if (isDark) Color(0x2238BDF8) else Color(0x220284C7)
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = if (isDark) NeonCyan else Color(0xFF0284C7),
                                trackColor = if (isDark) Color(0x3338BDF8) else Color(0x330284C7)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = { onPauseResumeTransfer(activeTransfer) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Icon(
                                    if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = if (isPaused) "Resume" else "Pause",
                                    modifier = Modifier.size(14.dp),
                                    tint = contentCol
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(if (isPaused) "Resume" else "Pause", style = MaterialTheme.typography.labelSmall, color = contentCol)
                            }
                            TextButton(
                                onClick = { onStopTransfer(activeTransfer.transferId) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop", modifier = Modifier.size(14.dp), tint = NeonRose)
                                Spacer(Modifier.width(3.dp))
                                Text("Stop", style = MaterialTheme.typography.labelSmall, color = NeonRose)
                            }
                            TextButton(
                                onClick = {
                                    onStopTransfer(activeTransfer.transferId)
                                    onDeleteTransferMsg()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", modifier = Modifier.size(14.dp), tint = NeonRose)
                                Spacer(Modifier.width(3.dp))
                                Text("Delete", style = MaterialTheme.typography.labelSmall, color = NeonRose)
                            }
                        }
                    }
                } else when {
                    msg.msgType == MessageType.VOICE.name || msg.msgType == MessageType.AUDIO.name -> {
                        if (!mPath.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                IconButton(
                                    onClick = { onToggleVoicePlay(mPath) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        if (isPlayingAudio) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                                        contentDescription = if (isPlayingAudio) "Pause" else "Play",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    val cleanAudioTitle = remember(msg.body) {
                                        msg.body.replace(Regex("^\\d{13}_"), "").ifBlank { "Voice Note" }
                                    }
                                    val realAudioBytes = remember(msg.mediaPath, msg.mediaSizeBytes) {
                                        if (msg.mediaSizeBytes > 0L) msg.mediaSizeBytes
                                        else msg.mediaPath?.let { File(it).takeIf { f -> f.exists() }?.length() } ?: 0L
                                    }
                                    val audioSizeLabel = remember(realAudioBytes) {
                                        when {
                                            realAudioBytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", realAudioBytes / (1024.0 * 1024.0))
                                            realAudioBytes >= 1024 -> "${realAudioBytes / 1024} KB"
                                            realAudioBytes > 0L -> "$realAudioBytes B"
                                            else -> ""
                                        }
                                    }
                                    Text(cleanAudioTitle, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                    LinearProgressIndicator(
                                        progress = { if (isPlayingAudio) audioProgress else 0f },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(
                                        if (isPlayingAudio) "${audioElapsedSec}s / ${audioTotalSec}s"
                                        else if (audioSizeLabel.isNotBlank()) "$audioSizeLabel • Tap play"
                                        else "Voice Note • Tap play",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            Text(msg.body, style = MaterialTheme.typography.bodyLarge)
                        }
                    }

                    msg.msgType == MessageType.LOCATION.name -> {
                        val locJson = remember(msg.body) { runCatching { JSONObject(msg.body) }.getOrNull() }
                        val active = locJson?.optBoolean("active", false) == true
                        val hasCoords = locJson != null && locJson.has("lat") && locJson.has("lon")
                        val lat = locJson?.optDouble("lat") ?: 0.0
                        val lon = locJson?.optDouble("lon") ?: 0.0
                        val acc = locJson?.optDouble("acc", 0.0)?.toInt() ?: 0
                        val updatedTs = locJson?.optLong("updatedAtMs", msg.timestampMs) ?: msg.timestampMs
                        val updatedStr = remember(updatedTs) {
                            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(updatedTs))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    Icons.Default.LocationOn,
                                    null,
                                    tint = if (active) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    if (active) "LIVE Location Sharing" else "Live Location Stopped",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (hasCoords) {
                                Text(
                                    "Lat: ${"%.5f".format(lat)}, Lon: ${"%.5f".format(lon)} (±${acc}m)\nUpdated $updatedStr",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else if (active) {
                                Text("Tap Open Map to view live location", style = MaterialTheme.typography.bodySmall)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { onOpenMapLocation(lat, lon) }) {
                                    Text("Open Map")
                                }
                                if (!msg.isIncoming && active) {
                                    Button(
                                        onClick = onStopLiveLocation,
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                    ) {
                                        Text("Stop Live")
                                    }
                                }
                            }
                        }
                    }

                    !mPath.isNullOrBlank() -> {
                        val context = LocalContext.current
                        val file = remember(mPath) { resolveFileWithFallbacks(context, mPath, if (msg.isIncoming) msg.senderName else null) }
                        val exists = file.exists() && file.length() > 0
                        val isImage = msg.msgType == MessageType.IMAGE.name
                        val isVideo = msg.msgType == MessageType.VIDEO.name
                        val isRemoteOrUri = mPath.startsWith("http://") || mPath.startsWith("https://") || mPath.startsWith("content://")
                        val canDisplayImage = exists || isRemoteOrUri
                        val videoThumbnail = remember(file.absolutePath, exists) {
                            if (exists && isVideo) {
                                runCatching {
                                    val retriever = android.media.MediaMetadataRetriever()
                                    retriever.setDataSource(file.absolutePath)
                                    val bmp = retriever.getFrameAtTime(1000000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                        ?: retriever.frameAtTime
                                    retriever.release()
                                    bmp?.asImageBitmap()
                                }.getOrNull()
                            } else null
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    if (isImage && !canDisplayImage) {
                                        onRetryDownload()
                                    } else {
                                        onOpenMedia(if (isRemoteOrUri) mPath else file.absolutePath, msg.mediaMime)
                                    }
                                }
                        ) {
                            if (isImage) {
                                if (canDisplayImage) {
                                    AsyncImage(
                                        model = if (isRemoteOrUri) mPath else file,
                                        contentDescription = msg.body,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .widthIn(min = 160.dp, max = 280.dp)
                                            .heightIn(min = 140.dp, max = 260.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                    )
                                } else {
                                    Surface(
                                        color = if (isDark) Color(0xFF0F172A) else Color(0xFFF1F5F9),
                                        shape = RoundedCornerShape(14.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, if (isDark) Color(0x3338BDF8) else Color(0x330284C7)),
                                        modifier = Modifier.widthIn(min = 180.dp, max = 260.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                Icons.Default.Image,
                                                null,
                                                tint = if (isDark) NeonCyan else Color(0xFF0284C7),
                                                modifier = Modifier.size(36.dp)
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                msg.body.takeIf { it.isNotBlank() } ?: mPath.substringAfterLast('/'),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = PulseTheme.tokens.textPrimary
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                "Image downloading or missing",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = PulseTheme.tokens.textMuted
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            OutlinedButton(
                                                onClick = onRetryDownload,
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(14.dp), tint = if (isDark) NeonCyan else Color(0xFF0284C7))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Retry Download", style = MaterialTheme.typography.labelSmall, color = if (isDark) NeonCyan else Color(0xFF0284C7))
                                            }
                                        }
                                    }
                                }
                            } else if (isVideo) {
                                Box(
                                    modifier = Modifier
                                        .widthIn(min = 180.dp, max = 260.dp)
                                        .height(160.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFF0F172A)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (videoThumbnail != null) {
                                        androidx.compose.foundation.Image(
                                            bitmap = videoThumbnail,
                                            contentDescription = msg.body,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else if (exists) {
                                        AsyncImage(
                                            model = file,
                                            contentDescription = msg.body,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.35f))
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(46.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Play Video", tint = Color.White, modifier = Modifier.size(28.dp))
                                        }
                                    }
                                    val realVidBytes = remember(msg.mediaPath, msg.mediaSizeBytes) {
                                        if (msg.mediaSizeBytes > 0L) msg.mediaSizeBytes
                                        else msg.mediaPath?.let { File(it).takeIf { f -> f.exists() }?.length() } ?: 0L
                                    }
                                    val sizeLabel2 = remember(realVidBytes) {
                                        when {
                                            realVidBytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", realVidBytes / (1024.0 * 1024.0))
                                            realVidBytes >= 1024 -> "${realVidBytes / 1024} KB"
                                            realVidBytes > 0L -> "$realVidBytes B"
                                            else -> ""
                                        }
                                    }
                                    if (sizeLabel2.isNotBlank()) {
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.65f),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                                        ) {
                                            Text(sizeLabel2, style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        val cleanDocTitle = remember(msg.body) {
                                            msg.body.replace(Regex("^\\d{13}_"), "").ifBlank { "Document" }
                                        }
                                        val realDocBytes = remember(msg.mediaPath, msg.mediaSizeBytes) {
                                            if (msg.mediaSizeBytes > 0L) msg.mediaSizeBytes
                                            else msg.mediaPath?.let { File(it).takeIf { f -> f.exists() }?.length() } ?: 0L
                                        }
                                        val docSizeLabel = remember(realDocBytes) {
                                            when {
                                                realDocBytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", realDocBytes / (1024.0 * 1024.0))
                                                realDocBytes >= 1024 -> "${realDocBytes / 1024} KB"
                                                realDocBytes > 0L -> "$realDocBytes B"
                                                else -> "--"
                                            }
                                        }
                                        Text(
                                            cleanDocTitle,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            docSizeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        val stickerMatch = when {
                            msg.body.startsWith("[STICKER:") -> when (msg.body) {
                                "[STICKER:PULSE_WAVE]" -> "👋" to "Pulse Wave"
                                "[STICKER:P2P_LOCKED]" -> "🔒" to "P2P Encrypted"
                                "[STICKER:ROCKET]" -> "🚀" to "Launch"
                                "[STICKER:FIRE]" -> "🔥" to "Fire"
                                else -> "✨" to msg.body.removePrefix("[STICKER:").removeSuffix("]")
                            }
                            msg.body.startsWith("[GIF:") -> when (msg.body) {
                                "[GIF:HIGH_FIVE]" -> "🙌" to "GIF • High Five"
                                "[GIF:CELEBRATE]" -> "🎉" to "GIF • Celebrate"
                                else -> "🎞️" to "GIF • ${msg.body.removePrefix("[GIF:").removeSuffix("]")}"
                            }
                            else -> null
                        }
                        if (msg.body.startsWith("[VIDEO_STREAM:")) {
                            val streamTitle = msg.body.substringAfter("] ").ifBlank { "Video Stream" }
                            Surface(
                                onClick = onOpenVideoStream,
                                shape = RoundedCornerShape(14.dp),
                                color = if (msg.isIncoming) PulseTheme.tokens.surfaceElevated else Color.White.copy(alpha = 0.16f),
                                border = androidx.compose.foundation.BorderStroke(0.8.dp, NeonCyan.copy(alpha = 0.55f)),
                                modifier = Modifier.widthIn(min = 180.dp, max = 250.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.size(36.dp).clip(CircleShape).background(NeonCyan.copy(alpha = 0.22f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.OndemandVideo, null, tint = if (msg.isIncoming) NeonCyan else Color.White, modifier = Modifier.size(20.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(streamTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("Tap to watch Video Stream", style = MaterialTheme.typography.labelSmall, color = if (msg.isIncoming) PulseTheme.tokens.accentPrimary else Color.White.copy(alpha = 0.85f))
                                    }
                                }
                            }
                        } else if (stickerMatch != null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(stickerMatch.first, fontSize = 48.sp)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    stickerMatch.second,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (msg.isIncoming) PulseTheme.tokens.accentPrimary else Color.White.copy(alpha = 0.92f)
                                )
                            }
                        } else {
                            Text(msg.body, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                val metaColor = if (msg.isIncoming) PulseTheme.tokens.textMuted else Color.White.copy(alpha = 0.85f)
                Row(
                    modifier = Modifier.align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (msg.isEdited) {
                        Text("edited", style = MaterialTheme.typography.labelSmall, color = metaColor)
                    }
                    Text(timeStr, style = MaterialTheme.typography.labelSmall, color = metaColor)
                    if (!msg.isIncoming) {
                        val targetColor = when (msg.status) {
                            "READ" -> Color(0xFFA7F3D0)
                            "DELIVERED" -> Color.White
                            "FAILED" -> NeonRose
                            else -> Color.White.copy(alpha = 0.78f)
                        }
                        val tickColor by androidx.compose.animation.animateColorAsState(
                            targetValue = targetColor,
                            label = "tickColor"
                        )
                        val isSending = msg.status == "SENDING" || msg.status == "QUEUED" || msg.status == "PENDING"
                        val pulseInf = rememberInfiniteTransition(label = "sendingPulse")
                        val sendingAlpha by pulseInf.animateFloat(
                            initialValue = 0.35f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(650),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "sendingAlpha"
                        )
                        androidx.compose.animation.AnimatedContent(
                            targetState = msg.status,
                            label = "tickState"
                        ) { st ->
                            val icon = when (st) {
                                "READ", "DELIVERED" -> "✓✓"
                                "SENT" -> "✓"
                                "FAILED" -> "!"
                                else -> "•••"
                            }
                            Text(
                                text = icon,
                                style = MaterialTheme.typography.labelSmall,
                                color = tickColor.copy(alpha = if (isSending) sendingAlpha else 1f),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                if (reactions.isNotEmpty()) {
                    Text(reactions.joinToString(" "), modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
fun GroupsScreen(
    vm: PulseViewModel,
    onOpenGroupChat: (String) -> Unit
) {
    val groups by vm.groups.collectAsState()
    val contacts by vm.contacts.collectAsState()
    var showCreate by remember { mutableStateOf(false) }

    val tokens = PulseTheme.tokens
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
                Text("Group Chats", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Button(onClick = { showCreate = true }) {
                    Icon(Icons.Default.GroupAdd, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New Group")
                }
            }
        }
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {

        if (groups.isEmpty()) {
            EmptyStateCard(Icons.Default.Groups, "No groups yet", "Create an encrypted group chat with your paired contacts.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(groups, key = { it.groupId }) { g ->
                    val membersCount = runCatching { JSONArray(g.memberPeerIdsJson).length() }.getOrDefault(1)
                    Surface(
                        onClick = { onOpenGroupChat(g.groupId) },
                        shape = RoundedCornerShape(20.dp),
                        color = tokens.surfaceCard,
                        border = androidx.compose.foundation.BorderStroke(0.9.dp, tokens.borderGlass),
                        shadowElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Groups, null, tint = tokens.accentPrimary, modifier = Modifier.size(36.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(g.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                Text("${g.myRole} • $membersCount members", style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = tokens.textMuted)
                        }
                    }
                }
            }
        }
        }
    }

    if (showCreate) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        val selected = remember { mutableStateListOf<String>() }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Create Encrypted Group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Group Name") })
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") })
                    Text("Select Paired Friends:", style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name && !it.peerId.startsWith("web_") }.forEach { c ->
                            val checked = c.peerId in selected
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (checked) selected.remove(c.peerId) else selected.add(c.peerId)
                                    }
                            ) {
                                Checkbox(checked = checked, onCheckedChange = {
                                    if (it) selected.add(c.peerId) else selected.remove(c.peerId)
                                })
                                Text(c.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        vm.createGroup(name.trim(), desc.trim(), selected.toList())
                        showCreate = false
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) { Text("Cancel") }
            }
        )
    }
}
