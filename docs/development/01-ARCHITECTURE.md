# 01 目标架构

## 1. 设计原则

1. **本地优先（local-first）**：Room 是唯一数据源（Single Source of Truth）。网络只做"把服务器状态合并进 Room"，UI 只读 Room 的 `Flow`。
2. **单向数据流**：Screen → ViewModel(StateFlow<UiState>) → UseCase/Repository → Room/RPC；Screen 不持有可变业务状态。
3. **增量优先**：任何"列表/历史/成员/资料"的刷新默认是增量调用；全量刷新是显式动作（下拉刷新），并受频率限制。
4. **缓存即接口**：媒体、用户资料、群成员、会话、消息全部有稳定缓存键；重复拉取视为 bug。
5. **可测**：RPC、同步引擎、媒体缓存都在接口后面，能用假实现/虚拟时钟跑单测；不依赖真机或真服务端。
6. **失败可见**：任何降级、限流退避、媒体过期、token 失效都必须有用户可见或可观测的出口，不静默吞错（这是 2.4.x 的 P2 缺陷来源）。

## 2. 分层与依赖规则

```
┌──────────────────────────────────────────────┐
│ ui (Compose) + feature/*Screen               │  只依赖 feature VM 与 ui/component
├──────────────────────────────────────────────┤
│ feature/*ViewModel  (StateFlow<UiState>)      │  依赖 domain + repository 接口
├──────────────────────────────────────────────┤
│ domain (model + usecase)                      │  纯 Kotlin，无 Android/Room/OkHttp 依赖
├──────────────────────────────────────────────┤
│ data (Room DAO / Repository 实现 / Media)     │  依赖 core/rpc、core/model、Room
├──────────────────────────────────────────────┤
│ core (rpc / net / session / crypto / platform)│  最底层，不依赖上层
└──────────────────────────────────────────────┘
          sync (SyncEngine) ── 横切：只依赖 data + core
```

**硬规则**（PR 评审必须拦）：

- `ui/`、`feature/` **不得** import `core.rpc.*`、`okhttp3.*`、`androidx.room.*`（`data`/`domain` 的模型除外）。
- `domain/` **不得** import `android.*`（`java.time` 可以；需要 `Context` 的能力下沉到 data）。
- Composable **不得**直接启动协程做网络请求；一律 `viewModel.onEvent(...)`。
- 一个 Screen 只对应一个 ViewModel；跨 Screen 共享状态放 Repository 的 `Flow`（不要共享 ViewModel 实例，2.4.x 的 23 处 Activity 作用域 `viewModel()` 是反面教材）。

## 3. 目录结构（目标）

```
app/src/main/java/com/oldchat/material/
├─ MainActivity.kt                 // 唯一 Activity，setContent { OcNextApp() }
├─ OldChatApplication.kt           // 创建 AppContainer；进程级单例仅此一处
├─ AppContainer.kt                 // 手工依赖注入（见 §5）
├─ core/
│  ├─ rpc/
│  │  ├─ RpcClient.kt              // 信封构造/发送/结果对账/重试
│  │  ├─ RpcEnvelope.kt            // 请求/响应 DTO（@Serializable）
│  │  ├─ RpcError.kt               // 错误分类与解析（含 FLOOD_WAIT/429）
│  │  ├─ BatchBuilder.kt           // calls[] 合并（≤16，≤4MiB）
│  │  ├─ Backoff.kt                // 2s/4s/8s/30s + 抖动 + Retry-After
│  │  └─ MethodProbe.kt            // M1：白名单可用性探测（debug only）
│  ├─ net/
│  │  ├─ HttpEngine.kt             // OkHttp 配置、超时、CORS 无关
│  │  ├─ BootstrapClient.kt        // GET /bootstrap.json（公告/更新/backup_urls）
│  │  └─ EndpointResolver.kt       // base_url + backup_urls 故障切换
│  ├─ session/
│  │  ├─ SessionStore.kt           // token / me / pts 的读写（加密）
│  │  └─ SessionState.kt           // LoggedOut/LoggingIn/Ready/Blocked
│  ├─ crypto/KeystoreCipher.kt     // AndroidKeyStore AES-GCM 包裹敏感字段
│  ├─ platform/
│  │  ├─ NetworkMonitor.kt         // 断网/恢复事件
│  │  └─ AppForeground.kt          // 前后台切换（决定 poll 生命周期）
│  └─ log/Redacted.kt              // 日志脱敏（token/password/body 截断）
├─ core/model/  *.kt               // 线上 DTO（与 API 字段一一对应，禁止直接给 UI 用）
├─ domain/
│  ├─ model/  Chat.kt Message.kt User.kt Moment.kt   // 领域模型（UI 用）
│  └─ usecase/ SendMessage.kt LoadHistory.kt MarkRead.kt OpenChat.kt ...
├─ data/
│  ├─ db/  OcDatabase.kt entity/ dao/ Migration.kt   // Room
│  ├─ repo/ DialogRepository.kt MessageRepository.kt UserRepository.kt
│  │       FriendRepository.kt MomentRepository.kt MediaRepository.kt
│  ├─ outbox/ OutboxEntity.kt OutboxSender.kt        // 发件箱（幂等重发）
│  ├─ paging/ MessageWindow.kt GapDetector.kt        // seq 缺口检测
│  └─ media/ MediaCache.kt UrlBroker.kt Uploader.kt InFlight.kt
├─ sync/
│  ├─ SyncEngine.kt                // pts 长轮询主循环
│  ├─ EventDispatcher.kt           // 按 events[].kind 分派到 Repository
│  └─ PtsStore.kt                  // pts 持久化（单写者）
├─ feature/
│  ├─ auth/     LoginScreen.kt AuthViewModel.kt
│  ├─ dialogs/  DialogListScreen.kt DialogListViewModel.kt
│  ├─ chat/     ChatScreen.kt ChatViewModel.kt MessageBubble.kt Composer.kt
│  ├─ contacts/ FriendListScreen.kt FriendRequestScreen.kt ContactViewModel.kt
│  ├─ moments/ MomentsScreen.kt MomentDetailScreen.kt MomentsViewModel.kt
│  ├─ settings/ SettingsScreen.kt ProfileScreen.kt AboutScreen.kt
│  └─ deprecated/ DeprecatedEntry.kt          // 下线功能占位（只弹窗，无业务）
└─ ui/
   ├─ theme/ Color.kt Theme.kt Type.kt Shape.kt Motion.kt   // M3 Expressive
   ├─ component/ OcScaffold.kt OcTopAppBar.kt OcListItem.kt
   │           StopSupportDialog.kt EmptyState.kt ErrorState.kt
   └─ navigation/ Routes.kt OcNavHost.kt DeepLinks.kt
```

**删除清单**（随迁移逐步 delete，不保留死代码）：`core/e2e/`、`core/notify/`（保留通知展示改造版见 07）、`feature/discover/` 全部、`service/MusicPlaybackService.kt`、`core/cache/` 的 JSON 缓存与 PageCache、`feature/chat/GroupChat*.kt`（群聊并入统一 `chat/`，用 `chat_id` 区分类型）。

## 4. 关键组件职责

| 组件 | 职责 | 明确不做什么 |
|---|---|---|
| `RpcClient` | 信封、批量、id 对账、单批并发上限、错误解析、退避 | 不缓存业务数据、不写 Room |
| `SyncEngine` | 唯一 `pts` 写者；长轮询循环；事件分派 | 不直接更新 UI 状态 |
| `Repository` | 把 RPC 结果**合并**进 Room；对外暴露 `Flow`；合并冲突策略 | 不持有 Compose 状态 |
| `OutboxSender` | 本地 `pending` 消息按序发送、`random_id` 幂等、失败重试 | 不重排用户可见顺序 |
| `MediaCache` | `(media_id,kind)` → 文件；负缓存；LRU | 不关心 URL 过期（`UrlBroker` 负责换址） |
| `UrlBroker` | 批量 `media.getUrls`（≤20/批）、in-flight 去重、60s 频率约束 | 不落盘二进制 |
| `Uploader` | sha256 秒传 → init → chunk(512K~1MiB) → complete | 不决定 UI 进度展示 |

## 5. 依赖注入（不引入 Hilt）

沿用现有风格：`AppContainer` 手工构造，`OldChatApplication.container` 暴露；ViewModel 通过 `viewModelFactory` 拿依赖（`androidx.lifecycle.viewmodel.compose.viewModel(factory = ...)` 或一个 `OcViewModelFactory`）。

```kotlin
class AppContainer(context: Context) {
    val clock: Clock = SystemClock()
    val http: HttpEngine = OkHttpEngine(...)
    val session: SessionStore = SessionStore(context, KeystoreCipher())
    val rpc: RpcClient = RpcClient(http, session, Backoff(...), clock)
    val db: OcDatabase = Room.databaseBuilder(context, OcDatabase::class.java, "ocnext.db").build()
    val users = UserRepository(db.userDao(), rpc, session)
    val dialogs = DialogRepository(db.dialogDao(), rpc, users)
    val messages = MessageRepository(db.messageDao(), rpc, dialogs, users)
    val outbox = OutboxSender(db.outboxDao(), rpc, messages)
    val media = MediaRepository(MediaCache(context.filesDir), UrlBroker(rpc), Uploader(rpc, http))
    val sync: SyncEngine = SyncEngine(rpc, messages, dialogs, users, session, clock)
}
```

**为什么不用 Hilt**：依赖图小（~20 个对象）、团队规模小、避免 KSP 编译时间与版本对齐成本；等出现多模块/多 flavor 再评估。

## 6. 并发模型

- **调度器**：`Dispatchers.IO` 给 Room/网络/文件；`Dispatchers.Default` 给解析；UI 只在 `viewModelScope`。
- **生命周期**：`SyncEngine` 跑在 `applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)`；**禁止** `GlobalScope`，**禁止**在 Activity 作用域长期 collect（2.4.x `ChatViewModel.init` 每次 launch 两个 collector 是内存泄漏来源）。
- **单写者**：
  - `pts`：只有 `SyncEngine` 写；`PtsStore.update(newPts)` 内部 `Mutex` 且只接受 `newPts > oldPts`。
  - `messages`：`MessageRepository` 统一 `upsert`（`ON CONFLICT (chat_id,seq) DO UPDATE` 且 `edit_ver` 不回退）。
  - `outbox`：单协程串行消费（按 `created_at` 排序），失败指数退避，跨进程用 Room 事务放弃锁。
- **并发拉取**：同一 `(chat_id, seqRange)` 的 `getHistory` 用 `Mutex` 串行；同一资源请求（`users.get` / `media.getUrls`）用 in-flight `Map<String, Deferred<T>>` 合并。
- **前后台**：进入后台 → `SyncEngine.pause()`（等待当前 poll 返回，不取消 HTTP，避免服务器认为客户端异常）；回到前台 → `resume()` 先 `sync.getDifference` 追平再恢复 poll。
- **异常**：顶层 `CoroutineExceptionHandler` 只记日志 + 上报"同步中断"状态；单次调用失败不得杀死循环。

## 7. 错误模型与 UI 映射

```kotlin
sealed interface OcError {
    data object Offline : OcError
    data class Gateway(val err: String, val msg: String?) : OcError      // 400/403/405/413/429/502
    data class Method(val err: String, val msg: String?) : OcError       // results[].ok=false
    data class FloodWait(val seconds: Int) : OcError                     // 429 FLOOD_WAIT_N / Retry-After
    data object Unauthorized : OcError                                   // UNAUTHORIZED → 回登录页
    data class Transport(val cause: Throwable) : OcError                 // 超时/DNS/TLS
}
```

映射规则：`Unauthorized` → 清 token、停同步、跳登录；`FloodWait` → 显示"请求过于频繁，N 秒后重试"并全局退避；`Gateway(PAYLOAD_TOO_LARGE)` → 上传分片过大（应降片）；其他 → 对应操作的 Snackbar + 可重试按钮，**不做全局错误页**。

## 8. 安全基线（next 从第一天就做对）

1. **不保存密码**：新网关 token 长期有效、无 refresh，因此彻底删除 `savedPassword` / `passwordFallbackLogin`（2.4.x 的明文密码落盘问题不再有土壤）。
2. **token 加密存储**：`EncryptedSharedPreferences`（AES256_SIV/GCM）+ **迁移标记**（2.4.x 的 `SecurePrefs` 每次启动重入导致密文被当明文再加密，见审计 N1；新实现必须写 `migrated=1` 且迁移后不重复读明文库）。
3. **只允许 https**：`network_security_config` 默认 `cleartextTrafficPermitted="false"`；仅 `debug` 构建可加白名单（localhost）。不保留 2.4.x 对 `*.dpdns.org` 的 cleartext 放行。
4. **日志脱敏**：`token`、`password`、`body` 全量不落日志；HTTP 日志仅 debug 且截断 200 字符、头字段脱敏。
5. **无动态代码**：不引入 Lua/脚本引擎，不加载远程可执行内容（CIP 下线顺带消除审计 P0-5）。
6. **通知内容**：锁屏通知默认 `VISIBILITY_PRIVATE` + 可关预览（2.4.x P1 漏洞）。

## 9. 构建与依赖基线

| 项 | 现状（基线） | next 目标 |
|---|---|---|
| AGP / Gradle | 9.0.0 / 9.1.0 | 保持，wrapper 加 `distributionSha256Sum` |
| Kotlin | 2.3.10 | 保持 |
| compileSdk / targetSdk | 35 / 35 | 保持（M0 核对 AGP9 是否需要 36） |
| minSdk | 24 | 保持 |
| Compose BOM | 2026.01.01 | 保持，**单独 pin `material3`** 到 Expressive 版本 |
| Room | 已声明 2.6.0（未用） | 升到当前稳定版 + KSP |
| 网络 | Ktor 2.3.7 | **改用 OkHttp**（已有 4.12.0）+ kotlinx.serialization（新增） |
| JSON | Gson 2.10.1 | wire 层用 kotlinx.serialization；Gson 仅用于历史兼容（逐步删除） |
| 图片 | Coil 2.5.0 | 保持，但必须走自定义 `MediaModel`（§05） |
| 分页 | 无 | **不用 Paging3**：seq 缺口/本地发件箱/双向补拉自己控制更简单（见 04 §6） |
| Realm/DataStore | DataStore 1.0.0 | 设置项保留 DataStore；业务数据全部 Room |

## 10. 已知风险（架构层）

- **无服务端 push**：`sync.poll` 是 25s 挂起长轮询，App 退到后台就收不到消息。方案取舍见 03 §7（前台轮询 / 可选前台服务），必须在产品文案里写清"后台不保证实时"。
- **群聊不写 `pts`**：群新消息只能靠 `dialogs.get(since_ms)` + `top_seq` 对比发现，同步引擎必须把这条链路做成固定动作（03 §4）。
- **消息体上限未知**：`body` 长度/类型上限文档未给出。直接影响 E2E 信封与长文本。M2 先做实测脚本（08 文档 T2-8）。
- **`extra` 是否原样回传未知**：若回传可作为隐形通道；不确认前 E2E 只能走 `body`。
