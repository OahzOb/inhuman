package com.inhuman.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.inhuman.core.design.Layout
import com.inhuman.core.engine.roleplay.RoleplayCast
import com.inhuman.core.engine.roleplay.RoleplayCastMember
import com.inhuman.core.engine.roleplay.SceneStage
import com.inhuman.core.engine.roleplay.StageDensity
import com.inhuman.core.engine.roleplay.StageOrnament

/**
 * The group-chat page: one bubble per speaker, narration between them.
 *
 * ## What a segment is
 *
 * A reply is still one assistant message. The page splits it at the convention
 * every role-play model already writes -- `名字：` at the start of a paragraph --
 * and only counts a name that is **in the scene's cast**: a line beginning with
 * something else is narration, not a new character. That is what keeps a
 * preface like `Note:` from becoming a member.
 *
 * ## What is display-only
 *
 * The split is computed at paint time and never stored, sent or exported: the
 * raw reply, the Source view and the copy buffer keep the `名字：` lines. A
 * speaker's avatar colour is derived from the name, so nothing extra is stored
 * for it either.
 */
internal sealed interface GroupSegment {
	/** A cast member's message; [spans] is the line after the `名字：` cue. */
	data class Message(val speaker: String, val spans: List<RpSpan>) : GroupSegment

	/** A paragraph without a known speaker: the room, not a character. */
	data class Narration(val spans: List<RpSpan>) : GroupSegment

	/** A `---` paragraph, drawn with the stage's ornament. */
	data object Break : GroupSegment
}

/**
 * Splits parsed role-play blocks into group-chat segments.
 *
 * Pure and testable: the interesting failure is not layout but attribution --
 * a cue that names nobody in the cast, or a cast name used mid-paragraph,
 * must not invent a speaker.
 */
internal fun groupSegments(
	blocks: List<RpBlock>,
	cast: List<RoleplayCastMember>,
): List<GroupSegment> {
	val names = RoleplayCast.normalize(cast).map { it.name.lowercase() }.toSet()
	return blocks.map { block ->
		when (block) {
			RpBlock.SceneBreak -> GroupSegment.Break
			is RpBlock.Paragraph -> {
				val plain = block.spans.joinToString("") { it.paintedText }
				val cue = screenplayCue(plain)
				if (cue != null && cue.name.lowercase() in names) {
					GroupSegment.Message(cue.name, spansAfter(block.spans, cue.nameChars))
				} else {
					GroupSegment.Narration(block.spans)
				}
			}
		}
	}
}

/**
 * The avatar colours the page owns.
 *
 * Eight dark tints with warm white initials: every pair clears 4.5:1, so an
 * avatar is legible on any page palette without measuring the page. The tint is
 * derived from the name, which means a member keeps the same colour across
 * devices and releases and no colour is stored.
 */
private val AVATAR_TINTS = listOf(
	Color(0xFF7A4E2D),
	Color(0xFF2F6B57),
	Color(0xFF6B3FA0),
	Color(0xFFA33B57),
	Color(0xFF3B5B9E),
	Color(0xFF6E6418),
	Color(0xFF5A5F66),
	Color(0xFF8E4A2F),
)

private val AVATAR_INK = Color(0xFFFFFBF4)

internal fun avatarTint(name: String): Color =
	AVATAR_TINTS[Math.floorMod(name.hashCode(), AVATAR_TINTS.size)]

/** The single glyph in the circle: the first letter, or `?` for a symbol. */
internal fun avatarInitial(name: String): String {
	val trimmed = name.trim()
	if (trimmed.isEmpty()) return "?"
	val first = trimmed.first()
	return if (first.isLetter()) first.uppercaseChar().toString() else "?"
}

/**
 * One member's avatar: a filled circle with the name's initial.
 *
 * A user-supplied image is the next step (the cast field will carry it); until
 * then the initial is what makes a group chat readable the moment the roster is
 * typed, with no file import and no image decode on the page.
 */
@Composable
internal fun CastAvatar(name: String, size: Dp = 28.dp) {
	Box(
		modifier = Modifier
			.size(size)
			.clip(CircleShape)
			.background(avatarTint(name))
			.border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), CircleShape),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = avatarInitial(name),
			color = AVATAR_INK,
			style = MaterialTheme.typography.labelMedium,
			fontWeight = FontWeight.SemiBold,
			maxLines = 1,
		)
	}
}

/**
 * The staged painter, group layout.
 *
 * A member's message is a bubble with the avatar and the name above it; a
 * paragraph without a known speaker is narration in the muted voice. The
 * bubble's background is the page's `surface`, a colour the contrast check
 * already measures the text against, so a bubble cannot lower the floor.
 */
@Composable
internal fun GroupRoleplayText(
	blocks: List<RpBlock>,
	isStreaming: Boolean,
	stage: SceneStage,
	cast: List<RoleplayCastMember>,
	modifier: Modifier = Modifier,
) {
	val narrationColor = MaterialTheme.colorScheme.onSurfaceVariant
	val speechColor = MaterialTheme.colorScheme.onSurface
	val accent = MaterialTheme.colorScheme.primary
	val body = MaterialTheme.typography.bodyLarge
	val small = MaterialTheme.typography.bodyMedium
	val bubbleShape = RoundedCornerShape(12.dp)
	val bubbleTint = MaterialTheme.colorScheme.surface
	val hairline = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
	val segments = groupSegments(blocks, cast)
	val ornament = StageOrnament.from(stage.ornament)

	Column(
		modifier = modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(StageDensity.from(stage.density).blockSpacing()),
	) {
		segments.forEachIndexed { index, segment ->
			val streamingTail = isStreaming && index == segments.lastIndex
			when (segment) {
				GroupSegment.Break -> SceneOrnament(
					ornament = ornament,
					modifier = Modifier.padding(vertical = Layout.Space.BetweenCollapsed),
				)
				is GroupSegment.Narration -> Text(
					text = paintedRoleplaySpans(
						spans = segment.spans,
						narration = narrationColor,
						speech = speechColor,
						accent = accent,
						streamingTail = streamingTail,
					),
					style = small,
					color = narrationColor,
					modifier = Modifier.padding(start = 6.dp),
				)
				is GroupSegment.Message -> Row(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.Start,
					verticalAlignment = Alignment.Top,
				) {
					CastAvatar(segment.speaker)
					Spacer(Modifier.width(10.dp))
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = segment.speaker,
							style = MaterialTheme.typography.labelMedium,
							color = narrationColor,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
						Spacer(Modifier.height(3.dp))
						Box(
							modifier = Modifier
								.widthIn(max = 520.dp)
								.clip(bubbleShape)
								.background(bubbleTint)
								.border(1.dp, hairline, bubbleShape)
								.padding(horizontal = 12.dp, vertical = 9.dp),
						) {
							Text(
								text = paintedRoleplaySpans(
									spans = segment.spans,
									narration = narrationColor,
									speech = speechColor,
									accent = accent,
									streamingTail = streamingTail,
								),
								style = body,
								color = speechColor,
							)
						}
					}
				}
			}
		}
	}
}
