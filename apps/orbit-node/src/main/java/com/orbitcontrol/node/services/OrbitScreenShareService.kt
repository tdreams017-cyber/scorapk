package com.orbitcontrol.node.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Base64
import androidx.core.app.NotificationCompat
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.orbitcontrol.node.MainActivity
import com.orbitcontrol.node.R
import com.orbitcontrol.shared.models.ScreenFramePayload
import com.orbitcontrol.shared.models.StreamQualityPreset
import com.orbitcontrol.shared.network.OrbitCloudRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class OrbitScreenShareService : Service() {

  private var mediaProjection: MediaProjection? = null
  private var virtualDisplay: VirtualDisplay? = null
  private var imageReader: ImageReader? = null
  private var captureThread: HandlerThread? = null
  private var captureHandler: Handler? = null

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val cloudRepo by lazy { OrbitCloudRepository.forDatabase(getString(R.string.firestore_database_id)) }
  private val isUploading = AtomicBoolean(false)
  private val sequence = AtomicLong(0L)
  private var lastFrameSentMs = 0L

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        stopProjection()
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_PAUSE -> {
        isPaused.set(true)
        updateNotification("تم إيقاف مشاركة الشاشة مؤقتاً بواسطة المالك")
        return START_STICKY
      }
      ACTION_RESUME -> {
        isPaused.set(false)
        updateNotification("مشاركة الشاشة نشطة عبر السحابة — اضغط إيقاف للإنهاء")
        return START_STICKY
      }
    }

    ensureChannel()
    val notification = buildNotification("مشاركة الشاشة نشطة عبر السحابة — مرئية للمالك")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    } else {
      startForeground(NOTIF_ID, notification)
    }

    val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
    @Suppress("DEPRECATION")
    val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      intent?.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
    } else {
      intent?.getParcelableExtra(EXTRA_DATA_INTENT)
    }
    currentSessionId = intent?.getStringExtra(EXTRA_SESSION_ID).orEmpty()
    targetMasterDeviceId = intent?.getStringExtra(EXTRA_MASTER_DEVICE_ID).orEmpty()

    if (resultCode != -1 && dataIntent != null) {
      startProjection(resultCode, dataIntent)
    }

    return START_STICKY
  }

  private fun startProjection(resultCode: Int, data: Intent) {
    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    mediaProjection = mpm.getMediaProjection(resultCode, data)
    mediaProjection?.registerCallback(object : MediaProjection.Callback() {
      override fun onStop() {
        stopProjection()
        stopSelf()
      }
    }, null)

    val dm = resources.displayMetrics
    val preset = currentPreset
    val aspect = dm.heightPixels.toFloat() / dm.widthPixels.coerceAtLeast(1)
    val width = preset.maxWidth.coerceAtMost(540)
    val height = (width * aspect).toInt().coerceAtLeast(320)

    captureThread = HandlerThread("OrbitScreenCapture").apply { start() }
    captureHandler = Handler(captureThread!!.looper)

    imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    imageReader?.setOnImageAvailableListener({ reader ->
      if (isPaused.get() || !OrbitNodeRuntime.privacyAllowScreenShare.value) {
        reader.acquireLatestImage()?.close()
        return@setOnImageAvailableListener
      }
      // Firestore cloud relay stays smooth and within quota at ~2.5 FPS without overlapping uploads
      val minIntervalMs = (1000L / currentPreset.targetFps.coerceIn(1, 3)).coerceAtLeast(380L)
      val now = System.currentTimeMillis()
      if (now - lastFrameSentMs < minIntervalMs || isUploading.get()) {
        reader.acquireLatestImage()?.close()
        return@setOnImageAvailableListener
      }
      val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
      try {
        val plane = image.planes[0]
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val rowPadding = rowStride - pixelStride * width
        val bmp = Bitmap.createBitmap(
          width + rowPadding / pixelStride,
          height,
          Bitmap.Config.ARGB_8888
        )
        bmp.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
        bmp.recycle()

        val baos = ByteArrayOutputStream()
        val quality = currentPreset.jpegQuality.coerceIn(28, 55)
        cropped.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        cropped.recycle()

        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        if (b64.length > 680_000) return@setOnImageAvailableListener

        lastFrameSentMs = now
        val payload = ScreenFramePayload(
          sessionId = currentSessionId.ifBlank { "cloud-stream" },
          sequence = sequence.incrementAndGet(),
          width = width,
          height = height,
          rotationDegrees = 0,
          format = "JPEG_BASE64",
          dataBase64 = b64,
          capturedAtEpochMs = now
        )
        val devId = OrbitNodeRuntime.deviceId
        if (devId.isNotBlank() && runCatching { Firebase.auth.currentUser != null }.getOrDefault(false)) {
          if (isUploading.compareAndSet(false, true)) {
            scope.launch {
              try {
                cloudRepo.publishScreenFrame(devId, payload)
              } finally {
                isUploading.set(false)
              }
            }
          }
        }
      } catch (_: Throwable) {
        // Drop corrupted capture frame cleanly
      } finally {
        image.close()
      }
    }, captureHandler)

    virtualDisplay = mediaProjection?.createVirtualDisplay(
      "OrbitControlScreen",
      width,
      height,
      dm.densityDpi,
      DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
      imageReader?.surface,
      null,
      captureHandler
    )
    activeFlag.set(true)
    isPaused.set(false)
  }

  private fun stopProjection() {
    activeFlag.set(false)
    isPaused.set(false)
    runCatching { virtualDisplay?.release() }
    virtualDisplay = null
    runCatching { imageReader?.close() }
    imageReader = null
    runCatching { mediaProjection?.stop() }
    mediaProjection = null
    runCatching { captureThread?.quitSafely() }
    captureThread = null
  }

  override fun onDestroy() {
    stopProjection()
    scope.cancel()
    super.onDestroy()
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = getSystemService(NotificationManager::class.java)
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "مشاركة شاشة ORBIT", NotificationManager.IMPORTANCE_HIGH)
      )
    }
  }

  private fun updateNotification(text: String) {
    val nm = getSystemService(NotificationManager::class.java)
    nm.notify(NOTIF_ID, buildNotification(text))
  }

  private fun buildNotification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
    .setSmallIcon(android.R.drawable.ic_menu_view)
    .setContentTitle("ORBIT NODE — مشاركة الشاشة")
    .setContentText(text)
    .setOngoing(true)
    .setContentIntent(
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE
      )
    )
    .addAction(
      android.R.drawable.ic_media_pause,
      "إيقاف المشاركة",
      PendingIntent.getService(
        this,
        1,
        Intent(this, OrbitScreenShareService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE
      )
    )
    .build()

  companion object {
    const val CHANNEL_ID = "orbit_screen_share_channel"
    const val NOTIF_ID = 4102
    const val ACTION_STOP = "com.orbitcontrol.node.STOP_SCREEN_SHARE"
    const val ACTION_PAUSE = "com.orbitcontrol.node.PAUSE_SCREEN_SHARE"
    const val ACTION_RESUME = "com.orbitcontrol.node.RESUME_SCREEN_SHARE"
    const val EXTRA_RESULT_CODE = "result_code"
    const val EXTRA_DATA_INTENT = "data_intent"
    const val EXTRA_SESSION_ID = "session_id"
    const val EXTRA_MASTER_DEVICE_ID = "master_device_id"

    private val activeFlag = AtomicBoolean(false)
    val isPaused = AtomicBoolean(false)

    @Volatile
    var currentPreset: StreamQualityPreset = StreamQualityPreset.BALANCED_540P

    @Volatile
    var currentSessionId: String = ""

    @Volatile
    var targetMasterDeviceId: String = ""

    fun isProjectionActive(): Boolean = activeFlag.get()
  }
}
