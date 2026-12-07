package com.txl.mebot.data.trading.alerts

import androidx.room.withTransaction
import com.txl.mebot.data.local.MebotDatabase
import com.txl.mebot.data.local.TradingFillSync
import com.txl.mebot.data.local.TradingPositionPlanEntity
import com.txl.mebot.data.local.TradingPriceAlert
import com.txl.mebot.data.local.TradingPriceAlertEvent
import com.txl.mebot.data.trading.TradingPosition
import com.txl.mebot.data.trading.TradingMarkMinute
import com.txl.mebot.data.trading.TradingPositionKey
import com.txl.mebot.data.trading.moveStopAlertTarget
import com.txl.mebot.data.trading.parsePositionPlanPrice
import java.math.BigDecimal
import kotlinx.coroutines.flow.distinctUntilChanged

internal const val ProfitStopAlertKind = "move_stop"
internal const val ProfitStopAlertOwnerPrefix = "binance-profit:"
private const val StopSnapshotSuffix = ":profit-stop:"
private const val MarkReplayScope = "profit-mark-replay:"

internal fun TradingPriceAlert.hasReachedProfitTarget(price: BigDecimal, at: Long): Boolean {
    if (status != "active" || at < createdAt || price.signum() <= 0) return false
    val target = threshold.toBigDecimal()
    return if (direction == "up") price >= target else price <= target
}

internal data class TradingProfitPosition(
    val symbol: String,
    val position: TradingPosition,
    val key: TradingPositionKey?,
    val initialStop: String?,
    val stopPrices: Set<String>?,
) {
    val slot: String get() = "${position.positionSide}:${position.side}"
}

internal class TradingProfitProtection(
    private val database: MebotDatabase,
    private val report: (TradingAlertNotice) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val alerts get() = database.tradingAlerts()
    private val trading get() = database.trading()

    val moveStopRequired = alerts.observeMoveStopRequired().distinctUntilChanged()

    fun armed(scope: String) = alerts.observeArmedProfitAlerts(ProfitStopAlertOwnerPrefix + scope).distinctUntilChanged()

    suspend fun markReplayThrough(scope: String, symbol: String): Long? =
        trading.fillSync(MarkReplayScope + scope, symbol)?.throughTime

    suspend fun replayMarkPrices(scope: String, symbol: String, minutes: List<TradingMarkMinute>): Boolean {
        val newest = minutes.lastOrNull() ?: return true
        val (notices, stillArmed) = database.withTransaction {
            if (!isConnected(scope)) return@withTransaction emptyList<TradingAlertNotice>() to false
            val armed = alerts.profitAlerts(ProfitStopAlertOwnerPrefix + scope).filter { it.symbol == symbol && it.status == "active" }
            val notices = armed.mapNotNull { rule ->
                for (bar in minutes) {
                    if (bar.openTime < rule.createdAt) continue
                    val price = if (rule.direction == "up") bar.high else bar.low
                    if (rule.hasReachedProfitTarget(price, bar.closeTime)) return@mapNotNull latch(rule, price, bar.closeTime)
                }
                null
            }
            val cursorScope = MarkReplayScope + scope
            val previous = trading.fillSync(cursorScope, symbol)
            if (previous == null || newest.closeTime > previous.throughTime) {
                trading.saveFillSync(TradingFillSync(
                    cursorScope, symbol, previous?.fromTime ?: minutes.first().openTime, newest.closeTime, historyPending = false,
                ))
            }
            val hasActive = alerts.profitAlerts(ProfitStopAlertOwnerPrefix + scope).any { it.symbol == symbol && it.status == "active" }
            notices to hasActive
        }
        notices.forEach(report)
        return stillArmed
    }

    suspend fun reconcile(scope: String, positions: List<TradingProfitPosition>, at: Long) {
        val notices = database.withTransaction {
            if (!isConnected(scope)) return@withTransaction emptyList()
            val owner = ProfitStopAlertOwnerPrefix + scope
            val bySlot = positions.associateBy { it.symbol to it.slot }
            for (rule in alerts.profitAlerts(owner)) {
                val holding = bySlot[rule.symbol to rule.instanceId.substringBefore(":fill:")]
                val identifiedRound = holding?.key?.positionKey
                if (holding == null || identifiedRound != null && identifiedRound != rule.instanceId) {
                    alerts.saveRule(rule.copy(status = "closed"))
                    trading.clearProfitStopPrices(scope, rule.symbol, rule.stopSnapshotPattern())
                }
            }
            positions.mapNotNull { reconcilePosition(scope, owner, it, at) }
        }
        notices.forEach(report)
    }

    suspend fun onMarkPrice(scope: String, symbol: String, price: BigDecimal, at: Long) {
        val notices = database.withTransaction {
            if (!isConnected(scope)) return@withTransaction emptyList()
            alerts.profitAlerts(ProfitStopAlertOwnerPrefix + scope).mapNotNull { rule ->
                if (rule.symbol == symbol && rule.hasReachedProfitTarget(price, at)) latch(rule, price, at) else null
            }
        }
        notices.forEach(report)
    }

    private suspend fun reconcilePosition(
        scope: String,
        owner: String,
        holding: TradingProfitPosition,
        at: Long,
    ): TradingAlertNotice? {
        val key = holding.key ?: return null
        val actualStops = holding.stopPrices ?: return null
        val stops = actualStops.mapNotNull { parsePositionPlanPrice(it)?.stripTrailingZeros()?.toPlainString() }.toSet()
        val requestId = "$owner:${key.symbol}:${key.positionKey}"
        val previous = alerts.rule(requestId)
        if (previous?.status == "triggered") {
            val before = trading.profitStopPrices(scope, key.symbol, previous.stopSnapshotPattern()).toSet()
            if (stops.any { it !in before }) {
                alerts.saveRule(previous.copy(status = "satisfied"))
                trading.clearProfitStopPrices(scope, key.symbol, previous.stopSnapshotPattern())
            }
            return null
        }
        if (previous?.status in setOf("satisfied", "closed")) return null

        val target = holding.position.moveStopAlertTarget(holding.initialStop)
        if (target == null) {
            if (previous?.status == "active") alerts.saveRule(previous.copy(status = "inactive"))
            return null
        }
        val rule = if (previous?.status == "active" && previous.threshold == target.price && previous.direction == target.direction) {
            previous
        } else {
            TradingPriceAlert(
                requestId, owner, key.positionKey, key.symbol, ProfitStopAlertKind, target.price,
                minutes = null, unit = null, createdAt = at, direction = target.direction, status = "active",
            ).also { alerts.saveRule(it) }
        }
        val before = trading.profitStopPrices(scope, key.symbol, rule.stopSnapshotPattern()).toSet()
        if (stops != before) {
            trading.clearProfitStopPrices(scope, key.symbol, rule.stopSnapshotPattern())
            if (stops.isNotEmpty()) {
                trading.saveProfitStopPrices(stops.map { stop ->
                    TradingPositionPlanEntity(scope, key.symbol, key.positionKey + StopSnapshotSuffix + stop, stop, null)
                })
            }
        }
        val mark = holding.position.markPrice.toBigDecimalOrNull() ?: return null
        return if (mark.signum() > 0 && rule.hasReachedProfitTarget(mark, at)) latch(rule, mark, at) else null
    }

    private suspend fun isConnected(scope: String): Boolean =
        trading.connection()?.let { it.scope == scope && it.ciphertext != null } == true

    private suspend fun latch(rule: TradingPriceAlert, price: BigDecimal, at: Long): TradingAlertNotice? {
        alerts.saveRule(rule.copy(status = "triggered"))
        val event = TradingPriceAlertEvent(
            deviceId = rule.deviceId, instanceId = "profit-${rule.symbol}-${rule.instanceId.replace(':', '-')}",
            eventId = 0, ruleId = rule.requestId, kind = rule.kind, symbol = rule.symbol,
            markPrice = price.stripTrailingZeros().toPlainString(), triggeredAt = at,
        )
        if (alerts.recordEvent(event) == -1L) return null
        return event.notification(rule, null, null).also { database.savePriceAlertNews(event, it, now()) }
    }

    private fun TradingPriceAlert.stopSnapshotPattern() = instanceId + StopSnapshotSuffix + "*"
}
