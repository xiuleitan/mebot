package com.txl.mebot.ui.trading

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.txl.mebot.MebotApplication
import com.txl.mebot.R
import com.txl.mebot.data.local.TradingCandle
import com.txl.mebot.data.local.TradingClosedPosition
import com.txl.mebot.data.local.TradingFill
import com.txl.mebot.data.local.TradingLine
import com.txl.mebot.data.trading.DrawingTool
import com.txl.mebot.data.trading.FearGreedMarket
import com.txl.mebot.data.trading.FearGreedValue
import com.txl.mebot.data.trading.MarketMarkPrice
import com.txl.mebot.data.trading.MarketQuote
import com.txl.mebot.data.trading.MarketTick
import com.txl.mebot.data.trading.POSITION_HISTORY_PAGE
import com.txl.mebot.data.trading.PositionAlertChoice
import com.txl.mebot.data.trading.TradingAccountKind
import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingExchangeRateWorker
import com.txl.mebot.data.trading.TradingExitLevel
import com.txl.mebot.data.trading.TradingHistory
import com.txl.mebot.data.trading.TradingHistorySummary
import com.txl.mebot.data.trading.TradingInterval
import com.txl.mebot.data.trading.TradingLineMove
import com.txl.mebot.data.trading.TradingOpenOrder
import com.txl.mebot.data.trading.TradingPoint
import com.txl.mebot.data.trading.TradingPositionDetails
import com.txl.mebot.data.trading.TradingPositionKey
import com.txl.mebot.data.trading.TradingPositionPlan
import com.txl.mebot.data.trading.TradingPositionReasons
import com.txl.mebot.data.trading.TradingPositionSnapshot
import com.txl.mebot.data.trading.TradingProblem
import com.txl.mebot.data.trading.TradingReviewSnapshot
import com.txl.mebot.data.trading.TradingStopProtection
import com.txl.mebot.data.trading.TradingTrend
import com.txl.mebot.data.trading.TradingTrendDirection
import com.txl.mebot.data.trading.TradingWatchlistEntry
import com.txl.mebot.data.trading.alerts.ProbeAlertException
import com.txl.mebot.data.trading.observeTradingWeek
import com.txl.mebot.data.trading.tradingProblem
import java.math.BigDecimal
import com.txl.mebot.data.trading.news.TradingNewsRegistrationWorker
import com.txl.mebot.data.trading.news.observeRecentTradingMessages
import com.txl.mebot.data.trading.news.observeTradingNewsDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val FillScopePreference = "fill_scope"
private const val LegacyOnlyCurrentPositionPreference = "only_current_position"
private const val ChartBarSpacePreference = "chart_bar_space"
private const val WatchlistTitlePreference = "watchlist_title"
private const val DefaultChartBarSpace = 6f
private const val PushCheckIntervalMillis = 3 * 60_000L
private const val PushCheckMinSpacingMillis = 20_000L
private const val PushRegistrationTimeoutMillis = 30_000L
// The bundled KLineChart accepts spacing between 1 and 50 CSS pixels.
private val ChartBarSpaceRange = 1f..50f

internal enum class TradingPushStatus {
    CHECKING, CONNECTED, OFFLINE, UNCONFIRMED, NOT_CONFIGURED;

    val canRetry: Boolean
        get() = this == CONNECTED || this == OFFLINE || this == UNCONFIRMED
}

internal enum class TradingFillScope(val label: Int) {
    ALL(R.string.trading_fill_scope_all),
    CURRENT(R.string.trading_fill_scope_current),
    HIDDEN(R.string.trading_fill_scope_hidden);

    fun next(): TradingFillScope = entries[(ordinal + 1) % entries.size]
}

private fun ConnectivityManager.observeDefaultNetwork(): Flow<Network?> = callbackFlow<Unit> {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
    }
    registerDefaultNetworkCallback(callback)
    trySend(Unit)
    awaitClose { unregisterNetworkCallback(callback) }
}.map { activeNetwork }.distinctUntilChanged()

internal data class TradingState(
    val contract: TradingContract = TradingContract.BTC,
    val interval: TradingInterval = TradingInterval.H1,
    val pendingInterval: TradingInterval? = null,
    val bars: List<TradingCandle> = emptyList(),
    val tick: TradingCandle? = null,
    val previousIntervalPrice: Double? = null,
    val quote: MarketQuote? = null,
    val markPrice: BigDecimal? = null,
    val loading: Boolean = true,
    val marketProblem: TradingProblem? = null,
    val fearGreed: Map<FearGreedMarket, FearGreedValue> = emptyMap(),
    val trend: Result<TradingTrend?>? = null,
    val note: String? = null,
    val connected: Boolean = false,
    val accountKind: TradingAccountKind? = null,
    val stopProtection: TradingStopProtection = TradingStopProtection.CHECKING,
    val positions: List<TradingPositionDetails>? = null,
    val openPositionSymbols: Set<String> = emptySet(),
    val binanceExitLevels: Result<Map<TradingPositionKey, List<TradingExitLevel>>>? = null,
    val pendingOrders: List<TradingOpenOrder> = emptyList(),
    val positionPlans: Map<TradingPositionKey, TradingPositionPlan> = emptyMap(),
    val positionsProblem: TradingProblem? = null,
    val closedPositions: List<TradingClosedPosition> = emptyList(),
    val historySummary: TradingHistorySummary? = null,
    val hasMoreClosedPositions: Boolean = false,
    val fills: List<TradingFill> = emptyList(),
    val fillScope: TradingFillScope = TradingFillScope.ALL,
    val lines: List<TradingLine> = emptyList(),
    val notice: String? = null,
) {
    val displayPrice: Double?
        get() = tick?.close ?: previousIntervalPrice ?: quote?.lastPrice ?: bars.lastOrNull()?.close
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class TradingViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as MebotApplication).container
    private val repository = container.trading
    val moveStopRequired = repository.moveStopRequired
    val lastAccountClose = repository.lastAccountClose
    val weeklyOpeningCount = observeTradingWeek(application).flatMapLatest(repository::weeklyOpeningCount)
    val yuanRate = container.tradingExchangeRates.observe()
    internal val priceAlerts get() = container.tradingAlerts
    private val news = container.tradingNews
    private val newsDay = observeTradingNewsDay(application).onEach { day ->
        try { news.refreshPriceAlerts(day) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Read the news for the current day even if cleanup fails. */ }
    }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
    val latestNews = newsDay.flatMapLatest(news::latest)
    val newsHistory = newsDay.flatMapLatest(news::history)
    val hasUnreadNews = newsDay.flatMapLatest(news::hasUnread)
    val hasRecentMessages = observeRecentTradingMessages(application, news::messageTimes)

    suspend fun markNewsOpened(): Set<String> = try {
        news.markOpened()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptySet()
    }

    private val mutablePushStatus = MutableStateFlow(TradingPushStatus.CHECKING)
    val pushStatus = mutablePushStatus.asStateFlow()
    private val pushRetries = Channel<Unit>(Channel.CONFLATED)
    private var lastPushCheckAt: Long? = null
    private val display = application.getSharedPreferences("trading_display", Context.MODE_PRIVATE)
    private val mutableWatchlistTitle = MutableStateFlow(display.getString(WatchlistTitlePreference, null))
    val watchlistTitle = mutableWatchlistTitle.asStateFlow()
    private val watchlistColorPreferences = TradingWatchlistColorPreferences(display)
    val watchlistColorOverrides = watchlistColorPreferences.overrides
    val chartBarSpace: Float
        get() = display.getFloat(ChartBarSpacePreference, DefaultChartBarSpace)
            .takeIf { it in ChartBarSpaceRange } ?: DefaultChartBarSpace
    private val mutable = MutableStateFlow(TradingState(
        contract = TradingContract.defaults.firstOrNull { it.symbol == display.getString("contract", null) } ?: TradingContract.BTC,
        interval = display.getString("interval", null)?.let { saved ->
            MainChartIntervals.firstOrNull { it.apiValue == saved }
        } ?: TradingInterval.H1,
        fillScope = display.getString(FillScopePreference, null)?.let { saved ->
            TradingFillScope.entries.firstOrNull { it.name == saved }
        } ?: if (display.getBoolean(LegacyOnlyCurrentPositionPreference, false)) TradingFillScope.CURRENT else TradingFillScope.ALL,
    ))
    val state = mutable.asStateFlow()
    private val contractChoices = MutableStateFlow(TradingContract.defaults.map { TradingWatchlistEntry(it) })
    val watchlist = contractChoices.asStateFlow()
    private val mutableQuotes = MutableStateFlow<Map<String, MarketQuote>>(emptyMap())
    val contractQuotes = mutableQuotes.asStateFlow()
    val connectionConfiguration = repository.accountConfiguration
        .map { Result.success(it) }
        .catch { emit(Result.failure(it)) }
    private var visible = false
    private var watchlistVisible = false
    private var watchlistQuoteUpdatedAt = 0L
    private var marketJob: Job? = null
    private var intervalJob: Job? = null
    private var watchlistJob: Job? = null
    private var contractChoicesJob: Job? = null
    private var localJob: Job? = null
    private var chartContextJob: Job? = null
    private var pushStatusJob: Job? = null
    private var fearGreedJob: Job? = null
    private var accountJob: Job? = null
    private var connectionJob: Job? = null
    private val fillFrom = MutableStateFlow<Long?>(null)
    private val historyLimit = MutableStateFlow(POSITION_HISTORY_PAGE)
    private val positionReasonWrites = Mutex()

    private fun observeContract() {
        localJob?.cancel()
        val contract = state.value.contract
        localJob = viewModelScope.launch {
            launch {
                historyLimit.collectLatest { limit ->
                    collectLocal(contract, repository.closedPositions(contract, limit + 1)) { state, positions ->
                        if (historyLimit.value != limit) state else state.copy(
                            closedPositions = positions.take(limit),
                            hasMoreClosedPositions = positions.size > limit,
                        )
                    }
                }
            }
            launch {
                collectLocal(contract, repository.closedPositionSummary(contract)) { state, summary ->
                    state.copy(historySummary = summary)
                }
            }
            launch {
                collectLocal(contract, repository.positionPlans(contract)) { state, plans -> state.copy(positionPlans = plans) }
            }
            launch {
                collectLocal(contract, repository.lines(contract)) { state, lines -> state.copy(lines = lines) }
            }
            launch {
                fillFrom.collectLatest { from ->
                    if (from == null) return@collectLatest
                    collectLocal(contract, repository.fills(contract, from)) { state, fills ->
                        if (fillFrom.value == from) state.copy(fills = fills) else state
                    }
                }
            }
        }
    }

    private fun observeChartContext() {
        chartContextJob = viewModelScope.launch {
            launch {
                repository.trend
                    .map { Result.success(it) }
                    .catch { emit(Result.failure(it)) }
                    .collect { result -> update { it.copy(trend = result) } }
            }
            launch {
                repository.note
                    .catch { update { it.copy(notice = TradingProblem.STORAGE.message) } }
                    .collect { note -> update { it.copy(note = note) } }
            }
            launch {
                news.configuredDevice.collectLatest { deviceId ->
                    if (deviceId != null) coroutineScope {
                        launch {
                            val ready = try { priceAlerts.registerNewsDevice() }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { false }
                            if (!ready) runCatching { TradingNewsRegistrationWorker.enqueue(getApplication<Application>()) }
                        }
                        try {
                            news.refresh()
                        }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { /* Keep displaying the cached news if the VPS is unavailable. */ }
                    }
                }
            }
        }
    }

    private fun monitorPushStatus() = viewModelScope.launch {
        val connectivity = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        if (connectivity == null) {
            mutablePushStatus.value = TradingPushStatus.UNCONFIRMED
            return@launch
        }
        combine(news.configuredDevice, connectivity.observeDefaultNetwork()) { device, network -> device to network }
            .catch { mutablePushStatus.value = TradingPushStatus.UNCONFIRMED }
            .collectLatest { (device, network) ->
                if (device == null || network == null) {
                    pushRetries.tryReceive()
                    mutablePushStatus.value =
                        if (device == null) TradingPushStatus.NOT_CONFIGURED else TradingPushStatus.OFFLINE
                    return@collectLatest
                }
                var refreshRegistration = pushRetries.tryReceive().isSuccess
                while (isActive) {
                    mutablePushStatus.value = TradingPushStatus.CHECKING
                    val received = try {
                        val ready = !refreshRegistration || withTimeoutOrNull(PushRegistrationTimeoutMillis) {
                            priceAlerts.refreshPushRegistration(device)
                        } == true
                        if (ready) {
                            lastPushCheckAt?.let { last ->
                                delay((last + PushCheckMinSpacingMillis - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                            }
                            lastPushCheckAt = SystemClock.elapsedRealtime()
                            priceAlerts.verifyPush(device)
                        } else false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    mutablePushStatus.value = if (received) TradingPushStatus.CONNECTED else TradingPushStatus.UNCONFIRMED
                    refreshRegistration = withTimeoutOrNull(PushCheckIntervalMillis) { pushRetries.receive() } != null
                }
            }
    }

    fun retryPushConnection() {
        if (!visible || !mutablePushStatus.value.canRetry) return
        val connectivity = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        if (connectivity?.activeNetwork == null) {
            mutablePushStatus.value = TradingPushStatus.OFFLINE
            return
        }
        mutablePushStatus.value = TradingPushStatus.CHECKING
        pushRetries.trySend(Unit)
        if (pushStatusJob?.isActive != true) pushStatusJob = monitorPushStatus()
    }

    private suspend fun <T> collectLocal(
        contract: TradingContract,
        flow: Flow<T>,
        transform: (TradingState, T) -> TradingState,
    ) {
        flow.catch { updateContract(contract) { it.copy(notice = TradingProblem.STORAGE.message) } }
            .collect { value -> updateContract(contract) { transform(it, value) } }
    }

    fun setVisible(isVisible: Boolean) {
        if (visible == isVisible) return
        visible = isVisible
        if (isVisible) {
            runCatching { TradingExchangeRateWorker.schedule(getApplication<Application>()) }
            observeChartContext()
            pushStatusJob = monitorPushStatus()
            observeWatchedContracts()
            startFearGreed()
            startWatchlist()
        } else {
            contractChoicesJob?.cancel()
            localJob?.cancel()
            chartContextJob?.cancel()
            pushStatusJob?.cancel()
            pushRetries.tryReceive()
            marketJob?.cancel()
            fearGreedJob?.cancel()
            accountJob?.cancel()
            watchlistJob?.cancel()
            resetContract(state.value.contract)
        }
    }

    fun selectContract(contract: TradingContract) {
        if (state.value.contract == contract) return
        display.edit { putString("contract", contract.symbol) }
        resetContract(contract)
        if (visible) startSelectedContract()
    }

    suspend fun selectAlertContract(symbol: String) {
        val current = state.value.contract
        val watched = contractChoices.value.firstOrNull { it.contract.symbol == symbol }?.contract
        try {
            val contract = watched ?: repository.chartContract(symbol)
            if (state.value.contract == current) selectContract(contract)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (state.value.contract == current) update { it.copy(notice = failure.tradingProblem().message) }
        }
    }

    suspend fun addContract(input: String): TradingContract = repository.addWatchedContract(input)

    fun observeCustomContractIcon(symbol: String) = repository.watchedIconPath(symbol)

    fun performance() = repository.performance()

    suspend fun saveContractIcon(symbol: String, image: Uri): Boolean = save {
        repository.saveWatchedIcon(symbol) {
            requireNotNull(getApplication<Application>().contentResolver.openInputStream(image))
        }
    }

    suspend fun removeContract(symbol: String): Boolean = save { repository.removeWatchedContract(symbol) }

    suspend fun saveContractCategory(symbol: String, category: String?, color: WatchlistCategoryColor?): Boolean =
        save {
            val storedCategory = repository.setWatchlistCategory(symbol, category)
            if (storedCategory != null && color != null) watchlistColorPreferences.setColor(storedCategory, color)
        }

    fun saveContractOrder(symbols: List<String>, onSaved: (Boolean) -> Unit) {
        viewModelScope.launch { onSaved(save { repository.reorderWatchedContracts(symbols) }) }
    }

    private fun observeWatchedContracts() {
        contractChoicesJob = viewModelScope.launch {
            var restoring = true
            repository.watchlist
                .catch {
                    update { it.copy(notice = TradingProblem.STORAGE.message) }
                    emit(contractChoices.value)
                }
                .collect { entries ->
                    contractChoices.value = entries
                    val contracts = entries.map { it.contract }
                    val current = state.value.contract
                    val preferred = if (restoring) display.getString("contract", current.symbol) else current.symbol
                    val contract = contracts.firstOrNull { it.symbol == preferred }
                        ?: contracts.firstOrNull() ?: TradingContract.BTC
                    if (current != contract) selectContract(contract)
                    if (restoring) {
                        restoring = false
                        if (marketJob?.isActive != true) startSelectedContract()
                    }
                }
        }
    }

    private fun startSelectedContract() {
        observeContract()
        startMarket()
        startAccount()
    }

    private fun resetContract(contract: TradingContract) {
        intervalJob?.cancel()
        fillFrom.value = null
        historyLimit.value = POSITION_HISTORY_PAGE
        update {
            TradingState(
                contract = contract,
                interval = it.pendingInterval ?: it.interval,
                fearGreed = it.fearGreed,
                trend = it.trend,
                note = it.note,
                connected = it.connected,
                accountKind = it.accountKind,
                stopProtection = if (visible) it.stopProtection else TradingStopProtection.CHECKING,
                openPositionSymbols = it.openPositionSymbols,
                fillScope = it.fillScope,
            )
        }
    }

    fun showMoreClosedPositions() {
        if (state.value.hasMoreClosedPositions) historyLimit.update { it + POSITION_HISTORY_PAGE }
    }

    fun saveWatchlistTitle(title: String) {
        val customTitle = title.takeUnless(String::isBlank)
        display.edit { putString(WatchlistTitlePreference, customTitle) }
        mutableWatchlistTitle.value = customTitle
    }

    fun setWatchlistVisible(isVisible: Boolean) {
        if (watchlistVisible == isVisible) return
        watchlistVisible = isVisible
        if (isVisible) startWatchlist() else watchlistJob?.cancel()
    }

    private fun startWatchlist() {
        if (!visible || !watchlistVisible || watchlistJob?.isActive == true) return
        val previous = watchlistJob
        watchlistJob = viewModelScope.launch {
            previous?.join()
            if (SystemClock.elapsedRealtime() - watchlistQuoteUpdatedAt >= 60_000L) mutableQuotes.value = emptyMap()
            contractChoices.map { entries -> entries.mapTo(mutableSetOf()) { it.contract.symbol } }
                .distinctUntilChanged()
                .collectLatest { symbols ->
                    mutableQuotes.update { it.filterKeys(symbols::contains) }
                    repository.watchlistQuotes(symbols).collect { quotes ->
                        if (quotes.isNotEmpty()) watchlistQuoteUpdatedAt = SystemClock.elapsedRealtime()
                        mutableQuotes.update { it + quotes }
                    }
                }
        }
    }

    fun selectInterval(interval: TradingInterval) {
        if (interval !in MainChartIntervals) return
        val current = state.value
        if ((current.pendingInterval ?: current.interval) == interval) return
        intervalJob?.cancel()
        display.edit { putString("interval", interval.apiValue) }
        if (interval == current.interval || !visible) {
            update { it.copy(interval = interval, pendingInterval = null) }
            return
        }

        update { it.copy(pendingInterval = interval) }
        intervalJob = viewModelScope.launch {
            val (bars, problem) = repository.intervalCandles(current.contract, interval)
            val loaded = state.value
            if (!isActive || !visible || loaded.contract != current.contract || loaded.pendingInterval != interval) {
                return@launch
            }
            if (bars.isEmpty()) {
                val message = getApplication<Application>().getString(
                    R.string.trading_interval_load_failed, interval.label, (problem ?: TradingProblem.RESPONSE).message,
                )
                display.edit { putString("interval", loaded.interval.apiValue) }
                update { it.copy(pendingInterval = null, notice = message) }
                return@launch
            }

            fillFrom.value = bars.first().time
            update {
                it.copy(
                    interval = interval, pendingInterval = null, bars = bars, tick = null,
                    previousIntervalPrice = it.tick?.close ?: it.previousIntervalPrice,
                    loading = false, marketProblem = problem,
                )
            }
            startMarket(initialCandlesLoaded = true)
        }
    }

    fun cycleFillScope() {
        val scope = state.value.fillScope.next()
        display.edit { putString(FillScopePreference, scope.name) }
        update { it.copy(fillScope = scope) }
    }

    fun saveChartBarSpace(value: Float) {
        if (value in ChartBarSpaceRange && value != chartBarSpace) {
            display.edit { putFloat(ChartBarSpacePreference, value) }
        }
    }

    private fun startFearGreed() {
        fearGreedJob = viewModelScope.launch {
            for (market in FearGreedMarket.entries) {
                launch {
                    container.tradingFearGreed.observe(market).collect { value ->
                        update { it.copy(fearGreed = it.fearGreed + (market to value)) }
                    }
                }
            }
        }
    }

    private fun startMarket(initialCandlesLoaded: Boolean = false) {
        val previous = marketJob
        previous?.cancel()
        val (contract, interval) = state.value
        marketJob = viewModelScope.launch {
            previous?.join()
            if (!initialCandlesLoaded && state.value.bars.isEmpty()) {
                try {
                    val cached = repository.cachedCandles(contract, interval)
                    showBars(contract, interval, cached, fresh = false)
                } catch (error: Exception) {
                    update { it.copy(marketProblem = error.tradingProblem()) }
                }
            }
            var retryMillis = 2_000L
            var refreshCandles = !initialCandlesLoaded
            while (isActive) {
                if (refreshCandles) {
                    try {
                        val bars = repository.recent(contract, interval)
                        showBars(contract, interval, bars, fresh = true)
                    } catch (error: Exception) {
                        val problem = error.tradingProblem()
                        update { it.copy(loading = false, marketProblem = problem) }
                    }
                }
                refreshCandles = true
                try {
                    repository.market(contract, interval).collect { market ->
                        if (!showsMarket(contract, interval)) return@collect
                        retryMillis = 2_000L
                        when (market) {
                            is MarketQuote -> update { it.copy(quote = market, previousIntervalPrice = null) }
                            is MarketMarkPrice -> update { it.copy(markPrice = market.price) }
                            is MarketTick -> {
                                if (fillFrom.value == null) fillFrom.value = market.candle.time
                                update {
                                    it.copy(tick = market.candle, previousIntervalPrice = null, loading = false, marketProblem = null)
                                }
                                repository.rememberClose(market)
                            }
                        }
                    }
                    update { it.copy(quote = null, markPrice = null, marketProblem = TradingProblem.NETWORK) }
                } catch (error: Exception) {
                    val problem = error.tradingProblem()
                    update { it.copy(quote = null, markPrice = null, marketProblem = problem) }
                }
                delay(if (state.value.marketProblem == TradingProblem.RATE_LIMIT) 60_000 else retryMillis)
                retryMillis = (retryMillis * 2).coerceAtMost(30_000L)
            }
        }
    }

    private fun showBars(contract: TradingContract, interval: TradingInterval, bars: List<TradingCandle>, fresh: Boolean) {
        if (!showsMarket(contract, interval)) return
        fillFrom.value = bars.firstOrNull()?.time
        update { state ->
            if (fresh) state.copy(bars = bars, tick = null, loading = false, marketProblem = null)
            else state.copy(bars = bars)
        }
    }

    suspend fun positionReview(position: TradingClosedPosition) =
        positionReasonWrites.withLock { repository.positionReview(position) }

    suspend fun reviewSnapshot(contract: TradingContract, interval: TradingInterval, at: Long) =
        repository.reviewSnapshot(contract, interval, at)

    suspend fun candlesForReview(contract: TradingContract, interval: TradingInterval, focus: Long, snapshot: TradingReviewSnapshot) =
        repository.candlesForReview(contract, interval, focus, snapshot)

    suspend fun laterReviewCandles(contract: TradingContract, interval: TradingInterval, after: Long, snapshot: TradingReviewSnapshot) =
        repository.laterReviewCandles(contract, interval, after, snapshot)

    suspend fun older(contract: TradingContract, interval: TradingInterval, before: Long, mainChart: Boolean = false): TradingHistory = try {
        repository.earlier(contract, interval, before).also { history ->
            if (mainChart && showsMarket(contract, interval)) {
                history.bars.firstOrNull()?.let { bar -> fillFrom.update { minOf(it ?: bar.time, bar.time) } }
            }
        }
    } catch (error: Exception) {
        val problem = error.tradingProblem()
        update { it.copy(notice = problem.message) }
        TradingHistory(emptyList(), false)
    }

    private fun startAccount() {
        if (connectionJob?.isActive == true || !visible) return
        val previous = accountJob
        previous?.cancel()
        val contract = state.value.contract
        accountJob = viewModelScope.launch {
            try {
                previous?.join()
                val kind = repository.accountConfiguration.first().active
                val connected = kind != null
                updateContract(contract) {
                    it.copy(
                        connected = connected,
                        accountKind = kind,
                        openPositionSymbols = if (connected) it.openPositionSymbols else emptySet(),
                        binanceExitLevels = it.binanceExitLevels.takeIf { connected },
                        stopProtection = if (connected) it.stopProtection else TradingStopProtection.CLEAR,
                    )
                }
                if (!connected) return@launch
                while (isActive) {
                    val problem = syncAccount(contract)
                    delay(if (problem == TradingProblem.RATE_LIMIT) 60_000 else 30_000)
                }
            } catch (error: Exception) {
                val problem = error.tradingProblem()
                updateContract(contract) {
                    it.copy(positionsProblem = problem, stopProtection = TradingStopProtection.UNVERIFIED)
                }
            }
        }
    }

    private suspend fun syncAccount(contract: TradingContract): TradingProblem? = try {
        repository.syncAccount(
            contract,
            onPosition = { positions -> updateContract(contract) { it.copy(positions = positions, positionsProblem = null) } },
            onPositionError = { problem -> updateContract(contract) { it.copy(positionsProblem = problem) } },
            onOpenPositionSymbols = { symbols ->
                updateContract(contract) {
                    val protection = if (it.stopProtection == TradingStopProtection.CLEAR &&
                        !it.openPositionSymbols.containsAll(symbols)
                    ) TradingStopProtection.CHECKING else it.stopProtection
                    it.copy(openPositionSymbols = symbols, stopProtection = protection)
                }
            },
            onExitLevels = { levels -> updateContract(contract) { it.copy(binanceExitLevels = levels) } },
            onStopProtection = { protection -> updateContract(contract) { it.copy(stopProtection = protection) } },
            onPendingOrders = { orders -> updateContract(contract) { it.copy(pendingOrders = orders) } },
        )
        null
    } catch (error: Exception) {
        val problem = error.tradingProblem()
        updateContract(contract) {
            if (it.positions == null && it.positionsProblem == null) it.copy(positionsProblem = problem) else it
        }
        problem
    }

    fun connect(kind: TradingAccountKind, key: String, secret: String, complete: (TradingProblem?) -> Unit) =
        changeAccount(complete) {
            val contract = state.value.contract
            val snapshot = repository.connect(key, secret, contract, kind)
            applyAccount(kind, snapshot, contract)
        }

    fun selectAccount(kind: TradingAccountKind, complete: (TradingProblem?) -> Unit) = changeAccount(complete) {
        val contract = state.value.contract
        applyAccount(kind, repository.selectAccount(kind, contract), contract)
    }

    fun disconnect(kind: TradingAccountKind, complete: (TradingProblem?) -> Unit) = changeAccount(complete) {
        if (repository.disconnect(kind)) applyAccount(null, null, state.value.contract)
    }

    private fun changeAccount(complete: (TradingProblem?) -> Unit, operation: suspend () -> Unit) {
        if (connectionJob?.isActive == true) return
        connectionJob = viewModelScope.launch {
            accountJob?.cancelAndJoin()
            val problem = try {
                positionReasonWrites.withLock { operation() }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error.tradingProblem()
            }
            connectionJob = null
            startAccount()
            complete(problem)
        }
    }

    private suspend fun applyAccount(
        kind: TradingAccountKind?,
        snapshot: TradingPositionSnapshot<TradingPositionDetails>?,
        contract: TradingContract,
    ) {
        localJob?.cancelAndJoin()
        historyLimit.value = POSITION_HISTORY_PAGE
        val openSymbols = snapshot?.openSymbols.orEmpty()
        update {
            it.copy(
                connected = kind != null,
                accountKind = kind,
                stopProtection = if (openSymbols.isEmpty()) TradingStopProtection.CLEAR else TradingStopProtection.CHECKING,
                positions = snapshot?.positions?.takeIf { _ -> visible && it.contract == contract },
                openPositionSymbols = openSymbols,
                binanceExitLevels = null,
                pendingOrders = emptyList(),
                positionsProblem = null,
                positionPlans = emptyMap(),
                fills = emptyList(),
                closedPositions = emptyList(),
                historySummary = null,
                hasMoreClosedPositions = false,
            )
        }
        if (visible) observeContract()
    }

    suspend fun savePositionPlan(key: TradingPositionKey, stopLoss: String, takeProfit: String): Boolean = save {
        check(state.value.positions.orEmpty().any { it.key == key })
        repository.savePositionPlan(key, stopLoss, takeProfit)
    }

    fun saveOpeningReason(
        position: TradingPositionDetails,
        reason: String,
        onSaved: (Boolean) -> Unit,
    ) = savePositionReason(onSaved) {
        val current = state.value.positions.orEmpty().firstOrNull {
            it.openingFill != null && (it.key == position.key || it.snapshotKey == position.snapshotKey)
        }
        val target = current ?: position
        repository.savePositionReasons(
            target.key, TradingPositionReasons(opening = reason),
            verifiedPosition = target.openingFill?.let { it.time..target.position.updatedAt },
        )
    }

    fun saveClosedPositionReason(position: TradingClosedPosition, reason: String, onSaved: (Boolean) -> Unit) =
        savePositionReason(onSaved) { repository.saveClosedPositionReason(position, reason) }

    private fun savePositionReason(onSaved: (Boolean) -> Unit, write: suspend () -> Unit) {
        viewModelScope.launch {
            onSaved(positionReasonWrites.withLock { save(write) })
        }
    }

    suspend fun setPositionAlert(key: TradingPositionKey, choice: PositionAlertChoice, stopLoss: String) =
        viewModelScope.async {
            val current = state.value
            val position = current.positions.orEmpty().firstOrNull { it.key == key || it.snapshotKey == key }
                ?: throw ProbeAlertException("仓位已变化，请重新打开仓位计划")
            priceAlerts.setPositionAlert(position, choice, stopLoss, current.markPrice)
        }.await()

    suspend fun cancelPositionAlert(requestId: String) =
        viewModelScope.async { priceAlerts.cancel(requestId) }.await()

    suspend fun saveTrend(direction: TradingTrendDirection, bullishReason: String, bearishReason: String): Boolean =
        save { repository.saveTrend(direction, bullishReason, bearishReason) }

    suspend fun saveNote(text: String): Boolean = save {
        val saved = repository.saveNote(text)
        update { it.copy(note = saved) }
    }

    suspend fun saveReason(fill: TradingFill, reason: String): Boolean =
        save { repository.saveReason(fill, reason) }

    suspend fun clearTradingHistory(): Boolean = positionReasonWrites.withLock {
        save {
            repository.clearTradingHistory()
            historyLimit.value = POSITION_HISTORY_PAGE
            update {
                it.copy(
                    fills = emptyList(), closedPositions = emptyList(), historySummary = null,
                    hasMoreClosedPositions = false, positionPlans = emptyMap(),
                )
            }
        }
    }

    fun addLine(contract: TradingContract, tool: DrawingTool, points: List<TradingPoint>) {
        viewModelScope.launch { save { repository.addLine(contract, tool, points) } }
    }

    fun moveLine(contract: TradingContract, move: TradingLineMove, onSaved: (Boolean) -> Unit) {
        viewModelScope.launch { onSaved(save { repository.moveLine(contract, move) }) }
    }

    suspend fun deleteLine(contract: TradingContract, id: String): Boolean = save { repository.deleteLine(contract, id) }

    private suspend fun save(write: suspend () -> Unit): Boolean = try {
        write()
        true
    } catch (error: Exception) {
        val problem = error.tradingProblem()
        update { it.copy(notice = problem.message) }
        false
    }

    fun dismissNotice() = update { it.copy(notice = null) }

    private fun showsMarket(contract: TradingContract, interval: TradingInterval): Boolean =
        visible && state.value.contract == contract && state.value.interval == interval

    private fun updateContract(contract: TradingContract, transform: (TradingState) -> TradingState) =
        update { if (visible && it.contract == contract) transform(it) else it }

    private fun update(transform: (TradingState) -> TradingState) = mutable.update(transform)
}
