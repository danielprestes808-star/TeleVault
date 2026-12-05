package com.drdisagree.teledrive.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class DriveOriginTest {
    @Test
    fun `drive names travel between devices without exposing the suffix in the app`() {
        val title = DriveOrigin.COMPUTER.title("Workspace", 60)
        assertEquals(DriveOrigin.COMPUTER, DriveOrigin.fromTitle(title))
        assertEquals("TeleVault Workspace", DriveOrigin.visibleTitle(title))
        assertEquals(DriveOrigin.MOBILE, DriveOrigin.fromTitle(DriveOrigin.MOBILE.tagged(title)))
        assertEquals(DriveOrigin.COMPUTER, DriveOrigin.fromTitle("TeleVault Backup do PC"))
        assertEquals(DriveOrigin.UNCLASSIFIED, DriveOrigin.fromTitle("TeleVault Travel"))
    }
}
