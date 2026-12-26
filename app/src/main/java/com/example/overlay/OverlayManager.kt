package com.example.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import coil.ImageLoader
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.DiagnosticLogBuffer
import com.example.data.model.FamilyMessage
import com.example.data.model.MessagePriority
import com.example.data.model.OverlayPosition
import com.example.service.PermissionHelper
import com.example.service.TvPowerAccessibilityService
import com.example.service.WatchSessionTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.Locale

data class OverlayDisplayOptions(
    val durationSeconds: Int = 30,
    val position: OverlayPosition = OverlayPosition.CENTER,
    val allowFocusForImportant: Boolean = false,
    val turnOffTvAfter: Boolean = false
)

class OverlayManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val logger: DiagnosticLogBuffer,
    private val imageLoader: ImageLoader,
    private val onMessageDisplayed: (FamilyMessage) -> Unit
) {
    private val tag = "FS_OVERLAY"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val queue = ArrayDeque<Pair<FamilyMessage, OverlayDisplayOptions>>()

    private val _isShowing = MutableStateFlow(false)
    val isShowing: StateFlow<Boolean> = _isShowing.asStateFlow()

    private var currentView: View? = null
    private var currentMessageId: String? = null
    private var autoDismissJob: Job? = null

    fun enqueue(message: FamilyMessage, options: OverlayDisplayOptions) {
        if (!PermissionHelper.canDrawOverlays(context)) {
            logger.warn(tag, "Không thể hiện overlay: thiếu quyền SYSTEM_ALERT_WINDOW — dùng Toast dự phòng")
            mainHandler.post {
                val preview = "${message.senderName}: ${message.body}".take(160)
                runCatching { Toast.makeText(context, preview, Toast.LENGTH_LONG).show() }
            }
            return
        }
        mainHandler.post {
            queue.addLast(message to options)
            logger.info(tag, "Xếp hàng overlay id=${message.id} (hàng đợi=${queue.size})")
            if (currentView == null) {
                showNextLocked()
            }
        }
    }

    fun dismissCurrent(matchingId: String? = null) {
        mainHandler.post {
            if (matchingId != null && matchingId != currentMessageId) return@post
            autoDismissJob?.cancel()
            removeCurrentViewLocked()
            if (queue.isNotEmpty()) {
                showNextLocked()
            }
        }
    }

    fun clearAll() {
        mainHandler.post {
            queue.clear()
            autoDismissJob?.cancel()
            removeCurrentViewLocked()
        }
    }

    private fun showNextLocked() {
        val next = queue.pollFirst() ?: run {
            _isShowing.value = false
            return
        }
        val (message, options) = next
        if (!PermissionHelper.canDrawOverlays(context)) {
            logger.warn(tag, "Mất quyền overlay khi chuẩn bị hiển thị")
            _isShowing.value = false
            return
        }

        val safeDuration = options.durationSeconds.coerceIn(5, 3600)
        val themedContext = ContextThemeWrapper(context, R.style.Theme_MyApplication)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.view_overlay_banner, null)
        bindView(view, message, safeDuration, options.turnOffTvAfter)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Full-screen non-focusable overlay: covers the TV screen for the parent-chosen duration
        // without hijacking or blocking the TV remote Back key.
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            windowAnimations = android.R.style.Animation_Dialog
        }

        try {
            view.alpha = 0f
            windowManager.addView(view, params)
            view.animate().alpha(1f).setDuration(240L).start()
            currentView = view
            currentMessageId = message.id
            _isShowing.value = true
            logger.info(
                tag,
                "Đã hiển thị overlay toàn màn hình id=${message.id} (${safeDuration}s, turnOff=${options.turnOffTvAfter})"
            )
            onMessageDisplayed(message)
            startCountdown(view, safeDuration, options.turnOffTvAfter)
        } catch (e: WindowManager.BadTokenException) {
            logger.error(tag, "Thiết bị từ chối cửa sổ overlay (BadTokenException)", e)
            currentView = null
            currentMessageId = null
            _isShowing.value = false
        } catch (e: SecurityException) {
            logger.error(tag, "Thiếu quyền hiển thị nổi từ hệ thống (SecurityException)", e)
            currentView = null
            currentMessageId = null
            _isShowing.value = false
        } catch (e: Exception) {
            logger.error(tag, "WindowManager.addView thất bại trên thiết bị này", e)
            currentView = null
            currentMessageId = null
            _isShowing.value = false
        }
    }

    private fun bindView(
        view: View,
        message: FamilyMessage,
        durationSeconds: Int,
        turnOffTvAfter: Boolean
    ) {
        val cardView = view.findViewById<LinearLayout>(R.id.overlay_card)
        val senderText = view.findViewById<TextView>(R.id.overlay_sender)
        val watchDurationText = view.findViewById<TextView>(R.id.overlay_watch_duration)
        val bodyText = view.findViewById<TextView>(R.id.overlay_body)
        val badgeText = view.findViewById<TextView>(R.id.overlay_important_badge)
        val countdownText = view.findViewById<TextView>(R.id.overlay_countdown)
        val turnOffNotice = view.findViewById<TextView>(R.id.overlay_turn_off_notice)
        val imageView = view.findViewById<ImageView>(R.id.overlay_image)

        cardView.setBackgroundResource(
            if (message.priority == MessagePriority.IMPORTANT || turnOffTvAfter) {
                R.drawable.bg_overlay_card_important
            } else {
                R.drawable.bg_overlay_card
            }
        )

        runCatching { ResourcesCompat.getFont(context, R.font.be_vietnam_pro) }.getOrNull()?.let { tf ->
            senderText.typeface = tf
            watchDurationText.typeface = tf
            bodyText.typeface = tf
            badgeText.typeface = tf
            turnOffNotice.typeface = tf
        }
        runCatching { ResourcesCompat.getFont(context, R.font.jetbrains_mono) }.getOrNull()?.let { tf ->
            countdownText.typeface = tf
        }

        senderText.text = message.senderName
        val formattedWatch = WatchSessionTracker.formatDurationVi(WatchSessionTracker.getCurrentSessionDurationMs())
        watchDurationText.text = context.getString(R.string.overlay_watch_duration_format, formattedWatch)
        bodyText.text = message.body
        badgeText.visibility = if (message.priority == MessagePriority.IMPORTANT) View.VISIBLE else View.GONE
        turnOffNotice.visibility = if (turnOffTvAfter) View.VISIBLE else View.GONE
        countdownText.text = formatCountdown(durationSeconds)

        val imageModel: Any? = message.localDrawableRes ?: message.imageUrl
        if (imageModel != null) {
            bodyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            bodyText.maxLines = 4
            imageView.visibility = View.VISIBLE
            val request = ImageRequest.Builder(context)
                .data(imageModel)
                .size(1280, 960)
                .crossfade(true)
                .target(
                    onSuccess = { drawable -> imageView.setImageDrawable(drawable) },
                    onError = {
                        logger.warn(tag, "Không tải được ảnh overlay: $imageModel")
                        imageView.visibility = View.GONE
                        bodyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f)
                        bodyText.maxLines = 6
                    }
                )
                .build()
            imageLoader.enqueue(request)
        } else {
            bodyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f)
            bodyText.maxLines = 6
            imageView.visibility = View.GONE
        }
    }

    private fun formatCountdown(remainingSeconds: Int): String {
        return if (remainingSeconds >= 60) {
            val mins = remainingSeconds / 60
            val secs = remainingSeconds % 60
            val clock = String.format(Locale.US, "%02d:%02d", mins, secs)
            context.getString(R.string.overlay_countdown_clock_format, clock)
        } else {
            context.getString(R.string.overlay_countdown_format, remainingSeconds)
        }
    }

    private fun startCountdown(view: View, durationSeconds: Int, turnOffTvAfter: Boolean) {
        val countdownText = view.findViewById<TextView>(R.id.overlay_countdown)
        autoDismissJob?.cancel()
        autoDismissJob = scope.launch {
            for (remaining in durationSeconds downTo 1) {
                mainHandler.post {
                    if (view === currentView) {
                        countdownText.text = formatCountdown(remaining)
                    }
                }
                delay(1000L)
            }
            mainHandler.post {
                if (view === currentView) {
                    removeCurrentViewLocked()
                    if (turnOffTvAfter) {
                        val usedA11y = TvPowerAccessibilityService.stopTvOrGoHome(context)
                        logger.info(
                            tag,
                            if (usedA11y) {
                                "Đã về màn hình chính & gửi lệnh tắt màn hình TV (Trợ năng)"
                            } else {
                                "Chưa bật Trợ năng — đã đưa TV về màn hình chính để dừng YouTube/FPT"
                            }
                        )
                    } else {
                        showNextLocked()
                    }
                }
            }
        }
    }

    private fun removeCurrentViewLocked() {
        val view = currentView ?: return
        currentView = null
        currentMessageId = null
        _isShowing.value = false
        runCatching {
            windowManager.removeViewImmediate(view)
            logger.info(tag, "Đã đóng overlay")
        }.onFailure { err ->
            logger.warn(tag, "Lỗi gỡ overlay: ${err.message}")
        }
    }
}
