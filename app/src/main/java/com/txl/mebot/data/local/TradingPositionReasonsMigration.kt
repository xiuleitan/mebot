package com.txl.mebot.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object TradingPositionReasonsMigration : Migration(41, 42) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `trading_position_plans` ADD COLUMN `openingReason` TEXT")
        db.execSQL("ALTER TABLE `trading_position_plans` ADD COLUMN `closingReason` TEXT")
    }
}
