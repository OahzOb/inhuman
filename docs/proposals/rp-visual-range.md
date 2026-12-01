# RP 页面：扩维，不放开画笔

> **状态：提议 + v1 已实现（2026-12-01）；v1.1 色板扩充与 v1.2 材质/装帧/字级/页脚/书架同日落地。**
> 第 4 步（场景设定的实时预览）、四个轴（`ground`、`density`、`header`、`panelPlacement`）、
> 第 3 步的校验说明、页面家具（`front`）与「眼睛」（`rp_preview`，三视图）已落地；自由绘制仍然拒绝。
> v1.1 把四个 mood 扩到十一个、六个 accent 扩到十一个，并让配色行带三色小样（见 §3.7）；
> v1.2 增加材质、装帧、标题与页脚，并把场景入口扩成三视图书架（见 §3.8）。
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

于是组合数虽然有一千多（4 mood × 3 版式 × 4 装饰 × 6 强调色 × 2 字体 …；
v1.1 起是 11 mood，见 §3.7），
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

### 3.7 色板扩充：从四种纸到十一种材质（v1.1，2026-12-01）

v1 的诊断是「轴太粗，不在数量太少」。这句话只对了一半：`mood` 轴本身确实粗，
但四个 mood 里有三个是低彩度的暖纸/墨/夜，乘出来的仍然是同一页纸。给一页纸加
再多的 ground、density、header，也不会变成合成波或漫画。所以 v1.1 补的是词表
的另一端，而不是继续加轴。

| id | 名字 | 材质 | 适合 |
| --- | --- | --- | --- |
| `graphic` | 分镜 | 硬黑白 + 信号红 | 漫画、惊悚、动作 |
| `synth` | 合成波 | 深紫黑 + 品红 | 合成波、赛博都市、霓虹恋爱 |
| `terminal` | 终端 | 近黑 + 磷光绿 | 黑客、战术、科幻终端 |
| `ember` | 余烬 | 沙色 + 焦橙 | 沙漠、公路、末世 |
| `tide` | 潮汐 | 冰蓝 + 深海军蓝 | 海洋、太空、冷静科幻 |
| `candy` | 糖果 | 胭脂粉 + 糖果品红 | 恋爱、喜剧、校园、可爱 |
| `moss` | 青苔 | 鼠尾草纸 + 深绿 | 奇幻、森林、冒险 |

连同原有的 `paper`/`night`/`neon`/`ink`，现在是十一种材质，每一种的亮/暗两套
都不同；亮色页也带材质（淡紫、淡沙、淡蓝、淡粉、淡绿），不再只是白纸加一个
accent。`StageMood` 的注释写明它们是**材质，不是题材判断**：任何故事都可以选
任何一页。`RoleplayStageTest` 有一条 distinctness 断言，防止下一次「加一个
mood」变成同一页的第五个名字。

**强调色**从六个扩到十一个（`violet`/`magenta`/`tangerine`/`lime`/`azure`）。
暖纸页配紫罗兰或青柠信号是另一页，不是换个颜色；每一对亮/暗值仍然要对**所有**
mood 的两种方案过 3:1（`RoleplayStageTest` 穷举），所以新增一个 accent 的代价
是重新测完所有页面，而不是加一个色值。

**选择器也要能看见颜色。** 场景设定的配色行现在有标题（`scene_stage_mood`），
每个 chip 带一枚三色条（页面背景 / 第二底色 / accent），按当前亮暗方案解析。
十一个名字本身不说明任何事；让用户在点开每一页之前就看到它是什么颜色，是这次
扩充的一半。

**边界没变**：还是同一批 `StagePalette` 字段、同一套 WCAG 校验、同一条
`normalize` 回退；没有 hex、没有新轴、没有把画笔交给 agent。这不是「更多样式」
的胜利，是「更宽的材料」的胜利——仍然由 App 设计、由校验兜底、由用户选择。

---

### 3.8 材质、装帧、字级、页脚与书架（v1.2，2026-12-01）

v1.1 把色板从 4 扩到 11，但页面仍然是「一块纯色 + 文字」。v1.2 补的是页面作为
**物件**的另外四层，仍然全部是 App 预设、封闭词表、场景设定里可选：

| 轴 | 值 | 感知 |
| --- | --- | --- |
| `texture` | `none` / `grain` / `halftone` / `scanline` / `ruled` / `grid` | 纸纹、网点、扫描线、横线本、网格 |
| `sheet` | `edge` / `page` / `panel` | 通栏、桌上的纸页、漫画格 |
| `title` | `quiet` / `display` / `stamp` | 阅读大小、大字开场、印章标签 |
| `footer` | `none` / `running` | 无、页脚题名 |
| `ornament` | + `asterism` / `wave` / `star` / `square` | 转场从 4 到 8 |

**纹理为什么不需要重新证明对比度。** 纹理只使用 `background` 和 `surface`（`ground`
的两个端点），或者它们的混合，不引入第三种颜色。`RoleplayStage.validate` 已经分别
测过 text-on-background 与 text-on-surface；文字亮度不可能落在两个背景亮度之间而同时
保持 4.5:1，因此任何 bg↔surface 的混合都不会低于两端中较小的那个。`accent` 只允许
出现在页边、页框和装饰这些文字不会覆盖的区域。实现是 `drawWithCache` 的 Canvas：
grain 是确定性点阵，halftone 是交错点阵，scanline / ruled / grid 是线；点数组按尺寸
缓存一次，不是每帧重建。

**装帧是 `ScenePageFrame`。** `page` 用 `surface` 作桌面、`background` 作纸页，
12dp 边距、发丝框和极轻阴影；`panel` 用 8dp 边距、2dp accent 方框，像漫画格。
它只移动页面的边，文字仍然落在 bg/surface 上。平板上帧宽度封顶 `ChatMeasure`，正文
仍按 `ReadableMeasure` 居中；页脚 `running` 是场景标题，在会话页的页框下方、状态条
上方（预览卡内它在页面底部），**不是假页码**（会话不分页，数字会是谎言）。`title`
只改页眉标题，字号由 App 的型阶
给出：`display` 用 `displaySmall`，`stamp` 用 `titleMedium` + 2sp 字距 + 1dp accent 框。
这些都在 393×851 亮/暗、同机 1.5× 和 1280×800 上验证过。

**封面与书架不改存储。** 场景选择器的第三种呈现 `shelf` 用同一份 `SceneCard` 列表，
把每张卡画成一本封面：场景自己的 palette、texture、typeface 和名字首字/首字母
monogram；没有 stage 的卡用中性封面，不假装一个场景没有的色板。首页「场景」行的彩色
书脊从**已经加载到首页的** `conversations.sceneJson` 取前四个场景的 palette，不扫工坊
目录——首页不能为了装饰做文件扫描。两者都只读；书架只是同一列表的第三种排版，
选中/开始仍是原路径。

**没有新能力。** texture/sheet/title/footer 仍是 `sceneJson.stage` 的显示字段，
`renderScene` 不渲染它们；书架与书脊只读，`ScenePickerLayout` 只影响呈现；没有 hex、
px、图片、WebView、每场景强制亮/暗。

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
2. **页脚与标题字级已做（v1.2）**：`footer` 的 running 题名与 `title` 的 quiet/display/
   stamp；页码仍不做，因为会话不分页，数字会是谎言。
3. **多语言的版面**：同一套词表在英文/中文下的换行与题记长度是否要分别校验（现在共用
   字符数上限）。

---

## 7. 验收

- 引擎：`RoleplayStageTest` 覆盖每个词表的 normalize / validate / describe、未知值回退、
  `rp_format` 文本，以及色板的 distinctness；`RoleplayFrontTest` 覆盖卷首的归一化、上限、
  不回声、不进 prompt 与 codec 往返；对比度测试穷举 mood × accent × 方案，ground /
  texture / sheet 不引入新的文字颜色。
- App：`SceneSkinTest` 覆盖 ground/density/header/placement、texture/sheet/title/footer
  的解析与回退、间距顺序；`RoleplayPreviewToolTest` 覆盖三个视图的尺寸与方案、渲染顺序、
  预算顺序、词表严格性与图片进入请求；`ScenePageRenderHostTest`（instrumentation）用真实
  activity 渲染亮/暗两页，断言封顶尺寸、非空白且两套方案确实不同，并写出样本。
- 设备：393×851（1080×2340 @440）、同机 1.5× 字体、1280×800，亮/暗；场景设定
  对话框的预览随 chip 变化；卷首、题版页头和页头状态条在会话页与预览里位置一致；
  提案预览页与创建后的页面一致；v1.1 抽查了墨、合成波、分镜的预览与配色行；
  v1.2 验证了 scanline 纹理、panel 页框、display 标题与 running 页脚在手机亮/暗、
  1.5× 与 1280×800 下的排布，以及书架三视图和首页彩色书脊。
- 文案：`scene_stage_*` 的每个新轴、十一个 mood、十一个 accent、四个新转场、
  三种书架视图、纹理/装帧/标题/页脚的名字 / 预览示例均在两条语言里。
