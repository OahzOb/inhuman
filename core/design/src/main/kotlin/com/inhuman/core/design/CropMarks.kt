package com.inhuman.core.design

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme

/**
 * Corner crop marks: four L-shaped ticks, like the trim marks on a press sheet
 * or the brackets on an instrument panel.
 *
 * The console world draws them on dialogs so a sheet reads as a panel screwed
 * over the transcript rather than a floating card. Colour is passed by the
 * caller; the default is the signal accent at marker strength, which stays
 * hairline-grade and never carries text.
 */
fun Modifier.consoleCropMarks(
	color: Color,
	tick: Dp = 12.dp,
	strokeWidth: Dp = 1.dp,
): Modifier = drawBehind {
	val length = tick.toPx()
	val stroke = strokeWidth.toPx()
	val w = size.width
	val h = size.height
	fun mark(x1: Float, y1: Float, x2: Float, y2: Float) {
		drawLine(color, Offset(x1, y1), Offset(x2, y2), strokeWidth = stroke, cap = StrokeCap.Square)
	}
	// top-left, top-right, bottom-left, bottom-right
	mark(0f, 0f, length, 0f); mark(0f, 0f, 0f, length)
	mark(w, 0f, w - length, 0f); mark(w, 0f, w, length)
	mark(0f, h, length, h); mark(0f, h, 0f, h - length)
	mark(w, h, w - length, h); mark(w, h, w, h - length)
}