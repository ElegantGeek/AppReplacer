## [2.27.1] - 2026-11-24

### 小米 / HyperOS 自动替换不触发

- 2.27.0 小米日志只有 `Engine started`、`Rule saved`、`Manual trigger`、`Mark submitted`，没有任何 `Hit` / `Skip` / `Launch failed`。
- 无障碍服务补订阅 `TYPE_WINDOWS_CHANGED`：HyperOS / Android 17 的桌面、最近任务和部分应用切换会以这个事件到达，旧版入口直接丢弃。
- 重新写前台包解析：`rootInActiveWindow` 为空时，继续找 focused / active window；再退到 UsageAccess 最近 10 秒前台包和上一次已知前台。读取不到前台不再直接判死。
- `TYPE_WINDOWS_CHANGED` 没有可靠事件包名时使用当前前台包；`TYPE_WINDOW_STATE_CHANGED` 仍优先使用事件包名。
- 增加 `A11y state/windows`（1.5 秒限流）、`Engine started (usage=…)`、`Manual launch ok/failed` 日志，便于区分没有事件、前台不符、目标启动失败。

### 图标比例

- 旧版绿色前景卡 500/1024、自适应前景主体 300/432，桌面显示像缩在黑色底板里的小贴纸。
- 新版绿色卡 800/1024、前景主体 416/432；两块薄荷绿后层只留约 5% 的边，前景成为绝对主体。
- 保留白色双向替换箭头和四角星，不复制参考项目的 `E` 字母；浅色 / 夜间两套资源和背景色不变。

### 测试与限制

- 97 项单测。
- 无 adb 真机，桌面遮罩、图标缓存和夜间切换未实测；小米日志需要用户下一次实测确认事件与 `Hit`。
