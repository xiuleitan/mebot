package com.txl.mebot.ui.trading

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.txl.mebot.R
import com.txl.mebot.data.trading.POSITION_REASON_LIMIT
import com.txl.mebot.data.trading.TradingPositionReasons

private val PositionReasonGold = Color(0xFFFFD56B)

internal class TradingReasonEditorFocus {
    var editor: LayoutCoordinates? = null
}

@Composable
internal fun Modifier.finishReasonEditingOnOutsideTouch(editorFocus: TradingReasonEditorFocus): Modifier {
    val focus = LocalFocusManager.current
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { coordinates = it }.pointerInput(editorFocus, focus) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val page = coordinates
            val editor = editorFocus.editor
            if (page?.isAttached == true && editor?.isAttached == true &&
                page.localToRoot(down.position) !in editor.boundsInRoot()
            ) focus.clearFocus()
        }
    }
}

private class PositionReasonSave(val text: String)

@Composable
internal fun TradingPositionReasonEditor(
    label: Int,
    reason: String?,
    editorFocus: TradingReasonEditorFocus,
    showLabel: Boolean = true,
    onSave: (String, (Boolean) -> Unit) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    var submitted by remember { mutableStateOf<PositionReasonSave?>(null) }
    var failed by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestReason by rememberUpdatedState(reason.orEmpty())
    val save by rememberUpdatedState(onSave)
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var imeWasVisible by remember { mutableStateOf(false) }

    fun saveDraft() {
        val text = draft?.trim() ?: return
        val previous = submitted?.text ?: latestReason
        if (text == previous) return
        val request = PositionReasonSave(text)
        submitted = request
        failed = false
        save(text) { success ->
            if (!success && submitted === request) {
                submitted = null
                failed = true
            }
        }
    }

    fun finishEditing() {
        saveDraft()
        focus.clearFocus()
    }

    LaunchedEffect(reason) {
        if (submitted?.text == reason.orEmpty()) submitted = null
        if (draft?.trim() == reason.orEmpty()) draft = null
    }
    LaunchedEffect(imeVisible) {
        if (!imeVisible && imeWasVisible && focused) finishEditing()
        imeWasVisible = imeVisible
    }
    BackHandler(enabled = focused) { finishEditing() }
    DisposableEffect(editorFocus) {
        onDispose {
            if (editorFocus.editor === coordinates) editorFocus.editor = null
            saveDraft()
        }
    }

    Column(
        Modifier.fillMaxWidth().onGloballyPositioned {
            coordinates = it
            if (focused) editorFocus.editor = it
        }.onFocusChanged {
            if (focused != it.hasFocus) {
                focused = it.hasFocus
                if (focused) editorFocus.editor = coordinates
                else {
                    if (editorFocus.editor === coordinates) editorFocus.editor = null
                    saveDraft()
                }
            }
        }.focusGroup(),
    ) {
        PositionReasonField(label, draft ?: reason.orEmpty(), showLabel) {
            draft = it
            failed = false
        }
        if (failed) Text(
            stringResource(R.string.trading_position_reasons_save_failed),
            modifier = Modifier.padding(bottom = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun PositionReasonField(label: Int, value: String, showLabel: Boolean, onChange: (String) -> Unit) {
    val title = stringResource(label)
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val style = if (showLabel) typography.labelLarge else typography.bodySmall
    BasicTextField(
        value = value,
        onValueChange = { onChange(it.take(POSITION_REASON_LIMIT)) },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
        textStyle = style.copy(color = PositionReasonGold),
        cursorBrush = SolidColor(colors.primary),
        maxLines = 3,
        decorationBox = { input ->
            val field: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier) {
                    if (value.isEmpty()) Text(
                        stringResource(R.string.trading_position_reason_placeholder),
                        style = style,
                        color = colors.outline,
                    )
                    input()
                }
            }
            if (showLabel) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = style, color = colors.onSurfaceVariant)
                    field(Modifier.weight(1f))
                }
            } else {
                field(Modifier.fillMaxWidth().heightIn(min = 28.dp))
            }
        },
    )
}

@Composable
internal fun TradingReviewReasons(
    reasons: TradingPositionReasons,
    editorFocus: TradingReasonEditorFocus,
    onSaveClosingReason: (String, (Boolean) -> Unit) -> Unit,
) {
    val typography = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val openingReason = reasons.opening?.takeIf(String::isNotBlank)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.trading_position_opening_reason),
                    style = typography.labelMedium, color = colors.onSurfaceVariant,
                )
                Text(
                    openingReason ?: stringResource(R.string.trading_position_unrecorded),
                    style = typography.bodySmall,
                    color = if (openingReason == null) colors.onSurface else PositionReasonGold,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.trading_position_closing_reason),
                    style = typography.labelMedium, color = colors.onSurfaceVariant,
                )
                TradingPositionReasonEditor(
                    R.string.trading_position_closing_reason, reasons.closing, editorFocus,
                    showLabel = false, onSave = onSaveClosingReason,
                )
            }
        }
    }
}
