package com.youreyes.app.ui.glasses

import com.youreyes.app.network.GlassesServerClient
import com.youreyes.app.network.GlassesStatus
import com.youreyes.app.network.HttpStatusException
import com.youreyes.app.network.requireLinkAcknowledgement
import java.io.IOException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassesSetupTest {
    private val online = GlassesStatus("glasses-01", "01", true, true, null, null, null, false, true, null)
    private val ready = GlassesLinkUiState(
        userId = "fixture", serverUrl = "https://app.invalid", bearerToken = "fixture",
        glassesServerUrl = "https://status.invalid", glassesServerToken = "fixture",
        glassesDeviceId = "01", status = online,
    )

    @Test fun digits_are_confirmed_including_leading_zero() {
        assertEquals("0012", dictatedSerial("không, không một hai"))
        assertEquals("0123456789", dictatedSerial("0 12 ba bốn năm sáu bảy tám chín"))
        for (text in listOf("", "mười một", "một hai liên kết", "-01", "01.5", "0,1", "0".repeat(65))) {
            assertNull(dictatedSerial(text))
        }
        assertTrue(ready.confirmationText(true).contains("0 1"))
        assertTrue(ready.copy(status = online.copy(online = false)).confirmationText(true).contains("ngoại tuyến"))
        assertFalse(ready.confirmationText(false).contains("0 1"))
    }

    @Test fun require_configured_status_for_the_same_device_before_confirming() {
        assertTrue(ready.canConfirmLink)
        assertFalse(ready.copy(glassesServerToken = "").canConfirmLink)
        assertFalse(ready.copy(status = null).canConfirmLink)
        assertFalse(ready.copy(status = online.copy(known = false)).canConfirmLink)
        assertFalse(ready.copy(glassesDeviceId = "02").canConfirmLink)
        assertFalse(ready.copy(isWaiting = true).canConfirmLink)
    }

    @Test fun do_not_offer_a_device_assigned_to_a_different_account() {
        val other = online.copy(pairedTo = "other", online = false, updateAvailable = true)
        val state = ready.copy(status = other, pairedDeviceId = online.deviceId, wifiSsid = "fixture")
        assertTrue(state.ownerConflict)
        assertFalse(state.canConfirmLink)
        assertFalse(state.canUpdateFirmware)
        assertFalse(state.canSendWifi)
        assertFalse(state.shouldRecover(Result.success(other)))
        assertTrue(ready.copy(status = online.copy(pairedTo = "fixture")).canConfirmLink)
    }

    @Test fun refuse_default_device_and_fail_closed_on_mismatched_or_incomplete_status() {
        val client = GlassesServerClient()
        val data = JSONObject().put("device_id", "glasses-01").put("known", true).put("online", true)
        val response = JSONObject().put("status", "ok").put("data", data)
        assertEquals("01", client.parseStatus(response, "glasses-01").serial)
        assertTrue(runCatching { client.parseStatus(response, "") }.isFailure)
        assertTrue(runCatching { client.parseStatus(response, "glasses-02") }.isFailure)
        data.put("serial", "02")
        assertTrue(runCatching { client.parseStatus(response, "glasses-01") }.isFailure)
        data.remove("serial")
        data.remove("known")
        assertTrue(runCatching { client.parseStatus(response, "glasses-01") }.isFailure)
    }

    @Test fun an_http_success_does_not_prove_pairing() {
        val data = JSONObject().put("device_id", "glasses-01")
        val response = JSONObject().put("status", "ok").put("data", data)
        for (bad in listOf(null, false, "true")) {
            data.put("linked", bad)
            assertTrue(runCatching { requireLinkAcknowledgement(response, "glasses-01") }.isFailure)
        }
        data.put("linked", true)
        assertTrue(runCatching { requireLinkAcknowledgement(response, "glasses-02") }.isFailure)
        assertTrue(requireLinkAcknowledgement(response, "glasses-01"))
    }

    @Test fun recover_after_network_outage_without_replaying_a_write() = runBlocking {
        val progress = mutableListOf<Int>()
        val result = waitForGlasses(
            read = { if (progress.size == 1) Result.failure(IOException()) else Result.success(online) },
            pause = { assertEquals(10_000L, it) }, progress = { progress.add(it) },
        )
        assertEquals(online, result.getOrThrow())
        assertEquals(listOf(1, 2), progress)
    }

    @Test fun stop_after_three_reads_and_give_an_actionable_error() = runBlocking {
        var reads = 0
        val result = waitForGlasses({ reads++; Result.failure(IOException()) }, {}, {})
        assertEquals(3, reads)
        assertTrue(statusFailure(result.exceptionOrNull()).contains("Kiểm tra mạng"))
    }

    @Test fun no_retries_and_no_raw_error_on_permission_denial() = runBlocking {
        for (code in listOf(401, 403)) {
            var reads = 0
            val result = waitForGlasses({ reads++; Result.failure(HttpStatusException(code, "private")) }, {}, {})
            assertEquals(1, reads)
            val spoken = statusFailure(result.exceptionOrNull())
            assertTrue(spoken.contains("chưa được phép"))
            assertFalse(spoken.contains("private"))
        }
    }

    @Test fun cancelling_wait_prevents_a_pending_read() = runBlocking {
        var reads = 0
        launch { waitForGlasses({ reads++; Result.success(online) }, { cancel() }, {}) }.join()
        assertEquals(0, reads)
    }
}
