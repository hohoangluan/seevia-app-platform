package com.youreyes.app.voice

/** What the dialogue needs from the app. Implemented over the real API in [AppVoiceEnv]; faked in tests. */
interface VoiceEnv {
    /** One or two Vietnamese sentences about the glasses (connection and battery). */
    suspend fun glassesSummary(): String

    /** The saved emergency number, digits as the phone dials them; "" when none. */
    fun emergencyNumber(): String

    /** Places the emergency call; returns one sentence about what happened. */
    fun startEmergency(confirmedNumber: String): String

    fun open(screen: VoiceScreen)
}

/**
 * What to say, and whether to listen for an answer right afterwards.
 * [text] is also what appears on screen, so it is written to be read as well as heard.
 */
data class VoiceReply(val text: String, val listenForAnswer: Boolean = false)

/**
 * The conversation: one utterance in, one reply out, remembering a question that waits for "có"/"không".
 * An emergency call is confirmed by voice first, and an
 * answer that cannot be understood twice in a row cancels it: doing nothing is the safe outcome.
 */
class VoiceDialogue(private val env: VoiceEnv) {

    private data class PendingCall(val number: String, val retries: Int = 0)
    private var pending: PendingCall? = null

    val isAwaitingAnswer: Boolean get() = pending != null

    fun cancel() {
        pending = null
    }

    /** The recogniser heard nothing usable. */
    fun nothingHeard(): VoiceReply {
        return if (isAwaitingAnswer) {
            cancel()
            VoiceReply("Mình không nghe thấy câu trả lời nên đã huỷ. Chạm nút Nói lệnh để nói lại.")
        } else {
            VoiceReply("Mình không nghe thấy gì. Chạm nút Nói lệnh rồi nói lại, ví dụ: kính thế nào.")
        }
    }

    suspend fun handle(alternatives: List<String>): VoiceReply {
        val heard = alternatives.firstOrNull { it.isNotBlank() }.orEmpty().trim()
        if (heard.isEmpty()) return nothingHeard()

        pending?.let { return confirmEmergency(it, heard) }

        return when (val command = VoiceParser.parseBest(alternatives)) {
            is VoiceCommand.Stop -> VoiceReply("Đã dừng.")
            is VoiceCommand.Help -> VoiceReply(HELP)
            is VoiceCommand.Unknown -> VoiceReply(
                "Mình nghe được: “${command.heard}”. Mình chưa hiểu. Bạn thử nói: kính thế nào, mở hồ sơ, " +
                    "hoặc nói trợ giúp để nghe đủ các lệnh.",
            )
            is VoiceCommand.Open -> {
                env.open(command.screen)
                VoiceReply("Đã mở ${command.screen.spoken}.")
            }
            is VoiceCommand.OpenUnknown -> VoiceReply(
                (if (command.spoken.isBlank()) "Bạn muốn mở màn hình nào?" else "Mình không biết màn hình “${command.spoken}”.") +
                    " Bạn có thể mở: $SCREENS.",
            )
            is VoiceCommand.GlassesStatus -> VoiceReply(env.glassesSummary())
            is VoiceCommand.Emergency -> emergency()
        }
    }

    // ---- commands ----

    private fun emergency(): VoiceReply {
        val number = env.emergencyNumber()
        if (number.isBlank()) {
            env.open(VoiceScreen.SAFETY)
            return VoiceReply("Chưa có số khẩn cấp. Mình đã mở mục An toàn để bạn nhập số người thân.")
        }
        pending = PendingCall(number)
        return VoiceReply(
            "Gọi khẩn cấp tới số ${number.toList().joinToString(" ")}? Nói có để gọi ngay, hoặc nói không để huỷ.",
            listenForAnswer = true,
        )
    }

    private fun confirmEmergency(call: PendingCall, heard: String): VoiceReply {
        cancel()
        if (VoiceParser.parse(heard) == VoiceCommand.Stop) {
            return VoiceReply("Đã huỷ.")
        }
        return when (VoiceParser.parseConfirmation(heard, forCall = true)) {
            true -> if (env.emergencyNumber() == call.number) {
                VoiceReply(env.startEmergency(call.number))
            } else {
                VoiceReply("Số khẩn cấp đã thay đổi nên mình đã huỷ. Bạn nói lại “khẩn cấp” để kiểm tra số mới.")
            }
            false -> VoiceReply("Đã huỷ, không gọi khẩn cấp.")
            null -> if (call.retries >= MAX_RETRIES) {
                VoiceReply("Mình không nghe rõ câu trả lời nên đã huỷ cuộc gọi khẩn cấp. Cần gọi thì nói lại “khẩn cấp”.")
            } else {
                pending = call.copy(retries = call.retries + 1)
                VoiceReply("Mình chưa nghe rõ. Nói có để gọi khẩn cấp, hoặc nói không để huỷ.", listenForAnswer = true)
            }
        }
    }

    companion object {
        private const val MAX_RETRIES = 1

        const val SCREENS = "trang chủ, tính năng, an toàn, hồ sơ, người thân, kính, hiển thị, hướng dẫn, lịch sử, hỗ trợ, tài khoản"

        const val HELP = "Bạn có thể nói: kính thế nào, hoặc pin kính. Khẩn cấp. Mở và tên màn hình. Dừng."
    }
}
