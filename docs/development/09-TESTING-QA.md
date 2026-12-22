# 09 测试与质量

## 1. 分层策略

| 层 | 占比 | 工具 | 跑在哪 |
|---|---|---|---|
| 单元测试（纯 JVM） | 60% | JUnit5 + kotlinx-coroutines-test + Turbine | 每次提交（CI，<3 分钟） |
| 协议契约测试 | 15% | MockWebServer + 固定 JSON 夹具 | 每次提交 |
| 集成测试（Room + 伪网关 + 同步引擎） | 15% | Robolectric / JVM + in-memory Room | 每次 PR |
| UI 测试（Compose） | 8% | compose-ui-test + Paparazzi 截图 | 每次 PR（关键屏） |
| 真机/性能 | 2% | Macrobenchmark + 手工清单 | 每个里程碑 |

**覆盖率门槛**：`core/rpc`、`sync`、`data` 行覆盖 ≥ 70%；`feature` ≥ 40%；整体不设虚高指标，但**新增代码不得降低**已有比例。

## 2. FakeGateway（核心测试资产）

一个 JVM 内的"假官方网关"：实现 39 个方法的最小状态机（内存会话、内存消息、可配置限流与错误注入）。

能力：

- **脚本化响应**：按方法+参数返回夹具 JSON（`fixtures/rpc/*.json`），可从真实抓包脱敏后复制。
- **错误注入**：某方法第 N 次调用返回 `err` / HTTP 429 文本 / 502 / 超时 / 半截 body。
- **限流模拟**：令牌桶 + `FLOOD_WAIT_N`；验证客户端退避而不炸。
- **事件流**：`sync.poll` 按预设时间线吐事件（新消息/已读/@/群变更/too_long）。
- **断言**：记录所有请求（方法、参数、random_id、批次大小），供"只发一次""复用 random_id""批量 ≤16"等断言。

**禁止**测试里直接 mock `RpcClient`（会掩盖序列化/批量/错误翻译问题）；mock 只能用在 `domain` 之上。

## 3. 必测清单

### 3.1 协议层（02）

- 信封：id 乱序/缺失/重复；结果少于请求；`ok=false` 无 `msg`。
- 429：`text/plain FLOOD_WAIT_37` 与 JSON 两种都要测；`Retry-After` 缺失。
- 批量：17 个调用 → 16+1；单批内某条失败不影响其他条。
- 超时：`sync.poll` 35s 不被全局 15s 掐断。
- 令牌桶：突发 30 个请求 → 全部排队，1 秒内最多 6 个发出。

### 3.2 同步层（03）

- 事件 kind 1..8 逐条；同批混合；重放幂等。
- `too_long`：本地 pts 落后 1 万条 → 一次 `dialogs.get` 对齐，不逐条补。
- 群 top_seq 追赶：poll 空转 3 次后 `chaseGroups` 拉到新群消息。
- 断网 10 分钟 → 恢复：无重复消息、无丢消息、pts 正确前进。
- 杀进程：在写库事务中途强杀（用测试钩子在事务前/后各杀一次），重启后状态一致。

### 3.3 数据层（04）

见 04 §8 五条。

### 3.4 媒体层（05）

见 05 §8 五条 + 上传失败重试只上一次。

### 3.5 聊天链路（04/M4）

- 乐观插入 → 回执替换：无重复行、无位置跳动。
- 连发 10 条离线 → 联网后按序送达（FakeGateway 断言顺序）。
- 编辑/删除乱序：`edit_ver` 大的先到、小的后到，最终内容正确。
- 已读节流：快速滚动 100 条只上报 ≤2 次。

## 4. UI 与视觉

- **截图测试**：Paparazzi 覆盖 6 个核心屏 × 3 主题（浅/深/动态）+ 字体 1.6x，基线图进 git；变更需人工 review 图片 diff。
- **Compose 交互测试**：登录、发送、进入会话、下拉刷新、弹窗（下线功能 22 项全部点一遍）。
- **可访问性**：`Accessibility Scanner` 与自定义 detekt 规则（缺失 `contentDescription`、触点 <48dp）。
- **大屏**：用 `@Preview(widthDp = 840)` 与设备配置矩阵跑截图。

## 5. 性能测试（Macrobenchmark）

| 指标 | 阈值 | 方法 |
|---|---|---|
| 冷启动到会话列表可见 | ≤ 1.5 s（P90，中端机） | `StartupTimingMetric` |
| 冷启动（预置 500 会话/2 万消息） | ≤ 2.5 s | 同上 |
| 会话列表滚动 | 掉帧 < 5% | `FrameTimingMetric` |
| 打开会话（50 条首屏） | ≤ 300 ms | 自定义 trace |
| 内存峰值（浏览 100 张图） | ≤ 250 MB | `MemoryProfiler` / 自动化 |
| 数据库体积（2 万消息） | ≤ 40 MB | `PRAGMA page_count` |
| 媒体缓存命中后二次进入会话 | 0 次 `getUrls` | 请求计数断言 |

## 6. CI 流水线

```
PR:
  1. detekt + ktlint + 自定义 lint（禁 tween/!!/GlobalScope）
  2. assembleDebug（含 R8 检查）
  3. 单测（JVM，<3 min）
  4. 协议+集成测试（<6 min）
  5. Paparazzi 截图（关键屏）
  6. 依赖漏洞扫描（OSV）+ 版本锁定检查
  7. 产物：APK + 测试报告 + 截图 diff

nightly:
  - 全量单测 + 覆盖率
  - Macrobenchmark（模拟器，趋势记录）
  - 真机冒烟（真实网关只读方法：`users.me`/`dialogs.get`/`sync.poll`）
```

**必做**：`permissions: contents: read` 最小化；action 用 SHA pin 而非 tag；CI 不打印任何 token/账号。

## 7. 真机矩阵

| 档位 | 代表 | 关注 |
|---|---|---|
| 低端 Android 7（API 24） | 2GB RAM 设备 | 启动、内存、Keystore |
| 主流 Android 13 | Pixel 6a 级 | 主流程 |
| Android 15/16 | 新系统行为（前台服务、通知权限） | 权限、Doze |
| 折叠屏/平板 | ≥600dp | 双栏布局 |
| 弱网 | 2G/丢包 20% | 超时、退避、续传 |

## 8. 发布检查清单（每次发版）

1. 版本号：`versionCode` 递增、`versionName` 3.x.y；关于页版本从 `BuildConfig` 读（不再硬编码）。
2. 无明文 HTTP：`network_security_config` 只允许 https（除 localhost 调试）。
3. 无设备标识上报：grep `ANDROID_ID`/`IMEI`/`OAID` 零命中。
4. 日志脱敏：抽查 `adb logcat` 无 token、手机号、正文。
5. 密钥：release keystore 不在仓库，`keystore.properties` 被 gitignore。
6. ProGuard 规则与反射（@Serializable）通过 release 构建运行验证。
7. 覆盖安装：从 2.4.x 直接覆盖安装 3.0.0，旧数据不影响新库（物理隔离）。
8. CHANGELOG 更新，README 的"支持/不支持"表与实现一致。
9. 冒烟：登录/收发/图片/文件/群/动态/通知/深色/大字体 各 1 次。
10. 回滚预案：上一版 APK 保留，出现 P0 立即外发修复。

## 9. 缺陷管理

- 严重度：P0 崩溃/丢消息/串号 → 当天；P1 功能不可用 → 本迭代；P2 体验 → 排期。
- 每条缺陷必须附：设备、系统、版本、复现步骤、日志（脱敏）、截图/录屏。
- **丢消息 / 重复消息 / 串号** 一律按 P0 处理并回溯同步层设计（历史教训见审计 P1 项）。

## 10. 测试数据与隐私

- 所有夹具用假账号（`+8613000000000` 之外的测试号）、假内容、假图片；**禁止**把真实聊天记录提交到仓库。
- 抓包得到的真实 JSON 必须脚本脱敏（token→`REDACTED`、user_id→序号、正文→占位），脱敏脚本进 git。
- CI 日志不含请求体；失败重试用例不得把响应原文整段打印。
