package com.inhuman.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.inhuman.core.data.db.InhumanDatabase
import com.inhuman.core.data.db.UnreadState
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The 34 -> 35 migration for the home list's unseen-reply marker.
 *
 * The default is the contract: an upgraded install has no reply the user has
 * not seen, so every row starts with no badge. Any other default would put a
 * marker on conversations that were read before the feature existed.
 */
class UnreadStateMigrationTest {

	@Test
	fun `a v34 database gains an empty unread state`() {
		val connection = BundledSQLiteDriver().open(":memory:")
		try {
			connection.execSQL("CREATE TABLE conversations (id TEXT NOT NULL PRIMARY KEY)")
			connection.execSQL("INSERT INTO conversations (id) VALUES ('c1')")

			InhumanDatabase.MIGRATION_34_35.migrate(connection)

			assertEquals(
				UnreadState.NONE,
				text(connection, "SELECT unreadState FROM conversations WHERE id = 'c1'"),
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
