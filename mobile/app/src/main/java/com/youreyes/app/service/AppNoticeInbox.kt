package com.youreyes.app.service

import android.app.Notification
import android.app.NotificationManager
import java.security.MessageDigest

internal const val PHONE_INBOX_WINDOW_MS = 48 * 60 * 60_000L
internal const val MAX_PHONE_MESSAGES = 20
private const val ANNOUNCE_WINDOW_MS = 30_000L

/** Apps whose notification title is the person who wrote, even without a messaging style. */
internal val chatApps = mapOf(
    "com.zing.zalo" to "Zalo",
    "com.facebook.orca" to "Messenger",
    "org.telegram.messenger" to "Telegram",
    "com.whatsapp" to "WhatsApp",
    "com.viber.voip" to "Viber",
)

private val quietCategories = setOf(
    Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE,
    Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_SYSTEM,
)

/**
 * Whether a notification outside [chatApps] is worth telling the wearer about: one that alerts and can be dismissed.
 * SMS comes from its own receiver, and media, downloads or silent notices would talk over the wearer all day.
 */
internal fun isSpokenNotice(
    packageName: String, ignoredPackages: Set<String?>, clearable: Boolean, category: String?, hasProgress: Boolean,
    importance: Int,
): Boolean = packageName !in ignoredPackages && clearable && category !in quietCategories && !hasProgress &&
    importance >= NotificationManager.IMPORTANCE_DEFAULT

internal data class AppNotice(
    val app: String,
    val key: String,
    val date: Long,
    val sender: String,
    val text: String,
    val group: Boolean = false,
    val ongoing: Boolean = false,
    val summary: Boolean = false,
    val call: Boolean = false,
    val messageTime: Long? = null,
    /** False for a notice written by the app itself: [sender] is then its title. */
    val chat: Boolean = true,
    /** The app asked not to alert again when it updates this notification. */
    val alertOnce: Boolean = false,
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
    private val announcedKeys = linkedMapOf<String, Long>()
    private val recentAnnouncements = linkedMapOf<NoticeAnnouncement, Long>()

    @Synchronized
    fun accept(notice: AppNotice, now: Long, announce: Boolean = true): NoticeAnnouncement? {
        val app = notice.app
        if (notice.ongoing || notice.summary || notice.date < now - PHONE_INBOX_WINDOW_MS) return null

        val sender = if (notice.chat) notice.sender.safeAnnouncementName() ?: "Người gửi không rõ" else app
        if (!notice.call) {
            val text = notice.text.trim().limitCodePoints(1000)
            if (text.isEmpty()) return null
            val title = notice.sender.trim().limitCodePoints(160).takeIf { !notice.chat && it.isNotBlank() }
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
            val update = announcedKeys.put(notice.key, now) != null
            if (announcedKeys.size > 128) announcedKeys.remove(announcedKeys.keys.first())
            if (!announce || (update && notice.alertOnce && !notice.chat)) return null
        }

        val announcement = NoticeAnnouncement(app, sender, notice.call)
        // Every new message is reported so the glasses can count them. Only a ringing call repeats itself.
        if (!notice.call) return announcement
        recentAnnouncements.entries.removeAll { now - it.value >= ANNOUNCE_WINDOW_MS }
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
