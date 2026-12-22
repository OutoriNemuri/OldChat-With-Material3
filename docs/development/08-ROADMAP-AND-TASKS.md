# 08 里程碑与任务清单

## 1. 排序原则

1. **先打通链路，再做好看**：RPC → 同步 → 数据 → 媒体 之后才动 UI。
2. **删代码优先于加代码**：M2 就删掉 discover/e2e/CIP/音乐播放器，让后续编译与覆盖率数据干净。
3. **每个里程碑可独立发内测包**（不自洽的不算完成）。
4. 每个任务必须写明**可验收的产出**，不写"优化/完善"这种词。

## 2. 里程碑总览

| 里程碑 | 内容 | 产出 | 预计 |
|---|---|---|---|
| M0 | 工程基线（不动业务） | 可编译、可跑 instrumented 测试的空壳 | 2–3 天 |
| M1 | RPC 底座 + 协议探测 | 能登录、能发一条消息、MethodProbe 报告 | 1 周 |
| M2 | 大删除 + 下线弹窗 | 代码量 -30%，所有旧入口弹同一对话框 | 3–4 天 |
| M3 | 数据层 + 同步引擎 | 冷启动拉会话与历史、增量 poll 落库 | 1.5 周 |
| M4 | 聊天主链路 | 收发文本/图片/文件、已读、编辑删除、引用 | 1.5 周 |
| M5 | 会话/联系人/动态 | 会话列表、好友申请、动态流 | 1 周 |
| M6 | 媒体管线 | 缩略图优先、零重复拉取、断点续传 | 1 周 |
| M7 | UI 重做（M3 Expressive） | 全屏视觉与动效替换完成 | 1.5–2 周 |
| M8 | E2E 兼容层（可选/默认关） | 正文信封 kex/msg，安全码校验 | 1 周 |
| M9 | 打磨与发布 | 性能、可访问性、包体、商店材料 | 1 周 |

关键路径：M0 → M1 → M3 → M4 → M7 → M9。M2 可与 M1 并行（不同目录）。M5/M6 在 M3 之后并行。M8 可最后做，**不阻塞发布**。

## 3. 任务清单

### M0 工程基线（2–3 天）

| ID | 任务 | 验收 |
|---|---|---|
| M0-1 | 分支 `next` 上重建 Gradle 配置：AGP/Gradle/Kotlin 对齐（见 01 §9），开启 `configuration cache` 与 `nonTransitiveRClass` | `./gradlew assembleDebug` 绿 |
| M0-2 | 引入 `core/rpc`、`core/net`、`data/db`、`sync`、`ui/theme` 空骨架包与 `AppContainer` | 编译绿、无循环依赖 |
| M0-3 | 清掉 aapt2 强制 linux-aarch64 与字面量版本（审计 P1），CI 手装 SDK 流程保持 | 本机与 CI 均能构建 |
| M0-4 | 建立 `detekt` + `ktlint` + 自定义规则（禁裸 tween、禁 `GlobalScope`、禁 `!!`） | CI 有 lint gate |
| M0-5 | 依赖安全基线：删除明文 HTTP 依赖、pin 所有版本（versions.toml 唯一来源） | `dependencies` 无 `+` 或动态版本 |
| M0-6 | 建立 `FakeGateway`（JVM 单测用的伪网关，Ktor test engine 或 OkHttp MockWebServer） | 单测可跑 RPC |

### M1 RPC 底座 + 协议探测（1 周）

| ID | 任务 | 验收 |
|---|---|---|
| M1-1 | `HttpEngine`（OkHttp，超时/代理/重试策略分离）+ `RawResponse` | 状态码矩阵单测全绿 |
| M1-2 | `RpcClient`：信封编解码、id 对账、批量切分 ≤16、结果不足=Transport | 单测覆盖 200/400/403/413/429(JSON)/429(text)/502/超时/空 body |
| M1-3 | 错误翻译层：`OcError` sealed + `FLOOD_WAIT_N` 纯文本解析 + `Retry-After` | 单测：文本 429 不抛 JSON 异常 |
| M1-4 | 令牌桶限流（6/s 容量 18）+ 退避（2/4/8/30 抖动）+ FloodWait 全局暂停 | 虚拟时钟单测 |
| M1-5 | `SessionStore`（加密存储 + 迁移标记）+ 登录/登出用例 | 杀进程后 token 仍有效，且**不重复迁移**（审计 N1 教训） |
| M1-6 | `BootstrapClient`：`/bootstrap.json` 拉取、缓存 24h、节点切换、公告与更新信息 | 断网时用内置端点，不阻塞登录 |
| M1-7 | **`MethodProbe`**：发 39 个方法的最小参数请求，落 JSON 报告（@field_type/@error_code/@present） | 产出 `docs/profile/method-probe.json`；不确定项全部实测 |
| M1-8 | 实测未知项：`body` 长度上限、`extra` 是否原样回传、`type=1` 富文本格式、限制值确认 | 结论写入 02/03 的"待实测"章节 |
| M1-9 | 最小可用链路：登录 → `users.me` → `dialogs.get` → 发一条文本 | 真机跑通，日志脱敏 |

### M2 大删除 + 下线弹窗（3–4 天，可与 M1 并行）

| ID | 任务 | 验收 |
|---|---|---|
| M2-1 | 删除 `feature/discover` 整包与相关 VM/仓库/资源 | 编译绿、包体下降 |
| M2-2 | 删除 `core/e2e` 与加密通话页面、`MusicPlaybackService` | 同上；Manifest 清理 |
| M2-3 | 删除 `LuaMiniAppEngine` / CIP 相关 | 同上；权限清理 |
| M2-4 | 删除 `core/cache` JSON 缓存与旧 `core/network`/`core/auth`/`core/media` | 只保留待重写的占位 |
| M2-5 | `DeprecatedFeatures` + `DeprecatedFeatureDialog` 唯一实现，接入全部入口（每项 id 见 07） | 逐入口点击 = 同一弹窗（人工清单 22 项） |
| M2-6 | 入口置灰 + "已停止支持"标签 + 字符串全部入 `strings.xml` | 无硬编码中文（detekt 规则） |

### M3 数据层 + 同步引擎（1.5 周）

| ID | 任务 | 验收 |
|---|---|---|
| M3-1 | Room schema v1（04 全部表）+ DAO + 迁移测试骨架 | `MigrationTestHelper` 绿 |
| M3-2 | 每账号库隔离（`ocnext_<uid>.db`）与启动选择逻辑 | 两个账号交替登录互不可见 |
| M3-3 | `PtsStore`（单写者 + 事务内更新） | 并发测试：只增不退 |
| M3-4 | `EventDispatcher`（kind 1..8） | 每条 kind 的单测 + 重放幂等 |
| M3-5 | `SyncEngine.run()`（poll 25s/35s 超时、too_long 对齐） | 断网/恢复/杀进程矩阵测试 |
| M3-6 | `chaseGroups()`（`dialogs.get(since_ms)` + top_seq 追赶 + `server_ms` 回写） | 群消息在 5s 内出现（模拟） |
| M3-7 | 消息补拉（after/before/around + `known`） | 缺口场景回放测试 |
| M3-8 | 前后台生命周期（`getDifference`） | 后台 10 分钟回前台，无丢消息、无重复 |

### M4 聊天主链路（1.5 周）

| ID | 任务 | 验收 |
|---|---|---|
| M4-1 | `ChatViewModel` + `ChatRepository`（读 Room、发 outbox） | 乐观插入 ≤100ms 出现 |
| M4-2 | `outbox` Worker：random_id 复用、退避、失败态 | 服务端只收到一次（FakeGateway 断言） |
| M4-3 | 文本/图片/语音/文件/系统/名片/小程序卡七类气泡渲染 | 每类有截图 |
| M4-4 | 已读上报（节流 1s）+ 对方已读回执展示 | 回执点亮顺序正确 |
| M4-5 | 编辑/删除/引用（`edit_ver` 不回退） | 乱序响应不覆盖新版本 |
| M4-6 | `@ 提及 + 群成员选择（`chat.members.diff` 增量） | members_ver 追平后才显示完整成员 |
| M4-7 | 群聊合并进 ChatScreen（删 `GroupChatScreen` 与 `GroupChatViewModel` 的 60% 重复） | 私聊/群聊同一套测试 |

### M5 会话/联系人/动态（1 周）

| ID | 任务 | 验收 |
|---|---|---|
| M5-1 | 会话列表（置顶/未读/@/静音/折叠 + 搜索本地名） | 500 会话滚动 60fps |
| M5-2 | 会话设置（`dialogs.setSettings`：pin/mute/fold） | 服务端为准乐观更新 |
| M5-3 | 好友列表/申请/同意拒绝/备注（`friends.*`） | 申请进入 `events` 表并可清角标 |
| M5-4 | 用户资料页（`users.profile`，含 profile_ver 缓存） | 资料更新后 diff 刷新 |
| M5-5 | 动态流（`moments.feed`/user/create/like/comment/delete`） | 发布含图动态走 M6 上传 |
| M5-6 | 通知（`VISIBILITY_PRIVATE`、渠道分组、点击直达会话） | 锁屏不露明文 |

### M6 媒体管线（1 周）

| ID | 任务 | 验收 |
|---|---|---|
| M6-1 | `parseRef` + `MediaRef` 解析 | 用例表全绿 |
| M6-2 | `getUrls` 批量/缓存/负缓存/限流记账 | 25 个 ref 只发 2 批；重复进入会话不再请求 |
| M6-3 | 下载队列 + 原子落盘 + 配额 LRU | 1GiB 上限下自动淘汰；不删引用中文件 |
| M6-4 | Coil `MediaModel` Fetcher | 签名 url 不直接给 Coil |
| M6-5 | 上传：check/init/chunk(512KiB)/complete + 断点续传 | 中断后从 next_offset 续传 |
| M6-6 | 图片压缩（长边 2048、≤5MiB、EXIF 旋转） | 20MB 原图压缩后成功上传 |
| M6-7 | 语音录制播放（ExoPlayer 单实例，切页释放） | 无泄漏（LeakCanary 验证） |

### M7 UI 重做（M3 Expressive，1.5–2 周）

| ID | 任务 | 验收 |
|---|---|---|
| M7-1 | `ExpressiveApiProbe.kt` + pin material3 1.4.x | 编译绿，确认可用 API 清单 |
| M7-2 | `MaterialExpressiveTheme` + 种子色板 + 深浅/高对比 | 三色模式截图 |
| M7-3 | token：形状/排版/间距/动效（废除裸 tween） | detekt 规则通过 |
| M7-4 | 主框架：`ShortNavigationBar` + Navigation Compose 类型安全路由 | 返回栈正确、状态恢复 |
| M7-5 | 会话列表 + 会话页（@FloatingToolbar@ 长按菜单、`ButtonGroup` 输入区） | 06 §8 六条验收全过 |
| M7-6 | 登录/设置/好友/动态/空态/错误态 | 字体 1.6x 无截断 |
| M7-7 | 大屏（size class 双栏/三栏） | 折叠屏/平板截图 |
| M7-8 | 可访问性（TalkBack 语义、触点 48dp、减少动画） | Accessibility Scanner 无 P0 |

### M8 E2E 兼容层（可选，1 周，默认关闭）

| ID | 任务 | 验收 |
|---|---|---|
| M8-1 | `OCE2E1` 信封编解码（base64url、kind、版本） | 单测含畸形输入 |
| M8-2 | ML-KEM-768 + ECDH + HKDF 会话密钥（AAD=chat_id|sender_id|random_id） | 与旧实现互通测试（不要求，仅自洽） |
| M8-3 | TOFU 信任 + 30 位安全码（双方公钥派生） | 双方显示一致 |
| M8-4 | 重放防护持久化 (sender_id, random_id) LRU 5000 | 重放被拒 |
| M8-5 | UI：会话内开关、指纹变化警示、明文降级提示 | 官方客户端看乱码时无崩溃 |

### M9 打磨与发布（1 周）

| ID | 任务 | 验收 |
|---|---|---|
| M9-1 | 性能：冷启动 ≤1.5s、内存、帧率 | Macrobenchmark 报告 |
| M9-2 | 包体：R8 全开、资源收缩、`META-INF` 清理 | 体积对比表 |
| M9-3 | 隐私合规：无设备标识上报、权限最小化、隐私政策 | 自查清单 |
| M9-4 | 错误文案与网络异常兜底（离线/超时/限流/封禁） | 逐条走查 |
| M9-5 | 崩溃与日志：脱敏、`Redacted` 日志、可选上报 | 日志不含 token/正文 |
| M9-6 | 发布：签名、版本 3.0.0、README/CHANGELOG、可选商店 | APK 可覆盖安装 2.4.x |

## 4. 工作量汇总

| 阶段 | 人日（单人） |
|---|---|
| M0 | 2–3 |
| M1 | 5–6 |
| M2 | 3–4 |
| M3 | 7–8 |
| M4 | 7–8 |
| M5 | 5 |
| M6 | 5 |
| M7 | 8–10 |
| M8 | 5 |
| M9 | 4–5 |
| **合计** | **51–63 人日**（单人约 11–13 周；M8 不做则 -5） |

## 5. 任务板约定

- 任务 ID 与本文一致（`M1-7` 等），提 PR 时标题带 ID。
- 每个任务必须附**验收证据**（截图/单测名/日志片段/报告文件路径），否则不算完成。
- 阻塞项写在任务描述第一行，跨任务依赖用"blocked_by"标注（M4 依赖 M3-1..M3-5；M7 可并行但要等 M4 的页面结构定型）。
- 每周一次"协议实测"同步（M1-8 的结论会影响 M3/M6 实现，必须及时回写文档）。

---

## 附：实测后的风险与工作量修正（2026-12-12）

| 编号 | 变化 | 影响 |
|---|---|---|
| R-01 | 消息类型多出 **type=9 视频**（文档未写） | M3 消息渲染 +150~250 行；媒体层要支持视频封面/时长 |
| R-02 | **官方频道每天限发 30 条**（`official_quota`） | 需在输入框做"今日额度"提示；发消息失败码补齐 | 
| R-03 | 正文 **16 KB 字节上限** | E2E 长文需分片；普通长文本发送前按字节校验（M3） |
| R-04 | `random_id` int64 | 数据层外键/索引统一 `Long`（M2 起步就定死，越晚改越贵） |
| R-05 | 信封级 400 会**整批中止** | 批量调度器要把"参数可能非法的写"单独发包（M1） |
| R-06 | `media.getUrls` 有 `used_kind` + 预签名 30 分钟 URL | 媒体缓存 key/失效逻辑各加一小步（M5） |
| R-07 | 429 为 JSON + `Retry-After` | 退避器要读 header，M1 实现 |
| R-08 | `last_preview` 可能是密文串 | UI 不能假设可读，直接当纯文本（M3） |

工作量净增约 **+2~3 人日**，M0–M9 合计由 51–63 人日调整为 **54–66 人日**。
