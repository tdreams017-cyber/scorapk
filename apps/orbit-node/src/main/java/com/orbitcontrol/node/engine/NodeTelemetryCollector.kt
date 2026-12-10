package com.orbitcontrol.node.engine

import android.app.ActivityManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.Settings
import com.orbitcontrol.shared.models.DeviceTelemetry
import com.orbitcontrol.shared.models.FileMediaKind
import com.orbitcontrol.shared.models.InstalledAppRecord
import com.orbitcontrol.shared.models.RemoteFileItem
import java.io.File

class NodeTelemetryCollector(private val context: Context) {

  fun collectTelemetry(): DeviceTelemetry {
    val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 85
    val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

    val stat = StatFs(Environment.getDataDirectory().path)
    val totalStorage = stat.totalBytes
    val freeStorage = stat.availableBytes
    val usedStorage = (totalStorage - freeStorage).coerceAtLeast(0L)

    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)
    val totalRamMb = memInfo.totalMem / (1024L * 1024L)
    val usedRamMb = ((memInfo.totalMem - memInfo.availMem).coerceAtLeast(0L)) / (1024L * 1024L)

    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
    val wifiOn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    val cellOn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
    val networkType = when {
      wifiOn -> "Wi-Fi"
      cellOn -> "بيانات الجوال"
      else -> "غير متصل"
    }

    val btAdapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    val btEnabled = runCatching { btAdapter?.isEnabled == true }.getOrDefault(false)

    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    val gpsEnabled = runCatching { lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true }.getOrDefault(false)

    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    val maxVol = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
    val curVol = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 7
    val volPct = (curVol * 100) / maxVol

    val rawBright = runCatching {
      Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrDefault(140)
    val brightPct = ((rawBright * 100) / 255).coerceIn(0, 100)

    val dm = context.resources.displayMetrics
    return DeviceTelemetry(
      batteryPercent = pct,
      isCharging = isCharging,
      storageUsedBytes = usedStorage,
      storageTotalBytes = totalStorage,
      ramUsedMb = usedRamMb,
      ramTotalMb = totalRamMb,
      networkType = networkType,
      wifiEnabled = wifiOn,
      bluetoothEnabled = btEnabled,
      gpsEnabled = gpsEnabled,
      volumeLevelPercent = volPct,
      brightnessPercent = brightPct,
      screenWidthPx = dm.widthPixels,
      screenHeightPx = dm.heightPixels
    )
  }

  fun setMediaVolumePercent(percent: Int): Int {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return -1
    val clamped = percent.coerceIn(0, 100)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val target = (max * clamped) / 100
    audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    return clamped
  }

  fun setBrightnessPercent(percent: Int): Boolean {
    if (!Settings.System.canWrite(context)) return false
    val clamped = percent.coerceIn(5, 100)
    val value = (clamped * 255) / 100
    Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
    Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
    return true
  }

  fun listLaunchableApps(): List<InstalledAppRecord> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
      @Suppress("DEPRECATION")
      pm.queryIntentActivities(intent, 0)
    }

    val seen = HashSet<String>()
    return activities.mapNotNull { ri ->
      val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
      if (!seen.add(pkg)) return@mapNotNull null
      val pkgInfo = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
      val appInfo = pkgInfo?.applicationInfo
      val isSystem = (appInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0
      val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pkgInfo?.longVersionCode ?: 1L
      } else {
        @Suppress("DEPRECATION")
        pkgInfo?.versionCode?.toLong() ?: 1L
      }
      InstalledAppRecord(
        packageName = pkg,
        appName = ri.loadLabel(pm).toString(),
        versionName = pkgInfo?.versionName ?: "1.0",
        versionCode = vCode,
        isSystemApp = isSystem,
        canLaunch = pm.getLaunchIntentForPackage(pkg) != null,
        firstInstallEpochMs = pkgInfo?.firstInstallTime ?: 0L
      )
    }.sortedBy { it.appName.lowercase() }
  }

  fun listAuthorizedFiles(): List<RemoteFileItem> {
    val persisted = context.contentResolver.persistedUriPermissions.firstOrNull()
    if (persisted != null) {
      return listSafTree(persisted.uri)
    }
    // Fallback to ORBIT NODE's own scoped app files workspace so File Manager always has a real local directory
    val workspaceDir = File(context.filesDir, "orbit_shared").apply { mkdirs() }
    return (workspaceDir.listFiles()?.toList() ?: emptyList()).map { file ->
      val mime = guessMime(file.name)
      RemoteFileItem(
        id = file.absolutePath,
        name = file.name,
        pathOrUri = file.absolutePath,
        isDirectory = file.isDirectory,
        sizeBytes = if (file.isDirectory) 0L else file.length(),
        mimeType = mime,
        kind = if (file.isDirectory) FileMediaKind.DIRECTORY else kindFromMime(mime),
        lastModifiedEpochMs = file.lastModified()
      )
    }.sortedWith(compareBy<RemoteFileItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
  }

  private fun listSafTree(treeUri: Uri): List<RemoteFileItem> {
    val results = mutableListOf<RemoteFileItem>()
    val docId = DocumentsContract.getTreeDocumentId(treeUri)
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
    val projection = arrayOf(
      DocumentsContract.Document.COLUMN_DOCUMENT_ID,
      DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      DocumentsContract.Document.COLUMN_MIME_TYPE,
      DocumentsContract.Document.COLUMN_SIZE,
      DocumentsContract.Document.COLUMN_LAST_MODIFIED
    )
    runCatching {
      context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
        while (cursor.moveToNext()) {
          val childId = cursor.getString(0)
          val name = cursor.getString(1) ?: childId
          val mime = cursor.getString(2) ?: "application/octet-stream"
          val size = cursor.getLong(3)
          val modified = cursor.getLong(4)
          val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
          val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId).toString()
          results += RemoteFileItem(
            id = childId,
            name = name,
            pathOrUri = docUri,
            isDirectory = isDir,
            sizeBytes = size,
            mimeType = mime,
            kind = if (isDir) FileMediaKind.DIRECTORY else kindFromMime(mime),
            lastModifiedEpochMs = modified
          )
        }
      }
    }
    return results.sortedWith(compareBy<RemoteFileItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
  }

  private fun guessMime(name: String): String {
    val lower = name.lowercase()
    return when {
      lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
      lower.endsWith(".png") -> "image/png"
      lower.endsWith(".mp4") -> "video/mp4"
      lower.endsWith(".pdf") -> "application/pdf"
      lower.endsWith(".txt") -> "text/plain"
      lower.endsWith(".zip") -> "application/zip"
      else -> "application/octet-stream"
    }
  }

  private fun kindFromMime(mime: String): FileMediaKind = when {
    mime.startsWith("image/") -> FileMediaKind.IMAGE
    mime.startsWith("video/") -> FileMediaKind.VIDEO
    mime.startsWith("audio/") -> FileMediaKind.AUDIO
    mime.contains("pdf") || mime.startsWith("text/") -> FileMediaKind.DOCUMENT
    mime.contains("zip") -> FileMediaKind.ARCHIVE
    else -> FileMediaKind.OTHER
  }
}
