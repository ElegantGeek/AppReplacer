package com.elegantgeek.appreplacer

/**
 * 目标边界：只剩“应用 / 链接 / Intent / 快捷方式 / 命令”。
 * “整个应用 → 同一个应用”仍然拦，避免把已经在前台的应用再拉一次；
 * 活动页不再是目标类型，只作为来源侧的页面识别条件。
 */
object TargetRules {
    fun isSameSourcePage(
        sourceKind: String,
        sourceValue: String,
        targetKind: String,
        targetValue: String,
        sourcePkg: String
    ): Boolean {
        if (targetKind == "app") return targetValue == sourcePkg
        return false
    }
}
