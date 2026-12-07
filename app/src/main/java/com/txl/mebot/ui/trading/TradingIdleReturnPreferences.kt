package com.txl.mebot.ui.trading

import android.content.Context
import androidx.core.content.edit

internal class TradingIdleReturnPreferences(
    context: Context,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val preferences = context.applicationContext.getSharedPreferences("trading_display", Context.MODE_PRIVATE)

    var intervalMinutes: Int
        get() = preferences.getInt(IntervalKey, DefaultIntervalMinutes).takeIf { it > 0 } ?: DefaultIntervalMinutes
        set(value) {
            require(value > 0)
            preferences.edit { putInt(IntervalKey, value) }
        }

    fun recordBackground() {
        preferences.edit { putLong(BackgroundAtKey, now()) }
    }

    fun consumeExpiredInterval(): Boolean {
        val backgroundAt = preferences.getLong(BackgroundAtKey, 0L)
        if (backgroundAt <= 0L) return false
        preferences.edit { remove(BackgroundAtKey) }
        val current = now()
        return current >= backgroundAt && current - backgroundAt >= intervalMinutes * 60_000L
    }

    private companion object {
        const val IntervalKey = "trading_home_interval_minutes"
        const val BackgroundAtKey = "trading_app_background_at"
        const val DefaultIntervalMinutes = 120
    }
}
