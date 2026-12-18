# Changelog

## [0.13.0] - 2026-12-03

一键连接：`eglc-mcp connect` 输出现成的客户端接入物，不用手写配置。

### Added

- `eglc-mcp connect --dir <logs>`：一次输出 Claude Code 命令、Cursor deeplink、VS Code 安装链接、`mcpServers` JSON，路径全部转绝对路径。
- `--client all|claude|cursor|vscode|json`：只取一种，`json` 适合脚本。
- 新公开函数 `eglc::mcp::connect` 与 `eglc::mcp::Connect`；内置 base64 与 URL 编码，零新增依赖。

### Changed

- CLI 用法扩为 `eglc-mcp --dir` 与 `eglc-mcp connect --dir` 两种。

## [0.12.0] - 2026-12-03

分享优先：日志默认直接返回，调用方不用再定位文件。

### Changed

- `export_logs` 改为 `share_logs`：默认把匹配记录作为 JSONL 文本返回，首行 `_meta` 带 `records` / `matched` / `has_more` / `next_cursor` / `truncated`；单次上限 40000 字符。
- `mode=file` 保留落盘导出：写入 `<dir>/exports/` 并返回路径，供需要文件的场景使用。
- 分享结果复用核心 `query::record_json`，与落盘 JSONL 同序列化；`has_more` 与游标直接取核心 `Page`。
- 文档、组件清单与工具 schema 同步新工具名。

## [0.11.1] - 2026-12-03

口径修正与去重：MCP 是承载通道，EGLC 交付的是五个日志接口；已有 MCP 直接接接口，不需要另装一套。

### Changed

- `docs/MCP.md`、`README.md`、`docs/ADOPT.md`、`meta/AGENTS.md` 统一为“接口是本体、MCP 是通道”：已有 MCP 客户端直接接 `triage` / `query_logs` / `sessions` / `stats` / `export_logs`。
- `docs/MCP.md` 新增接口 / 通道 / 实现分层表：新增传输只需把请求交给 `eglc::mcp::handle`，工具逻辑不复制。
- 去重：`mcp` 复用 `unique_export_path`、`Level::label()`、`reader::segment_bytes`；`last_minutes` 解析、字符截断、读失败映射各收敛为一处。
- 交付五件口径对齐 EGR-4.0：`demo` / `bundle` / `CHANGELOG` / `GUIDE` / `SHA256SUMS`。
- 规范字段对齐：`index.json` 与组件清单写 `spec: EGR-2.0`、`deliverySpec: EGR-4.0`。
- 无 API、无导出格式、无目录布局变更。

## [0.11.0] - 2026-12-03

新增可选 `mcp` feature：把日志目录暴露为只读 MCP 工具，AI 客户端在对话里就能直接读现场日志。默认不编译，核心 API、帧格式与导出格式不变。

### Added

- `mcp` feature 与 `eglc-mcp` 二进制：stdio JSON-RPC，一行一条消息；`--dir` 或 `EGLC_LOG_DIR` 指定日志目录。
- `eglc::mcp::serve_stdio` / `eglc::mcp::handle` / `eglc::mcp::Options`。
- 五个工具：`triage`（fatal/error/session 一次汇总）、`query_logs`（原生 Query + 游标）、`sessions`（会话列表带错误数）、`stats`、`export_logs`（只写 `<dir>/exports/`）。
- `docs/MCP.md`：启动、客户端配置、工具参数、Android 取日志方式与边界。

### Changed

- `docs/ADOPT.md` 分层表新增 MCP 行：需要时启用 feature，不需要时默认构建不含该二进制。
- 无核心 API、帧格式、JSONL 命名与目录布局变更；无新增依赖。

## [0.10.1] - 2026-11-30

接入文档从“能力清单”改成“分层接入”，组件能力不删，Demo 仍全量展示；宿主只接自己需要的层。

### Changed

- `docs/ADOPT.md` 新增“接入分层：按需接，不照搬 Demo”：最小接入为 `open` + 一种写入 + `export` + `close`，其余 query / session / health / environment / stats / support bundle / begin+end 按真实需求增加。
- `README.md` 明确 Demo 是能力展示，不是宿主接入清单。
- 版本号与示例统一到 0.10.1；无 API、无导出格式、无 JSONL 命名变更。

## [0.10.0] - 2026-11-30

参考 GestureEVO 的诊断日志实现，把与平台无关的异步队列、会话关联、隐私白名单、健康计数、独立崩溃写入和 support bundle 收敛进 Rust 核心；同时收口外部宿主 review 发现的嵌入问题。

### Added

- `Config.queue_capacity`：大于 0 时启用有界异步写入线程，`0` 保持调用线程同步写入（默认）。队列溢出、写失败和排队深度由 `Core::health()` 可见，不再静默丢失。
- `Core::start_session` / `Session` 与 `Query.session`：线程本地会话 id 自动写入每条 event/diag/begin/end，支持按会话导出；`session.start` / `session.end` 也是普通可查询记录。
- `Config.max_total_bytes` 与 `Config.app_version`：日志目录总字节预算、宿主版本报告。
- `Core::environment` / `Core::export_bundle`：support 目录包含 `logs.jsonl`、`environment.txt` 和隐私安全的 `scope.txt`。
- `eglc::privacy::filter_fields` / `eglc::filter_fields`：按宿主允许的 key 白名单裁剪 JSON 字段。
- `Core::diag_error` / `eglc::error_reason`：只记录稳定错误分类，不复制可能含路径、URL 或凭据的错误消息。

### Changed

- `.lgc` 帧格式升到 v2：第四个 payload `u16` 从保留位改为 `session_len`，session 字节追加在文件名字段之后；仍可读取 v1 旧分段。
- panic 记录改走独立 crash 文件与独立锁，不再等待主写入器；panic sink 改为 `Weak`，安装 hook 不再延长 Core 生命周期。
- 默认写入模式保持同步，避免审计事件在突发流量下被异步队列静默丢弃；需要后台写入的宿主显式设置 `queue_capacity`。

### Fixed

- 大于 65,535 字节的 action/message/file/session 与超过 4 MiB 的单条 payload 现在返回 `InvalidInput`，不再写出会被读取器截断的损坏帧。
- 非法但括号配平的 JSON 字段（如 `{"a":1,}`）现在包装为 `_raw`，不会污染 JSONL 导出。
- 同一秒内连续导出不再复用文件名覆盖前一份。
- `enable_event=false` 时 `finish` / drop 不再写出孤立 end 记录。
- panic unwind 期间 drop 的 `Op` 现在总是补写 end，不再留下只有 start 的孤儿操作。
- `log-bridge` 的级别映射修复：`log::error!` 在 `min_diag_level=info` 下不再被丢弃。
- `max_file_bytes` 可低至 4 KiB，按剩余空间触发 flush，不再被强制抬到 64 KiB。
- `max_files` / `max_age_days` 在重开已有日志目录时立即执行保留策略。
- 新增 `max_total_bytes` 预算裁剪，关闭分段与索引一起删除。
- 外部宿主 suite 的 log bridge 测试合并为单次全局 logger 安装，支持并行运行。

## [0.9.1] - 2026-11-29

按 EGCS 3.0.2 重新发版：交付器在写 `SHARE` 前校验公开链接可达。

### Changed

- 版本升至 `0.9.1`；五件交付在 EGCS 3.0.2 下重跑。
- `SHARE` 的 `public.shareUrl` 以真实可访问的 123Pan 分享页作为前置条件。

## [0.9.0] - 2026-11-29

按 EGCS-3.0 交付五件：demo、bundle、CHANGELOG、SHA256SUMS 与 SHARE。

### Added

- `meta/identity.json`：作者、域名、命名空间与版权身份。
- `SHARE` 对接入口和五件发版目录。
- 组件清单增加 `slug`，根索引增加 `deliverySpec`。

### Changed

- 版本升至 `0.9.0`，交付层从两件改为五件。
- 发布文件统一使用 `EG-eglc-*` 命名。

## [0.8.0] - 2026-11-29

按 EGCS-2.0 升级为 Rust 组件 + 单文件 Web 演示的两件交付。

### Added

- `demo.html`：单文件 Web 演示，覆盖记录、查询、统计与 JSONL 导出。
- `docs/PLATFORMS.md`：七个平台的当前状态与接入差异。
- Android 优先、Web 演示优先的平台矩阵。

### Changed

- 规范级升到 `EGCS-2.0`；组件只保留 Rust crate 载体。
- 交付命名改为 `<STEM>-bundle.zip` + `<STEM>-demo.html`。
- 版本源保持 `Cargo.toml`，版本升到 `0.8.0`。

## [0.7.0] - 2026-11-28

按 EGCS-1.4 重构为单组件 Rust crate：根 `Cargo.toml` + `src/lib.rs`，发布包只交付组件源码。

### Added

- 8 条能力表：open / event / begin / diag / query / export / stats / clear。
- `schema/eglc-log.schema.json` 作为 JSONL 单行记录契约。
- `examples/minimal` 作为干净宿主的可运行接入示例。

### Changed

- crate 名改为 `eglc`，组件边界收敛为日志核心。
- 导出命名明确为宿主项目名：`<host>-<YYYYMMDD>-<HHMMSS>.jsonl`。
- 版本源统一到根 `Cargo.toml` 与 `meta/VERSION`。

## [0.6.1] - 2026-11-25

上一版组件语义修正：EGLC 只作为依赖寄生在宿主项目，日志文件名使用宿主项目名；图标用于开源仓库展示。
