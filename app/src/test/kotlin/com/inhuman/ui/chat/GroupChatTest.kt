package com.inhuman.ui.chat

import com.inhuman.core.engine.roleplay.RoleplayCastMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The group-chat split: which paragraph is whose message.
 *
 * The risks are attribution, not layout: a cue that names nobody in the cast
 * must stay narration, a name mentioned mid-paragraph is not a speaker, and the
 * cue itself must not appear inside the bubble.
 */
class GroupChatTest {

	private val cast = listOf(
		RoleplayCastMember(name = "阿晚", persona = "Dry, precise."),
		RoleplayCastMember(name = "陈叔", persona = "Warm, slow."),
	)

	private fun segments(text: String): List<GroupSegment> =
		groupSegments(RoleplayTypography.parse(text, finished = true), cast)

	@Test
	fun `a known name becomes that member's message without the cue`() {
		val message = segments("阿晚：你来了。").single() as GroupSegment.Message

		assertEquals("阿晚", message.speaker)
		assertEquals("你来了。", message.spans.joinToString("") { it.paintedText })
	}

	@Test
	fun `both colon forms are a cue`() {
		val message = segments("陈叔: 坐吧。").single() as GroupSegment.Message

		assertEquals("陈叔", message.speaker)
		assertEquals("坐吧。", message.spans.joinToString("") { it.paintedText })
	}

	@Test
	fun `a cue that names nobody is narration`() {
		val segment = segments("Note：This is not a member.").single()

		assertTrue(segment is GroupSegment.Narration)
	}

	@Test
	fun `a name mid-paragraph is not a speaker`() {
		val segment = segments("她说阿晚：你来了。").single()

		assertTrue(segment is GroupSegment.Narration)
	}

	@Test
	fun `narration and scene breaks survive between messages`() {
		val segments = segments("（灯芯爆了一下。）\n\n---\n\n陈叔：坐。")

		assertTrue(segments[0] is GroupSegment.Narration)
		assertEquals(GroupSegment.Break, segments[1])
		assertEquals("陈叔", (segments[2] as GroupSegment.Message).speaker)
	}

	@Test
	fun `cast names are matched case-insensitively`() {
		val latin = listOf(RoleplayCastMember(name = "Mira"))
		val segment = groupSegments(
			RoleplayTypography.parse("mira：here.", finished = true),
			latin,
		).single()

		assertEquals("mira", (segment as GroupSegment.Message).speaker)
	}
}
