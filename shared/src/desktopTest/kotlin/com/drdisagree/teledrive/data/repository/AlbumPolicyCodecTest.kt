package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.domain.model.AlbumPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumPolicyCodecTest {

    @Test
    fun `blank column means every album on`() {
        assertTrue(AlbumPolicyCodec.decode("").isEmpty())
    }

    @Test
    fun `round trips a muted album`() {
        val encoded = AlbumPolicyCodec.encode(mapOf("Camera" to AlbumPolicy(enabled = false)))
        assertEquals(mapOf("Camera" to AlbumPolicy(enabled = false)), AlbumPolicyCodec.decode(encoded))
    }

    @Test
    fun `round trips a wifi only album`() {
        val encoded = AlbumPolicyCodec.encode(mapOf("Screenshots" to AlbumPolicy(wifiOnly = true)))
        assertEquals(
            mapOf("Screenshots" to AlbumPolicy(wifiOnly = true)),
            AlbumPolicyCodec.decode(encoded)
        )
    }

    @Test
    fun `defaults are dropped so an untouched drive keeps an empty column`() {
        assertEquals("", AlbumPolicyCodec.encode(mapOf("Camera" to AlbumPolicy())))
    }

    @Test
    fun `garbage falls back to no policy instead of failing`() {
        assertTrue(AlbumPolicyCodec.decode("not json").isEmpty())
    }

    @Test
    fun `album names with punctuation survive`() {
        val name = "WhatsApp Images; 2024 | viagem"
        val encoded = AlbumPolicyCodec.encode(mapOf(name to AlbumPolicy(enabled = false)))
        assertEquals(setOf(name), AlbumPolicyCodec.decode(encoded).keys)
    }
}
