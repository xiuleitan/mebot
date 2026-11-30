package com.txl.mebot.data.trading

import android.app.Application
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TradingMarketStreamTest {
    @Test
    fun watchlistTakesOneSnapshotAndUsesOneSubscriptionUntilDisconnected() = runBlocking<Unit> {
        val requests = Channel<Request>(Channel.UNLIMITED)
        val sockets = Channel<WatchlistSocket>(Channel.UNLIMITED)
        val allowSnapshot = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.trySend(request)
            if (!allowSnapshot.await(5, TimeUnit.SECONDS)) throw IOException("Snapshot timed out in test")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("""
                [
                    {"symbol":"BTCUSDT","lastPrice":"59860.40","priceChangePercent":"-1.275","closeTime":1700000000000},
                    {"symbol":"QQQUSDT","lastPrice":"627.11","priceChangePercent":"0.65","closeTime":1700000000000},
                    {"symbol":"币安人生USDT","lastPrice":"0.43","priceChangePercent":"2.4","closeTime":1700000000000},
                    {"symbol":"ETHUSDT","lastPrice":"1900","priceChangePercent":"-0.3","closeTime":1700000000000}
                ]
            """.trimIndent().toResponseBody()).build()
        }.build()
        val api = BinanceTradingApi(client, WebSocket.Factory { request, listener ->
            WatchlistSocket(request, listener).also { socket ->
                listener.onOpen(socket, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(101).message("Switching Protocols").build())
                sockets.trySend(socket)
            }
        })

        val symbols = setOf("BTCUSDT", "QQQUSDT", "币安人生USDT")
        val updates = Channel<Map<String, MarketQuote>>(Channel.UNLIMITED)
        val job = launch { api.watchlistQuotes(symbols).filter { it.isNotEmpty() }.collect { updates.send(it) } }
        suspend fun nextQuotes() = withTimeout(5_000) { updates.receive() }
        val lastSocket = try {
            val request = withTimeout(5_000) { requests.receive() }
            assertEquals("/fapi/v1/ticker/24hr", request.url.encodedPath)
            assertNull(request.url.query)
            val socket = withTimeout(5_000) { sockets.receive() }
            assertEquals("/market/stream", socket.request().url.encodedPath)
            val subscription = JSONObject(socket.subscription)
            assertEquals("SUBSCRIBE", subscription.getString("method"))
            val params = subscription.getJSONArray("params")
            assertEquals(3, params.length())
            assertEquals(setOf("btcusdt@ticker", "qqqusdt@ticker", "币安人生usdt@ticker"),
                (0 until params.length()).map(params::getString).toSet())

            val btc = MarketQuote(59890.0, -1.1)
            socket.ticker("btcusdt@ticker", "BTCUSDT", "59890", "-1.1", 1700000002000)
            assertEquals(mapOf("BTCUSDT" to btc), nextQuotes())
            allowSnapshot.countDown()
            val seeded = mapOf("BTCUSDT" to btc, "QQQUSDT" to MarketQuote(627.11, 0.65), "币安人生USDT" to MarketQuote(0.43, 2.4))
            assertEquals(seeded, nextQuotes())

            socket.ticker("qqqusdt@ticker", "ETHUSDT", "2000", "0.3", 1700000004000)
            socket.ticker("qqqusdt@ticker", "QQQUSDT", "627.15", "0.66", 1700000004000)
            val updated = seeded + ("QQQUSDT" to MarketQuote(627.15, 0.66))
            assertEquals(updated, nextQuotes())
            assertTrue(requests.tryReceive().isFailure)
            assertTrue(sockets.tryReceive().isFailure)

            socket.disconnect()
            val reconnected = withTimeout(5_000) { sockets.receive() }
            assertTrue(socket.cancelled.get())
            assertEquals(socket.subscription, reconnected.subscription)
            reconnected.ticker("币安人生usdt@ticker", "币安人生USDT", "0.50", "4.2", 1700000006000)
            assertEquals(updated + ("币安人生USDT" to MarketQuote(0.50, 4.2)), nextQuotes())
            reconnected
        } finally {
            allowSnapshot.countDown()
            job.cancelAndJoin()
        }
        assertTrue(lastSocket.cancelled.get())
    }

    @Test
    fun socketRejectsLateEventsFromDifferentContracts() {
        val hype = TradingContract.HYPE
        val ticker = """
            {"stream":"hypeusdt@ticker","data":{"e":"24hrTicker","s":"HYPEUSDT","c":"62.827","P":"4.584"}}
        """.trimIndent()
        assertEquals(MarketQuote(62.827, 4.584), parseMarketUpdate(ticker, TradingInterval.M15, hype))
        assertNull(parseMarketUpdate(ticker, TradingInterval.M15, TradingContract.ETH))
        assertNull(parseMarketUpdate(ticker.replace("HYPEUSDT", "ETHUSDT"), TradingInterval.M15, hype))
    }
    @Test
    fun markPriceStreamPreservesDecimalPrecision() {
        val message = """
            {"stream":"btcusdt@markPrice@1s","data":{"e":"markPriceUpdate","s":"BTCUSDT","p":"59162.56000000"}}
        """.trimIndent()
        assertEquals(MarketMarkPrice("59162.56000000".toBigDecimal()), parseMarketUpdate(message, TradingInterval.M15))
    }

    @Test
    fun tickerProvidesTheSameRollingChangeForEveryChartPeriod() {
        val ticker = """
            {"stream":"btcusdt@ticker","data":{"e":"24hrTicker","s":"BTCUSDT","c":"59860.40","P":"-1.275"}}
        """.trimIndent()

        for (interval in TradingInterval.entries) {
            assertEquals(MarketQuote(59860.40, -1.275), parseMarketUpdate(ticker, interval))
        }
    }

    @Test
    fun combinedStreamStillDecodesAClosedCandle() {
        val candle = """
            {"stream":"btcusdt@kline_15m","data":{"e":"kline","s":"BTCUSDT","k":{
                "s":"BTCUSDT","i":"15m","t":1790000000000,"o":"60100","h":"60200",
                "l":"59700","c":"59860.40","v":"42.1","x":true
            }}}
        """.trimIndent()

        for ((interval, streamInterval) in listOf(
            TradingInterval.M1 to "1m",
            TradingInterval.M5 to "5m",
            TradingInterval.M15 to "15m",
            TradingInterval.D3 to "3d",
        )) {
            val message = candle.replace("15m", streamInterval)
            val tick = parseMarketUpdate(message, interval) as MarketTick
            assertEquals(streamInterval, tick.candle.interval)
            assertEquals(59860.40, tick.candle.close, 0.0)
            assertTrue(tick.closed)
            assertNull(parseMarketUpdate(message, TradingInterval.H1))
        }
    }

    @Test
    fun invalidOrMismatchedQuotesAreIgnored() {
        val ticker = """
            {"stream":"btcusdt@ticker","data":{"e":"24hrTicker","s":"BTCUSDT","c":"59860.40","P":"1.125"}}
        """.trimIndent()

        assertNull(parseMarketUpdate(ticker.replace("BTCUSDT", "ETHUSDT"), TradingInterval.M15))
        assertNull(parseMarketUpdate(ticker.replace("1.125", "NaN"), TradingInterval.M15))
        assertNull(parseMarketUpdate(ticker.replace("59860.40", "0"), TradingInterval.M15))
    }
}

private class WatchlistSocket(private val request: Request, private val listener: WebSocketListener) : WebSocket {
    var subscription = ""
        private set
    val cancelled = AtomicBoolean()

    fun ticker(stream: String, symbol: String, price: String, change: String, at: Long) {
        val data = JSONObject().put("e", "24hrTicker").put("s", symbol).put("c", price).put("P", change).put("C", at)
        listener.onMessage(this, JSONObject().put("stream", stream).put("data", data).toString())
    }

    fun disconnect() = listener.onFailure(this, IOException("Test disconnection"), null)

    override fun request(): Request = request
    override fun queueSize(): Long = 0
    override fun send(text: String): Boolean {
        subscription = text
        return true
    }
    override fun send(bytes: ByteString): Boolean = false
    override fun close(code: Int, reason: String?): Boolean = true
    override fun cancel() { cancelled.set(true) }
}
