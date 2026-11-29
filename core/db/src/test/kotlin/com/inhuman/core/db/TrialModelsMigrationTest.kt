package com.inhuman.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.inhuman.core.data.db.InhumanDatabase
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The 31 -> 32 migration for the rehearsal model list.
 *
 * The default is the contract: an upgraded assistant rehearses with its own
 * model. An empty list means "inherit", not "no models", and a wrong default
 * (say, a hardcoded id) would point a trial at a model the user never chose.
 */
class TrialModelsMigrationTest {

	@Test
	fun `a v31 database gains an empty trialModelsJson`() {
		val connection = BundledSQLiteDriver().open(":memory:")
		try {
			connection.execSQL("CREATE TABLE agents (id TEXT NOT NULL PRIMARY KEY)")
			connection.execSQL("INSERT INTO agents (id) VALUES ('a1')")

			InhumanDatabase.MIGRATION_31_32.migrate(connection)

			assertEquals(
				"",
				text(connection, "SELECT trialModelsJson FROM agents WHERE id = 'a1'"),
			)
		} finally {
			connection.close()
		}
	}

	private fun text(connection: SQLiteConnection, sql: String): String? {
		val statement = connection.prepare(sql)
		try {
			return if (statement.step()) statement.getText(0) else null
		} finally {
			statement.close()
		}
	}
}