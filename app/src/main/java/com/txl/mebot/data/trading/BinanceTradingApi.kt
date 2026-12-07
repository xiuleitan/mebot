package com.txl.mebot.data.trading

import android.os.SystemClock
import com.txl.mebot.data.local.TradingCandle
import com.txl.mebot.data.local.TradingFill
import java.io.IOException
import java.math.BigDecimal
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

internal class BinanceTradingApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build(),
    private val sockets: WebSocket.Factory = client,
) {
    private val futures = "https://fapi.binance.com".toHttpUrl()
    private val wallet = "https://api.binance.com".toHttpUrl()
    private val catalogLock = Mutex()
    private var contracts = emptyMap<String, TradingContract>()
    private var catalogExpiresAt = 0L
    private val tickerSnapshotLock = Mutex()
    private var nextTickerSnapshotAt = 0L

    suspend fun findContract(symbol: String): TradingContract? = catalogLock.withLock {
        if (SystemClock.elapsedRealtime() >= catalogExpiresAt) {
            contracts = decode {
                val entries = JSONObject(get(url(futures, "fapi/v1/exchangeInfo"))).getJSONArray("symbols")
                buildMap {
                    for (index in 0 until entries.length()) {
                        val row = entries.getJSONObject(index)
                        val contract = parseListedContract(row) ?: continue
                        put(contract.symbol, contract)
                    }
                }
            }
            catalogExpiresAt = SystemClock.elapsedRealtime() + 5 * 60_000L
        }
        contracts[symbol]
    }

    suspend fun candles(
        contract: TradingContract,
        interval: TradingInterval,
        before: Long? = null,
        from: Long? = null,
    ): List<TradingCandle> {
        val params = mutableMapOf("symbol" to contract.symbol, "interval" to interval.apiValue, "limit" to CANDLE_PAGE.toString())
        before?.let { params["endTime"] = (it - 1).toString() }
        from?.let { params["startTime"] = it.toString() }
        return decode {
            val items = JSONArray(get(url(futures, "fapi/v1/klines", params)))
            List(items.length()) { index ->
                val row = items.getJSONArray(index)
                validatedCandle(
                    contract, interval, row.getLong(0), row.getDouble(1), row.getDouble(2),
                    row.getDouble(3), row.getDouble(4), row.getDouble(5),
                )
            }.filter { it.time >= (from ?: Long.MIN_VALUE) && it.time < (before ?: Long.MAX_VALUE) }
                .distinctBy { it.time }.sortedBy { it.time }
        }
    }

    fun market(contract: TradingContract, interval: TradingInterval): Flow<MarketUpdate> = callbackFlow {
        val stream = "$MarketStreamUrl?streams=" +
            "${contract.candleStream(interval)}/${contract.tickerStream}/${contract.markPriceStream}"
        val socket = marketSocket(stream,
            onMessage = { message -> parseMarketUpdate(message, interval, contract)?.let { trySend(it) } },
            onDisconnected = { close(it) },
        )
        awaitClose { socket.cancel() }
    }

    fun markPrices(symbols: Set<String>): Flow<TradingMarkUpdate> = callbackFlow {
        val streams = symbols.joinToString("/") { markPriceStream(it.lowercase(Locale.ROOT)) }
        val socket = marketSocket(
            "$MarketStreamUrl?streams=$streams",
            onMessage = { message ->
                parseTradingMarkUpdate(message, symbols)?.let { update ->
                    if (trySend(update).isFailure) close(TradingException(TradingProblem.RESPONSE))
                }
            },
            onDisconnected = { close(it) },
        )
        awaitClose { socket.cancel() }
    }

    suspend fun markPriceMinutes(symbol: String, from: Long, through: Long): List<TradingMarkMinute> = decode {
        val params = mapOf(
            "symbol" to symbol, "interval" to "1m", "startTime" to from.toString(),
            "endTime" to through.toString(), "limit" to "1000",
        )
        val rows = JSONArray(get(url(futures, "fapi/v1/markPriceKlines", params)))
        buildList {
            for (index in 0 until rows.length()) {
                val row = rows.getJSONArray(index)
                val open = row.getLong(0)
                val close = row.getLong(6)
                if (open < from || close > through) continue
                val high = row.getString(2).toBigDecimal()
                val low = row.getString(3).toBigDecimal()
                require(close == open + 59_999L && low.signum() > 0 && high >= low)
                add(TradingMarkMinute(open, close, high, low))
            }
        }.distinctBy { it.openTime }.sortedBy { it.openTime }
    }

    fun watchlistQuotes(symbols: Set<String>): Flow<Map<String, MarketQuote>> = channelFlow {
        if (symbols.isEmpty()) return@channelFlow
        val quotes = MutableStateFlow<Map<String, TimedMarketQuote>>(emptyMap())
        val lastTickerAt = AtomicLong(-TickerSnapshotIntervalMillis)
        val streams = symbols.associateBy { tickerStream(it.lowercase(Locale.ROOT)) }
        val subscription = JSONObject().put("method", "SUBSCRIBE")
            .put("params", JSONArray(streams.keys.toList())).put("id", 1).toString()

        launch {
            var loadedSnapshot = false
            while (isActive) {
                if (!loadedSnapshot || SystemClock.elapsedRealtime() >= lastTickerAt.get() + TickerSnapshotIntervalMillis) {
                    val snapshot = watchlistSnapshot(symbols)
                    if (snapshot != null) {
                        loadedSnapshot = true
                        quotes.update { current ->
                            // A slower REST response must not replace a newer ticker already received.
                            current + snapshot.filter { (symbol, ticker) ->
                                ticker.closedAt > (current[symbol]?.closedAt ?: Long.MIN_VALUE)
                            }
                        }
                    }
                }
                delay(TickerSnapshotIntervalMillis)
            }
        }
        launch {
            var retryMillis = 2_000L
            while (isActive) {
                val previousTickerAt = lastTickerAt.get()
                val problem = try {
                    receiveWatchlistQuotes(streams, subscription) { symbol, ticker ->
                        lastTickerAt.set(SystemClock.elapsedRealtime())
                        quotes.update { current ->
                            if (ticker.closedAt >= (current[symbol]?.closedAt ?: Long.MIN_VALUE)) {
                                current + (symbol to ticker)
                            } else current
                        }
                    }
                    TradingProblem.NETWORK
                } catch (error: TradingException) {
                    error.problem
                }
                if (lastTickerAt.get() > previousTickerAt) retryMillis = 2_000L
                delay(if (problem == TradingProblem.RATE_LIMIT) TickerRateLimitMillis else retryMillis)
                retryMillis = (retryMillis * 2).coerceAtMost(30_000L)
            }
        }
        quotes.map { tickers -> tickers.mapValues { it.value.quote } }.distinctUntilChanged().collect { send(it) }
    }.conflate()

    private suspend fun watchlistSnapshot(symbols: Set<String>): Map<String, TimedMarketQuote>? = tickerSnapshotLock.withLock {
        val now = SystemClock.elapsedRealtime()
        if (now < nextTickerSnapshotAt) return@withLock null
        nextTickerSnapshotAt = now + TickerSnapshotIntervalMillis
        try {
            decode {
                val rows = JSONArray(get(url(futures, "fapi/v1/ticker/24hr")))
                buildMap {
                    for (index in 0 until rows.length()) {
                        val row = rows.optJSONObject(index) ?: continue
                        val symbol = row.optString("symbol")
                        if (symbol !in symbols) continue
                        val ticker = runCatching {
                            TimedMarketQuote(
                                marketQuote(row.getDouble("lastPrice"), row.getDouble("priceChangePercent")),
                                row.getLong("closeTime"),
                            )
                        }.getOrNull() ?: continue
                        put(symbol, ticker)
                    }
                }
            }
        } catch (error: TradingException) {
            if (error.problem == TradingProblem.RATE_LIMIT) {
                nextTickerSnapshotAt = SystemClock.elapsedRealtime() + TickerRateLimitMillis
            }
            null
        }
    }

    private suspend fun receiveWatchlistQuotes(
        streams: Map<String, String>, subscription: String, onTicker: (String, TimedMarketQuote) -> Unit,
    ) {
        val disconnected = CompletableDeferred<Unit>()
        val socket = marketSocket(MarketStreamUrl, subscription, onMessage = messages@{ message ->
            val envelope = runCatching { JSONObject(message) }.getOrNull() ?: return@messages
            if (envelope.has("code")) {
                disconnected.completeExceptionally(TradingException(TradingProblem.RESPONSE))
                return@messages
            }
            val symbol = streams[envelope.optString("stream")] ?: return@messages
            val ticker = runCatching {
                val data = envelope.getJSONObject("data")
                TimedMarketQuote(parseTickerQuote(data, symbol), data.getLong("C"))
            }.getOrNull() ?: return@messages
            onTicker(symbol, ticker)
        }, onDisconnected = { error ->
            if (error == null) disconnected.complete(Unit) else disconnected.completeExceptionally(error)
        })
        try {
            disconnected.await()
        } finally {
            socket.cancel()
        }
    }

    private fun marketSocket(
        address: String,
        subscription: String? = null,
        onMessage: (String) -> Unit,
        onDisconnected: (TradingException?) -> Unit,
    ): WebSocket = sockets.newWebSocket(
        Request.Builder().url(address).build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (subscription != null && !webSocket.send(subscription)) {
                    onDisconnected(TradingException(TradingProblem.NETWORK))
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                onMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                onDisconnected(null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onDisconnected(TradingException(problemFor(response?.code ?: 0, null)))
            }
        },
    )

    suspend fun serverTime(): Long = decode { JSONObject(get(url(futures, "fapi/v1/time"))).getLong("serverTime") }

    suspend fun account(credentials: TradingCredentials): Account =
        Account(credentials, serverTime(), SystemClock.elapsedRealtime())

    internal inner class Account(
        private val credentials: TradingCredentials,
        val serverTime: Long,
        private val syncedAt: Long,
    ) {
        suspend fun verifyReadOnly() {
            val restrictions = decode { JSONObject(signed(wallet, "sapi/v1/account/apiRestrictions")) }
            if (!restrictions.optBoolean("enableReading")) throw TradingException(TradingProblem.ACCESS)
            if (WritablePermissions.any { restrictions.optBoolean(it) }) {
                throw TradingException(TradingProblem.WRITE_PERMISSION)
            }
        }

        suspend fun dailyWalletBalances(): List<TradingBalancePoint> = decode {
            val from = serverTime - TimeUnit.DAYS.toMillis(30) + 60_000
            val params = mapOf(
                "type" to "FUTURES", "limit" to "30",
                "startTime" to from.toString(), "endTime" to serverTime.toString(),
            )
            val response = JSONObject(signed(wallet, "sapi/v1/accountSnapshot", params))
            val code = response.getInt("code")
            if (code != 200) throw TradingException(problemFor(200, code))
            val snapshots = response.getJSONArray("snapshotVos")
            buildMap {
                for (index in 0 until snapshots.length()) {
                    val snapshot = snapshots.getJSONObject(index)
                    val time = snapshot.getLong("updateTime")
                    if (time !in from..serverTime) continue
                    val assets = snapshot.getJSONObject("data").getJSONArray("assets")
                    val balance = assets.usdtBalance("walletBalance") ?: continue
                    put(time, TradingBalancePoint(time, balance))
                }
            }.values.sortedBy { it.time }
        }

        suspend fun walletTransfers(from: Long, through: Long): List<TradingWalletTransfer> = decode {
            buildMap {
                forEachIncome(from, through, "TRANSFER") { row ->
                    require(row.getString("incomeType") == "TRANSFER")
                    if (row.getString("asset") != TRADING_QUOTE_ASSET) return@forEachIncome
                    val amount = row.getString("income").toBigDecimal()
                    require(amount.toDouble().isFinite())
                    val transfer = TradingWalletTransfer(row.getLong("time"), amount)
                    val previous = put(row.getLong("tranId"), transfer)
                    require(previous == null || previous == transfer)
                }
            }.values.toList()
        }

        suspend fun tradedSymbols(from: Long, through: Long): Set<String> = decode {
            buildSet {
                forEachIncome(from, through, type = null) { row ->
                    val symbol = row.optString("symbol")
                    if (normalizeUsdtSymbol(symbol) == symbol && row.optString("tradeId").toLongOrNull() != null) {
                        add(symbol)
                    }
                }
            }
        }

        private suspend fun forEachIncome(from: Long, through: Long, type: String?, read: (JSONObject) -> Unit) {
            require(from <= through)
            val pending = ArrayDeque(listOf(from..through))
            while (pending.isNotEmpty()) {
                val window = pending.removeFirst()
                val params = buildMap {
                    if (type != null) put("incomeType", type)
                    put("startTime", window.first.toString())
                    put("endTime", window.last.toString())
                    put("limit", IncomePageSize.toString())
                }
                val rows = JSONArray(signed(futures, "fapi/v1/income", params))
                if (rows.length() >= IncomePageSize) {
                    // A full page may be truncated. Narrow the time window before using its rows.
                    require(window.first < window.last)
                    require(rows.getJSONObject(0).getLong("time") in window)
                    require(rows.getJSONObject(rows.length() - 1).getLong("time") in window)
                    val middle = window.first + (window.last - window.first) / 2
                    pending.addFirst((middle + 1)..window.last)
                    pending.addFirst(window.first..middle)
                    continue
                }
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    require(row.getLong("time") in window)
                    read(row)
                }
            }
        }

        suspend fun positionsBySymbol(): Map<String, List<TradingPosition>> = decode {
            val rows = JSONArray(signed(futures, "fapi/v3/positionRisk"))
            buildList {
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    val symbol = row.getString("symbol")
                    if (!symbol.endsWith(TRADING_QUOTE_ASSET)) continue
                    val amount = row.getString("positionAmt").toBigDecimal()
                    if (amount.signum() == 0) continue
                    val side = row.getString("positionSide")
                    require(side in PositionSides)
                    add(symbol to TradingPosition(
                        side = if (side == "LONG" || side == "BOTH" && amount.signum() > 0) "LONG" else "SHORT",
                        positionSide = side,
                        updatedAt = row.optLong("updateTime"),
                        quantity = amount.abs().toPlainString(),
                        entryPrice = decimal(row, "entryPrice"),
                        markPrice = decimal(row, "markPrice"),
                        unrealizedPnl = decimal(row, "unRealizedProfit"),
                    ))
                }
            }.groupBy({ it.first }, { it.second })
        }

        suspend fun exitLevels(
            symbol: String,
            positions: List<TradingPosition>,
        ): Map<TradingPosition, List<TradingExitLevel>> =
            if (positions.isEmpty()) emptyMap() else conditionalOrders(symbol).exitLevels(positions)

        suspend fun openOrders(symbol: String? = null): List<TradingOpenOrder> = openOrders(symbol, conditional = false)

        suspend fun conditionalOrders(symbol: String? = null): List<TradingOpenOrder> = openOrders(symbol, conditional = true)

        private suspend fun openOrders(symbol: String?, conditional: Boolean): List<TradingOpenOrder> = decode {
            val path = if (conditional) "fapi/v1/openAlgoOrders" else "fapi/v1/openOrders"
            val params = symbol?.let { mapOf("symbol" to it) }.orEmpty()
            val rows = JSONArray(signed(futures, path, params))
            buildList {
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    val orderSymbol = row.getString("symbol")
                    if ((symbol != null && orderSymbol != symbol) || normalizeUsdtSymbol(orderSymbol) != orderSymbol) continue
                    val status = row.getString(if (conditional) "algoStatus" else "status")
                    if (status != "NEW" && (conditional || status != "PARTIALLY_FILLED")) continue
                    val type = row.getString(if (conditional) "orderType" else "type")
                    if (type !in PendingOrderTypes) continue
                    add(row.toTradingOrder(orderSymbol, type, conditional))
                }
            }
        }

        suspend fun historicalStops(symbol: String, period: LongRange): List<TradingHistoricalStop> = decode {
            val pending = ArrayDeque(listOf(period))
            buildList {
                while (pending.isNotEmpty()) {
                    val window = pending.removeFirst()
                    val rows = algoOrderHistory(symbol, window)
                    if (rows.length() >= AlgoOrderHistoryLimit) {
                        require(window.first < window.last)
                        val middle = window.first + (window.last - window.first) / 2
                        pending.addFirst(middle + 1..window.last)
                        pending.addFirst(window.first..middle)
                        continue
                    }
                    for (index in 0 until rows.length()) {
                        val row = rows.getJSONObject(index)
                        if (row.getString("symbol") != symbol || row.optString("algoStatus") !in HistoricalAlgoStatuses) continue
                        val type = row.getString("orderType")
                        if (type != "STOP" && type != "STOP_MARKET") continue
                        val order = row.toTradingOrder(symbol, type, conditional = true)
                        val createdAt = row.getLong("createTime")
                        if (createdAt in window && order.exitKind == TradingExitKind.STOP_LOSS && order.price != null) {
                            add(TradingHistoricalStop(row.getLong("algoId"), createdAt, order))
                        }
                    }
                }
            }.sortedWith(compareBy(TradingHistoricalStop::createdAt, TradingHistoricalStop::id))
        }

        fun orderExecutions(onPositionOrStopChanged: () -> Unit = {}): Flow<TradingOrderExecution> = callbackFlow {
            val listenKey = decode { JSONObject(userStreamRequest("POST")).getString("listenKey").also { require(it.isNotBlank()) } }
            val address = PrivateStreamUrl.toHttpUrl().newBuilder()
                .addQueryParameter("listenKey", listenKey)
                .addQueryParameter("events", "ORDER_TRADE_UPDATE/ALGO_UPDATE")
                .build().toString()
            val socket = marketSocket(address,
                onMessage = { message ->
                    val execution = parseOrderExecution(message)
                    if (execution != null) {
                        onPositionOrStopChanged()
                        if (trySend(execution).isFailure) close(TradingException(TradingProblem.RESPONSE))
                    } else {
                        parseConditionalUpdate(message)?.let { conditional ->
                            if (conditional.orderType in setOf("STOP", "STOP_MARKET")) onPositionOrStopChanged()
                            val orderId = conditional.actualOrderId
                            if (conditional.status == "FINISHED" && orderId != null) {
                                launch {
                                    val filled = exchangeResult { filledOrder(conditional.symbol, orderId) }.getOrNull()
                                    if (filled != null) send(filled.copy(orderType = conditional.orderType))
                                }
                            }
                        }
                    }
                },
                onDisconnected = { close(it) },
            )
            val keepAlive = launch {
                while (isActive) {
                    delay(TimeUnit.MINUTES.toMillis(30))
                    userStreamRequest("PUT")
                }
            }
            awaitClose {
                keepAlive.cancel()
                socket.cancel()
            }
        }

        private suspend fun userStreamRequest(method: String): String = readResponse(
            Request.Builder().url(url(futures, "fapi/v1/listenKey"))
                .header("X-MBX-APIKEY", credentials.key).method(method, "".toRequestBody()).build(),
        )

        suspend fun conditionalExecutionTypes(symbol: String, orderIds: Set<Long>): Map<Long, String> = decode {
            if (orderIds.isEmpty()) return@decode emptyMap()
            val rows = algoOrderHistory(symbol)
            buildMap {
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    if (row.getString("symbol") != symbol) continue
                    val id = row.optString("actualOrderId").toLongOrNull() ?: continue
                    if (id in orderIds) put(id, row.getString("orderType"))
                }
            }
        }

        private suspend fun algoOrderHistory(symbol: String, period: LongRange? = null): JSONArray {
            val params = buildMap {
                put("symbol", symbol)
                put("limit", AlgoOrderHistoryLimit.toString())
                if (period != null) {
                    put("startTime", period.first.toString())
                    put("endTime", period.last.toString())
                }
            }
            return JSONArray(signed(futures, "fapi/v1/allAlgoOrders", params))
        }

        suspend fun filledOrder(symbol: String, orderId: Long): TradingOrderExecution? = decode {
            val row = JSONObject(signed(futures, "fapi/v1/order", mapOf("symbol" to symbol, "orderId" to orderId.toString())))
            require(row.getString("symbol") == symbol && row.getLong("orderId") == orderId)
            if (row.getString("status") != "FILLED" || row.getString("executedQty").toBigDecimal().signum() <= 0) return@decode null
            val price = row.orderPrice("avgPrice") ?: return@decode null
            val type = row.optString("origType").ifEmpty { row.getString("type") }
            TradingOrderExecution(TradingOrderFill(symbol, orderId, price, row.getLong("updateTime")), type)
        }

        suspend fun fills(scope: String, contract: TradingContract, start: Long, end: Long): List<TradingFill> =
            fills(scope, contract.symbol, start, end)

        suspend fun fills(scope: String, symbol: String, start: Long, end: Long): List<TradingFill> = decode {
            val params = mapOf(
                "symbol" to symbol, "startTime" to start.toString(), "endTime" to end.toString(),
                "limit" to TRADE_PAGE.toString(),
            )
            val rows = JSONArray(signed(futures, "fapi/v1/userTrades", params))
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                require(row.getString("symbol") == symbol)
                val side = row.getString("side")
                val positionSide = row.getString("positionSide")
                val time = row.getLong("time")
                require(side in FillSides && positionSide in PositionSides && time in start..end)
                TradingFill(
                    scope = scope,
                    tradeId = row.getLong("id"),
                    orderId = row.getLong("orderId"),
                    time = time,
                    side = side,
                    positionSide = positionSide,
                    price = decimal(row, "price"),
                    quantity = decimal(row, "qty"),
                    realizedPnl = decimal(row, "realizedPnl"),
                    symbol = symbol,
                )
            }
        }

        private suspend fun signed(base: HttpUrl, path: String, params: Map<String, String> = emptyMap()): String {
            val timestamp = serverTime + SystemClock.elapsedRealtime() - syncedAt
            val unsigned = url(base, path, params + mapOf("recvWindow" to "5000", "timestamp" to timestamp.toString()))
            val signature = binanceSignature(credentials.secret, checkNotNull(unsigned.encodedQuery))
            val target = unsigned.newBuilder().addQueryParameter("signature", signature).build()
            return get(target, credentials.key)
        }
    }

    private suspend fun get(url: HttpUrl, key: String? = null): String = readResponse(
        Request.Builder().url(url).apply {
            key?.let { header("X-MBX-APIKEY", it) }
        }.get().build(),
    )

    private suspend fun readResponse(request: Request): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(TradingException(TradingProblem.NETWORK))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val source = it.body?.source() ?: throw TradingException(TradingProblem.RESPONSE)
                        if (source.request(ResponseLimit + 1L)) throw TradingException(TradingProblem.RESPONSE)
                        val content = source.readUtf8()
                        if (!it.isSuccessful) {
                            val apiCode = runCatching { JSONObject(content).getInt("code") }.getOrNull()
                            throw TradingException(problemFor(it.code, apiCode))
                        }
                        content
                    }
                }.recoverCatching { error ->
                    throw if (error is IOException) TradingException(TradingProblem.NETWORK) else error
                }
                continuation.resumeWith(result)
            }
        })
    }

    private companion object {
        const val MarketStreamUrl = "wss://fstream.binance.com/market/stream"
        const val PrivateStreamUrl = "https://fstream.binance.com/private/ws"
        const val TickerSnapshotIntervalMillis = 20_000L
        const val TickerRateLimitMillis = 60_000L
        const val ResponseLimit = 2_000_000L
        const val IncomePageSize = 1_000
        const val AlgoOrderHistoryLimit = 1_000
        val HistoricalAlgoStatuses = setOf("NEW", "CANCELED", "EXPIRED", "TRIGGERING", "TRIGGERED", "FINISHED")
        val FillSides = setOf("BUY", "SELL")
        val PositionSides = setOf("BOTH", "LONG", "SHORT")
        val WritablePermissions = setOf(
            "enableFutures", "enableSpotAndMarginTrading", "enableMargin", "enableWithdrawals",
            "enableInternalTransfer", "permitsUniversalTransfer", "enableVanillaOptions",
            "enablePortfolioMarginTrading", "enableFixApiTrade", "enableCopyTrading",
        )
    }

    private fun JSONObject.toTradingOrder(symbol: String, type: String, conditional: Boolean): TradingOpenOrder {
        val side = getString("side")
        val positionSide = getString("positionSide")
        require(side in FillSides && positionSide in PositionSides)
        val price = when {
            type == "TRAILING_STOP_MARKET" -> orderPrice("activatePrice", "activationPrice")
            conditional -> orderPrice("triggerPrice")
            type == "LIMIT" -> orderPrice("price")
            else -> orderPrice("stopPrice")
        }
        return TradingOpenOrder(symbol, side, positionSide, price, type,
            reducePosition = optBoolean("closePosition") || optBoolean("reduceOnly"))
    }
}

private fun JSONObject.orderPrice(vararg fields: String): String? = fields.firstNotNullOfOrNull { field ->
    parsePositionPlanPrice(optString(field))?.stripTrailingZeros()?.toPlainString()
}

internal fun parseOrderExecution(message: String): TradingOrderExecution? = runCatching {
    val envelope = JSONObject(message)
    val event = envelope.optJSONObject("data") ?: envelope
    if (event.optString("e") != "ORDER_TRADE_UPDATE") return null
    val order = event.getJSONObject("o")
    if (order.getString("x") != "TRADE" || order.getString("X") != "FILLED") return null
    if (order.getString("z").toBigDecimal().signum() <= 0) return null
    val symbol = order.getString("s")
    val id = order.getLong("i")
    val time = order.getLong("T")
    require(normalizeUsdtSymbol(symbol) == symbol && id > 0 && time > 0)
    val price = order.orderPrice("ap", "L") ?: return null
    TradingOrderExecution(TradingOrderFill(symbol, id, price, time), order.optString("ot").ifEmpty { order.getString("o") })
}.getOrNull()

private data class ConditionalUpdate(val symbol: String, val actualOrderId: Long?, val orderType: String, val status: String)

private fun parseConditionalUpdate(message: String): ConditionalUpdate? = runCatching {
    val envelope = JSONObject(message)
    val event = envelope.optJSONObject("data") ?: envelope
    if (event.optString("e") != "ALGO_UPDATE") return null
    val order = event.getJSONObject("o")
    val symbol = order.getString("s")
    val id = order.optString("ai").toLongOrNull()?.takeIf { it > 0 }
    val type = order.getString("o")
    require(normalizeUsdtSymbol(symbol) == symbol && type in PendingOrderTypes)
    ConditionalUpdate(symbol, id, type, order.getString("X"))
}.getOrNull()

private data class TimedMarketQuote(val quote: MarketQuote, val closedAt: Long)

private val PerpetualContractTypes = setOf("PERPETUAL", "TRADIFI_PERPETUAL")

private fun parseListedContract(row: JSONObject): TradingContract? {
    val contractType = row.optString("contractType")
    if (contractType !in PerpetualContractTypes || row.optString("status") != "TRADING" ||
        row.optString("quoteAsset") != TRADING_QUOTE_ASSET || row.optString("marginAsset") != TRADING_QUOTE_ASSET
    ) return null

    val symbol = row.optString("symbol")
    val asset = row.optString("baseAsset")
    if (asset.isEmpty() || normalizeUsdtSymbol(symbol) != symbol) return null
    val filters = row.optJSONArray("filters") ?: return null
    val tickSize = (0 until filters.length()).asSequence()
        .mapNotNull { filters.optJSONObject(it) }
        .firstOrNull { it.optString("filterType") == "PRICE_FILTER" }
        ?.optString("tickSize")
        ?.toBigDecimalOrNull()
        ?.takeIf { it.signum() > 0 }
        ?: return null
    val decimals = tickSize.stripTrailingZeros().scale().coerceIn(0, 18)
    return TradingContract(symbol, asset, decimals)
}

private fun tickerStream(streamSymbol: String): String = "$streamSymbol@ticker"
private fun markPriceStream(streamSymbol: String): String = "$streamSymbol@markPrice@1s"
private val TradingContract.tickerStream get() = tickerStream(streamSymbol)
private val TradingContract.markPriceStream get() = markPriceStream(streamSymbol)
private fun TradingContract.candleStream(interval: TradingInterval): String = "$streamSymbol@kline_${interval.apiValue}"

internal data class TradingMarkUpdate(val symbol: String, val price: BigDecimal, val time: Long)
internal data class TradingMarkMinute(val openTime: Long, val closeTime: Long, val high: BigDecimal, val low: BigDecimal)

internal fun parseTradingMarkUpdate(message: String, symbols: Set<String>): TradingMarkUpdate? = runCatching {
    val envelope = JSONObject(message)
    val data = envelope.getJSONObject("data")
    val symbol = data.getString("s")
    val stream = markPriceStream(symbol.lowercase(Locale.ROOT))
    require(symbol in symbols && envelope.getString("stream") == stream && data.getString("e") == "markPriceUpdate")
    val price = data.getString("p").toBigDecimal()
    val time = data.getLong("E")
    require(price.signum() > 0 && time > 0)
    TradingMarkUpdate(symbol, price, time)
}.getOrNull()

internal fun parseMarketUpdate(
    message: String,
    interval: TradingInterval,
    contract: TradingContract = TradingContract.BTC,
): MarketUpdate? = runCatching {
    val envelope = JSONObject(message)
    val data = envelope.getJSONObject("data")
    when (envelope.getString("stream")) {
        contract.candleStream(interval) -> {
            val candle = data.getJSONObject("k")
            require(candle.getString("s") == contract.symbol && candle.getString("i") == interval.apiValue)
            MarketTick(
                validatedCandle(
                    contract, interval, candle.getLong("t"), candle.getDouble("o"), candle.getDouble("h"),
                    candle.getDouble("l"), candle.getDouble("c"), candle.getDouble("v"),
                ),
                candle.getBoolean("x"),
            )
        }
        contract.tickerStream -> parseTickerQuote(data, contract.symbol)
        contract.markPriceStream -> {
            require(data.getString("s") == contract.symbol && data.getString("e") == "markPriceUpdate")
            val markPrice = data.getString("p").toBigDecimal()
            require(markPrice.signum() > 0)
            MarketMarkPrice(markPrice)
        }
        else -> null
    }
}.getOrNull()

private fun parseTickerQuote(data: JSONObject, symbol: String): MarketQuote {
    require(data.getString("s") == symbol && data.getString("e") == "24hrTicker")
    return marketQuote(data.getDouble("c"), data.getDouble("P"))
}

private fun url(origin: HttpUrl, path: String, params: Map<String, String> = emptyMap()): HttpUrl =
    origin.newBuilder().addPathSegments(path).apply {
        params.forEach { (key, value) -> addQueryParameter(key, value) }
    }.build()

internal fun binanceSignature(secret: String, query: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(query.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

private fun problemFor(status: Int, apiCode: Int?): TradingProblem = when {
    status == 451 -> TradingProblem.UNSUPPORTED_LOCATION
    status == 418 || status == 429 || apiCode == -1003 -> TradingProblem.RATE_LIMIT
    status == 401 || status == 403 || apiCode in setOf(-2014, -2015, -1022) -> TradingProblem.ACCESS
    status == 0 || status >= 500 -> TradingProblem.NETWORK
    else -> TradingProblem.RESPONSE
}

private suspend fun <T> decode(parse: suspend () -> T): T = withContext(Dispatchers.Default) {
    try {
        parse()
    } catch (error: CancellationException) {
        throw error
    } catch (error: TradingException) {
        throw error
    } catch (_: Exception) {
        throw TradingException(TradingProblem.RESPONSE)
    }
}

private fun decimal(row: JSONObject, name: String): String = row.getString(name).also { it.toBigDecimal() }

private fun JSONArray.usdtBalance(field: String): BigDecimal? =
    (0 until length()).asSequence().map(::getJSONObject)
        .firstOrNull { it.getString("asset") == TRADING_QUOTE_ASSET }
        ?.getString(field)?.toBigDecimal()?.also { require(it.toDouble().isFinite()) }

private fun marketQuote(lastPrice: Double, changePercent: Double): MarketQuote {
    require(lastPrice.isFinite() && lastPrice > 0 && changePercent.isFinite())
    return MarketQuote(lastPrice, changePercent)
}

private fun validatedCandle(
    contract: TradingContract, interval: TradingInterval, time: Long, open: Double, high: Double,
    low: Double, close: Double, volume: Double,
): TradingCandle {
    require(time > 0 && listOf(open, high, low, close).all { it.isFinite() && it > 0 })
    require(volume.isFinite() && volume >= 0 && high >= maxOf(open, close) && low <= minOf(open, close))
    return TradingCandle(interval.apiValue, time, open, high, low, close, volume, contract.symbol)
}
