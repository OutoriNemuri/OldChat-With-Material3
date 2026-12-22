package com.oldchat.material.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * 全局 JSON 配置（wire 层专用）。
 * 服务端字段是 omitempty：缺省 / null 一律按默认值归一化（见 probe-report §3.3）。
 */
@OptIn(ExperimentalSerializationApi::class)
val AppJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    isLenient = true
    encodeDefaults = false
}

const val GATEWAY_BASE = "https://oc.mcl0.cn"
const val RPC_PATH = "/open/api/rpc"
const val BOOTSTRAP_PATH = "/bootstrap.json"
const val MAX_BODY_BYTES = 16 * 1024          // 正文 UTF-8 字节硬上限（实测）
const val MAX_BATCH_CALLS = 16
const val MAX_MEDIA_ITEMS = 20
const val UPLOAD_CHUNK_BYTES = 512 * 1024     // 网关 4 MiB 请求体上限内的安全分片
const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
const val MAX_FILE_BYTES = 50 * 1024 * 1024