package com.txl.mebot.data.trading

import android.content.Context
import androidx.work.BackoffPolicy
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

class TradingExchangeRateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val rates = (applicationContext as MebotApplication).container.tradingExchangeRates
        return if (rates.refreshIfDue()) Result.success() else Result.retry()
    }

    internal companion object {
        private val Online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            val dailyCheck = PeriodicWorkRequestBuilder<TradingExchangeRateWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(Online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            val catchUp = OneTimeWorkRequestBuilder<TradingExchangeRateWorker>()
                .setConstraints(Online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniquePeriodicWork("trading-cny-rate-check", ExistingPeriodicWorkPolicy.KEEP, dailyCheck)
            manager.enqueueUniqueWork("trading-cny-rate-catch-up", ExistingWorkPolicy.KEEP, catchUp)
        }
    }
}
