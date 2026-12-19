package com.youreyes.app.actions

import android.Manifest
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.Sms
import com.youreyes.app.core.Timestamps
import com.youreyes.app.service.MAX_PHONE_MESSAGES
import com.youreyes.app.service.PHONE_INBOX_WINDOW_MS
import com.youreyes.app.service.PhoneNotice
import com.youreyes.app.service.appNoticeInbox
import com.youreyes.app.service.limitCodePoints
import com.youreyes.app.service.safeAnnouncementName

private const val UNKNOWN_SMS_SENDER = "Người gửi không rõ"

internal data class InboxSms(val id: String, val address: String, val body: String, val date: Long)

class SmsReadHandler : ActionHandler {
    override fun execute(context: Context?, paramsJson: String): ActionExecutionResult {
        if (context == null) return failure("SMS_READ_FAILED", "No context available")
        val now = System.currentTimeMillis()
        return readSms(
            now,
            hasPermission(context, Manifest.permission.READ_SMS),
            unread = { cutoff -> unreadInbox(context, cutoff) },
            contactName = { address -> lookupSender(context, address) },
            notices = appNoticeInbox.recent(now),
        )
    }
}

/** Formats the provider's newest-first rows for the device report. */
internal fun readSms(
    now: Long,
    canRead: Boolean,
    unread: (Long) -> List<InboxSms>,
    contactName: (String) -> String?,
    notices: List<PhoneNotice> = emptyList(),
): ActionExecutionResult {
    val appMessages = notices.map { notice ->
        notice.date to buildMap<String, Any> {
            put("id", notice.id)
            put("from", notice.sender)
            put("text", notice.text)
            put("received_at", Timestamps.utc(notice.date))
            put("app", notice.app)
            notice.title?.let { put("title", it) }
            if (notice.group) put("group", true)
        }
    }
    fun result(sms: List<Pair<Long, Map<String, Any>>>): ActionExecutionResult =
        success("messages" to (sms + appMessages).sortedByDescending { it.first }
            .take(MAX_PHONE_MESSAGES).map { it.second })

    val denied = failure("SMS_READ_PERMISSION_DENIED", "READ_SMS permission not granted")
    if (!canRead) return if (appMessages.isEmpty()) denied else result(emptyList())
    return try {
        val smsMessages = unread(now - PHONE_INBOX_WINDOW_MS).take(MAX_PHONE_MESSAGES).map { sms ->
            val address = sms.address.trim()
            val (label, tail) = smsSender(address, contactName)
            // The owner asked to hear the number of an unknown sender. Arrival events still carry only its tail.
            val unknownNumber = tail == null && ContactLookup.looksLikePhoneNumber(address)
            val sender = if (unknownNumber) address.filter { it.isDigit() || it == '+' } else label
            sms.date to buildMap {
                put("id", sms.id)
                put("from", sender)
                put("text", sms.body.limitCodePoints(1000))
                put("received_at", Timestamps.utc(sms.date))
                if (tail != null) put("number_tail", tail)
            }
        }
        result(smsMessages)
    } catch (_: SecurityException) {
        if (appMessages.isEmpty()) denied else result(emptyList())
    } catch (_: RuntimeException) {
        if (appMessages.isEmpty()) failure("SMS_READ_FAILED", "Could not read SMS inbox") else result(emptyList())
    }
}

/** Spoken sender of an SMS. The tail is present only when a contact name needs it to tell two numbers apart. */
internal fun smsSender(address: String, contactName: (String) -> String?): Pair<String, String?> {
    if (!ContactLookup.looksLikePhoneNumber(address)) {
        return (address.safeAnnouncementName() ?: UNKNOWN_SMS_SENDER) to null
    }
    val tail = address.filter { it in '0'..'9' }.takeLast(3)
    val contact = contactName(address)?.safeAnnouncementName() ?: return "số đuôi $tail" to null
    return contact to tail.takeIf { it.length == 3 }
}

private fun unreadInbox(context: Context, cutoff: Long): List<InboxSms> {
    val columns = arrayOf(Sms._ID, Sms.ADDRESS, Sms.BODY, Sms.DATE)
    val cursor = context.contentResolver.query(
        Sms.Inbox.CONTENT_URI,
        columns,
        "${Sms.READ} = ? AND ${Sms.DATE} >= ?",
        arrayOf("0", cutoff.toString()),
        "${Sms.DATE} DESC, ${Sms._ID} DESC",
    ) ?: error("SMS inbox unavailable")
    return cursor.use {
        val id = it.getColumnIndexOrThrow(Sms._ID)
        val address = it.getColumnIndexOrThrow(Sms.ADDRESS)
        val body = it.getColumnIndexOrThrow(Sms.BODY)
        val date = it.getColumnIndexOrThrow(Sms.DATE)
        buildList {
            while (size < MAX_PHONE_MESSAGES && it.moveToNext()) {
                add(InboxSms(it.getString(id), it.getString(address).orEmpty(), it.getString(body).orEmpty(),
                    it.getLong(date)))
            }
        }
    }
}

internal fun lookupSender(context: Context, address: String): String? {
    if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) return null
    val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
    return try {
        context.contentResolver.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: SecurityException) {
        null
    }
}
