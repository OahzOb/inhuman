package com.inhuman.core.data

import com.inhuman.core.data.secret.SecureStore
import com.inhuman.core.files.WorkspaceLimits

/**
 * The workspace size the **user** allows, as opposed to the default the code ships.
 *
 * Raising it is ordinary. Lowering it is the interesting case: nothing is deleted to
 * meet the new number. A workspace already above it keeps its files and simply cannot
 * grow -- `SessionWorkspace.quotaRefusal` refuses anything that adds bytes and names how
 * far over the user is, while deleting and overwriting with a smaller file stay legal.
 * That way the limit is a target the user reaches by removing what they no longer need,
 * not a purge they did not ask for.
 */
object WorkspaceQuota {

	/** Where the chosen byte ceiling is stored. */
	const val KEY = "workspace.quota_bytes"

	/** The sizes the UI offers, smallest first. 4 GiB is the default in the code. */
	val OPTIONS: List<Long> = listOf(1L shl 30, 4L shl 30, 8L shl 30)

	fun bytes(secure: SecureStore): Long =
		secure.get(KEY)?.toLongOrNull()?.takeIf { it >= 64L shl 20 } ?: WorkspaceLimits().maxTotalBytes

	fun set(secure: SecureStore, bytes: Long) {
		secure.put(KEY, bytes.toString())
	}

	/**
	 * Limits for one workspace, with the user's ceiling applied.
	 *
	 * The import ceiling follows the quota downward so a workspace can never accept one
	 * file larger than the whole ceiling.
	 */
	fun limits(secure: SecureStore): WorkspaceLimits {
		val total = bytes(secure)
		return WorkspaceLimits(
			maxTotalBytes = total,
			maxImportBytes = minOf(WorkspaceLimits().maxImportBytes, total),
		)
	}
}
