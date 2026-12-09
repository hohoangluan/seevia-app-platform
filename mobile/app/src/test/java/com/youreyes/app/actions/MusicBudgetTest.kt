package com.youreyes.app.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBudgetTest {
    @Test
    fun `whole play attempt answers within ten seconds`() {
        assertTrue(MUSIC_PLAY_BUDGET_MS <= 10_000L)
    }

    @Test
    fun `a step never waits past the deadline`() {
        assertEquals(4_000L, stepTimeout(deadline = 10_000L, cap = 4_000L, now = 0L))
        assertEquals(1_000L, stepTimeout(deadline = 10_000L, cap = 4_000L, now = 9_000L))
        assertEquals(0L, stepTimeout(deadline = 10_000L, cap = 4_000L, now = 11_000L))
    }

    @Test
    fun `missing spotify consent is recognised`() {
        assertTrue(isSpotifyAuthFailure("Explicit user authorization is required to use Spotify."))
        assertFalse(isSpotifyAuthFailure("Spotify stayed on 'Another song'"))
    }
}
