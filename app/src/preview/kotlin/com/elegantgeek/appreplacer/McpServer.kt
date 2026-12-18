package com.elegantgeek.appreplacer

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * Preview-only MCP endpoint. It binds port 8765 **only on the loopback address**
 * (`127.0.0.1`), so the socket is unreachable from the mesh, LAN or any other
 * device; it falls back to a random loopback port when 8765 is taken. It
 * forwards POST /mcp JSON-RPC bodies to the EGLC MCP core through [McpBridge].
 *
 * Release builds do not contain this class; App reaches it by reflection only
 * when BuildConfig.PREVIEW is true. Every request must carry the per-process
 * random bearer token shown on the diagnostics card (loopback alone does not
 * isolate other apps on the same device).
 */
object McpServer {
    private const val PREFERRED_PORT = 8765
    private const val LOOPBACK = "127.0.0.1"
    private const val MAX_HEADERS = 16 * 1024
    private const val MAX_BODY = 1024 * 1024
    private const val LOG_DEDUPE_MS = 2000L

    @Volatile private var server: ServerSocket? = null
    @Volatile private var loop: Thread? = null
    @Volatile private var requests = 0
    @Volatile private var lastMethod = ""
    @Volatile private var token = ""
    private var lastLogMethod = ""
    private var lastLogAt = 0L
    private val logLock = Any()

    private fun loopbackAddress(): InetAddress = InetAddress.getByName(LOOPBACK)

    @JvmStatic
    @Synchronized
    fun start(ctx: Context) {
        if (server != null) return
        val socket = try {
            ServerSocket(PREFERRED_PORT, 8, loopbackAddress())
        } catch (fixed: Throwable) {
            try {
                ServerSocket(0, 8, loopbackAddress()).also {
                    Log.add("MCP: port $PREFERRED_PORT unavailable, using ${it.localPort}")
                }
            } catch (t: Throwable) {
                Log.add("MCP: start failed: ${t.message}")
                return
            }
        }
        server = socket
        if (token.isBlank()) token = newToken()
        val dir = File(ctx.filesDir, "eglc").absolutePath
        loop = Thread({
            try {
                while (true) {
                    val client = socket.accept()
                    try {
                        Log.add("MCP: client connected")
                        handle(client, dir)
                    } catch (t: Throwable) {
                        Log.add("MCP: request failed: ${t.message}")
                    }
                }
            } catch (t: Throwable) {
                if (!socket.isClosed) Log.add("MCP: server failed: ${t.message}")
            }
        }, "eglc-mcp").apply {
            isDaemon = true
            start()
        }
        Log.add("MCP: listening 127.0.0.1:${socket.localPort}")
    }

    /** 仅本机回环地址；MCP 端点不对 mesh / 局域网开放。 */
    @JvmStatic
    fun endpoint(): String = LOOPBACK

    /** 本进程随机访问令牌；预览诊断卡展示给用户复制，重启服务后轮换。 */
    @JvmStatic
    fun token(): String = token

    internal fun newToken(): String {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** 仅接受 `Authorization: Bearer <token>`，长度相同才做逐字节比较。 */
    internal fun isAuthorizedHeader(header: String?, expected: String): Boolean {
        if (header.isNullOrBlank() || expected.isBlank()) return false
        val prefix = "Bearer "
        if (!header.startsWith(prefix, ignoreCase = true)) return false
        val given = header.substring(prefix.length).trim()
        if (given.length != expected.length) return false
        var diff = 0
        for (i in given.indices) diff = diff or (given[i].code xor expected[i].code)
        return diff == 0
    }

    /** `running|port|requests|last_method`, readable through reflection. */
    @JvmStatic
    fun info(): String {
        val socket = server
        val running = socket != null && !socket.isClosed
        val port = if (running) socket?.localPort ?: 0 else 0
        return "${if (running) 1 else 0}|$port|$requests|$lastMethod"
    }

    /** Debug-only card title; keeping the literal here leaves release dex clean. */
    @JvmStatic
    fun title(): String = "MCP 连接"

    @JvmStatic
    @Synchronized
    fun stop() {
        val socket = server
        server = null
        loop = null
        token = ""
        requests = 0
        lastMethod = ""
        runCatching { socket?.close() }
        Log.add("MCP: stopped")
    }

    /** native 返回体解析结果；err 带 JSON-RPC 错误码与消息。 */
    internal sealed interface McpInspection {
        data class Ok(val body: String) : McpInspection
        data class Err(val code: Long, val message: String, val source: String) : McpInspection
    }

    /**
     * 解析 native 返回体：null / 非 JSON / 缺 code/message 时由 Kotlin 兜底成
     * 合规错误信封。纯函数，不触碰连接与 native 会话。
     */
    internal fun inspectNativeBody(body: String?): McpInspection {
        if (body.isNullOrBlank()) {
            return McpInspection.Err(-32603, "native returned empty body", "empty")
        }
        val obj = runCatching { JSONObject(body) }.getOrElse {
            return McpInspection.Err(-32603, "native returned non-JSON body", "parse")
        }
        val errObj = obj.optJSONObject("error")
        val isError = obj.optBoolean("isError", false)
        if (errObj != null) {
            val code = if (errObj.has("code")) errObj.optLong("code") else -32000L
            val message = errObj.optString("message").ifBlank { "native server error" }
            return McpInspection.Err(code, message, "native")
        }
        if (isError) {
            val code = obj.optLong("code", -32000L)
            val message = obj.optString("message").ifBlank { "native server error" }
            return McpInspection.Err(code, message, "native")
        }
        return McpInspection.Ok(body)
    }

    /** 装配合规 JSON-RPC 2.0 错误信封：回显请求 id，补 error{code,message}。 */
    internal fun errorEnvelope(id: Any?, code: Long, message: String): String {
        val obj = JSONObject()
        obj.put("jsonrpc", "2.0")
        obj.put("id", id ?: JSONObject.NULL)
        obj.put("error", JSONObject().put("code", code).put("message", message))
        return obj.toString()
    }

    private fun requestId(body: String): Any? = runCatching {
        JSONObject(body).opt("id")
    }.getOrNull()

    private fun handle(client: Socket, dir: String) {
        client.use { socket ->
            socket.soTimeout = 5000
            val input = BufferedInputStream(socket.getInputStream())

            val requestLine = readLine(input) ?: return
            var contentLength = 0
            var duplicateLength = false
            var authorization: String? = null
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    when {
                        name.equals("Content-Length", ignoreCase = true) -> {
                            if (contentLength != 0) duplicateLength = true
                            contentLength = value.toIntOrNull() ?: -1
                        }
                        name.equals("Authorization", ignoreCase = true) -> authorization = value
                    }
                }
            }

            if (duplicateLength) {
                respond(socket, 400, "Bad Request", null)
                return
            }
            if (contentLength < 0 || contentLength > MAX_BODY) {
                respond(socket, 413, "Payload Too Large", null)
                return
            }
            val body = readBody(input, contentLength).toString(StandardCharsets.UTF_8)

            val parts = requestLine.trim().split(Regex("\\s+"))
            val method = parts.getOrElse(0) { "" }
            val path = parts.getOrElse(1) { "" }.substringBefore('?')
            if (method != "POST" || path != "/mcp") {
                respond(socket, 404, "Not Found", null)
                return
            }
            if (!isAuthorizedHeader(authorization, token)) {
                respond(socket, 401, "Unauthorized", null)
                return
            }

            requests++
            val requestMethod = methodOf(body)
            val requestId = requestId(body)
            lastMethod = requestMethod
            val raw = runCatching {
                McpBridge.nativeMcpHandle(dir, body)
            }.getOrElse {
                Log.add("MCP: native failed: ${it.message}")
                null
            }
            when (val inspection = inspectNativeBody(raw)) {
                is McpInspection.Ok -> {
                    logRequest(requestMethod, true)
                    respond(socket, 200, "OK", inspection.body)
                }
                is McpInspection.Err -> {
                    logRequest(requestMethod, false, inspection.code, inspection.message)
                    respond(
                        socket, 200, "OK",
                        errorEnvelope(requestId, inspection.code, inspection.message)
                    )
                }
            }
        }
    }

    private fun methodOf(body: String): String = runCatching {
        JSONObject(body).optString("method").ifBlank { "unknown" }
    }.getOrDefault("unknown")

    private fun logRequest(method: String, ok: Boolean, code: Long? = null, message: String? = null) {
        synchronized(logLock) {
            val now = SystemClock.elapsedRealtime()
            if (method == lastLogMethod && now - lastLogAt < LOG_DEDUPE_MS) return
            lastLogMethod = method
            lastLogAt = now
        }
        val detail = if (!ok && code != null) {
            " code=$code message=${message ?: ""}"
        } else ""
        Log.add("MCP: $method ${if (ok) "ok" else "err"}$detail")
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (out.size() == 0) return null
                return String(out.toByteArray(), StandardCharsets.US_ASCII)
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val end = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, end, StandardCharsets.US_ASCII)
            }
            out.write(b)
            if (out.size() > MAX_HEADERS) return null
        }
    }

    private fun readBody(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(out, read, length - read)
            if (n < 0) break
            read += n
        }
        return if (read == length) out else out.copyOf(read)
    }

    private fun respond(socket: Socket, code: Int, reason: String, body: String?) {
        val payload = body?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
        val header = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            if (body != null) append("Content-Type: application/json\r\n")
            append("Content-Length: ${payload.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = socket.getOutputStream()
        out.write(header.toByteArray(StandardCharsets.US_ASCII))
        if (payload.isNotEmpty()) out.write(payload)
        out.flush()
    }
}
