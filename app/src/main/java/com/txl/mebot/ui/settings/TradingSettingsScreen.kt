package com.txl.mebot.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.txl.mebot.BuildConfig
import com.txl.mebot.R
import com.txl.mebot.data.trading.TradingAccountKind
import com.txl.mebot.data.trading.alerts.ProbeAlertException
import com.txl.mebot.data.trading.alerts.TradingAlertVibrationPreferences
import com.txl.mebot.data.trading.alerts.TradingAlertsRepository
import com.txl.mebot.ui.common.hapticAction
import com.txl.mebot.ui.common.hapticChange
import com.txl.mebot.ui.trading.TradingConnectionDialog
import com.txl.mebot.ui.trading.TradingIdleReturnPreferences
import com.txl.mebot.ui.trading.connectionLabel
import com.txl.mebot.ui.trading.rememberTradingViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TradingSettingsScreen(onBack: () -> Unit) {
    val model = rememberTradingViewModel()
    val configuration by model.connectionConfiguration.collectAsStateWithLifecycle(initialValue = null)
    val configured = configuration?.getOrNull()
    val loadFailed = configuration?.isFailure == true
    val alertEndpoint by model.priceAlerts.endpoint.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val idleReturn = remember(context) { TradingIdleReturnPreferences(context) }
    var idleReturnMinutes by remember(idleReturn) { mutableIntStateOf(idleReturn.intervalMinutes) }
    var editIdleReturn by rememberSaveable { mutableStateOf(false) }
    val vibrationPreferences = remember(context) { TradingAlertVibrationPreferences(context) }
    var vibrationEnabled by remember(vibrationPreferences) { mutableStateOf(vibrationPreferences.enabled) }
    var editingAccount by remember { mutableStateOf<TradingAccountKind?>(null) }
    var showAlertConnection by rememberSaveable { mutableStateOf(false) }
    var showClearHistory by rememberSaveable { mutableStateOf(false) }
    var clearingHistory by remember { mutableStateOf(false) }
    var historyCleared by rememberSaveable { mutableStateOf(false) }
    var clearHistoryFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = settingsColors()
    val title = stringResource(R.string.trading_title)

    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.backgroundTop, colors.backgroundBottom)))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .semantics { paneTitle = title },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 12.dp, top = 6.dp, end = 12.dp)) {
            IconButton(
                onClick = hapticAction(onBack),
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(contentColor = colors.ink),
            ) {
                Icon(
                    painterResource(R.drawable.ic_arrow_back),
                    stringResource(R.string.navigate_back),
                    Modifier.size(24.dp),
                )
            }
        }
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                title,
                Modifier.semantics { heading() },
                color = colors.ink,
                fontSize = 30.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.Bold,
            )
            TradingAccountKind.entries.forEach { kind ->
                val status = when {
                    loadFailed -> R.string.trading_binance_configuration_failed
                    configured == null -> R.string.trading_binance_configuration_loading
                    configured.active == kind -> R.string.trading_binance_active
                    kind in configured.saved -> R.string.trading_binance_configured
                    else -> R.string.trading_binance_unconfigured
                }
                TradingSettingsItem(
                    title = stringResource(kind.connectionLabel),
                    detail = stringResource(status),
                    enabled = configured != null,
                    error = loadFailed,
                    onClick = { editingAccount = kind },
                )
            }
            TradingSettingsItem(
                title = stringResource(R.string.trading_idle_return_title),
                detail = stringResource(R.string.trading_idle_return_summary, idleReturnDuration(idleReturnMinutes)),
                onClick = { editIdleReturn = true },
            )
            TradingSettingsItem(
                title = stringResource(R.string.trading_alert_connection),
                detail = stringResource(
                    if (alertEndpoint == null) R.string.trading_alert_connection_missing
                    else R.string.trading_alert_connection_configured,
                ),
                onClick = { showAlertConnection = true },
            )
            TradingAlertVibrationSetting(vibrationEnabled) { enabled ->
                vibrationPreferences.enabled = enabled
                vibrationEnabled = enabled
            }
            TradingSettingsItem(
                title = stringResource(R.string.trading_history_clear),
                detail = stringResource(
                    if (historyCleared) R.string.trading_history_cleared else R.string.trading_history_clear_detail,
                ),
                onClick = { clearHistoryFailed = false; showClearHistory = true },
            )
        }
    }

    editingAccount?.let { kind ->
        if (configured != null) {
            TradingConnectionDialog(
                kind, saved = kind in configured.saved, active = configured.active == kind,
                onDismiss = { editingAccount = null }, model = model,
            )
        }
    }
    if (editIdleReturn) {
        TradingIdleReturnDialog(
            currentMinutes = idleReturnMinutes,
            onDismiss = { editIdleReturn = false },
            onSave = { minutes ->
                idleReturn.intervalMinutes = minutes
                idleReturnMinutes = minutes
                editIdleReturn = false
            },
        )
    }
    if (showAlertConnection) {
        TradingAlertConnectionDialog(
            address = alertEndpoint ?: BuildConfig.DEFAULT_PROBE_ENDPOINT,
            repository = model.priceAlerts,
            onDismiss = { showAlertConnection = false },
        )
    }
    if (showClearHistory) {
        AlertDialog(
            onDismissRequest = { if (!clearingHistory) showClearHistory = false },
            title = { Text(stringResource(R.string.trading_history_clear_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.trading_history_clear_description))
                    if (clearHistoryFailed) {
                        Text(stringResource(R.string.trading_history_clear_failed), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistory = false }, enabled = !clearingHistory) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !clearingHistory,
                    onClick = hapticAction {
                        if (clearingHistory) return@hapticAction
                        clearingHistory = true
                        clearHistoryFailed = false
                        scope.launch {
                            try {
                                if (model.clearTradingHistory()) {
                                    historyCleared = true
                                    showClearHistory = false
                                } else clearHistoryFailed = true
                            } finally {
                                clearingHistory = false
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(if (clearingHistory) R.string.trading_history_clearing else R.string.trading_history_clear),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

@Composable
private fun idleReturnDuration(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.trading_idle_duration_minutes, minutes)
    minutes % 60 == 0 -> stringResource(R.string.trading_idle_duration_hours, minutes / 60)
    else -> stringResource(R.string.trading_idle_duration_hours_minutes, minutes / 60, minutes % 60)
}

@Composable
private fun TradingIdleReturnDialog(currentMinutes: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by rememberSaveable(currentMinutes) { mutableStateOf(currentMinutes.toString()) }
    val interval = text.toIntOrNull()?.takeIf { it > 0 }
    val invalid = text.isNotEmpty() && interval == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.trading_idle_return_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.trading_idle_return_explanation))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.trading_idle_return_interval_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = invalid,
                    supportingText = if (invalid) {
                        { Text(stringResource(R.string.trading_idle_return_invalid)) }
                    } else null,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = interval != null, onClick = hapticAction { interval?.let(onSave) }) {
                Text(stringResource(R.string.trading_trend_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun TradingAlertVibrationSetting(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = settingsColors()
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surface, contentColor = colors.ink) {
        Row(
            Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = hapticChange(onChange))
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.trading_alert_vibration), Modifier.weight(1f),
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            )
            Switch(enabled, onCheckedChange = null, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

@Composable
private fun TradingSettingsItem(
    title: String,
    detail: String,
    enabled: Boolean = true,
    error: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = settingsColors()
    Surface(
        onClick = hapticAction(onClick),
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.surface,
        contentColor = colors.ink,
    ) {
        Row(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    detail, fontSize = 13.sp,
                    color = if (error) MaterialTheme.colorScheme.error else colors.secondary,
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = colors.chevron)
        }
    }
}

@Composable
private fun TradingAlertConnectionDialog(
    address: String,
    repository: TradingAlertsRepository,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var endpoint by rememberSaveable { mutableStateOf(address) }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var registered by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val genericError = stringResource(R.string.trading_alert_connect_failed)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.trading_alert_connection)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = {
                        endpoint = it.take(512)
                        registered = null
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                    label = { Text(stringResource(R.string.trading_alert_endpoint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = {
                        token = it.take(256)
                        registered = null
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                    label = { Text(stringResource(R.string.trading_alert_access_token)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                registered?.let { ready ->
                    Text(
                        stringResource(
                            if (ready) R.string.trading_alert_device_registered
                            else R.string.trading_alert_server_push_disabled,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && endpoint.isNotBlank() && token.isNotBlank(),
                onClick = hapticAction {
                    if (busy) return@hapticAction
                    busy = true
                    registered = null
                    error = null
                    scope.launch {
                        try {
                            registered = repository.connect(endpoint, token)
                            token = ""
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (problem: ProbeAlertException) {
                            error = problem.detail
                        } catch (_: Exception) {
                            error = genericError
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                Text(stringResource(if (busy) R.string.trading_alert_connecting else R.string.trading_alert_connect))
            }
        },
    )
}
