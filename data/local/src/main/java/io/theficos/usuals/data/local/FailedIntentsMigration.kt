package io.theficos.usuals.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_10_11: Migration = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `sync_failed` (`listId` TEXT NOT NULL, `intentId` TEXT NOT NULL, `ordinal` INTEGER NOT NULL, `command` TEXT NOT NULL, `code` TEXT NOT NULL, PRIMARY KEY(`listId`, `intentId`))")
    }
}
