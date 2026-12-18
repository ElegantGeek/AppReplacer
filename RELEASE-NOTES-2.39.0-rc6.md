# Release Notes 2.39.0-rc6

基线：`2.39.0-rc5 / 163`。只改 debug 的 MCP 绑定方式：`127.0.0.1` → `0.0.0.0`，Mesh / 局域网直接访问，不再需要 adb forward。release 不变。

## MCP

- `McpServer.start()` 改为 `ServerSocket(8765)`，绑定全部网卡；8765 被占用回退随机端口，日志写 `MCP: listening 0.0.0.0:<port>`。
- 新增 `McpServer.hosts()`：列出所有非回环、非链路本地 IPv4，逗号分隔，供卡片展示。
- 诊断页「MCP 连接」卡：第一行显示 `http://<mesh或局域网IP>:<port>/mcp`，第二行显示 `http://127.0.0.1:<port>/mcp`；删除 `adb forward` 行，脚注改为「debug 专属；绑定全部网卡，Mesh / 局域网可直接访问」。
- 其余不变：五个只读工具、请求计数、最近 method、端口 8765 优先。

## 安全边界

- debug 专属；端口无鉴权，绑定全部网卡意味着同一 Mesh / 局域网内任何设备都能读日志。release 不含此类、无端口、无符号。
- 仅测试用，正式包仍走诊断页导出。

## Native

EGLC 0.13.0 不变，四个 so 与 rc5 相同：

| 变体 | ABI | 源 so 字节 | SHA-256 |
|---|---|---:|---|
| release | arm64-v8a | 720,216 | `fcea0c9b38b27524146294379274799db557cc8e9e3d094829bf34913eea3751` |
| release | armeabi-v7a | 566,664 | `a652c00e4070d4bea1239ca713b32fda544f098be50e066228684cd4c87b45f2` |
| debug | arm64-v8a | 805,040 | `f283e0deca75e07ef9db106cea9ac8bb7f6847bbf902e139fb932cdbfa3f2172` |
| debug | armeabi-v7a | 630,724 | `eedf5df4510f783c30d07691b1045da5f658f1fbe11d36fb82832be1c01c35dc` |

## 测试

221 项，0 失败 / 0 错误 / 0 跳过；`assembleDebug` / `assembleRelease` 通过。

## APK

| 包 | 字节 | SHA-256 |
|---|---:|---|
| debug | 2,554,414 | `155031f9161f7e112a8ff7879673a1df92015ef238c7d5b89d65396a4a519d6c` |
| release | 1,369,282 | `d88678e6792e69fc1d69a11b7427d64a8043fb38503544a8e99557415c3baba2` |

- versionCode `164`，versionName `2.39.0-rc6`；release 证书 `91f8bb74…a5cc71` 未变。
- release dex 无 `MCP 连接`、无 `8765`、无 `McpServer`；release so 无 `nativeMcpHandle`、无工具名。

## 风险

- 无真机：`0.0.0.0` 绑定、Mesh 地址选择（多网卡时取第一个非回环 IPv4）、8765 占用回退未上机。
- 多网卡时卡片只显示第一个地址；若手机同时有 Wi-Fi 与 Mesh，可能显示 Wi-Fi 地址，Mesh 地址需在同网段内自行替换。
