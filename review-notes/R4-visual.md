# R4 分区代码审核笔记：自绘 UI 组件 / 浮层 / 抓取会话 / 点击与截图链路

- 审核时间：2026-12-18（UTC+8, Asia/Shanghai）
- 审核方式：只读静态扫描 + 跨文件推理；**未构建、未跑单测、未操作模拟器/云端，未改动工作副本任何文件**。
- 分区范围：`app/src/main/kotlin/com/appreplacer/app/` 下自绘组件、抓取/标记浮层、会话状态机与节点快照。
- 严重度定义（按任务约定）：
  - **阻断**：必崩 / 完全不可用；
  - **高**：可复现崩溃、内存泄漏导致 OOM、核心交互失效；
  - **中**：功能缺陷 / 视觉错乱 / 健壮性缺口；
  - **低**：视觉、性能抖动、可维护性问题。
- 行号为本次读取时点位置；并行改动可能使行号漂移。标注「需真机确认」的结论仅由代码推理得出，未在设备上复现。
- 关键背景（跨文件核对）：
  - minSdk 26 / target 34 / compile 35（见 `app/build.gradle.kts`）；AGSL `RuntimeShader` 仅 API 33+，代码已做版本守卫。
  - 浮层窗口类型全部使用 `TYPE_ACCESSIBILITY_OVERLAY`（依赖已启用的无障碍服务），**未声明也未使用 `SYSTEM_ALERT_WINDOW`**；本分区 **未出现 `PixelCopy` / `MediaProjection` 截屏代码**（grep 无命中），背影来自 `View.draw(Canvas)` 离屏绘制。
  - 存储走 `SharedPreferences` JSON（`Core.kt` / `ActivityPageStore.kt`）。
  - 本分区代码全部在 `app/src/main`，release / preview 两通道共用；preview 独占的 MCP 代码不在本分区。

---

## 1) 缺陷表

### 高严重度

#### R4-01 高 ｜ 无障碍节点（AccessibilityNodeInfo）未 recycle，反复扫描后可能耗尽节点缓存 / 拖垮无障碍服务
- **文件:行号**：`MarkOverlay.kt:562-581`（`walk`）；`NodeSnapshot.kt:271-300`（`AndroidRawNode`，含 `child()` 288-292）；`CaptureOverlay.kt:313-320`（`captureSnapshot` → `NodeSnapshot.fromRoot`）
- **触发条件**：用户多次点球扫描当前页；抓取会话反复 `captureRoot` → `NodeSnapshot.fromRoot` 遍历目标应用节点树。
- **实际后果**：`rootInActiveWindow` / `windows[].root` 与每个 `node.getChild(i)` 都返回新的 `AccessibilityNodeInfo`（持有 binder / 原生对象），代码全程没有调用 `recycle()`。重复遍历后节点缓存耗尽，表现为后续取根返回 null、节点读不到、无障碍服务在系统侧被杀或重启。属长期累积型泄漏，单次扫描不可见。
- **证据 / 推理**：
  - `MarkOverlay.kt:579-581`：`for (i in 0 until node.childCount) { walk(node.getChild(i), ...) }`，`getChild` 返回的节点无回收。
  - `NodeSnapshot.kt:288-292`：`override fun child(index: Int): RawNode? = try { node.getChild(index)?.let { AndroidRawNode(it) } } ...`，包装对象随遍历丢弃，底层 `AccessibilityNodeInfo` 不回收。
  - 全分区 grep 无任何 `node.recycle()` 调用。
- **修复建议**：遍历完成后对根节点 `recycle()`；子节点在包装层不再需要时回收（建议在 `AndroidRawNode` 内统一管理，或遍历时手动 `use`/回收）。确认系统 API 26+ 下 `recycle()` 的兼容行为后再上线。
- **release 处置建议**：**修复前不建议进 release**；这是长期稳定性隐患，不是视觉问题。若短期无法修，抓取/标记扫描功能在 release 应降级为 preview 实验项。

#### R4-02 高 ｜ 服务销毁 / 重启时 MarkOverlay 未回收，遗留孤儿浮层窗口与单例实例
- **文件:行号**：`SwapService.kt:180-189`（`onDestroy`）；`MarkOverlay.kt:632-645`（companion `inst`）、`135-141`（`forceDismiss`）
- **触发条件**：无障碍服务被系统重启、用户在系统设置里关闭/重开无障碍、或服务进程重建时，恰好标记球/选词面板还在屏幕上。
- **实际后果**：`onDestroy` 只调了 `CaptureSession.cancel(...)`，没有 `MarkOverlay.forceDismiss()`。旧实例通过旧 `WindowManager` add 的球/面板窗口不会被移除，成为挂在旧服务 Context 上的孤儿窗口；`inst` 仍持有旧实例，新服务起来后 `showOn` 按 `service ===` 判断不匹配才新建，旧窗口依旧残留。`MarkPick.active` 状态也未在销毁时清掉。
- **证据 / 推理**：
  - `SwapService.kt:182`：`CaptureSession.cancel("service destroyed")`，紧随其后没有任何 `MarkOverlay` 调用。
  - `MarkOverlay.kt:637`：`val o = inst?.takeIf { it.service === service } ?: MarkOverlay(service)`——服务对象替换后旧实例被丢弃，但其 `ballRoot`/`panelRoot` 视图仍 attach 在旧 wm 上，没有 removeView 路径。
- **修复建议**：`onDestroy` 末尾补 `MarkOverlay.forceDismiss()` 与 `MarkPick.clear()`；并在 `MarkOverlay` 内部对视图/动画做 detach 清理。
- **release 处置建议**：**修复后再进 release**；修复前标记浮层在服务重绑场景有窗口残留风险。

#### R4-03 高 ｜ 无障碍节点树遍历在主线程同步执行，复杂目标界面可能卡主线程 / 触发 ANR
- **文件:行号**：`CaptureOverlay.kt:313-320`、`552-562`；`MarkOverlay.kt:255`、`556-589`；`NodeSnapshot.kt:114-170`（`walk`）；`CaptureSession.kt:150-160`（trigger 延迟 Runnable 内同样读根）
- **触发条件**：目标应用界面节点多（长列表 / WebView / 多面板），用户点球开始抓取或扫描。
- **实际后果**：取根、遍历整棵树、收集节点全部在主线程 Handler 回调里同步完成；节点量大时主线程被占住，界面掉帧、点按延迟，极端情况 ANR。`NodeSnapshot` 虽有 `maxNodes=3000 / maxDepth=60` 兜底，但遍历成本本身没有卸载到后台线程。
- **证据 / 推理**：
  - `CaptureOverlay.kt:318`：`NodeSnapshot.fromRoot(root, pkg, svc.packageName)` 直接在 `captureSnapshot` 内同步执行；`beginPicking()` 554 行再次同步抓快照。
  - `MarkOverlay.kt:255`：`val scan = scanWords()` 在球点击回调（主线程）里同步跑。
  - `CaptureSession.kt:153`：`service.captureRoot(expectedPkg)` 也在 900ms 延迟的主线程 Runnable 里。
- **修复建议**：快照/扫描挪到后台线程，主线程只投递结果；节点量超阈值时先降采样/限流；诊断日志已有 `slow snapshot` 口径（`SwapService.kt:1145-1150`），可据此观察阈值。
- **release 处置建议**：复杂列表场景需**真机压测**；未确认主线程耗时前，抓取会话在 release 建议保守开放。

### 中严重度

#### R4-04 中 ｜ 浮层 showTrigger/showControl 离线程乐观返回 true， posted 重试失败时会话卡死到超时
- **文件:行号**：`CaptureOverlay.kt:67-71`；`ActivityCaptureOverlay.kt:67-71`；配合 `CaptureSession.kt:162-169`、`195-198`
- **触发条件**：调用方（`onTargetForeground` / `onTriggerTapped`）在非主线程调用浮层 show 方法。
- **实际后果**：非主线程路径只 `main.post { runCatching { ... } }`，同步返回 `true`。调用方据此认为浮层已显示：`triggerShown = true`、`opened = true`。若 posted 任务随后 addView 失败（权限/窗口异常），会话既没有球可点，也不会主动 `finish`，只能等 60s 等待超时或 5min 硬超时（`CaptureSession.kt:17-19`）。
- **证据 / 推理**：`CaptureOverlay.kt:68-71`：
  ```
  if (Looper.myLooper() != Looper.getMainLooper()) {
      main.post { runCatching { showTrigger(service, pkg, label) } }
      return true
  }
  ```
  返回值不反映真正成败。
- **修复建议**：非主线程路径要么同步阻塞拿到结果（谨慎），要么把"是否真的 addView 成功"回写为可轮询状态，会话据此兜底结束；失败日志已记，但缺收口动作。
- **release 处置建议**：可保留，但需补失败兜底；不建议裸奔上线。

#### R4-05 中 ｜ CaptureOverlay 自己的 main Handler 队列在 hideAll 时未清空，残留回调可复活旧状态
- **文件:行号**：`CaptureOverlay.kt:36`（`main` Handler）、`267-284`（`hideAll`）
- **触发条件**：会话结束/取消后，仍有非主线程投递的 show 回调排队未执行。
- **实际后果**：`hideAll()` 清了视图引用、`service=null`、`wm=null`，但没有 `main.removeCallbacksAndMessages(null)`。残留 Runnable 稍后执行时会用闭包里旧的 `service` 重新 `getSystemService` 并回填 `this.service/this.wm`，出现"已结束会话又冒出旧浮层引用"的状态错乱。
- **证据 / 推理**：`CaptureSession.cancelNow` 220 行清的是**会话自己**的 Handler；`CaptureOverlay` 另有独立 `main`，二者不共享。
- **修复建议**：`hideAll()` 末尾补 `main.removeCallbacksAndMessages(null)`；`ActivityCaptureOverlay` 同理（其 ticker 已手动 remove，但队列未整体清）。
- **release 处置建议**：建议修。

#### R4-06 中 ｜ Blur 纯 Kotlin 盒式模糊在主线程跑，瞬时内存尖峰 + 三趟全像素循环
- **文件:行号**：`Blur.kt:12-29`（`of`）、`31-76`（`boxBlur`）；调用点 `HomeActivity.kt:4171`（`captureBackdrop`）
- **触发条件**：切页 / 拍背景时，`content.draw()` 出小图后立即 `Blur.of(small, 6, 3)`。
- **实际后果**：每趟模糊分配 `pix` 与 `tmp` 两个 `IntArray(w*h)`、外加 `out` 与结果 `b` 两张位图；3 趟 passes × 横向 + 纵向全像素循环在主线程纯 Kotlin 执行。高密度大屏上表现为掉帧 / GC 抖动；低内存设备存在 OOM 可能。
- **证据 / 推理**：
  - `Blur.kt:16-19`：`IntArray(w*h)` ×2，`src.copy(ARGB_8888, true)`，`createBitmap(w,h,ARGB_8888)`，`out.recycle()`。
  - `Blur.kt:18`：`repeat(passes) { boxBlur(...) }`，循环内按像素滑动窗口。
  - 备注：`small` 已缩到 1/6 尺寸，绝对像素量可控；风险主要在低端机与高 dpi 机型，**需真机确认**。
- **修复建议**：模糊下沉后台线程；或改用 RenderScript/AGSL/RenderEffect（API 31+）做高斯模糊；缩小位图尺寸/半径；限制最大边长。
- **release 处置建议**：低端机需真机验证；若模糊掉帧明显，release 可退化为纯色渐变底。

#### R4-07 中 ｜ 背景位图（小图 / 全图 / 裁片）全程未 recycle，旧位图靠 GC 延迟回收，裁片与全图共享像素导致连带驻留
- **文件:行号**：`HomeActivity.kt:4141-4173`（`cropBackdrop` / `captureBackdrop`）；`Ui.kt:48-54`（`backdrop` setter）；`DockView.kt:122-132`、`MorphView.kt:30,53`
- **触发条件**：反复切页、翻牌堆、卡片刷新背景；旧位图被新位图覆盖赋值。
- **实际后果**：代码里只回收了 `VelocityTracker`，背景位图没有任何 `recycle()`。旧位图像素在 native 堆上要等 GC finalizer 回收；`createBitmap(full, x, y, w, h)` 裁片与全图共享像素，只要任一裁片存活，全图像素就不能释放。频繁切页时堆水位上升、GC 频次增高。
- **证据 / 推理**：`grep recycle` 在 `HomeActivity.kt` / `Ui.kt` / `DockView.kt` 仅命中 `VelocityTracker`；`cropBackdrop` 4156 行返回子位图但不释放 `full`。
- **修复建议**：替换背景前对旧位图 `recycle()`（确认无引用后）；裁片优先做独立拷贝或显式管理生命周期；页面对象销毁时清 backdrop。
- **release 处置建议**：建议修；不阻断功能，但影响长时使用稳定性。

#### R4-08 中 ｜ Blur.of 未防护 `src.copy` 返回 null / 源已回收，存在未防御的 NPE 路径
- **文件:行号**：`Blur.kt:15-17`
- **触发条件**：传入已 recycled、配置不兼容或为 null 的源位图。
- **实际后果**：`src.copy(...)` 在部分机型/配置下返回 null，`out.getPixels(...)` 直接 NPE。当前唯一调用点 `HomeActivity.kt:4174` 用 `catch (e: Exception)` 兜住并返回 null，崩溃不外溢，但模糊能力静默失效；库函数本身不健壮。
- **证据 / 推理**：`Blur.kt:15` `val out = src.copy(Bitmap.Config.ARGB_8888, true)`，未判空即 17 行 `out.getPixels`。
- **修复建议**：`copy` 后判空；校验 `src.isRecycled`、宽高 >0；不兼容配置时直接返回源图或降级。
- **release 处置建议**：建议补防御。

#### R4-09 中 ｜ 卡片构建期间主线程同步读写 SharedPreferences
- **文件:行号**：`CaptureOverlay.kt:497-525`（`addResultSections`）；`ActivityCaptureOverlay.kt:269-299`（`renderResults`）、`301-315`（`recordCurrent`）；`Core.kt:488-509`、`ActivityPageStore.kt:19-22,54-58`
- **触发条件**：打开抓取卡片 / 活动页记录卡片，或提交标记时。
- **实际后果**：`Store.marks(c)` / `ActivityPageStore.loadForPackage(c)` 在主线程同步读 prefs 并解析 JSON；`saveMarks` / `record` 在主线程序列化 JSON 后 `apply()`。条目多时主线程 IO + 解析叠加到卡片渲染帧。
- **证据 / 推理**：`CaptureOverlay.kt:500` `val marks = Store.marks(c).filter { it.pkg == targetPkg }`；`Core.kt:488` 读 prefs 后直接 decode。
- **修复建议**：列表数据后台预取、主线程投递；写入可后台串行化；减少卡片内同步 prefs 读。
- **release 处置建议**：条目规模不大时可接受；建议优化。

#### R4-10 中 ｜ DockView 背景纵向映射按"背景高 = 全屏高"换算，内容尺寸背景会纵向偏移
- **文件:行号**：`DockView.kt:271-277`、`304-310`、`357-363`、`557-563`
- **触发条件**：`backdrop` 是 `content`（内容区）尺寸快照，而不是整屏快照时（见 `HomeActivity.kt:4145-4148` 用 content 尺寸换算）。
- **实际后果**：`sy = bmp.height / displayMetrics.heightPixels` 假定背景覆盖整屏；内容区背景高度小于屏高时，纵向裁切坐标被压缩，玻璃透镜里透出的背影上下错位。
- **证据 / 推理**：`DockView.kt:272` `val sy = bmp.height.toFloat() / context.resources.displayMetrics.heightPixels`；而 `HomeActivity.cropBackdrop` 4147 行用 `stageH = content.height`，两套基准不一致。
- **修复建议**：背景换算统一使用内容区尺寸（与 `cropBackdrop` 一致），或在 DockView 内记录背景原始宽高再按比例映射。
- **release 处置建议**：视觉错位，建议修。

#### R4-11 中 ｜ DockView / MorphView / SwipeEditRow 的动画与延迟 Runnable 缺少 detach 清理，视图被动画/Runnable 间接持有
- **文件:行号**：`DockView.kt:96-120`（animator 字段）、`155-161`（`longPress` Runnable）、`665`（postDelayed）；`MorphView.kt:31,48,65-72,75-79`；`SwipeEditRow.kt:48-54,156,173-182`
- **触发条件**：视图所在窗口/Activity 被移除、服务销毁，而动画或长按 Runnable 仍排队/运行中。
- **实际后果**：没有 `onDetachedFromWindow` 里 `cancel()` 所有 animator、`removeCallbacks` 清理 Runnable；动画持有的 View 不能及时释放，Runnable 在 detach 后仍可能触发 `setManageAnimated` 等对 detached 视图的操作。属短暂到中等泄漏，随窗口销毁路径触发。
- **证据 / 推理**：`DockView.kt` 四个 animator（`lensAnimator/shiftAnimator/suckAnimator/ballAlphaAnimator`）+ 嵌套第二段 reveal 动画（795-803），均无 detach 兜底；`longPress` 仅在 ACTION_MOVE/UP/CANCEL 移除。
- **修复建议**：覆写 `onDetachedFromWindow`，统一取消动画、移除回调；Runnable 内先判 `isAttachedToWindow`。
- **release 处置建议**：建议修；短期影响有限。

#### R4-12 中 ｜ SplitGroupView 分屏 / 窄窗宽度兜底可能量错子项高度；展开 post 回调存在重入窗口
- **文件:行号**：`SplitGroupView.kt:65-107`（`expand`）、`114-126`（`collapse`）、`194-198`（`parentWidth`）
- **触发条件**：分屏 / 自由窗口 / 窄宽度设备上展开大组；或 post 尚未执行时又调用 `cancelAnimation()`/`collapse()`。
- **实际后果**：`parentWidth()` 兜底用整屏宽减去固定边距，分屏实际宽度更小，子项按错误宽度 measure，高度估算偏差；`expand` 的 `post` 回调里只判 `!isOpen`，未判动画是否已被取消，可能在取消后仍新起一个 animator。
- **证据 / 推理**：`SplitGroupView.kt:197` `resources.displayMetrics.widthPixels - context.dpi(44f)`；`66` `val w = width.takeIf { it > 0 } ?: parentWidth()`。
- **修复建议**：宽度优先取父 View 可用宽度；post 回调增加 `animating`/取消标志校验；measure 后校验 `full > 0`。
- **release 处置建议**：分屏场景需真机确认；常规手机形态影响小。

#### R4-13 中 ｜ 浮层球的垂直位置按整屏度量夹取，未扣除状态栏 / 导航栏 inset，可能落到系统栏下面
- **文件:行号**：`CaptureOverlay.kt:81-105`；`MarkOverlay.kt:147-165`；`CaptureCardUi.kt:340-350`（inset 辅助函数已定义但未被调用）
- **触发条件**：手势导航 / 横屏 / 状态栏较高的机型，球被拖到边缘或按默认位置放置。
- **实际后果**：`maxY = screenH - size - top` 未扣导航栏高度，球可能压在导航条上或被状态栏遮挡；`capStatusBarHeight/capNavBarHeight` 已写好却没有任何调用方（死代码）。
- **证据 / 推理**：`CaptureCardUi.kt:346-350` `capNavBarHeight` 定义后 grep 无使用点；`CaptureOverlay.kt:87` `val maxY = (screenH - size - top).coerceAtLeast(top)`。
- **修复建议**：夹取范围扣除状态栏/导航栏 inset；启用已有的 `capStatusBarHeight/capNavBarHeight`。
- **release 处置建议**：视觉/可点区域问题，建议修。

#### R4-14 中 ｜ ActivityCaptureOverlay 每秒 ticker 主线程重读窗口列表，卡片打开期间持续占用主线程
- **文件:行号**：`ActivityCaptureOverlay.kt:52-65`（`ticker`）、`216-219`（`startTicker`）
- **触发条件**：活动页记录卡片保持打开。
- **实际后果**：每秒一次 `captureActivityClass(pkg)`，内部遍历 `windows`、取 `root`、读包名/类名（`SwapService.kt:1213-1226`），在主线程重复执行；窗口多时叠加主线程负担。
- **证据 / 推理**：`ActivityCaptureOverlay.kt:57` `runCatching { c.captureActivityClass(pkg) }.getOrNull()`；63 行递归 `postDelayed`。
- **修复建议**：ticker 降频或改为窗口事件驱动；窗口读取挪后台线程后回推 UI。
- **release 处置建议**：建议优化。

### 低严重度

#### R4-15 低 ｜ DockView.onDraw 每帧新建多个 Paint / Shader / Rect，动画期 GC 抖动
- **文件:行号**：`DockView.kt:377-496`（`barGlow/barBottomShade/lensPaint/lensRim/lensTop/lensBottom/glow` 等局部 Paint）、`570-626`（球侧局部 Paint）
- **触发条件**：拖动 / 吸入吐出 / 选中框动画每帧重绘。
- **实际后果**：每帧分配多组 Paint、渐变 Shader，短动画期制造 GC 压力，低端机可见掉帧；功能不受影响。
- **修复建议**：复用成员 Paint/Shader，尺寸/主题变化时重建（参照 `Ui.kt:72-92` 既有做法）。
- **release 处置建议**：可后续优化。

#### R4-16 低 ｜ DockView 标签超长文本不裁剪，会溢出到相邻格
- **文件:行号**：`DockView.kt:500-514`
- **触发条件**：`labels/manageLabels` 单项文本过长。
- **实际后果**：`drawText` 按 `measureText` 居中，未设 ellipsize/最大宽，长文案越界压到旁边格子；纯视觉问题。
- **修复建议**：测量后按格宽裁剪或截断省略号。
- **release 处置建议**：可后续优化。

#### R4-17 低 ｜ 极窄宽度下 barWidth 可能为负，镜片矩形宽高为负
- **文件:行号**：`DockView.kt:191`（`barWidth`）、`198`（`itemWidth`）、`424-431`（`lensRect`）
- **触发条件**：超窄屏 / 宽度被压缩到很小。
- **实际后果**：负宽时 `lensW/lensH` 为负，`lensRect` 宽高为负，绘制行为异常（可能空画或残影）；`hitCell` 有部分兜底但绘制侧不完整。
- **修复建议**：`barWidth()/itemWidth()` 下限夹到 0，负宽时跳过镜片绘制。
- **release 处置建议**：边缘场景，可后续处理。

#### R4-18 低 ｜ AfterLayout 基础设施在生产代码无调用方（休眠代码），潜在强引用保留风险
- **文件:行号**：`AfterLayout.kt:19-56`（`pending/fallbacks` HashMap）、`180-203`（`postFallback`）
- **触发条件**：当前构建无 `AfterLayout.run(...)` 生产调用（仅单测使用）；未来若接线。
- **实际后果**：`pending`/`fallbacks` 以 View 为键强引用 View 与 action 闭包；若任务完成前 View  detach 且未走 `cancelAll`，会短暂持有 View/Context。当前 `cancelAll` 已在两处浮层关闭路径调用（`CaptureOverlay.kt:272,539`、`ActivityCaptureOverlay.kt:230`）。
- **证据 / 推理**：grep `AfterLayout.run` 仅命中 `AfterLayoutTest.kt`；生产侧只调 `cancelAll`。
- **修复建议**：接线前复核 View 引用生命周期；必要时改弱引用；当前可保留为备用设施。
- **release 处置建议**：无即时风险。

#### R4-19 低 ｜ MarkOverlay 面板入场动画在 removePanel 时未显式取消，detach 视图被动画短暂持有
- **文件:行号**：`MarkOverlay.kt:503-515`、`535-538`
- **触发条件**：面板打开动画进行中用户点关闭/提交/结束。
- **实际后果**：`dim.animate()/card.animate()` 未在 `removePanel()` 里 cancel；动画结束前 View 仍被 animator 持有，短暂内存滞留；不影响功能。
- **修复建议**：`removePanel` 内对 `panelRoot` `animate().cancel()`。
- **release 处置建议**：可后续优化。

#### R4-20 低 ｜ MarkOverlay 单例在服务对象替换时不清理旧实例窗口
- **文件:行号**：`MarkOverlay.kt:636-640`
- **触发条件**：服务重建后 `service` 引用变化，再次 `showOn`。
- **实际后果**：旧实例被丢弃但旧球/面板窗口未 removeView；与 R4-02 同源，单独列出用于单例路径。
- **修复建议**：替换实例前先对旧实例 `forceDismiss()`。
- **release 处置建议**：随 R4-02 一并修。

#### R4-21 低 ｜ NodeDrawView 普通节点描边色硬编码蓝色，未跟随皮肤
- **文件:行号**：`CaptureOverlay.kt:766-771`、`806-811`
- **触发条件**：深色/浅色主题下画节点轮廓。
- **实际后果**：普通节点 `0x554FA6E8` 固定，未取 `skin`；深色模式下对比/观感不一致；选中色已用 accent，普通色未主题化。
- **修复建议**：普通描边色纳入 Skin。
- **release 处置建议**：纯视觉。

#### R4-22 低 ｜ 手势行 / 选词面板缺少无障碍语义标注
- **文件:行号**：`SwipeEditRow.kt:31-40`（`editHint` 仅设 `IMPORTANT_FOR_ACCESSIBILITY_NO`）；`MarkOverlay.kt:395-455`（词 chip / 行）
- **触发条件**：无障碍读屏用户操作。
- **实际后果**：左滑编辑、选词勾选缺少 `contentDescription` / 状态语义；读屏无法感知可滑动项与勾选态。
- **修复建议**：补语义标注与点击状态。
- **release 处置建议**：可后续完善。

#### R4-23 低 ｜ RTL 语言未做镜像布局，组件默认 LTR 假设
- **文件:行号**：`SplitGroupView.kt`、`SwipeEditRow.kt`、`MarkOverlay.kt:325-336,395-411`、`CaptureCardUi.kt` 多处
- **触发条件**：阿拉伯语等 RTL 系统语言。
- **实际后果**：横向条 / chip 行 / 左右滑方向按 LTR 假设；RTL 下边距与滑动方向可能反置。本应用主要中文场景，影响有限。
- **修复建议**：必要时按 `layoutDirection` 镜像；滑动手势按 `layoutDirection` 换算。
- **release 处置建议**：非目标语种可暂缓。

#### R4-24 低 ｜ 异常被 `runCatching` / `catch Throwable` 静默吞掉，仅写日志，无降级提示
- **文件:行号**：`DockView.kt:268,301`；`LiquidGlass.kt:69`；`CaptureOverlay.kt:114,159,226,341,546,620,638,729`；`ActivityCaptureOverlay.kt:100,240,330`；`MarkOverlay.kt:190,214,230,240,301,536,543`；`NodeSnapshot.kt:174,219,235,243,250,257,264,290,297`
- **触发条件**：窗口操作、着色器编译、节点读取等任一路径抛异常。
- **实际后果**：异常统一进 `Log.add`，UI 侧通常静默降级（渐变兜底 / 空快照 / 窗口不显示），用户看不到明确失败原因；排障依赖日志。部分是有意防御（如 AGSL 编译失败回退渐变，见 R4-25）。
- **修复建议**：关键路径失败给轻量 Toast / 状态提示；区分"可降级异常"与"必须上报异常"。
- **release 处置建议**：可接受，建议分级。

#### R4-25 低 ｜ AGSL 着色器编译失败被吞后回退渐变（设计内降级，但需知晓兼容边界）
- **文件:行号**：`LiquidGlass.kt:59-85`；版本守卫 `DockView.kt:260,296`、`Ui.kt:148-151`
- **触发条件**：API < 33，或 RuntimeShader 编译 / uniform 绑定失败。
- **实际后果**：玻璃透镜退化为普通渐变，通透度下降；不崩溃。属有意降级。
- **证据 / 推理**：`LiquidGlass.kt:68` `if (Build.VERSION.SDK_INT < 33 ...) return null`；`69` `runCatching { ... }.getOrNull()`。
- **修复建议**：无需代码改动；release 说明里注明 API 26-32 为渐变玻璃质感。
- **release 处置建议**：保留。

#### R4-26 低 ｜ 快照复用时可能保留上一目标包的旧节点
- **文件:行号**：`CaptureOverlay.kt:308`（`snapshot = captureSnapshot(...) ?: snapshot`）、`554`
- **触发条件**：同一会话内某次 `captureRoot` 返回 null（窗口暂不可读）。
- **实际后果**：保留旧 `snapshot` 继续画轮廓/点选，旧节点可能属于上一个界面，选中错位；下次 `beginPicking` 会重抓。
- **修复建议**：抓空时清空 `snapshot` 或标注过期，避免旧节点参与命中。
- **release 处置建议**：建议小修。

---

## 2) 已读确认清单

| # | 文件 | 行数 | 完整通读 | 备注 |
|---|---|---|---|---|
| 1 | `DockView.kt` | 827 | 是 | 底部悬浮导航胶囊 + 星芒球，自绘玻璃/手势/动画 |
| 2 | `MorphView.kt` | 147 | 是 | 球→卡片膨胀过场全屏 View |
| 3 | `LiquidGlass.kt` | 86 | 是 | AGSL 单 pass 液态玻璃着色器构建 |
| 4 | `Blur.kt` | 77 | 是 | 纯 Kotlin 盒式模糊 |
| 5 | `SplitGroupView.kt` | 199 | 是 | 大组条分裂展开/收起容器 |
| 6 | `SwipeEditRow.kt` | 183 | 是 | 规则/标记子卡左滑手势壳 |
| 7 | `AfterLayout.kt` | 215 | 是 | 一次性布局后回调队列（当前生产无调用方） |
| 8 | `CaptureOverlay.kt` | 850 | 是 | 控件抓取浮层：触发球 / 智能卡 / pick 画布 / 详情卡 / `NodeDrawView` |
| 9 | `ActivityCaptureOverlay.kt` | 344 | 是 | 活动页抓取智能卡片 + ticker |
| 10 | `CaptureCardUi.kt` | 350 | 是 | 卡片共享外观 / 尺寸 / 入场动画 / inset 辅助 |
| 11 | `CaptureSession.kt` | 242 | 是 | 抓取会话状态机（超时 / 触发 / 收口） |
| 12 | `CaptureResult.kt` | 55 | 是 | 抓取结果数据模型与 `toMark` |
| 13 | `MarkOverlay.kt` | 740 | 是 | 标记浮层：智能球 / 选词面板 / `MarkBallView` / `MarkPick` |
| 14 | `NodeSnapshot.kt` | 300 | 是 | 纯数据节点树 / `AndroidRawNode` 适配层 / 快照构建 |

交叉核对（非本分区主文件，仅为确认调用链而读）：`SwapService.kt`（`captureRoot`/`captureActivityClass`/`onDestroy`）、`HomeActivity.kt`（背景抓拍/位图链路）、`Ui.kt`（Skin/GlassPanel/按钮/Sparkle）、`Core.kt`、`ActivityPageStore.kt`、`AndroidManifest.xml`、`app/build.gradle.kts`、`res/xml/swap_service.xml`。

---

## 3) 功能稳定性分级建议（release / preview）

### 3.1 建议进 release（配套修掉对应中低项后）

| 功能 | 载体 | 理由 / 前置条件 |
|---|---|---|
| 自绘玻璃容器（`GlassPanel` / `DockView` / `MorphView` / `MarkBallView`） | `Ui.kt`、`DockView.kt`、`MorphView.kt`、`MarkOverlay.kt` | 不依赖悬浮窗授权与无障碍取窗；SDK 版本有守卫，渲染路径有渐变兜底；主要风险是动画期分配（R4-15）与背景位图回收（R4-07/R4-11），修掉后稳定性可控。 |
| 标记选词面板 UI 壳（球、chip、勾选、提交布局） | `MarkOverlay.kt` | 纯 View 组装；但**必须先修 R4-01（节点回收）、R4-02（服务销毁回收）、R4-20（单例替换）**，否则长期稳定性不达标。 |
| 卡片共享外观 / 入场动画 | `CaptureCardUi.kt` | 无权限依赖；注意 R4-12 尺寸兜底与 R4-13 inset。 |

### 3.2 建议 preview 先行 / 需真机验证后再定 release

| 功能 | 风险点 | 建议 |
|---|---|---|
| 控件抓取会话（pick 画布、点选命中、详情确认、落库） | R4-03 主线程遍历、R4-04 乐观返回卡死、R4-05 残留回调、R4-09 主线程 prefs、R4-26 旧节点复用；命中坐标换算在分屏/横屏/手势导航下需实测 | 先在 preview 通道真机跑通主流机型（API 26–35、高 dpi、分屏），记录主线程耗时与命中率；达标后再进 release。 |
| 活动页记录会话（ticker、当前页记录） | R4-14 主线程轮询、R4-09 prefs 读写、R4-04 同源乐观返回 | 同 preview 先行；轮询改事件驱动后再评估 release。 |
| 盒式模糊背景 | R4-06 主线程 + 内存尖峰、R4-08 copy 空值 | 低端机/高 dpi 真机验证；掉帧则 release 退化为纯色渐变。 |
| AGSL 液态玻璃透镜 | 仅 API 33+；26–32 自动渐变兜底（R4-25） | 可保留；release 说明注明版本差异。 |
| 分屏 / 自由窗口 / RTL / 深色模式适配 | R4-12、R4-13、R4-21、R4-23 | 非主形态可暂缓；上线前补一轮多形态截图核对。 |

### 3.3 明确不在本分区的链路（供其他分区核对）

- **截屏权限**：本分区未使用 `PixelCopy` / `MediaProjection`；目标应用 `FLAG_SECURE` 窗口对无障碍内容检索的影响属于服务/权限分区，不在本笔记结论内。
- 悬浮窗未走 `SYSTEM_ALERT_WINDOW`，窗口类型为 `TYPE_ACCESSIBILITY_OVERLAY`；可用性前提是无障碍服务已启用且 `canRetrieveWindowContent=true`（`res/xml/swap_service.xml`）。
- preview 独占的 MCP 端点 / 前台服务与本分区 UI 链路无关。

---

## 4) 未验证项

1. **真机/系统版本矩阵**：API 26–32 与 33+ 在着色器、硬件加速、节点回收上的实际行为；主流国产 ROM（MIUI / ColorOS / OriginOS / MagicOS）对 `TYPE_ACCESSIBILITY_OVERLAY` 的窗口限制与异形屏 inset。均需真机确认，静态代码不能定论。
2. **主线程耗时与内存实测**：`NodeSnapshot.fromRoot` / `scanWords` / `Blur.of` 在节点量大、高 dpi 屏上的实际帧耗时、GC 频次与位图峰值；本笔记未做性能采样。
3. **节点回收泄漏的可观测表现**：`AccessibilityNodeInfo` 不 recycle 后的缓存耗尽阈值、是否触发系统侧服务重启，需在设备日志 / 无障碍服务状态上观察。
4. **命中坐标换算精度**：pick 画布上无障碍 bounds（屏幕坐标）与浮层窗口坐标（`LAYOUT_IN_SCREEN`）在状态栏/导航栏/横屏/分屏下的对齐偏差；`NodeDrawView` 的 translate 与 `rawX/rawY` 命中是否完全一致。
5. **服务重建时序**：无障碍服务被系统杀死后自动重启、用户开关无障碍等路径下，旧浮层窗口与 `inst` 单例的真实残留程度（R4-02/R4-20）。
6. **Release 混淆影响**：minify/shrinkResources 对自绘 View、反射式属性、资源 id 的裁剪结果；本笔记未做 ProGuard 核对（属其他分区范围）。
7. **空数据 / 超大文本边界**：节点数 0、超长类名/文本、超大 bounds、空 desc 等极端输入在卡片与画布上的实际渲染，未在设备上复现。
8. **AfterLayout 休眠设施**：当前生产无调用方；未来接线后的 View 引用保留行为未验证。

---

### 附：本分区扫描的风险模式覆盖

- `runCatching` / `catch Throwable`：见 R4-24 清单（`DockView/ LiquidGlass/ CaptureOverlay/ ActivityCaptureOverlay/ MarkOverlay/ NodeSnapshot`）。
- `!!`：本分区仅见 `ActivityCaptureOverlay.kt:152,170,179,197` 对刚赋值的局部字段非空断言（`resultsHost/currentLine/recordButton`），构造顺序保证，未单列为缺陷。
- `postDelayed / removeCallbacks / addView / removeView / updateViewLayout / recycle`：已逐文件扫描，结论见 R4-05、R4-11、R4-19、R4-20。
- 除本笔记所列外，未发现 `PixelCopy`、`MediaProjection`、`TYPE_APPLICATION_OVERLAY`、`FLAG_SECURE` 相关代码。
