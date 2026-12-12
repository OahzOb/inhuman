# 开发者日志通道（developer log channel）

**状态：设计草案（2026-12-09）。未实现。**

给开发者一条**只在前台运行**的出站诊断通道：打开 App 时补传增量日志；App 开着时，
服务器可以按需请求它把还没传的部分传上来。默认关闭、不内置任何服务器地址、只发送诊断
日志、只发往用户自己配置的上传服务器。**App 关掉就完全关掉**：没有后台任务、没有服务、
没有监听端口、没有通知、没有额外安装。

这不是普通用户功能，也不是助手工具。助手仍然没有网络、看不到日志、也不能触发这条通道；
它不改变任何工具、审批或能力边界。

---

## 1. 需求与已定范围

两个方向，合起来是一条通道：

- **方向 A（打开时补传）**：每次 App 进入前台时，把「上次成功上传之后」的诊断日志增量
  补传到上传服务器。这是「定时上传」在本项目里的诚实形态——不是后台定时，而是
  **打开/回到前台时补传**。
- **方向 B（服务器按需请求）**：开发者在服务器上排队一个请求（`flush`：把未传部分传
  上来；`full`：整段保留日志重传），手机在下一次 check-in 时领取并执行。

已定约束（2026-12-09，用户决定）：

1. 两个开关都**默认关闭**；不内置任何服务器地址或 token。
2. **只在 App 运行时接收请求和回复**；App 关掉就完全停，不装后台程序、不起常驻服务。
3. 这是**开发者工具**，不是给普通用户的产品功能；服务器是开发者自己的机器。
4. 昨晚的自动上传不再追求「夜间到服务器」：手机下一次打开 App 时补传。服务器排队的
   请求同理，等 App 再次前台才被领取。

## 2. 为什么可以没有后台

- 本项目是 sideload 安装，没有 FCM，也不该为一个开发者工具引入 Play 服务和公网推送
  端点；没有推送就不存在「服务器主动唤醒手机」。
- 常驻前台服务或后台轮询要常驻通知、耗电，而且 `targetSdk 36` 下 `dataSync` 前台服务
  本身就有时间限制；用户明确不要后台程序。
- 因此通道的全部代码只在**有可见 Activity**（`onStart`…`onStop`）期间运行；App 退到
  后台、锁屏或进程被杀之后，不存在任何能收请求的代码路径。这是结构而不是承诺：
  不新增 `Service`/`Receiver`/`WorkManager` job，不监听端口，`AndroidManifest.xml`
  不增加组件和权限（`INTERNET` 已有）。
- 代价是明确接受的：昨晚的日志在早上第一次打开 App 时才上传；服务器请求在 App 再次
  前台之前只是一个排队项。设置页和服务器列表都显示这个语义。

## 3. 数据范围与能力

- **只上传 `filesDir/diagnostics/app.log` 及其轮转归档**（`RollingLog.readText()`，
  oldest first，最多约 4 MB：1 MB live + 3 个归档）。不做对话、工作区、附件、录音的
  自动上传；**Upload conversation** 仍是手动入口和 `/conversation` 端点。
- 通道是 app 层的能力，**不进 `ToolCatalog`**；助手没有网络、不能读日志、不能触发它。
  与「日志给用户看，也给用户导出；agent 不看自己的日志」一致
  （`docs/08-port-philosophy.md` §3.5）。
- 不新增权限、不新增 manifest 组件、不加通知。
- install id 是首次启用时生成的随机 UUID（不是设备指纹）；token 存在 `SecureStore`，
  install id 和游标存 `filesDir/diagnostics/channel/state.json`。加密备份只包含数据库
  和工作区，两者都不进入备份。

## 4. 设置界面

位置：**Settings → Updates and uploads**（现有 `LocalNetworkSection`），与上传地址同在
一个区块；不新增设置分区。

| 控件 | 语义 |
| --- | --- |
| Upload server（已有） | 通道使用同一组上传地址；多个地址按现有规则依次尝试。LAN 与 Tailscale 指向同一台 dev server 时就是同一份服务器状态 |
| **Channel token**（新） | 必填；与服务器 `--token` 相同。掩码输入，只存 `SecureStore`，不进 URL、不进日志 |
| **自动上传（打开应用时补传）**（新，默认关） | 每次 `onStart` 时，如果保留日志里有上次成功上传之后的新行，就上传一次增量 |
| **允许服务器按需请求**（新，默认关） | App 前台时每 15 秒 check-in；收到 `flush`/`full` 就上传。关闭时完全不联系服务器（除自动上传那一次） |
| 状态行 | install 短 id、上次同步/上传时间与结果、待处理请求、失败原因 |

规则：

- 两个开关都需要上传地址和 token 才能打开；地址或 token 被清空时通道立即停止，状态行
  显示原因。
- 关掉开关 = 取消前台循环、取消在途请求、不再发出任何通道请求（服务器上的待处理请求
  按 TTL 过期）。
- 现有 **Upload log**（`/log`）和 **Upload recording** 不变，仍是手动整段上传；通道
  不替代它们。手动上传不推进通道游标（两条路径的服务端存储分开）。

文案明确写出：只发送诊断日志（不含提示词、消息、文件内容）；只发往你填的服务器；
只在应用前台时发生；token 等同于密码；App 关闭后不会有任何上传或请求。

## 5. 通道协议

### 5.1 身份与鉴权

- `installId`：随机 UUID v4，首次启用通道时生成，存
  `filesDir/diagnostics/channel/state.json`。服务器用短 id 指代设备。
- `token`：用户手填的共享密钥，存 `SecureStore`；每个请求带
  `Authorization: Bearer <token>`。
- 服务器以 `--token` 启动；未带 token 时 `/diag/*` 一律 403（fail closed），
  现有 `/log`、`/conversation` 行为不变。比较用 `hmac.compare_digest`。
- 明文 http 只允许私网/Tailscale 地址（复用
  `app/src/main/kotlin/com/inhuman/updates/Updates.kt` 的
  `normalizeUploadServerUrls` / `isAllowedCleartextUrl`）；公网必须 https。
- 一个 token 对应一台 dev server；多个地址应指向同一台机器（LAN + Tailscale）。不同
  token 的多台服务器不在 v1 范围内。

### 5.2 端点

手机 → 服务器（全部带 token）：

| 端点 | 请求 | 响应 |
| --- | --- | --- |
| `POST /diag/sync` | JSON：`installId`、`appVersion`、`versionCode`、`lastUploadAt`、`retainedBytes` | JSON：`request: {id, kind: "flush"\|"full"}\|null`、`pollAfterMs` |
| `POST /diag/log` | `text/plain`：增量正文 + 一行 footer；header：`X-Inhuman-Install`、`X-Inhuman-Upload`（uuid）、`X-Inhuman-Reason`（`open`\|`crash`\|`request`\|`gap`）、`X-Inhuman-Full`（0/1）、`X-Inhuman-Request`（服务请求时带 request id） | JSON：`{"saved": <bytes>}` |

开发者 → 服务器（同一 token，可在 PC 上脚本化）：

| 端点 | 用途 |
| --- | --- |
| `GET /diag/installs` | 设备列表：installId、版本、首次/最后出现、最后上传、保留字节数、待处理请求 |
| `GET /diag/installs/<id>/log` | 合并后的日志正文（oldest first，可读、可 grep） |
| `GET /diag/installs/<id>/uploads` | 每次上传的元数据：时间、reason、full、请求 id、字节 |
| `POST /diag/installs/<id>/request` | body `{"kind":"flush"\|"full"}`；排队，最多 4 条，`full` 取代待处理的 `flush` |

请求 TTL 默认 24 小时；请求在收到匹配 `X-Inhuman-Request` 的成功上传后才删除，否则下次
check-in 继续返回（at-least-once）。

### 5.3 触发时序

只在 `App` 有 resumed activity 时启动，`onStop` 时取消（包括 `OkHttp Call.cancel()`）：

1. **进入前台**：若「允许请求」开，先做一次 `sync`（把已排队的请求尽快领走）；否则若
   「自动上传」开，检查游标。
2. 有待处理请求：执行一次上传（`flush` 或 `full`）。没有请求而「自动上传」开且有新行：
   上传增量（`reason=open`）。
3. 前台期间「允许请求」开：每 `pollAfterMs`（服务器默认 15000，客户端 clamp 到
   10–300 秒）再做一次 `sync`。
4. **离开前台**：取消循环和在途请求；不做任何后台补偿。下次 `onStart` 再从第 1 步开始。
5. **崩溃后**：crash handler 只在 `filesDir/diagnostics/channel/crash.marker` 写一个
   标记（不做网络 I/O）；下次进入前台且「自动上传」开时，第一次上传用
   `reason=crash`，成功后删除标记。
6. 旋转/配置变化不得导致重复上传或卡死在途请求；没有新行时不会上传。

### 5.4 增量与游标

游标状态在 `filesDir/diagnostics/channel/state.json`：

```json
{
  "installId": "…",
  "offset": 81234,
  "anchorLine": "<last uploaded line, including its trailing newline>",
  "lastUploadAt": 1733752800000,
  "lastSyncAt": 1733752800000
}
```

- `offset` 是上次成功上传时 `readText()` 的长度（字符数），`anchorLine` 是那一行本身。
- 下次上传计划（纯函数，放 `:core:common` 以便 JVM 测试）：
  - `full` 请求 → 发送整段保留日志，`X-Inhuman-Full: 1`。
  - 首次上传（没有 state）也走整段：`reason=open`、`Full=1`。
  - `offset > text.length`，或 `text` 在 `offset - anchor.length` 处不再匹配
    `anchor`（锚点含行尾换行）→ 认为日志已轮转/被 Clear，发送整段并标
    `reason=gap`（服务器用整段替换合并日志，避免拼接错位）。
  - 否则增量 = `text.substring(offset)`；为空则不发送（除非需要为某个请求回一个空
    确认，见下）。
- 成功后只保存**实际发送快照（不含 footer）**的长度和末行；失败不推进游标，下次
  重试，不丢行。
- 空增量但需要确认服务器请求时，发送一行 footer（`empty=1`），服务器把它记入
  uploads 并移除请求，不向合并日志追加内容。
- 语义是 **at-least-once**：只有「服务器写入成功但响应丢失」时可能重复一小段；没有
  丢行的窗口。重复块在合并日志里可见，v1 接受，不做幂等去重。

### 5.5 服务器存储与开发者操作

```
logs/diag/<installId>/
  meta.json       installId、firstSeen、lastSeen、appVersion、versionCode、lastUploadAt、retainedBytes
  log.txt         合并后的日志（oldest first；Full 上传会整体替换）
  uploads.jsonl   每次上传一行：at、reason、full、requestId、bytes
  requests.json   待处理请求：id、kind、queuedAt、deliveredAt
```

`tools/dev-server.py` 扩展 `/diag/*`，继续使用 `--logs` 目录和 8 MiB 请求上限；
install id 做字符白名单和路径穿越检查；服务器不打印 token。开发者的典型用法：

```powershell
# server
C:\python314\python.exe tools\dev-server.py --port 8787 --dist dist --logs logs --token <long-random>

# client (PowerShell)
$base = 'http://127.0.0.1:8787'
$h = @{ Authorization = 'Bearer <long-random>' }
Invoke-RestMethod "$base/diag/installs" -Headers $h | ConvertTo-Json -Depth 6
(Invoke-RestMethod "$base/diag/installs/<installId>/log" -Headers $h) | Select-Object -Last 200
Invoke-RestMethod "$base/diag/installs/<installId>/request" -Method Post -Headers $h `
  -ContentType 'application/json' -Body '{"kind":"flush"}'
```

这样「看昨晚的自动上传日志」就是读合并后的 `log.txt`；「要今天还没传的部分」就是排一个
`flush`，然后等手机下一次前台 check-in。

### 5.6 失败语义

| 情况 | 行为 |
| --- | --- |
| 未配置地址/token/开关关闭 | 不发出任何通道请求；状态行说明 |
| 服务器不可达 / 超时 | 本次前台失败一次，状态行记录；轮询退避到 60 秒（不按 15 秒重试）；下一次前台重新开始 |
| HTTP 401 | 本前台会话停止 sync/upload，状态行显示「token 被拒绝」；不再重试 |
| HTTP 3xx | 视为失败（客户端禁用重定向，见 §6） |
| 其他 4xx/5xx | 记录一次；上传失败不推进游标，请求保持 pending，下次前台重试 |
| sync 响应解析失败/未知 kind | 视为「没有请求」并记一行日志（fail closed），不执行任何动作 |
| 上传成功但响应丢失 | 下次可能重复一小段；请求可能被重复执行一次，最终 TTL 内完成 |

## 6. 安全模型

- **出站且仅前台**：不监听端口、不接收入站连接、不注册推送；App 不在前台时没有线程
  在等请求。请求只能是服务器返回给 check-in 的固定枚举，不是远程命令。
- **只到用户配置的地址**：不内置 IP/host；URL 只从 `normalizeUploadServerUrls` 来；
  路径是固定的 `/diag/sync`、`/diag/log`；**禁用重定向**（含 SSL 重定向），防止被控
  服务器把上传转到第三方主机；TLS 使用系统默认校验，不做自定义信任。
- **响应是数据，不是指令**：严格解析 JSON，只接受 `flush`/`full`；未知字段忽略、
  未知 kind 拒绝；`pollAfterMs` clamp 到 10–300 秒；响应体读取上限 64 KiB；响应里的
  任何 URL、路径、命令都不执行。
- **鉴权**：`Bearer` token；服务器 `--token` 必填、常量时间比较；token 不进 URL、
  不进 `Diag` 行、不进 footer；`SecureStore` 持有，备份不含它。
- **数据范围**：只发送 app.log 的文本和元数据（版本、时区、行区间、字节数）；提示词、
  消息、文件内容本来就不在 log 里（`docs/10-diagnostics.md` 的承诺不变）。footers
  只含元数据。
- **最坏情况**：一个被攻陷/恶意配置的服务器能拿到的只是「开发者在场且开关打开时」的
  `app.log`——和手动 Upload log 发送的数据相同；它不能执行代码、不能读对话、不能
  改文件、不能在 App 关闭后做任何事。
- **服务器侧**：dev-server 仍然没有账户体系，只有一枚共享 token；它绝不能暴露到公网
  （`tools/dev-server.py` 的 docstring 和 README 都写明 LAN/Tailscale only）。请求队列
  有限量、有 TTL；`/diag/*` 没有 token 时 403。
- 诊断：App 只记录 `diag` 行（sync/upload 的 kind、字节、耗时、失败类别），不记录
  token、不记录日志正文；服务器访问日志不打印 header。

## 7. 与现有承诺的关系（实现时必须同改）

这条功能改变了两处已经写下的行为陈述，**实现提交必须同时更新文档**，否则文档会变成
下一个「注释即 bug」：

- `docs/10-diagnostics.md` 的 “There is no telemetry and no automatic upload.” 和
  「只有用户点 Share log / Upload log / Upload recording 时日志才离开设备」需要改写为：
  没有遥测；**可选的开发者日志通道默认关闭**，打开后只发往用户自己配置的服务器，
  只在 App 前台运行时发生。并新增一节描述开关、端点、游标和失败语义。
- `docs/13-product.md` 的「日志上传……只在点击时发生」需要改成「默认只在点击时发生；
  开发者通道开关打开后，打开 App 会补传增量，App 前台时服务器可以按需请求」。
- `docs/08-port-philosophy.md` 加一条决策记录：为什么默认关闭、无内置地址、仅前台、
  只到用户自己的服务器、助手不可见的开发者通道，不等同于产品所拒绝的遥测；它没有
  扩大助手的能力，也没有在用户不在场时外发数据。
- 根 `README.md` 的 “Local updates, log and conversation upload” 一节补上 `--token`、
  `/diag/*` 和两个开关的说明。
- `tools/dev-server.py` 的 docstring 补 `/diag/*`、token 和新存储目录。
- 实现后给 `docs/07-gotchas.md` 加一条不变量：**通道只在 `onStart`…`onStop` 之间
  运行；不要给它加 WorkManager、Service、Receiver 或监听端口；服务器响应只能被当作
  固定请求枚举，不能当作指令。**

## 8. 实现计划

### P1 服务器（`tools/dev-server.py`）

- `--token`、`/diag/sync`、`/diag/log`、`/diag/installs`、`/diag/installs/<id>/log`、
  `/diag/installs/<id>/uploads`、`/diag/installs/<id>/request`。
- 存储、TTL、请求队列上限、install id 校验、常量时间 token 比较、线程锁。
- 先用 curl/PowerShell 和一个假 install 验证读写和请求生命周期；现有 `/log`、
  `/conversation` 回归不变。

### P2 游标与纯函数（`:core:common`）

- `developer/DevLogCursor.kt`：给定保留文本、上一次状态和 `full` 标志，产出
  `Full(text)` / `Delta(suffix)` / `None`；成功后产出新状态。
- JVM 测试：首次（Full）、追加（Delta）、轮转导致锚点丢失（Full+gap）、`Clear` 后
  重建（Full）、空保留文本、空增量、锚点重复、超长单行、CRLF/last line 无换行。
- 状态文件的小型编解码（或直接放 app 层；若放 app 层则用 JSON）。

### P3 App 通道与界面

- `SecureStore` 新增 `KEY_DEV_CHANNEL_TOKEN`；install id 在 state 文件。
- 新 `app/src/main/kotlin/com/inhuman/diagnostics/DevLogChannel.kt`：状态读写、OkHttp
  客户端（禁重定向、超时）、sync/upload、前台控制器。
- `InhumanApp` 注册进程级 `ActivityLifecycleCallbacks` 计 resumed 数：>0 启动、
  =0 停止；或（更简单）`MainActivity.onStart/onStop` 调用——单 Activity 时两者等价，
  实现时选一处并写注释。锁屏/切后台必须真正取消网络。
- `AppDiagnostics.installCrashHandler` 写 `channel/crash.marker`（try/catch，绝不改变
  崩溃路径）。
- `SettingsViewModel`：state、两个开关、token 字段、状态行；`SettingsScreen`
  的 `LocalNetworkSection` 加控件；`values/strings.xml` 与 `values-zh-rCN/strings.xml`
  双语；设置搜索关键词。
- 复用地址解析（`normalizeUploadServerUrls`），不复制一套 URL 规则。

### P4 验证清单

1. 自动上传：有新增行的下次打开 → 一次 `/diag/log`；无新增行的再次打开 → 零请求。
2. 崩溃补传：制造一次崩溃（debug 包或 `adb shell am crash`）→ 下次打开上传
   `reason=crash`，标记被清除。
3. 按需：App 前台时排队 `flush` → 15 秒内收到上传；服务器合并日志增长；请求清除。
4. `full`：合并日志被整体替换，长度等于手机保留日志。
5. 只在运行时：App 后台/锁屏/被杀后 2 分钟，服务器无任何 `/diag/*` 请求；排队的
   `flush` 仍 pending，重新打开后完成。
6. token 错误 → 401、状态行报错、无重试；token 清空 → 开关不可用/通道停止。
7. 关闭两个开关 → 零通道流量；手动 Upload log 仍可用。
8. 首次全量（最多约 4 MB）在 LAN/Tailscale 上完成；多地址按序回退。
9. 服务器重启后 pending 请求/TTL 行为；`/diag/installs` 的 `lastSeenAt` 正确。
10. 屏幕旋转（stop→start）不会重复上传、不会卡死在途请求。

## 9. 明确不做（v1）

- **任何后台执行**：无 FCM、无 WorkManager job、无 Service、无 Receiver、无监听端口、
  无通知。App 关闭后通道完全不存在。
- 不自动上传对话、工作区文件、录音或手动 recording；那些仍是手动上传。
- 不内置服务器地址，不做账号/注册服务；只有一枚开发者自己填的 token。
- 服务器不能请求任意日志文件、任意时间段之外的动作：v1 只有 `flush` 和 `full`
  两种请求；按时间筛选由开发者在已合并的日志上做。
- 不做每条请求的确认弹窗：开关 + App 前台 + 用户自己配置的服务器就是授权；发送的
  内容与手动 Upload log 相同。若以后要「每次请求都问」，那是另一个设置。
- 不做增量 gzip（首次全量最多约 4 MB；LAN/Tailscale 上可接受），也不做服务端日志
  轮转（开发机自己清理 `logs/`）。

## 10. 未决问题（实现时定）

- **轮询间隔**：暂定前台 15 秒；若过频可改 30 秒，服务器返回的 `pollAfterMs` 也让
  以后调整不需要发版。
- **手动 Upload log 是否推进通道游标**：v1 不推进（两个端点、两份存储，互不干扰）；
  若开发者希望「手动传过的范围不再自动传」，那是 P2 的合并优化。
- **`empty=1` 确认的正文格式**：一行 footer 还是显式 header；实现时定，但要保证
  服务器不会把 footer 当作日志内容重复追加。
- **首次全量上传的压缩**：可选；先测量实际热点网络下的耗时再决定。
