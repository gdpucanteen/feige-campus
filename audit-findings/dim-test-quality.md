# 维度审计：测试"数量背后的质量"与真实覆盖缺口

- 审计对象：`server/`（feige-common / feige-service / feige-web）、`apps/mini-program`、`apps/admin`
- 审计日期：2026-09-10（只读审计，本文件为唯一产出）
- 方法：全量类名 vs 测试语料交叉比对（522 个 main 类 × 342 个测试类）+ 18 个测试类逐行抽读 + 定量扫描（断言密度/spy 桩/反射注入/openMocks 泄漏）+ 前端 6 个 spec 抽读

---

## A. 零覆盖清单（main 类在 src/test 中零引用）

扫描口径：对 feige-service/feige-web 全部 522 个 main 类，在三个模块全部测试源码中 grep `\bClassName\b`（词边界，排除 `AdminSensitiveWordController` 之类前缀误命中）。共 44 个真实类（另 10 个 package-info）零引用。

### A1. 行为类（Service/Controller/Task）零引用 —— 仅 3 个，按业务重要性排序

| # | 类 | 位置 | 业务重要性 | 说明 |
|---|---|---|---|---|
| 1 | `PaymentScheduledTasks` | feige-service/domain/payment/task/ | **P0 资金** | 3 个 @Scheduled 资金任务全部无直接测试：补偿重放(`paymentRetryCompensations`)、跑腿履约对账(`paymentErrandReconcile`)、超时关单(`paymentCloseExpired`)。测试语料中唯一"引用"是 SecondhandServiceP0EnhancementTest.java:325 的一句**注释**。底层方法（refundWithOrderNum/retryFulfillOrder）有测试，但调度入口的批量循环/异常不中断/分页推进逻辑零覆盖 |
| 2 | `UserScheduledTasks` | feige-service/domain/user/task/ | **P1** | VIP 过期(`expireAllExpiredVips`)与**账号删除处理**(`processPendingDeletions`，合规敏感)零测试引用 |
| 3 | `SensitiveWordController` | feige-web/controller/ | P2 | 用户侧 `/sensitive-word/list`（发帖敏感词提示依赖）零引用；管理端孪生 `AdminSensitiveWordController` 仅在 AdminLowCoverageControllersTest 中被 3 个用例带过 |

### A2. 实体/DTO 零引用（17 个代表性，按域重要性排序）

测试从不构造这些对象 = 对应链路只能靠 mock mapper 返回值间接覆盖，实体字段语义（如枚举取值、金额精度）无任何用例锚定：

`SecondhandOrder`（trade）、`UserOrder`（trade）、`TaskChat`（errand）、`SecondHandRider`（trade）、`GroupMember`（social）、`PartyChatLog`（social）、`AITokenChangeRecord`、`AISearchRecord`、`AIAgentRecord`、`RagUploadLog`、`RagSchoolConfig`、`CozeDataset`、`CozeDocument`、`UserRecord`/`LoginStatistics`（user 统计）、`SubscriptionCount`(+Mapper)、`SchoolCampus`/`SchoolInfo`、`ShortUrl`，以及长尾 DTO（`SecondhandPublishDTO`、`UserPhone`、`UserTag`、`UserContent`、`UserAdv`、`UserSecondHand`、`UserInfoCard`、`Mark`、`FocusBan`、`Cate`、`ScoredContent`、`CrossSchoolContent`、`AdvSignUp`、`VoteResult`、`SearchRecord`、`FocusSearchRecord`、`CommentKeyWord`、`ContentKeyWord`、`ApiVersion`）。

### A3. 特别发现（零引用扫描的副产品）

- **死实体**：`domain/trade/entity/SecondhandOrder.java` 在 main 全仓（含自身文件外）**零引用**——二手"订单"实体定义后从未接线，二手交易实际全部寄生在 `Secondhand` 实体的 order* 字段上。测试零引用与生产零引用一致。
- **幽灵文档**：AGENTS.md 提到的 `saga/`(SagaOrchestrator, ErrandOrderSaga) 与 `ShardingDataConsistencyChecker` 中，前者在 main 已不存在（文档过时）；后者有测试（ShardingDataConsistencyCheckerTest，7 处引用）。
- feige-service/src/test 目录混入 **14 个已编译 .class 文件**（如 `SecondhandServiceDeepCoverageTest.class`），存在"源码已删、旧字节码仍在"的漂移风险（见 E6）。

**结论**：`Coverage2Test/GapBatchTest/UncoveredServiceTest` 系列把"类被引用"做到了极致（424 个无同名测试的类中 423 个被间接引用），行为类真零覆盖只剩 3 个定时任务/控制器；真正的缺口在 A2 实体语义层与 A1 的调度入口层。

---

## B. 断言质量抽检（18 个测试类细读 + 全量定量）

### B1. 全量定量

| 指标 | 数值 | 占比/说明 |
|---|---|---|
| 测试文件（service+web） | 320 | 另 feige-common 22 |
| 含 @Test 但无任何 JUnit 断言的文件 | 15 | 4.7%（其中 BoundedContextArchitectureTest 为 ArchUnit `rule.check()`，属断言误判，实际 14 个 ≈ 4.4%） |
| 仅以 `assertNotNull` 为唯一断言形式的文件 | 3 | BusinessMetricsCoverage2Test / ShedLockConfigCoverageTest / AsyncConfigCoverageTest(前半) |
| 以 `Mockito.spy(SUT)` 部分打桩被测类的文件 | 69 | 21.6% |
| 其中通过 `doReturn(...).when(service).X()` 直接桩掉 SUT 方法的文件 | 35 | 10.9%（含桩掉资金方法，见 C） |
| `verify(mapper).update(isNull(), any())` 包装器盲断言 | 64 处 / ~30 文件 | CAS 语义完全未校验 |
| `MockitoAnnotations.openMocks(this)` 且从不 close | 54 文件 | 见 E2 |
| 断言总量 : verify 总量 | 7469 : 1913 | 总体断言密度健康（3.9:1） |
| ArgumentCaptor 使用文件 | 27 | 捕获实参的正确手法存在但覆盖面低 |
| InOrder 时序断言 | 0 | 无 |

### B2. 分类统计（18 个抽检样本归入四类，一类可重复计入）

- a) 无断言/仅 verify：4/18（22%）—— InterfaceDefaultsCoverageTest、UserRatingServiceCoverage2Test(第2用例)、EsIndexConsumerCoverage2Test/DeadLetterConsumerPaymentRetryTest 属"交互契约型 verify"，对 MQ 消费者语义上是正确断言，不算缺陷
- b) catch 后吞断言：1/18（6%）—— AIContentModerationServiceCoverageTest 多个"异常被吞"分支以"调用后无动作"收尾
- c) 断言过弱（nonNull/exists/Same 级）：6/18（33%）
- d) mock 掉被测逻辑本身（spy 桩 SUT）：3/18（17%）

### B3. 最严重 10 例

| # | 文件 | 问题 |
|---|---|---|
| 1 | feige-service/.../BusinessMetricsCoverage2Test.java | `initRegistersAllCounters` 调 30+ 指标方法后唯一断言是 `assertNotNull(metrics)`——对刚构造的对象**恒真**；`incrementMethods_withParams` 整个方法 0 断言。名为"RegistersAllCounters"实为零校验 |
| 2 | feige-service/.../OperationManagementServiceImplCoverage2Test.java:49-63 | 用例名 `adminUpdateAdv_setsAllProvidedFields`，断言只有 `verify(mapper).update(isNull(), any(Wrapper))`——字段是否写入 Wrapper 完全未验，实现若一个字段都不 set 测试照样绿；`adminCreateAdv_defaultsAndKeepsExplicit` 同样不验默认值 |
| 3 | feige-service/.../ShedLockConfigCoverageTest.java | 全文件 1 个断言 `assertNotNull(provider)`，LockProvider 的 Redis 绑定语义零验证 |
| 4 | feige-web/.../WalletControllerIntegrationTest.java | 注释声称"覆盖余额/提现/流水/管理员调整/收益排行"，实际 5 个用例全部只断言未认证 401；**资金接口的认证后授权（含管理员 adjust 的角色控制）零覆盖**，注释过度承诺 |
| 5 | feige-service/.../InterfaceDefaultsCoverageTest.java | `mock(LotteryService, CALLS_REAL_METHODS)` + 纯 verify 委托——测试的是"接口 default 方法转发到重载"，JaCoCo 填充器；重载消失即碎，无业务价值 |
| 6 | feige-web/.../ContentControllerIntegrationTest.java | 9 用例中 7 个仅 `status().isUnauthorized()`；4 个业务 Service 全部 @MockBean，"集成"只覆盖到 Security 过滤链 + 控制器路由，业务分支为零；另 3 个 200 用例不验响应体 |
| 7 | feige-service/.../AIContentModerationServiceCoverageTest.java:60-63,75-83,90-94,105-107 | 每个"异常被吞"分支都以裸调用收尾（doThrow 后再调一次 service 即结束），既不断言后续降级动作也不断言异常类型，若吞异常范围扩大（如把推送也吞掉）测试不报警 |
| 8 | feige-service/.../UserRatingServiceCoverage2Test.java:44-47 | `incrementLikeCount` 与 `decrementLikeCount` 共用同一 stub/verify(`times(2)`)，两者实现互换（+/- 调换）测试仍绿；wrapper 内容盲区 |
| 9 | feige-service/.../BusinessMetricsCoverage2Test + feige-web/.../AsyncConfigCoverageTest.java:12-17 | `taskExecutor_and_ioExecutor` 只 assertNotNull 线程池对象——核心线程数/拒绝策略/名称前缀未验（同文件第二个用例质量正常） |
| 10 | apps/mini-program/src/services/api/index.spec.ts | barrel 导出测试：38 个导出逐个 `toBeDefined()`——只证明"符号存在"，不证明可用；属覆盖率导向的最弱断言形态（前端样本，并入本表供对照） |

**好的对照样本**（说明低质量不是普遍现象）：`SignUpServiceUnitTest`（核销码格式正则断言、防自签三分支）、`PartyRefundGuardAndAutoRefundTest`、`SecondhandDeliveryTest`、`SecondhandServiceEscrowTest`、`AIChatSessionServiceImplTest`、`PaymentServiceCoverage3Test`（返回值全路径断言）。

---

## C. 测试与实现耦合过紧（10 例 + 原则）

这类测试"重构即碎"或相反——**包装器盲区使其"怎么改实现都绿"**，两种形态都算耦合失调：

1. **OperationManagementServiceImplCoverage2Test.java:52,62,80** — `verify(advertisementMapper).update(isNull(), any(Wrapper.class))`：对 Wrapper 内容零断言。实现改 set 字段、改 WHERE 条件均不碎也不报警 → 假安全。
2. **PaymentServiceDeepCoverageTest.java:218,259,287** — 同款 `verify(mapper).update(isNull(), any())` 用于"CAS 状态回写"验证（BUG-1/BUG-4 回归测试），但 CAS 的 WHERE 条件（PENDING→PAID 状态机）不在断言内，防回归能力名不副实。
3. **PartyRefundGuardAndAutoRefundTest.java:240** — `verify(valueOps).setIfAbsent(eq("pay:create:PARTY:p1:u"), eq("1"), eq(Duration.ofSeconds(30)))`：Redis key 字符串格式 + 精确 TTL 30s 硬编码进测试，调 TTL 运维参数即碎（key 前缀应收敛为常量或只断言"加锁被尝试"）。
4. **AIContentModerationServiceCoverageTest.java:71-72** — `verify(listOps).leftPush("feige:review:manual:queue","c1")` + `verify(listOps).trim(..., 0, 9999)`：队列名与批量上限魔数双重硬编码。
5. **SecondhandServiceEscrowTest.java:227,230** — `verify(values).increment(contains("favcount"), eq(1L))`：key 片段 contains 匹配，改名 favcount→favorite_count 即碎。
6. **PaymentServiceCoverage3Test.java:287,320** — `doReturn(1).when(service).refundWithOrderNum(...)`：在退款测试里把另一个**资金方法** spy 桩掉，refundByTianQue→微信降级链路的真实衔接从未被联测；`createPayment` 同款（:125）。
7. **PageTemplateServiceCoverage3Test.java:86-162** — `doReturn(page).when(service).getPageById(1L, 0)` 连续 6 处：SUT 公有方法被当作内部依赖桩掉，方法内部重组（合并查询）即碎。
8. **VoteServiceCoverageTest.java:77-185** — `doReturn(...).when(service).getVotesByContentId/getById/save`：对 SUT 的 MP 框架方法全套打桩，实体加载语义被架空（同类手法全仓 61 处 `when(service/getOne)`、35 个文件）。
9. **ReflectionTestUtils.setField(service, "baseMapper", mapper)** — 全仓 **703 处 / 144 文件**：依赖私有字段名字符串注入（MybatisPlusTestBase 的 TableInfo 缓存方案使然）。字段更名或改构造器注入，144 个文件同时碎。另有 `setField(service, "partyService", ...)` 等业务字段同病（PartyRefundGuardAndAutoRefundTest.java:88、SecondhandServiceEscrowTest.java:70-72）。
10. **EsIndexConsumerCoverage2Test.java:48-109** — `verify(channel).basicAck(1L, false)` / `basicNack(3L, false, false)`：投递标签字面量(1L/2L/3L)与测试脚手架强耦合，消息接收顺序一变全碎（对 MQ 用"ack/nack 交互"断言本身正确，但应配 anyLong() 或 ArgumentCaptor）。

**原则建议**：
- (1) 对 Lambda Wrapper 的断言要么升级为 ArgumentCaptor 捕获后断言 `getSqlSet()`/条件关键列，要么把"状态机迁移"下沉到 H2 集成测试用真实 SQL 验证（现有 INTEGRATION_TEST 通道正好闲置，见 E3）；
- (2) spy 桩 SUT 只允许用于"外部网关"边界（HTTP/微信 SDK），禁止桩资金方法与同级业务方法；
- (3) Redis key/队列名/路由 key 一律引用生产常量类（若无常量则先提取），测试不再出现字面量 key；
- (4) 用构造器注入替代 setField（MP baseMapper 例外可集中到基类 helper），把 703 处散点收敛成一处。

---

## C2. 重复/矛盾测试

- **矛盾：未发现。** 同一行为跨类的期望值抽查（withdraw 限额/错误码、SIGNUP 退款放行、requestRefund 状态门槛）口径一致；`WalletServiceImpl:122` 的"单次 10000 元"与 `WalletServiceUnitTest:118` 的 `ErrorCode.WITHDRAW_LIMIT` 断言一致。
- **重复：显著。** 同一方法被 3~4 个测试类覆盖且桩位相同：withdraw 散布在 WalletServiceUnitTest / WalletServiceImplCoverage2Test / WalletServiceAdditionalCoverageTest / WalletServiceDeepCoverageTest；`refundWithOrderNum` 被 13 个测试类引用；ContentService 一个实现挂 6 个测试类（UnitTest/BranchCoverage/DeepCoverage/Coverage2/RedisSyncDeep/ControllerModeration）。模板化同名方法（`notFound_throwsException` 等在 6 个 UnitTest 重复出现）属形状重复，各测不同服务，无冲突但维护成本高。
- **风险**：重复桩位一旦行为变更需要同步改 3~4 处，漏改一处即出现"同方法两类测试一绿一红"的假矛盾——建议每方法指定唯一"归属测试类"，其余降级为 @Disabled-able 冒烟或删除。

---

## D. 关键路径覆盖核对表（资金/安全）

| # | 关键路径 | 结论 | 直接测试类（证据） |
|---|---|---|---|
| 1 | 组局退款守卫（已入局禁自助退款防白嫖） | **有** | `PartyRefundGuardAndAutoRefundTest.partyRefundRejectedWhenAlreadyJoined`（断言"已加入组局/退款申诉"文案 + never 渠道退款）、`partyRefundAllowedWhenNotJoinedYet`（竞态放行） |
| 2 | 核销码（报名签发/组织者核销/防自签） | **有（质量高）** | `SignUpServiceUnitTest`：签发 6 位码正则断言(:236-238)、本人持本人码也拒绝(:446-452)、组织者 verifyByCode 专用段(:491+) |
| 3 | AI 会话越权（403 归属校验） | **有** | `AIChatSessionServiceImplTest.getOwnedSession_ownership`(:122-150)、`listMessages_ownershipAndOrder`、`deleteSession_ownership`（越权 403 + 不触发查询断言） |
| 4 | escrow=4 仲裁通道（用户禁退/管理放行） | **有** | `PaymentServiceUnitTest`(:152-199)：2 参用户通道对 escrow=4 拒绝、3 参管理通道放行；`SecondhandServiceP0EnhancementTest`(:236-316)：requestArbitration 3→4 CAS + adminForceRefund 消费仲裁态；`SecondhandServiceDeepCoverageTest`(:128-137) adminForce* 双出口 |
| 5 | PARTY 回调退款（履约满员/关闭自动原路退） | **有** | `PartyRefundGuardAndAutoRefundTest` V5-R1-3 段(:156-208)：渠道退款发起、失败落 PARTY_REFUND_MANUAL 补偿、幂等重投不退款；辅以 `PartyPaymentFulfillmentTest`(:167-206) 履约吞业务异常分支 |
| 6 | 二手发货单号（权限/状态/CAS/幂等） | **有（质量高）** | `SecondhandDeliveryTest`：非卖家拒绝、64 字符边界、同单号幂等不发 UPDATE(:94-100)、CAS 未命中拒绝(:102-115)、托管中允许更正(:117-125) |

**总评**：6/6 均有直接测试且多为专项回归测试（带 V3/V4/V5 复审编号），资金安全主路径的"测试存在性"没有缺口；缺口在于这些测试大量依赖 `verify(mapper).update(isNull(), any())`（见 C2），CAS 条件本身未被断言——"有测试"与"测得住"之间仍有距离。唯一例外是**调度入口层**（A1-1）：上述退款/对账逻辑的单方法有测试，但 `PaymentScheduledTasks` 的定时批量编排零覆盖。

---

## E. 测试基建风险（5 例）

1. **两个基类生命周期策略互相矛盾**：`MybatisPlusTestBase` 使用 `@TestInstance(PER_CLASS)` + `private static boolean initialized` 双检锁，被 **121 个测试类**继承；而 `AdminTestBase` 注释明确写着"不使用 PER_CLASS，因为会导致 Mockito @Mock 字段跨测试方法复用不重置，造成 stub 泄漏与状态污染"。同一个仓库两套互斥的结论并存——PER_CLASS 侧 @Mock 每类只初始化一次，A 用例的 `when(...)` 残留会渗入 B 用例（多数用例靠 @BeforeEach 全量重打桩 + LENIENT 掩盖了这个问题，一旦某个用例不重打桩即出现顺序依赖）。建议统一为 AdminTestBase 方案（static @BeforeAll + 每类独立 mock）。
2. **`MockitoAnnotations.openMocks(this)` 从不 close：54 个文件**。与 MockitoExtension 混用两种初始化风格，前者泄漏 mocks 且失去 strict-stubs 检查（多余/漏打的 stub 不再报警），正是 B 类弱断言的温床。
3. **真正的 DB 级测试默认不跑**：`ErrandOrderServiceIntegrationTest`、`ScoreRecordServiceIntegrationTest`、`UserServiceTest` 标注 `@EnabledIfEnvironmentVariable(named="INTEGRATION_TEST", matches="true")` 且注释自认"CI 默认跳过"——全仓唯一的 H2 状态机链路验证（发布→支付→接单→完成/申诉）在默认门禁中是空转的，C 节要求的"CAS 迁移下沉真实 SQL"目前没有常开载体。
4. **@SpringBootTest 伪集成**：6 个 @SpringBootTest 中 `ContentControllerIntegrationTest`/`WalletControllerIntegrationTest` 把业务 Service 全部 @MockBean（或干脆不 stub），上下文只用来验证 Security 过滤链；且各文件 @MockBean 组合不同会派生多个 Spring 上下文，拖慢构建且互相不可见。
5. **双注入拓扑**：二手测试先用 8 参构造器 `new SecondhandServiceImpl(...)` 再 `setField` 补 favoriteMapper/viewHistoryMapper（SecondhandServiceEscrowTest:68-72）——同一实现存在"构造器 8 参"与"构造器+2 字段"两种合法装配，生产若漏配 2 个新依赖，测试全绿。
6. **src/test 混入 14 个 .class 编译产物**（含内部类，如 `ErrandRiderServiceUnitTest$ToggleBanTests.class`）：仓库卫生问题，存在旧字节码被误用/漂移的隐患，应加入 .gitignore 并清除。

---

## F. 前端 spec 抽检（mini 3 + admin 3）

### apps/mini-program

| 样本 | 结论 |
|---|---|
| `src/components/PostCard-supplement.spec.ts` | **良好**。真实 mount + 渲染/事件断言（封面降级、+N 图片组、等级徽章、相对时间、watch 同步）；mock 只封 Taro/API 边界，无"mock 被测组件"问题 |
| `src/composables/useRequest.spec.ts` | **良好**。loading/error/data 状态迁移与错误传播断言充分；onUnmounted 以 importActual 保留真实 vue 仅 no-op 该钩子，手法干净 |
| `src/services/api/index.spec.ts` | **弱**。唯一用例是对 38 个 barrel 导出逐个 `toBeDefined()`——符号存在性冒烟，无行为断言 |
| （顺带）`src/utils/rsa*.spec.ts` | 多处以 `expect(typeof result).toBe('string')` 收尾——加密输出不可预测可以理解，但连"非空/长度/可解密回文"都没验，属弱断言惯性 |

### apps/admin

| 样本 | 结论 |
|---|---|
| `src/api/core.spec.ts` | **良好**。fetch 打在网络边界（正确缝位），token 存取直验 sessionStorage key、401 刷新队列可测——是共享请求层的合格契约测试 |
| `src/api/modules-coverage2.spec.ts` | **中性偏弱**。逐方法断言 `{url, method, params}`——本质是"把 modules.ts 复述一遍"的变更探测测试，与后端路由契约（check-api-route-sync）三重冗余；作为防误改锁可接受，但每次有意改路由要同步 3 处 |
| `src/components/components-mount.spec.ts` | **混合**。前两个用例断言完全相同（`find('.image-upload').exists()` 恒真式，modelValue 空/非空不可区分，:24-37）；后续上传成功/失败/uploading 状态切换断言扎实。非 mock 过度（组件本体真实执行） |

**前端总结**：未发现"mock 掉被测组件全部依赖后断言 mock"的恶性模式；问题集中在少数"恒真/toBeDefined 式"弱断言与 URL 复述型契约测试。

---

## 统计（末行）

main 类 522 个：零测试引用 44 个（行为类 3 / 实体 DTO 41），其中 P0 级缺口 `PaymentScheduledTasks`（3 个资金定时任务）；死实体 1 个（SecondhandOrder）。测试文件 320 个：无断言 14 个（4.4%）、assertNotNull-only 3 个、spy 桩 SUT 35 个（10.9%）、包装器盲 verify 64 处、反射注入 703 处/144 文件、openMocks 泄漏 54 个、默认跳过的 H2 集成测试 3 个、混入 .class 产物 14 个；断言:verify = 7469:1913。抽检 18 个后端测试类 + 6 个前端 spec：弱/无断言占比 22%（四类可重复口径 33% 过弱 / 17% 桩 SUT / 6% 吞断言）；资金/安全 6 条关键路径直接覆盖 6/6（但 CAS 条件断言普遍缺位、调度入口层 0 覆盖）；跨类矛盾测试 0 组、重复覆盖组 3 组（withdraw×4、refundWithOrderNum×13、ContentService×6）。
