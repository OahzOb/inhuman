package com.inhuman.core.db

import com.inhuman.core.data.db.TrialBudget
import com.inhuman.core.data.db.spendOneRequest
import com.inhuman.core.data.db.trialBudgetOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The rehearsal grant's value rules.
 *
 * The two columns are read as one value, and the uncapped grant is the case
 * that has no count: it must survive a spend unchanged, and it must never be
 * printed or compared as a number of requests. A zero count is "not
 * authorized", not a grant with nothing in it -- the difference decides whether
 * the next rehearsal asks the user.
 */
class TrialBudgetTest {

	@Test
	fun `a positive count is a counted grant`() {
		assertEquals(TrialBudget.Remaining(24), trialBudgetOf(24, unlimited = false))
	}

	@Test
	fun `zero or negative means not authorized`() {
		assertEquals(TrialBudget.None, trialBudgetOf(0, unlimited = false))
		assertEquals(TrialBudget.None, trialBudgetOf(-3, unlimited = false))
	}

	@Test
	fun `the uncapped flag wins over whatever count the row also holds`() {
		// The write sets both columns in one statement, but a database read back
		// from an older or hand-edited row must still have one answer.
		assertEquals(TrialBudget.Unlimited, trialBudgetOf(24, unlimited = true))
		assertEquals(TrialBudget.Unlimited, trialBudgetOf(0, unlimited = true))
	}

	@Test
	fun `nothing authorized cannot be spent`() {
		assertNull(TrialBudget.None.spendOneRequest())
	}

	@Test
	fun `a counted grant shrinks by one per request`() {
		assertEquals(TrialBudget.Remaining(23), TrialBudget.Remaining(24).spendOneRequest())
	}

	@Test
	fun `spending the last request leaves not authorized`() {
		assertEquals(TrialBudget.None, TrialBudget.Remaining(1).spendOneRequest())
	}

	@Test
	fun `an uncapped grant survives every spend unchanged`() {
		assertEquals(TrialBudget.Unlimited, TrialBudget.Unlimited.spendOneRequest())
	}
}
