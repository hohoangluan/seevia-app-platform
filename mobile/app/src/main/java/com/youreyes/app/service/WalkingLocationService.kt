package com.youreyes.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.youreyes.app.actions.hasPermission
import com.youreyes.app.core.AppConfig
import com.youreyes.app.core.Timestamps
import com.youreyes.app.network.DeviceApiClient
import com.youreyes.app.network.HttpStatusException
import com.youreyes.app.network.NavigationLocationPayload
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Scoped to one glasses journey. Sends only the newest fix, with no offline backlog. */
class WalkingLocationService : Service() {
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private val manager by lazy { getSystemService(LocationManager::class.java) }
    @Volatile private var latest: Location? = null
    private val listener = LocationListener { fix -> latest = fix }
    private var upload: ScheduledFuture<*>? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission") // checked before requesting GPS, caught if revoked concurrently
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_ID)
        if (id == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        latestStartId = startId
        val readiness = starts[id]
        val issuedAt = intent.getLongExtra(EXTRA_ISSUED_AT, 0L)
        if (issuedAt < newestStart || readiness == null || readiness.isCancelled) {
            readiness?.complete(false)
            if (activeId == null) {
                runCatching { showForeground() }
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        val started = runCatching {
            val credentials = checkNotNull(AppConfig.deviceCredentials(this))
            val deviceId = checkNotNull(AppConfig.prefs(this).getString(AppConfig.KEY_DEVICE_ID, null))
            check(hasPermission(this, Manifest.permission.ACCESS_FINE_LOCATION))
            check(manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            showForeground()
            upload?.cancel(true)
            manager.removeUpdates(listener)
            latest = null
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, INTERVAL_MS, 0f, listener, Looper.getMainLooper())
            newestStart = issuedAt
            activeId = id
            val client = DeviceApiClient()
            val stream = NavigationUploadWindow(SystemClock.elapsedRealtime())
            upload = executor.scheduleWithFixedDelay({
                val now = SystemClock.elapsedRealtime()
                if (stream.expired(now)) {
                    stopUpload(id, issuedAt)
                } else {
                    val fix = latest
                    if (fix != null && fix.hasAccuracy() && stream.shouldSend(fix.elapsedRealtimeNanos, now)) {
                        val result = client.sendNavigationLocation(
                            credentials.baseUrl, credentials.bearerToken,
                            NavigationLocationPayload(deviceId, id, fix.latitude, fix.longitude, fix.accuracy,
                                Timestamps.utc(fix.time)),
                        )
                        result.onSuccess { active ->
                            if (active) stream.acknowledge(SystemClock.elapsedRealtime()) else stopUpload(id, issuedAt)
                        }.onFailure { error ->
                            if (error is HttpStatusException && error.status in setOf(401, 403, 404)) stopUpload(id, issuedAt)
                        }
                    }
                }
            }, 0, INTERVAL_MS, TimeUnit.MILLISECONDS)
        }.isSuccess
        if (!readiness.complete(started) || !started) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun stopUpload(id: String, issuedAt: Long) {
        mainHandler.post {
            if (activeId == id && newestStart == issuedAt) stopSelf(latestStartId)
        }
    }

    private fun showForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Dẫn đường đi bộ", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Đang gửi vị trí cho kính SeeVia")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        activeId = null
        upload?.cancel(true)
        executor.shutdownNow()
        runCatching { manager.removeUpdates(listener) }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ID = "navigation_id"
        private const val EXTRA_ISSUED_AT = "navigation_issued_at_ms"
        private const val CHANNEL_ID = "seevia_walking"
        private const val NOTIFICATION_ID = 4010
        private const val INTERVAL_MS = 2_500L
        private val starts = ConcurrentHashMap<String, CompletableFuture<Boolean>>()
        @Volatile private var activeId: String? = null
        private var newestStart = 0L // Accessed on the Android main thread.

        /** Called by the command worker. Success means Android entered the location FGS. */
        internal fun start(context: Context, id: String, issuedAt: Long): Boolean {
            val readiness = CompletableFuture<Boolean>()
            starts[id] = readiness
            return try {
                val intent = Intent(context, WalkingLocationService::class.java)
                    .putExtra(EXTRA_ID, id).putExtra(EXTRA_ISSUED_AT, issuedAt)
                ContextCompat.startForegroundService(context, intent)
                readiness.get(4, TimeUnit.SECONDS)
            } catch (_: Exception) {
                false
            } finally {
                readiness.cancel(false)
                starts.remove(id, readiness)
            }
        }

        internal fun stop(context: Context, id: String): Boolean {
            if (id != activeId) return false
            return context.stopService(Intent(context, WalkingLocationService::class.java))
        }
    }
}

internal class NavigationUploadWindow(startedAt: Long) {
    private var lastAck = startedAt
    private var lastFix = -1L

    fun expired(now: Long): Boolean = now - lastAck >= 30_000L

    fun shouldSend(fixNanos: Long, now: Long): Boolean {
        if (fixNanos <= lastFix || now - TimeUnit.NANOSECONDS.toMillis(fixNanos) !in 0..8_000L) return false
        lastFix = fixNanos
        return true
    }

    fun acknowledge(now: Long) {
        lastAck = now
    }
}
