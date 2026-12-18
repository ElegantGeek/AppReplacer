# Release Notes 2.39.0-rc5

基线：`2.39.0-rc4 / 162`。两处变更：EGLC 日志内核 0.12.0 → 0.13.0；debug 诊断页新增「MCP 连接」入口。release 仍不带 MCP。

## EGLC 0.13.0

- 变更只在 `src/mcp.rs` 与 `src/bin/eglc-mcp.rs`：新增 `eglc::mcp::connect` / `Connect` 与 `eglc-mcp connect --dir <logs>`，一次输出 Claude Code 命令、Cursor deeplink、VS Code 安装链接和 `mcpServers` JSON。
- 核心 API、帧格式、导出格式、日志目录布局未变；`eglc-ffi` 源码未改，只随 vendor 重编。
- vendor：`eglc-android/vendor/EGLC` 换 0.13.0，旧版备份 `vendor/EGLC-0.12.0`。
- `Core.kt:525` `EGLC_VERSION = "0.13.0"`；两个 ABI 的 so 内 `strings` 均为 `EGLC 0.13.0`。

## MCP 连接（仅 debug）

- 端口优先固定 `8765`，被占用退回随机端口。
- 诊断页「运行日志」卡后新增「MCP 连接」卡：状态点、`监听中 / 未启动`、`http://127.0.0.1:<port>/mcp`、`adb forward tcp:<port> tcp:<port>`、五个只读工具、已处理请求数与最近 method；地址与转发命令均可复制。
- 状态经反射 `McpServer.info()` 读取；标题经 `McpServer.title()` 读取，字面量只存在于 debug 源集。
- release：dex 无 `MCP 连接`、无 `adb forward`、无 `8765`、无 `McpServer`；so 无 `nativeMcpHandle`、无工具名。

## Native

| 变体 | ABI | 源 so 字节 | SHA-256 | APK 内 strip 后 |
|---|---|---:|---|---:|
| release | arm64-v8a | 720,216 | `fcea0c9b38b27524146294379274799db557cc8e9e3d094829bf34913eea3751` | 534,624 |
| release | armeabi-v7a | 566,664 | `a652c00e4070d4bea1239ca713b32fda544f098be50e066228684cd4c87b45f2` | 406,696 |
| debug | arm64-v8a | 805,040 | `f283e0deca75e07ef9db106cea9ac8bb7f6847bbf902e139fb932cdbfa3f2172` | 605,656 |
| debug | armeabi-v7a | 630,724 | `eedf5df4510f783c30d07691b1045da5f658f1fbe11d36fb82832be1c01c35dc` | 460,160 |

四份 so 的 LOAD 段均 `Align 0x4000`。

## 测试

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`：221 项，0 失败 / 0 错误 / 0 跳过。

## APK

| 包 | 字节 | SHA-256 |
|---|---:|---|
| debug | 2,554,418 | `941f66a6aa60cdf7534758ddce2d27894a1758e00d175c0291a2f442a3ee0a35` |
| release | 1,369,282 | `b06c9558418ec3b805a922d0bc6931a1c309db7808accb3620199616ab3eb083` |

- package `com.appreplacer.app`，versionCode `163`，versionName `2.39.0-rc5`。
- release 证书 SHA-256 `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`，与 rc4 一致，可覆盖升级。

## 风险

- 无 Android 真机：MCP 卡的实际显示、`tools/list`、`triage`、8765 端口占用回退未上机；当前依据为 dex 字符串、JNI 符号、host 侧 API 签名。
- debug 的 MCP 端口无鉴权，只绑 `127.0.0.1`；同设备其它应用理论上可连。仅 debug 存在。
- EGLC 0.13.0 的 `connect` 面向桌面 `eglc-mcp` 二进制与日志目录，未接进 Android；App 内的「MCP 连接」卡对应的是本机 HTTP 端点。
