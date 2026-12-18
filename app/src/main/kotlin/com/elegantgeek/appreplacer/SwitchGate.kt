package com.elegantgeek.appreplacer

/**
 * 同一规则的短去重。
 *
 * 转跳只由“来源应用在前台 + 标记命中”决定；这里不再维护桌面、目标包、
 * 回弹窗口等状态，避免把正常的再次进入源应用误判成需要冷却。
 * 只保留 250ms 同规则去重，防止同一页面连续的事件把目标重复拉起，
 * 同时给“按 Home 后马上回到来源”这种高频场景留出最短响应窗口。
 */
class SwitchGate {

    private companion object {
        const val SAME_RULE_DEBOUNCE_MS = 250L
    }

    private var lastRuleKey: String = ""
    private var lastLaunchAt: Long = 0L

    @Synchronized
    fun onLaunch(ruleKey: String, now: Long) {
        this.lastRuleKey = ruleKey
        this.lastLaunchAt = now
    }

    @Synchronized
    fun blocks(ruleKey: String, now: Long): Boolean {
        if (ruleKey.isEmpty() || ruleKey != lastRuleKey) return false
        return now - lastLaunchAt < SAME_RULE_DEBOUNCE_MS
    }

    @Synchronized
    fun clear() {
        lastRuleKey = ""
        lastLaunchAt = 0L
    }

    @Synchronized
    fun hasLaunch(): Boolean = lastRuleKey.isNotEmpty()
}
