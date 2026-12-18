package com.elegantgeek.appreplacer

import android.content.Context

/**
 * 仅供 HomeActivity 通过反射调用的预览版配置导入导出桥。
 * 正式版 APK 不编译本文件与 ConfigTransfer，因此主工程里只保留字符串类名。
 */
object ConfigTransferFacade {
    @JvmStatic
    fun exportText(ctx: Context): String =
        ConfigTransfer.serialize(ConfigTransfer.snapshot(ctx))

    @JvmStatic
    fun defaultFileName(): String = ConfigTransfer.defaultFileName()

    /** 成功返回 null；失败返回用户可读的中文原因（解析失败或写入回滚失败）。 */
    @JvmStatic
    fun importText(ctx: Context, text: String): String? {
        val snapshot = ConfigTransfer.parse(text).getOrElse {
            return it.message ?: "配置无法解析"
        }
        return try {
            ConfigTransfer.apply(ctx, snapshot)
            null
        } catch (t: Throwable) {
            Log.add("Config import apply failed: ${t.message}")
            "写入配置失败，未改动现有数据"
        }
    }
}