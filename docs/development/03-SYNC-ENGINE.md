# 03 同步引擎

## 1. 目标

1. 收到新消息、已读回执、@提醒、群变更（**实时性 = 长轮询能力上限**）。
2. 冷启动/断网恢复后，用最小代价把本地状态追平服务器（**正确性**）。
3. 全程满足服务端"禁止重复拉取"的硬约束（**不被限流罚**）。
4. 任何失败都能自愈，不产生"消息永久丢失/重复/乱序"。

## 2. 状态机

```
Idle ──login/ready──▶ Polling ──pause(后台)──▶ Paused
  ▲                     │  │                      │
  │                     │  └─FloodWait(n)──▶ Backoff ──▶ Polling
  │                     └─Unauthorized──▶ LoggedOut（清 token）
  └──────────────────── reset（换账号/登出）──────┘
```

`SyncEngine` 是**进程级单例**（`AppContainer` 持有），只有它写 `pts`。

## 3. pts 的语义与铁律

- `pts` 是**个人事件水位**：`sync.poll(pts)` 返回的所有事件 `pts` 都 > 传入值，返回体里带新 `pts`。
- 只能递增；持久化在 Room `kv_meta('pts')`（或加密 prefs），**更新顺序**：先落库 → 再发下一次 poll → 再分派事件？**顺序必须是**：
  1. 收到响应；
  2. 在**一个 Room 事务**里：写入事件对应的业务数据 + 更新 `pts = r.pts`；
  3. 发出新 poll。
  这样即使进程被杀，也不会出现"pts 前进但业务数据没落库"（丢消息）或"业务落库但 pts 没前进"（重复处理，靠幂等可接受）。
- 单写者：`Mutex` 保护；`newPts <= oldPts` 直接丢弃（服务端回绕/乱序）。
- `too_long == true`：说明离线太久、事件窗口溢出，**不要**尝试逐条补事件；直接用 `dialogs.get(since_ms=本地 server_ms)` 对齐会话，再按 §5 补消息，最后 `pts = server_pts`。

## 4. 主循环（伪代码）

```kotlin
suspend fun run() {
    var backoff = 0
    while (active) {
        try {
            val state = rpc.call("sync.poll", PollParams(pts = ptsStore.pts(), timeout = 25, limit = 200))
            backoff = 0
            if (state.tooLong) {
                reconcileAll()                 // dialogs.get(since_ms) + 补消息 + pts = server_pts
            } else {
                db.withTransaction {
                    dispatcher.apply(state.events)   // 见 §6
                    ptsStore.set(state.pts)          // 同一事务
                }
                if (state.events.any { it.kind in setOf(1, 4, 5, 6) }) chaseGroups()
            }
            if (state.events.isEmpty()) chaseGroups()   // 25s 空转后顺手对齐群
        } catch (e: OcError) {
            backoff = onError(e, backoff)      // FloodWait/2s/4s/8s/30s
        }
    }
}

/** 群消息不进 pts：靠 top_seq 发现新消息 */
private suspend fun chaseGroups() {
    val since = dialogsRepo.serverMs()
    val diffs = rpc.call("dialogs.get", DialogsParams(since_ms = since, limit = 200))
    dialogsRepo.merge(diffs.dialogs)        // 落库 + 更新 server_ms
    diffs.dialogs
        .filter { it.topSeq > messagesRepo.maxSeq(it.chatId) }
        .forEach { messagesRepo.pullAfter(it.chatId, messagesRepo.maxSeq(it.chatId)) }
}
```

**注意**：`chaseGroups` 里 `dialogs.get` **必须**带 `since_ms`（否则 6 次/分钟限流 → `429 CACHE_REUSE_REQUIRED`）。合并后立刻把响应的 `server_ms` 写回本地。

## 5. 消息补拉（缺口驱动）

单个会话打开时：

```
1. 读本地 max_seq / top_seq（来自 dialogs）
2. 若 local_max < top_seq → messages.getHistory(chat_id, anchor_seq=local_max, dir="after", limit=30..100, known=本地用户版本表)
   循环直到 has_more_after=false 且 local_max == top_seq
3. 若本地最早 seq > 1 且用户上滑 → dir="before", anchor_seq=最早 seq
4. 若用户点"跳转到引用/定位" → dir="around"
5. 每次写入都 upsert (chat_id, seq)；known 里补上本次返回的 user.profile_ver
```

**并发**：同 `(chat_id, "after")` 用 `Mutex`；不同 `chat_id` 可并行（受全局令牌桶约束）。

**乐观插入**：本地发送的消息先以 `pending` 状态插入（临时 `seq = -random_id` 或用独立序列表），服务端返回 `seq` 后再"替换"本地行并保持位置。详见 04 §4 发件箱。

## 6. 事件分派表（`events[].kind`）

| kind | payload | 处理 |
|---|---|---|
| 1 | 完整 `Message` | `messages.upsert`；更新 `dialogs.top_seq/unread/last_preview`；若该会话在前台且可见 → `messages.read(max_seq)`（节流 1s）；否则发通知 |
| 2 | `{read_seq}` | 更新本地"自己的已读位置"，清未读计数 |
| 3 | `{outbox_read_seq}` | 更新"对方已读"，只影响自己发出的消息气泡状态 |
| 4 | `{seq,sender_id,preview}` | 群内 @我：`dialogs.mentions += 1`（若不在该会话）；通知带"有人@你" |
| 5 / 6 | `{chat_id,...}` | 加入/离开会话：`chats.getInfo` 刷新或移除本地 dialog（先移除消息缓存标记 `archived`） |
| 7 | `{muted,mute_until,folded}` | 更新本地会话设置（服务端为准，覆盖本地） |
| 8 | `{event: "friend_request"/"friend_accepted"/"group_invite"/...}` | 写本地"事件流"表（`events` 表），刷新好友申请角标；`report_result`/`penalty` 等已下线能力的通知**只记录不展示**（或统一提示"该功能已停止支持"） |

**幂等**：同一 `(kind, pts)` 重复到达（重放）不得重复计数；`unread` 计数以服务端 `dialogs.get` 的值为准，事件只做增量提示。

## 7. 生命周期（无 push 的代价与取舍）

| 状态 | 行为 |
|---|---|
| App 前台 | `sync.poll` 常驻（25s/次，收到即续） |
| 切到后台 | `pause()`：等当前 poll 返回后停止；**不取消** HTTP（避免服务端误判） |
| 回前台 | `sync.getDifference(pts)` 追平 → 恢复 poll |
| 息屏/Doze | 同后台；恢复时同上 |
| 用户开启"后台接收消息"（可选设置） | 启动前台服务，持有 `foregroundServiceType="dataSync"` 的通知 + 常驻 poll；**必须在通知里明示**，且受系统省电策略限制。默认关闭 |

**产品文案必须写清**：本客户端没有服务端推送，"后台实时性"取决于系统是否杀掉进程；杀进程后只有下次打开才补消息。

## 8. 失败恢复矩阵

| 故障 | 表现 | 恢复 |
|---|---|---|
| 断网 | `Transport` | 退避 + 监听 `NetworkMonitor`，网络可用立即重试（跳过退避） |
| 网关 502/超时 | `Transport` | 退避；连续 5 次 → 切 `backup_urls`（如有） |
| `429 CACHE_REUSE_REQUIRED` | 编程错误 | 记 ERROR，退避 30s，并在 debug 面板列出触发方法 |
| `FLOOD_WAIT_N` | 主服二级限流 | 全局停 N 秒（含 poll），重置所有 in-flight |
| `UNAUTHORIZED` | token 失效 | 清 token、停 poll、跳登录；登录后从 `sync.getState` 重新取 pts |
| pts 前进但数据缺失 | 事务边界写错 | 不允许出现；由 §3 事务顺序保证 |
| 群 `top_seq` 卡住不前进 | 服务端未写 pts | `chaseGroups` 用 `since_ms` 重试；若 `server_ms` 也不前进则退避 |

## 9. 已验证/待实测

- ✅ `sync.poll` 挂起 25s、`timeout` 被夹紧 1..25 —— 官方文档明确。
- ✅ 群聊不写 `pts`，须配合 `dialogs.get(since_ms)` —— 官方文档明确。
- > **TODO(实测)**：`pts` 是否严格单调、是否会出现 `pts` 跳变（`too_long` 之外的跳号）；用登录后连续 200 次 poll 的脚本记录。
- > **TODO(实测)**：`sync.getDifference` 一次最多 200 条时，`has_more` 是否可靠指示继续拉（文档只说 `limit` 上限 200）。

---

## 9. 线上实测校正（2026-12-12）

> 证据：`docs/profile/probe-report-2026-12-12.md` `4。

1. **空 poll 返回极小对象**：`{"pts":47,"server_pts":47}`，没有 `too_long` / `events` key → 解析必须容忍缺省。
2. **挂起时间 ≈ timeout + 1.0~1.3 s**（timeout=3 实测 4.27 s）→ 前端「连接中」阈值按 `timeout + 3 s` 设计，避免误报。
3. **pts 超前（本地 pts > server_pts）也返回 `too_long:true`**，且 `r.pts` 直接给服务端值 → 与"离线太久"共用同一恢复路径：重置 `pts=server_pts` 后重新 `getDifference` / `dialogs.get` 对齐。
4. `sync.getDifference` 返回里**没有 `has_more` / `too_long`**（实测 47 条事件也未出现）→ 不能依赖 `has_more` 判断是否还有；以 `r.pts == server_pts` 作为追平条件。
5. **群消息不推进 pts**（自建群连发 19 条 pts 不动）、**建群产生 `kind:5`**、**自己的已读产生 `kind:2`** → 群聊仍必须靠 `dialogs.get(since_ms)` + `getHistory(after)`。
6. `kind:5` payload 实测为 `{"chat_id":2205,"title":"OCN probe sandbox"}`（含 title，可直接建本地会话壳）。

7. **`kind:7`（会话设置）payload 实样已验证**：`{"folded":false,"mute_until":0,"muted":true,"src":"dialog_settings","updated_at":1797037403143}` —— 一次静音/取消静音各产生一条 pts 事件，本地直接覆盖该会话 settings 即可。
