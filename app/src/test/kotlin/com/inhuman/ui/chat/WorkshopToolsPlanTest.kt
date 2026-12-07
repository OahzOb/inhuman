package com.inhuman.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The availability rule for the workshop helpers.
 *
 * The workshop is one place with two jobs: role-play authoring and app
 * configuration. The rule is the interesting part -- helpers exist only in the
 * workshop, never in a scene, and the validator additionally needs a read tool
 * the conversation already had.
 */
class WorkshopToolsPlanTest {

	private val fileTools = listOf("read_file", "write_file", "list_files", "delete_file")

	private fun plan(
		workshop: Boolean = true,
		roleplayActive: Boolean = false,
		tools: List<String> = fileTools,
		permitted: Set<String> = tools.toSet(),
	): WorkshopHelpersPlan = planWorkshopHelpers(
		workshop = workshop,
		roleplayActive = roleplayActive,
		fileToolNames = tools,
	) { it in permitted }

	@Test
	fun `an ordinary workspace gets no workshop helpers`() {
		val plan = plan(workshop = false)

		assertEquals(WorkshopHelpersPlan.NONE, plan)
	}

	@Test
	fun `a scene gets no workshop helpers even in the workshop`() {
		val plan = plan(roleplayActive = true)

		assertEquals(WorkshopHelpersPlan.NONE, plan)
	}

	@Test
	fun `a workshop conversation gets both jobs`() {
		val plan = plan()

		// Role-play authoring.
		assertTrue(plan.format)
		assertTrue(plan.validate)
		assertTrue(plan.createScene)
		// The proposal's folder source reads a story, so it rides on the same
		// grant the validator needs.
		assertTrue(plan.storyFolder)
		// Rehearsals spend the conversation's budget but add no capability.
		assertTrue(plan.trial)
		assertTrue(plan.rehearse)
		// The page preview paints display configuration and asks the vision
		// model about the screenshot; the host gates it further.
		assertTrue(plan.preview)
		// The share read is local information gated by the workshop's list.
		assertTrue(plan.readConversation)
		// Moments posting is authoring: it publishes the posts file the
		// conversation's own write tool produced.
		assertTrue(plan.moments)
		// App configuration.
		assertTrue(plan.listAssistants)
		assertTrue(plan.readAssistant)
		assertTrue(plan.proposeAssistant)
		assertTrue(plan.listInstructions)
		assertTrue(plan.readInstruction)
		assertTrue(plan.proposeInstruction)
		assertTrue(plan.listPrompts)
		assertTrue(plan.readPrompt)
		assertTrue(plan.proposePrompt)
	}

	@Test
	fun `the validator needs an existing read tool`() {
		val writeOnly = plan(tools = listOf("write_file", "append_file"))

		assertTrue("rp_format is constant text", writeOnly.format)
		assertTrue("the proposal only previews data", writeOnly.createScene)
		assertFalse("rp_validate would be a new read path", writeOnly.validate)
		assertFalse("the folder source reads a story file too", writeOnly.storyFolder)
		// Publishing needs a write capability, and these two names provide it.
		assertTrue("moments publishes what a write tool wrote", writeOnly.moments)
	}

	@Test
	fun `read_file and list_files both satisfy the validator`() {
		assertTrue(plan(tools = listOf("read_file")).validate)
		assertTrue(plan(tools = listOf("list_files")).validate)
	}

	@Test
	fun `a read tool the conversation did not select does not satisfy the validator`() {
		val plan = plan(
			tools = listOf("read_file", "list_files"),
			permitted = emptySet(),
		)

		assertFalse(plan.validate)
	}

	@Test
	fun `configuration helpers need no file capability`() {
		val plan = plan(tools = emptyList())

		assertFalse(plan.validate)
		assertTrue(plan.listAssistants)
		assertTrue(plan.readAssistant)
		assertTrue(plan.proposeAssistant)
		assertTrue(plan.listInstructions)
		assertTrue(plan.readInstruction)
		assertTrue(plan.proposeInstruction)
		assertTrue(plan.listPrompts)
		assertTrue(plan.readPrompt)
		assertTrue(plan.proposePrompt)
		// Both rehearsals need no file capability: the prompt trial gets one
		// message, and the scene rehearsal stages the character itself.
		assertTrue(plan.trial)
		assertTrue(plan.rehearse)
		// A preview only paints the page; it needs no file capability either.
		assertTrue(plan.preview)
		// Reading a shared conversation is the app's own database text.
		assertTrue(plan.readConversation)
		// No write tool, no posts file to publish.
		assertFalse(plan.moments)
	}
}
