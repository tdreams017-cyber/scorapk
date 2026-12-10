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
      error("تطبيق ORBIT NODE ليس مسؤول جهاز ولا مالك جهاز. فعّل مسؤول الجهاز أو هيّئه كمالك جهاز أولاً.")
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
    if (isOwner) "تم تطبيق سياسة مالك الجهاز الكاملة" else "تم تطبيق سياسة مسؤول الجهاز (سياسات DPC تتطلب مالك الجهاز)"
  }

  fun lockDeviceNow(): Result<Unit> = runCatching {
    val mgr = dpm ?: error("DevicePolicyManager غير متاح")
    if (!mgr.isAdminActive(adminComp)) error("مسؤول الجهاز غير مفعّل")
    mgr.lockNow()
  }

  fun wipeDeviceWithExplicitConfirmation(confirmed: Boolean): Result<Unit> = runCatching {
    require(confirmed) { "مطلوب تأكيد صريح قبل تنفيذ المسح" }
    val mgr = dpm ?: error("DevicePolicyManager غير متاح")
    if (!mgr.isAdminActive(adminComp)) error("مسؤول الجهاز غير مفعّل")
    @Suppress("DEPRECATION")
    mgr.wipeData(0)
  }

  fun provisioningGuide(): String = """
    تهيئة مالك الجهاز المؤسسي (Android Enterprise Device Owner):
    1. تأكد من عدم وجود حسابات مستخدمين على الهاتف المستهدف (أو بعد إعادة ضبط المصنع).
    2. ثبّت ملف ORBIT NODE APK على الهاتف المستهدف.
    3. نفّذ عبر تصحيح أخطاء USB:
       adb shell dpm set-device-owner com.orbitcontrol.node/.services.OrbitDeviceAdminReceiver
    4. أو سجّل الجهاز عبر Android Enterprise QR Provisioning أثناء الإعداد الأولي.
  """.trimIndent()
}
