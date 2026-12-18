package com.appreplacer.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.widget.Toast
import java.util.concurrent.TimeUnit

/**
 * 所有“去处”的实际执行入口。规则命中、主动触发、桌面快捷方式都走这里，
 * 避免三处各写一套 launch，改一种目标要改三遍。
 */
object Actions {

    private fun isExported(ctx: Context, pkg: String, cls: String): Boolean = runCatching {
        ctx.packageManager.getActivityInfo(ComponentName(pkg, cls), 0).exported
    }.getOrDefault(false)

    /** 普通启动可解析，或设备有已授权的 Shizuku / Root 时，目标才允许保存。 */
    private fun canLaunchActivity(ctx: Context, pkg: String, cls: String): Boolean {
        if (!PrivilegeLaunch.validComponent(pkg, cls)) return false
        val info = runCatching {
            ctx.packageManager.getActivityInfo(ComponentName(pkg, cls), 0)
        }.getOrNull()
        if (info == null) {
            // QQ 空间这类页面可能来自动态加载 / 未在当前包 manifest 暴露，
            // 包管理器查不到不代表不能由普通或特权阶梯拉起。只要包存在、
            // 组件名合法，就放行保存，让实际启动结果说话。
            val pkgExists = runCatching {
                ctx.packageManager.getPackageInfo(pkg, 0)
            }.isSuccess
            Log.add("Activity target not visible in manifest: $pkg/$cls pkg=$pkgExists")
            return pkgExists
        }
        // 保存阶段只确认目标包存在、组件名合法；exported / enabled 不再一票否决。
        // 很多 QQ 内部页、动态加载页在 manifest 里并不对外开放，但普通启动或
        // Shizuku / Root 的 am start 仍可能成功。真正的结果交给三级启动链，
        // 避免“选得上、存不下”的不一致。
        val pkgExists = runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        if (!info.exported || !info.enabled) {
            Log.add(
                "Activity target not exported/enabled, will try three-tier: $pkg/$cls " +
                    "exported=${info.exported} enabled=${info.enabled}"
            )
        }
        return pkgExists
    }

    /** 目标值对应的包名；隐式链接 / 命令 / 小程序没有明确包名时返回空。 */
    fun targetPackage(kind: String, target: String): String = try {
        when (kind) {
            "app" -> target.trim()
            "activity" -> target.substringBefore("/").trim()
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
            "broadcast" -> target.substringAfter("|", "").trim()
            "shortcut" -> target.substringBefore("|").trim()
            else -> ""
        }
    } catch (_: Exception) {
        ""
    }

    /**
     * 保存前校验：只对“打开页面”的目标做能力判断，不执行任何动作。
     * Activity 走普通 / Shizuku / Root 三级链；其它目标仍解析组件或接收器。
     */
    fun canResolve(ctx: Context, kind: String, target: String): Boolean = try {
        val targetPkg = targetPackage(kind, target)
        when (kind) {
            "app" -> targetPkg.isNotBlank() && LaunchTargets.forPackage(ctx.packageManager, targetPkg) != null
            "activity" -> {
                val parts = target.split("/", limit = 2)
                if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) false
                else {
                    val cls = if (parts[1].startsWith(".")) parts[0] + parts[1] else parts[1]
                    canLaunchActivity(ctx, parts[0], cls)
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
            "wxmp" -> BuildConfig.PREVIEW && MiniPrograms.validationError(target) == null
            "alimp" -> MiniPrograms.validationError(target) == null
            "shortcut" -> ShortcutStore(ctx).find(target) != null
            else -> true
        }
    } catch (_: Exception) {
        false
    }

    /**
     * 一次启动的结果。比 Boolean 多一档「目标不存在」：
     * 快捷方式库里没有这条，和「库里有一条但拉不起来」不是同一件事，
     * 界面要分开提示，不能一律报「目标打不开」。
     */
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
            "wxmp" -> if (!BuildConfig.PREVIEW) {
                Log.add("wxmp target is preview-only, skipped")
                LaunchOutcome.SKIPPED
            } else {
                ok(launchWxmp(ctx, target))
            }
            "alimp" -> ok(launchAlipayMp(ctx, target))
            "shortcut" -> {
                val entry = ShortcutStore(ctx).find(target)
                when {
                    entry == null -> {
                        Log.add("Shortcut target missing: $target")
                        LaunchOutcome.NOT_FOUND
                    }
                    // 用户在识别页禁用过的快捷方式，自动替换和手动触发都不许拉起。
                    !entry.enabled -> {
                        Log.add("Shortcut disabled, skipped: $target")
                        LaunchOutcome.SKIPPED
                    }
                    else -> ok(ShortcutAccess.launch(ctx, entry))
                }
            }
            "activity" -> {
                val parts = target.split("/", limit = 2)
                if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) LaunchOutcome.FAILED
                else {
                    val cls = if (parts[1].startsWith(".")) parts[0] + parts[1] else parts[1]
                    ok(launchActivity(ctx, parts[0], cls))
                }
            }
            "broadcast" -> {
                // 旧广播规则兼容；正式版只读保留数据，不再执行隐式广播。
                if (!BuildConfig.PREVIEW) {
                    Log.add("broadcast target is preview-only, skipped")
                    LaunchOutcome.SKIPPED
                } else {
                    val parts = target.split("|", limit = 2)
                    if (parts[0].isBlank()) LaunchOutcome.FAILED
                    else {
                        val i = Intent(parts[0].trim())
                        if (parts.size == 2 && parts[1].isNotBlank()) i.setPackage(parts[1].trim())
                        ok(runCatching { ctx.sendBroadcast(i) }.isSuccess)
                    }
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
                // 显式组件才清旧任务；隐式 action / 深链可能落进浏览器或宿主任务，
                // 清掉会把用户整套标签页或聊天任务一起重置，保持不动。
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
            else -> {
                val i = if (targetPkg.isBlank()) null
                else LaunchTargets.forPackage(ctx.packageManager, targetPkg)
                if (i == null) LaunchOutcome.NOT_FOUND else ok(start(ctx, i))
            }
        }
    } catch (e: Exception) {
        Log.add("Launch failed: ${e.message}")
        LaunchOutcome.FAILED
    }

    /**
     * Shell 目标：su 同步执行并等退出码，超时算失败。
     * 失败必须回到调用方，界面据此报失败，不再先 return true 把结果丢给后台线程。
     */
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

    /**
     * Activity 目标的三级启动：普通 -> Shizuku -> Root。
     * 普通阶段不预先拒绝非导出页面，让 startActivity 真正失败后再降级，
     * 这样 exported / disabled / 权限变化都由系统给最终答案。
     */
    private fun launchActivity(ctx: Context, pkg: String, cls: String): Boolean {
        val intent = Intent().setComponent(ComponentName(pkg, cls))
        val normal = runCatching {
            ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        if (normal) {
            Log.add("Activity launch normal: $pkg/$cls")
            return true
        }
        Log.add("Activity normal failed, fallback: $pkg/$cls")
        return PrivilegeLaunch.launchActivity(ctx, pkg, cls)
    }

    private fun toast(ctx: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching { Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show() }
        }
    }

    /**
     * 微信：
     * - gh_ 原始 ID 走 Shizuku / Root 投递 `WXBizEntryActivity`，不经过
     *   OpenSDK provider 的包名 / 签名校验；
     * - URL Link（https://wxaurl.cn/...）交给系统浏览器走官方 H5 中转；
     * - URL Scheme（weixin://...）先指定微信，失败再退回系统解析。
     * 微信官方文档明确说明 Android 不适合把 URL Scheme 直接当普通网页打开。
     */
    private fun launchWxmp(ctx: Context, target: String): Boolean {
        if (target.isBlank()) return false
        val raw = MiniPrograms.rawWechatTarget(target)
        if (raw != null) {
            // 直接进微信内部的 AppBrandLaunchProxyUI，由它按 userName/appId/path
            // 组装 LaunchParcel，绕开 OpenSDK provider 的调用方包名/签名校验。
            // LaunchParcel 是 Parcelable，普通 am start 传不了，必须走 Shizuku
            // UserService 在 shell UID 进程里 startActivity。
            val app = ctx.applicationContext
            // 不再立刻 return true：等 worker 真正把 token/Shizuku 投递跑完（最多 2.5s），
            // 失败时返回 false，避免上层按成功武装会话锁导致“该跳没跳”。
            val done = java.util.concurrent.CountDownLatch(1)
            val accepted = java.util.concurrent.atomic.AtomicBoolean(false)
            Thread({
                try {
                    val appId = MiniPrograms.wechatAppId(target).orEmpty()
                    val path = raw.path?.removePrefix("/")?.trim().orEmpty()
                    Log.add("WX launch: ${raw.userName} appId=$appId path=$path")

                    // 首选微信自己给 OEM 桌面准备的 WX_SHORTCUT Intent：
                    // getWxaInfo 返回的 token 是 h.Ej(appId, uin)，可直接投给导出的
                    // WXShortcutEntryActivity，走本地 StartAppBrandUIFromOuterEvent。
                    val hit = WeChatWxaShortcut.find(app, raw.userName, appId)
                    if (hit != null && WeChatWxaShortcut.launch(app, hit)) {
                        Log.add("WX shortcut accepted: ${raw.userName}")
                        accepted.set(true)
                        return@Thread
                    }

                    // 没有本地使用记录 / 快捷方式 token 时，保留旧 Shizuku 代理作为兜底，
                    // 但未导出 AppBrandLaunchProxyUI 在 shell UID 下会被系统拒绝。
                    if (!ShizukuIntentLauncher.available(app)) {
                        Log.add("WX proxy unavailable: Shizuku/Root not ready")
                        toast(app, "微信里还没找到该小程序的快捷方式；先在微信打开一次，或授权 Shizuku")
                        return@Thread
                    }
                    Log.add("WX proxy fallback: ${raw.userName} appId=$appId path=$path")
                    if (ShizukuIntentLauncher.launchWx(app, raw.userName + "@app", appId, path)) {
                        Log.add("WX proxy accepted: ${raw.userName}")
                        accepted.set(true)
                    } else {
                        val reason = ShizukuIntentLauncher.failure()
                        Log.add("WX proxy failed: ${raw.userName} ($reason)")
                        toast(app, "微信小程序拉起失败：$reason")
                    }
                } finally {
                    done.countDown()
                }
            }, "wxmp-launch").start()
            return done.await(2500, TimeUnit.MILLISECONDS) && accepted.get()
        }
        val uri = Uri.parse(target)
        val intent = Intent(Intent.ACTION_VIEW, uri)
        if (target.startsWith("http://", true) || target.startsWith("https://", true)) {
            return start(ctx, intent)
        }
        return try {
            start(ctx, Intent(intent).setPackage(MiniPrograms.WECHAT_PACKAGE))
        } catch (e: Exception) {
            start(ctx, intent)
        }
    }

    private fun launchAlipayMp(ctx: Context, target: String): Boolean {
        if (target.isBlank()) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
        return try {
            start(ctx, Intent(intent).setPackage(MiniPrograms.ALIPAY_PACKAGE))
        } catch (e: Exception) {
            start(ctx, intent)
        }
    }

    private fun start(ctx: Context, i: Intent): Boolean {
        // “隐藏最近任务”只管替换应用自己的任务，不再给被替换应用加
        // EXCLUDE / CLEAR_TASK，避免清掉它的返回栈或标签页。
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        return true
    }
}
