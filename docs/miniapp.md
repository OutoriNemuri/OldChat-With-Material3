<!-- 本文件由 bootstrap/gen-miniapp-doc.py 生成，请修改 docs/MINIAPP_GUIDE.md 后重新生成 -->
> **给 AI Agent / 开发者**：这是旧聊 Next 小程序的完整开发文档（单文件，可直接整篇放进上下文）。
> - 原文地址：`https://oc.mcl0.cn/miniapp.md`（纯 Markdown，同时兼容 `http://`），网页版：`https://oc.mcl0.cn/miniapp`
> - 示例包下载：`https://oc.mcl0.cn/miniapp/samples/oc.demo.cip`、`oc.lite.cip`、`oc.notes.cip`、`oc.music.cip`；完整源码见文末「附录：示例源码」
> - 交付物：一个 `.cip`（ZIP，`manifest.json` 在包根）。用户在 App「发现 → 小程序 → 右上角 `···` → 导入本地 `.cip` 包」安装，或上架「小程序商店」
> - 文中提到的 `client/...` 路径是旧聊仓库内的路径，外部开发者以本文和附录为准

# 旧聊 Next 小程序开发指南

本文面向人类开发者和 AI 编程助手：只读这一篇就能写出可以在旧聊 Next（Android 客户端）里运行、并能上架「小程序商店」的 Lua 小程序。
文中所有接口都对照客户端源码（`client/app/src/main/java/oldchat/cn/mcl/miniapp/`）核实过；**没写的就是没有**，请不要凭想象调用。

> 给 AI 助手的提示：先看第 15 章「速查表」和第 17 章「常见坑」，再按第 16 章的食谱改写。写完用第 2.5 节的命令打包。
> 示例工程在 `client/miniapps/{demo,lite,music,notes}/`，可以直接抄。

目录：1 概览 · 2 包结构与 manifest · 3 入口与生命周期 · 4 线程模型与 async · 5 单位/颜色/尺寸 · 6 控件（ui） · 7 页面与导航 · 8 弹窗 · 9 app · 10 storage/fs/json · 11 http · 12 oc（旧聊平台） · 13 theme/os/Lua 标准库 · 14 事件、限制、兼容 · 15 速查表 · 16 食谱 · 17 常见坑

---

## 1. 概览

- 小程序是一个 ZIP 包（扩展名 `.cip`）：`manifest.json` + 入口脚本 `main.lua` + 其他 `.lua` 模块 / 资源。
- 脚本运行在内置的 **LuaJ（Lua 5.2 语义）** 里，界面是**原生 Android 控件**（不是 WebView）；用 `ui.xxx{...}` 创建控件树，`return ui.page{...}` 作为首页。
- 全局对象：`ui`（界面，含 2D/GL 画布与内嵌子导航 `ui.navigator`）、`app`（应用/定时器/事件/跨小程序跳转/分享卡片与朋友圈）、`nav`（多级页面栈与结果回传）、`buf`（零拷贝二进制/类型化数组缓冲）、`wasm`（WebAssembly MVP 虚拟机）、`gfx3d`（3D 矩阵数学与批量网格投影）、`storage`（键值存储）、`fs`（私有文件）、`json`、`http`、`ws`、`oc`（旧聊平台能力：会话、消息、好友、RPC）、`theme`（当前主题色）、`os`（时间子集）、`media`、`music`；函数 `print`、`require`、`async`、`await`、`sleep`。
- 每个小程序有独立的 Lua 环境、独立的存储和数据目录；无法访问其他小程序或应用的数据。
- 所有 Lua 代码都在**主线程**执行（见第 4 章），所以界面操作永远安全，但**不能长时间运算**（单次入口 4 秒看门狗）。

---

## 2. 包结构与 manifest

### 2.1 目录

```
my_app.cip                 # 就是 zip，manifest.json 必须在包根
├── manifest.json          # 必需
├── main.lua               # 入口（manifest.entry 可改名），必需
├── util.lua               # 其他模块，用 require("util") 加载
├── lib/helper.lua         # 子目录模块：require("lib.helper")
└── icon.png               # 图标、图片、字体、html、数据文件等任意资源
```

### 2.2 manifest.json

```json
{
  "id": "oc.notes",
  "name": "便签",
  "description": "本地便签",
  "author": "旧聊",
  "version": 1,
  "version_name": "1.0.0",
  "icon": "icon.png",
  "entry": "main.lua"
}
```

| 字段 | 必需 | 规则 |
|---|---|---|
| `id` | 是 | 1–64 位，仅 `a-z 0-9 _ - .`，不能以 `.` 开头，不能含 `..`。上架后不可更改；同 id 视为同一个小程序（升级） |
| `name` | 是 | ≤40 字 |
| `description` | 否 | ≤300 字 |
| `author` | 否 | ≤40 字 |
| `version` | 否 | 正整数，默认 1。**每次发布必须不小于线上版本**，升级时递增 |
| `version_name` | 否 | ≤24 字，展示用；缺省显示 `v<version>` |
| `icon` | 否 | 包内相对路径，png/jpg/jpeg/webp/gif（服务端同时校验文件头魔数）且 ≤512KiB 才会被提取为商店图标（不合格不报错，只是没图标）；兼容旧字段 `icon_url` |
| `entry` | 否 | 入口脚本路径，默认 `main.lua`，必须存在于包内 |
| `theme` | 否 | 自带主题文件（包内路径，如 `theme.json`），格式与「界面主题工作室 / UI 市场」导出的主题 JSON 相同 |
| `theme_mode` | 否 | `"own"` 使用自带主题，`"inherit"` 跟随旧聊当前主题。有 `theme` 时默认 `own`，否则 `inherit` |
| `orientation` | 否 | 预留屏幕方向字段（客户端已解析存储，暂未强制锁定转屏） |

**主题规则**：`inherit` 模式下小程序的控件、弹窗、分段控件等全部跟随用户在旧聊里用的主题（包括从 UI 市场下载的第三方主题、深色模式）；`own` 模式下小程序在前台时整套界面（含宿主弹窗）改用自带主题，离开后恢复。用户可以在右上角胶囊菜单「···」里切换「跟随旧聊 / 小程序自带」，选择会被记住并优先于 manifest；小程序里也可以用 `theme.mode` 读取、`theme.set_mode("own"|"inherit")` 切换（会重新进入小程序）。

- 服务端校验**超长字段直接拒绝而不是截断**；客户端安装时则会截断。其它未知字段被忽略。
- 安装后在 Lua 里可通过 `app.id / app.name / app.version / app.version_name / app.source` 读取（`source` 为 `"local"`、`"store"` 或 `"builtin"`）。

### 2.3 包限制（服务端与客户端一致）

| 项 | 限制 |
|---|---|
| ZIP 本体 | ≤16 MiB |
| 条目数 | ≤1024 |
| 单个文件解压后 | ≤16 MiB |
| 全部解压后 | ≤48 MiB |
| manifest.json | ≤256 KiB（服务端）/ ≤1 MiB（客户端本地导入） |
| 路径 | 不能是绝对路径、含 `..`、反斜杠、NUL，不能有 `a//b`、`./a` 这类不规范写法；包内不能有重复文件 |
| 扩展名白名单 | `lua json txt md csv xml png jpg jpeg webp gif bmp svg ttf otf html htm css js mp3 ogg wav m4a aac mid bin dat wasm obj glsl vert frag`（**没有扩展名的文件也会被拒绝**） |
| 忽略项 | `__MACOSX/`、`.DS_Store` |

也接受「整个文件夹被套了一层顶级目录」的包（该目录内含 manifest.json），安装时会去掉这层前缀；但建议直接把 manifest 放在包根。

- **低内存流式安装（v1.1）**：客户端本地导入与商店下载安装均采用 **8KB 缓冲流式校验与流式解压落盘**，无需将整包或全部条目驻留内存，在 Android 1.6+（16MB 极小堆设备）上也可稳定安装运行。

### 2.4 商店上架规则（摘要）

按 manifest `id` 去重：同作者再传 = 更新；`id` 属于别人 → `MINIAPP_ID_TAKEN`；版本号低于线上 → `MINIAPP_VERSION`（相等允许）；每人最多 100 个 → `MINIAPP_LIMIT`；包无效 → `MINIAPP_INVALID`；被禁言账号不可上架或修改说明（`USER_MUTED`）；上架限流 `FLOOD_WAIT_10`（连发 3 次，每 10 秒恢复 1 次）。服务端只做静态校验，不执行任何脚本。详见 `docs/PROJECT_INFO.md` 的「小程序商店」。

- **免重传包修改作者说明（v1.1 新增）**：已上架的小程序，作者可在「发现 → 小程序 → 商店 → 我的 / 小程序详情 → 修改说明」直接编辑展示名称（1~40 字）与作者说明（0~500 字，对应 RPC `miniapp.update_meta`，参数 `{app_id, name, description}`），即时生效，**无需递增 `version` 重新打包上传 `.cip`**。（注：首次上架或更新上传 `.cip` 时，包内 `manifest.json` 的 `description` 仍建议 ≤300 字，以同时兼容包静态校验。）

### 2.5 打包

示例工程放在 `client/miniapps/<目录>/`，用脚本批量打包到应用 assets（随 APK 内置，首次启动自动安装；用户卸载后不再自动装回）：

```bash
client/tools/pack-miniapps.sh            # 全部
client/tools/pack-miniapps.sh notes      # 只打 notes
```

手工打包任意目录（注意 `cd` 进去，让 manifest 落在包根）：

```bash
cd my_app && zip -X -r -D ../my_app.cip . -x '.DS_Store' '__MACOSX/*'
```

内置包升级规则：assets 里同 id 的包 `version` 大于已安装的内置版本时才会覆盖；已被用户手动导入/商店安装的同 id 不会被覆盖。

---

## 3. 入口与生命周期

### 3.1 入口脚本

`main.lua` 必须返回页面描述（`ui.page{...}`），或返回一个**返回页面的函数**：

```lua
local util = require("util")

return ui.page{
  title = "你好",
  children = {
    ui.text{text = "Hello"},
    ui.button{text = "点我", style = "primary", on_click = function() ui.toast("hi") end},
  },
}
```

入口脚本和 `require` 进来的模块都在**页面创建前**同步执行，4 秒内必须返回。不返回表会显示「小程序运行出错」页（带「重新加载」按钮）。

### 3.2 require

- `require("util")` → 读 `util.lua`；`require("lib.helper")` → `lib/helper.lua`；以 `.lua` 结尾的名字按路径原样读取。
- 模块只执行一次并缓存；模块收到一个参数（模块名）；返回 `nil` 时缓存为 `true`。循环 `require` 会拿到 `true`（防死循环）。
- 只能 require 包内文件；路径不能含 `..`。`dofile` / `loadfile` / `io` / `package.path` 不存在。

### 3.3 运行时与页面的生命周期

一个小程序 = 一个运行时（Lua 全局环境、定时器、事件订阅）+ 一个页面栈。

1. 启动：创建运行时 → 执行入口脚本 → 用返回的描述创建首页（根页面）。
2. 页面栈：`nav.push(...)` 压入新页面，返回键 / 右滑 / `nav.pop()` / `app.back()` 弹出。
3. **所有页面都关闭时运行时销毁**：先发 `"destroy"` 事件，然后清空所有定时器、事件订阅，关闭自己创建的对话框，之后任何回调都不会再触发。
4. 页面描述里的回调：

| 回调 | 时机 |
|---|---|
| `on_resume()` | 页面变为可见（首次显示、从上层页面返回、App 回到前台）；同时发全局 `"resume"` 事件 |
| `on_pause()` | 页面被盖住 / 退到后台；同时发全局 `"pause"` 事件 |
| `on_destroy()` | 该页面被销毁（每个页面各调一次）。此时运行时若已进入销毁流程则不再调用，**重要数据请在输入时就保存，不要只靠它** |
| `on_back()` | 点返回按钮 / 硬件返回键时；**返回 `true` 拦截**，不关页面。右滑返回不走这里（用 `swipe_back = false` 禁止右滑） |
| `on_theme()` | 主题（颜色/夜间模式）变化；同时发 `"theme"` 事件。`theme.*` 已更新，但**已创建的控件颜色不会自动变**，需要的话自己重设 |
| `on_tab(idx, same)` | 底部标签被点击（见 7.1） |
| `on_reach_bottom()` | `children` 模式的页面滚到底部（见 7.1） |

5. **定时器不会随页面暂停**：`app.interval` 会一直跑到运行时销毁，需要省电时在 `on_pause` 里 `app.cancel`，`on_resume` 再开。
6. 出错：脚本抛出的错误会被捕获，写入运行日志（页面右上角「···」→「运行日志」可查看/复制），并最多每 3 秒弹一次「小程序出错：…」提示，同时触发 `"error"` 事件；**不会**让小程序崩溃（入口脚本出错除外，那会显示错误页）。

右上角「胶囊」（`···` ✕）由系统提供：重新进入、运行日志、关于、关闭小程序。页面可用 `capsule = false` 隐藏，但用户仍能用返回键退出。

---

## 4. 线程模型、回调与 async/await

### 4.1 规则

- **主线程优先 + 协程自动切回主线程**：入口脚本、点击回调、定时器、事件与异步回调都在主线程执行；`async` 协程运行在 LuaJ 协程线程，但宿主内置的 `MainPump` 会把**所有 `ui.*` / `nav.*` 控件读写以及 `oc.*` 平台读写自动同步切回主线程执行**，因此你在回调或 `async` 里都可以直接安全改界面，无需加锁。
- **性能提示**：在 `async` 协程里修改多个控件属性时，优先用 `v:set{text = "...", color = "..."}` 一次性批量提交（只做 1 次跨线程往返并抑制中间重复布局），少写连续多行 `v.a = ...; v.b = ...`。
- 代价：**单次入口最多执行 4 秒**。入口 = 一次脚本加载 / 一次回调 / 一次协程恢复；超时抛错「单次执行超过 4 秒，已中断（死循环？耗时任务请拆分或用 async/sleep）」。看门狗每 1024 条 Lua 指令检查一次。长任务请拆成多步，用 `app.delay` / `sleep` 让出时间。
- 耗时 I/O（网络、RPC、选图、相机）由宿主在后台线程完成，结果回到主线程。

### 4.2 两种写法：回调 或 async

凡是「**带可选回调参数**」的接口（`http.*`、`oc.rpc`、`oc.load_messages`、`oc.send_text`、`fs.import`、`app.camera`、`ui.confirm/prompt/choose/menu`……），有两种用法，**效果等价**：

```lua
-- 回调风格：任何地方都能用
http.get("https://httpbin.org/get", function(resp, err)
  if not resp then ui.toast("失败：" .. tostring(err)) return end
  ui.toast("状态 " .. resp.status)
end)

-- async 风格：不传回调，在 async 里直接拿返回值
async(function()
  local resp, err = http.get("https://httpbin.org/get")
  if not resp then ui.toast("失败：" .. tostring(err)) return end
  ui.toast("状态 " .. resp.status)
end)
```

规则：

- `async(fn, ...)` 启动一个协程并**立即开始运行**，运行到第一次「需要等待」的调用时挂起，等结果回来在主线程继续。返回协程对象（没什么用）。
- **在 async 之外**调用这类接口又不传回调，会抛错：「这个调用需要传回调函数，或者放在 async(function() ... end) 里直接取返回值」。
- 在 async 里**照样可以随便调用 UI**（`ui.toast`、改 `v.text`、`nav.push`……），宿主会把它们同步搬到主线程。
- `sleep(ms)`：只能在 async 里，挂起指定毫秒（期间界面照常响应）。
- `await(x)`：`x` 是函数时，调用 `x(callback)` 并等待回调的全部参数作为返回值；`x` 不是函数则原样返回。**不能** `await` 另一个 `async` 的返回值（它不是函数）。适合包装自己的回调式函数：`local a, b = await(function(cb) my_api(cb) end)`。
- 嵌套 `async` 可以；不要用原生 `coroutine.*` 挂起后再调这类接口（那不是 async 协程，会抛错）。
- async 里的错误同样会被捕获、写日志、弹提示，协程终止。
- `pcall` 可以包住 `await`/`sleep`/带 async 的接口（LuaJ 的协程是线程实现，挂起可以穿过 pcall）。

### 4.3 哪些接口会挂起 / 有回调

| 接口 | 回调 / async 返回 |
|---|---|
| `http.request/get/post/download` | `resp, err` |
| `oc.rpc` / `oc.call` | `result, err, code` |
| `oc.load_messages(type,id)` | `ok, err` |
| `oc.load_older(type,id)` | `ok, added, has_more, err` |
| `oc.send_text / send_image / send_voice / send_file` | `ok, err` |
| `oc.send_message{...}` / `oc.share_file{...}` | `ok, sent, err` |
| `oc.oauth(...)` / `oc.pay(...)` | `result, err, code` |
| `oc.recall(type,id,msg_id)` | `ok, err` |
| `oc.upload_image(uri)` | `result, err` |
| `oc.media_url(ref)` | `url, err` |
| `fs.import(uri, path)` | `true` 或 `false, err` |
| `app.camera()` | `uri, err` |
| `app.pick_image()` / `app.pick_file([mime])` | `uri, err, name, size` |
| `app.share_card{...}` / `app.share_moment{...}` | `ok, sent_or_id, err` |
| `app.open_miniapp(...)` | `ok, result, err` |
| `app.request_background([reason])` | `granted`（bool） |
| `nav.push_for_result(page_or_fn[, params])` | `result` |
| `ui.confirm / prompt / choose / action_sheet / menu` | 见第 8 章 |
| `sleep(ms)` | `true` |

注意：`ui.alert`、`ui.dialog`、`ui.toast`、`ui.loading` **不会**等待，调用立即返回。

> 提示：所有 `oc.*` 状态/数据读取与发送方法均已由宿主自动调度回主线程执行，回调风格与 `async` 风格均可安全使用；不过长流程建议优先用 `async`，纯事件响应（如聊天页点击发送）用回调更简洁。

### 4.4 定时与延迟

```lua
local id = app.delay(500, function() ... end)        -- 一次性，返回定时器 id
local tick = app.interval(1000, function(id) ... end) -- 重复，回调参数是定时器 id
app.cancel(id)
app.post(function() ... end)                          -- 下一个主线程循环再执行
```

`app.delay` / `app.interval` 的两个参数可以交换（`app.delay(fn, 500)`）。`app.interval` 的最小间隔 1ms；回调里调用 `app.cancel(自己的id)` 可以停止自己。

---

## 5. 单位、颜色、尺寸、间距

### 5.1 单位

- 尺寸、间距、坐标一律是 **dp**（密度无关像素）；字号是 **sp**（直接写数字，如 `size = 16`）。
- `ui.dp(x)` → 像素整数；`ui.screen()` → `宽dp, 高dp, density`。读取控件尺寸 `v.width / v.height`（dp）或 `v:size()` → `w, h`（控件已布局后才有值）。
- 小于 1px 的非零 dp 会被取整成 1px。

### 5.2 颜色

所有颜色属性（`color`、`bg`、`border_color`、`tint`、canvas 的 `g:color(...)` 等）接受：

| 写法 | 说明 |
|---|---|
| `"#RRGGBB"` / `"#AARRGGBB"` | 十六进制；6 位不透明，8 位含透明度（**AA 在前**） |
| `"#RGB"` / `"#ARGB"` | 简写 |
| 主题色名 | `"accent"`、`"text"`、`"@text2"`（`@` 可有可无） |
| `"transparent"` / `"none"` | 透明 |
| Android 颜色名 | `"red"`、`"white"`、`"gray"` 等（`Color.parseColor`） |
| 数字 | 完整的 `0xAARRGGBB`（**必须带 alpha**，`0xFF0000` 会得到全透明） |

主题色名（均可加 `@`）：

| 名字（别名） | 含义 |
|---|---|
| `bg` | 页面背景 |
| `surface`（`card`） | 卡片/面板背景 |
| `surface_alt` | 次级面板背景 |
| `text`（`text_primary`） | 主文字 |
| `text2`（`text_secondary`） | 次级文字 |
| `hint`（`text_hint`） | 提示文字 |
| `accent`（`primary`） | 强调色 |
| `accent_text`（`on_accent`） | 强调色上的文字 |
| `border` / `divider` | 边框 / 分割线 |
| `danger` / `success` / `warn`（`warning`） | 危险 / 成功 / 警告 |
| `input_bg` / `input_text` | 输入框背景 / 文字 |
| `topbar`（`topbar_bg`） / `topbar_text` | 顶栏 |
| `badge`（`badge_bg`） / `badge_text` | 角标 |
| `bubble_out`（`bubble_out_bg`）/ `bubble_out_text` | 我发的气泡 |
| `bubble_in`（`bubble_in_bg`）/ `bubble_in_text` | 对方的气泡 |
| `dialog_bg` | 对话框背景 |
| `mention` | @提醒文字 |

**推荐用主题色名**，这样自动适配夜间/主题。`theme` 全局表里存的是同样这些颜色的 `"#AARRGGBB"` 字符串（第 13 章）。

`bg` / `background` 还接受**样式名**：`"card"`、`"input"`、`"row"`、`"button"`、`"primary"`、`"danger"`、`"topbar"`、`"tabbar"`、`"bubble_in"`、`"bubble_out"`、`"chip"`（主题化的内置背景），以及 `"none"`/`false`/`nil`（清除背景）。

### 5.3 宽高

`width` / `height` 的值：

| 值 | 含义 |
|---|---|
| 数字 | dp |
| `"match"` / `"fill"` / `"match_parent"` / `"100%"` | 撑满父容器 |
| `"wrap"` / `"wrap_content"` / `"auto"` | 包裹内容 |
| `"48dp"` | 字符串形式的 dp |

默认值：在**纵向容器**里宽度撑满、高度包裹；在**横向容器**（row、hscroll）里宽高都包裹；在 `stack` 里没设 `align` 的子控件宽度撑满、有 `align` 的包裹。用 `weight` 分配剩余空间（纵向容器里作用于高度，横向容器里作用于宽度，且仅当没设对应的 width/height 时）。

### 5.4 边距、内边距、对齐

- `margin`、`padding`：数字（四边相同）、`{垂直, 水平}`（2 个元素）、`{上, 右, 下, 左}`（4 个元素，CSS 顺序）、`{left=, top=, right=, bottom=}`（也可写 `l/t/r/b`，`x`/`y` 同时设左右/上下）。另有 `margin_left/top/right/bottom`、`padding_left/top/right/bottom`。
- `spacing`：容器内子控件之间的间距（对 column/row/scroll/hscroll/card/section 有效；grid 是列间距）。第一个子控件前不加。
- `gravity`：**容器**内子控件的整体对齐（对 column/row 等 `LinearLayout`），或 **文本控件**内文字的对齐。取值 `"left" "right" "top" "bottom" "center" "center_vertical" "center_horizontal"`，可用 `|` 或逗号组合，如 `"right|bottom"`。
- `align`：**本控件在父容器里**的对齐（layout gravity），取值同上。
  - `align`：文字类控件（text/button/input）上是**文字对齐**（`"left"/"center"/"right"`）；其它控件上是在父容器里的对齐。文字类控件要在父容器里对齐请用 `layout_align`。

---

## 6. 界面 ui

### 6.1 创建控件

```lua
local v = ui.text{text = "你好", size = 16, color = "accent"}
local t = ui.text("你好")           -- 字符串简写，等价 {text = "你好"}（对 input 是初始文本，不是 hint）
```

- 创建函数：`ui.column ui.row ui.stack ui.scroll ui.hscroll ui.card ui.section ui.grid ui.text ui.button ui.image ui.icon ui.avatar ui.input ui.checkbox ui.switch ui.radio ui.slider ui.progress ui.loading_view ui.divider ui.spacer ui.segmented ui.select ui.tabs ui.listview ui.canvas ui.gl_canvas ui.navigator ui.lyrics ui.video ui.web ui.cell ui.badge ui.bubble ui.tag`；别名：`vbox/list = column`、`hbox = row`、`frame = stack`、`label = text`。
- 参数是属性表；`children = {...}` 放子控件（`nil` / `false` 的元素跳过，**注意：中间有 `nil` 的表遍历会在第一个空洞处停止**，可选子控件请用 `cond and ui.x{} or false`）。属性按任意顺序应用，**但** `width`、`height`、`size`、`items`、`types`、`style`、`columns`、`min`、`max`、`count`、`orientation`、`render`、`type_of` 会先于其他属性应用（确保图片按真实尺寸采样、列表复用池优先建立）。
- 构造期间（属性应用时）**不会触发** `on_*` 事件；之后程序化修改 `text`/`checked`/`selected`/`value` 等同样**不触发**用户事件（只有用户操作才触发）。
- 未知属性名不会报错，而是作为**自定义字段**挂在控件上（`v.foo = 1` 同理），可用来存状态；但拼错属性名也会静默吞掉，请注意。`on_` 开头的键一律当作事件处理器。
- 控件是 userdata：`v.text = "x"` ≡ `v:set{text = "x"}`；批量改多个属性推荐用 **`v:set{...}`**（内部置 `suppress` 抑制中间重排并在最后统一 `relayout`一次，大幅减少卡顿与跨线程开销）；读取 `v.text`、`v.visible`、`v.width` 等见 6.4。

### 6.2 通用属性（所有控件）

| 属性 | 值 | 说明 |
|---|---|---|
| `id` | string | 标识；`ui.find(id)` / `app.set_text(id, ...)` 按它查找 |
| `data` | 任意 | 自定义数据（`v.data` 读取） |
| `width` `height` | 见 5.3 | |
| `size` | 数字 | avatar/icon/image/spacer：宽高相同（dp）；文本类：字号 sp |
| `weight` | 数字 | 权重（父为线性容器时） |
| `margin` `margin_*` `padding` `padding_*` | 见 5.4 | scroll/hscroll 的 padding 作用于内容区 |
| `align` `gravity` | 见 5.4 | |
| `bg` `background` | 颜色 / 样式名 | 见 5.2 |
| `radius` | dp | 圆角（配合 `bg`；对 image 做圆角裁剪） |
| `border` `border_color` | dp / 颜色 | 描边；只设 `border_color` 时默认 1dp |
| `visible` | bool | `false` = 隐藏且不占位 |
| `visibility` | `"visible"` `"gone"` `"invisible"` | invisible = 隐藏但占位 |
| `alpha` | 0~1 | 透明度 |
| `rotation` | 度 | |
| `scale` | 数字 | 等比缩放 |
| `translation_x` `translation_y` | dp | 平移 |
| `enabled` | bool | 禁用（button/input 会变半透明） |
| `clickable` | bool | |
| `tactile` | true | 加按压动效 |
| `min_width` `min_height` | dp | |
| `spacing` | dp | 容器子间距；grid 为列间距 |
| `row_spacing` | dp | 仅 grid |
| `orientation` | `"horizontal"`/`"row"`/其他=纵向 | 改线性容器方向 |
| `scrollbar` | bool | 显示滚动条 |
| `keep_screen_on` | bool | |

### 6.3 通用事件

处理器写成属性 `on_xxx = function(...) end`，设为 `nil` 可取消。

| 事件 | 参数 | 适用 |
|---|---|---|
| `on_click` | `(v)` | 任何控件（listview 用 `on_item_click`） |
| `on_long_click` | `(v)`；返回 `false` 表示未消费 | 任何控件 |
| `on_touch` | `(e)`，`e = {action = "down"/"move"/"up"/"cancel"/"pointer_down"/"pointer_up"/"other", x, y, pointer_id, pointer_index, count, pointers = {{id, x, y}, ...}}`（dp）；返回 true 表示消费 | 任何控件（API 5+ 多指，API 4 自动回退单指）；canvas / gl_canvas 的 `e` 另有 `width, height, time` |
| `on_change` | 因控件而异，见下 | input checkbox switch radio slider segmented select tabs |
| `on_submit(text)` | 键盘完成/发送/搜索键 | input |
| `on_focus(text)` `on_focus_lost(text)` | | input |
| `on_release(value)` | 松手 | slider |
| `on_scroll(x, y)` `on_reach_bottom(v)` | | scroll / hscroll |
| `on_item_click(item, idx)` `on_item_long_click(item, idx)` `on_reach_top(v)` `on_reach_bottom(v)` `on_scroll_idle(v)` | `on_item_long_click` 一旦绑定固定消费长按事件 | listview |
| `on_draw(g, w, h, dt)` `on_touch(e)` | `dt` 为距上一帧秒数（首帧 0，上限 0.25） | canvas |
| `on_init(gl, w, h)` `on_resize(gl, w, h)` `on_draw(gl, w, h, dt)` `on_touch(e)` | 渲染回调宽高单位 **px**，`on_touch` 坐标单位 **dp** | gl_canvas |
| `on_change(depth)` | 子路由栈深变化 | navigator |
| `on_seek(ms)` | 点击某句歌词跳转 | lyrics |
| `on_url(url)`（返回 true 拦截跳转）`on_load(url)` | | web |

`on_change` 参数：input → `(text)`；checkbox / switch → `(checked)`；radio / segmented / tabs → `(index)`（1 起）；slider → `(value, from_user)`；select → `(index, text)`。

### 6.4 通用方法（用冒号调用）与可读属性

```lua
v:set{text = "x", visible = false}   -- 批量设置，返回 v
v:get("text")                          -- 等价 v.text
```

| 方法 | 说明 |
|---|---|
| `v:add(child[, index])` | 添加子控件（index 1 起，缺省追加），返回 child；会先把 child 从原父容器摘下。对 `navigator` 等价调用 `push(child)`；`tabs` 不能 add（用 `items`），非容器会抛错 |
| `v:remove(child \| index)` | 移除子控件；`v:remove()` 无参 = 把自己从父容器摘掉；`v:remove_self()` 同 |
| `v:clear()` | 清空子控件 |
| `v:child(i)` / `v:children()` | 取第 i 个子控件 / 子控件数组 |
| `v:find(id)` | 在子树里按 id 找 |
| `v:parent()` | 最近的上层控件 |
| `v:show()` `v:hide()` `v:toggle()` | 显示 / 隐藏（hide = GONE）；toggle 返回切换后的可见性 |
| `v:focus([show_keyboard=true])` `v:blur()` | 输入框焦点 / 收键盘 |
| `v:click()` | 程序触发点击 |
| `v:invalidate()`（`v:redraw()`） | 重绘（canvas 用） |
| `v:request_frame()` | 按帧刷新：`canvas` 走垂直同步（API 16+ `postInvalidateOnAnimation`），`gl_canvas` 请求渲染一帧，其余控件回退 `invalidate()` |
| `v:post(fn)` | 在该控件下一次布局后执行 fn |
| `v:size()` | `w, h`（dp） |
| `v:position()` | 屏幕坐标 `x, y`（dp） |
| `v:animate(props[, on_end])` | 属性动画，见 6.9 |
| `v:scroll_to(...)` | listview：`scroll_to(index[, smooth])`；scroll/hscroll 等：`scroll_to(x, y[, smooth])`（dp；注：`smooth` 仅对 `scroll` 有效，`hscroll` 始终瞬间滚动） |
| `v:scroll_to_bottom([smooth])` `v:scroll_to_top()` | listview / scroll / hscroll |
| `v:refresh()` | listview：数据表原地修改后刷新 |
| `v:set_items(items)` | listview：等价 `v.items = items` |
| `v:prepend_keep(n)` | listview：头部新增了 n 条后保持当前可见位置 |
| `v:first_visible()` `v:last_visible()` | listview：可见的第一/最后一项下标（1 起） |
| `v:at_bottom()` | listview：是否停在底部 |
| `v:append(text)` | 文本控件追加文字 |
| `v:insert(text)` | input：在光标处插入 |
| `v:select_all()` | input：全选 |
| `v:select(i[, fire=true])` | tabs / segmented / select / radio：选中第 i 项；`fire=false` 不触发 on_change |
| `v:load(url)` `v:eval(js)` `v:go_back()` | web；`go_back()` 返回是否成功回退 |

> ⚠ 属性名与方法名冲突时**读取返回方法**：`v.size`、`v.select`、`v.add`、`v.remove`、`v.find`、`v.get`、`v.set`、`v.show`、`v.hide`、`v.click`、`v.focus`、`v.load`、`v.post`、`v.refresh`、`v.child`、`v.children`、`v.parent`、`v.append`、`v.insert`、`v.toggle`、`v.animate` 取到的是函数。**赋值**（`v.size = 20`）仍是设置属性。

可读属性：`id` `kind`（如 `"text"`）`data` `visible` `enabled` `width` `height`（dp）`scroll_x` `scroll_y` `focused`；文本类 `text` `hint`；checkbox / switch `checked`；slider `value`（含 min/step 换算）；progress `value`；tabs / radio / segmented / select `selected`（radio 未选返回 0；select 未选为 `nil`/0）；select `text`（当前显示的文字）；cell `title`；listview `items` `count`；任意容器 `count`（子控件数）；以及所有自定义字段和 `label`（bubble）、`title_view` `subtitle_view` `value_view` `badge_view` `image_view`（cell）。

### 6.5 控件详解

#### 容器

| 控件 | 说明 | 专有属性 |
|---|---|---|
| `column` | 纵向线性容器 | |
| `row` | 横向线性容器，子控件默认垂直居中 | |
| `stack` | 叠放（FrameLayout），子控件用 `align` 定位 | |
| `scroll` | 纵向滚动容器（内容是一个纵向 column，`children`/`padding`/`spacing`/`gravity` 作用于内容） | `on_scroll`、`on_reach_bottom`（距底部不足 1/4 屏时在「进入」那一刻触发一次） |
| `hscroll` | 横向滚动容器 | 同上 |
| `card` | 纵向容器，带主题卡片背景和 12dp 内边距 | |
| `section` | 带标题的分组卡片 | `title` 标题，`right` 标题右侧文字；`children` 放在内容区 |
| `grid` | 等宽网格 | `columns`（默认 3）、`spacing`（列间距）、`row_spacing`（缺省同 spacing）；子控件宽度由网格决定，高度可设 `height`，否则取内容 |

#### text（`label`）

| 属性 | 说明 |
|---|---|
| `text` | 文字（`nil` = 空）。数字会转成字符串 |
| `html` | 字符串：按 HTML 解析并显示（支持 `<b> <i> <u> <font color> <br>` 等 Android 支持的标签）；`true`：此后设置 `text` 也按 HTML 解析 |
| `size`（`text_size`） | 字号 sp，默认 15 |
| `color`（`text_color`） | 颜色，默认主题主文字色 |
| `bold` `italic` `underline` `strike` `shadow` | bool（注：单独设 `italic = true` 会覆盖 `bold` 的字体样式标志，两者同时设置时请留意） |
| `center` | `true` = 文字水平垂直居中（`gravity="center"`） |
| `gravity` | 文字对齐 |
| `lines` / `min_lines` / `max_lines` | 行数；`max_lines` 会同时启用末尾省略 |
| `single_line` | 单行 |
| `ellipsize` | `"end"` `"start"` `"middle"` `"marquee"`（跑马灯，自动单行）`"none"` |
| `line_spacing` | 额外行距 dp |
| `selectable` | 可长按选择复制（长文本/大列表慎开，避免 `DynamicLayout` 测量卡顿） |
| `font` | `"sans"` `"mono"` `"serif"` 或包内 .ttf/.otf 路径 |
| `hint` `hint_color` | （主要给 input） |

#### button

文本控件的变体，可点击，最小高度 38dp。`text`、`style`（创建时指定，也可事后 `v.style = ...`）：`"default"`、`"primary"`（强调）、`"danger"`、`"flat"`（`"link"`、`"text"` 同义，无背景的强调色文字）。`on_click`、`on_long_click`；`enabled = false` 置灰。

#### image

| 属性 | 说明 |
|---|---|
| `src`（`url`、`image`） | 来源：`http(s)://` 或 `ocmedia://` 网络图（自动缓存，按 `max(96, max(w, h))` px 采样，未设宽高默认 720px）；包内相对路径（如 `"assets/a.png"`）；`"data/xxx.png"` 小程序私有数据目录里的文件（本地位图按 `max(屏宽, 720)*2` 降采样并缓存于 12 MiB LRU）；`file://…`、`content://…`；`"icon:chat"` 内置图标；`"slot:<槽位键名>"` 主题图标槽位（见下方 icon 说明） |
| `fit`（字符串 `scale`） | `"crop"`（默认，铺满裁剪）、`"fit"`/`"contain"`（完整显示）、`"fill"`/`"stretch"`（拉伸）、`"center"`（注：`scale` 传**数字**时表示通用等比缩放，裁剪方式推荐一律写 `fit`） |
| `tint`（`color`） | 着色；`"none"` 清除 |
| `blur` | 柔化模糊 0~100（`true` = 60），适合做封面模糊背景；对之后加载的图片生效 |
| `radius` | 圆角（大列表高频复用图建议慎用，老机型会切软件层裁剪） |
| `width` `height` | 建议同时显式指定宽高（宿主自动关闭 `adjustViewBounds` 并优先按准确尺寸解码，加载不抖动） |

#### icon

`name`（`src`/`icon` 同义）：内置图标名，列表：`arrow_back bell camera chat check chevron_right contacts copy disc emoji file heart heart_outline home mic more my pause play plus red_packet refresh repeat reply search send set_devices set_info set_zoom settings shuffle skip_next skip_previous volume volume_off launcher`（`ui.icons()` 返回这个列表）。`color`/`tint` 着色（默认主题文字色），`size` 默认 22dp。

**主题图标槽位 `slot:`（共 159 个）**：`icon` 的 `name`/`src` 与 `image` 的 `src` 还可写 `"slot:<槽位键名>"`（如 `"slot:topbar.back"`、`"slot:discover.miniapps"`、`"slot:chat.send"`，以及新增的 `"slot:nav.chats.active"`、`"slot:contacts.search"`、`"slot:moments.post"`、`"slot:me.client_review"`、`"slot:chat.miniapp_mark"`、`"slot:menu.miniapp_share"` 等），引用旧聊「界面主题工作室 → 图标」里登记的任意槽位（宿主共登记 **159 个** 图标槽位）：用户/主题包给该槽位设了自定义图时显示自定义图（不着色、保留原色），否则显示该槽位的默认图标。这样小程序的图标会跟随用户的主题一起换。内置图标名（`"heart"`、`"icon:heart"`）同样对应槽位 `icon.<名字>`，也可被主题替换。完整槽位键名列表见官网主题规范页 `https://oc.mcl0.cn/theme-spec`；未登记的键名不显示。

#### avatar

圆形/方形头像，默认 40dp。`src`（同 image 的来源）、`size`、`shape`（`"square"` `"rounded"` `"circle"` `"squircle"` `"hexagon"` `"diamond"`，缺省跟随主题）。`src = ""` 会清空图片。

#### input

文本输入框，默认单行。

| 属性 | 说明 |
|---|---|
| `text` | 内容（赋值不触发事件；读取 `v.text`） |
| `hint` `hint_color` | 提示 |
| `single_line` | `false` = 多行（无显式高度时最少 3 行，顶部对齐） |
| `input_type` | `"text"`（默认）`"password"` `"number"` `"decimal"` `"email"` `"phone"` `"uri"`/`"url"` `"multiline"` |
| `max_length` | 最大字符数，0 = 不限 |
| `ime` | 键盘动作键：`"done"`（默认）`"send"` `"search"` `"next"` `"go"` |
| 事件 | `on_change(text)` `on_submit(text)` `on_focus(text)` `on_focus_lost(text)` |

`on_submit` 仅在设置了该处理器时才拦截动作键。

#### checkbox / switch / radio

- `checkbox`：`text`、`checked`；`on_change(checked)`；读 `v.checked`。
- `switch`：开关，`checked`；`on_change(checked)`；读 `v.checked`。默认宽度会撑满，放进 `row` 里（宽度包裹）使用最合适。
- `radio`：单选组，`items = {"a","b"}`、`selected`（1 起，0 或越界 = 清除选中）、`horizontal = true`；`on_change(index)`（只在选中某项时触发）；读 `v.selected`（未选为 0）。

#### slider / progress / loading_view

- `slider`：`min`（默认 0）、`max`（默认 100）、`step`（默认 1）、`value`；`on_change(value, true)`（仅用户拖动时）、`on_release(value)`；读 `v.value`。⚠ 设置 `step` 之后才能正确换算 `value`：**同时给 `step` 和 `value` 时属性应用顺序不确定**，请创建后再单独 `v.value = x`。
- `progress`：水平进度条，高度默认 6dp，`value`、`max`（默认 100）、`indeterminate`。
- `loading_view`：转圈。`size = "large"` 大圈，默认小圈。（注意它不是 `ui.loading`，后者是弹出式的加载框。）

#### divider / spacer

- `divider`：分割线（0.6dp，主题分割色）。`vertical = true` 竖线（高度撑满）。
- `spacer`：空白。没有 `width`/`height`/`size` 时 `weight = 1`（把后面的控件推到末尾）；否则就是指定大小的空白。

#### segmented / select / tabs

- `segmented`：分段按钮，`items = {"日","周","月"}`、`selected`（1 起）；`on_change(index)`；`v:select(i, fire)`。
- `select`：下拉选择（点击弹出列表），`items`、`selected`（1 起，0 = 未选）、`hint`（未选时显示）、`title`（弹窗标题，默认「请选择」）、`size`（字号 sp，默认 15）、`color`；`on_change(index, text)`；读 `v.selected`、`v.text`。
- `tabs`：顶部标签 + 页面。`items = {{title = "A", view = 控件}, ...}`、`selected`；**必须给 `height`**（页面区域撑满剩余高度）；`on_change(index)`；读 `v.selected`；`v:select(i)`。不能 `add` 子控件。
  （页面级的**底部**标签栏见 7.1 的 `tabs`。）

#### cell（设置项行）

图标 + 标题 / 副标题 + 右侧值 + 箭头 + 角标。

| 属性 | 说明 |
|---|---|
| `title` `subtitle`（`sub`） `value` | 标题 / 副标题 / 右侧值（可后续赋值修改） |
| `icon` | 内置图标名（见 icon 列表）；`icon_bg`：`"primary"`（默认）`"danger"` `"plain"` |
| `image` | 头像图片地址（与 `icon` 二选一，优先 image） |
| `badge` | 角标数字（创建时 >0 才显示；之后 `cell.badge = n` 更新） |
| `chevron` | 是否显示箭头；缺省：有 `on_click` 就显示 |
| `on_click` | 点击 |

#### badge / tag

- `badge`：未读角标，`count`（>99 显示 `99+`），`count <= 0` 时自动隐藏。
- `tag`：小标签，`text`、`gold = true` 金色。

#### bubble（聊天气泡）

`mine`（`true` = 我发的样式）、`text`（创建时指定，内部生成一个文本控件，可通过 `bubble.label` 取到）。⚠ 创建之后改文字要用 `bubble.label.text = "..."`（直接 `bubble.text = ...` 不会更新）。气泡是纵向容器，也可 `bubble:add(...)` 放别的控件，宽度包裹内容。

#### web

内嵌 WebView（JS、DOM storage 开启；在宿主 `targetSdkVersion 34` 下已显式开启 `setAllowFileAccess(true)` 支持加载包内 `file://` 资源，并在 API 16+ 禁用 `AllowFileAccessFromFileURLs` / `AllowUniversalAccessFromFileURLs` 防跨域读私有目录）。`url`（`http(s)://`/`file://`/`data:`/`about:` 或**包内相对路径**；访问私有数据目录文件需先通过 `fs.path("...")` 获取 `file://` URI，不要直接传 `"data/..."`）、`html`（HTML 字符串，base 为包目录，可引用包内资源）；默认高度撑满，通常需要显式 `height`。事件 `on_url(url)`（返回 true 拦截跳转）、`on_load(url)`；方法 `load/eval/go_back`。

#### navigator（局部子路由容器）

页面内的嵌套视图栈容器，自动参与宿主系统返回拦截链（详见附 2）。属性：`root`（初始根视图）、`animate`（默认 `true`，可读可写）；事件 `on_change(depth)`；方法：`push(v)`、`pop()`、`replace(v)`、`pop_to_root()`、`can_pop()`、`depth()`（调用 `nav_view:add(v)` 等价 `push(v)`）。

#### gl_canvas（OpenGL ES 2.0 硬件画布）

原生硬件加速 3D/Shader 视图（Android 2.2+ / API 8+，低版本自动降级显示提示文本，详见附 3）。默认高度 `240dp`；属性 `fps`（`0~120`，默认 60，可读可写；设 `0` 为按需渲染，配合 `v:request_frame()` 刷新）；回调：`on_init(gl, w, h)`、`on_resize(gl, w, h)`、`on_draw(gl, w, h, dt)`（注意这三个回调的 `w, h` 单位为 **px**）、`on_touch(e)`（`x, y, width, height` 单位为 **dp**）。

#### lyrics（原生同步歌词）

默认高度撑满（`-1`），默认自动跟随 `music` 播放进度，支持 LRC / 网易云 YRC 逐词歌词、翻译（支持 `translation` 或别名 `tlyric`）与罗马音，详见文末「附：music 与 ui.lyrics」。

#### video（原生视频播放器）

内嵌双轨视频播放控件（兼容 Android 1.6+ / API 4~36，API 14+ 硬加速使用 `TextureView`，低版本自动走 `SurfaceView`），内置本地边下边播 Range 缓存代理，支持 `http(s)://` 与 `ocmedia://` 地址，默认高度 `200dp`，页面销毁时自动释放解码器。

- 属性（构造与动态读写）：`url`（视频地址）、`poster`（封面图 URL）、`autoplay`（是否自动播放，默认 `false`）、`loop`（是否循环，默认 `false`）、`muted`（是否静音，默认 `false`）、`controls`（是否显示底部控制条与全屏按钮，默认 `true`）。
- 回调：`on_ready(dur_ms, w, h)`、`on_end()`、`on_error(msg)`。
- 方法：`v:play()`、`v:pause()`、`v:seek(ms)`、`v:set_url(url)`、`v:set_muted(bool)`、`v:is_playing()`、`v:duration()`、`v:position()`（返回当前播放位置毫秒）、`v:fullscreen()`（跳转到全屏视频播放页）。

### 6.6 listview（虚拟化列表）

```lua
local lv = ui.listview{
  weight = 1,                       -- 在 column 里占满剩余高度
  types = 2,                        -- 行类型数，必须在创建时给
  items = items,                    -- 普通 Lua 数组表
  type_of = function(item, idx) return item.kind end,   -- 1..types
  render = function(item, idx, old) ... return view end, -- 返回控件
  on_item_click = function(item, idx) end,
  on_item_long_click = function(item, idx) end,
  on_reach_top = function() end,
  on_reach_bottom = function() end,
  divider = true,
}
```

| 属性 | 说明 |
|---|---|
| `items` | 数据数组；赋值（`lv.items = t`）立即刷新；原地修改后调 `lv:refresh()` |
| `count` | 没有 `items` 时的行数（`render` 只收到下标：item 为下标） |
| `render(item, idx, old)` | 返回控件。`old` 是**同类型**可复用的旧行控件（可能为 nil）：返回 `old` 并更新内容即可复用，也可每次新建。行高默认包裹内容，行宽撑满。返回非控件时按文本显示 |
| `types` / `type_of(item, idx)` | 多种行样式；`type_of` 必须返回 1..types（越界当 1）。每种类型有独立复用池，**复用时 `old` 一定与当前类型同结构** |
| `stack_from_bottom` | 内容少时贴底（聊天） |
| `auto_scroll` | `true`/`"normal"`：已在底部时新增数据自动滚到底；`"always"`；`false`/`"off"` 关闭 |
| `divider` | `true` 或**字符串颜色**（如 `"#DDDDDD"` / `"divider"`；传数字色值会回退主题默认分割色）：行间分割线 |
| `selector` | `true`：按下高亮（注意：已开启后再设 `false` 无法清除） |
| `fast_scroll` | 快速滚动条 |

- 事件：`on_item_click(item, idx)`、`on_item_long_click(item, idx)`（只要绑定即固定消费长按事件，不会透传）、`on_reach_top(v)`（滑到顶，进入顶部那一刻触发一次，离开后重置）、`on_reach_bottom(v)`、`on_scroll_idle(v)`、`on_scroll(first, visible_count, total)`（first 从 1 开始）。
- ⚠ 内容不足一屏时，`on_reach_top` / `on_reach_bottom` 在首次布局就会触发，自己要有「正在加载 / 没有更多」标志位。
- 方法：`refresh` `set_items` `prepend_keep(n)` `scroll_to(i[,smooth])` `scroll_to_bottom([smooth])` `scroll_to_top` `first_visible` `last_visible` `at_bottom`。
- **头部插入保持位置**：先更新 `lv.items`（或原地插入），**在同一次回调里**立刻调用 `lv:prepend_keep(新增条数)`，不要中间让出（`sleep` / 等待回调）。
- 列表行里创建的控件事件照常工作（`on_click` 等），但 `ui.find`/`v:find` 不会进入 listview 内部。
- **性能与复用优化**：宿主已在复用行时跳过重复创建 `AbsListView.LayoutParams`，且在快速惯性滑动（fling）期间自动暂停列表网络图加载；请务必利用 `old` 参数复用旧行控件，并在更新多个子控件属性时用 `v:set{...}` 批处理；行里不要嵌套 `listview` / `scroll`。

### 6.7 canvas（自绘画布）

```lua
local cv = ui.canvas{
  height = 300,                        -- 默认 200dp，宽度撑满
  fps = 0,                             -- 0~120，>0 时自动按帧驱动 on_draw；0 为按需刷新
  on_draw = function(g, w, h, dt)      -- w、h 是画布 dp 尺寸；dt 为帧间隔秒数（首帧 0，上限 0.25）
    g:clear("surface_alt")
    g:fill("accent"); g:circle(w / 2, h / 2, 30)
  end,
  on_touch = function(e)               -- e.action: down/move/up/cancel/other
    -- e.x, e.y, e.width, e.height, e.time
    cv:request_frame()                 -- 或 cv:invalidate() 请求重绘
    return true                        -- 返回 true 或不返回 = 消费事件
  end,
}
```

`on_draw` 在每次需要重绘时被调用，**画笔状态每次重置**（黑色、填充、抗锯齿、字号 14）。`g` 只能在 `on_draw` 内使用。所有坐标/尺寸单位 dp；`g:xxx(...)` 与 `g.xxx(...)` 两种调用都行。

| 方法 | 说明 |
|---|---|
| `g:color(c)` | 设置当前颜色（同时用于文字） |
| `g:alpha(a)` | 0~1 透明度。⚠ 先 `color`/`fill`/`stroke(…, c)` 再 `alpha`，因为设置颜色会重置透明度为颜色自带的 alpha |
| `g:fill([c])` | 切换为填充样式，可同时设颜色 |
| `g:stroke([width=1[, c]])` | 切换为描边样式，设线宽与颜色 |
| `g:line_cap("butt"/"round"/"square")` | 线端样式 |
| `g:clear(c)` | 用颜色铺满整个画布 |
| `g:rect(x, y, w, h[, r])` | 矩形，`r` 圆角半径 |
| `g:circle(cx, cy, r)` | 圆 |
| `g:oval(x, y, w, h)` | 椭圆（外接矩形） |
| `g:arc(x, y, w, h, start, sweep[, use_center=false])` | 圆弧 / 扇形，角度（度），0 = 3 点钟方向，顺时针为正 |
| `g:line(x1, y1, x2, y2)` | 直线（总是按描边绘制，线宽至少 1） |
| `g:poly({x1,y1,x2,y2,...}[, close=true])` | 多边形/折线，按当前样式（填充或描边） |
| `g:text(s, x, y[, size=14[, align="left"[, bold=false]]])` | 文字；**y 是文字顶部**；align `left/center/right`（x 是锚点） |
| `g:measure(s[, size=14])` | 返回 `宽, 高` |
| `g:image(src, x, y[, w, h])` | 绘制图片，src 同 image 控件的来源（网络图异步加载，加载完自动重绘）；w/h 缺省为原图 dp 尺寸 |
| `g:triangles(proj[, image])` / `g:triangles(xy, colors, uvs, indices, image)` | 批量绘制三角形网格（底层直调 `Canvas.drawVertices`，支持 `gfx3d.project_mesh` 返回结果及可选 `BitmapShader` 贴图，详见附 3） |
| `g:save()` `g:restore()` | 保存 / 恢复变换（成对使用） |
| `g:translate(dx, dy)` `g:rotate(deg[, cx, cy])` `g:scale(sx[, sy])` | 变换 |
| `g:size()` | `w, h` |

动画循环：可直接设置 `fps = 60` 自动驱动 `on_draw(g, w, h, dt)`，也可用 `app.interval(33, function() update(); cv:request_frame() end)`（见食谱 16.5）。

### 6.8 其它

- `ui.find(id)` → 当前页面（再往下层页面）里第一个该 id 的控件或 nil。`ui.is_view(x)` → 是否控件。
- 控件树是**一次性**的：一个控件只能挂在一个父容器下；`add` 会自动从旧父容器摘下。
- 页面里的控件在页面销毁后不要再使用。

### 6.9 动画

```lua
v:animate({x = 80, alpha = 0.5, duration = 300, ease = "overshoot"}, function(v) ... end)
v:animate{scale = 1.2, on_end = function() end}      -- 回调也可以写在表里
```

| 键 | 说明 |
|---|---|
| `alpha` | 目标透明度 |
| `x` `y` | 目标平移（dp，相对布局位置，不是累加） |
| `scale` `scale_x` `scale_y` | 目标缩放 |
| `rotation` | 目标角度（度） |
| `duration` | 毫秒，默认 250 |
| `delay` | 毫秒，默认 0 |
| `ease` | `"decelerate"`（默认）`"linear"` `"accelerate"` `"bounce"` `"overshoot"` |
| `on_end` | 结束回调（也可作为第二个参数传入），参数是该控件 |

在 async 里用 `sleep(duration)` 串联多段动画。

---

## 7. 页面与导航

### 7.1 页面描述 `ui.page{...}`

```lua
return ui.page{
  title = "标题", subtitle = "副标题",
  actions = {{icon = "plus", on_click = function() end}, {text = "导出", on_click = function() end}},
  children = {...},          -- 或 body = 控件 / tabs = {...}
}
```

| 字段 | 说明 |
|---|---|
| `title` | 顶栏标题，默认小程序名 |
| `subtitle` | 顶栏副标题 |
| `actions` | 顶栏右侧按钮 `{{icon="名字", text="文字", on_click=fn}, ...}`；`icon` 是内置图标名，不存在时回退用 `text` |
| `topbar` | `false` = 不显示顶栏（胶囊悬浮在右上角） |
| `back` | `false` = 顶栏不显示返回按钮 |
| `capsule` | `false` = 不显示右上角「··· ✕」胶囊 |
| `bg` | 页面背景色 |
| **内容（三选一）** | |
| `body` | 单个控件，**铺满**内容区（不自带滚动/内边距），适合 listview、自己写布局 |
| `children` | 控件数组，放进一个**可滚动的纵向列**；`padding`（默认 12）、`spacing`（默认 8）、`gravity`、`scroll = false` 关闭滚动；滚动时 `on_reach_bottom` 在到底时触发 |
| `tabs` | 底部标签栏：`{{title="消息", icon="chat", view=控件}, ...}`；每个 `view` 铺满内容区，切换只是显隐；`selected`（默认 1）；`on_tab(idx, same)`；此时 `body`/`children` 被忽略 |
| `bottom` | 固定在内容下方的控件（如聊天输入栏），可与 body/children 同时用 |
| **回调** | `on_resume` `on_pause` `on_destroy` `on_back` `on_theme` `on_tab` `on_reach_bottom`（见 3.3） |
| `swipe_back` | `false` = 禁用右滑返回 |

- 标签页里的每个 `view` 通常是 `ui.scroll{...}`、`ui.column{...}` 或 `ui.listview{...}`。
- 同一个控件不能同时出现在两个位置。
- 页面描述表本身会原样保留，`nav.current()` 返回它。

### 7.2 nav

| 函数 | 说明 |
|---|---|
| `nav.push(page_or_fn, ...)` | 压入新页面。传函数时调用 `fn(...)`（额外参数传给它）得到页面再压入——**该函数在新页面创建、挂载之前同步执行**，里面不要调用 `nav.set_title/set_actions/set_tab_badge`（它们作用于「当前最上层页面」，此时还是旧页面）。返回页面表 |
| `nav.push_for_result(page_or_fn[, params][, cb])` | 压入子页面并等待其通过 `nav.pop(..., result)` 回传结果（支持回调或 `async` 中 `await`） |
| `nav.replace(page_or_fn, ...)` | 用新页面替换当前最上层页面（无退出动画） |
| `nav.pop([n[, result]])` / `nav.pop(result)` | 弹出 n 个页面（默认 1），可选附带回传给上层的结果 `result`；栈空则小程序结束（或已开后台权限时转后台） |
| `nav.can_pop()` | 当前页面栈是否可继续回退（`depth > 1`） |
| `nav.pop_to_root([result])` | 回到根页面，可选传回 `result` |
| `nav.close([result])` | 关闭整个小程序（`app.close([result])` / `app.exit([result])` 同） |
| `nav.depth()` | 页面栈深度（根页面 = 1）；用来判断「我的页面是否在最上层」 |
| `nav.current()` | 最上层页面的描述表 |
| `nav.set_title(title[, subtitle])` | 改最上层页面标题；**`title` 必须传**（传 `nil` 会变成空标题）；`subtitle` 缺省/`nil` 时不改副标题 |
| `nav.set_actions(list)` | 重设最上层页面的顶栏按钮 |
| `nav.select_tab(i)` | 切换最上层页面的底部标签（不触发 `on_tab`） |
| `nav.set_tab_badge(i, count)` | 设置最上层页面第 i 个底部标签的角标（0 隐藏，>99 显示 99+） |

其它：`app.back()` 关闭最上层页面；`app.reload()` 关闭并重新进入小程序；`app.close()` 关闭小程序。

---

## 8. 弹窗

| 函数 | 说明 |
|---|---|
| `ui.toast(text)` | 提示（`app.toast` 同） |
| `ui.alert(...)` | 单按钮提示，**不等待**。写法：`ui.alert(msg[, on_close])`、`ui.alert(title, msg[, on_close])`、`ui.alert{title=, message=, on_close=}` |
| `ui.confirm(...)` | 确认框。写法：`ui.confirm(title, msg[, cb])`、`ui.confirm{title=, message=, ok="确定", cancel="取消", danger=false}`（简写 `ui.confirm(msg, cb)` 时标题与正文会同时显示 `msg`，建议显式传标题）。回调 / async 返回 `true`（确定）或 `false`（取消 / 点外部关闭） |
| `ui.prompt(...)` | 输入框。支持三种写法：单回调简写 `ui.prompt(cb)`（直接弹出默认标题「输入」的输入框）、位置参数 `ui.prompt(title[, hint[, text[, cb]]])`（回调 `cb` 可放在任意末尾位置，引擎自动识别函数参数，如 `ui.prompt("请输入", cb)`）以及表写法 `ui.prompt{title=, hint=, text=, max_length=, input_type="text"/"number"/"password", multiline=false, lines=4, message=, ok=}`（也可追加回调参数）。返回输入的文本（已去掉首尾空白，**可能是空串 `""`，空串在 Lua 里是真值**），取消返回 `nil` |
| `ui.choose(...)`（`ui.action_sheet`） | 列表单选。写法：`ui.choose(title, items[, cb])`、`ui.choose(items[, cb])`、`ui.choose{title=, items=, selected=}`（`selected` 1 起，预选项）。选中时返回 **`index, text`**（1 起下标与对应文字），取消返回 `nil` |
| `ui.menu([anchor,] items[, cb])` | 弹出菜单。`anchor` 是控件（菜单挂在它旁边；省略则挂在页面上）；`items` 的元素是字符串或 `{text=, icon=, danger=}`。返回下标（1 起），点外部取消返回 `nil` |
| `ui.dialog{...}` | 自定义对话框，**不等待**。字段：`title`、`message`、`view`（任意控件）、`buttons = {{text=, style="primary"/"danger"/"default", on_click=fn}, ...}`（最多 3 个：第一个是「取消」位、最后一个是主按钮、中间是中性按钮；点击后总会关闭对话框）、`cancelable`（默认 true）、`on_dismiss`。返回句柄 `{dismiss(), close(), is_showing()}`（用点调用即可） |
| `ui.loading(text)` | 显示不可取消的加载框；`ui.loading(false)` 或 `ui.loading()` 关闭 |
| `ui.hide_keyboard()` | 收起软键盘 |

- `confirm/prompt/choose/menu` 的回调**总是恰好调用一次**（取消时参数为 `false` / `nil`），所以回调里必须处理取消。
- 返回值形式见 4.2：不传回调要在 `async` 里。

---

## 9. app

### 属性
`app.id` `app.name` `app.version`（整数）`app.version_name`（字符串）`app.source`、`app.launch`（进入参数，见 9.1）。

### 函数

| 函数 | 说明 |
|---|---|
| `app.toast(text)` | 提示 |
| `app.log(...)` | 写运行日志，参数用空格连接，表会被编码成 JSON（`print(...)` 用制表符连接）。日志最多保留 400 行，可在「···→运行日志」查看 |
| `app.back()` / `app.close([result])` / `app.exit([result])` / `app.reload()` | 见 7.2 与附 2；`close` 与 `exit` 等价，均支持向父小程序回传 `result` |
| `app.post(fn, ...)` | 下一个循环执行 fn(...) |
| `app.delay(ms, fn)` / `app.interval(ms, fn)` / `app.cancel(id)` | 见 4.4 |
| `app.now()` | 毫秒时间戳（`os.time()` 是秒） |
| `app.uptime()` | 开机以来毫秒 |
| `app.on(name, fn)` → fn / `app.off(name[, fn])` / `app.emit(name, ...)` | 事件，见第 14 章。`off` 不传 fn = 清掉该事件全部处理器 |
| `app.asset(path)` | 包内资源的 `file://` URI（`path` 找不到时再试 `assets/<path>`）；路径非法返回 nil |
| `app.read_asset(path)` | 读包内文件原始字节串 → `content` 或 `nil, err`；`path` 以 `data/` 开头读私有数据目录 |
| `app.open_url(url)` | 用系统浏览器等打开，返回是否成功 |
| `app.share(text[, title])` | 系统分享文本 |
| `app.copy(text)`（`app.clipboard_set`） | 复制到剪贴板 |
| `app.paste()`（`app.clipboard_get`） | 读剪贴板文本或 nil |
| `app.vibrate([ms=30])` | 触觉反馈震动（宿主未申请 `VIBRATE` 权限，实际退化为系统触觉反馈 `LONG_PRESS`，忽略 `ms` 时长） |
| `app.device()` | `{sdk, release, model, brand, manufacturer, width, height, density, lang, dark, host_version, host_version_code, online}`（宽高 dp） |
| `app.keep_screen_on(bool)` | 保持屏幕常亮（整个窗口） |
| `app.camera([cb])` | 拍照 → `uri, err`（取消 `nil, "已取消"`） |
| `app.pick_image([cb])` | 选图 → `uri, err, name, size`；`uri` 是 `content://`，可直接给 `image.src`、`oc.send_image`、`fs.import` |
| `app.pick_file([mime="*/*"][, cb])` | 选文件，返回同 `pick_image` |
| `app.notify(title[, body])` | 发一条系统通知（Android 13+ 依赖宿主 `POST_NOTIFICATIONS` 权限，未授予时静默返回不弹窗也不报错） |
| `app.logs()` | 日志行数组 |
| `app.share_card{...}[, cb]` | 转发小程序卡片到聊天 → `ok, sent, err`，见 9.1 |
| `app.share_moment{...}[, cb]` | 分享小程序卡片到朋友圈（用户确认）→ `ok, moment_id, err`，见附 2 |
| `app.open_miniapp(id \| {app_id\|id, page, query}[, cb])` | 嵌套拉起另一小程序并等待结果 → `ok, result, err`（上限 5 层），见附 2 |
| `app.request_background([reason][, cb])` | 向用户申请后台运行权限 → `granted`（bool），见附 4 |
| `app.has_background_permission()` | 是否已获后台运行权限 → `bool` |
| `app.set_background_enabled(bool)` / `app.is_background_enabled()` | 开启/关闭后台驻留（未授权时返回 `false`）/ 查询当前状态 |

### 9.1 转发卡片与进入参数

和微信小程序转发一样：小程序生成一张**卡片**发到群聊或私聊，别人点开后直接进入指定页面。**平台只管卡片和进入参数**，问卷题目、答案、统计这些业务数据由开发者自己的服务器处理（用 `http` / `ws`），平台不存。

**发卡片**

```lua
app.share_card({
  title = "周五聚餐吃什么？",          -- 卡片标题，≤40 字，默认用小程序名
  desc  = "匿名投票，周四 18:00 截止",  -- 可选，≤80 字
  page  = "answer",                    -- 对方进入的页面标识，自己约定；[A-Za-z0-9_./-]，≤64
  query = { id = "q123", from = "share" }, -- 进入参数：扁平表，值只能是字符串 / 数字 / 布尔，序列化后 ≤1KB
  image = "https://example.com/cover.jpg", -- 可选封面，只能是 http(s) 链接
}, function(ok, sent, err)
  if ok then app.toast("已发送给 " .. sent .. " 个聊天") end
end)
```

- 调用后弹出宿主的「选择聊天」页（可多选），确认后发送。用户取消时返回 `false, 0, "已取消"`。也可以放在 `async` 里直接取返回值。
- **只有已上架商店、没被隐藏的小程序能转发**（本地侧载版本发送会失败：「该小程序未上架商店」）。卡片上的小程序名称、图标、作者由服务端按商店数据填写，改不了。
- 用户也可以从右上角「···」→「转发给朋友」转发，这时没有 `page` / `query`，对方进入首页。

**收卡片**

点卡片时，已安装且版本不低于发卡片时的商店版本就直接打开；没安装或版本旧的先提示从商店获取或更新，装好后自动进入。

进入参数在 `app.launch` 里，入口脚本返回函数时也会作为第一个参数传进来：

```lua
-- app.launch = {
--   scene = "card",          -- "card" 从卡片进入；"home" 普通打开
--   page  = "answer",
--   query = { id = "q123", from = "share" },
--   from  = { chat_type = "group", chat_id = "123", sender_uid = "45", sender_name = "张三" },  -- 仅 card
-- }
local pages = require("pages")

return function(launch)
  if launch.scene == "card" and launch.page == "answer" then
    return pages.answer(launch.query.id)
  end
  return pages.home()
end
```

- **热启动**：小程序已经在运行时又点了一张卡片，如果注册了 `app.on("launch", fn)`，就不重启，只更新 `app.launch` 并调用 `fn(launch)`，由你自己跳转（如 `nav.push(...)`）；没注册就关闭后带新参数重新进入。
- `query` 和 `from` 都来自别人发的消息，**是不可信输入**：拿去请求自己服务器前要校验。注意小程序上报给你服务器的用户信息（如 `oc.me()` 的 uid）也是客户端自报的，服务器无法核实；需要防刷票时请自行做账号体系或限流。
- 数字类参数到 Lua 里是数字；需要保持原样（如很长的 ID）请用字符串。
- 「···」→「重新进入」会保留当前进入参数。

### A-chat 兼容函数

`app.json_encode/json_decode`、`app.storage_get/set/remove/clear`、`app.http_get(url, function(body, err))`、`app.set_text/get_text/set_image/set_visible/get_visible/set_enabled/append_text/set_hint/focus/get_checked/set_checked(id, ...)`（按 `id` 找控件）。详见 14.3。

---

## 10. storage / fs / json

### 10.1 storage（键值，按小程序隔离，持久化）

```lua
storage.set("name", "旧聊")
storage.set("count", 3)                       -- 数字、布尔、字符串保持原类型
storage.set("cfg", {a = 1, tags = {"x"}})     -- 表 → JSON 存储，读回是表
local n = storage.get("count", 0)             -- 第二个参数是默认值
storage.remove("name")                        -- 等价 storage.set("name", nil)
storage.keys()   storage.all()   storage.clear()
```

- 键必须是字符串。`storage.get(key[, default])`：不存在返回 default（缺省 nil）。
- 表按 JSON 存取：**纯数组 → 数组；其它 → 对象**（键变成字符串；同时含数组部分和其他键的混合表会变成键为 `"1" "2" …` 的对象）；`nil` 元素丢失；函数/控件变 `null`；空表读回是空对象表 `{}`（需要空数组用 `json.array({})`）；嵌套最深 64 层。
- 底层是 SharedPreferences，适合小数据（配置、索引）。**大文本/二进制用 fs**。
- 卸载小程序会清空；升级保留。

### 10.2 fs（私有数据目录，升级保留，卸载删除）

路径是相对数据目录的相对路径，不能是绝对路径/含 `..`；写入时自动创建父目录。全部**同步**执行（在主线程），别读写超大文件。

| 函数 | 返回 |
|---|---|
| `fs.read(path)` | 文件内容（字节串），失败 `nil, err`（不存在时 err 为「文件不存在」） |
| `fs.write(path, data)` | `true` 或 `false, err`。`data` 为字符串（原样写入字节）；表写成 JSON；其它按 `tostring` |
| `fs.append(path, data)` | 同上，追加 |
| `fs.exists(path)` | bool |
| `fs.delete(path)` | 文件或目录（递归）；返回删除前是否存在 |
| `fs.mkdir(path)` | `mkdirs` 的结果（目录已存在时返回 false） |
| `fs.size(path)` | 字节数（不存在为 0） |
| `fs.list([dir])` | 数组 `{ {name=, dir=bool, size=字节, time=修改时间毫秒}, ... }`；不传 dir 列根目录 |
| `fs.path(path)` | `file://` URI，可用作 `image.src` |
| `fs.import(uri, path[, cb])` | 把 `content://` 之类的 URI（如 `app.pick_image` 的结果）复制进数据目录 → `true` 或 `false, err` |

数据目录里的图片可用 `src = "data/a.png"` 或 `src = fs.path("a.png")` 显示；包内资源不可写。

### 10.3 json

| 函数 | 说明 |
|---|---|
| `json.encode(v[, pretty=false])` | → 字符串；`nil` → `"null"`；字符串 → 带引号的 JSON 字符串；规则同 storage |
| `json.decode(s)` | → 值；非法输入返回 `nil`（不抛错）；整数/浮点按 JSON 数字类型还原；超过 `int` 的整数变 double |
| `json.array(t)` | 给表打上「数组」标记（空表编码成 `[]`） |

---

## 11. http

```lua
http.request{url = ..., method = "POST", headers = {...}, body = ..., timeout = 20000}
http.get(url[, opts][, cb])
http.post(url, body[, opts][, cb])
http.download(url, save_to[, cb])        -- 保存到数据目录的 save_to
http.encode_uri(s)                        -- URL 编码（UTF-8）
```

选项 `opts`（`http.request` 的参数表本身就是 opts）：

| 键 | 说明 |
|---|---|
| `url` | 必需。以 `/` 开头时拼上当前旧聊服务器地址（**不会自动带登录令牌**，要访问需登录的接口请用 `oc.rpc`） |
| `method` | 默认 `"GET"` |
| `headers` | `{["Content-Type"] = "..."}`；默认带 `User-Agent: OldChatNext-MiniApp/<id>` |
| `body` | 字符串（原样发送）或表（编码为 JSON，自动加 `Content-Type: application/json; charset=utf-8`） |
| `form` | 表 → `application/x-www-form-urlencoded`（优先于 `body`） |
| `timeout` | 连接和读取超时毫秒，默认 20000 |
| `follow_redirects` | 默认 true |
| `json` | `true`：不管 Content-Type 都尝试解析为 JSON |
| `save_to` | 把响应体写入数据目录文件（仅 HTTP 状态 <400 时），`resp.body` 为空串 |

返回 `resp, err`：

- 成功（只要收到 HTTP 响应，不论状态码）：`resp = {status = 200, ok = true/false, body = "原始字节串", headers = {小写名 = 第一个值}, json = 表}`，`err = nil`。`ok` = 状态码 2xx；`json` 仅在 Content-Type 含 `json` 且 body 非空（或 `opts.json = true`）时存在，解析失败为 `nil`。HTTP 4xx/5xx **不是 err**，要判断 `resp.ok`。
- 网络失败（DNS、超时、证书…）：`resp = nil`，`err = "类名: 消息"`。
- 响应体上限 16 MiB（`save_to` 不受此限）。

`http.get(url, function(resp, err) end)` 与 `http.get(url, opts, function(resp, err) end)` 都可以；`http.get` / `http.post` 会写入你传入的 `opts` 表（`url`/`method`/`body`），不要复用同一张表。

### 11.2 ws（WebSocket 长连接）

支持标准 RFC 6455 的 `ws://` 与 `wss://` 长连接（全系兼容 Android 1.6+，自带串行发送队列、自动 Ping 心跳、RTT 测算与可选指数退避自动重连）：

```lua
local sock = ws.connect("wss://example.com/ws", {
  headers = { Authorization = "Bearer xxx" }, -- 可选，自定义握手头
  protocols = { "chat" },                     -- 可选，字符串或数组（Sec-WebSocket-Protocol）
  timeout = 15000,                            -- 可选，连接超时毫秒（2000~60000，默认 15000）
  ping_interval = 25000,                      -- 可选，自动 Ping 心跳毫秒（默认 25000，0 禁用，最小 5000）
  auto_reconnect = true,                      -- 可选，断线指数退避自动重连（1s→15s）
  on_open = function()
    sock:send({ type = "hello", room = 1 })   -- 传 table 会自动 JSON 编码为文本帧
  end,
  on_reconnecting = function(attempt)         -- 可选，触发自动重连前回调（第 attempt 次）
    print("reconnecting:", attempt)
  end,
  on_message = function(text)                 -- 收到文本帧
    print("recv:", text)
  end,
  on_json = function(obj)                     -- 可选：收到合法 JSON 文本时自动解码回调
    print("json:", obj.type)
  end,
  on_binary = function(bytes)                 -- 收到二进制帧（Lua 原始字节串）
    print("bin len:", #bytes)
  end,
  on_error = function(err)
    ui.toast("连接异常：" .. err)
  end,
  on_close = function(code, reason)
    print("closed:", code, reason)
  end,
})
```

也支持 `ws.connect{ url = "wss://...", on_message = ... }` 单表写法；全局还提供 `ws.rtt(id)`（返回最近 Ping/Pong 往返毫秒数，未测得为 `nil`）、`ws.state(id)`（`"connecting"` / `"open"` / `"closed"`，传 `sock.id` 或 `sock` 均可）以及 `ws.close_all()` 一次性断开当前小程序全部连接。

连接对象 `sock` 字段与方法（用冒号调用）：

| 方法/字段 | 说明 |
|---|---|
| `sock.id` | 当前连接的整数 ID，可用于 `ws.rtt(id)` / `ws.state(id)` |
| `sock:send(text_or_table)` | 发送文本帧（传 table 自动编码为 JSON），返回 `true/false` |
| `sock:send_json(val)` | 显式 JSON 编码并发送文本帧，返回 `true/false` |
| `sock:send_binary(bytes)` | 发送原始二进制帧（保留精确字节），返回 `true/false` |
| `sock:ping()` | 手动发送一次 Ping 帧并记录发包时刻用于 RTT 测算 |
| `sock:rtt()` | 返回最近一次 Ping/Pong 往返毫秒数（未测得返回 `nil`） |
| `sock:close([code[, reason]])` | 规范发送 Close 帧并断开（默认 `1000, ""`，且停止自动重连） |
| `sock:state()` | 返回 `"connecting"` / `"open"` / `"closed"` |
| `sock:is_open()` | 返回布尔值，是否处于已连接状态 |
| `sock:on(event, fn)` | 动态绑定/覆盖回调（`"open"` / `"message"` / `"json"` / `"binary"` / `"error"` / `"close"` / `"reconnecting"`，传 `nil` 清除），返回 `sock` |

说明与限制：
- 所有回调自动在主线程触发，可直接更新 UI；发送与关闭自动在后台串行队列执行，不会卡住界面且保证发送顺序。
- 单个小程序最多同时保持 **16** 条活跃 WebSocket 连接；小程序退出销毁时会自动关闭全部连接并停止心跳与重连定时器。

### 11.3 zip（原生 ZIP 压缩/解压）

基于纯 Java 7 `java.util.zip.*` 的沙箱安全 ZIP API，全系兼容 Android 1.6+；同时在 `fs` 表挂载了便捷别名 `fs.unzip`、`fs.zip`、`fs.zip_list`。

| 方法 | 说明 |
|---|---|
| `zip.unzip(zipPath, destDir[, opts])` | 流式（8KB 缓冲）解压到 `dataDir` 下目标目录。`zipPath` 也可只读访问包内 `codeDir` 资源。防 ZipSlip（严格校验 `canonicalPath`）与 ZipBomb（默认 `max_bytes = 64MB`、`max_entries = 2000`，`opts` 支持 `overwrite/max_bytes/max_entries`）。返回 `{ok=true, count=N, bytes=B, files={...}}` 或 `{ok=false, err="..."}` |
| `zip.list(zipPath)` | 列出 ZIP 内条目数组 `{ {name, size, compressed_size, is_dir}, ... }` |
| `zip.read_entry(zipPath, entryName[, binary])` | 不落地直接读取单个条目内容（上限 8MB）。`binary=true` 返回 `LuaBuffer`，否则返回 UTF-8 字符串 |
| `zip.zip(srcPath, outZipPath)` | 将 `dataDir` 内文件或目录压缩为 ZIP（上限 64MB / 2000 个文件，自动跳过自身）。返回 `{ok=true, count=N, bytes=B}` 或 `{ok=false, err="..."}` |

### 11.4 lan（局域网联机）

基于纯 Java 7 `DatagramSocket` / `ServerSocket` / `Socket`（零第三方库，兼容 Android 1.6+）。所有网络 IO 在后台线程，所有回调在主线程触发；小程序销毁时自动调用 `lan.close_all()` 释放全部 UDP/TCP 端口与线程。

TCP 帧协议：**4 字节大端长度 + 1 字节类型（`0` = UTF-8 文本，`1` = 二进制）+ 载荷**，单帧上限 **512KB**，天然抗粘包。

| 方法 | 说明 |
|---|---|
| `lan.local_ip()` | 返回本机局域网 IPv4（优先 `192.168.` / `10.` / `172.16-31.` 非回环地址） |
| `lan.broadcast_start(opts)` / `lan.broadcast_stop()` | 房主每 1.5s 向局域网 UDP 广播房间信标（默认端口 `45888`，附带当前 `app_id`、房名、TCP 端口、人数、`meta` JSON） |
| `lan.discover([opts,] onRoomFound)` / `lan.discover_stop()` | 客机监听 UDP 广播，自动过滤当前 `app_id`，回调 `{ip, port, name, host, players, max_players, meta, seen_at}` |
| `lan.host_start(port, handlers)` | 启动 TCP 房服（`port=0` 自动选空闲端口，返回实际端口）。`handlers` 支持 `on_join(peerId, ip)` / `on_message(peerId, data, isBinary)` / `on_leave(peerId, reason)` |
| `lan.host_send(peerId, data[, isBinary])` | 向指定客机发送文本/table(JSON) 或 `LuaBuffer` 二进制帧 |
| `lan.host_broadcast(data[, excludePeerId[, isBinary]])` | 广播给全部客机（可排除指定 `peerId`） |
| `lan.host_kick(peerId)` / `lan.host_peers()` / `lan.host_stop()` | 踢出客机 / 获取当前客机列表 / 停止房服 |
| `lan.connect(ip, port, handlers)` | 客机直连房主 TCP 端口，`handlers` 支持 `on_open()` / `on_message(data, isBinary)` / `on_close(reason)` / `on_error(err)` |
| `lan.send(data[, isBinary])` / `lan.disconnect()` / `lan.is_connected()` | 发送文本或 `LuaBuffer` 二进制帧 / 断开连接 / 查询连接状态 |
| `lan.close_all()` | 立即停止广播、发现、房服与客机连接 |

---

## 12. oc（旧聊平台）

需要登录；未登录时：读取类（`conversations/friends/groups/messages`）返回空表，`me/user/banner` 返回 `nil`，`unread_total` 返回 0，`oc.rpc` 返回 `nil, "未登录", "UNAUTHORIZED"`，而 `oc.load_messages / load_older / send_text / send_image / recall` 会**抛出错误「未登录」**。写小程序时先 `if not oc.logged_in() then ... end`。

聊天类型 `type` 只有 `"direct"`（单聊）和 `"group"`（群聊）。单聊的会话 id（`conv.id`）等于好友的 `chat_id`；群聊是群的 `id`。时间字段都是 **Unix 秒**（`os.date(fmt, sec)` 直接可用）。

### 状态

| 函数 | 返回 |
|---|---|
| `oc.logged_in()` | bool |
| `oc.connected()` | 长连接是否在线 |
| `oc.syncing()` | 是否正在同步 |
| `oc.banner()` | 断线提示文字或 nil |
| `oc.me()` | `{uid, user_id, ncuid, username, name, title, avatar, cover, signature}` 或 nil |
| `oc.unread_total()` | 全部未读数 |

### 数据读取（同步，读本地缓存）

| 函数 | 返回 |
|---|---|
| `oc.conversations()` | 数组：`{type, id, key, peer_uid, ncuid, title, user_title, avatar, preview, time, unread, mentions, pinned, muted, folded}` |
| `oc.friends()` | 数组：`{uid, chat_id, ncuid, username, name, display_name, remark, title, avatar, online, presence}`（`name` = 备注 > 昵称 > 用户名） |
| `oc.groups()` | 数组：`{id, name, avatar, announcement, member_count, role, official, muted}` |
| `oc.user(uid)` | `{uid, ncuid, name, title, avatar}` 或 nil（查本地已缓存的用户资料，不发网络请求） |
| `oc.messages(type, id)` | 某会话本地已有的消息数组（旧→新）：`{id, local_id, state, progress, chat_type, chat_id, from_uid, from_ncuid, from_name, from_title, from_avatar, type, body, text, media, thumb, original, duration, recalled, time, seq, mine}` |

`msg.state`：`"ok"` / `"sending"` / `"failed"`；`msg.type`：`"text" "image" "voice" "video" "file" "resource" "recall" "red_packet"` 等；`msg.text` 是可直接显示的文本（图片为「[图片]」之类）；`msg.body` 是服务端原始正文（可能是 JSON 字符串）；`media/thumb/original` 是媒体引用（可能是 `ocmedia://`，可给 `image.src`；`oc.media_url` 可换成可访问地址）。

### 动作

| 函数 | 说明 |
|---|---|
| `oc.load_messages(type, id[, cb])` | 向服务器拉取该会话最新消息并写入缓存 → `ok, err`；完成后触发 `"messages"` 事件 |
| `oc.load_older(type, id[, cb])` | 加载更早的消息 → `ok, added, has_more, err` |
| `oc.send_text(type, id, text[, cb])` | 发文本 → `ok, err`（内置小程序乐观发送；**非内置第三方小程序会先弹出原生确认窗**由用户确认后发出） |
| `oc.send_image(type, id, uri[, cb])` | 发图片，`uri` 来自 `app.pick_image` / `app.camera` → `ok, err`（第三方小程序需用户确认） |
| `oc.send_voice(type, id, uri, duration_ms[, cb])` | 发语音消息 → `ok, err`（第三方小程序需用户确认，见文末附录） |
| `oc.send_file(type, id, uri, name, size[, cb])` | 发文件消息 → `ok, err`（第三方小程序需用户确认，见文末附录） |
| `oc.send_message(text \| {text, image, target\|chat_id, chat_type}[, cb])` | 用户确认式发消息/选会话发送 → `ok, sent, err`（同时传 `image` 和 `text` 时发送图片，`text` 仅作弹窗预览，见附 4） |
| `oc.share_file(path \| {path\|uri, name, target\|chat_id, chat_type}[, cb])` | 用户确认式分享沙盒或本地文件到聊天 → `ok, sent, err`（见附 4） |
| `oc.oauth([client_id \| {client_id, scopes\|scope, state}][, cb])` | 独立 OldChat OAuth 授权 → `grant, err, code`（见附 4） |
| `oc.pay(prepay_id \| {prepay_id \| client_id, app_id, out_trade_no, to_uid, amount, title, attach}[, cb])` | 拉起原生旧币收银台 → `paid, err, code`（见附 4） |
| `oc.recall(type, id, msg_id[, cb])` | 撤回 → `ok, err` |
| `oc.mark_read(type, id)` | 标记已读（无返回） |
| `oc.set_active_chat(type, id)` | 告诉宿主「用户正在看这个会话」（宿主据此决定该会话的未读/提醒）；**不传参数 = 清除**，离开聊天页务必清除 |
| `oc.typing(type, id[, on=true])` / `oc.typing_text(type, id)` | 发送「正在输入」/ 取对方输入状态文字（字符串或 nil） |
| `oc.sync()` | 立即增量同步 |
| `oc.upload_image(uri[, cb])` | 上传图片到服务器 → `result, err`（`result` 为服务器返回的 JSON 表） |
| `oc.media_url(ref[, cb])` | 把 `ocmedia://…` 解析成可访问 URL → `url` 或 `nil, err` |
| `oc.open_chat(type, id[, title])` | 用宿主原生聊天页打开会话。`type="direct"`（兼容 `"user"`）时 `id` 是**对方用户 UID**（宿主自动换取私聊会话，需已是好友）；`type="group"`（兼容 `"g"`）时 `id` 是群聊 chat_id（须已入群） |
| `oc.open_profile(uid[, name])` / `oc.open_group(id[, name])` | 打开资料页 / 群信息页 |
| `oc.open_moments([uid[, title]])` | 打开朋友圈 |
| `oc.open_image(url[, title])` | 全屏看图 |
| `oc.open_settings()` / `oc.open_login()` | 打开设置 / 登录页 |

### oc.rpc

```lua
oc.rpc(method, params, cb)   -- 别名 oc.call
-- 回调 / async 返回：result, err, code
```

- `method` 是服务端 RPC 方法名（如 `"miniapp.store"`、`"theme.market"`），`params` 是**对象表**（或 `nil` / `{}`）。成功：`result` 是 JSON 转成的 Lua 值，`err = nil`；失败：`result = nil`，`err` 是错误文字，`code` 是服务端错误码（如 `"UNAUTHORIZED"`），网络失败 `code = "NETWORK"`。
- ⚠ **无参数时也要传 `{}`**：`oc.rpc("x.y", function(...) end)`（把回调放在第二个参数）会抛「参数必须是表（对象）」。
- **禁止调用**（调用时直接抛错）：以 `auth.`、`sys.`、`oauth.`、`open.`、`pay.` 开头的方法，以及 `users.bindEmail`。
- **需要用户确认**（弹系统对话框「小程序请求操作…」，用户拒绝返回 `nil, "用户拒绝", "USER_DENIED"`）：`redpacket.send`、`chats.dissolve`、`chats.transferOwner`、`friends.delete`、`titles.unlock`、`titles.createCustom`、`users.updateProfile`、`chats.leave`、`messages.send`、`moments.create`。
- 其它方法直接放行；具体方法名与参数以服务端为准（`docs/PROJECT_INFO.md`）。

---

## 13. theme / os / Lua 标准库

### theme

全局表，键：`bg surface surface_alt text text2 hint accent accent_text border divider danger success warn input_bg input_text topbar topbar_text badge badge_text bubble_out bubble_out_text bubble_in bubble_in_text dialog_bg mention`，值是 `"#AARRGGBB"` 字符串（可直接当颜色用）；另有 `theme.dark`（bool，是否夜间）、`theme.retro`（bool，复古主题）、`theme.radius`（卡片圆角 dp）、`theme.style`（主题 style 字段）、`theme.mode`（`"own"`/`"inherit"`，当前生效）、`theme.has_own`（包里是否带主题）、`theme.set_mode(mode)`（切换并重新进入）。主题变化时这张表会就地更新。多数情况直接在控件上写主题色名（`color = "accent"`）更省事。

主题图标槽位：宿主共登记 **159 个**图标槽位，可在 `icon` / `image` 中通过 `src="slot:<槽位键名>"` 直接引用并跟随主题自动换图（含 `nav.chats.active`、`contacts.search`、`moments.post`、`me.client_review`、`chat.miniapp_mark`、`menu.miniapp_share` 等，详见 6.5 节与 `https://oc.mcl0.cn/theme-spec`）。

### os（子集）

| 函数 | 说明 |
|---|---|
| `os.time([t])` | 无参：当前 Unix 秒；传 `{year, month, day, hour=12, min=0, sec=0}` 返回该本地时间的秒 |
| `os.date([fmt[, sec]])` | `sec` 缺省为当前时间（Unix **秒**）；`fmt` 以 `!` 开头用 UTC；`"*t"` 返回 `{year, month, day, hour, min, sec, wday(周日=1), yday, isdst=false}`；其它格式串支持 `%Y %y %m %d %H %I %M %S %p %a %b %j %w %x %X %c %%`（`%c` = `%Y-%m-%d %H:%M:%S`）；**不支持** `%A %B %Z %e` 等（原样输出） |
| `os.clock()` | 开机以来秒（浮点） |
| `os.difftime(a[, b])` | `a - b` |
| `os.getenv(name)` | 恒为 `nil` |

没有 `os.exit/remove/execute/rename/tmpname`，没有 `io`。

### Lua 标准库

可用：`print`（写入运行日志）、`assert error pcall xpcall select type tostring tonumber pairs ipairs next rawget rawset rawequal rawlen setmetatable getmetatable load collectgarbage`、`string`（含 `format find match gmatch gsub rep sub byte char lower upper len reverse`）、`table`（`insert remove sort concat unpack pack`）、`math`、`bit32`、`coroutine`、`debug.traceback`（`debug` 只剩这一个）。

不可用：`io`、`dofile`、`loadfile`、`package.path`、`utf8`、`//` 整除运算符（写了是语法错误）以及 Lua 5.3 的位运算符（位运算用 `bit32`）。语法按 **Lua 5.2**。

要点：
- **字符串是字节串**：`#"中文"` 是 6；截断、计数中文请自己按 UTF-8 处理（示例见 `client/miniapps/notes/util.lua` 的 `cut`/`ulen`）。
- 数字没有整型/浮点之分的显示差异：整数值的浮点显示为 `3`；`string.format("%d", x)` 要求 `x` 是整数值（对 `3.5` 会报错），用 `math.floor`。
- `unpack` 用 `table.unpack`。
- `math.random` 可用。
- `pairs` 遍历顺序不保证。

---

## 14. 事件、限制与兼容

### 14.1 全局事件 `app.on(name, fn)`

| 事件 | 参数 | 何时触发 |
|---|---|---|
| `"messages"` | `(chatType, targetId)` | 某会话的消息变化（新消息、已加载、发送状态变化…） |
| `"conversations"` | — | 会话列表 / 未读等仓库数据变化 |
| `"store"` | — | 同上（与 `conversations` 同时触发，好友在线状态等变化也走这里） |
| `"connection"` | `(connected)` | 长连接状态变化 |
| `"resume"` / `"pause"` | — | 任一页面显示 / 被盖住（每个页面各触发一次） |
| `"background"` / `"foreground"` | — | 开启后台运行权限的小程序转入后台驻留 / 重新唤回前台 |
| `"back"` | `(depth)` | 系统返回键拦截链第 3 环；返回 `true` 阻止退出（见附 2） |
| `"music"` | `(state)` | `music` 播放器状态或进度变化（见文末附录） |
| `"record_auto_stopped"` | `(uri, duration_ms)` | `media.record_start` 达到 60 秒自动停止录音时触发 |
| `"theme"` | — | 主题变化 |
| `"error"` | `(message)` | 脚本出错（含 async 里的错误） |
| `"destroy"` | — | 运行时销毁前 |
| `"launch"` | `(launch)` | 小程序运行中又从卡片进入（热启动），见 9.1 |
| 自定义 | 任意 | `app.emit(name, ...)` 触发 |

- `app.on` 返回你传入的函数；取消订阅用 `app.off(name, fn)`（需要同一个函数对象，所以别传匿名函数如果将来要取消）。
- 事件可频繁触发（每次仓库变化都发 `conversations` + `store`），处理器里请**合并抖动**（例：`app.delay` 防抖，见 `lite/util.lua` 的 `debounce`）。
- 聊天类事件（`messages / store / connection / conversations`）在未登录时即可预先订阅，登录成功后会自动开始推送。
- 非根页面（用 `nav.push` 打开的）里订阅的事件，页面销毁后不会自动取消（运行时还活着），要在 `on_destroy` 里 `app.off`。
- 事件发射在主线程；处理器里出错只影响该处理器。

### 14.2 限制汇总与 Android 1.6+ 跨版本兼容说明

| 项 | 限制 |
|---|---|
| 单次入口执行 | 4 秒（超时抛错中断） |
| 递归 | 栈溢出会被捕获为「栈溢出（递归太深）」 |
| JSON 嵌套 | 64 层 |
| HTTP 响应体 | 16 MiB |
| `buf` 单个缓冲 / `wasm` 模块 | 16 MiB / 8 MiB |
| 运行日志 | 400 行 |
| 本地图片缓存（`ui` 内本地位图） | 总计约 12 MiB，超出淘汰最久未用 |
| `ui.dialog` 按钮数 | 3 |
| 包 | 见 2.3 |
| 禁止的 RPC | `auth.*`、`sys.*`、`oauth.*`、`open.*`、`pay.*`、`users.bindEmail` |
| 需确认的 RPC | 见第 12 章 |
| 文件访问 | 只能访问自己的包目录（只读）和数据目录（读写）；`file://` 图片仅限包目录、数据目录、缓存目录 |

#### 各模块系统版本兼容性

| 模块 / 能力 | 最低版本 | 说明与回退建议 |
|---|---|---|
| 基础 UI、`listview`、`ui.navigator`、2D `ui.canvas`、`gfx3d` 批量软光栅（`project_mesh` + `g:triangles`）、`buf`、`wasm`、`ui.lyrics`、`storage`/`fs`、`oc.*` 平台能力 | **Android 1.6+ (API 4+)** | 全量兼容；包安装与商店下载采用 8KB 流式校验与解压，16MB 极小堆设备亦可稳定运行 |
| `ui.gl_canvas`（OpenGL ES 2.0 硬件加速） | **Android 2.2+ (API 8+)** | API < 8 设备会自动降级显示提示文本（不会触发 Dalvik `VerifyError`）；老设备推荐通过 `app.device().sdk` 判断并回退 `gfx3d` + `ui.canvas` 软光栅 |
| `music.play` 的自定义 `headers` 请求头 | **Android 4.0+ (API 14+)** | API < 14 设备忽略 `headers`，仍可正常播放不需要自定义头的音频流 |

- **网络与音频 TLS 兼容提示**：Android 1.6~4.0（API 4~15）系统内置网络栈不支持现代 TLS 1.2 / SNI（Android 5.0 / API 21 以下老系统亦可能缺少现代根证书或加密套件）。`music` 播放在线音频时，在 API < 21 设备上对支持 HTTP 回退的对象存储域名会自动降级为 `http://`；若小程序通过 `http.request` 或 `ws.connect` 访问自建外部接口且希望兼容老设备，建议服务端同时提供 `http://` / `ws://` 入口。

### 14.3 A-chat CIP 兼容

旧版 A-chat 小程序（`LUA_CIP_DEVELOPMENT_GUIDE.md`）可以直接运行，兼容范围：

- `ui.page{title, children}`；`ui.text/button/image/input/checkbox/list/spacer`；属性 `id text size color center margin url height hint single_line input_type max_length checked`；事件 `on_click on_change on_focus_lost on_submit`。
- `app.toast/back/asset/delay/json_encode/json_decode/storage_get/set/remove/clear/http_get/camera`；`app.get_text/set_text/append_text/set_hint/focus/get_checked/set_checked/set_image/set_visible/get_visible/set_enabled(id, ...)`。
- `app.http_get(url, function(body, err))`：**回调式**，`body` 是响应体字符串（仅 2xx 才有，否则 `body=nil, err="HTTP 404"` 之类）；网络错误时 `err` 是错误文字。无 async 返回值（A-chat 本来就没有），要用 async 请改用 `http.get`。
- `app.camera(function(uri, err))`、`app.delay(ms, fn)` 一样可用。

差异：

| 项 | A-chat | 旧聊 Next |
|---|---|---|
| 包限制 | 2 MiB / 解压 8 MiB / 128 文件 | 16 MiB / 48 MiB / 1024 文件 |
| manifest | `permissions`、`enabled`、`order`、`icon_url` | `permissions`/`enabled`/`order` 被忽略；图标用 `icon`（客户端与服务端均已兼容 `icon_url`）；后台运行（`app.request_background`）、录音（`RECORD_AUDIO`）、Android 13+ 通知（`POST_NOTIFICATIONS`）按运行时动态授权机制生效 |
| `app.back()` | 关闭小程序 | 关闭**最上层页面**（只剩根页面时就是关闭小程序） |
| `app.storage_get` | 只存字符串 | 返回存入时的类型（数字、布尔、表）；旧代码存字符串，读回仍是字符串 |
| `http_get("/path")` | 自动带登录令牌 | 只拼服务器地址，**不带令牌**（旧聊 Next 没有 HTTP 业务接口）；需登录的接口请用 `oc.rpc` |
| `os` / `require` | 无 | 有（`os` 子集、`require` 包内模块） |
| `delay` | 最长 60 秒 | 不限制 |
| id 允许字符 | `a-z 0-9 _ -` | 另允许 `.` |

---

## 15. 速查表

### 全局函数

| 函数 | 说明 |
|---|---|
| `print(...)` | 写日志 |
| `require(name)` | 加载包内模块 |
| `async(fn, ...)` | 启动协程 |
| `await(fn_or_value)` | 等回调 / 原样返回 |
| `sleep(ms)` | async 内挂起 |

### ui 函数

| 函数 | 返回 |
|---|---|
| `ui.<widget>{props}` | 控件 |
| `ui.page{...}` | 页面描述 |
| `ui.find(id)` | 控件 / nil |
| `ui.is_view(x)` | bool |
| `ui.dp(x)` | 像素整数 |
| `ui.screen()` | `w, h, density`（dp） |
| `ui.icons()` | 图标名数组 |
| `ui.toast(text)` | — |
| `ui.alert(...)` | —（不等待） |
| `ui.confirm(...)` | `true/false` |
| `ui.prompt(...)` | `text/nil` |
| `ui.choose(...)` / `ui.action_sheet(...)` | `index, text` / `nil` |
| `ui.menu([anchor,] items[, cb])` | `index/nil` |
| `ui.dialog{...}` | 句柄 |
| `ui.loading(text/false)` | — |
| `ui.hide_keyboard()` | — |

### nav

`push(page|fn[, params])` · `push_for_result(page|fn[, params][, cb])` · `replace(...)` · `pop([n[, result]] | result)` · `can_pop()` · `pop_to_root([result])` · `close([result])` · `depth()` · `current()` · `set_title(title[, sub])` · `set_actions(list)` · `select_tab(i)` · `set_tab_badge(i, n)`

### app

`id name version version_name source launch` · `share_card` · `share_moment` · `open_miniapp` · `exit([result])` · `close([result])` · `request_background` · `has_background_permission` · `set_background_enabled` · `is_background_enabled` · `toast log back reload post delay interval cancel now uptime on off emit asset read_asset open_url share copy paste vibrate device keep_screen_on camera pick_image pick_file notify logs` · 兼容：`json_encode json_decode storage_get storage_set storage_remove storage_clear http_get set_text get_text set_image set_visible get_visible set_enabled append_text set_hint focus(不弹键盘) get_checked set_checked`

### storage / fs / json / http

| 接口 | 签名 → 返回 |
|---|---|
| `storage.get(key[, default])` | 值 |
| `storage.set(key, value)` | — |
| `storage.remove(key)` / `storage.clear()` | — |
| `storage.keys()` / `storage.all()` | 数组 / 表 |
| `fs.read(path)` | `string` 或 `nil, err` |
| `fs.write(path, data)` / `fs.append(path, data)` | `true` 或 `false, err` |
| `fs.exists(path)` / `fs.delete(path)` / `fs.mkdir(path)` | bool |
| `fs.size(path)` | 字节数 |
| `fs.list([dir])` | `{{name,dir,size,time}}` |
| `fs.path(path)` | `file://` URI |
| `fs.import(uri, path[, cb])` | `true` / `false, err` |
| `json.encode(v[, pretty])` / `json.decode(s)` / `json.array(t)` | 字符串 / 值或 nil / 表 |
| `http.request(opts[, cb])` | `resp, err` |
| `http.get(url[, opts][, cb])` | `resp, err` |
| `http.post(url, body[, opts][, cb])` | `resp, err` |
| `http.download(url, save_to[, cb])` | `resp, err` |
| `http.encode_uri(s)` | 字符串 |
| `ws.connect(url[, opts])` / `ws.close_all()` | `sock` 连接句柄 / — |
| `sock:send(v)` / `send_json(v)` / `send_binary(b)` / `ping()` | `bool` |
| `sock:close([code, reason])` / `state()` / `is_open()` / `on(ev, fn)` | — / 状态串 / bool / `sock` |

`resp = {status, ok, body, headers, json}`。

### oc

| 接口 | 返回 / 回调 |
|---|---|
| `oc.logged_in() connected() syncing() banner() me() unread_total()` | 状态 |
| `oc.conversations() friends() groups() user(uid) messages(type,id)` | 数据 |
| `oc.load_messages(type,id[,cb])` | `ok, err` |
| `oc.load_older(type,id[,cb])` | `ok, added, has_more, err` |
| `oc.send_text(type,id,text[,cb])` | `ok, err` |
| `oc.send_image(type,id,uri[,cb])` | `ok, err` |
| `oc.send_voice(type,id,uri,duration_ms[,cb])` | `ok, err` |
| `oc.send_file(type,id,uri,name,size[,cb])` | `ok, err` |
| `oc.send_message(text \| {text,image,target}[,cb])` | `ok, sent, err` |
| `oc.share_file(path \| {path,name,target}[,cb])` | `ok, sent, err` |
| `oc.oauth([client_id \| opts][,cb])` | `grant, err, code` |
| `oc.pay(prepay_id \| opts[,cb])` | `paid, err, code` |
| `oc.recall(type,id,msg_id[,cb])` | `ok, err` |
| `oc.mark_read(type,id)` · `oc.set_active_chat([type,id])` · `oc.typing(type,id[,on])` · `oc.typing_text(type,id)` · `oc.sync()` | — |
| `oc.rpc(method, params[, cb])`（`oc.call`） | `result, err, code` |
| `oc.upload_image(uri[,cb])` | `result, err` |
| `oc.media_url(ref[,cb])` | `url` / `nil, err` |
| `oc.open_chat(type,id[,title]) open_profile(uid[,name]) open_group(id[,name]) open_moments([uid[,title]]) open_image(url[,title]) open_settings() open_login()` | — |

### 控件属性速览

| 控件 | 常用属性 |
|---|---|
| column / row / stack / card | `children spacing gravity padding bg radius border` |
| scroll / hscroll | 同上 + `on_scroll on_reach_bottom` |
| section | `title right children` |
| grid | `columns spacing row_spacing children` |
| text | `text html size color bold italic underline strike center gravity max_lines ellipsize font selectable` |
| button | `text style(default/primary/danger/flat) enabled on_click` |
| image | `src fit tint blur radius width height`（裁剪方式用 `fit`；`scale` 是通用的缩放倍数） |
| icon | `name color size` |
| avatar | `src size shape` |
| input | `text hint input_type max_length single_line ime on_change on_submit on_focus on_focus_lost` |
| checkbox / switch | `text checked on_change` |
| radio | `items selected horizontal on_change` |
| slider | `min max step value on_change on_release` |
| progress | `value max indeterminate` |
| loading_view | `size("large")` |
| divider / spacer | `vertical` / `width height size weight` |
| segmented | `items selected on_change` |
| select | `items selected hint title on_change(idx,text)` |
| tabs | `items{{title,view}} selected height on_change` |
| listview | `items render types type_of stack_from_bottom auto_scroll divider on_item_click on_item_long_click on_reach_top on_reach_bottom` |
| canvas | `height fps on_draw(g,w,h[,dt]) on_touch`；画布支持 `g:triangles(proj)` 硬件网格直绘 |
| gl_canvas | `height fps on_init(gl,w,h) on_resize(gl,w,h) on_draw(gl,w,h,dt) on_touch`；方法 `request_frame()`（OpenGL ES 2.0，需 Android 2.2+） |
| navigator | `root animate on_change`；方法 `push(v) pop() replace(v) pop_to_root() can_pop() depth()`（参与系统返回链） |
| lyrics | `lyrics message color text_size align anchor side_padding follow time playing on_seek`；方法 `set_lyrics set_time seek_to` |
| web | `url html height on_url on_load` |
| cell | `title subtitle value icon icon_bg image badge chevron on_click` |
| badge / tag | `count` / `text gold` |
| bubble | `mine text` |

### media / music（录音、语音与音乐播放器，详见文末附录）

| 接口 | 签名 → 返回 / 说明 |
|---|---|
| `media.record_start([on_tick])` | `true` 或 `false, err`（最长 60s，自动停发 `record_auto_stopped`） |
| `media.record_stop([keep=true])` | `uri, duration_ms` 或 `nil, err` |
| `media.recording()` | bool |
| `media.play(key, url)` / `media.stop()` | 播/停语音条（同 key 再调即停） |
| `media.is_playing(key)` / `media.progress(key)` | bool / `0~1` |
| `music.play(url \| {url,headers,title,artist,cover,start,autoplay})` | `true` 或 `false, err`（单例，小程序销毁自动停；事件 `app.on("music", fn)`） |
| `music.pause()` / `resume()` / `toggle()` / `stop()` | 控制播放；`toggle()` 返回是否在播 |
| `music.seek(ms)` / `music.volume([0~1])` | 跳转 / 读写音量 |
| `music.state()` / `position()` / `duration()` / `playing()` | 状态表 / 毫秒 / 毫秒 / bool |

### buf / wasm（二进制缓冲与 WebAssembly，详见附 3）

| 接口 | 签名 → 返回 / 说明 |
|---|---|
| `buf.alloc(bytes)` | 零拷贝 Little-Endian 缓冲（上限 16 MiB） |
| `buf.from_f32(t)` / `from_i16(t)` / `from_u8(t)` / `from_string(s)` | 从 Lua 表或字节串构造 `buf` |
| `b:len()` / `slice(off[, len])` / `fill(v[, off, len])` / `copy_from(dstOff, src[, srcOff, len])` / `to_string([off, len])` | 缓冲切片、填充、拷贝与转串（字节偏移从 `0` 起） |
| `b:get_u8/set_u8` · `get_i16/set_i16` · `get_i32/set_i32` · `get_f32/set_f32` · `get_f64/set_f64` · `write_f32(off, t)` | 标量/批量读写 |
| `wasm.load(path_or_buf_or_str[, imports])` | 加载 Wasm MVP 模块 → `inst`（`inst.exports`、`inst.memory` 零拷贝 `buf`、`inst.grow_memory(pages)`） |

### gfx3d / gl_canvas（3D 数学软光栅与 OpenGL ES 2.0，详见附 3）

| 接口 | 签名 → 返回 / 说明 |
|---|---|
| `gfx3d.mat4()` / `identity()` / `clone(m)` | 创建/重置/复制 4×4 矩阵 |
| `gfx3d.perspective(fov, aspect, near, far)` / `ortho(...)` / `look_at(...)` | 投影与相机矩阵 |
| `gfx3d.mul(a, b)` / `invert(m)` / `transpose(m)` / `translate` / `rotate` / `scale` | 矩阵运算与变换 |
| `gfx3d.transform_point(m, x, y, z)` / `to_buf(m)` | 点变换 / 导出 16×f32 `buf` |
| `gfx3d.project_mesh{vertices, indices, normals, mvp, width, height, ...}` | 批量投影背面剔除与深度排序 → `{count, xy, colors[, uvs]}`，直接传给 `g:triangles(proj)`（全机型兼容） |
| `gl:clear_color(r,g,b,a)` / `clear(color,depth)` / `viewport(x,y,w,h)` | `ui.gl_canvas` 清屏与视口（Android 2.2+） |
| `gl:depth_test(on)` / `cull_face(bool \| "back" \| "front" \| "front_and_back" \| "both")` / `blend(on)` | 渲染状态开关 |
| `gl:shader(vert, frag)` / `use(prog)` | 编译着色器程序与激活 |
| `gl:buffer(b[, target="array"\|"index"])` / `update_buffer(h, b)` / `delete_buffer(h)` | VBO / IBO 缓冲管理（`target` 为字符串 `"array"` / `"index"` / `"element"` / `"elements"`，**非布尔**） |
| `gl:texture(src)` / `bind_texture(tex[, unit=0])` | 纹理加载与绑定（⚠️ 先纹理句柄 `tex`，后纹理单元 `0~7`） |
| `gl:attrib(prog, name, vbo, comps[, stride=0[, off=0]])` / `uniform(prog, name, val)` | 顶点属性与 uniform（标量/向量/`mat4`） |
| `gl:draw_arrays(mode, first, count)` / `draw_elements(mode, ibo, count[, byte_offset=0])` | 提交绘制（`triangles`/`lines`/`line_strip`/`triangle_strip`/`points`/`triangle_fan`/`line_loop`） |

---

## 16. 食谱

### 16.1 聊天列表（listview + 复用 + 实时刷新）

```lua
local function make_row()
  local avatar = ui.avatar{size = 46}
  local title = ui.text{size = 16, single_line = true, ellipsize = "end", weight = 1}
  local preview = ui.text{size = 13, color = "text2", single_line = true, ellipsize = "end", weight = 1}
  local badge = ui.badge{count = 1, visible = false}
  local row = ui.row{padding = {10, 12}, spacing = 10, children = {
    avatar,
    ui.column{weight = 1, spacing = 3, children = {title, ui.row{spacing = 6, children = {preview, badge}}}},
  }}
  row.refs = {avatar = avatar, title = title, preview = preview, badge = badge}   -- 自定义字段存引用
  return row
end

local lv = ui.listview{
  weight = 1, divider = true, items = {},
  render = function(c, idx, old)
    local row = old or make_row()                 -- 复用旧行
    local r = row.refs
    r.title.text = c.title ~= "" and c.title or tostring(c.id)
    r.preview.text = c.preview or ""
    r.badge.count = c.unread or 0                 -- 0 自动隐藏
    r.avatar.src = c.avatar or ""
    return row
  end,
  on_item_click = function(c) nav.push(chat_page, c) end,
}

local pending = false
local function refresh()
  lv.items = oc.conversations()
end
app.on("conversations", function()                -- 合并抖动
  if pending then return end
  pending = true
  app.delay(150, function() pending = false; refresh() end)
end)
refresh()
```

### 16.2 聊天页（气泡 types=2 + 触顶加载 + prepend_keep + 输入栏）

完整可运行版本见 `client/miniapps/lite/chat.lua`，骨架：

```lua
local function chat_page(conv)
  local t, id = conv.type, conv.id
  local msgs, has_more, loading = {}, true, false
  local lv, input

  lv = ui.listview{
    types = 2,                                    -- 1 = 对方, 2 = 我
    stack_from_bottom = true,                     -- 少量消息贴底
    auto_scroll = "normal",                       -- 停在底部时新消息自动滚到底
    items = msgs,
    type_of = function(m) return m.mine and 2 or 1 end,
    render = function(m, idx, old)
      local row = old or build_row(m.mine)        -- 两种类型各有各的复用池
      row.refs.label.text = m.text
      return row
    end,
    on_reach_top = function()                     -- 上拉加载更早的消息
      if loading or not has_more then return end
      loading = true
      oc.load_older(t, id, function(ok, added, more)
        loading = false
        if not ok then return end
        has_more = more
        if added > 0 then
          msgs = oc.messages(t, id)
          lv.items = msgs
          lv:prepend_keep(added)                  -- 同一次回调里立刻调用：保持阅读位置
        end
      end)
    end,
  }

  input = ui.input{hint = "输入消息…", ime = "send", weight = 1,
    on_submit = function() send() end}
  local composer = ui.row{padding = 8, spacing = 8, bg = "surface", children = {
    input, ui.button{text = "发送", style = "primary", on_click = function() send() end},
  }}

  local on_msgs = function(ct, cid)               -- 全局 messages 事件：只处理自己的会话
    if ct == t and cid == id then
      msgs = oc.messages(t, id); lv.items = msgs; oc.mark_read(t, id)
    end
  end
  app.on("messages", on_msgs)
  oc.set_active_chat(t, id); oc.mark_read(t, id)
  oc.load_messages(t, id, function() msgs = oc.messages(t, id); lv.items = msgs; lv:scroll_to_bottom() end)

  return ui.page{
    title = conv.title, body = lv, bottom = composer,
    on_destroy = function() oc.set_active_chat(); app.off("messages", on_msgs) end,
  }
end
```

### 16.3 底部标签页应用

```lua
return ui.page{
  title = "我的应用", subtitle = "首页",
  tabs = {
    {title = "首页", icon = "home", view = home.build()},
    {title = "消息", icon = "chat", view = inbox.build()},
    {title = "我", icon = "my", view = me.build()},
  },
  selected = 1,
  on_tab = function(idx, same) nav.set_title("我的应用", ({"首页", "消息", "我"})[idx]) end,
  on_resume = function() nav.set_tab_badge(2, oc.unread_total()) end,   -- 角标
}
```

（每个标签的 `view` 一次性全部创建；需要懒加载就先放占位，第一次 `on_tab` 时再填内容。）

### 16.4 表单（输入、校验、提交）

```lua
local name = ui.input{hint = "姓名", max_length = 20}
local age = ui.input{hint = "年龄", input_type = "number", max_length = 3}
local agree = ui.checkbox{text = "同意条款"}
local submit = ui.button{text = "提交", style = "primary"}

submit.on_click = function()
  local n = (name.text or ""):gsub("^%s+", ""):gsub("%s+$", "")   -- 注意 gsub 返回两个值，必要时加括号
  if n == "" then ui.toast("请输入姓名") return end
  local a = tonumber(age.text)
  if not a or a < 1 or a > 150 then ui.toast("年龄不合法") return end
  if not agree.checked then ui.toast("请先同意条款") return end
  async(function()
    ui.loading("提交中…")
    local resp, err = http.post("https://example.com/api", {name = n, age = a})
    ui.loading(false)
    if not resp then ui.toast("网络错误：" .. tostring(err)) return end
    if not resp.ok then ui.toast("服务器返回 " .. resp.status) return end
    ui.alert("提交成功")
  end)
end

return ui.page{title = "表单", children = {name, age, agree, submit}}
```

### 16.5 画布游戏循环（app.interval + invalidate）

```lua
local ball = {x = 50, y = 50, vx = 3, vy = 2}
local W, H = 300, 300
local cv
cv = ui.canvas{
  height = 300,
  on_draw = function(g, w, h)
    W, H = w, h
    g:clear("surface_alt")
    g:fill("accent")
    g:circle(ball.x, ball.y, 12)
  end,
  on_touch = function(e)
    if e.action == "down" then ball.x, ball.y = e.x, e.y end
    return true
  end,
}

local timer
local function start()
  if timer then return end
  timer = app.interval(33, function()
    ball.x = ball.x + ball.vx; ball.y = ball.y + ball.vy
    if ball.x < 12 or ball.x > W - 12 then ball.vx = -ball.vx end
    if ball.y < 12 or ball.y > H - 12 then ball.vy = -ball.vy end
    cv:invalidate()
  end)
end
local function stop() if timer then app.cancel(timer); timer = nil end end

return ui.page{
  title = "弹球", body = ui.column{padding = 12, children = {cv}},
  on_resume = start, on_pause = stop, on_destroy = stop,   -- 页面看不见时停掉动画
}
```

### 16.6 增删改查（storage 存索引 + fs 存正文）

完整版见 `client/miniapps/notes/`。核心思路：

```lua
local index = storage.get("idx") or {}                 -- {{id=, title=, updated=}, ...}
local function save_index() storage.set("idx", index) end
local function add(title, body)
  local id = "n" .. (storage.get("seq", 0) + 1)
  storage.set("seq", storage.get("seq", 0) + 1)
  fs.write("notes/" .. id .. ".txt", body)
  index[#index + 1] = {id = id, title = title, updated = os.time()}
  save_index()
  app.emit("notes_changed")                            -- 自定义事件通知列表页
end
```

---

## 17. 常见坑（按实际实现行为整理）

1. **`align` 的含义随控件不同**：文字类控件是文字对齐，其它控件是父容器内对齐；文字控件要在父容器里靠右请用 `layout_align = "right"`（并设 `width = "wrap"`）。
2. **控件方法必须用冒号**：`v:animate{...}`、`lv:refresh()`。写成 `v.animate{...}` 会把表当 `self`，出错。
3. **读取与方法同名的属性会拿到函数**：`v.size`、`v.select` 等（见 6.4）；想读尺寸用 `v:size()` 或 `v.width / v.height`。
4. **`children` 里不要有 `nil` 空洞**：`{a, nil, b}` 只会添加 `a`。可选控件写成 `cond and ui.x{...} or false`。
5. **只在回调里调 `nav.set_title` 等**：`nav.push(fn)` 的 `fn` 在新页面挂载前执行，这时调用会改到旧页面。
6. **`on_reach_top/bottom` 在列表短时立即触发**：加 `loading` / `has_more` 标志位。
7. **头部插入保持位置**：`lv.items = ...` 与 `lv:prepend_keep(n)` 必须在同一次回调里，中间不能 `sleep`/等回调。
8. **`oc.rpc(method, cb)`（不带参数表）也可以**，等价于 `oc.rpc(method, {}, cb)`。
9. **`app.http_get` 只返回 `body, err`**（A-chat 兼容）；新代码用 `http.get`，能拿到状态码和响应头。
10. **slider 的 `min/max/step` 总是先于 `value` 生效**，可以放在同一个表里。
11. **`ui.badge{count = 0}` 自动隐藏**，之后改 `count` 会自动显隐。
12. **bubble 改文字用 `bubble.label.text`**，不是 `bubble.text`。
13. **`ui.alert / ui.dialog / ui.toast / ui.loading` 不等待**；要等待用 `confirm/prompt/choose/menu`。
14. **`ui.prompt` 取消 = `nil`，空输入 = `""`（真值）**；先判 `nil` 再判空。
15. **`storage.get` 的默认值**：存过 `false` 时 `storage.get(k) or default` 会误用默认值，用 `storage.get(k, default)`。
16. **JSON/storage 表的混合键会变对象**；空表读回是 `{}`；数组里别放 `nil`。
17. **颜色数字要带 alpha**：`0xFF3B82F6`，不是 `0x3B82F6`。
18. **字符串是字节串**：中文长度、截断、`sub` 要按 UTF-8 处理；`string.format("%d", 3.5)` 会报错。
19. **`os.date` 只支持文档列出的格式符**；没有 `%A %B`。
20. **事件订阅要自己取消**：非根页面里的 `app.on` 在 `on_destroy` 里 `app.off`。未登录时订阅聊天事件也有效，登录后自动开始收到。
21. **定时器不会自动暂停**：页面被盖住后 `app.interval` 仍在跑，按需在 `on_pause` 里 `app.cancel`。
22. **写入 `data/` 图片**：显示用 `src = "data/x.png"` 或 `fs.path("x.png")`；包内资源只读。
23. **别在入口脚本里做耗时初始化**：4 秒看门狗。大数据解析拆成多步（`app.delay`）或放到按需时再做。
24. **`ui.tabs`（控件）必须给 `height`**；页面级 `tabs`（底部标签栏）不需要。
25. **打包后包内路径区分大小写**，文件名别带空格/中文以外的奇怪字符；`require("lib.x")` 对应 `lib/x.lua`。

## 附：media（录音 / 播放）与语音、文件消息

| 函数 | 说明 |
|---|---|
| `media.record_start([on_tick])` | 开始录音，返回 `true` 或 `false, err`。没有录音权限时会弹系统授权框并返回 `false`，授权后再调用。`on_tick(seconds)` 每秒回调；最长 60 秒，到时自动停止并触发 `app.on("record_auto_stopped", function(uri, ms) end)` |
| `media.record_stop([keep=true])` | 停止，返回 `uri, duration_ms`；太短（<0.8 秒）返回 `nil, err`；`keep=false` 丢弃 |
| `media.recording()` | 是否正在录音 |
| `media.play(key, url)` | 播放语音 / 音频（同一个 key 再调用一次即停止，和聊天页语音条一致） |
| `media.stop()` / `media.is_playing(key)` / `media.progress(key)` | 停止 / 是否在播 / 进度 0~1 |
| `oc.send_voice(type, id, uri, duration_ms [, cb])` | 发送语音（uri 用 `media.record_stop` 的返回值）→ `ok, err` |
| `oc.send_file(type, id, uri, name, size [, cb])` | 发送文件（uri / name / size 用 `app.pick_file` 的返回值）→ `ok, err` |

`oc.*` 读聊天数据和发消息的函数都会在主线程执行，在 async 协程里直接调用也是安全的。

## 附：music（音乐播放器）与 ui.lyrics（同步歌词）

适合做听歌类小程序（示例：内置的「听歌」`oc.music`，源码 `client/miniapps/music`）。

### music

整个 App 只有一个音乐播放器，同一时间归一个小程序使用；**小程序关闭（运行时销毁）时自动停止**。其它小程序在用时，读状态只会得到 `state = "idle"`，控制函数不起作用。来电 / 别的 App 播放时自动暂停（短暂打断结束后自动继续）。

| 函数 | 说明 |
|---|---|
| `music.play(url)` / `music.play{url=, headers=, title=, artist=, cover=, start=毫秒, autoplay=true}` | 加载并播放（替换当前）。`url` 支持 `http(s)://`、`file://`、`content://`、`data/xxx.mp3`（数据目录）；`headers` 是请求头表（Android 4.0+）。返回 `true` 或 `false, err` |
| `music.pause()` / `music.resume()` / `music.toggle()` | 暂停 / 继续 / 切换；`toggle` 返回切换后是否在播放 |
| `music.seek(ms)` | 跳到某时刻（准备中调用会在准备好后生效） |
| `music.stop()` | 停止并释放 |
| `music.volume([0~1])` | 读 / 设音量 |
| `music.state()` | `{state, playing, buffering, position, duration, buffered, url, title, artist, cover, volume}`；`state` 为 `idle` `preparing` `playing` `paused` `completed` `error` `stopped`，`buffered` 0~100 |
| `music.position()` / `music.duration()` / `music.playing()` | 毫秒 / 毫秒 / 是否在播放 |

事件：`app.on("music", function(event, info, detail) end)`，`info` 同 `music.state()`：

| event | detail |
|---|---|
| `"state"` | 新状态名 |
| `"prepared"` | 总时长（毫秒，字符串）；可在这里判断「只拿到试听片段」并 `music.stop()` |
| `"completed"` | — 播完（自己决定下一首 / 单曲循环） |
| `"error"` | 错误说明 |
| `"buffering"` | `"1"` 开始缓冲 / `"0"` 结束 |
| `"buffer"` | 已缓冲百分比 |
| `"seeked"` | 定位完成后的位置 |
| `"interrupted"` | `"loss"` / `"transient"`：被其它音频打断而暂停 |

### ui.lyrics

原生同步歌词控件（行为参考 Apple Music：换句时邻近歌词按弹簧错峰滚动，当前句提亮放大，远处歌词按距离模糊变暗；网易云 YRC 逐词歌词柔边高亮、唱到的字上浮，长音逐字放大带辉光；长间奏显示三个点；手指上下拖动可预览，2.8 秒后自动回到当前句；点击某句跳到该处播放）。**默认自动跟随 `music` 播放器的进度**，不用每帧喂时间。

```lua
local lv = ui.lyrics{weight = 1, color = "#FFFFFFFF", text_size = 23,
  on_seek = function(ms) end}            -- 点击某句：已自动 music.seek，这里可做额外处理
lv:set_lyrics("[00:01.00]第一句\n[00:05.20]第二句")              -- 字符串 = LRC
lv:set_lyrics{lrc = lrc, yrc = yrc, translation = tlyric, roman = romalrc}  -- 网易云逐词 + 翻译 + 罗马音
```

| 属性 / 方法 | 说明 |
|---|---|
| `lyrics`（`lrc`）/ `lv:set_lyrics(x)` | 字符串（LRC，支持 `[offset:]`、一行多个时间）或表 `{lrc, yrc, translation|tlyric, roman}`；`nil` 清空。方法返回解析出的行数 |
| `message` | 没有歌词时居中显示的文字（如「正在加载歌词…」） |
| `color` | 文字颜色（各状态的透明度由控件控制） |
| `text_size` | 字号 sp，默认 22；翻译 / 罗马音为 0.59 倍 |
| `align` | `"left"`（默认）/ `"center"` |
| `anchor` | 当前句在控件里的纵向位置 `0.1~0.9`（超界自动钳制），默认 `0.36` |
| `side_padding` | 左右留白 dp，默认 20 |
| `follow` | 默认 `true` 跟随 `music`；`false` 时用 `lv:set_time(ms[, playing])` 或属性 `time` / `playing` 手动喂进度 |
| `lv:seek_to(ms)` | 立即定位（不播放错峰动画），拖动进度条松手后调用 |
| 事件 `on_seek(ms)` | 点击某句 |

普通 LRC 没有逐词和句末时间，只做逐行效果，不会伪造逐词同步；间奏三点只在逐词歌词（有真实句末时间）且间隔 ≥ 7 秒时出现。


---

## 附 2：系统返回链、多层级嵌套与朋友圈分享

### 1. 统一系统返回拦截链（物理返回键 / 左边缘右滑手势 / 顶栏返回按钮一致）

每次触发返回时，宿主按以下优先级依次尝试消费，返回 `true` 即拦截不退页（右滑手势被拦截时会自动平滑弹回原位）：

1. **当前页可见的最深层 `ui.navigator`**：若 `depth() > 1`，自动 `pop()` 一层子视图；
2. **当前页 `ui.page{ on_back = function() return true end }`**；
3. **全局监听 `app.on("back", function(depth) return true end)`**；
4. **小程序页面栈 `nav.pop()`**（若已是根页面：已开启后台运行时转入后台驻留并触发 `"background"`；否则销毁退出并向父小程序回传结果）。

### 2. 多级页面栈传参与结果回传（`nav`）及局部子路由（`ui.navigator`）

| 接口 | 说明 |
|---|---|
| `nav.push(page_or_fn[, params])` | 推入新页面，`params` 自动挂在目标页面表 `page.params`（若是函数则作为参数传入） |
| `local res = await(nav.push_for_result(page_or_fn[, params]))` | 推入子页面并在 async 协程中等待其关闭返回的数据（也支持传回调 `cb(res)`） |
| `nav.pop([count[, result]])` / `nav.pop(result_table)` | 弹出顶部 `count` 页（默认 1），并将 `result` 回传给 `push_for_result` |
| `nav.can_pop()` / `nav.depth()` | 当前小程序页面栈是否可继续回退（`depth > 1`）/ 当前栈深 |
| `local nv = ui.navigator{root = v, animate = true, on_change = fn}` | 局部容器内嵌多级视图栈，支持 `:push(v)` / `:pop()` / `:replace(v)` / `:pop_to_root()` / `:can_pop()` / `:depth()` |

### 3. 跨小程序嵌套调用栈（MiniApp-in-MiniApp，上限 5 层）

```lua
async(function()
  local ok, res, err = await(app.open_miniapp{
    app_id = "oc.picker",
    page = "select",
    query = { mode = "color" }
  })
  if ok and res then app.toast("子小程序返回：" .. tostring(res.hex)) end
end)

-- 子小程序内读取来源并带结果退出：
-- app.launch.scene == "miniapp", app.launch.from = { app_id = "...", app_name = "..." }
app.exit({ hex = "#3D546A" })
```

### 4. 分享小程序卡片到朋友圈

胶囊菜单「···」自带「分享到朋友圈」；代码内也可调用（必须由用户在弹出的确认框点「发表」才会发出）：

```lua
local ok, moment_id, err = await(app.share_moment{
  title = "来看看我的 3D 作品",
  desc = "60fps 实时渲染",
  page = "viewer",
  query = { id = "42" },
  image = "ocmedia://pub/...", -- 可选封面图
  content = "太丝滑啦！"       -- 可选预填配文
})
```

### 5. 接收 Android 系统分享面板数据（`scene == "system_share"`）

用户在其他 App 点击系统「分享」并选择「分享到oldchat」或 Direct Share 顶排小程序图标后，宿主会自动将分享的文件转存至该小程序的 `dataDir/shared/` 沙箱目录，并通过 `app.launch`（或运行中 `"launch"` 事件）传入：

```lua
local function handle_launch(info)
  if info and info.scene == "system_share" and info.share then
    local s = info.share -- { action="send"|"send_multiple", mime="...", subject="...", text="...", files={...} }
    if s.files and #s.files > 0 then
      local f = s.files[1] -- { name="...", path="shared/xxx", uri="file://...", size=123, mime="..." }
      local content = fs.read(f.path) -- 直接免权限读取沙箱内分享文件
      app.toast("收到分享文件：" .. tostring(f.name))
    elseif s.text and #s.text > 0 then
      app.toast("收到分享文本：" .. s.text)
    end
  end
end

handle_launch(app.launch)
app.on("launch", handle_launch)
```

---

## 附 3：二进制缓冲 `buf`、WebAssembly `wasm` 与双模 3D 渲染（`gfx3d` / `ui.gl_canvas`）

### 1. 零拷贝 Little-Endian 缓冲 `buf`

- 构造：`buf.alloc(bytes)`（上限 16 MiB）、`buf.from_f32{...}`、`buf.from_i16{...}`、`buf.from_u8{...}`、`buf.from_string(s)`。
- 方法（字节偏移 `offset` 从 `0` 开始）：`#b` / `b:len()`、`b:get_u8/set_u8`、`b:get_i16/set_i16`、`b:get_i32/set_i32`、`b:get_f32/set_f32`、`b:get_f64/set_f64`、`b:write_f32(off, tbl)`（返回写入字节数）、`b:slice(off[, len])`、`b:fill(val[, off, len])`（返回 `b`）、`b:copy_from(dstOff, srcBuf[, srcOff, len])`（返回拷贝字节数）、`b:to_string([off, len])`。

### 2. WebAssembly MVP 虚拟机 `wasm`

支持包内 `.wasm` 二进制模块、`LuaBuffer` 或原始字节串（模块上限 **8 MiB**；⚠️ 读取沙盒私有数据目录文件须写 **`"data:xxx.wasm"`** 前缀，而非 `"data/"`）；导出内存 `inst.memory` 为零拷贝 `LuaBuffer`（`memory.grow` 后自动同步），导出全局变量对象支持 `g.mutable`、`g:get()`/`g:set(v)`、`g.value` 及直接调用 `g()`/`g(v)`：

```lua
local inst = wasm.load("physics.wasm", {
  env = { sin = math.sin, cos = math.cos }
})
local step_ok = inst.exports.step(0.016)
local verts_buf = inst.memory:slice(inst.exports.verts_ptr(), 36 * 12)
```

### 3. 原生 3D 数学与批量软光栅（全机型兼容，零 GC）

- `gfx3d`：`mat4()`、`perspective(fovDeg, aspect, near, far)`、`ortho(...)`、`look_at(ex,ey,ez, cx,cy,cz, ux,uy,uz)`、`mul(a,b)`、`invert(m)`、`transpose(m)`、`translate`、`rotate`、`scale`、`transform_point`、`to_buf`；`Mat4` 对象同时支持 `*` 乘法运算符重载及面向对象方法（`m:mul / invert / transpose / identity / clone / translate / rotate / scale / transform_point / to_buf`）。
- 批量网格变换投影 + 2D 画布硬件网格直绘（`project_mesh` 还支持 `model` 法线矩阵、`viewport`、`near=0.001`、`ambient=0.35`、`index_base` 及逐面/逐顶点 `colors`）：
  ```lua
  local cv = ui.canvas{
    weight = 1, fps = 60,
    on_draw = function(g, w, h, dt)
      angle = angle + dt * 60
      local mvp = gfx3d.mul(gfx3d.perspective(55, w / h, 0.1, 100),
                  gfx3d.rotate(gfx3d.look_at(0, 1.8, 4, 0, 0, 0, 0, 1, 0), angle, 0, 1, 0))
      local proj = gfx3d.project_mesh{
        vertices = cube_verts, indices = cube_idx, normals = cube_norms,
        mvp = mvp, width = w, height = h, cull_back = true, sort_depth = true,
        base_color = "#4A90E2", light_dir = {0.4, 0.8, 0.6}
      }
      g:clear("#10141C")
      g:triangles(proj) -- 底层直调 Canvas.drawVertices，零 GC 一次画完
    end
  }
  ```

### 4. OpenGL ES 2.0 硬件加速视图 `ui.gl_canvas`

> 单位说明：`on_init(gl, w, h)`、`on_resize(gl, w, h)`、`on_draw(gl, w, h, dt)` 中的 `w, h` 为 **Surface 像素（px）**，而 `on_touch(e)` 的 `x, y, width, height` 为 **dp**。创建索引缓冲请传 `gl:buffer(b, "index")`，绑定纹理请按 `gl:bind_texture(tex, unit)` 顺序传参。

```lua
local glv = ui.gl_canvas{
  weight = 1, fps = 60,
  on_init = function(gl, w, h)
    prog = gl:shader(vert_glsl, frag_glsl)
    vbo = gl:buffer(buf.from_f32{ 0,0.6,0, -0.6,-0.5,0, 0.6,-0.5,0 })
    gl:depth_test(true)
  end,
  on_draw = function(gl, w, h, dt)
    gl:clear_color(0.06, 0.08, 0.11, 1)
    gl:clear(true, true)
    gl:use(prog)
    gl:uniform(prog, "u_mvp", mvp_mat)
    gl:attrib(prog, "a_pos", vbo, 3, 12, 0)
    gl:draw_arrays("triangles", 0, 3)
  end
}
```


---

## 附 4：后台运行、独立 OAuth 登录、用户确认分享与旧币支付（开发者后端接入指南）

> **关于开发者自建服务器凭证**：
> 对接 OAuth 网络换牌或旧币支付服务端下单/查单前，请在旧聊 App **「发现 → 小程序 → 右上角 `⋯` → 开发者开放凭证」** 中创建你的应用，获取专属 `client_id`（`ocapp_...`）与 `client_secret`（`ocsec_...`，仅保存在你自己的后端服务器，**严禁硬编码进 `.cip` 小程序包**）。

### 1. 小程序后台运行支持（需向用户申请权限）

默认情况下，用户关闭小程序根页面时会立即销毁运行时释放内存。听歌、联机游戏挂机、番茄钟提醒等场景可向用户申请后台运行权限：

| 函数 / 事件 | 说明 |
|---|---|
| `local ok = await(app.request_background([reason]))` | 向用户弹出原生权限申请框（展示 `reason` 理由），用户点击「允许」返回 `true` 并按 `app_id` 持久化记录；已授权时直接返回 `true` |
| `app.has_background_permission()` | 当前是否已获用户授予后台运行权限（布尔值） |
| `app.set_background_enabled(bool)` / `app.is_background_enabled()` | 控制/查询退出根页面时是否驻留后台（需先获得权限） |
| `app.on("background", function() end)` | 用户退出界面转入后台驻留时触发（定时器、`music`、网络请求继续保持存活） |
| `app.on("foreground", function() end)` | 用户从小程序宫格或顶部状态条重新唤回前台时触发 |

- **资源守护说明**：为兼顾 16MB 内存老机型，全客户端最多同时保留 **2 个** 后台小程序实例（超出时自动优雅销毁最早转入后台的实例），且用户可随时在小程序页顶部「后台运行中」状态条或右上角 `···` 胶囊菜单一键停止/撤销权限。

```lua
async(function()
  local granted = await(app.request_background("用于退出界面后继续在后台播放音乐与同步歌词"))
  if granted then
    app.set_background_enabled(true)
    app.toast("已开启后台运行")
  end
end)
```

### 2. 独立 OldChat OAuth 开放认证（本地小程序 + 网页网络双模）

- **严格权限隔离设计**：OAuth 签发的 `ocoa_...` 令牌独立存储，**与用户的旧聊主登录态完全物理隔离**——它**不能**调用 `/v3/rpc`，**不能**读取任何聊天记录、好友列表或群聊消息，仅能用于向旧聊开放网关核验用户的公开身份（`open_id`、`uid_code`、昵称、头像、称号）。
- **`open_id` 稳定性**：同一旧聊用户在同一个 `client_id` 下的 `open_id`（`oid_...`）恒定不变，可直接作为你自家数据库的用户唯一主键。

#### 方式 A：小程序内原生授权（推荐）

```lua
async(function()
  local grant, err = await(oc.oauth{
    client_id = "ocapp_xxxxxxxx", -- 无后端纯本地识别也可省略，自动使用 miniapp:<app_id>
    scopes = { "profile" },
    state = "room_42"
  })
  if not grant then
    app.toast("授权取消：" .. tostring(err))
    return
  end
  -- grant = { token = "ocoa_...", code = "occd_...", open_id = "oid_...", expires_at = ... }
  -- 将 grant.token（或一次性 grant.code）发给你的开发者服务器验明正身（http.post 传表自动编码为 JSON）：
  local resp = http.post("https://your-server.example.com/api/login", {
    oauth_token = grant.token
  })
end)
```

#### 方式 B：网页 / 外部应用标准 OAuth2 授权码流

1. 引导浏览器跳转：`https://oc.mcl0.cn/open/oauth/authorize?client_id=ocapp_xxx&redirect_uri=https://your-site.com/cb&state=xyz&scope=profile`（需先在「开发者开放凭证」配置回调地址前缀）；
2. 用户确认授权后重定向至 `redirect_uri?code=occd_xxx&state=xyz`（`code` 5 分钟有效且单次消费防重放）；
3. 开发者服务器后台 `POST https://oc.mcl0.cn/open/oauth/token`（支持 JSON、form-urlencoded、Basic Auth 或 `X-Client-ID` / `X-Client-Secret`）换取 `{ "ok": true, "access_token": "ocoa_...", "token": "ocoa_...", "token_type": "Bearer", "open_id": "oid_...", "expires_at": ... }`；
4. 退出或解绑时可调用 `POST https://oc.mcl0.cn/open/oauth/revoke`（传 `{ "access_token": "ocoa_..." }` 或 `Authorization: Bearer ocoa_...`）吊销令牌。

#### 开发者服务器查询用户身份（`GET / POST https://oc.mcl0.cn/open/oauth/userinfo`）

```bash
curl -H "Authorization: Bearer ocoa_xxxxxxxxxxxxxxxx" https://oc.mcl0.cn/open/oauth/userinfo
# 返回：
# {"ok":true,"open_id":"oid_...","uid":10086,"uid_code":"USR-8A9B2C","username":"bob",
#  "display_name":"Bob","avatar_url":"ocmedia://pub/...","title":"先锋","title_color":"#4A90E2","client_id":"ocapp_...","scopes":"profile","expires_at":...}
```

### 3. 用户确认式发消息与文件分享 API（`oc.send_message` / `oc.share_file`）

为防止恶意小程序静默骚扰好友或群聊，所有第三方小程序对外发送消息、图片、语音或文件**一律经过原生界面由用户预览并点击确认**后才会发出：

| 函数 | 说明 |
|---|---|
| `local ok, sent, err = await(oc.send_message{ text=, image=, target= })` | 发送文本或图片消息。**不传 `target` 时自动拉起原生「选择聊天」页**（支持最近会话/好友/群聊多选 + 发送前内容预览确认）；传 `target = { type = "group" \| "direct", id = "123" }` 时直接弹出单会话预览确认框 |
| `local ok, sent, err = await(oc.share_file{ path=, name=, target= })` | 将小程序沙盒 `data/` 下的文件（如导出的存档、战报、生成的表格）或本地文件分享至聊天。自动计算体积并展示 `[文件] 名称 (大小)` 预览确认窗，不传 `target` 时同样拉起会话选择器 |

```lua
async(function()
  -- 1. 生成一份战报保存到小程序沙盒目录并让用户选群/好友分享出去
  fs.write("battle_report.txt", "第 12 局战绩：得分 9800\n达成三星通关！")
  local ok, count, err = await(oc.share_file{
    path = "battle_report.txt",
    name = "我的通关战报.txt"
  })
  if ok then app.toast("已分享到 " .. count .. " 个聊天") end

  -- 2. 向指定群聊或让用户选择好友发送战绩消息（弹出原生确认框）
  await(oc.send_message{ text = "我在旧聊小程序破纪录啦，快来挑战！" })
end)
```

### 4. 小程序「旧币支付」API（`oc.pay` + 开发者后端权威查单）

涉及虚拟道具解锁、打赏或增值服务时，可通过 `oc.pay` 拉起客户端防篡改原生 **「旧币收银台」**。强烈建议配合开发者自建服务器完成 **「后端预下单 → 客户端收银台确认 → 后端权威查单/Webhook 发货」** 闭环（切勿仅凭前端返回值直接发货）：

#### 第 1 步：开发者服务器调用 `POST https://oc.mcl0.cn/open/pay/create` 创建预支付单
- 请求 JSON（`amount` 限制为整数 **`1..10000000`** 旧币，同一 `(client_id, out_trade_no)` 幂等，参数不一致返回 HTTP `409 ORDER_MISMATCH`；`notify_url` 须为公网地址，禁止 `localhost`/内网私有 IP 否则报错 `INVALID_NOTIFY_URL`；收款方自动锁定为该 `client_id` 所属开发者账号）：
  ```json
  {
    "client_id": "ocapp_xxxxxxxx",
    "client_secret": "ocsec_xxxxxxxxxxxxxxxx",
    "out_trade_no": "ORDER_20261201_0001",
    "amount": 50,
    "title": "无限关卡通行证",
    "attach": "uid=42",
    "notify_url": "https://your-server.example.com/api/ocpay/webhook"
  }
  ```
- 返回 JSON：`{ "ok": true, "prepay_id": "ocpre_...", "order_no": "ocpay_...", "out_trade_no": "...", "amount": 50, "title": "...", "status": "pending", "expires_at": ... }`。将 `prepay_id` 返回给你的小程序前端。

#### 第 2 步：小程序调用 `oc.pay` 拉起原生「旧币收银台」
```lua
async(function()
  -- 1) 向你自己的后端请求创建订单，拿到 prepay_id（http.post 传表自动编码 JSON）
  local r, err = http.post("https://your-server.example.com/api/buy", { item_id = "vip_pass" })
  if not r or not r.ok then app.toast("下单失败：" .. tostring(err or (r and r.status))) return end
  local data = r.json or json.decode(r.body)

  -- 2) 拉起旧聊原生收银台（展示商品名、收款商户、应付旧币与当前余额，用户点确认后原子转账）
  local paid, pay_err, code = oc.pay{ prepay_id = data.prepay_id }
  if not paid then
    app.toast("未完成支付：" .. tostring(pay_err))
    return
  end

  -- 3) 通知你的后端查单发货
  http.post("https://your-server.example.com/api/deliver", { order_no = paid.order_no })
  app.toast("购买成功，道具已到账！")
end)
```
> *注：纯单机赞赏等无后端场景，也可直接传 `oc.pay{ app_id = app.id, out_trade_no = "TIP_" .. os.time(), amount = 10, title = "请作者喝汽水" }`（`app_id` 可省略，宿主会自动注入当前小程序 `app.id`；已上架商店的小程序自动入账给上架作者，未上架测试包可通过 `to_uid` 指定收款 UID）。*

#### 第 3 步：开发者服务器权威查单或校验 Webhook 签名
- **主动查单（推荐）**：`GET / POST https://oc.mcl0.cn/open/pay/query`（传 `client_id`、`client_secret` 与 `order_no` 或 `out_trade_no`），核对返回中 `"ok": true`、`"status": "paid"` 且 `"amount"` 与商品价格一致后再发货！
- **异步 Webhook 验签**：若下单时填写了公网 `notify_url`，支付成功时旧聊服务端会异步 `POST` 订单 JSON（含 `event: "pay.succeeded"`, `client_id`, `order_no`, `prepay_id`, `out_trade_no`, `amount`, `title`, `attach`, `payer_open_id`, `paid_at`），并附带请求头 `X-OC-Signature: sha256=<HMAC_SHA256(raw_body, client_secret)>`，服务端比对 HMAC 签名一致即可安全入账。

---

## 附录：示例源码

以下是四个内置示例的完整源码（与 App 内置版本一致），可以照抄改写。

### 控件演示（`oc.demo`）

旧聊 Next 小程序全控件演示：布局、控件、列表、弹窗、动画、存储、网络与画布。

下载：`http://oc.mcl0.cn/miniapp/samples/oc.demo.cip`

`main.lua`

```lua
-- 控件演示（oc.demo）
-- 入口脚本必须 return ui.page{...}。底部 6 个标签，每个标签一个模块（用 require 拆分）。
local tab_layout  = require("tab_layout")
local tab_widgets = require("tab_widgets")
local tab_list    = require("tab_list")
local tab_dialogs = require("tab_dialogs")
local tab_data    = require("tab_data")
local tab_canvas  = require("tab_canvas")

local TITLES = {"布局", "控件", "列表", "弹窗", "数据", "画布"}
local CANVAS_TAB = 6
local current = 1
local resumed = true

-- 画布标签的动画定时器：只在「页面可见 且 选中画布标签」时运行，其余时间停掉省电
local function sync_canvas()
  tab_canvas.set_active(resumed and current == CANVAS_TAB)
end

return ui.page{
  title = "控件演示",
  subtitle = TITLES[1],
  tabs = {
    {title = "布局", icon = "home",     view = tab_layout.build()},
    {title = "控件", icon = "set_info", view = tab_widgets.build()},
    {title = "列表", icon = "contacts", view = tab_list.build()},
    {title = "弹窗", icon = "chat",     view = tab_dialogs.build()},
    {title = "数据", icon = "refresh",  view = tab_data.build()},
    {title = "画布", icon = "disc",     view = tab_canvas.build()},
  },
  selected = 1,
  -- 点击标签栏时触发：idx 为 1 起的下标，same 表示点的是当前已选中的标签
  on_tab = function(idx, same)
    current = idx
    nav.set_title("控件演示", TITLES[idx] or "")
    sync_canvas()
  end,
  on_resume = function() resumed = true; sync_canvas() end,
  on_pause = function() resumed = false; sync_canvas() end,
  on_destroy = function() tab_canvas.set_active(false) end,
  on_theme = function() app.log("主题已切换，当前强调色", theme.accent) end,
}
```

`manifest.json`

```json
{
  "id": "oc.demo",
  "name": "控件演示",
  "description": "旧聊 Next 小程序全控件演示：布局、控件、列表、弹窗、动画、存储、网络与画布。",
  "author": "旧聊",
  "version": 1,
  "version_name": "1.0.0",
  "icon": "icon.png",
  "entry": "main.lua"
}
```

`tab_canvas.lua`

```lua
-- 标签 6：canvas 绘图 + 触摸 + app.interval 动画循环
-- 画布 API：on_draw(g, w, h) 里用 g:xxx 绘图，坐标单位 dp；on_touch(e) 收触摸事件。
-- 要重绘时调用 view:invalidate()。
local M = {}

local MAX_BALLS = 30

local state = {
  w = 300, h = 300,        -- 画布尺寸（on_draw 时更新）
  balls = {},              -- 小球：{x, y, vx, vy, r, color}
  trail = {},              -- 手指轨迹：{x1, y1, x2, y2, ...}
  angle = 0,               -- 旋转角度
  touching = false,
}
local cv                   -- 画布控件
local info                 -- 状态文字
local timer                -- app.interval 返回的定时器 id

local COLORS = {"#FF3B82F6", "#FF10B981", "#FFF59E0B", "#FFEF4444", "#FF8B5CF6"}

local function add_ball(x, y)
  if #state.balls >= MAX_BALLS then table.remove(state.balls, 1) end
  state.balls[#state.balls + 1] = {
    x = x, y = y,
    vx = (math.random() - 0.5) * 8,
    vy = (math.random() - 0.5) * 8,
    r = 6 + math.random() * 8,
    color = COLORS[math.random(1, #COLORS)],
  }
end

-- 每帧推进一步：小球碰到边界反弹
local function step()
  state.angle = (state.angle + 3) % 360
  for _, b in ipairs(state.balls) do
    b.x = b.x + b.vx
    b.y = b.y + b.vy
    if b.x < b.r then b.x = b.r; b.vx = -b.vx end
    if b.x > state.w - b.r then b.x = state.w - b.r; b.vx = -b.vx end
    if b.y < b.r then b.y = b.r; b.vy = -b.vy end
    if b.y > state.h - b.r then b.y = state.h - b.r; b.vy = -b.vy end
  end
end

local function draw(g, w, h)
  state.w, state.h = w, h
  g:clear("surface_alt")

  -- 网格
  g:stroke(1, "divider")
  for x = 40, w, 40 do g:line(x, 0, x, h) end
  for y = 40, h, 40 do g:line(0, y, w, y) end

  -- 中间旋转的方块：save / translate / rotate / restore
  g:save()
  g:translate(w / 2, h / 2)
  g:rotate(state.angle)
  g:fill("#55FF9800")
  g:rect(-34, -34, 68, 68, 10)
  g:restore()

  -- 右上角扇形进度（arc）
  g:fill("#664CAF50")
  g:arc(w - 54, 10, 44, 44, -90, state.angle, true)

  -- 三角形（poly）
  g:fill("#663B82F6")
  g:poly({14, h - 14, 44, h - 14, 29, h - 44})

  -- 小球
  for _, b in ipairs(state.balls) do
    g:fill(b.color)
    g:circle(b.x, b.y, b.r)
  end

  -- 手指轨迹
  local t = state.trail
  if #t >= 4 then
    g:stroke(3, "accent")
    g:line_cap("round")
    for i = 1, #t - 3, 2 do
      g:line(t[i], t[i + 1], t[i + 2], t[i + 3])
    end
  end

  -- 文字：y 是文字顶部
  g:color("text")
  g:text("触摸画线，抬手生成小球", 10, 8, 13)
  local tw = g:measure("w=" .. math.floor(w) .. " h=" .. math.floor(h), 11)
  g:color("hint")
  g:text("w=" .. math.floor(w) .. " h=" .. math.floor(h), w - tw - 10, h - 20, 11)
end

local function touch(e)
  local x, y = e.x, e.y
  if e.action == "down" then
    state.touching = true
    state.trail = {x, y}
  elseif e.action == "move" then
    local t = state.trail
    t[#t + 1] = x
    t[#t + 1] = y
    if #t > 240 then table.remove(t, 1); table.remove(t, 1) end   -- 轨迹最多 120 个点
  elseif e.action == "up" or e.action == "cancel" then
    state.touching = false
    state.trail = {}
    if e.action == "up" then add_ball(x, y) end
  end
  if info then
    info.text = string.format("%s  x=%d  y=%d  小球 %d 个", e.action, math.floor(x), math.floor(y), #state.balls)
  end
  if cv then cv:invalidate() end
  return true                  -- 返回 true（或不返回）表示消费触摸事件
end

-- 外部（main.lua）按页面可见性开关动画循环
function M.set_active(on)
  if on and not timer then
    timer = app.interval(33, function()
      step()
      if cv then cv:invalidate() end
    end)
  elseif not on and timer then
    app.cancel(timer)
    timer = nil
  end
end

function M.build()
  info = ui.text{text = "触摸画布试试", size = 12, color = "text2"}
  cv = ui.canvas{height = 320, on_draw = draw, on_touch = touch}
  for _ = 1, 3 do add_ball(100, 100) end
  return ui.column{
    padding = 12,
    spacing = 8,
    children = {
      cv,
      info,
      ui.row{spacing = 8, children = {
        ui.button{text = "加一个球", weight = 1, on_click = function() add_ball(state.w / 2, state.h / 2) end},
        ui.button{text = "清空", weight = 1, on_click = function()
          state.balls = {}
          cv:invalidate()
        end},
      }},
    },
  }
end

return M
```

`tab_data.lua`

```lua
-- 标签 5：动画 / 存储（storage + fs）/ 网络（http）
local M = {}

local function heading(text)
  return ui.text{text = text, size = 13, bold = true, color = "text2"}
end

function M.build()
  -- ========== 动画 ==========
  local box = ui.card{height = 64, gravity = "center", children = {
    ui.text{text = "我是动画对象", center = true, bold = true},
  }}

  local function reset()
    box:animate{x = 0, y = 0, scale = 1, rotation = 0, alpha = 1, duration = 200}
  end

  -- ========== 存储 ==========
  local count = storage.get("demo_count", 0)          -- 第二个参数是默认值；数字存取后仍是数字
  local counter = ui.text{}
  local stored = ui.text{size = 12, color = "text2"}
  local function refresh_storage()
    counter.text = "点击计数（持久化）：" .. count
    stored.text = "storage.keys() = " .. json.encode(storage.keys())
  end
  refresh_storage()

  local file_info = ui.text{size = 12, color = "text2", text = "fs：尚未写入"}

  -- ========== 网络 ==========
  local net = ui.text{text = "（点击按钮发起请求）", size = 12, color = "text2"}

  local function show_resp(resp, err)
    if not resp then net.text = "网络错误：" .. tostring(err); return end
    if not resp.ok then net.text = "HTTP " .. resp.status; return end
    local j = resp.json or {}                          -- Content-Type 为 json 时自动解析
    local ua = j.headers and j.headers["User-Agent"]
    net.text = string.format("HTTP %d\norigin: %s\nurl: %s\nUser-Agent: %s",
      resp.status, tostring(j.origin), tostring(j.url), tostring(ua))
  end

  return ui.scroll{
    padding = 12,
    spacing = 8,
    children = {
      heading("animate"),
      box,
      ui.row{spacing = 6, children = {
        ui.button{text = "淡出淡入", weight = 1, on_click = function()
          box:animate({alpha = 0.2, duration = 300}, function()     -- 第二个参数是结束回调
            box:animate{alpha = 1, duration = 300}
          end)
        end},
        ui.button{text = "右移", weight = 1, on_click = function()
          box:animate{x = 60, duration = 400, ease = "overshoot"}
        end},
        ui.button{text = "缩放旋转", weight = 1, on_click = function()
          box:animate{scale = 0.8, rotation = 8, duration = 400}
        end},
      }},
      ui.row{spacing = 6, children = {
        ui.button{text = "弹跳", weight = 1, on_click = function()
          box:animate({y = -24, duration = 300, ease = "bounce"}, function()
            box:animate{y = 0, duration = 300, ease = "bounce"}
          end)
        end},
        ui.button{text = "摇一摇(async)", weight = 1, on_click = function()
          async(function()
            for _ = 1, 3 do
              box:animate{x = 24, duration = 80}
              sleep(100)
              box:animate{x = -24, duration = 80}
              sleep(100)
            end
            box:animate{x = 0, duration = 80}
          end)
        end},
        ui.button{text = "复位", weight = 1, on_click = reset},
      }},

      heading("storage（键值，SharedPreferences）"),
      counter,
      ui.row{spacing = 6, children = {
        ui.button{text = "+1", weight = 1, on_click = function()
          count = count + 1
          storage.set("demo_count", count)
          refresh_storage()
        end},
        ui.button{text = "存一个表", weight = 1, on_click = function()
          storage.set("demo_profile", {name = "旧聊", tags = {"a", "b"}, at = app.now()})
          local p = storage.get("demo_profile")                      -- 读回来仍是表
          ui.toast("读回：" .. json.encode(p))
          refresh_storage()
        end},
        ui.button{text = "清空", weight = 1, on_click = function()
          storage.clear()
          count = 0
          refresh_storage()
        end},
      }},
      stored,

      heading("fs（小程序私有数据目录，升级保留）"),
      file_info,
      ui.row{spacing = 6, children = {
        ui.button{text = "写文件", weight = 1, on_click = function()
          local ok, err = fs.write("demo/hello.txt", "你好，旧聊！\n" .. os.date("%Y-%m-%d %H:%M:%S") .. "\n")
          if not ok then ui.toast("写入失败：" .. tostring(err)); return end
          file_info.text = "已写入 demo/hello.txt，" .. fs.size("demo/hello.txt") .. " 字节"
        end},
        ui.button{text = "读文件", weight = 1, on_click = function()
          local data, err = fs.read("demo/hello.txt")
          if not data then file_info.text = "读取失败：" .. tostring(err); return end
          file_info.text = "读到：" .. data
        end},
        ui.button{text = "删除", weight = 1, on_click = function()
          file_info.text = fs.delete("demo/hello.txt") and "已删除" or "文件不存在"
        end},
      }},

      heading("http（可跨线程回调，也可 async 直接取返回值）"),
      net,
      ui.button{text = "http.get（async 风格）", on_click = function()
        async(function()
          ui.loading("请求中…")
          local resp, err = http.get("https://httpbin.org/get", {timeout = 10000, headers = {Accept = "application/json"}})
          ui.loading(false)
          show_resp(resp, err)
        end)
      end},
      ui.button{text = "http.post JSON（回调风格）", on_click = function()
        net.text = "请求中…"
        http.post("https://httpbin.org/post", {hello = "world", n = 1}, function(resp, err)
          if not resp or not resp.ok then show_resp(resp, err); return end
          local j = resp.json or {}
          net.text = "服务端收到的 JSON：" .. json.encode(j.json or {})
        end)
      end},
    },
  }
end

return M
```

`tab_dialogs.lua`

```lua
-- 标签 4：弹窗。每种弹窗给出「回调风格」和「async/await 风格」两种写法
local M = {}

local function heading(text)
  return ui.text{text = text, size = 13, bold = true, color = "text2"}
end

function M.build()
  local out = ui.text{text = "（弹窗结果显示在这里）", color = "accent"}
  local function say(s) out.text = tostring(s) end

  local menu_btn
  menu_btn = ui.button{text = "menu 弹出菜单（锚点为按钮）", on_click = function()
    ui.menu(menu_btn, {"复制", {text = "分享", icon = "send"}, {text = "删除", danger = true}}, function(i)
      say("menu → " .. tostring(i))          -- 点空白处取消时 i 为 nil
    end)
  end}

  return ui.scroll{
    padding = 12,
    spacing = 8,
    children = {
      out,

      heading("toast / alert"),
      ui.row{spacing = 8, children = {
        ui.button{text = "toast", weight = 1, on_click = function() ui.toast("这是一条 Toast") end},
        ui.button{text = "alert", weight = 1, on_click = function()
          ui.alert("标题", "alert 只有一个「确定」按钮", function() say("alert 已关闭") end)
        end},
      }},

      heading("confirm"),
      ui.button{text = "confirm（回调）", on_click = function()
        ui.confirm("确定要继续吗？", function(ok) say("confirm → " .. tostring(ok)) end)
      end},
      ui.button{text = "confirm（async，danger 样式）", on_click = function()
        async(function()
          local ok = ui.confirm{title = "删除", message = "删除后无法恢复", ok = "删除", cancel = "再想想", danger = true}
          say("confirm → " .. tostring(ok))
        end)
      end},

      heading("prompt"),
      ui.button{text = "prompt（回调）", on_click = function()
        -- ui.prompt(title, hint, 初始文本, callback)；取消时回调收到 nil
        ui.prompt("你的名字", "请输入…", "旧聊", function(text) say("prompt → " .. tostring(text)) end)
      end},
      ui.button{text = "prompt（async，数字，最多 6 位）", on_click = function()
        async(function()
          local text = ui.prompt{title = "输入数字", hint = "1~6 位", input_type = "number", max_length = 6}
          say("prompt → " .. tostring(text))
        end)
      end},

      heading("choose / menu"),
      ui.button{text = "choose（回调）", on_click = function()
        ui.choose("选择水果", {"苹果", "香蕉", "橙子"}, function(i) say("choose → " .. tostring(i)) end)
      end},
      ui.button{text = "choose（async，默认选中第 2 项）", on_click = function()
        async(function()
          local i = ui.choose{title = "选择颜色", items = {"红", "绿", "蓝"}, selected = 2}
          say("choose → " .. tostring(i))
        end)
      end},
      menu_btn,
      ui.button{text = "menu（async）", on_click = function()
        async(function()
          local i = ui.menu({"选项一", "选项二"})   -- 不传锚点时挂在页面上
          say("menu → " .. tostring(i))
        end)
      end},

      heading("dialog：自定义内容"),
      ui.button{text = "ui.dialog（输入框 + 复选框 + 三按钮）", on_click = function()
        local nick = ui.input{hint = "昵称"}
        local agree = ui.checkbox{text = "我已阅读并同意"}
        ui.dialog{
          title = "自定义对话框",
          message = "view 可以放任意控件",
          view = ui.column{spacing = 8, children = {nick, agree}},
          buttons = {
            {text = "取消"},
            {text = "稍后", on_click = function() say("选择了稍后") end},
            {text = "确定", style = "primary", on_click = function()
              say("昵称=" .. nick.text .. "，同意=" .. tostring(agree.checked))
            end},
          },
          on_dismiss = function() app.log("dialog dismissed") end,
        }
      end},

      heading("loading"),
      ui.row{spacing = 8, children = {
        ui.button{text = "loading（回调）", weight = 1, on_click = function()
          ui.loading("加载中…")
          app.delay(1500, function() ui.loading(false); say("加载完成") end)
        end},
        ui.button{text = "loading（async）", weight = 1, on_click = function()
          async(function()
            ui.loading("处理中…")
            sleep(1500)                          -- sleep 只能在 async 里用
            ui.loading(false)
            say("处理完成")
          end)
        end},
      }},
    },
  }
end

return M
```

`tab_layout.lua`

```lua
-- 标签 1：布局容器 column / row / stack / grid / scroll / hscroll / card / section
local M = {}

local function heading(text)
  return ui.text{text = text, size = 13, bold = true, color = "text2"}
end

local function box(text, color)
  return ui.column{
    height = 52, radius = 8, bg = color, gravity = "center",
    children = {ui.text{text = text, color = "#FFFFFF", bold = true, center = true}},
  }
end

function M.build()
  local toggle_target = ui.text{
    text = "我可以被 toggle() 显示/隐藏", padding = 10, radius = 8,
    border = 1, border_color = "accent", center = true,
  }

  local chips = {}
  for i = 1, 12 do
    chips[#chips + 1] = ui.tag{text = "标签 " .. i, gold = (i % 4 == 0)}
  end

  return ui.scroll{
    padding = 12,
    spacing = 10,
    children = {
      heading("row：水平排列，weight 按比例分配剩余宽度（1:2:1）"),
      ui.row{spacing = 8, children = {
        ui.button{text = "左", weight = 1},
        ui.button{text = "中 ×2", weight = 2, style = "primary"},
        ui.button{text = "右", weight = 1},
      }},

      heading("column + gravity / layout_align / margin"),
      ui.column{bg = "surface_alt", radius = 8, padding = 8, spacing = 6, children = {
        ui.text{text = "layout_align = left（width=wrap 才看得出）", width = "wrap", layout_align = "left"},
        ui.text{text = "layout_align = center", width = "wrap", layout_align = "center"},
        ui.text{text = "layout_align = right", width = "wrap", layout_align = "right"},
      }},

      heading("stack：子控件叠放，用 align 指定位置"),
      ui.stack{height = 90, bg = "#FF3B82F6", radius = 10, children = {
        ui.text{text = "左上", color = "#FFFFFF", margin = 8, layout_align = "left|top"},
        ui.text{text = "居中", color = "#FFFFFF", size = 20, bold = true, layout_align = "center"},
        ui.tag{text = "右下", margin = 8, layout_align = "right|bottom"},
      }},

      heading("grid：columns 列等宽，spacing 间距"),
      ui.grid{columns = 3, spacing = 8, children = {
        box("1", "#FF3B82F6"), box("2", "#FF10B981"), box("3", "#FFF59E0B"),
        box("4", "#FFEF4444"), box("5", "#FF8B5CF6"), box("6", "#FF14B8A6"),
      }},

      heading("hscroll：横向滚动"),
      ui.hscroll{spacing = 8, children = chips},

      heading("card / section"),
      ui.card{spacing = 4, children = {
        ui.text{text = "card：带主题卡片背景和 12dp 内边距", bold = true},
        ui.text{text = "子控件之间的间距由 spacing 控制", size = 13, color = "text2"},
      }},
      ui.section{title = "section 分组", right = "右侧说明", children = {
        ui.cell{title = "第一行", subtitle = "cell 可作为设置项", value = "值"},
        ui.cell{title = "第二行", icon = "settings", chevron = true, on_click = function()
          ui.toast("点击了第二行")
        end},
      }},

      heading("显示 / 隐藏 / 分隔"),
      toggle_target,
      ui.row{spacing = 8, children = {
        ui.button{text = "toggle()", weight = 1, on_click = function()
          local visible = toggle_target:toggle()
          app.log("visible =", visible)
        end},
        ui.button{text = "alpha 0.3", weight = 1, on_click = function() toggle_target.alpha = 0.3 end},
        ui.button{text = "alpha 1", weight = 1, on_click = function() toggle_target.alpha = 1 end},
      }},
      ui.divider{},
      ui.row{height = 40, spacing = 8, children = {
        ui.text{text = "左"},
        ui.divider{vertical = true},
        ui.text{text = "右（竖向 divider）"},
        ui.spacer{},
        ui.text{text = "← spacer 撑开", size = 12, color = "text2"},
      }},
    },
  }
end

return M
```

`tab_list.lua`

```lua
-- 标签 3：listview（多种行类型 types=2、复用、触底加载、头部插入保持位置、长按菜单）
local M = {}

function M.build()
  local seq = 0
  local items = {}

  -- 每条数据是普通 Lua 表；kind=1 普通行，kind=2 特别行（每 4 条一个）
  local function make()
    seq = seq + 1
    return {id = seq, title = "条目 " .. seq, kind = (seq % 4 == 0) and 2 or 1}
  end
  for _ = 1, 20 do items[#items + 1] = make() end

  local info = ui.text{size = 12, color = "text2"}
  local lv
  local loading_more = false

  local function update_info()
    info.text = "共 " .. #items .. " 条 · 点击行 / 长按弹出菜单 / 滑到底部自动加载更多"
  end

  lv = ui.listview{
    types = 2,                       -- 行类型数量，必须在创建时给出
    weight = 1,                      -- 在 column 里占满剩余高度
    divider = true,
    items = items,
    -- 返回 1..types 之一，决定使用哪一种复用池
    type_of = function(it) return it.kind end,
    -- render(item, index, old)：old 是可复用的旧控件（这里每次新建，简单起见）
    render = function(it, idx, old)
      if it.kind == 1 then
        return ui.cell{title = it.title, subtitle = "第 " .. idx .. " 行 · 普通行", value = "#" .. it.id, chevron = true}
      end
      return ui.row{padding = 12, spacing = 10, bg = "surface_alt", children = {
        ui.avatar{src = "icon.png", size = 36},
        ui.text{text = it.title .. "（特别行）", weight = 1, bold = true},
        ui.tag{text = "TOP", gold = true},
      }}
    end,
    on_item_click = function(it, idx)
      ui.toast("点击 " .. it.title .. "（第 " .. idx .. " 行）")
    end,
    on_item_long_click = function(it, idx)
      ui.menu(lv, {"删除这一条", {text = "标记喜欢", icon = "heart"}, {text = "危险操作", danger = true}}, function(choice)
        if choice == 1 then
          table.remove(items, idx)
          lv:refresh()                -- 原地修改了 items 表，需要手动刷新
          update_info()
        elseif choice then
          ui.toast("选择了第 " .. choice .. " 项")
        end
      end)
    end,
    on_reach_bottom = function()
      if loading_more or #items >= 80 then return end
      loading_more = true
      app.delay(400, function()       -- 模拟网络加载
        for _ = 1, 10 do items[#items + 1] = make() end
        lv:refresh()
        update_info()
        loading_more = false
      end)
    end,
  }
  update_info()

  return ui.column{
    padding = 8,
    spacing = 8,
    children = {
      info,
      ui.row{spacing = 6, children = {
        ui.button{text = "头部插入3条", weight = 1, on_click = function()
          for _ = 1, 3 do table.insert(items, 1, make()) end
          lv:prepend_keep(3)          -- 在头部新增 3 条后保持当前可见位置不跳动
          update_info()
        end},
        ui.button{text = "到底部", weight = 1, on_click = function() lv:scroll_to_bottom(true) end},
        ui.button{text = "到顶部", weight = 1, on_click = function() lv:scroll_to_top() end},
        ui.button{text = "重置", weight = 1, on_click = function()
          items = {}
          seq = 0
          for _ = 1, 20 do items[#items + 1] = make() end
          lv.items = items            -- 换了一张新表：直接给 items 赋值即可
          update_info()
        end},
      }},
      lv,
    },
  }
end

return M
```

`tab_widgets.lua`

```lua
-- 标签 2：所有基础控件
local M = {}

local function heading(text)
  return ui.text{text = text, size = 13, bold = true, color = "text2"}
end

function M.build()
  -- 顶部「结果栏」：各控件的事件都写到这里
  local out = ui.text{text = "（控件事件的结果显示在这里）", size = 12, color = "accent"}
  local function say(s) out.text = tostring(s) end

  local name_input = ui.input{
    hint = "单行输入，键盘完成键提交",
    max_length = 30,
    ime = "done",
    on_change = function(text) say("on_change：" .. text) end,
    on_submit = function(text) say("on_submit：" .. text) end,
    on_focus = function() say("on_focus") end,
    on_focus_lost = function(text) say("on_focus_lost：" .. text) end,
  }

  local progress = ui.progress{value = 30, max = 100}
  local slider = ui.slider{
    min = 0, max = 100,
    on_change = function(value, from_user)
      progress.value = value               -- 滑块拖动时同步进度条
      say(string.format("slider = %d（用户拖动：%s）", math.floor(value), tostring(from_user)))
    end,
    on_release = function(value) say("slider 松手：" .. math.floor(value)) end,
  }
  slider.value = 30                        -- 初始值在创建后单独设置，避免和 step 的应用顺序冲突

  local inner_tabs = ui.tabs{
    height = 90,
    items = {
      {title = "页 A", view = ui.text{text = "tabs 的页面 A", gravity = "center"}},
      {title = "页 B", view = ui.text{text = "tabs 的页面 B", gravity = "center"}},
      {title = "页 C", view = ui.text{text = "tabs 的页面 C", gravity = "center"}},
    },
    selected = 1,
    on_change = function(i) say("tabs 切换到 " .. i) end,
  }

  local icon_row = {}
  for _, n in ipairs({"home", "chat", "contacts", "settings", "heart", "search", "camera", "bell"}) do
    icon_row[#icon_row + 1] = ui.icon{name = n, color = "accent", size = 26}
  end

  return ui.scroll{
    padding = 12,
    spacing = 8,
    children = {
      out,

      heading("text"),
      ui.text{text = "普通文本 size=16", size = 16},
      ui.text{text = "粗体 / 斜体 / 下划线 / 删除线", bold = true, italic = true, underline = true},
      ui.text{text = "已完成的事项", strike = true, color = "hint"},
      ui.text{html = "<b>HTML</b> 文本：<font color='#D32F2F'>红色</font> <i>斜体</i>"},
      ui.text{text = "max_lines=2 的长文本：旧聊 Next 是一个面向老设备（Android 2.3+）的复古风格即时通讯客户端，这里用来演示文本截断效果，超出两行的部分会以省略号结尾。", max_lines = 2, color = "text2"},
      ui.text{text = "等宽字体 font=mono", font = "mono", selectable = true},

      heading("button"),
      ui.row{spacing = 8, children = {
        ui.button{text = "默认", weight = 1, on_click = function() say("点击：默认") end,
                  on_long_click = function() say("长按：默认") end},
        ui.button{text = "主要", style = "primary", weight = 1, on_click = function() say("点击：主要") end},
        ui.button{text = "危险", style = "danger", weight = 1, on_click = function() say("点击：危险") end},
        ui.button{text = "链接", style = "flat", weight = 1, on_click = function() say("点击：链接") end},
      }},
      ui.button{text = "enabled = false", enabled = false},

      heading("input"),
      name_input,
      ui.input{hint = "密码", input_type = "password"},
      ui.input{hint = "数字", input_type = "number", max_length = 8},
      ui.input{hint = "多行输入（single_line=false）", single_line = false},
      ui.row{spacing = 8, children = {
        ui.button{text = "读取", weight = 1, on_click = function() say("input.text = " .. name_input.text) end},
        ui.button{text = "清空", weight = 1, on_click = function() name_input.text = "" end},
        ui.button{text = "聚焦", weight = 1, on_click = function() name_input:focus() end},
      }},

      heading("checkbox / switch / radio"),
      ui.checkbox{text = "复选框", checked = true, on_change = function(c) say("checkbox = " .. tostring(c)) end},
      ui.row{children = {
        ui.text{text = "开关 switch", weight = 1},
        ui.switch{checked = false, on_change = function(on) say("switch = " .. tostring(on)) end},
      }},
      ui.radio{items = {"苹果", "香蕉", "橙子"}, selected = 1, on_change = function(i) say("radio = " .. i) end},
      ui.radio{items = {"小", "中", "大"}, selected = 2, horizontal = true, on_change = function(i) say("radio(h) = " .. i) end},

      heading("slider / progress / loading_view"),
      slider,
      progress,
      ui.row{spacing = 12, children = {
        ui.loading_view{},
        ui.loading_view{size = "large"},
        ui.text{text = "← loading_view（小 / 大）", size = 12, color = "text2"},
      }},

      heading("segmented / select / tabs"),
      ui.segmented{items = {"日", "周", "月"}, selected = 1, on_change = function(i) say("segmented = " .. i) end},
      ui.select{
        items = {"北京", "上海", "广州", "深圳"}, selected = 1, title = "选择城市", hint = "请选择",
        on_change = function(i, text) say("select = " .. i .. " " .. text) end,
      },
      inner_tabs,

      heading("cell / badge / tag"),
      ui.cell{icon = "settings", title = "设置项", subtitle = "副标题", value = "值", badge = 3,
              on_click = function() say("点击 cell") end},
      ui.cell{icon = "heart", icon_bg = "danger", title = "危险色图标", chevron = true},
      ui.row{spacing = 10, children = {
        ui.badge{count = 5},
        ui.badge{count = 128},
        ui.tag{text = "标签"},
        ui.tag{text = "金色", gold = true},
      }},

      heading("image / avatar / icon / bubble"),
      ui.row{spacing = 12, children = {
        ui.image{src = "icon.png", width = 56, height = 56, radius = 12},
        ui.avatar{src = "icon.png", size = 48},
        ui.avatar{src = "icon.png", size = 48, shape = "rounded"},
      }},
      ui.row{spacing = 8, children = icon_row},
      ui.bubble{mine = false, text = "对方的气泡"},
      ui.bubble{mine = true, text = "我的气泡（align=right）", align = "right"},

      heading("web"),
      ui.web{height = 90, html = "<body style='margin:8px;font-size:15px'>内嵌 <b>WebView</b>：支持 HTML / url / 包内 html 文件</body>"},
    },
  }
end

return M
```

### 旧聊 Lite（`oc.lite`）

只用 oc.* 与 ui.* 接口写成的迷你聊天客户端：会话列表、聊天、通讯录与个人信息。

下载：`http://oc.mcl0.cn/miniapp/samples/oc.lite.cip`

`chat.lua`

```lua
-- 聊天页：气泡列表（listview types=2）+ 底部输入栏
-- 要点：
--   * stack_from_bottom + auto_scroll：消息从底部往上堆，用户停在底部时新消息自动滚到底
--   * on_reach_top 加载更早的消息，prepend_keep(n) 在头部插入 n 条后保持当前位置
--   * oc.set_active_chat / oc.mark_read：进入聊天页时标记，离开时清除
local util = require("util")

local M = {}

-- 一行消息。mine=true 为我发的（头像在右），否则头像在左
local function build_row(mine)
  local side = mine and "right" or "left"
  local avatar = ui.avatar{size = 36, align = "top"}
  local name   = ui.text{size = 11, color = "text2", visible = false, width = "wrap", layout_align = side}
  local bubble = ui.bubble{mine = mine, text = "", align = side}
  local meta   = ui.text{size = 10, color = "hint", width = "wrap", layout_align = side}
  -- weight=1：这一列拿到「除头像外的全部宽度」，气泡再按内容自适应、靠左/右对齐
  local col = ui.column{weight = 1, spacing = 2, children = {name, bubble, meta}}
  if mine then col.margin_left = 40 else col.margin_right = 40 end
  local row = ui.row{
    padding = {6, 10},
    spacing = 8,
    children = mine and {col, avatar} or {avatar, col},
  }
  row.refs = {avatar = avatar, name = name, label = bubble.label, meta = meta}
  return row
end

local function message_text(m)
  if m.recalled then return "[已撤回]" end
  if m.text and m.text ~= "" then return m.text end
  return "[" .. tostring(m.type) .. "]"
end

local function render_for(is_group)
  return function(m, idx, old)
    local row = old or build_row(m.mine)
    local r = row.refs
    r.label.text = message_text(m)
    r.avatar.src = m.from_avatar or ""
    local show_name = is_group and not m.mine
    r.name.visible = show_name
    if show_name then r.name.text = util.nz(m.from_name, tostring(m.from_uid)) end
    local meta = (m.time or 0) > 0 and os.date("%H:%M", m.time) or ""
    if m.state == "sending" then meta = "发送中…" elseif m.state == "failed" then meta = "发送失败" end
    r.meta.text = meta
    return row
  end
end

-- conv：{type = "direct"|"group", id = 会话目标 id, title = 标题, peer_uid = 对方 uid（单聊，可选）}
function M.page(conv)
  local ctype, cid = conv.type, conv.id
  local title = util.nz(conv.title, tostring(cid))
  local msgs = {}
  local has_more = true
  local loading_older = false
  local active = true
  local lv, input

  local function reload()
    msgs = oc.messages(ctype, cid)
    lv.items = msgs
  end

  -- 全局 messages 事件：任何会话的消息变化都会来，只处理自己这一个
  local function on_messages(t, i)
    if t ~= ctype or i ~= cid then return end
    reload()
    if active then oc.mark_read(ctype, cid) end
  end

  local function load_older()
    if loading_older or not has_more then return end
    loading_older = true
    -- 用回调而不是 async：回调在主线程执行，可以连续做「改 items → prepend_keep」而不被布局打断
    oc.load_older(ctype, cid, function(ok, added, more, err)
      loading_older = false
      if not ok then
        ui.toast("加载历史消息失败：" .. tostring(err))
        return
      end
      has_more = more and true or false
      if added and added > 0 then
        msgs = oc.messages(ctype, cid)
        lv.items = msgs
        lv:prepend_keep(added)
      end
    end)
  end

  local function send()
    local text = util.trim(input.text)
    if text == "" then return end
    input.text = ""
    lv:scroll_to_bottom()
    -- 乐观发送：消息立即出现在列表里（state = "sending"），服务器结果稍后通过回调返回
    oc.send_text(ctype, cid, text, function(ok, err)
      if not ok then ui.toast("发送失败：" .. tostring(err or "未知错误")) end
    end)
  end

  lv = ui.listview{
    types = 2,
    stack_from_bottom = true,
    auto_scroll = "normal",
    items = msgs,
    type_of = function(m) return m.mine and 2 or 1 end,
    render = render_for(ctype == "group"),
    on_reach_top = load_older,
    on_item_click = function(m)
      ui.hide_keyboard()
      if m.type == "image" then
        local url = util.nz(m.original, util.nz(m.media, m.thumb))
        if url and url ~= "" then oc.open_image(url, "图片") end
      end
    end,
    on_item_long_click = function(m)
      local items = {"复制"}
      if m.mine and m.state == "ok" and not m.recalled and util.nz(m.id, "") ~= "" then items[#items + 1] = "撤回" end
      ui.menu(lv, items, function(i)
        if i == 1 then
          app.copy(message_text(m))
          ui.toast("已复制")
        elseif i == 2 then
          oc.recall(ctype, cid, m.id, function(ok, err)
            if not ok then ui.toast("撤回失败：" .. tostring(err)) end
          end)
        end
      end)
    end,
  }

  input = ui.input{
    hint = "输入消息…", ime = "send", weight = 1, max_length = 4000,
    on_submit = function() send() end,
  }
  local composer = ui.row{
    padding = 8, spacing = 8, bg = "surface",
    children = {input, ui.button{text = "发送", style = "primary", on_click = send}},
  }

  -- 进入聊天：先显示本地缓存，再向服务器拉最新
  oc.set_active_chat(ctype, cid)
  oc.mark_read(ctype, cid)
  reload()
  app.on("messages", on_messages)
  oc.load_messages(ctype, cid, function(ok, err)
    if not ok then ui.toast("加载消息失败：" .. tostring(err)) end
    reload()
    lv:scroll_to_bottom()
    if active then oc.mark_read(ctype, cid) end
  end)

  return ui.page{
    title = title,
    subtitle = ctype == "group" and "群聊" or nil,
    actions = {
      {text = ctype == "group" and "群信息" or "资料", on_click = function()
        if ctype == "group" then
          oc.open_group(cid, title)
        else
          oc.open_profile(util.nz(conv.peer_uid, cid), title)
        end
      end},
    },
    body = lv,
    bottom = composer,
    on_resume = function()
      active = true
      oc.set_active_chat(ctype, cid)
      oc.mark_read(ctype, cid)
    end,
    on_pause = function() active = false end,
    on_destroy = function()
      oc.set_active_chat()           -- 不传参数 = 清除「正在查看的会话」
      app.off("messages", on_messages)
    end,
  }
end

function M.open(conv)
  nav.push(M.page, conv)             -- nav.push(函数, 参数...)：调用函数得到页面再压栈
end

return M
```

`contacts.lua`

```lua
-- 「通讯录」标签：好友 + 群聊，带搜索；点击进入聊天
local util = require("util")
local chat = require("chat")

local M = {}

function M.build()
  local friends, groups = {}, {}
  local keyword = ""
  local lv

  local function match_friend(f)
    return util.contains(f.name, keyword) or util.contains(f.username, keyword)
  end

  -- 把好友 / 群聊拍平成一张带分组标题的行表：{kind = "h"|"friend"|"group", ...}
  local function rebuild()
    local rows = {}
    local fl, gl = {}, {}
    for _, f in ipairs(friends) do if match_friend(f) then fl[#fl + 1] = f end end
    for _, g in ipairs(groups) do if util.contains(g.name, keyword) then gl[#gl + 1] = g end end
    rows[#rows + 1] = {kind = "h", text = "好友（" .. #fl .. "）"}
    for _, f in ipairs(fl) do rows[#rows + 1] = {kind = "friend", f = f} end
    rows[#rows + 1] = {kind = "h", text = "群聊（" .. #gl .. "）"}
    for _, g in ipairs(gl) do rows[#rows + 1] = {kind = "group", g = g} end
    lv.items = rows
  end

  local function refresh()
    friends = oc.friends()
    groups = oc.groups()
    rebuild()
  end

  local function render(it)
    if it.kind == "h" then
      return ui.text{text = it.text, size = 12, bold = true, color = "text2", bg = "surface_alt", padding = {6, 12}}
    end
    local name, sub, avatar
    if it.kind == "friend" then
      name = it.f.name
      sub = (it.f.online and "● " or "○ ") .. util.nz(it.f.presence, it.f.online and "在线" or "离线")
      avatar = it.f.avatar
    else
      name = it.g.name
      sub = (it.g.member_count or 0) .. " 人" .. (it.g.official and " · 官方" or "")
      avatar = it.g.avatar
    end
    return ui.row{padding = {8, 12}, spacing = 10, children = {
      ui.avatar{size = 40, src = avatar or ""},
      ui.column{weight = 1, spacing = 2, children = {
        ui.text{text = util.nz(name, "?"), size = 15, single_line = true, ellipsize = "end"},
        ui.text{text = sub, size = 12, color = "text2", single_line = true, ellipsize = "end"},
      }},
    }}
  end

  lv = ui.listview{
    types = 2,
    weight = 1,
    items = {},
    type_of = function(it) return it.kind == "h" and 1 or 2 end,
    render = render,
    on_item_click = function(it)
      if it.kind == "friend" then
        chat.open{type = "direct", id = it.f.chat_id, title = it.f.name, peer_uid = it.f.uid}
      elseif it.kind == "group" then
        chat.open{type = "group", id = it.g.id, title = it.g.name}
      end
    end,
  }

  local search = ui.input{
    hint = "搜索好友 / 群聊", ime = "search",
    on_change = function(text)
      keyword = util.trim(text)
      rebuild()
    end,
  }

  -- 好友在线状态等变化会触发 store 事件；合并抖动后刷新
  app.on("store", util.debounce(300, refresh))

  M.refresh = refresh
  refresh()
  return ui.column{padding = 8, spacing = 8, children = {search, lv}}
end

M.refresh = function() end

return M
```

`convs.lua`

```lua
-- 「消息」标签：会话列表（未读角标、置顶、实时刷新）
local util = require("util")
local chat = require("chat")

local M = {}

-- 置顶优先，其次按最后消息时间倒序（比较函数必须是严格弱序）
local function before(a, b)
  local pa, pb = a.pinned and 1 or 0, b.pinned and 1 or 0
  if pa ~= pb then return pa > pb end
  return (a.time or 0) > (b.time or 0)
end

-- 一行会话：头像 | 标题 + 时间 / 预览 + 未读角标。控件引用存在 row.refs 里，供复用时更新
local function make_row()
  local avatar  = ui.avatar{size = 46}
  local title   = ui.text{size = 16, single_line = true, ellipsize = "end", weight = 1}
  local time    = ui.text{size = 11, color = "hint"}
  local preview = ui.text{size = 13, color = "text2", single_line = true, ellipsize = "end", weight = 1}
  local badge   = ui.badge{count = 1, visible = false}
  local row = ui.row{
    padding = {10, 12},
    spacing = 10,
    children = {
      avatar,
      ui.column{weight = 1, spacing = 3, children = {
        ui.row{children = {title, time}},
        ui.row{spacing = 6, children = {preview, badge}},
      }},
    },
  }
  row.refs = {avatar = avatar, title = title, time = time, preview = preview, badge = badge}
  return row
end

local function render(c, idx, old)
  local row = old or make_row()
  local r = row.refs
  r.title.text = util.nz(c.title, tostring(c.id))
  local preview = c.preview or ""
  if (c.mentions or 0) > 0 then preview = "[有人@我] " .. preview end
  r.preview.text = preview
  r.time.text = util.fmt_time(c.time)
  r.badge.count = c.unread or 0          -- count=0 时角标自动隐藏
  r.avatar.src = c.avatar or ""
  return row
end

function M.build()
  local list = {}
  local lv

  local banner = ui.text{
    size = 12, color = "#FFFFFF", bg = "warn", padding = {6, 12}, visible = false,
  }
  local empty = ui.text{text = "还没有会话，去通讯录找人聊聊吧", center = true, color = "text2", padding = 32, visible = false}

  local function update_banner()
    local text = nil
    if not oc.connected() then text = util.nz(oc.banner(), "未连接到服务器，正在重连…") end
    if text then
      banner.text = text
      banner.visible = true
    else
      banner.visible = false
    end
  end

  local function refresh()
    list = oc.conversations()
    table.sort(list, before)
    lv.items = list
    empty.visible = (#list == 0)
    update_banner()
    -- 标签角标只能改「当前最上层页面」，聊天页在上面时跳过
    if nav.depth() == 1 then nav.set_tab_badge(1, oc.unread_total()) end
  end

  lv = ui.listview{
    weight = 1,
    divider = true,
    items = list,
    render = render,
    on_item_click = function(c) chat.open(c) end,
    on_item_long_click = function(c)
      ui.menu(lv, {"标记为已读", "查看资料"}, function(i)
        if i == 1 then
          oc.mark_read(c.type, c.id)
        elseif i == 2 then
          if c.type == "group" then oc.open_group(c.id, c.title) else oc.open_profile(util.nz(c.peer_uid, c.id), c.title) end
        end
      end)
    end,
  }

  -- 任何仓库变化都会触发 conversations / connection 事件；合并抖动后刷新
  local soon = util.debounce(150, refresh)
  app.on("conversations", soon)
  app.on("connection", function() update_banner() end)

  M.refresh = refresh
  refresh()
  return ui.column{children = {banner, empty, lv}}
end

M.refresh = function() end   -- build() 之前的占位，避免空调用

return M
```

`main.lua`

```lua
-- 旧聊 Lite（oc.lite）：消息 / 通讯录 / 我
if not oc.logged_in() then
  -- 未登录时给一个说明页；登录后点「重新进入」会重新跑一遍本脚本
  return ui.page{
    title = "旧聊 Lite",
    padding = 24,
    spacing = 12,
    children = {
      ui.text{text = "你还没有登录", size = 18, bold = true, center = true},
      ui.text{text = "旧聊 Lite 需要先登录旧聊账号。", center = true, color = "text2"},
      ui.button{text = "去登录", style = "primary", on_click = function() oc.open_login() end},
      ui.button{text = "我已登录，重新进入", on_click = function() app.reload() end},
    },
  }
end

local convs    = require("convs")
local contacts = require("contacts")
local me       = require("me")

local TITLES = {"消息", "通讯录", "我"}

return ui.page{
  title = "旧聊 Lite",
  subtitle = TITLES[1],
  tabs = {
    {title = "消息",   icon = "chat",     view = convs.build()},
    {title = "通讯录", icon = "contacts", view = contacts.build()},
    {title = "我",     icon = "my",       view = me.build()},
  },
  actions = {
    {icon = "refresh", on_click = function()
      oc.sync()
      ui.toast("正在同步…")
    end},
  },
  on_tab = function(idx) nav.set_title("旧聊 Lite", TITLES[idx] or "") end,
  -- 从聊天页返回时也会触发：顺便刷新各标签的数据
  on_resume = function()
    convs.refresh()
    contacts.refresh()
    me.refresh()
  end,
}
```

`manifest.json`

```json
{
  "id": "oc.lite",
  "name": "旧聊 Lite",
  "description": "只用 oc.* 与 ui.* 接口写成的迷你聊天客户端：会话列表、聊天、通讯录与个人信息。",
  "author": "旧聊",
  "version": 1,
  "version_name": "1.0.0",
  "icon": "icon.png",
  "entry": "main.lua"
}
```

`me.lua`

```lua
-- 「我」标签：oc.me() 展示个人信息 + 常用入口
local M = {}

function M.build()
  local avatar = ui.avatar{size = 64}
  local name = ui.text{size = 18, bold = true}
  local sub = ui.text{size = 12, color = "text2"}
  local sign = ui.text{size = 13, color = "text2"}

  local uid_cell = ui.cell{title = "UID", value = ""}
  local conn_cell = ui.cell{title = "连接状态", value = ""}
  local unread_cell = ui.cell{title = "未读消息", value = ""}

  local function refresh()
    local me = oc.me()
    if not me then
      name.text = "未登录"
      return
    end
    name.text = me.name or me.username or "（未设置昵称）"
    sub.text = "@" .. (me.username or "")
    if me.title and me.title ~= "" then sub.text = sub.text .. " · " .. me.title end
    sign.text = (me.signature and me.signature ~= "") and me.signature or "这个人很懒，什么都没写"
    avatar.src = me.avatar or ""
    uid_cell.value = me.uid or ""
    conn_cell.value = oc.connected() and "已连接" or (oc.syncing() and "同步中" or "未连接")
    unread_cell.value = tostring(oc.unread_total())
  end

  app.on("connection", refresh)
  M.refresh = refresh
  refresh()

  return ui.scroll{
    padding = 12,
    spacing = 10,
    children = {
      ui.card{children = {
        ui.row{spacing = 12, children = {
          avatar,
          ui.column{weight = 1, spacing = 2, children = {name, sub, sign}},
        }},
      }},
      ui.section{title = "账号信息", children = {uid_cell, conn_cell, unread_cell}},
      ui.section{title = "入口", children = {
        ui.cell{icon = "settings", title = "设置", on_click = function() oc.open_settings() end},
        ui.cell{icon = "heart", title = "朋友圈", on_click = function() oc.open_moments() end},
        ui.cell{icon = "refresh", title = "立即同步", on_click = function()
          oc.sync()
          ui.toast("正在同步…")
        end},
      }},
      ui.section{title = "关于", children = {
        ui.cell{title = app.name, value = app.version_name, subtitle = "小程序 " .. app.id, on_click = function()
          ui.alert(app.name, "只使用 oc.* 与 ui.* 接口实现的迷你客户端。\n版本 " .. app.version_name)
        end},
      }},
    },
  }
end

M.refresh = function() end

return M
```

`util.lua`

```lua
-- 通用小工具
local M = {}

-- 去掉首尾空白；非字符串先转成字符串
function M.trim(s)
  s = tostring(s == nil and "" or s)
  return (s:gsub("^%s+", ""):gsub("%s+$", ""))
end

-- 不区分大小写的「包含」判断（plain 查找，关键字里的特殊字符不会被当作模式）
function M.contains(hay, needle)
  if needle == nil or needle == "" then return true end
  return tostring(hay or ""):lower():find(tostring(needle):lower(), 1, true) ~= nil
end

-- 会话列表用的时间：今天 HH:MM，今年 MM-DD，更早 YYYY-MM-DD。sec 为 Unix 秒
function M.fmt_time(sec)
  sec = tonumber(sec) or 0
  if sec <= 0 then return "" end
  local d, n = os.date("*t", sec), os.date("*t", os.time())
  if d.year == n.year and d.yday == n.yday then return os.date("%H:%M", sec) end
  if d.year == n.year then return os.date("%m-%d", sec) end
  return os.date("%Y-%m-%d", sec)
end

-- 把空串 / nil 换成 fallback
function M.nz(s, fallback)
  if s == nil or s == "" then return fallback end
  return s
end

-- 返回一个「合并多次调用」的函数：连续触发时只在最后一次之后 ms 毫秒执行一次 fn
function M.debounce(ms, fn)
  local pending = false
  return function()
    if pending then return end
    pending = true
    app.delay(ms, function()
      pending = false
      fn()
    end)
  end
end

return M
```

### 听歌（`oc.music`）

搜索并播放歌曲（酷我 / 网易云），全屏播放页带逐词高亮、弹簧滚动的动态歌词；支持播放队列、循环模式、音质切换与最近播放。

下载：`http://oc.mcl0.cn/miniapp/samples/oc.music.cip`

`api.lua`

```lua
-- 音源：酷我（直连，搜索 / 播放地址 / 逐行歌词）与网易云（搜索、逐词歌词 YRC + 翻译 + 罗马音；
-- 播放先走 oiapi / GD 节点，付费曲拿不到地址时按「歌名 + 歌手 + 时长」到酷我找同一首）。
-- 接口参考 eMusic（KuwoApi / NeteaseSearch / NeteaseAudioSource / DetailedLyrics）。
-- 所有函数都要在 async 里调用，返回 结果, 错误。
local M = {}

local UA = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
local enc = http.encode_uri

M.SOURCES = {
  {key = "kw", name = "酷我"},
  {key = "wy", name = "网易云"},
}

local function source_name(key)
  for _, s in ipairs(M.SOURCES) do if s.key == key then return s.name end end
  return key
end
M.source_name = source_name

-- GET 并解析 JSON：返回 表 或 nil, 错误
local function get_json(url, headers, timeout)
  local h = {["User-Agent"] = UA}
  for k, v in pairs(headers or {}) do h[k] = v end
  local resp, err = http.get(url, {headers = h, timeout = timeout or 12000, json = true})
  if not resp then app.log("请求失败", url:sub(1, 80), err) return nil, "网络错误" end
  if not resp.ok then app.log("HTTP", resp.status, url:sub(1, 80)) return nil, "HTTP " .. tostring(resp.status) end
  if type(resp.json) ~= "table" then
    -- 有的接口包了一层 JSONP / 前后有杂字符：截出最外层 {...} 再解析一次
    local body = resp.body or ""
    local s, e = body:find("{", 1, true), nil
    for i = #body, 1, -1 do if body:sub(i, i) == "}" then e = i break end end
    if s and e and e > s then
      local ok, t = pcall(json.decode, body:sub(s, e))
      if ok and type(t) == "table" then return t end
    end
    return nil, "返回格式不对"
  end
  return resp.json
end

local function get_text(url, headers, timeout)
  local h = {["User-Agent"] = UA}
  for k, v in pairs(headers or {}) do h[k] = v end
  local resp, err = http.get(url, {headers = h, timeout = timeout or 10000})
  if not resp then return nil, "网络错误" end
  if not resp.ok then return nil, "HTTP " .. tostring(resp.status) end
  return resp.body or ""
end

local ENTITIES = {amp = "&", lt = "<", gt = ">", quot = '"', apos = "'", nbsp = " "}
local function plain(s)
  s = tostring(s or "")
  s = s:gsub("&(#?%w+);", function(e)
    if e:sub(1, 1) == "#" then
      local n = tonumber(e:sub(2))
      if n and n < 128 then return string.char(n) end
      return ""
    end
    return ENTITIES[e:lower()] or ("&" .. e .. ";")
  end)
  return (s:gsub("^%s+", ""):gsub("%s+$", ""))
end
M.plain = plain

-- 大整数转十进制字符串（LuaJ 的 string.format("%.0f") / tostring 对 >2^31 的数会输出科学计数法）
local function int_str(n)
  if type(n) == "string" then return (n:gsub("%.0+$", "")) end
  n = math.floor((tonumber(n) or 0) + 0.5)
  if n == 0 then return "0" end
  local neg = n < 0
  if neg then n = -n end
  local digits = {}
  while n > 0 do
    local d = n % 10
    digits[#digits + 1] = string.char(48 + d)
    n = (n - d) / 10
  end
  local s = table.concat(digits):reverse()
  return neg and ("-" .. s) or s
end
M.int_str = int_str

local function norm(s)
  s = tostring(s or ""):lower()
  s = s:gsub("%b()", ""):gsub("（.-）", ""):gsub("[%s%p]", "")
  return s
end

local function fmt_lrc_time(ms)
  ms = math.max(0, math.floor(ms + 0.5))
  return string.format("[%02d:%02d.%03d]", math.floor(ms / 60000), math.floor(ms / 1000) % 60, ms % 1000)
end

-- ============================ 酷我 ============================
local KW = {}
M.kw = KW

function KW.search(keyword, page)
  page = page or 1
  local url = "https://search.kuwo.cn/r.s?client=kt&pn=" .. (page - 1) .. "&rn=30&all=" .. enc(keyword)
      .. "&vipver=1&ft=music&cluster=0&encoding=utf8&rformat=json&mobi=1"
  local root, err = get_json(url, {Referer = "https://www.kuwo.cn/"})
  if not root then return nil, "酷我搜索失败：" .. tostring(err) end
  local list = {}
  for _, row in ipairs(root.abslist or {}) do
    local rid = tostring(row.MUSICRID or ""):gsub("^MUSIC_", "")
    local name = plain(row.SONGNAME or row.NAME)
    if rid:match("^%d+$") and name ~= "" then
      local pic = tostring(row.web_albumpic_short or "")
      local cover = nil
      if pic ~= "" and not pic:find("^/") and pic:match("^[%w_/%-]+%.%w+$") then
        cover = "https://img4.kuwo.cn/star/albumcover/" .. pic:gsub("^120/", "500/")
      end
      list[#list + 1] = {
        src = "kw", id = rid, name = name,
        artist = plain(row.ARTIST), album = plain(row.ALBUM),
        duration = (tonumber(row.DURATION) or 0) * 1000,
        cover = cover,
      }
    end
  end
  local total = tonumber(root.TOTAL) or -1
  local more = #list > 0 and (total < 0 or page * 30 < total)
  return list, nil, more
end

-- quality: "128k" / "320k" / "flac"
function KW.url(song, quality)
  local br = quality == "128k" and "128kmp3" or quality == "flac" and "2000kflac" or "320kmp3"
  local root, err = get_json("https://antiserver.kuwo.cn/anti.s?type=convert_url3&rid=" .. song.id
      .. "&format=mp3%7Caac&br=" .. br, {Referer = "https://www.kuwo.cn/"})
  if not root then return nil, "酷我音源暂不可用：" .. tostring(err) end
  local u = tostring(root.url or "")
  if tonumber(root.code) ~= 200 or not u:match("^https?://") then return nil, "酷我没有返回可播放地址" end
  return u
end

function KW.lyric(song)
  local root, err = get_json("https://kuwo.cn/openapi/v1/www/lyric/getlyric?musicId=" .. song.id,
      {Referer = "https://www.kuwo.cn/"})
  if not root then return nil, err end
  local rows = root.data and root.data.lrclist or {}
  local out = {}
  for _, r in ipairs(rows) do
    local t = tonumber(r.time)
    local text = plain(r.lineLyric):gsub("[\r\n]", " ")
    if t and t >= 0 and text ~= "" then out[#out + 1] = fmt_lrc_time(t * 1000) .. text end
  end
  if #out == 0 then return nil, "暂无歌词" end
  return {lrc = table.concat(out, "\n")}
end

function KW.cover(song)
  local body = get_text("https://artistpicserver.kuwo.cn/pic.web?type=rid_pic&pictype=url&size=500&rid=" .. song.id)
  body = body and body:gsub("%s", "") or ""
  if body:match("^https?://") then return (body:gsub("^http://", "https://")) end
  return nil
end

-- ============================ 网易云 ============================
local WY = {}
M.wy = WY
local WY_REF = {Referer = "https://music.163.com/"}

function WY.search(keyword, page)
  page = page or 1
  local url = "https://music.163.com/api/search/get/web?s=" .. enc(keyword) .. "&type=1&limit=30&offset=" .. ((page - 1) * 30)
  local root, err = get_json(url, WY_REF)
  if not root or type(root.result) ~= "table" then return nil, "网易云搜索失败：" .. tostring(err or "返回为空") end
  local list = {}
  for _, s in ipairs(root.result.songs or {}) do
    if s.id then
      local names = {}
      for _, a in ipairs(s.artists or {}) do names[#names + 1] = a.name end
      local al = s.album or {}
      local pic = al.picUrl or al.blurPicUrl
      list[#list + 1] = {
        src = "wy", id = int_str(s.id), name = plain(s.name),
        artist = table.concat(names, " / "), album = plain(al.name),
        duration = tonumber(s.duration) or 0,
        cover = (pic and pic ~= "") and (pic:gsub("^http://", "https://") .. "?param=500y500") or nil,
        fee = s.fee,
      }
    end
  end
  local total = tonumber(root.result.songCount) or -1
  local more = #list > 0 and (total < 0 or page * 30 < total)
  return list, nil, more
end

function WY.cover(song)
  local root = get_json("https://music.163.com/api/song/detail?ids=%5B" .. song.id .. "%5D", WY_REF)
  local s = root and root.songs and root.songs[1]
  local pic = s and s.album and s.album.picUrl
  if pic and pic ~= "" then return pic:gsub("^http://", "https://") .. "?param=500y500" end
  return nil
end

-- 批量补封面：网页版搜索不带专辑图，一次 song/detail 请求补齐一页（直接改歌曲表的 cover）
function WY.fill_covers(list)
  local ids, by = {}, {}
  for _, s in ipairs(list) do
    if s.src == "wy" and (not s.cover or s.cover == "") then
      ids[#ids + 1] = s.id
      by[s.id] = s
    end
  end
  if #ids == 0 then return 0 end
  local root = get_json("https://music.163.com/api/song/detail?ids=%5B" .. table.concat(ids, "%2C") .. "%5D", WY_REF)
  local n = 0
  for _, d in ipairs(root and root.songs or {}) do
    local s = by[int_str(d.id)]
    local pic = d.album and d.album.picUrl
    if s and pic and pic ~= "" then
      s.cover = pic:gsub("^http://", "https://") .. "?param=200y200"
      n = n + 1
    end
  end
  return n
end

-- 播放节点 1：oiapi 网易云（按 ID 核对，拒绝付费 / 无地址）
local function oiapi(song)
  local root, err = get_json("https://oiapi.net/api/Music_163?id=" .. song.id, nil, 9000)
  local data = root and root.data
  if type(data) ~= "table" then app.log("oiapi 无数据", song.id, err, root and json.encode(root):sub(1, 120)) return nil end
  local items = data.items or {data}
  for _, it in ipairs(items) do
    local id = it.id and int_str(it.id) or ""
    local u = tostring(it.url or it.music_url or "")
    if id == song.id and not it.pay and u:match("^https?://") then return u end
    app.log("oiapi 不可用", song.id, id, tostring(it.pay), u:sub(1, 40))
  end
  return nil
end

-- 播放节点 2：GD 音乐台
local function gd(song)
  local root = get_json("https://music-api.gdstudio.xyz/api.php?types=url&source=netease&id=" .. song.id .. "&br=320", nil, 8000)
  local u = root and tostring(root.url or "") or ""
  if u:match("^https://") then return u end
  return nil
end

-- 播放节点 3：到酷我找同一首（歌名一致、歌手有交集、时长相差 ≤ 6 秒）
local function via_kuwo(song)
  local first_artist = (song.artist or ""):match("^[^/]+") or ""
  local list = KW.search(song.name .. " " .. first_artist, 1)
  if not list then return nil end
  local want = norm(song.name)
  for i = 1, math.min(#list, 10) do
    local c = list[i]
    local same_name = norm(c.name) == want
    local same_artist = first_artist == "" or norm(c.artist):find(norm(first_artist), 1, true) ~= nil
    local close = song.duration <= 0 or c.duration <= 0 or math.abs(c.duration - song.duration) <= 6000
    if same_name and same_artist and close then
      local u = KW.url(c, "320k")
      if u then return u, "酷我同名曲" end
    end
  end
  return nil
end

-- skip_oiapi：oiapi 只给了试听片段时，换其它节点重试
function WY.url(song, skip_oiapi)
  local u = not skip_oiapi and oiapi(song) or nil
  if u then return u end
  u = gd(song)
  if u then return u end
  local via
  u, via = via_kuwo(song)
  if u then return u, nil, via end
  return nil, "这首歌暂时没有可用的播放地址（可能是付费歌曲）"
end

function WY.lyric(song)
  local root, err = get_json("https://music.163.com/api/song/lyric/v1?id=" .. song.id
      .. "&lv=-1&kv=-1&tv=-1&rv=-1&yv=-1&ytv=-1&yrv=-1", WY_REF)
  if not root then return nil, err end
  local function lyr(k) return type(root[k]) == "table" and root[k].lyric or "" end
  local t = {
    lrc = lyr("lrc"),
    yrc = lyr("yrc"),
    translation = lyr("ytlrc") ~= "" and lyr("ytlrc") or lyr("tlyric"),
    roman = lyr("yromalrc") ~= "" and lyr("yromalrc") or lyr("romalrc"),
  }
  if t.lrc == "" and t.yrc == "" then return nil, "暂无歌词" end
  return t
end

-- ============================ 统一入口 ============================
local function impl(song) return song.src == "wy" and WY or KW end

function M.search(src, keyword, page) return (src == "wy" and WY or KW).search(keyword, page) end
function M.url(song, quality, retry)
  if song.src == "wy" then return WY.url(song, retry) end
  return KW.url(song, quality)
end
function M.lyric(song) return impl(song).lyric(song) end
function M.cover(song) return impl(song).cover(song) end

return M
```

`main.lua`

```lua
-- 听歌（oc.music）：搜索（酷我 / 网易云）→ 播放；底部迷你播放条，点开全屏播放页看动态歌词。
local api = require("api")
local P = require("player")
local util = require("util")
local player_page = require("player_page")

local src = storage.get("source") or "kw"
local mode = "recent"          -- "recent" 最近播放 / "search" 搜索结果
local keyword = ""
local page_no, loading, has_more = 1, false, false
local items = {}
local search_seq = 0

local input, lv, header, empty, bar, bar_cover, bar_title, bar_sub, bar_play

local HOT = {"晴天", "孤勇者", "稻香", "起风了", "海阔天空", "夜曲", "后来", "平凡之路"}

local function set_header()
  if mode == "search" then
    header.text = loading and page_no == 1 and ("正在" .. api.source_name(src) .. "搜索「" .. keyword .. "」…")
        or (api.source_name(src) .. " · 「" .. keyword .. "」" .. (#items > 0 and ("  " .. #items .. " 首") or ""))
  else
    header.text = #items > 0 and ("最近播放 · " .. #items .. " 首") or "最近播放"
  end
end

local function show_recent()
  mode = "recent"
  if empty then empty:find("e").text = "还没有播放记录。试试这些：" end
  items = P.recent()
  lv.items = items
  empty.visible = #items == 0
  set_header()
end

local function do_search(more)
  local kw = (input.text or ""):gsub("^%s+", ""):gsub("%s+$", "")
  if kw == "" then show_recent() return end
  ui.hide_keyboard()
  if not more then
    keyword, page_no, has_more = kw, 1, false
    items = {}
    lv.items = items
  else
    if loading or not has_more then return end
    page_no = page_no + 1
  end
  mode = "search"
  loading = true
  empty.visible = false
  set_header()
  search_seq = search_seq + 1
  local my, from, p = search_seq, src, page_no
  async(function()
    local list, err, more_avail = api.search(from, keyword, p)
    if my ~= search_seq then return end
    loading = false
    if not list then
      if p == 1 then header.text = err or "搜索失败" else page_no = page_no - 1 end
      ui.toast(err or "搜索失败")
      return
    end
    has_more = more_avail and true or false
    for _, s in ipairs(list) do items[#items + 1] = s end
    if from == "wy" then
      async(function()
        if api.wy.fill_covers(list) > 0 and my == search_seq then lv:refresh() end
      end)
    end
    lv:refresh()
    if p == 1 then lv.items = items end
    empty.visible = #items == 0
    if #items == 0 then empty:find("e").text = "没有找到相关歌曲，换个关键词或音源试试。也可以试试：" end
    set_header()
  end)
end

local function render_bar()
  local s = P.song
  bar.visible = s ~= nil
  if not s then return end
  bar_title.text = s.name
  local st = music.state()
  local sub = P.status ~= "" and P.status or util.subtitle(s)
  if st.state == "preparing" and P.status == "" then sub = "正在缓冲…" end
  bar_sub.text = sub
  bar_cover.src = s.cover or ""
  bar_play.name = st.state == "playing" and "pause" or "play"
end

local function song_menu(s)
  async(function()
    local pick = ui.menu(lv, {"下一首播放", "复制歌名", mode == "recent" and {text = "清空最近播放", danger = true} or nil})
    if pick == 1 then P.play_next(s)
    elseif pick == 2 then app.copy(s.name .. " - " .. (s.artist or "")) ui.toast("已复制")
    elseif pick == 3 then
      if ui.confirm{title = "清空最近播放", message = "确定清空最近播放记录？", ok = "清空", danger = true} then
        P.clear_recent()
        show_recent()
      end
    end
  end)
end

input = ui.input{
  hint = "搜索歌曲、歌手", weight = 1, ime = "search", max_length = 60,
  on_submit = function() do_search(false) end,
  on_change = function(t) if t == "" and mode == "search" then show_recent() end end,
}

local seg_items = {}
local seg_sel = 1
for i, s in ipairs(api.SOURCES) do
  seg_items[i] = s.name
  if s.key == src then seg_sel = i end
end

header = ui.text{text = "最近播放", size = 13, color = "text2", margin = {10, 14, 4, 14}}
empty = ui.column{
  padding = 20, spacing = 10, visible = false,
  children = {
    ui.text{id = "e", text = "还没有播放记录。试试这些：", color = "text2", size = 13},
  },
}
do
  local chips = ui.grid{columns = 4, spacing = 8, row_spacing = 8}
  for _, w in ipairs(HOT) do
    chips:add(ui.button{text = w, on_click = function() input.text = w do_search(false) end})
  end
  empty:add(chips)
end

lv = ui.listview{
  weight = 1, divider = true, selector = true,
  render = function(s, idx, old)
    local row = old or ui.row{
      padding = {8, 14, 8, 14}, spacing = 10,
      children = {
        ui.image{id = "c", size = 46, radius = 6, fit = "crop", bg = "surface_alt"},
        ui.column{weight = 1, children = {
          ui.text{id = "t", size = 15, single_line = true, ellipsize = "end"},
          ui.text{id = "a", size = 12, color = "text2", single_line = true, ellipsize = "end"},
        }},
        ui.column{gravity = "right", children = {
          ui.text{id = "d", size = 11, color = "hint", align = "right"},
          ui.text{id = "s", size = 10, color = "hint", align = "right"},
        }},
      },
    }
    local playing = util.same(s, P.song)
    row:find("c").src = s.cover or ""
    row:find("t").text = s.name
    row:find("t").color = playing and "accent" or "text"
    row:find("a").text = util.subtitle(s)
    row:find("d").text = (s.duration or 0) > 0 and util.mmss(s.duration) or ""
    row:find("s").text = mode == "recent" and api.source_name(s.src) or ""
    return row
  end,
  on_item_click = function(s, idx)
    if util.same(s, P.song) then player_page.open_page() return end
    P.play_list(items, idx)
    player_page.open_page()
  end,
  on_item_long_click = function(s) song_menu(s) end,
  on_reach_bottom = function()
    if mode == "search" and has_more and not loading then do_search(true) end
  end,
}

bar_cover = ui.image{size = 42, radius = 6, fit = "crop", bg = "surface_alt"}
bar_title = ui.text{size = 14, bold = true, single_line = true, ellipsize = "end"}
bar_sub = ui.text{size = 12, color = "text2", single_line = true, ellipsize = "end"}
bar_play = ui.icon{name = "play", size = 40, padding = 8, tactile = true, color = "accent",
  on_click = function() P.toggle() end}
bar = ui.row{
  bg = "card", padding = {8, 12, 8, 12}, spacing = 10, visible = false,
  on_click = function() player_page.open_page() end,
  children = {
    bar_cover,
    ui.column{weight = 1, children = {bar_title, bar_sub}},
    bar_play,
    ui.icon{name = "skip_next", size = 40, padding = 8, tactile = true, on_click = function() P.next() end},
  },
}

P.on(function(what)
  render_bar()
  if what == "song" or what == "cover" then
    if mode == "recent" then show_recent() else lv:refresh() end
  end
end)

return ui.page{
  title = "听歌",
  subtitle = "酷我 · 网易云",
  actions = {{icon = "disc", text = "正在播放", on_click = function()
    if P.song then player_page.open_page() else ui.toast("还没有在播放的歌曲") end
  end}},
  body = ui.column{
    children = {
      ui.row{
        padding = {10, 12, 4, 12}, spacing = 8,
        children = {
          input,
          ui.button{text = "搜索", style = "primary", on_click = function() do_search(false) end},
        },
      },
      ui.segmented{
        items = seg_items, selected = seg_sel, margin = {4, 12, 0, 12},
        on_change = function(i)
          src = api.SOURCES[i].key
          storage.set("source", src)
          if mode == "search" and keyword ~= "" then do_search(false) end
        end,
      },
      header,
      empty,
      lv,
    },
  },
  bottom = bar,
  on_resume = function()
    if mode == "recent" then show_recent() else lv:refresh() end
    render_bar()
  end,
}
```

`manifest.json`

```json
{
  "id": "oc.music",
  "name": "听歌",
  "description": "搜索并播放歌曲（酷我 / 网易云），全屏播放页带逐词高亮、弹簧滚动的动态歌词；支持播放队列、循环模式、音质切换与最近播放。",
  "author": "旧聊",
  "version": 1,
  "version_name": "1.0.0",
  "icon": "icon.png",
  "entry": "main.lua"
}
```

`player.lua`

```lua
-- 播放队列与状态：换歌、上一首 / 下一首、循环模式、失败自动跳过、最近播放、歌词与封面补全。
-- 界面通过 P.on(fn) 订阅变化：fn(what)，what = "song" / "state" / "lyrics" / "cover" / "status" / "queue"。
local api = require("api")

local P = {
  queue = {},        -- 歌曲数组
  index = 0,         -- 当前下标
  song = nil,        -- 当前歌曲
  mode = 1,          -- 1 列表循环 2 单曲循环 3 随机
  lyrics = nil,      -- 当前歌曲的歌词数据（给 ui.lyrics 的表），nil = 未取到
  lyrics_state = "", -- "loading" / "ok" / "none"
  status = "",       -- 提示文字（正在获取地址 / 失败原因 / 「来自酷我同名曲」）
  quality = storage.get("quality") or "320k",
}

P.MODES = {
  {name = "列表循环", icon = "repeat"},
  {name = "单曲循环", icon = "repeat"},
  {name = "随机播放", icon = "shuffle"},
}

local listeners = {}
local seq = 0           -- 每次换歌 +1，丢弃晚到的旧结果
local fails = 0         -- 连续失败次数，超过 3 次不再自动跳

function P.on(fn)
  listeners[#listeners + 1] = fn
  return function()
    for i = #listeners, 1, -1 do if listeners[i] == fn then table.remove(listeners, i) end end
  end
end

local function notify(what)
  local copy = {}
  for i, fn in ipairs(listeners) do copy[i] = fn end
  for _, fn in ipairs(copy) do
    local ok, err = pcall(fn, what)
    if not ok then app.log("listener error", err) end
  end
end

local function set_status(s)
  P.status = s or ""
  notify("status")
end

-- ---------------- 最近播放（本地保存 50 首） ----------------
local function strip(song)
  return {src = song.src, id = song.id, name = song.name, artist = song.artist, album = song.album,
          duration = song.duration, cover = song.cover}
end

function P.recent()
  return storage.get("recent") or {}
end

local function add_recent(song)
  local list = P.recent()
  for i = #list, 1, -1 do
    if list[i].src == song.src and list[i].id == song.id then table.remove(list, i) end
  end
  table.insert(list, 1, strip(song))
  while #list > 50 do table.remove(list) end
  storage.set("recent", list)
end

function P.clear_recent() storage.remove("recent") end

-- ---------------- 加载一首 ----------------
local function load_extras(song, my)
  -- 歌词
  async(function()
    local lyr = api.lyric(song)
    if my ~= seq then return end
    P.lyrics = lyr
    P.lyrics_state = lyr and "ok" or "none"
    notify("lyrics")
  end)
  -- 封面（搜索结果里没有时补取）
  if not song.cover or song.cover == "" then
    async(function()
      local c = api.cover(song)
      if my ~= seq or not c then return end
      song.cover = c
      add_recent(song)
      notify("cover")
    end)
  end
end

local function start(song, my, retry)
  set_status(retry and "只拿到试听片段，正在换其它节点…" or "正在获取播放地址…")
  async(function()
    local url, err, via = api.url(song, P.quality, retry)
    if my ~= seq then return end
    if not url then
      fails = fails + 1
      set_status(err or "获取播放地址失败")
      notify("state")
      -- 连续失败不多于 3 首时自动跳到下一首
      if fails < 3 and #P.queue > 1 then
        app.delay(1500, function() if my == seq then P.next(true) end end)
      end
      return
    end
    set_status(via and ("来自" .. via) or "")
    music.play{
      url = url,
      title = song.name, artist = song.artist, cover = song.cover or "",
      headers = {["User-Agent"] = "Mozilla/5.0 (Linux; Android 10)"},
    }
  end)
end

function P.play_index(i)
  if #P.queue == 0 then return end
  if i < 1 then i = #P.queue elseif i > #P.queue then i = 1 end
  seq = seq + 1
  P.index = i
  P.song = P.queue[i]
  P.lyrics = nil
  P.lyrics_state = "loading"
  add_recent(P.song)
  notify("song")
  start(P.song, seq)
  load_extras(P.song, seq)
end

-- 用一整个列表替换队列，从第 idx 首开始播
function P.play_list(list, idx)
  local q = {}
  for i, s in ipairs(list) do q[i] = s end
  P.queue = q
  fails = 0
  notify("queue")
  P.play_index(idx or 1)
end

-- 插到当前曲后面（下一首播放）
function P.play_next(song)
  if not P.song then P.play_list({song}, 1) return end
  table.insert(P.queue, P.index + 1, song)
  notify("queue")
  ui.toast("已添加到下一首播放")
end

function P.next(auto)
  if #P.queue == 0 then return end
  if not auto then fails = 0 end
  if P.mode == 3 and #P.queue > 1 then
    local i
    repeat i = math.random(1, #P.queue) until i ~= P.index
    P.play_index(i)
  else
    P.play_index(P.index + 1)
  end
end

function P.prev()
  if #P.queue == 0 then return end
  fails = 0
  -- 已经播了 5 秒以上：回到开头，否则上一首
  if music.position() > 5000 then music.seek(0) return end
  P.play_index(P.index - 1)
end

function P.toggle()
  if not P.song then return end
  local st = music.state().state
  if st == "error" or st == "stopped" or st == "idle" then
    seq = seq + 1
    fails = 0
    start(P.song, seq)
    load_extras(P.song, seq)
    return
  end
  music.toggle()
end

function P.cycle_mode()
  P.mode = P.mode % 3 + 1
  storage.set("mode", P.mode)
  notify("state")
  ui.toast(P.MODES[P.mode].name)
end

function P.set_quality(q)
  P.quality = q
  storage.set("quality", q)
end

function P.remove_at(i)
  if i < 1 or i > #P.queue then return end
  table.remove(P.queue, i)
  if i < P.index then
    P.index = P.index - 1
  elseif i == P.index then
    if #P.queue == 0 then
      P.index, P.song = 0, nil
      music.stop()
      notify("song")
    else
      P.play_index(math.min(i, #P.queue))
    end
  end
  notify("queue")
end

P.mode = tonumber(storage.get("mode")) or 1
math.randomseed(app.now() % 2147483647)

-- 播放器事件
app.on("music", function(ev, info, detail)
  if ev == "completed" then
    fails = 0
    if P.mode == 2 then
      music.seek(0)
      music.resume()
    else
      P.next(true)
    end
  elseif ev == "error" then
    fails = fails + 1
    set_status("播放失败：" .. tostring(detail or ""))
    if fails < 3 and #P.queue > 1 then
      local my = seq
      app.delay(1500, function() if my == seq then P.next(true) end end)
    end
  elseif ev == "prepared" then
    -- 只返回了试听片段（如酷我的会员歌只给十几秒）：不当整曲播放，提示并跳过
    local dur = tonumber(detail) or 0
    local want = P.song and P.song.duration or 0
    if dur > 0 and want > 60000 and dur < 60000 and dur < want * 0.5 then
      music.stop()
      -- 网易云曲目：先换其它节点（GD / 酷我同名曲）再试一次
      if P.song.src == "wy" and not P.song.retried then
        P.song.retried = true
        start(P.song, seq, true)
        return
      end
      fails = fails + 1
      set_status("「" .. P.song.name .. "」只提供 " .. math.floor(dur / 1000) .. " 秒试听片段，已跳过")
      ui.toast("这首是会员歌曲，音源只给了试听片段")
      if fails < 3 and #P.queue > 1 then
        local my = seq
        app.delay(1800, function() if my == seq then P.next(true) end end)
      end
    end
  elseif ev == "state" then
    if detail == "playing" then fails = 0 end
  end
  notify("state")
end)

return P
```

`player_page.lua`

```lua
-- 全屏播放页：封面模糊背景 + 原生同步歌词（ui.lyrics，逐词高亮 / 弹簧错峰滚动）+ 进度 + 控制。
local P = require("player")
local util = require("util")

local M = {}

local WHITE = "#FFFFFFFF"
local WHITE2 = "#B3FFFFFF"
local WHITE3 = "#80FFFFFF"

function M.open()
  local bg, cover, title, artist, lyrics, status, cur, total, slider, btn_play, btn_mode
  local dragging = false
  local tick, unsubscribe

  local function lyric_message()
    if not P.song then return "还没有在播放的歌曲" end
    if P.lyrics_state == "loading" then return "正在加载歌词…" end
    return "暂无歌词，请欣赏"
  end

  local function render_song()
    local s = P.song
    title.text = s and s.name or "听歌"
    artist.text = s and util.subtitle(s) or ""
    local c = s and s.cover or ""
    cover.src = c
    bg.src = c
    if P.lyrics then
      local n = lyrics:set_lyrics(P.lyrics)
      if n == 0 then lyrics.message = lyric_message() end
    else
      lyrics:set_lyrics(nil)
      lyrics.message = lyric_message()
    end
  end

  local function render_state()
    local st = music.state()
    btn_play.name = (st.state == "playing") and "pause" or "play"
    btn_mode.name = P.MODES[P.mode].icon
    btn_mode.alpha = P.mode == 1 and 0.75 or 1
    local s = P.status
    if s == "" and st.buffering then s = "缓冲中…" end
    if s == "" and st.state == "preparing" then s = "正在缓冲…" end
    status.text = s
    status.visible = s ~= ""
  end

  local function render_progress()
    if dragging then return end
    local st = music.state()
    local live = st.state == "playing" or st.state == "paused" or st.state == "completed"
    local dur = live and (st.duration or 0) or 0
    if dur <= 0 and P.song then dur = P.song.duration or 0 end
    local pos = live and (st.position or 0) or 0
    cur.text = util.mmss(pos)
    total.text = util.mmss(dur)
    slider.value = dur > 0 and math.floor(pos * 1000 / dur) or 0
  end

  local function choose_quality()
    async(function()
      local qs = {"128k", "320k", "flac"}
      local names = {"标准 128k", "高品 320k", "无损 FLAC（酷我）"}
      local sel = 2
      for i, q in ipairs(qs) do if q == P.quality then sel = i end end
      local pick = ui.choose{title = "音质（下一首生效）", items = names, selected = sel}
      if pick then P.set_quality(qs[pick]) ui.toast("已切换为" .. names[pick]) end
    end)
  end

  local function more_menu(anchor)
    async(function()
      local s = P.song
      local items = {"播放队列（" .. #P.queue .. " 首）", "音质：" .. P.quality}
      if s then items[#items + 1] = "复制歌名" end
      local pick = ui.menu(anchor, items)
      if pick == 1 then require("queue_page").open()
      elseif pick == 2 then choose_quality()
      elseif pick == 3 and s then app.copy(s.name .. " - " .. (s.artist or "")) ui.toast("已复制") end
    end)
  end

  local function icon_btn(name, size, on_click)
    -- size 是图形大小；icon 的 size 含内边距，所以要加上两侧 padding
    return ui.icon{name = name, size = size + 20, color = WHITE, padding = 10, on_click = on_click, tactile = true}
  end

  bg = ui.image{width = "match", height = "match", fit = "crop", blur = 85, alpha = 0.6}
  cover = ui.image{size = 46, radius = 8, fit = "crop", bg = "#33FFFFFF"}
  title = ui.text{text = "", size = 17, bold = true, color = WHITE, single_line = true, ellipsize = "end"}
  artist = ui.text{text = "", size = 13, color = WHITE2, single_line = true, ellipsize = "end"}
  lyrics = ui.lyrics{weight = 1, color = WHITE, text_size = 23, anchor = 0.34, side_padding = 22}
  status = ui.text{text = "", size = 12, color = WHITE3, align = "center", visible = false, margin = {0, 16, 6, 16}}
  cur = ui.text{text = "00:00", size = 12, color = WHITE2, width = 46}
  total = ui.text{text = "00:00", size = 12, color = WHITE2, width = 46, align = "right"}
  slider = ui.slider{weight = 1, min = 0, max = 1000,
    on_change = function(v, from_user)
      if not from_user then return end
      dragging = true
      local dur = music.duration()
      if dur <= 0 and P.song then dur = P.song.duration or 0 end
      cur.text = util.mmss(dur * v / 1000)
    end,
    on_release = function(v)
      local dur = music.duration()
      if dur > 0 then
        music.seek(math.floor(dur * v / 1000))
        lyrics:seek_to(math.floor(dur * v / 1000))
      end
      dragging = false
    end,
  }
  btn_play = ui.icon{name = "play", size = 68, color = WHITE, padding = 18, bg = "#33FFFFFF", radius = 34,
    tactile = true, on_click = function() P.toggle() end}
  btn_mode = icon_btn("repeat", 24, function() P.cycle_mode() end)
  local btn_more
  btn_more = icon_btn("more", 24, function() more_menu(btn_more) end)

  local page = ui.page{
    topbar = false,
    bg = "#FF141519",
    body = ui.stack{
      children = {
        bg,
        ui.column{width = "match", height = "match", bg = "#8C0B0C0F"},
        ui.column{
          width = "match", height = "match",
          children = {
            ui.row{
              -- 右侧留出系统胶囊（··· ✕）的位置
              padding = {30, 120, 6, 4}, spacing = 6,
              children = {
                icon_btn("arrow_back", 24, function() nav.pop() end),
                cover,
                ui.column{weight = 1, margin_left = 4, children = {title, artist}},
              },
            },
            lyrics,
            status,
            ui.row{padding = {4, 16, 0, 16}, children = {cur, slider, total}},
            ui.row{
              gravity = "center", padding = {8, 16, 26, 16}, spacing = 14,
              children = {
                btn_mode,
                icon_btn("skip_previous", 32, function() P.prev() end),
                btn_play,
                icon_btn("skip_next", 32, function() P.next() end),
                btn_more,
              },
            },
          },
        },
      },
    },
    on_resume = function()
      render_song()
      render_state()
      render_progress()
      if not tick then tick = app.interval(500, render_progress) end
    end,
    on_pause = function()
      if tick then app.cancel(tick) tick = nil end
    end,
    on_destroy = function()
      if tick then app.cancel(tick) tick = nil end
      if unsubscribe then unsubscribe() end
    end,
  }

  unsubscribe = P.on(function(what)
    if what == "song" or what == "lyrics" or what == "cover" then render_song() end
    render_state()
    if what == "song" then render_progress() end
  end)

  render_song()
  render_state()
  render_progress()
  return page
end

function M.open_page()
  nav.push(M.open)
end

return M
```

`queue_page.lua`

```lua
-- 播放队列：点击切歌，长按移出队列。
local P = require("player")
local util = require("util")
local api = require("api")

local M = {}

function M.build()
  local lv, unsubscribe
  local function refresh()
    lv.items = P.queue
    if nav.depth() > 0 then nav.set_title("播放队列", #P.queue .. " 首 · " .. P.MODES[P.mode].name) end
  end
  lv = ui.listview{
    weight = 1, divider = true, selector = true,
    render = function(s, idx, old)
      local playing = idx == P.index
      local row = old or ui.row{
        padding = {10, 14, 10, 14}, spacing = 10,
        children = {
          ui.text{id = "n", size = 13, color = "hint", width = 26},
          ui.column{weight = 1, children = {
            ui.text{id = "t", size = 15, single_line = true, ellipsize = "end"},
            ui.text{id = "a", size = 12, color = "text2", single_line = true, ellipsize = "end"},
          }},
          ui.text{id = "s", size = 11, color = "hint"},
        },
      }
      row:find("n").text = playing and "▶" or tostring(idx)
      row:find("n").color = playing and "accent" or "hint"
      row:find("t").text = s.name
      row:find("t").color = playing and "accent" or "text"
      row:find("a").text = util.subtitle(s)
      row:find("s").text = api.source_name(s.src)
      return row
    end,
    on_item_click = function(s, idx) P.play_index(idx) end,
    on_item_long_click = function(s, idx)
      async(function()
        local pick = ui.menu(lv, {"移出队列"})
        if pick == 1 then P.remove_at(idx) end
      end)
    end,
  }
  local page = ui.page{
    title = "播放队列",
    body = lv,
    on_resume = refresh,
    on_destroy = function() if unsubscribe then unsubscribe() end end,
  }
  unsubscribe = P.on(function(what)
    if what == "song" or what == "queue" or what == "state" then lv.items = P.queue end
  end)
  lv.items = P.queue
  return page
end

function M.open()
  nav.push(M.build)
end

return M
```

`util.lua`

```lua
local U = {}

function U.mmss(ms)
  ms = tonumber(ms) or 0
  if ms < 0 then ms = 0 end
  local s = math.floor(ms / 1000)
  return string.format("%02d:%02d", math.floor(s / 60), s % 60)
end

-- 「歌手 · 专辑」
function U.subtitle(song)
  local a = song.artist or ""
  if song.album and song.album ~= "" then
    a = (a ~= "" and (a .. " · ") or "") .. song.album
  end
  return a
end

function U.same(a, b)
  return a and b and a.src == b.src and a.id == b.id
end

return U
```

### 便签（`oc.notes`）

本地便签：新建、编辑、搜索、置顶、重命名、删除与导出。索引用 storage，正文用 fs 文件保存。

下载：`http://oc.mcl0.cn/miniapp/samples/oc.notes.cip`

`editor.lua`

```lua
-- 编辑页：标题 + 多行正文；输入时防抖自动保存，离开页面时再保存一次
local store = require("store")
local util = require("util")

local M = {}

function M.page(id)
  local note, body = store.get(id)
  if not note then
    return ui.page{title = "便签", children = {ui.text{text = "便签不存在或已被删除", center = true, color = "text2"}}}
  end

  local dirty, deleted = false, false
  local title_in, body_in

  local function save(silent)
    if deleted or not dirty then return end
    store.save(id, title_in.text, body_in.text)
    dirty = false
    app.emit("notes_changed")                 -- 自定义事件：通知列表页刷新
    if not silent then ui.toast("已保存") end
  end

  local autosave = util.debounce(800, function() save(true) end)

  local function on_edit()
    dirty = true
    autosave()
  end

  title_in = ui.input{text = note.title, hint = "标题", max_length = 40, on_change = on_edit}
  body_in = ui.input{
    text = body, hint = "写点什么…", single_line = false, weight = 1, gravity = "top",
    on_change = function(text)
      on_edit()
      nav.set_title("编辑便签", util.ulen(text) .. " 字")   -- 只在事件回调里调用 nav.*，它作用于当前最上层页面
    end,
  }

  return ui.page{
    title = "编辑便签",
    subtitle = util.ulen(body) .. " 字",
    actions = {
      {text = "保存", on_click = function() save(false) end},
      {text = "删除", on_click = function()
        async(function()
          local ok = ui.confirm{title = "删除便签", message = "确定删除这条便签？此操作不可恢复。", ok = "删除", danger = true}
          if not ok then return end
          deleted = true
          store.delete(id)
          app.emit("notes_changed")
          nav.pop()
        end)
      end},
    },
    body = ui.column{padding = 8, spacing = 8, children = {title_in, body_in}},
    on_pause = function() save(true) end,
    on_destroy = function() save(true) end,
  }
end

function M.open(id)
  nav.push(M.page, id)
end

return M
```

`main.lua`

```lua
-- 便签（oc.notes）：列表 / 搜索 / 新建 / 置顶 / 重命名 / 删除 / 导出
local store  = require("store")
local editor = require("editor")
local util   = require("util")

local query = ""
local lv, empty

local function refresh()
  local list = store.list(query)
  lv.items = list
  empty.text = (query ~= "") and "没有匹配的便签" or "还没有便签，点右上角「＋」新建"
  empty.visible = (#list == 0)
  -- nav.* 作用于最上层页面：编辑页盖在上面时不要去改列表页的标题
  if nav.depth() == 1 then
    local st = store.stats()
    nav.set_title("便签", st.count .. " 条 · " .. util.fmt_size(st.bytes))
  end
end

-- 新建：先弹输入框问标题（async 风格：prompt 直接返回输入的文本，取消返回 nil）
local function new_note()
  async(function()
    local title = ui.prompt{title = "新建便签", hint = "标题（可留空）", max_length = 40}
    if title == nil then return end
    local id = store.create(title)
    refresh()
    editor.open(id)
  end)
end

local function export_all()
  local text = store.export_text()
  if text == "" then
    ui.toast("没有可导出的便签")
    return
  end
  local ok, err = fs.write("export/notes.txt", text)
  if not ok then
    ui.toast("导出失败：" .. tostring(err))
    return
  end
  async(function()
    local pick = ui.choose{
      title = "已导出到 export/notes.txt（" .. util.fmt_size(fs.size("export/notes.txt")) .. "）",
      items = {"分享文本", "复制到剪贴板"},
    }
    if pick == 1 then
      app.share(text, "我的便签")
    elseif pick == 2 then
      app.copy(text)
      ui.toast("已复制")
    end
  end)
end

local function note_menu(n)
  async(function()
    local pick = ui.menu(lv, {n.pinned and "取消置顶" or "置顶", "重命名", {text = "删除", danger = true}})
    if pick == 1 then
      store.set_pinned(n.id, not n.pinned)
      refresh()
    elseif pick == 2 then
      local t = ui.prompt{title = "重命名", hint = "标题", text = n.title or "", max_length = 40}
      if t ~= nil then
        store.rename(n.id, t)
        refresh()
      end
    elseif pick == 3 then
      local ok = ui.confirm{
        title = "删除便签",
        message = "确定删除「" .. util.nz(n.title, "无标题") .. "」？此操作不可恢复。",
        ok = "删除", danger = true,
      }
      if ok then
        store.delete(n.id)
        refresh()
        ui.toast("已删除")
      end
    end
  end)
end

local function render(n)
  return ui.column{padding = {10, 12}, spacing = 3, children = {
    ui.row{children = {
      ui.text{
        text = (n.pinned and "[顶] " or "") .. util.nz(n.title, "（无标题）"),
        size = 16, bold = true, single_line = true, ellipsize = "end", weight = 1,
      },
      ui.text{text = util.fmt_time(n.updated), size = 11, color = "hint"},
    }},
    ui.text{text = util.nz(n.preview, "（空）"), size = 13, color = "text2", max_lines = 2},
  }}
end

lv = ui.listview{
  weight = 1,
  divider = true,
  items = {},
  render = render,
  on_item_click = function(n) editor.open(n.id) end,
  on_item_long_click = note_menu,
}

empty = ui.text{center = true, color = "text2", padding = 32, visible = false}

local search = ui.input{
  hint = "搜索标题或摘要", ime = "search",
  on_change = function(text)
    query = util.trim(text)
    refresh()
  end,
}

-- 编辑页保存 / 删除后发出 notes_changed，这里订阅并刷新
app.on("notes_changed", refresh)
refresh()

return ui.page{
  title = "便签",
  actions = {
    {icon = "plus", on_click = new_note},
    {text = "导出", on_click = export_all},
  },
  body = ui.column{padding = 8, spacing = 8, children = {search, empty, lv}},
  on_resume = refresh,
}
```

`manifest.json`

```json
{
  "id": "oc.notes",
  "name": "便签",
  "description": "本地便签：新建、编辑、搜索、置顶、重命名、删除与导出。索引用 storage，正文用 fs 文件保存。",
  "author": "旧聊",
  "version": 1,
  "version_name": "1.0.0",
  "icon": "icon.png",
  "entry": "main.lua"
}
```

`store.lua`

```lua
-- 数据层：
--   storage["notes_index"]  = 便签索引（数组，每项 {id, title, preview, updated, pinned}），体积小，常驻内存
--   fs  notes/<id>.txt       = 便签正文，每条一个文件（可以很长，不放进 storage）
local util = require("util")

local M = {}

local INDEX_KEY = "notes_index"
local SEQ_KEY = "notes_seq"
local DIR = "notes/"

local index = nil   -- 内存缓存

local function load_index()
  if index then return index end
  local v = storage.get(INDEX_KEY)
  index = type(v) == "table" and v or {}
  return index
end

local function save_index()
  storage.set(INDEX_KEY, load_index())
end

local function path(id) return DIR .. id .. ".txt" end

local function find(id)
  for i, n in ipairs(load_index()) do
    if n.id == id then return n, i end
  end
  return nil
end

-- 列表：置顶优先，其次按更新时间倒序；query 匹配标题或摘要
function M.list(query)
  local out = {}
  for _, n in ipairs(load_index()) do
    if util.contains(n.title, query) or util.contains(n.preview, query) then out[#out + 1] = n end
  end
  table.sort(out, function(a, b)
    local pa, pb = a.pinned and 1 or 0, b.pinned and 1 or 0
    if pa ~= pb then return pa > pb end
    return (a.updated or 0) > (b.updated or 0)
  end)
  return out
end

-- 返回 meta, body；不存在返回 nil
function M.get(id)
  local n = find(id)
  if not n then return nil end
  local body = fs.read(path(id)) or ""
  return n, body
end

function M.create(title)
  local seq = (tonumber(storage.get(SEQ_KEY, 0)) or 0) + 1
  storage.set(SEQ_KEY, seq)
  local id = "n" .. seq
  table.insert(load_index(), {id = id, title = util.trim(title), preview = "", updated = os.time(), pinned = false})
  save_index()
  fs.write(path(id), "")
  return id
end

function M.save(id, title, body)
  local n = find(id)
  if not n then return false end
  body = tostring(body or "")
  n.title = util.trim(title)
  n.preview = util.cut((body:gsub("%s+", " ")), 100)
  n.updated = os.time()
  local ok, err = fs.write(path(id), body)
  if not ok then
    app.log("写入失败", id, err)
    return false, err
  end
  save_index()
  return true
end

function M.rename(id, title)
  local n = find(id)
  if not n then return false end
  n.title = util.trim(title)
  save_index()
  return true
end

function M.set_pinned(id, pinned)
  local n = find(id)
  if not n then return false end
  n.pinned = pinned and true or false
  save_index()
  return true
end

function M.delete(id)
  local _, i = find(id)
  if not i then return false end
  table.remove(load_index(), i)
  save_index()
  fs.delete(path(id))
  return true
end

-- 统计：条数与正文占用字节数
function M.stats()
  local bytes = 0
  for _, f in ipairs(fs.list("notes")) do bytes = bytes + (f.size or 0) end
  return {count = #load_index(), bytes = bytes}
end

-- 导出为一份纯文本
function M.export_text()
  local parts = {}
  for _, n in ipairs(M.list("")) do
    local _, body = M.get(n.id)
    parts[#parts + 1] = string.format("## %s\n%s\n\n%s\n", util.nz(n.title, "（无标题）"),
      os.date("%Y-%m-%d %H:%M", n.updated or 0), body or "")
  end
  return table.concat(parts, "\n---\n\n")
end

return M
```

`util.lua`

```lua
-- 通用小工具（注意：Lua 字符串是字节串，中文每字 3 字节，截断 / 计数要按 UTF-8 字符处理）
local M = {}

local CHAR = "[\0-\127\194-\244][\128-\191]*"   -- 匹配一个 UTF-8 字符

function M.trim(s)
  s = tostring(s == nil and "" or s)
  return (s:gsub("^%s+", ""):gsub("%s+$", ""))
end

function M.nz(s, fallback)
  if s == nil or s == "" then return fallback end
  return s
end

-- UTF-8 字符数
function M.ulen(s)
  local _, n = tostring(s or ""):gsub("[^\128-\191]", "")
  return n
end

-- 最多保留 n 个字符，超出加省略号
function M.cut(s, n)
  s = tostring(s or "")
  local out, count = {}, 0
  for ch in s:gmatch(CHAR) do
    count = count + 1
    if count > n then return table.concat(out) .. "…" end
    out[count] = ch
  end
  return s
end

-- 不区分大小写的「包含」判断
function M.contains(hay, needle)
  if needle == nil or needle == "" then return true end
  return tostring(hay or ""):lower():find(tostring(needle):lower(), 1, true) ~= nil
end

function M.fmt_time(sec)
  sec = tonumber(sec) or 0
  if sec <= 0 then return "" end
  local d, n = os.date("*t", sec), os.date("*t", os.time())
  if d.year == n.year and d.yday == n.yday then return os.date("今天 %H:%M", sec) end
  if d.year == n.year then return os.date("%m-%d %H:%M", sec) end
  return os.date("%Y-%m-%d", sec)
end

function M.fmt_size(bytes)
  bytes = tonumber(bytes) or 0
  if bytes < 1024 then return string.format("%d B", bytes) end
  return string.format("%.1f KB", bytes / 1024)
end

-- 连续触发时只在最后一次之后 ms 毫秒执行一次 fn
function M.debounce(ms, fn)
  local timer = nil
  return function()
    if timer then app.cancel(timer) end
    timer = app.delay(ms, function()
      timer = nil
      fn()
    end)
  end
end

return M
```

