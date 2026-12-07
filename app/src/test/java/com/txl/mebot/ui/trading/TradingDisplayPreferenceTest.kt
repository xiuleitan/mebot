package com.txl.mebot.ui.trading

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.txl.mebot.MebotApplication
import com.txl.mebot.data.local.TradingFill
import com.txl.mebot.data.local.TradingWatchedContract
import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingInterval
import com.txl.mebot.data.trading.TradingPosition
import com.txl.mebot.data.trading.TradingPositionDetails
import com.txl.mebot.data.trading.TradingPositionKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = MebotApplication::class)
class TradingDisplayPreferenceTest {
    @Test
    fun anAlertOpensTheSavedContractWithItsPricePrecision() = runBlocking<Unit> {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val contract = TradingContract("TQQQUSDT", "TQQQ", 2)
        application.container.database.trading().saveWatchedContracts(listOf(
            TradingWatchedContract(contract.symbol, contract.asset, contract.priceDecimals, 10L),
        ))
        val model = TradingViewModel(application)

        model.selectAlertContract(contract.symbol)

        assertEquals(contract, model.state.value.contract)
    }

    @Test
    fun previouslySavedMinuteIntervalsFallBackToOneHourAndMonthlyRestores() {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val display = application.getSharedPreferences("trading_display", Context.MODE_PRIVATE)
        for (interval in listOf("1m", "5m", "15m")) {
            assertTrue(display.edit().putString("interval", interval).commit())
            assertEquals(TradingInterval.H1, TradingViewModel(application).state.value.interval)
        }

        val model = TradingViewModel(application)
        model.selectInterval(TradingInterval.M1)
        assertEquals(TradingInterval.H1, model.state.value.interval)
        model.selectInterval(TradingInterval.MONTH1)
        assertEquals(TradingInterval.MONTH1, TradingViewModel(application).state.value.interval)
    }

    @Test
    fun watchlistColorsSeparateDefaultCategoriesAndRestoreTheUserChoice() {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val display = application.getSharedPreferences("trading_display", Context.MODE_PRIVATE)
        val initial = TradingWatchlistColorPreferences(display)
        val names = listOf("大盘", "原油", "贵金属", "加密货币", "半导体")
        val defaults = watchlistCategoryColors(names, initial.overrides.value)
        assertEquals(names.size, defaults.values.toSet().size)

        val picked = WatchlistCategoryColor.INDIGO
        initial.setColor("原油", picked)
        val reopened = TradingWatchlistColorPreferences(display)
        assertEquals(mapOf("原油" to picked), reopened.overrides.value)
        val colors = watchlistCategoryColors(names, reopened.overrides.value)
        assertEquals(picked, colors["原油"])
        assertEquals(names.size, colors.values.toSet().size)
    }

    @Test
    fun watchlistTitleKeepsTheFullTextAndClearingItRestoresTheDefault() {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val initial = TradingViewModel(application)
        assertNull(initial.watchlistTitle.value)

        val title = "等待机会\n观察趋势\n控制仓位"
        initial.saveWatchlistTitle(title)
        val reopened = TradingViewModel(application)
        assertEquals(title, reopened.watchlistTitle.value)

        reopened.saveWatchlistTitle(" \n ")
        assertNull(reopened.watchlistTitle.value)
        assertNull(TradingViewModel(application).watchlistTitle.value)
    }

    @Test
    fun fillScopeCyclesAndRestoresTheLastChoiceAfterReopeningAndSwitchingContracts() {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val initial = TradingViewModel(application)
        assertEquals(TradingFillScope.ALL, initial.state.value.fillScope)

        initial.cycleFillScope()
        assertEquals(TradingFillScope.CURRENT, initial.state.value.fillScope)
        val reopened = TradingViewModel(application)
        assertEquals(TradingFillScope.CURRENT, reopened.state.value.fillScope)

        reopened.cycleFillScope()
        assertEquals(TradingFillScope.HIDDEN, reopened.state.value.fillScope)
        reopened.selectContract(TradingContract.ETH)
        reopened.selectInterval(TradingInterval.H4)
        assertEquals(TradingFillScope.HIDDEN, reopened.state.value.fillScope)
        assertEquals(TradingFillScope.HIDDEN, TradingViewModel(application).state.value.fillScope)

        reopened.cycleFillScope()
        assertEquals(TradingFillScope.ALL, reopened.state.value.fillScope)
        assertEquals(TradingFillScope.ALL, TradingViewModel(application).state.value.fillScope)
    }

    @Test
    fun fillScopeUsesTheLegacyCurrentSettingUntilAThreeModeChoiceIsSaved() {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val display = application.getSharedPreferences("trading_display", Context.MODE_PRIVATE)
        assertTrue(display.edit().putBoolean("only_current_position", true).commit())

        val model = TradingViewModel(application)
        assertEquals(TradingFillScope.CURRENT, model.state.value.fillScope)
        model.cycleFillScope()
        assertEquals(TradingFillScope.HIDDEN, TradingViewModel(application).state.value.fillScope)
    }

    @Test
    fun fillScopesShowHistoryCurrentFillsOrAnEmptyChartLayer() {
        val prior = TradingFill("scope", 1L, 1L, 100L, "SELL", "BOTH", "60000", "1", "0")
        val opening = prior.copy(tradeId = 2L, orderId = 2L, time = 200L, side = "BUY")
        val addition = opening.copy(tradeId = 3L, orderId = 3L, time = 300L)
        val key = TradingPositionKey("scope", "open")
        val position = TradingPositionDetails(
            TradingPosition("LONG", "BOTH", 300L, "2", "60000", "60100", "200"),
            key, key, openingFill = opening, trendAtOpen = null,
        )
        val fills = listOf(prior, opening, addition)
        val state = TradingState(fills = fills, positions = listOf(position))
        val current = state.copy(fillScope = TradingFillScope.CURRENT)
        assertEquals(fills, state.chartFills())
        assertEquals(listOf(opening, addition), current.chartFills())
        assertTrue(current.copy(positions = emptyList()).chartFills().isEmpty())
        assertTrue(state.copy(fillScope = TradingFillScope.HIDDEN).chartFills().isEmpty())
    }

    @Test
    fun barSpaceRestoresTheLastZoomAfterReopeningAndSwitchingWindows() {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val initial = TradingViewModel(application)
        assertEquals(6f, initial.chartBarSpace, 0f)
        initial.saveChartBarSpace(14.25f)

        val reopened = TradingViewModel(application)
        reopened.selectContract(TradingContract.ETH)
        reopened.selectInterval(TradingInterval.H4)
        assertEquals(14.25f, reopened.chartBarSpace, 0f)
        reopened.saveChartBarSpace(Float.NaN)
        reopened.saveChartBarSpace(0f)
        reopened.saveChartBarSpace(51f)
        assertEquals(14.25f, reopened.chartBarSpace, 0f)

        reopened.saveChartBarSpace(3.5f)
        assertEquals(3.5f, TradingViewModel(application).chartBarSpace, 0f)
    }
}
