package com.txl.mebot.data.trading.alerts

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.edit

private const val VibrationEnabledPreference = "fcm_vibration_enabled"
private val AlarmVibrationPattern = longArrayOf(0L, 350L, 250L, 350L, 900L)

internal class TradingAlertVibrationPreferences(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("trading_alert_preferences", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = preferences.getBoolean(VibrationEnabledPreference, true)
        set(enabled) = preferences.edit { putBoolean(VibrationEnabledPreference, enabled) }

    fun listen(onChange: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == VibrationEnabledPreference) onChange()
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}

internal class TradingAlertVibration(context: Context) {
    private val app = context.applicationContext
    private val preferences = TradingAlertVibrationPreferences(app)
    private var preferenceListener: AutoCloseable? = null
    private var vibrator: Vibrator? = null

    fun start() {
        if (preferenceListener == null) preferenceListener = preferences.listen(::applyPreference)
        applyPreference()
    }

    fun stop() {
        preferenceListener?.close()
        preferenceListener = null
        stopVibrating()
    }

    @Suppress("DEPRECATION")
    private fun applyPreference() {
        if (preferenceListener == null) return
        if (!preferences.enabled) {
            stopVibrating()
            return
        }
        if (vibrator != null) return

        try {
            val device = if (Build.VERSION.SDK_INT >= 31) {
                app.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                app.getSystemService(Vibrator::class.java)
            }
            if (device?.hasVibrator() != true) return

            val effect = VibrationEffect.createWaveform(AlarmVibrationPattern, 0)
            if (Build.VERSION.SDK_INT >= 33) {
                device.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                device.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            }
            vibrator = device
        } catch (_: RuntimeException) {
            // The ringtone can continue if the device cannot start vibrating.
        }
    }

    private fun stopVibrating() {
        val device = vibrator ?: return
        vibrator = null
        try {
            device.cancel()
        } catch (_: RuntimeException) {
            // Continue releasing the alarm's other resources.
        }
    }
}
