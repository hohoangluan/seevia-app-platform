package com.youreyes.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceParserTest {

    private fun parse(heard: String) = VoiceParser.parse(heard)

    @Test
    fun internet_communication_commands_are_no_longer_offered() {
        for (utterance in listOf("gọi mẹ", "nhắn mẹ con về muộn", "nhắn mẹ con đang khẩn cấp", "đọc tin nhắn")) {
            assertTrue(utterance, VoiceParser.parse(utterance) is VoiceCommand.Unknown)
        }
    }

    // ---- folding ----

    @Test
    fun fold_removes_tone_marks_and_maps_d_stroke() {
        assertEquals("me hoa", VoiceText.fold("Mẹ Hoa!"))
        assertEquals("dung dua", VoiceText.fold("Đúng ĐỪA"))
        assertEquals("a b", VoiceText.fold("a,   b"))
        assertEquals("", VoiceText.fold("  ...  "))
    }

    @Test
    fun glasses_status_variants() {
        listOf("kính thế nào", "kinh the nao", "pin kính", "pin kính còn bao nhiêu", "kính có kết nối không", "kính còn pin không", "tình trạng kính", "pin").forEach {
            assertEquals(it, VoiceCommand.GlassesStatus, parse(it))
        }
    }

    @Test
    fun emergency_variants() {
        listOf("khẩn cấp", "khan cap", "gọi khẩn cấp", "gọi cấp cứu", "SOS", "cứu tôi", "tôi cần cấp cứu").forEach {
            assertEquals(it, VoiceCommand.Emergency, parse(it))
        }
    }

    @Test
    fun negated_requests_do_not_start_sos() {
        for (heard in listOf("đừng gọi khẩn cấp", "không cần cấp cứu", "hủy SOS", "khoan gọi cấp cứu")) {
            assertEquals(heard, VoiceCommand.Stop, parse(heard))
        }
    }

    @Test
    fun open_screens() {
        assertEquals(VoiceCommand.Open(VoiceScreen.SAFETY), parse("mở SOS"))
        assertEquals(VoiceCommand.Open(VoiceScreen.SAFETY), parse("mở an toàn"))
        assertEquals(VoiceCommand.Open(VoiceScreen.PROFILE), parse("mở hồ sơ"))
        assertEquals(VoiceCommand.Open(VoiceScreen.HOME), parse("mở trang chủ"))
        assertEquals(VoiceCommand.Open(VoiceScreen.CARE), parse("mở màn hình người thân"))
        assertEquals(VoiceCommand.Open(VoiceScreen.GLASSES), parse("mở kính"))
        assertEquals(VoiceCommand.Open(VoiceScreen.DISPLAY), parse("vào hiển thị"))
        assertEquals(VoiceCommand.Open(VoiceScreen.ACTIVITY_LOG), parse("mo lich su hoat dong"))
        assertEquals(VoiceCommand.Open(VoiceScreen.GUIDE), parse("mở hướng dẫn"))
        assertEquals(VoiceCommand.Open(VoiceScreen.SUPPORT), parse("mở hỗ trợ"))
        assertEquals(VoiceCommand.Open(VoiceScreen.READINESS), parse("mở kiểm tra sẵn sàng"))
        assertEquals(VoiceCommand.Open(VoiceScreen.HOME), parse("trang chủ"))
    }

    @Test
    fun open_unknown_screen() {
        val c = parse("mở ngân hàng") as VoiceCommand.OpenUnknown
        assertEquals("ngân hàng", c.spoken)
        assertEquals(VoiceCommand.OpenUnknown(""), parse("mở"))
    }

    @Test
    fun hidden_screens_cannot_be_opened_by_voice() {
        assertTrue(parse("mở album") is VoiceCommand.OpenUnknown)
        assertTrue(parse("mở dịch thuật") is VoiceCommand.OpenUnknown)
        assertTrue(parse("mở cộng đồng") is VoiceCommand.OpenUnknown)
    }

    @Test
    fun help_and_stop() {
        listOf("trợ giúp", "tro giup", "giúp", "bạn làm được gì? có những lệnh nào", "tôi nói gì").forEach {
            assertEquals(it, VoiceCommand.Help, parse(it))
        }
        listOf("dừng", "dừng lại", "thôi", "huỷ", "im lặng").forEach {
            assertEquals(it, VoiceCommand.Stop, parse(it))
        }
    }

    @Test
    fun nonsense_and_empty_are_unknown_and_keep_what_was_heard() {
        assertEquals(VoiceCommand.Unknown("hôm nay trời đẹp quá"), parse("hôm nay trời đẹp quá"))
        assertEquals(VoiceCommand.Unknown(""), parse(""))
        assertEquals(VoiceCommand.Unknown(""), parse("   ...  "))
    }

    @Test
    fun best_alternative_falls_back_to_a_supported_command() {
        assertEquals(VoiceCommand.GlassesStatus, VoiceParser.parseBest(listOf("gọi mẹ", "kính thế nào")))
        assertEquals(VoiceCommand.Unknown("blah blah"), VoiceParser.parseBest(listOf("blah blah", "xin chào")))
        assertEquals(VoiceCommand.Unknown(""), VoiceParser.parseBest(emptyList()))
    }

    // ---- yes / no ----

    @Test
    fun confirmation_yes() {
        listOf("có", "Có ạ", "vâng", "đồng ý", "được", "ừ", "ok", "gọi đi", "gửi đi", "chắc chắn", "xác nhận").forEach {
            assertEquals(it, true, VoiceParser.parseConfirmation(it))
        }
    }

    @Test
    fun confirmation_accepts_polite_replies_but_not_requests_to_wait() {
        for (heard in listOf("vâng ạ", "có, gọi ngay", "gọi giúp tôi", "xác nhận gọi đi")) {
            assertEquals(heard, true, VoiceParser.parseConfirmation(heard))
        }
        for (heard in listOf("đừng gọi", "chưa gọi", "khoan gọi", "đừng, gọi sau")) {
            assertEquals(heard, false, VoiceParser.parseConfirmation(heard))
        }
    }

    @Test
    fun confirmation_no() {
        listOf("không", "không ạ", "huỷ", "thôi", "thôi không", "không cần", "không có").forEach {
            assertEquals(it, false, VoiceParser.parseConfirmation(it))
        }
    }

    @Test
    fun confirmation_unclear() {
        listOf("", "hôm nay", "có không", "mẹ").forEach {
            assertNull(it, VoiceParser.parseConfirmation(it))
        }
        assertFalse(VoiceParser.parseConfirmation("không") == true)
    }
}
