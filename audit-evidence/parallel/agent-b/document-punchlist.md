# 全文档遗留项核对清单（document-punchlist）

- 核对者：Agent B（审计核对角色，只读核对，未改任何源代码）
- 核对时间：2026-09-22 深夜 ~ 2026-09-23 00:40（HEAD=44922e04，分支 `codex/v2-agent-e`）
- 输入：`audit-evidence/parallel/agent-{a,c,d,e,f}/agent-report.md` 的 remaining/阻塞节 + 审计文档 `docs/architecture-v2/V2-DELIVERY-AUDIT-2026-09-22.md`（§10.4、§6.5）
- 方法：原文摘录（报告文件+行号）→ 逐条到代码/门禁核实 → L6/L7/L8 包含性核验（git cherry / rev-list / worktree status）
- **重要口径**：共享工作树仍有并行会话实时写入（本核对进行期间 `openapi.yaml` 于 00:35 被写入新路由）。本文所有"工作树已解决"均指**共享树未提交状态**，须按 §6.5.2 检查点提交后才算交付事实。

## 0. 读数速览

| 指标 | 数值 |
|---|---|
| 遗留项总数（A6+C3+D7+E4+F6+B5） | **31** |
| 已被后续工作解决（工作树内，未提交） | **7** |
| 仍开放 | **24** |
| ├ 可本地实现 | 8 |
| ├ 需 staging | 7 |
| └ 需跨单元/需拍板 | 9 |
| L6/L7/L8 包含性 | **三支全部未包含**（18 / 51 / 49 个提交不在 HEAD，patch 等价 0） |

---

## 一、Agent A 遗留项核对（agent-a/agent-report.md:184-209）

### A-1 A3 真环境证据未产生 —— 仍开放（需 staging）
- **原文**（:186-189）："A3 真环境证据未产生（双实例 HTTP/WS/SSE 抓包、断线重连、重复投递、跨副本广播、`Last-Event-ID` 续推实测）：本机无 Docker/MySQL/RabbitMQ/staging。"
- **核实**：环境性事实，无法本地核实真伪；协议层 62 例无容器测试已钉住语义（报告 :92）。
- **处置**：需 staging 窗口（与 B-1/E-1 同窗）。

### A-2 天阙验签实现缺失（Agent C/B）—— 仍开放（需跨单元）
- **原文**（:190-193）："需要 feige-money 的 `PaymentChannel.TIANQUE` 枚举值、MD5 验签+报文翻译适配器……装配前该路由 fail-closed 503。"
- **核实**：**部分推进、核心缺口仍在**。C 已交付 `TianqueCodec`（`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/TianqueCodec.java:30`，MD5 排序签名 + 6 例金样单测）；但 `TianqueCallbackHandler` 只是 web 内嵌端口接口（`PaymentCallbackController.java:98`），全 server-v2 main 代码 **0 处实现**（grep `implements.*TianqueCallbackHandler` = 0），feige-money/feige-infrastructure main **无 TIANQUE 枚举**（grep = 0），bootstrap 无 Bean 装配。路由仍 fail-closed 503（`PaymentCallbackController.java:47,69` ObjectProvider 判空）。
- **处置**：需 C/B 出 handler 实现 + bootstrap 装配（可本地写码，但属他单元契约面）。

### A-3 ChatSessionGateway 生产装配（Agent B）—— 仍开放（可本地实现）
- **原文**（:194-196）："bootstrap 需一行适配把 `InMemoryRealtimeDelivery#registerSession/unregister` 桥到本端口……未装配时 WS 连接 1013 拒绝。"
- **核实**：`ChatSessionGateway` 仅存在于 `feige-web/src/main/java/com/feige/v2/web/ws/`（ChatSessionGateway.java、ChatWebSocketHandler.java）；`feige-bootstrap/src/main` **0 引用** → 未装配。
- **处置**：可本地实现（B 域一行桥接 + 测试）。

### A-4 ReminderStreamPort 生产实现与 reminder.due 生产者（Agent B/E）—— 仍开放（可本地实现）
- **原文**（:197-198）："durable 事件序回放（Last-Event-ID 之后续推）与事件传输消费者接桥。未装配时该路由 fail-closed 503。"
- **核实**：`ReminderStreamPort` 仅存在于 `feige-web/src/main/java/com/feige/v2/web/rest/realtime/`（ReminderStreamPort.java、V2RemindStreamController.java）；feige-infrastructure / feige-bootstrap main **0 实现** → 未装配。
- **处置**：可本地实现（B/E 域：durable 回放实现 + 事件传输接桥）。

### A-5 跨域阻塞（bootstrap test-compile + assert-v2-only）—— 已解决（工作树，未提交）
- **原文**（:199-207）："feige-bootstrap test-compile 失败：已提交的 `AdminReadModelIT.java:472/482` 引用 `requireSubjectType()`……`assert-v2-only` 1 命中：未跟踪的 `HttpAiGatewayAdapterTest.java:35`（`/v1/chat/completions`）。"
- **核实**：两处均已被归属单元在共享树修掉——`AdminReadModelIT.java` 现 **0 处 requireSubjectType 引用**（D 按九主体口径改写，其报告 :44-46 记 30/30 真库绿）；`HttpAiGatewayAdapterTest.java:37` 现用 `/ai-upstream/chat/completions`（B 报告 §5 门禁补记录桩路径已改，assert-v2-only 0 命中）。
- **处置**：随检查点提交收口。

### A-6 AI 默认模型占位常量 —— 仍开放（可本地实现）
- **原文**（:208-209）："AI 默认模型是交付层占位常量（`MODEL_DEFAULT = "feige-default"`）……装配真实网关时由 infrastructure 按配置覆盖（Agent B）。"
- **核实**：`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java:103` 仍为 `MODEL_DEFAULT = "feige-default"`，:398 在用。
- **处置**：可本地实现（B 装配真实 AI 网关时按配置注入覆盖）。

---

## 二、Agent C 遗留项核对（agent-c/agent-report.md:65-68）

### C-1 两应用实例 + 进程重启的同键压测 —— 仍开放（需 staging）
- **原文**（:66）："两应用实例 + 进程重启的同键压测：依赖 staging（W4），内存台架与幂等表单点事实源已覆盖领域语义，真机证据待环境。"
- **核实**：**代码中不存在任何双实例/重启形态的集成测试**。`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/load/` 仅 3 个文件：`V2ConcurrencyGuardIT.java`（单实例 100 并发同键）、`V2LoadHarness.java`、`V2PerformanceBaselineIT.java`；全 bootstrap 测试树 `git grep -iE "second.?instance|two.?instance|双实例|restart"` **0 命中**。单点真库证据（{201=100}、恰好 1 订单）在其日志 `logs/v2-concurrency-guard-it-real-db.log`。
- **处置**：需 staging（W4）；如想在本地先逼近，可后续评估 Testcontainers 双容器同库形态，但按 C 的口径不等价于真机证据。

### C-2 并行会话遗留的跨域破损 —— 已解决（工作树，未提交）
- **原文**（:67）："web/ws、web/rest/realtime 部分新代码曾违反 webLayerIsAdapterOnly 架构规则……AdminReadModelIT、RedisWsNotifyIT 与并行修改中的主代码存在不同步窗口（bootstrap testCompile 间歇为红）。"
- **核实**：架构违规已由 A 整改（其报告自查修复 #6：新增 `web/error/ErrorEnvelopeWriter` + `web/config/V2RealtimeJson` 集中点）——现 `feige-web/src/main/java/com/feige/v2/web/ws/*.java` 与 `rest/realtime/*.java` **无 ObjectMapper 直接持有**（grep = 0）；`RedisWsNotifyIT` 由 D 机械修复（D 报告 changed_files：lambda 受检异常 + @AfterAll throws）；`AdminReadModelIT` 见 A-5。
- **处置**：随检查点提交收口。

### C-3 openapi 错误协议未动 / Retry-After 前端复核 —— 仍开放（可本地实现）
- **原文**（:68）："死锁耗尽复用既有 OPTIMISTIC_LOCK_CONFLICT（409, retryable），无新增错误码……Retry-After 是 HTTP 响应头，不在 openapi body schema 约束内，但建议 Agent F 复核前端错误处理是否读取该头。"
- **核实**：契约侧已在 429 响应声明该头（`packages/api-contract/openapi.yaml:2919-2951`）；但 `apps/admin/src/v2`、`apps/admin/src/api`、`packages/api-core/src` 全部 **0 处** `Retry-After|retryAfter` 引用 → **前端未读取该头**，建议未落实。
- **处置**：可本地实现（F/D 域：api-core 请求层读 Retry-After 退避，或明确登记不采纳的理由）。

---

## 三、Agent D 遗留项核对（agent-d/agent-report.md:125-137 + 审计 §10.4:800）

### D-1 GET /api/v2/admin/exports/{jobId} 取件路由 —— 已解决（工作树，未提交；核对进行期间刚落地）
- **原文**（:126-128）："契约只有 POST /admin/exports 一条路由，导出 worker 的取件入口（AdminExportJobWorker#download……）已在服务端就绪，但契约归 Agent A 所有，本单元不改 openapi.yaml。阻塞条件：A 侧补路由后一行接线。"
- **核实**：核对期间（2026-09-23 00:35 文件 mtime）并行会话已在共享树补齐全链：
  - 契约：`packages/api-contract/openapi.yaml:2704` 新增 `GET /api/v2/admin/exports/{jobId}`（operationId `adminGetExport`，"取件（重推短时效签名下载地址）"，working-tree diff +26 行未提交）；
  - web 层：`V2AdminOperationController.java:211-220` `@GetMapping("/exports/{jobId}")` → `exportJobs.download(operator, PublicId.parse(jobId))`（:215），服务端能力在 `AdminExportJobWorker.java:242`；
  - **但配套未跟上**：`packages/api-contract/generated/typescript/schema.d.ts` **无 adminGetExport**（类型未再生，F-1 的现实例证）；`apps/admin/src/v2/api/admin.ts` 无取件调用；`capability.ts:117-121` 登记文本仍是旧口径"没有任何取件路由……取件路由属于契约侧（Agent A）的缺口"（文件 mtime 2026-09-22 06:51，早于路由落地）。
- **处置**：契约/后端已解决；**前端接线 + capability.ts 摘登记 + 类型再生成仍是开放尾巴**（可本地实现，归 F/D）。另发现一处过期注释：`V2AdminOperationController.java:225-227` ExportCreateRequest javadoc 仍写"没有 worker、契约也没有取件路由"，应随手更正。

### D-2 AdminReadModelIT 真库遍历 —— 已解决（D 报告自标"已解除"）
- **原文**（:129-130）："（已解除）AdminReadModelIT 真库遍历：首轮被并行单元停用；其恢复入编译范围后，本单元已把'导出取值映射'用例更新到九主体口径并跑绿（30/30，真库）。"
- **核实**：与 A-5 同源，文件 0 处 requireSubjectType 引用，与九主体装配一致。
- **处置**：无需动作（随提交收口）。

### D-3 V2AdminExportE2EIT 未覆盖 PAYMENTS/LEDGER/VERIFICATIONS 真库建任务 —— 仍开放（需跨单元）
- **原文**（:131-132）："V2AdminExportE2EIT 未覆盖 PAYMENTS/LEDGER/VERIFICATIONS 三主体的真库建任务断言（种子数据需资金/认证事实，属 C/E 单元的数据域）；三主体的投影列已 DDL 比对。"
- **核实**：属实。`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2AdminExportE2EIT.java` 仅断言 USERS（:45,:56,:141）与 AUDIT_LOGS（:105,:113,:127,:129）；PAYMENTS/LEDGER/VERIFICATIONS 无真库建任务用例。
- **处置**：需跨单元（C/E 提供资金/认证种子事实后补断言；或明确以"DDL 比对 + 同一 fetch 路径"口径降级关闭，须维护者拍板）。

### D-4 平台级导出（tenant_id NULL）口径未决 —— 仍开放（需拍板）
- **原文**（:133-134）："平台级导出……worker 显式拒绝执行（VALIDATION_FAILED，fail-closed）：跨校导出'给谁看'的口径仍是未决口径（与 capability.ts 里 stats/overview#topN 同源），须先定口径再实现。"
- **核实**：fail-closed 在位：`AdminExportJobWorker.java:128-130` `tenantId()==null → VALIDATION_FAILED("平台级导出任务（租户为空）没有可收窄的学校范围，拒绝执行")`。
- **处置**：需拍板（产品/维护者定"跨校导出给谁看"口径后才能实现；拒绝式兜底已就绪，不阻塞关闭）。

### D-5 板块 description、活动 location/coverMediaId 无列 —— 仍开放（需跨单元，可选）
- **原文**（:135-137）："板块 description、活动 location/coverMediaId 无列：按审计规则未走'先留在库里'路线，服务端响亮拒绝 + 前端隐藏输入框 + capability.ts field 登记在册。若产品上要支持，须由 Agent E 出迁移。"
- **核实**：登记在位：`apps/admin/src/v2/views/shared/capability.ts:125-143` 三条 field 登记（boards#description :125、activities#location :132、activities#coverMediaId :139，均注明"服务端对非空值 400 响亮拒绝"）。
- **处置**：需跨单元（仅当产品确认要支持时由 E 出迁移；当前拒绝式兜底已构成可关闭状态）。

### D-6 RESET_CREDENTIAL 固定 CAPABILITY_NOT_CONFIGURED —— 仍开放（需跨单元/拍板；审计 §10.4:800 点名）
- **原文**（审计 :800）："`V2AdminModerationController`：RESET_CREDENTIAL 等明确能力缺口。……工程师必须二选一：实现真实领域闭环并提供契约、集成、E2E 证据；或同步从 OpenAPI、前端入口、能力清单和验收范围移除。"
- **代码上下文**（`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminModerationController.java:173-177`，UserAction 枚举 :186）：
  ```java
  case RESET_CREDENTIAL -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
          "重置密码在 V2 没有可用的凭据通道：唯一的改密入口 changePassword 要求 currentPassword"
          + "（本人自助），而面向用户的三条投递渠道（websocket/sms/push）在 "
          + "V2PlatformConfiguration 里全是 UnconfiguredNotificationChannelAdapter 桩——"
          + "给管理员一个『设成新密码却没人能知道它』的动作，等于制造一个无法登录的账号");
  ```
- **依赖能力现状**：① 领域侧缺口仍在——identity 域唯一改密入口 `changePassword` 强制 currentPassword（`feige-identity/src/main/java/com/feige/v2/identity/application/IdentityApplicationService.java:406`），无管理员侧重置用例；② **但注释里的"三条渠道全是桩"理由已过时**：B 本轮已交付真适配器并条件装配（`V2PlatformConfiguration.java:373-428`——WS=RedisWsNotificationChannelAdapter :379、SMS=HttpNotificationChannelAdapter.Sms :397、PUSH=HttpNotificationChannelAdapter.Push :418，`@ConditionalOnProperty` 关闭时才回落桩 :386/:407/:428，11 项能力"真适配器/拒绝式桩"严格互补，见 B 报告自查 #8）。
- **处置**：需跨单元/拍板——要么 identity 出"管理员重置+强制投递一次性凭据"用例（依赖渠道开关在 staging 真配），要么按 §10.4 从契约/前端入口/能力清单移除该动作；无论哪条路，**这段注释都应更新**（桩的说法已不成立）。

### D-7 EDITED 评价裁决固定 CAPABILITY_NOT_CONFIGURED —— 仍开放（需跨单元/拍板）
- **代码上下文**（同文件 :230-231，Verdict 枚举 :240）：
  ```java
  case EDITED -> throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of(
          "评价改写用例尚未装配（评价正文不可由管理员编辑，仅支持隐藏/恢复）");
  ```
- **依赖能力现状**：域内确实无改写能力——全 server-v2 main 代码 grep `editRating|rewriteRating|amendRating` = 0；评价域只有 hide/restore（同文件 :228-229）。该 503 是"能力登记即交付"被审计 §10.4 点名禁止的形态之一（审计虽只点名 RESET_CREDENTIAL，同一"二选一"规则覆盖 EDITED）。
- **处置**：需拍板——评价正文是否允许管理员改写是产品口径；若否，按 §10.4 从契约/前端移除 EDITED 取值（可本地实现）；若是，需评价域新增改写用例（需跨单元）。

---

## 四、Agent E 遗留项核对（agent-e/agent-report.md:67-81）

### E-1 staging 真切换演练（Task 15 全量）—— 仍开放（需 staging）
- **原文**（:69-71）："本机只有单容器 compose 栈，没有 staging 拓扑；已交付的是编排 DryRun 8/8 + 单库快照/恢复/对账的 maven 排练 + recovery-drill 45 断言。阻塞条件：staging 环境就绪。"
- **核实**：环境性事实；其 DryRun 转录 `cutover-dryrun/20260922T064037Z/transcript.txt` 与 recovery-drill 45/45（`recovery-drill-run2.txt`）在证。
- **处置**：需 staging（W4）。

### E-2 全量 reactor + assert-surefire-ran 未跑 —— 部分收口，仍开放（需跨单元）
- **原文**（:72-76）："HEAD 9389610e 本身编译不过……本轮验证在 disposable detached worktree 进行并用 pom testExcludes 把该文件排除出窗口。阻塞条件：在途改动由归属单元提交收敛后，由 F 跑全量。"
- **核实**：B 已在共享树复跑大部分口径（B 报告 §5：其余 10 模块 1753/1753、bootstrap 默认 124/124、bootstrap -Pintegration 231→232 全绿），**但正式 `node scripts/v2/assert-surefire-ran.mjs` 门禁读数仍无人登记**；且该门禁按 AGENTS.md 须在 `mvn test` 之后跑、以 surefire 报告为准。
- **处置**：需跨单元——检查点提交全部落地后由 F 跑全量 + assert-surefire-ran 并存证（可本地执行，但依赖提交收敛）。

### E-3 生产切换（Task 16）与 V1 隔离（Task 17）—— 仍开放（按审计排期，非现在）
- **原文**（:77-78）："按审查要求本就不允许现在做；已交付前置工具（V1 依赖清单 + DryRun），V1 一字未动。"
- **核实**：工具在位：`scripts/v2/v1-dependency-inventory.mjs`、`v1-inventory-run.txt`。
- **处置**：需 staging/生产窗口（W4 之后），按审计排期执行。

### E-4 其他执行单元持续修改共享树 —— 已关闭（流程性）
- **原文**（:79-81）："本报告所有读数是'HEAD + 我的提交'在 worktree 里的干净口径，与主树实时状态可能有差异。"
- **核实**：环境事项，随 §6.5.2 检查点提交与 worktree 纪律消除；本核对即以"HEAD + 工作树"双重口径复核。
- **处置**：无需动作。

---

## 五、Agent F 遗留项核对（agent-f/agent-report.md:53-78）

### F-1 重新生成 TypeScript 类型 —— 仍开放（可本地实现；且已被 D-1 变成现实欠账）
- **原文**（:54-56）："Agent A 的契约源未稳定，本单元未重新生成 TypeScript 类型……当前 apps/admin/src/v2/api 全部从 packages/api-contract/generated/typescript/schema 引用既有生成物……待 A 交付后重跑契约生成 + 本报告全部命令。"
- **核实（再生机制）**：机制在 `packages/api-contract/package.json` scripts：
  - `api:generate` = `openapi-typescript openapi.yaml --output generated/typescript/schema.d.ts`（openapi-typescript ^7.13.0）；
  - `api:check` = 同源加 `--check`（可作门禁）；
  - 生成物**已入库**（`packages/api-contract/generated/typescript/schema.d.ts` 为 tracked 文件）；消费方 `apps/admin/src/v2/api/{admin,auth,money,client}.ts` 以相对路径 import 该生成物（admin.ts:8 等）。
  - 注意：仓库根 `scripts/export-openapi.sh` 是 **V1 侧文档导出**（localhost:8082/v3/api-docs → docs/api/openapi.json），与 V2 类型再生无关，勿混淆。
  - **现状**：工作树 openapi.yaml 已领先生成物（adminGetExport 不在 schema.d.ts，grep = 0）——再生欠账已实际发生。
- **处置**：可本地实现：`pnpm --filter @feige/api-contract api:generate`（或 api:check 先验漂移）+ 复跑 F 报告的 type-check/test/build 套件。

### F-2 存量 flaky 两处 —— 仍开放（可本地实现）
- **原文**（:57-62）："apps/mini-program/src/app.spec.ts「应调用 syncLocaleToBackend 同步语言偏好」在整机高负载时偶发失败……apps/admin/src/views/dashboard/index.spec.ts「loads all dashboard datasets」在满负载时偶发 5s 超时……建议归属单元放宽 testTimeout 或隔离落盘 IO 后复测。"
- **核实**：两文件均在（`apps/mini-program/src/app.spec.ts`、`apps/admin/src/views/dashboard/index.spec.ts`）；时序型缺陷无法静态复核，登记口径与 F 一致。
- **处置**：可本地实现（放宽 timeout / 隔离 IO 后复测）。

### F-3 page-builder 66 条 BUG-4 例外 —— 仍开放（需跨单元）
- **原文**（:63-67）："scripts/check-frontend-bugs.mjs 余下 66 条 BUG-4 全部位于 apps/admin/src/views/page-builder/（……§6.2 未将该目录划入任何 Agent 的允许修改范围）……待页面装修域归属方按同一模式接入 @feige/i18n 后归零。"
- **核实（实跑读数）**：`node scripts/check-frontend-bugs.mjs` 当前 = **0 错误、66 提示**（"检查 136 个 .vue 文件, 66 个提示"），与 F（:23）和 D（:41）报告的读数一致；抽样的提示行全部位于 `apps/admin/src/views/page-builder/renderers/*.vue`。
- **处置**：需跨单元（页面装修域归属方接入 i18n；v2/views 已归零，无回归）。

### F-4 Task 12/13 流式/实时客户端联调 —— 仍开放（需跨单元 + staging）
- **原文**（:68-70）："SSE 续传、WebSocket 重连、支付处理中页面、导出下载过期……依赖 A（协议端点）与 B（真实基础设施）先交付……实时客户端接入在 A/B 合入集成分支后进行。"
- **核实**：依赖事实成立——A-3/A-4 的生产装配仍未做（见上），导出取件前端也未接（D-1）。
- **处置**：需跨单元（A/B 合入集成后联调；真环境部分再叠加 staging）。

### F-5 共享工作树并发写入（HttpAiGatewayAdapterTest V1_ROUTE 间歇命中）—— 已解决（工作树，未提交）
- **原文**（:71-76）："另一并行会话……实时写入半成品测试文件，其中的 '/v1/chat/completions'……间歇性触发 assert-v2-only 的 V1_ROUTE 命中……该文件的豁免登记或改写由 B 单元完成后……终态读数以检查点提交后为准。"
- **核实**：B 已把桩路径改为 `/ai-upstream/chat/completions`（`feige-infrastructure/src/test/java/com/feige/v2/infrastructure/ai/HttpAiGatewayAdapterTest.java:37`，B 报告门禁补记：assert-v2-only 0 命中）。
- **处置**：随检查点提交收口。

### F-6 E2E（Playwright）与 staging 级验证 —— 仍开放（需 staging）
- **原文**（:77-78）："本机无可用的 V2 后端进程……apps/admin/e2e 无法产生可信读数；不把'未跑'记为'通过'。"
- **核实**：环境性事实。
- **处置**：需 staging。

---

## 六、Agent B（本单元）自查遗留核对（agent-b/agent-report.md:47-51,146-151）

### B-1 staging 真供应商证据 —— 仍开放（需 staging，W4，同 A-1/E-1）
### B-2 共享树全量 `mvn -Pintegration test` —— 部分收口，仍开放（可本地实现，与 E-2 同一动作）
- **原文**（:148）："全量稳定复跑需各会话按 §6.1 worktree 化"。核实：B 已完成 1753+124+232 口径（§5 表），剩余为检查点提交后的正式复跑。
### B-3 AMQP 遗留消费线程 Connection refused WARN 刷屏 —— 仍开放（可本地实现，可观测性改进）
- **原文**（:49）与 :144（8063 行 WARN 刷屏）。
### B-4 resilience4j 熔断对 HTTP 5xx 覆盖缺口 —— 已解决（工作树，未提交）
- **原文**（:150）："当前熔断器只把传输层异常计入失败率……登记为后续增强。"
- **核实**：现工作树 `ResilientHttp.java:22-26` javadoc 明确"熔断覆盖传输故障与可重试状态：连接失败与 429/5xx 都在熔断器内抛出并计入失败率"；实现 :95-101 在 `executeSupplier` 内对可重试状态抛 `RetryableStatusException`（:100 注释："否则'连吃 5xx'永远只被重试封顶，熔断器形同虚设"）——正是 B 建议的修法，已被（后续会话）落地。
### B-5 k8s-v2 其余能力环境变量 —— 部分收口，仍开放（需 staging）
- **核实**：`k8s-v2/base/backend-configmap.yaml:24-25` 已有 `EVENTS_TRANSPORT: "rabbit"`、`RABBIT_CONFIRM_TIMEOUT: "5s"`；`docker-v2/docker-compose.yml:317-318` 同。OSS_*/VIRUS_SCAN_*/AI_GATEWAY_* 等仍待 staging 拓扑接线（application.yml 键已备齐）。

---

## 七、L6/L7/L8 分支包含性核验（审计 §6.5）

结论：**三个分支的全部内容均未包含进当前 HEAD**（HEAD=44922e04，分支 `codex/v2-agent-e`）。三者均非 HEAD 祖先；`git cherry` 无一个 patch 等价（`-`）提交；`git branch --list "*integration*"` 为空——**审计要求的 `codex/v2-integration` 集成分支尚不存在**，§6.5.3 的 L6→L7→L8 顺序合并从未开始。

| 分支 | tip（实测） | 不在 HEAD 的提交 | 其中 merge | cherry 全 `+` | 变更面(vs merge-base) | worktree 状态 |
|---|---|---|---|---|---|---|
| `qoder/L6-0921` | `bcee0787`（已超出审计登记的 `77839283`，后续仍有 17 笔 VC-150~VC-157 资金/交易工作） | **18** | 0 | 18/18，0 等价 | 24 文件 | 干净（Temp/fg-L6-campus） |
| `qoder/L7-0921` | `893e3ca7`（已超出审计登记的 `4487d61d`，后续 VC-160~VC-169 契约门禁/证据工作） | **51**（42 非 merge） | 9（均为"并入主树"节点） | 42/42，0 等价 | 89 文件 | 干净（AppData/fg-L7-campus） |
| `qoder/L8-0921` | `28d58bea`（与审计登记一致，VC-175/176 部署备份监控） | **49** | 0 | 49/49，0 等价 | 183 文件 | **不干净**：5 改 + 1 未跟踪（见下） |

命令与读数（复跑口径）：
- `git rev-list --count HEAD..qoder/L6-0921` = 18；L7 = 51；L8 = 49
- `git cherry HEAD qoder/L6-0921 | grep -c '^+'` = 18 / `^-` = 0；L7 = 42+/0-；L8 = 49+/0-
- `git merge-base --is-ancestor qoder/L6-0921 HEAD` → 非祖先（L7/L8 同）
- L8 未提交内容（审计 §6.5.1 警告的"分支指针不包含的修改"至今仍在）：`docker-v2/docker-compose.yml`、`docs/evidence/VC-175/mutate-c10-c11.mjs`、`scripts/v2/backup-v2.sh`、`scripts/v2/check-metrics-contract.mjs`、`scripts/v2/restore-drill.ps1`（均 M）+ `docs/evidence/VC-175/pushgateway-wire-check.cjs`（??）。**合并 L8 前必须先在其 worktree 形成检查点提交或登记不纳入**。

未包含提交的主题（抽样，按分支）：
- L6（18 笔全列见 `git log --oneline HEAD..qoder/L6-0921`）：资金/交易真库测试与生产缺陷修复——AI_TOKEN_REFUND 单边冲回方向修复（bcee0787/f35122e1）、跑腿接单凭证时序+收益分录方向（0af4406c）、仲裁单读路径补解密+支付事实改读 biz_id（23b24b54）、rider_income_minor NULLable（d1c9c432）、并发结算台架失真（9c200cdf）、充值 E2E 全链（b1d3f21e）、EXECUTION-STATUS 状态源重写（0aad1568）等。
- L7（51 笔，主题为契约门禁/零样本判据/证据连续性）：generated-sync 脱钩判红（f9010df1/3a378323）、变异 89 项整批重跑（5da1497f）、check-contract-sync --selftest 判真（7500130d）、assert-v2-only/check-schema-catalog --selftest 落地（5ea68ac2）、小程序本人改密接入（43fe6460）、env-guard 判据（9676e7de）等。
- L8（49 笔，主题为部署/备份/恢复/监控）：备份位点段空文件缺陷（bc756f2a/16e86073）、promtool 台本收进证据（371c1e56/e694a8a8）、C10/C11 告警判据（12f3a2be）、CRLF 判红按 .gitattributes 分类（8bab212c）、X-21 双泳道同修空备份（9073e615）等。

**处置**：按 §6.5.3 在独立 `codex/v2-integration` 上按 L6→L7→L8 `--no-ff --no-commit` 逐支合并并逐支验收；L7 与 L8 在 `scripts/v2/check-contract-sync.mjs`、L6 与 L8 在 `docs/architecture-v2/EXECUTION-STATUS.md` 有双方改动（审计 :655-661 点名），必须双保留合并，不得只留一方。L6/L7 tip 已超出审计登记基线，合并验收前应以最新 tip 重新登记分支事实（§6.5.1 表格刷新）。

---

## 八、统计与建议顺序

**遗留项 31 项**：
- 已解决（工作树，待检查点提交）：**7** —— A-5、C-2、D-1（契约+后端侧）、D-2、E-4、F-5、B-4
- 仍开放 **24**：
  - **可本地实现（8）**：A-3（ChatSessionGateway 桥接）、A-4（ReminderStreamPort 实现）、A-6（MODEL_DEFAULT 配置化）、C-3（前端读 Retry-After）、B-2/E-2（检查点后正式全量+assert-surefire-ran）、B-3（AMQP WARN 刷屏）、F-1（类型再生成 + D-1 的前端接线尾巴）、F-2（两处 flaky）
  - **需 staging（7）**：A-1（A3 真环境证据）、C-1（双实例+重启压测）、E-1（staging 切换演练）、E-3（Task 16/17）、B-1（真供应商证据）、B-5（k8s-v2 其余变量）、F-6（E2E/staging）
  - **需跨单元/需拍板（9）**：A-2（天阙 handler 实现+装配）、D-3（导出三主体真库断言）、D-4（平台级导出口径）、D-5（三字段迁移，可选）、D-6（RESET_CREDENTIAL 二选一）、D-7（EDITED 二选一）、F-3（page-builder i18n）、F-4（流式/实时联调）、（E-2 计入上格）

建议推进顺序：
1. 检查点提交（含本清单核实的 7 项"工作树已解决"）→ 跑 F-1/B-2/E-2 的正式门禁读数；
2. 本地实现 8 项可本地项（其中 F-1 因 D-1 新路由已从"预防性"变成"必须"）；
3. 建 `codex/v2-integration` 按 L6→L7→L8 合并（先让 L8 worktree 收口），双保留 check-contract-sync.mjs 与 EXECUTION-STATUS.md；
4. 需拍板的 4 项（D-4/D-6/D-7/D-3 降级与否）集中决策后，剩余 staging 项打包进 W4 窗口清单。
