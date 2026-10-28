# 后端高并发深度审查报告（V2 性能基线 + 优化）

- 日期：2026-10-28
- 范围：`server-v2/`（Java 21 + Spring Boot 4.1 + Maven reactor + jOOQ + Flyway）
- 迁移基线：入场时 V1..V121；并行 agent 同期占用 V122（`settlement_failure_reason` 加列），本报告索引迁移顺延为 **V123 / U123**
- 纪律：改性能不改行为；未实测的一律标"未验证"；所有改动落在 V2 目录内，未改 openapi.yaml（本批无契约变更）

---

## 0. 证据方法（读了什么，不是猜的）

- 迁移：通读 V1..V123 全部 DDL，逐条抽取 `CREATE INDEX / ADD KEY / ADD INDEX`，对照高频查询谓词。
- 热路径代码：
  - 信息流 `V2ContentFeedController` → `ContentApplicationService` → `ContentOutletService.list/hotList` → `JooqContentRepository.list/hotList`
  - 二手浏览/下单 `JooqSecondhandListingRepository.findPageByTenantForBrowse/compositeScan`、`SecondhandOrderService.place/pay`
  - 跑腿抢单 `JooqErrandOrderRepository.findOpenPool` 及超时扫描族
  - 资金 `PaymentCallbackApplicationService`（Inbox 幂等）、`JooqLedger/Payment/WalletRepository` 行锁
  - 限流 `JooqRateLimitStore`、配置 `application.yml`
- 配置：`feige-bootstrap/src/main/resources/application.yml`（HikariCP / Tomcat / Redis / RabbitMQ / outbox / 限流规则）。
- 门禁：`scripts/v2/check-v2-migrations.mjs`、`check-schema-catalog.mjs`、`check-contract-sync.mjs` 实跑。
- DDL 实测：起一次性 `mysql:8.4` 容器，建 stub `content` 表，真实执行 V123 的 ADD / DROP。

> 本机未连 staging/生产库，也未跑 k6/wrk 压测；下文所有"前后对比"仅限代码/门禁/DDL 执行证据，不含线上 QPS 数字。

---

## 1. 后端性能基线（现状事实）

| 维度 | 现状 | 证据 |
|---|---|---|
| 连接池 | HikariCP `maximum-pool-size=20`（env `DB_POOL_MAX` 可覆盖），`minimum-idle=2`，`connection-timeout=3s`，隔离级别显式钉 `READ COMMITTED` | application.yml L26-37 |
| Web 线程 | Tomcat `threads.max=200`，开启 **Java 21 虚拟线程**（`spring.threads.virtual.enabled=true`） | application.yml L12-14, L124-125 |
| 读缓存 | `feige.v2.cache.enabled` **默认 false**；未接 Redis 时详情读"quiet 降级"为直查 MySQL，**列表/feed 按设计不落读缓存**（按人拉黑过滤，无法共享缓存） | application.yml L333-336；ContentOutletService L311-323（list 不缓存注释）、L764-795 |
| 限流 | 令牌桶**落库表** `rate_limit_bucket`（乐观 CAS on `updated_at`，最多 3 次重试）；Redis 热路径"预留未接线"。feed=120/2s、search=60/s、comment=20/min、资金写档=refund/pay | application.yml L194-236；JooqRateLimitStore |
| 事件/MQ | 写路径同步事务 + **Outbox**（batch 100、poll 500ms）投 RabbitMQ；消费 manual ack、prefetch 16、concurrency 2→max 8；worker 领取一律 `FOR UPDATE SKIP LOCKED` | application.yml L70-96, L237-258；OutboxRepositoryJooq / JooqMoneyDurableJobRepository |
| 资金行锁 | 账户行 `FOR UPDATE` 按账户维度锁（非全局热行），外层 `MoneyLockContentionGuard` 指数退避重试；支付回调靠 `uk_callback_tx_digest` Inbox 去重，重复回调返回 DUPLICATE 不产生新事实 | JooqPaymentQuery.selectOwnedAccount；MoneyLockContentionGuard；PaymentCallbackApplicationService |
| 二手下单 | 单件预占（reservation hold + listing 行 version CAS），**无全局库存计数器热行**；下单事件走 outbox 异步 | SecondhandOrderService.place L179-222 |

**结论：架构层面没有"低级"瓶颈。** 历史上已经为全表扫打过多次补丁（V42 评论楼中楼、V51 content_fact 点查、V79 二手扫描、V84 跑腿扫描），热路径 N+1 也已批量化（ContentOutletService R-56 批量作者句柄/话题/组局）。

---

## 2. 八维度审查（现状 + 问题 + 方案）

### 2.1 慢查询 / 索引缺失 / N+1
- 默认 feed（RECOMMEND/SCHOOL）：`WHERE tenant_id=? AND state='PUBLISHED' ORDER BY pinned DESC, id DESC`，命中 `idx_content_tenant_state(tenant_id,state,id)`，keyset 分页，**良好**。
- 作者主页/串文/二手浏览/抢单广场：分别命中 `idx_content_author`、`idx_content_board`、`idx_listing_tenant(tenant_id,state,id)`、`idx_errand_open(tenant_id,order_state,created_at)`，**均已覆盖**。
- N+1：列表出口已批量取作者句柄/话题/组局/封面（R-56），详情投票/组局态按"展示性现算但失败降级"处理，**无逐行点查 N+1**。
- **发现的真缺口**：HOT 流 `hotList` —— `WHERE tenant_id=? AND state='PUBLISHED' AND published_at >= now-14d ORDER BY <3 个相关 COUNT 子查询> DESC, id DESC`。现有 `idx_content_tenant_state(tenant_id,state,id)` 的 id 顺序与 `ORDER BY 热度分` 不匹配，优化器必须对该租户**全部历史已发布行**先算热度分再 filesort，14 天的 `published_at` 条件只能当残余过滤。随校区内容积累，被扫行远超 14 天窗口。
  - 方案：新增 `idx_content_hot_window(tenant_id,state,published_at)`，让优化器直接按 14 天窗口范围扫描后再算分/filesort。**已实施（V123）。**

### 2.2 热点行锁
- 钱包/账务按**账户行** `FOR UPDATE`，不是单一全局行；平台收入账户（V97 seed）虽是共享行，但结算由 `CommerceSettlementWorker`（batch 20、租约 60s、SKIP LOCKED）异步领取，不在请求路径上抢锁。**无明显热点行锁。**
- 二手单件预占锁 listing 自身行（version CAS），不锁全局库存。**健康。**
- 未改。

### 2.3 缓存
- feed/列表按设计**不缓存**（按人拉黑 + 按人可见性，缓存键只到读者类别级，会把同桶内 A 用户的过滤结果发给 B 用户）。这是有意识的取舍，不是漏配。
- 详情投影有缓存（含 policyVersion + viewerClass），Redis 缺席时 quiet 降级直查库并每进程 WARN 一次。
- 风险：`feige.v2.cache.enabled` 出厂 false，意味着**生产若不显式开 Redis，热点详情/搜索摘要全量穿透 MySQL**。这是部署态问题，不是代码缺陷。
  - 方案（不在本批改）：生产/ staging 必须显式 `V2_CACHE_ENABLED=true` + Redis；报告登记，见 §5。

### 2.4 限流 / 防抖 / 幂等
- **DB 令牌桶是热路径最大额外开销**：每个被限流端点（feed/search/reaction/comment…）每次请求都要 `SELECT bucket → CAS UPDATE`（未命中则 INSERT），即 feed 一次刷新 = 限流桶 1~2 次 DB 往返 + 真实 feed 查询 1 次。配置注释自承"Redis 热路径尚未接线"。
- 幂等：写接口（下单/支付/退款/回调）均有 `IdempotentCommandRepository` claim-complete-abandon 状态机 + 唯一约束；支付回调有 Inbox `uk_callback_tx_digest`。**幂等设计完备。**
  - 方案（不在本批改）：这是预留的架构升级（Redis 令牌桶），属新组件且 refill 语义需对齐，改它会改变限流计时行为，超出"改性能不改行为"授权。登记为 #1 后续项。

### 2.5 连接池 / 线程池
- HikariCP=20 + 虚拟线程 + Tomcat max=200：虚拟线程下大量并发请求只有 20 个能同时持有 DB 连接，其余排队。对单校区读多写少，20 通常够用；若开学高峰 DB 等待升高，正确旋钮是 env `DB_POOL_MAX`（部署调参），不是改代码默认值。
  - 方案：不改代码；部署层建议 `DB_POOL_MAX` 按 MySQL `max_connections` 与副本数评估（登记）。

### 2.6 MQ 削峰
- 下单/支付/结算写路径同步落库，**事件一律 outbox→RabbitMQ 异步扇出**，消费 manual ack + SKIP LOCKED 租约 + 退避重投。下单高峰不会因为同步扇出通知而阻塞请求。**削峰到位。**

### 2.7 压测证据
- **未压测。** 仓库内无针对 feed/下单/提现的 k6/wrk 基准脚本与结果。本报告不编造 QPS 数字。
- 可执行压测建议（见 §6）。

### 2.8 开学高峰推演（千人在线）
| 场景 | 主要路径 | 瓶颈点 | 现状 |
|---|---|---|---|
| 刷 feed（默认 RECOMMEND） | 限流桶 DB 读写 + content 列表查询 | 限流桶每请求 2 次 DB 往返 | 索引良好；**额外 DB 往返来自 DB 限流**（#1 后续项） |
| 刷 HOT | content 14 天窗口 + 3 相关子查询 filesort | 全历史已发布行算分 | **本批 V123 已补窗口索引** |
| 抢单（跑腿广场） | `findOpenPool` tenant+PAID+rider_id IS NULL | `idx_errand_open` 已覆盖 | 健康 |
| 下单（二手/跑腿） | 同步事务：幂等 claim→预占→建单→outbox | 单件行锁，非全局锁 | 健康；通知异步 |
| 支付回调 | Inbox 去重 + 账户行锁 | 按账户锁，退避重试 | 健康 |
| 提现/结算 | worker 异步 batch | SKIP LOCKED 租约 | 不在请求路径 |

---

## 3. 本批已实施的优化

### 3.1 V123：content HOT 流 14 天窗口索引（唯一代码/迁移改动）

- `server-v2/feige-bootstrap/src/main/resources/db/migration/V123__content_hot_window_index.sql`
  ```sql
  ALTER TABLE content
      ADD INDEX idx_content_hot_window (tenant_id, state, published_at);
  ```
- 回滚 `.../db/migration/rollback/U123__content_hot_window_index.sql`：`ALTER TABLE content DROP INDEX idx_content_hot_window;`
- 性质：纯加索引，无新表/新列/列类型变更 → schema_catalog 无需新登记（沿用 V21/V42/V51/V79 先例）。
- 行为不变：默认 feed 仍走 `idx_content_tenant_state(tenant_id,state,id)` 的 (pinned,id) keyset；本索引只服务 HOT 窗口范围扫描。

### 3.2 未做的事及原因（刻意不改行为）
- **不**把限流器改成 Redis 令牌桶：属新组件、refill 语义会变，是预留升级项，不在"改性能不改行为"授权内。
- **不**给 feed/列表加读缓存：按人拉黑/可见性决定了缓存键粒度不够，硬加会发错数据。
- **不**调 HikariCP 默认值：是部署旋钮（env `DB_POOL_MAX`），改代码默认值影响所有环境。
- **不**动 openapi.yaml：本批无端点/字段变更（contract-sync 门禁已过）。

---

## 4. 验证证据（本批）

| 检查 | 命令 | 结果 |
|---|---|---|
| 迁移门禁 | `node scripts/v2/check-v2-migrations.mjs` | `{"migrations":123,"rollbacks":123,"latest":"V123","problems":0}` 通过 |
| schema 目录门禁 | `node scripts/v2/check-schema-catalog.mjs` | `{"problems":0}` 通过（孤儿表 0） |
| 契约同步门禁 | `node scripts/v2/check-contract-sync.mjs` | 通过（backend OK / shape OK / B2=0） |
| V123 文件无 BOM | 读取前 3 字节 | `BOM=False`（V 与 U 均无 EF BB BF） |
| DDL 正向执行 | 一次性 mysql:8.4 容器 stub 表 | `ADD INDEX idx_content_hot_window(tenant_id,state,published_at)` 成功，`SHOW INDEX` 三列齐全 |
| DDL 回滚执行 | 同容器 | `DROP INDEX idx_content_hot_window` 成功，索引移除、`idx_content_tenant_state` 保留 |

> 注：DDL 在**空表** stub 上验证语法与索引形状；生产数据量下优化器是否真正选用新索引（`EXPLAIN` 在空表上仍选 `idx_content_tenant_state` 走 id 反扫）**未在真实数据量下验证**——这是诚实标注的未验证项。新索引是纯增量、不影响旧路径，上线后应在 staging 用真实量级数据跑 `EXPLAIN` 确认。

### 未运行的验证
- 未跑完整 `mvn test`（本批零 Java 改动，改的是资源 SQL；且并行 agent 共用 reactor，整测易争抢）。
- 未跑 Docker-backed Flyway 全量集成迁移（V1..V123 起在空库）；V123 单条 DDL 已在 mysql:8.4 实测，但全链路 Flyway apply **未在本环境跑**。

---

## 5. 优化前后对比（有证据范围）

| 项 | 优化前 | 优化后 | 证据强度 |
|---|---|---|---|
| HOT 流候选集扫描 | 该租户全部历史 `PUBLISHED` 行参与算分/filesort | 按 `published_at>=14d` 范围直接取窗口内行 | DDL 形状实测；**执行计划提速幅度未压测** |
| 迁移/目录/契约门禁 | 121/121 | 123/123 且 0 问题 | 实跑 |
| 限流桶 DB 往返 / 读缓存 / 连接池 | — | 未改（部署/架构后续项） | 如实 |

---

## 6. 压测状态与可执行建议

- **压测状态：未压测（本环境无基准脚本、无真实量级库）。**
- 建议在 staging（MySQL 8.4 真实数据量）执行：
  1. HOT 流：`EXPLAIN` 对比加索引前后 `key` 选择与 `rows` 估计；预热后取 P95。
  2. feed（RECOMMEND）：确认限流桶往返占比；评估 Redis 令牌桶收益。
  3. 下单：并发 50/200/500 笔，观察 `MoneyLockContentionGuard` 退避次数与锁等待。
  4. k6 场景：模拟开学高峰千人在线刷 feed + 抢单 + 下单混合负载。

---

## 7. 未修复 / 后续项（按优先级）

1. **【高】限流热路径 DB 令牌桶 → Redis 令牌桶**：每个 feed/search 请求 1~2 次额外 DB 往返；配置已预留 `RATELIMIT_BACKEND=redis` 但未接线。开学高峰下这是 feed 路径最大的额外 DB 压力。属新组件，需对齐 refill 语义与幂等，建议单独立项。
2. **【中】生产显式开启读缓存**：`feige.v2.cache.enabled` 出厂 false，热点详情/搜索摘要默认穿透 MySQL；部署侧必须 `V2_CACHE_ENABLED=true`。
3. **【中】HikariCP 上限按副本评估**：`DB_POOL_MAX` 当前默认 20，开学高峰若 DB 等待升高再调；不要直接改代码默认。
4. **【低】`content_fact` 增长**：详情浏览每行一条 VIEW 事实（增长最快的事实表，V51 注释已述）；查询点查有 `idx_content_fact_content_kind(content_id,kind)` 覆盖，但保留期/归档策略未见，建议登记容量观察。
5. **【验证项】V123 索引在真实数据量下的执行计划**：staging 用真实量级 `EXPLAIN` 确认优化器选用 `idx_content_hot_window`。
