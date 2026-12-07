package com.txl.mebot.ui.trading

import android.content.ContextWrapper
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.txl.mebot.R
import com.txl.mebot.data.local.TradingClosedPosition
import com.txl.mebot.data.local.TradingFill
import com.txl.mebot.data.trading.DrawingTool
import com.txl.mebot.data.trading.TradingAccountKind
import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingExitKind
import com.txl.mebot.data.trading.TradingExitLevel
import com.txl.mebot.data.trading.TradingInterval
import com.txl.mebot.data.trading.TradingPositionDetails
import com.txl.mebot.data.trading.TradingPositionKey
import com.txl.mebot.data.trading.TradingPositionPlan
import com.txl.mebot.data.trading.TradingStopProtection
import com.txl.mebot.data.trading.TradingTrend
import com.txl.mebot.data.trading.fillsForCurrentPositions
import com.txl.mebot.data.trading.formatHoldingTime
import com.txl.mebot.data.trading.formatTimeSinceClose
import com.txl.mebot.data.trading.holdingMinutesAt
import com.txl.mebot.data.trading.initialStopPlanKeys
import com.txl.mebot.data.trading.observeHoldingMinutes
import com.txl.mebot.data.trading.parsePositionPlanPrice
import com.txl.mebot.ui.common.BotNavigationButton
import com.txl.mebot.ui.common.hapticAction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.channels.ReceiveChannel

private val ChartControlsMinHeight = 36.dp
internal val TradingControlGold = Color(0xFFFFC45C)
internal val MainChartIntervals = listOf(
    TradingInterval.H1, TradingInterval.H4, TradingInterval.D1,
    TradingInterval.D3, TradingInterval.W1, TradingInterval.MONTH1,
)

@Composable
internal fun rememberTradingViewModel(): TradingViewModel {
    val context = LocalContext.current
    val owner = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ComponentActivity>().first()
    }
    return remember(owner) { ViewModelProvider(owner)[TradingViewModel::class.java] }
}

@Composable
internal fun TradingRoute(backEvents: ReceiveChannel<Unit>, onReturnHome: () -> Unit) {
    val model = rememberTradingViewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val moveStopRequired by model.moveStopRequired.collectAsStateWithLifecycle(initialValue = false)
    val pageState = if (moveStopRequired) state.copy(stopProtection = TradingStopProtection.MOVE_STOP_REQUIRED) else state
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> model.setVisible(true)
                Lifecycle.Event.ON_STOP -> model.setVisible(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            model.setVisible(false)
        }
    }
    MaterialTheme(colorScheme = TradingColors, typography = TradingTypography) {
        TradingDrawer(
            model, pageState.contract, pageState.displayPrice, pageState.quote, pageState.openPositionSymbols, backEvents,
            marketMasked = pageState.stopProtection.masksMarket,
        ) { openContracts, openNews ->
            TradingPage(pageState, model, onReturnHome, openContracts, openNews)
        }
    }
}

@Composable
private fun TradingPage(
    state: TradingState,
    model: TradingViewModel,
    onReturnHome: () -> Unit,
    onOpenContracts: () -> Unit,
    onOpenNews: () -> Unit,
) {
    val contract = state.contract
    val lastAccountClose by model.lastAccountClose.collectAsStateWithLifecycle(initialValue = null)
    val weeklyOpeningCount by model.weeklyOpeningCount.collectAsStateWithLifecycle(initialValue = null)
    val yuanRate by model.yuanRate.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val window = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ComponentActivity>().firstOrNull()?.window
    }
    val overviewCapture = remember { TradingOverviewCapture() }
    val reasonEditorFocus = remember { TradingReasonEditorFocus() }
    var tool by remember(contract, state.interval) { mutableStateOf<DrawingTool?>(null) }
    var showLines by remember(contract) { mutableStateOf(false) }
    var editingPosition by remember(contract) { mutableStateOf<TradingPositionKey?>(null) }
    var reviewingPosition by remember(contract) { mutableStateOf<TradingClosedPosition?>(null) }
    var showTrend by rememberSaveable(contract) { mutableStateOf(false) }
    var showNote by rememberSaveable { mutableStateOf(false) }
    var showPriceAlerts by rememberSaveable(contract.symbol) { mutableStateOf(false) }
    var priceAxisInverted by rememberSaveable { mutableStateOf(false) }
    val chartFills = remember(state.fillScope, state.fills, state.positions) { state.chartFills() }
    val chartLevels = remember(contract.symbol, state.positions, state.positionPlans, state.binanceExitLevels, state.pendingOrders) {
        state.chartPositionLevels()
    }
    val marketMasked = state.stopProtection.masksMarket
    var selectedTrades by remember(contract, state.fillScope) { mutableStateOf(emptyList<Long>()) }
    val listState = rememberLazyListState()
    LaunchedEffect(contract) { listState.scrollToItem(0) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            model.dismissNotice()
        }
    }

    Scaffold(
        modifier = Modifier.finishReasonEditingOnOutsideTouch(reasonEditorFocus),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            val chartHeight = (maxHeight * 0.63f).coerceIn(310.dp, 620.dp) * 0.8f
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().onGloballyPositioned { overviewCapture.header = it }) {
                    key(contract.symbol) {
                        val iconPath by remember(model) { model.observeCustomContractIcon(contract.symbol) }
                            .collectAsStateWithLifecycle(initialValue = null)
                        TradingHeader(state, onReturnHome, onOpenContracts, customIconPath = iconPath)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize()
                        .onGloballyPositioned { overviewCapture.viewport = it }
                        .drawWithContent {
                            val bottom = overviewCapture.viewportClipBottom()
                            if (bottom == null) drawContent()
                            else clipRect(bottom = bottom) { this@drawWithContent.drawContent() }
                        },
                    contentPadding = PaddingValues(bottom = 20.dp),
                ) {
                    item(key = "market-overview") {
                        Column(Modifier.fillMaxWidth().onGloballyPositioned { overviewCapture.overview = it }) {
                            val latestNews by model.latestNews.collectAsStateWithLifecycle(initialValue = emptyList())
                            val hasUnreadNews by model.hasUnreadNews.collectAsStateWithLifecycle(initialValue = false)
                            val hasRecentMessages by model.hasRecentMessages.collectAsStateWithLifecycle(initialValue = false)
                            val pushStatus by model.pushStatus.collectAsStateWithLifecycle()
                            TradingNoteAndNews(
                                state.note, latestNews, onOpenNews = onOpenNews, onEdit = { showNote = true },
                                hasUnreadNews = hasUnreadNews,
                                hasRecentMessages = hasRecentMessages,
                            )
                            key(contract.symbol) {
                                val hasActiveAlerts by remember(model) {
                                    model.priceAlerts.hasActiveAlerts(contract.symbol)
                                }.collectAsStateWithLifecycle(initialValue = false)
                                val holdings = state.positions.orEmpty().filter { it.key.symbol == contract.symbol }
                                TradingChartActions(
                                    contract = contract,
                                    trend = state.trend,
                                    fillScope = state.fillScope,
                                    hasActiveAlerts = hasActiveAlerts,
                                    hasPosition = holdings.isNotEmpty() || contract.symbol in state.openPositionSymbols,
                                    holdingOpenedAt = holdings.mapNotNull { it.openingFill?.time }.minOrNull(),
                                    lastClosedAt = lastAccountClose,
                                    weeklyOpeningCount = weeklyOpeningCount,
                                    pushStatus = pushStatus,
                                    onShowTrend = { showTrend = true },
                                    onCycleFillScope = model::cycleFillScope,
                                    onShowPriceAlerts = { showPriceAlerts = true },
                                    onRetryPush = model::retryPushConnection,
                                )
                            }
                            state.marketProblem?.let {
                                Text(
                                    it.message,
                                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            ChartControls(
                                interval = state.interval,
                                pendingInterval = state.pendingInterval,
                                tool = tool,
                                priceAxisInverted = priceAxisInverted,
                                canDraw = !marketMasked && (state.bars.isNotEmpty() || state.tick != null),
                                hasLines = !marketMasked && state.lines.isNotEmpty(),
                                onInterval = { tool = null; model.selectInterval(it) },
                                onTogglePriceAxis = { priceAxisInverted = !priceAxisInverted },
                                onTool = { tool = it },
                                onShowLines = { showLines = true },
                            )
                            Surface(color = TradingChartBackground) {
                                TradingChart(
                                    contract = contract,
                                    interval = state.interval,
                                    bars = state.bars,
                                    tick = state.tick,
                                    lines = state.lines,
                                    tool = tool.takeUnless { marketMasked },
                                    fills = chartFills,
                                    onFill = { selectedTrades = it },
                                    onLine = { kind, points ->
                                        if (tool == kind) {
                                            tool = null
                                            model.addLine(contract, kind, points)
                                        }
                                    },
                                    onMoveLine = model::moveLine,
                                    onOlder = { symbol, interval, before -> model.older(symbol, interval, before, mainChart = true) },
                                    modifier = Modifier.fillMaxWidth().height(chartHeight),
                                    initialRightMarginFraction = 0.25,
                                    referencePrice = state.displayPrice,
                                    positionLevels = chartLevels,
                                    initialBarSpace = model.chartBarSpace,
                                    onBarSpaceChanged = model::saveChartBarSpace,
                                    priceAxisInverted = priceAxisInverted,
                                    scrollPageVertically = true,
                                    showCrosshairPriceChange = true,
                                    stopProtection = state.stopProtection,
                                ) {
                                    if (state.bars.isEmpty() && state.tick == null) {
                                        Text(
                                            if (state.loading) "正在获取 K 线…" else "暂无 K 线",
                                            Modifier.align(Alignment.Center),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            TradingFearGreedRow(state.fearGreed)
                        }
                    }
                    item {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        PositionStatus(state)
                    }
                    items(state.positions.orEmpty(), key = { it.position.side }) { position ->
                        val animateBorder by remember(listState, position.position.side) {
                            derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.key == position.position.side } }
                        }
                        TradingPositionCard(
                            contract, position, state.initialStopLossFor(position), state.markPrice,
                            openingReason = state.openingReasonFor(position),
                            editorFocus = reasonEditorFocus,
                            animateBorder = animateBorder,
                            binanceExitLevels = state.binanceExitLevelsFor(position),
                            onSaveOpeningReason = { reason, onSaved -> model.saveOpeningReason(position, reason, onSaved) },
                        ) {
                            editingPosition = position.key
                        }
                    }
                    item(key = "position-history-title") {
                        TradingPositionHistoryHeading(state.historySummary, yuanRate)
                    }
                    if (state.closedPositions.isEmpty()) item(key = "position-history-empty") {
                        Text(
                            stringResource(R.string.trading_history_empty),
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(
                        state.closedPositions,
                        key = { "history:${it.scope}:${it.positionSide}:${it.closingTradeId}" },
                    ) { position ->
                        TradingClosedPositionCard(position, yuanRate) { reviewingPosition = position }
                    }
                    if (state.hasMoreClosedPositions) {
                        item(key = "position-history-more") {
                            TextButton(
                                onClick = hapticAction(model::showMoreClosedPositions),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.trading_history_more)) }
                        }
                    }
                }
            }
        }
    }

    reviewingPosition?.let { position ->
        TradingPositionReviewDialog(
            contract, position, state.interval, model,
            onDismiss = { reviewingPosition = null }, stopProtection = state.stopProtection,
        )
    }
    if (selectedTrades.isNotEmpty() && !marketMasked) {
        val fills = remember(selectedTrades, chartFills) {
            val ids = selectedTrades.toSet()
            chartFills.filter { it.tradeId in ids }
        }
        if (fills.isNotEmpty()) {
            TradingFillDialog(
                contract, fills, onDismiss = { selectedTrades = emptyList() }, yuanRate = yuanRate, onSave = model::saveReason,
            )
        }
    }
    editingPosition?.let { selected ->
        state.positions.orEmpty().find { it.key == selected || it.snapshotKey == selected }?.let { position ->
            key(selected) {
                val positionAlerts by remember(model, position.key, position.openingFill?.time) {
                    model.priceAlerts.positionRules(position)
                }.collectAsStateWithLifecycle(initialValue = null)
                TradingPositionPlanEditor(
                    position = position.position,
                    plan = state.planFor(position),
                    alerts = positionAlerts,
                    onDismiss = { editingPosition = null },
                    onSave = { stop, target -> model.savePositionPlan(position.key, stop, target) },
                    onSetAlert = { choice, stop -> model.setPositionAlert(position.key, choice, stop) },
                    onCancelAlert = model::cancelPositionAlert,
                )
            }
        }
    }
    if (showTrend && state.trend?.isSuccess == true) {
        TradingTrendEditor(
            state.trend.getOrNull(), onDismiss = { showTrend = false },
            onSave = model::saveTrend,
        )
    }
    if (showNote && state.note != null) {
        TradingNoteEditor(
            contract = contract,
            interval = state.interval,
            note = state.note,
            onDismiss = { showNote = false },
            onSave = model::saveNote,
            onCapture = {
                if (marketMasked || state.bars.isEmpty() && state.tick == null) null
                else window?.let { overviewCapture.png(it, listState) }
            },
        )
    }
    if (showPriceAlerts) {
        TradingPriceAlertsDialog(contract, model.priceAlerts) { showPriceAlerts = false }
    }
    if (showLines && !marketMasked) {
        TradingLinesDialog(contract, state.lines, onDismiss = { showLines = false }) { id -> model.deleteLine(contract, id) }
    }
}

@Composable
internal fun TradingChartActions(
    contract: TradingContract,
    trend: Result<TradingTrend?>?,
    fillScope: TradingFillScope,
    hasActiveAlerts: Boolean,
    pushStatus: TradingPushStatus,
    onShowTrend: () -> Unit,
    onCycleFillScope: () -> Unit,
    onShowPriceAlerts: () -> Unit,
    onRetryPush: () -> Unit,
    modifier: Modifier = Modifier,
    hasPosition: Boolean = false,
    holdingOpenedAt: Long? = null,
    lastClosedAt: Long? = null,
    weeklyOpeningCount: Int? = null,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TradingTrendButton(trend, onClick = onShowTrend, modifier = Modifier.fillMaxHeight())
                TradingFillScopeButton(fillScope, onClick = onCycleFillScope, modifier = Modifier.fillMaxHeight())
                TradingPriceAlertButton(hasActiveAlerts, modifier = Modifier.fillMaxHeight(), onClick = onShowPriceAlerts)
                TradingBinanceTradeButton(contract, modifier = Modifier.fillMaxHeight())
            }
            TradingPushStatusButton(pushStatus, onRetryPush, modifier = Modifier.fillMaxHeight())
        }
        TradingPositionTimeRow(hasPosition, if (hasPosition) holdingOpenedAt else lastClosedAt, weeklyOpeningCount)
    }
}

@Composable
private fun TradingPositionTimeRow(hasPosition: Boolean, startedAt: Long?, weeklyOpeningCount: Int?) {
    val label = if (hasPosition) R.string.trading_position_holding_time else R.string.trading_position_time_since_close
    val duration = if (startedAt == null) {
        stringResource(if (hasPosition) R.string.trading_position_duration_unknown else R.string.trading_position_no_close_record)
    } else key(startedAt) {
        val updates = remember { observeHoldingMinutes(startedAt) }
        val minutes by updates.collectAsStateWithLifecycle(initialValue = holdingMinutesAt(startedAt, System.currentTimeMillis()))
        if (hasPosition) formatHoldingTime(minutes) else formatTimeSinceClose(minutes)
    }
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(label), style = style, color = colors.onSurfaceVariant)
            Text(duration, style = style.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold)
        }
        Text(
            if (weeklyOpeningCount == null) stringResource(R.string.trading_weekly_opening_count_unknown)
            else stringResource(R.string.trading_weekly_opening_count, weeklyOpeningCount),
            style = style.copy(fontFeatureSettings = "tnum"),
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun TradingPushStatusButton(
    status: TradingPushStatus,
    onRetry: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (label, color) = when (status) {
        TradingPushStatus.CHECKING -> R.string.trading_push_checking to colors.onSurfaceVariant
        TradingPushStatus.CONNECTED -> R.string.trading_push_connected to TradingUp
        TradingPushStatus.OFFLINE -> R.string.trading_push_offline to TradingDown
        TradingPushStatus.UNCONFIRMED -> R.string.trading_push_unconfirmed to TradingDown
        TradingPushStatus.NOT_CONFIGURED -> R.string.trading_push_not_configured to colors.onSurfaceVariant
    }
    val button = if (status != TradingPushStatus.NOT_CONFIGURED) {
        val shape = RoundedCornerShape(5.dp)
        Modifier.clip(shape).clickable(
            enabled = status.canRetry,
            onClickLabel = stringResource(R.string.trading_push_retry_action),
            role = Role.Button,
            onClick = hapticAction(onRetry),
        ).background(color.copy(alpha = 0.08f))
            .border(1.dp, color.copy(alpha = 0.32f), shape)
    } else Modifier
    Box(modifier.then(button).padding(horizontal = 6.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Text(
            stringResource(label), style = MaterialTheme.typography.labelSmall,
            color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TradingFillScopeButton(scope: TradingFillScope, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val status = stringResource(scope.label)
    val borderColor = when (scope) {
        TradingFillScope.ALL -> colors.primary
        TradingFillScope.CURRENT -> TradingUp
        TradingFillScope.HIDDEN -> Color(0xFF55575C)
    }
    val styledLabel = remember {
        buildAnnotatedString {
            append("B/S")
            addStyle(SpanStyle(color = TradingUp), 0, 1)
            addStyle(SpanStyle(color = TradingDown), 2, 3)
        }
    }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Surface(
            onClick = hapticAction(onClick),
            modifier = modifier.widthIn(min = 40.dp).semantics { stateDescription = status },
            shape = RoundedCornerShape(6.dp),
            color = colors.primaryContainer,
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    styledLabel,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun TradingPriceAxisButton(inverted: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val status = stringResource(if (inverted) R.string.trading_price_axis_inverted else R.string.trading_price_axis_normal)
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Surface(
            onClick = hapticAction(onClick),
            modifier = modifier.widthIn(min = 32.dp).semantics { stateDescription = status },
            shape = RoundedCornerShape(6.dp),
            color = if (inverted) colors.primaryContainer else colors.surfaceVariant,
            contentColor = if (inverted) TradingDown else TradingUp,
        ) {
            Box(Modifier.padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_trading_price_axis),
                    contentDescription = stringResource(R.string.trading_price_axis_toggle),
                    modifier = Modifier.size(18.dp).scale(scaleX = 1f, scaleY = if (inverted) -1f else 1f),
                )
            }
        }
    }
}

@Composable
internal fun TradingHeader(
    state: TradingState,
    onReturnHome: () -> Unit,
    onOpenContracts: () -> Unit,
    customIconPath: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val candle = state.tick ?: state.bars.lastOrNull()
    val price = state.displayPrice?.let { formatPrice(it, state.contract.priceDecimals) } ?: "—"
    val priceStyle = MaterialTheme.typography.headlineSmall.copy(
        fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum",
    )
    val priceMask = state.stopProtection.marketMaskMessage(chart = false)
    val priceColor = when {
        candle == null || candle.close == candle.open -> colors.onSurface
        candle.close > candle.open -> TradingUp
        else -> TradingDown
    }
    val chooseContract = stringResource(R.string.trading_choose_contract)

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(
            modifier = Modifier.weight(1f)
                .clickable(
                    role = Role.Button, onClickLabel = chooseContract, onClick = hapticAction(onOpenContracts),
                )
                .padding(top = 4.dp, end = 10.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.defaultMinSize(minHeight = 40.dp).padding(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ContractIcon(state.contract, customIconPath)
                Text(
                    state.contract.symbol,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            if (priceMask == null) {
                Text(price, style = priceStyle, color = priceColor, maxLines = 1)
            } else {
                Box(Modifier.clipToBounds(), contentAlignment = Alignment.Center) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Text(
                            price, Modifier.blur(14.dp).alpha(0.34f).clearAndSetSemantics { },
                            style = priceStyle, color = priceColor, maxLines = 1,
                        )
                    }
                    Text(
                        stringResource(priceMask), Modifier.padding(vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        color = state.stopProtection.warningColor ?: colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        BotNavigationButton(
            R.drawable.ic_home, R.string.return_home, colors.surfaceContainer, colors.onSurface,
            onClick = onReturnHome,
        )
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
internal fun ChartControls(
    interval: TradingInterval,
    pendingInterval: TradingInterval?,
    tool: DrawingTool?,
    priceAxisInverted: Boolean,
    canDraw: Boolean,
    hasLines: Boolean,
    onInterval: (TradingInterval) -> Unit,
    onTogglePriceAxis: () -> Unit,
    onTool: (DrawingTool?) -> Unit,
    onShowLines: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val isDrawing = tool != null
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup()) {
            MainChartIntervals.forEach { item ->
                val label = if (item.chartSpan == "hour") item.apiValue else item.label
                TradingTab(
                    label, selected = interval == item, loading = pendingInterval == item,
                    extraHorizontalPadding = 4.dp,
                ) { onInterval(item) }
            }
        }
        TradingPriceAxisButton(
            priceAxisInverted, onClick = onTogglePriceAxis,
            modifier = Modifier.padding(horizontal = 2.dp).height(ChartControlsMinHeight - 8.dp),
        )
        Box {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                IconButton(
                    onClick = { if (isDrawing) onTool(null) else expanded = true },
                    modifier = Modifier.size(width = 44.dp, height = ChartControlsMinHeight),
                    enabled = isDrawing || canDraw || hasLines,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                ) {
                    Icon(
                        painterResource(if (isDrawing) R.drawable.ic_close else R.drawable.ic_trading_edit),
                        stringResource(if (isDrawing) R.string.trading_chart_cancel_draw else R.string.trading_chart_draw),
                        Modifier.size(19.dp),
                    )
                }
            }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                DrawingTool.entries.forEach { item ->
                    DropdownMenuItem(
                        text = { Text(item.label) }, enabled = canDraw,
                        onClick = { expanded = false; onTool(item) },
                    )
                }
                if (hasLines) {
                    DropdownMenuItem(text = { Text("已保存的线") }, onClick = { expanded = false; onShowLines() })
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun TradingTab(
    label: String,
    selected: Boolean,
    loading: Boolean,
    extraHorizontalPadding: Dp = 0.dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.defaultMinSize(minHeight = ChartControlsMinHeight)
            .selectable(selected, role = Role.Tab, onClick = hapticAction(onClick))
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            modifier = Modifier.defaultMinSize(minWidth = 30.dp + extraHorizontalPadding * 2)
                .background(if (selected) TradingControlGold else Color.Transparent, RoundedCornerShape(4.dp))
                .padding(horizontal = 2.dp + extraHorizontalPadding, vertical = 2.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) TradingBackground else colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (loading) {
            LinearProgressIndicator(Modifier.align(Alignment.BottomCenter).size(16.dp, 2.dp))
        }
    }
}

@Composable
private fun PositionStatus(state: TradingState) {
    val problem = state.positionsProblem
    val label = when {
        problem != null -> problem.message
        !state.connected -> stringResource(R.string.trading_binance_disconnected)
        state.positions == null -> "正在读取持仓…"
        state.positions.isEmpty() -> "暂无持仓"
        state.binanceExitLevels?.isFailure == true -> stringResource(R.string.trading_binance_exit_levels_unavailable)
        state.accountKind == TradingAccountKind.LEAD -> stringResource(R.string.trading_lead_position_source)
        else -> return
    }
    val colors = MaterialTheme.colorScheme
    Text(
        label,
        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        style = MaterialTheme.typography.bodySmall,
        color = if (problem == null) colors.onSurfaceVariant else colors.error,
    )
}

private fun TradingState.planFor(position: TradingPositionDetails): TradingPositionPlan =
    positionPlans[position.key] ?: positionPlans[position.snapshotKey] ?: TradingPositionPlan()

internal fun TradingState.initialStopLossFor(position: TradingPositionDetails): String? =
    initialStopPlanKeys(position.key, position.snapshotKey).firstNotNullOfOrNull { positionPlans[it]?.stopLoss }

private fun TradingState.openingReasonFor(position: TradingPositionDetails): String? {
    val saved = positionPlans[position.snapshotKey]?.reasons?.opening ?: positionPlans[position.key]?.reasons?.opening
    val opening = position.openingFill?.let { anchor ->
        fills.firstOrNull { it.scope == anchor.scope && it.symbol == anchor.symbol && it.tradeId == anchor.tradeId } ?: anchor
    }
    return saved ?: opening?.reason
}

private fun TradingState.binanceExitLevelsFor(position: TradingPositionDetails): List<TradingExitLevel> =
    binanceExitLevels?.getOrNull()?.get(position.snapshotKey).orEmpty()

internal fun TradingState.chartFills(): List<TradingFill> = when (fillScope) {
    TradingFillScope.ALL -> fills
    TradingFillScope.CURRENT -> fillsForCurrentPositions(fills, positions.orEmpty())
    TradingFillScope.HIDDEN -> emptyList()
}

internal fun TradingState.chartPositionLevels(): List<TradingChartPositionLevel> = buildList {
    for (order in pendingOrders) {
        val price = order.price?.takeIf { order.symbol == contract.symbol } ?: continue
        val exit = order.exitKind
        val kind = when (exit) {
            TradingExitKind.STOP_LOSS -> TradingChartPositionLevelKind.STOP_LOSS
            TradingExitKind.TAKE_PROFIT -> TradingChartPositionLevelKind.TAKE_PROFIT
            null -> when {
                order.type == "TRAILING_STOP_MARKET" -> TradingChartPositionLevelKind.TRAILING_STOP
                order.side == "BUY" -> TradingChartPositionLevelKind.BUY_ORDER
                else -> TradingChartPositionLevelKind.SELL_ORDER
            }
        }
        val side = if (exit == null) null else if (order.side == "SELL") "LONG" else "SHORT"
        add(TradingChartPositionLevel(price, side, kind))
    }
    for (details in positions.orEmpty()) {
        if (details.key.symbol != contract.symbol) continue
        val position = details.position
        val exchangeLevels = binanceExitLevelsFor(details)
        for (level in exchangeLevels) {
            val kind = when (level.kind) {
                TradingExitKind.STOP_LOSS -> TradingChartPositionLevelKind.STOP_LOSS
                TradingExitKind.TAKE_PROFIT -> TradingChartPositionLevelKind.TAKE_PROFIT
            }
            add(TradingChartPositionLevel(level.price, position.side, kind))
        }
        if (none { it.side == position.side && it.kind == TradingChartPositionLevelKind.STOP_LOSS }) {
            val stop = planFor(details).stopLoss?.let(::parsePositionPlanPrice) ?: continue
            add(TradingChartPositionLevel(stop.stripTrailingZeros().toPlainString(), position.side, TradingChartPositionLevelKind.PLAN_STOP_LOSS))
        }
    }
}.distinct()

internal fun formatPrice(value: Double, decimals: Int = 2): String =
    String.format(Locale.getDefault(), "%,.${decimals}f", value)

internal fun formatPrice(value: String, decimals: Int = 2): String =
    value.toDoubleOrNull()?.let { formatPrice(it, decimals) } ?: value
internal fun String.trimDecimal(): String = toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: this

internal fun formatTradeTime(time: Long): String =
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.getDefault()).withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(time))
