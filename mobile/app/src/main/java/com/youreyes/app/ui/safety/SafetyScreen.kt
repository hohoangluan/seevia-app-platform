package com.youreyes.app.ui.safety

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.youreyes.app.actions.EmergencyCall
import com.youreyes.app.ui.components.GradientButton
import com.youreyes.app.ui.components.InlineMessage
import com.youreyes.app.ui.components.PanelCard
import com.youreyes.app.ui.components.RowCard
import com.youreyes.app.ui.components.ScreenShell
import com.youreyes.app.ui.components.SectionLabel
import com.youreyes.app.ui.components.SosButton
import com.youreyes.app.ui.overview.OverviewViewModel
import com.youreyes.app.ui.theme.AppTheme

@Composable
fun SafetyScreen(
    modifier: Modifier = Modifier,
    onNavigateToProfile: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = AppTheme.colors
    val overviewViewModel: OverviewViewModel = viewModel()
    // The profile can contain a partially typed number. Only show the actual SOS target here.
    var emergencyPhone by remember { mutableStateOf(EmergencyCall.savedNumber(context)) }

    var editedPhone by remember(emergencyPhone) { mutableStateOf(emergencyPhone) }
    var notice by remember { mutableStateOf("") }
    var noticeIsError by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }

    fun savePhone(newPhone: String) {
        val trimmed = newPhone.trim()
        if (!EmergencyCall.validContact(trimmed)) {
            notice = EmergencyCall.CONTACT_ERROR
            noticeIsError = true
            return
        }
        overviewViewModel.onEmergencyContactChange(trimmed)
        emergencyPhone = trimmed
        notice = if (trimmed.isBlank()) "Đã xóa số khẩn cấp." else "Đã lưu số khẩn cấp: $trimmed"
        noticeIsError = false
    }

    fun placeEmergencyCall() {
        val current = EmergencyCall.savedNumber(context)
        if (current.isNotBlank() && !EmergencyCall.contactReady(current)) {
            notice = "Chưa gọi. Hãy lưu số người thân hợp lệ trước."
            noticeIsError = true
            return
        }
        if (current != emergencyPhone) {
            emergencyPhone = current
            notice = "Số khẩn cấp đã thay đổi. Hãy xác nhận lại trước khi gọi."
            noticeIsError = true
            return
        }
        val result = EmergencyCall.start(context, current)
        notice = EmergencyCall.describe(result)
        noticeIsError = result is EmergencyCall.Result.NoNumber || result is EmergencyCall.Result.Failed
    }

    ScreenShell(modifier = modifier) {
        InlineMessage(text = notice, isError = noticeIsError)

        PanelCard {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Báo động khẩn cấp SOS",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.ink,
                )
                Text(
                    text = "Chạm nút SOS 3 lần liên tiếp để gọi người thân. Nút này chỉ gọi điện.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(top = 2.dp, bottom = 16.dp),
                )
                SosButton(
                    onSosTriggered = { placeEmergencyCall() },
                    emergencyPhone = emergencyPhone,
                )
            }
        }

        SectionLabel(text = "Số điện thoại khẩn cấp")
        PanelCard {
            OutlinedTextField(
                value = editedPhone,
                onValueChange = { editedPhone = it; notice = "" },
                label = { Text("Số điện thoại người thân") },
                isError = !EmergencyCall.validContact(editedPhone),
                supportingText = {
                    Text(if (EmergencyCall.validContact(editedPhone)) "Ví dụ: 0912345678" else EmergencyCall.CONTACT_ERROR)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            val clearing = editedPhone.isBlank() && emergencyPhone.isNotBlank()
            GradientButton(
                text = if (clearing) "Xóa số khẩn cấp" else "Lưu số khẩn cấp",
                enabled = editedPhone.trim() != emergencyPhone && EmergencyCall.validContact(editedPhone),
                onClick = { savePhone(editedPhone) },
                onClickLabel = if (clearing) "xóa số khẩn cấp đã lưu" else "lưu số điện thoại khẩn cấp",
            )
        }

        if (EmergencyCall.contactReady(emergencyPhone)) {
            RowCard(
                title = "Xác nhận số trước khi gọi",
                subtitle = "Mở hộp xác nhận cho số ${EmergencyCall.spokenNumber(emergencyPhone)}.",
                icon = Icons.Default.Call,
                iconTone = colors.danger,
                onClick = { confirming = true },
            )
        }

        SectionLabel(text = "Cách dùng nút SOS")
        RowCard(
            title = "Chạm 3 lần trong 2 giây",
            subtitle = "Nút SOS gọi ngay khi chạm đủ 3 lần, để điện thoại trong túi không tự gọi. " +
                "Nếu dùng TalkBack, mở menu hành động của nút SOS và chọn “Gọi khẩn cấp ngay”.",
            icon = Icons.Default.Info,
        )
    }

    if (confirming) {
        EmergencyConfirmDialog(
            number = emergencyPhone,
            onDismiss = { confirming = false },
            onConfirm = {
                confirming = false
                placeEmergencyCall()
            },
        )
    }
}
