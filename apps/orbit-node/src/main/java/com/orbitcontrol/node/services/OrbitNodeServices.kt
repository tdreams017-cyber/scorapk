package com.orbitcontrol.node.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.orbitcontrol.node.MainActivity
import com.orbitcontrol.node.engine.CapabilityDetectionEngine
import com.orbitcontrol.node.engine.DeviceOwnerPolicyEngine
import com.orbitcontrol.node.engine.NodeTelemetryCollector
import com.orbitcontrol.node.engine.PermissionManagementEngine
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.DeviceSnapshotUpdateRequest
import com.orbitcontrol.shared.network.OrbitApiClient
import com.orbitcontrol.shared.network.OrbitJson
import com.orbitcontrol.shared.network.OrbitRealtimeClient
import com.orbitcontrol.shared.security.CommandSigner
import com.orbitcontrol.shared.security.ReplayGuard
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

object OrbitNodeRuntime {
  val apiClient = OrbitApiClient()
  val realtimeClient = OrbitRealtimeClient()
  val replayGuard = ReplayGuard()

  @Volatile var deviceId: String = ""
  @Volatile var deviceSecret: String = ""
  @Volatile var ownerUserId: String = ""

  private val _activeSession = MutableStateFlow<DeviceSession?>(null)
  val activeSession: StateFlow<DeviceSession?> = _activeSession.asStateFlow()

  private val _cameraActive = MutableStateFlow(false)
  val cameraActive: StateFlow<Boolean> = _cameraActive.asStateFlow()

  private val _micActive = MutableStateFlow(false)
  val micActive: StateFlow<Boolean> = _micActive.asStateFlow()

  private val _cameraLens = MutableStateFlow("BACK")
  val cameraLens: StateFlow<String> = _cameraLens.asStateFlow()

  private val _privacyAllowScreenShare = MutableStateFlow(true)
  val privacyAllowScreenShare: StateFlow<Boolean> = _privacyAllowScreenShare.asStateFlow()

  private val _privacyAllowRemoteTouch = MutableStateFlow(true)
  val privacyAllowRemoteTouch: StateFlow<Boolean> = _privacyAllowRemoteTouch.asStateFlow()

  private val _privacyAllowCamera = MutableStateFlow(true)
  val privacyAllowCamera: StateFlow<Boolean> = _privacyAllowCamera.asStateFlow()

  private val _privacyAllowMic = MutableStateFlow(true)
  val privacyAllowMic: StateFlow<Boolean> = _privacyAllowMic.asStateFlow()

  private val _privacyAllowFiles = MutableStateFlow(true)
  val privacyAllowFiles: StateFlow<Boolean> = _privacyAllowFiles.asStateFlow()

  private val _privacyAllowNotifications = MutableStateFlow(true)
  val privacyAllowNotifications: StateFlow<Boolean> = _privacyAllowNotifications.asStateFlow()

  private val _localActivityLog = MutableStateFlow<List<String>>(emptyList())
  val localActivityLog: StateFlow<List<String>> = _localActivityLog.asStateFlow()

  fun setPrivacy(
    screenShare: Boolean? = null,
    remoteTouch: Boolean? = null,
    camera: Boolean? = null,
    mic: Boolean? = null,
    files: Boolean? = null,
    notifications: Boolean? = null
  ) {
    screenShare?.let { _privacyAllowScreenShare.value = it }
    remoteTouch?.let { _privacyAllowRemoteTouch.value = it }
    camera?.let { _privacyAllowCamera.value = it }
    mic?.let { _privacyAllowMic.value = it }
    files?.let { _privacyAllowFiles.value = it }
    notifications?.let { _privacyAllowNotifications.value = it }
  }

  fun setSession(session: DeviceSession?) {
    _activeSession.value = session
  }

  fun setCameraState(active: Boolean, lens: String = _cameraLens.value) {
    _cameraActive.value = active
    _cameraLens.value = lens
  }

  fun setMicState(active: Boolean) {
    _micActive.value = active
  }

  fun appendActivity(entry: String) {
    _localActivityLog.value = (listOf(entry) + _localActivityLog.value).take(80)
  }

  fun emergencyKillAll(context: Context) {
    _activeSession.value = null
    _cameraActive.value = false
    _micActive.value = false
    context.startService(Intent(context, OrbitScreenShareService::class.java).setAction(OrbitScreenShareService.ACTION_STOP))
    context.stopService(Intent(context, OrbitCameraAudioService::class.java))
    appendActivity("Emergency Kill Switch activated by device owner")
  }
}

class OrbitConnectionService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var listenerJob: Job? = null
  private var telemetryJob: Job? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_KILL_SWITCH) {
      OrbitNodeRuntime.emergencyKillAll(this)
      updateNotification("Standby active — all remote sessions stopped")
      return START_STICKY
    }

    ensureChannel()
    val notif = buildNotification("Connected to ORBIT CONTROL standby")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      startForeground(NOTIF_ID, notif)
    }

    OrbitNodeRuntime.realtimeClient.bindNetworkMonitor(this)
    if (listenerJob == null) {
      listenerJob = scope.launch {
        OrbitNodeRuntime.realtimeClient.incomingEnvelopes.collect { env ->
          handleEnvelope(env)
        }
      }
    }
    if (telemetryJob == null) {
      telemetryJob = scope.launch {
        while (isActive) {
          pushSnapshot()
          delay(20_000L)
        }
      }
    }
    return START_STICKY
  }

  private suspend fun pushSnapshot() {
    val devId = OrbitNodeRuntime.deviceId
    if (devId.isBlank() || OrbitNodeRuntime.apiClient.accessToken.isNullOrBlank()) return
    val collector = NodeTelemetryCollector(this)
    val perms = PermissionManagementEngine(this).inspectAllPermissions()
    val caps = CapabilityDetectionEngine(this).detectCapabilities()
    OrbitNodeRuntime.apiClient.updateDeviceSnapshot(
      DeviceSnapshotUpdateRequest(
        deviceId = devId,
        telemetry = collector.collectTelemetry(),
        capabilities = caps,
        permissions = perms
      )
    )
  }

  private suspend fun handleEnvelope(env: RealtimeEnvelope) {
    when (env.type) {
      SignalType.SESSION_STATE_CHANGED -> {
        runCatching { OrbitJson.decodeFromString<DeviceSession>(env.payloadJson) }.onSuccess { sess ->
          if (sess.state == SessionState.ENDED || sess.state == SessionState.REVOKED) {
            OrbitNodeRuntime.emergencyKillAll(this)
            updateNotification("Standby — session ended")
          } else {
            OrbitNodeRuntime.setSession(sess)
            OrbitNodeRuntime.appendActivity("Session ${sess.type.name} active with Master")
            updateNotification("ACTIVE SESSION: ${sess.type.name} — Tap Stop to end")
          }
        }
      }
      SignalType.COMMAND -> {
        val cmd = runCatching { OrbitJson.decodeFromString<RemoteCommand>(env.payloadJson) }.getOrNull() ?: return
        val secret = OrbitNodeRuntime.deviceSecret
        val verified = if (secret.isNotBlank() && cmd.signature.isNotBlank()) {
          CommandSigner.verifyCommand(cmd, secret, OrbitNodeRuntime.replayGuard)
        } else {
          OrbitNodeRuntime.replayGuard.validateAndRecord(cmd.nonce, cmd.timestampMs)
        }
        if (!verified) {
          sendCommandResult(cmd, false, "Rejected command: invalid signature or replay window expired", null)
          return
        }
        executeRemoteCommand(cmd)
      }
      else -> Unit
    }
  }

  private fun executeRemoteCommand(cmd: RemoteCommand) {
    val collector = NodeTelemetryCollector(this)
    val policyEngine = DeviceOwnerPolicyEngine(this)
    val access = OrbitAccessibilityService.instance

    var ok = true
    var msg = "Executed ${cmd.type.name}"
    var dataJson: String? = null

    when (cmd.type) {
      RemoteCommandType.TAP -> {
        if (!OrbitNodeRuntime.privacyAllowRemoteTouch.value || access == null) {
          ok = false; msg = "Accessibility Assist disabled or touch blocked by privacy toggle"
        } else {
          val x = cmd.params["x"]?.toFloatOrNull() ?: 0.5f
          val y = cmd.params["y"]?.toFloatOrNull() ?: 0.5f
          ok = access.performTap(x, y)
        }
      }
      RemoteCommandType.LONG_PRESS -> {
        if (!OrbitNodeRuntime.privacyAllowRemoteTouch.value || access == null) {
          ok = false; msg = "Accessibility Assist unavailable"
        } else {
          ok = access.performLongPress(cmd.params["x"]?.toFloatOrNull() ?: 0.5f, cmd.params["y"]?.toFloatOrNull() ?: 0.5f)
        }
      }
      RemoteCommandType.SWIPE -> {
        if (!OrbitNodeRuntime.privacyAllowRemoteTouch.value || access == null) {
          ok = false; msg = "Accessibility Assist unavailable"
        } else {
          ok = access.performSwipe(
            cmd.params["x1"]?.toFloatOrNull() ?: 0.5f,
            cmd.params["y1"]?.toFloatOrNull() ?: 0.7f,
            cmd.params["x2"]?.toFloatOrNull() ?: 0.5f,
            cmd.params["y2"]?.toFloatOrNull() ?: 0.3f
          )
        }
      }
      RemoteCommandType.SCROLL -> {
        ok = OrbitNodeRuntime.privacyAllowRemoteTouch.value && (access?.performScroll(cmd.params["direction"] ?: "UP") == true)
        if (!ok) msg = "Scroll failed: enable Accessibility Assist"
      }
      RemoteCommandType.BACK -> ok = access?.triggerGlobalNavigation("BACK") == true
      RemoteCommandType.HOME -> ok = access?.triggerGlobalNavigation("HOME") == true
      RemoteCommandType.RECENTS -> ok = access?.triggerGlobalNavigation("RECENTS") == true
      RemoteCommandType.OPEN_NOTIFICATIONS -> ok = access?.triggerGlobalNavigation("NOTIFICATIONS") == true
      RemoteCommandType.INPUT_TEXT -> {
        val text = cmd.params["text"].orEmpty()
        ok = OrbitNodeRuntime.privacyAllowRemoteTouch.value && (access?.inputTextToFocusedNode(text) == true)
      }
      RemoteCommandType.LAUNCH_APP -> {
        val pkg = cmd.params["packageName"].orEmpty()
        val launch = packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (launch != null) {
          startActivity(launch)
        } else {
          ok = false; msg = "Package $pkg has no launch activity"
        }
      }
      RemoteCommandType.OPEN_APP_INFO -> {
        val pkg = cmd.params["packageName"].orEmpty()
        startActivity(
          Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
      }
      RemoteCommandType.UNINSTALL_APP_PROMPT -> {
        val pkg = cmd.params["packageName"].orEmpty()
        startActivity(
          Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
      }
      RemoteCommandType.SET_VOLUME -> {
        val pct = cmd.params["percent"]?.toIntOrNull() ?: 50
        collector.setMediaVolumePercent(pct)
      }
      RemoteCommandType.SET_BRIGHTNESS -> {
        val pct = cmd.params["percent"]?.toIntOrNull() ?: 60
        ok = collector.setBrightnessPercent(pct)
        if (!ok) msg = "Modify System Settings permission required on Node"
      }
      RemoteCommandType.OPEN_SYSTEM_SETTINGS -> {
        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      }
      RemoteCommandType.REQUEST_TELEMETRY -> {
        dataJson = OrbitJson.encodeToString(collector.collectTelemetry())
      }
      RemoteCommandType.REQUEST_APPS_LIST -> {
        dataJson = OrbitJson.encodeToString(collector.listLaunchableApps())
      }
      RemoteCommandType.REQUEST_FILES_LIST -> {
        if (!OrbitNodeRuntime.privacyAllowFiles.value) {
          ok = false; msg = "File access disabled in Node Privacy Controls"
        } else {
          dataJson = OrbitJson.encodeToString(collector.listAuthorizedFiles())
        }
      }
      RemoteCommandType.CREATE_DIRECTORY -> {
        val name = cmd.params["name"]?.replace(Regex("[^a-zA-Z0-9._-]"), "_") ?: "new_folder"
        val dir = File(File(filesDir, "orbit_shared").apply { mkdirs() }, name)
        ok = dir.mkdirs() || dir.exists()
      }
      RemoteCommandType.PAUSE_SCREEN_STREAM -> {
        startService(Intent(this, OrbitScreenShareService::class.java).setAction(OrbitScreenShareService.ACTION_PAUSE))
      }
      RemoteCommandType.RESUME_SCREEN_STREAM -> {
        startService(Intent(this, OrbitScreenShareService::class.java).setAction(OrbitScreenShareService.ACTION_RESUME))
      }
      RemoteCommandType.STOP_SCREEN_STREAM -> {
        startService(Intent(this, OrbitScreenShareService::class.java).setAction(OrbitScreenShareService.ACTION_STOP))
      }
      RemoteCommandType.SET_STREAM_QUALITY -> {
        val presetName = cmd.params["preset"] ?: StreamQualityPreset.BALANCED_540P.name
        OrbitScreenShareService.currentPreset = runCatching { StreamQualityPreset.valueOf(presetName) }
          .getOrDefault(StreamQualityPreset.BALANCED_540P)
      }
      RemoteCommandType.START_CAMERA_STREAM -> {
        val lens = cmd.params["lens"] ?: "BACK"
        if (!OrbitNodeRuntime.privacyAllowCamera.value) {
          ok = false; msg = "Camera sharing blocked by Node Privacy Controls"
        } else {
          OrbitNodeRuntime.setCameraState(true, lens)
          startForegroundServiceCompatible(Intent(this, OrbitCameraAudioService::class.java))
        }
      }
      RemoteCommandType.STOP_CAMERA_STREAM -> {
        OrbitNodeRuntime.setCameraState(false)
        if (!OrbitNodeRuntime.micActive.value) stopService(Intent(this, OrbitCameraAudioService::class.java))
      }
      RemoteCommandType.TOGGLE_MICROPHONE -> {
        val enable = cmd.params["enabled"] == "true"
        if (enable && !OrbitNodeRuntime.privacyAllowMic.value) {
          ok = false; msg = "Microphone blocked by Node Privacy Controls"
        } else {
          OrbitNodeRuntime.setMicState(enable)
          if (enable) startForegroundServiceCompatible(Intent(this, OrbitCameraAudioService::class.java))
          else if (!OrbitNodeRuntime.cameraActive.value) stopService(Intent(this, OrbitCameraAudioService::class.java))
        }
      }
      RemoteCommandType.LOCK_DEVICE_NOW -> {
        val res = policyEngine.lockDeviceNow()
        ok = res.isSuccess
        if (!ok) msg = res.exceptionOrNull()?.message ?: "Device Admin required"
      }
      RemoteCommandType.APPLY_DEVICE_POLICY -> {
        val policy = runCatching { OrbitJson.decodeFromString<DevicePolicyConfig>(cmd.params["policyJson"].orEmpty()) }.getOrNull()
        if (policy == null) {
          ok = false; msg = "Invalid policy payload"
        } else {
          val res = policyEngine.applyPolicy(policy)
          ok = res.isSuccess
          msg = res.getOrElse { it.message ?: "Policy apply failed" }
        }
      }
      RemoteCommandType.STOP_SESSION -> OrbitNodeRuntime.emergencyKillAll(this)
      else -> Unit
    }

    OrbitNodeRuntime.appendActivity("${cmd.type.name}: ${if (ok) "OK" else "FAILED"} ($msg)")
    sendCommandResult(cmd, ok, msg, dataJson)
  }

  private fun startForegroundServiceCompatible(intent: Intent) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
    else startService(intent)
  }

  private fun sendCommandResult(cmd: RemoteCommand, success: Boolean, message: String, dataJson: String?) {
    val result = RemoteCommandResult(
      commandId = cmd.commandId,
      sessionId = cmd.sessionId,
      deviceId = OrbitNodeRuntime.deviceId,
      success = success,
      message = message,
      dataJson = dataJson,
      executedAtEpochMs = System.currentTimeMillis()
    )
    OrbitNodeRuntime.realtimeClient.sendEnvelope(
      RealtimeEnvelope(
        id = UUID.randomUUID().toString(),
        type = SignalType.COMMAND_RESULT,
        sessionId = cmd.sessionId,
        fromDeviceId = OrbitNodeRuntime.deviceId,
        toDeviceId = cmd.issuerDeviceId,
        timestampMs = System.currentTimeMillis(),
        nonce = CommandSigner.generateNonce(),
        payloadJson = OrbitJson.encodeToString(result)
      )
    )
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = getSystemService(NotificationManager::class.java)
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "ORBIT NODE Connection", NotificationManager.IMPORTANCE_LOW)
      )
    }
  }

  private fun updateNotification(text: String) {
    getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
  }

  private fun buildNotification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
    .setContentTitle("ORBIT NODE")
    .setContentText(text)
    .setOngoing(true)
    .setContentIntent(
      PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    )
    .addAction(
      android.R.drawable.ic_menu_close_clear_cancel,
      "Kill Switch",
      PendingIntent.getService(
        this,
        2,
        Intent(this, OrbitConnectionService::class.java).setAction(ACTION_KILL_SWITCH),
        PendingIntent.FLAG_IMMUTABLE
      )
    )
    .build()

  companion object {
    const val CHANNEL_ID = "orbit_node_connection_channel"
    const val NOTIF_ID = 4101
    const val ACTION_KILL_SWITCH = "com.orbitcontrol.node.KILL_SWITCH"
  }
}

class OrbitCameraAudioService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "ORBIT Camera & Mic", NotificationManager.IMPORTANCE_HIGH)
      )
    }
    val camState = if (OrbitNodeRuntime.cameraActive.value) "Camera (${OrbitNodeRuntime.cameraLens.value})" else ""
    val micState = if (OrbitNodeRuntime.micActive.value) "Microphone" else ""
    val desc = listOf(camState, micState).filter { it.isNotBlank() }.joinToString(" + ").ifBlank { "Media Share" }

    val notif = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_btn_speak_now)
      .setContentTitle("ORBIT NODE — Announced $desc Active")
      .setContentText("Owner explicitly enabled sharing. Tap ORBIT NODE to stop anytime.")
      .setOngoing(true)
      .build()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      startForeground(
        4103,
        notif,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
      )
    } else {
      startForeground(4103, notif)
    }
    return START_STICKY
  }

  companion object {
    const val CHANNEL_ID = "orbit_camera_audio_channel"
  }
}

class OrbitNotificationListenerService : NotificationListenerService() {
  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    val pkg = sbn?.packageName ?: return
    if (pkg == packageName || !OrbitNodeRuntime.privacyAllowNotifications.value) return
    val extras = sbn.notification?.extras ?: return
    val title = extras.getCharSequence("android.title")?.toString() ?: return
    val text = extras.getCharSequence("android.text")?.toString().orEmpty()
    OrbitNodeRuntime.appendActivity("Notification from $pkg: $title")
    OrbitNodeRuntime.realtimeClient.sendEnvelope(
      RealtimeEnvelope(
        id = UUID.randomUUID().toString(),
        type = SignalType.NOTIFICATION_EVENT,
        fromDeviceId = OrbitNodeRuntime.deviceId,
        timestampMs = System.currentTimeMillis(),
        nonce = CommandSigner.generateNonce(),
        payloadJson = OrbitJson.encodeToString(
          OrbitNotificationRecord(
            id = UUID.randomUUID().toString(),
            userId = OrbitNodeRuntime.ownerUserId,
            deviceId = OrbitNodeRuntime.deviceId,
            title = title,
            body = text.take(160),
            severity = "INFO",
            sourceApp = pkg,
            createdAtEpochMs = System.currentTimeMillis()
          )
        )
      )
    )
  }
}

class OrbitDeviceAdminReceiver : DeviceAdminReceiver() {
  override fun onEnabled(context: Context, intent: Intent) {
    OrbitNodeRuntime.appendActivity("Device Admin enabled on this node")
  }

  override fun onDisabled(context: Context, intent: Intent) {
    OrbitNodeRuntime.appendActivity("Device Admin disabled on this node")
  }
}

class OrbitVpnService : VpnService() {
  private var tunnel: ParcelFileDescriptor? = null
  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val builder = Builder()
      .setSession("ORBIT Encrypted Relay")
      .addAddress("10.88.0.2", 32)
    tunnel = runCatching { builder.establish() }.getOrNull()
    return START_NOT_STICKY
  }
  override fun onDestroy() {
    runCatching { tunnel?.close() }
    super.onDestroy()
  }
}
