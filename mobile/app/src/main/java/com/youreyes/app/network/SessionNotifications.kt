package com.youreyes.app.network

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.youreyes.app.MainActivity

internal object SessionNotifications {
    fun showExpired(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val notifications = NotificationManagerCompat.from(context)
        if (!notifications.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "Tài khoản SeeVia", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val login = PendingIntent.getActivity(
            context,
            6,
            MainActivity.routeIntent(context, MainActivity.ROUTE_AUTH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Phiên đăng nhập hết hạn")
            .setContentText("Mở SeeVia để đăng nhập lại")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(login)
            .build()
        try {
            notifications.notify(ID_SESSION, notification)
        } catch (_: SecurityException) {
            // The permission can be revoked after the check above.
        }
    }

    private const val CHANNEL = "seevia_account"
    private const val ID_SESSION = 7003
}
