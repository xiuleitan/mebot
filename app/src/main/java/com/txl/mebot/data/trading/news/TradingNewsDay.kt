package com.txl.mebot.data.trading.news

import android.content.Context
import com.txl.mebot.data.trading.observeTradingClockChanges
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.transformLatest

internal const val RecentNewsWindowMillis = 4L * 60 * 60 * 1_000

internal data class TradingNewsDay(val start: Long, val nextStart: Long) {
    operator fun contains(publishedAt: Long) = publishedAt >= start && publishedAt < nextStart
}

internal fun tradingNewsDay(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): TradingNewsDay {
    val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return TradingNewsDay(
        date.atStartOfDay(zone).toInstant().toEpochMilli(),
        date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeTradingNewsDay(context: Context): Flow<TradingNewsDay> = observeTradingClockChanges(context).transformLatest {
    while (true) {
        val now = System.currentTimeMillis()
        val day = tradingNewsDay(now)
        emit(day)
        delay((day.nextStart - now).coerceAtLeast(1L))
    }
}.distinctUntilChanged()

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeRecentTradingMessages(context: Context, messageTimes: (Long) -> Flow<List<Long>>): Flow<Boolean> =
    observeTradingClockChanges(context).flatMapLatest {
        messageTimes(System.currentTimeMillis() - RecentNewsWindowMillis).recentMessageStatus()
    }.distinctUntilChanged()

@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<List<Long>>.recentMessageStatus(now: () -> Long = System::currentTimeMillis): Flow<Boolean> =
    transformLatest { orderedTimes ->
        while (true) {
            val current = now()
            val newest = orderedTimes.lastOrNull { it <= current }
            val expiresAt = newest?.plus(RecentNewsWindowMillis)?.takeIf { it > current }
            emit(expiresAt != null)
            val nextMessageAt = orderedTimes.firstOrNull { it > current }
            val nextChange = minOf(expiresAt ?: Long.MAX_VALUE, nextMessageAt ?: Long.MAX_VALUE)
            if (nextChange == Long.MAX_VALUE) break
            delay(nextChange - current)
        }
    }.distinctUntilChanged()
