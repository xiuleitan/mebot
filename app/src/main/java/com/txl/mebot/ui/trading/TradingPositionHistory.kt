package com.txl.mebot.ui.trading

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.txl.mebot.R
import com.txl.mebot.data.local.TradingCandle
import com.txl.mebot.data.local.TradingClosedPosition
import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingHistory
import com.txl.mebot.data.trading.TradingHistorySummary
import com.txl.mebot.data.trading.TradingInterval
import com.txl.mebot.data.trading.TradingPositionReview
import com.txl.mebot.data.trading.TradingReviewOrder
import com.txl.mebot.data.trading.TradingReviewSnapshot
import com.txl.mebot.data.trading.TradingStopProtection
import com.txl.mebot.data.trading.TradingTrendDirection
import com.txl.mebot.data.trading.TradingYuanRate
import com.txl.mebot.data.trading.coversCandle
import com.txl.mebot.data.trading.reviewOrders
import com.txl.mebot.data.trading.tradingProblem
import com.txl.mebot.ui.common.hapticAction
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private val HistoryTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val ReviewIntervals = listOf(
    TradingInterval.M1, TradingInterval.M5, TradingInterval.M15, TradingInterval.H1,
    TradingInterval.H4, TradingInterval.D1,
)

private data class ReviewChartData(val bars: List<TradingCandle>, val snapshot: TradingReviewSnapshot)

@Composable
internal fun TradingPositionHistoryHeading(summary: TradingHistorySummary?, yuanRate: TradingYuanRate? = null) {
    val typography = MaterialTheme.typography
    val netPnl = summary?.netPnl
    val winRate = summary?.winRatePercent?.let { String.format(Locale.getDefault(), "%.1f%%", it) } ?: "—"
    val valueStyle = typography.labelLarge.copy(fontFeatureSettings = "tnum")
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.trading_history_title),
            modifier = Modifier.semantics { heading() },
            style = typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            stringResource(
                R.string.trading_history_net_pnl,
                netPnl?.let { formatTradingMoney(it, yuanRate, showPositiveSign = true) } ?: "—",
            ),
            style = valueStyle,
            color = pnlColor(netPnl),
        )
        Text(
            stringResource(R.string.trading_history_win_rate, winRate),
            style = valueStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun TradingClosedPositionCard(position: TradingClosedPosition, yuanRate: TradingYuanRate? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val pnl = position.realizedPnl.toBigDecimal()
    val trend = TradingTrendDirection.entries.firstOrNull { it.name == position.trendAtOpen }

    Surface(
        onClick = hapticAction(onClick),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF23272F),
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(position.sideLabel),
                        style = typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (position.side == "LONG") TradingUp else TradingDown,
                    )
                    Text(
                        stringResource(R.string.trading_history_trend, trend?.let { stringResource(it.label) }
                            ?: stringResource(R.string.trading_position_unrecorded)),
                        style = typography.bodySmall,
                        color = trend?.accentColor() ?: colors.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(
                        R.string.trading_history_realized_pnl,
                        formatTradingMoney(pnl, yuanRate, showPositiveSign = true),
                    ),
                    modifier = Modifier.widthIn(max = 150.dp),
                    style = typography.labelLarge,
                    color = pnlColor(pnl),
                    textAlign = TextAlign.End,
                )
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    if (position.openingKnown) stringResource(R.string.trading_history_opened, historyTime(position.firstTradeAt))
                    else stringResource(R.string.trading_history_incomplete),
                    Modifier.padding(end = 6.dp),
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.trading_history_closed, historyTime(position.closedAt)),
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun TradingPositionReviewDialog(
    contract: TradingContract,
    position: TradingClosedPosition,
    initialInterval: TradingInterval,
    model: TradingViewModel,
    onDismiss: () -> Unit,
    stopProtection: TradingStopProtection = TradingStopProtection.CLEAR,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val scope = rememberCoroutineScope()
    val fillScroll = rememberLazyListState()
    val reasonEditorFocus = remember { TradingReasonEditorFocus() }
    var savedClosingReason by remember(position) { mutableStateOf<String?>(null) }
    var interval by remember(position) { mutableStateOf(initialInterval.takeIf { it in ReviewIntervals } ?: TradingInterval.H1) }
    var amountsInUsdt by remember(position) { mutableStateOf(false) }
    var selected by remember(position) { mutableStateOf(position.firstTradeId) }
    var focusRequest by remember(position) { mutableIntStateOf(0) }
    val positionRange = remember(position) {
        (position.firstTradeAt..position.closedAt).takeIf { position.openingKnown && !it.isEmpty() }
    }
    val review by produceState<Result<TradingPositionReview>?>(null, position) {
        value = loadReview { model.positionReview(position) }
    }
    val fills = review?.getOrNull()?.fills.orEmpty()
    val orders = remember(fills) { reviewOrders(fills) }
    val fillQuantityLabels = remember(orders, amountsInUsdt) {
        orders.associate { it.first.tradeId to it.quantityLabel(amountsInUsdt) }
    }
    val focus = fills.firstOrNull { it.tradeId == selected }?.time ?: position.firstTradeAt
    val openedAt = remember(contract, position) { System.currentTimeMillis() }
    val snapshots = remember(contract, position) { mutableMapOf<TradingInterval, TradingReviewSnapshot>() }
    var retry by remember(position) { mutableStateOf(0) }
    var candles by remember(contract, position, interval) { mutableStateOf<Result<ReviewChartData>?>(null) }
    var laterUnavailable by remember(contract, position, interval) { mutableStateOf(false) }
    LaunchedEffect(contract, position, interval, focus, retry, stopProtection.masksMarket) {
        if (stopProtection.masksMarket) return@LaunchedEffect
        if (candles?.getOrNull()?.bars?.coversCandle(interval, focus) != true) {
            candles = null
            laterUnavailable = false
            val loaded = loadReview {
                val snapshot = snapshots[interval] ?: model.reviewSnapshot(contract, interval, openedAt).also {
                    ensureActive()
                    if (it.problem == null) snapshots[interval] = it
                }
                ReviewChartData(model.candlesForReview(contract, interval, focus, snapshot), snapshot)
            }
            ensureActive()
            candles = loaded
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(0.94f).fillMaxHeight(0.88f)
                .finishReasonEditingOnOutsideTouch(reasonEditorFocus),
            shape = RoundedCornerShape(10.dp),
            color = TradingBackground,
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.trading_history_review_title, contract.symbol, stringResource(position.sideLabel)),
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    IconButton(onClick = hapticAction(onDismiss)) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close_panel), Modifier.size(20.dp))
                    }
                }
                TradingReviewChartControls(
                    interval = interval,
                    amountsInUsdt = amountsInUsdt,
                    onSelect = { interval = it },
                    onToggleUnit = { amountsInUsdt = !amountsInUsdt },
                )
                HorizontalDivider(color = colors.outlineVariant)
                Surface(Modifier.fillMaxWidth().weight(1.4f), color = TradingChartBackground) {
                    val data = candles?.getOrNull()
                    if (data != null) {
                        TradingChart(
                            contract = contract,
                            interval = interval,
                            bars = data.bars,
                            tool = null,
                            fills = fills,
                            onFill = { ids ->
                                val index = orders.indexOfFirst { order -> order.fills.any { it.tradeId in ids } }
                                if (index >= 0) {
                                    selected = orders[index].fills.first { it.tradeId in ids }.tradeId
                                    scope.launch { fillScroll.animateScrollToItem(index + 1) }
                                }
                            },
                            onLine = { _, _ -> },
                            onOlder = { symbol, period, before -> model.older(symbol, period, before) },
                            onNewer = { symbol, period, after ->
                                val result = loadReview { model.laterReviewCandles(symbol, period, after, data.snapshot) }
                                laterUnavailable = result.isFailure
                                result.getOrElse { TradingHistory(emptyList(), hasLater = true) }
                            },
                            modifier = Modifier.fillMaxSize(),
                            focusTime = focus,
                            focusRequest = focusRequest,
                            positionRange = positionRange,
                            fillQuantityLabels = fillQuantityLabels,
                            hasLater = data.snapshot.hasNewerThan(data.bars.last().time),
                            stopProtection = stopProtection,
                        ) {
                            if (laterUnavailable || data.snapshot.problem != null) {
                                Text(
                                    stringResource(
                                        if (laterUnavailable) R.string.trading_history_later_unavailable
                                        else R.string.trading_history_latest_unavailable,
                                    ),
                                    Modifier.align(Alignment.BottomEnd).background(TradingChartBackground).padding(5.dp),
                                    style = typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    } else if (stopProtection.masksMarket) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            ChartProtectionNotice(stopProtection)
                        }
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    (candles?.exceptionOrNull() as? Exception)?.tradingProblem()?.message
                                        ?: stringResource(R.string.trading_history_chart_loading),
                                    style = typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                                if (candles?.isFailure == true) {
                                    TextButton(onClick = { retry++ }) { Text(stringResource(R.string.retry)) }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    state = fillScroll,
                ) {
                    item(key = "review-order-heading") {
                        val loaded = review?.getOrNull()
                        loaded?.let {
                            TradingReviewReasons(
                                it.reasons.copy(closing = savedClosingReason ?: it.reasons.closing),
                                reasonEditorFocus,
                            ) { reason, onSaved ->
                                model.saveClosedPositionReason(position, reason) { success ->
                                    if (success) savedClosingReason = reason
                                    onSaved(success)
                                }
                            }
                        }
                        Text(
                            stringResource(R.string.trading_history_fills),
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
                            style = typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val plan = loaded?.plan
                        val planPrices = listOfNotNull(
                            plan?.stopLoss?.let { stringResource(R.string.trading_history_stop_loss, formatPrice(it, contract.priceDecimals)) },
                            plan?.takeProfit?.let { stringResource(R.string.trading_history_take_profit, formatPrice(it, contract.priceDecimals)) },
                        )
                        if (planPrices.isNotEmpty()) Text(
                            planPrices.joinToString(" · "),
                            Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                            style = typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    items(orders, key = { it.first.tradeId }) { order ->
                        TradingReviewOrderRow(
                            contract, position, order, amountsInUsdt, order.fills.any { it.tradeId == selected },
                        ) {
                            selected = order.first.tradeId
                            focusRequest++
                        }
                    }
                    if (orders.isEmpty()) item {
                        Text(
                            stringResource(when {
                                review == null -> R.string.trading_history_detail_loading
                                review?.isFailure == true -> R.string.trading_history_detail_failed
                                else -> R.string.trading_history_detail_empty
                            }),
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TradingReviewChartControls(
    interval: TradingInterval,
    amountsInUsdt: Boolean,
    onSelect: (TradingInterval) -> Unit,
    onToggleUnit: () -> Unit,
) {
    val unit = stringResource(if (amountsInUsdt) R.string.trading_history_amount_token else R.string.trading_history_amount_usdt)
    val toggleLabel = stringResource(R.string.trading_history_show_amount_unit, unit)
    val colors = MaterialTheme.colorScheme
    val unitShape = RoundedCornerShape(4.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for (item in ReviewIntervals) {
                val label = if (item == TradingInterval.D1) "1天" else item.label
                TradingTab(label, selected = interval == item, loading = false) { onSelect(item) }
            }
        }
        Box(
            modifier = Modifier.defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
                .clip(unitShape)
                .clickable(role = Role.Button, onClickLabel = toggleLabel, onClick = hapticAction(onToggleUnit)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                unit,
                modifier = Modifier.background(colors.surfaceVariant, unitShape).padding(horizontal = 5.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

internal fun TradingReviewOrder.quantityLabel(inUsdt: Boolean): String {
    val sign = if (first.side == "BUY") "+" else "-"
    if (!inUsdt) return sign + quantity.stripTrailingZeros().toPlainString()
    val rounded = notional.setScale(2, RoundingMode.HALF_UP)
    val value = if (rounded.signum() == 0 && notional.signum() > 0) "<0.01" else rounded.toPlainString()
    return "$sign$value U"
}

@Composable
internal fun TradingReviewOrderRow(
    contract: TradingContract,
    position: TradingClosedPosition,
    order: TradingReviewOrder,
    amountsInUsdt: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val buy = order.first.side == "BUY"
    val action = when {
        order.last.tradeId == position.closingTradeId -> R.string.trading_history_fill_close
        order.first.tradeId == position.firstTradeId && position.openingKnown -> R.string.trading_history_fill_open
        buy == (position.side == "LONG") -> R.string.trading_history_fill_add
        else -> R.string.trading_history_fill_reduce
    }
    val price = order.notional.divide(order.quantity, contract.priceDecimals, RoundingMode.HALF_UP)
    val quantity = order.quantityLabel(amountsInUsdt)
    val reasons = remember(order) { order.fills.mapNotNull { it.reason?.takeIf(String::isNotBlank) }.distinct() }

    Surface(
        onClick = hapticAction(onClick),
        modifier = Modifier.fillMaxWidth(),
        color = if (selected) colors.primaryContainer else Color.Transparent,
        contentColor = colors.onSurface,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    stringResource(action),
                    style = typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (buy) TradingUp else TradingDown,
                )
                Text(formatTradeTime(order.first.time), style = typography.bodySmall, color = colors.onSurfaceVariant)
                for (reason in reasons) Text(reason, style = typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(formatPrice(price.toPlainString(), contract.priceDecimals), style = typography.labelLarge)
                Text(
                    if (amountsInUsdt) quantity else "$quantity ${contract.asset}",
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

private val TradingClosedPosition.sideLabel: Int
    get() = if (side == "LONG") R.string.trading_position_long else R.string.trading_position_short

private fun historyTime(time: Long): String =
    HistoryTimeFormat.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))

private suspend fun <T> loadReview(read: suspend () -> T): Result<T> = try {
    Result.success(read())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}
