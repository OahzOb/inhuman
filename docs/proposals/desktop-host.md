# 桌面端设计：共享 Compose Multiplatform UI 的第二宿主

**状态：提案，未实现。** 2026-12-12 产品决策（owner）：桌面端要与 Android
**同构**（一套 UI 代码，两个宿主），Windows 与 Linux 必须有真实机器验证，
macOS 作为构建目标加入、但不声称已验证。实现开工的第一笔提交要在同一个
commit 里修改 `AGENTS.md` 的 "Scope: Android only" 和 `docs/README.md` 的
范围说明；在那之前，本文件是这件事的唯一记录。

调研底稿（只读，未跟踪）：`.tmp/desktop-research/`
`A-host-layer.md`（宿主层与可共享面审计）、`B-old-desktop.md`（旧桌面端考古）、
`C-platform-gaps.md`（平台能力差距矩阵）、`D-cmp-feasibility.md`（CMP 可行性、
版本矩阵与迁移面统计）。本文只引用其结论，不重复论证。

## 0. 一页结论

| 项 | 结论 |
| --- | --- |
| 路线 | 把 UI 抽成 Compose Multiplatform 共享模块 `:core:ui`，Android 与桌面都变成 shell + 宿主实现；**不是**复活旧 `:desktopApp`（第二套 UI，2026-11-20 删除） |
| 前置代价（关键） | 共享 UI 的版本基线是 **CMP 1.13.0 = Jetpack Compose 1.13.0 / Material3 1.5.0 stable / compileSdk 37.1**。仓库现在是 Compose 1.12.1 / M3 1.4.0 / compileSdk 37.0，**必须先把 Android 的 Compose 栈升级一次**，否则只能落到 CMP 1.12.2 的 M3 **1.5.0-alpha22** 上——那等于让 81k 行生产 UI 跑 alpha，不能接受。所以第一个里程碑是**一次独立的 Android 升级发版**，不是桌面代码 |
| 数据 | 桌面独立 SQLite + 工作区目录；从手机加密备份导入（同一格式，旧桌面端已证明互通）。不做同步、不做手机远程客户端 |
| 规模 | 可白拿：6 个纯 JVM core 模块 **38,027 行**；`core:design` 约 2.2k 行只有 1 处 Android API；`core:data` 1,435/1,472 行是 Android 专属但桌面不需要移植（用等价物）。要处理：app 85,453 非空行（219 文件）、UI 约 81,000 非空行（191 文件）、2,691 处 `R.string`、60 个图标、7 个 ViewModel（17,304 行）、11 类宿主服务 |
| 阶段 | M0a Android 栈升级（1–2 周）→ M0b CMP 技术验证（go/no-go，2 周）→ M1 共享地基 → M2 桌面壳+只读 → M3 聊天核心（可用）→ M4 其余界面 → M5 平台补全/打包 → M6 验收 |
| 工作量 | 顺序执行约 **26–34 人周**；M1 后并行，日历约 **4–6 个月**；M3 结束（约第 4 个月）桌面可日常使用 |
| 边界 | 桌面不获得全盘访问、不新增授权例外；WebView 渲染、JS 沙箱、语音/音频、定时任务等缺失能力 **fail-closed + 显式披露**；桌面的一句话能力声明与 Android 相同，差异只允许是"减少" |

## 1. 为什么做，做成什么样

### 1.1 产品定位

- **同一个产品，多一块屏**：Android 仍是主产品（移动优先不变）；桌面端是
  同一套助手/工作区/角色扮演场景/工坊内容在键盘+大屏上的入口，适合长文
  阅读、写作、整理文件、跑 ComfyUI 这类本来就发生在 PC 上的事。
- **数据是独立的一份**：桌面有自己的 SQLite 与工作区目录；可以从手机导出的
  加密备份**导入一次**（格式相同，见 §2.6）。不做实时同步、不做手机远程
  客户端——后者要给手机加监听端口，等于新增一个网络攻击面，和现在的安全
  原则冲突。
- **UI 是同一份代码**：两端共用屏幕、组件、皮肤/Page 世界、场景渲染与文案；
  只有宿主实现（数据目录、密钥、文件选择、通知、WebView 等）不同。
- **为什么现在才可行**：2026-10 旧桌面端评估时 CMP 的 Material3 还是 alpha
  （`cd22546` 的决策记录），所以当时明确"不做共享 UI"，桌面单独写了一套。
  今天 CMP 1.13.0 的库表是 Kotlin 2.4.20 + Jetpack Compose 1.13.0 +
  Material3 **1.5.0 stable** + Lifecycle 2.11.0，与本仓库的 Kotlin 2.4.20 /
  lifecycle 2.11.0 对齐，共享 UI 第一次成为可选路线。

### 1.2 同构的代价：先把 Android 的 Compose 栈升到 CMP 1.13 基线

这是本方案最重要的一个事实，也是"为桌面改手机"唯一成立的地方：

| CMP 版本 | 基线 Jetpack | Material3 | 对本仓库的含义 |
| --- | --- | --- | --- |
| 1.12.2（2026-10-15） | Compose **1.12.1** | `1.12.0-alpha03` → **M3 1.5.0-alpha22** | Compose 与仓库完全对齐，但共享 UI 会把 Android 的 M3 拉到 **alpha**；81k 行生产 UI 不接受 |
| **1.13.0（2026-12-01，最新）** | Compose **1.13.0** | **M3 1.5.0 stable** | Kotlin 2.4.20 对齐；但要求 `compileSdk 37.1`，且 Android 的 Compose/M3 整套要跟着升 |

仓库现状（2026-12-12）：Compose BOM 2026.09.00 → Compose 1.12.1 /
M3 1.4.0 stable、`compileSdk 37`、JDK 17 工具链。CMP 的 Gradle 插件会决定
Android 目标解析到的 Compose/M3 版本（不是我们单独钉 BOM 就能保住 1.4.0），
所以只有一个自洽的选择：**先用一次独立的、Android-only 的升级提交，把
Compose 升到 1.13.0、M3 升到 1.5.0 stable、compileSdk 升到 37.1，并在手机/
平板上做视觉与行为回归、正常发一版**；然后再引入 CMP 模块，两端版本天然
一致。M3 1.5.0 是正式版而非 alpha，这次升级本身也是项目早晚要做的一次正常
维护，属于"顺手把该做的事提前"，不是为桌面永久分叉。

如果不接受这次升级，本方案的替代只有"受控子集的第二套 UI"（旧桌面端形态），
那是 owner 已经否决的路线。

### 1.3 为什么不是恢复旧 `:desktopApp`

- 旧宿主 = 6,342 行主代码（`Main.kt` 一个文件 3,817 行、15 个 `DialogWindow`
  弹窗、无页面导航）+ 39 个测试，2 天 39 个提交建成；运行时最多注册 19 个
  工具（实际可用约 16 个，PDF/DOC/XLS 后端为 `DocumentBackends.NONE`），
  从未接入 web/JS/媒体/文档后端。
- 删除它以后三周 Android 新增了 18 组子系统（RP 场景/stage/状态文档/卡图、
  工坊、Moments、定时任务、持续会话、conversation references、ComfyUI、
  端侧语音、归档/对话包、B 站/贴吧、本机 web、JS 沙箱、皮肤与 Page 世界、
  新授权模型……），到今天 85k 行 app 代码、53–58 个工具、schema 38/39。
  旧 UI 是它的 1/13 大小。
- 旧代码里的安全 gate 只处理 policy + SSH。今天还有 `optIn`、
  `gatedByDownload`、`localFetchAllowed`、`ssh_hosts`、付费媒体、OAuth——
  照旧逻辑注册新工具会**绕过同意**，是安全回归。
- 值得保留的资产只有数据层经验：同格式加密备份（`INHUMAN_BACKUP_1`、
  PBKDF2-HMAC-SHA256 210,000、AES-256-GCM、manifest format 1）、DPAPI 整文件
  密钥存储（`SecretStore` 接口今天仍在 `:core:db`）、Room/JVM +
  bundled SQLite、单实例锁、数据目录与安装目录分离、MSI per-user 打包、
  `DesktopImages`（ImageIO）、`DesktopLanguage`、`DesktopTray`。这些在 M0b/M2
  按今天的工具链重写，不整体拉回旧模块。

### 1.4 成功标准（v1 验收）

桌面端（Windows 与 Linux 实机）能独立完成：

1. 首次启动 → 设置 provider/模型（或导入手机备份后沿用已有助手配置）→
   导入手机加密备份 → 浏览对话与工作区文件；
2. 继续一次对话：流式回复、推理显示、工具循环、审批、工作区文件读写、
   回退（Rewind）、上下文压缩；
3. 打开一个角色扮演场景：场景页/stage 渲染、状态条/HUD、状态页；
4. 导出对话/工作区、再导出备份，导出物可被 Android 导入；
5. 桌面端与 Android 使用**同一份** UI 源文件；Android 既有功能与窗口比例
   验证零回归（每个阶段的硬性退出条件）。

### 1.5 明确不做

- **不做**手机远程客户端/云同步（另立提案，见 `user-cloud-sync.md`）。
- **不做**"全盘访问"或桌面专属的新能力例外；不新增设置开关来放宽能力。
- **不做** Electron/Tauri/WebView 重写 UI（等于重写一遍 Compose 界面，还会
  丢掉皮肤、Page 世界与可访问性）。
- **v1 不做**（均有 fail-closed 机制，缺席不会"半坏"）：内嵌浏览器（B 站
  扫码登录、`web_fetch_local` 的 `render=true`）、`run_javascript` 桌面沙箱、
  端侧语音/朗读/录音、相机、自动更新、`rp_preview`、`read_pdf_vision`、
  OAuth 登录（v1 只支持 API key）、ComfyUI 管理页。
- **不做** macOS 的"已验证发布"：只加构建目标与平台实现，验证不了就不声称。

## 2. 目标架构

### 2.1 模块图（终态）

```
:app (Android application)                 :desktopApp (Compose Desktop app)
  ├─ MainActivity / Application / Manifest   ├─ main() / 单实例 / 窗口 / 菜单 / 托盘
  ├─ Android 宿主实现                         ├─ 桌面宿主实现
  └─ 依赖 ↓                                   └─ 依赖 ↓
        :core:ui (CMP: android + jvm)  ← 共享屏幕、ViewModel、导航、资源、文案
        :core:design (CMP)             ← 主题/皮肤/Page 世界/共享组件/图标
        :core:host (KMP)               ← 宿主接口与宿主无关的数据类型
        :core:db / :core:data          ← 数据层（见 §2.6）
        :core:common / :core:ai / :core:files / :core:documents / :core:engine
```

构建形态：

| 模块 | 现在 | 终态 |
| --- | --- | --- |
| `:core:common` `:core:ai` `:core:files` `:core:documents` `:core:engine` | 纯 JVM（`kotlin.jvm`） | KMP（Android + JVM），源码移入 `commonMain`，行为不变 |
| `:core:db` | 纯 JVM + Room/KSP | KMP + Room KMP（数据库类/实体/DAO/迁移在 `commonMain`，每平台各自的 KSP 与 `BundledSQLiteDriver`） |
| `:core:data` | Android library（Keystore/备份 SAF/DocumentsProvider） | **保持 Android**；备份格式/配额等纯逻辑下沉共享模块，本模块只留 Android 适配 |
| `:core:design` | Android library + Compose | KMP + CMP；`Layout.kt` 的 `LocalConfiguration` 换成宿主提供的窗口度量 |
| `:core:host` | 不存在 | 新增，KMP；只有接口与数据类 |
| `:core:ui` | 不存在（就是今天的 `app/ui`） | 新增，KMP + CMP；`app/ui` 的屏幕/ViewModel/导航/文案逐步搬入 |
| `:app` | 全部 | Android shell：Activity/Application/Manifest、Android 宿主实现、Android 独有界面（SAF 浏览器、相机、WebView 页） |
| `:desktopApp` | 不存在（历史里删了） | 新增，`main()` + 桌面宿主实现 + jpackage |

为什么必须把 6 个 core 模块变成 KMP：CMP 共享代码在 `commonMain`，而
`commonMain` 只能依赖 multiplatform 库；纯 JVM jar 只能进 `jvmMain`/
`androidMain`。这 6 个模块零 `android.*`（已用 import 全量核实），KMP 化是
构建配置与源码目录调整，不是逻辑重写；真正的风险集中在 `:core:db` 的
Room KMP（M0b 验证）。

### 2.2 共享层到哪里

- **进 `:core:ui`（commonMain）**：全部屏幕、对话框、ViewModel、导航状态、
  文案与资源、共享格式化/纯逻辑、`ChatViewModel` 的回合编排。
- **进 `:core:host`（接口）**：UI 需要宿主做的一切（表 §2.3）。
- **留在 `:app` / `:desktopApp`**：各平台实现，以及只在一个平台成立的界面
  （Android 的相机/录音/WebView 登录页；桌面的文件管理器集成/菜单栏）。
- **判据不是"代码看起来通用"，而是"这段代码在另一个宿主上有意义"**。

### 2.3 宿主接口（`:core:host`）

按今天 app 的 11 类主服务 + 15 类小 API 归纳。**接口进共享层，实现进两个
宿主；v1 缺席的能力用"返回不可用"实现，不能假装存在。**

| 服务 | 共享层看到的东西 | Android 实现 | 桌面 v1 实现 |
| --- | --- | --- | --- |
| 数据目录 | `DataPaths(filesDir)`（已在 `:core:db`，纯 JVM） | `context.filesDir` | `%LOCALAPPDATA%\inhuman-data` / `$XDG_DATA_HOME/inhuman` |
| 数据库 | `DatabaseOpener.open(filesDir): InhumanDatabase` | `Room.databaseBuilder(context, …)` | `Room.databaseBuilder<InhumanDatabase>(path).setDriver(BundledSQLiteDriver())`（旧桌面端已实证） |
| 密钥/设置存储 | `SecretStore` 接口（已在 `:core:db`） | Keystore 包裹的 `iv:ciphertext` + SharedPreferences | Windows DPAPI 整文件加密（旧实现可参照）；Linux Secret Service（libsecret）；macOS Keychain（未验证） |
| 加密备份 | 格式/加解密/ZIP/manifest 共享；I/O 抽象 | SAF（`ContentResolver`/`DocumentFile`）+ `VACUUM INTO` 快照 | 普通 `File` + 保存对话框；备份用**用户口令**派生密钥（PBKDF2 210k + AES-256-GCM，与 OS 密钥无关） |
| 文件导入/导出/分享 | `FilePicker`（打开/多选/保存/目录）、`Exporter` | Activity result + SAF + FileProvider | AWT `FileDialog`/`JFileChooser` + 拖放；无 FileProvider |
| 图片附件/解码 | `ImageHost`（解码、缩放、EXIF 方向、编码；不含相机） | `BitmapFactory`/`ExifInterface` | `ImageIO`（旧 `DesktopImages` 已验证）+ `BufferedImage → ImageBitmap`；WebP/HEIC 作为已知限制 |
| 相机/录音 | 无（Android-only 界面直接留在 `:app`） | `ACTION_IMAGE_CAPTURE`、`AudioRecord` | 缺席（文件导入代替） |
| 通知/进行中 turn | `TurnHost.onTurnStatus(TurnStatus)`、`notify(…)` | `TurnNotifications` + 前台服务 | 托盘/系统通知（AWT `TrayIcon`；Win11 气球不进通知中心，已知限制） |
| 定时运行 | `Scheduler`（保存/启停/到点触发） | `WorkManager` | v1 缺席；M5 可选进程内调度器（应用退出/休眠不跑，语义须写明） |
| WebView 页面渲染 | `PageRenderer.render(url): String?` | `WebView` + 清 Cookie/Storage | v1 返回 null（`web_fetch_local` 的 `render=true` 被拒绝并说明原因） |
| JS 沙箱 | `ScriptSandbox.available/run(script)` | `androidx.javascriptengine` V8 isolate | v1 探测失败（`run_javascript` 缺席，Diagnostics 显示原因）；M5 可选 Javet（V8，Apache-2.0）或 QuickJS JNI（`_research/android-sandbox` 已有探针） |
| 文档后端 | `DocumentBackends`（已在 `:core:documents`） | PDFBox-Android + POI + `android.graphics.pdf` | PDFBox 3（JVM）+ POI 5.2.3；PDF 写的中文字体需决策；`read_pdf_vision` v1 缺席 |
| 场景页离屏渲染（`rp_preview`） | `ScenePageRenderer`（已是纯接口） | `ComposeView` 离屏画 JPEG | 无（`rp_preview` 缺席；其余场景渲染照常） |
| 语音/音频 | `SpeechHost`（播放/合成/录音/媒体会话） | 服务端 TTS 音频 + `MediaPlayer`/`AudioTrack`/`MediaSession` | v1 缺席（朗读、语音输入、音频剪辑工具不出现） |
| 剪贴板/Toast/外部打开 | Compose 剪贴板 + `Feedback` + `SystemOpen` | `ClipboardManager`、`Toast`、`Intent.ACTION_VIEW` | CMP 剪贴板、Snackbar、`Desktop.getDesktop().open` |
| 语言 | `LanguageHost`（当前语言/切换） | `LocaleManager` per-app locale | `Locale.setDefault` + 资源重载；菜单与设置里切换 |
| 诊断 | `Diag` 已共享；`DiagnosticsHost` 装 sink | 文件 + logcat + 崩溃 handler | 文件 + 崩溃 handler；诊断目录可打开 |
| 版本/能力 | `HostInfo`（版本、能力位） | `BuildConfig`/`PackageManager` | jpackage 版本 + 构建常量 |
| 更新 | `Updater`（检查/安装） | 现有 APK 更新器 | v1 手动下载安装包（GitHub Releases 链接）；不做自动更新 |
| 权限 | `Permissions`（通知/录音/安装未知应用） | Android 权限模型 | 无（桌面无对应权限；通知权限由系统/桌面环境决定） |
| 窗口度量 | `WindowMetrics`（宽、高、键盘展开等） | `Configuration`/`LocalWindowInfo` | `LocalWindowInfo.containerSize`；多显示器仍按窗口尺寸 |

`ChatViewModel` 的改造范围（A/D 报告核心结论）：10,473 行、260 个函数，但
只有 2 条真实 Android import（`Context`、`Uri`）加 lifecycle；`context` 的
用途是 140 处 `getString`、`filesDir`、`contentResolver.openOutputStream`、
`packageManager`、`TurnNotifications.dismiss`、`ScheduledTasks.*`、以及
`SandboxRuntime`/`AndroidPdfBackend`/`PoiLegacyBackend` 等后端。回合逻辑
中约 2,200 行（`runTurnWithEngine`/`gateEngineCall`/`buildTools`/
`buildWireHistory`）宿主无关。抽成"宿主无关 presenter + 5–8 个接口
（Strings/Notifier/ExportSink/ScheduleStore/后端工厂）+ 注入 `CoroutineScope`"
即可；`ChatWiring.kt` 已经是写好的宿主 seam 形状（渲染器为 null 时对应工具
自动消失），桌面直接复用这个形状。

### 2.4 文案、语言、字体、图标

- **文案**：`res/values/strings.xml` 与 `values-zh-rCN/strings.xml` 各
  **2,131 条 string + 30 条 plurals**（已全量翻译）；UI 里
  `R.string.*` 2,691 处 / 47 文件（`stringResource` 2,120 处 / 39 文件），
  UI 外另有约 80 处（通知/定时/更新）。迁到 CMP 的 `composeResources`
  （共享模块持有唯一一份，中英各一份）；UI 内批量改写是机械活。
- **双份真相问题（必须决定）**：Android 宿主代码（通知、Worker、服务）不在
  Compose 组合里，今天用 `context.getString`/`R`。选项 (i)：共享模块为权威，
  Android 宿主通过共享资源读取（需要一个非 Composable 的 `Strings` 门面）；
  选项 (ii)：Android 保留自己的 `strings.xml` 并生成镜像 + 一致性测试。
  **建议 (i)**：一份真相，宿主代码改为从共享 `Strings` 门面取。
- **字体**：`noto_serif_sc_subset.otf`（2.2 MB，RP 阅读面，按 Android 文本
  采样生成的子集）与 `cascadia_mono.ttf`（0.7 MB）移入共享资源；
  `core:design` 继续接收注入的 `FontFamily`。子集在桌面的字符覆盖要在
  M0b 抽查（缺字回退系统字体，属视觉已知限制）。
- **图标**：UI 里 150 条 Material icon import、60 个不同图标；
  CMP 的 `material-icons` **停在 1.7.3 且已弃用**，不能依赖。M0b 把用到的
  60 个图标以 `ImageVector` 源码收进 `:core:design`（Apache-2.0），让 Page
  世界的图标集成为唯一来源。
- **皮肤/Page 世界/场景 stage**：全在 Compose 层（`core:design` +
  `ui/page` + `ui/chat/SceneTheme.kt`），共享后两端天然一致；场景页仍按
  窗口尺寸渲染（桌面窗口就是"大屏"用例）。`SceneTheme.kt`、`RoleplayText.kt`、
  `SceneStatusPage.kt`、`ui/page/*` 几乎零 Android import，可整段搬。

### 2.5 ViewModel 与生命周期

- 7 个 ViewModel（17,304 行）继承 `androidx.lifecycle.ViewModel`，172 处
  `viewModelScope`。CMP 1.13 的 Lifecycle 是
  `org.jetbrains.androidx.lifecycle:lifecycle-*:2.11.0`，与本仓库 AndroidX
  lifecycle 2.11.0 同版本，共享 ViewModel 是可行路径。M0b 必须验证 Android
  上不会解析出两份 lifecycle 类。
- 桌面没有 Activity 生命周期：ViewModel 的清理靠窗口关闭时显式 `close()`
  （与现有 `closeForHost()` 一致）。Android 的配置变更重建语义保持不变。
- 退路（M0b 失败时）：ViewModel 降级为普通类 + 宿主注入 `CoroutineScope`，
  Android 壳用 ViewModel 包一层；代价是两端壳变厚。

### 2.6 数据、备份、密钥

- **桌面自己的数据**：`inhuman.db` + `conversations/<workspaceId>/` +
  `rollback/`，布局与 Android 完全一致（`DataPaths` 已参数化），schema 与
  迁移共用 `:core:db` 的 `MIGRATIONS`；不允许 `fallbackToDestructiveMigration`。
- **导入手机备份**：格式今天已被旧桌面端证明两端互通（常量见 §1.3）。把
  `BackupRepository` 的格式/加解密/ZIP 核心抽到共享模块，Android 保留 SAF
  与 staged restore 的宿主部分，桌面用普通文件 + 保存对话框（换库必须在
  Room 打开之前，沿用现有的 staging/applyPendingRestore 机制）。
- **版本耦合**：两端从同一个 commit 发布，备份里的 `databaseVersion` 必须
  ≤ 桌面版本；导入比桌面新的备份要明确报错（"请先升级桌面端"），不能交给
  Room 抛错。App 的 provider API key 不在备份里（设计如此），桌面要重新输入
  ——导入完成页与文档要写明。
- **密钥存储**：Windows 复用旧 `DpapiSecretStore` 思路（JNA + DPAPI 整文件
  加密 + 原子替换）；Linux 用 Secret Service（GNOME Keyring/KWallet，经
  libsecret 或 `secret-tool`），这是旧桌面端没做过的新工作；两者都不可用时
  是"拒绝启动并说明"，不是明文落盘（降级策略待 §9 决定）。macOS 若构建则用
  Keychain，属未验证项。备份口令与 OS 密钥无关，所以备份/导入不依赖 keyring。
- **单实例**：旧 `SingleInstance`（纯 `java.nio` 文件锁）可直接复用；每个
  数据目录一个进程。

### 2.7 能力模型与工具清单

桌面不是"放宽版"客户端。规则：

1. **工具清单按宿主过滤，同一份 `ToolCatalog`**：桌面注册时传入宿主能力位
   （无 WebView、无 JS、无语音、无 ASR、无场景预览渲染……），缺席的工具不
   出现在选择器和请求里，Settings 的"不可用工具"报告给出原因（扩展现有
   `ToolGaps`）。
2. **fail-closed**：能力探测失败 → 工具缺席 + Diagnostics 记录原因，绝不留
   "警告但可用"（沿用 `WorkspaceSelfCheck`/`SandboxRuntime` 的既有规则）。
3. **授权 gate 顺序共享且两端测试**：SSH consent、`download_url`、
   `web_fetch_local`、付费媒体、trial/rehearsal 预算——先策略后专项同意，
   顺序写进共享代码并用宿主无关的测试矩阵锁住（旧桌面端踩过"先弹 SSH
   consent 再被策略拒绝"的双弹窗错误）。新增任何例外都必须同时回答
   `docs/08-port-philosophy.md` §1.2.1/§1.5/§1.6。
4. **桌面的一句话能力声明**（写进设置"关于/能力"页）：
   *代码在你的电脑上运行，只看见你交给它的工作区文件夹，没有自己的网络，
   也看不见你的其他文件；SSH、URL 下载、本机网页抓取仍是那三个默认关闭、
   按会话确认的例外。* 桌面与 Android 的差别只能是"能力减少"（不能渲染
   JS 页面、代码计算器不可用等），逐项列出。
5. **桌面没有新增例外**：不提供"打开任意文件夹作为工作区"（导入即复制，
   保持"你带来的是一份拷贝"）、不提供 shell/git/全盘读写、不因为"桌面本来
   就该有文件权限"而放宽任何东西。

### 2.8 桌面 v1 与 Android 的差异（必须让用户看见）

| 能力 | Android | 桌面 v1 |
| --- | --- | --- |
| 聊天/工具/审批/回退/压缩/工作区/SSH/下载/本机搜索 | 有 | 有（同一套代码） |
| RP 场景/stage/状态页/工坊/Moments/皮肤/Page 世界 | 有 | 有（纯 Compose 共享） |
| 文档读写（PDF/DOC/XLS/CSV/TXT） | 有 | 有（JVM PDFBox/POI；PDF 写中文字体在 M3 确认） |
| `web_fetch_local` 的 `render=true` | WebView 渲染 | 拒绝并说明（普通抓取可用） |
| B 站/贴吧登录流程 | 有 | 匿名只读可用，登录流程缺席 |
| `run_javascript` | V8 隔离进程 | 缺席（探测失败，Diagnostics 有原因） |
| 朗读/TTS/语音输入/离线 ASR/音频剪辑 | 有 | 缺席（docs/14 的 Android-only 结论） |
| 相机拍照附件 | 有 | 缺席（文件/拖放代替） |
| 定时运行 | WorkManager，后台可跑 | 缺席（M5 可选进程内调度，退出即不跑） |
| 通知 | 通知渠道/前台服务 | 托盘/系统通知；无前台服务 |
| 更新 | 应用内 APK 更新 | 手动下载安装包（Windows MSI / Linux 包） |
| 文件面 | DocumentsProvider（系统文件 App 可见） | 打开数据目录/工作区目录；无 content URI |
| 备份位置 | SAF 文件夹 + 同步文件夹 | 保存对话框；不做同步文件夹 |
| 语言 | per-app locale | 应用内切换（Android 与桌面的语言语义差异要写清） |
| LaTeX 公式 | 离线 JLaTeXMath-Android | 公式原样显示（v1 不渲染；M5 可选 JVM JLaTeXMath） |

## 3. 技术选型与版本矩阵

| 组件 | 版本/选择 | 依据与风险 |
| --- | --- | --- |
| Kotlin | 2.4.20（不变） | 仓库现状 |
| AGP | 9.4.1（不变） | 仓库现状 |
| Compose Multiplatform | **1.13.0**（新增） | 官方 notes：Kotlin 2.4.20、Jetpack Compose 1.13.0、Material3 1.5.0 stable、Lifecycle 2.11.0；Android 目标要求 `compileSdk 37.1` |
| AndroidX Compose / Material3 | 升到 **Compose 1.13.0 / M3 1.5.0 stable**（M0a） | 与 CMP 1.13 同一基线；BOM 换成映射 1.13.0 的版本或按构件显式对齐（M0a 确定） |
| KMP Android 目标 | `com.android.kotlin.multiplatform.library` 插件 + `androidLibrary {}` DSL | **AGP 9 起 KMP 不能与 `com.android.library`/`application` 同模块**；CMP 1.10+ 支持 AGP 9；本仓首次组合需 M0b POC |
| Room | 2.8.5（不变，KMP 用法） | 旧桌面端已证明 JVM + `BundledSQLiteDriver`；KMP 需 KSP 每目标配置与 schema 导出不变 |
| Markdown | `multiplatform-markdown-renderer` 0.45.0 | 有 JVM/desktop 构件（POM 已核对）；JVM 构件是 Java 21 字节码 → 桌面运行/打包 JDK 用 21 |
| 图标 | 自带 60 个 `ImageVector` | CMP `material-icons` 停在 1.7.3 且弃用，不能依赖 |
| LaTeX | 桌面 v1 不渲染；M5 可选 `org.scilab.forge:jlatexmath`（GPLv2 + CE，AWT） | `jlatexmath-android` 无 desktop 对应物；许可证与字体 notices 要维护 |
| 密钥 | Windows DPAPI（JNA）、Linux Secret Service、macOS Keychain | Windows 有旧实现；Linux 是新的验证点 |
| 文档 | PDFBox 3（JVM）、POI 5.2.3（JVM，Android 已在用） | `core:documents` 的后端接口零改动；CJK PDF 字体是 M3 的决策 |
| 桌面 UI 测试 | `compose-ui-test`（JVM）+ 截图/脚本验收 | Android 验证流程不变 |
| 首次 CMP 构建 | 需要网络 | 本机 Gradle 缓存无 `org.jetbrains.compose*`；Maven Central 可达（已实测），CI 需允许 |

## 4. 阶段计划

每个阶段结束的条件都包含一条：**Android 仍能发版**（`:app:assembleDebug`、
现有 JVM/instrumented 测试、手机/平板窗口比例验证通过）。桌面构建不能成为
Android 开发的内循环成本——这正是上次删除的原因，M0b 会量化。

| 阶段 | 内容 | 退出条件 | 人周 |
| --- | --- | --- | ---: |
| **M0a Android 栈升级** | Compose 1.13.0 / M3 1.5.0 stable / compileSdk 37.1（含安装 SDK 37.1）；BOM 与依赖对齐；修 API/废弃；全量回归 | Android 正常发一版；手机/平板各窗口比例 + 深色 + 字体缩放截图对比通过；无视觉/行为回归；桌面代码为零 | 1–2 |
| **M0b CMP 技术验证**（go/no-go） | 见下方清单；只进草稿分支/可丢弃模块 | Android 构建测试绿；桌面窗口在 Windows+Linux 跑起一个共享组件；MSI/DEB 可打；记录 Android 构建时间增量 | 1.5–2 |
| **M1 共享地基** | 6 个纯 JVM core 模块 KMP 化；`:core:db` Room KMP；`:core:host` 接口；`:core:design` CMP 化；文案/字体/图标迁入共享资源 | 全量 JVM 测试绿；Android 外观/行为无回归；两个宿主都能编译到一个空壳窗口 | 3–4 |
| **M2 桌面壳 + 只读链路** | `:desktopApp` 壳（数据目录/单实例/菜单/托盘/文件对话框）；桌面 Room/DPAPI/Secret Service/诊断；备份核心共享 + 导入；对话列表 + 会话正文只读 | Windows/Linux 实机：导入手机备份、浏览对话/文件、导出备份；Android 无变化 | 3–4 |
| **M3 聊天核心** | `ChatViewModel` 拆成宿主无关回合编排 + 宿主接口；`ChatScreen` 迁入共享；附件/审批/通知/回退/压缩/工具后端；能力过滤与 gate 顺序测试 | 桌面端能完整跑一轮带工具的对话；两端同一份 UI 源文件；Android 全量回归绿 | 6–8 |
| **M4 其余界面** | 文件/工作区/助手/场景库/场景页/状态页/Moments/归档/设置全量/用量/请求原文；桌面定时任务（若 M5 决定做） | 两端屏幕清单对齐（除 §2.8 的差异）；Android 回归绿 | 5–7 |
| **M5 平台补全与打包** | Linux/Windows 安装包与签名脚本；托盘/通知打磨；WebView/JS/语音/LaTeX/定时等取舍落地；macOS 构建目标；更新说明；诊断/日志 | Windows MSI + Linux 包安装/卸载/升级；macOS 只构建；文档同步 | 3–4 |
| **M6 验收与发布** | Windows 10/11 + Linux 发行版矩阵；性能（启动/内存/长对话）；截图；发布流程；docs 16 与 README/AGENTS 定稿 | 验收清单全绿；发布版可回滚 | 2–3 |

合计 **26–34 人周**（顺序执行）；M1 之后 UI 迁移与宿主实现可并行，日历
约 **4–6 个月**。M3 结束（约第 4 个月）桌面即可日常使用，M4/M5 是补齐。

### M0b 清单（CMP 验证，go/no-go）

1. 工具链：`gradle/libs.versions.toml` 加 `org.jetbrains.compose` 1.13.0；
   共享模块用 `com.android.kotlin.multiplatform.library` + `androidLibrary {}`
   DSL + `org.jetbrains.kotlin.plugin.compose` 2.4.20；`compileSdk 37.1`；
   验证 configuration cache（仓库已开启）与 `PREFER_SETTINGS` 仓库模式。
2. `:core:design`（2,123 行，唯一 Android API 是 `Layout.kt` 的
   `LocalConfiguration`）改 KMP+CMP；在一个 200 行的 `:desktopApp` 窗口里
   渲染 `InhumanTheme` + 一个 Workbench 组件；同时让 `:app` 继续用同一模块
   渲染。证明一套源码两处编译。
3. `:core:common`（267 行）KMP 化；证明 `:app` 与 `:desktopApp` 都能消费
   android/jvm 两个变体，JVM 测试仍绿。
4. **`:core:db` Room KMP 证明（最大风险）**：实体/DAO/`InhumanDatabase`/
   `MIGRATIONS` 进 `commonMain`，KSP 按目标生成；JVM 上
   `BundledSQLiteDriver` 打开真实文件库并跑现有 `:core:db` 测试；Android
   迁移测试（今天的 `:core:data` androidTest）仍绿。
5. compose-resources 证明：中英 string + plurals 样本 + 两个字体；Android
   per-app locale 与桌面切换都正确；非 Composable 上下文（通知）如何取文案
   定下来（见 §2.4）。
6. 图标：把 60 个 `ImageVector` 放进 `:core:design`，两端渲染一致。
7. 生命周期：共享 ViewModel（JetBrains lifecycle 2.11.0）在 Android 上不
   产生双份类、`viewModelScope` 与 `collectAsStateWithLifecycle` 正常。
8. 打包：`packageMsi`（Windows，per-user，升级 UUID）与
   `packageDeb`/`createDistributable`（Linux）各出一个可安装物，启动截图；
   确认 JDK 21 运行时 + markdown renderer 的 Java 21 字节码。
9. 量化 Android 构建税：干净构建 `:app:assembleDebug` 与全量测试在加共享
   模块前后的耗时差；确定 CI 拆分（Android job / JVM core job / desktop job）
   与是否需要把桌面模块移出主构建。
10. 写结论：可行的版本矩阵、踩到的坑、Room KMP 与 lifecycle KMP 的实际
    结果、Android 构建增量；如果任一硬项失败，给出回退选项（受控子集第二
    宿主 / 暂缓），不硬推。

## 5. 工作量说明

D 报告对 UI 的分档（按平台耦合度，物理行）：

| 档 | 文件 | 行数 | 说明 |
| --- | ---: | ---: | --- |
| (a) 原样可迁移 | 116 | 21,933 | 纯 common Compose + core 模型 |
| (b) 只需资源/宿主接口适配 | 30 | 12,805 | 主要是 `compose-resources`、`LocalContext` 注入、图标 |
| (c) 有真实平台调用 | 45 | 50,051 | 其中约 24 文件 46,548 行主体可复用（改调用点）；20 文件 3,339 行是 Android 专属子系统（音频/媒体/离屏渲染/SAF/PDF/相机/TTS），需要桌面等价物或 v1 缺席 |

机械大头可以按屏幕/模块拆给多个 agent 并行，冲突面小（每个文件只归属一个
阶段）。真正的时间黑洞是：工具链（M0b）、授权 gate 的语义回归（M3 测试
矩阵）、两端 UI 像素回归（每阶段截图对比）、Linux 实机上的密钥/打包差异
（M2/M5）。

建议并行方式：M1 完成后，一条线做 UI 迁移（列表 → 聊天 → 设置 →
文件/工作区 → 场景/Moments），另一条线做桌面宿主实现与打包；两条线共用
`:core:host` 接口定义（先定接口，再并行）。

## 6. 风险登记

| # | 风险 | 影响 | 缓解 |
| --- | --- | --- | --- |
| 1 | AGP 9 + KMP + CMP 1.13 组合首次在本仓库落地 | 阻塞全部 | M0b 第一项；官方迁移文档明确 AGP 9 必须换 Android-KMP 插件；失败则评估暂缓/受控子集 |
| 2 | Android Compose/M3 升级（M0a） | 高（主产品） | 作为独立 Android 版本做，不夹带桌面代码；全窗口比例/深色/字体缩放截图回归；M3 1.5.0 是 stable |
| 3 | Room KMP 迁移（KSP 每目标、schema 导出、迁移测试） | 高 | M0b 第 4 项；保留 `:core:data` Android 迁移测试；最坏情况把数据库访问收窄成 `:core:db` 暴露的少量接口 |
| 4 | Android 回归（UI 迁移期间） | 高 | 每阶段 Android 构建/测试/窗口比例验证为硬门槛；先只读迁移、后接回合；文件级小步迁移 |
| 5 | 资源迁移量大且易漏（2,691 处） | 中 | 脚本化迁移 + 编译期强制（无 `R` 可用）+ 中英文对照测试 + 截图比对；双份真相问题在 M1 前定案 |
| 6 | 图标：CMP icons 停更 | 低 | 自带 60 个 `ImageVector`（Apache-2.0） |
| 7 | lifecycle KMP 与 AndroidX 双份类 | 中 | M0b 验证依赖图；退路是普通类 + 宿主 scope |
| 8 | 授权 gate 在新宿主上绕过（安全回归） | **高** | gate 进共享层 + 宿主无关测试矩阵；任何新工具都要在两端测试里出现"未同意时被拒绝" |
| 9 | 桌面能力缺失被写成"完整" | 中 | §2.8 差异表进设置页与文档；`ToolGaps` 报告按宿主生成；验收逐项核对 |
| 10 | 桌面密钥存储（Linux 无 keyring） | 中 | M2 决定降级策略；不落明文；设置页说明 |
| 11 | 打包/签名/更新链（MSI/DEB、SmartScreen、无自动更新） | 中 | 复用旧 MSI per-user/升级 UUID 经验；签名证书单独立项；更新先手动 |
| 12 | macOS 无法验证 | 低 | 只做构建目标；发布物不声称已验证/未公证（需 Apple 开发者账号） |
| 13 | 桌面构建重新拖累 Android（上次删除的原因） | 中 | M0b 量化；CI 拆分；`:app` 任务不依赖桌面模块；必要时桌面模块移出主构建 |
| 14 | 两端数据版本耦合 | 低 | 同 commit 发布；导入时校验 `databaseVersion`；不新版备份导入旧桌面 |
| 15 | 工作区当前有未提交的并行改动（schema 39 等） | 低 | 开工前与 WIP 合流；M0a 从干净 HEAD 拉分支 |
| 16 | 首次 CMP 构建需要联网/新 SDK | 低 | 已实测 Maven Central 可达；M0a 装 SDK 37.1 |

## 7. 与现有原则的一致性（回答 docs/08）

- **没有 full access，也不会有**：桌面端的能力仍然是"工作区 + 默认关闭的
  三个例外（SSH / download_url / 本机网页抓取）"，工具清单按宿主实际能力
  过滤；桌面不因为"操作系统权限更多"而获得更多。
- **能力边界一句话**：见 §2.7 第 4 条；差异是**减少**，不是增加，且必须
  可见（设置的能力页 + 工具缺席原因）。
- **付费/远程披露不变**：`PAID`/`REMOTE` 徽标、计费说明、SSH 地址簿
  （无凭据、备份排除）、首次调用同意，全部在共享 UI 里，两端一致。
- **数据主权**：桌面数据独立、可导出/可导入；没有云端、没有同步服务；
  备份不含 API key；删除即删除。
- **"轻量、移动优先"不变**：Android 仍是主产品与默认入口；桌面是同一产品
  的大屏宿主，不是替代。
- **角色扮演/工坊的既有不变量**继续由共享引擎与共享 UI 保证（场景冻结
  persona、状态文档只写 app、stage 仅显示、提案不写行为……），桌面不新增
  写入路径。
- **范围声明**：`AGENTS.md` 的 "Scope: Android only" 必须在 M0a 发版时改写
  为"Android 主产品 + 桌面第二宿主（共享 UI、桌面不得新增能力）"；
  `docs/README.md` 同步。

## 8. 验证与发布

- **Android**：现有流程不变（`:app:assembleDebug`、JVM 测试、`tools/ci.ps1`、
  手机/平板模拟器窗口比例验证、demo 模式离线验证）。M0a 与每一屏迁移都要
  在 Android 上截图并与迁移前对比。
- **桌面**：Windows 10/11 与 Linux（至少一种 X11 桌面 + 一种 Wayland 会话，
  如果条件允许）实机；启动、导入备份、对话、工具、回退、场景、导出；
  `:core:ui` 的 `desktopTest` 用 compose-ui-test 覆盖纯逻辑与可组合行为；
  截图存档到 `.shots/`（不提交）。
- **打包**：Windows MSI（per-user、`upgradeUuid`、图标、开始菜单）；Linux
  DEB（`jpackage`）；macOS DMG 只构建。安装目录与数据目录分离
  （`%LOCALAPPDATA%\inhuman` vs `%LOCALAPPDATA%\inhuman-data`；Linux 对应
  XDG 目录）。签名脚本 `tools/sign-msi.ps1` 从 git 历史恢复并按需改；正式
  分发需要真实证书（自签只用于本机验证）。
- **CI**：Android job、JVM core job、desktop job 分开；编译警告按错误处理
  （沿用现有纪律）。

## 9. 待决问题（需要 owner 拍板）

1. **接受 M0a 的 Android 栈升级**（Compose 1.13.0 / M3 1.5.0 / compileSdk
   37.1）作为同构路线的前置？这是路线成立的必要条件；不接受则只能退回
   "受控子集第二宿主"。
2. **M2 只读版要不要对外发布**（先给"能看能导"的版本），还是内部验收、
   只发 M3 的可用版？建议 M2 内部，M3 首发。
3. **内嵌浏览器**：v1 放弃 B 站登录/渲染是否可接受？必须保留的话评估
   JCEF（体积/分发/安全面）或 JavaFX WebView，排进 M5。
4. **`run_javascript`**：v1 缺席是否可接受？后续是否要 Javet（V8）或
   QuickJS JNI（`_research/android-sandbox` 已有探针与构建脚本）。
5. **语音/音频**：v1 整体缺席是否可接受？音频剪辑是否需要桌面后端
   （Java Sound；ffmpeg 在 Android 侧已被拒绝）。
6. **定时任务**：v1 缺席（应用退出即不跑），还是 M5 做进程内调度？
7. **LaTeX**：桌面 v1 公式原样显示是否可接受？M5 再做 JVM JLaTeXMath。
8. **Linux 密钥存储**：无 Secret Service 的环境是拒绝启动、要求用户装
   keyring，还是用用户口令派生密钥的加密文件？
9. **macOS**：是否真的要出安装包（需要 Apple 账号做公证），还是只保留
   构建目标？
10. **更新方式**：v1 手动下载安装包是否可接受；后续是否做应用内更新。
11. **发布节奏**：桌面与 Android 同 commit 同版本号发布（建议），还是桌面
    独立版本号？前者避免备份 schema 错位。
12. **工作区边界**：是否同意桌面端也只允许"导入即复制"、不挂载任意真实
    文件夹？（建议同意，保持能力声明。）

## 10. 附录：证据与可复用资产

- 旧桌面端考古：`.tmp/desktop-research/B-old-desktop.md`；旧源码在
  `git show 92480a9^:desktopApp/...`，删除提交 `92480a9`。
- 宿主层与可共享面审计：`.tmp/desktop-research/A-host-layer.md`。
- 平台能力差距与桌面替代库：`.tmp/desktop-research/C-platform-gaps.md`。
- CMP/工具链可行性、版本矩阵、迁移面统计：`.tmp/desktop-research/D-cmp-feasibility.md`
  （含可复现的统计脚本 `scan-ui*.ps1`）。
- 可直接复用（重写后）：备份格式常量与流程（旧 `DesktopBackup.kt` ↔ 今
  `core/data/.../BackupRepository.kt`）、DPAPI 整文件加密（旧
  `DpapiSecretStore.kt` ↔ 今 `:core:db` 的 `SecretStore` 接口）、`SingleInstance`、
  托盘、`DesktopImages` 的 ImageIO 思路、诊断 sink、MSI 打包参数与
  `tools/sign-msi.ps1`（都在 git 历史里）。
- 今天的关键事实：`app` 85,453 非空行 / 219 文件（UI 191 文件、84,789 物理
  行 / 81,074 非空行）；`core` 41,622 行，其中纯 JVM 38,027 行；`core:data`
  1,472 行（1,435 Android）；`core:design` 约 2.2k 行（唯一 Android API 是
  `Layout.kt:6,124` 的 `LocalConfiguration`）；string 2,131 + plurals 30
  （中英各一份）；`R.*` 2,691 处 / 47 文件；7 ViewModel 17,304 行；
  `ChatViewModel` 约 10.5k 行（2 处 Android import）；`ChatScreen` 约 11.5k
  行；图标 150 条 import / 60 个不同图标；工具 53（HEAD）/ 58（工作区）；
  Room schema 38（HEAD）/39（工作区）；Android 0.56.87 / versionCode 205。
