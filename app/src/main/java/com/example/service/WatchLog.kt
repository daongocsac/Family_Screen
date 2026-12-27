package com.example.service

/**
 * Các khoảng thời gian màn hình TV thực sự bật, dùng để thống kê ở chế độ Wi-Fi tại nhà.
 * Cùng quy tắc với cloud/viewing.js. Không phụ thuộc Android để dễ kiểm thử.
 */
class WatchLog(saved: String = "", trackingSinceMs: Long = 0L) {
    private class Span(val start: Long, var end: Long)

    data class Stats(
        val watchedMs: Long,
        val onSinceMs: Long?,
        val screenOff: Boolean,
        val trackingSinceMs: Long?
    )

    private val spans = saved.split(';').mapNotNull { item ->
        val parts = item.split(',')
        val start = parts.getOrNull(0)?.toLongOrNull()
        val end = parts.getOrNull(1)?.toLongOrNull()
        if (start != null && end != null) Span(start, end) else null
    }.toMutableList()

    var trackingSinceMs: Long = trackingSinceMs
        private set

    // Sau khi tiến trình khởi động lại luôn mở khoảng mới, không nối qua lúc app đã tắt
    private var open = false
    private var screenOff = false

    /** Trả về true nếu trạng thái bật/nghỉ vừa đổi (nên lưu ngay). */
    @Synchronized
    fun record(screenOn: Boolean, now: Long): Boolean {
        if (trackingSinceMs <= 0L) trackingSinceMs = now
        screenOff = !screenOn
        val last = spans.lastOrNull()
        val continuing = open && last != null && now - last.end <= GAP_MS
        if (continuing && last != null) last.end = maxOf(last.end, now)
        var changed = false
        if (screenOn && !continuing) {
            spans.add(Span(now, now))
            open = true
            changed = true
        }
        if (!screenOn && open) {
            open = false
            changed = true
        }
        spans.removeAll { it.end < now - KEEP_MS }
        return changed
    }

    @Synchronized
    fun stats(from: Long, to: Long, now: Long): Stats {
        val until = minOf(to, now)
        val watched = spans.sumOf { maxOf(0L, minOf(it.end, until) - maxOf(it.start, from)) }
        val last = spans.lastOrNull()
        val onSince = if (open && last != null && now - last.end <= GAP_MS) last.start else null
        return Stats(watched, onSince, screenOff, trackingSinceMs.takeIf { it > 0L })
    }

    @Synchronized
    fun serialize(): String = spans.joinToString(";") { "${it.start},${it.end}" }

    companion object {
        const val GAP_MS = 75_000L
        private const val KEEP_MS = 35L * 24 * 60 * 60 * 1000
    }
}
