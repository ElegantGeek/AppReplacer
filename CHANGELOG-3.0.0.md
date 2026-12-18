# AppReplacer 3.0.0（正式通道）

发布日期：2026-12-18
通道：release（正式）　包名：`com.appreplacer.app`　versionCode：170　versionName：`3.0.0`
签名证书 SHA-256：`91f8bb74ebcd2535c3462eec5c31e021d82bf4701c4207c7fd39d0ac72a5cc71`

## 本版改动

### 双通道架构（release / preview）

- 由单一产物改为双通道：本包为正式通道 `release`，与预览通道 `preview` 为两个独立可并存安装的应用，包名互不相同，共用同一正式签名证书。
- 版本号：`versionName = 3.0.0`、`versionCode = 170`。
- 应用名「替换应用」；无障碍服务 label 随应用名一起区分。
- release 构建保持原有行为：R8 混淆（minifyEnabled）+ 资源裁剪（shrinkResources）+ 正式 keystore 签名，不可调试。
- 原生库使用 `app/src/release/jniLibs` 下不带 MCP 的 `libeglc_ffi.so`；包内**不含**任何 `Mcp*` 类、`McpService` 或 8765 端口监听相关代码。

### 更新通道按安装包筛选

- 更新源目录按当前运行包名判定通道：`com.appreplacer.app` 视为 release 通道。
- release 通道只接受纯三段正式版本目录（形如 `x.y.z`），忽略任何含 `-preview` 以及 `-rc` 等预发布后缀的目录；在正式候选中按语义版本取最高者，不降级。
- 下载安装前的包名、版本名、签名校验按当前安装包动态判定，不再硬编码包名。

### 配置导出 / 导入

- 星芒球短按的设置卡内新增「导出配置」「导入配置」两项，沿用现有液态玻璃卡片风格与中文文案。
- 导出通过系统 SAF（`ACTION_CREATE_DOCUMENT`，`application/json`，默认文件名带日期）写出 JSON；导入通过 `ACTION_OPEN_DOCUMENT` 读取。
- 配置 JSON 带格式版本号：`{"format":1,"version":"3.0.0",...}`，内容覆盖规则、标记、快捷方式记录、活动页面记录与可感知偏好（主题、隐藏最近任务等）。
- 导入前先完整解析并校验格式版本、字段结构、数据类型与条目合法性；校验失败给出明确提示且**不改动现有数据**。校验通过后先备份旧值再整体覆盖落盘，落盘异常回滚。
- 快捷方式记录导入后按目标包重新固定 / 重新绑定；解析不到目标包或宿主权限缺失时保留记录并标记失效，不崩溃。

### 其他

- 旧 `debug` 构建通道不再产出，其调试能力整体归并入 preview 通道，本正式包不包含。

## 产物信息

| 文件 | 字节数 | SHA-256 |
|---|---|---|
| `elegantgeek-appreplacer-3.0.0-android.apk` | 1,709,466 | `18ed4159ac26cda5b5fd9b5676de976ad24215c5d76de3ac95b8cc9e2d5e265a` |

## 测试结果

- 命令：`./gradlew :app:testPreviewUnitTest`（JDK 17，Android SDK platform android-35，build-tools 35.0.0）
- 结果：304 个测试，0 失败，0 错误，0 错误用例（27 个测试结果文件）。
- 新增用例：更新通道筛选 `UpdateChannelTest` 12 例；配置导出 / 导入 `ConfigTransferTest` 10 例。

## 包内容校验（release APK）

- 包名 `com.appreplacer.app`，versionName `3.0.0`，versionCode `170`，应用名「替换应用」，`debuggable = false`。
- 签名证书 SHA-256 与正式证书一致。
- dex 中检索 `McpServer` / `McpService` / `McpBridge` / `8765` / `eglc-mcp` 命中 0；原生库为不带 MCP 的 release 版 so。

## 已知风险与未验证项

- 无 adb 连接设备，**真机安装、真机运行、真机导出 / 导入流程、无障碍与 Shizuku / Root 授权链路均未在真机验证**，仅完成 JVM 单元测试与包内容静态校验。
- 配置导入的快捷方式重新固定依赖宿主桌面 / 快捷方式权限，真机上的绑定结果未实测。
- 应用内更新拉取真实目录与 APK 直链的端到端流程未在真机验证。

## 未包含（相对 preview 通道）

- 不含 MCP 调试服务（`McpServer` / `McpService` / `McpBridge`、127.0.0.1:8765 监听、带 MCP 原生库）与可调试能力，这些仅在 preview 包中提供。
