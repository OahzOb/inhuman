package com.inhuman.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.inhuman.core.data.db.InhumanDatabase
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The 32 -> 33 migration for the per-message role-play status snapshot.
 *
 * The column is nullable on purpose: a null snapshot means "this row has no
 * status recorded", which is different from "the status was empty". An upgraded
 * transcript has no snapshots at all, so the default must be null rather than an
 * empty string that the page would try to decode.
 */
class RpStateSnapshotMigrationTest {

	@Test
	fun `a v32 database gains a nullable rpStateJson`() {
		val connection = BundledSQLiteDriver().open(":memory:")
		try {
			connection.execSQL(
				"CREATE TABLE messages (id TEXT NOT NULL PRIMARY KEY, role TEXT NOT NULL)",
			)
			connection.execSQL("INSERT INTO messages (id, role) VALUES ('m1', 'assistant')")

			InhumanDatabase.MIGRATION_32_33.migrate(connection)

			assertNull(
				text(connection, "SELECT rpStateJson FROM messages WHERE id = 'm1'"),
			)
		} finally {
			connection.close()
		}
	}

	private fun text(connection: SQLiteConnection, sql: String): String? {
		val statement = connection.prepare(sql)
		try {
			if (!statement.step()) return null
			return if (statement.isNull(0)) null else statement.getText(0)
		} finally {
			statement.close()
		}
	}
}
