package com.txl.mebot.data.trading

import android.app.Application
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TradingExchangeRatesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun refreshesAfterOneCalendarMonthAndKeepsTheCachedRateIfTheRefreshFails() = runBlocking<Unit> {
        val zone = ZoneId.of("Asia/Shanghai")
        val january = Instant.parse("2026-01-31T12:00:00Z")
        val due = Instant.parse("2026-02-28T12:00:00Z")
        val cache = folder.root.resolve("yuan-rate.json")
        val requests = CopyOnWriteArrayList<Request>()
        var responseCode = 200
        var body = """{"data":{"currency":"USDT","rates":{"CNY":"7.12345"}}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(responseCode).message("test").body(body.toResponseBody()).build()
        }.build()
        fun repository(at: Instant) = TradingExchangeRates(cache, client, Clock.fixed(at, zone))

        val first = repository(january)
        assertNull(first.observe().first())
        val firstCheck = async { first.refreshIfDue() }
        val secondCheck = async { first.refreshIfDue() }
        assertTrue(firstCheck.await())
        assertTrue(secondCheck.await())
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals("USDT", request.url.queryParameter("currency"))
        assertNull(request.header("Authorization"))
        val previous = TradingYuanRate("7.12345".toBigDecimal(), january)
        assertEquals(previous, first.observe().first())

        val reopened = repository(due.minusSeconds(1))
        assertTrue(reopened.refreshIfDue())
        assertEquals(previous, reopened.observe().first())
        assertEquals(1, requests.size)

        val monthly = repository(due)
        responseCode = 503
        assertFalse(monthly.refreshIfDue())
        assertEquals(previous, repository(due).observe().first())
        responseCode = 200
        body = """{"data":{"currency":"USD","rates":{"CNY":"7.0"}}}"""
        assertFalse(monthly.refreshIfDue())
        assertEquals(previous, monthly.observe().first())

        body = """{"data":{"currency":"USDT","rates":{"CNY":"7.025"}}}"""
        assertTrue(monthly.refreshIfDue())
        assertEquals(TradingYuanRate("7.025".toBigDecimal(), due), repository(due).observe().first())
        assertEquals(4, requests.size)
    }
}
