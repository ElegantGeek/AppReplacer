# AppReplacer 开发文档

> 本文件是 AppReplacer 的项目规则文件（release-dev 的 `rules_file`）。
> 任何改动以本文件为准；与旧实现冲突时，先改文档再改代码。
> 本文档编写时基线：`2.37.2` / versionCode `154`；上一版为 `2.37.1` / versionCode `153`。

## 1. 项目定位

AppReplacer 是一个原生 Android 应用：通过无障碍服务观察前台应用，在命中规则时把当前应用替换成用户指定的去处。界面使用 Kotlin + 原生 View 自绘，不使用 WebView、不加载任何 HTML 预览。

- 包名 / applicationId：`com.elegantgeek.appreplacer`（preview 追加 `.preview`，4.0.0 起）
- 版本文件：`app/build.gradle.kts`
- 最低 SDK：以 `app/build.gradle.kts` 现状为准
- 构建：`./gradlew :app:assembleRelease`
- 单测：`./gradlew :app:testDebugUnitTest`
- 签名：`keys/release.jks`，alias `appreplacer`
- 发布：私有云盘 WebDAV `AppReplacer/versions/<版本>/`

## 2. 视觉与材质

### 2.1 唯一强调色

- 全局只有 **一个绿色强调色**（`Skin.accent`）。
- 所有“开启 / 选中 / 当前 / 可用”状态使用绿色。
- 所有“关闭 / 未选 / 不可用 / 次要”状态使用灰阶（`ink / soft / faint`）。
- 不再保留橙色、蓝色、紫色等第二强调色；`Skin.warn` 删除。
- 玻璃、文字、分割线、开关轨道全部走中性色；玻璃只用一圈极细渐变收边，不用粗描边、发光或外部投影。

### 2.2 玻璃与排版

- 卡片统一 `GlassPanel`：圆角 28dp、极细渐变收边、顶部细高光、左侧湿润反光、底部内侧压暗。
- 页面标题 32sp 粗体；标题右侧放数量元信息，标题下不再有描述句。
- 字体优先使用系统可用字体；不引入新字体包。
- 动效只做“吸入 / 铺开 / 蒙版过渡”，不做机械弹跳。

### 2.3 应用图标与夜间适配

- 图标是三层叠卡：后层大卡约 `780×700`、右上第二块约 `500×500`，前层绿色卡约 `720×760`；前卡很大，后层只露窄边，整体比 2.27.2 的预览缩一圈，2.27.4 再缩到 2.27.3 的 3/4。中心是白色双向替换箭头，右上角四角星。不使用参考项目的 `E` 字母或原图固定构图。
- 统一扁平、轻玻璃、通透：不做 3D 立体、投影、发光或描边；保留极细的横向玻璃纹理。
- Android adaptive icon 分两套资源：`drawable-xxxhdpi/ic_launcher_mark.webp` 是浅色前景，`drawable-night-xxxhdpi/ic_launcher_mark.webp` 是夜间前景；背景分别由 `drawable/ic_launcher_bg.xml`（`#FFFFFF`）和 `drawable-night/ic_launcher_bg.xml`（`#070A09`）提供。
- 前景是透明 Alpha，整体主体缩到 `210/432`（2.27.3 的 `280/432` 的 3/4），给 Android launcher 遮罩留安全区；`artwork/app-icon-1024.png` 是浅色展示稿，`artwork/app-icon-night-1024.png` 是夜间展示稿，`artwork/adaptive-preview-*.png` 是圆形 / squircle 遮罩预览。

### 2.4 星芒玻璃球

- 4.0.1 起由 main 源集共享的 `StarGlassRenderer` + `StarGlassView` 纯 Canvas / Shader 绘制，release 与 preview 共用同一套实现，不再使用 `ic_sparkle_gloss*.png` 位图资产。
- 几何固定：球体直径填满控件 95.4%；星芒尺寸 0.615×控件；四段三次贝塞尔、`K=0.275`，控制点贴近中心十字轴，形成长针尖 + 深凹弧。
- 材质：冷灰透明玻璃底、左上云雾反光、左侧纵向反光带、右下弧面反光、厚玻璃壁外缘高光、内侧柔和折射脊、轻微底雾与内阴影；星芒中心暖白 `#FFFCF6` → 翼尖冷银灰；全部 Canvas / Shader 代码绘制，无位图贴图。
- 按压：球体 0.93、星芒 1.08、暗层 16%；阻尼弹簧球 300 / 17.5、星芒 460 / 43；禁用态 45% 透明；浅色模式保持同一玻璃语言并保证星芒 / 描边可读。
- 底部导航球 `DockView` 与抓取悬浮球 `MarkBallView` 共用渲染器；管理态由 `StarGlassRenderer` 的 `tint = skin.accent` 染绿，隐藏 / 吸入动画保留。旧 `Ui.kt` 的 `Sparkle` 仅作为纯路径 / 渐变兼容包装。

## 3. 核心交互不变量

### 3.1 智能卡片牌堆

- 三张平面牌堆：前卡完整大小、不旋转、不缩放、不淡出；后卡按 HTML 的 slotPosition 露出 `-12dp / -24dp` 顶边。
- 左右滑是方向明确的浏览，不是同一个“下一张”：左滑把当前前卡压入返回栈并露出下一张；右滑把返回栈顶的上一张整卡提到最上层，从屏幕左侧外沿完整滑回前卡位。旧当前卡留在原位只轻微让位、压暗，不能整张向右抽走，也不能让上一张躲在下面只露一条边。没有左滑历史时右滑不接管，不能拿牌堆底部旧卡冒充上一张。
- 后卡以顶边为缩放锚点，缩放 `.98 / .96`、透明度 `.88 / .72`；原生不再使用大角度 `rotateY`，避免梯形“高出来一截”。
- 横向拖动时前卡整张平移，后卡从让出的边连续露出；左右都能循环。
- 纵向滚动仍交给卡片内部 `ScrollView`。
- 卡面任意位置可横向拖动；横向手势优先级高于内部控件，但**类型选择器例外**（见 6.7）。
- 松手后按位移 / 速度决定回弹或换卡，甩动阈值 900dp/s。

### 3.2 智能卡片出现位置

- 智能卡片只能从**星芒球的位置原地放大**，落点是卡片最终位置；不允许从屏幕左侧、顶部或任意原点出现。
- 展开目标矩形必须由稳定布局坐标计算：`overlay` 屏幕坐标 + `cardLeft/cardTop` + 计算出的宽高。
- 禁止依赖 `card.getLocationOnScreen()` 这种“布局尚未完成时可能返回 0/左侧”的坐标。
- 过场由 `MorphView` 绘制，卡片本体在过场后半段淡入；过场期间球隐藏。
- 牌堆内再开新卡时从后层升上来，不重复做球→卡过场。

### 3.3 悬浮导航栏与星芒球

导航栏三格：规则 / 识别 / 诊断。星芒球在右侧。

- **短按星芒球**：打开当前页面的智能卡片；如果用户已点空白收起整副牌，只有短按球才会恢复，切页不会强制恢复。
  - 规则页：新建规则卡。
  - 识别页：文字标记与快捷方式按应用合组；星芒球短按打开三种新增入口。
  - 诊断页：「设置」卡（偏好、浏览器缓存 / Cookie、版本、检查更新；诊断页本体只保留权限与运行日志）。
- **长按星芒球**：进入 / 退出管理导航栏。
- 管理导航栏**不绘制任何选中镜片**，也不能左右滑动；三格只作为三个可点按钮。
- 导航栏进入管理时不再把索引重置到 0；退出管理后镜片回到当前页面。
- 管理标签按页面自适应：
  - 规则 / 识别：`全选 / 取消选择 / 删除`
  - 诊断：`反馈 / 导出 / 清空`；反馈直达 WPS「替换应用bug反馈」表单，运行日志本身不再有长按操作。
- 管理态不使用行首圆形勾选框；多选反馈只靠卡片着色与标题计数，避免与导航选择框混淆。

## 4. 数据模型

### 4.1 Rule

```kotlin
Rule(
  id, sourceKind, sourceValue, sourceLabel,
  targetKind, targetValue, targetLabel,
  enabled, markIds
)
```

- `sourceKind` 支持 `"app"` 与 `"activity"`：
  - `app`：只按包名命中，代表整个应用（默认启动入口）。
  - `activity`：`sourceValue = "包名/完整活动类名"`，只有当前窗口类名匹配时才触发。
  - 2.33.0 起「替换为」不再单独打开活动选择器：应用入口只写整个应用；活动页、链接、小程序、Intent、命令统一走「智能识别」，识别层自动补全活动组件。旧 `activity` 编辑时保留具体页面，不再降级。
  - 来源入口也只写应用；旧 `activity` 来源仍按 `sourceValue.substringBefore("/")` 读取并在规则列表显示，保存时保留，不因重选来源被降级。
- `targetKind` 支持：`app / activity / url / wxmp / alimp / cmd / intent`；`broadcast` 只保留旧数据兼容读取与执行，新智能识别不再产生。
- 旧数据中 `sourceKind = activity / url / wxmp` 仍可读取显示；进入编辑后：
  - `activity`：保留为活动来源，取 `sourceValue.substringBefore("/")` 作为应用包名。
  - `url / wxmp`：无法从无障碍可靠还原应用，清空来源，要求用户重新选择应用。
- 规则启用状态 `enabled` 控制替换引擎是否执行。

### 4.2 Mark

```kotlin
Mark(
  id, pkg, appLabel, text, note,
  enabled = true
)
```

- 新增 `enabled` 字段，默认 `true`；旧 JSON 没有该字段时按 `true` 读取，保证兼容。
- 长按单个标记：切换该标记启用状态。
- 长按应用标记组：组内全部启用 / 全部禁用；混合状态时先全部启用。
- 替换引擎只匹配 `enabled = true` 的标记。
- 规则编辑器只展示启用中的标记；保存时丢弃已禁用标记的引用。

### 4.3 替换引擎执行顺序（ReplacementEngine）

自动替换的唯一决策层是 `ReplacementEngine`，纯 Kotlin、无 Android 依赖；`SwapService` 只负责读前台、扫文字、执行 `Actions.launch`。

1. **前台**：`watchForeground()` 只认 `rootInActiveWindow` 或 focused / active window；读不到时才用 UsageAccess 250ms 兜底，绝不拿旧缓存长期扫描。
2. **候选**：规则启用、有目标、来源为 `app` / `activity` 且当前包匹配；`TargetRules.isSameSourcePage` 先排除“应用 → 同一个应用”“活动 → 同一个活动”。
3. **来源级判断**：取出该来源下全部候选规则，先看候选里是否至少有一条带 `markIds`；不再按第一条规则先到先得。
4. **无标记直达**：整个来源下没有任何标记时，不扫页面文字，直接放行全部目标；只有应用 / 活动来源适用，旧的小程序 / 链接来源仍要求标记。
5. **有标记扫描**：来源下只要有一条带标记规则，就用同一拍页面文字匹配任意一个启用标记；命中才放行，整组没命中就等待，绝不跳。
6. **全部执行**：放行后按规则顺序把该来源下所有可用目标一起拉起，不只执行第一条；无标记规则和有标记规则在同一组内全部执行。
7. **目标锁与交接**：整组目标启动后记录目标包 / Activity；目标页在前台时整组不重跑。目标刚拉起、来源页还没切走的 2 秒内保持交接窗口，避免启动慢时重复拉起；目标类名未上报时同包目标先按目标锁处理。
8. **最终门闩**：每条目标仍做目标自身校验、同页目标拦截和 `SwitchGate` 250ms 防连发；整组执行另有 500ms 防抖。来源级已放行时不再逐条用标记二次过滤。
9. **执行**：Activity 目标固定普通 `startActivity` → Shizuku `am start` → Root `su -c am start`；普通成功不碰特权。`MarkPick` 会话期间暂停；屏幕熄灭 / 服务停止暂停。

## 5. 页面规范

### 5.1 标题与数量

三页统一：标题 + 右侧元信息，**标题下不写描述句**。

| 页面 | 普通态 | 管理态 |
|---|---|---|
| 规则 | `N 条 · M 启用` | `已选 X · 共 N` |
| 识别 | `N 个 · M 启用` | `已选 X · 共 N` |
| 诊断 | `R/5 就绪` | `R/5 就绪`（诊断没有多选，保留就绪计数） |

- 数量元信息使用 `skin.soft` 12sp，贴标题右侧底部对齐。
- 管理态数量随选择实时刷新。
- 空列表时只显示标题与 `0` 计数，不再放“新建”按钮或说明长文。

### 5.2 页面内容

- 规则页：按来源应用分组的规则组卡；收起态只有左侧状态点、应用名和「展开」，不显示条数/启用数。点击组条后大组条消失，按子规则数量向下裂成独立玻璃卡；展开后不再保留单独的大组状态点。子规则点条身收起整组，左滑进入编辑卡，右侧「触发」手动拉起一次目标，长按只启停该条；管理态右侧为「选择 / 已选」。无新建按钮，创建只走星芒球。
- 识别页：按应用分组的识别组卡；收起态与规则组条一致。文字标记与快捷方式共用组头。点击组条后大组条消失，按子标记数量裂成独立玻璃卡；每张子卡左侧是状态点和标记内容，右侧是「标记」。子标记只有右侧「标记」进入预选好应用的标记卡，点条身其他位置收起整组，长按只启停该条；不再有滑动编辑。新建标记卡始终显示应用行，底部为「标记」，选好应用后留在当前卡；识别页星芒球短按先出现三种新增入口，文字标记从入口进入。
- 诊断页：权限区自上而下为常用权限卡（无障碍 / 后台 / 使用情况）+ 默认折叠的“高级权限”（Root / Shizuku 任意一项开启才亮绿，两项都关时灰点占位；右侧「展开」可单独点击）+ 两条入口状态行「隐藏最近任务」「临时桌面」+ 只读运行日志。两条入口行各占一行、都有左侧状态点，整条可点击；隐藏最近任务整条点击 / 长按都切换，临时桌面点击打开独立临时桌面卡；两条都不进 `x/5` 分母。高级权限整条也可点击 / 长按展开；展开后长按 Root / Shizuku 任一张合回。日志操作不再从日志卡展开，反馈 / 导出 / 清空在长按诊断管理栏；设置卡只留主题、浏览器缓存 / Cookie、版本与检查更新。
- 识别页的应用组条点击不再直接进入编辑卡；展开后点文字标记进入编辑，点快捷方式直接拉起。新建标记卡只有一个当前卡：应用行 + 底部「标记」，选好应用后显示应用名和包名，不切单独的添加标记详情页；卡内不再列已有条目，已有条目只在识别页组条内。
- 所有智能卡片的最终确认按钮固定在卡片底部悬浮区，不跟着正文滚动；卡内正文在悬浮区上方结束。当前覆盖新建 / 编辑规则、智能识别、添加标记、下载更新。

### 5.3 长按语义

- 规则组条长按：整组启用 / 禁用，混合状态先全部启用；子规则长按：只切换该条。点击组条只展开，点击子卡进入编辑，不启停。
- 识别组条长按：文字标记与快捷方式整组启用 / 禁用，混合状态先全部启用；子条长按：只切换该条。点击组条只展开，点文字标记进入编辑，点快捷方式直接拉起，不启停。
- 规则 / 标记子卡不再支持任何滑动手势：左滑编辑已取消，右滑没有动作，也没有删除、左滑删除、右滑编辑。
- 高级权限收起态点击或长按都展开，右侧「展开」也可单独点击；展开态长按任意权限卡合回。高级权限没有“禁用”概念，左侧绿点常显。
- 管理态：已经展开的长条保持展开，展开后的子条继续构建并可直接多选；组头点击只负责展开，不再整组选中。整组选择走管理栏「全选」。
- 删除只在管理态通过“删除”完成。
- 长按不再与删除确认卡冲突；`confirmCard` 只保留给清空日志等真正的破坏性操作。

## 6. 本轮八项整改

### 6.1 管理导航去掉选择框

- `DockView.drawBar()` 只在非管理态绘制 `lensRect` 镜片。
- 管理态不绘制镜片、不跟手、不显示“选中框”。
- 管理态 `onTouchEvent` 改为点击三格直接执行动作，不再拖动更新 `dragFraction`。
- 长按进入管理后，导航索引不再强制归零。

验收：长按球进入管理，导航栏只剩三格文字按钮；左右滑动不会出现高亮镜片，也不会切换动作。

### 6.2 诊断页智能按键

- 短按：打开「设置」智能卡片，卡片内包含：
  - 偏好：主题（白天 / 夜晚 / 跟随系统）；隐藏最近任务已移到诊断页权限区，不再在设置卡出现
  - 浏览器：清除应用缓存、清除 Cookie（系统 WebView / CookieManager API）
  - 版本信息与检查更新（不再显示更新源说明）
  - 诊断权限、两条入口状态与只读运行日志留在诊断页本体；日志卡不再注册长按，也没有“长按操作”提示。
- 长按：进入管理导航栏，标签为 `反馈 / 导出 / 清空`；反馈打开 WPS 表单，不再 Toast 拒绝，也不出现选择框。
- 诊断页本体只保留权限与运行日志。

验收：诊断页短按出工具卡、长按进管理；管理态无镜片；反馈 / 导出 / 清空可执行；日志卡长按无反应、日志区无长按提示。

### 6.3 单一绿色强调色

- `Skin.accent` 改为绿色；删除 `Skin.warn`。
- 权限卡未开启状态由橙色改为灰色；已开启仍绿色。
- 全局审计 `skin.warn`、硬编码蓝 / 橙 / 紫；除绿色外全部灰阶。
- 保持玻璃材质不变，只换 token。

验收：全应用只有一种绿色强调；没有橙色警告色。

### 6.4 标记页去掉新建按钮

- 删除标记页尾部的 `＋ 新建标记` `GhostButton`。
- 标记创建只通过星芒球短按。
- 举一反三：规则页同样不出现页面级新建按钮。

验收：标记页滚动到底没有新建按钮；空态也没有。

### 6.5 卡片从星芒球原地放大

- `pushCard()` 的 `to` 矩形改为稳定坐标：
  - `overlay.getLocationOnScreen()` + `cardLeft/cardTop` + 计算宽高。
- 不再使用布局未完成时的 `card.getLocationOnScreen()`。
- 球心 `from` 仍取 `dock.ballCenterOnScreen()`。
- 过场结束后卡片位于屏幕中心，牌堆重排。

验收：任何页面点球，卡片从球位置向外长开，不从左侧出现。

### 6.6 长按启用 / 禁用

- 2.25.0 后规则按来源成组，见 6.27；规则子项长按调用 `toggleRuleEnabled`，规则组条长按调用 `toggleRuleGroup`。
- 标记组条长按调用 `toggleMarkGroup`，子标记长按调用 `toggleMark`；删除弹窗早已移除。
- 增加 `Mark.enabled` 与持久化；替换引擎过滤禁用标记。
- 删除确认只存在于管理态“删除”。

验收：长按规则 / 标记只切换启用状态；无“删除 / 取消”卡片弹窗。

### 6.7 新建规则的来源与类型选择器（2.33.0 已被 6.46 取代）

> 2.33.0 起「替换为」删除活动选择器，活动页统一走「智能识别」；以下保留为 2.32.0 及之前的实现记录。

**来源 / 替换为（2.23.0 ～ 2.32.0 的两步链路）**

- 两处都点应用值行进入同一个应用选择器；选完应用后立即进入活动页面选择器。
- 活动选择器标题「选择活动页面」，搜索框固定；列表不再按 `exported` 过滤，无障碍能观察到的未导出页面也会列出。
- 默认入口永远第一行、不参与搜索过滤；它代表整个应用，点击写回 `kind = "app" / value = 包名`。
- 点击其他 Activity 写回 `kind = "activity" / value = 包名/完整活动类名`；来源标签显示“应用 · 页面”。
- 即使系统没返回任何 `ActivityInfo`，默认入口也会保留，用户仍然可以选整个应用。
- 没有“添加”按钮、没有“直接使用应用”跳过按钮；单选项，点选即确认并关窗。
- 旧的活动来源 / 活动目标编辑时保留具体页面，不再归回应用层；保存后继续写 `activity`。
- 目标选到未导出页面时，保存校验按普通 → Shizuku → Root 链条判断：普通可解析、特权可用、或包存在但类未暴露在 manifest，都允许保存；来源不受影响，因为无障碍只需要观察。
- 同包不同 Activity 目标不拦（QQ → QQ 空间页）；只拦“整个应用 → 同一个应用”和“活动 → 同一个活动”。
- “使用情况访问”用于识别当前 Activity 类名；权限提示统一放到后续权限引导，不在活动选择器里重复。
- 顶层「替换为」仍有 **应用 / 智能识别** 两个互斥入口；「智能识别」覆盖链接、微信/支付宝小程序、Intent / 深链、命令、活动类名与包名，广播不再产生。
- 智能识别卡不设顶部按钮：输入即用 `TargetDetect.kindOf()` 自动归类并更新徽标；粘贴按钮在输入框右下角；每种类型附“怎么获取”教程。
- 保存前校验小程序文本；Intent 必须能解析到 Activity，解析不到就不写入规则。
- 应用与活动选择器都固定标题 / 搜索，只有列表本身滚动；标记选择条继续锁定牌堆横向手势。

验收：来源和替换为都能走“应用 → 整个应用 / 活动页面”；未导出活动能看到；默认入口代表整个应用；旧活动规则编辑不降级；普通可启动 / 特权可启动 / 动态内部页可保存，同包不同 Activity 可保存。
### 6.8 标题与描述优化

- `header()` 改为标题 + 右侧数量，删除 subtitle 参数与标题下描述。
- 规则 / 标记 / 诊断三页全部适用。
- 普通态显示总数 / 启用数；管理态规则 / 标记显示已选 / 总数。
- 数量文案与选择状态共用同一套计算，选择变化后即时刷新。

验收：三页标题下没有描述行；数量在标题右侧；管理态显示已选 / 共几。

### 6.27 2.25.0 组条手势统一与双权限绿点

> 2.30.2 已把规则子条改回「触发」+ 左滑编辑；2.30.1 仍是标记子条和高级权限的定稿。以下为 2.25.0 历史记录。

- 规则页按来源应用合成组卡（`activity` 来源取 `包名` 归组）：组条点击展开 / 收起；长按整组启停；展开后子规则点击编辑，长按只启停该条。旧单条规则卡不再从页面调用。
- 标记页应用组卡同规则：组条点击展开 / 收起；长按整组启停；展开后子项前显示应用图标和标记内容，子项点击进入原标记编辑卡，长按只启停该条。组条不再点击直接进编辑卡，也不再长按整组展开。
- 展开状态分别记录在 `expandedMarkGroups` / `expandedRuleGroups`；子项启停触发 `renderPage` 后保持展开；管理态强制收起，组条点击只做整组多选。
- 诊断高级权限：整条卡片可点击 / 长按展开；展开后长按 Root / Shizuku 任一张合回；右侧“展开 / 收起”只作文案，不再单独消费点击。左侧绿点只在 Root 与 Shizuku 都授权时显示，只开一项不显示灰点。
- 回归：新增 `markGroupsExpanded`、`ruleGroupsExpanded`、`markChildLongPressOnlyOne`、`markGroupLongPressDisablesAll`、`ruleGroupLongPressDisablesAll`、`advancedLongPressExpands`；全量 91 项测试。

### 6.37 2.30.0 悬浮确认栏、长条三段与管理态保展开

- `pushCard(body, primary, scrollBody, footer)` 新增底栏：footer 直接挂在 `GlassPanel` 底部，左右 22dp、底边 20dp、高 48dp；正文用 `bottomMargin = 76dp` 在按钮上方结束，不再跟着卡片内容滚动，也不会被按钮盖住。
- 新建 / 编辑规则的「创建规则 / 保存」、智能识别的「使用识别结果」、标记卡的「选择应用 / 添加标记」、更新卡的「下载并安装」全部从正文移入底栏。
- 规则 / 标记的收起组条和展开子条统一三段：左绿点、中名称 / 描述、右动作。组条右侧「展开」；规则子条保留两行“来源 / → 目标”，右侧「编辑」；标记子条中间是标记文本，右侧「编辑」。
- 取消 `SwipeEditRow` 在规则 / 标记子条上的绑定：不再响应左滑编辑，右滑也不会出现删除；2.30.1 收紧为普通态只有右侧「编辑」进入编辑卡，点条身其他位置收起整组，长按仍只切换该条启用。
- 管理态 `expanded = expandedRuleGroups.contains(key)` / `expandedMarkGroups.contains(pkg)`，不再乘 `!managing`；子条在管理态继续构建，点击只切换选中，右侧文案变「选择 / 已选」。
- 管理态组头点击只展开，不再整组选中；整组选择仍由管理栏「全选」完成。
- 高级权限条左侧点始终占位；2.30.1 改为 Root / Shizuku 任意一项开启才用强调绿，两项都关时用灰点。右侧「展开」与整条都可点击展开，长按整条仍展开，展开后长按 Root / Shizuku 合回。
- 回归：2.30.1 将子条点击拆成 `childBodyTapCollapsesGroup` / `childEditActionOpensRuleEditor` / `markChildBodyTapCollapsesGroup`；`manageKeepsExpandedRuleGroup`、`manageKeepsExpandedMarkGroup`、`floatingCardFooters`、`floatingMarkFooter`、`advancedHintClickExpands` 保留；全量 105 项测试，0 失败。无 adb 真机，底栏与展开态在真实 HyperOS 上的触控仍待实测。

### 6.38 2.30.2 规则触发 / 左滑编辑与新建标记卡合并

- 规则子条普通态右侧改回「触发」：点击直接 `Actions.launch` 目标并写 `Manual trigger` / `Manual launch` 日志，不经过来源、标记和前台门闩；规则禁用时按钮灰显，点击只提示先启用。
- 规则子条重新套 `SwipeEditRow`：条身点击收起整组，长按切换该条，左滑进入编辑卡；右滑无动作。管理态不套手势壳，右侧仍是「选择 / 已选」，点条身只切换选中。
- 新建标记卡改为单卡流程：应用行始终可见，底部固定「标记」；未选应用时点应用行或底部先打开应用选择，选好后同一张卡显示应用名和包名，再点「标记」进入目标应用取字。
- 删除单独的添加标记详情页：已有标记继续保留在当前卡里，可长按启停或删除，不再从应用组切到另一张详情卡。
- 回归：`leftSwipeChildOpensRuleEditor`、`ruleTriggerButtonLaunchesTarget`、`floatingMarkFooter` 改为底部「标记」；全量 106 项测试，0 失败。

### 6.46 2.33.0 活动并入智能识别与自动补全库

- 「替换为」删除单独的活动选择器：应用入口只选整个应用；活动页、链接、小程序、Intent、命令统一从「智能识别」输入。来源入口同步收为只选应用；旧 `activity` 来源仍保留读取与显示，但不再新建。
- 新增 `TargetResolution` 与 `TargetDetect.resolve()`：一次完成归类、补全、预览说明与错误提示。
- 活动补全：`包名/.类名`、`包名/类名`、完整类名、短类名都规范成 `包名/完整类名`；完整类名按已安装 Activity 的真实声明包匹配；短类名先来源应用、再全机唯一同名；补不齐且有来源应用时按来源包兜底，保存后交给三级链验证。
- 链接补全：缺 scheme 默认 `https://`，保留原 `http://`；修正 `http:/`、`https:/`、`https//`、`//host`、`host:port`；`mailto:` 等自定义 scheme 不强行加 https。
- 识别库扩展：支持 `activity:` / `component:` / `action:` / `shell:` / `命令:` 前缀；Shell 命令前缀覆盖 `su / sh / adb / am / pm / settings / input / screencap / screenrecord / appops / svc / media / uiautomator / toybox / busybox / magisk` 等；`包名/` 残缺或小写类名归活动并报错，不再落成链接。
- 保存校验对齐：Activity 只校验组件格式、目标包存在，`exported / enabled` 不再一票否决；普通启动、Shizuku `am start`、Root `su -c am start` 的真实结果决定最终成败。
- 回归：新增智能识别补全测试（链接 scheme、活动短类名 / 完整类名 / 显式组件、命令、残缺组件错误）；全量 121 项单测，0 失败。无 adb 真机，真实 QQ / Shizuku 启动仍待设备验收。

### 6.47 2.33.1 同应用内目标 Activity 重触发与设置长条统一

- `LaunchGuard` 记录 `sourcePkg + sourcePageKey + targetPkg + targetClass`；同应用内目标 Activity 真正到前台后，回到来源页面才解除，允许再次识别标记并跳转。
- `watchOnce` 把 UsageAccess 当前 Activity 类名交给 `LaunchGuard`；目标页仍在前台时不解锁，只有包名的无障碍事件不再误清同包守卫。
- 目标类名未及时上报时保留 2 秒交接窗口；同一来源页 30 秒内最多兜底一次，避免目标打不开时每 2 秒重复拉起；没有 Activity 类名不盲跳。跨应用目标仍按目标包前台判断。
- 设置卡长条统一：左侧状态点 + 中间名称 + 右侧状态 / 功能。隐藏最近任务开关行右侧显示「已开启 / 未开启」+ 开关，状态点随开关实时变绿 / 变灰；主题行、清除缓存 / Cookie 动作行统一左侧绿点和 70dp 行高。
- 回归：新增同应用目标重触发、目标页仍在前台、无类名不盲跳、30 秒兜底限制、包名事件不清守卫等断言；全量 128 项测试，0 失败。无 adb 真机，真实 HyperOS 返回行为和开关实机观感仍待验收。

### 6.63 2.36.8 原始 ID 改走微信 OEM 快捷方式 token

2.36.7 的 Shizuku 方案在设备上报 `SecurityException: Not allowed to start activity`：shell UID 没有权限启动微信未导出的 `AppBrandLaunchProxyUI`。

- 微信 `WXCommProvider` 的 `getWxaInfo`（API 51）会给 OEM 桌面返回最近使用小程序的 `WX_SHORTCUT` Intent。`na.Ej` 生成 `type=3`、加密 `id` / `ext_info`、`h.Ej(appId, uin)` token、`ext_info_1` 和 `digest`，原本就是给桌面快捷方式用的。
- `WXShortcutEntryActivity` 是 exported 的；收到同一组 extras 后由 `WxaLauncherShortcutEntry`（type 1023）走本地 `StartAppBrandUIFromOuterEvent`，不经过服务端 `NetSceneTranslateLink`，也不触发未导出 Activity 的权限检查。
- `WeChatWxaShortcut` 查询 API 51 的 type 1 / type 2 列表，按 `gh_` 原始 ID / AppID 匹配目标；解析 `intentInfo` JSON 后，把 `type` 改为 1023 再投给 `WXShortcutEntryActivity`。
- `Actions.launchWxmp()` 对 `gh_` 原始 ID优先走该快捷方式 token；没有本机记录时才回退旧 Shizuku `AppBrandLaunchProxyUI` 代理。
- 回归：`compileDebugKotlin`、`testDebugUnitTest` 通过；无 adb 真机，`getWxaInfo` 是否返回目标记录与 type 1023 的本地拉起结果仍待设备实测。

### 6.66 2.37.3 两条入口移进诊断权限区

- 诊断页权限区在常用权限与「高级权限」之后增加两条独立入口行：`隐藏最近任务`、`临时桌面`。两行各占一行、左侧状态点、整条可点击。
- `隐藏最近任务`：整条点击 / 长按都切换，右侧只写「已开启 / 未开启」，不画独立开关；切换后立即写偏好并同步本应用任务卡。
- `临时桌面`：显示「已设为桌面 / 当前：<桌面名>」，右侧「管理 / 去切换」，点击打开独立临时桌面卡。
- 两条只算入口状态，不进 `x/5 就绪` 分母，分母仍固定五项系统权限。
- 设置卡删除「偏好 · 隐藏最近任务」行与整个「快捷方式」区；偏好只留主题，浏览器与关于不变。
- 回归：`settingsToggleRowHasNoSwitchAndSupportsTapAndLongPress` 移到诊断页并改名 `diagHideRecentsRowHasNoSwitchAndTogglesByTapAndLongPress`；`diagSettingsShowsDesktopEntry` 改为 `diagPermissionsHoldHideRecentsAndDesktopEntries`（诊断页有两条、设置卡没有）；`settingsRowsShareVersionRowSize` 收为设置卡现存四条。全量 161 项 0 失败。
- 无 adb 真机；两条入口的实际观感、隐藏最近任务切换后的最近任务表现仍待设备确认。

### 6.65 2.37.2 临时桌面入口移入设置卡

- 诊断页 `diagPage()` 删除「临时桌面」权限长条，恢复常用权限三项。
- 诊断页星芒球短按的 `diagSettingsCard()` 增加「快捷方式」区与「临时桌面」操作长条：显示当前桌面身份，右侧「管理 / 去切换」，点击打开 `openDesktopRoleCard()` 独立卡。
- 独立卡继续承载设为桌面、切回原桌面、刷新状态、系统桌面设置与已保存数量；识别页读取 / 接收卡只保留打开该卡的入口。
- 回归：`settingsRowsShareVersionRowSize` 把「临时桌面」纳入设置长条统一高度检查；新增 `diagSettingsShowsDesktopEntry`；161 项单测通过。

### 6.64 2.37.1 识别页牌堆、临时桌面独立卡与快捷方式通用入口

- 识别页智能球三种入口打开新卡时不再调用 `closeTop()`；沿用 `pushCard()` 的后层升牌堆，旧卡留在牌堆里，新增卡从后层升到前卡。
- 临时桌面独立成卡 `openDesktopRoleCard()`：设为桌面、切回原桌面、刷新状态、打开系统桌面设置都只放在这张卡；读取 / 接收卡只保留打开这张卡的入口，不再内嵌授权按钮。
- 诊断页增加「临时桌面」长条，点击或长按都打开同一张独立卡；卡内显示当前桌面身份、已保存快捷方式数量。
- `PinRequestActivity` 整段 `try/catch`，接收非微信应用（如米家）的 PinItemRequest 时异常不再直接带崩进程；新增 `CrashGuard` 将未捕获异常写入运行日志。
- 接收创建卡删除 `com.tencent.mm` 硬编码与「打开微信」，改为 `pushAppPicker` 通用「打开应用」入口；文案改为打开任意目标应用后在其内部「添加到桌面」。
- 回归：新增 `identifyAddCardKeepsStack`、`captureCardUsesGenericAppEntry`、`diagnosticsShowsDesktopEntry`；全量单测 161 项通过。

### 6.62 2.36.7 原始 ID 改走微信内部 AppBrandLaunchProxyUI

2.36.6 投递 `WXBizEntryActivity` 后仍被微信的 `NetSceneTranslateLink` 转成网页，最终落到 `MMWebViewUI`。微信内部真正按 `LaunchParcel` 直接拉起小程序的入口是未导出的 `com.tencent.mm.plugin.appbrand.launching.AppBrandLaunchProxyUI`，它不校验调用方 AppID / 包名 / 签名，只看 `LaunchParcel` 里的 `userName / appId / path`。

- Shizuku UserService 改为接收 `userName / appId / path` 三个字符串，在 shell UID 进程里构造 `Intent` 与微信同名 `LaunchParcel`，再 `startActivity`。不把 Parcelable 跨 Binder 传到 UserService，避免 UserService 进程没有本应用 classloader 时反序列化失败。
- 目标组件固定 `com.tencent.mm/com.tencent.mm.plugin.appbrand.launching.AppBrandLaunchProxyUI`；`extra_from_mm=false` 让微信走 `FromClientPreconditionProcess`，不需要 `extra_entry_token`。
- `LaunchParcel` 按微信 8.0.80 的真实字段类型和顺序写入；`AppBrandStatObject` 按真实 `writeToParcel` 顺序重写：`int, string, int, string, int(boolean), int, int, string, Parcelable, string, Bundle, int, int, string, string, string, int, byte, byte`，之前字段顺序写错会导致整段 Parcel 错位。
- `LaunchParcel.o` 必须是有效 `AppBrandStatObject`；`o.f` 作为 scene 传 1001。`e`（appId）为空时微信会按 `userName` 从本地记录解析 AppID；输入支持 `gh_xxx@页面路径`。
- 不再调用 OpenSDK provider，不再生成 `jumpWxa` / `weixin://dl/business` 网页回退；Shizuku 不可用时只 toast 并写日志。
- 回归：`WeChatParcelTest` 校验 `LaunchParcel` 往返与 `gh_` / 路径解析；全量单测通过。无 adb 真机，UserService 启动未导出 Activity、微信本地 AppID 解析与 Android 17 后台限制仍待设备实测。

### 6.61 2.36.6 原始 ID 改走 Shizuku / Root 内部入口，绕开 provider 签名校验

2.36.5 的 provider 路线在设备上被微信弹“由于应用包名签名信息校验不通过，无法分享到微信”拦下：微信校验的是调用方 AppID 与本应用包名 / 签名的归属，公开 AppID 不能借用。2.36.6 改为特权 shell 直接投递微信内部 `com.tencent.mm.plugin.base.stub.WXBizEntryActivity`。

- `MiniPrograms.wechatJumpWxaUri()` 按微信 8.0.80 `k0.n` 的真实格式生成 `weixin://dl/jumpWxa/?appid=...&userName=<gh_...>@app&path=...&invokeData=&pathType=0&runtimeAppid=&runtimeTicket=&runtimeSessionId=`。
- `PrivilegeLaunch.launchActivityData()` 支持 action、data URI 与 String / Int / Long / Boolean extras；`am start` 命令由 `buildAmStartCommand()` 统一拼装，data 中的 `&` 和引号全部 shell quote，不接受裸命令。
- `Actions.launchWxmp()` 对 `gh_` 原始 ID 只在 Shizuku / Root 可用时发起内部入口：`key_command_id=19`、`translate_link_scene=0`、`key_translate_link_type=0`、`key_app_id`、`key_user_name`、`key_package_name`。`translate_link_scene=0` 不再走 OpenSDK 的转链 / 包名签名校验，按 `userName` 直接拉起。
- 不再调用 provider，避免再次触发签名校验弹窗；Shizuku / Root 都不可用时只 toast 提示并写日志，不伪造成功。
- 回归：新增 jumpWxa data URI 与 `am start` 命令断言；153 项单测通过。
- 无 adb 真机；非导出 Activity 的 shell 权限、微信登录态和 Android 17 后台启动限制仍待设备实测。

### 6.60 2.36.5 微信原始 ID 拉起修复：provider 可见性、唤醒重试与去掉网页回退

用户实测 2.36.4 原始 ID 后进入 `com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI` 网页，而不是小程序。日志关键序列：

- `WX raw provider unavailable, fallback scheme: gh_698d67496302`
- `WXBizEntryActivity` → `WXCustomSchemeEntryActivity` → `WXBizEntryActivity` → `MMWebViewUI`

根因：provider 查询返回空，代码退回 `weixin://dl/jumpWxa/...`；微信 8.0.80 把这个 scheme 当作网页打开。修复：

- AndroidManifest 的 `<queries>` 除 `com.tencent.mm` 包外，增加 `<provider android:authorities="com.tencent.mm.sdk.comm.provider" />`，覆盖 Android 11+ 对 provider 的可见性过滤；这是“日志里 provider 查询直接空、微信进程都没起来”的首要修复。
- `Actions.launchWxmp` 新增 `resolveContentProvider` 日志；provider 查询异常记录异常类与 message，查询返回 null 记录当前调用方 appid。
- provider 查询失败时先正常唤醒微信主界面，等 800ms 再查一次；部分系统不允许后台直接拉起 provider，微信进程起来后第二次才可用。
- 不再回退 `jumpWxa` scheme，彻底避免“小程序变网页”。provider 仍失败时只记录 `WX raw provider failed`，不再打开网页。
- 调用方 appid 候选改为 `wxd930ea5d5a258f4f`（微信官方 Android 拉起小程序示例）和 `wx2604a227cbdfc489`（公开跨时空快捷方式同款），逐个尝试并记录。
- 保留 153 项回归；新增断言改为默认官方示例 appid，并覆盖第二候选 appid 的 selectionArgs。

验证状态：没有 adb 真机；2.36.5 的 provider 可见性、启动重试和微信侧实际拉起仍需用户设备实测。若日志仍出现 `exception`，按异常类继续修。

### 6.59 2.36.4 微信小程序原始 ID 直接识别与拉起

- 用户从微信小程序「更多资料」复制账号原始 ID（`gh_...`）后，智能识别直接归为 `wxmp`，不再要求 `weixin://dl/business/` 或 `https://wxaurl.cn/`；支持 `gh_xxx@pages/index/index` 带页面路径。
- `MiniPrograms.rawWechatTarget` 统一解析原始 ID；`validationError` 对原始 ID 放行，`label` 显示 `微信小程序 · gh_...`，`TargetDetect.kindOf` 直接返回 `wxmp`。
- 启动优先走微信 Android SDK 的 provider：`content://com.tencent.mm.sdk.comm.provider/launchWXMiniprogram`，selectionArgs 为 `[调用方 appid, userName, path, miniprogramType=0, extData=""]`（projection 为 null）；provider 不可用 / 返回 null 再回退 `weixin://dl/jumpWxa/?appid=<调用方标识>&userName=gh_xxx@app&path=...&pathType=0`。目标由 `userName` 决定，不是先把原始 ID 查询成小程序 AppID，也不要求目标小程序后台声明明文 Scheme。
- `Actions.launchWxmp` 对原始 ID 在后台线程发起 provider 查询，避免唤醒微信进程阻塞无障碍服务主线程；provider 失败才回退按微信包名解析到 `WXCustomSchemeEntryActivity`（微信 manifest 里对外的 `weixin` scheme 导出入口），最后退回裸 scheme。`WXBizEntryActivity` 是 `exported=false` 的内部入口，不直接 start。
- 智能识别输入提示与教程加入原始 ID 示例；`#小程序://` 分享口令、小程序码图片仍明确不能直接当文本打开。
- 回归：`TargetDetect` 识别 `gh_...` / `gh_...@path`，`validationError` 放行和空路径报错，`wechatLaunchArgs` 与 `wechatJumpScheme` 生成 SDK provider / 回退地址，`label` 显示原始 ID；全量 153 项单测，0 失败。

### 6.58 2.36.3 桌面来源触发锁重新武装

- 2.36.1 运行日志显示规则 `com.android.launcher -> bitpit.launcher` 第一次 `Hit` 后，后续全部是 `Engine blocked: trigger-latched`。根因在 `ReplacementEngine`：来源锁只在“前台既不是来源也不是目标”时释放；桌面来源始终是“桌面 → 目标桌面 → 桌面”，锁永远不释放。
- `Session` 增加 `targetSeen`，`isTargetForeground` 在目标真正到前台时置位；`evaluate` 增加 `sourceIsHome`。普通来源应用仍保持整次访问锁，避免返回来源页后被反复拉走；桌面 / HOME 来源在目标已真正出现后回到桌面时清会话并重新判断。
- 目标从未出现时仍保持 `trigger-latched`，避免目标 Activity 打不开时 20ms 轮询反复拉起。
- `SwapService` 缓存 `queryIntentActivities(ACTION_MAIN, CATEGORY_HOME)` 的包名集合，判断来源是否为桌面，不硬编码 `com.android.launcher`。
- 新增“桌面来源目标出现后重新武装”和“目标未出现保持锁”两项回归；全量 153 项单测，0 失败。

### 6.57 2.36.2 悬浮导航点击错格与拖动偏移

- 2.36.1 的轻点坐标取错了半格：`fractionAt` 是格子边界坐标，格子中心在 `x.5`，对它 `roundToInt` 会让「标记」中心 `1.5` 变成 `2`，点标记跳到诊断；原来的 `tapKeepsLensCentered` 只覆盖了最后一格，没覆盖第二格中心。
- 拖动时 `dragFraction = fractionAt(x)`，镜片绘制中心却是 `f * 格宽 + 半格`，实际镜片中心比手指偏右半格；按下后再吸最近格，开始拖动会先跳一下。
- 现在 `cellAt(x) = floor(rawFraction)` 负责按下取格，`tapTarget` 记录按下格；`lensFractionAt(x) = rawFraction - 0.5` 让拖动镜片中心贴住手指；抬起时按最近格 `round` 吸附并切页。
- 拖动阈值改为系统 `ViewConfiguration.scaledTouchSlop`，轻微抖动仍按轻点处理。
- 新增 `tapEachCellSelectsThatCell`（三格中心 + 第一格右半区）、`dragLensFollowsFingerFromFirstCell`（按下与移动后的镜片中心）、`dragAcrossCellCentersSelectsDestination`（跨格拖动落点）；全量 151 项单测，0 失败。

### 6.56 2.36.1 悬浮导航镜片轻点居中

- 2.36.0 的 `DockView` 在 `ACTION_DOWN` 用 `fractionAt(e.x)` 的连续位置直接画镜片，点在「规则 / 标记」格子内部时镜片会偏到手指下方，且按下时额外 +6dp / +5dp 鼓起，偏移更明显；「诊断」在末端被钳制到 2，所以不容易看出来。
- 现在轻点先 `roundToInt` 吸附到最近一格，镜片保持在格子中心；横向移动超过 6dp 后 `navDragging = true`，才切换为连续跟手和轻微鼓起。
- 轻点抬起按吸附结果切页；拖动仍按连续位置取 floor 切页，原有滑动切换不丢。
- 新增 `tapKeepsLensCentered`：镜片在索引 2 时按住「诊断」格左侧，镜片中心不得移动；全量 148 项单测，0 失败。

### 6.55 2.36.0 智能球星芒重做

- 用户确认新版星芒后要求直接出正式包、跳过 runtime；本轮不改替换引擎，只替换两处球内星芒资产。
- 旧星芒在 43dp 左右的实际尺寸下尖端太细、内部硬白高光过多，容易读成黑色块；新轮廓改为短厚四尖：四尖缩短、腰部加厚、尖端小圆角，主体仍占画布约 86%。
- 浅色主题改为石墨缎面渐变，夜间改为银灰缎面渐变；去掉硬白高光、发光、描边和外投影。
- `DockView` 与 `MarkOverlay` 仍按 `r * 0.78` 绘制，星芒视觉高度约为球径的 67%；管理态继续用 `skin.accent` 整体染绿。
- 回归：全量 147 项单测，0 失败；正式包 `2.36.0` / versionCode `143`。

### 6.54 2.35.3 同包目标页误触发与规则未选标记

- 触发日志：2.35.2 运行日志中，QQ 规则首次保存后出现 `jump-no-marks`；重新保存并带上标记后，出现每 2 秒一次 `jump-marks-matched [空间动态]` / `[动态]`，同时交替 `target-lock` 与 `target-handoff`。来源和目标同为 `com.tencent.mobileqq`，目标页文字被当成来源页标记。
- 根因 1：规则本身没有显式 `markIds`，但来源应用已经有启用标记；旧逻辑把“规则未选标记”直接当成无标记直达，未使用来源应用标记。
- 根因 2：同包 Activity 目标在目标 Activity 类名未稳定上报时，2 秒交接结束后会话被清空；随后再次扫描同包目标页文字，命中目标页自己的“空间动态 / 动态”，形成重复拉起。
- 规则未选标记时：只要来源应用存在启用标记，自动使用该应用全部启用标记参与匹配；只有来源应用完全没有启用标记，才走 `jump-no-marks`。来源应用标记仍按当前包过滤，不使用其他应用的标记。
- 同包目标：`Session` 增加 `samePackageTarget` 与 `targetSeen`；目标没有真正观察到前台前保持 `same-package-handoff` 静默，不把同包页面当来源页重新扫描。
- 无会话时：只要当前 Activity 类名就是候选规则的目标 Activity（同包），直接返回 `already-target`，目标页自身带标记也不会再次触发。
- `watchOnce()` 的 `needClass` 扩展到“存在同包 Activity 目标”，不再只对活动来源 / 已有会话读 Activity 类名；否则会话清空后拿不到类名，仍会误判。
- 规则保存日志增加 `marks=N`，下一次日志可直接看出规则是否带标记。
- 活动诊断增强：日志上限提升到 4096；`A11y` 窗口事件记录 `eventPkg` / `cls` / `fg`；`Watch diag` 每 1.5 秒输出前台包、Activity 类名、无障碍类名、顶层 Activity 探针、引擎会话和决策；`Usage ev` 每 3 秒输出最近 180 秒 UsageStats 活动事件；`Windows` 每 2 秒输出窗口类型、层级、焦点、根节点、标题和边界。
- 新增 `ActivityProbe`：异步经 Shizuku / Root 执行 `dumpsys activity activities`，解析 `topResumedActivity` / `mResumedActivity`，按包缓存 8 秒；不阻塞 20ms 轮询。
- 回归：新增 `ActivityProbeTest` 解析 topResumedActivity、mResumedActivity 和无记录三种情况；全量 144 项单测，0 失败。

### 6.53 2.35.2 规则标记选择不闪与引擎严格扫描

- 规则编辑卡点选标记时不再调用 `removeAllViews()` 重建整条 chip；只原地重绘被点选 chip 的底色和文字颜色，`HorizontalScrollView` 与外层卡片 `ScrollView` 都不重新布局，因此不闪、不丢横向与纵向阅读进度。
- 切换来源应用或普通值刷新仍走完整 `renderMarks()` 重建；新来源的标记列表从开头显示，不保留另一组标记的位置。
- 自动替换的页面扫描只认当前 focused / 最上层应用窗口；焦点在别的应用时 `sourceWindowRoot()` 返回 null，这一拍不跳。
- 删除“读不到来源窗口就回退 `rootInActiveWindow`”的兜底，页面文字只来自来源包自己的窗口；不可见节点（`isVisibleToUser=false`）及其子树不再收集，离屏 `ViewPager` / 列表页不算命中。
- `MarkMatch.wanted / firstHit / allows` 增加来源包参数；标记必须属于当前来源应用才可能命中，规则保存时也会丢弃不属于来源包的 `markIds`。
- 命中标记的跳转日志改为 `Watch jump jump-marks-matched [标记文字] ...`，后续日志可直接看出误命中词。
- 回归：`ruleMarkStripScrollsHorizontally` 增加 `assertSame`，点选后标记条必须还是同一个 `HorizontalScrollView` 且 `scrollX` 不变；新增 `markFromDifferentPackageNeverMatches`；全量 138 项单测，0 失败。
- runtime 已在真机确认点选不闪、横向进度保持、误跳改善；正式版无 adb 自动化安装验收。

### 6.52 2.35.1 高级权限检测结果自动刷新

- 根因：`RootCheck.granted()` 第一次只启动异步 `su` 探测并立即返回 `false`；探测完成后只写内部 `state`，不通知界面。启动 / `onResume` 的 `refreshState()` 都在探测完成前跑完，高级权限里的 Root 行会长期停在「未授权」；`forcedUpdate()` 本身也是异步，`requestSu()` 后立即刷新仍可能读到旧值。
- 修复：`RootCheck` 增加观察者回调；异步探测或强制探测完成后统一发布结果，状态变化时通知 `HomeActivity`，由界面线程调用 `refreshState("root probe result")`。诊断页重画时保留 `advancedPermsOpen`，展开状态不会收回。
- `RootCheck.forcedUpdate()` 改为同步执行探测并返回结果；`requestSu()` 在后台 `su` 结束后再刷新，授权回来即可看到「已授权」。
- 进入诊断页、`onResume`、诊断页重新获得窗口焦点时触发 `RootCheck.refreshAsync()`；Root 在外部授权后返回应用会自动重查。Shizuku 继续用实时 `pingBinder / checkSelfPermission` 和现有 binder / 权限回调，并在上述时机重查，避免服务后启动时状态滞留。
- 回归：新增 `RootCheckTest` 覆盖“状态从 false 变 true 时通知观察者并立即读回 true”，`advancedRootProbeRefreshKeepsCardOpen` 覆盖 Root 探测结果回刷后高级权限仍展开且 Root 行变为「已授权」。全量 137 项单测，0 失败；无 adb 真机，Root 授权弹窗回来与 Shizuku 服务后启动仍待设备验收。

### 6.51 2.35.0 来源级全部替换与设置长条统一

- 规则编辑卡的可见标签从「替换为」改为「替换」，只去掉“为”字；「来源」保持不变。
- 替换引擎从“按顺序取第一条满足条件的规则”改为“来源级总判断”：来源应用 / 活动在前台后，先取该来源下全部启用规则。
- 来源下没有任何标记：不读页面文字，直接放行全部目标。
- 来源下只要存在标记：当前页必须命中任意一个启用标记，命中后该来源下所有目标一起执行；一个都没命中，整组不跳。
- 放行后不再只执行第一条，而是按规则顺序拉起所有可用目标；无标记规则和有标记规则在同一组里统一执行，来源级已放行后不再按单条标记二次过滤。
- 保留目标页锁和 2 秒交接窗口：整组目标启动后，目标页在前台不重跑；目标启动慢时来源页不立即重复拉起。目标类名未上报时同包先锁，避免同页循环。
- 旧的小程序 / 链接来源仍走原事件路径，仍要求标记；本次来源级逻辑只作用于应用 / 活动来源。
- 设置卡所有长条由 `settingsRowParams()` 统一为整行宽度、固定 52dp 高；隐藏最近任务、主题、清除缓存 / Cookie 与无绿点的版本行完全同尺寸。
- 回归：`ReplacementEngineTest` 重写为来源级逻辑，覆盖无标记全放行、有标记命中全放行、标记未命中整组不跳、多规则全目标、目标锁、2 秒交接、无包目标防重复等；新增 `settingsRowsShareVersionRowSize` 断言五条设置长条同宽同高；全量 135 项，0 失败。无 adb 真机，全部目标连续拉起与设置长条实机手感仍待设备验收。

### 6.50 2.34.0 独立替换引擎与目标后循环豁免

- 新增 `ReplacementEngine.kt`：纯 Kotlin 状态机，不依赖 Android API，单独承载 `候选规则 / 无标记直达 / 同应用目标锁定 / 目标后首次豁免 / 标记消失重新武装 / 跨应用兼容`。`SwapService.watchOnce()` 改为只读前台、读 Activity 类名、扫页面文字，然后交给引擎决策；`launchRule` 成功后调用 `engine.onLaunch` 建立会话。
- 来源仍由规则配置决定：当前新建只开放应用来源，旧活动来源继续读取与执行；同一来源可有多条规则、多个目标，按顺序取第一条满足条件的规则。
- 无标记规则恢复自动直达：应用 / 活动来源的 `markIds` 为空时，来源前台直接跳，不再经过 `MarkMatch.allows`；带标记规则仍是扫到启用标记才跳，没扫到绝不跳。
- 同应用活动目标：目标 Activity 前台锁定；启动后 2 秒交接窗口；离开目标到来源应用内任意其他 Activity 后，第一次命中标记只豁免一次；标记持续存在继续豁免；标记连续消失 800ms 后豁免结束；之后再次命中标记才跳，成功后建立新一轮会话循环。经过桌面 / 其他应用不清会话。
- 目标类名未上报时 `activity-unknown` 暂不跳，宁可等待也不盲跳；`pendingLaunchKey`、`SwitchGate`、前台包最终校验继续保留。
- 删除旧 `LaunchGuard` 与旧 `MarkWatch` 主路径，避免两套状态机并存；事件路径只保留旧的小程序 / 链接来源。`ReplacementEngine.INTERVAL_MS = 20` 作为常驻 watcher 节拍。
- 回归：新增 `ReplacementEngineTest`，覆盖无标记直达、多规则顺序、同应用目标锁定、交接窗口、任意来源 Activity 首次豁免、标记消失 800ms 重新武装、短暂空帧不结束豁免、离开其他应用后回来源仍豁免、无标记目标后继续跳、目标类名缺失不盲跳、跨应用兼容、重置状态等；移除旧 `LaunchGuard` / `MarkWatch` 断言后全量 136 项，0 失败。无 adb 真机，QQ / Qzone 返回、标记消失节奏与覆盖安装仍待设备验收。

### 6.49 2.33.3 同应用返回一次性豁免与标记消失重新武装

- `LaunchGuard` 在 `exemptFirstReturn / sourceReturned / exemptSourceClass` 之上增加 `leftSource / markMissSince / exemptedPages`：每个来源页只在第一次拉起时获得一次返回豁免；`exemptedPages` 在 `onLaunch` 时即消耗名额，门闩被新启动替换也不会让同一来源页重复获得豁免。
- 首次豁免用掉后，`SwapService.watchOnce()` 把当前页是否仍命中标记交给 `LaunchGuard.observeSourceContent()`；标记持续消失 `MARK_MISS_REARM_MS = 800ms` 就解除门闩，标记再出现时重新识别并允许跳转。同一个 Activity 内切 QQ 页签、标记消失再出现，不再需要等 Activity 类名变化。
- 目标 Activity 类名未上报时，`leftSource` 在离开来源包（目标包或第三个包）时置真；第一次回来源页仍可消耗豁免，没有豁免资格时直接解除，不再等 2 秒兜底。
- 第二次及后续从目标页回来源页不再豁免；跨应用目标不做首次返回豁免，目标类名未上报时仍保留 2 秒交接窗口、同一来源页 30 秒兜底，没有 Activity 类名不盲跳。
- 回归：新增一次性豁免、门闩被新启动替换不重复豁免、目标类名未上报先经过其他应用仍豁免、标记持续消失 800ms 重新武装、标记一直在不解除等断言；全量 137 项测试，0 失败。无 adb 真机，QQ / Qzone 同 Activity 页签切换与标记消失节奏仍待设备验收。

### 6.48 2.33.2 同应用首次返回豁免与设置长条去开关

- `LaunchGuard` 增加 `exemptFirstReturn / sourceReturned / exemptSourceClass`：同应用目标 Activity 真正到前台后，第一次回到来源 Activity 只消耗一次豁免，仍保持门闩；用户再切到其他应用或同应用其他页面才解除，下一次回来源页恢复触发。目标页仍未前台、目标类名未上报、无 Activity 类名时继续沿用原兜底 / 不盲跳规则；跨应用目标不做首次返回豁免。
- `observeForegroundPackage` 不再在“同应用目标已出现、首次回来源页豁免未用掉”时被中间路过的其他包清掉；只有豁免用掉后才按第三包解除。
- 设置卡隐藏最近任务长条移除右侧独立 `Toggle`，右侧只保留「已开启 / 未开启」；整条点击和长按均可切换，状态点、右侧文字、`contentDescription` 同步更新，行高和左右内边距维持 70dp / 18-15-16-15。
- 回归：新增首次返回豁免、跨其他应用后首次回来源仍豁免、同应用其他页在豁免前后差异、应用来源同包首次返回、设置长条无 `Toggle` 且点击 / 长按切换等断言；全量 132 项测试，0 失败。无 adb 真机，QQ / Qzone 返回行为与长按实机手感仍待验收。

### 6.45 2.32.0 Activity 三级启动与保存校验对齐

- 新增 `PrivilegeLaunch`：Activity 目标按普通 `startActivity` → Shizuku shell `am start` → Root `su -c am start` 逐级降级；普通成功不触发特权，普通失败才降级。
- Shizuku 通过反射调用 `Shizuku.newProcess`（私有静态，已有 `-keep class rikka.shizuku.**`）；root 继续走现成的 `RootCheck.granted` + `su -c`。
- `Actions.canResolve("activity")` 改为 `canLaunchActivity`：普通可解析、Shizuku / Root 可用、或目标包存在但类未出现在当前包 manifest（动态内部页）时允许保存；包不存在 / 组件名非法 / 既不能普通启动又没有特权时才拒绝。
- 修复 QQ 规则“选得上、存不下”：`QzoneFriendFeedProActivity` 这类目标不再因为 `getActivityInfo()` 抛异常 / `exported=false` 被保存时的 toast 直接拦下。
- 新增 `TargetRules`：允许来源应用 → 同包不同 Activity；仍拦整个应用 → 同一个应用、活动 → 同一个活动；`watchOnce`、`handleWindowState`、`handleContentChange`、`launchRule` 四处统一使用。
- 手动「触发」也走同一条三级链；保存校验与运行时启动链使用同一判断，不再 UI 选得上、保存时另一套标准。
- 新增 `TargetRules` 5 项测试与动态内部 Activity 保存断言；全量 118 项测试，0 失败。无 adb 真机，Shizuku `newProcess` 反射与 QQ 空间页实机启动仍待设备验收。

### 6.44 2.31.1 前台常驻标记识别

- 新增 `MarkWatch` 纯决策层：`candidates` 只收启用的应用 / 活动来源且带标记的规则；`decide` 用同一份页面文字命中启用标记，活动来源额外校验 Activity。
- `SwapService` 新增独立 `HandlerThread`，来源应用在前台期间每 20ms 一拍：严格取前台包、每拍只扫一次页面文字、匹配所有候选规则、命中立即 `launchRule`；不再用 250ms 看门狗和 600/800ms 重试。
- 应用 / 活动来源从无障碍事件路径移出，事件路径只保留旧的小程序 / 链接来源，避免双引擎；`LaunchGuard` / `SwitchGate` 加同步，watcher 与事件路径不会重复拉起。
- 标记保存后 `invalidateMarkCache` 立即让 500ms 标记缓存失效；规则缓存仍为 3 秒。
- 新增 `continuousMarkWatchMatchesOnlyForegroundSourceAndFreshText`、`continuousMarkWatchKeepsActivityGate`；全量 113 项测试，0 失败。
- README 增加“前台常驻识别（固定实现）”，明确 20ms 是节奏、不是 0ms 忙等。

### 6.43 2.31.0 固定标记门闩、活动完整类名与标记条横滑

- 自动替换删除“无标记直接拉起”分支：`launchRule` 最终无条件调用 `screenContains`，没有标记 / 标记未命中一律不跳；窗口事件层在 `markIds` 为空时直接 Skip；看门狗索引只收有标记的规则。
- `MarkMatch.allows` 成为纯函数门闩：未选标记、标记缺失、标记禁用、页面文字未命中都返回 false；只有启用且命中才 true。新增 `automaticRuleNeverLaunchesWithoutSelectedAndMatchedMark`。
- 选择活动的 `manualClass` 允许完整类名使用当前包之外的命名空间（如 QQ 的 `com.qzone...`），仍拒绝纯包名 / 空白 / 非法类名；新增完整类名新增活动测试。
- 规则编辑器的标记条给 `HorizontalScrollView` 设 `-1` 宽和 `isFillViewport=true`，修复内容宽度收缩导致左右滑不动；新增 `ruleMarkStripScrollsHorizontally`。
- README 增加固定规则和逐项功能定义；全量 111 项测试，0 失败。

### 6.42 2.30.6 标记子条右侧改为「标记」

- 标记页展开后的子条右侧动作从「编辑」改为「标记」；点击仍调用 `openMarkEditor(pkg,label)`，打开预选好应用的标记卡。
- 条身点击收起整组、长按启停、管理态「选择 / 已选」均不变；不恢复卡内「已有标记」列表。
- 回归：`markGroupsExpanded` 增加展开后不出现「编辑」的断言；全量 108 项测试，0 失败。

### 6.41 2.30.5 更新卡去掉私有云字样

- 更新卡副标题从「123 云盘 · 正式包」改为不显示副标题；下载前状态从「正在连接 123 云盘…」改为「正在准备下载…」。
- `Update.kt` 中所有可能显示给用户的异常文案去掉云盘、分享目录、目录层级等私有云字样；改为“没有找到可用的更新”“更新服务 HTTP …”等中性提示。
- 更新源地址、校验流程和下载逻辑不变，只清理 UI 与结果文案。
- 回归：`updateCard` 增加无「云盘 / 私有云 / 123」断言；全量 108 项测试，0 失败。

### 6.40 2.30.4 标记卡标题固定为「标记」

- 标记卡标题不再使用 `if (pkg.isEmpty()) "新建标记" else "标记"`，统一为 `cardHeader("标记")`；未选应用时也只显示「标记」。
- 创建入口仍是应用行 + 底部「标记」；卡内不恢复「已有标记」列表。
- 回归：`markEditor` 增加“没有新建标记”断言，`floatingMarkFooter` 改为按 `AccentButton` 找底部按钮；全量 108 项测试，0 失败。

### 6.39 2.30.3 统一状态刷新与权限回查

- 新增 `PermissionState` 快照（无障碍 / 后台运行 / 使用情况访问 / Root / Shizuku）和唯一入口 `refreshState(reason, force)`：重新读 `Store.rules` / `Store.marks`，重新询问五项权限；规则 / 标记数据或权限任一发生变化就重画当前页。
- `onResume` 统一调用刷新；550ms 后再补问一次，接住无障碍服务比 Activity 晚连上的情况；状态没变时只写 `Refresh skipped` 日志，不做无意义重画。
- 规则保存后 `closeAll()` 再 `refreshState("rule saved", force = true)`；标记取字返回、系统设置页返回、Root 探测、Shizuku binder / 授权回调全部复用同一入口。
- 只有 `cards.isEmpty()` 且数据真的变化时才替换 `rules` / `marks` 列表；编辑器打开时保留正在编辑的对象，避免长按启停写到旧列表。
- 新增 `resumeRefreshesRuleList` / `resumeRefreshesMarkList`；全量 108 项测试，0 失败。无 adb 真机，系统设置页返回的权限状态仍需 HyperOS 实机复核。
- 新建规则卡标题从「新建规则」改为「规则」，底部主按钮从「创建规则」改为「规则」；编辑卡保持「编辑规则 / 保存」。
- 标记卡删除「已有标记」列表、空态文案、长按启停和删除入口；已有标记只保留在标记页组条内，新建卡只剩应用行和底部「标记」。

### 6.36 2.29.0 选择活动与智能识别改版，识别不再兜底链接

- 「选择活动」只保留标题、搜索框和关闭按钮：删除标题下“默认启动页 = 整个应用；其他项 = 精确页面”的描述，删除“使用情况访问”权限提醒；权限引导后续统一做，不在本卡重复出现。
- 活动搜索无匹配时，底部出现「新增活动」：把输入当作当前来源应用的活动类名。支持 `Activity_xxx`、`.ui.Main`、`包名/.Main`、`包名/完整类名`；拒绝纯包名、其他包完整类名、带空格输入，避免生成必然打不开的组件。点击直接回填 `包名/完整类名`，保存前仍由 `Actions.canResolve` 复核。
- 「智能解析」统一更名「智能识别」；删除标题下“粘贴后自动归类；四条路径…”的描述，删除顶部「一键粘贴 / 一键识别」按钮。输入框内右下角放「粘贴」按钮，点击读取剪贴板；文本变化即刷新下方「自动归类」，空输入显示“等待粘贴”，无法归类显示“无法识别”。
- 识别顺序固定为：微信 / 支付宝小程序 → `intent:` → Shell 命令 → 显式活动组件 → 裸 action → 全小写三段以上包名（整个应用）→ 完整活动类名 → 单独活动类名（`MainActivity`、`Activity_xxx`、`LauncherUI`、`Home` 等）→ 带 scheme / 域名链接 → 无法识别。任意文本不再默认回退为链接。
- 活动值保存前补齐为 `包名/完整类名`：显式组件直接规范化；完整类名优先挂来源包、其次按已安装包最长前缀匹配；单独活动名优先挂来源包，否则只接受全机唯一同名活动；缺包名时提示用户写全，不猜。
- 回归：新增 / 更新活动选择器、智能识别自动归类、未知文本不识别、活动类名补齐等断言；全量 100 项测试。无 adb 真机，新增活动在真实 HyperOS 上的可启动性仍以保存时的 `canResolve` 为准。

### 6.35 2.28.0 选择应用卡去掉分类，固定显示包名

- 选择应用卡顶部只保留「选择应用」标题和关闭按钮，删除标题下的“搜索 · 全部 / 第三方 / 系统”描述。
- 删除“全部 / 第三方 / 系统”筛选条和对应 `filter` 状态；应用列表不再按系统 / 第三方分类，规则来源、替换为和新建标记共用这张卡。
- 每一行固定显示两行：应用名在上，包名在下（`skin.soft` 11sp、单行截断），不随着搜索状态才出现。
- 搜索框继续使用「搜索应用名或包名」，过滤条件改为应用名 `label` 或包名 `pkg` 任一命中，忽略大小写。
- 回归：新增 `appPickerShowsPackageAndDropsSystemFilters`、`appPickerSearchesByLabelAndPackage`；全量 99 项测试。

### 6.34 2.27.4 图标再缩到 3/4

- 按用户“在当前缩小范围上再缩、理解为 3/4”的要求，把自适应前景从 `280/432` 缩到 `210/432`，展示稿主体从 `860/1024` 缩到 `645/1024`。
- 图标构图、后层薄叠卡、前卡双向箭头和四角星均不变；只改整体尺寸，不重新设计。
- 2.27.3 的统一快速引擎、250ms 看门狗、20ms 事件延迟和“不拦桌面→桌面”全部保留。
- 回归：97 项单测沿用；无 adb 真机，图标遮罩和 HyperOS 缓存仍待实测。

### 6.33 2.27.3 统一快速引擎与图标缩小

- 删除 `HomeTargets` / `HomeTargetsTest` 以及保存、手动触发、自动执行三处的“桌面→桌面”拦截；规则恢复为用户写的字面语义：系统桌面出现就拉起 Niagara，不再弹“换默认桌面请到系统设置”。
- 所有应用 / 活动来源规则共用同一份 3 秒规则缓存和 `前台包 -> 规则` 索引；系统桌面、普通应用、目标为第三方桌面都走同一套逻辑，没有针对 `com.android.launcher` 或 `bitpit.launcher` 的硬编码。
- 无障碍事件 `TYPE_WINDOW_STATE_CHANGED` / `TYPE_WINDOWS_CHANGED` 仍先到先拉起；新增 250ms 前台看门狗，只在屏幕亮着、规则非空、非取标记会话时运行，补 ROM 丢事件 / 事件延迟。
- `notificationTimeout` 从 80ms 降到 20ms；`SwitchGate` 同规则去重从 1s 缩到 250ms；规则保存后 `Store.saveRules` 立即让引擎缓存失效，新规则下一拍生效。
- 看门狗只用无标记的应用 / 活动来源规则做 O(1) 初筛；带标记、链接、小程序、Intent、命令仍由无障碍事件精确判断，避免把页面文字扫描放到 250ms 循环里。
- 图标按用户确认的“后层只露窄边、前卡很大”重画，并把整体从 2.27.2 的预览缩小一圈：后层约 `780×700` + 右上 `500×500`，前卡约 `720×760`，自适应前景从 `300/432` 缩到 `280/432`。
- 新增 `icon-redraw/build_icon_2.27.3.py`；浅色 / 夜间、squircle / 圆形预览和 `artwork/` 展示稿同步更新。
- 回归：97 项单测（删掉 3 项 HOME 特判测试，保留其余全部）；无 adb 真机，强制桌面、图标遮罩、HyperOS 缓存仍待实测。

### 6.32 2.27.2 图标叠层重做

- 2.27.1 把前卡放大到 `800/1024`、前景主体放大到 `416/432`，后层薄荷卡几乎被前卡盖住，且落在 adaptive 遮罩裁剪区外，桌面最终只显示一块绿色方块。
- 2.27.2 改为后层大卡 `720/1024`、右上第二块 `340×360`、前层绿色卡 `480/1024`，前卡与后卡右下角对齐；前卡宽度约为后卡的 2/3，叠层重新可见。
- 自适应前景主体缩到 `300/432`，四周留 66px 安全边；浅色背景改为纯白 `#FFFFFF`，夜间背景 `#070A09`。
- 前卡改为参考图更接近的平色 `#2DB963 → #20A552`，后层薄荷 `#66DDAA` / `#84E8C6`；保留双向替换箭头和四角星，不复制 `E`。
- 2.27.1 新日志已出现 `A11y state/windows`、`Hit`、`Manual launch ok`；问题转为 `com.android.launcher -> bitpit.launcher` 两边都是 HOME，目标桌面起来后系统回到默认桌面，来源又回前台，形成每 1–2 秒一次的循环。
- 新增 `HomeTargets` / `HomeTargetsTest`：保存、手动触发、自动执行三处拦截“桌面 → 桌面”；自动执行写 `Skip launcher loop` 并 3 秒限流；保存 Toast 提示去系统设置切换默认桌面。
- 新增 `artwork/icon-compare-2.27.2.png` 参考图并排对比；100 项单测；无 adb 真机，桌面遮罩和图标缓存仍待实测。

### 6.31 2.27.1 小米无障碍事件与图标比例修正

- 用户 2.27.0 小米日志只有 `Engine started`、`Rule saved`、`Manual trigger`、`Mark submitted`，没有任何 `Hit`、`Skip` 或 `Launch failed`，说明自动替换链路没有进入规则判断。
- 根因一：服务只订阅 `TYPE_WINDOW_STATE_CHANGED` / `TYPE_WINDOW_CONTENT_CHANGED` / `TYPE_VIEW_TEXT_CHANGED`；HyperOS / Android 17 的桌面和最近任务切换经常以 `TYPE_WINDOWS_CHANGED` 到达，旧代码在入口直接丢弃。XML 和 `onServiceConnected` 都补上 `TYPE_WINDOWS_CHANGED`。
- 根因二：`foregroundPackage()` 只信 `rootInActiveWindow`，其次只认 `windows.firstOrNull { it.isActive }`；Xiaomi 有些页面会返回 null，旧逻辑把 null 当成“来源不在前台”，于是所有事件被静默丢弃。现在依次尝试 active root、focused/active window、UsageAccess 最近 10 秒前台包和上一次已知前台；未知时不再直接判死。
- `TYPE_WINDOWS_CHANGED` 没有可靠的 `event.packageName` 时，改用当前前台包；`TYPE_WINDOW_STATE_CHANGED` 仍优先用事件包名，并用前台包做硬门闩。
- 新增 `A11y state/windows` 诊断日志（1.5 秒限流）、启动时 `usage=` 状态、手动触发的 `Manual launch ok/failed`，下次日志能直接看出是没收到事件、前台包不符，还是目标启动失败。
- 图标比例修正：旧版前景主体只有 300/432，绿色卡 500/1024，导致桌面图标像一块缩在黑色底板里的小贴纸；现改为绿色卡 800/1024、前景主体 416/432，后层卡只留 5% 左右的边，接近参考图的满幅视觉重量。
- 图标仍保留双向替换箭头，不复制 `E`；浅色 / 夜间两套资源和背景色不变。
- 回归：97 项单测；无 adb 真机，桌面遮罩和夜间切换仍未实测。

### 6.30 2.27.0 扁平轻玻璃图标与夜间自适应

- 用户提供另一项目的 `E` 叠卡图标作为风格参考，明确“不是照抄”；新图标只提炼扁平、半透明叠层、薄荷绿、细横纹和四角星语言，不使用 `E` 字符或原图的固定摆位。
- 主体改为两块错位的半透明应用卡 + 前景饱和绿色圆角卡；前景中央是白色双向替换箭头，右上角四角星，直白表达“替换应用”。
- 图标拆成透明 Alpha 前景与独立背景：浅色背景 `#F8F9F5`，夜间背景 `#050607`；浅色前景 `drawable-xxxhdpi/ic_launcher_mark.webp`，夜间前景 `drawable-night-xxxhdpi/ic_launcher_mark.webp`。Android adaptive icon 会自动按 `night` 资源选择，不需要运行时切图。
- 新增 `artwork/app-icon-1024.png`（浅色展示稿）、`artwork/app-icon-night-1024.png`（夜间展示稿）、`artwork/app-icon-foreground-1024.png`（透明前景）和圆形 adaptive 预览；`artwork/` 仅作源素材，不进 APK。
- 回归：图标资源只改资源层，不改 Kotlin；沿用 2.26.1 的 97 项测试。无 adb，真实桌面遮罩、图标缓存刷新和夜间切换未做真机验收。

### 6.29 2.26.1 来源前台硬门闩与一次前台会话只拉起一次

- 用户 2.26.0 日志里同一条规则在 10 秒内连续 `Hit` 5 次，来源包退到后台后仍继续产生 `Skip (marks mismatch)`；原因是 `handleWindowState` / `handleContentChange` 只信了事件里的 `packageName`，没有先确认来源包真的处于 active 窗口，且 `isForegroundPackage` 把任意 interactive window 都当成前台。
- 现顺序固定为：`foregroundPackage()` 先取 `rootInActiveWindow` 的包；拿不到时只认 `windows.firstOrNull { it.isActive }` 的 active window，不再遍历所有窗口 → 来源包必须等于当前 active 包 → 活动来源同时用事件类名与 UsageAccess 当前 Activity 匹配 → 有 `markIds` 才进入标记检测 → 页面文字命中标记（`MarkMatch.contains` 任一命中）后才拉起目标。
- 新增 `LaunchGuard`：成功拉起后记录 `sourcePkg + pageKey`，同一前台页面不再重复拉起；只有观察到另一个包成为 active 前台时才解除。应用来源按包去重，活动来源按 `包名/Activity` 去重，允许同一应用不同活动页分别触发。目标未起来时不会每秒重复拉起，也不会在目标前台时继续拿来源树误判。
- 标记重扫改为 `pendingMarkAttempts` map：同页多条带标记规则各自保留自己的 600ms → 800ms ×2 重试，不再互相覆盖；重扫、最终拉起前都复核来源前台。
- `Hit` 日志改为 `Actions.launch` 返回成功后才写，避免日志显示命中但实际没有起来；`Actions.start` 仍只代表 `startActivity` 被系统接受，不代表目标一定到前台。
- 回归：`EngineTest` 新增 `launchGuardBlocksSamePageUntilAnotherPackageComesForeground`、`launchGuardAllowsDifferentActivityPages`、`launchGuardClearReleasesEverything`；原有 94 项保留，全量 97 项，0 失败。

### 6.28 2.26.0 组条分裂、左侧状态点与单左滑编辑

> 2.30.0 取消滑动编辑；2.30.1 把条身点击恢复为收起；2.30.2 又把规则子条改成右侧「触发」、左滑编辑。以下为 2.26.0 历史记录。

- 规则 / 标记组条收起态删掉组内条数、包名和启用计数副标题，只保留左侧状态点、应用名和「展开」；标题右侧数量由页面 meta 统一承担。
- 点击组条后组头高度收为 0、状态点随组头一起消失，子项按数量向下裂成独立 24dp 玻璃卡；展开后不再保留任何单独的大组状态点。子卡首行状态点放在最左侧，与收起态大组状态点同一竖线，图标、标题整体顺延。
- 规则子卡显示来源应用名 / 具体活动页 + 「→ 目标标签」；标记子卡显示应用图标 + 标记文字，不再写「已启用 / 已禁用」。规则右侧的「触发」保留原有手动执行能力，但卡片本体点击不触发。
- 子卡点击只收起整组；长按只切换该条；左滑进入原规则 / 标记编辑卡；右滑没有任何动作，不删除，也不触发点击。
- 收起态组条长按仍是整组启停，混合状态先全部启用；展开后不再保留大组条，因此整组启停从收起态完成。
- 管理态强制收起子卡，组条点击仍是整组多选；删除只保留在管理态，不存在任何滑动手势删除入口。
- 回归：新增 `childTapCollapsesSplitGroup`、`leftSwipeChildOpensRuleEditor`、`rightSwipeChildHasNoDeleteOrAction`；原 `markGroupsExpanded` / `ruleGroupsExpanded` / `markChildLongPressOnlyOne` / `markGroupLongPressDisablesAll` / `ruleGroupLongPressDisablesAll` 全保留；全量 94 项测试。

### 6.26 2.24.1 撤销 HOME 过度过滤，转跳只看来源与标记

- 2.24.0 的目标过滤把“所有声明 `CATEGORY_HOME` 的应用”都当成桌面：Niagara / NIA 这类第三方 Launcher 被从目标列表隐藏，`loadApps` 还把 HOME 应用一律标成系统应用，第三方筛选里看不到。这是过宽规避。
- 2.24.1 目标应用选择器不再按系统 / 第三方 / 桌面 / Launcher 过滤，只保留项目自身的包不进入应用列表；HOME 应用按真实 `ApplicationInfo.FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP` 分组，第三方 Launcher 归第三方。
- 目标活动选择器取消 `blockedHomeActs`：桌面 Activity、Launcher 首页不再按类型屏蔽；仍保留 `exported` 技术校验，避免保存一个必然 `SecurityException` 的组件。
- `Actions` 删除 `isUnsafeTarget` 以及 app / activity / intent 的目标类型拦截；`app` 目标改用 `LaunchTargets.forPackage`，只有 HOME 入口、没有普通 LAUNCHER 的 Launcher 也能启动。
- `SwitchGate` 从“桌面 re-arm / 目标前台 / 回弹 2 秒 / 未知目标 15 秒”简化为**同规则 1 秒去重**；不再维护来源包、目标包、targetSeen 和 home 状态。窗口事件的 700ms `lastWindowKey` 去重删除，避免快速回到源应用时被旧 key 吃掉。
- 转跳判定保持：来源应用在前台，规则来源命中；带 `markIds` 的规则必须页面文字命中标记才拉起，标记不命中就跳过并延迟重扫。不再靠“应用类型 / 桌面 / 自己 / 未导出”等额外规避来决定是否转跳。
- 回归：`EngineTest` 改为 1 秒同规则去重、过了去重允许再次拉起、`clear()` 释放；`intentMustResolveToActivity` 不再断言自己的包不能作为目标，只保留不存在组件的拦截。全量 85 项测试。

### 6.25 2.24.0 转跳状态机、目标安全校验与标记浮窗重做

- 转跳状态机：新增 `SwitchGate`，以 `ruleKey / sourcePkg / targetPkg / targetSeen` 记录一次拉起，不再把活动的 `sourceValue`（`包名/活动类名`）当成包名去和前台事件比。桌面 / 最近任务事件立即 re-arm；目标包到前台后压住同一规则，目标回源 2 秒内视为回弹，超过 2 秒允许真实返回；源侧 3 秒、目标未知 15 秒释放，不再死等固定 15 秒。
- 事件来源：`SwapService` 同时接收 `TYPE_WINDOW_STATE_CHANGED`、`TYPE_WINDOW_CONTENT_CHANGED`、`TYPE_VIEW_TEXT_CHANGED`；窗口事件跑完整规则，内容 / 文字事件只用于带标记的规则，避免进度条重绘触发普通规则。
- 标记识别：窗口事件首次读不到标记时 600ms 后重扫，仍未命中再等 800ms，最多 3 次；重扫前确认前台仍是该包，并重新取 UsageAccess 的活动类名。页面文字优先读当前包的 `rootInActiveWindow`，被输入法 / 弹窗占住时遍历 `windows` 找该包根，再补 `event.text / contentDescription`；深度 50、上限 20000 字符，节点读取全部 `runCatching`。
- 标记匹配：新增纯对象 `MarkMatch`，过滤禁用 / 空标记，大小写不敏感；`screenContains` 统一走它。
- 目标安全：新增 `Actions.targetPackage` / `LaunchTargets.homePackages / homeActivities`。目标侧拒绝自有包、桌面包、桌面 Activity、未导出 Activity；保存校验和实际启动都拦。目标应用 / 活动选择器过滤这些页面，来源侧仍可观察全部活动。
- 标记悬浮球：`MarkBallView` 改为用户图同款白色圆形智能按钮 + 黑色四芒星，去掉青绿色轨道和绿星；长按拖动，松手按水平中线吸附到左 / 右边缘，边距 14dp，纵向保持 24dp 安全区。
- 取标记面板：每次点球都重新 `scanWords()` 并清空 `picked`，不再用旧列表兜底；按 `AccessibilityNodeInfo.isScrollable` / 常见滚动容器类名分组，固定项置顶为绿色 chip（不在列表内滚动），可滑动项在下方列表用灰阶区分，两者都能选；面板打开时不再跑替换规则。
- 回归：新增 `EngineTest` 覆盖桌面快速 re-arm、目标回弹、目标离开到第三方、目标始终不出现、未知目标长冷却、标记过滤 / 大小写、目标包名解析；`targetPackageParsesActivitiesAndLinks` 退出纯 JVM `EngineTest`，放到 Robolectric `States`，避免 `Intent` stub 造成假失败。全量 87 项测试。

### 6.24 2.23.0 液态玻璃统一优化与来源 / 目标活动页

- 液态玻璃：`Blur.kt` 删除给 RGB 各 +18 的提亮，背景保留原始亮度；`LiquidGlass` 折射采样由向卡片外推改为向中心折，折射 11dp → 5.5dp，色散 0.8dp → 0.35dp。
- `GlassPanel` 白天底色 88% → 77%，夜间 75% → 74%；内层玻璃 tint 不再强制抬到 47% 黑，最低兜 12%；底边渐变从 `#F3F5F8` 提到 `#F7F8FA`；Android P+ 关闭 ambient 阴影，只留淡向下 spot shadow。
- 背景裁片改用 `content` 自己的尺寸和 `getLocationOnScreen` 原点，不再按 `displayMetrics` 错位。
- 规则来源与替换为共用“选应用 → 选整个应用 / 活动页面”链路；活动列表不再按 `exported` 过滤；默认入口即使没有 `ActivityInfo` 也保留。
- 旧活动来源 / 目标编辑时保留具体页面；目标不可直接打开时保存校验拦截。
- 回归：新增 `ruleEditorPreservesActivityPages`；`activityPickerDefaultFirst` 断言未导出 `FeedbackActivity`；全量 78 项测试。

### 6.23 2.22.0 高级权限长条统一与浏览器管理

- 高级权限收起态改成 70dp，与普通权限长条同高、同内边距、同标题字号；没有恢复左侧状态点，用透明占位对齐标题。
- 诊断页智能卡改名为「设置」；新增「浏览器」区，包含「清除应用缓存」和「清除 Cookie」。
- 清理缓存走 `cacheDir` / `externalCacheDir` + `WebView.clearCache(true)`；清 Cookie 走 `CookieManager.removeAllCookies` + `WebStorage.deleteAllData` + `flush`。不新建设置页、不引第三方组件。
- 回归：`diagnosisSettingsOnlyPreferences` 断言「设置」「浏览器」「清除应用缓存」「清除 Cookie」；高级权限截图仍验证展开 / 长按合拢。全量 77 项测试。

### 6.22 2.21.2 新分享链接与目录层级适配

- 更新源切换到 `vzovjv-eF8bh` / `ikun`。
- `findLatestRelease()` 兼容两种分享层级：根目录直接是 `AppReplacer`（新分享），以及 `My project / AppReplacer`（旧分享）。
- 实测新分享的 `AppReplacer / versions / 2.21.1` 可列目录，APK 直链下载哈希与本地一致。
- 2.21.2 全量 77 项测试。

### 6.21 2.21.1 WebView 错误页稳定性

- `FeedbackActivity` 增加 `pageError`：`onReceivedError` / 主页面 4xx、5xx 后不再被 `onPageFinished` 无条件清空错误层；错误页提供点击重试。
- 2.21.0 的 WebView 反馈、123 云盘直链下载和更新卡保持。
- 回归：2.21.1 全量 77 项测试。

### 6.20 2.21.0 应用内反馈 WebView 与内置更新下载

- 反馈：`HomeActivity.openFeedback()` 改为启动 `FeedbackActivity`；用系统 `WebView` 加载 `https://yunbiz.wps.cn/c/collect/cWnVfCoOzv4`，开启 JavaScript、DOM Storage、Cookie、文件选择器，支持表单登录、附件上传、返回键和失败重试；不再调用 `Intent.ACTION_VIEW` 外部浏览器。
- 反馈页：`FeedbackActivity` 是独立原生 Activity，顶栏使用 `Skin` 的绿 / 黑 / 白 token，网页区域铺满剩余高度；不引入第三方 WebView 框架，不加载本地 HTML，不把任何预览文件打进 APK。
- 更新：继续使用 123 云盘只读分享目录；`Update.findLatestRelease()` 逐层列目录并取最高语义版本，`Update.resolveDownloadUrl()` 取临时直链，`Update.download()` 用原生 `HttpURLConnection` 流式下载到 `filesDir/updates`。
- 更新卡：只保留「下载并安装」，删除「去网盘查看」外部入口；新增加载进度条，下载完成校验包名、版本、签名后交给系统安装器。
- 验证：2.21.0 全量 77 项测试；2.20.2 APK 直链已实测下载回读 SHA-256 一致；本机无 adb，WebView 表单最终提交与系统安装器回调未做真机验收。

### 6.19 2.20.2 日志英文日期编号、闪烁修复与高级权限中分

- 运行日志：导出仍为 TXT，文件名 `替换应用-日志-YYYYMMDD-HHMMSS.txt`；头部英文；每条 `YYYY-MM-DD HH:mm:ss  #NNNN  MESSAGE`；诊断页显示 `MM-dd HH:mm` + `#NNNN`；全部日志消息英文；旧中文日志首次启动归档为 `runtime-legacy-YYYYMMDD.log`，不混入新日志。
- 闪烁修复：`MarkPick.matches` 分支按 `MarkPick.at` 做会话级去重，同一应用不再每个窗口事件写“取标记”并重复 post；`MarkOverlay.show()` 在同一会话且面板已打开时直接返回，不再关闭面板重建球。
- 规则拉起：同一来源 → 目标成功拉起后 15 秒冷却；目标包名真正到前台后解除；避免 launcher 反复命中 / 拉起 / 返回；标记不匹配日志按页面与规则 3 秒去重。（2.24.1 已彻底改为：来源前台 + 标记命中；同一规则只做 1 秒去重，不再按桌面 / 目标 / 来源状态冷却。）
- 高级权限：收起态只有「高级权限」+ 右侧「展开」；点击展开时整条从垂直中心裂开，Root / Shizuku 从半高条生长并上下分离，容器高度平滑展开；长按任意权限卡回收到中心并合拢。删除「不常用」、授权计数和左侧状态点。
- 回归：新增 `advancedSplitMidShot` 与 `logLineHasDateAndSequence`；`advancedLongPressMerges` 增加“不常用”不存在断言；全量 76 项测试。

### 6.18 2.20.1 目标入口互斥与高级权限真分离

- 替换为：删除顶部单独的「应用」按钮；只保留两个互斥入口，应用选择长条在上，智能解析在下。选中应用时应用名绿色、智能解析灰；选中智能解析时应用行变为灰色「选择应用」、智能解析显示「智能解析 · 类型」并绿色。两个入口始终只亮一个，避免同时出现“应用 + 智能解析 + 选择应用”三层。
- 目标值行：删除原来的 `targetValueBar`，智能解析结果收进智能行标题，不再额外占一行。
- 高级权限：只有右侧「展开」可点，整行不响应点击；展开时 `advancedRowCard` 高度从完整行收缩到 0 并 GONE，Root / Shizuku 两张卡从同一位置错峰分离。长按任意一张卡时两张卡收拢，同时“高级权限”行重新长出来；不再保留淡化的高级权限行。
- 回归：`targetModesAreTwoExclusiveRows` 断言目标区只有 2 行、应用行在上；`s-rule-editor-only-app` 显示应用行在上、智能解析在下；`s-diag-advanced-open` 展开后没有“高级权限”行；`advancedLongPressMerges` 实际点“展开”并长按 Root，断言行重新出现。全量 74 项测试。

### 6.17 2.20.0 七图精修：长条选择器、高级权限分离动画与合并标记卡

- 偏好：开关文案改为「隐藏最近任务」，删除下方整段说明。
- 关于：删除更新源与“当前版本 · 点下面检查”说明，只保留版本号与检查按钮；无新版本用轻提示反馈。
- 高级权限：展开时原行 alpha 0.58、轻微缩放，Root / Shizuku 两张卡从上方 -24dp、0.86 缩放、alpha 0 错峰分离；长按任意一张卡收拢回一行并触感反馈。点击原行仍可展开 / 收起。
- 规则来源：`sourceValueHost/sourceValueBar` 改为与目标应用值一致的长条，只显示应用名和 `›`；不再显示绿色类型标签。
- 替换为：`targetStrip` 纵向排列，两个按钮各占整行，下方目标值仍是整行长条。
- 标记：删除旧 `openAppMarks()` 列表卡；`markAppCard` 点击直接 `openMarkEditor(pkg, label)`。新建与已有标记共用一张卡：未选应用标题「新建标记」，只有应用选择行与底部「＋ 添加标记」；已选应用标题只显示 `cardHeader` 绿点 + 应用名，`sectionLabel("标记")`，每行绿点 + 文本 + 删除，长按启停，禁用灰点 + 0.56 alpha。
- 回归：新增 `s-mark-editor`、`s-mark-bound`、`s-mark-disabled` 截图；`s-mark-disabled` 实际长按「聊天」断言切换成功；`advancedLongPressMerges` 实际长按 Root 断言高级权限收起。全量 73 项测试。

### 6.16 2.19.0 规则入口收敛、自身最近任务隐藏与高级权限折叠

- 启动检查更新：启动检查本来就是默认行为，「偏好与关于」不再显示“启动时检查更新 / 默认开启”的选项行；只保留版本与检查按钮，不再显示更新源说明。
- 来源：规则编辑卡只保留一个「应用」按钮，右侧显示已选应用；点击直接进入应用选择器，取消后保留原选择。旧 `activity` 来源编辑时归回应用包名，保存写 `sourceKind = "app"`。
- 替换为：顶层两个按钮「应用 / 智能解析」；「应用」直接进应用选择器，取消时保留原目标；「智能解析」打开原有智能卡（标题、按钮文案统一为解析）。旧 `activity` 目标同样归回应用层。
- 隐藏最近任务：语义改为只隐藏「替换应用」自己在系统最近任务里的卡片。新增 `RecentsVisibility`，在 `onResume` 与开关切换时遍历 `ActivityManager.appTasks` 调用 `setExcludeFromRecents()`；`Actions.start()` 不再读取该开关，也不再给被替换应用加 `EXCLUDE_FROM_RECENTS / MULTIPLE_TASK / CLEAR_TASK`，目标返回栈不再被重置。
- 诊断权限：Root / Shizuku 默认折叠进“高级权限”一行，点击展开 / 收起；折叠时显示“不常用”，展开后露出两张权限卡，状态与授权动作不变。
- 回归：`diagnosisShowsUsageAccessPermission` 同时断言高级权限折叠与展开；`hideRecentsDoesNotTouchTargetIntent` 断言目标 Intent 不带排除 / 清空 flag；`smartInputMode`、`smartTargetHasFourTutorialsAndNoBroadcast`、`targetEditorHasTwoTopEntries` 改用「智能解析」；新增 `s-diag-advanced-open` 展开截图。全量 71 项测试。

### 6.15 2.18.0 只读日志与 123 云盘更新源

- 运行日志：删除 `logHead` 的“长按操作 · 最近 512 条”提示、`logActions` 刷新 / 导出 / 清空三按钮和 `logCard.setOnLongClickListener`；日志卡只负责展示，导出 / 清空 / 反馈统一移到星芒球长按的诊断管理栏。
- 反馈：`FEEDBACK_URL` 改为 WPS「替换应用bug反馈」表单 `https://yunbiz.wps.cn/c/collect/cWnVfCoOzv4`；诊断管理栏第一格改为“反馈”并调用 `openFeedback()`。
- 更新源：`Update.kt` 接入 123 云盘只读分享 `https://1817773289.share.123pan.cn/123pan/vzovjv-nT5bh?pwd=geek`。逐层读取 `My project / AppReplacer / versions`，只把目录名能解析成语义版本的文件夹参与比较，取最高版本；远程版本小于等于当前 `versionName` 时不提示，避免降级。
- 检查：`GET /api/share/get` 带 `shareKey=vzovjv-nT5bh`、`SharePwd=geek`、`ParentFileId`、`limit=100` 和分页 `Next`；`Update.checkOnLaunch()` 启动时后台检查，`Update.checkNow()` 手动检查。发现更高版本时自动弹「发现新版本」卡，手动检查也会弹。
- 下载：`POST /api/v2/share/download/info`，请求体带 `ShareKey / FileID / S3keyFlag / Size / Etag / OrderId=null`，从 `dispatchList[0].prefix + downloadPath` 取临时直链；原生 `HttpURLConnection` 流式下载到 `filesDir/updates`，不内置浏览器、不引入 WebView 或第三方下载框架。
- 校验与安装：下载后校验 `packageName`、`versionName` 和签名 SHA-256 与当前安装包一致；不一致直接删除并拒绝。通过后由只读 `UpdateFileProvider`（`${applicationId}.updates`）把 `filesDir/updates/update-*.apk` 授权给系统安装器；Android 8+ 首次安装先引导开启“安装未知应用”。Manifest 新增 `INTERNET`、`REQUEST_INSTALL_PACKAGES`。
- 兼容：Robolectric 下跳过启动自动检查，避免单元测试发起真实网络请求。
- 回归：新增 `diagLogIsReadOnly`、`updateVersionsCompare`、`updateVersionFoldersFromShareJson`、`updateCard`、`updateFileProviderServesUpdatesOnly`；全量 70 项测试通过。云盘当前 `versions` 最高仍是 `2.11.1`，低于本版 `2.18.0`，所以当前会正确显示“已是最新”；上传 2.18.0 / 后续版本到该目录后才会有新版本提示。

### 6.14 2.17.0 固定头部、右滑整卡回拖、隐藏最近任务回归修复

- 应用 / 活动选择器：新增 `pushCard(..., scrollBody = false)`，整张卡不再套外层 `ScrollView`；标题、搜索、筛选 / 权限提示固定在 `LinearLayout` 头部，列表放进内层 `ScrollView` 并占满剩余高度。搜索输入时头部不动，列表单独滚动。
- 右滑牌堆：`prepareDeckForRight()` 把返回栈顶的上一张移出原位置并提到 `cards` 最上层；`renderDeck()` 在 `progress < 0` 时给它 `x = -1.06w * (1 - progress)`、`scale = 1`、`alpha = 1`、最高层的专属姿态，整卡从屏幕左侧外沿滑回前卡位。旧当前卡留在原位，只向右让 `4%` 宽、轻微缩放和压暗，不再整张抽走。
- 隐藏最近任务：2.17.0 曾按“隐藏目标应用”实现，恢复 `NEW_TASK + MULTIPLE_TASK + CLEAR_TASK + EXCLUDE_FROM_RECENTS` 并清目标旧任务；2.19.0 已纠正为只隐藏「替换应用」自己的任务，目标 flag 逻辑移除。
- 设置卡文案改成“开启后会清空目标的旧任务并以全新任务打开，已有页面进度和返回栈会重置；这是彻底隐藏最近任务的代价”，不再暗示功能可能不生效。
- 回归：`appPickerHeaderStaysWhileListScrolls` 滚动 600px 后断言搜索框位置不变、只有列表位移；`activityPickerHasSingleScrollContainer` 同时断言活动搜索框不在 `ScrollView` 内；`hideRecentsLaunchFlags` 断言显式目标必须带 `MULTIPLE_TASK`。全量 66 项测试。

### 6.13 2.16.0 应用 → 活动链路与四类智能识别

- 来源编辑：新增 `sAct / sActLabel` 与 `sk` 状态；来源应用点击后立即进入应用选择器，再进入活动选择。默认启动页写回 `app`，其他活动写回 `activity`。
- 应用选择器：标题、搜索、筛选固定；列表从 2.17.0 起放回内层 `ScrollView` 单独滚动（2.16.0 曾错误地把整张卡交给外层滚动，导致搜索和筛选被一起划走）；系统应用去掉“· 系统”后缀；搜索态在应用名下方显示包名，支持按包名过滤。
- 活动选择器：标题“选择活动页面”；搜索框和使用情况访问提示固定在头部，活动列表单独滚动；默认启动页永远第一组、绿色加粗、带 `✓`，副标题“默认启动页 · 点击直接使用应用”；点击默认入口回调整包名，点击其他 Activity 回调 `包名/完整类名`；删除“添加”和“直接使用应用”按钮。
- 使用情况访问：Manifest 增加 `android.permission.PACKAGE_USAGE_STATS`；`UsageAccess.kt` 提供授权检查、打开系统设置、查询最近 60 秒 `MOVE_TO_FOREGROUND` 的 `className`；诊断页权限从 4 项变 5 项，活动选择器未授权时给出去开启提示。
- 来源匹配：`SwapService` 去重 key 改为 `pkg/activityClass`；活动来源支持 `pkg/activity`、`.Activity` 补全、全类名比较；无障碍类名不可用时回退 `UsageAccess.currentActivityClass`。
- 智能识别：`TargetDetect` 优先识别微信 / 支付宝小程序，再识别通用 scheme；显式组件、裸 action、`intent:` 都归 `intent`；`am broadcast` 归 `cmd`；广播不再作为新识别类型。
- 小程序：新增 `MiniPrograms.kt`，微信 `com.tencent.mm`、支付宝 `com.eg.android.AlipayGphone`；校验微信 URL Scheme / URL Link、支付宝 URL Scheme；`#小程序://` 口令和二维码图片给出明确不可直接打开的提示。
- `Actions` 新增 `alimp` 分支、微信 URL Link / URL Scheme、支付宝 Scheme；新增 `canResolve()`，保存 `intent` 规则和智能卡使用结果前校验能解析到 Activity。
- 智能卡：单行 `AlertDialog` 改为原生卡片，一键粘贴 / 一键识别、自动归类徽标、五段教程、使用识别结果；顶层“智能识别”和值行都打开同一张卡。
- 回归：新增 `activityPickerDefaultFirst`、`activityPickerHasSingleScrollContainer`、`smartTargetHasFourTutorialsAndNoBroadcast`、`diagnosisShowsUsageAccessPermission`、`intentMustResolveToActivity`、`activityTargetNormalizesDotAndPackage`；全量 64 项测试。

### 6.12 2.15.3 隐藏最近任务、右滑回拖、更新入口

- 隐藏最近任务：`RecentsLaunch` 去掉 `FLAG_ACTIVITY_MULTIPLE_TASK`，否则 `CLEAR_TASK` 只清新任务，旧任务仍留在最近任务；现在直接复用旧任务并清除，再以 `EXCLUDE_FROM_RECENTS` 根启动。**该判断在真机上表现为隐藏失效，2.17.0 已恢复 `MULTIPLE_TASK`，见 6.14。**
- 右滑牌堆：`renderDeck()` 在 `progress < 0` 时给上一张单独的从左侧回拖姿态，上一张随手指从 `-16%` 宽度位置回到 0，不再只是“下一张直接呈现”。
- 替换顶层：`renderTargetModes()` 改成两个独立 `TextView` 液态玻璃按钮，标签为“应用 / 智能识别”，不再使用一条横向玻璃条包住两个选项。
- 按钮材质：`AccentButton`、`GhostButton`、类型/标记/主题/筛选 chip、规则触发按钮统一为透明液态玻璃填充 + 绿色强调文字，移除所有绿色描边和绿色块填充。
- 更新：诊断卡新增“启动时检查更新（默认开启，不可关闭）”；手动检查更新走 `Update.checkNow`。2.15.3 时 `Update.MANIFEST_URL` 只是占位，2.18.0 已替换为 123 云盘分享更新源，见 6.15。
- 回归：新增 `MULTIPLE_TASK` 必须为 0 的断言；全量 60 项测试。

### 6.11 2.15.2 动画流畅度与按钮材质

- 开卡：废弃 `MorphView` 临时仿玻璃矩形，直接动画真实 `GlassPanel` 的 translation/scale/alpha；消除灰片、两段式和内容硬切。
- 收卡：`collapseAll` / `closeTop` 统一为向星芒球收拢，统一 280ms 缓动；卡片动画期间上硬件层，结束清层；球在收拢结束后出现。
- 牌堆拖动：移除每个 MOVE 的 `zOrder.sortBy` 与 `overlay.bringChildToFront`，改为 `deckZOrderDirty` 只在增删/换序时重排；移除每帧 `ViewPropertyAnimator.cancel`，缓动器复用。
- 切页：新页 `alpha=1` 且自带 `skin.bg` 不透明底，只做 26dp 横向压入；同页刷新直接替换旧页，不再 alpha=0 淡入造成空帧。
- 玻璃材质：`GlassPanel` 缓存 `Paint`/`LinearGradient`/`RadialGradient`/裁剪 Path，只在尺寸、主题、tint、backdrop 变化时重建。
- 按钮：`AccentButton`、类型选择器、主题/筛选 chip 改为透明液态玻璃底 + 绿色文字 + 细描边；不再整块填绿。
- 新增 `pageSwitchFirstFrameOpaque` 与 `cardOpenTargetCenteredNotLeft` 回归；全量测试 60 项。

### 6.10 2.15.1 左右滑方向修复

- 根因：右滑准备阶段把牌堆底部卡移到倒数第二层，历史为空时也会这样做；尾部提交又按“当前前卡”重排，导致开局右滑、或左滑多次后右滑，翻出来的是另一张“下一张”而不是刚看过的那张。
- 改法：新增 `deckBackStack`，左滑 `commitDeck(+1)` 时把刚划走的前卡入栈；右滑只有栈非空才接管，`prepareDeckForRight()` 只移动栈顶那张真实上一张，`commitDeck(-1)` 交换尾两张并弹出历史。
- 清理：新开卡、切页、点空白收起、关闭/移除卡片时清空返回栈，不跨页面恢复旧历史。
- 验收：开局右滑不换卡；三卡左滑两次后，右滑依次回到第二张、第一张；59 项全量回归通过。

### 6.9 2.15.0 六项修复

- 活动选择列表：删除内层固定高度 ScrollView，列表直接由卡片外层滚动承载；最后一行不再被裁掉。
- 替换入口：顶层改为应用选择 / 智能识别；`TargetDetect` 纯函数负责识别 targetKind。
- 牌堆隐藏：新增 `deckDismissed`；点空白收起后切页不恢复、不新建，只有星芒球短按恢复。
- 隐藏最近任务：`RecentsLaunch` 统一 flags，开启时使用 `MULTIPLE_TASK + CLEAR_TASK + EXCLUDE_FROM_RECENTS`，先清旧任务再以新根启动；目标页返回栈会重置，singleTask 限制在设置卡内明示。
- 牌堆堆叠：后卡 `-12dp / -24dp` 顶边、`.98 / .96` 缩放、`.88 / .72` 透明度，顶边锚点；移除导致梯形的大角度 rotateY。
- 诊断卡：只保留设置；权限/日志/日志动作留在诊断页；日志长按展开动作。

## 7. 实现落点

| 模块 | 文件 | 说明 |
|---|---|---|
| 导航栏 / 星芒球 | `DockView.kt` | 管理镜片、管理点击、管理标签、长按回调 |
| 页面 / 卡片 / 管理 | `HomeActivity.kt` | header、三页、规则 / 标记卡、长按、设置卡、浏览器清理、来源编辑器、牌堆状态、展开动画 |
| 颜色 / 玻璃 / 牌堆触摸 | `Ui.kt` | `Skin`、`GlassPanel.deckIntercept/deckTouch` |
| 数据模型 / 识别 | `Core.kt` | `Mark.enabled`、JSON 兼容、`TargetDetect` |
| 替换引擎 / 启动 | `SwapService.kt`、`Actions.kt` | 活动来源匹配、`UsageStats` 回退、Intent 解析与校验、小程序启动 |
| 活动类名归一化 | `ActivityTarget.kt` | `.Activity` / 完整类名 / 包名比较 |
| 使用情况访问 | `UsageAccess.kt` | `AppOps` 授权检查、打开系统设置、当前 Activity 类名 |
| 小程序 | `MiniPrograms.kt` | 微信 / 支付宝小程序文本格式校验与包名 |
| 过场 | `MorphView.kt` | 球→卡插值；不改坐标来源，只改传入矩形 |
| 单测 / 截图 | `States.kt` | 页面截图、牌堆序列、数据兼容测试 |

## 8. 测试与验收

### 8.1 单元测试

- 全量 161 项 Robolectric / 纯 JVM 回归（2.36.4 新增微信小程序原始 ID 识别、校验、provider selectionArgs、`jumpWxa` scheme 与标签断言；2.36.3 修复桌面来源在目标出现后仍 `trigger-latched`，新增桌面重新武装与目标未出现保持锁断言；2.36.2 修复悬浮导航点击错格与拖动镜片半格偏移，新增三格中心 / 第一格右半区点击、拖动镜片跟手、跨格拖动落点断言；2.36.1 修复导航镜片轻点偏移并新增轻点居中回归；2.36.0 星芒只改资源与说明；2.35.3 覆盖规则未选标记时使用来源应用标记、同包目标页自身标记不重复触发、无会话时已在目标 Activity 直接拦截；新增 `ActivityProbeTest` 校验 `topResumedActivity` / `mResumedActivity` 解析和空记录；2.35.2 扩展规则标记条滚动保持并新增跨应用标记不命中；2.35.0 重写 `ReplacementEngineTest`：来源级无标记全放行、有标记命中才整组放行、标记未命中整组不跳、多规则全部目标、无包目标防重复、目标锁与 2 秒交接；新增 `settingsRowsShareVersionRowSize` 校验设置卡五条长条同宽同高；2.34.0 及更早的标记识别、同包边界、智能识别、界面交互断言继续保留）。
- 关键新增：
  - `SwitchGate`：同一规则 1 秒去重、跨规则不拦、去重后允许再次拉起、`clear()` 释放。
  - 标记：禁用 / 空标记过滤、大小写不敏感、目标包名从 app / activity / intent 正确解析。
  - 标记浮窗：`mark-ball` 截图验证白色圆球 + 黑色四芒星；每次打开重新扫描，固定项绿色置顶，可滑动项灰阶可选。
  - 应用选择器：标题下没有描述，不存在“全部 / 第三方 / 系统”筛选；每行固定显示包名；搜索同时按应用名和包名命中。
  - 应用列表：HOME 应用按真实 system flag 分组；第三方 Launcher 不再被当成系统应用或从目标列表隐藏。
  - 应用选择器滚动 600px 后，搜索框位置不变，只有列表位移；应用列表恰好一个内层 `ScrollView`。
  - 活动选择器搜索框不在 `ScrollView` 内，且活动卡片只有一个滚动容器。
  - 隐藏最近任务不再给目标 Intent 加 `EXCLUDE / MULTIPLE_TASK / CLEAR_TASK`；只通过 `AppTask.setExcludeFromRecents` 改替换应用自身任务。
  - `Mark` JSON 旧数据默认 `enabled=true`，新数据 round-trip。
  - 目标识别：显式组件归 `activity`、裸 action 归 `intent`、`am broadcast` 归 `cmd`、微信 URL Link / 支付宝 Scheme 归小程序；未知文本不兜底成链接，`MainActivity` / `Activity_xxx` 归活动。
  - 活动选择器默认入口第一、只有一个滚动容器；未导出 `FeedbackActivity` 也会列出；搜不到时出现「新增活动」，点击回填当前包的 `包名/完整类名`。
  - 智能识别输入即归类，不设顶部一键粘贴 / 一键识别；粘贴按钮在输入框内部右下角；活动类名显示“活动”，未知文本显示“无法识别”；顶层按钮文案为「应用 / 智能识别」。
  - 活动来源 / 活动目标进入编辑时仍显示具体页面，截图 `s-rule-editor-activity`。
  - 诊断页包含“使用情况访问”，标题 `x/5 就绪`；Root / Shizuku 默认折叠在“高级权限”，展开后可见。
  - 日志行符合 `YYYY-MM-DD HH:mm:ss  #NNNN  MESSAGE`；高级权限展开中段截图与长按合拢均通过。
  - `Actions.canResolve` 对有效 / 无效 Intent 组件给出正确结果。
  - `ActivityTarget.matches` 支持 `.Activity`、完整类名、包名比较。
  - 组条分裂：点击规则组条展开后子卡出现；点规则子条条身收起整组，左滑打开 `编辑规则`，右侧「触发」手动拉起一次目标；没有右滑动作；长按子条仍切启用。
  - 管理态保展开：规则 / 标记组在进入管理后仍保留展开的子条，子条可逐条选中；管理栏「全选」仍可用；管理态点条身只切换选中。
  - 高级权限：Root / Shizuku 任意一项开启才亮绿，两项都关时灰点占位；`s-settings.png` 复核。
  - 高级权限检测：`RootCheckTest` 覆盖强制 Root 探测完成后通知观察者；`advancedRootProbeRefreshKeepsCardOpen` 覆盖 Root 行从「未授权」自动刷新为「已授权」，同时高级权限保持展开；进入诊断页、`onResume`、窗口焦点返回都会重查 Root，Shizuku 使用实时 binder / 权限状态。
  - 状态刷新：规则列表从 2 条变 3 条后 `onResume` 重建为 `3 条 · 3 启用`（`s-resume-rules.png`）；标记列表从 3 个变 4 个后重建为 `4 个 · 4 启用`（`s-resume-marks.png`）。
  - 智能卡片底栏：`创建规则`、`使用识别结果`、`添加标记` 都直接挂在 `GlassPanel` 上，不留在正文 `ScrollView` 内。
  - 替换引擎：来源下无标记时全部目标直接执行；来源下存在标记时必须命中任意启用标记，命中后全部目标执行，未命中整组不跳；目标页锁与 2 秒交接防止重复拉起；旧小程序 / 链接来源仍要求标记。
  - 设置卡长条：当前设置卡四条（主题、清除应用缓存、清除 Cookie、版本）统一为整行宽度、固定 52dp 高，由 `settingsRowParams()` 单一来源控制；`settingsRowsShareVersionRowSize` 断言这四条的宽度与高度一致。隐藏最近任务与临时桌面已移到诊断页权限区，按权限卡 70dp 规格展示。
  - 诊断页权限区：`隐藏最近任务` 与 `临时桌面` 两条入口行存在，`x/5 就绪` 分母仍只数五项系统权限；隐藏最近任务行没有独立开关，点击 / 长按都切换。
- 不用 `@Ignore` 跳过失败用例。

### 8.2 截图验收

- 规则页普通态：标题右侧数量，无描述。
- 规则页管理态：导航栏无镜片，标题右侧 `已选 / 共`。
- 标记页：底部无新建按钮。
- 状态刷新：`s-resume-rules.png`、`s-resume-marks.png` 复核从磁盘重读后的数量 / 启用数。
- 新建规则卡：`s-floating-footers.png` 复核标题与底部按钮都只有「规则」。
- 新建标记卡：`s-mark-no-existing.png` 复核没有「已有标记」段落。
- 诊断页：三条常用权限 + 折叠的“高级权限” + 只读日志。
- 设置卡：偏好、浏览器缓存 / Cookie、版本；隐藏最近任务行为左侧状态点 + 名称 + 右侧状态文字，右侧无独立开关。
- 规则编辑器：替换为只剩「选择应用 / 智能识别」两行；旧活动来源与活动目标编辑时仍显示具体页面（`s-rule-editor-activity`）。
- 右滑牌堆中段：上一张完整卡片从屏幕左侧滑回并压在当前卡上，旧当前卡只轻微让位。
- 智能识别卡：输入即归类、粘贴按钮在输入框右下角、无顶部一键按钮；教程包含链接、活动 / 包名、微信小程序、支付宝小程序、Intent / 深链、命令。
- 卡片展开中段：原点来自星芒球，不是左侧。
- 长按规则 / 标记：无删除确认卡。
- 标记悬浮球：白色圆形底 + 黑色四芒星（`mark-ball`），不出现旧青绿轨道 / 绿星。

### 8.3 构建与发布

- 版本性质：2.36.4 新增微信小程序原始 ID 直接识别与拉起。按“判断不准取更小涨幅”记为 patch +1。本轮定为 `2.36.4` / versionCode `147`；私有云已发布最高为 2.36.3 / 146，2.36.4 不撞号。
- versionCode 从 `146` 起严格 +1，本版为 `147`。
- 测试全绿后 `assembleRelease`。
- 校验包名、versionCode/Name、正式签名、无 preview HTML、包体同量级。
- 私有云上传按 EGR 单独执行；未上传前不写“已上传”。
- 源码包 `tar.gz`，排除 key / build / preview 等。

## 9. 本轮授权记录

- 用户明确说“只按照我说的来”“最后我只要结果”，视为已授权直接改代码并出包。
- 2.29.0：用户明确要求「选择活动」去描述 / 权限提示并支持新增活动，要求「智能识别」输入即解析、粘贴按钮放输入框右下角，并要求强化活动名与链接的识别边界；视为已授权直接改主工程并出包。
- 2.30.0：用户明确要求所有智能卡片最终确认按钮改底部悬浮、长条统一“左点 / 中描述 / 右动作”、取消滑动编辑、管理态保持展开；视为已授权直接改主工程并出包。
- 2.30.1：用户看 2.30.0 实机截图后指出高级权限两项都关仍亮绿、规则 / 标记子条应只有右侧「编辑」进编辑、点其他区域应收起；视为已授权直接修正并出包。
- 2.30.2：用户要求规则子条右侧改回「触发」、左滑进入编辑，并将新建标记卡底部改为「标记」、选好应用留在当前卡显示，删除单独的添加标记详情页；视为已授权直接修正并出包。
- 2.30.3：用户要求新增规则 / 标记 / 开启权限后刷新并检测状态；视为已授权直接修正并出包。
- 2.30.4：用户要求标记卡标题改为「标记」；视为已授权直接修正并出包。
- 2.30.5：用户要求更新界面不显示任何私有云相关内容；视为已授权直接修正并出包。
- 2.30.6：用户要求标记子条右侧「编辑」改为「标记」并进入标记卡；视为已授权直接修正并出包。
- 2.31.0：用户要求固定“无标记 / 未命中绝不跳”、恢复活动新增防呆和规则标记条左右滑动；视为已授权直接修正并出包。
- 2.31.1：用户要求前台期间无空档连续识别标记、命中立即跳；视为已授权直接修正并出包。
- 2.32.0：用户上传 QQ 规则保存失败截图与日志，明确要求“不要先做 QQ 校验，直接做普通 → Shizuku → Root 逐级打开”；视为已授权直接修改并出包。
- 按授权跳过 D1 HTML 预览的新一轮设计稿；已有 `preview/preview-rule-cards-2026-11-20.html` 只作历史视觉参照，不进 APK、不进源码包、不上云。
- 2.33.0：用户要求删除活动选择器、把活动并入「智能识别」，并让链接 / 活动 / Intent / Shell 命令自动补全；视为已授权直接改主工程并出包。
- 2.33.1：用户要求按“目标 Activity 不在前台、来源在前台”增强同应用内重触发，并要求设置卡长条统一为左侧状态点 + 中间名称 + 右侧状态 / 开关；视为已授权直接改主工程并出包。
- 2.33.2：用户要求去掉隐藏最近任务行的独立开关，整条点击 / 长按都能切换；并要求同应用 QQ 目标第一次返回只豁免一次、再切其他位置后回来源恢复跳转；视为已授权直接改主工程并出包。
- 2.33.3：用户上传 2.33.2 运行日志，指出同应用返回后“解除了却一直豁免”，要求第一次返回豁免、切换页面标记消失再出现后第二次识别不再豁免；视为已授权直接修正并出包。
- 2.34.0：用户明确要求把替换引擎独立成一个核心模块，在 README 重点说明后接进 App 并发完全可用新版本；规则为“无标记直接跳、有标记命中才跳、同应用目标锁定、目标后第一次标记只豁免一次、标记消失 800ms 后重新武装、下一次命中再跳并循环”。视为已授权直接改主工程并出包。
- 2.35.0：用户要求规则卡「替换为」去掉“为”改为「替换」；替换逻辑改为来源前台后先看该来源规则是否有标记：有标记且命中就跳、有标记未命中不跳、整个来源无标记直接跳，放行后该来源所有目标统一执行；随后要求设置卡所有长条无论有无绿点都与「版本」行同宽同高。视为已授权直接改主工程并发布 2.35.0。
- 2.35.1：用户指出诊断页「高级权限」里的 Root / Shizuku 检测也要自动刷新，不能退出诊断页或重开应用才看到最新授权状态；视为已授权直接改主工程并发布 2.35.1。
- 2.35.2：用户实机确认规则页点选标记不再跳回、不闪，并要求发布；本轮修复规则标记条原地更新、来源窗口可见节点严格扫描、标记绑定来源应用与跨窗口误命中。视为已授权直接改主工程并发布 2.35.2。
- 2.35.3：用户上传 2.35.2 运行日志，指出“明明有标记却没识别到就跳到 QQ”，要求按来源实际标记和同包目标页边界修正；视为已授权直接改主工程并出包。
- 2.36.2：用户实机反馈 2.36.1 悬浮导航点击错格、拖动镜片偏移，要求重新审查；视为已授权直接修正并出包。
- 2.36.3：用户上传 2.36.2 运行日志并指出“转跳又不生效了”；日志确认桌面来源第一次拉起后全部 `trigger-latched`。视为已授权直接修正并出包。
- 2.36.4：用户上传微信小程序「更多资料」截图，明确要求直接复制 `gh_...` 原始 ID 就能识别并拉起，不接受只支持官方 URL Scheme / URL Link；视为已授权直接改主工程并出正式包。
- 2.37.1：用户反馈 2.37.0 三个问题：智能卡片新增后没有堆叠、临时桌面要独立成卡并在诊断页提供入口、添加非微信快捷方式闪退且加载 / 接收卡写死「打开微信」。视为已授权直接修正并出包。
- 2.37.2：用户明确要求「临时桌面权限是放在设置卡片里面的」，把入口从诊断页本体移到诊断页星芒球短按的设置卡；视为已授权直接修正并出包。
- 不改包名、不改签名、不删已发布目录。
