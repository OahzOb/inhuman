package com.inhuman.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.inhuman.core.design.Layout
import com.inhuman.core.engine.roleplay.RoleplayCast
import com.inhuman.core.engine.roleplay.RoleplayCastMember
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StageDensity
import com.inhuman.core.engine.roleplay.StageOrnament
import com.inhuman.core.engine.roleplay.StageParagraph
import com.inhuman.core.engine.roleplay.StagePresentation
import com.inhuman.core.engine.roleplay.StageSpeech

/**
 * The parts of a role-play reply, as the display sees them.
 *
 * The model writes prose; it does not hand us a data structure. What it *does*
 * reliably write, because every RP product and every card author uses them, are
 * the conventions: quoted speech, parenthetical actions, `*...*` actions,
 * `**...**` emphasis and `---` scene breaks. This parser turns those
 * conventions into display spans **without asking the model to change** and
 * without touching the stored message: the text is the record, this is a way of
 * reading it. See `docs/proposals/rp-formatting.md`.
 *
 * ## Why not Markdown
 *
 * [MarkdownText] renders the same markers, but its vocabulary is a document's:
 * headings, lists, code, tables. A scene is speech and stage direction, and
 * Markdown gives both the same body style -- `*she smiles*` is italic and
 * `"Hello"` is plain, which is the one hierarchy a role-play needs inverted.
 * More importantly, italics are weak in Chinese (no true italic glyph, only
 * synthetic slant), so relying on Markdown alone leaves a Chinese scene flat.
 * This layer assigns the hierarchy itself.
 *
 * ## Display-only
 *
 * Nothing here is persisted, requested or exported. The Source view still shows
 * the raw text and the copy button still copies it; the renderer only changes
 * how the same string is painted. That is the same rule as the unclosed-fence
 * repair in `MessageBubble`.
 *
 * ## Assumptions, and what happens when they are wrong
 *
 * The conventions are recognised tolerantly and never guessed from context:
 * an unclosed quote is speech while the reply is still streaming and plain text
 * once it is finished; an unclosed asterisk is always literal; a paragraph that
 * is only `---` is a scene break, but `---` inside a line is not. A reply that
 * uses Markdown block constructs (fences, tables, headings, quotes, lists) is
 * handed to [MarkdownText] instead, because those are documents rather than
 * dialogue; the caller checks that with [hasMarkdownBlocks].
 */

/** How one run of text inside a paragraph should be painted. */
internal enum class RpInline {
	/** Narration and scene description: the default. */
	Plain,

	/** The character's spoken words, inside quotes. */
	Dialogue,

	/** A physical action or expression, in parentheses or `*...*`. */
	Action,

	/** `**...**` emphasis. */
	Emphasis,
}

/**
 * The markup a span was written with, when the markup is not itself content.
 *
 * Asterisks and `**` are notation, not punctuation: every Markdown renderer
 * hides them, and leaving them visible makes a scene look like raw source. The
 * delimiters are dropped at paint time and remain in the stored text, the Source
 * view and the copy buffer. Parentheses and quotation marks stay: they are
 * punctuation a reader expects to see.
 */
internal enum class RpMarkers {
	None,
	Asterisk,
	Bold,
}

/** One run of text with one display role. Adjacent runs never share a role/marker. */
internal data class RpSpan(
	val text: String,
	val inline: RpInline,
	val markers: RpMarkers = RpMarkers.None,
) {
	/** What the reader sees: the span minus markup delimiters, never content. */
	val paintedText: String
		get() = when (markers) {
			RpMarkers.None -> text
			RpMarkers.Asterisk -> text.removePrefix("*").removeSuffix("*")
			RpMarkers.Bold -> text.removePrefix("**").removeSuffix("**")
		}
}

/** A display block: a paragraph of prose, or a scene break. */
internal sealed interface RpBlock {
	data class Paragraph(val spans: List<RpSpan>) : RpBlock
	data object SceneBreak : RpBlock
}

/**
 * The role-play paragraph/spans parser.
 *
 * Pure and total: it never throws on malformed or half-streamed input, and every
 * character of the input lands in exactly one span, so nothing is lost. The only
 * characters not painted are markup delimiters (`*`, `**`), which every Markdown
 * renderer hides too; they stay in the stored text, the Source view and the copy
 * buffer. That split is what makes "display-only" a fact rather than a promise,
 * and it is what [RoleplayTypographyTest] checks.
 */
internal object RoleplayTypography {

	/** A paragraph that is only this much text is a scene transition. */
	private val SCENE_BREAKS = setOf("---", "***", "* * *", "___")

	/**
	 * Quote-open to quote-close. ASCII quotes pair with themselves; the CJK and
	 * typographic pairs are the two forms Chinese and English role-play write.
	 */
	private val QUOTE_CLOSE: Map<Char, Char> = mapOf(
		'"' to '"',
		'“' to '”',
		'「' to '」',
		'『' to '』',
	)

	fun parse(text: String, finished: Boolean): List<RpBlock> {
		if (text.isBlank()) return emptyList()
		val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
		val blocks = mutableListOf<RpBlock>()
		val paragraph = StringBuilder()
		var sawContent = false

		fun flush() {
			if (!sawContent) return
			val line = paragraph.toString()
			val trimmed = line.trim()
			blocks += if (trimmed in SCENE_BREAKS) {
				RpBlock.SceneBreak
			} else {
				RpBlock.Paragraph(tokenize(line, finished))
			}
			paragraph.clear()
			sawContent = false
		}

		for (line in normalized.split('\n')) {
			if (line.isBlank()) {
				flush()
			} else {
				if (sawContent) paragraph.append('\n')
				paragraph.append(line)
				sawContent = true
			}
		}
		flush()
		return blocks
	}

	/**
	 * Whether a reply is a document rather than a scene.
	 *
	 * Used by the caller to fall back to [MarkdownText]. Kept in this file with
	 * the parser so the decision and the parser can be tested together.
	 */
	fun hasMarkdownBlocks(text: String): Boolean = text.lineSequence().any { raw ->
		val line = raw.trimStart()
		line.startsWith("```") ||
			line.startsWith("# ") ||
			line.startsWith("## ") ||
			line.startsWith("> ") ||
			line.startsWith("- ") ||
			line.startsWith("|") ||
			(line.contains(" | ") && line.endsWith(" |"))
	}

	private fun tokenize(text: String, finished: Boolean): List<RpSpan> {
		val spans = mutableListOf<RpSpan>()
		val plain = StringBuilder()

		fun emit(kind: RpInline, value: String, markers: RpMarkers = RpMarkers.None) {
			if (value.isEmpty()) return
			if (plain.isNotEmpty()) {
				appendSpan(spans, RpSpan(plain.toString(), RpInline.Plain))
				plain.clear()
			}
			appendSpan(spans, RpSpan(value, kind, markers))
		}

		fun appendPlain(chars: String) {
			plain.append(chars)
		}

		var i = 0
		while (i < text.length) {
			val c = text[i]

			QUOTE_CLOSE[c]?.let { close ->
				val end = text.indexOf(close, i + 1)
				when {
					end >= 0 -> {
						emit(RpInline.Dialogue, text.substring(i, end + 1))
						i = end + 1
					}
					// Mid-stream: the opening quote has arrived but not the
					// close, so the tail is already clearly speech. Painting it
					// as plain and recolouring on the close would flicker.
					!finished -> {
						emit(RpInline.Dialogue, text.substring(i))
						i = text.length
					}
					else -> {
						appendPlain(c.toString())
						i++
					}
				}
				continue
			}

			if (c == '（' || c == '(') {
				val close = if (c == '（') '）' else ')'
				val end = text.indexOf(close, i + 1)
				when {
					end >= 0 -> {
						emit(RpInline.Action, text.substring(i, end + 1))
						i = end + 1
					}
					!finished -> {
						emit(RpInline.Action, text.substring(i))
						i = text.length
					}
					else -> {
						appendPlain(c.toString())
						i++
					}
				}
				continue
			}

			if (c == '*') {
				// `**...**` is emphasis; `*...*` is an action in every RP
				// convention that uses asterisks at all.
				if (i + 1 < text.length && text[i + 1] == '*') {
					val end = text.indexOf("**", i + 2)
					if (end >= 0) {
						emit(RpInline.Emphasis, text.substring(i, end + 2), RpMarkers.Bold)
						i = end + 2
					} else {
						appendPlain("**")
						i += 2
					}
					continue
				}
				val end = text.indexOf('*', i + 1)
				if (end >= 0) {
					emit(RpInline.Action, text.substring(i, end + 1), RpMarkers.Asterisk)
					i = end + 1
				} else {
					appendPlain("*")
					i++
				}
				continue
			}

			appendPlain(c.toString())
			i++
		}

		if (plain.isNotEmpty()) appendSpan(spans, RpSpan(plain.toString(), RpInline.Plain))
		return spans
	}

	/** Adjacent runs of the same kind and markup are one span; the renderer should not restyle mid-run. */
	private fun appendSpan(spans: MutableList<RpSpan>, span: RpSpan) {
		val last = spans.lastOrNull()
		if (last != null && last.inline == span.inline && last.markers == span.markers) {
			spans[spans.lastIndex] = last.copy(text = last.text + span.text)
		} else {
			spans += span
		}
	}
}

/**
 * Paints one role-play reply with the scene hierarchy.
 *
 * Two readings share one parser:
 *
 * - **Neutral** (no stage): the app's own transcript voice -- narration in the
 *   secondary colour, speech in the reading colour, a `---` paragraph a hairline.
 * - **Staged** (a scene designed a page): the same hierarchy with the page's
 *   language -- a dialogue paragraph becomes a block with a thin accent rule,
 *   an action paragraph stays the reading size but in the secondary colour,
 *   prose gets a first-line indent, the scene break uses the stage's ornament,
 *   and the streaming tail gets a caret. Colours and the reading face come from
 *   `SceneTheme`; this file never picks a palette. Type size is the app's for
 *   every story paragraph: an aside is differentiated by colour and indent, not
 *   by shrinking it below the page's reading size.
 *
 * Both are display-only, and both re-parse on every stream snapshot rather than
 * building a second incremental renderer: the parser is a single linear scan
 * with no AST, and a reply is a few kilobytes, so the cost is far below the
 * Markdown renderer's and the live view never has to jump from "plain" to
 * "styled" at the end.
 */
@Composable
internal fun RoleplayText(
	text: String,
	isStreaming: Boolean,
	/** The scene page, or null for the app's neutral transcript. */
	stage: SceneStage? = null,
	/**
	 * The scene's group roster. Only the group layout reads it, and only a cast
	 * of two or more turns a line beginning `名字：` into that member's bubble.
	 */
	cast: List<RoleplayCastMember> = emptyList(),
	modifier: Modifier = Modifier,
) {
	val displayText = remember(text, isStreaming) { sceneStateVisible(text) }
	val blocks = remember(displayText, isStreaming) {
		RoleplayTypography.parse(displayText, finished = !isStreaming)
	}
	if (stage == null) {
		NeutralRoleplayText(blocks, modifier)
	} else when (StagePresentation.from(stage.presentation)) {
		StagePresentation.Chat -> ChatRoleplayText(blocks, isStreaming, stage, modifier)
		StagePresentation.Screenplay -> ScreenplayRoleplayText(blocks, isStreaming, stage, modifier)
		StagePresentation.Novel -> NovelRoleplayText(blocks, isStreaming, stage, modifier)
		// A group layout without a real cast has nobody to attribute a line to;
		// it falls back to the ordinary chat page instead of drawing bubbles
		// with invented speakers.
		StagePresentation.Group ->
			if (RoleplayCast.isGroup(cast)) {
				GroupRoleplayText(blocks, isStreaming, stage, cast, modifier)
			} else {
				ChatRoleplayText(blocks, isStreaming, stage, modifier)
			}
	}
}

/** The pre-stage painter, kept for scenes that have not chosen a page. */
@Composable
private fun NeutralRoleplayText(blocks: List<RpBlock>, modifier: Modifier) {
	val narrationColor = MaterialTheme.colorScheme.onSurfaceVariant
	val speechColor = MaterialTheme.colorScheme.onSurface

	Column(
		modifier = modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(Layout.Space.BetweenMessages),
	) {
		blocks.forEach { block ->
			when (block) {
				RpBlock.SceneBreak -> HorizontalDivider(
					modifier = Modifier.padding(vertical = Layout.Space.BetweenCollapsed),
					color = MaterialTheme.colorScheme.outlineVariant,
				)
				is RpBlock.Paragraph -> {
					val styled = buildAnnotatedString {
						block.spans.forEach { span ->
							val style = when (span.inline) {
								RpInline.Plain -> SpanStyle(color = narrationColor)
								RpInline.Dialogue -> SpanStyle(
									color = speechColor,
									fontWeight = FontWeight.Medium,
								)
								RpInline.Action -> SpanStyle(
									color = narrationColor,
									fontStyle = FontStyle.Italic,
								)
								RpInline.Emphasis -> SpanStyle(
									color = speechColor,
									fontWeight = FontWeight.Bold,
								)
							}
							withStyle(style) { append(span.paintedText) }
						}
					}
					Text(
						text = styled,
						style = MaterialTheme.typography.bodyLarge,
						color = narrationColor,
					)
				}
			}
		}
	}
}

/** One paragraph's role, when the whole paragraph is a single kind of line. */
private enum class RpParagraphKind { Prose, Dialogue, Action }

private fun RpBlock.Paragraph.kind(): RpParagraphKind {
	val meaningful = spans.filter { it.paintedText.isNotBlank() }
	return when {
		meaningful.isEmpty() -> RpParagraphKind.Prose
		meaningful.all { it.inline == RpInline.Dialogue } -> RpParagraphKind.Dialogue
		meaningful.all { it.inline == RpInline.Action } -> RpParagraphKind.Action
		else -> RpParagraphKind.Prose
	}
}

/**
 * The staged painter, novel layout.
 *
 * The block shapes are deliberately few: a scene is read, not scanned. Speech
 * gets the only rule on the page so the eye can find who is talking; stage
 * direction is muted because it is not the story, but it keeps the page's
 * reading size -- a direction is never harder to read than the prose around it;
 * prose keeps the app's line height and gains a two-character indent so a
 * Chinese scene reads like a page rather than a chat log. There is no
 * per-character colour: the implemented shape is a single speaker.
 */
@Composable
private fun NovelRoleplayText(
	blocks: List<RpBlock>,
	isStreaming: Boolean,
	stage: SceneStage,
	modifier: Modifier,
) {
	val narrationColor = MaterialTheme.colorScheme.onSurfaceVariant
	val speechColor = MaterialTheme.colorScheme.onSurface
	val accent = MaterialTheme.colorScheme.primary
	val body = MaterialTheme.typography.bodyLarge
	// The paragraph axis: the printed-CJK step-in, or a flush western block.
	// Type size, leading and the measure stay the app's either way.
	val prose = if (StageParagraph.from(stage.paragraph) == StageParagraph.Indent) {
		body.copy(textIndent = TextIndent(firstLine = 2.em))
	} else {
		body
	}
	// The speech axis: auto is this page's own rail; plain/bubble override it.
	val speech = StageSpeech.from(stage.speech).let {
		if (it == StageSpeech.Auto) StageSpeech.Rail else it
	}
	val ornament = StageOrnament.from(stage.ornament)

	Column(
		modifier = modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(StageDensity.from(stage.density).blockSpacing()),
	) {
		blocks.forEachIndexed { index, block ->
			val streamingTail = isStreaming && index == blocks.lastIndex
			when (block) {
				RpBlock.SceneBreak -> SceneOrnament(
					ornament = ornament,
					modifier = Modifier.padding(vertical = Layout.Space.BetweenCollapsed),
				)
				is RpBlock.Paragraph -> {
					val painted = buildAnnotatedString {
						block.spans.forEach { span ->
							withStyle(spanStyle(span, narrationColor, speechColor)) {
								append(span.paintedText)
							}
						}
						// Paint-time only: the caret is never stored, copied or
						// exported, and it marks "still speaking" without a
						// second indicator stealing a line.
						if (streamingTail) withStyle(SpanStyle(color = accent)) { append("▍") }
					}
					when (block.kind()) {
						RpParagraphKind.Dialogue -> when (speech) {
							StageSpeech.Plain, StageSpeech.Auto -> Text(
								text = painted,
								style = prose,
								color = speechColor,
							)
							StageSpeech.Rail -> DialogueRail(painted, body, speechColor, accent)
							StageSpeech.Bubble -> DialogueBubble(painted, body, speechColor, accent)
						}
						RpParagraphKind.Action -> Text(
							text = painted,
							style = body,
							color = narrationColor,
						)
						RpParagraphKind.Prose -> Text(
							text = painted,
							style = prose,
							color = narrationColor,
						)
					}
				}
			}
		}
	}
}

/**
 * The staged painter, chat layout.
 *
 * Speech is the only block that looks like a message: it gets a bubble, the
 * page's surface and an accent hairline, so a conversation is read at a glance.
 * Narration and stage direction are muted asides, not bubbles -- they are what
 * frames the speech, and the scene header already names the speaker -- but they
 * keep the page's reading size, so an aside is never smaller than the speech it
 * frames. The bubble is capped so a tablet line still breaks at a reading
 * width.
 */
@Composable
private fun ChatRoleplayText(
	blocks: List<RpBlock>,
	isStreaming: Boolean,
	stage: SceneStage,
	modifier: Modifier,
) {
	val narrationColor = MaterialTheme.colorScheme.onSurfaceVariant
	val speechColor = MaterialTheme.colorScheme.onSurface
	val accent = MaterialTheme.colorScheme.primary
	val body = MaterialTheme.typography.bodyLarge
	val ornament = StageOrnament.from(stage.ornament)
	// The speech axis: auto is this page's own bubble; plain/rail override it.
	val speech = StageSpeech.from(stage.speech).let {
		if (it == StageSpeech.Auto) StageSpeech.Bubble else it
	}

	Column(
		modifier = modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(StageDensity.from(stage.density).blockSpacing()),
	) {
		blocks.forEachIndexed { index, block ->
			val streamingTail = isStreaming && index == blocks.lastIndex
			when (block) {
				RpBlock.SceneBreak -> SceneOrnament(
					ornament = ornament,
					modifier = Modifier.padding(vertical = Layout.Space.BetweenCollapsed),
				)
				is RpBlock.Paragraph -> {
					val painted = buildAnnotatedString {
						block.spans.forEach { span ->
							withStyle(spanStyle(span, narrationColor, speechColor)) {
								append(span.paintedText)
							}
						}
						if (streamingTail) withStyle(SpanStyle(color = accent)) { append("▍") }
					}
					when (block.kind()) {
						RpParagraphKind.Dialogue -> when (speech) {
							StageSpeech.Plain, StageSpeech.Auto -> Text(
								text = painted,
								style = body,
								color = speechColor,
							)
							StageSpeech.Rail -> DialogueRail(painted, body, speechColor, accent)
							StageSpeech.Bubble -> DialogueBubble(painted, body, speechColor, accent)
						}
						RpParagraphKind.Action -> Text(
							text = painted,
							style = body,
							color = narrationColor,
						)
						RpParagraphKind.Prose -> Text(
							text = painted,
							style = body,
							color = narrationColor,
						)
					}
				}
			}
		}
	}
}

/**
 * The staged painter, screenplay layout.
 *
 * A speech line is recognized by its leading cue -- `名字：` or `名字:` -- and
 * rendered as a speaker label above the line, the way a script reads. A
 * paragraph without a cue is a stage direction: secondary, muted and indented,
 * so it frames the dialogue without competing with it -- but it keeps the
 * page's reading size. The cue is
 * found in the painted text, so no parser change is needed: any plain
 * `Name:` line an author writes gets the shape, and the label never appears in
 * the stored reply.
 */
@Composable
private fun ScreenplayRoleplayText(
	blocks: List<RpBlock>,
	isStreaming: Boolean,
	stage: SceneStage,
	modifier: Modifier,
) {
	val narrationColor = MaterialTheme.colorScheme.onSurfaceVariant
	val speechColor = MaterialTheme.colorScheme.onSurface
	val accent = MaterialTheme.colorScheme.primary
	val body = MaterialTheme.typography.bodyLarge
	val cueStyle = MaterialTheme.typography.labelMedium
	val ornament = StageOrnament.from(stage.ornament)

	Column(
		modifier = modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(StageDensity.from(stage.density).blockSpacing()),
	) {
		blocks.forEachIndexed { index, block ->
			val streamingTail = isStreaming && index == blocks.lastIndex
			when (block) {
				RpBlock.SceneBreak -> SceneOrnament(
					ornament = ornament,
					modifier = Modifier.padding(vertical = Layout.Space.BetweenCollapsed),
				)
				is RpBlock.Paragraph -> {
					val plain = block.spans.joinToString("") { it.paintedText }
					val cue = screenplayCue(plain)
					if (cue != null) {
						Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
							Text(
								text = cue.name,
								style = cueStyle,
								color = accent,
								fontFamily = FontFamily.Monospace,
							)
							Text(
								text = block.paintedAfterCue(
									cueChars = cue.nameChars,
									narration = narrationColor,
									speech = speechColor,
									streamingTail = streamingTail,
									accent = accent,
								),
								style = body,
								color = speechColor,
							)
						}
					} else {
						val painted = buildAnnotatedString {
							block.spans.forEach { span ->
								withStyle(spanStyle(span, narrationColor, speechColor)) {
									append(span.paintedText)
								}
							}
							if (streamingTail) withStyle(SpanStyle(color = accent)) { append("▍") }
						}
						Text(
							text = painted,
							style = body,
							color = narrationColor,
							modifier = Modifier.padding(start = 16.dp),
						)
					}
				}
			}
		}
	}
}

/** A screenplay speaker cue: the name, and the cue's length in the painted text. */
internal data class ScreenplayCue(val name: String, val nameChars: Int)

/** The leading `名字：` cue of a script line, or null for a stage direction. */
internal fun screenplayCue(painted: String): ScreenplayCue? {
	val match = ScreenplayCuePattern.find(painted) ?: return null
	return ScreenplayCue(match.groupValues[1], match.value.length)
}

/**
 * `Name:` / `Name：` at the start of a line.
 *
 * The name cannot contain whitespace, sentence punctuation or digits: `10:30`
 * is a time, not a speaker, and a quoted sentence never starts with a cue.
 */
private val ScreenplayCuePattern = Regex("^([^\\s：:，。！？、0-9]{1,12})[：:]\\s*")

/** The paragraph's painted text after the cue, keeping the inline styles. */
private fun RpBlock.Paragraph.paintedAfterCue(
	cueChars: Int,
	narration: Color,
	speech: Color,
	streamingTail: Boolean,
	accent: Color,
): AnnotatedString = buildAnnotatedString {
	var consumed = 0
	spans.forEach { span ->
		val text = span.paintedText
		val skip = if (consumed >= cueChars) 0 else (cueChars - consumed).coerceAtMost(text.length)
		consumed += skip
		val visible = text.substring(skip)
		if (visible.isNotEmpty()) withStyle(spanStyle(span, narration, speech)) { append(visible) }
	}
	if (streamingTail) withStyle(SpanStyle(color = accent)) { append("▍") }
}

/**
 * Inline styles inside a staged paragraph.
 *
 * No italic for actions: a Chinese scene's action line in synthetic oblique
 * reads as a rendering fault, not emphasis. The stage direction in a mixed
 * paragraph is already secondary because of its colour.
 */
internal fun spanStyle(span: RpSpan, narration: Color, speech: Color): SpanStyle =
	when (span.inline) {
		RpInline.Plain -> SpanStyle(color = narration)
		RpInline.Dialogue -> SpanStyle(color = speech, fontWeight = FontWeight.Medium)
		RpInline.Action -> SpanStyle(color = narration)
		RpInline.Emphasis -> SpanStyle(color = speech, fontWeight = FontWeight.Bold)
	}

/**
 * Paints a span list with the scene's inline roles, plus the streaming caret.
 *
 * Shared with the group-chat painter, so a quoted line keeps the same colour
 * hierarchy inside a bubble as it does in prose.
 */
internal fun paintedRoleplaySpans(
	spans: List<RpSpan>,
	narration: Color,
	speech: Color,
	accent: Color,
	streamingTail: Boolean,
): AnnotatedString = buildAnnotatedString {
	spans.forEach { span ->
		withStyle(spanStyle(span, narration, speech)) { append(span.paintedText) }
	}
	if (streamingTail) withStyle(SpanStyle(color = accent)) { append("▍") }
}

/**
 * The spans after the first [chars] painted characters.
 *
 * Used to drop a screenplay cue (`名字：`) from a group-chat message while
 * keeping the inline styling of the rest. A span that is only partly trimmed
 * loses its markup identity: the visible remainder is plain text, which is
 * correct -- half a `**` pair is not emphasis.
 */
internal fun spansAfter(spans: List<RpSpan>, chars: Int): List<RpSpan> {
	if (chars <= 0) return spans
	val result = mutableListOf<RpSpan>()
	var consumed = 0
	for (span in spans) {
		val text = span.paintedText
		val skip = if (consumed >= chars) 0 else (chars - consumed).coerceAtMost(text.length)
		consumed += skip
		if (skip == 0) {
			result += span
		} else {
			val visible = text.substring(skip)
			if (visible.isNotEmpty()) {
				result += span.copy(text = visible, markers = RpMarkers.None)
			}
		}
	}
	return result
}

/**
 * One line of speech with the page's accent rail beside it.
 *
 * The rule is ornament (the accent is measured 3:1 against the page); the words
 * keep the app's body style. Shared by the novel and chat pages, so a scene that
 * asks for the rail gets the same rail on either.
 */
@Composable
private fun DialogueRail(
	painted: AnnotatedString,
	style: TextStyle,
	color: Color,
	accent: Color,
) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.height(IntrinsicSize.Min),
	) {
		Box(
			modifier = Modifier
				.width(2.dp)
				.fillMaxHeight()
				.background(accent.copy(alpha = 0.72f)),
		)
		Spacer(Modifier.width(12.dp))
		Text(text = painted, style = style, color = color)
	}
}

/**
 * One line of speech in a soft block of the page's second tone.
 *
 * The block is `surface`, a colour the contrast check already measures the text
 * against, so a bubble cannot lower the floor. It is capped so a tablet line
 * still breaks at a reading width.
 */
@Composable
private fun DialogueBubble(
	painted: AnnotatedString,
	style: TextStyle,
	color: Color,
	accent: Color,
) {
	val shape = RoundedCornerShape(12.dp)
	Box(
		modifier = Modifier.fillMaxWidth(),
		contentAlignment = Alignment.CenterStart,
	) {
		Box(
			modifier = Modifier
				.widthIn(max = 520.dp)
				.clip(shape)
				.background(MaterialTheme.colorScheme.surface)
				.border(1.dp, accent.copy(alpha = 0.28f), shape)
				.padding(horizontal = 12.dp, vertical = 10.dp),
		) {
			Text(text = painted, style = style, color = color)
		}
	}
}
