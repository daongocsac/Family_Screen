package com.example.data.model

import androidx.annotation.DrawableRes
import com.squareup.moshi.JsonClass

enum class MessagePriority {
    NORMAL,
    IMPORTANT
}

enum class OverlayPosition(val labelVi: String) {
    TOP_RIGHT("Góc phải trên"),
    TOP_LEFT("Góc trái trên"),
    BOTTOM_CENTER("Thanh ngang dưới"),
    CENTER("Giữa màn hình")
}

enum class ConnectionState(val labelVi: String) {
    DISCONNECTED("Chưa kết nối"),
    CONNECTING("Đang kết nối…"),
    CONNECTED("Đã kết nối"),
    ERROR("Lỗi kết nối")
}

data class FamilyMessage(
    val id: String,
    val serverSeq: Long = 0L,
    val senderName: String,
    val body: String,
    val imageUrl: String? = null,
    @DrawableRes val localDrawableRes: Int? = null,
    val priority: MessagePriority = MessagePriority.NORMAL,
    val createdAtMs: Long = System.currentTimeMillis(),
    val displayedAtMs: Long? = null,
    val isLocalTest: Boolean = false,
    val durationSeconds: Int? = null,
    val turnOffTvAfter: Boolean = false
)

data class DiagnosticLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: String,
    val tag: String,
    val message: String
)

enum class ConnectionMode(val labelVi: String) {
    LOCAL_WIFI("Wi-Fi tại nhà"),
    CLOUD_REMOTE("Từ xa 4G")
}

const val DEFAULT_SERVER_URL = ""

data class AppSettings(
    val connectionMode: ConnectionMode = ConnectionMode.LOCAL_WIFI,
    val localPairCode: String = "",
    val localServerPort: Int = 8080,
    val serverUrl: String = DEFAULT_SERVER_URL,
    val deviceId: String = "",
    val deviceToken: String = "",
    val deviceName: String = "Xiaomi TV Phòng Khách",
    val autoStartOnBoot: Boolean = true,
    val autoHideOnBootLaunch: Boolean = true,
    val overlayDurationSeconds: Int = 30,
    val overlayPosition: OverlayPosition = OverlayPosition.CENTER,
    val allowFocusForImportant: Boolean = false,
    val lastAckedSeq: Long = 0L
)

@JsonClass(generateAdapter = true)
data class WsEnvelopeDto(
    val type: String,
    val id: String? = null,
    val seq: Long? = null,
    val sender: String? = null,
    val text: String? = null,
    val body: String? = null,
    val imageUrl: String? = null,
    val priority: String? = null,
    val state: String? = null,
    val sinceSeq: Long? = null,
    val latestSeq: Long? = null,
    val deviceId: String? = null,
    val deviceToken: String? = null,
    val messageId: String? = null,
    val messages: List<WsMessageItemDto>? = null,
    val durationSeconds: Int? = null,
    val turnOffTvAfter: Boolean? = null,
    val sessionStartedAtMs: Long? = null,
    val screenOn: Boolean? = null,
    val ts: Long? = null
)

@JsonClass(generateAdapter = true)
data class WsMessageItemDto(
    val id: String,
    val seq: Long = 0L,
    val sender: String? = null,
    val text: String? = null,
    val body: String? = null,
    val imageUrl: String? = null,
    val priority: String? = null,
    val durationSeconds: Int? = null,
    val turnOffTvAfter: Boolean? = null,
    val createdAtMs: Long? = null
)
