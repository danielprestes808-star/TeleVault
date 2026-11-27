package com.drdisagree.teledrive.data.local.database

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the wiring that `ALL_MIGRATIONS` exists for: a schema bump without a matching migration
 * makes Room throw at open time, and the app closes right after the splash.
 */
class MigrationCoverageTest {

    @Test
    fun `every version up to the current one has a migration`() {
        val edges = ALL_MIGRATIONS.map { it.startVersion to it.endVersion }.toSet()
        val missing = (1 until TELE_DRIVE_DATABASE_VERSION)
            .filter { (it to it + 1) !in edges }
        assertTrue("Missing migrations: $missing", missing.isEmpty())
    }

    @Test
    fun `migrations are listed in order`() {
        val starts = ALL_MIGRATIONS.map { it.startVersion }
        assertTrue("Migrations are out of order: $starts", starts == starts.sorted())
    }
}
