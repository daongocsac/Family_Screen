package com.example

import android.app.Application
import coil.ImageLoader
import com.example.data.local.AppDatabase
import com.example.data.local.DiagnosticLogBuffer
import com.example.data.local.SettingsStore
import com.example.data.remote.WebSocketManager
import com.example.overlay.OverlayManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    @Volatile
    var bootAutoHideConsumed: Boolean = false

    @Volatile
    var pendingWakeAutoHide: Boolean = false

    override fun onCreate() {
        super.onCreate()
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
        logger.info("FS_APP", "Khởi tạo Family Screen TV Receiver (không GMS/FCM)")
    }
}
