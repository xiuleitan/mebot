package com.txl.mebot.ui.trading

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.txl.mebot.R
import com.txl.mebot.data.local.TradingCandle
import com.txl.mebot.data.local.TradingFill
import com.txl.mebot.data.local.TradingLine
import com.txl.mebot.data.trading.DrawingTool
import com.txl.mebot.data.trading.TradingContract
import com.txl.mebot.data.trading.TradingHistory
import com.txl.mebot.data.trading.TradingInterval
import com.txl.mebot.data.trading.TradingLineMove
import com.txl.mebot.data.trading.TradingPoint
import com.txl.mebot.data.trading.TradingStopProtection
import java.io.ByteArrayInputStream
import java.util.TimeZone
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal enum class TradingChartPositionLevelKind { STOP_LOSS, PLAN_STOP_LOSS, TAKE_PROFIT, BUY_ORDER, SELL_ORDER, TRAILING_STOP }

internal data class TradingChartPositionLevel(val price: String, val side: String?, val kind: TradingChartPositionLevelKind)

private val ChartPageScrollConnection = object : NestedScrollConnection {}
private val StopNoticeAutoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 64.sp, stepSize = 1.sp)

@StringRes
internal fun TradingStopProtection.marketMaskMessage(chart: Boolean): Int? = when (this) {
    TradingStopProtection.CLEAR -> null
    TradingStopProtection.CHECKING -> R.string.trading_stop_checking
    TradingStopProtection.UNVERIFIED -> R.string.trading_stop_unverified
    TradingStopProtection.MISSING_STOP ->
        if (chart) R.string.trading_stop_required_chart else R.string.trading_stop_required_price
    TradingStopProtection.MOVE_STOP_REQUIRED ->
        if (chart) R.string.trading_move_stop_chart else R.string.trading_move_stop_price
}

internal val TradingStopProtection.warningColor: ComposeColor?
    get() = when (this) {
        TradingStopProtection.MISSING_STOP -> TradingControlGold
        TradingStopProtection.MOVE_STOP_REQUIRED -> TradingUp
        else -> null
    }

@Composable
internal fun ChartProtectionNotice(protection: TradingStopProtection, modifier: Modifier = Modifier) {
    val message = protection.marketMaskMessage(chart = true) ?: return
    val warningColor = protection.warningColor
    val stopRequired = warningColor != null
    val noticeModifier = if (stopRequired) modifier.fillMaxWidth() else modifier
    val typography = MaterialTheme.typography
    Surface(
        modifier = noticeModifier.padding(12.dp),
        shape = RoundedCornerShape(8.dp),
        color = TradingChartBackground,
        contentColor = warningColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            stringResource(message),
            Modifier.padding(horizontal = if (stopRequired) 8.dp else 16.dp, vertical = 10.dp),
            style = if (stopRequired) {
                typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, lineHeight = TextUnit.Unspecified)
            } else typography.titleSmall,
            textAlign = TextAlign.Center,
            maxLines = if (stopRequired) 1 else Int.MAX_VALUE,
            autoSize = if (stopRequired) StopNoticeAutoSize else null,
        )
    }
}

@Composable
internal fun TradingChart(
    contract: TradingContract,
    interval: TradingInterval,
    bars: List<TradingCandle>,
    tool: DrawingTool?,
    fills: List<TradingFill>,
    onFill: (List<Long>) -> Unit,
    onLine: (DrawingTool, List<TradingPoint>) -> Unit,
    onOlder: suspend (TradingContract, TradingInterval, Long) -> TradingHistory,
    modifier: Modifier = Modifier,
    focusTime: Long? = null,
    focusRequest: Int = 0,
    positionRange: LongRange? = null,
    fillQuantityLabels: Map<Long, String> = emptyMap(),
    hasLater: Boolean = false,
    onNewer: (suspend (TradingContract, TradingInterval, Long) -> TradingHistory)? = null,
    initialRightMarginFraction: Double? = null,
    tick: TradingCandle? = null,
    lines: List<TradingLine> = emptyList(),
    onMoveLine: (TradingContract, TradingLineMove, (Boolean) -> Unit) -> Unit = { _, _, done -> done(false) },
    referencePrice: Double? = null,
    positionLevels: List<TradingChartPositionLevel> = emptyList(),
    initialBarSpace: Float? = null,
    onBarSpaceChanged: (Float) -> Unit = {},
    priceAxisInverted: Boolean = false,
    scrollPageVertically: Boolean = false,
    showCrosshairPriceChange: Boolean = false,
    stopProtection: TradingStopProtection = TradingStopProtection.CLEAR,
    foreground: (@Composable BoxScope.() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale
    val palette = remember(scheme, fontScale) {
        ChartPalette(
            background = cssColor(TradingChartBackground.toArgb()),
            text = cssColor(scheme.onSurface.toArgb()),
            ink = cssColor(scheme.onSurfaceVariant.toArgb()),
            grid = cssColor(scheme.outlineVariant.toArgb()),
            accent = cssColor(scheme.primary.toArgb()),
            up = cssColor(TradingUp.toArgb()),
            down = cssColor(TradingDown.toArgb()),
            fontScale = fontScale,
        )
    }
    val scope = rememberCoroutineScope()
    val pageScroll = remember { NestedScrollDispatcher() }
    val scrollModifier = if (scrollPageVertically) Modifier.nestedScroll(ChartPageScrollConnection, pageScroll) else Modifier
    Box(modifier) {
        AndroidView(
            factory = { context -> TradingChartHost(context, TradingChartView(context, scope)) },
            modifier = Modifier.fillMaxSize().then(scrollModifier),
            onRelease = { it.chart.release() },
            update = { host ->
                host.setMarketMasked(stopProtection.masksMarket)
                val view = host.chart
                view.onFill = onFill
                view.onLine = onLine
                view.onMoveLine = onMoveLine
                view.onOlder = onOlder
                view.onNewer = onNewer
                view.onBarSpaceChanged = onBarSpaceChanged
                view.onPageScroll = { delta ->
                    pageScroll.dispatchPostScroll(Offset.Zero, Offset(0f, delta), NestedScrollSource.UserInput)
                }
                view.onPageFling = { velocity ->
                    pageScroll.dispatchPostFling(Velocity.Zero, Velocity(0f, velocity))
                }
                view.render(ChartContent(
                    contract = contract, interval = interval, bars = bars, tick = tick,
                    fills = fills, lines = lines, tool = tool, palette = palette,
                    focusTime = focusTime, focusRequest = focusRequest, positionRange = positionRange,
                    fillQuantityLabels = fillQuantityLabels, hasLater = hasLater,
                    initialRightMarginFraction = initialRightMarginFraction, referencePrice = referencePrice,
                    positionLevels = positionLevels,
                    initialBarSpace = initialBarSpace,
                    priceAxisInverted = priceAxisInverted,
                    customCrosshair = showCrosshairPriceChange,
                    scrollPageVertically = scrollPageVertically,
                ))
            },
        )
        if (stopProtection.masksMarket) ChartProtectionNotice(stopProtection, Modifier.align(Alignment.Center))
        else if (foreground != null) foreground(this)
    }
}

internal class TradingChartHost<T : View>(context: Context, val chart: T) : FrameLayout(context) {
    private var ownsTouch = false
    private var marketMasked = false

    init {
        addView(chart, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setMarketMasked(masked: Boolean) {
        if (marketMasked == masked) return
        marketMasked = masked
        if (masked && ownsTouch) {
            val now = SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try {
                super.dispatchTouchEvent(cancel)
            } finally {
                cancel.recycle()
                endTouch()
            }
        }
        importantForAccessibility = if (masked) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        descendantFocusability = if (masked) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
        if (masked) chart.clearFocus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val radius = resources.displayMetrics.density * 16f
            chart.setRenderEffect(if (masked) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) else null)
            chart.alpha = if (masked) 0.36f else 1f
        } else {
            chart.alpha = if (masked) 0f else 1f
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (marketMasked) return false
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            // AndroidView passes the request to Compose before the outer list starts a drag.
            ownsTouch = true
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return try {
            super.dispatchTouchEvent(event) || ownsTouch
        } finally {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) endTouch()
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        !marketMasked && super.dispatchGenericMotionEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = !marketMasked && super.dispatchKeyEvent(event)

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept || !ownsTouch) super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun onDetachedFromWindow() {
        endTouch()
        super.onDetachedFromWindow()
    }

    private fun endTouch() {
        if (!ownsTouch) return
        ownsTouch = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }
}

private fun cssColor(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

private data class ChartPalette(
    val background: String,
    val text: String,
    val ink: String,
    val grid: String,
    val accent: String,
    val up: String,
    val down: String,
    val fontScale: Float,
)

private data class ChartContent(
    val contract: TradingContract,
    val interval: TradingInterval,
    val bars: List<TradingCandle>,
    val tick: TradingCandle?,
    val fills: List<TradingFill>,
    val lines: List<TradingLine>,
    val tool: DrawingTool?,
    val palette: ChartPalette,
    val focusTime: Long?,
    val focusRequest: Int,
    val positionRange: LongRange?,
    val fillQuantityLabels: Map<Long, String>,
    val hasLater: Boolean,
    val initialRightMarginFraction: Double?,
    val referencePrice: Double?,
    val positionLevels: List<TradingChartPositionLevel>,
    val initialBarSpace: Float?,
    val priceAxisInverted: Boolean,
    val customCrosshair: Boolean,
    val scrollPageVertically: Boolean,
)

@SuppressLint("SetJavaScriptEnabled")
private class TradingChartView(context: Context, private val scope: CoroutineScope) : WebView(context) {
    var onFill: (List<Long>) -> Unit = {}
    var onLine: (DrawingTool, List<TradingPoint>) -> Unit = { _, _ -> }
    var onMoveLine: (TradingContract, TradingLineMove, (Boolean) -> Unit) -> Unit = { _, _, done -> done(false) }
    var onBarSpaceChanged: (Float) -> Unit = {}
    var onPageScroll: (Float) -> Unit = {}
    var onPageFling: suspend (Float) -> Unit = {}
    var onOlder: suspend (TradingContract, TradingInterval, Long) -> TradingHistory =
        { _, _, _ -> TradingHistory(emptyList(), false) }
    var onNewer: (suspend (TradingContract, TradingInterval, Long) -> TradingHistory)? = null

    private var ready = false
    private var released = false
    private var pending: ChartContent? = null
    private var displayed: ChartContent? = null
    private var windowRevision = 0L
    private var historyJob: Job? = null
    private var pageFling: Job? = null

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isNestedScrollingEnabled = false
        settings.apply {
            javaScriptEnabled = true
            // The chart palette already scales the Canvas and HTML labels together.
            textZoom = 100
            allowFileAccess = false
            allowContentAccess = false
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url
                val file = url.lastPathSegment
                val mime = Files[file]
                if (url.scheme == "https" && url.host == Host && url.path == "/trading/" + file &&
                    request.method == "GET" && mime != null
                ) {
                    return WebResourceResponse(mime, "UTF-8", context.assets.open("trading/" + file))
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
        }
        addJavascriptInterface(HostBridge(), "TradingHost")
        loadUrl("https://" + Host + "/trading/index.html")
    }

    fun render(content: ChartContent) {
        pending = content
        if (!ready || released) return
        val old = displayed
        val windowChanged = old == null || old.contract != content.contract ||
            old.interval != content.interval || old.bars !== content.bars || old.hasLater != content.hasLater
        val changes = JSONObject()
        if (windowChanged) {
            historyJob?.cancel()
            windowRevision++
            val period = JSONObject().put("id", content.interval.apiValue)
                .put("type", content.interval.chartSpan).put("span", content.interval.multiplier)
            changes.put("window", JSONObject()
                .put("revision", windowRevision)
                .put("symbol", content.contract.symbol)
                .put("pricePrecision", content.contract.priceDecimals)
                .put("initialRightMarginFraction", content.initialRightMarginFraction)
                .put("hasLater", content.hasLater)
                .put("bars", barsJson(content.bars))
                .put("period", period))
        }
        if (content.focusTime != null && (windowChanged || old?.focusTime != content.focusTime ||
            old.focusRequest != content.focusRequest
        )) {
            changes.put("focusTime", content.focusTime)
        }
        if (old?.positionRange != content.positionRange) {
            changes.put("positionRange", content.positionRange?.let { range ->
                JSONObject().put("start", range.first).put("end", range.last)
            } ?: JSONObject.NULL)
        }
        if (old?.customCrosshair != content.customCrosshair) changes.put("customCrosshair", content.customCrosshair)
        if (old?.priceAxisInverted != content.priceAxisInverted) changes.put("priceAxisInverted", content.priceAxisInverted)
        if (old?.scrollPageVertically != content.scrollPageVertically) changes.put("scrollPageVertically", content.scrollPageVertically)
        if (windowChanged || old?.referencePrice != content.referencePrice) {
            changes.put("referencePrice", content.referencePrice ?: JSONObject.NULL)
        }
        if (windowChanged || old?.positionLevels != content.positionLevels) {
            changes.put("positionLevels", JSONArray().apply {
                content.positionLevels.forEach {
                    put(JSONObject().put("price", it.price).put("kind", it.kind.name).put("side", it.side))
                }
            })
        }
        if (windowChanged || old?.tick != content.tick) content.tick?.let { changes.put("tick", it.chartJson()) }
        if (old?.fills !== content.fills) changes.put("fills", JSONArray().apply {
            content.fills.forEach {
                put(JSONObject().put("id", it.tradeId.toString()).put("time", it.time).put("side", it.side)
                    .put("price", it.price.toDouble()))
            }
        })
        if (old?.fillQuantityLabels.orEmpty() != content.fillQuantityLabels) {
            changes.put("fillQuantityLabels", JSONObject().apply {
                content.fillQuantityLabels.forEach { (tradeId, label) -> put(tradeId.toString(), label) }
            })
        }
        if (old?.lines !== content.lines) changes.put("lines", JSONArray().apply {
            content.lines.forEach {
                put(JSONObject().put("id", it.id).put("kind", it.kind).put("time", it.time)
                    .put("price", it.price).put("endTime", it.endTime).put("endPrice", it.endPrice))
            }
        })
        if (windowChanged || old?.tool != content.tool) changes.put("tool", content.tool?.overlay ?: JSONObject.NULL)
        if (old?.palette != content.palette) changes.put("palette", JSONObject()
            .put("background", content.palette.background)
            .put("text", content.palette.text)
            .put("ink", content.palette.ink)
            .put("grid", content.palette.grid)
            .put("accent", content.palette.accent)
            .put("up", content.palette.up)
            .put("down", content.palette.down)
            .put("fontScale", content.palette.fontScale.toDouble()))
        if (old == null) {
            changes.put("timezone", TimeZone.getDefault().id)
            content.initialBarSpace?.let { changes.put("initialBarSpace", it.toDouble()) }
        }
        if (changes.length() > 0) evaluateJavascript("window.tradeChart.update(" + changes + ")", null)
        displayed = content
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) pageFling?.cancel()
        return super.dispatchTouchEvent(event)
    }

    private fun onEvent(event: JSONObject) {
        val type = event.optString("type")
        if (type != "ready" && type != "lineMove" && type != "barSpace" &&
            event.optLong("revision", -1L) != windowRevision
        ) return
        when (type) {
            "ready" -> {
                ready = true
                pending?.let(::render)
            }
            "barSpace" -> onBarSpaceChanged(event.optDouble("value").toFloat())
            "pageScroll" -> {
                if (displayed?.scrollPageVertically != true) return
                val delta = event.optDouble("delta").toFloat()
                if (delta.isFinite()) {
                    val screenHeight = resources.displayMetrics.heightPixels.toFloat()
                    pageFling?.cancel()
                    onPageScroll(delta.coerceIn(-screenHeight, screenHeight))
                }
            }
            "pageFling" -> {
                if (displayed?.scrollPageVertically != true) return
                val velocity = event.optDouble("velocity").toFloat()
                val config = ViewConfiguration.get(context)
                if (velocity.isFinite() && abs(velocity) >= config.scaledMinimumFlingVelocity) {
                    val max = config.scaledMaximumFlingVelocity.toFloat()
                    pageFling?.cancel()
                    pageFling = scope.launch { onPageFling(velocity.coerceIn(-max, max)) }
                }
            }
            "fill" -> {
                val ids = event.getJSONArray("tradeIds")
                onFill(List(ids.length()) { ids.getString(it).toLong() })
            }
            "line" -> {
                val tool = DrawingTool.entries.firstOrNull { it.overlay == event.getString("kind") } ?: return
                val items = event.getJSONArray("points")
                val points = List(items.length()) { index ->
                    val point = items.getJSONObject(index)
                    TradingPoint(point.getLong("time"), point.getDouble("price"))
                }
                onLine(tool, points)
            }
            "lineMove" -> {
                val request = event.getLong("request")
                val current = displayed ?: return
                val move = TradingLineMove(
                    id = event.getString("id"),
                    endpoint = event.getInt("endpoint"),
                    time = if (event.isNull("time")) null else event.getLong("time"),
                    price = event.getDouble("price"),
                )
                val complete: (Boolean) -> Unit = { saved ->
                    if (!released) evaluateJavascript("window.tradeChart.lineMoveSaved($request,$saved)", null)
                }
                // A candle refresh can change the window revision while the save event is in transit.
                if (event.optString("symbol") == current.contract.symbol) onMoveLine(current.contract, move, complete)
                else complete(false)
            }
            "older", "newer" -> {
                val id = event.getLong("id")
                val boundary = event.getLong("time")
                val current = displayed ?: return
                if (boundary <= 0 || current.interval.apiValue != event.optString("interval")) return
                val load = if (type == "older") onOlder else onNewer?.takeIf { current.hasLater } ?: return
                val revision = windowRevision
                historyJob?.cancel()
                historyJob = scope.launch {
                    val history = load(current.contract, current.interval, boundary)
                    if (!released && revision == windowRevision) {
                        evaluateJavascript(
                            "window.tradeChart.history($id,${barsJson(history.bars)},${history.hasEarlier},${history.hasLater})",
                            null,
                        )
                    }
                }
            }
        }
    }

    fun release() {
        released = true
        historyJob?.cancel()
        pageFling?.cancel()
        removeJavascriptInterface("TradingHost")
        stopLoading()
        destroy()
    }

    inner class HostBridge {
        @JavascriptInterface
        fun event(message: String) {
            if (message.length > 64_000) return
            post { if (!released) runCatching { onEvent(JSONObject(message)) } }
        }
    }

    private companion object {
        const val Host = "trading.mebot.invalid"
        val Files = mapOf(
            "index.html" to "text/html",
            "chart.css" to "text/css",
            "chart.js" to "application/javascript",
            "klinecharts-10.1.1.js" to "application/javascript",
        )
    }
}

private fun barsJson(bars: List<TradingCandle>) = JSONArray().apply { bars.forEach { put(it.chartJson()) } }

private fun TradingCandle.chartJson(): JSONObject = JSONObject()
    .put("timestamp", time)
    .put("open", open)
    .put("high", high)
    .put("low", low)
    .put("close", close)
    .put("volume", volume)
