package com.elegantgeek.appreplacer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** 更新检查失败分类；日志与手动提示按分类区分，不再统一记 IOException。 */
enum class UpdateFailureKind {
    /** 网络不可达 / 连接拒绝 / 读写超时。 */
    NETWORK,

    /** HTTP 状态码非 2xx。 */
    HTTP,

    /** 响应为空、JSON 解析失败或必填字段缺失。 */
    PARSE,

    /** 其余未归类异常。 */
    UNKNOWN;

    internal companion object {
        internal fun classify(e: Throwable): UpdateFailureKind = when (e) {
            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is PortUnreachableException,
            is SocketTimeoutException,
            is SocketException -> NETWORK
            is org.json.JSONException -> PARSE
            else -> when {
                e.message?.startsWith("更新服务 HTTP") == true -> HTTP
                e.message?.startsWith("更新信息缺少") == true ||
                    e.message?.startsWith("下载接口缺少") == true ||
                    e.message?.startsWith("下载线路") == true ||
                    e.message?.startsWith("下载直链") == true ||
                    e.message?.startsWith("更新服务返回为空") == true -> PARSE
                else -> UNKNOWN
            }
        }
    }
}

/** 发布通道：按当前安装包名判定，与 release / preview 两个 buildType 对应。 */
enum class ReleaseChannel { RELEASE, PREVIEW }

internal fun channelOf(packageName: String): ReleaseChannel =
    if (packageName.endsWith(".preview", ignoreCase = true)) ReleaseChannel.PREVIEW
    else ReleaseChannel.RELEASE

/** 更新检查来源：GitHub Releases 官方渠道（默认），保留的 123pan 分享兜底渠道。 */
enum class UpdateSource { GITHUB, SHARE }

/**
 * 内置更新源：只读版本目录，不保存账号、不依赖 WebView。
 *
 * 分享结构兼容两种：
 *   AppReplacer / versions / <版本号> / elegantgeek-appreplacer-<版本号>.apk
 *   My project / AppReplacer / versions / <版本号> / ...
 *
 * 检查时逐层列目录，取最高的语义版本；小于等于当前版本就不打扰。
 * 下载使用更新服务返回的临时直链，原生流式下载到 filesDir/updates，
 * 校验包名、版本名和签名后再交给系统安装器。
 */
/** 123 云盘分享链接解析结果；只接受 https 的 123pan.cn 分享页。 */
internal data class ShareLink(
    val shareKey: String,
    val password: String,
    val referer: String
)

/**
 * 解析并校验 123 分享链接：必须为 https 且主机是 123pan.cn / *.123pan.cn，
 * 路径形如 `/123pan/<shareKey>`（兼容 `/<shareKey>`），查询参数 `pwd` 为提取码。
 * 非法链接返回 null，调用方不得把任意 URL 当分享源请求。
 */
internal fun parseShareLink(url: String): ShareLink? {
    val clean = url.trim()
    if (clean.isEmpty()) return null
    val u = runCatching { URL(clean) }.getOrNull() ?: return null
    if (!u.protocol.equals("https", ignoreCase = true)) return null
    val host = u.host.lowercase()
    if (host != "123pan.cn" && !host.endsWith(".123pan.cn")) return null
    val path = u.path.orEmpty()
    val withPrefix = Regex("^/123pan/([A-Za-z0-9_-]{4,})/?$").matchEntire(path)
    val bare = Regex("^/([A-Za-z0-9_-]{4,})/?$").matchEntire(path)
        ?.takeIf { !it.groupValues[1].equals("123pan", ignoreCase = true) }
    val m = withPrefix ?: bare ?: return null
    val key = m.groupValues[1]
    val query = u.query.orEmpty().split("&").mapNotNull { part ->
        val i = part.indexOf('=')
        if (i <= 0) null else URLDecoder.decode(part.substring(0, i), "UTF-8") to
            URLDecoder.decode(part.substring(i + 1), "UTF-8")
    }.toMap()
    val pwd = query["pwd"] ?: query["SharePwd"] ?: query["sharePwd"] ?: ""
    val referer = "https://${u.host}$path" + if (pwd.isNotEmpty()) "?pwd=$pwd" else ""
    return ShareLink(shareKey = key, password = pwd, referer = referer)
}

object Update {
    const val SHARE_URL = "https://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh?pwd=geek"
    private const val SHARE_HOST = "https://1817773289.share.123pan.cn"
    private val SHARE_LINK: ShareLink =
        parseShareLink(SHARE_URL) ?: error("内置 123 分享链接无效")
    private const val API_ROOT = "$SHARE_HOST/api"
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val DOWNLOAD_DIR = "updates"
    private const val GITHUB_RELEASES_URL =
        "https://api.github.com/repos/ElegantGeek/AppReplacer/releases?per_page=100"
    private const val GITHUB_API_VERSION = "2022-11-28"

    /** 启动时检查更新是产品默认，固定开启，不开放关闭。 */
    const val AUTO_ON_LAUNCH = true

    /** 失败后 10 分钟内跳过启动检查；成功后 24 小时内跳过启动检查。手动检查始终放行。 */
    internal const val FAILURE_COOLDOWN_MS = 10 * 60_000L
    internal const val SUCCESS_COOLDOWN_MS = 24 * 60 * 60_000L

    private const val PREFS_NAME = "appreplacer_update"
    private const val KEY_LAST_SUCCESS_AT = "lastSuccessAt"
    private const val KEY_LAST_FAILURE_AT = "lastFailureAt"
    private const val KEY_FAILURE_KIND = "lastFailureKind"
    private const val KEY_SOURCE = "updateSource"

    /**
     * 启动检查是否应发起：成功冷却期内跳过，失败冷却期内跳过；其余放行。
     * 纯函数，时钟由调用方注入，便于单测。
     */
    internal fun shouldCheckOnLaunch(
        now: Long,
        lastSuccessAt: Long,
        lastFailureAt: Long,
        failureCooldownMs: Long = FAILURE_COOLDOWN_MS,
        successCooldownMs: Long = SUCCESS_COOLDOWN_MS
    ): Boolean {
        if (lastSuccessAt > 0 && now - lastSuccessAt < successCooldownMs) return false
        if (lastFailureAt > 0 && now - lastFailureAt < failureCooldownMs) return false
        return true
    }

    data class RemoteRelease(
        val versionName: String,
        val folderId: Long,
        val apkFileId: Long,
        val apkName: String,
        val apkSize: Long,
        val apkEtag: String,
        val s3KeyFlag: String,
        val sumsFileId: Long = 0L,
        val sumsName: String = "",
        val sumsSize: Long = 0L,
        val sumsEtag: String = "",
        val sumsS3KeyFlag: String = "",
        /** GitHub 源直链；为空表示走 123pan 分享解析。 */
        val apkUrl: String = "",
        val sumsUrl: String = ""
    )

    data class CheckResult(
        val currentVersion: String,
        val latestVersion: String?,
        val release: RemoteRelease?,
        val message: String,
        val failureKind: UpdateFailureKind? = null,
        val failureDetail: String? = null
    )

    internal data class Entry(
        val fileId: Long,
        val name: String,
        val isFolder: Boolean,
        val size: Long,
        val etag: String,
        val s3KeyFlag: String
    )

    private val main = Handler(Looper.getMainLooper())
    private val checking = AtomicBoolean(false)

    fun hasSource(): Boolean = true

    fun currentVersion(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    /** 手动检查；回调在主线程。手动路径始终放行冷却，失败分类原因进回调提示。 */
    fun checkNow(ctx: Context, onDone: (CheckResult) -> Unit) {
        val current = currentVersion(ctx)
        if (!checking.compareAndSet(false, true)) {
            onDone(CheckResult(current, null, null, "正在检查更新…"))
            return
        }
        Thread {
            val result = try {
                val release = findLatestRelease(current, channelOf(ctx.packageName), getSource(ctx))
                saveSuccess(ctx)
                if (release == null) {
                    CheckResult(current, null, null, "已是最新版本")
                } else {
                    CheckResult(current, release.versionName, release, "发现新版本 ${release.versionName}")
                }
            } catch (e: Exception) {
                val kind = UpdateFailureKind.classify(e)
                val detail = e.message ?: e.javaClass.simpleName
                saveFailure(ctx, kind)
                CheckResult(
                    current, null, null,
                    "检查失败：${kind.label()}（$detail）",
                    failureKind = kind,
                    failureDetail = detail
                )
            }
            checking.set(false)
            main.post { onDone(result) }
        }.start()
    }

    /** 启动检查：冷却期内直接跳过；只有发现更高版本才回调，失败只写一条分类日志。 */
    fun checkOnLaunch(ctx: Context, onUpdate: (RemoteRelease) -> Unit) {
        if (!AUTO_ON_LAUNCH) return
        // Robolectric 没有真实网络会话，避免测试启动时挂后台请求。
        if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) return
        val stamps = readStamps(ctx)
        if (!shouldCheckOnLaunch(System.currentTimeMillis(), stamps.first, stamps.second)) return
        checkNow(ctx) { result ->
            result.release?.let(onUpdate)
            if (result.release == null && result.failureKind != null) {
                Log.add(
                    "Update check failed: ${result.failureKind!!.label()} " +
                        "(${result.failureDetail ?: "unknown"})"
                )
            }
        }
    }

    /** 读取持久化的更新源；缺省为 GITHUB。 */
    internal fun getSource(ctx: Context): UpdateSource = runCatching {
        UpdateSource.valueOf(
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SOURCE, UpdateSource.GITHUB.name) ?: ""
        )
    }.getOrDefault(UpdateSource.GITHUB)

    /**
     * 切换更新源；只写来源标记，不清空成功/失败冷却与失败分类等规则标记数据。
     */
    internal fun setSource(ctx: Context, source: UpdateSource) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SOURCE, source.name)
            .apply()
    }

    private fun readStamps(ctx: Context): Triple<Long, Long, UpdateFailureKind?> {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val kind = runCatching {
            UpdateFailureKind.valueOf(prefs.getString(KEY_FAILURE_KIND, "") ?: "")
        }.getOrNull()
        return Triple(
            prefs.getLong(KEY_LAST_SUCCESS_AT, 0L),
            prefs.getLong(KEY_LAST_FAILURE_AT, 0L),
            kind
        )
    }

    private fun saveSuccess(ctx: Context) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_SUCCESS_AT, System.currentTimeMillis())
            .remove(KEY_LAST_FAILURE_AT)
            .remove(KEY_FAILURE_KIND)
            .apply()
    }

    private fun saveFailure(ctx: Context, kind: UpdateFailureKind) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_FAILURE_AT, System.currentTimeMillis())
            .putString(KEY_FAILURE_KIND, kind.name)
            .apply()
    }

    private fun UpdateFailureKind.label(): String = when (this) {
        UpdateFailureKind.NETWORK -> "network"
        UpdateFailureKind.HTTP -> "http"
        UpdateFailureKind.PARSE -> "parse"
        UpdateFailureKind.UNKNOWN -> "unknown"
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> "大小未知"
        bytes < 1024 -> "${bytes} B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
    }

    /**
     * 下载并校验更新包。回调全部在主线程。
     * 已存在且校验通过的文件会直接复用，方便用户去开启“安装未知应用”后回来再点。
     */
    fun download(
        ctx: Context,
        release: RemoteRelease,
        onProgress: (Int) -> Unit,
        onDone: (File?, String?) -> Unit
    ) {
        Thread {
            try {
                val dir = downloadDir(ctx)
                val file = File(dir, downloadFileName(release))
                if (file.exists()) {
                    val existingError = verifyApk(ctx, file, release)
                    if (existingError == null) {
                        main.post { onDone(file, null) }
                        return@Thread
                    }
                    file.delete()
                }

                val directUrl = resolveDownloadUrl(release)
                Log.add("Update download URL resolved: ${release.versionName}")
                val apkWhitelist: (String) -> Boolean =
                    if (release.apkUrl.isNotBlank()) ::isAllowedGitHubUpdateUrl else ::isAllowedUpdateUrl
                val conn = openValidatedConnection(directUrl, "GET", 15000, 30000, apkWhitelist) {
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "AppReplacer/${currentVersion(ctx)}")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IOException("下载服务 HTTP $code")
                    val total = conn.contentLengthLong
                    var copiedTotal = 0L
                    val input = conn.inputStream
                    input.use { source ->
                        file.outputStream().use { target ->
                            val buffer = ByteArray(16 * 1024)
                            var lastPercent = -1
                            while (true) {
                                val n = source.read(buffer)
                                if (n < 0) break
                                target.write(buffer, 0, n)
                                copiedTotal += n
                                if (total > 0) {
                                    val percent = (copiedTotal * 100 / total).toInt().coerceIn(0, 100)
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        main.post { onProgress(percent) }
                                    }
                                }
                            }
                        }
                    }
                    if (total > 0 && copiedTotal != total) {
                        throw IOException("安装包下载不完整：$copiedTotal/$total")
                    }
                    if (release.apkSize > 0 && file.length() != release.apkSize) {
                        throw IOException("安装包字节数不符：${file.length()}/${release.apkSize}")
                    }
                } finally {
                    conn.disconnect()
                }

                // 用同一版本目录 / Release 资产里的 SHA256SUMS-<version>.txt 校验整包哈希；
                // 两类来源缺少校验单都直接拒绝，包名 / 版本 / 签名校验另走 verifyApk。
                val expectedSha = fetchExpectedSha256(ctx, release)
                val actualSha = sha256Hex(file)
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    file.delete()
                    main.post { onDone(null, "安装包哈希不一致，已拒绝安装") }
                    return@Thread
                }

                val verifyError = verifyApk(ctx, file, release)
                if (verifyError != null) {
                    file.delete()
                    main.post { onDone(null, verifyError) }
                } else {
                    main.post { onDone(file, null) }
                }
            } catch (e: Exception) {
                Log.add("Update download failed: ${e.javaClass.simpleName}")
                // 删除中断留下的残包，避免下次复用前留下半截文件。
                runCatching { File(downloadDir(ctx), downloadFileName(release)).delete() }
                main.post { onDone(null, "下载失败，请稍后重试") }
            }
        }.start()
    }

    /**
     * 调起系统安装器。返回 null 表示已打开安装器，否则返回给用户的提示。
     * 已下载的文件放在 filesDir/updates，由 UpdateFileProvider 授权给安装器读取。
     */
    fun install(ctx: Context, file: File): String? {
        if (!file.exists()) return "安装包不存在，请重新下载"
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return "请先允许“安装未知应用”，返回后再点下载并安装"
        }
        val uri = Uri.parse("content://${ctx.packageName}.updates/${Uri.encode(file.name)}")
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                clipData = ClipData.newRawUri("update-apk", uri)
            }
            ctx.startActivity(intent)
            null
        } catch (e: Exception) {
            "没有可用的系统安装器：${e.message}"
        }
    }

    internal fun downloadDir(ctx: Context): File =
        File(ctx.filesDir, DOWNLOAD_DIR).apply { mkdirs() }

    internal fun downloadFileName(release: RemoteRelease): String =
        "update-${safeName(release.versionName)}.apk"

    internal fun versionNamesFrom(json: String): List<String> {
        val obj = JSONObject(json)
        val list = obj.optJSONObject("data")?.optJSONArray("InfoList") ?: return emptyList()
        val names = mutableListOf<String>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optInt("Type", 0) != 1) continue
            val name = item.optString("FileName", "")
            if (name.isNotBlank() && versionParts(name).isNotEmpty()) names.add(name)
        }
        return names
    }

    internal fun latestVersionName(names: List<String>): String? {
        var latest: String? = null
        for (name in names) {
            if (versionParts(name).isEmpty()) continue
            if (latest == null || compareVersion(name, latest) > 0) latest = name
        }
        return latest
    }

    /** 按当前通道筛候选：release 只认纯 x.y.z，preview 只认 -preview 目录。 */
    internal fun latestVersionName(names: List<String>, channel: ReleaseChannel): String? {
        var latest: String? = null
        for (name in candidatesFor(names, channel)) {
            if (versionParts(name).isEmpty()) continue
            if (latest == null || compareVersion(name, latest) > 0) latest = name
        }
        return latest
    }

    /** 目录名是否为预览版本（含 -preview 后缀）。 */
    internal fun isPreviewFolder(name: String): Boolean =
        name.contains("-preview", ignoreCase = true)

    /** 纯正式版本目录：不含任何预发布后缀（-preview / -rc 等），且可解析语义版本。 */
    internal fun isReleaseFolder(name: String): Boolean {
        if (name.contains('-')) return false
        return versionParts(name).isNotEmpty()
    }

    internal fun candidatesFor(names: List<String>, channel: ReleaseChannel): List<String> =
        names.filter {
            when (channel) {
                ReleaseChannel.RELEASE -> isReleaseFolder(it)
                ReleaseChannel.PREVIEW -> isPreviewFolder(it)
            }
        }

    internal data class ParsedVersion(val core: List<Int>, val pre: List<String>)

    /** 解析 x.y.z 与可选 -preview.N / -rcN 预发布后缀；解析失败返回 null。 */
    internal fun parseVersion(version: String): ParsedVersion? {
        val text = version.trim().removePrefix("v")
        if (text.isEmpty()) return null
        val main = text.substringBefore('-')
        val prePart = text.substringAfter('-', "")
        val core = main.split('.').map { it.toIntOrNull() ?: return null }
        if (core.isEmpty()) return null
        val pre = if (prePart.isBlank()) emptyList()
        else prePart.split('.').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return ParsedVersion(core, pre)
    }

    fun compareVersion(a: String, b: String): Int {
        val left = parseVersion(a) ?: return 0
        val right = parseVersion(b) ?: return 0
        val count = maxOf(left.core.size, right.core.size, 3)
        for (i in 0 until count) {
            val x = left.core.getOrElse(i) { 0 }
            val y = right.core.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        // 正式版（无预发布段）高于同核心版本的预发布版。
        if (left.pre.isEmpty() && right.pre.isEmpty()) return 0
        if (left.pre.isEmpty()) return 1
        if (right.pre.isEmpty()) return -1
        val n = maxOf(left.pre.size, right.pre.size)
        for (i in 0 until n) {
            val x = left.pre.getOrNull(i) ?: return -1
            val y = right.pre.getOrNull(i) ?: return 1
            val xn = x.toIntOrNull()
            val yn = y.toIntOrNull()
            val cmp = when {
                xn != null && yn != null -> xn.compareTo(yn)
                xn != null -> -1
                yn != null -> 1
                else -> x.compareTo(y)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun versionParts(version: String): IntArray =
        parseVersion(version)?.core?.toIntArray() ?: IntArray(0)

    private fun safeName(version: String): String =
        version.replace(Regex("[^0-9A-Za-z._-]"), "_").ifBlank { "latest" }

    private fun findLatestRelease(
        currentVersion: String,
        channel: ReleaseChannel,
        source: UpdateSource
    ): RemoteRelease? = when (source) {
        UpdateSource.GITHUB -> findLatestGitHubRelease(currentVersion, channel)
        UpdateSource.SHARE -> findLatestShareRelease(currentVersion, channel)
    }

    private fun findLatestShareRelease(currentVersion: String, channel: ReleaseChannel): RemoteRelease? {
        // 新分享直接从 AppReplacer 开始；旧分享还包了一层 My project。
        // 这里不再写死层级，避免用户重新建分享后又要改代码。
        val rootEntries = listFolder(0L)
        val app = rootEntries.firstOrNull {
            it.isFolder && it.name.equals("AppReplacer", ignoreCase = true)
        } ?: run {
            val myProject = rootEntries.firstOrNull {
                it.isFolder && it.name.equals("My project", ignoreCase = true)
            } ?: throw IOException("没有找到可用的更新")
            findFolder(myProject.fileId, "AppReplacer")
                ?: throw IOException("没有找到可用的更新")
        }
        val versions = findFolder(app.fileId, "versions")
            ?: throw IOException("没有找到版本列表")

        val versionEntries = listFolder(versions.fileId).filter {
            it.isFolder && versionParts(it.name).isNotEmpty()
        }
        // 通道隔离：release 只取纯正式目录，preview 只取 -preview 目录。
        val latestName = latestVersionName(versionEntries.map { it.name }, channel)
            ?: throw IOException("还没有可用版本")
        if (compareVersion(latestName, currentVersion) <= 0) return null

        val folder = versionEntries.first { it.name == latestName }
        val files = listFolder(folder.fileId)
        val apk = pickApk(files.map { it.name to it.isFolder }, latestName)
            ?.let { name -> files.first { it.name == name } }
            ?: throw IOException("没有找到更新安装包")
        val sums = files.firstOrNull {
            !it.isFolder && it.name == "SHA256SUMS-$latestName.txt"
        }
        return RemoteRelease(
            versionName = latestName,
            folderId = folder.fileId,
            apkFileId = apk.fileId,
            apkName = apk.name,
            apkSize = apk.size,
            apkEtag = apk.etag,
            s3KeyFlag = apk.s3KeyFlag,
            sumsFileId = sums?.fileId ?: 0L,
            sumsName = sums?.name.orEmpty(),
            sumsSize = sums?.size ?: 0L,
            sumsEtag = sums?.etag.orEmpty(),
            sumsS3KeyFlag = sums?.s3KeyFlag.orEmpty()
        )
    }

    /**
     * 在版本目录里选安装包：优先 `-android.apk`，兼容旧的无后缀命名；
     * 兜底也必须是本应用前缀且排除 debug / 源码包，避免误选目录里其他 APK。
     */
    internal fun pickApk(names: List<Pair<String, Boolean>>, version: String): String? {
        val files = names.filter { !it.second }.map { it.first }
        val exact = files.firstOrNull { it == "elegantgeek-appreplacer-$version-android.apk" }
            ?: files.firstOrNull { it == "elegantgeek-appreplacer-$version.apk" }
        if (exact != null) return exact
        return files.firstOrNull {
            it.startsWith("elegantgeek-appreplacer-") && it.endsWith(".apk") &&
                !it.contains("debug", ignoreCase = true) &&
                !it.contains("-src-", ignoreCase = true)
        }
    }

    // ---------------- GitHub Releases 源 ----------------

    internal data class GitHubAsset(
        val name: String,
        val downloadUrl: String,
        val size: Long
    )

    internal data class GitHubRelease(
        val tagName: String,
        val draft: Boolean,
        val prerelease: Boolean,
        val assets: List<GitHubAsset>
    )

    /** tag 去掉前导 v，得到与 APK 命名、包版本一致的版本名。 */
    internal fun normalizeTagName(tag: String): String = tag.trim().removePrefix("v")

    /** 纯正式 tag：可解析语义版本且无预发布后缀（v4.0.0 / 4.0.0）。 */
    internal fun isReleaseTag(tag: String): Boolean {
        val p = parseVersion(tag) ?: return false
        return p.pre.isEmpty()
    }

    /** 预发布 tag：可解析语义版本且带预发布后缀（v4.0.0-preview.1）。 */
    internal fun isPreviewTag(tag: String): Boolean {
        val p = parseVersion(tag) ?: return false
        return p.pre.isNotEmpty()
    }

    /**
     * 容错解析 GitHub releases 数组：非法 JSON / 非数组 / 空体抛 PARSE 分类异常；
     * 缺 tag_name 的条目跳过，assets 缺省为空列表。
     */
    internal fun parseGitHubReleases(text: String): List<GitHubRelease> {
        if (text.isBlank()) throw IOException("更新服务返回为空")
        val arr = try {
            JSONArray(text)
        } catch (e: org.json.JSONException) {
            throw IOException("更新信息缺少 release 列表")
        }
        val out = mutableListOf<GitHubRelease>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val tag = obj.optString("tag_name", "").trim()
            if (tag.isBlank()) continue
            val assetsArr = obj.optJSONArray("assets")
            val assets = mutableListOf<GitHubAsset>()
            if (assetsArr != null) {
                for (j in 0 until assetsArr.length()) {
                    val a = assetsArr.optJSONObject(j) ?: continue
                    val name = a.optString("name", "")
                    val url = a.optString("browser_download_url", "")
                    if (name.isBlank()) continue
                    assets.add(GitHubAsset(name, url, a.optLong("size", 0L)))
                }
            }
            out.add(
                GitHubRelease(
                    tagName = tag,
                    draft = obj.optBoolean("draft", false),
                    prerelease = obj.optBoolean("prerelease", false),
                    assets = assets
                )
            )
        }
        return out
    }

    /** 按通道选最高版本：draft 一律忽略；release 只选正式，preview 只选预发布，不跨通道。 */
    internal fun pickGitHubRelease(releases: List<GitHubRelease>, channel: ReleaseChannel): GitHubRelease? {
        var best: GitHubRelease? = null
        for (r in releases) {
            if (r.draft) continue
            val matches = when (channel) {
                ReleaseChannel.RELEASE -> !r.prerelease && isReleaseTag(r.tagName)
                ReleaseChannel.PREVIEW -> r.prerelease && isPreviewTag(r.tagName)
            }
            if (!matches) continue
            if (best == null || compareVersion(r.tagName, best.tagName) > 0) best = r
        }
        return best
    }

    /** 严格按版本选 APK：精确匹配 elegantgeek-appreplacer-<versionName>-android.apk，无兜底。 */
    internal fun pickGitHubApkAsset(release: GitHubRelease, versionName: String): GitHubAsset? =
        release.assets.firstOrNull { it.name == "elegantgeek-appreplacer-$versionName-android.apk" }

    /** 可选校验单：SHA256SUMS-<versionName>.txt；不存在返回 null。 */
    internal fun pickGitHubSumsAsset(release: GitHubRelease, versionName: String): GitHubAsset? =
        release.assets.firstOrNull { it.name == "SHA256SUMS-$versionName.txt" }

    private fun findLatestGitHubRelease(currentVersion: String, channel: ReleaseChannel): RemoteRelease? {
        val appVersion = currentVersion.ifBlank { "AppReplacer" }
        val releases = requestGitHubReleases(appVersion)
        val latest = pickGitHubRelease(releases, channel)
            ?: throw IOException("还没有可用版本")
        val versionName = normalizeTagName(latest.tagName)
        if (compareVersion(versionName, currentVersion) <= 0) return null
        val apk = pickGitHubApkAsset(latest, versionName)
            ?: throw IOException("没有找到更新安装包")
        val sums = pickGitHubSumsAsset(latest, versionName)
            ?: throw IOException("更新缺少 SHA256SUMS 校验单")
        if (!isAllowedGitHubUpdateUrl(apk.downloadUrl)) {
            throw IOException("下载地址不在允许的 GitHub 域名内")
        }
        if (!isAllowedGitHubUpdateUrl(sums.downloadUrl)) {
            throw IOException("校验单地址不在允许的 GitHub 域名内")
        }
        return RemoteRelease(
            versionName = versionName,
            folderId = 0L,
            apkFileId = 0L,
            apkName = apk.name,
            apkSize = apk.size,
            apkEtag = "",
            s3KeyFlag = "",
            sumsFileId = 0L,
            sumsName = sums.name,
            sumsSize = sums.size,
            sumsEtag = "",
            sumsS3KeyFlag = "",
            apkUrl = apk.downloadUrl,
            sumsUrl = sums.downloadUrl
        )
    }

    private fun requestGitHubReleases(appVersion: String): List<GitHubRelease> {
        if (!isAllowedGitHubUpdateUrl(GITHUB_RELEASES_URL)) {
            throw IOException("更新服务地址不在允许的 GitHub 域名内")
        }
        val conn = (URL(GITHUB_RELEASES_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 18000
            requestMethod = "GET"
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
            setRequestProperty("User-Agent", "AppReplacer/$appVersion")
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code == 403 || code == 429) {
                val remaining = conn.getHeaderField("X-RateLimit-Remaining")
                val retryAfter = conn.getHeaderField("Retry-After")
                val bodyMsg = runCatching {
                    JSONObject(text).optString("message", "")
                }.getOrDefault("")
                val limited = remaining == "0" || !retryAfter.isNullOrBlank() ||
                    bodyMsg.contains("rate", ignoreCase = true) ||
                    bodyMsg.contains("limit", ignoreCase = true)
                if (limited) {
                    throw IOException("更新服务 HTTP $code：GitHub 限流，请稍后重试")
                }
                throw IOException("更新服务 HTTP $code：GitHub 请求失败")
            }
            if (code == 404) throw IOException("更新服务 HTTP 404：GitHub 仓库或版本不存在")
            if (code !in 200..299) throw IOException("更新服务 HTTP $code")
            return parseGitHubReleases(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun findFolder(parentId: Long, name: String): Entry? =
        listFolder(parentId).firstOrNull { it.isFolder && it.name.equals(name, ignoreCase = true) }

    private fun listFolder(parentId: Long): List<Entry> {
        val result = mutableListOf<Entry>()
        var next = "0"
        while (true) {
            val json = requestJson(shareGetUrl(parentId, next), null)
            val (page, nextPage) = parseShareFolder(json)
            result.addAll(page)
            next = nextPage
            if (next.isBlank() || next == "-1" || next == "0") break
        }
        return result
    }

    internal fun shareGetUrl(parentId: Long, next: String): String =
        shareGetUrl(SHARE_LINK, parentId, next)

    internal fun shareGetUrl(link: ShareLink, parentId: Long, next: String): String {
        val key = URLEncoder.encode(link.shareKey, Charsets.UTF_8.name())
        val pwd = URLEncoder.encode(link.password, Charsets.UTF_8.name())
        return "$API_ROOT/share/get?limit=100&next=$next" +
            "&orderBy=file_name&orderDirection=desc&shareKey=$key" +
            "&ParentFileId=$parentId&Page=1&event=HomeRequest" +
            "&operateType=1&OrderId=&superAdmin=false&SharePwd=$pwd"
    }

    internal fun shareDownloadInfoBody(fileId: Long, size: Long, etag: String, s3KeyFlag: String): String =
        shareDownloadInfoBody(SHARE_LINK, fileId, size, etag, s3KeyFlag)

    internal fun shareDownloadInfoBody(
        link: ShareLink,
        fileId: Long,
        size: Long,
        etag: String,
        s3KeyFlag: String
    ): String = JSONObject().apply {
        put("ShareKey", link.shareKey)
        put("FileID", fileId)
        put("S3keyFlag", s3KeyFlag)
        put("Size", size)
        put("Etag", etag)
        put("OrderId", JSONObject.NULL)
    }.toString()

    private fun resolveDownloadUrl(release: RemoteRelease): String {
        if (release.apkUrl.isNotBlank()) {
            if (!isAllowedDownloadUrl(release.apkUrl)) {
                throw IOException("下载地址不在允许的更新域名内")
            }
            return release.apkUrl
        }
        return resolveDownloadUrlBy(release.apkFileId, release.apkSize, release.apkEtag, release.s3KeyFlag)
    }

    private fun resolveDownloadUrlBy(fileId: Long, size: Long, etag: String, s3KeyFlag: String): String {
        val json = requestJson(
            "$API_ROOT/v2/share/download/info",
            shareDownloadInfoBody(fileId, size, etag, s3KeyFlag)
        )
        return parseShareDownloadUrl(json)
    }

    /** 解析 123 分享下载接口响应：code 非 0 给出可读错误，成功返回直链并过白名单。 */
    internal fun parseShareDownloadUrl(json: JSONObject): String {
        checkShareResponse(json)
        val data = json.optJSONObject("data") ?: throw IOException("下载接口缺少 data")
        val dispatch = data.optJSONArray("dispatchList")
        if (dispatch == null || dispatch.length() == 0) throw IOException("没有可用下载线路")
        val first = dispatch.optJSONObject(0) ?: throw IOException("下载线路无效")
        val prefix = first.optString("prefix")
        val path = data.optString("downloadPath")
        if (prefix.isBlank() || path.isBlank()) throw IOException("下载直链为空")
        val url = prefix + path
        requireAllowedUpdateUrl(url)
        return url
    }

    /** 123 分享接口业务码映射；保留「更新服务 HTTP」前缀让失败分类归为 HTTP。 */
    internal fun shareApiError(code: Int, message: String): String = when (code) {
        5112 -> "更新服务 HTTP 5112：123 分享源下载额度不足或需要登录/付费，请切换 GitHub Releases"
        5113 -> "更新服务 HTTP 5113：123 分享源需要登录或付费下载，请切换 GitHub Releases"
        5103, 5104, 5106, 5107 ->
            "更新服务 HTTP $code：123 分享源已失效、过期或提取码错误，请检查分享链接"
        else -> "更新服务 HTTP $code：${message.ifBlank { "123 分享源返回错误" }}"
    }

    internal fun checkShareResponse(json: JSONObject) {
        val code = json.optInt("code", 0)
        if (code != 0) throw IOException(shareApiError(code, json.optString("message", "")))
    }

    /** 解析一页分享目录；保留 Next 供上层翻页。 */
    internal fun parseShareFolder(json: JSONObject): Pair<List<Entry>, String> {
        checkShareResponse(json)
        val data = json.optJSONObject("data") ?: throw IOException("更新信息缺少 data")
        val list = data.optJSONArray("InfoList") ?: return emptyList<Entry>() to data.optString("Next", "-1")
        val out = ArrayList<Entry>(list.length())
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            out.add(
                Entry(
                    fileId = item.optLong("FileId"),
                    name = item.optString("FileName"),
                    isFolder = item.optInt("Type", 0) == 1,
                    size = item.optLong("Size"),
                    etag = item.optString("Etag"),
                    s3KeyFlag = item.optString("S3KeyFlag")
                )
            )
        }
        return out to data.optString("Next", "-1")
    }

    /** 更新下载只允许 https 且主机属于 123pan.cn 或其官方 CDN（123295.com / cjjd15.com）。 */
    internal fun isAllowedUpdateUrl(url: String): Boolean = runCatching {
        val u = URL(url)
        val host = u.host.lowercase()
        val official = host == "123pan.cn" || host.endsWith(".123pan.cn") ||
            host == "123295.com" || host.endsWith(".123295.com") ||
            host == "cjjd15.com" || host.endsWith(".cjjd15.com")
        u.protocol.equals("https", ignoreCase = true) && official
    }.getOrDefault(false)

    /** GitHub 资产下载只允许 https 的 github.com / api.github.com / *.githubusercontent.com。 */
    internal fun isAllowedGitHubUpdateUrl(url: String): Boolean = runCatching {
        val u = URL(url)
        val host = u.host.lowercase()
        u.protocol.equals("https", ignoreCase = true) && (
            host == "github.com" || host == "api.github.com" ||
                host.endsWith(".githubusercontent.com")
            )
    }.getOrDefault(false)

    /** 两类来源合并白名单：用于解析直链前的总校验。 */
    internal fun isAllowedDownloadUrl(url: String): Boolean =
        isAllowedUpdateUrl(url) || isAllowedGitHubUpdateUrl(url)

    private fun requireAllowedUpdateUrl(url: String) {
        if (!isAllowedUpdateUrl(url)) throw IOException("下载地址不在允许的更新域名内")
    }

    /**
     * 手动跟随最多 3 次重定向，每一跳都校验对应来源的白名单（默认 123pan.cn）。
     * 返回的连接已拿到最终响应（可能非 2xx，由调用方判断）。
     */
    private fun openValidatedConnection(
        url: String,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        allowed: (String) -> Boolean = ::isAllowedUpdateUrl,
        configure: HttpURLConnection.() -> Unit
    ): HttpURLConnection {
        var current = url
        repeat(4) { attempt ->
            if (!allowed(current)) throw IOException("下载地址不在允许的更新域名内")
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                configure()
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("下载重定向缺少地址")
                current = URL(URL(current), location).toString()
                if (attempt == 3) throw IOException("下载重定向次数过多")
            } else {
                return conn
            }
        }
        throw IOException("下载重定向次数过多")
    }

    /**
     * 从同目录 / Release 资产 SHA256SUMS-<version>.txt 读取当前 APK 的 SHA-256。
     * 任一来源缺校验单都直接拒绝，不允许跳过整包哈希校验。
     */
    private fun fetchExpectedSha256(ctx: Context, release: RemoteRelease): String? {
        val url = when {
            release.sumsUrl.isNotBlank() -> {
                if (!isAllowedGitHubUpdateUrl(release.sumsUrl)) {
                    throw IOException("校验单地址不在允许的 GitHub 域名内")
                }
                release.sumsUrl
            }
            release.apkUrl.isBlank() -> {
                if (release.sumsFileId <= 0L || release.sumsName.isBlank()) {
                    throw IOException("更新目录缺少 SHA256SUMS 校验单")
                }
                resolveDownloadUrlBy(release.sumsFileId, release.sumsSize, release.sumsEtag, release.sumsS3KeyFlag)
            }
            else -> throw IOException("更新缺少 SHA256SUMS 校验单")
        }
        val sumsWhitelist: (String) -> Boolean =
            if (release.sumsUrl.isNotBlank()) ::isAllowedGitHubUpdateUrl else ::isAllowedUpdateUrl
        val conn = openValidatedConnection(url, "GET", 12000, 18000, sumsWhitelist) {
            setRequestProperty("Accept", "text/plain")
            setRequestProperty("User-Agent", "AppReplacer/${currentVersion(ctx)}")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("校验单下载 HTTP $code")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                val sb = StringBuilder()
                val buf = CharArray(4096)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    sb.append(buf, 0, n)
                    if (sb.length > 64 * 1024) throw IOException("校验单过大")
                }
                sb.toString()
            }
            return parseSha256Sums(text, release.apkName)
                ?: throw IOException("校验单缺少 ${release.apkName} 的哈希")
        } finally {
            conn.disconnect()
        }
    }

    /** 解析 `SHA-256␠␠文件名` 两列校验单；未找到返回 null。 */
    internal fun parseSha256Sums(text: String, apkName: String): String? {
        val target = apkName.trim()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 2 && parts.last() == target) {
                val hash = parts.first()
                if (hash.length == 64 && hash.all { it in "0123456789abcdefABCDEF" }) return hash.lowercase()
            }
        }
        return null
    }

    internal fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun requestJson(url: String, postBody: String?): JSONObject {
        if (!isAllowedUpdateUrl(url)) throw IOException("更新服务地址不在允许域名内")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 18000
            requestMethod = if (postBody == null) "GET" else "POST"
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "AppReplacer/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Referer", SHARE_LINK.referer)
            if (postBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (postBody != null) {
                conn.outputStream.use { it.write(postBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("更新服务 HTTP $code")
            if (text.isBlank()) throw IOException("更新服务返回为空")
            val json = JSONObject(text)
            checkShareResponse(json)
            return json
        } finally {
            conn.disconnect()
        }
    }

    private fun verifyApk(ctx: Context, file: File, release: RemoteRelease): String? {
        val pm = ctx.packageManager
        val archive = pm.getPackageArchiveInfo(file.absolutePath, signatureFlags())
            ?: return "安装包无法解析"
        if (archive.packageName != ctx.packageName) return "包名不一致，已拒绝安装"
        if (archive.versionName != release.versionName) {
            return "版本号不一致：下载 ${archive.versionName}，最新 ${release.versionName}"
        }
        val archiveSig = signatureDigest(archive) ?: return "安装包没有签名"
        val localSig = signatureDigest(
            pm.getPackageInfo(ctx.packageName, signatureFlags())
        ) ?: return "本机签名读取失败"
        if (!archiveSig.equals(localSig, ignoreCase = true)) return "签名不一致，已拒绝安装"
        return null
    }

    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun signatureDigest(info: PackageInfo): String? {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        val sig = signatures?.firstOrNull() ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
