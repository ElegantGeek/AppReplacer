# R1 分区代码审核笔记：替换引擎 / 无障碍服务 / 动作启动 / 快捷方式与活动页

- 审核范围：`app/src/main/kotlin/com/appreplacer/app/` 下引擎、无障碍服务、启动链路、快捷方式、活动页、小程序拉起、两个逆向 Parcelable，共 26 个文件（清单见第 2 节，均已逐行读完，未抽样）。
- 审核方式：只读静态审查；未构建、未运行模拟器/真机、未改动任何源码。
- 构建基线：`compileSdk=35`、`minSdk=26`、`targetSdk=34`（`app/build.gradle.kts:14,18,19`）。
- 严重度定义：阻断＝核心链路完全不可用/必崩；高＝可复现崩溃、数据丢失、安全漏洞；中＝功能缺陷/状态错乱/资源泄漏；低＝健壮性/一致性/兼容隐患。
- 与前份 `REVIEW-3.0.md` 的关系：前次已登记的 M2、L1、L7 等条目在本分区复核后仍成立的，下方给出本次独立证据，并标注“与前次重合”，不照抄原文。

---

## 1) 缺陷表

### R1-01 ｜ 中 ｜ 并发：诊断/去重集合跨线程使用非线程安全容器
- **文件:行号**：`SwapService.kt:113`（`seenA11yKeys: HashSet<String>`）、`:139`（`focusLogAtByKey: HashMap<String,Long>`）、`:143`（`diagOnce: HashSet<String>`）、`:148`（`usageDiagSigByPkg: HashMap<String,String>`）；写入点见 `:607-612`（`diagOnce`）、`:786-788`、`:596-603`、`:514-517`、`:1014`、`:1094`、`:751`。
- **触发条件**：20ms watch 轮询线程（`AppReplacer-engine-watch` HandlerThread）与无障碍回调/主线程（`onAccessibilityEvent` → `handleWindowState/handleContentChange`，以及 `retryMarks` 的 main Handler）并发运行，同时对上述集合做 `add`/`put`/`contains`/遍历。
- **实际后果**：`HashSet`/`HashMap` 跨线程结构性修改时可抛 `ConcurrentModificationException`，或条目丢失/去重失效；`diagOnce` 被两条路径共同 mutate，命中集合错乱后诊断去重失真。崩溃是否被吞取决于调用点：`watchTick` 有顶层 `catch (t: Throwable)`（`:329-331`），事件路径上的调用点未见同等包裹。
- **证据/推理**：
  ```kotlin
  // SwapService.kt:143
  private val diagOnce = HashSet<String>()
  ```
  `diagOnce("hit", …)` 在 `launchRule`（`:1014`，事件/重试主线程 + watch 线程都会进）；`diagOnce("rule", …)` 在 `nodeHitsForRules`（`:751`，watch 线程）与 `screenContains`（`:1094`，事件线程）；`diagOnce("snap", …)` 在 `nodeSnapshotFor`（`:1135`）。三条路径分属两个线程。
- **修复建议**：去重集合改用 `ConcurrentHashMap.newKeySet()` / `ConcurrentHashMap`（`putIfAbsent` 判重），或明确归到单线程并在该线程收口；`lastWatchActivityPkg/Class/Source/At` 等普通字段（`:102-105`）目前仅 watch 线程读写，可保留，加注释说明归属线程。
- **发布建议**：不必移除功能；上线前修掉容器类型。与前次 L1/L7 重合，复核仍在。

### R1-02 ｜ 中 ｜ 并发/锁：`launchRule` 持服务锁期间执行特权 shell 启动与等待
- **文件:行号**：`SwapService.kt:966`（`@Synchronized private fun launchRule`）→ `:1009` `launch(...)` → `Actions.kt:251-263` `launchActivity` → `PrivilegeLaunch.kt:64-80` `launchActivityData` → `:159-185` `startWithShizuku` / `:227-245` `startWithRoot` → `runPrivileged` 1200ms 等待（`:191-225`）。
- **触发条件**：watch 线程与主线程重试同时进 `launchRule`；其中一线程在 `this` 锁内做 `am start` 进程等待（Shizuku `newProcess` 反射 / `su -c`），最长 1.2s。
- **实际后果**：另一线程在锁外排队等待；特权启动变慢或 shell 挂起时，无障碍回调与标记重试被连带阻塞，表现为事件分发卡顿、拉起排队；锁内做 IPC/进程等待本身也是反模式。
- **证据/推理**：
  ```kotlin
  // SwapService.kt:966
  @Synchronized
  private fun launchRule(r: Rule, pkg: String, now: Long, ...): Boolean { ... }
  ```
  同步块覆盖了 `:1009` 的真实启动调用，而启动链路内有 `p.waitForTimeout(1200, …)` / `waiter.join(1200)`。
- **修复建议**：锁只保护规则/会话状态交接；把 `Actions.launch` 移出同步块（先在锁内拷贝所需规则与上下文，解锁后再启动）。
- **发布建议**：保留功能，修复锁粒度。

### R1-03 ｜ 中 ｜ 主线程阻塞：`cmd` 目标在主线程同步执行 `su`，最长 1.5s
- **文件:行号**：`Actions.kt:200`（`"cmd" -> ... runShell(target)`）、`:216-244`（`runShell`：`ProcessBuilder("su","-c",command).start()`，`waitFor(1500ms)`）；主线程入口 `ShortcutActivity.kt:22`（`Actions.launch(...)` 在 `onCreate`）；事件路径 `SwapService.kt:1009` 也可经 `launchRule → Actions.launch` 落到 `cmd`。
- **触发条件**：规则/快捷方式目标类型为 `cmd`，且由桌面快捷方式落点（主线程）或无障碍事件路径触发。
- **实际后果**：主线程被同步 shell 等待阻塞最多 1.5s；`su` 弹授权框或命令挂起时低端机存在 ANR 风险。`runShell` finally 只 `destroy()`，超时后已读输出截断到 200 字符。
- **证据/推理**：
  ```kotlin
  // Actions.kt:217-226
  val timeoutMs = 1_500L
  ...
  if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
      process.destroyForcibly(); Log.add("Command timeout ..."); false
  }
  ```
  `ShortcutActivity.onCreate` 直接调 `Actions.launch`，未切线程。
- **修复建议**：`cmd` 启动转 worker 线程执行，结果回主线程提示；快捷方式落点先 `finish` 再异步拉起；超时/退出码判定与日志保持现状即可。
- **发布建议**：若 release 仍保留 `cmd` 目标，必须先异步化；否则建议 release 屏蔽 `cmd` 类型。

### R1-04 ｜ 中 ｜ 状态误判：gh_ 小程序异步拉起却立即记成功并武装来源会话锁
- **文件:行号**：`Actions.kt:279-319`（`launchWxmp`）：`:288` 起裸 `Thread`，`:296-316` 异步查 token / Shizuku 投递，`:318` `return true`；`SwapService.kt:420-439`：`launched` 非空才 `engine.onLaunch(...)` 武装锁。
- **触发条件**：目标为 `gh_…` 原始 ID（`rawWechatTarget` 命中），且本地无微信桌面快捷方式记录、Shizuku/Root 不可用或投递失败。
- **实际后果**：worker 线程后续失败时（`:304-308` 代理不可用、`:312-316` 投递失败），上层 `launchRule` 已按成功记 Hit（`:1012-1016`），watchOnce 已据 `launched` 非空武装来源应用级锁；本次来源访问不再重试，用户侧表现为“该跳没跳”且无补救。
- **证据/推理**：
  ```kotlin
  // Actions.kt:317-318
  }, "wxmp-launch").start()
  return true   // 异步尚未发生，即按成功返回
  ```
  引擎锁在 `SwapService.kt:433-439` 依据“至少一发返回 true”落下。
- **修复建议**：异步结果回传后再 `engine.onLaunch`；worker 失败回调里释放/重置会话（`engine.reset()` 或对应来源开锁），避免假命中锁死本轮访问。
- **发布建议**：保留功能；修掉成功语义前，gh_ 小程序拉起属“预览可用”。

### R1-05 ｜ 中 ｜ 状态机/重试：整组目标全部启动失败时不武装引擎会话，500ms 节拍反复重试
- **文件:行号**：`SwapService.kt:401-411`（同 key 500ms 去重）、`:420-439`（`launched.isNotEmpty()` 才 `onLaunch`）；启动失败路径见 `Actions.kt:253-262`、`PrivilegeLaunch.kt:76-79`。
- **触发条件**：目标未安装 / 未导出 / 无 Shizuku 或 Root 授权，普通启动与特权降级均失败；来源包持续留在前台。
- **实际后果**：每 500ms 重走一遍启动链（PM 查询、可能的 shell 等待），耗电与日志刷屏；目标组件短暂可见时还可能在界面闪一下。失败既不进引擎锁，也没有退避计数。
- **证据/推理**：
  ```kotlin
  // SwapService.kt:408-410
  if (lastWatchAttemptKey == bundleKey && now - lastWatchAttemptAt < 500L) return
  lastWatchAttemptKey = bundleKey; lastWatchAttemptAt = now
  ```
  且 `:433` `if (launched.isNotEmpty()) engine.onLaunch(...)`——全失败则无锁。
- **修复建议**：加连续失败计数与指数退避（如 500ms → 2s → 8s），或对失败组合落一条短 TTL 冷却记录（复用 `releasedCombo` 思路）。
- **发布建议**：保留；修复退避前不建议 release 默认开启自动替换。

### R1-06 ｜ 中 ｜ 安全/暴露：`ShortcutActivity` 导出且无调用方校验，外部应用可借 `rule_id` 触发已存规则
- **文件:行号**：`AndroidManifest.xml:70-74`（`exported="true"`，无 intent-filter、无权限）；`ShortcutActivity.kt:14-25`（按 `rule_id` 查 `Store.rules` 后 `Actions.launch`）。
- **触发条件**：同设备任意第三方应用显式 `Intent().setComponent(...ShortcutActivity).putExtra("rule_id", …)` 拉起。
- **实际后果**：可被未授权反复唤起用户已保存规则对应的去处（应用/链接/小程序/已存快捷方式）。命令类去处无法被外部注入（目标值只来自本地规则库，见 `:15-19` 注释与 `Actions.launch`），故不构成任意命令执行，但属于未授权动作触发面。
- **证据/推理**：
  ```xml
  <!-- AndroidManifest.xml:70-74 -->
  <activity android:name=".ShortcutActivity" android:exported="true"
      android:excludeFromRecents="true" android:noHistory="true" />
  ```
  ```kotlin
  // ShortcutActivity.kt:15-16
  val rule = Store.rules(this).firstOrNull { it.id == id }
  if (rule == null || rule.targetValue.isBlank()) { ... }
  ```
- **修复建议**：先确认本应用自己生成的 pinned shortcut PendingIntent 在 `exported=false` 下仍可拉起；可行则改 `exported="false"`。若必须导出，校验调用方 UID/包名或加签名级校验。
- **发布建议**：release 前收敛导出面；与前次 M2 重合，复核仍在。

### R1-07 ｜ 中 ｜ IPC 阻塞：无障碍回调线程同步查询 180s 窗口 UsageEvents
- **文件:行号**：`SwapService.kt:813-817`（`handleWindowState`）、`:878-882`（`handleContentChange`）、`:938-942`（`retryMarks`）→ `UsageAccess.kt:118-142`（`currentActivityClass`，`queryEvents(end - 180_000, end)`）。
- **触发条件**：存在 `activity` 来源规则，窗口状态/内容变化事件到达；回调线程内同步走 UsageStats IPC 拿类名。
- **实际后果**：UsageStats 服务慢/被限时阻塞无障碍回调，延迟后续事件分发；部分 ROM 上事件堆积。`currentActivityClass` 仅在 `>=Q` 生效（`:119`），API 26/27/28 直接返回 null，但调用本身仍走了一次 `granted()` 检查。
- **修复建议**：活动类名解析挪到 watch 线程/异步快照，事件路径只做轻量包名判断；现有 `ActivityProbe`/watch 线程已有类名解析链路（`watchActivityClass` `:690-710`），事件路径可复用缓存。
- **发布建议**：保留；建议上线前在中低端 ROM 上测回调耗时。

### R1-08 ｜ 低 ｜ 健壮性：Shizuku 投递成功后不清空 `lastFailure`，失败原因残留
- **文件:行号**：`ShizukuIntentLauncher.kt:26`、`:103-118`（成功分支 `:111-113` 未重置 `lastFailure`）、`:127` `failure()`。
- **触发条件**：一次投递失败记下原因 → 后续某次投递成功 → 上层再调 `failure()` 展示。
- **实际后果**：回显上一次的陈旧失败原因，日志/提示误导排查。
- **修复建议**：成功后置 `lastFailure = ""`。
- **发布建议**：无需屏蔽功能。

### R1-09 ｜ 低 ｜ 资源/线程：特权 shell 超时后等待线程非 daemon 且残留
- **文件:行号**：`PrivilegeLaunch.kt:142-146`（`readShellOutput`）、`:196-200`（`runPrivileged`）：裸 `Thread { runCatching { p.waitFor() } }`，未设 daemon，`join(timeoutMs)` 后不中断。
- **触发条件**：shell 进程挂起超过 1.2s/1.5s 超时被 `destroy()`，但 waiter 仍阻塞在 `waitFor()`。
- **实际后果**：少量等待线程残留至进程退出；极端挂起场景累积。
- **修复建议**：等待线程设为 daemon；超时后 `destroy()` 再短 join 回收；进程句柄在 finally 关闭。
- **发布建议**：无需屏蔽功能。

### R1-10 ｜ 低 ｜ 健壮性（需真机确认）：兜底前台包名可被后台事件包名污染
- **文件:行号**：`SwapService.kt:211-213`（`foreground == null && eventPkg != null` 时写 `lastForegroundPkg = eventPkg`）、`:1274-1279`（`foregroundPackage` 最终回退 `lastForegroundPkg`）。
- **触发条件**：windows/root/UsageStats 均读不到前台时，收到一条后台应用事件，先把其包名写进缓存。
- **实际后果**：后续判断回退到该旧/后台包名，可能误判来源包，造成误触发或误拦截；具体是否复现依赖 ROM 上报行为。
- **修复建议**：缓存只在确认前台（focused/active 窗口命中）时写入；或给缓存加时间戳与过期窗口。
- **发布建议**：无需屏蔽；列入真机回归项。

### R1-11 ｜ 低 ｜ 兼容（需真机确认）：Shizuku `newProcess` 反射调用，版本签名漂移风险
- **文件:行号**：`PrivilegeLaunch.kt:113-120`（`shizukuShell`）、`:168-177`（`startWithShizuku`）：`getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)`。
- **触发条件**：安装的 Shizuku 版本调整了该内部方法签名/可见性/移除。
- **实际后果**：反射抛异常被 `catch (_: Throwable)` 吞掉，Shizuku 档静默失效，降级 Root/普通；无版本信息留痕。
- **修复建议**：优先用 Shizuku 公开 API；反射失败日志带上 Shizuku 版本号与方法签名。
- **发布建议**：无需屏蔽；需覆盖常用 Shizuku 版本验证。

### R1-12 ｜ 低 ｜ 兼容（需真机确认）：逆向 Parcelable 字段顺序靠推断，微信侧反序列化可能错位
- **文件:行号**：`LaunchParcel.java:24-85`（读序）vs `:88-150`（写序）；`AppBrandStatObject.java:10-30`（读）vs `:33-53`（写）；投递点 `ShizukuLauncherService.kt:21-33`。
- **触发条件**：extra 由本应用在 shell UID 进程构造，最终由微信进程 unparcel；字段顺序/类型与微信当前版本不一致时。
- **实际后果**：`userName`/`appId`/`path` 等字段错位或丢失，小程序拉起失败、参数错；严重时微信侧异常。当前应用自身流程只写不读，读构造器在本进程不被调用，故静态无法证明错位。
- **证据/推理**：写序中 `writeString("d")`（`:126`，类型枚举）、`writeDouble(0.0)`（`:134`）等位置与读序一一对应，人工比对未见明显错位；但布局属逆向推断，随微信版本可能漂移。
- **修复建议**：真机抓微信拉起日志核对 `userName/path/scene` 与入参一致；在两个 Java 文件头部标注基线微信版本；字段顺序变更需双端比对。
- **发布建议**：gh_ 小程序拉起保持 preview 定位，release 不承诺全版本可用。

### R1-13 ｜ 低 ｜ 数据一致性：SP JSON 读-改-写无并发锁；损坏时静默返回空
- **文件:行号**：`ActivityPageStore.kt:35-39`（`record`：load → upsert → save）、`:66-79`（decode 损坏返回空）；`Shortcuts.kt:155-160`（`upsert`）、`:162`（`find`）、`:137-147`（load 损坏返回空 list）。
- **触发条件**：UI 线程记录活动页/快捷方式，与配置导入覆盖（`ConfigTransfer.kt:237` `replaceAll`）或另一入口并发写。
- **实际后果**：后写覆盖先写，计数/条目丢失；JSON 损坏时 `load` 静默清空，用户看不到旧记录且无原始串可导出。当前写入方基本都在 UI 线程，触发概率低。
- **修复建议**：写路径串行化（单线程或锁）；解析失败时保留原始字符串供诊断导出，不直接丢。
- **发布建议**：无需屏蔽功能。

### R1-14 ｜ 低 ｜ 性能（需真机确认）：20ms 节拍遍历节点树，无背压与有效性校验
- **文件:行号**：`SwapService.kt:332`（20ms 重排）、`:384-388`（`scanPageText`）、`:1119-1152`（`nodeSnapshotFor` 读全树）、`:1242-1250`（`collectText` 深度 50 递归）。
- **触发条件**：候选规则带标记，复杂页面（RecyclerView/WebView/长列表）持续前台。
- **实际后果**：节点树遍历 CPU 占用偏高；在自有 HandlerThread 上读 `AccessibilityNodeInfo`，存在读到 stale 节点的风险。耗电/帧率影响需真机测量。
- **修复建议**：无标记候选时不扫树（现状已如此）；带标记场景可按页面稳定度降频；快照节点做有效性（ refreshed/attached）校验。
- **发布建议**：无需屏蔽；列入性能回归项。

### R1-15 ｜ 低 ｜ 兼容（需真机确认）：`ActivityProbe` 解析依赖 dumpsys 行格式
- **文件:行号**：`ActivityProbe.kt:32-33`（COMMAND）、`:165-166`（正则 `ActivityRecord\{…`）、`:137-156`（`parseTopActivity` 按 rank 取）。
- **触发条件**：定制 ROM / 新版 Android 调整 `dumpsys activity activities` 输出格式，或行内组件名被包裹形式变化。
- **实际后果**：解析为空，探针退化为 unavailable（有 30s 失败缓存兜底，`:29`）；同包页面区分能力下降，回退 UsageStats/事件类名。
- **修复建议**：解析失败时记录原始行样本；覆盖主流 ROM 与 Android 14/15 验证正则。
- **发布建议**：无需屏蔽；探针本就是诊断/补充手段。

### R1-16 ｜ 低 ｜ 健壮性：`CrashGuard.install` 标志非 volatile，重复安装判定单薄
- **文件:行号**：`CrashGuard.kt:8-12`。
- **触发条件**：单进程内重复 `install()`（当前仅 `App.onCreate` 与 `PinRequestActivity.onCreate` 调用）。
- **实际后果**：`installed` 普通布尔跨线程可见性无保证；当前无并发安装路径，实际风险低。处理器链：先记日志再转交 previous handler，不改变系统崩溃行为（`:14-21`），设计正确。
- **修复建议**：`installed` 加 `@Volatile`；登记备查即可。
- **发布建议**：无需屏蔽。

### 已核实为“非问题”的模式扫描结论
- `!!` 全分区仅 1 处：`Actions.kt:104` `val c = i.component!!`，上一行 `:103` 已判 `i.component != null`，安全。
- 无 `lateinit`、无 `TODO/FIXME/XXX/HACK`、无 `printStackTrace`、无业务代码内 `System.exit`/`killProcess`（`ShizukuLauncherService.kt:40` 的 `killProcess` 是 Shizuku 标准销毁事务 code 16777115，属预期）。
- `runCatching`/`catch` 包裹计数（按文件）：SwapService 26、Actions 13、PrivilegeLaunch 13、Shortcuts 28、LaunchTargets 4、PinRequestActivity 9、WeChatWxaShortcut 3、MiniPrograms 3、ShizukuIntentLauncher 2、UsageAccess 2、ActivityProbe 1、RecentsVisibility 1、App 1、CrashGuard 1。多数用于 PM/IPC/反射兜底，行为可接受；需要关注的是 `PrivilegeLaunch` 反射与 shell 异常被吞后无版本留痕（见 R1-11）。
- 同步原语：`ReplacementEngine` 7 个 `@Synchronized`、`SwitchGate` 4 个、`SwapService` 3 个（`refreshRuleCache`/`launchRule`/`nodeSnapshotFor`）、`ShizukuIntentLauncher` 6 处 `synchronized(lock)`、`Shortcuts.kt:194` 单例双检。引擎/闸门自身状态封装一致；问题集中在 `launchRule` 锁内做 IPC（R1-02）。

---

## 2) 已读确认清单（文件 + 行数 + 关键路径）

| # | 文件（`app/src/main/` 下） | 行数 | 关键路径/职责 |
|---|---|---:|---|
| 1 | `kotlin/com/appreplacer/app/engine/ReplacementEngine.kt` | 344 | 纯决策引擎：`evaluate` 来源/标记/目标锁/TTL/桌面重新武装；`onLaunch` 建会话；`candidates` 规则过滤；`isTargetForeground` 目标前台判定。全部 `@Synchronized`，无可变外部依赖。 |
| 2 | `kotlin/com/appreplacer/app/SwapService.kt` | 1310 | 无障碍服务主体：事件分发 `onAccessibilityEvent`、20ms watcher（HandlerThread）、`watchOnce` 整组拉起、事件路径 `handleWindowState/handleContentChange`、标记重试 `scheduleMarkRetry/retryMarks`、节点/文字扫描、窗口/Usage 诊断节流、活动类名解析。 |
| 3 | `kotlin/com/appreplacer/app/Actions.kt` | 349 | 所有去处统一执行入口：url/wxmp/alimp/shortcut/activity/broadcast/intent/cmd/app；三级启动链 `launchActivity`；`canResolve` 保存校验；`runShell` su 同步执行；`launchWxmp` 异步 Thread。 |
| 4 | `kotlin/com/appreplacer/app/ActivityTarget.kt` | 29 | 活动类名归一化匹配（`.X`/全类名/简写补全），纯字符串比较。 |
| 5 | `kotlin/com/appreplacer/app/TargetRules.kt` | 26 | 同包边界判定：app→同包拦；app→同包另活动允许；activity→同活动拦。 |
| 6 | `kotlin/com/appreplacer/app/LaunchTargets.kt` | 87 | 应用启动入口兜底：LAUNCHER → Leanback → CATEGORY_HOME → CATEGORY_LAUNCHER → 首个 exported MAIN。 |
| 7 | `kotlin/com/appreplacer/app/SwitchGate.kt` | 40 | 同规则 250ms 短去重；`@Synchronized` 封装。 |
| 8 | `kotlin/com/appreplacer/app/PrivilegeLaunch.kt` | 246 | 特权启动阶梯：Shizuku 反射 `newProcess` → Root `su`；`am start` 命令拼装与 shell quote；`runPrivileged` 退出码+输出双重判定；只读 shell `shell()`。 |
| 9 | `kotlin/com/appreplacer/app/ShizukuIntentLauncher.kt` | 128 | 绑定 Shizuku UserService 拿 `IPrivilegedLauncher` binder，等待 3s 超时；`launchWx` 投递；失败原因缓存。 |
| 10 | `kotlin/com/appreplacer/app/ShizukuLauncherService.kt` | 45 | shell/root UID 独立进程 UserService：构造 `LaunchParcel` 启 `AppBrandLaunchProxyUI`；标准销毁事务杀进程。 |
| 11 | `aidl/com/appreplacer/app/IPrivilegedLauncher.aidl` | 5 | 跨进程接口：`String launchWx(String userName, String appId, String path)`，空串=成功。 |
| 12 | `kotlin/com/appreplacer/app/UsageAccess.kt` | 172 | 使用情况授权检查（Q 前后分支）；`currentActivityClass`/`currentForegroundPackage`/`recentActivityEvents` UsageEvents 查询，异常兜底空。 |
| 13 | `kotlin/com/appreplacer/app/ActivityProbe.kt` | 167 | 异步 dumpsys 探针：单线程 daemon executor、成功 8s/失败 30s 缓存、3s 节流、失败批合并、正则解析 topResumedActivity。 |
| 14 | `kotlin/com/appreplacer/app/ActivityPage.kt` | 47 | 活动页数据类 + JSON 序列化/反序列化（坏字段跳过）。 |
| 15 | `kotlin/com/appreplacer/app/ActivityPageStore.kt` | 135 | 活动页 SP 存储：去重 upsert、500 条上限按 lastAt 淘汰、坏 JSON 条目跳过、导入 `replaceAll`。 |
| 16 | `kotlin/com/appreplacer/app/RecentsVisibility.kt` | 26 | 按 `hideRecents` 偏好给本应用任务根 Intent 加/去 EXCLUDE_FROM_RECENTS。 |
| 17 | `kotlin/com/appreplacer/app/Shortcuts.kt` | 404 | `SavedShortcut` 模型、`StaleInstallValidator` 失效校验（TTL+扫描间隔）、`ShortcutStore` SP 读写、`ShortcutAccess` LauncherApps 查询/pin/launch/标签。 |
| 18 | `kotlin/com/appreplacer/app/ShortcutActivity.kt` | 27 | 桌面快捷方式落点：按 `rule_id` 查本地规则后启动；不接收外部传入去处。 |
| 19 | `kotlin/com/appreplacer/app/WeChatWxaShortcut.kt` | 149 | 读微信 `getWxaInfo` provider 拿已签 token，投导出的 `WXShortcutEntryActivity`（type 1023），免特权入口。 |
| 20 | `kotlin/com/appreplacer/app/MiniPrograms.kt` | 163 | 微信/支付宝小程序识别与校验：gh_ 原始 ID、URL Link、Scheme、AppID 正则；jumpWxa URI/launchArgs 拼装；`validationError` 保存校验。 |
| 21 | `kotlin/com/appreplacer/app/PinRequestActivity.kt` | 84 | 接收系统 CONFIRM_PIN_SHORTCUT：accept 后把条目写入 `ShortcutStore`，整段 Throwable 兜底。 |
| 22 | `kotlin/com/appreplacer/app/App.kt` | 27 | 进程级引导：`Log.init`、`CrashGuard.install`；debug 反射起 MCP 前台服务（release R8 移除）。 |
| 23 | `kotlin/com/appreplacer/app/CrashGuard.kt` | 24 | 全局未捕获异常写运行日志，再转交原 handler。 |
| 24 | `java/com/tencent/mm/plugin/appbrand/launching/params/LaunchParcel.java` | 168 | 逆向微信同名 Parcelable：userName/appId/path/statObject + 大量占位字段；写序与读序人工比对一致。 |
| 25 | `java/com/tencent/mm/plugin/appbrand/report/AppBrandStatObject.java` | 71 | 逆向统计对象 Parcelable；写序 19 字段、读序 19 字段。 |
| 26 | `kotlin/com/appreplacer/app/engine/ReplacementEngine.kt` 之外引用核对：`SwapService.kt` 内调用的 `Store/Mark/MarkMatch/NodeMatcher/NodeSnapshot/NodeThrottle/CaptureSession/MarkPick/MarkOverlay/WindowDiag/DiagDedup` 均为分区外文件，仅核对调用契约，未在本分区逐行展开。 | — | 见第 4 节未验证项。 |

补充：Manifest 核对 `AndroidManifest.xml`（112 行）——`HomeActivity` LAUNCHER+HOME、`PinRequestActivity` 导出收系统 pin 请求、`SwapService` 导出但绑 `BIND_ACCESSIBILITY_SERVICE`、`ShizukuProvider` 导出且 `INTERACT_ACROSS_USERS_FULL`、`UpdateFileProvider` 非导出。`ShortcutActivity` 导出问题见 R1-06。

---

## 3) 真机/ROM 条件依赖与发布建议

| 功能 | 代码层依赖条件 | 代码稳定性判断 | keep / remove-preview 建议 |
|---|---|---|---|
| 应用/活动来源自动替换（普通启动） | 无障碍权限；目标导出 Activity 或可解析 Launcher Intent | 决策引擎纯逻辑闭环；事件+watcher 双路径；主要残余风险是并发集合（R1-01）、锁内 IPC（R1-02）、失败无退避（R1-05） | **keep**，修 R1-01/02/05 后可 release |
| 非导出 Activity 特权启动（Shizuku/Root） | Shizuku 已授权 或 Root 可用；反射 `newProcess` 随版本漂移（R1-11） | 三级链降级完整；反射失败被静默吞掉，版本留痕不足 | **keep（条件性功能）**；无特权设备自动降级普通启动，不需移除 |
| 活动页记录（`ActivityPageStore`） | 无特权依赖，SP 本地 | 逻辑闭环；并发 RMW 与损坏静默清空（R1-13） | **keep** |
| 桌面快捷方式读取/pin/启动 | 需 AppReplacer 持有 HOME 角色/Shortcut Host 权限；多用户序列化 | `ShortcutAccess` 各分支有兜底；pin 后回读确认；启动有 TIRAMISU+ PendingIntent 兜底 | **keep**；非桌面身份时查询为空属预期 |
| 微信 gh_ 小程序免特权 token 入口 | 本机微信曾用过该小程序（provider 有记录）；微信版本兼容 | 依赖微信 provider 列名/IntentInfo JSON 与 entry 组件名；失败回退 Shizuku 代理 | **preview**；R1-04 假命中与 R1-12 Parcelable 错位需真机确认 |
| 微信小程序 Shizuku 代理（LaunchParcel 投递） | Shizuku/Root；微信 `AppBrandLaunchProxyUI` 组件存在且接受逆向 Parcelable | Parcelable 布局逆向推断（R1-12），shell UID 启未导出组件 | **preview**；release 不承诺全微信版本可用 |
| 支付宝小程序 Scheme 拉起 | 支付宝已安装；Scheme 后台声明 | 显式包名+系统解析兜底 | **keep**（轻量路径） |
| `cmd` shell 目标 | Root；主线程同步执行（R1-03） | 阻塞 ANR 风险 | **release 建议屏蔽**，或先异步化再开放 |
| UsageStats 活动类名补充 | 使用情况访问授权；API 29+ 才有 className | 查询在回调线程阻塞（R1-07）；无授权时各回退路径完整 | **keep**，解析挪异步后 release |
| ActivityProbe dumpsys 探针 | Shizuku/Root；ROM 输出格式稳定 | 正则解析脆弱（R1-15），仅诊断/补充用途，失败有缓存兜底 | **keep（诊断级）** |
| 隐藏最近任务 | 无特权；任务根 Intent 标记 | 逻辑简单，`runCatching` 兜底 | **keep** |

---

## 4) 未验证项（静态审查无法定论，需真机/出包核对）

1. **编译与构建**：本分区未跑构建；Kotlin/Android 编译错误、R8 裁剪、aidl 生成均未验证（前次 REVIEW-3.0 B0 提及的插件声明问题不在本分区源码内，未复核）。
2. **Parcelable 双端一致性**：`LaunchParcel`/`AppBrandStatObject` 字段顺序仅静态人工比对；微信进程实际 unparcel 是否错位、`path/userName/scene` 是否正确，需真机抓微信日志核对，并覆盖多个微信版本（R1-12）。
3. **Shizuku 版本兼容**：反射 `newProcess` 在当前安装 Shizuku 版本是否可用、新版是否改签名，需装多版本实测（R1-11）。
4. **并发崩溃是否实际发生**：R1-01 的 CME 取决于线程交错时机；静态可见集合跨线程共享，运行时是否抛异常需日志/压测确认。
5. **节点树读取稳定性**：watch 线程读 `AccessibilityNodeInfo` 是否出现 stale/失效节点、20ms 遍历在复杂页面的耗电与帧率，需真机性能回归（R1-14）。
6. **UsageStats/dumpsys 在定制 ROM 上的行为**：回调线程查询耗时、事件类名返回率、探针正则命中率，需覆盖主流国产 ROM（R1-07、R1-15）。
7. **前台包名污染**：R1-10 仅在 windows/root/Usage 三路径同时读不到时才触发，是否复现取决于 ROM 上报，需真机复现。
8. **分区外依赖契约**：`Store.rules/marks` 的 JSON 损坏策略、`MarkMatch` 命中语义、`NodeSnapshot`/`NodeMatcher` 有效性、`CaptureSession`/`MarkPick` 状态交接，属其他分区范围，本笔记只核对了调用签名，未深入其实现。
9. **PendingIntent/快捷方式可拉起性**：`ShortcutActivity` 改 `exported=false` 后，本应用历史 pinned shortcut 的 PendingIntent 是否仍可唤起，需真机验证后再决定导出收敛方案（R1-06）。
