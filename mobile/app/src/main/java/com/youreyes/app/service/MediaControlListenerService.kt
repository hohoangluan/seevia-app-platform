package com.youreyes.app.service

import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ApplicationInfo
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.youreyes.app.network.PhoneEventSender

private const val SYSTEM_UI = "com.android.systemui"
private const val APP_INFO_EXTRA = "android.appInfo"

/** The existing notification access also reads every alerting notification for the glasses. */
class MediaControlListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        // A ringing call is an ongoing notification with a full-screen intent; active and missed calls have none.
        val isCall = notification.category == Notification.CATEGORY_CALL
        if (if (isCall) notification.fullScreenIntent == null else sbn.isOngoing) return

        val extras = notification.extras
        val chatApp = chatApps[sbn.packageName]
        if (chatApp == null && (isCall || !isSpokenNotice(
                sbn.packageName, setOf(packageName, Telephony.Sms.getDefaultSmsPackage(this), "android", SYSTEM_UI),
                sbn.isClearable, notification.category, extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0,
                importanceOf(sbn),
            ))
        ) return
        val app = chatApp ?: appLabel(sbn)
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val now = System.currentTimeMillis()
        val style = if (!isCall) {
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
                        app, sbn.key, message.timestamp.takeIf { time -> time > 0 } ?: sbn.postTime,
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
            AppNotice(
                app, sbn.key, sbn.postTime, title, text, group = group, call = isCall, chat = chatApp != null,
                alertOnce = notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0,
            ),
            now,
        ))
    }

    private fun importanceOf(sbn: StatusBarNotification): Int {
        val ranking = Ranking()
        return if (currentRanking?.getRanking(sbn.key, ranking) == true) ranking.importance
        else NotificationManager.IMPORTANCE_UNSPECIFIED
    }

    /** The notification carries its app's info, so the label is readable without seeing every installed package. */
    private fun appLabel(sbn: StatusBarNotification): String = runCatching {
        @Suppress("DEPRECATION") // the typed overload needs API 33
        val info = sbn.notification.extras.getParcelable<ApplicationInfo>(APP_INFO_EXTRA)
            ?: packageManager.getApplicationInfo(sbn.packageName, 0)
        packageManager.getApplicationLabel(info).toString().trim().limitCodePoints(60)
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: "ứng dụng khác"

    private fun announce(notice: NoticeAnnouncement?) {
        if (notice == null) return
        PhoneEventSender.send(
            this, if (notice.call) "app_call_incoming" else "app_message_received",
            app = notice.app, sender = notice.sender,
        )
    }
}
