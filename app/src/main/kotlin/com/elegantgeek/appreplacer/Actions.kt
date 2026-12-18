package com.elegantgeek.appreplacer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.concurrent.TimeUnit

/**
 * 所有“去处”的实际执行入口。规则命中、主动触发、桌面快捷方式都走这里，
 * 避免几处各写一套 launch。4.0.0 起目标类型只剩：应用 / 链接 / Intent / 快捷方式 / 命令。
 */
object Actions {

    private fun isExported(ctx: Context, pkg: String, cls: String): Boolean = runCatching {
        ctx.packageManager.getActivityInfo(ComponentName(pkg, cls), 0).exported
    }.getOrDefault(false)

    /** 目标值对应的包名；隐式链接 / 命令没有明确包名时返回空。 */
    fun targetPackage(kind: String, target: String): String = try {
        when (kind) {
            "app" -> target.trim()
            "intent" -> {
                val i = when {
                    target.startsWith("intent:", true) -> Intent.parseUri(target, Intent.URI_INTENT_SCHEME)
                    target.contains("/") -> {
                        val parts = target.split("/", limit = 2)
                        val cls = if (parts[1].startsWith(".")) parts[0] + parts[1] else parts[1]
                        Intent().setComponent(ComponentName(parts[0], cls))
                    }
                    else -> Intent(target)
                }
                i.component?.packageName.orEmpty()
            }
            "shortcut" -> target.substringBefore("|").trim()
            else -> ""
        }
    } catch (_: Exception) {
        ""
    }

    /** 保存前校验：不执行任何动作。 */
    fun canResolve(ctx: Context, kind: String, target: String): Boolean = try {
        val targetPkg = targetPackage(kind, target)
        when (kind) {
            "app" -> targetPkg.isNotBlank() && LaunchTargets.forPackage(ctx.packageManager, targetPkg) != null
            "intent" -> {
                val i = when {
                    target.startsWith("intent:", true) -> Intent.parseUri(target, Intent.URI_INTENT_SCHEME)
                    target.contains("/") -> {
                        val parts = target.split("/", limit = 2)
                        val cls = if (parts[1].startsWith(".")) parts[0] + parts[1] else parts[1]
                        Intent().setComponent(ComponentName(parts[0], cls))
                    }
                    else -> Intent(target)
                }
                if (i.component != null) {
                    val c = i.component!!
                    isExported(ctx, c.packageName, c.className) &&
                        ctx.packageManager.resolveActivity(i, 0) != null
                } else {
                    ctx.packageManager.queryIntentActivities(i, 0).isNotEmpty()
                }
            }
            "url" -> {
                val raw = if (target.contains("://")) target else "https://$target"
                ctx.packageManager.queryIntentActivities(
                    Intent(Intent.ACTION_VIEW, Uri.parse(raw)), 0
                ).isNotEmpty()
            }
            "shortcut" -> ShortcutStore(ctx).find(target) != null
            "cmd" -> true
            else -> false
        }
    } catch (_: Exception) {
        false
    }

    enum class LaunchOutcome { OK, NOT_FOUND, FAILED, SKIPPED }

    private fun ok(success: Boolean): LaunchOutcome =
        if (success) LaunchOutcome.OK else LaunchOutcome.FAILED

    fun launch(ctx: Context, kind: String, target: String): Boolean =
        launchOutcome(ctx, kind, target) == LaunchOutcome.OK

    fun launchOutcome(ctx: Context, kind: String, target: String): LaunchOutcome = try {
        val targetPkg = targetPackage(kind, target)
        when (kind) {
            "url" -> {
                val raw = if (target.contains("://")) target else "https://$target"
                ok(start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(raw))))
            }
            "shortcut" -> {
                val entry = ShortcutStore(ctx).find(target)
                when {
                    entry == null -> {
                        Log.add("Shortcut target missing: $target")
                        LaunchOutcome.NOT_FOUND
                    }
                    !entry.enabled -> {
                        Log.add("Shortcut disabled, skipped: $target")
                        LaunchOutcome.SKIPPED
                    }
                    else -> ok(ShortcutAccess.launch(ctx, entry))
                }
            }
            "intent" -> {
                val i = when {
                    target.startsWith("intent:", true) -> Intent.parseUri(target, Intent.URI_INTENT_SCHEME)
                    target.contains("/") -> {
                        val parts = target.split("/", limit = 2)
                        val cls = if (parts[1].startsWith(".")) parts[0] + parts[1] else parts[1]
                        Intent().setComponent(ComponentName(parts[0], cls))
                    }
                    else -> Intent(target)
                }
                val c = i.component
                if (c != null && !isExported(ctx, c.packageName, c.className)) {
                    Log.add("Launch skipped: component not exported ${c.packageName}/${c.className}")
                    LaunchOutcome.FAILED
                } else {
                    ok(start(ctx, i))
                }
            }
            "cmd" -> when {
                target.isBlank() -> LaunchOutcome.FAILED
                !BuildConfig.PREVIEW -> {
                    Log.add("cmd target is preview-only, skipped")
                    LaunchOutcome.SKIPPED
                }
                else -> ok(runShell(target))
            }
            "app" -> {
                val i = if (targetPkg.isBlank()) null
                else LaunchTargets.forPackage(ctx.packageManager, targetPkg)
                if (i == null) LaunchOutcome.NOT_FOUND else ok(start(ctx, i))
            }
            else -> LaunchOutcome.FAILED
        }
    } catch (e: Exception) {
        Log.add("Launch failed: ${e.message}")
        LaunchOutcome.FAILED
    }

    /** Shell 目标：su 同步执行并等退出码，超时算失败。 */
    private fun runShell(command: String): Boolean {
        val timeoutMs = 1_500L
        var process: Process? = null
        return try {
            process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                Log.add("Command timeout ${timeoutMs}ms: $command")
                false
            } else {
                val code = process.exitValue()
                val output = runCatching {
                    process.inputStream.bufferedReader().use { it.readText() }
                }.getOrDefault("").trim().take(200)
                Log.add(
                    "Command exit code $code: $command" +
                        if (output.isEmpty()) "" else " | $output"
                )
                code == 0
            }
        } catch (e: Exception) {
            Log.add("Command failed: ${e.message}")
            false
        } finally {
            runCatching { process?.destroy() }
        }
    }

    private fun start(ctx: Context, i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        return true
    }
}
