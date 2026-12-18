package com.appreplacer.app

import android.net.Uri
import java.net.URLEncoder

/**
 * 微信 / 支付宝小程序的文本链接识别与校验。
 *
 * 微信支持三种输入：
 * - URL Link：https://wxaurl.cn/...、https://wxmpurl.cn/...
 * - 官方 URL Scheme：weixin://dl/business/...
 * - 小程序「更多资料」里的账号原始 ID：gh_...（Shizuku 内部 LaunchParcel 拉起）
 *
 * 原始 ID 不是目标小程序的 AppID。`gh_` 输入由 Shizuku UserService 在 shell UID
 * 进程里构造微信同名 LaunchParcel，直接启动 AppBrandLaunchProxyUI；不经过
 * OpenSDK provider 的调用方 AppID / 包名 / 签名校验，也不回退 jumpWxa。
 * 可写 `gh_xxx@pages/index/index` 带页面路径。
 *
 * “#小程序://...”是微信聊天里的分享口令，外部应用没有权限直接拉起；
 * 小程序码是图片，也不能当成文本链接。这两种情况在教程里明确说明。
 */
object MiniPrograms {
    const val WECHAT_PACKAGE = "com.tencent.mm"
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
    const val WECHAT_LAUNCH_PROVIDER =
        "content://com.tencent.mm.sdk.comm.provider/launchWXMiniprogram"
    const val WECHAT_BIZ_ENTRY_ACTIVITY =
        "com.tencent.mm.plugin.base.stub.WXBizEntryActivity"
    const val WECHAT_APPBRAND_PROXY_UI =
        "com.tencent.mm.plugin.appbrand.launching.AppBrandLaunchProxyUI"
    const val WECHAT_WXA_COMMAND_ID = 19

    /**
     * 微信 OpenSDK 的调用方移动应用标识，provider 参数用；不是目标小程序 AppID。
     * 官方 Android 拉起小程序示例用 wxd930ea5d5a258f4f；另保留公开「跨时空」
     * 原始 ID 快捷方式同款 wx2604a227cbdfc489 作为第二候选。
     * provider 会校验调用方身份，正式上架仍需在微信开放平台注册自己的移动应用。
     */
    const val WECHAT_JUMP_APPID = "wxd930ea5d5a258f4f"
    val WECHAT_CALLER_APPIDS = listOf(WECHAT_JUMP_APPID, "wx2604a227cbdfc489")

    private const val WECHAT_SCHEME = "weixin://dl/business/"
    private const val ALIPAY_SCHEME = "alipays://platformapi/startapp"
    private val RAW_WECHAT_ID = Regex("^gh_[0-9A-Za-z_-]{6,32}$")
    private val WECHAT_APP_ID = Regex("wx[0-9a-f]{16}")
    // 用户截图里的原始 ID 与 AppID 对照；输入只有 gh_ 时先用它补全。
    private val KNOWN_WECHAT_APP_IDS = mapOf(
        "gh_698d67496302" to "wxdb3c0e388702f785"
    )

    data class RawWechatTarget(val userName: String, val path: String?)

    /** 解析 gh_ 原始 ID；`gh_xxx@pages/index/index` 可带页面路径。 */
    fun rawWechatTarget(value: String): RawWechatTarget? {
        val text = value.trim()
        val raw = text.substringBefore('@').trim()
        if (!RAW_WECHAT_ID.matches(raw)) return null
        val path = if ('@' in text) text.substringAfter('@').trim().takeIf { it.isNotEmpty() } else null
        return RawWechatTarget(raw, path)
    }

    /** 输入里如果同时带 `wx` AppID（从「更多资料」整段复制时会有），就取出来；否则查已知对照。 */
    fun wechatAppId(value: String): String? =
        WECHAT_APP_ID.find(value)?.value
            ?: rawWechatTarget(value)?.let { KNOWN_WECHAT_APP_IDS[it.userName] }

    /** 明文 URL Scheme；仅在小程序后台声明过明文拉起时有效。 */
    fun wechatPlainScheme(value: String, appId: String): String? {
        val raw = rawWechatTarget(value) ?: return null
        val path = raw.path?.removePrefix("/")?.trim().orEmpty()
        if (path.isEmpty()) return null
        return "weixin://dl/business/?appid=" + URLEncoder.encode(appId, "UTF-8") +
            "&path=" + URLEncoder.encode(path, "UTF-8") +
            "&env_version=release"
    }

    fun isWechat(value: String): Boolean {
        val text = value.trim()
        if (isWechatRawId(text)) return true
        if (text.startsWith(WECHAT_SCHEME, ignoreCase = true)) return true
        val host = hostOf(text) ?: return false
        return host == "wxaurl.cn" || host == "wxmpurl.cn"
    }

    fun isWechatRawId(value: String): Boolean = rawWechatTarget(value) != null

    fun isAlipay(value: String): Boolean =
        value.trim().startsWith(ALIPAY_SCHEME, ignoreCase = true)

    fun kindOf(value: String): String? = when {
        isWechat(value) -> "wxmp"
        isAlipay(value) -> "alimp"
        else -> null
    }

    /**
     * 微信 SDK WXLaunchMiniProgram.Req 的 provider selectionArgs：
     * [调用方 appid, userName, path, miniprogramType, extData]。
     * 注意 SDK 实际把参数放在 selectionArgs（projection 为 null），
     * 与常见 ContentResolver 用法相反。返回 null 表示不是原始 ID。
     */
    fun wechatLaunchArgs(value: String, appId: String = WECHAT_JUMP_APPID): Array<String>? {
        val raw = rawWechatTarget(value) ?: return null
        return arrayOf(appId, raw.userName, raw.path.orEmpty(), "0", "")
    }

    /**
     * 微信内部 `WXBizEntryActivity` 的 `jumpWxa` data URI（commandId 19）。
     *
     * 这是微信 provider 在 `k0.n` 里真正构造并通过 PendingIntent 投递给
     * `WXBizEntryActivity` 的格式：
     * `weixin://dl/jumpWxa/?appid=...&userName=<gh_...>@app&path=...&...`。
     * `translate_link_scene` 设为 0 时不再走 OpenSDK 的转链校验，直接按
     * `userName` 拉起小程序；1 会触发调用方包名 / 签名校验。
     */
    fun wechatJumpWxaUri(value: String, appId: String = WECHAT_JUMP_APPID): String? {
        val raw = rawWechatTarget(value) ?: return null
        val user = raw.userName + "@app"
        val path = raw.path.orEmpty()
        return "weixin://dl/jumpWxa/?appid=" + URLEncoder.encode(appId, "UTF-8") +
            "&userName=" + URLEncoder.encode(user, "UTF-8") +
            "&path=" + URLEncoder.encode(path, "UTF-8") +
            "&invokeData=&pathType=0&runtimeAppid=&runtimeTicket=&runtimeSessionId="
    }

    fun label(value: String): String {
        val text = value.trim()
        rawWechatTarget(text)?.let { raw ->
            val suffix = raw.path?.let { " · " + it.take(24) }.orEmpty()
            return "微信小程序 · ${raw.userName}$suffix"
        }
        if (isWechat(text)) {
            val uri = runCatching { Uri.parse(text) }.getOrNull()
            val appId = uri?.getQueryParameter("appid")
            val ticket = uri?.getQueryParameter("t") ?: uri?.lastPathSegment
            return "微信小程序 · " + (appId?.take(18) ?: ticket?.take(18) ?: "链接")
        }
        if (isAlipay(text)) {
            val appId = runCatching { Uri.parse(text).getQueryParameter("appId") }.getOrNull()
            return "支付宝小程序 · " + (appId?.take(18) ?: "链接")
        }
        return "小程序"
    }

    /** 返回 null 表示可以保存；否则是给用户看的具体原因。 */
    fun validationError(value: String): String? {
        val text = value.trim()
        if (text.isEmpty()) return "小程序链接不能为空"
        if (text.startsWith("#小程序://", ignoreCase = true)) {
            return "这是微信聊天里的分享口令，外部应用不能直接打开；请改用原始 ID、URL Scheme 或 URL Link"
        }
        rawWechatTarget(text)?.let { raw ->
            if ('@' in text && raw.path == null) return "原始 ID 后面的页面路径不能为空"
            return null
        }
        if (isWechat(text)) return null
        if (isAlipay(text)) return null
        return "微信小程序请用原始 ID（gh_…）、weixin://dl/business/ 或 https://wxaurl.cn/；支付宝小程序请用 alipays://platformapi/startapp?appId=…"
    }

    private fun hostOf(value: String): String? =
        runCatching { Uri.parse(value).host?.lowercase() }.getOrNull()
}
