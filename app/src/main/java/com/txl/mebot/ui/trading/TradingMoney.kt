package com.txl.mebot.ui.trading

import com.txl.mebot.data.trading.TradingYuanRate
import java.math.BigDecimal

internal fun formatTradingMoney(amountUsdt: BigDecimal, rate: TradingYuanRate?, showPositiveSign: Boolean = false): String {
    val amount = rate?.yuanPerUsdt?.let(amountUsdt::multiply) ?: amountUsdt
    val unit = if (rate == null) "USDT" else "元"
    return "${formatTradingPnl(amount, showPositiveSign)} $unit"
}
