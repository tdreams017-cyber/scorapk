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
      title = "الإنترنت والاتصال المشفر",
      reason = "يربط ORBIT NODE بالخادم الموحد ORBIT CONTROL عبر TLS و WebSocket.",
      isGranted = isPermGranted(Manifest.permission.INTERNET),
      isSupportedOnDevice = true,
      grantMethod = "ممنوحة تلقائياً عند التثبيت.",
      revokeMethod = "عطّل وصول الشبكة من معلومات التطبيق في النظام.",
      dependentFeatures = listOf("البوابة الفورية", "إشارات WebRTC", "نقل الملفات")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.POST_NOTIFICATIONS,
      category = PermissionCategory.NORMAL,
      title = "إشعارات الجلسة",
      reason = "تعرض مؤشرات مرئية دائمة أثناء نشاط المشاهدة أو التحكم عن بُعد.",
      isGranted = if (sdk >= 33) isPermGranted(Manifest.permission.POST_NOTIFICATIONS)
      else NotificationManagerCompat.from(context).areNotificationsEnabled(),
      isSupportedOnDevice = true,
      grantMethod = if (sdk >= 33) "طلب صلاحية داخل ORBIT NODE." else "مفعّلة من معلومات التطبيق ← الإشعارات.",
      revokeMethod = "إعدادات النظام ← التطبيقات ← ORBIT NODE ← الإشعارات.",
      dependentFeatures = listOf("شريط الجلسة النشطة", "تنبيهات الاقتران"),
      minAndroidApi = 33
    )

    list += PermissionStatusRecord(
      key = PermissionKey.CAMERA,
      category = PermissionCategory.NORMAL,
      title = "مشاركة الكاميرا وماسح QR",
      reason = "تمسح رموز QR من الجهاز الرئيسي وتبث الكاميرا الأمامية أو الخلفية فقط أثناء جلسة صريحة.",
      isGranted = isPermGranted(Manifest.permission.CAMERA),
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
      grantMethod = "طلب صلاحية عند مسح QR أو بدء بث الكاميرا.",
      revokeMethod = "إعدادات النظام ← التطبيقات ← ORBIT NODE ← الأذونات ← الكاميرا.",
      dependentFeatures = listOf("الاقتران عبر QR", "بث الكاميرا الأمامية/الخلفية")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.RECORD_AUDIO,
      category = PermissionCategory.NORMAL,
      title = "مشاركة صوت المايكروفون",
      reason = "تبث الصوت فقط عند بدء جلسة صوت/كاميرا معلنة من المالك.",
      isGranted = isPermGranted(Manifest.permission.RECORD_AUDIO),
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE),
      grantMethod = "طلب صلاحية عند تفعيل مشاركة المايكروفون.",
      revokeMethod = "إعدادات النظام ← التطبيقات ← ORBIT NODE ← الأذونات ← المايكروفون.",
      dependentFeatures = listOf("بث المايكروفون", "الجلسة الصوتية")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.ACCESS_COARSE_LOCATION,
      category = PermissionCategory.NORMAL,
      title = "حالة الموقع التقريبي",
      reason = "ترسل حالة الموقع التقريبي عند الطلب لتشخيص الجهاز المفقود.",
      isGranted = isPermGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_LOCATION),
      grantMethod = "طلب صلاحية داخل شاشة إعداد الصلاحيات.",
      revokeMethod = "إعدادات النظام ← التطبيقات ← ORBIT NODE ← الأذونات ← الموقع.",
      dependentFeatures = listOf("قياسات الموقع")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.BLUETOOTH_CONNECT,
      category = PermissionCategory.NORMAL,
      title = "فحص حالة البلوتوث",
      reason = "تقرأ حالة محوّل البلوتوث في أندرويد 12+ لعرض قياسات الجهاز.",
      isGranted = if (sdk >= 31) isPermGranted(Manifest.permission.BLUETOOTH_CONNECT) else true,
      isSupportedOnDevice = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH),
      grantMethod = "طلب صلاحية على أندرويد 12+.",
      revokeMethod = "إعدادات النظام ← التطبيقات ← ORBIT NODE ← الأجهزة القريبة.",
      dependentFeatures = listOf("قياسات البلوتوث"),
      minAndroidApi = 31
    )

    // B. SPECIAL SYSTEM PERMISSIONS
    list += PermissionStatusRecord(
      key = PermissionKey.ACCESSIBILITY_SERVICE,
      category = PermissionCategory.SPECIAL,
      title = "خدمة إمكانية الوصول المساعدة",
      reason = "تنفذ النقرات والسحب والتمرير وإدخال النصوص وأزرار الرئيسية/الرجوع المصرح بها عن بُعد.",
      isGranted = OrbitAccessibilityService.isRunning(context),
      isSupportedOnDevice = true,
      grantMethod = "إعدادات النظام ← إمكانية الوصول ← ORBIT NODE Assist ← تفعيل.",
      revokeMethod = "عطّل ORBIT NODE Assist من إعدادات إمكانية الوصول.",
      dependentFeatures = listOf("اللمس عن بُعد", "السحب/التمرير", "إدخال النص", "رجوع/الرئيسية/الأخيرة")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.MEDIA_PROJECTION,
      category = PermissionCategory.SPECIAL,
      title = "التقاط الشاشة (MediaProjection)",
      reason = "تلتقط محتوى الشاشة مباشرة بعد موافقة النظام الصريحة وفق قواعد أندرويد 14+.",
      isGranted = com.orbitcontrol.node.services.OrbitScreenShareService.isProjectionActive(),
      isSupportedOnDevice = true,
      grantMethod = "نافذة موافقة النظام التفاعلية عند بدء مشاركة الشاشة.",
      revokeMethod = "اضغط إيقاف في الإشعار أو شاشة الجلسة النشطة.",
      dependentFeatures = listOf("عرض الشاشة المباشر", "بث فيديو WebRTC")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.NOTIFICATION_LISTENER,
      category = PermissionCategory.SPECIAL,
      title = "قارئ الإشعارات",
      reason = "يعكس ملخصات التنبيهات غير الحساسة إلى ORBIT MASTER عند الموافقة.",
      isGranted = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName),
      isSupportedOnDevice = true,
      grantMethod = "إعدادات النظام ← الوصول للإشعارات ← تفعيل ORBIT NODE.",
      revokeMethod = "عطّل ORBIT NODE من إعدادات الوصول للإشعارات.",
      dependentFeatures = listOf("عكس الإشعارات عن بُعد")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.USAGE_ACCESS,
      category = PermissionCategory.SPECIAL,
      title = "الوصول لإحصاءات الاستخدام",
      reason = "يقرأ حالة التطبيق النشط ومؤشرات الاستخدام لأغراض التشخيص.",
      isGranted = hasUsageStatsPermission(),
      isSupportedOnDevice = true,
      grantMethod = "إعدادات النظام ← الوصول للاستخدام ← السماح لـ ORBIT NODE.",
      revokeMethod = "اسحب إذن الوصول للاستخدام من إعدادات النظام.",
      dependentFeatures = listOf("تشخيص التطبيقات", "مؤشر التطبيق المفتوح")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.MODIFY_SYSTEM_SETTINGS,
      category = PermissionCategory.SPECIAL,
      title = "تعديل إعدادات النظام (السطوع)",
      reason = "يضبط سطوع الشاشة عن بُعد ضمن الحدود المسموح بها في أندرويد.",
      isGranted = Settings.System.canWrite(context),
      isSupportedOnDevice = true,
      grantMethod = "إعدادات النظام ← تعديل إعدادات النظام ← السماح لـ ORBIT NODE.",
      revokeMethod = "أوقف خيار تعديل إعدادات النظام لـ ORBIT NODE.",
      dependentFeatures = listOf("التحكم بالسطوع عن بُعد")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.DISPLAY_OVER_OTHER_APPS,
      category = PermissionCategory.SPECIAL,
      title = "الظهور فوق التطبيقات الأخرى",
      reason = "يعرض شارة شفافة تؤكد نشاط الجلسة لضمان علم مالك الجهاز دائماً.",
      isGranted = Settings.canDrawOverlays(context),
      isSupportedOnDevice = true,
      grantMethod = "إعدادات النظام ← الظهور فوق التطبيقات الأخرى ← السماح لـ ORBIT NODE.",
      revokeMethod = "عطّل الظهور فوق التطبيقات الأخرى من معلومات التطبيق.",
      dependentFeatures = listOf("مؤشر الجلسة العائم")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.IGNORE_BATTERY_OPTIMIZATION,
      category = PermissionCategory.SPECIAL,
      title = "العمل بالخلفية بدون قيود البطارية",
      reason = "يمنع إيقاف النظام للاتصال في الخلفية على واجهات سامسونج OneUI وشاومي MIUI.",
      isGranted = isIgnoringBatteryOptimizations(),
      isSupportedOnDevice = true,
      grantMethod = "نافذة استثناء البطارية ← السماح بدون قيود.",
      revokeMethod = "إعدادات النظام ← التطبيقات ← ORBIT NODE ← البطارية ← محسّن.",
      dependentFeatures = listOf("الاستعداد المستمر", "إعادة الاتصال الموثوقة")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.STORAGE_SAF,
      category = PermissionCategory.SPECIAL,
      title = "مجلد إطار الوصول للتخزين (SAF)",
      reason = "يتصفح وينقل الملفات حصرياً داخل المجلد المشترك الذي يختاره المستخدم.",
      isGranted = context.contentResolver.persistedUriPermissions.isNotEmpty(),
      isSupportedOnDevice = true,
      grantMethod = "اختر مجلداً عبر SAF من داخل إعدادات ORBIT NODE.",
      revokeMethod = "ألغِ تفويض مجلد SAF من إعدادات ORBIT NODE.",
      dependentFeatures = listOf("متصفح الملفات عن بُعد", "نقل الملفات القابل للاستئناف")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.ALL_FILES_ACCESS,
      category = PermissionCategory.SPECIAL,
      title = "الوصول لجميع الملفات (اختياري)",
      reason = "وصول اختياري للتخزين العام في أندرويد 11+ فقط إذا فعّله المستخدم يدوياً.",
      isGranted = if (sdk >= Build.VERSION_CODES.R) runCatching { Environment.isExternalStorageManager() }.getOrDefault(false) else true,
      isSupportedOnDevice = sdk >= Build.VERSION_CODES.R,
      grantMethod = "إعدادات النظام ← الوصول لجميع الملفات ← السماح لـ ORBIT NODE.",
      revokeMethod = "اسحب إذن الوصول لجميع الملفات من إعدادات النظام.",
      dependentFeatures = listOf("تصفح التخزين المشترك الكامل"),
      minAndroidApi = Build.VERSION_CODES.R
    )

    // C. ENTERPRISE / DEVICE MANAGEMENT
    val isAdmin = dpm?.isAdminActive(adminComp) == true
    val isOwner = dpm?.isDeviceOwnerApp(context.packageName) == true

    list += PermissionStatusRecord(
      key = PermissionKey.DEVICE_ADMIN,
      category = PermissionCategory.ENTERPRISE,
      title = "مسؤول الجهاز (Device Admin)",
      reason = "يتيح القفل عن بُعد، الحد الأدنى لكلمة المرور، وتعطيل الكاميرا بعد موافقة المستخدم.",
      isGranted = isAdmin,
      isSupportedOnDevice = true,
      grantMethod = "شاشة تفعيل مسؤول الجهاز في النظام.",
      revokeMethod = "إعدادات النظام ← الأمان ← تطبيقات مسؤول الجهاز ← إلغاء تفعيل ORBIT NODE.",
      dependentFeatures = listOf("قفل الجهاز عن بُعد", "سياسة كلمة المرور", "تقييد الكاميرا")
    )

    list += PermissionStatusRecord(
      key = PermissionKey.DEVICE_OWNER,
      category = PermissionCategory.ENTERPRISE,
      title = "مالك الجهاز المؤسسي (Device Owner DPC)",
      reason = "يوفر وضع الكشك LockTask وإدارة التطبيقات وسياسة التحديثات والمسح المؤسسي.",
      isGranted = isOwner,
      isSupportedOnDevice = true,
      grantMethod = "التهيئة عبر QR على جهاز مُعاد ضبطه أو عبر ADB: dpm set-device-owner com.orbitcontrol.node/.services.OrbitDeviceAdminReceiver",
      revokeMethod = "إلغاء مالك الجهاز عبر وحدة DPC أو إعادة ضبط المصنع.",
      dependentFeatures = listOf("وضع الكشك LockTask", "سياسات التطبيقات المُدارة", "سياسة التحديث", "المسح المؤسسي")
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
        putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "تفويض ORBIT NODE لتطبيق سياسات الأمان المعتمدة من المالك.")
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
