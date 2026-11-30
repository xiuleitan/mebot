package com.txl.mebot.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.txl.mebot.R
import com.txl.mebot.ui.common.hapticAction
import com.txl.mebot.ui.schedule.scheduleColors

private val DecisionOrange = Color(0xFFFF8B24)
private val DecisionText = Color(0xFF261408)
private val SendGreen = Color(0xFF257A45)

@Composable
internal fun HomeComposerPrimaryButton(
    state: HomeComposerState,
    modifier: Modifier,
    onDecide: () -> Unit,
    onSend: () -> Unit,
) {
    val colors = scheduleColors()
    val showDecision = state.mention.body.isNotBlank() && state.selectedBot == null
    val fill by animateColorAsState(
        targetValue = when {
            state.canDecide || state.deciding -> DecisionOrange
            state.canSend -> SendGreen
            else -> colors.selected
        },
        animationSpec = tween(140), label = "home_primary_button_fill",
    )
    IconButton(
        onClick = if (showDecision) hapticAction(onDecide) else onSend,
        enabled = state.canDecide || state.canSend,
        modifier = modifier,
        shape = CircleShape,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = fill, contentColor = if (showDecision) DecisionText else Color.White,
            disabledContainerColor = fill, disabledContentColor = colors.ink.copy(alpha = 0.38f),
        ),
    ) {
        when {
            state.deciding -> {
                val label = stringResource(R.string.home_deciding_bot)
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp).clearAndSetSemantics { contentDescription = label },
                    color = DecisionText, strokeWidth = 2.dp,
                )
            }
            showDecision -> {
                val label = stringResource(R.string.home_decide_bot)
                BasicText(
                    text = stringResource(R.string.home_decide_bot_short),
                    modifier = Modifier.padding(horizontal = 3.dp).clearAndSetSemantics { contentDescription = label },
                    style = TextStyle(color = LocalContentColor.current, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp, stepSize = 1.sp),
                )
            }
            else -> Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send_message), Modifier.size(24.dp))
        }
    }
}
