# 旧聊 Next 自定义 UI 主题开发规范（v1.1）

> 面向 AI Agent、主题创作者与开发者的单文件完整规范。所有字段名、枚举值、数值范围、资源限制与 158 个图标槽位均与旧聊 Next v1.1 客户端及 UI 市场服务端源码 100% 对齐。
>
> - 网页版规范：`http://oc.mcl0.cn/theme-spec`
> - 原始 Markdown（适合 AI 读取）：`http://oc.mcl0.cn/theme-spec.md`

---

## 0. 快速设计指南（5 步做出高质量主题）

1. **拉开三层表面色差**：将页面视为 `bg`（底层画布）→ `surface`（主卡片）→ `surface_alt`（次级容器/表头/输入框）三层叠放。
   - 亮色推荐：`bg` 用低饱和浅灰（如 `#F2F4F8`），`surface` 用纯白 `#FFFFFF`，`surface_alt` 用浅灰蓝 `#EAF0F6`。
   - 暗色推荐：避免纯黑 `#000000` 配纯白字造成眩光，建议三阶深灰蓝：`bg: #0D1117` → `surface: #161B22` → `surface_alt: #21262D`。
2. **克制主强调色与保证对比度**：整套主题选 1 个主强调色 `accent`；正文 `text_primary` 与背景对比度建议 ≥ 4.5:1；重点检查聊天气泡 `bubble_out_bg/text`、`bubble_in_bg/text` 与 `time_text` 的可读性。
3. **统一几何语言**：
   - 现代扁平：`style: "flat"` 或 `"dark"`，`card_radius_dp: 12~16`，`card_border_dp: 0~1`，`show_card_header: false`，`avatar_shape: "circle"`。
   - 复古拟物：`style: "retro"`，保留 `card_border_dp: 1`、`show_card_header: true`，可留空颜色以启用原生拟物材质，或微调顶栏渐变色。
   - 独立行卡片风格（类似旧版 A-chat）：设置 `topbar.button_bg: false`、`layout.separate_rows: true`、`layout.badge_radius_dp: 0`、`layout.card_radius_dp: 0`。
4. **自定义图标与字体（可选）**：图标使用 96×96 ~ 128×128 px 透明背景 PNG，主体占画布约 70%，客户端完整保留原图色彩不强行单色着色；内嵌字体支持 `.ttf` / `.otf` 放入 `assets/fonts/`。
5. **推荐创作工作流**：在手机端「发现 → 界面主题工作室」选内置预设作底稿 → 实时调配色、圆角、头像与图标 →「导出为 ZIP 主题包」→ 传到电脑微调 `theme.json` 与 `assets/` 后重新压缩为 `.zip` 导回 App 验收并上架 UI 市场。

---

## 1. ZIP 主题资源包结构与安全限制

客户端支持导入纯 `.json` 配置，或包含图标、字体的标准 `.zip` 主题包（本地导入也兼容压缩包内多包一层根目录；上架 UI 市场须使用标准根目录结构）：

```text
my_theme_pack.zip
├── theme.json                     # 必需，UTF-8 编码的合法 JSON 对象
└── assets/
    ├── icons/
    │   ├── nav_chats.png          # 底栏「消息」自定义图标
    │   ├── nav_chats_active.png   # 底栏「消息」选中态图标
    │   ├── nav_contacts.png       # 底栏「联系人」自定义图标
    │   ├── nav_discover.png       # 底栏「发现」自定义图标
    │   ├── nav_me.png             # 底栏「我的」自定义图标
    │   └── discover_moments.png   # 发现页「朋友圈」自定义图标
    └── fonts/
        └── custom.ttf             # 可选，内嵌字体（支持 .ttf / .otf）
```

### 真实限制与安全校验（v1.1）

| 校验项 | 真实限制 | 说明 |
|---|---|---|
| ZIP 条目总数 | 最多 **64** 个文件条目 | 客户端与 UI 市场服务端一致 |
| `theme.json` 大小 | ≤ **256 KB** | 必须为 UTF-8 编码合法 JSON 对象，禁止重复 |
| 单张图片资源 | ≤ **2 MB** | 仅允许 `assets/` 下 `.png` / `.jpg` / `.jpeg` / `.webp` / `.gif`，服务端校验文件头魔数；图标导入时客户端自动等比缩放至 ≤128px |
| 单个内嵌字体 | ≤ **16 MB** | 仅允许 `assets/fonts/` 下 `.ttf` / `.otf`，校验 TrueType（`00 01 00 00`/`true`/`ttcf`）或 OpenType（`OTTO`）魔数 |
| ZIP 本体体积 | ≤ **24 MB** | 包含图片与内嵌字体在内的压缩包总大小上限 |
| 解压后总体积 | 客户端上限 **24 MB** / UI 市场服务端上限 **32 MB** | 防 ZIP 炸弹；建议整包解压总量控制在 ≤ 24 MB，客户端采用 8KB 缓冲流式解压，兼容 Android 1.6+（16MB 堆）老设备 |
| 路径与目录白名单 | 仅允许 `theme.json` 与 `assets/`（`assets/icons/`、`assets/fonts/`） | `theme.json` 中所有资源引用必须以 `"assets/"` 开头，禁止 `..`、反斜杠、空字节或绝对路径 |

---

## 2. 顶层元数据与全局配色 Token (`colors`)

### 2.1 顶层基础字段

| 键名 | 类型 / 可选值 | 默认值 | 说明 |
|---|---|---|---|
| `name` | `string` | `"自定义界面"` | 主题显示名称 |
| `style` | `"retro"` \| `"flat"` \| `"dark"` \| `"custom"` | `"retro"` | 视觉基调；`"retro"` 且未覆写核心配色时启用原生拟物材质（兼容旧值 `"metro"`） |
| `appearance` | `"light"` \| `"dark"` | 未声明视为亮色 | 显式声明亮/暗外观，用于判断深浅色及双槽配对切换（兼容别名 `theme_mode` / `mode` 及布尔 `dark` / `night: true`；`style: "retro"` + `night: true` 且无色时启用复古暗色夜间资源） |

### 2.2 全局配色 Token（全部 41 个 `colors` 键）

支持 `#RGB`、`#RRGGBB`、`#AARRGGBB` 格式；留空 `""` 或省略则回退默认资源色或按主色智能派生协调对比色。

| 分类 | 键名（共 41 个） | 作用范围 |
|---|---|---|
| 背景与表面 (5) | `bg`, `surface`, `surface_alt`, `border`, `dialog_bg` | 页面底色、主卡片表面、次级容器/表头、边框与分割线、弹窗窗口底色 |
| 顶栏与底栏 (7) | `topbar_bg`, `topbar_gradient_end`, `topbar_text`, `bottom_bar_bg`, `bottom_bar_border`, `nav_active`, `nav_inactive` | 顶栏纯色/双色渐变底与标题字色、底栏背景/顶边线与选中/未选中态色 |
| 系统栏 (2) | `status_bar_bg`, `nav_bar_bg` | Android 状态栏与系统导航栏底色（自动适配深浅图标） |
| 文字、按钮与输入 (11) | `text_primary`, `text_secondary`, `accent`, `card_title_text`, `sender_name_text`, `time_text`, `button_text`, `input_bg`, `input_text`, `composer_bg`, `panel_bg` | 正文、次文、主强调色、卡片标题字色、群聊发送者昵称色、消息时间字色、主按钮字色、输入框底/字色、聊天输入区底色、表情与扩展面板底色 |
| 气泡与状态 (10) | `bubble_out_bg`, `bubble_out_text`, `bubble_in_bg`, `bubble_in_text`, `badge_bg`, `badge_text`, `mention_text`, `danger`, `success`, `warn` | 发出/收到消息气泡底与字色、未读角标底/字色、群 `@` 提醒高亮色、危险/成功/警告语义色 |
| 控件细节 (6) | `chip_bg`, `chip_text`, `toggle_on`, `toggle_off`, `toggle_thumb`, `row_pressed` | 快捷标签胶囊底/字色、开关开启/关闭轨道与滑块色、列表行按压反馈色 |

---

## 3. 自定义图标槽位（`icons`，共 158 个）

`icons` 同时支持**扁平键**（如 `"nav.chats": "assets/icons/nav_chats.png"`）或**嵌套对象**（如 `"nav": {"chats": "assets/icons/nav_chats.png"}`）。

- **保留原色**：客户端完整保留图标原图色彩，不会强行单色着色。
- **底栏选中态**：`nav.chats.active`、`nav.contacts.active`、`nav.discover.active`、`nav.me.active` 可单独指定底栏选中态图标。
- **默认文字槽位**：标注「默认文字」的槽位（发送 `➤`、搜索清除 `✕`、引用条关闭 `✕`、点赞 `♡`/`♥`、弹窗标题 `!`/`✎`/`i`）默认显示文字符号，设置自定义图片后自动切换为图标显示。
- **小程序联动**：小程序中 `icon` / `image` 组件可通过 `src="slot:<槽位键名>"`（如 `slot:topbar.back`）直接引用同一套图标槽位，当前主题自定义图优先。
- **图片建议**：透明背景 PNG，96×96 ~ 128×128 px（客户端导入时自动等比缩放至 ≤128px）。

### 3.1 底部导航栏 (8)

| 槽位键名 | 中文用途说明 |
|---|---|
| `nav.chats` | 底栏 · 消息 |
| `nav.chats.active` | 底部栏 · 消息(选中) |
| `nav.contacts` | 底栏 · 联系人 |
| `nav.contacts.active` | 底部栏 · 联系人(选中) |
| `nav.discover` | 底栏 · 发现 |
| `nav.discover.active` | 底部栏 · 发现(选中) |
| `nav.me` | 底栏 · 我的 |
| `nav.me.active` | 底部栏 · 我的(选中) |

### 3.2 首页顶栏与快捷入口 (14)

| 槽位键名 | 中文用途说明 |
|---|---|
| `home.search` | 首页顶栏 · 搜索 |
| `home.notifs` | 首页顶栏 · 通知 |
| `home.add` | 首页顶栏 · 添加 |
| `home.refresh` | 首页顶栏 · 刷新 |
| `home.settings` | 首页顶栏 · 设置 |
| `home.search_box` | 首页搜索框 · 放大镜 |
| `home.search_clear` | 首页搜索框 · 清除（默认文字 ✕） |
| `home.chip_group` | 首页快捷 · 发起群聊 |
| `home.chip_add_friend` | 首页快捷 · 添加好友 |
| `home.chip_profile` | 首页快捷 · 我的 |
| `home.chip_settings` | 首页快捷 · 设置 |
| `home.chip_notifs` | 首页快捷 · 通知 |
| `home.row_muted` | 首页会话行 · 免打扰小铃铛 |
| `home.row_folded` | 首页「折叠的聊天」入口 · 图标 |

### 3.3 通用顶栏与列表 (4)

| 槽位键名 | 中文用途说明 |
|---|---|
| `topbar.back` | 顶栏 · 返回箭头（所有页面） |
| `topbar.more` | 顶栏 · 更多（⋯） |
| `topbar.refresh` | 顶栏 · 刷新（通知/朋友圈/更新/入群申请） |
| `common.chevron` | 列表行尾箭头 › |

### 3.4 发现页图标 (8)

| 槽位键名 | 中文用途说明 |
|---|---|
| `discover.moments` | 发现 · 朋友圈 |
| `discover.emoji_plaza` | 发现 · 表情包广场 |
| `discover.checkin` | 发现 · 每日签到与刮刮乐 |
| `discover.theme_studio` | 发现 · 界面主题工作室 |
| `discover.downloads` | 发现 · 存储与文件管理 |
| `discover.notifs` | 发现 · 通知中心 |
| `discover.miniapps` | 发现 · 小程序 |
| `discover.theme_market` | 发现 · UI 市场 |

### 3.5 通讯录图标 (3)

| 槽位键名 | 中文用途说明 |
|---|---|
| `contacts.search` | 通讯录 · 顶栏搜索 |
| `contacts.add` | 通讯录 · 添加 |
| `contacts.refresh` | 通讯录 · 刷新 |

### 3.6 我的页图标 (10)

| 槽位键名 | 中文用途说明 |
|---|---|
| `me.moments` | 我的 · 朋友圈 |
| `me.profile` | 我的 · 个人主页 |
| `me.downloads` | 我的 · 存储与文件管理 |
| `me.notifs` | 我的 · 通知中心 |
| `me.update` | 我的 · 检查更新 |
| `me.settings` | 我的 · 设置 |
| `me.sync` | 我的 · 顶栏同步 |
| `me.my_reports` | 我的 · 我的举报 |
| `me.reviewer` | 我的 · 审核中心（仅审核员可见） |
| `me.client_review` | 我页 · 客户端审核 |

### 3.7 聊天页图标 (19)

| 槽位键名 | 中文用途说明 |
|---|---|
| `chat.emoji` | 聊天 · 表情按钮 |
| `chat.attach` | 聊天 · 附件 + |
| `chat.voice` | 聊天 · 语音（麦克风） |
| `chat.send` | 聊天 · 发送（默认文字 ➤） |
| `chat.quote_bar` | 聊天 · 引用条小图标 |
| `chat.quote_close` | 聊天 · 引用条关闭（默认文字 ✕） |
| `chat.swipe_reply` | 聊天 · 左滑回复 |
| `chat.attach_image` | 附件面板 · 相册 |
| `chat.attach_file` | 附件面板 · 文件 |
| `chat.attach_redpacket` | 附件面板 · 红包 |
| `chat.attach_quick` | 附件面板 · 快捷回复 |
| `chat.attach_card` | 附件面板 · 名片 |
| `chat.card_mark` | 名片气泡 · 底部类型小图标 |
| `chat.miniapp_mark` | 小程序卡片 · 底部类型小图标 |
| `chat.voice_play` | 语音气泡 · 播放 |
| `chat.voice_pause` | 语音气泡 · 暂停 |
| `chat.tick_sending` | 消息状态 · 发送中 |
| `chat.tick_sent` | 消息状态 · 已送达 |
| `chat.tick_read` | 消息状态 · 已读 |

### 3.8 朋友圈 / 个人主页 / 表情 (7)

| 槽位键名 | 中文用途说明 |
|---|---|
| `moments.post` | 朋友圈 · 发动态 |
| `moments.like` | 朋友圈 · 未点赞（默认文字 ♡） |
| `moments.liked` | 朋友圈 · 已点赞（默认文字 ♥） |
| `profile.camera` | 个人主页 · 更换头像相机 |
| `checkin.done` | 签到 · 今日已签 ✓ |
| `emoji.add` | 表情面板 · 添加本地表情 + |
| `emoji.placeholder` | 表情 · 占位图 |

### 3.9 默认头像与占位图 (3)

| 槽位键名 | 中文用途说明 |
|---|---|
| `avatar.user` | 默认头像 · 用户 |
| `avatar.group` | 默认头像 · 群聊 |
| `miniapp.default_icon` | 小程序 · 默认图标 |

### 3.10 弹窗图标 (4)

| 槽位键名 | 中文用途说明 |
|---|---|
| `dialog.check` | 列表弹窗 · 选中勾 |
| `dialog.icon_danger` | 弹窗标题 · 警告（默认文字 !） |
| `dialog.icon_edit` | 弹窗标题 · 编辑（默认文字 ✎） |
| `dialog.icon_info` | 弹窗标题 · 提示（默认文字 i） |

### 3.11 菜单与底部动作条图标 (42)

| 槽位键名 | 中文用途说明 |
|---|---|
| `menu.new_group` | 菜单 · 发起群聊 |
| `menu.join_group` | 菜单 · 加入群聊 |
| `menu.add_friend` | 菜单 · 添加好友 |
| `menu.sync` | 菜单 · 立即同步 |
| `menu.enter_group` | 菜单 · 进入群聊 |
| `menu.group_info` | 菜单 · 群聊信息 |
| `menu.view_profile` | 菜单 · 查看主页 |
| `menu.send_message` | 菜单 · 发消息 |
| `menu.edit_remark` | 菜单 · 修改备注 |
| `menu.delete_friend` | 菜单 · 删除好友 |
| `menu.pin` | 菜单 · 置顶会话 |
| `menu.mark_read` | 菜单 · 标为已读 |
| `menu.mute` | 菜单 · 消息免打扰 |
| `menu.fold` | 菜单 · 折叠聊天 |
| `menu.chat_info` | 菜单 · 聊天信息 |
| `menu.multi_select` | 菜单 · 多选转发 |
| `menu.refresh_messages` | 菜单 · 刷新消息 |
| `menu.set_admin` | 菜单 · 设为/取消管理员 |
| `menu.transfer_owner` | 菜单 · 转让群主 |
| `menu.remove_member` | 菜单 · 移出群聊 |
| `menu.ban_member` | 菜单 · 禁言 / 解除禁言群成员 |
| `menu.profile_add_friend` | 菜单 · 加为好友（个人主页） |
| `menu.quote_reply` | 消息菜单 · 引用回复 |
| `menu.forward` | 消息菜单 · 转发 |
| `menu.share_card` | 菜单 · 推荐给朋友 / 分享群名片 |
| `menu.copy` | 消息菜单 · 复制 |
| `menu.add_emoji` | 消息菜单 · 添加到表情包 |
| `menu.voice_to_text` | 消息菜单 · 语音转文字 |
| `menu.recall` | 消息菜单 · 撤回 |
| `menu.resend` | 消息菜单 · 重新发送（发送失败的消息） |
| `menu.delete_message` | 消息菜单 · 删除（发送失败的消息） |
| `menu.emoji_category` | 表情菜单 · 设置分类 |
| `menu.emoji_delete` | 表情菜单 · 删除表情 |
| `menu.emoji_send` | 表情菜单 · 直接发送 |
| `menu.emoji_favorite` | 表情菜单 · 收藏到我的表情 |
| `menu.report` | 菜单 · 举报（消息 / 用户 / 群 / 动态 / 表情 / 主题 / 小程序） |
| `menu.miniapp_share` | 小程序菜单 · 转发给朋友 |
| `menu.miniapp_moments` | 小程序菜单 · 分享到朋友圈 |
| `menu.miniapp_reload` | 小程序菜单 · 重新进入 |
| `menu.miniapp_theme` | 小程序菜单 · 主题切换 |
| `menu.miniapp_logs` | 小程序菜单 · 运行日志 |
| `menu.miniapp_about` | 小程序菜单 · 关于 |

### 3.12 小程序内置图标（`icon:名字`）(36)

| 槽位键名 | 中文用途说明 |
|---|---|
| `icon.arrow_back` | 小程序 `icon:arrow_back` |
| `icon.bell` | 小程序 `icon:bell` |
| `icon.camera` | 小程序 `icon:camera` |
| `icon.chat` | 小程序 `icon:chat` |
| `icon.check` | 小程序 `icon:check` |
| `icon.chevron_right` | 小程序 `icon:chevron_right` |
| `icon.contacts` | 小程序 `icon:contacts` |
| `icon.copy` | 小程序 `icon:copy` |
| `icon.disc` | 小程序 `icon:disc` |
| `icon.emoji` | 小程序 `icon:emoji` |
| `icon.file` | 小程序 `icon:file` |
| `icon.heart` | 小程序 `icon:heart` |
| `icon.heart_outline` | 小程序 `icon:heart_outline` |
| `icon.home` | 小程序 `icon:home` |
| `icon.mic` | 小程序 `icon:mic` |
| `icon.more` | 小程序 `icon:more` |
| `icon.my` | 小程序 `icon:my` |
| `icon.pause` | 小程序 `icon:pause` |
| `icon.play` | 小程序 `icon:play` |
| `icon.plus` | 小程序 `icon:plus` |
| `icon.red_packet` | 小程序 `icon:red_packet` |
| `icon.refresh` | 小程序 `icon:refresh` |
| `icon.repeat` | 小程序 `icon:repeat` |
| `icon.reply` | 小程序 `icon:reply` |
| `icon.search` | 小程序 `icon:search` |
| `icon.send` | 小程序 `icon:send` |
| `icon.set_devices` | 小程序 `icon:set_devices` |
| `icon.set_info` | 小程序 `icon:set_info` |
| `icon.set_zoom` | 小程序 `icon:set_zoom` |
| `icon.settings` | 小程序 `icon:settings` |
| `icon.shuffle` | 小程序 `icon:shuffle` |
| `icon.skip_next` | 小程序 `icon:skip_next` |
| `icon.skip_previous` | 小程序 `icon:skip_previous` |
| `icon.volume` | 小程序 `icon:volume` |
| `icon.volume_off` | 小程序 `icon:volume_off` |
| `icon.launcher` | 小程序 `icon:launcher` |

---

## 4. 排版、顶栏、底栏、布局、弹窗、单页覆盖与扩展字段

所有字段均与 `HomeThemeConfig.java` 解析器 100% 一致；数值超出范围会自动 clamp，缺省项自动使用默认值。

### 4.1 排版 (`typography`)

| 键名 | 类型 / 范围 | 默认值 | 说明 |
|---|---|---|---|
| `font_scale` | `float` (`0.85~1.25`) | `1.0` | 全局字号倍率 |
| `font_delta_sp` | `int` (`-2~4`) | `0` | 全局字号额外偏移（sp） |
| `line_spacing_dp` | `int` (`0~6`) | `0` | 正文额外行距（dp） |
| `bold_titles` | `bool` | `true` | 标题是否加粗 |
| `font_family` | `"default"` \| `"sans"` \| `"serif"` \| `"monospace"` \| `"custom"` | `"default"` | 字体族 |
| `font_style` | `"normal"` \| `"bold"` \| `"italic"` \| `"bold_italic"` | `"normal"` | 全局字重/斜体样式 |
| `font_asset` | `string` | `""` | 内嵌字体相对路径（如 `"assets/fonts/custom.ttf"` 或 `.otf`）；指定后若 `font_family` 为 `"default"` 会自动切换为 `"custom"` 并启用内嵌字体 |

### 4.2 顶栏 (`topbar`)

| 键名 | 类型 / 范围 | 默认值 | 说明 |
|---|---|---|---|
| `visible` | `bool` | `true` | 是否显示顶栏 |
| `position` | `"top"` \| `"bottom"` | `"top"` | 顶栏停靠位置（支持单手底置） |
| `button_bg` | `bool` | `true` | 顶栏图标按钮是否带常态方块底色；设为 `false` 时无常态底色、仅按下时显现 |
| `title` | `string` | `"旧聊"` | 首页顶栏主标题文字 |
| `title_align` | `"left"` \| `"center"` | `"left"` | 标题对齐方式 |
| `show_status_dot` | `bool` | `true` | 标题旁是否显示在线状态圆点 |
| `show_subtitle` | `bool` | `true` | 标题下是否显示「昵称 · 在线」副标题 |
| `height_dp` | `int` (`40~72`) | `52` | 顶栏高度（dp） |
| `actions` | `string[]` | `["search","notifs","add","refresh"]` | 右侧动作按钮列表及顺序；可选 `"search"`、`"notifs"`、`"add"`、`"refresh"`、`"settings"` |

### 4.3 底部导航栏 (`bottom_nav`)

| 键名 | 类型 / 范围 | 默认值 | 说明 |
|---|---|---|---|
| `visible` | `bool` | `true` | 是否显示底部导航栏 |
| `position` | `"bottom"` \| `"top"` | `"bottom"` | 导航栏停靠位置 |
| `height_dp` | `int` (`44~72`) | `58` | 导航栏高度（dp） |
| `order` | `string[]` | `["chats","contacts","me"]` | Tab 顺序；可选 `"chats"`、`"contacts"`、`"discover"`、`"me"` |
| `labels` | `object` | `{"chats":"消息","contacts":"联系人","discover":"发现","me":"我的"}` | 自定义各 Tab 显示文案 |

### 4.4 全局布局 (`layout`)

| 键名 | 类型 / 范围 | 默认值 | 说明 |
|---|---|---|---|
| `padding_h_dp` | `int` (`0~28`) | `12` | 页面左右内边距（dp） |
| `section_gap_dp` | `int` (`2~24`) | `10` | 区块垂直间距（dp） |
| `card_radius_dp` | `int` (`0~24`) | `8` | 卡片圆角（dp） |
| `card_border_dp` | `int` (`0~3`) | `1` | 卡片描边宽度（dp，0 为无边框） |
| `button_radius_dp` | `int` (`0~24`) | 跟随 `card_radius_dp` | 按钮圆角（dp） |
| `button_style` | `"filled"` \| `"outline"` \| `"soft"` \| `"pill"` \| `"gradient"` | `"filled"` | 主按钮外观风格 |
| `input_radius_dp` | `int` (`0~24`) | 跟随 `card_radius_dp` | 输入框圆角（dp） |
| `show_card_header` | `bool` | `true` | 是否显示会话卡片顶部「全部会话 · N」标题带 |
| `show_dividers` | `bool` | `true` | 是否显示列表分割线 |
| `separate_rows` | `bool` | `false` | 设为 `true` 时每个会话渲染为一张独立卡片行（类 A-chat 样式） |
| `badge_radius_dp` | `int` (`0~12`) | `10` | 会话未读角标圆角（dp，`0` 为直角方块） |
| `compact_rows` | `bool` | `false` | 紧凑列表行高模式 |
| `avatar_size_dp` | `int` (`30~58`) | `44` | 会话/联系人头像尺寸（dp） |
| `avatar_shape` | `"circle"` \| `"rounded"` \| `"square"` \| `"squircle"` \| `"hexagon"` \| `"diamond"` | `"square"` | 头像裁切形状 |
| `sections` | `SectionSpec[]` | `[banner, search, conversations]` | 首页区块显隐与从上到下顺序；可用 `id`：`banner`、`notice`（可配 `text`）、`shortcuts`（可配 `items`：`add_group`/`add_friend`/`profile`/`settings`/`notifs`）、`search`（可配 `hint`）、`filters`、`conversations` |

### 4.5 顶层弹窗配置 (`dialog`)

| 键名 | 类型 / 范围 | 默认值 | 说明 |
|---|---|---|---|
| `position` | `"center"` \| `"bottom"` | `"center"` | 弹窗弹出位置（`bottom` 为底部操作表形态） |
| `radius_dp` | `int` (`0~24`) | 跟随 `card_radius_dp` | 弹窗圆角（dp） |
| `width_ratio` | `float` (`0.72~0.98`) | `0.88` | 弹窗占屏幕宽度比例 |
| `scrim_alpha` | `float` (`0.20~0.90`) | `0.65` | 背景遮罩不透明度 |
| `header_align` | `"left"` \| `"center"` | `"left"` | 弹窗标题对齐方式 |
| `show_icon` | `bool` | `true` | 是否显示弹窗标题图标 |
| `button_layout` | `"right"` \| `"spread"` \| `"stacked"` | `"right"` | 弹窗按钮排布：右对齐 / 均分 / 纵向堆叠 |

### 4.6 单页覆写 (`pages.<page>`) 与扩展表 (`custom`)

`pages` 支持以下 **11 个单页覆写键**：`home`、`chat`、`moments`、`settings`、`contacts`、`me`、`profile`、`group_info`、`notifications`、`login`、`red_packet`。

- **通用单页键**：
  - `colors`：仅对该页生效的局部颜色覆写对象（键名同全局 `colors`）；
  - `topbar`：单页顶栏覆写（`visible`, `position`, `title`, `title_align`, `height_dp`, `show_avatar`, `show_subtitle`, `show_status_dot`, `actions`）；
  - `sections`：单页区块显隐与排序数组（一旦声明，未列出的区块将隐藏）；
  - `notice`：本页顶部自定义文字横幅。
- **各页可用 `sections` 区块 `id` 与扩展布尔键**：
  - `home`：`banner`, `notice`, `shortcuts`, `search`, `filters`, `conversations`
  - `contacts`：`notice`, `requests`, `groups`, `friends`
  - `me`：`notice`, `profile_card`, `stats`, `services`, `auth`
  - `profile`：`notice`, `hero`, `stats`, `checkin`, `scratch`, `tools`；扩展键 `cover_visible` (`bool`)
  - `moments`：扩展键 `cover_visible` (`bool`)
  - `group_info`：`notice`, `hero`, `announce`, `settings`, `members`, `leave`
  - `settings`：`notice`, `display`, `account`, `notify`
  - `login`：`notice`, `brand`, `card`（兼容 `form`）, `server`
  - `notifications`：`tabs`, `list`；扩展键 `show_tabs` (`bool`)
  - `red_packet`：`notice`, `packet`, `claims`
- **`pages.chat` 专属键**：
  - `paper_lines` (`bool`)：是否显示复古信纸横线背景；
  - `bubble_radius_dp` (`int`, `0~24`，缺省跟随 `card_radius_dp`)：消息气泡圆角；
  - `bubble_max_width_dp` (`int`, `160~300`，默认 `228`)：消息气泡最大宽度；
  - `show_msg_avatar` (`bool`，默认 `false`)：聊天消息旁是否显示头像；
  - `show_time` (`bool`，默认 `true`)：是否显示消息时间；
  - `composer_position` (`"bottom"` | `"top"`，默认 `"bottom"`)：输入栏停靠位置；
  - `composer_actions` (`string[]`)：输入栏控件排布顺序，可选 `"plus"`、`"voice"`、`"emoji"`、`"input"`、`"send"`；
  - `input_hint` (`string`)：输入框占位提示文案；
  - `send_text` (`string`)：发送按钮文案。
- **顶层 `custom` 扩展表**：任意键值对（`Map<String, String>`），用于存放作者署名、版本备注或工具链自定义元数据，客户端会保留并透传。

---

## 5. UI 市场发布、在线更新与个性化叠加规则（v1.1）

### 5.1 上架发布与在线更新

- **发布入口与额度**：在客户端「发现 → UI 市场」上传标准 `.zip` 主题包，每人最多同时上架 **20 套**主题（发布冷却 10 秒，被禁言账号不可发布）。服务端严格校验 ZIP 魔数、目录白名单、大小与 `theme.json` 合法性，并自动提取配色摘要与效果简介供市场卡片展示。
- **在线更新推送**：作者更新自己已发布的主题包（传入已有 `theme_id`）时，服务端自动递增 `version`；已安装该主题的用户进入 UI 市场或检查更新（`theme.check_updates`）时，会收到新版本更新提示并可一键覆盖升级。
- **免重传包修改说明**：作者在「UI 市场 → 我的 / 主题详情 → 修改说明」可直接编辑主题名称（**1~40 字**，不可与自己已有主题重名）与作者说明（**0~500 字**，对应 `theme.update_meta`），无需重新上传 ZIP 压缩包。

### 5.2 与本地聊天壁纸 / 红包皮肤的叠加关系

- **本地聊天背景图叠加**：用户在「设置 → 界面 → 聊天背景图」开启自定义壁纸后，系统会自动取当前主题聊天页的 `bg` 底色，按设定浓度（**0%~75%**，默认 25%）生成半透明遮罩层叠在本地壁纸上方，确保主题气泡与时间文字在任意壁纸下依然清晰协调。
- **红包自定义皮肤叠加**：用户启用「红包自定义皮肤」时，仅覆盖聊天页中的红包气泡与红包详情页上半张主卡；详情页下半部分的领取记录列表仍继续跟随当前主题配色渲染。

---

## 6. 完整 `theme.json` 示例（v1.1）

```json
{
  "name": "清风扁平",
  "style": "flat",
  "appearance": "light",
  "colors": {
    "bg": "#F3F5F8",
    "surface": "#FFFFFF",
    "surface_alt": "#EAEFF5",
    "border": "#E5E9F0",
    "dialog_bg": "#FFFFFF",
    "topbar_bg": "#FFFFFF",
    "topbar_gradient_end": "",
    "topbar_text": "#111827",
    "bottom_bar_bg": "#FFFFFF",
    "bottom_bar_border": "#E5E9F0",
    "nav_active": "#2563EB",
    "nav_inactive": "#6B7280",
    "status_bar_bg": "#FFFFFF",
    "nav_bar_bg": "#FFFFFF",
    "text_primary": "#111827",
    "text_secondary": "#6B7280",
    "accent": "#2563EB",
    "card_title_text": "#111827",
    "sender_name_text": "#2563EB",
    "time_text": "#6B7280",
    "button_text": "#FFFFFF",
    "input_bg": "#F3F6FC",
    "input_text": "#111827",
    "composer_bg": "#FFFFFF",
    "panel_bg": "#FFFFFF",
    "bubble_out_bg": "#2563EB",
    "bubble_out_text": "#FFFFFF",
    "bubble_in_bg": "#FFFFFF",
    "bubble_in_text": "#111827",
    "badge_bg": "#EF4444",
    "badge_text": "#FFFFFF",
    "mention_text": "#2563EB",
    "danger": "#DC2626",
    "success": "#10B981",
    "warn": "#D97706",
    "chip_bg": "#EEF3FF",
    "chip_text": "#2563EB",
    "toggle_on": "#2563EB",
    "toggle_off": "#D1D5DB",
    "toggle_thumb": "#FFFFFF",
    "row_pressed": "#EEF3FF"
  },
  "typography": {
    "font_scale": 1.0,
    "font_delta_sp": 0,
    "line_spacing_dp": 2,
    "bold_titles": true,
    "font_family": "default",
    "font_style": "normal",
    "font_asset": "assets/fonts/custom.ttf"
  },
  "topbar": {
    "visible": true,
    "position": "top",
    "button_bg": false,
    "title": "旧聊",
    "title_align": "left",
    "show_status_dot": true,
    "show_subtitle": true,
    "height_dp": 54,
    "actions": ["search", "notifs", "add", "settings"]
  },
  "bottom_nav": {
    "visible": true,
    "position": "bottom",
    "height_dp": 56,
    "order": ["chats", "contacts", "discover", "me"],
    "labels": { "chats": "消息", "contacts": "通讯录", "discover": "发现", "me": "我的" }
  },
  "layout": {
    "padding_h_dp": 14,
    "section_gap_dp": 12,
    "card_radius_dp": 14,
    "card_border_dp": 0,
    "button_radius_dp": 12,
    "button_style": "filled",
    "input_radius_dp": 12,
    "show_card_header": false,
    "show_dividers": true,
    "separate_rows": false,
    "badge_radius_dp": 10,
    "compact_rows": false,
    "avatar_size_dp": 46,
    "avatar_shape": "circle",
    "sections": [
      { "id": "banner", "visible": true },
      { "id": "search", "visible": true, "hint": "搜索会话、好友或消息..." },
      { "id": "conversations", "visible": true }
    ]
  },
  "dialog": {
    "position": "center",
    "radius_dp": 16,
    "width_ratio": 0.86,
    "scrim_alpha": 0.45,
    "header_align": "center",
    "show_icon": false,
    "button_layout": "spread"
  },
  "icons": {
    "nav": {
      "chats": "assets/icons/nav_chats.png",
      "chats.active": "assets/icons/nav_chats_active.png",
      "discover": "assets/icons/nav_discover.png"
    },
    "discover": {
      "moments": "assets/icons/discover_moments.png"
    }
  },
  "pages": {
    "chat": {
      "paper_lines": false,
      "bubble_radius_dp": 16,
      "bubble_max_width_dp": 236,
      "show_msg_avatar": true,
      "show_time": true,
      "composer_position": "bottom",
      "composer_actions": ["voice", "input", "emoji", "plus", "send"],
      "input_hint": "发条消息吧...",
      "send_text": "发送"
    }
  },
  "custom": {
    "author": "your_name",
    "version": "1.0"
  }
}
```
