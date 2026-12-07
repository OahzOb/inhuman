# RP 场景舞台：让 agent 设计会话页面

> **状态：提议（2026-11-29）。方向已由用户认可；字体打包（Noto Serif SC）已拍板；
> 「agent 的自由以有效反馈为界」已作为原则记录到 `docs/08-port-philosophy.md` §1.8、
> `docs/13-product.md` #13 和 `AGENTS.md`。P0–P2 已实现（引擎层 + 三个版式 + serif 子集 +
> 外观编辑器 + 面板 + 沉浸模式 + 工坊提案与预览卡），见 §0.1；自由皮肤、背景图与
> 更多动效未做。2026-12-01 追加两个语义轴（`ground`、`density`）、页面家具
> （`front`）、场景设定的实时预览与 `rp_preview`（agent 的「眼睛」），见
> [rp-visual-range.md](rp-visual-range.md)。**
>
> 本文回答一个问题：能不能让工坊里的 agent 在写角色卡、场景资料之外，**设计这段对话
> 的页面**——换一套完全不同于 app 本身的视觉语言——而不把用户变成 agent 的传感器？
>
> 答案：能，但不是让 agent 写样式。**页面设计 = 语义选择 + 文案；字号、间距、对比度、
> 动效、交互这些「知觉」决策留在 App 的预设里。** 词表封闭、可校验，agent 才能一次交付
> 可用结果；给它自由参数，它必然要用户反复看一眼再改，那就成了副作用。

---

## 0. 结论先行

1. **RP 可以有独立视觉语言，范围是「场景表面」**：transcript + composer。app 的
   chrome（列表、设置、顶栏）保持 graphite workbench。这是「工具里的舞台」，不是
   全局换肤。
2. **agent 的创作行为是选角 + 辩护 + 写文案**，不是调参数。词表里每个选择都是命名
   语义（`paper` = 暖纸/宋体/朱砂，适合古风、旧事、雨夜），App 把语义映射成 token。
3. **最大的自由来自组合，不是参数**：4 个情绪 × 3 种版式 × 强调色/点缀/面板/字体对
   ≈ 数百种页面，全部由构造保证可读；再加 agent 写的 `kicker`、标题、开场、面板标签。
4. **反馈闭环在 agent 回合内完成**：schema 全是 enum，非法值当场报错；`rp_validate`
   回一段「结果说明书」（对比度、面板、一屏信息量），让 agent 不靠眼睛自检。
5. **用户只做一次选择**：提案给 1–3 个方向，每个一句理由 + App 渲染的缩略预览，
   点「创建并打开」。不满意换一个预设即可，不需要和 agent 聊三轮。
6. **HTML/WebView 仍然不做**（`docs/proposals/rp-formatting.md` §9 的 P1/P2 不动）。
   这里给的是题材氛围与排版自由，不是卡作者自带 UI 的运行时。

---

## 0.1 已实现（P0 引擎层，2026-11-29）

**已实现**（`core/engine`，纯 JVM，无 UI）：

- `RoleplayStage.kt`：`SceneStage` 模型、`StageMood`/`StagePresentation`/`StageOrnament`/
  `StageAccent`/`StageTypeface`/`StagePanelField` 词表、四个 mood 的亮/暗色板与
  accent 覆盖、`normalize`（存储值宽容回退）、`validate`（作者输入严格报错，不回显
  内容）、`describe`（给 agent 的「结果说明书」，含两套配色的实测对比度）、WCAG
  对比度工具；
- `RoleplayScene.stage`（可选字段，编码进 `conversations.sceneJson`，无 DB 迁移）；
  `hasSetting` 与 `isBlank` 分开——**stage 单独存在时保留，但不产生 prompt 块**；
- `RoleplayCodec` 在读写场景时归一化 stage；`RoleplayValidator` 校验 stage 并把
  `describe` 一行并入场景摘要；`rp_format` 的格式文本加入 STAGE 一节
  （`roleplay-files/2`，每个枚举 id 由枚举生成）；
- 场景设置保存时**保留**未被该编辑器编辑的 stage（`SceneSettingsDialog`），避免保存
  正文时静默丢掉页面；
- 测试：`RoleplayStageTest` 16 个（色板对比度、词表、归一化、校验、codec、prompt
  不变），`RoleplayValidatorTest` +3；`:core:engine:test` 全绿，`:app:compileDebugKotlin`
  通过。

**渲染层已实现（同日）：**

- `SceneTheme.kt`：`SceneSkin`（mood/accent/typeface/ornament 的解析）、亮暗色板 →
  Material scheme 覆盖、衬线阅读字体、`SceneHeader`（kicker + 名字 + 前提）与
  `SceneOrnament`。覆盖只作用于 transcript + composer 子树，app chrome 不动。
- `RoleplayText` 分两套 painter：无 stage 的场景保持原样；有 stage 时对白成块（左侧
  2dp 强调色细线）、动作降为 bodyMedium、旁白首行缩进 2em、转场用 stage 的 ornament、
  流式末尾一个光标；`MessageBubble` 在 staged 场景里去掉每条的 eyebrow（场景页头已经
  写了角色名），保留工具调用 wire 按钮。
- 阅读栏：staged 场景的正文与输入栏都收到 `ReadableMeasure`（640dp）并居中；手机上
  cap 不生效。
- 场景设定里新增「页面外观」：页面（四个 mood）、转场、强调色、字体各一行 chip（每行都有
  「默认」，因此在一个没有 stage 的场景里打开再保存不会凭空造出一个 stage）+
  「页眉一行」（≤40 字）。保存写回 `sceneJson` 的 stage，未被编辑的 stage 字段原样保留。
- 中文衬线：Noto Serif SC 子集（2,245,508 字节源 / APK 内 1,829,023 字节），
  `tools/fonts/make-serif-subset.ps1` 可重新生成，OFL 全文进第三方声明。
- 验证：模拟器（Android 15，Pixel 5 1080×2340）实机运行；手机亮/暗、1.5× 字体、
  1280×800 平板比例截图；`:app:testDebugUnitTest` 含 `SceneSkinTest` 6 个用例全绿；
  `APK assembleDebug` 通过。

**未做**：无（P0–P2 的引擎、三个版式、面板、沉浸模式、外观编辑器、工坊提案与预览、
serif 子集均已完成；自由皮肤编辑器按 §9 拒绝）。

**第三个版式、状态条与沉浸模式（已实现，2026-11-30）：**

- `screenplay`：整行以 `名字：` / `名字:` 开头的段落渲染成「说话人标签 + 台词」，
  说话人用等宽小字、强调色；没有 cue 的段落是舞台提示（同字号、次要色、缩进；2026-12-07 起
  不再缩小字号，理由见 `docs/06-agent-loop-ui.md` 的 RoleplayText 一节）。
  cue 识别是纯函数（`screenplayCue`，名字不能含空白/句读/数字，因此 `10:30` 不是
  说话人），只影响着色，不改写存储文本；`ScreenplayCueTest` 钉住这些边界。
- 面板：`SceneStage.panelValues`（字段 id → 短文本，≤
  `RoleplayStageLimits.PANEL_VALUE_MAX`）配合原有的 `panel` 顺序；值没有对应字段
  时 `normalize` 把它提升进顺序列表，空值丢弃，未知字段在 authoring 路径报错、
  在读取路径回退。页面在输入框上方渲染一条状态条（等宽标签 + 值，横向滚动，
  只显示有值的字段）；场景设置新增四个单行编辑框（时间/地点/情绪/羁绊）。
- 沉浸模式：`SceneStage.immersive`（boolean）。开启后 Scaffold 隐藏 app bar、
  container 使用页面背景（整窗属于页面），transcript 顶部留出浮动控件的位置；
  浮动「返回 + 更多」始终可见，系统返回手势也可用，因此不会把自己锁在页面里。
- schema/`rp_format` 同步发布 `panelValues` 与 `immersive`；demo 的场景提案带上
  面板与 immersed 页面，整条链路可离线验证。
- 工坊的系统提示（`WorkshopPrompt`）明确写出：页面是 `rp_create_scene` 的可选
  `stage`，字段与取值由 `rp_format` 的 STAGE 节记录、由工具校验，**不要写 HTML/CSS/
  像素值**，页面只影响显示、不进模型。这样 agent 不必从工具描述里猜出整个设计入口。
- 测试：engine 增加 panelValues 归一化/长度校验、immersive、描述输出；
  app 增加 `ScreenplayCueTest`、`SceneSkinTest` 的 panelEntries 用例。

**状态条随对话更新（v1，已实现 2026-11-30）：**

- 词表不变：字段 id、标签、最多 4 个、值 ≤40 字、页面配色都由 app 决定；变的只是**值**。
- 通道是回复末尾的一行机器数据：`@@state time=02:20; place=旧宅门廊; mood=压抑`。
  `RoleplayPrompt.stateInstruction` 只在场景页**确实有状态条**时把它写进系统提示，
  并说明这是给 app 的协议、不能出现在正文里；省略的字段保留旧值。
- app 侧：`SceneStateTrailer` 在渲染前把整行（以及流式中的半截标记）从正文移除；
  复制、朗读 TTS、导出文档同样移除；存库的回复**保持原样**，所以下一轮请求里模型
  能看到自己上一轮写的状态，不需要额外请求，也不改动系统提示前缀。
- 回合收尾、回复行落库之后，`applySceneStateFromReply` 解析该行，只合并**已经在状态条
  上的字段**（模型不能增加作者没选的字段），值不变则不写；写入仍走 `sceneJson`，
  不碰 `updatedAt`、消息表和请求。
- 未知字段、缺 `=`、空值、超长值都只丢弃该对，不会让回复或场景失败；解析失败等于
  "本轮没有状态更新"。
- 用户在场景设定里的手动编辑仍然有效；模型看不到这次编辑（除非之后自己重新写出），
  这是 v1 的已知边界，不是回退。
- 测试：`RoleplayPromptTest` 钉住"有状态条才有指令、只列状态条上的字段"；
  `SceneStateTrailerTest` 钉住拆分、容错、流式半截标记、合并规则与幂等。

> **更丰富的状态**（人物多维信息、单对话多人物、详细状态页、每回合快照）：状态条只是
> v1；数据模型、HUD/状态页、`@@state` v2 块协议与调研见
> [rp-state-page.md](rp-state-page.md)。

**P1 工坊提案（已实现，同日）：**

- `rp_create_scene` 的 `scene` 参数新增可选 `stage` 对象：`mood`/`presentation`/
  `ornament`/`accent`/`typeface` 都是枚举（mood 值带 `bestFor` 说明）、`kicker` 有
  长度上限；`panel` 故意不进 schema（引擎接受但还没有渲染，不能给 agent 一个画不出来
  的值）。工具描述说明它是 appearance only。
- 校验直接走已有的 `SceneProposals.normaliseScene` → `RoleplayValidator`，所以未知
  mood 等错误作为工具错误回到 agent，且不回显值；合法 stage 原样进提案的 `sceneJson`。
- 提案卡用 `SceneTheme` 渲染一小块真实预览（kicker + 角色名 + 前提，用该页的色板/
  字体），这是用户第一次看到页面——agent 自己不需要看到。
- 从提案创建的场景带着 stage 直接进入；`examples`：demo 模式现在在场景提案里带一个
  stage（night/amber/dots/serif），所以整条「提案 → 预览 → 点创建 → 成页」链路可离线
  验证。
- 场景页头的身份改为**冻结快照里的角色名**（`ChatUiState.roleplayName`），不是场景
  标题、也不是 live assistant：标题是 `The lamp is lit` 时页头仍显示 `The Lamp Keeper`。
- 测试：`SceneProposalTest` +2（stage 进入 sceneJson、未知 stage 被拒且不回显）、
  `RoleplaySceneProposalToolTest` +2（同上经工具路径）。

---

## 1. 问题与动机

现在的 `RoleplayText` 只有三档行内样式（旁白次要色、引号对白正文色、动作斜体），
一条回复仍是一列同尺寸段落。题材越丰富，这套视觉语言越不够用：武侠、赛博、情感、
恐怖需要不同的材质、字体、版式与页面结构。

用户想把「这一页长什么样」也交给工坊里的 agent，和角色卡、场景资料一起准备。
但有一个硬约束：

> **agent 在这个 app 里没有眼睛。** 它看不到渲染结果；它能拿到的反馈只有工具返回的
> 文本。

如果页面设计是自由格式（CSS、hex、字号、坐标），agent 就只能在用户「看一眼、说一句」
的循环里逼近结果。用户成了传感器：慢、不可复现、无法收敛，产出的是试探不是设计。
所以页面设计必须满足：

- agent 的每个可选值都有**语义名**，按故事文本就能选对；
- 每个组合都**已知可用**（可读、可点、跨窗口比例成立）；
- 选错能**在 agent 回合内**被发现（schema 错误或校验文本），不落到用户眼前；
- 用户看到的是**已经确定可用的结果**，只需点一下。

---

## 2. 原则：自由以反馈为界（已记录）

> 给 agent 的自主权，只应到它能拿到**有效反馈**、并靠这份反馈自己收敛的地方为止。
> 一个只有用户才能判断好坏的决策，会把用户变成 agent 的传感器——每次迭代都要人看
> 一眼、说一句，反馈慢、不可复现，而且不会收敛。

落到显示层：

| 决策 | 谁做 | 为什么 |
| --- | --- | --- |
| 语义决策（题材、气质、版式原型、面板显示什么、文案） | **agent** | 能从故事文本判断，能写理由，能在文本里自检 |
| 知觉决策（字号、行高、间距、对比度、动效、交互、绝对布局） | **App 的预设** | 只有看了/量了才知道好坏；可读性与无障碍必须由构造保证 |
| 最终拍板与长期调整 | **用户** | 用户有眼睛；点按即生效，不满意自己换 |

HTML/CSS 式的自由恰恰是把知觉层交给无法观察它的主体——这是拒绝它的设计理由，不只是
安全理由。

---

## 3. 词表 v1（agent 能看到的全部）

所有值都是 enum；未知值回退默认（向前兼容：旧版本 app 忽略它不认识的 stage）。

### 3.1 情绪（mood，决定配色/材质/字体对）

| id | 名字 | 视觉语言 | 适合（写进工具 schema 的 `bestFor`） |
| --- | --- | --- | --- |
| `paper` | 纸页 | 暖纸、宋体、朱砂、首行缩进 | 古风、旧事、雨夜、回忆 |
| `night` | 夜话 | 深墨蓝、琥珀、烛光、低照度 | 夜谈、悬疑、克制的亲密 |
| `neon` | 霓虹 | 近黑、青 + 品红、等宽标签、HUD | 赛博、都市、快节奏、冷幽默 |
| `ink` | 墨 | 宣纸、朱印、大留白、说话人栏位 | 武侠、古风、对峙、多角色 |
| `graphic` | 分镜 | 硬黑白 + 信号红、无衬线 | 漫画、惊悚、动作 |
| `synth` | 合成波 | 深紫黑 + 品红、霓虹 | 合成波、赛博都市、霓虹恋爱 |
| `terminal` | 终端 | 近黑 + 磷光绿、等宽 | 黑客、战术、科幻终端 |
| `ember` | 余烬 | 沙色 + 焦橙、灰烬 | 沙漠、公路、末世 |
| `tide` | 潮汐 | 冰蓝 + 深海军蓝 | 海洋、太空、冷静科幻 |
| `candy` | 糖果 | 胭脂粉 + 糖果品红 | 恋爱、喜剧、校园、可爱 |
| `moss` | 青苔 | 鼠尾草纸 + 深绿 | 奇幻、森林、冒险 |

**2026-12-01 扩充到 11 个。** P0 的四个 mood 里有三个是低彩度的暖纸/墨/夜，视觉上
都落在“文艺”一端；扩维之后组合虽然成倍增加，乘出来的仍然是一页纸。于是补了七个
高彩度的“材质/世界”：分镜、合成波、终端、余烬、潮汐、糖果、青苔。每个 mood 的
**亮/暗两套都不同**，亮色页也不再只是白纸加一个 accent，而是带材质的淡色纸。
早先设想的 `dawn` / `mono` 没有采用：它们描述时间与明暗，色板仍然会是同一类暖纸或
黑白；改成材质命名后，十一种页面在亮暗两种方案下都互不重复（`RoleplayStageTest`
有一条 distinctness 断言）。**扩充词表仍然是 App 的工作，不是 agent 的工作。**

P0 的历史：最先只实现上面四个。

### 3.2 呈现方式（presentation）

- `novel`：小说体——旁白段落 + 对白块（左发丝线）+ 动作（同字号、次要色；2026-12-07 起）。
- `chat`：聊天体——整段对白成为气泡、旁白变次要旁注。**已实现 2026-11-30。**
- `screenplay`：剧本体——`名字：` 行有说话人标签，其余段落是舞台提示。**已实现
  2026-11-30。**

P0 先实现 `novel`；`chat` 与 `screenplay` 是第二、第三个版式，现已全部实现。
**schema 只暴露已实现的枚举**，避免 agent 选到一个 App 画不出来的模式。

### 3.3 点缀（ornament）

`rule`（细发丝线）/ `dots`（居中 `· · ·`）/ `seal`（朱印式页角）/ `frame`（页框）/
`asterism`（※）/ `wave`（〜）/ `star`（☆）/ `square`（□）。八个字形，App 画，
agent 只选；新增四个是 2026-12-01 的扩充，字形取自系统中文字体已有的符号，不打包新字体。

### 3.4 强调色（accent）

`auto`（跟随 mood）/ `cinnabar` 朱砂 / `amber` 琥珀 / `jade` 青瓷 / `cyan` 冷青 /
`rose` 暗玫 / `violet` 紫罗兰 / `magenta` 品红 / `tangerine` 橘 / `lime` 青柠 /
`azure` 天青。**不开放 hex**；每一对亮/暗值都过所有 mood 的对比度校验
（`RoleplayStageTest` 穷举 mood × accent × 方案）。原先是六选一，扩到十一选一，
因为一个暖纸页配紫罗兰或青柠信号，是另一页而不是换个颜色。

### 3.5 字体对（typeface）

`sans`（系统无衬线）/ `serif`（打包的 Noto Serif SC 子集）。只有这两档；字号、
行高、字重不可调。字体是 P0 的硬成本，见 §7。

### 3.6 页面文案（agent 写）

- `kicker`：页眉一行小字（如「第三场 · 内景 · 旧宅门廊 · 黄昏」），≤ 40 字符；
- 标题：沿用场景 title / 角色名；
- 开场：沿用 greeting 或 scene 的 premise；
- 面板标签（P2）：字段 id 固定，标签由 agent 写（「时辰」「地点」「心境」）。

### 3.7 底色（ground，2026-12-01）

`plain`（平铺）/ `canopy`（第二底色从上方落下）/ `room`（上下各有，页面像被包住）。
只由 `background` 与 `surface` 之间的渐变构成：两者都被对比度校验覆盖，渐变只取
中间值，所以**不引入新的色值，也不改变对比度下限**。见
[rp-visual-range.md](rp-visual-range.md) §3.1。

### 3.8 疏密（density，2026-12-01）

`compact` / `balanced` / `airy`。只改块与消息之间的间距，不改字号、行高与型阶；
数值在 App 层，引擎只有名字。见 [rp-visual-range.md](rp-visual-range.md) §3.2。

### 3.9 页面家具与眼睛（2026-12-01）

`scene.front`（`place`/`time`/`epigraph`/`attribution`）是页眉与正文之间的卷首，
同样 display-only；`stage.header`（editorial/plate/bare）与 `stage.panelPlacement`
（footer/header）让页头排法与状态表面位置成为词表里的选择；`rp_preview` 让工坊
agent 看到 App 画出来的这一页（三视图、一次视觉模型请求，图不落盘）。这些都不
自由绘制：agent 写文字、选词表、读描述，App 仍然拥有画笔。见
[rp-visual-range.md](rp-visual-range.md) §3.2.1–3.6。

### 3.10 材质、装帧、标题、页脚（2026-12-01，v1.2）

| 字段 | 值 | 说明 |
| --- | --- | --- |
| `texture` | `none` / `grain` / `halftone` / `scanline` / `ruled` / `grid` | 页面的材质，只用 `background`/`surface` 画 |
| `sheet` | `edge` / `page` / `panel` | 通栏、桌上的纸页、漫画格 |
| `title` | `quiet` / `display` / `stamp` | 标题的三种 App 型阶组合 |
| `footer` | `none` / `running` | 页脚题名；不是页码 |

**纹理的安全证明与 `ground` 相同**：它只使用 `background` 与 `surface`（或两者的混合），
不引入第三个色值；`validate` 已经分别证明文字对这两个颜色的对比度，而文字亮度不可能
落在两者之间同时保持 4.5:1，所以任何混合都不会低于两端中较小的那个。`accent` 只允许
进入页边/页框/装饰这些文字不会覆盖的地方。实现是 `drawWithCache` 的 Canvas：点阵按尺寸
缓存一次，不是每帧重建。

**装帧只移动页面的边**：`page` 用 `surface` 作桌面、`background` 作纸页，12dp 边距、
发丝框和极轻阴影；`panel` 用 8dp 边距、2dp accent 方框。正文仍落在已校验的颜色上。
**标题只改页眉标题**：字号仍由 App 型阶给出（`displaySmall` / `titleMedium` + 2sp 字距
+ 1dp accent 框），不改正文。**页脚是场景标题**（app 数据），在页框下方、状态条上方；
会话不分页，所以不做假页码。全部是 `sceneJson.stage` 的显示字段，`renderScene` 仍不渲染。
详见 [rp-visual-range.md](rp-visual-range.md) §3.8。

### 3.11 封面与书架（2026-12-01）

场景选择器的第三种呈现 `shelf` 用同一份 `SceneCard` 列表，把每张卡画成一本封面：
场景 stage 的 palette、texture、typeface 与名字首字/首字母 monogram；没有 stage 的卡用
中性封面（不假装场景没有的色板）。首页「场景」行的彩色书脊从**已经加载到首页的**
`conversations.sceneJson` 取前四个场景的 palette，不扫工坊目录——首页不能为了装饰做
文件扫描。两者都只读，不新增存储字段、工具或授权；用户通过标题栏的三种视图、场景外观
和每个场景自己的 stage 调整。见 [rp-visual-range.md](rp-visual-range.md) §3.8 与
[rp-scene-gallery.md](rp-scene-gallery.md) §2。

---

## 4. Stage 模型与存储

```kotlin
/** 一页场景的外观。显示配置，不是内容，也不是能力。 */
@Serializable
data class SceneStage(
    val version: Int = 1,
    val mood: String = "paper",          // §3.1
    val presentation: String = "novel",  // 只放已实现的枚举
    val ornament: String = "rule",       // §3.3
    val accent: String = "auto",         // §3.4
    val typeface: String = "serif",      // sans | serif
    val ground: String = "plain",        // §3.7
    val texture: String = "none",        // §3.10
    val sheet: String = "edge",          // §3.10
    val title: String = "quiet",         // §3.10
    val footer: String = "none",         // §3.10
    val kicker: String = "",             // 页眉文案，≤ 40 字符
    val panel: List<String> = emptyList(),
)
```

- 存储：`RoleplayScene.stage`（可选字段，编码进 `conversations.sceneJson`）。**无 DB
  迁移**——sceneJson 是一个文本列，codec 加字段即可；旧行缺字段 = 默认舞台。
- **不进 system prompt**：`RoleplayPrompt.renderScene` 只渲染已知的场景字段，stage 不
  参与；换皮肤不改变请求、不破坏缓存、不产生冷请求。
- **display-only**：原文、复制、导出、搜索、Source 视图不变；没有 stage 的场景就是
  现在的中性页面。
- 未知值（未来版本写的新 mood）解码为默认值，不使场景打不开。

---

## 5. 渲染机制

在 scene 子树用一层 `SceneTheme`：

1. 由 `SceneStage` 推导 `ColorScheme`（亮/暗两套）、`Typography`（serif/sans + 字号
   阶梯不变）、`Shapes`；
2. 用 `MaterialTheme(...)` 覆盖该子树的主题；
3. transcript 背景层：`ground` 的渐变 + `texture` 的材质 + `sheet` 的页框；两者都只用
   `background`/`surface`，composer 跟随主题；
4. `RoleplayText` v2 做块级排版：场景扉页、角色名、对白块、动作、转场饰线、首行
   缩进、流式光标、OOC 旁注；
5. app chrome 不动（顶栏、菜单、设置保持原样）；「舞台模式」（隐藏 chrome、全屏
   背景）是 P2。

transcript 里的 Markdown、代码、表格、LaTeX、工具行都读 `MaterialTheme`，所以会
自动跟随皮肤；不需要为每个组件写一遍皮肤。这是选 Compose 原生而不是 WebView 的
另一个原因：一份 token 覆盖整个子树。

**必须验证**：360×640、360×640@1.5×、1280×800；亮/暗；流式；用户气泡；工具行；
Source 视图。

---

## 6. 工坊设计流（P1）

### 6.1 提案

`rp_create_scene` 增加可选 `stage` 对象（`RoleplaySceneProposalTool` + `RoleplayToolSchema`）：

```json
{
  "character": "沈砚",
  "scene": { "world": "...", "premise": "..." },
  "title": "雨停之前",
  "stage": {
    "mood": "ink",
    "presentation": "novel",
    "ornament": "seal",
    "accent": "cinnabar",
    "typeface": "serif",
    "kicker": "第三场 · 内景 · 旧宅门廊 · 黄昏"
  }
}
```

`SceneProposal` 携带 stage；提案卡显示 App 渲染的缩略预览 + 一句「为什么适合这个
故事」（agent 的文案）+ **创建并打开**。用户点按才创建，和现有提案一致。

工具 schema 的每个 enum 值都带「适合：…」说明——模型从工具列表就能读到词表，不需要
每一轮往提示词里塞。这是 `rp_format` 已有的模式：**模型读到的版本就是校验器用的版本**。

### 6.2 校验（agent 的眼睛）

`rp_validate` 增加 stage 检查，返回一段**结果说明书**而不是布尔值：

```text
stage: ink / novel; serif; cinnabar accent; seal ornament
contrast: body 7.2:1 (AA+), muted 4.6:1 (AA)
kicker: 21 chars (limit 40)
phone: title + 2 panel rows + ~9 prose lines; estimated 1 screen
tablet: centred 620dp page
```

- 枚举非法 → 工具错误，列出允许值；agent 在自己回合内改；
- 对比度不足 / 文案超限 → 明确指到字段；
- 违反组合约束 → 说明为什么（例如未实现的 presentation）。

### 6.3 已有场景与文件夹故事

- 已有场景：用户在场景编辑器的「外观」里改（用户有眼睛），agent 不参与；
- 故事资料：`rp/<故事>/scene.json` 可带 `stage`，新的场景卡片墙（`SceneGallery.kt`/
  `ScenePicker.kt`）用同一个 `RoleplayCodec`/`RoleplayValidator` 读取——卡片墙、校验器和
  工具三方不会各说各话；
- `rp_format` 的格式文本同步加入 stage（`RoleplaySpecTest` 会 pin 住）。

### 6.4 用户操作不变

- 没有 stage 的提案：创建后是默认页面；
- 提案卡预览是 App 渲染的静态缩略，不消耗请求；
- 创建后随时在场景设置里换/恢复默认；外观不进记录、不进请求。

---

## 7. 字体：Noto Serif SC（已拍板）

serif 是「另一个视觉世界」的一半。Android 大多数设备没有中文 serif，所以**打包**：

**已实现（2026-11-29）**：子集来自上游
`Serif/SubsetOTF/SC/NotoSerifSC-Regular.otf`（SIL OFL 1.1，源 SHA-256
`E8F396…1CD3`），由 `tools/fonts/make-serif-subset.ps1` 生成（GB2312 + ASCII +
应用标点 + 舞台装饰，2,245,508 字节，子集 SHA-256 `39BDD3…C7D2`），作为
`app/src/main/res/font/noto_serif_sc_subset.otf` 提交；APK 内该字体条目压缩后
1,829,023 字节（约 1.75 MiB）。子集外的字形回退系统字体，不会出现豆腐块。OFL 全文
和版权行已进 `app/src/main/assets/THIRD-PARTY-NOTICES.md`（设置 → 第三方声明可读），
生成脚本在 `tools/fonts/`，Gradle 构建不使用它。

- 字体：Noto Serif SC（SIL OFL 1.1，允许嵌入；不需要 linking exception）；
- 子集：常用字（GB2312 6763 字 + 标点 + Latin/数字），预期几 MB；子集脚本
  （fonttools `pyftsubset`）与生成参数入库，生成物作为资源提交或按仓库对大二进制的
  先例（`tools/fetch-sherpa-aar.ps1`）走「脚本 + 哈希」；测量 APK 增量后决定；
- 缺失字形：Android 回退到系统 sans，可接受，不报错；
- 许可证：更新 `app/src/main/assets/THIRD-PARTY-NOTICES.md` 与设置里的开源声明；
- 字体只在 `serif` 字体对里使用；`sans` 不引入任何新资源。

---

## 8. 底线（校验，不是建议）

- 对比度：正文 ≥ 4.5:1，大字/次要 ≥ 3:1，亮暗两套都要过；
- 字号：只用 sp，跟随系统 1.5×；不出现固定 dp 字号；
- 背景图（P2）：只允许用户提供，必须加 scrim，按最坏亮度校验文字对比度；
- 动效（P2）：尊重系统「减少动画」；
- 不暴露：hex、px、坐标、绝对布局、字体文件。

---

## 9. 明确不做

- **HTML/CSS/WebView 页面**：`rp-formatting.md` §9 的 P1/P2 仍不取；那是「卡作者自带
  UI 的运行时」，和这里的封闭词表是两条路线；
- **agent 写颜色/字号/坐标/字体文件**：无法验证，必然变成用户当传感器；
- **agent 生成图片/立绘/背景**：它看不到结果；背景图只能由用户提供（P2）；
- **agent 自定义词表外的新皮肤**：自定义只有用户编辑器能做（用户有眼睛），agent 只在
  词表内选择；
- **非场景对话的舞台**：只对 role-play 场景生效。

---

## 10. 分期

| 阶段 | 内容 | 验收 |
| --- | --- | --- |
| **P0** | `SceneStage` 模型 + 四个 mood 预设 + `SceneTheme` 覆盖 + `RoleplayText` v2（块级）+ 背景层 + 场景编辑器「外观」选择 + 中文 serif 打包。**引擎层、渲染、serif 子集与外观编辑器已完成 2026-11-29（§0.1）；剩余为工坊提案字段。mood 在 2026-12-01 扩到 11 个。** | 手机/平板真机截图（亮/暗、1.5×）；无请求变化；JVM 测试绿 |
| **P1** | `rp_create_scene.stage` + `SceneProposal` 预览卡 + `rp_validate` stage 检查 + 工具 schema 文档 + 工坊提示 | agent 一次提案即可创建；非法值在工具回合内被拒；预览与创建结果一致 |
| **P2** | `screenplay` 版式 + 面板 + 用户自定义编辑器 + 背景图 + 舞台模式（隐藏 chrome、动效）。**三个版式、面板与沉浸模式已完成 2026-11-30；自定义编辑器即现有外观编辑器（自由皮肤按 §9 拒绝），背景图与更多动效未做。** | 双尺寸截图；对比度校验；减少动画 |
| **P2.5** | 材质 `texture`、装帧 `sheet`、标题 `title`、页脚 `footer`、四个新转场，以及场景选择器的书架/封面与首页书脊（2026-12-01）。 | 393×851 亮/暗、1.5×、1280×800；对比度不变；三种视图可切换；书架与首页书脊只读 |

文件（P0/P1）：

- `core/engine/.../roleplay/RoleplayStage.kt`（模型、词表、校验；纯 JVM 可测）
- `core/engine/.../roleplay/Roleplay.kt`（`RoleplayScene.stage`）
- `core/engine/.../roleplay/RoleplaySpec.kt` / `RoleplayValidation.kt` / `RoleplayTools.kt`
- `app/.../ui/chat/SceneTheme.kt`（token → MaterialTheme/背景）
- `app/.../ui/chat/RoleplayText.kt`（块级渲染）
- `app/.../ui/chat/ChatScreen.kt`（scene 子树、场景设置「外观」）
- `app/.../ui/chat/RoleplaySceneProposalTool.kt`、`RoleplayToolSchema.kt`、`SceneProposals.kt`
- `app/src/main/res/font/`（serif 子集）、`THIRD-PARTY-NOTICES.md`
- 文档：`docs/05`（设计层）、`docs/06`、`docs/13`、`docs/README`，同一提交更新

---

## 11. 测试

- JVM（`core:engine` / `core:ai` 可测的纯逻辑）：stage codec 往返、未知值回退、
  词表映射、对比度校验、`rp_validate` 的 stage 分支、`RoleplaySpecTest` 的格式文本
  pin、`renderScene` 断言 stage 不进 prompt；
- app 单测：`SceneTheme` 的 token 推导（亮/暗）、`SceneStage` → 预览摘要；新轴
  `texture`/`sheet`/`title`/`footer` 的解析与回退由 `SceneSkinTest` 覆盖；
- 设备：`tools/build-and-shot.ps1` 截图 360×640、360×640@1.5×、1280×800，亮/暗；
  流式、Source、复制对照（原文不变）；2026-12-01 另在 393×851 亮/暗、1.5× 与
  1280×800 验证了 scanline 纹理、panel 页框、display 标题、running 页脚与书架三视图。

---

## 12. 待定

1. 情绪词表最终是 4 个还是 6 个（`dawn`/`mono` 是否 P0 就有）；**已在 2026-12-01 回答：
   扩到 11 个材质，没有采用 `dawn`/`mono` 这两个名字，见 rp-visual-range §3.7。**
2. 提案卡预览的保真度（缩略渲染 vs 色板+版式示意），P1 决定；
3. 面板字段词表（时间/地点/心境/好感/…）与布局，P2 决定；
4. serif 子集大小与 APK 增量预算（先测再定提交策略）；
5. 文件夹故事的 `stage` 与场景创建对话框的合并细节（同一 codec，三方一致）。
