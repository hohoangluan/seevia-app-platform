package com.youreyes.app.network

import android.content.Context
import com.youreyes.app.core.AppConfig
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * One place that builds [SessionApiClient] from what the login saved (same `base_url` the login
 * uses, access token in [AppConfig.KEY_ACCESS_TOKEN]) and applies the 401 rule: clear the token,
 * tell the user. Blocking: call from a background thread only.
 */
object SessionApi {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun hasSession(context: Context): Boolean = accessToken(context) != null

    private fun accessToken(context: Context): String? =
        AppConfig.prefs(context).getString(AppConfig.KEY_ACCESS_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun <T> run(context: Context, block: (SessionApiClient) -> ApiResult<T>): ApiResult<T> {
        val prefs = AppConfig.prefs(context)
        val token = accessToken(context) ?: return ApiResult.Unauthorized
        val base = prefs.getString(AppConfig.KEY_BASE_URL, null)?.takeIf { it.isNotBlank() }
            ?: return ApiResult.Network(IllegalStateException("No server address"))
        val result = block(SessionApiClient(base, token, http))
        if (result is ApiResult.Unauthorized) onUnauthorized(context)
        return result
    }

    /** A 401: the token is dead. Forget it and ask the user to sign in again (no refresh flow yet). */
    private fun onUnauthorized(context: Context) {
        val app = context.applicationContext
        AppConfig.prefs(app).edit().remove(AppConfig.KEY_ACCESS_TOKEN).apply()
        SessionNotifications.showExpired(app)
    }
}
