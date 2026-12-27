package com.example.data.remote

import com.example.data.local.DiagnosticLogBuffer
import com.example.data.model.ConnectionState
import com.example.data.model.FamilyMessage
import com.example.data.model.MessagePriority
import com.example.data.model.WsEnvelopeDto
import com.example.service.ScreenStateTracker
import com.example.service.WatchSessionTracker
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.random.Random

sealed interface WsIncomingEvent {
    data class MessageReceived(val message: FamilyMessage) : WsIncomingEvent
    data class DismissRequested(val messageId: String?) : WsIncomingEvent
    data class PairConfirmed(val deviceId: String, val deviceToken: String) : WsIncomingEvent
}

class WebSocketManager(
    private val scope: CoroutineScope,
    private val logger: DiagnosticLogBuffer,
    private val sinceSeqProvider: suspend () -> Long
) {
    private val tag = "FS_WS"
    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    private val adapter = moshi.adapter(WsEnvelopeDto::class.java)

    private val client = OkHttpClient.Builder()
        .connectionSpecs(
            listOf(
                ConnectionSpec.MODERN_TLS,
                ConnectionSpec.COMPATIBLE_TLS,
                ConnectionSpec.CLEARTEXT
            )
        )
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _reconnectAttempt = MutableStateFlow(0)
    val reconnectAttempt: StateFlow<Int> = _reconnectAttempt.asStateFlow()

    private val _events = MutableSharedFlow<WsIncomingEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<WsIncomingEvent> = _events.asSharedFlow()

    private var activeSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var targetUrl: String = ""
    private var authToken: String = ""
    private var shouldStayConnected: Boolean = false

    fun connectForPairing(rawUrl: String, pairToken: String) {
        val wsBase = ServerUrlNormalizer.toWsBaseUrl(rawUrl)
        if (wsBase.isBlank() || pairToken.isBlank()) {
            _lastError.value = "Thiếu thông tin ghép nối."
            return
        }
        val sep = if (wsBase.contains("?")) "&" else "?"
        targetUrl = "$wsBase${sep}pairToken=$pairToken"
        authToken = ""
        shouldStayConnected = true
        _reconnectAttempt.value = 0
        reconnectJob?.cancel()
        openSocket()
    }

    fun connect(url: String, token: String = "") {
        val wsBase = ServerUrlNormalizer.toWsBaseUrl(url)
        if (wsBase.isEmpty()) {
            _lastError.value = "Chưa nhập địa chỉ máy chủ."
            _connectionState.value = ConnectionState.DISCONNECTED
            shouldStayConnected = false
            return
        }
        if (!wsBase.startsWith("ws://", ignoreCase = true) &&
            !wsBase.startsWith("wss://", ignoreCase = true)
        ) {
            _lastError.value = "Địa chỉ máy chủ chưa đúng."
            _connectionState.value = ConnectionState.ERROR
            logger.warn(tag, "URL không hợp lệ: $wsBase")
            return
        }

        val cleanToken = token.trim()
        targetUrl = if (cleanToken.isNotEmpty() && !wsBase.contains("token=")) {
            val sep = if (wsBase.contains("?")) "&" else "?"
            "$wsBase${sep}token=${java.net.URLEncoder.encode(cleanToken, "UTF-8")}"
        } else {
            wsBase
        }
        authToken = cleanToken
        shouldStayConnected = true
        _reconnectAttempt.value = 0
        reconnectJob?.cancel()
        openSocket()
    }

    fun disconnect(reason: String = "Người dùng ngắt kết nối") {
        shouldStayConnected = false
        reconnectJob?.cancel()
        _reconnectAttempt.value = 0
        activeSocket?.close(1000, reason)
        activeSocket = null
        _connectionState.value = ConnectionState.DISCONNECTED
        _lastError.value = null
        logger.info(tag, "Đã ngắt WebSocket: $reason")
    }

    fun reconnectNowIfDesired(trigger: String) {
        if (!shouldStayConnected || targetUrl.isBlank()) return
        if (_connectionState.value == ConnectionState.CONNECTED ||
            _connectionState.value == ConnectionState.CONNECTING
        ) {
            return
        }
        logger.info(tag, "Thử kết nối lại ngay ($trigger)")
        reconnectJob?.cancel()
        openSocket()
    }

    fun sendAck(messageId: String, state: String = "DISPLAYED") {
        val socket = activeSocket ?: return
        val json = adapter.toJson(
            WsEnvelopeDto(
                type = "MESSAGE_ACK",
                messageId = messageId,
                state = state,
                screenOn = ScreenStateTracker.isScreenOn,
                ts = System.currentTimeMillis()
            )
        )
        socket.send(json)
        logger.info(tag, "Đã gửi ACK ($state) cho tin $messageId")
    }

    fun sendScreenState() {
        val socket = activeSocket ?: return
        if (authToken.isEmpty()) return
        socket.send(
            adapter.toJson(
                WsEnvelopeDto(
                    type = "SCREEN_STATE",
                    screenOn = ScreenStateTracker.isScreenOn,
                    ts = System.currentTimeMillis()
                )
            )
        )
    }

    fun sendPing() {
        val socket = activeSocket ?: return
        val json = adapter.toJson(
            WsEnvelopeDto(
                type = "PING",
                screenOn = ScreenStateTracker.isScreenOn,
                sessionStartedAtMs = WatchSessionTracker.getSessionStartWallTimeMs(),
                ts = System.currentTimeMillis()
            )
        )
        val sent = socket.send(json)
        if (sent) {
            logger.info(tag, "Gửi PING ứng dụng")
        }
    }

    private fun openSocket() {
        activeSocket?.cancel()
        _connectionState.value = ConnectionState.CONNECTING
        _lastError.value = null

        val requestBuilder = try {
            Request.Builder().url(targetUrl)
        } catch (e: IllegalArgumentException) {
            _connectionState.value = ConnectionState.ERROR
            _lastError.value = "Định dạng URL WebSocket không hợp lệ"
            logger.error(tag, "Lỗi tạo Request URL: $targetUrl", e)
            return
        }

        if (authToken.isNotEmpty()) {
            requestBuilder.addHeader("Authorization", "Bearer $authToken")
        }

        logger.info(tag, "Đang mở kết nối tới $targetUrl")
        activeSocket = client.newWebSocket(requestBuilder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== activeSocket) return
                _reconnectAttempt.value = 0
                _lastError.value = null
                logger.info(tag, "Mở kênh WebSocket thành công (HTTP ${response.code}), chờ máy chủ xác nhận…")
                if (authToken.isNotEmpty()) {
                    scope.launch {
                        val sinceSeq = sinceSeqProvider()
                        val syncPayload = adapter.toJson(
                            WsEnvelopeDto(
                                type = "SYNC_REQUEST",
                                screenOn = ScreenStateTracker.isScreenOn,
                                sinceSeq = sinceSeq,
                                sessionStartedAtMs = WatchSessionTracker.getSessionStartWallTimeMs(),
                                ts = System.currentTimeMillis()
                            )
                        )
                        webSocket.send(syncPayload)
                        logger.info(tag, "Gửi SYNC_REQUEST từ seq=$sinceSeq")
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== activeSocket) return
                handleIncomingText(webSocket, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== activeSocket) return
                logger.warn(tag, "WebSocket đã đóng ($code): ${reason.ifBlank { "không có lý do" }}")
                activeSocket = null
                if (code == 4001) {
                    shouldStayConnected = false
                    _connectionState.value = ConnectionState.ERROR
                    _lastError.value = "Mã kết nối đã cũ hoặc máy chủ vừa khởi động lại. Hãy bấm Lấy mã 6 số để kết nối lại."
                    return
                }
                if (shouldStayConnected) {
                    scheduleReconnect()
                } else {
                    _connectionState.value = ConnectionState.DISCONNECTED
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== activeSocket) return
                val msg = t.message ?: t.javaClass.simpleName
                _lastError.value = msg
                _connectionState.value = ConnectionState.ERROR
                logger.error(tag, "WebSocket lỗi${response?.let { " (HTTP ${it.code})" } ?: ""}", t)
                activeSocket = null
                if (shouldStayConnected) {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun handleIncomingText(webSocket: WebSocket, raw: String) {
        val parsed = runCatching { adapter.fromJson(raw) }.getOrNull()
        if (parsed == null) {
            // Allow plain-text PoC testing via wscat or simple Node ws server
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                val msg = FamilyMessage(
                    id = "ws-raw-${UUID.randomUUID().toString().take(8)}",
                    senderName = "Máy chủ kiểm thử",
                    body = trimmed,
                    priority = MessagePriority.NORMAL
                )
                logger.info(tag, "Nhận tin nhắn văn bản thô từ WS")
                _events.tryEmit(WsIncomingEvent.MessageReceived(msg))
            }
            return
        }

        when (parsed.type.uppercase()) {
            "PING" -> {
                webSocket.send(
                    adapter.toJson(
                        WsEnvelopeDto(
                            type = "PONG",
                            screenOn = ScreenStateTracker.isScreenOn,
                            sessionStartedAtMs = WatchSessionTracker.getSessionStartWallTimeMs(),
                            ts = System.currentTimeMillis()
                        )
                    )
                )
            }
            "PONG" -> {
                logger.info(tag, "Nhận PONG từ máy chủ")
            }
            "PAIR_WAITING" -> {
                _connectionState.value = ConnectionState.CONNECTING
                logger.info(tag, "Đang chờ điện thoại nhập mã 6 số…")
            }
            "AUTH_OK" -> {
                _connectionState.value = ConnectionState.CONNECTED
                _lastError.value = null
                logger.info(tag, "Xác thực TV thành công (latestSeq=${parsed.latestSeq ?: 0})")
            }
            "PAIR_CONFIRMED" -> {
                val devId = parsed.deviceId
                val token = parsed.deviceToken
                if (!devId.isNullOrBlank() && !token.isNullOrBlank()) {
                    logger.info(tag, "Nhận PAIR_CONFIRMED cho $devId")
                    _events.tryEmit(WsIncomingEvent.PairConfirmed(devId, token))
                }
            }
            "DISMISS" -> {
                logger.info(tag, "Nhận lệnh đóng thông báo từ điện thoại")
                _events.tryEmit(WsIncomingEvent.DismissRequested(parsed.messageId ?: parsed.id))
            }
            "MESSAGE_NEW" -> {
                val content = parsed.body ?: parsed.text ?: ""
                if (content.isNotBlank() || !parsed.imageUrl.isNullOrBlank()) {
                    val priority = if (parsed.priority.equals("IMPORTANT", ignoreCase = true)) {
                        MessagePriority.IMPORTANT
                    } else {
                        MessagePriority.NORMAL
                    }
                    val message = FamilyMessage(
                        id = parsed.id ?: parsed.messageId ?: "ws-${UUID.randomUUID().toString().take(8)}",
                        serverSeq = parsed.seq ?: 0L,
                        senderName = parsed.sender?.takeIf { it.isNotBlank() } ?: "Bố mẹ",
                        body = content.ifBlank { "Hình ảnh từ gia đình" },
                        imageUrl = parsed.imageUrl?.takeIf { it.isNotBlank() },
                        priority = priority,
                        createdAtMs = parsed.ts ?: System.currentTimeMillis(),
                        durationSeconds = parsed.durationSeconds?.coerceIn(5, 3600),
                        turnOffTvAfter = parsed.turnOffTvAfter == true
                    )
                    logger.info(tag, "Nhận MESSAGE_NEW id=${message.id} seq=${message.serverSeq} dur=${message.durationSeconds ?: "default"}s off=${message.turnOffTvAfter}")
                    _events.tryEmit(WsIncomingEvent.MessageReceived(message))
                }
            }
            "SYNC_RESPONSE" -> {
                val items = parsed.messages.orEmpty()
                logger.info(tag, "Nhận SYNC_RESPONSE (${items.size} tin)")
                items.forEach { item ->
                    val content = item.body ?: item.text ?: ""
                    val priority = if (item.priority.equals("IMPORTANT", ignoreCase = true)) {
                        MessagePriority.IMPORTANT
                    } else {
                        MessagePriority.NORMAL
                    }
                    _events.tryEmit(
                        WsIncomingEvent.MessageReceived(
                            FamilyMessage(
                                id = item.id,
                                serverSeq = item.seq,
                                senderName = item.sender?.takeIf { it.isNotBlank() } ?: "Bố mẹ",
                                body = content.ifBlank { "Hình ảnh từ gia đình" },
                                imageUrl = item.imageUrl?.takeIf { it.isNotBlank() },
                                priority = priority,
                                createdAtMs = item.createdAtMs ?: System.currentTimeMillis(),
                                durationSeconds = item.durationSeconds?.coerceIn(5, 3600),
                                turnOffTvAfter = item.turnOffTvAfter == true
                            )
                        )
                    )
                }
            }
            else -> {
                logger.info(tag, "Nhận gói tin type=${parsed.type}")
            }
        }
    }

    private fun scheduleReconnect() {
        if (!shouldStayConnected) return
        val attempt = _reconnectAttempt.value + 1
        _reconnectAttempt.value = attempt
        val baseDelaySec = when (attempt) {
            1 -> 2L
            2 -> 5L
            3 -> 10L
            4 -> 30L
            else -> 60L
        }
        val jitterMs = Random.nextLong(250L, 1200L)
        val totalMs = min(65_000L, baseDelaySec * 1000L + jitterMs)
        _connectionState.value = ConnectionState.CONNECTING
        logger.warn(tag, "Sẽ kết nối lại lần #$attempt sau ${totalMs / 1000}s")
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(totalMs)
            if (shouldStayConnected) {
                openSocket()
            }
        }
    }
}
