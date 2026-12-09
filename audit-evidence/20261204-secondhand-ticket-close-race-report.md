# 工单结案与私信举报关联并发缺陷

## 修复

关联接口原先在普通读取工单状态后才校验举报案件并插入关联。结案服务通过 `feedback_ticket` 的版本 CAS 更新状态，但两条路径之间没有锁定同一工单行，结案因此可能在关联接口状态检查之后先完成。首轮修复曾仅依赖 Spring `@Transactional`，审查确认生产 jOOQ 配置不会把它与仓储查询绑定到同一连接，该注解不能维持行锁。

现由关联接口显式调用生产 `UnitOfWork.inTransaction`。锁定读取 `OperationApplicationService.lockFeedbackForEvidenceLink`、CLOSED 状态检查、原有举报租户/类型/提交人授权校验、关联写入和审计写入均在同一个事务闭包内。`FeedbackTicketRepository.findByIdForUpdate` 接收可信 `tenantId` 并将 `tenant_id` 和工单 ID 一并加入 `WHERE`，再对匹配行执行 `SELECT ... FOR UPDATE`。服务层保留 `requireSameTenant` 防御检查。未命中当前租户的工单仍返回空并由控制器映射为原有 404。结案 CAS 更新同一 `feedback_ticket` 行，因此会与该锁串行化。授权条件与状态拒绝规则未改变。

## 修改文件

- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/port/FeedbackTicketRepository.java`
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqFeedbackTicketRepository.java`
- `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/OperationApplicationService.java`
- `server-v2/feige-platform/src/test/java/com/feige/v2/platform/operation/OperationAuditTrailTest.java`
- `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminFeedbackDmEvidenceController.java`
- `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/platform/JooqFeedbackTicketRepositoryTest.java`
- `server-v2/feige-web/src/test/java/com/feige/v2/web/rest/admin/V2AdminFeedbackDmEvidenceControllerTest.java`
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/social/DirectMessageFeedbackEvidenceLinkIT.java`

竞态证明测试名为 `linkRowLockSerializesConcurrentTicketClosureBeforeAssociationCommit`。它复用 `V2TestSchemas.transactionalDsl` 和真实 `JooqUnitOfWork`，并先调用 `V2TestSchemas.assertUnitOfWorkBoundaryIsLive` 验证 UnitOfWork 确实回滚。关联事务持有行锁和屏障，结案事务将自己的 `innodb_lock_wait_timeout` 设为 1 秒并真实执行 CAS。测试只在 CAS 抛出的底层 `SQLException` 错误码为 MySQL 1205（锁等待超时）时通过该竞态证明，然后放行关联事务提交，再重试结案 CAS 并断言成功且关联存在。此证据直接来自数据库执行结果，不依赖 `performance_schema` 权限或 Future 超时推断。没有使用手工 JDBC 事务。仓储 SQL 测试 `findByIdForUpdateLocksTicketRow` 另外断言锁定读取包含 `FOR UPDATE`。控制器测试验证锁定读取与证据关联发生在 UoW action 内，并在 action 返回前写入审计。

## 验证状态

- `git diff --check` 针对本报告涉及的源码和测试文件通过。
- 全工作区 `git diff --check` 发现现有 `packages/i18n` 和其他既有改动中的尾随空白，本次未触碰这些文件。
- 最新 reviewer 复审通过，未发现遗留 finding。
- 在独立源码快照目录运行 `mvn -B -ntp -pl feige-platform,feige-infrastructure,feige-web -am '-Dtest=JooqFeedbackTicketRepositoryTest,OperationAuditTrailTest,V2AdminFeedbackDmEvidenceControllerTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`，三个目标类分别 9/9、9/9、2/2，共 20/20，0 failures/errors/skips，Maven `BUILD SUCCESS`。
- 在同一隔离快照运行 `mvn -B -ntp -Pintegration -pl feige-bootstrap -am '-Dtest=DirectMessageFeedbackEvidenceLinkIT' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dv2.coverage.module.skip=true' test`，MySQL 8.4 Docker-backed 两个用例 2/2，0 failures/errors/skips，Maven `BUILD SUCCESS`。本轮首次运行因测试 DB 用户无 `performance_schema` 读取权限失败，已改用 MySQL 1205 锁等待超时作为数据库确实执行并阻塞 CAS 的证据后重跑通过。定向集成显式跳过 bootstrap JaCoCo 门槛。
- 测试针对当前源码文件同步到的隔离快照，未与共享 `server-v2/target` 争用；HTTP 请求经完整生产 Spring 装配的端到端覆盖仍未执行。

## 尚有风险

- 集成测试通过 `V2TestSchemas.transactionalDsl` 使用与生产 `V2JooqTransactionConfiguration` 同构的 jOOQ `ThreadLocalTransactionProvider`、真实 `JooqUnitOfWork` 和 MySQL 锁等待超时验证仓储 CAS 顺序。控制器单测验证编排闭包包含锁读取、关联写和审计。HTTP 到实际 MySQL 的完整 Spring 装配仍待集成测试确认。
- 共享工作区仍有持续运行的全量 `mvn -Pintegration clean test`，其 target 报告尚未完成且早期已有一项容器连接错误；该进程启动早于本修复，不能作为当前变更的全量集成结果。
