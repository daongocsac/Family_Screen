package com.example.localserver

import android.content.Context
import android.os.Build
import com.example.data.local.DiagnosticLogBuffer
import com.example.data.local.SettingsStore
import com.example.data.model.FamilyMessage
import com.example.data.model.MessagePriority
import com.example.service.ScreenStateTracker
import com.example.service.WatchSessionTracker
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class LocalServerStatus(
    val running: Boolean = false,
    val ipAddress: String? = null,
    val port: Int = 8080,
    val pairedPhones: Int = 0
) {
    val baseUrl: String
        get() = if (!ipAddress.isNullOrBlank()) "http://$ipAddress:$port" else ""
}

/**
 * Lightweight zero-dependency HTTP/1.1 server embedded right inside the TV app.
 * Serves the exact same Family Screen phone web UI from assets/sender/ and handles
 * local Wi-Fi pairing, text/photo messaging, watch-time sync, dismiss, and delete.
 */
class LocalHttpServer(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val senderStore: LocalSenderStore,
    private val logger: DiagnosticLogBuffer,
    private val getRecentMessages: suspend () -> List<FamilyMessage>,
    private val onMessageReceived: suspend (FamilyMessage) -> Unit,
    private val onDismissRequested: (String?) -> Unit,
    private val onDeleteMessage: suspend (String) -> Unit,
    private val onClearAllMessages: suspend () -> Unit,
    private val onStatusChanged: (LocalServerStatus) -> Unit
) {
    private val tag = "FS_LOCAL"
    private val running = AtomicBoolean(false)
    private val seqCounter = AtomicLong(System.currentTimeMillis() / 1000)

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    @Volatile
    var activePort: Int = 8080
        private set

    fun isRunning(): Boolean = running.get()

    fun currentStatus(): LocalServerStatus = LocalServerStatus(
        running = running.get(),
        ipAddress = LocalNetworkHelper.getLocalIpv4Address(),
        port = activePort,
        pairedPhones = senderStore.countSenders()
    )

    @Synchronized
    fun start(preferredPort: Int = 8080) {
        if (running.get()) {
            onStatusChanged(currentStatus())
            return
        }
        val candidates = listOf(preferredPort, 8081, 8082, 8888).distinct()
        var bound: ServerSocket? = null
        for (port in candidates) {
            bound = runCatching {
                ServerSocket(port, 24, InetAddress.getByName("0.0.0.0")).apply {
                    reuseAddress = true
                }
            }.getOrNull()
            if (bound != null) {
                activePort = port
                break
            }
        }
        if (bound == null) {
            logger.error(tag, "Không mở được cổng máy chủ Wi-Fi nội bộ")
            onStatusChanged(LocalServerStatus(running = false, ipAddress = LocalNetworkHelper.getLocalIpv4Address(), port = preferredPort))
            return
        }
        serverSocket = bound
        workerPool = Executors.newFixedThreadPool(8)
        running.set(true)
        val status = currentStatus()
        logger.info(tag, "Đã bật máy chủ Wi-Fi nội bộ tại ${status.baseUrl.ifBlank { "cổng $activePort" }}")
        onStatusChanged(status)

        acceptThread = Thread({
            while (running.get()) {
                try {
                    val socket = bound.accept()
                    workerPool?.execute { handleClient(socket) }
                } catch (e: Exception) {
                    if (running.get()) {
                        logger.warn(tag, "Lỗi nhận kết nối nội bộ: ${e.message}")
                    }
                }
            }
        }, "FamilyScreenLocalHttp").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        acceptThread = null
        logger.info(tag, "Đã tắt máy chủ Wi-Fi nội bộ")
        onStatusChanged(LocalServerStatus(running = false, ipAddress = LocalNetworkHelper.getLocalIpv4Address(), port = activePort))
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 15_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullTarget = parts[1]
            val qIdx = fullTarget.indexOf('?')
            val rawPath = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
            val queryParams = if (qIdx >= 0) parseQuery(fullTarget.substring(qIdx + 1)) else emptyMap()

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            if (method == "OPTIONS") {
                writeResponse(output, 204, "No Content", "text/plain", ByteArray(0))
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
            val bodyBytes = if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)

            try {
                route(method, rawPath, queryParams, headers, bodyBytes, output)
            } catch (e: Exception) {
                logger.warn(tag, "Lỗi xử lý $method $rawPath: ${e.message}")
                writeJson(output, 500, JSONObject().put("error", "Có lỗi xử lý trên TV, bạn thử lại nhé."))
            }
        }
    }

    private fun route(
        method: String,
        path: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        body: ByteArray,
        out: OutputStream
    ) {
        when {
            method == "GET" && path == "/api/health" -> {
                val count = runBlocking { getRecentMessages().size }
                writeJson(
                    out,
                    200,
                    JSONObject()
                        .put("ok", true)
                        .put("mode", "local")
                        .put("onlineTvs", 1)
                        .put("totalDevices", 1)
                        .put("totalMessages", count)
                        .put("storage", "tv_local")
                        .put("ts", System.currentTimeMillis())
                )
            }

            method == "POST" && path == "/api/pair/claim" -> handlePairClaim(body, out)

            method == "POST" && path == "/api/media" -> handleMediaUpload(headers, body, out)

            method == "GET" && path.startsWith("/api/media/") -> {
                val mediaId = path.removePrefix("/api/media/").trim()
                handleMediaGet(mediaId, query, headers, out)
            }

            method == "POST" && path == "/api/messages" -> handleCreateMessage(headers, body, out)

            method == "GET" && path == "/api/messages" -> handleListMessages(headers, query, out)

            method == "DELETE" && path == "/api/messages" -> handleClearMessages(headers, out)

            method == "GET" && path == "/api/view-stats" -> handleViewStats(headers, query, out)

            method == "POST" && path.startsWith("/api/messages/") && path.endsWith("/dismiss") -> {
                if (authenticateSender(headers, query) == null) {
                    writeJson(out, 401, JSONObject().put("error", "Chưa xác thực điện thoại."))
                    return
                }
                val id = path.removePrefix("/api/messages/").removeSuffix("/dismiss").trim()
                onDismissRequested(id.takeIf { it.isNotBlank() })
                writeJson(out, 200, JSONObject().put("ok", true).put("tvOnline", true))
            }

            method == "DELETE" && path.startsWith("/api/messages/") -> {
                if (authenticateSender(headers, query) == null) {
                    writeJson(out, 401, JSONObject().put("error", "Chưa xác thực điện thoại."))
                    return
                }
                val id = path.removePrefix("/api/messages/").trim()
                runBlocking { onDeleteMessage(id) }
                writeJson(out, 200, JSONObject().put("ok", true).put("deletedId", id))
            }

            method == "GET" && !path.startsWith("/api/") -> serveStaticAsset(path, out)

            else -> writeJson(out, 404, JSONObject().put("error", "Không tìm thấy đường dẫn."))
        }
    }

    private fun handlePairClaim(body: ByteArray, out: OutputStream) {
        val json = runCatching { JSONObject(body.toString(Charsets.UTF_8)) }.getOrNull() ?: JSONObject()
        val pairCode = json.optString("pairCode").replace(Regex("\\D"), "").trim()
        val senderName = json.optString("senderName", "Bố mẹ").trim().take(40).ifBlank { "Bố mẹ" }
        val settings = runBlocking { settingsStore.getSnapshot() }
        val expectedCode = settings.localPairCode.ifBlank { runBlocking { settingsStore.ensureLocalPairCode() } }

        if (pairCode.length != 6 || pairCode != expectedCode) {
            writeJson(out, 403, JSONObject().put("error", "Mã 6 số chưa đúng. Hãy nhìn lại màn hình TV nhé."))
            return
        }

        val sender = senderStore.registerSender(senderName)
        val deviceId = runBlocking { settingsStore.ensureDeviceId() }
        logger.info(tag, "${sender.senderName} đã kết nối qua Wi-Fi nội bộ")
        onStatusChanged(currentStatus())

        val resp = JSONObject()
            .put("senderId", sender.senderId)
            .put("senderName", sender.senderName)
            .put("senderToken", sender.senderToken)
            .put(
                "device",
                JSONObject()
                    .put("deviceId", deviceId)
                    .put("deviceName", settings.deviceName)
                    .put("deviceModel", Build.MODEL ?: "Android TV")
                    .put("online", true)
            )
        writeJson(out, 200, resp)
    }

    private fun handleMediaUpload(headers: Map<String, String>, body: ByteArray, out: OutputStream) {
        if (authenticateSender(headers, emptyMap()) == null) {
            writeJson(out, 401, JSONObject().put("error", "Chưa xác thực điện thoại."))
            return
        }
        val contentType = headers["content-type"].orEmpty()
        val boundaryMatch = BOUNDARY_REGEX.find(contentType)
        if (boundaryMatch == null) {
            writeJson(out, 400, JSONObject().put("error", "Dữ liệu ảnh chưa hợp lệ."))
            return
        }
        val boundary = boundaryMatch.groupValues[1].trim().removeSurrounding("\"")
        val extracted = extractMultipartImage(body, boundary)
        if (extracted == null || extracted.first.isEmpty()) {
            writeJson(out, 400, JSONObject().put("error", "Không đọc được file ảnh tải lên."))
            return
        }
        val (imgBytes, ext) = extracted
        val (mediaId, _) = senderStore.saveMedia(imgBytes, ext)
        writeJson(
            out,
            200,
            JSONObject()
                .put("mediaId", mediaId)
                .put("sizeBytes", imgBytes.size)
                .put("previewUrl", "/api/media/$mediaId?token=${senderStore.mediaAccessToken}")
        )
    }

    private fun handleMediaGet(
        mediaId: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        out: OutputStream
    ) {
        val tokenOk = query["token"] == senderStore.mediaAccessToken || authenticateSender(headers, query) != null
        if (!tokenOk) {
            writeJson(out, 403, JSONObject().put("error", "Không có quyền xem ảnh này."))
            return
        }
        val file = senderStore.findMediaFile(mediaId)
        if (file == null || !file.exists()) {
            writeJson(out, 404, JSONObject().put("error", "Không tìm thấy ảnh."))
            return
        }
        val mime = when (file.extension.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        writeResponse(out, 200, "OK", mime, file.readBytes(), cacheControl = "private, max-age=300")
    }

    private fun handleCreateMessage(headers: Map<String, String>, body: ByteArray, out: OutputStream) {
        val sender = authenticateSender(headers, emptyMap())
        if (sender == null) {
            writeJson(out, 401, JSONObject().put("error", "Chưa xác thực điện thoại."))
            return
        }
        val json = runCatching { JSONObject(body.toString(Charsets.UTF_8)) }.getOrNull() ?: JSONObject()
        val text = json.optString("text").trim().take(500)
        val mediaId = json.optString("mediaId").takeIf { it.isNotBlank() && it != "null" }
        val priorityStr = json.optString("priority", "NORMAL")
        val priority = if (priorityStr.equals("IMPORTANT", ignoreCase = true)) {
            MessagePriority.IMPORTANT
        } else {
            MessagePriority.NORMAL
        }
        val durationSeconds = json.optInt("durationSeconds", 30).coerceIn(5, 3600)
        val turnOffTvAfter = json.optBoolean("turnOffTvAfter", false)
        val effectiveSender = json.optString("senderName").trim().take(40).ifBlank { sender.senderName }

        if (text.isBlank() && mediaId == null) {
            writeJson(out, 400, JSONObject().put("error", "Hãy nhập tin nhắn hoặc chọn ảnh trước khi gửi."))
            return
        }

        val localFile = mediaId?.let { senderStore.findMediaFile(it) }
        val overlayImageUrl = localFile?.let { "file://${it.absolutePath}" }
        val msgId = "local-${UUID.randomUUID().toString().take(10)}"
        val now = System.currentTimeMillis()
        val msg = FamilyMessage(
            id = msgId,
            serverSeq = seqCounter.incrementAndGet(),
            senderName = effectiveSender,
            body = text.ifBlank { "Hình ảnh từ gia đình" },
            imageUrl = overlayImageUrl,
            priority = priority,
            createdAtMs = now,
            displayedAtMs = now,
            isLocalTest = false,
            durationSeconds = durationSeconds,
            turnOffTvAfter = turnOffTvAfter
        )

        runBlocking { onMessageReceived(msg) }
        logger.info(tag, "$effectiveSender gửi tin nội bộ (${durationSeconds}s${if (turnOffTvAfter) ", tắt TV" else ""})")

        writeJson(
            out,
            201,
            JSONObject()
                .put("message", msgToPhoneJson(msg))
                .put("tvOnline", true)
                .put("tvSessionStartedAtMs", WatchSessionTracker.getSessionStartWallTimeMs())
        )
    }

    private fun handleListMessages(headers: Map<String, String>, query: Map<String, String>, out: OutputStream) {
        if (authenticateSender(headers, query) == null) {
            writeJson(out, 401, JSONObject().put("error", "Chưa xác thực điện thoại."))
            return
        }
        val list = runBlocking { getRecentMessages() }
        val arr = JSONArray()
        list.filter { !it.isLocalTest }.take(40).forEach { msg ->
            arr.put(msgToPhoneJson(msg))
        }
        writeJson(
            out,
            200,
            JSONObject()
                .put("messages", arr)
                .put("tvOnline", true)
                .put("tvSessionStartedAtMs", WatchSessionTracker.getSessionStartWallTimeMs())
        )
    }

    private fun handleViewStats(headers: Map<String, String>, query: Map<String, String>, out: OutputStream) {
        if (authenticateSender(headers, query) == null) {
            writeJson(out, 401, JSONObject().put("error", "Chưa xác thực điện thoại."))
            return
        }
        val from = query["from"]?.toLongOrNull()
        val to = query["to"]?.toLongOrNull()
        if (from == null || to == null || to <= from) {
            writeJson(out, 400, JSONObject().put("error", "Khoảng thời gian không hợp lệ."))
            return
        }
        ScreenStateTracker.init(context)
        ScreenStateTracker.refresh()
        val stats = ScreenStateTracker.stats(from, to)
        writeJson(
            out,
            200,
            JSONObject()
                .put("from", from)
                .put("to", to)
                .put("watchedMs", stats.watchedMs)
                .put("onSinceMs", stats.onSinceMs ?: JSONObject.NULL)
                .put("screenOff", stats.screenOff)
                .put("screenAware", true)
                .put("trackingSinceMs", stats.trackingSinceMs ?: JSONObject.NULL)
                .put("tvOnline", true)
        )
    }

    private fun handleClearMessages(headers: Map<String, String>, out: OutputStream) {
        if (authenticateSender(headers, emptyMap()) == null) {
            writeJson(out, 401, JSONObject().put("error", "Chưa xác thực điện thoại."))
            return
        }
        runBlocking { onClearAllMessages() }
        senderStore.clearAllMedia()
        writeJson(out, 200, JSONObject().put("ok", true))
    }

    private fun msgToPhoneJson(msg: FamilyMessage): JSONObject {
        val phoneImageUrl = msg.imageUrl?.let { raw ->
            if (raw.startsWith("file://")) {
                val mediaId = raw.substringAfterLast('/').substringBeforeLast('.')
                "/api/media/$mediaId?token=${senderStore.mediaAccessToken}"
            } else {
                raw
            }
        }
        return JSONObject()
            .put("id", msg.id)
            .put("seq", msg.serverSeq)
            .put("senderName", msg.senderName)
            .put("text", msg.body)
            .put("imageUrl", phoneImageUrl ?: JSONObject.NULL)
            .put("priority", msg.priority.name)
            .put("durationSeconds", msg.durationSeconds ?: 30)
            .put("turnOffTvAfter", msg.turnOffTvAfter)
            .put("status", if (msg.displayedAtMs != null) "DISPLAYED" else "SENT")
            .put("createdAtMs", msg.createdAtMs)
    }

    private fun serveStaticAsset(rawPath: String, out: OutputStream) {
        val assetName = when (rawPath) {
            "/", "/index.html" -> "index.html"
            "/styles.css" -> "styles.css"
            "/app.js" -> "app.js"
            "/icon.svg" -> "icon.svg"
            "/manifest.webmanifest" -> "manifest.webmanifest"
            "/sw.js" -> "sw.js"
            else -> "index.html"
        }
        val mime = when {
            assetName.endsWith(".html") -> "text/html; charset=utf-8"
            assetName.endsWith(".css") -> "text/css; charset=utf-8"
            assetName.endsWith(".js") -> "application/javascript; charset=utf-8"
            assetName.endsWith(".svg") -> "image/svg+xml"
            assetName.endsWith(".webmanifest") -> "application/manifest+json; charset=utf-8"
            else -> "application/octet-stream"
        }
        val bytes = runCatching {
            context.assets.open("sender/$assetName").use { it.readBytes() }
        }.getOrNull()
        if (bytes == null) {
            writeJson(out, 404, JSONObject().put("error", "Không tìm thấy giao diện gửi tin."))
            return
        }
        writeResponse(out, 200, "OK", mime, bytes)
    }

    private fun authenticateSender(headers: Map<String, String>, query: Map<String, String>): LocalSender? {
        val auth = headers["authorization"].orEmpty()
        val token = when {
            auth.startsWith("Bearer ", ignoreCase = true) -> auth.substring(7).trim()
            else -> query["token"].orEmpty().trim()
        }
        return senderStore.findByToken(token)
    }

    private fun extractMultipartImage(body: ByteArray, boundary: String): Pair<ByteArray, String>? {
        val sep = "--$boundary".toByteArray(Charsets.ISO_8859_1)
        val headerEndMarker = "\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        val pos = indexOfBytes(body, sep, 0)
        if (pos < 0) return null
        var partStart = pos
        while (partStart >= 0) {
            val contentStart = partStart + sep.size
            if (contentStart + 2 <= body.size && body[contentStart] == '-'.code.toByte() && body[contentStart + 1] == '-'.code.toByte()) {
                break
            }
            val headersStart = if (contentStart + 2 <= body.size && body[contentStart] == '\r'.code.toByte() && body[contentStart + 1] == '\n'.code.toByte()) {
                contentStart + 2
            } else {
                contentStart
            }
            val headerEnd = indexOfBytes(body, headerEndMarker, headersStart)
            if (headerEnd < 0) break
            val headerText = String(body, headersStart, headerEnd - headersStart, Charsets.UTF_8)
            val dataStart = headerEnd + headerEndMarker.size
            val nextBoundary = indexOfBytes(body, sep, dataStart)
            if (nextBoundary < 0) break
            var dataEnd = nextBoundary
            if (dataEnd >= 2 && body[dataEnd - 2] == '\r'.code.toByte() && body[dataEnd - 1] == '\n'.code.toByte()) {
                dataEnd -= 2
            }
            if (headerText.contains("name=\"image\"") || headerText.contains("filename=")) {
                val lower = headerText.lowercase()
                val ext = when {
                    lower.contains("image/png") || lower.contains(".png") -> "png"
                    lower.contains("image/webp") || lower.contains(".webp") -> "webp"
                    else -> "jpg"
                }
                return body.copyOfRange(dataStart, dataEnd) to ext
            }
            partStart = nextBoundary
        }
        return null
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, start: Int): Int {
        if (needle.isEmpty() || start + needle.size > haystack.size) return -1
        val limit = haystack.size - needle.size
        outer@ for (i in start..limit) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun readAsciiLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
            if (out.size() > 8192) break
            b = input.read()
        }
        return out.toString("ISO-8859-1")
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == count) buf else buf.copyOf(offset)
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault(pair.substring(0, idx))
            val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault(pair.substring(idx + 1))
            k to v
        }.toMap()
    }

    private fun writeJson(out: OutputStream, status: Int, json: JSONObject) {
        val reason = when (status) {
            200 -> "OK"
            201 -> "Created"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Error"
        }
        writeResponse(out, status, reason, "application/json; charset=utf-8", json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun writeResponse(
        out: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        bytes: ByteArray,
        cacheControl: String = "no-store"
    ) {
        val header = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: $cacheControl\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Content-Type, Authorization\r\n")
            append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    companion object {
        private const val MAX_BODY_BYTES = 7 * 1024 * 1024
        private val BOUNDARY_REGEX = Regex("boundary=([^;]+)", RegexOption.IGNORE_CASE)
    }
}
