# 录音剪辑：`audio_info` / `audio_silences` / `edit_audio` — 设计提案

> **状态：P0 + P1 + P3 已实现并在设备上验证（2026-11-28）；P2 不做（2026-11-28 决定）。**
>
> 用户选择离线模型后，P2（云端转写 + 按行选）的产品理由被 P3 覆盖：本机 `transcribe_segments`
> 免费给出带时间的编号行，不需要上传、不需要付费。P2 的纯逻辑仍留在仓库里（分块窗口、预算拒绝、
> 行号↔时间映射、响应解析），但**没有接任何工具**；将来若要"云端精确文字 + 离线时间轴"的混合
> 模式，从这里接着做端点调用即可。
>
> 已实现：导入上限 64 MiB（用户导入路径）、分享目标接受 `audio/*`、Files 音频播放；
> `audio_info` / `audio_silences` / `edit_audio` 三个本地工具；离线语音包（Zipformer small
> CTC，25 MB，Apache-2.0）——运行时 AAR 由 `tools/fetch-sherpa-aar.ps1` 取、模型包由用户在
> 设置里导入并按 app 内置哈希校验、`transcribe_segments` 在本机转写出带时间的编号行；许可写进
> `THIRD-PARTY-NOTICES.md`。设备实测：33 分 32 秒录音，转写 131 行、约 4 分钟（debug 构建），
> 剪辑约 40 秒、实际边界误差 17.3 ms。P2（云端时间戳 + 按行选）不再有产品必要性：P3 的本地
> 转写已经提供"按行选"，且免费、离线；其纯逻辑仍保留，作为更准文字的备选。
>
> 需求一句话：用户往会话工作区里放一个录音文件，agent 按**明确的时间段**删减它，产出一个新的、
> 能直接播放的文件；原始文件不动。
>
> **不改能力边界**：没有网络、没有新开关、没有新的权限例外。`edit_audio` 就是一次工作区内的文件
> 写入（`mutates = true`、`reversible = true`），Rewind 的检查点能把它一起回滚。
>
> 实现时改：`docs/01-overview.md`（工具清单）、`docs/03-ai-provider.md`（媒体一节）、
> `docs/05-files-sandbox.md`（配额与写入上限）、`docs/07-gotchas.md`（新增不变量）、
> `docs/13-product.md`（工具计数与产品措辞）、`docs/README.md`（提案索引与测试表）、`AGENTS.md`
> （load-bearing 条目）。

---

## 0. 结论先行

- **A 档（按时间/静音剪）可行，且是纯本地的**：三个免费、无网络的工具就够了——`audio_info`
  读时长与格式、`audio_silences` 找静音段、`edit_audio` 按 cuts 删段。剪是**流复制**，不重编码，
  不改变采样率/声道，原始文件不动。
- **B 档（按内容剪）也不需要端上模型**：Qwen 的 ASR 接口本身就返回**句级时间戳**
  （`sentences[].begin_time/end_time`），还能开**说话人分离**拿 `speaker_id`；App 只是没解析。
  真正的限制在别处：DeepSeek 的 ASR 官方只有 `text` + `duration_ms`；`speaker_id` 只在单块内
  稳定（每块 ≤5 分钟独立识别）。所以 B 档是"付费 + 分块调用 + 用户按行选"，不是"自动按人剪"。
- **C 档（"让它听起来更顺"）不做**：agent 听不到声音，判断依据只有元数据、静音标记和转写文本。
  任何"审美剪"都需要人在环路里。
- **2026-11-28 的桌面实测把边界钉死了**：一条 101 分钟的录音，桌面端用 VAD + ECAPA 声纹 +
  本地 Whisper 才做到"按人剪 + 按内容精剪"。**声纹和 Whisper 都是端上装不进去的**（§6），
  所以 App 第一版只承诺"按时间剪、按静音剪、按转写位置剪"——**不承诺"按人剪"**。这条要写进
  工具描述和产品文案，否则用户会拿"把第二个说话人剪出来"来试，然后就发现做不到。
- **"我传一个录音文件"这一步今天就是断的**，所以 P0 必须先修：导入上限 4 MiB（手机录音 10 分钟
  就超）、分享面板拒绝 `audio/*`、Files 里没有音频播放入口。没有 P0，剪辑工具做出来也没声音可剪。
- **明确不做**：设备上塞 ffmpeg、端上跑 Whisper、为时间戳新增一个 provider、单独的"一键去静音"
  开关。理由在 §6。

---

## 1. 现状：这条链路有三个断点

### 1.1 转写只有文字，没有时间戳

- `SpeechBackend.transcribe(audio, format): String`——接口本身就只交还一个字符串
  （`core/ai/.../speech/SpeechBackend.kt:31`）。
- DeepSeek ASR 的响应只解析 `text` 和 `duration_ms`（`core/ai/.../provider/deepseek/DeepSeekSpeechApi.kt:118-126`）；
  Qwen 只解析 `text` 和 `usage.duration`（`core/ai/.../provider/qwen/QwenTokenPlanClient.kt:164-171`）。
  **没有 segment、没有 word、没有 token 时间**。
- 项目里已经吃过这个事实的亏：TTS 跟读高亮是"按字符数分配时长"的估算，不是逐字对齐
  （`docs/13-product.md:168`）。
- 单次上限：8 MiB、120 秒、只收 `wav`/`opus`
  （`DeepSeekSpeechApi.kt:210,213,227`）。`transcribe` 工具层还只放行 `mp3`/`wav`/`opus`
  三种扩展名（`app/.../ui/chat/TranscribeTool.kt:53`）。
- 因此今天"转写这个录音"对一段真实录音（十分钟以上、m4a）**两次都过不去**：先是导入上限
  （§1.2），再是时长上限。

### 1.2 录音进不来：导入上限 4 MiB，分享面板不收 `audio/*`

- `WorkspaceTransfer.import` 的默认 `maxBytes` 是 `workspace.limits.maxWriteBytes`
  （`core/files/.../WorkspaceTransfer.kt:58`），而它是 **4 MiB**（`core/files/.../WorkspaceLimits.kt:16`）。
- 三条用户入口都用默认值：Files 导入（`app/.../ui/files/FilesViewModel.kt:595`）、
  分享落盘（`app/.../ui/files/SharedContent.kt:129`）、聊天菜单的"转写音频"
  （`app/.../ui/chat/ChatViewModel.kt:1163`）。
- 算一下：128 kbps 的 m4a，4 MiB 只够 **约 4 分 20 秒**；10 分钟是 9.6 MB，直接拒绝。
  工作区总量 256 MiB（`WorkspaceLimits.kt:27`），所以不是"装不下"，是单文件闸门太窄。
- 分享目标是刻意收窄的：`text/plain`、`image/*`、`application/*`（`SharedContent.kt:45`），
  注释写明"audio 和 video 不在本次请求的入口里"（`:39-40`）。而录音最常见的进站方式恰恰是
  在录音机里点"分享"。

### 1.3 剪完听不了：播放器只接了 TTS

- 播放器是现成的：`WorkspaceAudioPlayer.play(workspaceId, relativePath)`
  （`app/.../ui/common/WorkspaceAudioPlayer.kt:70`），走 DocumentsProvider URI，还带 WAV 头修复。
- 但它目前只服务 chat 里的朗读（`app/.../ui/chat/ChatScreen.kt:751,7956`）。Files 的预览只覆盖
  文本与图片（`app/.../ui/files/FilesScreen.kt:622-680`），其余类型走 `ACTION_VIEW` 交给外部
  app（`:1394-1412`）——也就是说，剪完想听一遍，要离开 app、绕到系统播放器、再回来。
- 结果不是"听不到"，而是**迭代太贵**：而"再剪短一点"这个动作，正是剪辑这件事的主循环。

### 1.4 写入有 4 MiB 单次上限，内存里也放不下

- `WorkspaceTool.writeBytes` 用 `maxWriteBytes`（4 MiB）卡单次写入，并且整段进内存
  （`core/files/.../WorkspaceTool.kt:126-141`）。
- 一小时 44.1 kHz 单声道 16-bit PCM 是 **318 MB**，既超 4 MiB 也超 256 MiB 的工作区总量；
  一小时 128 kbps 的 m4a 是 57.6 MB，只超单次上限。
- 结论：`edit_audio` **不能走 `writeBytes`**，必须流式写盘、在开始前用 `quotaRefusal`
  （`core/files/.../SessionWorkspace.kt:247`）算一次总量。

### 1.5 平台件已经具备，不需要第二个运行时

- `MediaExtractor` 与 `MediaCodecList` 已在 `app/.../ui/common/AudioDiagnostics.kt` 里被用来探测
  容器与解码器；`MediaMuxer` 本仓库还没用过，但它是平台自带件；WAV 还有一份完整的纯 Kotlin
  头解析与修复（`core/ai/.../speech/Wav.kt:96` `durationMillis`、`:125` `facts`）。
- 所以音频剪辑是"把已有的平台 API 接起来"，不是引入一个新引擎。`MediaMuxer` 的具体行为
  （哪些输出容器接受哪些编码、mp3 帧能否直接写）是 P0④ 要实测的第一件事，本提案不假设。

---

## 2. 三档能力，只做 A 档

| 档 | 用户说的话 | 需要什么 | 可行性 | 决策 |
| --- | --- | --- | --- | --- |
| A | "去掉开头 3 秒""把 2:10–2:40 删掉""把所有超过 1.5 秒的停顿压掉" | 容器解析 + 帧对齐的流复制（+ 静音检测） | 完全本地、免费、可 Rewind | **P1 做** |
| B | "把说错的那段删掉""去掉所有'呃'""从讲预算那部分开始""第二个女生讲的部分" | 带句子时间戳的转写 + 用户按行选 | Qwen ASR 直接给句级时间戳和 `speaker_id`；DeepSeek 不给 | **P2，付费、显式选择**；不做全自动按人剪 |
| C | "让它听起来更顺""挑个好听的版本" | 听觉判断 | agent 听不到 | **不做**；人能听，agent 只能提供可检查的 cut 计划 |

设计上的一个硬规则：**cut 边界应当落在静音里**。`edit_audio` 只做被要求的事（给定毫秒就剪给定
毫秒），由 `audio_silences` 提供静音边界、由模型或用户决定用哪一条。这样"为什么剪在这里"是可
检查的，而不是藏在 DSP 的自动吸附里。

---

## 3. 工具设计

### 3.1 目录元数据

| 工具 | `mutates` | `reversible` | `paid` | `workspaceBound` | `optIn` | `gatedByMediaConfig` |
| --- | --- | --- | --- | --- | --- | --- |
| `audio_info` | false | — | false | true | false | **false** |
| `audio_silences` | false | — | false | true | false | **false** |
| `edit_audio` | true | true | false | true | false | **false** |
| `transcribe_segments`（P2） | false | — | **true** | true | **true** | **true** |

前三个**刻意不挂 `gatedByMediaConfig`**：它们不调用任何付费后端，用户没配 ASR/TTS 也应该能剪
录音。把它们塞进媒体门控会让"没买媒体后端的人没有剪辑"——那是配置门槛冒充能力门槛。

`transcribe_segments` 还多一道**后端能力门**：只有当前配置的 ASR 后端能给出句级时间戳时才
出现（Qwen 可以，DeepSeek 不行）。能力不可用时工具**缺席**，不是调用了再报错——和
`gatedByMediaConfig` 的"缺席而不是灰行"是同一条规则。

P1 的三个把工具计数从 46 推到 49（`docs/13-product.md:198` 是今天的计数），P2 再加一个到 50。
`ToolCatalog` 是平台无关的（`core/ai/.../tools/ToolCatalog.kt:373-380` 是 `transcribe` 的先例），
条目加在那里，实现留在 `:app`（§3.6）。

### 3.2 `audio_info` — 时长、容器、编码、可剪精度

参数只有一个 `path`。WAV 走 `Wav.facts`（纯 Kotlin，不需要 platform 解码器），其他容器走
`MediaExtractor` 取第一条音轨的 `MediaFormat` 与 `durationUs`。

返回（示例）：

```
path: rec.m4a
container: mp4, codec: aac, 1 ch, 44100 Hz, 128 kbit/s
duration: 00:10:32.480 (632480 ms)
size: 9.2 MB
cut precision: one AAC frame = 23.2 ms
```

- `cut precision` 这一行是给模型看的：它解释了为什么 `edit_audio` 返回的生效区间可能和请求差
  十几毫秒，避免模型把"帧对齐"当成工具出错反复重试。
- 不是音频就报错并说明看到的是什么（沿用 `TranscribeTool` 的拒绝风格：`unsupported audio
  format: .<ext>`），不做"空成功"。
- 有视频轨的文件：明确拒绝并说明"这是带视频的容器，抽音轨是另一个操作"——不静默丢视频。

### 3.3 `audio_silences` — 静音段地图

参数：

| 参数 | 默认 | 范围 | 说明 |
| --- | --- | --- | --- |
| `path` | 必填 | — | 工作区音频路径 |
| `min_silence_ms` | 800 | 100–60000 | 短于此的静音不算一段 |
| `threshold_db` | -40 | -80..0 | 20 ms 帧的 RMS 低于它算静音 |
| `max_results` | 200 | 1–1000 | 返回条数上限，超出要明说 |

实现：解码到 PCM（单声道，2:1 降采样后 ≤24 kHz 即可做能量判断），按 20 ms 帧算 RMS，带 3 帧
迟滞（避免咔哒声被切成碎片），再把短于 `min_silence_ms` 的段并回语音。**流式解码，内存 O(1)**：
一小时 PCM 不落内存，只累计帧能量。

返回（示例）：

```text
decoded 632480 ms, mono 24000 Hz, -40 dBFS, >= 800 ms
silent spans: 12 (214.6 s, 34% of the file)
 1. 00:00:00.000-00:00:08.420  (8.4 s)  head
 2. 00:02:05.480-00:02:11.900  (6.4 s)
 ...
```

两处必须说清楚：

- **这些是源时间**，`edit_audio` 也是按源时间剪的；删完之后的时间轴会前移。
- **头尾静音单独标记**（`head`/`tail`），因为"去掉开头结尾的空场"是最常见的请求，模型不该
  去算第 1 条是不是从 0 开始。
- 解码循环里每帧检查 `ensureActive()`：一小时的解码在慢设备上可能十几秒，用户按"停止"必须
  真的停，不能等解码跑完。这条要写进 gotchas，`run_javascript` 的超时同理
  （见 `AGENTS.md`）。

### 3.4 `edit_audio` — 按 cuts 删段

参数：

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `path` | 必填 | 源文件 |
| `cuts` | 必填 | `[{start_ms, end_ms}]`，**要删掉**的区间，源时间 |
| `output` | `<base>-edit.<ext>` | 输出路径；已存在则拒绝（不覆盖） |

语义规则（归一化，全部可测）：

1. 每个区间取整到毫秒，`start < end`，钳到 `[0, duration]`。
2. 排序后合并重叠/相邻区间。
3. 拒绝：空 `cuts`；删完剩余 < 200 ms；`cuts` 超过 1000 条；`output` 已存在；输出扩展名
   既不是 `.wav` 也不是与源相同。
4. 输出名冲突（默认名）时按 `WorkspaceTransfer` 的 `" (2)"` 规则起名，绝不覆盖。

两条写入路径：

- **WAV**：按 `blockAlign × 样本序号` 精确切字节，重写 44 字节头（复用 `Wav.repair` 的
  `fmt` 块逐字节复制），样本级精确，误差 0。
- **其他容器（P1 支持 mp4/m4a、ogg/opus；mp3 待 P0 实测）**：`MediaExtractor` 逐 range
  seek + `readSampleData`，`MediaMuxer` 写第一条音轨，`presentationTimeUs` 减去已删时长。
  `minSdk` 是 34（`app/build.gradle:24`），`MUXER_OUTPUT_OGG`（API 26 起）可用，所以 ogg 不必
  走重编码。**边界只能落在帧上**：每个 range 的起点取"第一个起始时间 ≥ 请求值"的采样缓冲，
  终点同理，误差 ≤ 一帧（AAC 1024/44100 ≈ 23.2 ms，Opus 20 ms）。

`edit_audio` 的这两条路径都**不解码、不编码**：它只搬字节，所以没有二次有损、没有编码器质量
问题、耗电接近文件复制。P1 里需要解码的只有 `audio_silences`，`transcribe_segments` 是 P2。

结果必须**报告实际生效值，不是请求值**：

```text
wrote rec-edit.m4a (5.8 MB, 00:08:41.260)
removed 4 spans (92.2 s): applied 0.000-3.011, 130.480-160.512, ...
max boundary error: 11.6 ms (one AAC frame)
source untouched: rec.m4a
```

这是项目一贯的"损失要报"（文档转换的 `LossReport` 同理）：剪掉的比你要求的多一帧，必须让模型
和用户看见。

写入与配额：

- 先扫一遍算准输出字节数（流复制=保留段采样字节之和；WAV=样本数×`blockAlign`+头）。
- `workspace.quotaRefusal(stagingBytes=0, stagingFiles=0, replacedBytes=0, addsFiles=1,
  newBytes=size)` 一次判总量；再判 `reservedFreeBytes`（64 MiB）。
- 额外单次上限 **64 MiB**（与 `download_url` 同量级），防止一次调用吃掉 1/4 工作区。
  这个数**不**复用 `maxWriteBytes`：4 MiB 是"模型一次写进内存的文本"的闸门，而音频是从文件
  流到文件，内存占用与体积无关。
- 写到 `<output>.part`，成功才 rename；失败删掉半成品，源文件始终不动。

### 3.5 `transcribe_segments`（P2，付费、显式选择）

不是"盲分窗"，而是让 ASR 直接交还**带时间的句子**。阿里云 DashScope 的同步 ASR
（`qwen-audio-3.1-asr-flash`：单次 ≤5 分钟、接受 Base64 Data URI）返回
`sentences[].begin_time/end_time/text`，可用 `enable_words` 到字级；再加
`speaker_diarization_enabled: true` 就返回 `sentences[].speaker_id`。App 现在的 Qwen ASR
调用走同一个多模态生成端点，但只解析了 `text`——所以这一步是**改请求参数和解析**，不是
引入新模型、不是新 provider。

流程：

1. `audio_silences` 找大停顿，把音频切成 ≤5 分钟的块，切点落在静音里（单声道副本，不动原文件）；
2. 逐块取时间轴：**线上带时间戳的后端**（Qwen ASR）或**本地离线扩展包**（§3.5.1），两者取其一；
3. 每块结果加上块偏移，拼成一张"行号 + 起止时间 + 说话人 + 文字"的表；
4. 工具结果直接给出这张表——用户在对话里就能读，然后说"从第 12 行剪到第 45 行"或引用一句
   原文（ASR 有错字，行号 + 时间是主锚点，原文是辅锚点）；
5. agent 把选中行映射成毫秒区间，用静音边界收边，调 `edit_audio`。

两条时间轴来源都没有时（没装离线包、也没配带时间戳的 ASR），`transcribe_segments` **缺席**
（不是调用后失败），工具描述直接写"装离线包，或配置一个带时间戳的语音识别服务"。

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `path` | 必填 | 工作区音频 |
| `chunk_s` | 240 | ≤300（接口的 5 分钟上限）；切点吸附到静音 |
| `max_calls` | 12 | 超过就先拒绝，**不先花钱** |
| `speaker` | false | 打开说话人分离，结果带 `speaker_id` |

- 拒绝发生在**第一次请求之前**：`这条录音 101 分钟，按 4 分钟切块是 26 次调用，超过 12 次上限`。
  按次计费的工具有义务先报价。
- 精度：句子边界由 ASR 给出（通常几十到几百毫秒），再用 `audio_silences` 收边——这是 42 秒
  盲窗口做不到的。
- **跨块限制**：`speaker_id` 只在单块内稳定（每块独立识别），所以不做"全片按人自动剪"；
  用户按块读、按行选，或 agent 逐块提议、用户确认。**全自动的"第二个女声"仍然不行——这正是
  曲线救国：认人交给用户的眼睛，机器只负责把字变成时间。**
- 只有 Qwen 这条后端有时间戳。DeepSeek ASR 官方只返回 `text` + `duration_ms`，所以只配了
  DeepSeek 的用户走 P1 + 手报时间。
- 成本示例写进工具描述：30 分钟录音约 6 次调用，100 分钟约 21 次。

**实测补充（2026-11-28，桌面端）**：用同一思路在 Windows 上处理一段 101 分钟的中文录音
（一节课，4 位女性轮流讲），本地 faster-whisper small/int8/CPU 转写 7 分钟音频约 3 分钟出文字，
据此把"开头 14 秒的寒暄 + 结尾 66 秒的主持人串场"从 33.5 分钟的片段里精确剪掉，边界由文字
决定而不是靠波形猜。这验证了两件事：第一，**按内容剪必须先把那一段变成文字**；第二，
**边界检测不需要全片**——只转写候选边界前后 2–3 分钟就够，成本是整片转写的 1/5 左右。所以
工具描述应建议：先 `audio_silences` 找大停顿，再只对停顿附近的块调 `transcribe_segments`。

**兜底：两段文本对齐（2026-11-28 讨论记录）**。如果所选后端"文字准、没时间戳"（DeepSeek），
而另一个后端"有时间戳"（Qwen），可以把两份转写按字符做 LCS / DTW 对齐，把 Qwen 的时间映射到
DeepSeek 的文字上。代价是同一段音频付两次钱；两份文本的错字和专有名词差异需要置信度标记，
低置信度的句子必须让用户确认，不能静默对齐。**如果 Qwen 的文字本身就够准，直接用 Qwen 更省**
——所以这个兜底只在实测证明"DeepSeek 明显更准、且用户愿意付两遍"时才有价值，不进 P2。
端上离线 ASR 若将来以 P4"可下载扩展包"的形式出现，它天然就是"有时间戳的那一侧"，但同样要先过
体积/速度/许可三问。

### 3.5.1 时间轴来源 B：可下载的离线扩展包（2026-11-28 追加）

用户不应当被要求"必须有 Qwen"。离线转写做成**扩展包**：App 不带完整引擎，用户按需下载。

**包里是什么、包里不是什么**（这条是硬约束）：

- **下载的只有模型权重 + 词典/配置（数据）**，用签名清单 + SHA-256 校验，存应用私有目录，
  不计入工作区配额，设置里显示体积、可删除、可换档；
- **推理运行时（AAR）随 APK 发布，不下载**。从网络下载可执行代码是供应链风险，也让"这个 App
  装好后不会自己长出代码"这句话不再成立——模型权重是数据，不是代码，这条线不能模糊。

**包的清单与校验已落地（2026-11-28，未接下载/UI）**：
`app/…/ui/chat/audio/OfflinePack.kt` 定义了清单格式
（`id`/`version`/`runtime`/`license`/`files[name, bytes, sha256]`）和它的校验规则——
**文件名必须是一段普通名字**（拒绝 `../x`、`a/b`、绝对路径：清单是远端输入，不能当路径用）、
重复名、非正大小、坏 hash、总量超过 256 MiB 全部拒绝；`runtimeMatches` 拒绝与随包 AAR 版本
不匹配的模型（模型↔运行时错配是 sherpa-onnx 的真实故障）；`verify` 逐文件按大小 + SHA-256
校验，并把「缺失 / 大小不符 / 哈希不符」分成三种可读的拒绝（对应重新下载、下载不完整、
被替换或拿错文件三种处理）；`canonicalJson()` 是将来要签名的那份字节。`OfflinePackTest` 覆盖。
**已实现（2026-11-28）**：`tools/fetch-sherpa-aar.ps1` 下载 sherpa-onnx 2.0.3 的 AAR、校验
SHA-256、只保留 arm64-v8a 后写入 `app/libs/`（gitignore，仓库保持轻；构建时没有它就没有引擎，
`BuildConfig.HAS_SHERPA = false`）；设置里 **离线语音包** 一栏可导入/移除，导入时按 app 内置的
`OfflinePacks.ZIPFORMER_SMALL_CTC` 哈希逐文件校验后原子换入私有目录；`transcribe_segments`
工具只在"构建带引擎 + 包已校验"时注册与显示（`ToolCatalog.gatedByOfflineAsr`）；工具的转写
用引擎自己的端点切分（每 1 秒喂一次、`isEndpoint` 收段），段内用 `SegmentSlicer` 按字符比例
分配时间——因为该模型的 `tokens` 数组是 byte-level BPE 词表符号而非文字，`result.text` 才是
正确文本，两者无法按固定映射对齐（`docs/07-gotchas.md` A34）。设备实测：引擎 init 891–940 ms，
33 分 32 秒录音在本机转写 **131 行**、约 **4 分钟**（debug 构建；P3 之前的 PoC RTF 0.0241），
包导入 + 校验 + 引擎打开两分钟内通过。

**还没做的**：把打包好的 zip 放到发布页（GitHub Releases 或更新服务器）供用户下载——这是分发
动作，不是代码。设置里没有"换档/大模型"入口，第一版只有这一档。

**运行时与模型（2026-11-28 桌面 PoC 实测后修订）**：

- 运行时：[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)（k2-fsa，Apache-2.0，官方
  Android AAR，维护活跃）——v2.0.3 的 **offline 与 online** 识别器都在同一台平板上跑通了；
  **体积成本（2026-11-28 实测 AAR）**：整个 AAR 50 MB，其中 native 库 arm64-v8a **31.4 MB**
  （`libonnxruntime.so` 21.2 + JNI 5.1 + C API 4.8 + C++ 0.3）、armeabi-v7a 22.0 MB、
  x86 37.0 MB、x86_64 35.7 MB。只保留 arm64-v8a（minSdk 34 的现实设备）时，**APK 约 +31 MB**；
  这是实现前必须确认的体积代价，也是"运行时进 APK、模型权重下载"这条决定的另一面；
- **Paraformer 实测（offline，78 MB int8）**：33 分 32 秒的 48 kHz 立体声录音切成 78 个 25 秒段，
  共 **18,255 ms**（**RTF 0.0093**），但两个硬限制：① **整段长音频会返回空文本**（5.6 s 参考音频
  正常，120 s 和 33.5 min 都是 0 字），必须先按静音切段；② 只支持 `greedy_search`，
  **不支持热词、不返回字级时间戳**（`timestamps` 是空数组）；
- **分层细化实测**（不依赖字级时间戳的做法）：25 秒粗段 + 边界段切 2 秒窗重转 + 静音收边，
  两个已知边界在桌面落到 **+0.2 s / +0.1 s**，在平板上落到 **-0.84 s / +0.14 s**；
- **Zipformer 实测（online，25.12 MB int8，2026-11-28 同一台平板）**：
  `streaming-zipformer-small-ctc-zh-int8-2025-04-01`（`model.int8.onnx` **25.12 MB** +
  `tokens.txt` + 可选 `bbpe.model` 0.24 MB，HF 卡片声明 **Apache-2.0**），经 sherpa-onnx 2.0.3
  的 online 识别器：init **1,246 ms**，同样的 78 个窗口 / **1,954.4 s** 音频解码 **47,099 ms**
  → **RTF 0.0241**（约 41× 实时），**77/78 个窗口返回字级时间戳**（第 78 个是 615 ms 的静音尾巴，
  0 token 属正常）。代价是文字质量明显低于 Paraformer：这段录音里"坚振圣事"被写成
  "赠甚是/坚正盛世/獐赠盛世"，还夹了 `<unk>`；Paraformer 也错，但错得更接近原音；
- **结论**：P3 选 **Zipformer small CTC**——它不是最快、也不是最准，但它是唯一**许可明确 +
  自带时间戳 + 25 MB** 的组合，时间戳正是"按内容找段落"的前提；文字质量用"静音收边 + 用户按行
  选"来兜底，需要更准文字时再走 P2 的联网转写做对齐。Paraformer 只作为"不要时间戳、许可确认后"
  的对照档；
- 热词有实际价值：这条录音里"坚振圣事/圣神/圣洗/傅油"都被小模型写成了近音词。Zipformer small
  CTC 支持热词时需要 `bbpe.model`（已在包里），但热词属于 P3 之后的打磨，不阻塞上线。

**许可核对（2026-11-28）**：运行时的许可与**模型权重**的许可是两件事，而后者没有全部核清：

| 候选 | 体积 | 许可（核实到什么程度） | 结论 |
| --- | --- | --- | --- |
| sherpa-onnx 运行时（AAR） | 随 APK | k2-fsa 项目标注 Apache-2.0；但 v2.0.3 发布压缩包里**没有 LICENSE 文件** | 可用；随 App 分发时补 NOTICE，并在发布前再核一次 |
| Zipformer small CTC zh int8 | 约 26 MB（streaming，需要 online 管线） | HF 仓库卡片声明 **apache-2.0** | **许可最明确的候选**；离线接口适配待验证 |
| paraformer-zh-small（ONNX 转换） | 78 MB（PoC 实测） | 转换仓库**无 LICENSE、卡片无许可字段**；上游 FunASR 的代码是 MIT，但**权重单独授权**：FunASR Model Open Source License v1.1 允许使用/修改/分享，要求**署名并保留模型名**，另含免责、社区行为条款与违约终止 | 需要 Paraformer 原始模型卡确认 + 第三方 ONNX 转换的许可未声明 → **不作为默认发布** |
| SenseVoice small（ONNX） | fp32 941 MB；社区 int4 约 130 MB | 代码 MIT；官方澄清：**官方 SenseVoiceSmall 权重允许商用**，须遵守 FunASR Model License（署名 + 保留模型名）；第三方转换另论 | 许可上可商用但体积/转换来源要再确认，列为备选 |
| Zipformer zh（大档） | 约 169 MB | 资料标注 Apache-2.0，权重仓库内未核实 | 体积大，后选 |

（依据：FunASR 的 [LICENSE](https://github.com/modelscope/FunASR/blob/main/LICENSE) 是 MIT，但
[README 的 License 一节](https://github.com/modelscope/FunASR#license)明确"预训练权重另行授权"，
条款在 [MODEL_LICENSE](https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE)；
SenseVoice 的 [README License 一节](https://github.com/FunAudioLLM/SenseVoice#license)记录了官方
对商用与署名义务的澄清。这些是外部条款，会变；打包前以当时的模型卡为准。）

**这不是流程洁癖**：APK 里装的是**权重**，运行时的 Apache-2.0 不覆盖权重；而 PoC 用的那份
Paraformer 转换恰恰是许可最不清楚的一个。所以 P3 的默认候选改为**许可明确的 Zipformer small
CTC**（需要先把 online 管线适配好），或 SenseVoice（商用明确但要署名并确认转换来源）；
Paraformer 只有在确认原始模型卡与转换许可之后才可以用。

（FunASR 的模型许可不是 OSI 许可：它有一条禁止"无端贬损"的社区条款，违约即终止授权。
对一个不开源到 OSI 要求的项目不是问题，但要在 `THIRD-PARTY-NOTICES` 里原样记录。）


**P2：不做（2026-11-28），纯逻辑保留但未接线**：`app/…/ui/chat/audio/` 里的
`SpeechWindows.kt` 与 `AsrTranscriptParser.kt` 是"云端精确文字 + 离线时间轴"这条备选路线的
基础（分块窗口、调用前预算拒绝、行表与"这个后端能不能给时间戳"的判定），都有 JVM 测试，
**但没有被任何工具或界面引用**。产品的"按内容找段落"由 P3 的本地转写承担；保留这些逻辑是因为
将来若要做混合模式，缺的只是 DashScope 端点调用与对齐，而不是重新设计。`TranscriptTable.kt`
不同：它是 `transcribe_segments` 的表格实现，属于在用代码。
`SpeechWindows.kt`、`TranscriptTable.kt` 与 `AsrTranscriptParser.kt` 把 P2 里不依赖网络的部分
做完了——语音段取静音补集、按静音边界把语音段打包成 ≤5 分钟的窗口（单个超长语音段会被切开，
并标记 `wholeUtterance = false`，因为窗口首尾的词会被切到）、**发出第一次请求之前的预算拒绝**
（窗口数超过 `max_calls` 时先报算式和上限）、"行号 → 时间区间"的严格映射（越界/反向选择返回
null，绝不悄悄放宽）、把切点吸附进相邻静音的 `padToSilence`（每侧最多 500 ms），以及**能力判定**：
`AsrTranscriptParser` 从响应里读出 `sentences[].begin_time/end_time`（含 `speaker_id`）或只读出
`text`，`hasTimestamps = false` 就是"这个后端不能按行选"的答案——工具必须据此**缺席**，而不是
调用后失败。`SpeechWindowsTest` / `TranscriptTableTest` / `AsrTranscriptParserTest` 覆盖。
**故意没有注册成工具**：`transcribe_segments` 还差两件事——把请求真正发到 DashScope 的 ASR 端点
（§3.5.1 之前的 Qwen 端点改动），以及"按次计费"的产品决定。

**能力和代价**：

- 本地、免费、**音频不出设备**——这是一条纯本地能力，不是新的外泄例外，不需要 consent；
- **设备实测（2026-11-28，小米平板 / Android 15 / arm64）**：模型加载 1.84 s，78 段 1954.4 s
  语音解码 **18.3 s**，**RTF 0.0093**，单段中位 240 ms，峰值 RSS **477 MB**，温升 0.7 °C；
  33.5 分钟录音的处理成本是 18 秒 CPU。桌面 RTF 0.011，两端等价；
- 与 DeepSeek 文字的字符一致率实测 **82.4–97.0%（平均 88.4%）**，85% 的字符落在 ≥3 字的连续
  匹配段里——"离线时间轴 + 线上准确文字"的对齐可行，但剩余约 15% 要标置信度让用户确认；
- 工具门控：`transcribe_segments` 的时间轴来源 = 离线包（已装）→ 线上后端（已配且支持时间戳）
  → 都没有则缺席。两个来源的结果格式完全一致，上层 agent 和 UI 不需要区分。

**PoC 状态**：桌面与设备两轮都已通过（边界细化 ±0.84 s / +0.14 s，两端在 ±1 s 内）。落地前
剩下的 gate 是：① 换成支持 `modified_beam_search` 的模型以拿到热词（术语准确率）；② 扩展包的
下载 / 签名校验 / 私有目录 / 删除换档；③ 与 `edit_audio`、`audio_silences` 的集成与 UI。

### 3.6 代码落点与测试

全部留在 `:app`（不新建 Gradle 模块）：

```text
app/src/main/kotlin/com/inhuman/ui/chat/audio/
  AudioPlan.kt      纯 JVM：区间归一化、合并、补集、格式化
  SilenceMap.kt     纯 JVM：帧能量 → 静音段（迟滞、最短长度、头尾标记）
  WavSplice.kt      纯 JVM：基于 Wav 的样本级切分与头重写
  AudioInspector.kt Android：MediaExtractor/MediaFormat + Wav.facts → 元数据
  AudioRewriter.kt  Android：MediaMuxer 流复制、.part 写入、配额与取消
  AudioTools.kt     四个 Tool 实现（含 P2）
app/src/test/.../audio/{AudioPlanTest,SilenceMapTest,WavSpliceTest}.kt
app/src/androidTest/.../audio/AudioRewriterTest.kt
```

为什么不建 `:core:audio`：纯逻辑部分（区间数学、静音判定、WAV 字节）足够小，`:app` 已有
JVM 测试先例（`MediaAvailabilityTest`、`PdfVisionPagesTest`），而多一个模块会让每次构建都
为它付钱；`:core:documents` 独立是因为文档格式被 repository 和工具同时消费，音频没有第二个
消费者。

注册点在 `ChatViewModel.buildTools` 里 `TranscribeTool` 附近（`ChatViewModel.kt:6828-6830`），
但三个本地工具放在 `speechBackend(...)` 分支**之外**，只要求 `workspace != null`：

```kotlin
if (workspace != null) {
    add(AudioInfoTool(workspace))
    add(AudioSilencesTool(workspace))
    add(AudioEditTool(workspace, freeSpaceBytes))
}
```

`ToolCatalog.permits(selected, name)` 仍在前面把关；`workspaceOk` 为假时 `buildTools` 不建
工作区工具、picker 也不显示（`ToolCatalog.visible(..., includeWorkspaceBound = false)`），
与 `AGENTS.md` 的围栏自检规则一致。

### 3.7 播放（P0，体验闭环）

复用 `WorkspaceAudioPlayer`，在 Files 的音频行加一个播放/停止动作（按扩展名判断
`m4a/mp3/ogg/opus/wav/aac/flac`），一行状态显示当前文件名与时长。播放器已经是"给相对路径就能
放"的形状，不需要改它的核心；要加的是 Files 的 `isPlaying` 状态与生命周期释放。

另一个可选入口：`edit_audio` 的结果行后面放一个"试听"chip。P1 不做——Files 能听就够了，
工具行是通用渲染，专用 chip 属于 UI 扩展。

---

## 4. 阶段

| 阶段 | 内容 | 估算 | 依赖 |
| --- | --- | --- | --- |
| **P0 前置** | ① 用户导入路径的单文件上限 4 MiB → 64 MiB（模型写入仍 4 MiB）；② 分享目标接受 `audio/*`（单条、复制、白名单加一类）；③ Files 音频播放；④ 格式矩阵实测（m4a/opus/wav/mp3 的 extractor/muxer 行为、帧长、切点误差） | 1.5–2 天 | 无 |
| **P1 核心** | `audio_info`、`audio_silences`、`edit_audio`（WAV 精确 + 容器流复制）、catalogue、JVM 测试、设备测试、文档 | 3–5 天 | P0④ 的实测结论 |
| **P2 按内容（线上时间轴）** | `transcribe_segments`（Qwen 句级时间戳 + 可选 `speaker_id`、分块报价、optIn）+ 与 `audio_silences` 的收边界工作流；**时间轴来源做成可插拔**，P3 接离线包时上层不变 | 3–4 天 | P1 |
| **P3 离线时间轴** | 可下载的离线 ASR 扩展包（sherpa-onnx AAR 随包 + 26–200 MB 中文非自回归模型，按档位）、签名校验、私有目录存储、设置里的下载/删除/切换；`transcribe_segments` 增加"离线"来源 | 4–6 天 + 真机验证 | 模型选型/许可、目标机 RTF、包体预算 |
| **P4 可选** | 解码重编码路径：响度归一（`loudnorm` 同级）、交叉淡化、降噪；多段淡入淡出 | 未估 | 用户提出真实需求再谈 |

P0 的 ① 是两个数：`WorkspaceLimits` 新增 `maxImportBytes = 64 MiB`（**只给用户主动导入的
三条路径**用），`maxWriteBytes` 原样保留给模型。把两者混成一个数，等于让模型的一次写入和用户
选的一个文件受同一个闸门约束——这正是今天"录音进不来"的成因。

---

## 5. 验收

**JVM（无设备）**

- `AudioPlanTest`：重叠合并、相邻合并、越界钳制、全删拒绝、1000 条上限、补集正确、格式化。
- `SilenceMapTest`：纯静音文件、全语音文件、1 帧咔哒不切段、阈值边界、头尾标记、`min_silence_ms`。
- `WavSpliceTest`：44.1 kHz/16-bit、8 kHz/8-bit、float32、奇数字节 padding、头重写与原
  `fmt` 块逐字节一致。

**设备（`connectedDebugAndroidTest`）**

- `AudioRewriterTest`：一段 3 s 的 m4a 切掉 1 s，`audio_info` 报的时长落在 ±1 帧内；输出能被
  `MediaPlayer` 打开；源文件字节不变；`.part` 不残留。
- 拒绝用例：output 已存在、cut 越界、带视频轨的 mp4、非音频文件。

**手工验收剧本（必须真机跑）**

1. 传一段 10 分钟 m4a（>4 MiB）→ 导入成功（P0①）。
2. "读出时长和格式" → `audio_info` 数字与人耳/系统播放器一致。
3. "去掉开头 3 秒，删掉 2:10–2:40" → `edit_audio`；Files 里播放，听不到头 3 秒，2:10 之后
   直接接 2:40。
4. "把所有超过 1.5 秒的停顿压到 0.3 秒" → `audio_silences` + 多段 `edit_audio`；总时长减少量
   与静音总量对得上。
5. 停止按钮：解码/复制途中按停止，turn 立即结束，没有半成品。
6. Rewind：回滚到剪辑前，输出文件消失、源文件完好。

**P2（设备 + 真 key）**

- 一段 6 分钟的双人录音：`transcribe_segments` 返回"行号 + 起止时间 + speaker_id + 文字"，
  用户选第 3–17 行，`edit_audio` 剪出的时长与这两行的时间差一致（±1 s）；
- 配置的是 DeepSeek ASR 时，`transcribe_segments` **不在工具集里**（能力门），而不是调用后报错；
- 分块边界落在静音里：任意一块的起点前后 0.3 s 是静音，ASR 不会看到半个字。

**反例（必须失败且信息可读）**

- 空 cuts；删光整段；`output` 指向已存在文件；给一个 `.mp4`（有视频轨）；给一个图片。

---

## 6. 被拒绝的选项

| 选项 | 为什么拒绝 |
| --- | --- |
| 设备上打包 ffmpeg | 第二个运行时、APK +30 MB、一种新的攻击面，而且 `AGENTS.md` 的"不加第二个 runtime"直接否掉。现有 `MediaExtractor`/`MediaMuxer` 覆盖了本项目需要的容器子集 |
| 端上跑 Whisper（faster-whisper / whisper.cpp） | 自回归解码，模型 75 MB–1.5 GB，手机上 RTF 远高于非自回归模型，长录音不可用；离线转写改走 sherpa-onnx + 中文非自回归模型（§3.5.1），时间戳是它的原生输出 |
| 把 ASR 引擎二进制做成可下载 | 从网络下载可执行代码是供应链风险，也让"装好的 App 不会自己长出代码"不再成立。引擎 AAR 随包，扩展包只下载模型权重（数据），签名清单 + SHA-256 校验 |
| 端上跑声纹模型（ECAPA / speechbrain / pyannote） | 与 Whisper 同因，且更重：桌面实测用 ECAPA-192 + 层次聚类才能把 4 位女性分开；同一条录音上，纯 MFCC 均值聚类（不需要模型）的簇间距离只有 0.001–0.05，完全分不开。APK 体积、推理耗时和"不加第二个 runtime"三条都过不去，所以 App 不做"按人剪" |
| 为时间戳新增一个 provider | 新密钥类型、新的上传披露、新的付费方，是 `docs/08` §1.2.1 级别的决定，不是剪辑工具能顺带做的 |
| 单独的"一键去静音"开关 | 阈值与最短时长是判断题，做成一个开关就把判断藏进默认值；`audio_silences` + `edit_audio` 让每一段为什么被删都留在对话里 |
| 自动"变好听"（EQ、响度、降噪） | agent 听不到，任何主观处理都无法验证；P3 若做也必须是显式参数 + 可对比的产物 |
| 用 `maxWriteBytes` 管音频输出 | 4 MiB 是内存写入闸门；音频是文件到文件的流，正确闸门是工作区配额 + 单次 64 MiB |
| 在 `transcribe` 上加时间戳参数 | 两个后端能力不同：Qwen 的 ASR 接口给句级时间戳和 `speaker_id`，DeepSeek 只给 `text` + `duration_ms`。参数挂在 `transcribe` 上会让"这个工具时不时多返回点东西"，调用方无法静态判断；所以另开 `transcribe_segments`，由后端能力决定它在不在（§3.1） |
| 一次调用转写整段长录音 | `qwen-audio-3.1-asr-flash` 这类同步接口 ≤5 分钟；异步接口能到 12 小时但要**公网可访问的 URL**，App 没有托管能力。所以长录音只能分块，块切点落在静音里 |
| 借用手机系统 / 厂商录音机的离线转写 | 第三方 App 拿不到：厂商录音机的离线引擎是私有的，没有公开接口；Android 公共的 `SpeechRecognizer` 返回**文本和置信度、没有时间戳**，`EXTRA_PREFER_OFFLINE` 只是偏好不是保证，喂文件还要 API 33+ 的 `EXTRA_AUDIO_SOURCE` 且引擎支持不一。更关键的是：把工作区音频交给系统语音服务，是一条 App **无法证明离线**的外传路径，与"能力边界要能一句话说清"冲突（`docs/08` §1.2） |

---

## 7. 需要产品决定的事

1. **导入上限**：用户主动导入的单个文件 4 MiB → 64 MiB（工作区总量 256 MiB 不变、模型写入
   仍 4 MiB）。不点头，P0 之后所有"十分钟录音"的验收都不成立。
2. **分享面板是否接受 `audio/*`**：今天明确拒（`SharedContent.kt:45`）。建议接受，因为录音最
   自然的进站方式就是分享；仍是单条、复制、白名单加一类，不扩大成通用导入通道。
3. **P2 的形态：不做（2026-11-28 决定）。** 原本的设计是按句级时间戳 + 用户按行选，用 Qwen 的
   ASR（30 分钟约 6 次调用），但这个能力的交互已经被 P3 的本地转写覆盖，且免费、离线；再做一条
   付费、上传录音的路径没有产品理由。若将来要更准的文字（会议纪要、专有名词、说话人区分），
   再从这里恢复：纯逻辑（分块窗口、预算、行表、响应解析）已在仓库里且有用例覆盖。
4. **离线扩展包（P3）：已实现（2026-11-28）**——运行时 AAR 由脚本取（50 MB 上游 → 31 MB
   arm64 精简，APK 约 +31 MB，release 从 22.5 MB 到约 54 MB），模型包 26.6 MB 由用户手动导入；
   默认档 = Zipformer small CTC int8（Apache-2.0），平板实测 RTF 0.0241、工具端 33 分钟录音
   131 行/约 4 分钟（debug）。`THIRD-PARTY-NOTICES.md` 已加入运行时与权重的许可与来源。
   大模型档位留作以后的可选下载，不在第一版。
5. **模型下载走哪个通道**：App 目前只有两条网络路径（更新检查、用户手动下载）。
   扩展包需要一个固定来源 + 签名清单 + SHA-256 校验；建议复用更新器的"固定主机 + 校验后使用"
   模式，而不是给它开一个新的通用下载通道。
