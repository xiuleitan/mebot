package com.txl.mebot.data.trading

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class TradingHoldingTimeTest {
    @Test
    fun formatsHoursAndMinutesWithoutPaddingAndAddsDaysAtTwentyFourHours() {
        assertEquals("0 时 1 分", formatHoldingTime(1))
        assertEquals("1 时 2 分", formatHoldingTime(62))
        assertEquals("23 时 59 分", formatHoldingTime(1_439))
        assertEquals("1 日 0 时 0 分", formatHoldingTime(1_440))
        assertEquals("1 日 1 时 2 分", formatHoldingTime(1_502))
        assertEquals(0L, holdingMinutesAt(openedAt = 1_000, now = 900))
    }

    @Test
    fun theTimeSinceClosingShowsDaysHoursAndMinutesWithoutPadding() {
        assertEquals("0 天 0 时 1 分", formatTimeSinceClose(1))
        assertEquals("0 天 23 时 59 分", formatTimeSinceClose(1_439))
        assertEquals("1 天 1 时 2 分", formatTimeSinceClose(1_502))
    }

    @Test
    fun theWeekChangesAtLocalMondayMidnight() {
        val zone = ZoneId.of("Asia/Shanghai")
        val monday = Instant.parse("2026-12-06T16:00:00Z").toEpochMilli()
        assertEquals(monday - 1, tradingWeek(monday - 1, zone).last)
        assertEquals(monday, tradingWeek(monday, zone).first)
        assertEquals(Instant.parse("2026-12-13T16:00:00Z").toEpochMilli() - 1, tradingWeek(monday, zone).last)
    }

    @Test
    fun theNextMinuteIsMeasuredFromTheOpeningTrade() = runBlocking<Unit> {
        val openedAt = 1_790_000_000_123L
        var time = openedAt + 119_900L
        val minutes = Channel<Long>(Channel.UNLIMITED)
        val listener = launch { observeHoldingMinutes(openedAt) { time }.collect { minutes.send(it) } }
        try {
            withTimeout(3_000) {
                assertEquals(1L, minutes.receive())
                time = openedAt + 120_000L
                assertEquals(2L, minutes.receive())
            }
        } finally {
            listener.cancelAndJoin()
        }
    }
}
