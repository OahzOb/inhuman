package com.inhuman.ui.chat

/**
 * The three role-play input marks and the pure text edit behind the composer's
 * mark row.
 *
 * Marking is a format toggle on a selection, never a mode: what is sent is the
 * text in the field, so a marked message is ordinary message text that happens
 * to carry brackets. These functions therefore work on plain
 * `(text, start, end)` and return the new text plus the selection the field
 * should show afterwards; they touch no Compose state, no view model and no
 * request, which is what lets the JVM tests pin the wrapping rules without a
 * device.
 *
 * The wrappers are the ones the role-play display layer already recognises
 * (`RoleplayTypography`) and the ones the fixed system contract explains to the
 * model (`RoleplayPrompt.PLAYER_INPUT_CONVENTIONS`): 「…」 for speech, （…） for
 * an action, 【导演：…】 for an author instruction that is not in the story.
 */
internal enum class MarkKind(val open: String, val close: String) {
	/** 台词: the player character speaks. */
	Line("「", "」"),

	/** 动作: what the player character does, feels or notices. */
	Action("（", "）"),

	/** 剧情/导演指示: an instruction to the author, not to the character. */
	Director("【导演：", "】"),
}

/** The text and selection a mark edit leaves in the field. */
internal data class MarkResult(
	val text: String,
	val selectionStart: Int,
	val selectionEnd: Int,
)

/**
 * Wraps the selected span in [kind]'s brackets, or unwraps it when the span is
 * already that kind.
 *
 * The selection is trimmed first, so space the user selected around the words
 * stays outside the wrapper. Tapping the same chip twice toggles the wrapper
 * off: the selection after a wrap covers the whole wrapped span, and a
 * subsequent call on exactly that span (or on exactly its content) removes the
 * brackets instead of nesting another pair. An invalid range is clamped, a
 * reversed range is normalised, and an empty or whitespace-only selection is
 * left unchanged.
 *
 * A span wrapped in a *different* kind is wrapped as nested text rather than
 * stripped: the user asked for this kind, and only the same kind is a toggle.
 */
internal fun applyMark(text: String, start: Int, end: Int, kind: MarkKind): MarkResult {
	val (clampedStart, clampedEnd) = clampRange(text, start, end)
	if (clampedStart >= clampedEnd) return MarkResult(text, clampedStart, clampedEnd)
	val (from, to) = trimRange(text, clampedStart, clampedEnd)
	if (from >= to) return MarkResult(text, from, to)

	unwrapExactWrapper(text, from, to, kind)?.let { return it }
	unwrapBracketedContent(text, from, to, kind)?.let { return it }

	val marked = buildString(text.length + kind.open.length + kind.close.length) {
		append(text, 0, from)
		append(kind.open)
		append(text, from, to)
		append(kind.close)
		append(text, to, text.length)
	}
	// Select the whole wrapped span so the same chip toggles it off and a
	// different chip nests around it, instead of the row disappearing the
	// moment the mark is applied.
	return MarkResult(marked, from, to + kind.open.length + kind.close.length)
}

/**
 * Removes one role-play wrapper from the selection: the selected span is the
 * wrapper, its content, text inside it, or text that contains it.
 *
 * Any of the three kinds is removed, so the row's **清除** chip does not need to
 * know which mark was applied. When wrappers are nested the innermost one is
 * removed first; tapping again removes the next. When nothing matches, the text
 * and selection are returned unchanged.
 */
internal fun clearMark(text: String, start: Int, end: Int): MarkResult {
	val (clampedStart, clampedEnd) = clampRange(text, start, end)
	if (clampedStart >= clampedEnd) return MarkResult(text, clampedStart, clampedEnd)
	val (from, to) = trimRange(text, clampedStart, clampedEnd)
	if (from >= to) return MarkResult(text, from, to)

	val span = findEnclosingWrapper(text, from, to) ?: return MarkResult(text, from, to)
	val contentLength = span.contentEnd - span.contentStart
	val selectionStart: Int
	val selectionEnd: Int
	when {
		// The selection was inside the wrapped content: the content keeps its
		// relative position once the brackets are gone.
		from >= span.contentStart && to <= span.contentEnd -> {
			selectionStart = from - span.openLength
			selectionEnd = to - span.openLength
		}
		// The selection also covered text outside the wrapper: keep that text
		// selected, shrunk by the two removed delimiters.
		from <= span.openStart && to >= span.closeEnd -> {
			selectionStart = from
			selectionEnd = to - span.openLength - span.closeLength
		}
		// The selection was the wrapper or exactly its content: select the
		// content it held, so a second clear can continue inward.
		else -> {
			selectionStart = span.openStart
			selectionEnd = span.openStart + contentLength
		}
	}
	val stripped = text
		.removeRange(span.closeEnd - span.closeLength, span.closeEnd)
		.removeRange(span.openStart, span.openStart + span.openLength)
	return MarkResult(stripped, selectionStart, selectionEnd)
}

private data class WrapperSpan(
	val kind: MarkKind,
	val openStart: Int,
	val contentStart: Int,
	val contentEnd: Int,
	val closeEnd: Int,
) {
	val openLength: Int get() = kind.open.length
	val closeLength: Int get() = kind.close.length
	val length: Int get() = closeEnd - openStart
}

/** Clamps a possibly reversed, out-of-range selection to the text. */
private fun clampRange(text: String, start: Int, end: Int): Pair<Int, Int> {
	val first = start.coerceIn(0, text.length)
	val second = end.coerceIn(0, text.length)
	return if (first <= second) first to second else second to first
}

/** Trims whitespace from both ends of the selection, never from the text. */
private fun trimRange(text: String, start: Int, end: Int): Pair<Int, Int> {
	var from = start
	var to = end
	while (from < to && text[from].isWhitespace()) from++
	while (to > from && text[to - 1].isWhitespace()) to--
	return from to to
}

/** The selection is exactly `open … close` of [kind]. */
private fun unwrapExactWrapper(text: String, start: Int, end: Int, kind: MarkKind): MarkResult? {
	if (end - start < kind.open.length + kind.close.length) return null
	if (!text.startsWith(kind.open, start)) return null
	if (!text.startsWith(kind.close, end - kind.close.length)) return null
	return MarkResult(
		text = text
			.removeRange(end - kind.close.length, end)
			.removeRange(start, start + kind.open.length),
		selectionStart = start,
		selectionEnd = end - kind.open.length - kind.close.length,
	)
}

/** The selection is exactly the content of a `open … close` of [kind]. */
private fun unwrapBracketedContent(text: String, start: Int, end: Int, kind: MarkKind): MarkResult? {
	val openStart = start - kind.open.length
	val closeEnd = end + kind.close.length
	if (openStart < 0 || closeEnd > text.length) return null
	if (!text.startsWith(kind.open, openStart)) return null
	if (!text.startsWith(kind.close, end)) return null
	return MarkResult(
		text = text
			.removeRange(end, closeEnd)
			.removeRange(openStart, start),
		selectionStart = openStart,
		selectionEnd = openStart + (end - start),
	)
}

/**
 * The wrapper the selection touches, preferring the innermost one so a nested
 * mark is peeled one layer per tap.
 */
private fun findEnclosingWrapper(text: String, start: Int, end: Int): WrapperSpan? {
	var best: WrapperSpan? = null
	for (span in allWrappers(text)) {
		val touches = start >= span.contentStart && end <= span.contentEnd ||
			start <= span.openStart && end >= span.closeEnd
		if (!touches) continue
		if (best == null || span.length < best.length) best = span
	}
	return best
}

/**
 * Every complete `open … close` pair in the text, per kind.
 *
 * A Composer draft is a few kilobytes at most, so a linear scan per kind is
 * cheaper than maintaining any state across edits.
 */
private fun allWrappers(text: String): List<WrapperSpan> {
	val spans = mutableListOf<WrapperSpan>()
	for (kind in MarkKind.entries) {
		var openStart = text.indexOf(kind.open)
		while (openStart >= 0) {
			val contentStart = openStart + kind.open.length
			val contentEnd = text.indexOf(kind.close, contentStart)
			if (contentEnd >= 0) {
				spans += WrapperSpan(
					kind = kind,
					openStart = openStart,
					contentStart = contentStart,
					contentEnd = contentEnd,
					closeEnd = contentEnd + kind.close.length,
				)
			}
			openStart = text.indexOf(kind.open, openStart + 1)
		}
	}
	return spans
}
