package com.orbitcontrol.node.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbitcontrol.node.engine.CapabilityDetectionEngine
import com.orbitcontrol.node.engine.DeviceOwnerPolicyEngine
import com.orbitcontrol.node.engine.NodeTelemetryCollector
import com.orbitcontrol.node.engine.PermissionManagementEngine
import com.orbitcontrol.node.services.OrbitConnectionService
import com.orbitcontrol.node.services.OrbitNodeRuntime
import com.orbitcontrol.node.services.OrbitScreenShareService
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.OrbitCloudRepository
import com.orbitcontrol.shared.network.translateCloudErrorArabic
import com.orbitcontrol.shared.security.OrbitKeystoreManager
import com.orbitcontrol.shared.security.QrPairingCodec
import com.orbitcontrol.shared.utils.OemCompatibilityProfile
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OrbitNodeUiState(
  val deviceId: String = "",
  val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}",
  val fingerprint: String = "",
  val accountEmail: String = "",
  val ownerDisplayName: String = "",
  val isPaired: Boolean = true,
  val pairedMasterName: String = "مزامنة حساب Google التلقائية",
  val pendingPairingToken: PairingTokenRecord? = null,
  val statusMessage: String? = null,
  val isBusy: Boolean = false,
  val permissions: List<PermissionStatusRecord> = emptyList(),
  val capabilities: List<DeviceCapability> = emptyList(),
  val telemetry: DeviceTelemetry? = null,
  val safFolderUri: String? = null
)

class OrbitNodeViewModel(
  appContext: Context,
  databaseId: String,
  private val ownerUid: String,
  private val ownerEmail: String,
  private val ownerDisplayName: String
) : ViewModel() {

  private val ctx = appContext.applicationContext
  private val keystore = OrbitKeystoreManager(ctx)
  private val cloudRepo = OrbitCloudRepository.forDatabase(databaseId)

  val permissionEngine = PermissionManagementEngine(ctx)
  val capabilityEngine = CapabilityDetectionEngine(ctx)
  val telemetryCollector = NodeTelemetryCollector(ctx)
  val policyEngine = DeviceOwnerPolicyEngine(ctx)

  private val prefs = ctx.getSharedPreferences("orbit_node_state", Context.MODE_PRIVATE)
  private val _uiState = MutableStateFlow(OrbitNodeUiState())
  val uiState: StateFlow<OrbitNodeUiState> = _uiState.asStateFlow()

  val connectionQuality = OrbitNodeRuntime.cloudConnectionState
  val latencyMs = OrbitNodeRuntime.cloudLatencyMs
  val activeSession = OrbitNodeRuntime.activeSession
  val activityLog = OrbitNodeRuntime.localActivityLog
  val cameraActive = OrbitNodeRuntime.cameraActive
  val micActive = OrbitNodeRuntime.micActive
  val allowScreenShare = OrbitNodeRuntime.privacyAllowScreenShare
  val allowRemoteTouch = OrbitNodeRuntime.privacyAllowRemoteTouch
  val allowCamera = OrbitNodeRuntime.privacyAllowCamera
  val allowMic = OrbitNodeRuntime.privacyAllowMic
  val allowFiles = OrbitNodeRuntime.privacyAllowFiles
  val allowNotifications = OrbitNodeRuntime.privacyAllowNotifications

  init {
    val devId = keystore.getOrCreateDeviceId()
    val (_, fp) = keystore.ensureHardwareOrKeystoreIdentity()
    val savedName = prefs.getString("device_name", "${Build.MANUFACTURER} ${Build.MODEL}") ?: "ORBIT NODE"
    val savedMaster = prefs.getString("master_name", "مزامنة حساب Google التلقائية") ?: "مزامنة حساب Google التلقائية"

    OrbitNodeRuntime.deviceId = devId
    OrbitNodeRuntime.ownerUserId = ownerUid

    _uiState.update {
      it.copy(
        deviceId = devId,
        deviceName = savedName,
        fingerprint = fp,
        accountEmail = ownerEmail,
        ownerDisplayName = ownerDisplayName,
        isPaired = true,
        pairedMasterName = savedMaster,
        safFolderUri = ctx.contentResolver.persistedUriPermissions.firstOrNull()?.uri?.toString()
      )
    }

    refreshDiagnostics()
    viewModelScope.launch {
      cloudRepo.upsertOwnerProfile(ownerDisplayName, ownerEmail)
      registerNodeInCloud()
      cloudRepo.addAuditLog(
        actorRole = "NODE",
        action = "NODE_CLOUD_ONLINE",
        target = savedName,
        outcome = "SUCCESS",
        deviceId = devId
      )
      connectStandby()
    }
  }

  private suspend fun registerNodeInCloud() {
    val perms = permissionEngine.inspectAllPermissions()
    val caps = capabilityEngine.detectCapabilities()
    val tel = telemetryCollector.collectTelemetry()
    val dev = DeviceRecord(
      id = _uiState.value.deviceId,
      ownerUserId = ownerUid,
      deviceName = _uiState.value.deviceName,
      manufacturer = Build.MANUFACTURER,
      model = Build.MODEL,
      oemVendor = OemCompatibilityProfile.detectVendor(),
      androidVersion = Build.VERSION.RELEASE ?: "14",
      sdkInt = Build.VERSION.SDK_INT,
      nodeAppVersion = "1.0.0",
      role = DeviceRole.NODE,
      isOnline = true,
      connectionQuality = ConnectionQuality.EXCELLENT,
      latencyMs = 20,
      lastSeenEpochMs = System.currentTimeMillis(),
      screenSharingActive = OrbitScreenShareService.isProjectionActive(),
      activeSessionId = OrbitNodeRuntime.activeSession.value?.id,
      publicKeyFingerprint = _uiState.value.fingerprint,
      telemetry = tel,
      capabilities = caps,
      permissions = perms
    )
    cloudRepo.upsertDevice(dev)
      .onSuccess {
        OrbitNodeRuntime.setCloudConnection(ConnectionQuality.EXCELLENT, 20)
      }
      .onFailure { err ->
        OrbitNodeRuntime.setCloudConnection(ConnectionQuality.OFFLINE, 0)
        _uiState.update { it.copy(statusMessage = translateCloudErrorArabic(err)) }
      }
  }

  fun refreshDiagnostics() {
    val perms = permissionEngine.inspectAllPermissions()
    val caps = capabilityEngine.detectCapabilities()
    val tel = telemetryCollector.collectTelemetry()
    val saf = ctx.contentResolver.persistedUriPermissions.firstOrNull()?.uri?.toString()
    _uiState.update {
      it.copy(permissions = perms, capabilities = caps, telemetry = tel, safFolderUri = saf)
    }
    viewModelScope.launch {
      cloudRepo.updateDeviceSnapshot(
        deviceId = _uiState.value.deviceId,
        telemetry = tel,
        capabilities = caps,
        permissions = perms,
        screenSharingActive = OrbitScreenShareService.isProjectionActive(),
        activeSessionId = OrbitNodeRuntime.activeSession.value?.id
      )
    }
  }

  fun updateDeviceName(deviceName: String) {
    val cleanName = deviceName.trim().ifBlank { "${Build.MANUFACTURER} ${Build.MODEL}" }
    prefs.edit().putString("device_name", cleanName).apply()
    _uiState.update { it.copy(deviceName = cleanName, statusMessage = "تم تحديث اسم الجهاز في السحابة") }
    viewModelScope.launch {
      registerNodeInCloud()
    }
  }

  fun parseQrOrCode(rawInput: String, onReadyForApproval: () -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true, statusMessage = null) }
      val decoded = QrPairingCodec.decodeUri(rawInput).getOrNull()
      if (decoded != null && decoded.masterUserId.isNotBlank() && decoded.masterUserId != ownerUid) {
        _uiState.update {
          it.copy(
            isBusy = false,
            statusMessage = "رمز QR يعود لحساب Google مختلف. سجّل الدخول بنفس الحساب المستخدم في ORBIT MASTER."
          )
        }
        return@launch
      }
      val code = decoded?.code ?: rawInput.trim().uppercase()
      cloudRepo.claimPairingByCode(
        code = code,
        nodeDeviceId = _uiState.value.deviceId,
        nodeName = _uiState.value.deviceName
      ).onSuccess { token ->
        _uiState.update {
          it.copy(isBusy = false, pendingPairingToken = token, statusMessage = "تم التحقق من رمز الاقتران السحابي")
        }
        onReadyForApproval()
      }.onFailure { err ->
        _uiState.update {
          it.copy(isBusy = false, statusMessage = err.message ?: translateCloudErrorArabic(err))
        }
      }
    }
  }

  fun approvePendingPairing(approved: Boolean, onDone: () -> Unit) {
    val token = _uiState.value.pendingPairingToken ?: return
    viewModelScope.launch {
      cloudRepo.approvePairingToken(token.tokenId, _uiState.value.deviceId, approved)
        .onSuccess {
          if (!approved) {
            _uiState.update { it.copy(pendingPairingToken = null, statusMessage = "تم رفض الاقتران بواسطة مالك الجهاز") }
            OrbitNodeRuntime.appendActivity("رفض مالك الجهاز طلب الاقتران")
            cloudRepo.addAuditLog("NODE", "PAIRING_REJECTED", token.masterDeviceName, "REJECTED", _uiState.value.deviceId)
            onDone()
            return@onSuccess
          }
          prefs.edit()
            .putBoolean("is_paired", true)
            .putString("master_name", token.masterDeviceName)
            .apply()
          _uiState.update {
            it.copy(
              isPaired = true,
              pairedMasterName = token.masterDeviceName,
              pendingPairingToken = null,
              statusMessage = "تم الاقتران السحابي مع ${token.masterDeviceName}"
            )
          }
          OrbitNodeRuntime.appendActivity("تمت الموافقة على الاقتران السحابي مع ${token.masterDeviceName}")
          cloudRepo.addAuditLog("NODE", "PAIRING_APPROVED", token.masterDeviceName, "SUCCESS", _uiState.value.deviceId)
          registerNodeInCloud()
          connectStandby()
          onDone()
        }
        .onFailure { err ->
          _uiState.update { it.copy(statusMessage = translateCloudErrorArabic(err)) }
        }
    }
  }

  fun connectStandby() {
    val svcIntent = Intent(ctx, OrbitConnectionService::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svcIntent)
    else ctx.startService(svcIntent)
    viewModelScope.launch {
      registerNodeInCloud()
    }
  }

  fun onSafFolderGranted(uri: Uri) {
    runCatching {
      ctx.contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
      )
    }
    refreshDiagnostics()
    OrbitNodeRuntime.appendActivity("تم تفويض مجلد SAF: $uri")
  }

  fun startMediaProjection(resultCode: Int, data: Intent) {
    val sess = activeSession.value
    val svcIntent = Intent(ctx, OrbitScreenShareService::class.java).apply {
      putExtra(OrbitScreenShareService.EXTRA_RESULT_CODE, resultCode)
      putExtra(OrbitScreenShareService.EXTRA_DATA_INTENT, data)
      putExtra(OrbitScreenShareService.EXTRA_SESSION_ID, sess?.id ?: "cloud-stream")
      putExtra(OrbitScreenShareService.EXTRA_MASTER_DEVICE_ID, sess?.masterDeviceId ?: "")
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svcIntent)
    else ctx.startService(svcIntent)
    OrbitNodeRuntime.appendActivity("بدأت مشاركة الشاشة عبر السحابة (MediaProjection)")
    refreshDiagnostics()
  }

  fun emergencyKillSession() {
    val activeId = activeSession.value?.id
    OrbitNodeRuntime.emergencyKillAll(ctx)
    if (!activeId.isNullOrBlank()) {
      viewModelScope.launch { cloudRepo.stopSession(activeId) }
    }
    refreshDiagnostics()
  }

  fun unpairDevice(onUnpaired: () -> Unit) {
    viewModelScope.launch {
      OrbitNodeRuntime.emergencyKillAll(ctx)
      cloudRepo.unpairDevice(_uiState.value.deviceId)
      cloudRepo.addAuditLog("NODE", "UNPAIR_DEVICE", _uiState.value.deviceName, "SUCCESS", _uiState.value.deviceId)
      prefs.edit().putBoolean("is_paired", false).remove("master_name").apply()
      ctx.stopService(Intent(ctx, OrbitConnectionService::class.java))
      _uiState.update { it.copy(isPaired = false, pairedMasterName = "", statusMessage = "تم إلغاء ربط الجهاز من السحابة") }
      onUnpaired()
    }
  }

  suspend fun stopCloudAndServiceForSignOut() {
    withContext(NonCancellable) {
      OrbitNodeRuntime.emergencyKillAll(ctx)
      runCatching { ctx.stopService(Intent(ctx, OrbitConnectionService::class.java)) }
      runCatching { ctx.stopService(Intent(ctx, OrbitScreenShareService::class.java)) }
    }
  }
}
