package com.appreplacer.app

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
object Update {
    const val SHARE_URL = "https://1817773289.share.123pan.cn/123pan/vzovjv-eF8bh?pwd=ikun"
    private const val SHARE_HOST = "https://1817773289.share.123pan.cn"
    private const val SHARE_KEY = "vzovjv-eF8bh"
    private const val SHARE_PWD = "ikun"
    private const val API_ROOT = "$SHARE_HOST/api"
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val DOWNLOAD_DIR = "updates"

    /** 启动时检查更新是产品默认，固定开启，不开放关闭。 */
    const val AUTO_ON_LAUNCH = true

    /** 失败后 10 分钟内跳过启动检查；成功后 24 小时内跳过启动检查。手动检查始终放行。 */
    internal const val FAILURE_COOLDOWN_MS = 10 * 60_000L
    internal const val SUCCESS_COOLDOWN_MS = 24 * 60 * 60_000L

    private const val PREFS_NAME = "appreplacer_update"
    private const val KEY_LAST_SUCCESS_AT = "lastSuccessAt"
    private const val KEY_LAST_FAILURE_AT = "lastFailureAt"
    private const val KEY_FAILURE_KIND = "lastFailureKind"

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
        val s3KeyFlag: String
    )

    data class CheckResult(
        val currentVersion: String,
        val latestVersion: String?,
        val release: RemoteRelease?,
        val message: String,
        val failureKind: UpdateFailureKind? = null,
        val failureDetail: String? = null
    )

    private data class Entry(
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
                val release = findLatestRelease(current, channelOf(ctx.packageName))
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
                val conn = (URL(directUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "AppReplacer/${currentVersion(ctx)}")
                }
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("下载服务 HTTP $code")
                val total = conn.contentLengthLong
                val input = conn.inputStream
                input.use { source ->
                    file.outputStream().use { target ->
                        val buffer = ByteArray(16 * 1024)
                        var copied = 0L
                        var lastPercent = -1
                        while (true) {
                            val n = source.read(buffer)
                            if (n < 0) break
                            target.write(buffer, 0, n)
                            copied += n
                            if (total > 0) {
                                val percent = (copied * 100 / total).toInt().coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    main.post { onProgress(percent) }
                                }
                            }
                        }
                    }
                }
                conn.disconnect()

                val verifyError = verifyApk(ctx, file, release)
                if (verifyError != null) {
                    file.delete()
                    main.post { onDone(null, verifyError) }
                } else {
                    main.post { onDone(file, null) }
                }
            } catch (e: Exception) {
                Log.add("Update download failed: ${e.javaClass.simpleName}")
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

    fun compareVersion(a: String, b: String): Int {
        val left = versionParts(a)
        val right = versionParts(b)
        if (left.isEmpty() || right.isEmpty()) {
            return a.compareTo(b, ignoreCase = true)
        }
        val count = maxOf(left.size, right.size)
        for (i in 0 until count) {
            val x = left.getOrElse(i) { 0 }
            val y = right.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun versionParts(version: String): IntArray =
        version.trim().removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }.toIntArray()

    private fun safeName(version: String): String =
        version.replace(Regex("[^0-9A-Za-z._-]"), "_").ifBlank { "latest" }

    private fun findLatestRelease(currentVersion: String, channel: ReleaseChannel): RemoteRelease? {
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
        val apk = files.firstOrNull { !it.isFolder && it.name == "elegantgeek-appreplacer-$latestName.apk" }
            ?: files.firstOrNull { !it.isFolder && it.name.endsWith(".apk") }
            ?: throw IOException("没有找到更新安装包")
        return RemoteRelease(
            versionName = latestName,
            folderId = folder.fileId,
            apkFileId = apk.fileId,
            apkName = apk.name,
            apkSize = apk.size,
            apkEtag = apk.etag,
            s3KeyFlag = apk.s3KeyFlag
        )
    }

    private fun findFolder(parentId: Long, name: String): Entry? =
        listFolder(parentId).firstOrNull { it.isFolder && it.name.equals(name, ignoreCase = true) }

    private fun listFolder(parentId: Long): List<Entry> {
        val result = mutableListOf<Entry>()
        var next = "0"
        while (true) {
            val json = requestJson(shareGetUrl(parentId, next), null)
            val data = json.optJSONObject("data")
                ?: throw IOException("更新信息缺少 data")
            val list = data.optJSONArray("InfoList") ?: break
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                result.add(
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
            next = data.optString("Next", "-1")
            if (next.isBlank() || next == "-1" || next == "0") break
        }
        return result
    }

    private fun shareGetUrl(parentId: Long, next: String): String {
        val key = URLEncoder.encode(SHARE_KEY, Charsets.UTF_8.name())
        val pwd = URLEncoder.encode(SHARE_PWD, Charsets.UTF_8.name())
        return "$API_ROOT/share/get?limit=100&next=$next" +
            "&orderBy=file_name&orderDirection=desc&shareKey=$key" +
            "&ParentFileId=$parentId&Page=1&event=HomeRequest" +
            "&operateType=1&OrderId=&superAdmin=false&SharePwd=$pwd"
    }

    private fun resolveDownloadUrl(release: RemoteRelease): String {
        val body = JSONObject().apply {
            put("ShareKey", SHARE_KEY)
            put("FileID", release.apkFileId)
            put("S3keyFlag", release.s3KeyFlag)
            put("Size", release.apkSize)
            put("Etag", release.apkEtag)
            put("OrderId", JSONObject.NULL)
        }
        val json = requestJson("$API_ROOT/v2/share/download/info", body.toString())
        val data = json.optJSONObject("data") ?: throw IOException("下载接口缺少 data")
        val dispatch = data.optJSONArray("dispatchList")
        if (dispatch == null || dispatch.length() == 0) throw IOException("没有可用下载线路")
        val first = dispatch.optJSONObject(0) ?: throw IOException("下载线路无效")
        val prefix = first.optString("prefix")
        val path = data.optString("downloadPath")
        if (prefix.isBlank() || path.isBlank()) throw IOException("下载直链为空")
        return prefix + path
    }

    private fun requestJson(url: String, postBody: String?): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 18000
            requestMethod = if (postBody == null) "GET" else "POST"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "AppReplacer")
            setRequestProperty("Referer", SHARE_URL)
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
            return JSONObject(text)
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
