# AppReplacer 3.0.0（release）测试报告（模拟器路线已取消）

- 日期：2026-12-18（UTC+8）
- 测试对象：`dist/elegantgeek-appreplacer-3.0.0-android.apk`（包名 `com.appreplacer.app`，versionName 3.0.0，versionCode 170）
- 最终结论：**未做真机验证（用户已取消模拟器路线）**。本轮改为「全量代码审核 + 静态审计 + 单测」；本文记录取消前的静态核查与模拟器尝试证据，不把静态核查冒充实机通过。

## 一、取消前的模拟器尝试记录

| 阶段 | 结果 | 证据 |
|---|---|---|
| 直接 `-no-accel` 启动 x86_64 AVD | 失败：`x86_64 emulation currently requires hardware acceleration!`（`/dev/kvm` 不存在，CPU 无 vmx/svm） | `/tmp/emulator-eg35.log`（已清理） |
| `ANDROID_I_WANT_MY_TCG=yes` + `-accel off` 启动 | 可启动，但 TCG 软件模拟极慢；两次实例 1 小时以上仍 `adb offline`，未到 `sys.boot_completed` | `test-evidence-3.0/boot-poll.log`、`boot-poll-2.log`、`stall-before-restart.txt`、`stall-second.txt` |
| 复制 AVD 到 /tmp（绕开 hpvs 文件系统 qemu 写锁 `Failed to get write lock`）并 `-show-kernel -wipe-data` | 内核日志推进到 `system_server` 启动（`adb device`），但 system_server 服务未就绪（`service check package/activity` → not found），等不到 `sys.boot_completed`；用户随后指令取消模拟器路线并关闭 emulator | 内核日志（已清理） |
| 最终 | 已杀掉全部 qemu/netsimd/adb 后台进程，删除 `/tmp/avd*` 与模拟器日志 | — |

## 二、APK 静态校验（已通过，证据 `test-evidence-3.0/00-apk-static-check.txt`、`01-release-static-audit.txt`）

| 项 | 实测值 |
|---|---|
| 包名 | `com.appreplacer.app` |
| versionCode / versionName | `170` / `3.0.0` |
| 应用名 | 替换应用 |
| 启动 Activity | `com.appreplacer.app.HomeActivity` |
| minSdk / targetSdk / compileSdk | 26 / 34 / 35 |
| APK SHA-256 | `18ed4159ac26cda5b5fd9b5676de976ad24215c5d76de3ac95b8cc9e2d5e265a` |
| 签名证书 SHA-256 | `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71` |
| debuggable | 否（release R8 产物） |
| MCP / 8765 残留 | dex 与 so 检索 `McpServer/McpService/McpBridge/8765/eglc-mcp` 命中 0 |
| 原生库 | 仅 `lib/arm64-v8a/libeglc_ffi.so`、`lib/armeabi-v7a/libeglc_ffi.so`，无 x86/x86_64（x86_64 模拟器需 NDK 翻译层运行） |

## 三、功能测试结果总表

| 功能 | 实测结果 | 归类 |
|---|---|---|
| 冷启动首页 / 规则 / 识别标记 / 诊断 / 设置 / 导出导入 / 检查更新 / 反馈 / 临时桌面 / 无障碍 / 使用情况 / 替换闭环 / 持久化 / 稳定性 | 模拟器未能启动到可用状态，未在设备上操作 | **未做真机验证（用户已取消模拟器路线）** |

## 四、环境侧已知约束（不是已复现 bug）

- 无 KVM、TCG 极慢导致本云电脑无法完成 Android 15 启动；无 Root、无 Shizuku 应用、无厂商 ROM 后台管理页。以上均属环境约束，本轮不再尝试。

## 五、后续

- 改用全量代码审核 + 静态审计 + 单测覆盖（304 项基线 → 321 项）完成 3.0.1 的缺陷定位、修复与正式版功能裁剪；详见 `REVIEW-3.0.1.md` 与 `CHANGELOG-3.0.1.md`。