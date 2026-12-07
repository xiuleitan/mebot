package com.txl.mebot.data.trading

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.txl.mebot.MebotApplication
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class TradingOrderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        val container = (applicationContext as MebotApplication).container
        val protection = exchangeResult { container.trading.refreshProfitProtection() }
        val ordersSynced = container.tradingOrders.reconcile()
        if (ordersSynced && protection.isSuccess || runAttemptCount >= 2) Result.success() else Result.retry()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: TradingException) {
        when (error.problem) {
            TradingProblem.NETWORK, TradingProblem.RATE_LIMIT -> Result.retry()
            else -> Result.failure()
        }
    } catch (_: Exception) {
        if (runAttemptCount < 2) Result.retry() else Result.failure()
    }

    internal companion object {
        private const val PeriodicWork = "trading-order-fills"
        private const val CatchUpWork = "trading-order-fills-catch-up"
        private val Online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context, replaceCatchUp: Boolean) {
            val manager = WorkManager.getInstance(context)
            val periodic = PeriodicWorkRequestBuilder<TradingOrderWorker>(15, TimeUnit.MINUTES)
                .setInitialDelay(15, TimeUnit.MINUTES).setConstraints(Online).build()
            manager.enqueueUniquePeriodicWork(PeriodicWork, ExistingPeriodicWorkPolicy.KEEP, periodic)
            val catchUp = OneTimeWorkRequestBuilder<TradingOrderWorker>().setConstraints(Online).build()
            val policy = if (replaceCatchUp) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
            manager.enqueueUniqueWork(CatchUpWork, policy, catchUp)
        }

        fun cancel(context: Context) {
            val manager = WorkManager.getInstance(context)
            manager.cancelUniqueWork(PeriodicWork)
            manager.cancelUniqueWork(CatchUpWork)
        }
    }
}
