package com.elegantgeek.eglc

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * Kotlin facade over the EGLC JNI surface (libeglc_ffi.so).
 *
 * Defaults follow the host app: app_id = context.packageName, dir = filesDir/eglc,
 * process = main, min level = info, retention = 7 days. Project names and
 * export host names are supplied by the caller, never hardcoded by the component.
 *
 * EGLC 0.10.0 additions:
 * - [nativeOpenV2] exposes queue capacity, total byte budget, app version,
 *   segment size and segment count on top of the legacy [nativeOpen].
 * - [nativeHealth], [nativeEnvironment], [nativeExportBundle] expose the
 *   support/health surface.
 * - [nativeStartSession] / [nativeEndSession] are thread-local: both calls for
 *   one session must run on the same Java thread, otherwise native returns an
 *   explicit `no active session on this thread` error (JSON).
 */
object EgLog {
    @Volatile private var loaded = false

    init {
        // 库缺失/ABI 不匹配时把错误吞在对象初始化里，避免 ExceptionInInitializerError
        // 传染整个类（后续任何引用都变 NoClassDefFoundError）；调用方按 isLoaded() 降级。
        loaded = runCatching { System.loadLibrary("eglc_ffi") }.isSuccess
    }

    @JvmStatic
    fun isLoaded(): Boolean = loaded

    @JvmStatic
    external fun nativeOpen(
        dir: String,
        appId: String,
        process: String,
        minLevel: String,
        maxAgeDays: Long,
    ): Long

    @JvmStatic
    external fun nativeOpenV2(
        dir: String,
        appId: String,
        process: String,
        minLevel: String,
        maxAgeDays: Long,
        queueCapacity: Long,
        maxTotalBytes: Long,
        appVersion: String,
        maxFileBytes: Long,
        maxFiles: Long,
    ): Long

    @JvmStatic
    external fun nativeLastError(): String?

    @JvmStatic
    external fun nativeEvent(
        handle: Long,
        action: String,
        phase: String,
        message: String,
        fieldsJson: String,
    ): String?

    @JvmStatic
    external fun nativeDiag(
        handle: Long,
        level: String,
        target: String,
        message: String,
        fieldsJson: String,
    ): String?

    @JvmStatic
    external fun nativeQuery(
        handle: Long,
        kind: String,
        minLevel: String,
        maxLevel: String,
        fromNs: Long,
        toNs: Long,
        actionPrefix: String,
        keyword: String,
        cursor: String,
        limit: Int,
        order: String,
    ): String?

    @JvmStatic
    external fun nativeExport(handle: Long, hostName: String): String?

    @JvmStatic
    external fun nativeQuerySession(
        handle: Long,
        session: String,
        limit: Int,
        order: String,
    ): String?

    @JvmStatic
    external fun nativeExportBundle(
        handle: Long,
        hostName: String,
        outDir: String,
        kind: String,
        minLevel: String,
        maxLevel: String,
        fromNs: Long,
        toNs: Long,
        actionPrefix: String,
        keyword: String,
        session: String,
        order: String,
    ): String?

    @JvmStatic
    external fun nativeHealth(handle: Long): String?

    @JvmStatic
    external fun nativeEnvironment(handle: Long): String?

    @JvmStatic
    external fun nativeStartSession(handle: Long, label: String): String?

    @JvmStatic
    external fun nativeEndSession(handle: Long): String?

    @JvmStatic
    external fun nativeStats(handle: Long): String?

    /** Forces the 32 KiB buffer out; call after a Fatal record before exit. */
    @JvmStatic
    external fun nativeFlush(handle: Long): String?

    @JvmStatic
    external fun nativeClear(handle: Long, beforeNs: Long): Long

    @JvmStatic
    external fun nativeClose(handle: Long)

    @JvmStatic
    external fun nativeVersion(): String?

    fun logDir(context: Context): File = File(context.filesDir, "eglc")

    fun open(
        context: Context,
        appId: String = context.packageName,
        process: String = "main",
        minLevel: String = "info",
        maxAgeDays: Long = 7L,
    ): Long = nativeOpen(logDir(context).absolutePath, appId, process, minLevel, maxAgeDays)

    /**
     * 0.10.0 open with the full config surface. Pass 0 to get sync writes
     * ([queueCapacity]), no total-byte budget ([maxTotalBytes]), an 8 MiB
     * segment ([maxFileBytes]) and 8 kept segments ([maxFiles]).
     */
    fun openV2(
        context: Context,
        appId: String = context.packageName,
        process: String = "main",
        minLevel: String = "info",
        maxAgeDays: Long = 7L,
        queueCapacity: Long = 0L,
        maxTotalBytes: Long = 0L,
        appVersion: String = "unknown",
        maxFileBytes: Long = 0L,
        maxFiles: Long = 0L,
    ): Long = nativeOpenV2(
        logDir(context).absolutePath,
        appId,
        process,
        minLevel,
        maxAgeDays,
        queueCapacity,
        maxTotalBytes,
        appVersion,
        maxFileBytes,
        maxFiles,
    )

    fun event(
        handle: Long,
        action: String,
        phase: String = "info",
        message: String,
        fieldsJson: String = "{}",
    ): String? = nativeEvent(handle, action, phase, message, fieldsJson)

    fun diag(
        handle: Long,
        level: String,
        target: String,
        message: String,
        fieldsJson: String = "{}",
    ): String? = nativeDiag(handle, level, target, message, fieldsJson)

    fun query(
        handle: Long,
        kind: String = "",
        minLevel: String = "",
        maxLevel: String = "",
        fromNs: Long = 0L,
        toNs: Long = 0L,
        actionPrefix: String = "",
        keyword: String = "",
        cursor: String = "",
        limit: Int = 20,
        order: String = "newest",
    ): String? = nativeQuery(
        handle, kind, minLevel, maxLevel, fromNs, toNs,
        actionPrefix, keyword, cursor, limit, order,
    )

    /** Page query restricted to an exact session id (thread-local sessions). */
    fun querySession(
        handle: Long,
        session: String,
        limit: Int = 50,
        order: String = "oldest",
    ): String? = nativeQuerySession(handle, session, limit, order)

    fun health(handle: Long): String? = nativeHealth(handle)

    /** Forces the writer buffer out; required after a Fatal record before exit. */
    fun flush(handle: Long): String? = nativeFlush(handle)

    fun environment(handle: Long): String? = nativeEnvironment(handle)

    /**
     * Creates `<dir>/support/<host>-support-<stamp>/` with logs.jsonl,
     * environment.txt and scope.txt. [outDir] empty means the default support
     * directory; [session] and [keyword] narrow the exported records.
     */
    fun exportBundle(
        handle: Long,
        hostName: String,
        outDir: String = "",
        kind: String = "",
        minLevel: String = "",
        maxLevel: String = "",
        fromNs: Long = 0L,
        toNs: Long = 0L,
        actionPrefix: String = "",
        keyword: String = "",
        session: String = "",
        order: String = "oldest",
    ): String? = nativeExportBundle(
        handle, hostName, outDir, kind, minLevel, maxLevel,
        fromNs, toNs, actionPrefix, keyword, session, order,
    )

    /** Returns `{"session":"s-...","label":"..."}`; call [endSession] on the same thread. */
    fun startSession(handle: Long, label: String = "session"): String? =
        nativeStartSession(handle, label)

    /** Ends the session started on this thread; cross-thread calls return an error JSON. */
    fun endSession(handle: Long): String? = nativeEndSession(handle)

    /** Convenience: returns the session id from [startSession]'s JSON, or null. */
    fun sessionId(startJson: String?): String? = try {
        startJson?.let { JSONObject(it).optString("session").takeIf { id -> id.isNotBlank() } }
    } catch (t: Throwable) {
        null
    }
}
