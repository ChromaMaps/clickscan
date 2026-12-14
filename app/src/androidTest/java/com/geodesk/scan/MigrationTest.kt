package com.geodesk.scan

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.geodesk.scan.data.AppDatabase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run on a phone: ./gradlew :app:connectedDebugAndroidTest
 * Creates every old schema, inserts a row, and migrates step by step to the current version.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migrateAll() {
        val name = "migration-test.db"
        helper.createDatabase(name, 1).use { db ->
            db.execSQL("INSERT INTO documents (id, title, createdAt, updatedAt, tags) VALUES (1, 'Test', 0, 0, '')")
            db.execSQL(
                "INSERT INTO pages (id, documentId, position, originalPath, processedPath, filter, rotation, source) " +
                    "VALUES (1, 1, 0, '/o.jpg', '/p.jpg', 'ORIGINAL', 0, 'PHOTO')"
            )
        }
        for (v in 2..AppDatabase.VERSION) {
            helper.runMigrationsAndValidate(name, v, true, *AppDatabase.MIGRATIONS).close()
        }
    }
}
