package com.example

import android.app.Application
import coil.ImageLoader
import com.example.data.local.AppDatabase
import com.example.data.local.DiagnosticLogBuffer
import com.example.data.local.SettingsStore
import com.example.data.remote.WebSocketManager
import com.example.localserver.LocalHttpServer
import com.example.localserver.LocalSenderStore
import com.example.localserver.LocalServerStatus
import com.example.overlay.OverlayManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class FamilyScreenApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var logger: DiagnosticLogBuffer
        private set
    lateinit var database: AppDatabase
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var imageLoader: ImageLoader
        private set
    lateinit var webSocketManager: WebSocketManager
        private set
    lateinit var overlayManager: OverlayManager
        private set

    lateinit var cloudClient: com.example.data.remote.CloudPairingClient
        private set

    lateinit var localSenderStore: LocalSenderStore
        private set

    lateinit var localHttpServer: LocalHttpServer
        private set

    private val _localServerStatus = MutableStateFlow(LocalServerStatus())
    val localServerStatus: StateFlow<LocalServerStatus> = _localServerStatus.asStateFlow()

    @Volatile
    var bootAutoHideConsumed: Boolean = false

    @Volatile
    var pendingWakeAutoHide: Boolean = false

    override fun onCreate() {
        super.onCreate()
        com.example.service.ScreenStateTracker.init(this)
        logger = DiagnosticLogBuffer()
        database = AppDatabase.getInstance(this)
        settingsStore = SettingsStore(this)
        cloudClient = com.example.data.remote.CloudPairingClient()
        imageLoader = ImageLoader.Builder(this)
            .crossfade(true)
            .build()
        webSocketManager = WebSocketManager(
            scope = appScope,
            logger = logger,
            sinceSeqProvider = { settingsStore.getSnapshot().lastAckedSeq }
        )
        overlayManager = OverlayManager(
            context = this,
            scope = appScope,
            logger = logger,
            imageLoader = imageLoader,
            onMessageDisplayed = { msg ->
                appScope.launch {
                    database.messageDao().markDisplayed(msg.id, System.currentTimeMillis())
                    if (!msg.isLocalTest) {
                        webSocketManager.sendAck(msg.id, "DISPLAYED")
                        val s = settingsStore.getSnapshot()
                        cloudClient.sendMessageAck(s.serverUrl, s.deviceToken, msg.id, "DISPLAYED")
                    }
                }
            }
        )
        localSenderStore = LocalSenderStore(this)
        localHttpServer = LocalHttpServer(
            context = this,
            settingsStore = settingsStore,
            senderStore = localSenderStore,
            logger = logger,
            getRecentMessages = { database.messageDao().getRecentMessages().map { it.toDomain() } },
            onMessageReceived = { msg ->
                database.messageDao().insertIgnore(com.example.data.local.MessageEntity.fromDomain(msg))
                val settings = settingsStore.getSnapshot()
                val effectiveDuration = (msg.durationSeconds ?: settings.overlayDurationSeconds).coerceIn(5, 3600)
                overlayManager.enqueue(
                    message = msg,
                    options = com.example.overlay.OverlayDisplayOptions(
                        durationSeconds = effectiveDuration,
                        position = settings.overlayPosition,
                        allowFocusForImportant = false,
                        turnOffTvAfter = msg.turnOffTvAfter
                    )
                )
            },
            onDismissRequested = { messageId ->
                overlayManager.dismissCurrent(messageId)
            },
            onDeleteMessage = { id ->
                val existing = database.messageDao().getById(id)
                database.messageDao().deleteById(id)
                val img = existing?.imageUrl
                if (img != null && img.startsWith("file://")) {
                    val mediaId = img.substringAfterLast('/').substringBeforeLast('.')
                    localSenderStore.deleteMediaById(mediaId)
                }
            },
            onClearAllMessages = {
                database.messageDao().clearAll()
            },
            onStatusChanged = { status ->
                _localServerStatus.value = status
            }
        )
        logger.info("FS_APP", "Khởi tạo Family Screen TV Receiver (Wi-Fi nội bộ + Cloud tùy chọn, không GMS/FCM)")
    }

    fun refreshLocalServerStatus() {
        _localServerStatus.value = localHttpServer.currentStatus()
    }
}
