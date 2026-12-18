package com.elegantgeek.appreplacer

import android.app.Activity
import android.os.Bundle
import android.widget.Toast

/**
 * 桌面快捷方式的落点。快捷方式只带 rule_id，实际去处从已保存的规则里取，
 * 不把 kind/value 暴露给外部调用者，避免任何应用塞一条 shell 命令进来。
 */
class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("rule_id").orEmpty()
        val rule = Store.rules(this).firstOrNull { it.id == id }
        if (rule == null || rule.targetValue.isBlank()) {
            Toast.makeText(this, "这条规则已不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        Log.add("Shortcut: ${rule.sourceValue} -> ${rule.targetValue}")
        val app = applicationContext
        val kind = rule.targetKind
        val value = rule.targetValue
        // 实际启动放在工作线程：cmd 目标最长等待 1.5s su，Shizuku 也要等待，
        // 不能在 onCreate 主线程同步阻塞。结果回主线程提示后立刻结束本 Activity。
        Thread({
            val ok = Actions.launch(app, kind, value)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!ok) {
                    Toast.makeText(app, "快捷方式打不开这个去处", Toast.LENGTH_SHORT).show()
                }
                finish()
            }
        }, "shortcut-launch").start()
    }
}
