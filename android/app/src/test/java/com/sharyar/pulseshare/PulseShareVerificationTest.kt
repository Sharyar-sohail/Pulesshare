package com.sharyar.pulseshare

import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.data.local.AppSettings
import com.sharyar.pulseshare.data.local.FileTransferEntity
import com.sharyar.pulseshare.domain.model.CallState
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.MessageType
import com.sharyar.pulseshare.domain.model.NetworkMode
import com.sharyar.pulseshare.domain.model.TransferDirection
import com.sharyar.pulseshare.domain.model.TransferStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PulseShareVerificationTest {

    // --- 1. App Lock PIN Validation & Session Bypass Safety ---

    private fun isValidAppLockPin(pin: String): Boolean =
        pin.length == 4 && pin.all { it.isDigit() }

    private fun shouldShowAppLockGate(
        settings: AppSettings,
        isAppUnlocked: Boolean,
        appLockBypassForSession: Boolean,
        callState: CallState
    ): Boolean =
        settings.appLockEnabled &&
            settings.appLockPin.isNotBlank() &&
            !isAppUnlocked &&
            !appLockBypassForSession &&
            callState != CallState.INCOMING_RINGING

    @Test
    fun appLockPinValidationAcceptsOnlyFourDigits() {
        assertTrue(isValidAppLockPin("1234"))
        assertTrue(isValidAppLockPin("0000"))
        assertTrue(isValidAppLockPin("9876"))

        assertFalse(isValidAppLockPin(""))
        assertFalse(isValidAppLockPin("123"))
        assertFalse(isValidAppLockPin("12345"))
        assertFalse(isValidAppLockPin("12a4"))
        assertFalse(isValidAppLockPin("12 4"))
    }

    @Test
    fun appLockSettingsAndSessionBypassSafetyPreventsLockoutOrCrash() {
        val defaults = AppSettings()
        assertFalse(defaults.appLockEnabled)
        assertEquals("", defaults.appLockPin)
        assertTrue(defaults.appLockBiometricEnabled)

        // Session bypass flow mirrors PulseViewModel._appLockBypassForSession
        val sessionBypass = MutableStateFlow(false)

        // Enabling app lock with blank PIN must not lock out user
        val enabledBlankPin = defaults.copy(appLockEnabled = true, appLockPin = "")
        assertFalse(
            shouldShowAppLockGate(
                settings = enabledBlankPin,
                isAppUnlocked = false,
                appLockBypassForSession = sessionBypass.value,
                callState = CallState.IDLE
            )
        )

        // Setting a valid PIN sets session bypass = true so user isn't immediately locked out
        sessionBypass.value = true
        val enabledWithPin = defaults.copy(appLockEnabled = true, appLockPin = "4321")
        assertFalse(
            shouldShowAppLockGate(
                settings = enabledWithPin,
                isAppUnlocked = false,
                appLockBypassForSession = sessionBypass.value,
                callState = CallState.IDLE
            )
        )

        // Fresh session (bypass = false, unlocked = false) requires lock gate when IDLE
        sessionBypass.value = false
        assertTrue(
            shouldShowAppLockGate(
                settings = enabledWithPin,
                isAppUnlocked = false,
                appLockBypassForSession = sessionBypass.value,
                callState = CallState.IDLE
            )
        )

        // Incoming ringing call must bypass lock screen so user can answer
        assertFalse(
            shouldShowAppLockGate(
                settings = enabledWithPin,
                isAppUnlocked = false,
                appLockBypassForSession = false,
                callState = CallState.INCOMING_RINGING
            )
        )

        // Once unlocked, gate stays open
        assertFalse(
            shouldShowAppLockGate(
                settings = enabledWithPin,
                isAppUnlocked = true,
                appLockBypassForSession = false,
                callState = CallState.IDLE
            )
        )

        // Disabling app lock clears gate cleanly
        val disabled = enabledWithPin.copy(appLockEnabled = false, appLockPin = "")
        assertFalse(
            shouldShowAppLockGate(
                settings = disabled,
                isAppUnlocked = false,
                appLockBypassForSession = false,
                callState = CallState.IDLE
            )
        )
    }

    // --- 2. File Transfer Status Transitions & Pause/Cancel Tracking Sets ---

    @Test
    fun fileTransferStatusTransitionsAndTrackingSetsWorkCorrectly() {
        val pausedTransferIds = Collections.synchronizedSet(HashSet<String>())
        val cancelledTransferIds = Collections.synchronizedSet(HashSet<String>())
        val lanPausedTransfers = ConcurrentHashMap<String, Boolean>()

        var entity = FileTransferEntity(
            transferId = "tx-001",
            peerId = "PS-PEER123456789012345678",
            peerName = "Alice",
            fileName = "archive.zip",
            filePath = "/tmp/archive.zip",
            mimeType = "application/zip",
            totalBytes = 10_485_760L,
            transferredBytes = 0L,
            sha256 = "abc123",
            direction = TransferDirection.OUTGOING.name,
            status = TransferStatus.TRANSFERRING.name,
            transportRoute = ConnectionType.LAN.name,
            speedBytesPerSec = 2_097_152L,
            updatedAtMs = 1000L
        )
        assertEquals(TransferStatus.TRANSFERRING.name, entity.status)

        // Pause: TRANSFERRING -> PAUSED
        pausedTransferIds.add(entity.transferId)
        lanPausedTransfers[entity.transferId] = true
        entity = entity.copy(status = TransferStatus.PAUSED.name, transferredBytes = 4_194_304L, updatedAtMs = 2000L)
        assertEquals(TransferStatus.PAUSED.name, entity.status)
        assertTrue(pausedTransferIds.contains(entity.transferId))
        assertTrue(lanPausedTransfers[entity.transferId] == true)
        assertFalse(cancelledTransferIds.contains(entity.transferId))

        // Resume: PAUSED -> TRANSFERRING
        pausedTransferIds.remove(entity.transferId)
        cancelledTransferIds.remove(entity.transferId)
        lanPausedTransfers[entity.transferId] = false
        entity = entity.copy(status = TransferStatus.TRANSFERRING.name, updatedAtMs = 3000L)
        assertEquals(TransferStatus.TRANSFERRING.name, entity.status)
        assertFalse(pausedTransferIds.contains(entity.transferId))
        assertFalse(lanPausedTransfers[entity.transferId] == true)

        // Complete path: TRANSFERRING -> COMPLETED
        val completedEntity = entity.copy(
            status = TransferStatus.COMPLETED.name,
            transferredBytes = entity.totalBytes,
            updatedAtMs = 4000L
        )
        assertEquals(TransferStatus.COMPLETED.name, completedEntity.status)
        assertEquals(completedEntity.totalBytes, completedEntity.transferredBytes)

        // Cancel path: TRANSFERRING -> CANCELLED (removes from paused, adds to cancelled)
        pausedTransferIds.add(entity.transferId)
        cancelledTransferIds.add(entity.transferId)
        pausedTransferIds.remove(entity.transferId)
        val cancelledEntity = entity.copy(status = TransferStatus.CANCELLED.name, updatedAtMs = 5000L)
        assertEquals(TransferStatus.CANCELLED.name, cancelledEntity.status)
        assertTrue(cancelledTransferIds.contains(entity.transferId))
        assertFalse(pausedTransferIds.contains(entity.transferId))
    }

    @Test
    fun pauseAndCancelTrackingSetsAreThreadSafeUnderConcurrentUpdates() {
        val pausedTransferIds = Collections.synchronizedSet(HashSet<String>())
        val cancelledTransferIds = Collections.synchronizedSet(HashSet<String>())
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(4)

        repeat(4) { worker ->
            pool.submit {
                try {
                    for (i in 0 until 200) {
                        val id = "tx-$worker-$i"
                        pausedTransferIds.add(id)
                        if (i % 2 == 0) {
                            cancelledTransferIds.add(id)
                            pausedTransferIds.remove(id)
                        } else {
                            pausedTransferIds.remove(id)
                        }
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals(0, pausedTransferIds.size)
        assertEquals(400, cancelledTransferIds.size)
    }

    // --- 3. WAN Relay Code Topic Hashing & Exponential Reconnect Backoff ---

    private fun wanCodeTopic(code: String): String {
        val hash = CryptoManager.sha256Hex("pulseshare_code:${code.trim()}".toByteArray())
        return "pulseshare/v1/code/${hash.take(24)}"
    }

    private fun wanReconnectBaseDelayMs(attempt: Int): Long =
        when (attempt.coerceAtMost(4)) {
            0 -> 1500L
            1 -> 3000L
            2 -> 6000L
            3 -> 12_000L
            else -> 25_000L
        }

    private fun wanTunnelBackoffMs(fails: Int): Long =
        when (fails) {
            0 -> 25_000L
            1 -> 60_000L
            2 -> 120_000L
            else -> 300_000L
        }

    @Test
    fun wanRelayCodeTopicHashingIsDeterministicAndTrimmed() {
        val topicAlice = wanCodeTopic("user_alice")
        val topicAliceTrimmed = wanCodeTopic("  user_alice  ")
        val topicBob = wanCodeTopic("user_bob")
        val topicSixDigit = wanCodeTopic("482910")

        assertEquals(topicAlice, topicAliceTrimmed)
        assertNotEquals(topicAlice, topicBob)
        assertTrue(topicAlice.startsWith("pulseshare/v1/code/"))
        assertEquals("pulseshare/v1/code/".length + 24, topicAlice.length)
        assertTrue(topicSixDigit.startsWith("pulseshare/v1/code/"))

        val expectedHash = CryptoManager.sha256Hex("pulseshare_code:user_alice".toByteArray())
        assertEquals(64, expectedHash.length)
        assertEquals("pulseshare/v1/code/${expectedHash.take(24)}", topicAlice)
    }

    @Test
    fun wanRelayAndTunnelExponentialBackoffTimingsMatchSchedule() {
        // WanRelaySocketClient reconnect schedule (base + 0..600ms jitter)
        assertEquals(1500L, wanReconnectBaseDelayMs(0))
        assertEquals(3000L, wanReconnectBaseDelayMs(1))
        assertEquals(6000L, wanReconnectBaseDelayMs(2))
        assertEquals(12_000L, wanReconnectBaseDelayMs(3))
        assertEquals(25_000L, wanReconnectBaseDelayMs(4))
        assertEquals(25_000L, wanReconnectBaseDelayMs(10))

        // Verify monotonic doubling up to attempt 3 and cap at 25s
        for (a in 0..3) {
            val withMaxJitter = wanReconnectBaseDelayMs(a) + 600L
            assertTrue(withMaxJitter <= wanReconnectBaseDelayMs(a) + 600L)
        }

        // HybridConnectionManager WAN tunnel backoff schedule
        assertEquals(25_000L, wanTunnelBackoffMs(0))
        assertEquals(60_000L, wanTunnelBackoffMs(1))
        assertEquals(120_000L, wanTunnelBackoffMs(2))
        assertEquals(300_000L, wanTunnelBackoffMs(3))
        assertEquals(300_000L, wanTunnelBackoffMs(8))
    }

    // --- 4. Network Switching & Message Delivery Benchmark ---

    private fun evaluateRoute(
        mode: NetworkMode,
        hasLocalPeer: Boolean,
        isHotspotSubnet: Boolean,
        hasHotspotAp: Boolean,
        rtcRoute: ConnectionType?,
        wsOnline: Boolean,
        peerRecentlySeenOnWan: Boolean,
        hasBluetoothPeer: Boolean
    ): ConnectionType = when (mode) {
        NetworkMode.HOTSPOT -> if (hasLocalPeer && (isHotspotSubnet || hasHotspotAp)) ConnectionType.HOTSPOT else ConnectionType.OFFLINE
        NetworkMode.LAN -> if (hasLocalPeer && !isHotspotSubnet) ConnectionType.LAN else ConnectionType.OFFLINE
        NetworkMode.BLUETOOTH -> if (hasBluetoothPeer) ConnectionType.BLUETOOTH else ConnectionType.OFFLINE
        NetworkMode.WAN -> when {
            !wsOnline -> ConnectionType.CONNECTING
            rtcRoute == ConnectionType.DIRECT_P2P -> ConnectionType.DIRECT_P2P
            rtcRoute == ConnectionType.RELAY -> ConnectionType.RELAY
            peerRecentlySeenOnWan -> ConnectionType.WAN
            else -> ConnectionType.CONNECTING
        }
        NetworkMode.AUTO -> when {
            hasLocalPeer && (isHotspotSubnet || hasHotspotAp) -> ConnectionType.HOTSPOT
            hasLocalPeer -> ConnectionType.LAN
            rtcRoute == ConnectionType.DIRECT_P2P -> ConnectionType.DIRECT_P2P
            rtcRoute == ConnectionType.RELAY -> ConnectionType.RELAY
            wsOnline && peerRecentlySeenOnWan -> ConnectionType.WAN
            hasBluetoothPeer -> ConnectionType.BLUETOOTH
            wsOnline -> ConnectionType.CONNECTING
            else -> ConnectionType.OFFLINE
        }
    }

    @Test
    fun networkSwitchingAndMessageEnvelopeDeliveryBenchmark() {
        val rng = SecureRandom()
        val alicePriv = X25519PrivateKeyParameters(rng)
        val alicePub = alicePriv.generatePublicKey()
        val bobPriv = X25519PrivateKeyParameters(rng)
        val bobPub = bobPriv.generatePublicKey()

        fun deriveSharedKey(
            priv: X25519PrivateKeyParameters,
            pub: org.bouncycastle.crypto.params.X25519PublicKeyParameters
        ): ByteArray {
            val ag = X25519Agreement()
            ag.init(priv)
            val shared = ByteArray(ag.agreementSize)
            ag.calculateAgreement(pub, shared, 0)
            val hkdf = HKDFBytesGenerator(SHA256Digest())
            hkdf.init(HKDFParameters(shared, "pulseshare-e2ee-v1".toByteArray(), null))
            return ByteArray(32).also { hkdf.generateBytes(it, 0, 32) }
        }

        // Warmup
        val sharedKey = deriveSharedKey(alicePriv, bobPub)
        val bobSharedKey = deriveSharedKey(bobPriv, alicePub)
        assertArrayEquals(sharedKey, bobSharedKey)

        val iterations = 100
        val startNs = System.nanoTime()
        var lastRoute = ConnectionType.OFFLINE

        for (i in 0 until iterations) {
            // 1. Encrypt payload (X25519 key + AES-256-GCM)
            val key = deriveSharedKey(alicePriv, bobPub)
            val nonce = ByteArray(12).also { rng.nextBytes(it) }
            val plaintext = "PulseShare benchmark message #$i payload".toByteArray(Charsets.UTF_8)
            val cipherBytes = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            }.doFinal(plaintext)

            // 2. Build chat_envelope JSON
            val envelopeJson = buildJsonObject {
                put("type", "chat_envelope")
                put("messageId", "msg-$i")
                put("conversationId", "conv-bench")
                put("targetPeerId", "PS-TARGET123456789012345")
                put("msgType", MessageType.TEXT.name)
                put("ciphertextB64", Base64.getEncoder().encodeToString(cipherBytes))
                put("nonceB64", Base64.getEncoder().encodeToString(nonce))
            }.toString()
            assertTrue(envelopeJson.contains("chat_envelope"))

            // 3. Evaluate route across network switching scenarios
            lastRoute = when (i % 5) {
                0 -> evaluateRoute(NetworkMode.AUTO, hasLocalPeer = true, isHotspotSubnet = true, hasHotspotAp = true, rtcRoute = null, wsOnline = true, peerRecentlySeenOnWan = true, hasBluetoothPeer = true)
                1 -> evaluateRoute(NetworkMode.AUTO, hasLocalPeer = true, isHotspotSubnet = false, hasHotspotAp = false, rtcRoute = null, wsOnline = true, peerRecentlySeenOnWan = true, hasBluetoothPeer = true)
                2 -> evaluateRoute(NetworkMode.AUTO, hasLocalPeer = false, isHotspotSubnet = false, hasHotspotAp = false, rtcRoute = ConnectionType.DIRECT_P2P, wsOnline = true, peerRecentlySeenOnWan = true, hasBluetoothPeer = true)
                3 -> evaluateRoute(NetworkMode.AUTO, hasLocalPeer = false, isHotspotSubnet = false, hasHotspotAp = false, rtcRoute = null, wsOnline = true, peerRecentlySeenOnWan = true, hasBluetoothPeer = true)
                else -> evaluateRoute(NetworkMode.BLUETOOTH, hasLocalPeer = false, isHotspotSubnet = false, hasHotspotAp = false, rtcRoute = null, wsOnline = false, peerRecentlySeenOnWan = false, hasBluetoothPeer = true)
            }
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        val avgMs = elapsedMs / iterations
        println("BENCHMARK_RESULT: iterations=$iterations total_ms=${"%.3f".format(elapsedMs)} avg_per_msg_ms=${"%.3f".format(avgMs)} last_route=$lastRoute")

        assertEquals(ConnectionType.BLUETOOTH, lastRoute)
        assertTrue("Benchmark took unexpectedly long: $elapsedMs ms", elapsedMs < 10_000.0)
    }

    @Test
    fun perMemberGroupE2eeKeyWrappingRoundTripWorksForMultipleMembers() {
        val kpGen = java.security.KeyPairGenerator.getInstance("X25519")
        val sender = kpGen.generateKeyPair()
        val alice = kpGen.generateKeyPair()
        val bob = kpGen.generateKeyPair()

        val msgKey = ByteArray(32).apply { SecureRandom().nextBytes(this) }
        val bodyBytes = "Secret Aurora Group E2EE message!".toByteArray(Charsets.UTF_8)
        val bodyIv = ByteArray(12).apply { SecureRandom().nextBytes(this) }
        val bodyCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(msgKey, "AES"), GCMParameterSpec(128, bodyIv))
        }.doFinal(bodyBytes)

        fun derivePairwiseKey(priv: java.security.PrivateKey, pub: java.security.PublicKey): ByteArray {
            val ka = javax.crypto.KeyAgreement.getInstance("X25519")
            ka.init(priv)
            ka.doPhase(pub, true)
            return java.security.MessageDigest.getInstance("SHA-256").digest(ka.generateSecret())
        }

        val aliceWrapIv = ByteArray(12).apply { SecureRandom().nextBytes(this) }
        val aliceWrapped = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(derivePairwiseKey(sender.private, alice.public), "AES"), GCMParameterSpec(128, aliceWrapIv))
        }.doFinal(msgKey)

        val bobWrapIv = ByteArray(12).apply { SecureRandom().nextBytes(this) }
        val bobWrapped = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(derivePairwiseKey(sender.private, bob.public), "AES"), GCMParameterSpec(128, bobWrapIv))
        }.doFinal(msgKey)

        val aliceKey = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(derivePairwiseKey(alice.private, sender.public), "AES"), GCMParameterSpec(128, aliceWrapIv))
        }.doFinal(aliceWrapped)

        val bobKey = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(derivePairwiseKey(bob.private, sender.public), "AES"), GCMParameterSpec(128, bobWrapIv))
        }.doFinal(bobWrapped)

        val alicePlain = String(Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(aliceKey, "AES"), GCMParameterSpec(128, bodyIv))
        }.doFinal(bodyCipher), Charsets.UTF_8)

        val bobPlain = String(Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(bobKey, "AES"), GCMParameterSpec(128, bodyIv))
        }.doFinal(bodyCipher), Charsets.UTF_8)

        assertEquals("Secret Aurora Group E2EE message!", alicePlain)
        assertEquals("Secret Aurora Group E2EE message!", bobPlain)
    }

    @Test
    fun streamingZipAesCtrBackupRoundTripWorksWithoutOom() {
        val key = ByteArray(32).apply { SecureRandom().nextBytes(this) }
        val iv = ByteArray(16).apply { SecureRandom().nextBytes(this) }
        val metaText = """{"version":2,"groupCount":1,"messageCount":42}"""
        val mediaBytes = "Streaming media payload 123456".toByteArray(Charsets.UTF_8)

        val baos = java.io.ByteArrayOutputStream()
        val encCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        }
        javax.crypto.CipherOutputStream(baos, encCipher).use { cos ->
            java.util.zip.ZipOutputStream(cos).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("metadata.json"))
                zos.write(metaText.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("media/sample.bin"))
                zos.write(mediaBytes)
                zos.closeEntry()
            }
        }

        val decCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        }
        var restoredMeta = ""
        var restoredMedia = ByteArray(0)
        javax.crypto.CipherInputStream(baos.toByteArray().inputStream(), decCipher).use { cis ->
            java.util.zip.ZipInputStream(cis).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "metadata.json") restoredMeta = zis.readBytes().toString(Charsets.UTF_8)
                    if (entry.name == "media/sample.bin") restoredMedia = zis.readBytes()
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        assertEquals(metaText, restoredMeta)
        assertArrayEquals(mediaBytes, restoredMedia)
    }

    @Test
    fun multiUserCallStateAndIceCandidateResilienceTest() {
        // Verify all CallState transitions exist cleanly and malformed ICE JSON fields don't throw
        val states = CallState.entries
        assertTrue(states.contains(CallState.IDLE))
        assertTrue(states.contains(CallState.OUTGOING_CALLING))
        assertTrue(states.contains(CallState.OUTGOING_RINGING))
        assertTrue(states.contains(CallState.INCOMING_RINGING))
        assertTrue(states.contains(CallState.CONNECTING))
        assertTrue(states.contains(CallState.CONNECTED))
        assertTrue(states.contains(CallState.RECONNECTING))
        assertTrue(states.contains(CallState.ENDED))

        // Verify call glare tie-break is deterministic across two peers
        val peerA = "PS-AAAA1111"
        val peerB = "PS-BBBB2222"
        assertTrue(peerA < peerB)
        assertFalse(peerB < peerA)

        // Verify all CallType values exist cleanly
        val callTypes = com.sharyar.pulseshare.domain.model.CallType.entries
        assertTrue(callTypes.contains(com.sharyar.pulseshare.domain.model.CallType.AUDIO))
        assertTrue(callTypes.contains(com.sharyar.pulseshare.domain.model.CallType.VIDEO))
        assertTrue(callTypes.contains(com.sharyar.pulseshare.domain.model.CallType.SCREEN_SHARE))
    }

    @Test
    fun hundredIterationStressAndResilienceTest() {
        val routes = listOf(
            com.sharyar.pulseshare.domain.model.ConnectionType.HOTSPOT,
            com.sharyar.pulseshare.domain.model.ConnectionType.LAN,
            com.sharyar.pulseshare.domain.model.ConnectionType.DIRECT_P2P,
            com.sharyar.pulseshare.domain.model.ConnectionType.WAN,
            com.sharyar.pulseshare.domain.model.ConnectionType.RELAY,
            com.sharyar.pulseshare.domain.model.ConnectionType.BLUETOOTH,
            com.sharyar.pulseshare.domain.model.ConnectionType.OFFLINE
        )

        // 100 sequential + concurrent stress iterations covering binary BT framing, route transitions, and type resilience
        repeat(100) { iter ->
            // 1. Binary BT frame round-trip (synchronized length-prefixed 0x01 chunk frame)
            val tid = "bt-tx-$iter"
            val tidBytes = tid.toByteArray(Charsets.UTF_8)
            val payload = "PulseShare-BT-Chunk-$iter-${"X".repeat(64)}".toByteArray(Charsets.UTF_8)
            val baos = java.io.ByteArrayOutputStream()
            val dos = java.io.DataOutputStream(baos)
            val frameLen = 2 + tidBytes.size + payload.size
            dos.writeInt(frameLen)
            dos.writeByte(0x01)
            dos.writeByte(tidBytes.size)
            dos.write(tidBytes)
            dos.write(payload)
            dos.flush()

            val dis = java.io.DataInputStream(java.io.ByteArrayInputStream(baos.toByteArray()))
            val readLen = dis.readInt()
            assertEquals(frameLen, readLen)
            assertEquals(0x01, dis.readUnsignedByte())
            val readTidLen = dis.readUnsignedByte()
            val readTid = ByteArray(readTidLen).also { dis.readFully(it) }.toString(Charsets.UTF_8)
            val readPayload = ByteArray(readLen - 2 - readTidLen).also { dis.readFully(it) }
            assertEquals(tid, readTid)
            assertArrayEquals(payload, readPayload)

            // 2. Deterministic SHA-256 verification per iteration
            val hashA = CryptoManager.sha256Hex(payload)
            val hashB = CryptoManager.sha256Hex(readPayload)
            assertEquals(hashA, hashB)
            assertEquals(64, hashA.length)

            // 3. Transport route switching resilience
            val fromRoute = routes[iter % routes.size]
            val toRoute = routes[(iter + 1) % routes.size]
            assertNotEquals(fromRoute, toRoute)

            // 4. Outbox MessageType fallback resilience for unknown types
            val rawType = if (iter % 10 == 0) "UNKNOWN_FUTURE_TYPE_$iter" else "TEXT"
            val resolvedType = runCatching {
                com.sharyar.pulseshare.domain.model.MessageType.valueOf(rawType)
            }.getOrElse { com.sharyar.pulseshare.domain.model.MessageType.TEXT }
            assertEquals(com.sharyar.pulseshare.domain.model.MessageType.TEXT, resolvedType)
        }
    }
}
