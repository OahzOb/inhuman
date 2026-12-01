package com.inhuman.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.inhuman.core.data.db.InhumanDatabase
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The 33 -> 34 migration for the workshop's readable-conversation list.
 *
 * The default is the contract: an upgraded install has shared nothing, so the
 * workshop's `read_conversation` helper stays absent. A wrong default (or a
 * nullable column that decodes to "everything") would hand the agent a read
 * path the user never chose.
 */
class SharedConversationsMigrationTest {

	@Test
	fun `a v33 database gains an empty readable list`() {
		val connection = BundledSQLiteDriver().open(":memory:")
		try {
			connection.execSQL("CREATE TABLE workspaces (id TEXT NOT NULL PRIMARY KEY)")
			connection.execSQL("INSERT INTO workspaces (id) VALUES ('w1')")

			InhumanDatabase.MIGRATION_33_34.migrate(connection)

			assertEquals(
				"",
				text(connection, "SELECT readableConversationsJson FROM workspaces WHERE id = 'w1'"),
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
