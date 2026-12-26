package com.example.service

import android.os.SystemClock
import java.util.Locale

/**
 * Tracks how long the TV has been on during the current viewing session.
 * Starts from TV boot (elapsedRealtime = 0) and resets whenever the screen
 * stays off (standby) for at least [STANDBY_RESET_THRESHOLD_MS].
 */
object WatchSessionTracker {
    private const val STANDBY_RESET_THRESHOLD_MS = 120_000L // 2 minutes
    private const val WAKE_AUTOHIDE_THRESHOLD_MS = 10_000L // 10 seconds

    @Volatile
    private var sessionStartElapsedMs: Long = 0L

    @Volatile
    private var lastScreenOffElapsedMs: Long? = null

    fun onScreenOff() {
        lastScreenOffElapsedMs = SystemClock.elapsedRealtime()
    }

    /** Returns true if the TV screen had been off long enough to count as a wake-up. */
    fun onScreenOn(): Boolean {
        val now = SystemClock.elapsedRealtime()
        val offAt = lastScreenOffElapsedMs
        val wokeFromStandby = offAt != null && (now - offAt) >= WAKE_AUTOHIDE_THRESHOLD_MS
        if (offAt != null && (now - offAt) >= STANDBY_RESET_THRESHOLD_MS) {
            sessionStartElapsedMs = now
        }
        lastScreenOffElapsedMs = null
        return wokeFromStandby
    }

    fun getCurrentSessionDurationMs(): Long {
        val elapsed = SystemClock.elapsedRealtime() - sessionStartElapsedMs
        return elapsed.coerceAtLeast(0L)
    }

    fun getSessionStartWallTimeMs(): Long {
        return (System.currentTimeMillis() - getCurrentSessionDurationMs()).coerceAtLeast(0L)
    }

    fun formatDurationVi(durationMs: Long): String {
        val totalMinutes = (durationMs / 60_000L).toInt()
        if (totalMinutes < 1) return "Dưới 1 phút"
        if (totalMinutes < 60) return "$totalMinutes phút"
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return String.format(Locale.US, "%02d giờ %02d phút", hours, mins)
    }
}
