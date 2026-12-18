package com.elegantgeek.appreplacer

/**
 * Preview-only JNI bridge to the EGLC MCP core. The native symbol exists only
 * in the preview jniLibs build (`--features mcp`).
 */
object McpBridge {
    @JvmStatic
    external fun nativeMcpHandle(dir: String, request: String): String?
}
