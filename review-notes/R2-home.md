# R2 分区代码审核笔记：HomeActivity UI 逻辑 / 配置导出导入 / 反馈页 / 通用 UI 工具

- 审核日期：2026-12-18
- 审核方式：只读静态走查，未构建、未安装、未操作设备
- 审核范围：`HomeActivity.kt`（6539 行，分段完整读完）、`ConfigTransfer.kt`、`FeedbackActivity.kt`、`Ui.kt`、`res/values*`、`res/mipmap-anydpi-v26`、`res/xml/swap_service.xml`、`drawable/ic_launcher_bg.xml`，并交叉核实 `Core.kt`（Rule/Mark/Store）、`Shortcuts.kt`（SavedShortcut/ShortcutStore/ShortcutAccess）、`ActivityPage.kt`、`ActivityPageStore.kt`、`app/build.gradle.kts`、`AndroidManifest.xml`。
- 严重度定义：**阻断**=核心链路完全不可用/必崩；**高**=可复现崩溃、数据丢失、安全漏洞；**中**=功能缺陷/状态错乱/资源泄漏；**低**=健壮性/一致性问题。推测未证实的标注「需真机确认」。
- 与 `REVIEW-3.0.md` 的关系：该报告已记录的 M4（反馈 WebView 混合内容）、L9（旧版 startActivityForResult）等在本文中以代码行号细化证据，不重复展开历史结论。

---

## 1) 缺陷表

### R2-01 ｜ 高 ｜ 导入成功后内存列表未刷新，页面仍展示旧配置
- **文件:行号**：`HomeActivity.kt:5980-6001`（handleImportConfig）、`HomeActivity.kt:596-612`（refreshStateUnsafe）
- **标题**：导入从设置卡内发起，牌堆非空，导入后 `rules/marks/shortcuts` 字段被旧对象卡住
- **触发条件**：诊断页 → 星芒球 → 设置 → 导入配置，选择 JSON 成功。此时 `cards` 里一直挂着设置卡（非空）。
- **实际后果**：`refreshState("import config", force = true)` 进入 `refreshStateUnsafe`，只有 `if (cards.isEmpty()) { rules = freshRules; marks = freshMarks; shortcuts = freshShortcuts }` 才替换内存字段；牌堆非空时**不替换**。随后 `renderPage(true)` 仍按旧字段渲染，导入的规则/标记/快捷方式在界面上不可见（活动页列表因每次从 `ActivityPageStore.load()` 重读而例外）。用户以为导入失败，或在重启 Activity 前看到新旧混杂状态。
- **证据代码**：
  ```kotlin
  // HomeActivity.kt:608-612
  if (cards.isEmpty() && dataChanged) {
      rules = freshRules
      marks = freshMarks
      shortcuts = freshShortcuts
  }
  ```
  导入入口 `diagSettingsCard` → `pushCard(...)`，`cards` 必然非空。
- **修复建议**：导入成功后无条件把 fresh 列表赋回字段（不要加 `cards.isEmpty()` 条件），或先 `closeAll()` 再 `refreshState(force = true)`；导入完成后可主动关闭设置卡。
- **release 处置**：不必移除功能，但修复前不建议在 release 开启导入入口。

### R2-02 ｜ 高 ｜ 配置导入/导出的 IO、JSON 解析、落盘全部在主线程，无大小上限
- **文件:行号**：`HomeActivity.kt:5936-5948`（exportConfig）、`HomeActivity.kt:5964-5977`（handleExportConfig）、`HomeActivity.kt:5980-6001`（handleImportConfig）
- **标题**：主线程读全文 / 解析大 JSON / 写文件，条目多时 ANR 或 OOM
- **触发条件**：规则/标记/快捷方式数量较多（数百条以上），导出文件被其它设备改写得很大，或选择一个超大 `.json` 导入。
- **实际后果**：
  - 导入：`openInputStream(...).bufferedReader().use { it.readText() }` 把整文件读进主线程内存，再 `JSONObject(text)` 整树解析，再 `ConfigTransfer.apply` 逐条写 SP；主线程长阻塞 → ANR；超大文本 → 堆内存峰值过高 OOM。
  - 导出：`ConfigTransfer.snapshot` 读库 + `serialize` 整树拼接 + `out.write(text.toByteArray())` 全部主线程。
  - 全程没有文件大小上限（如 5MB）或条目数上限保护。
- **证据代码**：
  ```kotlin
  // HomeActivity.kt:5981-5983
  val text = runCatching {
      contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
  }.getOrNull()
  ```
- **修复建议**：解析/读写移到后台线程，主线程只做结果回调与 UI 刷新；导入前先 `openInputStream().available()` 或流式读取做大小闸门；`parse` 内限制数组长度。
- **release 处置**：修复前建议把「导入配置」入口降为 preview。

### R2-03 ｜ 高 ｜ 导入回滚不完整：已固定到桌面的快捷方式不会被撤销；回滚写盘是异步 apply
- **文件:行号**：`ConfigTransfer.kt:221-256`（apply / catch 回滚）、`ConfigTransfer.kt:239-243`
- **标题**：先 pin 桌面快捷方式、后存 SP；中途异常时回滚不反 pin，且回滚用 `apply()` 异步落盘
- **触发条件**：导入快照含快捷方式；`ShortcutAccess.pin(...)` 成功把新条目固定到桌面，但随后 `ShortcutStore.save(rebound)` 或任一 `Store.save*` 抛异常。
- **实际后果**：
  1. catch 块只回滚 rules/marks/theme/hideRecents/pages/shortcuts 的 SP 字符串，**不会把刚 pin 到系统桌面的快捷方式移除**，桌面残留用户不想要的图标。
  2. 回滚用 `edit().apply()`（246-253）异步写入；紧接着 `throw t`，回滚提交不保证先于崩溃/进程死亡落盘，极端情况下半成品配置留在盘上。
- **证据代码**：
  ```kotlin
  // ConfigTransfer.kt:239-243
  val rebound = rebindShortcuts(snapshot.shortcuts, PackageInstallChecker.pm(ctx))
  if (ShortcutAccess.hasHostPermission(ctx)) {
      runCatching { ShortcutAccess.pin(ctx, rebound.filterNot { it.stale }) }
  }
  ShortcutStore(ctx).save(rebound)
  ```
- **修复建议**：调整顺序——先落盘 ShortcutStore，再 pin；或回滚路径记录「本次新 pin 的 key」并反向 unpin；回滚 SP 改 `commitSync()`（导入失败路径可接受同步写）。
- **release 处置**：修复前不建议 release 开启导入。

### R2-04 ｜ 中 ｜ 导入的主题 / 隐藏最近任务偏好写入后，当前界面不刷新
- **文件:行号**：`ConfigTransfer.kt:233-237`、`HomeActivity.kt:5988-5997`
- **标题**：apply 改了 `theme_mode` / `hide_recents`，Activity 的 `skin` 与诊断页卡片不重建
- **触发条件**：导入一份 theme=night（或 light、system）、hideRecents=true 的快照。
- **实际后果**：SP 已变，但 HomeActivity 的 `skin: Skin` 字段仍是旧值，设置卡/权限卡继续按旧配色绘制；「隐藏最近任务」状态卡也不更新，要等下次重建 Activity。
- **修复建议**：导入成功后比较主题是否变化，变化则 `recreate()`；否则 `closeAll()` + `renderPage(true)`，并刷新诊断页权限卡。
- **release 处置**：随 R2-01 一并修复。

### R2-05 ｜ 中 ｜ 导入校验只做顶层格式与空值，嵌套条目类型 / 枚举 / 去重未校验
- **文件:行号**：`ConfigTransfer.kt:113-146`（parse）、`ConfigTransfer.kt:154-198`（各 list 读取）、`Core.kt:33-46 / 82-97`（Rule.from/Mark.from）、`Shortcuts.kt:47-57`（SavedShortcut.from）、`ActivityPage.kt:31-46`
- **标题**：条目解析全用 `optString/optBoolean/optJSONArray`，非法类型与非法枚举被静默默认化并落盘
- **触发条件**：导入手工构造或被损坏的 JSON：`enabled` 传字符串、`markIds` 传对象、`sourceKind/targetKind/markKind/source` 传未知枚举、`id` 重复、`userSerial` 类型错误等。
- **实际后果**：`Rule.from`/`Mark.from` 对缺省字段给默认值，类型不符时 Android `optBoolean/optJSONArray` 多回退默认，不抛错；坏条目被原样写进 SP，后续引擎读到非法 kind 可能匹配异常或静默不触发。`ConfigTransfer` 文档声称「字段结构与数据类型校验」，实际只校验了顶层 `format/version/prefs`。
- **证据代码**：
  ```kotlin
  // Core.kt:33-45
  fun from(o: JSONObject) = Rule(
      id = o.optString("id"),
      enabled = o.optBoolean("enabled", true),
      markIds = o.optJSONArray("markIds")?.let { ... } ?: emptyList(),
      ...
  )
  ```
- **修复建议**：条目级显式类型检查（`get("enabled") is Boolean`、`markIds is JSONArray`），kind 走枚举白名单，导入时按 `id/key` 去重；校验不过整条拒绝并回 `BadEntry`。
- **release 处置**：随导入功能分级。

### R2-06 ｜ 中 ｜ 应用 / 活动选择器在主线程同步查询 PackageManager
- **文件:行号**：`HomeActivity.kt:3542-3543`（pushAppPicker → loadApps）、`HomeActivity.kt:6249-6287`（loadApps）、`HomeActivity.kt:3652-3669`（pushActivityPicker 主线程 PM 查询）
- **标题**：首次打开选择器在主线程做三组 PM 查询 + 全部 label 加载
- **触发条件**：设备安装应用较多（数百个），第一次从规则编辑器点「选择应用」。
- **实际后果**：`queryIntentActivities(LAUNCHER)`、`queryIntentActivities(HOME)`、`getInstalledApplications(MATCH_ALL)` 三次主线程遍历，逐包 `loadLabel`；首开选择器明显掉帧甚至 ANR。活动选择器同样在主线程 `getPackageInfo(GET_ACTIVITIES)` + 两次 `queryIntentActivities`。
- **修复建议**：PM 查询与 label 加载放后台线程，回主线程填表；选择器先显示骨架/空态，列表就绪后回填。
- **release 处置**：可留 release，但需后台化。

### R2-07 ｜ 中 ｜ 反馈 WebView：JS / DOM 存储 / 数据库 / 混合内容全开，外链未做白名单
- **文件:行号**：`FeedbackActivity.kt:36`（硬编码 FORM_URL）、`FeedbackActivity.kt:112-123`（settings）、`FeedbackActivity.kt:125-131`（shouldOverrideUrlLoading）
- **标题**：外部 WPS 表单页承载在应用内 WebView，安全面偏大
- **触发条件**：打开「反馈」；表单页内跳转 http 子资源、或拉起外部 scheme。
- **实际后果**：
  - `javaScriptEnabled=true`、`domStorageEnabled=true`、`databaseEnabled=true`、`mixedContentMode=MIXED_CONTENT_COMPATIBILITY_MODE`（允许 https 页加载 http 子资源）。
  - `shouldOverrideUrlLoading` 对非 http/https scheme 直接 `startActivity(ACTION_VIEW, uri)`，未做 scheme 白名单（可被页面唤起任意可处理该 scheme 的应用）。
  - 表单 URL 硬编码第三方 WPS 云文档，表单下线/改版时反馈页不可用。
- **证据代码**：
  ```kotlin
  // FeedbackActivity.kt:113-121
  javaScriptEnabled = true
  domStorageEnabled = true
  databaseEnabled = true
  mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
  ```
- **修复建议**：混合内容改 `MIXED_CONTENT_NEVER_ALLOW`；外链 scheme 白名单（tel:/mailto:/https 等）；评估反馈是否改为系统浏览器打开；对 URL 做可配置化。
- **release 处置**：建议 release 先屏蔽反馈入口（或改系统浏览器打开），WebView 内嵌版移 preview。（与 REVIEW-3.0 M4 对应，此处补行号证据。）

### R2-08 ｜ 中 ｜ 反馈页错误判定把子帧错误当成主帧失败；文件选择结果未做 URI 权限说明
- **文件:行号**：`FeedbackActivity.kt:138-145`（onReceivedError）、`FeedbackActivity.kt:162-186`（onShowFileChooser）、`FeedbackActivity.kt:222-232`
- **标题**：子资源加载失败误报整页失败；文件回调边界处理偏薄
- **触发条件**：表单页某个图片/脚本子帧 404 或被阻断；或在表单里触发附件选择。
- **实际后果**：
  - `onReceivedError` 用 `request?.isForMainFrame != false` 判断，`null` 被当作主帧，子帧错误也会 `showLoadError()` 盖住整页。
  - 文件选择器拉起 `ACTION_GET_CONTENT`/`createIntent()`，结果 URI 未申请 `takePersistableUriPermission`（本场景只读一次影响有限，但复用 URI 时会失效）；`fileCallback` 在 `onDestroy` 兜底置空，逻辑基本正确。
- **修复建议**：主帧判定显式 `request?.isForMainFrame == true`；子帧错误只记录日志；附件场景按需持久化读权限。
- **release 处置**：随 R2-07。

### R2-09 ｜ 中 ｜ 生命周期结束后未移除延迟回调，匿名 Runnable 持有 Activity
- **文件:行号**：`HomeActivity.kt:6334-6336`（onResume 550ms postDelayed）、`HomeActivity.kt:381-396`（renderPage 280ms postDelayed）、`HomeActivity.kt:4702`（collapseRunnable）、`HomeActivity.kt:4732-4734`（restoreCards 360ms postDelayed）
- **标题**：挂在 decorView / overlay 上的延迟任务在 onDestroy 未 removeCallbacks
- **触发条件**：页面跳转 / 旋转 / 系统回收，Activity 在延迟任务到期前销毁。
- **实际后果**：Runnable 匿名捕获 `this@HomeActivity`，销毁后仍排队执行；多数回调内有 `isFinishing/isDestroyed` 判空兜底，但 `restoreCards` 的 360ms 回调（4732）与 `renderPage` 背景快照回调（381）判据不完整，存在短生命周期泄漏与「销毁态摸 View」风险。
- **修复建议**：`onDestroy` 统一 `window.decorView.removeCallbacks(null)` / `overlay.removeCallbacks`，并置空 `collapseRunnable`；所有 postDelayed 回调首行判 `isFinishing/isDestroyed`。
- **release 处置**：应修。

### R2-10 ｜ 中 ｜ 清空缓存时在主线程新建并销毁 WebView
- **文件:行号**：`HomeActivity.kt:5917-5933`（clearAppCache）
- **标题**：`WebView(this)` 构造 + `clearCache(true)` + `destroy()` 跑在主线程
- **触发条件**：设置 → 浏览器 → 清除应用缓存。
- **实际后果**：WebView 首次构造会触发内部初始化/Provider 装载，主线程同步执行可能卡顿；该实例仅为清缓存而建，销毁路径在部分机型上若与初始化线程不一致会告警。
- **修复建议**：WebView 构造/销毁移后台线程；或复用反馈页实例；目录删除本身已在子线程，可一并把 WebView 清理放进去。
- **release 处置**：低优先级修复。

### R2-11 ｜ 中 ｜ 应用列表进程内永久缓存，安装/卸载后选择器不刷新
- **文件:行号**：`HomeActivity.kt:3543`（`if (appList.isEmpty()) appList = loadApps()`）、`HomeActivity.kt:125`（`appList` 字段）
- **标题**：`appList` 只在空时加载，生命周期内不失效
- **触发条件**：打开过一次应用选择器后，在其它应用里新装/卸载应用，再回到本应用打开选择器。
- **实际后果**：列表仍是旧快照，新装应用选不到、已卸载应用仍显示（点开再报错），直到进程重启。
- **修复建议**：`onResume` 或进入选择器时对比 PM 包集合版本号/数量，变化则重新 `loadApps()`；给缓存加 TTL。
- **release 处置**：应修。

### R2-12 ｜ 中 ｜ 主题切换直接 `recreate()`，牌堆与编辑器草稿全部丢失
- **文件:行号**：`HomeActivity.kt:5784-5789`（themeChip 点击 → recreate）、`HomeActivity.kt:6393-6396`（onSaveInstanceState 只存 page）
- **标题**：切主题重建 Activity，未保存的规则草稿、打开的卡片、选中态全部清空
- **触发条件**：在规则编辑器 / 任意卡片打开时点「白天/夜晚/跟随系统」。
- **实际后果**：`recreate()` 后 `cards`、`selected`、`expanded*Groups`、编辑器内 `sv/sl/tvv/...` 局部草稿全部丢失；`savedInstanceState` 只保存 `page`，不恢复牌堆。
- **修复建议**：切换前 `closeAll()` 并把草稿写入 instance state；或不重建，直接遍历现有 View 重刷 `skin`（皮肤字段下沉到控件）。
- **release 处置**：应修。

### R2-13 ｜ 中 ｜ 临时桌面角色拒绝授权后回调悬挂
- **文件:行号**：`HomeActivity.kt:6357-6380`（requestHomeRole）、`HomeActivity.kt:6382-6391`（consumeRoleCallback）
- **标题**：角色请求被拒/取消时 `pendingRoleCallback` 未清空
- **触发条件**：弹系统桌面选择器后用户取消或选择了原桌面（未把身份给本应用）。
- **实际后果**：`consumeRoleCallback` 仅在 `hasHostPermission()` 为真时才执行并清空回调；拒绝路径回调滞留，直到下一次拿到身份才被消费，期间状态错乱（例如「我已切换，开始读取」再次回来才触发旧回调）。
- **修复建议**：`onActivityResult(SHORTCUT_ROLE_REQUEST)` 里按 `resultCode` 处理：非 `RESULT_OK` 或未持身份则 `pendingRoleCallback = null`。
- **release 处置**：应修。

### R2-14 ｜ 中 ｜ 导入时快捷方式 stale 判定依赖 PM，工作资料/离线包可能误标
- **文件:行号**：`ConfigTransfer.kt:263-270`（rebindShortcuts）、`Shortcuts.kt:64-69`
- **标题**：`isInstalled` 失败即标 stale，查询异常与真卸载不分
- **触发条件**：快照里的目标包在工作资料/多用户空间，或 PM 查询瞬时失败。
- **实际后果**：误标的快捷方式在识别页显示「已失效」并可被一键清理，用户数据被误删风险。
- **修复建议**：区分「查询失败」与「确认未安装」；查询异常时保留原 stale 标记，不翻转。
- **release 处置**：健壮性修复。

### R2-15 ｜ 低 ｜ 按钮 onDraw 每帧分配 Paint / 重复 setTextColor
- **文件:行号**：`Ui.kt:357-364`（GhostButton.onDraw 每次 new Paint）、`Ui.kt:319-328`（AccentButton.onDraw 每帧 `setTextColor(skin.accent)`）
- **标题**：绘制路径存在每帧小对象分配与无效化链路
- **触发条件**：卡片拖动、动画、重绘期间。
- **实际后果**：每帧 `Paint` 分配增加 GC 压力；`setTextColor` 内部触发 invalidate，onDraw 内调用存在反复无效化风险（量小，观察为主）。
- **修复建议**：Paint 提为字段复用；颜色在 `skin` setter 里写入，onDraw 只画。
- **release 处置**：可选优化。

### R2-16 ｜ 低 ｜ Sparkle 星芒位图静态常驻、不回收、未做采样
- **文件:行号**：`Ui.kt:464-496`（Sparkle.bitmap）
- **标题**：进程级 static 缓存两份大图，解码未指定配置/采样
- **触发条件**：绘制星芒后进程长期驻留（本应用含常驻服务，符合）。
- **实际后果**：`light/dark` 两份解码位图 static 持有不释放；未用 `inPreferredConfig`/inSampleSize，高密度图占内存偏高。
- **修复建议**：弱引用缓存；按需解码并回收旧位图；确认 webp 实际尺寸。
- **release 处置**：可选优化。

### R2-17 ｜ 低 ｜ Toggle 抬起事件未做控件内命中边界校验
- **文件:行号**：`Ui.kt:586-607`（Toggle.onTouchEvent）
- **标题**：ACTION_UP 直接翻状态，手指滑出控件后抬手仍切换
- **触发条件**：按下开关后手指移出控件范围再抬起。
- **实际后果**：误触切换；与系统 Switch 行为不一致。
- **修复建议**：UP 时校验 `e.x/e.y` 在 `[0,width]/[0,height]` 内，否则按 CANCEL 处理。
- **release 处置**：可选修复。

### R2-18 ｜ 低 ｜ 高级权限展开测量对子节点数做硬编码假设
- **文件:行号**：`HomeActivity.kt:763-764`、`HomeActivity.kt:773-774`（`advancedBox.getChildAt(0/1)`）
- **标题**：假定 advancedBox 恒有 2 个子项，不足时 NPE
- **触发条件**：后续重构增删 Root/Shizuku 子卡，或某分支未 addView 就触发展开测量。
- **实际后果**：`getChildAt` 返回 null → 解引用 NPE（当前固定 2 子项，现存路径不触发，属脆弱点）。
- **修复建议**：取值前判空，子项不足走兜底高度。
- **release 处置**：健壮性。

### R2-19 ｜ 低 ｜ 日志导出在主线程全量拼字符串并写 MediaStore
- **文件:行号**：`HomeActivity.kt:6196-6247`（exportLog）
- **标题**：`Log.all()` 全量拼接 + MediaStore 插入/写流在主线程
- **触发条件**：日志接近 4096 条上限时导出。
- **实际后果**：主线程字符串拼接与磁盘写入短阻塞；MediaStore insert 失败抛 `IllegalStateException` 已被 runCatching 兜住。
- **修复建议**：组装与写盘移后台线程，主线程弹 Toast。
- **release 处置**：可选。

### R2-20 ｜ 低 ｜ markStale 在 onCreate / refreshState 主线程逐条查 PM
- **文件:行号**：`HomeActivity.kt:199`、`HomeActivity.kt:600`
- **标题**：快捷方式失效核对随主线程刷新执行
- **触发条件**：快捷方式较多，回前台 / 刷新诊断页。
- **实际后果**：逐条 PM 查询在主线程（虽有 3s 缓存，冷启动首查仍集中）。
- **修复建议**：失效核对放后台批量执行，结果回主线程刷新。
- **release 处置**：可选。

### R2-21 ｜ 低 ｜ 资源一致性：夜间图标底色与夜间开屏底色不一致；字符串资源极少
- **文件:行号**：`drawable-night/ic_launcher_bg.xml`（#070A09）、`values-night/colors.xml`（splash #FF000000）、`values/strings.xml`（仅 a11y_desc）
- **标题**：夜间图标底 ≠ 夜间开屏黑；app_name 依赖 resValue 注入
- **触发条件**：桌面图标在夜间模式；构建非 release/preview 变体（当前未配置 debug 类型）。
- **实际后果**：图标底色与开屏遮罩存在轻微色差；`app_name` 无默认字符串，缺少 resValue 的变体构建会缺资源。
- **修复建议**：夜间图标底统一为纯黑；补一条默认 `app_name` 字符串兜底。
- **release 处置**：可选。

### R2-22 ｜ 低 ｜ 深色模式 / 大字体 / RTL 未做真机验证
- **文件:行号**：全局（固定 dp 行高 70dp/64dp、`setTextSize` sp、`Gravity.END/START` 混用）
- **标题**：字体放大后行高裁剪风险；RTL 个别对称 margin 未镜像
- **触发条件**：系统字体 1.3–1.5x；RTL 语言环境。
- **实际后果**：固定高度长条内两行文案可能裁剪；部分 padding 左右对称未用 start/end（需真机确认实际表现）。
- **修复建议**：大字体下移高为 WRAP_CONTENT + 最小高度；走查关键行的 start/end。
- **release 处置**：需真机确认。

### R2-23 ｜ 低 ｜ 页面渲染与刷新异常被静默吞掉，用户看不到兜底空态
- **文件:行号**：`HomeActivity.kt:329-335`（renderPage try-catch）、`HomeActivity.kt:588-594`（refreshState try-catch）
- **标题**：构建异常只写日志，界面可能静默空白
- **触发条件**：页面构建过程中任意 View 抛异常（数据脏、尺寸异常等）。
- **实际后果**：`renderPageUnsafe` 异常被 catch 后记一条 Log，页面停留在旧视图或空白，用户无重试/反馈入口。
- **修复建议**：catch 后渲染兜底空态 + 可重试按钮；异常上送崩溃统计。
- **release 处置**：可选加固。

### R2-24 ｜ 已核实 ｜ requestCode 无冲突
- **文件:行号**：`HomeActivity.kt:65-68`、`FeedbackActivity.kt:37`
- **结论**：
  - HomeActivity 内：`SHIZUKU_REQUEST_CODE=4097`（仅走 Shizuku 监听器，不经 onActivityResult）、`SHORTCUT_ROLE_REQUEST=4098`、`EXPORT_CONFIG_REQUEST=4099`、`IMPORT_CONFIG_REQUEST=4100`，互不重复。
  - `FeedbackActivity.FILE_CHOOSER_REQUEST=4098` 属于另一个 Activity，requestCode 不跨 Activity 共享，不构成冲突。
  - 全工程除上述外无其它 `startActivityForResult/registerForActivityResult`。
- **备注**：旧版 `startActivityForResult/onActivityResult` 已被 REVIEW-3.0 L9 记录为低优先级 API 遗留。

### R2-25 ｜ 待确认 ｜ MCP 调试卡片门控依赖 BuildConfig.DEBUG，preview 变体取值需构建核实
- **文件:行号**：`HomeActivity.kt:1097`、`HomeActivity.kt:1099-1199`、`app/build.gradle.kts:41-51`
- **标题**：preview 为自定义 buildType，`BuildConfig.DEBUG` 是否为 true 取决于 AGP 映射规则
- **触发条件**：出 preview 包后查看诊断页 MCP 卡片是否出现。
- **实际后果**：反射 `Class.forName("com.appreplacer.app.McpServer")` 已被 `runCatching` 包裹，release 下类不存在不会崩；但若 preview 的 DEBUG=false，设计上应出现在 preview 的 MCP 卡片不会显示。
- **修复建议**：构建后核实 `BuildConfig.DEBUG` 实际值；必要时改用显式 `BuildConfig.BUILD_TYPE == "preview"` 门控。
- **release 处置**：release 不受影响（反射兜底）。

---

## 2) 文件「已读确认」清单与 HomeActivity 骨架

### 2.1 已读文件
| 文件 | 行数 | 状态 |
|---|---|---|
| `app/src/main/kotlin/com/appreplacer/app/HomeActivity.kt` | 6539 | 分段完整读完（1–850 / 851–1700 / 1701–2550 / 2551–3400 / 3401–4250 / 4251–5100 / 5101–5950 / 5951–6539） |
| `app/src/main/kotlin/com/appreplacer/app/ConfigTransfer.kt` | 271 | 完整读完 |
| `app/src/main/kotlin/com/appreplacer/app/FeedbackActivity.kt` | 255 | 完整读完 |
| `app/src/main/kotlin/com/appreplacer/app/Ui.kt` | 608 | 完整读完 |
| `res/values/colors.xml`、`strings.xml`、`styles.xml`、`bools.xml` | — | 已读 |
| `res/values-night/colors.xml`、`bools.xml` | — | 已读 |
| `res/values-v31/styles.xml` | — | 已读 |
| `res/mipmap-anydpi-v26/ic_launcher.xml`、`ic_launcher_round.xml` | — | 已读 |
| `res/drawable/ic_launcher_bg.xml`、`res/drawable-night/ic_launcher_bg.xml` | — | 已读 |
| `res/xml/swap_service.xml` | — | 已读 |
| 交叉核实：`Core.kt`（Rule/Mark/Store 470–522）、`Shortcuts.kt`（SavedShortcut/Store/Access 片段）、`ActivityPage.kt`、`ActivityPageStore.kt`、`app/build.gradle.kts`、`AndroidManifest.xml` | — | 已读相关片段 |

### 2.2 HomeActivity 骨架（页面 / 卡片 / 函数行号）

| 行号区间 | 内容 |
|---|---|
| 1–63 | package、import |
| 64–86 | 请求码常量（4097/4098/4099/4100）、`identifyGroupTitle` |
| 88–191 | 类声明、字段（rules/marks/shortcuts/cards/牌堆状态/权限快照/监听回调）、`CardEntry`、`ShizukuState` |
| 193–283 | `onCreate`：皮肤、读库、Shizuku/Root 监听、窗口栏色、dock/morph 装配、手势探测器、启动更新检查 |
| 287–313 | `go(i)` 切页与牌堆恢复 |
| 316–327 | `refreshCardBackdrops` |
| 329–397 | `renderPage` / `renderPageUnsafe`（新旧页压入动画、280ms 背景快照） |
| 400–417 | 背景快照 `capturePageBackdrop` / `captureBackdrop` |
| 409–446 | `pageShell` / `header` |
| 448–464 | `rulesPage`（规则组列表） |
| 466–491 | `marksPage`（标记/快捷方式/活动页混合组） |
| 493–510 | 分组键 / 数量 meta |
| 513–559 | `beginCapture`（控件/活动页抓取入口） |
| 561–582 | `appLabelForPackage` / `manageLabelsFor` / `permissionState` |
| 588–627 | `refreshState` / `refreshStateUnsafe`（数据比对与重绘闸门） |
| 629–1202 | `diagPage`：权限卡、高级权限 Root/Shizuku 折叠动画、隐藏最近任务、临时桌面、运行日志卡、DEBUG 下 MCP 卡 |
| 1207–1385 | `openLogCard`：全量日志、筛选 chip、导出/清空 |
| 1391–1514 | `diagSettingsCard`：主题、导出/导入配置、清除缓存/Cookie、版本、检查更新 |
| 1517–1606 | `showUpdateCard`：更新下载/安装进度卡 |
| 1609–1619 | `diagToolsCard`（兼容别名）、`diagSection` |
| 1621–1681 | `permissionCard` 通用权限长条 |
| 1683–1706 | `versionCard` |
| 1708–1717 | `shizukuStatus` |
| 1719–1746 | `handleShizuku`（申请/未装引导） |
| 1748–1838 | 无障碍 / 后台电池厂商跳转候选链 |
| 1840–1857 | `openFeedback` / `confirmClearLog` |
| 1861–2907 | `openRuleEditor`：规则编辑器全量（来源/类型条/标记选择器/目标四入口/智能识别/校验/持久化） |
| 2909–2932 | `editValueDialog` 文本弹窗 |
| 2938–2939 | `openMarkEditor` 单参重载（测试可见） |
| 2944–3011 | `openIdentifyAddCard` 识别页主卡 |
| 3017–3098 | `openDesktopRoleCard` 临时桌面身份卡 |
| 3103–3310 | `openShortcutReadCard` 读取已有快捷方式 |
| 3315–3423 | `openShortcutCaptureCard` 接收创建的快捷方式 |
| 3426–3537 | `openMarkEditor` 双参重载（测试可见） |
| 3540–3637 | `pushAppPicker` 应用选择卡 |
| 3643–3943 | `pushActivityPicker` 活动选择卡（含手工类名兜底） |
| 3945–3954 | `groupLabel` / `rowParams` |
| 3961–4009 | `smartCardSize` / `ensureDeckStage` |
| 4011–4139 | `pushCard` 牌堆入堆与球→卡展开动画 |
| 4141–4176 | `cropBackdrop` / `captureBackdrop` |
| 4178–4202 | 牌堆状态字段 |
| 4213–4336 | 内部类 `DeckGesture`（拦截/拖动/甩动判定） |
| 4338–4357 | `bindCardGestures` / `attachDeckLock` |
| 4363–4389 | `prepareDeckForRight` / `cancelDeckRight` |
| 4396–4453 | `deckPose` 牌堆姿态表 |
| 4455–4543 | `renderDeck` 层级与姿态落地 |
| 4545–4567 | `restackCards` |
| 4569–4597 | `commitDeck` |
| 4599–4657 | `settleDeck` 回弹/翻牌动画 |
| 4660–4735 | `collapseAll` / `restoreCards` 收球与展开 |
| 4737–4814 | `closeTop` / `closeAll` / `removeCard` |
| 4818–4876 | `ruleGroupCard` 规则组条 |
| 4883–4986 | `ruleChildCard` 规则子条 |
| 4988–5025 | `groupHeader` |
| 5031–5097 | `applyGroupOpen` 组条高度动画 |
| 5099–5117 | `appIconView` |
| 5119–5138 | `ruleLine` 无障碍文案 |
| 5141–5194 | `triggerRule` / `toggleRuleEnabled` / `toggleRuleGroup` |
| 5196–5329 | `identifyAppCard` 识别组条（标记/快捷方式/活动页/失效清理） |
| 5335–5414 | `markChildCard` |
| 5416–5417 | `shortcutSelectionKey` |
| 5421–5499 | `shortcutChildCard` |
| 5505–5562 | `activityChildCard` |
| 5564–5616 | `openShortcut` / `toggleShortcut` / `toggleIdentifyGroup` |
| 5618–5628 | `toggleMark` |
| 5631–5654 | `confirmCard` 通用确认卡 |
| 5658–5702 | `ballTapped` / `ensurePageCard` |
| 5705–5791 | `themedSwitch` / `toggleSettingRow` / `themeChip` |
| 5796–5866 | `cardHeader` / `sectionLabel` / `dot` / 背景工具 |
| 5869–5914 | `settingsActionRow` |
| 5917–5933 | `clearAppCache` |
| 5936–6015 | `exportConfig` / `handleExportConfig` / `importConfig` / `handleImportConfig` / `clearBrowserCookies` |
| 6017–6081 | `rowBg` / `settingsRowParams` / `linearParams` / `selectionWash` / `glassCard` / `divider` / `emptyBlock` |
| 6083–6119 | `diagRow`（旧兼容行） |
| 6122–6155 | `requestSu` / `openShizuku` |
| 6157–6194 | `manageAction`（全选/取消/删除；诊断页反馈/导出/清空） |
| 6196–6247 | `exportLog` |
| 6249–6287 | `loadApps` |
| 6289–6318 | `statusBarHeight` / `dp` / `withAlpha` / `valueLabel` / `topKind` / `kindLabel` / 扩展 |
| 6320–6435 | `onResume` / `onActivityResult` / `requestHomeRole` / `consumeRoleCallback` / `onSaveInstanceState` / `onConfigurationChanged` / `onWindowFocusChanged` / `onDestroy` / `onBackPressed` |
| 6439–6501 | `IconView` 自绘空态图标 |
| 6507–6539 | `ruleGroupKeyOf` / `TriggerThrottle` |

---

## 3) 功能分级建议

### 3.1 稳定可留 release（当前实现路径清晰、异常有兜底）
- 规则 / 标记 / 快捷方式 / 活动页的列表展示、启停、整组启停、手动触发（含 1s 去重节流）。
- 应用选择器、活动选择器（含手工类名兜底与可启动校验）。
- 诊断页五项权限状态展示与系统设置跳转（无障碍 / 后台 / 使用情况 / Root / Shizuku）。
- 运行日志查看、清空、导出到 Download（R2-19 为低优先级后台化优化，不阻断）。
- 临时桌面身份展示与系统桌面设置跳转。
- 清除 Cookie / WebStorage。
- 规则编辑器内的标记多选、智能识别归类、目标可启动校验。
- 牌堆手势（横滑翻牌、收球、恢复、层级盾牌），状态机字段与回退路径自洽。

### 3.2 建议移到 preview / release 先屏蔽入口
| 功能 | 理由 | 关联缺陷 |
|---|---|---|
| **配置导入** | 主线程解析/落盘 ANR/OOM 风险；回滚不完整（桌面残留快捷方式）；条目级校验弱；成功后内存列表不刷新；主题偏好不即时生效。 | R2-01、R2-02、R2-03、R2-04、R2-05、R2-14 |
| **配置导出** | 主线程序列化与写盘；无大小闸门；风险低于导入，但与导入同链路，建议一并后台化后再放 release。 | R2-02 |
| **反馈 WebView 内嵌页** | JS/存储/混合内容全开；外链 scheme 无白名单；第三方表单 URL 硬编码；子帧错误误报。建议 release 改系统浏览器打开表单，内嵌 WebView 版留 preview。 | R2-07、R2-08 |
| **MCP 调试卡片** | 本就 DEBUG 门控、反射兜底；确认 preview 变体门控值后随 preview 发布，release 不展示。 | R2-25 |

### 3.3 release 前应修复但不必降级功能
- R2-09 销毁态延迟回调清理；R2-11 应用列表缓存失效；R2-12 切主题不丢草稿；R2-13 角色拒绝回调清空；R2-10 清缓存 WebView 后台化。

---

## 4) 未验证项（需真机 / 构建环境确认）

1. **ANR / OOM 实际阈值**：导入大 JSON、数百条规则导出时的主线程阻塞时长与堆峰值，需真机或 Profiler 复现；本文基于代码路径推断。
2. **`BuildConfig.DEBUG` 在 preview 变体的实际取值**：AGP 对自定义 buildType 的 DEBUG 映射需构建后反编译/查看生成类确认（R2-25）。
3. **深色模式 / 1.3–1.5x 字体缩放 / RTL** 下长条裁剪与镜像表现，需真机走查（R2-22）。
4. **厂商后台设置跳转链**（小米/华为/OPPO/vivo/三星/魅族等组件名）在对应 ROM 上的可达性，静态无法确认（`openBackgroundSettings`）。
5. **Shizuku 授权回调、RoleManager 桌面选择器**在各 Android 版本（minSdk 26 / targetSdk 34）的返回路径与 resultCode 组合。
6. **Blur / 背景裁剪位图**的实际内存占用与回收时机（`captureBackdrop`、`cropBackdrop`、`dock.backdrop`、各卡 `backdrop`），需真机内存快照确认。
7. **反馈页 WPS 表单**在线可用性、文件选择器在各机型文件管理器返回 URI 的可读性。
8. 标记/规则在工作资料、多用户空间下的 PM 查询结果与 stale 误标情况（R2-14）。
9. `SwapService` 常驻进程下 `Sparkle` 静态位图与 WebView 静态缓存的长期驻留内存（R2-16）。
10. 既有 `REVIEW-3.0.md` 中 H1（签名凭证）、M1（持久化无 schema 版本）、M2（ShortcutActivity 导出）、M3（更新包校验）等不在本分区范围内，结论以该报告为准，本次未重复核实。
