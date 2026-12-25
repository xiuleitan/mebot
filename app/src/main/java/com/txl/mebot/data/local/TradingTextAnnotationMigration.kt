package com.txl.mebot.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object TradingTextAnnotationMigration : Migration(43, 44) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE trading_lines ADD COLUMN `text` TEXT")
        db.execSQL("ALTER TABLE trading_lines ADD COLUMN `fontSize` INTEGER")
        db.execSQL("ALTER TABLE trading_lines ADD COLUMN `rotation` INTEGER")
    }
}
