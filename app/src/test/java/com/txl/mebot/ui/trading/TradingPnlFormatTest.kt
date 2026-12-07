package com.txl.mebot.ui.trading

import com.txl.mebot.data.trading.TradingYuanRate
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class TradingPnlFormatTest {
    @Test
    fun convertsUsdtToYuanBeforeRoundingAndKeepsTheOriginalUnitWithoutARate() {
        val rate = TradingYuanRate("7.2".toBigDecimal(), Instant.EPOCH)
        assertEquals("+14.40 元", formatTradingMoney("2".toBigDecimal(), rate, showPositiveSign = true))
        assertEquals("-8.89 元", formatTradingMoney("-1.2345".toBigDecimal(), rate))
        assertEquals("+2.00 USDT", formatTradingMoney("2".toBigDecimal(), null, showPositiveSign = true))
    }

    @Test
    fun cardAndHistoryAmountsShowExactlyTwoDecimalPlaces() {
        assertEquals("5.00", formatTradingPnl("5".toBigDecimal()))
        assertEquals("+69.45", formatTradingPnl("69.45".toBigDecimal(), showPositiveSign = true))
        assertEquals("-62.71", formatTradingPnl("-62.71111".toBigDecimal()))
        assertEquals("-1.24", formatTradingPnl("-1.235".toBigDecimal()))
        assertEquals("0.00", formatTradingPnl("-0.001".toBigDecimal(), showPositiveSign = true))
    }
}
