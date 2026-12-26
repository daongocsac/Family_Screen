package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.unit.dp
import com.example.data.local.QrCodeGenerator
import com.example.data.model.AppSettings
import com.example.data.model.ConnectionState
import com.example.data.model.OverlayPosition
import com.example.data.remote.PairCreateResult
import com.example.service.PermissionHelper
import com.example.ui.SystemStatusUi
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    systemStatus: SystemStatusUi,
    connectionState: ConnectionState,
    lastWsError: String?,
    qrPayload: String,
    activePair: PairCreateResult?,
    pairLoading: Boolean,
    pairError: String?,
    onSaveDeviceName: (String) -> Unit,
    onSaveServerUrl: (String) -> Unit,
    onRequestPairCode: (String) -> Unit,
    onConnectWs: (String) -> Unit,
    onDisconnectWs: () -> Unit,
    onToggleAutoStart: (Boolean) -> Unit,
    onToggleAutoHideOnBoot: (Boolean) -> Unit,
    onChangeDuration: (Int) -> Unit,
    onChangePosition: (OverlayPosition) -> Unit,
    onToggleFocusImportant: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var nameInput by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }
    var serverInput by remember(settings.serverUrl) { mutableStateOf(settings.serverUrl) }
    var showAdvanced by remember { mutableStateOf(false) }

    val qrBitmap by produceState<Bitmap?>(initialValue = null, qrPayload, showAdvanced) {
        value = if (showAdvanced && qrPayload.isNotBlank()) {
            withContext(Dispatchers.Default) { QrCodeGenerator.generate(qrPayload, sizePx = 420) }
        } else {
            null
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Cài đặt",
                    style = MaterialTheme.typography.headlineMedium
                )
                Text(
                    text = "Chỉnh cách tin nhắn xuất hiện trên màn hình tivi.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            SectionCard(
                title = "Cách hiện thông báo",
                icon = Icons.Outlined.Layers
            ) {
                Text(
                    text = "Chọn góc màn hình:",
                    style = MaterialTheme.typography.titleMedium
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OverlayPosition.entries.forEach { pos ->
                        FilterChip(
                            selected = settings.overlayPosition == pos,
                            onClick = { onChangePosition(pos) },
                            label = { Text(pos.labelVi) },
                            modifier = Modifier.testTag("settings_pos_${pos.name.lowercase()}")
                        )
                    }
                }

                Column {
                    Text(
                        text = "Tự tắt sau ${settings.overlayDurationSeconds} giây",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Slider(
                        value = settings.overlayDurationSeconds.toFloat(),
                        onValueChange = { onChangeDuration(it.roundToInt()) },
                        valueRange = 5f..60f,
                        steps = 10,
                        modifier = Modifier.testTag("settings_duration_slider")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tự chạy khi bật tivi", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Không cần tự mở lại ứng dụng mỗi lần bật tivi.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoStartOnBoot,
                        onCheckedChange = onToggleAutoStart,
                        modifier = Modifier.testTag("settings_autostart_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tự ẩn về màn hình chính khi mới bật TV", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Tự chạy nền rồi quay về Home khi mới bật điện hoặc mở lại từ chế độ chờ; bấm 'Mở cài đặt' hoặc mở lại lần nữa để chỉnh.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoHideOnBootLaunch,
                        onCheckedChange = onToggleAutoHideOnBoot,
                        modifier = Modifier.testTag("settings_autohide_boot_switch")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (systemStatus.accessibilityEnabled) {
                            "Quyền tắt tivi tự động (Trợ năng): Đã bật"
                        } else {
                            "Quyền tắt tivi tự động (Trợ năng): Chưa bật"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (systemStatus.accessibilityEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Text(
                        text = "Chỉ dùng khi bố mẹ tích chọn Tự động tắt tivi trên điện thoại (về màn hình chính để dừng YouTube/FPT và tắt màn hình nếu TV hỗ trợ).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            val opened = PermissionHelper.openAccessibilitySettings(context)
                            if (!opened) {
                                Toast.makeText(
                                    context,
                                    "TV không mở được mục Trợ năng — xem lệnh Bugjaeger ở phần Hỗ trợ kỹ thuật bên dưới.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("settings_accessibility_button")
                    ) {
                        Text(
                            if (systemStatus.accessibilityEnabled) {
                                "Xem lại mục Trợ năng"
                            } else {
                                "Mở cài đặt Trợ năng"
                            }
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Tên tivi",
                icon = Icons.Outlined.Settings
            ) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("Ví dụ: Tivi Phòng Khách") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_device_name_input")
                )
                Button(
                    onClick = {
                        onSaveDeviceName(nameInput)
                        Toast.makeText(context, "Đã lưu tên tivi", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("settings_save_button")
                ) {
                    Text("Lưu tên")
                }
            }
        }

        // Advanced / technical section tucked away calmly so beginners aren't overwhelmed
        item {
            OutlinedButton(
                onClick = { showAdvanced = !showAdvanced },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("settings_toggle_advanced_button")
            ) {
                Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Kết nối điện thoại & hỗ trợ kỹ thuật",
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null
                )
            }
        }

        item {
            AnimatedVisibility(visible = showAdvanced) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SectionCard(
                        title = "Kết nối từ điện thoại bố mẹ",
                        subtitle = "Phần này dùng khi kết nối máy chủ gửi tin ở bước sau."
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Trạng thái kết nối", style = MaterialTheme.typography.bodyLarge)
                            StatusPill(
                                label = connectionState.labelVi,
                                isOk = when (connectionState) {
                                    ConnectionState.CONNECTED -> true
                                    ConnectionState.ERROR -> false
                                    else -> null
                                }
                            )
                        }
                        if (!lastWsError.isNullOrBlank()) {
                            Text(
                                text = "Ghi chú lỗi: $lastWsError",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        OutlinedTextField(
                            value = serverInput,
                            onValueChange = { serverInput = it },
                            label = { Text("Địa chỉ máy chủ (ví dụ: https://ten-app.onrender.com)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_server_url_input")
                        )
                        Button(
                            onClick = { onRequestPairCode(serverInput) },
                            enabled = !pairLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("settings_get_pair_code_button")
                        ) {
                            Text(if (pairLoading) "Đang lấy mã..." else "Lấy mã 6 số để kết nối điện thoại")
                        }
                        if (!pairError.isNullOrBlank()) {
                            Text(
                                text = pairError,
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
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Nhập 6 số này trên điện thoại của bạn:",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        text = activePair.pairCode,
                                        style = MaterialTheme.typography.displaySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Hoặc quét mã QR bên dưới (hiệu lực 5 phút).",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onSaveServerUrl(serverInput)
                                    onConnectWs(serverInput)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_ws_connect_button")
                            ) {
                                Text("Kết nối lại")
                            }
                            OutlinedButton(
                                onClick = onDisconnectWs,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_ws_disconnect_button")
                            ) {
                                Text("Ngắt")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Cho phép bấm Đóng bằng remote", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Mặc định tắt để remote vẫn điều khiển YouTube bình thường.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.allowFocusForImportant,
                                onCheckedChange = onToggleFocusImportant,
                                modifier = Modifier.testTag("settings_focus_important_switch")
                            )
                        }

                        val bmp = qrBitmap
                        if (bmp != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(136.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White)
                                        .padding(8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Mã QR định danh tivi",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Mã tivi: ${settings.deviceId}", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${systemStatus.manufacturer} ${systemStatus.deviceModel} • Android ${systemStatus.androidVersion}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    SectionCard(
                        title = "Hỗ trợ nếu tivi không cho bật quyền",
                        subtitle = "Gửi 4 dòng này cho người biết cài đặt qua máy tính nếu tivi Xiaomi ẩn nút bật."
                    ) {
                        PermissionHelper.adbCommandsForPackage(systemStatus.packageName).forEach { (label, cmd) ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = cmd,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(onClick = { copyToClipboard(context, label, cmd) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = "Sao chép lệnh $label",
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Đã sao chép", Toast.LENGTH_SHORT).show()
}
