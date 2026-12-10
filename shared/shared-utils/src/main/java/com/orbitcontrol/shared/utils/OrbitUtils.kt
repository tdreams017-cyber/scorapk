package com.orbitcontrol.shared.utils

import android.os.Build
import com.orbitcontrol.shared.models.OemVendor
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object OrbitCryptoUtils {
  fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

  fun constantTimeEquals(a: String, b: String): Boolean {
    if (a.length != b.length) return false
    var result = 0
    for (i in a.indices) {
      result = result or (a[i].code xor b[i].code)
    }
    return result == 0
  }
}

object OrbitFormatUtils {
  fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val unit = 1024.0
    if (bytes < unit) return "$bytes B"
    val exp = (ln(bytes.toDouble()) / ln(unit)).toInt().coerceAtMost(5)
    val prefix = "KMGTPE"[exp - 1]
    return String.format(Locale.US, "%.1f %sB", bytes / unit.pow(exp.toDouble()), prefix)
  }

  fun formatRelativeTime(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (epochMs <= 0L) return "أبداً"
    val diff = (nowMs - epochMs).coerceAtLeast(0L) / 1000L
    return when {
      diff < 10 -> "الآن"
      diff < 60 -> "منذ ${diff} ث"
      diff < 3600 -> "منذ ${diff / 60} د"
      diff < 86400 -> "منذ ${diff / 3600} س"
      else -> "منذ ${diff / 86400} ي"
    }
  }
}

data class OemCompatibilityAdvice(
  val vendor: OemVendor,
  val osSkinName: String,
  val backgroundExecutionNotes: String,
  val batteryOptimizationGuidance: String,
  val requiresExplicitAccessibilityReEnableHint: Boolean,
  val requiresAutostartWhitelist: Boolean
)

object OemCompatibilityProfile {
  fun detectVendor(manufacturer: String = Build.MANUFACTURER, brand: String = Build.BRAND): OemVendor {
    val combined = "$manufacturer $brand".lowercase(Locale.US)
    return when {
      "samsung" in combined -> OemVendor.SAMSUNG
      "redmi" in combined -> OemVendor.REDMI
      "xiaomi" in combined || "poco" in combined -> OemVendor.XIAOMI
      "google" in combined -> OemVendor.GOOGLE_PIXEL
      "oneplus" in combined -> OemVendor.ONEPLUS
      else -> OemVendor.OTHER
    }
  }

  fun adviceFor(vendor: OemVendor): OemCompatibilityAdvice = when (vendor) {
    OemVendor.SAMSUNG -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "واجهة سامسونج One UI",
      backgroundExecutionNotes = "عطّل 'وضع التطبيقات غير المستخدمة في السكون' وأضف ORBIT NODE إلى 'تطبيقات لا تدخل السكون أبداً' في العناية بالجهاز.",
      batteryOptimizationGuidance = "اضبط وضع البطارية على 'غير مقيد' من معلومات التطبيق ← البطارية.",
      requiresExplicitAccessibilityReEnableHint = true,
      requiresAutostartWhitelist = false
    )
    OemVendor.XIAOMI, OemVendor.REDMI -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "واجهة شاومي HyperOS / MIUI",
      backgroundExecutionNotes = "فعّل التشغيل التلقائي (Autostart)، وثبّت ORBIT NODE في التطبيقات الحديثة، واسمح بعرض النوافذ المنبثقة في الخلفية.",
      batteryOptimizationGuidance = "اختر 'بدون قيود' ضمن موفر البطارية في معلومات التطبيق.",
      requiresExplicitAccessibilityReEnableHint = true,
      requiresAutostartWhitelist = true
    )
    OemVendor.GOOGLE_PIXEL -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "أندرويد بيكسل الخام",
      backgroundExecutionNotes = "تنطبق قواعد خدمة المقدمة القياسية وموافقة مشاركة الشاشة MediaProjection لكل جلسة في أندرويد 14/15.",
      batteryOptimizationGuidance = "اسمح بالاستخدام غير المقيد في الخلفية لبقاء الاستعداد عن بُعد متصلاً.",
      requiresExplicitAccessibilityReEnableHint = false,
      requiresAutostartWhitelist = false
    )
    OemVendor.ONEPLUS -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "واجهة OxygenOS",
      backgroundExecutionNotes = "فعّل 'السماح بنشاط الخلفية' و'السماح بالتشغيل التلقائي' في البطارية ← إدارة بطارية التطبيقات.",
      batteryOptimizationGuidance = "عطّل تحسين السكون الليلي إذا انقطع الاتصال أثناء التوقف.",
      requiresExplicitAccessibilityReEnableHint = true,
      requiresAutostartWhitelist = true
    )
    OemVendor.OTHER -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "أندرويد AOSP / مخصص",
      backgroundExecutionNotes = "أبقِ إشعار خدمة المقدمة ظاهراً وامنح استثناء البطارية عند تفعيل وضع الاستعداد عن بُعد.",
      batteryOptimizationGuidance = "استثنِ ORBIT NODE من قيود توفير الطاقة الصارمة.",
      requiresExplicitAccessibilityReEnableHint = false,
      requiresAutostartWhitelist = false
    )
  }
}
