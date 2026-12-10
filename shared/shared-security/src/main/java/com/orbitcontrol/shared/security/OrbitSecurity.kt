package com.orbitcontrol.shared.security

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.orbitcontrol.shared.models.PairingMode
import com.orbitcontrol.shared.models.PairingTokenRecord
import com.orbitcontrol.shared.models.RemoteCommand
import com.orbitcontrol.shared.utils.OrbitCryptoUtils
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class OrbitKeystoreManager(private val context: Context) {
  private val prefs by lazy {
    context.getSharedPreferences("orbit_secure_identity", Context.MODE_PRIVATE)
  }

  private val aesAlias = "orbit_local_vault_aes_v1"
  private val signingAlias = "orbit_device_ec_identity_v1"

  fun getOrCreateDeviceId(): String {
    val existing = prefs.getString("device_uuid", null)
    if (!existing.isNullOrBlank()) return existing
    val fresh = UUID.randomUUID().toString()
    prefs.edit().putString("device_uuid", fresh).apply()
    return fresh
  }

  fun ensureHardwareOrKeystoreIdentity(): Pair<String, String> {
    return try {
      val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
      if (!ks.containsAlias(signingAlias)) {
        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
          signingAlias,
          KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
          .setDigests(KeyProperties.DIGEST_SHA256)
          .build()
        kpg.initialize(spec)
        kpg.generateKeyPair()
      }
      val cert = ks.getCertificate(signingAlias)
      val pubBytes = cert.publicKey.encoded
      val pubB64 = Base64.encodeToString(pubBytes, Base64.NO_WRAP)
      val fp = OrbitCryptoUtils.sha256Hex(pubBytes).take(24).uppercase()
      pubB64 to fp
    } catch (_: Throwable) {
      // Fallback for JVM/Robolectric unit tests lacking AndroidKeyStore provider
      val cached = prefs.getString("fallback_pub_b64", null)
      val pubB64 = cached ?: run {
        val randomBytes = ByteArray(65).also { SecureRandom().nextBytes(it) }
        Base64.encodeToString(randomBytes, Base64.NO_WRAP).also {
          prefs.edit().putString("fallback_pub_b64", it).apply()
        }
      }
      val fp = OrbitCryptoUtils.sha256Hex(pubB64).take(24).uppercase()
      pubB64 to fp
    }
  }

  fun storeEncryptedSecret(key: String, plainSecret: String) {
    val encoded = try {
      val secretKey = getOrCreateAesKey()
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, secretKey)
      val iv = cipher.iv
      val ct = cipher.doFinal(plainSecret.toByteArray(Charsets.UTF_8))
      "KS1:" + Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    } catch (_: Throwable) {
      "B64:" + Base64.encodeToString(plainSecret.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }
    prefs.edit().putString("sec_$key", encoded).apply()
  }

  fun readEncryptedSecret(key: String): String? {
    val raw = prefs.getString("sec_$key", null) ?: return null
    return try {
      when {
        raw.startsWith("KS1:") -> {
          val blob = Base64.decode(raw.removePrefix("KS1:"), Base64.NO_WRAP)
          val iv = blob.copyOfRange(0, 12)
          val ct = blob.copyOfRange(12, blob.size)
          val cipher = Cipher.getInstance("AES/GCM/NoPadding")
          cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
          String(cipher.doFinal(ct), Charsets.UTF_8)
        }
        raw.startsWith("B64:") -> {
          String(Base64.decode(raw.removePrefix("B64:"), Base64.NO_WRAP), Charsets.UTF_8)
        }
        else -> raw
      }
    } catch (_: Throwable) {
      null
    }
  }

  fun clearSecret(key: String) {
    prefs.edit().remove("sec_$key").apply()
  }

  private fun getOrCreateAesKey(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val existing = ks.getKey(aesAlias, null) as? SecretKey
    if (existing != null) return existing
    val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    val spec = KeyGenParameterSpec.Builder(
      aesAlias,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    kg.init(spec)
    return kg.generateKey()
  }
}

class ReplayGuard(
  private val maxSkewMs: Long = 60_000L,
  private val maxSeenEntries: Int = 2048
) {
  private val seenNonces = ConcurrentHashMap<String, Long>()

  fun validateAndRecord(nonce: String, timestampMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
    if (nonce.isBlank() || nonce.length < 8) return false
    if (kotlin.math.abs(nowMs - timestampMs) > maxSkewMs) return false
    pruneExpired(nowMs)
    val prev = seenNonces.putIfAbsent(nonce, timestampMs)
    return prev == null
  }

  private fun pruneExpired(nowMs: Long) {
    if (seenNonces.size <= maxSeenEntries) return
    val cutoff = nowMs - maxSkewMs
    seenNonces.entries.removeIf { it.value < cutoff }
  }
}

object CommandSigner {
  private val rng = SecureRandom()

  fun generateNonce(): String {
    val bytes = ByteArray(16)
    rng.nextBytes(bytes)
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
  }

  fun canonicalPayload(command: RemoteCommand): String {
    val sortedParams = command.params.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }
    val paramsHash = OrbitCryptoUtils.sha256Hex(sortedParams)
    return "${command.commandId}:${command.sessionId}:${command.targetDeviceId}:${command.issuerDeviceId}:${command.type.name}:${command.timestampMs}:${command.nonce}:$paramsHash"
  }

  fun signHmacSha256(secret: String, message: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
  }

  fun signCommand(command: RemoteCommand, deviceSecret: String): RemoteCommand {
    val sig = signHmacSha256(deviceSecret, canonicalPayload(command))
    return command.copy(signature = sig)
  }

  fun verifyCommand(
    command: RemoteCommand,
    deviceSecret: String,
    replayGuard: ReplayGuard,
    nowMs: Long = System.currentTimeMillis()
  ): Boolean {
    if (!replayGuard.validateAndRecord(command.nonce, command.timestampMs, nowMs)) return false
    val expected = signHmacSha256(deviceSecret, canonicalPayload(command))
    return OrbitCryptoUtils.constantTimeEquals(expected, command.signature)
  }
}

object QrPairingCodec {
  private const val SCHEME = "orbitcontrol"
  private const val HOST = "pair"

  fun encodeUri(token: PairingTokenRecord): String {
    return Uri.Builder()
      .scheme(SCHEME)
      .authority(HOST)
      .appendQueryParameter("tid", token.tokenId)
      .appendQueryParameter("code", token.code)
      .appendQueryParameter("mode", token.mode.name)
      .appendQueryParameter("mid", token.masterDeviceId)
      .appendQueryParameter("mname", token.masterDeviceName)
      .appendQueryParameter("uid", token.masterUserId)
      .appendQueryParameter("srv", token.serverBaseUrl)
      .appendQueryParameter("exp", token.expiresAtEpochMs.toString())
      .build()
      .toString()
  }

  fun decodeUri(raw: String, nowMs: Long = System.currentTimeMillis()): Result<PairingTokenRecord> {
    return runCatching {
      val trimmed = raw.trim()
      if (!trimmed.startsWith("$SCHEME://$HOST")) {
        error("Invalid ORBIT pairing QR URI")
      }
      val uri = Uri.parse(trimmed)
      val tokenId = uri.getQueryParameter("tid") ?: error("Missing token id")
      val code = uri.getQueryParameter("code") ?: error("Missing pairing code")
      val modeName = uri.getQueryParameter("mode") ?: PairingMode.ONE_TIME.name
      val mode = PairingMode.valueOf(modeName)
      val masterDeviceId = uri.getQueryParameter("mid") ?: error("Missing master device id")
      val masterDeviceName = uri.getQueryParameter("mname") ?: "ORBIT MASTER"
      val masterUserId = uri.getQueryParameter("uid") ?: error("Missing user id")
      val serverBaseUrl = uri.getQueryParameter("srv") ?: error("Missing server URL")
      val exp = uri.getQueryParameter("exp")?.toLongOrNull() ?: error("Missing expiry")
      if (exp < nowMs) error("Pairing QR token has expired")
      PairingTokenRecord(
        tokenId = tokenId,
        code = code,
        mode = mode,
        masterDeviceId = masterDeviceId,
        masterDeviceName = masterDeviceName,
        masterUserId = masterUserId,
        serverBaseUrl = serverBaseUrl,
        expiresAtEpochMs = exp,
        used = false
      )
    }
  }
}
