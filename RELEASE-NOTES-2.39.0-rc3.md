# Release Notes 2.39.0-rc3

日志内核 EGLC 0.10.1 → 0.12.0，核心 API/帧格式/导出格式不变；0.12.0 的 share_logs 属 MCP 层，Android 不涉及。

## Native

| ABI | 源 `libeglc_ffi.so` 字节 | SHA-256 | APK 内 strip 后字节 |
|---|---:|---|---:|
| arm64-v8a | 720,216 | `0b9d04f7ec9b10c397d578851e3085e743109770eeafff40b846977266f70fb1` | 534,624 |
| armeabi-v7a | 566,664 | `c2ebe515a236e67d4bfa01ca96f32f1d8526b64dfcde9541c04de1f8c78d01e9` | 406,712 |

两个 `.so` 的 LOAD 段均按 16 KB 对齐（`Align 0x4000`）；`nm -D` 可见 `nativeOpenV2` / `nativeVersion`，`strings` 可见 `EGLC 0.12.0`，host JNI smoke 输出 `nativeVersion = 0.12.0`。

## 测试

`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`：221 项单测，0 失败、0 错误、0 跳过；debug/release 两个包构建成功。

## APK

| 包 | 字节 | SHA-256 |
|---|---:|---|
| `app/build/outputs/apk/debug/app-debug.apk` | 2,419,046 | `945ac9e55aa1d6af2d0e0f20793313be03859d50aaa056aa271c238988ae85ec` |
| `app/build/outputs/apk/release/app-release.apk` | 1,369,298 | `f178c69cada67f844ed06e525fdf415e2001207b2b86a89b7f4bd7c60c5928da` |

- package：`com.appreplacer.app`
- versionCode：161
- versionName：2.39.0-rc3
- targetSdkVersion：34
- native-code：`arm64-v8a`、`armeabi-v7a`
- release 证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`
- debug/release APK 内两 ABI 的 `.so` 条目尺寸一致：534,624 / 406,712 字节（AGP strip 后）
