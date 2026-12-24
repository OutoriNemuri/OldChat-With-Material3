package com.oldchat.material.core.rpc

import com.oldchat.material.core.net.RawResponse

/** RpcClient 之下的传输抽象：接收明文 RPC JSON，返回明文响应（状态码/重试信息保留）。 */
interface RpcTransport {
    suspend fun execute(jsonPayload: String, timeoutMs: Long): RawResponse
}
