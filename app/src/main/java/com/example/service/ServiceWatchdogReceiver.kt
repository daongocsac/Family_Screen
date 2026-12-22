package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.example.FamilyScreenApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Self-healing periodic watchdog for Android TV China ROMs (e.g. Xiaomi MiTV)
 * that aggressively stop background services when launching YouTube or IPTV apps.
 * Uses setAndAllowWhileIdle so no SCHEDULE_EXACT_ALARM permission is required.
 */
class ServiceWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_WATCHDOG_CHECK) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as FamilyScreenApp
                val settings = app.settingsStore.getSnapshot()
                if (settings.serverUrl.isBlank() || settings.deviceToken.isBlank()) {
                    return@launch
                }
                schedule(context.applicationContext, DEFAULT_INTERVAL_MS)
                runCatching {
                    FamilyScreenService.start(
                        context.applicationContext,
                        FamilyScreenService.ACTION_START_OR_SYNC
                    )
                }.onFailure { err ->
                    app.logger.warn("FS_WATCHDOG", "Không thể bật lại service: ${err.message}")
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_WATCHDOG_CHECK = "com.example.action.WATCHDOG_CHECK"
        const val DEFAULT_INTERVAL_MS = 30_000L
        private const val REQUEST_CODE = 2002

        private fun buildPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, ServiceWatchdogReceiver::class.java).apply {
                action = ACTION_WATCHDOG_CHECK
            }
            return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun schedule(context: Context, delayMs: Long = DEFAULT_INTERVAL_MS) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pendingIntent = buildPendingIntent(context)
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                } else {
                    alarmManager.set(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                }
            }
        }

        fun cancel(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            runCatching {
                alarmManager.cancel(buildPendingIntent(context))
            }
        }
    }
}
