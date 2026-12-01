# RP 分支：修复场景 rewind、fork、状态时间线

> **状态：已实现（2026-12-01）。** 三件事一起做：
> 1. 修复「角色扮演场景不能 Rewind」——场景绑定共享工坊后被 `sharedWorkspace` 误判；
> 2. 给角色扮演场景加 **fork**（把当前活动分支复制成一段新场景，两边独立发展）；
> 3. 状态页可以**前进/后退浏览每回合的历史状态**，高亮变化，并可跳回那次对话。
> 关联：`rp-scene-gallery.md`（场景绑定工坊）、`rp-state-page.md`（状态文档本身）、
> `docs/07-gotchas.md`、`docs/06-agent-loop-ui.md`、`docs/13-product.md`。

---

## 1. 为什么 RP 场景不能 rewind

场景被收口到工坊（0.46.0 之后）时，rewind 的两处判断仍然只看

```kotlin
sharedWorkspace = workspace.isPermanent && workspaceConversationCount > 1
```

只要工作区里不止一段对话，就认为「文件被共用」，从而禁掉 Rewind（并给出一条
只有普通对话才该看到的解释）。这在普通对话里是对的：回滚会把整个工作区树换成该回合
的检查点，可能覆盖同工作区别的对话刚写的文件。但角色扮演场景创建时写的是**显式空工具
列表 `"[]"`**，它没有任何能改文件的工具，也不含工坊辅助工具；它的 rewind 只是
「删掉这段回合、恢复状态快照」，不碰工作区。

### 修法

新增 `sceneCannotTouchWorkspace(entity)`：场景（`sceneJson` 非空）且
`ToolsColumn.decode(toolsJson)` 是**空列表**时为真。两处 `sharedWorkspace` 计算都加
`&& !sceneCannotTouchWorkspace`：

- `reload()` 里首屏/回滚元数据；
- `refreshTurnMeta()`（每个回合结束后重算 Rewind 可用性）。

后果：

- 空工具场景：`sharedWorkspace = false`，`mutated = false`、`hasSnapshot = false`，
  `rollbackAvailable` 成立；`rollbackTo` 本来就在「没有变更且没有检查点」时跳过工作区
  恢复，只删行，所以不需要别的改动。
- 用户给场景加过工具的场景：保持原判断（保守拒绝），因为恢复检查点会替换工坊整棵树。
- 普通对话、工坊对话：完全不变。

注意：场景的检查点本来就不会被创建——只有 `tool.mutates` 的调用前才抓取起始检查点，
空工具场景没有这样的调用，因此不会每回合复制整个工坊目录。

## 2. Fork

### 交互

场景聊天菜单里一行 **Fork 这段场景…**（仅在角色扮演场景、且没有生成中时可用）。
点击后：复制当前活动分支（所有显示中的消息）成一个新场景，标题是「原标题（分支）」，
创建完成后直接打开新场景。原场景一行不动。

### 语义

- 复制的是**活动分支**；被切走的分支留在原场景的历史里，不进入 fork。
- 复制：冻结的 persona（`rpSnapshotJson`）、场景（含当前状态文档）、模型/服务商/
  采样/思考设置、工具列表（场景即 `"[]"`）、钉住的 `workspaceInstructions`，以及每条
  消息的全部内容字段（reasoning、签名、provider state、工具调用与结果、改动文件列表、
  每行状态快照、附件路径）。
- 不复制：consent 标志（SSH/下载/本机抓取）、试跑预算、用量、压缩摘要。新对话没有
  回答过授权问题，也没有花过钱；转录是整份复制的，没有摘要边界可指。
- 工作区：源工作区是永久工作区（工坊）时共享同一个；源是旧的临时工作区时，fork 得到
  自己的临时工作区（临时工作区只能归创建它的对话所有）。空工具场景无法写文件，共享
  工坊树是安全的。
- 行 id 重新生成、父链重建；`selectedChildId` 不复制（复制后的链自然指向新行）。
  `createdAt` 保留原值，fork 的排序由自己的 `updatedAt` 决定。

### 为什么不做成「回滚 + 复制」

Rewind 已经能做「删掉这一段重新来」，但它改的是原场景；fork 的价值是**两边都留下**。
两者互补：Rewind 是「这段没发生」，Fork 是「这段发生了，并且从这里分出另一条路」。

## 3. 状态页的历史浏览

每一回合已经把状态文档快照写在消息行上（`messages.rpStateJson`：用户行是回合前，
助手行是状态 pass 之后）。状态页新增一条**时间线**：

- 入口项：开始（第一回合前的快照）+ 每回合结束后的快照 + **当前**（实时
  `sceneJson.state`；等于最后一个快照时去重）。
- 上一回合 / 下一回合按钮 + 位置标签（`开始`、`第 N 回合 · 共 M`、`当前`）；页面渲染选中的
  那份状态，而不是永远实时状态。
- 与上一条对比，变化的字段/人物路径用强调色标出（只影响显示）。
- **跳到对话中的位置**：关闭状态页并滚动到拥有该快照的那条消息。
- 只读：不写状态、不产生请求、不改变回合；时间线是活动路径上的快照，Rewind/分支切换
  之后自然跟着当前分支。

## 4. 实现清单

| 文件 | 改动 |
|---|---|
| `app/.../ui/chat/ChatViewModel.kt` | `sceneCannotTouchWorkspace`；两处 `sharedWorkspace`；`forkScene(onForked)`；状态页跳转状态 |
| `core/db/.../ConversationRepository.kt` | `forkConversation(source, title)`：复制配置 + 活动路径 |
| `app/.../ui/chat/SceneStateTimeline.kt`（新） | 纯时间线模型：快照、回合号、当前项、变化路径 |
| `app/.../ui/chat/SceneStatusPage.kt` | 时间线导航、变化高亮、跳转按钮 |
| `app/.../ui/chat/ChatScreen.kt` | 菜单 Fork 行、状态页新参数、滚动到消息 |
| 字符串 | `chat_fork_*`、`scene_status_history_*` |
| 测试 | 时间线纯函数；fork 的仓库测试（活动分支、新行、原场景不变） |

没有 schema 变更：fork 用的是现有列，时间线读的是 v33 已有的 `rpStateJson`。

## 5. 明确不做

- 不在任意消息上「从这条 fork」（v1 只 fork 当前活动分支；从某条消息 fork 是 Rewind
  与 Fork 的组合，等有需求再做）。
- 不复制被切走的分支、不复制工作区文件、不复制摘要/授权/预算。
- 不让状态页写状态；它只是历史和跳转。
