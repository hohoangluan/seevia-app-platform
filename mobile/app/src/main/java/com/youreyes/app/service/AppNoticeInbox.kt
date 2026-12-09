package com.youreyes.app.service

import java.security.MessageDigest

internal const val PHONE_INBOX_WINDOW_MS = 48 * 60 * 60_000L
internal const val MAX_PHONE_MESSAGES = 20
private const val ANNOUNCE_WINDOW_MS = 30_000L

internal val notificationApps = mapOf(
    "com.zing.zalo" to "Zalo",
    "com.facebook.orca" to "Messenger",
    "org.telegram.messenger" to "Telegram",
    "com.whatsapp" to "WhatsApp",
    "com.viber.voip" to "Viber",
    "com.grabtaxi.passenger" to "Grab",
)

internal data class AppNotice(
    val packageName: String,
    val key: String,
    val date: Long,
    val sender: String,
    val text: String,
    val group: Boolean = false,
    val ongoing: Boolean = false,
    val summary: Boolean = false,
    val call: Boolean = false,
    val messageTime: Long? = null,
)

internal data class PhoneNotice(
    val id: String,
    val date: Long,
    val app: String,
    val sender: String,
    val text: String,
    val title: String?,
    val group: Boolean,
)

internal data class NoticeAnnouncement(val app: String, val sender: String, val call: Boolean)

internal fun String.limitCodePoints(limit: Int): String =
    substring(0, offsetByCodePoints(0, minOf(limit, codePointCount(0, length))))

internal fun String.safeAnnouncementName(): String? =
    trim().limitCodePoints(160).takeIf { it.isNotBlank() && it.count(Char::isDigit) < 5 }

/** Local notification history. No notification body is written to disk or included in an arrival event. */
internal class AppNoticeInbox {
    private val messages = mutableMapOf<String, PhoneNotice>()
    private val recentAnnouncements = linkedMapOf<NoticeAnnouncement, Long>()

    @Synchronized
    fun accept(notice: AppNotice, now: Long, announce: Boolean = true): NoticeAnnouncement? {
        val app = notificationApps[notice.packageName] ?: return null
        if (notice.ongoing || notice.summary || notice.date < now - PHONE_INBOX_WINDOW_MS) return null

        val sender = if (app == "Grab") app else notice.sender.safeAnnouncementName() ?: "Người gửi không rõ"
        if (!notice.call) {
            val text = notice.text.trim().limitCodePoints(1000)
            if (text.isEmpty()) return null
            val title = notice.sender.trim().limitCodePoints(160).takeIf { app == "Grab" && it.isNotBlank() }
            val identity = listOf(notice.key, notice.messageTime?.toString().orEmpty(), notice.sender, text)
                .joinToString("\u0000")
            val hash = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val id = "app:$hash"
            prune(now)
            if (id in messages) return null
            messages[id] = PhoneNotice(id, notice.date, app, sender, text, title, notice.group)
            if (messages.size > MAX_PHONE_MESSAGES) {
                messages.values.minByOrNull { it.date }?.let { messages.remove(it.id) }
            }
            if (notice.group || !announce) return null
        }

        recentAnnouncements.entries.removeAll { now - it.value >= ANNOUNCE_WINDOW_MS }
        val announcement = NoticeAnnouncement(app, sender, notice.call)
        if (announcement in recentAnnouncements) return null
        recentAnnouncements[announcement] = now
        if (recentAnnouncements.size > 128) recentAnnouncements.remove(recentAnnouncements.keys.first())
        return announcement
    }

    @Synchronized
    fun recent(now: Long): List<PhoneNotice> {
        prune(now)
        return messages.values.sortedByDescending { it.date }
    }

    private fun prune(now: Long) {
        messages.values.removeAll { it.date < now - PHONE_INBOX_WINDOW_MS }
    }
}

internal val appNoticeInbox = AppNoticeInbox()
