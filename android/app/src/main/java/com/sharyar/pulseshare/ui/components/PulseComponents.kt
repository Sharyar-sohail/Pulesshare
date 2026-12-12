package com.sharyar.pulseshare.ui.components

import android.app.DownloadManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.DualShareLinks
import com.sharyar.pulseshare.ui.theme.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object IconPalettes {
    val PairPeer = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF00E5FF), Color(0xFF0284C7)))
    val ScreenShare = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFFB7185), Color(0xFFE11D48)))
    val Hotspot = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF34D399), Color(0xFF059669)))
    val Groups = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFA855F7), Color(0xFF6366F1)))
    val Files = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFFF416C), Color(0xFFFF4B2B)))
    val PcShare = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7)))
    val Location = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFFB923C), Color(0xFFEA580C)))
    val TempVideo = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF475569), Color(0xFF1E293B)))
    val Backup = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF2DD4BF), Color(0xFF0D9488)))
}

@Composable
fun VibrantIconBadge(
    icon: ImageVector,
    gradient: androidx.compose.ui.graphics.Brush,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    badgeSize: androidx.compose.ui.unit.Dp = 42.dp,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(13.dp)
) {
    Box(
        modifier = modifier
            .size(badgeSize)
            .clip(shape)
            .background(gradient)
            .border(1.2.dp, Color.White.copy(alpha = 0.35f), shape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
fun ConnectionTypeBadge(
    type: ConnectionType,
    latencyMs: Int? = null,
    showLatency: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isDark = PulseTheme.tokens.isDark
    val (color, icon) = when (type) {
        ConnectionType.HOTSPOT -> (if (isDark) PlasmaOrange else Color(0xFFC2410C)) to Icons.Default.WifiTethering
        ConnectionType.LAN -> (if (isDark) NeonGreen else Color(0xFF047857)) to Icons.Default.Lan
        ConnectionType.DIRECT_P2P -> (if (isDark) NeonCyan else Color(0xFF0284C7)) to Icons.Default.Bolt
        ConnectionType.WAN -> (if (isDark) Color(0xFF818CF8) else Color(0xFF4338CA)) to Icons.Default.Public
        ConnectionType.RELAY -> (if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)) to Icons.Default.SwapHoriz
        ConnectionType.BLUETOOTH -> (if (isDark) Color(0xFF00E5FF) else Color(0xFF0891B2)) to Icons.Default.Bluetooth
        ConnectionType.CONNECTING -> (if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)) to Icons.Default.Sync
        ConnectionType.RECONNECTING -> (if (isDark) Color(0xFFFB923C) else Color(0xFFC2410C)) to Icons.Default.Sync
        ConnectionType.FAILED -> (if (isDark) NeonRose else Color(0xFFDC2626)) to Icons.Default.ErrorOutline
        ConnectionType.OFFLINE -> (if (isDark) Color(0xFF64748B) else Color(0xFF475569)) to Icons.Default.CloudOff
    }
    Surface(
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = if (isDark) 0.14f else 0.10f),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = if (isDark) 0.55f else 0.40f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
            Text(
                text = if (showLatency && latencyMs != null) "${type.label} • ${latencyMs}ms" else type.label,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun QrCodeImage(content: String, sizeDp: Int = 200) {
    val bmp by produceState<Bitmap?>(initialValue = null, content) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            QrCodeHelper.generateQrBitmap(content, 440)
        }
    }
    bmp?.let { safeBmp ->
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color.White,
            tonalElevation = 4.dp,
            border = androidx.compose.foundation.BorderStroke(
                2.dp,
                if (PulseTheme.tokens.isDark) NeonCyan.copy(alpha = 0.6f) else Color(0x660284C7)
            )
        ) {
            Image(
                bitmap = safeBmp.asImageBitmap(),
                contentDescription = "QR Code",
                modifier = Modifier
                    .size(sizeDp.dp)
                    .padding(12.dp)
            )
        }
    }
}

object AvatarSyncBus {
    val version = kotlinx.coroutines.flow.MutableStateFlow(0L)
}

@Composable
fun PeerAvatar(name: String, isOnline: Boolean = false, sizeDp: Int = 48, peerId: String? = null) {
    val context = LocalContext.current
    val avVer by AvatarSyncBus.version.collectAsState()
    val syncedAvatarFile = remember(peerId, avVer) {
        if (!peerId.isNullOrBlank()) {
            java.io.File(context.filesDir, "avatars/$peerId.jpg").takeIf { it.exists() && it.length() > 0L }
        } else null
    }
    val initials = name.trim().split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "PS" }

    val avatarGradients = remember {
        listOf(
            listOf(Color(0xFF00F2FE), Color(0xFF4F46E5)),
            listOf(Color(0xFF00F5A0), Color(0xFF0D9488)),
            listOf(Color(0xFFA855F7), Color(0xFFD946EF)),
            listOf(Color(0xFFFF9100), Color(0xFFE11D48)),
            listOf(Color(0xFF38BDF8), Color(0xFF2563EB)),
            listOf(Color(0xFF34D399), Color(0xFF059669))
        )
    }
    val gradientColors = remember(name) {
        val idx = kotlin.math.abs(name.hashCode()) % avatarGradients.size
        avatarGradients[idx]
    }
    val brush = remember(gradientColors) { androidx.compose.ui.graphics.Brush.linearGradient(gradientColors) }

    Box(modifier = Modifier.size(sizeDp.dp)) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = CircleShape,
            color = Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(
                if (isOnline) 1.8.dp else 1.dp,
                if (isOnline) NeonCyan.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.22f)
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(brush),
                contentAlignment = Alignment.Center
            ) {
                if (syncedAvatarFile != null) {
                    val imgReq = remember(syncedAvatarFile, avVer, sizeDp) {
                        val px = (sizeDp * 3).coerceAtLeast(96)
                        coil.request.ImageRequest.Builder(context)
                            .data(syncedAvatarFile)
                            .size(px, px)
                            .memoryCacheKey("${peerId}_${syncedAvatarFile.lastModified()}_$avVer")
                            .crossfade(false)
                            .build()
                    }
                    coil.compose.AsyncImage(
                        model = imgReq,
                        contentDescription = name,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                    )
                } else {
                    Text(
                        text = initials,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
        if (isOnline) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .align(Alignment.BottomEnd)
                    .clip(CircleShape)
                    .background(PulseTheme.tokens.canvasBackground)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(NeonGreen)
            )
        }
    }
}

@Composable
fun EmptyStateCard(icon: ImageVector, title: String, subtitle: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = PulseTheme.tokens.surfaceCard,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, PulseTheme.tokens.borderGlass)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(
                        if (PulseTheme.tokens.isDark) NeonCyan.copy(alpha = 0.15f) else Color(0xFFE0F2FE)
                    )
                    .border(
                        1.dp,
                        if (PulseTheme.tokens.isDark) NeonCyan.copy(alpha = 0.4f) else Color(0x330284C7),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = if (PulseTheme.tokens.isDark) NeonCyan else Color(0xFF0284C7)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PulseTheme.tokens.textPrimary)
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = PulseTheme.tokens.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

@Composable
fun CameraQrScannerDialog(
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var alreadyScanned by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProviderRef?.unbindAll() }
            runCatching { analysisExecutor.shutdownNow() }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(20.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Scan QR Code", style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = {
                        torchEnabled = !torchEnabled
                        boundCamera?.cameraControl?.enableTorch(torchEnabled)
                    }) {
                        Icon(
                            if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "Toggle Flash"
                        )
                    }
                }
                Text(
                    "Hold the other phone's PulseShare QR code inside the frame.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .clip(RoundedCornerShape(14.dp))
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                val provider = future.get()
                                cameraProviderRef = provider
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val reader = MultiFormatReader().apply {
                                    setHints(
                                        mapOf(
                                            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                                            DecodeHintType.TRY_HARDER to true
                                        )
                                    )
                                }
                                val resSelector = ResolutionSelector.Builder()
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            android.util.Size(1280, 720),
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                        )
                                    )
                                    .build()
                                val analysis = ImageAnalysis.Builder()
                                    .setResolutionSelector(resSelector)
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                    try {
                                        if (!alreadyScanned) {
                                            val plane = imageProxy.planes.firstOrNull()
                                            if (plane != null) {
                                                val width = imageProxy.width
                                                val height = imageProxy.height
                                                val rowStride = plane.rowStride
                                                val buf = plane.buffer
                                                val yBytes = ByteArray(width * height)
                                                if (rowStride == width) {
                                                    buf.get(yBytes, 0, minOf(buf.remaining(), yBytes.size))
                                                } else {
                                                    val rowBuf = ByteArray(rowStride)
                                                    for (row in 0 until height) {
                                                        val toRead = minOf(rowStride, buf.remaining())
                                                        if (toRead <= 0) break
                                                        buf.get(rowBuf, 0, toRead)
                                                        System.arraycopy(rowBuf, 0, yBytes, row * width, minOf(width, toRead))
                                                    }
                                                }
                                                val source = PlanarYUVLuminanceSource(
                                                    yBytes, width, height, 0, 0, width, height, false
                                                )
                                                val decoded = runCatching {
                                                    reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
                                                }.getOrNull() ?: runCatching {
                                                    reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text
                                                }.getOrNull()
                                                reader.reset()
                                                if (!decoded.isNullOrBlank()) {
                                                    alreadyScanned = true
                                                    ContextCompat.getMainExecutor(ctx).execute {
                                                        onScanned(decoded)
                                                    }
                                                }
                                            }
                                        }
                                    } finally {
                                        imageProxy.close()
                                    }
                                }
                                runCatching {
                                    provider.unbindAll()
                                    val cam = provider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        analysis
                                    )
                                    boundCamera = cam
                                    val afPoint = previewView.meteringPointFactory.createPoint(0.5f, 0.5f)
                                    val afAction = FocusMeteringAction.Builder(afPoint)
                                        .setAutoCancelDuration(2, TimeUnit.SECONDS)
                                        .build()
                                    cam.cameraControl.startFocusAndMetering(afAction)
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        }
                    )
                }
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
fun DualShareLinksDialog(
    fileName: String,
    loading: Boolean,
    links: DualShareLinks?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share \"$fileName\"") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (loading || links == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Generating Local LAN/Hotspot & Public Internet links...")
                } else {
                    Text("Local LAN / Hotspot Links:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    links.localUrls.forEach { url ->
                        Text(url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(links.primaryLocalUrl))
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Local Link")
                    }
                    HorizontalDivider()
                    Text("Public Internet Link:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    if (!links.publicUrl.isNullOrBlank()) {
                        Text(links.publicUrl, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                        QrCodeImage(links.publicUrl, sizeDp = 140)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { clipboard.setText(AnnotatedString(links.publicUrl)) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Copy Public") }
                            Button(
                                onClick = {
                                    val body = "Download ${links.fileName}:\nPublic: ${links.publicUrl}\nLocal: ${links.primaryLocalUrl}"
                                    val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(android.content.Intent.EXTRA_TEXT, body)
                                    }
                                    context.startActivity(android.content.Intent.createChooser(sendIntent, "Share File Links"))
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Share Both") }
                        }
                    } else {
                        Text(
                            links.publicError ?: "Public link unavailable (connect to Internet).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun NetworkArchitectureModal(
    currentMode: com.sharyar.pulseshare.domain.model.NetworkMode,
    activeRoute: ConnectionType,
    latencyMs: Int?,
    onSelectMode: (com.sharyar.pulseshare.domain.model.NetworkMode) -> Unit,
    onProbeNow: () -> Unit,
    onDismiss: () -> Unit
) {
    var expandedMode by remember { mutableStateOf<com.sharyar.pulseshare.domain.model.NetworkMode?>(currentMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Public, contentDescription = null, tint = CyanBright, modifier = Modifier.size(26.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Network Architecture", style = MaterialTheme.typography.titleLarge)
                    Text("Select transport channel & inspect limitations", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Active Realtime Route", style = MaterialTheme.typography.labelMedium)
                                Text(currentMode.label, style = MaterialTheme.typography.titleSmall, color = CyanBright)
                            }
                            ConnectionTypeBadge(activeRoute, latencyMs)
                        }
                    }
                }

                items(com.sharyar.pulseshare.domain.model.NetworkMode.entries.toList(), key = { it.name }) { mode ->
                    val isSelected = mode == currentMode
                    val isExpanded = expandedMode == mode
                    val modeColor = when (mode) {
                        com.sharyar.pulseshare.domain.model.NetworkMode.AUTO -> CyanBright
                        com.sharyar.pulseshare.domain.model.NetworkMode.HOTSPOT -> AmberHotspot
                        com.sharyar.pulseshare.domain.model.NetworkMode.LAN -> EmeraldOnline
                        com.sharyar.pulseshare.domain.model.NetworkMode.BLUETOOTH -> Color(0xFF3B82F6)
                        com.sharyar.pulseshare.domain.model.NetworkMode.WAN -> VioletAccent
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectMode(mode)
                                onDismiss()
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) modeColor.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) modeColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = modeColor.copy(alpha = 0.2f),
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            val ic = when (mode) {
                                                com.sharyar.pulseshare.domain.model.NetworkMode.AUTO -> Icons.Default.Sensors
                                                com.sharyar.pulseshare.domain.model.NetworkMode.HOTSPOT -> Icons.Default.WifiTethering
                                                com.sharyar.pulseshare.domain.model.NetworkMode.LAN -> Icons.Default.Lan
                                                com.sharyar.pulseshare.domain.model.NetworkMode.BLUETOOTH -> Icons.Default.Bluetooth
                                                com.sharyar.pulseshare.domain.model.NetworkMode.WAN -> Icons.Default.Public
                                            }
                                            Icon(ic, contentDescription = null, tint = modeColor, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Column {
                                        Text(mode.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text(mode.speedRating, style = MaterialTheme.typography.labelSmall, color = modeColor)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (isSelected) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = "Active", tint = modeColor, modifier = Modifier.size(20.dp))
                                    }
                                    IconButton(
                                        onClick = { expandedMode = if (isExpanded) null else mode },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            if (isExpanded) Icons.Default.ExpandLess else Icons.Default.Info,
                                            contentDescription = "Details",
                                            tint = modeColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            Text(
                                mode.technicalSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (isExpanded) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                Text("Allowed Operations & Capabilities", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = EmeraldOnline)
                                mode.supportedFeatures.forEach { feat ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = EmeraldOnline, modifier = Modifier.size(14.dp))
                                        Text(feat, style = MaterialTheme.typography.bodySmall)
                                    }
                                }

                                Text("Physical Limitations & Hardware Realities", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = AmberHotspot)
                                mode.physicalRestrictions.forEach { rest ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                                        Icon(Icons.Default.Info, contentDescription = null, tint = AmberHotspot, modifier = Modifier.size(14.dp).padding(top = 2.dp))
                                        Text(rest, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onProbeNow()
                onDismiss()
            }) {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Probe Routes")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
fun PeerProfileDialog(
    contact: com.sharyar.pulseshare.data.local.ContactEntity?,
    onDismiss: () -> Unit,
    onStartAudioCall: () -> Unit = {},
    onStartVideoCall: () -> Unit = {},
    onStartScreenShare: () -> Unit = {}
) {
    if (contact == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val route = runCatching { ConnectionType.valueOf(contact.connectionType) }.getOrDefault(ConnectionType.OFFLINE)
    val folderName = contact.displayName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifBlank { "Friend" }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                PeerAvatar(
                    name = contact.displayName,
                    isOnline = contact.connectionType != com.sharyar.pulseshare.domain.model.ConnectionType.OFFLINE.name,
                    sizeDp = 52,
                    peerId = contact.peerId
                )
                Column {
                    Text(contact.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("@${contact.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Connection Status Card
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Realtime Route", style = MaterialTheme.typography.labelMedium)
                            ConnectionTypeBadge(route, contact.latencyMs)
                        }
                        Text(
                            text = if (route == ConnectionType.HOTSPOT || route == ConnectionType.LAN) {
                                "Connected on Local Network (${contact.activeRouteDetail})"
                            } else if (route == ConnectionType.WAN || route == ConnectionType.DIRECT_P2P || route == ConnectionType.RELAY) {
                                "Connected Globally via Internet WAN Tunnel"
                            } else if (route == ConnectionType.BLUETOOTH) {
                                "Connected via Offline Bluetooth RFCOMM"
                            } else {
                                "Offline (Last seen: ${contact.lastSeenMs.let { if (it > 0) java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(java.util.Date(it)) else "recently" }})"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (contact.latencyMs != null && contact.latencyMs > 0) {
                            Text("Network Latency: ${contact.latencyMs} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Dedicated Storage Folder Card
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Folder, contentDescription = null, tint = CyanBright, modifier = Modifier.size(18.dp))
                            Text("Dedicated Storage Folder", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            "Download/PulseShare/$folderName/",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "All pictures, videos, and files received from ${contact.displayName} are neatly organized in this folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open in Downloads")
                        }
                    }
                }

                // Cryptographic Pairing Status
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = EmeraldOnline, modifier = Modifier.size(18.dp))
                            Text("Pairing & Cryptography", style = MaterialTheme.typography.titleSmall)
                        }
                        Text("Permanent Peer ID: ${contact.peerId.take(16)}...", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        Text("Status: Permanently Paired Friend (Ed25519 Verified)", style = MaterialTheme.typography.labelSmall, color = EmeraldOnline)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
