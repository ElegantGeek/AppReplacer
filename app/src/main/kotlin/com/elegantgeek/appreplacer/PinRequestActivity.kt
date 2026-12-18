package com.elegantgeek.appreplacer

import android.app.Activity
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserManager
import android.widget.Toast

/**
 * AppReplacer 临时充当默认桌面时，其他应用（例如微信“添加到桌面”）发出的
 * pin shortcut 请求会落到这里。接受后把快捷方式写进识别页，切回原桌面仍可拉起。
 *
 * 微信之外的智能家居等应用也会走同一入口；整个处理段兜底，避免厂商自定义
 * PinItemRequest 抛出的异常把 AppReplacer 进程带崩。
 */
class PinRequestActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashGuard.install()
        try {
            handlePinRequest()
        } catch (t: Throwable) {
            Log.add("Pin request exception: ${t.javaClass.simpleName}: ${t.message}")
            Toast.makeText(this, "这个快捷方式没接住", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun handlePinRequest() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            finish()
            return
        }
        val launcher = getSystemService(LAUNCHER_APPS_SERVICE) as? LauncherApps
        val request = runCatching { launcher?.getPinItemRequest(intent) }.getOrNull()
        if (request == null || request.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
            Log.add("Pin request ignored: not a shortcut request")
            finish()
            return
        }
        val info = runCatching { request.shortcutInfo }.getOrNull()
        if (info == null) {
            Log.add("Pin request ignored: null shortcutInfo")
            finish()
            return
        }
        val accepted = runCatching { request.accept() }.getOrDefault(false)
        if (!accepted) {
            Log.add("Pin request rejected by system")
            Toast.makeText(this, "这个快捷方式没能接收", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val pkg = runCatching { info.`package` }.getOrNull().orEmpty()
        val id = runCatching { info.id }.getOrNull().orEmpty()
        if (pkg.isBlank() || id.isBlank()) {
            Log.add("Pin request accepted but info incomplete")
            finish()
            return
        }
        val um = getSystemService(UserManager::class.java)
        val serial = runCatching { um?.getSerialNumberForUser(Process.myUserHandle()) }.getOrNull() ?: 0L
        val label = runCatching { info.shortLabel?.toString() }.getOrNull().orEmpty()
            .ifBlank { runCatching { info.longLabel?.toString() }.getOrNull().orEmpty() }
            .ifBlank { id }
            .trim()
        val entry = SavedShortcut(
            packageName = pkg,
            shortcutId = id,
            userSerial = serial,
            label = label,
            appLabel = ShortcutAccess.appLabel(this, pkg, Process.myUserHandle()),
            enabled = true,
            source = "接收"
        )
        ShortcutStore(this).upsert(entry)
        Log.add("Pin request captured: ${entry.packageName}/${entry.shortcutId} ($label)")
        Toast.makeText(this, "已加入识别：$label", Toast.LENGTH_SHORT).show()
        finish()
    }
}
