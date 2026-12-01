# RP 页面：扩维，不放开画笔

> **状态：提议 + v1 已实现（2026-12-01）。** 第 4 步（场景设定的实时预览）、
> 四个轴（`ground`、`density`、`header`、`panelPlacement`）、第 3 步的校验说明、
> 页面家具（`front`）与「眼睛」（`rp_preview`，三视图）已落地；自由绘制仍然拒绝。
> 前作与设计前提见 [rp-stage-authoring.md](rp-stage-authoring.md)。
>
> 本文回答一个问题：RP 的页面外观现在是「App 内置几套 + agent 从里面选」，
> 感觉不够。是该内置更多样式，还是把画笔交给 agent？

---

## 0. 结论先行

1. **两个选项都不该直接选。** 感觉不够，不是因为预设数量少，而是因为词表只有
   一维：`mood` 只带一对色板，换一个 mood 就是同一页换个颜色。再加第 5 个 mood，
   感知上没有第 5 个世界。
2. **「让 agent 画」在没有给 agent 眼睛之前是伪自由。** 它能拿到的反馈只有文本
   （`rp_validate` / `describe`）；给它 hex、px 或 CSS，它只能靠用户「看一眼、说
   一句」来逼近。慢、不可复现、不收敛 —— 正是 `docs/08-port-philosophy.md` §1.8
   拒绝的那种关系。
3. **该做的是把封闭词表降一层。** 不是给参数，是给维度：`ground`（底色怎么铺）
   与 `density`（页面的疏密）各是一组命名预设，App 拥有数值，agent 只做选择。
   组合是乘出来的，而每一种组合仍由构造保证可读。
4. **用户侧先补眼睛。** 场景设定里现在有实时预览，提案预览页也用同一个画笔，
   所以既有的一千多种组合第一次「看得见」；这一步比加两个轴更便宜，也更能回答
   「不够」这个感觉。
5. **仍然不做**：HTML/CSS/WebView、hex/px/坐标、agent 生成图片或字体、自由皮肤
   （`rp-stage-authoring.md` §9 不动）。

---

## 1. 诊断：为什么「不够」

看实现的三个事实：

- `StageMood` 的每个值只携带一对亮/暗 `StagePalette`
  （`core/engine/.../roleplay/RoleplayStage.kt`）；工具 schema 却写着
  "material and palette"。**材质是承诺了但没实现**，这条已在本轮改掉文案。
- `SceneTheme` 只覆盖 `colorScheme` 和字体族（`app/.../ui/chat/SceneTheme.kt`）。
  字号、间距、行高不动是刻意的，也是对的。
- 回复只有三套固定的 block 骨架（`RoleplayText` 的 novel / chat / screenplay），
  场景分隔符只有四个字形。**同一个 presentation 下换 mood 只换颜色。**

于是组合数虽然有一千多（4 mood × 3 版式 × 4 装饰 × 6 强调色 × 2 字体 …），
感知上是「4 个世界 × 3 种排版」。第 5 个 mood 的成本并不低：一对色板要过两套
WCAG、两条语言的字符串、一个穷举 `when`、双尺寸真机验证 —— 而收益只是同一页
换个配色。

**结论：边际收益递减的原因在轴太粗，不在数量太少。**

---

## 2. 原则：维度可以加，参数不能给

这条线不是新的，是 §1.8 在显示层的直接推论：

> 给 agent 的自主权，只应到它能拿到有效反馈、并靠这份反馈自己收敛的地方为止。

- **选择**（从封闭的命名值里挑一个）是 agent 能做的：名字带语义，`bestFor` 说明
  能写进 schema，它按故事判断即可，选错会在校验里得到一个字段名。
- **参数**（hex、px、字号、坐标、字体文件）是它不能做的：没有眼睛就无法判断，
  只能把用户变成传感器。
- 两者都不改变能力：页面仍然是 `sceneJson` 里的显示配置，不进 prompt、不进请求、
  不碰工具与授权。

「内置更多样式」和「让 agent 画」之间还有第三条：**把词表从「几个成品页面」
下移到「几个语义维度」，每个维度的值仍由 App 设计并由构造保证正确。** 这样
agent 的自由度不变（仍然是选），可用组合的空间却变成了乘积。

---

## 3. 已实现的 v1

### 3.1 `ground`：底色怎么铺

| id | 含义 | `bestFor` |
| --- | --- | --- |
| `plain` | 平铺，没有第二层底色 | 一页素纸，字自己站住 |
| `canopy` | 第二底色从上方落下来 | 开场、扉页、黎明 |
| `room` | 上下各有第二底色，页面像被包住 | 室内、信件、夜里的房间 |

实现是 `background` 与 `surface` 之间的一个渐变。**这不是一个新的颜色**：
`RoleplayStage.validate` 已经分别测过文字对这两个颜色的对比度，而渐变只在这两个
端点之间取值，所以任何一帧的对比度都不会低于两端的较小值。没有 alpha、没有图片、
没有新的色值 —— 这就是它能被交给一个看不见页面的作者的原因。

（不透明度叠加会破坏这个证明：叠加色可能比两端都更接近文字。所以 ground 不允许
用 scrim/alpha 实现，见 §5。）

### 3.2 `density`：页面的疏密

| id | 含义 | `bestFor` |
| --- | --- | --- |
| `compact` | 块与消息之间收紧 | 短句、动作、追逐，读得更快 |
| `balanced` | App 的默认节奏 | 一般场景 |
| `airy` | 每个块都留出空 | 慢场景、沉默、挽歌 |

只改间距，不改字号与行高：型阶是 App 的，因为它是按窗口矩阵和用户字号缩放选的，
场景不能把它撤销。数值在 App 层（`SceneTheme.kt`），引擎只有名字。

### 3.2.1 `header`：页头怎么排

| id | 画法 | `bestFor` |
| --- | --- | --- |
| `editorial` | 左对齐：kicker、名字、前提、发丝线 | 田野笔记、小说的开场 |
| `plate` | 居中：kicker、名字、前提，名字下一条 28dp 强调色短线 | 扉页、正式的场 |
| `bare` | 只有名字和发丝线，kicker 与前提不画 | 标题本身就说明一切 |

三个都由同一个 `SceneHeader` 画，变的只是对齐和显示哪些行；字号不动。`bare` 会
**有意不画**作者写的前提——这是作者的选择，不是丢数据。

### 3.2.2 `panelPlacement`：状态表面放哪

`footer`（默认，输入框上方）或 `header`（页头下方，像游戏 HUD）。它移动的是**当前
显示的那个状态表面**：有状态文档时是 `SceneStateHud`，否则是舞台的四字段状态条，
所以一页永远只有一个状态表面。HUD 的 pin 行本来就可横向滚动，放在页头下方时依然
如此。

### 3.3 实时预览（第 4 步）

`SceneSettingsDialog` 的外观区现在先画一小块**真实页面**：页眉、一段示例回复
（旁白 / 分隔 / 对白 / 动作）和状态条，用 `SceneTheme` + `RoleplayText` +
`ScenePanelStrip` 渲染 —— 和会话页是同一套画笔，所以预览不会承诺一个不会出现的
页面。没有 stage 的场景预览的是中性页（没有页眉），因为「不要页面」也是一个选择，
不该显示成一个像是坏了的空框。

提案预览页（`SceneProposalPreviewPage`）的对白也从一段纯文本改成
`RoleplayText`，所以用户在看到提案时就能看到所选的版式，而不是创建之后才发现。

### 3.4 校验说明（第 3 步）

`RoleplayStage.describe` 现在也报 `ground` 与 `density`，和 mood、版式、字体、
装饰、对比度在同一行里回到 agent 的上下文：

```text
stage: ink / novel; typeface serif; ornament seal; accent cinnabar; ground canopy;
density compact; kicker 21/40; panel time=黄昏, place=旧宅门廊; immersive no;
contrast light text 7.2:1 muted 4.6:1 accent 5.1:1, dark ...
```

未知值仍然只报字段与允许值，不回显模型写的字符串（`rp_validate` 不能变成读路径）。

### 3.5 页面家具（`front`）

`scene.front` 是页眉与正文之间的一小块「卷首」：

| 字段 | 画法 |
| --- | --- |
| `place` / `time` | 一行等宽小字，如「旧宅门廊 · 黄昏」 |
| `epigraph` | 居中、衬线斜体的一句引语 |
| `attribution` | 右对齐的出处小字（没有题记时不画） |

画完题记后接舞台的转场装饰，然后才是正文。它和 `stage` 一样是显示配置：
`renderScene` 不渲染它，换一句题记不改变请求或缓存前缀；没有 stage 的场景只要有
front，也照样显示页眉（有家具的页面要报名）。编辑器里是四个单行输入框，**保存必须
带上 `front`**，否则保存正文会静默删掉家具。

**没有「角色表」。** `scene.state.people` 已经有人物、别名、在场与私有字段，HUD 与
状态页都读它；再放一份静态名单就是第二个真相源，两边迟早不一致。这是拒绝，不是
延期。

### 3.6 眼睛（`rp_preview`）

工坊工具 `rp_preview`：参数是 `stage`、`front`、`name`、`premise` 和一段示例回复
`body`（≤900 字）。宿主用**同一个** `ScenePageSurface` 离屏合成三页：

1. 手机 393×851dp，**亮**色方案；
2. 同一页，**暗**色方案；
3. 平板 1280×800dp，设备当前方案（正文仍收在 900dp 阅读栏里居中）。

三页都通过一个 1×1 的 `ComposeView`（挂到 activity 的 decor 上，画进 bitmap 后立即
移除）；像素最长边封顶 1600，所以平板页不会变成一张 31MP 的图。三张 JPEG 放进**同一次**
视觉请求，prompt 说明第几张是什么，再让模型先描述、后列可见问题（截断、重叠、对比度、
拥挤、对齐），并明确禁止建议 HTML/CSS/像素值。

结果是一段文本，带固定前缀：这是模型对截图的读法，可能漏看或编造，最终由用户的眼睛
判断。图片是请求载荷，**不落盘、不进工作区**。

- **花费**：一次额外的模型请求，走 `trial_run` 的同一份作者预算（首次授权、聊天菜单
  可撤销）；工具描述和授权文案都写明。
- **缺席而不是失败**：模型不支持视觉、demo 模式、或宿主没有渲染器时，工具根本不出现。
- **为什么这仍然不是「自由绘制」**：图是 App 画的，模型只读；它拿不到画布，也拿不到
  新的可视格式。它能做的是「看完，改词表里的选择，再看」，闭环成立，而画笔仍在 App
  手里。

---

## 4. 存储、兼容与边界

- 四个字段都在 `SceneStage` 里（`ground`/`density`/`header`/`panelPlacement`），默认
  空串，`normalize` 回退到 `plain`/`balanced`/`editorial`/`footer`；
  `front` 是 `RoleplayScene` 的可选字段，空白归一化为「没有卷首」。
  **没有 DB 迁移**：`sceneJson` 是文本列，codec 加字段即可。
- `RoleplayCodec` 的 `Json` 是 `ignoreUnknownKeys = true`，所以旧版本读到新字段不会
  使场景打不开；新版本读到旧场景得到默认值。
- 页面仍然**不进 prompt**：`RoleplayPrompt.renderScene` 不渲染 stage，也不渲染 front；
  换页面、改题记都不改变请求、不破坏缓存前缀、不产生冷请求。
- `rp_format` 的 STAGE / FRONT 节由枚举与常量生成，`RoleplayStageTest` 钉住每个 id
  都出现在文本里；`rp_create_scene` 的 schema 只发布已实现的值。
- `rp_preview` 不写工作区、不建场景、不新增工具或授权；它读的是同一份显示配置，
  发出去的图只包含 agent 自己写的页面内容（这些文字本来就在它的上下文里）。

---

## 5. 明确不做

- **自由绘制 / HTML / CSS / WebView**：`rp-formatting.md` §9 的 P1/P2 仍不取。
- **hex / px / 字号 / 坐标 / 字体文件**：无法验证，必然回到用户当传感器。眼睛不会改变
  这条：模型看到的是 App 画的图，不是一张可以改的样式表。
- **agent 自定义新皮肤或新色板**：新增预设是 App 的设计工作，agent 只在词表里选。
- **scrim / alpha 背景**：会破坏 §3.1 的对比度证明。真正的背景图仍只由用户提供
  （`rp-stage-authoring.md` §8），且必须按最坏亮度加 scrim 后再校验。
- **回复级的 block 语法**：会让模型必须遵守一种格式，破坏现在「不要求模型输出
  特定格式」的性质，也让流式解析变脆。结构如果要做，应该做在场景级。
- **把眼睛当证据**：视觉模型的描述是第二个观察者，不是验收；结果里必须带
  「可能漏看或编造」的说明，不能把「模型说没问题」写成「没问题」。

---

## 6. 下一步（未做）

1. **页面家具的下一层**：章节分隔、题记的多段排版——前提是不引入一个静态的第二份
   角色/状态数据。
2. **再往下扩维**：页脚（版本行/页码）、标题字级（大标题 vs 小标题）。同样由 App 预设、
   由校验兜底；只有确认它们能在文本里被验证时才加。
3. **多语言的版面**：同一套词表在英文/中文下的换行与题记长度是否要分别校验（现在共用
   字符数上限）。

---

## 7. 验收

- 引擎：`RoleplayStageTest` 覆盖四个词表的 normalize / validate / describe、
  未知值回退、`rp_format` 文本；`RoleplayFrontTest` 覆盖卷首的归一化、上限、不回声、
  不进 prompt 与 codec 往返；对比度测试不变（ground 不引入新色值）。
- App：`SceneSkinTest` 覆盖 ground/density/header/placement 的解析、未知值回退与间距
  顺序；`RoleplayPreviewToolTest` 覆盖三个视图的尺寸与方案、渲染顺序、预算顺序、词表
  严格性与图片进入请求；`ScenePageRenderHostTest`（instrumentation）用真实 activity
  渲染亮/暗两页，断言封顶尺寸、非空白且两套方案确实不同，并写出样本。
- 设备：393×851（1080×2340 @440）、同机 1.5× 字体、1280×800，亮/暗；场景设定
  对话框的预览随 chip 变化；卷首、题版页头和页头状态条在会话页与预览里位置一致；
  提案预览页与创建后的页面一致。
- 文案：`scene_stage_ground` / `scene_stage_density` / `scene_stage_header` /
  `scene_stage_panel_placement` / `scene_front_*` / 预览示例均在两条语言里。
