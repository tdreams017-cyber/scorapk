package com.orbitcontrol.node.engine

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.orbitcontrol.node.services.OrbitAccessibilityService
import com.orbitcontrol.node.services.OrbitDeviceAdminReceiver
import com.orbitcontrol.node.services.OrbitScreenShareService
import com.orbitcontrol.shared.models.CapabilityKey
import com.orbitcontrol.shared.models.DeviceCapability

class CapabilityDetectionEngine(private val context: Context) {

  fun detectCapabilities(): List<DeviceCapability> {
    val pm = context.packageManager
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    val adminComp = ComponentName(context, OrbitDeviceAdminReceiver::class.java)

    val accessibilityActive = OrbitAccessibilityService.isRunning(context)
    val projectionActive = OrbitScreenShareService.isProjectionActive()
    val hasSafTree = context.contentResolver.persistedUriPermissions.isNotEmpty()
    val hasFrontCam = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
    val hasBackCam = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    val hasMic = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
    val canWriteSettings = Settings.System.canWrite(context)
    val isAdmin = dpm?.isAdminActive(adminComp) == true
    val isOwner = dpm?.isDeviceOwnerApp(context.packageName) == true
    val notifListener = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    return listOf(
      DeviceCapability(
        key = CapabilityKey.SCREEN_STREAMING,
        label = "Live Screen Streaming",
        supported = true,
        enabledNow = projectionActive,
        reasonIfUnavailable = if (!projectionActive) "Start Screen Share on ORBIT NODE to grant MediaProjection consent." else null
      ),
      DeviceCapability(
        key = CapabilityKey.REMOTE_GESTURE_TOUCH,
        label = "Remote Tap, Swipe & Scroll",
        supported = true,
        enabledNow = accessibilityActive,
        reasonIfUnavailable = if (!accessibilityActive) "Enable ORBIT NODE Assist in Accessibility Settings." else null
      ),
      DeviceCapability(
        key = CapabilityKey.REMOTE_TEXT_INPUT,
        label = "Remote Text Injection",
        supported = true,
        enabledNow = accessibilityActive,
        reasonIfUnavailable = if (!accessibilityActive) "Requires Accessibility Assist Service." else null
      ),
      DeviceCapability(
        key = CapabilityKey.GLOBAL_NAVIGATION,
        label = "Back / Home / Recents Navigation",
        supported = true,
        enabledNow = accessibilityActive,
        reasonIfUnavailable = if (!accessibilityActive) "Requires Accessibility Assist Service." else null
      ),
      DeviceCapability(
        key = CapabilityKey.APP_LAUNCH,
        label = "Remote App Launch",
        supported = true,
        enabledNow = true
      ),
      DeviceCapability(
        key = CapabilityKey.APP_INVENTORY,
        label = "Installed Launcher App Inventory",
        supported = true,
        enabledNow = true
      ),
      DeviceCapability(
        key = CapabilityKey.SAF_FILE_ACCESS,
        label = "Authorized Folder File Manager",
        supported = true,
        enabledNow = hasSafTree,
        reasonIfUnavailable = if (!hasSafTree) "Authorize a shared folder via SAF in ORBIT NODE Settings." else null
      ),
      DeviceCapability(
        key = CapabilityKey.CAMERA_FRONT,
        label = "Front Camera Share",
        supported = hasFrontCam,
        enabledNow = hasFrontCam,
        reasonIfUnavailable = if (!hasFrontCam) "Device has no front camera hardware." else null
      ),
      DeviceCapability(
        key = CapabilityKey.CAMERA_BACK,
        label = "Rear Camera Share",
        supported = hasBackCam,
        enabledNow = hasBackCam,
        reasonIfUnavailable = if (!hasBackCam) "Device has no rear camera hardware." else null
      ),
      DeviceCapability(
        key = CapabilityKey.MICROPHONE_STREAM,
        label = "Microphone Audio Share",
        supported = hasMic,
        enabledNow = hasMic,
        reasonIfUnavailable = if (!hasMic) "Device has no microphone hardware." else null
      ),
      DeviceCapability(
        key = CapabilityKey.VOLUME_CONTROL,
        label = "Media Volume Control",
        supported = true,
        enabledNow = true
      ),
      DeviceCapability(
        key = CapabilityKey.BRIGHTNESS_CONTROL,
        label = "Screen Brightness Control",
        supported = true,
        enabledNow = canWriteSettings,
        reasonIfUnavailable = if (!canWriteSettings) "Grant Modify System Settings permission." else null
      ),
      DeviceCapability(
        key = CapabilityKey.NOTIFICATION_MIRROR,
        label = "Notification Mirroring",
        supported = true,
        enabledNow = notifListener,
        reasonIfUnavailable = if (!notifListener) "Enable Notification Listener access." else null
      ),
      DeviceCapability(
        key = CapabilityKey.REMOTE_LOCK,
        label = "Remote Screen Lock",
        supported = true,
        enabledNow = isAdmin || isOwner,
        reasonIfUnavailable = if (!isAdmin && !isOwner) "Activate Device Admin or Device Owner." else null
      ),
      DeviceCapability(
        key = CapabilityKey.DEVICE_OWNER_POLICIES,
        label = "Enterprise Device Owner Policies",
        supported = true,
        enabledNow = isOwner,
        reasonIfUnavailable = if (!isOwner) "Requires Android Enterprise Device Owner provisioning." else null
      ),
      DeviceCapability(
        key = CapabilityKey.KIOSK_LOCK_TASK,
        label = "Kiosk LockTask Mode",
        supported = true,
        enabledNow = isOwner,
        reasonIfUnavailable = if (!isOwner) "Requires Device Owner." else null
      ),
      DeviceCapability(
        key = CapabilityKey.FACTORY_RESET_ADMIN,
        label = "Enterprise Remote Wipe",
        supported = true,
        enabledNow = isAdmin || isOwner,
        reasonIfUnavailable = if (!isAdmin && !isOwner) "Requires Device Admin or Device Owner." else null
      )
    )
  }
}
