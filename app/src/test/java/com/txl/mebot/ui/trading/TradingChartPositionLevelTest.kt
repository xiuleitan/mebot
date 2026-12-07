package com.txl.mebot.ui.trading

import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingExitKind
import com.txl.mebot.data.trading.TradingExitLevel
import com.txl.mebot.data.trading.TradingOpenOrder
import com.txl.mebot.data.trading.TradingPosition
import com.txl.mebot.data.trading.TradingPositionDetails
import com.txl.mebot.data.trading.TradingPositionKey
import com.txl.mebot.data.trading.TradingPositionPlan
import com.txl.mebot.ui.trading.TradingChartPositionLevelKind.PLAN_STOP_LOSS
import com.txl.mebot.ui.trading.TradingChartPositionLevelKind.BUY_ORDER
import com.txl.mebot.ui.trading.TradingChartPositionLevelKind.SELL_ORDER
import com.txl.mebot.ui.trading.TradingChartPositionLevelKind.STOP_LOSS
import com.txl.mebot.ui.trading.TradingChartPositionLevelKind.TAKE_PROFIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TradingChartPositionLevelTest {
    @Test
    fun chartShowsSavedStopsOnlyForOpenPositionsInTheSelectedContract() {
        val eth = TradingContract.ETH
        val long = position(eth, "LONG")
        val short = position(eth, "SHORT")
        val btc = position(TradingContract.BTC, "LONG")
        val closed = long.key.copy(positionKey = "older-fill")
        val state = TradingState(
            contract = eth,
            positions = listOf(long, short, btc),
            positionPlans = mapOf(
                long.key to TradingPositionPlan(stopLoss = "1,680.25"),
                short.snapshotKey to TradingPositionPlan(stopLoss = "1769.00"),
                btc.key to TradingPositionPlan(stopLoss = "61500"),
                closed to TradingPositionPlan(stopLoss = "1670"),
            ),
        )
        val longLevels = listOf(
            TradingChartPositionLevel("1680.25", "LONG", PLAN_STOP_LOSS),
        )
        val shortLevels = listOf(
            TradingChartPositionLevel("1769", "SHORT", PLAN_STOP_LOSS),
        )
        assertEquals(longLevels + shortLevels, state.chartPositionLevels())
        assertEquals(
            longLevels,
            state.copy(positionPlans = state.positionPlans + (short.key to TradingPositionPlan())).chartPositionLevels(),
        )
        assertTrue(state.copy(positions = emptyList()).chartPositionLevels().isEmpty())
    }

    @Test
    fun chartShowsActualExitOrdersOnceAndUsesTheLocalStopWhenTheyAreAbsent() {
        val contract = TradingContract.ETH
        val long = position(contract, "LONG")
        val short = position(contract, "SHORT")
        val stop = TradingExitLevel(TradingExitKind.STOP_LOSS, "1690")
        val closerStop = TradingExitLevel(TradingExitKind.STOP_LOSS, "1700")
        val first = TradingExitLevel(TradingExitKind.TAKE_PROFIT, "1800")
        val second = TradingExitLevel(TradingExitKind.TAKE_PROFIT, "1850.25")
        val expired = long.snapshotKey.copy(positionKey = "LONG:snapshot:0")
        val state = TradingState(
            contract = contract,
            positions = listOf(long, short),
            positionPlans = mapOf(long.key to TradingPositionPlan(stopLoss = "1660")),
            pendingOrders = listOf(TradingOpenOrder(contract.symbol, "SELL", "LONG", closerStop.price, "STOP_MARKET", false)),
            binanceExitLevels = Result.success(mapOf(
                long.snapshotKey to listOf(closerStop, stop, first, second),
                expired to listOf(TradingExitLevel(TradingExitKind.STOP_LOSS, "1600")),
                short.snapshotKey to listOf(first),
            )),
        )
        assertEquals(listOf(
            TradingChartPositionLevel(closerStop.price, "LONG", STOP_LOSS),
            TradingChartPositionLevel(stop.price, "LONG", STOP_LOSS),
            TradingChartPositionLevel(first.price, "LONG", TAKE_PROFIT),
            TradingChartPositionLevel(second.price, "LONG", TAKE_PROFIT),
            TradingChartPositionLevel(first.price, "SHORT", TAKE_PROFIT),
        ), state.chartPositionLevels())
        assertEquals(
            listOf(TradingChartPositionLevel("1660", "LONG", PLAN_STOP_LOSS)),
            state.copy(binanceExitLevels = Result.success(emptyMap()), pendingOrders = emptyList()).chartPositionLevels(),
        )
        assertTrue(state.copy(contract = TradingContract.BTC).chartPositionLevels().isEmpty())
    }

    @Test
    fun chartShowsPendingBuyAndSellOrdersEvenWithoutAPosition() {
        val eth = TradingContract.ETH
        val buy = TradingOpenOrder(eth.symbol, "BUY", "BOTH", "1720", "LIMIT", false)
        val sell = buy.copy(side = "SELL", price = "1790")
        val other = buy.copy(symbol = TradingContract.BTC.symbol, price = "60000")
        val trailingWithoutFixedPrice = sell.copy(type = "TRAILING_STOP_MARKET", price = null)
        assertEquals(
            listOf(
                TradingChartPositionLevel("1720", null, BUY_ORDER),
                TradingChartPositionLevel("1790", null, SELL_ORDER),
            ),
            TradingState(contract = eth, pendingOrders = listOf(buy, other, sell, trailingWithoutFixedPrice)).chartPositionLevels(),
        )
    }

    private fun position(contract: TradingContract, side: String): TradingPositionDetails {
        val key = TradingPositionKey("account", "$side:fill:1", contract.symbol)
        return TradingPositionDetails(
            TradingPosition(side, side, 1L, "1", "1724.50", "1721.37", "0"),
            key, key.copy(positionKey = "$side:snapshot:1"), null, null,
        )
    }
}
