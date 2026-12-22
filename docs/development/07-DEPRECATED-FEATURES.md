# 07 下线功能：删内容、留入口、统一弹窗

## 1. 政策（一句话）

**旧协议支持的下线功能，UI 入口一个都不删**；点击后不进入页面，而是弹出**同一个**"停止支持"对话框。目的是：老用户能找到曾经的位置、知道为什么没了、不会以为 App 坏了；同时把 9k+ 行无维护价值的代码真正删掉。

## 2. 统一实现

### 2.1 唯一对话框

```kotlin
// ui/component/DeprecatedFeatureDialog.kt —— 全 App 唯一实现
object DeprecatedFeatures {
    const val REGISTER = "register"              // 注册
    const val PASSWORD_RESET = "password_reset"  // 找回密码
    const val PROFILE_EDIT = "profile_edit"      // 修改资料
    const val SERVER_SETTINGS = "server_settings"// 服务器地址/文件服务器
    const val CHECKIN = "checkin"                // 签到墙
    const val SCRATCH_CARD = "scratch_card"      // 刮刮乐
    const val STICKER_STORE = "sticker_store"    // 表情广场
    const val MUSIC_SQUARE = "music_square"      // 音乐广场
    const val NEWS = "news"                      // 极简新闻
    const val OLDVIEW = "oldview"                // OldView
    const val REPORT_PROGRESS = "report_progress"// 举报进度
    const val PUBLIC_COURT = "public_court"      // 公开法庭
    const val CIP_CENTER = "cip_center"          // CIP 小程序
    const val E2E_CALL = "e2e_call"              // 加密通话
    const val RED_PACKET = "red_packet"          // 发红包
    const val MESSAGE_SEARCH = "message_search"  // 消息搜索
    const val FRIEND_DELETE = "friend_delete"    // 删除好友
    const val GROUP_MANAGE = "group_manage"      // 群管理（踢人/公告/审批）
    const val REPORT_ABUSE = "report_abuse"      // 举报
    const val BLACKLIST = "blacklist"            // 黑名单
    const val MUSIC_PLAYER = "music_player"      // 音乐播放器
    const val APP_UPDATE_OLD = "app_update_old"  // 旧检查更新入口
}

@Composable
fun DeprecatedFeatureDialog(id: String, onDismiss: () -> Unit)
```

对话框内容固定三段：

1. **标题**：`R.string.deprecated_title` = "该功能已停止支持"。
2. **正文**：
   - 第一行：功能名（`R.string.deprecated_feature_<id>`，例如"签到墙"）。
   - 第二行固定：`R.string.deprecated_body` = "OldChat Md.Next 只对接旧聊 Next 官方网关。此功能依赖的旧服务端接口已下线，无法继续使用。"
3. **按钮**：只有一个"我知道了"（`TextButton`）。**不要**放"了解更多"外链（避免链接失效）。

实现要点：

- 用一个 `DeprecatedFeatures.show(id)`（基于 `AppContainer` 里单例的 `MutableStateFlow<String?>`）在任何 Composable 外触发，避免每个入口各自 `remember { mutableStateOf }`。
- 触发时打一条结构化日志（`event=deprecated_tap, id`），方便以后**按真实点击率**决定是否彻底移除入口（数据驱动，而不是拍脑袋）。
- **禁止**入口点击后 `Toast` 或跳空白页——必须弹同一对话框。
- 入口视觉：保留图标与文字，但置灰（`alpha 0.6`）并加"已停止支持"小标签；已下线的 tab/区块折叠在一个"历史功能"分组，不要散落在新功能区里误导用户。

### 2.2 字符串

```xml
<string name="deprecated_title">该功能已停止支持</string>
<string name="deprecated_body">OldChat Md.Next 只对接旧聊 Next 官方网关。此功能依赖的旧服务端接口已下线，无法继续使用。</string>
<string name="deprecated_badge">已停止支持</string>
<string name="deprecated_ok">我知道了</string>
<string name="deprecated_feature_register">注册</string>
<!-- 其余每个 id 一条 -->
```

## 3. 逐项处置表

| 功能 ID | 现状入口 | 旧实现依赖 | next 处置 |
|---|---|---|---|
| register 注册 | `LoginScreen` "没有账号？立即注册" | 旧服务器网页 `register_url` | 删拼接与跳转，弹窗 |
| password_reset 找回密码 | 登录页次要链接 | 旧服务器 | 删，弹窗 |
| profile_edit 修改资料 | `ProfileScreen` EDIT_PROFILE | 旧 `/users/update` 系列 | 删编辑页（可保留只读资料页），弹窗 |
| server_settings 服务器/文件服务器 | `FullSettingsScreen` 两个入口 | `ServerConfig` 多候选 | 删自定义地址与文件服务器设置，弹窗；保留"当前节点"只读展示（来自 bootstrap） |
| checkin 签到墙 | 发现列表 + 我的页入口 | `/checkin` 系列 | 删 `CheckinScreen`(805 行)与相关 VM/仓库，弹窗 |
| scratch_card 刮刮乐 | 发现列表 | 旧刮奖接口 | 删，弹窗 |
| sticker_store 表情广场 | 发现列表 | 旧商店接口 | 删，弹窗 |
| music_square 音乐广场 | 发现列表 | 旧音乐接口 | 删，弹窗 |
| news 极简新闻 | 发现列表（受偏好过滤） | 旧新闻接口 | 删，弹窗 |
| oldview OldView | 发现列表（受偏好过滤） | 旧网页容器 | 删（连 WebView 容器一起删），弹窗 |
| report_progress 举报进度 | 发现列表 | 旧举报接口 | 删，弹窗 |
| public_court 公开法庭 | 发现列表 | 旧公示接口 | 删，弹窗 |
| cip_center CIP 小程序 | 发现列表 | 远程 Lua + `LuaMiniAppEngine`(约 1500 行) | **整块删除**（远程代码执行 = 审计 P0-5），弹窗；同时删 `cip_storage_*` 缓存与相关权限 |
| e2e_call 加密通话 | 会话附件抽屉 | `EncryptedCallManager` / `E2eCrypto` / `core/e2e` | 删 PQC 通话全链路（含 4 个类约 861 行），弹窗；文本 E2E 另见 10（默认关闭、非官方） |
| red_packet 发红包 | 会话附件抽屉"红包" | 旧红包接口 | 只能**读取**历史 type=5 红包消息（显示"红包（已停止支持）"），发送入口弹窗 |
| message_search 消息搜索 | 会话页/TopBar | 旧搜索接口 | 弹窗；本地 FTS 搜索列为 P3 可选（schema 见 04 §2.3） |
| friend_delete 删除好友 | 好友资料页 | 旧 `friends.delete` | 弹窗（服务端无该方法，见官方 39 方法清单） |
| group_manage 群管理 | 群信息页操作 | 旧群管理接口 | 只读展示成员/群公告；踢人/设管理员/改公告/审批入群全部弹窗 |
| report_abuse 举报 | 消息长按菜单 | 旧举报接口 | 弹窗（删菜单项会改变长按布局，保留但置灰） |
| blacklist 黑名单 | 设置页 | 旧接口 | 弹窗，不保留本地假实现（避免"以为屏蔽了"） |
| music_player 音乐播放器 | `MusicPlaybackService` + 通知 | 本地播放器（无服务端依赖，但只服务于音乐广场） | 随音乐广场一起删，弹窗 |
| app_update_old 旧检查更新 | 设置-关于 | 旧 `/updates/check` 15s 轮询 | 删轮询，改用 `bootstrap.json` 的 `update`（见 02 §8），**不是**弹窗 |

## 4. 删除动作清单（按目录）

| 删除对象 | 规模 | 备注 |
|---|---|---|
| `feature/discover/` 整个包（Screen 11 个入口 + VM + 各仓库） | 约 8.2k 行 | 保留 `feature/deprecated/` 里的入口列表 |
| `core/e2e/` | 约 861 行 | 与被删的"加密通话"一起 |
| `feature/checkin/`（`CheckinScreen` 805 行） | 约 1.2k 行 | |
| `MusicPlaybackService` 与通知栏控制 | 数百行 | 删 Service 注册 |
| `core/cache/` 的 JSON 落盘缓存（`MessageHistoryCache` / `recent_chat_cache` / `friend_cache` / `group_cache` / `my_emoji_store` / `page_json_cache`） | 约 1.3k 行 | 全部改 Room + 媒体缓存 |
| `LuaMiniAppEngine` / `CipAppListScreen` / CIP 下载与脚本加载 | 约 1.5k 行 | 同时删 `usesCleartextTraffic` 相关豁免与脚本相关权限 |
| `ServerConfig` 多候选与 `MediaUrlResolver` 的 host 白名单 | 数百行 | 端点由 bootstrap 决定 |
| 旧 `/v1` 传输层（`ApiClient` 1728 行、`AuthManager` 121、`AuthManager` 的 passwordFallbackLogin、`core/network` 其余） | 约 3.9k 行 | 全部重写为 `core/rpc` |

**不要**为了"少改"而保留死代码：删掉的类必须从 `AndroidManifest`/`strings`/`proguard` 里一并清理，否则再过半年没人敢动。

## 5. 入口保留的验收标准

1. 逐个入口点击 → 弹出**同一个**对话框（同一 Composable、同一文案），无路由跳转、无 Toast、无崩溃。
2. grep 断言：`DeprecatedFeatureDialog(` 只在 1 个文件定义、只有 1 个调用点；所有入口调用 `DeprecatedFeatures.show(<id>)`。
3. 下线功能的 Screen/VM/仓库/依赖类**零引用**（编译期已保证，另加 `detekt UnusedPrivateMember` 与 `grep-lint` 脚本）。
4. 字符串资源全部进 `strings.xml`（新增条目，不允许硬编码中文）。
5. 移除后 APK 体积下降（预期 -3~6 MB，主要来自删掉的资源与代码）。

## 6. 迁移提示（给用户看的一次性公告）

首次启动（DB 为空且检测到旧版数据）弹一次"关于本版本"：

- 本版本为 **OldChat Material Next**，只对接新官方网关；旧服务器已停用。
- 历史功能入口保留但不可用，点击会提示。
- 旧版本数据不迁移、不删除（可并行安装）。
- "不再提示"写 `kv_meta`，只弹一次。
