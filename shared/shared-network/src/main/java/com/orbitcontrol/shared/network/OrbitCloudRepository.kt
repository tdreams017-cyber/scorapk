package com.orbitcontrol.shared.network

import androidx.annotation.Keep
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import com.orbitcontrol.shared.models.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

@Keep
@IgnoreExtraProperties
data class CloudCommandItem(
  val command: RemoteCommand,
  val status: String,
  val resultMessage: String? = null,
  val resultApps: List<InstalledAppRecord> = emptyList(),
  val resultFiles: List<RemoteFileItem> = emptyList()
)

class OrbitCloudRepository(private val db: FirebaseFirestore) {

  private val auth = Firebase.auth

  private fun requireUserId(): String {
    return auth.currentUser?.uid
      ?: throw IllegalStateException("يجب تسجيل الدخول بحساب Google قبل المزامنة السحابية.")
  }

  private fun userDoc(uid: String) = db.collection("users").document(uid)

  suspend fun upsertOwnerProfile(displayName: String, email: String): Result<OrbitUser> {
    var path = "users/unauthenticated"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid)
      path = ref.path
      val resolvedEmail = email.ifBlank { auth.currentUser?.email ?: "owner@orbit.cloud" }.take(200)
      val resolvedName = displayName.ifBlank { auth.currentUser?.displayName ?: "مالك ORBIT" }.take(100)
      val exists = ref.get().await().exists()
      if (!exists) {
        ref.set(
          mapOf(
            "userId" to uid,
            "email" to resolvedEmail,
            "displayName" to resolvedName,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      } else {
        ref.update(
          mapOf(
            "email" to resolvedEmail,
            "displayName" to resolvedName,
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      }
      Result.success(OrbitUser(uid, resolvedEmail, resolvedName, System.currentTimeMillis()))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun upsertDevice(device: DeviceRecord): Result<Unit> {
    var path = "users/unauthenticated/devices/${device.id}"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("devices").document(device.id)
      path = ref.path
      val telemetryMap = mapOf(
        "batteryPercent" to device.telemetry.batteryPercent,
        "charging" to device.telemetry.isCharging,
        "storageUsedBytes" to device.telemetry.storageUsedBytes,
        "storageTotalBytes" to device.telemetry.storageTotalBytes,
        "ramUsedMb" to device.telemetry.ramUsedMb,
        "ramTotalMb" to device.telemetry.ramTotalMb,
        "networkType" to device.telemetry.networkType,
        "wifiEnabled" to device.telemetry.wifiEnabled,
        "bluetoothEnabled" to device.telemetry.bluetoothEnabled,
        "gpsEnabled" to device.telemetry.gpsEnabled,
        "volumeLevelPercent" to device.telemetry.volumeLevelPercent,
        "brightnessPercent" to device.telemetry.brightnessPercent,
        "screenWidthPx" to device.telemetry.screenWidthPx,
        "screenHeightPx" to device.telemetry.screenHeightPx
      )
      val capsList = device.capabilities.take(40).map { c ->
        mapOf(
          "key" to c.key.name,
          "label" to c.label.take(120),
          "supported" to c.supported,
          "enabledNow" to c.enabledNow,
          "reasonIfUnavailable" to c.reasonIfUnavailable?.take(200)
        ).filterValues { it != null }
      }
      val permsList = device.permissions.take(40).map { p ->
        mapOf(
          "key" to p.key.name,
          "category" to p.category.name,
          "title" to p.title.take(120),
          "reason" to p.reason.take(240),
          "isGranted" to p.isGranted,
          "isSupportedOnDevice" to p.isSupportedOnDevice,
          "grantMethod" to p.grantMethod.take(160),
          "revokeMethod" to p.revokeMethod.take(160),
          "dependentFeatures" to p.dependentFeatures.take(8),
          "minAndroidApi" to p.minAndroidApi
        )
      }

      val snap = ref.get().await()
      if (!snap.exists()) {
        val createPayload = mutableMapOf<String, Any?>(
          "userId" to uid,
          "deviceName" to device.deviceName.take(120).ifBlank { "ORBIT Device" },
          "manufacturer" to device.manufacturer.take(80).ifBlank { "Android" },
          "model" to device.model.take(80).ifBlank { "Device" },
          "oemVendor" to device.oemVendor.name,
          "androidVersion" to device.androidVersion.take(32).ifBlank { "14" },
          "sdkInt" to device.sdkInt.coerceIn(21, 100),
          "nodeAppVersion" to device.nodeAppVersion.take(40).ifBlank { "1.0.0" },
          "role" to device.role.name,
          "online" to device.isOnline,
          "connectionQuality" to device.connectionQuality.name,
          "latencyMs" to device.latencyMs.coerceIn(0, 60000),
          "lastSeenEpochMs" to device.lastSeenEpochMs.coerceAtLeast(1L),
          "screenSharingActive" to device.screenSharingActive,
          "activeSessionId" to device.activeSessionId?.take(128),
          "publicKeyFingerprint" to device.publicKeyFingerprint.take(128).ifBlank { "KEYSTORE" },
          "telemetry" to telemetryMap,
          "capabilities" to capsList,
          "permissions" to permsList,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }
        ref.set(createPayload).await()
      } else {
        val updatePayload = mutableMapOf<String, Any?>(
          "deviceName" to device.deviceName.take(120).ifBlank { "ORBIT Device" },
          "manufacturer" to device.manufacturer.take(80).ifBlank { "Android" },
          "model" to device.model.take(80).ifBlank { "Device" },
          "oemVendor" to device.oemVendor.name,
          "androidVersion" to device.androidVersion.take(32).ifBlank { "14" },
          "sdkInt" to device.sdkInt.coerceIn(21, 100),
          "nodeAppVersion" to device.nodeAppVersion.take(40).ifBlank { "1.0.0" },
          "role" to device.role.name,
          "online" to device.isOnline,
          "connectionQuality" to device.connectionQuality.name,
          "latencyMs" to device.latencyMs.coerceIn(0, 60000),
          "lastSeenEpochMs" to device.lastSeenEpochMs.coerceAtLeast(1L),
          "screenSharingActive" to device.screenSharingActive,
          "activeSessionId" to (device.activeSessionId?.take(128) ?: FieldValue.delete()),
          "publicKeyFingerprint" to device.publicKeyFingerprint.take(128).ifBlank { "KEYSTORE" },
          "telemetry" to telemetryMap,
          "capabilities" to capsList,
          "permissions" to permsList,
          "updatedAt" to FieldValue.serverTimestamp()
        )
        ref.update(updatePayload).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun updateDeviceSnapshot(
    deviceId: String,
    telemetry: DeviceTelemetry,
    capabilities: List<DeviceCapability>,
    permissions: List<PermissionStatusRecord>,
    screenSharingActive: Boolean,
    activeSessionId: String?
  ): Result<Unit> {
    var path = "users/unauthenticated/devices/$deviceId"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("devices").document(deviceId)
      path = ref.path
      if (!ref.get().await().exists()) return Result.success(Unit)
      val telemetryMap = mapOf(
        "batteryPercent" to telemetry.batteryPercent,
        "charging" to telemetry.isCharging,
        "storageUsedBytes" to telemetry.storageUsedBytes,
        "storageTotalBytes" to telemetry.storageTotalBytes,
        "ramUsedMb" to telemetry.ramUsedMb,
        "ramTotalMb" to telemetry.ramTotalMb,
        "networkType" to telemetry.networkType,
        "wifiEnabled" to telemetry.wifiEnabled,
        "bluetoothEnabled" to telemetry.bluetoothEnabled,
        "gpsEnabled" to telemetry.gpsEnabled,
        "volumeLevelPercent" to telemetry.volumeLevelPercent,
        "brightnessPercent" to telemetry.brightnessPercent,
        "screenWidthPx" to telemetry.screenWidthPx,
        "screenHeightPx" to telemetry.screenHeightPx
      )
      val capsList = capabilities.take(40).map { c ->
        mapOf(
          "key" to c.key.name,
          "label" to c.label.take(120),
          "supported" to c.supported,
          "enabledNow" to c.enabledNow,
          "reasonIfUnavailable" to c.reasonIfUnavailable?.take(200)
        ).filterValues { it != null }
      }
      val permsList = permissions.take(40).map { p ->
        mapOf(
          "key" to p.key.name,
          "category" to p.category.name,
          "title" to p.title.take(120),
          "reason" to p.reason.take(240),
          "isGranted" to p.isGranted,
          "isSupportedOnDevice" to p.isSupportedOnDevice,
          "grantMethod" to p.grantMethod.take(160),
          "revokeMethod" to p.revokeMethod.take(160),
          "dependentFeatures" to p.dependentFeatures.take(8),
          "minAndroidApi" to p.minAndroidApi
        )
      }
      ref.update(
        mapOf(
          "online" to true,
          "connectionQuality" to ConnectionQuality.GOOD.name,
          "lastSeenEpochMs" to System.currentTimeMillis(),
          "screenSharingActive" to screenSharingActive,
          "activeSessionId" to (activeSessionId?.take(128) ?: FieldValue.delete()),
          "telemetry" to telemetryMap,
          "capabilities" to capsList,
          "permissions" to permsList,
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  fun observeDevices(): Flow<List<DeviceRecord>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/devices"
    emitAll(
      userDoc(uid).collection("devices")
        .orderBy("lastSeenEpochMs", Query.Direction.DESCENDING)
        .snapshots()
        .map { snap -> snap.documents.mapNotNull { docToDeviceRecord(it, uid) } }
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
          val toLog = fsErr ?: (err as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw err
        }
    )
  }

  suspend fun createPairingToken(
    masterDeviceId: String,
    masterDeviceName: String,
    mode: PairingMode
  ): Result<PairingTokenRecord> {
    var path = "users/unauthenticated/pairingTokens"
    return try {
      val uid = requireUserId()
      val tokenId = UUID.randomUUID().toString()
      val code = "ORB-${tokenId.take(6).uppercase()}"
      val expires = System.currentTimeMillis() + 15 * 60_000L
      val ref = userDoc(uid).collection("pairingTokens").document(tokenId)
      path = ref.path
      ref.set(
        mapOf(
          "userId" to uid,
          "code" to code,
          "mode" to mode.name,
          "masterDeviceId" to masterDeviceId.take(128),
          "masterDeviceName" to masterDeviceName.take(120).ifBlank { "ORBIT MASTER" },
          "used" to false,
          "expiresAtEpochMs" to expires,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(
        PairingTokenRecord(
          tokenId = tokenId,
          code = code,
          mode = mode,
          masterDeviceId = masterDeviceId,
          masterDeviceName = masterDeviceName,
          masterUserId = uid,
          serverBaseUrl = "cloud://firestore",
          expiresAtEpochMs = expires,
          used = false
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun claimPairingByCode(code: String, nodeDeviceId: String, nodeName: String): Result<PairingTokenRecord> {
    var path = "users/unauthenticated/pairingTokens"
    return try {
      val uid = requireUserId()
      val col = userDoc(uid).collection("pairingTokens")
      path = col.path
      val snap = col.whereEqualTo("code", code.trim().uppercase()).limit(1).get().await()
      val doc = snap.documents.firstOrNull()
        ?: return Result.failure(IllegalArgumentException("رمز الاقتران غير موجود في حسابك السحابي"))
      val data = doc.data ?: return Result.failure(IllegalStateException("بيانات الرمز غير مكتملة"))
      val expiresAt = (data["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L
      if (expiresAt < System.currentTimeMillis()) {
        return Result.failure(IllegalStateException("انتهت صلاحية رمز الاقتران — أنشئ رمزاً جديداً من ORBIT MASTER"))
      }
      val used = data["used"] as? Boolean ?: false
      val approved = data["approved"] as? Boolean
      if (!(used && approved != null)) {
        doc.reference.update(
          mapOf(
            "claimedNodeDeviceId" to nodeDeviceId.take(128),
            "claimedNodeName" to nodeName.take(120).ifBlank { "ORBIT NODE" },
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      }
      val mode = enumValues<PairingMode>().firstOrNull { it.name == data["mode"] as? String } ?: PairingMode.ONE_TIME
      Result.success(
        PairingTokenRecord(
          tokenId = doc.id,
          code = data["code"] as? String ?: code,
          mode = mode,
          masterDeviceId = data["masterDeviceId"] as? String ?: "",
          masterDeviceName = data["masterDeviceName"] as? String ?: "ORBIT MASTER",
          masterUserId = uid,
          serverBaseUrl = "cloud://firestore",
          expiresAtEpochMs = expiresAt,
          used = used
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun approvePairingToken(tokenId: String, nodeDeviceId: String, approved: Boolean): Result<Unit> {
    var path = "users/unauthenticated/pairingTokens/$tokenId"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("pairingTokens").document(tokenId)
      path = ref.path
      val snap = ref.get().await()
      if (snap.exists()) {
        val data = snap.data.orEmpty()
        val alreadyFinal = (data["used"] as? Boolean == true) && data.containsKey("approved")
        if (!alreadyFinal) {
          ref.update(
            mapOf(
              "used" to true,
              "claimedNodeDeviceId" to nodeDeviceId.take(128),
              "approved" to approved,
              "updatedAt" to FieldValue.serverTimestamp()
            )
          ).await()
        }
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun unpairDevice(deviceId: String): Result<Unit> {
    var path = "users/unauthenticated/devices/$deviceId"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("devices").document(deviceId)
      path = ref.path
      ref.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, path)
      Result.failure(e)
    }
  }

  suspend fun startSession(
    masterDeviceId: String,
    nodeDeviceId: String,
    type: SessionType,
    streamResolution: String,
    streamFps: Int
  ): Result<DeviceSession> {
    var path = "users/unauthenticated/sessions"
    return try {
      val uid = requireUserId()
      val sessionId = UUID.randomUUID().toString()
      val now = System.currentTimeMillis()
      val expires = now + 60 * 60_000L
      val ref = userDoc(uid).collection("sessions").document(sessionId)
      path = ref.path
      ref.set(
        mapOf(
          "userId" to uid,
          "masterDeviceId" to masterDeviceId.take(128),
          "nodeDeviceId" to nodeDeviceId.take(128),
          "type" to type.name,
          "state" to SessionState.ACTIVE.name,
          "streamResolution" to streamResolution.take(40).ifBlank { "540p" },
          "streamFps" to streamFps.coerceIn(1, 120),
          "audioEnabled" to false,
          "cameraLens" to "NONE",
          "startedAtEpochMs" to now,
          "expiresAtEpochMs" to expires,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(
        DeviceSession(
          id = sessionId,
          masterDeviceId = masterDeviceId,
          nodeDeviceId = nodeDeviceId,
          userId = uid,
          type = type,
          state = SessionState.ACTIVE,
          startedAtEpochMs = now,
          expiresAtEpochMs = expires,
          streamResolution = streamResolution,
          streamFps = streamFps
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun stopSession(sessionId: String): Result<Unit> {
    var path = "users/unauthenticated/sessions/$sessionId"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("sessions").document(sessionId)
      path = ref.path
      val snap = ref.get().await()
      if (snap.exists()) {
        val state = snap.getString("state")
        if (state != SessionState.ENDED.name && state != SessionState.REVOKED.name) {
          ref.update(
            mapOf(
              "state" to SessionState.ENDED.name,
              "endedAtEpochMs" to System.currentTimeMillis(),
              "updatedAt" to FieldValue.serverTimestamp()
            )
          ).await()
        }
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  fun observeActiveSessionForNode(nodeDeviceId: String): Flow<DeviceSession?> = flow {
    val uid = requireUserId()
    val path = "users/$uid/sessions"
    emitAll(
      userDoc(uid).collection("sessions")
        .whereEqualTo("nodeDeviceId", nodeDeviceId)
        .snapshots()
        .map { snap ->
          snap.documents
            .mapNotNull { docToSession(it, uid) }
            .filter { it.state == SessionState.ACTIVE || it.state == SessionState.PAUSED }
            .maxByOrNull { it.startedAtEpochMs }
        }
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
          val toLog = fsErr ?: (err as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw err
        }
    )
  }

  suspend fun dispatchCommand(cmd: RemoteCommand): Result<Unit> {
    var path = "users/unauthenticated/commands/${cmd.commandId}"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("commands").document(cmd.commandId)
      path = ref.path
      ref.set(
        mapOf(
          "userId" to uid,
          "sessionId" to cmd.sessionId.take(128).ifBlank { "direct" },
          "targetDeviceId" to cmd.targetDeviceId.take(128),
          "issuerDeviceId" to cmd.issuerDeviceId.take(128),
          "type" to cmd.type.name,
          "status" to "PENDING",
          "params" to cmd.params,
          "timestampMs" to cmd.timestampMs.coerceAtLeast(1L),
          "nonce" to cmd.nonce.take(128),
          "signature" to cmd.signature.take(256),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun completeCommand(
    commandId: String,
    success: Boolean,
    message: String,
    apps: List<InstalledAppRecord>? = null,
    files: List<RemoteFileItem>? = null
  ): Result<Unit> {
    var path = "users/unauthenticated/commands/$commandId"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("commands").document(commandId)
      path = ref.path
      val payload = mutableMapOf<String, Any?>(
        "status" to if (success) "COMPLETED" else "FAILED",
        "resultMessage" to message.take(500),
        "updatedAt" to FieldValue.serverTimestamp()
      )
      if (apps != null) {
        payload["resultApps"] = apps.take(250).map { app ->
          mapOf(
            "packageName" to app.packageName,
            "appName" to app.appName,
            "versionName" to app.versionName,
            "versionCode" to app.versionCode,
            "isSystemApp" to app.isSystemApp,
            "canLaunch" to app.canLaunch
          )
        }
      }
      if (files != null) {
        payload["resultFiles"] = files.take(250).map { f ->
          mapOf(
            "id" to f.id,
            "name" to f.name,
            "pathOrUri" to f.pathOrUri,
            "isDirectory" to f.isDirectory,
            "sizeBytes" to f.sizeBytes,
            "mimeType" to f.mimeType,
            "kind" to f.kind.name,
            "lastModifiedEpochMs" to f.lastModifiedEpochMs
          )
        }
      }
      ref.update(payload.filterValues { it != null }).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  fun observePendingCommands(nodeDeviceId: String): Flow<List<RemoteCommand>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/commands"
    emitAll(
      userDoc(uid).collection("commands")
        .whereEqualTo("targetDeviceId", nodeDeviceId)
        .whereEqualTo("status", "PENDING")
        .snapshots()
        .map { snap -> snap.documents.mapNotNull { docToCommand(it)?.command }.sortedBy { it.timestampMs } }
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
          val toLog = fsErr ?: (err as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw err
        }
    )
  }

  fun observeCommandResults(issuerDeviceId: String): Flow<List<CloudCommandItem>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/commands"
    emitAll(
      userDoc(uid).collection("commands")
        .whereEqualTo("issuerDeviceId", issuerDeviceId)
        .snapshots()
        .map { snap -> snap.documents.mapNotNull { docToCommand(it) }.sortedByDescending { it.command.timestampMs } }
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
          val toLog = fsErr ?: (err as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw err
        }
    )
  }

  suspend fun publishScreenFrame(deviceId: String, frame: ScreenFramePayload): Result<Unit> {
    var path = "users/unauthenticated/screenFrames/$deviceId"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("screenFrames").document(deviceId)
      path = ref.path
      val safeB64 = frame.dataBase64.take(700_000)
      if (safeB64.isEmpty()) return Result.success(Unit)
      val exists = ref.get().await().exists()
      if (!exists) {
        ref.set(
          mapOf(
            "userId" to uid,
            "deviceId" to deviceId.take(128),
            "sessionId" to frame.sessionId.take(128).ifBlank { "cloud-stream" },
            "sequence" to frame.sequence.coerceAtLeast(0L),
            "width" to frame.width.coerceIn(1, 4096),
            "height" to frame.height.coerceIn(1, 4096),
            "rotationDegrees" to frame.rotationDegrees.coerceIn(0, 360),
            "format" to frame.format.take(32),
            "dataBase64" to safeB64,
            "capturedAtEpochMs" to frame.capturedAtEpochMs.coerceAtLeast(1L),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      } else {
        ref.update(
          mapOf(
            "sessionId" to frame.sessionId.take(128).ifBlank { "cloud-stream" },
            "sequence" to frame.sequence.coerceAtLeast(0L),
            "width" to frame.width.coerceIn(1, 4096),
            "height" to frame.height.coerceIn(1, 4096),
            "rotationDegrees" to frame.rotationDegrees.coerceIn(0, 360),
            "format" to frame.format.take(32),
            "dataBase64" to safeB64,
            "capturedAtEpochMs" to frame.capturedAtEpochMs.coerceAtLeast(1L),
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  fun observeScreenFrame(deviceId: String): Flow<ScreenFramePayload?> = flow {
    val uid = requireUserId()
    val path = "users/$uid/screenFrames/$deviceId"
    emitAll(
      userDoc(uid).collection("screenFrames").document(deviceId)
        .snapshots()
        .map { doc ->
          if (!doc.exists()) null
          else {
            val data = doc.data ?: return@map null
            ScreenFramePayload(
              sessionId = data["sessionId"] as? String ?: "",
              sequence = (data["sequence"] as? Number)?.toLong() ?: 0L,
              width = (data["width"] as? Number)?.toInt() ?: 0,
              height = (data["height"] as? Number)?.toInt() ?: 0,
              rotationDegrees = (data["rotationDegrees"] as? Number)?.toInt() ?: 0,
              format = data["format"] as? String ?: "JPEG_BASE64",
              dataBase64 = data["dataBase64"] as? String ?: return@map null,
              capturedAtEpochMs = (data["capturedAtEpochMs"] as? Number)?.toLong() ?: 0L
            )
          }
        }
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
          val toLog = fsErr ?: (err as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.GET, path)
          }
          throw err
        }
    )
  }

  suspend fun savePolicy(policy: DevicePolicyConfig): Result<DevicePolicyConfig> {
    var path = "users/unauthenticated/policies/${policy.deviceId}"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("policies").document(policy.deviceId)
      path = ref.path
      val now = System.currentTimeMillis()
      val exists = ref.get().await().exists()
      if (!exists) {
        ref.set(
          mapOf(
            "userId" to uid,
            "deviceId" to policy.deviceId.take(128),
            "deviceOwnerActive" to policy.isDeviceOwnerActive,
            "deviceAdminActive" to policy.isDeviceAdminActive,
            "passwordMinLength" to policy.passwordMinLength.coerceIn(4, 16),
            "cameraDisabled" to policy.cameraDisabled,
            "screenCaptureDisabled" to policy.screenCaptureDisabled,
            "kioskModeEnabled" to policy.kioskModeEnabled,
            "kioskPackageName" to policy.kioskPackageName.take(200),
            "autoUpdatePolicy" to policy.autoUpdatePolicy.take(40),
            "disallowedPackages" to policy.disallowedPackages.take(50),
            "wifiLockdownSsid" to policy.wifiLockdownSsid.take(100),
            "updatedAtEpochMs" to now,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      } else {
        ref.update(
          mapOf(
            "deviceOwnerActive" to policy.isDeviceOwnerActive,
            "deviceAdminActive" to policy.isDeviceAdminActive,
            "passwordMinLength" to policy.passwordMinLength.coerceIn(4, 16),
            "cameraDisabled" to policy.cameraDisabled,
            "screenCaptureDisabled" to policy.screenCaptureDisabled,
            "kioskModeEnabled" to policy.kioskModeEnabled,
            "kioskPackageName" to policy.kioskPackageName.take(200),
            "autoUpdatePolicy" to policy.autoUpdatePolicy.take(40),
            "disallowedPackages" to policy.disallowedPackages.take(50),
            "wifiLockdownSsid" to policy.wifiLockdownSsid.take(100),
            "updatedAtEpochMs" to now,
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      }
      Result.success(policy.copy(updatedAtEpochMs = now))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun getPolicy(deviceId: String): Result<DevicePolicyConfig?> {
    var path = "users/unauthenticated/policies/$deviceId"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("policies").document(deviceId)
      path = ref.path
      val doc = ref.get().await()
      if (!doc.exists()) return Result.success(null)
      val d = doc.data ?: return Result.success(null)
      Result.success(
        DevicePolicyConfig(
          deviceId = d["deviceId"] as? String ?: deviceId,
          isDeviceOwnerActive = d["deviceOwnerActive"] as? Boolean ?: false,
          isDeviceAdminActive = d["deviceAdminActive"] as? Boolean ?: false,
          passwordMinLength = (d["passwordMinLength"] as? Number)?.toInt() ?: 6,
          cameraDisabled = d["cameraDisabled"] as? Boolean ?: false,
          screenCaptureDisabled = d["screenCaptureDisabled"] as? Boolean ?: false,
          kioskModeEnabled = d["kioskModeEnabled"] as? Boolean ?: false,
          kioskPackageName = d["kioskPackageName"] as? String ?: "",
          autoUpdatePolicy = d["autoUpdatePolicy"] as? String ?: "SYSTEM_DEFAULT",
          disallowedPackages = (d["disallowedPackages"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
          wifiLockdownSsid = d["wifiLockdownSsid"] as? String ?: "",
          updatedAtEpochMs = (d["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, path)
      Result.failure(e)
    }
  }

  suspend fun pushNotification(notification: OrbitNotificationRecord): Result<Unit> {
    var path = "users/unauthenticated/notifications"
    return try {
      val uid = requireUserId()
      val id = notification.id.ifBlank { UUID.randomUUID().toString() }
      val ref = userDoc(uid).collection("notifications").document(id)
      path = ref.path
      val sev = if (notification.severity in listOf("INFO", "WARNING", "CRITICAL")) notification.severity else "INFO"
      ref.set(
        mapOf(
          "userId" to uid,
          "deviceId" to notification.deviceId.take(128).ifBlank { "node" },
          "title" to notification.title.take(200).ifBlank { "إشعار" },
          "body" to notification.body.take(1000),
          "severity" to sev,
          "sourceApp" to notification.sourceApp.take(150).ifBlank { "ORBIT" },
          "read" to notification.isRead,
          "createdAtEpochMs" to notification.createdAtEpochMs.coerceAtLeast(1L),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  fun observeNotifications(): Flow<List<OrbitNotificationRecord>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/notifications"
    emitAll(
      userDoc(uid).collection("notifications")
        .orderBy("createdAtEpochMs", Query.Direction.DESCENDING)
        .limit(50)
        .snapshots()
        .map { snap ->
          snap.documents.mapNotNull { doc ->
            val d = doc.data ?: return@mapNotNull null
            OrbitNotificationRecord(
              id = doc.id,
              userId = d["userId"] as? String ?: uid,
              deviceId = d["deviceId"] as? String ?: "",
              title = d["title"] as? String ?: "",
              body = d["body"] as? String ?: "",
              severity = d["severity"] as? String ?: "INFO",
              sourceApp = d["sourceApp"] as? String ?: "ORBIT",
              isRead = d["read"] as? Boolean ?: false,
              createdAtEpochMs = (d["createdAtEpochMs"] as? Number)?.toLong() ?: 0L
            )
          }
        }
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
          val toLog = fsErr ?: (err as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw err
        }
    )
  }

  suspend fun addAuditLog(actorRole: String, action: String, target: String, outcome: String, deviceId: String? = null): Result<Unit> {
    var path = "users/unauthenticated/auditLogs"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("auditLogs").document(UUID.randomUUID().toString())
      path = ref.path
      val payload = mutableMapOf<String, Any?>(
        "userId" to uid,
        "deviceId" to deviceId?.take(128),
        "actorRole" to actorRole.take(40).ifBlank { "OWNER" },
        "action" to action.take(120).ifBlank { "ACTION" },
        "target" to target.take(200).ifBlank { "workspace" },
        "outcome" to outcome.take(40).ifBlank { "SUCCESS" },
        "createdAtEpochMs" to System.currentTimeMillis(),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
      ).filterValues { it != null }
      ref.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  fun observeAuditLogs(): Flow<List<AuditLogRecord>> = flow {
    val uid = requireUserId()
    val path = "users/$uid/auditLogs"
    emitAll(
      userDoc(uid).collection("auditLogs")
        .orderBy("createdAtEpochMs", Query.Direction.DESCENDING)
        .limit(60)
        .snapshots()
        .map { snap ->
          snap.documents.mapNotNull { doc ->
            val d = doc.data ?: return@mapNotNull null
            AuditLogRecord(
              id = doc.id,
              userId = d["userId"] as? String ?: uid,
              deviceId = d["deviceId"] as? String,
              sessionId = d["sessionId"] as? String,
              actorRole = d["actorRole"] as? String ?: "",
              action = d["action"] as? String ?: "",
              target = d["target"] as? String ?: "",
              outcome = d["outcome"] as? String ?: "",
              createdAtEpochMs = (d["createdAtEpochMs"] as? Number)?.toLong() ?: 0L
            )
          }
        }
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
          val toLog = fsErr ?: (err as? Exception)
          if (toLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, OperationType.LIST, path)
          }
          throw err
        }
    )
  }

  suspend fun recordCloudFileUpload(
    deviceId: String,
    fileName: String,
    mimeType: String,
    bytes: ByteArray,
    sha256: String
  ): Result<FileTransferRecord> {
    var path = "users/unauthenticated/fileTransfers"
    return try {
      val uid = requireUserId()
      if (bytes.size > 500_000) {
        return Result.failure(IllegalArgumentException("الحد الأقصى للنقل السحابي المباشر هو 500 كيلوبايت للملف"))
      }
      val transferId = UUID.randomUUID().toString()
      val ref = userDoc(uid).collection("fileTransfers").document(transferId)
      path = ref.path
      val now = System.currentTimeMillis()
      val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
      ref.set(
        mapOf(
          "userId" to uid,
          "deviceId" to deviceId.take(128),
          "direction" to "UPLOAD",
          "fileName" to fileName.take(200).ifBlank { "file.bin" },
          "mimeType" to mimeType.take(120).ifBlank { "application/octet-stream" },
          "totalBytes" to bytes.size.toLong(),
          "transferredBytes" to bytes.size.toLong(),
          "expectedSha256" to sha256.take(128),
          "verifiedSha256" to sha256.take(128),
          "integrityVerified" to true,
          "status" to FileTransferStatus.COMPLETED.name,
          "dataBase64" to b64,
          "updatedAtEpochMs" to now,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(
        FileTransferRecord(
          id = transferId,
          deviceId = deviceId,
          direction = "UPLOAD",
          fileName = fileName,
          mimeType = mimeType,
          totalBytes = bytes.size.toLong(),
          transferredBytes = bytes.size.toLong(),
          chunkSize = bytes.size,
          expectedSha256 = sha256,
          verifiedSha256 = sha256,
          integrityVerified = true,
          status = FileTransferStatus.COMPLETED,
          updatedAtEpochMs = now
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun listFileTransfers(deviceId: String): Result<List<FileTransferRecord>> {
    var path = "users/unauthenticated/fileTransfers"
    return try {
      val uid = requireUserId()
      val col = userDoc(uid).collection("fileTransfers")
      path = col.path
      val snap = col.whereEqualTo("deviceId", deviceId).get().await()
      val list = snap.documents.mapNotNull { doc ->
        val d = doc.data ?: return@mapNotNull null
        val st = enumValues<FileTransferStatus>().firstOrNull { it.name == d["status"] as? String } ?: FileTransferStatus.COMPLETED
        FileTransferRecord(
          id = doc.id,
          deviceId = d["deviceId"] as? String ?: deviceId,
          direction = d["direction"] as? String ?: "UPLOAD",
          fileName = d["fileName"] as? String ?: "",
          mimeType = d["mimeType"] as? String ?: "application/octet-stream",
          totalBytes = (d["totalBytes"] as? Number)?.toLong() ?: 0L,
          transferredBytes = (d["transferredBytes"] as? Number)?.toLong() ?: 0L,
          chunkSize = 65_536,
          expectedSha256 = d["expectedSha256"] as? String ?: "",
          verifiedSha256 = d["verifiedSha256"] as? String,
          integrityVerified = d["integrityVerified"] as? Boolean ?: false,
          status = st,
          updatedAtEpochMs = (d["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
        )
      }.sortedByDescending { it.updatedAtEpochMs }
      Result.success(list)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      Result.failure(e)
    }
  }

  suspend fun saveSettings(settings: UserSettingsRecord): Result<UserSettingsRecord> {
    var path = "users/unauthenticated/settings/default"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("settings").document("default")
      path = ref.path
      val exists = ref.get().await().exists()
      val retention = settings.auditRetentionDays.coerceIn(7, 3650)
      if (!exists) {
        ref.set(
          mapOf(
            "userId" to uid,
            "preferredStreamPreset" to settings.preferredStreamPreset.name,
            "autoReconnectEnabled" to settings.autoReconnectEnabled,
            "requireSessionApprovalOnNode" to settings.requireSessionApprovalOnNode,
            "auditRetentionDays" to retention,
            "pushNotificationsEnabled" to settings.pushNotificationsEnabled,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      } else {
        ref.update(
          mapOf(
            "preferredStreamPreset" to settings.preferredStreamPreset.name,
            "autoReconnectEnabled" to settings.autoReconnectEnabled,
            "requireSessionApprovalOnNode" to settings.requireSessionApprovalOnNode,
            "auditRetentionDays" to retention,
            "pushNotificationsEnabled" to settings.pushNotificationsEnabled,
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      }
      Result.success(settings.copy(userId = uid, auditRetentionDays = retention))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun getSettings(): Result<UserSettingsRecord?> {
    var path = "users/unauthenticated/settings/default"
    return try {
      val uid = requireUserId()
      val ref = userDoc(uid).collection("settings").document("default")
      path = ref.path
      val doc = ref.get().await()
      if (!doc.exists()) return Result.success(null)
      val d = doc.data ?: return Result.success(null)
      val preset = enumValues<StreamQualityPreset>().firstOrNull {
        it.name == d["preferredStreamPreset"] as? String
      } ?: StreamQualityPreset.BALANCED_540P
      Result.success(
        UserSettingsRecord(
          userId = uid,
          serverBaseUrl = "cloud://firestore",
          preferredStreamPreset = preset,
          autoReconnectEnabled = d["autoReconnectEnabled"] as? Boolean ?: true,
          requireSessionApprovalOnNode = d["requireSessionApprovalOnNode"] as? Boolean ?: true,
          auditRetentionDays = (d["auditRetentionDays"] as? Number)?.toInt() ?: 90,
          pushNotificationsEnabled = d["pushNotificationsEnabled"] as? Boolean ?: true
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, path)
      Result.failure(e)
    }
  }

  private fun docToDeviceRecord(doc: DocumentSnapshot, uid: String): DeviceRecord? {
    val d = doc.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
    val telMap = d["telemetry"] as? Map<*, *> ?: emptyMap<String, Any>()
    val telemetry = DeviceTelemetry(
      batteryPercent = (telMap["batteryPercent"] as? Number)?.toInt() ?: 0,
      isCharging = telMap["charging"] as? Boolean ?: false,
      storageUsedBytes = (telMap["storageUsedBytes"] as? Number)?.toLong() ?: 0L,
      storageTotalBytes = (telMap["storageTotalBytes"] as? Number)?.toLong() ?: 0L,
      ramUsedMb = (telMap["ramUsedMb"] as? Number)?.toLong() ?: 0L,
      ramTotalMb = (telMap["ramTotalMb"] as? Number)?.toLong() ?: 0L,
      networkType = telMap["networkType"] as? String ?: "غير معروف",
      wifiEnabled = telMap["wifiEnabled"] as? Boolean ?: false,
      bluetoothEnabled = telMap["bluetoothEnabled"] as? Boolean ?: false,
      gpsEnabled = telMap["gpsEnabled"] as? Boolean ?: false,
      volumeLevelPercent = (telMap["volumeLevelPercent"] as? Number)?.toInt() ?: 50,
      brightnessPercent = (telMap["brightnessPercent"] as? Number)?.toInt() ?: 50,
      screenWidthPx = (telMap["screenWidthPx"] as? Number)?.toInt() ?: 1080,
      screenHeightPx = (telMap["screenHeightPx"] as? Number)?.toInt() ?: 1920
    )
    val caps = (d["capabilities"] as? List<*>)?.mapNotNull { item ->
      val m = item as? Map<*, *> ?: return@mapNotNull null
      val key = enumValues<CapabilityKey>().firstOrNull { it.name == m["key"] as? String } ?: return@mapNotNull null
      DeviceCapability(
        key = key,
        label = m["label"] as? String ?: key.name,
        supported = m["supported"] as? Boolean ?: false,
        enabledNow = m["enabledNow"] as? Boolean ?: false,
        reasonIfUnavailable = m["reasonIfUnavailable"] as? String
      )
    } ?: emptyList()

    val perms = (d["permissions"] as? List<*>)?.mapNotNull { item ->
      val m = item as? Map<*, *> ?: return@mapNotNull null
      val key = enumValues<PermissionKey>().firstOrNull { it.name == m["key"] as? String } ?: return@mapNotNull null
      val cat = enumValues<PermissionCategory>().firstOrNull { it.name == m["category"] as? String } ?: PermissionCategory.NORMAL
      PermissionStatusRecord(
        key = key,
        category = cat,
        title = m["title"] as? String ?: key.name,
        reason = m["reason"] as? String ?: "",
        isGranted = m["isGranted"] as? Boolean ?: false,
        isSupportedOnDevice = m["isSupportedOnDevice"] as? Boolean ?: true,
        grantMethod = m["grantMethod"] as? String ?: "",
        revokeMethod = m["revokeMethod"] as? String ?: "",
        dependentFeatures = (m["dependentFeatures"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
        minAndroidApi = (m["minAndroidApi"] as? Number)?.toInt() ?: 24
      )
    } ?: emptyList()

    val vendor = enumValues<OemVendor>().firstOrNull { it.name == d["oemVendor"] as? String } ?: OemVendor.OTHER
    val role = enumValues<DeviceRole>().firstOrNull { it.name == d["role"] as? String } ?: DeviceRole.NODE
    val quality = enumValues<ConnectionQuality>().firstOrNull { it.name == d["connectionQuality"] as? String } ?: ConnectionQuality.GOOD
    val lastSeen = (d["lastSeenEpochMs"] as? Number)?.toLong() ?: 0L
    val recentlyActive = (System.currentTimeMillis() - lastSeen) < 90_000L

    return DeviceRecord(
      id = doc.id,
      ownerUserId = d["userId"] as? String ?: uid,
      deviceName = d["deviceName"] as? String ?: "ORBIT Device",
      manufacturer = d["manufacturer"] as? String ?: "",
      model = d["model"] as? String ?: "",
      oemVendor = vendor,
      androidVersion = d["androidVersion"] as? String ?: "14",
      sdkInt = (d["sdkInt"] as? Number)?.toInt() ?: 34,
      nodeAppVersion = d["nodeAppVersion"] as? String ?: "1.0.0",
      role = role,
      isOnline = (d["online"] as? Boolean ?: false) && recentlyActive,
      connectionQuality = if (recentlyActive) quality else ConnectionQuality.OFFLINE,
      latencyMs = (d["latencyMs"] as? Number)?.toInt() ?: 25,
      lastSeenEpochMs = lastSeen,
      screenSharingActive = d["screenSharingActive"] as? Boolean ?: false,
      activeSessionId = d["activeSessionId"] as? String,
      publicKeyFingerprint = d["publicKeyFingerprint"] as? String ?: "",
      telemetry = telemetry,
      capabilities = caps,
      permissions = perms
    )
  }

  private fun docToSession(doc: DocumentSnapshot, uid: String): DeviceSession? {
    val d = doc.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
    val type = enumValues<SessionType>().firstOrNull { it.name == d["type"] as? String } ?: SessionType.REMOTE_CONTROL
    val state = enumValues<SessionState>().firstOrNull { it.name == d["state"] as? String } ?: SessionState.ACTIVE
    return DeviceSession(
      id = doc.id,
      masterDeviceId = d["masterDeviceId"] as? String ?: "",
      nodeDeviceId = d["nodeDeviceId"] as? String ?: "",
      userId = d["userId"] as? String ?: uid,
      type = type,
      state = state,
      startedAtEpochMs = (d["startedAtEpochMs"] as? Number)?.toLong() ?: 0L,
      expiresAtEpochMs = (d["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L,
      endedAtEpochMs = (d["endedAtEpochMs"] as? Number)?.toLong(),
      streamResolution = d["streamResolution"] as? String ?: "540p",
      streamFps = (d["streamFps"] as? Number)?.toInt() ?: 20,
      audioEnabled = d["audioEnabled"] as? Boolean ?: false,
      cameraLens = d["cameraLens"] as? String ?: "NONE"
    )
  }

  private fun docToCommand(doc: DocumentSnapshot): CloudCommandItem? {
    val d = doc.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
    val type = enumValues<RemoteCommandType>().firstOrNull { it.name == d["type"] as? String } ?: return null
    val paramsRaw = d["params"] as? Map<*, *> ?: emptyMap<String, String>()
    val params = paramsRaw.entries.mapNotNull { (k, v) ->
      val ks = k as? String ?: return@mapNotNull null
      val vs = v as? String ?: return@mapNotNull null
      ks to vs
    }.toMap()
    val apps = (d["resultApps"] as? List<*>)?.mapNotNull { item ->
      val m = item as? Map<*, *> ?: return@mapNotNull null
      InstalledAppRecord(
        packageName = m["packageName"] as? String ?: return@mapNotNull null,
        appName = m["appName"] as? String ?: "",
        versionName = m["versionName"] as? String ?: "1.0",
        versionCode = (m["versionCode"] as? Number)?.toLong() ?: 1L,
        isSystemApp = m["isSystemApp"] as? Boolean ?: false,
        canLaunch = m["canLaunch"] as? Boolean ?: true
      )
    } ?: emptyList()
    val files = (d["resultFiles"] as? List<*>)?.mapNotNull { item ->
      val m = item as? Map<*, *> ?: return@mapNotNull null
      val kind = enumValues<FileMediaKind>().firstOrNull { it.name == m["kind"] as? String } ?: FileMediaKind.OTHER
      RemoteFileItem(
        id = m["id"] as? String ?: UUID.randomUUID().toString(),
        name = m["name"] as? String ?: "",
        pathOrUri = m["pathOrUri"] as? String ?: "",
        isDirectory = m["isDirectory"] as? Boolean ?: false,
        sizeBytes = (m["sizeBytes"] as? Number)?.toLong() ?: 0L,
        mimeType = m["mimeType"] as? String ?: "application/octet-stream",
        kind = kind,
        lastModifiedEpochMs = (m["lastModifiedEpochMs"] as? Number)?.toLong() ?: 0L
      )
    } ?: emptyList()

    val cmd = RemoteCommand(
      commandId = doc.id,
      sessionId = d["sessionId"] as? String ?: "direct",
      targetDeviceId = d["targetDeviceId"] as? String ?: "",
      issuerDeviceId = d["issuerDeviceId"] as? String ?: "",
      type = type,
      timestampMs = (d["timestampMs"] as? Number)?.toLong() ?: 0L,
      nonce = d["nonce"] as? String ?: "",
      signature = d["signature"] as? String ?: "",
      params = params
    )
    return CloudCommandItem(
      command = cmd,
      status = d["status"] as? String ?: "PENDING",
      resultMessage = d["resultMessage"] as? String,
      resultApps = apps,
      resultFiles = files
    )
  }

  companion object {
    fun forDatabase(databaseId: String): OrbitCloudRepository {
      return OrbitCloudRepository(FirebaseFirestore.getInstance(databaseId))
    }
  }
}
