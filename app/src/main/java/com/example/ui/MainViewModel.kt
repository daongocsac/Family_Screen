package com.example.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.FamilyScreenApp
import com.example.data.model.AppSettings
import com.example.data.model.ConnectionState
import com.example.data.model.DiagnosticLogEntry
import com.example.data.model.FamilyMessage
import com.example.data.model.OverlayPosition
import com.example.data.remote.CloudPairingClient
import com.example.data.remote.PairCreateResult
import com.example.service.FamilyScreenService
import com.example.service.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppDestination(val labelVi: String) {
    HOME("Thử ngay"),
    HISTORY("Tin đã nhận"),
    SETTINGS("Cài đặt")
}

data class SystemStatusUi(
    val canDrawOverlays: Boolean = false,
    val ignoringBatteryOpt: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val deviceModel: String = Build.MODEL,
    val manufacturer: String = Build.MANUFACTURER,
    val androidVersion: String = Build.VERSION.RELEASE,
    val sdkInt: Int = Build.VERSION.SDK_INT,
    val packageName: String = ""
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as FamilyScreenApp

    val settings: StateFlow<AppSettings> = app.settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val messages: StateFlow<List<FamilyMessage>> = app.database.messageDao().observeMessages()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val connectionState: StateFlow<ConnectionState> = app.webSocketManager.connectionState
    val lastWsError: StateFlow<String?> = app.webSocketManager.lastError
    val reconnectAttempt: StateFlow<Int> = app.webSocketManager.reconnectAttempt
    val logs: StateFlow<List<DiagnosticLogEntry>> = app.logger.entries
    val overlayShowing: StateFlow<Boolean> = app.overlayManager.isShowing
    val testCountdown: StateFlow<Int?> = FamilyScreenService.countdownSeconds

    private val pairingClient = CloudPairingClient()

    private val _systemStatus = MutableStateFlow(readSystemStatus())
    val systemStatus: StateFlow<SystemStatusUi> = _systemStatus

    private val _activePair = MutableStateFlow<PairCreateResult?>(null)
    val activePair: StateFlow<PairCreateResult?> = _activePair

    private val _pairError = MutableStateFlow<String?>(null)
    val pairError: StateFlow<String?> = _pairError

    private val _pairLoading = MutableStateFlow(false)
    val pairLoading: StateFlow<Boolean> = _pairLoading

    val qrPayload: StateFlow<String> = combine(settings, systemStatus, _activePair) { s, sys, pair ->
        if (pair != null && pair.pairUrl.isNotBlank()) {
            pair.pairUrl
        } else {
            val deviceId = s.deviceId.ifBlank { "TV-UNASSIGNED" }
            val server = s.serverUrl.ifBlank { "pending-cloud" }
            "familyscreen://pair?deviceId=$deviceId&name=${java.net.URLEncoder.encode(s.deviceName, "UTF-8")}&model=${sys.deviceModel}&server=${java.net.URLEncoder.encode(server, "UTF-8")}"
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    init {
        viewModelScope.launch {
            app.settingsStore.ensureDeviceId()
            val saved = app.settingsStore.getSnapshot()
            if (saved.serverUrl.isNotBlank() && saved.deviceToken.isNotBlank()) {
                FamilyScreenService.start(app, FamilyScreenService.ACTION_START_OR_SYNC)
            }
        }
        refreshSystemStatus()
    }

    fun refreshSystemStatus() {
        _systemStatus.value = readSystemStatus()
    }

    private fun readSystemStatus(): SystemStatusUi = SystemStatusUi(
        canDrawOverlays = PermissionHelper.canDrawOverlays(app),
        ignoringBatteryOpt = PermissionHelper.isIgnoringBatteryOptimizations(app),
        accessibilityEnabled = PermissionHelper.isAccessibilityServiceEnabled(app),
        deviceModel = Build.MODEL ?: "Android TV",
        manufacturer = Build.MANUFACTURER ?: "Unknown",
        androidVersion = Build.VERSION.RELEASE ?: "?",
        sdkInt = Build.VERSION.SDK_INT,
        packageName = app.packageName
    )

    fun ensureServiceRunning() {
        FamilyScreenService.start(app, FamilyScreenService.ACTION_START_OR_SYNC)
    }

    fun requestPairingCode(rawServerUrl: String) {
        viewModelScope.launch {
            _pairLoading.value = true
            _pairError.value = null
            app.settingsStore.updateServerUrl(rawServerUrl)
            val deviceId = app.settingsStore.ensureDeviceId()
            val s = app.settingsStore.getSnapshot()
            val sys = readSystemStatus()
            val result = pairingClient.requestPairCode(
                rawServerUrl = rawServerUrl,
                deviceId = deviceId,
                deviceName = s.deviceName,
                deviceModel = sys.deviceModel
            )
            result.onSuccess { pair ->
                _activePair.value = pair
                FamilyScreenService.start(app, FamilyScreenService.ACTION_CONNECT_PAIRING) {
                    putExtra(FamilyScreenService.EXTRA_PAIR_TOKEN, pair.pairToken)
                }
                viewModelScope.launch {
                    while (System.currentTimeMillis() < pair.expiresAtMs && _activePair.value?.pairToken == pair.pairToken) {
                        kotlinx.coroutines.delay(3000L)
                        val poll = pairingClient.pollPairStatus(rawServerUrl, pair.pairToken).getOrNull() ?: continue
                        if (poll.status == "CONFIRMED" && !poll.deviceId.isNullOrBlank() && !poll.deviceToken.isNullOrBlank()) {
                            app.settingsStore.updateDeviceCredentials(poll.deviceId, poll.deviceToken)
                            _activePair.value = null
                            FamilyScreenService.start(app, FamilyScreenService.ACTION_CONNECT_WS)
                            break
                        }
                        if (poll.status == "EXPIRED") {
                            _activePair.value = null
                            break
                        }
                    }
                }
            }.onFailure { err ->
                _pairError.value = err.message ?: "Không lấy được mã ghép nối."
            }
            _pairLoading.value = false
        }
    }

    fun connectWebSocket(url: String) {
        viewModelScope.launch {
            app.settingsStore.updateServerUrl(url)
            FamilyScreenService.start(app, FamilyScreenService.ACTION_CONNECT_WS)
        }
    }

    fun disconnectWebSocket() {
        FamilyScreenService.start(app, FamilyScreenService.ACTION_DISCONNECT_WS)
    }

    fun sendWsPing() {
        FamilyScreenService.start(app, FamilyScreenService.ACTION_SEND_WS_PING)
    }

    fun scheduleTestOverlay(delaySeconds: Int, includeImage: Boolean, important: Boolean) {
        FamilyScreenService.start(app, FamilyScreenService.ACTION_SCHEDULE_TEST_OVERLAY) {
            putExtra(FamilyScreenService.EXTRA_DELAY_SECONDS, delaySeconds)
            putExtra(FamilyScreenService.EXTRA_INCLUDE_IMAGE, includeImage)
            putExtra(FamilyScreenService.EXTRA_IMPORTANT, important)
        }
    }

    fun cancelTestOverlay() {
        FamilyScreenService.start(app, FamilyScreenService.ACTION_CANCEL_TEST_OVERLAY)
    }

    fun dismissOverlayNow() {
        FamilyScreenService.start(app, FamilyScreenService.ACTION_DISMISS_OVERLAY)
    }

    fun updateServerUrl(url: String) {
        viewModelScope.launch { app.settingsStore.updateServerUrl(url) }
    }

    fun updateDeviceName(name: String) {
        viewModelScope.launch { app.settingsStore.updateDeviceName(name) }
    }

    fun updateAutoStartOnBoot(enabled: Boolean) {
        viewModelScope.launch { app.settingsStore.updateAutoStartOnBoot(enabled) }
    }

    fun updateAutoHideOnBootLaunch(enabled: Boolean) {
        viewModelScope.launch { app.settingsStore.updateAutoHideOnBootLaunch(enabled) }
    }

    fun updateOverlayDuration(seconds: Int) {
        viewModelScope.launch { app.settingsStore.updateOverlayDuration(seconds) }
    }

    fun updateOverlayPosition(position: OverlayPosition) {
        viewModelScope.launch { app.settingsStore.updateOverlayPosition(position) }
    }

    fun updateAllowFocusForImportant(allowed: Boolean) {
        viewModelScope.launch { app.settingsStore.updateAllowFocusForImportant(allowed) }
    }

    fun deleteMessage(id: String) {
        viewModelScope.launch { app.database.messageDao().deleteById(id) }
    }

    fun clearAllMessages() {
        viewModelScope.launch { app.database.messageDao().clearAll() }
    }

    fun clearLogs() {
        app.logger.clear()
    }
}
