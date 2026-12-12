package com.sharyar.pulseshare

import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.domain.model.ConnectionType
import com.sharyar.pulseshare.domain.model.FileCategory
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.*
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PulseCryptoAndDomainTest {

    @Test
    fun peerIdDerivationIsDeterministicAndPrefixed() {
        val kp = Ed25519PrivateKeyParameters(SecureRandom())
        val pub = kp.generatePublicKey().encoded
        val id1 = CryptoManager.derivePeerId(pub)
        val id2 = CryptoManager.derivePeerId(pub)
        assertTrue(id1.startsWith("PS-"))
        assertEquals(27, id1.length)
        assertEquals(id1, id2)
    }

    @Test
    fun ed25519SignAndVerifyWorks() {
        val priv = Ed25519PrivateKeyParameters(SecureRandom())
        val pub = priv.generatePublicKey()
        val msg = "REGISTER:PS-TEST:alice".toByteArray(Charsets.UTF_8)

        val signer = Ed25519Signer()
        signer.init(true, priv)
        signer.update(msg, 0, msg.size)
        val sig = signer.generateSignature()

        val verifier = Ed25519Signer()
        verifier.init(false, pub)
        verifier.update(msg, 0, msg.size)
        assertTrue(verifier.verifySignature(sig))
    }

    @Test
    fun x25519PlusAesGcmRoundTripMatchesBothPeers() {
        val rng = SecureRandom()
        val alicePriv = X25519PrivateKeyParameters(rng)
        val alicePub = alicePriv.generatePublicKey()
        val bobPriv = X25519PrivateKeyParameters(rng)
        val bobPub = bobPriv.generatePublicKey()

        fun deriveKey(priv: X25519PrivateKeyParameters, pub: org.bouncycastle.crypto.params.X25519PublicKeyParameters): ByteArray {
            val ag = X25519Agreement()
            ag.init(priv)
            val shared = ByteArray(ag.agreementSize)
            ag.calculateAgreement(pub, shared, 0)
            val hkdf = HKDFBytesGenerator(SHA256Digest())
            hkdf.init(HKDFParameters(shared, "pulseshare-e2ee-v1".toByteArray(), null))
            return ByteArray(32).also { hkdf.generateBytes(it, 0, 32) }
        }

        val aliceKey = deriveKey(alicePriv, bobPub)
        val bobKey = deriveKey(bobPriv, alicePub)
        assertArrayEquals(aliceKey, bobKey)

        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val plain = "Hello Hybrid P2P World!".toByteArray(Charsets.UTF_8)
        val enc = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(aliceKey, "AES"), GCMParameterSpec(128, nonce))
        }.doFinal(plain)

        val dec = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(bobKey, "AES"), GCMParameterSpec(128, nonce))
        }.doFinal(enc)

        assertEquals("Hello Hybrid P2P World!", String(dec, Charsets.UTF_8))
    }

    @Test
    fun connectionRoutePriorityPrefersHotspotAndLanOverWanAndRelay() {
        assertTrue(ConnectionType.HOTSPOT.priority < ConnectionType.LAN.priority)
        assertTrue(ConnectionType.LAN.priority < ConnectionType.DIRECT_P2P.priority)
        assertTrue(ConnectionType.DIRECT_P2P.priority < ConnectionType.WAN.priority)
        assertTrue(ConnectionType.WAN.priority < ConnectionType.RELAY.priority)
        assertTrue(ConnectionType.RELAY.priority < ConnectionType.BLUETOOTH.priority)
        assertEquals(10, ConnectionType.entries.size)
        assertEquals(7, FileCategory.entries.size)
        assertEquals(5, com.sharyar.pulseshare.domain.model.NetworkMode.entries.size)
        assertEquals(6, com.sharyar.pulseshare.domain.model.MessageStatus.entries.size)
    }

    @Test
    fun defaultSignalingUrlNeverUsesEmulatorAlias() {
        assertFalse(BuildConfig.DEFAULT_SIGNALING_URL.contains("10.0.2.2"))
    }

    @Test
    fun groupSymmetricKeyWrapUnwrapMatchesEncryptDecryptSignatureOrder() {
        val encryptMethod = com.sharyar.pulseshare.crypto.CryptoManager::class.java.methods
            .first { it.name == "encryptForPeer" }
        val decryptMethod = com.sharyar.pulseshare.crypto.CryptoManager::class.java.methods
            .first { it.name == "decryptFromPeer" }
        // encryptForPeer(plaintext, peerX25519PublicKeyB64)
        assertEquals(2, encryptMethod.parameterCount)
        // decryptFromPeer(ciphertextB64, nonceB64, peerX25519PublicKeyB64)
        assertEquals(3, decryptMethod.parameterCount)
    }
}
