package com.orbitcontrol.master.core

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.*
import com.orbitcontrol.shared.security.CommandSigner
import com.orbitcontrol.shared.security.OrbitKeystoreManager
import com.orbitcontrol.shared.security.QrPairingCodec
import com.orbitcontrol.shared.utils.OemCompatibilityProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class OrbitMasterUiState(
  val masterDeviceId: String = "",
  val serverUrl: String = OrbitApiClient.DEFAULT_SERVER_URL,
  val isEmbeddedServerMode: Boolean = OrbitNetworkUtils.isEmbeddedOrLocalUrl(OrbitApiClient.DEFAULT_SERVER_URL),
  val lanRelayUrl: String? = OrbitNetworkUtils.detectLanIpAddress()?.let { "http://$it:8443" },
  val currentUser: OrbitUser? = null,
  val isAuthenticated: Boolean = false,
  val isLoading: Boolean = false,
  val bannerMessage: String? = null,
  val devices: List<DeviceRecord> = emptyList(),
  val selectedDeviceId: String? = null,
  val activeSession: DeviceSession? = null,
  val currentPairingToken: PairingTokenRecord? = null,
  val currentPairingQrUri: String? = null,
  val remoteApps: List<InstalledAppRecord> = emptyList(),
  val remoteFiles: List<RemoteFileItem> = emptyList(),
  val fileTransfers: List<FileTransferRecord> = emptyList(),
  val currentPolicy: DevicePolicyConfig? = null,
  val notifications: List<OrbitNotificationRecord> = emptyList(),
  val auditLogs: List<AuditLogRecord> = emptyList(),
  val settings: UserSettingsRecord? = null,
  val latestScreenFrame: ImageBitmap? = null,
  val frameSequence: Long = 0L,
  val streamQuality: StreamQualityPreset = StreamQualityPreset.BALANCED_540P,
  val isStreamPaused: Boolean = false,
  val screenRotationDeg: Int = 0,
  val isFullscreenViewer: Boolean = false,
  val cameraActive: Boolean = false,
  val cameraLens: String = "BACK",
  val micActive: Boolean = false,
  val transferPaused: Boolean = false,
  val commandFeedback: String? = null
) {
  val selectedDevice: DeviceRecord?
    get() = devices.firstOrNull { it.id == selectedDeviceId } ?: devices.firstOrNull()
}

class OrbitMasterViewModel(application: Application) : AndroidViewModel(application) {
  private val ctx = application.applicationContext
  private val prefs = ctx.getSharedPreferences("orbit_master_prefs", Context.MODE_PRIVATE)
  private val keystore = OrbitKeystoreManager(ctx)

  private val initialSavedUrl = run {
    val raw = prefs.getString("server_url", OrbitApiClient.DEFAULT_SERVER_URL) ?: OrbitApiClient.DEFAULT_SERVER_URL
    if (OrbitNetworkUtils.isEmbeddedOrLocalUrl(raw)) {
      OrbitNetworkUtils.EMBEDDED_LOOPBACK_URL.also { prefs.edit().putString("server_url", it).apply() }
    } else {
      raw
    }
  }

  val apiClient = OrbitApiClient(initialSavedUrl)
  val realtimeClient = OrbitRealtimeClient()
  private val transferManager = ChunkedFileTransferManager(apiClient)

  private val _uiState = MutableStateFlow(
    OrbitMasterUiState(
      masterDeviceId = keystore.getOrCreateDeviceId(),
      serverUrl = apiClient.baseUrl,
      isEmbeddedServerMode = OrbitNetworkUtils.isEmbeddedOrLocalUrl(apiClient.baseUrl),
      lanRelayUrl = OrbitNetworkUtils.detectLanIpAddress()?.let { "http://$it:8443" }
    )
  )
  val uiState: StateFlow<OrbitMasterUiState> = _uiState.asStateFlow()
  val connectionQuality: StateFlow<ConnectionQuality> = realtimeClient.connectionState
  val latencyMs: StateFlow<Int> = realtimeClient.latencyMs

  init {
    realtimeClient.bindNetworkMonitor(ctx)
    val savedToken = keystore.readEncryptedSecret("master_access_token")
    val savedEmail = prefs.getString("user_email", null)
    val savedName = prefs.getString("user_name", null)
    val savedUserId = prefs.getString("user_id", null)
    if (!savedToken.isNullOrBlank() && !savedEmail.isNullOrBlank() && !savedUserId.isNullOrBlank()) {
      apiClient.accessToken = savedToken
      apiClient.deviceIdHeader = _uiState.value.masterDeviceId
      _uiState.update {
        it.copy(
          isAuthenticated = true,
          currentUser = OrbitUser(savedUserId, savedEmail, savedName ?: "المالك", System.currentTimeMillis())
        )
      }
      viewModelScope.launch {
        ensureServerReady()
        connectRealtime(savedToken)
        refreshAll()
      }
    }

    viewModelScope.launch {
      realtimeClient.incomingEnvelopes.collect { env ->
        handleIncomingEnvelope(env)
      }
    }
  }

  private suspend fun ensureServerReady() {
    val curUrl = _uiState.value.serverUrl
    if (OrbitNetworkUtils.isEmbeddedOrLocalUrl(curUrl)) {
      val port = withContext(Dispatchers.IO) { OrbitEmbeddedServer.ensureStarted(ctx) }
      val localUrl = "http://127.0.0.1:$port"
      apiClient.baseUrl = localUrl
      _uiState.update {
        it.copy(
          serverUrl = localUrl,
          isEmbeddedServerMode = true,
          lanRelayUrl = OrbitEmbeddedServer.lanBaseUrl()
        )
      }
    }
  }

  fun updateServerUrl(url: String) {
    val clean = url.trim().trimEnd('/')
    val embedded = OrbitNetworkUtils.isEmbeddedOrLocalUrl(clean)
    val resolved = if (embedded) OrbitNetworkUtils.EMBEDDED_LOOPBACK_URL else clean
    prefs.edit().putString("server_url", resolved).apply()
    apiClient.baseUrl = resolved
    _uiState.update {
      it.copy(
        serverUrl = resolved,
        isEmbeddedServerMode = embedded,
        lanRelayUrl = OrbitNetworkUtils.detectLanIpAddress()?.let { ip -> "http://$ip:${OrbitEmbeddedServer.currentPort()}" },
        bannerMessage = if (embedded) "تم تفعيل الخادم المدمج على الهاتف" else "تم تعيين عنوان الخادم إلى $resolved"
      )
    }
  }

  fun register(email: String, password: String, displayName: String, onSuccess: () -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, bannerMessage = null) }
      ensureServerReady()
      apiClient.register(RegisterRequest(email.trim(), password, displayName.trim()))
        .onSuccess { auth -> onAuthSucceeded(auth, onSuccess) }
        .onFailure { err -> _uiState.update { it.copy(isLoading = false, bannerMessage = err.message ?: "فشل إنشاء الحساب") } }
    }
  }

  fun login(email: String, password: String, onSuccess: () -> Unit) {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, bannerMessage = null) }
      ensureServerReady()
      apiClient.login(LoginRequest(email.trim(), password))
        .onSuccess { auth -> onAuthSucceeded(auth, onSuccess) }
        .onFailure { err -> _uiState.update { it.copy(isLoading = false, bannerMessage = err.message ?: "فشل تسجيل الدخول") } }
    }
  }

  private fun onAuthSucceeded(auth: AuthResponse, onSuccess: () -> Unit) {
    keystore.storeEncryptedSecret("master_access_token", auth.tokens.accessToken)
    prefs.edit()
      .putString("user_id", auth.user.id)
      .putString("user_email", auth.user.email)
      .putString("user_name", auth.user.displayName)
      .apply()
    apiClient.accessToken = auth.tokens.accessToken
    apiClient.deviceIdHeader = _uiState.value.masterDeviceId

    viewModelScope.launch {
      registerSelfMasterDevice(auth.user.id)
      connectRealtime(auth.tokens.accessToken)
      refreshAll()
      _uiState.update { it.copy(isLoading = false, isAuthenticated = true, currentUser = auth.user) }
      onSuccess()
    }
  }

  private suspend fun registerSelfMasterDevice(userId: String) {
    val (_, fp) = keystore.ensureHardwareOrKeystoreIdentity()
    val dm = ctx.resources.displayMetrics
    val selfDevice = DeviceRecord(
      id = _uiState.value.masterDeviceId,
      ownerUserId = userId,
      deviceName = "${Build.MANUFACTURER} ${Build.MODEL} (Master)",
      manufacturer = Build.MANUFACTURER,
      model = Build.MODEL,
      oemVendor = OemCompatibilityProfile.detectVendor(),
      androidVersion = Build.VERSION.RELEASE ?: "14",
      sdkInt = Build.VERSION.SDK_INT,
      nodeAppVersion = "1.0.0-MASTER",
      role = DeviceRole.MASTER,
      isOnline = true,
      connectionQuality = ConnectionQuality.GOOD,
      latencyMs = 10,
      lastSeenEpochMs = System.currentTimeMillis(),
      screenSharingActive = false,
      publicKeyFingerprint = fp,
      telemetry = DeviceTelemetry(
        batteryPercent = 100,
        isCharging = false,
        storageUsedBytes = 0L,
        storageTotalBytes = 0L,
        ramUsedMb = 0L,
        ramTotalMb = 0L,
        networkType = "Wi-Fi",
        wifiEnabled = true,
        bluetoothEnabled = true,
        gpsEnabled = true,
        volumeLevelPercent = 70,
        brightnessPercent = 80,
        screenWidthPx = dm.widthPixels,
        screenHeightPx = dm.heightPixels
      )
    )
    apiClient.registerOrHeartbeatDevice(selfDevice)
  }

  private fun connectRealtime(token: String) {
    realtimeClient.connect(_uiState.value.serverUrl, _uiState.value.masterDeviceId, token)
  }

  fun logout(onLoggedOut: () -> Unit) {
    realtimeClient.disconnect()
    keystore.clearSecret("master_access_token")
    prefs.edit().remove("user_id").remove("user_email").remove("user_name").apply()
    apiClient.accessToken = null
    _uiState.update {
      OrbitMasterUiState(
        masterDeviceId = it.masterDeviceId,
        serverUrl = it.serverUrl,
        isAuthenticated = false
      )
    }
    onLoggedOut()
  }

  fun refreshAll() {
    if (!_uiState.value.isAuthenticated && apiClient.accessToken.isNullOrBlank()) return
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true) }
      apiClient.listDevices().onSuccess { devs ->
        val selected = _uiState.value.selectedDeviceId?.takeIf { id -> devs.any { it.id == id } }
          ?: devs.firstOrNull { it.role == DeviceRole.NODE }?.id
          ?: devs.firstOrNull()?.id
        _uiState.update { it.copy(devices = devs, selectedDeviceId = selected) }
        selected?.let { loadDeviceAuxData(it) }
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = err.message) }
      }
      apiClient.listNotifications().onSuccess { n -> _uiState.update { it.copy(notifications = n) } }
      apiClient.listAuditLogs().onSuccess { logs -> _uiState.update { it.copy(auditLogs = logs) } }
      apiClient.getSettings().onSuccess { s -> _uiState.update { it.copy(settings = s) } }
      _uiState.update { it.copy(isLoading = false) }
    }
  }

  fun selectDevice(deviceId: String) {
    _uiState.update { it.copy(selectedDeviceId = deviceId) }
    viewModelScope.launch { loadDeviceAuxData(deviceId) }
  }

  private suspend fun loadDeviceAuxData(deviceId: String) {
    apiClient.getPolicy(deviceId).onSuccess { p -> _uiState.update { it.copy(currentPolicy = p) } }
    apiClient.listFileTransfers(deviceId).onSuccess { t -> _uiState.update { it.copy(fileTransfers = t) } }
  }

  fun generatePairingQr(mode: PairingMode) {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, bannerMessage = null) }
      ensureServerReady()
      apiClient.createPairingToken(
        CreatePairingTokenRequest(
          masterDeviceId = _uiState.value.masterDeviceId,
          masterDeviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
          mode = mode
        )
      ).onSuccess { tok ->
        val uri = QrPairingCodec.encodeUri(tok)
        _uiState.update { it.copy(isLoading = false, currentPairingToken = tok, currentPairingQrUri = uri) }
      }.onFailure {
        // Offline local fallback token preview if server unreachable
        val uid = _uiState.value.currentUser?.id ?: "local-owner"
        val tok = PairingTokenRecord(
          tokenId = UUID.randomUUID().toString(),
          code = "ORB-${UUID.randomUUID().toString().take(6).uppercase()}",
          mode = mode,
          masterDeviceId = _uiState.value.masterDeviceId,
          masterDeviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
          masterUserId = uid,
          serverBaseUrl = _uiState.value.serverUrl,
          expiresAtEpochMs = System.currentTimeMillis() + 15 * 60_000L
        )
        _uiState.update {
          it.copy(
            isLoading = false,
            currentPairingToken = tok,
            currentPairingQrUri = QrPairingCodec.encodeUri(tok),
            bannerMessage = "تم توليد رمز QR محلي للمعاينة (شغّل الخادم orbit-server للاقتران السحابي)"
          )
        }
      }
    }
  }

  fun approveClaimedPairing(nodeDeviceId: String, approved: Boolean) {
    val tok = _uiState.value.currentPairingToken ?: return
    viewModelScope.launch {
      apiClient.approvePairing(PairingApprovalRequest(tok.tokenId, nodeDeviceId, approved))
        .onSuccess { res ->
          _uiState.update {
            it.copy(bannerMessage = if (res.approved) "تم اقتران الجهاز ${res.deviceId} بنجاح" else "تم رفض الاقتران")
          }
          refreshAll()
        }
        .onFailure { err -> _uiState.update { it.copy(bannerMessage = err.message) } }
    }
  }

  fun unpairDevice(deviceId: String, onDone: () -> Unit) {
    viewModelScope.launch {
      apiClient.unpairDevice(deviceId).onSuccess {
        _uiState.update { it.copy(bannerMessage = "تم إلغاء ربط الجهاز وسحب صلاحيته") }
        refreshAll()
        onDone()
      }.onFailure { err -> _uiState.update { it.copy(bannerMessage = err.message) } }
    }
  }

  fun startRemoteSession(type: SessionType, onStarted: () -> Unit = {}) {
    val target = _uiState.value.selectedDevice ?: return
    viewModelScope.launch {
      apiClient.startSession(
        StartSessionRequest(
          masterDeviceId = _uiState.value.masterDeviceId,
          nodeDeviceId = target.id,
          type = type,
          streamResolution = _uiState.value.streamQuality.label,
          streamFps = _uiState.value.streamQuality.targetFps
        )
      ).onSuccess { sess ->
        _uiState.update { it.copy(activeSession = sess, commandFeedback = "الجلسة ${sess.type.name} نشطة") }
        onStarted()
      }.onFailure { err ->
        _uiState.update { it.copy(commandFeedback = err.message ?: "تعذّر بدء الجلسة") }
      }
    }
  }

  fun stopActiveSession() {
    val sess = _uiState.value.activeSession ?: return
    viewModelScope.launch {
      sendCommand(RemoteCommandType.STOP_SESSION)
      apiClient.stopSession(sess.id).onSuccess {
        _uiState.update { it.copy(activeSession = null, cameraActive = false, micActive = false, commandFeedback = "تم إيقاف الجلسة") }
        refreshAll()
      }
    }
  }

  fun sendCommand(type: RemoteCommandType, params: Map<String, String> = emptyMap()) {
    val target = _uiState.value.selectedDevice ?: return
    val sessionId = _uiState.value.activeSession?.id ?: "direct-${target.id}"
    val cmd = RemoteCommand(
      commandId = UUID.randomUUID().toString(),
      sessionId = sessionId,
      targetDeviceId = target.id,
      issuerDeviceId = _uiState.value.masterDeviceId,
      type = type,
      timestampMs = System.currentTimeMillis(),
      nonce = CommandSigner.generateNonce(),
      signature = "",
      params = params
    )
    val sent = realtimeClient.sendSignedCommand(cmd, target.id)
    _uiState.update {
      it.copy(
        commandFeedback = if (sent) "تم إرسال الأمر ${type.name}" else "الاتصال غير نشط — أعد الاتصال لإرسال ${type.name}"
      )
    }
  }

  fun setStreamQuality(preset: StreamQualityPreset) {
    _uiState.update { it.copy(streamQuality = preset) }
    sendCommand(RemoteCommandType.SET_STREAM_QUALITY, mapOf("preset" to preset.name))
  }

  fun toggleStreamPause() {
    val next = !_uiState.value.isStreamPaused
    _uiState.update { it.copy(isStreamPaused = next) }
    sendCommand(if (next) RemoteCommandType.PAUSE_SCREEN_STREAM else RemoteCommandType.RESUME_SCREEN_STREAM)
  }

  fun rotateViewer() {
    _uiState.update { it.copy(screenRotationDeg = (it.screenRotationDeg + 90) % 360) }
  }

  fun toggleFullscreen() {
    _uiState.update { it.copy(isFullscreenViewer = !it.isFullscreenViewer) }
  }

  fun toggleCamera(lens: String) {
    val next = !_uiState.value.cameraActive
    _uiState.update { it.copy(cameraActive = next, cameraLens = lens) }
    sendCommand(
      if (next) RemoteCommandType.START_CAMERA_STREAM else RemoteCommandType.STOP_CAMERA_STREAM,
      mapOf("lens" to lens)
    )
  }

  fun toggleMic() {
    val next = !_uiState.value.micActive
    _uiState.update { it.copy(micActive = next) }
    sendCommand(RemoteCommandType.TOGGLE_MICROPHONE, mapOf("enabled" to next.toString()))
  }

  fun uploadSelectedFile(uri: Uri) {
    val target = _uiState.value.selectedDevice ?: return
    viewModelScope.launch {
      val (name, mime, bytes) = withContext(Dispatchers.IO) {
        val resolver = ctx.contentResolver
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "upload.bin"
        val data = resolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        Triple(fileName, mimeType, data)
      }
      if (bytes.isEmpty()) {
        _uiState.update { it.copy(bannerMessage = "الملف المختار فارغ أو غير قابل للقراءة") }
        return@launch
      }
      transferManager.uploadBytesResumable(
        deviceId = target.id,
        fileName = name,
        mimeType = mime,
        bytes = bytes,
        isPaused = { _uiState.value.transferPaused }
      ) { progressRecord ->
        _uiState.update { state ->
          val others = state.fileTransfers.filterNot { it.id == progressRecord.id }
          state.copy(fileTransfers = listOf(progressRecord) + others)
        }
      }.onSuccess { done ->
        _uiState.update {
          it.copy(bannerMessage = "تم نقل ${done.fileName} (التحقق SHA-256: ${if (done.integrityVerified) "سليم" else "قيد التحقق"})")
        }
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = err.message ?: "فشل نقل الملف") }
      }
    }
  }

  fun toggleTransferPause() {
    _uiState.update { it.copy(transferPaused = !it.transferPaused) }
  }

  fun saveDevicePolicy(policy: DevicePolicyConfig) {
    viewModelScope.launch {
      apiClient.savePolicy(policy).onSuccess { saved ->
        _uiState.update { it.copy(currentPolicy = saved, bannerMessage = "تم حفظ السياسة وإرسالها") }
        sendCommand(RemoteCommandType.APPLY_DEVICE_POLICY, mapOf("policyJson" to OrbitJson.encodeToString(DevicePolicyConfig.serializer(), saved)))
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = err.message) }
      }
    }
  }

  fun saveSettings(settings: UserSettingsRecord) {
    viewModelScope.launch {
      updateServerUrl(settings.serverBaseUrl)
      apiClient.updateSettings(settings).onSuccess { saved ->
        _uiState.update { it.copy(settings = saved, streamQuality = saved.preferredStreamPreset, bannerMessage = "تم حفظ الإعدادات") }
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = err.message) }
      }
    }
  }

  private suspend fun handleIncomingEnvelope(env: RealtimeEnvelope) {
    when (env.type) {
      SignalType.SCREEN_FRAME -> {
        runCatching { OrbitJson.decodeFromString<ScreenFramePayload>(env.payloadJson) }.onSuccess { frame ->
          val img = withContext(Dispatchers.Default) {
            val raw = Base64.decode(frame.dataBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap()
          }
          if (img != null) {
            _uiState.update { it.copy(latestScreenFrame = img, frameSequence = frame.sequence) }
          }
        }
      }
      SignalType.COMMAND_RESULT -> {
        runCatching { OrbitJson.decodeFromString<RemoteCommandResult>(env.payloadJson) }.onSuccess { res ->
          val data = res.dataJson
          if (!data.isNullOrBlank()) {
            runCatching { OrbitJson.decodeFromString<List<InstalledAppRecord>>(data) }.onSuccess { apps ->
              _uiState.update { it.copy(remoteApps = apps) }
            }
            runCatching { OrbitJson.decodeFromString<List<RemoteFileItem>>(data) }.onSuccess { files ->
              _uiState.update { it.copy(remoteFiles = files) }
            }
          }
          _uiState.update { it.copy(commandFeedback = res.message) }
        }
      }
      SignalType.NOTIFICATION_EVENT -> {
        runCatching { OrbitJson.decodeFromString<OrbitNotificationRecord>(env.payloadJson) }.onSuccess { n ->
          _uiState.update { it.copy(notifications = listOf(n) + it.notifications) }
        }
      }
      else -> Unit
    }
  }
}
