# 06 UI：Material 3 Expressive

> 现状：2.4.x 用 Compose + 手写 `md_theme_*` 色板，主题入口 `OldChatMaterialTheme(darkTheme, dynamicColor)`（Theme.kt，154 行），另有 `LocalFontScale` / `LocalDisplayScale` 加 `Dp.scaled()` / `scaledSp()` 做字体与 DPI 缩放。next 保留这套可访问性机制，但**样式体系整体换成 M3 Expressive**。

## 1. 依赖与开关

- 显式 pin `androidx.compose.material3:material3` 到支持 Expressive 的版本（M3 Expressive 在 material3 1.4.x 线引入，**不要**依赖 BOM 隐式版本；BOM 里的 material3 可能仍是稳定线）。
- 入口改为 `MaterialExpressiveTheme(...)`，并显式传 `motionScheme = MotionScheme.expressive()`（默认已是 expressive，但显式写出防止库默认值变更影响）。
- **版本风险**：Expressive API 仍可能在 1.4.x 内改名/移动（`SplitButton`、`LoadingIndicator`、`ButtonGroup`、`FloatingToolbar`、`ShortNavigationBar`、`MaterialShapes` 等）。M1 第一件事写一个 `ExpressiveApiProbe.kt`（把所有目标 API 都 import 一遍并编译），确认实际可用集合后再铺开；不可用的降级为稳定组件。
- 失败兜底：若 pin 的 alpha 版本在 CI 不稳定，允许退回"稳定 material3 + 自研动效/形状"（见 §7 降级表），但形状/色板/排版 token 不变。

## 2. 设计 token

### 2.1 颜色

- 用 M3 的 `ColorScheme`（`lightColorScheme` / `darkColorScheme` / `dynamicLightColorScheme` / `dynamicDarkColorScheme`）。**删除**手写 `md_theme_*` 常量，改为种子色生成：
  - 默认种子 `#4C6FFF`（保留旧品牌蓝的家族感）；
  - 深色用 tonal palette 的 tone 10/30/90；
  - 动态取色（Android 12+）默认开启，可在设置关闭。
- **必须**同时提供浅色/深色 + 高对比变体。聊天页大量次要文字（时间戳、已读），对比度低于 4.5:1 一律改用 `onSurfaceVariant` 或 `onSurface`。

### 2.2 形状（Expressive 的核心差异）

- 用 `MaterialShapes` + 圆角 morph：列表卡 16dp、气泡 20dp（首末气泡不对称角：发送方右下 6dp、接收方左下 6dp）、FAB 28dp squircle、对话框 28dp。
- 选中/按压态用 **shape morph**（`animateShape` 或 `MaterialShapes.cookie9Sided` 之类 morph 目标），时长走 `motionScheme` 的 spatial 规范。
- 大圆角会裁切图片：图片气泡外层先 `clip`，不要再用 `graphicsLayer` 加圆角。

### 2.3 排版

- 用 `Typography` 的 M3 scale（display/headline/title/body/label 五组），**不要**到处写 `fontSize = 14.sp`。旧 DPI 缩放需求用 `scaledSp()` 包一层，但 token 仍是 `MaterialTheme.typography.bodyMedium`。
- 表情/CJK：`lineHeight` 不小于 1.4 倍，避免中文行距挤压。
- 数字（未读数、时间戳、消息状态）用 `FontFeatureSettings` 的 tabular figures，防止跳动。

### 2.4 动效

- 只用 `MotionScheme` 提供的 spec（`defaultSpatialSpec()`、`fastSpatialSpec()`、`slowSpatialSpec()`、`defaultEffectsSpec()` 等），**禁止**散落 `tween(300)`。
- 页面转场：`AnimatedContent` + fade-through；"列表→详情"用 shared axis。
- 消息插入：新消息从底部滑入 + 尺寸动画；**不要**对整列表做重排动画。
- 遵循系统"移除动画"（`ANIMATOR_DURATION_SCALE == 0`）时全部降级为无动画。

### 2.5 布局基线

| 项 | 值 |
|---|---|
| 栅格 | 4dp 基础单位；间距 token 4/8/12/16/24/32 |
| 触点 | 最小 48×48dp |
| 内容边距 | 手机 16dp，大屏 24dp |
| 侧边栏 | 宽度 ≥ 600dp 用 `NavigationRail`，≥ 840dp 用 `NavigationDrawer` / 双栏 |
| 圆角 | 见 §2.2 |

## 3. 组件映射表（逐屏落地）

| 屏 | 旧实现 | next 目标 |
|---|---|---|
| 启动/登录 | 手写输入框 + 按钮 | `OutlinedTextField`（`supportingText` 显示错误）+ `FilledTonalButton` + `LoadingIndicator`；服务器地址与注册入口移到次要文字按钮 |
| 主框架 | `MainScreen` 409 行四 tab 手写导航 | `Scaffold` + `ShortNavigationBar`（4 项；≥600dp 用 `NavigationRail`）+ 每 tab 独立 `NavHost` 子图；`rememberSaveable` 保存选中项与滚动位置 |
| 会话列表 | LazyColumn + 自绘行 | `ListItem`（单/双行）+ 尾巴 `Badge`（未读）/ `AssistChip`（@我）；置顶分组用分组标题（"置顶"/"全部"） |
| 会话内 | 1847 行 `ChatScreen` | `LargeTopAppBar` 折叠 + 消息列表 + 输入区；长按消息弹 `FloatingToolbar`（回复/复制/编辑/删除） |
| 输入区 | 自定义 AttachmentDrawer 三项 | `ButtonGroup`（图片/文件/语音）切到模态面板；发送 `FilledIconButton`；语音按住录音 + 波形 |
| 群聊 | 独立 800 行 `GroupChatScreen` | 合并进同一 `ChatScreen`，按 `chat.type` 分支；群信息页 `ModalBottomSheet` |
| 好友/联系人 | 自定义列表 | `SearchBar` / `DockedSearchBar` + `ListItem` + `Badge`；申请面板 `ModalBottomSheet`，操作 `SplitButton` |
| 动态 | Feed 列表 | 多图 `Carousel` 或 `HorizontalPager`；点赞 `FilledIconButton` + spring 缩放；评论 `BottomSheet` |
| 设置 | `FullSettingsScreen` 长列表 | `ListItem` 分组 + `Switch` / `Slider` / `RadioButton`；危险操作 `AlertDialog` + error 色按钮 |
| 已下线入口 | 各屏残留 UI | 统一 `DeprecatedFeatureDialog`（见 07） |
| 空态/错误 | 文字 | `MaterialShapes` 拼插画 + 标题 + 主按钮；区分 Offline/Gateway 文案并给重试 |
| 加载 | 转圈 | `LoadingIndicator`；首屏骨架用自研 Shimmer（不引第三方） |

## 4. 会话页专项（全 App 最难的一屏）

- 消息列表 `LazyColumn(reverseLayout = true)`，`key = message.seq`，`contentType = message.type`。
- 气泡按 `type` 分派到 TextBubble/ImageBubble/VoiceBubble/FileBubble/SystemBubble/CardBubble/MiniAppBubble 七类 Composable，**禁止**一个 2000 行 when。
- 发送方用 `primaryContainer`、接收方用 `surfaceContainerHigh`；气泡最大宽度 76%。
- 时间戳聚合：同发送者 3 分钟内不重复显示头像与时间。
- 未读分割线 + "跳到最新" `SmallFloatingActionButton` + 未读数徽标。
- 输入区：`@ 提及弹 `ModalBottomSheet` 选人；引用条显示在输入框上方且可点跳转。
- 键盘：`imePadding` + `consumeWindowInsets`；表情面板与键盘切换用 `AnimatedVisibility` + `bringIntoViewRequester`，不要跳帧。
- 滚动到底部时跟随新消息；用户上滑后**不要**强制跟随，改显示"有新消息"胶囊。

## 5. 主题切换与可访问性

- 保留：`LocalFontScale`（0.8–1.6）、`LocalDisplayScale`（DPI 0.85–1.15）、深色、动态取色、纯色主题开关。
- 新增：**减少动画**（跟随系统或手动）、**放大触点**（48→56dp）、**高对比**（用 `onSurface` 替代 `onSurfaceVariant`）。
- 所有图标带 `contentDescription`；装饰图标设 null 并加 `semantics { invisibleToUser() }`。
- TalkBack：消息行 `mergeDescendants`，读作"张三 3 分钟前 你好"；未读数变化用 `liveRegion`。
- 方向性用 `start/end` 不用 left/right（遵守即可，中文不测 RTL）。
- 字体 1.6x 下所有页面必须可滚动，不允许截断（重点：登录页、设置页、群公告）。

## 6. 大屏与折叠屏

- `WindowSizeClass` 分 compact/medium/expanded：medium 双栏（列表 320dp + 详情）；expanded 三栏（列表-消息-信息）。
- 折叠屏不自定义 `FoldingFeature` 分栏（维护成本高），用 size class + 可选 `WindowAdaptiveScaffold`。
- 平板/横屏键盘弹出时输入框保持可见（`adjustResize` + `imePadding`）。

## 7. 降级表（Expressive API 不可用时）

| Expressive 能力 | 降级 |
|---|---|
| `MotionScheme` | 固定 `spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)` |
| `SplitButton` | 两个 `FilledTonalButton` 并排 |
| `ButtonGroup` | `SingleChoiceSegmentedButtonRow` |
| `LoadingIndicator` | `CircularProgressIndicator` |
| `FloatingToolbar` | `Surface` + `Row` + `Modifier.shadow` |
| shape morph | 固定圆角 + scale 动画 |
| `Carousel` | `HorizontalPager` |

## 8. 验收标准（可量化）

1. 冷启动到会话列表可见 ≤ 1.5 s（中端机、Room 预置 500 会话）。
2. 会话列表滚动 60 fps（用 FrameMetrics 采帧，掉帧率 < 5%）。
3. 点击发送到气泡出现 ≤ 100 ms（本地乐观插入）。
4. 字体 1.6x 下无文本截断（逐屏截图回归）。
5. 深色/浅色/动态色三种模式无对比度不达标组合（脚本扫描 onX/X 配对）。
6. 除 MotionScheme 外无裸 tween/animateDpAsState 常量（detekt 自定义规则）。
