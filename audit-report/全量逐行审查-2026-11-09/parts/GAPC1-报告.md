# GAPC1 低代码编辑器前端 + API 契约测试 逐行审查报告（L1）

> 审查范围：apps/admin/src/v2/views/nav-config/、apps/admin/src/v2/views/page-editor-v3/、packages/api-contract/（events + tests + src + config），45 文件 / 8,814 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要

- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 2；A 2 / B 0 / C 0
- 一句话判断：本切片全部为前端 UI 组件 + 契约测试 + 事件定义 YAML，无业务资金/订单状态逻辑，静态层面无阻断上线缺陷；2 处 P3 注释错误可顺手修。

## 2. 最致命的 3 条

本切片无 P0/P1 级问题。以下为仅有的 2 条 P3：

1. [GAPC1-P3-001] packages/api-contract/tests/contract.spec.ts:1683-1684 重复注释行（审批侧栏角标出现两次，内容完全相同）
2. [GAPC1-P3-002] packages/api-contract/tests/contract.spec.ts:976-977 同一端点连续注释两次（download-url 与 audit-url 文案混淆）

## 3. 逻辑正确性判读

### 3.1 状态机
本切片不含后端状态机。前端 page-editor-v3 内部的节点选择/拖拽/面板状态均为编辑器本地 UI 状态，不涉及业务订单状态。

### 3.2 并发/幂等/事务
本切片无后端事务。前端预览消息守卫（preview-message-guard.ts:38行）通过 origin 白名单 + 消息类型白名单过滤 postMessage 消息，设计合理。

### 3.3 金额账务
本切片无金额计算逻辑。事件 YAML 中 money.yaml 声明 durable-required + manual ack + 无 TTL，与 contract.spec.ts:1803-1810 的断言一致。

### 3.4 租户与越权
本切片无越权风险点。contract.spec.ts:1240-1255 断言所有 requestBody 不含 schoolId 字段；事件信封（contract.spec.ts:1821）同样不含 schoolId。

### 3.5 失败态与降级
fallback-canvas.ts 实现了低代码页面渲染失败时的降级画布，与页面 schema 中的 fallback 字段对应（page-schema-v3.spec.ts:84 测试）。

### 3.6 契约一致性
contract.spec.ts 是整个 API 契约的核心守卫测试，覆盖：
- 路由表与 openapi.yaml 双向一致（477 操作，209 管理端，254 写操作）
- 游标分页信封格式（items/nextCursor/hasMore）
- 幂等键声明（required + 格式正则 + 封闭例外清单）
- 错误信封（ApiErrorEnvelope 7 字段 + 错误码目录双向一致）
- 事件目录与 Java EventKind 对齐（38 事件，5 个事件文件）
- 金额字段一律 integer minor + currency（封闭豁免清单）
- 时间字段一律 RFC3339 date-time

### 3.7 可观测性
本切片为测试与定义文件，不涉及运行时可观测性。

## 4. 功能完备性缺口

本切片为低代码编辑器前端 + 契约测试基础设施，不直接面向 C 端业务用户。无上线前必须补齐的功能缺口。

## 5. findings 明细

### GAPC1-P3-001（A = 技术缺陷可直接修）
- 位置：packages/api-contract/tests/contract.spec.ts:1683-1684
- 问题：两行注释完全相同——「// 2026-10-31 审批侧栏角标 +1（GET /admin/approvals/summary），185 → 186。」连续出现两次。
- 影响：不影响测试执行，但误导维护者。
- 建议：删除其中一行。
- 处置：A

### GAPC1-P3-002（A = 技术缺陷可直接修）
- 位置：packages/api-contract/tests/contract.spec.ts:976-977
- 问题：两行注释都写「素材预览签名地址：+1 GET /admin/media/{mediaId}/download-url」，但 ROUTE_TABLE 实际有 download-url（第 423 行）和 audit-url（第 425 行）两个端点。第 977 行应为 audit-url 的注释，文案复制粘贴错误。
- 影响：注释历史与实际端点对应关系错位。
- 建议：将第 977 行注释改为 audit-url 端点描述。
- 处置：A

## 6. 覆盖账本摘要

45 文件全部完整读至末行。其中 2 个文件（generated-sync.spec.ts、tsconfig.json）因前批 start 值已超过文件总行数，本批无需续读，状态标记为「完整读」。详见 GAPC1-ledger.csv。

## 7. 旧结论复核

本切片为新增审查范围，无旧结论需要复核。

## 8. 死代码与半成品清单

本切片全部为测试文件、UI 组件、事件定义和契约定义，均有明确调用方：
- page-editor-v3/* 被 admin 路由引用
- api-contract/tests/* 被 vitest 运行
- api-contract/events/*.yaml 被 contract.spec.ts 消费
- nav-config/* 被 admin 路由引用

无死代码。

## 9. 本次审不出结论的问题

1. 前端 UI 组件（ColorPicker/SizeInput/FontControls/FallbackNode 等）的交互行为需真机验证——弱网、重复点击、拖拽边界等只能在运行时确认。
2. 低代码页面渲染的端到端正确性需起服务连 compose 实测。
3. 事件 YAML 的实际投递可靠性需 RabbitMQ 集群验证（本切片只审契约定义）。

## 10. 自检

抽 3 条 finding 回读核对行号：
1. GAPC1-P3-001 → contract.spec.ts:1683-1684，回读确认两行内容完全相同 ✓
2. GAPC1-P3-002 → contract.spec.ts:976-977，回读确认两行都写 download-url，但 ROUTE_TABLE 有 download-url 和 audit-url 两个端点 ✓
3. ledger 文件数 = 45，与清单 GAPC1.txt 行数 = 45 一致 ✓

确认无「读目录当读文件」——每个文件均通过 Read 工具实际读取内容。
