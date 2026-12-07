package com.txl.mebot.data.trading

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

private const val MinuteMillis = 60_000L
private const val MinutesPerDay = 24 * 60L

internal fun holdingMinutesAt(openedAt: Long, now: Long): Long = (now - openedAt).coerceAtLeast(0L) / MinuteMillis

internal fun observeHoldingMinutes(openedAt: Long, now: () -> Long = System::currentTimeMillis): Flow<Long> = flow {
    while (true) {
        val elapsed = (now() - openedAt).coerceAtLeast(0L)
        emit(elapsed / MinuteMillis)
        delay(MinuteMillis - elapsed % MinuteMillis)
    }
}.distinctUntilChanged()

internal fun formatHoldingTime(minutes: Long): String {
    val days = minutes / MinutesPerDay
    val hoursAndMinutes = formatHoursAndMinutes(minutes % MinutesPerDay)
    return if (days > 0) "$days 日 $hoursAndMinutes" else hoursAndMinutes
}

internal fun formatTimeSinceClose(minutes: Long): String =
    "${minutes / MinutesPerDay} 天 ${formatHoursAndMinutes(minutes % MinutesPerDay)}"

private fun formatHoursAndMinutes(minutes: Long): String = "${minutes / 60} 时 ${minutes % 60} 分"
