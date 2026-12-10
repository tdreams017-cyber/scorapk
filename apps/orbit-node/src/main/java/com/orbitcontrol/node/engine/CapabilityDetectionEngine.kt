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
        label = "البث المباشر للشاشة",
        supported = true,
        enabledNow = projectionActive,
        reasonIfUnavailable = if (!projectionActive) "ابدأ مشاركة الشاشة على ORBIT NODE للموافقة على MediaProjection." else null
      ),
      DeviceCapability(
        key = CapabilityKey.REMOTE_GESTURE_TOUCH,
        label = "النقر والسحب والتمرير عن بُعد",
        supported = true,
        enabledNow = accessibilityActive,
        reasonIfUnavailable = if (!accessibilityActive) "فعّل خدمة ORBIT NODE Assist من إعدادات إمكانية الوصول." else null
      ),
      DeviceCapability(
        key = CapabilityKey.REMOTE_TEXT_INPUT,
        label = "إدخال النصوص عن بُعد",
        supported = true,
        enabledNow = accessibilityActive,
        reasonIfUnavailable = if (!accessibilityActive) "يتطلب تفعيل خدمة إمكانية الوصول." else null
      ),
      DeviceCapability(
        key = CapabilityKey.GLOBAL_NAVIGATION,
        label = "تنقل النظام (رجوع / الرئيسية / الأخيرة)",
        supported = true,
        enabledNow = accessibilityActive,
        reasonIfUnavailable = if (!accessibilityActive) "يتطلب تفعيل خدمة إمكانية الوصول." else null
      ),
      DeviceCapability(
        key = CapabilityKey.APP_LAUNCH,
        label = "تشغيل التطبيقات عن بُعد",
        supported = true,
        enabledNow = true
      ),
      DeviceCapability(
        key = CapabilityKey.APP_INVENTORY,
        label = "جرد التطبيقات المثبتة",
        supported = true,
        enabledNow = true
      ),
      DeviceCapability(
        key = CapabilityKey.SAF_FILE_ACCESS,
        label = "إدارة ملفات المجلد المصرح به",
        supported = true,
        enabledNow = hasSafTree,
        reasonIfUnavailable = if (!hasSafTree) "صرّح بمجلد مشترك عبر SAF في إعدادات ORBIT NODE." else null
      ),
      DeviceCapability(
        key = CapabilityKey.CAMERA_FRONT,
        label = "مشاركة الكاميرا الأمامية",
        supported = hasFrontCam,
        enabledNow = hasFrontCam,
        reasonIfUnavailable = if (!hasFrontCam) "الجهاز لا يحتوي على كاميرا أمامية." else null
      ),
      DeviceCapability(
        key = CapabilityKey.CAMERA_BACK,
        label = "مشاركة الكاميرا الخلفية",
        supported = hasBackCam,
        enabledNow = hasBackCam,
        reasonIfUnavailable = if (!hasBackCam) "الجهاز لا يحتوي على كاميرا خلفية." else null
      ),
      DeviceCapability(
        key = CapabilityKey.MICROPHONE_STREAM,
        label = "مشاركة صوت المايكروفون",
        supported = hasMic,
        enabledNow = hasMic,
        reasonIfUnavailable = if (!hasMic) "الجهاز لا يحتوي على مايكروفون." else null
      ),
      DeviceCapability(
        key = CapabilityKey.VOLUME_CONTROL,
        label = "التحكم بمستوى الصوت",
        supported = true,
        enabledNow = true
      ),
      DeviceCapability(
        key = CapabilityKey.BRIGHTNESS_CONTROL,
        label = "التحكم بسطوع الشاشة",
        supported = true,
        enabledNow = canWriteSettings,
        reasonIfUnavailable = if (!canWriteSettings) "امنح إذن تعديل إعدادات النظام." else null
      ),
      DeviceCapability(
        key = CapabilityKey.NOTIFICATION_MIRROR,
        label = "عكس الإشعارات",
        supported = true,
        enabledNow = notifListener,
        reasonIfUnavailable = if (!notifListener) "فعّل صلاحية الوصول للإشعارات." else null
      ),
      DeviceCapability(
        key = CapabilityKey.REMOTE_LOCK,
        label = "قفل الشاشة عن بُعد",
        supported = true,
        enabledNow = isAdmin || isOwner,
        reasonIfUnavailable = if (!isAdmin && !isOwner) "فعّل مسؤول الجهاز أو مالك الجهاز." else null
      ),
      DeviceCapability(
        key = CapabilityKey.DEVICE_OWNER_POLICIES,
        label = "سياسات مالك الجهاز المؤسسية",
        supported = true,
        enabledNow = isOwner,
        reasonIfUnavailable = if (!isOwner) "يتطلب تهيئة مالك الجهاز Android Enterprise." else null
      ),
      DeviceCapability(
        key = CapabilityKey.KIOSK_LOCK_TASK,
        label = "وضع الكشك (LockTask)",
        supported = true,
        enabledNow = isOwner,
        reasonIfUnavailable = if (!isOwner) "يتطلب صلاحية مالك الجهاز (Device Owner)." else null
      ),
      DeviceCapability(
        key = CapabilityKey.FACTORY_RESET_ADMIN,
        label = "المسح المؤسسي عن بُعد",
        supported = true,
        enabledNow = isAdmin || isOwner,
        reasonIfUnavailable = if (!isAdmin && !isOwner) "يتطلب مسؤول الجهاز أو مالك الجهاز." else null
      )
    )
  }
}
