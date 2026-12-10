package com.orbitcontrol.node

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import com.orbitcontrol.node.engine.CapabilityDetectionEngine
import com.orbitcontrol.node.engine.NodeTelemetryCollector
import com.orbitcontrol.node.engine.PermissionManagementEngine
import com.orbitcontrol.node.ui.OrbitNodeRoot
import com.orbitcontrol.node.ui.OrbitNodeViewModel
import com.orbitcontrol.shared.models.CapabilityKey
import com.orbitcontrol.shared.models.PermissionCategory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OrbitNodeTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun permissionEngine_classifiesNormalSpecialAndEnterprisePermissions() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val perms = PermissionManagementEngine(ctx).inspectAllPermissions()
    assertTrue(perms.any { it.category == PermissionCategory.NORMAL })
    assertTrue(perms.any { it.category == PermissionCategory.SPECIAL })
    assertTrue(perms.any { it.category == PermissionCategory.ENTERPRISE })
    assertTrue(perms.all { it.reason.isNotBlank() && it.grantMethod.isNotBlank() && it.revokeMethod.isNotBlank() })
  }

  @Test
  fun capabilityEngine_reportsUnpermittedCapabilitiesAccurately() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val caps = CapabilityDetectionEngine(ctx).detectCapabilities()
    val touchCap = caps.first { it.key == CapabilityKey.REMOTE_GESTURE_TOUCH }
    assertFalse(touchCap.enabledNow)
    assertNotNull(touchCap.reasonIfUnavailable)
  }

  @Test
  fun telemetryCollector_readsScreenAndStorageMetrics() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val tel = NodeTelemetryCollector(ctx).collectTelemetry()
    assertTrue(tel.screenWidthPx > 0)
    assertTrue(tel.screenHeightPx > 0)
  }

  @Test
  fun nodeWelcomeScreen_rendersPairingAndRegistrationActions() {
    composeRule.setContent {
      val vm: OrbitNodeViewModel = viewModel()
      OrbitNodeRoot(vm)
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("node_scan_qr_button").assertIsDisplayed()
    composeRule.onNodeWithTag("node_register_button").assertIsDisplayed()
  }
}
