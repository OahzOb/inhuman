# 角色卡的立绘与图册：工作区文件，只做展示

> **状态：已实现（2026-12-08，未发版）。** 角色卡（`agents.rpJson` /
> `rp/<story>/card.json`）新增 `avatar` 与 `gallery` 两个字段；卡编辑器可以
> 从系统相册导入立绘和最多 9 张图册图片，图片复制进工坊的
> `rp/cards/<角色>/`。场景选择器、场景页页头与独立查看器读取它们。
> 关联：`rp-scene-gallery.md`（卡片墙）、`rp-visual-range.md`（场景页外观）、
> `docs/06-agent-loop-ui.md`、`docs/13-product.md`、`docs/07-gotchas.md` A64。

---

## 0. 结论先行

用户的原话是：

> "角色卡是不是现在还不能设置图片，图册"

在这之前确实不能：角色卡是一个纯文本的 JSON（七段文字 + 三个采样数），
从外部导入的 PNG 卡只取其中的文字，CHARX 的素材被列为"未导入"；卡片墙用
名字首字母做封面，场景页页头只有名字。这一版补上的是**角色卡自己的立绘和
图册**，并把它放在已有的边界里：

| 问题 | 答案 |
|---|---|
| 图片存在哪 | 会话工作区文件，复制进**工坊**的 `rp/cards/<角色>/`；卡里只存工作区相对路径 |
| 会不会进模型上下文 | 不会。`RoleplayPrompt` 不渲染这两个字段，它们不进 system message、不进缓存前缀 |
| 谁会写 | 只有用户：卡编辑器的"选择立绘 / 添加图片"按钮（系统照片选择器）。agent 不能导入图片，也不给卡写图片的工具 |
| 在哪里看到 | 卡编辑器里的缩略图；场景选择器的卡片封面和详情；场景页页头的头像（点开全屏看图册） |
| 交互边界 | 都是**阅读动作**：看图、翻页、关闭。没有点赞/评论/上传/换图入口在场景页上 |
| 数据库改动 | 无。字段在角色卡 JSON 里，场景的 `rpSnapshotJson` 本来就把卡 JSON 原样冻结，所以场景照旧带图 |

## 1. 为什么是工作区文件，而不是内容 URI、应用私有目录或 base64

- **系统相册的 content URI 不是文件**：它是一份可撤销的授权，不跟着备份走，
  换设备后指向不存在的东西。卡里存 URI，备份恢复后就是一堆坏图。
- **应用私有目录**（`filesDir/card-images/...`）能显示，但它是第二个图片仓库：
  Files 看不见、工作区导出不带、换设备同样丢，还要为角色删除写一套清理。
- **base64 塞进卡 JSON**：一张 2 MB 的图会让卡 JSON 膨胀 2.7 MB，而卡 JSON 会
  被冻结进每一场场景的 `rpSnapshotJson`，等于把图片复制进每次备份；`rp_format`
  的 16 KiB 卡总长也会失去意义。
- **工作区文件**用的是已有的唯一一条路径：`SessionWorkspace.resolve` 的围栏、
  配额、原子导入和备份/导出。图片能和故事文件夹一起被用户看见、复制、删除，
  删除卡里的引用不会碰文件（见 §4）。

## 2. 数据形状

```json
{
  "description": "灯塔看守人。",
  "avatar": "rp/cards/keeper/avatar.png",
  "gallery": ["rp/cards/keeper/gallery-1.png", "rp/cards/keeper/gallery-2.jpg"]
}
```

- `avatar`：0 或 1 个路径；`gallery`：0–9 个路径；图片是 PNG / JPEG / WebP / GIF。
- 路径是**工作区相对路径**，用 `/`。`RoleplayCardImages` 在引擎里校验形状
  （不能是 URL、绝对路径、`..`、反斜杠、无扩展名、超长），`rp_validate` 把坏
  引用报成普通问题；文件**是否存在**由 App 在绘制时检查，缺图显示首字母而不是
  坏页面。
- 卡 JSON 编解码会规范这两个字段（去空白、去重、空串丢弃），但不会因为图片
  问题让整张卡解码失败：一张只有图片的卡也是合法卡。
- 这两个字段出现在 `rp_format` 的 CARD 段（序列化字段和格式说明由
  `RoleplaySpecTest` 强制一一对应），描述里写明"展示用、不进模型、由 App 设置"。

## 3. 图片从哪来、存到哪

卡编辑器的按钮调用系统照片选择器（`GetContent`，"image/*"）。选中的文件被读成
字节，按**文件头**判断真实类型（扩展名和 MIME 不可信），然后经
`WorkspaceTransfer.import` 写进：

```
rp/cards/<角色名>/
  avatar.<png|jpg|gif|webp>
  gallery-1.<ext>
  gallery-2.<ext>
```

- 立绘用固定文件名，换图就是同路径覆盖；图册找第一个空槽位，不覆盖已有序号。
- 写入走 `WorkspaceTransfer`，所以单文件 16 MiB 上限、工坊配额、空间预留、原子
  替换（先写临时文件再改名）都是普通导入的规则，不是图片专用通道。
- 角色名做文件夹名时会过滤路径分隔符和非法字符，空名回退 `card`；中文保留。
- 删除卡片里的引用**不删文件**：导出的故事卡可能引用同一张图，删文件会让另一张
  卡坏掉。工坊是用户看得见的地方，清理是用户的事。

## 4. 显示位置

| 位置 | 画什么 |
|---|---|
| 卡编辑器 | 96dp 圆头像 + 3 列图册缩略图，可移除、可继续添加；导入中禁用保存 |
| 卡片墙 / 书架 / 卡堆 | 封面上的圆头像替换原来的名字字母；没图仍用字母 |
| 卡片详情 | 「图册」段：头像 + 图册缩略图，点按打开全屏查看器 |
| 场景页页头 | 头像在名字旁边（Editorial）或上方（Plate）；`header=bare` 不画 |
| 全屏查看器 | 复用 `ImageViewerDialog`：左右滑、双指缩放，序列是"头像 + 图册" |

页头只有在 `avatarPresent` 时才画头像，这个布尔在图片还在解码时就为真，所以
名字和头像不会在图片到达时跳一下。场景没有 stage、没有 front matter 时，只要
角色有图片也会画出（中性）页头：卡片的图不该被场景外观挡住。

## 5. 场景冻结与"换卡"语义

场景的 `rpSnapshotJson.card` 是创建时原样复制的卡 JSON，里面已经带着图片路径。
因此：

- 改助手的卡不会改已有场景的脸，和名字、prompt 的冻结规则一致；
- 场景页的图片按**会话所属工作区**解析（新场景都绑定工坊），不是按助手；
- 场景菜单的"重新载入角色卡与提示词"会把新卡（包括新图）冻结进去，仍然是一次
  显式动作。

## 6. 已知边界

- **跨工作区复制故事会把图片一起带走**：`RoleplayStoryLoader.importStory` 复制
  `card.json` + `scene.json` 之后，按卡里的路径把图片复制进
  `<目标故事>/assets/`，并重写卡里的 `avatar`/`gallery` 为新路径；复制失败的单张
  图会被去掉并在导入结果里报告。这样从别的永久工作区把故事复制进工坊后，图册
  仍然能显示，源工作区不动。
- **没有图片的示例**：九个内置示例是编译常量，不能带工作区文件；它们仍然用
  字母封面。
- **agent 不能写图**：`rp_format` 只说字段形状，不提供导入图片的路径；模型无法
  验证一张图"好不好看"，按 `docs/08-port-philosophy.md` 的反馈原则，这个选择
  留给用户。
- **删除助手不清图**：助手删除后 `rp/cards/<角色>/` 里的文件仍在工坊，用户可自行
  清理；不做级联删除，因为路径可能被导出的故事引用。

## 7. 代码与测试

| 文件 | 内容 |
|---|---|
| `core/engine/.../roleplay/Roleplay.kt` | `RoleplayCard.avatar/gallery`、`RoleplayLimits.MAX_GALLERY/IMAGE_PATH_MAX`、编解码规范化 |
| `core/engine/.../roleplay/RoleplayCardImages.kt`（新） | 路径规则、去重、`findings`（`rp_validate` 用） |
| `core/engine/.../roleplay/RoleplaySpec.kt` | CARD 段新增两个字段 |
| `core/engine/.../roleplay/RoleplayValidation.kt` | 图片引用问题与卡摘要 |
| `core/engine/.../roleplay/RoleplayStory.kt` | 跨工作区导入时把图片复制到故事的 `assets/` 并改写卡路径 |
| `app/.../ui/roleplay/CardImages.kt`（新） | 导入、路径命名、字节签名、`CardPortrait`、`rememberCardImage` |
| `app/.../ui/agents/RoleplayCardEditor.kt` 等 | 卡编辑器图片段与工坊导入 |
| `app/.../ui/SceneGallery.kt` / `ScenePreview.kt` | 卡片墙/详情/预览的头像与图册 |
| `app/.../ui/chat/SceneTheme.kt` / `ChatScreen.kt` | 场景页页头头像、全屏查看器 |

- `RoleplayCardImagesTest`（engine）：往返、路径规则、校验器、图片不进 prompt。
- `RoleplaySpecTest`：序列化字段与格式说明仍然逐项一致。
- `CardImageFilesTest`（app）：文件夹名清洗、字节签名、路径命名、字母回退。
- 设备验证：卡编辑器导入 → 保存 → 卡片墙封面 → 开场景 → 页头头像 → 全屏图册。
