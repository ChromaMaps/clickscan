package com.geodesk.scan.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * Schema is LOCKED from v0.3.0: real scans exist on phones now.
 *
 * To change an entity:
 *  1. Bump [VERSION].
 *  2. Add a Migration(old, new) to [MIGRATIONS].
 *  3. Build once (Room writes app/schemas/.../<new>.json), then add its identityHash to
 *     SchemaLockTest.FROZEN. The unit test fails if a schema changes without these steps.
 *  4. Run MigrationTest (androidTest) on a phone.
 *
 * There is deliberately no fallbackToDestructiveMigration: a missing migration must crash in
 * testing, never silently wipe someone's library.
 */
@Database(
    entities = [FolderEntity::class, DocumentEntity::class, PageEntity::class],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun docDao(): DocDao

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "scans.db"

        /** Add new migrations here, oldest first. */
        val MIGRATIONS: Array<Migration> = arrayOf()

        @Volatile private var instance: AppDatabase? = null
        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, FILE_NAME)
                .addMigrations(*MIGRATIONS)
                .build().also { instance = it }
        }
    }
}
