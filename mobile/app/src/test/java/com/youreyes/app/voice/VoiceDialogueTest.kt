package com.youreyes.app.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeEnv(var number: String = "0901234567") : VoiceEnv {
    val opened = mutableListOf<VoiceScreen>()
    var emergencyStarted = 0

    override suspend fun glassesSummary() = "Kính đang hoạt động."
    override fun emergencyNumber() = number
    override fun startEmergency(confirmedNumber: String): String {
        assertEquals(number, confirmedNumber)
        emergencyStarted++
        return "Đang gọi khẩn cấp."
    }
    override fun open(screen: VoiceScreen) { opened += screen }
}

class VoiceDialogueTest {

    private fun run(dialogue: VoiceDialogue, vararg heard: String): VoiceReply =
        runBlocking { dialogue.handle(heard.toList()) }

    // ---- emergency: always confirmed ----

    @Test
    fun emergency_asks_then_calls_on_yes() {
        val env = FakeEnv()
        val dialogue = VoiceDialogue(env)
        val ask = run(dialogue, "khẩn cấp")
        assertTrue(ask.listenForAnswer)
        assertTrue(ask.text.contains("0 9 0 1 2 3 4 5 6 7"))
        assertEquals(0, env.emergencyStarted)
        val done = run(dialogue, "có")
        assertEquals(1, env.emergencyStarted)
        assertEquals("Đang gọi khẩn cấp.", done.text)
    }

    @Test
    fun emergency_no_does_not_call() {
        val env = FakeEnv()
        val dialogue = VoiceDialogue(env)
        run(dialogue, "gọi khẩn cấp")
        val reply = run(dialogue, "không")
        assertEquals(0, env.emergencyStarted)
        assertTrue(reply.text.contains("huỷ"))
    }

    @Test
    fun negations_and_questions_cannot_confirm_an_emergency_call() {
        for (heard in listOf(
            "đừng gọi", "dung goi nua", "khoan gọi", "chưa gọi", "thôi, gọi sau",
            "gọi cho ai vậy", "có cần gọi không", "tôi có câu hỏi", "mấy giờ rồi", "gửi đi",
        )) {
            val env = FakeEnv()
            val dialogue = VoiceDialogue(env)
            run(dialogue, "khẩn cấp")
            run(dialogue, heard)
            assertEquals(heard, 0, env.emergencyStarted)
        }
    }

    @Test
    fun confirmation_cannot_be_reused_for_another_number() {
        val env = FakeEnv()
        val dialogue = VoiceDialogue(env)
        run(dialogue, "khẩn cấp")
        env.number = "000"
        run(dialogue, "có")
        assertEquals(0, env.emergencyStarted)
        assertFalse(dialogue.isAwaitingAnswer)
    }

    @Test
    fun emergency_unclear_then_stop_does_not_call() {
        val env = FakeEnv()
        val dialogue = VoiceDialogue(env)
        run(dialogue, "khẩn cấp")
        assertTrue(run(dialogue, "ờ").listenForAnswer)
        run(dialogue, "dừng")
        assertEquals(0, env.emergencyStarted)
        assertFalse(dialogue.isAwaitingAnswer)
    }

    @Test
    fun answering_an_old_prompt_after_cancellation_does_not_call() {
        val env = FakeEnv()
        val dialogue = VoiceDialogue(env)
        run(dialogue, "khẩn cấp")
        dialogue.cancel()
        run(dialogue, "có")
        assertEquals(0, env.emergencyStarted)
    }

    @Test
    fun emergency_unclear_twice_cancels() {
        val env = FakeEnv()
        val dialogue = VoiceDialogue(env)
        run(dialogue, "khẩn cấp")
        run(dialogue, "ờ")
        val end = run(dialogue, "ờ")
        assertFalse(end.listenForAnswer)
        assertEquals(0, env.emergencyStarted)
        assertTrue(end.text.contains("huỷ"))
    }

    @Test
    fun emergency_without_a_saved_number_opens_safety() {
        val env = FakeEnv(number = "")
        val reply = run(VoiceDialogue(env), "khẩn cấp")
        assertEquals(listOf(VoiceScreen.SAFETY), env.opened)
        assertFalse(reply.listenForAnswer)
        assertEquals(0, env.emergencyStarted)
    }

    @Test
    fun glasses_status_is_spoken() {
        assertEquals("Kính đang hoạt động.", run(VoiceDialogue(FakeEnv()), "kính thế nào").text)
    }

    @Test
    fun open_screen_navigates_and_confirms() {
        val env = FakeEnv()
        val reply = run(VoiceDialogue(env), "mở hồ sơ")
        assertEquals(listOf(VoiceScreen.PROFILE), env.opened)
        assertEquals("Đã mở Hồ sơ.", reply.text)
    }

    @Test
    fun help_lists_the_commands() {
        val reply = run(VoiceDialogue(FakeEnv()), "trợ giúp")
        assertTrue(reply.text.contains("kính thế nào"))
        assertFalse(reply.text.contains("nhắn"))
        assertTrue(reply.text.contains("Khẩn cấp"))
        assertTrue(reply.text.contains("Dừng"))
    }

    @Test
    fun not_understood_repeats_what_was_heard_and_suggests() {
        val reply = run(VoiceDialogue(FakeEnv()), "hôm nay trời đẹp quá")
        assertTrue(reply.text.contains("hôm nay trời đẹp quá"))
        assertTrue(reply.text.contains("trợ giúp"))
    }

    @Test
    fun nothing_heard_is_never_silent() {
        val dialogue = VoiceDialogue(FakeEnv())
        assertTrue(dialogue.nothingHeard().text.isNotBlank())
        assertTrue(runBlocking { dialogue.handle(listOf("", "  ")) }.text.isNotBlank())
    }

    @Test
    fun nothing_heard_while_waiting_for_an_answer_cancels() {
        val env = FakeEnv()
        val dialogue = VoiceDialogue(env)
        run(dialogue, "khẩn cấp")
        val reply = dialogue.nothingHeard()
        assertFalse(dialogue.isAwaitingAnswer)
        assertTrue(reply.text.contains("huỷ"))
        assertEquals(0, env.emergencyStarted)
    }

    @Test
    fun stop_clears_everything() {
        val dialogue = VoiceDialogue(FakeEnv())
        run(dialogue, "khẩn cấp")
        dialogue.cancel()
        assertFalse(dialogue.isAwaitingAnswer)
    }
}
