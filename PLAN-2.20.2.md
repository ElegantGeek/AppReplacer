# 2.20.2 Review

2026-11-24

## 本轮修复

- 运行日志改为英文日期编号格式：`YYYY-MM-DD HH:mm:ss  #NNNN  MESSAGE`；诊断页显示 `MM-dd HH:mm` + `#NNNN`。
- 导出文件名改为 `替换应用-日志-YYYYMMDD-HHMMSS.txt`，不再固定覆盖；文件头全部英文。
- 旧 2.20.x 中文日志首次启动归档为 `runtime-legacy-YYYYMMDD.log`，新日志不混入旧格式。
- 取标记按会话去重：同一应用一次会话只放一次智能球；`MarkOverlay.show()` 在面板打开时不再关闭面板重建球。
- 规则拉起加入 15 秒冷却：同一来源 → 目标成功拉起后不再被连续窗口事件重复拉起；目标包名到前台后解除冷却。
- 标记不匹配日志按页面 + 规则 3 秒去重。
- 高级权限收起态只保留「高级权限」+ 右侧「展开」；删除「不常用」、授权计数和左侧状态点。
- 高级权限动画重做：整条从垂直中心裂开，Root / Shizuku 从半高条生长并上下分离；容器高度平滑展开，长按任意权限卡回收到中心重新合拢。

## 回归

- `:app:testDebugUnitTest` 成功：**76 tests / 0 failures / 0 errors**。
- `advancedLongPressMerges`：点「展开」后长按 Root，断言「展开」重新出现，且「不常用」不存在。
- `advancedSplitMidShot`：新增展开中段截图，覆盖新的裂开动画路径。
- `logLineHasDateAndSequence`：断言日志行包含完整日期、时间、`#NNNN` 编号和英文消息。
- 截图：
  - `app/build/reports/s-advanced-longpress.png`：收起态只有「高级权限」+「展开」。
  - `app/build/reports/s-diag-advanced-open.png`：展开后无「高级权限」行，Root / Shizuku 完整。
  - `app/build/reports/s-advanced-split-mid.png`：展开动画中段。
  - 诊断日志显示 `11-24 10:02` + `#0001 Test entry` 格式。

## APK 校验

- 包名：`com.appreplacer.app`
- versionName：`2.20.2`
- versionCode：`106`（2.20.1 为 105，严格 +1）
- 签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`（与 2.20.0 / 2.20.1 相同，可覆盖安装）
- APK 大小：`189019 bytes`（2.20.1 为 `185159 bytes`，变化 +2.1%）
- APK SHA-256：`f70a959f6f2a99269cb6379f93bf186de907eea44d53cf48eab7dd48fa657223`
- `apksigner` 验证：v2 签名通过
- 包内未发现 preview HTML / `assets` / `res/raw` / `www` 页面资源

## 未验证 / 限制

- 本机 `adb devices` 为空，未做真机覆盖安装、真实滚动 / 动画手感、无障碍重复事件复现。
- 用户日志没有 Java 崩溃堆栈；本轮修复基于日志里的重复事件链（取标记刷屏、命中 / 跳过交替、拉起后返回）定位，真机最终效果仍需安装 2.20.2 后确认。
- 私有云 `WEBDAV_PASSWORD` 未配置，未上传 `AppReplacer/versions/2.20.2/`。
- 123 云盘只读分享 `versions` 当前最高仍为 `2.11.1`，应用内检查更新会显示已是最新。

## 兼容

- 包名、签名、通知渠道未改动，可直接覆盖安装。
- 规则、标记、主题、隐藏最近任务的数据结构不变。
- 日志历史归档一次，不删除；新日志从英文格式重新编号。
