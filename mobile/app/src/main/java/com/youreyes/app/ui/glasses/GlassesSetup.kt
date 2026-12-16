package com.youreyes.app.ui.glasses

import com.youreyes.app.core.UserErrors
import com.youreyes.app.network.GlassesStatus
import com.youreyes.app.voice.VoiceText
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val serialPattern = Regex("[a-z0-9][a-z0-9._-]{0,63}")
private val digits = listOf("khong", "mot", "hai", "ba", "bon", "nam", "sau", "bay", "tam", "chin")

/** Dictation must preserve leading zeros. Refuse guesses, instructions and mixed words. */
internal fun dictatedSerial(heard: String): String? {
    if (heard.any { !it.isLetterOrDigit() && !it.isWhitespace() && it != ',' }) return null
    if (Regex("[0-9],[0-9]").containsMatchIn(heard)) return null
    val result = StringBuilder()
    for (part in VoiceText.fold(heard).split(' ')) {
        if (part.isEmpty()) return null
        if (part.all { it in '0'..'9' }) result.append(part)
        else {
            val digit = digits.indexOf(part)
            if (digit < 0) return null
            result.append(digit)
        }
    }
    return result.toString().takeIf { it.length in 1..64 }
}

internal fun glassesId(raw: String): String {
    val serial = raw.trim().removePrefix("#").lowercase().removePrefix("glasses-")
    if (!serialPattern.matches(serial) || serial == "null") return ""
    return "glasses-$serial"
}

internal fun spokenSerial(id: String): String =
    glassesId(id).removePrefix("glasses-").toList().joinToString(" ")

internal fun GlassesStatus.matches(id: String): Boolean =
    known && deviceId.isNotBlank() && deviceId == glassesId(id)

internal fun GlassesStatus.conflictsWith(userId: String): Boolean =
    !pairedTo.isNullOrBlank() && pairedTo != userId

internal fun statusFailure(error: Throwable?): String = when (error?.let(UserErrors::statusOf)) {
    401, 403 -> "Ứng dụng chưa được phép kiểm tra kính này. Kiểm tra số máy hoặc liên hệ hỗ trợ."
    else -> "Chưa đọc được tình trạng kính. " + UserErrors.describe(error)
}

internal fun GlassesLinkUiState.shouldRecover(result: Result<GlassesStatus>): Boolean {
    if (!targetsSavedGlasses) return false
    val status = result.getOrNull() ?: return result.exceptionOrNull() is IOException
    return status.matches(pairedDeviceId) && !status.online && !status.conflictsWith(userId)
}

/** Retry reads only. Never replay a pairing, Wi-Fi write or update after a timeout. */
internal suspend fun waitForGlasses(
    read: suspend () -> Result<GlassesStatus>,
    pause: suspend (Long) -> Unit,
    progress: (Int) -> Unit,
): Result<GlassesStatus> {
    repeat(3) { index ->
        currentCoroutineContext().ensureActive()
        progress(index + 1)
        pause(10_000L)
        currentCoroutineContext().ensureActive()
        val result = read()
        val status = result.getOrNull()
        if (index == 2 || status?.online == true || status?.known == false ||
            (result.isFailure && result.exceptionOrNull() !is IOException)
        ) return result
    }
    error("Unreachable")
}

internal fun GlassesLinkUiState.confirmationText(linking: Boolean): String {
    if (!linking) return "Gỡ kính hiện đang liên kết với tài khoản này? Các lệnh từ kính đến điện thoại sẽ dừng."
    val connection = if (status?.online == true) "Kính đang kết nối." else "Kính đang ngoại tuyến."
    return "Số máy ${spokenSerial(glassesDeviceId)}. $connection " +
        "Chỉ xác nhận nếu đây là kính được cấp cho bạn. Liên kết cũ, nếu có, sẽ được thay thế."
}
