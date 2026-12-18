package com.appreplacer.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import rikka.shizuku.Shizuku

/**
 * 通过 Shizuku UserService 投递带 Parcelable extras 的 Intent。
 *
 * 普通 `am start` 只能传字符串/整数等基础 extras，无法传 WeChat 的
 * `LaunchParcel`。这里在 shell UID 进程里调用 `startActivity`，
 * 既能启动未导出的 `AppBrandLaunchProxyUI`，也能保留 Parcelable。
 */
object ShizukuIntentLauncher {
    private const val BIND_TIMEOUT_MS = 3_000L
    private val lock = Object()
    private var binder: IPrivilegedLauncher? = null
    private var binding = false
    private var lastFailure = ""

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            synchronized(lock) {
                binder = if (service != null && service.pingBinder()) {
                    IPrivilegedLauncher.Stub.asInterface(service)
                } else {
                    null
                }
                binding = false
                lock.notifyAll()
            }
            Log.add("Shizuku user service connected: ${binder != null}")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(lock) {
                binder = null
                binding = false
                lock.notifyAll()
            }
            Log.add("Shizuku user service disconnected")
        }
    }

    private fun args(context: Context): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuLauncherService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("wx-intent")
            .debuggable(false)
            .version(1)

    fun available(context: Context): Boolean = try {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun launchWx(context: Context, userName: String, appId: String, path: String): Boolean {
        if (!available(context)) {
            lastFailure = "Shizuku 未授权"
            return false
        }
        val app = context.applicationContext

        synchronized(lock) {
            if (binder == null && !binding) {
                binding = true
                Handler(Looper.getMainLooper()).post {
                    try {
                        Shizuku.bindUserService(args(app), connection)
                    } catch (t: Throwable) {
                        synchronized(lock) {
                            binding = false
                            lastFailure = "bind 异常: ${t.message}"
                            lock.notifyAll()
                        }
                        Log.add("Shizuku user service bind failed: ${t.message}")
                    }
                }
            }
            val deadline = SystemClock.uptimeMillis() + BIND_TIMEOUT_MS
            while (binder == null && binding) {
                val left = deadline - SystemClock.uptimeMillis()
                if (left <= 0) break
                try {
                    lock.wait(left)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }

        val service = binder
        if (service == null) {
            lastFailure = if (lastFailure.isNotBlank()) lastFailure else "user service 未连接"
            Log.add("Shizuku user service unavailable: $lastFailure")
            return false
        }
        return try {
            val error = service.launchWx(userName, appId, path)
            if (error.isNullOrBlank()) {
                true
            } else {
                lastFailure = error
                Log.add("Shizuku user service launch failed: $error")
                synchronized(lock) { binder = null }
                false
            }
        } catch (t: Throwable) {
            lastFailure = "launch 异常: ${t.message}"
            Log.add("Shizuku user service launch failed: ${t.message}")
            synchronized(lock) { binder = null }
            false
        }
    }

    fun failure(): String = lastFailure
}
