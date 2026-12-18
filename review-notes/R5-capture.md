# R5 抓取/节点匹配链路只读审计笔记（Capture / Node / Activity / SwapService）

- 审计时间：2026-12-18（UTC+8, Asia/Shanghai）
- 审计方式：只读静态扫描 + 跨文件推理；**未构建、未跑单测、未改任何源码**，仅写入本报告。
- 基线：工作副本处于 3.0.1 之后、未提交改动的中间态（HEAD `f10b6e1`）；并行改动可能使行号漂移，行号为本次读取时点位置。
- 审计范围：
  - `CaptureSession.kt`、`CaptureOverlay.kt`、`CaptureCardUi.kt`、`CaptureResult.kt`
  - `NodeSnapshot.kt`、`NodeSelector.kt`、`NodeMatcher.kt`
  - `ActivityCaptureOverlay.kt`、`ActivityPageStore.kt`、`ActivityPage.kt`、`ActivityProbe.kt`
  - `SwapService.kt` 中 `captureRoot` / `captureActivityClass` / `nodeSnapshotFor` / `screenContains` / `nodeHitsForRules` 相关段落
  - `MarkOverlay.kt` 仅作对照（工作副本已删除，main 源码无残留引用）
- 严重度定义：**高**＝核心匹配/交互错误可稳定复现；**中**＝功能缺陷、静默失效或健壮性缺口；**低**＝边界、性能、可维护性隐患。
- 背景核对：浮层窗口类型全部为 `TYPE_ACCESSIBILITY_OVERLAY`；节点树遍历走 `AccessibilityNodeInfo`；标记/活动页持久化均为 SharedPreferences JSON。

---

## 缺陷表（按严重度排序，共 14 条）

### R5-01 中 ｜ 选择器的 activity 字段不参与匹配，同包多 Activity 之间跨页误命中

- **位置**：`NodeMatcher.kt:43-47`；`NodeSelector.kt:19,106`；`CaptureResult.kt:43`
- **触发场景 / 后果**：同一应用存在多个 Activity（设置页 / 详情页 / 列表页），在 A 页抓控件生成 Mark。规则在 B 页触发时，只要 `viewId` / `text` / `desc` / `bounds` 对上即命中，`selector.activity` 被完全忽略。不同页面的同名容器（如通用 `RecyclerView`、返回按钮）会被误判为同一控件，造成错误跳转。
- **证据**：
  - `NodeMatcher.kt:45` 唯一的归属校验是 `selector.packageName.isNotBlank() && snapshot.nodes.none { it.pkg == selector.packageName }`，没有任何 activity 比较。
  - `NodeSelector.kt:19` 持久化 `activity`，`CaptureResult.kt:43` 抓取时写入；但匹配链路（`MarkMatch.firstNodeHit` → `NodeMatcher.match`）从不读取该字段，属 write-only 数据。
- **最小修复建议**：`match()` 增加 activity 兼容比较（归一为全类名后相等；`selector.activity` 为空时跳过该校验，兼容旧数据）。
- **可补单测点**：同包两个不同 activity 的节点，selector.activity=A，断言 B 节点不命中；activity 为空时放宽校验。

### R5-02 中 ｜ 抓取快照只在打开 / 开始抓取时采集一次，picking 期间页面滚动或刷新后点选沿用旧 bounds，节点错位

- **位置**：`CaptureOverlay.kt:310`、`556`、`606-608`、`646-661`
- **触发场景 / 后果**：打开抓取卡片时抓一次快照；点「开始抓取」再抓一次。之后用户在目标应用里滚动列表、切换标签、等待异步内容渲染，再点按新位置。`hitTest` 仍用开始抓取时的旧快照节点与旧 bounds，画布框线与命中对象都可能对应旧页面上的旧控件，详情卡展示的不是用户刚点的控件。
- **证据**：
  - `CaptureOverlay.kt:310`：`snapshot = captureSnapshot(service, pkg) ?: NodeSnapshot.empty()`。
  - `CaptureOverlay.kt:556`：`snapshot = captureSnapshot(svc, targetPkg) ?: snapshot`；`resumePicking()`（566-569）不再刷新快照。
  - `CaptureOverlay.kt:648-651`：`hitTest` 内 `val s = snapshot ?: return@safe`，命中前不重新取根；`NodeDrawView.snapshotProvider`（606-608）返回同一 `snapshot` 引用。
- **最小修复建议**：点按瞬间重新抓一次快照再做命中（或命中为空 / 坐标越界时刷新一次重试）；`resumePicking` 同步刷新快照。
- **可补单测点**：将 root 读取抽象成可注入 provider；先抓树 T1、页面变 T2 后点按，断言命中走 T2 节点。

### R5-03 中 ｜ 不可用选择器仍无条件落库，标记永不命中且无拒绝提示（静默死标记）

- **位置**：`CaptureOverlay.kt:700-710`；`NodeSelector.kt:29-33`；`Core.kt:94`
- **触发场景 / 后果**：抓到的节点既无 `viewId`、无 `text`、无 `contentDescription`，bounds 也读不到（空列表）——常见于容器节点、懒加载尚未布局的节点。`selector.isUsable()` 为 false，但 `confirmMark` 直接 `marks.add(mark)` 落库；`Mark.isValid()` 只要求 `selector != null`，加载时不被过滤；`NodeMatcher.match()` 在 43 行直接返回 null。结果是清单里多一条永远不会命中的标记，UI 却提示「已添加节点标记」，排查时难以发现。
- **证据**：
  - `NodeSelector.kt:29-33`：`isUsable() = viewId/text/desc 非空 || (className 非空 && bounds.size == 4)`。
  - `CaptureOverlay.kt:708-710`：`val marks = Store.marks(svc); marks.add(mark); Store.saveMarks(svc, marks)`，保存前未调 `isUsable()`。
  - `Core.kt:94`：`isValid() = id.isNotBlank() && pkg.isNotBlank() && selector != null`，不含可用性判断。
- **最小修复建议**：`confirmMark` 前校验 `selector.isUsable()`，不可用则 toast 拒绝且不落库；或把 `isUsable()` 纳入 `Mark.isValid()`，旧死标记在加载时剔除。
- **可补单测点**：仅 className + 空 bounds 的节点经 `fromSnapshot` 后 `isUsable()==false`，断言保存守卫拦截、不写入 Store。

### R5-04 中 ｜ Activity 类名规范化只拦截 `android.`，androidx / 容器 View 类名被当成 Activity 记录与匹配

- **位置**：`SwapService.kt:942-952`、`954-966`；`CaptureSession.kt:163`
- **触发场景 / 后果**：窗口根节点的 `className` 经常是容器或 Compose 承载 View，不是 Activity 类。规范化只剔除 `android.` 前缀，`androidx.*`、`android.view.*`（非 `android.` 开头路径）、通用容器类只要含点号就被保留为合法 Activity。错误类名写进 `selector.activity` 和活动页记录；后续按活动页条件匹配时对不上，记录列表出现假页面。
- **证据**：
  - `SwapService.kt:942-948`：`captureActivityClass` 第一来源就是 `windows.firstOrNull { ... }?.root?.className`。
  - `SwapService.kt:959`：`if (cls.startsWith("android.")) return null`；960-965 其余分支含 `.` 即原样保留。
  - `CaptureSession.kt:163`：`currentActivity = service.captureActivityClass(...) ?: cls`，事件回退 `cls` 未再过规范化。
- **最小修复建议**：扩充框架 / 容器类黑名单（`androidx.`、`android.view`、`android.widget`、`android.webkit`、`androidx.compose` 等），或要求非探针来源类名以 `Activity` 等后缀为准；事件回退类名同样走 normalize。
- **可补单测点**：`normalizeCaptureActivity(pkg, "androidx.compose.ui.ComposeView")`、`"android.view.ViewGroup"` 均断言返回 null。

### R5-05 中 ｜ 确认保存无去重，同一控件可被反复加成多条 Mark

- **位置**：`CaptureOverlay.kt:708-710`
- **触发场景 / 后果**：同一控件在详情卡多次确认、或停止抓取后重新抓取同一控件，保存前不与既有 Mark 做选择器指纹比对。Store 中出现多条同选择器记录；规则 `markIds` 任选其一都能命中，清单臃肿，后续编辑 / 禁用 / 删除容易漏改某一条。
- **证据**：`marks.add(mark)` 前无 `viewId/text/desc/className/bounds` 指纹查重；`Store.marks` 返回可变列表直接追加。
- **最小修复建议**：保存前按选择器指纹（pkg + viewId + text + desc + className + bounds）查重；命中则跳过（或更新备注 / 标签），不新增条目。
- **可补单测点**：同一节点连续两次走确认保存路径，断言 `marks.size == 1`。

### R5-06 中低 ｜ 活动页记录按完整类名精确去重，多来源归一化不一致时同一页面双写

- **位置**：`ActivityPageStore.kt:109,116-125`；`SwapService.kt:939-951`
- **触发场景 / 后果**：同一 Activity 先后由窗口根类名、事件 className、ActivityProbe 给出不同写法（`.MainActivity` 与 `com.foo.MainActivity`、首尾空格、内部类 `$1` 等）。`upsert` 按 `pkg == && cls ==` 精确相等去重，归一化不完全一致时双写：同一页面多条记录，`count` 分散，卡片「本应用活动页」列表重复。
- **证据**：`ActivityPageStore.kt:109`：`pages.firstOrNull { it.pkg == cleanPkg && it.cls == cleanCls }`；三来源归一化在 `SwapService.kt:949-951` 分别进行。
- **最小修复建议**：入库前统一走同一个 Activity 类名归一函数（补全短名、trim、大小写兜底），比较与存储都用归一结果；`pkg/.Cls` 与 `pkg/Cls` 视为同一条。
- **可补单测点**：先记 `.MainActivity` 再记 `com.foo.MainActivity`，断言只剩 1 条且 `count == 2`。

### R5-07 中低 ｜ 不可见节点二次兜底可选中快照里的离屏 / 过期控件

- **位置**：`CaptureOverlay.kt:650-651,667`
- **触发场景 / 后果**：先在可见节点里找，找不到再放宽到不可见节点兜底。快照中 `visible=false` 的旧节点（离屏列表项、已隐藏面板）若其 stale bounds 仍覆盖触点，会被兜底选中，详情卡展示一个用户当前看不到的控件。
- **证据**：`651`：`val best = onlyVisible ?: pickNode(s, ..., false)`；`667`：`if (onlyVisible && !n.visible) continue`，放宽分支不限制可见性。
- **最小修复建议**：兜底候选再限定 `clickable` 或层级靠前；或二次兜底前先刷新快照。
- **可补单测点**：构造 `visible=false` 且 bounds 含触点的节点，断言放宽策略下不返回它（或按既定规则只返回 clickable 项）。

### R5-08 低 ｜ 快照过滤分支下，跨包子树并入时 parent 指针 / depth 指向被过滤祖先

- **位置**：`NodeSnapshot.kt:133-143`、`146-173`
- **触发场景 / 后果**：目标包节点嵌在自身包 / 系统包 / 其他包容器的子树里。被过滤节点的子树被并入快照时，子节点的 `parent` 沿用被过滤祖先的索引（或 -1），`depth` 也未随过滤层级递增。当前扁平匹配不受影响，但任何按 `parent` / `depth` 回溯的层级展示、后续树查找都会出错。
- **证据**：`139-141` 过滤分支 `walk(raw.child(i), depth, parentIndex, i, walkDepth + 1)`，`depth` / `parentIndex` 原样下传；`165-173` 的 `children` 链接只在已收录节点之间建立。
- **最小修复建议**：遍历时携带「最近已收录祖先索引」；跨包子树补一个虚拟父节点，或在 `Node` 上标注 `externalParent`。
- **可补单测点**：selfPkg 容器包住 target 子节点的树，断言收录节点的 parent 指向有效收录节点（或显式标注外部父级）。

### R5-09 低 ｜ beginPicking 取根失败时回退旧快照，页面已变仍沿用过期 bounds

- **位置**：`CaptureOverlay.kt:556`
- **触发场景 / 后果**：开始抓取时若目标窗口暂时读不到根，`?: snapshot` 沿用打开卡片时的旧快照；页面已经切走 / 刷新时，画布仍按旧树画框、按旧 bounds 命中。
- **证据**：`snapshot = captureSnapshot(svc, targetPkg) ?: snapshot`。
- **最小修复建议**：失败时清空旧快照并 toast「目标窗口暂无可读节点」，不沿用过期树。
- **可补单测点**：root provider 连续返回 null，断言 snapshot 为空、进入不了 picking 状态。

### R5-10 低 ｜ 节点快照缓存只在窗口状态事件清空，内容 / 文本变化在合并窗口内复用旧树

- **位置**：`SwapService.kt:238-244`、`864-897`；`NodeThrottle.kt:26-33`
- **触发场景 / 后果**：列表刷新、文案替换只发 `WINDOW_CONTENT_CHANGED` / `VIEW_TEXT_CHANGED`，不清快照缓存。150ms（慢快照拉长到 600ms）合并窗口内，节点匹配复用旧树，刚变化的控件按旧结果命中 / 漏判。
- **证据**：`238-240` 清缓存类型白名单仅 `WINDOW_STATE_CHANGED` / `WINDOWS_CHANGED`；新鲜度判断见 `NodeThrottle.cachedSnapshotFresh`。
- **最小修复建议**：同源 CONTENT_CHANGED 也清快照缓存（或按包缩短该合并窗口）；先做事件去重再清，避免每帧重建。
- **可补单测点**：`cachedSnapshotFresh` 在窗口事件后应失效；补 CONTENT 触发后的缓存口径纯函数用例。

### R5-11 低 ｜ 浮层 show 方法离线程乐观返回 true，posted 失败时会话只能等超时收口

- **位置**：`CaptureOverlay.kt:68-71,291-294`；`ActivityCaptureOverlay.kt:68-71`；`CaptureSession.kt:189-200`
- **触发场景 / 后果**：调用方在非主线程时，show 方法把真正的 `addView` post 到主线程并立即返回 true；`CaptureSession.onTriggerTapped` 把 true 当作「打开成功」。若 posted 回调里 addView 失败，会话不会立即结束，只能靠 60s 等待超时收口。当前球点击链路都在主线程，触发概率低，属健壮性缺口（沿用 R4-04，现状未改）。
- **证据**：`main.post { runCatching { showControl(...) } }; return true`；`CaptureSession.kt:197-200` 以 `opened` 布尔决定 `finish("open_failed")`。
- **最小修复建议**：异步 show 通过回调 / 状态回传成败；`onTriggerTapped` 不以乐观 true 跳过失败分支。
- **可补单测点**：状态机层模拟 show 失败回调，断言会话结束而非挂起到超时。

### R5-12 低 ｜ 节点树遍历在主线程同步执行，复杂界面卡主线程（沿用 R4-03，现状未卸载）

- **位置**：`CaptureOverlay.kt:315-323,554-564`；`NodeSnapshot.kt:117-177`；`CaptureSession.kt:150-160`
- **触发场景 / 后果**：取根 + 整树遍历（上限 3000 节点 / 60 层）全部在主线程 Handler 回调里同步完成。长列表、WebView、多面板界面会掉帧、点按延迟，极端情况 ANR。
- **证据**：`captureSnapshot` 在按钮 / 球点击回调内直接调 `NodeSnapshot.fromRoot`；`CaptureSession.onTargetForeground` 的延迟 Runnable 同样在主线程读根。
- **最小修复建议**：快照构建挪后台线程，主线程只投递结果；超阈值降采样；用既有 `slow snapshot` 日志口径做真机压测。
- **可补单测点**：纯树构建耗时可在单测覆盖；线程归属需真机 / 仪器化验证。

### R5-13 低 ｜ selector.activity 格式不统一（全类名 vs `pkg/cls`），当前 write-only，启用校验后会误判

- **位置**：`NodeSelector.kt:19,106`；`CaptureResult.kt:43`；对照 `app/src/test/kotlin/com/appreplacer/app/NodeCoreTest.kt:51,79,437`
- **触发场景 / 后果**：生产抓取写入的 activity 是 `captureActivityClass` 归一后的全类名；旧数据 / 测试样例用 `pkg/cls` 组合串。字段当前不被匹配器读取，一旦后续按 activity 校验选择器，两种格式会被误判为不等。
- **证据**：`fromSnapshot` 直接 `activity = activity.orEmpty()`，无格式归一；测试样例为 `com.source/com.source.MainActivity`。
- **最小修复建议**：写入时归一为单一格式（建议全类名），比较侧兼容 `pkg/cls`；或在 `NodeSelector` 内提供 `activityKey()` 统一比较口径。
- **可补单测点**：`pkg/Cls` 与全类名经 `activityKey()` 判等。

### R5-14 低 ｜ 文本包含策略单向：被抓长句被当前页截短后不命中

- **位置**：`NodeMatcher.kt:62-70`
- **触发场景 / 后果**：TEXT_CONTAINS 策略为「当前节点文本 contains 被抓文本」。被抓句子较长、当前页文案被折叠 / 截短 / 改写时不命中，只能退到 contentDescription 或 className+bounds 弱策略。
- **证据**：`it.text.contains(selector.text, ignoreCase = true)`，方向固定为当前文本包含选择器文本。
- **最小修复建议**：评估双向包含（全等优先）或按词粒度归一；低优先。
- **可补单测点**：长句 selector 对截短文本节点的命中 / 落空断言。

---

## 最值得修的 5 条

1. **R5-01** — activity 字段不参与匹配，跨 Activity 误命中；这是匹配正确性问题，多 Activity 应用可稳定复现。
2. **R5-02** — 抓取快照陈旧导致点选错位；直接影响抓取核心交互，用户点 A 选中 B。
3. **R5-03** — 不可用选择器静默落库；死标记不报错、不命中，事后最难排查。
4. **R5-04** — 容器类名被当成 Activity；错误类名污染活动页记录与后续匹配。
5. **R5-05** — 保存无去重；重复 Mark 直接污染规则清单与后续编辑。

---

## 附：已核对、未见明显问题的点

- **节点回收**：`NodeSnapshot.build` 的 `finally` 内调用 `raw.release()`，`fromRoot` 各分支回收根节点；R4-01 指出的回收缺口在当前树已落地。
- **会话入口线程**：`CaptureSession.arm` 校验主线程；各浮层离线程调用均 post 回主线程处理。
- **存储并发**：`Store.marks` / `saveMarks` 走同一把锁；`nodeSnapshotFor` 标 `@Synchronized`。
- **MarkOverlay 清理**：工作副本磁盘文件已删除，main 源码 grep 无 `MarkOverlay` / `MarkPick` 残留引用（`SwapService` 销毁路径已不再调用）。
- **范围外观察（供主代理核对，不计入本分区结论）**：`HomeActivity.kt:2125,2150-2153` 仍引用已从 `Mark` 移除的 `KIND_TEXT / KIND_NODE / KIND_BOTH` 与 `normalizedMarkKind()`；这是并行迁移遗留，建议在编译前确认归属文件一并收口。
