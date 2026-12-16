package com.youreyes.app.ui.glasses

import com.youreyes.app.network.GlassesStatus
import com.youreyes.app.network.VisibleNetwork

data class GlassesLinkUiState(
    val serverUrl: String = "",
    val bearerToken: String = "",
    val userId: String = "",
    val glassesDeviceId: String = "",
    val isLoading: Boolean = false,
    val message: String = "",
    /**
     * Serial of the glasses this account last successfully linked, remembered locally
     * — the backend exposes no "current pairing" read endpoint (only `/link` and
     * `/unlink`, both write-only), so this is the app's own best record, not a live
     * server read. It can go stale if the pairing was changed from elsewhere (another
     * install, or the demo `test_live_server_calls.py` script pairing a different
     * account); [canSubmit]/[canUnlink] still always hit the server rather than trust it.
     */
    val pairedDeviceId: String = "",

    // ── Server Kính: live glasses state ───────────────────────────────────
    /**
     * Base URL and token of **Server Kính** (port 8000 / the Cloudflare tunnel).
     * Deliberately separate fields from [serverUrl]/[bearerToken], which point at
     * the App Communication Server on 8001 — they are two different machines and
     * reusing one pair for both was the first bug this screen grew.
     */
    val glassesServerUrl: String = "",
    val glassesServerToken: String = "",
    /** Live read from `GET /device/status`; null until the first successful refresh. */
    val status: GlassesStatus? = null,
    val statusError: String = "",
    val isRefreshing: Boolean = false,
    val isWaiting: Boolean = false,
    val accessDenied: Boolean = false,
    val bluetoothDenied: Boolean = false,

    // ── Wi-Fi provisioning ────────────────────────────────────────────────
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    /** Networks the glasses themselves can see (`GET /wifi/scan` on the board). */
    val visibleNetworks: List<VisibleNetwork> = emptyList(),
    val isScanning: Boolean = false,

    val isUpdatingFirmware: Boolean = false,
) {
    val isPaired: Boolean
        get() = pairedDeviceId.isNotBlank()

    val busy: Boolean
        get() = isLoading || isRefreshing || isWaiting || isScanning || isUpdatingFirmware

    val hasAccount: Boolean
        get() = serverUrl.isNotBlank() && bearerToken.isNotBlank() && userId.isNotBlank()

    val statusConfigured: Boolean
        get() = glassesServerUrl.isNotBlank() && glassesServerToken.isNotBlank()

    /** The last [message] reports something that did not work (its wording starts with "Chưa" or "Không"). */
    val isFailureMessage: Boolean
        get() = message.startsWith("Chưa") || message.startsWith("Không nối") || message.startsWith("Không đọc")

    val canSubmit: Boolean
        get() = !busy && hasAccount && glassesId(glassesDeviceId).isNotBlank()

    val ownerConflict: Boolean
        get() = status?.conflictsWith(userId) == true

    val canConfirmLink: Boolean
        get() = !ownerConflict && !accessDenied && canSubmit && statusConfigured && status?.matches(glassesDeviceId) == true

    /** Unlike [canSubmit], unlink doesn't need a glasses serial — it just clears whatever pairing is currently active for [userId]. */
    val canUnlink: Boolean
        get() = !busy && hasAccount

    /** The glasses id every Server Kính call is keyed by: whatever is typed, else the remembered pairing. */
    val effectiveDeviceId: String
        get() = glassesDeviceId.ifBlank { pairedDeviceId }

    val canRefreshStatus: Boolean
        get() = !busy && statusConfigured && glassesId(effectiveDeviceId).isNotBlank()

    // A successful status check alone does not prove ownership. Treat a typed
    // serial as a candidate until the server has acknowledged this link.
    val targetsSavedGlasses: Boolean
        get() = !ownerConflict && !accessDenied && hasAccount && isPaired && glassesId(pairedDeviceId).isNotBlank() &&
            glassesId(pairedDeviceId) == glassesId(effectiveDeviceId)

    val canSendWifi: Boolean
        get() = !busy && targetsSavedGlasses && wifiSsid.isNotBlank()

    val canUpdateFirmware: Boolean
        get() = targetsSavedGlasses && canRefreshStatus &&
            status?.matches(effectiveDeviceId) == true &&
            status.updateAvailable &&
            status.downlinkOpen

    companion object {
        /** The glasses' own address while running the `VisionCare-Setup` SoftAP. */
        const val DEFAULT_SETUP_HOST = "192.168.4.1"
    }
}
