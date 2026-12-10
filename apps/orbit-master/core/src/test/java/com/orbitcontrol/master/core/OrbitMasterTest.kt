package com.orbitcontrol.master.core

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbitcontrol.shared.ui.generateQrImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
  fun onboarding_navigatesToLoginScreen() {
    composeRule.setContent {
      val vm: OrbitMasterViewModel = viewModel()
      OrbitMasterRoot(vm)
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
  fun viewModel_updatesServerUrlAndDefaultsUnauthenticated() {
    val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
    val vm = OrbitMasterViewModel(ctx)
    assertFalse(vm.uiState.value.isAuthenticated)
    vm.updateServerUrl("https://orbit.example.com:8443/")
    assertEquals("https://orbit.example.com:8443", vm.uiState.value.serverUrl)
  }

  @Test
  fun embeddedServer_registersAndLogsInUserSuccessfully() = kotlinx.coroutines.runBlocking {
    val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
    val port = OrbitEmbeddedServer.ensureStarted(ctx)
    val api = com.orbitcontrol.shared.network.OrbitApiClient("http://127.0.0.1:$port")
    val email = "worm_${System.currentTimeMillis()}@example.com"
    val reg = api.register(com.orbitcontrol.shared.models.RegisterRequest(email, "SecretPass123", "WORM"))
    org.junit.Assert.assertTrue(reg.isSuccess)
    val login = api.login(com.orbitcontrol.shared.models.LoginRequest(email, "SecretPass123"))
    org.junit.Assert.assertTrue(login.isSuccess)
    assertEquals(email, login.getOrThrow().user.email)
  }
}
