package com.orbitcontrol.master.core

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.*
import com.orbitcontrol.shared.security.CommandSigner
import com.orbitcontrol.shared.security.OrbitKeystoreManager
import com.orbitcontrol.shared.security.QrPairingCodec
import com.orbitcontrol.shared.utils.OemCompatibilityProfile
import com.orbitcontrol.shared.utils.OrbitCryptoUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class OrbitMasterUiState(
  val masterDeviceId: String = "",
  val currentUser: OrbitUser? = null,
  val isAuthenticated: Boolean = true,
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
    get() = devices.firstOrNull { it.id == selectedDeviceId && it.role == DeviceRole.NODE }
      ?: devices.firstOrNull { it.id == selectedDeviceId }
      ?: devices.firstOrNull { it.role == DeviceRole.NODE }
      ?: devices.firstOrNull()
}

class OrbitMasterViewModel(
  appContext: Context,
  databaseId: String,
  private val ownerUid: String,
  ownerEmail: String,
  ownerDisplayName: String
) : ViewModel() {

  private val ctx = appContext.applicationContext
  private val keystore = OrbitKeystoreManager(ctx)
  private val cloudRepo = OrbitCloudRepository.forDatabase(databaseId)
  private val handledCommandIds = HashSet<String>()

  private val _connectionQuality = MutableStateFlow(ConnectionQuality.GOOD)
  val connectionQuality: StateFlow<ConnectionQuality> = _connectionQuality.asStateFlow()

  private val _latencyMs = MutableStateFlow(24)
  val latencyMs: StateFlow<Int> = _latencyMs.asStateFlow()

  private val _uiState = MutableStateFlow(
    OrbitMasterUiState(
      masterDeviceId = keystore.getOrCreateDeviceId(),
      currentUser = OrbitUser(
        id = ownerUid,
        email = ownerEmail,
        displayName = ownerDisplayName,
        createdAtEpochMs = System.currentTimeMillis()
      ),
      isAuthenticated = true,
      isLoading = true
    )
  )
  val uiState: StateFlow<OrbitMasterUiState> = _uiState.asStateFlow()

  private var cloudJobs: MutableList<Job> = mutableListOf()
  private var screenFrameJob: Job? = null
  private var observedFrameDeviceId: String? = null

  init {
    viewModelScope.launch {
      cloudRepo.upsertOwnerProfile(ownerDisplayName, ownerEmail)
      registerSelfMasterDevice(ownerUid)
      cloudRepo.addAuditLog(
        actorRole = "MASTER",
        action = "CLOUD_WORKSPACE_CONNECTED",
        target = ownerEmail.ifBlank { ownerUid },
        outcome = "SUCCESS",
        deviceId = _uiState.value.masterDeviceId
      )
      refreshAuxSettingsAndTransfers()
    }
    startCloudListeners()
  }

  private fun startCloudListeners() {
    stopCloudListenersSync()
    cloudJobs.add(
      viewModelScope.launch {
        cloudRepo.observeDevices()
          .catch { err ->
            val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && err is CancellationException) throw err
            _connectionQuality.value = ConnectionQuality.OFFLINE
            _uiState.update { it.copy(isLoading = false, bannerMessage = translateCloudErrorArabic(err)) }
          }
          .collect { devs ->
            _connectionQuality.value = ConnectionQuality.EXCELLENT
            val selected = _uiState.value.selectedDeviceId?.takeIf { id -> devs.any { it.id == id } }
              ?: devs.firstOrNull { it.role == DeviceRole.NODE }?.id
              ?: devs.firstOrNull()?.id
            _uiState.update {
              it.copy(
                isLoading = false,
                devices = devs,
                selectedDeviceId = selected
              )
            }
            val nodeTarget = devs.firstOrNull { it.id == selected && it.role == DeviceRole.NODE }?.id
              ?: devs.firstOrNull { it.role == DeviceRole.NODE }?.id
            if (nodeTarget != null && nodeTarget != observedFrameDeviceId) {
              observeNodeScreenFrames(nodeTarget)
              loadDeviceAuxData(nodeTarget)
            }
          }
      }
    )

    cloudJobs.add(
      viewModelScope.launch {
        cloudRepo.observeNotifications()
          .catch { err ->
            val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && err is CancellationException) throw err
          }
          .collect { list ->
            _uiState.update { it.copy(notifications = list) }
          }
      }
    )

    cloudJobs.add(
      viewModelScope.launch {
        cloudRepo.observeAuditLogs()
          .catch { err ->
            val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && err is CancellationException) throw err
          }
          .collect { logs ->
            _uiState.update { it.copy(auditLogs = logs) }
          }
      }
    )

    cloudJobs.add(
      viewModelScope.launch {
        cloudRepo.observeCommandResults(_uiState.value.masterDeviceId)
          .catch { err ->
            val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && err is CancellationException) throw err
          }
          .collect { items ->
            for (item in items) {
              if (item.status == "PENDING") continue
              if (!handledCommandIds.add(item.command.commandId)) continue
              if (item.resultApps.isNotEmpty()) {
                _uiState.update { it.copy(remoteApps = item.resultApps) }
              }
              if (item.resultFiles.isNotEmpty()) {
                _uiState.update { it.copy(remoteFiles = item.resultFiles) }
              }
              val feedback = item.resultMessage
              if (!feedback.isNullOrBlank()) {
                _uiState.update { it.copy(commandFeedback = feedback) }
              }
            }
          }
      }
    )
  }

  private fun observeNodeScreenFrames(nodeDeviceId: String) {
    observedFrameDeviceId = nodeDeviceId
    screenFrameJob?.cancel()
    screenFrameJob = viewModelScope.launch {
      cloudRepo.observeScreenFrame(nodeDeviceId)
        .catch { err ->
          val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
          if (fsErr == null && err is CancellationException) throw err
        }
        .collect { frame ->
          if (frame == null || _uiState.value.isStreamPaused) return@collect
          val img = withContext(Dispatchers.Default) {
            runCatching {
              val raw = Base64.decode(frame.dataBase64, Base64.DEFAULT)
              BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap()
            }.getOrNull()
          }
          if (img != null) {
            _uiState.update { it.copy(latestScreenFrame = img, frameSequence = frame.sequence) }
          }
        }
    }
  }

  private fun stopCloudListenersSync() {
    cloudJobs.forEach { it.cancel() }
    cloudJobs.clear()
    screenFrameJob?.cancel()
    screenFrameJob = null
    observedFrameDeviceId = null
  }

  suspend fun stopCloudListeners() {
    withContext(NonCancellable) {
      stopCloudListenersSync()
    }
  }

  override fun onCleared() {
    stopCloudListenersSync()
    super.onCleared()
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
      connectionQuality = ConnectionQuality.EXCELLENT,
      latencyMs = 15,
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
        networkType = "سحابة الإنترنت",
        wifiEnabled = true,
        bluetoothEnabled = true,
        gpsEnabled = true,
        volumeLevelPercent = 70,
        brightnessPercent = 80,
        screenWidthPx = dm.widthPixels,
        screenHeightPx = dm.heightPixels
      )
    )
    cloudRepo.upsertDevice(selfDevice)
  }

  fun refreshAll() {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, bannerMessage = null) }
      registerSelfMasterDevice(ownerUid)
      _uiState.value.selectedDevice?.let { loadDeviceAuxData(it.id) }
      refreshAuxSettingsAndTransfers()
      _uiState.update { it.copy(isLoading = false) }
    }
  }

  private suspend fun refreshAuxSettingsAndTransfers() {
    cloudRepo.getSettings().onSuccess { s ->
      if (s != null) {
        _uiState.update { it.copy(settings = s, streamQuality = s.preferredStreamPreset) }
      }
    }
  }

  fun selectDevice(deviceId: String) {
    _uiState.update { it.copy(selectedDeviceId = deviceId) }
    observeNodeScreenFrames(deviceId)
    viewModelScope.launch { loadDeviceAuxData(deviceId) }
  }

  private suspend fun loadDeviceAuxData(deviceId: String) {
    cloudRepo.getPolicy(deviceId).onSuccess { p ->
      if (p != null) _uiState.update { it.copy(currentPolicy = p) }
    }
    cloudRepo.listFileTransfers(deviceId).onSuccess { list ->
      _uiState.update { it.copy(fileTransfers = list) }
    }
  }

  fun generatePairingQr(mode: PairingMode) {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, bannerMessage = null) }
      cloudRepo.createPairingToken(
        masterDeviceId = _uiState.value.masterDeviceId,
        masterDeviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
        mode = mode
      ).onSuccess { tok ->
        val uri = QrPairingCodec.encodeUri(tok)
        _uiState.update {
          it.copy(
            isLoading = false,
            currentPairingToken = tok,
            currentPairingQrUri = uri,
            bannerMessage = "تم توليد رمز الاقتران السحابي ${tok.code} (يعمل عبر الإنترنت)"
          )
        }
      }.onFailure { err ->
        _uiState.update { it.copy(isLoading = false, bannerMessage = translateCloudErrorArabic(err)) }
      }
    }
  }

  fun approveClaimedPairing(nodeDeviceId: String, approved: Boolean) {
    val tok = _uiState.value.currentPairingToken ?: return
    viewModelScope.launch {
      cloudRepo.approvePairingToken(tok.tokenId, nodeDeviceId, approved)
        .onSuccess {
          cloudRepo.addAuditLog(
            actorRole = "MASTER",
            action = if (approved) "PAIRING_APPROVED" else "PAIRING_REJECTED",
            target = nodeDeviceId,
            outcome = "SUCCESS",
            deviceId = nodeDeviceId
          )
          _uiState.update {
            it.copy(bannerMessage = if (approved) "تم اعتماد اقتران الجهاز $nodeDeviceId عبر السحابة" else "تم رفض الاقتران")
          }
        }
        .onFailure { err ->
          _uiState.update { it.copy(bannerMessage = translateCloudErrorArabic(err)) }
        }
    }
  }

  fun unpairDevice(deviceId: String, onDone: () -> Unit) {
    viewModelScope.launch {
      cloudRepo.unpairDevice(deviceId).onSuccess {
        cloudRepo.addAuditLog("MASTER", "UNPAIR_DEVICE", deviceId, "SUCCESS", deviceId)
        _uiState.update { it.copy(bannerMessage = "تم إلغاء ربط الجهاز من حسابك السحابي") }
        onDone()
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = translateCloudErrorArabic(err)) }
      }
    }
  }

  fun startRemoteSession(type: SessionType, onStarted: () -> Unit = {}) {
    val target = _uiState.value.selectedDevice ?: run {
      _uiState.update { it.copy(commandFeedback = "اختر جهاز ORBIT NODE أولاً") }
      return
    }
    viewModelScope.launch {
      cloudRepo.startSession(
        masterDeviceId = _uiState.value.masterDeviceId,
        nodeDeviceId = target.id,
        type = type,
        streamResolution = _uiState.value.streamQuality.label,
        streamFps = _uiState.value.streamQuality.targetFps
      ).onSuccess { sess ->
        cloudRepo.addAuditLog("MASTER", "SESSION_STARTED_${type.name}", target.id, "SUCCESS", target.id)
        _uiState.update { it.copy(activeSession = sess, commandFeedback = "الجلسة السحابية ${sess.type.name} نشطة الآن") }
        onStarted()
      }.onFailure { err ->
        _uiState.update { it.copy(commandFeedback = translateCloudErrorArabic(err)) }
      }
    }
  }

  fun stopActiveSession() {
    val sess = _uiState.value.activeSession ?: return
    viewModelScope.launch {
      sendCommand(RemoteCommandType.STOP_SESSION)
      cloudRepo.stopSession(sess.id).onSuccess {
        _uiState.update {
          it.copy(
            activeSession = null,
            cameraActive = false,
            micActive = false,
            commandFeedback = "تم إيقاف الجلسة السحابية"
          )
        }
      }.onFailure { err ->
        _uiState.update { it.copy(commandFeedback = translateCloudErrorArabic(err)) }
      }
    }
  }

  fun sendCommand(type: RemoteCommandType, params: Map<String, String> = emptyMap()) {
    val target = _uiState.value.selectedDevice ?: run {
      _uiState.update { it.copy(commandFeedback = "لا يوجد جهاز ORBIT NODE محدد") }
      return
    }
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
    viewModelScope.launch {
      cloudRepo.dispatchCommand(cmd)
        .onSuccess {
          _uiState.update { it.copy(commandFeedback = "تم إرسال الأمر ${type.name} عبر السحابة") }
        }
        .onFailure { err ->
          _uiState.update { it.copy(commandFeedback = translateCloudErrorArabic(err)) }
        }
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
      val sha = OrbitCryptoUtils.sha256Hex(bytes)
      cloudRepo.recordCloudFileUpload(target.id, name, mime, bytes, sha)
        .onSuccess { done ->
          _uiState.update { state ->
            state.copy(
              fileTransfers = listOf(done) + state.fileTransfers.filterNot { it.id == done.id },
              bannerMessage = "تم رفع ${done.fileName} سحابياً (SHA-256 سليم)"
            )
          }
        }
        .onFailure { err ->
          _uiState.update { it.copy(bannerMessage = err.message ?: translateCloudErrorArabic(err)) }
        }
    }
  }

  fun toggleTransferPause() {
    _uiState.update { it.copy(transferPaused = !it.transferPaused) }
  }

  fun saveDevicePolicy(policy: DevicePolicyConfig) {
    viewModelScope.launch {
      cloudRepo.savePolicy(policy).onSuccess { saved ->
        _uiState.update { it.copy(currentPolicy = saved, bannerMessage = "تم حفظ السياسة وإرسالها عبر السحابة") }
        sendCommand(
          RemoteCommandType.APPLY_DEVICE_POLICY,
          mapOf("policyJson" to OrbitJson.encodeToString(DevicePolicyConfig.serializer(), saved))
        )
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = translateCloudErrorArabic(err)) }
      }
    }
  }

  fun saveSettings(settings: UserSettingsRecord) {
    viewModelScope.launch {
      cloudRepo.saveSettings(settings).onSuccess { saved ->
        _uiState.update {
          it.copy(
            settings = saved,
            streamQuality = saved.preferredStreamPreset,
            bannerMessage = "تم حفظ الإعدادات في السحابة"
          )
        }
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = translateCloudErrorArabic(err)) }
      }
    }
  }
}
