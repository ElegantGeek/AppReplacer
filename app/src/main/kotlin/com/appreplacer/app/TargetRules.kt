package com.appreplacer.app

/**
 * 同包目标的边界：
 * - “整个应用 → 同一个应用”仍然拦，避免把已经在前台的应用再拉一次；
 * - “应用 → 同包里的另一个活动”允许，QQ → QQ 空间页就是这种；
 * - “活动 → 同一个活动”仍然拦，避免自己跳自己；
 * - 不同包一律允许。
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
        if (targetKind != "activity") return false
        if (targetValue.substringBefore("/") != sourcePkg) return false
        if (sourceKind != "activity") return false
        val targetClass = targetValue.substringAfter("/", "")
        val sourceClass = sourceValue.substringAfter("/", "")
        return targetClass.isNotEmpty() && targetClass == sourceClass
    }
}
