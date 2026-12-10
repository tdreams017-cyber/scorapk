const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_orbit_owner";
const BOB_UID = "bob_other_owner";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function pastDate(msOffset = 2000) {
  return new Date(Date.now() - msOffset);
}

function sampleTelemetry() {
  return {
    batteryPercent: 88,
    charging: true,
    storageUsedBytes: 1024000,
    storageTotalBytes: 64000000,
    ramUsedMb: 2048,
    ramTotalMb: 6144,
    networkType: "Wi-Fi",
    wifiEnabled: true,
    bluetoothEnabled: true,
    gpsEnabled: true,
    volumeLevelPercent: 60,
    brightnessPercent: 75,
    screenWidthPx: 1080,
    screenHeightPx: 2400,
  };
}

function sampleDevicePayload(userId, role = "NODE") {
  const ts = pastDate(5000);
  return {
    userId,
    deviceName: "Pixel 8 Pro",
    manufacturer: "Google",
    model: "Pixel 8 Pro",
    oemVendor: "GOOGLE_PIXEL",
    androidVersion: "15",
    sdkInt: 35,
    nodeAppVersion: "1.0.0",
    role,
    online: true,
    connectionQuality: "EXCELLENT",
    latencyMs: 18,
    lastSeenEpochMs: Date.now() - 1000,
    screenSharingActive: false,
    publicKeyFingerprint: "AB12CD34EF56",
    telemetry: sampleTelemetry(),
    capabilities: [{ key: "SCREEN_STREAMING", label: "Screen", supported: true, enabledNow: true }],
    permissions: [{ key: "CAMERA", category: "NORMAL", title: "Camera", isGranted: true }],
    createdAt: ts,
    updatedAt: ts,
  };
}

test("Unauthenticated user: denied across all user collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).get());
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("commands").get());
  await assertFails(
    unauth.collection("users").doc(ALICE_UID).collection("devices").doc("dev_1").set(sampleDevicePayload(ALICE_UID))
  );
});

test("User profile: owner create & partial update succeed; cross-user & ghost fields fail", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "owner@orbit.app",
      displayName: "WORM",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).update({
      displayName: "WORM Primary",
      updatedAt: pastDate(1000),
    })
  );

  // Reject cross-user read/write
  await assertFails(bob.collection("users").doc(ALICE_UID).get());
  await assertFails(bob.collection("users").doc(ALICE_UID).update({ displayName: "Hijack", updatedAt: pastDate(500) }));

  // Reject ghost field & future timestamp & immutable createdAt mutation
  await assertFails(
    alice.collection("users").doc(ALICE_UID).update({
      createdAt: pastDate(200),
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    alice.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    alice.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      email: "spoof@orbit.app",
      displayName: "Spoof",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: pastDate(1000),
    })
  );
});

test("Devices & ScreenFrames & Policies: Kotlin-aligned CRUD, list queries, and isolation", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  const devRef = alice.collection("users").doc(ALICE_UID).collection("devices").doc("node_dev_1");
  await assertSucceeds(devRef.set(sampleDevicePayload(ALICE_UID, "NODE")));

  // Partial telemetry/snapshot update (matches Kotlin update)
  await assertSucceeds(
    devRef.update({
      online: true,
      lastSeenEpochMs: Date.now(),
      telemetry: sampleTelemetry(),
      updatedAt: pastDate(500),
    })
  );

  // Reject @DocumentId 'id' inside written fields
  await assertFails(
    alice.collection("users").doc(ALICE_UID).collection("devices").doc("node_dev_bad").set({
      id: "node_dev_bad",
      ...sampleDevicePayload(ALICE_UID, "NODE"),
    })
  );

  // List query on user-scoped subcollection
  await assertSucceeds(alice.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(bob.collection("users").doc(ALICE_UID).collection("devices").get());

  // ScreenFrame create & update
  const frameRef = alice.collection("users").doc(ALICE_UID).collection("screenFrames").doc("node_dev_1");
  const ts = pastDate(3000);
  await assertSucceeds(
    frameRef.set({
      userId: ALICE_UID,
      deviceId: "node_dev_1",
      sessionId: "sess_1",
      sequence: 1,
      width: 540,
      height: 1170,
      rotationDegrees: 0,
      format: "JPEG_BASE64",
      dataBase64: "AQIDBA==",
      capturedAtEpochMs: Date.now() - 500,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    frameRef.update({
      sequence: 2,
      dataBase64: "BQYHCA==",
      capturedAtEpochMs: Date.now() - 100,
      updatedAt: pastDate(50),
    })
  );

  // Policy create & update
  const polRef = alice.collection("users").doc(ALICE_UID).collection("policies").doc("node_dev_1");
  await assertSucceeds(
    polRef.set({
      userId: ALICE_UID,
      deviceId: "node_dev_1",
      deviceOwnerActive: false,
      deviceAdminActive: true,
      passwordMinLength: 6,
      cameraDisabled: false,
      screenCaptureDisabled: false,
      kioskModeEnabled: false,
      kioskPackageName: "",
      autoUpdatePolicy: "SYSTEM_DEFAULT",
      disallowedPackages: [],
      wifiLockdownSsid: "",
      updatedAtEpochMs: Date.now() - 1000,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    polRef.update({
      passwordMinLength: 8,
      cameraDisabled: true,
      updatedAtEpochMs: Date.now(),
      updatedAt: pastDate(50),
    })
  );
});

test("Commands & Sessions: query alignment, execution transition, and terminal state lock", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = pastDate(5000);

  const sessRef = alice.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1");
  await assertSucceeds(
    sessRef.set({
      userId: ALICE_UID,
      masterDeviceId: "master_1",
      nodeDeviceId: "node_1",
      type: "REMOTE_CONTROL",
      state: "ACTIVE",
      streamResolution: "540p",
      streamFps: 20,
      audioEnabled: false,
      cameraLens: "NONE",
      startedAtEpochMs: Date.now() - 4000,
      expiresAtEpochMs: Date.now() + 3600000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    sessRef.update({
      state: "ENDED",
      endedAtEpochMs: Date.now(),
      updatedAt: pastDate(500),
    })
  );

  // Terminal state lock: ENDED session cannot be updated again
  await assertFails(
    sessRef.update({
      state: "ACTIVE",
      updatedAt: pastDate(200),
    })
  );

  const cmdRef = alice.collection("users").doc(ALICE_UID).collection("commands").doc("cmd_1");
  await assertSucceeds(
    cmdRef.set({
      userId: ALICE_UID,
      sessionId: "sess_1",
      targetDeviceId: "node_1",
      issuerDeviceId: "master_1",
      type: "REQUEST_APPS_LIST",
      status: "PENDING",
      params: {},
      timestampMs: Date.now() - 1000,
      nonce: "nonce_abc_123",
      signature: "",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Node query for PENDING commands targeting node_1
  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("commands")
      .where("targetDeviceId", "==", "node_1")
      .where("status", "==", "PENDING")
      .get()
  );

  // Node updates status -> COMPLETED
  await assertSucceeds(
    cmdRef.update({
      status: "COMPLETED",
      resultMessage: "Loaded apps",
      resultApps: [{ packageName: "com.example", appName: "Demo", versionName: "1.0", versionCode: 1, isSystemApp: false, canLaunch: true }],
      updatedAt: pastDate(300),
    })
  );

  // Terminal state lock: COMPLETED command cannot be mutated again
  await assertFails(
    cmdRef.update({
      status: "PENDING",
      updatedAt: pastDate(100),
    })
  );
});

test("PairingTokens, Notifications, AuditLogs, FileTransfers, and Settings: valid & negative bounds", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = pastDate(4000);

  const tokRef = alice.collection("users").doc(ALICE_UID).collection("pairingTokens").doc("tok_1");
  await assertSucceeds(
    tokRef.set({
      userId: ALICE_UID,
      code: "ORB-123456",
      mode: "ONE_TIME",
      masterDeviceId: "master_1",
      masterDeviceName: "Master Phone",
      used: false,
      expiresAtEpochMs: Date.now() + 900000,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    tokRef.update({
      used: true,
      claimedNodeDeviceId: "node_1",
      claimedNodeName: "Node Phone",
      approved: true,
      updatedAt: pastDate(200),
    })
  );

  const notifRef = alice.collection("users").doc(ALICE_UID).collection("notifications").doc("n_1");
  await assertSucceeds(
    notifRef.set({
      userId: ALICE_UID,
      deviceId: "node_1",
      title: "تم الربط",
      body: "تم ربط الجهاز عبر السحابة",
      severity: "INFO",
      sourceApp: "ORBIT",
      read: false,
      createdAtEpochMs: Date.now() - 1000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  const logRef = alice.collection("users").doc(ALICE_UID).collection("auditLogs").doc("log_1");
  await assertSucceeds(
    logRef.set({
      userId: ALICE_UID,
      deviceId: "node_1",
      actorRole: "MASTER",
      action: "CLOUD_SIGN_IN",
      target: "workspace",
      outcome: "SUCCESS",
      createdAtEpochMs: Date.now() - 1000,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  // Audit logs are immutable
  await assertFails(logRef.update({ outcome: "TAMPERED", updatedAt: pastDate(100) }));

  const trRef = alice.collection("users").doc(ALICE_UID).collection("fileTransfers").doc("tr_1");
  await assertSucceeds(
    trRef.set({
      userId: ALICE_UID,
      deviceId: "node_1",
      direction: "UPLOAD",
      fileName: "doc.txt",
      mimeType: "text/plain",
      totalBytes: 12,
      transferredBytes: 12,
      expectedSha256: "abc123",
      verifiedSha256: "abc123",
      integrityVerified: true,
      status: "COMPLETED",
      dataBase64: "SGVsbG8=",
      updatedAtEpochMs: Date.now() - 500,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  const setRef = alice.collection("users").doc(ALICE_UID).collection("settings").doc("default");
  await assertSucceeds(
    setRef.set({
      userId: ALICE_UID,
      preferredStreamPreset: "BALANCED_540P",
      autoReconnectEnabled: true,
      requireSessionApprovalOnNode: true,
      auditRetentionDays: 90,
      pushNotificationsEnabled: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    setRef.update({
      preferredStreamPreset: "HIGH_720P",
      auditRetentionDays: 180,
      updatedAt: pastDate(100),
    })
  );
});
