# 04 数据层

## 1. 目标与原则

- **Room 是唯一可信来源**：UI 只订阅 Room；网络只负责把数据写进 Room。
- **服务端 ID 全保留**：`chat_id`、`seq`、`message_id` 用服务端原值，不生成自增主键做业务键。
- **可丢弃 = 可重建**：媒体文件、头像、动态图片都在磁盘缓存里，删了能重下；数据库里不存二进制。
- **离线优先**：没有网络时所有读页面照常工作；写操作进 `outbox`，联网后自动重放。
- 新库名 `ocnext.db`，与旧 2.4.x 的缓存目录**完全隔离**（旧数据不迁移、不删除，见 00 ADR-007）。

## 2. 表结构

### 2.1 `users`（用户档案缓存）

| 列 | 类型 | 说明 |
|---|---|---|
| user_id | Long PK | 服务端 user_id |
| username | String | 唯一，可能含 @ |
| nickname | String | 显示名 |
| avatar_media_id | Long? | 头像媒体 id |
| bio / title / title_color / badge | String? | 资料卡 |
| reputation_score | Int | 信誉分（只读） |
| profile_ver | Int | **增量关键**：`chat.members.diff` 用 `known[{user_id,profile_ver}]` |
| updated_at_ms | Long | 本地写入时间，用于 LRU 清理（超过 30 天且非好友/群成员可清） |

索引：`username` 唯一索引（`users.find` 冲突兜底）、`profile_ver` 普通索引。

### 2.2 `chats`（会话 + 群信息）

| 列 | 类型 | 说明 |
|---|---|---|
| chat_id | Long PK | |
| type | Int | 1 私聊 / 2 群 |
| top_seq | Long | 服务端最新 seq，本地追赶目标 |
| read_seq | Long | 自己的已读位置 |
| outbox_read_seq | Long | 对方已读到哪（私聊） |
| unread / mentions | Int | 角标 |
| activity_ms | Long | 排序键 |
| last_preview | String? | 列表预览 |
| title / avatar_media_id | | 冗余快照，群改名后靠 getInfo 刷新 |
| peer_user_id | Long? | 私聊对端 |
| pinned / muted / mute_until / folded | | 会话设置（服务端为准） |
| role / group_nick | | 群内身份 |
| announcement / announcement_mode / announcement_updated_at | | 群公告（每次打开会话拉一次即可） |
| members_ver | Int | **群成员增量关键**，传给 `chat.members.diff` 的 `since_ver` |
| member_count / global_mute / join_approval / is_official | | 群元信息 |
| server_ms_at_sync | Long | 上一次 `dialogs.get` 返回的 `server_ms` |

索引：`activity_ms DESC`、`(type, pinned DESC, activity_ms DESC)`（会话列表查询）。

### 2.3 `messages`

| 列 | 类型 | 说明 |
|---|---|---|
| chat_id | Long | 复合主键之一 |
| seq | Long | 复合主键之二（本地待发用负数占位，见 2.6） |
| sender_id | Long | |
| random_id | String | 幂等键 |
| type | Int | 1..8 |
| body | String? | 文本/JSON（type 7/8 是小程序/名片 JSON） |
| media_id | Long? | |
| reply_seq | Long? | |
| edit_ver | Int | **upsert 时不允许回退**（乱序响应保护） |
| deleted | Boolean | 软删除，保留占位（"消息已撤回"） |
| ext_json | String? | 原样存 `ext`，不解析（mentions/burn_after/file_expires_at/extra 都在里面） |
| created_at | Long | 服务端毫秒 |
| state | Int | 0 正常 / 1 发送中 / 2 发送失败 / 3 本地删除待同步 |

索引：`PRIMARY KEY(chat_id, seq)`、`(chat_id, seq DESC)` 用于向上翻页、`(sender_id)`。

**查询约定**：

- 打开会话：`SELECT * FROM messages WHERE chat_id=? ORDER BY seq DESC LIMIT 50`，然后 `PagingSource` 用 `seq < firstVisibleSeq` 继续向上。
- **禁止**用 `LIMIT/OFFSET` 翻页（seq 有缺口时会跳消息）。
- 不做 FTS 全文索引：消息搜索按 00 的能力边界属下线功能，入口保留并弹窗；若后续要做本地搜索，再单独加 FTS4 表并只索引 type=1。

### 2.4 `chat_members`

| 列 | 说明 |
|---|---|
| chat_id, user_id | 复合主键 |
| role | 1 成员 / 2 管理员 / 3 群主 |
| group_nick | 群昵称 |
| joined_at | |
| profile_ver | 冗余，便于 diff 时快速对比 |

`chat.members.diff` 的写法：把本地成员按 `known` 发（`{user_id, profile_ver}`，每批≤50），返回 `changed`/`removed`，然后**增量写**。增量完整（`members_ver` 追平）前**不要**发 `known` 空数组（会被当成"不知道任何成员"返回全量，浪费额度）。

### 2.5 `moments`、`moment_comments`

- `moments`：`id PK`、`author_id`、`body`、`media_ids_json`、`miniapp_json?`、`location_json?`、`visibility`、`like_count`、`comment_count`、`liked`、`created_at`。
- `moment_comments`：`(moment_id, id)` 复合主键、`author_id`、`body`、`created_at`。
- 动态**不做本地分页**：`moments.feed` 按 cursor 拉，写库后 UI 直接读库；因为动态量小，一次最多保留 200 条/人（清理策略：按 `created_at` 删最老，别人的动态不删——只删已删除的）。
- 点赞/评论先本地乐观更新，失败回滚并提示。

### 2.6 `outbox`（发件箱）

| 列 | 说明 |
|---|---|
| id | 本地自增 PK |
| kind | send / edit / delete / read / friend_respond / chat_join ... |
| chat_id / seq_or_null | 目标 |
| payload_json | 方法名 + 参数快照 |
| random_id | 发送类必填，**重试复用** |
| state | pending / sending / sent / failed_permanent |
| attempts / next_retry_at_ms | 退避 |
| created_at_ms | 顺序保证 |

**本地待发消息的表示**：先插入 `messages` 行，`seq = -id`（负数，保证不与服务端正序冲突），`state=1`；收到服务端回执（`messages.send` 返回 `seq`）后在一个事务里删负数行、插入真实 seq 行、删 outbox 行。

**顺序**：outbox 单协程串行处理；同一 `chat_id` 的 send 必须严格按 `id` 顺序（后一条依赖前一条的可见性）。

### 2.7 `events`（本地通知流）与 `kv_meta`

- `events`：`id`、`kind`、`payload_json`、`created_at`、`read`。用于"好友申请/群邀请"角标与事件页；`sync` 的 kind=8 写这里。
- `kv_meta`：`pts`、`server_ms`、`last_bootstrap`、`last_update_check`、`db_schema_version`、`migration_done` 等单值。

### 2.8 `media`（媒体索引，见 05）

`media_id PK`、`chat_id`、`kind`（orig/thumb）、`sha256`、`size`、`mime`、`local_path`、`state`（none/queued/downloading/ready/failed）、`expires_at`、`last_access_ms`、`ref_count`（引用它的消息数，用于 LRU）。

## 3. DAO 契约（写操作的唯一入口）

```kotlin
@Dao interface MessageDao {
    @Query("SELECT * FROM messages WHERE chat_id=:chatId ORDER BY seq DESC LIMIT :limit")
    fun latest(chatId: Long, limit: Int = 50): PagingSource<Int, MessageEntity>

    @Query("SELECT * FROM messages WHERE chat_id=:chatId AND seq < :beforeSeq ORDER BY seq DESC LIMIT :limit")
    fun before(chatId: Long, beforeSeq: Long, limit: Int): PagingSource<Int, MessageEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIgnore(rows: List<MessageEntity>)
    @Query("UPDATE messages SET body=:body, edit_ver=:ver WHERE chat_id=:c AND seq=:s AND edit_ver < :ver")
    suspend fun applyEdit(c: Long, s: Long, body: String?, ver: Int)
}
```

**upsert 规则（必须照抄，否则会出现"消息顺序错乱/edit 被旧版本覆盖"）**：

1. `INSERT ... ON CONFLICT(chat_id, seq) DO UPDATE` 时，`edit_ver` **只在** `excluded.edit_ver > messages.edit_ver` 时更新 body，其余列（deleted/media_id/reply_seq）无条件以新值为准。
2. `deleted=1` 是终态，不允许被 `deleted=0` 覆盖。
3. 负数 seq 的待发消息在收到真实 seq 后**删除再插入**，不要原地改主键（Room 不支持改主键）。

## 4. 发件箱状态机

```
用户点发送
  → 校验（非空、媒体已上传完、不在禁言）
  → 事务：插入 messages(seq=-id, state=SENDING) + 插入 outbox(pending)
  → UI 立即显示（灰勾）
Worker（唯一串行协程）
  → 取最早 pending，state=SENDING
  → messages.send(random_id 固定, ...)
      ├─ ok → 事务：删负数行 + 插入真实行(edit_ver=1) + 删 outbox
      ├─ FloodWait(n) → 保持 pending，全局暂停 n 秒
      ├─ 网络错误 → attempts++，next_retry_at 指数退避（2/4/8/30s），state 回 pending
      ├─ INVALID_PARAMS/TOO_LONG → failed_permanent，UI 显示"发送失败，点击重试"
      └─ UNAUTHORIZED → 停 Worker，跳登录
用户长按 → 重发（重置 attempts）或删除（本地删 + outbox 删）
```

**必须复用同一个 `random_id`**：网络超时后服务端可能已经写入，重试时新 random_id 会产生重复消息。这是幂等的唯一依靠。

## 5. 数据一致性与清理

| 场景 | 处理 |
|---|---|
| `dialogs.get` 返回的 `top_seq` 大于本地最大 seq | 触发该会话 `pullAfter`（见 03 §5） |
| `dialogs.get` 返回的 `unread` 与本地事件计数不一致 | **以服务端为准**覆盖 |
| 收到 `deleted=true` | 软删除保留行（气泡占位），媒体引用减一 |
| 收到 `ext` 里 `recalled_by` | 同上 |
| 群成员被移除（`chat.members.diff` removed） | 从 `chat_members` 删，消息不删（历史可读） |
| 本地被踢出群（事件 kind 5/6） | `chats` 行标 `left=true`，消息保留只读；发送入口禁用并提示 |
| DB 体积 > 200 MB | 提示用户清理；清理顺序：非好友私聊 > 30 天的消息（保留最近 200 条/会话）→ 媒体缓存 LRU |
| 切换账号 | 因为库名不同（`ocnext_<user_id>`）**不需要清库**；若共用，必须清 —— 建议**每账号一个库文件**，避免漏清导致串号 |

**切换账号的强烈建议**：`ocnext_<user_id>.db` + `prefs_<user_id>`。2.4.x 的教训是"换号不清缓存导致看到别人数据"，这里用物理隔离根治。

## 6. 迁移策略

- `version = 1`；只用 `Migration`（禁止 `fallbackToDestructiveMigration`，会静默清空历史）。
- 加列用 `ALTER TABLE ... DEFAULT`（Room 支持）；改表用"建新表 → 拷数据 → 删旧表 → 改名"四步迁移，迁移必须写测试（`MigrationTestHelper`），用真实旧 schema JSON 做输入。
- `room.schemaLocation` 输出到 `app/schemas/`，schema JSON 必须进 git（评审时能看 diff）。

## 7. 读取性能

- 会话列表：一条 `SELECT ... ORDER BY pinned DESC, activity_ms DESC`，**不要**在 DAO 里 join 用户表（头像/昵称已冗余进 `chats`）。
- 消息气泡渲染的用户信息（昵称/头像）从 `users` 表批量预取（当前页 sender_id 去重后一次查）。
- 所有 DAO 查询 `Flow` 只在 **ViewModel 层** `stateIn`，禁止在 Composable 里 `collectAsState` 直接收 DAO Flow（2.4.x 有 16 处）。
- 列表用 `LazyColumn` + `key = seq`；**禁止**对消息列表做 `items(list)` 全量重组。

## 8. 测试

1. upsert 幂等：同一批消息插两次，行数不变、edit_ver 不回退。
2. 负数 seq → 真实 seq 的事务替换（并发读不出现重复行）。
3. outbox 重试：模拟超时后重试，服务端只收到一次（用 fake server 断言 random_id 相同）。
4. 迁移：v1 → 逐版本 → 最新，数据不丢。
5. 每账号库隔离：两个 user_id 交替登录，各自数据互不可见。

---

## 9. 线上实测校正（2026-12-12）

> 证据：`docs/profile/probe-report-2026-12-12.md` `3。

### 9.1 消息类型新增 `9 = 视频`（文档漏项，必须实现）

```json
{"seq":71999,"type":9,"media_id":10897,
 "body":"{\"text\":\"[视频] …\",\"video\":{\"media_id\":10897,\"thumb_media_id\":10896,\"duration_ms\":32067,\"width\":720,\"height\":1280,\"size\":24533232,\"file_name\":\"….mp4\",\"mime\":\"video/mp4\"}}",
 "ext":{"extra":{"duration_ms":32067}}}
```

`media_id` 是视频本体，`body.video.thumb_media_id` 是封面；Room 里给视频单独一列 `video_json` 或统一的 `payload_json`。

### 9.2 类型/字段归一化

- 消息字段是 `omitempty`：`media_id/reply_seq/edit_ver/deleted` 为 0/false 时**整个 key 缺省** → 实体全用可空 + 默认值。
- 数组字段可能是 `null`（`messages/users/members/dialogs`），DAO/映射层统一 `orEmpty()`。
- `random_id` 是 **int64 且常超过 2^53**（如 `7642896581577768000`）→ 主键/幂等键一律 `Long`，禁止转 `Double`/字符串截断。
- `PublicUser` 实际只有 `avatar_url/cover_url`（`ocmedia://pub/<id>/orig`），**没有 `avatar_media_id`**；本地缓存 key 用 URL 里的 media_id。
- `chats.getInfo` 才带 `chat.ext.title/avatar_url/announcement/is_official`，`dialogs.get` 的会话对象字段更少；两个入口都要写。

### 9.3 写路径语义

| 操作 | 实测 | 本地处理 |
|---|---|---|
| `messages.send` 幂等 | 同 `random_id` 重发返回 `deduped:true` 且 `seq` 相同 | 重试直接复用 random_id，收到 deduped 用返回 seq 校正本地行 |
| `messages.edit` | 文本可编辑（`edit_ver` 递增）；**非文本 → `PERMISSION_DENIED`** | 只对 type 1 开放编辑 |
| `messages.delete` | `deleted:true`、`body` 清空、预览变 `[已撤回]` | 本地软删 + 清 body |
| `messages.read` | **忽略 `max_seq`**，直接把 `read_seq` 抬到会话 `top_seq` 且单调不回退 | 本地 read_seq 只增；不要按传入值回写 |
| 官方频道发送 | 返回 `official_quota:{limit:30,used,remaining,day_key}` | 存本地配额，`remaining==0` 时禁用输入 |

### 9.4 正文与附加通道

- 正文字节上限 **16384 UTF-8 字节**（6000 汉字=18000 字节即被拒）→ 入队前按字节校验。
- `ext.extra` 任意客户端 JSON **原样回传**（服务端另回填图片 `w/h`、视频 `duration_ms`）→ E2E 的第二条通道，但官方客户端是否忽略未知 key 未验证。
- 引用回复存在两套机制：`reply_seq` 与 type=1 body 里的 `{"quote":{…},"text":…,"v":2}`，渲染两套都要支持。

### 9.5 朋友圈写路径实测（04 补充）

- `moments.create` → `{moment:{id, author, body, like_count, comment_count, liked, created_at, visibility}}`（返回完整对象，可直接落库）
- `moments.like` → `{like_count, liked}`（点/取消点共用，`liked` 给最终态）
- `moments.comment` → `{comment:{id, moment_id, author, body, created_at}}`
- `moments.delete` → `{ok:true}`（本地软删）
- `moments.feed` 是**公开广场**（`scope:""`），发布前必须让用户明确可见范围。
- `chats.openDirect` 对自己 → `CANNOT_CHAT_SELF`；`friends.request` 对自己 → `PERMISSION_DENIED`。
