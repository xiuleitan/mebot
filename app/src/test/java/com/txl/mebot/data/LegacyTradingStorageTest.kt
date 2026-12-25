package com.txl.mebot.data

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.txl.mebot.data.local.MebotDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LegacyTradingStorageTest {
    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(MebotDatabase.FILE_NAME)
    }

    @After
    fun cleanup() {
        context.deleteDatabase(MebotDatabase.FILE_NAME)
    }

    @Test
    fun recordsInTheInstalledSchemaSurviveOpeningTheDatabase() = verifyRetention(44)

    @Test
    fun recordsInTheOlderSchemaSurviveMigration() = verifyRetention(41)

    @Test
    fun chartSyncMigrationRemainsCompatible() = verifyRetention(42)

    @Test
    fun annotationMigrationRemainsCompatible() = verifyRetention(43)

    @Test
    fun cleanupOnlyRemovesRetiredConnectionsAndPreferences() = runBlocking<Unit>(Dispatchers.IO) {
        val database = MebotDatabase.create(context)
        try {
            val db = database.openHelper.writableDatabase
            db.execSQL("INSERT INTO trading_connection VALUES (1, 'fixture', X'01', X'02')")
            db.execSQL("INSERT INTO trading_alert_connection VALUES (1, 'test', 'device', X'01', X'02')")
            db.execSQL("INSERT INTO trading_chart_sync_settings VALUES (1,'test',X'01',X'02','g',1,NULL,NULL,0)")
            db.execSQL("INSERT INTO trading_line_sync VALUES ('line','BTCUSDT',1,1,0,NULL,NULL)")
            db.execSQL("INSERT INTO trading_notes VALUES ('BTCUSDT','keep')")
            val prefs = listOf("trading_display", "trading_alert_preferences", "other_settings")
            prefs.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().putBoolean("set", true).commit() }
            repeat(2) { clearTradingSettings(context, database) }
            for (table in listOf("trading_connection", "trading_alert_connection", "trading_chart_sync_settings", "trading_line_sync")) {
                db.query("SELECT * FROM $table").use { assertFalse(it.moveToFirst()) }
            }
            db.query("SELECT text FROM trading_notes").use {
                assertTrue(it.moveToFirst())
                assertEquals("keep", it.getString(0))
            }
            prefs.forEach {
                assertEquals(it == "other_settings", context.getSharedPreferences(it, Context.MODE_PRIVATE).contains("set"))
            }
        } finally {
            database.close()
        }
    }

    private fun verifyRetention(installedVersion: Int) {
        val relative = "schemas/com.txl.mebot.data.local.MebotDatabase/$installedVersion.json"
        val schema = JSONObject((File(relative).takeIf { it.isFile } ?: File("app/$relative")).readText())
            .getJSONObject("database")
        val entities = schema.getJSONArray("entities")
        val file = context.getDatabasePath(MebotDatabase.FILE_NAME).apply { parentFile?.mkdirs() }
        val marker = "$" + "{TABLE_NAME}"
        SQLiteDatabase.openOrCreateDatabase(file, null).use { installed ->
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                installed.execSQL(entity.getString("createSql").replace(marker, table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (i in 0 until indices.length()) {
                    installed.execSQL(indices.getJSONObject(i).getString("createSql").replace(marker, table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (index in 0 until setup.length()) installed.execSQL(setup.getString(index))
            installed.execSQL("INSERT INTO trading_notes (symbol, text) VALUES ('BTCUSDT', 'saved note')")
            installed.execSQL(
                """INSERT INTO trading_fills
                   (scope, symbol, tradeId, orderId, time, side, positionSide, price, quantity, realizedPnl, reason)
                   VALUES ('fixture', 'BTCUSDT', 1, 1, 1, 'BUY', 'BOTH', '1', '1', '0', 'saved reason')""".trimIndent(),
            )
            installed.version = installedVersion
        }

        val database = MebotDatabase.create(context)
        try {
            val opened = database.openHelper.writableDatabase
            assertEquals(44, opened.version)
            opened.query("SELECT text FROM trading_notes WHERE symbol = 'BTCUSDT'").use {
                assertTrue(it.moveToFirst())
                assertEquals("saved note", it.getString(0))
            }
            opened.query("SELECT reason FROM trading_fills WHERE tradeId = 1").use {
                assertTrue(it.moveToFirst())
                assertEquals("saved reason", it.getString(0))
            }
            opened.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        } finally {
            database.close()
        }
    }
}
