# App 视觉世界：构图轴、图标语言，与「纸页文书」世界

> **状态：方向已定（2026-12-08），P0 原型已落地（未随版本发布）。** 所有者看过
> 三套内置皮肤的真机截图后判定「都是简单的换色」，要求**不改功能**的前提下让
> App 风格完全不同，并明确指出图标这类元素也要随风格变化。本文回答三件事：
> 为什么现有皮肤机制必然读成换色、一个「世界」应由哪几条轴组成、第一个世界
> （A 纸页文书）怎么落地。§8 是 P0 的落地记录与真机证据。
> 三稿草图见同目录 PNG（`world-a-page.png` / `world-b-console.png` /
> `world-c-feed.png` / `icon-worlds.png`；由 `build/design-directions/` 的 HTML
> 渲染，只用来说方向，不是实现路径）。
> 前作与原则：[app-skins.md](app-skins.md)（三套皮肤，同日落地）、
> [rp-visual-range.md](rp-visual-range.md) §0「维度可以加，参数不能给」、
> `docs/08-port-philosophy.md` §1.8。

---

## 0. 结论先行

1. **问题不在配色，在构图。** 现有三套皮肤只覆盖了感知权重的最后一层（颜色）、
   以及第三层的边角（圆角/间距/材质）。版式、字阶、图标、表面语法全程不变，
   因此三套皮肤是**同一张版式的三种印色**。（§1 有机器可核对的证据。）
2. **一个「世界」= 五条轴一起换**：构图、字阶、图标语言、表面语法、颜色。
   继续在既有轴上加值（第 4 套配色）会被 `app-skins.md` §2 的排序测试和这次
   反馈双重否决。
3. **第一个世界是 A「纸页文书」**：报刊/文书的构图与字母表，最贴 inhuman
   「私有智能体工作台」的定位，且感知差异最大。B「仪表日志」留作第二世界；
   C「消息流」等于换产品人格，在 A/B 验证前不做。（§3）
4. **工程路径是接缝 + 数据，不是复制页面**：先把首页/对话/输入区的组合抽成
   slot（默认实现 = 当前实现，像素零变化），再让世界提供自己的实现；图标走
   `LocalWorkbenchIconSet`；字阶允许世界覆盖但受机检规则约束；颜色仍然只选不造。
   （§4）

---

## 1. 为什么「换皮肤」读起来就是换色

2026-12-08 的复核在代码上逐条核过：

1. **App 层没有任何界面组件读 `LocalWorkbenchSkin` 改变构图。** 全仓只有
   `SettingsScreen`（皮肤行的选中态/预览）和 `MainActivity`（状态）读它；
   `ChatScreen` / `ConversationsScreen` 一次都没有按皮肤分支。
2. **字阶被明确冻结。** `workbenchTypography` 只换 face：字号、字重、行高一律
   保持 `InhumanTypography`（`Type.kt` 的 16/26 正文、20/26 标题……）。
3. **皮肤能动的 token 是七个**：底材 × 强调色（已过检配对）、空页材质、Material
   `Shapes`、`WorkbenchCorners`、`WorkbenchSpacing`、发丝线 alpha、网格步长。
   其中圆角与 ±几 dp 的节奏在整屏截图里被大面积背景稀释（app-skins.md §2 自己
   记过第一轮「看不出任何改动」的教训）。
4. **图标一个都不动。** 17 个文件、118 行 import、约 60 个图标全部来自
   Material 默认集。

所以三套皮肤的差异 = 印色 + 圆角 + 几 dp + 一张字体脸。感知风格的权重排序是：

> **构图与节奏 > 字阶与阅读声 > 表面语法（面/线/气泡/卡片）> 图标与装饰 > 颜色**

现有机制只动了最后一项。**要「看起来完全不同的 app」，必须加构图轴和图标语言轴。**

---

## 2. 一个「世界」的五条轴

| 轴 | 内容 | 现在的皮肤 | 世界必须提供的 |
| --- | --- | --- | --- |
| **构图** | 页面由什么组成、按什么顺序排、栏宽与对齐 | 无 | 首页刊头/入口行/会话行、对话页眉/回合框架/操作行、输入区外壳 |
| **字阶** | face + 字号 + 字重 + 行高 + 字距的完整映射 | 只有 face（Manuscript） | 整套 type scale，受 §4.3 规则约束 |
| **图标语言** | 同一批命名图标的笔画/几何/填充风格 | 无（Material 默认） | `WorkbenchIconSet` 的整套值 |
| **表面语法** | 面/线/气泡/卡片/投影/材质 | 圆角 + 材质 + 发丝线 alpha | 用规则还是用面、有没有填充、分隔方式 |
| **颜色** | 底材 × 强调色 | 有（只选不造） | 仍是已过检配对，选中即写回 |

用户只选**世界名**；世界内部的颜色/材质/节奏行仍可微调（沿用 app-skins.md §0.1
「选中即写过去」的机制）。场景页的 stage 优先于 App 世界，重叠区域以 stage 为准。

---

## 3. 三个候选世界与决定

### A「纸页文书」— 基准世界

![A 纸页文书](app-composition/world-a-page.png)

- **母题**：一本印出来的工作志。报刊刊头、目录、版心、引文块、脚注、书写线。
- **构图**：首页 = 报头（serif 大字 + 双线）+ 期号行 + 目录条目 + 带指号的会话目录；
  搜索退成一条下划线行。对话 = 页眉（eyebrow + 大标题 + byline，回合数在眉线里）+
  无气泡版心；工具/用量/操作降为脚注；用户发言是左侧朱红竖线的引文块；输入区是
  一条书写横线 + 文字「发送 →」。
- **字阶**：display/title/正文衬线，chrome 与元数据保持等宽；正文 17–18sp、行高
  1.8 左右；靠尺寸、栏宽、字距拉层级，不靠色块。
- **图标语言**：刻版细线（1.15、直端点、无填充）；能读成字的地方用文字。
- **表面语法**：没有圆角盒子——只有线、留白、竖线和双线；图版（图片）是唯一有边框的东西。
- **颜色**：暖纸 × 余烬（现有 Warm × Ember；如需更冷可换 Slate，仍是已过检配对）。
- **代价**：正文衬线需要 CJK 覆盖（见 §7）；代码块/表格必须保留技术字体（sans/mono），
  否则表格和代码会读坏。

### B「仪表日志」— 第二世界

![B 仪表日志](app-composition/world-b-console.png)

- **母题**：飞行记录器。状态行、gutter、日志流、分区标题、键位提示。
- **构图**：首页 = 顶部状态行 + `›` 搜索 + `SYS`/`CONVERSATIONS` 分区 + 日志行
  （左栏 mono 时间戳）+ 底部常驻状态栏。对话 = session 状态行 + 等宽会话名 +
  `▸ tool` 上报块 + 按 gutter 排的 YOU/ASSISTANT 日志 + 上报行 + 键位提示 + `›` 输入区。
- **字阶**：chrome 全等宽，正文保持无衬线（保证中文可读）。
- **图标语言**：2dp 栅格上的仪器几何，方端点、方镜头、方头像。
- **颜色**：墨夜 × 苔绿（Night × Moss，已过检）。
- **代价**：密度最高，大字号下要专门适配；键位提示在纯触屏上可能误导，需要文案层处理。

### C「消息流」— 不做（至少现在）

![C 消息流](app-composition/world-c-feed.png)

- 大标题 + 头像 + 圆角气泡 + FAB，最熟悉、最像主流聊天 App。
- 它不是「inhuman 换风格」，而是「把 inhuman 换成另一个产品」：会丢掉私有工作台
  的辨识度，也偏离 `docs/13-product.md` 的自我描述。记为否决项，不进入实现队列。

### 图标语言对照

![三种图标语言](app-composition/icon-worlds.png)

同一批 16 个动作，三个世界各一套：A 刻版细线、B 仪器几何、C 圆润填充。这是本次
反馈里最明确的一条——**图标必须属于它所在的世界**，不能一套 Material 走天下。

### 决定

**A 先做；B 作为第二个世界留待 P1；C 不做。** 理由：A 在不动信息架构的前提下把
构图、字阶、图标、表面语法全换掉，感知差异最大且不丢产品定位；B 与现有
Instrument 皮肤的世界设定同源，但实现上最省、观感偏终端玩具；C 换的是人格。

---

## 4. 机制

### 4.1 世界选择器

`WorkbenchSkin` 从「皮肤」升级为「世界选择器」：新增 `Page` 枚举值，每个世界声明
自己的 `composition`、`icons`、`typography`、`surfaceGrammar` 与颜色配对。现有三套
皮肤映射到 `composition = Workbench`，默认值逐值不变（`WorkbenchSkinTest` 继续钉
默认即原状）。存储不新增键：`theme.skin` 已存字符串，未知值回退 Workbench。
设置页皮肤行加第四项，`SkinSwatch` 用目标世界自己的 token 画（圆角 + 发丝线 +
字形 + 一枚图标 + 一条版式线），与 `ScenePreviewCard` 同一条「预览不许承诺不出现
的页面」。

### 4.2 图标

`:core/design` 新增：

- `WorkbenchIconSet`：一组**命名槽**（`Back`、`Search`、`More`、`Add`、`Settings`、
  `Folder`、`Person`、`Attach`、`Send`、`Stop`、`Mic`、`Copy`、`Retry`、`Delete`、
  `Warning`、`Tools`、`Play`、`Pause`、`Upload`、`Download`、`Lock`、`Edit` …），
  每个槽是 `ImageVector`。
- `LocalWorkbenchIconSet`：由 `InhumanTheme` 按世界提供。
- 默认集包一层 Material：**未收编的槽在迁移期继续回退 Material**，收编一个换一个，
  行为零变化；迁移期在测试里显式记录「本世界仍回退 Material 的槽清单」，避免
  「看起来换完了其实没有」。
- 图标以 `ImageVector` 代码持有，不读资源 XML、不动态套色——颜色仍由 `tint` 决定，
  对比度保证不变。

### 4.3 字阶

`workbenchTypography` 从「只换 face」改为「世界提供完整 type scale」。约束（全部
可机检或已在 CI 里）：

- 正文最小 16sp；标签（label 系列）保持 mono；行高 ≥ 1.35×；
- `ReadableMeasure` / 900dp 转录宽 / 560dp 用户气泡这些 measure cap 不变；
- 用户字体缩放照旧生效，世界不得固定 fontSize；
- 场景页 stage 的字体覆盖仍然赢。

### 4.4 构图接缝

先抽 slot，默认实现 = 当前实现，**要求像素零变化**（同一 AC、同一数据）；Page 的
实现只换组合，不碰状态、回调、approval、工具调用与任何请求路径。首轮接缝：

| slot | 文件 |
| --- | --- |
| 首页刊头（含 wordmark/入口行动作） | `ConversationsScreen.kt`（`HomeHeader`） |
| 首页入口行（场景/工坊） | `ConversationsScreen.kt`（`SceneEntryRow`/`WorkshopEntryRow`） |
| 会话行 | `ConversationsScreen.kt`（`ConversationRow`） |
| 对话顶栏 | `ChatScreen.kt`（top bar） |
| 回合框架（助手/用户行的容器与标签、操作行） | `ChatScreen.kt`（`MessageBubble` 外层） |
| 输入区外壳 | `ChatScreen.kt`（`Composer` 外层，`ChatBottomBar`） |

不放进接缝的东西：工具调用行、建议 chip、审批对话框、场景页——它们是功能语义的
容器，世界只改它们的**外框样式**，不改内容与顺序。

### 4.5 场景与世界的边界

沿用 app-skins.md §5：场景页形状与密度不读世界，`SceneTheme` 覆盖照旧赢。App 世界
只作用于聊天壳（首页、普通对话、设置等 App 面）。

---

## 5. 验证

- **默认即原状**：Workbench 世界的每个 token 逐值等于今天（`WorkbenchSkinTest`）。
- **真机矩阵**：三世界 × 明暗 × 手机 1080×2400 / 平板 1800×2880 / 方形 1800×1800，
  截图 + 亮度断言；每个世界必须画出自己的底色与版式特征（像素采样）。
- **对比度**：`PaletteContrastTest` 一行不改，继续覆盖全部 family × palette × scheme。
- **字号**：1.0 与 1.3 字号各跑一遍，输入区与列表行不得裁切。
- **字库**：Page 世界正文衬线的 CJK 覆盖检查（内置子集 vs 系统 serif），缺字回退
  必须在真机上抽查（中英混排、生僻字、emoji）。
- **验收标准**：真机上一眼能说出「这是另一个 app」；**不得以「找不同」级别为达标**
  ——这是 app-skins.md 第一轮已经付过学费的教训。

---

## 6. 不变 / 拒绝

- 不改功能、能力、权限、schema、请求与缓存前缀；世界仍是纯显示状态，不进转录。
- 不造颜色（只能选已过检的 family × palette）；不做 HTML/WebView 皮；agent 不画皮；
  不做会话级世界；背景图与更多动效仍然留白。
- C「消息流」不做（换产品人格）；在既有配色轴上继续加第 4 套皮肤也不做（§0.2）。

---

## 7. 未决

1. **Page 是否成为默认世界**：先保留 Workbench 默认，A 验收后由所有者定。
2. **正文衬线的字库方案**：内置子集（当前子集为场景页生成，需核对覆盖率）/ 系统
   serif / 扩充子集（APK +N MiB）/ 正文回退 sans——四个选项要有真机样张再定。
3. **文案随世界变化**：A 把「发送/重答/复制」做成文字按钮，这是显示层变化；
   要不要给世界一个 `labels` 轴，还是仅限图标换形、文案共用，需定。
4. **B 世界是否与 A 同批做**：按“一个世界验收完再加下一个”的节奏，B 排 P1。

---

## 8. P0 落地记录（2026-12-08）

**落地范围**：首个世界 A「纸页文书」的首页、对话、输入区与图标语言；行为、状态、
回调、请求、权限与 schema 一律未动。

### 8.1 代码

- `:core:design`
  - `WorkbenchSkin.Page`（第四项；颜色 = Warm × Ember，材质 None）；
    `WorkbenchComposition { Workbench, Page }`、`workbenchComposition(skin)`、
    `LocalWorkbenchComposition`（由 `InhumanTheme` 提供）。
  - Page 的 rhythm / corners / shapes / hairline / grid 值（纸面：更疏、更方、
    发丝线 0.72、网格 72dp）。
  - `pageTypography`：完整衬线字阶（display 到 body；17/31 正文、行高 1.82），
    labels 保持 mono；`WorkbenchSkinTest` 新增「只有 Page 改构图」与
    「纸页字阶守规则」两组断言；默认 Workbench 逐值不变。
- `:app`
  - `ui/common/WorkbenchIcons.kt`：`WorkbenchIcon` 21 个命名槽、
    `WorkbenchIconSet`、`StockWorkbenchIcons`（Material 兜底）、Page 刻版图标集
    （24dp / 1.15 线宽 / 直角端点 / 无填充）、`workbenchIconSet(skin)`、
    `LocalWorkbenchIcons`；`WorkbenchIconsTest` 钉住「未收编槽清单为空」和
    「默认三世界逐值等于 Material」。
  - `ui/page/PageWorld.kt`：报头（masthead + 双线 + 服务行）、对话文档头
    （眉线/大标题/byline/双线）、下划线搜索行、blockquote 竖线、段落小标签、
    单双线组件。
  - `ConversationsScreen`：按构图选报头/搜索行；Page 下隐藏 FAB（报头已有
    新建，同一个动作不出现两次）；场景/工坊/归档/更多图标走世界图标。
  - `ChatScreen`：按构图选文档头/栏顶栏；用户消息改为左侧朱红竖线的引文块
    （标签左对齐）、助手行去状态点；输入区改为双线 + 书写线（无盒子），
    Page 下发送是文字「发送」；复制/重答/回退/wire/附件/语音/发送/停止图标
    走世界图标。标题仍可点开模型选择（byline 尾部加了下折号提示）。
  - 设置页第四枚皮肤 chip（`settings_skin_page`，中英双语）、body 文案更新。
- 场景页：不变。`SceneTheme`/stage 仍覆盖在 Page 之上。

### 8.2 真机证据（`build/page-proto/`，不入库）

小米平板 1800×2880 原生窗口 + `wm size 1080×2400` 手机窗口：

- `settings-skins-page.png`：四枚皮肤 chip 与「纸页」选中态；
- `home-page-native.png` / `chat-page-native.png`：原生窗口下的报头首页与
  文档式对话（截图时真机已切换为 Page，标题点按仍可打开模型选择——byline
  尾部有下折号提示）；
- `home-page-phone.png` / `chat-page-phone.png`：1080×2400 手机窗口，无裁切；
  Page 下报头已有「新建」，因此 FAB 隐藏（`prefersFabForPrimaryAction() &&
  !pageWorld`），同一个动作不出现两次；
- `home-page-dark.png` / `chat-page-dark.png`：深色方案下纸面、衬线、blockquote
  竖线与刻版图标仍成立；
- `home-page-large-font.png` / `chat-page-large-font.png`：系统字号 1.3 下
  报头、列表行、输入区不裁切；
- `home-page-square.png` / `chat-page-square.png`：1800×1800 方形窗口（单栏，
  报头与版心不溢出）；
- `home-page-wide.png` / `chat-page-wide.png`：2560×1800 双栏窗口（报头横贯
  顶部，左侧信息栏继承衬线字声，右侧列表与对话版心正常）；
- `home-page-restored.png` / `home-page-restored-after-matrix.png`：复位后回到
  原生窗口，数据未动；
- `settings-page-header.png`：设置页的纸页头部（眉线 + 衬线标题 + 下划线搜索行）
  与折页标题（裸编号 accent + 衬线大标题）；`settings-page-skins-eyedropper.png`
  是同一页滚到皮肤行时的样子；
- `home-page-wide-railed.png`：双栏首页的信息栏去掉了填充面板与网格，成为纸页
  的一列（此前是 Workbench 的 panel + grid）；
- `secondary-workspaces.png` / `secondary-assistants.png` / `secondary-files.png`：
  二级页面的共享头部 `BenchScreenHeader`（返回/动作行 + 衬线标题块 + 双线），
  文件页的搜索在纸页下也是下划线行；工作台世界走同一个组件的原顶栏分支，
  顺序与之前一致（文件页：栏、搜索、发丝线的历史顺序由 `bottom` 参数保留）；
- `dialog-page-model.png`：纸页世界的对话框（模型选择器）——方角、发丝线边框、
  页面底色、衬线标题与正文；工作台世界仍走 Material `AlertDialog` 原样；
- `form-settings-chips.png`：纸页的标签/筛选项（方角描边、选中 accent）与布局偏好；
- `form-dialog-model.png`、`form-dialog-schedule.png`：纸页对话框里的表单——
  方形开关、方角标签、以书写线取代描边盒的输入行。`form-dialog-schedule` 里
  仍有一处 Material 填充 `TextField` 与时间选择胶囊未收编（见 §8.3）。

**验证方式与教训**：驱动脚本沿用 `verify-skins.ps1` 的规则——每步先由
uiautomator dump 证明状态（Page 下首页服务行是文本按钮、对话页有「对话」
眉线），再截图；`wm size` 覆盖与 `font_scale` 均在脚本里复位。

- `serif-fallback-check.png`：`.md` 文件预览（纸页对话框）里的 GB2312 之外
  生僻字、扩展 B 字符与 emoji——都由系统字体回退渲染，没有豆腐块；
- `scene-composer-page.png`：内置示例「拾光」在纸页下的场景输入区——台词 /
  动作 / 剧情 / 清除 四个方角标签与书写线输入区共存，不重叠。
- `largefont-assistant-editor.png` / `largefont-prompt-editor.png`：1.5× 字号下的
  助手编辑器与系统提示词编辑器——预览是发丝线方框，编辑器是书写线，操作按钮与
  正文都没有被挤掉；
- `normal-assistant-editor-page.png` / `normal-assistant-editor-workbench.png`：
  同一个助手编辑器在两个世界——纸页是方角纸片 + 发丝线预览框，工作台仍是原来的
  圆角对话框 + 填充圆角预览框（默认世界未动）；
- `display-page-restructured.png` / `display-workbench-restructured.png`：设置
  「布局与配色」重组后——五个分组（窗口 / 皮肤 / 配色 / 深浅 / 底材），每组
  「小标题 → 选项 → 一句说明」；三处重复的免责声明收成组末一条；深浅从配色
  下方游离的选项变成独立分组。1.5× 下同样成立（`display-page-1.5x.png`）。

**单测**：`:app:testDebugUnitTest` 932 个用例、`:core:design` 11 个用例全绿
（含新增 `WorkbenchIconsTest` 与 `WorkbenchSkinTest` 的构图/字阶断言）。

**四皮肤矩阵**：`tools/verify-skins.ps1` 已扩到工作台/手稿/仪器/纸页四套
（`page` 的 chip 间距指纹 133px，真机实测；页世界地面按 Warm 纸 `F3EFE5`
断言，与工作台同族），原生窗口 + `1080×2400` + `1800×1800` + 深色与恢复
全部跑通（exit 0）。脚本同时修掉一处校准缺陷：纸页与仪器的指纹只差 2px，
旧逻辑会「以为已经选中」而根本不点；现在要求**本次调用至少点过一次**才认指纹。

### 8.3 待办（标 ✓ 的已落地）

1. ✓ 弹窗、表单与图标的纸页化已全部落地：`BenchAlertDialog`（78 个调用点）、
   `BenchOutlinedTextField`（61 个，含 String/TextFieldValue 两重载）、
   `BenchFilterChip`（95 个）、`BenchSwitch`（4 个）通过 import 别名切换，
   调用点零改动；`WideDialog` 与定时运行的内容框、时间选择同样已纸页化。
   工作台分支一律委托原 Material 组件，默认世界不动；
2. ✓ `SkinSwatch` 的 Page 预览已改为报头双线与文字线，不再是圆点；
3. ✓ 场景 composer 的人机检查（真机）：内置示例「拾光」在纸页下输入时，
   台词/动作/剧情/清除 chips 与书写线输入区共存、不重叠，见
   `scene-composer-page.png`；
4. ✓ `verify-skins.ps1` 扩到四套皮肤（`page` 的 chip 指纹 133px，真机实测；
   页世界底色按 Warm 纸 `F3EFE5` 断言），原生/手机/方形/深色全部通过；
5. ✓ 衬线回退真机抽查：`.md` 预览里 GB2312 之外的生僻字、扩展 B 字符与 emoji
   都由系统字体回退渲染，没有豆腐块，见 `serif-fallback-check.png`；
6. ✓ 应用内 Material 图标收编：`benchIcon(icon, fallback)` 让工作台返回原图标、
   纸页返回刻版图标；47 个图标名、15 个文件批量替换；场景页与 Moments 页
   保留自己的语言；
7. ✓ 底部弹层（聊天菜单、新建面板、消息操作）纸页下方角 + 页面底色；
8. ✓ 聊天工具折叠段纸页下改发丝线分隔；文件列表行改发丝线行（无填充卡片）；
9. ✓ 双栏信息栏改为纸页一列（无填充面板/网格）。

**下一版入口**：超大字号下设置页/助手编辑器少数长文本控件的观感复查。场景页与
Moments 的既有语言不属纸页范围。B Console 仍是 P1。
## 9. 第二个构图世界：B「控制台」（仪器，原型已落地）

纸页之后，仪器不再只是换色/圆角/节奏的皮肤：它现在有自己的构图
`WorkbenchComposition.Console`，由 `workbenchComposition(Instrument)` 选中。
边界仍是不变能力、不改 schema、不改请求；只换家具。

- **字体**：Console 改用 **Cascadia Mono**（Cascadia Code 家族的无连字等宽版），
  随包 `app/src/main/res/font/cascadia_mono.ttf`（OFL 1.1，见
  `app/src/main/assets/THIRD-PARTY-NOTICES.md`）。Consolas 是微软专有字体，
  不能放进 APK；Cascadia 是同一团队为终端做的开源后继者，气质最接近。
  由 `InhumanTheme(consoleFace = …)` 从 app 层注入，`core` 只认 `FontFamily?`；
  缺字体时回退平台 mono，不会静默失去声音。
- **排版**：`consoleTypography` —— 全字阶等宽，比阅读字阶更小更紧：
  正文 14/22、标签 12/16、track 0.6；CJK 回退系统字体。分派在
  `workbenchTypography` 里，工作台与手稿的字体路径不动。
- **图标**：同一张刻版路径表按参数复用（`engravedOverrides`）：Page =
  24dp / 1.15 / butt，Console = 22dp / 1.35 / square。两种刻法是同一语言的
  两档，新增一个图标两边自动都有；`WorkbenchIconsTest` 断言两套互不相同、
  Console 无槽借用 Material。
- **构图**：首页是状态栏 `INHUMAN // SESSION LOG` + `+ NEW` + 方括号动作行 +
  硬分线 + 索引行；对话是 `CH / 标题` + 模型行 + `你 >` / `助手 >` 说话人 +
  `> INPUT // READY` 提示条 + 方角输入区；设置是 `SETTINGS / [ CONFIG ]` +
  `> ` 搜索行 + 等宽折页；二级页是方括号动作 + 单标题紧凑栏；弹窗与表单沿用
  「印刷/仪表」共用的方角发丝线容器，文字自动随等宽字阶走（`!= Workbench`
  统一成 printed 分支）。
- **仪表化细节**：页面标签在 Console 下变成 `[ 标签 ]`（`PageLabel` 的 console
  分支）；开关不再画轨道，直接读成 `[ ON ]` / `[ OFF ]`（`WorkbenchSwitch`
  的 console 分支，`BenchSwitch` 对两个构图世界都委托它）；提示条与分线都是
  仪表级的 0.80 硬线。
- **日志行**：对话列表改用 `itemsIndexed`，日志事实（`#001 / 11:59 / USR|AI`、
  时间来自 `messages.createdAt`）直接放在每条消息的说话人行里，不占左侧列；
  行号来自列表现有顺序，不改变任何分组或存储。竖线只剩一条画在正文左缘
  （`drawBehind`，8dp 内边距）——曾经占据 58dp 的日志槽被手机用户判定为
  「为主题牺牲太多」，列去掉之后正文宽度回到纸页水平。窄窗口下时间省略，只留
  `#号` 与频道。
- **输入区仪表化**：书写线上方一条 `> INPUT // READY` 提示条；发送在纸页的
  “字按钮”基础上改为 `[ SEND ]`；Console 下附件入口是 `[+]`。
- **裁切标记**：Console 的对话框（`BenchAlertDialog` 与 `WideDialog`）四角画
  L 形 crop marks（新的 `Modifier.consoleCropMarks`，core/design 共享），
  像压印纸的裁切线/仪表面板的安装爪。- **回合索引进页头**：原先对话顶部 `回合 6/7` 的整条 chip 行取消，改为页头
  右侧的紧凑读数（Page 是等宽小字，Console 是 `[ 6/7 ]`，Workbench 是文本
  按钮）；只有沉浸模式隐藏页头时，才保留那条兜底条。跳转行为、数据与
  `chat_turn_position` 文案不变。
- **不影响默认世界**：工作台与手稿仍在 `WorkbenchComposition.Workbench`；
  纸页回归截图 `build/page-proto/page-regression-home.png` 与实际入口动作
  一致。证据（原型，可复现）：`console-home.png`、`console-chat.png`、
  `console-settings.png`、`console-toggle.png`、`console-dialog.png`（本目录，
  与 §8.2 同一规则）。

**收尾记录（Console，2026-12-09）**：

1. ✓ 日志栏（行号/时间/频道槽 + 连续竖线）、`> INPUT // READY` 提示条、
   `[ SEND ]`、`[+]`、`[ MIC ] / [ STOP ]` 方括号动作、对话框四角裁切标记；
2. ✓ 首页标签在 Console 下改为方括号频道标签（`[ 对话 ]`、分组 `[ 今天 ]`
   由 `ConversationGroupHeader` 的 console 分支绘制），行号索引与 `>` 搜索行
   沿用；场景/工坊两张入口卡仍是“标题 + 副标题 + 右侧动作”的既有语法，
   它们不是会话行，保留可读性更划算；
3. ✓ 回合读数从横条移入页头右侧（Page 文字、Console `[ 6/7 ]`、
   Workbench 顶栏按钮；沉浸模式保留兜底条），两张真机证据在
   `turn-readout-page.png` / `turn-readout-console.png`；
4. ✓ `verify-skins.ps1`：Console 的 instrument chip 指纹实测仍为 135（设置页
   换构图后未漂移），四皮肤矩阵按原脚本重跑通过；
5. ✓ 全量测试：`:core:design` 12 条、`:app` 932 条全绿。

**纸页签名二批（2026-12-09）**：在原有报头/横线之外，纸页世界现在有
版心朱线（`pageBookRule`，沿视口左侧）、段首缩进两字（`MarkdownText(paragraphIndent)`）、
页脚居中页码 `— 6 / 7 —` 与页边朱印（`PageFooter`/`PageSeal`，报头右上角也有一枚）、
装订孔（`pageBindingHoles`）与回复首字抬升（`PageDropCap`：首段首字在行内放大，不产生悬挂缩进、不改变后续行左边界），纸的载体痕迹（`PagePaperGrain`：帘纹/横格线、四边泛黄的老化带、两道折痕；全部确定性程序绘制、只对 Page 构图生效）。焦痕与霉斑试过一版被判定不好，已移除。地面色断言因此改为采样页面中心（老化只发生在边缘），四皮肤矩阵仍绿；纯散文回复由 `PageProse` 画成横格纸：每行一条淡基线、段首缩进、首字行内抬升（有 Markdown 结构时仍走普通渲染）
其余段落回全栏）。全部只改构图与绘制，回调、状态和请求路径不变；工作台与手稿不进入
这些分支，场景页仍由场景自己的舞台接管。
**Console 屏幕化二批（2026-12-09）**：说话人改为日志通道标签 `[USR]`/`[BOT]`
（行号与时间仍在同一行）；输入上方变成真提示符 `> INPUT // READY`（忙碌时
`// RUNNING`）并带 1.1s 周期闪烁的块光标；输入区尾部与底部状态行都读
`consoleMeter` 的 ASCII 表（`[████░░░░] 49%`，未知值显示 `[········] --`，
不把「没测到」画成 0）；底部状态行 `-- INSERT --` / `-- RUNNING --` 右侧是
内存表与回合位置。全部只换显示，回落逻辑（未知/未上报）保持诚实。
**Console 着色与流式光标（2026-12-09）**：`ConsoleInk` 固定一套终端语义色——
绿色提示符、青色 `[USR]`、绿色 `[BOT]`、琥珀色 `[EXEC]`/内存表、红色 `[FAIL]`、
灰色 dim 元数据；顶部 `TTY0 / [ CONNECTED ]` 一行作为屏幕名，通道标签、
提示符、输入区与底部状态行都读这套颜色。流式期间回复末尾与空回复占位处
显示闪烁块光标 `▌` 加 `RECV`（`ConsoleTypingCursor`，900ms 周期）。
**Console 配色方案（2026-12-09，二改：整屏主题）**：`ConsoleScheme` 十三套完整终端主题——Terminal（默认，沿用仪器皮肤自身已检验颜色）、Phosphor、Amber、Solaris、GNOME、Ubuntu、Dracula、Nord、Gruvbox，以及 Solaris Light、GNOME Light、Ubuntu Light、Gruvbox Light 四套浅色。每套自带地面/面板/正文/分隔线与角色墨色；Terminal 的 ground 字段为 null（no-op 包装），所以默认仪器画面与 verify-skins 的地面采样不变。`ConsoleSchemeTheme` 只在 Console 构图里把整棵树包进 `MaterialTheme(colorScheme = palette.materialScheme(base))`，浅色方案同时切换系统栏图标明暗并在卸载时还原。`ConsolePaletteContrastTest` 对每套显式地面断言正文 ≥6.5、角色 ≥4.5、次要文字 ≥3.0。设置 → 显示 → 控制台配色切换，写入 `theme.console_scheme`。
**Console 屏幕化三批（2026-12-10）**：用户轮变成 shell 提示符行——`user@inhuman:~$ ` 用提示符墨色加粗等宽、正文等宽，不再有纸页引文竖线或气泡；工具结果行与展开后的调用行加频道标签 `[EXEC]`/`[FAIL]`（失败行用 error 色）；折叠区块在 Console 下改为 `[+]`/`[-]`、`[ summary ]` 与右侧横线的夹标，历史区块保留读者自己的展开状态；首页列表尾部生成 `-- SESSIONS NN --` 状态行与 `[ END ]`。
**Console 屏幕化四批（2026-12-10）**：共享页头 `BenchScreenHeader` 在 Console 下多一条 `TTY0 / [ CONNECTED ]` 状态行与规则线，文件、助手、工作区等页面统一成终端页头；三张列表（文件/助手/工作区）的每一行出现等宽行号列 `01`（工作区选中行显示 `>` 并用提示符墨色）；对话框在 Console 下是带 `[ DIALOG ]` 频道行、右端 `[ ESC ]`、四角裁切标记和 `>` 动作提示的面板；设置页顶部新增只读 `[ STATE ]` 面板（皮肤/调色板/模式/表面/控制台配色/配额/网络开关/构建号）。全部只改显示，正文宽度不变。
**Console 屏幕化五批（2026-12-10，风格层）**：非会话的 Console 页面叠加一层**显像管覆盖层**（`ConsoleCrtOverlay`：边缘暗角与四角取景框角标；扫描线试过一版，真机上被判为摩尔纹，已移除），只画在内容之上、不参与布局、不占宽度；共享页头改成双线框 `┌─ TTY0 ──── [ CONNECTED ] ─┐`；文件列表改用树形连接符 `├─`/`└─`（末行闭合）；索引列改成 `[01]` 形制；区块标签与通道标签带淡磷光（`Shadow`）；设置页 `[ STATE ]` 面板改成 `╔═ [ STATE ] ═╗ … ╰──╯` 双线框。会话页不加覆盖层（正文阅读优先）。
**Console 屏幕化六批（2026-12-11，收口）**：共享组件补齐——`ConsoleSpinner`/`BenchProgress`（`| / - \` 四帧 ASCII 加载态，替换首页/助手/场景墙/Moments/模型选择器/出图对话框的 Material 转圈）、`ConsoleFab`（方角 `[+]` 悬浮按钮）、`ConsoleSidePanel`/`ConsoleSideRail`（宽屏留白里的 `┌─ DISK ─` 只读读数：文件页、助手页、工作区详情）、`ConsoleTag`（会话里的 `[ QUEUED ]`/`[ INJECT ]`/`[ CONTINUE ]`/`[ ERR ]`/`[ ATTACH ]` 频道标签）。对话框动作在 Console 下变成 `[ 取消 ] [ 确定 ]`（`ConsoleDialogAction`，标签仍由调用方提供）。工作区详情页补齐 Console 分支：`user@inhuman:~/workspace` 面包屑、`DISK ::` 读数、`[ 路径 ]`/`[ 会话 ]` 标签、会话行号、错误 `[ ERR ]`，并在宽窗口用 `ConsoleSideRail` 显示详情读数。至此没有页面在 Console 下还是纯 Material 样式。
**未做**：手稿（抄本 C）尚未开始；更激进的 Console 方案（全屏 ASCII 边柱、宽屏分栏）待定，且以不压缩正文宽度为前提。

## 10. C「抄本」与纸页的差异化（为什么不会重复）

手稿若也做构图世界，风险是变成第二个纸页。分界不在颜色，在**家具**：

| | 纸页（A） | 抄本（C，手稿） |
| --- | --- | --- |
| 隐喻 | 印刷所的期刊 / 工作志 | 中世纪抄本 / 手抄书 |
| 结构 | 报头、署名行、栏线、脚注 | 宽页边、页边批注、首字下沉、朱红标题 |
| 导航 | 报头服务行 | 页眉书名 + 页码 folio、接续词 |
| 正文 | 现代衬线 17/31 | 古籍衬线、更大行距、段首缩进、朱红 rubric |
| 装饰 | 双线、hairline 脚注 | 花饰线、边注符号 |
| 颜色 | Warm 纸 + Ember | Parchment + 棕墨（它本来就有） |
| 图标 | 刻版规则 24 / 1.15 | 羽毛笔/边注风格（复用 `engravedOverrides` 参数） |

这三件家具（页边批注、首字下沉、页码）必须同时在场，抄本才不是“第二个纸页”。
实现成本与 Console 同量级，模式已经验证，照抄即可。
