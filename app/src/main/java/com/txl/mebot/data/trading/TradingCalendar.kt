package com.txl.mebot.data.trading

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

internal fun tradingWeek(now: Long, zone: ZoneId = ZoneId.systemDefault()): LongRange {
    val monday = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return monday.atStartOfDay(zone).toInstant().toEpochMilli() until
        monday.plusWeeks(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeTradingWeek(context: Context): Flow<LongRange> = observeTradingClockChanges(context).transformLatest {
    while (true) {
        val now = System.currentTimeMillis()
        val week = tradingWeek(now)
        emit(week)
        delay(week.last + 1 - now)
    }
}.distinctUntilChanged()

internal fun observeTradingClockChanges(context: Context): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { trySend(Unit) }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_DATE_CHANGED)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
    }
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    trySend(Unit)
    awaitClose { context.unregisterReceiver(receiver) }
}
