# 线上网关实测报告（2026-12-12）

> 环境：单账号 `outorinemuri`（user_id 614，UID 码 USR-000614），无好友。全部通过脚本直连 `https://oc.mcl0.cn/open/api/rpc`，未运行 Android 客户端。
> 私聊双向、好友请求、群成员变更广播等需要第二个账号的能力无法验证，已在文中标注「未验证」。
> 为避免污染公共频道，写操作在自建群 `OCN probe sandbox`（chat_id 2205，创建后已退出删除）中完成；官方频道只发过 1 条 "x" 并已撤回。

## 1. 信封与批量语义（对 02 的校正）

| 场景 | HTTP | 返回 | 其它调用是否执行 |
|---|---|---|---|
| 批量 17 条 | **400** | `results[0]={id:0,err:"BATCH_TOO_LARGE",msg:"单次批量最多 16 条调用"}` | — |
| `calls: []` | **400** | `id:0 err:"EMPTY_CALLS"` | — |
| 方法不在白名单 | **403** | 只回该条 `id=<调用id>, err:"METHOD_NOT_ALLOWED", msg:"开放 API 不支持该方法：x.y"` | **否**（验证先于执行） |
| 信封级参数校验失败（如 `media.getUrls` 的 `items: []`） | **400** | 只回该条调用 `err:"BAD_PARAMS"` | **否**（整批被拒，其它调用一条都没跑） |
| 请求体 > 4 MiB | **413** | `id:0 err:"PAYLOAD_TOO_LARGE" msg:"单次请求体不能超过 4 MiB"`（base64 4 MiB 即触发） | — |
| 方法级语义错误（`NOT_MEMBER` / `MESSAGE_TOO_LONG` / `CARD_INVALID` / `IMAGE_TOO_LARGE` / `INVALID_FILE_SIZE` / `PERMISSION_DENIED` / 名片带 `reply_seq` 的 `BAD_PARAMS`） | **200** | 该条 `ok:false, err, r:{}`，**没有 msg 字段**（需本地文案） | 是，其余正常 |
| 无 token | 200 | `results[0].err="UNAUTHORIZED"`（无 msg） | — |

**结论：**
1. `BAD_PARAMS` 有两种：HTTP 400 的是**信封级校验**（整批中止、其余调用不执行），HTTP 200 的是**方法级语义**（只影响该条）。客户端必须靠 HTTP 状态码区分。
2. **禁止把「关键读」和「参数可能非法的高风险写」放进同一批**——一个信封级 400 会让整批读也丢失。
3. 方法级错误没有 `msg`，`r` 是空对象 `{}` 而不是缺省；信封级错误的 `r` 才是缺省（`undefined`）。
4. 客户端未知参数被静默忽略（`messages.send` 带 `unknown_param` 照常成功）。

## 2. 限流实测

| 接口 | 触发条件 | 实测结果 |
|---|---|---|
| `dialogs.get`（不带 `since_ms` 全量） | 8 秒内第 7 次 | **429** + `Content-Type: json`，`err:"CACHE_REUSE_REQUIRED"`，`msg:"全量拉取会话列表过于频繁，请缓存到本地并使用 since_ms 增量拉取"`，响应头 **`Retry-After: 60`** |
| `media.getUrls` 同一 `(media_id,kind)` | 60 秒内第 2 次 | **429**，`err:"CACHE_REUSE_REQUIRED"`，`msg:"60 秒内重复请求同一媒体(media_id=11362, kind=orig)，请务必缓存到本地并复用"` |
| `messages.send` | 约 1 条/秒连续 12 条 | 全部 200 成功，未触发限流（每条约 200–400 ms） |

**校正**：429 是 **JSON 信封 + err 字段**，不是文档所说的纯文本 `FLOOD_WAIT_<N>`（本账号未复现纯文本形态，仍按两种都兼容实现）；必须读取 `Retry-After` 头。

## 3. 消息模型（对 04 的校正）

### 3.1 类型码：文档漏了 `9 = 视频`

实测在官方频道历史里出现 **type=9**：

```json
{"seq":71999,"type":9,
 "body":"{\"text\":\"[视频] VID_20261211_185856.mp4\",\"video\":{\"media_id\":10897,\"thumb_media_id\":10896,\"duration_ms\":32067,\"width\":720,\"height\":1280,\"size\":24533232,\"file_name\":\"VID_20261211_185856.mp4\",\"mime\":\"video/mp4\"}}",
 "media_id":10897,"ext":{"extra":{"duration_ms":32067}}}
```

→ 顶层 `media_id` 是视频本体，`body.video.thumb_media_id` 是封面；**必须按 9 渲染视频气泡**，否则会显示成一串 JSON 文本。

### 3.2 `random_id` 超出 JS 安全整数

实测值如 `7642896581577768000`、`6886386559408172000`，**大于 2^53**。Kotlin/`Long` 无问题，但任何用 JS/JSON.parse 的脚本或跨平台层都会丢精度 → 以 `random_id` 做幂等键时**必须按 64 位整数解析**。

### 3.3 字段是 omitempty：缺省 ≠ 空数组

实测 `messages` / `users` / `members` / `dialogs` 在无内容时返回 **`null` 或整个 key 缺省**，不是 `[]`：

- `{"messages":null,"users":null,"members":null}`（`dir:"after"` 且无新消息）
- `dialogs.get` 无变更时 `{"dialogs":null,"has_more":false,"server_ms":...}`
- `sync.poll` 空返回时**连 `too_long`/`events` key 都不出现**：`{"pts":47,"server_pts":47}`
- 消息上的 `media_id` / `reply_seq` / `edit_ver` / `deleted` 为 0/false 时**整个字段缺省**

→ 数据层必须用可空类型 + 默认值归一化，禁止直接 `.size`、禁止把缺省当错误。

### 3.4 正文上限 = 16384 **字节**（不是字符）

| 实测 | 结果 |
|---|---|
| ASCII 16384 字节 | 成功 |
| ASCII 32768 字节 | `MESSAGE_TOO_LONG` msg="文字消息不能超过 16KB" |
| 中文 4000 字（12000 字节） | 成功 |
| 中文 6000 字（18000 字节） | `MESSAGE_TOO_LONG` |

→ **按 UTF-8 字节数**校验；对 10（E2E 信封）意味着单条密文封顶 ~16 KB（base64 后约 11.9 KB 明文），超过必须分片成多条 E2E 消息。

### 3.5 `ext.extra` 允许任意客户端 JSON 并原样回传 ✅

发送时带 `extra:{"probe":"x","n":7}`，返回与再次 `getHistory` 都是：

```json
"ext":{"extra":{"n":7,"probe":"x"}}
```

服务端还会自己回填：图片 `ext.extra.w/h`（实测 `{"w":573,"h":422}`）、视频 `ext.extra.duration_ms`。
→ 这是 10（E2E）除 `body` 之外的**第二条隐形通道**，且不占用 16KB 正文字数；但官方客户端是否忽略未知 key 未验证，**不能作为唯一承载**。

### 3.6 名片 / 红包 / 引用回复的真实 body

名片（type 7）**card.id 必须是字符串**，否则 `CARD_INVALID: 缺少用户 ID`：

```json
{"card":{"id":"614","kind":"user","name":"Otori Nemuri","ncuid":"USR-000614",
         "sharer_name":"…","sharer_uid":"614","title":"…","subtitle":"…","avatar":"ocmedia://…","verified":true},
 "text":"[名片] Otori Nemuri","v":1}
```

服务端会**清洗**不可信字段：实测发送时给的 `avatar`/`subtitle` 被置为 `""` 后再落库。
- 名片 + `reply_seq` → `BAD_PARAMS`；名片 + `media_id` → `BAD_PARAMS`（与文档一致）。
- 红包（type 5，只读）：`{"packet_id":"rp_7724…","text":"","total_amount":9,"total_count":2,"v":1}`。
- **引用回复**：官方客户端把引用塞进 type=1 的 body JSON，与 `reply_seq` 是两套机制：
  ```json
  {"quote":{"from_name":"…","from_ncuid":"PLANA1","from_uid":"2","id":"1:72125","text":"…","type":"text","verified":true},
   "text":"telegram上面","v":2}
  ```
  → 渲染引用需同时支持 `reply_seq` 与 body.quote。

### 3.7 编辑 / 撤回 / 已读的真实语义

| 操作 | 实测 |
|---|---|
| `messages.edit` type=1 | 成功，返回 `{edit_ver:1, seq}`；改动确实落库 |
| `messages.edit` type=2（图片） | `PERMISSION_DENIED`（不是「类型不可编辑」专用码） |
| `messages.delete` | 返回 `{is_latest, ok}`；再次拉历史：`deleted:true`、`body` 变空串、会话 `last_preview` 变 `"[已撤回]"` |
| `messages.read` | **`max_seq` 被忽略**：传 7 返回 `read_seq:19`（当时 top=19）；传 20 返回 21；再传 1 仍返回 21。即「已读到当前最新」且单调不回退 |

→ 10（E2E）的编辑必须重发整套密文并靠**密文版本号**（放在 body 信封头）区分，不能依赖 `edit_ver` 语义。

### 3.8 会话与用户字段

- `dialogs.get`：`last_preview` 可能是**不可读的密文串**（实测官方客户端消息出现过 `"DSM4.BAAAX0ATpHrK9i0cNV6…"`）→ 必须当作纯文本原样显示，不要尝试解析。
- `chats.getInfo`：`chat.ext` 里才有 `title/avatar_url/announcement/last_preview/group_code/discoverable/is_official`；`my_member` 含 `read_seq/joined_seq/member_ver`；`my_role` 0=成员、2=群主（自建群实测）。
- **官方频道限量**：`chats.getInfo` 返回 `official_quota:{limit:30, used:4, remaining:26, day_key:"2026-12-12"}`，即**每天最多 30 条**。客户端必须在发送前读取 `remaining`，为 0 时禁用输入框。
- `chat.members.diff`：`{members:[{user_id,role,member_ver}], users:[PublicUser], next_ver:6, has_more:true}`，参数是 `since_ver`。
- `PublicUser` 实测字段：`user_id, username, uid_code, nickname, avatar_url, cover_url, bio, title, title_id, title_color, profile_ver`；**没有 `avatar_media_id`**（文档示例与实际不符），头像一律走 `avatar_url = ocmedia://pub/<id>/orig`。
- `users.get` 参数是 `ids` + `known_vers`；`known_vers` 与最新一致时返回 `{"users":[]}`（不是全量）。
- `users.find` 参数是 `q`（传 `query` → `BAD_PARAMS`）。
- `users.profile` 额外返回 `is_friend / is_blocked / mute_group_msgs / mute_moments / checkin_streak`。

## 4. 同步与 pts（对 03 的校正）

| 场景 | 实测 |
|---|---|
| `sync.getState` | `{pts:47, server_ms:1797036745323}` |
| `sync.poll{pts,timeout:3}` 无事件 | **4.27 秒**后返回 `{pts:47, server_pts:47}`（无 `too_long`/`events` key）→ 实际挂起时间 ≈ timeout + 1.0~1.3 s 网络/调度开销 |
| `sync.poll` 期间群内产生事件 | 1.17 秒返回，`kind:5`（加入会话）`payload:{chat_id:2205,title:"OCN probe sandbox"}`，pts 47→48 |
| `sync.poll{pts:999}`（大于服务端 pts） | `{too_long:true, pts:48, server_pts:48}` — **pts 超前也判为 too_long**，客户端必须无条件重置为 `server_pts` |
| `sync.getDifference{pts:1,limit:200}` | 返回 47 条事件（46 条 `kind:2` 收件箱已读 + 1 条 `kind:5`），**没有 `has_more` / `too_long` 字段** |
| 群聊消息是否推进 pts | **不推进**：自建群内连续发送 19 条，pts 只因「加入会话」「自己已读」变化；群消息必须靠 `dialogs.get(since_ms)` + `getHistory(after)` 补 |
| 自己的已读 | 会产生 `kind:2` 事件（pts 48→49） |
| 建群 | 产生 `kind:5` 事件 |

→ 03 的「too_long 用 dialogs.get 对齐后 pts=server_pts」判断正确；补充：**pts > server_pts 也走同一分支**，且 `events` 缺省时按空处理。

## 5. 媒体链路（对 05 的校正）

实测完整链路（1×1 PNG，68 字节）全部成功：

1. `media.check{sha256,size}` → `{"exists":false}`（无 media_id）
2. `media.uploadInit{sha256,md5,size,mime:"image/png",filename,transport:"proxy",accept_put:true}` → `{exists:false, mode:"proxy", upload_id:"2544d971…", expires_at:1797037833855}`
3. `media.uploadChunk{upload_id, offset:0, data_b64}` → `{next_offset:68, upload_id}`
4. `media.uploadComplete{upload_id,width:1,height:1,duration:0}` → `{media_id:11362, media_ref:"ocmedia://pub/11362/orig", size:68, mime:"image/png", md5:"fcfeb7…", width:1, height:1, url:"https://oldchat.cn-nb2.rains3.com/m/b7/…?X-Amz-…&X-Amz-Expires=1800"}`
5. `messages.send{type:2, media_id:11362, body:"probe image"}` → 服务端回填 `ext.extra:{w:1,h:1}`
6. `media.getUrls{chat_id:2205, items:[{media_id:11362,kind:"thumb"},{…,"orig"}]}` → 每项 `{media_id,kind,used_kind,url,…}`
7. `GET url` → 200，68 字节，`Content-Type: image/png` ✅
8. 再 `media.check` 同 sha256 → `{exists:true, media_id:11362, media_ref, url…}` → 秒传复用 ✅

**校正点：**
- 返回项多一个 **`used_kind`** 字段：请求 `"thumb"` 实际返回 `used_kind:"orig"`（小图无缩略图时降级为原图）→ 缓存 key 要按 `used_kind` 落盘，否则会缓存错。
- URL 是 **预签名对象存储地址**（`oldchat.cn-nb2.rains3.com`，`X-Amz-Expires=1800` = 30 分钟），不是封装的 `/v3/media/download`；`expires_at` 也应作为负缓存/刷新依据。
- 上限实测：`image/png` ≥ 6 MiB → `IMAGE_TOO_LARGE`（r={}）；普通文件 60 MiB → `INVALID_FILE_SIZE`（r={}）。
- 单次请求体上限 **4 MiB**（base64 后），超过 → HTTP 413 `PAYLOAD_TOO_LARGE`，**整批失败**；因此单批上传必须远小于 4 MiB（建议 ≤ 768 KiB 原始字节）。
- `media.getUrls` 21 项 → 400 `TOO_MANY_ITEMS`（"单次 media.getUrls 最多请求 20 个媒体"）。

## 6. 朋友圈写路径（全部实测通过）

无好友状态下实测（发→看→赞→评→删，一条龙）：

| 步骤 | 请求 | 实测返回 |
|---|---|---|
| 发布 | `moments.create{body, media_ids:[], location:"", visibility:0}` | `{moment:{id:1166, author:{user_id:614,…}, body:"…", like_count:0, comment_count:0, liked:false, created_at, visibility:0}}` |
| 查看自己 | `moments.user{user_id:0, before_id:0, limit:3}` | `{moments:[…], has_more}`，自己发的可见 |
| 点赞 | `moments.like{moment_id}` | `{like_count:1, liked:true}` |
| 评论 | `moments.comment{moment_id, body}` | `{comment:{id:962, moment_id, author:{…}, body, created_at}}` |
| 删除 | `moments.delete{moment_id}` | `{ok:true}`，随后 `moments.user` 不再返回该条 |

注意：`moments.feed`（广场，`scope:""`）**是公开流**，不是"仅好友可见"；第三方客户端发布前必须明示可见范围（`visibility:0` = 公开）。

## 7. 其它实测补充

- **`kind:7`（会话设置变更）payload 实样**（由 `dialogs.setSettings` 触发，pts 56/57 连续两条）：
  ```json
  {"pts":56,"kind":7,"chat_id":1,
   "payload":{"folded":false,"mute_until":0,"muted":true,"src":"dialog_settings","updated_at":1797037403143},
   "created_at":1797037403143}
  ```
  → `src:"dialog_settings"` 表示来源；一次静音/取消静音各产生一条 pts 事件。
- `chats.openDirect{user_id:614}`（自己）→ `CANNOT_CHAT_SELF`。
- `friends.request{to_user_id:614}`（加自己）→ `PERMISSION_DENIED`。
- `chats.getInfo` 的 `official_quota` 会随发送递增（实测 used 3→4）。

## 6. 未验证项（需第二账号 / 真机官方客户端）

1. `kind:1`（私聊新消息）、`kind:3`（对方已读回执）、`kind:4`（被 @）、`kind:8`（好友/群务）的 payload 实样（`kind:7` 已验证，见 `7）。
2. 纯文本 `429 FLOOD_WAIT_<N>` 是否会出现在某些接口。
3. `ext.extra` 里客户端自定义 key 是否被官方客户端忽略（E2E 隐形通道可行性）。
4. `type=2` 图片说明文字（caption）的长度上限；语音 `type=3` 的 body/额外字段。
5. 群成员变更是否推送 `kind:8` / `members_ver` 变化事件。
6. 朋友圈的 `visibility` 其他取值（仅好友/私密）与配图 `media_ids` 组合。
