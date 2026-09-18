# V2 依赖规则（强制）

> 每条规则都对应 `server-v2/feige-bootstrap/src/test/java/com/feige/v2/architecture/V2ModuleArchitectureTest.java`
> 里的一条 ArchUnit 断言，CI 失败即阻断合并。新增例外必须在本文件登记 owner、理由与到期时间，
> 并由架构负责人批准；未登记的例外不存在。

## 分层与方向

```
com.feige.v2.kernel          纯 Java 值对象（ID/金额/时间/游标/错误码）   依赖：无
com.feige.v2.contracts       API 记录、事件信封、跨上下文命令/读模型       依赖：kernel + jakarta 注解
com.feige.v2.<context>.domain        聚合、状态机、策略                  依赖：kernel, contracts
com.feige.v2.<context>.application   用例编排、事务边界声明               依赖：domain, port, kernel, contracts
com.feige.v2.<context>.port          外部世界接口                        依赖：domain, kernel, contracts
com.feige.v2.infrastructure          端口实现（jOOQ/Redis/Rabbit/ES/OSS/渠道）  依赖：各 context 的 port
com.feige.v2.web                     REST / SSE / WS 适配器              依赖：application
com.feige.v2.bootstrap               装配、Flyway、架构测试              依赖：全部
```

上下文清单：`identity`、`content`、`social`、`commerce`、`money`、`platform`。

## 规则清单

| # | 规则 | 断言方法 | 违反后果 |
|---|---|---|---|
| R1 | `domain/application/port` 不得依赖 Spring、MyBatis、jOOQ、Redis、RabbitMQ、ES、Jackson、jakarta.*、java.net.http、javax.crypto、java.sql、Resilience4j、第三方 SDK | `domainStaysFreeOfInfrastructure` | 领域规则不可单测，换库即改业务代码 |
| R2 | V2 任何一层不得依赖旧应用包 `com.feige.{common,service,web,api}`；不得出现 `*V1CompatibilityController`、`*LegacyAdapter` | `noLegacyDependency` | 违背 0A 节硬门禁（V2-only） |
| R3 | 跨上下文只能通过 `contracts`（命令/事件/读模型），禁止 `com.feige.v2.A → com.feige.v2.B` 直接依赖 | `contextsStayIsolated` | 恢复成 V1 的 `@Lazy` 环 |
| R4 | 内层不得依赖 `infrastructure` / `web`；`kernel` 只依赖 JDK；`contracts` 只依赖 `kernel` | `domainDoesNotDependOnAdapters` | 依赖方向反转，适配器反向驱动业务 |
| R5 | Controller/WS/SSE 不得依赖 `org.jooq`、`*Repository`、`*Mapper`、`RedisTemplate`、`ObjectMapper` | `webLayerIsAdapterOnly` | V1 的 Controller 直写 DB/Redis 技术债重演（3 条 `@Disabled` 架构测试的成因） |
| R6 | 禁止字段注入 `@Autowired` 与任何 `@Lazy`；一律构造器注入 | `noFieldInjectionAndNoLazy` | 循环依赖被延迟暴露而非解除 |
| R7 | `money` 包不得依赖 `TransactionSynchronization`；全局禁止 `@TransactionalEventListener` | `noAfterCommitMoneyTriggers` | `afterCommit` 重新成为资金履约唯一触发器（ADR-003） |
| R8 | 内层与 `money` 不得依赖 `*RedisTemplate` | `redisIsNotFactStore` | Redis 变成余额/永久幂等事实（ADR-003） |
| R9 | 规则自身有效性：故意违规的 fixture 必须被拦下 | `rulesActuallyFailOnViolations` | 门禁空转 |
| R10 | 覆盖性：每个上下文必须在 `domain`/`application`/`port` 真实存在类 | `V2ArchitectureCoverageTest` | 目录为空导致规则静默通过 |

## 事务与幂等的写法约定

- 事务边界只在 `application` 声明"本用例需要一个事务"，实际 `@Transactional` 由 `infrastructure` 的
  `TransactionBoundary` 端口实现承担（避免注解进入内层，见 R1）。
- 需要外部调用或异步副作用时：与业务事实同事务写 `outbox_event` 或 `durable_job`，
  由 worker 执行；禁止 `afterCommit`、禁止在 Controller 里线程池投递。
- 写操作必须声明幂等键（`Idempotency-Key` → `idempotency_record`，资金动作 → `business_event_id` 唯一键）。
- 状态迁移一律条件更新 + `version` CAS；不允许"读出来改回去"。

## 已知例外

无。`archunit.properties` 里的 `archRule.failOnEmptyShould=false` 不是例外，其补偿措施是 R10。
