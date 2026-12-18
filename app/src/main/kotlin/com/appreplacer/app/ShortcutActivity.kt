package com.appreplacer.app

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
        if (!Actions.launch(this, rule.targetKind, rule.targetValue)) {
            Toast.makeText(this, "快捷方式打不开这个去处", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
