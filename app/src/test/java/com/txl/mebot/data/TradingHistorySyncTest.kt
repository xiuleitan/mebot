package com.txl.mebot.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.txl.mebot.data.local.MebotDatabase
import com.txl.mebot.data.local.TradingClosedPosition
import com.txl.mebot.data.local.TradingConnection
import com.txl.mebot.data.local.TradingFillSync
import com.txl.mebot.data.local.TradingPositionPlanEntity
import com.txl.mebot.data.local.TradingTrendHistoryEntity
import com.txl.mebot.data.models.AesGcmCredentialCipher
import com.txl.mebot.data.models.CredentialCipher
import com.txl.mebot.data.models.EncryptedCredential
import com.txl.mebot.data.trading.BinanceTradingApi
import com.txl.mebot.data.trading.TRADING_DAY_MS
import com.txl.mebot.data.trading.TradingAccountConfiguration
import com.txl.mebot.data.trading.TradingAccountKind
import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingCredentials
import com.txl.mebot.data.trading.TradingException
import com.txl.mebot.data.trading.TradingExitKind
import com.txl.mebot.data.trading.TradingExitLevel
import com.txl.mebot.data.trading.TradingOpenOrder
import com.txl.mebot.data.trading.TradingOrderMonitor
import com.txl.mebot.data.trading.TradingPositionDetails
import com.txl.mebot.data.trading.TradingPositionKey
import com.txl.mebot.data.trading.TradingPositionPlan
import com.txl.mebot.data.trading.TradingPositionReasons
import com.txl.mebot.data.trading.TradingProblem
import com.txl.mebot.data.trading.TradingRepository
import com.txl.mebot.data.trading.TradingStopProtection
import com.txl.mebot.data.trading.alerts.TradingAlertsRepository
import com.txl.mebot.data.trading.binanceSignature
import com.txl.mebot.data.trading.initialBinanceStopKey
import com.txl.mebot.data.trading.initialPlannedStopKey
import com.txl.mebot.data.trading.news.TradingNewsRepository
import com.txl.mebot.data.trading.news.tradingNewsDay
import com.txl.mebot.data.trading.parseOrderExecution
import com.txl.mebot.data.trading.tradingDay
import com.txl.mebot.data.trading.tradingWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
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
class TradingHistorySyncTest {
    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(MebotDatabase.FILE_NAME)
    }

    @After
    fun cleanup() {
        context.deleteDatabase(MebotDatabase.FILE_NAME)
    }

    @Test
    fun readonlyLeadAccountKeepsTheExistingAccountAndReusesStopsAlertsAndPositionHistory() = runBlocking<Unit> {
        val account = FakeAccount(Instant.parse("2026-12-03T12:00:00Z").toEpochMilli(), clockSkew = 0)
        val contract = TradingContract.BTC
        val personalKey = "PersonalFixtureKey123"
        val leadKey = "ReadonlyLeadFixtureKey123"
        val secret = "AccountFixtureSecret123"
        val oldScope = "ordinary-preexisting-account"
        val openedAt = account.now - 240_000
        val closedAt = account.now - 60_000
        val first = MebotDatabase.create(context)
        lateinit var leadScope: String
        try {
            val local = first.trading()
            val legacy = profileCipher.encrypt(JSONObject().put("key", personalKey).put("secret", secret).toString())
            local.saveConnection(TradingConnection(scope = oldScope, ciphertext = legacy.ciphertext, iv = legacy.iv))
            local.saveClosedPositions(listOf(TradingClosedPosition(
                scope = oldScope, positionSide = "BOTH", closingTradeId = 12, side = "LONG",
                firstTradeId = 11, firstTradeAt = openedAt, openingKnown = true, closedAt = closedAt,
                openingQuantity = null, closingQuantity = null, realizedPnl = "28", trendAtOpen = null,
            )))
            val repository = TradingRepository(first, profileCipher, BinanceTradingApi(account.client))
            assertEquals(TradingAccountConfiguration(TradingAccountKind.PERSONAL, setOf(TradingAccountKind.PERSONAL)),
                repository.accountConfiguration.first())
            assertEquals(closedAt, repository.lastAccountClose.first())

            account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.01").put("updateTime", openedAt))
            account.orderTradeRows = listOf(account.execution(80, openedAt, "MARKET"))
            account.plainOrders = listOf(JSONObject().put("symbol", contract.symbol).put("status", "NEW")
                .put("type", "LIMIT").put("side", "BUY").put("positionSide", "BOTH").put("price", "58000"))
            val stop = account.exitOrder("STOP_MARKET", "59000").put("closePosition", true)
                .put("algoId", 71L).put("createTime", openedAt + 1_000L)
            account.exitOrders = listOf(stop)
            account.algoHistory = listOf(stop)

            val snapshot = repository.connect(leadKey, secret, contract, TradingAccountKind.LEAD)
            leadScope = snapshot.positions.single().key.scope
            assertTrue(leadScope != oldScope)
            assertEquals(setOf(contract.symbol), snapshot.openSymbols)
            assertEquals(TradingAccountConfiguration(TradingAccountKind.LEAD, TradingAccountKind.entries.toSet()),
                repository.accountConfiguration.first())
            assertEquals(listOf(leadKey), account.regularOrderRequests.map { it.header("X-MBX-APIKEY") })
            assertEquals(listOf(leadKey), account.exitRequests.map { it.header("X-MBX-APIKEY") })
            assertNull(repository.lastAccountClose.first())

            var orders = emptyList<TradingOpenOrder>()
            var levels = emptyList<TradingExitLevel>()
            repository.syncAccount(
                contract, onPosition = {}, onPositionError = { error(it.message) },
                onPendingOrders = { orders = it }, onExitLevels = { levels = it.getOrThrow().values.flatten() },
            )
            assertEquals(setOf("LIMIT", "STOP_MARKET"), orders.map { it.type }.toSet())
            assertEquals(listOf(TradingExitLevel(TradingExitKind.STOP_LOSS, "59000")), levels)
            assertEquals(1, repository.weeklyOpeningCount(tradingWeek(account.now)).first())
            assertTrue(repository.moveStopRequired.first())

            val yesterdayEnd = tradingDay(account.now) * TRADING_DAY_MS - 1
            account.balanceSnapshots = listOf(
                account.snapshot(yesterdayEnd - TRADING_DAY_MS, "USDT", "100"),
                account.snapshot(yesterdayEnd, "USDT", "112"),
            )
            assertTrue(repository.syncDailyPerformance())
            assertEquals(leadKey, account.snapshotRequests.single().header("X-MBX-APIKEY"))
            assertEquals("12", repository.performance().first()?.profit?.toPlainString())
            assertTrue(local.performanceDays(oldScope).isEmpty())
        } finally {
            first.close()
        }

        val reopened = MebotDatabase.create(context)
        try {
            val repository = TradingRepository(reopened, profileCipher, BinanceTradingApi(account.client))
            assertEquals(TradingAccountKind.LEAD, repository.accountConfiguration.first().active)
            assertEquals(leadScope, reopened.trading().connection()?.scope)
            assertTrue(repository.moveStopRequired.first())

            account.positionRows = emptyList()
            repository.selectAccount(TradingAccountKind.PERSONAL, contract)
            assertEquals(personalKey, account.permissionRequests.last().header("X-MBX-APIKEY"))
            assertEquals(oldScope, reopened.trading().connection()?.scope)
            assertEquals(closedAt, repository.lastAccountClose.first())
            assertNull(repository.performance().first()?.profit)
            assertFalse(repository.moveStopRequired.first())

            account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.01").put("updateTime", openedAt))
            repository.selectAccount(TradingAccountKind.LEAD, contract)
            assertEquals(leadKey, account.permissionRequests.last().header("X-MBX-APIKEY"))
            assertEquals(leadScope, reopened.trading().connection()?.scope)
            assertTrue(repository.moveStopRequired.first())
            assertTrue(repository.disconnect(TradingAccountKind.LEAD))
            assertEquals(TradingAccountConfiguration(null, setOf(TradingAccountKind.PERSONAL)), repository.accountConfiguration.first())
            assertFalse(repository.moveStopRequired.first())
        } finally {
            reopened.close()
        }
    }

    @Test
    fun leadAccountActivationKeepsTheWorkingConnectionWhenPermissionOrOrderChecksFail() = runBlocking<Unit> {
        val account = FakeAccount(clockSkew = 0)
        val database = MebotDatabase.create(context)
        val personalKey = "ExistingFuturesKey123"
        val leadKey = "NewLeadFixtureKey123"
        val secret = "AccountFixtureSecret123"
        try {
            val repository = TradingRepository(database, profileCipher, BinanceTradingApi(account.client))
            val contract = TradingContract.BTC
            repository.connect(personalKey, secret, contract)
            val activeScope = checkNotNull(database.trading().connection()).scope

            suspend fun tryLead(key: String) = (runCatching {
                repository.connect(key, secret, contract, TradingAccountKind.LEAD)
            }.exceptionOrNull() as TradingException).problem

            assertEquals(TradingProblem.ACCOUNT_KEY_IN_USE, tryLead(personalKey))
            account.allowFuturesTrading = true
            assertEquals(TradingProblem.WRITE_PERMISSION, tryLead(leadKey))
            assertTrue(account.exitRequests.isEmpty())

            account.allowFuturesTrading = false
            account.exitStatus = 403
            assertEquals(TradingProblem.LEAD_READ_ACCESS, tryLead(leadKey))
            assertEquals(activeScope, database.trading().connection()?.scope)
            assertNull(database.trading().savedConnection(TradingAccountKind.LEAD.savedId))
            assertEquals(TradingAccountConfiguration(TradingAccountKind.PERSONAL, setOf(TradingAccountKind.PERSONAL)),
                repository.accountConfiguration.first())
        } finally {
            database.close()
        }
    }

    @Test
    fun replayWaitsForAStableSnapshotThenArchivesClosedRoundsOnce() = runBlocking<Unit> {
        val account = FakeAccount()
        val database = MebotDatabase.create(context)
        try {
            database.trading().saveConnection(TradingConnection(
                scope = "history-fixture", ciphertext = byteArrayOf(1), iv = byteArrayOf(2),
            ))
            database.trading().storeTrendHistory(TradingTrendHistoryEntity(
                symbol = "BTCUSDT", direction = "BULLISH", recordedAt = account.now - 1_000_000,
            ))
            database.trading().storeTrendHistory(TradingTrendHistoryEntity(
                symbol = "BTCUSDT", direction = "BEARISH", recordedAt = account.now - 100,
            ))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            suspend fun sync() = repository.syncAccount(
                TradingContract.BTC,
                onPosition = { assertTrue(it.isEmpty()) },
                onPositionError = { error(it.message) },
            )

            sync()
            assertTrue(repository.closedPositions(TradingContract.BTC, 10).first().isEmpty())
            account.now += 5_000
            sync()
            val history = repository.closedPositions(TradingContract.BTC, 10).first()
            assertEquals(listOf(4L, 2L), history.map { it.closingTradeId })
            assertEquals("BULLISH", history.last().trendAtOpen)
            assertEquals("BEARISH", history.first().trendAtOpen)
            assertEquals("0.5", history.last().realizedPnl)
            assertEquals(listOf(1L, 2L), repository.positionReview(history.last()).fills.map { it.tradeId })
            sync()
            assertEquals(history, repository.closedPositions(TradingContract.BTC, 10).first())
            assertFalse(database.trading().fillSync("history-fixture", "BTCUSDT")!!.historyPending)
        } finally {
            database.close()
        }
    }

    @Test
    fun savedReasonsFollowTheOpenPositionAndItsReviewAcrossSyncAndReopen() = runBlocking<Unit> {
        val account = FakeAccount()
        val start = account.now
        val openedAt = start - 900_000
        val scope = "journal-account"
        val contract = TradingContract.BTC
        val provisionalKey = TradingPositionKey(scope, "BOTH:LONG:snapshot:$openedAt:60000:0.01")
        val openingKey = TradingPositionKey(scope, "BOTH:LONG:fill:1")
        val draft = TradingPositionReasons("等待回踩\n顺势入场", "趋势反转就离场")
        val revised = draft.copy(opening = "回踩完成后入场")
        val database = MebotDatabase.create(context)
        try {
            database.trading().saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            repository.savePositionPlan(provisionalKey, "59000", "62000")
            repository.savePositionReasons(provisionalKey, draft)
            assertEquals(TradingPositionPlan("59000", "62000", draft), repository.positionPlans(contract).first()[provisionalKey])

            account.now = start - 500_000
            account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.01").put("updateTime", openedAt))
            var active = emptyList<TradingPositionDetails>()
            repository.syncAccount(contract, onPosition = { active = it }, onPositionError = { error(it.message) })
            assertEquals(openingKey, active.single().key)
            assertEquals(TradingPositionPlan("59000", "62000", draft), repository.positionPlans(contract).first()[openingKey])
            assertEquals("59000", repository.positionPlans(contract).first()[openingKey.initialPlannedStopKey()]?.stopLoss)

            val updatedAt = openedAt + 60_000
            val laterSnapshot = TradingPositionKey(scope, "BOTH:LONG:snapshot:$updatedAt:60000:0.01")
            val beforeResync = draft.copy(opening = "连接恢复后核对趋势")
            repository.savePositionReasons(laterSnapshot, TradingPositionReasons(opening = beforeResync.opening))
            account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.01").put("updateTime", updatedAt))
            repository.syncAccount(contract, onPosition = { active = it }, onPositionError = { error(it.message) })
            assertEquals(openingKey, active.single().key)
            val afterResync = repository.positionPlans(contract).first()
            assertEquals(beforeResync, afterResync[openingKey]?.reasons)
            assertEquals(TradingPositionReasons(), afterResync[laterSnapshot]?.reasons)

            repository.savePositionReasons(openingKey, TradingPositionReasons(opening = revised.opening), verifiedPosition = openedAt..updatedAt)
            repository.savePositionPlan(openingKey, "58,000", "62,000")
            assertEquals(TradingPositionPlan("58000", "62000", revised), repository.positionPlans(contract).first()[openingKey])
            assertEquals("59000", repository.positionPlans(contract).first()[openingKey.initialPlannedStopKey()]?.stopLoss)
            account.positionRows = emptyList()
            account.now = start + 5_000
            repository.syncAccount(contract, onPosition = { assertTrue(it.isEmpty()) }, onPositionError = { error(it.message) })
        } finally {
            database.close()
        }
        val reopened = MebotDatabase.create(context)
        try {
            val repository = TradingRepository(reopened, FixtureCipher, BinanceTradingApi(account.client))
            val history = repository.closedPositions(contract, 10).first()
            assertEquals(listOf(4L, 2L), history.map { it.closingTradeId })
            val review = repository.positionReview(history.last())
            assertEquals(revised, review.reasons)
            assertEquals(TradingPositionPlan("58000", "62000", revised), review.plan)
            assertEquals(TradingPositionReasons(), repository.positionReview(history.first()).reasons)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun aClosingReasonFollowsItsClosedPositionWhenTheOpeningFillIsFoundLater() = runBlocking<Unit> {
        val account = FakeAccount()
        val scope = "closing-journal-account"
        val contract = TradingContract.BTC
        val original = TradingPositionReasons("开单依据", "原先写的平仓计划")
        val addedClosingReason = "趋势反转，全部平仓"
        val database = MebotDatabase.create(context)
        try {
            val dao = database.trading()
            dao.saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            repository.savePositionReasons(TradingPositionKey(scope, "BOTH:LONG:fill:1"), original)
            account.now += 5_000
            repository.syncAccount(contract, onPosition = { assertTrue(it.isEmpty()) }, onPositionError = { error(it.message) })
            val completed = repository.closedPositions(contract, 10).first().last()
            val partial = completed.copy(firstTradeId = completed.closingTradeId, firstTradeAt = completed.closedAt, openingKnown = false)
            dao.saveClosedPositions(listOf(partial))
            repository.saveClosedPositionReason(partial, " $addedClosingReason ")
            assertEquals(TradingPositionReasons(closing = addedClosingReason), repository.positionReview(partial).reasons)
            dao.saveClosedPositions(listOf(completed))
        } finally {
            database.close()
        }
        val reopened = MebotDatabase.create(context)
        try {
            val repository = TradingRepository(reopened, FixtureCipher, BinanceTradingApi(account.client))
            val history = repository.closedPositions(contract, 10).first()
            val completed = history.last()
            assertEquals(original.copy(closing = addedClosingReason), repository.positionReview(completed).reasons)
            assertEquals(TradingPositionReasons(), repository.positionReview(history.first()).reasons)
            repository.saveClosedPositionReason(completed, "")
            assertEquals(original.copy(closing = ""), repository.positionReview(completed).reasons)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun theClosedRoundCanRecoverReasonsSavedBeforeTheOpeningFillWasLinked() = runBlocking<Unit> {
        val account = FakeAccount()
        val scope = "early-journal-account"
        val contract = TradingContract.BTC
        val snapshotAt = account.now - 900_000
        val database = MebotDatabase.create(context)
        try {
            database.trading().saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            val reasons = TradingPositionReasons("开盘趋势延续", "演练结束")
            repository.savePositionReasons(TradingPositionKey(scope, "BOTH:LONG:fill:1"), reasons.copy(closing = "旧平仓计划"))
            repository.savePositionReasons(TradingPositionKey(scope, "BOTH:LONG:snapshot:$snapshotAt:60000:0.01"), reasons)
            account.now += 5_000
            repository.syncAccount(contract, onPosition = { assertTrue(it.isEmpty()) }, onPositionError = { error(it.message) })
            val history = repository.closedPositions(contract, 10).first()
            assertEquals(listOf(4L, 2L), history.map { it.closingTradeId })
            assertEquals(reasons, repository.positionReview(history.last()).reasons)
            assertEquals(TradingPositionReasons(), repository.positionReview(history.first()).reasons)
        } finally {
            database.close()
        }
    }

    @Test
    fun firstSyncOfAnotherContractUsesItsOwnWindowAndArchivesItsOwnFills() = runBlocking<Unit> {
        val account = FakeAccount()
        val btc = TradingContract.BTC
        val eth = TradingContract.ETH
        val scope = "one-account"
        val database = MebotDatabase.create(context)
        try {
            val dao = database.trading()
            dao.saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            suspend fun sync(contract: TradingContract) = repository.syncAccount(
                contract, onPosition = { assertTrue(it.isEmpty()) }, onPositionError = { error(it.message) },
            )

            account.now += 5_000
            sync(btc)
            val btcCoverage = dao.fillSync(scope, btc.symbol)
            assertTrue(btcCoverage != null)
            assertNull(dao.fillSync(scope, eth.symbol))
            account.now += 30_000
            sync(eth)
            val btcClosed = repository.closedPositions(btc, 10).first().first { it.closingTradeId == 2L }
            val ethClosed = repository.closedPositions(eth, 10).first().single()
            assertEquals(btcClosed.closingTradeId, ethClosed.closingTradeId)
            assertEquals("0.5", btcClosed.realizedPnl)
            assertEquals("8", ethClosed.realizedPnl)
            assertEquals(listOf("1700", "1700"), repository.positionReview(ethClosed).fills.map { it.price })
            assertEquals(btcCoverage, dao.fillSync(scope, btc.symbol))
            val ethCoverage = dao.fillSync(scope, eth.symbol)!!
            assertTrue(ethCoverage.fromTime < btcCoverage!!.throughTime - 60_000)
            assertFalse(ethCoverage.historyPending)
        } finally {
            database.close()
        }
    }

    @Test
    fun onePositionRequestUpdatesAllHeldContractsAndClearsFullyClosedOnes() = runBlocking<Unit> {
        val account = FakeAccount()
        val database = MebotDatabase.create(context)
        try {
            database.trading().saveConnection(TradingConnection(
                scope = "watchlist-fixture", ciphertext = byteArrayOf(1), iv = byteArrayOf(2),
            ))
            val repo = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            val openSymbols = mutableListOf<Set<String>>()
            val visiblePositions = mutableListOf<List<String>>()
            suspend fun sync() {
                repo.syncAccount(
                    TradingContract.BTC,
                    onPosition = { positions -> visiblePositions += positions.map { it.position.quantity } },
                    onPositionError = { error(it.message) },
                    onOpenPositionSymbols = { openSymbols += it },
                )
            }

            val btc = account.position("BTCUSDT", "BOTH", "0.25")
            val ethLong = account.position("ETHUSDT", "LONG", "1.5")
            val ethShort = account.position("ETHUSDT", "SHORT", "-1.5")
            val unfilled = account.position("HYPEUSDT", "BOTH", "0.000")
            account.positionRows = listOf(btc, ethLong, ethShort, unfilled)
            sync()
            assertEquals(listOf("0.25"), visiblePositions.last())

            account.now += 30_000
            account.positionRows = listOf(ethShort, unfilled)
            sync()
            assertEquals(emptyList<String>(), visiblePositions.last())

            account.now += 30_000
            account.positionRows = listOf(unfilled)
            sync()
            assertEquals(listOf(setOf("BTCUSDT", "ETHUSDT"), setOf("ETHUSDT"), emptySet()), openSymbols)
            assertEquals(3, account.positionRequests)
        } finally {
            database.close()
        }
    }

    @Test
    fun dailyPerformanceSurvivesFailedTransferSyncAndReopensFromRoomWithoutRequests() = runBlocking<Unit> {
        var database = MebotDatabase.create(context)
        val account = FakeAccount()
        val last = tradingDay(account.now) * TRADING_DAY_MS - 1
        val first = last - TRADING_DAY_MS
        try {
            val repo = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            assertNull(repo.performance().first())
            assertTrue(repo.syncDailyPerformance())
            assertTrue(account.snapshotRequests.isEmpty())
            val connection = TradingConnection(scope = "first-account", ciphertext = byteArrayOf(1), iv = byteArrayOf(2))
            database.trading().saveConnection(connection)
            account.balanceSnapshots = listOf(
                account.snapshot(last, "USDT", "800.00"),
                account.snapshot(first, "USDT", "1000.00"),
                account.snapshot(first - TRADING_DAY_MS, "USDC", "400.00"),
                account.snapshot(first - 31 * TRADING_DAY_MS, "USDT", "1200.00"),
                account.snapshot(last + 2, "USDT", "9900.00"),
            )
            val transfer = account.transfer(1, first + TRADING_DAY_MS / 2, "-250.00")
            account.transferRows = listOf(transfer, transfer, account.transfer(2, first + 1, "-600.00", "USDC"))

            account.transferStatus = 503
            val failed = runCatching { repo.syncDailyPerformance() }.exceptionOrNull() as? TradingException
            assertEquals(TradingProblem.NETWORK, failed?.problem)
            assertEquals(listOf(first, last), database.trading().performanceDays(connection.scope).map { it.time })
            assertNull(repo.performance().first()?.profit)

            account.transferStatus = 200
            assertTrue(repo.syncDailyPerformance())
            val report = checkNotNull(repo.performance().first())
            assertEquals("50.00", report.profit?.toPlainString())
            assertEquals("250.00", report.withdrawn?.toPlainString())
            assertEquals(listOf(first, last), report.profitHistory.map { it.time })
            val request = account.snapshotRequests.single()
            assertEquals("api.binance.com", request.url.host)
            assertEquals("FUTURES", request.url.queryParameter("type"))
            assertEquals("30", request.url.queryParameter("limit"))
            val transferRequest = account.transferRequests.last()
            assertEquals("fapi.binance.com", transferRequest.url.host)
            assertEquals("TRANSFER", transferRequest.url.queryParameter("incomeType"))
            assertEquals((first + 1).toString(), transferRequest.url.queryParameter("startTime"))
            assertEquals(last.toString(), transferRequest.url.queryParameter("endTime"))
            for (signedRequest in listOf(request, transferRequest)) {
                assertEquals("GET", signedRequest.method)
                assertEquals("fixture-key", signedRequest.header("X-MBX-APIKEY"))
                val unsigned = checkNotNull(signedRequest.url.encodedQuery).substringBeforeLast("&signature=")
                assertEquals(binanceSignature("fixture-secret", unsigned), signedRequest.url.queryParameter("signature"))
            }
            assertTrue(repo.syncDailyPerformance())
            assertEquals(1, account.snapshotRequests.size)
            assertEquals(2, account.transferRequests.size)

            account.now += TRADING_DAY_MS
            val next = last + TRADING_DAY_MS
            account.balanceSnapshots = listOf(account.snapshot(next, "USDT", "900.00"))
            account.transferRows = listOf(account.transfer(3, next, "100.00"))
            assertTrue(repo.syncDailyPerformance())
            val updated = checkNotNull(repo.performance().first())
            assertEquals(report.profit, updated.profit)
            assertEquals(report.withdrawn, updated.withdrawn)
            assertEquals(listOf(first, last, next), updated.profitHistory.map { it.time })

            database.close()
            database = MebotDatabase.create(context)
            val offline = OkHttpClient.Builder().addInterceptor { error("Reading stored performance must not reach the network") }.build()
            val reopened = TradingRepository(database, FixtureCipher, BinanceTradingApi(offline))
            assertEquals(updated, reopened.performance().first())
            database.trading().saveConnection(connection.copy(scope = "second-account"))
            assertNull(reopened.performance().first()?.profit)
            reopened.disconnect()
            assertNull(reopened.performance().first())
        } finally {
            database.close()
        }
    }

    @Test
    fun resettingHistoryKeepsTheAccountAndSyncsOnlyRecordsAfterTheResetAcrossReopen() = runBlocking<Unit> {
        val account = FakeAccount(System.currentTimeMillis() - 60_000, clockSkew = 0)
        val contract = TradingContract.BTC
        val eth = TradingContract("ETHUSDT", "ETH", 2)
        val connection = TradingConnection(scope = "reset-account", ciphertext = byteArrayOf(1), iv = byteArrayOf(2))
        var database = MebotDatabase.create(context)
        try {
            var repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            var dao = database.trading()
            dao.saveConnection(connection)
            val oldPlan = TradingPositionPlanEntity(
                scope = "another-account", symbol = eth.symbol, positionKey = "LONG:fill:1",
                stopLoss = "55000", takeProfit = null, openingReason = "old reason",
            )
            dao.savePositionPlan(oldPlan)
            repository.saveNote("keep the trading notes")
            var positions = emptyList<TradingPositionDetails>()
            suspend fun sync(symbol: TradingContract) = repository.syncAccount(
                symbol, onPosition = { positions = it }, onPositionError = { error(it.message) },
            )

            sync(contract)
            sync(eth)
            val oldDay = tradingDay(account.now) * TRADING_DAY_MS - 1
            val oldSnapshots = listOf(account.snapshot(oldDay, "USDT", "800"))
            account.balanceSnapshots = oldSnapshots
            assertTrue(repository.syncDailyPerformance())
            assertTrue(repository.closedPositions(contract, 10).first().isNotEmpty())
            assertTrue(repository.closedPositions(eth, 10).first().isNotEmpty())
            assertTrue(dao.performanceDays(connection.scope).isNotEmpty())

            repository.clearTradingHistory()
            val start = checkNotNull(dao.tradingHistoryStart())
            assertTrue(start > account.now)
            assertNull(dao.fillSync(connection.scope, contract.symbol))
            assertNull(dao.fillSync(connection.scope, eth.symbol))
            assertNull(dao.positionPlan(oldPlan.scope, oldPlan.symbol, oldPlan.positionKey))
            assertTrue(dao.performanceDays(connection.scope).isEmpty())
            assertTrue(repository.connected())
            assertEquals("keep the trading notes", repository.note.first())

            database.close()
            database = MebotDatabase.create(context)
            dao = database.trading()
            repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            assertEquals(start, dao.tradingHistoryStart())
            val newOpen = start + 1_000
            val newClose = start + 2_000
            account.now = start + 3_000
            account.addRound(newOpen, newClose)
            account.positionRows = listOf(account.position(eth.symbol, "LONG", "0.5"))
            sync(contract)
            assertEquals(listOf(newClose, newOpen), repository.fills(contract, 0).first().map { it.time })
            assertEquals(newClose, repository.closedPositions(contract, 10).first().single().closedAt)
            sync(eth)
            assertEquals("0.5", positions.single().position.quantity)
            assertNull(positions.single().openingFill)
            assertTrue(repository.fills(eth, 0).first().isEmpty())
            assertTrue(repository.closedPositions(eth, 10).first().isEmpty())

            val newDay = (tradingDay(start) + 1) * TRADING_DAY_MS - 1
            account.now = newDay + TRADING_DAY_MS
            account.balanceSnapshots = oldSnapshots + account.snapshot(newDay, "USDT", "900")
            assertTrue(repository.syncDailyPerformance())
            assertEquals(listOf(newDay), dao.performanceDays(connection.scope).map { it.time })
        } finally {
            database.close()
        }
    }

    @Test
    fun aFullTransferPageSplitsTheTimeWindowWithoutDroppingRows() = runBlocking<Unit> {
        val account = FakeAccount()
        val start = account.now - 10_000
        account.transferRows = (0L..1_000L).map { offset -> account.transfer(offset, start + offset, "-2.50") }
        val exchange = BinanceTradingApi(account.client).account(TradingCredentials("fixture-key", "fixture-secret"))
        val ledger = exchange.walletTransfers(start, start + 1_000)
        assertEquals((start..start + 1_000).toList(), ledger.map { it.time })
        assertEquals(3, account.transferRequests.size)
    }

    @Test
    fun positionExitLevelsRefreshIndependentlyOfPositionsAndUseTheSignedReadOnlyEndpoint() = runBlocking<Unit> {
        val account = FakeAccount()
        val contract = TradingContract.BTC
        account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.03"))
        account.exitOrders = listOf(
            account.exitOrder("STOP_MARKET", "58000.00").put("closePosition", true),
            account.exitOrder("TAKE_PROFIT", "62850.25").put("price", "62800").put("reduceOnly", true),
            account.exitOrder("TAKE_PROFIT_MARKET", "64000").put("reduceOnly", true),
            account.exitOrder("TAKE_PROFIT_MARKET", "64000.000").put("reduceOnly", true),
            account.exitOrder("STOP_MARKET", "57000", side = "BUY").put("reduceOnly", true),
            account.exitOrder("STOP", "55000"),
            account.exitOrder("STOP_MARKET", "51000").put("closePosition", true).put("symbol", "ETHUSDT"),
            account.exitOrder("STOP_MARKET", "56000").put("closePosition", true).put("algoStatus", "TRIGGERED"),
            account.exitOrder("TRAILING_STOP_MARKET", "0").put("reduceOnly", true),
        )
        val database = MebotDatabase.create(context)
        try {
            database.trading().saveConnection(TradingConnection(
                scope = "fixture-account", ciphertext = byteArrayOf(1), iv = byteArrayOf(2),
            ))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            var positions = emptyList<TradingPositionDetails>()
            var levels: Result<Map<TradingPositionKey, List<TradingExitLevel>>>? = null
            suspend fun sync() = repository.syncAccount(
                contract,
                onPosition = { positions = it },
                onPositionError = { error(it.message) },
                onExitLevels = { levels = it },
            )

            sync()
            val key = positions.single().snapshotKey
            assertEquals("fixture-account", key.scope)
            assertEquals(mapOf(key to listOf(
                TradingExitLevel(TradingExitKind.STOP_LOSS, "58000"),
                TradingExitLevel(TradingExitKind.TAKE_PROFIT, "62850.25"),
                TradingExitLevel(TradingExitKind.TAKE_PROFIT, "64000"),
            )), checkNotNull(levels).getOrThrow())
            val request = account.exitRequests.single()
            assertEquals("GET", request.method)
            assertEquals(contract.symbol, request.url.queryParameter("symbol"))
            assertEquals("fixture-key", request.header("X-MBX-APIKEY"))
            val unsigned = checkNotNull(request.url.encodedQuery).substringBeforeLast("&signature=")
            assertEquals(binanceSignature("fixture-secret", unsigned), request.url.queryParameter("signature"))

            account.exitStatus = 503
            sync()
            assertEquals(key, positions.single().snapshotKey)
            assertEquals(TradingProblem.NETWORK, (checkNotNull(levels).exceptionOrNull() as TradingException).problem)

            account.exitStatus = 200
            account.exitOrders = emptyList()
            sync()
            assertTrue(checkNotNull(levels).getOrThrow().isEmpty())

            account.positionRows = emptyList()
            sync()
            assertTrue(positions.isEmpty())
            assertTrue(checkNotNull(levels).getOrThrow().isEmpty())
            assertEquals(3, account.exitRequests.size)
        } finally {
            database.close()
        }
    }

    @Test
    fun initialBinanceStopIsRecoveredFromHistoryAndStaysWithItsOpeningTrade() = runBlocking<Unit> {
        val account = FakeAccount(clockSkew = 0)
        val contract = TradingContract.BTC
        val scope = "initial-stop-account"
        val openedAt = account.now - 240_000L
        account.orderTradeRows = listOf(account.execution(10, openedAt, "MARKET"))
        account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.01").put("updateTime", openedAt))

        fun stop(id: Long, time: Long, price: String, status: String = "CANCELED") =
            account.exitOrder("STOP_MARKET", price).put("closePosition", true)
                .put("algoId", id).put("createTime", time).put("algoStatus", status)

        val breakeven = stop(7, openedAt + 7_000L, "60000", "NEW")
        account.exitOrders = listOf(breakeven)
        account.algoHistory = listOf(
            breakeven,
            stop(6, openedAt + 6_000L, "57000"),
            stop(5, openedAt + 5_000L, "59000"),
            stop(4, openedAt + 4_000L, "61000").put("side", "BUY"),
            stop(3, openedAt + 3_000L, "58000").put("positionSide", "LONG"),
            stop(2, openedAt + 2_000L, "55000", "REJECTED"),
            stop(1, openedAt - 1L, "56000"),
        )

        val first = MebotDatabase.create(context)
        val firstKey = TradingPositionKey(scope, "BOTH:LONG:fill:10")
        try {
            first.trading().saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val repository = TradingRepository(first, FixtureCipher, BinanceTradingApi(account.client))
            var liveStops: List<TradingExitLevel> = emptyList()
            var active: List<TradingPositionDetails> = emptyList()
            repository.syncAccount(
                contract, onPosition = { active = it },
                onPositionError = { error(it.message) },
                onExitLevels = { result -> liveStops = result.getOrThrow().values.flatten() },
            )
            assertEquals(firstKey, active.single().key)
            assertEquals(listOf(TradingExitLevel(TradingExitKind.STOP_LOSS, "60000")), liveStops)
            assertEquals("59000", repository.positionPlans(contract).first()[firstKey.initialBinanceStopKey()]?.stopLoss)
            val moveStopAlert = first.tradingAlerts().observeOpenRules(contract.symbol).first().single()
            assertEquals("60800", moveStopAlert.threshold)
            assertEquals("triggered", moveStopAlert.status)
            assertTrue(repository.moveStopRequired.first())
            val request = account.algoHistoryRequests.single()
            assertEquals("GET", request.method)
            assertEquals(openedAt.toString(), request.url.queryParameter("startTime"))
            assertEquals("fixture-key", request.header("X-MBX-APIKEY"))
        } finally {
            first.close()
        }

        val reopened = MebotDatabase.create(context)
        try {
            val repository = TradingRepository(reopened, FixtureCipher, BinanceTradingApi(account.client))
            val addedAt = account.now - 1_000L
            account.orderTradeRows = account.orderTradeRows.orEmpty() + account.execution(11, addedAt, "MARKET")
            account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.02").put("updateTime", addedAt))
            account.algoHistory = listOf(breakeven)
            account.exitOrders = listOf(stop(8, addedAt, "59990", "NEW"))
            repository.syncAccount(
                contract, onPosition = { assertEquals(firstKey, it.single().key) }, onPositionError = { error(it.message) },
                onStopProtection = {},
            )
            assertEquals("59000", repository.positionPlans(contract).first()[firstKey.initialBinanceStopKey()]?.stopLoss)
            assertEquals(1, account.algoHistoryRequests.size)
            assertFalse(repository.moveStopRequired.first())

            account.now += 60_000L
            val reopenedAt = account.now - 10_000L
            account.orderTradeRows = account.orderTradeRows.orEmpty() + listOf(
                account.execution(12, reopenedAt - 1_000L, "MARKET").put("side", "SELL").put("qty", "0.02"),
                account.execution(13, reopenedAt, "MARKET"),
            )
            account.positionRows = listOf(account.position(contract.symbol, "BOTH", "0.01").put("updateTime", reopenedAt))
            account.algoHistory = listOf(breakeven, stop(9, reopenedAt + 1_000L, "58500", "NEW"))
            val newKey = TradingPositionKey(scope, "BOTH:LONG:fill:13")
            repository.syncAccount(contract, onPosition = { assertEquals(newKey, it.single().key) }, onPositionError = { error(it.message) })
            val plans = repository.positionPlans(contract).first()
            assertEquals("58500", plans[newKey.initialBinanceStopKey()]?.stopLoss)
            assertEquals("59000", plans[firstKey.initialBinanceStopKey()]?.stopLoss)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun hedgeModeExitLevelsUseTheClosingSideEvenWithoutReduceOnly() = runBlocking<Unit> {
        val account = FakeAccount()
        val contract = TradingContract.BTC
        account.positionRows = listOf(
            account.position(contract.symbol, "LONG", "0.03"), account.position(contract.symbol, "SHORT", "-0.02"),
        )
        account.exitOrders = listOf(
            account.exitOrder("STOP_MARKET", "58000", side = "SELL", positionSide = "LONG").put("closePosition", true),
            account.exitOrder("TAKE_PROFIT", "57000", side = "BUY", positionSide = "SHORT"),
            account.exitOrder("STOP", "63000", side = "BUY", positionSide = "LONG"),
            account.exitOrder("TAKE_PROFIT_MARKET", "55000", side = "SELL", positionSide = "SHORT"),
        )
        val exchange = BinanceTradingApi(account.client).account(TradingCredentials("fixture-key", "fixture-secret"))
        val levels = exchange.exitLevels(contract.symbol, exchange.positionsBySymbol().getValue(contract.symbol))
        assertEquals(mapOf(
            "LONG" to listOf(TradingExitLevel(TradingExitKind.STOP_LOSS, "58000")),
            "SHORT" to listOf(TradingExitLevel(TradingExitKind.TAKE_PROFIT, "57000")),
        ), levels.mapKeys { it.key.side })
    }

    @Test
    fun stopProtectionChecksOtherSymbolsAndBothHedgeSidesAndRecoversAfterUnverifiableOrders() = runBlocking<Unit> {
        val account = FakeAccount()
        val database = MebotDatabase.create(context)
        try {
            database.trading().saveConnection(TradingConnection(
                scope = "stop-fixture", ciphertext = byteArrayOf(1), iv = byteArrayOf(2),
            ))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            val status = mutableListOf<TradingStopProtection>()
            suspend fun sync() = repository.syncAccount(
                TradingContract.BTC, onPosition = {}, onPositionError = { error(it.message) },
                onStopProtection = { status += it },
            )
            account.positionRows = listOf(
                account.position("ETHUSDT", "LONG", "0.5"), account.position("ETHUSDT", "SHORT", "-0.25"),
            )
            account.exitOrders = listOf(
                account.exitOrder("STOP_MARKET", "58000", "SELL", "LONG").put("symbol", "ETHUSDT"),
                account.exitOrder("TAKE_PROFIT_MARKET", "55000", "BUY", "SHORT").put("symbol", "ETHUSDT"),
            )
            sync()

            account.exitStatus = 503
            sync()

            account.exitStatus = 200
            account.exitOrders += account.exitOrder("STOP_MARKET", "63000", "BUY", "SHORT").put("symbol", "ETHUSDT")
            sync()

            account.positionRows = emptyList()
            sync()
            assertEquals(listOf(
                TradingStopProtection.MISSING_STOP, TradingStopProtection.UNVERIFIED,
                TradingStopProtection.CLEAR, TradingStopProtection.CLEAR,
            ), status)
            assertEquals(List(3) { "ETHUSDT" }, account.exitRequests.map { it.url.queryParameter("symbol") })
        } finally {
            database.close()
        }
    }

    @Test
    fun pendingOrderSyncReadsBothOrderListsForTheChartEvenWithoutAPosition() = runBlocking<Unit> {
        val account = FakeAccount()
        val database = MebotDatabase.create(context)
        try {
            database.trading().saveConnection(TradingConnection(
                scope = "open-orders", ciphertext = byteArrayOf(1), iv = byteArrayOf(2),
            ))
            account.plainOrders = listOf(
                JSONObject().put("symbol", "BTCUSDT").put("type", "LIMIT").put("status", "PARTIALLY_FILLED")
                    .put("side", "BUY").put("positionSide", "BOTH").put("price", "59200.00"),
            )
            account.exitOrders = listOf(account.exitOrder("STOP_MARKET", "58000.00").put("closePosition", true))
            val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            var orders = emptyList<TradingOpenOrder>()
            repository.syncAccount(
                TradingContract.BTC, onPosition = { assertTrue(it.isEmpty()) }, onPositionError = { error(it.message) },
                onPendingOrders = { orders = it },
            )
            assertEquals(listOf("59200", "58000"), orders.map { it.price })
            assertEquals(listOf(null, TradingExitKind.STOP_LOSS), orders.map { it.exitKind })
            assertEquals("BTCUSDT", account.exitRequests.single().url.queryParameter("symbol"))
        } finally {
            database.close()
        }
    }

    @Test
    fun theAccountCloseAdvancesForAnotherSymbolWithoutOpeningItsChart() = runBlocking<Unit> {
        val account = FakeAccount(now = System.currentTimeMillis(), clockSkew = 0)
        val btcClose = account.now - 120_000L
        val otherClose = account.now - 30_000L
        val other = "UNLISTEDUSDT"
        account.orderTradeRows = listOf(
            account.execution(10, btcClose - 100_000L, "LIMIT"),
            account.execution(11, btcClose, "MARKET").put("side", "SELL"),
            account.execution(20, otherClose - 10_000L, "LIMIT", symbol = other),
            account.execution(21, otherClose, "STOP_MARKET", symbol = other).put("side", "SELL"),
        )
        account.transferRows = listOf(account.transfer(99, otherClose, "-0.1")
            .put("symbol", other).put("tradeId", "21").put("incomeType", "COMMISSION"))

        val database = MebotDatabase.create(context)
        try {
            val dao = database.trading()
            val connection = TradingConnection(scope = "first-account", ciphertext = byteArrayOf(1), iv = byteArrayOf(2))
            dao.saveConnection(connection)
            val repo = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            assertNull(repo.lastAccountClose.first())
            repo.syncAccount(TradingContract.BTC, onPosition = {}, onPositionError = { error(it.message) })
            assertEquals(btcClose, repo.lastAccountClose.first())
            val btc = repo.closedPositions(TradingContract.BTC, 10).first().single()
            dao.saveClosedPositions(listOf(btc.copy(scope = "second-account", closedAt = account.now - 1L)))
            assertEquals(btcClose, repo.lastAccountClose.first())

            val monitor = TradingOrderMonitor(database, repo) { _, _ -> error("History catch-up does not ring old fills") }
            assertTrue(monitor.reconcile())
            assertEquals(otherClose, repo.lastAccountClose.first())
            assertEquals(btcClose, repo.closedPositions(TradingContract.BTC, 10).first().single().closedAt)

            dao.saveConnection(connection.copy(scope = "second-account"))
            assertEquals(account.now - 1L, repo.lastAccountClose.first())
            dao.saveConnection(connection)
            repo.clearTradingHistory()
            account.now = checkNotNull(dao.tradingHistoryStart()) + 1_000L
            assertTrue(monitor.reconcile())
            assertNull(repo.lastAccountClose.first())
        } finally {
            database.close()
        }
    }

    @Test
    fun weeklyOpeningsCountAllSymbolsAndUseTheFirstFillOfEachPosition() = runBlocking<Unit> {
        val monday = LocalDate.of(2026, 12, 7).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val week = tradingWeek(monday)
        val account = FakeAccount(now = monday + 3_600_000L, clockSkew = 0)
        val held = "OTHERUSDT"
        val early = "EARLYUSDT"
        val prior = "PRIORUSDT"
        val earlyClose = monday + 90_000L
        val otherClose = monday + 180_000L
        val reversal = monday + 600_000L
        val heldOpen = monday + 500_000L
        account.orderTradeRows = listOf(
            account.execution(1, monday - 60_000L, "MARKET", symbol = prior),
            account.execution(2, monday + 60_000L, "MARKET", symbol = prior).put("side", "SELL"),
            account.execution(3, monday + 30_000L, "MARKET", symbol = early),
            account.execution(4, earlyClose, "MARKET", symbol = early).put("side", "SELL"),
            account.execution(20, monday, "LIMIT"),
            account.execution(21, monday + 30_000L, "LIMIT").put("orderId", 20L),
            account.execution(22, monday + 90_000L, "MARKET").put("side", "SELL").put("qty", "0.005"),
            account.execution(23, otherClose, "MARKET").put("side", "SELL").put("qty", "0.015"),
            account.execution(24, monday + 300_000L, "MARKET"),
            account.execution(25, reversal, "MARKET").put("side", "SELL").put("qty", "0.02"),
            account.execution(20, heldOpen, "MARKET", symbol = held),
        )
        account.positionRows = listOf(
            account.position("BTCUSDT", "BOTH", "-0.01").put("updateTime", reversal),
            account.position(held, "BOTH", "0.01").put("updateTime", heldOpen),
        )
        account.transferRows = listOf(
            account.transfer(100, earlyClose, "-0.1").put("symbol", early).put("tradeId", "4"),
            account.transfer(101, monday + 60_000L, "-0.1").put("symbol", prior).put("tradeId", "2"),
        ).onEach { it.put("incomeType", "COMMISSION") }

        val database = MebotDatabase.create(context)
        try {
            val dao = database.trading()
            val scope = "weekly-account"
            val connection = TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2))
            val repo = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
            suspend fun sync() = repo.syncAccount(TradingContract.BTC, onPosition = {}, onPositionError = { error(it.message) })

            assertNull(repo.weeklyOpeningCount(week).first())
            dao.saveConnection(connection)
            sync()
            assertEquals(4, repo.weeklyOpeningCount(week).first())

            // A previous version's cursor started after an earlier trade on another symbol.
            dao.saveFillSync(TradingFillSync("account-close-history:$scope", "", otherClose, reversal, false))
            val monitor = TradingOrderMonitor(database, repo) { _, _ -> error("History catch-up does not ring old fills") }
            assertTrue(monitor.reconcile())
            assertEquals(5, repo.weeklyOpeningCount(week).first())

            account.now += 120_000L
            account.orderTradeRows = account.orderTradeRows.orEmpty() + account.execution(26, account.now - 1L, "MARKET")
            account.positionRows = account.positionRows.filterNot { it.getString("symbol") == "BTCUSDT" }
            sync()
            assertEquals(5, repo.weeklyOpeningCount(week).first())
            assertEquals(0, repo.weeklyOpeningCount(tradingWeek(week.last + 1)).first())

            account.now += 120_000L
            val heldClose = account.now - 1L
            account.orderTradeRows = account.orderTradeRows.orEmpty() +
                account.execution(27, heldClose, "MARKET", symbol = held).put("side", "SELL")
            account.positionRows = emptyList()
            sync()
            assertEquals(5, repo.weeklyOpeningCount(week).first())
            assertTrue(repo.syncCloseHistory(scope, held, heldClose))
            assertEquals(5, repo.weeklyOpeningCount(week).first())

            dao.saveConnection(connection.copy(scope = "different-account"))
            assertEquals(0, repo.weeklyOpeningCount(week).first())
            dao.saveConnection(connection)
            assertEquals(5, repo.weeklyOpeningCount(week).first())
            repo.clearTradingHistory()
            assertEquals(0, repo.weeklyOpeningCount(week).first())
        } finally {
            database.close()
        }
    }

    @Test
    fun orderCatchUpRecordsOnlyLimitAndTakeProfitFillsOnceInPriceAlertNews() = runBlocking<Unit> {
        val account = FakeAccount(clockSkew = 0)
        val startsAt = account.now
        var database = MebotDatabase.create(context)
        try {
            val scope = "order-account"
            database.trading().saveConnection(TradingConnection(scope = scope, ciphertext = byteArrayOf(1), iv = byteArrayOf(2)))
            val titles = mutableListOf<String>()
            fun monitor(): TradingOrderMonitor {
                val repository = TradingRepository(database, FixtureCipher, BinanceTradingApi(account.client))
                val alerts = TradingAlertsRepository(database, FixtureCipher, "com.txl.mebot",
                    client = { error("Order notices do not call the FCM provider") }, now = { account.now })
                return TradingOrderMonitor(database, repository) { source, fill ->
                    alerts.claimOrderFill(source, fill)?.let { titles += it.title }
                }
            }
            account.orderTradeRows = listOf(account.execution(20, startsAt - 1, "LIMIT"))
            assertTrue(monitor().reconcile())
            assertTrue(titles.isEmpty())

            account.now += 2_000
            account.orderTradeRows = checkNotNull(account.orderTradeRows) + listOf(
                account.execution(21, startsAt + 10, "LIMIT"),
                account.execution(22, startsAt + 20, "MARKET"),
                account.execution(23, startsAt + 30, "MARKET"),
                account.execution(24, startsAt + 40, "LIMIT", "PARTIALLY_FILLED"),
                account.execution(25, startsAt + 50, "MARKET"),
                account.execution(21, startsAt + 60, "LIMIT", symbol = "UNLISTEDUSDT"),
                account.execution(26, startsAt + 70, "LIMIT"),
                account.execution(27, startsAt + 80, "STOP_MARKET"),
                account.execution(28, startsAt + 90, "TRAILING_STOP_MARKET"),
                account.execution(29, startsAt + 100, "TAKE_PROFIT"),
                account.execution(30, startsAt + 110, "LIMIT"),
            )
            account.transferRows = listOf(account.transfer(99, startsAt + 60, "-0.1")
                .put("symbol", "UNLISTEDUSDT").put("tradeId", "21").put("incomeType", "COMMISSION"))
            account.algoHistory = listOf(
                account.exitOrder("STOP_MARKET", "59000").put("actualOrderId", "22"),
                account.exitOrder("TAKE_PROFIT_MARKET", "61000").put("actualOrderId", "25"),
                account.exitOrder("STOP", "59000").put("actualOrderId", "26"),
                account.exitOrder("TAKE_PROFIT", "61000").put("actualOrderId", "30"),
            )
            assertTrue(monitor().reconcile())
            assertEquals(List(4) { "BTC 挂单已成交" } + "UNLISTED 挂单已成交", titles)

            database.close()
            database = MebotDatabase.create(context)
            assertTrue(monitor().reconcile())
            assertEquals(5, titles.size)
            val news = TradingNewsRepository(database) { null }
            val day = tradingNewsDay(account.now)
            val stories = news.history(day).first()
            assertEquals(listOf(30L, 29L, 21L, 25L, 21L), stories.map { it.id.substringAfterLast(':').toLong() })
            assertEquals(listOf("BTCUSDT", "BTCUSDT", "UNLISTEDUSDT", "BTCUSDT", "BTCUSDT"), stories.map { it.alertSymbol })
            assertTrue(stories.all { it.unread })
            assertEquals(5, news.markOpened(day).size)
            assertFalse(news.hasUnread(day).first())
        } finally {
            database.close()
        }
    }

    @Test
    fun liveOrderUpdateRequiresAnActualFullTrade() {
        val order = JSONObject().put("s", "BTCUSDT").put("x", "TRADE").put("X", "FILLED")
            .put("z", "0.02").put("i", 58L).put("T", 1_790_000_000_000L)
            .put("ap", "60010.00").put("ot", "STOP_MARKET").put("o", "MARKET")
        val event = JSONObject().put("e", "ORDER_TRADE_UPDATE").put("o", order)
        val execution = checkNotNull(parseOrderExecution(event.toString()))
        assertEquals(58L, execution.fill.orderId)
        assertEquals("60010", execution.fill.price)
        assertEquals("STOP_MARKET", execution.orderType)
        assertNull(parseOrderExecution(event.put("o", order.put("X", "PARTIALLY_FILLED")).toString()))
        assertNull(parseOrderExecution(event.put("o", order.put("X", "FILLED").put("x", "CANCELED")).toString()))
        assertNull(parseOrderExecution(event.put("o", order.put("x", "TRADE").put("z", "0")).toString()))
    }

    private class FakeAccount(var now: Long = 1_790_000_000_000L, private val clockSkew: Long = 1_000L) {
        var positionRows = emptyList<JSONObject>()
        var exitOrders = emptyList<JSONObject>()
        var plainOrders = emptyList<JSONObject>()
        var algoHistory = emptyList<JSONObject>()
        var orderTradeRows: List<JSONObject>? = null
        private val orderDetails = mutableMapOf<Pair<String, Long>, JSONObject>()
        var exitStatus = 200
        var allowFuturesTrading = false
        var balanceSnapshots = emptyList<JSONObject>()
        var transferRows = emptyList<JSONObject>()
        var transferStatus = 200
        val snapshotRequests = CopyOnWriteArrayList<Request>()
        val transferRequests = CopyOnWriteArrayList<Request>()
        val exitRequests = CopyOnWriteArrayList<Request>()
        val permissionRequests = CopyOnWriteArrayList<Request>()
        val regularOrderRequests = CopyOnWriteArrayList<Request>()
        val algoHistoryRequests = CopyOnWriteArrayList<Request>()
        var positionRequests = 0
            private set
        private var clocks = 0
        private var fills = listOf(
            fill(1, now - 900_000, "BUY", "0"),
            fill(2, now - 300_000, "SELL", "0.5"),
            fill(3, now + 100, "BUY", "0"),
            fill(4, now + 200, "SELL", "-0.1"),
        )
        private val ethFills = listOf(
            fill(1, now - 900_000, "BUY", "0"),
            fill(2, now - 300_000, "SELL", "8"),
        ).map { it.put("symbol", "ETHUSDT").put("price", "1700") }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            var status = 200
            val body = when (request.url.encodedPath) {
                "/fapi/v1/time" -> JSONObject().put("serverTime", now + (clocks++ % 2) * clockSkew).toString()
                "/sapi/v1/account/apiRestrictions" -> {
                    permissionRequests += request
                    JSONObject().put("enableReading", true).put("enableFutures", allowFuturesTrading).toString()
                }
                "/sapi/v1/accountSnapshot" -> {
                    snapshotRequests += request
                    JSONObject().put("code", 200).put("snapshotVos", JSONArray(balanceSnapshots)).toString()
                }
                "/fapi/v1/income" -> {
                    transferRequests += request
                    status = transferStatus
                    val start = request.url.queryParameter("startTime")!!.toLong()
                    val end = request.url.queryParameter("endTime")!!.toLong()
                    val limit = request.url.queryParameter("limit")!!.toInt()
                    JSONArray(transferRows.filter { it.getLong("time") in start..end }.take(limit)).toString()
                }
                "/fapi/v3/positionRisk" -> {
                    assertNull(request.url.queryParameter("symbol"))
                    positionRequests++
                    JSONArray(positionRows).toString()
                }
                "/fapi/v1/openAlgoOrders" -> {
                    exitRequests += request
                    status = exitStatus
                    JSONArray(exitOrders).toString()
                }
                "/fapi/v1/openOrders" -> {
                    regularOrderRequests += request
                    JSONArray(plainOrders).toString()
                }
                "/fapi/v1/allAlgoOrders" -> {
                    algoHistoryRequests += request
                    JSONArray(algoHistory).toString()
                }
                "/fapi/v1/order" -> orderDetails.getValue(
                    request.url.queryParameter("symbol")!! to request.url.queryParameter("orderId")!!.toLong(),
                ).toString()
                "/fapi/v1/userTrades" -> {
                    val start = request.url.queryParameter("startTime")!!.toLong()
                    val end = request.url.queryParameter("endTime")!!.toLong()
                    val symbol = request.url.queryParameter("symbol")
                    val rows = orderTradeRows?.filter { it.getString("symbol") == symbol } ?: when (symbol) {
                        "BTCUSDT" -> fills
                        "ETHUSDT" -> ethFills
                        else -> error("Unexpected contract")
                    }
                    JSONArray(rows.filter { it.getLong("time") in start..end }).toString()
                }
                else -> error("Unexpected request ${request.url.encodedPath}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(body.toResponseBody()).build()
        }.build()

        fun addRound(openedAt: Long, closedAt: Long) {
            fills += listOf(fill(5, openedAt, "BUY", "0"), fill(6, closedAt, "SELL", "2.5"))
        }

        fun execution(id: Long, at: Long, orderType: String, status: String = "FILLED", symbol: String = "BTCUSDT"): JSONObject {
            orderDetails[symbol to id] = JSONObject().put("symbol", symbol).put("orderId", id).put("origType", orderType)
                .put("status", status).put("executedQty", "0.01").put("avgPrice", "60000").put("updateTime", at)
            return fill(id, at, "BUY", "0").put("symbol", symbol)
        }

        private fun fill(id: Long, time: Long, side: String, pnl: String) = JSONObject()
            .put("symbol", "BTCUSDT").put("id", id).put("orderId", id).put("time", time)
            .put("side", side).put("positionSide", "BOTH").put("price", "60000")
            .put("qty", "0.01").put("realizedPnl", pnl)

        fun position(symbol: String, side: String, quantity: String) = JSONObject()
            .put("symbol", symbol).put("positionSide", side).put("positionAmt", quantity)
            .put("entryPrice", "60000").put("markPrice", "61000").put("unRealizedProfit", "250")
            .put("updateTime", now - 60_000)

        fun exitOrder(kind: String, trigger: String, side: String = "SELL", positionSide: String = "BOTH") = JSONObject()
            .put("symbol", "BTCUSDT").put("algoStatus", "NEW").put("orderType", kind)
            .put("side", side).put("positionSide", positionSide).put("triggerPrice", trigger)
            .put("closePosition", false).put("reduceOnly", false)

        fun snapshot(time: Long, asset: String, balance: String): JSONObject {
            val value = JSONObject().put("asset", asset).put("marginBalance", "800.00").put("walletBalance", balance)
            return JSONObject().put("updateTime", time)
                .put("data", JSONObject().put("assets", JSONArray().put(value)))
        }

        fun transfer(id: Long, time: Long, amount: String, asset: String = "USDT"): JSONObject = JSONObject()
            .put("tranId", id).put("time", time).put("income", amount).put("asset", asset).put("incomeType", "TRANSFER")
    }

    private val profileCipher = AesGcmCredentialCipher("test:account-profiles") {
        SecretKeySpec(ByteArray(16), "AES")
    }

    private object FixtureCipher : CredentialCipher {
        override fun encrypt(value: String): EncryptedCredential = error("Fixture credentials are already stored")
        override fun decrypt(value: EncryptedCredential): String = """{"key":"fixture-key","secret":"fixture-secret"}"""
    }
}
