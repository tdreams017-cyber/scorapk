# ORBIT CONTROL — Automated Test & Build Verification Report

**Date:** 2026-12-10  
**Scope:** Monorepo (`apps/orbit-master`, `apps/orbit-master/core`, `apps/orbit-node`, `shared/*`, `backend/orbit-server`, `app`)

---

## 1. Automated Test Execution Summary

All automated JVM, Robolectric UI/SDK, and Node.js backend integration test suites passed with **0 failures** and **0 skipped tests**.

| Suite | Module / Path | Framework | Tests | Passed | Failed |
|---|---|---|---:|---:|---:|
| `OrbitSecurityTest` | `:shared:shared-security` | JUnit4 + Robolectric (SDK 36) | 4 | 4 | 0 |
| `OrbitMasterTest` | `:apps:orbit-master:core` | JUnit4 + Compose UI Test + Robolectric (SDK 36) | 3 | 3 | 0 |
| `OrbitNodeTest` | `:apps:orbit-node` | JUnit4 + Compose UI Test + Robolectric (SDK 36) | 4 | 4 | 0 |
| `ExampleRobolectricTest` | `:app` | JUnit4 + Robolectric (SDK 36) | 1 | 1 | 0 |
| `ExampleUnitTest` | `:app` | JUnit4 | 1 | 1 | 0 |
| `orbit_server.test.ts` | `backend/orbit-server` | `node:test` + `node:sqlite` + HTTP + WebSocket | 1 | 1 | 0 |
| **Total** | | | **14** | **14** | **0** |

### Verified Scenarios

1. **Shared Security & Cryptography (`OrbitSecurityTest`)**
   - `replayGuard_blocksDuplicateAndExpiredNonces`: Confirms duplicate nonces and timestamps outside `maxSkewMs` (30s) are rejected.
   - `commandSigner_verifiesValidSignatureAndRejectsTampering`: Confirms HMAC-SHA256 command signing and rejection when command parameters are altered.
   - `qrPairingCodec_roundTripsAndRejectsExpiredUri`: Verifies `orbitcontrol://pair` URI encoding/decoding and expiry rejection.
   - `keystoreManager_persistsUuidAndEncryptedSecrets`: Verifies persistent device UUID generation and encrypted secret storage/retrieval.

2. **ORBIT MASTER UI & State (`OrbitMasterTest`)**
   - `qrGenerator_createsExpectedSquareBitmap`: Verifies ZXing QR code bitmap generation (`256x256`).
   - `onboarding_navigatesToLoginScreen`: Advances Compose virtual clock past Splash, scrolls Onboarding `LazyColumn`, taps `onboarding_login_button`, and verifies `login_submit_button` displays on `MasterLoginScreen`.
   - `viewModel_updatesServerUrlAndDefaultsUnauthenticated`: Confirms initial unauthenticated state and server URL normalization.

3. **ORBIT NODE Engines & UI (`OrbitNodeTest`)**
   - `permissionEngine_classifiesNormalSpecialAndEnterprisePermissions`: Verifies classification of `NORMAL`, `SPECIAL`, and `ENTERPRISE` permissions with non-empty explanations, grant steps, and revocation instructions.
   - `capabilityEngine_reportsUnpermittedCapabilitiesAccurately`: Confirms `REMOTE_GESTURE_TOUCH` reports unavailable with explicit guidance when Accessibility is not enabled.
   - `telemetryCollector_readsScreenAndStorageMetrics`: Confirms non-zero screen resolution and storage telemetry reads.
   - `nodeWelcomeScreen_rendersPairingAndRegistrationActions`: Confirms QR pairing and node registration CTA buttons render with valid semantics and touch targets.
   - *Bug caught & resolved during testing*: Wrapped `Environment.isExternalStorageManager()` inside `runCatching` in `PermissionManagementEngine.kt` to prevent `ArrayIndexOutOfBoundsException` when no external storage volume list is mounted.

4. **Unified Backend Integration (`backend/orbit-server/test/orbit_server.test.ts`)**
   - Full HTTP + RFC 6455 WebSocket + `node:sqlite` run covering:
     - Owner registration & login (`scrypt` password hashing + HMAC JWT)
     - Pairing token generation (`ORB-...`) & node QR binding
     - Control session start, permission sync, and capability sync
     - WebSocket authentication for both Master and Node
     - Signed command forwarding + anti-replay rejection on duplicate nonce
     - WebRTC SDP/ICE signaling relay
     - Chunked file upload initialization, chunk transfer, finalization, and SHA-256 verification
     - Device policy updates, audit log verification, and session revocation

---

## 2. Build & APK Verification

- **Gradle Build Check (`compile_applet`)**: Verified clean compilation of `:app` and all dependent library modules.
- **APK Output Artifacts (`./gradlew buildOrbitApks`)**:
  - `release/ORBIT-MASTER.apk` (release build)
  - `release/ORBIT-MASTER-debug.apk` (debug build)
  - `release/ORBIT-NODE.apk` (release build)
  - `release/ORBIT-NODE-debug.apk` (debug build)

---

## 3. Environment Scope & Physical-Device Testing Matrix

Because this cloud container does not expose a live ADB daemon, multi-device emulator bridge, or physical Android hardware, the following end-to-end hardware/OS behaviors could not be executed inside the container and require validation on two physical Android devices:

1. **Two-Device Live `MediaProjection` + WebRTC Stream**: Granting the system screen-capture dialog on ORBIT NODE and measuring live frame FPS/latency on ORBIT MASTER over LAN/WAN.
2. **Real `AccessibilityService` Gesture Injection**: Enabling ORBIT NODE in Android Accessibility Settings and verifying `dispatchGesture` taps/swipes across third-party apps.
3. **OEM Power & Background Restrictions**: Verifying persistent ForegroundService stability across Samsung One UI (Sleeping Apps), Xiaomi HyperOS/MIUI (Autostart + Display pop-up windows), and Pixel Stock Android battery optimization settings.
4. **Device Owner (`dpm set-device-owner`) Policy Enforcement**: Testing `DevicePolicyManager` lock/wipe/camera policies on a freshly provisioned managed device.
