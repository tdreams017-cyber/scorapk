package com.orbitcontrol.master.core

import android.content.Context
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.*
import com.orbitcontrol.shared.utils.OrbitCryptoUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.security.SecureRandom
import java.util.UUID

@Serializable
data class EmbeddedUserRecord(
  val id: String,
  val email: String,
  val displayName: String,
  val passwordHash: String,
  val createdAtEpochMs: Long
)

@Serializable
data class EmbeddedDbSnapshot(
  val users: MutableList<EmbeddedUserRecord> = mutableListOf(),
  val tokens: MutableMap<String, String> = mutableMapOf(),
  val devices: MutableList<DeviceRecord> = mutableListOf(),
  val deviceSecrets: MutableMap<String, String> = mutableMapOf(),
  val pairingTokens: MutableList<PairingTokenRecord> = mutableListOf(),
  val claimedPayloads: MutableMap<String, PairingClaimRequest> = mutableMapOf(),
  val policies: MutableMap<String, DevicePolicyConfig> = mutableMapOf(),
  val sessions: MutableList<DeviceSession> = mutableListOf(),
  val notifications: MutableList<OrbitNotificationRecord> = mutableListOf(),
  val auditLogs: MutableList<AuditLogRecord> = mutableListOf(),
  val settings: MutableMap<String, UserSettingsRecord> = mutableMapOf(),
  val transfers: MutableList<FileTransferRecord> = mutableListOf()
)

class OrbitEmbeddedStore(context: Context) {
  private val lock = Any()
  private val dbFile = File(context.filesDir, "orbit_embedded_db.json")
  private val transfersDir = File(context.filesDir, "orbit_embedded_transfers").apply { mkdirs() }
  private val state: EmbeddedDbSnapshot = loadSnapshot()

  private fun loadSnapshot(): EmbeddedDbSnapshot {
    if (!dbFile.exists()) return EmbeddedDbSnapshot()
    return runCatching {
      OrbitJson.decodeFromString<EmbeddedDbSnapshot>(dbFile.readText())
    }.getOrElse { EmbeddedDbSnapshot() }
  }

  private fun persist() {
    runCatching {
      dbFile.writeText(OrbitJson.encodeToString(state))
    }
  }

  private fun hashPassword(password: String, saltHex: String = randomHex(16)): String {
    val digest = OrbitCryptoUtils.sha256Hex("$saltHex:$password".toByteArray(Charsets.UTF_8))
    return "$saltHex:$digest"
  }

  private fun verifyPassword(password: String, stored: String): Boolean {
    val parts = stored.split(":", limit = 2)
    if (parts.size != 2) return false
    return hashPassword(password, parts[0]) == stored
  }

  private fun randomHex(bytesLen: Int): String {
    val bytes = ByteArray(bytesLen)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
  }

  private fun appendAuditLocked(
    userId: String,
    role: String,
    action: String,
    target: String,
    outcome: String,
    deviceId: String? = null,
    sessionId: String? = null
  ) {
    state.auditLogs.add(
      0,
      AuditLogRecord(
        id = UUID.randomUUID().toString(),
        userId = userId,
        deviceId = deviceId,
        sessionId = sessionId,
        actorRole = role,
        action = action,
        target = target,
        outcome = outcome,
        ipAddress = "127.0.0.1",
        createdAtEpochMs = System.currentTimeMillis()
      )
    )
    if (state.auditLogs.size > 200) {
      state.auditLogs.subList(200, state.auditLogs.size).clear()
    }
  }

  fun resolveUserIdFromAuthHeader(authHeader: String?): String? = synchronized(lock) {
    val raw = authHeader?.trim().orEmpty()
    val token = if (raw.startsWith("Bearer ", ignoreCase = true)) raw.substring(7).trim() else ""
    state.tokens[token]
  }

  fun register(req: RegisterRequest): Pair<Int, String> = synchronized(lock) {
    val email = req.email.trim().lowercase()
    val name = req.displayName.trim()
    if (!email.contains("@") || req.password.length < 8 || name.isBlank()) {
      return 400 to OrbitJson.encodeToString(ApiErrorResponse("يرجى إدخال بريد إلكتروني صحيح واسم ظاهر وكلمة مرور من 8 أحرف على الأقل"))
    }
    if (state.users.any { it.email == email }) {
      return 409 to OrbitJson.encodeToString(ApiErrorResponse("هذا البريد الإلكتروني مسجّل بالفعل — استخدم تسجيل الدخول"))
    }
    val now = System.currentTimeMillis()
    val userId = UUID.randomUUID().toString()
    val userRec = EmbeddedUserRecord(userId, email, name, hashPassword(req.password), now)
    state.users.add(userRec)
    state.settings[userId] = UserSettingsRecord(userId = userId, serverBaseUrl = OrbitNetworkUtils.EMBEDDED_LOOPBACK_URL)
    val access = "emb_${randomHex(24)}"
    val refresh = "emb_ref_${randomHex(24)}"
    state.tokens[access] = userId
    appendAuditLocked(userId, "OWNER", "AUTH_REGISTER", email, "SUCCESS")
    persist()

    val resp = AuthResponse(
      user = OrbitUser(userId, email, name, now, false),
      tokens = AuthTokens(access, refresh, now + 30L * 86_400_000L)
    )
    201 to OrbitJson.encodeToString(resp)
  }

  fun login(req: LoginRequest): Pair<Int, String> = synchronized(lock) {
    val email = req.email.trim().lowercase()
    val user = state.users.firstOrNull { it.email == email }
      ?: return 401 to OrbitJson.encodeToString(ApiErrorResponse("البريد الإلكتروني أو كلمة المرور غير صحيحة"))
    if (!verifyPassword(req.password, user.passwordHash)) {
      return 401 to OrbitJson.encodeToString(ApiErrorResponse("البريد الإلكتروني أو كلمة المرور غير صحيحة"))
    }
    val now = System.currentTimeMillis()
    val access = "emb_${randomHex(24)}"
    val refresh = "emb_ref_${randomHex(24)}"
    state.tokens[access] = user.id
    appendAuditLocked(user.id, "OWNER", "AUTH_LOGIN", email, "SUCCESS")
    persist()

    val resp = AuthResponse(
      user = OrbitUser(user.id, user.email, user.displayName, user.createdAtEpochMs, false),
      tokens = AuthTokens(access, refresh, now + 30L * 86_400_000L)
    )
    200 to OrbitJson.encodeToString(resp)
  }

  fun registerDevice(userId: String, dev: DeviceRecord): Pair<Int, String> = synchronized(lock) {
    val existingIdx = state.devices.indexOfFirst { it.id == dev.id }
    val updated = dev.copy(ownerUserId = userId, lastSeenEpochMs = System.currentTimeMillis(), isOnline = true)
    if (existingIdx >= 0) {
      if (state.devices[existingIdx].ownerUserId != userId) {
        return 403 to OrbitJson.encodeToString(ApiErrorResponse("الجهاز مملوك لحساب آخر"))
      }
      state.devices[existingIdx] = updated
    } else {
      state.devices.add(0, updated)
    }
    appendAuditLocked(userId, dev.role.name, "DEVICE_REGISTER", dev.deviceName, "SUCCESS", dev.id)
    persist()
    200 to OrbitJson.encodeToString(updated)
  }

  fun listDevices(userId: String): Pair<Int, String> = synchronized(lock) {
    val owned = state.devices.filter { it.ownerUserId == userId }.sortedByDescending { it.lastSeenEpochMs }
    200 to OrbitJson.encodeToString(owned)
  }

  fun getDevice(userId: String, deviceId: String): Pair<Int, String> = synchronized(lock) {
    val dev = state.devices.firstOrNull { it.id == deviceId && it.ownerUserId == userId }
      ?: return 404 to OrbitJson.encodeToString(ApiErrorResponse("الجهاز غير موجود"))
    200 to OrbitJson.encodeToString(dev)
  }

  fun deleteDevice(userId: String, deviceId: String): Pair<Int, String> = synchronized(lock) {
    val removed = state.devices.removeAll { it.id == deviceId && it.ownerUserId == userId }
    if (!removed) return 404 to OrbitJson.encodeToString(ApiErrorResponse("الجهاز غير موجود"))
    appendAuditLocked(userId, "OWNER", "DEVICE_UNPAIRED", deviceId, "SUCCESS", deviceId)
    persist()
    200 to """{"ok":true}"""
  }

  fun updateSnapshot(userId: String, deviceId: String, req: DeviceSnapshotUpdateRequest): Pair<Int, String> = synchronized(lock) {
    val idx = state.devices.indexOfFirst { it.id == deviceId && it.ownerUserId == userId }
    if (idx < 0) return 404 to OrbitJson.encodeToString(ApiErrorResponse("الجهاز غير موجود"))
    val updated = state.devices[idx].copy(
      telemetry = req.telemetry,
      capabilities = req.capabilities,
      permissions = req.permissions,
      lastSeenEpochMs = System.currentTimeMillis(),
      isOnline = true
    )
    state.devices[idx] = updated
    persist()
    200 to OrbitJson.encodeToString(updated)
  }

  fun createPairingToken(userId: String, req: CreatePairingTokenRequest, advertisedBaseUrl: String): Pair<Int, String> = synchronized(lock) {
    val ttl = if (req.mode == PairingMode.PERMANENT_ENROLLMENT) 365L * 86_400_000L else 15L * 60_000L
    val tok = PairingTokenRecord(
      tokenId = UUID.randomUUID().toString(),
      code = "ORB-${randomHex(3).uppercase()}",
      mode = req.mode,
      masterDeviceId = req.masterDeviceId,
      masterDeviceName = req.masterDeviceName,
      masterUserId = userId,
      serverBaseUrl = advertisedBaseUrl,
      expiresAtEpochMs = System.currentTimeMillis() + ttl,
      used = false
    )
    state.pairingTokens.add(0, tok)
    appendAuditLocked(userId, "MASTER", "PAIRING_TOKEN_CREATED", tok.code, "SUCCESS")
    persist()
    201 to OrbitJson.encodeToString(tok)
  }

  fun claimPairing(req: PairingClaimRequest): Pair<Int, String> = synchronized(lock) {
    val idx = state.pairingTokens.indexOfFirst { it.code.equals(req.code.trim(), ignoreCase = true) }
    if (idx < 0) return 404 to OrbitJson.encodeToString(ApiErrorResponse("رمز الاقتران غير موجود"))
    val tok = state.pairingTokens[idx]
    if (tok.expiresAtEpochMs < System.currentTimeMillis()) {
      return 410 to OrbitJson.encodeToString(ApiErrorResponse("انتهت صلاحية رمز الاقتران"))
    }
    if (tok.mode == PairingMode.ONE_TIME && tok.used) {
      return 409 to OrbitJson.encodeToString(ApiErrorResponse("تم استخدام رمز الاقتران مسبقاً"))
    }
    state.claimedPayloads[tok.tokenId] = req
    persist()
    200 to OrbitJson.encodeToString(tok)
  }

  fun approvePairing(userId: String, req: PairingApprovalRequest): Pair<Int, String> = synchronized(lock) {
    val idx = state.pairingTokens.indexOfFirst { it.tokenId == req.tokenId && it.masterUserId == userId }
    if (idx < 0) return 404 to OrbitJson.encodeToString(ApiErrorResponse("رمز الاقتران غير موجود"))
    val tok = state.pairingTokens[idx]
    if (!req.approved) {
      state.pairingTokens[idx] = tok.copy(used = true)
      appendAuditLocked(userId, "OWNER", "PAIRING_REJECTED", req.nodeDeviceId, "DENIED")
      persist()
      return 200 to OrbitJson.encodeToString(PairingApprovalResult(false, req.nodeDeviceId))
    }

    val claim = state.claimedPayloads[tok.tokenId]
    val devId = claim?.nodeDeviceId?.ifBlank { req.nodeDeviceId } ?: req.nodeDeviceId
    val secret = randomHex(24)
    state.deviceSecrets[devId] = secret

    val record = DeviceRecord(
      id = devId,
      ownerUserId = userId,
      deviceName = claim?.nodeDeviceName ?: "ORBIT NODE",
      manufacturer = claim?.manufacturer ?: "Android",
      model = claim?.model ?: "Device",
      oemVendor = OemVendor.OTHER,
      androidVersion = claim?.androidVersion ?: "14",
      sdkInt = claim?.sdkInt ?: 34,
      nodeAppVersion = claim?.nodeAppVersion ?: "1.0.0",
      role = DeviceRole.NODE,
      isOnline = true,
      connectionQuality = ConnectionQuality.GOOD,
      latencyMs = 20,
      lastSeenEpochMs = System.currentTimeMillis(),
      screenSharingActive = false,
      publicKeyFingerprint = claim?.publicKeyFingerprint ?: "FP-LOCAL",
      telemetry = DeviceTelemetry(100, false, 0, 0, 0, 0, "Wi-Fi", true, false, false, 50, 60, 1080, 2400)
    )
    state.devices.removeAll { it.id == devId }
    state.devices.add(0, record)
    if (tok.mode == PairingMode.ONE_TIME) {
      state.pairingTokens[idx] = tok.copy(used = true)
    }
    state.notifications.add(
      0,
      OrbitNotificationRecord(
        id = UUID.randomUUID().toString(),
        userId = userId,
        deviceId = devId,
        title = "تم إقران جهاز جديد",
        body = "تم ربط ${record.deviceName} بنجاح.",
        severity = "INFO",
        createdAtEpochMs = System.currentTimeMillis()
      )
    )
    appendAuditLocked(userId, "OWNER", "PAIRING_APPROVED", devId, "SUCCESS", devId)
    persist()
    200 to OrbitJson.encodeToString(PairingApprovalResult(true, devId, secret, record))
  }

  fun getPolicy(userId: String, deviceId: String): Pair<Int, String> = synchronized(lock) {
    if (state.devices.none { it.id == deviceId && it.ownerUserId == userId }) {
      return 404 to OrbitJson.encodeToString(ApiErrorResponse("الجهاز غير موجود"))
    }
    val policy = state.policies[deviceId] ?: DevicePolicyConfig(
      deviceId = deviceId,
      isDeviceOwnerActive = false,
      isDeviceAdminActive = false,
      updatedAtEpochMs = System.currentTimeMillis()
    )
    200 to OrbitJson.encodeToString(policy)
  }

  fun savePolicy(userId: String, deviceId: String, policy: DevicePolicyConfig): Pair<Int, String> = synchronized(lock) {
    if (state.devices.none { it.id == deviceId && it.ownerUserId == userId }) {
      return 404 to OrbitJson.encodeToString(ApiErrorResponse("الجهاز غير موجود"))
    }
    val saved = policy.copy(deviceId = deviceId, updatedAtEpochMs = System.currentTimeMillis())
    state.policies[deviceId] = saved
    appendAuditLocked(userId, "MASTER", "POLICY_UPDATED", deviceId, "SUCCESS", deviceId)
    persist()
    200 to OrbitJson.encodeToString(saved)
  }

  fun startSession(userId: String, req: StartSessionRequest): Pair<Int, String> = synchronized(lock) {
    val devIdx = state.devices.indexOfFirst { it.id == req.nodeDeviceId && it.ownerUserId == userId }
    if (devIdx < 0) return 404 to OrbitJson.encodeToString(ApiErrorResponse("الجهاز التابع غير موجود"))
    val now = System.currentTimeMillis()
    val sess = DeviceSession(
      id = UUID.randomUUID().toString(),
      masterDeviceId = req.masterDeviceId,
      nodeDeviceId = req.nodeDeviceId,
      userId = userId,
      type = req.type,
      state = SessionState.ACTIVE,
      startedAtEpochMs = now,
      expiresAtEpochMs = now + 4L * 3_600_000L,
      streamResolution = req.streamResolution,
      streamFps = req.streamFps
    )
    state.sessions.add(0, sess)
    state.devices[devIdx] = state.devices[devIdx].copy(
      activeSessionId = sess.id,
      screenSharingActive = req.type == SessionType.SCREEN_SHARE
    )
    appendAuditLocked(userId, "MASTER", "SESSION_STARTED", req.nodeDeviceId, "SUCCESS", req.nodeDeviceId, sess.id)
    persist()
    201 to OrbitJson.encodeToString(sess)
  }

  fun stopSession(userId: String, sessionId: String): Pair<Int, String> = synchronized(lock) {
    val idx = state.sessions.indexOfFirst { it.id == sessionId && it.userId == userId }
    if (idx < 0) return 404 to OrbitJson.encodeToString(ApiErrorResponse("الجلسة غير موجودة"))
    val now = System.currentTimeMillis()
    val updated = state.sessions[idx].copy(state = SessionState.ENDED, endedAtEpochMs = now)
    state.sessions[idx] = updated
    val devIdx = state.devices.indexOfFirst { it.id == updated.nodeDeviceId }
    if (devIdx >= 0) {
      state.devices[devIdx] = state.devices[devIdx].copy(activeSessionId = null, screenSharingActive = false)
    }
    appendAuditLocked(userId, "OWNER", "SESSION_STOPPED", updated.nodeDeviceId, "SUCCESS", updated.nodeDeviceId, sessionId)
    persist()
    200 to OrbitJson.encodeToString(updated)
  }

  fun listSessions(userId: String): Pair<Int, String> = synchronized(lock) {
    200 to OrbitJson.encodeToString(state.sessions.filter { it.userId == userId }.take(50))
  }

  fun initTransfer(userId: String, req: InitTransferRequest): Pair<Int, String> = synchronized(lock) {
    val id = UUID.randomUUID().toString()
    val safeName = req.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    File(transfersDir, "${id}_$safeName").writeBytes(ByteArray(0))
    val rec = FileTransferRecord(
      id = id,
      deviceId = req.deviceId,
      direction = req.direction,
      fileName = req.fileName,
      mimeType = req.mimeType,
      totalBytes = req.totalBytes,
      transferredBytes = 0L,
      chunkSize = req.chunkSize,
      expectedSha256 = req.expectedSha256,
      status = FileTransferStatus.IN_PROGRESS,
      updatedAtEpochMs = System.currentTimeMillis()
    )
    state.transfers.add(0, rec)
    persist()
    201 to OrbitJson.encodeToString(rec)
  }

  fun uploadChunk(transferId: String, req: TransferChunkRequest): Pair<Int, String> = synchronized(lock) {
    val idx = state.transfers.indexOfFirst { it.id == transferId }
    if (idx < 0) return 404 to OrbitJson.encodeToString(ApiErrorResponse("عملية النقل غير موجودة"))
    val rec = state.transfers[idx]
    val safeName = rec.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    val target = File(transfersDir, "${rec.id}_$safeName")
    val bytes = android.util.Base64.decode(req.dataBase64, android.util.Base64.DEFAULT)
    java.io.RandomAccessFile(target, "rw").use { raf ->
      raf.seek(req.offsetBytes)
      raf.write(bytes)
    }
    val transferred = maxOf(rec.transferredBytes, req.offsetBytes + bytes.size)
    val updated = rec.copy(transferredBytes = transferred, updatedAtEpochMs = System.currentTimeMillis())
    state.transfers[idx] = updated
    persist()
    200 to OrbitJson.encodeToString(updated)
  }

  fun finalizeTransfer(userId: String, transferId: String): Pair<Int, String> = synchronized(lock) {
    val idx = state.transfers.indexOfFirst { it.id == transferId }
    if (idx < 0) return 404 to OrbitJson.encodeToString(ApiErrorResponse("عملية النقل غير موجودة"))
    val rec = state.transfers[idx]
    val safeName = rec.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    val target = File(transfersDir, "${rec.id}_$safeName")
    val actualSha = OrbitCryptoUtils.sha256Hex(target.readBytes())
    val verified = rec.expectedSha256.isBlank() || actualSha == rec.expectedSha256
    val updated = rec.copy(
      verifiedSha256 = actualSha,
      integrityVerified = verified,
      status = if (verified) FileTransferStatus.COMPLETED else FileTransferStatus.FAILED,
      updatedAtEpochMs = System.currentTimeMillis()
    )
    state.transfers[idx] = updated
    appendAuditLocked(userId, "OWNER", "FILE_TRANSFER_FINALIZED", rec.fileName, updated.status.name, rec.deviceId)
    persist()
    200 to OrbitJson.encodeToString(updated)
  }

  fun listTransfers(deviceId: String?): Pair<Int, String> = synchronized(lock) {
    val list = if (deviceId.isNullOrBlank()) state.transfers else state.transfers.filter { it.deviceId == deviceId }
    200 to OrbitJson.encodeToString(list)
  }

  fun listNotifications(userId: String): Pair<Int, String> = synchronized(lock) {
    200 to OrbitJson.encodeToString(state.notifications.filter { it.userId == userId }.take(100))
  }

  fun pushNotification(userId: String, n: OrbitNotificationRecord): Pair<Int, String> = synchronized(lock) {
    state.notifications.add(0, n.copy(userId = userId))
    persist()
    201 to """{"ok":true}"""
  }

  fun listAuditLogs(userId: String): Pair<Int, String> = synchronized(lock) {
    200 to OrbitJson.encodeToString(state.auditLogs.filter { it.userId == userId }.take(200))
  }

  fun getSettings(userId: String): Pair<Int, String> = synchronized(lock) {
    val s = state.settings[userId] ?: UserSettingsRecord(userId = userId, serverBaseUrl = OrbitNetworkUtils.EMBEDDED_LOOPBACK_URL)
    200 to OrbitJson.encodeToString(s)
  }

  fun saveSettings(userId: String, s: UserSettingsRecord): Pair<Int, String> = synchronized(lock) {
    val updated = s.copy(userId = userId)
    state.settings[userId] = updated
    appendAuditLocked(userId, "OWNER", "SETTINGS_UPDATED", "user_settings", "SUCCESS")
    persist()
    200 to OrbitJson.encodeToString(updated)
  }

  fun isDeviceOwnedBy(userId: String, deviceId: String): Boolean = synchronized(lock) {
    state.devices.any { it.id == deviceId && it.ownerUserId == userId }
  }

  fun updateDeviceOnline(deviceId: String, online: Boolean) = synchronized(lock) {
    val idx = state.devices.indexOfFirst { it.id == deviceId }
    if (idx >= 0) {
      state.devices[idx] = state.devices[idx].copy(
        isOnline = online,
        connectionQuality = if (online) ConnectionQuality.GOOD else ConnectionQuality.OFFLINE,
        lastSeenEpochMs = System.currentTimeMillis()
      )
    }
  }
}
