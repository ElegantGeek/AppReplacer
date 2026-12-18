package com.elegantgeek.appreplacer.engine

import com.elegantgeek.appreplacer.ActivityTarget
import com.elegantgeek.appreplacer.Mark
import com.elegantgeek.appreplacer.MarkMatch
import com.elegantgeek.appreplacer.Rule
import com.elegantgeek.appreplacer.TargetRules

/**
 * 替换应用的核心决策引擎。
 *
 * 这一版只做来源级单次触发：
 * 1. 来源应用 / 来源活动出现在前台；
 * 2. 取该来源下所有可用规则；
 * 3. 该来源下没有任何标记 -> 直接放行全部目标；
 * 4. 有标记 -> 当前页命中任意一个启用标记才放行全部目标，否则一拍都不跳；
 * 5. 放行后把这个来源下所有目标一起交给 Service。
 *
 * 触发后整组目标进入来源应用级锁：
 * - 目标 Activity / 目标应用仍在前台时，锁继续；
 * - 用户回到普通来源应用，哪怕是同一个来源页、或者来源应用里的另一个页面，
 *   锁仍然继续；
 * - 只有前台离开来源应用（切到别的应用）后，锁才释放。下次重新进入来源
 *   应用，才重新按来源 / 标记规则判断。
 * - 桌面来源例外：目标真正到前台过、用户按 Home 回到桌面后重新武装。
 *   桌面是常驻入口，不能一次替换后永远锁死；目标从未出现时仍保持锁，
 *   避免目标打不开时 20ms 循环反复拉起。
 *
 * 这里不再累计目标页停留时间，也不做“返回来源页后重新武装”。目标页看过
 * 多久都不影响本次锁；要把锁解掉，必须离开来源应用。
 */
class ReplacementEngine {

    companion object {
        /** 常驻前台的扫描节拍；不是事件补发，也不是重试间隔。 */
        const val INTERVAL_MS = 20L

        /**
         * 目标锁最长持有时长兜底：目标类名未知时保守长锁没有证据支撑，
         * 到点强制释放；同一前台 / 目标组合在前台包变化前不再立刻重锁。
         */
        const val TARGET_LOCK_TTL_MS = 1_500L
    }

    enum class Action {
        /** 放行整组目标。 */
        JUMP,

        /** 目标页仍在防重复锁定中。 */
        BLOCKED,

        /** 当前来源还没有满足触发条件。 */
        WAIT
    }

    /** 一个可执行目标的最小描述，只用于目标页防重复，不参与规则选择。 */
    data class TargetRef(
        val pkg: String?,
        val cls: String?
    )

    data class Outcome(
        val action: Action,
        val rules: List<Rule> = emptyList(),
        val pageKey: String? = null,
        val reason: String = "",
        val matchedMark: String? = null
    ) {
        /** 兼容只关心第一条规则的调用方。 */
        val rule: Rule? get() = rules.firstOrNull()
        val shouldJump: Boolean get() = action == Action.JUMP
    }

    /** 诊断日志里的会话快照；不参与引擎判断。 */
    data class SessionSnapshot(
        val sourcePkg: String,
        val targets: List<TargetRef>,
        val launchedAgoMs: Long
    )

    private data class Session(
        val sourcePkg: String,
        val targets: List<TargetRef>,
        val launchedAt: Long,
        var targetSeen: Boolean = false
    )

    /** TTL 释放后记下的组合；前台包不变前不立刻重新上锁。 */
    private data class ReleasedCombo(
        val sourcePkg: String,
        val targetsSig: String,
        val fgPkg: String
    )

    private var session: Session? = null
    private var releasedCombo: ReleasedCombo? = null

    /**
     * 当前前台页可以参与判断的全部规则，包含有标记和无标记规则。
     * 这里只按来源 / 目标边界过滤；标记是否命中由 [evaluate] 统一判断。
     */
    @Synchronized
    fun candidates(rules: List<Rule>, pkg: String, activityClass: String?): List<Rule> {
        if (pkg.isBlank()) return emptyList()
        return rules.filter { r ->
            r.enabled &&
                r.targetValue.isNotEmpty() &&
                (r.sourceKind == "app" || r.sourceKind == "activity") &&
                r.sourceValue.substringBefore("/") == pkg &&
                !TargetRules.isSameSourcePage(
                    "app", pkg, r.targetKind, r.targetValue, pkg
                )
        }
    }

    /** 来源页面的去重键；应用来源按应用算，活动来源按具体 Activity 算。 */
    fun pageKey(pkg: String, activityClass: String?): String =
        if (activityClass.isNullOrBlank()) pkg else "$pkg/$activityClass"

    @Synchronized
    fun hasSession(): Boolean = session != null

    @Synchronized
    fun snapshot(now: Long = System.currentTimeMillis()): SessionSnapshot? {
        val s = session ?: return null
        return SessionSnapshot(
            sourcePkg = s.sourcePkg,
            targets = s.targets,
            launchedAgoMs = (now - s.launchedAt).coerceAtLeast(0L)
        )
    }

    /** 一条可直接写进运行日志的会话摘要。 */
    @Synchronized
    fun snapshotSummary(now: Long = System.currentTimeMillis()): String {
        val s = session ?: return "none"
        val targets = s.targets.joinToString("|") { t ->
            "${t.pkg ?: "?"}/${t.cls ?: "?"}"
        }
        return "src=${s.sourcePkg}" +
            " age=${(now - s.launchedAt).coerceAtLeast(0L)}ms targets=$targets"
    }

    @Synchronized
    fun reset() {
        session = null
        releasedCombo = null
    }

    /**
     * 一组目标真正执行后建立来源应用级锁。调用方必须等这一组里的目标都
     * 尝试过再调用；只要有一个目标成功，就把整组目标都记下来，避免同包
     * 多目标里只锁到第一个。
     */
    @Synchronized
    fun onLaunch(
        sourcePkg: String,
        targets: List<TargetRef>,
        at: Long = System.currentTimeMillis()
    ) {
        val source = sourcePkg.substringBefore("/").trim()
        if (source.isEmpty() || targets.isEmpty()) return
        val normalized = targets.map {
            TargetRef(
                pkg = it.pkg?.trim()?.takeIf { p -> p.isNotEmpty() },
                cls = it.cls?.trim()?.takeIf { c -> c.isNotEmpty() }
            )
        }
        // 链接 / 小程序 / Shell 这类目标拿不到目标包名，无法靠前台包名判断
        // 是否已经离开。此时把来源包本身记为锁：来源应用在前台期间保持静默，
        // 切到别的应用后锁自然释放。
        val effective = if (normalized.any { it.pkg != null }) {
            normalized
        } else {
            listOf(TargetRef(source, null))
        }
        session = Session(
            sourcePkg = source,
            targets = effective,
            launchedAt = at
        )
    }

    /**
     * 来源级判断：
     * - 上一组目标仍在前台 -> 目标锁；
     * - 仍在来源应用内（包括来源页、来源应用的其他页面）-> 本次触发锁；
     * - 已离开来源应用 -> 释放锁，当前前台重新参与来源 / 标记判断。
     */
    @Synchronized
    fun evaluate(
        rules: List<Rule>,
        marks: List<Mark>,
        foregroundPkg: String,
        foregroundClass: String?,
        now: Long = System.currentTimeMillis(),
        sourceIsHome: Boolean = false,
        nodeHitIds: Set<String> = emptySet()
    ): Outcome {
        if (foregroundPkg.isBlank()) return Outcome(Action.WAIT, reason = "no-foreground")

        // TTL 释放后的冷却：同一前台包不立刻重锁，前台包变化才解除。
        releasedCombo?.let { rel ->
            if (rel.fgPkg == foregroundPkg) {
                return Outcome(Action.WAIT, reason = "ttl-cooldown")
            }
            releasedCombo = null
        }

        val current = session
        if (current != null) {
            if (isTargetForeground(current, foregroundPkg, foregroundClass)) {
                val age = now - current.launchedAt
                val unknownClass = current.targets.all { it.cls.isNullOrBlank() }
                if (unknownClass && age > TARGET_LOCK_TTL_MS) {
                    releasedCombo = ReleasedCombo(
                        current.sourcePkg,
                        targetsSignature(current.targets),
                        foregroundPkg
                    )
                    session = null
                    return Outcome(Action.BLOCKED, reason = "target-lock-ttl-release")
                }
                return Outcome(Action.BLOCKED, reason = "target-lock")
            }
            if (current.sourcePkg == foregroundPkg) {
                // 普通来源应用仍保持整次访问锁，避免用户返回来源页后被反复拉走。
                // 桌面来源不同：桌面本身就是常驻入口，目标真正出现过、用户按
                // Home 回到桌面后必须重新武装，否则一次替换后就永久 trigger-latched。
                if (!(sourceIsHome && current.targetSeen)) {
                    return Outcome(Action.BLOCKED, reason = "trigger-latched")
                }
                session = null
            } else {
                // 前台已经离开来源应用，本次来源访问的触发锁结束。
                session = null
            }
        }

        val candidates = candidates(rules, foregroundPkg, foregroundClass)
        if (candidates.isEmpty()) return Outcome(Action.WAIT, reason = "no-source-rule")

        // 活动页条件：只保留未限定活动页的规则，或当前前台 Activity 命中的规则。
        // 选中的活动页前台命中即生效，不再依赖控件标记。
        val activityRuleMatched = candidates.any { activityRuleHit(it, foregroundPkg, foregroundClass) }
        val eligible = candidates.filter { r ->
            activityPageIds(r).isEmpty() || activityRuleHit(r, foregroundPkg, foregroundClass)
        }
        if (eligible.isEmpty()) return Outcome(Action.WAIT, reason = "activity-not-matched")
        if (activityRuleMatched) {
            return jumpAll(eligible, foregroundPkg, foregroundClass, "jump-activity-matched")
        }

        val marked = eligible.filter { it.markIds.isNotEmpty() }
        if (marked.isNotEmpty()) {
            val hit = marked.firstNotNullOfOrNull { r ->
                r.markIds.firstOrNull { it in nodeHitIds }?.let { mark -> mark to r }
            }
            if (hit == null) return Outcome(Action.WAIT, reason = "marks-not-matched")
            return jumpAll(
                eligible, foregroundPkg, foregroundClass, "jump-marks-matched",
                matchedMark = hit.first
            )
        }
        // 规则没点选控件时：来源应用只要存在启用的控件，就按全部启用控件扫描；
        // 一颗启用控件都没有才走无标记直达。
        val sourceMarkIds = marks.asSequence()
            .filter { it.enabled && it.pkg == foregroundPkg && it.selector != null }
            .map { it.id }
            .distinct()
            .toList()
        if (sourceMarkIds.isEmpty()) {
            return jumpAll(eligible, foregroundPkg, foregroundClass, "jump-no-marks")
        }
        val autoHit = sourceMarkIds.firstOrNull { it in nodeHitIds }
            ?: return Outcome(Action.WAIT, reason = "marks-not-matched")
        return jumpAll(
            eligible, foregroundPkg, foregroundClass, "jump-marks-matched",
            matchedMark = autoHit
        )
    }

    private fun activityPageIds(r: Rule): List<String> {
        val legacy = if (r.sourceKind == "activity" && r.sourceValue.contains("/")) listOf(r.sourceValue) else emptyList()
        return (r.activityIds + legacy).filter { it.contains("/") }.distinct()
    }

    private fun activityRuleHit(r: Rule, pkg: String, cls: String?): Boolean {
        if (cls.isNullOrBlank()) return false
        return activityPageIds(r).any { ActivityTarget.matches(pkg, cls, it) }
    }

    private fun targetsSignature(targets: List<TargetRef>): String =
        targets.joinToString("|") { "${it.pkg ?: "?"}/${it.cls ?: "?"}" }

    private fun jumpAll(
        rules: List<Rule>,
        pkg: String,
        cls: String?,
        reason: String,
        matchedMark: String? = null
    ): Outcome = Outcome(
        action = Action.JUMP,
        rules = rules,
        pageKey = pageKey(pkg, cls),
        reason = reason,
        matchedMark = matchedMark
    )

    /**
     * 目标锁判断：
     * - 跨应用目标：只看包名，目标包仍在前台就锁；
     * - 同应用 Activity 目标：看 Activity 类名，目标页在前台才锁；
     * - 目标类名未上报时，同包也先锁住，避免把来源页当成已离开目标。
     */
    private fun isTargetForeground(s: Session, pkg: String, cls: String?): Boolean {
        for (target in s.targets) {
            val targetPkg = target.pkg ?: continue
            if (pkg != targetPkg) continue
            val targetClass = target.cls
            if (targetClass.isNullOrBlank()) {
                s.targetSeen = true
                return true
            }
            if (cls.isNullOrBlank()) {
                if (targetPkg == s.sourcePkg) continue
                s.targetSeen = true
                return true
            }
            if (ActivityTarget.matches(pkg, cls, "$pkg/$targetClass")) {
                s.targetSeen = true
                return true
            }
        }
        return false
    }

    private fun sourceMatches(rule: Rule, pkg: String, activityClass: String?): Boolean = when (rule.sourceKind) {
        "app" -> rule.sourceValue.substringBefore("/") == pkg
        "activity" -> !activityClass.isNullOrBlank() &&
            ActivityTarget.matches(pkg, activityClass, rule.sourceValue)
        else -> false
    }
}
