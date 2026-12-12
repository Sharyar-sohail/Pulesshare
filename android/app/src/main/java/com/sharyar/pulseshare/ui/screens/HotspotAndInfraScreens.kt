package com.sharyar.pulseshare.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sharyar.pulseshare.data.local.ThemePreference
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.NetworkMode
import com.sharyar.pulseshare.domain.model.PairingStatus
import com.sharyar.pulseshare.service.HotspotShareService
import com.sharyar.pulseshare.ui.PulseViewModel
import com.sharyar.pulseshare.ui.components.CameraQrScannerDialog
import com.sharyar.pulseshare.ui.components.ConnectionTypeBadge
import com.sharyar.pulseshare.ui.components.QrCodeImage
import com.sharyar.pulseshare.ui.theme.*
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun HotspotShareScreen(vm: PulseViewModel, embedded: Boolean = false) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val state by vm.hotspotState.collectAsState()
    var guestUrl by remember { mutableStateOf("") }
    var guestExpectedSha by remember { mutableStateOf("") }
    var guestExpectedCert by remember { mutableStateOf("") }
    var guestProgress by remember { mutableFloatStateOf(0f) }
    var showScanner by remember { mutableStateOf(false) }

    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) showScanner = true
    }

    if (showScanner) {
        CameraQrScannerDialog(
            onScanned = { raw ->
                showScanner = false
                runCatching {
                    val obj = JSONObject(raw)
                    guestUrl = obj.getString("url")
                    guestExpectedSha = obj.optString("sha256")
                    guestExpectedCert = obj.optString("certSha256")
                }.onFailure {
                    guestUrl = raw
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
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!embedded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tokens.heroGradient)
                    .padding(horizontal = 16.dp, vertical = 20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Offline Hotspot & APK Sharing", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    Text(
                        "Turn on your Android Hotspot and share the signed PulseShare APK directly with nearby phones without internet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary
                    )
                }
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Host Device", style = MaterialTheme.typography.titleMedium)
                Text("Step 1: Enable your Android Portable Hotspot in System Settings.")
                OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                }) {
                    Icon(Icons.Default.SettingsInputAntenna, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Open Hotspot / Tethering Settings")
                }

                if (!state.active) {
                    Button(
                        onClick = {
                            runCatching {
                                ContextCompat.startForegroundService(context, Intent(context, HotspotShareService::class.java))
                            }
                            vm.startHotspotApkShare()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Start Local APK HTTP Server", color = Color.White, fontWeight = FontWeight.Bold) }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        QrCodeImage(state.qrPayload, sizeDp = 190)
                        Spacer(Modifier.height(8.dp))
                        if (state.hotspotUrl.isNotBlank()) {
                            Text("Hotspot Portal URL:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(state.hotspotUrl, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                        }
                        if (state.lanUrls.isNotEmpty()) {
                            Text("LAN Portal URL:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            state.lanUrls.forEach { lanUrl ->
                                Text(lanUrl, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(4.dp))
                        } else if (state.hotspotUrl.isBlank()) {
                            Text("Download Portal URL:", style = MaterialTheme.typography.labelMedium)
                            Text(state.serverUrl, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        }
                        if (state.securityPin.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = PulseTheme.tokens.surfaceCard,
                                border = androidx.compose.foundation.BorderStroke(1.5.dp, NeonCyan.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.Lock, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(20.dp))
                                        Text(
                                            "PC Web Pairing PIN (Optional)",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = PulseTheme.tokens.textPrimary
                                        )
                                    }
                                    Text(
                                        "APK Download is 100% open and frictionless (No PIN required). This PIN is only required if linking a PC browser for remote file transfer:",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PulseTheme.tokens.textSecondary,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = NeonCyan.copy(alpha = 0.12f),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    ) {
                                        Text(
                                            state.securityPin.chunked(3).joinToString("  "),
                                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.ExtraBold,
                                            style = MaterialTheme.typography.headlineMedium,
                                            letterSpacing = 4.sp,
                                            color = NeonCyan
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(state.securityPin))
                                                vm.postBanner("Portal PIN ${state.securityPin} copied to clipboard!")
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Copy PIN")
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val newPin = vm.refreshHotspotSecurityPin()
                                                vm.postBanner("New Security PIN generated: $newPin")
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("New PIN")
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Public Internet APK Link:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                when {
                                    state.publicUploadBusy -> {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        Text("Generating public internet link...", style = MaterialTheme.typography.bodySmall)
                                    }
                                    state.publicUrl.isNotBlank() -> {
                                        Text(state.publicUrl, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(onClick = {
                                                clipboard.setText(AnnotatedString(state.publicUrl))
                                                vm.postBanner("Public link copied: ${state.publicUrl}")
                                            }) { Text("Copy Public") }
                                            OutlinedButton(onClick = {
                                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, "Download PulseShare APK:\nPublic: ${state.publicUrl}\nLocal: ${state.serverUrl}")
                                                }
                                                runCatching {
                                                    context.startActivity(Intent.createChooser(sendIntent, "Share Public APK Link"))
                                                }
                                            }) { Text("Share Both") }
                                        }
                                    }
                                    else -> {
                                        Text(
                                            state.publicUploadError ?: "Connect to Internet to generate a public APK link.",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        OutlinedButton(onClick = { vm.generatePublicApkLink() }) {
                                            Text("Generate Public Link")
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    val all = buildString {
                                        if (state.hotspotUrl.isNotBlank()) appendLine("Hotspot: ${state.hotspotUrl}")
                                        state.lanUrls.forEach { appendLine("LAN: $it") }
                                        if (state.hotspotUrl.isBlank() && state.lanUrls.isEmpty()) appendLine("Local: ${state.serverUrl}")
                                        if (state.publicUrl.isNotBlank()) appendLine("Public: ${state.publicUrl}")
                                    }.trim()
                                    clipboard.setText(AnnotatedString(all))
                                    vm.postBanner("Copied portal link(s)")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy Links")
                            }
                            OutlinedButton(
                                onClick = {
                                    val shareBody = buildString {
                                        appendLine("Download PulseShare APK:")
                                        if (state.hotspotUrl.isNotBlank()) appendLine("Hotspot: ${state.hotspotUrl}")
                                        state.lanUrls.forEach { appendLine("LAN: $it") }
                                        if (state.hotspotUrl.isBlank() && state.lanUrls.isEmpty()) appendLine("Local: ${state.serverUrl}")
                                        if (state.publicUrl.isNotBlank()) appendLine("Public: ${state.publicUrl}")
                                    }.trim()
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, shareBody)
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(sendIntent, "Share Portal Link"))
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Share Links")
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(state.serverUrl))) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.OpenInBrowser, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open Download Portal")
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("APK SHA-256: ${state.apkSha256.take(24)}...", style = MaterialTheme.typography.bodyMedium)
                        Text("Downloads: ${state.completedDownloads} completed (${state.activeDownloads} requests)")
                    }
                    Button(
                        onClick = {
                            vm.stopHotspotApkShare()
                            context.stopService(Intent(context, HotspotShareService::class.java))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Stop Hotspot APK Server") }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Guest Mode (Download & Verify Offline)", style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
                OutlinedTextField(
                    value = guestUrl,
                    onValueChange = { guestUrl = it },
                    label = { Text("Host Portal URL (e.g. http://192.168.43.1:8080)") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (guestProgress > 0f && guestProgress < 1f) {
                    LinearProgressIndicator(progress = { guestProgress }, modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            showScanner = true
                        } else {
                            camPerm.launch(Manifest.permission.CAMERA)
                        }
                    }, modifier = Modifier.weight(1f)) { Text("Scan Host QR") }

                    Button(
                        enabled = guestUrl.isNotBlank(),
                        onClick = {
                            scope.launch {
                                vm.container.hotspotApkServer.downloadAndVerifyGuestApk(
                                    inputUrl = guestUrl,
                                    expectedSha256 = guestExpectedSha.ifBlank { null },
                                    expectedCertSha256 = guestExpectedCert.ifBlank { null }
                                ) { got, total ->
                                    if (total > 0) guestProgress = got.toFloat() / total.toFloat()
                                }.onSuccess { installIntent ->
                                    guestProgress = 1f
                                    vm.postBanner("SHA-256 & Signing Certificate Verified! Launching Android Installer...")
                                    runCatching { context.startActivity(installIntent) }
                                        .onFailure { err -> vm.postBanner("Unable to open installer: ${err.message}") }
                                }.onFailure { err ->
                                    vm.postBanner("Guest APK verification failed: ${err.message}")
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Download & Install") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun ConnectionManagerScreen(vm: PulseViewModel) {
    val selfNet by vm.selfNetwork.collectAsState()
    val contacts by vm.contacts.collectAsState()
    val transitions by vm.transitions.collectAsState()
    val settings by vm.settings.collectAsState()

    var serverUrl by remember(settings.signalingBaseUrl) { mutableStateOf(settings.signalingBaseUrl) }
    var stunUrl by remember(settings.customStunUrl) { mutableStateOf(settings.customStunUrl) }
    var turnUrl by remember(settings.customTurnUrl) { mutableStateOf(settings.customTurnUrl) }
    var turnUser by remember(settings.customTurnUsername) { mutableStateOf(settings.customTurnUsername) }
    var turnCred by remember(settings.customTurnCredential) { mutableStateOf(settings.customTurnCredential) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Live Connection Manager", style = MaterialTheme.typography.headlineMedium)
        }
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Manual Network Mode", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        NetworkMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.selectedNetworkMode == mode,
                                onClick = { vm.setNetworkMode(mode) },
                                label = { Text(mode.label, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Selected Mode: ${selfNet.selectedMode.label}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Actual Path: ${selfNet.statusDetail}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        ConnectionTypeBadge(selfNet.activeRoute)
                    }
                    Text("Wi-Fi: ${selfNet.hasWifi} • Cellular: ${selfNet.hasCellular} • Hotspot: ${selfNet.hasHotspotAp} • BT: ${selfNet.hasBluetooth}")
                    Text("WAN Signaling: ${if (selfNet.signalingConnected) "Connected" else "Disconnected"}")
                    Text("LAN Endpoints: ${selfNet.localEndpoints.joinToString().ifBlank { "None" }}")
                    Button(onClick = { vm.refreshRoutesNow() }) { Text("Probe & Re-Evaluate Routes") }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Routing Policy, STUN & TURN Servers", style = MaterialTheme.typography.titleMedium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Prefer LAN / Hotspot over WAN")
                        Switch(checked = settings.preferLanOverWan, onCheckedChange = { vm.setNetworkPrefs(it, settings.allowTurnRelayFallback) })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Allow TURN Relay Fallback")
                        Switch(checked = settings.allowTurnRelayFallback, onCheckedChange = { vm.setNetworkPrefs(settings.preferLanOverWan, it) })
                    }
                    OutlinedTextField(value = serverUrl, onValueChange = { serverUrl = it }, label = { Text("Custom Signaling Server URL (Optional)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = stunUrl, onValueChange = { stunUrl = it }, label = { Text("Primary STUN URL") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = turnUrl, onValueChange = { turnUrl = it }, label = { Text("TURN Server URL (e.g. turn:host:3478)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = turnUser, onValueChange = { turnUser = it }, label = { Text("TURN Username") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = turnCred, onValueChange = { turnCred = it }, label = { Text("TURN Credential") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        vm.setSignalingUrl(serverUrl)
                        vm.setStunUrl(stunUrl)
                        vm.setTurnConfig(turnUrl, turnUser, turnCred)
                    }) { Text("Apply Server Endpoints") }
                }
            }
        }

        item { Text("Per-Contact Live Routes", style = MaterialTheme.typography.titleMedium) }
        items(contacts.filter { it.pairingStatus == PairingStatus.APPROVED.name }, key = { it.peerId }) { c ->
            val route = runCatching { ConnectionType.valueOf(c.connectionType) }.getOrDefault(ConnectionType.OFFLINE)
            Card(shape = RoundedCornerShape(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(c.displayName, style = MaterialTheme.typography.titleMedium)
                        Text("${c.activeRouteDetail} • Quality ${c.qualityScore}%", style = MaterialTheme.typography.bodyMedium)
                    }
                    ConnectionTypeBadge(route, c.latencyMs)
                }
            }
        }

        item { Text("Live Transition Log", style = MaterialTheme.typography.titleMedium) }
        items(transitions, key = { it.eventId }) { tr ->
            Card(shape = RoundedCornerShape(12.dp)) {
                ListItem(
                    headlineContent = { Text(tr.summary) },
                    supportingContent = { Text("${tr.routeDetail} • Latency: ${tr.latencyMs?.let { "${it}ms" } ?: "--"}") }
                )
            }
        }
    }
}

@Composable
fun GoogleBackupScreen(vm: PulseViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val progress by vm.backupProgress.collectAsState()
    val history by vm.backupHistory.collectAsState()

    var emailInput by remember(settings.googleAccountEmail) { mutableStateOf(settings.googleAccountEmail) }
    var tokenInput by remember(settings.googleAccessToken) { mutableStateOf(settings.googleAccessToken) }
    var showAdvancedToken by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }

    val googleAccountPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val pickedEmail = res.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)?.trim().orEmpty()
        if (pickedEmail.isNotBlank()) {
            emailInput = pickedEmail
            vm.connectGoogleAccount(pickedEmail, tokenInput.trim())
        }
    }

    val localRestorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && passphrase.length >= 8) {
            scope.launch {
                val bytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull() ?: return@launch
                vm.container.backupManager.restoreFromEncryptedBundle(bytes, passphrase)
                    .onSuccess { vm.postBanner(it) }
                    .onFailure { vm.postBanner("Restore error: ${it.message}") }
            }
        } else if (uri != null) {
            vm.postBanner("Enter your 8+ char recovery passphrase first")
        }
    }

    val localExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null && passphrase.length >= 8) {
            scope.launch {
                vm.container.backupManager.createEncryptedBackupBundle(
                    passphrase,
                    settings.backupIncludeMedia,
                    settings.backupExcludeLargeFiles
                ).onSuccess { (bytes, _) ->
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        vm.postBanner("Saved AES-256-GCM encrypted backup bundle locally")
                    }.onFailure { err ->
                        vm.postBanner("Failed to write backup file: ${err.message}")
                    }
                }.onFailure { vm.postBanner("Export failed: ${it.message}") }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Google Account Backup & Restore", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Backups are compressed and encrypted with AES-256-GCM using your recovery passphrase before uploading to Google Drive appDataFolder.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (settings.googleAccountEmail.isNotBlank()) "Connected: ${settings.googleAccountEmail}"
                    else "No Google Account connected",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Button(
                    onClick = {
                        val intent = android.accounts.AccountManager.newChooseAccountIntent(
                            null, null, arrayOf("com.google"), null, null, null, null
                        )
                        runCatching { googleAccountPicker.launch(intent) }
                            .onFailure { vm.postBanner("Enter your Google email below to connect") }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.AccountCircle, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Sign in / Pick Google Account")
                }
                OutlinedTextField(
                    value = emailInput,
                    onValueChange = { emailInput = it },
                    label = { Text("Google Account Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = { showAdvancedToken = !showAdvancedToken }) {
                    Text(if (showAdvancedToken) "Hide Advanced Drive OAuth Token" else "Optional: Cloud Drive OAuth Token")
                }
                if (showAdvancedToken) {
                    OutlinedTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = { Text("Google OAuth2 Access Token (Drive appDataFolder scope)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = emailInput.trim().contains("@"),
                        onClick = { vm.connectGoogleAccount(emailInput.trim(), tokenInput.trim()) }
                    ) { Text("Save Account") }
                    if (settings.googleAccountEmail.isNotBlank()) {
                        OutlinedButton(onClick = {
                            emailInput = ""
                            tokenInput = ""
                            vm.connectGoogleAccount("", "")
                        }) { Text("Disconnect") }
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Backup Settings & Encryption", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Recovery Passphrase (min 8 chars)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Automatic Backup")
                    Switch(settings.autoBackupEnabled, { vm.setBackupPrefs(it, settings.backupWifiOnly, settings.backupIncludeMedia, settings.backupExcludeLargeFiles) })
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Wi-Fi Only")
                    Switch(settings.backupWifiOnly, { vm.setBackupPrefs(settings.autoBackupEnabled, it, settings.backupIncludeMedia, settings.backupExcludeLargeFiles) })
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Include Media & Attachments")
                    Switch(settings.backupIncludeMedia, { vm.setBackupPrefs(settings.autoBackupEnabled, settings.backupWifiOnly, it, settings.backupExcludeLargeFiles) })
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Exclude Large Files (>10MB)")
                    Switch(settings.backupExcludeLargeFiles, { vm.setBackupPrefs(settings.autoBackupEnabled, settings.backupWifiOnly, settings.backupIncludeMedia, it) })
                }

                if (progress.running) {
                    LinearProgressIndicator(progress = { progress.progressFraction }, modifier = Modifier.fillMaxWidth())
                    Text(progress.stage, style = MaterialTheme.typography.bodyMedium)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = passphrase.length >= 8 && !progress.running && settings.googleAccountEmail.isNotBlank(),
                        onClick = { vm.runGoogleBackupNow(passphrase) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Backup Account") }
                    OutlinedButton(
                        enabled = passphrase.length >= 8,
                        onClick = { localExportLauncher.launch("pulseshare_${System.currentTimeMillis()}.psbak") },
                        modifier = Modifier.weight(1f)
                    ) { Text("Export Encrypted") }
                }
                OutlinedButton(
                    onClick = { localRestorePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Restore from Encrypted Bundle (.psbak)") }
            }
        }

        if (history.isNotEmpty()) {
            Text("Backup History", style = MaterialTheme.typography.titleMedium)
            history.forEach { bk ->
                Card(shape = RoundedCornerShape(14.dp)) {
                    ListItem(
                        headlineContent = { Text("${bk.googleEmail} • ${bk.sizeBytes / 1024} KB") },
                        supportingContent = { Text("SHA256: ${bk.checksumSha256.take(20)}...") },
                        trailingContent = {
                            TextButton(enabled = passphrase.length >= 8, onClick = {
                                vm.restoreFromDriveBackup(bk.driveFileId, passphrase)
                            }) { Text("Restore") }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun PrivacySecurityScreen(vm: PulseViewModel) {
    val settings by vm.settings.collectAsState()
    val contacts by vm.contacts.collectAsState()

    var appLockOn by remember(settings.appLockEnabled) { mutableStateOf(settings.appLockEnabled) }
    var pinText by remember(settings.appLockPin) { mutableStateOf(settings.appLockPin) }
    var biometricOn by remember(settings.appLockBiometricEnabled) { mutableStateOf(settings.appLockBiometricEnabled) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Privacy & Security", style = MaterialTheme.typography.headlineMedium)

        // App Lock Card
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("App Lock Security", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Protect app with 4-digit PIN and Biometrics", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = appLockOn,
                        onCheckedChange = { checked ->
                            appLockOn = checked
                            if (!checked) {
                                vm.setAppLock(enabled = false, pin = "", biometric = false)
                            }
                        }
                    )
                }

                if (appLockOn) {
                    OutlinedTextField(
                        value = pinText,
                        onValueChange = { if (it.length <= 4 && it.all { ch -> ch.isDigit() }) pinText = it },
                        label = { Text("4-Digit Security PIN") },
                        placeholder = { Text("e.g. 1234") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Unlock with Fingerprint / Face", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = biometricOn, onCheckedChange = { biometricOn = it })
                    }
                    Button(
                        onClick = {
                            if (pinText.length == 4) {
                                vm.setAppLock(enabled = true, pin = pinText, biometric = biometricOn)
                            } else {
                                vm.postBanner("PIN must be exactly 4 digits.")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Lock, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save App Lock Settings")
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Cryptographic Verification", style = MaterialTheme.typography.titleMedium)
                Text("Peer ID: ${vm.identity.peerId}", fontFamily = FontFamily.Monospace)
                Text("Hardware Token: ${vm.container.crypto.getHardwareDeviceId()}", fontFamily = FontFamily.Monospace)
                Text("Ed25519 Signing Key: ${vm.identity.ed25519PublicKeyB64.take(28)}...")
                Text("X25519 Key Exchange: ${vm.identity.x25519PublicKeyB64.take(28)}...")
                Text("Local Database: SQLCipher AES-256 (Key wrapped by AndroidKeyStore)")
            }
        }

        Card(shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Send Read Receipts")
                    Switch(settings.readReceiptsEnabled, { vm.setPrivacy(it, settings.typingIndicatorsEnabled, false) })
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Share Typing Indicators")
                    Switch(settings.typingIndicatorsEnabled, { vm.setPrivacy(settings.readReceiptsEnabled, it, false) })
                }
            }
        }

        val blockedOrRevoked = contacts.filter { it.pairingStatus == PairingStatus.BLOCKED.name || it.pairingStatus == PairingStatus.REVOKED.name }
        if (blockedOrRevoked.isNotEmpty()) {
            Text("Blocked / Revoked Peers", style = MaterialTheme.typography.titleMedium)
            blockedOrRevoked.forEach { c ->
                Card(shape = RoundedCornerShape(12.dp)) {
                    ListItem(
                        headlineContent = { Text(c.displayName) },
                        supportingContent = { Text("${c.pairingStatus} • ${c.peerId}") },
                        trailingContent = {
                            TextButton(onClick = { vm.approvePeer(c.peerId) }) { Text("Re-Approve") }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    vm: PulseViewModel,
    onNavigate: (String) -> Unit
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    var displayName by remember(settings.displayName) { mutableStateOf(settings.displayName) }
    val tokens = PulseTheme.tokens

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val dest = java.io.File(context.filesDir, "profile_avatar_${System.currentTimeMillis()}.jpg")
                context.contentResolver.openInputStream(uri)?.use { inp ->
                    dest.outputStream().use { out -> inp.copyTo(out) }
                }
                vm.setAvatarUri(dest.absolutePath)
            }.onFailure {
                vm.postBanner("Failed to update profile picture")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.canvasBackground)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.heroGradient)
                .padding(horizontal = 16.dp, vertical = 20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Text("Profile, appearance & encrypted backup", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        // Profile Pill Card
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass)
        ) {
            var editingProfile by remember { mutableStateOf(false) }
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(tokens.heroGradient)
                            .border(1.5.dp, tokens.accentPrimary, CircleShape)
                            .clickable { avatarPicker.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        val avatarFile = settings.avatarUri.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
                        if (avatarFile != null && avatarFile.exists()) {
                            coil.compose.AsyncImage(
                                model = avatarFile,
                                contentDescription = "Profile Picture",
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(CircleShape)
                            )
                        } else {
                            Text(
                                (displayName.ifBlank { settings.username.ifBlank { "P" } }).take(1).uppercase(),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = tokens.accentPrimary
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            displayName.ifBlank { settings.username.ifBlank { "PulseShare User" } },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "• @${settings.username.ifBlank { "user" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { avatarPicker.launch("image/*") }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.PhotoCamera, "Photo", tint = tokens.accentPrimary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { editingProfile = !editingProfile }, modifier = Modifier.size(34.dp)) {
                        Icon(if (editingProfile) Icons.Default.Close else Icons.Default.Edit, "Edit Name", tint = tokens.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
                androidx.compose.animation.AnimatedVisibility(visible = editingProfile) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("Display Name") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                vm.registerIdentity(settings.username.ifBlank { "user" }, displayName, settings.bio) {
                                    editingProfile = false
                                    vm.postBanner("Profile updated")
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Save", color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
                    }
                }
            }
        }

        // Segmented System | Light | Dark Pill Bar
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    ThemePreference.SYSTEM to "System",
                    ThemePreference.LIGHT to "Light",
                    ThemePreference.DARK to "Dark"
                ).forEach { (pref, label) ->
                    val selected = settings.themePreference == pref
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .then(
                                if (selected) Modifier.background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(CyanBright, VioletAccent)))
                                else Modifier.background(Color.Transparent)
                            )
                            .clickable { vm.setTheme(pref) }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) Color.White else tokens.textSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        // Google Account Backup Card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.CloudUpload, null, tint = tokens.accentPrimary, modifier = Modifier.size(20.dp))
                        Text("Google Account Backup", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = tokens.accentPrimary.copy(alpha = 0.14f),
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.accentPrimary.copy(alpha = 0.45f))
                    ) {
                        Text(
                            "AES-256-GCM Encrypted",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Text(
                    if (settings.googleAccountEmail.isNotBlank()) "Connected: ${settings.googleAccountEmail}"
                    else "Encrypted cloud backup & restore via Google Drive",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { onNavigate("google_backup") },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Backup", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Surface(
                        onClick = { onNavigate("google_backup") },
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.surfaceElevated,
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("Restore", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                        }
                    }
                }
            }
        }

        val items = listOf(
            Triple("Privacy & Security", Icons.Default.Security, "privacy_security"),
            Triple("Connection Manager", Icons.Default.Hub, "connection_manager"),
            Triple("Received Files", Icons.Default.FolderCopy, "received_files")
        )
        items.forEach { (label, icon, route) ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = tokens.surfaceCard,
                border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass),
                onClick = { onNavigate(route) }
            ) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(label, color = tokens.textPrimary, fontWeight = FontWeight.Medium) },
                    leadingContent = { Icon(icon, null, tint = tokens.accentPrimary) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, null, tint = tokens.textMuted) }
                )
            }
        }

        // About PulseShare Card (Developer & Official Website)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "About PulseShare",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.textPrimary
                )
                Text(
                    "Developer: Sharyar Sohail",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textSecondary
                )
                Text(
                    "Version: ${com.sharyar.pulseshare.BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pulseshare.blogspot.com")))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Official Website", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pulseshare.blogspot.com")))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Online Portal", maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun PcWebPortalScreen(vm: PulseViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by vm.hotspotState.collectAsState()
    val tokens = PulseTheme.tokens
    var selectedMode by remember { mutableIntStateOf(0) } // 0 = PC Web, 1 = Hotspot APK

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.canvasBackground)
    ) {
        Surface(
            color = Color.Transparent,
            modifier = Modifier.fillMaxWidth().background(tokens.heroGradient)
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Web & Hotspot Portal", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = tokens.surfaceCard,
                    border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(4.dp)) {
                        listOf("PC Web", "Hotspot APK").forEachIndexed { idx, label ->
                            val sel = selectedMode == idx
                            Surface(
                                onClick = { selectedMode = idx },
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) tokens.accentPrimary else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    label,
                                    color = if (sel) Color(0xFF041627) else tokens.textSecondary,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth(),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }

        if (selectedMode == 1) {
            HotspotShareScreen(vm, embedded = true)
        } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        Text(
            "Use your phone as the live middle server for PC-to-Mobile and cross-region PC-to-PC communication. Stops automatically when you stop the server.",
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.textSecondary
        )

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!state.active) {
                    Button(
                        onClick = {
                            runCatching { ContextCompat.startForegroundService(context, Intent(context, HotspotShareService::class.java)) }
                            vm.startPcWebPortal()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.LaptopMac, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Start PC Web & Public Link")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "🟢 Mobile Server Active",
                            color = tokens.accentSuccess,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                vm.stopHotspotApkShare()
                                runCatching { context.stopService(Intent(context, HotspotShareService::class.java)) }
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.accentDanger)
                        ) {
                            Text("Stop Server", maxLines = 1, softWrap = false)
                        }
                    }

                    // 6-Digit Key Card
                    if (state.securityPin.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = tokens.surfaceElevated,
                            border = androidx.compose.foundation.BorderStroke(1.2.dp, tokens.accentPrimary.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("🔑 Enter the Key (Web Portal PIN)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                Text(
                                    state.securityPin,
                                    style = MaterialTheme.typography.headlineLarge.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = 6.sp
                                    ),
                                    color = tokens.accentPrimary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        clipboard.setText(AnnotatedString(state.securityPin))
                                        vm.postBanner("6-digit Key copied!")
                                    }) { Text("Copy Key") }
                                    TextButton(onClick = {
                                        vm.refreshHotspotSecurityPin()
                                        vm.postBanner("New 6-digit Key generated")
                                    }) { Text("New Key") }
                                }
                            }
                        }
                    }

                    // Public Communication Link Card
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = tokens.surfaceElevated,
                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.accentSuccess.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("🌐 Public Communication Link (Any Region)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tokens.accentSuccess)
                            Text(
                                "Share this link with PCs anywhere. Both PCs open it, enter your 6-digit key, and click each other's 6-digit code to chat live while your phone is online.",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                            if (state.publicCommBusy) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = tokens.accentPrimary)
                                    Text("Generating live communication link...", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                }
                            } else if (state.publicCommUrl.isNotBlank()) {
                                Text(state.publicCommUrl, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = tokens.accentPrimary, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(state.publicCommUrl))
                                            vm.postBanner("Public Communication Link copied!")
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text("Copy Link", maxLines = 1, softWrap = false)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, "Join my live PulseShare PC Web portal:\n${state.publicCommUrl}\nKey: ${state.securityPin}")
                                            }
                                            runCatching { context.startActivity(Intent.createChooser(share, "Share Public Link")) }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Share, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text("Share", maxLines = 1, softWrap = false)
                                    }
                                }
                            } else {
                                OutlinedButton(onClick = { vm.generatePublicCommLink() }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Generate Public Communication Link")
                                }
                            }
                        }
                    }

                    // Local Wi-Fi URLs + QR
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        QrCodeImage(state.qrPayload, sizeDp = 170)
                        Spacer(Modifier.height(6.dp))
                        Text("Local Wi-Fi / LAN Portal:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(state.serverUrl, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        state.lanUrls.filter { it != state.serverUrl }.forEach { u ->
                            Text(u, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = tokens.textSecondary)
                        }
                    }

                    // Public APK Link (separate)
                    if (state.publicUrl.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = tokens.surfaceElevated,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("📱 Public APK Download Link", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                                Text(state.publicUrl, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = tokens.accentPrimary)
                                TextButton(onClick = {
                                    clipboard.setText(AnnotatedString(state.publicUrl))
                                    vm.postBanner("APK Link copied!")
                                }) { Text("Copy APK Link") }
                            }
                        }
                    }

                    if (state.recentClients.isNotEmpty()) {
                        Text("Live Activity:", style = MaterialTheme.typography.titleSmall)
                        state.recentClients.takeLast(5).forEach { c ->
                            Text("• $c", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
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
fun NearbyRadarScreen(
    vm: PulseViewModel,
    onOpenChat: (String) -> Unit,
    onNavigate: (String) -> Unit
) {
    val nearbyLocal by vm.nearbyLocalPeers.collectAsState()
    val btPeers by vm.container.btEngine.connectedPeers.collectAsState()
    val webClients by vm.container.hotspotApkServer.activeWebClients.collectAsState()
    val relayedWebServers by vm.relayedWebServers.collectAsState()
    val contacts by vm.contacts.collectAsState()
    val tokens = PulseTheme.tokens
    var isScanning by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        vm.container.lanEngine.start()
        vm.container.btEngine.start()
        vm.refreshRoutesNow()
        kotlinx.coroutines.delay(4000)
        isScanning = false
    }

    val localOnlineContacts = remember(contacts) {
        contacts.filter {
            it.connectionType == ConnectionType.LAN.name ||
                it.connectionType == ConnectionType.HOTSPOT.name ||
                it.connectionType == ConnectionType.BLUETOOTH.name
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.canvasBackground)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Nearby Radar", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                Text(
                    if (isScanning) "Scanning Wi-Fi, Hotspot & Bluetooth..." else "Scan complete • ${nearbyLocal.size + btPeers.size + webClients.size + localOnlineContacts.size} nearby node(s)",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isScanning) tokens.accentPrimary else tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = {
                    isScanning = true
                    vm.container.lanEngine.start()
                    vm.container.btEngine.start()
                    vm.refreshRoutesNow()
                },
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (tokens.isDark) NeonCyan else Color(0xFF0284C7)),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text("Scan", color = if (tokens.isDark) Color.Black else Color.White, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }

        // Animated Concentric Radar Sweep Card
        val radarInf = androidx.compose.animation.core.rememberInfiniteTransition(label = "radarSweep")
        val sweepAngle by radarInf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = androidx.compose.animation.core.tween(2400, easing = androidx.compose.animation.core.LinearEasing)
            ),
            label = "sweepAngle"
        )
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.borderGlass),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(modifier = Modifier.size(136.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f
                        val ringCol = Color(0xFF00E5FF)
                        val greenCol = Color(0xFF10B981)
                        listOf(0.32f, 0.62f, 0.94f).forEach { frac ->
                            drawCircle(
                                color = ringCol.copy(alpha = 0.28f),
                                radius = r * frac,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f)
                            )
                        }
                        if (isScanning) {
                            drawArc(
                                brush = androidx.compose.ui.graphics.Brush.sweepGradient(
                                    listOf(Color.Transparent, greenCol.copy(alpha = 0.45f), ringCol.copy(alpha = 0.65f))
                                ),
                                startAngle = sweepAngle,
                                sweepAngle = 72f,
                                useCenter = true
                            )
                        }
                        drawCircle(color = ringCol, radius = 6f)
                        if (nearbyLocal.isNotEmpty() || webClients.isNotEmpty() || btPeers.isNotEmpty()) {
                            drawCircle(color = greenCol, radius = 6f, center = androidx.compose.ui.geometry.Offset(center.x + r * 0.45f, center.y - r * 0.35f))
                            drawCircle(color = ringCol, radius = 5f, center = androidx.compose.ui.geometry.Offset(center.x - r * 0.50f, center.y + r * 0.25f))
                        }
                    }
                }
                Text(
                    "${nearbyLocal.size} LAN/Hotspot • ${btPeers.size} Bluetooth • ${webClients.size + relayedWebServers.size} Web/PC • ${localOnlineContacts.size} Friends",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (nearbyLocal.isEmpty() && btPeers.isEmpty() && webClients.isEmpty() && relayedWebServers.isEmpty() && localOnlineContacts.isEmpty()) {
            Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = tokens.surfaceCard)) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No nearby devices detected yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Make sure the other device has PulseShare open on the same Wi-Fi, Hotspot, or Bluetooth, then tap Scan or Pair via QR / 6-digit Code.",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                    Button(onClick = { onNavigate("pairing") }) {
                        Icon(Icons.Default.QrCode2, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pair with Code / QR")
                    }
                }
            }
        } else {
            relayedWebServers.forEach { rws ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = tokens.surfaceCard,
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass)
                ) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = {
                            Text(
                                "${rws.hostName} (PC Server via BT)",
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = {
                            Text(
                                "PIN: ${rws.securityPin} • ${rws.publicCommUrl.ifBlank { rws.serverUrl }}",
                                color = tokens.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingContent = {
                            Icon(Icons.Default.Computer, null, tint = NeonCyan)
                        },
                        trailingContent = {
                            Button(
                                onClick = {
                                    vm.pairWithInput(rws.securityPin) { res ->
                                        if (res.isSuccess) onOpenChat(rws.hostPeerId)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) { Text("Connect", maxLines = 1, softWrap = false) }
                        }
                    )
                }
            }

            nearbyLocal.values.forEach { lp ->
                val paired = contacts.firstOrNull { it.peerId == lp.peerId }
                val isApproved = paired?.pairingStatus == PairingStatus.APPROVED.name
                val isPendingIn = paired?.pairingStatus == PairingStatus.PENDING_INCOMING.name || paired?.pairingStatus == PairingStatus.PENDING.name
                val isPendingOut = paired?.pairingStatus == PairingStatus.PENDING_OUTBOUND.name
                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = tokens.surfaceCard)) {
                    ListItem(
                        headlineContent = {
                            Text(
                                lp.displayName.ifBlank { lp.username },
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = {
                            Text(
                                "${if (lp.isHotspotSubnet) "Hotspot" else "LAN"} • ${lp.host}" + (lp.rttMs?.let { " • ${it}ms" } ?: ""),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingContent = {
                            Icon(if (lp.isHotspotSubnet) Icons.Default.WifiTethering else Icons.Default.Wifi, null, tint = NeonGreen)
                        },
                        trailingContent = {
                            when {
                                isApproved -> Button(
                                    onClick = { onOpenChat(lp.peerId) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) { Text("Chat", maxLines = 1, softWrap = false) }
                                isPendingIn -> Button(
                                    onClick = {
                                        vm.approvePeer(lp.peerId)
                                        vm.postBanner("Friend request accepted!")
                                    },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) { Text("Accept", maxLines = 1, softWrap = false) }
                                isPendingOut -> OutlinedButton(
                                    onClick = {
                                        vm.sendFriendRequestToNearbyPeer(lp.peerId, lp.displayName, lp.username)
                                        vm.postBanner("Friend request re-sent!")
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) { Text("Requested", maxLines = 1, softWrap = false) }
                                else -> Button(
                                    onClick = {
                                        vm.sendFriendRequestToNearbyPeer(lp.peerId, lp.displayName, lp.username)
                                        vm.postBanner("Friend request sent to ${lp.displayName.ifBlank { lp.username }}!")
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) { Text("Send Request", maxLines = 1, softWrap = false) }
                            }
                        }
                    )
                }
            }

            btPeers.values.forEach { bp ->
                val paired = contacts.firstOrNull { it.peerId == bp.peerId }
                val isApproved = paired?.pairingStatus == PairingStatus.APPROVED.name
                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = tokens.surfaceCard)) {
                    ListItem(
                        headlineContent = { Text(bp.displayName.ifBlank { bp.deviceAddress }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("Bluetooth Direct • ${bp.deviceAddress}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { Icon(Icons.Default.BluetoothConnected, null, tint = NeonCyan) },
                        trailingContent = {
                            Button(
                                onClick = {
                                    if (isApproved) onOpenChat(bp.peerId)
                                    else {
                                        vm.sendFriendRequestToNearbyPeer(bp.peerId, bp.displayName, bp.deviceAddress)
                                        vm.postBanner("Friend request sent!")
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(if (isApproved) "Chat" else "Send Request", maxLines = 1, softWrap = false)
                            }
                        }
                    )
                }
            }

            webClients.forEach { wc ->
                val webIpId = "web_${wc.ip.trim().replace('.', '_').replace(':', '_')}"
                val paired = contacts.firstOrNull { it.peerId == webIpId || it.peerId == wc.clientId }
                val targetPeerId = paired?.peerId ?: webIpId
                val isApproved = paired?.pairingStatus == PairingStatus.APPROVED.name
                val isPendingIn = paired?.pairingStatus == PairingStatus.PENDING_INCOMING.name || paired?.pairingStatus == PairingStatus.PENDING.name
                val isPendingOut = paired?.pairingStatus == PairingStatus.PENDING_OUTBOUND.name
                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = tokens.surfaceCard)) {
                    ListItem(
                        headlineContent = {
                            Text(
                                wc.displayName,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = {
                            Text(
                                "Web / PC Portal • ${wc.ip}" + (wc.pcCode?.let { " • Code $it" } ?: ""),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingContent = {
                            Icon(Icons.Default.LaptopMac, null, tint = NeonCyan)
                        },
                        trailingContent = {
                            when {
                                isApproved -> Button(
                                    onClick = { onOpenChat(targetPeerId) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) { Text("Chat", maxLines = 1, softWrap = false) }
                                isPendingIn -> Button(
                                    onClick = {
                                        vm.approvePeer(targetPeerId)
                                        vm.postBanner("Web/PC friend request accepted!")
                                    },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) { Text("Accept", maxLines = 1, softWrap = false) }
                                isPendingOut -> OutlinedButton(
                                    onClick = {
                                        vm.sendFriendRequestToNearbyPeer(targetPeerId, wc.displayName, wc.pcCode ?: wc.ip)
                                        vm.postBanner("Friend request re-sent!")
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) { Text("Requested", maxLines = 1, softWrap = false) }
                                else -> Button(
                                    onClick = {
                                        vm.sendFriendRequestToNearbyPeer(targetPeerId, wc.displayName, wc.pcCode ?: wc.ip)
                                        vm.postBanner("Friend request sent to ${wc.displayName}!")
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) { Text("Send Request", maxLines = 1, softWrap = false) }
                            }
                        }
                    )
                }
            }

            localOnlineContacts.filter { c -> !nearbyLocal.containsKey(c.peerId) }.forEach { c ->
                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = tokens.surfaceCard)) {
                    ListItem(
                        headlineContent = { Text(c.displayName, fontWeight = FontWeight.Bold) },
                        supportingContent = { Text("${c.connectionType} • ${c.activeRouteDetail}") },
                        leadingContent = { Icon(Icons.Default.Devices, null, tint = NeonGreen) },
                        trailingContent = {
                            Button(onClick = { onOpenChat(c.peerId) }) { Text("Open Chat") }
                        }
                    )
                }
            }
        }
    }
}
