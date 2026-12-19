package com.youreyes.app.actions

import android.app.Notification
import android.app.NotificationManager
import com.youreyes.app.service.AppNotice
import com.youreyes.app.service.AppNoticeInbox
import com.youreyes.app.service.isSpokenNotice
import com.youreyes.app.telephony.smsNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMessagesTest {
    private val now = 1_000_000_000L

    @Test
    fun `SMS events announce strangers and brands without exposing the full number`() {
        assertEquals("số đuôi 768" to null, smsNotice("0900000768") { null })
        assertEquals("số đuôi 768" to null, smsNotice("0900000768") { "0900000768" })
        assertEquals("Viettel" to null, smsNotice("Viettel") { error("brand senders are not looked up") })
        assertEquals("số đuôi 191" to null, smsNotice("191") { null })
        assertNull(smsNotice(" ") { null })
        assertEquals("Mẹ" to "768", smsNotice("+84 90 000 768") { "Mẹ" })
    }

    @Test
    fun `inbox ignores ongoing summaries and duplicate updates and announces group chat`() {
        val inbox = AppNoticeInbox()
        val notice = AppNotice("Zalo", "key", now, "Mẹ", "Tin mẫu")
        assertNull(inbox.accept(notice.copy(ongoing = true), now))
        assertNull(inbox.accept(notice.copy(summary = true), now))
        val first = inbox.accept(notice, now)
        assertEquals("Zalo", first?.app)
        assertNull(inbox.accept(notice.copy(date = now + 1), now + 1))
        assertEquals(first, inbox.accept(notice.copy(key = "other", date = now + 1000, text = "Tin kế"), now + 1000))
        assertEquals("Nhóm", inbox.accept(notice.copy(key = "group", sender = "Nhóm", group = true), now)?.sender)
        assertEquals(3, inbox.recent(now + 1000).size)
        val incoming = inbox.accept(notice.copy(key = "call", call = true), now + 1000)
        assertTrue(incoming?.call == true)
        assertNull(inbox.accept(notice.copy(key = "call", call = true), now + 2000))
        assertEquals(3, inbox.recent(now + 1000).size)
        assertTrue(inbox.recent(now + 48 * 60 * 60_000L + 1001).isEmpty())
    }

    @Test
    fun `reading merges by date and retains app messages without SMS permission`() {
        val inbox = AppNoticeInbox()
        repeat(22) { i ->
            inbox.accept(AppNotice("Grab", "key", now + i, "Đơn hàng", "Tin $i", chat = false), now + i)
        }
        val recent = inbox.recent(now + 22)
        assertEquals(20, recent.size)
        assertEquals(20, recent.map { it.id }.distinct().size)
        val onlyApp = readSms(now + 22, false, { error("no SMS permission") }, { null }, recent)
            as ActionExecutionResult.Success
        assertEquals(20, (onlyApp.resultData["messages"] as List<*>).size)
        val mixed = readSms(now + 22, true, { listOf(InboxSms("1", "Mẹ", "SMS", now + 22)) }, { null }, recent)
            as ActionExecutionResult.Success
        val rows = mixed.resultData["messages"] as List<*>
        assertEquals(20, rows.size)
        assertEquals("1", (rows[0] as Map<*, *>)["id"])
        val grab = rows[1] as Map<*, *>
        assertEquals("Grab", grab["app"])
        assertEquals("Đơn hàng", grab["title"])
        assertFalse((grab["id"] as String).equals("1"))
    }

    @Test
    fun `an app that asked to alert once is announced only the first time it posts`() {
        val inbox = AppNoticeInbox()
        val notice = AppNotice("Shopee", "key", now, "Đơn hàng", "Đang giao", chat = false, alertOnce = true)
        assertEquals("Shopee", inbox.accept(notice, now)?.sender)
        assertNull(inbox.accept(notice.copy(text = "Đã giao"), now + 1))
        assertEquals(2, inbox.recent(now + 1).size)
    }

    @Test
    fun `only alerting dismissible notices of other apps are spoken`() {
        fun spoken(
            app: String = "com.shopee.vn", clearable: Boolean = true, category: String? = null,
            progress: Boolean = false, importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
        ) = isSpokenNotice(app, setOf("own", "sms", null), clearable, category, progress, importance)
        assertTrue(spoken())
        assertTrue(spoken(category = Notification.CATEGORY_MISSED_CALL))
        assertFalse(spoken(app = "sms"))
        assertFalse(spoken(clearable = false))
        assertFalse(spoken(category = Notification.CATEGORY_TRANSPORT))
        assertFalse(spoken(progress = true))
        assertFalse(spoken(importance = NotificationManager.IMPORTANCE_LOW))
    }
}
