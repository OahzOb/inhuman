package com.inhuman.core.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.inhuman.core.data.db.InhumanDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opens the current schema on the JVM.
 *
 * The schema, entities and DAOs live in this module now; `:core:data` depends
 * on it. The test is the JVM counterpart of the Android migration
 * instrumentation tests.
 */
class CurrentSchemaTest {

	@Test
	fun `current schema opens and queries on the JVM`() = runBlocking {
		val db = Room.inMemoryDatabaseBuilder<InhumanDatabase>()
			.setDriver(BundledSQLiteDriver())
			.build()
		try {
			assertTrue(db.workspaces().all().isEmpty())
			assertTrue(db.approvals().count("none") == 0)
			assertTrue(db.savedPrompts().all().isEmpty())
			assertTrue(db.messages().all("none").isEmpty())
			// v23 tables and columns are queryable on the current schema.
			assertTrue(db.maintenanceRuns().all().isEmpty())
			assertNull(db.conversations().sessionMode("none"))
			// v37's active-list query is valid SQL against the current schema.
			assertTrue(db.conversations().allActive().isEmpty())
		} finally {
			db.close()
		}
	}
}
