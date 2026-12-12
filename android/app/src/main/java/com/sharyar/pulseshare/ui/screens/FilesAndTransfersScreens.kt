package com.sharyar.pulseshare.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.sharyar.pulseshare.ui.theme.*
import com.sharyar.pulseshare.data.local.ReceivedFileEntity
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.DualShareLinks
import com.sharyar.pulseshare.domain.model.FileCategory
import com.sharyar.pulseshare.domain.model.TransferStatus
import com.sharyar.pulseshare.ui.PulseViewModel
import com.sharyar.pulseshare.ui.components.ConnectionTypeBadge
import com.sharyar.pulseshare.ui.components.DualShareLinksDialog
import com.sharyar.pulseshare.ui.components.EmptyStateCard
import com.sharyar.pulseshare.ui.components.PeerAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun FileTransfersScreen(vm: PulseViewModel) {
    val transfers by vm.transfers.collectAsState()
    val contacts by vm.contacts.collectAsState()
    var selectedPeerId by remember { mutableStateOf<String?>(null) }
    var showPeerChooser by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val peer = selectedPeerId ?: contacts.firstOrNull()?.peerId
        if (uris.isNotEmpty() && peer != null) {
            vm.sendMultipleFiles(peer, uris)
            vm.postBanner(if (uris.size == 1) "Queued 1 file for transfer..." else "Queued ${uris.size} files for sequential transfer...")
        }
    }

    if (showPeerChooser) {
        AlertDialog(
            onDismissRequest = { showPeerChooser = false },
            title = { Text("Select Recipient Contact", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    contacts.forEach { c ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedPeerId = c.peerId
                                    showPeerChooser = false
                                    picker.launch(arrayOf("*/*"))
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PeerAvatar(c.displayName, true, peerId = c.peerId)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(c.displayName, fontWeight = FontWeight.Bold)
                                Text("@${c.username}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPeerChooser = false }) { Text("Cancel") }
            }
        )
    }

    val tokens = PulseTheme.tokens
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.canvasBackground)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(tokens.heroGradient)
                .padding(horizontal = 16.dp, vertical = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("File Transfers", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
                    Text("Direct LAN, Hotspot & E2EE Transfers", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                }
                if (contacts.isNotEmpty()) {
                    Button(
                        onClick = {
                            if (contacts.size == 1) {
                                selectedPeerId = contacts.first().peerId
                                picker.launch(arrayOf("*/*"))
                            } else {
                                showPeerChooser = true
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text("Send File", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        if (transfers.isEmpty()) {
            EmptyStateCard(
                Icons.Default.SwapVert,
                "No active or recent transfers",
                "Send images, videos, PDFs, ZIPs, or large files directly over Wi-Fi, Hotspot, or Internet."
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(transfers, key = { it.transferId }) { t ->
                    val progress = if (t.totalBytes > 0) (t.transferredBytes.toFloat() / t.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                    val route = runCatching { ConnectionType.valueOf(t.transportRoute) }.getOrDefault(ConnectionType.LAN)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = tokens.surfaceCard,
                        border = androidx.compose.foundation.BorderStroke(0.8.dp, tokens.borderGlass)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(t.fileName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                ConnectionTypeBadge(route)
                            }
                            val speedText = when {
                                t.speedBytesPerSec >= 1024 * 1024 -> "%.2f MB/s".format(t.speedBytesPerSec / (1024.0 * 1024.0))
                                t.speedBytesPerSec > 0 -> "${t.speedBytesPerSec / 1024} KB/s"
                                else -> "--"
                            }
                            val remainingBytes = (t.totalBytes - t.transferredBytes).coerceAtLeast(0L)
                            val etaText = if (t.speedBytesPerSec > 0 && t.status == TransferStatus.TRANSFERRING.name) {
                                val sec = remainingBytes / t.speedBytesPerSec
                                if (sec >= 60) "${sec / 60}m ${sec % 60}s left" else "${sec}s left"
                            } else ""
                            val pathLabel = when (route) {
                                ConnectionType.RELAY -> "TURN Relay Fallback"
                                ConnectionType.DIRECT_P2P -> "Direct Connection"
                                ConnectionType.HOTSPOT -> "Direct Hotspot"
                                else -> "Direct LAN"
                            }
                            Text(
                                "${t.direction} • ${t.peerName} • ${t.status} • ${(t.transferredBytes / 1024)}/${(t.totalBytes / 1024)} KB",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "$pathLabel • Speed: $speedText${if (etaText.isNotBlank()) " • ETA $etaText" else ""}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (t.status == TransferStatus.TRANSFERRING.name) {
                                    TextButton(onClick = { vm.pauseTransfer(t.transferId) }) { Text("Pause") }
                                }
                                if (t.status == TransferStatus.PAUSED.name || t.status == TransferStatus.FAILED.name) {
                                    TextButton(onClick = { vm.resumeTransfer(t.transferId) }) { Text("Resume") }
                                }
                                if (t.status != TransferStatus.COMPLETED.name && t.status != TransferStatus.CANCELLED.name) {
                                    TextButton(onClick = { vm.cancelTransfer(t.transferId) }) { Text("Cancel") }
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
fun ReceivedFilesScreen(vm: PulseViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files by vm.receivedFiles.collectAsState()
    val fileManager = vm.container.receivedFileManager

    var selectedCategory by remember { mutableStateOf<FileCategory?>(null) }
    var search by remember { mutableStateOf("") }
    var sortNewestFirst by remember { mutableStateOf(true) }
    var previewImageItem by remember { mutableStateOf<ReceivedFileEntity?>(null) }
    var previewVideoItem by remember { mutableStateOf<ReceivedFileEntity?>(null) }
    var renameTarget by remember { mutableStateOf<ReceivedFileEntity?>(null) }
    var safExportTarget by remember { mutableStateOf<ReceivedFileEntity?>(null) }
    var linkDialogTitle by remember { mutableStateOf<String?>(null) }
    var linkDialogLoading by remember { mutableStateOf(false) }
    var linkDialogResult by remember { mutableStateOf<DualShareLinks?>(null) }
    var showOptionsMenu by remember { mutableStateOf(false) }
    var showConfirmDeleteAllDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.pruneMissingReceivedFiles()
    }

    if (showConfirmDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDeleteAllDialog = false },
            title = { Text("Clear All Received Files?", fontWeight = FontWeight.Bold) },
            text = { Text("This will permanently delete all received files and clear your transfer history from device storage.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmDeleteAllDialog = false
                        vm.deleteAllReceivedFiles()
                    }
                ) {
                    Text("Delete All", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDeleteAllDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val anyFileLinkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val (fName, mime) = withContext(Dispatchers.IO) {
                    var name = "shared_file_${System.currentTimeMillis()}"
                    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
                    }
                    val safe = fileManager.sanitizeFileName(name)
                    val m = context.contentResolver.getType(uri) ?: "application/octet-stream"
                    safe to m
                }
                linkDialogTitle = fName
                linkDialogLoading = true
                linkDialogResult = null
                val copied = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "shared_links").apply { mkdirs() }
                    val out = File(dir, fName)
                    context.contentResolver.openInputStream(uri)?.use { inp ->
                        FileOutputStream(out).use { fos -> inp.copyTo(fos) }
                    }
                    out
                }
                linkDialogResult = vm.shareFileDualLinks(copied, fName, mime, includePublic = true)
                linkDialogLoading = false
            }
        }
    }

    val safLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val item = safExportTarget ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            fileManager.writeToSafUri(item, uri)
                .onSuccess { vm.postBanner("Saved ${item.fileName} to selected folder") }
                .onFailure { vm.postBanner("Export failed: ${it.message}") }
        }
        safExportTarget = null
    }

    val filtered = remember(files, selectedCategory, search, sortNewestFirst) {
        files.filter {
            it.filePath.isNotBlank() && File(it.filePath).exists() &&
                (selectedCategory == null || it.category == selectedCategory?.name) &&
                (search.isBlank() || it.fileName.contains(search, ignoreCase = true))
        }.let { list ->
            if (sortNewestFirst) list.sortedByDescending { it.receivedAtMs }
            else list.sortedBy { it.fileName.lowercase() }
        }
    }

    val tokens = PulseTheme.tokens
    Column(modifier = Modifier.fillMaxSize().background(tokens.canvasBackground)) {
        Surface(
            color = Color.Transparent,
            modifier = Modifier.fillMaxWidth().background(tokens.heroGradient)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Files & Links",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            FilledTonalButton(
                onClick = { anyFileLinkPicker.launch(arrayOf("*/*")) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Link, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share Link", maxLines = 1, softWrap = false)
            }
            Box {
                IconButton(onClick = { showOptionsMenu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Options")
                }
                DropdownMenu(
                    expanded = showOptionsMenu,
                    onDismissRequest = { showOptionsMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Clean Missing Files") },
                        leadingIcon = { Icon(Icons.Default.CleaningServices, null) },
                        onClick = {
                            showOptionsMenu = false
                            vm.pruneMissingReceivedFiles()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Clear All Files", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Default.DeleteSweep, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = {
                            showOptionsMenu = false
                            showConfirmDeleteAllDialog = true
                        }
                    )
                }
            }
        }
        }

        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Search received files...") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                FilterChip(
                    selected = sortNewestFirst,
                    onClick = { sortNewestFirst = !sortNewestFirst },
                    leadingIcon = { Icon(Icons.Default.SwapVert, null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (sortNewestFirst) "Newest" else "Name (A-Z)") }
                )
            }
            item {
                FilterChip(selected = selectedCategory == null, onClick = { selectedCategory = null }, label = { Text("All") })
            }
            items(FileCategory.entries) { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat.displayName) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            EmptyStateCard(
                Icons.Default.FolderOpen,
                "No received files yet",
                "Verified files received via Wi-Fi, Hotspot, or Internet appear here organized by category."
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filtered, key = { it.fileId }) { item ->
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = PulseTheme.tokens.surfaceCard,
                        border = androidx.compose.foundation.BorderStroke(1.dp, PulseTheme.tokens.borderGlass)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (item.category == FileCategory.IMAGES.name) {
                                    AsyncImage(
                                        model = File(item.filePath),
                                        contentDescription = item.fileName,
                                        modifier = Modifier.size(56.dp).clickable { previewImageItem = item }
                                    )
                                } else {
                                    Icon(Icons.Default.InsertDriveFile, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.fileName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${item.extension.uppercase()} • ${item.sizeBytes / 1024} KB • From ${item.senderName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (item.category == FileCategory.APPLICATIONS.name) {
                                Text(
                                    "APK Security Notice: Never auto-installed. Verify sender before tapping Open.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (item.category == FileCategory.IMAGES.name) {
                                    item {
                                        FilledTonalButton(onClick = { previewImageItem = item }) { Text("Preview") }
                                    }
                                    item {
                                        OutlinedButton(onClick = {
                                            fileManager.saveToGallery(item)
                                                .onSuccess { vm.postBanner("Saved image to Gallery") }
                                                .onFailure { vm.postBanner("Gallery save failed: ${it.message}") }
                                        }) { Text("Save to Gallery") }
                                    }
                                } else if (item.category == FileCategory.VIDEOS.name) {
                                    item {
                                        FilledTonalButton(onClick = { previewVideoItem = item }) { Text("Play Video") }
                                    }
                                    item {
                                        OutlinedButton(onClick = {
                                            fileManager.saveToGallery(item)
                                                .onSuccess { vm.postBanner("Saved video to Gallery") }
                                                .onFailure { vm.postBanner("Gallery save failed: ${it.message}") }
                                        }) { Text("Save to Gallery") }
                                    }
                                }
                                item {
                                    OutlinedButton(onClick = {
                                        fileManager.buildOpenFileIntent(item).onSuccess { intent ->
                                            runCatching { context.startActivity(intent) }.onFailure {
                                                vm.postBanner("No compatible application found to open .${item.extension}")
                                            }
                                        }
                                    }) { Text("Open File") }
                                }
                                item {
                                    OutlinedButton(onClick = {
                                        fileManager.saveToDownloads(item)
                                            .onSuccess { vm.postBanner("Saved to Downloads/PulseShare") }
                                    }) { Text("Downloads") }
                                }
                                item {
                                    OutlinedButton(onClick = {
                                        safExportTarget = item
                                        safLauncher.launch(item.fileName)
                                    }) { Text("Save As") }
                                }
                                item {
                                    FilledTonalButton(onClick = {
                                        val srcFile = File(item.filePath)
                                        if (srcFile.exists()) {
                                            linkDialogTitle = item.fileName
                                            linkDialogLoading = true
                                            linkDialogResult = null
                                            scope.launch {
                                                linkDialogResult = vm.shareFileDualLinks(srcFile, item.fileName, item.mimeType, includePublic = true)
                                                linkDialogLoading = false
                                            }
                                        }
                                    }) { Text("LAN + Public Link") }
                                }
                                item {
                                    TextButton(onClick = {
                                        fileManager.buildShareFileIntent(item).onSuccess { context.startActivity(it) }
                                    }) { Text("Share") }
                                }
                                item {
                                    TextButton(onClick = { renameTarget = item }) { Text("Rename") }
                                }
                                item {
                                    TextButton(onClick = { scope.launch { fileManager.deleteFile(item) } }) {
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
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

    previewImageItem?.let { img ->
        Dialog(onDismissRequest = { previewImageItem = null }) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(model = File(img.filePath), contentDescription = img.fileName, modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(img.fileName, style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { previewImageItem = null }) { Text("Close") }
                }
            }
        }
    }

    previewVideoItem?.let { vid ->
        Dialog(onDismissRequest = { previewVideoItem = null }) {
            val player = remember(vid.filePath) {
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri(File(vid.filePath).toURI().toString()))
                    prepare()
                    playWhenReady = true
                }
            }
            DisposableEffect(Unit) { onDispose { player.release() } }
            Surface(shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    AndroidView(
                        factory = { ctx -> PlayerView(ctx).apply { this.player = player } },
                        modifier = Modifier.fillMaxWidth().height(320.dp)
                    )
                    TextButton(onClick = { previewVideoItem = null }, modifier = Modifier.align(Alignment.End)) {
                        Text("Close")
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        var newName by remember { mutableStateOf(target.fileName) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename File") },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it }) },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        fileManager.renameFile(target, newName)
                        renameTarget = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    linkDialogTitle?.let { fTitle ->
        DualShareLinksDialog(
            fileName = fTitle,
            loading = linkDialogLoading,
            links = linkDialogResult,
            onDismiss = {
                linkDialogTitle = null
                linkDialogResult = null
            }
        )
    }
}
