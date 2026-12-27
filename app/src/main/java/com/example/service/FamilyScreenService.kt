package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.FamilyScreenApp
import com.example.MainActivity
import com.example.R
import com.example.data.local.MessageEntity
import com.example.data.model.ConnectionMode
import com.example.data.model.ConnectionState
import com.example.data.model.FamilyMessage
import com.example.data.model.MessagePriority
import com.example.overlay.OverlayDisplayOptions
import com.example.data.remote.WsIncomingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.UUID

class FamilyScreenService : Service() {

    private val tag = "FS_SERVICE"
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var app: FamilyScreenApp
    private var scheduledTestJob: Job? = null
    private var networkCallbackRegistered = false
    private var screenReceiverRegistered = false
    private var userStopped = false

    private val connectivityManager by lazy {
        getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            app.logger.info(tag, "Mạng đã sẵn sàng — kiểm tra kết nối WebSocket")
            app.webSocketManager.reconnectNowIfDesired("NetworkAvailable")
        }
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    WatchSessionTracker.onScreenOff()
                    reportScreenState(screenOffEvent = true)
                }
                Intent.ACTION_DREAMING_STARTED -> {
                    ScreenStateTracker.dreaming = true
                    reportScreenState()
                }
                Intent.ACTION_DREAMING_STOPPED -> {
                    ScreenStateTracker.dreaming = false
                    reportScreenState()
                }
                Intent.ACTION_SCREEN_ON -> {
                    ScreenStateTracker.dreaming = false
                    reportScreenState()
                    val wokeFromStandby = WatchSessionTracker.onScreenOn()
                    if (wokeFromStandby) {
                        app.pendingWakeAutoHide = true
                    }
                    app.logger.info(tag, "TV bật sáng màn hình (wake=$wokeFromStandby) — kiểm tra WebSocket")
                    app.webSocketManager.reconnectNowIfDesired("ScreenOn")
                    serviceScope.launch { syncOnceIfPaired() }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        app = application as FamilyScreenApp
        ScreenStateTracker.init(this)
        ScreenStateTracker.refresh()
        createNotificationChannel()
        startForegroundSafely(getString(R.string.service_status_disconnected))
        registerNetworkAndScreenHooks()
        observeWebSocketEvents()
        observeConnectionStatusNotification()
        startHttpSyncLoop()
        startScreenStateLoop()
        app.logger.info(tag, "FamilyScreenService đã khởi động")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafely(app.webSocketManager.connectionState.value.labelVi)
        when (intent?.action) {
            ACTION_CONNECT_WS -> {
                userStopped = false
                ServiceWatchdogReceiver.schedule(this)
                serviceScope.launch {
                    val settings = app.settingsStore.getSnapshot()
                    app.webSocketManager.connect(settings.serverUrl, settings.deviceToken)
                    syncOnceIfPaired()
                }
            }
            ACTION_CONNECT_PAIRING -> {
                userStopped = false
                val pairToken = intent.getStringExtra(EXTRA_PAIR_TOKEN).orEmpty()
                serviceScope.launch {
                    val settings = app.settingsStore.getSnapshot()
                    app.webSocketManager.connectForPairing(settings.serverUrl, pairToken)
                }
            }
            ACTION_DISCONNECT_WS -> {
                userStopped = true
                ServiceWatchdogReceiver.cancel(this)
                app.webSocketManager.disconnect("Người dùng tắt kết nối")
            }
            ACTION_SCHEDULE_TEST_OVERLAY -> {
                val delaySeconds = intent.getIntExtra(EXTRA_DELAY_SECONDS, 10)
                val includeImage = intent.getBooleanExtra(EXTRA_INCLUDE_IMAGE, true)
                val important = intent.getBooleanExtra(EXTRA_IMPORTANT, false)
                schedulePocOverlay(delaySeconds, includeImage, important)
            }
            ACTION_CANCEL_TEST_OVERLAY -> {
                scheduledTestJob?.cancel()
                _countdownSeconds.value = null
                app.logger.info(tag, "Đã hủy hẹn giờ kiểm thử overlay")
            }
            ACTION_DISMISS_OVERLAY -> {
                app.overlayManager.dismissCurrent()
            }
            ACTION_SEND_WS_PING -> {
                app.webSocketManager.sendPing()
            }
            ACTION_APPLY_CONNECTION_MODE -> {
                userStopped = false
                serviceScope.launch { applyConnectionMode() }
            }
            ACTION_REFRESH_LOCAL_SERVER -> {
                serviceScope.launch {
                    val settings = app.settingsStore.getSnapshot()
                    if (settings.connectionMode == ConnectionMode.LOCAL_WIFI) {
                        app.settingsStore.ensureLocalPairCode()
                        app.localHttpServer.start(settings.localServerPort)
                        app.refreshLocalServerStatus()
                    }
                }
            }
            else -> {
                userStopped = false
                serviceScope.launch {
                    applyConnectionMode()
                }
            }
        }
        return START_STICKY
    }

    private suspend fun applyConnectionMode() {
        val settings = app.settingsStore.getSnapshot()
        if (settings.connectionMode == ConnectionMode.LOCAL_WIFI) {
            app.settingsStore.ensureDeviceId()
            app.settingsStore.ensureLocalPairCode()
            app.webSocketManager.disconnect("Đang dùng chế độ Wi-Fi tại nhà")
            app.localHttpServer.start(settings.localServerPort)
            app.refreshLocalServerStatus()
            if (app.localSenderStore.hasPairedSender()) {
                ServiceWatchdogReceiver.schedule(this@FamilyScreenService)
            }
            val status = app.localHttpServer.currentStatus()
            val text = if (status.running && status.baseUrl.isNotBlank()) {
                "Wi-Fi tại nhà đang bật (${status.baseUrl})"
            } else {
                "Wi-Fi tại nhà đang bật"
            }
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(text))
        } else {
            app.localHttpServer.stop()
            val state = app.webSocketManager.connectionState.value
            if (settings.serverUrl.isNotBlank() && settings.deviceToken.isNotBlank()) {
                ServiceWatchdogReceiver.schedule(this@FamilyScreenService)
                if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) {
                    app.webSocketManager.connect(settings.serverUrl, settings.deviceToken)
                }
                syncOnceIfPaired()
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!userStopped) {
            app.logger.warn(tag, "App vừa rời khỏi danh sách gần đây — hẹn tự bật lại sau 2s")
            ServiceWatchdogReceiver.schedule(applicationContext, 2_000L)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        scheduledTestJob?.cancel()
        _countdownSeconds.value = null
        if (!userStopped) {
            ServiceWatchdogReceiver.schedule(applicationContext, 3_000L)
        }
        unregisterHooks()
        app.localHttpServer.stop()
        serviceScope.cancel()
        app.logger.warn(tag, "FamilyScreenService đã dừng")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeWebSocketEvents() {
        serviceScope.launch {
            app.webSocketManager.events.collect { event ->
                when (event) {
                    is WsIncomingEvent.MessageReceived -> handleIncomingMessage(event.message)
                    is WsIncomingEvent.DismissRequested -> app.overlayManager.dismissCurrent(event.messageId)
                    is WsIncomingEvent.PairConfirmed -> {
                        userStopped = false
                        app.settingsStore.updateDeviceCredentials(event.deviceId, event.deviceToken)
                        ServiceWatchdogReceiver.schedule(this@FamilyScreenService)
                        app.logger.info(tag, "Đã ghép nối thành công TV: ${event.deviceId}")
                        val settings = app.settingsStore.getSnapshot()
                        app.webSocketManager.connect(settings.serverUrl, event.deviceToken)
                    }
                }
            }
        }
    }

    private fun reportScreenState(screenOffEvent: Boolean = false) {
        ScreenStateTracker.refresh(screenOffEvent)
        app.webSocketManager.sendScreenState()
    }

    // Ghi nhận đều đặn để thời gian xem dừng đúng lúc khi TV bị tắt nguồn
    private fun startScreenStateLoop() {
        serviceScope.launch {
            while (true) {
                delay(15_000L)
                if (ScreenStateTracker.refresh()) app.webSocketManager.sendScreenState()
            }
        }
    }

    private suspend fun syncOnceIfPaired() {
        val settings = app.settingsStore.getSnapshot()
        if (settings.connectionMode != ConnectionMode.CLOUD_REMOTE) return
        if (settings.serverUrl.isBlank() || settings.deviceToken.isBlank()) return
        val res = app.cloudClient.fetchMissedMessages(
            rawServerUrl = settings.serverUrl,
            deviceToken = settings.deviceToken,
            sinceSeq = settings.lastAckedSeq,
            sessionStartedAtMs = WatchSessionTracker.getSessionStartWallTimeMs()
        )
        res.onSuccess { list ->
            for (msg in list) {
                handleIncomingMessage(msg)
            }
        }
    }

    private fun startHttpSyncLoop() {
        serviceScope.launch {
            while (true) {
                runCatching {
                    val settings = app.settingsStore.getSnapshot()
                    if (settings.connectionMode == ConnectionMode.CLOUD_REMOTE &&
                        settings.serverUrl.isNotBlank() &&
                        settings.deviceToken.isNotBlank()
                    ) {
                        val state = app.webSocketManager.connectionState.value
                        if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) {
                            app.webSocketManager.reconnectNowIfDesired("HttpSyncLoop")
                        }
                        syncOnceIfPaired()
                    } else if (settings.connectionMode == ConnectionMode.LOCAL_WIFI) {
                        if (!app.localHttpServer.isRunning()) {
                            app.localHttpServer.start(settings.localServerPort)
                        }
                        app.refreshLocalServerStatus()
                    }
                }.onFailure { err ->
                    app.logger.warn(tag, "Lỗi vòng lặp đồng bộ: ${err.message}")
                }
                delay(8_000L)
            }
        }
    }

    private fun observeConnectionStatusNotification() {
        serviceScope.launch {
            app.webSocketManager.connectionState.collectLatest { state ->
                val settings = app.settingsStore.getSnapshot()
                if (settings.connectionMode == ConnectionMode.LOCAL_WIFI) return@collectLatest
                val text = when (state) {
                    ConnectionState.CONNECTED -> getString(R.string.service_status_connected)
                    ConnectionState.CONNECTING -> getString(R.string.service_status_connecting)
                    ConnectionState.DISCONNECTED -> getString(R.string.service_status_disconnected)
                    ConnectionState.ERROR -> getString(R.string.service_status_error)
                }
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, buildNotification(text))
            }
        }
    }

    private suspend fun handleIncomingMessage(message: FamilyMessage) {
        val dao = app.database.messageDao()
        if (dao.existsById(message.id) > 0) {
            app.logger.info(tag, "Bỏ qua tin trùng id=${message.id}")
            return
        }
        dao.insertIgnore(MessageEntity.fromDomain(message))
        val settings = app.settingsStore.getSnapshot()
        if (message.serverSeq > 0L) {
            app.settingsStore.updateLastAckedSeq(message.serverSeq)
        }
        brieflyWakeScreenHint()
        val effectiveDuration = (message.durationSeconds ?: settings.overlayDurationSeconds).coerceIn(5, 3600)
        app.overlayManager.enqueue(
            message = message,
            options = OverlayDisplayOptions(
                durationSeconds = effectiveDuration,
                position = settings.overlayPosition,
                allowFocusForImportant = false,
                turnOffTvAfter = message.turnOffTvAfter
            )
        )
    }

    private fun schedulePocOverlay(delaySeconds: Int, includeImage: Boolean, important: Boolean) {
        scheduledTestJob?.cancel()
        scheduledTestJob = serviceScope.launch {
            app.logger.info(tag, "Hẹn giờ test overlay sau ${delaySeconds}s (hãy mở YouTube ngay)")
            for (sec in delaySeconds downTo 1) {
                _countdownSeconds.value = sec
                delay(1000L)
            }
            _countdownSeconds.value = null
            val testMessage = FamilyMessage(
                id = "test-${UUID.randomUUID().toString().take(8)}",
                senderName = if (important) "Mẹ nhắc con" else "Bố mẹ",
                body = if (important) {
                    "Con nghỉ xem tivi một chút để làm xong bài Toán nhé!"
                } else {
                    "Thử thành công! Tin nhắn của bố mẹ đã hiện được trên tivi rồi nhé."
                },
                localDrawableRes = if (includeImage) R.drawable.img_sample_homework else null,
                priority = if (important) MessagePriority.IMPORTANT else MessagePriority.NORMAL,
                isLocalTest = true
            )
            handleIncomingMessage(testMessage)
        }
    }

    private fun brieflyWakeScreenHint() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "familyscreen:overlay")
            wakeLock.acquire(3000L)
        }
    }

    private fun startForegroundSafely(contentText: String) {
        val notification = buildNotification(contentText)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            app.logger.warn(tag, "Không bật được thông báo nền trên thiết bị này: ${err.message}")
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.service_channel_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun registerNetworkAndScreenHooks() {
        if (!networkCallbackRegistered) {
            runCatching {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                connectivityManager.registerNetworkCallback(request, networkCallback)
                networkCallbackRegistered = true
            }.onFailure { app.logger.warn(tag, "Không đăng ký được NetworkCallback: ${it.message}") }
        }
        if (!screenReceiverRegistered) {
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_DREAMING_STARTED)
                    addAction(Intent.ACTION_DREAMING_STOPPED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(screenWakeReceiver, filter, RECEIVER_NOT_EXPORTED)
                } else {
                    registerReceiver(screenWakeReceiver, filter)
                }
                screenReceiverRegistered = true
            }.onFailure { app.logger.warn(tag, "Không đăng ký được ScreenReceiver: ${it.message}") }
        }
    }

    private fun unregisterHooks() {
        if (networkCallbackRegistered) {
            runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenWakeReceiver) }
            screenReceiverRegistered = false
        }
    }

    companion object {
        private const val CHANNEL_ID = "family_screen_keepalive_v2"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START_OR_SYNC = "com.example.action.START_OR_SYNC"
        const val ACTION_APPLY_CONNECTION_MODE = "com.example.action.APPLY_CONNECTION_MODE"
        const val ACTION_REFRESH_LOCAL_SERVER = "com.example.action.REFRESH_LOCAL_SERVER"
        const val ACTION_CONNECT_WS = "com.example.action.CONNECT_WS"
        const val ACTION_CONNECT_PAIRING = "com.example.action.CONNECT_PAIRING"
        const val ACTION_DISCONNECT_WS = "com.example.action.DISCONNECT_WS"
        const val ACTION_SCHEDULE_TEST_OVERLAY = "com.example.action.SCHEDULE_TEST_OVERLAY"
        const val ACTION_CANCEL_TEST_OVERLAY = "com.example.action.CANCEL_TEST_OVERLAY"
        const val ACTION_DISMISS_OVERLAY = "com.example.action.DISMISS_OVERLAY"
        const val ACTION_SEND_WS_PING = "com.example.action.SEND_WS_PING"

        const val EXTRA_DELAY_SECONDS = "extra_delay_seconds"
        const val EXTRA_INCLUDE_IMAGE = "extra_include_image"
        const val EXTRA_IMPORTANT = "extra_important"
        const val EXTRA_PAIR_TOKEN = "extra_pair_token"

        private val _countdownSeconds = MutableStateFlow<Int?>(null)
        val countdownSeconds: StateFlow<Int?> = _countdownSeconds.asStateFlow()

        fun start(context: Context, action: String = ACTION_START_OR_SYNC, configure: (Intent.() -> Unit)? = null) {
            val intent = Intent(context, FamilyScreenService::class.java).apply {
                this.action = action
                configure?.invoke(this)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
