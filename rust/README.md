# EGLC Android Runtime 0.2.0

EGLC 0.10.0 的 Android JNI runtime：Rust 侧 `eglc-ffi` 把 `vendor/EGLC`（0.10.0）暴露成 `libeglc_ffi.so`，Java/Kotlin 侧统一走 `com.elegantgeek.eglc.EgLog`。本阶段交付 runtime 与 demo；发布包在 `EGLC/android/0.10.0/`，不改 AppReplacer 主工程。

导出契约：`EgLog.nativeExport(handle, hostName)` 的 `hostName` 由宿主传入，文件名固定为 `<hostName>-<YYYYMMDD>-<HHMMSS>.jsonl`；组件不硬编码 `EGLC`、`AppReplacer` 或任何宿主项目名。日志正文是 UTF-8 JSON Lines，不是 `.txt`。`exportBundle` 的 `logs.jsonl` 是日志正文，`environment.txt` / `scope.txt` 只是 support 元数据，不是日志。

- 组件：EGLC 0.10.0（`vendor/EGLC`，0.9.1 备份在 `vendor/EGLC-0.9.1`）
- runtime：`0.2.0`，versionCode `2`
- APK：`dist/eglc-runtime-0.2.0.apk`，1,605,216 字节，SHA-256 `5440c869dd5a1ab61a8e92f60e6fa85197267a36f98ea94016109b8295f69dc7`
- JNI 导出：18 个（见下表）

## 目录结构

```text
eglc-android/
├── Cargo.toml                  # workspace：eglc-ffi + smoke-010
├── Cargo.lock
├── .cargo/config.toml          # NDK 28.2 两个 linker + 16 KB 页对齐
├── eglc-ffi/
│   ├── Cargo.toml              # crate-type = ["cdylib"]
│   ├── build.rs                # 从 vendor/EGLC/Cargo.toml 读版本号
│   └── src/lib.rs              # 18 个 JNI 导出、句柄表、导出串行锁、catch_unwind
├── vendor/EGLC/                # EGLC 0.10.0，path 依赖，原样保留
├── vendor/EGLC-0.9.1/          # 升级前备份，只读保留
├── smoke-010/                  # 0.10.0 特性 smoke（Rust，可执行 + 单测）
├── demo/                       # AGP 9.3.1 Gradle 工程
│   ├── app/src/main/java/com/elegantgeek/eglc/EgLog.kt
│   ├── app/src/main/java/com/elegantgeek/eglc/demo/MainActivity.kt
│   ├── app/src/main/jniLibs/arm64-v8a/libeglc_ffi.so
│   ├── app/src/main/jniLibs/armeabi-v7a/libeglc_ffi.so
│   ├── keys/release.jks        # 从 AppReplacer native/keys 复制
│   └── keystore.properties     # 从 AppReplacer native/ 复制
├── host-smoke/                 # JDK17 + x86_64 .so 的 JNI 冒烟
├── dist/eglc-runtime-0.2.0.apk
├── REVIEW-0.10.0.md            # EGLC 0.10.0 外部宿主视角 review
├── REVIEW-0.10.0-probe.txt     # review 的 probe 原始输出
└── README.md
```

`vendor/EGLC` 不复制实现进宿主；`eglc-ffi` 只做边界转换。删除 `vendor/EGLC` 后 FFI 无法编译。

## JNI / Kotlin API 映射

Kotlin 侧是 `object EgLog`，native 方法全部 `@JvmStatic`，对应静态 JNI 符号。旧 `nativeOpen` 签名保留，新能力走 `nativeOpenV2` 与独立方法。

| Kotlin（`com.elegantgeek.eglc.EgLog`） | JNI 导出 | 成功返回 | 失败 |
|---|---|---|---|
| `nativeVersion(): String?` | `..._nativeVersion` | `"0.10.0"` | null |
| `nativeOpen(dir, appId, process, minLevel, maxAgeDays): Long` | `..._nativeOpen` | 句柄 `>= 1`（0.9.1 兼容：queue=0、budget 关闭、8 MiB/8 段） | `0`，错误进 `nativeLastError` |
| `nativeOpenV2(dir, appId, process, minLevel, maxAgeDays, queueCapacity, maxTotalBytes, appVersion, maxFileBytes, maxFiles): Long` | `..._nativeOpenV2` | 句柄 `>= 1` | `0`，错误进 `nativeLastError` |
| `nativeLastError(): String?` | `..._nativeLastError` | 最近一次错误文本（无错误为空串） | — |
| `nativeEvent(handle, action, phase, message, fieldsJson): String?` | `..._nativeEvent` | null | 错误文本 |
| `nativeDiag(handle, level, target, message, fieldsJson): String?` | `..._nativeDiag` | null | 错误文本 |
| `nativeQuery(handle, kind, minLevel, maxLevel, fromNs, toNs, actionPrefix, keyword, cursor, limit, order): String?` | `..._nativeQuery` | `Page::to_json()` 原文 | `{"error":"..."}` |
| `nativeQuerySession(handle, session, limit, order): String?` | `..._nativeQuerySession` | 会话精确过滤后的 Page JSON | `{"error":"..."}` |
| `nativeExport(handle, hostName): String?` | `..._nativeExport` | `{"path":"...","count":N}` | `{"error":"..."}` |
| `nativeExportBundle(handle, hostName, outDir, kind, minLevel, maxLevel, fromNs, toNs, actionPrefix, keyword, session, order): String?` | `..._nativeExportBundle` | `{"dir","logs","environment","scope","records"}` | `{"error":"..."}` |
| `nativeHealth(handle): String?` | `..._nativeHealth` | `{"queued","dropped","failed_writes","last_failure","last_failure_ns"}` | `{"error":"..."}` |
| `nativeEnvironment(handle): String?` | `..._nativeEnvironment` | 纯文本环境报告 | 错误文本 |
| `nativeStartSession(handle, label): String?` | `..._nativeStartSession` | `{"session":"s-...","label":"..."}` | `{"error":"..."}` |
| `nativeEndSession(handle): String?` | `..._nativeEndSession` | `{"session":"...","ended":true}` | 跨线程/无会话时 `{"error":"no active session on this thread..."}` |
| `nativeStats(handle): String?` | `..._nativeStats` | `{"records","bytes","segments","dropped","oldest_ns","newest_ns"}` | `{"error":"..."}` |
| `nativeFlush(handle): String?` | `..._nativeFlush` | null（已落盘） | 错误文本 |
| `nativeClear(handle, beforeNs): Long` | `..._nativeClear` | 删除的分段数 | `0`，错误进 `nativeLastError` |
| `nativeClose(handle)` | `..._nativeClose` | 空 | 错误进 `nativeLastError` |

Kotlin 便捷层还提供：

- `EgLog.open(context)`：默认 `app_id=context.packageName`、`dir=context.filesDir/eglc`、`process="main"`、`minLevel="info"`、`maxAgeDays=7`。
- `EgLog.openV2(context, ..., queueCapacity, maxTotalBytes, appVersion, maxFileBytes, maxFiles)`：传 0 时 queue 为同步写、`maxTotalBytes` 关闭预算、`maxFileBytes` 为 8 MiB、`maxFiles` 为 8；64 MiB 只是未显式构造 `Config` 时的默认值。
- `EgLog.event` / `diag` / `query` / `querySession` / `health` / `flush` / `environment` / `exportBundle` / `startSession` / `endSession` 的默认参数版本。

字符串枚举：level `trace/debug/info/warn/error/fatal`；phase `start/end/fail/info/none`；kind 空或 `all` = 两流，`event`，`diag`；order `oldest`（默认）/ `newest`；空字符串表示不限制。

### 0.10.0 配置映射

| 配置项 | JNI 参数 | FFI 处理 |
|---|---|---|
| `dir` | `dir` | 空串直接失败 |
| `app_id` / `process_tag` | `appId` / `process` | 空串回落 `app` / `main` |
| `app_version` | `appVersion` | 空串回落 `unknown`，写入 environment 的 `app:` 行 |
| `min_diag_level` | `minLevel` | 非法值返回错误，不静默降级 |
| `max_age_days` | `maxAgeDays` | 负数夹到 0 |
| `queue_capacity` | `queueCapacity` | 0 = 同步写；上限 65,536 |
| `max_total_bytes` | `maxTotalBytes` | 0 = 关闭预算（注意：不是「默认 64 MiB」） |
| `max_file_bytes` | `maxFileBytes` | <=0 取 8 MiB；核心再把下限钳到 4 KiB |
| `max_files` | `maxFiles` | <=0 取 8；核心钳到 >=1 |

边界约定：`fieldsJson` 为空时补 `"{}"`；`limit <= 0` 时取 200；时间戳 `<= 0` 视为不设边界。所有导出用 `catch_unwind` 包裹，panic 转成错误文本/0，不跨 FFI。句柄表是 `OnceLock<Mutex<HashMap<i64, Arc<Core>>>>`，`Core` 本身可跨线程共享。

Fatal 落盘：0.10.0 的 `diag(Fatal)` 走普通 writer（队列或同步缓冲），crash sink 只接 panic hook。宿主在写 Fatal 后、进程退出前必须调用 `nativeFlush`，否则最后一条可能停在 32 KiB 缓冲里随进程消失。

### 会话（0.10.0）

`nativeStartSession` / `nativeEndSession` 是线程本地能力：

- 同一个 Java 线程上 start 与 end 必须成对；Rust 侧用 `thread_local! { HashMap<handle, Vec<Session>> }` 保存守卫。
- 跨线程调用 end 返回 `{"error":"no active session on this thread; ..."}`，不会误关别的会话。
- `nativeClose` 只丢弃当前线程上该 handle 的会话；其他线程上未结束的会话要等线程退出时由 `Session::Drop` 写 `session.end`。
- 嵌套 start 按栈弹出，`endSession` 结束最近一个。

### 导出串行化（宿主侧规避）

EGLC 0.10.0 的 `unique_export_path` / `unique_dir_path` 是「exists 检查 + File::create」，同秒并发导出会撞名并互相截断（见 `REVIEW-0.10.0.md` P0-1）。FFI 在 `nativeExport` / `nativeExportBundle` 外层加了进程级 `Mutex`，同一进程内的并发导出被串行化；多进程必须使用不同的日志目录。

## ABI

| ABI | Rust target | .so 字节 | SHA-256（jniLibs 源文件） | APK 内长度（strip 后） |
|---|---|---|---|---|
| arm64-v8a | `aarch64-linux-android` (API 26) | 720,232 | `bce6e68b293be4f0ff57747019838498589ba241d3ce4a3d5cd60b55df0fe5d4` | 534,624 |
| armeabi-v7a | `armv7-linux-androideabi` (API 26) | 566,664 | `0beff3611edccf5bb4ff49fc4226e1a0474ea4748c3198bfdb035aebeb542197` | 406,696 |
| host smoke（不进 APK） | `x86_64-unknown-linux-gnu` | 679,592 | `7a71991dc1897b74bb7dfb0393b6f4d558bbaae4b2aeab8f6f62f40868ee0548` | — |

两个 Android `.so` 的 LOAD 段按 16 KB 对齐（`0x4000`），满足 Android 15+ 的 16 KB 页设备要求。APK 内由 AGP 自动 strip，包内长度分别为 534,624 / 406,696 字节。

APK 元数据（`aapt2 dump badging`）：

```text
package: name='com.elegantgeek.eglc.demo' versionCode='2' versionName='0.2.0'
targetSdkVersion:'34'
native-code: 'arm64-v8a' 'armeabi-v7a'
```

签名证书 SHA-256 `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`（与 AppReplacer `release.jks` / alias `appreplacer` 一致），`apksigner verify` 通过。

## 编译命令

环境：Rust 1.100.1、NDK `/home/user/Android/Sdk/ndk/28.2.13676358`、JDK17 `/home/user/jdk-17.0.13+11`、Android SDK 35。

```bash
cd /home/user/Doubao/chats/38457166113359362/eglc-android

# Android .so
cargo build --release --target aarch64-linux-android
cargo build --release --target armv7-linux-androideabi

cp target/aarch64-linux-android/release/libeglc_ffi.so \
   demo/app/src/main/jniLibs/arm64-v8a/
cp target/armv7-linux-androideabi/release/libeglc_ffi.so \
   demo/app/src/main/jniLibs/armeabi-v7a/

# host 冒烟用 .so
cargo build --release --target x86_64-unknown-linux-gnu

# APK
cd demo
JAVA_HOME=/home/user/jdk-17.0.13+11 \
ANDROID_HOME=/home/user/Android/Sdk \
ANDROID_SDK_ROOT=/home/user/Android/Sdk \
./gradlew assembleRelease

cp app/build/outputs/apk/release/app-release.apk ../dist/eglc-runtime-0.2.0.apk
```

`.cargo/config.toml` 固定：

```toml
[target.aarch64-linux-android]
linker = ".../aarch64-linux-android26-clang"
rustflags = ["-C", "link-arg=-Wl,-z,max-page-size=16384"]

[target.armv7-linux-androideabi]
linker = ".../armv7a-linux-androideabi26-clang"
rustflags = ["-C", "link-arg=-Wl,-z,max-page-size=16384"]
```

Gradle 工程：AGP 9.3.1（内置 Kotlin，不引 AndroidX）、Gradle wrapper 9.5.0、`minSdk 26` / `targetSdk 34` / `compileSdk 35`、`versionName 0.2.0` / `versionCode 2`、release 用 `keys/release.jks`（alias `appreplacer`）。

## 验收步骤

### 1. Rust 特性 smoke（6 项）

```bash
cargo run -p eglc010-smoke
```

实际输出（`smoke-010/out/smoke-010.txt`）：

```text
PASS queue_capacity=1024 write/flush/query — count=1 queued=0 dropped=0 failed_writes=0 writer=async
PASS session scope inside=3 outside=0 — session=s-18ecb16d831f2472-1 inside=3 outside=0 total_outside=1
PASS export_bundle three files + privacy — logs.jsonl/environment.txt/scope.txt present records=1 environment_no_content=true scope_no_keyword=true
PASS export_default same-second unique — unique=HostSmoke-20261130-102355.jsonl,HostSmoke-20261130-102355-2.jsonl count=1 both_exist=true
PASS log-bridge keeps error at min=info — min=info error_kept=1 level=error
PASS clear resets stats/query — removed=1 records_before=1 records=0 bytes=0 segments=0 query=0
SMOKE-010 PASS (6/6)
```

其中 log-bridge 另有一份单测：`cargo test -p eglc010-smoke log_bridge_keeps_error_at_info`。

### 2. host JNI 冒烟（Java）

```bash
rm -rf /tmp/eglc-smoke-010 host-smoke/out
mkdir -p host-smoke/out
/home/user/jdk-17.0.13+11/bin/javac -encoding UTF-8 -d host-smoke/out \
  host-smoke/src/com/elegantgeek/eglc/EgLog.java host-smoke/src/EgLogSmoke.java
/home/user/jdk-17.0.13+11/bin/java -cp host-smoke/out EgLogSmoke \
  "$PWD/target/x86_64-unknown-linux-gnu/release/libeglc_ffi.so"
```

实际输出摘要（`host-smoke/out/host-smoke.txt`）：

```text
nativeVersion = 0.10.0
nativeOpenV2 handle = 1
nativeDiag = ok
nativeFlush = ok
nativeHealth = {"queued":2,"dropped":0,"failed_writes":0,"last_failure":"none","last_failure_ns":0}
nativeStartSession = {"session":"s-18ecb0b008013dd0-1","label":"host-session"}
nativeQuerySession count = 4
crossThreadEndSession = {"error":"no active session on this thread; start and end must run on the same thread"}
nativeExportBundle = {"dir":".../HostSmoke-support-20261130-101021",...,"records":4}
bundle logs lines = 4 / records = 4
nativeStats after clear = {"records":0,"bytes":0,"segments":0,"dropped":0,"oldest_ns":0,"newest_ns":0}
nativeClose = ok
SMOKE PASS
```

### 3. demo 界面验证（安装 APK）

`dist/eglc-runtime-0.2.0.apk` 启动后：

1. 状态栏显示 `EGLC 0.10.0 · app 0.2.0`、handle、日志目录、ABI。
2. 点「写事件」「写诊断」各写一条，输出显示 `ok`。
3. 点「写 2 条带 session 的记录」：Rust 侧 start → 2 条 event → end，再按 session 查询，输出 `start/event A/event B/end` 与 `query by session` 的 4 条记录（session.start、A、B、session.end）。
4. 点「health」：异步 writer 下看到 `queued`、`dropped`、`last_failure`。
5. 点「environment」：看到 `EGLC 0.10.0 / app: AppReplacer 0.2.0 / process: main / host / os / pid` 与配置、stats。
6. 点「导出 support bundle」：输出 `dir`、`logs`、`environment`、`scope`、`records` 与目录内三个文件名。
7. 点「统计」→「清空」→ 再「统计」：records/bytes/segments 归零（dropped 是生命周期计数，不随 clear 归零，见 `REVIEW-0.10.0.md`）。

未上真机：本环境无 Android 设备/模拟器，APK 只做了 badging、签名、ABI、16 KB 对齐与内容校验，界面路径按代码与 host smoke 对齐。

## Android 接入步骤

1. 把两个 ABI 的 `libeglc_ffi.so` 放进宿主 `app/src/main/jniLibs/arm64-v8a/` 与 `armeabi-v7a/`。
2. 把 `EgLog.kt` 放进 `com/elegantgeek/eglc/`（JNI 类名固定为 `com.elegantgeek.eglc.EgLog`，不要改包名）。
3. 首次调用任意 `EgLog` 方法时 `System.loadLibrary("eglc_ffi")` 自动加载；也可在 `Application` 里先 `EgLog.nativeVersion()` 触发。
4. 在 `Application.onCreate` 或主 Activity 调 `EgLog.openV2(context, ...)`；默认目录是应用私有 `filesDir/eglc`，无需存储权限。
5. 写审计事件用 `EgLog.event(...)`；写诊断用 `EgLog.diag(...)`；会话用同线程的 `startSession` / `endSession`，查询用 `querySession`。
6. 支持包用 `EgLog.exportBundle(handle, hostName)`：产出 `logs.jsonl` + `environment.txt` + `scope.txt`，`scope.txt` 只写 `keyword_filter: true/false`，不写 keyword 原文。
7. 一个进程一个日志目录、一个线程一个 Core；多进程不要共用同一目录（0.10.0 的 retention 只保护自己的当前段，见 review P1-3）。
8. 审计关键路径建议 `queueCapacity = 0`（同步写），或异步模式下每次 flush 后检查 `health.dropped == 0`；`max_file_bytes` 设为 `max_total_bytes` 的 1/4 以内，避免单段超预算。
9. 宿主按需配置 `abiFilters`；`minSdk` 不低于 26（NDK API 26 链接）。

## 已知边界

- 0.10.0 的 `max_total_bytes` 是软预算：只按整段删除，active 段自身超预算时不会裁剪。demo 用 `32 MiB / 6 × 1 MiB` 是有意把单段压小。
- `max_file_bytes` 下限 4 KiB；单条记录最大 4 MiB payload，超大记录会让当前段超过 4 KiB，这是格式约束不是 bug。
- 队列满时 `event()` 返回成功但记录被丢弃（`dropped++`、`last_failure=queue_full`）。demo 用 1024 队列，正常操作看不到丢弃。
- `clear` 只清文件，不清 `dropped` / `failed_writes` 生命周期计数。
- session 是线程本地；进程被杀时 `session.end` 缺失，查询会看到只有 `session.start` 的悬空会话。
- `environment.txt` 含日志目录绝对路径；分享前按宿主隐私策略决定是否外发。
- FFI 的导出锁只覆盖同一进程；跨进程并发导出仍需各自独立目录。
- 本环境没有 Android 设备，APK 未做 `adb install` 与真机 UI 回归。

## 说明

- 未修改 `/home/user/Doubao/chats/38454121485677058/native`（AppReplacer 主工程 2.37.4/156）；仅复制 `release.jks` 与 `keystore.properties` 到 demo。
- `keystore.properties` 含明文密码，只用于本地 demo，不要随源码公开分发。
- 逻辑全部来自 `vendor/EGLC`（path 依赖）；`eglc-ffi` 只负责 JNI 参数转换、句柄注册、导出串行化与错误上报。
- `nativeVersion()` 的版本号由 `build.rs` 从 `vendor/EGLC/Cargo.toml` 注入；升级 EGLC 后重新编译即可同步。
- 0.9.1 备份保留在 `vendor/EGLC-0.9.1`，回退时替换 `vendor/EGLC` 并重编三个 target。
