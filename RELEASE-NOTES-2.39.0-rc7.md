# Release Notes 2.39.0-rc7

基线：`2.39.0-rc6 / 164`。debug 的 MCP 卡从两行地址收成一行：只显示一个地址，优先 Mesh 网段。

## 变更

- `McpServer.hosts()` 换成 `McpServer.endpoint()`：枚举非回环、非链路本地 IPv4，`10.144.144.0/24` 优先，其次第一个可达地址；无可用地址时回退 `127.0.0.1`。
- 诊断页「MCP 连接」卡只留一行 `http://<地址>:<port>/mcp` 与一个复制按钮；删除回环那一行。
- 脚注：「debug 专属；单一地址，Mesh 直连」。
- 绑定仍为 `0.0.0.0:8765`，占用回退随机；release 不变。

## 测试

221 项，0 失败 / 0 错误；`assembleDebug` / `assembleRelease` 通过。

## APK

| 包 | 字节 | SHA-256 |
|---|---:|---|
| debug | 2,554,414 | `47fed8d3d69f7287156f2fc657b6050b45d665d6366ccccad3179496de048b8d` |
| release | 1,369,282 | `c35af19e56e9e0f87663ecf22460710a38538fccea4620ead025ea03f0941649` |

- versionCode `165`，versionName `2.39.0-rc7`；证书 `91f8bb74…a5cc71` 未变。
- release dex 无 `MCP 连接` / `单一地址` / `McpServer` / `8765`；debug dex 含 `10.144.144.` 与 `单一地址`。

## 风险

- 无真机：多网卡下 Mesh 地址选择、8765 占用回退未上机。
- 若 Mesh 未启动，卡上显示 Wi-Fi 地址，属同一单一地址策略。
