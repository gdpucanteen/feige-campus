# 二手在途支付事件履约链 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 证明二手交易的已发起支付在个人处分期间仍能经真实渠道回调、`payment.succeeded` Outbox、RabbitMQ 消费和 Inbox 幂等推进到已付款履约状态。

**Architecture:** 复用 `V2EventBackedE2EIT` 的 Testcontainers RabbitMQ 拓扑与真实 Spring listener。测试先通过 SQL 建立 `SECONDHAND` 在途支付事实，再从真实 HTTP callback 入口完成验签和落账，随后等待真实 OutboxDispatcher 发布 `payment.succeeded`，由 money 队列消费者调用二手支付消费服务；同一事件重投必须由 Inbox/领域 CAS 收敛，不得重复记账或重复推进订单。

**Tech Stack:** Java 21、Spring Boot 4.1、JUnit 5、AssertJ、Testcontainers MySQL/RabbitMQ、Spring AMQP、Maven integration profile。

## Global Constraints

- 只使用 V2 后端与 `/api/v2/**` HTTP 入口；不引入 V1 路由或兼容实现。
- 所有租户、用户和支付事实必须由可信服务端上下文或测试夹具明确绑定到同一学校。
- 金额使用数据库 minor 分和领域 `Money` 语义；不得使用浮点或修改生产账务模型。
- 事件消费按至少一次投递设计；测试必须核对 Inbox 幂等和业务事实不重复。
- 本切片只改测试与文档；只有测试先证明生产缺陷时才允许最小生产修复。
- JaCoCo 可按现有隔离执行命令显式跳过，但必须如实记录覆盖率未验证。

### Task 1: 扩展真实事件回调 E2E

**Files:**
- Modify: `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2EventBackedE2EIT.java`
- Reference: `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2SanctionedPaymentCallbackE2EIT.java`

**Interfaces:**
- Consumes: `V2EventBackedE2EIT` 已有的真实 RabbitMQ、MySQL、`EventTransport`、OutboxDispatcher 和 `awaitUntil` 辅助能力；支付回调测试中的 TIANQUE fixture SQL 与签名构造方式。
- Produces: 一个真实 HTTP → Outbox → Rabbit → Inbox → 二手订单状态推进的回归用例，断言支付事实、订单事实和重复投递结果。

- [x] **Step 1: Write the failing test**

  在 `V2EventBackedE2EIT` 增加一个独立测试，按以下顺序验证：

  1. SQL 建立同校 `SECONDHAND` 订单（`RESERVED/UNPAID`）、钱包账户、托管账户和 `CREATED` 的 TIANQUE 支付单。
  2. 用真实 HTTP `/api/v2/callbacks/tianque/pay` 提交合法 legacy-MD5 回调。
  3. 等待 `payment.succeeded` Outbox 变为 `PUBLISHED`，再等待 `feige.v2.money.queue` 对应 Inbox 为 `PROCESSED`。
  4. 断言二手订单转为业务已付款状态，支付单为 `PAID`，并且订单版本只增加一次。
  5. 对同一 `eventId` 通过真实 Rabbit channel 重投，等待 Inbox 保持单行/幂等状态，订单版本、支付消费事实和通知数量不再增加。

  测试必须先以当前生产代码运行并记录失败原因；若事件已消费但订单状态不符合领域现状，应根据真实状态机字段调整断言，而不是放宽为“有响应即可”。

- [x] **Step 2: Run test to verify it fails**

  Run from the isolated copy:

  ```powershell
  mvn --% -B -ntp -pl feige-bootstrap -am -Pintegration -Dv2.coverage.module.skip=true -Djacoco.skip=true -Dtest=V2EventBackedE2EIT -Dsurefire.failIfNoSpecifiedTests=false test
  ```

  Expected: the new method fails at the first missing event/履约 assertion, or exposes a concrete fixture/schema mismatch；不得把 Testcontainers 启动错误误判为生产行为失败。

- [x] **Step 3: Write minimal implementation**

  若红灯仅为测试 fixture 字段或事件查询不准确，只修正测试 fixture、事件查询和断言；不得为了让测试通过修改生产代码。若红灯证明生产消费者遗漏或幂等错误，先保留失败 XML，再对唯一相关生产入口做最小修复并补对应单测。

- [x] **Step 4: Run test to verify it passes**

  使用同一命令重跑；预期 `V2EventBackedE2EIT` 新增场景与既有场景均 `Failures: 0, Errors: 0, Skipped: 0`，Maven reactor 为 `BUILD SUCCESS`。读取 Surefire XML，记录精确测试数和未验证项。

- [x] **Step 5: Record evidence**

  创建 `C:\Users\Admin\AppData\Local\Temp\feige-forum-execution-20261129\task-11bc-report.md`，写明命令、Surefire、隔离副本、源码 SHA、Rabbit/MySQL 真实范围、JaCoCo 和 staging/production 边界；把同一摘要追加到 `task-11-report.md`。

### 完成记录

- 最终专项报告：`C:\Users\Admin\AppData\Local\Temp\feige-forum-execution-20261129\task-11bc-report.md`。
- 首轮真实事件消费证明 `JacksonEventCodec` 独立 `JsonMapper` 未将 `PublicId` 编码为 UUID 字符串；已在 `defaultMapper()` 注册字符串 serializer，并以最终 E2E 覆盖。
- 最终 Surefire `1/0/0/0`，12 模块 Maven reactor `BUILD SUCCESS`；测试夹具字段、活动库存预约和 MySQL `LocalDateTime` 回放转换按现役 schema 修正。
- JaCoCo、真实支付渠道、staging/production、跨副本和恢复演练未验证；此切片不代表 Task 11 总体验收完成。
