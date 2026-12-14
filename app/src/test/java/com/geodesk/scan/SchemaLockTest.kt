package com.geodesk.scan

import com.geodesk.scan.data.AppDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fails when the database schema changes without a version bump.
 * Room rewrites schemas/<VERSION>.json on every build; if its hash no longer matches the
 * frozen value, an entity changed in place. Bump AppDatabase.VERSION, add a Migration,
 * then freeze the new version's hash here.
 */
class SchemaLockTest {
    private val frozen = mapOf(
        1 to "bc7f4fba0d958bdeb28ccfe92498925e",
    )

    private fun schema(v: Int) = File("schemas/com.geodesk.scan.data.AppDatabase/$v.json")

    @Test fun currentVersionIsFrozen() {
        assertTrue("Add the hash of schema v${AppDatabase.VERSION} to SchemaLockTest.frozen", AppDatabase.VERSION in frozen)
    }

    @Test fun schemasMatchFrozenHashes() {
        for ((v, hash) in frozen) {
            val f = schema(v)
            assertTrue("Missing ${f.path}", f.exists())
            val actual = JSONObject(f.readText()).getJSONObject("database").getString("identityHash")
            assertEquals("Schema v$v changed. Bump AppDatabase.VERSION and add a Migration instead.", hash, actual)
        }
    }

    @Test fun everyUpgradeHasAMigration() {
        val covered = AppDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }.toSet()
        for (v in 1 until AppDatabase.VERSION) assertTrue("No Migration($v, ${v + 1})", (v to v + 1) in covered)
    }
}
