package com.orbitcontrol.node.services

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class OrbitAccessibilityService : AccessibilityService() {

  override fun onServiceConnected() {
    super.onServiceConnected()
    instance = this
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    // Event stream used only to maintain current active window focus
  }

  override fun onInterrupt() {
    // No-op
  }

  override fun onDestroy() {
    if (instance === this) instance = null
    super.onDestroy()
  }

  fun performTap(normX: Float, normY: Float, durationMs: Long = 80L): Boolean {
    val dm = resources.displayMetrics
    val x = (normX.coerceIn(0f, 1f) * dm.widthPixels).coerceIn(1f, dm.widthPixels - 1f)
    val y = (normY.coerceIn(0f, 1f) * dm.heightPixels).coerceIn(1f, dm.heightPixels - 1f)
    val path = Path().apply { moveTo(x, y) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
    return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
  }

  fun performLongPress(normX: Float, normY: Float): Boolean =
    performTap(normX, normY, durationMs = 750L)

  fun performSwipe(
    startNormX: Float,
    startNormY: Float,
    endNormX: Float,
    endNormY: Float,
    durationMs: Long = 320L
  ): Boolean {
    val dm = resources.displayMetrics
    val x1 = (startNormX.coerceIn(0f, 1f) * dm.widthPixels).coerceIn(1f, dm.widthPixels - 1f)
    val y1 = (startNormY.coerceIn(0f, 1f) * dm.heightPixels).coerceIn(1f, dm.heightPixels - 1f)
    val x2 = (endNormX.coerceIn(0f, 1f) * dm.widthPixels).coerceIn(1f, dm.widthPixels - 1f)
    val y2 = (endNormY.coerceIn(0f, 1f) * dm.heightPixels).coerceIn(1f, dm.heightPixels - 1f)
    val path = Path().apply {
      moveTo(x1, y1)
      lineTo(x2, y2)
    }
    val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(80L, 1500L))
    return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
  }

  fun performScroll(direction: String): Boolean = when (direction.uppercase()) {
    "UP" -> performSwipe(0.5f, 0.72f, 0.5f, 0.28f, 340L)
    "DOWN" -> performSwipe(0.5f, 0.28f, 0.5f, 0.72f, 340L)
    "LEFT" -> performSwipe(0.82f, 0.5f, 0.18f, 0.5f, 300L)
    "RIGHT" -> performSwipe(0.18f, 0.5f, 0.82f, 0.5f, 300L)
    else -> performSwipe(0.5f, 0.72f, 0.5f, 0.28f, 340L)
  }

  fun inputTextToFocusedNode(text: String): Boolean {
    val root = rootInActiveWindow ?: return false
    val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
      ?: findFirstEditable(root)
      ?: return false
    val args = Bundle().apply {
      putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
    }
    return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
  }

  fun triggerGlobalNavigation(action: String): Boolean {
    val code = when (action.uppercase()) {
      "BACK" -> GLOBAL_ACTION_BACK
      "HOME" -> GLOBAL_ACTION_HOME
      "RECENTS" -> GLOBAL_ACTION_RECENTS
      "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
      "LOCK_SCREEN" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return false
      else -> return false
    }
    return performGlobalAction(code)
  }

  private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    if (node.isEditable && node.isEnabled) return node
    for (i in 0 until node.childCount) {
      val child = node.getChild(i) ?: continue
      val match = findFirstEditable(child)
      if (match != null) return match
    }
    return null
  }

  companion object {
    @Volatile
    var instance: OrbitAccessibilityService? = null
      private set

    fun isRunning(context: Context): Boolean {
      if (instance != null) return true
      val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
      ).orEmpty()
      return enabled.contains(context.packageName)
    }
  }
}
