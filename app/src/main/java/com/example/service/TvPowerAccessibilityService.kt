package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/**
 * Minimal AccessibilityService used strictly to stop playback (GLOBAL_ACTION_HOME)
 * and sleep the TV screen (GLOBAL_ACTION_LOCK_SCREEN) when a parent explicitly
 * checks "Tự động tắt tivi sau khi hết thông báo". Reads zero screen content.
 */
class TvPowerAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused — we never inspect screen content or user input.
    }

    override fun onInterrupt() {
        // No continuous feedback or state to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun stopPlaybackAndSleep() {
        runCatching { performGlobalAction(GLOBAL_ACTION_HOME) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
            }, 350L)
        }
    }

    companion object {
        @Volatile
        private var instance: TvPowerAccessibilityService? = null

        fun isConnected(): Boolean = instance != null

        fun goHomeIfConnected(): Boolean {
            val svc = instance ?: return false
            return runCatching { svc.performGlobalAction(GLOBAL_ACTION_HOME) }.getOrDefault(false)
        }

        /**
         * Returns true if AccessibilityService executed Home + Lock Screen,
         * or false if fallback HOME intent was used because Accessibility is disabled.
         */
        fun stopTvOrGoHome(context: Context): Boolean {
            val svc = instance
            if (svc != null) {
                svc.stopPlaybackAndSleep()
                return true
            }
            // Fallback: still jump to Home to stop YouTube/FPT audio & video playback
            runCatching {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(homeIntent)
            }
            return false
        }
    }
}
