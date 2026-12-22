# OldChat Md.Next 开发文档 · 00 总览

> 版本：文档集 v1.0（2026-12-12）　分支：`next`　基线提交：`f57d151`
> 应用标识：`OldChat Md.Next` / `OldChat Material Next`　versionCode 4000 / versionName 3.0.0
> 目标服务端：旧聊 Next 开放网关 `POST https://oc.mcl0.cn/open/api/rpc`

## 1. 这套文档是什么

`next` 分支不是"在 2.4.x 上打补丁"，而是**换协议栈重做客户端数据层**。本目录是这次重写的唯一权威说明：为什么这么改、改成什么样、按什么顺序改、怎么验收。

| 文档 | 内容 | 主要读者 |
|---|---|---|
| [00-OVERVIEW.md](00-OVERVIEW.md) | 产品定位、决策记录（ADR）、能力边界、支持矩阵 | 所有人 |
| [01-ARCHITECTURE.md](01-ARCHITECTURE.md) | 分层、模块边界、目录结构、依赖注入、并发模型 | 客户端开发 |
| [02-RPC-PROTOCOL.md](02-RPC-PROTOCOL.md) | 网关信封、批量调用、错误模型、限流退避、token、bootstrap | 客户端开发 |
| [03-SYNC-ENGINE.md](03-SYNC-ENGINE.md) | `pts` 长轮询、增量追平、生命周期、失败恢复 | 客户端开发 |
| [04-DATA-LAYER.md](04-DATA-LAYER.md) | Room 表结构、DAO 契约、发件箱、迁移、账号隔离 | 客户端开发 |
| [05-MEDIA-PIPELINE.md](05-MEDIA-PIPELINE.md) | `ocmedia://`、媒体缓存键、批量取址、秒传与分片上传 | 客户端开发 |
| [06-UI-MD3-EXPRESSIVE.md](06-UI-MD3-EXPRESSIVE.md) | Material 3 Expressive 主题、动效、组件、页面改造清单 | UI 开发 |
| [07-DEPRECATED-FEATURES.md](07-DEPRECATED-FEATURES.md) | 下线功能清单、"入口保留 + 统一停止支持弹窗"规范 | 所有人 |
| [08-ROADMAP-AND-TASKS.md](08-ROADMAP-AND-TASKS.md) | M0–M9 里程碑、任务 ID、验收标准 | 所有人 |
| [09-TESTING-QA.md](09-TESTING-QA.md) | 测试策略、Mock 网关、官方 6 项自检、性能预算 | 测试/实现 |
| [10-E2E-COMPAT-LAYER.md](10-E2E-COMPAT-LAYER.md) | 正文内 E2E 信封兼容层（实验性，M8） | 协议/安全 |

设计草稿（历史）：[../design/next-e2e-and-dualstack.md](../design/next-e2e-and-dualstack.md)。

## 2. 一句话定位

**OldChat Md.Next = 只对接官方"旧聊 Next"开放网关的第三方 Android 客户端**：本地优先（local-first）读写、增量同步、全量媒体缓存复用，UI 升级到 Material 3 Expressive；旧协议（`/v1`）与旧服务端**完全不再支持**，对应功能入口保留但点击后统一弹出"停止支持"对话框。

## 3. 决策记录（ADR）

编号固定，后续变更只追加不重写；推翻旧决策时新增一条并标注 `Supersedes`。

### ADR-001 不保留 `/v1` 旧协议栈（Supersedes: 无）

- **状态**：已采纳（用户决定，2026-12-12）
- **背景**：旧服务端 `oc.mcl0.dpdns.org` / `60.205.94.101` 已停用；旧协议是逆向产物，无契约、无 `seq`/`pts`/`media_id`、双 token + 自定义握手；新网关是单一 `POST /open/api/rpc` + 31 方法白名单。
- **决策**：`next` 只实现新网关；不写协议适配层、不做 product flavor 双栈。
- **理由**：双栈迫使功能取交集、净增 3~4k 行、维护成本 +40%~60%、测试矩阵 ×2，而旧服务端已无用户。
- **影响**：`core/network`、`core/auth`、`core/media`、`core/cache` 全部重写；`main` 分支冻结为 2.4.x 存档。

### ADR-002 下线功能"删内容、留入口、统一弹窗"

- **状态**：已采纳（用户决定，2026-12-12）
- **决策**：官方网关不提供的能力，**不删除 UI 入口**；点击后弹出**同一个**"停止支持"对话框（组件只有一个，文案统一，不做功能定制跳转）。
- **理由**：保留信息架构与肌肉记忆，避免"页面突然消失"的困惑；也避免为每个下线项单独设计空态。
- **影响**：所有下线项必须走 `StopSupportDialog`，禁止各自实现空页面或 Toast。清单见 [07-DEPRECATED-FEATURES.md](07-DEPRECATED-FEATURES.md)。

### ADR-003 UI 升级到 Material 3 Expressive

- **状态**：已采纳（用户决定，2026-12-12）
- **决策**：以 Material 3 Expressive 为设计语言重建主题层（`ui/theme`）与通用组件层（`ui/component`），页面按 M7 逐个迁移；不保留旧的组件私有样式。
- **影响**：需要显式 pin `androidx.compose.material3` 到支持 Expressive 的版本（BOM 解析后核对，见 06 文档 §1.2），并重写动效规格。

### ADR-004 本地优先，Room 是唯一数据源

- **状态**：已采纳
- **决策**：UI 只订阅 Room（`Flow`），网络响应**先落库**再由 UI 观察；禁止把网络 JSON 直接喂给 Composable。发消息先写本地 `pending` 行再入队。
- **理由**：官方规范把"本地持久化 + 增量参数"列为硬性验收项；也是秒开、离线可读、幂等重发的前提。

### ADR-005 单 Activity + Navigation Compose（类型安全路由）

- **状态**：已采纳
- **决策**：`MainActivity` 承载唯一 `NavHost`；用 `@Serializable` 路由类，替换 `MainScreen.kt` 手写状态机（`selectedTab`/`discoverRoute`/`chatRoute`/`showNotifications`）。
- **理由**：手写栈无法表达深链、状态恢复、返回栈、多窗口；现有四套并行布尔/字符串状态已在审计中被记为缺陷（`remember` 非 `rememberSaveable`）。

### ADR-006 E2E 只作为"正文信封"兼容层，默认关闭

- **状态**：已采纳（实验性，M8 才做）
- **决策**：不在传输层做任何加密（网关明文 JSON、禁自定义头）；若要 E2E，把密文自描述信封塞进 `messages.send` 的 `body`（`OCE2E1:<kind>:<b64url>`）。默认关闭，需双方均为 Md.Next 才有效。
- **影响**：元数据零保护、官方客户端显示乱码、审核/@提醒失效——这些必须在设置页明示。详见 [10-E2E-COMPAT-LAYER.md](10-E2E-COMPAT-LAYER.md)。

### ADR-007 包名与数据迁移策略

- **状态**：已采纳
- **决策**：`applicationId` **暂时保留** `com.oldchat.material`（覆盖安装 2.4.x，避免 78 个文件的 package/import 改名与数据迁移成本）；版本号 4000 保证覆盖。数据库/偏好文件使用**新名字**（`ocnext.db`、`ocnext_prefs`），首次启动执行"旧数据只读：不迁移、不删除、不读取"策略。
- **后续**：若未来要独立分发（与 main 并存），再评估 `applicationId` 拆分 + flavor。

## 4. 服务端能力边界

网关**严格白名单**：未放行方法返回 HTTP 403 `METHOD_NOT_ALLOWED`。文档头部写"31 个方法"，正文实际出现的不同方法名约 39 个（`auth.*` 2、`users.*` 4、`friends.*` 5、`dialogs.*` 2、`chats.*` 5、`chat.*` 2、`messages.*` 5、`media.*` 5、`sync.*` 3、`moments.*` 6）。**不要相信任何一个数字**，M1 交付一个方法可用性探测脚本（见 08 文档 T1-9），以实测为准。

**明确不支持**（调用即 403，客户端不得发起）：

- 账号：注册、找回密码、修改资料（`users.updateProfile`）
- 好友：删除好友（`friends.delete`）
- 群：管理类（禁言/踢人/邀请/改公告/审批入群/设管理员）
- 消息：搜索（`messages.search`）、拆发红包、主题/表情商店、小程序商店、举报/申诉
- 实时：`/v3/ws` WebSocket（需主服 Noise NK 握手，网关不代理）

**必须实现的规范约束**（做错会直接被限流惩罚）：

1. 所有列表/历史/成员必须带增量参数（`since_ms` / `known` / `since_ver` / `anchor_seq`）。
2. 媒体以 `(media_id, kind)` 为缓存键永久复用，禁止用带签名参数的 URL 当缓存键；同一 `(media_id, kind)` 60 秒内最多请求 2 次。
3. 实时只允许 `sync.poll(timeout: 25)` 长轮询；禁止短间隔轮询 `dialogs.get`。
4. 网关单 IP 6 req/s（突发 18）、单批 ≤16 calls、请求体 ≤4 MiB、响应 ≤8 MiB。
5. 主服二级限流返回 **HTTP 429 纯文本 `FLOOD_WAIT_<N>`**（不是 JSON）——解析前必须先看状态码与 `Content-Type`。

## 5. 支持矩阵

| 功能域 | 2.4.x（main） | Md.Next（next） | 说明 |
|---|---|---|---|
| 登录/登出 | ✅ Bearer 双 token | ✅ `auth.login` 单 token | 无 refresh，token 长期有效，需加密存储 |
| 会话列表 | ✅ 分接口 | ✅ `dialogs.get`(+since_ms) | 统一 DialogItem |
| 单聊消息 | ✅ | ✅ | 新增 seq/random_id/编辑/撤回/引用 |
| 群聊消息 | ✅ | ✅ 基础收发 | 无群管理能力 |
| 已读/未读 | ⚠️ 部分错 | ✅ `messages.read` + pts 事件 2/3 | |
| 实时 | ⚠️ WS/轮询 | ✅ `sync.poll` | 无服务端 push，退到后台即停 |
| 媒体 | ⚠️ 直链候选域名 | ✅ `media_id` + 缓存 + 分片上传 | 文件 7 天过期 |
| 朋友圈 | ✅ `/moments/v2` | ✅ `moments.*` 6 方法 | 可发/赞/评/删 |
| 好友 | ✅ | ✅ 列表/申请/备注 | 不能删好友 |
| 群基础 | ✅ | ✅ 建群/加入/退出/成员差量 | 不能管理群 |
| 头像/资料 | ✅ 可改 | ✅ 只读 | 改资料需网页端 |
| 红包 | ✅ 收发 | ⚠️ 仅收/展示（type=5） | 发送下线 |
| 加密通话 | ⚠️ 自研 ML-KEM/ECDH | ⛔ 下线（M8 可选正文 E2E） | 新网关不允许额外握手 |
| 小程序/CIP | ✅ Lua 运行时 | ⛔ 下线（type=8 卡片仅展示） | 安全面也随之消除 |
| 签到/刮刮乐/乐库/表情广场/收藏/法庭/举报/新闻/OldView/AI | ✅ | ⛔ 下线（入口保留 + 统一弹窗） | 见 07 文档 |
| 通知列表 | ⚠️ 服务端接口 | ⛔ 下线（本地事件改由 pts 事件驱动） | 入口保留 |
| 服务器地址自定义 | ✅ | ⚠️ 只读展示 + 开发者选项 | 地址由 `bootstrap.json` 决定 |

## 6. 命名与术语

- **网关 / RPC**：`POST /open/api/rpc`，JSON 信封 + `calls[]`。
- **调用（call）**：信封里一个 `{id, m, p}` 项；**结果（result）**：`{id, ok, r|err}`。
- **pts**：个人事件水位线（单调递增整数），长轮询与差量追平的唯一游标。
- **seq**：会话内消息序号，作为 `(chat_id, seq)` 主键的一部分。
- **random_id**：客户端生成的幂等 ID，重试/离线重发必须复用同一个值。
- **media_id / ocmedia://**：媒体整数 ID 与内部引用串 `ocmedia://(pub|<chat_id>)/<media_id>/(orig|thumb)`。
- **进入点（entry）**：UI 上可点击的入口；下线功能的 entry 仍然存在，点击 → `StopSupportDialog`。

## 7. 文档维护约定

- 文档与代码同仓同 PR；改行为必须先改对应文档（或同 PR 内一起改）。
- 所有"待实测/未知"必须写成 `> TODO(实测)` 段落，禁止用推测语气冒充结论。
- 行号引用只写文件路径 + 符号名，不写易漂移的绝对行号（旧审计报告的行号仅作历史参考）。

> 2026-12-12 更新：已对线上网关做实测，结论写入 `docs/profile/probe-report-2026-12-12.md`，并在 02/03/04/05/08/10 各篇末尾追加「线上实测校正」章节。实测带来的硬约束（正文字节上限 16 KB、`random_id` 为 int64、type=9 视频、official_quota 每日 30 条、信封级 400 整批中止、4 MiB 请求体上限）优先于本文档其余描述。
