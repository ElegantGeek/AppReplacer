# EGLC · Elegant Geek Log Core

<p align="center"><img src="../assets/brand/eglc-icon-192.png" width="96" alt="EGLC logo"></p>

可嵌入宿主项目的 Rust 日志组件：审计事件 + 诊断日志、分段存储、查询、统计和 JSONL 导出；含会话关联、隐私白名单、健康计数、独立崩溃写入与可选异步队列。

## 给 AI

先读根目录 `index.json`，再读 `meta/AGENTS.md`，按 `ai.readOrder` 读完。

## 给宿主

- 根索引：`index.json`
- 载体：`rust-crate`
- 能力表：`meta/EGLC.component.json`
- Rust 入口：`Cargo.toml` / `src/lib.rs`
- 最小示例：`examples/minimal/`
- Web 演示：`demo.html`
- 身份：`meta/identity.json`
- 平台矩阵：`docs/PLATFORMS.md`
- 接入必问项：`docs/ADOPT.md`
- MCP（可选）：`docs/MCP.md`
- 默认导出：`<Config.dir>/exports/<项目名>-<YYYYMMDD>-<HHMMSS>.jsonl`（JSON Lines，不是 TXT）
- support bundle：`Core::export_bundle` 生成 `logs.jsonl` / `environment.txt` / `scope.txt`

## 版本

`0.13.0`

## 五件交付

`demo`、`bundle`、`CHANGELOG`、`GUIDE`、`SHA256SUMS`；发布目录用 `EG-eglc-*` 命名，`GUIDE` 是 EGM / EGH 的机器入口。

## 构建

```bash
cargo build
cargo test
cargo run --manifest-path examples/minimal/Cargo.toml
egcs check .
egcs deliver . --out dist --share-url <公开链接>
egcs verify dist
```
