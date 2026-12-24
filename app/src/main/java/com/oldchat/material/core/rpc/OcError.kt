package com.oldchat.material.core.rpc

/** 统一错误模型（01 §7）。所有层（Repository / ViewModel / UI）只认它。 */
sealed interface OcError {
    data object Offline : OcError
    /** 网关级/信封级错误（HTTP 400/403/405/413 或顶层 {ok:false}），整批失败 */
    data class Gateway(val err: String, val msg: String? = null, val status: Int = 0) : OcError
    /** 方法级错误（HTTP 200 且 results[].ok=false），只影响单条 */
    data class Method(val err: String, val msg: String? = null) : OcError
    /** 429 RATE_LIMITED / CACHE_REUSE_REQUIRED / 纯文本 FLOOD_WAIT_N */
    data class FloodWait(val seconds: Int, val code: String = "RATE_LIMITED") : OcError
    data object Unauthorized : OcError
    data class Transport(val message: String? = null) : OcError

    fun userMessage(): String = when (this) {
        Offline -> "网络不可用，请检查连接"
        Unauthorized -> "登录状态已失效，请重新登录"
        is FloodWait -> "请求过于频繁，请 $seconds 秒后重试"
        is Gateway -> msg?.takeIf { it.isNotBlank() } ?: localText(err)
        is Method -> msg?.takeIf { it.isNotBlank() } ?: localText(err)
        is Transport -> if (message == "响应解析失败") "服务器响应格式异常，请更新客户端后重试" else "连接服务器失败，请稍后重试"
    }

    companion object {
        /** 服务端方法级错误常常没有 msg（实测），必须有本地文案兜底 */
        fun localText(err: String): String = when (err) {
            "BAD_PARAMS" -> "参数不正确"
            "BAD_JSON" -> "请求格式错误"
            "EMPTY_CALLS" -> "请求为空"
            "BATCH_TOO_LARGE" -> "批量请求过大"
            "TOO_MANY_ITEMS" -> "单次媒体项过多"
            "PAYLOAD_TOO_LARGE" -> "请求体过大"
            "METHOD_NOT_ALLOWED" -> "该功能不在官方网关白名单内"
            "INVALID_CREDENTIALS" -> "账号或密码错误"
            "USER_EXISTS" -> "用户名已被占用"
            "INVALID_USERNAME" -> "用户名格式不正确"
            "INVALID_PASSWORD" -> "密码格式不正确"
            "INVALID_NICKNAME" -> "昵称格式不正确"
            "ACCOUNT_BANNED" -> "账号已被封禁"
            "CHAT_OR_MEDIA_NOT_FOUND" -> "会话或媒体不存在"
            "OWNER_CANNOT_LEAVE" -> "群主不能直接退出，请先转让群主"
            "OFFICIAL_GROUP_PROTECTED" -> "官方群受保护，无法执行该操作"
            "INSUFFICIENT_COINS" -> "旧币不足"
            "TITLE_TAKEN" -> "称号已被占用"
            "INVALID_TITLE" -> "称号包含不允许的内容"
            "RED_PACKET_EMPTY" -> "红包已被领完"
            "RED_PACKET_CLAIMED" -> "你已经领过这个红包"
            "GROUP_NOT_FOUND" -> "群组不存在"
            "GROUP_DISSOLVED" -> "该群已解散"
            "MEDIA_NOT_UPLOADED" -> "媒体文件尚未上传完成"
            "SHA256_MISMATCH" -> "文件校验失败（SHA-256 不一致）"
            "SESSION_REQUIRED" -> "会话需要重新建立，请重试"
            "EMAIL_EXISTS" -> "邮箱已被绑定"
            "EMAIL_NOT_FOUND" -> "邮箱不存在"
            "INVALID_EMAIL" -> "邮箱格式不正确"
            "EMAIL_DOMAIN_NOT_ALLOWED" -> "该邮箱域名不被允许"
            "EMAIL_NOT_BOUND" -> "尚未绑定邮箱"
            "INVALID_EMAIL_CODE" -> "邮箱验证码错误或已过期"
            "EMAIL_REQUIRED" -> "请先填写邮箱"
            "CODE_TOO_FREQUENT" -> "验证码发送过于频繁"
            "EMAIL_SEND_FAILED" -> "验证码邮件发送失败"
            "EMAIL_NOT_CONFIGURED" -> "服务端未配置邮件服务"
            "FORWARD_INVALID" -> "转发内容无效"
            "MEDIA_FORBIDDEN" -> "该媒体不可访问"
            "ALREADY_CLAIMED" -> "你已领取过"
            "PACKET_EXHAUSTED" -> "红包已被领完"
            "PACKET_EXPIRED" -> "红包已过期"
            "ALREADY_CHECKED_IN" -> "今日已签到"
            "SCRATCH_EXHAUSTED" -> "今日刮刮乐次数已用完"
            "REPUTATION_TOO_LOW" -> "信誉分不足"
            "NOT_REVIEWER" -> "非审核员"
            "INVALID_CLIENT" -> "客户端校验失败"
            "INVALID_OLD_PASSWORD" -> "原密码错误"
            "UNAUTHORIZED" -> "登录状态已失效，请重新登录"
            "NOT_FRIEND" -> "对方不是你的好友"
            "NOT_MEMBER" -> "你不是该群成员"
            "PERMISSION_DENIED" -> "没有权限执行此操作"
            "CANNOT_CHAT_SELF" -> "不能和自己聊天"
            "ALREADY_FRIENDS" -> "你们已经是好友了"
            "REQUEST_NOT_FOUND" -> "好友申请不存在或已处理"
            "USER_NOT_FOUND" -> "用户不存在"
            "CHAT_NOT_FOUND" -> "会话不存在"
            "MEDIA_NOT_FOUND" -> "媒体不存在"
            "FILE_EXPIRED" -> "文件已过期（7 天）"
            "GROUP_MUTED" -> "群聊处于全员禁言"
            "USER_MUTED" -> "你已被禁言"
            "RED_PACKET_CANNOT_RECALL" -> "红包消息不可撤回"
            "IMAGE_TOO_LARGE" -> "图片超过 5 MiB"
            "INVALID_FILE_SIZE" -> "文件超过 50 MiB"
            "MESSAGE_TOO_LONG" -> "文字消息不能超过 16KB"
            "EMPTY_BODY" -> "消息内容为空"
            "CARD_INVALID" -> "名片格式不正确"
            "CACHE_REUSE_REQUIRED" -> "请复用本地缓存，避免重复拉取"
            "RATE_LIMITED" -> "请求过于频繁"
            "SERVER_NOT_CONFIGURED", "PROXY_ERROR", "UPSTREAM_UNREACHABLE" -> "网关服务暂时不可用"
            else -> "操作失败（$err）"
        }
    }
}

sealed interface RpcOutcome<out T> {
    data class Ok<T>(val value: T) : RpcOutcome<T>
    data class Err(val error: OcError) : RpcOutcome<Nothing>

    val isOk: Boolean get() = this is Ok
    fun valueOrNull(): T? = (this as? Ok)?.value
    fun errorOrNull(): OcError? = (this as? Err)?.error
}

inline fun <T> RpcOutcome<T>.onOk(block: (T) -> Unit): RpcOutcome<T> {
    if (this is RpcOutcome.Ok) block(value)
    return this
}
