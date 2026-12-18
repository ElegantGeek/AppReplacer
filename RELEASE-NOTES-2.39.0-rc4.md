# Release Notes 2.39.0-rc4

构建分叉：**debug 带 EGLC MCP，release 不带。**

## 变体

| 维度 | debug | release |
|---|---|---|
| 签名 | AGP debug 证书 | release 证书，SHA-256 `91f8bb74…a5cc71` |
| R8 / 资源压缩 | 关 | 开 |
| EGLC `mcp` | 开 | 关 |
| JNI 入口 | `Java_com_appreplacer_app_McpBridge_nativeMcpHandle` | 无 |
| 对外通道 | `127.0.0.1` 随机端口，`POST /mcp` JSON-RPC | 只有诊断页导出 |
| 包名 / 版本 | `com.appreplacer.app` / 2.39.0-rc4 (162) | 同左 |

## MCP

- 工具五个：`triage` / `query_logs` / `sessions` / `stats` / `share_logs`。
- 只读：不打开 Writer，不写索引，不执行 retention，可与宿主同时读 `<files>/eglc`。
- 启动写一行：`MCP: listening 127.0.0.1:<port>`。
- release 的 so 内无 `McpBridge` 符号、无工具名、不开端口。

## Native

| 变体 | ABI | 源 `libeglc_ffi.so` 字节 | SHA-256 | APK 内 strip 后 |
|---|---|---:|---|---:|
| release | arm64-v8a | 720,232 | `2f1db7e6bbf05aa2cbbac08b1a9fcf086837af73070a263733ef0fb43f75b56d` | 534,624 |
| release | armeabi-v7a | 566,664 | `13457522e312668a9d400dc23f8453b962bd096fbcb426928892665e557017c0` | 406,712 |
| debug | arm64-v8a | 805,040 | `17eb0da6e17440eabe6afdc38be489682455f82831f521c6ee3f75f81fa62c0f` | 605,656 |
| debug | armeabi-v7a | 630,724 | `632f01810ba6645a864872ea6d47bbb3e7da1091ac9c476fce2987f353701d06` | 460,144 |

四种组合的 LOAD 段均 `Align 0x4000`，满足 16KB 页要求。

## 测试

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`：221 项单测，0 失败、0 错误、0 跳过。

## APK

| 包 | 字节 | SHA-256 |
|---|---:|---|
| debug | 2,538,014 | `ed238a3a6972f746d224fa58f450481195c6db750a37276bdf6b543da2c51fb6` |
| release | 1,369,298 | `f264549a3b8cb4aee1c84714ddddbdd88ab89e6f7739cc473294c740bdc0168d` |

- package：`com.appreplacer.app`
- versionCode：162
- versionName：2.39.0-rc4
- targetSdkVersion：34
- native-code：`arm64-v8a`、`armeabi-v7a`
- release 证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`

## 风险

- debug 的 MCP 端口无鉴权，只绑 `127.0.0.1`；同一设备上的其它应用理论上可连。仅 debug 存在，release 无此端口。
- 无 Android 真机：MCP `tools/list` 与 `triage` 的实际返回、端口启动时序未上机验证；当前依据是 JNI 符号、so 内工具名、dex 内类名与 host 侧 API 签名。
- APK 内 `.so` 为 AGP strip 后产物，与 `jniLibs` 源文件字节数不同，符号与版本一致。
