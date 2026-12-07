# Role-play input marks

**Status: implemented 2026-12-01; interaction amended 2026-12-07 (the mark row
is attached to composer focus and a chip can insert an empty pair at the caret,
so marking no longer requires selecting text).** The composer can mark a
selected span as speech, action or director instruction; the default is
unchanged plain text.
Code: `app/.../ui/chat/SceneInputMarks.kt` (pure edits),
`SceneInputMarksTest` (JVM), the `Composer` mark row in `ChatScreen.kt`, and
`RoleplayPrompt.PLAYER_INPUT_CONVENTIONS` in `core/engine/.../roleplay/`.

## The problem

In a scene the player writes two different kinds of thing into one field: what
their character says or does, and occasionally an instruction to the author
("skip to the morning", "make her suspicious"). Models read most of this from
context, but the same sentence can be either -- "the lamp goes out" is a line of
narration if the character did it and a director note if it should merely
happen. The feature is a way to be explicit, not a new way to type.

The ordinary case must not pay for it: most messages have no director note and
should stay exactly as they were before the feature existed.

## The decision

**Default: plain text.** A message typed and sent is sent unchanged; the app
adds nothing, parses nothing and does not classify it.

**Optional: mark while typing, or mark a selection after it is typed.** In a
role-play scene the four-chip row is attached to the composer's focus. A chip
tapped with a plain caret inserts an empty wrapper and leaves the caret inside
(`「」`, `（）`, `【导演：】`), so the next typed characters are the marked span and
no selection handles are involved; tapping the same chip again on that empty pair
removes it. A chip tapped with a selection wraps (or unwraps) the selection
instead. An unfocused composer pays no height and there is no mode to switch.

| chip | wrapper | caret tap | selection tap |
|---|---|---|---|
| 台词 / Line | `「` … `」` | inserts `「」` | wraps / unwraps |
| 动作 / Action | `（` … `）` | inserts `（）` | wraps / unwraps |
| 剧情 / Director | `【导演：` … `】` | inserts `【导演：】` | wraps / unwraps |
| 清除 / Clear | removes one wrapper | removes the one at the caret | removes the one the selection touches |

The edit is a format toggle, not an append: tapping the same chip on an
already-wrapped span removes the wrapper instead of nesting it, and 清除 removes
one layer of any kind (nested marks peel from the inside out). Whitespace at the
ends of the selection stays outside the wrapper, so the brackets hug the words.
The "already wrapped" test also accepts a selection that covers only the wrapped
content, which is what dragging inside a wrapped span usually selects. A caret
inside a *filled* wrapper inserts a new pair rather than stripping it -- deleting
a filled mark is 清除's job, and a stray cursor move must not delete text.

The wrappers were chosen because the reply display already recognises them
(`RoleplayTypography`: `「...」`/`"..."` speech, `（...）`/`*...*` action) and
because they are ordinary CJK punctuation, not a syntax. The stored message,
the request, copy, export and search all see the same characters.

## Why not the alternatives

- **A custom syntax the player types** (`>speech` `*action*` `#director`) turns
  the composer into a markup editor: the user has to remember delimiters, an
  escaped `*` needs a rule, and a line that happens to start with a dash would
  silently change meaning. It also renders the same characters in export and
  copy, so the "plain message" promise is already gone.
- **A multi-field composer** (one box for a line, one for an action, one for an
  instruction) forces every message through a permanent mode and a per-field
  cursor; the common case -- one line of narration -- becomes three boxes to
  ignore, and a message that mixes narration with a quoted line no longer fits
  any single box.
- **AI Dungeon / SillyTavern-style mode buttons** that set what the *next*
  message means ("Do", "Say", "Story") are a hidden state: the field looks the
  same whether the message will be read as in-character action or as out-of-
  character direction, so the user must remember a mode and a forgotten toggle
  misreads the whole turn. They also usually prepend a prefix the user never
  sees, which is exactly the invisible rewriting this app avoids.
- **A hidden classification request** ("was this a director note?") costs a
  model call per message, can be wrong in a way the user cannot see, and would
  put the user's own text through a second inference just to interpret it. The
  explicit gesture is cheaper and deterministic.

## The system contract

The marks are meaningless to the model unless something explains them, so
`RoleplayPrompt.systemSections` now includes a fixed
`PLAYER_INPUT_CONVENTIONS` block after the scene block:

> 玩家消息的标记约定（这是玩家的输入格式，不是你要模仿的输出格式）：
> - 「…」或“…”：玩家角色说出的话。角色听得到，可以回应。
> - （…）或 *…*：玩家角色的动作、神态或身体反应。角色看得到，不能替玩家决定结果。
> - 【导演：…】：作者对剧情的指示，不是玩家在故事里的动作或台词；角色既听不到也看不到，叙事应朝它发展，回答里不要复述这条指令。
> - 没有以上标记的文字：普通输入，按正常叙事理解；不要当成出戏指令，也不必逐句分类。

It is static, so the cache prefix does not move; it is part of the same
projection every role-play request uses, including the character side of
`rp_rehearse`, which is built from the same `systemSections` output. It states
the *player's* input format only -- the reply format is still the model's own,
and `RoleplayText` keeps painting whatever conventions it writes. It is
deliberately not part of `renderScene`, the scene-settings editor or `rp_format`:
the card/scene file schema is authoring data, while this is how the app's own
composer writes the player's message.

## What does not change

- No schema change, no new database column, no migration.
- No new model request and no extra tokens beyond the fixed block.
- No new tool, approval, SSH/download grant or network path: the block is text,
  and the capability checks never read role-play content.
- The message is stored, sent, copied, exported and searched as the same
  characters. `RoleplayText` is display-only for replies; the composer and the
  stored user row render the wrapper characters literally.
- `value: String, onValueChange: (String) -> Unit` stays the composer's public
  contract; the local `TextFieldValue` exists only so the selection is known.

## Known limits

- **The markers are text.** The user can delete or retype them, and a model can
  still misread a marked line. The feature makes intent expressible; it does not
  make intent guaranteed.
- **Display in the composer is literal.** A marked span looks like its
  characters while it is being written; only assistant replies are painted by
  `RoleplayTypography`.
- **Nested marks peel one layer per 清除 tap**, inside out.
- A tiny partial selection is wrapped as selected instead of being classified:
  the feature believes the selection, not a guess about the paragraph.
- The contract is fixed Chinese text even in an otherwise English scene. The
  marker glyphs are language-neutral, but the explanation is not localised per
  scene; a single fixed block keeps the prefix stable.
