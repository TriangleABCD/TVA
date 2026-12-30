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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * Compact utility icon button intended for low-frequency settings/system actions
 * in the top bar (e.g., Source Management, Phone Companion / AI Settings).
 */
@Composable
fun TvaCompactIconButton(
    iconEmoji: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.07f else 1f,
        label = "tva_compact_icon_scale",
    )
    val shape = RoundedCornerShape(999.dp)

    Surface(
        shape = shape,
        color = if (isFocused) TvaColors.TvaAmberDim else TvaColors.SurfaceDark.copy(alpha = 0.85f),
        border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = if (isFocused) TvaColors.TvaAmber else TvaColors.BorderSubtle,
        ),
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
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = iconEmoji,
                fontSize = 15.sp,
                color = if (isFocused) TvaColors.TvaAmberSoft else TvaColors.TextPrimary,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (isFocused) TvaColors.TvaAmberSoft else TvaColors.TextPrimary.copy(alpha = 0.85f),
            )
            if (!badgeText.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isFocused) TvaColors.TvaAmber else TvaColors.BorderSubtle)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isFocused) TvaColors.TextOnAmber else TvaColors.TextPrimary,
                    )
                }
            }
        }
    }
}

/**
 * Prominent large-icon feature tile card for high-frequency living-room actions
 * on the TV home screen (Live TV, Search / AI Finder, AI Picks, Continue Watching).
 */
@Composable
fun TvaFeatureTileCard(
    iconEmoji: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    accentColor: Color = TvaColors.TvaAmber,
    selected: Boolean = false,
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        label = "tva_feature_tile_scale",
    )
    val shape = RoundedCornerShape(18.dp)

    Box(
        modifier = modifier
            .height(142.dp)
            .scale(scale)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        if (isFocused || selected) accentColor.copy(alpha = 0.24f) else accentColor.copy(alpha = 0.11f),
                        TvaColors.SurfaceCard,
                    ),
                ),
            )
            .border(
                width = if (isFocused) 2.5.dp else if (selected) 1.5.dp else 1.dp,
                color = when {
                    isFocused -> TvaColors.TvaAmber
                    selected -> accentColor.copy(alpha = 0.75f)
                    else -> TvaColors.BorderSubtle
                },
                shape = shape,
            )
            .onFocusChanged { isFocused = it.isFocused }
            .tvConfirmKey(onClick)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            if (isFocused) accentColor.copy(alpha = 0.30f) else accentColor.copy(alpha = 0.16f),
                        )
                        .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = iconEmoji, fontSize = 25.sp, color = Color.White)
                }

                if (!badgeText.isNullOrBlank()) {
                    TvaBadge(
                        text = badgeText,
                        color = if (isFocused) TvaColors.TextOnAmber else accentColor,
                        bgColor = if (isFocused) accentColor else accentColor.copy(alpha = 0.16f),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = if (isFocused) TvaColors.TvaAmberSoft else TvaColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = TvaColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
