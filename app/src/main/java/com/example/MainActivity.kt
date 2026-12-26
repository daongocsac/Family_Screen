package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.service.FamilyScreenService
import com.example.service.ServiceWatchdogReceiver
import com.example.service.TvPowerAccessibilityService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AppDestination
import com.example.ui.MainViewModel
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.FamilyScreenTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var autoHideJob: Job? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        evaluateLaunchMode()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        evaluateLaunchMode()
    }

    private fun evaluateLaunchMode() {
        val app = application as FamilyScreenApp
        autoHideJob?.cancel()
        lifecycleScope.launch {
            val saved = app.settingsStore.getSnapshot()
            val isPaired = saved.serverUrl.isNotBlank() && saved.deviceToken.isNotBlank()
            val withinBootWindow = SystemClock.elapsedRealtime() < BOOT_AUTO_HIDE_WINDOW_MS
            val shouldHideForColdBoot = withinBootWindow && !app.bootAutoHideConsumed
            val shouldHideForWake = app.pendingWakeAutoHide

            if (saved.autoHideOnBootLaunch && isPaired && (shouldHideForColdBoot || shouldHideForWake)) {
                app.bootAutoHideConsumed = true
                app.pendingWakeAutoHide = false
                ServiceWatchdogReceiver.schedule(applicationContext, 15_000L)
                runCatching {
                    FamilyScreenService.start(applicationContext, FamilyScreenService.ACTION_START_OR_SYNC)
                }
                val reason = if (shouldHideForWake) "wake" else "boot"
                app.logger.info("FS_BOOT", "Tự thu gọn về màn hình chính ($reason, uptime=${SystemClock.elapsedRealtime() / 1000}s)")

                setContent {
                    FamilyScreenTheme {
                        BootAutoHideSplash(
                            onStayOpen = {
                                autoHideJob?.cancel()
                                autoHideJob = null
                                showMainUi()
                            }
                        )
                    }
                }
                autoHideJob = lifecycleScope.launch {
                    delay(AUTO_HIDE_DELAY_MS)
                    if (!isFinishing && !isDestroyed) {
                        returnToHomeSilently()
                    }
                }
                return@launch
            }
            showMainUi()
        }
    }

    private fun showMainUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setContent {
            FamilyScreenTheme {
                FamilyScreenRoot(viewModel = viewModel)
            }
        }
    }

    private fun returnToHomeSilently() {
        val wentHomeViaA11y = TvPowerAccessibilityService.goHomeIfConnected()
        if (!wentHomeViaA11y) {
            runCatching {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                }
                startActivity(homeIntent)
            }
        }
        moveTaskToBack(true)
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSystemStatus()
    }

    override fun onDestroy() {
        autoHideJob?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val BOOT_AUTO_HIDE_WINDOW_MS = 300_000L
        private const val AUTO_HIDE_DELAY_MS = 900L
    }
}

@Composable
private fun BootAutoHideSplash(
    onStayOpen: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Family Screen đang bật kết nối nền…",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Đang tự động quay về màn hình chính của tivi.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(24.dp))
            OutlinedButton(
                onClick = onStayOpen,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("boot_splash_stay_open_button")
            ) {
                Text("Mở cài đặt")
            }
        }
    }
}

@Composable
private fun FamilyScreenRoot(viewModel: MainViewModel) {
    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.HOME) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val systemStatus by viewModel.systemStatus.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val lastWsError by viewModel.lastWsError.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val overlayShowing by viewModel.overlayShowing.collectAsStateWithLifecycle()
    val testCountdown by viewModel.testCountdown.collectAsStateWithLifecycle()
    val qrPayload by viewModel.qrPayload.collectAsStateWithLifecycle()
    val activePair by viewModel.activePair.collectAsStateWithLifecycle()
    val pairLoading by viewModel.pairLoading.collectAsStateWithLifecycle()
    val pairError by viewModel.pairError.collectAsStateWithLifecycle()

    if (currentDestination != AppDestination.HOME) {
        BackHandler {
            currentDestination = AppDestination.HOME
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        val useRail = maxWidth >= 680.dp

        val screenContent: @Composable (Modifier) -> Unit = { mod ->
            when (currentDestination) {
                AppDestination.HOME -> HomeScreen(
                    settings = settings,
                    systemStatus = systemStatus,
                    connectionState = connectionState,
                    lastWsError = lastWsError,
                    qrPayload = qrPayload,
                    activePair = activePair,
                    pairLoading = pairLoading,
                    pairError = pairError,
                    messageCount = messages.size,
                    overlayShowing = overlayShowing,
                    testCountdown = testCountdown,
                    onRefreshStatus = { viewModel.refreshSystemStatus() },
                    onRequestPairCode = { viewModel.requestPairingCode(it) },
                    onScheduleTestOverlay = { delay, img, imp ->
                        viewModel.scheduleTestOverlay(delay, img, imp)
                    },
                    onCancelTestOverlay = { viewModel.cancelTestOverlay() },
                    onDismissOverlay = { viewModel.dismissOverlayNow() },
                    onOpenMessages = { currentDestination = AppDestination.HISTORY },
                    onOpenSettings = { currentDestination = AppDestination.SETTINGS },
                    modifier = mod
                )
                AppDestination.HISTORY -> HistoryScreen(
                    messages = messages,
                    onDeleteMessage = { viewModel.deleteMessage(it) },
                    onClearAll = { viewModel.clearAllMessages() },
                    modifier = mod
                )
                AppDestination.SETTINGS -> SettingsScreen(
                    settings = settings,
                    systemStatus = systemStatus,
                    connectionState = connectionState,
                    lastWsError = lastWsError,
                    qrPayload = qrPayload,
                    activePair = activePair,
                    pairLoading = pairLoading,
                    pairError = pairError,
                    onSaveDeviceName = { viewModel.updateDeviceName(it) },
                    onSaveServerUrl = { viewModel.updateServerUrl(it) },
                    onRequestPairCode = { viewModel.requestPairingCode(it) },
                    onConnectWs = { viewModel.connectWebSocket(it) },
                    onDisconnectWs = { viewModel.disconnectWebSocket() },
                    onToggleAutoStart = { viewModel.updateAutoStartOnBoot(it) },
                    onToggleAutoHideOnBoot = { viewModel.updateAutoHideOnBootLaunch(it) },
                    onChangeDuration = { viewModel.updateOverlayDuration(it) },
                    onChangePosition = { viewModel.updateOverlayPosition(it) },
                    onToggleFocusImportant = { viewModel.updateAllowFocusForImportant(it) },
                    modifier = mod
                )
            }
        }

        if (useRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    AppDestination.entries.forEach { dest ->
                        val selected = currentDestination == dest
                        NavigationRailItem(
                            selected = selected,
                            onClick = { currentDestination = dest },
                            icon = {
                                Icon(
                                    imageVector = destinationIcon(dest, selected),
                                    contentDescription = dest.labelVi
                                )
                            },
                            label = { Text(dest.labelVi) },
                            modifier = Modifier.testTag("nav_${dest.name.lowercase()}")
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    screenContent(Modifier.fillMaxSize())
                }
            }
        } else {
            Scaffold(
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        AppDestination.entries.forEach { dest ->
                            val selected = currentDestination == dest
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentDestination = dest },
                                icon = {
                                    Icon(
                                        imageVector = destinationIcon(dest, selected),
                                        contentDescription = dest.labelVi
                                    )
                                },
                                label = { Text(dest.labelVi, maxLines = 1) },
                                modifier = Modifier.testTag("nav_${dest.name.lowercase()}")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                screenContent(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }
    }
}

private fun destinationIcon(destination: AppDestination, selected: Boolean) = when (destination) {
    AppDestination.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    AppDestination.HISTORY -> if (selected) Icons.Filled.Mail else Icons.Outlined.MailOutline
    AppDestination.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
