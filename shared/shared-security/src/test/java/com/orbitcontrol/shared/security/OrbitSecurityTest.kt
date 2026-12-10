package com.orbitcontrol.shared.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.orbitcontrol.shared.models.PairingMode
import com.orbitcontrol.shared.models.PairingTokenRecord
import com.orbitcontrol.shared.models.RemoteCommand
import com.orbitcontrol.shared.models.RemoteCommandType
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OrbitSecurityTest {

  @Test
  fun replayGuard_blocksDuplicateAndExpiredNonces() {
    val guard = ReplayGuard(maxSkewMs = 30_000L)
    val now = 1_700_000_000_000L
    assertTrue(guard.validateAndRecord("nonce-12345678", now, now))
    assertFalse(guard.validateAndRecord("nonce-12345678", now, now + 100))
    assertFalse(guard.validateAndRecord("nonce-expired-1", now - 45_000L, now))
  }

  @Test
  fun commandSigner_verifiesValidSignatureAndRejectsTampering() {
    val guard = ReplayGuard()
    val secret = "device-shared-secret-key"
    val now = System.currentTimeMillis()
    val cmd = RemoteCommand(
      commandId = "cmd-1",
      sessionId = "sess-1",
      targetDeviceId = "node-1",
      issuerDeviceId = "master-1",
      type = RemoteCommandType.TAP,
      timestampMs = now,
      nonce = "nonce-abcdef1234",
      signature = "",
      params = mapOf("x" to "0.50", "y" to "0.50")
    )
    val signed = CommandSigner.signCommand(cmd, secret)
    assertTrue(CommandSigner.verifyCommand(signed, secret, guard, now))

    val tampered = signed.copy(params = mapOf("x" to "0.99", "y" to "0.99"))
    assertFalse(CommandSigner.verifyCommand(tampered, secret, ReplayGuard(), now))
  }

  @Test
  fun qrPairingCodec_roundTripsAndRejectsExpiredUri() {
    val now = 1_700_000_000_000L
    val tok = PairingTokenRecord(
      tokenId = "tid-1",
      code = "ORB-99AA11",
      mode = PairingMode.ONE_TIME,
      masterDeviceId = "m-1",
      masterDeviceName = "Pixel 9",
      masterUserId = "u-1",
      serverBaseUrl = "https://orbit.example.com",
      expiresAtEpochMs = now + 60_000L
    )
    val uri = QrPairingCodec.encodeUri(tok)
    val decoded = QrPairingCodec.decodeUri(uri, now)
    assertTrue(decoded.isSuccess)
    assertEquals("ORB-99AA11", decoded.getOrThrow().code)

    val expired = QrPairingCodec.decodeUri(uri, now + 120_000L)
    assertTrue(expired.isFailure)
  }

  @Test
  fun keystoreManager_persistsUuidAndEncryptedSecrets() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val km = OrbitKeystoreManager(ctx)
    val id1 = km.getOrCreateDeviceId()
    val id2 = km.getOrCreateDeviceId()
    assertEquals(id1, id2)

    km.storeEncryptedSecret("test_tok", "secret-val-99")
    assertEquals("secret-val-99", km.readEncryptedSecret("test_tok"))
  }
}
