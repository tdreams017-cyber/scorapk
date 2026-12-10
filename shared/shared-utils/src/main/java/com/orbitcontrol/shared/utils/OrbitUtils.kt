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
    if (epochMs <= 0L) return "Never"
    val diff = (nowMs - epochMs).coerceAtLeast(0L) / 1000L
    return when {
      diff < 10 -> "Just now"
      diff < 60 -> "${diff}s ago"
      diff < 3600 -> "${diff / 60}m ago"
      diff < 86400 -> "${diff / 3600}h ago"
      else -> "${diff / 86400}d ago"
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
      osSkinName = "Samsung One UI",
      backgroundExecutionNotes = "Disable 'Put unused apps to sleep' and add ORBIT NODE to 'Never auto sleeping apps' in Device Care.",
      batteryOptimizationGuidance = "Set Battery mode to Unrestricted in App Info -> Battery.",
      requiresExplicitAccessibilityReEnableHint = true,
      requiresAutostartWhitelist = false
    )
    OemVendor.XIAOMI, OemVendor.REDMI -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "Xiaomi HyperOS / MIUI",
      backgroundExecutionNotes = "Enable Autostart, Lock ORBIT NODE in Recents, and allow 'Display pop-up windows while running in background'.",
      batteryOptimizationGuidance = "Select 'No restrictions' under Battery saver in App Info.",
      requiresExplicitAccessibilityReEnableHint = true,
      requiresAutostartWhitelist = true
    )
    OemVendor.GOOGLE_PIXEL -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "Pixel Stock Android",
      backgroundExecutionNotes = "Standard Android 14/15 Foreground Service and MediaProjection per-session consent rules apply.",
      batteryOptimizationGuidance = "Allow Unrestricted background usage for persistent remote standby.",
      requiresExplicitAccessibilityReEnableHint = false,
      requiresAutostartWhitelist = false
    )
    OemVendor.ONEPLUS -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "OxygenOS",
      backgroundExecutionNotes = "Enable 'Allow background activity' and 'Allow auto launch' in Battery -> App battery management.",
      batteryOptimizationGuidance = "Disable Sleep Standby Optimization if remote standby disconnects overnight.",
      requiresExplicitAccessibilityReEnableHint = true,
      requiresAutostartWhitelist = true
    )
    OemVendor.OTHER -> OemCompatibilityAdvice(
      vendor = vendor,
      osSkinName = "Android AOSP / OEM",
      backgroundExecutionNotes = "Keep Foreground Service notification visible and grant battery exemption only when remote standby is enabled.",
      batteryOptimizationGuidance = "Exclude ORBIT NODE from aggressive Doze battery restrictions.",
      requiresExplicitAccessibilityReEnableHint = false,
      requiresAutostartWhitelist = false
    )
  }
}
