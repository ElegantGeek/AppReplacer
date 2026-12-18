# 干净宿主验证 · EGLC 0.7.0

- 日期：2026-11-28
- 组件：`EGLC`（`eglc` crate，0.7.0）
- 宿主：临时干净 Rust crate `eglc-clean-host`
- 输入：组件目录路径、`docs/API.md`、`examples/minimal/`
- 方法：宿主只添加 path dependency 指向本组件，不在宿主里复制实现；调用 `Core::open`、`event`、`query`、`export_default`
- 结果：`cargo build` 通过；`query=1`；导出 `clean-host-logs/exports/CleanHost-20261128-160247.jsonl`，`export_count=1`
- 结论：组件可以只靠源码仓接入；本次是干净宿主验证，不是未接触上下文的 agent 盲测，因此不标 L2
