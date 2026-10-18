# V2 执行状态与实证据台账

> **历史快照（2026-10-18 标注）**：本文件正文停在 2026-09-21 基线（HEAD=`234e3f5b`，最后提交 2026-09-23），
> 此后仓库已推进到 V94 与 10-18 工作区在途改动；文中环境事实（Node v22.18.0、Docker 运行中）与当前不符。
> **引用前请以代码、`scripts/v2/` 门禁现读和 `audit-evidence/20261018-*/` 归档为准**；本快照仅作历史记录保留，不改正文。

> 唯一真相来源：本文件 + `audit-evidence/<task-id>/<文件>`。
> 规则（主执行文档 §Global Constraints）：只有真实命令与真实输出才能标记"已验证"；
> 缺环境就写"待环境"，不得用 mock、编译通过或"应该可以"代替。
> 最后更新：2026-09-21（§0 环境事实与 §1 逐任务表由 L6 按 §6~§12、HANDOFF §23~§24 与提交历史重写；
> 重写基线 HEAD=`234e3f5b`，隔离树 fg-L6-campus。旧 §1 停在最早一轮、与 §6~§12 直接矛盾，
> 该问题由 approval 执行文档 2026-09-20 §2.2/§6.4 立项，指定 L6 重写——本轮交付）

## 0. 环境事实（影响所有结论）

| 项 | 状态 | 证据 / 影响 |
|---|---|---|
| Java 21.0.11 (Temurin) | 可用 | `java -version` / `mvn -v` |
| Maven 3.9.16 | 可用 | `mvn -v` |
| Node v22.18.0（仓库门禁）/ pnpm 10.0.0 | 可用 | `node -v` / `pnpm -v`（2026-09-21 实测：node 门禁脚本在 v22.18.0 下复跑通过） |
| Maven Central / npm 可达 | 是 | `curl repo1.maven.org → 200`、`registry.npmjs.org → 200`；V2 新依赖（jOOQ、ArchUnit、Testcontainers、Resilience4j）均成功解析并编译 |
| Docker 守护进程 | **运行中**（2026-09-21 复测；2026-09-18 初版文档记录的"未运行"已过期） | `docker ps`：feige-v2-rabbitmq（healthy）、feige-v2-dev-redis Up；本地已有 mysql:8.4 与 testcontainers/ryuk:0.12.0 镜像 ⇒ Testcontainers 真库 IT 为常规手段（实例：§8 EventDeliveryIT、本轮 VC-150 判定用例真跑） |
| 本机 MySQL/Redis/RabbitMQ | MySQL 无本机实例；Redis 以容器映射 6379；RabbitMQ 容器端口未映射宿主 | 真库依赖统一走 Testcontainers 拉起 mysql:8.4，不依赖本机实例 |
| staging / 生产环境 | **不可达** | 本会话未持有任何环境凭据与部署通道 |
| PowerShell | 仅 Windows PowerShell 5.1；`pwsh` 不存在 | 影响 `scripts/v2/*.ps1` 的验证方式 |

**直接后果（2026-09-21 口径）**：Docker 可用后，Testcontainers 真库 IT 已是常规验证手段
（Task 6 真 broker 链路自 §8 起解除"无法给 PASS"的登记）；仍只能"代码 + 待环境"的是
Task 14~16 的真实源库/staging/生产动作、Task 3 的 `V2SchemaInstallIT`/`FlywayBaselineTest`
（环境已具备、**尚未复跑**，归 Task 3 尾巴）与 kubectl 相关验证。

## 1. 逐任务状态

> 本表 2026-09-21 由 L6 重写（依据：本文 §6~§12、HANDOFF §23~§24、`git log` 提交历史；
> 每格证据路径均已逐一核实存在于树中，基线 HEAD=`234e3f5b`）。
> 状态口径沿用本文规则：只有真实命令与真实输出才写"已验证"；红线任务（14~17）不因任何门禁绿而改变。
> 近期门禁快照（HANDOFF §23.2，全部为真实复跑）：单测 1537 绿 / `-Pintegration` 63 例 / spotbugs 0 /
> 契约棘轮 110/3 / schema-catalog 22 迁移·110 表·0 problems / assert-v2-only hits=0。
> 本轮（2026-09-21 L6）复跑读数：单测 **1537 与基线一致**（修复 ConcurrentRefundTest 台架失真后 ×2 复跑确认）；
> `-Pintegration` **76 例全绿 + 0 skipped**
> （63 基线 + VC-150 判定 3 条解挂 + VC-153 biz 归属 4 条 + VC-155 真库并发结算 2 条 + VC-156 二手仲裁全链路 1 条
> + 充值 E2E 1 条 + 管理员强制完成 1 条 + VC-157 跑腿全生命周期 1 条 + AI 额度冲回平衡 1 条）；spotbugs 0；
> schema-catalog **24 迁移** / 110 表 / 0（V24 合入）；assert-v2-only hits=0；contract-sync 通过（棘轮 110/3 未抬）。

| Task | 范围 | 状态 | 证据路径 | 剩余缺口 |
|---|---|---|---|---|
| 0 | 分支 + ADR + 依赖规则 + 迁移矩阵 + V1 清点 | 已交付（文档类） | `docs/architecture-v2/{ADR-001..004,DEPENDENCY-RULES,MIGRATION-MATRIX}.md`、`docs/architecture-v2/inventory/{apis,tables,events,risks}.tsv` | 矩阵签字栏待各角色填写 |
| 1 | V2 Maven 模块与依赖边界 | 已验证（门禁绿） | `server-v2/pom.xml` + 11 模块 pom；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/architecture/V2ModuleArchitectureTest.java`（9 条规则）+ 同目录 `V2ArchitectureCoverageTest.java`（R10，7 例）——旧表"failOnEmptyShould 7 failed / 编译被 identity 阻断"已过时（§6 全量 403 例起全绿，§23 达 1537） | 无 |
| 2 | Kernel 标准 | 已验证 | `server-v2/feige-kernel/src/test/java/com/feige/v2/kernel/{MoneyTest,PublicIdTest,CursorCodecTest,TimeAndErrorTest}.java`——每次 reactor 构建真实复跑（§2 记录的 21 例全绿；§23 快照 1537 例含之）。旧表引 `audit-evidence/task-2/kernel-test.log` **该文件在树中不存在**，属历史引用失实，本轮勘误 | 证据落盘欠账：kernel 首轮验证日志未归档 `audit-evidence/`（结论本身可由复跑再现） |
| 3 | V2 数据库基线与 Schema Catalog | 结构已验证；安装 IT 待真跑 | `audit-evidence/task-3/schema-catalog.txt`；`node scripts/v2/check-schema-catalog.mjs`（2026-09-21 本轮实测：23 迁移 / 110 表 / problems=0）；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/db/{V2SchemaInstallIT,FlywayBaselineTest}.java` | `V2SchemaInstallIT`（空库安装 + 重复零变更 + 唯一键拒绝）**尚未真实跑过**——Docker 已可用（§0），复跑归 Task 3 尾巴（L8）；`FlywayBaselineTest` 旧记"7 项未跑"已刷新：本轮全量单测实测 **6 例全绿**（旧表计数失实，实际 6） |
| 4 | 身份/租户/学生认证 | 已交付（含真库竖切片） | `audit-evidence/task-5-9/LEDGER-2026-09-19.md`（identity 40 例）；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/identity/{IdentityVerticalSliceIT,LoginLockoutVerticalSliceIT,RegisterAtomicityVerticalSliceIT}.java`；§7（登录锁定持久化、注册真原子、membership 确定性） | 无 |
| 5 | OpenAPI 与外部协议适配 | 已交付 | `packages/api-contract/openapi.yaml`；`node scripts/v2/check-contract-sync.mjs`（2026-09-21 实测通过：A 棘轮 110、B 侧 29 Controller 112 Mapping）；`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/PaymentCallbackController.java` + `server-v2/feige-money/src/test/java/com/feige/v2/money/PaymentCallbackWiringTest.java`（回调链已落地，旧表"money 端口未落地"过时） | §23.3 剩余 3 条 auditLogId 响应漂移（归 Task 11 审计矩阵，见下） |
| 6 | Outbox/Inbox/回调 Inbox/任务平台 | 已交付（真 broker 实证） | `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/events/EventDeliveryIT.java`（真 MySQL + 真 RabbitMQ 4/4：幂等/重投/DLX/死信表）；`server-v2/feige-platform/src/test/java/com/feige/v2/platform/{OutboxCrashRecoveryTest,InboxIdempotencyTest}.java`；`docker-v2/rabbitmq/definitions.json`（vhosts + x-max-priority 双修复，16/16 队列） | 事件业务处理器第二批（W5）；DLX→人工授权→重放 IT |
| 7 | 支付/钱包/账本 | 已交付 | `audit-evidence/task-7/money-readpath-it-fullrun.txt`；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/money/{MoneyLedgerVerticalSliceIT,MoneyTransactionAtomicityIT,MoneyJobLeaseAndTopUpIT,MoneyReadPathsIT}.java`（真库）；`server-v2/feige-money/src/test/java/com/feige/v2/money/LedgerInvariantTest.java`（9 例，含红冲/幂等/链校验）、同目录 `ReconciliationTest`、`ConcurrentRefundTest`、`MoneyDurableJobWorkerTest`；§17 四类 durable job 领域出口 | `ConcurrentRefundTest` 偶发翻红（§23.5-4）**根因已修复（VC-154）**：两层成因——① 旧断言"成功响应恰好 1 个"与结算 at-least-once 幂等重放语义冲突（已由语义化断言修正）；② `MoneyWorld.unitOfWork=Passthrough` 无事务隔离/回滚，全量负载下并发线程读到彼此未提交的在途结算单双双投递分录（单跑 5×5 绿但全量翻红，先红 transcript `audit-evidence/VC-154/red-before-fix.txt`；**VC-152 的"5×5 可关闭"结论已公开收回**）。修复=MoneyWorld 换串行化事务替身（兑现"内存端口等价于数据库行锁语义"），修复后单跑×10 + 全量单测×2 复跑绿；崩溃恢复三类证据在位——此前登记的"money worker 真库崩溃注入 IT 未做"系**误登记**：`MoneyJobLeaseAndTopUpIT` 的"到期（持锁 worker 崩溃）后后来者可接管"正是真库上的崩溃注入语义；`payment_order.biz_type/biz_id` 真库 IT 已补（VC-153：`PaymentBizRefIT` 4 例，落库回读/充值可空/未登记拒收/状态推进不丢归属）；两条资金红线本轮复核守住（Redis 仅加速不作为永久事实——`IdempotentCommandRepository.java:10` javadoc；money 主代码 `afterCommit` 0 命中）；余项已清零：二手退款→仲裁→强制完成全链路真库 IT 已补（VC-156 `SecondhandArbitrationChainIT`，money+commerce 双上下文闭环，**首跑撞出并修复两个生产缺陷**——仲裁单读路径缺解密、`JooqPaymentQuery` 读残留旧列 business_id，先红 `audit-evidence/VC-156/red-before-fix.txt`）；真库并发结算 IT 已补（VC-155 `ConcurrentSettlementIT`：四线程真事务交叠恰好一次资金移动）；崩溃恢复三类证据（崩溃恢复/并发/反向分录）全部在位 |
| 8 | 二手/跑腿状态机 | **已交付，真库全链可用**（VC-150 修复落地） | `audit-evidence/task-8/errand-paid-at-fix.txt`（paid_at 缺列 V21 修复）；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/commerce/{CommercePlaceOrderAtomicityIT,CommerceReadPathsIT,CommerceV18AdaptersIT}.java`；V24 已合入迁移链（rider_income_minor NULLable + 非完成态 0 值清洗），`CommercePartyPagingCursorIT` 跑腿半区解挂真库 3/3 绿、`ErrandRiderIncomeNullContractIT` 3/3 绿 | 无（Task 8 出口判据闭环；证据：`audit-evidence/VC-150/`） |
| 9 | 内容/社交/访问策略 | 已交付 | `audit-evidence/task-5-9/LEDGER-2026-09-19.md`（content 88 例 + 举报折叠等 10 项实质缺陷修复）；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/social/{SocialCommentRollbackIT,ProfilePrivacyReadPathsIT}.java` | content 缓存命中路径 E2E（W3：Redis 写→命中→verification 不丢） |
| 10 | 媒体/审核/搜索/AI/通知 | 部分（事件侧已实证，AI/媒体/搜索 fail-closed） | `audit-evidence/task-10/event-business-processors.txt`（通知 5 类 + 搜索镜像 2 类，队列 WARN 8→5）；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/event/{NotificationEventHandlersTest,SearchIndexMirrorHandlerTest}.java` | §24 W4：AI 会话/用量落地、媒体上传管道收口、搜索降级读 IT；W5 第二批处理器（社交→通知、统计、重放） |
| 11 | 课程/评价/运营/管理后台 | 大部分落地（漂移 135→3，棘轮同步） | 本文 §10~§12 与 HANDOFF §20~§23（三批类型化：boards/announcements/pages/activities/courses/ratings/feedback + users/contents/orders）；`scripts/v2/check-contract-sync.mjs` 的 `RESPONSE_DRIFT_MAXIMUM=3`（只许降不许涨） | 剩余 3 条 = `POST /admin/{users,contents,orders}` 的 auditLogId 审计矩阵：扩 `SensitiveAction` 枚举 + 接 `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminAuditService.java`（现零调用方）——**归属 feige-web/platform（W1/L8 名下），非交易与资金泳道**；另 admin/users·orders 真库 IT 待补（W1） |
| 12 | 前端 V2 API 层和关键页面 | 进行中（骨架 + 首批页面已交付） | `audit-evidence/task-12/admin-verification-page.txt`；`apps/mini-program/src/v2/`（29 文件：7 页面）、`apps/admin/src/v2/`（13 文件：审核/订单只读/认证审核）；前端 type-check + test 全绿（§8 记录：admin 84 文件 / mini 128 文件） | §24 W6/W7 剩余页面；后端未接线时契约同步 B 侧必须 SKIP 而非假绿（approval 执行文档 L7 卡口径） |
| 13 | 观测/限流/配置/发布 | 部分（代码 + 真进程冒烟 + 静态校验） | HANDOFF §18（真进程冒烟：抓到 RabbitAdmin 注入失败并修复；V20 迁移、资金 worker 退避重投实证）；`docker-v2/`（25 文件，含真容器实证的 rabbitmq definitions）；`k8s-v2/`（21 文件，未 dry-run）；`server-v2/feige-bootstrap/src/test/java/com/feige/v2/db/RateLimitBucketSchemaTest.java` | kubectl dry-run / Helm 渲染（环境已备、待执行，W4）；staging 演练（红线前置） |
| 14 | 历史数据导入与校验 | **未开始（红线：需真实源库 + 单独批准）** | — | 本文 §3 六条前置；导入器必须实现 VC-150 拍板后的 `rider_income_minor` NULL 映射规则（`audit-evidence/VC-150/decision-brief.md` §四已写入验收标准） |
| 15 | staging 全量切换演练 | **未开始（红线：需 staging）** | — | 本文 §3 |
| 16 | 生产一次性切换与 V1 下线 | **未开始（红线：需生产 + 多角色签字）** | — | 本文 §3 |
| 17 | 默认分支与交付物收口 | **未开始（红线：前置 14~16）** | — | 本文 §3；前置未满足前删除 V1 代码 = 不可逆摧毁在用系统 |

## 2. 已复现的门禁命令与真实输出

```text
# 附录 B Task 2 / Task 1 验证项
$ cd server-v2 && mvn -B -ntp test -pl feige-kernel
  Tests run: 21, Failures: 0, Errors: 0, Skipped: 0     → BUILD SUCCESS（第二次运行）
  第一次运行输出（真实失败，已修）：
    MoneyTest  8 run / 4 failures / 4 errors
      根因 1：record 静态初始化顺序 —— ZERO_CNY 在 CURRENCY Pattern 之前构造 → ExceptionInInitializerError
      根因 2：PublicId 把 RFC4122 variant 校验错放在 mostSignificantBits（应在 leastSignificantBits）
      根因 3：测试对 0.005 元的舍入期望错误（实现为 HALF_UP=1 分，测试写 0）
      处理：修实现 2 处 + 修测试期望 1 处，未放宽任何断言、未删除任何用例
    PublicIdTest 4 run / 3 errors → 同 variant 根因
$ cd server-v2 && mvn -B -ntp test -pl feige-platform -am
  Tests run: 23, Failures: 0, Errors: 0（kernel 21 + contracts 6 + platform 23 全绿）→ BUILD SUCCESS
$ node scripts/v2/check-schema-catalog.mjs
  [check-schema-catalog] {"migrations":7,"tables":90,"catalogRows":89,"tenantOwned":62,"global":24,
   "userOwned":2,"readModel":1,"appendOnly":15,"problems":0} → 退出码 0
  首轮真实失败 64 项，根因：(a) 解析器只支持多行列定义，V7 单行表被误判无 tenant_id；
  (b) secondhand_settlement_fact / errand_settlement_fact 确实缺 tenant_id NOT NULL（真缺陷，已补列）；
  (c) credential 未登记 schema_catalog；(d) V7 登记行缺 created_by_migration 列（列数不匹配）。
  处理：修解析器 + 修 3 处 schema/登记缺陷。
```

## 3. Task 14~17 的前置阻塞（明确不执行）

以下动作需要真实环境或多角色签字，本会话一律**未执行**，也不接受用演练脚本、mock 或"看起来能跑"替代：

1. 冻结 V1 写入、记录 GTID/binlog 位点、导出加密快照 —— 需要生产库访问与 DBA 在场。
2. 全量 ETL 与逐表校验（行数/主键映射/金额汇总/账本平衡/状态分布/PII/孤儿/索引/外键）—— 需要源库 + `feige_campus_v2` 实例。
3. staging 全量演练（停写、导入、回调切换、强更、故障注入、快照恢复）—— 需要 staging 与 Docker/K8s。
4. 生产切换（DNS/网关、支付回调 URL、WebSocket/SSE 入口、开放写入、2 小时高频巡检、24 小时值守）—— 需要发布窗口与 SRE/支付/客服联合值班。
5. V1 运行环境销毁（凭据撤销、网络入口、容器/任务/消费者）与旧库归档销毁审批。
6. Task 17 删除默认分支中的 `server/` 可运行实现、`server-v2 → server` 目录收敛 —— 前置条件是 1~5 全部完成并签字。
   在该前置未满足前删除 V1 代码 = 不可逆地摧毁在用系统的唯一来源，本会话不会做。

## 4. 已登记的实现偏差（需评审确认，不隐瞒）

| 计划要求 | V2 实际做法 | 理由 |
|---|---|---|
| 附录 B Task 3 文件名 `V1__v2_baseline.sql` 内含"完整基础表 + 账务 + 审计" | 账务与审计拆到 `V2__v2_money_and_audit.sql`，后续文件顺延到 V7 | 单文件 >500 行 DBA 无法逐行审；安装顺序不变，属可读性拆分 |
| 附录 A §5.5 "使用官方 ES Java Client" | 搜索 adapter 走显式 REST 客户端（JDK HttpClient + 自管认证/信任库） | 官方 client 的 transport 与自签证书组合会引入额外版本风险；policy filter 前置与 rebuild/verify 流程必须可单测。待评审确认 |
| Task 13 计划用 OpenTelemetry SDK | traceId 由 W3C `traceparent` 解析 + MDC 落日志，OTLP exporter 留给 bootstrap 配置 | 先保证字段维度可查（traceId/tenantId/actorId/eventId），避免为跑通门禁引入 agent 字节码增强 |
| 蓝绿发布脚本 | `scripts/v2/blue-green-deploy.ps1` 实装为"V2 一次性切换编排"，脚本内显式声明不实现蓝绿/灰度/回切 V1 | 0A 节口径优先于文件名 |

## 5. 下一步（本会话内）

1. 上游四上下文编译通过后：全 reactor `mvn -B -ntp test` + 架构门禁复跑 + `V2ArchitectureCoverageTest`（R10）。
2. `feige-infrastructure`：jOOQ 仓储、RabbitMQ/Redis/ES/OSS/渠道 adapter、`OutboxWriter`（同事务）。
3. `feige-web`：V2 Controller 切片、`V2SecurityFilter`、`PaymentCallbackAdapter`、全局异常 → `ApiErrorEnvelope`。
4. Task 10/11 平台用例（媒体/审核/搜索/AI/通知、课程/评价/运营/后台）。
5. 门禁复跑汇总 + 遗留缺口与例外清单（供 PM/QA/DBA/SRE/安全签字）。

---

## 6. 2026-09-19 收口：Task 4~13 后端全量落地

详细证据见 `audit-evidence/task-5-9/LEDGER-2026-09-19.md`（含命令、输出、逐条缺陷）。

- 全 reactor `mvn test`：**11 个可测模块 403 例全绿**（kernel 21 / contracts 6 / identity 40 /
  content 88 / social 10 / commerce 21 / money 29 / platform 136 / infrastructure 29 /
  web 8 / bootstrap 15，含 9 条 ArchUnit 规则）。
- `node scripts/v2/check-schema-catalog.mjs`：8 迁移 / 95 表 / 94 登记 / **problems=0**。
- `node scripts/v2/assert-v2-only.mjs`：514 文件 / **hits=0** / exempted=7（每条豁免都带理由）。
- 修正的实质缺陷 10 项，其中 4 项会造成生产事故：`tenant_id` 与契约类型不一致、
  `mfa_enrollment_ticket` 缺共享密钥列、举报自动折叠必然抛错、
  退款余额不足被上报为"受理成功"且把幂等键指向不存在记录。
- 本轮新增交付面：`feige-web` 认证过滤器 + 发布闸门 + 统一错误协议 + Auth/Tenant 控制器；
  `feige-infrastructure` 的 BCrypt / HMAC 索引 / TOTP / 令牌撤销 / 审计 / 幂等 / jOOQ Outbox /
  六上下文事件发布适配器。
- 仍未达成：V2 应用尚不能真实起服务（缺媒体/内容/交易/管理端 Controller 与 bootstrap 的
  infra Bean 装配）；所有依赖 Docker/MySQL/Rabbit/ES/OSS/微信 的验证仍是 BLOCKED；
  前端 `apps/*/src/v2` 与 `packages/api-contract` 不完整，前端门禁未跑。
- 待查 P0 候选：并发结算偶发"两个调用方都拿到成功结果"（资金事实仍唯一，未解释成因），
  已在台账中记录两次运行差异，留待复核。

---

## 7. 2026-09-19 ZCode 增量轮：§2 缺陷修复 + §5 接线 + §3 REST 两条线

独立核查与增量明细见 `HANDOFF-2026-09-19.md` §10 与 `VERIFICATION-REPORT-2026-09-19.md`。要点：

- 单测基线 403/483 → **611**；真库 IT → **19/19**（新增 LoginLockout 3 + RegisterAtomicity 3，
  身份竖切片被并行轮增至 8）；contract-sync 后端缺口 102 → **101**；assert-v2-only 591 文件 hits=0。
- §2.1/2.2/2.3 资金安全级缺陷全部修复：登录锁定持久化（`principal_login_state` 首个写入方、
  假 OPTIMISTIC_LOCK_CONFLICT 根除）、注册真原子（**发现并修复 Boot 默认 jOOQ 事务提供者
  不绑连接的假事务缺陷**，改 ThreadLocalTransactionProvider）、membership 多角色确定性策略。
- §2.6/2.7/R10 测试缺口补齐（V2Secrets 绑定 6 例、StudentVerification 仓储 20 例、
  架构覆盖 7 例）；§5 RateLimit 过滤链 + EventTransport/死信仓储/Outbox 调度已接线
  （真 broker 仍 BLOCKED）；§3 GET auth session + 微信支付回调链路落地
  （回调 Bean 装配待 money jOOQ 仓储轮）。
- 勘误：本文件旧 §1 写"已加补偿性 V2ArchitectureCoverageTest"在当时不实（文件不存在），
  R10 已于本轮补齐；端口实现比实为 24/102（旧记 26）。
- 不变项：V2 仍不可启动（money 2/13 等适配器缺口）；Task 14–17 未动；真 broker/ES/OSS/微信/真机 BLOCKED。

## 8. 2026-09-20 增量轮：资金任务出口全闭合 + 事件消费链路真 broker 实证 + commerce 事务边界

明细见 `HANDOFF-2026-09-19.md` §17。要点：

- **Task 5（支付回调）与 Task 6（Outbox/任务平台）的账面缺口清零**：money 八类 durable job
  全部有领域出口（查退款/晚付原路退款/账单导入/逐单对账，§15.5.1 的四类缺口收口）；
  事件消费侧传输半区（消费者解码 + Inbox 路由 + 手动 ACK 协议 + 监听容器）落地，
  `EventDeliveryIT`（真 MySQL + 真 RabbitMQ 容器）4/4：重复投递只生效一次、RETRY 真实重投、
  坏报文进 DLX、不可重试进死信表。**"真 broker 链路无法给 PASS"的登记自此解除**；
  业务处理器（通知/搜索镜像消费）仍属 Task 9/10，注册表 WARN 点名 8 条待接队列。
- **部署雷两处（真容器实证）**：definitions.json 缺 vhosts 段（节点启动即崩）与
  x-max-priority（quorum 不支持，导入崩节点）均已修复；16/16 队列建成。
- **新修生产级缺陷**：Inbox 更新 CAS 锚用 first_seen_at<=模板 now（两处时钟不同源）永假，
  PROCESSED 永远写不进去、每次重投重跑处理器——改 attempts 同源锚（EventDeliveryIT 实证）。
  另实证：事务化 channel 上 nack(requeue=false) 死信被静默丢弃，消费 channel 必须非事务。
- 充值收银台参数（gatewayParams）随 AUTHORIZED 落库并可经详情/重放下发（§15.5.2 收口）；
  money 幂等占有过期接管（§15.5.5 收口）；commerce 四类资金相关多步写接 UnitOfWork（§16.4 部分）；
  content/social/commerce 幂等判重读补 FOR UPDATE；ProfilePrivacySettings.updatedAt 截微秒（§13.7 收口）。
- 门禁：单测 BUILD SUCCESS；`-Pintegration` **49/49**（45 + EventDeliveryIT 4）；spotbugs 0 条；
  contract-sync A/B/D/E 通过（棘轮 110）；schema-catalog 20 迁移/110 表/problems=0；
  assert-v2-only hits=0；前端 type-check 9/9、test 全绿（admin 84 文件 / mini 128 文件）。
- 剩余（下一轮）：content/social 应用服务事务边界；Errand accept/complete/cancel 边界；
  §14.5 剩余 135 条响应体漂移；Task 14–17 红线照旧（需单独批准）。

## 9. 2026-09-20 续作轮：§16.4 全上下文事务边界 + 漂移 135→79 + 冒烟修复启动失败

明细见 `HANDOFF-2026-09-19.md` §18。要点：

- **§16.4 收口**：social 六服务（评论/反应/收藏/关注/举报/私信）、content 十个写用例、
  Errand 六用例全部接 UnitOfWork，手工 abandon 补偿由事务回滚取代；
  `CommercePlaceOrderAtomicityIT`（真库 2 例）证明库存不足时订单/审计/幂等占有零残留。
- **§14.5 漂移 135→79**：二手/跑腿/商品的 Party/Seller 视图注入 AuthorQueryPort 补
  handle+verification 真实事实（契约必填靠事实满足而非放宽）；剩余 79 条为管理端行视图长尾。
- **真进程冒烟抓到启动失败并修复**：事件消费容器注入不存在的 RabbitAdmin Bean——
  队列拓扑唯一事实源是 definitions.json，配置不重复声明。冒烟同时实证：V20 迁移、
  资金 worker 退避重投、充值/支付/私信隐私全链路、updatedAt 微秒收口。
- 门禁：单测 BUILD SUCCESS；`-Pintegration` **51/51**；spotbugs 0 条；契约棘轮 110/RESPONSE 79；
  schema-catalog 20/110/0；前端上一轮全绿（本轮前端无改动）。
- 注意：并行会话正在写事件业务处理器（feige-bootstrap 下未提交文件），勿重复建设。

## 10. 2026-09-20 Task 11 第一批：管理端七路由类型化读模型 + 回滚 IT 补齐

明细见 `HANDOFF-2026-09-19.md` §19–§20。要点：

- **管理端读路径从"整体瘫痪"到七路由可用**：通用读网关此前只登记 5 个平台本域 subject
  且键名与控制器不匹配，十条 admin 列表路由运行时全部 400/500。本批注册七主域 subject
  并在交付层换强类型行视图（契约字段名直出、时刻转 UTC、金额转基点）。
- **漂移 135 → 79 → 37**：第一批类型化路由 + 角色视图作者快照接线；剩余 37 条全部定性
  （users/contents/orders 类型化、auditLogId 审计矩阵、PageRelease、payments bizType 补列、
  author.verification 缓存扩展）——不再有未知漂移。
- **§16.4 收口**：social/content/commerce 全部接 UnitOfWork；
  `SocialCommentRollbackIT` / `CommercePlaceOrderAtomicityIT` 真库回滚证据落库。
- 门禁：单测 1537+ 全绿；`-Pintegration` 63/63；spotbugs 0；契约棘轮 110/RESPONSE 37；
  schema-catalog 20+/110/0；assert-v2-only hits=0。
- 已知问题：`ConcurrentRefundTest` 并发偶发翻红（预存在 flaky，待专项）；
  `payments bizType/bizId` 列不存在（交接 §16 误记勘误），需补列迁移。

## 11. 2026-09-20 续作轮 II：Task 11 第二批（users/contents 类型化 + V22）

明细见 `HANDOFF-2026-09-19.md` §21。要点：

- `admin/users` 类型化（role 走 membership 标量子查询）；`admin/contents` 类型化
  （V22 补 `content.submitted_at`，聚合三处回填，author 升级为 AuthorSnapshotPublic 形状）。
- `ai/usage` 加入响应豁免（诚实 503，论证入表）；pages 发布回执契约对齐（PageReleaseReceipt）。
- 门禁：单测/IT/spotbugs 全绿（单测 1538、IT 63、spotbugs 0）；契约棘轮 110/RESPONSE 17；
  schema-catalog 22/110/0。
- 剩余 12 条漂移全部定性：auditLogId×3（审计矩阵）、author.verification×4（缓存端口扩展）、
  payments bizType/bizId×4（V23 补列+写路径）、PageRelease×1（publishedAt 空值语义）。

## 12. 2026-09-20 续作轮 III：Task 11 第二批完成 + 漂移 37→3 + 全门禁绿

明细见 `HANDOFF-2026-09-19.md` §22。要点：

- **管理端九路由读模型已完成七条**（boards/announcements/pages/activities/courses/ratings/feedback
  + 前一批的 contents），剩余 users/orders 三条需跨表联查/联合——已定性归 Task 11 余项。
- **漂移 135 → 3**，棘轮同步至 3。剩余 3 条全部定性：AuthorView.verification 缓存端口
  + auditLogId 审计矩阵 + PageRelease publishedAt 语义。
- **§16.4 完成**：social/content/commerce 全接 UnitOfWork；三个真库回滚 IT 落库
  （money 3 例 + commerce 2 例 + social 2 例，共 7 例真库回滚证据）。
- **§17/§20 遗留收口**：payments bizType/bizId（4 条）、ai/usage 豁免（1 条）、
  pages 发布回执契约对齐（5 条）、users role 子查询（8 条）、contents submittedAt（5 条）。
- 门禁：单测 BUILD SUCCESS；`-Pintegration` **63/63**；spotbugs **0 条**；
  契约 A/B/D/E 通过（棘轮 110/RESPONSE 3）；schema-catalog 22/110/0；assert-v2-only hits=0。

## 13. 2026-09-21 W8 并行轮：E2E 台架 + 并发/性能基线 + 恢复演练真跑（明细见 HANDOFF §37）

- **本仓第一个真 @SpringBootTest 台架落地**：RANDOM_PORT 真 HTTP + Testcontainers 真 MySQL/Redis/RabbitMQ，
  Identity / ContentSocial / Money / EventBacked 四个竖切片 + Security / RateLimit 两个安全类 + Load 两个性能类。
- 门禁分两个时点记账，不合并成一句"全绿"：HEAD=`3bc21571` 时 **36 例 / 0 失败 / 4 跳过**；
  HEAD=`7602890d`（§31/§33/§34/§35 并入后）复跑**红 1 例**
  `V2ContentSocialE2EIT.commentThreadRoundTrip`（评论从详情读不回来），已回退到 05:07 那份绿版本复验——**同一例仍红，不是 W8 改动引入**，归因 OPEN。
- **恢复演练是真跑的**：`node scripts/v2/recovery-drill.mjs` 45 条断言全绿（MySQL 全量 + GTID `UNTIL` 到事故前一刻 + Redis AOF + RabbitMQ 拓扑重建），
  顺带挖出并修掉 `scripts/v2/backup-v2.sh` 的 P0："备份成功"其实产出 20 字节空 gzip。
- 新增三份 V2 专用手册：`docs/operations/V2-RELEASE-CHECKLIST.md`、`V2-OPERATIONS.md`、`V2-RECOVERY-DRILL.md`，
  与 `docs/architecture-v2/PERFORMANCE-BASELINE.md`；证据在 `audit-evidence/w8/`。
- 契约类门禁本轮全通过：`assert-v2-only` 1007 文件 hits=0；`check-schema-catalog` 25 迁移 / 110 表 / problems=0；
  `check-contract-sync` 契约 116 操作、A/B/D/E 无未登记差异。
- **红线未碰**：Task 14–17 一件未做（无 ETL、无 staging 切换、无生产切换、无 `server-v2`→`server` 收敛）。

## 14. 2026-09-21 W8 复检轮：同 HEAD 复跑不自证，挖出 6 个自己的缺陷（明细见 HANDOFF §39）

- §13 那张绿票**不可复现**：同一份 HEAD（`5f4df8ed`）全量复跑，恢复演练第一次是 44 ✓ / 1 ✗，
  红因是脚本自己用固定 `sleep(1500)` 读 quorum 的最终一致统计——而它隔壁两行同类判据早就改用 `waitFor`。
  改完连跑两次（`--only=D4` + 全量）均 45 ✓ / 0 ✗，证据文件头部保留失败那一版的记录。
- 门禁执行器自身的错误路径是坏的：`fail` 声明在使用之后，"作用域为空"守卫抛 `ReferenceError` 而不是退 2（已实测）。
  同时补掉 `--class=` 空值退回默认作用域这条"判据面被悄悄放大"的路，和 `--expected-skips` 非数字的路。
- 安全判据里挖出 3 处可空转的地方（CSP/Set-Cookie 否定式无正向对照、跨租户 403 无法区分"路由整体坏"、
  超大 limit 接受 200 却不判钳制），已各补对照断言；`V2RateLimitE2EIT` 补"首笔不得 429"，
  否则"路由对谁都 429"也会被读成限流生效。
- 一条用例被重写：`policyDeniedReaderGetsExcerptOnly` 名字里的策略闸门**从未被执行到过**
  （内容停在 `UNDER_REVIEW`，非作者先被状态闸门拒；而作者与未认证读者共用同一个 viewerClass 桶，
  所以"桶非空"这条判据不可归因）。顺序反转实测**不存在跨读者投毒**，因此不是安全洞、是判据问题。
- 新增两张卡片：**W8-E2E-P0-6**（台架无管理端令牌签发 → `VERIFIED_ONLY` 分支零真进程证据，仍开）、
  **W8-E2E-P0-7**（拒绝路径不按注释落 viewerClass 桶）——**同日由 `2a8a5610`（W3）关闭**，
  我的"实测不写桶"是 `5f4df8ed` 时点的读数；隔离取证看不见别人的在制品，这是它的代价（HANDOFF §39.6）。
- 两处文档读数改成实测：`--expected-skips` 4→**5**（写旧值会让下一个人照抄命令就判红）、
  W8 套件 **44 例 / 0 失败 / 0 错误 / 5 条已申报跳过 / 退出码 0**。负载报告换成本轮读数并同步基线表；
  台架的"报告追加语义"由门禁在跑之前清空目标文件（用"先塞 JUNK 再跑"验证过删除生效）。
- 一处**误归属**已就地纠正：`-Dtest` 不限定执行面（"8 个类跑了 117 个"）是 §38 W1 的读数，
  我上一轮当成自己的事实抄进了注释与清单。本轮我自己的实测是 8 个 FQCN → 报告恰好 8 份。
  两条读数矛盾**未替谁改写**，已登记为待同 HEAD 复现的分歧（§39.2 第 6 行）。
- 门禁在 `5f4df8ed` 与提交时点 `946a3437` 各跑一次，读数同为 **44 例 / 0 失败 / 0 错误 / 5 条已申报跳过**；
  基线文档与 `v2-load-report.json` 用脚本逐格比对（7 行 × 8 列全等）后才写回；
  本轮自己的未提交改动被 `2a8a5610`（W3）扫进他们的提交一次（共享索引风险，登记不改写别人提交）。
- 上一轮登记的 `commentThreadRoundTrip` 红点本轮已绿（两次复跑一致），归因未做完整；§37.2 的历史读数按历史时点保留。
- **红线未碰**：Task 14–17 一件未做；未 push；别人在途的三个测试文件一条都没进我的提交。

## 15. 2026-09-21 W8 续作轮 II：台架长出管理端身份与二次因子，五张 P0 卡片一次定性（明细见 HANDOFF §48）

- 上一轮那句"台架没有管理端令牌签发能力"被本轮推翻：现在 `V2EndToEndFixture` 有
  `registerAndLoginAdmin` / `approveAsAdmin` / `publishApprovedText` / `bindTotp` /
  `changeAccessPolicy` / `submitAndApproveVerification` 六块积木，外加一个只替对象存储那一次调用的
  `V2E2EObjectStorageDouble`。P0-6 的真卡点是**二次因子**（未绑定就是 403），不是令牌。
- 卡片定性：P0-6 **关闭**（新类 `V2VerifiedAuthorE2EIT` 2 例真进程绿）、P0-1 **收口转常驻绿**
  （原判据前提不成立：内容没批准，403 来自状态闸门）、P0-5 **撤卡（假警报）**
  （V2 的拒绝词汇是 200 + 固定占位，我的 `isIn(403,404)` 才是错的）、
  P0-2/P0-3/P0-4 **留卡**，各补了归属与修复口径。`@Disabled` 5 → 3。
- 又一次自我纠错：**P0-3 上一轮"测成绿可摘"是判据空转**——幂等键取在并发 lambda 里面，
  100 路各自一把键，压根不构成同键争用。键移到外面第一次真跑就是 `{201=13, 500=87}`；
  同时暴露资金那条用例自己也在这条缺陷上（`{201=5, 500=95}`）只是不判分布，两条现在都在。
- 新增三条运维事实（手册 §1.6–§1.8）：`AUTH_MFA_REQUIRED`=403 而 `AUTH_MFA_INVALID`=401；
  **自助学生认证在 HTTP 面上到不了 `VERIFIED`**（证据端口拒绝式 + 两条自助方式都要上传材料），
  于是 `VERIFIED_ONLY` 在现网等价关闭——这条由新单测 `V2EvidencePortFailClosedTest` 钉住，
  台架有替身不等于线上能用；`HighRiskAction.FORCED_REFUND` 只有枚举没有调用点。
- 数字（HEAD=`ce47bed2`，隔离 worktree）：W8 全套 **9 类 / 47 例 / 0 失败 / 3 条已申报跳过 / EXIT=0**（其中 46 例是 §48 提交时的读数，收口 VERIFIED_SAME_SCHOOL 后变 47；在提交点 `139f038e` 另复跑过一次全套同样全绿）；
  全 reactor 单测 **1642 例 / 0 失败**；`spotbugs -pl feige-bootstrap -Pci` **0 条**；
  恢复演练**第三次全量 45 ✓**（重跑的理由是 V27 让旧证据的"输入未变"前提失效，不是结果可疑）。
- 基线表与 JSON 的逐格核对**升级为常驻门禁脚本** `scripts/v2/check-baseline-table.mjs`，
  并验过它真会咬：在文档未同步的那棵树上跑，它一口气报了 36 格不一致 + 表头时间戳过期。
- **红线未碰**：一行主代码都没动（P0-2/3/4 的修复都在别人名下）；Task 14–17 一件没做；未 push。

## 16. 2026-09-21 W8 续作轮 III：把"修复后转常驻回归"真兑现，顺带差点写出一条永久空转的断言（明细见 HANDOFF §51）

- 上一轮那些卡片写的是"修复后去掉注解即成常驻回归"。W3 的修复进了 HEAD，这句话这轮才真落地：
  **`@Disabled` 3 → 1**（只剩 P0-3 归 W2 主代码），卡片摘掉、用例留在原地当回归。
- **本轮最有价值的一条自我纠错**：P0-4 那条我第一版判据是"详情信封里要带评论正文"，字段名是猜的。
  读了 `V2ContentController.viewOf(ContentDetailView)` 才知道 REST 的 `Content` 形状**压根没有评论字段**
  （应用层视图有，下发时整段丢弃）；而 `node.toString().contains("一楼")` 在 `MissingNode` 上取到
  `"MissingNode"`，**永远不为红**。判据改成三段：库里有可见评论行（防空转）→ 详情 200（P0-4 的症状面）→
  评论列表出口 `items[0].body` 解回原文（证明密文真被解开）。
- **回归有没有牙，用变异证明**：把读取方 `bodyAad` 换成另一套字面量 → 只有这一条红，红点正是
  `500 INTERNAL_ERROR`，同轮其余 8 例仍绿；还原即复绿。检查清单 §1 因此多了一条硬判据：
  **只有"改回前会红"的回归才算收口**。
- 数字全部换成 HEAD=`7d9155b3` 的实测：W8 全套 **9 类 / 48 例 / 0 红 / 1 条已申报跳过 / EXIT=0**；
  全 reactor 单测 **1653 例 / 0 失败**；基线表与 JSON 逐格对齐（`recordedAt=2026-09-21T03:19:36Z`，
  `check-baseline-table.mjs` 绿）；§4 六条 100 路读数刷新（同键资金那条这次 `{201=7, 500=93}`）；
  恢复演练**第四次 45 ✓**（V28 又打破了"输入未变"前提）。
- spotbugs 那行不再含糊：**全 reactor `-Pci` 跑不通**，停在 `feige-platform` 的 2 条
  `EI_EXPOSE_REP`（`AiUsagePage`，W4 在飞、台账 §27/§30/§31 已登记）；W8 的 0 条是 `-pl feige-bootstrap`
  单模块判的。切换前这 2 条必须归零，不靠豁免清单抹掉。
- 两条文档面收口：P0-7（拒绝路径不落桶）随 `2a8a5610` 记为已修；P0-2 第①层随 `99f9ae00` 记为已修，
  剩下的 `eventConsumerRegistry()` 空档是 Task 8/9 的设计空档，不是故障。
- 交叉核对 W3 的 §50：本轮全量日志里仍有 **6 条** `406 unknown delivery tag`，全落在 `V2EventBackedE2EIT`
  那 13 秒窗口内 → 与该节"MANUAL ack 尚未生效"的结论同向，我不判它绿也不动主代码。
- **共享树纪律**：我名下三个文件（`V2EventBackedE2EIT` / `AdminReadModelIT` / `JooqOperationAuditGatewayTest`）
  是别人在飞的改动，一个都没 stage；台账 §51 一度被我插在 W3 正在生长的 §50.5 表格中间，
  已按"内容守恒"断言整体搬到文件末尾（搬前搬后逐行比对，其余内容零改动）。
- 红线：一行主代码都没动（变异只存在于隔离树并已还原）；Task 14–17 一件没做；未 push。

## 17. 2026-09-21 W8 续作轮 IV：一条复现先红在错的因上，顺带量到 Inbox 事实表记不住事件类型（明细见 HANDOFF §56）

- 新卡片 **W8-E2E-P0-8**：无 ES 的出厂默认形态下，每一次可索引内容的发布都产出一条死信——
  `SearchIndexMirrorHandler:48 onIndexUpsert` 是四个入口里唯一漏了 `portReachable()` 守卫的那一个，
  而发射侧 `ContentApplicationService:449/:535` 根本不看 ES 在不在。主代码一行未改（跨域红线），归属 W3/W5。
- 挂 `@Disabled` 之前先跑红，而且**红因留在证据里**：首跑红在我的 SQL 口径上
  （`inbox_event` 按事件类型查恒 0 行），改成经 `outbox_event` 认领后才红在缺陷上
  （`PROCESSED → FAILED`，现场 `result_summary=SearchUnavailableException attempts=4`）。
  只有后者配当卡片证据；前者顺手钉出一张表的真实形状（下一条）。
- `inbox_event.event_type / aggregate_type / aggregate_id` **三列恒为 `-`**（`JooqInboxRepository:75,103-105`）。
  比它自己的注释更具体：`InboxEvent` 有那两个聚合字段且构造时强制非空，只是**没有 getter**，
  适配器读不出来 → 数据在内存里存在过、在落库那一格掉了。后果两条：按类型查消费结论必须 JOIN outbox；
  `feige_v2_inbox_unprocessed` 这条 Gauge 没有类型标签，运维看得到"有一堆没消费完"、看不到是哪一类。
- **门禁的归属 hole 补上**：`run-e2e-suite.mjs` 拆成"判据面"（脚本里 `W8_OWNED` 那份字面清单，进合计、缺报告即 fail）
  与"执行面"（判据面 ∪ 三个目录现扫，别人提进我目录的 IT 照样跑、单独打印、不记我账）。
  本轮：判据 **9 类 49 例 / 2 条已申报跳过 / EXIT=0**，执行面 11 类 55 例（多的 2 类 6 例是 W1 的）。
  顺带更正一条**我自己写下的错误归属**：那条"要 8 个类跑了 117 个"出自台账 §37（W8 那一轮），
  而 §39 第 6 行把它记成了"从 §38（W1）接过来的"——§38 通篇没有这个数。已提交的原文不改，本轮记账更正（§56.3）。
- 文档三处订正，两处是**我自己上一轮写下的假事实**：`eventConsumerRegistry()` 留空（该 Bean 全仓已不存在，
  9 条业务 handler 在 `V2EventBusinessHandlerConfiguration:70-99` 在册，而本卡片的 `consumer_group` 读数就是"handler 真在跑"的证据）；
  "P0-3 是 W8 套件里唯一剩下的 `@Disabled`"（现在两条）。§2.4 那条"`listener.simple.*` 没有消费方"在当前 HEAD 仍是事实，
  但主工作树里 W1 正在把容器改由 Boot 工厂构造，所以给它加了显式**有效期**与"届时的可复核判据"，而不是提前改成未来态。
- 边界：全仓 `-Pintegration` 本轮没重跑（175 例 / 2 条跳过是**推断**，检查清单里已标明）；红线 Task 14–17 未碰；未 push。

## 18. 2026-09-21 W8 接线轮：CI 里那两条"集成门禁"从来没跑过 IT，而新判据先被自己的仿真放过关（明细见 HANDOFF §64）

- **结构空转**：v2-backend-integration 的两条 `mvn test -Dgroups=integration -Dsurefire.excludedGroups=`
  用 `-X` 量出 `groups=integration` 与 `excludedGroups=integration` 同时成立、includes 里根本没有 `**/*IT.java`，
  照样 BUILD SUCCESS。根因不是写法：pom 的那条配置读的是它自己的属性 `${v2.default.excludedGroups}`，
  CLI 那个参数属性名进不去 ⇒ **结构上不可能生效**。换成一条 `-Pintegration`（不改 pom，理由见 §64.2）。
- 新门禁 `scripts/v2/assert-surefire-ran.mjs`（读 surefire 报告而不是读 Maven 摘要，R1 报告存在 / R2 例数 /
  R3 failures+errors / R4 晚于本轮起点 / R5 类名后缀份数）。**R5 是本轮最难看的一次假绿逼出来的**：
  `--only=feige-bootstrap --min-tests=150` 在一棵只跑过单测的树上过关——169 例单测把 R1/R2 都喂饱了。
  三棵真树对照 + 两条红路径（`--min-suffix=99` 红、`--since` 后挪 20 分钟红 37 行）都在证据 §B/§C/§F。
- 三张欠着的静态门禁接进 `v2-purity`，**每道的 `--self-test` 各占一步**；`on.push.branches` 补上
  `codex/v2-foundation`（V2 提交全在这条分支，只写 main 等于接在没人推的分支上）；
  读数判据排在 SpotBugs **之前**并带 `if: always()`——`feige-platform` 那 2 条 `EI_EXPOSE_REP*` 在
  HEAD=`c37bb208` 复跑**仍是 2 条**，排后面的话"用例到底跑没跑"这格永远拿不到读数。
- §17 那条"175 例 / 2 条跳过是**推断**"这轮换成实测：pristine worktree 全量 `-Pintegration` =
  **37 个 IT 类 / 188 例 / 0 失败 / 0 错误 / 2 条跳过**（逐模块汇总行 10 个 0 + 最后一个 188）。
  W8 判据面从同轮真报告重算 = **9 类 / 50 例 / 2 条已申报跳过**（重算脚本现读 `W8_OWNED` 做双向差集，防手抄漂移）。
- 边界：`pom.xml` 与主代码一行未动；没碰别人的文件；**"self-hosted docker runner 存不存在"本机量不到**
  （无 `gh` CLI），已作为"接了但可能没人跑"的风险登记在证据 §G，不当成已完成；红线 Task 14–17 未做；未 push。

## 19. 2026-09-21 W8 台账完整性轮：共享台账一天坏三次，这轮起它有机器判据；另补两格"判据静默失效"（明细见 HANDOFF §71）

- 新门禁 `scripts/v2/check-ledger-intact.mjs` 接进 `v2-purity`（现 21 步）：只判"少了什么"
  （R0 基线非空 / R1 行数比例 / R2 节 / R3 小节），改标题与整节挪号**都不红**。
  真数据九条对照（四族红 + 三族反向绿 + 空基线红 + 环境三态 exit 2）在证据 §L.2。
- 它两次被自己的判据面逮到：按**标题集合**对账 → 同名小节删一份看不见；
  按号**贪心**认领 → 整节挪到已被占用的号上误红。自证分母 6 → 12 → 16 → 20。
- 同族第一格：`assert-surefire-ran` 只判参数**形状**，`--min-test=1500`（少个 s）被静默忽略、
  例数下限根本没上膛而退出码 0。两道门禁现在都按已知开关名单判（不认识一律 exit 2 + 猜测），
  并各配 spawn 子进程自证；`assert-surefire-ran` 自证 12 → 15。
  CI 原文命令行在新闸下逐字复跑：真 IT 树 7 条判据全部"生效"、exit 0。
- 同族第二格：`skipped` 原来只有一个来源（surefire 头属性），而 §0.1 的一票否决与
  `--expected-skips` 全挂它身上。`run-e2e-suite.mjs` 现在逐份比对头属性与 `<skipped/>` 子元素，
  **少报和多报都实测会红**——且是在"申报值被同步改成与谎报一致"的前提下仍然红（证据 §M-2）。
- 别会话（W7）报的那条"`--recount-only` 把 skip 硬编码为 0"核对**不成立**：那一行是空行、
  全文无 `skip:` 字面量、recount 与真跑共用同一段解析；"3 条 disabled"来自按 `@Disabled` 字面数分母
  （注解消息文本里也出现了这个词）。但它问出了上面那格真弱点，所以按"问法对、结论错"记账。
- 边界：主 Java 代码一行未动；没碰别人的文件；`codex/v2-foundation` 仍无 upstream、从未 push
  ⇒ 本轮 CI 接线**仍未在真 CI 上跑过一步**（本机无 `gh` CLI），推送/开 PR 等负责人批准。

## 20. 2026-09-22 P0-1 整改轮（Agent A）：契约四缺口转真——天阙回调 / AI 流式回合 / WS 聊天 / SSE 提醒

- `check-contract-sync` 的 `BACKEND_MISSING_WITH_REASON` 清空、`BACKEND_MISSING_MAXIMUM` 4→**0**：
  B2 分母（契约全部 116 操作）此后零豁免，"契约有、后端没有"直接判红。本轮实测
  `--require-backend` exit 0（证据 `audit-evidence/parallel/agent-a/gate-contract-sync-require-backend.txt`）。
- 四条路由交付面（报告与逐条证据：`audit-evidence/parallel/agent-a/agent-report.md`）：
  - `POST /callbacks/tianque/pay`：独立端口 `TianqueCallbackHandler` + 原始报文透传
    （绝不解析成微信 DTO）；未装配 fail-closed 503，验签失败 400——**money 侧 TIANQUE 渠道
    枚举值与 MD5 验签适配器仍归 Agent C/B**（remaining 明确写明，不冒充完成）。
  - `POST /ai/conversations/{id}/messages`：复用 platform 回合状态机（startTurn/streamTurn/
    completeTurn），业务错误赶在异步开始前保住契约状态码；Idempotency-Key 重放只回 done 不重复扣费；
    收口恰好一次（成功/断流回补/客户端提前断开三路径）；每帧带 SSE id（`AiStreamEvent` 契约形状）。
  - `GET /ws/chat`：握手令牌走 `Sec-WebSocket-Protocol`（缺/坏 401、非学生 403、回显子协议）；
    每用户连接上限、网关未装配 1013 fail-closed、ping/pong、`chat.send` 以 clientMessageId
    幂等委托 DM 服务、推送帧按 eventId 包装去重、断开按代次注销。**无 @GetMapping 是刻意的**
    （同路径注解会抢走升级）；门禁 `collectBackendSide` 相应把 `addHandler` 注册认作后端存在性证据。
  - `GET /sse/remind`：`ReminderStreamEvent` 成帧（id 承载 eventId）、同连接 eventId 去重、
    `Last-Event-ID` 校验后透传端口续推、15s 心跳帧、端口关停干净收流；reminder.due 生产者与
    durable 回放归 Agent B/E。
- 测试先行转绿：`PaymentCallback*,V2Ai*,*WebSocket*,*Sse*,*Notification*`（feige-web）=
  **62 例 / 0 失败 / 0 错误 / 0 skipped**；feige-web 全模块 524 例 0 失败，全 reactor 除 bootstrap 外全绿。
- 复核轮再修三格：remind 生产构造器心跳调度器为 null（心跳永不启动，测试注入替身故未暴露）；
  流式端点 `@Valid`/缺请求体走 advice 在 event-stream Accept 下渲染不出（改手动校验 +
  `HttpMessageNotReadableException` 捕获，同一信封出口）；SpotBugs `EI_EXPOSE_REP2` 3 处
  按 `v2-spotbugs-excludes.xml` 自身纪律逐条点名豁免（ws 三类 + V2RealtimeJson，台账即本条），
  复跑 `-Pci spotbugs:check -pl feige-web` = 0 bugs。
- 并行冲突记录（同 Agent B 的既有先例）：并行会话把本单元 `ws/ChatWebSocketProtocolTest` 与
  `rest/realtime/V2RemindSseStreamTest` 挪入 `.wip-hold`（feige-web 测试数一度 524→413，
  完成条件命令将找不到 *WebSocket*/*Sse* 用例）——已按先例用 Write 原样恢复正式位置并删除
  hold 目录；恢复后 feige-web 全模块 **524 例全绿**、协议测试 **62 例全绿**。并行会话给
  两个多构造器生产类补的 `@Autowired` 构造器消歧注解核对无误，予以保留。
- 实现被测试与架构门禁逼出的四格真缺陷已修：流式端点 `produces=text/event-stream` 把契约错误码
  钉死成 5xx（去掉 produces + `ErrorEnvelopeWriter` 集中直写信封）；pump 提前短路漏关供应商连接；
  WS 连接计数器被拒绝连接多减；remind 订阅在端口同步关流时悬挂。另有 ArchUnit
  `webLayerIsAdapterOnly` 13 处违规（新类持有 ObjectMapper）→ 新增 `web/config/V2RealtimeJson`
  与 `web/error/ErrorEnvelopeWriter` 两个集中点，rest/ws/sse 静态扫描 0 残留。
- 边界与阻塞（详见 agent-report remaining）：**A3 真环境证据未产生**（本机无 Docker/staging，
  两实例与抓包证据留 staging 窗口，不用容器内测试冒充）；天阙验签、ChatSessionGateway 与
  ReminderStreamPort 的生产装配分别归 Agent C/B/E（fail-closed 语义已就位）；两处**职责域外**阻塞：
  bootstrap test-compile 红在他人未提交的 `V2AdminOperationController` 删了已提交 IT 引用的
  `requireSubjectType()`，`assert-v2-only` 1 命中在他人在途的 `HttpAiGatewayAdapterTest`
  mock 路由字面量——均已在报告 remaining 里点名归属单元。
- 提交策略：树顶被其他单元推进、树内约 147 个未提交文件属他人在途工作，本单元**不做提交**，
  交付文件清单在报告 `changed_files`，可由维护者在 §6.5.2 检查点提交时机械摘取。

## 13. 2026-09-21 L8 轮（VC-170~VC-174）：切换判据与停写闸门的跨产物一致性

证据：`docs/evidence/VC-170..174/execution.md`。运行时与树身份：`Node v22.18.0` /
`Temurin 21.0.11` / `Maven 3.9.16` / `Docker 29.8.0`；隔离工作树 `qoder/L8-0921`，
基线 `234e3f5b` + 本会话改动。**本文件 §0 的"Docker 未运行 / MySQL 均未监听"两行已被本轮实测推翻**
（本轮用 Testcontainers 真起了 `mysql:8.4`）；§0/§1 的重写仍按执行文档 §6.4 归 L6，L8 不代改，
只在此登记实测事实。

- **Task 3 尾巴收口**：`V2SchemaInstallIT` 真容器 **5/5 连跑 3 次全绿**（空库安装=迁移目录条数、
  重复执行 0 变更、TENANT_OWNED 的 `tenant_id NOT NULL`、账本唯一键 `(business_event_id,account_id,direction)`
  既拒重复又允许另一条腿、utf8mb4/UTC）；邻居 `MoneyLedgerVerticalSliceIT` 回归。
  `FlywayBaselineTest` 实为 **6 项**（交接文档写的"7 项"与代码不符，已按实测登记）且 3/3 连跑绿。
- **新登记的门禁形状缺陷**：`mvn -Pintegration` 会把 `<groups>integration</groups>` 设成"只跑该组"，
  于是**未打标签的 `FlywayBaselineTest` 在该 profile 下 0 选中且 BUILD SUCCESS** ——
  想同时得到两个类的证据必须跑两条命令。这不是假设：见 `docs/evidence/VC-170/execution.md`。
- **修掉 4 个会造成生产事故的洞**（细节与判定力见 VC-171）：
  A 停写闸门在应用侧 0 落点（`kubectl patch configmap` 全程静默无效，操作员看到退出码 0）；
  B 切换判据 `/api/v2/health/ready` 被三处产物依赖但 Java 侧从未实现（恒 404）；
  C 写探测不发 `X-Client-Version` ⇒ 版本闸门先返回 426，**已冻结会被读成未冻结**；
  D `readiness` 分组未列依赖探针 ⇒ MySQL/Redis/Rabbit 全挂也报 UP。
  另：`V2GatewayProperties` 曾被我加过一个"便捷构造器"，`@ConfigurationProperties` 的 record
  有两个候选构造器时 Boot 拒绝绑定整个 `feige.v2.release` 前缀 —— 已回退并在代码里写明原因。
- **门禁读数变化（要如实读）**：`verify-deploy.ps1` 从 HEAD 的 **52 PASS / 0 FAIL** 变成
  **59 PASS / 1 FAIL**（staging）、**58 PASS / 1 SKIP / 1 FAIL**（production）。
  多的 7 项是新增判据被逐个补上；**那 1 项 FAIL 是它照出来的真阻塞**（B-1），
  不是把门禁改坏了：0 FAIL 的旧状态对应的是一次根本做不完、但没人知道的切换。
- **新增可复跑工具**：`scripts/v2/v1-blast-radius.mjs`（Task 17 预演，只读计数，含 `--selftest`）、
  `scripts/v2/verify-import-parity.mjs`（Task 14 预备，逐表七类判定，夹具驱动，**未做 ETL**）。
- **本轮量出来的两个新事实**：切换后仍压在 V1 上的构建描述符 7 条（含 5 个公共质量门禁 + CI）；
  V1 清点的 127 张表在 V2 schema 中**无一张同名**（V1 `bbs_*` 前缀 vs V2 语义名）
  ⇒ Task 14 逐表导入没有一张能靠改名糊过去。
- **移交他泳道的两项**（不顺手修）：B-5 `check-contract-sync.mjs` 在 HEAD 上即红
  （`RESPONSE_DRIFT_MAXIMUM` 该同步到 0）归 **L7**；B-2 `feige_v2_*` 指标 14 个被告警引用、
  生产侧注册 0/14 归 **L8 下一轮**。B-1 迁移状态端点需 L8+L6 定归属（路径本身还带 401 缺陷）。
- **越界登记**：`server-v2/feige-bootstrap/src/main/resources/application.yml` 属 L6 名下，
  本笔新增 2 行（`release.write-gate-file` 绑定、`group.readiness.include`）。均为新增、可单独回滚，
  回滚它们会让 `verify-deploy` 的 3 条新判据重新变红（期望行为）。**请 L1 入账时点名 L6 复核。**

## 14. 2026-09-21 L8 续（VC-175）：B-1 关闭 —— 迁移判据落地并可被证明

证据：`docs/evidence/VC-175/execution.md`。运行时与树身份：`Temurin 21.0.11+10` /
`Maven 3.9.16`（离线）/ `Flyway 11.7.2` / `H2 2.3.232` / `node v26.4.0`；
工作树 `qoder/L8-0921`，基线 `db93eb45`。

- **B-1 关闭**：`GET /api/v2/health/migrations` 落地（事实来源是 actuator 的 `FlywayEndpoint`）。
  刻意**不**实现清单原来写的那条 `/api/v2/admin/migrations/status` —— 该前缀要鉴权而发布脚本发匿名
  GET，实现出来必然 401，表现与"没实现"完全一样。路径改在 `ConfigMap` 与本节同步。
- `verify-deploy.ps1 -Environment staging`：**59 PASS / 1 FAIL → 60 PASS / 0 FAIL**。
  §13 里那句"那 1 项 FAIL 是真阻塞"到此闭环；FAIL→0 是靠补实现，不是靠放宽判据。
- **实现期才发现的一个假绿**：Flyway 的 `FAILED` 行 `isApplied()` 也是 `true` 且占一个
  `installed_rank`（从 flyway-core 11.7.2 字节码读出）。上一版写法会把没跑成的迁移算进条数并让它当 head，
  于是"线上已到 V23"能在一支失败的迁移上成立。已改为失败行既不计数也不占 head，另加 `ONLY_FAILED_MIGRATION`
  原因码与"读不出历史表 → 503"。
- **判定力**：真 Flyway + 真 H2 历史表 9 条用例；真过滤器链 + 生产默认名单的可达性 4 条
  （含 401/426/WRITE_FROZEN 三个对照组）；装配 3 条。变异 **13/13 全部在行为上检出**，
  其中 `A3` 专门把 head 改回"版本字符串字典序"——只有那条 V1..V10 夹具的用例会红。
- **又一枚假绿样本**：`-Dtest=A+B+C` 用 `+` 分隔时 surefire 一条都没选中却 `BUILD SUCCESS`
  （`docs/evidence/VC-175/mvn-run3.txt`）。变异脚本因此增加"分母为 0 记探针失效"这条判据；
  与 §13 的 `-Pintegration` 是同族，都是"退出码绿但没跑东西"。
- 回归：reactor `verify` **1570 tests / 0 failures**（上卡 1550 + 本卡 20），`-Pci` 下
  `BugInstance size is 0` × 11 个模块，`V2ModuleArchitectureTest` 9 条仍绿（交付层未直接注入 `Flyway`）。
- **仍未关**：B-2 指标 0/14（VC-176）、B-3 无进程级证据、B-4 无 staging/生产。
  本卡所有结论止步于"单测 + 清单一致"，四条真机动作已写成可执行清单放在 VC-175 证据第 4 节。

## 15. 2026-09-21 L8 续（VC-176）：B-2 指标契约棘轮 —— 3/14 注册 + 缺口逐名点名

证据：`docs/evidence/VC-176/execution.md`；例外与待拍板项：`docs/evidence/L8-exceptions-2026-09-21.md`（X-1~X-9）。
运行时与树身份：`Temurin 21.0.11+10` / `Maven 3.9.16`（离线）/ `Micrometer 1.15.12` / `node v26.4.0`；
工作树 `qoder/L8-0921`，基线 `fb747933`。

- **B-2 从"0/14 且没人知道缺哪些"变成"3 条已注册 + 逐点名缺口"**：L8 名下 web 层注册
  `feige_v2_http_requests_total{route,method,status,errorCode}`、
  `feige_v2_rate_limit_rejected_total{scope}`、`feige_v2_write_frozen`（无 label —— `/actuator/` 匿名可达，
  带租户 label 会把基数泄露出去）。三条都由**真 `PrometheusMeterRegistry` scrape** 断言 exposition 名，
  不是断言注册名：`V2MetricExpositionTest` 4 条与装配测试里的 1 条抓的是 `registry.scrape()` 文本，
  因此"点→下划线、Counter 加 `_total`"这层映射错了会直接红（注册名对了而抓取名错掉，
  是本仓最容易的一种静默失效）。本轮没有注册 Timer，所以 `_seconds` 那半条映射尚未被用例覆盖。
- **缺口如实登记，不用桩充数**：`OBSERVABILITY.md` 第 7 节重写为 **35 行**（3 已注册 / 23 待补 / 9 待实现），
  "待实现"指**当前没有可打的位置**、要先有新查询或新机制（含 `outbox_oldest_pending_seconds` ——
  它是 critical 且会关写入口的判据，而这条告警此刻恒无数据）。23 条"待补"的第 7 节"模块"列实测为
  infrastructure 8 / platform 6（含 1 条跨 commerce）/ money 4 / content 2 / web 1 / kernel→调用方 1 /
  三域各一处 1，**本卡刻意没有把 `MeterRegistry` 塞进别人泳道的构造签名里**。每行的模块/落点带行号，
  行号本身由 `check-citations.mjs` 自检 **50/50 命中（±4 行窗口）**。
- **新门禁 `scripts/v2/check-metrics-contract.mjs`（C0~C6）+ `--selftest` 11 项**：把"文档契约名 ↔ Java 注册 ↔
  告警引用"三者拉平，含类型判据（Gauge 却以 `_total` 结尾报红）、typo 判据、以及一条
  `REGISTERED_MINIMUM = 3` 的**只准上调**下限（下调等于把判据改成装饰）。CI（`ci-v2.yml`）新增两步跑它和它的 `--selftest`。
- **判定力**：变异 **11/11 全部检出**（B 系列 6 条打注册实现，G 系列 5 条打门禁自己）。
  其中 `G2` 把下限抬成地板、`G5` 删掉门禁的分母自证 —— 用来证明"门禁改坏"这件事本身可被检出。
  run1 有一条 `B6` 锚点没找到，记为**探针失效**而不是"未检出"，改锚点后 run2 全绿。
  改完过滤器次序后又跑了 **run3**（`mutation-run3-current-tree.txt`）：11/11 仍全检出，
  且脚本回显的四个 sha256 与提交时的树逐一对上 —— run2 的哈希是改次序之前的文件，不能拿来当本卡的判定力证据。
- **自查自纠一次自己引入的 CI 红（X-1）**：上卡 `db93eb45` 的 `v1-blast-radius.mjs` 夹具带 `/v1/` 字面量，
  被同作业里的 `assert-v2-only.mjs` 判成 `V1_ROUTE` 命中 —— 那条 CI 自我上次提交起就是红的，
  因为我只跑了自己那条门禁。本卡补一条只点名该文件、只豁免 `V1_ROUTE` 的白名单，
  `hits 4→0`、`exempted 7→11`（豁免数量仍打印）。**请 L1 记流程约束**：改 `scripts/v2/**` 必须跑满
  `ci-v2.yml` "V2-only 静态门禁"作业的全部步骤（本卡之后是 5 步），而不是只跑自己新增那条。
- **两处口径没擅自改，只登记**：X-5 第 6 节 `{layer="edge"}` 那行在 Java 侧永远无法满足
  （nginx `limit_req` 不产 Prometheus 序列，`layer` 也不在第 3 节 label 列表里）；
  X-8 `/api/v2/health/ready` 会被计进 `http_requests_total` 分母 —— 当前只有发布脚本每 5s 轮询（≤60 次/切换），
  但 k8s 探针走 `/actuator/**`，若以后有人把探针改指过来，命中率类告警会系统性迟钝。
  另 X-4 `tenant_mismatch_total{domain}` 三域各有一个真实判定点、无单一漏斗，先定口径再实现。
- **删掉一处上卡的虚的（X-7）**：`WriteGate.source()` 是死代码，javadoc 却声称"供 `/api/v2/health/ready` 下发"；
  控制器为了不在免鉴权路径泄露文件路径本来就没用它。已删。
- 回归：reactor `verify -Pci` **1576 tests / 0 failures**（上卡 1570 + 本卡 6），
  `BugInstance size is 0` × 11 个模块。为此给 `V2MetricsFilter` 加了**单类**`EI_EXPOSE_REP2` 豁免
  （复制 `MeterRegistry` 是有害不是防御），没有通配、没有抬阈值。
  `verify-deploy.ps1 -Environment staging` **60 PASS / 0 FAIL**（与 VC-175 后同数，本卡未新增清单判据）。
- **仍未关**：B-2 剩下 13 条被告警引用的指标（X-3，按第 7 节"模块"列分派）、B-3 无进程级证据、B-4 无 staging/生产。
  本卡结论止步于"单测 + 门禁 + 清单一致"，需真环境的四条动作列在 `L8-exceptions-2026-09-21.md` 末节，
  **未用 mock 顶替**。X-2 另记一个并行环境缺陷：worktree 无 `node_modules`，
  `check-contract-sync.mjs` 在 L8 树里根本跑不起来，因此上卡转述的 B-5 结论在并行泳道不可复现。

## 16. 2026-09-21 L8 续（VC-177）：更正 §15 依赖的一处过度声明，并把"比率告警缺哪一半"做成判据

证据：`docs/evidence/VC-177/execution.md`。运行时与树身份：`Temurin 21.0.11+10` /
`Maven 3.9.16`（离线）/ `node v26.4.0`；工作树 `qoder/L8-0921`，基线 `1e795516`。

- **§15 有一条我写错的声明，这里更正**：`V2MetricsFilter` 的 javadoc 与本卡第三节表格原先说
  `feige_v2_http_requests_total` 是"三条命中率类 critical 告警的分母"。**照统称写的，没逐条读 expr**。
  实测 `v2-alerts.yml` 三条比率告警里**只有 `V2TenantMismatchRate` 除本指标**，另两条除各自的
  `payment_callback_received_total` / `content_reads_total`。⇒ VC-176 对告警面的净效果要小一档：
  它让那条 critical 不再会在分母上被 `clamp_min(...,1)` 钉成 1，**但它今天仍恒不响**（分子未注册），
  另两条**两端都缺**。
- **交付物因此不是"把注释改对"**：新增门禁判据 **C7**——比率式两端要么已注册、要么第 7 节那行**点名消费它的告警**；
  第 7 节 6 行按此补齐。判据带自己的分母：只认"一次除法 + 恰好两个本仓名字"，
  掺进 1 个/3 个以上名字记为"认不出"并**报红**（防止表达式改写后 C7 静默读成"本仓没有比率告警"），
  `--selftest` 增加"好样本必须确实解析出 1 条比率"的非空转断言，真仓侧加 `REAL_TREE_RATIO_ALERTS = 3`。
  自证 11 项 → **15 项**；变异 **G6**（停用比率循环）与 **G7**（把形状门改成 `if (false)`）均被检出。
- **范围判据是被真实样本逼出来的**：第一版把"任何含 `/` 的式子"当比率候选，`V2ProcessJvmHeapHigh`
  与 `V2BackupVolumeAlmostFull`（`jvm_*` / `node_*` 的 exporter 自身口径比率）当场误报 2 条。
  改成"本仓名字数为 0 才跳过"，并把这条边界写进注释——**误报是我自己的解析造成的，不是仓里的错**。
- **顺手扫到两处更大的，都没擅自改**：
  (a) 我给 §3 写的新注解引用成"第 6 节"，实测告警表在第 4 节（第 6 节是分层限流口径），已改；
  (b) **X-11**：第 4 节引言承诺 `service-monitor.yaml` 的 `PrometheusRule` 承载"关写入口=是"的那批，
  实测表里标"是" **6 条**、k8s 侧只有 **4 条** `V2Gate*`，缺 **`V2InboxPayloadConflict`**（重放被篡改，critical）
  与 **`V2DeadLetterOpen / V2DlqNotEmpty`**（资金类），该文件 grep `inbox|dead_letter|dlq` **命中 0**；
  且两边刻意改名（`V2TenantMismatchRate` vs `V2GateTenantMismatch`），没有任何机器判据能发现少一条。
  **没往 k8s 加规则**：加一条就是给生产加一个"会关写入口"的自动动作，属对外语义变更需拍板 → 登记待 L6/告警 owner，
  门禁侧留作 VC-178（C8：按 expr 的指标集合对齐，缺则红，已声明豁免失效也报红）。
- **我自己原地复现了一次记过的假绿**：单模块复跑用了 `-Dtest=A+B+C`，surefire 0 选中却 `BUILD SUCCESS`
  （VC-175 证据里写过同族）。这次靠"surefire 段后直接跟 Reactor Summary、中间没有 `Tests run:` 行"回查出来，
  改逗号后 `Tests run: 23`。**教训形态**：复跑是否成立以 `Tests run:` 行为准，不以退出码为准。
- 回归：reactor `verify -Pci` **1576 tests / 0 failures** + `BugInstance size is 0` × 11（本卡无新用例，
  Java 侧只改注释与一处断言文案，仍全量复跑）；`assert-v2-only`、`check-schema-catalog`、
  `check-metrics-contract`(+`--selftest`)、`check-citations` 50/50 全绿。

## 17. 2026-09-21 L8 续（VC-178）：X-11 收口 —— 文档承诺的"关写入口"必须在 k8s 形态真的存在（C8）

证据：`docs/evidence/VC-178/execution.md`。运行时：`node v26.4.0`；工作树 `qoder/L8-0921`，
基线 `76231f27`。**本卡零 Java 改动，故未跑 maven**（不是漏跑：改的只有 `scripts/v2/` 与 `docs/`）。

- **第四个引用面**：`OBSERVABILITY.md` 第 4 节引言说 `service-monitor.yaml` 的 `PrometheusRule`
  承载"表中标注'是否关写入口=是'的项"。逐行数实测：**6 行标"是"、其中一行点名两条告警 ⇒ 7 条**，
  k8s 侧只有 **4 条** `V2Gate*`。缺的 3 条是 `V2InboxPayloadConflict`（同 eventId 不同 payload =
  重放被篡改，critical）、`V2DeadLetterOpen`、`V2DlqNotEmpty`；该文件 grep `inbox|dead_letter|dlq`
  **命中 0**。切换时真正执行的是 k8s 那一份 ⇒ **这三道闸在该形态下并不存在**，而文档说它们在。
  与 VC-171 的 B、VC-175 的 B-1、VC-176 的 B-2 同形状。
- **为什么一直抓不到**：两边刻意不同名（`V2TenantMismatchRate` ↔ `V2GateTenantMismatch`），
  任何按名字的核对都发现不了少一条。⇒ C8 的"判据身份"取 **指标集合 + 比较符 + 阈值**，
  `sum()/max()` 包裹不算身份；正向（标"是"必须有 k8s 判据）与反向（k8s 每条判据要对得上 docker 规则）
  都判，且反向**不按 `V2Gate` 前缀筛**（改个名就绕过，而"改名只发生在一边"正是本判据要防的）。
  缺口允许点名豁免 `K8S_GATE_EXEMPTIONS`（形状照 `v2-spotbugs-excludes.xml`），豁免本身三条约束：
  指向已不在清单里的告警 ⇒ 红、无理由/过短 ⇒ 红、**其实已覆盖 ⇒ 也红**（补了规则却留着豁免要被看见）。
- **本卡自己被抓到的三处，都值得留在台账**：
  (1) 夹具给 `expectCovered` 传 `null` 当"不关心"，而 helper 判的是"应等于 null" ⇒ 自证当场红；
  (2) **裸 `includes` 让一次改名被吞**：`V2AlphaSeen` → `V2AlphaSeenTypo` 时 C8 没报红（新名含着旧名）
  ⇒ 匹配改成定界。这一条最重：**判据以为自己会抓改名，实际它把改名洗成了"还是原来那条"**；
  (3) `exempted` 读模块常量而非注入参数 ⇒ 夹具传的豁免全不生效、"已覆盖仍豁免"那条永不触发。
  另有一次 Edit 少写一行把 `analyze()` 的 return 对象删成了 `return {`（语法坏），按防自伤纪律回看才发现。
- **判定力**：`--selftest` 15 项 → **20 项**；变异 **G8**（"是否关写入口"列读成恒不标是）、
  **G9**（豁免失效不报）均被门禁自身检出，探针失效/未还原 0。另加一条**正向**夹具
  "只改 k8s 侧告警名必须仍然绿"——它不找红，是钉住"身份不是名字"这个决定，防后人顺手改回按名字匹配。
  真仓读数：**7 条对账 = 4 承载 + 3 已声明豁免**，PASS。非空转靠 `REAL_TREE_MARKED_GATE_ALERTS = 7`
  与"对账条目数 ≥ 标是条数"两条兜住。
- **刻意没做的事**：**没有往 `service-monitor.yaml` 加任何规则**。加一条就是给生产加一个
  "会关写入口"的自动动作，属对外语义变更 → 需 L6/告警 owner 就 X-11 拍板；文档只把承诺改成与实际一致。
- 回归：`check-metrics-contract`(+`--selftest` 20 项)、`assert-v2-only`、`check-schema-catalog`、
  `check-citations` 50/50、`verify-deploy.ps1 -Environment staging` **60 PASS / 0 FAIL** 全绿。
  本树 `.husky/_` 不存在 ⇒ 钩子不执行（X-10），以上手工跑，记录在 `pre-commit-gates.txt`。

## 18. 2026-09-21 L8 续（VC-179）：C9 把"分层限流"从口号变成对账 —— L8 号段 VC-170~179 收尾

证据：`docs/evidence/VC-179/execution.md`。运行时：`node v26.4.0`；工作树 `qoder/L8-0921`，
基线 `6cdb6dd6`。**本卡零 Java 改动 ⇒ 未跑 maven**（B 系列变异复跑时读到的三个 Java sha256
与 VC-177 提交时逐一对上）。

- **第五个引用面**：第 6 节原写"scope 与 nginx 分层的 **8 类一致**"。实测
  `nginx.conf:55-60` 是 **6 个 zone**、`RateLimitPolicy#defaults()` 是 **14 个档位**，
  8 与哪一边都不等；且两边粒度不同（zone 按路径前缀 / 档位按 scope），本就不是一一对应。
  逐条比速率的**实质结论**：**没有任何 zone 比其可比档位更紧** ⇒ 当前参数下这 6 个 zone
  正常流量里一个都不会先触发（`burst=… nodelay` 只影响瞬时），"分层"其实是
  一层真限额 + 一层只在应用故障时才可能起作用的粗筛。
- **两个产物各自声称与对方一一对应，两句都是假的**：`nginx.conf` 的注释也写着
  "与 OBSERVABILITY.md 的 429 指标一一对应"，而那一行的 `{status="429",layer="edge"}`
  在 Java 侧根本无法成立（X-5）。两处均已按事实改写；**X-5 的口径决定仍留给 owner，未擅改**。
- **新增判据 C9**：`ZONE_SCOPE_JOIN` 显式对照表（每条给可比档位，或 `scope: null` + 理由），
  新增 zone 不进表 ⇒ 红、表指向已改名档位 ⇒ 红、表里 zone 在 nginx 已不存在 ⇒ 红；
  任一 zone 比可比档位**更紧** ⇒ 红（应用那档永不生效）；第 6 节边缘行的每个速率必须与
  `nginx.conf` 一致，任何 `<N> 类` 计数句必须等于实测 6 或 14。非空转下限
  `REAL_TREE_NGINX_ZONES = 6` / `REAL_TREE_POLICY_SCOPES = 14`。
- **门禁拒绝"引用式绕过"**：我新写的更正段落里逐字引用了被删的"8 类一致"，C9 立刻把它又判红；
  改成不带数字的描述才绿。这是期望行为，也是这条判据真的在跑的证据。
- **判定力**：`--selftest` 20 项 → **26 项**（好样本非空转 + 5 张坏样本）；
  全量变异 **17/17 检出**、探针失效/未还原 0，含新增 **G10**（不再比较谁更紧）与
  **G11**（"N 类"计数句不再核对）。首跑 C9 在真仓报 1 项红，内容就是那句被删的计数承诺。
- **又一枚"退出码说谎"样本（本轮第三次，与前两次同族）**：`node 变异脚本 > 文件 2>&1; echo EXIT=$? >> 文件`
  这条复合命令的退出码由**最后的 echo** 决定，于是后台任务通知报 exit 0，而文件里是
  `SyntaxError … MUT_EXIT=1`（G11 的 `to` 里含 `''`，写进单引号串把 harness 自己弄坏了）。
  修成双引号并改为**先 `node --check` 再跑**。**判据**：包了重定向/追加之后，外层退出码不代表被测对象，
  一切以产物文件里的 `MUT_EXIT=` 与 `变异 N/M` 行为准。
- **刻意没做**：没有收紧任何 nginx 速率让"分层"名副其实 —— 那会改变对外 429 行为，属参数决策，
  交 L6/告警 owner（与 X-5、X-8 一并）。C9 只保证再出现"两层一致"这类说法时必须与两份真配置对得上。
- **号段收尾**：VC-170~174 `db93eb45` · VC-175 `fb747933` · VC-176 `1e795516` ·
  VC-177 `76231f27` · VC-178 `6cdb6dd6` · VC-179 本笔。号段内**未做**的仍是
  **B-3（真进程证据）与 B-4（staging/生产）** —— 两条都不是"再写代码"能收的，
  可执行清单与 X-1~X-11 集中在 `docs/evidence/L8-exceptions-2026-09-21.md`。
- 回归：C9 门禁 PASS、`--selftest` 26 项、`assert-v2-only`、`check-schema-catalog`、
  `check-citations` 50/50、`verify-deploy -Environment staging` **60 PASS / 0 FAIL**
  （改了 `nginx.conf` 注释故连清单门禁复跑）。本树 `.husky/_` 不存在 ⇒ 手工跑（X-10）。

## 19. 2026-09-21 L8 复核轮（VC-179 加固）：三处"能跑但判不对"的判据缺陷 + 两条抓不住东西的用例

起因是"再检查几遍"这句要求本身。前四张卡的门禁（C0~C9）当时都是绿的，本轮不再跑它们报的数，
而是**从全新检出的工作树复跑**并逐处质疑判据取数方式。结果找到三处真缺陷、两处无效用例。

- **先做一次"树外独立性"验证**：`git worktree add --detach` 到 `qoder/L8-0921` 后，
  在该树里跑 CI 作业的全部 node 步骤（`assert-v2-only`、`check-schema-catalog`、
  `check-metrics-contract` 及其 `--selftest`）与 `check-citations` ⇒ **全部 exit 0**。
  这排除的是"我的绿依赖本树未跟踪状态（node_modules / .env / .husky/_）"这一整类可能。
  新门禁只 import `node:*`，这是它能裸树跑成立的原因。
- **缺陷①（C8）列按下标取**：`cells[4]` 今天恰好对（实测表头 `关写入口` 就在下标 4），
  但插一列或换序后它会去读"关联目标"那一格 —— 里面出现"是"字就把非门禁项当关写入口，
  不出现就**静默把 7 条读成 0 条**（判据空转还报绿）。改为**按表头文字定位**；
  表头没有这一列 ⇒ `missingColumn` ⇒ 报红（判不了 ≠ 没有门禁）。
- **缺陷②（C7）§7 取行按"提到"**：实测 `feige_v2_http_requests_total` 在第 7 节被 **2 行**提到、
  其中只有 1 行是它自己那行，另一行是别处顺带写的"其分母已注册"。按"提到"取行的话，
  **别人行里的一句就能替某模块的缺口登记交差**，而登记存在的意义正是"谁去打这个点"。
  改为只认**首格就是该指标**的那一行。
- **缺陷③（C7/C8 共用解析）注释整串摘**：原实现是 join 之后再 `replace(/#.*/g,'')`，
  表达式块里出现一行注释会把它**之后的整段**吃掉 ⇒ 分母消失、比率退化成单名字。
  今天两份 YAML 的块内都没有注释（实测），所以是潜在而非现行假绿；改为**逐行摘**。
- **两条我自己写的用例抓不到东西**（这才是要紧的部分）：加固后我做了"反空转验证"
  （`docs/evidence/VC-179/verify-anti-vacuity.cjs`：把每处加固逐一改回旧写法，要求对应自证**立刻红**）。
  第一轮 **(b)(c) 两项仍报绿** ⇒ 用例是空的：(b) 我把"借用的一句"错放进第 3 节，而 §7 取行根本不读第 3 节，
  旧写法照样红；(c) 我只改回了两处中的一处（采集保留注释、但推送时没改回整串摘），根本没复现旧行为。
  两处都重做后，三项**全部**在旧写法下报红、在新写法下绿。**"我以为我测了"与"测到了"的差，只有这一类验证能拉开。**
- **变异锚点会被重构本身弄失效**：`G8` 的锚点是 `cells[4]` 那一行，改掉之后锚点找不到 ⇒
  harness 报 **"探针失效"** 而不是"检出"（16/17 + `MUT_EXIT=1`）。这是期望行为：
  锚点失配等于"这条判据没被攻击过"，绝不能记成通过。补锚点并同步改掉那条 `why`
  （它还写着"换列序会读成 0 条"，加固后这句话已经不成立）⇒ **17/17、探针失效 0**。
- `--selftest` 26 项 → **30 项**。本轮未改任何 Java / 清单产物，故不重跑 maven 与 `verify-deploy`
  （上一次全量读数仍是 reactor 1576 tests / 0 failures、`BugInstance size is 0` × 11、staging 60 PASS / 0 FAIL）。
- **给下一轮的可复用判据**：新写一条"数格子"式判据时，除了"坏样本要被抓到"，
  必须再做一次**把加固改回旧写法**的反空转验证；而任何**按下标/按"提到某名字"**取数的判据，
  默认视为待加固 —— 它们在全绿的那天就已经和现实脱钩了。

## 20. 2026-09-21 L8 第四轮复核（VC-175/VC-179 收尾后）：把"我的工具"放到干净检出树 + CI 钉的运行时上再跑一遍

上一轮的方法论是"质疑判据取数方式"，这一轮换一把尺子：**同样的命令换一棵树、换一个运行时**。
结果分三档：**我自己的工具坏了**（两处，都已修）、**不是我的文件**（一处 CI 缺陷，只登记不越界）、
**检查过确认不需要改**（一次全仓锚点普查 + 一次换运行时补测）。外加台账文件自己的两处坏。

- **跨行锚点 × CRLF（两处，都是我的）**：本仓**没有 `.gitattributes`** 且 `core.autocrlf=true`
  ⇒ 索引里 LF、检出后 CRLF。`verify-anti-vacuity.cjs` 与 `mutate-VC-175.mjs` 的 `A1` 用**带 `\n` 的字面量**
  去匹配被跟踪文件 ⇒ 开发树绿、干净树分别报 `✗ (b)(c) 锚点没命中` 与 `探针失效 … 12/13`。
  两者都**没有假绿**（锚点失配记"探针失效"，是上一轮定的口径在起作用）。修法不同：验证器读入即归一；
  变异 harness **不能**归一整个文件（那会把每行行尾都改掉、"只改了那一行"就成假的，且 sha 还原要按字节比），
  改成按被变异文件自己的行尾落地锚点（`matchEol`）。复跑：开发树 `13/13`、干净 CRLF 树同样 `13/13`，
  两棵树 `git status --porcelain -- server-v2` 皆空。证据 `docs/evidence/VC-175/eol-anchor-and-node22.txt`
  ＋ `mutation-full-eol-fix.txt` / `mutation-full-crlf-tree.txt`。
- **普查（检查过、不需要改的）**：对整棵树所有 `js/mjs/cjs/ts` 扫"锚点字面量里含 `\n`"的形状 ⇒
  **命中 3 处、2 个文件，全是我自己的**（`docs/evidence` 下 7 个 `.mjs/.cjs`、5 个 harness、42 处单行 `from:` 都不在此列）
  ⇒ 其它泳道都是单行锚点，无同类待修项。门禁侧逐条读过：`assert-v2-only` 的 9 条规则
  **没有一条以 `$` 收尾**（它用 `split('\n')`，每行留一个尾随 `\r`，但规则都在行内匹配 ⇒ 不受影响）；
  `check-metrics-contract` 一律 `/\r?\n/`，唯一的裸 `\n` 判据 `indexOf('\n## ')` 在 CRLF 下仍命中
  —— 这不是推断：干净树里它 `--selftest` 30 项 + 真仓分母下限全部命中。
- **CI 钉 Node 22，我此前只在 v26.4.0 上跑过** ⇒ 补测：`node v22.18.0` 下 **8 个 node 入口全部 exit 0**
  （`check-metrics-contract` 门禁本体与它的 `--selftest`（30 项）；`check-schema-catalog` / `assert-v2-only` /
  `verify-import-parity` / `v1-blast-radius` 四条自证；`verify-anti-vacuity.cjs`；`check-citations.mjs`（50/50））。
  新门禁只 import `node:*`，这是它能换运行时、也能在裸树跑成立的原因。
- **X-12（不是我的文件，只登记）**：`ci-v2.yml` 的 `v2-purity` 作业只有 `checkout` + `setup-node`，
  却调用需要 `yaml` 的 `check-contract-sync.mjs` ⇒ **该步在 CI 里必然非零退出**。实测两棵树对照：
  干净树 `exit=1` 点名"请先在仓库根执行 pnpm install"，主树同命令 `exit=0` 通过。
  这把 X-2 的归因（"泳道树没装依赖"）**更正为**：那条门禁声明了作业不提供的外部依赖；
  也让 X-1 那句"改 `scripts/v2/**` 要把作业每一步都跑一遍"在裸树里做不到（5 步里只有 4 步能跑）。
  `check-contract-sync.mjs` 归 **L6**（号段 VC-160~169）、`.github/workflows/**` 不在任何泳道的可写清单里
  ⇒ 我没动，给了两处可选改法。**未在真实 Actions 上观测到**（本机无 `gh`、分支未推），一句可证伪。
- **X-13**：`.gitattributes` 缺失是上面 CRLF 一族的根条件。加它=一次性改动全仓所有文本文件的检出形态、
  别人在途 diff 全变 ⇒ 属 L1 拍板，不属本卡顺手做。
- **顺带修掉台账文件自己两处坏**（`docs/evidence/L8-exceptions-2026-09-21.md`）：① X-11 那一行**被写成两个物理行**
  且格内有 **4 根裸竖线** ⇒ 渲染成 10 列、表格断了；② 该行给的"复跑命令"
  是 `awk … | grep -E "^| V2"` —— 那根 ERE 交替使模式**匹配所有行**，**它从来没真的数出过 6**。
  改成引用门禁自己的 `--json`（今日复测：`markedGateCount=7`、`gateCoverage` 里 4 条 k8s 承载 / 3 条已声明豁免），
  并把整份移交清单的表格用一次性脚本按"每行 6 格、无裸竖线"复验通过（15 行全合）。
- **没跑什么（如实）**：本轮零 Java 生产代码改动；但为跑变异检验，在两棵树里各执行了一整套
  `mvn -o test -pl feige-web -am`（13 条变异 × 2 棵树，全部按预期转红）。**未重跑** reactor 全量、
  SpotBugs、`verify-deploy.ps1`、Testcontainers 真库 —— 上一次的全量读数（reactor 1576 tests / 0 failures、
  `BugInstance size is 0` × 11、staging 60 PASS / 0 FAIL）仍是当前有效读数。**B-3（进程级证据）与 B-4（staging/生产）本轮依然未关。**


## 21. 2026-09-21 L8 第五轮（B-3 关闭）：V2 第一次真起进程，三个"静态全绿"的交付面缺陷当天现形

前四轮都在同一棵静态树里质疑判据取数；这一轮换手段：**把 docker-v2 真起起来、把 jar 真跑起来**，
让每条声明被真消费者读一次。读数见 `docs/evidence/VC-175/b3-real-process.md`（含运行身份）。

- **进程真的起来了**：`Started FeigeV2Application in 5.123 seconds`，prod profile、真 MySQL 8.4.11 +
  Redis 7.4 + RabbitMQ 3.13。Flyway 对全新库跑完 **23 条**，库内 `information_schema` 数到 **111 张表**，
  `failed_rows=0`。顺带把 §1 里"字典序 head"的隐患打成实测事实：`head_by_installed_rank=23` 而
  `MAX(version)='9'` —— A3 那条变异不是假想敌。
- **三道闸门与两条判据逐状态验证**：426（无头 / 1.9.9 / 非法值 → 拒；`2.0.0-beta` 与 `2.0.0` 同版 → 放行）、
  429（capacity=5 的 login 档：桶跨请求形状累计，第 4 次命中，带 `Retry-After: 11`）、
  停写（闸门文件热改 6 个状态：false/缺失/垃圾值 → 503 WRITE_FROZEN，`true`/` TRUE\n` → 放行，
  ready 始终 200 只翻 `writeFrozen`，回调不被停写拦）。两条判据的响应与本轮新写进契约的视图逐字段对齐。
- **缺陷 1（MySQL）**：建账号脚本的认证探测用了 `mysqladmin ping` —— 它判"有没有应答"，认证被拒也 exit 0
  ⇒ 恒真 ⇒ 1045 ⇒ 容器被自己打死 ⇒ `restart: unless-stopped` 拉起第二次 ⇒ 第二次不再执行 initdb.d ⇒
  四个账号永久缺失且一路 healthy（`RestartCount=1` 是唯一物证）。改成真查询探测 + 回读
  `mysql.user`/`mysql.db` 断言，并把"最小权限"补成双向证据（app 读 `mysql.user`、ro 建表都被 1142 拒）。
- **缺陷 2（RabbitMQ）**：`load_definitions` 一生效 broker 就跳过默认账号播种（日志原话
  "Will not seed default virtual host and user…"），而仓库定义刻意不含 users ⇒ 零用户 ⇒ 后端
  `PLAIN login refused` ⇒ readiness 里 rabbit DOWN ⇒ `/api/v2/health/ready` 恒 503 ⇒ 切换第 5 步永不放行。
  修法：拓扑与账号两份定义共置目录（`10-topology.json` 绑仓库文件、`20-users.json` 由一次性服务渲染）。
  渲染器第一版也被自己的回读拦住（root 写 0600 而节点跑 uid=100 ⇒ BOOT FAILED）——那条失败路径是响的。
- **缺陷 3（配置缺省值指向不存在的名字）**：`feige_app` / `feige` 两个缺省用户名、`serverTimezone=UTC`
  这一条孤例。已对齐；`RSA_PRIVATE_KEY` 在 V2 **无任何消费方**（以非法值注入并成功签发为证）只登记，见 X-14。
- **判据本身也被测到一处**：`/api/v2/health/migrations` 恒 503 `NO_FLYWAY_ENDPOINT` —— 装配依赖
  自动配置的 `FlywayEndpoint`，而它带 `@ConditionalOnAvailableEndpoint`、交付清单的 exposure 不含 flyway。
  **更糟的是既有单测把这件事钉成了契约**（`V2WebConfigurationWiringTest` 原断言"端点缺席时报
  NO_FLYWAY_ENDPOINT 且照样起得来"，26 条相关用例全绿）。改为装配处自构端点，原因码退役，
  新增 `judgeSurvivesShippedExposureList` 把"清单不含 flyway"与"判据仍可用"钉在一起，并配 A12 变异。
- **契约侧**：两条切换判据进 openapi（免 token、免版本头、5xx 仍回视图），豁免清单改成**双向**断言
  （只允许清单内偏离；清单里的名字不再偏离时也报红）。A7/A10 变异重锚 + 新增 A12，`mutate-VC-175.mjs` 14/14 被检出（探针失效/未还原 0）。
- **新门禁 `check-gate-runtime.mjs`**（G0..G4）：把"门禁跑不跑得起来"变成机器判据。它的夹具原先不带
  `on:`，于是解析器把 `push/pull_request/workflow_dispatch` 当成作业（真仓分母 8 vs 实际 5）而 11 条
  坏样本用例全绿 —— 判据自己的分母失真正是它要防的事，故补"分母自检"一条；当前 14 条自证全过。真跑点名 6 条（见下条 X-15），
  所以先不接进 `ci-v2.yml`（接上即红），豁免理由写在 `MANUAL_ONLY_WITH_REASON` 里。
- **观测面的诚实化**：`v2-alerts.yml` 里 7 条告警引用的指标在 V2 无生产者（另 6 条只在看板里），
  已在规则文件里**就地标注"当前不会触发"**并加文件头说明 —— 门禁 C6 早就知道（`unregisteredReferenced=13`），
  但只有翻 OBSERVABILITY.md 第 7 节的人才看得见；值班读的是 rules 文件。
- **更正 §20 里我自己的一处过度声明**：那一节写"`node v22.18.0` 下 8 个 node 入口全部 exit 0
  （… `check-schema-catalog` / `assert-v2-only` / … 四条自证）"。**其中两条根本没有 `--selftest` 实现**：
  `check-schema-catalog` 与 `assert-v2-only` 收到这个参数时被当成普通运行（实测：带不带该参数
  **输出逐字节相同**、exit 都是 0 —— 它们只是把正常检查又跑了一遍并通过了）。所以那一句里的"自证"
  对这两条不成立，"exit 0" 是空旗标造成的假绿 —— 与本仓 `check:gate-selftest` 要防的是同一件事，
  而我自己的台账踩了一次。真实情况：`verify-import-parity`（16 坏样本 + 2 干净样本）、
  `v1-blast-radius`、`check-metrics-contract`（30 项）、`check-gate-runtime`（14 项）**有**自证；
  `check-schema-catalog`、`check-contract-sync`、`assert-v2-only` **没有**。
  本轮把新门禁 G3 的覆盖面从 `check-*` 扩到 `check|assert|verify-*`，并把"有没有自证"的判据
  从"字符串里出现过 `--selftest`"改成"**是否解析这个参数**"——`assert-v2-only` 那处出现是它
  豁免清单里描述别的脚本夹具的文案，按旧写法会被判成"有自证但 CI 没跑"（错的），而且这条
  判别差异正是上一段假绿的来源。配套加一条自证用例（夹具 GOOD_BETA 去掉 argv 解析、只留文案），
  14 条自证全过；真跑点名 6 条（5 个文件，verify-import-parity 同时中 G2/G3），已在 X-15 归口。
- **顺带一个会被误读成漂移的数**：`check-schema-catalog` 报 `tables=110`，而
  `information_schema.tables` 数到 111 —— 多的那一张是 `flyway_schema_history`（不是业务表）。
- **没跑什么（如实）**：`--profile mysql-ha` 整链（副本脚本改完没跑，replicator 账号已实测建出）；
  outbox→rabbit 真投递（要业务事件）；backup 产物链；k8s-v2 形态；ES profile；429 的多副本共享扣桶。
  本轮改了 Java 生产码 2 个文件 + 测试 2 个文件，跑了 `mvn -pl feige-web -am test`（4 个类 26 例全绿）与
  重新打包；**reactor 全量 `verify -Pci` 本轮未重跑**（下一次提交前补）。**B-4（staging/生产）仍未关。**

## 22. 2026-09-21 L8 第六轮（收尾复验）：§21 欠的那一条补上了，外加一次"我自己造的假红"的解剖

读数与身份全在 `docs/evidence/VC-175/final-verification.txt`（树 `c32a4431`、JDK 21.0.11、
Maven 3.9.16 `-o`）。§21 那句"本轮未重跑"按原样留着不涂改，这里记账：

- **干净全 reactor** `mvn -B -ntp -o clean verify -Pci`：BUILD SUCCESS 12/12，
  **1577 例 / 0 Failures / 0 Errors / 0 Skipped**，SpotBugs 在 11 个有源码的模块上全部
  `BugInstance size is 0`（无豁免），01:46 min。
- **真容器 IT** `mvn -B -ntp -o -Pintegration test -Dtest='*IT'`（CI 的第二个作业形状）：
  BUILD SUCCESS，feige-bootstrap **63 例 / 0 失败 / 0 错误 / 1 skip**，其中
  `V2SchemaInstallIT` 5/5 在真 mysql:8.4 容器 + Flyway 全量建库上绿。
  唯一那条 skip 逐名点名（`CommercePartyPagingCursorIT.errandPartyPagingWalksCursorWithoutDupOrLoss`）：
  它的 `@Disabled` 理由是**两段**的 —— "缺 `errand_order.paid_at`"那一段**已由 `V21__errand_order_paid_at.sql`
  修掉**，当前根因是 `errand_order.rider_income_minor` 的 `NOT NULL DEFAULT 0` 与聚合契约
  "NULL=未固化"冲突，用例注明唯一修法是迁移改 NULLable；那条迁移在主线是
  `V25__errand_rider_income_nullable.sql`，而**我的迁移头是 V23**（主线 V28）⇒ 这条显式 skip
  在我这一轮是成立的，合并后何时摘 `@Disabled` 归 commerce 泳道，不由我改。
  另外 feige-web 与上游模块**没有** `*IT` 类，所以 63 例全在 bootstrap ——
  别把这句读成"全仓 IT 都跑过了"（同一命令去掉 `-pl` 跑整仓：63/0/0/1、04:38 min，逐项相同
  ⇒ 差值为 0 本身就是结论：真库 IT 只落在装配模块）。
  顺带量了合并面：主线 V24~V28 五个迁移里 `CREATE TABLE` 命中 **0**（全是补列/改列），
  所以合并不会给我的表分类门禁（`check-schema-catalog`，tables=110）添未分类新表。
- **一次假红，形状值得所有泳道记住**：首次全 reactor 里 bootstrap 的 91 例已经全绿，
  只有 `spring-boot:repackage` 因为**我自己为 B-3 起着的后端进程持有 jar**（Windows 不许重命名）而失败；
  杀进程后我用 `mvn ... -rf :feige-bootstrap` 续跑，得到 **21 个 Errors**
  （17 × `AbstractMethodError`：`InboxRepository.update` 在我树里是 `(InboxEvent, Instant)`、
  在主线是 `(InboxEvent, int)`；4 × `evt-1` 被"eventId 必须规范 UUID"的构造期校验拒掉）。
  三条判据证明这不是交付缺陷：① `git diff --name-only 4a34f1c6..qoder/L8-0921 --
  server-v2/feige-bootstrap` 只有 `application.yml` 一个文件，那 4 个报错测试我从未碰过；
  ② 主线自己那 4 个文件已与新签名自洽（其 `OutboxDispatcherTest:36` 还专门写了"信封构造期已拒绝
  `evt-1`"的注释）；③ `-rf` 不带 `-am` 不走 reactor，上游从**共享 `~/.m2`** 取别的泳道 install 的
  主线产物 = "我的 fork 期源码 × 主线字节码"。同一台机器的整 reactor 0 失败就是对照实验。
  ⇒ 纪律重申（本轮又被它咬掉 15 分钟）：**`-pl X` 与 `-rf :X` 必须带 `-am`**，否则读数不属于你的树。
- **合并就绪对账**（只读，`git merge-tree --write-tree`，不动任何工作树）：分叉点 `4a34f1c6`，
  主线领先 56 提交 / 我领先 17；冲突**恰好 2 个** —— 台账本身 + `V2AiControllerTest.java`。
  对合并产物树扫 `new V2GatewayProperties(`：16 处调用点只剩 1 处是 4 参，且那行正落在冲突块内
  ⇒ 我在 `db93eb45` 加的第 5 个分量 `writeGateFile` 带来的 arity 风险是**响的**，不会静默编译失败；
  解法一行，已写在 X-16。刻意没有为了"兼容"去加便捷构造器 ——
  `V2GatewayProperties.java:26-27` 那条（record 两个候选构造器 ⇒ Boot 拒绝绑定整个
  `feige.v2.release` 前缀）是本轮之前就用 `V2ReleasePropertiesBindingTest` 钉住的真实启动期约束。
- **顺带量到一件会咬 V1 镜像构建的事**：`git status` 一度报 53 个文件脏，逐个与 blob `cmp`
  **53/53 逐字节相同**（`core.autocrlf=true` 的 stat 假红，`git checkout --` 后归零 ⇒ 本轮绿灯的输入
  确实等于 `c32a4431`）；但全仓**索引 blob** 里含 `\r` 的 `*.sh`/Dockerfile 是 **0 个**，而
  **已检出的工作副本**仍有 **13 份带 CRLF**（含 `scripts/blue-green-deploy.sh`、
  `docker/mysql/init/*.sh`、`server/Dockerfile`）—— `docker build` 拷的是工作副本，
  那正是 VC-175 抓到的 `/bin/bash^M: bad interpreter` 静默失效形状；`.gitattributes`
  只保下一次检出，保不了磁盘上已有的副本 ⇒ 逐泳道动作，登记 X-17。V2 交付面（`docker-v2/`、
  `k8s-v2/`、`scripts/v2/`）实测不在名单里。
- **node 门禁复跑的 runtime（本条已被收尾轮更正，原文照留便于追溯）**：下面这段是 §22 当时写的 ——
  "本机 node 现为 **v26.4.0**，而 CI 钉 `NODE_VERSION: '22'`（node22 便携版本轮不存在）。
  所以 §20/§21 里'在 CI 钉的运行时上跑过'这句话对 2026-09-21 这一轮不成立，本轮只在 v26 下复跑过
  7 个脚本"。**括号里那句是错的**：便携版一直在 `C:/Users/Admin/node22/node-v22.18.0-win-x64/`
  （`…/node.exe -v` → v22.18.0），我把"没在 PATH 上"当成了"不存在"，判据只用了 `which -a node`。
  ⇒ 结论也要反过来：那 7 个脚本后来在 **v22.18.0 下逐条重跑过，每一格 exit code 与 v26 相同**
  （读数见 `docs/evidence/VC-175/final-verification.txt` §5 末），所以 §20/§21 那句"在 CI 钉的
  运行时上跑过"对本轮**成立**，当时收回去收早了。三条空旗标（`assert-v2-only` /
  `check-schema-catalog` / `check-contract-sync` 的 `--selftest` 输出与裸跑逐字节相同）照旧，仍归 X-15；
  `check-gate-runtime` 裸跑 exit=1 点名 6 条也是按设计（两个运行时下都是 6 条）。
- **豁免清单鉴别力**：`node docs/evidence/VC-175/mutate-contract-exemptions.cjs` 复跑 **4/4**
  按期望检出、探针失效/未还原 0 项，跑完工作树干净。
- **没跑什么（照旧如实）**：B-4（staging/生产）仍未关；k8s-v2 形态、ES profile、多副本共享扣桶
  仍未跑；`--profile mysql-ha` 整链与 `backup-v2.sh` 产物链当时没跑 —— **同一天晚些时候两条都跑穿了**
  （见 §23、§24，各带缺陷清单，这句保留只为标记 §22 当时的边界）。
  "CI 的 v2-purity 在 node 22 下的复跑"这一格也已部分作废：门禁脚本本身已在 v22.18.0 下逐条重跑，
  没跑的只剩**那个作业作为 CI 一步跑起来的样子**（它缺 install 步 = X-12，与 node 版本无关）。

## 23. 2026-09-21 L8 第七轮（mysql-ha 真演练）：§22 那句"没跑"当天就被自己推翻，一次跑出四个缺陷

上一条的"没跑什么"清单里第一项 `--profile mysql-ha`，在写完几小时后就地补做了 —— 逐项读数与
身份见 `docs/evidence/VC-175/mysql-ha-drill.txt`。**结论：这条链上没有一个环节是按设计走通的**，
四个缺陷全部只有真起容器才看得见，静态检查看一百遍也是绿的。

- **缺陷 1（根因）**：副本把 `super_read_only=ON` **烘进 `[mysqld]`** ⇒ 官方 mysql 镜像在临时
  服务器上执行**它自己的**设密 SQL（`ALTER USER 'root'@'localhost' …`）先撞
  `ERROR 1290 … --super-read-only`，entrypoint 当场退出、容器重启，而第二次启动因为数据目录已非空
  **整段跳过 initdb.d**。后果三连：root 停在**空密码**（回读 `authentication_string` 长度=0，
  主库同一查询非 0）、复制通道**永远建不上**（`replication_connection_configuration` 回读 0 行）、
  而这一切发生在"MySQL ready for connections"+`restart=unless-stopped` 的健康外观里 ——
  与 VC-175 主库那条"initdb.d 静默不执行"完全同一形状。
  判据是日志**行序**：1290 出现在我脚本任何一行 echo 之前 ⇒ 撞墙的不是我改的那条 `CHANGE
  REPLICATION SOURCE`。我最初假设是后者，并据此先加了 `SET GLOBAL super_read_only=OFF` 再退回来 ——
  记下来是因为"想当然的因果"会把修复方向整个带走。
  修法：护栏从 conf.d 移出，改由 init 脚本在通道建好后 `SET PERSIST super_read_only=ON`
  （跨重启保留、真实例一起来即生效、不影响复制线程回放）。
- **缺陷 2**：副本 healthcheck 写的是 `mysql -h 127.0.0.1 -u root`，而 root 只有 `localhost`
  条目 ⇒ TCP 直接 1130，**这条 healthcheck 从写下起一次都没通过过**。改 `--protocol=socket`。
- **缺陷 3（我本轮新写的代码里的）**：改成 socket 后我写成
  `-e "SELECT 1 FROM performance_schema.replication_connection_configuration LIMIT 1" >/dev/null`
  —— 而 mysql 在**零行**结果时同样 exit 0，判据只看退出码就等于"通道不存在也绿"，结构上不可能变红。
  修法：结果过一层 `grep -q .`。双向变异实测同一条命令：有通道 exit=0、
  `STOP REPLICA; RESET REPLICA ALL;` 之后 exit=1。
  这是本卡在"命令成功 ≠ 判据成立"上第二次撞到（第一次是主库的 `mysqladmin ping`），
  而且这次是**我自己刚写的那条**。
- **缺陷 4**：MySQL 8.4 的 `CHANGE REPLICATION SOURCE` 对复制账号密码有 **32 字符上限**，
  但主库 `CREATE USER` 与登录探测都不限（本轮演练值 44 字符，前两步全绿、只有最后一步拒
  `ERROR 3056`，而拒的代价又是 initdb.d 从此不再跑）⇒ 副本脚本前置点名判长度 +
  `.env.example` 写明 ≤32。这是"两个产物对同一事实各判各的"那一族的又一个实例。
- 顺带修掉脚本头一句与实现相反的描述（"3) 只启动 IO/SQL 线程" —— 本清单刻意**不** START REPLICA）。
- **从零复验**（删卷重建，`restarts=0` 且 health=healthy 是第一次出现）：
  探测第 1 次即成功 → "复制通道已建立、只读护栏已持久化"；显式 `START REPLICA` 后
  `Replica_IO_Running=Yes / Replica_SQL_Running=Yes / Seconds_Behind_Source=0 / Last_*_Errno=0`，
  `gtid_executed` 主库 `…:1-210`、副本含同一串 ⇒ 判"追上"用 GTID 集合对齐，不用"线程 Yes"。
  数据面：`information_schema.tables` 主 111 / 副 111（副本一行迁移都没跑）；主库 INSERT
  → 4s 后副本读到同一条；**反向控制**：副本上 INSERT 被 1290 拒（证明护栏在真实例上生效，
  不只是 `@@` 变量好看）；主库 DROP 演练表也走到了副本（表已清）。
- **仍没跑**：PITR 的**回放**侧（`backup-v2.sh` 的 mysqldump + binlog 追放）与"副本提主 + 应用改指"
  的完整台本；同主机双容器不构成跨故障域 HA。B-4（staging/生产）仍未关。
- 演练善后：副本容器与副本卷已删；B-3 那三个容器 **stop 未 rm**（随时可再起来复现）；
  staging 主库的 `feige_v2_replicator` 密码为过 3056 这一关轮换过（44→24 字符），
  该账号现在没有消费方；密码只在 Temp 那份 env（`fg-v2-b3.env`）里、未进仓库
  （宿主上 chmod 不生效，"0600"那句见 `docs/evidence/VC-175/mysql-init-silent-loss.txt` 身份段的更正），
  且该 env **刻意保留** —— 但不是"停住的容器要靠它才起得来"（凭据写在容器配置里，`docker start`
  不读 env；本轮实测只 start 就拿到 PONG），真正的理由是下一次 `docker compose up` 会重建容器并
  重读 `--env-file`，而卷里已建的 `FEIGE_APP_PASSWORD` 对应的账号口令不会跟着变。
  本轮结束时其余演练脚本都已删除。

## 24. 2026-09-21 L8 第八轮（备份→恢复产物链真跑）：一个"报告成功的空备份"，和一条从来没跑到库里的对账

§22/§23 的"没跑什么"里最后剩的 `backup-v2.sh` 产物链，这一轮跑穿了。逐项读数见
`docs/evidence/VC-175/backup-restore-drill.txt`。**五个缺陷 + 我自己演练脚本的一次假绿**，
全部只有真执行才看得见：

- **A｜备份一直在产出 20 字节的空 gzip，还报告"全量完成：20 字节 sha256=…"**。三层叠加：
  `--defaults-extra-file` 不在命令行首位 ⇒ 被当未知变量，mysqldump **从未连库**
  （证据在 `*.dump.err`，而没人读那个文件）；`mysqldump … | gzip` 在 `set -eu` 下只取最后一个
  命令的退出码 ⇒ 失败被吞；产物只"写 sha256"不"核 sha256"、只判"文件在"不判"内容对"。
  修法三件一起做：`--no-defaults` + 先落盘再收 `$?`（`|| DUMP_RC=$?`，否则 `set -e` 抢在诊断之前）
  + **与活库对账 `CREATE TABLE` 条数 == BASE TABLE 数** + `sha256sum -c` 自复核 +
  stderr 出现权限类报错一律 FATAL。复跑：`全量对账通过：111/111 张表，未压缩 173662 字节`。
  这一条最吓人的地方在于：坏备份带着正确的 sha256 和 manifest 躺在备份卷里，
  只有真去恢复的人才会发现里面是空的 —— 而恢复路径本身当时也是坏的（见 C/D/E）。
- **B｜`--routines/--events` 的权限前置写不对，而且错法会炸掉整段 initdb.d**：8.4 的 GRANT
  解析器拒 `SHOW ROUTINE`（带空格，1064），正确是 `SHOW_ROUTINE`，且它不落 `mysql.user`
  也不落 `mysql.db`（两处都无此列），实测落在 `mysql.global_grants`；`EVENT` 才是 `mysql.user` 的列。
  我一开始加的那行正好是错拼写 —— 它在 `01_create_v2_users.sh` 里会以 1064 中止整段建号，
  与 §23 副本那个"静默不执行"同一形状；靠真执行 GRANT 才拦下来。断言按两张表分别回读，
  并把断言 SQL 逐字抽出来在真库单独跑过（无 1054/1064、返回单个空行=无缺项）。
  当前库 sp/ev 数量实测为 0，所以这个坑今天是隐性的，而应用账号有 `CREATE ROUTINE`（迁移要建
  存储过程），一旦有了就是备份静默少对象。
- **C｜`restore-drill.ps1` 改写的 dump 头部是坏 SQL** ⇒ **任何快照都导不进去**：
  `'CREATE DATABASE.*?<源库名>'` 非贪婪且不含闭合反引号，撞上真实头部
  `CREATE DATABASE /*!32312 IF NOT EXISTS*/ \`feige_campus_v2\` /*!40100 … */;`，
  留下游离反引号 ⇒ `ERROR 1064 near '`feige_campus_v2_drill`;'`。改成只换那一个 token
  （两侧反引号进模式，顺带保住字符集片段）。
- **D｜改写按系统 ANSI 读 dump** ⇒ V2 每张表的中文注释全炸（实测 1064 指向一段 GBK mojibake）。
  也就是说：**只要快照里有非 ASCII 注释就导不进去，而这是 V2 每个快照的形状**。
  改成显式 UTF-8 无 BOM 逐行改写，并加一道"不应再有 `USE `<源库>``"的自检
  （反引号必须在模式里：不带它就既不匹配残留、又把成功行误判成残留 —— 恒假与恒真两头）。
- **E｜15 条对账 SQL 从来没跑到过库里**：`Invoke-DrillSql` 没带 `--database`，而对账用的是
  不带库名前缀的表名 ⇒ 15 条全部 `ERROR 1046 No database selected`，第 4/5 步（借贷平衡、
  分录链、幂等、钱包一致、退款不超付、outbox 超期、死信、租户归属…）从未真正执行过一次。
- **F｜跑通后确认了一件好设计**：drill 会逐份点名 `upload_state=skipped` 并拒绝演练
  （exit 2 "不得记为可用备份"）—— `backup-v2.sh` 的 manifest 与这道闸之间的契约此前从没被测过。
- **我自己的假绿**：第一版手工对账用 `MD5(CONCAT_WS('#', \`t\`.*))` 取内容指纹，该语法非法 ⇒
  两侧都失败返回 `n/a`，而 `n/a == n/a` 被我的脚本印成"一致 ✓"。改 `CHECKSUM TABLE` 才拿到真数：
  **逐表比对 111 张、一致 111、不一致 0**，结构指纹（表名|列数|列名集合的 MD5）两侧相同。
- **交付物端到端**：`restore-drill.ps1 -SelfTest` 4/4 拦住写语句；全量跑 `DRILL_EXIT=0`、
  结论 PASS、失败项 0（sha256 OK / 可导入 OK / 15 条对账 PASS / TENANT_OWNED 空值 0/78）。
  **但这句 PASS 只等于"机制通了"**：staging 快照里账本分录总数=0，那 15 条断言是在空账本上成立的。
- **仍未**：PITR 回放（全仓 `git grep mysqlbinlog` 命中 **0**，仓库里没有任何增量回放实现 ——
  这与 `RPO-RTO.md` 自己的结论一致："核心账务 RPO ≤5min **达不到**，实际 ≈15min"，
  所以本条不是新缺陷，但也**没有因为这次演练而变成已达成**）；跨故障域上传的三条工具分支；
  非空账本上的对账复验。B-4（staging/生产）仍未关。
- 善后：隔离库与手工恢复库已 DROP（回读活库 111 张表、`%drill%/%restore%` 残留 0）；
  宿主侧 shim/快照副本/evidence 目录已删；备份卷里故意留了一份空 gzip 坏样本作为 A 的实物证据。

## 25. 2026-09-21 L8 第九轮（收尾处置）：清掉演练残留，顺手把自己写错的五句口径改对

这一轮**没有新代码**，做的是 §21~§24 那几轮的善后：删 Temp 里的演练残留，然后回头把证据里
"依赖那些临时文件才成立"的说法逐条改到文件没了也站得住。清的过程中又发现自己有**五处**口径
过期或干脆是错的，逐条改（下面"更正 1~5"，其中 4、5 是本轮执行时才暴露的）。
（本轮唯一往磁盘上写的东西是 13 个 V1 脚本的**行尾刷新** —— 提交内容零变化，见"更正 5"。）

- **清理范围**：Temp 下 75 个 `b3-*` / `fg-v2-b3-*` 一次性 driver 与 raw log 已删；只保留三份
  （`fg-v2-b3.env`、`fg-v2-b3-secrets.sh`、`fg-v2-b3-override.yml`）。四条 raw log（约 1.2 MB）
  **没有**为了"证据齐全"塞进仓库：它们的读数本来就已逐行抄进 `VC-175/final-verification.txt`，
  而复跑路径是 §1/§2 标题里那两条 mvn 命令，比读我的日志更有说服力。入库前先扫过凭据
  （只命中 `executeWithoutCancellationToken` 这类栈帧名），确认删除不涉及掩码。
- **更正 1（X-10）**：上一卡记的"fg-L8 树没有 `.husky/_` ⇒ pre-commit 静默不跑"这句已过期 ——
  本轮建树补过 `pnpm install`，两个运行时目录都在（`.husky/pre-commit` 02:47 落盘、
  `.husky/_/pre-commit` 07:18 落盘），而 **07:18 之后**我提交的每一个提交（从 `b7d0dd66` 起）
  输出里都能看到 `lint-staged` + `> feige-campus@1.0.0 check:bugs`。
  最后两个提交的输出被我自己的 `tail` 截过，所以另取一条更硬的判据代替"我记得看到过"：
  在干净树上直接 `sh .husky/_/pre-commit` → **exit 0** 并照常打出 `check:bugs` 的
  0 errors / 152 hints —— 也就是"钩子确实挂在这棵树上"这件事现在是被执行证明的，不是被回忆证明的。
  上卡那 9 个提交没留钩子输出，所以**不反过来声称"其实一直在跑"**；本条剩下的事实是
  "泳道树有没有钩子取决于建树的人有没有补运行时目录，而这件事没有任何断言"。
- **更正 2（"0600"）**：宿主上这句不成立（4 处已改）—— 这台 Windows 上 `chmod 600` 根本不生效，
  改完 `stat -c %a` 仍 644、node `fs.statSync` 报 666，同目录 `~/Desktop` 都是 755。
  凭据的真实保护是"私有 Temp 目录 + 未入库 + 门禁扫过"，不是模式位。**容器内**的 0600 仍成立
  （`rabbitmq-zero-users.txt` 那条是渲染脚本以 root 写 0600 真把 uid=100 的 broker 挡在外面），
  所以留的是"先分清宿主还是容器内"的判别句，不是一律删词。
- **更正 3（env 保留的理由）**：原文写"停住的容器要用它才能原样起来"—— 这句是错的，实测过：
  只 `docker start feige-v2-redis`（不带任何 `--env-file`）+ 容器内已有的 `REDIS_PASSWORD_CLI`
  → `redis-cli` 返回 **PONG**（跑完又 stop 回去了）。口令是建容器时写进容器配置的，start 不读 env。
  真正该写的理由是：下一次 `docker compose up` 会**重建**容器并重读 `--env-file`，而卷里已建的
  `feige_v2_app` 等账号口令不会跟着变 —— env 与卷对不上时，栈会以"容器起得来、应用连不上"留着。
  （另记一个踩坑事实：redis 容器里的变量名是 `REDIS_PASSWORD_CLI`，不是 `REDIS_PASSWORD`；
  我第一次探测就是拿 `REDIS_PASSWORD` 去读，读出空值、`redis-cli` 回 NOAUTH，差点误报成"口令丢了"。）
- **更正 4（X-18 整体作废，本轮最该记的一条）**：上一卡我登记了"本机已经没有 node 22 可跑
  （`which -a node` 只有 v26.4.0）⇒ §20/§21 那句'在 CI 钉的运行时上跑过'对收尾轮不成立"，
  还顺手建议 L1"给泳道固定一份 node 22"。**这句是错的**，而且错在判据上：`which -a node` 只证明
  "不在 PATH 上"，不证明"不存在"。收尾轮清 Temp 时反查了一下，便携版一直在
  `C:/Users/Admin/node22/node-v22.18.0-win-x64/`（`…/node.exe -v` → **v22.18.0**），
  而**本仓上一轮留下的证据 `eol-anchor-and-node22.txt:68` 就用过它** —— 等于我自己写下的东西
  推翻我自己写下的结论。真实状况只是"这一次忘了加前缀"，而那正是环境备忘里写明"别再踩第三次"
  的同一条（第一次栽在拼错前缀，第二次栽在逐条发命令没人断言）。
  ⇒ 三条动作：**(1)** 7 条门禁全部加前缀在 **v22.18.0** 下逐条重跑，每一格 exit code 与 v26 相同
  （读数进 `final-verification.txt` §5 末），所以"在 CI 钉的运行时上跑过"这句**恢复成立**，
  §22 里那句"收回去"已就地更正；**(2)** X-18 从"请 L1 处置"改成"L8 自查、无需任何动作"，
  连带撤回"给泳道固定一份 node 22"的建议（机器上本来就有）；**(3)** 把纪律从"记得加前缀"
  改成动作：**验证序列的第一条命令就是 `node -v` 并把输出带进当轮**，
  以及"否定性结论不许只用一次 `which`/`grep` 的空输出来支撑"——与 X-12 那条
  "门禁声明了作业不提供的依赖"是同一形状，只是这次我判断的对象是环境而不是代码。
- **更正 5（X-17 落地时才发现：我给的做法根本不work）**：本轮把 X-17 那条"逐泳道动作"在
  `fg-L8` 树执行掉。先按上卡写的做 `git checkout -- <13 个路径>` —— **命令 exit=0、`git status`
  也干净，但 13 个文件的 `\r` 数量一个都没少**（42/66/45/24/35/135/290/210/102/32/192/245/38
  原样）。原因：文件在 git 眼里是 clean 的，checkout 判定"无需重写"就把它原样留着；
  换 `git checkout-index -f` 同样不改。真正可行的形式是 **`rm <f> && git checkout -- <f>`**
  （必须先让它"缺失"，重建才会走 `.gitattributes` 的 eol 转换）。刷完 13/13，
  全树复扫（`git ls-files` 里所有 `*.sh`/`*.bash`/`Dockerfile*`）残留 **0**。
  验收没有只看退出码：`audit-doc-encoding.cjs` 13/13 OK（证明行尾）+
  `git status --porcelain` 仍为空（**这条才证明内容零变化**——工作副本与已提交 blob 只差行尾）
  + 抽样 `diff <(tr -d '\r' < 改前留档) <(tr -d '\r' < 现文件)` 零输出、行数 245→245。
  shebang 现在是 `#!/usr/bin/env bash$`（结尾纯 LF），`/bin/bash^M: bad interpreter` 这一族
  在我自己树上关掉。**教训记两条**：(a) "文档里写的修复步骤"和 X-19 那条"手工 cp my.cnf"一样，
  没被执行过就是主张 —— 这次是我自己写的做法，被自己执行推翻；(b) 判"刷新成功"不能拿
  命令 exit 码，`git checkout` 在 clean 文件上的"成功"就是"什么都没做"。
  其余泳道的同一条动作与 `lane-worktree.mjs` 启动检查建议，已按正确做法改写进 X-17。
- **容器处置与它的前置判据**：只 `docker stop` 我那三个（mysql / redis / rabbitmq），
  **没 down、没删卷** —— `feige-v2_v2_rabbitmq_data` 建于 09-19 早于本会话，卷属于 project
  `feige-v2` 的共用面，不是 L8 一家产物，所以不碰。stop 前先取了三条"停它不影响别人"的读数：
  应用侧会话数 **0**（processlist 只剩 event_scheduler 守护线程）、13306/16379/15672 无
  ESTABLISHED、8192 上的真进程当时已退出。stop 后复核别人的容器仍是 10 个在跑，零误伤。
- **新发现 X-19（清 Temp 时顺带撞到的 V1 侧观测面）**：`feige-mysql-exporter` 因
  `mysqld-exporter.my.cnf` 缺失（该文件被 gitignore，只有 example 在位）而 `restart: always`
  崩溃循环 **547 次**，Prometheus 里 target health=down、`mysql_up` 是**空 vector**；
  而两个已加载的规则文件里覆盖存活性的 `up{...}` 只有钉在应用 job 上的那一条，
  `absent(` 0 处 ⇒ **exporter 自己死了没人告**，于是 `MySQLDown` 等 4 条恰好在数据库出事时没输入。
  全文与范围划分见 `docs/evidence/VC-175/monitoring-exporter-blind.txt`（关键的一条是：这台机器上
  V1 主栈根本没跑，所以本条主张的是机制与"仓库对 my.cnf 缺失无判据"，**不是**"生产是瞎的"）。
  处置建议两条都写在 X-19，归属监控域/L6，`docker/monitoring/**` 不在 L8 可写清单，我没动。
- **本轮复跑**：被改的 md/txt 全部编码合格、表块列数自洽 —— 而且这两条判据本轮**进了仓库**，
  不再是"跑完就删的一次性脚本"（这正是本轮主题本身，拿它要求我自己）：
  `node docs/evidence/VC-175/audit-table-cells.mjs --selftest`（3 类样本：干净表 / 多一列 /
  转义竖线不误报 —— 第三条是防"判据过窄变恒绿"的反向对照，全过）、
  `node docs/evidence/VC-175/audit-doc-encoding.cjs --selftest`（5 类：非法 UTF-8 字节 / BOM /
  CRLF / 缺末换行 / 干净对照，全过）。两个工具的临时样本都写到系统 Temp，不落仓库树。
  `scripts/v2/**` 那 6 条门禁逐条记 exit code（"6 条"与 `check-gate-runtime --selftest` 自报的
  "施加判据的门禁 6 个"同口径；该目录第 7 个文件 `v1-blast-radius.mjs` 是计数工具，不算门禁）——
  **4 条 exit 0**
  （`check-metrics-contract` / `check-contract-sync` / `check-schema-catalog` / `assert-v2-only`），
  `check-gate-runtime` exit 1 且**恰好 6 项**、与 X-15 登记的条数逐条相符（不是新增红），
  它的 `--selftest` 仍然通过；`verify-import-parity` 裸调用按设计回 usage（exit 2，
  要 `<manifest.json>` 或 `--selftest`），而"没有任何作业调用它"本来就是 X-15 的第③条。
  ⇒ 更正 4 之后这一格补了双运行时：同一套 **7 条裸跑 + 7 条 `--selftest`** 在
  **v26.4.0 与 v22.18.0 各跑一遍**，逐格 exit code 相同（v22 下也是 4 绿 + `check-gate-runtime`
  同样 6 项 + `verify-import-parity` 裸跑同样 usage 2）。
- **本轮仍未**（别从上面推）：没有真起重建一遍 docker-v2 栈（§25 那条三步做法只把命令形状用
  临时 probe env 跑过 `docker compose config -q` → exit 0，"照这三步起得来"是推的不是实测的）；
  X-19 只在采集器与 Prometheus API 上取证，没有在生产侧验证；`feige-v2` 那三个容器停在原地，
  下一个人接手时的状态就是本节第一段写的那个状态。

## 26. 2026-09-21 L8 第十轮（X-15② 收口）：三条门禁的 `--selftest` 从"空旗标"变成真自证，过程中抓出门禁自己的一处误报

X-15 的 ② 是 L8 自己欠的：`assert-v2-only` / `check-schema-catalog` / `check-contract-sync`
三条门禁**根本不解析 `--selftest`** —— 带不带这个旗标，输出逐字节相同、都 exit 0。
"这个门禁有自证"于是是一句没有判据的话（台账 §20 就被这个形状骗过一次）。本轮把三条都补成真的。

| 门禁 | 判据构成 | 断言数 | 变异自证 |
|---|---|---|---|
| `assert-v2-only` | 9 条规则各一个坏样本 + 干净对照 + "每条规则都必须有坏样本"的覆盖对账 + 豁免按文件生效 | 22 | 把 V1_ROUTE / LEGACY_QUEUE 的正则换成永不自匹配 → 分别 exit=1 并点名该规则 |
| `check-schema-catalog` | 真实迁移集复制到 Temp 做对照（必须 0 违规）+ 14 类定向破坏端到端必报红并点名 | 15 | 把 TENANT_COLUMN / PII_UNDECLARED / FLYWAY_SEQUENCE 三条判据各自改成 `if (false) fail(...)`（**全量替换**，TENANT_COLUMN 有两个调用点）→ 三种腐烂各自让 selftest 报 1 项红并 exit=1 |
| `check-contract-sync` | 三方一致对照 + 9 类破坏 + 12 个解析器钉子 | 23 | 去掉 SPRING_MAPPING 的 Delete / 改坏 normalizePath / stripComments 原样返回 → 分别报 1 / 4 / 2 项红 |

合计 **60 项断言**，三条 `--selftest` 全绿；`check-gate-runtime` 里"没有真的 `--selftest`"
这一类**从 3 条降到 0 条**（总条数仍 6，剩下的是"有 selftest 而 CI 没跑它"与"作业不装依赖"，
都要动 `.github/workflows/**` —— 不在 L8 可写清单，属 X-15①/X-12）。

- **顺带抓出门禁自己的一个真误报（这是本轮最值钱的产出）**：`LEGACY_BUILD_TASK` 的正则写的是
  `cd\s+server\b`，而 `\b` 在 `server` 后面遇到 `-` 也算边界 ⇒ **`cd server-v2`
  （V2 自己的构建目录）会被判成"CI 仍指向旧后端任务"**。同类问题在 `module>feige-web\b`。
  改成 `(?![\w-])`，两个方向各留用例（`cd server` 响 / `cd server-v2` 不响）。
  今天没炸只是因为仓里暂时没人写 `cd server-v2` —— 一旦有人写，V2-only 门禁就红在合法代码上，
  而这种红最容易被人直接改成豁免。**是干净对照把它逼出来的**：我先写的正例失败了，
  才去读正则发现判据本身错了。
- **两处实现选择上的取舍，记下来免得下一个人以为可以照抄**：
  **(a)** 没有给任何门禁加"环境变量旁路"。`check-contract-sync` 的 `loadContract` 有
  "解析到 <100 个操作就抛错"的下限，把它做成可调等于给门禁装后门；改成给
  `collectClientSide(roots)` / `collectBackendSide(backendRoot)` 加**参数默认值**，
  生产路径仍读模块常量。`check-schema-catalog` 反过来确实用了 `V2_MIGRATION_DIR` 注入，
  因为它要的是"真实迁移集"整体，只能整目录换 —— 这条写在文件注释里，不设该变量时行为不变。
  **(b)** 断言条数**由计数器给出，不写死在结论文案里**（写死的数字每加一个用例就变谎话）。
  ⚠️ **这一条在上表写下的那一刻对 `assert-v2-only` 并不成立**：它的 `say()` 只数 `fail`，
  结论行是 `[assert-v2-only] --selftest 通过`——**没有任何条数**，表里那个 22 是我手工数出来的。
  本轮收尾把它改成 `total` 计数并在结论行打印（`通过：22 项断言（坏样本 10 + 干净对照 10 + 覆盖面对账 1 + 豁免生效面 1）`，
  数字全部由 `say()`/数组长度现算）。**元变异**：把规则 `DUAL_MODE` 改名成永不匹配串 ⇒
  `--selftest` 报 `失败 2/22 项`、点名 `缺：DUAL_MODE_MUTATED_NEVER_MATCHES` 与
  `坏样本被抓到 DUAL_MODE`、exit=1（还原后 `grep -c MUTATED` = 0、bare 与 `--selftest` 均 exit 0）。
  留下的教训与本节末段同一形状：**"我没有写死数字"不等于"这个数字可被机器核对"** ——
  凡结论行不给分母，文档里那个分母就还是人手抄的。
- **我自己在这轮里被自己的判据纠正三次**，都留下痕迹：夹具最初写成单行 `CREATE TABLE`，
  被 `parseCreateTables` 要求的 `\n)\s*ENGINE` 形状挡在门外 ⇒ 14 类破坏里 9 类
  "确实报红了，但点的不是预期的名"；`joinPaths` 我以为绝对值会覆盖前缀（实际是 Spring 的
  拼接语义，实现没错、我的期望错）；`extractClientCalls` 我直接单测时忘了生产路径是先
  `stripComments` 再调它，那样测不到真链路。**结论同一条**：断言必须是"点名该规则"，
  只判"变红"的话夹具没进判据也能绿。这条不是修辞 —— 把 `TENANT_COLUMN` 判据改成 `if (false)` 之后，
  整个 selftest **仍然是红的**（夹具同时触发别的规则，退出码照样非 0），
  只有"点名该规则"这一半断言把它抓出来（`exit=1 点名=false`）。若当时写的是"必须变红"，
  这条判据坏了都不会有人知道。
- **回归验收（都实跑）**：三个门禁的 **bare 输出与各自 HEAD 版本逐字节相同**
  （用 `git show HEAD:… > scripts/v2/head-*.tmp.mjs` 对跑后删除）⇒ 参数化/抽函数没有改变判据；
  三个 `.mjs` 的索引 blob 均无 `\r`；自证夹具全部落系统 Temp 且跑完删除（复扫 0 残留）；
  变异 harness 用后即删，没往仓库树里留文件。
- **本轮仍未**：三条新 selftest 都还没有任何 CI 作业调用它们（①③，卡在 workflows 不可写）；
  `check-contract-sync` 的 selftest 只覆盖到 A/B 两侧的收集器与解析器，
  `main()` 里那四条棘轮（`CONTRACT_UNCONSUMED` / `STALE_ALLOWLIST` /
  `BACKEND_COVERAGE_REGRESSION` / `RESPONSE_DRIFT_REGRESSION`）与 D/E 请求响应体对账
  **没有坏样本**，原因写在文件注释里（要测得先把 100 操作下限做成可调）；
  `check-schema-catalog` 的 23 条规则里覆盖 14 条，未覆盖的 9 条逐名写在文件头。

## 27. 2026-09-21 L8 第十一轮（收尾复跑）：把"我写的做法"和"我抄的数字"各复跑一遍，抓出三处自我推翻 + 一处容器状态失真

这一子轮没有新实现，做的是同一件事的另一半：**把我前几轮写进文档的东西当别人的交付来复核**。
三处被自己的复跑推翻（各自的更正提交在下方第 2~4 条），外加一处"交接状态已经不属于我"的实测。

1. **全量复跑矩阵（Node v22.18.0，`C:\Users\Admin\node22\node-v22.18.0-win-x64\node.exe`，
   树 = `e9a04487`，序列首尾各测一次 `git status --porcelain` 行数都是 **0**）**。
   判绿读产物里的 `EXIT=` 标记，不信包装命令退出码；矩阵本身是 `l8-sweep.mjs` 的一次性产物（临时件，已删）。

   | 入口 | 裸跑 | `--selftest`（末行原文） |
   |---|---|---|
   | `assert-v2-only.mjs` | 0 | 0 —— `通过：22 项断言（坏样本 10 + 干净对照 10 + 规则覆盖面对账 1 + 豁免生效面 1）` |
   | `check-schema-catalog.mjs` | 0 | 0 —— `通过：15 类破坏全部按期望检出（对照 1 类 + 定向破坏 14 类）` |
   | `check-contract-sync.mjs` | 0 | 0 —— `通过：23 项断言（三方一致对照 + 9 类破坏必报红 + 解析器钉子）` |
   | `check-metrics-contract.mjs` | 0 | 0 —— `自检 30 项全部通过` |
   | `check-gate-runtime.mjs` | **1（6 项点名，按设计）** | 0 —— `真仓解析 5 个作业 / 施加判据的门禁 6 个 / CI 调用 6 次` |
   | `v1-blast-radius.mjs` | 0 | 0 —— `5 类计数与分母均可失败，2 条反向用例已验扫描面绑定` |
   | `verify-import-parity.mjs` | **2（要 manifest）** | 0 —— `16 条坏样本全部判红、2 条干净样本全绿（7 类判定各有可失败的用例）` |
   | `audit-table-cells.mjs` / `audit-doc-encoding.cjs`（本轮新增的两条文档判据） | — | 均 0：`对"多一列"敏感、对转义竖线不误报` / `五类坏样本（非法字节/BOM/CRLF/缺末换行/干净对照）全部按期望判定` |
   | `assert-v2-only.mjs --strict` | **1**：`全仓仍有 V1 可运行实现，Task 16 完成前该模式预期为红` | — |

   三条新 selftest 合计 **22 + 15 + 23 = 60 项断言**，且**每一个数字都由脚本自己的计数器打印**（见第 4 条）。

2. **`a94e1515`：X-15 的 ③ 归属原先写"归该脚本作者的泳道"—— 这是一句没有指派给任何人的归属。**
   现查 `git log --diff-filter=A -- scripts/v2/verify-import-parity.mjs` → `db93eb45 [VC-170~174]`（VC-172），
   即我自己引入的。同时修掉两处我自己的文字缺陷：归属栏引用了一个事实格里不存在的序号"④"，
   以及把提交标签 `[VC-170~174]` 记成了 `[VC-170~179]`。⇒ 教训已进用户级记忆：**"归 X"落笔前先跑查属命令**。

3. **`499e31d6`：同一条错指令在两份文件里各活了一份，我只改了其中一份。**
   X-17 已更正过（`rm <f> && git checkout -- <f>` 才是可用形式），但**给出那条错做法的原文出处**
   是 `final-verification.txt` §6，它一直没人动 —— 下一个人照证据文件执行，拿到的就是
   "exit 0、`git status` 干净、`\r` 数量分毫未动"的空操作。⇒ 更正"建议"时必须顺着引用
   找到**第一次写下它的那一行**一起改，否则台账干净、证据仍在教人做错。

4. **`e9a04487`：§26 里"条数由计数器给出、不写死在文案里"这句话，当时对 `assert-v2-only` 并不成立。**
   它的 `say()` 只数 `fail`，结论行没有任何条数 —— 表里那个 **22 是我手工数的**。现改成 `total` 现算，
   并做**元变异**（改判据而非改夹具）：把规则 `DUAL_MODE` 换成永不匹配串 ⇒ `--selftest` 报
   `失败 2/22 项`、两行 FAIL 点名、exit=1；还原后 `grep -c MUTATED` = 0、bare 与 selftest 均 0。
   ⇒ **"我没写死数字" ≠ "这个数字能被机器核对"**：结论行不给分母，文档里的分母就还是手抄的。

5. **`git checkout --` 有两个相反的结果，X-17 只写了一个** ⇒ 新登记 **X-20**（含全树 eol 普查）。
   本轮实测：干净文件上是 no-op（X-17 的成因）；**脏**文件上它会把**整个文件**按 `autocrlf=true`
   重新落成 CRLF（`audit-table-cells.mjs`：改前 `CR=0` → 弄脏 → `git checkout --` → `CR=80`，
   而 `git cat-file blob HEAD:<f> | cmp -` 与还原后的文件逐字节相同）。`git ls-files --eol` 普查：
   **5653 个 `i/lf w/crlf` / 92 个 `w/lf` / 9 个 `w/mixed`**（mixed 含一个生产 Java 文件），
   `scripts/v2/*.mjs` 7 个里 5 个工作副本是 CRLF —— 7 条门禁在 CRLF 副本上仍按上表跑，
   因为 node/javac 都吃 CRLF；坏在"跨行锚点"和"按字节比对"那一族（§26 与本仓前三次同形）。
   实验做完把该工具文件恢复成 LF、又按 `rm + checkout` 落回 CRLF，`git status` 全程为空。

6. **Temp 一次性件清理**：删 18 个（变异 harness 4 个、夹具改写脚本 1 个、门禁对照捕获 11 个、
   临时 pem/清单 2 个）。**删前逐个 `git grep` 查引用，只删引用数为 0 的**；
   保留 3 个文档点名过的（`fg-v2-b3.env` / `fg-v2-b3-secrets.sh` / `fg-v2-b3-override.yml`，
   全在仓库树之外，口令是一次性值不入仓）。

7. **容器状态：我上轮"把三台停在 exited 交出去"这句话现在已经不成立了。**
   本轮收尾实测 `feige-v2-mysql` / `-redis` / `-rabbitmq` 全部 **Up 31 分钟 (healthy)**，
   `feige-v2-dev-mysql` / `-dev-redis` Up 11 小时，且此刻另有 `testcontainers-ryuk-*` 与三个
   刚起 10~20 秒的一次性容器 ⇒ **别的泳道正在用这套共享 project 名的栈**。
   所以我这次**一台都没停、卷没碰、没有 `down`**（`docs/evidence/VC-175/mysql-init-silent-loss.txt:32`
   那条"该 project 的卷是全仓共用的，删之前确认没人在用"再次生效）。
   含义：交接状态要现读，不要引用我上轮写的 `exited`；上一轮"只停自己起的、停前先看有没有人连着"
   那个动作本身仍然成立，但它的**结论不跨轮次存活**。

8. **本轮仍未**（别从上面任何一段推）：Java 侧这一子轮**没有重跑** —— 全仓 reactor / 真容器 IT 的
   最近一次读数仍是 §22 那批（`docs/evidence/VC-175/final-verification.txt` §2b 与 §7，
   `Tests run: 63, Failures: 0, Errors: 0, Skipped: 1`）；
   三条新 `--selftest` 依旧没有任何 CI 作业调用（X-15①，卡在 `.github/workflows/**` 不可写 + X-12）；
   `check-contract-sync` 的四条棘轮与 D/E 对账仍无坏样本（理由写在文件注释）；
   `check-schema-catalog` 23 条规则里 9 条无坏样本（逐名写在文件头）；
   docker-v2 栈仍**没有真起重建过**（§25 那条三步做法只跑过 `docker compose config -q`）。

## 28. 2026-09-21 L8 第十二轮（把 §27 那批东西当别人的交付再审一遍）：在 X-21 的逐行对照里抓出自己交付面的两个静默失效

§27 的复跑只覆盖到"门禁面"。这一轮把同一把尺子对准**自己写的备份脚本**：为了把 X-21
那条"合并时逐条取哪侧"写准，我把 `HEAD` 与 `codex/v2-foundation` 两侧的
`scripts/v2/backup-v2.sh` 逐行比了一遍 —— 于是看到对面那份把 binlog 查询包成函数并用
`END{exit !found}` 判"有没有真的拿到行"，而我那份没有。顺着查下去，**我那份的缺陷比
X-21 原先记的那一条更严重**，本笔把它修掉并立了一把能失败的尺子（`bc756f2a`）。

- **缺陷 A（判据挂在退出码上）**：`mysql … | awk '{print "binlog_file="$1, …}'` 在
  "查询成功但返回 0 行"时 awk **照常 exit 0** ⇒ 整条 `||` 兜底不触发 ⇒ 位点文件存在但
  **一行都没有**，脚本 exit 0、`manifest.json` 里 `binlog_position_file` 照样写着文件名。
  只有在真做恢复那天才会看见它是空的 —— 与 §23 的"initdb.d 静默不执行"、§26 的
  "`cd server-v2` 被判成 V1"完全同族：**报告式成功，输入却是空的**。
- **缺陷 B（空结果把回退链打断）**：GTID 为空时把 `gtid=`（空值）原样落下；而第一条
  查询返回空集就让链停在第一个 `awk`，**第二条本来能拿到位置的 `SHOW MASTER STATUS`
  根本不再尝试**。对面那位的注释证实这在真库上发生过（"实测在 8.0 不认新语法时位点行
  会被静默省略"）—— 这一条我**没有**真库观测，只有桩复现，口径按 §27 第 8 条写清。
  （**§29 更新**：缺陷 A/B 已在真容器 + 真 mysql 客户端上各复现一次。但对面那句"8.0 不认新语法"
  我**没有**背书：§29 实测到的是相反的一侧 —— 8.4.11 不认**旧**写法（`SHOW MASTER STATUS` 1064）。
  本机没有 8.0 实例，"8.0 不认新的"仍只有对面那一份观测。）
- **判据**：`docs/evidence/VC-175/verify-backup-position.mjs`，两种模式。
  `--check` 从工作副本**按锚点逐字节抽出**那段执行（不复制实现）：3 条用例 × `sh` 与
  `dash` = **6 次全绿**；`--selftest` 从钉住的坏样本 `f6ed76e9` 抽同一段，断言"空结果集"
  与"回退"两条**必须判红**（实测 ①③ 红、② 绿）⇒ 证明用例有鉴别力，不是在描述现实现。
  `sh -n` 与 `dash -n` 对整脚本均 0。**为什么两个解释器**：这一句当时的理由是**猜的**，
  §29 已现读推翻 —— 我写过"线上 `/bin/sh` 是 dash（`mysql:8.4` 是 Debian）"，实测该镜像是
  **Oracle Linux 9.8、`/bin/sh -> bash 5.1.8`、里面根本没有 dash**。所以 dash 那一半的真实身份
  只是"把脚本约束在 POSIX 内"的可移植性护栏（开发机 git-bash 的 `sh` 是 bash 5.3），
  **不代表线上形状**；线上那一半分当时是空的，由 §29 的容器内实跑补上。
- **写这把尺子时我自己错过两次，都留下了**（细节见 `docs/evidence/VC-175/backup-position-silent-loss.txt` §4）：
  ① 第一版把 mysql 桩写成**临时可执行文件** —— 这台机器上 `chmod +x` 不落盘，于是每次调用
  都是 127"命令找不到"，被读成"查询失败"，**三条用例在没修的版本上也会全绿**。改成 shell
  函数桩之后才有红可出。这比"探针误报"更危险：它误报的是绿。
  ② 期望里把 awk 的输出写成 `\t` 分隔 —— `print a, b` 用的是 **OFS（空格）**，
  于是"完全正常"那条用例被我判红。改判据的一侧（用例），不动被测代码。
- **契约面核对过才动**：`git grep` 确认 `binlog_file` / `gtid=` 这两个键除本脚本外**没有消费者**
  （`restore-drill.ps1` 只把 `manifest.binlog_position_file` 当文件名用），所以新增
  `gtid=none` 与沿用 `binlog_file=unavailable` 不改变对外语义。**但对面那版用的是
  `pre_dump_binlog_file=`** —— 两套词表，今天都无人读，明天接 PITR 自动化就会各读一半，
  已作为 ④ 写进 X-21 要求合并时一次定死。
- **X-21 从三条判定改写成五条**（① 两侧都已修／② 取我这侧／③ GTID 取我这侧／
  ④ 键名词表需拍／⑤ 三处纯口径），并把"别用取一侧解决这个文件"的理由写实：
  合并后若把键名换成 `pre_dump_*`，`verify-backup-position.mjs` 的用例期望要**同步改**，
  否则它会在合并产物上假红 —— 这点写进了 X-21 的动作栏。
- **本轮仍未**：没有对**真 MySQL** 跑过 `backup-v2.sh`（桩只证明"给定结果形状时落下什么"，
  不证明真库会给那种形状；可执行取证命令与期望归因写在证据 §5）；新判据**没有任何 CI 作业
  调用**（还是 X-15①/X-12 那件事）；`restore-drill.ps1` 那侧的差异我没逐行比（只比了
  `backup-v2.sh`），合并时仍需对一遍。
  （**§29 更新**：中间那半已闭 —— 位点段在真容器里跑过三种形状；证据 §6 里那条期望
  `binlog_file=mysql-bin.NNNNNN` 被 §29 的真库读数判为**错的期望**，已改。**§29 二次更正**：
  §28 这句"没有对真 MySQL 跑过 `backup-v2.sh`"本身也是错的 —— 同目录
  `backup-restore-drill.txt` 记着当天 10:47 / 10:55 用 `compose run --rm` 真跑过整脚本两轮
  （111/111 对账通过、exit 3）。**写这条时我没去查自己早上留下的证据**，把"本轮没跑"写成了
  "从没跑过"；真正欠的是**修后重跑一次并 cat 位点文件** —— 那笔在 §29 末尾**已经还掉了**。）

## 29. 2026-09-21 L8 第十三轮（去还"没跑真库"那句债，结果发现自己三处把没核实的东西写成了事实 —— 其中一处是"从没跑过"这句本身）

§28 收尾时自己留了一条"没有对真 MySQL 跑过"。这一轮去还，结果那**一条**变成了五处改动：
三处是"发现自己把没核实的东西写成了事实"（下面第二条），第四处才是真还上的那笔债，
第五处是补一个**真 8.0 样本** —— 而它反过来又改掉了我自己写在 X-21 里的两条判定。

- **还债的方式**：把 `backup-v2.sh` 的位点段（还是锚点逐字节抽出）放进**在跑的** staging
  容器 `feige-v2-mysql` 执行，用真 `mysql` 客户端 + 真服务端产生结果形状，而不是我的桩。
  三种形状 × 修前(`f6ed76e9`)/修后(WORK) 各一遍，**六段 `SCRIPT_EXIT` 全是 0**：
  · **R0 现状**（8.4.11 / `log_bin=1` / `gtid_mode=ON`）⇒ 两版**一字不差**：
    `gtid=d8c0302b-…:1-2486` + `binlog_file=binlog.000008 binlog_pos=198`。
    ⇒ **这份真库触发不了那两个缺陷**：§1 的缺陷在 staging 上是潜在的，不是"此刻在丢数据"——
    这句不写清就是把机制说成事实（§27 第 8 条同族）。
  · **R1 "这台服务端不认这条写法"**（换成必然 1064 的语句，第二写法保持原样）⇒
    修前**没有 binlog 行、连 `unavailable` 标记都没有**（回退查询根本没被尝试）；
    修后 `binlog_file=unavailable` + 一行 WARN。**缺陷 B 真环境成立。**
  · **R2 "查询成功但 0 行"**（GTID 查询加 `WHERE 1=0`，真客户端 exit 0）⇒
    修前**没有任何 gtid 行**；修后 `gtid=none` + WARN。**缺陷 A 真环境成立**，
    而且这一条不需要假设客户端行为——R1 是"语法不受支持"的替身，R2 是原形状本身。
  范围纪律：那三次抽段只跑 SELECT/SHOW，产物只落容器 `/tmp`；**没有**起 `backup` 那个**常驻循环**
  容器（一起来就按 `backup-loop.sh:9` 周期跑整脚本、往**八泳道共用**的 `v2_backup` 卷落真产物并轮转
  共享实例的 binlog）；本轮末尾的一次性 `compose run` 另见下面"那笔债真还掉了"那条。
  ⚠️ 这里顺带撞出一个比"没跑真库"更难看的错：§28 那句"没有对真 MySQL 跑过 `backup-v2.sh`"
  **本身就不成立** —— 同目录 `backup-restore-drill.txt` 记着当天 10:47 / 10:55 我已经用
  `compose run --rm` 真跑过整脚本两轮（111/111 张表对账通过、exit 3）。我把"本轮没跑"写成了
  "从没跑过"，而且**没去查自己早上留的证据**就下了否定结论 —— 与 §27 第 7 条同一形状，
  只是这次是反向的（低估而不是高估）。欠的那笔到本节末尾真还掉了（见下面"末尾把 §28 那笔债真还掉了"）。
  两次独立重跑逐字节一致。
- **发现自己写下的三处"没核实就当事实"**（同一形状：按常识类推，而不是现读／现查）：
  ① **"mysql:8.4 = Debian ⇒ 线上 `/bin/sh` 是 dash"**（§28 判据栏、证据 §2、判据头注释共 3 处）。
    现读镜像：`Oracle Linux Server 9.8`、`/bin/sh -> /usr/bin/bash` **5.1.8**、镜像里**没有 dash**、
    `GNU Awk 5.1.0`。⇒ "跑两种方言"在这个案子里从来没有对应线上形状。处理不是删掉 dash 那一半
    （它是真 dash，作为 POSIX 护栏仍然有用），而是**让判据先探身份再当分母**：
    `解释器身份 [sh] = sh|5.3.15(1)-release ⇒ bash` / `[dash] = dash|nobash ⇒ 非 bash`，
    末行把身份带出来（`4 条用例 × 2 个解释器（sh=bash + dash=非bash）= 8 次`），
    这样"标签骗人"下一次会自己露头。线上形状那一半改由本轮容器实跑承担。
  ② **判据期望 `binlog_file=mysql-bin\.\d+`**：`mysql-bin` 是我照自己熟悉的名字填的，
    真库基名是 `binlog`（`log_bin_basename` 默认值）⇒ 这条判据会在真服务端**假红**。
    放宽成"非空 + 位置是数字"，并把真库那一行钉成第 4 条用例；变异检验：把正则收回
    `mysql-bin\.` 后 `--check` **只有**那条判红、其余 3 条全绿（1/4 红、EXIT=1）⇒
    这条用例是承重件，不是"正常"用例的重复。
  ③ **"没有对真 MySQL 跑过 `backup-v2.sh`"这句否定式断言**（§28 判据栏 + 证据旧 §5）：
    同目录 `backup-restore-drill.txt` 就记着当天两轮真跑。**规则**：写"没做过 X"之前先
    `grep -rn` 自己的 `docs/evidence/`——我这一轮的"未跑"清单里有一条其实早就划掉了。
    反向过度声明同样是错报：它害我多花一次取证去还一笔不存在的债，而且把真正的债
    （**修后**重跑 + 读位点内容）写成了"从没跑过"这种没法验证的形状。
- **顺手改的被测脚本两处**（`bc756f2a` 之后）：注释"MySQL 8.4 起 A 取代 B"→"哪条能用是服务端
  版本的函数"，因为实测 8.4.11 上 `SHOW MASTER STATUS` 直接 1064 —— 于是"新语法失败 + 旧语法
  成功"这个回退假设**在 8.4 上不成立**，8.4 的正确答案就是 `unavailable`；WARN 文案补上第三种
  因由（原来只列"binlog 未开 / 缺 REPLICATION CLIENT"，会把运维往错方向支使）。
  `sh -n`、`dash -n`、以及在容器里 `bash -n`（5.1.8，即线上那个解释器）三处语法检查均 0。
- **判据与证据现状**：`--check` = **4 条用例 × 2 解释器 = 8 次全绿**；`--selftest` = 坏样本
  `f6ed76e9` 上 ①③ 判红、2/4 绿。全部转录与仍未见 `docs/evidence/VC-175/backup-position-silent-loss.txt` §5/§6。
- **末尾把 §28 那笔债真还掉了**：用一次性容器（`compose run --rm --no-deps`）跑了**修后**的整脚本，
  并且把 `BACKUP_ROOT` 重定向到容器 `/tmp` ⇒ **不往八泳道共用的 `v2_backup` 卷落产物**
  （只读复核：卷里最新仍是早上那轮的 `manifest-20260921T025534Z.json`，共 10 个文件）。读数：
  `111/111 张表对账通过 / 未压缩 173662 B → gzip 32345 B / sha256 自复核 OK / SCRIPT_RC=3`
  （未配对象存储的 fail-closed），位点文件内容 `gtid=d8c0302b-…:1-2486` +
  `binlog_file=binlog.000008 binlog_pos=198`，**用的就是 compose 里的服务账号 `feige_v2_backup`**
  ⇒ 仍未里的"只证到 root"一并闭掉。`binlog_pos=198` 与 §29 前面 R0 同值这点我怀疑过，查清了不是
  缺陷：`SHOW BINARY LOGS` 里 000008 收尾 242 B = 198 + 44 B 的 rotate event，早上两份真产物
  给出同一算式（记 000004/198 而文件 242、记 000005/1631 而文件 1675，差值都是 44）
  ⇒ 198 是"刚轮转出的文件的初始大小"。
  ⚠️ 为了核这个数，我用 root 在**共享实例**上手动执行过一条 `FLUSH BINARY LOGS`（新增 000010）——
  这超出我本轮"只 SELECT/SHOW"的声明范围，已单独记在证据 §6，不藏在叙述里。
  另一处 Windows 坑：git-bash 会把 `--entrypoint /bin/sh` 转成 Windows 路径，容器报
  `exec: "C:/Program": stat …` 起不来 ⇒ 必须 `MSYS_NO_PATHCONV=1`。
- **再补一跑：真 MySQL 8.0.21（本地私有容器，跑完即删）—— 这一跑改的是我自己写在 X-21 里的判定**：
  仍未里"真 8.0 实例没有"那条本来要靠等效复现，起一个自己的容器（`l8-vbp-80`、
  `127.0.0.1:13399`、独立数据目录、一次性口令只落 Temp 文件，**不碰** `feige-v2` 的名字/卷/端口）
  就能量真的。把同一段位点段在**三个版本**上各跑一遍（修前 / 对面 `codex/v2-foundation` 现 tip / 修后），
  三段 `SCRIPT_EXIT` 全是 0：
  · 前提读数：`8.0.21 · log_bin=1 · gtid_mode=OFF`；`SHOW BINARY LOG STATUS` ⇒ **rc=1、1064
    near 'LOG STATUS'**；`SHOW MASTER STATUS` ⇒ rc=0、`binlog.000002` / `156`；
    `SELECT @@global.gtid_executed` ⇒ rc=0 且**值是空**；容器内 `/bin/sh -> /bin/dash`
    （⇒ §2 那条更正只对 8.4 生产镜像成立，8.0 系列镜像确实是 Debian 基座 —— 别再拿这条反过来推所有 mysql 镜像）；
  · **对面注释里那句"实测在 8.0 不认新语法时位点行会被静默省略"第一次被我独立复现**；
  · **但 X-21 ①"两侧都修好了"只对 binlog 那一半成立**：GTID 那一半他们仍挂在退出码上 ⇒
    在 `gtid_mode=OFF` 的真库上落 `gtid=`（空值、无 WARN、无标记），我这侧落 `gtid=none` 加一行 WARN。
    ⇒ X-21 ③（GTID 取我这侧）从"读代码的判断"升级成"量出来的"，合并时那一半不再是口径偏好；
  · 回退链在真库里**确实救回过一次位点**（两侧现代版本都救回，只有修前的我这侧丢掉）。
  边界：只在 8.0.21 上跑位点段、没跑整脚本；"哪个小版本开始有 `SHOW BINARY LOG STATUS`"我没查官方
  变更记录，能主张的只有"8.0.21 不认、8.4.11 认"两个点；容器已删，不是留给别人复跑的实例。
  判据侧同步：用例 3（回退）的桩值改成这台的**真读数**（`binlog.000002` / `156` / 空 GTID），
  不再是我编的 `mysql-bin.000007` / `154`；`--check` 仍 4×2=8 全绿、`--selftest` 仍 ①③ 判红。
- **再补一跑：跨故障域上传那段"从未执行过的分支"，用桩 rclone 证通接线并量出一个设计缺口**
  （一次性 backup 容器里放假 `rclone`、`OBJECT_STORAGE_URI=file://…`，两次跑 `KEEP_LOCAL_WHEN_REMOTE_OK`
  true/false，转录见证据 §8）：两侧都 `SCRIPT_RC=0` + manifest `"upload_state": "ok"`，
  `KEEP=false` 那次的本地 `.sql.gz` **确实被删**，假 rclone 恰好被调 2 次（dump 与 `.sha256` 各一次）。
  顺带量到：① `backup-v2.sh:177` 那句 `[…] && rm -f` 在 `set -e` 下**不会**带走脚本
  （KEEP=true 时该列表返回 1，脚本照走到 exit 0 —— 以前我只能推理）；
  ② **上传成功后从不回读远端比对 sha256** —— 这不是"缺样本"而是代码里没有这一步 ⇒
  "跨故障域副本已就位"目前的强度只到"调用了一次 copy 且 exit 0"，补不补属对外语义，
  与 X-21 ④⑤ 一起拍；③ 上传失败会**在写 manifest 之前**中止（rc=1、留下没有 manifest 的孤儿产物）
  = 失败安全，可接受但记下来。
  另一个前提本轮也复测了：**`mysql:8.4` 镜像里没有 rclone/aws/gsutil 任一工具**（`RPO-RTO.md`
  的 RPO 行早写着，不是新发现）⇒ `OBJECT_STORAGE_TOOL=auto` 永远解析成 `none`，
  **配上 URI 也不会产生副本**。据此改了两处文案（`backup-v2.sh` 那行 WARN 现在点名"配了也永不生效"、
  `docker-v2/docker-compose.yml` 那句"跨故障域上传由脚本处理"的注释补上同一前提），
  行为一字未改（不新增退出码、不改判据 —— 换镜像是部署面拍板，不由我单方做）。
  ⚠️ 共享面记账：本轮为取证累计触发 **5 次 `FLUSH BINARY LOGS`**（整脚本 1 + 手动核数 1 + 上传分支 3），
  新增 `binlog.000009`…`000013`，每文件 198~242 字节、7 天自动回收 —— 是对共用实例的写，记在这里。
- **末尾复测合并就绪读数**（同一条只读命令 `git merge-tree --write-tree codex/v2-foundation HEAD`）：
  集成分支已从 X-16/X-21 记账时的 `63117d2e` 进到 **`c37bb208`（+18 笔）**，两条判定**这次都还成立**：
  冲突仍是 3 处、同一批文件（台账、`scripts/v2/backup-v2.sh`、`V2AiControllerTest.java`）；
  合并产物树里 16 处 `new V2GatewayProperties(` 仍是 **15 处 5 参 + 1 处 4 参**，且那 1 处
  正好落在 `V2AiControllerTest.java` 的冲突块内（⇒ X-16 的"整块取主线、只把构造器补成 5 参"不变）。
  但按 §27 第 7 条同一条纪律：**这类读数只活到下一个提交为止**，集成者动手前必须再跑一次同一命令，
  不要引用本节那两个提交号当现势。我这侧现在的规模：`8e0083d3..25321252` 共 **35 笔**。
- **本轮仍未**：① **真端点那半仍未**（上面那跑只证接线）：凭据、网络、真 `rclone`/`aws` 行为、
  以及"上传后回读比对"要不要补，都要镜像与对象存储先定；
  ② 新判据仍无 CI 作业调用（X-15①/X-12）；③ `restore-drill.ps1` 那侧仍未逐行比。

## 30. 2026-09-21 L8 第十四轮（把上一轮自己交付的 C10 当别人的交付再审：它漏了 PowerShell 那一半，顺带量出一条恒不响的告警）

- **发现方式不是 grep 函数名，是按"能力"再数一遍调用点**（用户级那条"否定性结论要按能力查"的纪律
  这回用在自己交付上）：C10 第一版的发射方只扫 `scripts/v2/**.sh`。按"谁在往 Pushgateway 推名字"
  重查 ⇒ 出口有**两种语言**，告警引用名有**两条**：`scripts/v2/restore-drill.ps1:532~533`
  （`-f` 格式化 + `Invoke-WebRequest` 到 `/metrics/job/v2_restore_drill/…`）推的
  `v2_restore_drill_last_success_timestamp_seconds` 被 `v2-alerts.yml:231` 的
  `V2RestoreDrillOverdue` 引用，而第一版判据对它完全不可见。
  ⇒ 当时如果照第一版收尾，门禁会红着说"没有发射方" —— 那是一句关于**我的扫描范围**的真话、
  关于本仓的假话。修法只能是扩扫描面（新增按语言声明的 `EMITTER_SHAPES`），**不是**放宽判据。
- **同轮查出的第二件事：那条告警本身是哑的**。`V2RestoreDrillOverdue` 是
  `time() - max(X) > 3888000` 形状，而 **没有** `absent(X)` 伴生（备份那一条有：
  `V2BackupAgeMetricMissing`）⇒ 序列不存在时 `max()` 无数据、整条表达式不成立 ⇒ **恒不响**，
  于是"演练从没成功跑过""演练跑通但 Pushgateway 没配"与"一切正常"三者在告警面上同形。
  这一次没有停在"我推理得出"：用 `promtool test rules`（`prom/prometheus:v2.54.0`，一次性容器）
  四条期望两个方向量过 —— 无序列 ⇒ Overdue 不响 / MetricMissing 响；有序列且停在 52 天前
  ⇒ Overdue 响 / MetricMissing 不响。逐字转录 + 复跑命令见 `docs/evidence/VC-175/promtool-staleness-pair.txt`。
  据此补 `V2RestoreDrillMetricMissing`（`absent(...)`、`for: 24h`、warning）并加判据 **C11**
  （时效类外源告警必须有**同名** absent() 伴生）。边界写进代码注释：只对**外源**那一族要求 ——
  Micrometer 的 gauge 在新进程里本就没有序列，推广过去只会制造噪声。
- **两处量具自己的错，都留进证据而不是只留那个 SUCCESS**：① `series: 'name 0+0x1d'` 报
  `bad number syntax: "1"` —— `x` 后面是**步数**不是时长；② 更阴的一个：第一版台本用
  `eval_time: 30h` + 常量 0 的序列，"Overdue 应该 fire"那格 `got:[]`，看着像产品坏了我判据错，
  实际是**这个引擎的合成时钟从 0 起算**（直接量 `time()` @30h = `108000` 才定性）⇒ 在那儿
  "值 0 的时间戳"意思是"刚刚成功过"。任何"unit test epoch 是 2000-01-01"的说法在这个版本都不成立。
- **判据侧的自证**：5 个变异（M1 退回只扫 shell / M2 引用名改回整篇 YAML 扫 / M3 C11 只判"出现过
  `absent(`" / M4 真树里把伴生改指另一条序列 / M5 真树里把发射名改一个字母）逐个翻红、
  点名对的那条、无附带红、**逐字节还原**；`git status` 跑完只剩本轮三个文件。
  ⚠️ 归因口径本轮纠正了一次：`--selftest` 首个不匹配就 throw，所以变异后的红因**必然**落在
  第一个被牵连的用例上，我第一版 harness 把"点名"写成"点到我预期那条用例"⇒ 3/4 判成不合格；
  同版里 `mustNotInclude: ['C10']` 也是错的写法（render 明细行本来就含 C10/C11 字样），只能看 `^FAIL` 行。
- **顺带收掉的三处口径/文案**：① §3.6 第一版写"这两条…由 `backup-v2.sh` 推" —— 数是三条、
  语言是两种，已按实测改写并补第三行登记；② 那句"`>900` 对齐 `BACKUP_INTERVAL_SECONDS` 默认 900s"
  漏了 `for: 5m`（读起来像到 900s 就 fire），改成带 `for` 与出处行号的如实读数（`.env.example:83`、
  `backup-loop.sh:10` 这两处确实有 900，不是我又造的一个默认值）；③ C10a 红因里"那两条告警从此恒不响"
  写死了数量，改成"引用它的告警"；自证打印里那句"全部配了 absent()"也撤了 —— 那条**断言**我删了
  （它和门禁本身重复、且会把"别人新加一条还没配对的告警"误报成自证失败），打印不能留着说成已断言。
- **一处自伤（第三次踩同一条）**：把 `const emitterKinds = …` 那行删掉尾换行的 Edit 让两条语句
  并成一行。当场 `node --check` 抓到、还原、并把后续每处 Edit 的锚点改成含完整多行上下文。
  本轮另外还纠正过一次 Edit 副作用：新函数插在了 `parseExternalRuleNames` 的**文档注释**与函数体
  之间，等于注释挂到了别的函数上 —— 语法查不出，是回看 diff 时发现的。
- **验证链里翻出一个我自己的审计器与它自己文档不一致**（`docs/evidence/VC-175/audit-doc-encoding.cjs`）：
  文件头写着"CRLF **只报数**：被 .gitattributes 钉成 LF 的那批必须为 0"，代码却是
  `if (r.crlf) problems.push(...)` —— **任何** CRLF 都判红。后果当场可见：审本轮改动的 5 个文件时
  `OBSERVABILITY.md` 报 `BAD -> CRLF=298`，而 `git ls-files --eol` 读出来是 `i/lf w/crlf`
  （索引 LF、autocrlf 检出的工作树 CRLF、我这笔 `git diff --numstat` 只有 +16/−0 ⇒ **不是我转的行尾**，
  是 X-20 那个"工作树行尾由最后写入者决定"的既登记状态）。这种红长期挂着，真信号（`.sh` 带 `\r`
  ⇒ init 静默不执行）就会被一起淹掉。已按文档口径改成**按后缀分类**：`.sh/.bash/Dockerfile*` 判红、
  其余只计数打印。分类判据自己也被变异钉住（M6 `isStrictLf` 恒 false / M7 计数写死 0 /
  M8 丢掉"只计数"说明 ⇒ 三条都翻红、逐字节还原，见证据 §4.1）；同时修掉驱动件里一个真坑：
  自证原先"每条用例跑完就删样本"，而新的分类用例要在判据里回看另一份样本 ⇒ 会 ENOENT
  被算成用例失败，改成末尾统一删 + 崩溃单独打印原因。这笔**不并进本卡那一笔**、单独成一笔提交先落地
  （它是 VC-175 证据目录里的工具，不属指标契约那张卡；本节 §30 把两笔一起记）。
- **读数（两个运行时各跑一遍，exit 码逐个现取）**：`check-metrics-contract.mjs` 真仓 PASS、
  `--selftest` **38 项**（v26.4.0 与 CI 钉的 v22.18.0 输出逐字相同）；`assert-v2-only` /
  `check-contract-sync` / `check-schema-catalog` / `v1-blast-radius` 及其 `--selftest` 全部 0；
  `check-gate-runtime` 仍 **exit 1 / 6 项**，逐名比对与 X-15 登记的一致、**无新增**。
  ⚠️ 这一格差点记错：第一次我是 `out=$(node … | tail -1); code=$?` —— 管道只判最后一段，
  于是 `check-gate-runtime` 那行读出来是"exit=0 且写着失败 6 项"的自相矛盾。改成重定向到文件
  再取 `$?` 才是真值。**"命令成功 ≠ 判据成立"这条本轮又抓到我一次。**
  另一个顺带的好消息：`check-gate-runtime` 的红名里**没有** `check-metrics-contract.mjs`
  ⇒ 它的 CI 调用与 `--selftest` 调用都在 ⇒ C10/C11 是真会在线上跑的判据，不是"人跑一次"的门禁。
- **合并就绪读数（现跑，只活到下一个提交）**：`git merge-tree --write-tree codex/v2-foundation HEAD`
  → exit 1、**8 处冲突文件**（`merge-base=4a34f1c6`，主线已到 `0fd53063`）：`ci-v2.yml`、
  `docker-v2/monitoring/rules/v2-alerts.yml`、`EXECUTION-STATUS.md`、`OBSERVABILITY.md`、
  `backup-v2.sh`、`check-contract-sync.mjs`、`check-schema-catalog.mjs`、`V2AiControllerTest.java`。
  与 §29 那次的 3 处相比又多 5 处，**是主线在动**，不是我扩了面（本轮这 4 个文件里三个都在其中）。
  逐块判前两条必要事实：① 主线那版 `v2-alerts.yml` **仍然没有** `V2RestoreDrillMetricMissing`
  （只有 `:192` 那条备份 absent ⇒ 本轮这条不是把别人已修的当成新缺陷交出去）；
  ② 两个文件两侧都动过：`v2-alerts.yml` 主线 +63/−12、我这侧 +21/−0（本轮这一笔再 +13），
  `OBSERVABILITY.md` 主线 +69/−13、我这侧 +111/−12（再 +16）⇒ 集成者按行判，别整块取任一侧。
- **量具收尾**：两批变异驱动件**常驻进仓**（`docs/evidence/VC-175/mutate-c10-c11.mjs` 与
  `mutate-encoding-auditor.cjs`，与既有 `mutate-VC-175.mjs` 同目录同形状：仓库根由脚本自身位置推导，
  跑前断言基线绿、跑后断言 `git diff --numstat` 与跑前一致）。promtool 台本的**逐字内容**收进
  证据附录 A（Temp 那份清掉也不丢材料，照抄即可复跑）。
- **本轮仍未**：① **`promtool` 在全仓零调用点**（现跑 `grep -rln promtool` 只命中三处：本轮证据文件、
  本台账、门禁注释 —— 全是**提及**，没有一处执行；`.github/workflows/**` 零命中）
  ⇒ 规则文件从此再改，真引擎那一层没人再验；**已登记为 X-22**（含可直接执行的接线命令，见
  `docs/evidence/L8-exceptions-2026-09-21.md` 末"第六轮新增：需要作业权限才能收口的项"）——
  接一条 `promtool check rules` + `promtool test rules` 作业与 X-15①/X-12 同一件事；
  ② 台本没有以**可执行文件**形态进仓（`.yml` 不在本卡允许的证据后缀内）——内容在附录 A，
  仍欠"有作业跑它"；要转常驻请放**新目录** `docker-v2/monitoring/tests/`，
  **别放 `rules/`**（Prometheus 按目录加载规则，台本会被当规则读）；
  ③ `for: 24h` 是我选的数（依据只有"比旧那条 6h 保守 + 演练节奏每月一次"两句），要改请连 §3.6 一起改；
  ④ k8s 形态从来没有这两族的时效告警（实测 `service-monitor.yaml` 只有 4 条 `V2Gate*`），
  它们不关写入口 ⇒ 不在 C8 对账面内，要不要带进 k8s = 待拍板（X-11 同族）；
  ⑤ 真实 Pushgateway 上仍未发过一次并回读 `/metrics/job/v2_backup`（本轮不起共用栈）。


