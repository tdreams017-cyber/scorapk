package com.orbitcontrol.node.engine

import android.app.admin.DevicePolicyManager
import android.app.admin.SystemUpdatePolicy
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.orbitcontrol.node.services.OrbitDeviceAdminReceiver
import com.orbitcontrol.shared.models.DevicePolicyConfig

class DeviceOwnerPolicyEngine(private val context: Context) {
  private val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
  private val adminComp = ComponentName(context, OrbitDeviceAdminReceiver::class.java)

  fun currentPolicyStatus(): DevicePolicyConfig {
    val isAdmin = dpm?.isAdminActive(adminComp) == true
    val isOwner = dpm?.isDeviceOwnerApp(context.packageName) == true
    return DevicePolicyConfig(
      deviceId = "",
      isDeviceOwnerActive = isOwner,
      isDeviceAdminActive = isAdmin,
      passwordMinLength = if (isAdmin) runCatching {
        @Suppress("DEPRECATION")
        dpm?.getPasswordMinimumLength(adminComp) ?: 6
      }.getOrDefault(6) else 6,
      cameraDisabled = if (isAdmin) runCatching { dpm?.getCameraDisabled(adminComp) == true }.getOrDefault(false) else false,
      screenCaptureDisabled = if (isOwner) runCatching { dpm?.getScreenCaptureDisabled(adminComp) == true }.getOrDefault(false) else false,
      updatedAtEpochMs = System.currentTimeMillis()
    )
  }

  fun applyPolicy(policy: DevicePolicyConfig): Result<String> = runCatching {
    val mgr = dpm ?: error("DevicePolicyManager unavailable")
    val isAdmin = mgr.isAdminActive(adminComp)
    val isOwner = mgr.isDeviceOwnerApp(context.packageName)
    if (!isAdmin && !isOwner) {
      error("ORBIT NODE is neither Device Admin nor Device Owner. Activate Device Admin or provision Device Owner first.")
    }

    @Suppress("DEPRECATION")
    mgr.setPasswordMinimumLength(adminComp, policy.passwordMinLength.coerceIn(4, 16))
    mgr.setCameraDisabled(adminComp, policy.cameraDisabled)

    if (isOwner) {
      mgr.setScreenCaptureDisabled(adminComp, policy.screenCaptureDisabled)
      if (policy.kioskModeEnabled && policy.kioskPackageName.isNotBlank()) {
        mgr.setLockTaskPackages(adminComp, arrayOf(policy.kioskPackageName, context.packageName))
      } else {
        mgr.setLockTaskPackages(adminComp, emptyArray())
      }
      policy.disallowedPackages.forEach { pkg ->
        runCatching { mgr.setApplicationHidden(adminComp, pkg, true) }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val updatePolicy = when (policy.autoUpdatePolicy) {
          "AUTOMATIC" -> SystemUpdatePolicy.createAutomaticInstallPolicy()
          "POSTPONED" -> SystemUpdatePolicy.createPostponeInstallPolicy()
          else -> null
        }
        mgr.setSystemUpdatePolicy(adminComp, updatePolicy)
      }
    }
    if (isOwner) "Applied full Device Owner policy" else "Applied Device Admin policy (DPC policies require Device Owner)"
  }

  fun lockDeviceNow(): Result<Unit> = runCatching {
    val mgr = dpm ?: error("DevicePolicyManager unavailable")
    if (!mgr.isAdminActive(adminComp)) error("Device Admin is not active")
    mgr.lockNow()
  }

  fun wipeDeviceWithExplicitConfirmation(confirmed: Boolean): Result<Unit> = runCatching {
    require(confirmed) { "Explicit confirmation required before wipeData()" }
    val mgr = dpm ?: error("DevicePolicyManager unavailable")
    if (!mgr.isAdminActive(adminComp)) error("Device Admin is not active")
    @Suppress("DEPRECATION")
    mgr.wipeData(0)
  }

  fun provisioningGuide(): String = """
    Android Enterprise Device Owner Provisioning:
    1. Ensure no user accounts exist on the target phone (or factory reset first).
    2. Install ORBIT NODE APK onto the target phone.
    3. Run over USB debugging:
       adb shell dpm set-device-owner com.orbitcontrol.node/.services.OrbitDeviceAdminReceiver
    4. Or enroll via Android Enterprise QR Provisioning during initial device setup.
  """.trimIndent()
}
