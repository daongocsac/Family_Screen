package com.example.data.remote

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
}
