package com.sharyar.pulseshare.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sharyar.pulseshare.ui.PulseViewModel
import com.sharyar.pulseshare.ui.theme.*
import kotlinx.coroutines.delay

data class InfographicSlide(
    val icon: ImageVector,
    val title: String,
    val headline: String,
    val description: String,
    val color: Color,
    val badges: List<String>
)

@Composable
fun SplashScreen(onReady: (onboardingDone: Boolean) -> Unit, vm: PulseViewModel) {
    val settings by vm.settings.collectAsState()
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )

    LaunchedEffect(Unit) {
        delay(1100)
        onReady(settings.onboardingCompleted && settings.username.isNotBlank())
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF090E1A), Color(0xFF0F172A), Color(0xFF1E1B4B))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(136.dp)
                        .scale(pulseScale * 1.15f)
                        .clip(CircleShape)
                        .border(1.5.dp, CyanBright.copy(alpha = 0.25f), CircleShape)
                )
                Box(
                    modifier = Modifier
                        .size(114.dp)
                        .scale(pulseScale * 1.06f)
                        .clip(CircleShape)
                        .border(1.5.dp, VioletAccent.copy(alpha = 0.35f), CircleShape)
                )
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(CyanBright, VioletAccent))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Hub, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("PulseShare", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(6.dp))
            Text(
                "Direct Multi-Transport Network",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF94A3B8)
            )
            Spacer(Modifier.height(28.dp))
            CircularProgressIndicator(color = CyanBright, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        }
    }
}

@Composable
fun OnboardingScreen(onContinue: () -> Unit, vm: PulseViewModel) {
    var page by remember { mutableIntStateOf(0) }
    val slides = remember {
        listOf(
            InfographicSlide(
                icon = Icons.Default.WifiTethering,
                title = "Direct Wi-Fi Hotspot & LAN",
                headline = "Gigabit Phone-to-Phone (100–450 Mbps)",
                description = "Ultra high-speed file transfer, zero-latency 60fps screen sharing, and HD calling without touching mobile internet data or needing an external Wi-Fi router.",
                color = AmberHotspot,
                badges = listOf("Up to 450 Mbps", "Zero Mobile Data", "No Router Needed")
            ),
            InfographicSlide(
                icon = Icons.Default.Bluetooth,
                title = "Offline Bluetooth Mesh",
                headline = "100% Offline Communication",
                description = "Send encrypted messages, voice notes, and contacts anywhere on Earth with NO cell towers and NO internet. Automatically negotiates ultra-fast Wi-Fi when available.",
                color = Color(0xFF3B82F6),
                badges = listOf("Zero Infrastructure", "Offline Encrypted RF", "Auto Wi-Fi Upgrade")
            ),
            InfographicSlide(
                icon = Icons.Default.Public,
                title = "Worldwide Internet Tunnel (WAN)",
                headline = "Global E2EE Reach",
                description = "Seamlessly transitions to encrypted direct connections when friends are far away. Background notifications keep you in touch 24/7.",
                color = VioletAccent,
                badges = listOf("Global E2EE", "Direct Connect", "Always Connected")
            ),
            InfographicSlide(
                icon = Icons.Default.LaptopMac,
                title = "PC & Laptop Web Portal",
                headline = "Bidirectional Browser File Sharing",
                description = "Open the phone's local web portal in any computer browser on Wi-Fi or Hotspot to download files to your PC or upload files to your phone with zero cables.",
                color = EmeraldOnline,
                badges = listOf("Any Computer Browser", "No Cable Needed", "Bidirectional Upload/Download")
            ),
            InfographicSlide(
                icon = Icons.Default.Shield,
                title = "Permanent Mutual Recognition",
                headline = "Once Friends, Always Friends",
                description = "Hardware-backed Ed25519 cryptography recognizes paired friends automatically even after fresh app reinstalls, organizing all their received files into dedicated folders.",
                color = CyanBright,
                badges = listOf("Automatic Re-Detection", "Dedicated Friend Folders", "Ed25519 Keystore")
            )
        )
    }

    val currentSlide = slides[page]
    val tokens = PulseTheme.tokens
    val auroraBg = if (tokens.isDark) {
        Brush.verticalGradient(
            listOf(Color(0xFF072B49), Color(0xFF141036), Color(0xFF050811), Color(0xFF050811))
        )
    } else {
        Brush.verticalGradient(
            listOf(Color(0xFFBAE6FD), Color(0xFFDDD6FE), tokens.canvasBackground)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(auroraBg)
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${page + 1} of ${slides.size}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = {
                vm.completeOnboarding()
                onContinue()
            }) {
                Text("Skip", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
        }

        // Animated Slide Content inside frosted glass card
        AnimatedContent(
            targetState = currentSlide,
            transitionSpec = {
                (slideInHorizontally { width -> width / 2 } + fadeIn(tween(300)))
                    .togetherWith(slideOutHorizontally { width -> -width / 2 } + fadeOut(tween(300)))
            },
            label = "slide_anim",
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp)
        ) { slide ->
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = if (tokens.isDark) Color(0xCC101726) else tokens.surfaceCard,
                border = androidx.compose.foundation.BorderStroke(
                    0.8.dp,
                    if (tokens.isDark) Color(0x28FFFFFF) else tokens.borderGlass
                ),
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                // Animated Icon with Pulse Halo
                Box(
                    modifier = Modifier
                        .size(116.dp)
                        .clip(CircleShape)
                        .background(slide.color.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .clip(CircleShape)
                            .background(slide.color.copy(alpha = 0.28f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = slide.icon,
                            contentDescription = null,
                            tint = slide.color,
                            modifier = Modifier.size(46.dp)
                        )
                    }
                }

                Spacer(Modifier.height(28.dp))

                Text(
                    text = slide.title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = slide.headline,
                    style = MaterialTheme.typography.titleMedium,
                    color = slide.color,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(14.dp))

                Text(
                    text = slide.description,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )

                Spacer(Modifier.height(20.dp))

                // Feature Badges - Cleanly wrapped pills with softWrap=false so badges never squeeze vertically
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    maxItemsInEachRow = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                ) {
                    slide.badges.forEach { badge ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = slide.color.copy(alpha = 0.16f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, slide.color.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = slide.color,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }
    }

        // Bottom Navigation & Progress Dots
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                slides.indices.forEach { idx ->
                    val isSelected = idx == page
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 26.dp else 8.dp, 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            )
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            Button(
                onClick = {
                    if (page < slides.lastIndex) {
                        page++
                    } else {
                        vm.completeOnboarding()
                        onContinue()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    if (page < slides.lastIndex) "Continue" else "Get Started",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun IdentitySetupScreen(vm: PulseViewModel, onComplete: () -> Unit) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    var username by remember { mutableStateOf(settings.username) }
    var displayName by remember { mutableStateOf(settings.displayName) }
    var bio by remember { mutableStateOf(settings.bio) }
    var googleEmail by remember { mutableStateOf(settings.googleAccountEmail) }
    var signalingUrl by remember { mutableStateOf(settings.signalingBaseUrl) }
    var showAdvanced by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val googleAccountPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val pickedEmail = res.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)?.trim().orEmpty()
        if (pickedEmail.isNotBlank()) {
            googleEmail = pickedEmail
            val prefix = pickedEmail.substringBefore("@")
            val safeUser = prefix.filter { it.isLetterOrDigit() || it == '_' }.ifBlank { "user" }
            if (username.isBlank()) username = safeUser
            if (displayName.isBlank()) displayName = prefix.replaceFirstChar { it.uppercase() }
            vm.connectGoogleAccount(pickedEmail, "")
            statusMsg = "Google Account linked: $pickedEmail"
        }
    }

    val tokens = PulseTheme.tokens
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF072B49), Color(0xFF141036), Color(0xFF050811), Color(0xFF050811))
                )
            )
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(10.dp))

        // Glowing 3D-Style Squircle Hub Emblem
        Box(
            modifier = Modifier
                .size(92.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(CyanBright, VioletAccent)))
                .border(1.2.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Hub, contentDescription = null, tint = Color.White, modifier = Modifier.size(46.dp))
        }

        Text("Welcome to PulseShare", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Sign in with your Google Account for encrypted backups, or continue directly with a username.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        OutlinedButton(
            onClick = {
                val intent = android.accounts.AccountManager.newChooseAccountIntent(
                    null, null, arrayOf("com.google"), null, null, null, null
                )
                runCatching { googleAccountPicker.launch(intent) }
                    .onFailure { statusMsg = "No Google Account picker available; enter your username below." }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Default.AccountCircle, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(
                if (googleEmail.isNotBlank()) "Signed in: $googleEmail" else "Sign in with Google",
                fontWeight = FontWeight.Bold
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HorizontalDivider(modifier = Modifier.weight(1f))
            Text("OR CONTINUE WITH USERNAME", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(modifier = Modifier.weight(1f))
        }

        OutlinedTextField(
            value = username,
            onValueChange = { username = it.filter { c -> c.isLetterOrDigit() || c == '_' } },
            label = { Text("Username (Required)") },
            placeholder = { Text("e.g. sharyar") },
            leadingIcon = { Icon(Icons.Default.AlternateEmail, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            label = { Text("Display Name (Optional)") },
            placeholder = { Text(if (username.isNotBlank()) username else "Your Name") },
            leadingIcon = { Icon(Icons.Default.Person, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        OutlinedTextField(
            value = bio,
            onValueChange = { bio = it },
            label = { Text("Status / Bio (Optional)") },
            placeholder = { Text("Available for high-speed file transfer") },
            leadingIcon = { Icon(Icons.Default.Notes, null) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        // Advanced Server Settings Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { showAdvanced = !showAdvanced }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Settings, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text("Advanced Server Configuration", style = MaterialTheme.typography.titleSmall)
            }
            Icon(
                if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        AnimatedVisibility(visible = showAdvanced) {
            OutlinedTextField(
                value = signalingUrl,
                onValueChange = { signalingUrl = it },
                label = { Text("Custom Signaling Server URL") },
                placeholder = { Text("Leave blank for automatic default server") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
        }

        statusMsg?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                val cleanUser = username.trim()
                if (cleanUser.length < 3) {
                    statusMsg = "Username must be at least 3 characters."
                    return@Button
                }
                val cleanDisplay = displayName.trim().ifBlank { cleanUser }
                busy = true
                if (signalingUrl.isNotBlank()) {
                    vm.setSignalingUrl(signalingUrl.trim())
                }
                vm.registerIdentity(cleanUser, cleanDisplay, bio.trim()) { res ->
                    busy = false
                    if (res.isSuccess) {
                        onComplete()
                    } else {
                        onComplete()
                    }
                }
            },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
            shape = RoundedCornerShape(16.dp)
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Text("Get Started →", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun AppLockScreen(
    expectedPin: String,
    allowBiometric: Boolean,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    var enteredPin by remember { mutableStateOf("") }
    var hasError by remember { mutableStateOf(false) }

    fun triggerBiometric() {
        if (!allowBiometric) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val bm = context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                    val canAuth = bm?.canAuthenticate()
                    if (canAuth != android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) return
                }
                val prompt = android.hardware.biometrics.BiometricPrompt.Builder(context)
                    .setTitle("Unlock PulseShare")
                    .setSubtitle("Authenticate using Fingerprint or Face Recognition")
                    .setNegativeButton("Use PIN", context.mainExecutor) { _, _ -> }
                    .build()
                val cancelSignal = android.os.CancellationSignal()
                prompt.authenticate(
                    cancelSignal,
                    context.mainExecutor,
                    object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                            onUnlocked()
                        }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {}
                        override fun onAuthenticationFailed() {}
                    }
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        if (allowBiometric) {
            delay(300)
            triggerBiometric()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070D19))
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(30.dp))
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0284C7).copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(46.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text("PulseShare Security", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                if (hasError) "Incorrect PIN. Try again." else "Enter your 4-digit PIN to access",
                style = MaterialTheme.typography.bodyMedium,
                color = if (hasError) Color(0xFFEF4444) else Color(0xFF94A3B8)
            )

            Spacer(Modifier.height(24.dp))

            // 4-Dot PIN Indicator
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (i in 0 until 4) {
                    val filled = i < enteredPin.length
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    hasError -> Color(0xFFEF4444)
                                    filled -> Color(0xFF38BDF8)
                                    else -> Color(0xFF1E293B)
                                }
                            )
                    )
                }
            }
        }

        // Numeric Keypad
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("BIO", "0", "DEL")
            )
            for (row in rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    for (digit in row) {
                        Surface(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .clickable {
                                    when (digit) {
                                        "BIO" -> triggerBiometric()
                                        "DEL" -> {
                                            hasError = false
                                            if (enteredPin.isNotEmpty()) enteredPin = enteredPin.dropLast(1)
                                        }
                                        else -> {
                                            hasError = false
                                            if (enteredPin.length < 4) {
                                                val next = enteredPin + digit
                                                enteredPin = next
                                                if (next.length == 4) {
                                                    if (expectedPin.isBlank() || next == expectedPin) {
                                                        onUnlocked()
                                                    } else {
                                                        hasError = true
                                                        enteredPin = ""
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                            shape = CircleShape,
                            color = if (digit == "BIO" || digit == "DEL") Color.Transparent else Color(0xFF111A2E),
                            border = if (digit != "BIO" && digit != "DEL") androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1E293B)) else null
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                when (digit) {
                                    "BIO" -> Icon(Icons.Default.Fingerprint, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(32.dp))
                                    "DEL" -> Icon(Icons.Default.Backspace, null, tint = Color(0xFF94A3B8), modifier = Modifier.size(26.dp))
                                    else -> Text(digit, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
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
fun PermissionsSetupScreen(vm: PulseViewModel, onDone: () -> Unit) {
    val context = LocalContext.current

    val requiredPerms = remember {
        val list = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_SCAN)
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
            list.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
            list.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            list.add(Manifest.permission.READ_MEDIA_IMAGES)
            list.add(Manifest.permission.READ_MEDIA_VIDEO)
            list.add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            list.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        list.toTypedArray()
    }

    var allGranted by remember {
        mutableStateOf(
            requiredPerms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        )
    }

    fun requestBatteryOptimization() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)) {
                runCatching {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                }
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        allGranted = results.values.all { it }
        onDone()
    }

    val tokens = PulseTheme.tokens
    val auroraBg = if (tokens.isDark) {
        Brush.verticalGradient(
            listOf(Color(0xFF072B49), Color(0xFF141036), Color(0xFF050811), Color(0xFF050811))
        )
    } else {
        Brush.verticalGradient(
            listOf(Color(0xFFBAE6FD), Color(0xFFDDD6FE), tokens.canvasBackground)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(auroraBg)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Security, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
        }

        Text(
            "Essential Permissions",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )

        Text(
            "PulseShare connects directly over Wi-Fi, Bluetooth, and encrypted tunnels with no middleman. Granting these permissions ensures uninterrupted direct file transfers and instant calling.",
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.textSecondary,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(8.dp))

        // Cards for permission groups
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (tokens.isDark) Color(0xCC101726) else tokens.surfaceCard,
            border = androidx.compose.foundation.BorderStroke(
                0.8.dp,
                if (tokens.isDark) Color(0x28FFFFFF) else tokens.borderGlass
            )
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PermissionItem(
                    icon = Icons.Default.WifiTethering,
                    title = "Nearby Wi-Fi & Bluetooth Mesh",
                    desc = "Zero-data phone-to-phone direct connection and automatic hotspot detection."
                )
                HorizontalDivider(color = tokens.borderSubtle)
                PermissionItem(
                    icon = Icons.Default.Mic,
                    title = "Microphone & Camera",
                    desc = "Crystal-clear HD voice calls, video streaming, voice notes, and QR code pairing."
                )
                HorizontalDivider(color = tokens.borderSubtle)
                PermissionItem(
                    icon = Icons.Default.NotificationsActive,
                    title = "Background Notifications",
                    desc = "Wake up your phone when friends call or send encrypted files while idle."
                )
                HorizontalDivider(color = tokens.borderSubtle)
                PermissionItem(
                    icon = Icons.Default.BatteryChargingFull,
                    title = "Unrestricted Battery Mode",
                    desc = "Prevents Android from putting direct connections to sleep during long file transfers."
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Button(
            onClick = {
                com.sharyar.pulseshare.service.PulseSyncService.ensureRunning(context)
                launcher.launch(requiredPerms)
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(listOf(CyanBright, VioletAccent))),
            shape = RoundedCornerShape(16.dp)
        ) {
            Icon(Icons.Default.CheckCircle, null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text("Grant All & Continue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
        }

        TextButton(onClick = { onDone() }) {
            Text("Skip for Now", color = tokens.textMuted)
        }
    }
}

@Composable
private fun PermissionItem(icon: ImageVector, title: String, desc: String) {
    val tokens = PulseTheme.tokens
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
            Spacer(Modifier.height(2.dp))
            Text(desc, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary, lineHeight = 16.sp)
        }
    }
}
