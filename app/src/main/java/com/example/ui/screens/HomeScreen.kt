package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.QrCodeGenerator
import com.example.data.model.AppSettings
import com.example.data.model.ConnectionState
import com.example.data.remote.PairCreateResult
import com.example.service.PermissionHelper
import com.example.ui.SystemStatusUi
import com.example.ui.components.StatusPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    settings: AppSettings,
    systemStatus: SystemStatusUi,
    connectionState: ConnectionState,
    lastWsError: String?,
    qrPayload: String,
    activePair: PairCreateResult?,
    pairLoading: Boolean,
    pairError: String?,
    messageCount: Int,
    overlayShowing: Boolean,
    testCountdown: Int?,
    onRefreshStatus: () -> Unit,
    onRequestPairCode: (String) -> Unit,
    onScheduleTestOverlay: (delaySeconds: Int, includeImage: Boolean, important: Boolean) -> Unit,
    onCancelTestOverlay: () -> Unit,
    onDismissOverlay: () -> Unit,
    onOpenMessages: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var includeImage by remember { mutableStateOf(true) }
    var serverInput by remember(settings.serverUrl) { mutableStateOf(settings.serverUrl) }
    var permissionOpenFailed by remember { mutableStateOf(false) }

    val qrBitmap by produceState<Bitmap?>(initialValue = null, qrPayload, activePair) {
        value = if (activePair != null && qrPayload.isNotBlank()) {
            withContext(Dispatchers.Default) { QrCodeGenerator.generate(qrPayload, sizePx = 420) }
        } else {
            null
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Family Screen",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Nhận tin nhắn từ bố mẹ ngay trên ${settings.deviceName}, không cần thoát YouTube.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // STEP 1 — Permission
        item {
            StepCard(
                stepNumber = "1",
                title = "Cho phép hiện tin nhắn trên màn hình",
                isDone = systemStatus.canDrawOverlays
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (systemStatus.canDrawOverlays) {
                            "Tivi đã cho phép hiện tin nhắn. Bạn chuyển sang bước tiếp theo nhé!"
                        } else {
                            "Bấm nút bên dưới để cho phép hiện tin nhắn khi đang xem YouTube."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    )
                    StatusPill(
                        label = if (systemStatus.canDrawOverlays) "Đã bật" else "Chưa bật",
                        isOk = systemStatus.canDrawOverlays
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!systemStatus.canDrawOverlays) {
                        Button(
                            onClick = {
                                val opened = PermissionHelper.openOverlayPermissionSettings(context)
                                permissionOpenFailed = !opened
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp)
                                .testTag("home_enable_overlay_button")
                        ) {
                            Text(
                                "Bật cho phép ngay",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            permissionOpenFailed = false
                            onRefreshStatus()
                        },
                        modifier = Modifier
                            .heightIn(min = 52.dp)
                            .testTag("home_refresh_permission_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Kiểm tra lại")
                    }
                }

                if (!systemStatus.canDrawOverlays && permissionOpenFailed) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Tivi Xiaomi này đang ẩn nút bật quyền. Bạn bật 1 lần qua máy tính (ADB) bằng lệnh:",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = PermissionHelper.primaryOverlayAdbCommand(systemStatus.packageName),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                } else if (!systemStatus.canDrawOverlays) {
                    Text(
                        text = "Nếu bấm mà tivi không hiện công tắc bật quyền, cần mở khóa 1 lần qua ADB trên máy tính.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // STEP 2 — Connect with phone (front and center!)
        item {
            StepCard(
                stepNumber = "2",
                title = "Kết nối với điện thoại bố mẹ",
                isDone = connectionState == ConnectionState.CONNECTED && settings.deviceToken.isNotBlank()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (connectionState == ConnectionState.CONNECTED && settings.deviceToken.isNotBlank()) {
                            "Tivi đã kết nối sẵn sàng nhận tin từ điện thoại."
                        } else {
                            "Dán đường link từ Render (hoặc máy tính nhà), rồi bấm lấy mã 6 số."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    )
                    StatusPill(
                        label = connectionState.labelVi,
                        isOk = when (connectionState) {
                            ConnectionState.CONNECTED -> true
                            ConnectionState.ERROR -> false
                            else -> null
                        }
                    )
                }

                OutlinedTextField(
                    value = serverInput,
                    onValueChange = { serverInput = it },
                    label = { Text("Đường link máy chủ (ví dụ: https://ten-app.onrender.com)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_server_url_input")
                )

                Button(
                    onClick = { onRequestPairCode(serverInput) },
                    enabled = !pairLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("home_get_pair_code_button")
                ) {
                    Text(
                        text = if (pairLoading) "Đang lấy mã..." else "Lấy mã 6 số để kết nối điện thoại",
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                if (!pairError.isNullOrBlank()) {
                    Text(
                        text = pairError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (!lastWsError.isNullOrBlank() && connectionState == ConnectionState.ERROR) {
                    Text(
                        text = "Lỗi kết nối: $lastWsError",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (activePair != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            val bmp = qrBitmap
                            if (bmp != null) {
                                Box(
                                    modifier = Modifier
                                        .size(132.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White)
                                        .padding(8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Mã QR kết nối điện thoại",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Nhập 6 số này trên điện thoại:",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = activePair.pairCode,
                                    style = MaterialTheme.typography.displaySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Hoặc quét mã QR (hiệu lực 5 phút).",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // STEP 3 — One-tap 10s test
        item {
            StepCard(
                stepNumber = "3",
                title = "Thử hiện tin nhắn trên YouTube",
                isDone = messageCount > 0
            ) {
                Text(
                    text = "Bấm nút bên dưới, sau đó bấm nút Home trên remote và mở YouTube. Đợi 10 giây, tin nhắn mẫu sẽ tự hiện lên!",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Gửi kèm ảnh bài tập mẫu",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Switch(
                        checked = includeImage,
                        onCheckedChange = { includeImage = it },
                        modifier = Modifier.testTag("home_include_image_switch")
                    )
                }

                if (testCountdown != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Còn $testCountdown giây… Hãy mở YouTube ngay!",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = onCancelTestOverlay,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("home_cancel_countdown_button")
                            ) {
                                Text("Hủy")
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { onScheduleTestOverlay(10, includeImage, false) },
                        enabled = systemStatus.canDrawOverlays,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .testTag("home_test_10s_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Thử sau 10 giây", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(
                        onClick = { onScheduleTestOverlay(0, includeImage, false) },
                        enabled = systemStatus.canDrawOverlays,
                        modifier = Modifier
                            .heightIn(min = 52.dp)
                            .testTag("home_show_now_button")
                    ) {
                        Text("Xem ngay")
                    }
                }

                if (overlayShowing) {
                    OutlinedButton(
                        onClick = onDismissOverlay,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("home_dismiss_overlay_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Đóng thông báo đang hiện")
                    }
                }
            }
        }

        // Quiet helpful footer
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tv,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (messageCount == 0) {
                                "Chưa có tin nhắn nào được lưu."
                            } else {
                                "Đã lưu $messageCount tin nhắn trên tivi."
                            },
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onOpenMessages,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("home_open_messages_button")
                        ) {
                            Text("Xem tin")
                        }
                        OutlinedButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("home_open_settings_button")
                        ) {
                            Text("Cài đặt")
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun StepCard(
    stepNumber: String,
    title: String,
    isDone: Boolean,
    content: @Composable () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isDone) MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (isDone) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.primaryContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isDone) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = "Đã hoàn tất bước $stepNumber",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Text(
                            text = stepNumber,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            content()
        }
    }
}
