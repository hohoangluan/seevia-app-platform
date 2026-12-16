package com.youreyes.app.voice

import android.content.Context
import com.youreyes.app.BuildConfig
import com.youreyes.app.actions.EmergencyCall
import com.youreyes.app.core.AppConfig
import com.youreyes.app.network.GlassesServerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [VoiceEnv] over the real app: glasses status, navigation and SIM emergency call. */
class AppVoiceEnv(
    context: Context,
    private val navigate: (String) -> Unit,
) : VoiceEnv {

    private val app: Context = context.applicationContext

    override suspend fun glassesSummary(): String = glassesBrief().spoken()

    /** Reads the glasses' state from Server Kính. Public so the home screen's tile can show the same words. */
    suspend fun glassesBrief(): GlassesBrief {
        val paired = AppConfig.prefs(app).getString(AppConfig.KEY_PAIRED_GLASSES_ID, "").orEmpty()
        if (paired.isBlank()) return GlassesBrief.from(paired, null, false)
        if (BuildConfig.GLASSES_SERVER_URL.isBlank() || BuildConfig.GLASSES_SERVER_TOKEN.isBlank()) {
            return GlassesBrief.from(paired, null, true)
        }
        val result = withContext(Dispatchers.IO) {
            GlassesServerClient().deviceStatus(BuildConfig.GLASSES_SERVER_URL, BuildConfig.GLASSES_SERVER_TOKEN, paired)
        }
        return GlassesBrief.from(paired, result.getOrNull(), result.isFailure)
    }

    override fun emergencyNumber(): String = EmergencyCall.dialable(EmergencyCall.savedNumber(app))

    override fun startEmergency(confirmedNumber: String): String =
        EmergencyCall.describe(EmergencyCall.start(app, confirmedNumber))

    override fun open(screen: VoiceScreen) {
        navigate(VoiceRoutes.routeFor(screen))
    }
}
