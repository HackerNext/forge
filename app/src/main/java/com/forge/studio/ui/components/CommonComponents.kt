package com.forge.studio.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.model.MissionStatus
import com.forge.studio.ui.theme.ForgeTheme

fun Modifier.elasticTouch(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.97f
): Modifier = composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "editorialPressScale"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Warm minimalist fill-over-stroke editorial card.
 * Uses tonal surface fills without neon glows; adds subtle hairline only in Light mode or when requested.
 */
@Composable
fun EditorialCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    containerColor: Color = ForgeTheme.palette.surface,
    showHairline: Boolean = !ForgeTheme.palette.isDark,
    hairlineColor: Color = ForgeTheme.palette.hairline,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val border = if (showHairline) BorderStroke(1.dp, hairlineColor) else null
    if (onClick != null) {
        Surface(
            onClick = onClick,
            color = containerColor,
            shape = shape,
            border = border,
            modifier = modifier
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    } else {
        Surface(
            color = containerColor,
            shape = shape,
            border = border,
            modifier = modifier
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

/**
 * Legacy compatibility wrapper mapped cleanly to EditorialCard.
 */
@Composable
fun ClayGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    highlightColor: Color = ForgeTheme.palette.hairline,
    containerColor: Color = ForgeTheme.palette.surface,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    EditorialCard(
        modifier = modifier,
        cornerRadius = cornerRadius,
        containerColor = containerColor,
        showHairline = !ForgeTheme.palette.isDark,
        hairlineColor = highlightColor.copy(alpha = 0.25f),
        contentPadding = contentPadding,
        onClick = onClick,
        content = content
    )
}

@Composable
fun ElasticClayButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = ForgeTheme.palette.accent,
    contentColor: Color = ForgeTheme.palette.onAccent,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val palette = ForgeTheme.palette
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = palette.elevated,
            disabledContentColor = palette.muted
        ),
        contentPadding = contentPadding,
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
        modifier = modifier
            .heightIn(min = 42.dp)
            .elasticTouch(interactionSource, 0.97f),
        content = content
    )
}

@Composable
fun ElasticGlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color = ForgeTheme.palette.hairline,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val palette = ForgeTheme.palette
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.hairline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = palette.elevated,
            contentColor = palette.text
        ),
        contentPadding = contentPadding,
        modifier = modifier
            .heightIn(min = 40.dp)
            .elasticTouch(interactionSource, 0.97f),
        content = content
    )
}

@Composable
fun ElasticClayChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = ForgeTheme.palette.accent,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val palette = ForgeTheme.palette
    val bg = if (selected) palette.accentSoft else palette.elevated
    val textColor = if (selected) accentColor else palette.textSecondary
    val border = if (selected) BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)) else null

    Surface(
        onClick = onClick,
        color = bg,
        shape = RoundedCornerShape(12.dp),
        border = border,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) leadingIcon()
            Text(
                text = label,
                color = textColor,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun MissionStatusDot(
    status: MissionStatus,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp
) {
    val palette = ForgeTheme.palette
    val color = when (status) {
        MissionStatus.IDLE -> palette.muted
        MissionStatus.RESEARCHING -> palette.info
        MissionStatus.GRILLING -> palette.accent
        MissionStatus.NEEDS_REVIEW -> palette.warning
        MissionStatus.RENDERING -> palette.accent
        MissionStatus.DONE -> palette.success
        MissionStatus.FAILED -> palette.error
    }

    val isPulsing = status == MissionStatus.RENDERING || status == MissionStatus.RESEARCHING
    val alpha = if (isPulsing) {
        val transition = rememberInfiniteTransition(label = "statusPulse")
        val animated by transition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dotAlpha"
        )
        animated
    } else {
        1f
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha))
    )
}

@Composable
fun CollapsibleStepRow(
    summary: String,
    details: List<String>,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surface)
            .clickable(enabled = details.isNotEmpty()) { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(palette.success)
                )
                Text(
                    text = summary,
                    color = palette.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (details.isNotEmpty()) {
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = palette.muted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded && details.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(top = 8.dp, start = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                details.forEach { line ->
                    Text(
                        text = line,
                        color = palette.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

@Composable
fun HumanErrorCard(
    title: String,
    message: String,
    suggestion: String,
    onOpenSettings: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    var collapsed by remember(title, message) { mutableStateOf(false) }

    Surface(
        color = palette.errorSoft,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, palette.error.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = palette.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = title.ifBlank { "Unable to complete step" },
                        color = palette.text,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { collapsed = !collapsed },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = if (collapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                            contentDescription = if (collapsed) "Expand error" else "Collapse error",
                            tint = palette.muted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    if (onDismiss != null) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss error",
                                tint = palette.muted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(visible = !collapsed) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = message,
                        color = palette.textSecondary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (suggestion.isNotBlank()) {
                        Text(
                            text = suggestion,
                            color = palette.muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (onOpenSettings != null && (
                            title.contains("key", ignoreCase = true) ||
                                title.contains("token", ignoreCase = true) ||
                                title.contains("GitHub", ignoreCase = true) ||
                                title.contains("workflow", ignoreCase = true)
                            )
                    ) {
                        Spacer(Modifier.height(2.dp))
                        Surface(
                            onClick = onOpenSettings,
                            color = palette.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, palette.hairline)
                        ) {
                            Text(
                                text = "Open Settings",
                                color = palette.accent,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StatusBadge(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    showDot: Boolean = false
) {
    val palette = ForgeTheme.palette
    Surface(
        modifier = modifier,
        color = palette.elevated,
        shape = RoundedCornerShape(999.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (showDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
            Text(
                text = label,
                color = color,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun UnifiedDiffBlock(
    diffText: String,
    modifier: Modifier = Modifier
) {
    val palette = ForgeTheme.palette
    val scrollState = rememberScrollState()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.codeBg)
            .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
            .horizontalScroll(scrollState)
            .padding(12.dp)
    ) {
        diffText.lines().forEach { line ->
            val (bg, fg) = when {
                line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") ->
                    Color.Transparent to palette.info
                line.startsWith("+") ->
                    palette.successSoft to palette.success
                line.startsWith("-") ->
                    palette.errorSoft to palette.error
                else ->
                    Color.Transparent to palette.textSecondary
            }
            Text(
                text = line.ifEmpty { " " },
                color = fg,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                modifier = Modifier
                    .background(bg)
                    .padding(horizontal = 3.dp)
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val palette = ForgeTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = palette.text
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

fun parseHexColor(hex: String, fallback: Color = Color(0xFFD97757)): Color {
    return runCatching {
        val clean = hex.trim().removePrefix("#")
        val value = when (clean.length) {
            6 -> 0xFF000000L or clean.toLong(16)
            8 -> clean.toLong(16)
            else -> return fallback
        }
        Color(value)
    }.getOrDefault(fallback)
}
