package com.inhuman.ui.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ConsoleSchemeTest {

	@Test
	fun `unknown or missing stored values fall back to terminal`() {
		assertSame(ConsoleScheme.Terminal, ConsoleScheme.fromStored(null))
		assertSame(ConsoleScheme.Terminal, ConsoleScheme.fromStored("nope"))
	}

	@Test
	fun `a stored scheme name round-trips`() {
		ConsoleScheme.entries.forEach { scheme ->
			assertEquals(scheme, ConsoleScheme.fromStored(scheme.name))
		}
	}

	@Test
	fun `the schemes are actually different inks`() {
		assertNotEquals(ConsoleScheme.Terminal.palette.prompt, ConsoleScheme.Amber.palette.prompt)
		assertNotEquals(ConsoleScheme.Phosphor.palette.bot, ConsoleScheme.Solaris.palette.bot)
	}
}