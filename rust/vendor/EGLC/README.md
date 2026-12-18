# EGLC · Elegant Geek Log Core

<p align="center"><img src="assets/brand/eglc-icon-192.png" width="112" alt="EGLC logo"></p>

**EGLC** 是一个可嵌入宿主项目的 Rust 日志组件：审计事件 + 诊断日志、分段存储、查询、统计和 JSONL 导出。核心提供线程本地会话、隐私字段白名单、健康计数、独立崩溃写入，以及可选的异步写入队列。

EGLC 作为宿主项目的依赖；`Config.dir`、`app_id`、进程标签、保留策略和导出目录都由宿主决定。

## 给 AI

先读 `index.json`，再读 `meta/AGENTS.md`；接入必问项在 `docs/ADOPT.md`，平台状态在 `docs/PLATFORMS.md`，最小示例在 `examples/minimal/`，Web 演示是根目录 `demo.html`。

## 快速开始

```toml
[dependencies]
eglc = { path = "vendor/EGLC" }
```

```rust
use eglc::{Config, Core, Phase, Query};

let core = Core::open(Config {
    dir: "logs".into(),
    app_id: "my_app".into(),
    ..Config::default()
})?;
core.event("app.start", Phase::Start, "cold start", r#"{"version":"0.13.0"}"#)?;
let (path, count) = core.export_default(&Query::default(), "MyApp")?;
println!("{count} records -> {}", path.display());
# Ok::<(), std::io::Error>(())
```

导出文件是 JSON 日志：`logs/exports/<项目名>-<YYYYMMDD>-<HHMMSS>.jsonl`（JSON Lines，每行一个 JSON 对象，不是 TXT）。
项目名由宿主传入，不能写死 `EGLC`；同一秒重复导出会追加 `-2`，不覆盖。

`Config.queue_capacity` 默认 `0`（同步写入，审计事件不会被队列静默丢弃）。需要把磁盘 I/O 移出 UI 线程时设置正数，并用 `Core::health()` 查看队列深度、丢弃和写失败。

## 五件交付

每个版本交付 `demo`、`bundle`、`CHANGELOG`、`GUIDE`、`SHA256SUMS`；`GUIDE` 是 EGM / EGH 的机器入口，统一使用 `EG-eglc-*` 命名。

## Web 演示

`demo.html` 是单文件 Web 演示，覆盖记录、查询、统计与 JSONL 导出；浏览器直接打开即可，EGH 可直接展示。

Demo 是能力展示，不是宿主接入清单：宿主按 `docs/ADOPT.md` 的分层从最小接入开始，按真实需求增加 query、session、health、support bundle 等能力。

## MCP（可选）

`mcp` feature 提供的是一组日志接口，MCP 只是承载通道：`triage` / `query_logs` / `sessions` / `stats` / `share_logs`。`share_logs` 默认把日志作为 JSONL 文本直接返回，不用找文件。已经有 MCP 的客户端直接接这组接口，不需要另装一套 MCP；`eglc-mcp` 只是把日志目录映射成接口的本地进程。

```bash
cargo build --features mcp --bin eglc-mcp
./target/debug/eglc-mcp --dir /path/to/logs
./target/debug/eglc-mcp connect --dir /path/to/logs   # 一键接入：Claude Code / Cursor / VS Code / JSON
```

默认不编译，不需要这个能力就不启用。接口定义、客户端配置与边界见 `docs/MCP.md`。

## 平台

Android 与 Web 当前 supported；iOS、HarmonyOS、Windows、macOS、Linux 按 `docs/PLATFORMS.md` 列 source-only，后续迭代。

## 能力

| 能力 | 入口 |
|---|---|
| open | `eglc::Core::open` |
| event | `eglc::Core::event` |
| begin | `eglc::Core::begin` |
| diag | `eglc::Core::diag` |
| query | `eglc::Core::query` |
| export | `eglc::Core::export_default` |
| stats | `eglc::Core::stats` / `eglc::Core::health` |
| session | `eglc::Core::start_session` |
| support | `eglc::Core::export_bundle` |
| clear | `eglc::Core::clear` |
| mcp | `eglc::mcp::serve_stdio`（feature `mcp`） |

## 构建

```bash
cargo build
cargo test
cargo build --features mcp --bin eglc-mcp
cargo run --manifest-path examples/minimal/Cargo.toml
egcs check .
egcs deliver . --out dist --share-url <公开链接>
egcs verify dist
```

## 目录

```text
index.json             根资源地图
Cargo.toml             Rust crate 与版本源
src/                   组件实现
meta/                 AGENTS、README、清单、版本、许可证
docs/                 API、接入、事件规范、格式
examples/minimal/     最小宿主
demo.html            单文件 Web 演示
schema/               JSONL 记录 Schema
assets/brand/         README / 开源仓库图标
```
