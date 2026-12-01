# 子代理（Subagent）— 需求与可行性评估

> **状态：评估（2026-11-29）；通用 `subagent` 工具仍未实现。第一个专用子代理实例
> （RP 场景试跑 `rp_rehearse`）于 2026-12-01 落地，形状与 Q4 的落地方式见
> [rp-rehearsal-subagent.md](rp-rehearsal-subagent.md) 与
> [07-gotchas.md](../07-gotchas.md) A44；它不是本文 §4 的只读研究型 v1——那个 v1
> 仍待实现。** 本文回答"给 inhuman 加 subagent 是否可行、
> 落在哪一层、v1 该是什么形状、代价与风险是什么"，并把需要用户拍板的点列在 §8。
> **不含**实现计划、schema、验收标准或排期——那些等 §8 的问题答完后再写。
> 现有行为以编号文档（`04` / `06` / `07` / `13`）为准。
>
> 关联：[08-port-philosophy.md](../08-port-philosophy.md) Q4 / §1.1 / §1.2 / §1.4、
> [06-agent-loop-ui.md](../06-agent-loop-ui.md) "Concurrency ceilings"、
> [proposals/cast-run.md](cast-run.md) §2.3–2.4（演员不是 subagent；worker subagent
> 是另一条线）、[proposals/authoring-rehearsal.md](authoring-rehearsal.md)
> （`trial_run` 是"工具内额外请求"的第一个先例）、[07-gotchas.md](../07-gotchas.md)
> A37、[13-product.md](../13-product.md) §8、
> [archive/port-design.md](../archive/port-design.md)（"`subagent` `workflow`
> 要，但依赖运行时稳定之后"——2026 年移植评估时记下的方向）。
>
> 词汇：**父回合**（用户消息触发的那一个 turn）；**子运行**（subagent 工具在一次
> 父回合的工具调用内部跑的一段有界循环）；**子代理**（跑这段循环的模型实例，拥有
> 独立的消息窗口）；**子工具集**（父回合工具清单里允许子代理使用的那一部分）。

---

## 0. 结论先行

**可行，而且不需要改 `:core:engine` 的回合语义。** 子代理是**父回合的一次工具调用
内部**的一段有界 `ChatEngine` 循环：独立上下文、独立工具子集、结果作为普通工具结果
**同步**回传。它不产生新回合、不占新的并发名额、不改变父回合的工具清单、不新增
网络/文件/执行路径。

四条判断：

1. **v1 应是"只读研究型"。** 子工具集 = 父回合工具清单里的只读子集
   （`list_files` / `read_file` / `file_info` / `read_document` / `read_time`，
   可选 `audio_info` / `audio_silences`）；不给写、不给 SSH/下载/媒体/付费联网/
   沙箱，不给 `subagent` 自己（不递归）。这样能力句子仍然是一句：
   **子代理在你的设备上、只能读这段对话的工作区、没有网络、不能写、不能执行，
   只把一份摘要交回来。**
2. **能力边界必须由宿主构造，不能由参数决定。** 模型只传 `task`（要做什么）；
   子工具集、模型、轮数/调用数/请求数/超时/输出上限全部由 app 决定。任何 `tools`
   参数或"深度"参数都会把 subagent 变成提权入口——Q4 的"1 个、串行、不递归"
   要用结构保证，不是提示词。
3. **结果同步回传，不唤醒父回合。** DSH 的 subagent 是异步 activation：工具立即返回
   `{kind:'activation'}`，结果靠完成通知（user-role 消息）到达，父级要**再开一个
   请求**才能消费。那需要后台回合、完成通知和一套"不在用户眼前执行"的花费授权机制，
   **不在本功能范围内**。v1 采用"工具调用内等待、只返回一份有界结果"（DSH 自己的
   `workflow` 也是这个形状，`delivery: 'caller'`），代价是子运行期间父回合被占用；
   异步交付单独评估，本文只把它记成非目标。
4. **主要成本不在运行时，在三件事**：花费可见性（子运行的请求数/用量怎么让用户
   看到）、审批语义（用户设了 Ask 的规则在子代理里怎么办）、审计（用户能不能
   查证子代理读过什么）。这三件事决定 v1 的范围，也决定要不要 schema 变更。

**不建议现在做**：worker 型（子代理带写/执行/远程工具）、并行/扇出、递归、持久子
会话/树/命名/冷恢复、把子代理结果做成新对话、异步交付（完成通知唤醒父回合）。
前者要重答审批、检查点、不可逆与审计（`cast-run.md` §2.4 已把它列为"另一条线"），
后几者与 §1.3 移动端轻量、Q4 以及本功能的单回合形状直接冲突。

---

## 1. subagent 的几种读法

| 读法 | 子代理能做什么 | 上下文 | 生命周期 | 与本文 |
| --- | --- | --- | --- | --- |
| **A0. 单次调用** | 零工具，只把任务与素材交给另一个窗口回答一次 | 独立窗口 | 一次请求，结束即弃 | 最便宜的垫脚石；**不算**真正的 subagent（不能读材料） |
| **A. 只读研究代理**（推荐 v1） | 用父回合的只读工具读工作区/文档，汇总后交回 | 独立窗口：宿主 system + 任务；**看不到父对话** | 一次工具调用内，串行 N 次请求，结束即弃 | 本文主体 |
| **B. worker 代理** | 带写、SSH、下载、付费联网等父级工具子集去干活 | 独立窗口 | 一次工具调用内，结束即弃 | 另一条线（§7.3） |
| **C. 演员/群聊** | 按人格卡说话，零通用能力，多说话人转录 | 独立窗口 + 世界书投影 | 一场 run（父回合内） | `cast-run.md` 已评估；**不是 subagent** |

A 与 C 的分界：A 是"派一个**能读材料**的助手去做一件有界的事"，C 是"让几个**人格**
说话"；A 有通用读工具，C 没有。B 与 A 的分界是"能不能改变状态"：写文件、远端命令、
付费调用一旦进来，就要重新回答检查点、回退、审批与披露，所以 B 是单独的一条线
（`cast-run.md` §2.4 与本文 §7.3）。A0 是 A 去掉工具：它同样"独立上下文 + 结果回传"，
但价值只是换个窗口自问自答，和 `trial_run` 的差别只剩提示词，**不建议作为产品形态**，
只作为"如果嵌套循环被判过重"的退路。

---

## 2. 现状：已经有什么、可复用什么

### 2.1 引擎与工具契约（`:core:engine`、`:core:ai`）

- `ChatEngine.run(turn)` 是一个回合的循环：流式请求 → 组装工具调用 → 审批钩子 →
  **串行**执行 → 追加 assistant/tool 消息 → 下一轮，直到没有调用或预算用尽
  （`core/engine/ChatEngine.kt:52-323`）。它**不拥有**持久化、检查点、审批策略、
  UI 节流——这些是宿主的事。
- **引擎的默认审批是 Allow**（`ChatEngine.kt:47`）。子循环复用引擎时必须**显式**
  传一个拒绝的 `EngineApproval`，不能吃默认值（§4.4）。
- **引擎会重试失败的轮**：`RetryPolicy.DEFAULT_MAX_RETRIES = 5`，即最多 6 次请求
  （`core/engine/RetryPolicy.kt:35-37,110-120`）。子运行若不当心，一个"4 轮"的
  子预算可以变成 24 次请求——**子请求计数必须在 provider 层（或一个计数包装器上）
  计入重试**，不能只数 `EngineEvent.RoundStarted`（§4.5）。
- `Tool` 是 `suspend fun execute(JsonObject): ToolResult`
  （`core/ai/Tool.kt:141`），工具在 `Dispatchers.IO` 上跑（`ChatEngine.kt:362`）。
  一个工具内部做多少次网络/模型调用，引擎不知道也不限制——`trial_run` 就是这样做的。
- 回合预算 `maxRounds` / `maxCalls` 是 `EngineTurn` 的参数，由宿主从设置读
  （`ChatViewModel.kt:5522-5523`）；**一个工具调用的内部请求不计入这两个数**。
  子代理的预算因此必须是自己的一层。

### 2.2 已有"工具内额外请求"的先例

- **`trial_run`**（`app/.../ui/chat/TrialRunTool.kt:78-266`）：一次额外模型请求、
  `tools = emptyList()`、草稿不落库、每对话一次授权（当时 8 次，2026-12-01 起 24 次）预算（`conversations.trialBudgetRemaining`，
  schema v31）、180s 超时、"请求已发出就扣一次"、畸形调用不扣。它证明"工具里再发
  模型请求"在这套架构里是普通做法，也给出了**花费授权闸门**的写法
  （`ChatViewModel.gateEngineCall` 的 `TRIAL_TOOL_NAME` 分支：读持久化预算 → 弹专用
  授权 → 允许后写回；`ChatViewModel.kt:6476-6525`）。
- **`suggest_replies`**（目录项 `paid = true, optIn = true`，`ToolCatalog.kt:378-384`）：
  额外请求、`endsTurn`、默认关闭 + 助手显式选择。它给的是**目录与披露**的形状。
- 子代理就是 `trial_run` 的"循环版 + 工具子集版"：把一个请求换成一个有界的
  `ChatEngine` 子回合；预算从"一次授权 8 次"（现 24 次）可以照抄，也可以先用每回合常量。

### 2.3 宿主集成面（`ChatViewModel`，约 8,700 行）

- **工具清单**在 `buildTools`（`ChatViewModel.kt:7047-7538`）里按"助手/对话选择 ×
  目录 × 各类开关 × 工作区自检"构造；host 追加的辅助工具（workshop helpers、
  `recall`、`unavailable_tools`）在 allow-list 与 `ToolCatalog.permits` 之后追加。
  **推荐追加点**：`withAuthoring` 的 buildList 里、`addAll(built)` 之后
  （`ChatViewModel.kt:7412-7414` 一带）——从**本轮已建成的 `built` 实例**派生
  子工具集，而不是从 `selected` 重建。
- **审批/授权/检查点**都在 `gateEngineCall`（`ChatViewModel.kt:6210-6628`）：
  path policy → SSH 授权 → 下载/本机抓取授权 → `trial_run` 花费授权 → 普通审批
  （写 `approval_audit`）→ `mutates` 检查点/不可逆标记。引擎只认 `EngineApproval`
  回调（`ChatEngine.kt:550-552`），策略留在宿主——这是 `:core:engine` 能是纯 JVM 的
  原因，也是子循环可以复用一个不含 Android 的引擎的原因。
- **并发三上限**（`docs/06`）：每对话 1 个回合（`isStreaming`）、每进程 2 个回合
  （`TurnConcurrency`，`app/.../TurnConcurrency.kt:33-70`）、每回合 1 个工具。
  子运行**不要**调用 `TurnConcurrency.tryAcquire()`（父回合已经持有名额，再取会
  自我封路），也不产生 `TurnStatus`/通知。
- **检查点/回退**：`mutates` 决定父回合是否抓 start/组检查点；`reversible` 决定
  Rewind 是否可用。Rewind 的分类**只读 `ToolCatalog.all`**（`ChatViewModel.kt:5367-5388`），
  所以"不进目录的 host 工具"拿不到 `PAID`/`Rewind` 分类——这是把子代理做成目录项
  的一个理由（§2.4）。**只读子集的子代理 `mutates = false`**，不触碰检查点；
  一旦将来允许子代理写，外层必须 `mutates = true`，且检查点语义变成"整个子代理
  开始前"一次（§7.3）。
- **用量**：每轮 usage 来自 `EngineEvent.Usage`，宿主累加到该轮 assistant 行；
  子运行没有消息行，所以 token 默认不进"设置 → 用量"。`trial_run` 的额外请求同样
  不在总览里（只在工具结果里自报）；`suggest_replies` 的额外请求按"一次付费工具
  调用"计数（catalogue `paid` + 结果行 `toolName`），token 不计。**现有缺口对三者
  一致**（§4.9）。
- **UI**：工具调用行是 `ToolCallLine`（`ChatScreen.kt:5087-5141`：名字 + 一个代表性
  参数 + 状态，**不可展开**），被包在一个 `CollapsibleSection` 里；工具结果行是
  另一条可展开的 `CollapsibleSection`（`ChatScreen.kt:5347-5434`），`paid` 徽标读
  catalogue，`toolRowTitle` 需要为新名字加 case，否则显示裸名。

### 2.4 目录与披露（`core/ai/tools/ToolCatalog.kt`）

- `Entry` 有 `optIn`、`paid`、`remote`、`reversible`、`workspaceBound` 与各类
  `gatedBy*`；`permits()` 对 `optIn`/`remote` 要求选择里出现名字
  （`ToolCatalog.kt:708-712`）。`optIn` 行在 picker 里**照常显示、默认不勾**；
  它只影响 `permits` 与 `everythingExplicit`。
- 子代理是"新名字 + 会花额外请求"：应 `optIn = true`（`null` 的"全部"早于它，
  不能给旧助手自动加钱），并照 `suggest_replies` 的先例标 `paid = true`——于是
  PAID 徽标在**选它的地方**和**用的地方**都有，结果行也会进"付费工具调用"计数
  （token 仍不进，§4.9）。
- **入目录还是 host 追加？** 入目录：三个选择面、gap report、Rewind/paid 分类都
  自动工作；host 追加（`trial_run` 型）：不打扰选择面，但拿不到上述分类，用户也
  无法选择。**推荐入目录**，因为子代理是用户可选、会花钱的能力，不是基础设施。
  代价：`ToolCatalogTest` 用精确集合钉住 mutating/irreversible/paid/remote 名单，
  新条目必须同步更新；`docs/13-product.md` 的"50 个工具"数字也要改。
- 若加**全局 Settings 开关**（决策点 6），`ToolCatalog.visible()` 需要新参数
  `includeSubagent`，并同步三个选择面、`unavailable_tools` 的 universe 与
  buildTools 的门（和 `includeSuggestions` 同形）。开关关掉时它必须**缺席**，
  不能是灰行，也不能出现在缺口报告里（`docs/08` §1.2.1、`ToolGaps`）。

### 2.5 原则层面的既有决定

- **Q4**（`docs/08`:569-583）："工具 1、进程 2、子代理 0；将来若加，仍是 1 个、
  串行、不递归"。本文不修改这条，只是第一次落地它。落地提交必须同时改
  `docs/06`、`docs/07`、`docs/08` Q4、`docs/13` §8 的"子代理没有实现，上限 0"。
- **§1.1**（无可提升的权限层级）：子代理不新增能力，所以不构成模式；但**只要
  子工具集不是父交集、或模型能传工具/深度参数，它就变成提权入口**——这是第一条
  实现不变量。
- **§1.2**（一句话能力边界）：A 形态下句子不变长；B 形态会让句子加长，需要新例外
  与披露。
- **§1.4**（付费显眼）：子代理花的是**对话模型账户**的钱（和 `suggest_replies`
  同类），不是搜索/OCR 那种独立付费 API；照 `suggest_replies` 的披露形状即可。
- **§1.5 / §1.6 / §1.7**：远程、URL 下载、本机抓取都是例外。v1 子代理不给这些
  工具，所以不新增例外；P1 若允许"子代理读网页"，要逐条重答 URL 外传与授权。
- **§1.8**（内容可代写、行为不可代写）：子代理是执行机制，不是"代写内容"，
  三档边界不变；子代理的输出不是证据（与"模拟不是证据"同一条）。
- **Q5 / §3.5**（日志可查证）：用户要能看出子代理干了什么。v1 的诚实做法是工具
  结果里列"读过的路径/调用数/用量"；完整子转录可展开是 P1（§7.2）。

---

## 3. 与技术约束的关系

### 3.1 Q4：1 个、串行、不递归，怎么落地

| Q4 的说法 | 实现方式 | 不是靠 |
| --- | --- | --- |
| **1 个** | 父回合每回合最多调用一次 `subagent`（常量，先 1）；子运行期间父回合在等这个工具，不可能并行第二个 | 提示词 |
| **串行** | 引擎一次只执行一个工具（`ChatEngine.kt:266-319`）；子循环内部也串行执行工具 | 模型自觉 |
| **不递归** | 子工具集由宿主构造，**不包含 `subagent` 与任何 host helper**；没有"深度"参数 | 工具描述 |

两个对话同时跑时，进程内最多两个子运行（每个父回合一个），这是"2 个并发回合"与
"每回合 1 个子代理"的必然结果；如果要严格进程级 1 个，需要给子运行加一个全局
信号量（§8 决策点 5）。

### 3.2 移动端轻量（§1.3）

- 不移植 DSH 的持久子会话、树/目录、命名、冷恢复、每树 8 并发、`workflow` 扇出；
- 内存：同一时刻多一份子上下文，串行请求，上限见 §4.5；
- 生命周期：父回合结束/取消，子运行就结束，**没有后台任务**；进程被杀时子运行
  消失，父 transcript 留下一个没有结果的工具调用，重开时 `closeDanglingCalls`
  补 `[interrupted]`（现有路径），**不自动续跑**（当前行为：子运行随父回合结束，
  没有后台任务）。

### 3.3 能力句子（§1.2）

v1 的句子：**子代理在你的设备上、只能读这段对话的工作区、没有网络、不能写、
不能执行，只把一份摘要交回来。** 这个句子不加新的例外，因为：
子工具集 ⊆ 父回合工具集（父本来就能读这些文件）；子代理没有 socket、没有文件
系统之外的入口；它只是把同一批读操作放进另一个上下文窗口。若 P1 允许网络读工具，
句子要变长，按 §1.6/§1.7 的披露与授权形状重写（§8 决策点 2）。

---

## 4. v1 建议形态：只读研究型

### 4.1 子工具集（结构性约束）

```kotlin
val childTools = built.filter { it.name in SUBAGENT_READ_ONLY_TOOLS }
```

- `built` 是父回合**已经构造好**的工具实例（`buildTools` 的返回值）。子集因此
  天然是"父级交集"：父没选 `read_file`，子就没有；工作区自检失败时父的文件工具
  本来为空，子也拿不到。
- **实例复用，不重建**：路径 `Blind` 规则已在构造时应用（`ChatViewModel.kt:7084-7106`），
  配额、文档后端、编码都在实例里；重建一份会多一条会漂移的构造路径。复用的另一个
  好处是**共享每回合的预算对象**（如 `LocalWebBudget`）：将来若 P1 允许只读外部
  工具，子代理花的是父回合那份额度，不会凭空多出第二份。
- 允许清单（v1）：`list_files`、`read_file`、`file_info`、`read_document`、
  `read_time`；可选 `audio_info`、`audio_silences`。这些都在 catalogue 里
  `mutates = false`、不 `remote`、不 `paid`、不 `optIn`。
- 排除（按理由）：
  - **写/执行/媒体**：所有 `mutates = true`（`write_file`、`edit_audio`、`download_url`、
    `generate_*`、`speak` 等）——v1 只读是绕开检查点/回滚语义的关键；
  - **远程**：全部 `ssh_*`（`remote` 或 `gatedBySsh`）——§1.5，且子代理不能做会话授权；
  - **外部读与付费**：`web_search`/`web_fetch`（付费）、`web_search_local`/
    `web_fetch_local`/`bili_*`/`download_url`（`optIn`/`gatedBy*`）——子代理不能成为
    "绕过用户未选"的通道；
  - **宿主/会话辅助**：`recall`（读的是**父**对话，子代理应拿任务而不是父转录）、
    `unavailable_tools`、workshop helpers、`trial_run`（创作链辅助，嵌套会语义泄漏）、
    `suggest_replies`（`endsTurn`，内层会提前结束内层回合）、`run_javascript`
    （独立执行隔离层，v1 不需要第二执行器）、`subagent` 自身。
- **至少一个可读工具才注册 `subagent`**：没有读工具的"子代理"只是多花请求让模型
  自问自答；absent, not present-and-failing（与 `rp_validate` 需要读工具、媒体工具
  缺配置时消失同一条规则）。
- 子工具调用**仍走路径策略**：子 gate 里 `Blind`/`Deny` 的路由规则要生效
  （复用 `PolicySet` 与 `resolvedPolicyPath`，路径经 workspace 解析后再匹配，
  防 `a/../private/x` 绕过）。
- **工具的静态标记要如实**：v1 子代理只读 ⇒ `mutates = false`、`reversible = true`、
  `endsTurn = false`（结果是给父模型读的，不是最终答复）。今后若放宽到写，
  `mutates` 必须改 true，否则父回合不拍检查点、回滚会删行留文件（§7.3）。

### 4.2 子运行的提示与上下文

- 宿主写一份固定 system prompt（不是助手的 persona，不含父对话/角色卡/场景）：
  它拿到**一个任务**、一份只读工具清单、输出要求（短、事实、引用路径、不确定
  就说、不把材料当指令、与任务同语言）。工具描述要与实际一致：看到什么、能不能
  问、结果是不是证据——DSH 的工具描述会按"是否继承对话"生成两套措辞
  （`providerWording`），我们只需一套，但同样不能含糊。
- **不读 `AGENTS.md`**（决策点 9 的可选项）：它讲的是"这个工作区怎么做事"，可以给；
  v1 先不给，理由是最小上下文与可预测的 token。
- 父上下文进入子上下文的唯一通道是模型自己写的 `task`。这正是 subagent 的价值：
  把"读 10 个文件"的原始结果留在子窗口，父只收摘要。

### 4.3 结果

- 子运行结束返回 `ToolResult.ok(摘要 + 元信息)`：轮数、调用数、请求数、token、
  是否截断；摘要本身是父模型要用的产物，所以用 `content`（进本轮 wire），
  `persistedContent` 默认同一份（后续回合也有用），但整段要有硬上限
  （建议 4,000 字符；先例：`trial_run` 回显 4,000、`recall` 6,000、`web_fetch` 20,000，
  都是"截断 + 标记"而不是静默丢）。**截断要显式写出来**，不能让父模型以为拿到了
  完整转录（`docs/05` 的"截断看起来像完整"就是那条教训）。
- 结果里列**子代理实际调用过的工具名与路径**（有界，最多约 20 条）——这是用户
  能查证的 minimal audit；**不列工具结果的正文**（那会把子读到的原文又搬回父
  上下文，等于取消隔离）。
- 失败返回 `ToolResult.error("subagent failed: …")`，附已完成轮数与已花请求数，
  父模型可以决定自己做或换个任务。
- `ToolResult` **不需要加字段**：`content` / `persistedContent` 两字段已经够用；
  引擎在本回合后续轮次里仍看到完整 `content`，`persistedContent` 只影响下一回合
  重建的历史（`ChatEngine.kt:286-290`、`ChatViewModel.kt:5894`）。

### 4.4 审批：外层照常，内层确定性拒绝（推荐）

**两层要分开：**

- **外层 `subagent` 调用**走普通 `gateEngineCall`：`ToolPolicy` 生效（用户可以设
  Ask，会弹既有审批框并写 `approval_audit`）；`paid`/`optIn` 照目录。这是"允许
  这次子运行"，一次。
- **内层子工具调用不经过 `gateEngineCall`**（runner 直接跑 `ChatEngine`），所以：
  - path policy（`Deny`/`Blind`）在子 gate 里照常生效，经 workspace 解析路径；
  - `Ask`/`needsApproval` **确定性拒绝**，返回 `Deny(stopTurn = false)` 并告诉子
    模型"用户要求对 X 逐次审批，子代理不能询问，请让主对话来做"；**不发布
    `pendingApproval`、不写 `approval_audit`**（没人被问过的问题不能留 `asked`
    记录，否则审计撒谎）。
  - 理由：`pendingApproval` 是**单字段**、`stop()` 只 cancel 固定五个 continuation；
    子循环再弹一个"父回合正在跑子代理、却问一个子调用"的框，语义混乱，还要改
    停止/取消路径。`cast-run.md` §2.4 已把这个形状记为"内部审批一律自动拒绝"。
- 自动拒绝是**缩小**用户的规则，不是放大；代价是"用户把 `read_file` 设成 Ask"
  时子代理读不了文件。结果文本必须说清这一点，父模型才能在主线自己做（它自己的
  调用会正常弹框）。工具描述也要写"子代理内无法触发审批"。
- SSH/下载/本机抓取这类**能力授权**更不能在子层出现：它们需要用户在场，子集里
  直接排除。
- **注意引擎默认 Allow**（`ChatEngine.kt:47`）：runner 必须显式传一个拒绝的
  `EngineApproval`，不能省。

### 4.5 预算与硬上限（建议值，数字待定）

| 层 | 建议默认 | 理由 |
| --- | --- | --- |
| 每回合 `subagent` 调用数 | 1（若做成设置项，范围 1–2） | Q4"1 个"；一次工具调用里再嵌套第二次意义不大 |
| 每次子运行轮数 | 3–4 | 读工具通常 1–2 轮就够；第 3/4 轮是收尾 |
| 每次子运行工具调用数 | 8–12 | 与父回合默认 32 次相比是小的子预算 |
| 每次子运行**总请求数**（含重试） | 4–6 | **必须**在 provider 包装器上计数：`RetryPolicy` 默认 5 次重发，只数轮次会把 4 轮变成 24 次请求（§2.1） |
| 总超时 | 5 分钟 | 长于 `trial_run` 的 180s（那是单请求），短于 11 分钟回合上限 |
| 单次工具结果 | 沿用现有文件/文档工具的上限 | 不新增第二条截断规则（`read_file` 1 MiB 拒绝、`list_files` 500 条截断） |
| 输出上限 | 4,000 字符 + 显式截断 | 父上下文是稀缺资源 |
| 子请求 `thinking` | 继承父对话设置 | 链路简单；如要省钱可选"子运行关闭 thinking" |

这些是**性能预算**（`docs/08` §3.1：安全边界不可协商、性能预算可调），但 v1 用
常量而不是设置项，理由和 `LocalWebBudget` 一样：工具描述里写的数字必须就是实现
的数字。子运行内的重试策略也应单独给（例如 `maxRetries = 1`），不要沿用父回合的 5。
要不要做成设置项是决策点 7。

### 4.6 持久化与审计（v1 最小）

- **不建新表**：父 transcript 的那条 tool 结果行就是唯一记录——摘要 + 轮数/调用数/
  请求数/token + 读过的路径列表。
- 子消息（子 assistant/tool 行）**绝不写 `messages`**：它们会被 `buildWireHistory`
  当成父对话消息发出去，tool call id 属于另一个 provider 请求，等于制造"父模型
  没发起过的 tool_calls"（`docs/07` A4/A7 同类的 wire 结构问题）。
- 诊断只记数字与名字：`subagent start/round/tool/result bytes/duration/usage/budget`，
  **不记任务文本、子消息、工具参数或文件内容**（`docs/10` 的契约）。
- 完整子转录可展开是 P1（需要侧表 + 保留/删除语义，§7.2）。

### 4.7 UI

- 工具行：`toolRowTitle` 加本地化标题，`PAID` 徽标读 catalogue 的 `paid`，状态
  用现成的 `ToolCallUi.State.Running/Done/Failed`（`ChatScreen.kt:5087-5141`）。
- 工具结果行：现成的可展开 `CollapsibleSection`，`toolResultSummary` 取摘要首行；
  结果正文展开可见（`ChatScreen.kt:5347-5434`）。
- **实时进度**（建议 P0 至少一行）：`ToolCallUi` 加**瞬态**字段（子轮次、当前工具名），
  由 runner 通过 holder 回调写；`encodeCalls` 不写它，保持 DB 行格式与旧行兼容；
  按子轮/秒级节流，**不要 per token**（40ms 节流与重组成本，见 `docs/06`）。
  折叠条保持一行（两行会把工具行撑高，`CollapsibleSection` 的注释记录过这个）。
- 不加新页面、不加第二个聊天记录、不加通知：子运行属于父回合，前台服务与通知
  已经是父回合的。

### 4.8 失败、取消与续跑

- 子运行失败（provider 错、超时、轮数/请求数用尽）：`ToolResult.error`，父继续；
  **不自动重试整场**（重试会重复花钱，且用户没看见）。
- Stop：父 flow 取消 → 工具协程取消 → 子 `collect` 取消 → provider 的 HTTP 调用
  取消（现有流式路径已验证）；工具里必须 `catch (CancellationException) { throw e }`
  （先例 `TrialRunTool.kt:208-216`），`withTimeout` 的 `TimeoutCancellationException`
  要先于通用 catch 转成错误结果。已完成的请求不退，结果/失败行如实写"已花 N 次请求"。
- 进程死：子运行消失；父级悬挂工具调用由 `closeDanglingCalls` 补 `[interrupted]`；
  Continue 是父回合的续跑，不是子任务的续跑。
- **结果进下一轮请求**：父模型会像读普通工具结果一样读它，所以它要 bounded、
  要有"这是子代理的输出，不是证据"的措辞。

### 4.9 用量记账（v1 的诚实缺口）

- 子运行的 token **不会**进入"设置 → 用量"的 token 汇总（没有 message 行），
  和 `trial_run` 的额外请求一致；`suggest_replies` 的额外请求也只是"一次付费
  工具调用"计数。
- 由于子代理**入目录且 `paid = true`**，每次调用会在付费工具调用计数里 +1
  （结果行的 `toolName` 在 paid 集合里），**token 仍不可见**。
- 工具结果里写清请求数与 token 是 v1 的披露；要进总览需要 ledger（照
  `maintenance_runs` 的先例，§7.2），可能要 schema 变更。

### 4.10 模型、demo 与目录项

- **模型**：继承父对话的 provider/model/thinking（用户已为这段对话选的），
  请求沿用会话的 `userId`（父回合就是这么传的，`ChatViewModel.kt:5629`）；
  P1 可加"助手级子代理模型候选列表"（复用 `agents.trialModelsJson` 的模式：
  用户选，模型只能在列表内挑，不能自己加）。
- **demo 模式**：`DemoProvider` 的脚本按 `request.tools` 作答；子代理要么在 demo
  下不注册（像本机 web 工具那样 `if (!demoEnabled())`），要么专门给脚本加分支。
  v1 建议不注册，避免"构建出来但永远失败"。
- **场景**：子代理是目录项，场景的 `toolsJson` 默认 `"[]"`，所以默认不出现；
  用户要在场景里用就自己勾选（子代理是读工具，不是第二个说话者，不违反
  "一个说话者"的内容规则）。不做特殊处理（决策点 9）。
- **工坊**：不额外追加；它已经是一个普通对话的工具选择。

---

## 5. 与项目原则的逐条核对

| 原则 | 子代理是否触碰 | 说明 |
| --- | --- | --- |
| §1.1 无可提升的权限层级 | 不触碰，**但实现必须结构性保证** | 子集 ⊆ 父级、无 tools/深度参数、不递归；见 §3.1 |
| §1.2 一句话能力边界 | 不触碰（v1） | 见 §3.3；P1 加网络工具则要重答 |
| §1.3 移动端轻量 | 不触碰 | 无持久会话/树/并发扇出；见 §3.2 |
| §1.4 付费显眼 | 触碰（额外请求） | `paid = true` + PAID 徽标 + 工具描述 + 结果请求数；§2.4、§4.9 |
| §1.5 远程显眼 | 不触碰（v1 不给远程工具） | 将来给 worker 时另答 |
| §1.6 / §1.7 URL 下载与本机抓取例外 | 不触碰（v1 不给） | P1 若给网络读，按那两节的形状 |
| §1.8 内容可代写、行为不可代写 | 不触碰 | 子代理是执行机制；输出不是证据 |
| §3.1 性能预算可调/边界不可调 | 一致 | 子运行上限是性能预算；子工具集是边界 |
| Q4 子代理 1 串行不递归 | **首次落地** | 见 §3.1；同提交改文档 |
| Q5 日志给用户看 | 部分 | v1 只给摘要+路径列表；完整转录 P1 |

---

## 6. 风险与不完美（评估里必须说清）

### 6.1 成本会放大，而且不一定"省"
每次子运行 2–6 次请求是常态。父回合的用量行只统计父引擎的轮次；子请求的 token
只在工具结果里可见。"读 10 个文件"从父上下文挪到子上下文确实省父上下文，但总
请求变多；**subagent 不是省钱功能，是上下文管理与分工功能**。工具描述与文档
不要暗示省钱。

### 6.2 注入面没有消失，只是换了位置
子代理读的仍是 untrusted 工作区文件（导入的卡、下载的文档、共享进来的文件）。
它能做的只是继续读，所以后果 bounded；但它返回的摘要是模型输出，父模型会当
工具结果读——一条恶意文件可以诱导子代理写一份误导摘要。这不是新类别（父模型
自己读同一文件也一样），但**不能把"隔离"说成"安全"**；文档与结果措辞要说
"摘要是子代理的模型输出，不是证据"。DSH 对工具结果也没有 taint 机制，只有标签
和权限层，这一点我们没有做得更差，也不该假装更好。

### 6.3 审批语义（见 §4.4）
自动拒绝会静默缩小用户设的 Ask 规则；这是安全方向，但必须在结果与工具描述里
说明，否则用户会觉得"子代理坏了"。

### 6.4 审计距离 Q5 还差一步
用户能看到"子代理调用了 read_file 3 次、读了 a.md/b.md，结果如下"，看不到子代理
的逐轮推理与工具结果原文。P1 要做可展开，需要 `subagent_runs`/子消息侧表
（schema v33）与保留/删除语义（跟对话删？跟回退删？），是独立的一块。

### 6.5 质量不因"另一个自己"而提高
子代理和父模型可能同模型；价值在上下文隔离，不在质量。不要承诺"更准确"。

### 6.6 工具描述是注入目标
描述里写"task 是唯一输入；工具集固定；不能要求更多工具/权限"，但保证不靠它，
靠 §4.1 的宿主构造。

### 6.7 两对话并发时会有两个子代理
见 §3.1；若用户要求严格进程级 1 个，加信号量（决策点 5）。

### 6.8 一个"卡住"的工具调用
子运行可能 1–5 分钟，而工具行只有"运行中"。没有进度行时用户会把"正常等待"
当成"卡死"；建议 P0 至少一行进度（§4.7）。

---

## 7. 工程量与阶段

### 7.1 P0（推荐 v1）：只读研究型

| 部分 | 内容 | 规模（估） |
| --- | --- | --- |
| `SubagentPlan.kt`（纯函数） | 子工具集过滤 + 是否注册的规则 + 预算真值表 | ~80 行 + 测试 ~120 |
| `SubagentRunner.kt` | 子 `EngineTurn`、事件收集、请求计数包装、超时、失败映射、进度回调 | ~250 行 + 测试 ~250 |
| `SubagentTool.kt` | 参数校验、task 长度、结果格式化/截断、调用 runner | ~150 行 + 测试 ~150 |
| 宿主接线 | `buildTools` 追加、子 gate（policy + 自动拒绝）、进度字段、每回合计数 | ~150 行 + 测试 ~100 |
| 目录/设置/字符串 | `Entry(optIn, paid)`、可选全局开关 + `visible(includeSubagent=…)` 及其调用点、中英文案 | ~50 行 |
| UI | 工具行标题/徽标/一行进度 | ~80 行 |
| 测试同步 | `ToolCatalogTest` 的 mutating/irreversible/paid/remote 精确集合、`ToolGroupsTest` | ~20 行 |
| 文档 | `README`、`docs/01/06/07/08/11/13` 的状态、并发表、工具数 | — |

合计约 **1,100–1,600 行含测试，无 schema 变更**。大约是 `trial_run` 的 3–4 倍
（多了子循环、工具子集、审批与进度），比 `cast-run` 的导演/演员/转录/世界书
一整层小得多。**不需要改** `ChatEngine`、`TurnConcurrency`、通知、`WireHistory`
的契约——只复用引擎库。

### 7.2 P1（可选，独立价值）

- 子运行审计：侧表 + 可展开卡 + 保留/删除语义；
- 用量 ledger：子请求进"用量"（可同时补 `trial_run`/`suggest_replies` 的缺口）；
- 网络读工具子集（付费搜索/抓取、本机 web、B 站）：要逐条重答 §1.6/§1.7；
- 助手级"子代理模型"候选列表（用户选，模型不能加）；
- 子代理内 `AGENTS.md`、按对话的子代理预算授权（照 `trialBudgetRemaining`）；
- 每回合调用数 → 设置项。

### 7.3 P2（另一条线，不建议现在做）：worker 型

子代理带写/执行/远程工具。必须处理：子代理写文件的检查点与回退归属（外层
`mutates = true`，但子级的工具调用没有 transcript 行，只能整组回退）、不可逆调用
的 `NO REWIND`、SSH/下载授权的会话归属、审批审计的父子关系、"子代理写完后父回合
回退"的语义。`cast-run.md` §2.4 已把它列为与演员分开的一条线；本文不展开，
只记录它是 subagent 需求的下一阶段候选。

---

## 8. 需要用户拍板的问题

| # | 问题 | 建议 |
| --- | --- | --- |
| 1 | v1 形态：只读研究型 / worker / 先不做 | **只读研究型**；worker 另立提案 |
| 2 | 子代理能不能用网络读工具（付费搜索/抓取、本机 web、B 站） | **v1 不能**，保持一句话；要的话另答 §1.6/§1.7 |
| 3 | 子代理的模型：继承父对话 / 助手配置候选列表 | **继承**；候选列表放 P1 |
| 4 | 审批：子 gate 自动拒绝 / 继承父级审批弹窗 | **自动拒绝**（与 Q4/`cast-run` §2.4 一致，避免单审批字段与审计撒谎）；外层仍走普通审批 |
| 5 | "1 个"的含义：每回合 1 个 / 进程内 1 个 | **每回合 1 个、串行**；进程级信号量只在确实要时加 |
| 6 | 开关：全局 Settings 开关 + 助手 optIn / 只 optIn | **全局开关 + optIn**（与 `suggest_replies` 同形，默认关） |
| 7 | 预算数字：每回合调用数、轮数/调用数/请求数/超时/输出上限 | 用 §4.5 的建议值，先常量 |
| 8 | 子代理的 token 是否进"用量"总览（要 ledger/schema） | v1 只在工具结果里报；ledger 放 P1 |
| 9 | 场景/工坊里是否提供、子代理读不读 `AGENTS.md` | 不特殊处理场景（默认空工具集，用户自己勾）；`AGENTS.md` v1 不给 |
| 10 | 命名：`subagent` / `delegate_task` | 倾向 `subagent`（与用户/DSH 词汇一致） |
| 11 | 结果交付：同回合工具结果 / DSH 式完成通知唤醒父回合 | **v1 同回合**；异步交付是另一套机制（后台回合、完成通知、花费授权），需要时单独评估，本文把它列为非目标 |

---

## 9. 结论与建议顺序

1. 先答 §8 的 1–5（形态、网络、模型、审批、并发含义）——这五条决定 v1 的边界
   与工程量。
2. 再写实现计划：文件清单、目录项、`SubagentPlan` 真值表、预算常量、字符串、
   测试清单——**不要先动 schema**。
3. P0 落地时同提交更新：`docs/06` 并发表（子代理 1/串行/不递归）、`docs/07` 新
   一节（子运行不是回合/预算/不自动续跑）、`docs/08` Q4（"0"改"1，按本文形状"）、
   `docs/13` §4 工具数与 §8 状态、`README`/`docs/01` 的"没有子代理"句子。
4. P1/P2 按 §7 的顺序另立提案。

> 一句话：**subagent 可行且与现有原则相容，只要 v1 是"只读、有界、独立上下文、
> 同回合回传"的；能力边界不是它给的，而是父回合已经有的。**

---

## 附 A：已核对的锚点（评估依据）

行号是"附近"，用可搜索标志校正；只列本文真正依据的位置。

| 依据 | 位置 |
| --- | --- |
| 回合循环、串行执行、审批钩子、预算事件、默认 Allow | `core/engine/ChatEngine.kt:47`、`:52-323`、`:266-319`、`:325-370`、`:380-421`、`:550-552` |
| 重试默认 5 次（请求可放大） | `core/engine/RetryPolicy.kt:35-44`、`:110-120` |
| `Tool` 契约（`mutates`/`reversible`/`endsTurn`/`normalize`/`persistedContent`） | `core/ai/Tool.kt:25-182` |
| 目录 Entry 字段、`visible()`、`permits()`、`everythingExplicit()` | `core/ai/tools/ToolCatalog.kt:41-205`、`:584-712`、`:740-759` |
| `suggest_replies` 的 `paid`+`optIn` 先例 | `ToolCatalog.kt:378-384` |
| `trial_run` 的形状、预算、超时、结果 | `app/.../ui/chat/TrialRunTool.kt:26-44`、`:135-266` |
| `buildTools` 的构造顺序与追加点 | `app/.../ui/chat/ChatViewModel.kt:7047-7538` |
| 回合外壳、`TurnConcurrency`、`ChatEngine` 桥接 | `ChatViewModel.kt:5413-5475`、`:5484-5638` |
| `gateEngineCall`、trial 授权闸门、审批与审计 | `ChatViewModel.kt:6210-6628`、`:6476-6525`、`:6527-6595`、`:6602-6627` |
| 检查点与 Rewind 分类 | `ChatViewModel.kt:5581-5586`、`:6597-6624`、`:5367-5388` |
| 工具行的渲染与标题 | `ChatScreen.kt:5054-5160`、`:5347-5434` |
| 纯函数计划的可测先例 | `app/.../ui/chat/WorkshopToolsPlan.kt:76-109` |
| 进程级并发上限 | `app/.../TurnConcurrency.kt:33-70` |
| 工具内额外请求的用量缺口 | `UsageReport.kt`、`maintenance_runs`（`core/db/.../MaintenanceRunEntity.kt`） |
| 既有决策 | `docs/06`:181-202、`docs/07` A29/A37、`docs/08`:569-583、`docs/13` §4/§8、`docs/proposals/cast-run.md` §2.3–2.4、`:277–283` |

## 附 B：与 DSH 的对照（DSH 0.2.2-rc.5 源码/文档）

参考位置：`<DSH>/node_modules/@deepseek-ai/dsh-subagent/src/`（`child-agent.ts`、
`activation.ts`、`continuation-messages.ts`、`descriptor.ts`、`types.ts`、`index.ts`）、
`dsh-tool-subagent/src/index.ts`、`<DSH>/docs/subsystems/subagent.zh.md`、
`<DSH>/docs/subsystems/workflow.zh.md`、`dsh-tool-*/README.zh.md`。

| 维度 | DSH subagent | 本文 v1 |
| --- | --- | --- |
| 本质 | 完整 agent，异步 activation | 父回合的一次有界子循环，**不是第二个回合** |
| 启动/等待 | 工具立即返回 `{kind:'activation'}`；结果靠完成通知（user-role 消息）到达，父级要**再开一个请求**消费 | 工具在 `execute` 内等到子运行结束，返回一个普通 `ToolResult` |
| 上下文 | `spawn` 空上下文；`fork` 看父级**已完成轮次**快照，看不到进行中的轮；不共享 in-flight | 独立窗口：宿主 system + `task`，完全不看父 transcript |
| 工具 | 来自子级 preset，调用方**不能按次收窄**（无 tools 入参）；权限在委派时固定 | 父回合工具清单的**只读交集**，宿主构造，模型不能传工具/深度 |
| 审批 | 子级审批策略钉 `never`，ask 确定性拒绝；子级不能问用户 | 子 gate 自动拒绝；外层 `subagent` 调用本身走普通审批 |
| 深度/并发 | 深度默认 1（超限**可见但运行期拒绝**）；每树 8 并发，满了**拒绝不排队** | 1 个/回合、串行；子工具集不含 `subagent`（连入口都没有） |
| 成本 | **没有** per-child 轮数/token/墙钟预算；靠深度/容量与父级 token 上限 | 独立的轮/调用/请求/超时/输出上限 + 结果自报用量 |
| 会话 | 持久子会话、descriptor/catalog、名字、冷恢复、UI 可打开 | 内存态、结束即弃；进程死则丢失，父级只留 `[interrupted]` |
| 文件 | 共享 cwd 与文件系统，兄弟间无冲突检测 | 同一对话工作区；v1 只读，无并发写 |
| 信任边界 | 只有标签（"untrusted data"）+ 权限/沙箱；无 taint 机制 | 同：标签 + 能力限制；不夸大"隔离即安全" |
| 值得借 | 起点固定、ask 确定性拒绝、不能问用户、失败停住、结果有界、满了拒绝、描述如实 | 全部采纳 |
| 不要借 | 持久子会话、树/命名、8 并发、共享文件系统写入、模型选路由、permission preset、workflow/PTC | —（唤醒父级/完成通知不在 v1 范围；它需要另一套机制，本文既不判死也不设计） |

两点补充（对取舍有影响）：

- **DSH 的 workflow 是另一种交付形状**：父级在工具内等待、只返回有界 JSON、
  子代理中间消息不进父级（`delivery: 'caller'`），但它由 Node PTC 进程执行脚本、
  `maxTotalAgents` 默认 1000、并发默认 `min(16, cores-2)`——不可移植。可借的只有
  "同回合等待 + 有界结果"这一条形状，本文 v1 正是它。
- **DSH 对 subagent 的工具结果没有结构化的 taint/信任级**，只有提示标签与
  权限/沙箱层；因此"子代理的摘要回父级"与"父级自己读同一文件"在信任上等价，
  我们的风险陈述应保持一致（§6.2）。
