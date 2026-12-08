# git 工具（clone / pull / push）：问题记录与暂缓决定

**状态：暂缓（2026-12-08）。不实现 git 工具。** “把仓库拿进工作区”这个需求先由
`extract_archive`（解压 zip）+ `download_url` 覆盖；`docs/05-files-sandbox.md` 有工具
规则，`docs/07-gotchas.md` A61 是不变量。

这篇文档记录的是**如果**以后要做，会遇到什么。它不是实现计划，也不代表任何一项已
经被批准；分类与门禁沿用 `docs/08-port-philosophy.md` §1.2.1 / §1.5 / §1.6 的框架。

## 1. 需求与分类

用户提出的分类是“clone/pull 像联网搜索，push 像 SSH”。方向对了一半：

- **clone/pull 不属于联网搜索（§1.7）。** 本机搜索/抓取是“无 URL、只读、结果进上下
  文”；clone 是**模型给一个 URL、app 去取、字节写进工作区**——这是 §1.6 `download_url`
  的形状。门禁应当是同一套：Settings 全局开关（默认关）、助手显式选择（`optIn`）、
  每对话首次调用授权（`conversations.gitAllowed`）、https-only、只接受公网地址、
  与 `download_url` 共用同一个 `GuardedHttp`/`DownloadUrl` 校验、走工作区配额、诊断
  只记 host 和字节数。
- **push 不是 SSH 一级，而是更高一级。** §1.2.1 的 SSH 设计是“app 不持有可被工具使用
  的凭据”：地址簿只存别名/地址/端口/用户名/指纹，密码或私钥由调用本身携带、并明确
  告知会进入对话。push 需要长期 token，这条前提直接不成立；而且 push 的后果是“已公开”，
  不是“另一台机器上的文件被改了”。见 §3。

## 2. clone/pull 的工程障碍（按影响排序）

### 2.1 `.git` 与三条现有不变量冲突

这是最容易被低估的一项，也是把工作从“加个工具”变成“改数据模型”的原因：

1. **每轮 checkpoint 会复制整个 `.git`。** `SnapshotStore.capture` 把整个工作区按内容
   寻址复制进 `filesDir/rollback/<会话>/<轮>/blobs`，保留 1/3/5/10 轮
   （`core/db/src/main/kotlin/com/inhuman/core/data/SnapshotStore.kt` 的 `capture`）。
   一个几十 MB 的 `.git` 会在每一轮被重新哈希、复制一遍，再乘以保留轮数。今天的主
   要工具全是小文本文件；git 会把这个假设打破。
2. **导出会把 `.git` 一起打包。** `WorkspaceZip.write` 遍历整个工作区，不排除任何目录，
   用户点一次“导出工作区”就把仓库历史也导出了。
3. **配额、文件数和 `list_files` 都按普通文件算。** `SessionWorkspace.usage()` 统计全部
   文件；`WorkspaceLimits` 是 256 MiB / 5,000 文件；`list_files` 一次最多 500 条
   （`core/files/.../WorkspaceLimits.kt`、`SessionWorkspace.kt`、`FileTools.kt`）。
4. **`.git` 是 agent 可写的工作区内容。** `SessionWorkspace.resolve` 只拒绝 `..` 和符号
   链接，所以模型可以读写 `.git/config`、`.git/hooks`、refs。任何会执行 git 的路径都
   因此变成代码执行入口；即使不执行，`.git/config` 里的 remote URL 也是可篡改的
   （见 2.7）。

三条出路，必须选一条并写进不变量：

- **A. git dir 放工作区外**（`filesDir/git/<workspaceId>/`），worktree 在工作区内。
  问题：rewind 的 restore 是“整树换入”，git dir 不会跟着回滚；rewind 之后 `git status`
  会把所有文件显示为 modified。可以在设计里接受，但 pull 必须拒绝 dirty，且必须写进
  `docs/07-gotchas.md`。
- **B. `.git` 在工作区内，但从 checkpoint / zip 导出 / 配额里排除。** 需要同时改
  `SnapshotStore.restore`（它是在旁边建好再换入，换入会把被排除的目录一起删掉）、
  `WorkspaceZip.write` 和 `usage()`。这是 load-bearing 改动，必须有测试钉住三处一致。
- **C. 不做真 git。** 用归档解包（今天的 `extract_archive`）代替 clone，pull 改成
  “重新取归档 + 按键值比对/替换”。没有 `.git`、没有 JGit、没有 hooks/submodule/LFS，
  也没有下面的 2.2–2.5。代价是拿不到历史、diff 和 push。

### 2.2 没有 shell，只能内置 JGit

app 里没有任何进程执行通道（`docs/05-files-sandbox.md` §“What the sandbox is, and what
it is not”），所以 git 不能“调 git”，只能把实现放进 apk：

- **JGit 是唯一现实选择。** 当前 `minSdk = 34`、`compileSdk = 37`、AGP 9.4.1、Kotlin
  2.4.20（`app/build.gradle`、`gradle/libs.versions.toml`），JGit 7.x 的 Java 17 字节码
  在 D8 下可用；但 R8 keep 规则、`SystemReader`、Android 上 `FS` 的行为都要实测。
  APK 约 +3 MB。
- **只做 https 传输。** 不接 `ssh://`（那会是第二个 SSH 栈，而且凭据模型和 §1.2.1 冲突），
  不接 `git://`（明文、端口 9418）。
- **不要打包 git 二进制去 exec。** JGit 不执行 hooks——这是它相对真实 git 的一个已知
  缺口，在这里正好是我们要的性质：被 clone 下来的仓库不能通过 hooks 执行代码。落地时
  要写进文档并用测试钉住。
- **submodule 拒绝、LFS 报丢失。** `.gitmodules` 里的 URL 是攻击者控制的第二次抓取
  （模型看不到），v1 直接拒绝并报告；LFS 指针按普通文本落下，结果里说明“未取 LFS
  blob”（`docs/14-documents-voice.md` 的 LossReport 形状）。

### 2.3 网络只能有一条路

JGit 自带 HTTP 栈（`HttpURLConnection`/`TransportHttp`）。必须自定义
`HttpConnectionFactory` 或 `Transport`，把 DNS 公网校验和逐跳重定向重新校验接到与
`download_url` 同一套 `DownloadUrl` / `GuardedHttp` 规则上（`core/ai/.../GuardedHttp.kt`），
并关掉 JGit 自己的重定向跟随。否则就是**第二条 SSRF 路径**——AGENTS.md 明确禁止。

顺带一个被低估的差别：§1.6 的硬限制写的是“GET-only、无 body、无 cookie、无凭据”，
而 git 智能协议需要 **POST**。设计里必须把这一条改写成“请求 body 由 JGit 生成，模型
不能构造”，而不是假装它仍然是 GET。v1 只允许匿名公有仓库，因此没有 Authorization。

### 2.4 解压/checkout 目标必须是子目录

不能 clone 到工作区根：根 `AGENTS.md` 会在新对话首个请求被钉进系统消息
（`WorkspaceInstructions.kt`，见 `docs/05-files-sandbox.md` §“`AGENTS.md`：the one file
that becomes a prompt”），而仓库内容是攻击者可写的。规则应是 `repos/<name>/`，并且
外层文件工具在 repo 目录内的写入权限单独讨论（否则 pull/替换会吞掉 agent 或用户
后来写的文件）。

### 2.5 配额、性能与失败清理

- **先 clone 到工作区外的暂存目录**，再用 `WorkspaceTransfer` 逐文件导入。直接往工作区
  里流式写，配额爆掉会留下半棵树；暂存 + 导入可以做到“失败不落地”。这与
  `download_url` 的 sink（`app/.../download/WorkspaceDownloadSink.kt`）是同一形状。
- **批量配额。** `WorkspaceTransfer.import` 每导入一个文件就 `usage()` 走一遍工作区；
  2,000 文件的仓库会变成分钟级。本仓库已经为此加了 `WorkspaceTransfer.Batch`
  （`extract_archive` 在用），clone 导入应复用。
- **换行/权限/符号链接**：zip 不携带 Unix mode，JGit checkout 会创建符号链接和可执行
  位——工作区工具链是“无符号链接”的（`SessionWorkspace.resolve`），所以 checkout 出的
  符号链接必须在导入阶段拒绝并报告。

### 2.6 语义要收敛

v1 只做 `git_clone` / `git_status` / `git_log` / `git_diff` / `git_pull`（`--ff-only`，
worktree 必须干净，diverged 直接拒绝）。**不做** merge / rebase / 冲突解决：
agent 没有编辑器，也没有构建/测试能力，冲突解决是“用户当传感器”，违反
`docs/08-port-philosophy.md` §1.8 的“agent 的自由到它的反馈为止”。commit/branch/stash
同理，在没有 push 的情况下没有产品理由。

### 2.7 pull 的 remote 必须由 app 决定

`.git/config` 是工作区文件，agent 可写。如果 pull 从 `.git/config` 读 origin，一次
提示注入就能改写 URL，让下一次 pull 去取另一份内容（或者让未来的 push 用用户的凭据
推到别处）。所以 clone 时由 app 记录 remote（DB 或 `filesDir` 下的 per-workspace 记录），
pull 用它；`.git/config` 里的 URL 只作为展示，不作为行为。

## 3. push：为什么不是 SSH 一级

1. **凭据。** §1.2.1 的整套设计是“app 不持有可被工具使用的凭据”。push 需要长期 token；
   如果 token 作为工具参数，密钥就进了 transcript 并发给模型服务商，违反“key 不进
   prompt”。唯一可行是 Settings 配置 remote 别名 + PAT 存 `SecureStore`，工具只认别名。
   这是**新的凭据类别**，要单独回答，不是把 `sshAllowed` 换个名字。
2. **不可撤销的是“已公开”。** SSH 的不可撤销是“远端机器上的改动”；push 会触发 CI、
   通知、镜像/fork 留存。`reversible=false` 只够表达前者。
3. **目标端代码执行。** push 一个 workflow 文件 = 在对方 CI 上跑任意代码、动用仓库
   secrets。这是供应链级别，不是“改文件”级别。
4. **外传闭环。** agent 读的全是不可信内容；提示注入的目标是把数据弄出去，push 是 app
   里唯一“带认证、持久、可发布”的外传通道。§1.6 对 URL 的披露在这个能力上会升级成结构
   性风险。
5. **强制推送与分支删除**会改写他人的历史；这不该由一次模型调用决定。

**更符合本项目哲学的做法：不给模型 push 工具。** 给用户一个 push 手势（审阅 diff 后
点按钮），和“用户点击是唯一写入”的 saved prompt / 场景提案同形。agent 可以本地 commit
（可 rewind），发布是人的动作：它没法验证构建和测试，就不该替用户按发布。

如果以后仍要做模型侧 push，最小约束：remote 别名 + 分支白名单（禁默认分支、禁
force、禁删分支）+ 每对话能力授予 `gitPushAllowed`（形状同 `conversations.sshAllowed`）
+ 首次调用授权框显示 remote URL 和 branch + 默认 `Ask`（少数值得偏离“默认不问”的地方）
+ 定时运行直接拒绝 + 结果只报 `pushed <alias>:<branch>@<sha>`，不带远端返回内容。

## 4. 它会改变的那句话

`docs/08-port-philosophy.md` §1.2 的能力边界句现在是四段（默认、SSH、URL 下载、本机
网页抓取）。clone/pull 会让它变成五代：“agent 能让 app 取回它指定的那个仓库，写进
工作区的子目录，不执行其中任何东西”。push 会再加一代，而且是最重的一代（“可以把你
指定的内容发布出去”）。这两句都必须在实现前先写进 §1.2/§1.9，而不是事后补文档。

## 5. 文档与测试义务（如果做）

- `docs/08-port-philosophy.md` 新增一节（clone/pull 并入 §1.6 的形状；push 单独一节），
  回答“为什么需要 / 为什么不是现有工具 / URL 不是中性的 / 三层开关 / 硬限制 / 诊断”。
- `AGENTS.md`、`docs/01-overview.md`、`docs/05-files-sandbox.md`、`docs/09-approvals.md`
  的边界与工具清单；`docs/11-conversation-tools.md` 若按族呈现则加 read / push 两族
  （push 必须是独立族，不能被“全选”带进来）。
- `docs/07-gotchas.md` 不变量：`.git` 的保留/排除在 checkpoint、zip、配额三处一致；
  clone 目标必须是子目录；pull 必须 ff-only + 干净；remote 由 app 决定；不执行 hooks；
  不递归 submodule；checkout 出的符号链接必须拒绝。
- 测试：`.git` 与 checkpoint/rewind 的交互、SSRF 重定向、配额中途失败不落地、
  slot 语义（`toolsJson`、`unavailable_tools`、`optIn`、`remote`、`reversible`）。

## 6. 分阶段建议

1. **v1（如果现在就要“仓库进工作区”）**：不引入 git。`download_url` 取 GitHub 的 zip，
   `extract_archive` 解到 `repos/<name>/`，agent 用普通文件工具读写。今天已经可用。
2. **v2（真 git 的第一步）**：JGit + 工作区外 git dir + checkpoint 排除规则，范围只到
   clone/status/log/diff/pull(ff-only)，匿名 https 公有仓库，无凭据。
3. **v3（发布）**：先做用户手势的 push；模型侧 push 只有在“agent 能验证自己的改动”
   （例如未来有构建/测试信号）之后才值得讨论。

## 7. 未决问题

- 私有仓库的认证模型（PAT 存 `SecureStore`？SSH key 从工作区读？两者都不该进 prompt）。
- rewind/分支切换与“git 历史已前进”的语义（方案 A 的姿态：工作区回滚，git 视为过期）。
- `.git` 外置 vs 排除，哪一个对 export/backup/quota 的破坏更小。
- 大仓库的产品上限：`maxTotalBytes` 256 MiB 对真实仓库够不够，是否需要单独的“仓库”
  配额。
- 如果只做 clone 不做 pull，“仓库更新”在移动端是否真有价值（用户可以直接重新下载）。
