# 肥哥校园系统 — Bug 修复并行执行文档

> **基于审查报告**: `肥哥校园系统_多维度深度审查报告.md`（132 项问题，18 项 P0）
> **执行人数**: 6 名工程师，并行执行
> **核心原则**: 每个源文件仅归属一名工程师，文件级互斥，零冲突
> **约束**: 不安排时间，只明确负责范围，高质量完成即可

---

## 一、分工总览

| 工程师 | 岗位定位 | 负责领域 | 独占文件数 | 负责 Bug 数 |
|--------|---------|---------|-----------|------------|
| **A** | 资金与支付链路工程师 | 支付/钱包/退款/骑手收益/积分/VIP | 18 个 | 22 项 |
| **B** | 安全架构加固工程师 | 网关/JWT/限流/CORS/认证/密码迁移 | 19 个 | 28 项 |
| **C** | MQ消息与AI审核工程师 | MQ消费者/AI审核/WebSocket/RAG/Coze | 24 个 | 25 项 |
| **D** | 社交与内容业务工程师 | 帖子/评论/组局/二手/抽奖/打卡/签到/评分/课程/教务 | 42 个 | 35 项 |
| **E** | 前端与小程序工程师 | Admin管理后台/小程序/PageBuilder/i18n | 全部前端文件 | 16 项 |
| **F** | 基础设施与部署工程师 | Docker/K8s/ShardingSphere/DB迁移/线程池/配置/用户服务 | 22 个 | 23 项 |

---

## 二、文件归属矩阵（冲突隔离的核心）

> **铁律: 以下表格中每个文件仅属于一名工程师。任何工程师不得修改不归属自己的文件。如需跨文件协作，走第三节"协调点"流程。**

### 工程师 A — 资金与支付链路

| 文件路径 | 对应 Bug ID |
|----------|-------------|
| `feige-service/.../payment/service/impl/PaymentServiceImpl.java` | SVC-001,002,003,004,005, ARCH-005 |
| `feige-service/.../payment/service/impl/WalletServiceImpl.java` | SVC-007,008,011 |
| `feige-service/.../payment/service/impl/PayRecordServiceImpl.java` | (支付记录辅助) |
| `feige-service/.../payment/service/impl/PayConfigServiceImpl.java` | (支付配置辅助) |
| `feige-service/.../errand/service/impl/ErrandOrderServiceImpl.java` | SVC-006,019 |
| `feige-service/.../errand/service/impl/ErrandRiderServiceImpl.java` | SVC-008 关联 |
| `feige-service/.../errand/service/impl/RiderBalanceRecordServiceImpl.java` | (骑手余额流水) |
| `feige-service/.../errand/service/impl/TaskOrderServiceImpl.java` | (任务订单) |
| `feige-service/.../social/service/impl/ScoreRecordServiceImpl.java` | SVC-010, INFRA-009 |
| `feige-service/.../social/service/impl/SignUpServiceImpl.java` | SVC-009 |
| `feige-service/.../user/service/impl/VipServiceImpl.java` | SVC-015,038,039, INFRA-015,043 |
| `feige-service/.../config/DynamicPayConfigManager.java` | (支付配置管理) |
| `feige-service/.../mq/PaymentCallbackConsumer.java` | INFRA-003,004 |
| `feige-web/.../controller/PaymentController.java` | (支付接口) |
| `feige-web/.../controller/WalletController.java` | FE-003 关联(后端侧) |
| `feige-web/.../controller/PayConfigController.java` | (支付配置接口) |
| `feige-web/.../controller/PayCallbackHelper.java` | (回调验签) |
| `feige-web/.../controller/ErrandController.java` | (跑腿接口) |

**A 的职责边界**: 从用户发起支付 → 微信回调 → 业务履约 → 退款 → 骑手收益 → 提现 → 积分变更 → VIP 激活，整条资金链路上所有 Service 实现和 Controller。

**A 需修复的 Bug 清单**:

| 优先级 | Bug ID | 问题 | 修复要点 |
|--------|--------|------|----------|
| P0 | SVC-007 | 提现失败不退回余额 | `handleTransferSuccess` 失败时 `addBalanceInternal` 退回余额 |
| P0 | SVC-005 | 支付履约失败无补偿 | `fulfillBusinessOrder` catch 块改为消息入 MQ 重试，不静默吞掉 |
| P0 | SVC-006 | 骑手打款失败无补偿 | `confirmFinish` 中 `addIncome` 失败后消息入补偿队列 |
| P0 | SVC-002 | 退款金额校验无原子保护 | 改用 CAS `compareAndUpdate` 原子校验累计退款额 |
| P0 | SVC-003 | 部分退款 refundNum 覆盖 | 新增 `refundNumList` 字段或使用 JSON 数组存储多次退款号 |
| P0 | SVC-009 | 报名计数双重回退 | 移除 catch 块中的手动 `atomicDecrementCount`，仅依赖事务回滚 |
| P0 | SVC-008 | 钱包 boolean 返回值 | 改用 `baseMapper.update()` 返回 `int` 影响行数判断并发冲突 |
| P0 | SVC-010 | 用户积分不更新 User 表 | `addScore` 末尾追加 `userMapper.update` 同步 `scores` 字段 |
| P0 | INFRA-003 | 积分操作绕过 ScoreRecordService | `PaymentCallbackConsumer` 改调 `scoreRecordService.addScore()` |
| P0 | INFRA-004 | 积分计算精度丢失 | `intValue()` 改为 `setScale(0, RoundingMode.DOWN).intValue()` 或用 long |
| P1 | SVC-001 | 金额 int 溢出 | `yuanToFen` 返回值改用 `long`，`amountParam.setTotal` 接受 long |
| P1 | SVC-011 | 余额流水记录不准 | 原子更新后直接用 CAS 返回的 `newBalance` 作为 `balanceAfter` |
| P1 | INFRA-009 | 积分 FOR UPDATE 性能 | 改用乐观锁 `version` 字段替代 `FOR UPDATE` |
| P1 | SVC-015 | VIP 并发重复激活 | `claimIfUnused` 改用 CAS `compareIfAbsent` |
| P2 | SVC-019 | 状态机绕过 | `updateErrandStatus` 加状态转换校验白名单 |
| P2 | SVC-038 | VIP 价格硬编码 | 改为从 `PayConfig` 表读取 |
| P2 | SVC-039 | 超额支付不退款 | `compareTo` 改为 `!= 0` 时退款差额 |
| P2 | ARCH-005 | 循环依赖 | 移除 `@Lazy`，改用 `ApplicationEventPublisher` 事件驱动（需与 C 协调事件定义） |

---

### 工程师 B — 安全架构加固

| 文件路径 | 对应 Bug ID |
|----------|-------------|
| `feige-web/.../config/SecurityConfig.java` | INFRA-020,049 |
| `feige-web/.../config/ProductionSecurityValidator.java` | INFRA-045 |
| `feige-web/.../security/JwtHandshakeInterceptor.java` | INFRA-006 |
| `feige-web/.../security/JwtBlacklistService.java` | INFRA-011,012 |
| `feige-web/.../security/JwtAuthenticationFilter.java` | INFRA-033 |
| `feige-web/.../security/RateLimitAspect.java` | INFRA-013 |
| `feige-web/.../security/JwtAuthenticationEntryPoint.java` | (认证入口) |
| `feige-web/.../security/MdcRequestFilter.java` | (日志链路) |
| `feige-gateway/.../filter/AuthGlobalFilter.java` | INFRA-016,017,018 |
| `feige-gateway/.../config/RateLimiterConfig.java` | INFRA-019 |
| `feige-gateway/src/main/resources/application.yml` | INFRA-005,039 |
| `feige-common/.../security/JwtUtils.java` | INFRA-025 |
| `feige-common/.../security/RsaUtils.java` | INFRA-026 |
| `feige-common/.../security/SecurityUtils.java` | INFRA-027 |
| `feige-common/.../utils/PasswordUtils.java` | COMPAT-001, INFRA-029 |
| `feige-common/.../exception/GlobalExceptionHandler.java` | INFRA-028,050 |
| `feige-web/.../controller/AuthController.java` | BUG-009, COMPAT-002,004, SEC-RISK-003 |
| `feige-web/.../controller/admin/AdminMonitorController.java` | BUG-002,003, COMPAT-003 |
| `feige-web/.../controller/admin/AdminDashboardController.java` | PERF-003 |

**B 的职责边界**: 从网关层到 Web 安全过滤链到 Common 安全工具类，整条安全认证链路上所有配置、过滤器、拦截器、工具类及认证相关 Controller。

**B 需修复的 Bug 清单**:

| 优先级 | Bug ID | 问题 | 修复要点 |
|--------|--------|------|----------|
| P0 | INFRA-005 | 网关 CORS `*` + credentials | `allowed-origin-patterns` 改为具体域名列表 |
| P0 | INFRA-006 | WebSocket Token URL 泄露 | 禁止 URL 参数传 Token，改为 STOMP CONNECT 帧或首条消息认证（需与 C 协调） |
| P0 | INFRA-049 | SecurityConfig 硬编码 URL | 新增 `@PublicApi` 注解标记公开接口，SecurityConfig 改为注解扫描 |
| P1 | INFRA-011 | 黑名单 Key 前缀不一致 | 统一使用 `CommonConstants.TOKEN_BLACKLIST_KEY` |
| P1 | INFRA-012 | 黑名单 TTL 不匹配 | TTL 改为从 `@Value("${jwt.refresh-expire}")` 动态读取 |
| P1 | INFRA-013 | 限流 fail-open | Redis 异常时改为 fail-close（拒绝请求）或降级为本地限流 |
| P1 | INFRA-016 | 路径遍历绕过 | 使用 `UriComponents` 规范化，处理 `%2e%2e` 编码 |
| P1 | INFRA-017 | 白名单 startsWith 过宽 | 改用精确匹配 `equals` 或正则 `^/api/v1/auth/(login|sms/send)$` |
| P1 | INFRA-018 | 网关不验证 JWT | 新增 `ReactiveJwtDecoder` 在网关层验证 Token |
| P1 | INFRA-019 | 限流信任 X-Forwarded-For | 从 `ServerHttpRequest.remoteAddress()` 获取真实 IP |
| P1 | INFRA-020 | WebSocket permitAll | 改为 `authenticated()`，由 C 的 STOMP 认证替代 |
| P1 | INFRA-025 | JWT 无 issuer/audience | Token 添加 `iss`/`aud`/`nbf` Claim |
| P1 | INFRA-027 | validateSecret 绕过 | 改用 `Environment.getActiveProfiles()` 获取 profile |
| P1 | INFRA-045 | 安全校验时机过晚 | 改为监听 `ApplicationPreparedEvent` |
| P2 | INFRA-026 | RSA 开发环境临时密钥 | 开发环境从文件加载固定密钥对 |
| P2 | INFRA-028 | 错误消息丢失 | 未知 code 保留原始 `message`，仅补充 `messageKey` |
| P2 | INFRA-029 | MD5 迁移截止期已过 | 确认 DB 无 MD5 密码后移除 `md5Hex()` 方法 |
| P2 | INFRA-033 | SecurityContext 清理过早 | `clearContext()` 移到 `finally` 块最后，或用 `DelegatingSecurityContextRunnable` |
| P2 | INFRA-050 | 日志噪音 | 网络超时等可预期异常降级为 WARN |
| P2 | BUG-002 | AI Token 统计未实现 | 接入 `AITokenService` 统计（需 C 提供 Service 接口） |
| P2 | BUG-003 | 缺少 @PreAuthorize | `migratePasswords()` 加 `@PreAuthorize("hasRole('ADMIN')")` |
| P2 | BUG-009 | 管理员登录逻辑冗余 | 合并两层 `userType` 检查为单条件 |
| P2 | COMPAT-001 | MD5 方法待移除 | 与 INFRA-029 一并处理 |
| P2 | COMPAT-002 | MD5 迁移逻辑 | 迁移完成后移除 |
| P2 | COMPAT-003 | 密码迁移工具接口 | 迁移完成后移除 |
| P2 | COMPAT-004 | MD5 import | 迁移完成后移除 |
| P2 | SEC-RISK-003 | 管理员白名单不灵活 | 改为 DB 表管理 `admin_user_ids` |
| P2 | PERF-003 | Dashboard 绕过 Service | `selectMaps` 下沉到 Service 层 |

---

### 工程师 C — MQ消息与AI审核

| 文件路径 | 对应 Bug ID |
|----------|-------------|
| `feige-service/.../mq/RabbitMQConfig.java` | INFRA-046 |
| `feige-service/.../mq/NotificationConsumer.java` | INFRA-040 |
| `feige-service/.../mq/EsIndexConsumer.java` | INFRA-041 |
| `feige-service/.../mq/MessageProducer.java` | (消息生产者) |
| `feige-service/.../mq/NotificationMessage.java` | (消息实体) |
| `feige-service/.../ai/AIContentModerationService.java` | INFRA-001,002 |
| `feige-service/.../content/service/WeChatContentModerationService.java` | INFRA-053,057 |
| `feige-service/.../ai/service/impl/CozeServiceImpl.java` | INFRA-058 |
| `feige-service/.../ai/service/impl/EsSearchServiceImpl.java` | (ES搜索) |
| `feige-service/.../ai/service/impl/AITokenServiceImpl.java` | (AI积分) |
| `feige-service/.../ai/service/impl/ExamineQuestionServiceImpl.java` | (考试题) |
| `feige-service/.../social/service/impl/WeChatSubscribeServiceImpl.java` | INFRA-055,059 |
| `feige-service/.../social/service/impl/WeChatWorkServiceImpl.java` | (企业微信) |
| `feige-common/.../event/DomainEventPublisher.java` | INFRA-032 |
| `feige-common/.../event/DomainEvent.java` | (事件基类) |
| `feige-common/.../event/ContentPublishedEvent.java` | (事件定义) |
| `feige-common/.../event/PaymentCompletedEvent.java` | (事件定义) |
| `feige-common/.../event/ErrandOrderCreatedEvent.java` | (事件定义) |
| `feige-common/.../event/UserRegisteredEvent.java` | (事件定义) |
| `feige-web/.../ws/ChatWebSocketHandler.java` | INFRA-021,034,047 |
| `feige-web/.../ws/WebSocketSessionRegistry.java` | INFRA-022,048 |
| `feige-web/.../ws/WebSocketEventListener.java` | INFRA-061 |
| `feige-web/.../ws/WebSocketPushService.java` | (推送服务) |
| `feige-web/.../ws/WebSocketMessage.java` | (消息定义) |
| `feige-web/.../ws/WebSocketHealthIndicator.java` | (健康检查) |
| `feige-web/.../ws/RemindWebSocketHandler.java` | (提醒WebSocket) |
| `feige-web/.../controller/RagController.java` | PERF-001,004, BUG-008 |
| `feige-web/.../controller/AIController.java` | PERF-002, TODO-002 |
| `feige-web/.../controller/OperationController.java` | INFRA-060, TODO-001 |
| `feige-web/.../controller/WeChatController.java` | INFRA-056 |

**C 的职责边界**: 从 MQ 消息生产/消费到 AI 内容审核到 WebSocket 实时推送到 RAG/Coze 集成，所有消息流、AI 服务、WebSocket 相关文件。

**C 需修复的 Bug 清单**:

| 优先级 | Bug ID | 问题 | 修复要点 |
|--------|--------|------|----------|
| P0 | INFRA-001 | AI 审核异常默认通过 | catch 块改为 `state = 2`（待人工审核），不默认通过 |
| P0 | INFRA-002 | 通知无法被消费 | `notifyUser()` 改为 `rabbitTemplate.convertAndSend` 到 `notification.queue` |
| P0 | INFRA-046 | MQ ack 模式错误 | `acknowledge-mode` 改为 `manual`，消费成功后 `channel.basicAck` |
| P1 | INFRA-021 | ObjectMapper 缺模块 | 注入 Spring Bean 或添加 `JavaTimeModule` |
| P1 | INFRA-022 | 实例 ID 碰撞 | 使用 `InetAddress.getLocalHost().getHostAddress()` + PID |
| P1 | INFRA-032 | 同步事件回滚 | 改用 `@TransactionalEventListener(phase = AFTER_COMMIT)` |
| P1 | INFRA-034 | Session Map 不一致 | 使用 `ConcurrentHashMap` 单一 Map，合并 `sessions` 和 `lastActiveTime` |
| P1 | INFRA-047 | 向拉黑用户发消息 | 校验 `blockRecordService.isBlocked(senderId, receiverId)` |
| P1 | INFRA-048 | 离线消息丢失 | 使用 Redis `LPUSH` + `LTRIM` 原子操作（Lua 脚本） |
| P1 | INFRA-053 | access_token 非线程安全 | `cachedAccessToken` 加 `volatile`，`getAccessToken()` 加 `synchronized` |
| P1 | PERF-001 | RestClient 未复用 | 创建 `@Bean RestClient sharedRestClient`，注入使用 |
| P1 | PERF-002 | SSE 线程池小 | 队列容量从 100 增至 500，或改用 `Deque` 无界队列 |
| P1 | PERF-004 | RAG 非真流式 | 改用 OkHttp `ResponseBody.source()` 逐行读取转发 |
| P2 | INFRA-039 | Actuator 信息泄露 | `management.endpoints.web.exposure.include` 移除 `gateway` |
| P2 | INFRA-040 | 潜在 NPE | `substring` 前加 `Objects.requireNonNull` |
| P2 | INFRA-041 | ES 错误处理不一致 | `doIndex()` 异常也 rethrow，统一由外层 `handleEsIndexMessage` 处理 |
| P2 | INFRA-055 | RestTemplate 未注入 | 改为 `@Bean` 注入 |
| P2 | INFRA-056 | RestTemplate 未注入 | 同上 |
| P2 | INFRA-057 | ObjectMapper + OkHttpClient | 改为 `@Bean` 注入 |
| P2 | INFRA-058 | ObjectMapper + OkHttpClient | 改为 `@Bean` 注入 |
| P2 | INFRA-059 | 模板 ID 硬编码 | 改为从 `application.yml` 或 DB 配置读取 |
| P2 | INFRA-060 | 订阅消息配额未实现 | 接入微信 `getTemplateQuota` API |
| P2 | INFRA-061 | WebSocket 通知未实现 | 实现 `handleContentPublished` 和 `handleErrandOrderCreated` 逻辑 |
| P2 | BUG-008 | RagController RestClient | 已包含在 PERF-001 中 |
| P2 | TODO-001 | 订阅消息次数查询 | 已包含在 INFRA-060 中 |
| P2 | TODO-002 | AI Agent 信息 | 返回实际的 Agent WebSocket 端点配置 |

---

### 工程师 D — 社交与内容业务逻辑

| 文件路径 | 对应 Bug ID |
|----------|-------------|
| `feige-service/.../social/service/impl/SocialFeatureServiceImpl.java` | SVC-026,027,028, INFRA-008 |
| `feige-service/.../social/service/impl/LotteryServiceImpl.java` | SVC-017,018 |
| `feige-service/.../social/service/impl/ClockInServiceImpl.java` | SVC-014,020 |
| `feige-service/.../social/service/impl/PartyServiceImpl.java` | SVC-023,024,040,041 |
| `feige-service/.../social/service/impl/ChatServiceImpl.java` | SVC-029 |
| `feige-service/.../social/service/impl/ActivityOwnerServiceImpl.java` | (活动主办方) |
| `feige-service/.../social/service/impl/CheckRecordServiceImpl.java` | (签到记录) |
| `feige-service/.../content/service/impl/ContentServiceImpl.java` | SVC-016,021 |
| `feige-service/.../content/service/impl/CommentServiceImpl.java` | SVC-032,033,034 |
| `feige-service/.../content/service/impl/VoteServiceImpl.java` | SVC-025 |
| `feige-service/.../content/service/impl/SearchServiceImpl.java` | (搜索服务) |
| `feige-service/.../content/service/impl/HotPostServiceImpl.java` | (热帖) |
| `feige-service/.../content/service/impl/PlateServiceImpl.java` | (板块) |
| `feige-service/.../content/service/impl/InformServiceImpl.java` | (举报) |
| `feige-service/.../content/service/impl/AdmireServiceImpl.java` | (点赞) |
| `feige-service/.../content/service/impl/BlockRecordServiceImpl.java` | (拉黑) |
| `feige-service/.../content/service/impl/BbsConfigServiceImpl.java` | (配置) |
| `feige-service/.../trade/service/impl/SecondhandServiceImpl.java` | SVC-022,042 |
| `feige-service/.../trade/service/impl/SecondHandChatServiceImpl.java` | (二手聊天) |
| `feige-service/.../trade/service/impl/ExchangeServiceImpl.java` | SVC-030,031, ARCH-006 |
| `feige-service/.../course/service/impl/EduSystemServiceImpl.java` | INFRA-010,037,044 |
| `feige-service/.../course/service/impl/CourseImportServiceImpl.java` | INFRA-035,036 |
| `feige-service/.../course/service/impl/CourseTableServiceImpl.java` | (课表) |
| `feige-service/.../operation/service/impl/PageTemplateServiceImpl.java` | INFRA-014,038 |
| `feige-service/.../operation/service/impl/RemindServiceImpl.java` | INFRA-042 |
| `feige-service/.../operation/service/impl/OperationManagementServiceImpl.java` | (运营管理) |
| `feige-service/.../operation/service/impl/PopupNoRemindServiceImpl.java` | (弹窗) |
| `feige-service/.../rating/service/impl/RatingServiceImpl.java` | (评分) |
| `feige-service/.../user/service/impl/FocusServiceImpl.java` | INFRA-007,024 |
| `feige-service/.../user/service/impl/SignServiceImpl.java` | INFRA-023 |
| `feige-service/.../user/service/impl/UserSchoolServiceImpl.java` | (用户学校) |
| `feige-service/.../user/service/impl/SchoolServiceImpl.java` | (学校) |
| `feige-service/.../user/service/impl/LoginRecordServiceImpl.java` | (登录记录) |
| `feige-service/.../user/service/impl/InfoCardServiceImpl.java` | (名片) |
| `feige-web/.../controller/ContentController.java` | DATA-002, PERF-005 |
| `feige-web/.../controller/CommentController.java` | (评论接口) |
| `feige-web/.../controller/PartyController.java` | BUG-005 |
| `feige-web/.../controller/SecondhandController.java` | BUG-006, DATA-001 |
| `feige-web/.../controller/ExchangeController.java` | (兑换接口) |
| `feige-web/.../controller/SocialFeatureController.java` | BUG-007 |
| `feige-web/.../controller/LotteryController.java` | BUG-001,011 |
| `feige-web/.../controller/ClockInController.java` | BUG-010 |
| `feige-web/.../controller/ActivityController.java` | BUG-012 |
| `feige-web/.../controller/SearchController.java` | SEC-RISK-005 |
| `feige-web/.../controller/ChatController.java` | (私信接口) |
| `feige-web/.../controller/SignController.java` | (签到接口) |
| `feige-web/.../controller/RatingController.java` | (评分接口) |
| `feige-web/.../controller/RewardController.java` | (悬赏接口) |
| `feige-web/.../controller/AdmireController.java` | (点赞接口) |
| `feige-web/.../controller/InformController.java` | (举报接口) |
| `feige-web/.../controller/AuxiliaryController.java` | (投票接口) |
| `feige-web/.../controller/PageBuilderController.java` | BUG-004 |
| `feige-web/.../controller/RemindController.java` | (提醒接口) |
| `feige-web/.../controller/PlateController.java` | (板块接口) |
| `feige-web/.../controller/ScoreRecordController.java` | (积分接口) |
| `feige-web/.../controller/EduSystemController.java` | (教务接口) |
| `feige-web/.../controller/CourseImportController.java` | (课表导入) |
| `feige-web/.../controller/ExamineQuestionController.java` | (考试题) |
| `feige-web/.../controller/SecondHandChatController.java` | (二手聊天) |
| `feige-web/.../controller/UserController.java` | (用户资料/关注) |
| `feige-web/.../controller/admin/AdminContentController.java` | (内容管理) |
| `feige-web/.../controller/admin/AdminErrandController.java` | (跑腿管理) |
| `feige-web/.../controller/admin/AdminLotteryController.java` | (抽奖管理) |
| `feige-web/.../controller/admin/AdminPaymentController.java` | (支付管理) |
| `feige-web/.../controller/admin/AdminRewardController.java` | (悬赏管理) |
| `feige-web/.../controller/admin/AdminSchoolController.java` | (学校管理) |
| `feige-web/.../controller/admin/AdminUserController.java` | (用户管理) |

**D 的职责边界**: 所有社交功能（盲盒/七日情侣/抽奖/打卡/组局/活动）、内容功能（帖子/评论/点赞/举报/搜索/板块）、交易功能（二手/兑换/悬赏）、课程功能（教务/课表导入/评分）、运营功能（PageBuilder/提醒）的 Service 实现和对应 Controller。

**D 需修复的 Bug 清单**:

| 优先级 | Bug ID | 问题 | 修复要点 |
|--------|--------|------|----------|
| P0 | INFRA-007 | unfollow 越权 | `unfollow()` 校验 `uid == SecurityUtils.getCurrentUserId()` |
| P0 | SEC-014 | schoolId=0 跨校泄露 | 所有 Service 的 schoolId 过滤改为 `> 0` 时才查询 |
| P1 | INFRA-008 | 七日情侣配对无 CAS | `sevenDayJudgeLikeState` 使用 CAS `insertIfAbsent` |
| P1 | SVC-014 | 打卡 dayIndex 并发 | `payClockIn` 中 `DuplicateKeyException` 改为优雅重试而非报错 |
| P1 | INFRA-010 | 教务会话不共享 | `sessionStore` 改为 Redis `Hash` 结构 |
| P1 | INFRA-014 | 删缓存/DB 顺序 | 改为先删 DB 再删缓存（`@TransactionalEventListener AFTER_COMMIT`） |
| P1 | INFRA-023 | 签到索引失效 | 改为 `sign_time >= CURDATE() AND sign_time < CURDATE() + INTERVAL 1 DAY` |
| P1 | INFRA-024 | 关注列表 N+1 | 改为 JOIN 查询或 `selectBatchIds` 批量 |
| P1 | SVC-017 | 抽奖不校验最低人数 | `drawLottery` 添加 `participants.size() >= minParticipants` 校验 |
| P1 | SVC-020 | 打卡待支付锁定 | 添加 30 分钟超时自动取消 state=0 记录的定时任务 |
| P1 | SVC-025 | 单选投票不限制 | `vote()` 校验 `isMultiple == 0` 时已投票则拒绝 |
| P2 | SVC-016 | 点赞限流阻断 | `toggleLike` 限流触发时返回友好提示而非异常 |
| P2 | SVC-021 | schoolId 过滤不一致 | 统一所有查询 `schoolId > 0` 时才过滤 |
| P2 | SVC-022 | 二手 schoolId 不检查 | `pageList` 添加 `schoolId > 0` 过滤 |
| P2 | SVC-023 | Service 空方法 | 实现 `getPartyDetail` 或移除接口定义 |
| P2 | SVC-024 | N+1 查询 | `myJoins` 改为先分页查 `PartyJoin` 再 `selectBatchIds` |
| P2 | SVC-026 | 性别匹配异常 | null/非二元性别时返回"无匹配"而非默认"男" |
| P2 | SVC-027 | XSS 过滤不一致 | 改用 Jsoup（与其他 Service 统一） |
| P2 | SVC-028 | 头图未 XSS 清洗 | `selectUserHeadImg` 经过 `sanitize` 函数 |
| P2 | SVC-029 | 私信无学校隔离 | 新增 `schoolId` 字段到 Chat 表和查询条件 |
| P2 | SVC-030 | 兑换无学校隔离 | `pageActiveItems` 添加 `schoolId` 过滤 |
| P2 | SVC-031 | 物理删除悬空引用 | 改为逻辑删除 `deleted = 1` |
| P2 | SVC-032 | Redis/DB 事务不一致 | Redis 操作移到 `@TransactionalEventListener AFTER_COMMIT` |
| P2 | SVC-033 | 字段覆盖 | `deleteComment` 改用 `LambdaUpdateWrapper` 只更新目标字段 |
| P2 | SVC-034 | 评论无频率限制 | 添加 `@RateLimit(key="user", limit=5, window=60)` |
| P2 | SVC-040 | 分类参数未使用 | `getKindList` 使用 `schoolId` 过滤 |
| P2 | SVC-041 | 死代码 | 移除 `countActiveJoins` |
| P2 | SVC-042 | Redis TTL 重置 | `incrementViewCount` 不重置 TTL |
| P2 | BUG-001 | 重复 import | 移除重复 `import RateLimit` |
| P2 | BUG-004 | 错误码不规范 | 改用 `ErrorCode.NOT_FOUND` |
| P2 | BUG-005 | 组局跨校 | `list()` 添加 JWT schoolId 校验 |
| P2 | BUG-006 | 二手跨校 | `list()` 添加 JWT schoolId 校验 |
| P2 | BUG-007 | 类型转换异常 | `getAttribute("schoolId")` 改为 `Integer.valueOf(String.valueOf(...))` |
| P2 | BUG-010 | appId 空字符串 | null 时直接传给 PaymentService 或使用默认 appId 常量 |
| P2 | BUG-011 | 抽奖无 DTO | 创建 `LotteryCreateDTO` + `@Valid` |
| P2 | BUG-012 | schoolId 默认值 | 默认值改为 `-1` |
| P2 | DATA-001 | NPE 风险 | schoolId 为 null 时抛 `BusinessException` |
| P2 | DATA-002 | 跨校风险 | 直接从 JWT 获取 schoolId，移除客户端参数 |
| P2 | PERF-005 | 冗余参数 | 移除客户端 schoolId 参数，统一从 JWT 获取 |
| P2 | INFRA-035 | Excel OOM | 改用 `XSSFReader` + SAX 流式解析 |
| P2 | INFRA-036 | 逐行查重 | 改为批量 `SELECT IN` 预加载 |
| P2 | INFRA-037 | 内存泄漏 | `cleanExpiredSessions` 改为 `@Scheduled` 定时任务 |
| P2 | INFRA-038 | Redis 缺字段 | 从 Redis 构造时补全所有字段 |
| P2 | INFRA-042 | 冗余查询 | 移除 `getById`，CAS 更新条件中直接校验 `userId` |
| P2 | INFRA-044 | PII 日志 | 移除 `username` 日志或脱敏 |
| P2 | ARCH-006 | 跨上下文访问 | 改用领域事件通知积分变更 |
| P2 | ARCH-007 | Redis+DB 事务 | 逐个修复涉及文件（CommentServiceImpl, PartyServiceImpl 等） |
| P2 | ARCH-008 | 公告复用表 | 新建独立 `announcement` 表 |
| P2 | ARCH-009 | 缺领域事件 | 关键操作后 `publish` 领域事件（需与 C 协调事件定义） |
| P2 | CODE-001~005 | 代码质量 | 逐个修复死代码/空方法/updateById |

---

### 工程师 E — 前端与小程序

| 文件路径 | 对应 Bug ID |
|----------|-------------|
| `apps/admin/src/router/index.ts` | FE-001,002,006 |
| `apps/admin/src/api/modules.ts` | FE-003,004,005 |
| `apps/admin/src/views/page-builder/registry/*` | PageBuilder 组件补齐 |
| `apps/admin/src/views/page-builder/editor.vue` | UX: 未保存提示 |
| `apps/admin/src/views/dashboard/index.vue` | (Dashboard) |
| `apps/admin/src/views/data/analysis.vue` | (数据分析) |
| `apps/admin/src/views/data/monitor.vue` | (监控) |
| `apps/admin/src/views/mini-program/decoration.vue` | (小程序装修) |
| `apps/admin/src/App.vue` | (ErrorBoundary) |
| `apps/admin/src/main.ts` | (全局错误处理) |
| `apps/mini-program/src/services/api/core.ts` | MP-001~006 |
| `apps/mini-program/src/services/api/ai.ts` | (AI API) |
| `apps/mini-program/src/pages/mine/index.vue` | (我的页面) |
| `apps/mini-program/src/pages/**` | (全部小程序页面) |
| `packages/i18n/src/locales/*.json` | I18N-002,003 |
| `packages/i18n/src/index.ts` | I18N-003 |
| `packages/ui/src/**` | (共享 UI 组件) |
| `packages/page-renderer-schema/src/**` | (Schema 定义) |
| `packages/shared-types/src/**` | (共享类型) |

**E 的职责边界**: 前端 Admin 全部路由、API 模块、视图组件、PageBuilder 组件注册表；小程序全部页面、API 核心层；共享包 i18n/ui/schema/types。不涉及任何后端 Java 文件。

**E 需修复的 Bug 清单**:

| 优先级 | Bug ID | 问题 | 修复要点 |
|--------|--------|------|----------|
| P1 | FE-001 | 无 404 路由 | 添加 `/:pathMatch(.*)*` 兜底路由 |
| P1 | FE-006 | super_admin 不存在 | `roles` 改为 `['admin']` |
| P2 | FE-002 | 路由无 schoolId 校验 | 路由守卫添加 `schoolId` 比对 |
| P2 | FE-003 | 金额在 URL | `withdraw` 改为 `POST body` 传参 |
| P2 | FE-004 | 公告复用 signup API | 新建独立 `announcementApi` |
| P2 | FE-005 | 缺 API 模块 | 补建 ClockIn/SocialFeature/ActivityOwner/CheckRecord API |
| P2 | MP-001 | BASE_URL 降级 localhost | 构建时强制校验 `TARO_APP_API` 环境变量 |
| P2 | MP-002 | 动态导入性能 | 缓存 `await import` 结果到模块级变量 |
| P2 | MP-003 | 缓存 TTL 不合理 | 按接口类型设置不同 TTL（plate: 300s, comment: 0s） |
| P2 | MP-004 | 上传超时短 | 文件上传请求单独设置 `timeout: 60000` |
| P2 | MP-005 | 缓存无限增长 | 改为 LRU 淘汰策略 |
| P2 | MP-006 | 无重试机制 | 网络错误自动重试 2 次 + 指数退避 |
| P2 | I18N-002 | locale 文件过大 | 按模块拆分 `content.json`/`user.json`/`trade.json` 等 |
| P2 | I18N-003 | 语言偏好丢失 | 登录时同步语言偏好到后端 user 配置 |
| P2 | I18N-004 | 日语机翻 | 标记需母语审校 |
| P2 | PM-UX | 骨架屏/错误边界/暗黑模式 | 全局 Skeleton 组件 + ErrorBoundary + 暗色主题 |
| P2 | PageBuilder | 20 个缺失组件 | 按优先级分三批补齐（见审查报告 §3.3） |
| P2 | Admin 路由 | 8 个缺失管理页面 | 补建打卡/盲盒/七日情侣/AI/课程/积分/钱包/日志管理路由 |

---

### 工程师 F — 基础设施与部署

| 文件路径 | 对应 Bug ID |
|----------|-------------|
| `docker/docker-compose.yml` | DEPLOY-001,004,007 |
| `docker/nginx/nginx.conf` | DEPLOY-006 |
| `docker/nginx/nginx-blue-green.conf` | (蓝绿配置) |
| `docker/monitoring/docker-compose.yml` | (监控) |
| `docker/monitoring/prometheus.yml` | (Prometheus) |
| `docker/monitoring/promtail-config.yml` | (Promtail) |
| `docker/mysql/init/*.sql` | DB-001,003 |
| `docker/backup.sh` | DEPLOY-004 |
| `docker/elasticsearch/*.json` | (ES配置) |
| `k8s/base/backend-configmap.yaml` | DEPLOY-002 |
| `k8s/base/backend-deployment.yaml` | DEPLOY-003 |
| `k8s/base/backend-secret.yaml` | DEPLOY-002 |
| `k8s/base/backend-hpa.yaml` | (HPA) |
| `k8s/base/ingress.yaml` | (Ingress) |
| `k8s/base/admin-deployment.yaml` | (Admin部署) |
| `k8s/base/namespace.yaml` | (命名空间) |
| `k8s/base/kustomization.yaml` | (Kustomize) |
| `k8s/middleware/*.yaml` | (中间件) |
| `k8s/overlays/production/*` | (生产) |
| `k8s/overlays/staging/*` | (预发) |
| `server/pom.xml` | (依赖管理) |
| `server/feige-service/pom.xml` | (依赖管理) |
| `server/feige-service/src/main/resources/application.yml` | DEPLOY-006 关联 |
| `server/feige-service/src/main/resources/application-sharding.yml` | SHARD-001,003,004 |
| `server/feige-web/src/main/java/com/feige/web/config/AsyncConfig.java` | INFRA-052 |
| `server/feige-web/src/main/java/com/feige/web/config/ShardingFlywayConfig.java` | INFRA-054 |
| `server/feige-web/src/main/java/com/feige/web/config/OssConfig.java` | SEC-RISK-004 |
| `server/feige-web/src/main/java/com/feige/web/config/I18nConfig.java` | I18N-001 |
| `server/feige-service/.../sharding/ShardingDataConsistencyChecker.java` | INFRA-062 |
| `server/feige-service/.../config/WeChatProperties.java` | (微信配置) |
| `server/feige-service/.../config/WeChatPayConfig.java` | (支付配置) |
| `server/feige-service/.../config/EduSystemProperties.java` | (教务配置) |
| `server/feige-service/.../config/MemoryCookieJar.java` | (Cookie) |
| `server/feige-service/.../user/service/impl/UserServiceImpl.java` | SVC-012,013,035,036,037, INFRA-051 |
| `server/feige-common/.../config/ImageUrlSerializer.java` | INFRA-030 |
| `server/feige-common/.../utils/MessageUtils.java` | INFRA-031 |
| `server/feige-common/.../constant/CommonConstants.java` | (常量统一) |
| `server/feige-common/.../config/I18nConfig.java` | I18N-001 |
| `server/feige-service/src/main/resources/templates/ServiceTemplate.java` | (模板) |
| `server/feige-service/docs/sql/pay_config.sql` | (SQL) |
| `docker-compose.blue-green-base.yml` | (蓝绿基础) |
| `docker-compose.blue.yml` | (蓝) |
| `docker-compose.green.yml` | (绿) |

**F 的职责边界**: Docker/K8s 部署配置、ShardingSphere 分片配置、数据库迁移脚本、线程池/异步配置、所有 `application.yml`/`pom.xml`、用户基础服务（登录/注册/SMS/微信对接）、常量定义、配置类。

**F 需修复的 Bug 清单**:

| 优先级 | Bug ID | 问题 | 修复要点 |
|--------|--------|------|----------|
| P0 | INFRA-051 | SMS 未接入生产 | 接入阿里云/腾讯云 SMS SDK，取消 `smsService.send` 注释 |
| P0 | SHARD-002 | Snowflake worker-id 碰撞 | K8s 部署时从 Pod 序号注入 `WORKER_ID` 环境变量 |
| P0 | PM-001 | 新用户空白首页 | 登录后 schoolId=0 时返回特殊状态码，前端引导选学校 |
| P1 | INFRA-054 | 分表 DDL 不自动执行 | 创建 `V_sharding_001__create_shard_tables.sql` 迁移脚本 |
| P1 | DEPLOY-003 | K8s 镜像 latest | 改为 `${IMAGE_TAG}` 确定版本号 |
| P1 | DB-002 | openId 无唯一约束 | 新增 Flyway V13 迁移脚本添加 `UNIQUE INDEX` |
| P1 | DB-004 | 无回滚脚本 | 为 V1~V12 每个迁移编写 `U{version}__rollback.sql` |
| P2 | DEPLOY-001 | RabbitMQ 管理界面暴露 | 生产环境移除 `15672` 端口映射 |
| P2 | DEPLOY-002 | RabbitMQ 用户硬编码 | `RABBITMQ_USER` 移入 `backend-secret.yaml` |
| P2 | DEPLOY-004 | 无备份策略 | `backup.sh` 添加 cron 定时调用（K8s CronJob） |
| P2 | DEPLOY-005 | 无 NetworkPolicy | 新增 `network-policy.yaml` 限制 Pod 间通信 |
| P2 | DEPLOY-006 | CSP unsafe-inline | 移除 `'unsafe-inline' 'unsafe-eval'`，改用 nonce |
| P2 | DEPLOY-007 | ES SSL 未启用 | `xpack.security.transport.ssl.enabled: true` |
| P2 | SHARD-001 | 数据库 useSSL=false | 改为 `useSSL=true&requireSSL=true` |
| P2 | SHARD-003 | 两套部署不兼容 | docker-compose 添加分库初始化脚本 |
| P2 | SHARD-004 | chat 分片列不匹配 | 修正 `from_uid` 为 Java 实体对应的 `senderId` 列名 |
| P2 | DB-001 | phoneHash 无回填 | V13 迁移脚本添加回填逻辑（从 phone 字段计算 hash） |
| P2 | DB-003 | 新业务表缺建表脚本 | V13 迁移脚本补齐 clock_in/lottery/blind_box 等表 |
| P2 | INFRA-030 | static 字段覆盖 | 改为实例字段 + `@Autowired` 注入 |
| P2 | INFRA-031 | static messageSource | 改为实例字段 + `@Autowired` 注入 |
| P2 | INFRA-062 | 一致性校验无开关 | 添加 `@ConditionalOnProperty(name = "sharding.consistency-check.enabled")` |
| P2 | SEC-RISK-004 | 文件上传 500MB | `max-file-size` 改为 `50MB` |
| P2 | I18N-001 | 业务数据未国际化 | 核心 DB 表增加 `name_en`/`name_zh_tw`/`name_ja` 字段 |
| P1 | SVC-012 | openId 无唯一约束 | F 的 Flyway V13 添加唯一索引 + `loginByWechat` 加 `try-catch DuplicateKeyException` |
| P2 | SVC-013 | IP 限频永不过期 | `increment` 后始终设置 `expire`（不检查 `ipCount == 0`） |
| P2 | SVC-035 | SecureRandom 性能 | 改为 `private static final SecureRandom` |
| P2 | SVC-037 | appSecret 忽略 appId | 实现从 School 表查询 `appId` 对应的 `appSecret` |
| P2 | MIG-003 | 旧系统未归档 | 归档或删除 `bbs-all-master` 目录 |
| P1 | INFRA-052 | ioExecutor 阻塞 Tomcat | I/O 线程池改用 `DiscardOldestPolicy` 或 `AbortPolicy` + 降级日志 |
| P1 | SVC-036 | 验证码时序攻击 | 改用 `MessageDigest.isEqual` 常量时间比较 |

---

## 三、跨工程师协调点

> 以下 5 个问题涉及多名工程师的文件，需按指定方式协调，避免冲突。

### 协调点 1: WebSocket 认证改造（B ↔ C）

| 项 | 说明 |
|----|------|
| **涉及 Bug** | INFRA-006（Token URL 泄露）、INFRA-020（permitAll 依赖拦截器） |
| **B 负责** | `SecurityConfig.java` + `JwtHandshakeInterceptor.java`: `/ws/**` 从 `permitAll()` 改为 `authenticated()`，Token 改为 STOMP CONNECT 帧或首条消息传递，禁止 URL 参数 |
| **C 负责** | `ChatWebSocketHandler.java`: 适配新的认证协议，从 STOMP CONNECT 帧或首条消息中提取 Token |
| **协调方式** | B 先定义新的认证协议格式并改 SecurityConfig + Interceptor，C 再适配 Handler。两人约定协议后各自实现 |

### 协调点 2: 支付→ClockIn 循环依赖（A ↔ D ↔ C）

| 项 | 说明 |
|----|------|
| **涉及 Bug** | ARCH-005（`PaymentServiceImpl` ↔ `ClockInService` 循环依赖） |
| **A 负责** | `PaymentServiceImpl.java`: 移除 `@Lazy ClockInService` 注入，改为发布 `ClockInPaymentEvent` |
| **C 负责** | `DomainEventPublisher.java` + 新事件类: 定义 `ClockInPaymentEvent` |
| **D 负责** | `ClockInServiceImpl.java`: 添加 `@EventListener` 监听 `ClockInPaymentEvent` 完成打卡确认 |
| **协调方式** | C 先定义事件类，A 改为发布事件，D 最后添加监听器 |

### 协调点 3: MQ 积分修复（A ↔ C）

| 项 | 说明 |
|----|------|
| **涉及 Bug** | INFRA-003（PaymentCallbackConsumer 绕过 ScoreRecordService） |
| **A 负责** | `PaymentCallbackConsumer.java`: 移除直接 Redis `increment`，改为调用 `scoreRecordService.addScore()` |
| **A 同时负责** | `ScoreRecordServiceImpl.java`: 确保 `addScore()` 接口签名满足 MQ 消费者的调用需求 |
| **C 负责** | `RabbitMQConfig.java`: 确保 `payment.callback.queue` 配置正确，ack 模式改为 manual |
| **协调方式** | A 和 C 各自修改自己的文件，无文件冲突。A 需确认 `ScoreRecordService` 接口不变 |

### 协调点 4: AI Token 统计接入（B ↔ C）

| 项 | 说明 |
|----|------|
| **涉及 Bug** | BUG-002（AI Token 统计返回硬编码 0） |
| **C 负责** | `AITokenServiceImpl.java`: 提供 `getStats()` 方法返回真实统计数据 |
| **B 负责** | `AdminMonitorController.java`: `getAITokenStats()` 调用 `aiTokenService.getStats()` 替代硬编码 |
| **协调方式** | C 先实现 `getStats()` 方法并定义返回 DTO，B 再调用 |

### 协调点 5: 安全配置注解化（B ↔ D）

| 项 | 说明 |
|----|------|
| **涉及 Bug** | INFRA-049（SecurityConfig 硬编码 30+ URL） |
| **B 负责** | `SecurityConfig.java`: 新增 `@PublicApi` 注解，改为注解扫描 |
| **D 负责** | D 名下的所有 Controller: 在需要公开的接口上添加 `@PublicApi` 注解 |
| **协调方式** | B 先定义 `@PublicApi` 注解并告知 D 使用方法，D 在自己的 Controller 上添加注解 |

---

## 四、冲突避免铁律

### 规则 1: 文件级互斥

**每个 `.java` / `.ts` / `.vue` / `.yml` 文件仅归属一名工程师。** 任何人不得修改不归属自己的文件。如发现需要修改他人文件，走第三节"协调点"流程。

### 规则 2: 公共依赖处理

以下文件是"公共依赖"，**所有人都可以读，但只有 F 可以写**：

| 公共文件 | 管理者 | 说明 |
|---------|--------|------|
| `server/pom.xml` | F | 如需新增依赖，向 F 提需求 |
| `server/feige-common/pom.xml` | F | 同上 |
| `server/feige-service/pom.xml` | F | 同上 |
| `server/feige-web/pom.xml` | F | 同上 |
| `application.yml` | F | 如需新增配置项，向 F 提需求 |
| `application-sharding.yml` | F | 同上 |
| `CommonConstants.java` | F | 如需新增常量，向 F 提需求 |
| `ErrorCode.java` | F | 如需新增错误码，向 F 提需求 |

### 规则 3: 新增文件归属

如修复过程中需要新增文件，按以下规则确定归属：

| 新文件类型 | 归属 | 示例 |
|-----------|------|------|
| 新 Controller | 看业务领域归属对应工程师 | D |
| 新 ServiceImpl | 看业务领域归属对应工程师 | A/D |
| 新 DTO / VO / Entity | 看业务领域归属对应工程师 | A/D |
| 新 Config 类 | F | HttpClientConfig.java |
| 新 Event 类 | C | ClockInPaymentEvent.java |
| 新 Annotation | B | @PublicApi.java |
| 新 Migration SQL | F | V13__xxx.sql |
| 新前端组件 | E | errand-list.vue |
| 新 K8s/Docker 文件 | F | network-policy.yaml |

### 规则 4: Git 分支策略

```
main
 ├── fix/eng-A-payment    (工程师 A 的分支)
 ├── fix/eng-B-security   (工程师 B 的分支)
 ├── fix/eng-C-mq-ai      (工程师 C 的分支)
 ├── fix/eng-D-business   (工程师 D 的分支)
 ├── fix/eng-E-frontend   (工程师 E 的分支)
 └── fix/eng-F-infra      (工程师 F 的分支)
```

- 每人一个独立分支，基于 `main` 创建
- **禁止交叉合并**（A 的分支不合并到 B 的分支）
- 各自分支自测通过后提 PR 合并到 `main`
- PR 审查时确认**无修改他人归属文件**

### 规则 5: 依赖顺序

以下修复存在依赖关系，被依赖方应优先完成接口定义：

| 被依赖方（先完成接口） | 依赖方（后调用接口） | 依赖内容 |
|----------------------|---------------------|---------|
| **C**: 定义 `ClockInPaymentEvent` | **A**: 发布事件 + **D**: 监听事件 | 事件类定义 |
| **C**: 实现 `AITokenService.getStats()` | **B**: 调用 `getStats()` | 方法签名 + 返回 DTO |
| **B**: 定义 `@PublicApi` 注解 | **D**: 在 Controller 上使用 | 注解定义 |
| **F**: 新增 Flyway V13 迁移脚本 | **A**: 依赖 `openId` 唯一约束 | DB 索引就绪 |
| **F**: 创建 `HttpClientConfig @Bean` | **C**: 注入使用（如 C 需要共享 Bean） | Bean 定义 |

> **注意**: 以上依赖仅涉及"接口定义"层面的先后，不影响各自并行开发。被依赖方先完成接口定义（30 分钟内），依赖方即可开始调用。

---

## 五、交付标准

### 5.1 代码质量标准

1. **每个 Bug 修复必须附带单元测试**（如该 Bug 所在模块有测试目录）
2. **不得引入新的 `System.out` / `printStackTrace` / `new Random()`**
3. **不得硬编码密码、密钥、Token**（所有密钥从环境变量或配置读取）
4. **`@Transactional` 方法中不得包含 Redis 操作**（改用 `@TransactionalEventListener`）
5. **资金相关操作必须使用 CAS 原子更新**（`baseMapper.update` 返回 `int` 判断）
6. **所有新增接口必须有 `@RateLimit` 或 `@PreAuthorize` 注解**

### 5.2 PR 提交标准

1. PR 标题格式: `[工程师X] 修复 Bug-XXX, Bug-XXX: 简述`
2. PR 描述必须包含:
   - 修复的 Bug ID 列表
   - 修改的文件列表（确认均在归属范围内）
   - 自测结果（单元测试通过 / 手动验证通过）
3. PR 中**不得包含他人归属文件的修改**

### 5.3 验收检查清单

- [ ] P0 级 Bug 全部修复并通过测试
- [ ] P1 级 Bug 全部修复并通过测试
- [ ] 无新增编译警告
- [ ] 无修改他人归属文件
- [ ] 新增依赖已在 `pom.xml` / `package.json` 中声明
- [ ] 新增配置项已在 `application.yml` 中声明并设置默认值

---

## 六、每人一句话岗位说明

> 以下为转告各工程师的岗位说明，可直接复制发送:

---

### 工程师 A

> **你是资金与支付链路工程师，负责从用户发起支付到微信回调到业务履约到退款到骑手收益到提现到积分变更到 VIP 激活这条完整资金链路上所有的 Service 实现和 Controller，确保 22 项资金相关 Bug（含 10 项 P0）全部高质量修复，重点保证退款不超额、提现失败必退余额、支付履约有补偿队列、积分变更走 ScoreRecordService 统一入口。**

---

### 工程师 B

> **你是安全架构加固工程师，负责从网关层到 Web 安全过滤链到 Common 安全工具类整条安全认证链路上所有的配置、过滤器、拦截器、工具类及认证相关 Controller，确保 28 项安全相关 Bug（含 3 项 P0）全部高质量修复，重点保证网关层验证 JWT、CORS 配置合规、路径遍历防护完整、限流不因 Redis 故障失效、WebSocket 认证不依赖 URL 参数。**

---

### 工程师 C

> **你是 MQ 消息与 AI 审核工程师，负责 RabbitMQ 消息生产消费、AI 内容审核降级策略、WebSocket 实时推送、RAG/Coze 流式集成以及所有 HTTP 客户端注入统一化，确保 25 项 MQ/AI/WebSocket 相关 Bug（含 3 项 P0）全部高质量修复，重点保证 AI 审核异常时默认人工审核而非通过、MQ 消费失败进死信队列、通知消息能被正确消费、RAG 聊天改为真流式转发。**

---

### 工程师 D

> **你是社交与内容业务工程师，负责帖子、评论、组局、二手交易、抽奖、打卡、签到、评分、教务系统等所有社交与内容业务逻辑的 Service 实现和对应 Controller，确保 35 项业务逻辑 Bug（含 2 项 P0）全部高质量修复，重点保证 unfollow 越权修复、所有接口 schoolId 校验统一、抽奖校验最低参与人数、评论加频率限制、Redis 与 DB 事务一致性。**

---

### 工程师 E

> **你是前端与小程序工程师，负责 Admin 管理后台全部路由/API 模块/视图组件、小程序全部页面/API 核心层、PageBuilder 组件注册表及共享包 i18n/ui/schema/types，确保 16 项前端相关 Bug 及 20 个缺失 PageBuilder 组件全部高质量完成，重点保证 404 路由兜底、金额参数走 POST Body、小程序 BASE_URL 构建时强制校验、PageBuilder 第一批 8 个核心业务组件优先交付。**

---

### 工程师 F

> **你是基础设施与部署工程师，负责 Docker/K8s 部署配置、ShardingSphere 分片配置、数据库迁移脚本、线程池/异步配置、所有 application.yml/pom.xml、用户基础服务（登录/注册/SMS/微信对接）及常量/配置类，确保 23 项基础设施相关 Bug（含 3 项 P0）全部高质量修复，重点保证 SMS 短信服务接入生产环境、K8s 镜像使用确定版本号、Snowflake worker-id 不碰撞、分表 DDL 自动化创建、openId 唯一索引落地。**