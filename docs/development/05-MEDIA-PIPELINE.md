# 05 媒体管线

## 1. 目标（对应官方 6 项自检里的 3 项）

1. **媒体零重复拉取**：同一 `media_id` 在 `getUrls` 生命周期内只解析一次。
2. **缩略图优先**：列表/头像一律先要 `thumb`，原图只在点开大图/下载时取。
3. **上传不重传**：上传前先 `media.check`，命中则直接复用。

## 2. 数据模型

```kotlin
data class MediaRef(val chatId: Long, val mediaId: Long, val kind: Kind)  // Kind = ORIG | THUMB

// 解析通道：ocmedia://pub/<id>/<kind>  或  ocmedia://<chat_id>/<id>/<kind>
fun parseRef(uri: String): MediaRef?    // pub 时 chatId = 0
```

**解析规则**（必须严格）：

- scheme 必须是 `ocmedia`；host 段是 `pub` 或纯数字（chat_id）；后面是 media_id 与 kind。
- `kind` 只接受 `orig` / `thumb`，其他值视为非法（不要猜）。
- 消息里的 `media_id`（Long）与 `body` 里的 `ocmedia://` 引用**都**可能出现：文本消息 type=1 的 body 可能内嵌图片引用（富文本），解析 body 时按 token 切分渲染，不要当纯字符串展示 `ocmedia://...`。

## 3. URL 获取（`media.getUrls`）

### 3.1 批量与缓存

- `media.getUrls(items=[{media_id, chat_id, kind}], limit≤20)`（参数名实测为 `items`，缺失时返回 400 `BAD_PARAMS`）；**单批 ≤ 20**。
- 返回 `{urls:[{media_id,kind,url,fallback_url,expires_at,ttl_ms}]}`，**url 是短期签名地址**（`ttl_ms` 内有效）。
- 缓存键 `(media_id, kind)` → `{url, expiresAt}`；命中条件：`now + 5min < expiresAt`（留安全边际），否则重新解析。
- **同键 60 秒内最多 2 次**（服务端硬限）：用 `RateLimiter` 记账，超限直接走负缓存（`failed_until = now+60s`）。
- `20 次/分、80 项/分`：用令牌桶（1 个"批"=1 次，20 项=4 次额度？按服务端口径保守实现：每次请求记 1 次、项数计入 80 项/分的桶）。

### 3.2 请求合并（关键性能点）

进入会话瞬间，一屏 20 条消息可能含 5 张图。做法：

```kotlin
suspend fun resolveAll(refs: List<MediaRef>): Map<MediaRef, MediaUrl> {
    val need = refs.filter { cache.get(it) == null }
    return need.chunked(20).flatMap { batch -> rpc.call("media.getUrls", ...) }
}
```

再叠加 `InFlight`：相同 `MediaRef` 的并发请求返回同一个 `Deferred`（见 01 并发模型）。

### 3.3 失败与过期

- `FILE_EXPIRED` / `NOT_FOUND`：`media.state = FAILED`，UI 显示"文件已过期（7 天）"，**不要再重试**。
- 网络失败：1 次重试（退避 2s），仍失败 → 负缓存 60s。
- `expires_at` 已过且文件还没下载完：重新拿 url，**用 HTTP Range 续传**（前提：服务端支持 Range；实测确认后再启用断点续传，否则整文件重下）。

## 4. 下载与磁盘缓存

### 4.1 目录布局

```
files/media/
  thumb/<media_id>.webp        // 缩略图，目标 ≤ 32 KB
  orig/<media_id>.<ext>        // 原图/语音/文件
  tmp/<uuid>.part              // 下载中
```

- 全部用 `media_id` 命名，天然去重；扩展名由 `mime` 推导（image/webp→webp，audio/mp4→m4a，其他用原始 `filename` 的扩展名，无则 `.bin`）。
- 写入方式：先写 `tmp/*.part` → `fsync` → `rename` 到最终名（原子），失败清理 tmp。
- **不要**用 `.nomedia` 隐藏（用户可能想从文件管理器找文件）；改用 `Android/data` 私有目录（卸载即清）。

### 4.2 下载队列

- 优先级：`THUMB_VISIBLE > ORIG_VISIBLE > THUMB_PREFETCH > ORIG_USER_REQUEST`。
- 并发：Wi-Fi 3 个、移动网络 2 个；失败重试 2 次（指数退避）。
- 进度写入 `media` 表（`downloaded_bytes`），UI 订阅单条 Flow。
- 图片压缩：`thumb` 由服务端提供，**不要**自己用原图缩（省一次下载）；只有服务端没有 thumb 时才本地生成并缓存。

### 4.3 LRU 与配额

- 总配额：默认 1 GiB（设置页可调 256MB/1GB/不限）。
- 淘汰顺序：`last_access_ms` 最老的先删；**引用中的**（`ref_count>0` 且会话未归档）不删；正在下载的不删。
- 每次 App 冷启动检查一次配额（后台协程，不阻塞首屏）。
- 清理时同步把 `media.local_path` 置空、`state=NONE`，UI 显示占位图并允许点击重下。

### 4.4 Coil 集成

自定义 `MediaModel(val ref: MediaRef)` + `Fetcher`：

1. 查 `media` 表是否 ready → 直接 `File`；
2. 否则 `resolveAll` 拿 url → OkHttp 下载 → 落盘 → 返回 `File`；
3. 失败 → `ErrorResult`（Coil 会显示 error drawable）。

**禁止**把签名 url 直接交给 Coil（会绕过缓存与配额，签名过期后还留一堆坏缓存）。

## 5. 上传

### 5.1 流程

```
1. 用户选图/文件/录音 → 本地得到 (file, mime, w, h, duration)
2. 计算 sha256（流式，大文件不要读进内存）+ size
3. media.check([{sha256,size}])
     exists=true  → 复用 media_id（**零上传**）
     exists=false → 4
4. media.uploadInit({sha256, md5?, size, mime, filename, transport:"proxy", accept_put:true})
     → {upload_id, ...}；若返回 PUT 直传地址且我们实现了它，优先直传（省网关流量）；否则走 proxy 分片
5. 分片：chunk = 512 KiB（网关友好），逐片 media.uploadChunk({upload_id, offset, data_b64})
     每片成功后记录 next_offset；网络失败或进程被杀后**从 next_offset 续传**
6. media.uploadComplete({upload_id, width, height, duration}) → {media_id}
```

### 5.2 约束与前置校验

| 类型 | 上限 | 客户端前置动作 |
|---|---|---|
| 图片 | 5 MiB | 选图后用 `BitmapFactory` 采样 + JPEG/WebP 重编码到长边 ≤ 2048 且 ≤ 5 MiB；**保留原始 EXIF 方向**（重编码时应用旋转） |
| 语音 | —（按文件 50 MiB） | 录音 m4a/aac 单声道 32 kbps 足够 |
| 文件 | 50 MiB | 超限直接拒绝并提示，不要开始上传 |

- Base64 膨胀：512 KiB → 约 683 KiB 字符串，接近但安全于网关 4 MiB 限制（分片时不要一批塞多片）。
- 上传期间 UI 显示进度（按已发字节/总字节），允许取消（取消后调 `uploadChunk` 不调 `uploadComplete`，服务端孤儿 upload 由服务端 TTL 清理）。
- 上传在 `outbox` 里以 `kind=UPLOAD` 记录，**跨进程可恢复**；恢复时先 `media.check` 再决定是否续传。

### 5.3 缓存命中率

- `media.check` 结果本地记 `sha256 → media_id` 的 LRU（500 条，持久化在 `kv_meta` 或独立表），同图二次发送完全跳过网络。
- 已知重复场景：转发同一张图、从同一相册多选、表情广场保存后发送。

## 6. 展示细节

| 场景 | 约定 |
|---|---|
| 图片气泡 | 先显示 `thumb`（aspectRatio 从 `ext` 或本地缓存取，未知时给 4:3 占位），点击进全屏查看器（先看 thumb 立即显示，再加载 orig 淡入） |
| 语音 | 时长条 + 播放；`audio` 用 `ExoPlayer` 单实例，切页面释放；不要用 MediaPlayer（2.4.x 的 Service 永不 stop 是坑） |
| 文件 | 图标按 mime + 文件名 + 大小；点击：已下载 → `ACTION_VIEW` via FileProvider；未下载 → 先下载再打开 |
| 视频 | 若 body/mime 是 video：先 thumb，点击后才下载（避免流量）；7 天后过期提示 |
| 头像 | 全部请求 `thumb`，用 `media_id` 做内存缓存 key |
| 发送中 | 本地缩略图立即显示（用户自己看得到），不要等上传完 |

## 7. 与 E2E 兼容层的关系

若用户开启 E2E（见 10），媒体走"先加密再上传"：type=4 文件 + body 带 wrapped key。此时：

- `thumb` 不成立（服务端缩略图/审核失效）→ UI 必须显示"加密文件"占位，点击下载后本地解密展示；
- 文件仍受 7 天过期约束 → E2E 媒体是"临时"的，必须提前告诉用户；
- 上传流程不变（`media.check` 拿到的仍是加密后的 sha256，天然去重）。

## 8. 测试

1. `parseRef` 用例：`pub`/纯数字 chat_id、非法 kind、缺段、超长 id。
2. `getUrls` 批量：25 个 ref → 2 批（20+5）；缓存命中后不再发请求；同键 60s 只发 2 次。
3. 下载：断点续传（Range 不支持时整文件重下）；配额满时 LRU 淘汰不删引用中的文件。
4. 上传：100 KiB / 5 MiB / 50 MiB+1 三类；中断后从 next_offset 续传；重复上传同一 sha256 触发复用。
5. 过期：把 `expires_at` 设为过去，断言走重解析路径。

---

## 9. 线上实测校正（2026-12-12）

> 证据：`docs/profile/probe-report-2026-12-12.md` `5（68 字节 PNG 全链路成功）。

1. **`used_kind` 字段（文档未写）**：请求 `kind:"thumb"` 时返回项带 `used_kind`，小图无缩略图会 `used_kind:"orig"` → 缓存必须按 `used_kind` 存，不能按请求的 `kind`。
2. **下载 URL 是预签名对象存储地址**：`https://oldchat.cn-nb2.rains3.com/m/…?X-Amz-…&X-Amz-Expires=1800`（30 分钟），不是 `/v3/media/download`。`expires_at` 用于失效判断，本地缓存**永不过期**，URL 只在未命中时重新换取。
3. **请求体 4 MiB 硬顶**：分片大小按**原始字节 ≤ 768 KiB**（base64 后约 1 MiB），一片一请求，绝不把多片并进一个 `calls`。
4. 尺寸上限实测：图片 6 MiB → `IMAGE_TOO_LARGE`；文件 60 MiB → `INVALID_FILE_SIZE`（错误 `r` 为 `{}`、无 `msg`）。
5. 秒传实测有效：上传后同 sha256 再 `media.check` → `exists:true + media_id`，直接复用。
6. 限流实测：同一 `(media_id,kind)` 60 秒内第 2 次 → **429 `CACHE_REUSE_REQUIRED`**（含具体 media_id/kind 文案）；`media.getUrls` 单批 21 项 → 400 `TOO_MANY_ITEMS`。
