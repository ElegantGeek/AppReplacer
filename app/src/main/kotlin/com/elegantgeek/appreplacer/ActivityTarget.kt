package com.elegantgeek.appreplacer

/**
 * 活动来源 / 活动目标的类名归一化。
 *
 * 规则里的格式是“包名/类名”，类名可能写成 `.MainActivity`、完整类名，
 * 也可能来自旧数据里的简写。这里只做纯字符串归一化，方便单测固定行为。
 */
object ActivityTarget {
    fun matches(pkg: String, actual: String, target: String): Boolean {
        if (pkg.isBlank() || actual.isBlank()) return false
        val targetPkg = target.substringBefore("/")
        if (targetPkg != pkg) return false
        val expected = target.substringAfter("/", "")
        if (expected.isBlank()) return false

        val actualFull = when {
            actual.startsWith(".") -> pkg + actual
            actual.startsWith(pkg) -> actual
            else -> actual
        }
        val expectedFull = when {
            expected.startsWith(".") -> pkg + expected
            expected.startsWith(pkg) -> expected
            else -> expected
        }
        return actualFull == expectedFull || actual == expected
    }
}
