package com.elegantgeek.appreplacer

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.util.concurrent.TimeUnit

/**
 * Activity 目标的启动阶梯：普通 startActivity -> Shizuku -> Root。
 *
 * 普通启动能打开导出 Activity；非导出页面才需要特权。保存校验也按这条
 * 阶梯判断：普通可启动，或当前设备确实有已授权的 Shizuku / Root。
 */
object PrivilegeLaunch {
    private val packageName = Regex("^[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)*$")
    private val className = Regex("^[A-Za-z_$][A-Za-z0-9_$]*(?:\\.?[A-Za-z0-9_$]+)*$")

    fun shizukuReady(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun rootReady(ctx: Context): Boolean = RootCheck.granted(ctx)

    /** 保存前判断：除了普通启动，是否还有可用的特权启动阶梯。 */
    fun available(ctx: Context): Boolean = shizukuReady() || rootReady(ctx)

    data class ShellResult(val source: String, val output: String)

    /**
     * 诊断探针用的只读 shell。先 Shizuku，再 Root；命令固定由调用方传入，
     * 不接受用户输入拼命令。只用于 `dumpsys` 这类读取，不参与目标启动。
     */
    fun shell(ctx: Context, command: String, timeoutMs: Long = 1_500L): ShellResult? {
        if (command.isBlank()) return null
        if (shizukuReady()) {
            val out = shizukuShell(command, timeoutMs)
            if (!out.isNullOrBlank()) return ShellResult("shizuku", out)
        }
        if (rootReady(ctx)) {
            val out = rootShell(command, timeoutMs)
            if (!out.isNullOrBlank()) return ShellResult("root", out)
        }
        return null
    }

    fun validComponent(pkg: String, cls: String): Boolean =
        packageName.matches(pkg) && className.matches(cls)

    /**
     * 普通启动已经失败时调用。先用 Shizuku，再用 Root；两条都没有就返回 false。
     * 每次只等 am start 退出最多 1.2 秒；成功才返回 true，失败继续降级。
     */
    fun launchActivity(ctx: Context, pkg: String, cls: String): Boolean =
        launchActivityData(ctx, pkg, cls, null, null, emptyMap())

    /**
     * 带 action / data URI / extras 的显式 Activity 启动。非导出 Activity 只能走
     * Shizuku 或 Root 的 shell `am start`；普通 startActivity 的 exported 校验会拒绝。
     *
     * extras 只接受 String / Int / Long / Boolean，命令参数由这里的固定 key 和
     * shell quote 生成，不接受调用方拼进来的裸命令。
     */
    fun launchActivityData(
        ctx: Context,
        pkg: String,
        cls: String,
        action: String?,
        data: String?,
        extras: Map<String, Any>
    ): Boolean {
        if (!validComponent(pkg, cls)) {
            Log.add("Privileged activity skipped: invalid component")
            return false
        }
        if (shizukuReady() && startWithShizuku(ctx, pkg, cls, action, data, extras)) return true
        if (rootReady(ctx) && startWithRoot(ctx, pkg, cls, action, data, extras)) return true
        Log.add("Privileged activity unavailable: $pkg/$cls")
        return false
    }

    /** 生成 `am start` 命令；data 中的 &、引号等由 shQuote 处理，避免拼命令注入。 */
    fun buildAmStartCommand(
        pkg: String,
        cls: String,
        action: String? = null,
        data: String? = null,
        extras: Map<String, Any> = emptyMap()
    ): String {
        val args = mutableListOf("am", "start", "-f", "0x10000000", "-n", shQuote("$pkg/$cls"))
        if (!action.isNullOrBlank()) {
            args += listOf("-a", shQuote(action))
        }
        if (data != null) {
            args += listOf("-d", shQuote(data))
        }
        for ((key, value) in extras) {
            when (value) {
                is String -> args += listOf("--es", shQuote(key), shQuote(value))
                is Int -> args += listOf("--ei", shQuote(key), value.toString())
                is Long -> args += listOf("--el", shQuote(key), value.toString())
                is Boolean -> args += listOf("--ez", shQuote(key), value.toString())
            }
        }
        return args.joinToString(" ")
    }

    private fun shQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private fun shizukuShell(command: String, timeoutMs: Long): String? {
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val p = method.invoke(null, arrayOf("sh", "-c", command), null, null) as? Process
                ?: return null
            readShellOutput(p, timeoutMs)
        } catch (_: Throwable) {
            null
        }
    }

    private fun rootShell(command: String, timeoutMs: Long): String? {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            readShellOutput(p, timeoutMs)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readShellOutput(p: Process, timeoutMs: Long): String? {
        val finished = try {
            if (p is ShizukuRemoteProcess) {
                p.waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                val waiter = Thread { runCatching { p.waitFor() } }
                waiter.start()
                waiter.join(timeoutMs)
                !waiter.isAlive
            }
        } catch (_: Throwable) {
            false
        }
        if (!finished) {
            runCatching { p.destroy() }
            return null
        }
        val out = runCatching { p.inputStream.bufferedReader().readText().trim() }.getOrDefault("")
        val err = runCatching { p.errorStream.bufferedReader().readText().trim() }.getOrDefault("")
        return listOf(out, err).filter { it.isNotBlank() }.joinToString("\n").ifBlank { null }
    }

    private fun startWithShizuku(
        ctx: Context,
        pkg: String,
        cls: String,
        action: String? = null,
        data: String? = null,
        extras: Map<String, Any> = emptyMap()
    ): Boolean {
        return try {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        val command = buildAmStartCommand(pkg, cls, action, data, extras)
        val cmd = arrayOf("sh", "-c", command)
        val p = method.invoke(null, cmd, null, null) as? Process ?: return false
        val result = runPrivileged(p, 1200L)
        Log.add("Activity launch via Shizuku: $pkg/$cls -> ${if (result) "ok" else "failed"}")
        return result
    } catch (e: Exception) {
        Log.add("Shizuku activity launch failed: ${e.javaClass.simpleName}")
        false
        }
    }

    /**
     * 等 am start 真正退出后再判断，避免“进程刚起来就记 Hit”。
     * am start 的 Error / Exception 可能仍是 0 退出码，所以同时看输出。
     */
    private fun runPrivileged(p: Process, timeoutMs: Long): Boolean {
        val finished = try {
            if (p is ShizukuRemoteProcess) {
                p.waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                val waiter = Thread { runCatching { p.waitFor() } }
                waiter.start()
                waiter.join(timeoutMs)
                !waiter.isAlive
            }
        } catch (e: Exception) {
            Log.add("Privileged activity wait error: ${e.javaClass.simpleName}")
            false
        }
        if (!finished) {
            runCatching { p.destroy() }
            Log.add("Privileged activity timeout")
            return false
        }
        val exit = runCatching { p.exitValue() }.getOrDefault(-1)
        val out = runCatching {
            p.inputStream.bufferedReader().readText().trim()
        }.getOrDefault("")
        val err = runCatching {
            p.errorStream.bufferedReader().readText().trim()
        }.getOrDefault("")
        val text = "$out\n$err".trim()
        Log.add("Privileged activity exit $exit${if (text.isBlank()) "" else ": ${text.take(160)}"}")
        if (exit != 0) return false
        val lower = text.lowercase()
        return !(lower.contains("error:") || lower.contains("error type") ||
            lower.contains("exception") || lower.contains("does not exist") ||
            lower.contains("permission denial") || lower.contains("permission denied") ||
            lower.contains("unable to") || lower.contains("not found"))
    }

    private fun startWithRoot(
        ctx: Context,
        pkg: String,
        cls: String,
        action: String? = null,
        data: String? = null,
        extras: Map<String, Any> = emptyMap()
    ): Boolean {
        return try {
        val command = buildAmStartCommand(pkg, cls, action, data, extras)
        val p = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
        val result = runPrivileged(p, 1200L)
        Log.add("Activity launch via Root: $pkg/$cls -> ${if (result) "ok" else "failed"}")
        return result
    } catch (e: Exception) {
        Log.add("Root activity launch failed: ${e.javaClass.simpleName}")
        false
        }
    }
}
