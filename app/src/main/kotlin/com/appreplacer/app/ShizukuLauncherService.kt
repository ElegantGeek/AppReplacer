package com.appreplacer.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Parcel
import android.os.Process

import com.tencent.mm.plugin.appbrand.launching.params.LaunchParcel

/**
 * Shizuku UserService，运行在 shell/root UID 的独立进程里。
 *
 * 微信的 AppBrandLaunchProxyUI 不导出，且需要 LaunchParcel 这个 Parcelable extra；
 * 普通 App 既进不去，也没法用 am start 传 Parcelable。这里在特权进程里直接构造
 * 微信同名的 LaunchParcel，再交给系统 ActivityManager，绕开调用方 AppID 校验。
 *
 * 返回空字符串表示已交给系统；非空字符串是给客户端写日志的错误原因。
 */
class ShizukuLauncherService(private val hostContext: Context) : IPrivilegedLauncher.Stub() {
    override fun launchWx(userName: String, appId: String, path: String): String = try {
        val intent = Intent().apply {
            component = ComponentName(
                "com.tencent.mm",
                "com.tencent.mm.plugin.appbrand.launching.AppBrandLaunchProxyUI"
            )
            putExtra("extra_from_mm", false)
            putExtra("extra_launch_parcel", LaunchParcel(userName, appId, path))
            putExtra("extra_launch_source_process_name", "com.appreplacer.app")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        hostContext.startActivity(intent)
        ""
    } catch (t: Throwable) {
        "${t.javaClass.simpleName}: ${t.message}"
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == 16777115) {
            Process.killProcess(Process.myPid())
            return true
        }
        return super.onTransact(code, data, reply, flags)
    }
}
