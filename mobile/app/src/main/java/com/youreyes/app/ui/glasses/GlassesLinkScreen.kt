package com.youreyes.app.ui.glasses

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.youreyes.app.BuildConfig
import com.youreyes.app.network.GlassesStatus
import com.youreyes.app.ui.components.GradientButton
import com.youreyes.app.ui.components.InlineMessage
import com.youreyes.app.ui.components.MinTouchTarget
import com.youreyes.app.ui.components.RowCard
import com.youreyes.app.ui.components.ScreenShell
import com.youreyes.app.ui.components.SecondaryButton
import com.youreyes.app.ui.components.SectionLabel
import com.youreyes.app.ui.overview.OverviewUiState
import com.youreyes.app.ui.readiness.RefreshOnResume
import com.youreyes.app.ui.theme.accentColor
import com.youreyes.app.ui.theme.accentTextColor
import com.youreyes.app.ui.theme.borderColor
import com.youreyes.app.ui.theme.dangerColor
import com.youreyes.app.ui.theme.inkColor
import com.youreyes.app.ui.theme.mutedColor
import com.youreyes.app.ui.theme.shadowColor
import com.youreyes.app.ui.theme.successColor
import com.youreyes.app.ui.theme.surfaceColor

@Composable
fun GlassesLinkRoute(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val viewModel: GlassesLinkViewModel = viewModel()
    val state by viewModel.uiState.collectAsState()
    RefreshOnResume(viewModel::resume)
    val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.isNotEmpty() && grants.values.all { it }) viewModel.sendWifi()
        else viewModel.bluetoothDenied()
    }
    val dictate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val words = if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        } else null
        viewModel.onDictation(words)
    }

    GlassesLinkScreen(
        state = state,
        onGlassesDeviceIdChange = viewModel::onGlassesDeviceIdChange,
        onLinkClick = viewModel::link,
        onWait = viewModel::watchConnection,
        onStopWaiting = viewModel::stopWaiting,
        onConfigured = viewModel::checkConfigured,
        onDictate = {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Đọc từng chữ số của kính")
            try {
                dictate.launch(intent)
            } catch (_: ActivityNotFoundException) {
                viewModel.onDictation(null)
            } catch (_: SecurityException) {
                viewModel.onDictation(null)
            }
        },
        onUnlinkClick = viewModel::unlink,
        onRefreshStatus = viewModel::refreshStatus,
        onWifiSsidChange = viewModel::onWifiSsidChange,
        onWifiPasswordChange = viewModel::onWifiPasswordChange,
        onScanNetworks = viewModel::scanNetworks,
        onSendWifi = {
            val missing = viewModel.missingBluetoothPermissions()
            if (missing.isEmpty()) viewModel.sendWifi() else bluetooth.launch(missing.toTypedArray())
        },
        onUpdateFirmware = viewModel::updateFirmware,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun GlassesLinkScreen(
    modifier: Modifier = Modifier,
    state: GlassesLinkUiState = GlassesLinkUiState(),
    onGlassesDeviceIdChange: (String) -> Unit = {},
    onLinkClick: () -> Unit = {},
    onConfigured: () -> Unit = {},
    onDictate: () -> Unit = {},
    onWait: () -> Unit = {},
    onStopWaiting: () -> Unit = {},
    onUnlinkClick: () -> Unit = {},
    onRefreshStatus: () -> Unit = {},
    onWifiSsidChange: (String) -> Unit = {},
    onWifiPasswordChange: (String) -> Unit = {},
    onScanNetworks: () -> Unit = {},
    onSendWifi: () -> Unit = {},
    onUpdateFirmware: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    var confirmation by remember(state.userId, state.pairedDeviceId, state.glassesDeviceId) {
        mutableStateOf<Boolean?>(null)
    }
    confirmation?.let { linking ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(if (linking) "Liên kết kính này?" else "Hủy liên kết kính?") },
            text = { Text(state.confirmationText(linking)) },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Quay lại") } },
            confirmButton = {
                TextButton(
                    enabled = if (linking) state.canConfirmLink else state.canUnlink,
                    onClick = {
                        confirmation = null
                        if (linking) onLinkClick() else onUnlinkClick()
                    },
                ) { Text(if (linking) "Xác nhận liên kết" else "Xác nhận gỡ kính") }
            },
        )
    }
    ScreenShell(modifier = modifier, title = "Kính SeeVia", onBack = onBack) {
        HeroCard()

        PairingStatusCard(pairedDeviceId = state.pairedDeviceId)

        SectionLabel(text = "Liên kết kính")

        PanelCard {
            if (OverviewUiState.shouldSuggestGlasses(glassesId(BuildConfig.DEMO_GLASSES_DEVICE_ID), state.pairedDeviceId)) {
                SecondaryButton(
                    text = "Kiểm tra số kính đã cài sẵn",
                    onClick = onConfigured,
                    enabled = !state.busy && state.statusConfigured,
                )
            }
            SecondaryButton(text = "Đọc số máy bằng giọng nói", onClick = onDictate, enabled = !state.busy)
            val invalid = state.glassesDeviceId.isNotBlank() && glassesId(state.glassesDeviceId).isEmpty()
            OutlinedTextField(
                value = state.glassesDeviceId,
                onValueChange = onGlassesDeviceIdChange,
                enabled = !state.busy,
                label = { Text("Số máy của kính") },
                isError = invalid,
                supportingText = { Text(if (invalid) "Số máy chưa hợp lệ." else "Giữ cả số 0 ở đầu, nếu có.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!state.hasAccount || !state.statusConfigured) {
                InlineMessage(
                    text = if (!state.hasAccount) "Điện thoại chưa đăng ký. Quay về Trang chủ và thử kết nối lại."
                    else "Bản cài đặt chưa có quyền kiểm tra kính. Liên hệ hỗ trợ.",
                    isError = true,
                )
            }
            GradientButton(
                text = if (state.canConfirmLink) "Xác nhận số trước khi liên kết" else "Kiểm tra số máy",
                onClick = { if (state.canConfirmLink) confirmation = true else onRefreshStatus() },
                enabled = state.canSubmit && state.statusConfigured,
            )
            SecondaryButton(
                text = "Hủy liên kết kính hiện tại",
                onClick = { confirmation = false },
                enabled = state.canUnlink,
                danger = true,
            )
            InlineMessage(text = state.message, isError = state.isFailureMessage)
            if (state.isWaiting) SecondaryButton(text = "Dừng chờ kết nối", onClick = onStopWaiting)
            if (state.isPaired && state.glassesDeviceId.isNotBlank() && !state.busy) {
                SecondaryButton(
                    text = "Quay về kính đã lưu",
                    onClick = { onGlassesDeviceIdChange(""); onRefreshStatus() },
                )
            }
        }

        SectionLabel(text = "Tình trạng kính")
        GlassesStatusCard(
            status = state.status,
            error = state.statusError,
            isRefreshing = state.isRefreshing,
            isWaiting = state.isWaiting,
            ownerConflict = state.ownerConflict,
            canRefresh = state.canRefreshStatus,
            onRefresh = onRefreshStatus,
            onWait = onWait,
        )

        SectionLabel(text = "Đổi Wi-Fi cho kính")
        WifiPanel(
            state = state,
            onWifiSsidChange = onWifiSsidChange,
            onWifiPasswordChange = onWifiPasswordChange,
            onScanNetworks = onScanNetworks,
            onSendWifi = onSendWifi,
        )

        SectionLabel(text = "Cập nhật phần mềm kính")
        FirmwarePanel(
            state = state,
            onUpdateFirmware = onUpdateFirmware,
        )

        SectionLabel(text = "Hướng dẫn")

        RowCard(
            title = "Tìm số máy trên kính",
            subtitle = "Dùng số máy được cấp cùng kính. Nếu có số cài sẵn, chọn kiểm tra và nghe từng chữ số trước khi xác nhận.",
            icon = Icons.Default.Info,
            iconTone = accentColor,
        )

        RowCard(
            title = "Kính mất Wi-Fi thì làm sao?",
            subtitle = "Bật kính, kiểm tra mạng 2,4 GHz rồi chọn Chờ kính kết nối. " +
                "Nếu kính có mạng cài đặt riêng, dùng hướng dẫn đi kèm phiên bản kính.",
            icon = Icons.Default.Info,
            iconTone = accentColor,
        )
    }
}

@Composable
private fun HeroCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 6.dp, shape = RoundedCornerShape(22.dp), spotColor = shadowColor)
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor),
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "Liên kết kính SeeVia",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Black,
                    color = inkColor,
                ),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Đọc từng chữ số hoặc nhập số máy. Chọn Kiểm tra số máy rồi xác nhận đúng kính của bạn.",
                style = MaterialTheme.typography.bodyMedium.copy(color = mutedColor),
            )
        }
    }
}

@Composable
private fun PanelCard(content: @Composable ColumnScopeAlias.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor),
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

private typealias ColumnScopeAlias = androidx.compose.foundation.layout.ColumnScope

/**
 * The live picture of the glasses. The Wi-Fi row is the reason this card
 * exists: without it the user sees "the glasses aren't working" and has no way
 * to know which network they are waiting for.
 */
@Composable
private fun GlassesStatusCard(
    status: GlassesStatus?,
    error: String,
    isRefreshing: Boolean,
    isWaiting: Boolean,
    ownerConflict: Boolean,
    canRefresh: Boolean,
    onRefresh: () -> Unit,
    onWait: () -> Unit,
) {
    PanelCard {
        Column(modifier = Modifier.semantics(mergeDescendants = true) {
            liveRegion = if (error.isNotBlank()) LiveRegionMode.Assertive else LiveRegionMode.Polite
        }) {
            when {
                isRefreshing -> Text(
                    text = "Đang đọc trạng thái kính...",
                    style = MaterialTheme.typography.bodyMedium.copy(color = mutedColor),
                )

                error.isNotBlank() -> Text(text = error, color = dangerColor)

                isWaiting -> Text("Đang chờ kết nối. Có thể dừng chờ bất cứ lúc nào.", color = mutedColor)

                ownerConflict -> Text("Kính đang liên kết với tài khoản khác. Kiểm tra lại số máy.", color = dangerColor)

                status == null -> Text(
                    text = "Chưa có kết quả. Nhập số máy rồi chọn Kiểm tra số máy.",
                    style = MaterialTheme.typography.bodyMedium.copy(color = mutedColor),
                )

                !status.known -> Text(
                    text = "Chưa xác minh được kính số ${spokenSerial(status.deviceId)}. Kiểm tra lại số máy.",
                    style = MaterialTheme.typography.bodyMedium.copy(color = dangerColor),
                )

                else -> {
                    StatusRow(
                        online = status.online,
                        label = if (status.online) "Kính đang hoạt động" else "Kính đang tắt hoặc mất mạng",
                        detail = "Số máy ${spokenSerial(status.deviceId)}",
                    )
                    InfoLine(
                        label = "Mạng Wi-Fi đang đăng ký",
                        value = status.wifiSsid ?: "chưa có thông tin",
                        highlight = status.wifiSsid != null,
                    )
                    InfoLine(
                        label = "Phần mềm kính",
                        value = status.firmwareVersion ?: "chưa biết",
                    )
                }
            }
        }
        if (!ownerConflict && status?.known == true && !status.online && canRefresh) {
            SecondaryButton(text = "Chờ kính kết nối", onClick = onWait)
        }
        SecondaryButton(
            text = if (isRefreshing) "Đang đọc…" else "Đọc lại tình trạng",
            onClick = onRefresh,
            enabled = canRefresh,
        )
    }
}

@Composable
private fun WifiPanel(
    state: GlassesLinkUiState,
    onWifiSsidChange: (String) -> Unit,
    onWifiPasswordChange: (String) -> Unit,
    onScanNetworks: () -> Unit,
    onSendWifi: () -> Unit,
) {
    var askToSend by remember(state.userId, state.effectiveDeviceId, state.wifiSsid) { mutableStateOf(false) }
    if (askToSend) {
        AlertDialog(
            onDismissRequest = { askToSend = false },
            title = { Text("Gửi Wi-Fi cho kính?") },
            text = { Text("Gửi mạng ${state.wifiSsid} cho kính số ${spokenSerial(state.pairedDeviceId)}? " +
                "Chỉ xác nhận nếu đúng kính của bạn.") },
            dismissButton = { TextButton(onClick = { askToSend = false }) { Text("Quay lại") } },
            confirmButton = {
                TextButton(
                    enabled = state.canSendWifi,
                    onClick = { askToSend = false; onSendWifi() },
                ) { Text("Xác nhận gửi Wi-Fi") }
            },
        )
    }
    PanelCard {
        if (!state.targetsSavedGlasses) {
            Text("Kiểm tra và liên kết đúng kính trước khi đổi Wi-Fi.", color = mutedColor)
            return@PanelCard
        }
        Text(
            text = if (state.status?.downlinkOpen == true) {
                "Kính đang kết nối. Khả năng đổi Wi-Fi phụ thuộc phiên bản kính và dịch vụ."
            } else {
                "Chỉ dùng với kính hỗ trợ cài đặt mạng. Đặt kính gần điện thoại. Quét mạng cần nối vào Wi-Fi cài đặt của kính."
            },
            style = MaterialTheme.typography.bodySmall.copy(color = mutedColor),
        )

        SecondaryButton(
            text = if (state.isScanning) "Đang hỏi kính…" else "Hỏi kính xem có mạng nào",
            onClick = onScanNetworks,
            enabled = !state.busy,
        )

        // Chỉ bản quét CỦA KÍNH mới tính. Điện thoại thấy cả mạng 5 GHz mà
        // radio ESP32-S3 không thể vào, và chọn nhầm một trong số đó nhìn y hệt
        // như gõ sai mật khẩu.
        state.visibleNetworks.forEach { network ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = MinTouchTarget)
                    .clickable(enabled = !state.busy, onClickLabel = "chọn mạng ${network.ssid}", role = Role.Button) { onWifiSsidChange(network.ssid) }
                    .semantics(mergeDescendants = true) {
                        selected = network.ssid == state.wifiSsid
                        contentDescription = "Mạng ${network.ssid}, sóng ${network.rssi} dBm" + if (network.secure) "" else ", không có mật khẩu"
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = network.ssid,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = inkColor,
                        fontWeight = if (network.ssid == state.wifiSsid) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${network.rssi} dBm${if (network.secure) "" else " · mở"}",
                    style = MaterialTheme.typography.bodySmall.copy(color = mutedColor),
                )
            }
        }

        OutlinedTextField(
            enabled = !state.busy,
            value = state.wifiSsid,
            onValueChange = onWifiSsidChange,
            label = { Text("Tên mạng Wi-Fi") },
            supportingText = { Text("Kính chỉ bắt được Wi-Fi 2.4 GHz, không bắt được 5 GHz.") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            enabled = !state.busy,
            value = state.wifiPassword,
            onValueChange = onWifiPasswordChange,
            label = { Text("Mật khẩu Wi-Fi") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )

        GradientButton(
            text = if (state.bluetoothDenied && state.status?.downlinkOpen != true) {
                "Gửi qua mạng cài đặt của kính"
            } else "Gửi mạng Wi-Fi cho kính",
            onClick = { askToSend = true },
            enabled = state.canSendWifi,
        )
    }
}

@Composable
private fun FirmwarePanel(
    state: GlassesLinkUiState,
    onUpdateFirmware: () -> Unit,
) {
    val status = state.status
    PanelCard {
        InfoLine(
            label = "Bản kính đang chạy",
            value = status?.firmwareVersion ?: "chưa biết",
        )
        InfoLine(
            label = "Bản mới nhất",
            value = status?.latestVersion ?: "chưa có thông tin",
        )

        Text(
            text = when {
                !state.targetsSavedGlasses -> "Cần liên kết đúng kính trước khi cập nhật."
                status == null -> "Đọc tình trạng kính trước để biết có bản mới không."
                status.latestVersion == null || status.firmwareVersion == null -> "Chưa có thông tin để so sánh phiên bản."
                status.updateAvailable && status.downlinkOpen ->
                    "Có bản mới. Kính tải qua Wi-Fi, mất khoảng 1-2 phút, xong tự khởi động lại."
                status.updateAvailable ->
                    "Có bản mới. Kiểm tra lại khi kính kết nối."
                else -> "Kính đang chạy bản mới nhất."
            },
            style = MaterialTheme.typography.bodySmall.copy(color = mutedColor),
        )

        GradientButton(
            text = if (state.isUpdatingFirmware) "Đang gửi lệnh…" else "Cập nhật kính ngay",
            onClick = onUpdateFirmware,
            enabled = state.canUpdateFirmware,
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String, highlight: Boolean = false) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = mutedColor),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = if (highlight) accentTextColor else inkColor,
                fontWeight = FontWeight.Bold,
            ),
        )
    }
}

@Composable
private fun StatusRow(online: Boolean, label: String, detail: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (online) successColor else mutedColor),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    color = inkColor,
                ),
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall.copy(color = mutedColor),
            )
        }
    }
}

@Composable
private fun PairingStatusCard(pairedDeviceId: String) {
    val isPaired = pairedDeviceId.isNotBlank()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = surfaceColor),
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .padding(14.dp)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (isPaired) successColor else mutedColor),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = if (isPaired) "Số kính đã lưu trên điện thoại. ${spokenSerial(pairedDeviceId)}" else "Điện thoại chưa lưu liên kết kính.",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = inkColor,
                    ),
                )
            }
        }
    }
}
