package com.youreyes.app.voice

import com.youreyes.app.voice.VoiceText.Words

/** Screens a command can open. [spoken] is how the app names it aloud. */
enum class VoiceScreen(val spoken: String, internal val keywords: List<String>) {
    HOME("Trang chủ", listOf("trang chu", "man hinh chinh", "ve nha", "trang dau")),
    FEATURES("Tính năng", listOf("tinh nang")),
    SAFETY("An toàn", listOf("an toan", "sos")),
    PROFILE("Hồ sơ", listOf("ho so", "cai dat")),
    CARE("Người thân", listOf("nguoi than", "lien he", "danh ba")),
    GLASSES("Kính", listOf("lien ket kinh", "kinh")),
    DISPLAY("Hiển thị", listOf("hien thi", "co chu", "chu to", "tuong phan")),
    GUIDE("Hướng dẫn", listOf("huong dan", "cach dung")),
    ACTIVITY_LOG("Lịch sử hoạt động", listOf("lich su", "nhat ky", "hoat dong")),
    SUPPORT("Hỗ trợ", listOf("ho tro", "gop y", "phan hoi")),
    AUTH("Tài khoản", listOf("tai khoan", "dang nhap", "dang ky")),
    READINESS("Kiểm tra sẵn sàng", listOf("kiem tra", "san sang")),
}

sealed interface VoiceCommand {
    data object GlassesStatus : VoiceCommand
    data object Emergency : VoiceCommand
    data class Open(val screen: VoiceScreen) : VoiceCommand
    data class OpenUnknown(val spoken: String) : VoiceCommand
    data object Help : VoiceCommand
    data object Stop : VoiceCommand
    data class Unknown(val heard: String) : VoiceCommand
}

/**
 * Turns what the recogniser heard into a [VoiceCommand]. Tolerant on purpose: tone marks may be
 * missing and filler words ("làm ơn", "nhé") are ignored. The dialogue asks for
 * voice confirmation before an emergency call.
 */
object VoiceParser {

    private fun p(vararg phrases: String): List<List<String>> =
        phrases.map { VoiceText.phrase(it) }.sortedByDescending { it.size }

    private val leadFiller = p(
        "lam on", "vui long", "xin", "hay", "giup toi", "giup minh", "cho toi", "cho minh", "toi muon", "minh muon",
        "toi can", "minh can", "bay gio", "seevia", "see via", "ok",
    )
    private val trailFiller = p("nhe", "giup toi", "giup minh", "ngay", "ngay bay gio")

    private val stopPhrases = setOf(
        "dung", "dung lai", "thoi", "thoi nhe", "huy", "huy bo", "im", "im lang", "thoat", "ket thuc", "khong can",
    )

    private val messagePrefixes = p(
        "nhan tin cho", "nhan tin toi", "nhan tin den", "nhan tin", "nhan cho", "nhan toi", "nhan",
        "gui tin nhan cho", "gui tin nhan toi", "gui tin nhan den", "gui tin nhan", "gui tin cho", "gui tin toi", "gui tin",
        "soan tin cho", "soan tin", "viet tin cho", "viet tin",
    )
    private val readPrefixes = p("doc tin", "nhan tin nhan", "co tin nhan")
    private val callPrefixes = p("goi dien cho", "goi dien toi", "goi dien den", "goi dien", "goi cho", "goi toi", "goi den", "goi")
    private val openPrefixes = p(
        "mo ra", "mo", "vao", "chuyen den", "chuyen toi", "chuyen sang", "den man hinh", "toi man hinh", "di den", "di toi", "xem",
    )
    private val openNoise = setOf("man", "hinh", "trang", "muc", "phan", "tab", "cho", "toi", "cua", "tai")

    fun parse(heard: String): VoiceCommand {
        var words = Words.of(heard)
        if (words.isEmpty) return VoiceCommand.Unknown("")
        words = stripFiller(words)
        if (words.isEmpty) return VoiceCommand.Unknown(heard.trim())
        val joined = words.joined()

        if (joined in stopPhrases) return VoiceCommand.Stop
        val callPrefix = callPrefixes.firstOrNull { words.startsWith(it) }
        if (callPrefix != null) {
            return if (isEmergencyWords(words.drop(callPrefix.size).joined())) {
                VoiceCommand.Emergency
            } else {
                VoiceCommand.Unknown(heard.trim())
            }
        }
        // An obsolete request to send/read a message must not be mistaken for SOS.
        if (messagePrefixes.any { words.startsWith(it) } || readPrefixes.any { words.startsWith(it) }) {
            return VoiceCommand.Unknown(heard.trim())
        }
        if (isHelp(joined)) return VoiceCommand.Help
        // "Mở SOS" requests the Safety screen. A bare "SOS" still starts confirmation.
        if ("sos" in words.folded && openPrefixes.any { words.startsWith(it) }) {
            return VoiceCommand.Open(VoiceScreen.SAFETY)
        }
        if (isEmergencyWords(joined)) {
            return if (words.folded.any { it in noWords }) VoiceCommand.Stop else VoiceCommand.Emergency
        }
        if (mentionsGlasses(words)) return VoiceCommand.GlassesStatus
        openPrefixes.firstOrNull { words.startsWith(it) }?.let { prefix ->
            return parseOpen(words.drop(prefix.size))
        }
        // A bare screen name ("hồ sơ") opens it.
        screenFor(words)?.let { if (it.matchedWholeUtterance) return VoiceCommand.Open(it.screen) }
        return VoiceCommand.Unknown(heard.trim())
    }

    /** Prefer the first understood alternative, keeping the best transcript on failure. */
    fun parseBest(alternatives: List<String>): VoiceCommand {
        val parsed = alternatives.filter { it.isNotBlank() }.map(::parse)
        return parsed.firstOrNull { it !is VoiceCommand.Unknown && it !is VoiceCommand.OpenUnknown }
            ?: parsed.firstOrNull { it !is VoiceCommand.Unknown }
            ?: parsed.firstOrNull()
            ?: VoiceCommand.Unknown("")
    }

    /** "có" / "không" after a question. null when it is neither (or both). */
    fun parseConfirmation(heard: String, forCall: Boolean = false): Boolean? {
        val reply = VoiceText.fold(heard).removeSuffix(" a")
        if (reply == "co khong") return null
        if (reply.split(' ').any { it in noWords }) return false
        if (!forCall && reply == "gui di") return true
        // "Gọi cho ai vậy?" and "mấy giờ rồi" contain words that can also mean yes.
        // Only an entire affirmative reply may authorise an emergency call.
        if (reply in yesPhrases || reply in callPhrases) return true
        if (yesPhrases.any { reply.startsWith("$it ") && reply.removePrefix("$it ") in callPhrases }) return true
        return null
    }

    private val yesPhrases = setOf(
        "co", "vang", "u", "ok", "oke", "okay", "duoc", "yes", "dong y", "chac chan", "xac nhan",
        "da co", "da vang", "toi dong y",
    )
    private val callPhrases = setOf("goi", "goi di", "goi ngay", "goi giup toi", "goi giup minh")
    private val noWords = setOf("khong", "huy", "thoi", "khoi", "sai", "no", "dung", "chua", "khoan")

    // ---- internals ----

    private fun stripFiller(input: Words): Words {
        var words = input
        var changed = true
        while (changed && !words.isEmpty) {
            changed = false
            leadFiller.firstOrNull { words.size > it.size && words.startsWith(it) }?.let {
                words = words.drop(it.size); changed = true
            }
            val tail = trailFiller.firstOrNull { filler ->
                words.size > filler.size && words.folded.takeLast(filler.size) == filler
            }
            if (tail != null) {
                words = words.dropLast(tail.size); changed = true
            }
        }
        return words
    }

    private fun isHelp(joined: String): Boolean =
        joined.startsWith("giup") || joined == "giup do" || joined.contains("tro giup") || joined.contains("lenh nao") ||
            joined.contains("lenh gi") || joined.contains("co the noi gi") || joined.contains("noi nhu the nao") ||
            joined.contains("noi gi")

    private fun isEmergencyWords(joined: String): Boolean =
        joined.contains("khan cap") || joined.contains("cap cuu") || joined == "sos" || joined.split(' ').contains("sos") ||
            joined == "cuu toi" || joined == "cuu minh" || joined == "cuu"

    private fun mentionsGlasses(words: Words): Boolean {
        val f = words.folded
        val hasPin = "pin" in f
        val hasKinh = "kinh" in f
        if (hasPin && (hasKinh || f.size <= 4)) return true
        if (!hasKinh) return false
        val ask = listOf("the nao", "ket noi", "tinh trang", "sao", "con", "hoat dong", "online", "khong", "bao nhieu")
        return ask.any { words.containsPhrase(VoiceText.phrase(it)) }
    }

    private fun parseOpen(rest: Words): VoiceCommand {
        if (rest.isEmpty) return VoiceCommand.OpenUnknown("")
        // "trang chủ" is a screen name although "trang" is also a filler word: try the words as said first.
        screenFor(rest)?.let { return VoiceCommand.Open(it.screen) }
        val kept = rest.folded.indices.filter { rest.folded[it] !in openNoise }
        val cleaned = Words.of(kept.joinToString(" ") { rest.original[it] })
        val hit = screenFor(cleaned) ?: return VoiceCommand.OpenUnknown(rest.originalText())
        return VoiceCommand.Open(hit.screen)
    }

    private class ScreenHit(val screen: VoiceScreen, val matchedWholeUtterance: Boolean)

    private fun screenFor(words: Words): ScreenHit? {
        var best: ScreenHit? = null
        var bestLen = 0
        for (screen in VoiceScreen.entries) {
            for (keyword in screen.keywords) {
                val phrase = VoiceText.phrase(keyword)
                if (words.containsPhrase(phrase) && phrase.size > bestLen) {
                    bestLen = phrase.size
                    best = ScreenHit(screen, words.size == phrase.size || words.size <= phrase.size + 1)
                }
            }
        }
        return best
    }
}
