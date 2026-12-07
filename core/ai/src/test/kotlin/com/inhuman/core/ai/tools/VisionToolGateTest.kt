package com.inhuman.core.ai.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate on looking at pictures.
 *
 * `view_image` is `optIn` and `gatedByVision`, so it must be absent from every
 * picker while the switch is off -- absent, not greyed: a row that says "you
 * could have this" is the advertisement the other configuration gates refuse.
 * With the switch on it still needs the workspace tools, and it still needs an
 * explicit selection rather than a null "all".
 */
class VisionToolGateTest {

	private val name = "view_image"

	@Test
	fun `it is absent while the switch is off`() {
		val visible = ToolCatalog.visible(includeSsh = false)
		assertFalse(visible.any { it.name == name })
	}

	@Test
	fun `it appears when the switch is on and the workspace is available`() {
		val visible = ToolCatalog.visible(
			includeSsh = false,
			includeWorkspaceBound = true,
			includeVision = true,
		)
		assertTrue(visible.any { it.name == name })
	}

	@Test
	fun `a failed workspace fence hides it even with the switch on`() {
		val visible = ToolCatalog.visible(
			includeSsh = false,
			includeWorkspaceBound = false,
			includeVision = true,
		)
		assertFalse(visible.any { it.name == name })
	}

	@Test
	fun `it is opt-in, so a null selection does not grant it`() {
		assertFalse(ToolCatalog.permits(null, name))
		assertTrue(ToolCatalog.permits(listOf(name), name))
	}
}
