package com.inhuman.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.inhuman.core.data.db.InhumanDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 36 -> 37 migration for the home list's archived-conversation marker.
 *
 * The nullable column is the contract: a conversation written before archiving
 * existed belongs in the home list, and null is the only value that says so.
 * The migration must not touch a row's pin or timestamp either -- archiving is
 * a new state, not a rewrite of existing ones.
 */
class ArchiveMigrationTest {

	@Test
	fun `a v36 database gains a null archive timestamp and keeps its rows`() {
		val connection = BundledSQLiteDriver().open(":memory:")
		try {
			connection.execSQL(
				"CREATE TABLE conversations (" +
					"id TEXT NOT NULL PRIMARY KEY, " +
					"pinned INTEGER NOT NULL, " +
					"updatedAt INTEGER NOT NULL)",
			)
			connection.execSQL(
				"INSERT INTO conversations (id, pinned, updatedAt) " +
					"VALUES ('c1', 1, 1700000000000)",
			)

			InhumanDatabase.MIGRATION_36_37.migrate(connection)

			val statement = connection.prepare(
				"SELECT archivedAt, pinned, updatedAt FROM conversations WHERE id = 'c1'",
			)
			try {
				assertTrue(statement.step())
				assertTrue("an upgraded row must start out active", statement.isNull(0))
				assertEquals(1L, statement.getLong(1))
				assertEquals(1_700_000_000_000L, statement.getLong(2))
			} finally {
				statement.close()
			}
		} finally {
			connection.close()
		}
	}
}
