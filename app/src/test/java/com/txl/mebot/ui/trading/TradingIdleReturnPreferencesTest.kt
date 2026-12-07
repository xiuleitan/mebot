package com.txl.mebot.ui.trading

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TradingIdleReturnPreferencesTest {
    private lateinit var context: Context
    private var time = 1_790_000_000_000L

    @Before
    fun clearPreferences() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("trading_display", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun theDefaultExpiresAtTwoHoursAndEachLeaveIsConsumedOnce() {
        val preferences = TradingIdleReturnPreferences(context) { time }
        assertEquals(120, preferences.intervalMinutes)
        assertFalse(preferences.consumeExpiredInterval())

        preferences.recordBackground()
        time += 120 * 60_000 - 1
        assertFalse(preferences.consumeExpiredInterval())
        time += 120 * 60_000
        assertFalse(preferences.consumeExpiredInterval())

        preferences.recordBackground()
        time += 120 * 60_000
        assertTrue(preferences.consumeExpiredInterval())
        assertFalse(preferences.consumeExpiredInterval())
    }

    @Test
    fun aNewActivityReadsTheSavedIntervalAndTimeEvenWithNoLiveActivity() {
        TradingIdleReturnPreferences(context) { time }.apply {
            intervalMinutes = 35
            recordBackground()
        }

        time += 36 * 60_000
        val reopened = TradingIdleReturnPreferences(context) { time }
        assertEquals(35, reopened.intervalMinutes)
        assertTrue(reopened.consumeExpiredInterval())
    }

    @Test
    fun aClockMovedBackwardDoesNotMakeTheAppAppearIdle() {
        val preferences = TradingIdleReturnPreferences(context) { time }
        preferences.intervalMinutes = 1
        preferences.recordBackground()
        time -= 5 * 60_000
        assertFalse(preferences.consumeExpiredInterval())
    }
}
