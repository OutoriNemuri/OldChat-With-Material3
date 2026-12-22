# 02 RPC 协议层

> 权威文档：`https://oc.mcl0.cn/api-docs.md`（本文档只写**客户端实现约定**，字段含义以官方为准；两者冲突时以官方为准并在 PR 里修正本文）

## 1. 端点与传输约束

- 唯一端点：`POST https://oc.mcl0.cn/open/api/rpc`（`http://` 亦兼容，但客户端**只允许 https**，见 01 §8）。
- 请求头**只有** `Content-Type: application/json`。**禁止** `Authorization`、`X-*` 等自定义头（网关 CORS 只放行 Content-Type；加了会预检失败，部分反代直接 403）。
- 令牌放 JSON 顶层 `token` 字段。
- 单批 `calls` ≤ **16**；请求体 ≤ **4 MiB**；响应 ≤ **8 MiB**。
- 网关**不代理 WebSocket**；实时只能 `sync.poll`。

## 2. 信封

请求：

```json
{ "token": "<token>", "calls": [ { "id": 1, "m": "users.me", "p": {} } ] }
```

响应：

```json
{ "results": [ { "id": 1, "ok": true, "r": { } }, { "id": 2, "ok": false, "err": "UNAUTHORIZED", "msg": "登录状态已失效" } ] }
```

**实现要点**

1. `id` 由客户端递增分配，**必须**与请求一一对应；`RpcClient` 返回 `Map<Int, RpcResult>`，调用方按自己的 id 取。**禁止**依赖结果顺序。
2. 结果数量少于请求数量 = 协议异常（网关 bug/中途截断），按 `Transport` 处理并整批重试一次（幂等方法才重试，见 §6）。
3. `ok=false` 时 `err` 是**方法级错误**（HTTP 仍 200）；`msg` 可能为空（例如 `INVALID_CREDENTIALS`），UI 文案必须有本地兜底映射。
4. `token` 在 `auth.login` 时可省略或传空串；其他方法必须带。

## 3. 客户端 API 形态

```kotlin
interface RpcClient {
    suspend fun <T> call(method: String, params: JsonElement, deserializer: DeserializationStrategy<T>): RpcOutcome<T>
    suspend fun batch(vararg calls: RpcCall<*>): List<RpcOutcome<*>>   // ≤16，内部按 16 切分
    fun newInFlight(): InFlightGroup                                     // 合并同批资源请求
}

sealed interface RpcOutcome<out T> {
    data class Ok<T>(val value: T) : RpcOutcome<T>
    data class Err(val error: OcError) : RpcOutcome<Nothing>
}
```

**批量合并**（`BatchBuilder`）：同一帧（同一事件循环/同一 UI 帧）内的多个调用合并成一包。典型场景：进入会话时一次取 `messages.getHistory` + `chat.members.diff` + `users.get`。

```kotlin
val frame = batch {
    add("messages.getHistory", historyParams)
    add("chat.members.diff", diffParams)
}
frame.execute()   // 1 次 HTTP，≤3 个结果
```

**不要**把分片上传塞进同一批（Base64 膨胀 33%，极易撞 4 MiB）。

## 4. 响应解析顺序（必须严格按此顺序，否则会崩）

```
1. HTTP 状态码
   ├─ 200 → 解析 JSON body
   ├─ 429 → 先看 Content-Type：text/plain 且 body 匹配 FLOOD_WAIT_N → FloodWait(N)
   │                      否则 JSON {ok:false,err,...} → 对应错误
   │       并读 Retry-After: 60
   ├─ 400/403/405/413/502 → 解析 JSON {ok:false,err,msg} → Gateway(...)
   └─ 其他 5xx → Transport（可重试）
2. 解析 body
   ├─ 空 body 或非 JSON → Transport（网关异常）
   ├─ 顶层 results[] → 逐条映射
   └─ 顶层 {ok:false} → Gateway
```

**代码契约**：`HttpEngine` 返回 `RawResponse(status, contentType, retryAfter, bytes)`；`RpcClient` 是唯一做"状态码 → 错误"翻译的地方，其他层只认 `OcError`。

**主服 429 是纯文本**：形如 `FLOOD_WAIT_37`。解析规则：trim 后若以 `FLOOD_WAIT_` 开头，取后缀整数即等待秒数；否则回退 `Retry-After`。这是最容易踩的坑：先 JSON.parse 会抛异常并让退避逻辑失效，进而触发更严重限流。

### 4.1 实测校正（2026-12-12，匿名探测，无 token）

线上网关实测与文档描述有 4 处差异，**实现按实测**：

1. **参数/方法级错误也会走 HTTP 4xx**，不是"永远 200"：
   - 未授权方法 → @@403@@，body 为 @@{"results":[{"id":<调用id>,"ok":false,"err":"METHOD_NOT_ALLOWED","msg":"开放 API 不支持该方法：xxx"}]}@@
   - 批量超限 → @@400@@，@@err=BATCH_TOO_LARGE@@，@@msg="单次批量最多 16 条调用"@@，且 **@@id@@ 为 0**
   - 空 calls → @@400@@，@@err=EMPTY_CALLS@@，@@id@@ 为 0
   - 参数校验失败 → @@400@@，@@err=BAD_PARAMS@@（例：@@media.getUrls 缺少有效的 items@@）
2. **一批里只要有一个非法方法，整批被拒**（只返回那一条错误，其他调用不执行）→ 客户端**不要**把"可能不存在的方法"和正常调用混批；MethodProbe 必须单条发。
3. @@UNAUTHORIZED@@ 确实返回 **HTTP 200**，且**没有 @@msg@@ 字段** → 必须有本地文案兜底（原判断正确）。
4. @@auth.login@@ 参数全空时返回 @@INVALID_CREDENTIALS@@（HTTP 200），不泄露"账号是否存在"。

因此解析顺序调整为：**先判 HTTP 状态码 → 4xx 一律解析 @@results[].err@@（当 Gateway/Method 错误）→ 200 再解析正常结果**；@@id@@ 可能为 0，反查时按 0 = "整包级错误"处理。

方法白名单实测（53 个候选，逐个单发）：

- **允许**（返回 @@UNAUTHORIZED@@ / @@BAD_PARAMS@@，即过了白名单）：@@auth.login@@、@@auth.logout@@、@@users.me@@、@@users.get@@、@@users.find@@、@@users.profile@@、@@friends.list@@、@@friends.requests@@、@@friends.request@@、@@friends.respond@@、@@friends.remark@@、@@dialogs.get@@、@@dialogs.setSettings@@、@@chats.openDirect@@、@@chats.getInfo@@、@@chats.createGroup@@、@@chats.join@@、@@chats.leave@@、@@chat.members.diff@@、@@chat.onlineCount@@、@@messages.getHistory@@、@@messages.send@@、@@messages.read@@、@@messages.edit@@、@@messages.delete@@、@@media.check@@、@@media.getUrls@@、@@media.uploadInit@@、@@media.uploadChunk@@、@@media.uploadComplete@@、@@sync.getState@@、@@sync.getDifference@@、@@sync.poll@@、@@moments.feed@@、@@moments.user@@、@@moments.create@@、@@moments.like@@、@@moments.comment@@、@@moments.delete@@ —— 共 **39 个**，与官方文档一致。
- **拒绝**（403 @@METHOD_NOT_ALLOWED@@）：@@auth.refresh@@、@@auth.register@@、@@auth.resetPassword@@、@@users.update@@、@@friends.delete@@、@@chats.members@@、@@chats.kick@@、@@chats.setAnnouncement@@、@@messages.search@@、@@media.get@@、@@checkin.do@@、@@checkin.status@@、@@sticker.list@@、@@music.list@@、@@discover.feed@@、@@report.submit@@、@@calls.start@@ —— 印证：注册/改资料/删好友/群管理/搜索/签到/商店/举报/通话/刷新 token 全部无开放接口，07 的处置表成立。

另：@@GET /bootstrap.json@@ 返回的 @@base_url@@ 是 @@http://39.106.204.155@@，但该 IP 的 @@/open/api/rpc@@ 返回 **404**、443 端口不可达 → **bootstrap 的 base_url 不可信**，客户端必须以 @@https://oc.mcl0.cn@@ 为主端点（bootstrap 只取公告/更新/备份列表），并在失败时回退内置域名，**不允许**降级到明文 IP。此结论要写进 01/02 实现。

## 5. 限流与退避

### 5.1 客户端本地预算（主动限流，避免被服务端罚）

| 维度 | 服务端限制 | 客户端策略 |
|---|---|---|
| 网关单 IP | 6 req/s（突发 18） | 进程级令牌桶：6/s、容量 18；超预算排队而非失败 |
| `auth.login` | 10 次/分钟/IP | 登录页失败后按钮冷却 10s，连续 3 次失败冷却 60s |
| 全量 `dialogs.get` | 6 次/分钟/token | 除首次启动外**禁止**；下拉刷新 30s 节流 |
| `moments.*` | 20 次/分钟 | 下拉刷新节流 30s；加载更多 1s 冷却 |
| `media.getUrls` | 20 次/分、80 项/分、单批 20、同键 60s 2 次 | 批量（见 05）+ 同键 60s 记账 + 负缓存 |

### 5.2 退避

```
FloodWait(n)      → 全局暂停 n 秒（同步引擎一并暂停 poll）
Network/5xx       → 2s → 4s → 8s → 30s（+ 正负 20% 抖动），成功即重置
429 CACHE_REUSE_REQUIRED → 视为编程错误：打 ERROR 日志（违反增量规范），退避 30s
UNAUTHORIZED      → 不重试，清 token 并跳登录页
```

**禁止**在 `onResume`、滚动、重组里触发网络（2.4.x 的 collector 泄漏模式）。

## 6. 重试与幂等

| 方法 | 可重试 | 幂等键 |
|---|---|---|
| `auth.login` | 否（重试=重新登录，注意 10 次/分钟） | — |
| `messages.send` | **是**（网络超时后必须重试） | `random_id`（必须复用同一值；服务端 `deduped:true` 表示已处理） |
| `messages.edit` / `messages.delete` / `messages.read` | 是 | `(chat_id, seq)` |
| `friends.request` / `friends.respond` | 否（重复申请会 `REQUEST_NOT_FOUND` / `ALREADY_FRIENDS`，需先查状态） | — |
| `media.uploadChunk` | 是（用返回的 `next_offset` 续传） | `(upload_id, offset)` |
| 所有读方法 | 是 | — |

**超时**：普通 RPC `callTimeout` 15s；上传 60s/片；`sync.poll` **必须**单独设置 35s（覆盖 25s 挂起 + 网络余量），不能被全局超时掐断。

## 7. 会话与令牌

```
登录：auth.login(username, password, model, os_version, client_version)
  → { token, device_id, user, pts, ... } → SessionStore.save(token, me, pts) → SyncEngine.start()
请求：token 注入顶层；UNAUTHORIZED → SessionStore.clear() → SessionState.LoggedOut
登出：auth.logout → 无论成功失败都清本地（token 已失效也应能退出）
```

- **无 refresh、无握手**：token 长期有效；不需要（也不应该）保存密码。
- `device_id` 是服务端发的整数，**不是** Android `ANDROID_ID`。2.4.x 新增的 `DeviceInfo` 采集 `ANDROID_ID` 并上报，next **删除**（隐私回退，见审计 N4）。
- 登录请求的客户端标识只用：`model`（`Build.MODEL`）、`os_version`（`Build.VERSION.RELEASE`）、`client_version`（`BuildConfig.VERSION_NAME`），全部可选。**不传设备唯一标识**。

## 8. 服务发现 `bootstrap.json`

`GET https://oc.mcl0.cn/bootstrap.json`（公开只读）：

- `base_url` / `backup_urls[]`：网关地址候选。启动时拉一次（失败用内置默认 `https://oc.mcl0.cn`），成功后缓存 24h；只有连接失败才切 `backup_urls`，切换要记日志并在设置页显示当前节点。
- `announcement`：`{id,title,body,force,url}`；`force=true` 为不可关闭公告。展示后按 `id` 记本地 kv，同一 id 不再重复弹。
- `update` / `dev_update`：`{version_code,version_name,changelog,apk_url,apk_size,sha256,force}`。
  - 只**提示**，不静默下载；下载后必须校验 `sha256`。
  - 渠道：debug 构建看 `dev_update`，release 看 `update`。
- `server_keys`：官方客户端 Noise 握手用，第三方无关，忽略。

**失败策略**：bootstrap 失败不阻塞登录（用内置端点），但设置页显示"引导信息获取失败"。

## 9. 第三方客户端商店更新检查（可选，M9）

`GET https://oc.mcl0.cn/clients/api/update?slug={slug}&current_code={versionCode}`（公开、无需 token）。

- 用于**已上架**客户端自检更新；返回 `has_update`、`latest.download_url`、`latest.sha256`。
- `slug` 需在官网提交审核后才有；未上架前不接这条链，只用 `bootstrap.json` 的 `update`。
- 404 `NOT_FOUND`（未过审）静默降级为"检查失败"，不弹错误。

## 10. 可观测性

- 每个 RPC 一条结构化日志：`method, batch_size, ms, status, err_code, bytes`（**不含** token/body 原文）。
- 计数器（内存即可，开发者页展示）：总请求数、429 次数、`FloodWait` 累计秒、媒体命中率、poll 空转次数。
- `CACHE_REUSE_REQUIRED` 视为 P1 开发缺陷：日志必须带触发的 `method` 与参数键，便于定位"谁在重复拉"。

## 11. 单元测试入口

- 信封序列化/反序列化（含 `results[]` 顺序打乱、缺项、`ok=false` 无 `msg`）。
- 状态码矩阵：200/400/403/413/429(JSON)/429(text FLOOD_WAIT)/502/超时/空 body。
- 批量切分：17 个调用 → 2 批（16+1），id 不冲突。
- 令牌桶：6/s 容量 18 的排队行为（虚拟时钟）。

---

## 12. 线上实测校正（2026-12-12）

> 完整证据见 `docs/profile/probe-report-2026-12-12.md`。以下为必须落进实现的硬结论。

### 12.1 错误分层：HTTP 状态码决定「整批」还是「单条」

| 层 | 触发 | HTTP | 语义 |
|---|---|---|---|
| 信封级 | 批 >16 条、`calls: []`、方法不在白名单、**信封参数校验失败**（如 `media.getUrls` 的 `items: []`）、请求体 > 4 MiB | 400 / 403 / 413 | **整批中止，其余调用不执行**，只回一条且 `id=0`（校验类）或 `id=<该调用>` |
| 方法级 | `NOT_MEMBER` / `MESSAGE_TOO_LONG` / `CARD_INVALID` / `IMAGE_TOO_LARGE` / `INVALID_FILE_SIZE` / `PERMISSION_DENIED` / 名片带 `reply_seq` | **200** | 该条 `ok:false`，`r` 为 `{}`，**无 `msg`**（本地文案兜底），其余正常 |

实现要求：
1. `RpcClient` 先判 HTTP 状态码：4xx 一律当**整包级失败**，不逐条解释。
2. **禁止把关键读和参数可能非法的高危写放进同一批**（一个信封级 400 会让读也丢）。
3. 未知参数被服务端静默忽略，不要靠"报错发现拼错"，参数名必须由集成测试覆盖。
4. 429 是 **JSON + `err==CACHE_REUSE_REQUIRED` + `Retry-After` 头**（实测全量 `dialogs.get` 第 7 次/8 秒、同媒体 60 秒内第二次）；文档描述过的纯文本 `FLOOD_WAIT_<N>` 未复现，但两种都要解析。

### 12.2 批量与体积硬上限（实测）

- 单批 ≤ **16** 条（17 → 400 `BATCH_TOO_LARGE`）。
- 请求体 ≤ **4 MiB**（超过 → 413 `PAYLOAD_TOO_LARGE`，整批失败）→ 上传分片按原始字节 ≤ 768 KiB 设计，且一片一请求。
- `media.getUrls` 单批 ≤ **20** 项（21 → 400 `TOO_MANY_ITEMS`）。

### 12.3 解析容错清单

- 数组字段可能是 `null` 或缺省（`messages/users/members/dialogs`），`events` 也可能缺省。
- 方法级错误 `r` 是 `{}` 而不是缺省；**不能靠 `r == null` 判错**，一律先看 `ok`。
- 错误 `msg` 可能不存在 → UI 文案必须有本地映射表。
