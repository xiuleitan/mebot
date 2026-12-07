package com.txl.mebot.data.trading

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal data class TradingYuanRate(val yuanPerUsdt: BigDecimal, val fetchedAt: Instant)

internal class TradingExchangeRates(
    cacheFile: File,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(12, TimeUnit.SECONDS)
        .build(),
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val file = AtomicFile(cacheFile)
    private val cacheLock = Mutex()
    private val refreshLock = Mutex()
    private var cacheLoaded = false
    private val rate = MutableStateFlow<TradingYuanRate?>(null)

    fun observe(): Flow<TradingYuanRate?> = rate.onStart { loadCachedRate() }

    suspend fun refreshIfDue(): Boolean = withContext(Dispatchers.IO) {
        refreshLock.withLock {
            val previous = loadCachedRate()
            val now = clock.instant()
            if (previous != null && now >= previous.fetchedAt &&
                now < previous.fetchedAt.atZone(clock.zone).plusMonths(1).toInstant()
            ) return@withLock true

            try {
                val updated = TradingYuanRate(downloadYuanRate(), clock.instant())
                cacheLock.withLock {
                    writeCachedRate(updated)
                    rate.value = updated
                }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }

    private suspend fun loadCachedRate(): TradingYuanRate? = withContext(Dispatchers.IO) {
        cacheLock.withLock {
            if (!cacheLoaded) {
                rate.value = runCatching {
                    val json = JSONObject(file.readFully().decodeToString())
                    TradingYuanRate(yuanValue(json.getString("yuanPerUsdt")), Instant.parse(json.getString("fetchedAt")))
                }.getOrNull()
                cacheLoaded = true
            }
            rate.value
        }
    }

    private fun writeCachedRate(updated: TradingYuanRate) {
        val json = JSONObject()
            .put("yuanPerUsdt", updated.yuanPerUsdt.toPlainString())
            .put("fetchedAt", updated.fetchedAt.toString())
        val stream = file.startWrite()
        try {
            stream.write(json.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch (error: IOException) {
            file.failWrite(stream)
            throw error
        }
    }

    private fun downloadYuanRate(): BigDecimal {
        val request = Request.Builder().url("https://api.coinbase.com/v2/exchange-rates?currency=USDT").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Missing exchange rates")
            if (source.request(512 * 1024L + 1)) throw IOException("Exchange rates exceed size limit")
            val data = JSONObject(source.readUtf8()).getJSONObject("data")
            require(data.getString("currency") == TRADING_QUOTE_ASSET)
            yuanValue(data.getJSONObject("rates").getString("CNY"))
        }
    }
}

private fun yuanValue(raw: String): BigDecimal {
    require(raw.length <= 64)
    return raw.toBigDecimal().also { value ->
        val number = value.toDouble()
        require(number.isFinite() && number > 0.0)
    }
}
