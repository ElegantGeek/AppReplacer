# R3 分区代码审核笔记 — Core 数据层 / 日志 / 更新 / 诊断工具 / preview MCP / Manifest / 构建与资源 / 测试覆盖

- 审核方式：**只读**。未运行 gradle 构建、未跑单测、未操作模拟器/云端、未改动工作副本任何文件。
- 审核时点：工作副本 `versionCode 170 / versionName 3.0.0`（`app/build.gradle.kts:20-21`）。
- 严重度定义：阻断=核心不可用/必崩；高=可复现崩溃、数据丢失、安全漏洞；中=功能缺陷/逻辑错乱/资源泄漏；低=健壮性问题。未在真机/构建上证实的项标注「需真机/构建确认」。
- 说明：本分区只覆盖 R3 分配范围；无障碍服务主循环、UI 引擎、悬浮窗、快捷方式等由其他分区审核。前序 `REVIEW-3.0.md` 仅作参考，以下结论均按本次读到的源码重新核实。

---

## 1) 缺陷表

### R3-01 ｜ 高 ｜ `Core.kt:478-496` ｜ 规则/标记 JSON 损坏被静默清空，且后续保存会覆盖坏数据

- **触发条件**：`rules_json` / `marks_json` 在 SP 中被写坏（手工改坏、旧版本异常写入、并发写截断），下次 `Store.rules(ctx)` / `Store.marks(ctx)` 读取。
- **实际后果**：解析抛 `Exception` 时直接返回空列表，用户已有规则/标记在界面上消失；之后任何一次 `saveRules` / `saveMarks` 会把空列表序列化回写，**原始坏数据被彻底覆盖，不可恢复**。无坏数据隔离目录、无备份、无上报。
- **证据代码**：
  ```kotlin
  fun rules(ctx: Context): MutableList<Rule> {
      val raw = prefs(ctx).getString(RULES, "[]") ?: "[]"
      return try {
          val arr = JSONArray(raw)
          MutableList(arr.length()) { Rule.from(arr.getJSONObject(it)) }
      } catch (e: Exception) {
          mutableListOf()          // 静默丢弃全部规则
      }
  }
  ```
  `Mark.from` / `Rule.from` 内部 `optString/optBoolean` 虽对单字段宽松，但整体不是数组、元素不是对象时仍会抛 JSONException。
- **修复建议**：解析失败时把原始串复制到 `*_json_quarantine` 键（或文件），内存仍返回空列表兜底；保存前比对「读取结果 == 空且原始串非空」时拒绝回写；坏数据进诊断日志。
- **是否建议从 release 移除/屏蔽**：否，属数据健壮性修复，不应下线功能。

### R3-02 ｜ 高 ｜ `preview/kotlin/.../McpServer.kt:41-78,152-206` ｜ MCP 端点无本机应用级鉴权，环回仍可被同机其他应用连接

- **触发条件**：preview 包安装后，设备上任意其他持有 INTERNET 占位（本机回环不需要权限）的应用，向 `127.0.0.1:8765`（占用时随机回环端口）`POST /mcp`。
- **实际后果**：代码注释只论证了「不可达 mesh/LAN/其他设备」，但**环回地址不做 UID 隔离**——同机其他应用进程可以连上同一回环端口。端点无 token、无签名校验、无来源 UID 检查，请求体直接转发到 EGLC MCP 内核（`McpBridge.nativeMcpHandle`），可触发日志查询/导出等能力。release 变体不含本类（源码集隔离 + R8 不引用），风险仅限 preview。
- **证据代码**：`ServerSocket(PREFERRED_PORT, 8, loopbackAddress())`；`handle(client, dir)` 内未校验任何来源，直接 `McpBridge.nativeMcpHandle(dir, body)`。
- **修复建议**：启动时生成随机一次性 token 写进本应用私有 SP/通知文案；要求请求头带 `Authorization: Bearer <token>`，不匹配回 401；或在 native 握手阶段校验。至少在 preview 文案与文档中明确「同机其他应用可访问」。
- **是否建议从 release 移除/屏蔽**：release 已不含；preview 建议加鉴权后再分发。

### R3-03 ｜ 高 ｜ `EgLog.kt:24-26`、`Core.kt:558-581` ｜ EGLC native 加载失败兜底脆弱：类初始化失败后不重试，后续调用 NoClassDefFoundError

- **触发条件**：设备 ABI 无对应 `.so`（本包只带 arm64-v8a / armeabi-v7a，x86_64 模拟器与个别 x86 设备无库），或 `.so` 损坏/未打入。
- **实际后果**：
  1. `EgLog` object 的 `init { System.loadLibrary("eglc_ffi") }` 抛 `UnsatisfiedLinkError`，被包装为 `ExceptionInInitializerError`；
  2. `Log.init` 用 `runCatching` 接住，`handle=0`，但随即把 `attempted=true`，**本进程内不再重试打开**；
  3. 类一旦初始化失败，之后任何对 `EgLog.*` 的引用抛 `NoClassDefFoundError`；`Log.add/fatal` 内部虽 `runCatching`，但缓存兜底只保留 512 条内存记录，崩溃栈/诊断无法落盘。
- **证据代码**：
  ```kotlin
  object EgLog { init { System.loadLibrary("eglc_ffi") } ... }
  // Core.kt
  @Synchronized fun init(ctx: Context) {
      if (attempted) return
      attempted = true
      handle = runCatching { EgLog.openV2(...) }.getOrDefault(0L)
  }
  ```
- **修复建议**：先 `System.loadLibrary` 单独 try/catch 并记录 `nativeAvailable=false`；库缺失时**不引用 EgLog 类**（反射或拆成接口），避免类初始化错误传染；`attempted` 仅在「库加载成功但 open 失败」时置位，库缺失允许重试或永久降级到纯内存缓存并在摘要中暴露 `nativeAvailable=false`。
- **是否建议从 release 移除/屏蔽**：否；修复加载兜底即可。

### R3-04 ｜ 中 ｜ `Update.kt:257-316,553-567` ｜ 下载/校验链路无单测；仅校验包名+版本名+首签名者，未比对字节数/哈希；中断残包在异常分支不清理

- **触发条件**：更新包下载中途断网/超时；或服务端返回同名版本但不同构建；APK 为多签名方案。
- **实际后果**：
  - `verifyApk` 只比 `packageName`、`versionName`、`signatures.firstOrNull()` 的 SHA-256；未比对 `contentLengthLong` 与实际字节数，未做整包 SHA-256/哈希校验（签名是最后防线，但首签名者之外的其余签名被忽略）。
  - 下载 `catch (e: Exception)` 分支只回调失败，**不删除写出的残包**；残包留到下次进入时靠 verify 失败才 `delete()`。
  - 整条 `download / resolveDownloadUrl / requestJson / listFolder / verifyApk` 路径在单测中零覆盖（见第 3 节）。
- **证据代码**：`target.write(buffer, 0, n)` 循环中断即跳出；`catch` 内 `main.post { onDone(null, "下载失败，请稍后重试") }`，无 `file.delete()`；签名 `signatures?.firstOrNull()`。
- **修复建议**：下载完成后核对实际字节数 == `contentLengthLong`（>0 时）；可选比对服务端返回的 etag/Size；多签名时比对全部 signers 集合；异常分支删除残包；为校验纯函数补单测（构造临时 APK 走包名/版本/签名分支）。
- **是否建议从 release 移除/屏蔽**：否。

### R3-05 ｜ 中 ｜ `Update.kt:404-420` ｜ 预发布版本比较非语义化：非数字段被丢弃，preview 序号/rc/多段后缀可能误排

- **触发条件**：同通道出现 `3.0.0-preview.10` vs `3.0.0-preview.2`，或 `-rc11`、后缀含多段数字。
- **实际后果**：`versionParts` 按 `.` 切分后 `mapNotNull { toIntOrNull() }` 丢弃一切非数字段；`-preview.N` 里的 N 借最后一个数字段参与比较。`preview.10` 与 `preview.2` 当前靠末段数字还能排对（10>2），但后缀段顺序、rc/preview 混排、非纯数字构建号都会比较失真。已有测试只覆盖 `.1` vs `.2`（`UpdateChannelTest.kt:68-70`）。
- **证据代码**：
  ```kotlin
  private fun versionParts(version: String): IntArray =
      version.trim().removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }.toIntArray()
  ```
- **修复建议**：实现正规 semver 比较（core / pre-release 元组 / build metadata），至少把 `-preview.N`、`-rcN` 解析成可比较的预发布元组；补充 10 vs 2、rc vs preview 用例。
- **是否建议从 release 移除/屏蔽**：否。

### R3-06 ｜ 中 ｜ `McpService.kt:17-29`、`McpServer.kt:97-105` ｜ 服务销毁不停 MCP socket，accept 线程泄漏到进程结束

- **触发条件**：preview 下 `McpService` 被系统解绑/销毁/任务移除（`stopWithTask=false` 但仍可能被回收）。
- **实际后果**：`McpService` 未重写 `onDestroy`，从不调用 `McpServer.stop()`；`server`/`loop` 引用只在 `stop()` 内清理。服务销毁后 `ServerSocket` 与 `eglc-mcp` 守护线程残留，直到进程死亡；端口在残留期间仍占用。
- **证据代码**：`onCreate` → `McpServer.start(this)`；`onStartCommand` 重复 `start`；无 `onDestroy { McpServer.stop() }`。
- **修复建议**：`onDestroy` 调 `McpServer.stop()`；`stop()` 内同时清空 `requests/lastMethod` 状态。
- **是否建议从 release 移除/屏蔽**：release 不含本服务。

### R3-07 ｜ 中 ｜ `McpServer.kt:31-33,152-206` ｜ MCP HTTP 层：单 accept 线程串行、请求计数非原子、头解析未做重复头/畸形头兜底

- **触发条件**：多个本机客户端并发连接；客户端发畸形/重复 `Content-Length` 头；超大头。
- **实际后果**：
  - 单一 `eglc-mcp` 线程循环 `accept()` 后**同步** `handle()`，并发请求排队；慢/native 阻塞会拖住后续所有连接（`soTimeout=5000` 仅读超时）。
  - `requests++`、`lastMethod` 为普通 `@Volatile` 长整型/字符串，自增非原子（计数仅用于 `info()` 展示，影响有限）。
  - 头解析：`Content-Length` 重复出现时取最后一个；非数字归 0；未校验 Transfer-Encoding。body 1 MiB 上限、头 16 KiB 上限已具备，413/404 路径有处理。
- **修复建议**：连接交给小线程池或每连接一线程；`requests` 改 `AtomicInteger`；重复/畸形 Content-Length 直接 400；文档标注串行限制。
- **是否建议从 release 移除/屏蔽**：release 不含。

### R3-08 ｜ 中 ｜ `app/proguard-rules.pro:1` ｜ ProGuard 整包 keep，release 代码混淆与类瘦身基本失效

- **触发条件**：release 构建（`isMinifyEnabled=true`）。
- **实际后果**：`-keep class com.appreplacer.app.** { *; }` 保留应用全部类与成员，R8 无法删未引用类、无法混淆改名；`isShrinkResources=true` 仍在，但代码侧瘦身/混淆收益接近零，APK 体积与反编译门槛均受损。Shizuku、微信 Parcelable、EgLog 的定向 keep 是合理的，但整包通配过宽。
- **修复建议**：按入口（Activity/Service/Provider/AIDL/反射类/JNI 类）定向 keep；其余交给 R8 优化；保留 JNI 注册类 `com.elegantgeek.eglc.EgLog` 与 Parcelable CREATOR。
- **是否建议从 release 移除/屏蔽**：否，收紧规则即可。

### R3-09 ｜ 中 ｜ `app/build.gradle.kts:7-10,24-31` ｜ 签名口令读取失败无显式校验，缺失时以 null 口令进 signingConfig

- **触发条件**：干净机器上缺少 `keystore.properties`（或字段缺失）执行 release 签名构建。
- **实际后果**：`signingProps.getProperty("storePassword")` / `keyPassword` 返回 `null`；脚本没有存在性检查与 fail-fast 提示。AGP 对 null 口令的处理需构建确认（可能报晦涩签名错误，或按空口令/默认口令处理），排障成本高。`keys/release.jks` 与 `keystore.properties` 已在 `.gitignore`，本次 3.0.0 源码包内只含 `keystore.properties.example`（已核对 tarball 清单）。
- **证据代码**：
  ```kotlin
  val f = rootProject.file("keystore.properties")
  if (f.exists()) f.inputStream().use { load(it) }
  // ...
  storePassword = signingProps.getProperty("storePassword")
  keyPassword = signingProps.getProperty("keyPassword")
  ```
- **修复建议**：release 构建前校验 `storeFile` 存在、两个口令非空，缺失时抛出带明确中文提示的异常；preview 可用调试签名兜底。
- **是否建议从 release 移除/屏蔽**：否。

### R3-10 ｜ 中 ｜ `Core.kt:478-512` ｜ 规则/标记 SP 读写为整表 read-modify-write，无并发锁，交错保存可丢更新

- **触发条件**：主线程编辑规则、无障碍服务回调、后台缓存失效等路径并发读写 `rules_json` / `marks_json`。
- **实际后果**：`Store.rules` 返回当前快照的可变副本，调用方改完整表 `saveRules` 回写；两个线程各自读到旧快照，后写者覆盖先写者改动，无锁/无版本号/无 CAS。`apply()` 本身异步落盘，进程意外退出时最后一次改动也可能未落盘。
- **修复建议**：数据访问收敛到单线程或加互斥锁；保存用 `commit()` 关键路径或加变更序号；评估把规则/标记迁到结构化存储。
- **是否建议从 release 移除/屏蔽**：否。

### R3-11 ｜ 中 ｜ `Update.kt:270-303,504-522` ｜ 下载直链未做 scheme/host 白名单，API 与下载均跟随重定向且不校验目标域

- **触发条件**：更新服务被劫持/返回异常调度线路，或 30x 跳转到非 123pan 域。
- **实际后果**：`resolveDownloadUrl` 直接 `prefix + path` 拼成直链，未校验 `https` scheme 与宿主域；`instanceFollowRedirects=true`（API 与下载连接均是），重定向目标域未校验。结合 R3-04 无哈希校验，存在被引导下载到非预期包的空间。
- **修复建议**：限制 scheme 为 `https`、host 匹配 `*.123pan.cn` 白名单；重定向跳转后二次校验目标 host；非白名单拒绝下载。
- **是否建议从 release 移除/屏蔽**：否。

### R3-12 ｜ 低-中 ｜ `Update.kt:451-453` ｜ 目录内 APK 兜底按后缀匹配，可能误选非本应用安装包

- **触发条件**：版本目录里存在多个 `.apk`（历史包、截图/示例包）。
- **实际后果**：先精确匹配 `elegantgeek-appreplacer-<latestName>.apk`，失败后 `files.firstOrNull { !it.isFolder && it.name.endsWith(".apk") }`，可能选中目录内其他 APK；后续靠 R3-04 的包名/签名校验拦截，但应在选包阶段就排除。
- **修复建议**：兜底仍要求包名前缀 `elegantgeek-appreplacer-`；目录列举时记录每个文件大小/etag 并与 RemoteRelease 对齐。
- **是否建议从 release 移除/屏蔽**：否。

### R3-13 ｜ 低 ｜ `Core.kt:863-875` ｜ Root 探针超时 destroy 进程但未关闭流，只读 stdout 忽略 stderr

- **触发条件**：`su -c id` 挂起超时（1200ms）。
- **实际后果**：超时分支 `p.destroy()` 未 `close()` `inputStream`/`errorStream`，轻微 fd 泄漏；非超时路径只读 `inputStream`，stderr 不参与判定。探针在后台线程，影响有限。
- **修复建议**：`use` 包装进程流；超时后先销毁再关流；stdout/stderr 都读完避免管道阻塞。
- **是否建议从 release 移除/屏蔽**：否。

### R3-14 ｜ 低 ｜ `rust/eglc-ffi/src/lib.rs:459,629` ｜ FFI 用 `JString::default()` 作 session 占位入参，依赖 jni 0.21 默认构造行为，需构建确认

- **触发条件**：nativeQuery / nativeExportBundle 经 FFI 构造 `Query`。
- **实际后果**：`build_query` 的 session 形参在两处传 `&JString::default()`；`read_string` 对拿到的 jstring 调 `env.get_string`，出错归空串。若 jni 0.21 的 `JString` 默认构造不是空 jobject 语义，可能触发 JNI 局部引用异常。当前仓库交付的是预编译 `.so`，Rust 侧未在本次 Android 构建内重新编译，**需在 Rust 构建/真机上确认**。
- **修复建议**：显式传 null `jstring` 并在 `read_string` 内判空，去掉 `JString::default()` 依赖。
- **是否建议从 release 移除/屏蔽**：否。

### R3-15 ｜ 低 ｜ `rust/eglc-ffi/src/lib.rs:784-790` ｜ MCP native 错误被 `unwrap_or_default()` 吞成空串，Kotlin 侧统一记为 -32603，丢失原生错误细节

- **触发条件**：`eglc::mcp::handle` 返回 `Err`。
- **实际后果**：FFI 把错误序列化成空字符串；`McpServer.inspectNativeBody` 对空体返回 `native returned empty body`(-32603)，native 侧的具体报错（解析/参数/内核）不可见，排障困难。
- **修复建议**：FFI 把 `Err` 文本包成 `{"error":{"code":-32000,"message":...}}` 再回传，与其他 FFI 函数 `error_json` 路径一致。
- **是否建议从 release 移除/屏蔽**：release 不含 MCP 符号。

### R3-16 ｜ 低 ｜ `EgLog.kt`、`lib.rs:746-764` ｜ Kotlin 门面从不调用 `nativeClose`，Core 句柄常驻到进程结束

- **触发条件**：进程生命周期内反复 open（当前 `Log.init` 只 open 一次）。
- **实际后果**：注册表中的 `Arc<Core>` 不显式释放；单句柄场景影响可接受，但若将来多 open 会累积。
- **修复建议**：门面补 `close(handle)` 并在退出/复用时调用；当前记为备查。
- **是否建议从 release 移除/屏蔽**：否。

### R3-17 ｜ 低 ｜ `res/drawable-xxxhdpi/`、`res/drawable-night-xxxhdpi/` ｜ 启动图标前景只在 xxxhdpi 密度桶，无默认密度兜底

- **触发条件**：低密度设备按密度匹配缩放。
- **实际后果**：`ic_launcher_mark.webp` 仅存在 xxxhdpi（日/夜各一），没有 `drawable/` 或 nodpi 兜底；AAPT 可通过密度缩放解析，低密度设备前景可能被过度缩放。其余 `ic_sparkle_gloss*.png` 在 nodpi，合理。
- **修复建议**：前景图移到 `drawable-nodpi/`（自适应图标前景本就按比例缩放），或补齐默认密度。
- **是否建议从 release 移除/屏蔽**：否。

### R3-18 ｜ 低 ｜ `app/build/test-results/.../TEST-com.appreplacer.app.DockProbe.xml` ｜ 旧类名测试结果残留，与源码 `DragProbe.kt` 不一致

- **触发条件**：增量构建/缓存未 clean。
- **实际后果**：测试结果目录残留旧 `DockProbe` 类名 XML，源码树已无 `DockProbe.kt`（现为 `DragProbe.kt`）；纯缓存产物，`clean` 可清，不影响出包。
- **修复建议**：出包前 `clean`；CI 用干净工作目录。
- **是否建议从 release 移除/屏蔽**：否。

### R3-19 ｜ 低 ｜ `App.kt:8-11`、`Core.kt:569` ｜ 多进程注释与实际不符：Manifest 无 `android:process`，进程标签硬编码 `main`

- **触发条件**：阅读/维护日志进程标签时。
- **实际后果**：`App.kt` 注释称「无障碍服务和活动可能在独立进程启动」，但主/预览 Manifest 均未声明 `android:process`，当前为单进程；`Log.init` 固定 `process="main"`。若将来真拆进程，日志进程标签会错。
- **修复建议**：注释与实现对齐；或按实际进程名注入 `process` 参数。
- **是否建议从 release 移除/屏蔽**：否。

### R3-20 ｜ 低 ｜ `Update.kt:99-117,226-231` ｜ 失败分类落盘但冷却判断不消费 `failureKind`（设计如此，备查）

- **触发条件**：更新失败后冷却期判断。
- **实际后果**：`KEY_FAILURE_KIND` 仅写入供日志/提示，`shouldCheckOnLaunch` 只比较时间戳；不同失败类型（网络/解析/HTTP）共用 10 分钟失败冷却。属产品取舍，记录备查。
- **修复建议**：如需精细化，可按 kind 区分冷却时长。
- **是否建议从 release 移除/屏蔽**：否。

### R3-21 ｜ 低 ｜ `app/src/{preview,release}/jniLibs/` ｜ 仅打包 arm64-v8a + armeabi-v7a，x86_64/x86 设备无 native 库

- **触发条件**：x86_64 模拟器、极少数 x86 设备安装本包。
- **实际后果**：无对应 ABI 的 `.so`，`System.loadLibrary` 失败，触发 R3-03 的降级路径；日志退化为内存缓存，MCP（preview）不可用。当前主流真机为 arm64，影响面有限。
- **修复建议**：若需兼容模拟器，补 x86_64 预编译库；或在文档明确仅 arm 设备受支持。
- **是否建议从 release 移除/屏蔽**：否。

### R3-22 ｜ 低 ｜ `McpServer.kt:45-56` ｜ MCP 启动失败仅写日志，`start()` 静默返回，调用方无感知

- **触发条件**：8765 与随机端口均绑定失败（极端占用）。
- **实际后果**：`catch` 内 `Log.add("MCP: start failed: ...")` 后直接 `return`，`server` 仍为 null；`McpService` 前台服务已起但端口未监听，UI 卡片状态与实际不符。
- **修复建议**：`start` 返回 Boolean 或回写状态，UI/通知据此提示。
- **是否建议从 release 移除/屏蔽**：release 不含。

### R3-23 ｜ 低 ｜ `CaptureSession.kt:210-241` ｜ 会话状态机：`cancelNow` 清自己 Handler 全部消息；off-main 分支状态可见性依赖 volatile

- **触发条件**：非主线程触发 cancel/finish；会话覆盖旧会话。
- **实际后果**：`main.removeCallbacksAndMessages(null)` 只清本 Handler 回调（未误清他方），逻辑正确；`foregroundRequested/triggerShown` 等普通可变字段在主线程读写，跨线程入口已 `post` 回主线程，但字段本身未加 volatile，靠调用路径约定保证可见性。当前调用均经主线程，风险低。
- **修复建议**：内部标志位补 `@Volatile` 或收敛到主线程串行；为状态机补超时/覆盖/硬上限分支单测（当前仅 1 条 arm 拒绝用例，见第 3 节）。
- **是否建议从 release 移除/屏蔽**：否。

### R3-24 ｜ 低 ｜ `Update.kt:407-409` ｜ 版本段解析为空时回退字符串比较，非语义比较

- **触发条件**：两侧版本都解析不出数字段（异常目录名）。
- **实际后果**：`compareVersion` 回退 `a.compareTo(b, ignoreCase=true)`，字典序与语义序可能不一致；当前目录筛选已要求 `versionParts` 非空，触发面小。
- **修复建议**：解析为空时返回不可比较/按 0 处理，不做字符串兜底。
- **是否建议从 release 移除/屏蔽**：否。

---

## 2) 文件「已读确认」清单

### 2.1 Kotlin 主源码（main）

| 文件 | 行数 | 已读 | 备注 |
|---|---|---|---|
| `app/src/main/kotlin/com/appreplacer/app/Core.kt` | 876 | ✅ 全量 | `Rule/Mark/TargetDetect/Store/Log/RootCheck` |
| `app/src/main/kotlin/com/elegantgeek/eglc/EgLog.kt` | 265 | ✅ 全量 | JNI 门面与查询/导出/会话包装 |
| `app/src/main/kotlin/com/appreplacer/app/Update.kt` | 584 | ✅ 全量 | 检查/冷却/通道/下载/校验/安装 |
| `app/src/main/kotlin/com/appreplacer/app/UpdateFileProvider.kt` | 53 | ✅ 全量 | 只读 Provider + 路径穿越校验 |
| `app/src/main/kotlin/com/appreplacer/app/WindowDiag.kt` | 43 | ✅ 全量 | 窗口差集纯函数 |
| `app/src/main/kotlin/com/appreplacer/app/NodeThrottle.kt` | 41 | ✅ 全量 | 合并窗口/慢日志阈值纯函数 |
| `app/src/main/kotlin/com/appreplacer/app/DiagDedup.kt` | 43 | ✅ 全量 | 签名心跳/一次性去重纯函数 |
| `app/src/main/kotlin/com/appreplacer/app/NodeMatcher.kt` | 122 | ✅ 全量 | 五级策略匹配 |
| `app/src/main/kotlin/com/appreplacer/app/NodeSelector.kt` | 115 | ✅ 全量 | 选择器 JSON 序列化/抓取 |
| `app/src/main/kotlin/com/appreplacer/app/NodeSnapshot.kt` | 300 | ✅ 全量 | 树构建/过滤/截断/Android 适配 |
| `app/src/main/kotlin/com/appreplacer/app/MarkMatch.kt` | 75 | ✅ 全量 | 文字/节点命中门闩 |
| `app/src/main/kotlin/com/appreplacer/app/CaptureSession.kt` | 242 | ✅ 全量 | 抓取会话状态机 |
| `app/src/main/kotlin/com/appreplacer/app/CaptureResult.kt` | 55 | ✅ 全量 | 抓取结果转 Mark |
| `app/src/main/kotlin/com/appreplacer/app/CrashGuard.kt` | 24 | ✅ 全量 | 未捕获异常兜底日志 |
| `app/src/main/kotlin/com/appreplacer/app/App.kt` | 27 | ✅ 全量 | 进程启动引导 |

### 2.2 preview 源码集

| 文件 | 行数 | 已读 | 备注 |
|---|---|---|---|
| `app/src/preview/kotlin/com/appreplacer/app/McpServer.kt` | 271 | ✅ 全量 | 环回 HTTP/JSON-RPC/解析兜底 |
| `app/src/preview/kotlin/com/appreplacer/app/McpService.kt` | 66 | ✅ 全量 | 保活前台服务 |
| `app/src/preview/kotlin/com/appreplacer/app/McpBridge.kt` | 10 | ✅ 全量 | external JNI 桥 |
| `app/src/preview/AndroidManifest.xml` | 17 | ✅ 全量 | McpService 声明 |

### 2.3 Manifest / 构建 / 配置 / 资源

| 文件 | 已读 | 备注 |
|---|---|---|
| `app/src/main/AndroidManifest.xml` | ✅ 全量 | 权限/queries/Activity/Service/Provider |
| `app/build.gradle.kts` | ✅ 全量 | 双 buildType/签名/源码集/依赖/ABI |
| `build.gradle.kts` | ✅ 全量 | 根插件 AGP 9.3.1 |
| `settings.gradle.kts` | ✅ 全量 | 仓库/工程名 |
| `gradle.properties` | ✅ 全量 | JVM/缓存/并行 |
| `.gitignore` | ✅ 全量 | 密钥/产物忽略规则 |
| `keystore.properties.example` | ✅ 全量 | 占位口令模板 |
| `app/proguard-rules.pro` | ✅ 全量 | keep 规则 |
| `res/values/strings.xml` | ✅ 全量 | 仅 `a11y_desc`；`app_name` 由 resValue 注入 |
| `res/values/colors.xml` | ✅ 全量 | splash_background 日 |
| `res/values-night/colors.xml` | ✅ 全量 | splash_background 夜 |
| `res/values/styles.xml` | ✅ 全量 | AppThemeBase/AppTheme |
| `res/values-v31/styles.xml` | ✅ 全量 | 12+ 开屏遮罩样式 |
| `res/values/bools.xml` | ✅ 全量 | 日间系统栏图标 |
| `res/values-night/bools.xml` | ✅ 全量 | 夜间系统栏图标 |
| `res/xml/swap_service.xml` | ✅ 全量 | 无障碍服务配置 |
| `res/drawable/ic_launcher_bg.xml`、`res/drawable-night/ic_launcher_bg.xml` | ✅ 全量 | 背景形状色 |
| `res/mipmap-anydpi-v26/ic_launcher.xml`、`ic_launcher_round.xml` | ✅ 全量 | 自适应图标 |
| `res/drawable-xxxhdpi/ic_launcher_mark.webp`、`drawable-night-xxxhdpi/…`、`drawable-nodpi/ic_sparkle_gloss*.png` | ✅ 清单+格式核对 | WebP/PNG 有效 |

### 2.4 Rust / EGLC 边界

| 文件 | 已读 | 备注 |
|---|---|---|
| `rust/eglc-ffi/Cargo.toml` | ✅ 全量 | cdylib、jni 0.21、mcp feature |
| `rust/eglc-ffi/build.rs` | ✅ 全量 | 从 vendor manifest 读版本号 |
| `rust/eglc-ffi/src/lib.rs` | ✅ 全量（796 行） | 句柄注册表/恐慌兜底/全部导出符号/MCP 桥 |
| `rust/vendor/EGLC/meta/VERSION` | ✅ | `0.13.0` |
| `rust/vendor/EGLC/Cargo.toml` | ✅ 关键行 | name/version=0.13.0、`mcp` feature、eglc-mcp bin |
| `rust/vendor/EGLC/src/mcp.rs` | ⚠️ 边界抽查 | `Options::new`、`pub fn handle(&Options,&str)->Option<String>`、参数解析与 limit 裁剪；未逐行审计 EGLC 全仓 |
| 预编译 `.so`（preview/release × arm64-v8a/armeabi-v7a） | ✅ 符号核对 | preview arm64 含 `Java_com_appreplacer_app_McpBridge_nativeMcpHandle`；release arm64 无该符号（仅未定义 `memcpy@LIBC`）；四个 ELF 均未 strip |

### 2.5 测试 / 夹具（main 25 + previewTest 1）

| 文件 | @Test | 已读 |
|---|---|---|
| `ActivityPageCoreTest.kt` | 5 | ✅ 方法名+类注释 |
| `ActivityPageStoreTest.kt` | 6 | ✅ |
| `ActivityProbeTest.kt` | 7 | ✅ |
| `AfterLayoutTest.kt` | 4 | ✅ |
| `CaptureCardUiTest.kt` | 2 | ✅ |
| `CaptureSessionTest.kt` | 1 | ✅ 全量 |
| `ConfigTransferTest.kt` | 10 | ✅ 头部+样例 |
| `DragProbe.kt` | 7 | ✅ 头部 |
| `EngineTest.kt` | 12 | ✅ 方法名 |
| `FeedbackTest.kt` | 1 | ✅ |
| `HomeTest.kt` | 2 | ✅ |
| `IdentifyGroupTitleTest.kt` | 6 | ✅ |
| `MarkOverlayStyleTest.kt` | 3 | ✅ |
| `MarkSessionTest.kt` | 1 | ✅ 全量 |
| `MarkStoreCompatTest.kt` | 2 | ✅ 全量 |
| `NodeCoreTest.kt` | 29 | ✅ 头部+方法名 |
| `ReplacementEngineTest.kt` | 30 | ✅ 方法名 |
| `RootCheckTest.kt` | 1 | ✅ 全量 |
| `ShortcutStaleTest.kt` | 8 | ✅ 头部 |
| `Shots.kt` | 7 | ✅ 头部（截图夹具） |
| `States.kt` | 112 | ✅ 头部+方法名（Robolectric UI/截图夹具） |
| `ThrottleDiagTest.kt` | 16 | ✅ 头部+方法名 |
| `UpdateChannelTest.kt` | 12 | ✅ 全量 |
| `UpdateCheckTest.kt` | 9 | ✅ 全量 |
| `WeChatParcelTest.kt` | 2 | ✅ 头部 |
| `previewTest/.../McpInspectTest.kt` | 9 | ✅ 全量 |

> 合计 **304** 个 `@Test`（与 `app/build/test-results/testPreviewUnitTest/` 缓存汇总 `tests=304 skipped=0 failures=0 errors=0` 一致；本次审核未复跑单测，绿/红结论来自历史缓存结果）。

---

## 3) 304 项测试覆盖矩阵与未覆盖关键路径

### 3.1 按 R3 生产类映射

| 生产类/模块 | 覆盖测试 | @Test 数 | 覆盖到的场景 | 未覆盖关键路径 |
|---|---|---|---|---|
| `Rule`（Core.kt） | `ConfigTransferTest`（快照往返内含 Rule）、`States` UI 种子 | 间接 | Rule 全字段往返、markIds | **Rule.from 单元素非对象/字段类型错误/坏 JSON 回退**；规则序列化独立单测缺失 |
| `Mark`（Core.kt） | `MarkStoreCompatTest` 2、`NodeCoreTest` 多条 | 2+若干 | 旧格式默认 text/null selector、both/node 往返、selector/bounds 持久化、旧数据不丢字段 | 标记 JSON 整体损坏回退；`normalizedMarkKind` 异常大小写/空白边界 |
| `TargetDetect`（Core.kt） | 仅 `States.kt` UI 路径间接命中 | 0 纯逻辑 | 识别页 UI 串场 | **`kindOf` 九类分支、`resolveActivity`/`activityTarget` 补全、`normalizeUrl` 残缺 scheme/host:port/mailto、命令/组件前缀剥离**均无纯函数单测 |
| `Store`（Core.kt） | `MarkStoreCompatTest`、`ActivityPageStoreTest`、`States` | 间接 | marks 旧/新格式读写、activityPage 读写、UI 种子存取 | **rules_json 损坏回退、并发 read-modify-write、SP 异步落盘失败**；无坏数据隔离断言 |
| `Log`（Core.kt）/ `EgLog` | 无 | **0** | — | **init 降级（native 缺失/打开失败）、内存缓存兜底查询/排序/关键字过滤、fatal flush、summary 解析、entries 级别过滤、clear、native 返回坏 JSON/error 信封解析**；`EgLog.sessionId` JSON 容错无测试 |
| `RootCheck`（Core.kt） | `RootCheckTest` | 1 | forcedUpdate 探针override→发布变更→观察者回调 | 异步 `granted/refreshAsync` 竞态、generation 失效、超时/异常分支、监听器移除 |
| `Update` 冷却/分类 | `UpdateCheckTest` | 9 | 成功/失败冷却前后边界、NETWORK/HTTP/PARSE/UNKNOWN 分类 | 冷却时间戳读写 SP、失败 kind 落盘、`shouldCheckOnLaunch` 双冷却叠加 |
| `Update` 通道/版本 | `UpdateChannelTest` | 12 | 包名通道判定、release/preview 目录筛选、纯版本比较、preview `.1`vs`.2` | **预发布序号 10 vs 2、rc 混排、非数字构建号**；`latestVersionName` 非通道重载；`formatSize` 边界 |
| `Update` 网络/下载/校验 | 无 | **0** | — | **`listFolder` 分页/Next 游标、`shareGetUrl` 拼装、`resolveDownloadUrl` 调度线路、`requestJson` HTTP 错误/空体/坏 JSON、`download` 流式下载/进度/残包清理、`verifyApk` 包名/版本/签名三分支、`install` 未知应用授权与 Intent、路径安全** |
| `WindowDiag` | `ThrottleDiagTest` | 含 3 条 | 新增/移除/变更、身份不变空差集、移除窗口 | 同 key 多实例、focused 变更以外的字段变更语义 |
| `NodeThrottle` | `ThrottleDiagTest` | 含 4 条 | 基线/慢速窗口、缓存新鲜度、慢阈值随节点数放宽 | 窗口边界时刻（==）、慢日志分级阈值边界 |
| `DiagDedup` | `ThrottleDiagTest` | 含 5 条 | 首次放行/心跳抑制/心跳后放行/多签名独立/null 归一/一次性去重 | 时钟回拨、心跳窗口边界、签名碰撞 |
| `NodeMatcher` | `NodeCoreTest` | 含 10 条 | 五策略优先级、可见/可点优先、不可见 null、空选择器/空快照 null、跨包不匹配、8dp 容差 | density=0/超大容差、bounds 长度异常、文本大小写包含边界 |
| `NodeSelector` | `NodeCoreTest`、`MarkStoreCompatTest` | 若干 | JSON 省略空字段/schema 保留、bounds 四元素/长度异常、fromSnapshot | `fromNode`（AccessibilityNodeInfo 容错）、bounds 非 4 元素回退、`optLong` 类型错误 |
| `NodeSnapshot` | `NodeCoreTest` | 含 8 条 | 自包/SystemUI/他包过滤仍下钻、深度/节点上限截断、父子索引、null 根空快照、异常部分收集 | 循环引用/畸形树、`safeBounds` 非 4 元素、`fromRoot` 包名读失败分支 |
| `MarkMatch` | `NodeCoreTest`、`EngineTest` | 若干 | node-only 不入文字列表、节点候选过滤、首节点命中、跨包过滤 | 空 ids、禁用标记、`both` 文字兜底分支、`contains` 大小写/空白 |
| `CaptureResult` | `NodeCoreTest` | 含 3 条 | 有文字→both、仅文字→文字节点、仅 desc/class+bounds→node | 空文本+空 desc 边界、`from` 时间戳透传 |
| `CaptureSession` | `CaptureSessionTest` | 1 | 无无障碍服务 arm 拒绝、不留状态 | **目标前台延迟触发、root 不可读回退、trigger 显示失败/异常、超时/硬上限、会话覆盖、finish/cancel 各 reason、off-main 取消** |
| `McpServer` HTTP/信封 | `McpInspectTest` | 9 | inspectNativeBody 空/blank/非 JSON/error 对象/isError/缺 code/正常透传；errorEnvelope 回显 id/null id | **HTTP 请求行/头解析、Content-Length 上限 413、404 路径、body 读取截断、连接生命周期、端口占用回退、`info()` 状态、并发串行**；`McpBridge` native 调用与异常映射 |
| `UpdateFileProvider` | 无 | **0** | — | **文件名正则/目录穿越/canonical 校验/只读模式拒绝/query-insert-delete-update 抛异常**全部无测试 |
| `EgLog` FFI 边界 | 无 | **0** | — | 句柄有效性、非法 level/order/kind、session 线程绑定、导出锁、panic 兜底（Rust 侧未在 Android 构建复编） |

### 3.2 测试覆盖盲区（按风险排序）

1. **更新下载与安装全链路零覆盖**（R3-04/R3-11/R3-12）：网络请求、目录解析、直链解析、流式下载、包名/版本/签名校验、安装 Intent 均无测试，是 release 前最该补的纯函数/临时文件用例区。
2. **日志内核门面零覆盖**（R3-03）：native 缺失降级、缓存兜底、摘要/查询解析没有任何单测；日志是崩溃排障唯一通道，降级路径不可验证。
3. **MCP 仅覆盖信封纯函数**（R3-02/R3-06/R3-07）：HTTP 解析、限幅、生命周期、鉴权缺口无测试。
4. **`UpdateFileProvider` 零覆盖**（路径穿越/只读）：Provider 安全边界无回归测试。
5. **`TargetDetect` 无纯逻辑单测**：识别补全/URL 规范化分支多、正则密集，目前只靠 UI 串场间接覆盖。
6. **会话状态机仅 1 条拒绝用例**：超时/覆盖/异常/硬上限分支未覆盖。
7. **规则坏 JSON 回退未断言**：`Store.rules` 解析失败静默清空的行为没有测试锁定（也未验证是否应保留隔离副本）。
8. 测试运行于 `testBuildType=preview`，**release 变体不跑 JVM 单测**；main 代码的测试实际只在 preview 源码集下执行。

---

## 4) 构建 / Manifest / 资源静态审计结论

### 4.1 构建脚本

- **插件**：根 `build.gradle.kts` 仅声明 AGP `9.3.1`；`app/build.gradle.kts` `plugins` 只有 `com.android.application`，**未见显式 Kotlin Android 插件声明**，但存在 `kotlin { compilerOptions { jvmTarget=17 } }` 扩展与 `built_in_kotlinc` 编译产物。本机工作副本有已编译 `compilePreviewKotlin/compileReleaseKotlin` 输出，推测 AGP 9 内置 Kotlin 工具链；**插件解析方式需在干净构建环境确认**（前序 REVIEW-3.0 B0 同项，本次未复跑构建）。
- **版本**：`versionCode=170`、`versionName=3.0.0`；preview `applicationIdSuffix=.preview`、`versionNameSuffix=-preview.1`、`isDebuggable=true`、不混淆不裁资源；release 混淆 + 资源裁剪。
- **签名**：release 与 preview 共用 `keys/release.jks`，alias 固定 `appreplacer`；口令从 `keystore.properties` 读，缺文件/缺字段无 fail-fast（R3-09）。
- **ABI**：脚本未设 `abiFilters`；实际 jniLibs 仅 arm64-v8a + armeabi-v7a（R3-21）。
- **测试**：`testBuildType="preview"`，单测随 preview 变体；依赖 JUnit 4.13.2、Robolectric 4.14.1；`unitTests.isIncludeAndroidResources=true`。
- **BuildConfig**：`buildConfig=true`；生成字段 `DEBUG / APPLICATION_ID / BUILD_TYPE / VERSION_CODE / VERSION_NAME`（已核对 preview=true、release=false）。`App.kt` 仅反射引用 `McpService`，release 不引用该类。
- **资源值**：`resValue("string","app_name",...)` 按变体注入；`resValues=true`。
- **仓库**：google() + mavenCentral()，无私有仓库声明。

### 4.2 Manifest 审计

**主 Manifest（main）**

| 组件/权限 | 声明 | 审计结论 |
|---|---|---|
| 权限 | `QUERY_ALL_PACKAGES`、`INTERNET`、`REQUEST_INSTALL_PACKAGES`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`PACKAGE_USAGE_STATS`(protected) | `QUERY_ALL_PACKAGES` 为敏感权限，服务于活动名解析；上架需说明用途。无多余危险权限。 |
| `HomeActivity` | `exported=true`，LAUNCHER + HOME/DEFAULT 双 filter | 导出必要；HOME 分类用于临时桌面身份。 |
| `PinRequestActivity` | `exported=true`，PIN 快捷方式确认 action，`noHistory/excludeFromRecents` | 导出由系统快捷方式确认协议要求；无自定义权限。 |
| `ShortcutActivity` | `exported=true`，**无 intent-filter、无 permission** | 与前序 REVIEW-3.0 M2 一致：导出活动可被外部拉起并按 `rule_id` 解析规则；规则 id 为毫秒时间戳可枚举。属 R2 组件分区，此处仅登记 Manifest 侧事实。 |
| `SwapService` | `exported=true`，`permission=BIND_ACCESSIBILITY_SERVICE`，无障碍 filter + meta-data | 权限保护正确，仅系统可绑定。 |
| `ShizukuProvider` | `exported=true`，`permission=INTERACT_ACROSS_USERS_FULL`，authorities `${applicationId}.shizuku` | Shizuku SDK 标准声明，权限保护由 Shizuku 约束。 |
| `UpdateFileProvider` | `exported=false`，`grantUriPermissions=true`，authorities `${applicationId}.updates` | 导出关闭 + 单次授权；与 `Update.install` 拼接的 authority 一致。 |
| 进程 | 无 `android:process` | 单进程；`App.kt` 多进程注释过时（R3-19）。 |

**预览 Manifest（preview）**

| 组件/权限 | 声明 | 审计结论 |
|---|---|---|
| 权限 | `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS` | 与 `specialUse` FGS 匹配；SUBTYPE property 已填说明。 |
| `McpService` | `exported=false`，`foregroundServiceType=specialUse`，`stopWithTask=false` | 导出关闭；但服务销毁未停 socket（R3-06）；端点鉴权缺口见 R3-02。 |

### 4.3 资源审计

- **缺失/重复**：`strings/colors/styles/bools` 各 qualifier 一一对应；日/夜 `splash_background`、`splash_light_system_bars` 均有覆盖；v31 样式覆盖 12+ 开屏属性。未发现悬空资源引用（Kotlin 侧无 `R.string/R.color/R.bool` 直接引用；drawable 引用 `ic_sparkle_gloss(_dark)` 均存在）。
- **硬编码**：图标背景色在 drawable XML；界面颜色多在 Kotlin/UI 层（非本分区范围）。
- **密度兜底**：启动前景仅 xxxhdpi（R3-17）。
- **无障碍描述**：`a11y_desc` 指向服务说明，文案完整。
- **残留**：`app/build/` 内旧 debug 变体与 `DockProbe` 测试 XML 残留（R3-18），均被 `.gitignore` 排除，clean 可清。

### 4.4 ProGuard 结论

- 保留：`com.appreplacer.app.**` 整包（过宽，R3-08）、Shizuku/Rikka 包、微信两个 Parcelable 类及其 CREATOR、`com.elegantgeek.eglc.EgLog`。
- JNI 适配：EgLog 类成员被 keep，native 符号名与类/方法名绑定关系得以保留；preview 的 `McpBridge` 不进 release，无需 keep。
- 风险：整包 keep 使 release 混淆/瘦身基本不生效；微信 Parcelable 的包名/字段保留是必要的协议兼容。

### 4.5 Rust / FFI 边界结论

- **版本一致性**：vendor `EGLC/Cargo.toml` 与 `meta/VERSION` 均为 `0.13.0`；`EgLog.kt:525` 常量 `EGLC_VERSION="0.13.0"` 一致；`build.rs` 从 vendor manifest 注入 `EGLC_CRATE_VERSION`，避免复制常量漂移。
- **线程安全**：句柄注册表 `Mutex<HashMap<i64, Arc<Core>>>`；导出锁 `EXPORT_LOCK` 串行化导出；session 为 thread-local，跨线程 end 返回显式错误。
- **恐慌/ABI**：字符串/long/void 三类导出均 `catch_unwind(AssertUnwindSafe(...))`，panic 转错误文本/0；JNI 字符串读取失败归空串；返回 jstring 构造失败返回 null。
- **疑点**：`build_query` 两处 `JString::default()` 占位（R3-14）；MCP 桥 `handle(...).unwrap_or_default()` 吞错（R3-15）；`nativeClose` 未被 Kotlin 调用（R3-16）。
- **交付形态**：仓库内为预编译 `.so`，Rust 侧未在本次 Android 构建中重新编译；FFI 编译期正确性与真机加载行为需构建/真机确认。

---

## 5) 未验证项

1. **未运行 gradle 构建**：Kotlin 插件解析（R3 4.1）、签名口令缺失时 AGP 实际行为（R3-09）、R8 裁剪结果、APK 打包与 ABI 打包均未在干净环境复现。
2. **未复跑 304 个单测**：`failures=0 errors=0` 来自 `app/build/test-results` 历史缓存；本次仅静态核对 `@Test` 计数与覆盖点。
3. **真机行为未验**：MCP 同机其他应用可达性（R3-02）、native 库在非 arm ABI 上的加载降级（R3-03/R3-21）、下载重定向与校验（R3-04/R3-11）、会话状态机超时分支（R3-23）均需真机/模拟器验证。
4. **Rust 侧未逐行审计**：EGLC 内核（`reader/writer/query/export/sink/crash/format/json/record` 等）只核对 FFI 边界与版本；内核内部并发/溢出/解析问题不在本分区结论内。
5. **`JString::default()` 语义**：jni 0.21 是否为该类型提供安全 `Default` 实现，未在本地 cargo 缓存中核对源码（R3-14）。
6. **签名方案**：`verifyApk` 对 v1/v2/v3、多签名/轮换签名的实际判定行为未用样本 APK 验证（R3-04）。
7. **前序 REVIEW-3.0 的 H1（源码包内含签名口令）**：本次核对 3.0.0 tarball 清单仅含 `keystore.properties.example`，未含真实 `keystore.properties`/`keys/`；rc11 旧包问题不在本工作副本复核范围内。
8. **资源缩放效果**：低密度设备启动前景缩放表现（R3-17）未真机目检。
