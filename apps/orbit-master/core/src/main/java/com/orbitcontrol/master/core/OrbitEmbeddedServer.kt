package com.orbitcontrol.master.core

import android.content.Context
import android.util.Base64
import com.orbitcontrol.shared.models.*
import com.orbitcontrol.shared.network.*
import kotlinx.serialization.encodeToString
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object OrbitEmbeddedServer {
  private val startLock = Any()
  private val executor = Executors.newCachedThreadPool()
  private val wsPeers = ConcurrentHashMap<String, WsPeer>()

  @Volatile private var serverSocket: ServerSocket? = null
  @Volatile private var store: OrbitEmbeddedStore? = null
  @Volatile private var boundPort: Int = 8443

  private data class WsPeer(
    val deviceId: String,
    val userId: String,
    val socket: Socket,
    val out: OutputStream
  )

  fun currentPort(): Int = boundPort

  fun loopbackBaseUrl(): String = "http://127.0.0.1:$boundPort"

  fun lanBaseUrl(): String? = OrbitNetworkUtils.detectLanIpAddress()?.let { "http://$it:$boundPort" }

  fun ensureStarted(context: Context): Int {
    synchronized(startLock) {
      val existing = serverSocket
      if (existing != null && !existing.isClosed) {
        return boundPort
      }
      if (store == null) {
        store = OrbitEmbeddedStore(context.applicationContext)
      }
      val ss = runCatching {
        ServerSocket().apply {
          reuseAddress = true
          bind(InetSocketAddress(8443))
        }
      }.getOrElse {
        ServerSocket().apply {
          reuseAddress = true
          bind(InetSocketAddress(0))
        }
      }
      serverSocket = ss
      boundPort = ss.localPort
      executor.execute { acceptLoop(ss) }
      return boundPort
    }
  }

  private fun acceptLoop(ss: ServerSocket) {
    while (!ss.isClosed) {
      val client = runCatching { ss.accept() }.getOrNull() ?: break
      executor.execute { handleConnection(client) }
    }
  }

  private fun handleConnection(socket: Socket) {
    val st = store ?: run {
      runCatching { socket.close() }
      return
    }
    try {
      val input = BufferedInputStream(socket.getInputStream())
      val output = socket.getOutputStream()

      val requestLine = readLineCrlf(input) ?: return
      val parts = requestLine.split(" ")
      if (parts.size < 2) return
      val method = parts[0].uppercase()
      val fullTarget = parts[1]

      val headers = mutableMapOf<String, String>()
      while (true) {
        val line = readLineCrlf(input) ?: break
        if (line.isEmpty()) break
        val colon = line.indexOf(':')
        if (colon > 0) {
          headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
      }

      if (headers["upgrade"]?.equals("websocket", ignoreCase = true) == true) {
        handleWebSocketUpgrade(st, socket, input, output, fullTarget, headers)
        return
      }

      val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 8 * 1024 * 1024) ?: 0
      val bodyBytes = if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
      val bodyText = bodyBytes.toString(Charsets.UTF_8)

      val qIndex = fullTarget.indexOf('?')
      val path = if (qIndex >= 0) fullTarget.substring(0, qIndex) else fullTarget
      val query = if (qIndex >= 0) parseQuery(fullTarget.substring(qIndex + 1)) else emptyMap()

      val (status, json) = routeHttp(st, method, path, query, headers, bodyText)
      writeHttpJson(output, status, json)
      socket.close()
    } catch (_: Throwable) {
      runCatching { socket.close() }
    }
  }

  private fun routeHttp(
    st: OrbitEmbeddedStore,
    method: String,
    path: String,
    query: Map<String, String>,
    headers: Map<String, String>,
    bodyText: String
  ): Pair<Int, String> {
    if (method == "GET" && path == "/health") {
      return 200 to """{"status":"ok","service":"orbit-embedded-server","connectedDevices":${wsPeers.size}}"""
    }
    if (method == "POST" && path == "/api/v1/auth/register") {
      val req = OrbitJson.decodeFromString<RegisterRequest>(bodyText)
      return st.register(req)
    }
    if (method == "POST" && path == "/api/v1/auth/login") {
      val req = OrbitJson.decodeFromString<LoginRequest>(bodyText)
      return st.login(req)
    }
    if (method == "POST" && path == "/api/v1/pairing/claim") {
      val req = OrbitJson.decodeFromString<PairingClaimRequest>(bodyText)
      return st.claimPairing(req)
    }

    val userId = st.resolveUserIdFromAuthHeader(headers["authorization"])
      ?: return 401 to OrbitJson.encodeToString(ApiErrorResponse("Authentication required"))

    return when {
      method == "POST" && path == "/api/v1/pairing/tokens" -> {
        val req = OrbitJson.decodeFromString<CreatePairingTokenRequest>(bodyText)
        val advertised = lanBaseUrl() ?: loopbackBaseUrl()
        st.createPairingToken(userId, req, advertised)
      }
      method == "POST" && path == "/api/v1/pairing/approve" -> {
        val req = OrbitJson.decodeFromString<PairingApprovalRequest>(bodyText)
        st.approvePairing(userId, req)
      }
      method == "POST" && path == "/api/v1/devices/register" -> {
        val dev = OrbitJson.decodeFromString<DeviceRecord>(bodyText)
        st.registerDevice(userId, dev)
      }
      method == "GET" && path == "/api/v1/devices" -> st.listDevices(userId)
      path.startsWith("/api/v1/devices/") && path.endsWith("/snapshot") && method == "POST" -> {
        val deviceId = URLDecoder.decode(path.removePrefix("/api/v1/devices/").removeSuffix("/snapshot"), "UTF-8")
        val req = OrbitJson.decodeFromString<DeviceSnapshotUpdateRequest>(bodyText)
        st.updateSnapshot(userId, deviceId, req)
      }
      path.startsWith("/api/v1/devices/") && path.endsWith("/policies") -> {
        val deviceId = URLDecoder.decode(path.removePrefix("/api/v1/devices/").removeSuffix("/policies"), "UTF-8")
        if (method == "GET") st.getPolicy(userId, deviceId)
        else st.savePolicy(userId, deviceId, OrbitJson.decodeFromString<DevicePolicyConfig>(bodyText))
      }
      path.startsWith("/api/v1/devices/") -> {
        val deviceId = URLDecoder.decode(path.removePrefix("/api/v1/devices/"), "UTF-8")
        when (method) {
          "GET" -> st.getDevice(userId, deviceId)
          "DELETE" -> {
            sendToDevice(
              deviceId,
              OrbitJson.encodeToString(
                RealtimeEnvelope(
                  id = UUID.randomUUID().toString(),
                  type = SignalType.SESSION_STATE_CHANGED,
                  fromDeviceId = "orbit-embedded-server",
                  toDeviceId = deviceId,
                  timestampMs = System.currentTimeMillis(),
                  nonce = UUID.randomUUID().toString(),
                  payloadJson = """{"action":"UNPAIRED"}"""
                )
              )
            )
            st.deleteDevice(userId, deviceId)
          }
          else -> 404 to OrbitJson.encodeToString(ApiErrorResponse("Not Found"))
        }
      }
      method == "POST" && path == "/api/v1/sessions/start" -> {
        val req = OrbitJson.decodeFromString<StartSessionRequest>(bodyText)
        val res = st.startSession(userId, req)
        if (res.first == 201) {
          sendToDevice(
            req.nodeDeviceId,
            OrbitJson.encodeToString(
              RealtimeEnvelope(
                id = UUID.randomUUID().toString(),
                type = SignalType.SESSION_STATE_CHANGED,
                fromDeviceId = req.masterDeviceId,
                toDeviceId = req.nodeDeviceId,
                timestampMs = System.currentTimeMillis(),
                nonce = UUID.randomUUID().toString(),
                payloadJson = res.second
              )
            )
          )
        }
        res
      }
      method == "POST" && path.startsWith("/api/v1/sessions/") && path.endsWith("/stop") -> {
        val sessionId = URLDecoder.decode(path.removePrefix("/api/v1/sessions/").removeSuffix("/stop"), "UTF-8")
        val res = st.stopSession(userId, sessionId)
        if (res.first == 200) {
          broadcastToUser(
            userId,
            OrbitJson.encodeToString(
              RealtimeEnvelope(
                id = UUID.randomUUID().toString(),
                type = SignalType.SESSION_STATE_CHANGED,
                sessionId = sessionId,
                fromDeviceId = "orbit-embedded-server",
                timestampMs = System.currentTimeMillis(),
                nonce = UUID.randomUUID().toString(),
                payloadJson = res.second
              )
            ),
            excludeDeviceId = null
          )
        }
        res
      }
      method == "GET" && path == "/api/v1/sessions" -> st.listSessions(userId)
      method == "POST" && path == "/api/v1/files/transfers" -> {
        st.initTransfer(userId, OrbitJson.decodeFromString<InitTransferRequest>(bodyText))
      }
      method == "POST" && path.startsWith("/api/v1/files/transfers/") && path.endsWith("/chunk") -> {
        val id = URLDecoder.decode(path.removePrefix("/api/v1/files/transfers/").removeSuffix("/chunk"), "UTF-8")
        st.uploadChunk(id, OrbitJson.decodeFromString<TransferChunkRequest>(bodyText))
      }
      method == "POST" && path.startsWith("/api/v1/files/transfers/") && path.endsWith("/finalize") -> {
        val id = URLDecoder.decode(path.removePrefix("/api/v1/files/transfers/").removeSuffix("/finalize"), "UTF-8")
        st.finalizeTransfer(userId, id)
      }
      method == "GET" && path == "/api/v1/files/transfers" -> st.listTransfers(query["deviceId"])
      method == "GET" && path == "/api/v1/notifications" -> st.listNotifications(userId)
      method == "POST" && path == "/api/v1/notifications" -> {
        st.pushNotification(userId, OrbitJson.decodeFromString<OrbitNotificationRecord>(bodyText))
      }
      method == "GET" && path == "/api/v1/audit-logs" -> st.listAuditLogs(userId)
      method == "GET" && path == "/api/v1/settings" -> st.getSettings(userId)
      method == "POST" && path == "/api/v1/settings" -> {
        st.saveSettings(userId, OrbitJson.decodeFromString<UserSettingsRecord>(bodyText))
      }
      else -> 404 to OrbitJson.encodeToString(ApiErrorResponse("Not Found"))
    }
  }

  private fun handleWebSocketUpgrade(
    st: OrbitEmbeddedStore,
    socket: Socket,
    input: BufferedInputStream,
    output: OutputStream,
    fullTarget: String,
    headers: Map<String, String>
  ) {
    val qIndex = fullTarget.indexOf('?')
    val query = if (qIndex >= 0) parseQuery(fullTarget.substring(qIndex + 1)) else emptyMap()
    val deviceId = query["deviceId"] ?: headers["x-orbit-device-id"].orEmpty()
    val userId = st.resolveUserIdFromAuthHeader(headers["authorization"])
    val wsKey = headers["sec-websocket-key"]

    if (userId == null || deviceId.isBlank() || wsKey.isNullOrBlank()) {
      output.write("HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n".toByteArray())
      output.flush()
      socket.close()
      return
    }

    val accept = Base64.encodeToString(
      MessageDigest.getInstance("SHA-1").digest("${wsKey}258EAFA5-E914-47DA-95CA-C5AB0DC85B11".toByteArray()),
      Base64.NO_WRAP
    )
    val handshake = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
    output.write(handshake.toByteArray(Charsets.US_ASCII))
    output.flush()

    val peer = WsPeer(deviceId, userId, socket, output)
    wsPeers.put(deviceId, peer)?.let { old -> runCatching { old.socket.close() } }
    st.updateDeviceOnline(deviceId, true)

    try {
      while (!socket.isClosed) {
        val frame = readWebSocketFrame(input) ?: break
        when (frame.first) {
          0x8 -> break
          0x9 -> writeWebSocketFrame(output, 0xA, frame.second)
          0x1, 0x2 -> onWsMessage(st, peer, frame.second.toString(Charsets.UTF_8))
        }
      }
    } finally {
      wsPeers.remove(deviceId, peer)
      st.updateDeviceOnline(deviceId, false)
      runCatching { socket.close() }
    }
  }

  private fun onWsMessage(st: OrbitEmbeddedStore, peer: WsPeer, text: String) {
    val env = runCatching { OrbitJson.decodeFromString<RealtimeEnvelope>(text) }.getOrNull() ?: return
    if (env.type == SignalType.HEARTBEAT_PING) {
      val pong = RealtimeEnvelope(
        id = UUID.randomUUID().toString(),
        type = SignalType.HEARTBEAT_PONG,
        fromDeviceId = "orbit-embedded-server",
        toDeviceId = peer.deviceId,
        timestampMs = System.currentTimeMillis(),
        nonce = UUID.randomUUID().toString(),
        payloadJson = env.payloadJson
      )
      sendToDevice(peer.deviceId, OrbitJson.encodeToString(pong))
      return
    }
    val relayed = OrbitJson.encodeToString(env.copy(fromDeviceId = peer.deviceId))
    val target = env.toDeviceId
    if (!target.isNullOrBlank()) {
      if (st.isDeviceOwnedBy(peer.userId, target)) {
        sendToDevice(target, relayed)
      }
    } else {
      broadcastToUser(peer.userId, relayed, excludeDeviceId = peer.deviceId)
    }
  }

  private fun sendToDevice(deviceId: String, text: String) {
    val peer = wsPeers[deviceId] ?: return
    runCatching {
      synchronized(peer.out) {
        writeWebSocketFrame(peer.out, 0x1, text.toByteArray(Charsets.UTF_8))
      }
    }
  }

  private fun broadcastToUser(userId: String, text: String, excludeDeviceId: String?) {
    val bytes = text.toByteArray(Charsets.UTF_8)
    for (peer in wsPeers.values) {
      if (peer.userId == userId && peer.deviceId != excludeDeviceId) {
        runCatching {
          synchronized(peer.out) { writeWebSocketFrame(peer.out, 0x1, bytes) }
        }
      }
    }
  }

  private fun writeHttpJson(out: OutputStream, status: Int, json: String) {
    val reason = when (status) {
      200 -> "OK"
      201 -> "Created"
      400 -> "Bad Request"
      401 -> "Unauthorized"
      403 -> "Forbidden"
      404 -> "Not Found"
      409 -> "Conflict"
      410 -> "Gone"
      else -> "Error"
    }
    val body = json.toByteArray(Charsets.UTF_8)
    val head = "HTTP/1.1 $status $reason\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
    out.write(head.toByteArray(Charsets.US_ASCII))
    out.write(body)
    out.flush()
  }

  private fun readLineCrlf(input: InputStream): String? {
    val baos = ByteArrayOutputStream()
    var prev = -1
    while (true) {
      val b = input.read()
      if (b == -1) return if (baos.size() == 0) null else baos.toString("UTF-8")
      if (b == '\n'.code) {
        val raw = baos.toByteArray()
        val len = if (prev == '\r'.code && raw.isNotEmpty()) raw.size - 1 else raw.size
        return String(raw, 0, len, Charsets.UTF_8)
      }
      baos.write(b)
      prev = b
    }
  }

  private fun readExactBytes(input: InputStream, count: Int): ByteArray {
    val buf = ByteArray(count)
    var readTotal = 0
    while (readTotal < count) {
      val n = input.read(buf, readTotal, count - readTotal)
      if (n <= 0) break
      readTotal += n
    }
    return if (readTotal == count) buf else buf.copyOf(readTotal)
  }

  private fun readWebSocketFrame(input: InputStream): Pair<Int, ByteArray>? {
    val b0 = input.read()
    val b1 = input.read()
    if (b0 < 0 || b1 < 0) return null
    val opcode = b0 and 0x0F
    val masked = (b1 and 0x80) != 0
    var len = (b1 and 0x7F).toLong()
    if (len == 126L) {
      val ext = readExactBytes(input, 2)
      if (ext.size < 2) return null
      len = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
    } else if (len == 127L) {
      val ext = readExactBytes(input, 8)
      if (ext.size < 8) return null
      len = 0L
      for (i in 0 until 8) len = (len shl 8) or (ext[i].toInt() and 0xFF).toLong()
    }
    if (len < 0 || len > 8 * 1024 * 1024) return null
    val mask = if (masked) readExactBytes(input, 4) else ByteArray(0)
    val payload = readExactBytes(input, len.toInt())
    if (masked && mask.size == 4) {
      for (i in payload.indices) {
        payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
      }
    }
    return opcode to payload
  }

  private fun writeWebSocketFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
    out.write(0x80 or (opcode and 0x0F))
    when {
      payload.size < 126 -> out.write(payload.size)
      payload.size < 65536 -> {
        out.write(126)
        out.write((payload.size shr 8) and 0xFF)
        out.write(payload.size and 0xFF)
      }
      else -> {
        out.write(127)
        val len = payload.size.toLong()
        for (shift in 56 downTo 0 step 8) {
          out.write(((len ushr shift) and 0xFF).toInt())
        }
      }
    }
    out.write(payload)
    out.flush()
  }

  private fun parseQuery(raw: String): Map<String, String> =
    raw.split("&").mapNotNull { pair ->
      val idx = pair.indexOf('=')
      if (idx <= 0) null
      else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
    }.toMap()
}
