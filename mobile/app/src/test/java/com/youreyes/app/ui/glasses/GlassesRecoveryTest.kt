package com.youreyes.app.ui.glasses

import com.youreyes.app.core.UserErrors
import com.youreyes.app.network.GlassesStatus
import com.youreyes.app.network.matchesProvisioningTarget
import com.youreyes.app.voice.GlassesBrief
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassesRecoveryTest {
    private val ready = GlassesLinkUiState(
        userId = "fixture", serverUrl = "https://app.invalid", bearerToken = "fixture",
        glassesServerUrl = "https://status.invalid", glassesServerToken = "fixture",
        pairedDeviceId = "glasses-01", glassesDeviceId = "01", wifiSsid = "example",
    )

    @Test fun incomplete_or_invalid_identifiers_cannot_be_linked_or_queried() {
        for (text in listOf("#", "glasses-", "0 1", "01&x=1", "null", "01#")) {
            assertFalse(ready.copy(glassesDeviceId = text).canSubmit)
            assertFalse(ready.copy(glassesDeviceId = text).canRefreshStatus)
        }
    }

    @Test fun never_update_a_new_target_using_status_from_a_previous_one() {
        val status = GlassesStatus("glasses-01", "01", true, true, null, "1", "2", true, true, null)
        assertTrue(ready.copy(status = status).canUpdateFirmware)
        assertFalse(ready.copy(status = status, glassesDeviceId = "02").canUpdateFirmware)
    }

    @Test fun credentials_only_go_to_the_recorded_target() {
        assertTrue(ready.canSendWifi)
        assertFalse(ready.copy(accessDenied = true).canSendWifi)
        assertFalse(ready.copy(pairedDeviceId = "").canSendWifi)
        assertFalse(ready.copy(glassesDeviceId = "02").canSendWifi)
        assertTrue(matchesProvisioningTarget("glasses-01", "glasses-01"))
        for (id in listOf(null, "", "glasses-02", "NUS", "glasses-1", "glasses-010")) {
            assertFalse(matchesProvisioningTarget("glasses-01", id))
        }
        assertFalse(matchesProvisioningTarget("", ""))
    }

    @Test fun never_autowatch_an_unpaired_or_different_device_or_retry_permission_errors() {
        val offline = GlassesStatus("glasses-01", "01", true, false, null, null, null, false, false, null)
        val result = Result.success(offline)
        assertTrue(ready.shouldRecover(result))
        assertTrue(ready.shouldRecover(Result.failure(java.io.IOException())))
        assertFalse(ready.shouldRecover(Result.failure(IllegalStateException("HTTP 403"))))
        assertFalse(ready.shouldRecover(Result.success(offline.copy(known = false))))
        assertFalse(ready.shouldRecover(Result.success(offline.copy(online = true))))
        assertFalse(ready.copy(pairedDeviceId = "").shouldRecover(result))
        assertFalse(ready.copy(pairedDeviceId = "glasses-02").shouldRecover(result))
    }

    @Test fun status_and_changes_do_not_overwrite_one_another() {
        assertFalse(ready.copy(isRefreshing = true).canSendWifi)
        assertFalse(ready.copy(isRefreshing = true).canSubmit)
        assertFalse(ready.copy(isScanning = true).canUnlink)
        assertFalse(ready.copy(isLoading = true).canRefreshStatus)
        assertFalse(ready.copy(isUpdatingFirmware = true).canSendWifi)
    }

    @Test fun conflict_explains_ownership_and_unknown_status_does_not_invent_history() {
        assertTrue(UserErrors.forStatus(409, UserErrors.Action.GLASSES_LINK).contains("tài khoản khác"))
        val spoken = GlassesBrief(GlassesBrief.State.UNKNOWN_SERIAL).spoken()
        assertFalse(spoken.contains("trên gọng"))
        assertFalse(spoken.contains("lần nào"))
    }
}
