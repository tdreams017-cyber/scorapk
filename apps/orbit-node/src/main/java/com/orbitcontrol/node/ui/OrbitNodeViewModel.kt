package com.orbitcontrol.node.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.orbitcontrol.node.engine.CapabilityDetectionEngine
import com.orbitcontrol.node.engine.DeviceOwnerPolicyEngine
import com.orbitcontrol.node.engine.NodeTelemetryCollector
import com.orbitcontrol.node.engine.PermissionManagementEngine
import com.orbitcontrol.node.services.OrbitConnectionService
import com.orbitcontrol.node.services.OrbitNodeRuntime
import com.orbitcontrol.node.services.OrbitScreenShareService
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.OrbitApiClient
import com.orbitcontrol.shared.security.OrbitKeystoreManager
import com.orbitcontrol.shared.security.QrPairingCodec
import com.orbitcontrol.shared.utils.OemCompatibilityProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OrbitNodeUiState(
  val deviceId: String = "",
  val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}",
  val fingerprint: String = "",
  val serverUrl: String = "",
  val accountEmail: String = "",
  val isPaired: Boolean = false,
  val pairedMasterName: String = "",
  val pendingPairingToken: PairingTokenRecord? = null,
  val statusMessage: String? = null,
  val isBusy: Boolean = false,
  val permissions: List<PermissionStatusRecord> = emptyList(),
  val capabilities: List<DeviceCapability> = emptyList(),
  val telemetry: DeviceTelemetry? = null,
  val safFolderUri: String? = null
)

class OrbitNodeViewModel(application: Application) : AndroidViewModel(application) {
  private val ctx = application.applicationContext
  private val keystore = OrbitKeystoreManager(ctx)
  val permissionEngine = PermissionManagementEngine(ctx)
  val capabilityEngine = CapabilityDetectionEngine(ctx)
  val telemetryCollector = NodeTelemetryCollector(ctx)
  val policyEngine = DeviceOwnerPolicyEngine(ctx)

  private val prefs = ctx.getSharedPreferences("orbit_node_state", Context.MODE_PRIVATE)
  private val _uiState = MutableStateFlow(OrbitNodeUiState())
  val uiState: StateFlow<OrbitNodeUiState> = _uiState.asStateFlow()

  val connectionQuality = OrbitNodeRuntime.realtimeClient.connectionState
  val latencyMs = OrbitNodeRuntime.realtimeClient.latencyMs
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
    val rawSavedServer = prefs.getString("server_url", "").orEmpty()
    val savedServer = if (!com.orbitcontrol.shared.network.OrbitNetworkUtils.isEmulator() &&
      rawSavedServer == com.orbitcontrol.shared.network.OrbitNetworkUtils.LEGACY_EMULATOR_URL
    ) "" else rawSavedServer
    val savedName = prefs.getString("device_name", "${Build.MANUFACTURER} ${Build.MODEL}") ?: "ORBIT NODE"
    val savedEmail = prefs.getString("account_email", "") ?: ""
    val savedPaired = prefs.getBoolean("is_paired", false)
    val savedMaster = prefs.getString("master_name", "") ?: ""
    val savedToken = keystore.readEncryptedSecret("access_token")
    val savedSecret = keystore.readEncryptedSecret("device_secret")

    OrbitNodeRuntime.deviceId = devId
    OrbitNodeRuntime.deviceSecret = savedSecret.orEmpty()
    OrbitNodeRuntime.apiClient.baseUrl = savedServer
    OrbitNodeRuntime.apiClient.accessToken = savedToken
    OrbitNodeRuntime.apiClient.deviceIdHeader = devId

    _uiState.update {
      it.copy(
        deviceId = devId,
        deviceName = savedName,
        fingerprint = fp,
        serverUrl = savedServer,
        accountEmail = savedEmail,
        isPaired = savedPaired,
        pairedMasterName = savedMaster,
        safFolderUri = ctx.contentResolver.persistedUriPermissions.firstOrNull()?.uri?.toString()
      )
    }
    refreshDiagnostics()
    if (savedPaired && !savedToken.isNullOrBlank()) {
      connectStandby()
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
  }

  fun updateServerAndName(serverUrl: String, deviceName: String) {
    val clean = serverUrl.trim().trimEnd('/')
    prefs.edit().putString("server_url", clean).putString("device_name", deviceName.trim()).apply()
    OrbitNodeRuntime.apiClient.baseUrl = clean
    _uiState.update { it.copy(serverUrl = clean, deviceName = deviceName.trim()) }
  }

  fun registerAndSignIn(email: String, password: String, onSuccess: () -> Unit) {
    if (_uiState.value.serverUrl.isBlank()) {
      _uiState.update { it.copy(statusMessage = "يرجى إدخال رابط خادم ORBIT MASTER (مثل http://192.168.0.102:8443) أو مسح رمز QR") }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true, statusMessage = null) }
      val api = OrbitNodeRuntime.apiClient
      val authRes = api.login(LoginRequest(email.trim(), password)).let { login ->
        if (login.isSuccess) login else api.register(RegisterRequest(email.trim(), password, _uiState.value.deviceName))
      }
      authRes.onSuccess { auth ->
        keystore.storeEncryptedSecret("access_token", auth.tokens.accessToken)
        api.accessToken = auth.tokens.accessToken
        OrbitNodeRuntime.ownerUserId = auth.user.id
        prefs.edit().putString("account_email", auth.user.email).apply()

        val vendor = OemCompatibilityProfile.detectVendor()
        val dev = DeviceRecord(
          id = _uiState.value.deviceId,
          ownerUserId = auth.user.id,
          deviceName = _uiState.value.deviceName,
          manufacturer = Build.MANUFACTURER,
          model = Build.MODEL,
          oemVendor = vendor,
          androidVersion = Build.VERSION.RELEASE ?: "14",
          sdkInt = Build.VERSION.SDK_INT,
          nodeAppVersion = "1.0.0",
          role = DeviceRole.NODE,
          isOnline = true,
          connectionQuality = ConnectionQuality.GOOD,
          latencyMs = 15,
          lastSeenEpochMs = System.currentTimeMillis(),
          screenSharingActive = OrbitScreenShareService.isProjectionActive(),
          publicKeyFingerprint = _uiState.value.fingerprint,
          telemetry = telemetryCollector.collectTelemetry(),
          capabilities = capabilityEngine.detectCapabilities(),
          permissions = permissionEngine.inspectAllPermissions()
        )
        api.registerOrHeartbeatDevice(dev)
        prefs.edit().putBoolean("is_paired", true).putString("master_name", "ربط مباشر بالحساب").apply()
        _uiState.update {
          it.copy(isBusy = false, accountEmail = auth.user.email, isPaired = true, statusMessage = "تم تسجيل الجهاز وربطه")
        }
        OrbitNodeRuntime.appendActivity("تم تسجيل الجهاز لحساب ${auth.user.email}")
        connectStandby()
        onSuccess()
      }.onFailure { err ->
        _uiState.update { it.copy(isBusy = false, statusMessage = err.message ?: "فشل تسجيل الجهاز") }
      }
    }
  }

  fun parseQrOrCode(rawInput: String, onReadyForApproval: () -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true, statusMessage = null) }
      val decoded = QrPairingCodec.decodeUri(rawInput)
      val code = decoded.getOrNull()?.code ?: rawInput.trim().uppercase()
      decoded.getOrNull()?.let { tok ->
        updateServerAndName(tok.serverBaseUrl, _uiState.value.deviceName)
      }
      val (pubB64, fp) = keystore.ensureHardwareOrKeystoreIdentity()
      OrbitNodeRuntime.apiClient.claimPairing(
        PairingClaimRequest(
          code = code,
          nodeDeviceId = _uiState.value.deviceId,
          nodeDeviceName = _uiState.value.deviceName,
          manufacturer = Build.MANUFACTURER,
          model = Build.MODEL,
          androidVersion = Build.VERSION.RELEASE ?: "14",
          sdkInt = Build.VERSION.SDK_INT,
          nodeAppVersion = "1.0.0",
          publicKeyBase64 = pubB64,
          publicKeyFingerprint = fp
        )
      ).onSuccess { token ->
        _uiState.update { it.copy(isBusy = false, pendingPairingToken = token, statusMessage = "تم التحقق من الرمز") }
        onReadyForApproval()
      }.onFailure { err ->
        // If offline/local preview, still show parsed QR token when valid
        val localTok = decoded.getOrNull()
        if (localTok != null) {
          _uiState.update { it.copy(isBusy = false, pendingPairingToken = localTok, statusMessage = "تمت قراءة QR محلياً — اتصل بالخادم لإتمام الربط") }
          onReadyForApproval()
        } else {
          _uiState.update { it.copy(isBusy = false, statusMessage = err.message ?: "رمز QR أو كود الاقتران غير صالح") }
        }
      }
    }
  }

  fun approvePendingPairing(approved: Boolean, onDone: () -> Unit) {
    val token = _uiState.value.pendingPairingToken ?: return
    if (!approved) {
      _uiState.update { it.copy(pendingPairingToken = null, statusMessage = "تم رفض الاقتران بواسطة المالك") }
      OrbitNodeRuntime.appendActivity("رفض مالك الجهاز طلب الاقتران")
      onDone()
      return
    }
    prefs.edit()
      .putBoolean("is_paired", true)
      .putString("master_name", token.masterDeviceName)
      .apply()
    _uiState.update {
      it.copy(isPaired = true, pairedMasterName = token.masterDeviceName, pendingPairingToken = null, statusMessage = "تم الاقتران مع ${token.masterDeviceName}")
    }
    OrbitNodeRuntime.appendActivity("تمت الموافقة على الاقتران مع ${token.masterDeviceName}")
    connectStandby()
    onDone()
  }

  fun connectStandby() {
    val token = keystore.readEncryptedSecret("access_token").orEmpty()
    val secret = keystore.readEncryptedSecret("device_secret").orEmpty()
    OrbitNodeRuntime.realtimeClient.connect(_uiState.value.serverUrl, _uiState.value.deviceId, token, secret)
    val svcIntent = Intent(ctx, OrbitConnectionService::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svcIntent)
    else ctx.startService(svcIntent)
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
      putExtra(OrbitScreenShareService.EXTRA_SESSION_ID, sess?.id ?: "local-preview")
      putExtra(OrbitScreenShareService.EXTRA_MASTER_DEVICE_ID, sess?.masterDeviceId ?: "")
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svcIntent)
    else ctx.startService(svcIntent)
    OrbitNodeRuntime.appendActivity("بدأت مشاركة الشاشة عبر MediaProjection")
    refreshDiagnostics()
  }

  fun emergencyKillSession() {
    OrbitNodeRuntime.emergencyKillAll(ctx)
    refreshDiagnostics()
  }

  fun unpairDevice(onUnpaired: () -> Unit) {
    viewModelScope.launch {
      OrbitNodeRuntime.emergencyKillAll(ctx)
      OrbitNodeRuntime.realtimeClient.disconnect()
      OrbitNodeRuntime.apiClient.unpairDevice(_uiState.value.deviceId)
      keystore.clearSecret("access_token")
      keystore.clearSecret("device_secret")
      prefs.edit().putBoolean("is_paired", false).remove("master_name").apply()
      ctx.stopService(Intent(ctx, OrbitConnectionService::class.java))
      _uiState.update { it.copy(isPaired = false, pairedMasterName = "", statusMessage = "تم إلغاء ربط الجهاز") }
      onUnpaired()
    }
  }
}
