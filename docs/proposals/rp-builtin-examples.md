# 内置角色扮演示例：只读常量、两种手势

> **状态：已实现（2026-12-07，未发版）。** 卡片墙第三区「内置示例」，九段完整
> 角色卡 + 场景组合；数据在 `core/engine/.../roleplay/BuiltinStories.kt`。
> 关联：`rp-scene-gallery.md`（卡片墙）、`rp-stage-authoring.md` 与
> `rp-visual-range.md`（页面词汇）、`rp-state-page.md`（状态文档与开场问答）、
> `docs/06-agent-loop-ui.md`、`docs/13-product.md`、`docs/07-gotchas.md` A56。

---

## 0. 结论先行

用户的原话是："rp 这里我们的角色和场景有很多选项……是不是需要内置一些示例，
给用户和 agent 展示一下怎么使用和搭配，最好全面一点"，随后把形态收敛为：

> "rp 工坊里内置一些不可以删除的 rp 角色卡和场景组合……用户可以使用和修改，
> 模型只能看，也可以复制出来自己改。"

采纳时把三个约束拆开，因为"同一份文件既不可删除又可修改、还给模型只读"是不
自洽的（能改就能改坏，也会和版本更新冲突）。最终规则：

| 约束 | 怎么满足 |
|---|---|
| 内置、开箱可用 | 九段示例是**编译进引擎的常量**，卡片墙每次打开都在，不安装、不落盘 |
| 不可删除 | 结构上没有可删的文件：不用给 Files、批量删除或文件工具加"保护路径"规则 |
| 用户可以使用和修改 | **开始场景**时把卡和场景冻结进对话，之后改的全是这份副本；故事设定、外观、状态值都能改 |
| 模型只能看 | 示例不是工作区文件，agent 的文件工具够不到；唯一读入口是 `rp_format(example=…)`，返回只读参考文本。写入口不存在 |
| 可以复制出来改 | **复制到工坊**（用户手势）把示例写为 `rp/<slug>/` 的普通故事文件，之后用户或工坊 agent 都能改、能删、能开始 |

这样做没有 schema 变更、没有新工具、没有新权限；示例也不占用户的 `rp/` 目录。

## 1. 为什么不把示例做成工坊里的文件

最直觉的做法是首次启动往工坊 `rp/` 写九个文件夹，然后把它们标记成不可删除。
这个方案要同时解决四件事，每一件都在给"简单"加复杂度：

1. **删除要拦三处**：Files 的单删、首页批量删除、agent 的 `delete_file`；
   还要处理"删除后下次启动又出现"或"永远消失"的产品语义。
2. **可改性与版本更新冲突**：示例被用户改过之后，应用更新是覆盖（冲掉用户
   改动）还是保留（示例永远停在旧版本）？两个答案都不好，再加"恢复内置示例"
   入口又是第四个动作。
3. **模型只读要执行**：文件在工作区里，agent 的写工具就能写，只能靠一条新的
   "受保护路径"规则去拒绝；这条规则必须同时被文件工具、WorkspaceTransfer 和
   删除路径看见，是一个新的不变量，而不是现有不变量的一部分。
4. **示例会漂移**：被改过的文件无法再用测试保证"这仍然是我们要展示的搭配"。

做成常量后，四条都消失：没有文件可删，没有路径可写，示例随版本更新，测试直接
读同一份数据。用户想要可编辑的版本时，复制是显式的、唯一的写动作。

## 2. 为什么不是 assets、也不是教程页

- **assets**：卡片墙、复制路径和测试会各自走一条读取路径；引擎测试还要跨模块
  读 Android 资产。常量让三处读同一份数据，覆盖测试就是普通 JVM 测试。
- **教程页**：多一个容易过时的文档面，而且用户在"挑角色"的地方看不到它。示例
  应该出现在他做选择的位置。
- **塞进 system prompt / 每个请求**：为从不写 rp 材料的人付上下文成本，还会让
  模型把参考文本当成指令。`rp_format` 是按需调用的，和现在的格式说明同一个
  入口。

## 3. 九段示例的覆盖

一个示例只讲一件事，搭配是刻意的；顺序是书架顺序，不是含义。

| slug | 标题 | 演示什么 | 主要设置 |
|---|---|---|---|
| `minimal` | 最小故事 | 合法下限：只有卡，没有 `scene.json` | 名字、简介、开场白 |
| `novel-page` | 散文页 | 小说的阅读节奏 | `novel`、宋体、首行缩进、宽页边、题词 front、`speech=rail` |
| `screenplay` | 剧本页 | 剧本排版与"speech 轴被忽略" | `screenplay`、页头铭牌、印章标题、页脚书名 |
| `chat-page` | 聊天页 | 气泡台词 + 页头状态条 | `chat`、`speech=bubble`、`panelPlacement=header`、`panelValues` |
| `status-page` | 状态页 | 类型化状态文档 | 文本/数值/枚举/是-否/列表、人物别名、离场、隐藏字段、3 个 pin |
| `opening` | 开场问答 | 三种问题与三种答案目标 | 文本/单选/开关；`userPersona`、`scene.<field>` |
| `immersive-stage` | 沉浸舞台 | 页面接管窗口 | `immersive`、渐变、纹理、画格、大字标题、`speech=auto` |
| `rich-card` | 全字段角色卡 | 角色卡十一个字段 + 采样 | 示例对白、边界、作者注记、温度/top-p/token |
| `letter-page` | 信纸页 | 页面家具与材质范围 | 横线纹理、纸页装帧、题词、页脚书名、血色材质 |

`BuiltinStoriesTest` 是这些声明的门槛：

- 每段卡片和场景都必须通过 `RoleplayValidator`（app 与 `rp_validate` 用的同一
  个校验器），任何一段坏了就是红测试；
- **覆盖测试读原始 `stage` 对象**（归一化会给每个轴填默认值，读归一化后的值会
  把"没设置"也算成"展示了"）：每个 `presentation` 都要出现，paragraph / speech /
  panelPlacement / header / title / sheet / ground / density / margin / footer /
  typeface 的**每个取值**都要出现，mood / ornament / accent / texture 要有范围；
- 卡片十一个字段、场景五个文本字段、每种状态字段 kind、隐藏字段/别名/离场/pin、
  每种开场问题 kind 与答案目标、front 的四个字段，都必须在某一段示例里出现；
- 复制测试：两文件写入、冲突命名 " (2)"、第二次复制不覆盖第一次、只读说明文本；
- `rp_format(example=<slug>)` 的返回与未知 slug 的拒绝。

以后新增一个舞台轴、状态 kind 或开场 kind 却没有示例，测试会失败，而不是让文档
悄悄过期。

## 4. 实现

| 文件 | 改动 |
|---|---|
| `core/engine/.../roleplay/BuiltinStories.kt`（新） | `BuiltinStory`（slug/title/lesson/cardJson/sceneJson + 解码后的 card/scene）、九段常量、`copyTo(workspace)`（`WorkspaceTransfer`，200 次 " (2)" 命名）、`bySlug`、`slugs`、`renderExample` |
| `core/engine/.../roleplay/RoleplaySpec.kt` | 增加 `PAIRINGS` 段落和 `BUILT-IN EXAMPLES` 列表（由 `BuiltinStories` 生成，不能漂移） |
| `core/engine/.../roleplay/RoleplayTools.kt` | `rp_format` 增加可选 `example` 参数；带参数返回一段示例全文，未知 slug 报错并列出所有 slug |
| `core/engine/src/test/.../BuiltinStoriesTest.kt`（新） | 校验、覆盖、复制、`rp_format` 返回 |
| `app/.../ui/ScenePicker.kt` | `SceneCard.Builtin`、`ScenePickerState.builtinCards`（排在用户材料之后）、`selectedBuiltin()`、`scene()` 以示例场景为底、`canStart`/`copying` |
| `app/.../ui/SceneGallery.kt` | 墙/堆叠/书架第三区；tile 显示"演示什么"；详情显示演示说明与只读说明；底部「复制到工坊」；大卡与页面预览读示例的 page/state/opening |
| `app/.../ui/ConversationsViewModel.kt` | 载入内置示例；`startScene` 支持内置来源（模型来自默认/所选助手）；`copyBuiltinToWorkshop()` 复制后在墙上选中副本并提示 |
| `app/.../ui/ConversationsScreen.kt` | 传入复制动作 |
| `app/src/main/res/values*/strings.xml` | 新字符串；选择器引导语提一句内置示例 |
| `app/src/test/.../ScenePickerStateTest.kt` | 示例场景保留 stage/state/opening、不是工坊故事、列表顺序、可开始 |

没有 schema 变更：示例不落库，场景照旧冻结进 `rpSnapshotJson` / `sceneJson`，
复制出来的故事走既有扫描与校验。

## 5. 明确不做

- 不做"安装/卸载示例"：它们始终在，不写用户目录；
- 不做就地编辑示例：原件只读是"随版本更新"和"不可删除"的前提，改动从开始后的
  副本或复制出的文件走；
- 不给 agent 写示例的路径：`rp_format(example=…)` 只读，复制是用户手势；
- 不新增工具、权限、审批或 schema；群聊仍关闭，所以没有群聊示例；
- 不把示例做成单独的教程页面或第二套资料源。
