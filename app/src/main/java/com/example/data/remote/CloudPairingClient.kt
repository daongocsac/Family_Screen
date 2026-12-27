package com.example.data.remote

import com.example.data.model.FamilyMessage
import com.example.data.model.MessagePriority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class PairCreateResult(
    val pairCode: String,
    val pairToken: String,
    val pairUrl: String,
    val expiresAtMs: Long,
    val wsBaseUrl: String
)

data class PairPollResult(
    val status: String,
    val deviceId: String? = null,
    val deviceToken: String? = null
)

object ServerUrlNormalizer {
    fun toHttpBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
            trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
            trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }
    }

    fun toWsBaseUrl(raw: String): String {
        val http = toHttpBaseUrl(raw)
        if (http.isEmpty()) return ""
        return when {
            http.startsWith("https://", ignoreCase = true) -> "wss://" + http.substring(8)
            http.startsWith("http://", ignoreCase = true) -> "ws://" + http.substring(7)
            else -> http
        }
    }
}

class CloudPairingClient {
    private val client = OkHttpClient.Builder()
        .connectionSpecs(
            listOf(
                ConnectionSpec.MODERN_TLS,
                ConnectionSpec.COMPATIBLE_TLS,
                ConnectionSpec.CLEARTEXT
            )
        )
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // Dedicated fast client for periodic background sync so one stalled request never blocks heartbeats > 12s
    private val syncClient = client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun requestPairCode(
        rawServerUrl: String,
        deviceId: String,
        deviceName: String,
        deviceModel: String
    ): Result<PairCreateResult> = withContext(Dispatchers.IO) {
        val httpBase = ServerUrlNormalizer.toHttpBaseUrl(rawServerUrl)
        val wsBase = ServerUrlNormalizer.toWsBaseUrl(rawServerUrl)
        if (httpBase.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Bạn hãy nhập địa chỉ máy chủ trước nhé."))
        }
        runCatching {
            val payload = JSONObject()
                .put("deviceId", deviceId)
                .put("deviceName", deviceName)
                .put("deviceModel", deviceModel)
                .toString()
            val req = Request.Builder()
                .url("$httpBase/api/pair/create")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { res ->
                val bodyStr = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val errMsg = runCatching { JSONObject(bodyStr).optString("error") }
                        .getOrNull()
                        .takeUnless { it.isNullOrBlank() }
                        ?: "Không kết nối được máy chủ (mã ${res.code})."
                    error(errMsg)
                }
                val json = JSONObject(bodyStr)
                PairCreateResult(
                    pairCode = json.getString("pairCode"),
                    pairToken = json.getString("pairToken"),
                    pairUrl = json.optString("pairUrl", "$httpBase/?code=${json.getString("pairCode")}"),
                    expiresAtMs = json.optLong("expiresAtMs", System.currentTimeMillis() + 5 * 60_000L),
                    wsBaseUrl = wsBase
                )
            }
        }
    }

    suspend fun pollPairStatus(
        rawServerUrl: String,
        pairToken: String
    ): Result<PairPollResult> = withContext(Dispatchers.IO) {
        val httpBase = ServerUrlNormalizer.toHttpBaseUrl(rawServerUrl)
        if (httpBase.isBlank() || pairToken.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Thiếu thông tin"))
        }
        runCatching {
            val req = Request.Builder()
                .url("$httpBase/api/pair/status?pairToken=${java.net.URLEncoder.encode(pairToken, "UTF-8")}")
                .get()
                .build()
            client.newCall(req).execute().use { res ->
                val json = JSONObject(res.body?.string().orEmpty().ifBlank { "{}" })
                PairPollResult(
                    status = json.optString("status", "WAITING"),
                    deviceId = json.optString("deviceId").takeIf { it.isNotBlank() },
                    deviceToken = json.optString("deviceToken").takeIf { it.isNotBlank() }
                )
            }
        }
    }

    suspend fun fetchMissedMessages(
        rawServerUrl: String,
        deviceToken: String,
        sinceSeq: Long,
        sessionStartedAtMs: Long = 0L
    ): Result<List<FamilyMessage>> = withContext(Dispatchers.IO) {
        val httpBase = ServerUrlNormalizer.toHttpBaseUrl(rawServerUrl)
        if (httpBase.isBlank() || deviceToken.isBlank()) {
            return@withContext Result.success(emptyList())
        }
        runCatching {
            val sessionParam = if (sessionStartedAtMs > 0L) "&sessionStartedAtMs=$sessionStartedAtMs" else ""
            val req = Request.Builder()
                .url("$httpBase/api/messages?sinceSeq=$sinceSeq&token=${java.net.URLEncoder.encode(deviceToken, "UTF-8")}$sessionParam&screenOn=${if (com.example.service.ScreenStateTracker.isScreenOn) 1 else 0}")
                .addHeader("Authorization", "Bearer $deviceToken")
                .get()
                .build()
            syncClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("HTTP ${res.code}")
                val json = JSONObject(res.body?.string().orEmpty().ifBlank { "{}" })
                val arr = json.optJSONArray("messages") ?: return@use emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val priority = if (obj.optString("priority").equals("IMPORTANT", true)) {
                            MessagePriority.IMPORTANT
                        } else {
                            MessagePriority.NORMAL
                        }
                        val duration = obj.optInt("durationSeconds", 0)
                            .takeIf { it > 0 }
                            ?.coerceIn(5, 3600)
                        add(
                            FamilyMessage(
                                id = obj.getString("id"),
                                serverSeq = obj.optLong("seq", 0L),
                                senderName = obj.optString("senderName").ifBlank { "Bố mẹ" },
                                body = obj.optString("text").ifBlank { "Hình ảnh từ gia đình" },
                                imageUrl = obj.optString("imageUrl").takeIf { it.isNotBlank() && it != "null" },
                                priority = priority,
                                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                                durationSeconds = duration,
                                turnOffTvAfter = obj.optBoolean("turnOffTvAfter", false)
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun sendMessageAck(
        rawServerUrl: String,
        deviceToken: String,
        messageId: String,
        state: String = "DISPLAYED"
    ) = withContext(Dispatchers.IO) {
        val httpBase = ServerUrlNormalizer.toHttpBaseUrl(rawServerUrl)
        if (httpBase.isBlank() || deviceToken.isBlank() || messageId.isBlank()) return@withContext
        runCatching {
            val payload = JSONObject()
                .put("state", state)
                .put("screenOn", com.example.service.ScreenStateTracker.isScreenOn)
                .toString()
            val req = Request.Builder()
                .url("$httpBase/api/messages/$messageId/ack")
                .addHeader("Authorization", "Bearer $deviceToken")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { _ -> }
        }
    }
}
