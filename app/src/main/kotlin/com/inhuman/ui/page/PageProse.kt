package com.inhuman.ui.page

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/**
 * A plain-prose reply drawn as a ruled page.
 *
 * The page's line rule is the printed page's own grid, not a text decoration:
 * every laid line of text gets a faint baseline under it and the paragraph
 * steps in two characters. Only a reply with no Markdown structure qualifies --
 * a heading, list, table, fence or image keeps the ordinary renderer, because
 * ruling lines under structure is noise.
 *
 * The raised initial deliberately lives in `PageDropCap` instead: a 1.9x span
 * changes the first line's metrics, and the rule positions read from the
 * layout, so the initial and the rules disagree by half a line. Ruled prose is
 * the more valuable of the two on a page; the initial stays on replies that are
 * not ruled.
 */
@Composable
fun PageProse(text: String, modifier: Modifier = Modifier) {
	val base = MaterialTheme.typography.bodyLarge.copy(
		textIndent = TextIndent(firstLine = 2.em),
	)
	val rule = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.17f)
	var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
	Text(
		text = text,
		style = base,
		color = MaterialTheme.colorScheme.onSurface,
		modifier = modifier
			.fillMaxWidth()
			.drawWithContent {
				drawContent()
				val result = layout ?: return@drawWithContent
				for (line in 0 until result.lineCount) {
					val y = result.getLineBottom(line) - 1.dp.toPx()
					drawLine(
						color = rule,
						start = Offset(0f, y),
						end = Offset(size.width, y),
						strokeWidth = 0.7.dp.toPx(),
					)
				}
			},
		onTextLayout = { layout = it },
	)
}

/** Whether [text] is plain prose the ruled page can draw without losing structure. */
fun pageProseEligible(text: String): Boolean {
	val trimmed = text.trim()
	if (trimmed.length < 80) return false
	val markers = listOf("**", "__", "```", "![", "](", "<", "|", "> ", "- ", "* ", "#", "~~~")
	return markers.none { trimmed.contains(it) }
}
