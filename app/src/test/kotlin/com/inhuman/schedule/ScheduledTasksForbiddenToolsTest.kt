package com.inhuman.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one check that decides whether a task may be enabled at all.
 *
 * It is a pure function because the alternative -- discovering the problem
 * when the task fires at 08:00, with no one there to read the error -- is the
 * failure this feature must not have. The worker re-runs the same function
 * before every turn; a change to the list here changes both places.
 */
class ScheduledTasksForbiddenToolsTest {

	@Test
	fun `all is safe because permits never grants remote or opt-in from null`() {
		assertTrue(ScheduledTasks.forbiddenTools(null).isEmpty())
	}

	@Test
	fun `ssh tools are forbidden`() {
		assertEquals(
			listOf("ssh_exec"),
			ScheduledTasks.forbiddenTools(listOf("read_file", "ssh_exec")),
		)
	}

	@Test
	fun `url download and local fetch are forbidden`() {
		assertEquals(
			listOf("download_url", "web_fetch_local"),
			ScheduledTasks.forbiddenTools(listOf("download_url", "web_search", "web_fetch_local")),
		)
	}

	@Test
	fun `ordinary file and paid web tools are allowed`() {
		assertTrue(
			ScheduledTasks.forbiddenTools(
				listOf("read_file", "write_file", "web_search", "bili_search", "speak"),
			).isEmpty(),
		)
	}

	@Test
	fun `a name the catalogue does not know is not forbidden by this check`() {
		// Host-appended helpers (rp_format and friends) never reach a stored
		// conversation selection; refusing an unknown name here would make a
		// future helper silently disable schedules.
		assertTrue(ScheduledTasks.forbiddenTools(listOf("rp_format")).isEmpty())
	}
}
