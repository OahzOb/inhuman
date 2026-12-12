package com.inhuman.core.data.db

/**
 * The workshop's rehearsal budget for one conversation.
 *
 * A rehearsal is a real provider request billed to the user's own account, so
 * it is an authorization before it is anything else: [None] is "the user has
 * not authorized one", which is also what an exhausted grant reads as -- the
 * next rehearsal asks again either way.
 *
 * The row stores this as two columns rather than one number with a sentinel:
 * "no limit" is a different authorization from a count, and a negative or
 * `Int.MAX_VALUE` count would be a value every `> 0` check and every
 * `remaining - 1` silently misreads. [trialBudgetOf] is the only reader, so an
 * impossible row (unlimited with a count) still has one answer: unlimited wins.
 */
sealed interface TrialBudget {
	/** Nothing is authorized; the next rehearsal asks the user. */
	data object None : TrialBudget

	/** A counted grant: each provider request spends one. */
	data class Remaining(val requests: Int) : TrialBudget

	/** The user removed the cap; requests keep counting but never refuse one. */
	data object Unlimited : TrialBudget
}

/**
 * The row as one value.
 *
 * A non-positive count with `unlimited` off is [TrialBudget.None], not
 * [TrialBudget.Remaining]`(0)`: no query writes a zero grant, and reading one
 * as an authorization would let a stale row refuse a call with "budget used
 * up" when the truth is "never authorized".
 */
fun trialBudgetOf(remaining: Int, unlimited: Boolean): TrialBudget = when {
	unlimited -> TrialBudget.Unlimited
	remaining > 0 -> TrialBudget.Remaining(remaining)
	else -> TrialBudget.None
}

/**
 * What one spent request leaves behind, or null when nothing was authorized.
 *
 * Spending the last unit leaves [TrialBudget.None] rather than
 * `Remaining(0)`: both mean "ask again", and one representation of that is
 * enough. [TrialBudget.Unlimited] passes through unchanged -- the count is not
 * what makes it a grant.
 */
fun TrialBudget.spendOneRequest(): TrialBudget? = when (this) {
	TrialBudget.None -> null
	TrialBudget.Unlimited -> TrialBudget.Unlimited
	is TrialBudget.Remaining -> when {
		requests <= 1 -> TrialBudget.None
		else -> TrialBudget.Remaining(requests - 1)
	}
}

/**
 * The two columns `ConversationDao.trialBudget` reads.
 *
 * Room maps by column name, so these names are the schema's, not a preference.
 */
data class TrialBudgetRow(
	val trialBudgetRemaining: Int,
	val trialBudgetUnlimited: Boolean,
)
