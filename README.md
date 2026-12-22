# OldChat Material Next

> 旧聊 Next 的第三方 Android 客户端（v3.0.0 / versionCode 4000），以 **Kotlin + Jetpack Compose + Material 3 Expressive** 完全重写，仅对接旧聊 Next 官方开放网关 `https://oc.mcl0.cn/open/api/rpc`。

> 本仓库同时保存了旧聊 Material 2.x 时代的文档（`docs/old/`）与旧聊 Next 官方文档 / 实测资料（`docs/development/`、`docs/api-docs.md` 等），旧版源码已由 3.0 重写取代。

---

## ✨ 新特性（3.0.0 / Material 3 Expressive）

- **Material 3 Expressive 主题**：`MaterialExpressiveTheme` + `MotionScheme.expressive()`，大圆角形状令牌（8/12/18/26/36dp），消息 / 联系人 / 发现 / 我的四个主页面 + 聊天气泡、ComposerBar、弹性 ShortNavigationBar 底栏；支持晨紫 / 暮紫 / 谷歌蓝 / 夜蓝四套静态配色与 Material You 动态取色。
- **全新应用图标**：蓝紫渐变底 + 白色聊天气泡三点 + 暖黄星芒，含自适应图标前景 / 单色层（`docs/img/ic_launcher_next.png`，全套 `mipmap-*` 已替换）。
- **官方网关直连**：`/open/api/rpc` 批量信封（≤16 calls / 批）、令牌桶限流、`FLOOD_WAIT_N` 全局退避、`sync.poll` 长轮询（25s 挂起 / 35s 超时）、401 自动登出。
- **本地优先**：Room 数据库 `ocnext_<uid>.db` 与 2.x 旧库物理隔离；发件箱负数 `seq` 占位 + 随机重试 + `random_id` 对账；消息 / 会话 / 好友 / 动态（朋友圈）离线可读。
- **媒体管线**：`media.check → uploadInit → uploadChunk(512KiB base64) → uploadComplete`；`ocmedia://pub|<chatId>/<mediaId>/(orig|thumb)` 引用解析、磁盘缓存与缩略图。
- **通知**：Android 13+ 通知权限、前台会话内免打扰、点击通知跳转会话（`chat_id` Intent extra）。
- **登录态安全**：AndroidKeyStore 加密的 `EncryptedSharedPreferences` 保存长期 token（不保存密码），失败时降级私有 prefs。
- **降级兼容弹层**：E2E 加密通话、红包、表情商店、主题商店等旧聊 2.x 独有能力以 `DeprecatedFeatureDialog` 明确提示暂未支持（文案见 `res/values/strings.xml` 的 `deprecated_feature_*`）。

## 🧱 技术栈

| 模块 | 选型 |
|---|---|
| 语言 / 构建 | Kotlin 2.3.10 · AGP 9.1.1 · Gradle 9.3.1 · JDK 17 |
| SDK | `compileSdk = 37` · `targetSdk = 36` · `minSdk = 24` |
| UI | Compose BOM 2026.12.00 · Material3 1.5.0（Expressive）· Navigation Compose 2.10.2 |
| 数据 | Room 2.8.5（KSP）· DataStore Preferences 1.3.0 · kotlinx.serialization 1.13.0 |
| 网络 | OkHttp 4.12 · 自研 `RpcClient` / `SyncEngine` / `OutboxSender` |
| 图片 | Coil 2.7 |
| 测试 | JUnit4 · MockWebServer · Robolectric 4.18.1 + Roborazzi 1.82.0（界面实拍） |

## 📂 目录

```
app/src/main/java/com/oldchat/material/
├── core/            # AppJson / 常量、DTO、RPC 客户端、HTTP、SessionStore、通知
├── data/            # Room 数据库、Mapper、设置、UserSession、仓储、媒体、发件箱
├── sync/            # SyncEngine（sync.poll 长轮询）与 EventDispatcher
├── ui/              # Material 3 Expressive 主题、通用组件、导航
└── features/        # auth / dialogs / chat / contacts / moments / me
docs/
├── api-docs.md          # 官方开放网关文档（oc.mcl0.cn）
├── miniapp.md           # 官方小程序 / 能力说明
├── theme-spec.md        # 官方主题规范
├── development/         # OldChat Md.Next 开发文档集（00-OVERVIEW … 10-E2E-COMPAT-LAYER）
├── design/              # next-e2e-and-dualstack.md
├── profile/             # 匿名实测报告与探针数据
├── old/                 # 旧聊 2.x 历史文档
├── img/ic_launcher_next.png   # 3.0 应用图标预览
└── screens/             # 由截图测试生成的真实界面渲染图
```

## 🛠️ 构建

```bash
# 需要 JDK 17、Android SDK Platform 37.0 与 Build-Tools 37.0.0
./gradlew :app:assembleDebug      # 输出 app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest  # 单元测试 + Roborazzi 界面实拍（写入 docs/screens/）
```

- `local.properties` 写入 `sdk.dir=/path/to/android-sdk`（已 gitignore）。
- 发布签名：仓库根目录放置 `keystore.properties`（`storeFile` / `storePassword` / `keyAlias` / `keyPassword`），`release` 构建自动签名，否则输出未签名包。
- 截图测试使用 Robolectric NATIVE 图形 + 内存 Room 演示数据，RPC 指向不可达本地端口，不访问线上网关。

## 🖼️ 界面渲染图

`docs/screens/` 下的图片由 `ScreenshotTest` 通过 Robolectric + Roborazzi 直接从真实 Compose 界面光栅化生成（消息 / 发现 / 我的 / 聊天）。

## ⚠️ 免责声明

本项目是 OldChat / 旧聊 Next 的**第三方非官方客户端**，与官方团队无关。请自行遵守官方服务条款并承担使用风险；请勿在非官方渠道输入账号密码。

旧版 2.x 的纪念文字与历史记录保留在 Git 历史与 `docs/old/` 中。