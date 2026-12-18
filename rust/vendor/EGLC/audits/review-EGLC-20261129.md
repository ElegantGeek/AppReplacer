# EGLC 0.8.0 人工评审记录

## E-08 接入必问项

`docs/ADOPT.md` 覆盖并一次问完：

1. 宿主项目名（用于 `Config.app_id` 与导出文件名）
2. 宿主平台（Android / Web / 其他；平台差异见 `docs/PLATFORMS.md`）
3. 宿主日志目录（`Config.dir`；Android 使用应用私有文件目录）
4. 宿主版本字段
5. 诊断流、最低诊断级别和保留天数
6. 导出目录
7. 组件来源（本地路径或仓库链接）

缺值时写明降级行为，并要求 AI 向用户补问；不让 AI 猜宿主名、目录、平台或链接。

结果：PASS。

## D-04 发版命名

本版两件：

- `EGLC-Elegant-Geek-Log-Core-v0.8.0-bundle.zip`
- `EGLC-Elegant-Geek-Log-Core-v0.8.0-demo.html`

发布层日志 `CHANGELOG-0.8.0.md` 与校验单 `SHA256SUMS-0.8.0.txt` 由 EGR 生成；本地按同名校验。

结果：PASS。
