package com.javierbits.lgtvremote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

enum class Direction { Up, Down, Left, Right }

@Composable
fun Chevron(direction: Direction, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val path = Path()
        when (direction) {
            Direction.Up -> {
                path.moveTo(w * 0.2f, h * 0.65f)
                path.lineTo(w * 0.5f, h * 0.35f)
                path.lineTo(w * 0.8f, h * 0.65f)
            }
            Direction.Down -> {
                path.moveTo(w * 0.2f, h * 0.35f)
                path.lineTo(w * 0.5f, h * 0.65f)
                path.lineTo(w * 0.8f, h * 0.35f)
            }
            Direction.Left -> {
                path.moveTo(w * 0.65f, h * 0.2f)
                path.lineTo(w * 0.35f, h * 0.5f)
                path.lineTo(w * 0.65f, h * 0.8f)
            }
            Direction.Right -> {
                path.moveTo(w * 0.35f, h * 0.2f)
                path.lineTo(w * 0.65f, h * 0.5f)
                path.lineTo(w * 0.35f, h * 0.8f)
            }
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = 2.6.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

@Composable
fun PowerGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(21.dp)) {
        val inset = 1.6.dp.toPx()
        drawArc(
            color = color,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(size.width / 2f, inset),
            end = Offset(size.width / 2f, size.height * 0.42f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun KeyboardGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val stroke = 1.4.dp.toPx()
        val top = size.height * 0.3f
        drawRoundRect(
            color = color,
            topLeft = Offset(0f, top),
            size = Size(size.width, size.height * 0.42f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = Stroke(stroke),
        )
        val dot = 0.85.dp.toPx()
        for (row in 0..1) {
            for (col in 0..3) {
                drawCircle(
                    color = color,
                    radius = dot,
                    center = Offset(
                        size.width * (0.17f + col * 0.22f),
                        top + size.height * (0.14f + row * 0.13f),
                    ),
                )
            }
        }
    }
}
