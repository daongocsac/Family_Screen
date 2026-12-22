package com.example.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.ArrayDeque

data class OverlayDisplayOptions(
    val durationSeconds: Int = 18,
    val position: OverlayPosition = OverlayPosition.TOP_RIGHT,
    val allowFocusForImportant: Boolean = false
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

        val themedContext = ContextThemeWrapper(context, R.style.Theme_MyApplication)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.view_overlay_banner, null)
        bindView(view, message, options)

        val wantsFocus = message.priority == MessagePriority.IMPORTANT && options.allowFocusForImportant
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val flags = if (wantsFocus) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }

        val density = context.resources.displayMetrics.density
        val marginPx = (28 * density).toInt()
        val maxWidthPx = if (options.position == OverlayPosition.BOTTOM_CENTER) {
            (720 * density).toInt().coerceAtMost(context.resources.displayMetrics.widthPixels - marginPx * 2)
        } else {
            (500 * density).toInt().coerceAtMost(context.resources.displayMetrics.widthPixels - marginPx * 2)
        }

        val params = WindowManager.LayoutParams(
            maxWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = when (options.position) {
                OverlayPosition.TOP_RIGHT -> Gravity.TOP or Gravity.END
                OverlayPosition.TOP_LEFT -> Gravity.TOP or Gravity.START
                OverlayPosition.BOTTOM_CENTER -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                OverlayPosition.CENTER -> Gravity.CENTER
            }
            x = if (options.position == OverlayPosition.BOTTOM_CENTER || options.position == OverlayPosition.CENTER) 0 else marginPx
            y = marginPx
            windowAnimations = android.R.style.Animation_Toast
        }

        try {
            view.alpha = 0f
            windowManager.addView(view, params)
            view.animate().alpha(1f).setDuration(220L).start()
            currentView = view
            currentMessageId = message.id
            _isShowing.value = true
            logger.info(
                tag,
                "Đã hiển thị overlay id=${message.id} (${options.position.name}, focus=$wantsFocus, ${options.durationSeconds}s)"
            )
            onMessageDisplayed(message)
            startCountdown(view, options.durationSeconds)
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

    private fun bindView(view: View, message: FamilyMessage, options: OverlayDisplayOptions) {
        val senderText = view.findViewById<TextView>(R.id.overlay_sender)
        val bodyText = view.findViewById<TextView>(R.id.overlay_body)
        val badgeText = view.findViewById<TextView>(R.id.overlay_important_badge)
        val countdownText = view.findViewById<TextView>(R.id.overlay_countdown)
        val imageView = view.findViewById<ImageView>(R.id.overlay_image)
        val actionsRow = view.findViewById<LinearLayout>(R.id.overlay_actions_row)
        val dismissButton = view.findViewById<TextView>(R.id.overlay_dismiss_hint)

        runCatching { ResourcesCompat.getFont(context, R.font.be_vietnam_pro) }.getOrNull()?.let { tf ->
            senderText.typeface = tf
            bodyText.typeface = tf
            badgeText.typeface = tf
            dismissButton.typeface = tf
        }
        runCatching { ResourcesCompat.getFont(context, R.font.jetbrains_mono) }.getOrNull()?.let { tf ->
            countdownText.typeface = tf
        }

        senderText.text = message.senderName
        bodyText.text = message.body
        badgeText.visibility = if (message.priority == MessagePriority.IMPORTANT) View.VISIBLE else View.GONE
        countdownText.text = context.getString(R.string.overlay_countdown_format, options.durationSeconds)

        val wantsFocus = message.priority == MessagePriority.IMPORTANT && options.allowFocusForImportant
        actionsRow.visibility = if (wantsFocus) View.VISIBLE else View.GONE
        dismissButton.setOnClickListener { dismissCurrent(message.id) }
        if (wantsFocus) {
            dismissButton.requestFocus()
        }

        val imageModel: Any? = message.localDrawableRes ?: message.imageUrl
        if (imageModel != null) {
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
                    }
                )
                .build()
            imageLoader.enqueue(request)
        } else {
            imageView.visibility = View.GONE
        }
    }

    private fun startCountdown(view: View, durationSeconds: Int) {
        val countdownText = view.findViewById<TextView>(R.id.overlay_countdown)
        autoDismissJob?.cancel()
        autoDismissJob = scope.launch {
            for (remaining in durationSeconds downTo 1) {
                mainHandler.post {
                    if (view === currentView) {
                        countdownText.text = context.getString(R.string.overlay_countdown_format, remaining)
                    }
                }
                delay(1000L)
            }
            mainHandler.post {
                if (view === currentView) {
                    removeCurrentViewLocked()
                    showNextLocked()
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
