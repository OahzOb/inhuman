package com.inhuman.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.inhuman.core.data.db.InhumanDatabase
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The 30 -> 31 migration for the rehearsal budget.
 *
 * The default is the contract: a conversation written before this release has
 * never authorized a rehearsal, and "not asked" must not become "eight requests
 * already granted". A wrong default would let the workshop agent spend on the
 * user's provider account without a dialogue.
 */
class TrialBudgetMigrationTest {

	@Test
	fun `a v30 database gains trialBudgetRemaining with a zero default`() {
		val connection = BundledSQLiteDriver().open(":memory:")
		try {
			connection.execSQL("CREATE TABLE conversations (id TEXT NOT NULL PRIMARY KEY)")
			connection.execSQL("INSERT INTO conversations (id) VALUES ('c1')")

			InhumanDatabase.MIGRATION_30_31.migrate(connection)

			assertEquals(
				0L,
				number(connection, "SELECT trialBudgetRemaining FROM conversations WHERE id = 'c1'"),
			)
		} finally {
			connection.close()
		}
	}

	private fun number(connection: SQLiteConnection, sql: String): Long? {
		val statement = connection.prepare(sql)
		try {
			return if (statement.step()) statement.getLong(0) else null
		} finally {
			statement.close()
		}
	}
}
