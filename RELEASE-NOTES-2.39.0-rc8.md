# Release Notes 2.39.0-rc8

基线：`2.39.0-rc7 / 165`。debug 的 MCP 改由前台服务托管，界面退到后台端口仍在。

## 变更

- 新增 debug 专属 `McpService`：`startForeground` + 常驻通知「MCP 监听中」，`START_STICKY`、`stopWithTask=false`，进程被系统回收后由服务重启拉回。
- `App.onCreate` 在 debug 下改为 `startForegroundService` 拉起 `McpService`，由服务的 `onCreate` 启动 `McpServer`。
- debug manifest 增加 `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS` 与 `specialUse` 服务声明；release manifest 无这些项。
- 通知渠道 `mcp-debug`，低优先级、不显示角标；点通知回到诊断页。
- `McpServer` 本身不变：`0.0.0.0:8765`、占用回退随机、单一地址卡片。

## 测试

221 项，0 失败 / 0 错误；`assembleDebug` / `assembleRelease` 通过。

## APK

| 包 | 字节 | SHA-256 |
|---|---:|---|
| debug | 2,554,698 | `69d561c20724cb17d56515c05c557752a805461651827b68eeea3efe0d41d543` |
| release | 1,369,282 | `28c661dd427de290a5ddec2e30e70d7837b57b17ea4f1b7765dc7db01bf7017f` |

- versionCode `166`，versionName `2.39.0-rc8`；证书 `91f8bb74…a5cc71` 未变。
- debug manifest 含 `McpService` 与前台服务权限；release manifest 0 处、dex 0 处、无 `MCP 监听中` / `8765`。

## 风险

- Android 13+ 未授予通知权限时前台服务仍运行，但通知不显示；在系统「应用信息 → 前台服务」可见。
- 部分厂商省电策略仍可能冻结服务，需在系统里给 AppReplacer 设「无限制」。
- 无真机：前台服务拉起、后台保活、被杀重启未上机验证。
