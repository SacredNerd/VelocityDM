package com.velocitydm.core.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.velocitydm.core.ui.theme.ObsidianColors

/**
 * Tactile CRED NeoPOP 3D button with 4dp bottom and right extruded edges.
 * Translates (x+3dp, y+3dp) on press with haptic click feedback.
 */
@Composable
fun NeoPopButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    faceColor: Color = ObsidianColors.PureWhite,
    edgeColor: Color = Color(0xFF8E8E8E),
    bottomEdgeColor: Color = Color(0xFF5A5A5A),
    depth: Dp = 4.dp,
    height: Dp = 52.dp,
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current

    val pressOffset by animateDpAsState(
        targetValue = if (isPressed && enabled) 3.dp else 0.dp,
        animationSpec = spring(stiffness = 1200f),
        label = "neopop_press"
    )

    val activeFace = if (enabled) faceColor else ObsidianColors.SubtleSurface
    val buttonShape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .height(height + depth)
            .padding(end = depth)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
    ) {
        // 3D Extruded Bottom & Right Shadow Geometry
        Canvas(modifier = Modifier.matchParentSize()) {
            val d = depth.toPx()
            val w = size.width
            val h = size.height - d
            if (w <= 0f || h <= 0f) return@Canvas
            val cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())

            val shadowPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = d,
                        top = d,
                        right = w + d,
                        bottom = h + d,
                        cornerRadius = cornerRadius
                    )
                )
            }

            // 45-degree miter from (w - h, 0) through (w, h) to (w + d, h + d)
            val rightClip = Path().apply {
                moveTo(w - h, 0f)
                lineTo(w + d, 0f)
                lineTo(w + d, h + d)
                close()
            }

            // Bottom bevel
            clipPath(rightClip, clipOp = ClipOp.Difference) {
                drawPath(
                    path = shadowPath,
                    color = if (enabled) bottomEdgeColor else ObsidianColors.HairlineBorder
                )
            }

            // Right bevel
            clipPath(rightClip) {
                drawPath(
                    path = shadowPath,
                    color = if (enabled) edgeColor else ObsidianColors.HairlineBorder
                )
            }
        }

        // Top tactile face
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .offset(x = pressOffset, y = pressOffset)
                .clip(buttonShape)
                .background(activeFace, buttonShape)
                .border(1.dp, if (enabled) ObsidianColors.HairlineBorder else Color.Transparent, buttonShape)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/**
 * Elevated Obsidian NeoPOP card with 1dp hairline border and subtle 3dp bottom depth.
 */
@Composable
fun NeoPopCard(
    modifier: Modifier = Modifier,
    backgroundColor: Color = ObsidianColors.ElevatedCard,
    borderColor: Color = ObsidianColors.HairlineBorder,
    content: @Composable BoxScope.() -> Unit
) {
    val cardShape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(cardShape)
            .background(backgroundColor, cardShape)
            .border(1.dp, borderColor, cardShape)
            .padding(16.dp),
        content = content
    )
}
