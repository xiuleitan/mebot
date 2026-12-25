package com.txl.mebot.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.txl.mebot.R
import com.txl.mebot.ui.schedule.scheduleColors

private val SendGreen = Color(0xFF257A45)

@Composable
internal fun HomeComposerPrimaryButton(
    enabled: Boolean,
    modifier: Modifier,
    onSend: () -> Unit,
) {
    val colors = scheduleColors()
    val fill by animateColorAsState(
        targetValue = if (enabled) SendGreen else colors.selected,
        animationSpec = tween(140), label = "home_primary_button_fill",
    )
    IconButton(
        onClick = onSend,
        enabled = enabled,
        modifier = modifier,
        shape = CircleShape,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = fill, contentColor = Color.White,
            disabledContainerColor = fill, disabledContentColor = colors.ink.copy(alpha = 0.38f),
        ),
    ) {
        Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send_message), Modifier.size(24.dp))
    }
}
