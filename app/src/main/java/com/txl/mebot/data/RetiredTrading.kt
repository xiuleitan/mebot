package com.txl.mebot.data

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import androidx.work.WorkManager
import com.txl.mebot.data.local.MebotDatabase
import java.security.KeyStore

private val retiredWork = listOf(
    "trading-news-registration", "trading-alert-token",
    "trading-performance-daily", "trading-performance-catch-up",
    "trading-order-fills", "trading-order-fills-catch-up",
    "trading-cny-rate-check", "trading-cny-rate-catch-up",
    "trading-chart-sync-periodic", "trading-chart-sync-retry",
)

/** Upgrade cleanup only. No remote calls and no deletion of the user's history or media. */
internal fun retireTrading(context: Context, database: MebotDatabase) {
    val cleanup = context.getSharedPreferences("retired_features", Context.MODE_PRIVATE)
    if (cleanup.getBoolean("trading_v1", false)) return

    val settingsCleared = runCatching { clearTradingSettings(context, database) }.isSuccess
    val workCancelled = runCatching {
        val work = WorkManager.getInstance(context)
        retiredWork.map { work.cancelUniqueWork(it) }.forEach { it.result.get() }
    }.isSuccess
    val keysRemoved = runCatching {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        for (alias in listOf("mebot.binance.v1", "mebot.trading-alerts.v1", "mebot.trading-chart-sync.v1")) {
            if (store.containsAlias(alias)) store.deleteEntry(alias)
        }
    }.isSuccess
    // A failed cleanup can be retried on next launch without affecting other features.
    if (settingsCleared && workCancelled && keysRemoved) {
        cleanup.edit { putBoolean("trading_v1", true) }
    }
}

internal fun clearTradingSettings(context: Context, database: MebotDatabase) {
    database.runInTransaction {
        val db = database.openHelper.writableDatabase
        db.execSQL("DELETE FROM trading_connection")
        db.execSQL("DELETE FROM trading_alert_connection")
        db.execSQL("DELETE FROM trading_chart_sync_settings")
        db.execSQL("DELETE FROM trading_line_sync")
    }
    check(context.deleteSharedPreferences("trading_display"))
    check(context.deleteSharedPreferences("trading_alert_preferences"))
    AtomicFile(context.filesDir.resolve("trading-usdt-cny-rate.json")).delete()
    check(context.cacheDir.resolve("trading-fear-greed-v1").deleteRecursively())
}
