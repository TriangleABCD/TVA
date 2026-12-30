package com.tva.core.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.tva.core.designsystem.theme.TvaColors

private fun Modifier.tvConfirmKey(onClick: () -> Unit): Modifier = onKeyEvent { event ->
    if (event.type == KeyEventType.KeyUp &&
        (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
    ) {
        onClick()
        true
    } else {
        false
    }
}

@Composable
fun TvaFocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp),
    containerColor: Color = TvaColors.SurfaceCard,
    focusedScale: Float = 1.04f,
    content: @Composable BoxScope.(isFocused: Boolean) -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) focusedScale else 1f,
        label = "tva_focus_scale",
    )

    // IMPORTANT: Do NOT place .focusable() before .clickable(); clickable() already owns the
    // single focus node so both TV D-pad Enter/DPAD_CENTER and mouse clicks invoke onClick.
    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(if (isFocused) TvaColors.SurfaceCard.copy(alpha = 0.98f) else containerColor)
            .border(
                width = if (isFocused) 2.5.dp else 1.dp,
                color = if (isFocused) TvaColors.TvaAmber else TvaColors.BorderSubtle,
                shape = shape,
            )
            .onFocusChanged { isFocused = it.isFocused }
            .tvConfirmKey(onClick)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        content(isFocused)
    }
}

@Composable
fun TvaPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingEmoji: String? = null,
    selected: Boolean = false,
    accent: Boolean = false,
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.06f else 1f,
        label = "tva_pill_scale",
    )
    val shape = RoundedCornerShape(999.dp)

    val bg = when {
        accent && isFocused -> TvaColors.TvaAmberSoft
        accent -> TvaColors.TvaAmber
        isFocused -> TvaColors.TvaAmberDim
        selected -> TvaColors.SurfaceCard
        else -> TvaColors.SurfaceDark
    }
    val borderColor = when {
        isFocused -> TvaColors.TvaAmber
        selected -> TvaColors.TvaAmber.copy(alpha = 0.6f)
        else -> TvaColors.BorderSubtle
    }
    val textColor = when {
        accent -> TvaColors.TextOnAmber
        isFocused -> TvaColors.TvaAmberSoft
        else -> TvaColors.TextPrimary
    }

    Surface(
        shape = shape,
        color = bg,
        border = BorderStroke(if (isFocused) 2.dp else 1.dp, borderColor),
        modifier = modifier
            .scale(scale)
            .onFocusChanged { isFocused = it.isFocused }
            .tvConfirmKey(onClick)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!leadingEmoji.isNullOrBlank()) {
                Text(text = leadingEmoji, style = MaterialTheme.typography.labelLarge)
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = textColor,
            )
        }
    }
}

@Composable
fun TvaStatusPill(
    visible: Boolean,
    icon: String,
    text: String,
    modifier: Modifier = Modifier,
    isWarning: Boolean = false,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = TvaColors.SurfaceGlass,
            border = BorderStroke(
                width = 1.5.dp,
                color = if (isWarning) TvaColors.PruneRed else TvaColors.TvaAmber.copy(alpha = 0.85f),
            ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = icon, style = MaterialTheme.typography.labelLarge)
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvaColors.TextPrimary,
                )
            }
        }
    }
}

@Composable
fun TvaBadge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TvaColors.TimelineGreen,
    bgColor: Color = TvaColors.TimelineGreenDim,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
}
