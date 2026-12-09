package com.youreyes.app.actions

import com.youreyes.app.service.AppNotice
import com.youreyes.app.service.AppNoticeInbox
import com.youreyes.app.telephony.smsNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMessagesTest {
    private val now = 1_000_000_000L

    @Test
    fun `SMS events require a contact and expose only the name and tail`() {
        assertNull(smsNotice("0900000768") { null })
        assertNull(smsNotice("0900000768") { "0900000768" })
        assertEquals("Mẹ" to "768", smsNotice("+84 90 000 768") { "Mẹ" })
    }

    @Test
    fun `inbox ignores other apps ongoing summaries and duplicate updates but keeps group chat`() {
        val inbox = AppNoticeInbox()
        val notice = AppNotice("com.zing.zalo", "key", now, "Mẹ", "Tin mẫu")
        assertNull(inbox.accept(notice.copy(packageName = "com.google.android.apps.messaging"), now))
        assertNull(inbox.accept(notice.copy(ongoing = true), now))
        assertNull(inbox.accept(notice.copy(summary = true), now))
        val first = inbox.accept(notice, now)
        assertEquals("Zalo", first?.app)
        assertNull(inbox.accept(notice.copy(date = now + 1), now + 1))
        assertNull(inbox.accept(notice.copy(key = "other", date = now + 1000, text = "Tin kế"), now + 1000))
        assertNull(inbox.accept(notice.copy(key = "group", sender = "Nhóm", group = true), now))
        assertEquals(3, inbox.recent(now + 1000).size)
        val incoming = inbox.accept(notice.copy(key = "call", call = true), now + 1000)
        assertTrue(incoming?.call == true)
        assertEquals(3, inbox.recent(now + 1000).size)
        assertTrue(inbox.recent(now + 48 * 60 * 60_000L + 1001).isEmpty())
    }

    @Test
    fun `reading merges by date and retains app messages without SMS permission`() {
        val inbox = AppNoticeInbox()
        repeat(22) { i ->
            inbox.accept(AppNotice("com.grabtaxi.passenger", "key", now + i, "Đơn hàng", "Tin $i"), now + i)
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
}
