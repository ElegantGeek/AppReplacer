# EGLC 0.9.0 五件交付记录

- 日期：2026-11-29
- 规范：EGCS-3.0
- 组件：EGLC / `eglc` / 0.9.0 / `rust-crate`
- 发布目录：`EGLC/dist/0.9.0/`

## 五件

1. `EG-eglc-demo-v0.9.0.html`
2. `EG-eglc-bundle-v0.9.0.zip`
3. `EG-eglc-CHANGELOG-v0.9.0.md`
4. `EG-eglc-SHA256SUMS-v0.9.0.txt`
5. `EG-eglc-SHARE-v0.9.0.json`

## 结果

- `egcs check`：19 PASS / 0 FAIL / 0 WARN / 2 REVIEW，L1
- `cargo test`：22 passed
- `egcs verify dist/0.9.0`：五件校验通过
- 干净宿主：`query=1`，`export_count=1`
- Web demo：页面显示 `EGLC 0.9.0`，导出 `EGLC-Demo-20261129-161938.jsonl`，239 字节
- 123Pan WebDAV：`EGLC/versions/0.9.0` 五件已上传，回读 SHA-256 与字节数一致
- 公开分享页：`https://1817773289.share.123pan.cn/123pan/vzovjv-nT5bh?pwd=geek#`
- L2 盲测：未执行；L1 结论来自结构与构建，不把干净宿主记录当作盲测
