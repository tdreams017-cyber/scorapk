package com.orbitcontrol.shared.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.security.CommandSigner
import com.orbitcontrol.shared.utils.OrbitCryptoUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.min

val OrbitJson = Json {
  ignoreUnknownKeys = true
  encodeDefaults = true
  isLenient = true
}

object OrbitNetworkUtils {
  const val LEGACY_EMULATOR_URL = "http://10.0.2.2:8443"
  const val EMBEDDED_LOOPBACK_URL = "http://127.0.0.1:8443"

  fun isEmulator(): Boolean {
    val fp = android.os.Build.FINGERPRINT.orEmpty().lowercase()
    val model = android.os.Build.MODEL.orEmpty().lowercase()
    val brand = android.os.Build.BRAND.orEmpty().lowercase()
    val device = android.os.Build.DEVICE.orEmpty().lowercase()
    val product = android.os.Build.PRODUCT.orEmpty().lowercase()
    val hardware = android.os.Build.HARDWARE.orEmpty().lowercase()
    return fp.startsWith("generic") ||
      fp.startsWith("unknown") ||
      fp.contains("robolectric") ||
      model.contains("google_sdk") ||
      model.contains("emulator") ||
      model.contains("android sdk built for") ||
      hardware.contains("goldfish") ||
      hardware.contains("ranchu") ||
      (brand.startsWith("generic") && device.startsWith("generic")) ||
      product.contains("sdk") ||
      product.contains("emulator")
  }

  fun isEmbeddedOrLocalUrl(url: String): Boolean {
    val clean = url.trim().trimEnd('/').lowercase()
    return clean.isBlank() ||
      clean.startsWith("http://127.0.0.1") ||
      clean.startsWith("http://localhost") ||
      clean.startsWith("local://") ||
      (!isEmulator() && clean == LEGACY_EMULATOR_URL)
  }

  fun detectLanIpAddress(): String? = runCatching {
    val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    val candidates = interfaces.asSequence()
      .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
      .flatMap { it.inetAddresses.toList().asSequence() }
      .filterIsInstance<Inet4Address>()
      .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
      .mapNotNull { it.hostAddress }
      .toList()
    candidates.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
      ?: candidates.firstOrNull()
  }.getOrNull()
}

@kotlinx.serialization.Serializable
data class ApiErrorResponse(val error: String, val code: String? = null)

@kotlinx.serialization.Serializable
data class StartSessionRequest(
  val masterDeviceId: String,
  val nodeDeviceId: String,
  val type: SessionType,
  val streamResolution: String = "720p",
  val streamFps: Int = 24
)

@kotlinx.serialization.Serializable
data class CreatePairingTokenRequest(
  val masterDeviceId: String,
  val masterDeviceName: String,
  val mode: PairingMode
)

@kotlinx.serialization.Serializable
data class InitTransferRequest(
  val deviceId: String,
  val direction: String,
  val fileName: String,
  val mimeType: String,
  val totalBytes: Long,
  val chunkSize: Int,
  val expectedSha256: String
)

@kotlinx.serialization.Serializable
data class TransferChunkRequest(
  val offsetBytes: Long,
  val dataBase64: String
)

@kotlinx.serialization.Serializable
data class DeviceSnapshotUpdateRequest(
  val deviceId: String,
  val telemetry: DeviceTelemetry,
  val capabilities: List<DeviceCapability>,
  val permissions: List<PermissionStatusRecord>
)

class OrbitApiClient(
  initialBaseUrl: String = DEFAULT_SERVER_URL
) {
  companion object {
    const val DEFAULT_SERVER_URL = OrbitNetworkUtils.EMBEDDED_LOOPBACK_URL
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
  }

  @Volatile var baseUrl: String = initialBaseUrl.trimEnd('/')
  @Volatile var accessToken: String? = null
  @Volatile var deviceIdHeader: String? = null

  private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .writeTimeout(25, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .build()

  suspend fun register(req: RegisterRequest): Result<AuthResponse> =
    post("/api/v1/auth/register", OrbitJson.encodeToString(req))

  suspend fun login(req: LoginRequest): Result<AuthResponse> =
    post("/api/v1/auth/login", OrbitJson.encodeToString(req))

  suspend fun registerOrHeartbeatDevice(device: DeviceRecord): Result<DeviceRecord> =
    post("/api/v1/devices/register", OrbitJson.encodeToString(device))

  suspend fun listDevices(): Result<List<DeviceRecord>> =
    get("/api/v1/devices")

  suspend fun getDevice(deviceId: String): Result<DeviceRecord> =
    get("/api/v1/devices/$deviceId")

  suspend fun updateDeviceSnapshot(req: DeviceSnapshotUpdateRequest): Result<DeviceRecord> =
    post("/api/v1/devices/${req.deviceId}/snapshot", OrbitJson.encodeToString(req))

  suspend fun createPairingToken(req: CreatePairingTokenRequest): Result<PairingTokenRecord> =
    post("/api/v1/pairing/tokens", OrbitJson.encodeToString(req))

  suspend fun claimPairing(req: PairingClaimRequest): Result<PairingTokenRecord> =
    post("/api/v1/pairing/claim", OrbitJson.encodeToString(req))

  suspend fun approvePairing(req: PairingApprovalRequest): Result<PairingApprovalResult> =
    post("/api/v1/pairing/approve", OrbitJson.encodeToString(req))

  suspend fun unpairDevice(deviceId: String): Result<Unit> =
    delete("/api/v1/devices/$deviceId")

  suspend fun startSession(req: StartSessionRequest): Result<DeviceSession> =
    post("/api/v1/sessions/start", OrbitJson.encodeToString(req))

  suspend fun stopSession(sessionId: String): Result<DeviceSession> =
    post("/api/v1/sessions/$sessionId/stop", "{}")

  suspend fun listSessions(): Result<List<DeviceSession>> =
    get("/api/v1/sessions")

  suspend fun savePolicy(policy: DevicePolicyConfig): Result<DevicePolicyConfig> =
    post("/api/v1/devices/${policy.deviceId}/policies", OrbitJson.encodeToString(policy))

  suspend fun getPolicy(deviceId: String): Result<DevicePolicyConfig> =
    get("/api/v1/devices/$deviceId/policies")

  suspend fun listNotifications(): Result<List<OrbitNotificationRecord>> =
    get("/api/v1/notifications")

  suspend fun pushNotification(notification: OrbitNotificationRecord): Result<OrbitNotificationRecord> =
    post("/api/v1/notifications", OrbitJson.encodeToString(notification))

  suspend fun listAuditLogs(): Result<List<AuditLogRecord>> =
    get("/api/v1/audit-logs")

  suspend fun getSettings(): Result<UserSettingsRecord> =
    get("/api/v1/settings")

  suspend fun updateSettings(settings: UserSettingsRecord): Result<UserSettingsRecord> =
    post("/api/v1/settings", OrbitJson.encodeToString(settings))

  suspend fun initFileTransfer(req: InitTransferRequest): Result<FileTransferRecord> =
    post("/api/v1/files/transfers", OrbitJson.encodeToString(req))

  suspend fun uploadFileChunk(transferId: String, req: TransferChunkRequest): Result<FileTransferRecord> =
    post("/api/v1/files/transfers/$transferId/chunk", OrbitJson.encodeToString(req))

  suspend fun finalizeFileTransfer(transferId: String): Result<FileTransferRecord> =
    post("/api/v1/files/transfers/$transferId/finalize", "{}")

  suspend fun listFileTransfers(deviceId: String): Result<List<FileTransferRecord>> =
    get("/api/v1/files/transfers?deviceId=$deviceId")

  private suspend inline fun <reified T> get(path: String): Result<T> = withContext(Dispatchers.IO) {
    runCatching {
      val req = baseRequest(path).get().build()
      executeAndDecode<T>(req)
    }
  }

  private suspend inline fun <reified T> post(path: String, jsonBody: String): Result<T> = withContext(Dispatchers.IO) {
    runCatching {
      val req = baseRequest(path).post(jsonBody.toRequestBody(JSON_MEDIA)).build()
      executeAndDecode<T>(req)
    }
  }

  private suspend fun delete(path: String): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val req = baseRequest(path).delete().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          val err = resp.body?.string() ?: "HTTP ${resp.code}"
          throw IOException(err)
        }
      }
    }
  }

  private fun baseRequest(path: String): Request.Builder {
    val cleanBase = baseUrl.trimEnd('/')
    val b = Request.Builder().url("$cleanBase$path")
    accessToken?.let { b.header("Authorization", "Bearer $it") }
    deviceIdHeader?.let { b.header("X-Orbit-Device-Id", it) }
    return b
  }

  private inline fun <reified T> executeAndDecode(request: Request): T {
    try {
      client.newCall(request).execute().use { resp ->
        val bodyText = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          val parsedMsg = runCatching { OrbitJson.decodeFromString<ApiErrorResponse>(bodyText).error }.getOrNull()
          throw IOException(translateServerError(parsedMsg ?: "خطأ من الخادم (${resp.code})"))
        }
        if (T::class == Unit::class) {
          @Suppress("UNCHECKED_CAST")
          return Unit as T
        }
        return OrbitJson.decodeFromString(bodyText)
      }
    } catch (e: IOException) {
      throw IOException(formatNetworkError(e, baseUrl), e)
    }
  }

  private fun translateServerError(msg: String): String = when {
    msg.contains("Email already registered", ignoreCase = true) -> "هذا البريد الإلكتروني مسجّل بالفعل — استخدم تسجيل الدخول"
    msg.contains("Invalid credentials", ignoreCase = true) -> "البريد الإلكتروني أو كلمة المرور غير صحيحة"
    msg.contains("Authentication required", ignoreCase = true) -> "انتهت الجلسة — يرجى تسجيل الدخول مجدداً"
    msg.contains("Pairing token not found", ignoreCase = true) -> "رمز الاقتران غير موجود أو انتهت صلاحيته"
    else -> msg
  }

  private fun formatNetworkError(e: IOException, targetUrl: String): String = when (e) {
    is SocketTimeoutException -> "انتهت مهلة الاتصال بالخادم ($targetUrl). تأكد من تشغيل الخادم أو اختر «الخادم المدمج»."
    is ConnectException -> "تعذّر الوصول إلى الخادم ($targetUrl). تأكد من عنوان الخادم أو استخدم «الخادم المدمج»."
    is UnknownHostException -> "عنوان الخادم غير صالح أو لا يوجد اتصال بالشبكة ($targetUrl)."
    else -> e.message?.takeIf { !it.startsWith("failed to connect", ignoreCase = true) }
      ?: "تعذّر الاتصال بالخادم ($targetUrl). اختر «الخادم المدمج» للعمل فوراً أو تحقق من تشغيل الخادم الخارجي."
  }
}

class OrbitRealtimeClient(
  private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
    .pingInterval(15, TimeUnit.SECONDS)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.MILLISECONDS)
    .build()
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var webSocket: WebSocket? = null
  private var reconnectJob: Job? = null
  private var heartbeatJob: Job? = null
  private var networkCallback: ConnectivityManager.NetworkCallback? = null

  private var currentUrl: String = ""
  private var currentDeviceId: String = ""
  private var currentToken: String = ""
  private var currentSecret: String = ""
  private var shouldStayConnected: Boolean = false
  private var reconnectAttempt: Int = 0
  private var lastPingSentMs: Long = 0L

  private val _connectionState = MutableStateFlow(ConnectionQuality.OFFLINE)
  val connectionState: StateFlow<ConnectionQuality> = _connectionState.asStateFlow()

  private val _latencyMs = MutableStateFlow(0)
  val latencyMs: StateFlow<Int> = _latencyMs.asStateFlow()

  private val _incomingEnvelopes = MutableSharedFlow<RealtimeEnvelope>(extraBufferCapacity = 128)
  val incomingEnvelopes: SharedFlow<RealtimeEnvelope> = _incomingEnvelopes.asSharedFlow()

  fun bindNetworkMonitor(context: Context) {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
    if (networkCallback != null) return
    val cb = object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) {
        if (shouldStayConnected && _connectionState.value == ConnectionQuality.OFFLINE) {
          scheduleReconnect(immediate = true)
        }
      }
      override fun onLost(network: Network) {
        _connectionState.value = ConnectionQuality.OFFLINE
      }
    }
    networkCallback = cb
    runCatching {
      val req = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
      cm.registerNetworkCallback(req, cb)
    }
  }

  fun connect(serverBaseUrl: String, deviceId: String, bearerToken: String, deviceSecret: String = "") {
    val wsBase = serverBaseUrl.trimEnd('/')
      .replace("https://", "wss://")
      .replace("http://", "ws://")
    currentUrl = "$wsBase/ws?deviceId=$deviceId"
    currentDeviceId = deviceId
    currentToken = bearerToken
    currentSecret = deviceSecret
    shouldStayConnected = true
    reconnectAttempt = 0
    openSocket()
  }

  fun disconnect() {
    shouldStayConnected = false
    reconnectJob?.cancel()
    heartbeatJob?.cancel()
    webSocket?.close(1000, "Client closed")
    webSocket = null
    _connectionState.value = ConnectionQuality.OFFLINE
    _latencyMs.value = 0
  }

  fun sendEnvelope(envelope: RealtimeEnvelope): Boolean {
    val json = OrbitJson.encodeToString(envelope)
    return webSocket?.send(json) ?: false
  }

  fun sendSignedCommand(command: RemoteCommand, targetDeviceId: String): Boolean {
    val signed = if (currentSecret.isNotBlank()) CommandSigner.signCommand(command, currentSecret) else command
    val envelope = RealtimeEnvelope(
      id = UUID.randomUUID().toString(),
      type = SignalType.COMMAND,
      sessionId = signed.sessionId,
      fromDeviceId = currentDeviceId,
      toDeviceId = targetDeviceId,
      timestampMs = System.currentTimeMillis(),
      nonce = CommandSigner.generateNonce(),
      payloadJson = OrbitJson.encodeToString(signed)
    )
    return sendEnvelope(envelope)
  }

  private fun openSocket() {
    webSocket?.cancel()
    if (currentUrl.isBlank()) return
    val req = Request.Builder()
      .url(currentUrl)
      .apply {
        if (currentToken.isNotBlank()) header("Authorization", "Bearer $currentToken")
        header("X-Orbit-Device-Id", currentDeviceId)
      }
      .build()

    webSocket = okHttpClient.newWebSocket(req, object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) {
        reconnectAttempt = 0
        _connectionState.value = ConnectionQuality.GOOD
        startHeartbeat()
      }

      override fun onMessage(webSocket: WebSocket, text: String) {
        runCatching { OrbitJson.decodeFromString<RealtimeEnvelope>(text) }.onSuccess { env ->
          if (env.type == SignalType.HEARTBEAT_PONG) {
            val rtt = (System.currentTimeMillis() - lastPingSentMs).toInt().coerceIn(1, 5000)
            _latencyMs.value = rtt
            _connectionState.value = when {
              rtt < 60 -> ConnectionQuality.EXCELLENT
              rtt < 150 -> ConnectionQuality.GOOD
              rtt < 350 -> ConnectionQuality.FAIR
              else -> ConnectionQuality.POOR
            }
          } else {
            scope.launch { _incomingEnvelopes.emit(env) }
          }
        }
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        _connectionState.value = ConnectionQuality.OFFLINE
        heartbeatJob?.cancel()
        if (shouldStayConnected) scheduleReconnect(immediate = false)
      }

      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        _connectionState.value = ConnectionQuality.OFFLINE
        heartbeatJob?.cancel()
        if (shouldStayConnected && code != 1000) scheduleReconnect(immediate = false)
      }
    })
  }

  private fun startHeartbeat() {
    heartbeatJob?.cancel()
    heartbeatJob = scope.launch {
      while (isActive && shouldStayConnected) {
        lastPingSentMs = System.currentTimeMillis()
        val ping = RealtimeEnvelope(
          id = UUID.randomUUID().toString(),
          type = SignalType.HEARTBEAT_PING,
          fromDeviceId = currentDeviceId,
          timestampMs = lastPingSentMs,
          nonce = CommandSigner.generateNonce(),
          payloadJson = """{"ts":$lastPingSentMs}"""
        )
        sendEnvelope(ping)
        delay(8_000L)
      }
    }
  }

  private fun scheduleReconnect(immediate: Boolean) {
    reconnectJob?.cancel()
    reconnectJob = scope.launch {
      val delayMs = if (immediate) 300L else min(30_000L, 1_000L * (1 shl reconnectAttempt.coerceAtMost(5)))
      reconnectAttempt++
      delay(delayMs)
      if (shouldStayConnected) openSocket()
    }
  }
}

class ChunkedFileTransferManager(private val api: OrbitApiClient) {
  suspend fun uploadBytesResumable(
    deviceId: String,
    fileName: String,
    mimeType: String,
    bytes: ByteArray,
    chunkSize: Int = 65_536,
    isPaused: () -> Boolean = { false },
    onProgress: (FileTransferRecord) -> Unit
  ): Result<FileTransferRecord> = runCatching {
    val sha = OrbitCryptoUtils.sha256Hex(bytes)
    var record = api.initFileTransfer(
      InitTransferRequest(
        deviceId = deviceId,
        direction = "UPLOAD",
        fileName = fileName,
        mimeType = mimeType,
        totalBytes = bytes.size.toLong(),
        chunkSize = chunkSize,
        expectedSha256 = sha
      )
    ).getOrThrow()
    onProgress(record)

    var offset = record.transferredBytes.toInt()
    while (offset < bytes.size) {
      while (isPaused()) {
        delay(250L)
      }
      val end = (offset + chunkSize).coerceAtMost(bytes.size)
      val slice = bytes.copyOfRange(offset, end)
      val b64 = android.util.Base64.encodeToString(slice, android.util.Base64.NO_WRAP)
      record = api.uploadFileChunk(
        record.id,
        TransferChunkRequest(offsetBytes = offset.toLong(), dataBase64 = b64)
      ).getOrThrow()
      offset = end
      onProgress(record)
    }

    val finalized = api.finalizeFileTransfer(record.id).getOrThrow()
    onProgress(finalized)
    finalized
  }
}
