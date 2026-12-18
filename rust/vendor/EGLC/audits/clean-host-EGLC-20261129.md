# 干净宿主验证 · EGLC 0.8.0

- 日期：2026-11-29
- 组件：`EGLC`（`eglc` crate，0.8.0）
- 宿主：临时干净 Rust crate `eglc-clean-host-080`
- 方法：宿主只添加 path dependency 指向组件根，调用 `Core::open`、`event`、`query`、`export_default`
- 结果：`cargo run` 通过；查询 1 条；导出 `CleanHost-20261129-*.jsonl`
- 结论：组件源码包可独立接入；本次不是未接触上下文的 agent 盲测，因此不标 L2
