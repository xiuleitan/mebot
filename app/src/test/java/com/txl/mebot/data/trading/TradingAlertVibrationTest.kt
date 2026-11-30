package com.txl.mebot.data.trading

import android.app.Application
import android.os.Build
import android.os.Looper
import android.os.VibrationAttributes
import android.os.Vibrator
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import com.txl.mebot.data.trading.alerts.TradingAlertVibration
import com.txl.mebot.data.trading.alerts.TradingAlertVibrationPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class TradingAlertVibrationTest {
    @Test
    fun vibrationDefaultsToOnAndStopsOrResumesWithTheSettingDuringPlayback() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val settings = TradingAlertVibrationPreferences(app)
        val vibration = TradingAlertVibration(app)
        val hardware = shadowOf(vibrator(app)).apply { setHasVibrator(true) }
        try {
            assertTrue(settings.enabled)
            assertFalse(hardware.isVibrating)
            vibration.start()
            assertTrue(hardware.isVibrating)
            assertTrue(hardware.repeat >= 0)
            assertTrue(hardware.pattern.count { it > 0 } >= 4)
            if (Build.VERSION.SDK_INT >= 33) {
                val attributes = hardware.vibrationAttributesFromLastVibration as VibrationAttributes
                assertEquals(VibrationAttributes.USAGE_ALARM, attributes.usage)
            }

            settings.enabled = false
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(hardware.isCancelled)
            assertFalse(hardware.isVibrating)
            assertFalse(TradingAlertVibrationPreferences(app).enabled)

            settings.enabled = true
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(hardware.isVibrating)
        } finally {
            vibration.stop()
        }
        assertFalse(hardware.isVibrating)

        settings.enabled = false
        settings.enabled = true
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(hardware.isVibrating)
    }

    @Test
    fun savedOptOutSkipsVibrationWhenAnAlarmStarts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val hardware = shadowOf(vibrator(app)).apply { setHasVibrator(true) }
        TradingAlertVibrationPreferences(app).enabled = false
        val nextAlarm = TradingAlertVibration(app)
        try {
            nextAlarm.start()
            assertFalse(hardware.isVibrating)
        } finally {
            nextAlarm.stop()
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrator(app: Application): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) app.getSystemService(VibratorManager::class.java).defaultVibrator
        else app.getSystemService(Vibrator::class.java)
}
