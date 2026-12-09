# App 皮肤：三套命名预设，轴在颜色之外

> **状态：已实现（2026-12-08，未随版本发布）。** 三套皮肤（工作台 / 手稿 / 仪器）、
> `core/design` 的 token 机制、Settings → 10 / 显示 的皮肤行与预览小样、
> chrome 圆角字面量审计、`WorkbenchSkinTest` 与 `tools/verify-skins.ps1`
> 真机矩阵均已落地。**未做且明确拒绝**的见 §7：HTML/WebView 皮、agent 画皮、
> 每会话皮肤、背景图与动效、把颜色捆进皮肤。
> 前作与原则：[rp-stage-authoring.md](rp-stage-authoring.md) §2/§9、
> [rp-visual-range.md](rp-visual-range.md) §0/§2、`docs/08-port-philosophy.md` §1.8。
>
> **2026-12-08 复评（同日）：所有者判定三套皮肤仍是「简单的换色」，并要求图标等
> 元素也随风格变化。** 复核结论：本文的轴只覆盖感知权重的颜色层与部分表面层；
> 版式、字阶、图标语言从未被换过，因此三套必然读成同一张版式的三种印色。
> 后续方向见 [app-composition.md](app-composition.md)（构图轴 + 图标语言轴 +
> 「纸页文书」世界）；本文的皮肤轴保留为**世界内的颜色/材质/节奏微调**，
> 现有三套映射为 `composition = Workbench`，默认值不动。


本文回答的需求是：「想做几套皮肤，不仅仅是简单的换一下配色。」
答案分三层：**可行**（先例就在本仓库——场景舞台系统验证过"封闭词表 × App 持数值
× 构造保证正确"这条路）；**皮肤不该动颜色**（§1）；**HTML/WebView 皮对内置皮肤
是每方都更差的选择**（§7）。实现按这三条落地。

---

## 0. 结论先行

1. **需求是主题商店级的：选一个皮肤，配色、UI 质感、字体整套换掉，像换了个
   app。** 实现按这个口径：皮肤 = 一个完整世界（已过检的底材 × 强调色配对
   ＋ 空页材质 ＋ 圆角尺度 ＋ 间距节奏 ＋ 阅读字声 ＋ 发丝线轻重），每个数值
   由 `core/design/.../WorkbenchSkin.kt` 持有，用户只选名字——
   `rp-visual-range.md` §2「维度可以加，参数不能给」在 App 层的平移。
2. **颜色是"只选不造"。** 皮肤从已过 `PaletteContrastTest` 的三底材 × 四强调色
   里选一个配对（`WorkbenchIdentity`），选中时把配色/底材两行带过去；两行仍在
   皮肤行下面，是"世界内的微调"。因此皮肤**不可能**引入一个对比度未检验的
   颜色，`PaletteContrastTest` 一行不改、继续覆盖每个组合。
3. **默认皮肤逐值等于皮肤机制存在之前的字面量**（含 Warm × Ember 配对）。
   一台从未打开过设置的设备，升级后一像素不动——由 `WorkbenchSkinTest`
   在 JVM 上钉死。
4. **场景页面保持自己的语言。** stage 子树的 MaterialTheme 覆盖照旧赢；场景侧
   形状与密度不读皮肤，「页面属于场景，工具的语言才是皮肤」（§5）。

### 0.1 决策记录：颜色进皮肤是所有者的否决

第一版实现坚持「皮肤不动颜色」（本文件曾以 §1 三条论证它）。所有者两次看过
真机效果后给出需求原意：**主题商店——配色与 UI 一起换，像换了个 app**。那三条
论证在事实面前不成立或可解：

- 「会漂移」→ 解法不是拒绝捆绑，而是**选中时写过去**：`setWorkbenchSkin`
  同时写皮肤、配色、底材三个键，两行始终显示真实状态，选中态永远说真话。
- 「会复制保证」→ 不成立：皮肤**选**已检验的配对，不复制任何色值。
- 「正中需求原意」→ 判断错误，已被所有者更正。

仍被拒绝的是另一件事：**造颜色**。皮肤永远不能引入 family/palette 之外的
色值（§7）。

---

## 1. 为什么颜色是「只选不造」

反对的从来不该是「皮肤带颜色」（所有者已按主题商店的口径否决），而是
「皮肤造颜色」：

- **配对是已检验的数据。** `PaletteContrastTest` 穷举底材 × 强调色 × 深浅的全部
  文本/背景对；`WorkbenchIdentity` 只能从中取值（`WorkbenchSkinTest` 断言每个
  皮肤的配对落在现有 family/palette 里）。一个皮肤因此不可能把对比度带出
  已验证的范围。
- **选中即写过去，不漂移。** `setWorkbenchSkin` 同一次提交三个键（皮肤、配色、
  底材），设置页两行随之显示该世界的默认；用户再改配色，改的是真实状态，
  皮肤行的选中态描述的是形状/节奏/字声/材质轴，颜色行描述颜色行——各自
  永远说真话。
- **深浅仍是独立的。** `ThemeMode` 不在任何皮肤里：手稿和仪器都尊重
  跟随系统/浅/深，两个方案各自过检。

世界专属的控制只在该世界里显示：控制台配色这一组只在仪器世界出现，工作台/手稿/纸页里不重复展示一份用不上的终端配色；通用的主题色、表面与深浅三行在所有世界都保留（它们是世界内的微调，深湹仍独立两方案过检）。后续任何「只对某个世界有意义」的选项都按这条规则先收起来，而不是把所有轴一次性摊开。 控制台配色本身就是整套终端主题（地面与面板也随方案变），Terminal 沿用皮肤自己的颜色；四套浅色主题用于亮环境，`ConsolePaletteContrastTest` 机器校验每套的正文与角色对比度。
设置文案两处同步改写：`settings_skin_body` 说「整套世界」，`settings_theme_body`
说「皮肤选中时会把这两行一起带过去，之后仍可单独微调」。

---

## 2. 三套皮肤与轴值

全部数值在 `WorkbenchSkin.kt`；下表是实现值，`WorkbenchSkinTest` 逐项断言。

| 轴 | 工作台（默认） | 手稿 | 仪器 |
| --- | --- | --- | --- |
| **世界配对**（底材 × 强调色，只选已过检的） | 暖石墨 × 余烬（原状） | **羊皮纸 × 余烬** | **墨夜 × 靛蓝** |
| 空页材质 | 无 | 纸纹（粒点） | 扫描线 |
| Material `Shapes`（extraSmall→extraLarge） | 3 / 6 / 10 / 16 / 22dp | 6 / 10 / 18 / 24 / 30dp | 0 / 1 / 2 / 3 / 4dp |
| `WorkbenchCorners`（badge/chip/control/panel/bubble/pane/sheet） | 4 / 6 / 8 / 10 / 12 / 20 / 22dp | 8 / 10 / 16 / 18 / 22 / 28 / 30dp | 0 / 1 / 2 / 3 / 4 / 6 / 4dp |
| `WorkbenchSpacing`（消息间/块内/折叠行间/折叠内衬） | 10 / 6 / 4 / 5dp | 16 / 9 / 6 / 8dp | 7 / 4 / 2 / 4dp |
| 发丝线 alpha（`outline` 之上） | 0.55 | 0.40 | 0.80 |
| 空页网格步长 | 48dp | 64dp | 24dp |
| 阅读字声 | sans（原状） | **衬线**（内置 Noto Serif SC 子集，display/headline/title/body 全换 face，labels 保持 mono，字号/行高/字重一律不动） | sans（原状） |

设计意图：**手稿**是翻开一本深棕羊皮纸写的书——比米白深一整档的古董纸页、衬线
正文、纸纹、更圆更疏；**仪器**是一台墨夜面板的校准设备——蓝黑底、靛蓝信号、
直角、紧凑、扫描线、硬发丝（**浅色模式也是夜色**：这个世界没有"白纸"变体，
明暗由 `ThemeMode` 单独控制）。三个世界的首页亮度均值 240 / 228 / **15.8**——
差 224 个亮度点，不再是"同一房间的三种灯光"。

（第三轮教训，同样记录：第二版的三个底材是三种米白，被所有者判为"变化太小"。
深底材需要的不是勇气而是**机制**——浅色方案曾把 `onPrimary`/`onTertiary`/
`onError` 硬编码为"页面色"，对纸面成立、对深底不成立；`PaletteContrastTest`
当场拒绝了 3.9:1 的羊皮纸×余烬组合。修法是给 family 增加两个显式墨位
`lightButtonInk`（深信号色上的按钮墨）与 `lightContainerInk`（固定浅容器上的
深墨），全部走同一套机检；三个纸面 family 的墨位逐值等于页面色，原有安装
一像素不动。深底家族由此变成"数据 + 机检"能承载的东西，而不是一次赌博。）

设计意图：**手稿**是"读"的皮肤——更圆、更疏、衬线正文，给长读场景；
**仪器**是"用"的皮肤——更平、更紧、线更清晰、网格更细，像一台校准过的设备。
（第一版数值曾在真机上被所有者判为"看不出任何改动"：±4dp 的间距与几 dp 的圆角
在整屏截图里被大面积背景稀释。当日即调到当前幅度并记下教训：**皮肤必须在
"扫一眼"层面可辨，否则它没有存在理由**；感知轴的步进要按"整屏可辨"设计，
不是按"找不同可辨"。）
三套在每一根感知轴上严格有序（仪器 < 工作台 < 手稿），这条有序性本身进了
单测：**未来加第四套皮肤，若在全部轴上无法与现有皮肤区分（排序失败），
就是 rp-visual-range.md §0 诊断过的「第 5 个 mood」——同一个世界换颜色，
不要加**。字声轴的规则沿用 `SceneTheme` 已有的线：只换 face、不动型阶，
labels 是 chrome、mono 元数据声属于每一套皮肤。

---

## 3. 机制

- `InhumanTheme` 增参 `skin` 与 `serifFace`：前者选 token 束，后者是 App 层解析的
  内置衬线（`res/font` 在 `:app`，core/design 是纯库，不引用资源；传 `null`
  时手稿回退平台衬线，字声不会静默丢失）。`MainActivity` 在根部把两者传入。
- 三个 `staticCompositionLocalOf`：`LocalWorkbenchSkin` / `LocalWorkbenchSpacing`
  / `LocalWorkbenchCorners`，由 `InhumanTheme` 提供。
- **`Layout.Space` 的四个值从常量变为组合内读取**（`@Composable @ReadOnlyComposable
  getter`）。93 个调用点一个都没改：疏密是全局节奏，一次提供、全树跟随；任何在
  非组合环境的读取现在是编译错误而不是静默冻结值。
- `Hairline` 的默认墨色与 `WorkbenchGrid` 的步长改为读皮肤；显式传色的调用方
  （全部是场景页）行为不变。
- **chrome 圆角审计**：App 层 `RoundedCornerShape` 字面量按语义槽收进
  `LocalWorkbenchCorners`（4→badge、6→chip、8→control、10→panel、12→bubble、
  20→pane、22→sheet），每个槽的默认值等于原字面量。收编文件：`ChatScreen`、
  `ConversationsScreen`、`WireSheet`、`CollapsibleSection`、`ContextGauge`、
  `UsageLine`、`MomentsPage`、三个徽章文件、`AgentsScreen`、`FilesScreen`、
  `WorkspaceDetailScreen`、`ArchiveScreen`。**未收编**：场景页面语言
  （`SceneTheme`、`RoleplayText`、`GroupChat`、`SceneGallery`、`SceneStatusPage`、
  `ScenePreview`、`SceneProposalPreviewPage`、`SceneOpeningSheet`、`StageMoodChip`、
  `SceneSpine`）——理由见 §5。
- 存储：`SecureStore.KEY_WORKBENCH_SKIN = "theme.skin"`，与配色三键并列；
  `SettingsUiState.workbenchSkin` + `setWorkbenchSkin`，`SettingsScreen` 皮肤行的
  预览小样（`SkinSwatch`）用**目标皮肤自己的 token** 画（圆角 + 发丝线 +
  阅读字声的字形），与 `ScenePreviewCard` 同一条「预览不许承诺不出现的页面」。

---

## 4. 默认即原状

`WorkbenchSkinTest.the default skin equals the pre-skin literals` 把工作台皮肤的
`Shapes`、`WorkbenchCorners`、`WorkbenchSpacing`、发丝线 alpha、网格步长逐值断言为
机制引入前的字面量；`storedPreferencesFallBackToTheOriginalLook` 钉住未知存储值
回退工作台。CompositionLocal 的默认值也由同一组数据类构造器产生，忘掉 provider
只会还原原状，不会混出第三种外观。

---

## 5. 场景与皮肤的边界

场景页面的外观归 stage 管（`docs/05-files-sandbox.md` § "A scene page"），这一条
不变：stage 子树内 MaterialTheme 照旧覆盖；无 stage 的场景落在 App 主题上，自然
跟随皮肤。两个有意的窄决定：

- **场景侧形状不读皮肤**（§3 的未收编清单）：场景的圆角与密度是舞台语言的一部分，
  装在可携带的 `sceneJson` 里跨安装分享，跟皮肤走会让同一份故事在不同设备上
  换页面。
- **`StageDensity.Balanced` 改为绝对值 6 / 10dp**（原先别名 `Layout.Space`）。
  理由同上：一个故事的「App 默认节奏」应当是它被创作时的节奏，而不是读者此刻
  的皮肤。这一改动对现有场景无影响（工作台的值就是 6 / 10）。

---

## 6. 验证

- **JVM**：`WorkbenchSkinTest` 四个用例（默认逐值、回退、全轴严格有序、手稿只换
  face 且 labels 保持 mono、型阶零移动）；`PaletteContrastTest` 不改且全绿；
  `:app:assembleDebug` + `:app:testDebugUnitTest` 全绿。
- **真机**（`tools/verify-skins.ps1`，小米平板 1800×2880，release 签名覆盖安装）：
  - **每个标签先被证明再被截图**：驱动器以 chip 间距为皮肤指纹（工作台/手稿/
    仪器 = 135/143/130px，同一行、与滚动无关），tap 后重读 dump，指纹不对就重试
    并报错。这条规则是被两次假验证逼出来的：HyperOS 会**间歇性丢弃合成输入
    事件**，被丢弃的 tap 曾让一张"仪器"截图其实是手稿；而 uiautomator 对
    Compose FilterChip **永远报 `selected=false`**（包括选中的那个），拿它当
    证据把八次成功的 tap 读成了八次失败。tap 不被 dump 证实就等于没发生。
  - 原生平板窗口下三皮肤 × 设置页 / 首页 / 会话页九张截图，亮度均值全部正常；
    对比图的裁剪区域由逐像素差异扫描选出（转录区三对两两差 8–15%，设置区
    16–17%），不是靠猜。
  - **每个皮肤画出自己世界的底色**（暖纸 F2EFE6 / 羊皮 F6F1E5 / 冷灰 F1F3F6，
    逐像素采样对 family 的纸色断言）——配对真的带着走，且只落在已检验的值上；
  - 手稿 × 深色模式渲染正常（均值 17/255），还原跟随系统后由亮度断言
    （~240）证实，不是靠"应该恢复了"；
  - `wm size` 1080×2400（手机）与 1800×1800（方形）：override 本身被断言
    生效、截图尺寸必须等于目标值（HyperOS 也会静默拒绝它），尺寸复位；
  - **一条真实请求**（手稿皮肤，30 输出 token）：流式回复完整落地，转录、
    输入栏、用量行、回合计数全部完好。
- 截图存于构建目录 `build/skin-shots/`（不入库），由有眼睛的所有者目验外观审美。

## 7. 拒绝项（均沿用既有决定，不重开）

- **HTML/CSS/WebView 皮**：对内置皮肤，HTML 的全部收益（第三方可分享）不存在，
  代价（第二渲染栈、常驻围栏、机检全失效、composer 接缝）照付；一份 token 盖
  全树是 Compose 原生路径的结构优势（rp-stage-authoring.md §5 已记录）。
  一旦存在 HTML 引擎，「只许内置」守不了几版——不造引擎，门就天然关着。
- **agent 画皮 / 自由格式**（hex、px、字体文件、坐标）：`08-port-philosophy.md`
  §1.8——agent 没有眼睛，知觉决策留在 App 预设里。
- **每会话皮肤**：App 级纯显示状态即可；会话级差异化外观已由 stage 承担。
- **背景图与更多动效**：与舞台侧相同的留白（rp-stage-authoring.md §9），不因
  App 层皮肤重开。
- **造颜色**：皮肤只能取已检验的 family × palette（§1）；任意 hex、新色值、
  图片材质仍然拒绝。

## 8. 未做与后续入口

- **第三张字体脸**（例如仪器的等宽阅读声）：每张脸 ≈ 2 MiB APK + 子集脚本 +
  OFL 记录，等一个明确的产品理由再议；机制上只是 `workbenchTypography` 的一行。
- **皮肤跟随场景反哺**（工坊按题材建议 App 皮肤）：不做——App 皮肤是用户设备
  级的偏好，不是任何对话可写的内容。
- **更多皮肤**：进入条件是 §2 的排序测试；数量每 +1，真机矩阵（皮肤 × 明暗 ×
  窗口比例）线性增长，克制是特性。
