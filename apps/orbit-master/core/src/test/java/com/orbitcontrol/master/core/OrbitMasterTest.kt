package com.orbitcontrol.master.core

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.orbitcontrol.shared.models.ConnectionQuality
import com.orbitcontrol.shared.models.DeviceRecord
import com.orbitcontrol.shared.models.DeviceRole
import com.orbitcontrol.shared.models.DeviceTelemetry
import com.orbitcontrol.shared.models.OemVendor
import com.orbitcontrol.shared.ui.generateQrImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class OrbitMasterTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun qrGenerator_createsExpectedSquareBitmap() {
    val bmp = generateQrImageBitmap("orbitcontrol://pair?code=ORB-123456", 256)
    assertEquals(256, bmp.width)
    assertEquals(256, bmp.height)
  }

  @Test
  fun onboarding_navigatesToCloudGoogleLoginScreen() {
    composeRule.setContent {
      OrbitMasterRoot(webClientId = "", databaseId = "test-db")
    }
    composeRule.waitForIdle()
    composeRule.mainClock.advanceTimeBy(1_200L)
    composeRule.waitForIdle()
    composeRule.waitUntil(timeoutMillis = 5_000L) {
      composeRule.onAllNodesWithTag("onboarding_register_button").fetchSemanticsNodes().isNotEmpty() ||
        composeRule.onAllNodesWithTag("onboarding_login_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNode(hasScrollToNodeAction())
      .performScrollToNode(hasTestTag("onboarding_login_button"))
    composeRule.onNodeWithTag("onboarding_login_button")
      .assertIsDisplayed()
      .performClick()
    composeRule.waitForIdle()
    composeRule.onNode(hasScrollToNodeAction())
      .performScrollToNode(hasTestTag("login_submit_button"))
    composeRule.onNodeWithTag("login_submit_button")
      .assertIsDisplayed()
  }

  @Test
  fun uiState_prefersNodeOverMasterWhenNoExplicitSelection() {
    val master = DeviceRecord(
      id = "master-1",
      ownerUserId = "u1",
      deviceName = "Master",
      manufacturer = "Google",
      model = "Pixel",
      oemVendor = OemVendor.OTHER,
      androidVersion = "14",
      sdkInt = 34,
      nodeAppVersion = "1.0",
      role = DeviceRole.MASTER,
      isOnline = true,
      connectionQuality = ConnectionQuality.EXCELLENT,
      latencyMs = 15,
      lastSeenEpochMs = 1L,
      screenSharingActive = false,
      publicKeyFingerprint = "fp",
      telemetry = DeviceTelemetry(
        batteryPercent = 100,
        isCharging = false,
        storageUsedBytes = 0L,
        storageTotalBytes = 0L,
        ramUsedMb = 0L,
        ramTotalMb = 0L,
        networkType = "Wi-Fi",
        wifiEnabled = true,
        bluetoothEnabled = true,
        gpsEnabled = true,
        volumeLevelPercent = 70,
        brightnessPercent = 80,
        screenWidthPx = 1080,
        screenHeightPx = 1920
      )
    )
    val node = master.copy(id = "node-1", deviceName = "Node", role = DeviceRole.NODE)
    val state = OrbitMasterUiState(devices = listOf(master, node))
    assertEquals("node-1", state.selectedDevice?.id)
  }
}
