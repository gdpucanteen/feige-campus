# feige-bootstrap 全量集成测试分诊（-Pintegration）

- 执行时间：2026-09-22 23:46:50 ~ 23:58:54 (+08:00)，Total time 12:06 min
- 命令：`mvn -B -ntp test -Pintegration -pl feige-bootstrap`（server-v2 根目录）
- 原始日志：`audit-evidence/parallel/agent-b/bootstrap-full-it-all.log`（即 /tmp/agent-c-full-it.log 全量拷贝，文末 `MVN_EXIT_CODE=0`）
- 环境：执行前 Docker Desktop 未运行 → 已启动；compose 中间件 feige-v2-mysql / feige-v2-redis / feige-v2-rabbitmq 全部 healthy。compose 集合中无 ES 容器（ES 为可选件）；ES/MinIO/ClamAV/RabbitMQ 的真容器由测试内 Testcontainers 自行拉起（日志可见 Testcontainers 1.21.4 连接 npipe 成功）。
- profile 语义（server-v2/pom.xml `integration` profile）：清空 `excludedGroups`、置 `groups=integration`、includes `**/*Test.java` + `**/*IT.java` —— 即"全部 *IT 与带 integration tag 的测试"，本次 46 个类全部为 *IT，符合预期。
- 编译：`Nothing to compile - all classes are up to date.`（无编译错误，无在途文件冲突）

## 总览

| 指标 | 值 |
|---|---|
| 运行次数 | 1 次（全绿，无偶发需要复跑排除；约束允许重跑 1 次，未使用） |
| Tests run | 231（46 个测试类逐类之和 = 231，账实相符） |
| Failures | 0 |
| Errors | 0 |
| Skipped | 1（既有 @Disabled，非本次新引入，见下节） |
| BUILD | SUCCESS，退出码 0 |

## 每类结果（46 类全绿）

| 类（显示名） | Tests | F/E/S |
|---|---|---|
| 管理端读模型与审计（真库）AdminReadModelIT | 30 | 0/0/0 |
| 交易当事人翻页与接单量区间（真库）CommercePartyPagingCursorIT | 4 | 0/0/0 |
| commerce 下单事务原子性（真库回滚）CommercePlaceOrderAtomicityIT | 2 | 0/0/0 |
| 交易只读路径（真库）CommerceReadPathsIT | 3 | 0/0/0 |
| V18 交付面适配器（真库）CommerceV18AdaptersIT | 7 | 0/0/0 |
| 跑腿中止退款在途工单（真库 V27）ErrandRefundTicketIT | 1 | 0/0/0 |
| 二手退款→仲裁→强制完成→放款 SecondhandArbitrationSettlementIT | 7 | 0/0/0 |
| 内容标题（真库）ContentTitleIT | 5 | 0/0/0 |
| E2E 管理端账号动作 V2AdminAccountActionsE2EIT | 3 | 0/0/0 |
| E2E 管理端作者快照 V2AdminAuthorSnapshotE2EIT | 2 | 0/0/0 |
| E2E 管理端导出 V2AdminExportE2EIT | 3 | 0/0/0 |
| E2E 管理端必发格到场 V2AdminRequiredCellPresenceE2EIT | 3 | 0/0/0 |
| E2E 内容与社交 V2ContentSocialE2EIT | 9 | 0/0/0 |
| E2E 事件链路 V2EventBackedE2EIT | 7 | 0/0/**1** |
| E2E 身份 V2IdentityE2EIT | 7 | 0/0/0 |
| E2E 资金 V2MoneyE2EIT | 6 | 0/0/0 |
| E2E 学生认证闸门 V2VerifiedAuthorE2EIT | 3 | 0/0/0 |
| 事件积压探针（真库）EventBacklogProbeIT | 10 | 0/0/0 |
| 统计计数投影（真库）StatsCounterProjectionIT | 5 | 0/0/0 |
| 真 broker 死信重放 DeadLetterReplayIT | 3 | 0/0/0 |
| 真 broker 事件链路 EventDeliveryIT | 4 | 0/0/0 |
| 真 broker publisher confirm 与 mandatory 退回 RabbitPublisherConfirmIT | 3 | 0/0/0 |
| IdentityVerticalSliceIT | 8 | 0/0/0 |
| LoginLockoutVerticalSliceIT | 3 | 0/0/0 |
| RegisterAtomicityVerticalSliceIT | 3 | 0/0/0 |
| 真 ClamAV：EICAR 拒绝 ClamAvVirusScanIT | 2 | 0/0/0 |
| 真 Elasticsearch：SearchPort 全生命周期 ElasticsearchAdapterIT | 7 | 0/0/0 |
| 真 Redis：WS 通知渠道扇出 RedisWsNotifyIT | 2 | 0/0/0 |
| 真 MinIO：S3 SigV4 + 认证材料 S3BlobStorageIT | 3 | 0/0/0 |
| 并发正确性（100 并发）V2ConcurrencyGuardIT | 7 | 0/0/0 |
| 性能基线 V2PerformanceBaselineIT | 1 | 0/0/0 |
| 资金任务租约 MoneyJobLeaseAndTopUpIT | 8 | 0/0/0 |
| MoneyLedgerVerticalSliceIT | 6 | 0/0/0 |
| 资金只读路径 MoneyReadPathsIT | 3 | 0/0/0 |
| 充值 E2E 与 biz 归属 MoneyTopUpBizChainIT | 4 | 0/0/0 |
| 资金多步写原子性 MoneyTransactionAtomicityIT | 3 | 0/0/0 |
| 搜索降级读（ES 不可用→MySQL 镜像）SearchDegradedReadIT | 4 | 0/0/0 |
| 安全 E2E 限流 V2RateLimitE2EIT | 1 | 0/0/0 |
| 安全 E2E 越权/注入/XSS/CSRF/PII V2SecurityE2EIT | 10 | 0/0/0 |
| 通知事件 ID NotificationOutboxIdentityIT | 6 | 0/0/0 |
| 隐私设置（真库）ProfilePrivacyReadPathsIT | 6 | 0/0/0 |
| social 评论事务原子性 SocialCommentRollbackIT | 2 | 0/0/0 |
| social 真库（反应/私信/举报） | 4 | 0/0/0 |
| V2CutoverRehearsalIT | 2 | 0/0/0 |
| V2MigrationRehearsalIT | 4 | 0/0/0 |
| V2SchemaInstallIT | 5 | 0/0/0 |

## 失败清单

**无。** 0 Failures / 0 Errors，surefire-reports 中无失败 `.txt` 可读，无需根因分析。未使用第二次重跑（无偶发可排除）。

## Skipped 1 例（既有 @Disabled，登记在案）

- 类：`com.feige.v2.bootstrap.e2e.V2EventBackedE2EIT`（E2E 事件链路）— 用例 `consumedEventLandsInInbox`
- 域归属：**Agent B 域边界上的既有已知问题（W8-E2E-P0-8）**，非本次运行新引入，非环境干扰
- 根因（skip message 自带完整定位，未改动主代码）：出厂默认形态（无 ES，`feige.v2.search.enabled=false`）下，可索引内容发布的 `search.indexUpsert` 原件会落死信——`SearchIndexMirrorHandler#onIndexUpsert` 是该类四个入口中唯一缺 `portReachable()` 守卫的（兄弟三处均有）；`SearchUnavailableException` 落入 InboxConsumerTemplate 兜底 RETRY → nack(requeue)，而 broker 侧 `feige.v2.search.queue` 配了 `x-delivery-limit=3`，到数后原件直接进 `feige.v2.search.dlq`，Inbox 预算（缺省 5）永远走不到，`dead_letter_event` 台账无行 → 现有重放入口按 deadLetterId 查表查不到，该类原件无法重放。修复口径：①给 onIndexUpsert 补守卫；②broker 限额与 Inbox 预算不同源问题归 W3/W5 定口径。测试以 @Disabled 登记，修复后删除注解即成常驻回归。

## 环境噪音（非失败）

- 日志含 8063 行 `SimpleMessageListenerContainer - Consumer raised exception ... Connection refused` WARN（另有个位数 MySQL Connection refused 堆栈），自 23:49:38（首个 E2E 管理端类启动后）持续到收尾。判定：某个早先启动的应用上下文遗留的 AMQP 消费线程在一个已不可达的 broker 地址上周期性重连（WARN 级，`processing can restart`），跨类持续但不影响任何断言；全部 46 类结果均为绿。若要消除噪音，可在 E2E 上下文关闭未绑定动态端口的 listener 容器（改进项，非缺陷）。

## 按口径分类统计

| 分类 | 数量 | 说明 |
|---|---|---|
| Agent B 域失败 | **0** | 事件传输（confirm/退回/DLX/重放）、外部适配器（ES/S3/ClamAV/Redis）、搜索降级守卫全部通过 |
| 其他域失败 | 0 | money/commerce/social/content/identity/admin/web/security/db-rehearsal/load 全部通过 |
| 环境/并行干扰失败 | 0 | 无容器启动失败、无端口占用、无在途文件编译错误；仅上述 WARN 噪音 |
| 既有 @Disabled（skip） | 1 | W8-E2E-P0-8（事件链路 × ES 降级交界，Agent B 域相关，已在案） |

## 结论

feige-bootstrap 全量集成测试（46 类 / 231 例）BUILD SUCCESS，**Agent B 域（事件传输、外部能力适配器、生产能力矩阵守卫的 IT 覆盖面）零失败**。唯一 skip 为登记在案的既有 @Disabled（W8-E2E-P0-8），根因与修复口径已在 skip message 中固化。
