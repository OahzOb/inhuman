# 内容源探测记录（2026-11-29）

> **状态：探测进行中。** 第一轮（不需要账号的部分）已完成；第二轮（登录后）待 owner
> 在探测浏览器里登录知乎 / X / 小红书 / 贴吧后继续。
>
> 目的：用真实请求回答 [[content-sources.md]] §5 的探测清单——每个源到底能不能读、读到的
> 是什么形状、要不要登录、风控长什么样。**不写产品代码，不提交 fixture。**
>
> 环境：Windows 11 宿主；Clash `127.0.0.1:7897`（YouTube/X 走它，国内站直连）；Python
> 3.14 + requests；Edge 158 以 CDP 驱动（专用临时 profile，`--user-data-dir=.tmp/...`）；
> 一台小米 Android 15 真机已连接（后续 WebView 拦截探测用）。
>
> 安全：全程没有输入、保存或记录任何账号密码、cookie、请求体；探测脚本只记录 **HTTP
> 方法 + 域名 + 路径** 和页面可见文本。登录后的 text 只取公开内容页，不碰首页推荐、私信、
> 收藏等个人内容。

---

## 1. YouTube — 可读，且不需要登录

**结论：原生 HTTP 路径成立，不需要浏览器、不需要账号、不需要付费 API。**

做法：InnerTube `player` / `search`，ANDROID client，版本 **`20.10.38`**（`21.03.36`
被拒；更老的版本未测）。请求头带 `X-Youtube-Client-Name: 3` 和版本号，body 里
`context.client.clientName = ANDROID`。拿到 `captions.playerCaptionsTracklistRenderer.
captionTracks[].baseUrl` 后直接 GET，加 `fmt=json3`（服务端实测回的是 srv3 XML，解析要
按 XML 或改用 `srv3`；json3 不一定生效）。

实测（2026-11-29，经代理）：

| 项 | 结果 |
| --- | --- |
| `search` | HTTP 200，约 3.4–4.1 s，一页能解析出 8 个 videoId |
| `player` | 200、`playabilityStatus=OK`；拿得到标题、作者、时长 |
| 字幕轨道 | 样本 9 个视频里 7 个有字幕：英文 4、中文/zh-CN 2、无字幕 2（其中一个 0 轨、一个 `LOGIN_REQUIRED`） |
| 字幕体 | 5.9 KB – 6.8 MB（6 小时的 Python 课程 3.6 MB、CS50 6.8 MB）→ **必须截断 + 时间戳续读**，和 B 站字幕工具同一套设计 |
| PoToken | 本样本没有触发；`timedtext` 直接返回了字幕 |
| 登录 | 不需要。不需要 cookie，没有可写会话 |

风险/维护：ANDROID client 版本退役后会返回 `LOGIN_REQUIRED`（抬版本）；ToS 禁止抓取；
大陆需要用户的系统 VPN（用户自己的事）。**可做性最高。**

---

## 2. 贴吧 — 匿名能读列表和前 30 楼，翻页要登录（待验证）

**结论：不需要浏览器，也不需要账号就能读一部分；但桌面 HTML 被风控 403，可用的是移动端
JSON + 移动端帖子页。**

### 2.1 桌面页全部 403

`https://tieba.baidu.com/f?kw=原神`、`/p/<tid>` 从本机直连返回 **403 + 百度安全验证**
（移动 UA、桌面 UA 都试过）。这不是"没登录"，是风控。

### 2.2 移动端 JSON 列表：可用（无登录）

`POST https://c.tieba.baidu.com/c/f/frs/page`，参数 `kw`、`pn`、`rn`，加固定盐签名：

```
sign = md5(按 key 排序的 "k1=v1k2=v2..." + "tiebaclient!!!")
```

实测 5 页、每页间隔 1.5 s：**5/5 HTTP 200**，每页 30 个主题（第一页 14 个含置顶），
每条带 `title`、`reply_num`、`author`、`first_post_content`（富文本数组，`type 0` 文本、
`type 3` 图片）——**列表本身就是"帖子的首楼摘要"**。响应约 87 KB/页，0.8–1.1 s。

### 2.3 移动端帖子页：可用（无登录），但只给第 1 页

`GET https://tieba.baidu.com/mo/q/m/threadPage?kz=<tid>&pn=1&rn=30`（注意 `kz` 填的是
**帖子 id**，不是吧名）→ 200，约 190–220 KB，解析出 29–30 个 `j_floor_panel`，
正文、作者、楼层、楼中楼回复都在；`<title>` 是帖子标题。6/6 请求成功。

**翻页没有生效**：同一个帖子 `pn=1/2/3` 的正文 hash 完全相同；`see_lz=1` 只回楼主一层
（文本 1.1 KB）。页面内嵌的 JSON 写明：

```json
"is_login": false, "page": {"current_page": 1, "total_page": 2, "total_num": 60}
```

并且页面里有 `wappass.baidu.com/passport/?login&u=...threadPage...` 的登录链接。
**推测：匿名最多第 1 页，第 2 页起要登录；待第二轮用登录态验证。** 若登录后仍只给第一页，
贴吧的可用形态就是"列表 + 首楼 + 前 30 楼"，这对很多问题已经够用，但要在工具描述里说清楚。

### 2.4 结论

贴吧是五家里成本最低的候选：无浏览器、无签名逆向（固定 MD5 盐），列表 + 首楼匿名可读。
剩余风险：百度风控（本次没有遇到，但路径敏感——`/f` 和 `/p` 直接 403）、HTML 改版、
翻页是否要登录。

---

## 3. 知乎 — 匿名不可读，登录后待测

- 纯 HTTP（桌面/移动 UA、不带 cookie）：问题页/回答页 **403**，响应是
  `<meta id="zh-zse-ck" content="...">` 的 JS 挑战页；`/api/v4/.../answers` 返回
  `{"error":{"code":40362,"message":"您当前请求存在异常..."}}`。
- 无登录的真实浏览器（Edge + CDP）：打开问题页被重定向到
  `https://www.zhihu.com/signin?next=%2F`，页面渲染的是登录表单（扫码/验证码/密码）。
- 登录后会加载哪些请求、内容是否在 DOM 里、请求白名单是否可按 `(method, path)` 区分——
  **第二轮用 owner 的账号验证**。

---

## 4. X — 公开帖子/用户页匿名可读，搜索和首页要登录

**匿名浏览器（Edge + CDP）实测：**

| 页面 | 结果 |
| --- | --- |
| `/jack/status/20` | 渲染出推文正文 + 作者 + 时间 + 若干回复；可见文本 416 字符 |
| `/elonmusk` | 渲染出用户资料 + 置顶/最近帖子；1649 字符 |
| `/home` | 落到登录页（"Happening now / Continue with phone…"） |
| `/search?q=android` | 重定向到登录流程，搜索不可匿名读 |
| 网络 | 内容读取基本是 **GET**；仅有的非 GET 是 X 内部 flow 埋点，不是内容写操作 |

**更重要的发现：公开页的 SSR HTML 里就带内容。** 直接 `requests.get("https://x.com/elonmusk")`
（桌面 UA、经代理）返回 179 KB，HTML 里能直接找到 `Terafab.AI`、`tweet_results` 等；
`https://x.com/jack/status/20` 的 119 KB HTML 里直接能找到 `just setting up my twttr`。
也就是说：**单条公开帖子 / 用户主页不需要登录、甚至不一定需要浏览器**，可以从 HTML 里
提取；搜索和首页才需要登录。

注意：X 的 ToS 明确限制抓取/再分发；HTML 会改版；图片在 `pbs.twimg.com`。这条结论改变了
可行性排序——X 的"读单帖/读用户"可能比预想便宜，但"搜索/信息流"仍要登录 + 浏览器。

---

## 5. 小红书 — 匿名不可读，登录后待测

- 匿名浏览器打开 `/explore`：页面渲染出登录弹窗（"登录后推荐更懂你的笔记"），内容卡片
  不可用；192 个请求里大量是 `edith.xiaohongshu.com` 的签名/风控/登录接口（POST）。
- 直接请求 `https://www.xiaohongshu.com/explore/<note_id>`（无 `xsec_token`）：
  HTTP 200 但标题是 **"小红书 - 你访问的页面不见了"** ——没有 token/登录，笔记页不给内容。
- 登录后笔记正文是否在 DOM 里、请求路径能否按读写区分——**第二轮验证**。

---

## 6. 第二轮（登录后）要回答的问题

需要 owner 在探测用 Edge 里登录知乎 / X / 小红书（贴吧可选），然后继续：

| 源 | 问题 |
| --- | --- |
| 知乎 | 登录后问题页/回答页/搜索页能否稳定渲染正文？请求里哪些是读、哪些是写？验证码/风控频率？ |
| 小红书 | 登录后 explore / 笔记页是否渲染正文和评论？`xsec_token` 从哪来？请求读写路径是否可分？ |
| X | 登录后 search / home 的 GraphQL 读操作路径是什么？写入操作（CreateTweet/FavoriteTweet）路径是否与读不同？ |
| 贴吧 | 登录后 `pn` 是否生效（第 2 页起）？`BDUSS` 需要的最小 cookie 集是什么？ |
| Android | 真机 WebView 上 `shouldInterceptRequest` 能否按 `(method, host, path)` 拦住写请求？Service Worker / WebSocket 的实际缺口？ |

## 7. 探测产物

脚本和原始报告在 `.tmp/content-probe/`（gitignored，不提交）：

- `youtube_probe.py` / `youtube_chain.py` / `youtube_*.json`
- `tieba_probe.py` / `tieba_mobile.py` / `tieba_detail.py` / `tieba_*.json`
- `stability_probe.py` / `inspect_pages.py` / `stability_probe.json` / `inspect_pages.json`
- `cdp_probe.mjs` / `cdp_anon.json` / `cdp_x_anon.json`
- 贴吧复测（2026-12-11）：`tieba_recon.py` / `tieba_recon2.py` / `tieba_recon3.py` /
  `tieba_recon4.py`、`baidu_login_probe.py` / `baidu_login_probe2.py`，原始响应在
  `tieba-recon/`；`make_tieba_fixtures.py` 从原始响应生成提交进仓库的两个测试 fixture。
- Edge 探测 profile：`edge-profile/`（登录后含 cookie，**探测结束即删**）

---

## 8. 2026-12-11 复测：贴吧（v1 实现前）

贴吧 v1 实现前重新跑了一遍匿名路径（宿主直连、无代理、请求间隔 1.5 s，未遇到
验证码），结论与原第一轮一致，并补了两个新发现：

| 检查 | 结果 |
| --- | --- |
| 吧内列表 `POST c.tieba.baidu.com/c/f/frs/page`（`kw=原神`，固定盐 MD5 签名） | `error_code=0`，约 83 KB/页；`pn=1` 14 条（含置顶/广告）、`pn=2` 30 条，**两页零重叠**，`page.total_page` 正常 |
| 旧 JSON 帖子接口 `POST c/f/pb/page` | **已不可用**：普通、未删除的帖子也返回 `350004 贴子可能已被删除`；换 tid/参数/是否带 cookie 都一样。v1 不用它 |
| 移动端帖子页 `GET tieba.baidu.com/mo/q/m/threadPage?kz=<tid>&pn=1&rn=30` | 200，约 190 KB，29–30 个 `j_post_list_item`；`is_login:false`，无验证码 |
| 匿名翻页 `pn=2` | **不生效**：与 `pn=1` 内容相同（仅广告差异），页内 `total_page:2, total_num:60`。翻页需要登录 |
| 楼层解析形状 | `<li class="…j_post_list_item" tid= fn= data-info="{…name_show,floor_num,pid…}">`；正文 `div.content[ lz="1" ]`；时间 `span.list_item_time`；标题在 `<title>`；页配置在脚本里（`current_page` / `total_page` / `total_num` / `is_login`） |
| 二维码登录握手（不扫码，只验证端点） | `getqrcode?lp=pc` 返回 `sign` + `imgurl`（PNG 768 B）；`channel/unicast` 是约 30 s 长轮询（等待时读超时是正常的）；`qrbdusslogin?bduss=<v>` 端点存在，未确认时返回 `code 310005 验证信息已过期` |

据此确定 v1 的形状：列表匿名可翻页；帖子匿名只读第 1 页；可选百度扫码登录
（`BDUSS` + 贴吧 `STOKEN`）解锁第 2 页及以后。实现、工具描述与不变量见
`docs/03-ai-provider.md` §「Baidu Tieba reads」与 `docs/07-gotchas.md` A66。
