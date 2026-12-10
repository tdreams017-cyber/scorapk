package com.orbitcontrol.shared.models

import kotlinx.serialization.Serializable

@Serializable
enum class DeviceRole {
  MASTER,
  NODE
}

@Serializable
enum class ConnectionQuality {
  EXCELLENT,
  GOOD,
  FAIR,
  POOR,
  OFFLINE
}

@Serializable
enum class OemVendor {
  SAMSUNG,
  XIAOMI,
  REDMI,
  GOOGLE_PIXEL,
  ONEPLUS,
  OTHER
}

@Serializable
data class OrbitUser(
  val id: String,
  val email: String,
  val displayName: String,
  val createdAtEpochMs: Long,
  val mfaEnabled: Boolean = false
)

@Serializable
data class AuthTokens(
  val accessToken: String,
  val refreshToken: String,
  val expiresAtEpochMs: Long
)

@Serializable
data class AuthResponse(
  val user: OrbitUser,
  val tokens: AuthTokens
)

@Serializable
data class RegisterRequest(
  val email: String,
  val password: String,
  val displayName: String
)

@Serializable
data class LoginRequest(
  val email: String,
  val password: String
)

@Serializable
enum class PermissionCategory {
  NORMAL,
  SPECIAL,
  ENTERPRISE
}

@Serializable
enum class PermissionKey {
  INTERNET,
  ACCESS_NETWORK_STATE,
  POST_NOTIFICATIONS,
  CAMERA,
  RECORD_AUDIO,
  ACCESS_FINE_LOCATION,
  ACCESS_COARSE_LOCATION,
  BLUETOOTH_CONNECT,
  FOREGROUND_SERVICE,
  STORAGE_SAF,
  ACCESSIBILITY_SERVICE,
  MEDIA_PROJECTION,
  NOTIFICATION_LISTENER,
  USAGE_ACCESS,
  MODIFY_SYSTEM_SETTINGS,
  DISPLAY_OVER_OTHER_APPS,
  ALL_FILES_ACCESS,
  VPN_SERVICE,
  IGNORE_BATTERY_OPTIMIZATION,
  DEVICE_ADMIN,
  DEVICE_OWNER
}

@Serializable
data class PermissionStatusRecord(
  val key: PermissionKey,
  val category: PermissionCategory,
  val title: String,
  val reason: String,
  val isGranted: Boolean,
  val isSupportedOnDevice: Boolean,
  val grantMethod: String,
  val revokeMethod: String,
  val dependentFeatures: List<String>,
  val minAndroidApi: Int = 24
)

@Serializable
enum class CapabilityKey {
  SCREEN_STREAMING,
  REMOTE_GESTURE_TOUCH,
  REMOTE_TEXT_INPUT,
  GLOBAL_NAVIGATION,
  APP_LAUNCH,
  APP_INVENTORY,
  SAF_FILE_ACCESS,
  CAMERA_FRONT,
  CAMERA_BACK,
  MICROPHONE_STREAM,
  VOLUME_CONTROL,
  BRIGHTNESS_CONTROL,
  NOTIFICATION_MIRROR,
  DEVICE_OWNER_POLICIES,
  KIOSK_LOCK_TASK,
  REMOTE_LOCK,
  FACTORY_RESET_ADMIN
}

@Serializable
data class DeviceCapability(
  val key: CapabilityKey,
  val label: String,
  val supported: Boolean,
  val enabledNow: Boolean,
  val reasonIfUnavailable: String? = null
)

@Serializable
data class DeviceTelemetry(
  val batteryPercent: Int,
  val isCharging: Boolean,
  val storageUsedBytes: Long,
  val storageTotalBytes: Long,
  val ramUsedMb: Long,
  val ramTotalMb: Long,
  val networkType: String,
  val wifiEnabled: Boolean,
  val bluetoothEnabled: Boolean,
  val gpsEnabled: Boolean,
  val volumeLevelPercent: Int,
  val brightnessPercent: Int,
  val screenWidthPx: Int,
  val screenHeightPx: Int
)

@Serializable
data class DeviceRecord(
  val id: String,
  val ownerUserId: String,
  val deviceName: String,
  val manufacturer: String,
  val model: String,
  val oemVendor: OemVendor,
  val androidVersion: String,
  val sdkInt: Int,
  val nodeAppVersion: String,
  val role: DeviceRole,
  val isOnline: Boolean,
  val connectionQuality: ConnectionQuality,
  val latencyMs: Int,
  val lastSeenEpochMs: Long,
  val screenSharingActive: Boolean,
  val activeSessionId: String? = null,
  val publicKeyFingerprint: String,
  val telemetry: DeviceTelemetry,
  val capabilities: List<DeviceCapability> = emptyList(),
  val permissions: List<PermissionStatusRecord> = emptyList()
)

@Serializable
enum class PairingMode {
  ONE_TIME,
  PERMANENT_ENROLLMENT
}

@Serializable
data class PairingTokenRecord(
  val tokenId: String,
  val code: String,
  val mode: PairingMode,
  val masterDeviceId: String,
  val masterDeviceName: String,
  val masterUserId: String,
  val serverBaseUrl: String,
  val expiresAtEpochMs: Long,
  val used: Boolean = false
)

@Serializable
data class PairingClaimRequest(
  val code: String,
  val nodeDeviceId: String,
  val nodeDeviceName: String,
  val manufacturer: String,
  val model: String,
  val androidVersion: String,
  val sdkInt: Int,
  val nodeAppVersion: String,
  val publicKeyBase64: String,
  val publicKeyFingerprint: String
)

@Serializable
data class PairingApprovalRequest(
  val tokenId: String,
  val nodeDeviceId: String,
  val approved: Boolean
)

@Serializable
data class PairingApprovalResult(
  val approved: Boolean,
  val deviceId: String,
  val deviceSecret: String? = null,
  val deviceRecord: DeviceRecord? = null
)

@Serializable
enum class SessionType {
  SCREEN_SHARE,
  REMOTE_CONTROL,
  CAMERA_AUDIO,
  FILE_SYNC,
  FULL_MANAGEMENT
}

@Serializable
enum class SessionState {
  REQUESTING,
  ACTIVE,
  PAUSED,
  ENDED,
  REVOKED
}

@Serializable
data class DeviceSession(
  val id: String,
  val masterDeviceId: String,
  val nodeDeviceId: String,
  val userId: String,
  val type: SessionType,
  val state: SessionState,
  val startedAtEpochMs: Long,
  val expiresAtEpochMs: Long,
  val endedAtEpochMs: Long? = null,
  val streamResolution: String = "720p",
  val streamFps: Int = 24,
  val audioEnabled: Boolean = false,
  val cameraLens: String = "NONE"
)

@Serializable
enum class RemoteCommandType {
  TAP,
  LONG_PRESS,
  SWIPE,
  SCROLL,
  BACK,
  HOME,
  RECENTS,
  OPEN_NOTIFICATIONS,
  INPUT_TEXT,
  LAUNCH_APP,
  OPEN_APP_INFO,
  UNINSTALL_APP_PROMPT,
  SET_VOLUME,
  SET_BRIGHTNESS,
  OPEN_SYSTEM_SETTINGS,
  REQUEST_TELEMETRY,
  REQUEST_APPS_LIST,
  REQUEST_FILES_LIST,
  CREATE_DIRECTORY,
  RENAME_FILE,
  DELETE_FILE,
  START_SCREEN_STREAM,
  PAUSE_SCREEN_STREAM,
  RESUME_SCREEN_STREAM,
  STOP_SCREEN_STREAM,
  SET_STREAM_QUALITY,
  START_CAMERA_STREAM,
  STOP_CAMERA_STREAM,
  TOGGLE_MICROPHONE,
  APPLY_DEVICE_POLICY,
  LOCK_DEVICE_NOW,
  STOP_SESSION,
  UNPAIR_DEVICE
}

@Serializable
data class RemoteCommand(
  val commandId: String,
  val sessionId: String,
  val targetDeviceId: String,
  val issuerDeviceId: String,
  val type: RemoteCommandType,
  val timestampMs: Long,
  val nonce: String,
  val signature: String,
  val params: Map<String, String> = emptyMap()
)

@Serializable
data class RemoteCommandResult(
  val commandId: String,
  val sessionId: String,
  val deviceId: String,
  val success: Boolean,
  val message: String,
  val dataJson: String? = null,
  val executedAtEpochMs: Long
)

@Serializable
enum class StreamQualityPreset(
  val label: String,
  val maxWidth: Int,
  val jpegQuality: Int,
  val targetFps: Int
) {
  LOW_360P("توفير 360p", 360, 48, 12),
  BALANCED_540P("متوازن 540p", 540, 62, 20),
  HIGH_720P("عالي الدقة 720p", 720, 74, 24),
  ULTRA_1080P("فائق الدقة 1080p", 1080, 82, 30)
}

@Serializable
enum class SignalType {
  WEBRTC_OFFER,
  WEBRTC_ANSWER,
  WEBRTC_ICE,
  SCREEN_FRAME,
  CAMERA_FRAME,
  HEARTBEAT_PING,
  HEARTBEAT_PONG,
  SESSION_STATE_CHANGED,
  COMMAND,
  COMMAND_RESULT,
  TELEMETRY_UPDATE,
  NOTIFICATION_EVENT
}

@Serializable
data class RealtimeEnvelope(
  val id: String,
  val type: SignalType,
  val sessionId: String? = null,
  val fromDeviceId: String,
  val toDeviceId: String? = null,
  val timestampMs: Long,
  val nonce: String,
  val signature: String = "",
  val payloadJson: String
)

@Serializable
data class ScreenFramePayload(
  val sessionId: String,
  val sequence: Long,
  val width: Int,
  val height: Int,
  val rotationDegrees: Int,
  val format: String = "JPEG_BASE64",
  val dataBase64: String,
  val capturedAtEpochMs: Long
)

@Serializable
data class WebRtcSdpPayload(
  val sessionId: String,
  val sdpType: String,
  val sdp: String,
  val iceServers: List<String> = listOf("stun:stun.l.google.com:19302")
)

@Serializable
data class WebRtcIcePayload(
  val sessionId: String,
  val sdpMid: String,
  val sdpMLineIndex: Int,
  val candidate: String
)

@Serializable
enum class FileMediaKind {
  DIRECTORY,
  IMAGE,
  VIDEO,
  DOCUMENT,
  AUDIO,
  ARCHIVE,
  OTHER
}

@Serializable
data class RemoteFileItem(
  val id: String,
  val name: String,
  val pathOrUri: String,
  val isDirectory: Boolean,
  val sizeBytes: Long,
  val mimeType: String,
  val kind: FileMediaKind,
  val lastModifiedEpochMs: Long,
  val sha256: String? = null
)

@Serializable
enum class FileTransferStatus {
  PENDING,
  IN_PROGRESS,
  PAUSED,
  COMPLETED,
  FAILED,
  CANCELLED
}

@Serializable
data class FileTransferRecord(
  val id: String,
  val deviceId: String,
  val direction: String, // UPLOAD or DOWNLOAD
  val fileName: String,
  val mimeType: String,
  val totalBytes: Long,
  val transferredBytes: Long,
  val chunkSize: Int,
  val expectedSha256: String,
  val verifiedSha256: String? = null,
  val integrityVerified: Boolean = false,
  val status: FileTransferStatus,
  val updatedAtEpochMs: Long
)

@Serializable
data class InstalledAppRecord(
  val packageName: String,
  val appName: String,
  val versionName: String,
  val versionCode: Long,
  val isSystemApp: Boolean,
  val isManagedEnterpriseApp: Boolean = false,
  val canLaunch: Boolean = true,
  val firstInstallEpochMs: Long = 0L
)

@Serializable
data class DevicePolicyConfig(
  val deviceId: String,
  val isDeviceOwnerActive: Boolean,
  val isDeviceAdminActive: Boolean,
  val passwordMinLength: Int = 6,
  val cameraDisabled: Boolean = false,
  val screenCaptureDisabled: Boolean = false,
  val kioskModeEnabled: Boolean = false,
  val kioskPackageName: String = "",
  val autoUpdatePolicy: String = "SYSTEM_DEFAULT", // SYSTEM_DEFAULT, AUTOMATIC, WINDOWED, POSTPONED
  val disallowedPackages: List<String> = emptyList(),
  val wifiLockdownSsid: String = "",
  val updatedAtEpochMs: Long = 0L
)

@Serializable
data class AuditLogRecord(
  val id: String,
  val userId: String,
  val deviceId: String?,
  val sessionId: String?,
  val actorRole: String,
  val action: String,
  val target: String,
  val outcome: String,
  val ipAddress: String = "0.0.0.0",
  val createdAtEpochMs: Long
)

@Serializable
data class OrbitNotificationRecord(
  val id: String,
  val userId: String,
  val deviceId: String,
  val title: String,
  val body: String,
  val severity: String, // INFO, WARNING, CRITICAL
  val sourceApp: String = "ORBIT",
  val isRead: Boolean = false,
  val createdAtEpochMs: Long
)

@Serializable
data class UserSettingsRecord(
  val userId: String,
  val serverBaseUrl: String,
  val preferredStreamPreset: StreamQualityPreset = StreamQualityPreset.BALANCED_540P,
  val autoReconnectEnabled: Boolean = true,
  val requireSessionApprovalOnNode: Boolean = true,
  val auditRetentionDays: Int = 90,
  val pushNotificationsEnabled: Boolean = true
)
