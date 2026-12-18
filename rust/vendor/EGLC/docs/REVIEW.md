# EGLC 0.10.0 嵌入 Review

本次不是只读文档，而是把 `eglc` 以 path dependency 接进独立 Rust 宿主 `EGLC-Host-Lab`，在真实调用面复现问题后修回组件。宿主测试覆盖 22 项，组件单元测试 36 项，均为并行全量通过。

## 外部宿主暴露并修复的问题

| 问题 | 触发方式 | 修复 |
|---|---|---|
| `u16` 长度前缀静默截断 | action/message/file 超过 65,535 字节 | 写入前统一 `validate_record`，返回 `InvalidInput`；不再产生读取器拒绝的半截帧 |
| 超大 fields 写出损坏帧 | 单条 payload 超过 4 MiB | 写入前校验总 payload，超限拒绝 |
| 非法 JSON 进入导出 | `{"a":1,}` 括号配平但语法非法 | `looks_like_object` 改为完整顶层扫描，非法对象包装成 `_raw` |
| 同秒导出互相覆盖 | 同一秒连续调用 `export_default` | 文件名冲突时追加递增后缀 |
| 禁用事件仍写 end | `enable_event=false` 后 `finish` / drop | `Op` 记住是否实际写过 start，未写就不补 end |
| panic unwind 留下孤儿 start | panic 时 `Op` drop | drop 在 unwind 中仍补 end，panic hook 先收尾再落 fatal |
| log bridge 丢 error | `min_diag_level=info` 下 `log::error!` | 按 `log::Level` 映射，不再直接比较原始级别数字 |
| `max_file_bytes` 被抬高 | 配置 8 KiB | 允许低至 4 KiB，按剩余空间 flush |
| 重开目录不立即清理 | 已有目录 + 新保留策略 | `Writer::new` 打开即执行 prune |

## 从 GestureEVO 迁移的设计

参考 `LumiaGG/GestureEVO` 的 `diagnostics/`：`AppLogger.kt` 的单线程有界队列、`LogStore.kt` 的分段与总预算、`ProblemSessions.kt` 的会话关联、`LogArchive.kt` 的 support archive、`LogErrors.kt` 的稳定错误分类、`LogPrivacy` 的字段白名单。只迁移平台无关部分，Android 生命周期与 UI 不进入 Rust 核心。

| GestureEVO 做法 | EGLC 0.10.0 落点 |
|---|---|
| `ArrayBlockingQueue(512)` + 单写线程 | `Config.queue_capacity > 0` 启用 `sink::AsyncSink`；默认 0 保持同步，避免审计事件被异步队列静默丢弃 |
| 丢弃数、写失败、最后失败原因 | `Core::health() -> Health`，含 `queued` / `dropped` / `failed_writes` / `last_failure` |
| 问题会话 id 关联日志 | `Core::start_session` + `Session` 线程守卫 + `Record.session` + `Query.session` |
| 独立 crash store | `crash::CrashWriter`，`*-crash-*.lgc` 独立文件与锁，仍用同一 LGC1 帧 |
| 字段白名单 | `eglc::privacy::filter_fields`，按宿主允许的 key 保留顶层字段 |
| 异常只记类型 | `Core::diag_error` + `error_reason`，只写 `permission_denied` / `timed_out` 等稳定分类 |
| 单文件、总量、天数三重保留 | `max_file_bytes` + `max_total_bytes` + `max_files` + `max_age_days`，打开即 prune |
| 导出前固定快照 | `export` 先 flush、按固定文件集合读取并写新文件；同秒冲突不覆盖 |
| support archive 的 environment/scope | `Core::export_bundle` 输出 `logs.jsonl` / `environment.txt` / `scope.txt`，不引入 zip 依赖 |

## 明确边界

- 异步队列是 opt-in；队列满时 `event` 返回 `Ok`，丢弃只体现在 `health().dropped`，宿主必须接受这个语义。
- `Session` 是线程本地守卫，不能跨线程移动；跨线程任务要在目标线程重新 `start_session`。
- `filter_fields` 是 key 白名单，不是自动脱敏器；不会自动套用到 `event` / `diag`。
- `export_bundle` 产出目录，不是 zip；压缩由宿主或发布流程完成。
- `max_total_bytes` 按最旧分段删除，可能一次删掉整段，不保证精确到单条记录。
