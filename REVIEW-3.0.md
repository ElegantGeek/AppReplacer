# AppReplacer 只读评审报告（REVIEW-3.0）

- 评审时间：2026-12-18（UTC+8，Asia/Shanghai）
- 评审方式：只读代码 / 清单 / 资源 / 单测与云端私有云目录核对；**未运行 gradle 构建、未跑单测、未改工作副本任何文件、未写云端**。
- 重要说明：任务背景标注工作副本为 `2.39.0-rc11`（versionCode 169），但本次读到的构建脚本已是 `versionCode 170 / versionName 3.0.0`（见 `app/build.gradle.kts:20-21`），3.0 双通道改造正在同一工作副本上并行进行。本报告以**实际读到的内容**为准，行号为本次读取时点的位置；并行改动可能使部分行号漂移。
- 云端核对方式：`/dev/shm` 下 600 权限临时 netrc + `curl --netrc-file -L` 只读下载，用后已删除 netrc；未对云端做任何写操作。

---

## 一、总体结论与当前真实状态

### 1.1 结论摘要

1. 工程骨架完整：Kotlin + 原生 View，AIDL 通道、Shizuku 绑定、EGLC Rust 日志内核、双 ABI native 库齐备。**3.0 主体改造已落地**：release/preview 双 buildType、源码集由 debug 迁至 preview、MCP 改绑环回、更新按通道筛选、配置导出/导入（含格式版本、校验、回滚）均已在代码中。
2. 出包前必须处理：**1 个高风险凭证泄露**（已发布源码包内含签名口令，H1）；**1 个待验证的构建风险**（脚本未见 Kotlin 插件声明，B0）；若干中低风险的导出组件暴露、持久化兼容、下载校验、WebView 配置问题。
3. 文档普遍滞后：本地 README / DEVELOPMENT / 根 CHANGELOG 仍停留在 2.37.2–2.37.3 口径，EGR 配置包名与实际不符；云端 README 仍写 rc11/169。
4. 本次未运行构建，**不能确认编译/运行无阻断**；测试全绿结论来自历史发布说明，本次未复跑。

### 1.2 构建与清单实际值（证据）

| 项 | 实际值 | 证据 |
|---|---|---|
| namespace / applicationId | `com.appreplacer.app` | `app/build.gradle.kts:13,17` |
| versionCode / versionName | `170` / `3.0.0` | `app/build.gradle.kts:20-21` |
| minSdk / targetSdk / compileSdk | 26 / 34 / 35 | `app/build.gradle.kts:18-19,14` |
| Java / jvmTarget | 17 | `app/build.gradle.kts:77-79,82-86` |
| 发布签名 | `keys/release.jks`，alias `appreplacer`，口令取自 `keystore.properties` | `app/build.gradle.kts:24-31` |
| release 混淆/裁剪 | minify + shrinkResources 开启 | `app/build.gradle.kts:36-37` |
| preview 调试/混淆 | `debuggable=true`，minify/shrink 关闭，复用正式签名，applicationIdSuffix `.preview`，versionNameSuffix `-preview.1`，应用名 resValue 注入 | `app/build.gradle.kts:41-51` |
| 第三方依赖 | Shizuku `dev.rikka.shizuku:api:13.1.5`、`provider:13.1.5` | `app/build.gradle.kts:89-90` |
| 测试依赖 | JUnit `4.13.2`、Robolectric `4.14.1` | `app/build.gradle.kts:91-92` |
| 根工程名 | `ReplaceApp`，仅 `:app` | `settings.gradle.kts:16-17` |
| AGP 版本 | `com.android.application` `9.3.1`（apply false） | `build.gradle.kts:1-3` |
| Gradle wrapper | `9.5.0-all` | `gradle/wrapper/gradle-wrapper.properties` |

### 1.3 源集与产物现状

| 源集 | 内容 | 证据 |
|---|---|---|
| `app/src/main` | 全部业务 Kotlin（40+ 文件）、AIDL `IPrivilegedLauncher.aidl`、微信 Parcelable 协议类、资源、EGLC Kotlin 门面 `com.elegantgeek.eglc.EgLog`、`ConfigTransfer` 配置导出导入 | `app/src/main/kotlin/...`、`app/src/main/aidl/...` |
| `app/src/preview` | `McpBridge.kt` / `McpServer.kt` / `McpService.kt`、预览清单、arm64-v8a + armeabi-v7a `libeglc_ffi.so`（带 MCP） | `app/src/preview/kotlin/com/appreplacer/app/`、`app/src/preview/AndroidManifest.xml`、`app/src/preview/jniLibs/` |
| `app/src/release` | 仅双 ABI `libeglc_ffi.so`（**不含** MCP 符号，已 `nm -D` 核对） | `app/src/release/jniLibs/` |
| `app/src/test` | 25 个测试/夹具文件，合计 **295** 个 `@Test`（本次实测） | `app/src/test/kotlin/com/appreplacer/app/*.kt` |
| `app/src/previewTest` | 1 个文件 `McpInspectTest.kt`，**9** 个 `@Test` | `app/src/previewTest/kotlin/com/appreplacer/app/McpInspectTest.kt` |
| `app/src/debug` | **已不存在**（迁移完成） | `ls app/src/debug` 无此目录 |

### 1.4 Rust / 原生内核现状

- `rust/eglc-ffi`：cdylib `libeglc_ffi`，依赖 `eglc = path ../vendor/EGLC`、`jni 0.21`，feature `mcp = ["eglc/mcp"]`（`rust/eglc-ffi/Cargo.toml`）。
- `rust/vendor/EGLC`：版本 `0.13.0`（`rust/vendor/EGLC/meta/VERSION`、`rust/vendor/EGLC/Cargo.toml`）；`EgLog.kt` 所在 `Core.kt:525` `EGLC_VERSION = "0.13.0"`，与 vendor 一致。
- native 符号核对：preview arm64 so 含 `Java_com_appreplacer_app_McpBridge_nativeMcpHandle`；release arm64 so 无该符号（`nm -D` 仅见 `memcpy@LIBC` 未定义符号）；armeabi-v7a 预览 so 同样含 MCP 符号，release so 不含。

### 1.5 功能模块现状（对照源码）

| 模块 | 文件 | 现状 |
|---|---|---|
| 替换决策引擎 | `engine/ReplacementEngine.kt` | 纯 Kotlin 状态机；来源级整组放行、标记命中判断、目标锁/TTL 释放、桌面来源重新武装；公共方法 `@Synchronized` |
| 无障碍服务 | `SwapService.kt`（1310 行） | 前台观察、20ms 常驻 watcher（独立 HandlerThread）、规则/标记缓存、抓取会话避让、延迟重试、诊断去重 |
| MCP 端点 | `preview/McpServer.kt`、`McpService.kt`、`McpBridge.kt` | 环回 `127.0.0.1:8765`（占用时随机回环端口）；JSON-RPC 信封兜底；前台服务保活；native JNI 桥 |
| 规则/标记存储 | `Core.kt`（`Store`）、`Shortcuts.kt`（`ShortcutStore`）、`ActivityPageStore.kt` | SharedPreferences JSON 持久化；底层 JSON 无 schema 版本；解析失败回退空表 |
| 配置导出/导入 | `ConfigTransfer.kt`、`HomeActivity.kt:1440-1453,5935-6001,6338-6351` | 格式版本 `format=1`、内存校验、整体覆盖、旧值备份与异常回滚；快捷方式按目标包重绑失效态 |
| 更新检查 | `Update.kt` | 目录解析、通道筛选、冷却、流式下载、包名/版本名/签名校验；直链解析 |
| 抓取/悬浮窗 | `CaptureSession.kt`、`CaptureOverlay.kt`、`ActivityCaptureOverlay.kt`、`MarkOverlay.kt`、`DockView.kt` | 节点/活动页抓取、智能球、标记浮层、底栏 |
| 快捷方式 | `Shortcuts.kt`、`ShortcutAccess`、`WeChatWxaShortcut.kt`、`MiniPrograms.kt` | 桌面快捷方式读取/固定/启动、失效校验、微信免特权入口、小程序链接识别（旧规则兼容） |
| 特权启动 | `PrivilegeLaunch.kt`、`ShizukuIntentLauncher.kt`、`ShizukuLauncherService.kt`、`Actions.kt` | 普通 → Shizuku → Root 三级阶梯；AIDL 投递 Parcelable |
| 日志内核门面 | `eglc/EgLog.kt`、`Core.kt`（`Log`） | openV2、事件/诊断/查询/导出/健康度、内存缓存兜底、fatal 前 flush |
| 反馈 | `FeedbackActivity.kt` | 系统 WebView 加载 WPS 收集表单 |
| 诊断/权限 | `UsageAccess.kt`、`RecentsVisibility.kt`、`ActivityProbe.kt`、`WindowDiag.kt`、`NodeThrottle.kt`、`DiagDedup.kt` | UsageStats 探测、隐藏最近任务、探针、窗口/节流/去重诊断 |

---

## 二、Bug / 缺陷清单（按严重级别）

> 级别定义：**阻断**＝会导致出包/安装/核心链路不可用；**高**＝安全/凭证或数据丢失风险；**中**＝功能缺陷或兼容隐患，需修；**低**＝健壮性/一致性问题，可排期。
> 本次未运行构建与真机，“阻断”一栏为待验证项，未臆断为已发生。

### 2.1 汇总表

| 编号 | 级别 | 主题 | 位置 | 一句话结论 |
|---|---|---|---|---|
| B0 | 阻断（待验证） | Kotlin 插件声明缺失 | `build.gradle.kts:1-3`、`app/build.gradle.kts:3-5,82-86` | 脚本内未见 `kotlin-android` 插件，却使用 `kotlin {}` DSL 与全量 `.kt` 源码；能否编译需出包前核对 |
| H1 | 高 | 已发布源码包泄露签名凭证 | 云端 `versions/2.39.0-rc11/elegantgeek-appreplacer-src-2.39.0-rc11.tar.gz`（解压核对） | 包内含 `keystore.properties`（真实 store/key 口令，非占位符）与 `keys/` 目录；违反发布规范红线 |
| M1 | 中 | 底层持久化无 schema 版本、损坏即清空 | `Core.kt:478-496`、`Shortcuts.kt:137-147`、`ActivityPageStore.kt:19` | JSON 解析异常回退空列表，无版本字段、无原串备份；配置导入外层虽有 `format=1` 校验，底层存储损坏仍静默丢规则 |
| M2 | 中 | `ShortcutActivity` 导出且无权限保护 | `AndroidManifest.xml:70-74`、`ShortcutActivity.kt:14`、`HomeActivity.kt:2838` | 导出组件接收外部 `rule_id`，规则 id 为毫秒时间戳，同机其他应用可枚举触发已有规则目标 |
| M3 | 中 | 更新下载未做哈希/字节数校验 | `Update.kt:250-310,553-581` | 仅校验包名/版本名/签名，未比对 SHA-256 或 contentLength；签名是最后防线 |
| M4 | 中 | 反馈 WebView 开启 JS/存储与混合内容 | `FeedbackActivity.kt:113-121,36` | JS、DOM、DB 存储全开，混合内容兼容模式；表单 URL 硬编码 |
| L1 | 低 | 诊断集合跨线程非同步 | `SwapService.kt:113,139,143,148,336-343` | 普通 HashMap/HashSet 被主线程与 watch 线程共用，仅影响诊断去重 |
| L2 | 低 | MCP 环回后仍无本机应用级鉴权 | `preview/McpServer.kt:46,49,77,152-206` | LAN/Mesh 已不可达，但同机其他应用可连 `127.0.0.1:8765`，无 token/来源校验 |
| L3 | 低 | 服务通知文案与随机端口不一致 | `preview/McpService.kt:55`、`preview/McpServer.kt:49-50` | 通知写死 `127.0.0.1:8765`，端口被占用回退随机端口后通知未反映真实端口 |
| L4 | 低 | ProGuard 整类保留本包 | `proguard-rules.pro:1` | `-keep class com.appreplacer.app.** { *; }` 过宽，release 混淆/瘦身收益有限 |
| L5 | 低 | 安装包版本名严格相等拦截 | `Update.kt:558-559` | 跨通道覆盖安装被拦（预期）；同通道改 versionName 需注意 |
| L6 | 低 | 预览版本号比较为非正式 semver | `Update.kt:404-420` | 预发布序号借最后一个数字段参与比较，非点分/多段后缀可能误排；现有用例仅覆盖 `.1` vs `.2` |
| L7 | 低 | 引擎/服务并发现状备查 | `ReplacementEngine.kt` 多处 `@Synchronized`、`SwapService.kt:966` | 未见死锁/竞态证据；`pendingMarkAttempts` 仅主线程写 |
| L8 | 低 | 失败分类落盘但不参与冷却 | `Update.kt:107-117` | 冷却判断只用时间戳，failureKind 仅写日志；设计如此，备查 |
| L9 | 低 | 旧版 `startActivityForResult/onActivityResult` | `HomeActivity.kt:5943,5957,6338` | 已弃用 API；当前功能可用，建议后续迁移 Activity Result API |
| L10 | 低 | 残留 debug 构建产物 | `app/build/intermediates/built_in_kotlinc/debug/`、`app/build/test-results/testDebugUnitTest/` | 旧 debug 变体编译/测试残留；`build/` 已在 `.gitignore:5`，出包前 clean 即可 |

### 2.2 详情

#### B0（阻断，待验证）Kotlin 插件声明缺失
- **证据**：根 `build.gradle.kts:1-3` 仅 `id("com.android.application") version "9.3.1" apply false`；`app/build.gradle.kts:3-5` plugins 块只有 `com.android.application`；而同文件 `:82-86` 使用 `kotlin { compilerOptions { jvmTarget = ... } }` DSL，工程源码全部为 `.kt`。
- **影响**：若 Kotlin Gradle 插件未在别处（init 脚本/环境）提供，`.kt` 不参与编译、`kotlin {}` 扩展无法解析，release/preview 两变体均构建失败。
- **建议修法**：出包前在根 `build.gradle.kts` 声明 `org.jetbrains.kotlin.android` 插件版本并在 app 模块应用；确认 AGP 9.3.1、Gradle 9.5.0 与 Kotlin 版本兼容。本次按约束未运行 gradle，**该项目前为未验证状态**。

#### H1（高）已发布源码包泄露签名凭证
- **证据**：下载云端 `versions/2.39.0-rc11/elegantgeek-appreplacer-src-2.39.0-rc11.tar.gz`（2,881,510 字节）解压核对：
  - 包内含 `keystore.properties`；`storePassword` / `keyPassword` 两个字段均为**真实值**（非 `replace_with_` 占位符；报告不复述口令）。
  - 包内含 `keys/` 目录；解压后 `keys/` 为空，未发现 `.jks` / `.keystore` 实体文件。
- **对照规范**：`RELEASE.md:31`（口令/keystore 永不进源码包/云端/文档）、`RELEASE.md:164`（源码包排除 `keys/`、`keystore.properties`）、`RELEASE.md:210`（发布红线）。工作副本 `.gitignore:1-4` 已列出 `keystore.properties`、`keys/`、`*.jks`、`*.keystore`，但打包 tar.gz 流程未排除它们。
- **影响**：持有源码包的人可拿到正式签名口令，存在伪造覆盖安装包风险；正式证书一旦泄露需评估轮换。
- **建议修法**：
  1. 重新打包 3.0 源码包，清单自检不含 `keystore.properties`、`keys/`、`*.jks`、`*.keystore`；
  2. 评估已泄露 store/key 口令是否需要更换证书（更换受 `RELEASE.md:210` “不换签名证书”红线约束，需先决策）；
  3. 核查 GitHub 公开仓库历史是否曾跟踪凭证；
  4. 打包脚本增加“解压后检索真实口令/账号命中数为 0”的强制自检（对应 `RELEASE.md:167-169`）。

#### M1（中）底层持久化无 schema 版本、损坏即清空
- **证据**：`Core.kt:478-486`（`Store.rules`）、`:488-496`（`Store.marks`）、`Shortcuts.kt:137-147`（`ShortcutStore.load`）、`ActivityPageStore.kt:19`（`load`）在 JSON 解析 `catch` 后返回空列表；底层存储 JSON 内无 schema/version 字段，无原串备份。`ConfigTransfer.kt:113-146` 导入侧已有 `format=1` 结构校验与 `apply()` 备份/回滚（`ConfigTransfer.kt:223-259`），但不防底层存储文件自身损坏。
- **影响**：SharedPreferences 内 JSON 一旦损坏（写盘中断、版本错配、磁盘异常），界面直接看不到已有规则/标记/快捷方式，且无恢复线索；导入坏包被外层校验拦下（好），但日常存储损坏仍静默丢数据。
- **建议修法**：底层 JSON 加版本字段；解析失败时先保留原串到备份键再回退空表；复用 `ConfigTransfer` 的备份思路到日常写入路径；补损坏恢复单测。

#### M2（中）`ShortcutActivity` 导出且无权限保护
- **证据**：`AndroidManifest.xml:70-74` `android:exported="true"`，无 intent-filter、无 `android:permission`；`ShortcutActivity.kt:14` 直接读外部传入 `rule_id` 并从本地规则解析目标；规则 id 生成于 `HomeActivity.kt:2838`，为 `System.currentTimeMillis().toString()` 毫秒时间戳。
- **影响**：同机其他应用可拉起该 Activity，枚举时间戳猜测 `rule_id`，间接触发已有规则配置的目标（拉起应用/活动/链接/命令等）。目标取值来自本地存储，不接受外部直接注入，但暴露面不应存在。
- **建议修法**：评估改为 `exported="false"`（桌面快捷方式由系统内部派发）；如必须导出，校验调用来源/加签名级权限，并改用不可枚举的随机 id。

#### M3（中）更新下载未做哈希/字节数校验
- **证据**：`Update.kt:250-310` 流式下载；`verifyApk`（`:553-581`）只校验包名（`:557`）、版本名（`:558-559`）、签名摘要（`:563-581`）；未比对 SHA-256 或 `contentLengthLong` 与实际字节数。
- **影响**：直链/CDN 被劫持时，签名一致是最后防线；截断/替换包只能靠安装器与签名拦截，缺少事前摘要校验。
- **建议修法**：记录响应 contentLength，下载后比对字节数；如云端提供摘要，增加 SHA-256 校验失败即删包。

#### M4（中）反馈 WebView 开启 JS/存储与混合内容
- **证据**：`FeedbackActivity.kt:113-121` `javaScriptEnabled=true`、`domStorageEnabled=true`、`databaseEnabled=true`、`mixedContentMode=MIXED_CONTENT_COMPATIBILITY_MODE`；表单 URL 硬编码于 `:36`。未见 `addJavascriptInterface`（好）。
- **影响**：https 页面允许加载 http 子资源；JS 全开扩大了表单页被注入后的影响面。
- **建议修法**：混合内容改 `NEVER`；确认表单 URL 白名单；复核 WebView 是否需要 DB 存储。

#### L1（低）诊断集合跨线程非同步
- **证据**：`SwapService.kt:113` `seenA11yKeys`、`:139` `focusLogAtByKey`、`:143` `diagOnce`、`:148` `usageDiagSigByPkg` 为普通 `HashSet/HashMap`；`watchOnce` 跑在独立 HandlerThread（`:336-343`），无障碍回调在主线程，二者都会触碰这些集合。
- **影响**：仅诊断去重可能漏判/重复写日志，不影响替换判定。
- **建议修法**：改 `ConcurrentHashMap` 或把诊断写盘收敛到单线程。

#### L2（低）MCP 环回后仍无本机应用级鉴权
- **证据**：`preview/McpServer.kt:46,49,77` 已绑定 `127.0.0.1`；`handle`（`:152-206`）只校验 `POST /mcp` 与 1MB body 上限，无 token、无来源包校验。
- **影响**：Mesh/局域网已不可达（符合 `RELEASE.md:55,208`）；但同机其他应用仍可连接环回端口调用 native 只读日志工具，读取前台包名、页面文字等诊断信息。
- **建议修法**：按产品需要决定是否加本机令牌（如启动时生成随机 token 写入设置卡展示）；至少在文档中注明环回面。

#### L3（低）服务通知文案与随机端口不一致
- **证据**：`preview/McpService.kt:55` 通知文案写死 `仅监听 127.0.0.1:8765`；`preview/McpServer.kt:49-50` 在 8765 占用时回退随机端口。
- **影响**：回退端口后通知展示的端口与实际不符，排障误导。
- **建议修法**：通知文案从 `info()` 读取真实端口。

#### L4（低）ProGuard 整类保留本包
- **证据**：`proguard-rules.pro:1` `-keep class com.appreplacer.app.** { *; }`。
- **影响**：release minify 对本包类成员的裁剪/混淆基本失效，包体与混淆收益有限；R8 仍可裁未引用成员，但保留面偏宽。
- **建议修法**：复核仅保留 JNI 门面、AIDL/Parcelable、反射入口，其余交给 R8。

#### L5（低）安装包版本名严格相等拦截
- **证据**：`Update.kt:558-559` 要求 `archive.versionName == release.versionName`。
- **影响**：跨通道覆盖安装会被拦截（预期行为）；同一通道内若 versionName 变化需注意校验口径。

#### L6（低）预览版本号比较为非正式 semver
- **证据**：`Update.kt:419-420` `versionParts` 只取数字段，`-preview.N` 中的 N 借最后一个数字段参与 `compareVersion`（`:404-417`）；`UpdateChannelTest.kt:63-65` 仅覆盖 `3.0.0-preview.2` vs `.1`。
- **影响**：非点分预发布后缀、多段预发布标识、序号 ≥10 与补丁位混用等边界可能误排；当前预览通道内 `.N` 单段场景可用。
- **建议修法**：实现标准 semver 预发布段比较（major.minor.patch-pre.N），补多段/两位序号用例。

#### L7（低）引擎/服务并发现状备查
- **证据**：`ReplacementEngine.kt` 公共方法均 `@Synchronized`；`SwapService.launchRule` `@Synchronized`（`:966`）；`pendingMarkAttempts`（`:160`）仅主线程写。
- **影响**：本次未发现死锁/竞态证据，记录备查。

#### L8（低）失败分类落盘但不参与冷却
- **证据**：`shouldCheckOnLaunch`（`Update.kt:107-117`）只用成功/失败时间戳，`KEY_FAILURE_KIND`（`:101`）仅落盘日志。
- **影响**：设计如此；备查。

#### L9（低）旧版 `startActivityForResult/onActivityResult`
- **证据**：`HomeActivity.kt:5943,5957` 发起文档选择，`:6338` 重写 `onActivityResult` 分发导出/导入回调。
- **影响**：API 已弃用，当前功能可用；建议后续迁移 Activity Result API。

#### L10（低）残留 debug 构建产物
- **证据**：`app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/`、`app/build/test-results/testDebugUnitTest/` 仍为旧 debug 变体产物；`build/` 已在 `.gitignore:5`。
- **建议修法**：出包前 `clean` 一次，避免旧类/旧结果混入产物。

---

## 三、文档漂移清单

> “文档写的” vs “实际是什么”。本地文档：`README.md`、`DEVELOPMENT.md`、`CHANGELOG.md`、`RELEASE-NOTES-2.39.0-rc*.md`；云端：`/webdav/README.md`、`/webdav/versions/2.39.0-rc11/CHANGELOG-2.39.0-rc11.md`（已下载比对）。

| 编号 | 位置 | 文档写的 | 实际是什么 | 核对证据 |
|---|---|---|---|---|
| D1 | 本地 `README.md:6` | 版本 `2.37.2（code 154）` | 构建脚本 `versionCode 170 / versionName 3.0.0` | `app/build.gradle.kts:20-21` |
| D2 | 云端源码包内 `README.md:6`（tarball 解压） | 版本 `2.37.2（code 154）`；且 `:8` 自称 `keystore.properties` 与 `keys/` 不进源码包 | 包内代码为 169/2.39.0-rc11 口径；**`keystore.properties` 与 `keys/` 实际被打入包内**（见 H1） | 云端 tarball 解压清单；`README.md:8` 原文 |
| D3 | `DEVELOPMENT.md:5` 基线；`§8.3 :863-864` | 基线 `2.37.2 / 154`；§8.3 仍写本轮 `2.36.4 / versionCode 147` | 实际 `170 / 3.0.0`；§8.3 构建发布口径停留在 2.36.4 | `DEVELOPMENT.md:5,863-864`；`app/build.gradle.kts:20-21` |
| D4 | 根 `CHANGELOG.md` | 头部最新条目为 `2.37.3`（文件头） | 缺 `2.38.0` → `3.0.0` 全部条目；云端 `CHANGELOG-2.39.0-rc11.md` 与本地 `RELEASE-NOTES-2.39.0-rc11.md` 内容一致，但未并入根 CHANGELOG | `CHANGELOG.md` 文件头；云端 `versions/2.39.0-rc11/CHANGELOG-2.39.0-rc11.md` 下载比对 |
| D5 | 本地 `README.md:9,12` | 临时桌面入口放在“设置卡『快捷方式』区” | 2.37.3 起该入口已移到诊断页权限区 | `CHANGELOG.md` 2.37.3 条目；云端 README 2.37.3 条目；`HomeActivity.kt:1400` 注释“隐藏最近任务与临时桌面已移到诊断页权限区” |
| D6 | EGR 配置 `egr/references/projects/appreplacer.yaml:23` | `identity: com.elegantgeek.appreplacer` | 实际 namespace/applicationId 为 `com.appreplacer.app`；`RELEASE.md:15` 要求 identity 写 `com.appreplacer.app` | EGR yaml 原文；`app/build.gradle.kts:13,17`；`RELEASE.md:15` |
| D7 | 云端 `README.md` rc4 / rc6 条目 | rc4 称 debug 独享 `127.0.0.1` 端口；rc6 条目未在 README 补记地址变更 | rc6 起改绑 `0.0.0.0`（`RELEASE-NOTES-2.39.0-rc6.md:3`）；当前工作副本已改回 `127.0.0.1`（`preview/McpServer.kt:46,77`）。云端历史条目未记录两次绑定地址变化 | 云端 README rc4 条；`RELEASE-NOTES-2.39.0-rc6.md:3`；`McpServer.kt` |
| D8 | 云端 `README.md` 2.38.0 条目 | 日志导出从 TXT 切换为 JSON Lines，文件名 `AppReplacer-<YYYYMMDD>-<HHMMSS>.jsonl` | 当前 `exportLog()` 仍导出 TXT：`替换应用-日志-*.txt`，写 Downloads/替换应用/ | `HomeActivity.kt:6195-6250`；云端 README 2.38.0 条 |
| D9 | 本地 `README.md:96,97,109` | 微信/支付宝小程序仍列为替换目标类型 | 新建规则不再产生 `wxmp`/`alimp` 类型，仅作旧规则兼容读取；小程序走识别页快捷方式 | `Core.kt:455-458`（旧规则兼容标签）；rc10 说明 |
| D10 | 本地 `RELEASE-NOTES-2.39.0-rc11.md` vs 云端 `CHANGELOG-2.39.0-rc11.md` | 命名不一致：本地 `RELEASE-NOTES-*`，云端 `CHANGELOG-*`，内容相同 | `RELEASE.md:95,103-104` 要求本版说明统一命名 `CHANGELOG-<versionName>.md` | 两文件下载比对；`RELEASE.md` §5 |
| D11 | 云端 `/webdav/README.md:5-6` | 最新版本 `2.39.0-rc11`（versionCode 169） | 工作副本已到 `3.0.0 / 170`；云端 README 未更新（3.0 尚未发布，属预期内滞后，发布时需同步） | 云端 README 原文；`app/build.gradle.kts:20-21` |
| D12 | 云端 README“目录与云盘约定 / 校验方式” | 源码包排除签名、构建产物；校验两列 | 2.39.0-rc11 源码包实际未排除 `keystore.properties`/`keys/`（H1）；云端 `SHA256SUMS-2.39.0-rc11.txt` 格式本次未逐行复核 | 云端 tarball 解压清单；`RELEASE.md:136-152` |

补充核对：
- 云端 `versions/` 目录当前仅 `2.39.0-rc11/`（PROPFIND `Depth:1` 仅返回该子目录），内含 APK、debug APK、源码包、CHANGELOG、`SHA256SUMS-2.39.0-rc11.txt` 共 5 件。
- 本地根目录无 `CHANGELOG-2.39.0-rc11.md`（云端版本目录内有）；本地 `RELEASE-NOTES-2.39.0-rc3…rc11.md` 共 9 份。
- 云端 README 未见 GitHub 仓库/Release 链接（`RELEASE.md:131,199,211` 要求 README 含 GitHub 入口与两个 Release 链接）；3.0 发布时需补。
- 测试数量口径：云端 README 与 rc11 说明称“282 项全绿”；本次实测 main 测试 295 个 `@Test`、previewTest 9 个，差额为迁移期间新增用例（`ConfigTransferTest` 10、`UpdateChannelTest` 12 等），未复跑执行。

---

## 四、安全与凭证问题

### 4.1 凭证泄露（高，详见 H1）

- 已发布源码包内含 `keystore.properties`，两个口令字段为真实值（报告不复述）；`keys/` 目录随包发布但为空，无 `.jks`/`.keystore` 实体。
- 工作副本 `.gitignore:1-4` 已排除 `keystore.properties`、`keys/`、`*.jks`、`*.keystore`；但 tar.gz 打包流程未生效。当前工作副本无 `.git` 目录，无法核对 Git 历史是否曾跟踪凭证。
- 本地 `keys/release.jks`（2,138 字节）存在于工作副本；`keystore.properties`（52 字节）在工作副本内。二者按规范**不得**进源码包/云端/GitHub 公开仓库。
- 未做全量检索：口令是否出现在其他云端文件、文档或历史产物中，本次未覆盖（见第六节未验证项）。

### 4.2 组件导出与权限（Manifest 核对）

| 组件 | 导出 | 保护措施 | 证据 | 评估 |
|---|---|---|---|---|
| `HomeActivity` | true | LAUNCHER / HOME intent-filter | `AndroidManifest.xml:40-56` | 桌面入口，正常 |
| `PinRequestActivity` | true | `CONFIRM_PIN_SHORTCUT` 系统动作过滤 | `AndroidManifest.xml:58-68` | 系统快捷方式确认，正常 |
| `ShortcutActivity` | true | **无 permission、无 intent-filter** | `AndroidManifest.xml:70-74` | 见 M2，应收敛导出 |
| `FeedbackActivity` | false | — | `AndroidManifest.xml:76-81` | 正常 |
| `SwapService`（无障碍） | true | `BIND_ACCESSIBILITY_SERVICE` 权限 | `AndroidManifest.xml:83-94` | 无障碍服务标准声明 |
| `ShizukuProvider` | true | `INTERACT_ACROSS_USERS_FULL` 权限 | `AndroidManifest.xml:97-103` | Shizuku 标准 |
| `UpdateFileProvider` | false | `grantUriPermissions`，路径穿越防护 | `AndroidManifest.xml:106-110`；`UpdateFileProvider.kt:18-29` | 见 4.3 |

### 4.3 文件提供器防护

- `UpdateFileProvider.openFile`（`UpdateFileProvider.kt:18-29`）：只读模式校验、文件名 `update-[0-9A-Za-z._-]+\\.apk` 白名单、`canonicalFile` 后校验父目录等于 `filesDir/updates`，拒绝 `query/insert/delete/update`（`:33-52`）。路径穿越防护到位。

### 4.4 网络与 WebView

- Manifest 声明 `INTERNET`（`AndroidManifest.xml:6`）；未配置 `usesCleartextTraffic` / `networkSecurityConfig`，targetSdk 34 默认禁明文。
- MCP 走 `http://127.0.0.1`（环回，豁免明文策略）；`preview/McpServer.kt:82` `endpoint()` 固定回环地址。
- 反馈 WebView：JS/DOM/DB 存储全开、混合内容兼容模式（`FeedbackActivity.kt:113-121`），见 M4；未发现 `addJavascriptInterface`。
- 更新源硬编码于 `Update.kt:83-86`（分享 URL/key/pwd）；下载直链由更新服务解析（`:468-486`）。

### 4.5 敏感数据面

- 规则/标记/快捷方式/活动页记录存于本机 SharedPreferences（`Core.kt:469-521`、`Shortcuts.kt:135-153`、`ActivityPageStore.kt`）；日志由 EGLC 写 `filesDir/eglc`。
- 配置导出：`ConfigTransfer.serialize()` 产出 JSON（`ConfigTransfer.kt:72-100`），经系统文档选择器 `ACTION_CREATE_DOCUMENT` 落盘（`HomeActivity.kt:5935-5948`）；内容含规则/标记/快捷方式/活动页文本与偏好，**未加密、未设口令**，依赖文件系统权限；导入前内存校验、失败不改现有数据（`ConfigTransfer.kt:113-146`、`HomeActivity.kt:5979-6001`）。
- 现有“日志导出”仅运行日志（`HomeActivity.kt:6195-6250`）；日志内容可能含前台包名、页面文字；MCP 环回面见 L2。

---

## 五、3.0 改造接入点与风险

> 对照 `RELEASE.md` 双通道模型：release=`com.appreplacer.app` 正式签名稳定功能；preview=`com.appreplacer.app.preview` 同一正式签名、合并原 debug、含 MCP 可调试；`Update.kt` 按通道筛选；设置卡加配置导出/导入。

### 5.1 构建分叉（主体已落地，剩余核对点）

- **已落地**：
  - 双 buildType：`release`（`app/build.gradle.kts:34-40`）、`preview`（`:41-51`）。
  - preview 复用正式签名（`:44`），符合 `RELEASE.md:42`；`applicationIdSuffix=".preview"`（`:45`）→ `com.appreplacer.app.preview`；`versionNameSuffix="-preview.1"`（`:46`）→ `3.0.0-preview.1`；`isDebuggable=true`（`:47`）；minify/shrink 关闭（`:48-49`）；应用名 `resValue` 注入（`:39,:50`）。
  - 源集映射：`preview` → `src/preview/kotlin` + `src/preview/jniLibs`；`testPreview` → `src/previewTest/kotlin`（`:54-63`）。
  - versionCode `170` 两通道共用（`:20`），符合 `RELEASE.md:70`。
- **剩余核对/风险**：
  1. **Kotlin 插件缺失（B0）**：出包前必须确认 `kotlin-android` 插件已声明，否则两变体都编不过。
  2. preview 包名后缀 `.preview` 与 `channelOf` 判定（`Update.kt:67-69`，`endsWith(".preview")`）需一致；若改为独立 `applicationId`，判定逻辑同步。
  3. release 残留 MCP 类/符号需回归确认：release so 已无 MCP 符号（nm 核对）；main 代码经反射访问（`App.kt:21-22`、`HomeActivity.kt:1097-1101`），release R8 应裁剪常量假分支。
  4. 应用名资源：`strings.xml` 已移除 `app_name`，改由 buildType `resValue` 注入；确认 release/preview 各自打出正确名称。

### 5.2 源码集迁移（debug → preview）

- **已落地**：`app/src/debug` 已删除；`McpBridge.kt`/`McpServer.kt`/`McpService.kt`、预览清单、双 ABI so 位于 `app/src/preview`；release 仅保留无 MCP 的 so；MCP 单测 `McpInspectTest.kt`（9 例）已迁至 `app/src/previewTest/kotlin/com/appreplacer/app/`。
- **接入点清单**：
  - MCP 服务声明：`app/src/preview/AndroidManifest.xml:8-19`（`McpService`，`exported=false`，`specialUse` 前台服务）。
  - 启动门控：`App.kt:21-22`（`BuildConfig.DEBUG` + `Class.forName("...McpService")`）。
  - 诊断卡反射：`HomeActivity.kt:1097-1101`（反射 `McpServer.info/title/endpoint`）。
  - JNI 桥：`preview/McpBridge.kt`（`external fun nativeMcpHandle`）。
- **剩余核对**：
  1. 确认 main 测试不引用 preview-only 符号（已扫：`app/src/test` 无 `McpServer/McpService/McpBridge` 引用）。
  2. preview so 与 release so 的 ABI 列表、16KB 对齐等需与 `RELEASE.md:45` 核对；本次未解压 APK 验证。

### 5.3 更新检查通道筛选（主体已落地，剩余风险）

- **已落地**：
  - 通道判定：`channelOf`（`Update.kt:67-69`）按包名后缀区分 `RELEASE/PREVIEW`。
  - 候选过滤：`candidatesFor`（`:396-402`）、`isReleaseFolder`（`:391-394`，含 `-` 即排除）、`isPreviewFolder`（`:387-388`，含 `-preview`）。
  - 取最新：`latestVersionName(names, channel)`（`:377-384`）；`findLatestRelease(current, channel)`（`:425-463`）按通道取目录 → 选最新 → 比较当前版本 → 解析 APK。
  - 测试：`UpdateChannelTest.kt` 12 例，覆盖通道判定、目录过滤、release 忽略 rc/preview、preview 只认 preview、同通道不降级、预览序号比较。
- **剩余风险/接入点**：
  1. **预览排序为非正式 semver（L6）**：`compareVersion`/`versionParts` 未按标准预发布段比较，建议补全并加多段/两位序号用例。
  2. APK 文件名匹配：`Update.kt:451` 精确匹配 `elegantgeek-appreplacer-$latestName.apk`，回退任意 `.apk`；需与 3.0 命名（`RELEASE.md:103-104`）核对。
  3. 包名校验：`verifyApk`（`Update.kt:557`）比对 `ctx.packageName`；preview 包名带 `.preview` 后缀，下载包的包名需与之一致。
  4. 历史 `-rc` 目录：`isReleaseFolder` 排除含 `-` 目录，符合 `RELEASE.md:178`；云端当前 `versions/` 仅 rc11 目录，3.0 发布后目录并存需回归。

### 5.4 配置导出/导入（已实现，残余风险）

- **实现现状**：
  - UI 入口：设置卡“配置”分区，导出/导入两行（`HomeActivity.kt:1440-1453`）。
  - 文档选择器：`ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`（`HomeActivity.kt:5935-5961`），回调分发于 `onActivityResult`（`:6338-6351`）。
  - 数据模型：`ConfigTransfer.Snapshot`（规则/标记/快捷方式/活动页/主题/隐藏最近任务），`snapshot()` 从各存储读取（`ConfigTransfer.kt:62-69`）。
  - 序列化：`serialize()` 写 `format=1`、`version`、`exportedAt` 与各数组（`:72-100`）。
  - 解析校验：`parse()` 校验 JSON、`format` 整数且等于 `FORMAT`、字段类型、条目非空、偏好取值；失败不触碰存储（`:113-146`）。
  - 落盘回滚：`apply()` 先备份六类旧值，写入中途异常回滚；快捷方式经 `rebindShortcuts()` 按目标包重标失效，有宿主权限时重新固定（`:223-274`）。
  - 测试：`ConfigTransferTest.kt` 10 例。
- **残余风险/坑**：
  1. **底层存储无版本（M1）**：导入外层校验已具备；建议底层 JSON 同样加版本与损坏备份。
  2. **跨机失效**：快捷方式条目含 `userSerial`/包名（`Shortcuts.kt:21-31`），换机导入后由 `rebindShortcuts` 标 stale；活动页记录属设备前台历史，随快照整体导入，需确认产品上是否应带旧设备历史。
  3. **文件未加密**：导出 JSON 含规则/标记文本，走系统文档目录；如需二次保护，可考虑口令加密（当前未做）。
  4. **覆盖策略**：当前为整体覆盖（`apply()` 直接替换各存储），无合并/跳过选项；导入前 UI 提示“校验通过后整体覆盖现有配置”（`HomeActivity.kt:1447-1451`），符合现状。
  5. 导入后刷新：`refreshState("import config", force = true)`（`HomeActivity.kt:5994`）；接入点为规则/标记/快捷方式缓存失效方法（`SwapService.invalidateRuleCache/invalidateMarkCache`）。

### 5.5 MCP 绑定与残余面

- **已落地**：`preview/McpServer.kt:39-49,77` 绑定 `127.0.0.1`；`endpoint()` `:82` 固定回环；`McpService.kt:55` 文案改为“仅监听 127.0.0.1:8765，不对局域网开放”。符合 `RELEASE.md:55,208`。
- **残余**：本机其他应用可连环回端口，无 token/来源校验（L2）；通知端口在回退随机端口后不一致（L3）。

### 5.6 图标 / 名称区分

- `strings.xml` 移除 `app_name`，由 buildType `resValue` 注入：release「替换应用」、preview「替换应用 Preview」（`app/build.gradle.kts:39,50`；`strings.xml` 注释）。
- 若后续需要预览独立图标，需在 `src/preview/res` 提供 mipmap/drawable；当前未发现 preview 独立图标资源。

### 5.7 测试受影响面汇总

| 测试 | 数量（实测） | 3.0 影响 |
|---|---|---|
| `McpInspectTest.kt`（previewTest） | 9 | 仅 preview 变体编译；release 变体不含 MCP 类，已正确隔离 |
| `ConfigTransferTest.kt` | 10 | main 逻辑；覆盖序列化/解析/回滚/快捷方式重绑 |
| `UpdateChannelTest.kt` | 12 | main 逻辑；通道筛选与预览比较 |
| `UpdateCheckTest.kt` | 9 | main 逻辑；冷却与失败分类 |
| 其余 main 测试（含引擎/节点/节流/快捷方式/夹具等） | 264 | 纯 main 逻辑，不引用 preview-only 符号（已扫描） |
| 夹具 `States.kt`(112)、`Shots.kt`(7)、`DragProbe.kt`(7) | 126 | 测试夹具/探针，随 main 测试保留 |

- 待补用例：底层存储损坏恢复、标准 semver 预发布排序（多段/两位序号）、跨机导入快捷方式 stale 标记回归。

---

## 六、未验证项

1. **构建/单测未执行**：按任务约束未运行 gradle、未跑 `testRelease`/`testPreview`；“282 项全绿”为历史发布说明口径，本次未复跑。B0（Kotlin 插件）是否真的导致编译失败，未验证。
2. **真机链路未验证**：无障碍服务、悬浮窗/截屏、Usage 访问、临时桌面、Shizuku/Root 启动阶梯、抓取会话的实际表现，均未上机确认。
3. **并行改动漂移**：评审期间同一工作副本可能被另一代理修改；本报告行号与结论以 2026-12-18 本次读取为准，后续改动需重新核对。
4. **native 内部未深审**：`rust/vendor/EGLC`（含 `mcp.rs`）的内部逻辑、会话模型、错误码、导出格式未做逐行审计；仅核对版本号、符号与 JNI 门面。
5. **GitHub 仓库未访问**：`ElegantGeek/AppReplacer` 是否存在、公开历史是否曾跟踪凭证/密钥，未联网核对。
6. **凭证泄露面未全量检索**：`keystore.properties` 口令是否出现在其他云端文件、文档、历史产物或命令行记录中，本次未做全量检索。
7. **APK 产物未解包**：release/preview APK 的类列表、MCP 符号残留、资源裁剪、签名指纹、ABI 与对齐情况，未解压验证（仅核对了源码树内 so）。
8. **云端校验单格式未复核**：`SHA256SUMS-2.39.0-rc11.txt` 是否为 `RELEASE.md:136-152` 两列格式、哈希是否与实际文件一致，本次未逐行比对。
9. **EGR 配置为参考项**：`egr/references/projects/appreplacer.yaml` 的包名/构建任务与现状差异已记录（D6），但 EGR 侧是否需要同步改由项目规范决策。
