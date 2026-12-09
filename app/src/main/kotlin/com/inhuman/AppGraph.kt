package com.inhuman

import android.content.Context
import com.inhuman.core.data.AgentRepository
import com.inhuman.core.data.ConversationRepository
import com.inhuman.core.data.DataPaths
import com.inhuman.core.data.db.Database
import com.inhuman.core.data.db.InhumanDatabase
import com.inhuman.core.data.secret.SecureStore

/**
 * The objects that must exist once per process.
 *
 * There is still no general DI container (`InhumanApp` says why). This is the
 * narrow container the timed runner forced: a `Worker` is constructed by the
 * framework, long after `MainActivity`, and it needs the same database, the
 * same repository and the same Keystore-backed [SecureStore] the UI uses. Two
 * Room instances against one file serialise badly, and a second `SecureStore`
 * duplicates the cached Keystore key handle -- both are correctness bugs, not
 * tidiness.
 *
 * Everything here is lazy and thread-safe. The UI and the worker are the only
 * callers; tests construct their own repositories.
 */
object AppGraph {

	@Volatile
	private var secureStore: SecureStore? = null

	@Volatile
	private var database: InhumanDatabase? = null

	@Volatile
	private var conversations: ConversationRepository? = null

	@Volatile
	private var agents: AgentRepository? = null

	private val lock = Any()

	fun secure(context: Context): SecureStore {
		secureStore?.let { return it }
		synchronized(lock) {
			return secureStore ?: SecureStore(context.applicationContext).also { secureStore = it }
		}
	}

	fun database(context: Context): InhumanDatabase {
		database?.let { return it }
		synchronized(lock) {
			return database ?: Database.open(context.applicationContext).also { database = it }
		}
	}

	fun conversations(context: Context): ConversationRepository {
		conversations?.let { return it }
		synchronized(lock) {
			return conversations ?: ConversationRepository(
				database(context),
				DataPaths(context.applicationContext.filesDir),
				// Read per open, so a quota the user changes applies to the next
				// workspace call instead of after a restart.
				limits = { com.inhuman.core.data.WorkspaceQuota.limits(secure(context)) },
			).also { conversations = it }
		}
	}

	fun agents(context: Context): AgentRepository {
		agents?.let { return it }
		synchronized(lock) {
			return agents ?: AgentRepository(database(context), secure(context))
				.also { agents = it }
		}
	}
}
