# EGLC 0.10.0 嵌入 Review

- 宿主：`EGLC-Host-Lab`，path dependency 接 `eglc`，22 项测试并行通过。
- 组件：36 项单元测试 + clippy `-D warnings` 通过。
- 修复：u16 截断、超大 payload、非法 JSON、同秒导出覆盖、禁用事件 end、panic 孤儿 start、log bridge 级别、4 KiB 分段、重开保留策略。
- 迁移：GestureEVO 的异步队列、健康计数、问题会话、独立 crash、字段白名单、错误分类、总预算、support bundle。
- 详情：`docs/REVIEW.md`。
