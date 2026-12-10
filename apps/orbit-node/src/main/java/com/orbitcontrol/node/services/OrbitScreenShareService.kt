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
import com.orbitcontrol.node.MainActivity
import com.orbitcontrol.shared.models.RealtimeEnvelope
import com.orbitcontrol.shared.models.ScreenFramePayload
import com.orbitcontrol.shared.models.SignalType
import com.orbitcontrol.shared.models.StreamQualityPreset
import com.orbitcontrol.shared.network.OrbitJson
import com.orbitcontrol.shared.security.CommandSigner
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class OrbitScreenShareService : Service() {

  private var mediaProjection: MediaProjection? = null
  private var virtualDisplay: VirtualDisplay? = null
  private var imageReader: ImageReader? = null
  private var captureThread: HandlerThread? = null
  private var captureHandler: Handler? = null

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
        updateNotification("مشاركة الشاشة نشطة — اضغط إيقاف للإنهاء")
        return START_STICKY
      }
    }

    ensureChannel()
    val notification = buildNotification("مشاركة الشاشة نشطة — مرئية للمالك")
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
    val width = preset.maxWidth
    val height = (width * aspect).toInt().coerceAtLeast(320)

    captureThread = HandlerThread("OrbitScreenCapture").apply { start() }
    captureHandler = Handler(captureThread!!.looper)

    imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    imageReader?.setOnImageAvailableListener({ reader ->
      if (isPaused.get()) {
        reader.acquireLatestImage()?.close()
        return@setOnImageAvailableListener
      }
      val minIntervalMs = (1000L / currentPreset.targetFps.coerceAtLeast(1))
      val now = System.currentTimeMillis()
      if (now - lastFrameSentMs < minIntervalMs) {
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
        cropped.compress(Bitmap.CompressFormat.JPEG, currentPreset.jpegQuality, baos)
        cropped.recycle()

        lastFrameSentMs = now
        val payload = ScreenFramePayload(
          sessionId = currentSessionId,
          sequence = sequence.incrementAndGet(),
          width = width,
          height = height,
          rotationDegrees = 0,
          format = "JPEG_BASE64",
          dataBase64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP),
          capturedAtEpochMs = now
        )
        OrbitNodeRuntime.realtimeClient.sendEnvelope(
          RealtimeEnvelope(
            id = UUID.randomUUID().toString(),
            type = SignalType.SCREEN_FRAME,
            sessionId = currentSessionId,
            fromDeviceId = OrbitNodeRuntime.deviceId,
            toDeviceId = targetMasterDeviceId.ifBlank { null },
            timestampMs = now,
            nonce = CommandSigner.generateNonce(),
            payloadJson = OrbitJson.encodeToString(payload)
          )
        )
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
