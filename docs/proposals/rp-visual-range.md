# RP 页面：扩维，不放开画笔

> **状态：提议 + v1 已实现（2026-12-01）。** 第 4 步（场景设定的实时预览）、
> 第 1 步的两个轴（`ground`、`density`）和第 3 步的校验说明已落地；第 2 步
> 「页面家具」未做（§6）。前作与设计前提见
> [rp-stage-authoring.md](rp-stage-authoring.md)。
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

---

## 4. 存储、兼容与边界

- 两个字段都在 `SceneStage` 里，默认空串，`normalize` 回退到 `plain` / `balanced`。
  **没有 DB 迁移**：`sceneJson` 是文本列，codec 加字段即可。
- `RoleplayCodec` 的 `Json` 是 `ignoreUnknownKeys = true`，所以旧版本读到新字段不会
  使场景打不开；新版本读到旧场景得到默认值。
- 页面仍然**不进 prompt**：`RoleplayPrompt.renderScene` 不渲染 stage，换页面不改变
  请求、不破坏缓存前缀、不产生冷请求。
- `rp_format` 的 STAGE 节由枚举生成，`RoleplayStageTest` 钉住每个 id 都出现在文本里；
  `rp_create_scene` 的 schema 只发布已实现的值。

---

## 5. 明确不做

- **自由绘制 / HTML / CSS / WebView**：`rp-formatting.md` §9 的 P1/P2 仍不取。
- **hex / px / 字号 / 坐标 / 字体文件**：无法验证，必然回到用户当传感器。
- **agent 自定义新皮肤或新色板**：新增预设是 App 的设计工作，agent 只在词表里选。
- **scrim / alpha 背景**：会破坏 §3.1 的对比度证明。真正的背景图仍只由用户提供
  （`rp-stage-authoring.md` §8），且必须按最坏亮度加 scrim 后再校验。
- **回复级的 block 语法**：会让模型必须遵守一种格式，破坏现在「不要求模型输出
  特定格式」的性质，也让流式解析变脆。结构如果要做，应该做在场景级（§6）。
- **给 agent 眼睛**：离屏渲染一页再以图像输入回给模型，是唯一能让「自由绘制」
  变得有反馈闭环的路；但它是独立项目（渲染管线、成本、视觉模型稳定性、每次迭代
  要渲几个窗口比例），不要和这里混在一起。

---

## 6. 下一步（未做）

1. **页面家具**：题记、角色表、地点卡、章节分隔。它们是 per-scene 的静态内容，
   agent 写文字 + 选形状，App 画；不要求模型在回复里守格式。这一步让页面的
   **形状**随故事变，而不只是颜色和疏密。
2. **继续扩维**：页头构图（editorial / plate / bare）、状态条位置（composer 上方 /
   页头下方）。每个轴同样由 App 预设、由校验兜底。
3. **给 agent 眼睛**（独立立项）：离屏渲染 + 图像输入；在它存在之前，不放开自由绘制。

---

## 7. 验收

- 引擎：`RoleplayStageTest` 覆盖两个新词表的 normalize / validate / describe、
  未知值回退、`rp_format` 文本；对比度测试不变（ground 不引入新色值）。
- App：`SceneSkinTest` 覆盖 ground/density 的解析、未知值回退与间距顺序。
- 设备：393×851（1080×2340 @440）、同机 1.5× 字体、1280×800，亮/暗；场景设定
  对话框的预览随 chip 变化；提案预览页与创建后的页面一致。
- 文案：`scene_stage_ground` / `scene_stage_density` / 预览示例均在两条语言里。
