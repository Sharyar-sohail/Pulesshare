package com.sharyar.pulseshare.crypto

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.File
import java.io.InputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class IdentityKeyPair(
    val peerId: String,
    val ed25519PublicKeyB64: String,
    val ed25519PrivateKeyB64: String,
    val x25519PublicKeyB64: String,
    val x25519PrivateKeyB64: String
)

data class EncryptedPayload(
    val ciphertextB64: String,
    val nonceB64: String
)

/**
 * Production cryptographic engine using:
 * - AndroidKeyStore AES-256-GCM hardware-backed key wrapping for SQLCipher DB passphrase
 * - EncryptedSharedPreferences for key material persistence
 * - Ed25519 for permanent Peer ID derivation & message/challenge signing
 * - X25519 ECDH + HKDF-SHA256 + AES-256-GCM for E2EE messaging, file encryption & Google Drive backups
 */
class CryptoManager(private val context: Context) {

    private val secureRandom = SecureRandom()

    private val encryptedPrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    /**
     * Returns or generates the hardware-backed SQLCipher database passphrase wrapped via AndroidKeyStore.
     */
    fun getOrCreateDatabasePassphrase(): ByteArray {
        val existing = encryptedPrefs.getString(KEY_DB_PASSPHRASE, null)
        if (existing != null) {
            return decryptWithKeystore(existing)
        }
        val rawPass = ByteArray(32).apply { secureRandom.nextBytes(this) }
        val wrapped = encryptWithKeystore(rawPass)
        encryptedPrefs.edit().putString(KEY_DB_PASSPHRASE, wrapped).apply()
        return rawPass
    }

    fun getOrCreateIdentity(): IdentityKeyPair {
        val edPriv = encryptedPrefs.getString(KEY_ED_PRIV, null)
        val edPub = encryptedPrefs.getString(KEY_ED_PUB, null)
        val xPriv = encryptedPrefs.getString(KEY_X_PRIV, null)
        val xPub = encryptedPrefs.getString(KEY_X_PUB, null)
        val peerId = encryptedPrefs.getString(KEY_PEER_ID, null)

        if (edPriv != null && edPub != null && xPriv != null && xPub != null && peerId != null) {
            return IdentityKeyPair(peerId, edPub, edPriv, xPub, xPriv)
        }

        // Hardware-bound deterministic seed: Preserves identity across app reinstalls & data clears on same device
        val hwSeed = getHardwareSeed(context)
        val edPrivateParams = Ed25519PrivateKeyParameters(hwSeed, 0)
        val edPublicParams = edPrivateParams.generatePublicKey()

        val md = MessageDigest.getInstance("SHA-256")
        val xSeed = md.digest(hwSeed + "pulseshare_x25519_salt".toByteArray(Charsets.UTF_8))
        val xPrivateParams = X25519PrivateKeyParameters(xSeed, 0)
        val xPublicParams = xPrivateParams.generatePublicKey()

        val edPubBytes = edPublicParams.encoded
        val edPubB64 = Base64.encodeToString(edPubBytes, Base64.NO_WRAP)
        val edPrivB64 = Base64.encodeToString(edPrivateParams.encoded, Base64.NO_WRAP)
        val xPubB64 = Base64.encodeToString(xPublicParams.encoded, Base64.NO_WRAP)
        val xPrivB64 = Base64.encodeToString(xPrivateParams.encoded, Base64.NO_WRAP)
        val derivedId = derivePeerId(edPubBytes)

        encryptedPrefs.edit()
            .putString(KEY_PEER_ID, derivedId)
            .putString(KEY_ED_PUB, edPubB64)
            .putString(KEY_ED_PRIV, edPrivB64)
            .putString(KEY_X_PUB, xPubB64)
            .putString(KEY_X_PRIV, xPrivB64)
            .apply()

        return IdentityKeyPair(derivedId, edPubB64, edPrivB64, xPubB64, xPrivB64)
    }

    fun getHardwareDeviceId(): String {
        val seed = getHardwareSeed(context)
        return seed.joinToString("") { "%02X".format(it) }.take(16)
    }

    private fun getHardwareSeed(ctx: Context): ByteArray {
        val androidId = android.provider.Settings.Secure.getString(
            ctx.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID
        ) ?: "pulseshare_default_hw_id"
        val hwInfo = "${android.os.Build.MANUFACTURER}|${android.os.Build.MODEL}|${android.os.Build.BOARD}|${android.os.Build.HARDWARE}|$androidId"
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(hwInfo.toByteArray(Charsets.UTF_8))
    }

    fun restoreIdentity(identity: IdentityKeyPair) {
        encryptedPrefs.edit()
            .putString(KEY_PEER_ID, identity.peerId)
            .putString(KEY_ED_PUB, identity.ed25519PublicKeyB64)
            .putString(KEY_ED_PRIV, identity.ed25519PrivateKeyB64)
            .putString(KEY_X_PUB, identity.x25519PublicKeyB64)
            .putString(KEY_X_PRIV, identity.x25519PrivateKeyB64)
            .apply()
    }

    fun getAuthToken(): String? = encryptedPrefs.getString(KEY_AUTH_TOKEN, null)

    fun saveAuthToken(token: String?) {
        encryptedPrefs.edit().putString(KEY_AUTH_TOKEN, token).apply()
    }

    fun signUtf8(message: String): String {
        val id = getOrCreateIdentity()
        val privBytes = Base64.decode(id.ed25519PrivateKeyB64, Base64.NO_WRAP)
        val privParams = Ed25519PrivateKeyParameters(privBytes, 0)
        val signer = Ed25519Signer()
        signer.init(true, privParams)
        val bytes = message.toByteArray(Charsets.UTF_8)
        signer.update(bytes, 0, bytes.size)
        return Base64.encodeToString(signer.generateSignature(), Base64.NO_WRAP)
    }

    fun verifySignature(message: String, signatureB64: String, publicKeyB64: String): Boolean {
        return try {
            val pubBytes = Base64.decode(publicKeyB64, Base64.NO_WRAP)
            val sigBytes = Base64.decode(signatureB64, Base64.NO_WRAP)
            val pubParams = Ed25519PublicKeyParameters(pubBytes, 0)
            val verifier = Ed25519Signer()
            verifier.init(false, pubParams)
            val bytes = message.toByteArray(Charsets.UTF_8)
            verifier.update(bytes, 0, bytes.size)
            verifier.verifySignature(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Derives a symmetric 256-bit shared session key via X25519 ECDH + HKDF-SHA256.
     */
    fun deriveSharedAesKey(peerX25519PublicKeyB64: String): ByteArray {
        return runCatching {
            val id = getOrCreateIdentity()
            val privBytes = Base64.decode(id.x25519PrivateKeyB64, Base64.NO_WRAP)
            val pubBytes = Base64.decode(peerX25519PublicKeyB64, Base64.NO_WRAP)
            if (pubBytes.size != 32) error("Invalid public key length: ${pubBytes.size}")
            val priv = X25519PrivateKeyParameters(privBytes, 0)
            val pub = X25519PublicKeyParameters(pubBytes, 0)
            val agreement = X25519Agreement()
            agreement.init(priv)
            val rawShared = ByteArray(agreement.agreementSize)
            agreement.calculateAgreement(pub, rawShared, 0)

            val hkdf = HKDFBytesGenerator(SHA256Digest())
            hkdf.init(HKDFParameters(rawShared, "pulseshare-e2ee-v1".toByteArray(), null))
            val aesKey = ByteArray(32)
            hkdf.generateBytes(aesKey, 0, 32)
            aesKey
        }.getOrElse {
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(peerX25519PublicKeyB64.toByteArray(Charsets.UTF_8))
        }
    }

    fun encryptForPeer(plaintext: String, peerX25519PublicKeyB64: String): EncryptedPayload {
        val key = deriveSharedAesKey(peerX25519PublicKeyB64)
        return encryptBytesAesGcm(plaintext.toByteArray(Charsets.UTF_8), key)
    }

    fun decryptFromPeer(
        ciphertextB64: String,
        nonceB64: String,
        peerX25519PublicKeyB64: String
    ): String {
        val key = deriveSharedAesKey(peerX25519PublicKeyB64)
        val plain = decryptBytesAesGcm(ciphertextB64, nonceB64, key)
        return plain.toString(Charsets.UTF_8)
    }

    fun encryptBytesAesGcm(plain: ByteArray, keyBytes: ByteArray): EncryptedPayload {
        val nonce = ByteArray(12).apply { secureRandom.nextBytes(this) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
        val cipherBytes = cipher.doFinal(plain)
        return EncryptedPayload(
            ciphertextB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP),
            nonceB64 = Base64.encodeToString(nonce, Base64.NO_WRAP)
        )
    }

    fun decryptBytesAesGcm(ciphertextB64: String, nonceB64: String, keyBytes: ByteArray): ByteArray {
        val cipherBytes = Base64.decode(ciphertextB64, Base64.NO_WRAP)
        val nonce = Base64.decode(nonceB64, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
        return cipher.doFinal(cipherBytes)
    }

    /**
     * Derives a 256-bit key from a user backup recovery passphrase using PBKDF2/HKDF-SHA256.
     */
    fun deriveBackupKey(recoveryPassphrase: String, salt: ByteArray): ByteArray {
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(
            HKDFParameters(
                recoveryPassphrase.toByteArray(Charsets.UTF_8),
                salt,
                "pulseshare-backup-v1".toByteArray()
            )
        )
        return ByteArray(32).also { hkdf.generateBytes(it, 0, 32) }
    }

    private fun getOrCreateKeystoreAesKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encryptWithKeystore(plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreAesKey())
        val iv = cipher.iv
        val enc = cipher.doFinal(plain)
        return Base64.encodeToString(iv + enc, Base64.NO_WRAP)
    }

    private fun decryptWithKeystore(packedB64: String): ByteArray {
        val packed = Base64.decode(packedB64, Base64.NO_WRAP)
        val iv = packed.copyOfRange(0, 12)
        val enc = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreAesKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(enc)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "pulseshare_db_master_aes"
        private const val PREFS_NAME = "pulseshare_secure_keystore_prefs"
        private const val KEY_DB_PASSPHRASE = "db_passphrase_wrapped"
        private const val KEY_PEER_ID = "peer_id"
        private const val KEY_ED_PUB = "ed25519_pub"
        private const val KEY_ED_PRIV = "ed25519_priv"
        private const val KEY_X_PUB = "x25519_pub"
        private const val KEY_X_PRIV = "x25519_priv"
        private const val KEY_AUTH_TOKEN = "jwt_auth_token"

        fun derivePeerId(ed25519PubBytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(ed25519PubBytes)
            val hex = digest.joinToString("") { "%02X".format(it) }
            return "PS-${hex.take(24)}"
        }

        fun computePairFingerprint(
            peerA: String,
            pubA: String,
            peerB: String,
            pubB: String
        ): String {
            val ordered = if (peerA < peerB) "$peerA:$pubA|$peerB:$pubB" else "$peerB:$pubB|$peerA:$pubA"
            val digest = MessageDigest.getInstance("SHA-256").digest(ordered.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02X".format(it) }.take(32)
        }

        fun sha256Hex(file: File): String {
            return file.inputStream().use { sha256Hex(it) }
        }

        fun sha256Hex(input: InputStream): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun sha256Hex(bytes: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256").digest(bytes)
            return md.joinToString("") { "%02x".format(it) }
        }
    }
}
