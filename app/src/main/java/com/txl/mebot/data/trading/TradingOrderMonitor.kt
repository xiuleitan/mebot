package com.txl.mebot.data.trading

import androidx.room.withTransaction
import com.txl.mebot.data.local.MebotDatabase
import com.txl.mebot.data.local.TradingFillSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val FillAlertOrderTypes = setOf("LIMIT", "TAKE_PROFIT", "TAKE_PROFIT_MARKET")

internal class TradingOrderMonitor(
    private val database: MebotDatabase,
    private val repository: TradingRepository,
    private val report: suspend (String, TradingOrderFill) -> Unit,
) {
    private val dao get() = database.trading()
    private val sync = Mutex()

    suspend fun listen(scope: String) {
        var retryMillis = 2_000L
        while (currentCoroutineContext().isActive) {
            val problem = try {
                val (_, account) = repository.orderAccount(scope) ?: return
                monitoringCheckpoint(scope, account.serverTime)
                coroutineScope {
                    account.orderExecutions(repository::requestProfitProtectionRefresh).collect { execution ->
                        retryMillis = 2_000L
                        val fill = execution.fill
                        launch { syncCloseHistory(scope, fill.symbol, fill.filledAt) }
                        exchangeResult { pendingFills(account, fill.symbol, listOf(execution)) }
                            .getOrNull().orEmpty().forEach { report(scope, it) }
                    }
                }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error.tradingProblem()
            }
            delay(if (problem == TradingProblem.RATE_LIMIT) 60_000L else retryMillis)
            retryMillis = (retryMillis * 2).coerceAtMost(60_000L)
        }
    }

    suspend fun reconcile(): Boolean = sync.withLock {
        val (scope, account) = repository.orderAccount() ?: return@withLock true
        coroutineScope {
            val closeHistory = async {
                try { reconcileAccountCloseHistory(account, scope) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { false }
            }
            val notices = reconcileNotices(account, scope)
            closeHistory.await() && notices
        }
    }

    private suspend fun reconcileAccountCloseHistory(account: BinanceTradingApi.Account, scope: String): Boolean {
        val historyStart = dao.tradingHistoryStart()
        val checkpointScope = "account-close-history:$scope"
        val through = account.serverTime
        val floor = maxOf(oldestTradeTime(through), historyStart ?: 0L)
        val weekStart = maxOf(floor, tradingWeek(through).first)
        // Older cursors may have started after one symbol's last close, skipping other trades earlier that week.
        val checkpoint = dao.fillSync(checkpointScope, "")?.takeIf {
            it.fromTime <= weekStart && it.throughTime <= through
        }
        val resumeAt = checkpoint?.throughTime?.minus(60_000L)
            ?: (dao.lastAccountClose(scope) ?: 0L).coerceAtMost(weekStart)
        val from = maxOf(floor, resumeAt)
        if (from > through) return true
        val symbols = account.tradedSymbols(from, through)
        var complete = true
        for (symbol in symbols) {
            if (!syncCloseHistory(scope, symbol, through)) complete = false
        }
        if (!complete) return false
        return database.withTransaction {
            val connection = dao.connection()
            if (connection?.scope != scope || connection.ciphertext == null || dao.tradingHistoryStart() != historyStart) {
                return@withTransaction false
            }
            val coverageStart = minOf(checkpoint?.fromTime ?: from, from)
            dao.saveFillSync(TradingFillSync(checkpointScope, "", coverageStart, through, historyPending = false))
            true
        }
    }

    private suspend fun syncCloseHistory(scope: String, symbol: String, through: Long): Boolean = try {
        repository.syncCloseHistory(scope, symbol, through)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private suspend fun reconcileNotices(account: BinanceTradingApi.Account, scope: String): Boolean {
        val checkpoint = monitoringCheckpoint(scope, account.serverTime)
        val start = checkpoint.fromTime
        if (account.serverTime <= start) return true
        val activityFrom = maxOf(start, checkpoint.throughTime - 60_000L, oldestTradeTime(account.serverTime))
        val activity = exchangeResult { account.tradedSymbols(activityFrom, account.serverTime) }
        val symbols = reconciliationSymbols(account, scope) + activity.getOrNull().orEmpty()
        var complete = true
        for (symbol in symbols) {
            val result = exchangeResult { reconcileSymbol(account, scope, symbol, start) }
            val problem = (result.exceptionOrNull() as? TradingException)?.problem
            if (problem == TradingProblem.ACCESS || problem == TradingProblem.RATE_LIMIT || problem == TradingProblem.NETWORK) {
                result.getOrThrow()
            }
            complete = complete && result.isSuccess
        }
        if (complete && activity.isSuccess) {
            dao.saveFillSync(checkpoint.copy(throughTime = maxOf(checkpoint.throughTime, account.serverTime)))
        }
        return complete && activity.isSuccess
    }

    private suspend fun reconciliationSymbols(account: BinanceTradingApi.Account, scope: String): Set<String> = coroutineScope {
        val plain = async { exchangeResult { account.openOrders() } }
        val conditional = async { exchangeResult { account.conditionalOrders() } }
        val holdings = async {
            val positions = exchangeResult { account.positionsBySymbol() }.getOrNull().orEmpty()
            repository.syncInitialStops(account, scope, positions)
            positions.keys
        }
        buildSet {
            addAll(repository.watchedContracts.first().map { it.symbol })
            addAll(dao.syncedSymbols(monitoringScope(scope)))
            addAll(plain.await().getOrNull().orEmpty().map { it.symbol })
            addAll(conditional.await().getOrNull().orEmpty().map { it.symbol })
            addAll(holdings.await())
        }
    }

    private suspend fun reconcileSymbol(account: BinanceTradingApi.Account, scope: String, symbol: String, start: Long) {
        val checkpointScope = monitoringScope(scope)
        val covered = dao.fillSync(checkpointScope, symbol)?.throughTime ?: start
        val floor = maxOf(start, oldestTradeTime(account.serverTime))
        var from = maxOf(floor, covered - 60_000L)
        while (from <= account.serverTime) {
            val through = minOf(account.serverTime, from + TRADE_WINDOW_MS - 1)
            val ids = mutableSetOf<Long>()
            readExecutedOrderIds(account, scope, symbol, from, through, ids)
            val executions = ids.mapNotNull { account.filledOrder(symbol, it) }
            for (fill in pendingFills(account, symbol, executions)) {
                if (fill.filledAt >= floor) report(scope, fill)
            }
            if (ids.isNotEmpty()) syncCloseHistory(scope, symbol, through)
            dao.saveFillSync(TradingFillSync(checkpointScope, symbol, start, maxOf(covered, through), historyPending = false))
            from = through + 1
        }
    }

    private suspend fun readExecutedOrderIds(
        account: BinanceTradingApi.Account, scope: String, symbol: String, from: Long, through: Long, ids: MutableSet<Long>,
    ) {
        val fills = account.fills(scope, symbol, from, through)
        if (fills.size < TRADE_PAGE) {
            for (fill in fills) ids.add(fill.orderId)
        } else {
            if (from == through) throw TradingException(TradingProblem.RESPONSE)
            val middle = from + (through - from) / 2
            readExecutedOrderIds(account, scope, symbol, from, middle, ids)
            readExecutedOrderIds(account, scope, symbol, middle + 1, through, ids)
        }
    }

    private suspend fun pendingFills(
        account: BinanceTradingApi.Account, symbol: String, executions: List<TradingOrderExecution>,
    ): List<TradingOrderFill> {
        // A triggered stop or take-profit can have a plain LIMIT or MARKET execution.
        val matchingOrderIds = executions.asSequence()
            .filter { it.orderType == "LIMIT" || it.orderType == "MARKET" }
            .map { it.fill.orderId }.toSet()
        val conditionalTypes = account.conditionalExecutionTypes(symbol, matchingOrderIds)
        return executions.mapNotNull { execution ->
            val type = conditionalTypes[execution.fill.orderId] ?: execution.orderType
            execution.fill.takeIf { type in FillAlertOrderTypes }
        }
    }

    // Keep the order scan's checkpoint independent of the chart's history and replay coverage.
    private fun monitoringScope(scope: String) = "order-notices:$scope"

    private suspend fun monitoringCheckpoint(scope: String, at: Long): TradingFillSync = database.withTransaction {
        val cursorScope = monitoringScope(scope)
        dao.fillSync(cursorScope, "") ?: TradingFillSync(cursorScope, "", at, at, historyPending = false).also {
            dao.saveFillSync(it)
        }
    }
}
