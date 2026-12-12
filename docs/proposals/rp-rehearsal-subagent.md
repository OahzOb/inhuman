# RP 场景的子代理试跑（`rp_rehearse`）— 设计记录

> **状态：P0 已实现（2026-12-01）。** 本文记录形状、Q4 的首次落地、预算与证据边界，
> 以及明确的未做项。当前行为以编号文档（`06` / `07` / `08` / `13`）为准。
>
> 关联：[authoring-rehearsal.md](authoring-rehearsal.md)（主要需求；`trial_run` 是第 1 步）、
> [subagent.md](subagent.md)（通用子代理的可行性评估；本文是第一个**专用**子代理实例，
> 不是那份提案的只读研究型 v1）、[cast-run.md](cast-run.md)（多演员试跑；演员不是子代理）、
> [rp-agent-studio.md](rp-agent-studio.md)（工坊与 `rp_create_scene`）、
> [08-port-philosophy.md](../08-port-philosophy.md) §1.8、[13-product.md](../13-product.md) #13。

---

## 0. 结论先行

**用户要的是"agent 写完 RP 场景后，能自己先跑几轮，看到角色实际怎么回复"。**
一次工具调用里预写玩家台词的版本做不到这一点：第 2 轮看到第 1 轮的角色回复后才能决定
下一句，而预写台词把这个决定提前到了看不见回复的时候。

所以实现成一个**有界、零能力、专用**的子代理：

- **子代理扮演玩家**，它的唯一工具是 `speak(line)`；
- 每次 `speak` 由宿主对**真实角色**发起一次 completion，system 用
  `RoleplayPrompt.systemSections` 渲染——和用户点"创建并打开"后的场景同一套投影；
- 子代理把每次角色回复当作 tool result 读，**再决定下一句**；
- 父 agent（作者）拿到完整 transcript、子代理的收尾观察、轮数/请求数/用量/剩余预算；
- 草稿不落库，子代理消息不进 `messages`，回合结束/进程死即消失。

一句话：**这不是通用 subagent 工具，是试跑专用的一次性运行时；Q4 的"1 个、串行、
不递归"按本文形状首次落地。**

---

## 1. 需求与今天的差距

### 1.1 用户原话（2026-12-01，转述）

> "agent 写完可以自己跑几轮，看看回复效果。"

### 1.2 已有

`trial_run`（2026-11-29）能跑**一次**真实 completion：一段裸 `system_prompt` + 一条
`user_message`，返回回复。它证明机制可行，但对 RP 场景不够：

| 差距 | 说明 |
|---|---|
| 不是真实投影 | 场景的 system 是助手提示词 + 卡 + 场景 + 规则 + 状态行指令，由 `RoleplayPrompt.systemSections` 拼出；让模型自己拼裸 prompt，试的是另一个 system。 |
| 只有一轮 | 没有 assistant 历史，表达不了"第 2 轮看见第 1 轮"。 |
| 玩家台词预先写死 | 无法对角色实际回复做出反应，正是"回复效果"最需要看的部分。 |
| 不认 `card`/`scene` | 不能复用 `rp_create_scene` 的同一套材料与校验。 |

### 1.3 为什么不用"一次调用跑 N 轮 + 预写台词"

便宜、确定，但把玩家脚本固定在看见任何回复之前。对"语气/出戏/替玩家写/无视场景"
这类问题，第 2 轮的反应本身就是证据；预写台词会把它换成作者想象的反应。**不采用为主形状**，
`rounds=` 一次跑完仅保留为未来可选的快捷模式（本文未实现）。

### 1.4 为什么不是"工坊 agent 自己逐轮调工具"（session 形状）

那也能逐轮适应，但作者模型的上下文会堆满试跑消息，且"玩家"与"作者"是同一个窗口，
容易把测试写成对自己方便的台词。子代理给玩家一个独立窗口，作者只收 transcript；
这更符合 [§1.8](../08-port-philosophy.md) 的"第一手反馈"——作者读的是真实回复，
不是人肉中转，也不是另一个模型的判断。

---

## 2. 形状（已实现）

### 2.1 外层工具

- 名称 `rp_rehearse`，**工坊 helper**（不在 `ToolCatalog`）：只由
  `ChatViewModel.buildTools` 在"工坊 + 非场景"对话里追加，因此不进助手编辑器、工具
  sheet、审批表、能力缺口报告。
- 参数与 `rp_create_scene` 同一套：`character`（已有助手名）或 `card`（内联卡）**二选一**，
  可选 `scene`、`title`；另加：
  - `goal`：玩家要测什么（≤ 1,200 字符；空则用内置的"自然玩家"默认）；
  - `rounds`：1–3（默认 3）；
  - `model`：角色模型，只能在用户配置的 rehearsal 列表内（与 `trial_run` 同一条 B 档规则）。
- `mutates = false`、`endsTurn = false`、无审批；创建场景仍然只有用户点提案卡那一下。

### 2.2 子运行（一次工具调用内部）

```
子代理 system：测试玩家说明 + 场景前提 + 玩家角色 + goal + 轮数上限
子代理 user：  开场（有开场白则引用角色第一句）
loop（最多 rounds 次）：
  子代理请求（tools = [speak]）
    ├─ 无 speak 调用 → 文本作为收尾观察，结束
    └─ speak(line)
         ├─ 宿主把 line 追加进角色侧历史
         ├─ 角色请求（tools = []，system = 真实投影）
         ├─ 回复作为 tool result 交回子代理
         └─ 下一轮
```

- **子代理的工具集由宿主构造，恰好一个 `speak`**，因此不可能递归、不可能加权限、
  不存在"深度"参数。子代理自己的 tool-call 回合保留各协议的 opaque 状态
  （Gemini 每次调用的 signature、OpenAI Responses 的 `fc_...` item id 与 reasoning
  items），下一轮 child 请求要回放它们；角色侧没有工具，不需要这些。
- **角色请求的 wire** 与真实场景首轮一致：system +（有开场白时 wire-only `KICKOFF`
  然后是 greeting）+ 交互历史 + 最新玩家行；`tools = emptyList()`、`thinking = false`，
  采样来自卡（temperature/topP/maxTokens）。
- **一次工具调用只跑一个子代理、串行**；两个对话并发时进程内最多两个子运行，这是
  "每回合 1 个 × 进程 2 回合"的必然结果（`docs/06` 并发表）。

### 2.3 结果

`ToolResult.content`（有硬上限，截断处显式标记）：

- 一行元信息：玩家/角色模型、configured/inherited、完成轮数、请求数、剩余预算；
- "这是模拟"的声明；
- 实际发送的角色 system 摘要（供作者核对渲染）；
- 完整 transcript（玩家行 + 角色回复）；
- 子代理的收尾观察，标注**"模型观察，不是证据"**；
- **没模拟什么**：continuous brief 与 `recall`、GM recall / state pass、工作区
  `AGENTS.md`、场景页面（本来就不进 prompt）、opening 问卷、角色的任何工具。

失败（provider 错、超时、预算耗尽）返回**已经跑到的 transcript** 和已花请求数；
不自动重试整场。

---

## 3. 边界与不变量

1. **Q4：1 个、串行、不递归。** 一个回合内一次工具调用一个子运行；子工具集固定为一个
   宿主模拟工具；没有"再开一个"的入口。与 `subagent.md` §3.1 同形，但更窄（子代理没有
   父级只读工具，只有 `speak`）。
2. **零能力。** 子代理没有文件、网络、SSH、下载、审批；角色请求 `tools = emptyList()`。
   它能把一句话交给"角色"，除此之外什么也做不了。
3. **预算按请求计，不按轮计。** 玩家请求和角色请求各花 1 次；一次 3 轮试跑约 6–7 次。
   一次授权的额度由用户在授权对话框里选（24 / 100 / 不限次数；2026-12-12 起，此前是
   常量 8，2026-12-01 起为 24），预算在请求发出**之前**扣，失败也计入；拒绝/参数错误
   不扣。
4. **上限是常量，不是设置。** 每场最多 3 轮、单行 ≤ 400 字符、goal ≤ 1,200 字符、
   子代理输出 ≤ 512 tokens、整场超时 5 分钟。工具描述里写的数字就是实现的数字。
5. **草稿与子消息都不落库。** 子代理的 assistant/tool 行只活在这次工具调用的内存里；
   写进 `messages` 会制造"父模型没发起过的 tool_calls"（`docs/07` A4/A7 同类问题）。
6. **保存仍是用户的手。** 试跑只返回文本；场景仍由 `rp_create_scene` 提案卡 + 用户点按创建。
7. **证据只能到"没有明显失败"。** 子代理可能是同一个模型（`subagent.md` §6.5），
   它的观察是模型输出，不是质量证明；作者必须自己读 transcript。
8. **诊断只记数字。** 轮数、请求数、字符数、stop 原因；不记 transcript、goal 或卡文本。

---

## 4. 决策记录

| 日期 | 结论 | 状态 |
|---|---|---|
| 2026-12-01 | 试跑形状采用**真正的子代理循环**（用户拍板），不是预写 N 轮、也不是父 agent 逐轮 session | 已实现 |
| 2026-12-01 | 子代理**扮演玩家**；角色由 app 跑真实投影，而不是子代理自演两角 | 已实现 |
| 2026-12-01 | 预算授权 8 → **24 次模型请求**；一次 3 轮试跑约 6–7 次 | 已实现（v33 的列不变，常量+文案更新） |
| 2026-12-01 | 每场最多 **3 轮** | 已实现 |
| 2026-12-01 | 专用子代理，不实现通用 `subagent` 工具；普通只读研究型仍按 `subagent.md` 另排 | 已记录 |
| 待定 | 子代理的 token 是否进"用量"总览（现在只在结果里报） | 未做 |
| 待定 | 工具行进度（子轮次/当前阶段） | 未做（只有 Running） |
| 待定 | 玩家模型是否可由用户单独指定 | 未做（玩家始终用当前对话的模型） |

---

## 5. 改动面

| 文件 | 改动 |
|---|---|
| `app/.../ui/chat/RoleplayRehearsalTool.kt`（新） | 外层工具 + 子运行循环 + 角色 wire + 结果格式 |
| `app/.../ui/chat/SceneProposal.kt` | `proposalFromArguments`：两个工具共享的 one-of/名字解析/校验 |
| `app/.../ui/chat/RoleplaySceneProposalTool.kt` | 改用共享解析，行为不变 |
| `app/.../ui/chat/TrialRunTool.kt` | 预算常量 8→24；`chooseRehearsalModel` 共享 |
| `app/.../ui/chat/WorkshopToolsPlan.kt` | `rehearse` helper 的可用性 |
| `app/.../ui/chat/ChatViewModel.kt` | buildTools 接线；预算 gate 覆盖新工具名 |
| `app/.../ui/chat/ChatScreen.kt`、`strings.xml`（en/zh） | 工具行标题；试跑授权文案改为"请求"单位；模型提示 |
| `app/.../ui/chat/ToolCallUi.kt` | 授权说明（预算按请求计） |
| `docs/04`（v31 列的语义补充：一次授权 24 次请求；无迁移）、`06`、`07`、`08`、`13`、`README`、根 `AGENTS.md` | 状态、并发表、Q4、不变量 |

**无 schema 变更**：沿用 v31 的 `conversations.trialBudgetRemaining` 与 v32 的
`agents.trialModelsJson`。（v39 的 `conversations.trialBudgetUnlimited` 是 2026-12-12
"授权额度由用户选"的后继改动，与本设计无关。）

---

## 6. 未做与下一步

- **用量记账**：子运行与 `trial_run` 的请求 token 仍不进"设置 → 用量"；
  `subagent.md` §7.2 的 ledger 是同一块欠账。现在只在工具结果里报。
- **进度行**：一次试跑可能 1–5 分钟，工具行只有"运行中"；`docs/proposals/subagent.md`
  §4.7 的一行进度是后续项。
- **玩家模型**：现在固定为当前对话的模型；若用户希望玩家用别的模型（例如更便宜、
  或故意"不合拍"的玩家），需要助手级配置（B 档，用户选、模型只在列表内选）。
- **cast-run 的多演员**：本文只有"一个玩家 + 一个角色"；评审小组、模拟多人场景仍是
  [cast-run.md](cast-run.md) 的方向，演员不共享本文的子代理约束。
- **会话分享**：用户把自己的真实 RP 会话交给工坊 agent 的入口是
  [conversation-references.md](conversation-references.md) P1（实时读取），未实现。

---

## 7. 验收（已跑）

- 纯 JVM：`RoleplayRehearsalToolTest` 钉住逐轮适应、轮数上限、单次一个 `speak`、
  预算逐请求扣、失败返回 partial、模型列表、两份材料来源与真实投影（stage 不进 system）、
  以及 opaque provider state（Gemini signature / Responses item id）随子回合回放；
  `TrialRunToolTest` / `WorkshopToolsPlanTest` / `WorkshopPromptTest` /
  `RoleplaySceneProposalToolTest` 同步更新。
- 编译/测试：`:app:testDebugUnitTest` 与 `:app:assembleDebug` 通过（2026-12-01）。
- 设备：未在真机/模拟器上手跑（需要真实 provider 与工坊对话）；工具行与授权弹窗的
  布局走既有行，未新增页面。
