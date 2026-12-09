package com.youreyes.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class NavigationUploadWindowTest {
    @Test
    fun fixesAreFreshAndOnlySentOnceWhileTheBackendRenewsTheWindow() {
        val window = NavigationUploadWindow(1_000)
        val first = TimeUnit.MILLISECONDS.toNanos(1_000)
        assertTrue(window.shouldSend(first, 2_500))
        assertFalse(window.shouldSend(first, 5_000))
        assertFalse(window.shouldSend(TimeUnit.MILLISECONDS.toNanos(2_000), 11_000))
        assertTrue(window.shouldSend(TimeUnit.MILLISECONDS.toNanos(11_000), 11_000))
        window.acknowledge(11_000)
        assertFalse(window.expired(40_999))
        assertTrue(window.expired(41_000))
    }
}
