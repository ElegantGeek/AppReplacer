# Release Notes 2.39.0-rc11

累积版本：`2.39.0-rc9 / 167` → `rc10 / 168` → `rc11 / 169`。三版都在 rc8（166）之上，rc11 已包含 rc9、rc10 的全部改动。

## rc9 / 167：G2 三条必修

- M26 快捷方式失效清理：新增可注入 `PackageInstallChecker` 与 `StaleInstallValidator`，包名缓存 3 秒、整轮最小间隔 2 秒、已 stale 不回查；`ShortcutStore` 支持注入校验器，`markStale` 空库直返、仅变化落盘、不改 `enabled`。
- M20 组条收起态：新增纯函数 `identifyGroupTitle`，标题按「标记 / 快捷方式 / 活动页」分类型计数，不再混成一个总数。
- M21 固定项配色：新增 `MarkOverlayStyle` / `FixedWordStyle`，固定控件文字默认 accent 绿；选中态改为加粗 + 底色 0.09→0.22 + accent 描边；可滑动项恒灰阶。
- 测试 238 项全绿（221 + 17）。

## rc10 / 168：文字标记编辑入口清零

- 识别页标记子条改为只读展示；删除 `markChildCard` 的 `onEdit` 与普通态右侧「标记」动作，删除 `markChildRow` 死代码整函数，`identifyAppCard` 调用点去掉 `onEdit`。
- `openMarkEditor` 两个重载保留为「仅测试可见」，供 6 条反射截图用例；生产调用点为零。
- 文案与无障碍描述同步清理，「点击进入 / 编辑文字标记」不再出现。
- 文字、启用状态、分类型数量、失效清理均保留；数据模型、取字浮球、节点标记链路未动。
- 测试 241 项全绿（238 + 3）。

## rc11 / 169：日志六项

1. 更新检查：失败分类 NETWORK / HTTP / PARSE / UNKNOWN；失败冷却 10 分钟、成功冷却 24 小时；启动失败只记一条；手动检查始终放行并 Toast 显示分类原因。
2. 使用情况权限：活动页探测失败缓存 8s→30s、同包失败合并；诊断页新增可点「活动页识别已降级」卡，跳 `ACTION_USAGE_ACCESS_SETTINGS`；同一会话只记一条。
3. 目标锁：目标类名未知（`targets=pkg/?`）时 1.5 秒 TTL 释放，同前台防重锁，只记一条；已知类名保留既有 3500ms 用例。
4. MCP：解析 native 返回并补 JSON-RPC error 信封（回显 id，-32603 / -32000）；日志写 code + message，不再只写 `err`。
5. 桌面快照：`NodeThrottle` 150ms 事件合并、>400ms 自适应 600ms、阈值 `max(80, nodes×3)`。
6. 日志噪声：`WindowDiag` 仅焦点/顶层应用变化时输出差集（新增 / 移除 / 变更），只打身份字段；`A11y state` / `A11y windows` 纯签名去重；Usage 只留摘要；Watch / Hit / SU probe 会话级去重 + 60s 心跳。
- 4096 条重放从原 4096 压到 1277，均值口径覆盖 **7.60 天**（≥7 天）。
- 测试 282 项全绿（241 + 41）。

## APK

| 包 | 字节 | SHA-256 |
|---|---:|---|
| release | 1,369,282 | `0f1d9fa014c76006b0f5d5c0937757105ea31d895fa89e2db7610dddd4b42ee7` |
| debug | 2,571,086 | `be510dc2cc34c1c83db95f6ee24b4c6aae13c5823852b848ee9721b2a3ce33a0` |

- versionCode `169`，versionName `2.39.0-rc11`；证书 `91f8bb74…a5cc71` 未变。
- clean 重建后 debug 包无 456KB 陈旧空洞；双包无 >20KB zip 空洞。
- release dex 仅 3 个 `mcp` 符号（与 rc8 基线相同），无 `com/appreplacer/app/Mcp*` 类描述符，无 `MCP 监听中` / `McpService` / `8765`。

## 风险

- 真机未回归：探针 30s 退避可能改变目标锁证据来源；桌面替换 launcher→bitpit.launcher 需上机验证。
- 已知类名会话未硬压 1.5s，保留 3500ms 用例。
- `Capture`（36 条）与 `SU probe`（31 条）发射点在冻结边界文件内，噪音未压，仍原样计入。
- MCP 未做握手改造；native 会话模型与真实错误码仓内不可见。
- IOException 具体来源、632ms 快照分段耗时无日志证据，未臆断。
