package com.inhuman.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.inhuman.core.data.db.InhumanDatabase
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The 38 -> 39 migration for the uncapped rehearsal grant.
 *
 * Two things are the contract here. The default is off: an install written
 * before "no limit" existed must keep the counted grant it has (or none at
 * all), because an uncapped spend is a choice the user makes in the consent
 * dialogue, never an upgrade default. And the migration must not touch the
 * count: a conversation with 12 requests left still has 12 after the upgrade.
 */
class TrialBudgetUnlimitedMigrationTest {

	@Test
	fun `a v38 database gains trialBudgetUnlimited off and keeps the count`() {
		val connection = BundledSQLiteDriver().open(":memory:")
		try {
			connection.execSQL(
				"CREATE TABLE conversations (" +
					"id TEXT NOT NULL PRIMARY KEY, " +
					"trialBudgetRemaining INTEGER NOT NULL DEFAULT 0)",
			)
			connection.execSQL(
				"INSERT INTO conversations (id, trialBudgetRemaining) VALUES ('granted', 12)",
			)
			connection.execSQL("INSERT INTO conversations (id) VALUES ('never-asked')")

			InhumanDatabase.MIGRATION_38_39.migrate(connection)

			assertEquals(
				0L,
				number(
					connection,
					"SELECT trialBudgetUnlimited FROM conversations WHERE id = 'granted'",
				),
			)
			assertEquals(
				12L,
				number(
					connection,
					"SELECT trialBudgetRemaining FROM conversations WHERE id = 'granted'",
				),
			)
			// The pre-existing zero default is still zero and still means "ask".
			assertEquals(
				0L,
				number(
					connection,
					"SELECT trialBudgetRemaining FROM conversations WHERE id = 'never-asked'",
				),
			)
			assertEquals(
				0L,
				number(
					connection,
					"SELECT trialBudgetUnlimited FROM conversations WHERE id = 'never-asked'",
				),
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
