package com.sharyar.pulseshare.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import com.sharyar.pulseshare.ui.components.PeerAvatar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.sharyar.pulseshare.domain.model.CallState
import com.sharyar.pulseshare.domain.model.CallType
import com.sharyar.pulseshare.domain.model.PairingStatus
import com.sharyar.pulseshare.service.CallForegroundService
import com.sharyar.pulseshare.service.LocationSharingService
import com.sharyar.pulseshare.ui.PulseViewModel
import com.sharyar.pulseshare.ui.components.EmptyStateCard
import com.sharyar.pulseshare.ui.theme.*
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.webrtc.SurfaceViewRenderer
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun CallsScreen(
    vm: PulseViewModel,
    onMinimize: () -> Unit = {}
) {
    val context = LocalContext.current
    val session by vm.callSession.collectAsState()
    val hotspotBitmap by vm.container.webRtcEngine.hotspotRemoteBitmap.collectAsState()
    val callLogs by vm.callLogs.collectAsState()
    val contacts by vm.contacts.collectAsState()

    val inCallScreenLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            vm.container.webRtcEngine.switchToScreenShareDuringCall(res.data!!)
        } else {
            vm.postBanner("Screen share permission cancelled.")
        }
    }

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val mediaPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            pendingAction?.invoke()
        } else {
            vm.postBanner("Microphone permission is required for calls.")
        }
        pendingAction = null
    }

    LaunchedEffect(session.state) {
        if (session.state == CallState.IDLE) {
            runCatching { context.stopService(Intent(context, CallForegroundService::class.java)) }
        }
    }

    if (session.state != CallState.IDLE) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF040812))
        ) {
            // Main video/screenshare viewport
            if (session.callType != CallType.AUDIO && !session.isScreenSharing) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        SurfaceViewRenderer(ctx).apply {
                            runCatching {
                                vm.container.webRtcEngine.ensureInitialized()
                                init(vm.container.webRtcEngine.eglBase.eglBaseContext, null)
                                tag = "ps_initialized"
                            }
                            runCatching {
                                setZOrderMediaOverlay(false)
                                setEnableHardwareScaler(true)
                                setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                            }
                            if (tag == "ps_initialized") {
                                runCatching { vm.container.webRtcEngine.bindRemoteRenderer(this) }
                            }
                        }
                    },
                    update = { renderer ->
                        if (renderer.tag == "ps_initialized") {
                            runCatching { vm.container.webRtcEngine.bindRemoteRenderer(renderer) }
                        }
                    },
                    onRelease = { renderer ->
                        runCatching { vm.container.webRtcEngine.unbindRemoteRenderer(renderer) }
                        if (renderer.tag == "ps_initialized") {
                            renderer.tag = null
                            runCatching { renderer.release() }
                        }
                    }
                )
                hotspotBitmap?.let { bmp ->
                    androidx.compose.foundation.Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Remote Video",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (session.state != CallState.CONNECTED) {
                    val pulseAnim = rememberInfiniteTransition(label = "videoConnPulse")
                    val ringScale by pulseAnim.animateFloat(
                        initialValue = 0.9f,
                        targetValue = 1.25f,
                        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                        label = "ringScale"
                    )
                    Column(
                        modifier = Modifier.fillMaxSize().background(Color(0xBB050811)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier
                                    .size((110 * ringScale).dp)
                                    .clip(CircleShape)
                                    .background(NeonCyan.copy(alpha = 0.14f))
                            )
                            PeerAvatar(session.peerName, true, sizeDp = 82, peerId = session.peerId)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(session.peerName, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                        Text("Connecting encrypted video...", style = MaterialTheme.typography.bodyMedium, color = NeonCyan)
                    }
                }
            } else if (session.callType == CallType.SCREEN_SHARE && session.isScreenSharing) {
                if (hotspotBitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = hotspotBitmap!!.asImageBitmap(),
                        contentDescription = "Screen Share",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .clip(CircleShape)
                                .background(Color(0x2600F2FE))
                                .border(2.dp, Color(0x6600F2FE), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ScreenShare,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(52.dp)
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "Broadcasting Screen to ${session.peerName}",
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Your phone screen is transmitting in real-time. You can minimize this window to show your apps.",
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                // Audio call representation with animated pulsing sonar rings
                val callPulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "callSonar")
                val ringScale by callPulse.animateFloat(
                    initialValue = 1f,
                    targetValue = 1.48f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = androidx.compose.animation.core.tween(1400),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Restart
                    ),
                    label = "ringScale"
                )
                val ringAlpha by callPulse.animateFloat(
                    initialValue = 0.55f,
                    targetValue = 0f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = androidx.compose.animation.core.tween(1400),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Restart
                    ),
                    label = "ringAlpha"
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .graphicsLayer {
                                    scaleX = ringScale
                                    scaleY = ringScale
                                    alpha = ringAlpha
                                }
                                .clip(CircleShape)
                                .border(2.dp, NeonCyan, CircleShape)
                        )
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .clip(CircleShape)
                                .background(Color(0x1A00F2FE))
                                .border(2.dp, Color(0x6600F2FE), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(64.dp)
                            )
                        }
                    }
                }
            }

            // Local PIP camera overlay during video calls
            if (session.callType == CallType.VIDEO && session.cameraEnabled) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 100.dp)
                        .size(110.dp, 150.dp),
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 12.dp,
                    color = Color.Black,
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0x6600F2FE))
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            SurfaceViewRenderer(ctx).apply {
                                runCatching {
                                    vm.container.webRtcEngine.ensureInitialized()
                                    init(vm.container.webRtcEngine.eglBase.eglBaseContext, null)
                                    tag = "ps_initialized"
                                }
                                runCatching {
                                    setZOrderMediaOverlay(true)
                                    setEnableHardwareScaler(true)
                                    setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                                }
                                if (tag == "ps_initialized") {
                                    runCatching { vm.container.webRtcEngine.bindLocalRenderer(this) }
                                }
                            }
                        },
                        update = { renderer ->
                            if (renderer.tag == "ps_initialized") {
                                runCatching { vm.container.webRtcEngine.bindLocalRenderer(renderer) }
                            }
                        },
                        onRelease = { renderer ->
                            runCatching { vm.container.webRtcEngine.unbindLocalRenderer(renderer) }
                            if (renderer.tag == "ps_initialized") {
                                renderer.tag = null
                                runCatching { renderer.release() }
                            }
                        }
                    )
                }
            }

            // Top Floating Header with Minimize & Call Info
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xCC000000), Color(0x66000000), Color.Transparent)
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 20.dp)
            ) {
                Surface(
                    onClick = { onMinimize() },
                    shape = CircleShape,
                    color = Color(0x33FFFFFF),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x3300F2FE)),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.KeyboardArrowDown, "Minimize", tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0x2600F2FE),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x4D00F2FE)),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Text(
                            if (session.callType == CallType.SCREEN_SHARE) "HD LIVE SCREEN SHARE"
                            else if (session.callType == CallType.VIDEO) "ENCRYPTED VIDEO CALL"
                            else "ENCRYPTED HD VOICE CALL",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                            color = NeonCyan,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        session.peerName.ifBlank { "PulseShare Peer" },
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        when (session.state) {
                            CallState.OUTGOING_CALLING -> "Calling..."
                            CallState.OUTGOING_RINGING -> "Ringing..."
                            CallState.INCOMING_RINGING -> if (session.callType == CallType.SCREEN_SHARE) "Incoming Screen Share" else "Incoming Call"
                            CallState.CONNECTING -> "Connecting media..."
                            CallState.CONNECTED -> "Connected • ${session.iceRouteLabel} • ${session.durationSec}s"
                            CallState.RECONNECTING -> "Reconnecting..."
                            CallState.ENDED -> "Call Ended"
                            else -> session.iceRouteLabel
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = NeonCyan
                    )
                }
            }

            // Bottom Controls Section
            if (session.state == CallState.INCOMING_RINGING) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 36.dp),
                    horizontalArrangement = Arrangement.spacedBy(36.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { vm.rejectCall() },
                        shape = CircleShape,
                        color = NeonRose,
                        shadowElevation = 8.dp,
                        modifier = Modifier.size(62.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.CallEnd, "Reject", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    }
                    Surface(
                        onClick = {
                            val reqPerms = if (session.callType == CallType.VIDEO) {
                                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                            } else {
                                arrayOf(Manifest.permission.RECORD_AUDIO)
                            }
                            val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            val camOk = session.callType != CallType.VIDEO ||
                                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            if (session.callType == CallType.SCREEN_SHARE || (micOk && camOk)) {
                                vm.acceptCall()
                            } else {
                                pendingAction = { vm.acceptCall() }
                                mediaPerms.launch(reqPerms)
                            }
                        },
                        shape = CircleShape,
                        color = NeonGreen,
                        shadowElevation = 8.dp,
                        modifier = Modifier.size(62.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Call, "Accept", tint = Color(0xFF02131D), modifier = Modifier.size(28.dp))
                        }
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xF00A0F1D),
                    border = androidx.compose.foundation.BorderStroke(1.2.dp, Color(0x3300F2FE)),
                    shadowElevation = 16.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 24.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = { vm.container.webRtcEngine.toggleMic() },
                            shape = CircleShape,
                            color = if (session.micMuted) Color(0x33FF0055) else Color(0x1FFFFFFF),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (session.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                    "Mic",
                                    tint = if (session.micMuted) NeonRose else Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Surface(
                            onClick = { vm.container.webRtcEngine.toggleSpeaker() },
                            shape = CircleShape,
                            color = if (session.speakerOn) Color(0x3300F2FE) else Color(0x1FFFFFFF),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (session.speakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                                    "Speaker",
                                    tint = if (session.speakerOn) NeonCyan else Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        if (session.callType == CallType.VIDEO) {
                            Surface(
                                onClick = { vm.container.webRtcEngine.toggleCamera() },
                                shape = CircleShape,
                                color = if (session.cameraEnabled) Color(0x3300F2FE) else Color(0x33FF0055),
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        if (session.cameraEnabled) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                        "Camera",
                                        tint = if (session.cameraEnabled) NeonCyan else NeonRose,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Surface(
                                onClick = { vm.container.webRtcEngine.switchCamera() },
                                shape = CircleShape,
                                color = Color(0x1FFFFFFF),
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.FlipCameraAndroid, "Switch Camera", tint = Color.White, modifier = Modifier.size(22.dp))
                                }
                            }
                        }

                        Surface(
                            onClick = {
                                if (session.isScreenSharing) {
                                    vm.container.webRtcEngine.switchBackToCameraDuringCall()
                                } else {
                                    val mpm = context.getSystemService(MediaProjectionManager::class.java)
                                    if (mpm == null) {
                                        vm.postBanner("Screen sharing is unavailable on this device.")
                                    } else {
                                        runCatching { inCallScreenLauncher.launch(mpm.createScreenCaptureIntent()) }
                                            .onFailure { vm.postBanner("Unable to start screen capture: ${it.message}") }
                                    }
                                }
                            },
                            shape = CircleShape,
                            color = if (session.isScreenSharing) Color(0x3300F2FE) else Color(0x1FFFFFFF),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (session.isScreenSharing) Icons.Default.StopScreenShare else Icons.AutoMirrored.Filled.ScreenShare,
                                    if (session.isScreenSharing) "Stop Screen Share" else "Share Screen",
                                    tint = if (session.isScreenSharing) NeonCyan else Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Surface(
                            onClick = {
                                vm.endCall()
                                runCatching { context.stopService(Intent(context, CallForegroundService::class.java)) }
                            },
                            shape = CircleShape,
                            color = NeonRose,
                            shadowElevation = 8.dp,
                            modifier = Modifier.size(54.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.CallEnd, "End Call", tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val tokens = PulseTheme.tokens
    Column(modifier = Modifier.fillMaxSize().background(tokens.canvasBackground)) {
        Surface(
            color = Color.Transparent,
            modifier = Modifier.fillMaxWidth().background(tokens.heroGradient)
        ) {
            Text(
                "Audio & Video Calls",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
            )
        }
        Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

        if (contacts.any { it.pairingStatus == PairingStatus.APPROVED.name }) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = tokens.surfaceCard,
                border = androidx.compose.foundation.BorderStroke(0.9.dp, tokens.borderGlass)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Quick Call", style = MaterialTheme.typography.titleMedium)
                    contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }.take(4).forEach { c ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(c.displayName, style = MaterialTheme.typography.bodyLarge)
                            Row {
                                IconButton(onClick = {
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                        vm.startCall(c.peerId, c.displayName, CallType.AUDIO)
                                    } else {
                                        pendingAction = { vm.startCall(c.peerId, c.displayName, CallType.AUDIO) }
                                        mediaPerms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                    }
                                }) { Icon(Icons.Default.Call, "Audio Call") }
                                IconButton(onClick = {
                                    val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                    val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                    if (micOk && camOk) {
                                        vm.startCall(c.peerId, c.displayName, CallType.VIDEO)
                                    } else {
                                        pendingAction = { vm.startCall(c.peerId, c.displayName, CallType.VIDEO) }
                                        mediaPerms.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
                                    }
                                }) { Icon(Icons.Default.Videocam, "Video Call") }
                            }
                        }
                    }
                }
            }
        }

        Text("Call History", style = MaterialTheme.typography.titleMedium)
        if (callLogs.isEmpty()) {
            EmptyStateCard(Icons.Default.Call, "No call history", "Start an encrypted audio or video call with any paired friend.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(callLogs, key = { it.callId }) { log ->
                    Card(shape = RoundedCornerShape(14.dp)) {
                        ListItem(
                            headlineContent = { Text("${log.peerName} (${log.callType})") },
                            supportingContent = {
                                val ts = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(log.timestampMs))
                                Text("${log.status} • ${log.iceRoute} • $ts")
                            },
                            leadingContent = {
                                Icon(if (log.callType == "VIDEO") Icons.Default.Videocam else Icons.Default.Call, null)
                            }
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
fun LiveLocationScreen(
    vm: PulseViewModel,
    initialPeerId: String? = null,
    initialLat: Double? = null,
    initialLon: Double? = null
) {
    val context = LocalContext.current
    val contacts by vm.contacts.collectAsState()
    val peerLocations by vm.liveLocations.collectAsState()
    val sharingWith by vm.sharingLocationWith.collectAsState()
    val myLastLoc by vm.container.locationManager.myLastLocation.collectAsState()

    val viewingFriend = remember(initialPeerId, contacts) {
        if (initialPeerId != null) contacts.firstOrNull { it.peerId == initialPeerId } else null
    }
    val friendLiveLoc = remember(initialPeerId, peerLocations) {
        if (initialPeerId != null) peerLocations[initialPeerId] else null
    }

    val effectiveLat = friendLiveLoc?.latitude ?: initialLat
    val effectiveLon = friendLiveLoc?.longitude ?: initialLon
    val hasValidCoords = effectiveLat != null && effectiveLon != null && (effectiveLat != 0.0 || effectiveLon != 0.0)

    var selectedPeer by remember {
        mutableStateOf(initialPeerId ?: contacts.firstOrNull { it.pairingStatus == PairingStatus.APPROVED.name }?.peerId ?: "")
    }
    var consentChecked by remember { mutableStateOf(false) }
    var durationMin by remember { mutableIntStateOf(0) }
    var showReciprocalShareForm by remember { mutableStateOf(false) }

    val locPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            if (selectedPeer.isNotBlank()) {
                runCatching {
                    ContextCompat.startForegroundService(context, Intent(context, LocationSharingService::class.java))
                }
                vm.startLocationSharing(selectedPeer, durationMin)
            }
        } else {
            vm.postBanner("Location permission is required for live location sharing.")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            if (viewingFriend != null) "📍 ${viewingFriend.displayName}'s Location" else "Live Location Sharing",
            style = MaterialTheme.typography.headlineMedium
        )

        val focusPoint = friendLiveLoc?.let { it.latitude to it.longitude }
            ?: (if (hasValidCoords) ((effectiveLat ?: 0.0) to (effectiveLon ?: 0.0)) else null)
            ?: peerLocations.values.firstOrNull { it.active }?.let { it.latitude to it.longitude }
            ?: myLastLoc
            ?: vm.container.locationManager.getBestLastKnownLocation()?.let { it.latitude to it.longitude }

        var activeMapView by remember { mutableStateOf<MapView?>(null) }
        DisposableEffect(activeMapView) {
            onDispose {
                runCatching { activeMapView?.onPause() }
                runCatching { activeMapView?.onDetach() }
            }
        }

        if (focusPoint == null) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.primary)
                    Text("🛰️ Acquiring Real GPS Fix...", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("Waiting for device satellite or network fix. Ensure Location is turned ON.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Card(shape = RoundedCornerShape(18.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(280.dp),
                        factory = { ctx ->
                            runCatching {
                                MapView(ctx).apply {
                                    setTileSource(TileSourceFactory.MAPNIK)
                                    setMultiTouchControls(true)
                                    controller.setZoom(16.0)
                                    if (focusPoint.first in -90.0..90.0 && focusPoint.second in -180.0..180.0) {
                                        controller.setCenter(GeoPoint(focusPoint.first, focusPoint.second))
                                    }
                                    activeMapView = this
                                }
                            }.getOrElse {
                                android.view.View(ctx)
                            }
                        },
                        update = { map ->
                            if (map !is MapView) return@AndroidView
                            runCatching {
                                map.overlays.clear()
                                myLastLoc?.let { (lat, lon) ->
                                    if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                                        val m = Marker(map).apply {
                                            position = GeoPoint(lat, lon)
                                            title = "Your Current Location"
                                        }
                                        map.overlays.add(m)
                                    }
                                }
                                peerLocations.values.filter { it.active }.forEach { pl ->
                                    if (pl.latitude in -90.0..90.0 && pl.longitude in -180.0..180.0) {
                                        val m = Marker(map).apply {
                                            position = GeoPoint(pl.latitude, pl.longitude)
                                            title = "${pl.peerName} (Live)"
                                        }
                                        map.overlays.add(m)
                                    }
                                }
                                if (friendLiveLoc != null && friendLiveLoc.latitude in -90.0..90.0 && friendLiveLoc.longitude in -180.0..180.0) {
                                    map.controller.setCenter(GeoPoint(friendLiveLoc.latitude, friendLiveLoc.longitude))
                                } else if (hasValidCoords && effectiveLat != null && effectiveLon != null && effectiveLat in -90.0..90.0 && effectiveLon in -180.0..180.0) {
                                    val m = Marker(map).apply {
                                        position = GeoPoint(effectiveLat, effectiveLon)
                                        title = "${viewingFriend?.displayName ?: "Friend"}'s Location"
                                    }
                                    map.overlays.add(m)
                                    map.controller.setCenter(GeoPoint(effectiveLat, effectiveLon))
                                } else {
                                    val loc = myLastLoc
                                    if (loc != null && loc.first in -90.0..90.0 && loc.second in -180.0..180.0) {
                                        map.controller.setCenter(GeoPoint(loc.first, loc.second))
                                    }
                                }
                                map.invalidate()
                            }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    val targetLat = effectiveLat ?: focusPoint.first
                    val targetLon = effectiveLon ?: focusPoint.second
                    OutlinedButton(
                        onClick = {
                            val geoUri = Uri.parse("geo:$targetLat,$targetLon?q=$targetLat,$targetLon(${Uri.encode(viewingFriend?.displayName ?: "Location")})")
                            val mapIntent = Intent(Intent.ACTION_VIEW, geoUri).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                            runCatching { context.startActivity(mapIntent) }.onFailure {
                                val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$targetLat,$targetLon")
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, webUri).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Directions, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Open in Google Maps / Navigation")
                    }
                }
            }
        }

        // Dedicated Viewer Card for Friend's Location
        if (viewingFriend != null) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(viewingFriend.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                if (friendLiveLoc?.active == true) "🟢 Streaming Live GPS" else "📍 Shared GPS Coordinates",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (friendLiveLoc?.active == true) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (friendLiveLoc != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    "±${friendLiveLoc.accuracyMeters.toInt()}m",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    if (hasValidCoords) {
                        Text(
                            "Latitude: ${"%.6f".format(effectiveLat ?: 0.0)}\nLongitude: ${"%.6f".format(effectiveLon ?: 0.0)}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        Text("Waiting for GPS update from ${viewingFriend.displayName}...", style = MaterialTheme.typography.bodyMedium)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (hasValidCoords) {
                            Button(
                                onClick = {
                                    val lat = effectiveLat ?: 0.0
                                    val lon = effectiveLon ?: 0.0
                                    val geoUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(${viewingFriend.displayName})")
                                    val intent = Intent(Intent.ACTION_VIEW, geoUri)
                                    runCatching { context.startActivity(intent) }.onFailure {
                                        vm.postBanner("No maps app installed.")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Navigation, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Navigate in Maps")
                            }
                        }
                        OutlinedButton(
                            onClick = { showReciprocalShareForm = !showReciprocalShareForm },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (showReciprocalShareForm) "Hide Options" else "Share Back")
                        }
                    }
                }
            }
        }

        // Sharing Setup Card (shown if not viewing friend, or if user toggled Share Back)
        if (viewingFriend == null || showReciprocalShareForm) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (viewingFriend != null) "Share Your Live Location with ${viewingFriend.displayName}" else "Share Your Live Location",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 15, 60, 480).forEach { mins ->
                            FilterChip(
                                selected = durationMin == mins,
                                onClick = { durationMin = mins },
                                label = {
                                    Text(
                                        when {
                                            mins == 0 -> "Until Stopped"
                                            mins < 60 -> "$mins min"
                                            else -> "${mins / 60} hr"
                                        }
                                    )
                                }
                            )
                        }
                    }
                    if (viewingFriend == null) {
                        contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }.forEach { c ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selectedPeer == c.peerId, onClick = { selectedPeer = c.peerId })
                                Text(c.displayName)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = consentChecked, onCheckedChange = { consentChecked = it })
                        Text("I explicitly consent to share live GPS coordinates with the selected peer.", style = MaterialTheme.typography.bodyMedium)
                    }

                    if (sharingWith == null) {
                        Button(
                            enabled = consentChecked && selectedPeer.isNotBlank(),
                            onClick = {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                                    runCatching {
                                        ContextCompat.startForegroundService(context, Intent(context, LocationSharingService::class.java))
                                    }
                                    vm.startLocationSharing(selectedPeer, durationMin)
                                } else {
                                    locPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Start Live Location Sharing")
                        }
                    } else {
                        Button(
                            onClick = {
                                vm.stopLocationSharing()
                                context.stopService(Intent(context, LocationSharingService::class.java))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Stop Sharing Immediately")
                        }
                    }
                }
            }
        }

        if (peerLocations.isNotEmpty()) {
            Text("Peer Locations", style = MaterialTheme.typography.titleMedium)
            peerLocations.values.forEach { pl ->
                val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(pl.updatedAtMs))
                Card(shape = RoundedCornerShape(14.dp)) {
                    ListItem(
                        headlineContent = { Text("${pl.peerName} • ${if (pl.active) "Live" else "Stopped"}") },
                        supportingContent = { Text("Lat: ${"%.5f".format(pl.latitude)}, Lon: ${"%.5f".format(pl.longitude)} • Updated $ts") }
                    )
                }
            }
        }
    }
}

@Composable
fun ScreenShareScreen(
    vm: PulseViewModel,
    onRequestScreenCapture: (peerId: String, peerName: String) -> Unit
) {
    val contacts by vm.contacts.collectAsState()
    val session by vm.callSession.collectAsState()

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Live Screen Sharing (MediaProjection)", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Requires explicit Android MediaProjection capture authorization and recipient acceptance.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (session.isScreenSharing && session.state != CallState.IDLE) {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Screen Sharing Active with ${session.peerName}", style = MaterialTheme.typography.titleMedium)
                    Text("Status: ${session.state.name} • ${session.iceRouteLabel}")
                    Button(
                        onClick = { vm.endCall() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) { Text("Stop Screen Sharing") }
                }
            }
        }

        val approved = contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }
        if (approved.isEmpty()) {
            EmptyStateCard(Icons.Default.ScreenShare, "No paired peers", "Pair with a contact before starting a screen sharing session.")
        } else {
            approved.forEach { c ->
                Card(shape = RoundedCornerShape(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(c.activeRouteDetail, style = MaterialTheme.typography.bodyMedium)
                        }
                        Button(onClick = { onRequestScreenCapture(c.peerId, c.displayName) }) {
                            Icon(Icons.Default.ScreenShare, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share Screen")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TempVideoScreen(vm: PulseViewModel, initialPeerId: String? = null) {
    val context = LocalContext.current
    val contacts by vm.contacts.collectAsState()
    val sessions by vm.tempVideoSessions.collectAsState()

    var selectedPeer by remember {
        mutableStateOf(initialPeerId ?: contacts.firstOrNull { it.pairingStatus == PairingStatus.APPROVED.name }?.peerId ?: "")
    }
    var durationMin by remember { mutableIntStateOf(10) }
    var title by remember { mutableStateOf("Private Video Preview") }
    var activePlayUrl by remember { mutableStateOf<String?>(null) }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null && selectedPeer.isNotBlank()) {
            vm.startTempVideoChannel(selectedPeer, uri, title, durationMin)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Video Stream", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Stream video privately in real time without saving to the recipient's Gallery. Revoking ends access immediately.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Channel Title") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(selected = durationMin == 0, onClick = { durationMin = 0 }, label = { Text("👁️ Until Revoked / View Once") })
                    listOf(1, 5, 10, 15, 30, 60).forEach { m ->
                        FilterChip(selected = durationMin == m, onClick = { durationMin = m }, label = { Text("$m min") })
                    }
                }
                contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selectedPeer == c.peerId, onClick = { selectedPeer = c.peerId })
                        Text(c.displayName)
                    }
                }
                Button(
                    enabled = selectedPeer.isNotBlank(),
                    onClick = { videoPicker.launch("video/*") },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (durationMin == 0) "Select Video & Start View-Once Channel" else "Select Video & Start Expiring Channel") }
            }
        }

        activePlayUrl?.let { url ->
            val currentSession = sessions.firstOrNull { it.streamUrl == url }
            LaunchedEffect(currentSession?.revoked, currentSession?.expiresAtMs) {
                if (currentSession == null || currentSession.revoked || System.currentTimeMillis() > currentSession.expiresAtMs) {
                    activePlayUrl = null
                }
            }
            var playError by remember(url) { mutableStateOf<String?>(null) }
            val player = remember(url) {
                runCatching {
                    ExoPlayer.Builder(context).build().apply {
                        addListener(object : androidx.media3.common.Player.Listener {
                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                playError = "Playback error: ${error.message ?: "Unable to play video stream."}"
                            }
                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == androidx.media3.common.Player.STATE_ENDED) {
                                    if (currentSession != null && (currentSession.title.contains("Revoked", true) || currentSession.expiresAtMs >= System.currentTimeMillis() + 43_200_000L)) {
                                        activePlayUrl = null
                                        vm.revokeTempVideo(currentSession.sessionId)
                                    }
                                }
                            }
                        })
                        setMediaItem(MediaItem.fromUri(url))
                        prepare()
                        playWhenReady = true
                    }
                }.getOrNull()
            }
            DisposableEffect(url) {
                onDispose { runCatching { player?.release() } }
            }
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    if (playError != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth().padding(8.dp)
                        ) {
                            Text(
                                playError ?: "",
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    } else if (player != null) {
                        AndroidView(
                            factory = { ctx -> PlayerView(ctx).apply { this.player = player } },
                            update = { playerView -> playerView.player = player },
                            onRelease = { playerView -> playerView.player = null },
                            modifier = Modifier.fillMaxWidth().height(240.dp)
                        )
                    }
                    TextButton(onClick = { activePlayUrl = null }) { Text("Close Player") }
                }
            }
        }

        sessions.forEach { s ->
            Card(shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (s.revoked) "REVOKED — Access terminated"
                        else if (System.currentTimeMillis() > s.expiresAtMs) "EXPIRED"
                        else "ACTIVE • Expires at ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(s.expiresAtMs))}",
                        color = if (s.revoked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!s.revoked && s.streamUrl != null) {
                            OutlinedButton(onClick = { activePlayUrl = s.streamUrl }) { Text("Watch Stream") }
                        }
                        if (!s.revoked) {
                            Button(
                                onClick = {
                                    if (activePlayUrl == s.streamUrl) activePlayUrl = null
                                    vm.revokeTempVideo(s.sessionId)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            ) { Text("Revoke Access") }
                        }
                    }
                }
            }
        }
    }
}
