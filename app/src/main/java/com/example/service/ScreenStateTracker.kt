package com.example.service

import android.content.Context
import android.os.PowerManager

/** Trạng thái màn hình TV (bật / nghỉ) và nhật ký thời gian bật, lưu trên TV. */
object ScreenStateTracker {
    private const val PREFS = "family_screen_watch_log"
    private const val SAVE_EVERY_MS = 30_000L

    private var appContext: Context? = null
    private var log = WatchLog()
    private var lastSavedMs = 0L

    /** Màn hình chờ (screensaver) cũng tính là TV đang nghỉ. */
    @Volatile
    var dreaming: Boolean = false

    @Volatile
    var isScreenOn: Boolean = true
        private set

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        log = WatchLog(prefs.getString("spans", "").orEmpty(), prefs.getLong("since", 0L))
    }

    /** Đọc lại trạng thái màn hình, ghi nhật ký. Trả về true nếu bật/nghỉ vừa đổi. */
    @Synchronized
    fun refresh(screenOffEvent: Boolean = false): Boolean {
        val context = appContext ?: return false
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val on = !screenOffEvent && power.isInteractive && !dreaming
        val flipped = on != isScreenOn
        isScreenOn = on
        val now = System.currentTimeMillis()
        val changed = log.record(on, now)
        if (changed || now - lastSavedMs >= SAVE_EVERY_MS) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("spans", log.serialize())
                .putLong("since", log.trackingSinceMs)
                .apply()
            lastSavedMs = now
        }
        return flipped
    }

    fun stats(from: Long, to: Long): WatchLog.Stats = log.stats(from, to, System.currentTimeMillis())
}
