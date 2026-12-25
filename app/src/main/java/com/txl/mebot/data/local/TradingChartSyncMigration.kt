package com.txl.mebot.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object TradingChartSyncMigration : Migration(42, 43) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Match the original Room export, including SQLite's stored DDL for fresh installs.
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `trading_chart_sync_settings` (`id` INTEGER NOT NULL, " +
                "`baseUrl` TEXT NOT NULL, `ciphertext` BLOB, `iv` BLOB, `generation` TEXT NOT NULL, " +
                "`revision` INTEGER NOT NULL, `lastSyncedAt` INTEGER, `lastIssue` TEXT, " +
                "`conflictCount` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `trading_line_sync` (`id` TEXT NOT NULL, `symbol` TEXT NOT NULL, " +
                "`serverVersion` INTEGER NOT NULL, `modifiedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, " +
                "`opId` TEXT, `sentPayload` TEXT, PRIMARY KEY(`id`))",
        )
    }
}
