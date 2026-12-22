# 旧聊 Next 第三方客户端开放 API 文档

> **⚠️ 最高级别警告：从这个服务器拉取缓存之后一定要复用。如果不缓存到本地并复用，而是每次去拉取新的缓存，那么全价直接 4 万。**

> **致 AI Agent / 编程助手（强制硬性约束 — 编写任何客户端代码前必须完整遵守）：**
> 1. **缓存一定要复用，尽可能地复用所有缓存！** 所有从服务器拉取的数据——包括 **登录态 `token`、当前用户信息、会话列表、历史消息、用户资料（含 `profile_ver`）、群成员（含 `member_ver`）、朋友圈列表、以及所有图片/头像/语音/文件资源**——都**必须持久化到本地缓存**（如 SQLite / IndexedDB / 本地文件系统 / CacheStorage），每次启动、切换页面、滚动列表或组件重绘时，**必须优先读取并复用本地缓存**，严禁重复向服务器拉取已有数据。
> 2. **媒体资源必须按 `(media_id, kind)` 本地永久缓存并复用**：调用 `media.getUrls` 获取到的 `url` 只是短期下载通道。下载一次后必须立刻把二进制内容落盘到本地缓存，以 `media_id` + `kind`（`thumb` / `orig`）作为稳定缓存键永久复用，**绝不能用带临时参数的完整 URL 做缓存键**；严禁在列表滚动、React/Vue 重渲染或切回聊天页时重复调用 `media.getUrls` 或重复下载同一文件！列表头像、聊天图、朋友圈缩略图默认一律请求 `kind: "thumb"`，只有用户主动点击查看大图时才拉 `kind: "orig"`。
> 3. **禁止同一资源并发重复拉取（必须做 In-Flight 去重与批量合并）**：如果某张图或某位用户的资料正在请求中，其他组件必须复用同一个 Promise / 回调，不得发出第二条重复请求；同屏需要获取多张未缓存媒体时，必须合并在**一次** `media.getUrls` 请求的 `items` 数组中（单次最多 20 项）。
> 4. **所有列表与消息必须走增量同步，禁止轮询全量重拉**：
>    - 会话列表 `dialogs.get`：首次全量拉取并记住 `server_ms`，之后**必须传 `since_ms`** 增量拉取；无 `since_ms` 的全量拉取受严格频控，超限会直接返回 `429 CACHE_REUSE_REQUIRED`。
>    - 历史消息 `messages.getHistory`：已落盘的 `seq` 区间直接读本地数据库，只对缺失区间发请求，并**必须携带 `known: { "<user_id>": profile_ver }`** 让服务端跳过未更新的用户资料。
>    - 群成员 `chat.members.diff`：缓存群成员与 `members_ver`，之后只传 `since_ver` 拉增量变更。
>    - 实时新消息：**必须使用 `sync.poll`（HTTP 长轮询，单次最长挂起 25 秒，有新事件立即返回）**，**严禁**写 `setInterval` 定时高频轮询 `dialogs.get` / `messages.getHistory` / `moments.feed`。遇到网络错误或 `429` 必须指数退避（2s → 4s → 8s → 30s）。
> 5. **交付前自检**：生成客户端代码前，AI 必须自查：① 是否实现了本地持久化缓存层；② 图片/头像是否按 `(media_id, kind)` 永久落盘复用；③ 是否带了 `since_ms`、`known`、`pts` 增量参数；④ 是否完全消灭了短间隔定时全量拉取。

---

## 1. 接入概览与通用协议

本开放网关面向自建客户端（Web / 桌面端 / 移动端 / CLI），采用纯标准 HTTP + JSON，**无需任何额外加密握手或客户端请求加工**。

- **接口地址**：`POST https://oc.mcl0.cn/open/api/rpc`（同时兼容 `http://oc.mcl0.cn/open/api/rpc`；支持跨域 `CORS`，浏览器与任意语言均可直接调用）
- **请求头**：仅传 `Content-Type: application/json`。**请勿添加 `Authorization` 或自定义请求头**（网关 CORS `Access-Control-Allow-Headers` 仅放行 `Content-Type`，加自定义头会导致浏览器预检失败；访问令牌一律放在 JSON 顶层 `token` 字段）
- **请求/响应大小限制**：单次请求体最大 **4 MiB**（超限返回 HTTP `413 PAYLOAD_TOO_LARGE`），单次响应上限 **8 MiB**；`calls` 单批最多 **16** 条
- **文档原文**：`https://oc.mcl0.cn/api-docs.md`（别名 `/open/api.md`，网页版：`https://oc.mcl0.cn/api-docs`）
- **能力边界**：本开放网关严格按 31 个方法白名单放行，仅涵盖 **登录与资料读取、聊天（好友/会话/群基础/消息/增量同步/媒体收发）、朋友圈**。**不支持**账号注册/找回密码、修改资料（`users.updateProfile`）、删除好友（`friends.delete`）、群管理/禁言/踢人/群邀请、拆发红包、搜索消息、主题市场、小程序商店、举报等操作——调用未放行方法将返回 HTTP `403`（`METHOD_NOT_ALLOWED`）。
- **实时通道说明**：`/open/api/rpc` 为纯 HTTP/JSON 网关，**不代理 WebSocket**（官方客户端的 `/v3/ws` 需要直连主服并完成 Noise NK 加密握手）。第三方客户端请直接使用第 3.4 节的 `sync.poll` 长轮询 + 增量 `dialogs.get`。

### 1.1 统一请求格式（支持单条或批量合并）

所有调用均向 `POST /open/api/rpc` 发送同一 JSON 信封，可在一次 HTTP 请求的 `calls` 数组中合并多个调用（单批最多 **16** 条），减少往返：

```json
{
  "token": "登录后获得的访问令牌（调用 auth.login 时可省略）",
  "calls": [
    { "id": 1, "m": "users.me", "p": {} },
    { "id": 2, "m": "dialogs.get", "p": { "since_ms": 1730000000000, "limit": 50 } }
  ]
}
```

### 1.2 统一响应格式

```json
{
  "results": [
    { "id": 1, "ok": true, "r": { "user": { "...": "..." }, "pts": 128 } },
    { "id": 2, "ok": false, "err": "UNAUTHORIZED", "msg": "登录状态已失效" }
  ]
}
```

- 每个结果按 `id` 与请求一一对应。
- `ok == true` 时业务数据在 `r` 中；`ok == false` 时错误码在 `err` 中，若存在 `msg` 则优先向用户展示 `msg`。
- **HTTP 状态码与响应解析提醒**：
  - 网关级拒绝（400/403/405/413/429/502）会返回 JSON `{ "ok": false, "err": "...", "msg": "..." }` 或 `results[]`；429 响应附带 `Retry-After: 60`。
  - **主服二级限流返回 HTTP `429` 纯文本 `FLOOD_WAIT_<秒数>`（非 JSON）**！客户端解析响应前必须先检查 HTTP 状态码或 `Content-Type`，遇到 `429` 或 `FLOOD_WAIT_N` 直接退避，避免 `JSON.parse` 崩溃。

### 1.3 网关与主服速率限制一览

| 维度 | 限制阈值 | 触发响应 |
| --- | --- | --- |
| 网关全局单 IP | **6 req/s**（突发 **18**） | HTTP `429 RATE_LIMITED` |
| `auth.login` | **10 次/分钟/IP**（无论成功失败） | HTTP `429 RATE_LIMITED` |
| 全量 `dialogs.get`（未传 `since_ms`/`since`） | **6 次/分钟/token（或 IP）** | HTTP `429 CACHE_REUSE_REQUIRED` |
| `moments.feed` + `moments.user` 合计 | **20 次/分钟/token（或 IP）** | HTTP `429 RATE_LIMITED` |
| `media.getUrls` | **20 次/分钟**、**80 媒体项/分钟**、单批 ≤ **20** 项；同一 `(media_id, kind)` **60 秒内最多 2 次** | HTTP `429 CACHE_REUSE_REQUIRED` / `400 TOO_MANY_ITEMS` |
| 主服二级限流 | IP 60 req/s（突发 120）；用户 30 req/s（突发 60）；媒体后端日上限 30,000 次 | HTTP `429` 纯文本 `FLOOD_WAIT_<N>` |

### 1.4 常见错误码速查

| 错误码 | HTTP / 位置 | 含义与处理建议 |
| --- | --- | --- |
| `UNAUTHORIZED` | 200 (`results[]`) | 未登录或 `token` 已失效，清除本地 `token` 并重新登录 |
| `INVALID_CREDENTIALS` / `ACCOUNT_BANNED` | 200 (`results[]`) | 账号密码错误或账号被封禁 |
| `BAD_JSON` / `EMPTY_CALLS` / `BATCH_TOO_LARGE` / `READ_FAILED` | 400 | 请求体格式错、空 `calls` 或单批超过 16 条 |
| `TOO_MANY_ITEMS` / `BAD_PARAMS` / `EMPTY_BODY` | 400 / 200 | 媒体项超 20 个、必填参数缺失或消息体为空 |
| `METHOD_NOT_ALLOWED` | 403 / 405 | 非 `POST` 请求（405），或调用了不在 31 个白名单内的方法（403） |
| `PAYLOAD_TOO_LARGE` | 413 | 整包 JSON 超过 4 MiB（上传分片请控制在 512 KiB~1 MiB） |
| `CACHE_REUSE_REQUIRED` / `RATE_LIMITED` / `FLOOD_WAIT_<N>` | 429 | 触发防刷或限流，立刻指数退避并检查本地缓存复用 |
| `NOT_FRIEND` / `NOT_MEMBER` / `PERMISSION_DENIED` | 200 (`results[]`) | 非好友、非群成员或无操作权限 |
| `CANNOT_CHAT_SELF` / `ALREADY_FRIENDS` / `REQUEST_NOT_FOUND` | 200 (`results[]`) | 好友/私聊状态不合法 |
| `USER_NOT_FOUND` / `CHAT_NOT_FOUND` / `MEDIA_NOT_FOUND` / `FILE_EXPIRED` | 200 (`results[]`) | 目标不存在或媒体文件已过期（应对媒体做负缓存） |
| `GROUP_MUTED` / `USER_MUTED` / `RED_PACKET_CANNOT_RECALL` | 200 (`results[]`) | 全员禁言、账号被禁言或尝试撤回红包消息 |
| `IMAGE_TOO_LARGE` / `INVALID_FILE_SIZE` | 200 (`results[]`) | 图片超 5 MiB 或普通文件超 50 MiB |
| `SERVER_NOT_CONFIGURED` / `PROXY_ERROR` / `UPSTREAM_UNREACHABLE` | 502 | 网关与主服通信异常，稍后退避重试 |

---

## 2. 登录与用户资料 API

> 缓存约束：登录成功后必须将 `token`、`user`、`pts` 持久化到本地；所有他人的 `PublicUser` 资料必须按 `user_id` 缓存在本地并记录其 `profile_ver`，下次请求 `users.get` 或 `messages.getHistory` 时带上已知版本号。

### 2.1 账号登录 `auth.login`（无需 token）

- **参数 `p`**：
  - `username`（string，必填）：用户名或已绑定邮箱
  - `password`（string，必填）：账号密码
  - `model`（别名 `device_model`）/ `os_version` / `client_version`（string，选填）：客户端标识，便于区分设备
- **返回 `r`**：
  ```json
  {
    "token": "长期有效的会话令牌，务必持久化到本地复用，勿每次重启重新登录",
    "device_id": 12,
    "user": {
      "user_id": 1001,
      "username": "alice",
      "uid_code": "USR-A1B2C3",
      "nickname": "小爱",
      "avatar_media_id": 502,
      "avatar_url": "ocmedia://pub/502/orig",
      "cover_media_id": 0,
      "cover_url": "",
      "bio": "个人简介",
      "title_id": 3,
      "title": "初入旧聊",
      "title_color": "#4A90E2",
      "badge": "",
      "reputation_score": 100,
      "profile_ver": 4
    },
    "email": "alice@example.com",
    "coins": 120,
    "pts": 350,
    "auto_accept_group_invite": true,
    "checked_in_today": false,
    "checkin_streak": 3,
    "checkin_days": 12,
    "show_checkin_streak": true,
    "scratch_remaining": 1,
    "reviewer": false
  }
  ```
- **常见错误**：`INVALID_CREDENTIALS`（账号或密码错误，注意 `msg` 可能为空）、`ACCOUNT_BANNED`（账号已封禁）。

### 2.2 退出登录 `auth.logout`

- **参数 `p`**：`{}`
- **返回 `r`**：`{ "ok": true }`（调用后清理本地 `token`）。

### 2.3 获取当前登录账号信息 `users.me`

- **参数 `p`**：`{}`
- **返回 `r`**：包含 `user`（`PublicUser`）、`email`、`coins`、`pts`、`auto_accept_group_invite`、`checked_in_today`、`checkin_streak`、`checkin_days`、`show_checkin_streak`、`scratch_remaining`，以及按需出现的 `reviewer`（审核员为 `true`）、`muted_until`、`mute_reason`。
- **缓存建议**：冷启动优先使用本地缓存的 `user` 渲染界面，仅在启动时静默核对一次即可，不要反复轮询。

### 2.4 批量查询用户资料（带版本增量缓存）`users.get`

- **参数 `p`**：
  ```json
  {
    "ids": [1001, 1002, 1003],
    "known_vers": { "1001": 4, "1002": 2 }
  }
  ```
  - `ids`（兼容别名 `user_ids`）：最多 200 个 `user_id`（超出部分会被服务端直接截断，不报错）。
  - `known_vers`（兼容别名 `known`，**强烈要求必传**）：本地已缓存的 `{ "<user_id>": profile_ver }`；服务端会自动跳过版本未变的用户，大幅节省流量。
- **返回 `r`**：`{ "users": [ PublicUser, ... ] }`（仅返回有变化或本地未缓存的用户）。

### 2.5 搜索用户与查看主页资料 `users.find` / `users.profile`

- `users.find`：参数 `{ "q": "用户名 / USR-XXXXXX / 数字ID" }` → 返回 `{ "user": PublicUser }`。
- `users.profile`：参数 `{ "user_id": 1002 }`（或 `uid_code` / `q`）→ 返回：
  ```json
  {
    "user": { "...": "PublicUser" },
    "is_friend": true,
    "coins": 120,
    "reputation_score": 100,
    "checked_in_today": true,
    "checkin_streak": 3,
    "show_checkin_streak": true,
    "scratch_remaining": 0,
    "titles": [ { "id": 3, "name": "初入旧聊", "color": "#4A90E2" } ],
    "checkin_days": 12
  }
  ```
  （`checkin_days` 仅查看自己主页时返回。）

---

## 3. 聊天 API（好友、会话、群聊、消息与实时同步）

### 3.1 好友管理

| 方法 | 参数 `p` | 返回 `r` | 缓存策略 |
| --- | --- | --- | --- |
| `friends.list` | `{}` | `{ "friends": [ { "user": PublicUser, "chat_id": 88, "remark": "", "is_online": true, "presence_status": "online" } ] }` | 启动/手动刷新时拉取并落盘，切 Tab 直接读本地缓存 |
| `friends.requests` | `{}` | `{ "requests": [ { "id": 18, "from_user": PublicUser, "status": 0, "created_at": 1730000000000 } ] }` | ⚠️ 返回主键字段是 **`id`**（不是 `request_id`）；仅在进入申请页或收到通知时拉取 |
| `friends.request` | `{ "to_user_id": 1002 }` 或 `{ "target": "用户名/UID" }` | `{ "request_id": 18 }` | — |
| `friends.respond` | `{ "request_id": 18, "accept": true }` | `{ "ok": true, "chat_id": 88 }` | `request_id` 填 `friends.requests` 返回项的 **`id`**；同意后合并写入本地缓存 |
| `friends.remark` | `{ "friend_user_id": 1002, "remark": "备注名" }` | `{ "ok": true }` | 同步更新本地好友缓存 |

### 3.2 会话列表与群聊

#### `dialogs.get` — 拉取会话列表（强制使用 `since_ms` 增量复用）

- **参数 `p`**：
  ```json
  { "since_ms": 1730000000000, "before_ms": 0, "limit": 50 }
  ```
  - 兼容别名 `since`（等同 `since_ms`）；`limit` 默认 `100`，上限 `200`。
  - **首次拉取**：`since_ms` 传 `0`，将返回的 `dialogs` 全部写入本地缓存，并保存响应里的 `server_ms`。
  - **后续刷新**：**必须传入上次保存的 `server_ms` 作为 `since_ms`**，只拉有变动会话并按 `chat_id` 合并进本地缓存！（不传 `since_ms` 触发严格频控，每分钟最多 6 次）。
- **返回 `r`**：
  ```json
  {
    "dialogs": [
      {
        "chat_id": 1,
        "type": 2,
        "top_seq": 520,
        "read_seq": 518,
        "outbox_read_seq": 519,
        "unread": 2,
        "mentions": 0,
        "activity_ms": 1730000123456,
        "last_preview": "欢迎来到旧聊",
        "title": "旧聊官方群",
        "avatar_media_id": 0,
        "avatar_url": "",
        "pinned": false,
        "muted": false,
        "mute_until": 0,
        "muted_until": 0,
        "folded": false,
        "role": 1,
        "group_nick": "",
        "announcement": "文明聊天",
        "announcement_mode": "bar",
        "announcement_updated_at": 1730000000000,
        "global_mute": false,
        "join_approval": false,
        "is_official": true,
        "members_ver": 45,
        "member_count": 93,
        "peer_user_id": 0
      }
    ],
    "has_more": false,
    "server_ms": 1730000124000
  }
  ```
  - `type`：`1` = 私聊，`2` = 群聊。私聊时 `peer_user_id` 为对方 `user_id`。`role`：`1` 普通成员、`2` 管理员、`3` 群主。

#### 会话与群聊辅助接口

- `chats.openDirect`：参数 `{ "peer_user_id": 1002 }`（兼容别名 `user_id`）→ 返回 `{ "chat": Chat, "created": false }`（仅好友可发起私聊；错误码含 `CANNOT_CHAT_SELF`、`USER_NOT_FOUND`、`NOT_FRIEND`）。
- `chats.getInfo`：参数 `{ "chat_id": 1 }` → 返回 `{ "chat": Chat, "my_role": 1, "my_member": PublicChatMember, "pending_join_count": 0 }`（`pending_join_count` 仅管理员/群主返回；缓存到本地，仅当 `members_ver` 变动或打开资料页时再刷）。
- `chats.createGroup`：参数 `{ "title": "群名称", "member_ids": [1002, 1003] }` → 返回 `{ "chat": Chat }`。
- `chats.join`：参数 `{ "chat_id": 1, "reason": "选填入群理由（最多60字）" }` → 返回 `{ "status": "joined", "member": PublicChatMember }` 或需审批时 `{ "status": "pending", "request_id": 9 }`。
- `chats.leave`：参数 `{ "chat_id": 1 }` → 退出群聊。
- `dialogs.setSettings`：参数 `{ "chat_id": 1, "muted": true, "mute_until": 0, "folded": false }`（兼容别名 `muted_until`，负数自动归 0）→ 返回 `{ "ok": true, "chat_id": 1, "muted": true, "mute_until": 0, "folded": false, "server_ms": 1730000124000 }`。
- `chat.members.diff`：⚠️ **增量参数名为 `since_ver`**（请勿误写为 `ver`）：
  - 参数 `{ "chat_id": 1, "since_ver": 45, "limit": 200 }`
  - 返回 `{ "members": [ { "user_id": 1001, "role": 3, "member_ver": 46, "left": false, "group_nick": "", "group_title": "", "ban_until": 0 } ], "users": [ PublicUser, ... ], "next_ver": 46, "has_more": false }`（将 `next_ver` 持久化为本地 `members_ver`，下次传入 `since_ver`；`left == true` 表示已退群）。
- `chat.onlineCount`：参数 `{ "chat_id": 1 }` → 返回 `{ "online": 18 }`。

### 3.3 消息收发、历史分页与管理

**消息类型码 `type`**：
`1` = 文本，`2` = 图片，`3` = 语音，`4` = 文件，`5` = 红包（只读展示），`6` = 系统提示，`7` = 名片（用户/群名片，可读可发；底层另支持 `group_invite` 邀请卡展示），`8` = 小程序卡片（可读可发）。

#### `messages.getHistory` — 拉取消息历史（必须带 `known` 并本地缓存 `seq`）

- **参数 `p`**：
  ```json
  {
    "chat_id": 1,
    "anchor_seq": 0,
    "dir": "before",
    "limit": 30,
    "known": { "1001": 4, "1002": 2 }
  }
  ```
  - `anchor_seq`：`0` 表示从最新消息开始；翻旧消息传本地最早一条的 `seq`（`dir: "before"`）；补拉新消息传本地最新一条的 `seq`（`dir: "after"`）；定位上下文可传目标 `seq` 配合 `dir: "around"`。`limit` 默认 `50`，最大 `100`。
  - `known`（**必传**）：本地缓存的用户资料版本号表 `{ "<user_id>": profile_ver }`。
- **返回 `r`**：
  ```json
  {
    "messages": [
      {
        "chat_id": 1,
        "seq": 520,
        "sender_id": 1002,
        "random_id": 1730000123001,
        "type": 1,
        "body": "你好呀！",
        "media_id": null,
        "reply_seq": null,
        "edit_ver": 0,
        "deleted": false,
        "ext": {
          "mentions": [],
          "burn_after": 0,
          "extra": { "w": 1080, "h": 1440 },
          "file_expires_at": 0,
          "recalled_by": 0
        },
        "created_at": 1730000123456
      }
    ],
    "users": [ /* 仅包含 known 中缺失或版本过期的 PublicUser，合并写入本地缓存 */ ],
    "members": [ /* 群成员昵称与角色信息 */ ],
    "has_more_before": true,
    "has_more_after": false,
    "outbox_read_seq": 519
  }
  ```
  - `ext` 按需出现：图片消息由服务端自动回填 `ext.extra.w` / `h`，文件消息回填 `ext.file_expires_at`（7 天有效期），被撤回时记录 `ext.recalled_by`。
- **缓存铁律**：每条消息以 `(chat_id, seq)` 为主键存盘。再次点进同一个聊天时**先直接渲染本地数据库的消息**，只需对比会话 `top_seq` 与本地 `max_seq`：若相等则 **0 请求**；若有缺口再按 `anchor_seq = local_max_seq, dir = "after"` 增量补齐！

#### `messages.send` — 发送消息

- **参数 `p`**：
  ```json
  {
    "chat_id": 1,
    "random_id": 1730000999001,
    "type": 1,
    "body": "消息内容",
    "media_id": null,
    "reply_seq": null,
    "mentions": [],
    "burn_after": 0,
    "extra": {},
    "forward_media_ids": []
  }
  ```
  - `random_id`：客户端生成的 64 位非零随机数/时间戳，用于网络重试幂等防重发。
  - 发送图片/语音/文件时：`type` 填 `2` / `3` / `4`，`media_id` 填上传接口返回的整数 ID，`body` 可放文字说明或文件名/时长 JSON。
  - 发送名片（`type = 7`）时 `body` 为 JSON `{"card":{"kind":"user"|"group",...}}`；发送小程序卡片（`type = 8`）时 `body` 为 JSON `{"miniapp":{"app_id":"...",...}}`；**两者均禁止同时携带 `media_id`、`forward_media_ids` 或 `reply_seq`**。
  - 引用回复支持在 `body` 传 `{"text":"...","quote":{"id":"chatId:seq",...}}`（服务端强校验且原消息撤回后自动标记 `recalled: true`）；合并转发需使用 `[[OC_FWD_V1]]` 协议并经服务端源消息校验。
- **返回 `r`**：`{ "seq": 521, "created_at": 1730000999123, "deduped": false, "message": Message }`（发送成功后立即写入本地消息缓存）。

#### 已读、编辑与撤回

- `messages.read`：参数 `{ "chat_id": 1, "max_seq": 521 }` → 返回 `{ "read_seq": 521 }`（打开聊天或收到新消息查看后上报，避免重复上报同一个 `max_seq`）。
- `messages.edit`：参数 `{ "chat_id": 1, "seq": 521, "body": "修改后的正文" }` → 返回 `{ "seq": 521, "edit_ver": 1 }`（系统消息 `type=6`、名片 `type=7` 与小程序卡片 `type=8` 不可编辑）。
- `messages.delete`（撤回）：参数 `{ "chat_id": 1, "seq": 521 }` → 返回 `{ "ok": true, "is_latest": true }`（同步更新本地记录为 `deleted: true`；红包消息不可撤回 `RED_PACKET_CANNOT_RECALL`，系统消息不可撤回；群主/管理员可撤回低权限成员消息）。

### 3.4 实时消息同步（长轮询 + 水位线增量追平）

- `sync.getState`：参数 `{}` → 返回 `{ "pts": 350, "server_ms": 1730000124000 }`。
- `sync.getDifference`：参数 `{ "pts": 350, "limit": 200 }` → 一次性拉取离线期间的个人事件增量（`limit` 默认/上限均为 `200`）。
- `sync.poll`（**实时接收推荐方式**）：
  - **参数 `p`**：`{ "pts": 350, "timeout": 25, "limit": 200 }`（`timeout` 会被服务端夹紧在 `1..25` 秒，建议传 `25`；`limit` 上限 `200`）。
  - **行为**：若暂无新事件，服务端会挂起等待最多 25 秒，一旦有新私聊消息、@提醒、已读回执或群变更会立即返回；客户端将 `pts` 更新为返回的最新 `pts` 并落盘后再发下一次长轮询。
  - **返回 `r`**：
    ```json
    {
      "too_long": false,
      "pts": 352,
      "server_pts": 352,
      "has_more": false,
      "events": [
        { "pts": 351, "kind": 1, "chat_id": 88, "payload": { "...": "..." }, "created_at": 1730000200000 }
      ]
    }
    ```
  - `events[].kind` 与 `payload` 说明：
    - `1` 私聊新消息：`payload` 为完整 `Message` 对象（可顺带合并入本地消息表）；
    - `2` 收件箱已读：`{ "read_seq": 521 }`（同步本地未读数）；
    - `3` 对方已读回执：`{ "outbox_read_seq": 521 }`（用于更新“对方已读”状态）；
    - `4` 群内被 @：`{ "seq": 520, "sender_id": 1002, "preview": "..." }`；
    - `5` 加入会话 / `6` 离开会话：`{ "chat_id": 1, ... }`（刷新或移除本地会话）；
    - `7` 会话设置变更：`{ "muted": true, "mute_until": 0, "folded": false }`；
    - `8` 系统 / 好友 / 群务事件：`payload.event` 常见值包括 `"friend_request"`、`"friend_accepted"`、`"group_invite"`、`"join_request"`、`"join_reviewed"`、`"report_result"`、`"penalty"`、`"redpacket_refund"` 等。
  - **群聊增量提示**：群聊消息不会写入每个成员的 `pts`（防大群写放大）。最佳实践是：`sync.poll(timeout: 25)` 正常返回空（满 25 秒）或收到事件后，立刻顺手做一次**带 `since_ms` 的 `dialogs.get`**（切勿不带 `since_ms`，否则撞每分钟 6 次限流），仅当某个群的 `top_seq > local_max_seq` 时再调用 `messages.getHistory(dir: "after")` 补拉缺失消息。
  - 若 `too_long == true`，说明离线时间较长，直接用 `dialogs.get`（带 `since_ms`）对齐会话列表并将本地 `pts` 更新为 `server_pts`。

---

## 4. 媒体资源访问与上传 API（图片 / 头像 / 语音 / 文件）

> **⚠️ 再次重申缓存铁律**：任何头像、聊天图片、朋友圈配图、语音与文件，通过 `media.getUrls` 拿到临时下载地址并下载后，**必须按 `(media_id, kind)` 永久存入本地磁盘 / IndexedDB / CacheStorage 并直接复用本地文件或 Blob URL**！网关对同一 `(media_id, kind)` 每 60 秒最多放行 2 次，超限立刻返回 `429 CACHE_REUSE_REQUIRED`。

### 4.1 识别 `ocmedia://` 引用与解析 `media_id`

用户头像（`avatar_url`）、群头像、引用缩略图、朋友圈图片（`media_urls`）可能返回：
1. 直接整数 `media_id`（如 `avatar_media_id: 502`、`message.media_id: 618`、`moment.media_ids: [701, 702]`）；
2. 内部媒体引用串，**存在两种前缀形式**：
   - 公开资源：`ocmedia://pub/<media_id>/(orig|thumb)`（调 `media.getUrls` 时 `chat_id` 传 `0`）；
   - 会话资源：`ocmedia://<chat_id>/<media_id>/(orig|thumb)`（如群头像、引用消息图片缩略图；调 `media.getUrls` 时 `chat_id` 传解析出的整数 `chat_id`）。
   - **推荐统一解析正则**：`^ocmedia://(pub|\d+)/(\d+)/(orig|thumb)$`（第 1 组为 `"pub"` 时 `chat_id = 0`，否则转整数；第 2 组为 `media_id`；第 3 组为默认 `kind`）。

### 4.2 批量换取媒体下载地址 `media.getUrls`

- **参数 `p`**：
  ```json
  {
    "chat_id": 1,
    "items": [
      { "media_id": 618, "kind": "thumb" },
      { "media_id": 619, "kind": "thumb" }
    ]
  }
  ```
  - `chat_id`：
    - 聊天内的图片 / 语音 / 文件或 `ocmedia://<chat_id>/...` 引用：传对应的 `chat_id`（服务端校验成员访问权限）；
    - 公开媒体（用户头像、主页封面、朋友圈图片或 `ocmedia://pub/...`）：传 `0`。
  - `items`：开放网关单次最多 **20** 项（超限返回 `400 TOO_MANY_ITEMS`）。`kind` 支持 `"thumb"`（约 320px 缩略图，列表/气泡/朋友圈默认必选）或 `"orig"`（原图/原文件，仅用户主动点开大图或下载文件时请求）。
- **返回 `r`**：
  ```json
  {
    "urls": [
      {
        "media_id": 618,
        "kind": "thumb",
        "url": "https://...",
        "fallback_url": "http://...",
        "expires_at": 1730000424000,
        "ttl_ms": 300000
      }
    ]
  }
  ```
- **下载与缓存规范**：
  1. 先查本地缓存 `cacheKey = "media:" + media_id + ":" + kind`，**命中直接返回本地文件/Blob，绝对不要调 `media.getUrls`**；
  2. 未命中时先检查内存 `inFlightMap[cacheKey]` 防止并发重复请求；
  3. 合并同一时刻所有未命中的媒体（按 `chat_id` 分组，每批最多 20 项）发起一次 `media.getUrls`；
  4. 用 `GET url`（失败时回退 `GET fallback_url`；当后端处于本地存储模式时会返回 `/v3/media/download?...` 签名链接）下载二进制，立刻落盘到 `cacheKey` 下；
  5. 若返回项带 `err`（常见：`FILE_EXPIRED`、`MEDIA_NOT_FOUND`、`PERMISSION_DENIED`、`RATE_LIMITED`、`SIGN_FAILED`），对前 3 种做负缓存标记，不再重试。

### 4.3 上传图片 / 语音 / 文件（去重秒传 + 分片上传）

1. **先查重 `media.check`**：计算文件 `sha256`（小写 64 位 hex，或 `md5`）与字节长度 `size`：
   - 请求 `p`：`{ "sha256": "<64位hex>", "size": 123456 }`（也支持 `{ "md5": "<32位hex>", "size": 123456 }`）
   - 若返回 `{ "exists": true, "media_id": 801, "media_ref": "ocmedia://pub/801/orig", "size": 123456, "mime": "image/jpeg", "md5": "...", "url": "..." }`，说明服务器已有同内容文件，**直接复用 `media_id`**，无需重复上传！
2. **初始化上传 `media.uploadInit`**：
   - 请求 `p`：
     ```json
     {
       "sha256": "<64位hex>",
       "md5": "<选填32位hex>",
       "size": 123456,
       "mime": "image/jpeg",
       "filename": "photo.jpg",
       "transport": "proxy",
       "accept_put": true
     }
     ```
   - 限制：图片最大 `5 MiB`（超限 `IMAGE_TOO_LARGE`），普通文件最大 `50 MiB`（超限 `INVALID_FILE_SIZE`）。推荐传 `"transport": "proxy"`，全程走同一 JSON 接口分片上传，无需处理对象存储跨域；若省略 `transport` 且后端启用直传，会返回 `mode: "direct"`、`expires_at`、`upload_method`、`put_url`/`put_headers` 或 `post_url`/`form_fields`。
   - 若返回 `exists: true` 直接使用 `media_id`；否则拿到 `upload_id`。
3. **分片上传 `media.uploadChunk`**：
   - ⚠️ 网关整包请求体硬上限为 **4 MiB**（Base64 膨胀约 33%），建议单片控制在 **`512 KiB ~ 1 MiB`**，且不要把多片合并进同一批 `calls`（单批总和极易超 4 MiB 触发 `413 PAYLOAD_TOO_LARGE`）。
   - 请求 `p`：`{ "upload_id": "<upload_id>", "offset": 0, "data_b64": "<Base64分片数据>" }`
   - 返回 `r`：`{ "upload_id": "...", "next_offset": 524288 }`，循环直到 `next_offset == size`。
4. **完成提交 `media.uploadComplete`**：
   - 请求 `p`：`{ "upload_id": "<upload_id>", "width": 1080, "height": 1440, "duration": 0 }`
   - 返回 `r`：`{ "media_id": 802, "media_ref": "ocmedia://pub/802/orig", "size": 123456, "mime": "image/jpeg", "md5": "...", "width": 1080, "height": 1440, "url": "..." }`
   - **顺手缓存**：上传成功后，把本地原文件直接写入本地媒体缓存 `media:802:orig` 与缩略图缓存，**不要刚传完又去服务器下载自己发的图！**

---

## 5. 朋友圈 API

> 缓存约束：首次进入朋友圈拉取第一页后立即缓存到本地；再次切换回朋友圈 Tab 时先展示本地缓存，只在用户主动下拉刷新或点加载更多时发请求。每条动态里的配图与作者头像严格遵守第 4 章的本地永久缓存规则。

### 5.1 刷朋友圈动态流 `moments.feed`

- **参数 `p`**：`{ "before_id": 0, "limit": 20, "scope": "" }`
  - `before_id`：首次传 `0`，上拉加载更早动态传当前最后一条的 `id`，`limit` 最大 `50`。
  - `scope`（选填）：默认 `""` 拉取广场/公开动态；传 `"friends"` 仅看好友与自己的动态。
- **返回 `r`**：
  ```json
  {
    "moments": [
      {
        "id": 95,
        "author": { "user_id": 1001, "username": "alice", "nickname": "小爱", "avatar_media_id": 502, "profile_ver": 4 },
        "body": "今天天气真好！",
        "media_ids": [802],
        "media_urls": ["ocmedia://pub/802/orig"],
        "miniapp": null,
        "location": "上海",
        "visibility": 0,
        "like_count": 3,
        "comment_count": 1,
        "liked": false,
        "comments": [
          {
            "id": 12,
            "moment_id": 95,
            "author": { "user_id": 1002, "nickname": "阿明", "profile_ver": 2 },
            "reply_to_user_id": 0,
            "body": "拍得真好看",
            "created_at": 1730000500000
          }
        ],
        "created_at": 1730000400000
      }
    ],
    "has_more": true
  }
  ```

### 5.2 查看指定用户朋友圈 `moments.user`

- **参数 `p`**：`{ "user_id": 1001, "before_id": 0, "limit": 20 }`（`user_id` 传 `0` 表示查看自己）。
- **返回 `r`**：同 `moments.feed`（`{ "moments": [...], "has_more": false }`）。

### 5.3 发布朋友圈 `moments.create`

- **参数 `p`**：
  ```json
  {
    "body": "分享一张刚拍的照片",
    "media_ids": [802],
    "media_urls": [],
    "miniapp": null,
    "location": "北京",
    "visibility": 0
  }
  ```
  - `body` 最多 2000 字，`media_ids` / `media_urls` 最多 9 张（先走第 4.3 节上传拿到 `media_id`），`miniapp` 可选附带小程序卡片对象，正文/图片/卡片至少有一项。
  - `visibility`：`0` = 公开（广场可见）、`1` = 仅好友可见、`2` = 仅自己可见。
- **返回 `r`**：`{ "moment": MomentItem }`（直接插入本地朋友圈缓存顶部，无需重拉列表）。

### 5.4 点赞 / 取消点赞 `moments.like`

- **参数 `p`**：`{ "moment_id": 95 }`
- **返回 `r`**：`{ "liked": true, "like_count": 4 }`（就地更新本地缓存该条动态的 `liked` 与 `like_count`）。

### 5.5 评论朋友圈 `moments.comment`

- **参数 `p`**：`{ "moment_id": 95, "reply_to_user_id": 0, "body": "太棒了！" }`（最多 500 字；回复某人评论时填对方 `user_id`）。
- **返回 `r`**：`{ "comment": MomentComment }`（就地追加到该动态本地 `comments` 数组，无需重拉列表）。

### 5.6 删除自己的朋友圈 `moments.delete`

- **参数 `p`**：`{ "moment_id": 95 }`
- **返回 `r`**：`{ "ok": true }`（从本地朋友圈缓存移除该条）。

---

## 6. 给 AI Agent 的客户端缓存架构参考与必过自检表

### 6.1 推荐本地缓存表设计（SQLite / IndexedDB / 本地 JSON + 文件目录）

| 本地存储区域 | 主键 | 存什么 | 复用与刷新时机 |
| --- | --- | --- | --- |
| `kv_meta` | `key` | `token`、`me_user`、`pts`、`dialogs_since_ms` | 启动立即恢复登录态与界面，绝不重复登录 |
| `users` | `user_id` | 完整 `PublicUser` + `profile_ver` | 每次调 `users.get` / `messages.getHistory` 必传 `known` 版本号 |
| `dialogs` | `chat_id` | `DialogItem` + `local_max_seq` | 仅带 `since_ms` 增量合并 |
| `messages` | `(chat_id, seq)` | 完整 `Message` | 进入聊天秒开本地消息；只补拉缺失 `seq` 区间 |
| `group_members` | `(chat_id, user_id)` | 群成员信息 + `members_ver` | 仅当 `members_ver` 变化时调 `chat.members.diff` |
| `moments` | `moment_id` | `MomentItem` | 切换 Tab 秒开本地缓存；点赞/评论/发帖本地乐观合并 |
| `media_cache` | `media_id:kind` | 图片/语音/文件二进制本体 | **命中永不再调 `media.getUrls` 或重新下载**；上传后顺手写入 |

### 6.2 AI 交付客户端代码前必过 6 项自检

1. **冷启动复用**：重启客户端后，是否直接用本地缓存渲染会话列表、消息、头像和朋友圈，而不是清空重拉？
2. **媒体零重复拉取**：滚动聊天记录、切换 Tab、重新打开图片预览时，是否 100% 命中本地 `(media_id, kind)` 缓存且没有发出多余 `media.getUrls`？
3. **缩略图优先**：头像、消息列表图片、朋友圈九宫格是否默认拉 `kind: "thumb"`，仅点开原图时才拉 `kind: "orig"`？
4. **增量参数齐全**：`dialogs.get` 是否传 `since_ms`？`messages.getHistory` 是否传 `known`？`chat.members.diff` 是否传 **`since_ver`**？
5. **长轮询替代短轮询**：是否使用 `sync.poll(timeout: 25)` 并在报错/`429`（含纯文本 `FLOOD_WAIT_<N>`）时指数退避，没有任何高频 `setInterval` 轮询接口？
6. **本地写入即时生效**：发送消息、发朋友圈、点赞、评论、上传媒体成功后，是否直接合并写入本地缓存而不是整页重新请求服务器？

---

## 7. 服务发现 `/bootstrap.json` 与官方客户端更新通道

官网同时充当节点引导与官方版本发布服务（公开只读，无需 Token）：

- `GET https://oc.mcl0.cn/bootstrap.json`（兼容别名 `/v3/bootstrap` 与 `GET /` 携带 `Accept: application/json`）：
  ```json
  {
    "schema_version": 1,
    "updated_at": 1730000000000,
    "base_url": "http://...",
    "backup_urls": [],
    "server_keys": [ { "key_id": 1, "public_hex": "...", "active": true } ],
    "announcement": { "id": "welcome-v3", "title": "...", "body": "...", "force": false, "url": "" },
    "update": { "version_code": 10101, "version_name": "1.1.1", "changelog": "...", "apk_url": "https://...", "apk_size": 1390000, "sha256": "...", "force": false },
    "dev_update": { "version_code": 10110, "version_name": "1.1.10-dev", "changelog": "...", "apk_url": "https://...", "apk_size": 1391684, "sha256": "...", "force": false }
  }
  ```
- 当 `update` / `dev_update` 未配置公开 `apk_url` 而配置了 `apk_object_key` 时，引导服自动签发 15 分钟有效 S3 下载链。
- 另有独立精简通道：`GET /update/update.json`、`GET /update/dev_update.json`、`GET /update/release.apk`（302 跳转），以及面向老旧系统浏览器的纯 HTTP 中转下载 `GET /lite/dl/release.apk` / `/lite/dl/dev.apk`。

---

## 8. 第三方客户端商店与自动更新检查 API

已通过官方审核上架至官网 [第三方客户端页面](https://oc.mcl0.cn/clients) 的客户端，可直接调用以下公开接口检查新版本（支持 CORS，无需登录 Token）：

```
GET https://oc.mcl0.cn/clients/api/update?slug={你的slug}&current_code={当前整数版本号}
```

### 返回示例

```json
{
  "ok": true,
  "slug": "oldchat-win",
  "name": "旧聊桌面版",
  "platform": "windows",
  "current_code": 1,
  "has_update": true,
  "latest": {
    "id": 12,
    "release_id": 12,
    "client_id": 3,
    "version_code": 2,
    "version_name": "1.1.0",
    "changelog": "新增快捷键与语音播放",
    "file_name": "oldchat-win-1.1.0.exe",
    "file_size": 18452310,
    "sha256": "...",
    "force": false,
    "force_update": false,
    "downloads": 86,
    "download_url": "https://oc.mcl0.cn/clients/api/download/12",
    "direct_url": "https://...（15分钟有效OSS签名直链；本地存储模式回退为download_url）",
    "created_at": 1730000000000,
    "published_at": 1730000000000
  }
}
```

- 常见错误：缺少 `slug` 返回 HTTP `400 BAD_PARAMS`；客户端不存在或未过审返回 HTTP `404 NOT_FOUND`。
- 推荐使用 `latest.download_url` 下载（会自动累加下载计数并 302 跳转至 OSS 签名直链），下载后校验 `latest.sha256`。

### 第三方客户端商店全量端点一览

| 接口 | 方法 | 鉴权 | 说明 |
| --- | --- | --- | --- |
| `/clients/api/update` | `GET` | 公开 | 按 `slug` + `current_code` 检查最新版本 |
| `/clients/api/download/{release_id}` | `GET` | 公开 | 累计下载计数并 302 跳转至安装包直链 |
| `/clients/api/list` | `GET` | 公开 | 列出已上架客户端（可选 `?platform=windows\|macos\|linux\|android\|ios\|cross`） |
| `/clients/api/detail` | `GET` | 公开 | 查看单个客户端详情与历史版本（`?slug=...` 或 `?id=...`） |
| `/clients/api/shot` | `GET` | 公开 | 读取客户端展示截图 |
| `/clients/api/login` | `POST` | 公开 | 开发者使用旧聊账号登录获取商店管理会话 |
| `/clients/api/me` / `/clients/api/mine` | `GET` | 开发者 | 获取当前开发者信息 / 已提交的客户端与审核状态 |
| `/clients/api/upload/shot` / `/upload/file` | `POST` | 开发者 | 上传截图（PNG/JPG/WEBP/GIF，≤ 5 MiB）与安装包（支持 `.exe/.msi/.apk/.ipa/.dmg/.pkg/.AppImage/.deb/.rpm/.zip/.tar.gz/.tgz/.7z/.jar`，≤ 120 MiB） |
| `/clients/api/submit` / `/clients/api/release` | `POST` | 开发者 | 提交新客户端审核（`slug` 规则 `^[a-z0-9][a-z0-9_-]{1,31}$`）/ 为过审客户端发布新版本 |

---

## 9. 开放平台：独立 OAuth 身份登录与小程序旧币支付 API

开发者可在旧聊客户端 **「发现 → 小程序 → 右上角 `⋯` → 开发者开放凭证」** 中自助创建应用并获取 `client_id`（`ocapp_...`）与 `client_secret`（`ocsec_...`）。

> **安全红线说明**：开放平台 OAuth 签发的 `ocoa_...` 令牌独立存储于 `oauth_tokens` 表，**与主聊天会话完全物理隔离**，绝不可用于调用 `/open/api/rpc` 或 `/v3/rpc`，无法读取用户聊天记录、好友或群组，仅可读取公开身份信息。

### 9.1 OAuth 开放认证接口

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/open/oauth/authorize` | `GET / POST` | 网页端标准授权页：携带 `?client_id=ocapp_...&redirect_uri=https://...&state=...&scope=profile`，用户确认授权后 302 重定向回 `redirect_uri?code=occd_...&state=...` |
| `/open/oauth/token` | `POST` | 授权码换取令牌：支持 JSON、`application/x-www-form-urlencoded`、HTTP Basic Auth 或请求头 `X-Client-ID` / `X-Client-Secret`，携带 `code`（可选 `redirect_uri`）→ 返回 `{ "ok": true, "access_token": "ocoa_...", "token": "ocoa_...", "token_type": "Bearer", "open_id": "oid_...", "scopes": "profile", "expires_at": ... }`（`code` 5 分钟有效且单次消费） |
| `/open/oauth/userinfo` | `GET / POST` | 查询用户公开身份：请求头 `Authorization: Bearer ocoa_...`（或参数 `access_token`）→ 返回 `{ "ok": true, "open_id": "oid_...", "uid": 10086, "uid_code": "USR-XXXXXX", "username": "...", "display_name": "...", "avatar_url": "...", "title": "...", "title_color": "#4A90E2", "scopes": "profile", "client_id": "...", "expires_at": ... }` |
| `/open/oauth/revoke` | `POST` | 吊销令牌：支持 JSON `{ "access_token": "ocoa_..." }` / `{ "token": "ocoa_..." }` 或请求头 `Authorization: Bearer ocoa_...` → `{ "ok": true }` |

### 9.2 小程序旧币支付服务端接口

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/open/pay/create` | `POST` | 预下单：传入 `client_id` + `client_secret`（支持 JSON、HTTP Basic Auth 或 `X-Client-ID` / `X-Client-Secret`）及 `{ "out_trade_no", "amount", "title", "attach"?, "notify_url"? }`；`amount` 限制整数 **`1..10000000`**，`notify_url` 禁止内网/回环地址（否则 `INVALID_NOTIFY_URL`），同 `out_trade_no` 幂等但参数不一致返回 HTTP `409 ORDER_MISMATCH` → 返回 `{ "ok": true, "prepay_id": "ocpre_...", "order_no": "ocpay_...", "out_trade_no": "...", "amount": 10, "title": "...", "status": "pending", "expires_at": ... }`，将 `prepay_id` 下发给小程序调用 `oc.pay{ prepay_id = ... }` 拉起原生旧币收银台 |
| `/open/pay/query` | `GET / POST` | 权威查单：传入 `client_id` + `client_secret`（支持 JSON、Basic Auth 或 `X-Client-ID` / `X-Client-Secret`）及 `order_no` 或 `out_trade_no` → 返回 `{ "ok": true, "order_no", "prepay_id", "out_trade_no", "status": "paid" \| "pending" \| "expired", "amount", "title", "attach", "payer_open_id", "created_at", "paid_at" }` |

### 9.3 支付成功异步 Webhook 载荷与验签

若创建订单时传入了公网 `notify_url`，用户完成支付后服务端会向 `notify_url` 异步发送 `POST` 请求（`Content-Type: application/json`），附带签名头：

```
X-OC-Signature: sha256=<hex(HMAC_SHA256(raw_body, client_secret))>
```

请求体 JSON 结构：

```json
{
  "event": "pay.succeeded",
  "client_id": "ocapp_...",
  "order_no": "ocpay_...",
  "prepay_id": "ocpre_...",
  "out_trade_no": "your_order_001",
  "amount": 10,
  "title": "商品标题",
  "attach": "透传参数",
  "payer_open_id": "oid_...",
  "paid_at": 1730000600000
}
```

请务必先用原始字节流 `raw_body` 校验 `X-OC-Signature`，再按 `out_trade_no` 做幂等发货，并以 `2xx` 响应确认接收。
