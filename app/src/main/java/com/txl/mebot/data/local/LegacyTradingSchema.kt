package com.txl.mebot.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// Retain the shipped tables so existing databases and their stored records remain readable.
@Entity(tableName = "trading_connection")
internal data class TradingConnection(
    @PrimaryKey val id: Int = 1,
    val scope: String,
    val ciphertext: ByteArray?,
    val iv: ByteArray?,
)

@Entity(tableName = "trading_fill_sync", primaryKeys = ["scope", "symbol"])
internal data class TradingFillSync(
    val scope: String,
    val symbol: String,
    val fromTime: Long,
    val throughTime: Long,
    val historyPending: Boolean,
)

@Entity(
    tableName = "trading_fills",
    primaryKeys = ["scope", "symbol", "tradeId"],
    indices = [Index(value = ["scope", "symbol", "time"])],
)
internal data class TradingFill(
    val scope: String,
    val tradeId: Long,
    val orderId: Long,
    val time: Long,
    val side: String,
    val positionSide: String,
    val price: String,
    val quantity: String,
    val realizedPnl: String,
    val reason: String? = null,
    val reasonUpdatedAt: Long? = null,
    val symbol: String = "BTCUSDT",
)

@Entity(tableName = "trading_lines", indices = [Index(value = ["symbol"])])
internal data class TradingLine(
    @PrimaryKey val id: String,
    val kind: String,
    val time: Long?,
    val price: Double,
    val endTime: Long?,
    val endPrice: Double?,
    @ColumnInfo(defaultValue = "'BTCUSDT'") val symbol: String = "BTCUSDT",
    val text: String? = null,
    val fontSize: Int? = null,
    val rotation: Int? = null,
)

@Entity(tableName = "trading_candles", primaryKeys = ["symbol", "interval", "time"])
internal data class TradingCandle(
    val interval: String,
    val time: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val symbol: String = "BTCUSDT",
)

@Entity(tableName = "trading_trend")
internal data class TradingTrendEntity(
    @PrimaryKey val symbol: String,
    val direction: String,
    val reason: String, // Earlier sideways assessments remain available as an uncategorized note.
    @ColumnInfo(defaultValue = "''") val bullishReason: String,
    @ColumnInfo(defaultValue = "''") val bearishReason: String,
)

@Entity(tableName = "trading_trend_history", indices = [Index(value = ["symbol", "recordedAt"])])
internal data class TradingTrendHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val symbol: String,
    val direction: String,
    val recordedAt: Long,
)

@Entity(tableName = "trading_position_plans", primaryKeys = ["scope", "symbol", "positionKey"])
internal data class TradingPositionPlanEntity(
    val scope: String,
    val symbol: String,
    val positionKey: String,
    val stopLoss: String?,
    val takeProfit: String?,
    val openingReason: String? = null,
    val closingReason: String? = null,
)

@Entity(
    tableName = "trading_closed_positions",
    primaryKeys = ["scope", "symbol", "positionSide", "closingTradeId"],
    indices = [Index(value = ["scope", "symbol", "closedAt"])],
)
internal data class TradingClosedPosition(
    val scope: String,
    val positionSide: String,
    val closingTradeId: Long,
    val side: String,
    val firstTradeId: Long,
    val firstTradeAt: Long,
    val openingKnown: Boolean,
    val closedAt: Long,
    val openingQuantity: String?,
    val closingQuantity: String?,
    val realizedPnl: String,
    val trendAtOpen: String?,
    val symbol: String = "BTCUSDT",
)

@Entity(
    tableName = "trading_watchlist",
    foreignKeys = [ForeignKey(MediaAssetEntity::class, ["id"], ["iconAssetId"])],
    indices = [Index("iconAssetId")],
)
internal data class TradingWatchedContract(
    @PrimaryKey val symbol: String,
    val asset: String,
    val priceDecimals: Int,
    val addedAt: Long,
    val sortOrder: Int? = null,
    @ColumnInfo(defaultValue = "0") val hidden: Boolean = false,
    val iconAssetId: String? = null,
    val category: String? = null,
)

@Entity(tableName = "trading_notes")
internal data class TradingNote(
    @PrimaryKey val symbol: String,
    val text: String,
)

@Entity(tableName = "trading_alert_connection")
internal data class TradingAlertConnection(
    @PrimaryKey val id: Int = 1,
    val endpoint: String,
    val deviceId: String,
    val tokenCiphertext: ByteArray,
    val tokenIv: ByteArray,
)

@Entity(
    tableName = "trading_price_alerts",
    indices = [Index(value = ["deviceId", "symbol", "createdAt"])],
)
internal data class TradingPriceAlert(
    @PrimaryKey val requestId: String,
    val deviceId: String,
    val instanceId: String,
    val symbol: String,
    val kind: String,
    val threshold: String,
    val minutes: Int?,
    val unit: String?,
    val createdAt: Long,
    val serverId: String? = null,
    val direction: String? = null,
    val status: String = "pending",
)

@Entity(
    tableName = "trading_price_alert_events",
    primaryKeys = ["deviceId", "instanceId", "eventId"],
    indices = [Index(value = ["deviceId", "symbol", "triggeredAt"])],
)
internal data class TradingPriceAlertEvent(
    val deviceId: String,
    val instanceId: String,
    val eventId: Long,
    val ruleId: String,
    val kind: String,
    val symbol: String,
    val markPrice: String,
    val triggeredAt: Long,
)

@Entity(
    tableName = "trading_news",
    primaryKeys = ["deviceId", "channel", "newsId"],
    indices = [Index(value = ["deviceId", "publishedAt"])],
)
internal data class TradingNewsRecord(
    val deviceId: String,
    val channel: String,
    val newsId: String,
    val title: String,
    val publishedAt: Long,
    val url: String?,
    val noticeClaimed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val unread: Boolean = false,
)

@Entity(tableName = "trading_chart_sync_settings")
internal data class TradingChartSyncSettings(
    @PrimaryKey val id: Int = 1,
    val baseUrl: String,
    val ciphertext: ByteArray?,
    val iv: ByteArray?,
    val generation: String,
    val revision: Long = 0,
    val lastSyncedAt: Long? = null,
    val lastIssue: String? = null,
    val conflictCount: Int = 0,
)

@Entity(tableName = "trading_line_sync")
internal data class TradingLineSync(
    @PrimaryKey val id: String,
    val symbol: String,
    val serverVersion: Long,
    val modifiedAt: Long,
    val deleted: Boolean,
    val opId: String?,
    val sentPayload: String? = null,
)
