package com.appreplacer.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject

/**
 * 微信「添加到桌面」快捷方式的免特权入口。
 *
 * 微信的 WXCommProvider 暴露 getWxaInfo（API 51）：它把本机最近使用的小程序
 * 连同一条已签好 token 的 WX_SHORTCUT Intent 一起返回。这个 Intent 原本就是
 * 给 OEM 桌面生成小程序快捷方式用的，type=3、extras 里有加密过的 id / ext_info
 * 以及 h.Ej(appId, uin) token。WXShortcutEntryActivity 是 exported 的，收到同样的
 * extras 后会走本地 StartAppBrandUIFromOuterEvent，不经过服务端转链，也不需要
 * Shizuku 启动未导出组件。
 *
 * 这里把 type 改成 1023（WxaLauncherShortcutEntry），token 校验公式与 type=3
 * 完全一致，但 1023 是明确的“从桌面快捷方式拉起小程序”分支，避免落到 Finder
 * 或网页快捷方式分支。
 */
object WeChatWxaShortcut {
    private const val PROVIDER = "content://com.tencent.mm.sdk.comm.provider/getWxaInfo"
    private const val ENTRY_ACTIVITY =
        "com.tencent.mm.plugin.base.stub.WXShortcutEntryActivity"
    private const val ACTION = "com.tencent.mm.action.WX_SHORTCUT"
    private const val LAUNCHER_SHORTCUT_TYPE = 1023
    private const val PAGE_SIZE = 100

    data class Hit(
        val userName: String,
        val appId: String,
        val id: String,
        val extInfo: String,
        val token: String,
        val extInfo1: Int,
        val digest: String?,
        val sourceType: Int
    )

    fun find(context: Context, userName: String, appId: String): Hit? {
        val wantedUser = userName.substringBefore("@").trim()
        val wantedApp = appId.trim()
        val types = intArrayOf(1, 2)
        for (type in types) {
            val rows = query(context, type)
            Log.add("WX getWxaInfo type=$type rows=${rows.size}")
            rows.firstOrNull { row ->
                row.userName.substringBefore("@").trim() == wantedUser ||
                    (wantedApp.isNotEmpty() && row.appId == wantedApp)
            }?.let { row ->
                val hit = parse(row, type)
                if (hit != null) {
                    Log.add(
                        "WX shortcut token found type=$type user=${hit.userName} " +
                            "appId=${hit.appId} scene=${hit.extInfo1}"
                    )
                    return hit
                }
            }
        }
        Log.add("WX shortcut token not found: $wantedUser/$wantedApp")
        return null
    }

    fun launch(context: Context, hit: Hit): Boolean = try {
        val intent = Intent(ACTION).apply {
            component = ComponentName(MiniPrograms.WECHAT_PACKAGE, ENTRY_ACTIVITY)
            addCategory(Intent.CATEGORY_DEFAULT)
            putExtra("type", LAUNCHER_SHORTCUT_TYPE)
            putExtra("id", hit.id)
            putExtra("ext_info", hit.extInfo)
            putExtra("token", hit.token)
            putExtra("ext_info_1", hit.extInfo1)
            hit.digest?.takeIf { it.isNotBlank() }?.let { putExtra("digest", it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        Log.add("WX shortcut launch: type=$LAUNCHER_SHORTCUT_TYPE user=${hit.userName}")
        true
    } catch (t: Throwable) {
        Log.add("WX shortcut launch failed: ${t.javaClass.simpleName}: ${t.message}")
        false
    }

    private data class Row(
        val userName: String,
        val appId: String,
        val intentInfo: String
    )

    private fun query(context: Context, type: Int): List<Row> = try {
        val uri = Uri.parse(PROVIDER).buildUpon()
            .appendQueryParameter("appid", MiniPrograms.WECHAT_JUMP_APPID)
            .build()
        val cursor = context.contentResolver.query(
            uri, null, null, arrayOf(type.toString(), PAGE_SIZE.toString()), null
        )
        cursor?.use { c ->
            val userIndex = c.getColumnIndex("username")
            val appIndex = c.getColumnIndex("appId")
            val infoIndex = c.getColumnIndex("intentInfo")
            if (userIndex < 0 || appIndex < 0 || infoIndex < 0) {
                Log.add("WX getWxaInfo unexpected columns: ${c.columnNames.joinToString()}")
                return emptyList()
            }
            buildList {
                while (c.moveToNext()) {
                    add(
                        Row(
                            userName = c.getString(userIndex).orEmpty(),
                            appId = c.getString(appIndex).orEmpty(),
                            intentInfo = c.getString(infoIndex).orEmpty()
                        )
                    )
                }
            }
        } ?: emptyList()
    } catch (t: Throwable) {
        Log.add("WX getWxaInfo failed type=$type: ${t.javaClass.simpleName}: ${t.message}")
        emptyList()
    }

    private fun parse(row: Row, sourceType: Int): Hit? {
        if (row.intentInfo.isBlank()) return null
        val json = runCatching { JSONObject(row.intentInfo) }.getOrNull() ?: run {
            Log.add("WX shortcut intentInfo parse failed")
            return null
        }
        val id = json.optString("id")
        val extInfo = json.optString("ext_info")
        val token = json.optString("token")
        if (id.isBlank() || extInfo.isBlank() || token.isBlank()) {
            Log.add("WX shortcut intentInfo missing id/ext_info/token")
            return null
        }
        return Hit(
            userName = row.userName,
            appId = row.appId,
            id = id,
            extInfo = extInfo,
            token = token,
            extInfo1 = json.optInt("ext_info_1", 0),
            digest = json.optString("digest").takeIf { it.isNotBlank() },
            sourceType = sourceType
        )
    }
}
