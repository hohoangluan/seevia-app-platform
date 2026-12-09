package com.youreyes.app.network

import android.content.Context
import android.util.Log
import com.youreyes.app.core.AppConfig
import java.util.concurrent.Executors

/** Serialize spontaneous phone events and keep their identity fields out of logs. */
internal object PhoneEventSender {
    private val executor = Executors.newSingleThreadExecutor()

    fun send(
        context: Context,
        type: String,
        caller: IncomingCallerPayload? = null,
        app: String? = null,
        sender: String? = null,
        numberTail: String? = null,
        complete: () -> Unit = {},
    ) {
        val credentials = AppConfig.deviceCredentials(context)
        val deviceId = AppConfig.prefs(context).getString(AppConfig.KEY_DEVICE_ID, null)
        if (credentials == null || deviceId.isNullOrBlank()) {
            complete()
            return
        }
        val event = DeviceEventPayload(deviceId, type, caller, app, sender, numberTail)
        executor.execute {
            try {
                DeviceApiClient().sendEvent(credentials.baseUrl, credentials.bearerToken, event)
                    .onFailure { Log.w("PhoneEventSender", "Failed to send $type") }
            } finally {
                complete()
            }
        }
    }
}
