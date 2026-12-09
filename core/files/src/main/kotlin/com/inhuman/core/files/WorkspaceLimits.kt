package com.inhuman.core.files

/**
 * Hard ceilings on what one conversation's workspace may contain or hand back.
 *
 * These are enforced by the tools, not asked of the model. A model that ignores
 * its instructions can still only produce a bounded amount of damage, and the
 * app cannot be talked into reading a 4 GB file into memory or listing a
 * directory with a million entries in it.
 */
data class WorkspaceLimits(
	/** Largest single read. Beyond this the tool refuses rather than truncating. */
	val maxReadBytes: Long = 1L shl 20,            // 1 MiB

	/** Largest single write. */
	val maxWriteBytes: Long = 4L shl 20,           // 4 MiB

	/**
	 * Largest single file the **user** may import into the workspace.
	 *
	 * Separate from [maxWriteBytes] on purpose. That one is the ceiling on what
	 * the model may write, and 4 MiB of text or a document is already generous.
	 * A recording the user hands in is a different actor and a different size
	 * class -- a ten-minute voice memo is about 10 MB -- and sharing one number
	 * between the two is exactly what made a real recording un-importable.
	 *
	 * Still bounded: the workspace total, the free-space reserve and
	 * `WorkspaceTransfer`'s quota check all apply unchanged, and the model's own
	 * writes do not get this ceiling.
	 */
	val maxImportBytes: Long = 512L shl 20,        // 512 MiB

	/**
	 * Most entries one `list_files` call may return.
	 *
	 * This is a safety limit as much as a performance one: without it, an agent
	 * can be talked into walking a directory that brings the UI to its knees.
	 */
	val maxListEntries: Int = 500,

	/**
	 * Total bytes allowed in one workspace.
	 *
	 * Raised to 4 GiB on 2026-12-09, when this app started producing images that are
	 * themselves 4-35 MB: a 65 MP render is 22 MB, a tiled 4x is 35 MB, and a working
	 * session of a dozen renders plus their intermediates does not fit in 256 MiB. The
	 * number is generous because the **reserve** below is what actually protects the
	 * device: a quota smaller than the working set only teaches the user to delete
	 * things they still need.
	 */
	val maxTotalBytes: Long = 4L shl 30,           // 4 GiB

	/** Total files allowed in one workspace. */
	val maxFileCount: Int = 5_000,

	/** Free space that must remain on the volume after a write. */
	/**
	 * Free space that must remain on the volume after a write.
	 *
	 * The real safety limit, and the one that grew with the quota: 512 MiB of headroom
	 * means a full workspace still leaves the device able to save a backup or take a
	 * photo, which is what "the phone is full" actually costs a person.
	 */
	val reservedFreeBytes: Long = 512L shl 20,     // 512 MiB
)
