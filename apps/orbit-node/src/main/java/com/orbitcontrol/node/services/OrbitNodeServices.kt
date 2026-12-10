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
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.orbitcontrol.node.MainActivity
import com.orbitcontrol.node.R
import com.orbitcontrol.node.engine.CapabilityDetectionEngine
import com.orbitcontrol.node.engine.DeviceOwnerPolicyEngine
import com.orbitcontrol.node.engine.NodeTelemetryCollector
import com.orbitcontrol.node.engine.PermissionManagementEngine
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.OrbitCloudRepository
import com.orbitcontrol.shared.network.OrbitJson
import com.orbitcontrol.shared.security.CommandSigner
import com.orbitcontrol.shared.security.OrbitKeystoreManager
import com.orbitcontrol.shared.security.ReplayGuard
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import java.io.File
import java.util.Collections
import java.util.UUID

object OrbitNodeRuntime {
  val replayGuard = ReplayGuard()

  @Volatile var deviceId: String = ""
  @Volatile var ownerUserId: String = ""

  private val _cloudConnectionState = MutableStateFlow(ConnectionQuality.GOOD)
  val cloudConnectionState: StateFlow<ConnectionQuality> = _cloudConnectionState.asStateFlow()

  private val _cloudLatencyMs = MutableStateFlow(22)
  val cloudLatencyMs: StateFlow<Int> = _cloudLatencyMs.asStateFlow()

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

  fun setCloudConnection(quality: ConnectionQuality, latencyMs: Int) {
    _cloudConnectionState.value = quality
    _cloudLatencyMs.value = latencyMs
  }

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
    runCatching {
      context.startService(Intent(context, OrbitScreenShareService::class.java).setAction(OrbitScreenShareService.ACTION_STOP))
    }
    runCatching {
      context.stopService(Intent(context, OrbitCameraAudioService::class.java))
    }
    appendActivity("تم تفعيل مفتاح الإيقاف الطارئ بواسطة مالك الجهاز")
  }
}

class OrbitConnectionService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val cloudRepo by lazy { OrbitCloudRepository.forDatabase(getString(R.string.firestore_database_id)) }
  private val processedCommandIds = Collections.synchronizedSet(HashSet<String>())

  private var commandListenerJob: Job? = null
  private var sessionListenerJob: Job? = null
  private var telemetryJob: Job? = null
  private var lastLoggedSessionId: String? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_KILL_SWITCH) {
      val activeId = OrbitNodeRuntime.activeSession.value?.id
      OrbitNodeRuntime.emergencyKillAll(this)
      if (!activeId.isNullOrBlank() && runCatching { Firebase.auth.currentUser != null }.getOrDefault(false)) {
        scope.launch { cloudRepo.stopSession(activeId) }
      }
      updateNotification("في وضع الاستعداد السحابي — تم إيقاف جميع الجلسات")
      return START_STICKY
    }

    ensureChannel()
    val notif = buildNotification("متصل بالسحابة في وضع الاستعداد — ORBIT NODE")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      startForeground(NOTIF_ID, notif)
    }

    val user = runCatching { Firebase.auth.currentUser }.getOrNull()
    if (user == null) {
      OrbitNodeRuntime.setCloudConnection(ConnectionQuality.OFFLINE, 0)
      updateNotification("بانتظار تسجيل الدخول بحساب Google")
      return START_NOT_STICKY
    }

    OrbitNodeRuntime.ownerUserId = user.uid
    if (OrbitNodeRuntime.deviceId.isBlank()) {
      OrbitNodeRuntime.deviceId = OrbitKeystoreManager(applicationContext).getOrCreateDeviceId()
    }
    val devId = OrbitNodeRuntime.deviceId

    if (commandListenerJob == null || commandListenerJob?.isActive != true) {
      commandListenerJob = scope.launch {
        cloudRepo.observePendingCommands(devId)
          .catch { err ->
            val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && err is CancellationException) throw err
            OrbitNodeRuntime.setCloudConnection(ConnectionQuality.POOR, 0)
          }
          .collect { commands ->
            OrbitNodeRuntime.setCloudConnection(ConnectionQuality.EXCELLENT, 22)
            for (cmd in commands) {
              if (!processedCommandIds.add(cmd.commandId)) continue
              if (!OrbitNodeRuntime.replayGuard.validateAndRecord(cmd.nonce, cmd.timestampMs)) {
                cloudRepo.completeCommand(
                  commandId = cmd.commandId,
                  success = false,
                  message = "تم رفض الأمر: رمز الأمان منتهٍ أو مكرر"
                )
                continue
              }
              executeRemoteCommand(cmd)
            }
          }
      }
    }

    if (sessionListenerJob == null || sessionListenerJob?.isActive != true) {
      sessionListenerJob = scope.launch {
        cloudRepo.observeActiveSessionForNode(devId)
          .catch { err ->
            val fsErr = generateSequence(err) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && err is CancellationException) throw err
          }
          .collect { sess ->
            if (sess != null) {
              OrbitNodeRuntime.setSession(sess)
              if (lastLoggedSessionId != sess.id) {
                lastLoggedSessionId = sess.id
                OrbitNodeRuntime.appendActivity("الجلسة ${sess.type.name} نشطة عبر السحابة")
              }
              updateNotification("جلسة نشطة: ${sess.type.name} — اضغط إيقاف للإنهاء")
            } else {
              val hadActive = OrbitNodeRuntime.activeSession.value != null
              lastLoggedSessionId = null
              if (hadActive) {
                OrbitNodeRuntime.emergencyKillAll(this@OrbitConnectionService)
                updateNotification("وضع الاستعداد السحابي — انتهت الجلسة")
              }
            }
          }
      }
    }

    if (telemetryJob == null || telemetryJob?.isActive != true) {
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
    if (devId.isBlank() || runCatching { Firebase.auth.currentUser == null }.getOrDefault(true)) return
    val startMs = System.currentTimeMillis()
    val collector = NodeTelemetryCollector(this)
    val perms = PermissionManagementEngine(this).inspectAllPermissions()
    val caps = CapabilityDetectionEngine(this).detectCapabilities()
    val res = cloudRepo.updateDeviceSnapshot(
      deviceId = devId,
      telemetry = collector.collectTelemetry(),
      capabilities = caps,
      permissions = perms,
      screenSharingActive = OrbitScreenShareService.isProjectionActive(),
      activeSessionId = OrbitNodeRuntime.activeSession.value?.id
    )
    if (res.isSuccess) {
      val rtt = (System.currentTimeMillis() - startMs).toInt().coerceIn(8, 2500)
      OrbitNodeRuntime.setCloudConnection(
        if (rtt < 500) ConnectionQuality.EXCELLENT else ConnectionQuality.GOOD,
        rtt
      )
    } else {
      OrbitNodeRuntime.setCloudConnection(ConnectionQuality.OFFLINE, 0)
    }
  }

  private suspend fun executeRemoteCommand(cmd: RemoteCommand) {
    val collector = NodeTelemetryCollector(this)
    val policyEngine = DeviceOwnerPolicyEngine(this)
    val access = OrbitAccessibilityService.instance

    var ok = true
    var msg = "تم تنفيذ ${cmd.type.name}"
    var appsList: List<InstalledAppRecord>? = null
    var filesList: List<RemoteFileItem>? = null

    when (cmd.type) {
      RemoteCommandType.TAP -> {
        if (!OrbitNodeRuntime.privacyAllowRemoteTouch.value || access == null) {
          ok = false; msg = "خدمة تسهيل الوصول معطلة أو اللمس محجوب من إعدادات الخصوصية"
        } else {
          val x = cmd.params["x"]?.toFloatOrNull() ?: 0.5f
          val y = cmd.params["y"]?.toFloatOrNull() ?: 0.5f
          ok = access.performTap(x, y)
        }
      }
      RemoteCommandType.LONG_PRESS -> {
        if (!OrbitNodeRuntime.privacyAllowRemoteTouch.value || access == null) {
          ok = false; msg = "خدمة تسهيل الوصول غير متاحة"
        } else {
          ok = access.performLongPress(cmd.params["x"]?.toFloatOrNull() ?: 0.5f, cmd.params["y"]?.toFloatOrNull() ?: 0.5f)
        }
      }
      RemoteCommandType.SWIPE -> {
        if (!OrbitNodeRuntime.privacyAllowRemoteTouch.value || access == null) {
          ok = false; msg = "خدمة تسهيل الوصول غير متاحة"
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
        if (!ok) msg = "فشل التمرير: يرجى تفعيل خدمة تسهيل الوصول"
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
          withContext(Dispatchers.Main) { startActivity(launch) }
        } else {
          ok = false; msg = "الحزمة $pkg لا تملك نشاط تشغيل مباشر"
        }
      }
      RemoteCommandType.OPEN_APP_INFO -> {
        val pkg = cmd.params["packageName"].orEmpty()
        withContext(Dispatchers.Main) {
          startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          )
        }
      }
      RemoteCommandType.UNINSTALL_APP_PROMPT -> {
        val pkg = cmd.params["packageName"].orEmpty()
        withContext(Dispatchers.Main) {
          startActivity(
            Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          )
        }
      }
      RemoteCommandType.SET_VOLUME -> {
        val pct = cmd.params["percent"]?.toIntOrNull() ?: 50
        collector.setMediaVolumePercent(pct)
      }
      RemoteCommandType.SET_BRIGHTNESS -> {
        val pct = cmd.params["percent"]?.toIntOrNull() ?: 60
        ok = collector.setBrightnessPercent(pct)
        if (!ok) msg = "مطلوب صلاحية تعديل إعدادات النظام على الجهاز التابع"
      }
      RemoteCommandType.OPEN_SYSTEM_SETTINGS -> {
        withContext(Dispatchers.Main) {
          startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
      }
      RemoteCommandType.REQUEST_TELEMETRY -> {
        pushSnapshot()
        msg = "تم تحديث القياسات الحيوية في السحابة"
      }
      RemoteCommandType.REQUEST_APPS_LIST -> {
        appsList = collector.listLaunchableApps()
        msg = "تمت مزامنة ${appsList.size} تطبيقاً"
      }
      RemoteCommandType.REQUEST_FILES_LIST -> {
        if (!OrbitNodeRuntime.privacyAllowFiles.value) {
          ok = false; msg = "الوصول إلى الملفات معطّل من ضوابط الخصوصية"
        } else {
          filesList = collector.listAuthorizedFiles()
          msg = "تمت مزامنة ${filesList.size} عنصر ملفات"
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
          ok = false; msg = "بث الكاميرا محجوب من ضوابط الخصوصية"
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
          ok = false; msg = "المايكروفون محجوب من ضوابط الخصوصية"
        } else {
          OrbitNodeRuntime.setMicState(enable)
          if (enable) startForegroundServiceCompatible(Intent(this, OrbitCameraAudioService::class.java))
          else if (!OrbitNodeRuntime.cameraActive.value) stopService(Intent(this, OrbitCameraAudioService::class.java))
        }
      }
      RemoteCommandType.LOCK_DEVICE_NOW -> {
        val res = policyEngine.lockDeviceNow()
        ok = res.isSuccess
        if (!ok) msg = res.exceptionOrNull()?.message ?: "صلاحية مسؤول الجهاز مطلوبة"
      }
      RemoteCommandType.APPLY_DEVICE_POLICY -> {
        val policy = runCatching { OrbitJson.decodeFromString<DevicePolicyConfig>(cmd.params["policyJson"].orEmpty()) }.getOrNull()
        if (policy == null) {
          ok = false; msg = "بيانات السياسة غير صالحة"
        } else {
          val res = policyEngine.applyPolicy(policy)
          ok = res.isSuccess
          msg = res.getOrElse { it.message ?: "فشل تطبيق السياسة" }
        }
      }
      RemoteCommandType.STOP_SESSION -> {
        val activeId = OrbitNodeRuntime.activeSession.value?.id
        OrbitNodeRuntime.emergencyKillAll(this)
        if (!activeId.isNullOrBlank()) {
          cloudRepo.stopSession(activeId)
        }
      }
      else -> Unit
    }

    OrbitNodeRuntime.appendActivity("${cmd.type.name}: ${if (ok) "نجاح" else "فشل"} ($msg)")
    cloudRepo.completeCommand(
      commandId = cmd.commandId,
      success = ok,
      message = msg,
      apps = appsList,
      files = filesList
    )
  }

  private fun startForegroundServiceCompatible(intent: Intent) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
    else startService(intent)
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = getSystemService(NotificationManager::class.java)
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "اتصال ORBIT NODE", NotificationManager.IMPORTANCE_LOW)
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
      "إيقاف طارئ",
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
        NotificationChannel(CHANNEL_ID, "كاميرا ومايك ORBIT", NotificationManager.IMPORTANCE_HIGH)
      )
    }
    val camState = if (OrbitNodeRuntime.cameraActive.value) "الكاميرا (${OrbitNodeRuntime.cameraLens.value})" else ""
    val micState = if (OrbitNodeRuntime.micActive.value) "المايكروفون" else ""
    val desc = listOf(camState, micState).filter { it.isNotBlank() }.joinToString(" + ").ifBlank { "بث الوسائط" }

    val notif = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_btn_speak_now)
      .setContentTitle("ORBIT NODE — بث $desc نشط")
      .setContentText("فعّل المالك المشاركة صراحةً. اضغط على ORBIT NODE للإيقاف في أي وقت.")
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
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    val pkg = sbn?.packageName ?: return
    if (pkg == packageName || !OrbitNodeRuntime.privacyAllowNotifications.value) return
    val extras = sbn.notification?.extras ?: return
    val title = extras.getCharSequence("android.title")?.toString() ?: return
    val text = extras.getCharSequence("android.text")?.toString().orEmpty()
    OrbitNodeRuntime.appendActivity("إشعار من $pkg: $title")
    val user = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return
    val devId = OrbitNodeRuntime.deviceId.ifBlank {
      OrbitKeystoreManager(applicationContext).getOrCreateDeviceId().also { OrbitNodeRuntime.deviceId = it }
    }
    val repo = OrbitCloudRepository.forDatabase(getString(R.string.firestore_database_id))
    serviceScope.launch {
      repo.pushNotification(
        OrbitNotificationRecord(
          id = UUID.randomUUID().toString(),
          userId = user.uid,
          deviceId = devId,
          title = title,
          body = text.take(300),
          severity = "INFO",
          sourceApp = pkg,
          createdAtEpochMs = System.currentTimeMillis()
        )
      )
    }
  }

  override fun onDestroy() {
    serviceScope.cancel()
    super.onDestroy()
  }
}

class OrbitDeviceAdminReceiver : DeviceAdminReceiver() {
  override fun onEnabled(context: Context, intent: Intent) {
    OrbitNodeRuntime.appendActivity("تم تفعيل صلاحية مسؤول الجهاز على هذه العقدة")
  }

  override fun onDisabled(context: Context, intent: Intent) {
    OrbitNodeRuntime.appendActivity("تم تعطيل صلاحية مسؤول الجهاز على هذه العقدة")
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
