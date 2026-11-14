# GAPB1 审查报告

- 批次：GAPB1
- 模块：admin（apps/admin/src/v2/views/）
- 文件数：37
- 清单行数：8,656
- reviewer：GAP@wave1
- 审查日期：2026-11-09

## 读取完成情况

37/37 文件全部读到末行。其中 6 个补缺文件（approvals/index.vue、dashboard/index.vue、errand/sla-tasks.vue、errand/zones.vue、operational-reports/index.vue、overview/index.vue）清单预期剩余 1 行，但实际文件已在 start 行结束（文件比清单预期短 1 行），无需额外补读。errand/index.vue 补缺 1208–1217（10 行）已读完。nav-config/index.vue 实际 1026 行（清单记 973 行），已全量读到末行。page-editor-v3/index.spec.ts 实际 2036 行，分两段读完。

## 发现汇总

| 编号 | 严重度 | 位置 | 概述 |
|------|--------|------|------|
| F1 | minor | nav-config/index.vue:386 | `_canSave` computed 定义后未被模板或脚本引用，死代码 |
| F2 | trivial | page-editor-v3/index.spec.ts:1693-1696 | 注释写"注册表共 45 个组件"，断言期望 46，注释过期 |
| F3 | low | nav-config/index.vue:748 | MinIO 预签 PUT 未设 Content-Type 头，若服务端按 Content-Type 签名则会 SignatureDoesNotMatch |
| F4 | trivial | nav-config/index.vue:576 | 素材库分页追加无去重，若上传期间游标偏移会渲染重复项 |

## 回读抽查（3 条）

1. nav-config/index.vue:386 — 确认 `_canSave` 在模板中无 `:disabled="_canSave"` 或其他引用，save() 函数内部自行校验。
2. page-editor-v3/index.spec.ts:1696 — 确认 `expect(visibleItems()).toHaveLength(46)` 与上方注释"45 项"不一致。
3. nav-config/index.vue:748 — 确认 `fetch(media.uploadUrl, { method: 'PUT', body: file })` 无 headers 字段，测试 index.spec.ts:1623 同步确认。
