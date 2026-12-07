package com.txl.mebot.data.trading

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.txl.mebot.data.local.MebotDatabase
import com.txl.mebot.data.local.TradingConnection
import com.txl.mebot.data.trading.alerts.TradingAlertNotice
import com.txl.mebot.data.trading.alerts.TradingProfitPosition
import com.txl.mebot.data.trading.alerts.TradingProfitProtection
import com.txl.mebot.data.trading.alerts.canCancel
import com.txl.mebot.data.trading.news.tradingNewsDay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TradingProfitProtectionTest {
    private lateinit var context: Context
    private val scope = "profit-account"
    private val armedAt = 1_790_000_000_000L

    @Before
    fun resetDatabase() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(MebotDatabase.FILE_NAME)
    }

    @After
    fun deleteDatabase() {
        context.deleteDatabase(MebotDatabase.FILE_NAME)
    }

    @Test
    fun bothDirectionsArmAndTheAccountRemainsMaskedUntilEveryTriggeredPositionIsAddressed() = runBlocking<Unit> {
        val bitcoin = position("BTCUSDT", "LONG", "95", 10)
        val ether = position("ETHUSDT", "SHORT", "105", 20)
        val notices = mutableListOf<TradingAlertNotice>()
        val first = MebotDatabase.create(context)
        try {
            first.trading().saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val protection = TradingProfitProtection(first, { notices.add(it) }, now = { armedAt })
            protection.reconcile(scope, listOf(bitcoin, ether), armedAt)

            val longRule = first.tradingAlerts().observeOpenRules(bitcoin.symbol).first().single()
            val shortRule = first.tradingAlerts().observeOpenRules(ether.symbol).first().single()
            assertEquals("104" to "up", longRule.threshold to longRule.direction)
            assertEquals("96" to "down", shortRule.threshold to shortRule.direction)
            assertFalse(longRule.canCancel)
            assertTrue(first.tradingAlerts().observeHasActiveAlerts(ether.symbol).first())
            assertFalse(protection.moveStopRequired.first())

            protection.onMarkPrice(scope, bitcoin.symbol, "104".toBigDecimal(), armedAt - 1)
            protection.onMarkPrice(scope, ether.symbol, "96.01".toBigDecimal(), armedAt + 1)
            assertTrue(notices.isEmpty())
            protection.onMarkPrice(scope, bitcoin.symbol, "104".toBigDecimal(), armedAt + 2)
            protection.onMarkPrice(scope, bitcoin.symbol, "105".toBigDecimal(), armedAt + 3)
            protection.onMarkPrice(scope, bitcoin.symbol, "99".toBigDecimal(), armedAt + 4)
            assertEquals(listOf("BTC 请移动止损位"), notices.map { it.title })
            assertTrue(protection.moveStopRequired.first())

            protection.reconcile(scope, listOf(bitcoin.copy(stopPrices = setOf("95.00")), ether), armedAt + 5)
            protection.reconcile(scope, listOf(bitcoin.copy(stopPrices = emptySet()), ether.copy(stopPrices = null)), armedAt + 6)
            assertTrue(protection.moveStopRequired.first())
            protection.onMarkPrice(scope, ether.symbol, "96".toBigDecimal(), armedAt + 7)
            assertEquals(listOf("BTC 请移动止损位", "ETH 请移动止损位"), notices.map { it.title })
            val day = tradingNewsDay(armedAt)
            val news = first.tradingNews().observeHistory(10, day.start, day.nextStart).first()
            assertEquals(listOf("ETHUSDT", "BTCUSDT"), news.map { it.alertSymbol })
        } finally {
            first.close()
        }

        val reopened = MebotDatabase.create(context)
        try {
            val protection = TradingProfitProtection(reopened, { notices.add(it) }, now = { armedAt })
            assertTrue(protection.moveStopRequired.first())
            val moved = bitcoin.copy(stopPrices = setOf("94"))
            protection.reconcile(scope, listOf(moved, ether), armedAt + 8)
            assertTrue(protection.moveStopRequired.first())
            protection.reconcile(scope, listOf(moved), armedAt + 9)
            assertFalse(protection.moveStopRequired.first())
            protection.onMarkPrice(scope, moved.symbol, "110".toBigDecimal(), armedAt + 10)
            assertEquals(2, notices.size)

            protection.reconcile(scope, listOf(position("ETHUSDT", "SHORT", "110", 21)), armedAt + 11)
            val newRound = reopened.tradingAlerts().observeOpenRules(ether.symbol).first().single()
            assertEquals("92", newRound.threshold)
            protection.onMarkPrice(scope, ether.symbol, "92".toBigDecimal(), armedAt + 12)
            assertTrue(protection.moveStopRequired.first())
            assertEquals(3, notices.size)
            reopened.trading().saveConnection(TradingConnection(scope = "other-account", ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            assertFalse(protection.moveStopRequired.first())
        } finally {
            reopened.close()
        }
    }

    @Test
    fun alreadyReachedTargetsArmAndTriggerTogetherOnTheNextAccountSnapshot() = runBlocking<Unit> {
        val holding = position("BTCUSDT", "LONG", "95", 10)
        val alreadyReached = holding.copy(position = holding.position.copy(markPrice = "104.3"), stopPrices = setOf("100"))
        val database = MebotDatabase.create(context)
        try {
            val notices = mutableListOf<TradingAlertNotice>()
            database.trading().saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val protection = TradingProfitProtection(database, { notices.add(it) }, now = { armedAt })
            protection.reconcile(scope, listOf(alreadyReached), armedAt)
            assertEquals("triggered", database.tradingAlerts().observeOpenRules(holding.symbol).first().single().status)
            protection.reconcile(scope, listOf(alreadyReached.copy(key = null)), armedAt + 1)
            assertTrue(protection.moveStopRequired.first())
            protection.reconcile(scope, listOf(alreadyReached.copy(stopPrices = setOf("100.0"))), armedAt + 2)
            assertTrue(protection.moveStopRequired.first())
            protection.reconcile(scope, listOf(alreadyReached.copy(stopPrices = setOf("101"))), armedAt + 3)
            assertFalse(protection.moveStopRequired.first())
            assertEquals(listOf("BTC 请移动止损位"), notices.map { it.title })
        } finally {
            database.close()
        }
    }

    @Test
    fun restoredMonitoringRecoversAnIntraminuteCrossingAfterThePriceHasComeBack() = runBlocking<Unit> {
        val holding = position("BTCUSDT", "LONG", "95", 10)
        val database = MebotDatabase.create(context)
        try {
            val notices = mutableListOf<TradingAlertNotice>()
            database.trading().saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val protection = TradingProfitProtection(database, { notices.add(it) }, now = { armedAt })
            protection.reconcile(scope, listOf(holding), armedAt)
            val before = TradingMarkMinute(armedAt - 60_000, armedAt - 1, "110".toBigDecimal(), "100".toBigDecimal())
            assertTrue(protection.replayMarkPrices(scope, holding.symbol, listOf(before)))
            assertFalse(protection.moveStopRequired.first())

            val reached = TradingMarkMinute(armedAt + 60_000, armedAt + 119_999, "104.1".toBigDecimal(), "102".toBigDecimal())
            assertFalse(protection.replayMarkPrices(scope, holding.symbol, listOf(reached)))
            assertTrue(protection.moveStopRequired.first())
            assertEquals(reached.closeTime, protection.markReplayThrough(scope, holding.symbol))
            protection.replayMarkPrices(scope, holding.symbol, listOf(reached))
            assertEquals(listOf("BTC 请移动止损位"), notices.map { it.title })
        } finally {
            database.close()
        }
    }

    @Test
    fun markStreamFramesMatchTheSubscribedSymbolAndRetainTheirTimestamp() {
        val message = """{"stream":"btcusdt@markPrice@1s","data":{"e":"markPriceUpdate","E":$armedAt,"s":"BTCUSDT","p":"104"}}"""
        assertEquals(TradingMarkUpdate("BTCUSDT", "104".toBigDecimal(), armedAt), parseTradingMarkUpdate(message, setOf("BTCUSDT")))
        assertNull(parseTradingMarkUpdate(message, setOf("ETHUSDT")))
    }

    private fun position(symbol: String, side: String, firstStop: String, fillId: Long) = TradingProfitPosition(
        symbol, TradingPosition(side, "BOTH", armedAt - 10_000, "1", "100", "100", "0"),
        TradingPositionKey(scope, "BOTH:$side:fill:$fillId", symbol),
        firstStop, setOf(firstStop),
    )
}
