package com.inhuman.core.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.inhuman.core.data.db.InhumanDatabase
import com.inhuman.core.data.db.MaintenanceRunEntity
import com.inhuman.core.data.db.MaintenanceRunKind
import com.inhuman.core.data.db.MaintenanceRunOutcome
import com.inhuman.core.data.db.MessageEntity
import com.inhuman.core.data.db.SessionMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The repositories on a plain JVM.
 *
 * These used to be Android-only: they read `context.filesDir` and opened the
 * database from a `Context`, so nothing could exercise them without a device.
 * The roots are injected now, and this is the evidence that the same code opens
 * a real Room database and the same directory layout without Android.
 */
class ConversationRepositoryTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private lateinit var db: InhumanDatabase
	private lateinit var paths: DataPaths
	private lateinit var repository: ConversationRepository

	@Before
	fun setUp() {
		db = Room.inMemoryDatabaseBuilder<InhumanDatabase>()
			.setDriver(BundledSQLiteDriver())
			.build()
		paths = DataPaths(tmp.newFolder("files"))
		repository = ConversationRepository(db, paths)
	}

	@After
	fun tearDown() {
		db.close()
	}

	@Test
	fun `a scene keeps its persona snapshot on the conversation row`() = runBlocking {
		val persona = """{"systemPrompt":"You are the Archivist.","characterName":"Archivist","card":"{}"}"""
		val scene = """{"world":"a drowned library"}"""

		val created = repository.create(
			title = "Archivist",
			sceneJson = scene,
			rpSnapshotJson = persona,
			greeting = "You are late.",
		)

		assertEquals(persona, created.rpSnapshotJson)
		assertEquals(persona, repository.conversationEntity(created.id)?.rpSnapshotJson)
	}

	@Test
	fun `an ordinary conversation has no persona snapshot`() = runBlocking {
		val created = repository.create(title = "plain")

		assertEquals("", created.rpSnapshotJson)
	}

	@Test
	fun `the persona snapshot can be replaced deliberately`() = runBlocking {
		val created = repository.create(title = "Archivist", sceneJson = """{"world":"x"}""")
		val persona = """{"systemPrompt":"new","characterName":"n","card":"{}"}"""

		repository.setRoleplaySnapshot(created.id, persona)

		assertEquals(persona, repository.conversationEntity(created.id)?.rpSnapshotJson)
	}

	@Test
	fun `a conversation owns a temporary workspace directory`() = runBlocking {
		val conversation = repository.create(title = "JVM conversation")

		assertTrue(paths.workspaceDir(conversation.workspaceId).isDirectory)
		assertTrue(File(paths.workspacesRoot, conversation.workspaceId).isDirectory)

		repository.delete(conversation)

		assertFalse(paths.workspaceDir(conversation.workspaceId).exists())
		assertNull(db.conversations().byId(conversation.id))
	}

	@Test
	fun `a permanent workspace survives its conversation`() = runBlocking {
		val workspace = repository.createWorkspace("Shared")
		val directory = paths.workspaceDir(workspace.id)
		val conversation = repository.create(title = "One", workspaceId = workspace.id)

		repository.delete(conversation)

		assertTrue(directory.isDirectory)
		assertEquals(workspace.id, db.workspaces().byId(workspace.id)?.id)
	}

	@Test
	fun `messages append in transcript order`() = runBlocking {
		val conversation = repository.create(title = "Order")
		val user = message("m-user", conversation.id, null, "user", "hello", 1L)
		val assistant = message("m-assistant", conversation.id, user.id, "assistant", "hi", 2L)

		repository.appendMessage(user, null)
		repository.appendMessage(assistant, user.id)

		val loaded = repository.conversation(conversation.id)
		assertEquals(listOf("m-user", "m-assistant"), loaded?.messages?.map { it.id })
	}

	@Test
	fun `a scene starts with no tools a scene value and the greeting stored as its root`() = runBlocking {
		val sceneJson = """{"world":"The sea does not recede."}"""
		val conversation = repository.create(
			title = "Aster",
			tools = emptyList(),
			sceneJson = sceneJson,
			greeting = "  Aster looks up. \"You are late.\"  ",
		)

		val loaded = repository.conversation(conversation.id)!!
		// "[]" is an explicit empty selection; "" would mean every tool, which
		// is the opposite of the scene default.
		assertEquals("[]", loaded.entity.toolsJson)
		assertEquals(sceneJson, loaded.entity.sceneJson)
		// The greeting is the character actually speaking: one assistant root,
		// no fabricated user row, trimmed. The user's first message becomes its
		// child when the chat screen sends it.
		val greeting = loaded.messages.single()
		assertEquals("assistant", greeting.role)
		assertNull(greeting.parentId)
		assertEquals("Aster looks up. \"You are late.\"", greeting.content)
		// A greeting is a finished turn: a null finish reason reads as an
		// interrupted one and puts a Continue banner over a fresh scene.
		assertEquals("stop", greeting.finishReason)
	}

	@Test
	fun `an ordinary conversation has no scene and no greeting row`() = runBlocking {
		val conversation = repository.create(title = "Plain")

		val loaded = repository.conversation(conversation.id)!!
		assertEquals("", loaded.entity.sceneJson)
		assertTrue(loaded.messages.isEmpty())
	}

	@Test
	fun `a blank greeting is not written as an empty assistant row`() = runBlocking {
		val conversation = repository.create(title = "Blank", greeting = "   ")

		assertTrue(repository.conversation(conversation.id)!!.messages.isEmpty())
	}

	@Test
	fun `deleting a subtree is one transaction on the JVM`() = runBlocking {
		val conversation = repository.create(title = "Rewind")
		val user = message("t-user", conversation.id, null, "user", "hello", 1L)
		val reply = message("t-reply", conversation.id, user.id, "assistant", "hi", 2L)
		repository.appendMessage(user, null)
		repository.appendMessage(reply, user.id)

		repository.deleteSubtree(user.id, null, conversation.id)

		assertTrue(repository.conversation(conversation.id)?.messages.orEmpty().isEmpty())
	}

	@Test
	fun `switching provider clears the model and reasoning choices`() = runBlocking {
		val conversation = repository.create(title = "Switch")
		repository.setModel(conversation.id, "old-provider-model")
		repository.setReasoning(conversation.id, "high", thinking = true)

		repository.setProvider(conversation.id, "another-provider")

		val row = db.conversations().byId(conversation.id)
		assertEquals("another-provider", row?.providerId)
		assertNull(row?.model)
		assertNull(row?.reasoningEffort)
		assertFalse(row?.thinking ?: true)
	}

	@Test
	fun `usage rows keep the counting fields and the conversation title`() = runBlocking {
		val conversation = repository.create(title = "Usage test")
		repository.appendMessage(
			MessageEntity(
				id = "usage-assistant",
				conversationId = conversation.id,
				parentId = null,
				role = "assistant",
				content = "answer",
				createdAt = 10L,
				promptTokens = 100,
				completionTokens = 20,
				cachedPromptTokens = 40,
				reasoningTokens = 5,
			),
			null,
		)
		repository.appendMessage(
			MessageEntity(
				id = "usage-tool",
				conversationId = conversation.id,
				parentId = "usage-assistant",
				role = "tool",
				content = "Search results",
				createdAt = 11L,
				toolCallId = "call-1",
				toolName = "web_search",
			),
			"usage-assistant",
		)
		repository.appendMessage(
			MessageEntity(
				id = "usage-user",
				conversationId = conversation.id,
				parentId = "usage-tool",
				role = "user",
				content = "hello",
				createdAt = 12L,
			),
			"usage-tool",
		)

		val rows = repository.usageRows()

		assertEquals(2, rows.size)
		val assistant = rows.single { it.promptTokens != null }
		assertEquals("Usage test", assistant.conversationTitle)
		assertEquals(100, assistant.promptTokens)
		assertEquals(20, assistant.completionTokens)
		assertEquals(40, assistant.cachedPromptTokens)
		assertEquals(5, assistant.reasoningTokens)
		val tool = rows.single { it.toolName != null }
		assertEquals("web_search", tool.toolName)
		assertEquals("Search results", tool.resultPrefix)
	}

	/**
	 * The three states the column has to keep apart: not pinned (null), pinned
	 * with no file (`""`), and pinned with a block. Flattening the first two
	 * would either pin a file added later or re-read the workspace every turn.
	 */
	@Test
	fun `workspace instructions pin, replace and clear`() = runBlocking {
		val conversation = repository.create(title = "Pinned instructions")

		assertNull(db.conversations().byId(conversation.id)?.workspaceInstructions)

		repository.setWorkspaceInstructions(conversation.id, "--- BEGIN AGENTS.md ---\nuse tabs\n--- END AGENTS.md ---")
		assertEquals(
			"--- BEGIN AGENTS.md ---\nuse tabs\n--- END AGENTS.md ---",
			db.conversations().byId(conversation.id)?.workspaceInstructions,
		)

		repository.setWorkspaceInstructions(conversation.id, "")
		assertEquals("", db.conversations().byId(conversation.id)?.workspaceInstructions)

		repository.setWorkspaceInstructions(conversation.id, null)
		assertNull(db.conversations().byId(conversation.id)?.workspaceInstructions)
	}

	@Test
	fun `search follows the branch the transcript shows`() = runBlocking {
		val conversation = repository.create(title = "Branches")
		val user = message("b-user", conversation.id, null, "user", "question", 1L)
		repository.appendMessage(user, null)

		// Two alternatives at the same point. The second is selected, so the
		// first is not on screen.
		val first = message("b-first", conversation.id, user.id, "assistant", "needle in this answer", 2L)
		repository.appendMessage(first, user.id)
		val second = message("b-second", conversation.id, user.id, "assistant", "hay in this answer", 3L)
		repository.appendMessage(second, user.id)

		// A hit on the branch that is not displayed must not be offered: opening
		// it would show a transcript where the jumped-to message does not exist.
		assertTrue(repository.search("needle").isEmpty())
		assertEquals(listOf("b-second"), repository.search("hay").map { it.messageId })

		repository.selectBranch(user.id, first.id)
		assertEquals(listOf("b-first"), repository.search("needle").map { it.messageId })

		// The structural projection and the full transcript walk agree.
		assertEquals(
			listOf("b-user", "b-first"),
			repository.turnRows(conversation.id).map { it.id },
		)
	}

	@Test
	fun `a new conversation is classic unless the caller says otherwise`() = runBlocking {
		val classic = repository.create(title = "Classic")
		assertEquals(SessionMode.CLASSIC, db.conversations().byId(classic.id)?.sessionMode)

		val continuous = repository.create(
			title = "Continuous",
			sessionMode = SessionMode.CONTINUOUS,
		)
		assertEquals(SessionMode.CONTINUOUS, db.conversations().byId(continuous.id)?.sessionMode)

		// A typo must not turn automatic maintenance on: unknown reads classic.
		val typo = repository.create(title = "Typo", sessionMode = "continous")
		assertEquals(SessionMode.CLASSIC, db.conversations().byId(typo.id)?.sessionMode)
	}

	@Test
	fun `changing the session mode is configuration, not activity`() = runBlocking {
		val conversation = repository.create(title = "Mode switch")
		val before = db.conversations().byId(conversation.id)?.updatedAt

		repository.setSessionMode(conversation.id, SessionMode.CONTINUOUS)

		assertEquals(SessionMode.CONTINUOUS, db.conversations().byId(conversation.id)?.sessionMode)
		assertEquals(
			"switching the maintenance mode moved the conversation",
			before,
			db.conversations().byId(conversation.id)?.updatedAt,
		)

		repository.setSessionMode(conversation.id, "play")
		assertEquals(SessionMode.CLASSIC, db.conversations().byId(conversation.id)?.sessionMode)
	}

	@Test
	fun `a continuous brief records its coverage`() = runBlocking {
		val conversation = repository.create(title = "Brief", sessionMode = SessionMode.CONTINUOUS)
		val user = message("b-user", conversation.id, null, "user", "hello", 1L)
		repository.appendMessage(user, null)

		repository.saveContextSummary(
			conversationId = conversation.id,
			throughMessageId = user.id,
			summary = "a brief",
			kind = "auto",
			coveredTurns = 3,
			coveredMessages = 7,
			summaryTokens = 120,
			truncated = true,
		)

		val automatic = repository.contextSummary(conversation.id)
		assertEquals("a brief", automatic?.summary)
		assertEquals("auto", automatic?.kind)
		assertEquals(3, automatic?.coveredTurns)
		assertEquals(7, automatic?.coveredMessages)
		assertEquals(120, automatic?.summaryTokens)
		assertTrue(automatic?.truncated == true)

		// The classic call site keeps working unchanged: manual, no coverage.
		repository.saveContextSummary(conversation.id, user.id, "manual brief")
		val manual = repository.contextSummary(conversation.id)
		assertEquals("manual brief", manual?.summary)
		assertEquals("manual", manual?.kind)
		assertNull(manual?.coveredTurns)
		assertNull(manual?.coveredMessages)
		assertNull(manual?.summaryTokens)
		assertFalse(manual?.truncated ?: true)
	}

	@Test
	fun `maintenance runs survive a rewind and die with the conversation`() = runBlocking {
		val conversation = repository.create(title = "Maintenance")
		val other = repository.create(title = "Other")
		val user = message("run-user", conversation.id, null, "user", "hello", 1L)
		repository.appendMessage(user, null)

		repository.recordMaintenanceRun(run(conversation.id, "run-1", 10L))
		repository.recordMaintenanceRun(run(conversation.id, "run-2", 20L))
		repository.recordMaintenanceRun(run(other.id, "run-3", 30L))

		assertEquals(
			listOf("run-2", "run-1"),
			repository.maintenanceRuns(conversation.id).map { it.id },
		)
		assertEquals(3, repository.allMaintenanceRuns().size)

		// The request was paid for, so rewinding the turn must not erase it.
		repository.deleteSubtree(user.id, null, conversation.id)
		assertEquals(2, repository.maintenanceRuns(conversation.id).size)

		// Deleting the conversation removes its ledger rows, and only its own.
		repository.delete(db.conversations().byId(conversation.id)!!)
		assertTrue(repository.maintenanceRuns(conversation.id).isEmpty())
		assertEquals(listOf("run-3"), repository.allMaintenanceRuns().map { it.id })
	}

	@Test
	fun `a switch to a permanent workspace keeps the old temporary one when asked`() = runBlocking {
		val conversation = repository.create(title = "Switch me")
		val old = repository.workspaceRecord(conversation.workspaceId)!!
		val target = repository.createWorkspace("Project")
		File(paths.workspaceDir(old.id), "notes.txt").writeText("kept")

		val result = repository.switchWorkspace(
			conversation,
			target.id,
			ConversationRepository.LeaveWorkspace.Keep("Kept folder"),
		)

		assertEquals(target.id, result?.workspace?.id)
		assertEquals(target.id, repository.conversationEntity(conversation.id)?.workspaceId)
		val promoted = repository.workspaceRecord(old.id)
		assertEquals(true, promoted?.isPermanent)
		assertEquals("Kept folder", promoted?.name)
		assertEquals("kept", File(paths.workspaceDir(old.id), "notes.txt").readText())
	}

	@Test
	fun `a switch that deletes the temporary workspace removes its row and directory`() = runBlocking {
		val conversation = repository.create(title = "Delete me")
		val old = conversation.workspaceId
		val target = repository.createWorkspace("Project")
		File(paths.workspaceDir(old), "notes.txt").writeText("gone")

		val result = repository.switchWorkspace(
			conversation,
			target.id,
			ConversationRepository.LeaveWorkspace.Delete,
		)

		assertEquals(target.id, result?.workspace?.id)
		assertNull(repository.workspaceRecord(old))
		assertFalse(paths.workspaceDir(old).exists())
		assertEquals(target.id, repository.conversationEntity(conversation.id)?.workspaceId)
	}

	@Test
	fun `a switch tags the old snapshots instead of dropping them, and they stay inert`() = runBlocking {
		val conversation = repository.create(title = "Snapshots")
		val target = repository.createWorkspace("Project")
		// A conversation with a turn: its pinned block describes that turn, so
		// a switch must not drop it (the empty case is the next test).
		repository.appendMessage(message("snap-user", conversation.id, null, "user", "hello", 1L), null)
		val turn = "turn-1"
		assertTrue(repository.captureStartCheckpoint(conversation, turn))
		val turnDir = SnapshotStore.turnDir(paths.rollbackDir(conversation.id), turn)
		assertTrue(repository.hasStartCheckpoint(conversation.id, turn))
		repository.setWorkspaceInstructions(conversation.id, "AGENTS block")

		assertTrue(
			repository.switchWorkspace(
				conversation,
				target.id,
				ConversationRepository.LeaveWorkspace.Keep("Kept"),
			) != null,
		)

		// Tagged with the workspace it was captured in, and still on disk.
		assertEquals(conversation.workspaceId, SnapshotStore.workspaceOf(turnDir))
		assertTrue(turnDir.isDirectory)
		// Not a rewind point for the new workspace: a restore would replace the
		// new workspace's tree with the old folder's contents.
		assertFalse(repository.hasStartCheckpoint(conversation.id, turn))
		val moved = repository.conversationEntity(conversation.id)!!
		assertFalse(repository.restoreCheckpoint(moved, turn, SnapshotStore.START))
		// The pinned block is not re-read by a switch.
		assertEquals("AGENTS block", moved.workspaceInstructions)

		// Switching back re-enables the same point.
		assertFalse(repository.hasStartCheckpoint(conversation.id, turn))
		repository.switchWorkspace(moved, conversation.workspaceId, null)
		assertTrue(repository.hasStartCheckpoint(conversation.id, turn))
	}

	@Test
	fun `a switch drops the pinned block of a conversation that never sent`() = runBlocking {
		val conversation = repository.create(title = "Blank")
		val target = repository.createWorkspace("Project")
		// What a rewind to empty, or a manual reload, leaves on a row with no
		// messages: a block describing a transcript that no longer exists.
		repository.setWorkspaceInstructions(conversation.id, "rules for the old folder")

		val result = repository.switchWorkspace(
			conversation,
			target.id,
			ConversationRepository.LeaveWorkspace.Delete,
		)

		assertEquals(target.id, result?.workspace?.id)
		val moved = repository.conversationEntity(conversation.id)!!
		assertEquals(target.id, moved.workspaceId)
		// Dropped in the same UPDATE as the pointer, so the first request reads
		// the new workspace's AGENTS.md instead of the old folder's rules.
		assertNull(moved.workspaceInstructions)
	}

	@Test
	fun `deleting the temporary workspace on a switch deletes its rewind points`() = runBlocking {
		val conversation = repository.create(title = "Gone")
		val target = repository.createWorkspace("Project")
		assertTrue(repository.captureStartCheckpoint(conversation, "turn-1"))
		val turnDir = SnapshotStore.turnDir(paths.rollbackDir(conversation.id), "turn-1")

		repository.switchWorkspace(
			conversation,
			target.id,
			ConversationRepository.LeaveWorkspace.Delete,
		)

		assertFalse(turnDir.exists())
	}

	@Test
	fun `a pre-tag turn is tagged with the workspace it was captured in`() = runBlocking {
		val conversation = repository.create(title = "Legacy")
		val target = repository.createWorkspace("Project")
		assertTrue(repository.captureStartCheckpoint(conversation, "turn-1"))
		val turnDir = SnapshotStore.turnDir(paths.rollbackDir(conversation.id), "turn-1")
		// The meta shape written before the workspace tag existed.
		File(turnDir, "meta.json").writeText("""{"version":1,"token":"turn-1","createdAt":0}""")
		assertNull(SnapshotStore.workspaceOf(turnDir))

		repository.switchWorkspace(
			conversation,
			target.id,
			ConversationRepository.LeaveWorkspace.Keep("Kept"),
		)

		// The backfill runs before the row moves, so no turn is left ambiguous.
		assertEquals(conversation.workspaceId, SnapshotStore.workspaceOf(turnDir))
	}

	@Test
	fun `a switch that is not allowed changes nothing`() = runBlocking {
		val conversation = repository.create(title = "Mine")
		val other = repository.create(title = "Theirs")
		val before = repository.conversationEntity(conversation.id)

		// Another conversation's temporary workspace cannot be adopted.
		assertNull(
			repository.switchWorkspace(
				conversation,
				other.workspaceId,
				ConversationRepository.LeaveWorkspace.Delete,
			),
		)
		// Leaving a temporary workspace needs a decision.
		assertNull(
			repository.switchWorkspace(conversation, repository.createWorkspace("P").id, null),
		)
		assertEquals(before?.workspaceId, repository.conversationEntity(conversation.id)?.workspaceId)
		assertTrue(paths.workspaceDir(conversation.workspaceId).exists())
	}

	@Test
	fun `an untouched conversation is deleted when it is abandoned`() = runBlocking {
		val conversation = repository.create(title = "Blank")
		val workspace = conversation.workspaceId

		assertTrue(repository.deleteIfUntouched(conversation.id))

		assertNull(repository.conversationEntity(conversation.id))
		assertNull(repository.workspaceRecord(workspace))
		assertFalse(paths.workspaceDir(workspace).exists())
	}

	@Test
	fun `a conversation with a message is not abandoned`() = runBlocking {
		val conversation = repository.create(title = "Used")
		repository.appendMessage(
			message("used-user", conversation.id, null, "user", "hello", 1L),
			null,
		)

		assertFalse(repository.deleteIfUntouched(conversation.id))
		assertNotNull(repository.conversationEntity(conversation.id))
	}

	@Test
	fun `an untouched conversation with files in its temporary workspace is kept`() = runBlocking {
		val conversation = repository.create(title = "Imported")
		val file = File(paths.workspaceDir(conversation.workspaceId), "notes.txt")
		file.writeText("the user put this here")

		// Files can arrive through the Files screen without a message being
		// sent; an automatic delete must not take them.
		assertFalse(repository.deleteIfUntouched(conversation.id))
		assertNotNull(repository.conversationEntity(conversation.id))
		assertEquals("the user put this here", file.readText())
	}

	@Test
	fun `a scene with no messages is not abandoned`() = runBlocking {
		// A scene is created content, not a blank conversation: it may have no
		// greeting at all and must still be there when the user comes back.
		val conversation = repository.create(
			title = "Scene",
			sceneJson = """{"setting":"a drowned library"}""",
			rpSnapshotJson =
				"""{"systemPrompt":"You are the Archivist.","characterName":"Archivist","card":"{}"}""",
		)

		assertFalse(repository.deleteIfUntouched(conversation.id))
		assertNotNull(repository.conversationEntity(conversation.id))
	}

	@Test
	fun `an untouched conversation in a permanent workspace leaves the workspace alone`() = runBlocking {
		val workspace = repository.createWorkspace("Project")
		val material = File(paths.workspaceDir(workspace.id), "material.txt")
		material.writeText("stays")
		val conversation = repository.create(title = "Blank", workspaceId = workspace.id)

		assertTrue(repository.deleteIfUntouched(conversation.id))

		assertNull(repository.conversationEntity(conversation.id))
		assertNotNull(repository.workspaceRecord(workspace.id))
		assertEquals("stays", material.readText())
	}

	@Test
	fun `a temporary workspace the owner switched away from is swept`() = runBlocking {
		val conversation = repository.create(title = "Sweep")
		// What a cancelled "new temporary workspace" leaves behind: the owner
		// exists, but it does not point here.
		val spare = repository.createTemporaryWorkspace(conversation.id, "Scratch")
		assertTrue(paths.workspaceDir(spare.id).exists())

		val swept = repository.sweepOrphanedWorkspaces()

		assertTrue(spare.id in swept)
		assertNull(repository.workspaceRecord(spare.id))
		assertFalse(paths.workspaceDir(spare.id).exists())
		assertTrue(paths.workspaceDir(conversation.workspaceId).exists())
	}

	@Test
	fun `fork copies the active branch with new ids and leaves the source untouched`() = runBlocking {
		val workspace = repository.createWorkspace("Workshop")
		val scene = """{"world":"A drowned library","state":{"fields":{}}}"""
		val persona = """{"systemPrompt":"You are the Archivist.","characterName":"Archivist","card":"{}"}"""
		val source = repository.create(
			title = "Archivist",
			workspaceId = workspace.id,
			tools = emptyList(),
			sceneJson = scene,
			rpSnapshotJson = persona,
			greeting = "You are late.",
			providerId = "provider-a",
			model = "model-a",
			thinking = true,
		)
		val user = message("user-1", source.id, null, "user", "The door opens.", 10L)
			.copy(rpStateJson = """{"fields":{}}""")
		val reply = message("reply-1", source.id, user.id, "assistant", "It was never shut.", 11L)
			.copy(rpStateJson = """{"fields":{"door":"open"}}""", reasoning = "because")
		repository.appendMessage(user, null)
		repository.appendMessage(reply, user.id)
		repository.setWorkspaceInstructions(source.id, "pinned block")
		val sourceRowsBefore = db.messages().all(source.id)

		val forked = repository.forkConversation(source, "Archivist (fork)")

		assertEquals("Archivist (fork)", forked.title)
		assertEquals(workspace.id, forked.workspaceId)
		assertEquals("[]", forked.toolsJson)
		assertEquals(scene, forked.sceneJson)
		assertEquals(persona, forked.rpSnapshotJson)
		assertEquals("provider-a", forked.providerId)
		assertEquals("model-a", forked.model)
		assertTrue(forked.thinking)
		assertEquals("pinned block", repository.conversationEntity(forked.id)?.workspaceInstructions)

		val copied = repository.conversation(forked.id)?.messages.orEmpty()
		assertEquals(listOf("user", "assistant"), copied.map { it.role })
		assertEquals(
			listOf("The door opens.", "It was never shut."),
			copied.map { it.content },
		)
		// New rows, same content: two conversations may not share message ids.
		assertEquals(copied.size, copied.map { it.id }.distinct().size)
		assertFalse(copied.any { it.id == user.id || it.id == reply.id })
		assertNull(copied.first().parentId)
		assertEquals(copied.first().id, copied.last().parentId)
		assertEquals("because", copied.last().reasoning)
		assertEquals("""{"fields":{"door":"open"}}""", copied.last().rpStateJson)

		// The source keeps every row, with its own ids and snapshots.
		val sourceRowsAfter = db.messages().all(source.id)
		assertEquals(sourceRowsBefore.map { it.id }, sourceRowsAfter.map { it.id })
		assertEquals(sourceRowsBefore.map { it.content }, sourceRowsAfter.map { it.content })
	}

	@Test
	fun `fork copies only the selected branch`() = runBlocking {
		val source = repository.create(title = "Branches")
		val root = message("root", source.id, null, "user", "start", 1L)
		val first = message("first", source.id, root.id, "assistant", "first answer", 2L)
		val second = message("second", source.id, root.id, "assistant", "second answer", 3L)
		repository.appendMessage(root, null)
		repository.appendMessage(first, root.id)
		repository.appendMessage(second, root.id)
		repository.selectBranch(root.id, first.id)

		val forked = repository.forkConversation(source, "Branches (fork)")

		val copied = repository.conversation(forked.id)?.messages.orEmpty()
		assertEquals(listOf("first answer"), copied.filter { it.role == "assistant" }.map { it.content })
		// Both siblings still exist in the source; only the chosen one moved.
		val sourceReplies = db.messages().all(source.id).filter { it.role == "assistant" }
		assertEquals(setOf("first answer", "second answer"), sourceReplies.map { it.content }.toSet())
		assertEquals(listOf("root", "first"), repository.conversation(source.id)?.messages?.map { it.id })
	}

	@Test
	fun `fork of a temporary-workspace scene gets its own workspace`() = runBlocking {
		val source = repository.create(
			title = "Temporary",
			sceneJson = """{"world":"x"}""",
			greeting = "hi",
		)

		val forked = repository.forkConversation(source, "Temporary (fork)")

		assertTrue(forked.workspaceId != source.workspaceId)
		assertTrue(paths.workspaceDir(forked.workspaceId).isDirectory)
		// The source is still owned by its own temporary workspace.
		assertEquals(source.workspaceId, db.conversations().byId(source.id)?.workspaceId)
	}

	@Test
	fun `archiving keeps the row, its messages and its workspace`() = runBlocking {
		val conversation = repository.create(title = "Old thread")
		repository.appendMessage(
			message("archive-user", conversation.id, null, "user", "hello", 1L),
			null,
		)
		repository.setPinned(conversation.id, true)
		val before = repository.conversationEntity(conversation.id)!!

		repository.archive(conversation.id)

		val archived = repository.conversationEntity(conversation.id)!!
		assertNotNull(archived.archivedAt)
		// A pin belongs to the home list; restoring must not resurrect it.
		assertFalse(archived.pinned)
		// Archive is not activity: the row keeps its old place in the order.
		assertEquals(before.updatedAt, archived.updatedAt)
		assertTrue(repository.allActive().none { it.id == conversation.id })
		assertTrue(repository.all().any { it.id == conversation.id })
		assertEquals(1, db.messages().countFor(conversation.id))
		assertTrue(paths.workspaceDir(conversation.workspaceId).isDirectory)
	}

	@Test
	fun `unarchiving returns the row to the active list at its old position`() = runBlocking {
		val first = repository.create(title = "First")
		val second = repository.create(title = "Second")
		repository.appendMessage(
			message("second-user", second.id, null, "user", "newer", 2L),
			null,
		)
		val orderBefore = repository.allActive().map { it.id }
		val timestampBefore = repository.conversationEntity(first.id)!!.updatedAt

		repository.archive(first.id)
		repository.unarchive(first.id)

		val restored = repository.conversationEntity(first.id)!!
		assertNull(restored.archivedAt)
		assertEquals(timestampBefore, restored.updatedAt)
		assertEquals(orderBefore, repository.allActive().map { it.id })
	}

	@Test
	fun `bulk archive moves exactly the named conversations`() = runBlocking {
		val a = repository.create(title = "A")
		val b = repository.create(title = "B")
		val kept = repository.create(title = "Kept")

		val count = repository.archiveConversations(listOf(a, b))

		assertEquals(2, count)
		assertEquals(
			listOf(kept.id),
			repository.allActive().map { it.id },
		)
		assertEquals(2, repository.all().count { it.archivedAt != null })
	}

	@Test
	fun `search reads only the list it is asked for`() = runBlocking {
		val active = repository.create(title = "Needle active")
		val archived = repository.create(title = "Needle archived")
		repository.appendMessage(
			message("active-msg", active.id, null, "user", "a visible phrase", 1L),
			null,
		)
		repository.appendMessage(
			message("archived-msg", archived.id, null, "user", "a hidden phrase", 2L),
			null,
		)
		repository.archive(archived.id)

		val home = repository.search("Needle")
		val archive = repository.search("Needle", archived = true)

		assertEquals(listOf(active.id), home.map { it.conversationId }.distinct())
		assertEquals(listOf(archived.id), archive.map { it.conversationId }.distinct())
		// The message query filters before its LIMIT too, not after.
		assertEquals(
			listOf(active.id),
			repository.search("phrase").map { it.conversationId }.distinct(),
		)
		assertEquals(
			listOf(archived.id),
			repository.search("phrase", archived = true).map { it.conversationId }.distinct(),
		)
	}

	@Test
	fun `an archived conversation is never deleted for being empty`() = runBlocking {
		val conversation = repository.create(title = "Empty but kept")
		repository.archive(conversation.id)

		assertFalse(repository.deleteIfUntouched(conversation.id))
		assertNotNull(repository.conversationEntity(conversation.id))
	}

	private fun message(
		id: String,
		conversationId: String,
		parentId: String?,
		role: String,
		content: String,
		createdAt: Long,
	) = MessageEntity(
		id = id,
		conversationId = conversationId,
		parentId = parentId,
		role = role,
		content = content,
		createdAt = createdAt,
	)

	private fun run(
		conversationId: String,
		id: String,
		at: Long,
	) = MaintenanceRunEntity(
		id = id,
		conversationId = conversationId,
		at = at,
		kind = MaintenanceRunKind.AUTO,
		model = "demo-model",
		inputTokens = 100,
		outputTokens = 20,
		omittedMessages = 4,
		omittedTurns = 2,
		outcome = MaintenanceRunOutcome.OK,
	)
}
