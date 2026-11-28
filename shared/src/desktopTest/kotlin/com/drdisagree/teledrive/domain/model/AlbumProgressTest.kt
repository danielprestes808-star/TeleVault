package com.drdisagree.teledrive.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumProgressTest {

    @Test
    fun `nothing left means no wait`() {
        assertEquals(0L, estimateEtaSeconds(remainingBytes = 0, bytesPerSecond = 1_000))
    }

    @Test
    fun `no measured speed means no promise`() {
        assertNull(estimateEtaSeconds(remainingBytes = 5_000, bytesPerSecond = 0))
    }

    @Test
    fun `rounds up so a partial second still shows a second`() {
        assertEquals(3L, estimateEtaSeconds(remainingBytes = 2_001, bytesPerSecond = 1_000))
    }

    @Test
    fun `whole seconds divide exactly`() {
        assertEquals(4L, estimateEtaSeconds(remainingBytes = 4_000, bytesPerSecond = 1_000))
    }

    @Test
    fun `negative remainder is treated as done`() {
        assertEquals(0L, estimateEtaSeconds(remainingBytes = -10, bytesPerSecond = 500))
    }
}
