# conversation-archive — archive as a list state, not a softer delete

**Status: implemented 2026-12-06 (schema v37).**
Design and decision record. Current behaviour is described in
[04-data-persistence.md](../04-data-persistence.md) and
[06-agent-loop-ui.md](../06-agent-loop-ui.md); the invariant is
[07-gotchas.md](../07-gotchas.md) A53.

## 1. The problem

The home list's only way to get a conversation out of the way was **delete**,
and delete is permanent: the transcript, its rollback snapshots and a temporary
workspace's files are gone, and the confirmation says so. A user with years of
chat logs therefore had two choices: keep everything in one ever-growing list,
or destroy what they no longer need in front of them.

The UX audit already named this (`ux-gap-vs-mature-products.md` §2.2, P2-3) and
set the constraint that decides the shape: **not "archive as delete"**. An
archive must be a recoverable, independently searchable state; deleting stays a
confirmed, irreversible action. The audit also warned that ChatGPT's archive is
described by users as a trap, which is what happens when the archived list is
hard to find or when archiving quietly removes the conversation from every
route back.

## 2. What was decided

### 2.1 One nullable column, one split

`conversations.archivedAt` is a nullable timestamp. `NULL` is the home list; a
timestamp is the archive, and it orders the archived list newest first (ties,
which the bulk action creates, fall back to last activity and then id). There is
no `deletedAt`, no soft-delete flag, no second table:

- A second "deleted but not gone" state would make two ways for a conversation
  to be absent and turn the archive into a trash can. Delete stays the one
  irreversible action, with its existing confirmation and file count.
- The workspace hubs and the orphan sweep already read every conversation row.
  Reusing that one flow and splitting it in the home view model
  (`splitConversations`) means the two lists cannot disagree for a frame while
  the write lands.

`unarchive` writes `NULL`. Archiving clears `pinned` and leaves `updatedAt`
alone, so a restored conversation returns to its old position rather than
jumping to the top as if it had just been used.

### 2.2 Archive is not a delete and not a capability

Nothing except the column changes. The row, messages, workspace (temporary or
permanent), rewind snapshots, tool selection, approvals, SSH/download/local-fetch
consents, trial budget, scene snapshot and scheduled run are untouched. A timed
run on an archived conversation still runs; its notification still opens the
chat. Opening an archived conversation does not silently restore it -- the row
stays archived until **Restore** is tapped.

### 2.3 The archive must be findable and searchable

- **Door.** When the archive is non-empty, a compact `Archived · N conversations`
  row sits under the home list. It is hidden while searching or selecting, and
  absent while the archive is empty (an entry leading to an empty list would be
  furniture). The row menu's **Archive** is the way in, so without this door the
  list would be unreachable after the single use that put something there.
- **Window.** A full-screen window on a phone, capped and rounded on a wide
  window (the scene picker's shape). Rows show the title, scene badge, archive
  date, workspace and assistant; each can be opened, restored, or deleted
  through the home list's own delete confirmation.
- **Own search.** The home search filters `archivedAt IS NULL`; the archive's
  field filters `IS NOT NULL`. Both filters live in SQL **before** each query's
  `LIMIT`, so one list cannot exhaust the other's allowance. Two separate query
  states in the view model keep a home search from reappearing in the archive
  window.

### 2.4 Bulk archive

The home selection bar gains **Archive** beside Delete. It is one `UPDATE` for
exactly the checked rows (no filesystem work), clears selection whether or not
every row moved, and reports a partial result by count. Restoring is per row:
bulk restore has no use case yet and would need a second selection UI in the
archive window.

### 2.5 Deliberately unchanged

- **Delete** still asks, still names the file count and the workspace, and is
  still irreversible.
- **The auto-delete of an untouched conversation when it is left**
  (`deleteIfUntouched`) now refuses archived rows: an archived empty row is a
  decision, not an abandoned draft.
- **Launch and the share picker** use `allActive()`: reopening a conversation
  the user put away, or copying a shared file where they will not see it, would
  be a surprise. The archive window opens rows by id, so it is unaffected.
- **The workspace hubs, orphan sweep and full backup** use every row. A
  workspace's conversation count must match what its bulk delete removes, and a
  backup must restore the archive.
- **The single-conversation bundle** (`ConversationBundle`) is transcript
  content, not list state; importing one creates an active conversation. The
  bundle format does not change.

## 3. Rejected options

| Option | Why not |
| --- | --- |
| `deletedAt` / soft delete, with an archive screen as a recycle bin | Two irreversible-looking actions collide; the proposal's constraint is that delete stays delete and archive is a separate recoverable state. A retention period would need its own product decision (and a sweep). |
| Auto-delete after N days in the archive | Silent destruction of user data; "archived" would become "scheduled for deletion". Refused by the same rule as background backup writers. |
| Archive as a permission level or a "read-only" state | Archive changes no capability; read-only would be a new enforcement surface with nothing to enforce that the transcript does not already do. |
| Restoring automatically when an archived row is opened | The user asked to put it away; opening for a look is not a request to bring it back. Restore is one explicit tap. |
| Showing archived rows in the home search with an "Archived" tag | Mixing the lists makes "archived" mean "hidden except when you search", which is the confusing half-state the audit warned about. The archive has its own search. |
| A trash can for deleted conversations (undo) | A different feature with a different data-retention decision (`ux-gap` P1-1); archive does not pretend to be one. |

## 4. Data and verification

- Schema v37, `MIGRATION_36_37`: `ALTER TABLE conversations ADD COLUMN
  archivedAt INTEGER`, nullable, no default. Every existing row starts active.
- `ArchiveMigrationTest` (JVM): the column appears null and pin/timestamp are
  untouched. `CurrentSchemaMigrationTest` walks the whole chain to v37.
- `ConversationRepositoryTest`: archive keeps the row, messages and workspace;
  restore returns the old order and timestamp; bulk archive moves exactly the
  named rows; search reads only the requested list (title and message queries);
  an archived empty conversation is never auto-deleted.
- `ConversationArchiveTest` (pure JVM): active order is preserved, archived
  order is archive time with an id tie-break.
- Device: `tools/build-and-shot.ps1`, then the archive path on the phone and
  tablet window ratios (hidden door when empty, archive, search, restore,
  delete confirmation above the archive window).

## 5. Open questions (not blocking)

- Should an archived conversation still show on the workspace hub's conversation
  list? Today it does (the hub is a management surface, not the home list), and
  its count feeds the bulk-delete warning. If the hub should hide it, that is a
  display filter on the hub, not a schema change.
- Should the archived list offer multi-select (bulk restore / bulk delete)? Not
  yet: the common case is one old conversation at a time, and the archive
  window's rows already carry both actions.
