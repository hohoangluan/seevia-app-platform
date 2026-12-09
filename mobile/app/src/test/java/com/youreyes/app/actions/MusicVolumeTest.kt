package com.youreyes.app.actions

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicVolumeTest {
    @Test
    fun `relative changes round in stream steps once`() {
        assertEquals(11, targetMusicStep(9, 15, null, "up"))
        assertEquals(9, targetMusicStep(11, 15, null, "down"))
        assertEquals(7, targetMusicStep(9, 15, null, "down"))
        assertEquals(5, targetMusicStep(3, 20, null, "up"))
    }

    @Test
    fun `absolute levels round to the closest step and relative changes stop at bounds`() {
        assertEquals(10, targetMusicStep(9, 15, 66, ""))
        assertEquals(15, targetMusicStep(15, 15, null, "up"))
        assertEquals(0, targetMusicStep(0, 15, null, "down"))
        assertEquals(1, targetMusicStep(0, 4, null, "up"))
        assertEquals(null, targetMusicStep(0, 4, null, "unknown"))
    }
}
