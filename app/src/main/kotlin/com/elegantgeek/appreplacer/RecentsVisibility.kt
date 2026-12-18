package com.elegantgeek.appreplacer

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * “隐藏最近任务”只隐藏替换应用自己的任务卡片，不碰被替换应用。
 *
 * AppTask.setExcludeFromRecents 修改的是本应用任务根 Intent 的
 * FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS，不需要清目标任务、也不会重置目标返回栈。
 */
object RecentsVisibility {
    fun sync(activity: Activity) {
        if (Build.VERSION.SDK_INT < 21) return
        val manager = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val exclude = Store.hideRecents(activity)
        runCatching {
            // getAppTasks 只返回调用方应用自己的任务；逐个改根 Intent 的排除标记。
            manager.appTasks.forEach { it.setExcludeFromRecents(exclude) }
        }.onFailure {
            if (exclude) Log.add("Hide recents failed: ${it.message}")
        }
    }
}
