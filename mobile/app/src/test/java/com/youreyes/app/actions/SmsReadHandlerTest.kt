package com.youreyes.app.actions

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsReadHandlerTest {
    private val now = 1_000_000_000L

    @Test
    fun `reads up to twenty messages from the 48 hour inbox and formats senders and text`() {
        val body = "a".repeat(999) + "🙂" + "b"
        val records = listOf(
            InboxSms("3", "+84 000 000 768", body, now),
            InboxSms("2", "Viettel", "Tin mẫu", now - 1),
            InboxSms("1", "0000004321", "", now - 2),
        )
        val result = readSms(
            now, true,
            unread = { cutoff ->
                assertEquals(now - 48 * 60 * 60_000L, cutoff)
                records + List(20) { InboxSms("more-$it", "Viettel", "Tin mẫu", now - 3) }
            },
            contactName = { number -> if (number == "0000004321") "Mẹ" else null },
        ) as ActionExecutionResult.Success
        val messages = result.resultData["messages"] as List<*>
        assertEquals(20, messages.size)
        assertEquals(
            mapOf("id" to "3", "from" to "+84000000768", "text" to body.dropLast(1),
                "received_at" to "1970-01-12T13:46:40Z"),
            messages[0],
        )
        assertEquals("Viettel", (messages[1] as Map<*, *>)["from"])
        assertEquals("Mẹ", (messages[2] as Map<*, *>)["from"])
    }

    @Test
    fun `denied permission skips inbox and provider errors return a safe failure`() {
        val denied = readSms(now, false, { error("Inbox must not be accessed") }, { null })
            as ActionExecutionResult.Error
        assertEquals("SMS_READ_PERMISSION_DENIED", denied.errorPayload.code)

        val revoked = readSms(now, true, { throw SecurityException("private") }, { null })
            as ActionExecutionResult.Error
        assertEquals("SMS_READ_PERMISSION_DENIED", revoked.errorPayload.code)

        val failed = readSms(now, true, { error("private") }, { null }) as ActionExecutionResult.Error
        assertEquals("SMS_READ_FAILED", failed.errorPayload.code)
        assertEquals("Could not read SMS inbox", failed.errorPayload.message)
    }

    @Test
    fun `empty inbox is a success`() {
        assertEquals(
            ActionExecutionResult.Success(mapOf("messages" to emptyList<Any>())),
            readSms(now, true, { emptyList() }, { null }),
        )
    }
}
