package com.txl.mebot.data.trading

internal data class TradingOpenOrder(
    val symbol: String,
    val side: String,
    val positionSide: String,
    val price: String?,
    val type: String,
    val reducePosition: Boolean,
) {
    val exitKind: TradingExitKind?
        get() {
            val closes = when (positionSide) {
                "LONG" -> side == "SELL"
                "SHORT" -> side == "BUY"
                else -> reducePosition
            }
            if (!closes) return null
            return when (type) {
                "STOP", "STOP_MARKET" -> TradingExitKind.STOP_LOSS
                "TAKE_PROFIT", "TAKE_PROFIT_MARKET" -> TradingExitKind.TAKE_PROFIT
                else -> null
            }
        }
}

internal data class TradingHistoricalStop(
    val id: Long,
    val createdAt: Long,
    val order: TradingOpenOrder,
)

internal fun TradingOpenOrder.matchesClosingSide(position: TradingPosition): Boolean =
    positionSide == position.positionSide && side == if (position.side == "LONG") "SELL" else "BUY"

internal fun List<TradingOpenOrder>.exitLevels(positions: List<TradingPosition>): Map<TradingPosition, List<TradingExitLevel>> =
    positions.mapNotNull { position ->
        val levels = mapNotNull orderLevel@{ order ->
            if (!order.matchesClosingSide(position)) return@orderLevel null
            val kind = order.exitKind ?: return@orderLevel null
            val price = order.price ?: return@orderLevel null
            TradingExitLevel(kind, price)
        }.distinct().sortedWith(compareBy({ it.kind }, { it.price.toBigDecimal() }))
        (position to levels).takeIf { levels.isNotEmpty() }
    }.toMap()

internal data class TradingOrderFill(val symbol: String, val orderId: Long, val price: String, val filledAt: Long)

internal data class TradingOrderExecution(val fill: TradingOrderFill, val orderType: String)

internal val PendingOrderTypes = setOf("LIMIT", "STOP", "STOP_MARKET", "TAKE_PROFIT", "TAKE_PROFIT_MARKET", "TRAILING_STOP_MARKET")

internal inline fun <T> exchangeResult(read: () -> T): Result<T> = try {
    Result.success(read())
} catch (error: TradingException) {
    Result.failure(error)
}
