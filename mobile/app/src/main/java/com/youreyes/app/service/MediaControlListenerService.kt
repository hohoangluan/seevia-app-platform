package com.youreyes.app.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.youreyes.app.network.PhoneEventSender

/** The existing notification access also receives messages from the supported apps. */
class MediaControlListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = notificationApps[sbn.packageName] ?: return
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        // A ringing call is an ongoing notification with a full-screen intent; active and missed calls have none.
        val isCall = notification.category == Notification.CATEGORY_CALL
        if (if (isCall) notification.fullScreenIntent == null else sbn.isOngoing) return

        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val now = System.currentTimeMillis()
        val style = if (!isCall && app != "Grab") {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
                ?.messages.orEmpty()
        } else emptyList()
        val group = if (extras.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION)) {
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        } else {
            !extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE).isNullOrBlank()
        }
        if (style.isNotEmpty()) {
            val incoming = style.mapNotNull { message ->
                message.person?.name?.let {
                    AppNotice(
                        sbn.packageName, sbn.key, message.timestamp.takeIf { time -> time > 0 } ?: sbn.postTime,
                        it.toString(), message.text?.toString().orEmpty(),
                        group = group, messageTime = message.timestamp.takeIf { time -> time > 0 },
                    )
                }
            }
            // MessagingStyle carries previous messages too. Only the newest entry can trigger speech.
            val latest = style.maxByOrNull { it.timestamp }
            val notice = incoming.maxByOrNull { it.date }
            incoming.filter { it != notice }.forEach { appNoticeInbox.accept(it, now, announce = false) }
            if (notice != null) {
                val newestIsIncoming = (latest?.timestamp == notice.messageTime || notice.messageTime == null)
                announce(appNoticeInbox.accept(notice, now, announce = newestIsIncoming))
            }
            return
        }
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        announce(appNoticeInbox.accept(
            AppNotice(sbn.packageName, sbn.key, sbn.postTime, title, text, group = group, call = isCall),
            now,
        ))
    }

    private fun announce(notice: NoticeAnnouncement?) {
        if (notice == null) return
        PhoneEventSender.send(
            this, if (notice.call) "app_call_incoming" else "app_message_received",
            app = notice.app, sender = notice.sender,
        )
    }
}
