package com.txl.mebot.ui.trading

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.test.core.app.ApplicationProvider
import com.txl.mebot.MebotApplication
import com.txl.mebot.R
import com.txl.mebot.ui.MebotApp
import com.txl.mebot.data.local.TradingCandle
import com.txl.mebot.data.local.TradingClosedPosition
import com.txl.mebot.data.local.TradingFill
import com.txl.mebot.data.local.TradingPriceAlert
import com.txl.mebot.data.trading.DrawingTool
import com.txl.mebot.data.trading.MarketQuote
import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingExitKind
import com.txl.mebot.data.trading.TradingExitLevel
import com.txl.mebot.data.trading.TradingHistory
import com.txl.mebot.data.trading.TradingHistorySummary
import com.txl.mebot.data.trading.TradingInterval
import com.txl.mebot.data.trading.TradingPerformance
import com.txl.mebot.data.trading.TradingPosition
import com.txl.mebot.data.trading.TradingPositionDetails
import com.txl.mebot.data.trading.TradingPositionKey
import com.txl.mebot.data.trading.TradingPositionReasons
import com.txl.mebot.data.trading.TradingProfitPoint
import com.txl.mebot.data.trading.TradingTrend
import com.txl.mebot.data.trading.TradingStopProtection
import com.txl.mebot.data.trading.TradingTrendDirection
import com.txl.mebot.data.trading.TradingYuanRate
import com.txl.mebot.data.trading.news.TradingNewsChannel
import com.txl.mebot.data.trading.news.TradingNewsStory
import com.txl.mebot.data.trading.reviewOrders
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TradingHeaderTouchTest {
    @Test
    fun theWholeQuoteRowOpensContractsAndTheTrailingButtonReturnsHome() {
        val contract = TradingContract("INTCUSDT", "INTC", 2)
        val quote = MarketQuote(54.01, 1.68)
        var contractOpens = 0
        var homeReturns = 0
        withTradingContent(content = {
            TradingHeader(
                state = TradingState(contract = contract, quote = quote, stopProtection = TradingStopProtection.CLEAR),
                onReturnHome = { homeReturns++ },
                onOpenContracts = { contractOpens++ },
            )
        }) { activity, nodes ->
            val icon = nodes.text("I").boundsInWindow
            val symbol = nodes.text(contract.symbol).boundsInWindow
            val price = nodes.text(formatPrice(quote.lastPrice)).boundsInWindow
            val change = formatTradingChange(quote.changePercent24h)
            val changeDescription = activity.getString(R.string.trading_change_24h, change)
            val action = activity.getString(R.string.trading_choose_contract)
            val row = nodes.first { it.config.getOrNull(SemanticsActions.OnClick)?.label == action }.boundsInWindow
            val home = nodes.described(activity.getString(R.string.return_home)).boundsInWindow
            val decor = activity.window.decorView

            assertTrue(nodes.none { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(changeDescription) == true ||
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == change } == true
            })
            assertTrue(icon.right < symbol.left)
            assertEquals(icon.center.y, symbol.center.y, 1f)
            assertTrue(symbol.right < price.left)
            assertEquals(row.right - 10f * activity.resources.displayMetrics.density, price.right, 1f)
            assertTrue(row.right <= home.left)
            assertTrue(nodes.none {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(activity.getString(R.string.open_sidebar)) == true
            })
            val points = listOf(
                icon.center,
                symbol.center,
                price.center,
                Offset((symbol.right + price.left) / 2, row.center.y),
                Offset(row.right - 2f, row.top + 2f),
            )
            for ((index, point) in points.withIndex()) {
                tap(decor, point)
                assertEquals("contract tap at $point", index + 1, contractOpens)
                assertEquals(0, homeReturns)
            }

            tap(decor, home.center)
            assertEquals(points.size, contractOpens)
            assertEquals(1, homeReturns)
        }
    }

    @Test
    fun theStopLossMaskHidesThePriceFromAccessibilityUntilTheAccountIsProtected() = withScrollTestClock {
        val protection = mutableStateOf(TradingStopProtection.MISSING_STOP)
        val quote = MarketQuote(44_861.20, 1.68)
        withTradingContent(content = {
            TradingHeader(TradingState(quote = quote, stopProtection = protection.value), {}, {})
        }) { activity, nodes ->
            val price = formatPrice(quote.lastPrice)
            val warning = activity.getString(R.string.trading_stop_required_price)
            assertTrue(nodes.text(warning).boundsInWindow.width > 0)
            assertTrue(nodes.none { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == price } })

            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            protection.value = TradingStopProtection.MOVE_STOP_REQUIRED
            val moveStop = settledTradingNodes(host)
            assertEquals(TradingUp, moveStop.text(activity.getString(R.string.trading_move_stop_price)).textColor())
            assertTrue(moveStop.none { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == price } })
            protection.value = TradingStopProtection.CLEAR
            assertTrue(settledTradingNodes(host).text(price).boundsInWindow.width > 0)
        }
    }

    @Test
    fun theMissingStopNoticeFitsOneLineAcrossMostOfTheChart() {
        val chartWidth = 320.dp
        withTradingContent(content = {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                Box(Modifier.width(chartWidth)) {
                    ChartProtectionNotice(TradingStopProtection.MISSING_STOP)
                }
            }
        }) { activity, nodes ->
            val notice = nodes.text(activity.getString(R.string.trading_stop_required_chart))
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(notice.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
            val layout = layouts.single()
            assertEquals(1, layout.lineCount)
            assertTrue(!layout.hasVisualOverflow)
            val width = layout.getLineRight(0) - layout.getLineLeft(0)
            val available = chartWidth.value * activity.resources.displayMetrics.density
            assertTrue("Warning width $width within $available", width >= available * 0.82f)
        }
    }

    @Test
    @Config(application = MebotApplication::class)
    fun expiredTradingReopenReturnsHomeOnceAndAllowsManuallyOpeningTradingAgain() = withScrollTestClock {
        val expired = mutableStateOf(true)
        var handled = 0
        withTradingContent(content = {
            MebotApp(
                tradingIdleIntervalExpired = expired.value,
                onTradingIdleIntervalHandled = { handled++; expired.value = false },
            )
        }) { activity, nodes ->
            val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val trade = activity.getString(R.string.trading_title)
            val backHome = activity.getString(R.string.return_home)
            assertEquals(1, handled)

            nodes.described(trade).performClick()
            assertTrue(settledTradingNodes(content).described(backHome).boundsInWindow.width > 0)

            expired.value = true
            val home = settledTradingNodes(content)
            assertTrue(home.described(trade).boundsInWindow.width > 0)
            assertTrue(home.none { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(backHome) == true })
            assertEquals(2, handled)

            home.described(trade).performClick()
            assertTrue(settledTradingNodes(content).described(backHome).boundsInWindow.width > 0)
            assertEquals(2, handled)
        }
    }

    @Test
    @Config(application = MebotApplication::class)
    fun systemBackTogglesTradingDrawersAndTheHomeButtonReturnsHome() = withScrollTestClock {
        val application = ApplicationProvider.getApplicationContext<MebotApplication>()
        val model = TradingViewModel(application)
        val backEvents = Channel<Unit>(Channel.BUFFERED)
        var homeReturns = 0
        withTradingContent(content = {
            BackHandler { backEvents.trySend(Unit) }
            TradingDrawer(model, TradingContract.BTC, null, null, emptySet(), backEvents) { openContracts, openNews ->
                Column {
                    TradingHeader(TradingState(), onReturnHome = { homeReturns++ }, onOpenContracts = openContracts)
                    TradingNoteAndNews("", emptyList(), onOpenNews = openNews, onEdit = {})
                }
            }
        }) { activity, _ ->
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val watchlistTitle = activity.getString(R.string.trading_watchlist_title)
            val closeNews = activity.getString(R.string.close_panel)
            fun nodesAfterBack(): List<SemanticsNode> {
                activity.onBackPressedDispatcher.onBackPressed()
                return settledTradingNodes(host)
            }
            fun List<SemanticsNode>.showsText(label: String) =
                any { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true }
            fun List<SemanticsNode>.describes(label: String) =
                any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

            assertTrue(nodesAfterBack().text(watchlistTitle).boundsInWindow.width > 0)
            assertTrue(!nodesAfterBack().showsText(watchlistTitle))

            settledTradingNodes(host).text(activity.getString(R.string.trading_news)).performClick()
            assertTrue(settledTradingNodes(host).describes(closeNews))
            assertTrue(!nodesAfterBack().describes(closeNews))
            assertTrue(nodesAfterBack().showsText(watchlistTitle))
            val page = nodesAfterBack()
            assertTrue(!page.showsText(watchlistTitle))
            assertEquals(0, homeReturns)

            tap(activity.window.decorView, page.described(activity.getString(R.string.return_home)).boundsInWindow.center)
            assertEquals(1, homeReturns)
        }
    }

    @Test
    @Config(application = MebotApplication::class)
    fun aContractCanBeSelectedWhileTheDrawerSlidesOpen() = withScrollTestClock {
        val model = TradingViewModel(ApplicationProvider.getApplicationContext<MebotApplication>())
        val initial = model.state.value
        val next = TradingContract.defaults.first { it != initial.contract }
        val backEvents = Channel<Unit>(Channel.BUFFERED)
        withTradingContent(content = {
            TradingDrawer(model, initial.contract, null, null, emptySet(), backEvents) { openContracts, _ ->
                TradingHeader(initial, onReturnHome = {}, onOpenContracts = openContracts)
            }
        }) { activity, nodes ->
            val decor = activity.window.decorView
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val header = nodes.text(initial.contract.symbol).boundsInWindow.center
            val title = activity.getString(R.string.trading_watchlist_title)
            fun rowBounds(nodes: List<SemanticsNode>) =
                generateSequence(nodes.text(next.asset)) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.OnClick) != null }.boundsInWindow
            fun assertClosed() {
                assertTrue(settledTradingNodes(host, frames = 60).none { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true
                })
            }

            tap(decor, header)
            val openRow = rowBounds(settledTradingNodes(host, frames = 60))
            drag(decor, Offset(openRow.right - 12f, openRow.center.y), Offset(1f, openRow.center.y))
            assertClosed()

            tap(decor, header)
            val openingRow = rowBounds(settledTradingNodes(host, frames = 8))
            assertTrue(
                "The card is visible and still sliding in",
                openingRow.width > 0f && openingRow.right < openRow.right - 1f,
            )
            tap(decor, openingRow.center)
            assertEquals(next, model.state.value.contract)
            assertClosed()
        }
    }

    @Test
    @Config(application = MebotApplication::class)
    fun theDrawerTitleCanBeEditedAndEllipsizesAfterTwoLines() = withScrollTestClock {
        val model = TradingViewModel(ApplicationProvider.getApplicationContext<MebotApplication>())
        val backEvents = Channel<Unit>(Channel.BUFFERED)
        withTradingContent(content = {
            TradingDrawer(model, TradingContract.BTC, null, null, emptySet(), backEvents) { _, _ -> }
        }) { activity, _ ->
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val title = "先等趋势明朗，再按计划处理已经出现的交易机会。".repeat(4)
            assertTrue(backEvents.trySend(Unit).isSuccess)
            settledTradingNodes(host).text(activity.getString(R.string.trading_watchlist_title)).performClick()
            settledTradingNodes(host)

            val dialog = checkNotNull(ShadowDialog.getLatestDialog())
            val editor = dialog.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
            val setTitle = settledTradingNodes(editor).firstNotNullOf {
                it.config.getOrNull(SemanticsActions.SetText)?.action
            }
            assertTrue(setTitle(AnnotatedString(title)))
            settledTradingNodes(editor).text(activity.getString(R.string.trading_watchlist_save_heading)).performClick()

            val titleNode = settledTradingNodes(host).text(title)
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(titleNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
            val layout = layouts.single()
            assertEquals(2, layout.lineCount)
            assertTrue(layout.isLineEllipsized(1))
            assertEquals(title, model.watchlistTitle.value)
        }
    }

    @Test
    fun watchlistCardShowsTheAssetPriceAndChangeOnOneLine() {
        val contract = TradingContract("1000PEPEUSDT", "1000PEPE", 7)
        val quote = MarketQuote(0.0035421, -12.35)
        val latestPrice = 0.0035482
        var selections = 0
        withTradingContent(content = {
            Box(Modifier.width(274.dp)) {
                TradingContractCard(contract, quote, active = true, hasPosition = true, price = latestPrice) { selections++ }
            }
        }) { activity, nodes ->
            val asset = nodes.text("1000PEPE").boundsInWindow
            val price = nodes.text(formatPrice(latestPrice, contract.priceDecimals)).boundsInWindow
            val change = nodes.described(
                activity.getString(R.string.trading_change_24h, formatTradingChange(quote.changePercent24h)),
            ).boundsInWindow
            assertTrue(nodes.any { node ->
                node.config.getOrNull(SemanticsProperties.StateDescription) ==
                    activity.getString(R.string.trading_watchlist_has_position)
            })
            assertTrue(nodes.none { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { "USDT" in it.text } == true
            })
            val indicator = nodes.single {
                it.config.getOrNull(SemanticsProperties.TestTag) == "watchlist_position_indicator"
            }.boundsInWindow
            assertTrue(asset.right < indicator.left)
            assertTrue(indicator.right < price.left)
            assertTrue(price.right < change.left)
            assertEquals(asset.center.y, price.center.y, 1f)
            assertEquals(price.center.y, change.center.y, 1f)
            val card = nodes.first { it.config.getOrNull(SemanticsActions.OnClick) != null }
            assertEquals(34f * activity.resources.displayMetrics.density, card.boundsInWindow.height, 1f)
            tap(activity.window.decorView, price.center)
            assertEquals(1, selections)
        }
    }

    @Test
    fun onlyPositionsHaveTheAccentBorderAndIndicator() {
        val contracts = TradingContract.defaults.take(3)
        withTradingContent(content = {
            Column(Modifier.width(300.dp)) {
                for ((index, item) in contracts.withIndex()) {
                    TradingContractCard(
                        item, null, active = index == 0, hasPosition = index == 2,
                        categoryBackground = WatchlistCategoryColor.SLATE.background,
                    ) {}
                }
            }
        }) { activity, nodes ->
            assertEquals(1, nodes.count {
                it.config.getOrNull(SemanticsProperties.TestTag) == "watchlist_position_indicator"
            })
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                fun border(asset: String): Int {
                    val card = generateSequence(nodes.text(asset)) { it.parent }
                        .first { it.config.getOrNull(SemanticsActions.OnClick) != null }.boundsInWindow
                    val inset = 0.5f * activity.resources.displayMetrics.density
                    return bitmap.getPixel((card.left + inset).toInt(), card.center.y.toInt())
                }
                assertEquals(TradingColors.outlineVariant.toArgb(), border(contracts[0].asset))
                assertEquals(border(contracts[1].asset), border(contracts[0].asset))
                assertEquals(0xFFFFC45C.toInt(), border(contracts[2].asset))
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun watchlistIconsUseInitialsForBuiltInAndAddedContracts() {
        val contracts = TradingContract.defaults + listOf(
            TradingContract("SOLUSDT", "SOL", 2),
            TradingContract("1000PEPEUSDT", "1000PEPE", 7),
            TradingContract("币安人生USDT", "币安人生", 4),
        )
        withTradingContent(content = {
            Row {
                contracts.forEach { ContractIcon(it, customIconPath = null) }
            }
        }) { _, nodes ->
            listOf("B", "E", "H", "S", "P", "币").forEach { initial ->
                assertTrue("Visible initial $initial", nodes.text(initial).boundsInWindow.height > 0)
            }
        }
    }

    @Test
    fun theWatchlistMovesAfterALongPressAndCommitsOnlyOnRelease() {
        val starting = TradingContract.defaults
        val order = mutableStateOf(starting)
        var saves = 0
        withTradingContent(content = {
            TradingWatchlistList(
                contracts = order.value,
                state = rememberLazyListState(),
                sorting = true,
                onReorder = { order.value = it; saves++ },
                modifier = Modifier.size(270.dp, 180.dp),
            ) { item, modifier ->
                TradingContractCard(item, null, active = false, modifier = modifier, selectable = false) {}
            }
        }) { activity, nodes ->
            val first = nodes.text(starting.first().asset).boundsInWindow.center
            val last = nodes.text(starting.last().asset).boundsInWindow.center
            val view = activity.window.decorView
            fun dragAndFinish(finish: Int) {
                val down = SystemClock.uptimeMillis()
                dispatchTouch(view, down, MotionEvent.ACTION_DOWN, first)
                repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
                for (step in 1..8) {
                    val point = first + (last - first) * (step / 8f)
                    dispatchTouch(view, down, MotionEvent.ACTION_MOVE, point)
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                }
                assertEquals(0, saves)
                dispatchTouch(view, down, finish, last)
            }
            dragAndFinish(MotionEvent.ACTION_CANCEL)
            assertEquals(starting, order.value)
            assertEquals(0, saves)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            dragAndFinish(MotionEvent.ACTION_UP)
            assertEquals(1, saves)
            assertEquals(starting.drop(1) + starting.first(), order.value)
        }
    }

    @Test
    fun theRailAndEveryCardUseTheCategoryColorEvenWhenSelected() {
        val contracts = TradingContract.defaults.take(3)
        val categories = mapOf(
            contracts[0].symbol to "主流", contracts[1].symbol to "主流", contracts[2].symbol to "其它",
        )
        val categoryColors = mapOf("主流" to WatchlistCategoryColor.TEAL, "其它" to WatchlistCategoryColor.PURPLE)
        withTradingContent(content = {
            TradingWatchlistList(
                contracts = contracts,
                categories = categories,
                categoryColors = categoryColors,
                state = rememberLazyListState(),
                sorting = false,
                onReorder = {},
                modifier = Modifier.size(290.dp, 160.dp),
            ) { item, modifier ->
                TradingContractCard(
                    item, null, active = item == contracts.first(), modifier = modifier,
                    hasPosition = item == contracts.first(),
                    categoryBackground = categoryColors.getValue(categories.getValue(item.symbol)).background,
                ) {}
            }
        }) { activity, nodes ->
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                val inset = 4f * activity.resources.displayMetrics.density
                for ((name, color) in categoryColors) {
                    val label = nodes.described(name).boundsInWindow
                    assertEquals(color.background.toArgb(), bitmap.getPixel((label.left + inset).toInt(), label.center.y.toInt()))
                }
                for (item in contracts) {
                    val card = generateSequence(nodes.text(item.asset)) { it.parent }
                        .first { it.config.getOrNull(SemanticsActions.OnClick) != null }.boundsInWindow
                    val color = categoryColors.getValue(categories.getValue(item.symbol))
                    assertEquals(color.background.toArgb(), bitmap.getPixel(card.center.x.toInt(), card.center.y.toInt()))
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun categoryColorPickerMarksTheCurrentColorAndAcceptsAnother() {
        var picked: WatchlistCategoryColor? = null
        withTradingContent(content = {
            TradingWatchlistColorPicker(WatchlistCategoryColor.BLUE, enabled = true) { picked = it }
        }) { activity, nodes ->
            val current = nodes.described(activity.getString(WatchlistCategoryColor.BLUE.label))
            assertEquals(true, current.config.getOrNull(SemanticsProperties.Selected))
            val other = nodes.described(activity.getString(WatchlistCategoryColor.GOLD.label))
            tap(activity.window.decorView, other.boundsInWindow.center)
            assertEquals(WatchlistCategoryColor.GOLD, picked)
        }
    }

    @Test
    fun categorizedCardsShareALeftLabelAndDragOnlyWithinTheirCategory() {
        val starting = TradingContract.defaults
        val order = mutableStateOf(starting)
        val categories = mapOf(starting[0].symbol to "主流", starting[1].symbol to "主流")
        withTradingContent(content = {
            TradingWatchlistList(
                contracts = order.value,
                categories = categories,
                state = rememberLazyListState(),
                sorting = true,
                onReorder = { order.value = it },
                modifier = Modifier.size(270.dp, 180.dp),
            ) { item, modifier ->
                TradingContractCard(item, null, active = false, modifier = modifier, selectable = false) {}
            }
        }) { activity, nodes ->
            val rail = nodes.described("主流").boundsInWindow
            val typeText = nodes.text("主\n流")
            val first = nodes.text(starting[0].asset).boundsInWindow.center
            val second = nodes.text(starting[1].asset).boundsInWindow.center
            val ungrouped = nodes.text(starting[2].asset).boundsInWindow.center
            assertTrue(rail.right < first.x && rail.top < first.y && rail.bottom > second.y)
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(typeText.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
            val typeLayout = layouts.single()
            assertEquals(2, typeLayout.lineCount)
            assertEquals(11.sp, typeLayout.layoutInput.style.fontSize)
            assertEquals(FontWeight.Bold, typeLayout.layoutInput.style.fontWeight)
            assertTrue(ungrouped.x < first.x)

            val view = activity.window.decorView
            val down = SystemClock.uptimeMillis()
            dispatchTouch(view, down, MotionEvent.ACTION_DOWN, first)
            repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
            for (step in 1..8) {
                val point = first + (ungrouped - first) * (step / 8f)
                dispatchTouch(view, down, MotionEvent.ACTION_MOVE, point)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            }
            assertEquals(starting, order.value)
            dispatchTouch(view, down, MotionEvent.ACTION_UP, ungrouped)
            assertEquals(listOf(starting[1], starting[0], starting[2]), order.value)
        }
    }

    @Test
    fun chartActionsAlignOnOneRowWithPushStatusOnTheRight() {
        var alertOpens = 0
        val contract = TradingContract("BTCUSDT", "BTC", 2)
        for ((fontScale, fillScope) in listOf(1f to TradingFillScope.CURRENT, 1.5f to TradingFillScope.ALL)) {
            val direction = if (fillScope == TradingFillScope.CURRENT) TradingTrendDirection.BEARISH else TradingTrendDirection.SIDEWAYS
            val trend = TradingTrend(direction, "", "")
            withTradingContent(content = {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    TradingChartActions(
                        contract = contract,
                        trend = Result.success(trend), fillScope = fillScope, hasActiveAlerts = true,
                        pushStatus = TradingPushStatus.UNCONFIRMED,
                        onShowTrend = {}, onCycleFillScope = {}, onShowPriceAlerts = { alertOpens++ },
                        onRetryPush = {},
                    )
                }
            }) { activity, nodes ->
                fun buttonFor(node: SemanticsNode) = generateSequence(node) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
                val trendLabel = activity.getString(
                    R.string.trading_trend_button, activity.getString(direction.label),
                )
                val trendText = nodes.text(trendLabel)
                val trendBounds = buttonFor(trendText).boundsInWindow
                assertEquals(
                    if (direction == TradingTrendDirection.BEARISH) TradingBackground else TradingColors.onSurface,
                    trendText.textColor(),
                )
                val scope = nodes.text("B/S")
                val scopeBounds = buttonFor(scope).boundsInWindow
                val styledLetters = scope.config[SemanticsProperties.Text].single().spanStyles
                assertEquals(
                    listOf(Triple(0, 1, TradingUp), Triple(2, 3, TradingDown)),
                    styledLetters.map { Triple(it.start, it.end, it.item.color) },
                )
                val alarm = buttonFor(nodes.described("价格提醒"))
                val alarmBounds = alarm.boundsInWindow
                val tradeBounds = buttonFor(nodes.text(activity.getString(R.string.trading_binance_trade))).boundsInWindow
                val pushBounds = buttonFor(nodes.text(activity.getString(R.string.trading_push_unconfirmed))).boundsInWindow
                assertEquals(trendBounds.top, scopeBounds.top, 1f)
                assertEquals(trendBounds.bottom, scopeBounds.bottom, 1f)
                assertEquals(scopeBounds.top, alarmBounds.top, 1f)
                assertEquals(scopeBounds.bottom, alarmBounds.bottom, 1f)
                assertTrue(scopeBounds.right < alarmBounds.left)
                assertEquals(alarmBounds.top, tradeBounds.top, 1f)
                assertEquals(alarmBounds.bottom, tradeBounds.bottom, 1f)
                assertTrue(alarmBounds.right < tradeBounds.left)
                assertEquals(tradeBounds.top, pushBounds.top, 1f)
                assertEquals(tradeBounds.bottom, pushBounds.bottom, 1f)
                assertTrue(tradeBounds.right < pushBounds.left)
                assertEquals(activity.window.decorView.width - 8f * activity.resources.displayMetrics.density, pushBounds.right, 1f)
                assertEquals(32f * activity.resources.displayMetrics.density, alarmBounds.width, 1f)
                assertEquals("有正在监控的价格提醒", alarm.config.getOrNull(SemanticsProperties.StateDescription))
                tap(activity.window.decorView, alarmBounds.center)
                tap(activity.window.decorView, tradeBounds.center)
                val tradeIntent = shadowOf(activity).nextStartedActivity
                assertEquals(contract.symbol, tradeIntent?.data?.getQueryParameter("symbol"))
            }
        }
        assertEquals(2, alertOpens)
    }

    @Test
    fun holdingTimeHasItsOwnRowBetweenTheActionButtonsAndTheChartPeriods() = withScrollTestClock {
        val now = System.currentTimeMillis()
        val holdingOpenedAt = mutableStateOf<Long?>(now - 62 * 60_000L - 5_000L)
        val lastClosedAt = mutableStateOf<Long?>(now - 1_628 * 60_000L - 5_000L)
        val hasPosition = mutableStateOf(true)
        val weeklyOpeningCount = mutableStateOf(8)
        var opens = 0
        withTradingContent(content = {
            Column {
                TradingChartActions(
                    contract = TradingContract.BTC,
                    trend = Result.success(TradingTrend(TradingTrendDirection.SIDEWAYS, "", "")),
                    fillScope = TradingFillScope.CURRENT, hasActiveAlerts = true, pushStatus = TradingPushStatus.CONNECTED,
                    onShowTrend = {}, onCycleFillScope = {}, onShowPriceAlerts = { opens++ }, onRetryPush = {},
                    hasPosition = hasPosition.value, holdingOpenedAt = holdingOpenedAt.value, lastClosedAt = lastClosedAt.value,
                    weeklyOpeningCount = weeklyOpeningCount.value,
                )
                ChartControls(
                    interval = TradingInterval.H1, pendingInterval = null, tool = null,
                    priceAxisInverted = false, canDraw = true, hasLines = false,
                    onInterval = {}, onTogglePriceAxis = {}, onTool = {}, onShowLines = {},
                )
            }
        }) { activity, nodes ->
            fun alarmFor(current: List<SemanticsNode>) = generateSequence(current.described("价格提醒")) { it.parent }
                .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
            val alarm = alarmFor(nodes)
            val alarmBounds = alarm.boundsInWindow
            val title = activity.getString(R.string.trading_position_holding_time)
            val titleBounds = nodes.text(title).boundsInWindow
            val durationBounds = nodes.text("1 时 2 分").boundsInWindow
            val weeklyBounds = nodes.text("周开单次数: 8 次").boundsInWindow
            assertEquals(32f * activity.resources.displayMetrics.density, alarmBounds.width, 1f)
            assertTrue(alarmBounds.bottom < durationBounds.top)
            assertTrue(titleBounds.right < durationBounds.left)
            assertTrue(durationBounds.right < weeklyBounds.left)
            assertEquals(durationBounds.center.y, weeklyBounds.center.y, 1f)
            assertEquals(nodes.text("FCM 已连接").parent!!.boundsInWindow.right, weeklyBounds.right, 1f)
            assertTrue(durationBounds.bottom < nodes.text("1h").boundsInWindow.top)
            assertEquals("有正在监控的价格提醒", alarm.config.getOrNull(SemanticsProperties.StateDescription))
            tap(activity.window.decorView, durationBounds.center)
            assertEquals(0, opens)
            tap(activity.window.decorView, alarmBounds.center)
            assertEquals(1, opens)

            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            holdingOpenedAt.value = checkNotNull(holdingOpenedAt.value) - 12 * 24 * 60 * 60_000L
            val longer = settledTradingNodes(host)
            assertTrue(longer.text("12 日 1 时 2 分").boundsInWindow.width > durationBounds.width)
            assertEquals(alarmBounds, alarmFor(longer).boundsInWindow)

            holdingOpenedAt.value = null
            val syncing = settledTradingNodes(host)
            assertTrue(syncing.text(activity.getString(R.string.trading_position_duration_unknown)).boundsInWindow.width > 0)

            hasPosition.value = false
            val withoutPosition = settledTradingNodes(host)
            assertTrue(withoutPosition.none { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == title } == true })
            val closeLabel = withoutPosition.text(activity.getString(R.string.trading_position_time_since_close)).boundsInWindow
            val closeDuration = withoutPosition.text("1 天 3 时 8 分").boundsInWindow
            val flatWeeklyBounds = withoutPosition.text("周开单次数: 8 次").boundsInWindow
            assertTrue(closeLabel.right < closeDuration.left)
            assertTrue(closeDuration.right < flatWeeklyBounds.left)
            assertEquals(closeDuration.center.y, flatWeeklyBounds.center.y, 1f)
            assertEquals(weeklyBounds.right, flatWeeklyBounds.right, 1f)
            assertTrue(alarmBounds.bottom < closeDuration.top)
            assertTrue(closeDuration.bottom < withoutPosition.text("1h").boundsInWindow.top)
            val restoredAlarm = alarmFor(withoutPosition).boundsInWindow
            assertEquals(alarmBounds, restoredAlarm)
            tap(activity.window.decorView, restoredAlarm.center)
            assertEquals(2, opens)

            lastClosedAt.value = now - 2 * 60_000L - 5_000L
            assertTrue(settledTradingNodes(host).text("0 天 0 时 2 分").boundsInWindow.width > 0)
            lastClosedAt.value = null
            assertTrue(settledTradingNodes(host).text("暂无记录").boundsInWindow.width > 0)
            weeklyOpeningCount.value = 0
            assertTrue(settledTradingNodes(host).text("周开单次数: 0 次").boundsInWindow.width > 0)
        }
    }

    @Test
    @Config(application = MebotApplication::class)
    fun bsButtonCyclesThroughBorderColorsOverTheSameBackground() = withScrollTestClock {
        val model = TradingViewModel(ApplicationProvider.getApplicationContext<MebotApplication>())
        withTradingContent(content = {
            TradingChartActions(
                contract = TradingContract.BTC, trend = Result.success(null),
                fillScope = model.state.collectAsState().value.fillScope,
                hasActiveAlerts = false, pushStatus = TradingPushStatus.CONNECTED,
                onShowTrend = {}, onCycleFillScope = model::cycleFillScope,
                onShowPriceAlerts = {}, onRetryPush = {},
            )
        }) { activity, _ ->
            val view = activity.window.decorView
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val density = activity.resources.displayMetrics.density
            val expected = listOf(
                TradingFillScope.ALL to TradingColors.primary,
                TradingFillScope.CURRENT to TradingUp,
                TradingFillScope.HIDDEN to Color(0xFF55575C),
                TradingFillScope.ALL to TradingColors.primary,
            )
            for ((index, step) in expected.withIndex()) {
                val (mode, borderColor) = step
                val label = settledTradingNodes(host).text("B/S")
                val button = generateSequence(label) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
                assertEquals(activity.getString(mode.label), button.config[SemanticsProperties.StateDescription])
                assertEquals(mode, model.state.value.fillScope)
                val bounds = button.boundsInWindow
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    val centerY = bounds.center.y.toInt()
                    assertEquals(TradingColors.primaryContainer.toArgb(), bitmap.getPixel((bounds.left + 4 * density).toInt(), centerY))
                    assertEquals(borderColor.toArgb(), bitmap.getPixel((bounds.left + 0.5f * density).toInt(), centerY))
                } finally {
                    bitmap.recycle()
                }
                if (index < expected.lastIndex) tap(view, bounds.center)
            }
        }
    }

    @Test
    fun priceAxisButtonTogglesOrientationWithoutReplacingTheChartWindow() = withScrollTestClock {
        val reversed = mutableStateOf(false)
        val contract = TradingContract.HYPE
        val bars = listOf(TradingCandle("1h", 1_795_820_400_000L, 64.0, 65.0, 63.0, 64.5, 10.0, contract.symbol))
        withTradingContent(content = {
            Column {
                ChartControls(
                    interval = TradingInterval.H1, pendingInterval = null, tool = null,
                    priceAxisInverted = reversed.value, canDraw = true, hasLines = false,
                    onInterval = {}, onTogglePriceAxis = { reversed.value = !reversed.value },
                    onTool = {}, onShowLines = {},
                )
                TradingChart(
                    contract, TradingInterval.H1, bars, tool = null, fills = emptyList(),
                    onFill = {}, onLine = { _, _ -> }, onOlder = { _, _, _ -> TradingHistory(emptyList(), false) },
                    modifier = Modifier.fillMaxWidth().height(260.dp), priceAxisInverted = reversed.value,
                )
            }
        }) { activity, _ ->
            val view = activity.window.decorView
            val webView = checkNotNull(view.chartWebView())
            val bridge = shadowOf(webView).getJavascriptInterface("TradingHost")
            val dispatch = bridge.javaClass.getMethod("event", String::class.java).apply { isAccessible = true }
            dispatch.invoke(bridge, """{"type":"ready"}""")
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val description = activity.getString(R.string.trading_price_axis_toggle)
            fun button() = generateSequence(settledTradingNodes(host).described(description)) { it.parent }
                .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
            fun payload(): JSONObject {
                val script = shadowOf(webView).lastEvaluatedJavascript
                return JSONObject(script.removePrefix("window.tradeChart.update(").removeSuffix(")"))
            }
            fun assertIconColor(expected: Color) {
                val bounds = settledTradingNodes(host).described(description).boundsInWindow
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    assertTrue((bounds.top.toInt() until bounds.bottom.toInt()).any { y ->
                        (bounds.left.toInt() until bounds.right.toInt()).any { x -> bitmap.getPixel(x, y) == expected.toArgb() }
                    })
                } finally {
                    bitmap.recycle()
                }
            }

            val initial = button()
            assertEquals(activity.getString(R.string.trading_price_axis_normal), initial.config[SemanticsProperties.StateDescription])
            assertTrue(!payload().getBoolean("priceAxisInverted"))
            assertIconColor(TradingUp)
            tap(view, initial.boundsInWindow.center)

            val inverted = button()
            assertEquals(activity.getString(R.string.trading_price_axis_inverted), inverted.config[SemanticsProperties.StateDescription])
            assertEquals(setOf("priceAxisInverted"), payload().keys().asSequence().toSet())
            assertTrue(payload().getBoolean("priceAxisInverted"))
            assertIconColor(TradingDown)
            tap(view, inverted.boundsInWindow.center)

            assertEquals(activity.getString(R.string.trading_price_axis_normal), button().config[SemanticsProperties.StateDescription])
            assertEquals(setOf("priceAxisInverted"), payload().keys().asSequence().toSet())
            assertTrue(!payload().getBoolean("priceAxisInverted"))
        }
    }

    @Test
    fun chartDrawingIconCancelsDrawingAndReturnsToThePencil() = withScrollTestClock {
        val tool = mutableStateOf<DrawingTool?>(DrawingTool.entries.first())
        withTradingContent(content = {
            ChartControls(
                interval = TradingInterval.M15, pendingInterval = null, tool = tool.value,
                priceAxisInverted = false, canDraw = true, hasLines = false,
                onInterval = {}, onTogglePriceAxis = {}, onTool = { tool.value = it }, onShowLines = {},
            )
        }) { activity, nodes ->
            val cancel = nodes.described(activity.getString(R.string.trading_chart_cancel_draw))
            tap(activity.window.decorView, cancel.boundsInWindow.center)
            assertNull(tool.value)

            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val pencil = settledTradingNodes(host).described(activity.getString(R.string.trading_chart_draw))
            assertTrue(pencil.boundsInWindow.width > 0)
        }
    }

    @Test
    fun mainChartShowsSixIndependentPeriodsBesideThePriceAxisAndDrawingButtons() = withScrollTestClock {
        val expected = listOf(
            TradingInterval.H1, TradingInterval.H4, TradingInterval.D1,
            TradingInterval.D3, TradingInterval.W1, TradingInterval.MONTH1,
        )
        val expectedLabels = listOf("1h", "4h", "日线", "3日", "周线", "月线")
        val taps = mutableListOf<TradingInterval>()
        withTradingContent(content = {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.35f)) {
                Box(Modifier.width(360.dp)) {
                    ChartControls(
                        interval = TradingInterval.H1, pendingInterval = null, tool = null,
                        priceAxisInverted = false, canDraw = true, hasLines = false,
                        onInterval = { taps += it }, onTogglePriceAxis = {}, onTool = {}, onShowLines = {},
                    )
                }
            }
        }) { activity, nodes ->
            val labels = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertEquals(expectedLabels, labels)
            val pencil = nodes.described(activity.getString(R.string.trading_chart_draw)).boundsInWindow
            val axis = generateSequence(nodes.described(activity.getString(R.string.trading_price_axis_toggle))) { it.parent }
                .first { it.config.getOrNull(SemanticsActions.OnClick) != null }.boundsInWindow
            val density = activity.resources.displayMetrics.density
            for (label in expectedLabels) {
                val tab = generateSequence(nodes.text(label)) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
                val bounds = tab.boundsInWindow
                assertTrue(bounds.width >= 38f * density)
                assertEquals(tab.size.width.toFloat(), bounds.width, 1f)
                assertTrue(bounds.right <= axis.left)
                tap(activity.window.decorView, Offset(bounds.right - 2f, bounds.center.y))
            }
            assertTrue(axis.right <= pencil.left)
            assertEquals(expected, taps)
        }
    }

    @Test
    fun tappingThreeDaysAgainDoesNotSwitchToWeekly() = withScrollTestClock {
        val interval = mutableStateOf(TradingInterval.H1)
        val pending = mutableStateOf<TradingInterval?>(null)
        withTradingContent(content = {
            ChartControls(
                interval = interval.value, pendingInterval = pending.value, tool = null,
                priceAxisInverted = false, canDraw = true, hasLines = false,
                onInterval = { requested -> pending.value = requested.takeUnless { it == interval.value } },
                onTogglePriceAxis = {}, onTool = {}, onShowLines = {},
            )
        }) { activity, _ ->
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            fun tab(label: String, selected: Boolean): SemanticsNode {
                val nodes = settledTradingNodes(host)
                val periodLabels = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                    .map { it.text }.filter { it == "3日" || it == "周线" }
                assertEquals(listOf("3日", "周线"), periodLabels)
                return generateSequence(nodes.text(label)) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.OnClick) != null }.also {
                        assertEquals(selected, it.config[SemanticsProperties.Selected])
                    }
            }
            fun completeLoad() {
                interval.value = checkNotNull(pending.value)
                pending.value = null
            }

            val view = activity.window.decorView
            tap(view, tab("3日", selected = false).boundsInWindow.center)
            assertEquals(TradingInterval.D3, pending.value)
            completeLoad()
            tap(view, tab("3日", selected = true).boundsInWindow.center)
            assertNull(pending.value)
            tap(view, tab("周线", selected = false).boundsInWindow.center)
            assertEquals(TradingInterval.W1, pending.value)
            completeLoad()
            tab("周线", selected = true)
        }
    }

    @Test
    fun chartActionsScrollOnNarrowScreensWithPushStatusStillInPlace() = withScrollTestClock {
        withTradingContent(content = {
            Box(Modifier.fillMaxSize()) {
                TradingChartActions(
                    contract = TradingContract.BTC,
                    trend = Result.success(TradingTrend(TradingTrendDirection.SIDEWAYS, "", "")),
                    fillScope = TradingFillScope.CURRENT,
                    hasActiveAlerts = false, pushStatus = TradingPushStatus.CONNECTED,
                    onShowTrend = {}, onCycleFillScope = {}, onShowPriceAlerts = {}, onRetryPush = {},
                    modifier = Modifier.width(180.dp),
                )
            }
        }) { activity, nodes ->
            val status = nodes.text(activity.getString(R.string.trading_push_connected))
            val statusBounds = status.boundsInWindow
            val scroller = nodes.single { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
            val range = scroller.config[SemanticsProperties.HorizontalScrollAxisRange]
            val bounds = scroller.boundsInWindow
            assertTrue(range.maxValue() > 0)
            repeat(3) {
                drag(
                    activity.window.decorView,
                    Offset(bounds.right - 6f, bounds.center.y), Offset(bounds.left + 6f, bounds.center.y),
                )
            }
            assertEquals(range.maxValue(), range.value(), 1f)
            assertEquals(statusBounds, status.boundsInWindow)
            assertTrue(nodes.text(activity.getString(R.string.trading_binance_trade)).boundsInWindow.width > 0)
        }
    }

    @Test
    fun livePositionCardAlignsBadgesAndShowsASignedReturn() = withScrollTestClock {
        val contract = TradingContract("TQQQUSDT", "TQQQ", 2)
        val position = TradingPosition("LONG", "BOTH", 1L, "550", "49.59", "49.23", "-198")
        val key = TradingPositionKey("account", "open", contract.symbol)
        val details = TradingPositionDetails(position, key, key, openingFill = null, trendAtOpen = TradingTrendDirection.BEARISH)
        val markPrice = mutableStateOf<BigDecimal?>(null)
        val currentStop = mutableStateOf("48.63")
        withTradingContent(content = {
            TradingPositionCard(
                contract, details, initialStopLoss = "48.63", markPrice = markPrice.value,
                openingReason = null, editorFocus = remember { TradingReasonEditorFocus() },
                binanceExitLevels = listOf(
                    TradingExitLevel(TradingExitKind.STOP_LOSS, currentStop.value),
                    TradingExitLevel(TradingExitKind.TAKE_PROFIT, "50"),
                    TradingExitLevel(TradingExitKind.TAKE_PROFIT, "51.875"),
                ),
                onSaveOpeningReason = { _, saved -> saved(true) },
            ) {}
        }) { activity, nodes ->
            val direction = nodes.text(activity.getString(R.string.trading_position_long))
            val trend = nodes.text(activity.getString(R.string.trading_trend_button, activity.getString(R.string.trading_trend_bearish)))
            val day = nodes.text(activity.getString(R.string.trading_position_day_unrecorded))
            fun fontOf(node: SemanticsNode) = mutableListOf<TextLayoutResult>().let { layouts ->
                assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                layouts.single().layoutInput.style.fontSize
            }
            for (neighbor in listOf(trend, day)) {
                assertEquals(neighbor.boundsInWindow.top, direction.boundsInWindow.top, 1f)
                assertEquals(neighbor.boundsInWindow.bottom, direction.boundsInWindow.bottom, 1f)
                assertEquals(fontOf(neighbor), fontOf(direction))
            }
            assertTrue(nodes.described(activity.getString(R.string.trading_position_direction_mismatch)).boundsInWindow.height > 0)
            val stop = nodes.text(activity.getString(R.string.trading_position_stop_prices, formatPrice(48.63)))
            val profits = "${formatPrice(50.0)} / ${formatPrice(51.875, 3)}"
            val target = nodes.text(activity.getString(R.string.trading_position_take_profit_prices, profits))
            assertEquals(TradingDown, stop.textColor())
            assertEquals(TradingUp, target.textColor())
            assertEquals(stop.boundsInWindow.top, target.boundsInWindow.top, 1f)
            assertTrue(stop.boundsInWindow.right < target.boundsInWindow.left)
            assertEquals(TradingDown, nodes.text(activity.getString(R.string.trading_position_current_risk, "-0.38R")).textColor())
            assertEquals(TradingDown, nodes.text(activity.getString(R.string.trading_position_floating_pnl, "-0.7%")).textColor())

            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            currentStop.value = "49.59"
            val atBreakeven = settledTradingNodes(host)
            assertEquals(TradingDown, atBreakeven.text(activity.getString(R.string.trading_position_stop_prices, formatPrice(49.59))).textColor())
            assertEquals(TradingDown, atBreakeven.text(activity.getString(R.string.trading_position_current_risk, "-0.38R")).textColor())

            markPrice.value = "50.5818".toBigDecimal()
            val gain = settledTradingNodes(host).text(activity.getString(R.string.trading_position_floating_pnl, "+2%"))
            assertEquals(TradingUp, gain.textColor())
            assertEquals(TradingUp, settledTradingNodes(host).text(activity.getString(R.string.trading_position_current_risk, "+1.03R")).textColor())
        }
    }

    @Test
    fun historicalPositionsAndTheProfitChartUpdateToYuanTogether() = withScrollTestClock {
        val first = Instant.parse("2026-12-01T23:59:59Z").toEpochMilli()
        val last = Instant.parse("2026-12-02T23:59:59Z").toEpochMilli()
        val pnl = "-25".toBigDecimal()
        val profit = "125".toBigDecimal()
        val position = TradingClosedPosition(
            scope = "fixture", positionSide = "BOTH", closingTradeId = 2, side = "LONG", firstTradeId = 1,
            firstTradeAt = first, openingKnown = true, closedAt = last, openingQuantity = null,
            closingQuantity = null, realizedPnl = pnl.toPlainString(), trendAtOpen = null,
        )
        val performance = TradingPerformance(
            from = first, through = last, profit = profit, withdrawn = "50".toBigDecimal(),
            monthReturnPercent = "10".toBigDecimal(),
            profitHistory = listOf(TradingProfitPoint(first, BigDecimal.ZERO), TradingProfitPoint(last, profit)),
        )
        val rate = mutableStateOf<TradingYuanRate?>(null)
        withTradingContent(content = {
            Column {
                TradingPositionHistoryHeading(TradingHistorySummary(pnl, 0.0), rate.value)
                TradingClosedPositionCard(position, rate.value) {}
                TradingPerformanceOverview(performance, rate.value)
            }
        }) { activity, nodes ->
            assertTrue(nodes.text("净盈亏: -25.00 USDT").boundsInWindow.width > 0)
            assertTrue(nodes.described("12-02  +125.00 USDT").boundsInWindow.width > 0)

            rate.value = TradingYuanRate("7.2".toBigDecimal(), Instant.ofEpochMilli(last))
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val converted = settledTradingNodes(host)
            assertTrue(converted.text("净盈亏: -180.00 元").boundsInWindow.width > 0)
            assertTrue(converted.text("盈亏 -180.00 元").boundsInWindow.width > 0)
            assertTrue(converted.text("+900.00 元").boundsInWindow.width > 0)
            assertTrue(converted.text("360.00 元").boundsInWindow.width > 0)
            assertTrue(converted.text("10.00%").boundsInWindow.width > 0)
            val chart = converted.described("12-02  +900.00 元").boundsInWindow
            tap(activity.window.decorView, Offset(chart.left + 5f, chart.center.y))
            assertTrue(settledTradingNodes(host).described("12-01  0.00 元").boundsInWindow.width > 0)
        }
    }

    @Test
    fun activePriceAlertShowsThePriceAndCancelsFromTheCross() {
        val rule = TradingPriceAlert(
            requestId = "live-rule", deviceId = "device", instanceId = "server", symbol = "TQQQUSDT",
            kind = "target", threshold = "49", minutes = null, unit = null, createdAt = 1L,
            serverId = "7", direction = "down", status = "active",
        )
        var cancels = 0
        withTradingContent(content = {
            TradingAlertRuleRow(rule, enabled = true, onRetry = {}, onCancel = { cancels++ })
        }) { activity, nodes ->
            val price = "目标价 49"
            val title = nodes.text(price).boundsInWindow
            val cross = nodes.described(activity.getString(R.string.trading_alert_cancel_rule, price))
            assertTrue(cross.boundsInWindow.center.x > title.center.x)
            val labels = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertEquals(listOf(price), labels)
            tap(activity.window.decorView, cross.boundsInWindow.center)
            assertEquals(1, cancels)
        }
    }

    @Test
    fun emptyTradingNoteAreaOpensTheEditor() {
        var opens = 0
        var newsOpens = 0
        withTradingContent(content = {
            TradingNoteAndNews(
                note = "", latestNews = emptyList(),
                onOpenNews = { newsOpens++ }, onEdit = { opens++ },
            )
        }) { activity, nodes ->
            val emptyNote = nodes.text(activity.getString(R.string.trading_note_empty))
            val card = nodes.single {
                it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInWindow.contains(emptyNote.boundsInWindow.center)
            }.boundsInWindow
            assertTrue(card.contains(emptyNote.boundsInWindow.center))
            assertTrue(card.height >= 48f * activity.resources.displayMetrics.density)
            tap(activity.window.decorView, Offset(card.right - 3f, card.center.y))
            assertEquals(1, opens)
            tap(activity.window.decorView, nodes.text(activity.getString(R.string.trading_news)).boundsInWindow.center)
            assertEquals(1, opens)
            assertEquals(1, newsOpens)
        }
    }

    @Test
    fun tappingUnconfirmedPushRetriesWithoutOpeningTheNewsDrawer() {
        val story = TradingNewsStory(
            "story", TradingNewsChannel.MAIN, "方程式新闻的测试内容".repeat(5), 1L, null,
        )
        var retries = 0
        var newsOpens = 0
        withTradingContent(content = {
            Column {
                TradingNoteAndNews(
                    note = "", latestNews = listOf(story), onOpenNews = { newsOpens++ }, onEdit = {},
                )
                TradingChartActions(
                    contract = TradingContract.BTC,
                    trend = Result.success(null), fillScope = TradingFillScope.CURRENT,
                    hasActiveAlerts = false,
                    pushStatus = TradingPushStatus.UNCONFIRMED,
                    onShowTrend = {}, onCycleFillScope = {}, onShowPriceAlerts = {}, onRetryPush = { retries++ },
                )
            }
        }) { activity, nodes ->
            val view = activity.window.decorView
            fun buttonFor(node: SemanticsNode) = generateSequence(node) { it.parent }
                .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
            val retry = buttonFor(nodes.text(activity.getString(R.string.trading_push_unconfirmed)))
            val headline = nodes.text(story.title)
            val newsCard = buttonFor(headline)
            assertTrue(newsCard.boundsInWindow.bottom < retry.boundsInWindow.top)
            assertEquals(activity.getString(R.string.trading_push_retry_action), retry.config[SemanticsActions.OnClick].label)

            tap(view, retry.boundsInWindow.center)
            assertEquals(1, retries)
            assertEquals(0, newsOpens)

            tap(view, headline.boundsInWindow.center)
            assertEquals(1, retries)
            assertEquals(1, newsOpens)
        }
    }

    @Test
    fun notePreviewNumbersNonblankLinesWithoutChangingPricesOrDuplicatingNumbers() {
        val note = "观察原油\n\n7、等待确认\r\n1.25% 时再看"
        withTradingContent(content = {
            TradingNoteAndNews(note, emptyList(), onOpenNews = {}, onEdit = {})
        }) { _, nodes ->
            assertTrue(nodes.text("1. 观察原油\n2. 等待确认\n3. 1.25% 时再看").boundsInWindow.height > 0)
        }
    }

    @Test
    fun theNewsCardShowsOnlyTheNewestHeadlineEvenWithANewerPriceAlert() {
        val note = "观察\n等待\n回踩\n收盘"
        val main = TradingNewsStory("main", TradingNewsChannel.MAIN, "主频道新闻内容".repeat(8), 1L, null)
        val finance = TradingNewsStory("finance", TradingNewsChannel.TRADFI, "财经新闻内容".repeat(8), 2L, null)
        val alert = TradingNewsStory("alert", TradingNewsChannel.PRICE_ALERT, "BTCUSDT 目标价已到达 · 标记价 65100 USDT", 3L, null)
        withTradingContent(content = {
            Box(Modifier.width(360.dp)) {
                TradingNoteAndNews(
                    note, listOf(alert, main, finance), onOpenNews = {}, onEdit = {},
                )
            }
        }) { activity, nodes ->
            val content = nodes.text("1. 观察\n2. 等待\n3. 回踩\n4. 收盘").boundsInWindow
            val labels = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertTrue(alert.title !in labels)
            assertTrue(main.title !in labels)
            assertTrue(activity.getString(R.string.trading_news_main) !in labels)
            assertTrue(activity.getString(R.string.trading_news_price_alert) !in labels)
            assertEquals(Color(0xFFFFC45C), nodes.text(finance.title).textColor())
            assertEquals(TradingColors.primary, nodes.text(activity.getString(R.string.trading_news_tradfi)).textColor())
            fun cardAt(point: Offset) = nodes.single {
                it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInWindow.contains(point)
            }.boundsInWindow
            val noteCard = cardAt(content.center)
            val newsCard = cardAt(nodes.text(finance.title).boundsInWindow.center)
            val padding = 6f * activity.resources.displayMetrics.density
            assertEquals(newsCard.top, noteCard.top, 1f)
            assertEquals(newsCard.bottom, noteCard.bottom, 1f)
            assertEquals(noteCard.top + padding, content.top, 1f)
            assertTrue(content.bottom <= noteCard.bottom - padding + 1f)
        }
    }

    @Test
    fun savedTradingNoteWrapsBesideTheNewestMainChannelHeadline() {
        val content = "观察原油走势\n等待下一根 K 线确认。".repeat(40)
        val main = TradingNewsStory("main-1", TradingNewsChannel.MAIN, "*主频道快讯测试", 3L, null)
        val tradfi = TradingNewsStory("tradfi-1", TradingNewsChannel.TRADFI, "财经频道快讯测试", 2L, null)
        var opens = 0
        var newsOpens = 0
        withTradingContent(content = {
            Box(Modifier.width(360.dp)) {
                TradingNoteAndNews(
                    content, listOf(main, tradfi),
                    onOpenNews = { newsOpens++ }, onEdit = { opens++ },
                )
            }
        }) { activity, nodes ->
            val note = nodes.text(numberedTradingNote(content))
            val news = nodes.text("主频道快讯测试")
            assertTrue(nodes.none { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == tradfi.title } })
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(note.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
            val layout = layouts.single()
            assertTrue(note.boundsInWindow.right < news.boundsInWindow.left)
            assertTrue(layout.lineCount > 7)
            assertEquals(layout.getLineBottom(6), note.boundsInWindow.height, 2f)
            tap(activity.window.decorView, note.boundsInWindow.center)
            assertEquals(1, opens)
            tap(activity.window.decorView, news.boundsInWindow.center)
            assertEquals(1, newsOpens)
            assertEquals(1, opens)
        }
    }

    @Test
    fun noteSwipesStayInTheCardAtTheEndAndATapOpensTheEditor() = withScrollTestClock {
        val content = (1..9).joinToString("\n") { "观察第 ${it} 项" }
        val page = LazyListState()
        var edits = 0
        withTradingContent(content = {
            LazyColumn(state = page, modifier = Modifier.fillMaxSize()) {
                item {
                    TradingNoteAndNews(content, emptyList(), onOpenNews = {}, onEdit = { edits++ })
                }
                item { Spacer(Modifier.height(1000.dp)) }
            }
        }) { activity, nodes ->
            val note = nodes.text(numberedTradingNote(content))
            val frame = note.boundsInWindow
            val start = Offset(frame.center.x, frame.top + frame.height * 0.8f)
            val end = Offset(frame.center.x, frame.top + frame.height * 0.2f)
            val card = generateSequence(note) { it.parent }
                .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
            val noteScroll = descendants(card).mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }.single()
            val view = activity.window.decorView

            drag(view, start, end)
            val afterSwipeUp = noteScroll.value()
            assertTrue(afterSwipeUp > 0f)
            assertEquals(noteScroll.maxValue(), afterSwipeUp, 1f)
            assertEquals(0, page.firstVisibleItemIndex)
            assertEquals(0, page.firstVisibleItemScrollOffset)
            assertEquals(0, edits)

            val lowerPadding = Offset(frame.center.x, card.boundsInWindow.bottom - 2f)
            drag(view, lowerPadding, end)
            assertEquals(afterSwipeUp, noteScroll.value(), 1f)
            assertEquals(0, page.firstVisibleItemScrollOffset)

            drag(view, end, start)
            assertTrue(noteScroll.value() < afterSwipeUp)
            assertEquals(0, page.firstVisibleItemScrollOffset)
            assertEquals(0, edits)

            tap(view, frame.center)
            assertEquals(1, edits)

            val newsX = nodes.text(activity.getString(R.string.trading_news)).boundsInWindow.center.x
            drag(view, Offset(newsX, start.y), Offset(newsX, end.y))
            assertTrue(page.firstVisibleItemIndex > 0 || page.firstVisibleItemScrollOffset > 0)
        }
    }

    @Test
    fun openingReasonSavesWhileHeldAndOnlyClosingReasonIsEditableInReview() = withScrollTestClock {
        val contract = TradingContract.HYPE
        val position = TradingPosition("LONG", "BOTH", 1L, "20", "63.341", "64.269", "18.56")
        val key = TradingPositionKey("review-account", "BOTH:LONG:fill:1", contract.symbol)
        val details = TradingPositionDetails(position, key, key, openingFill = null, trendAtOpen = null)
        val saved = mutableStateOf(TradingPositionReasons())
        val reviewing = mutableStateOf(false)
        val openingWrites = mutableListOf<String>()
        val closingWrites = mutableListOf<String>()
        var planOpens = 0
        var pageBacks = 0
        withTradingContent(content = {
            val editorFocus = remember { TradingReasonEditorFocus() }
            BackHandler { pageBacks++ }
            Box(Modifier.fillMaxSize().background(TradingBackground).finishReasonEditingOnOutsideTouch(editorFocus)) {
                if (reviewing.value) TradingReviewReasons(saved.value, editorFocus) { reason, onSaved ->
                    closingWrites += reason
                    saved.value = saved.value.copy(closing = reason)
                    onSaved(true)
                }
                else TradingPositionCard(
                    contract, details, initialStopLoss = null, markPrice = null,
                    openingReason = saved.value.opening, editorFocus = editorFocus, onSaveOpeningReason = { reason, onSaved ->
                        openingWrites += reason
                        saved.value = saved.value.copy(opening = reason)
                        onSaved(true)
                    },
                ) { planOpens++ }
            }
        }) { activity, nodes ->
            val openingEditor = nodes.single { it.config.getOrNull(SemanticsActions.SetText) != null }
            val closingLabel = activity.getString(R.string.trading_position_closing_reason)
            assertTrue(nodes.none { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == closingLabel } == true
            })
            val direction = nodes.text(activity.getString(R.string.trading_position_long))
            val body = generateSequence(direction) { it.parent }
                .first { it.config.getOrNull(SemanticsActions.OnClick) != null }.boundsInWindow
            val openingRow = openingEditor.boundsInWindow
            assertTrue(openingRow.bottom <= body.top)
            val density = activity.resources.displayMetrics.density
            assertEquals(12f * density, body.right - openingRow.right, 1f)

            val view = activity.window.decorView
            val margin = 4f * density
            fun borderColors(): List<Int> {
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    val insetX = (body.left + margin).toInt()
                    val fill = bitmap.getPixel(insetX, body.center.y.toInt())
                    assertTrue(fill != TradingBackground.toArgb())
                    assertEquals(fill, bitmap.getPixel(insetX, openingRow.center.y.toInt()))
                    assertEquals(fill, bitmap.getPixel(insetX, body.top.toInt()))
                    assertEquals(fill, bitmap.getPixel((body.right - margin).toInt(), openingRow.center.y.toInt()))
                    return ((body.left + 12f * density).toInt()..(body.right - 12f * density).toInt() step 4).flatMap { x ->
                        listOf(
                            bitmap.getPixel(x, (openingRow.top - 4f * density).toInt()),
                            bitmap.getPixel(x, (body.bottom - density).toInt()),
                        )
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            val firstBorder = borderColors()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1200))
            val nextBorder = borderColors()
            val gold = Color(0xFFFFC45C).toArgb()
            assertTrue(firstBorder.count { it == gold } > firstBorder.size / 2)
            assertTrue(nextBorder.count { it == gold } > nextBorder.size / 2)
            assertTrue(firstBorder != nextBorder)

            val opening = "等到趋势确认"
            val closing = "达到计划价位"
            val reasonGold = Color(0xFFFFD56B)
            tap(view, openingRow.center)
            assertEquals(0, planOpens)
            assertTrue(openingEditor.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(opening)) == true)
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val editing = settledTradingNodes(host)
            assertTrue(editing.none { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "保存理由" } == true })
            assertTrue(openingWrites.isEmpty())
            tap(view, Offset(body.center.x, body.bottom + 12f * density))
            val afterOutsideTouch = settledTradingNodes(host)
            assertEquals(listOf(opening), openingWrites)
            tap(view, direction.boundsInWindow.center)
            assertEquals(1, planOpens)

            val liveEditor = afterOutsideTouch.single { it.config.getOrNull(SemanticsActions.SetText) != null }
            assertEquals(reasonGold, liveEditor.textColor())
            val revisedOpening = "等到趋势确认再开单"
            tap(view, liveEditor.boundsInWindow.center)
            assertTrue(liveEditor.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(revisedOpening)) == true)
            settledTradingNodes(host)
            activity.onBackPressedDispatcher.onBackPressed()
            settledTradingNodes(host)
            assertEquals(0, pageBacks)
            assertEquals(TradingPositionReasons(opening = revisedOpening), saved.value)
            assertEquals(listOf(opening, revisedOpening), openingWrites)
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(1, pageBacks)

            reviewing.value = true
            val review = settledTradingNodes(host)
            val closingEditor = review.single { it.config.getOrNull(SemanticsActions.SetText) != null }
            val openingTitle = review.text(activity.getString(R.string.trading_position_opening_reason))
            val openingText = review.text(revisedOpening)
            val closingTitle = review.text(closingLabel)
            assertEquals(reasonGold, openingText.textColor())
            assertTrue(openingText.boundsInWindow.bottom < closingTitle.boundsInWindow.top)
            assertTrue(closingTitle.boundsInWindow.bottom < closingEditor.boundsInWindow.top)
            assertEquals(closingTitle.boundsInWindow.left, closingEditor.boundsInWindow.left, 1f)
            assertTrue(closingEditor.config[SemanticsProperties.ContentDescription].contains(closingLabel))

            fun fontSizeOf(node: SemanticsNode) = mutableListOf<TextLayoutResult>().let { layouts ->
                assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                layouts.single().layoutInput.style.fontSize
            }
            assertEquals(TradingTypography.labelMedium.fontSize, fontSizeOf(openingTitle))
            assertEquals(fontSizeOf(openingTitle), fontSizeOf(closingTitle))

            val reviewBitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(reviewBitmap))
                val insideCard = (openingTitle.boundsInWindow.left - 3f * density).toInt()
                for (node in listOf(openingTitle, openingText, closingTitle, closingEditor)) {
                    assertEquals(
                        TradingColors.surfaceContainer.toArgb(),
                        reviewBitmap.getPixel(insideCard, node.boundsInWindow.center.y.toInt()),
                    )
                }
            } finally {
                reviewBitmap.recycle()
            }

            tap(view, closingEditor.boundsInWindow.center)
            assertTrue(closingEditor.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(closing)) == true)
            fun dispatchImeInsets(bottom: Int) {
                val type = WindowInsetsCompat.Type.ime()
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(type, Insets.of(0, 0, 0, bottom)).setVisible(type, bottom > 0).build()
                ViewCompat.dispatchApplyWindowInsets(host.getChildAt(0), insets)
                settledTradingNodes(host)
            }
            dispatchImeInsets(360)
            assertTrue(closingWrites.isEmpty())
            dispatchImeInsets(0)
            assertEquals(listOf(closing), closingWrites)
            assertEquals(TradingPositionReasons(revisedOpening, closing), saved.value)
            val savedEditor = settledTradingNodes(host).single { it.config.getOrNull(SemanticsActions.SetText) != null }
            assertEquals(reasonGold, savedEditor.textColor())
            assertEquals(TradingTypography.bodySmall.fontSize, fontSizeOf(openingText))
            assertEquals(fontSizeOf(openingText), fontSizeOf(savedEditor))
        }
    }

    @Test
    fun reviewControlsShowSixPeriodsAndACompactUnitButton() = withScrollTestClock {
        val selected = mutableStateOf(TradingInterval.H1)
        val inUsdt = mutableStateOf(false)
        withTradingContent(content = {
            val density = LocalDensity.current
            // The review uses 94% of the Find X10's 360 dp screen width.
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.35f)) {
                Box(Modifier.width(338.dp)) {
                    TradingReviewChartControls(
                        selected.value, inUsdt.value, onSelect = { selected.value = it },
                        onToggleUnit = { inUsdt.value = !inUsdt.value },
                    )
                }
            }
        }) { activity, nodes ->
            val labels = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertEquals(listOf("1分", "5分", "15分", "1小时", "4小时", "1天", "U"), labels)
            val decor = activity.window.decorView
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            fun verifyUnitButton(currentNodes: List<SemanticsNode>, unit: String): Offset {
                val dayTab = currentNodes.text("1天")
                val button = generateSequence(currentNodes.text(unit)) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
                assertTrue(button.size.width <= 44 * activity.resources.displayMetrics.density)
                assertEquals(dayTab.size.width.toFloat(), dayTab.boundsInWindow.width, 1f)
                assertTrue(dayTab.boundsInWindow.right <= button.boundsInWindow.left)
                return button.boundsInWindow.center
            }
            val showUsdt = verifyUnitButton(nodes, "U")
            tap(decor, nodes.text("15分").boundsInWindow.center)
            assertEquals(TradingInterval.M15, selected.value)
            tap(decor, showUsdt)
            assertTrue(inUsdt.value)
            val usdtNodes = settledTradingNodes(host)
            val showCoin = verifyUnitButton(usdtNodes, "币量")
            tap(decor, usdtNodes.text("1天").boundsInWindow.center)
            assertEquals(TradingInterval.D1, selected.value)
            tap(decor, showCoin)
            assertTrue(!inUsdt.value)
            assertEquals(TradingInterval.D1, selected.value)
        }
    }

    @Test
    fun reviewChartSendsTheFocusAndPositionRangeAndCanAppendNewerCandles() = withScrollTestClock {
        val open = 1_795_820_303_000L
        val close = open + 1_145_000L
        val next = TradingCandle("1h", close + 3_600_000, 64.0, 65.0, 63.0, 64.5, 10.0, TradingContract.HYPE.symbol)
        var requestedAfter: Long? = null
        withTradingContent(content = {
            TradingChart(
                contract = TradingContract.HYPE, interval = TradingInterval.H1, bars = emptyList(),
                tool = null, fills = emptyList(), onFill = {}, onLine = { _, _ -> },
                onOlder = { _, _, _ -> TradingHistory(emptyList(), false) },
                modifier = Modifier.fillMaxSize(), focusTime = open, positionRange = open..close,
                hasLater = true,
                onNewer = { contract, interval, after ->
                    assertEquals(TradingContract.HYPE, contract)
                    assertEquals(TradingInterval.H1, interval)
                    requestedAfter = after
                    TradingHistory(listOf(next))
                },
            )
        }) { activity, _ ->
            val webView = checkNotNull(activity.window.decorView.chartWebView())
            val bridge = shadowOf(webView).getJavascriptInterface("TradingHost")
            val dispatch = bridge.javaClass.getMethod("event", String::class.java).apply { isAccessible = true }
            dispatch.invoke(bridge, """{"type":"ready"}""")
            shadowOf(Looper.getMainLooper()).idle()

            val script = shadowOf(webView).lastEvaluatedJavascript
            val payload = JSONObject(script.removePrefix("window.tradeChart.update(").removeSuffix(")"))
            assertEquals(open, payload.getLong("focusTime"))
            val range = payload.getJSONObject("positionRange")
            assertEquals(open, range.getLong("start"))
            assertEquals(close, range.getLong("end"))
            val window = payload.getJSONObject("window")
            assertTrue(window.getBoolean("hasLater"))
            val revision = window.getLong("revision")
            dispatch.invoke(bridge, """{"type":"newer","id":7,"time":$close,"interval":"1h","revision":$revision}""")
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            settledTradingNodes(host)

            assertEquals(close, requestedAfter)
            val result = shadowOf(webView).lastEvaluatedJavascript
            assertTrue(result.startsWith("window.tradeChart.history("))
            val args = JSONArray("[" + result.removePrefix("window.tradeChart.history(").removeSuffix(")") + "]")
            assertEquals(7, args.getInt(0))
            assertEquals(next.time, args.getJSONArray(1).getJSONObject(0).getLong("timestamp"))
            assertTrue(!args.getBoolean(3))
        }
    }

    @Test
    fun reviewChartShowsOneQuantityPerOrderAndSwitchesUnitsWithoutReplacingTheWindow() = withScrollTestClock {
        val first = TradingFill("review", 1, 10, 1000, "BUY", "BOTH", "64.25", "12.25", "0")
        val fills = listOf(
            first,
            first.copy(tradeId = 2, time = 1100, price = "64.50", quantity = "7.75", reason = "开仓依据"),
            first.copy(tradeId = 3, orderId = 11, time = 1500, side = "SELL", price = "65.25", quantity = "20"),
        )
        val orders = reviewOrders(fills)
        val position = TradingClosedPosition(
            scope = "review", positionSide = "BOTH", closingTradeId = 3, side = "LONG", firstTradeId = 1,
            firstTradeAt = 1000, openingKnown = true, closedAt = 1500, openingQuantity = null,
            closingQuantity = null, realizedPnl = "0", trendAtOpen = null, symbol = TradingContract.HYPE.symbol,
        )
        val inUsdt = mutableStateOf(false)
        withTradingContent(content = {
            Column(Modifier.fillMaxSize()) {
                TradingChart(
                    contract = TradingContract.HYPE, interval = TradingInterval.M15, bars = emptyList(),
                    tool = null, fills = fills, onFill = {}, onLine = { _, _ -> },
                    onOlder = { _, _, _ -> TradingHistory(emptyList(), false) },
                    modifier = Modifier.weight(1f),
                    fillQuantityLabels = orders.associate { it.first.tradeId to it.quantityLabel(inUsdt.value) },
                )
                for (order in orders) TradingReviewOrderRow(
                    TradingContract.HYPE, position, order, inUsdt.value, selected = false, onClick = {},
                )
            }
        }) { activity, nodes ->
            val webView = checkNotNull(activity.window.decorView.chartWebView())
            val bridge = shadowOf(webView).getJavascriptInterface("TradingHost")
            val dispatch = bridge.javaClass.getMethod("event", String::class.java).apply { isAccessible = true }
            fun payload(): JSONObject {
                val script = shadowOf(webView).lastEvaluatedJavascript
                return JSONObject(script.removePrefix("window.tradeChart.update(").removeSuffix(")"))
            }
            dispatch.invoke(bridge, """{"type":"ready"}""")
            shadowOf(Looper.getMainLooper()).idle()

            val quantities = payload().getJSONObject("fillQuantityLabels")
            assertEquals(2, quantities.length())
            assertEquals("+20", quantities.getString("1"))
            assertEquals("-20", quantities.getString("3"))
            assertEquals(3, payload().getJSONArray("fills").length())
            for (label in listOf("+20 HYPE", "-20 HYPE", "64.347", "开仓依据", "开仓", "平仓")) nodes.text(label)

            inUsdt.value = true
            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            val usdtNodes = settledTradingNodes(host)
            usdtNodes.text("+1286.94 U")
            usdtNodes.text("-1305.00 U")
            val updated = payload()
            assertEquals(setOf("fillQuantityLabels"), updated.keys().asSequence().toSet())
            val amounts = updated.getJSONObject("fillQuantityLabels")
            assertEquals("+1286.94 U", amounts.getString("1"))
            assertEquals("-1305.00 U", amounts.getString("3"))
        }
    }

    @Test
    fun chartPageScrollMessagesMoveTheTradingListInBothDirections() = withScrollTestClock {
        val page = LazyListState()
        withTradingContent(content = {
            LazyColumn(state = page) {
                item {
                    TradingChart(
                        contract = TradingContract.BTC, interval = TradingInterval.M15, bars = emptyList(),
                        tool = null, fills = emptyList(), onFill = {}, onLine = { _, _ -> },
                        onOlder = { _, _, _ -> TradingHistory(emptyList(), false) },
                        modifier = Modifier.fillMaxSize().height(260.dp), scrollPageVertically = true,
                        showCrosshairPriceChange = true,
                    )
                }
                item { Spacer(Modifier.height(1000.dp)) }
            }
        }) { activity, _ ->
            val webView = checkNotNull(activity.window.decorView.chartWebView())
            val bridge = shadowOf(webView).getJavascriptInterface("TradingHost")
            val dispatch = bridge.javaClass.getMethod("event", String::class.java).apply { isAccessible = true }
            val looper = shadowOf(Looper.getMainLooper())
            fun send(message: String) {
                dispatch.invoke(bridge, message)
                looper.idleFor(Duration.ofMillis(32))
            }

            send("""{"type":"ready"}""")
            val script = shadowOf(webView).lastEvaluatedJavascript
            assertTrue(script.contains("\"scrollPageVertically\":true"))
            assertTrue(script.contains("\"customCrosshair\":true"))
            send("""{"type":"pageScroll","revision":1,"delta":-64}""")
            assertEquals(64, page.firstVisibleItemScrollOffset)
            send("""{"type":"pageScroll","revision":1,"delta":24}""")
            assertEquals(40, page.firstVisibleItemScrollOffset)
        }
    }

    @Test
    fun theRecentMessageBadgeStaysAfterReadingAndLeavesTheUnreadDotInItsCorner() = withScrollTestClock {
        val alert = TradingNewsStory("alert", TradingNewsChannel.PRICE_ALERT, "BTCUSDT 目标价已到达", 1L, null)
        val hasUnread = mutableStateOf(true)
        val hasRecent = mutableStateOf(true)
        withTradingContent(content = {
            Box(Modifier.size(160.dp, 100.dp)) {
                TradingNewsPreview(listOf(alert), hasUnread = hasUnread.value, hasRecentMessages = hasRecent.value)
            }
        }) { activity, nodes ->
            val recentLabel = activity.getString(R.string.trading_news_recent_message)
            val unreadLabel = activity.getString(R.string.trading_news_unread)
            val badge = nodes.text(recentLabel).boundsInWindow
            val news = nodes.text(activity.getString(R.string.trading_news)).boundsInWindow
            assertTrue(badge.bottom < news.top)
            assertTrue(nodes.none { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == alert.title } })
            val preview = nodes.single { it.config.getOrNull(SemanticsProperties.StateDescription) == unreadLabel }.boundsInWindow
            assertTrue(badge.left > preview.center.x)
            val inset = 5.5f * activity.resources.displayMetrics.density
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                assertEquals(0xFFFFC45C.toInt(), bitmap.getPixel((preview.left + inset).toInt(), (preview.top + inset).toInt()))
            } finally {
                bitmap.recycle()
            }

            val host = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView
            hasUnread.value = false
            val readNodes = settledTradingNodes(host)
            assertEquals(badge, readNodes.text(recentLabel).boundsInWindow)
            assertTrue(readNodes.none { it.config.getOrNull(SemanticsProperties.StateDescription) == unreadLabel })

            hasRecent.value = false
            assertTrue(settledTradingNodes(host).none { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == recentLabel }
            })
        }
    }

    @Test
    fun newsDrawerGroupsLocalDatesAndPlacesMinutesBesideHeadlines() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val newestHeadline = "最新消息 A*B"
        val newest = TradingNewsStory(
            "main-1", TradingNewsChannel.MAIN, "  ** $newestHeadline",
            today.atTime(3, 1, 45).atZone(zone).toInstant().toEpochMilli(), "https://example.invalid/main",
        )
        val earlier = TradingNewsStory(
            "tradfi-1", TradingNewsChannel.TRADFI, "当天稍早消息",
            today.atTime(0, 34, 16).atZone(zone).toInstant().toEpochMilli(), "https://example.invalid/brief",
        )
        val longNews = TradingNewsStory(
            "main-2", TradingNewsChannel.MAIN, "这是一条需要多行排版的方程式新闻。".repeat(5),
            today.atTime(0, 12, 6).atZone(zone).toInstant().toEpochMilli(), "https://example.invalid/long",
        )
        val older = TradingNewsStory(
            "tradfi-2", TradingNewsChannel.TRADFI, "前一天的消息",
            yesterday.atTime(23, 54, 16).atZone(zone).toInstant().toEpochMilli(), null,
        )
        var closes = 0
        withTradingContent(content = {
            val drawer = rememberDrawerState(DrawerValue.Open)
            ModalNavigationDrawer(
                drawerState = drawer,
                drawerContent = {
                    ModalDrawerSheet(drawerState = drawer, modifier = Modifier.width(300.dp)) {
                        TradingNewsDrawerContent(
                            listOf(newest, earlier, longNews, older), openedUnread = setOf(newest.key),
                            onOpenContract = {},
                            onClose = { closes++ },
                        )
                    }
                },
            ) { Box(Modifier.fillMaxSize()) }
        }) { activity, nodes ->
            val title = nodes.text(activity.getString(R.string.trading_news))
            assertTrue(title.boundsInWindow.width > 0)
            assertTrue(title.boundsInWindow.left < 16f * activity.resources.displayMetrics.density)
            val todayLabel = activity.getString(R.string.trading_news_today_date, today.format(DateTimeFormatter.ofPattern("MM-dd")))
            val yesterdayLabel = yesterday.format(DateTimeFormatter.ofPattern(if (yesterday.year == today.year) "MM-dd" else "uuuu-MM-dd"))
            val todayBounds = nodes.text(todayLabel).boundsInWindow
            val newestBounds = nodes.text(newestHeadline).boundsInWindow
            val earlierBounds = nodes.text(earlier.title).boundsInWindow
            val yesterdayBounds = nodes.text(yesterdayLabel).boundsInWindow
            assertTrue(title.boundsInWindow.bottom < todayBounds.top)
            assertTrue(todayBounds.bottom <= newestBounds.top)
            assertTrue(newestBounds.bottom < earlierBounds.top)
            val longBounds = nodes.text(longNews.title).boundsInWindow
            assertTrue(earlierBounds.bottom < longBounds.top)
            assertTrue(longBounds.bottom < yesterdayBounds.top)
            assertTrue(yesterdayBounds.bottom <= nodes.text(older.title).boundsInWindow.top)
            val mainTime = nodes.text("03:01")
            val financeTime = nodes.text("00:34")
            val timeBounds = mainTime.boundsInWindow
            assertTrue(timeBounds.right < newestBounds.left)
            assertTrue(timeBounds.top < newestBounds.bottom && timeBounds.bottom > newestBounds.top)
            assertTrue(nodes.text("23:54").boundsInWindow.right < nodes.text(older.title).boundsInWindow.left)
            assertEquals(activity.getString(R.string.trading_news_unread_channel, activity.getString(R.string.trading_news_main)),
                mainTime.config.getOrNull(SemanticsProperties.StateDescription))
            assertEquals(activity.getString(R.string.trading_news_tradfi), financeTime.config.getOrNull(SemanticsProperties.StateDescription))

            fun cardBounds(headline: String) = generateSequence(nodes.text(headline)) { it.parent }
                .first { it.config.getOrNull(SemanticsActions.OnClick) != null }.boundsInWindow

            val firstCard = cardBounds(newestHeadline)
            val secondCard = cardBounds(earlier.title)
            val longCard = cardBounds(longNews.title)
            val cardGap = 4f * activity.resources.displayMetrics.density
            assertTrue(longCard.height > secondCard.height)
            assertEquals(cardGap, secondCard.top - firstCard.bottom, 1f)
            assertEquals(cardGap, longCard.top - secondCard.bottom, 1f)

            assertEquals(TradingBackground, mainTime.textColor())
            assertEquals(TradingColors.onSurfaceVariant, financeTime.textColor())
            assertEquals(Color(0xFFFFC45C), nodes.text(earlier.title).textColor())
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                val inset = 1.5f * activity.resources.displayMetrics.density
                fun timeBackground(node: SemanticsNode): Int = node.boundsInWindow.let { bounds ->
                    bitmap.getPixel((bounds.left + inset).toInt(), bounds.center.y.toInt())
                }
                assertEquals(0xFFFFC45C.toInt(), timeBackground(mainTime))
                assertEquals(TradingColors.surfaceContainer.toArgb(), timeBackground(financeTime))
            } finally {
                bitmap.recycle()
            }
            val texts = nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertEquals(1, texts.count { it == todayLabel })
            assertTrue(texts.none { it.startsWith("方程式") || it.contains("03:01:45") })
            nodes.described(activity.getString(R.string.close_panel)).performClick()
            assertEquals(1, closes)
        }
    }

    @Test
    fun tappingAnAlertCardOpensItsContractAndTappingNewsOpensItsLink() {
        val time = System.currentTimeMillis()
        val alert = TradingNewsStory(
            "instance:1", TradingNewsChannel.PRICE_ALERT, "TQQQ 目标价 47.63 已达到", time, null,
            alertSymbol = "TQQQUSDT",
        )
        val article = TradingNewsStory("news", TradingNewsChannel.MAIN, "最新消息", time - 1000, "https://example.invalid/news")
        val contracts = mutableListOf<String>()
        val links = mutableListOf<String>()
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) { links += uri }
        }
        withTradingContent(content = {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                TradingNewsDrawerContent(listOf(alert, article), onOpenContract = { contracts += it }, onClose = {})
            }
        }) { activity, nodes ->
            assertEquals(Color(0xFF72E3A2), nodes.text(alert.title).textColor())
            assertEquals(Color(0xFFFFC45C), nodes.text(article.title).textColor())
            tap(activity.window.decorView, nodes.text(alert.title).boundsInWindow.center)
            tap(activity.window.decorView, nodes.text(article.title).boundsInWindow.center)
            assertEquals(listOf("TQQQUSDT"), contracts)
            assertEquals(listOf(article.url), links)
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun withScrollTestClock(block: () -> Unit) = WindowRecomposerPolicy.withFactory({ view ->
        view.createLifecycleAwareWindowRecomposer(
            Handler(Looper.getMainLooper()).asCoroutineDispatcher() + AndroidUiFrameClock(Choreographer.getInstance()),
        )
    }, block)

    private fun View.chartWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> children.firstNotNullOfOrNull { it.chartWebView() }
        else -> null
    }

    private fun withTradingContent(
        content: @Composable () -> Unit,
        verify: (ComponentActivity, List<SemanticsNode>) -> Unit,
    ) {
        ShadowChoreographer.setPaused(true)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val host = ComposeView(activity).apply {
                setContent { MaterialTheme(colorScheme = TradingColors, typography = TradingTypography) { content() } }
            }
            activity.setContentView(host)
            controller.visible()
            verify(activity, settledTradingNodes(host))
        } finally {
            controller.pause().stop().destroy()
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun settledTradingNodes(host: ViewGroup, frames: Int = 24): List<SemanticsNode> {
        repeat(frames) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            host.getChildAt(0)?.let { it.javaClass.getMethod("measureAndLayoutForTest").invoke(it) }
        }
        val view = checkNotNull(host.getChildAt(0))
        val owner = view.javaClass.getMethod("getSemanticsOwner").invoke(view) as SemanticsOwner
        return descendants(owner.unmergedRootSemanticsNode).toList()
    }

    private fun List<SemanticsNode>.text(value: String) = first { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true
    }

    private fun SemanticsNode.textColor(): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
        return layouts.single().layoutInput.style.color
    }

    private fun List<SemanticsNode>.described(label: String) = first {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    }

    private fun SemanticsNode.performClick() {
        val click = generateSequence(this) { it.parent }
            .firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick)?.action }
        assertTrue(click())
    }

    private fun descendants(node: SemanticsNode): Sequence<SemanticsNode> = sequence {
        yield(node)
        for (child in node.children) yieldAll(descendants(child))
    }

    private fun tap(view: View, point: Offset) {
        val time = SystemClock.uptimeMillis()
        dispatchTouch(view, time, MotionEvent.ACTION_DOWN, point)
        dispatchTouch(view, time, MotionEvent.ACTION_UP, point)
    }

    private fun drag(view: View, start: Offset, end: Offset) {
        val looper = shadowOf(Looper.getMainLooper())
        looper.idleFor(Duration.ofMillis(16))
        val time = SystemClock.uptimeMillis()
        dispatchTouch(view, time, MotionEvent.ACTION_DOWN, start)
        for (step in 1..4) {
            looper.idleFor(Duration.ofMillis(16))
            dispatchTouch(view, time, MotionEvent.ACTION_MOVE, start + (end - start) * (step / 4f))
        }
        looper.idleFor(Duration.ofMillis(130))
        dispatchTouch(view, time, MotionEvent.ACTION_UP, end)
        looper.idleFor(Duration.ofMillis(150))
    }

    private fun dispatchTouch(view: View, down: Long, action: Int, point: Offset) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
        try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }
}
