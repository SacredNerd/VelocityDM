package com.velocitydm.core.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object VelocityIcons {
    /**
     * BitTorrent-style concentric swarm wave icon for .torrent and magnet items.
     */
    val Torrent: ImageVector by lazy {
        ImageVector.Builder(
            name = "VelocityTorrent",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Outer swarm wave sweeping around from top-right to bottom-right tail
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(15.2f, 4.3f)
                arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.9f, 16.9f)
                lineTo(20.6f, 18.6f)
            }
            // Middle concentric swarm wave
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(13.8f, 7.6f)
                arcTo(4.9f, 4.9f, 0f, isMoreThanHalf = true, isPositiveArc = false, 15.8f, 15.1f)
                lineTo(17.9f, 17.2f)
            }
            // Center seed node
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 10.2f)
                arcTo(1.8f, 1.8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 10.2f)
                close()
            }
        }.build()
    }
}
