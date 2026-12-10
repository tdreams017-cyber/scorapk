package com.orbitcontrol.node.engine

import android.Manifest
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.orbitcontrol.node.services.OrbitAccessibilityService
import com.orbitcontrol.node.services.OrbitDeviceAdminReceiver
import com.orbitcontrol.shared.models.PermissionCategory
import com.orbitcontrol.shared.models.PermissionKey
import com.orbitcontrol.shared.models.PermissionStatusRecord

class PermissionManagementEngine(private val context: Context) {

  fun inspectAllPermissions(): List<PermissionStatusRecord> {
    val sdk = Build.VERSION.SDK_INT
    val pm = context.packageManager
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    val adminComp = ComponentName(context, OrbitDeviceAdminReceiver::class.java)

    val list = mutableListOf<PermissionStatusRecord>()

    // A. NORMAL & RUNTIME PERMISSIONS
    list += PermissionStatusRecord(
      key = PermissionKey.INTERNET,
      category = PermissionCategory.NORMAL,
      title = "Internet & Encrypted Relay",
      reason = "Connects ORBIT NODE to the unified ORBIT CONTROL backend via TLS & WebSocket.",
      isGranted = isPermGranted(Manifest.permission.INTERNET),
      isSupportedOnDevice = true,
      grantMethod = "Automatically granted at install.",
      revokeMethod = "Disable network access in Android System App Info.",
      dependentFeatures = listOf("Realtime Gateway", "WebRTC Signaling", "File Transfer")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.POST_NOTIFICATIONS,
      category = PermissionCategory.NORMAL,
      title = "Session Notifications",
      reason = "Displays persistent visibility indicators whenever remote viewing or control is active.",
      isGranted = if (sdk >= 33) isPermGranted(Manifest.permission.POST_NOTIFICATIONS)
      else NotificationManagerCompat.from(context).areNotificationsEnabled(),
      isSupportedOnDevice = true,
      grantMethod = if (sdk >= 33) "Runtime prompt inside ORBIT NODE." else "Enabled via App Info -> Notifications.",
      revokeMethod = "System Settings -> Apps -> ORBIT NODE -> Notifications.",
      dependentFeatures = listOf("Active Session Banner", "Pairing Alerts"),
      minAndroidApi = 33
    )

    list += PermissionStatusRecord(
      key = PermissionKey.CAMERA,
      category = PermissionCategory.NORMAL,
      title = "Camera Sharing & QR Scanner",
      reason = "Scans Master pairing QR codes and streams front/rear camera only during explicit sessions.",
      isGranted = isPermGranted(Manifest.permission.CAMERA),
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
      grantMethod = "Runtime prompt when scanning QR or starting camera share.",
      revokeMethod = "System Settings -> Apps -> ORBIT NODE -> Permissions -> Camera.",
      dependentFeatures = listOf("QR Code Pairing", "Front/Rear Camera Share")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.RECORD_AUDIO,
      category = PermissionCategory.NORMAL,
      title = "Microphone Audio Sharing",
      reason = "Streams audio only when owner explicitly initiates an announced audio/camera session.",
      isGranted = isPermGranted(Manifest.permission.RECORD_AUDIO),
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE),
      grantMethod = "Runtime prompt when enabling microphone share.",
      revokeMethod = "System Settings -> Apps -> ORBIT NODE -> Permissions -> Microphone.",
      dependentFeatures = listOf("Microphone Stream", "Voice Session")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.ACCESS_COARSE_LOCATION,
      category = PermissionCategory.NORMAL,
      title = "Coarse Location Telemetry",
      reason = "Reports approximate device location status when requested for lost-device diagnostics.",
      isGranted = isPermGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_LOCATION),
      grantMethod = "Runtime prompt inside Permission Setup.",
      revokeMethod = "System Settings -> Apps -> ORBIT NODE -> Permissions -> Location.",
      dependentFeatures = listOf("Location Telemetry")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.BLUETOOTH_CONNECT,
      category = PermissionCategory.NORMAL,
      title = "Bluetooth Status Inspection",
      reason = "Reads Bluetooth adapter status on Android 12+ for device telemetry.",
      isGranted = if (sdk >= 31) isPermGranted(Manifest.permission.BLUETOOTH_CONNECT) else true,
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH),
      grantMethod = "Runtime prompt on Android 12+.",
      revokeMethod = "System Settings -> Apps -> ORBIT NODE -> Permissions -> Nearby devices.",
      dependentFeatures = listOf("Bluetooth Telemetry"),
      minAndroidApi = 31
    )

    // B. SPECIAL SYSTEM PERMISSIONS
    list += PermissionStatusRecord(
      key = PermissionKey.ACCESSIBILITY_SERVICE,
      category = PermissionCategory.SPECIAL,
      title = "Accessibility Assist Service",
      reason = "Performs owner-authorized remote taps, swipes, scrolls, text input, and Home/Back navigation.",
      isGranted = OrbitAccessibilityService.isRunning(context),
      isSupportedOnDevice = true,
      grantMethod = "System Settings -> Accessibility -> ORBIT NODE Assist -> Enable.",
      revokeMethod = "Disable ORBIT NODE Assist in Accessibility settings.",
      dependentFeatures = listOf("Remote Touch", "Swipe/Scroll", "Text Input", "Back/Home/Recents")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.MEDIA_PROJECTION,
      category = PermissionCategory.SPECIAL,
      title = "MediaProjection Screen Capture",
      reason = "Captures live screen pixels after explicit OS consent dialog per Android 14+ rules.",
      isGranted = com.orbitcontrol.node.services.OrbitScreenShareService.isProjectionActive(),
      isSupportedOnDevice = true,
      grantMethod = "Interactive system consent dialog triggered at Screen Share start.",
      revokeMethod = "Tap STOP in notification shade or Active Session screen.",
      dependentFeatures = listOf("Live Screen Viewing", "WebRTC Video Track")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.NOTIFICATION_LISTENER,
      category = PermissionCategory.SPECIAL,
      title = "Notification Listener",
      reason = "Mirrors non-sensitive alert summaries to ORBIT MASTER when consented.",
      isGranted = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName),
      isSupportedOnDevice = true,
      grantMethod = "System Settings -> Notification Access -> Enable ORBIT NODE.",
      revokeMethod = "Disable ORBIT NODE in Notification Access settings.",
      dependentFeatures = listOf("Remote Notification Mirror")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.USAGE_ACCESS,
      category = PermissionCategory.SPECIAL,
      title = "App Usage Stats Access",
      reason = "Reads foreground app state and usage metrics for diagnostics.",
      isGranted = hasUsageStatsPermission(),
      isSupportedOnDevice = true,
      grantMethod = "System Settings -> Usage Access -> Permit ORBIT NODE.",
      revokeMethod = "Revoke Usage Access in System Settings.",
      dependentFeatures = listOf("App Diagnostics", "Foreground App Indicator")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.MODIFY_SYSTEM_SETTINGS,
      category = PermissionCategory.SPECIAL,
      title = "Modify System Settings (Brightness)",
      reason = "Adjusts screen brightness remotely within Android's allowed bounds.",
      isGranted = Settings.System.canWrite(context),
      isSupportedOnDevice = true,
      grantMethod = "System Settings -> Modify system settings -> Allow ORBIT NODE.",
      revokeMethod = "Toggle off Modify system settings for ORBIT NODE.",
      dependentFeatures = listOf("Remote Brightness Control")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.DISPLAY_OVER_OTHER_APPS,
      category = PermissionCategory.SPECIAL,
      title = "Display Over Other Apps",
      reason = "Shows the transparent active-session border badge so the device owner always sees control status.",
      isGranted = Settings.canDrawOverlays(context),
      isSupportedOnDevice = true,
      grantMethod = "System Settings -> Display over other apps -> Allow ORBIT NODE.",
      revokeMethod = "Disable Display over other apps in App Info.",
      dependentFeatures = listOf("Floating Session Indicator")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.IGNORE_BATTERY_OPTIMIZATION,
      category = PermissionCategory.SPECIAL,
      title = "Unrestricted Background Standby",
      reason = "Prevents aggressive OEM Doze kills (Samsung OneUI / Xiaomi MIUI) while standby is active.",
      isGranted = isIgnoringBatteryOptimizations(),
      isSupportedOnDevice = true,
      grantMethod = "System Battery Optimization prompt -> Allow Unrestricted.",
      revokeMethod = "System Settings -> Apps -> ORBIT NODE -> Battery -> Optimized.",
      dependentFeatures = listOf("Persistent Standby", "Reliable Reconnect")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.STORAGE_SAF,
      category = PermissionCategory.SPECIAL,
      title = "Storage Access Framework (SAF) Folder",
      reason = "Browses and transfers files strictly inside the user-selected shared directory.",
      isGranted = context.contentResolver.persistedUriPermissions.isNotEmpty(),
      isSupportedOnDevice = true,
      grantMethod = "Pick a folder via Storage Access Framework inside ORBIT NODE Settings.",
      revokeMethod = "Clear persisted SAF folder grant in ORBIT NODE Settings.",
      dependentFeatures = listOf("Remote File Browser", "Resumable File Transfer")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.ALL_FILES_ACCESS,
      category = PermissionCategory.SPECIAL,
      title = "All Files Access (Optional Qualified)",
      reason = "Optional Android 11+ general storage access only if user explicitly opts in via system settings.",
      isGranted = if (sdk >= Build.VERSION_CODES.R) runCatching { Environment.isExternalStorageManager() }.getOrDefault(false) else true,
      isSupportedOnDevice = sdk >= Build.VERSION_CODES.R,
      grantMethod = "System Settings -> All files access -> Allow ORBIT NODE.",
      revokeMethod = "Revoke All files access in System Settings.",
      dependentFeatures = listOf("Full Shared Storage Browse"),
      minAndroidApi = Build.VERSION_CODES.R
    )

    // C. ENTERPRISE / DEVICE MANAGEMENT
    val isAdmin = dpm?.isAdminActive(adminComp) == true
    val isOwner = dpm?.isDeviceOwnerApp(context.packageName) == true

    list += PermissionStatusRecord(
      key = PermissionKey.DEVICE_ADMIN,
      category = PermissionCategory.ENTERPRISE,
      title = "Device Administrator",
      reason = "Enables remote lock, password policy minimum length, and camera restriction after user activation.",
      isGranted = isAdmin,
      isSupportedOnDevice = true,
      grantMethod = "System Device Admin activation screen.",
      revokeMethod = "System Settings -> Security -> Device admin apps -> Deactivate ORBIT NODE.",
      dependentFeatures = listOf("Remote Device Lock", "Password Policy", "Camera Restriction")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.DEVICE_OWNER,
      category = PermissionCategory.ENTERPRISE,
      title = "Android Enterprise Device Owner (DPC)",
      reason = "Provides full managed Kiosk mode, managed app hide/block, update policy, and enterprise wipe.",
      isGranted = isOwner,
      isSupportedOnDevice = true,
      grantMethod = "Provision via QR enrollment on factory-reset device or ADB: dpm set-device-owner com.orbitcontrol.node/.services.OrbitDeviceAdminReceiver",
      revokeMethod = "Clear Device Owner via enterprise DPC release or factory reset.",
      dependentFeatures = listOf("Kiosk LockTask", "Managed App Policies", "System Update Policy", "Enterprise Wipe")
    )

    return list
  }

  fun buildGrantIntent(key: PermissionKey): Intent? {
    val pkgUri = Uri.parse("package:${context.packageName}")
    return when (key) {
      PermissionKey.ACCESSIBILITY_SERVICE -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
      PermissionKey.NOTIFICATION_LISTENER -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
      PermissionKey.USAGE_ACCESS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
      PermissionKey.MODIFY_SYSTEM_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkgUri)
      PermissionKey.DISPLAY_OVER_OTHER_APPS -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
      PermissionKey.IGNORE_BATTERY_OPTIMIZATION -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
      PermissionKey.ALL_FILES_ACCESS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
      } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
      }
      PermissionKey.DEVICE_ADMIN -> Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(context, OrbitDeviceAdminReceiver::class.java))
        putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Authorize ORBIT NODE to enforce owner-approved security policies.")
      }
      else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }

  private fun isPermGranted(permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

  private fun isIgnoringBatteryOptimizations(): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return pm.isIgnoringBatteryOptimizations(context.packageName)
  }

  private fun hasUsageStatsPermission(): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
    } else {
      @Suppress("DEPRECATION")
      appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
    }
    return mode == AppOpsManager.MODE_ALLOWED
  }
}
