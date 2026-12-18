# AppReplacer · 替换应用

纯原生 Kotlin + Android View 自绘的自动替换工具：监听前台应用 / 活动页，命中来源与页面识别条件后自动拉起替换目标。无 WebView 界面、无 Flutter、无第三方 UI 库。

GitHub 仓库：https://github.com/ElegantGeek/AppReplacer　｜　最新发布：[v4.0.1](https://github.com/ElegantGeek/AppReplacer/releases/tag/v4.0.1)（正式）· [v4.0.1-preview.1](https://github.com/ElegantGeek/AppReplacer/releases/tag/v4.0.1-preview.1)（预览）

## 版本与包名（4.0.0 起新包名）

| 通道 | 包名 | versionName | versionCode | 应用名 |
|---|---|---|---|---|
| release | `com.elegantgeek.appreplacer` | `4.0.1` | 173 | 替换应用 |
| preview | `com.elegantgeek.appreplacer.preview` | `4.0.1-preview.1` | 173 | 替换应用 Preview |

- **包名迁移**：4.0.0 起由 `com.appreplacer.app*` 正式迁到 `com.elegantgeek.appreplacer*`；4.0.1 沿用新包名，新旧包名不构成覆盖安装，需要手动卸载旧版后安装（旧版历史发布保留不删）。
- **旧数据迁移**：preview 新版可通过设置卡「导出配置 / 导入配置」迁移规则、控件、活动页、快捷方式；旧版 release 无导出功能，不做自动迁移。旧小程序 / 广播 / 活动目标规则与旧纯文字标记在读取 / 导入时按失效过滤，不静默误触发。
- 两通道共用同一正式签名证书（SHA-256 `91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`），可同时安装；ABI 为 `arm64-v8a` + `armeabi-v7a`。

## 4.0.1 改动摘要

- **统一星芒玻璃球**：main 源集新增共享 `StarGlassRenderer` + `StarGlassView`，release 与 preview 共用同一套绘制/视图，不做通道分叉。
- **纯 Canvas / Shader 绘制**：球体直径填满控件 95.4%，星芒尺寸 0.615×控件；星芒四段三次贝塞尔、`K=0.275`（控制点贴近中心十字轴，长针尖 + 深凹弧）；暖白中心 `#FFFCF6` → 冷银灰翼尖。冷灰玻璃底、左上云雾反光、左侧纵向反光带、右下弧面反光、厚玻璃壁外缘高光、内侧折射脊、底雾与内阴影全部代码绘制，不使用位图贴图。
- **按压与状态**：球体 0.93、星芒 1.08、暗层 16%，弹簧参数球 300 / 17.5、星芒 460 / 43；禁用态 45% 透明；浅色模式使用同一玻璃语言并提高星芒/描边对比度。
- **入口统一**：`Ui.kt` 的 `Sparkle` 改为纯路径 + 径向渐变；`DockView` 底部导航球（含 manage 态强调色、隐藏/吸入动画）与 `CaptureBallView` 的 `MarkBallView` 抓取悬浮球统一为同一渲染器与按压反馈；删除 `ic_sparkle_gloss*.png` 旧位图资产。
- **性能与测试**：Paint / Path / Shader 按尺寸、主题、tint 缓存，不在 onDraw 中每帧创建；新增 `StarGlassTest` 6 项（几何、路径、弹簧、状态、渲染与共享 View），全量单测 322 项全绿。

## 4.0.0 改动摘要（历史）

- **彻底移除**：微信 / 支付宝小程序（含原始 ID、影子 Parcel 类、Shizuku 特权启动、快捷方式拉起）、广播目标、独立文字标记（`KIND_TEXT/BOTH`、文字标记页、文字匹配与识别页筛选）。控件标记保留。
- **识别库重构**：抓取控件、识别当前活动页都写入对应应用的「识别」库；识别页每个应用下分「控件」「活动页」两组，可折叠展开、多选管理、删除。规则编辑器「页面识别」可同时多选控件与活动页；活动页作为来源侧条件真正参与匹配（前台 Activity 命中即生效）。「替换为」只保留选择应用 / 快捷方式 / 智能识别，不再有「活动页面」目标类型。
- **控件抓取 / 匹配修复**：选择器按抓取 Activity 校验防跨页误命中；点按瞬间刷新节点树避免旧 bounds 错位；拒绝不可用选择器、确认保存去重；活动类名归一与过滤容器类；内容变化刷新快照；活动页记录类名归一避免双写。完整问题 / 证据 / 修复 / 测试见 [REVIEW-4.0.0.md](REVIEW-4.0.0.md) 与 [review-notes/R5-capture.md](review-notes/R5-capture.md)。
- **更新源**：检查更新默认走 **GitHub Releases**（正式版只认最新非 prerelease，预览版只认 prerelease；tag 解析语义版本，按通道隔离）；要求 Release 资产含精确命名 APK 与 `SHA256SUMS-<version>.txt`，下载后校验 SHA-256 / 包名 / 版本 / 正式签名，域名白名单逐跳校验。原 123 分享源保留为设置卡「更新源」的可选备用。
- **保留**：`cmd` Shell 命令目标维持 preview-only（正式版不提供创建 / 执行入口，旧规则不执行）。

## 功能概览

- **规则**：同一来源应用规则合成组条；点组条展开，子条支持触发 / 左滑编辑 / 长按启停 / 管理态多选删除。
- **来源**：只选择应用；页面识别条件从该应用识别库选择控件（节点选择器匹配）与活动页（前台 Activity 匹配），两者可同时多选、任一命中放行；规则未选控件时自动使用该来源应用全部启用控件；来源应用没有任何启用控件且无活动页条件时直接放行全部目标。
- **替换目标**：整个应用、快捷方式、链接、Intent、命令（preview-only）。链接缺 scheme 自动补 `https://`，残缺 `http:/`、`//host`、`host:port` 自动修正；Intent 支持 `intent://`、裸 action、`action:` 前缀。
- **识别页**：按应用分组，组内「控件 · N」「活动页 · N」可分别折叠展开，支持多选管理与删除；识别活动页记录当前前台 Activity 并归一为完整类名。
- **控件抓取**：抓取悬浮球 / 卡片选择控件，点选前刷新节点树；选择器记录包名、Activity、viewId / text / desc / className / bounds 与抓取时间；不可用节点拒绝落库，同选择器去重。
- **界面与设置**：白天 / 夜晚 / 跟随系统主题、液态玻璃视觉、底部胶囊导航 + 星芒球；诊断页权限卡与运行日志导出；设置卡包含主题、更新源、浏览器缓存 / Cookie、版本与检查更新；preview 额外提供配置导出 / 导入、内嵌反馈页与 MCP 调试服务（仅 127.0.0.1）。

## 通道差异

| 功能 | release | preview |
|---|---|---|
| 配置导出 / 导入（`ConfigTransfer`） | 无 | 有（读取旧格式时过滤失效规则与纯文字标记） |
| 内嵌反馈 WebView（`FeedbackActivity`） | 无，系统浏览器打开表单 | 有 |
| 控件抓取 / 活动页识别 | 有 | 有 |
| Shell 命令目标 `cmd` | 无创建 / 执行入口 | 有（preview-only） |
| MCP 调试服务 | 不含类与端口 | 有（127.0.0.1 + Bearer 令牌） |

## 核心替换引擎（ReplacementEngine）

仅由 `ReplacementEngine` 纯 Kotlin 状态机决策，`SwapService` 负责读前台 / 节点树与拉起目标：

1. 前台应用匹配来源规则，活动页条件按当前 Activity 过滤（`activity-not-matched` 时不参与）。
2. 无活动页条件的规则始终 eligible；有活动页条件且命中的规则直接放行整组（`jump-activity-matched`）。
3. 否则按 eligible 规则的 `markIds`（或来源应用全部启用控件）做节点选择器匹配，命中才放行（`jump-marks-matched`）；无启用控件时 `jump-no-marks` 直接放行；有控件但未命中等待。
4. 目标页锁 / 交接窗口 / 桌面来源重新武装 / `SwitchGate` 去重等状态机规则保持不变。

## 构建与测试

```bash
# JDK 17，Android SDK platform 35 / build-tools 35.0.0
./gradlew testPreviewUnitTest          # 全量 JVM 单测（当前 322 项，0 失败）
./gradlew :app:assembleRelease :app:assemblePreview
```

根目录需放置 `keystore.properties`（`storePassword` / `keyPassword`）与 `keys/release.jks`，两者永不进源码包或仓库。发布规范仅保存在私有云 `/webdav/RELEASE.md`，不随 GitHub 公开仓库分发；内容涵盖发布流程、源码包排除项、校验单格式与 GitHub Release 资产清单。

## 已知边界

- 未在本轮做真机 / 模拟器 UI 验证；Activity 探针、无障碍树、Shizuku / Root 能力依赖设备环境。
- 低优先级审计项保留：节点树构建仍在主线程（复杂页面有掉帧风险）、异步浮层 show 乐观返回、快照过滤分支的 parent/depth 标注、文本包含策略单向；详见 REVIEW-4.0.0.md。
- 123 分享源已切换到新分享链接（`vzovjv-LTfbh`，提取码 `geek`），保留为可选源；文件列表可正常读取，若 123 返回 5112/5113（分享流量不足/需登录付费）会明确提示切换 GitHub Releases，默认源不受影响。
