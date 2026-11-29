# 对话内切换工作区 — 设计提案

> **状态：提案（2026-11-29），未实现。**
>
> 一句话：让一段已经开始的对话可以**重新指向**另一个工作区（包括工坊），而不是只能新建对话；
> 离开临时工作区时由用户决定「保存为永久 / 删除并切换」。切换不算能力变化，但工作区同时是
> **回滚快照、附件、`AGENTS.md` 指令块、临时/永久生命周期**的锚点，所以这个提案的重点不是
> 一个选择器，而是切换时这些锚点各自怎么办。
>
> 关联：`docs/13-product.md` §3（工作区）、`docs/05-files-sandbox.md`（围栏与配额）、
> `docs/04-data-persistence.md`（`conversations.workspaceId`）、`docs/07-gotchas.md`
> （回滚与快照）、`docs/proposals/workshop-merge.md`（工坊是永久工作区的一种 kind）、
> `AGENTS.md`（「一个工作区是临时的还是永久的」那段）。

---

## 0. 结论先行

- **可行。** 数据模型不用动（仍 v30）：`conversations.workspaceId` 从「创建时写一次」变成
  「可以由用户重新指向」，`workspaces` 表的临时/永久、属主、kind 都不变。
- **规则**（按 owner 的要求）：
  - 生成中不能切（和工具面板同一条规则），改动从**下一轮**生效；次数不限。
  - **临时 → 别处**：工作区为空（文件数 0、没有暂存附件）就直接切；有东西就三选一
    「保存为永久工作区 / 删除并切换 / 取消」。
  - **永久 → 别处**：不删东西，直接切。
  - **不重新注入新工作区的 `AGENTS.md`**：`conversations.workspaceInstructions` 里那段旧文本
    继续留在 system 消息里，缓存前缀不变。
- **必须一起做的四件事**（否则是数据问题，不是体验问题）：
  1. 切换时**清掉这条对话的回滚快照**——快照记录的是旧工作区的相对路径，跨工作区回退会把
     旧文件写进新目录；
  2. 切换时**清空暂存附件**，并告诉用户历史消息里引用旧工作区的附件会随之消失；
  3. 老临时工作区的删除要在**对话行改指之后**做，且启动清扫的「孤儿」规则要扩展成
     「属主还在、但已经不再指向它的临时工作区也算孤儿」，否则删一半失败会留下永不回收的目录；
  4. 切换进/出**工坊**会在下一轮改变 system 消息里的 `Workshop context` 段和宿主附加工具
     （工坊的十二个辅助），所以那一次会付一次冷启动——这与「不重读 `AGENTS.md`」不冲突，
     但要写进说明里。
- **建议先不做**：场景对话的切换（§3.7）、历史附件的跨工作区复制（§8）。

---

## 1. 现状与问题

工作区在**对话创建时**确定：

- `ConversationRepository.create` 在没有 `workspaceId` 时新建一个临时工作区
  （`ConversationRepository.kt:669-688`），在传入时校验「临时工作区只能给属主用」；
- 之后没有任何路径改 `conversations.workspaceId`；`promoteWorkspace`
  （`ConversationRepository.kt:411-422`）只把临时的行改成永久，**目录和指向都不动**；
- 因此「换工作区」今天只有一条路：新建一段对话，把旧内容重新说一遍。用户想「先在临时
  工作区随手开始，聊到一半发现这些文件应该放进工坊」，或者「先在工坊里准备材料，再开一段
  干净的临时工作区干活」，都做不到。

这个提案只解决「同一段对话换锚点」，不解决「把工作区 A 的内容合并进 B」——后者已经有
Files 的跨工作区复制（复制，不是引用），本提案不碰它。

---

## 2. 为什么这不是能力变化

这是这个仓库最容易误判的一类改动，所以先把边界说清楚：

- **模型能看到的仍然只有「当前对话的那一个工作区」。** 切换是**用户**把围栏挪到另一个
  目录，不是模型跨过围栏；同一时刻只有一条路径进入 `SessionWorkspace`，不存在两个工作区
  同时挂载。
- **没有工具能切换。** 它和「保存为永久工作区」一样是 app 里的一个 UI 动作，由
  `ChatViewModel` 的一个普通方法执行；模型说「帮我切到工坊」只能得到一句拒绝（它没有这个
  工具，`unavailable_tools` 也不会把它列为能力缺口）。
- **不改变工具集、审批、SSH/下载授权、服务商或模型。** 文件工具一直指向「当前工作区」，
  切换只改变那个指针；`workspaceKind` 带来的工坊辅助是宿主按 kind 追加的**只读/起草**工具
  （`docs/07-gotchas.md` A31），不是新能力。
- **旧工作区的文件不会被带过去。** 切换后模型看不到旧目录；它在上下文里只「记得」自己
  在旧工作区里读写过什么（那是这段对话的历史，本来就是用户给它的）。
- **不属于 §1.2 的「新例外」**：没有新的出网路径、没有新的远程能力、没有可升级的权限层级；
  `docs/08-port-philosophy.md` 的四个问题里，只有第 1 问需要回答一句：它**不扩大**助手能
  碰到的范围，只是让用户能把范围从一个目录挪到另一个目录。

---

## 3. 设计

### 3.1 数据：不加列，改语义

- `conversations.workspaceId` 变成可由用户更新；`updatedAt` 一起更新。
- `workspaces.ownerConversationId` 的规则不变：临时工作区只被它的属主使用，永久工作区可以
  被多个对话共享。切换**不会**让一个临时工作区出现第二个属主。
- 没有 schema 变化（仍 v30），没有迁移。

### 3.2 `switchWorkspace` 的顺序（失败也不丢文件）

新增 `ConversationRepository.switchWorkspace(conversation, target, onLeaveTemp)`，
`onLeaveTemp ∈ { Keep(name), Delete }`：

1. **校验**：目标工作区存在；是永久工作区，或者是本对话自己的临时工作区（属主匹配）。
   目标就是当前工作区时直接返回（幂等）。
2. **把回滚目录挪开**：`filesDir/rollback/<conversation>` 重命名为
   `…/<conversation>.switching`。这不是删除，只是先让它离开原位——切换失败时能原样挪回，
   不需要重建快照。
3. **改指向**：一条 `UPDATE conversations SET workspaceId = ?, updatedAt = ? WHERE id = ?`。
4. **处理旧工作区**（仅当旧的是**本对话的**临时工作区）：
   - `Keep` → 调 `promoteWorkspace`（只改行；目录名是 id，不动），然后切到目标；
   - `Delete` → 先删目录、再删 `workspaces` 行，与 `delete(conversation)`
     （`ConversationRepository.kt:771-786`）同样的顺序：文件先、行后，中途死掉留下的是
     一个孤儿目录而不是「行指向不存在的目录」。
5. **删掉挪开的回滚目录**（`SnapshotStore.clear`，`SnapshotStore.kt:375`），并把
   `rollback` 的统计归零。
6. 任一步失败：把 `.switching` 挪回原名，向调用方返回失败；对话行要么已经是目标（4/5 失败
   时是「已切换但旧目录没删干净」，由清扫收尾），要么仍是原状，不存在半截工作区。

`Delete` 之后旧目录里的一切都没了：agent 写的文件、用户导入的文件、历史消息里
`attachmentsJson` 引用的图片（`ChatUiState.kt:423` 的 `PendingAttachment` 是工作区相对
路径）。确认框必须把这三样都写出来，而不是只说「删除工作区」。

### 3.3 「空」怎么判定，三种去向怎么呈现

- **空**：`SessionWorkspace.usage().files == 0` 且当前没有暂存附件。空工作区切走不丢任何
  东西，直接切，不问。
- **非空**（临时）：一个确认对话框，三选一：
  - **保存为永久工作区**（安全默认）：输入名字（默认用对话标题），走
    `promoteWorkspace` → 目录不动、这一段的文件留在原处、之后还能从 Workspaces 打开；
  - **删除并切换**：按 §3.2 第 4 步删；
  - **取消**：什么都不做。
- **非空**（永久）：不删任何东西，直接切。
- 目标列表：所有永久工作区（工坊在列），当前那个打勾；**外加「新建临时工作区」**（见 §9
  的问题 2）——没有它，「不限次数」就会退化成「只能在永久工作区之间来回」。

### 3.4 回滚

- 切换**删除本对话的全部快照**（所有回合）。
- 后果：切换之前的回合不再提供「从这条消息重来 / 从某个工具组之后重来 / 编辑你的消息」，
  因为它们都要还原工作区；「重新回答」只重写文本、不还原文件，仍可用于最后一轮。
  聊天菜单里的「检查点：n 个 / x MB」随之归零。
- 这正是 `docs/07-gotchas.md`「快照是内容寻址、按回合」那一条的延伸：快照属于**工作区的
  某一时刻**，不属于对话。跨工作区的快照没有意义，所以不留。
- 永久工作区本来就有的 `sharedWorkspace` 限制（`isPermanent && conversationCount > 1`
  时不提供回滚，`ChatViewModel.kt:2644`）不变；切进工坊后这个限制照旧。

### 3.5 附件、Files、历史文件

- **暂存附件**：`PendingAttachment` 是工作区相对路径，切换时清空（文案说明：这些图会取消）。
- **历史附件**：`messages.attachmentsJson` 里的路径指向旧工作区；旧工作区被删后这些图打不开。
  这是删除的代价，确认框里写明；不自动复制到新工作区（§8）。
- **Files**：它按对话解析工作区，但 ViewModel 以 `files-<conversationId>` 为 key 存在
  Activity 的 store 里，切换后再进 Files 会复用旧实例。实现时要么把 key 里加上
  `workspaceId`，要么让 `FilesViewModel` 在进入时重新解析一次工作区。
- **导出 / 系统文件管理器 / DocumentsProvider**：全部按 `workspaceId` 寻址，自动跟着新
  工作区走，不需要改动。

### 3.6 `AGENTS.md`：不重读（按 owner 的要求）

- `conversations.workspaceInstructions` 是**对话级**的固定块（schema v21）：第一次请求时抓
  当前工作区的根 `AGENTS.md`，之后不重读。切换**不改它**，system 消息前缀不变，不付冷启动。
- 代价必须写在说明里：那段文本描述的是**旧**工作区。如果它写着「资料在 `xxx/旧目录`」，
  模型会拿它解释新目录。聊天菜单里的**重新读取 AGENTS.md** 仍是唯一的显式刷新入口，
  用户想更新就点它（会付一次冷启动）。
- 备选（本提案不采纳）：切换时自动重读，或切换时清空。两者都要改 system 消息，等于一次
  冷启动，与 owner 的要求相反。

### 3.7 场景对话（建议：不提供）

从资料文件夹建的场景把 `workspaceId` 指向资料所在的永久工作区；切走之后
`rp_validate`、`rp_create_scene` 的资料语义就断了（`rpSnapshotJson` 不受影响，那是对话
状态）。建议第一版**场景对话不显示切换入口**，理由和「场景工具默认全空」一致：那条路径
的工作区是场景创建时选定的，换掉它就等于换了一个故事。见 §9 问题 1。

### 3.8 运行中与并发

- 回复流式期间入口禁用（`isStreaming`），与工具面板、`重新读取 AGENTS.md` 同一条规则；
- 一轮结束后才写 `conversations.workspaceId`，所以不存在「工具正在旧工作区执行时指针被换掉」；
- 两段对话同时切到同一个永久工作区没有冲突（工作区本来就可共享）；把某个临时工作区切给
  另一段对话是不允许的（属主校验）。

### 3.9 清扫规则要扩展

现在 `sweepOrphanedWorkspaces`（`ConversationRepository.kt:873-897`）把「属主对话不存在」
的临时工作区当孤儿。切走之后旧临时工作区的**属主对话仍然存在**，所以删一半失败留下的目录
永远不会被回收。规则改成：临时工作区满足 `ownerConversationId == null`、
属主不存在、**或属主对话的 `workspaceId` 已经不是它** 时算孤儿。

---

## 4. UI

- 入口放在聊天菜单（`ChatWorkbenchRow` 列表，`ChatScreen.kt:4523-4533` 那段「保存为永久
  工作区」附近），标题「切换工作区…」；临时工作区时它和「保存为永久工作区」相邻，前者是
  「换个地方」，后者是「留在这里」。
- 选择器：底部 sheet，列表项是永久工作区（工坊带自己的名字），当前项打勾；底部
  「新建临时工作区」（若采纳）。一张说明句：**切换会清掉这段对话的回滚点，并取消暂存的图片；
  新工作区的 `AGENTS.md` 不会自动读入。**
- 临时工作区非空时，点目标后先出 §3.3 的三选一确认框，确认后才真正切。
- 切换成功后：顶部的工作区名/临时标记、Files 入口、菜单里的「保存为永久工作区」是否出现，
  都随新状态刷新（`reload()` 已经会重读 workspace/kind/count，只需补 `workspaceId` 与
  Files 的刷新）。

---

## 5. 代码落点

| 文件 / 函数 | 作用 |
|---|---|
| `core/db/.../ConversationRepository.kt` | 新增 `switchWorkspace`（§3.2）；扩展 `sweepOrphanedWorkspaces`（§3.9）；复用 `promoteWorkspace`（`:411`）与 `delete`（`:771`）的顺序 |
| `core/db/.../db/InhumanDatabase.kt` | `ConversationDao` 新增 `setWorkspace(id, workspaceId, now)`；`WorkspaceDao` 不需要新查询 |
| `core/db/.../SnapshotStore.kt` | 复用 `clear`（`:375`）；`.switching` 目录的挪进/挪出放在 repository 里 |
| `app/.../ui/chat/ChatViewModel.kt` | `switchWorkspace(target, onLeaveTemp)`：禁流式中调用；成功后更新 `workspaceId`、`reload()`、清空 `pendingAttachments`、刷新快照统计；`reload()` 补读 `workspaceId`（`:720` 现在只在 init 里读一次） |
| `app/.../ui/chat/ChatUiState.kt` | 选项目的候选列表与确认框状态（或放进 `ChatScreen` 的局部状态） |
| `app/.../ui/chat/ChatScreen.kt` | 菜单行、选择器、确认框（§4） |
| `app/.../ui/files/FilesViewModel.kt` | 切换后重新解析工作区（key 加 `workspaceId`，或进入时重读） |
| `app/src/main/res/values*/strings.xml` | 新增菜单、说明、三选一确认文案（中/英） |

---

## 6. 测试与验收

**JVM（`app/src/test`，纯规则）**：

- 目标是否可切：永久工作区可以；别人的临时工作区不行；当前工作区幂等；
- 「空」判定：0 文件 → 直接切；有文件或有暂存附件 → 需要确认；
- 场景对话不提供入口。

**设备（`:core:data` androidTest，Room + 真实目录）**：

- 临时 → 永久工作区，`Keep`：对话指向变了，旧工作区行变成永久、目录还在、文件还在；
- 临时 → 永久工作区，`Delete`：对话行指向新工作区，旧目录和旧行都没了；
- 切换后 `rollback/<conversation>` 为空；`workspaceInstructions` 一个字没变；
- 切换失败（构造一个不存在的目标）时，对话行与旧目录都保持原样。

**手工（两种窗口比例各一遍，`AGENTS.md` 的规矩）**：

- 空临时工作区直接切；非空时三选一各走一遍；
- 连切三次（临时 → 工坊 → 另一个永久 → 新建临时）；
- 切换前那一轮不再有「重来/编辑」，最后一轮的「重新回答」仍在；
- 请求查看器里 system 消息的 `AGENTS.md` 段**仍是旧的**（这是要求的行为），点「重新读取」后
  才更新；
- 切进工坊：下一轮出现 `Workshop context` 与十二个辅助；切出：它们消失；
- Files 在切换后显示新工作区；系统文件管理器里旧临时工作区的目录消失（若选了删除）。

---

## 7. 文档与不变量要改

- `docs/13-product.md` §3：工作区「随对话创建/删除」要补成「对话可以从一个工作区换到另一个；
  临时工作区在离开时由用户决定转永久或删除」。
- `docs/05-files-sandbox.md`：工作区生命周期一节加一句「指向可换，围栏仍只有一个入口」。
- `docs/04-data-persistence.md`：`conversations.workspaceId` 从「创建时写」改为「可由用户更新」。
- `AGENTS.md`：「A workspace is temporary (one conversation, deleted with it) or permanent」
  那段要加一句「a conversation may be re-pointed; leaving a temporary workspace either
  promotes it or deletes it, and the switch clears that conversation's rollback snapshots」。
- `docs/07-gotchas.md`：新增一条不变量——**切换工作区必须清快照、清暂存附件，并且 `AGENTS.md`
  的固定块不随切换更新**。这三件事任何一件「顺手优化」都会变成数据问题。

---

## 8. 明确不做 / 已知限制

- **不合并两个工作区**，不搬文件；要搬仍走 Files 的跨工作区复制（复制，不是引用）。
- **不复制历史附件**：删除旧临时工作区后，旧消息里的图片打不开。要保留就先「保存为永久」。
- **不保留切换前的回滚**：快照属于工作区，不属于对话。
- **不重读 `AGENTS.md`**，也不清空它：固定块描述旧工作区，用户手动「重新读取」才更新。
- **不允许模型切换工作区**，也不允许工具把对话「带进」某个工作区（工坊的 `rp_create_scene`
  仍是唯一会创建对话的辅助，而且必须由用户点）。
- **不同时使用两个工作区**，不做挂载、不做引用。
- **场景对话第一版不提供切换**（§3.7）。

---

## 9. 待 owner 拍板

1. **场景对话要不要允许切换？** 建议第一版不允许；允许的话要接受资料文件夹语义断掉。
2. **目标列表要不要有「新建临时工作区」？** 建议要，否则「不限次数」只能发生在永久工作区之间。
3. **临时工作区非空时，默认按钮是哪个？** 建议「保存为永久工作区」（丢文件是不可逆的），
   「删除并切换」放在次要位置。
4. **历史附件**：接受删除时的损失（建议，并在确认框里写明），还是切换前把被引用的附件复制
   进新工作区（等于新增一条导入路径，带配额与命名规则，建议不做）。
