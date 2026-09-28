# 飞鸽校园跑腿履约 V4 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task. Every task uses checkbox tracking, test-first development, an independent verification record, and an independent commit.

**Goal:** 在不砍掉现有商业能力的前提下，把校园跑腿升级为真实手机号、强制定位、阶段化照片证据、四位收货码、用户待确认、可配置自动完结、后台救援和可审计用户档案的一体化履约系统；论坛和二手闲置继续使用站内 IM，跑腿永远不创建站内 IM 会话。

**Architecture:** 后端状态机是唯一事实源。订单创建时冻结照片、定位、手机号、收货码、自动完结和证据保留策略；后续配置变化只影响新订单。所有状态变更在事务内完成并使用幂等键、期望状态/CAS 和不可变事实记录；通知、媒体处理、定位摘要和自动完结通过持久化 outbox/job 并以至少一次投递、幂等消费实现。前端只呈现服务端状态，后台所有敏感动作均经过权限、原因、学校租户隔离和审计。

**Tech Stack:** Java 21、Spring Boot 3.5、jOOQ、Flyway、MySQL 8.4、Redis 7.4、RabbitMQ 3.13；Taro 4.2、Vue 3、TypeScript；Vue 3、Element Plus、Vite；OpenAPI、生成 TypeScript 类型、JUnit、Vitest、契约测试、Docker Compose staging、Prometheus/Grafana/Alertmanager。

## Global Constraints

- 只实现 V2：后端只改 `server-v2`，小程序只改 `apps/mini-program/src/v2`，管理后台只改 `apps/admin/src/v2`；业务 API 只能使用 `/api/v2/**`。
- 不恢复 V1 路由、双写、影子流量、旧后端回切、旧迁移、旧部署入口或兼容性旁路。
- tenant/school scope 必须来自可信身份上下文；请求体、查询参数、路径参数不能成为租户授权来源。
- 金额使用现有 `Money`/`BigDecimal`；支付、退款、赔付、结算、提现和对账必须有事务、幂等、唯一约束及并发测试。
- 真实手机号只给有资格的订单参与方；跑腿不提供站内 IM。订单完成后按订单快照隐藏手机号；管理员查看、复制、拨打和导出都必须权限控制、原因必填、审计并隔离学校租户。
- 骑手接单必须同意定位采集并完成首次有效位置上报；定位不可被后台关闭。网络中断、过期、跳点和 provider 未配置必须真实展示异常，不能伪装成功。
- 取货照片和送达照片按服务类型配置 `REQUIRED`、`OPTIONAL`、`DISABLED`；订单创建时冻结策略；媒体未完成、审核失败或归属不明不能被视为合格证据。
- 四位收货码只保存安全哈希；骑手不能查看原码；管理员不能查看原码，只能人工核验、重置或人工完结并留下审计。
- 默认送达待确认 48 小时；用户有异议立即阻断自动完结；自动完结使用独立完成方式并永久保留；售后争议不改写原完成事实。
- 新 API 必须同步 `packages/api-contract/openapi.yaml`、生成类型、前后端调用和契约测试；新数据库变更必须同时提供 `V*` 和 `U*`。
- 不覆盖、回滚、删除当前工作区与本任务无关的改动；不提交真实手机号、生产数据、真实位置、密钥、token、原始媒体或构建产物。

## 1. 已冻结的产品边界与不可违反的业务不变量

### 1.1 三个业务模块的通信边界

| 模块 | 通信能力 | 规则 |
|---|---|---|
| 论坛 | 站内 IM | 保持现有能力，不得被跑腿改造影响 |
| 二手闲置 | 站内 IM | 保持现有能力，不得被跑腿改造影响 |
| 校园跑腿 | 真实手机号 | 只能电话；不创建、不展示、不恢复站内 IM 会话 |

### 1.2 履约主状态

```text
UNPAID
  -> PAID
  -> ACCEPTED
  -> PICKED_UP
  -> DELIVERED_AWAITING_CONFIRMATION
  -> COMPLETED_MANUAL | COMPLETED_AUTO | COMPLETED_ADMIN
```

并行异常状态：`CANCELLED`、`DISPUTED`、`POST_COMPLETION_DISPUTE`。异常状态不能通过普通骑手按钮跳过；任何人工操作必须使用专用后台接口并记录操作者、原因、证据和前置状态。

### 1.3 完成方式不可变

| 展示标签 | 存储完成方式 | 触发人 | 是否允许后续改写 |
|---|---|---|---|
| 骑手收货码完成 | `RIDER_RECEIPT_CODE` | 骑手 | 不允许 |
| 系统自动完结 | `SYSTEM_AUTO_CONFIRM` | 系统 job | 不允许 |
| 管理员人工完结 | `ADMIN_MANUAL` | 授权管理员 | 不允许 |

售后只增加争议状态、责任结论、退款/赔付事实，不把自动完结改成手动完成。

### 1.4 自动完结资格

订单只有同时满足以下条件才可自动完结：处于 `DELIVERED_AWAITING_CONFIRMATION`；当前时间达到服务端计算的截止时间；用户没有异议；订单风险为 `LOW` 或经过明确的风险豁免校验；取货和送达证据满足订单快照；定位没有未处理异常；不存在退款、仲裁、丢失、损坏、责任未判定、人工 hold、待救援、待客服处理；自动完结 job 获得合法 lease。任一条件失败都写入明确 `auto_completion_block_reason`，并进入后台队列。

## 2. 工程执行与缺陷处理协议

### 2.1 每个任务的固定循环

1. 先写能复现需求或旧缺陷的最小失败测试。
2. 只运行该测试，保存失败输出。
3. 查明失败位于领域、授权、事务、持久化、契约、前端或环境边界。
4. 实现最小安全修复；若现有类混合多个职责，先用表征测试保护现状，再在同一任务内拆分。
5. 再运行聚焦测试、受影响模块测试、契约/迁移门禁。
6. `git diff --check`，检查敏感字段、租户谓词、错误码、审计和幂等。
7. 保存当前运行证据后独立提交。

### 2.2 遇到 bug 的立即修复规则

- 测试失败、编译失败、迁移失败、契约不一致、运行时异常、页面假成功、跨租户访问、重复扣款、状态错乱、隐私泄漏均视为当前任务阻断项。
- 不允许先堆更多功能再处理；先增加回归测试，再修复责任边界，再从聚焦测试跑到全量门禁。
- 同一缺陷第二次出现时，必须扩大测试层级并检查抽象是否错误；第三次出现时必须进行相关模块重构，而不是继续添加条件分支。
- 生产或 staging 缺陷必须有：事件时间线、脱敏请求/响应、影响范围、临时止损、永久修复、回归测试、恢复验证和发布决定。

### 2.3 兼容性问题的直接重构规则

- 先列出旧接口调用者、序列化字段、数据库列、定时任务、报表、监控和前端页面。
- 能兼容时保留 V2 现有字段语义，新增可选字段并完成所有消费者迁移。
- 不能兼容时不在前端加隐藏分支；必须在 `/api/v2/**` 明确变更契约，迁移所有调用者、测试和文档，并删除旧逻辑。
- 状态机、授权、持久化、通知或敏感数据混在一个类时，使用表征测试锁住现有正确行为，再拆为小服务；重构与行为变更分开提交。
- 不使用“兼容旧数据所以放宽校验”的方式掩盖脏数据；旧数据必须通过一次性受控迁移标记缺口，并由后台队列处理。

## 3. 统一类型、错误码和时间规则

以下值在 SQL、Java、OpenAPI、TypeScript、事件、指标、审计和测试中必须完全一致：

| 概念 | 允许值 |
|---|---|
| 状态 | `UNPAID`、`PAID`、`ACCEPTED`、`PICKED_UP`、`DELIVERED_AWAITING_CONFIRMATION`、`COMPLETED_MANUAL`、`COMPLETED_AUTO`、`COMPLETED_ADMIN`、`CANCELLED`、`DISPUTED`、`POST_COMPLETION_DISPUTE` |
| 完成方式 | `RIDER_RECEIPT_CODE`、`SYSTEM_AUTO_CONFIRM`、`ADMIN_MANUAL` |
| 证据阶段 | `PICKUP`、`DELIVERY` |
| 证据策略 | `REQUIRED`、`OPTIONAL`、`DISABLED` |
| 证据状态 | `PENDING`、`ACCEPTED`、`REJECTED`、`MISSING`、`EXPIRED` |
| 定位状态 | `CONSENT_REQUIRED`、`ACTIVE`、`STALE`、`JUMP_DETECTED`、`NETWORK_UNAVAILABLE`、`STOPPED` |
| 风险等级 | `LOW`、`MEDIUM`、`HIGH`、`CRITICAL` |
| 自动完结阻断 | `NONE`、`HIGH_RISK`、`EVIDENCE_INCOMPLETE`、`LOCATION_ANOMALY`、`USER_DISPUTE`、`REFUND_PENDING`、`ARBITRATION_PENDING`、`LOST_OR_DAMAGED`、`RESPONSIBILITY_UNRESOLVED`、`CONTACT_FAILURE`、`MANUAL_HOLD` |
| 用户异议 | `NONE`、`OPEN`、`RESOLVED`、`REJECTED` |
| job 状态 | `PENDING`、`RUNNING`、`SUCCEEDED`、`RETRYABLE`、`DEAD_LETTER`、`CANCELLED` |

所有错误响应必须包含稳定 `code`、用户可理解 `message`、可定位 `requestId` 和服务端 `occurredAt`；不能把 Java 异常名、数据库错误、手机号或内部路径返回给客户端。

时间统一保存 UTC；用户端显示学校时区下的具体截止日期和倒计时；倒计时以服务端 `deadline` 和 `serverNow` 计算，不能用设备本地时间决定能否完结。

## 4. 文件职责总表

| 区域 | 当前/计划文件 | 责任 |
|---|---|---|
| 领域 | `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java`、`ErrandOrderState.java` | 不变量、状态转换、完成事实不可变 |
| 应用 | `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandApplicationService.java` | 用例编排、授权、事务边界、幂等 |
| 端口 | `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/port/ErrandOrderRepository.java`、`AuditTrailPort.java` | 明确输入输出，不泄漏 jOOQ 记录 |
| 基础设施 | `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandOrderRepository.java` | SQL、映射、CAS、游标分页、租户谓词 |
| Web | `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandOrderController.java` | DTO 校验、可信身份、错误码映射 |
| 合约 | `packages/api-contract/openapi.yaml` | HTTP 输入输出、枚举、错误、幂等头和示例 |
| 小程序 | `apps/mini-program/src/v2/pages/errand-order/index.vue` 及其 spec/config | 用户与骑手状态、证据、定位和失败态 |
| 后台 | `apps/admin/src/v2/api/admin.ts`、`apps/admin/src/v2/views/**`、`apps/admin/src/router/index.ts` | 列表、详情、配置、救援、用户档案和能力控制 |
| 迁移 | `server-v2/feige-bootstrap/src/main/resources/db/migration/` 与 `rollback/` | V2 schema 前进/回滚 |

计划快照显示当前迁移最高为 `V36__feedback_reply_and_submission_idempotency.sql`，工程师创建迁移前必须再次读取目录；若未变化，下一版本为 `V37__errand_v4_fulfillment.sql` 与 `U37__errand_v4_fulfillment.sql`，不能直接假设版本号未被其他任务占用。

## 5. Phase 0 — 评审、盘点和需求基线

### Task 0.1 — 建立只读代码盘点和变更地图

**Files:**
- Create: `docs/operations/ERRAND-V4-CODEBASE-INVENTORY.md`
- Test/evidence: `audit-evidence/errand-v4/T0.1-*`

**Interfaces:**
- Consumes: 当前 V2 源码、OpenAPI、迁移目录、测试、`AGENTS.md`、V4 设计稿。
- Produces: 当前接口表、状态表、数据库表/字段表、调用者清单、兼容性决策和文件变更地图。

- [ ] **Step 1 — 盘点接口和调用者。** 逐项记录 `GET/POST /api/v2/errand/**`、controller、application service、repository、OpenAPI schema、小程序调用点、后台调用点、契约测试和权限 capability；每个接口只出现一次。
- [ ] **Step 2 — 盘点数据和任务。** 记录订单、支付、退款、结算、媒体、通知、审计、outbox、job、用户手机号、学校租户、定位相关表和当前 migration 最高版本。
- [ ] **Step 3 — 盘点风险。** 至少记录：现有 complete 无 body、现有 pickup/deliver 的 `proofMediaIds` 语义、旧数据没有快照、旧订单没有收货码、旧客户端可能发送空字段、现有媒体 URL 过期、消息重复和页面重复点击。
- [ ] **Step 4 — 验证盘点。** 运行 `rg -n "errand|Errand|/api/v2/errand" packages/api-contract server-v2 apps/mini-program/src/v2 apps/admin/src/v2`，对照文件清单逐项勾选；漏项必须补齐后才能进入 Task 0.2。
- [ ] **Step 5 — 记录证据并提交。** 运行 `git diff --check`，保存命令输出，提交 `docs: inventory errand v4 implementation surface`。

### Task 0.2 — PM/运营/客服/财务/风控/隐私/技术联合冻结

**Files:**
- Modify: `docs/superpowers/specs/2026-09-29-errand-blueprint-v4-design.md`
- Create: `docs/operations/ERRAND-V4-RELEASE-BASELINE.md`
- Create: `docs/operations/ERRAND-V4-RESCUE-RUNBOOK.md`

**冻结附件（缺一不可）：** 状态机及异常图、角色权限矩阵、手机号生命周期、定位生命周期、证据生命周期、收货码生命周期、自动完结/异议/售后规则、SLA/超时责任和赔付矩阵、风险/禁运/豁免清单、后台配置字典、通知模板/重试/免打扰规则、指标/告警/救援 Runbook、端到端验收用例、发布阻断清单。

- [ ] **Step 1 — 固定默认值。** 默认手机号完成后继续展示 30 分钟；普通取货和送达照片各 1 张；贵重/证件/钥匙类各 2 张；自动完结后售后 7 天；收货码错误 5 次锁定；定位间隔 30 秒；定位过期 3 分钟；证据保留 180 天。所有值必须写范围、单位、租户级别、服务类型级别、是否影响历史订单。
- [ ] **Step 2 — 固定配置依赖。** `DISABLED` 时不得要求最少张数；现场拍摄开启时必须有相机和位置元数据；自动完结时限不能小于 1 小时或大于 30 天；手机号隐藏窗口不能超过 24 小时；证据保留不能短于售后、仲裁、对账中最长期限；错误上限不得小于 3 且不得大于 10。
- [ ] **Step 3 — 固定权限。** 用户只能提出异议和查看合格证据；骑手只能读取自己订单联系方式、上传自己订单证据、上报自己位置和提交收货码；客服可创建联系记录和售后任务；运营可改配置但不能读取收货码；财务可看资金事实；安全管理员可看审计；超级管理员也不能读收货码原文。
- [ ] **Step 4 — 联合签字。** 未签字规则不能写入前端常量；前端只消费服务端返回的配置/状态；任何临时规则都必须进入版本化变更记录。
- [ ] **Step 5 — 验证。** 使用 `rg -n "TBD|适当处理|以后再说" docs/superpowers/specs/2026-09-29-errand-blueprint-v4-design.md docs/operations/ERRAND-V4-*.md`，预期无命中；运行 `git diff --check` 后提交 `docs: freeze errand v4 product baseline`。

## 6. Phase 1 — 数据模型、迁移和领域不变量

### Task 1.1 — 领域状态机表征测试和重构

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrderState.java`
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandFulfillmentTransitionPolicy.java`
- Test: `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/ErrandOrderStateMachineTest.java`

**Interfaces:**
- Consumes: 当前状态、角色、支付事实、定位同意、首次有效定位、证据评估、异议、风险和 expected version。
- Produces: typed transition decision with `allowed`, `reasonCode`, `from`, `to`, `completionMethod` and `requiresAudit`。

- [ ] **Step 1 — 写红测试。** 覆盖全部合法链路、禁止跳过支付/接单/取货/送达、终态不可重复完成、不同学校访问拒绝、完成方式不可覆盖、异议阻断自动完结、管理员人工完结必须有 capability 和 reason。
- [ ] **Step 2 — 运行红测试。** `cd server-v2; mvn -B -ntp -pl feige-commerce -am -Dtest=ErrandOrderStateMachineTest test`；预期新规则尚不存在或暴露现有转换漏洞。
- [ ] **Step 3 — 最小实现。** 状态转换只依赖传入的不可变上下文，不访问 repository、媒体、定位或通知；所有拒绝使用稳定 reason code。
- [ ] **Step 4 — 重跑。** 先跑测试类，再跑 `mvn -B -ntp -pl feige-commerce -am test`；失败必须按 2.2 规则立即修复。
- [ ] **Step 5 — 提交。** `git commit -m "refactor: make errand transitions explicit"`。

### Task 1.2 — Flyway 数据结构和安全索引

**Files:**
- Create: `server-v2/feige-bootstrap/src/main/resources/db/migration/V37__errand_v4_fulfillment.sql`（创建前重新确认实际版本）
- Create: `server-v2/feige-bootstrap/src/main/resources/db/migration/rollback/U37__errand_v4_fulfillment.sql`
- Modify: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/commerce/JooqErrandOrderRepository.java`
- Test: `server-v2/feige-bootstrap/src/test/java/com/feige/v2/db/ErrandV4MigrationTest.java`

**必须持久化的事实：**

1. 订单策略快照：策略版本、照片规则、手机号窗口、自动完结时长、收货码错误上限、证据保留期限、风险豁免结果。
2. 证据：订单、学校、阶段、媒体、上传人、拍摄时间、媒体 hash、审核状态、失败原因、可见范围、创建/更新/过期时间。
3. 收货码：salt/hash、错误次数、锁定时间、重置次数、最后一次尝试时间；不保存原码。
4. 完成事实：完成方式、操作者类型/id、时间、订单状态版本、前置证据摘要、自动完结 job id；唯一订单完成事实。
5. 定位：同意版本、同意时间、目的、首次有效点、最后有效点、更新时间、状态、异常原因、保留到期时间。
6. 异议和售后：异议人、异议时间、分类、描述、状态、责任结论、售后截止时间、处理人。
7. 手机号窗口：展示对象、起始/截止、隐藏原因、管理员敏感访问审计关联。
8. outbox/job：业务键、状态、lease、attempt、next retry、错误分类、幂等键和 dead-letter 信息。

- [ ] **Step 1 — 红测试。** 测试 fresh install、从现有最高版本升级、rollback、唯一约束、tenant/school scope、索引存在、完成事实唯一、快照不可被更新和收货码原文不存在。
- [ ] **Step 2 — 重新读迁移目录。** 计划快照是 V36，但执行时必须以目录真实最高版本为准；若仍为 V36 使用 V37，否则使用实际下一个版本，修改本计划任务记录和证据。
- [ ] **Step 3 — 写前向/回滚 SQL。** 外键、长度、状态约束、UTC 时间、审计关联、索引和租户列必须明确；回滚禁止静默删除线上事实，需先有备份/导出前置条件。
- [ ] **Step 4 — 实现映射和 CAS。** 所有 update/delete 带 `tenant_id`、`school_id`、order id 和 expected version；列表查询不得通过不带学校条件的全表扫描。
- [ ] **Step 5 — 验证。** `node scripts/v2/check-v2-migrations.mjs; node scripts/v2/check-baseline-table.mjs; cd server-v2; mvn -B -ntp -pl feige-bootstrap -am -Dtest=ErrandV4MigrationTest test`。
- [ ] **Step 6 — 提交。** `git commit -m "feat: add errand v4 fulfillment persistence"`。

### Task 1.3 — 证据域和媒体归属

**Files:**
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandEvidence.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandEvidenceService.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/port/ErrandEvidenceRepository.java`
- Create: the concrete V2 infrastructure adapter identified by Task 0 inventory, under `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/`, plus its tests
- Modify: V2 media contract only when evidence ownership requires an existing field

**Interfaces:**
- `submitEvidence(orderId, stage, mediaIds, idempotencyKey, actor)` returns evidence evaluation.
- `getVisibleEvidence(orderId, viewer)` returns only policy-allowed records.
- `evaluateEvidence(orderId, stage)` returns policy, accepted count, missing count, rejection reasons and whether transition may continue.

- [ ] **Step 1 — 红测试。** REQUIRED 缺照片拒绝；OPTIONAL 放行；DISABLED 上传拒绝；跨订单媒体、重复媒体、跨学校媒体、最少/最多张数、媒体未 complete、审核失败、旧照片复用、定位不匹配分别拒绝；用户只能看合格证据，管理员可看完整历史但不能改原始文件。
- [ ] **Step 2 — 最小实现。** 订单读取策略快照；媒体服务验证 ownership、complete 状态、hash 和可见性；证据状态独立于媒体对象状态。
- [ ] **Step 3 — 补齐重试和补拍。** 重复提交同一 idempotency key 返回同一结果；provider timeout 保持 `PENDING`，不变成 `ACCEPTED`；`REJECTED` 只能按策略重新上传新媒体，不能覆盖原证据。
- [ ] **Step 4 — 验证。** 运行 commerce、infrastructure、web 相关测试并检查 download URL 只在授权时生成且有过期时间。
- [ ] **Step 5 — 提交。** `git commit -m "feat: enforce errand evidence ownership and policy"`。

## 7. Phase 2 — 接单、定位、取货、送达、收货码和手机号

### Task 2.1 — 定位同意、首次有效点和持续上报

**Files:**
- Modify: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandApplicationService.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandLocationConsent.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLocationService.java`
- Create: the concrete V2 port and adapter identified by Task 0 inventory, under `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/` and `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/`, plus tests
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandOrderController.java`
- Modify: `apps/mini-program/src/v2/pages/errand-order/index.vue` and its spec/config

**Interfaces:**
- `acceptOrder(orderId, consentVersion, consentTextVersion, idempotencyKey)`
- `recordLocation(orderId, latitude, longitude, accuracy, capturedAt, providerEventId)`
- `getLocationSummary(orderId, viewer)`

- [ ] **Step 1 — 红测试。** 未同意定位不能接单；同意但没有首次有效点不能进入 `ACCEPTED`；跨学校接单拒绝；重复 accept 不重复占用；过期位置为 `STALE`；异常跳点为 `JUMP_DETECTED`；网络断开为 `NETWORK_UNAVAILABLE`；送达待确认后停止实时采集但保留最后有效点。
- [ ] **Step 2 — 实现服务端强制门槛。** 接单事务写同意事实并要求首次有效点；前端权限结果不能替代服务端事实；位置事件按骑手、订单、学校和 provider event id 幂等。
- [ ] **Step 3 — 校验位置。** 服务端检查时间窗、精度上限、速度/跳点阈值、订单参与关系和骑手状态；异常状态必须返回给前端和后台；不对外暴露精确坐标，按 viewer 和配置返回摘要/精度。
- [ ] **Step 4 — 实现生命周期。** `ACCEPTED` 至送达前持续上报；进入 `DELIVERED_AWAITING_CONFIRMATION` 后停止实时任务；保留最后有效位置和更新时间，超过保留期限删除或匿名化。
- [ ] **Step 5 — 验证。** 测试重复位置、乱序位置、设备时间作弊、provider 未配置、token 失效、后台隐藏位置、用户无权看精确坐标。
- [ ] **Step 6 — 提交。** `git commit -m "feat: require errand location consent and valid tracking"`。

### Task 2.2 — 取货和送达履约动作

**Files:**
- Modify: `ErrandApplicationService.java`、V2 controller、OpenAPI
- Modify: `apps/mini-program/src/v2/pages/errand-order/index.vue`
- Test: `ErrandLifecycleChainIT.java`、controller tests、mini-program component tests

**Interfaces:**
- `pickup(orderId, evidenceSubmission, idempotencyKey)`
- `deliver(orderId, evidenceSubmission, idempotencyKey)`
- Responses include state, nextAction, evidence summary, location status, phone visibility, `serverNow` and `requestId`。

- [ ] **Step 1 — 红测试。** 未接单不能取货；未取货不能送达；送达照片 REQUIRED 缺失拒绝；取货照片 OPTIONAL 允许；DISABLED 上传拒绝；重复点击只产生一次状态迁移。
- [ ] **Step 2 — 实现事务编排。** 应用服务按顺序授权、读取快照、验证 evidence、验证 location、CAS 迁移、写 transition fact/outbox；任何一步失败整体不成功。
- [ ] **Step 3 — 兼容旧 `proofMediaIds`。** 先根据调用者盘点决定：若旧字段能无歧义映射到当前阶段，则在 V2 DTO 内做一次明确转换并记录 API deprecation；若语义不完整，则拒绝混合提交并返回稳定错误，迁移所有调用者后删除旧字段。禁止用“默认当送达照片”隐式猜测。
- [ ] **Step 4 — 验证。** 运行 lifecycle integration、controller、contract 和 mini-program tests；确认失败时订单状态、资金和证据没有半提交。
- [ ] **Step 5 — 提交。** `git commit -m "feat: enforce errand pickup and delivery evidence flow"`。

### Task 2.3 — 四位收货码和完成事实

**Files:**
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandReceiptCodeService.java`
- Create: `server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandCompletionFact.java`
- Modify: order application/controller/DTOs and OpenAPI
- Modify: mini-program rider/user order page
- Test: receipt-code unit, lifecycle integration, controller contract and UI tests

**Interfaces:**
- `submitReceiptCode(orderId, code, idempotencyKey, riderActor)`
- `openDispute(orderId, category, description, idempotencyKey, userActor)`
- `getCompletionSummary(orderId, viewer)`

- [ ] **Step 1 — 红测试。** 只接受正好四位 ASCII 数字；空格、中文数字、负数、小数和超长输入拒绝；错误达到配置上限锁定；正确码只完成一次；管理员和骑手都不能读取明码；订单未送达或已有异议不能提交。
- [ ] **Step 2 — 实现安全验证。** 使用支持的密码哈希算法和 constant-time compare；失败只返回剩余次数，不返回 hash、salt 或码片段；attempt 写审计但不记录原码。
- [ ] **Step 3 — 实现完成事实。** 在同一事务内校验状态、证据、异议、expected version、code，写唯一 completion fact 并迁移至 `COMPLETED_MANUAL`；重复请求返回原结果。
- [ ] **Step 4 — 实现用户异议。** 送达待确认期间用户可提交一次或幂等重复提交；异议打开后自动完结 job 只能被阻断，不能被后台配置覆盖。
- [ ] **Step 5 — 验证。** 并发正确码、并发错误码、重试、网络超时后重发、管理员人工完结竞争、日志脱敏全部通过。
- [ ] **Step 6 — 提交。** `git commit -m "feat: add hashed errand receipt code completion"`。

### Task 2.4 — 自动完结、后台风险阻断和售后窗口

**Files:**
- Create/Modify: V2 job scheduler/outbox consumer and errand completion service
- Modify: errand repository, audit and notification adapters
- Test: `ErrandAutoCompletionIT.java`, job idempotency/recovery tests

**Interfaces:**
- `scheduleAutoCompletion(orderId, deadline, snapshotVersion)`
- `attemptAutoCompletion(orderId, jobId, leaseToken)`
- `blockAutoCompletion(orderId, reasonCode, source)`

- [ ] **Step 1 — 红测试。** 默认 48 小时到期且无异议、低风险、证据完整、定位正常时成功；未到期、用户异议、证据不完整、定位异常、退款、仲裁、丢失、损坏、人工 hold 时分别阻断并写 reason。
- [ ] **Step 2 — 实现 job。** 到期 job 重新读取服务端时间和当前订单事实，获得 lease 后再次执行资格评估；不能只依赖创建时的缓存；job 重复、worker 崩溃、lease 过期和消息重复均幂等。
- [ ] **Step 3 — 写不可变自动完成事实。** 记录 `SYSTEM_AUTO_CONFIRM`、job id、策略版本、资格评估摘要、阻断检查结果、执行时间和操作者类型 `SYSTEM`。
- [ ] **Step 4 — 售后窗口。** 自动完结后按快照保留售后期限；异议进入 `POST_COMPLETION_DISPUTE`，保留原完成方式；窗口过期后拒绝普通争议并提供客服/仲裁路径。
- [ ] **Step 5 — 通知和救援。** 送达后、剩余 24 小时、自动完结、自动完结阻断分别通知；通知失败进入重试/死信并在后台可见，不回滚已成功的状态迁移。
- [ ] **Step 6 — 验证和提交。** 运行 integration、job、outbox、metrics、audit tests；提交 `feat: add safe errand auto completion and dispute window`。

### Task 2.5 — 真实手机号显示窗口

**Files:**
- Create: contact visibility policy/service in V2 commerce/application modules
- Modify: order response mappers, user profile query and audit adapter
- Modify: OpenAPI and mini-program/admin consumers
- Test: phone masking, audit, tenant isolation and expiration tests

**Interfaces:**
- `getOrderContact(orderId, viewer, reason, idempotencyKey)` returns masked/unmasked contact plus visibility deadline and audit id.
- `getUserIdentityProfile(userId, operator, reason)` returns authorized profile fields without receipt code.

- [ ] **Step 1 — 红测试。** 订单履约中符合参与关系显示真实号码；非参与者拒绝；完成后过窗口不返回号码；管理员有权限且填原因可审计查看；跨学校拒绝；复制/拨打分别审计。
- [ ] **Step 2 — 实现快照。** 手机号展示开始/结束时间随订单策略冻结；结束后普通响应只返回 masked phone/hidden；管理员查询使用专用敏感接口，不让普通订单 DTO 夹带原号码。
- [ ] **Step 3 — 处理号码来源。** 用户档案同时区分微信授权手机号、平台绑定手机号、验证来源、验证时间和当前可联系号码；来源不明确时不自动覆盖已有可信号码。
- [ ] **Step 4 — 保证通信边界。** 跑腿接口没有 conversation/thread 字段；服务端增加防回归测试，跑腿订单不能创建 IM 会话；论坛/二手闲置现有 IM 测试必须继续通过。
- [ ] **Step 5 — 验证和提交。** 检查日志、错误、指标和截图不含原号码；提交 `feat: add audited errand phone visibility window`。

## 8. Phase 3 — OpenAPI、错误契约、通知、审计和指标

### Task 3.1 — OpenAPI 和生成类型一次性对齐

**Files:**
- Modify: `packages/api-contract/openapi.yaml`
- Generate: repository-defined generated TypeScript output
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2ErrandOrderController.java` and DTOs
- Modify: `apps/mini-program/src/v2/services/**` and `apps/admin/src/v2/api/**` only at actual V2 paths found in inventory
- Test: contract shape and controller contract tests

**Required API changes:**

1. accept request: location consent version/text version and idempotency key.
2. location heartbeat: server-validated coordinate payload, provider event id and captured-at.
3. evidence submit/read: stage, media IDs, policy result and visibility.
4. pickup/deliver: explicit stage payload; no ambiguous legacy field.
5. complete: four-digit receipt code request body; no code in URL/query/logs.
6. dispute: category, description, evidence references, idempotency key.
7. order detail/timeline: server state, completion method, deadline, serverNow, risk/block reason, phone visibility, evidence summaries.
8. admin list/detail/config/rescue/profile/contact: capability, reason, audit ID, tenant scope and masked defaults.

- [ ] **Step 1 — 红契约测试。** 断言 schema 枚举、required 字段、format、错误码、idempotency header、敏感字段不出现在普通响应；旧 complete 无 body 的调用必须按明确兼容策略测试。
- [ ] **Step 2 — 修改 OpenAPI。** 每个新字段写 description、nullable、example、权限和时间语义；错误响应统一包含 `code/message/requestId/occurredAt`。
- [ ] **Step 3 — 生成并修复所有消费者。** 运行 `pnpm api:generate`；禁止手写重复类型覆盖生成类型；TypeScript 编译错误必须在当前任务修复。
- [ ] **Step 4 — 验证。** `pnpm type-check; node scripts/v2/check-contract-sync.mjs`，再运行后端 controller/contract tests。
- [ ] **Step 5 — 提交。** `git commit -m "feat: align errand v4 api contract"`。

### Task 3.2 — 事件、通知和失败重试

**Files:**
- Create/Modify: V2 errand domain events, outbox handlers, notification templates and retry policy
- Test: event idempotency/order/retry/dead-letter tests

**Events:** `ERRAND_ACCEPTED`、`ERRAND_PICKED_UP`、`ERRAND_DELIVERED_AWAITING_CONFIRMATION`、`ERRAND_RECEIPT_CODE_FAILED`、`ERRAND_RECEIPT_CODE_LOCKED`、`ERRAND_DISPUTE_OPENED`、`ERRAND_AUTO_COMPLETION_WARNING`、`ERRAND_AUTO_COMPLETED`、`ERRAND_AUTO_COMPLETION_BLOCKED`、`ERRAND_PHONE_HIDDEN`、`ERRAND_EVIDENCE_REJECTED`、`ERRAND_LOCATION_STALE`。

- [ ] **Step 1 — 红测试。** 重复消息、乱序消息、消费者崩溃、provider timeout、死信重放、quiet hours、通知关闭和同一事件多端接收。
- [ ] **Step 2 — 实现 durable outbox。** 业务事务先写 outbox，再由 worker 投递；事件包含 eventId、aggregateId、tenant/school、schemaVersion、occurredAt 和去重键，不包含原始手机号、收货码、精确坐标或 token。
- [ ] **Step 3 — 实现通知模板。** 模板按学校/语言/渠道可配置；自动完结通知必须显示具体截止时间；敏感信息只在有授权的安全页面展示。
- [ ] **Step 4 — 验证。** provider 未配置时明确失败/待重试；失败不会伪造送达或完成；死信可查询、暂停、重放且重放幂等。
- [ ] **Step 5 — 提交。** `git commit -m "feat: add auditable errand notifications and retries"`。

### Task 3.3 — 审计、指标和告警

**Files:**
- Modify: the existing V2 audit port/adapter and metrics contracts identified by Task 0 inventory; do not introduce a second audit or metrics pipeline
- Create: errand dashboards/alerts/runbook entries under current V2 observability paths
- Test: metric emission, metrics contract, audit isolation and redaction tests

**Required audit actions:** accept consent; location consent/read; evidence upload/view/download; receipt attempts/reset/manual verification; dispute create/resolve; auto-completion block/execute; phone view/copy/call; profile view; config draft/publish/rollback; admin manual completion; refund/compensation override.

**Required metrics:** orders by state/completion method; confirmation age; auto-completion eligible/blocked and reason; evidence reject rate; location freshness/anomaly rate; receipt lock rate; phone sensitive-read count; notification lag/dead-letter; rescue queue age; SLA breach; refund/compensation duplicate rejection.

- [ ] **Step 1 — 红测试。** 每个状态变化至少一个 metric 和 audit event；跨租户查询无数据；敏感 payload 经过 redactor。
- [ ] **Step 2 — 实现统一命名和标签。** 标签必须有 bounded cardinality；禁止 orderId、phone、userId、coordinate 作为 metric label。
- [ ] **Step 3 — 配置告警。** job lag、dead-letter、确认队列堆积、定位 provider 失败、证据审核失败异常升高、手机号敏感读取异常、退款对账差异均有阈值、owner、runbook 链接。
- [ ] **Step 4 — 验证。** `node scripts/v2/check-metric-emission.mjs; node scripts/v2/check-metrics-contract.mjs`，保存当前输出。
- [ ] **Step 5 — 提交。** `git commit -m "feat: observe errand fulfillment and sensitive operations"`。

## 9. Phase 4 — 小程序用户端和骑手端

### Task 4.1 — 用户订单状态和待确认体验

**Files:**
- Modify: `apps/mini-program/src/v2/pages/errand-order/index.vue`
- Modify: `apps/mini-program/src/v2/pages/errand-order/index.config.ts`
- Test: `apps/mini-program/src/v2/pages/errand-order/index.spec.ts` and focused components/services

**Required UI states:** loading、empty、permission denied、payment pending、accepted、picked up、delivered awaiting confirmation、countdown、manual completed、auto completed、admin completed、dispute open、evidence rejected、contact hidden、network retry、expired售后。

- [ ] **Step 1 — 红测试。** 根据服务端 fixtures 渲染每个状态；倒计时使用 `deadline/serverNow`；异议按钮幂等；自动完结标签与骑手收货码完成标签不同；合格照片可查看，拒绝证据显示原因但不泄漏内部规则。
- [ ] **Step 2 — 实现 server-truth composable。** mutation 后 invalidate/refetch；禁止本地把按钮点击直接改为成功状态；重复点击由 disabled/loading/idempotency key 防止。
- [ ] **Step 3 — 实现联系和隐私。** 手机号只在 response 明确可见时显示；隐藏后显示“已隐藏”和客服入口；跑腿页面没有 IM 按钮。
- [ ] **Step 4 — 验证。** `pnpm test --filter mini-program; pnpm type-check`；执行真机/模拟器检查权限拒绝、后台恢复、弱网、过期倒计时和大字体。
- [ ] **Step 5 — 提交。** `git commit -m "feat: render errand confirmation and dispute states"`。

### Task 4.2 — 骑手接单、定位、拍照和收货码

**Files:**
- Modify: `apps/mini-program/src/v2/pages/errand-order/index.vue` or inventory-confirmed rider V2 page
- Modify: `apps/mini-program/src/v2/pages/rider-onboarding/**` only for consent entry point
- Test: rider page and lifecycle tests

- [ ] **Step 1 — 红测试。** 未同意不能接单；同意页面显示用途、范围、停止时间和隐私说明；首次定位失败不能显示接单成功；照片上传失败可重试；取货/送达照片按策略渲染；收货码长度/错误/锁定正确；后台切换、弱网、重复点击不造假。
- [ ] **Step 2 — 实现接单门槛。** 先取得平台定位授权，再提交服务端 consent 和首次有效位置；服务端 response 成功后才更新 UI。
- [ ] **Step 3 — 实现证据流程。** 相机拍摄、上传、完成、审核状态分离；显示取货/送达阶段和最少/最多张数；禁止从相册选择时按后台策略阻断旧照片。
- [ ] **Step 4 — 实现位置生命周期。** 履约期间定时上报；页面销毁、后台、断网时进入真实状态；服务端确认送达待确认后停止实时上报。
- [ ] **Step 5 — 实现收货码和救援。** 只允许四位数字输入；错误后显示剩余次数；锁定、用户不在线、无法提供码时提供联系客服/管理员救援，不提供绕过码的本地按钮。
- [ ] **Step 6 — 验证和提交。** 运行小程序全套测试、type-check、构建和真机 smoke；提交 `feat: complete rider fulfillment evidence and code flow`。

## 10. Phase 5 — 管理后台：订单、证据、救援、配置和用户档案

### Task 5.1 — 跑腿订单工作台和待确认队列

**Files:**
- Create: `apps/admin/src/v2/views/errand/index.vue`
- Create: `apps/admin/src/v2/views/errand/index.spec.ts`
- Create: `apps/admin/src/v2/views/errand/detail.vue`
- Create: `apps/admin/src/v2/views/errand/detail.spec.ts`
- Create/Modify: `apps/admin/src/v2/api/errand.ts` and focused API tests
- Modify: `apps/admin/src/router/index.ts` only for V2 routes and route smoke tests

**Interfaces:**
- `listErrandOrders(filters, cursor)` returns tenant-scoped rows and server paging cursor.
- `getErrandOrderDetail(orderId)` returns timeline, evidence, location summary, contact state, completion fact, money/refund/settlement facts, notices and block reasons.
- `listErrandRescueQueue(filters, cursor)` returns queue reason, age, owner, SLA and next action.

**Required list filters:** order state; completion method; pending confirmation; due within 24 hours; auto-completed; evidence missing/rejected; location stale/jump; receipt-code locked; dispute; refund/settlement hold; contact failure; risk level; school/campus/service type; date range.

- [ ] **Step 1 — 红测试。** route capability gating, tenant filters, cursor pagination, stale refresh, empty/loading/error states, no raw phone in list, completion-method label distinction, 24-hour countdown and permission-denied behavior.
- [ ] **Step 2 — 实现列表。** 复用现有 V2 shared list/capability patterns；服务器筛选优先，不能把全量订单下载到浏览器后本地筛选；表格显示风险、SLA、证据、定位和自动完结状态。
- [ ] **Step 3 — 实现详情。** 使用时间轴和 evidence wall；照片显示上传人、阶段、状态、时间、审核结果、hash 摘要和下载审计；定位只展示配置精度摘要；收货码仅显示“未设置/待验证/已锁定/已验证”，不展示原码。
- [ ] **Step 4 — 实现操作。** 人工完结、解除 hold、发起客服联系、创建售后任务、查看资金事实均需 capability、原因、二次确认、幂等键和审计回执；按钮按当前服务器状态显示。
- [ ] **Step 5 — 验证。** `pnpm test --filter admin; pnpm type-check`，检查横向滚动、键盘操作、响应式布局、批量操作默认关闭和敏感字段脱敏。
- [ ] **Step 6 — 提交。** `git commit -m "feat: add errand operations workbench and rescue queues"`。

### Task 5.2 — 跑腿配置中心和版本化发布

**Files:**
- Create/Modify: `apps/admin/src/v2/views/errand/settings.vue` and tests
- Create/Modify: server V2 configuration domain/application/controller/adapter and contract
- Test: config validation, publish, rollback, concurrency, snapshot tests

**Configuration groups:**

1. 服务类型：取货/送达照片策略、最少/最多张数、是否现场拍摄、定位匹配、人工审核、补拍、用户可见范围、证据保留期。
2. 定位：上报间隔、过期阈值、精度上限、跳点阈值、展示精度、实时停止节点、保留期限；定位能力本身不可关闭。
3. 完成：待确认时长、24 小时提醒点、售后窗口、风险豁免清单、人工 hold 原因。
4. 联系：履约中展示对象、完成后手机号显示窗口、管理员查看 capability、原因模板、复制/拨打审计。
5. 收货码：错误上限、锁定时长、重置能力和人工核验流程；不能配置为无限次，不能关闭四位码格式校验。
6. 通知：渠道、模板、重试、死信、免打扰和紧急通知规则。

- [ ] **Step 1 — 红测试。** 非法范围、错误依赖、跨租户修改、并发发布、无原因发布、直接影响历史订单、隐藏定位能力、无限收货码错误次数、`DISABLED` 仍要求张数均拒绝。
- [ ] **Step 2 — 实现草稿/校验/发布。** 配置对象有 `draftVersion`、`publishedVersion`、effectiveAt、createdBy、approvedBy、changeReason、checksum；发布前服务端重新校验所有依赖。
- [ ] **Step 3 — 实现快照。** 创建订单时写 immutable snapshot JSON/typed columns；读取历史订单永远使用快照；当前配置只用于新订单和未创建订单的展示。
- [ ] **Step 4 — 实现回滚。** 回滚只生成新的发布版本并保留旧版本，不直接覆盖数据库；已生效订单不回滚行为。
- [ ] **Step 5 — 验证。** 后台页面展示配置影响范围、版本、发布时间、将影响的新订单/不影响的历史订单、校验错误和审计；提交 `feat: add versioned errand configuration center`。

### Task 5.3 — 用户档案、敏感联系和身份跳转

**Files:**
- Modify/create: V2 admin user/profile API and policy files
- Modify: `apps/admin/src/v2/views/users/index.vue` or add a dedicated errand profile drawer/page consistent with existing V2 user view
- Test: profile access, masking, audit, tenant isolation and contact action tests

**Profile fields:** user id、昵称、头像、注册/最近登录/最近活跃时间、学校/校区、角色、账号状态、微信授权手机号、平台绑定手机号、来源、验证时间、实名/学生/骑手认证、跑腿统计、退款/争议/投诉、风控标签、联系记录。

- [ ] **Step 1 — 红测试。** 无 capability、无原因、跨学校、批量导出和收货码字段请求均拒绝；合法访问返回脱敏/授权字段并产生 audit id；复制和拨打产生不同 action audit。
- [ ] **Step 2 — 实现专用 profile projection。** 不把用户实体直接序列化；字段按 capability 分组；手机号来源和验证时间明确；当前可联系号码按可信来源规则决定。
- [ ] **Step 3 — 实现一键联系。** 复制只返回短时授权数据或受控文本；拨打触发审计和客服联系记录；联系结果可选“已接通/未接通/拒绝/号码无效/需回拨”，禁止把号码写入普通日志。
- [ ] **Step 4 — 验证。** UI 深链接回退、刷新权限、学校切换、过期授权、审计列表跳转、批量导出关闭全部通过；提交 `feat: add audited errand user profile access`。

### Task 5.4 — 配置和后台自身的可用性/安全验收

- [ ] **Step 1:** 用真实角色 fixture 验证客服、运营、财务、安全管理员、超级管理员权限差异。
- [ ] **Step 2:** 验证请求超时、重复点击、并发编辑、接口 401/403/409/422/5xx、无数据和大数据量分页。
- [ ] **Step 3:** 验证敏感内容不会出现在 URL、浏览器 localStorage、导出文件、截图测试 fixture、错误 toast 或 metrics label。
- [ ] **Step 4:** 运行后台全套测试、type-check、build 和路由 smoke；发现 bug 立即按 2.2 修复。

## 11. Phase 6 — 标杆 P1 能力（不砍商业能力，分批交付）

### Task 6.1 — 校园区域、楼栋、门岗和中转交接

**Files:**
- Create/Modify: V2 campus zone/serviceability/handoff domain, API, migrations and admin configuration
- Modify: order create/detail and rider flow only at V2 paths
- Test: boundary, building, multi-stop, handoff and responsibility tests

- [ ] **Step 1 — 红测试。** 校区外地址、不可达楼栋、封闭门岗、超出服务半径、无开放时段、同一订单多骑手交接分别返回稳定原因；不能通过前端改坐标绕过。
- [ ] **Step 2 — 实现服务范围。** 以学校/校区/楼栋/入口为可信实体；订单创建冻结服务区域和交接规则；展示用户可选择的合法地址，不允许任选定位点伪造可达。
- [ ] **Step 3 — 实现交接。** 中转需要双方确认、时间、位置摘要、照片证据和责任边界；交接后旧骑手不能继续操作新阶段。
- [ ] **Step 4 — 验证。** 电子围栏边界误差、定位精度不足、楼栋权限、交接重复和中途取消都要有测试；提交 `feat: add campus serviceability and handoff rules`。

### Task 6.2 — SLA、超时、异常救援和客服任务

**Files:**
- Create/Modify: SLA policy, rescue queue, customer-service task, admin action and notification modules
- Test: timeout ownership, escalation, deduplication and recovery tests

- [ ] **Step 1 — 红测试。** 接单超时、取货超时、送达超时、确认超时、通知失败、骑手失联分别进入正确责任队列；重复告警不重复创建任务。
- [ ] **Step 2 — 实现分层救援。** 预警、SLA breach、紧急状态三层；每层有 owner、截止时间、升级渠道、暂停条件和处理结果；后台显示队列年龄。
- [ ] **Step 3 — 实现客服任务。** 一键联系订单参与方，记录结果、下次动作和责任人；无法联系不自动等于用户同意，自动完结必须按规则继续阻断或允许。
- [ ] **Step 4 — 验证。** provider 不可用、节假日/校区时区、worker 停止、重复 job、责任转移和人工关闭均通过；提交 `feat: add errand sla rescue workflow`。

### Task 6.3 — 赔付、退款、结算和对账保护

**Files:**
- Modify: existing V2 payment/refund/settlement ports only through explicit commerce integration
- Create: errand responsibility/compensation policy and tests

- [ ] **Step 1 — 红测试。** 责任未判定不能自动赔付；重复赔付、退款与自动完结竞争、结算与争议竞争、金额精度和跨租户均拒绝或幂等。
- [ ] **Step 2 — 实现账务边界。** 订单状态、赔付决定、资金台账、支付退款、骑手收入和对账事件分层；所有金额使用现有 Money/BigDecimal；不得在 UI 直接计算最终金额。
- [ ] **Step 3 — 实现审计。** 赔付规则版本、决定人、金额、原因、订单前后余额、支付 provider 结果和对账状态不可变记录。
- [ ] **Step 4 — 验证。** 运行现有 settlement/refund/income/idempotency 测试及新增并发测试；提交 `feat: protect errand compensation and settlement invariants`。

### Task 6.4 — 禁运品、风险等级、骑手能力和反作弊

**Files:**
- Create/Modify: V2 risk/prohibited-item/rider-capability/evidence-integrity modules, API and admin settings
- Test: risk decision, capability matching, false-positive appeal and abuse tests

- [ ] **Step 1 — 红测试。** 禁运品、超重/超值、危险品、未认证骑手、能力不匹配、异常跳点、照片跨订单复用、收货码暴力尝试、自买自送和异常取消集群均产生可解释阻断。
- [ ] **Step 2 — 实现可解释风险。** 每个阻断输出稳定 reason code、风险等级、触发规则版本、人工复核入口和误判申诉路径；不能用不可解释的黑盒结果直接永久封禁。
- [ ] **Step 3 — 自动完结联动。** 中高风险自动加入资格阻断；风险解除必须重新评估证据、定位、争议和资金状态，不能仅改一个 boolean。
- [ ] **Step 4 — 验证。** 保护隐私的设备/session 信号不进入用户可见错误和指标高基数标签；提交 `feat: add explainable errand risk and anti-abuse controls`。

## 12. Phase 7 — 全量验证、预发布、灰度、回滚与事故演练

> 本阶段不是“跑一遍测试就上线”，而是把跑腿履约当作一个涉及资金、位置、手机号、媒体证据和后台人工处置的高风险业务进行发布。任何一项关键证据缺失，都必须阻断生产发布；不能用“测试环境没问题”替代真实依赖验证。

### Task 7.1 — 后端单元测试、领域并发测试和迁移验证

**Files:**
- Test: `server-v2/feige-commerce/src/test/**`
- Test: `server-v2/feige-infrastructure/src/test/**`
- Test: `server-v2/feige-web/src/test/**`
- Test: `server-v2/feige-bootstrap/src/test/**`
- Create/Modify: V2 Flyway `V*`/`U*` migration tests and migration catalog records

- [ ] **Step 1 — 状态机穷举。** 对每个主状态、异常状态、完成方式和完成事实组合建立参数化测试；覆盖合法转换、重复请求、过期请求、旧版本请求、越权请求、跨学校请求和未知状态。测试必须断言数据库最终状态、事实表、审计事件、outbox 事件和通知任务，而不是只断言 HTTP 状态码。
- [ ] **Step 2 — 并发与幂等。** 使用两个骑手同时接单、骑手完成与用户异议并发、自动完结 job 与管理员 hold 并发、收货码重试与锁定并发、退款与完结并发、配置发布与订单创建并发等场景验证 CAS/唯一键/事务边界。每个场景都要证明不会出现双骑手、双完成、双赔付、漏通知、错误快照或状态倒退。
- [ ] **Step 3 — 迁移。** 在空库、当前基线库、包含历史跑腿订单的脱敏库上分别执行 Flyway migrate；执行 `U*` rollback 只能在已备份的临时数据库执行。验证字段默认值、索引、唯一约束、外键、JSON 快照可读性和旧数据映射；不得用 destructive migration 删除现有业务数据。
- [ ] **Step 4 — 迁移回滚证据。** 记录每个版本的开始/结束时间、数据库版本、迁移输出、失败位置、回滚结果和数据校验摘要。若某个迁移不可逆，必须在对应 `U*` 文件和发布清单中明确“不可逆原因、发布前备份、恢复路径”，不得伪造可回滚。
- [ ] **Step 5 — 执行命令。** 在 `server-v2/` 运行 `mvn -B -ntp clean test`；检查所有 Surefire/Failsafe 报告的实际执行数、失败数、错误数和 skipped 数；再运行 `mvn -B -ntp -Pintegration test`（需要 Docker）。空跑、全 skipped、测试发现数异常、只编译不执行测试都视为失败。
- [ ] **Step 6 — 修复纪律。** 任意失败先保留失败日志和最小复现测试，再定位根因；不允许删测试、放宽断言、增加无限重试、吞异常或把失败标成 skipped。修复后重跑聚焦测试、模块测试和全量测试，并更新证据文件。

### Task 7.2 — OpenAPI、生成类型、契约和兼容性验证

**Files:**
- Modify: `packages/api-contract/openapi.yaml`
- Generated: `packages/api-contract/**`（以仓库生成规则为准）
- Test: API contract tests, controller tests, frontend API client tests

- [ ] **Step 1 — 契约覆盖矩阵。** 为接单、定位同意、首次定位、位置上报、照片上传/补拍、送达、收货码完成、用户确认/异议、自动完结查询、手机号展示、后台订单、配置发布、用户档案和审计访问逐项登记请求、响应、错误码、幂等键、权限、租户范围和敏感字段。
- [ ] **Step 2 — 负向契约。** 验证 `401/403/404/409/422/429/5xx` 的稳定结构；缺少幂等键、幂等键复用不同 payload、错误收货码、未同意定位、位置过期、照片策略不满足、自动完结被阻断和敏感字段越权均返回可处理错误，不能返回内部堆栈或 provider 原始响应。
- [ ] **Step 3 — 生成与消费。** 运行 `pnpm api:generate`；确认 Java DTO、OpenAPI、生成 TypeScript 类型和调用层字段一致；禁止前端自行拼接服务端未声明字段。所有时间带时区或明确为 UTC ISO-8601；金额和枚举不能被生成器降级为不受约束的字符串。
- [ ] **Step 4 — 兼容性判定。** 对现有 V2 客户端、管理后台、定时任务、报表、消息消费者和测试 fixture 做调用方盘点。若旧字段语义与新状态机冲突，直接升级 V2 契约并重构调用方；不增加 V1 兼容路由，不做双写，不保留会产生歧义的旧字段。若必须暂留字段，标记只读、来源、废弃日期和删除门槛。
- [ ] **Step 5 — 门禁。** 运行 `node scripts/v2/check-contract-sync.mjs`、前后端契约测试和客户端 type-check；任何 schema drift、未生成文件、未覆盖错误码或敏感字段意外暴露都阻断发布。

### Task 7.3 — 小程序、骑手端和管理后台端到端验证

**Files:**
- Test: `apps/mini-program/src/v2/**/*.spec.ts`
- Test: `apps/admin/src/v2/**/*.spec.ts`
- Modify tests only for confirmed defects; business implementation remains in the engineer's execution branch

- [ ] **Step 1 — 用户端旅程。** 从创建订单、支付、等待接单、查看骑手手机号、查看定位摘要、查看取货/送达照片、查看待确认倒计时、输入异议、查看自动完结标签到售后入口逐屏验证。刷新、返回、断网、重复点击、过期 token、学校切换和空数据不能把页面显示成成功。
- [ ] **Step 2 — 骑手端旅程。** 验证定位授权说明、拒绝定位、系统定位关闭、首次定位失败、网络断开、跳点、取货拍照、送达拍照、补拍、收货码输入、错误次数、锁定和完成后的手机号窗口。每个失败态要显示下一步动作和真实原因。
- [ ] **Step 3 — 后台旅程。** 验证订单工作台筛选、待确认队列、自动完结标签、照片证据墙、定位摘要、风险阻断、客服救援、用户档案跳转、手机号查看/复制/拨打审计、配置草稿/发布/回滚和权限拒绝。敏感值不能进入 URL、localStorage、导出或前端错误上报。
- [ ] **Step 4 — 浏览器和小程序兼容。** 按仓库支持矩阵验证桌面浏览器、移动端 WebView、小程序真机/模拟器、弱网和低端设备；真实媒体上传必须验证压缩、断点/重试、取消、重复上传和对象存储 URL 过期。不得因为模拟器能力不足而把真实 provider 成功当作已验证。
- [ ] **Step 5 — 构建门禁。** 根目录运行 `pnpm type-check`、`pnpm test`、`pnpm build`；后台和小程序分别确认产物无 V1 API、无硬编码手机号、无明文收货码、无未替换 placeholder。构建成功不代表功能完成，必须关联端到端证据。

### Task 7.4 — Docker-backed staging 与真实外部依赖验证

**Files:**
- Use: `docker-v2/docker-compose.yml`, `docker-v2/.env.example`
- Evidence: `audit-evidence/` 下带时间戳的 staging 运行记录、日志摘要和截图索引
- Runbook: `docs/operations/V2-RELEASE-CHECKLIST.md`、`docs/operations/V2-OPERATIONS.md`

- [ ] **Step 1 — 拓扑启动。** 使用唯一 V2 Compose 入口启动 MySQL、Redis、RabbitMQ、应用、管理后台和观测组件；确认健康检查、端口、网络、持久卷和密钥注入均来自当前 V2 配置，不能启动旧 Compose 或旧 server。
- [ ] **Step 2 — 真实通知 provider。** 在 staging 使用专用测试账号验证短信/微信订阅消息/站内通知（如配置启用）的成功、失败、限流、超时、重试、死信和重复消费；通知内容不得包含收货码明文、精确坐标或超出手机号展示窗口的数据。
- [ ] **Step 3 — 真实媒体 provider。** 验证上传签名、文件类型/大小、病毒或内容审核（如配置启用）、对象存储失败、回调重复、访问权限、过期、删除/保留策略和管理员查看权限。用户只能看到属于订单且已通过可见性规则的媒体。
- [ ] **Step 4 — 真实定位 provider。** 验证授权、首点、持续点、断网缓存、恢复补报、过期、跳点、精度不足和停止采集；provider 未配置时必须拒绝进入依赖定位的接单路径或明确显示不可用，不得回退到“模拟定位成功”。
- [ ] **Step 5 — 队列和重启。** 在 outbox/job 待处理、消费中、重试和死信四种状态下重启应用、worker、RabbitMQ 和 Redis；确认至少一次投递不会重复改变订单，不会丢失通知、照片处理、自动完结任务或审计记录。
- [ ] **Step 6 — staging 验收。** 用脱敏 fixture 完成至少一笔手动收货码完成、一笔自动完结、一笔用户异议阻断、一笔定位异常、一笔照片缺失、一笔管理员人工完结和一笔跨租户拒绝，并保存订单时间轴、审计、指标和通知证据。

### Task 7.5 — 数据库、对象存储、队列和配置恢复演练

- [ ] **Step 1 — 数据库备份恢复。** 按 `docs/operations/V2-RECOVERY-DRILL.md` 执行全量备份和恢复；恢复到隔离环境后校验订单状态、完成事实不可变性、策略快照、媒体元数据、审计链、outbox/job 和配置版本数量。
- [ ] **Step 2 — 对象存储恢复。** 恢复取货/送达照片及其校验哈希、归属关系、可见性和保留期限；验证恢复后旧 URL 失效、重新签发受控 URL 可用、跨订单访问仍拒绝。
- [ ] **Step 3 — outbox/job 重放。** 对未投递事件、可重试任务和死信执行受控重放；确认自动完结、通知、媒体处理和审计不会二次改变不可变事实。重放必须有操作人、审批、范围、起止时间和结果摘要。
- [ ] **Step 4 — 配置恢复。** 恢复照片、定位、手机号、收货码、自动完结和通知配置的版本链；新订单使用恢复后的发布版本，历史订单仍使用原快照；禁止直接编辑数据库绕过发布流程。
- [ ] **Step 5 — RTO/RPO 证据。** 记录目标与实测恢复时间、数据丢失窗口、失败点和补救动作；未达到发布清单阈值时阻断上线，并提出具体容量/脚本/权限修复任务。

### Task 7.6 — 安全、隐私、越权和数据脱敏验收

- [ ] **Step 1 — 租户隔离。** 使用不同学校、管理员、骑手、用户、客服和超级管理员 fixture 交叉读取订单、照片、定位、手机号、用户档案、审计和配置；所有跨 tenant/school 访问必须拒绝且不泄露资源存在性。
- [ ] **Step 2 — 敏感数据扫描。** 扫描应用日志、异常、指标 label、追踪 span、消息体、数据库快照、缓存、浏览器存储、导出文件和测试 fixture；手机号、收货码、精确坐标、媒体签名 URL、token 和真实身份资料不得以明文落入不必要位置。
- [ ] **Step 3 — 访问控制。** 验证最小权限、原因必填、短时授权、复制/拨打单独审计、管理员不能查看收货码原文、批量导出关闭、会话过期和二次认证（若既有安全策略要求）均生效。
- [ ] **Step 4 — 常见攻击。** 验证 IDOR、mass assignment、重放幂等键、越权修改策略快照、篡改媒体归属、伪造位置时间、收货码暴力尝试、恶意文件和错误 URL 访问；修复必须添加回归测试。
- [ ] **Step 5 — 安全门禁。** 运行仓库当前 CI V2 安全检查和 `node scripts/v2/check-gate-runtime.mjs --json`；不要把历史 `scripts/security-gate.sh` 当作当前 V2 安全证明。发现高危或无法解释的中危问题必须阻断发布。

### Task 7.7 — 分阶段灰度、回滚和事故演练

- [ ] **Step 1 — 发布前冻结。** 发布负责人确认代码、OpenAPI、生成类型、迁移、配置版本、通知模板、媒体 provider、定位 provider、监控告警、Runbook、客服话术和回滚负责人均已登记；没有负责人和截止时间的项目不能勾选完成。
- [ ] **Step 2 — 灰度顺序。** 先内部测试学校/测试租户，再单校区小流量，再单校全量，再扩大到其他学校。每阶段只允许使用同一套 V2 状态机和 API；灰度开关只能控制新功能入口，不能制造第二套状态或双写事实。
- [ ] **Step 3 — 观察窗口。** 每阶段至少观察订单状态转换失败率、定位首点成功率、定位过期率、照片上传成功率、收货码错误率、自动完结率、异议率、通知成功率、job backlog、死信、手机号敏感访问、跨租户拒绝、退款/赔付异常和页面 JS 错误。
- [ ] **Step 4 — 明确阻断阈值。** 出现双骑手/双完成/资金不一致、手机号或收货码泄露、跨租户访问、定位被伪装成功、媒体跨订单可见、自动完结绕过异议、迁移失败、关键告警不送达或恢复演练失败，立即停止扩大灰度并进入事故流程。
- [ ] **Step 5 — 回滚策略。** 业务回滚优先采用关闭新入口、停止自动完结 job、冻结高风险操作、切换人工救援和保留已写入事实；不能通过回滚应用把已完成订单改回旧语义。数据库回滚只按验证过的 `U*`/备份恢复方案执行；不得直接删除新表或手工改状态。
- [ ] **Step 6 — 事故演练。** 至少演练：定位 provider 故障、对象存储故障、通知大面积失败、队列堆积、自动完结误触发、手机号越权、照片泄露、数据库恢复和人工大规模 hold。每次演练记录发现时间、止损动作、用户影响、数据完整性、恢复时间、责任人和后续任务。
- [ ] **Step 7 — 运营交接。** 将订单状态解释、自动完结标签、用户异议、管理员人工完结、照片补拍、定位异常、手机号访问审计和用户联系话术写入客服/运营手册；没有培训和演练记录不能宣布“正式上线”。

## 13. Definition of Done（最终完成判据）

只有以下全部满足，跑腿履约 V4 才能称为“完成”；任一项未满足只能标记为“开发完成”或“待验证”，不能标记为生产就绪：

- [ ] 需求基线与设计稿中的每条产品决策均有实现、契约、测试和验收证据；需求覆盖矩阵中不存在未解释的空白。
- [ ] 论坛和二手闲置继续使用站内 IM；跑腿订单从创建到售后均不创建、不恢复、不暴露站内 IM 会话。
- [ ] 跑腿真实手机号展示对象、履约中窗口、完成后隐藏窗口和后台查看能力全部按订单快照、权限、原因、租户和审计执行。
- [ ] 骑手接单前明确同意定位且完成首个有效位置；定位过期、跳点、断网、provider 缺失均显示真实异常，不能伪装成功。
- [ ] 取货/送达照片按 `REQUIRED`/`OPTIONAL`/`DISABLED` 和订单快照执行；用户看到合格证据，管理员看到审计完整证据，历史订单不受后续配置改变。
- [ ] 四位收货码为服务端哈希校验、错误次数可控、锁定可恢复、管理员不能读原码；手动、自动、管理员三种完成方式可区分且不可被后续改写。
- [ ] 默认 48 小时自动完结和后台可配置时长均经过用户可见倒计时、异议阻断、风险阻断、job 幂等和完成方式审计验证。
- [ ] 自动完结订单在后台有独立标签、筛选、队列年龄、联系入口和用户档案跳转；人工联系不会改写原始自动完成事实。
- [ ] 所有状态变更、资金动作、敏感读取、配置发布、人工救援、重放和回滚均有不可变审计和可追踪 request/correlation id。
- [ ] API、生成类型、前端调用、后端实现、迁移、回滚、契约测试、错误码和文档同步；V2-only 门禁全部通过。
- [ ] `mvn clean test`、集成测试、Surefire 实际执行检查、`pnpm type-check`、`pnpm test`、`pnpm build`、契约门禁、迁移门禁、指标门禁和运行时门禁均有当轮输出证据。
- [ ] Docker-backed staging 已验证；真实通知 provider、媒体 provider、定位 provider 的成功与失败路径均已实测，未配置 provider 的能力明确拒绝或降级。
- [ ] 数据库、对象存储、outbox/job、配置版本均完成恢复演练；RTO/RPO 和未达标项有记录。
- [ ] 安全/隐私扫描没有高危未解决问题；敏感信息未落入日志、metrics、URL、导出、缓存和测试数据；跨租户、IDOR、重放、上传和收货码暴力测试通过。
- [ ] 灰度、停止扩大、回滚、人工救援和事故演练完成；发布负责人、值班人、客服/运营负责人和技术负责人已签字。

## 14. PM、工程、QA、运营联合验收清单

### PM 必须确认

- [ ] 订单状态、完成方式、自动完结、用户异议、照片策略、定位规则和手机号规则与本计划一致。
- [ ] 所有后台配置均有默认值、合法范围、依赖校验、影响范围、版本发布、回滚和历史订单快照说明。
- [ ] “自动完结”在用户端、骑手端、管理员端使用同一含义；标签、文案和通知没有把系统自动完结误写成骑手确认。
- [ ] 普通件、文件/证件/钥匙/贵重物品、高风险件的照片/定位/自动完结策略已由运营和风控确认。
- [ ] 48 小时是默认值而不是硬编码；后台可以在合法范围内调整，历史订单不被追溯修改。

### 工程必须确认

- [ ] 读取当前迁移最高版本、实际调用方和现有 V2 目录后再绑定文件路径；没有凭空创建重复迁移、旧路由或 V1 适配器。
- [ ] 每项业务修改都先有失败测试；所有并发、重试、幂等、租户隔离和 provider 失败路径都有回归测试。
- [ ] 兼容性冲突已按“盘点调用方—选择 V2 契约—重构调用方—删除歧义字段—契约测试”执行，而不是增加静默 fallback。
- [ ] 每项 bug 都有最小复现、根因、修复、回归测试和验证命令；同一 bug 第二次出现扩大测试层级，第三次出现重构相关抽象。
- [ ] 本轮提交没有真实手机号、位置、收货码、媒体、生产配置、密钥、本地构建产物或无关工作树改动。

### QA/运营必须确认

- [ ] 所有主流程、异常流程、弱网流程、重复点击、刷新/返回、权限变化、通知失败和人工救援流程均有可复现用例。
- [ ] 后台能在一个订单详情内看懂：当前状态、完成方式、证据、定位摘要、用户异议、风险阻断、通知、资金、操作历史和下一步动作。
- [ ] 自动完结订单不会埋在普通“已完成”列表中；管理员可筛选、批量分派客服任务，但敏感联系和人工完结仍逐单授权并审计。
- [ ] 客服能根据 Runbook 处理用户不在线、没有收货码、照片缺失、定位异常、骑手失联、用户异议和自动完结后的售后。

## 15. 需求覆盖审计与最终文档自检

工程师开始执行前，必须建立一张可追踪矩阵，至少包含：需求编号、产品决策、状态/配置、数据库字段或事实、API、前端页面、后台页面、权限、审计、测试、监控指标、Runbook、验收人和证据文件。建议使用以下固定编号，避免“做了功能但漏了联动”：

| 编号 | 需求主题 | 最低覆盖范围 |
|---|---|---|
| E01 | 真实手机号 | 订单快照、窗口、用户/骑手/后台展示、完成后隐藏、权限和审计 |
| E02 | 跑腿禁用站内 IM | 创建/查询/通知/历史迁移/前端入口/回归测试 |
| E03 | 强制定位 | 接单同意、首点、持续上报、异常、停止节点、配置和保留 |
| E04 | 取货照片 | 策略快照、上传、可见性、审核、补拍、哈希、保留 |
| E05 | 送达照片 | 策略快照、送达前门禁、用户/后台证据、失败救援 |
| E06 | 四位收货码 | 哈希、错误上限、锁定、完成方式、人工核验 |
| E07 | 48 小时自动完结 | 倒计时、异议阻断、job、完成方式、标签、通知 |
| E08 | 后台高度可控 | 草稿、校验、发布、版本、回滚、范围、快照 |
| E09 | 用户档案跳转 | 注册/登录/微信手机号/认证/统计/联系记录/权限审计 |
| E10 | V2 兼容与重构 | 调用方盘点、契约同步、无 V1 fallback、迁移和回归 |
| E11 | 真实依赖 | 通知、媒体、定位、队列、数据库、对象存储 staging 证据 |
| E12 | 生产可用 | 监控、告警、恢复、灰度、回滚、事故演练和签字 |

最终文档自检必须执行：

```powershell
Get-Content docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md -TotalCount 40
(Get-Content docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md | Measure-Object -Line).Lines
rg -n "TODO|TBD|适当处理|待定|placeholder" docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md
rg -n "Phase|Definition of Done|需求覆盖审计|V2-only|自动完结|收货码|定位|照片|手机号" docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md
node scripts/v2/assert-v2-only.mjs
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
git diff --check -- docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md
git status --short
```

其中 `rg` 无命中是文档质量检查；V2 门禁命令是工程执行阶段的仓库验证，不得在没有运行结果时声称通过。若门禁因当前工作区已有的无关改动失败，工程师必须保存原始输出，区分基线失败与本计划引入的失败，不能删除无关改动来“修绿”。

## 16. 执行方式与交接说明

### 推荐：Subagent-Driven Development

由主工程师按 Phase 0–7 拆分独立任务，每个任务先写失败测试，再由一个实现代理修改明确的文件集合；主工程师负责审查 diff、运行聚焦测试和门禁，再进入下一个任务。后端领域、迁移、API 契约、用户端、骑手端、后台和验证可以并行，但共享状态机、迁移版本和 OpenAPI 只能由一个负责人合并，避免并发覆盖。

每个任务交付必须包含：

1. 改动文件清单和未改文件说明；
2. 需求覆盖编号（E01–E12）；
3. 失败测试输出、修复后测试输出和全量验证输出；
4. 数据库迁移/回滚说明；
5. 权限、租户、隐私和审计说明；
6. 已知风险、未验证外部依赖和下一步；
7. 独立 commit，commit message 说明领域和验证范围。

### 备选：Inline Execution

如果团队不使用代理，由一名工程师按本计划顺序执行。不能为了省时间跳过 Phase 0 盘点、失败测试、迁移验证、契约同步、真实 provider staging、恢复演练和 Definition of Done。任何“后续补测试”“先上线观察”“后台先写死默认值”“先保留旧接口以后再删”的方案都不符合本计划。

### 本轮交付边界

本轮只完善本实施文档，没有修改业务代码、数据库迁移、OpenAPI、前端、后台、配置或部署文件。工程师应从 Phase 0 开始，在当前 V2-only 工作区中执行；执行前先保护现有无关改动并创建独立分支/工作树，完成后以当轮命令输出和外部依赖证据为准报告真实状态。

## 12. Phase 7 — 全量验证、预发布、灰度、回滚与事故演练

> 本阶段不是“跑一遍测试就上线”，而是把跑腿履约当作一个涉及资金、位置、手机号、媒体证据和后台人工处置的高风险业务进行发布。任何一项关键证据缺失，都必须阻断生产发布；不能用“测试环境没问题”替代真实依赖验证。

### Task 7.1 — 后端单元测试、领域并发测试和迁移验证

**Files:**
- Test: `server-v2/feige-commerce/src/test/**`
- Test: `server-v2/feige-infrastructure/src/test/**`
- Test: `server-v2/feige-web/src/test/**`
- Test: `server-v2/feige-bootstrap/src/test/**`
- Create/Modify: V2 Flyway `V*`/`U*` migration tests and migration catalog records

- [ ] **Step 1 — 状态机穷举。** 对每个主状态、异常状态、完成方式和完成事实组合建立参数化测试；覆盖合法转换、重复请求、过期请求、旧版本请求、越权请求、跨学校请求和未知状态。测试必须断言数据库最终状态、事实表、审计事件、outbox 事件和通知任务，而不是只断言 HTTP 状态码。
- [ ] **Step 2 — 并发与幂等。** 使用两个骑手同时接单、骑手完成与用户异议并发、自动完结 job 与管理员 hold 并发、收货码重试与锁定并发、退款与完结并发、配置发布与订单创建并发等场景验证 CAS/唯一键/事务边界。每个场景都要证明不会出现双骑手、双完成、双赔付、漏通知、错误快照或状态倒退。
- [ ] **Step 3 — 迁移。** 在空库、当前基线库、包含历史跑腿订单的脱敏库上分别执行 Flyway migrate；执行 `U*` rollback 只能在已备份的临时数据库执行。验证字段默认值、索引、唯一约束、外键、JSON 快照可读性和旧数据映射；不得用 destructive migration 删除现有业务数据。
- [ ] **Step 4 — 迁移回滚证据。** 记录每个版本的开始/结束时间、数据库版本、迁移输出、失败位置、回滚结果和数据校验摘要。若某个迁移不可逆，必须在对应 `U*` 文件和发布清单中明确“不可逆原因、发布前备份、恢复路径”，不得伪造可回滚。
- [ ] **Step 5 — 执行命令。** 在 `server-v2/` 运行 `mvn -B -ntp clean test`；检查所有 Surefire/Failsafe 报告的实际执行数、失败数、错误数和 skipped 数；再运行 `mvn -B -ntp -Pintegration test`（需要 Docker）。空跑、全 skipped、测试发现数异常、只编译不执行测试都视为失败。
- [ ] **Step 6 — 修复纪律。** 任意失败先保留失败日志和最小复现测试，再定位根因；不允许删测试、放宽断言、增加无限重试、吞异常或把失败标成 skipped。修复后重跑聚焦测试、模块测试和全量测试，并更新证据文件。

### Task 7.2 — OpenAPI、生成类型、契约和兼容性验证

**Files:**
- Modify: `packages/api-contract/openapi.yaml`
- Generated: `packages/api-contract/**`（以仓库生成规则为准）
- Test: API contract tests, controller tests, frontend API client tests

- [ ] **Step 1 — 契约覆盖矩阵。** 为接单、定位同意、首次定位、位置上报、照片上传/补拍、送达、收货码完成、用户确认/异议、自动完结查询、手机号展示、后台订单、配置发布、用户档案和审计访问逐项登记请求、响应、错误码、幂等键、权限、租户范围和敏感字段。
- [ ] **Step 2 — 负向契约。** 验证 `401/403/404/409/422/429/5xx` 的稳定结构；缺少幂等键、幂等键复用不同 payload、错误收货码、未同意定位、位置过期、照片策略不满足、自动完结被阻断和敏感字段越权均返回可处理错误，不能返回内部堆栈或 provider 原始响应。
- [ ] **Step 3 — 生成与消费。** 运行 `pnpm api:generate`；确认 Java DTO、OpenAPI、生成 TypeScript 类型和调用层字段一致；禁止前端自行拼接服务端未声明字段。所有时间带时区或明确为 UTC ISO-8601；金额和枚举不能被生成器降级为不受约束的字符串。
- [ ] **Step 4 — 兼容性判定。** 对现有 V2 客户端、管理后台、定时任务、报表、消息消费者和测试 fixture 做调用方盘点。若旧字段语义与新状态机冲突，直接升级 V2 契约并重构调用方；不增加 V1 兼容路由，不做双写，不保留会产生歧义的旧字段。若必须暂留字段，标记只读、来源、废弃日期和删除门槛。
- [ ] **Step 5 — 门禁。** 运行 `node scripts/v2/check-contract-sync.mjs`、前后端契约测试和客户端 type-check；任何 schema drift、未生成文件、未覆盖错误码或敏感字段意外暴露都阻断发布。

### Task 7.3 — 小程序、骑手端和管理后台端到端验证

**Files:**
- Test: `apps/mini-program/src/v2/**/*.spec.ts`
- Test: `apps/admin/src/v2/**/*.spec.ts`
- Modify tests only for confirmed defects; business implementation remains in the engineer's execution branch

- [ ] **Step 1 — 用户端旅程。** 从创建订单、支付、等待接单、查看骑手手机号、查看定位摘要、查看取货/送达照片、查看待确认倒计时、输入异议、查看自动完结标签到售后入口逐屏验证。刷新、返回、断网、重复点击、过期 token、学校切换和空数据不能把页面显示成成功。
- [ ] **Step 2 — 骑手端旅程。** 验证定位授权说明、拒绝定位、系统定位关闭、首次定位失败、网络断开、跳点、取货拍照、送达拍照、补拍、收货码输入、错误次数、锁定和完成后的手机号窗口。每个失败态要显示下一步动作和真实原因。
- [ ] **Step 3 — 后台旅程。** 验证订单工作台筛选、待确认队列、自动完结标签、照片证据墙、定位摘要、风险阻断、客服救援、用户档案跳转、手机号查看/复制/拨打审计、配置草稿/发布/回滚和权限拒绝。敏感值不能进入 URL、localStorage、导出或前端错误上报。
- [ ] **Step 4 — 浏览器和小程序兼容。** 按仓库支持矩阵验证桌面浏览器、移动端 WebView、小程序真机/模拟器、弱网和低端设备；真实媒体上传必须验证压缩、断点/重试、取消、重复上传和对象存储 URL 过期。不得因为模拟器能力不足而把真实 provider 成功当作已验证。
- [ ] **Step 5 — 构建门禁。** 根目录运行 `pnpm type-check`、`pnpm test`、`pnpm build`；后台和小程序分别确认产物无 V1 API、无硬编码手机号、无明文收货码、无未替换 placeholder。构建成功不代表功能完成，必须关联端到端证据。

### Task 7.4 — Docker-backed staging 与真实外部依赖验证

**Files:**
- Use: `docker-v2/docker-compose.yml`, `docker-v2/.env.example`
- Evidence: `audit-evidence/` 下带时间戳的 staging 运行记录、日志摘要和截图索引
- Runbook: `docs/operations/V2-RELEASE-CHECKLIST.md`、`docs/operations/V2-OPERATIONS.md`

- [ ] **Step 1 — 拓扑启动。** 使用唯一 V2 Compose 入口启动 MySQL、Redis、RabbitMQ、应用、管理后台和观测组件；确认健康检查、端口、网络、持久卷和密钥注入均来自当前 V2 配置，不能启动旧 Compose 或旧 server。
- [ ] **Step 2 — 真实通知 provider。** 在 staging 使用专用测试账号验证短信/微信订阅消息/站内通知（如配置启用）的成功、失败、限流、超时、重试、死信和重复消费；通知内容不得包含收货码明文、精确坐标或超出手机号展示窗口的数据。
- [ ] **Step 3 — 真实媒体 provider。** 验证上传签名、文件类型/大小、病毒或内容审核（如配置启用）、对象存储失败、回调重复、访问权限、过期、删除/保留策略和管理员查看权限。用户只能看到属于订单且已通过可见性规则的媒体。
- [ ] **Step 4 — 真实定位 provider。** 验证授权、首点、持续点、断网缓存、恢复补报、过期、跳点、精度不足和停止采集；provider 未配置时必须拒绝进入依赖定位的接单路径或明确显示不可用，不得回退到“模拟定位成功”。
- [ ] **Step 5 — 队列和重启。** 在 outbox/job 待处理、消费中、重试和死信四种状态下重启应用、worker、RabbitMQ 和 Redis；确认至少一次投递不会重复改变订单，不会丢失通知、照片处理、自动完结任务或审计记录。
- [ ] **Step 6 — staging 验收。** 用脱敏 fixture 完成至少一笔手动收货码完成、一笔自动完结、一笔用户异议阻断、一笔定位异常、一笔照片缺失、一笔管理员人工完结和一笔跨租户拒绝，并保存订单时间轴、审计、指标和通知证据。

### Task 7.5 — 数据库、对象存储、队列和配置恢复演练

- [ ] **Step 1 — 数据库备份恢复。** 按 `docs/operations/V2-RECOVERY-DRILL.md` 执行全量备份和恢复；恢复到隔离环境后校验订单状态、完成事实不可变性、策略快照、媒体元数据、审计链、outbox/job 和配置版本数量。
- [ ] **Step 2 — 对象存储恢复。** 恢复取货/送达照片及其校验哈希、归属关系、可见性和保留期限；验证恢复后旧 URL 失效、重新签发受控 URL 可用、跨订单访问仍拒绝。
- [ ] **Step 3 — outbox/job 重放。** 对未投递事件、可重试任务和死信执行受控重放；确认自动完结、通知、媒体处理和审计不会二次改变不可变事实。重放必须有操作人、审批、范围、起止时间和结果摘要。
- [ ] **Step 4 — 配置恢复。** 恢复照片、定位、手机号、收货码、自动完结和通知配置的版本链；新订单使用恢复后的发布版本，历史订单仍使用原快照；禁止直接编辑数据库绕过发布流程。
- [ ] **Step 5 — RTO/RPO 证据。** 记录目标与实测恢复时间、数据丢失窗口、失败点和补救动作；未达到发布清单阈值时阻断上线，并提出具体容量/脚本/权限修复任务。

### Task 7.6 — 安全、隐私、越权和数据脱敏验收

- [ ] **Step 1 — 租户隔离。** 使用不同学校、管理员、骑手、用户、客服和超级管理员 fixture 交叉读取订单、照片、定位、手机号、用户档案、审计和配置；所有跨 tenant/school 访问必须拒绝且不泄露资源存在性。
- [ ] **Step 2 — 敏感数据扫描。** 扫描应用日志、异常、指标 label、追踪 span、消息体、数据库快照、缓存、浏览器存储、导出文件和测试 fixture；手机号、收货码、精确坐标、媒体签名 URL、token 和真实身份资料不得以明文落入不必要位置。
- [ ] **Step 3 — 访问控制。** 验证最小权限、原因必填、短时授权、复制/拨打单独审计、管理员不能查看收货码原文、批量导出关闭、会话过期和二次认证（若既有安全策略要求）均生效。
- [ ] **Step 4 — 常见攻击。** 验证 IDOR、mass assignment、重放幂等键、越权修改策略快照、篡改媒体归属、伪造位置时间、收货码暴力尝试、恶意文件和错误 URL 访问；修复必须添加回归测试。
- [ ] **Step 5 — 安全门禁。** 运行仓库当前 CI V2 安全检查和 `node scripts/v2/check-gate-runtime.mjs --json`；不要把历史 `scripts/security-gate.sh` 当作当前 V2 安全证明。发现高危或无法解释的中危问题必须阻断发布。

### Task 7.7 — 分阶段灰度、回滚和事故演练

- [ ] **Step 1 — 发布前冻结。** 发布负责人确认代码、OpenAPI、生成类型、迁移、配置版本、通知模板、媒体 provider、定位 provider、监控告警、Runbook、客服话术和回滚负责人均已登记；没有负责人和截止时间的项目不能勾选完成。
- [ ] **Step 2 — 灰度顺序。** 先内部测试学校/测试租户，再单校区小流量，再单校全量，再扩大到其他学校。每阶段只允许使用同一套 V2 状态机和 API；灰度开关只能控制新功能入口，不能制造第二套状态或双写事实。
- [ ] **Step 3 — 观察窗口。** 每阶段至少观察订单状态转换失败率、定位首点成功率、定位过期率、照片上传成功率、收货码错误率、自动完结率、异议率、通知成功率、job backlog、死信、手机号敏感访问、跨租户拒绝、退款/赔付异常和页面 JS 错误。
- [ ] **Step 4 — 明确阻断阈值。** 出现双骑手/双完成/资金不一致、手机号或收货码泄露、跨租户访问、定位被伪装成功、媒体跨订单可见、自动完结绕过异议、迁移失败、关键告警不送达或恢复演练失败，立即停止扩大灰度并进入事故流程。
- [ ] **Step 5 — 回滚策略。** 业务回滚优先采用关闭新入口、停止自动完结 job、冻结高风险操作、切换人工救援和保留已写入事实；不能通过回滚应用把已完成订单改回旧语义。数据库回滚只按验证过的 `U*`/备份恢复方案执行；不得直接删除新表或手工改状态。
- [ ] **Step 6 — 事故演练。** 至少演练：定位 provider 故障、对象存储故障、通知大面积失败、队列堆积、自动完结误触发、手机号越权、照片泄露、数据库恢复和人工大规模 hold。每次演练记录发现时间、止损动作、用户影响、数据完整性、恢复时间、责任人和后续任务。
- [ ] **Step 7 — 运营交接。** 将订单状态解释、自动完结标签、用户异议、管理员人工完结、照片补拍、定位异常、手机号访问审计和用户联系话术写入客服/运营手册；没有培训和演练记录不能宣布“正式上线”。

## 13. Definition of Done（最终完成判据）

只有以下全部满足，跑腿履约 V4 才能称为“完成”；任一项未满足只能标记为“开发完成”或“待验证”，不能标记为生产就绪：

- [ ] 需求基线与设计稿中的每条产品决策均有实现、契约、测试和验收证据；需求覆盖矩阵中不存在未解释的空白。
- [ ] 论坛和二手闲置继续使用站内 IM；跑腿订单从创建到售后均不创建、不恢复、不暴露站内 IM 会话。
- [ ] 跑腿真实手机号展示对象、履约中窗口、完成后隐藏窗口和后台查看能力全部按订单快照、权限、原因、租户和审计执行。
- [ ] 骑手接单前明确同意定位且完成首个有效位置；定位过期、跳点、断网、provider 缺失均显示真实异常，不能伪装成功。
- [ ] 取货/送达照片按 `REQUIRED`/`OPTIONAL`/`DISABLED` 和订单快照执行；用户看到合格证据，管理员看到审计完整证据，历史订单不受后续配置改变。
- [ ] 四位收货码为服务端哈希校验、错误次数可控、锁定可恢复、管理员不能读原码；手动、自动、管理员三种完成方式可区分且不可被后续改写。
- [ ] 默认 48 小时自动完结和后台可配置时长均经过用户可见倒计时、异议阻断、风险阻断、job 幂等和完成方式审计验证。
- [ ] 自动完结订单在后台有独立标签、筛选、队列年龄、联系入口和用户档案跳转；人工联系不会改写原始自动完成事实。
- [ ] 所有状态变更、资金动作、敏感读取、配置发布、人工救援、重放和回滚均有不可变审计和可追踪 request/correlation id。
- [ ] API、生成类型、前端调用、后端实现、迁移、回滚、契约测试、错误码和文档同步；V2-only 门禁全部通过。
- [ ] `mvn clean test`、集成测试、Surefire 实际执行检查、`pnpm type-check`、`pnpm test`、`pnpm build`、契约门禁、迁移门禁、指标门禁和运行时门禁均有当轮输出证据。
- [ ] Docker-backed staging 已验证；真实通知 provider、媒体 provider、定位 provider 的成功与失败路径均已实测，未配置 provider 的能力明确拒绝或降级。
- [ ] 数据库、对象存储、outbox/job、配置版本均完成恢复演练；RTO/RPO 和未达标项有记录。
- [ ] 安全/隐私扫描没有高危未解决问题；敏感信息未落入日志、metrics、URL、导出、缓存和测试数据；跨租户、IDOR、重放、上传和收货码暴力测试通过。
- [ ] 灰度、停止扩大、回滚、人工救援和事故演练完成；发布负责人、值班人、客服/运营负责人和技术负责人已签字。

## 14. PM、工程、QA、运营联合验收清单

### PM 必须确认

- [ ] 订单状态、完成方式、自动完结、用户异议、照片策略、定位规则和手机号规则与本计划一致。
- [ ] 所有后台配置均有默认值、合法范围、依赖校验、影响范围、版本发布、回滚和历史订单快照说明。
- [ ] “自动完结”在用户端、骑手端、管理员端使用同一含义；标签、文案和通知没有把系统自动完结误写成骑手确认。
- [ ] 普通件、文件/证件/钥匙/贵重物品、高风险件的照片/定位/自动完结策略已由运营和风控确认。
- [ ] 48 小时是默认值而不是硬编码；后台可以在合法范围内调整，历史订单不被追溯修改。

### 工程必须确认

- [ ] 读取当前迁移最高版本、实际调用方和现有 V2 目录后再绑定文件路径；没有凭空创建重复迁移、旧路由或 V1 适配器。
- [ ] 每项业务修改都先有失败测试；所有并发、重试、幂等、租户隔离和 provider 失败路径都有回归测试。
- [ ] 兼容性冲突已按“盘点调用方—选择 V2 契约—重构调用方—删除歧义字段—契约测试”执行，而不是增加静默 fallback。
- [ ] 每项 bug 都有最小复现、根因、修复、回归测试和验证命令；同一 bug 第二次出现扩大测试层级，第三次出现重构相关抽象。
- [ ] 本轮提交没有真实手机号、位置、收货码、媒体、生产配置、密钥、本地构建产物或无关工作树改动。

### QA/运营必须确认

- [ ] 所有主流程、异常流程、弱网流程、重复点击、刷新/返回、权限变化、通知失败和人工救援流程均有可复现用例。
- [ ] 后台能在一个订单详情内看懂：当前状态、完成方式、证据、定位摘要、用户异议、风险阻断、通知、资金、操作历史和下一步动作。
- [ ] 自动完结订单不会埋在普通“已完成”列表中；管理员可筛选、批量分派客服任务，但敏感联系和人工完结仍逐单授权并审计。
- [ ] 客服能根据 Runbook 处理用户不在线、没有收货码、照片缺失、定位异常、骑手失联、用户异议和自动完结后的售后。

## 15. 需求覆盖审计与最终文档自检

工程师开始执行前，必须建立一张可追踪矩阵，至少包含：需求编号、产品决策、状态/配置、数据库字段或事实、API、前端页面、后台页面、权限、审计、测试、监控指标、Runbook、验收人和证据文件。建议使用以下固定编号，避免“做了功能但漏了联动”：

| 编号 | 需求主题 | 最低覆盖范围 |
|---|---|---|
| E01 | 真实手机号 | 订单快照、窗口、用户/骑手/后台展示、完成后隐藏、权限和审计 |
| E02 | 跑腿禁用站内 IM | 创建/查询/通知/历史迁移/前端入口/回归测试 |
| E03 | 强制定位 | 接单同意、首点、持续上报、异常、停止节点、配置和保留 |
| E04 | 取货照片 | 策略快照、上传、可见性、审核、补拍、哈希、保留 |
| E05 | 送达照片 | 策略快照、送达前门禁、用户/后台证据、失败救援 |
| E06 | 四位收货码 | 哈希、错误上限、锁定、完成方式、人工核验 |
| E07 | 48 小时自动完结 | 倒计时、异议阻断、job、完成方式、标签、通知 |
| E08 | 后台高度可控 | 草稿、校验、发布、版本、回滚、范围、快照 |
| E09 | 用户档案跳转 | 注册/登录/微信手机号/认证/统计/联系记录/权限审计 |
| E10 | V2 兼容与重构 | 调用方盘点、契约同步、无 V1 fallback、迁移和回归 |
| E11 | 真实依赖 | 通知、媒体、定位、队列、数据库、对象存储 staging 证据 |
| E12 | 生产可用 | 监控、告警、恢复、灰度、回滚、事故演练和签字 |

最终文档自检必须执行：

```powershell
Get-Content docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md -TotalCount 40
(Get-Content docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md | Measure-Object -Line).Lines
rg -n "TODO|TBD|适当处理|待定|placeholder" docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md
rg -n "Phase|Definition of Done|需求覆盖审计|V2-only|自动完结|收货码|定位|照片|手机号" docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md
node scripts/v2/assert-v2-only.mjs
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
git diff --check -- docs/superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md
git status --short
```

其中 `rg` 无命中是文档质量检查；V2 门禁命令是工程执行阶段的仓库验证，不得在没有运行结果时声称通过。若门禁因当前工作区已有的无关改动失败，工程师必须保存原始输出，区分基线失败与本计划引入的失败，不能删除无关改动来“修绿”。

## 16. 执行方式与交接说明

### 推荐：Subagent-Driven Development

由主工程师按 Phase 0–7 拆分独立任务，每个任务先写失败测试，再由一个实现代理修改明确的文件集合；主工程师负责审查 diff、运行聚焦测试和门禁，再进入下一个任务。后端领域、迁移、API 契约、用户端、骑手端、后台和验证可以并行，但共享状态机、迁移版本和 OpenAPI 只能由一个负责人合并，避免并发覆盖。

每个任务交付必须包含：

1. 改动文件清单和未改文件说明；
2. 需求覆盖编号（E01–E12）；
3. 失败测试输出、修复后测试输出和全量验证输出；
4. 数据库迁移/回滚说明；
5. 权限、租户、隐私和审计说明；
6. 已知风险、未验证外部依赖和下一步；
7. 独立 commit，commit message 说明领域和验证范围。

### 备选：Inline Execution

如果团队不使用代理，由一名工程师按本计划顺序执行。不能为了省时间跳过 Phase 0 盘点、失败测试、迁移验证、契约同步、真实 provider staging、恢复演练和 Definition of Done。任何“后续补测试”“先上线观察”“后台先写死默认值”“先保留旧接口以后再删”的方案都不符合本计划。

### 本轮交付边界

本轮只完善本实施文档，没有修改业务代码、数据库迁移、OpenAPI、前端、后台、配置或部署文件。工程师应从 Phase 0 开始，在当前 V2-only 工作区中执行；执行前先保护现有无关改动并创建独立分支/工作树，完成后以当轮命令输出和外部依赖证据为准报告真实状态。

