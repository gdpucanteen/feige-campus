# 肥哥校园系统 — 全量 Bug 审计与系统优化终极报告

> **审计日期**: 2026-08-09 ~ 2026-08-11
> **审计范围**: `feige-campus` 全量代码库（后端 5 模块 + 前端 Admin + 小程序 + 共享包 + Docker + K8s + Nginx）
> **审计方法**: 逐文件源码阅读 + 编译/构建验证 + 跨模块数据流追踪 + 架构模式分析
> **总 Bug 数**: **95 项**（原报告 77 项 + 深度补充 18 项）
> **约束**: 仅出具报告，不修改任何代码

---

## 目录

1. [审计总览与 Bug 统计](#1-审计总览与-bug-统计)
2. [新增深度发现（18 项）](#2-新增深度发现18-项)
3. [P0 阻断性问题清单（3 项）](#3-p0-阻断性问题清单3-项)
4. [P1 严重 Bug 清单（16 项）](#4-p1-严重-bug-清单16-项)
5. [P2 中等 Bug 清单（51 项）](#5-p2-中等-bug-清单51-项)
6. [P3 低优先级清单（25 项）](#6-p3-低优先级清单25-项)
7. [安全架构终审](#7-安全架构终审)
8. [并发与竞态终审](#8-并发与竞态终审)
9. [性能与架构终审](#9-性能与架构终审)
10. [MQ 与消息可靠性终审](#10-mq-与消息可靠性终审)
11. [Saga 分布式事务审查](#11-saga-分布式事务审查)
12. [统一修复执行计划](#12-统一修复执行计划)
13. [自动化门禁设计](#13-自动化门禁设计)
14. [综合评分与终局结论](#14-综合评分与终局结论)

---

## 1. 审计总览与 Bug 统计

### 1.1 Bug 严重级别分布

| 严重级别 | 原报告 | 深度补充 | 合计 | 说明 |
|----------|--------|----------|------|------|
| 🔴 P0 阻断性 | 3 | 0 | **3** | 后端编译 + 前端构建全部失败 |
| 🟡 P1 严重 | 13 | 3 | **16** | 安全漏洞 + 业务逻辑错误 + 数据一致性 |
| 🟠 P2 中等 | 39 | 12 | **51** | 功能缺陷 + 性能瓶颈 + 架构脆弱 |
| ⚪ P3 低优先级 | 22 | 3 | **25** | 代码规范 + 可维护性 + 文档 |
| **总计** | **77** | **18** | **95** | |

### 1.2 按模块分布

| 模块 | Bug 数 | 关键问题 |
|------|--------|----------|
| `feige-common` | 2 | RsaUtils 编译错误 |
| `feige-service` | 42 | 评论数不同步、Saga 无持久化、MQ 幂等降级、抽奖随机数 |
| `feige-web` | 25 | WebSocket CORS、Mass Assignment×4、RagController 无超时 |
| `feige-gateway` | 2 | 路由/白名单不匹配 |
| `apps/admin` | 12 | 构建失败、PageBuilder 20 组件未渲染、死代码 |
| `apps/mini-program` | 3 | 构建失败、i18n 语法 |
| `docker/k8s/nginx` | 4 | 无 IP 白名单、ShardingSphere 配置 |
| 跨模块/全局 | 5 | 缺少链路追踪、E2E 空壳、DTO 内嵌 |

### 1.3 深度补充审计覆盖范围

本次深度补充审计在原报告基础上，新增覆盖以下模块：

| 新覆盖模块 | 文件数 | 发现 Bug 数 |
|-----------|--------|------------|
| `saga/` Saga 分布式事务 | 4 | 2 |
| `mq/` 消息队列全量 | 7 | 3 |
| `sharding/` 分库分表 | 1 | 2 |
| `config/` 全量配置 | 5 | 3 |
| `controller/` 补充扫描 | 8 | 4 |
| `service/` 补充扫描 | 6 | 2 |
| `docker/` + `nginx/` | 4 | 2 |

---

## 2. 新增深度发现（18 项）

### 2.1 P1 新增（3 项）

#### BUG-P1-14: SecondHandChatController Mass Assignment

| 属性 | 值 |
|------|-----|
| **位置** | `SecondHandChatController.java:33` |
| **代码** | `@RequestBody SecondHandChat chat` |
| **影响** | 客户端可直接设置 `senderId`、`createTime`、`isRead` 等服务端字段 |
| **对比** | 原 `ChatController` 已修复为 DTO（BUG-P1-12），但 `SecondHandChatController` 遗漏 |
| **修复** | 新建 `SecondHandChatSendDTO`，仅暴露 `receiverId`、`content`、`itemId` 等白名单字段 |

#### BUG-P1-15: RewardController / ActivityController / OperationController Mass Assignment

| 属性 | 值 |
|------|-----|
| **位置** | `RewardController.java:31`、`ActivityController.java:79`、`OperationController.java:44` |
| **代码** | `@RequestBody Reward reward`、`@RequestBody SignUpActivity activity` |
| **影响** | 客户端可篡改 `creatorId`、`status`、`createTime`、`updateTime` 等字段 |
| **修复** | 每个控制器新建对应 DTO，白名单方式接收输入 |

#### BUG-P1-16: RabbitMQ 消费者幂等标记与重试机制冲突

| 属性 | 值 |
|------|-----|
| **位置** | `application.yml:90` + `PaymentCallbackConsumer.java:73-78` |
| **问题** | `acknowledge-mode: auto` + `retry.max-attempts: 3` 配置下，`PaymentCallbackConsumer` 在方法入口设置幂等标记，但方法未接收 `Channel` 参数，无法手动 ACK |
| **风险** | 若消费失败后重试，幂等标记已设置 → 重试被跳过 → 消息被 auto-ack 后丢失，**不会进入死信队列** |
| **根因** | `PaymentCallbackConsumer` 缺少 `Channel` 和 `@Header` 参数，与 `NotificationConsumer` 的实现不一致 |
| **修复** | 1. 为 `PaymentCallbackConsumer` 添加 `Channel` + `@Header` 参数；2. 在 catch 块中调用 `idempotentService.clearMark(messageId)` 清除幂等标记后 `channel.basicNack(tag, false, false)` 让消息进入 DLQ |

### 2.2 P2 新增（12 项）

#### BUG-P2-40: SagaOrchestrator 缺乏持久化和恢复机制

| 属性 | 值 |
|------|-----|
| **位置** | `saga/SagaOrchestrator.java:37-60` |
| **问题** | Saga 事务状态仅在内存中（`completedSteps` List），JVM 崩溃后无法恢复。补偿操作仅 log + 发送 DLQ，无重试机制 |
| **影响** | 跨服务数据不一致：如创建了跑腿订单但支付订单创建失败，补偿取消跑腿订单也失败时，订单永久处于异常状态 |
| **修复** | 1. 新增 `saga_transaction` 表持久化 saga 状态；2. 添加 `@Scheduled` 定时扫描未完成的 saga 并补偿；3. 补偿失败引入指数退避重试 |

#### BUG-P2-41: ShardingDataConsistencyChecker 使用不精确的 table_rows

| 属性 | 值 |
|------|-----|
| **位置** | `sharding/ShardingDataConsistencyChecker.java:64-67` |
| **问题** | 使用 `information_schema.tables.table_rows` 对比数据量，但 InnoDB 引擎下该值是**估算值**，误差可达 10-50% |
| **影响** | 一致性校验结果不可靠，可能误报或漏报数据不一致 |
| **修复** | 改为 `SELECT COUNT(*) FROM table_name` 精确查询，或使用 `SHOW TABLE STATUS` 并接受误差范围扩大到 5% |

#### BUG-P2-42: MqIdempotentService Redis 故障降级策略不安全

| 属性 | 值 |
|------|-----|
| **位置** | `mq/MqIdempotentService.java:72-76` |
| **问题** | Redis 异常时 `checkAndMark()` 返回 `true`（允许消费），设计意图是"避免 Redis 故障导致消息无法处理" |
| **风险** | 对于支付回调、积分变更等关键消息，Redis 故障期间重复消费会导致：双重履约、重复扣积分、重复发送通知 |
| **修复** | 区分消息类型：关键消息（支付/积分/退款）Redis 故障时拒绝消费（fail-close）；非关键消息（通知/推送）降级允许消费 |

#### BUG-P2-43: AdminMonitorController 绕过 Service 层

| 属性 | 值 |
|------|-----|
| **位置** | `admin/AdminMonitorController.java:80-84` |
| **代码** | `aiTokenService.getBaseMapper().selectMaps(new QueryWrapper<>().select("COALESCE(SUM(tokenNum), 0) AS totalTokens"))` |
| **影响** | 与 BUG-P1-10 相同的架构问题：Controller 直接操作 Mapper，绕过 Service 层 |
| **修复** | 将统计逻辑下沉到 `AITokenService`，Controller 仅调用 Service 方法 |

#### BUG-P2-44: RagController HttpClient 无响应超时

| 属性 | 值 |
|------|-----|
| **位置** | `RagController.java:66-68` |
| **代码** | `HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()` |
| **问题** | 仅配置了连接超时（10s），未配置响应超时。Coze API 响应可能无限等待 |
| **影响** | SSE 流式请求挂起时，线程池线程被长期占用，高并发时线程池耗尽 |
| **修复** | 为 HttpRequest 添加 `.timeout(Duration.ofSeconds(60))`，或使用 Reactor 的响应式超时 |

#### BUG-P2-45: ioExecutor 使用 DiscardOldestPolicy 静默丢弃任务

| 属性 | 值 |
|------|-----|
| **位置** | `config/AsyncConfig.java:53` |
| **问题** | `ioExecutor` 使用 `DiscardOldestPolicy`，当队列满时静默丢弃最旧的任务 |
| **影响** | 关键 IO 操作（如异步写日志、发送通知）可能被静默丢弃，无任何错误日志 |
| **修复** | 1. 关键 IO 任务改用 `taskExecutor`（CallerRunsPolicy）；2. 或新建专用 `criticalIoExecutor` 使用 `AbortPolicy` + 异常捕获；3. 至少在丢弃时记录 WARN 日志 |

#### BUG-P2-46: ErrandOrderSaga 绕过业务校验直接创建订单

| 属性 | 值 |
|------|-----|
| **位置** | `saga/ErrandOrderSaga.java:67-83` |
| **问题** | Saga 中直接 `new ErrandOrder()` 并 `errandOrderService.save(order)`，绕过了 `ErrandOrderService.createOrder()` 中的业务校验（reward 金额校验、用户发单限制、schoolId 校验等） |
| **影响** | 通过 Saga 创建的订单可能违反业务规则（如负金额、超限频率） |
| **修复** | Saga 步骤改为调用 `errandOrderService.createOrder(...)` 方法，复用业务校验逻辑 |

#### BUG-P2-47: VipServiceImpl 读方法包含写副作用

| 属性 | 值 |
|------|-----|
| **位置** | `user/service/impl/VipServiceImpl.java:44-62` |
| **问题** | `getMyVip()` 是查询方法，但内部执行了 CAS 更新操作（将过期的 VIP 状态从 1 改为 2） |
| **影响** | 1. 高并发查询时产生写锁竞争；2. 读方法有写副作用违反 CQS 原则；3. 在只读事务中调用会产生异常 |
| **修复** | 将过期检测和状态更新分离：`getMyVip()` 仅查询，新增 `expireVipIfNeeded()` 方法由定时任务调用 |

#### BUG-P2-48: SocialFeatureServiceImpl 抽奖使用非安全随机数

| 属性 | 值 |
|------|-----|
| **位置** | `social/service/impl/SocialFeatureServiceImpl.java:887` |
| **代码** | `ThreadLocalRandom.current().nextInt(totalWeight)` |
| **问题** | 虽有 `@SuppressWarnings("java:S2245")` 注解，但抽奖涉及真实奖品（积分/实物），`ThreadLocalRandom` 可被预测 |
| **影响** | 理论上可被攻击者通过预测随机数来提高中奖概率 |
| **修复** | 改用 `SecureRandom`，或引入服务端种子+区块链哈希作为随机源 |

#### BUG-P2-49: 支付回调端点无 IP 白名单

| 属性 | 值 |
|------|-----|
| **位置** | `config/SecurityConfig.java:86-88` |
| **问题** | `/v1/payment/paySuccess`、`/v1/payment/refundSuccess`、`/v1/payment/transferSuccess` 配置为 `permitAll()`，但未限制来源 IP |
| **影响** | 虽有 SDK 验签保护，但攻击者可构造大量伪造请求冲击验签逻辑，造成 CPU 耗尽 |
| **修复** | 在 Nginx 或 Spring Security 中添加微信支付回调 IP 白名单（参考微信文档的回调 IP 段） |

#### BUG-P2-50: OssController 视频格式 Magic Number 校验缺失

| 属性 | 值 |
|------|-----|
| **位置** | `OssController.java:85-88` |
| **问题** | `.avi`、`.mov`、`.wmv`、`.flv`、`.mkv` 格式直接返回 `true`（宽松校验），未检查 Magic Number |
| **影响** | 攻击者可将恶意文件改扩展名为 `.avi` 上传，绕过文件类型校验 |
| **修复** | 为每种视频格式补充 Magic Number 校验，或至少验证文件头是否包含合法的视频容器标识 |

#### BUG-P2-51: RabbitMQ 配置注释与实际模式不匹配

| 属性 | 值 |
|------|-----|
| **位置** | `application.yml:89-90` |
| **代码** | 注释写"手动确认模式"，实际配置 `acknowledge-mode: auto` |
| **问题** | `NotificationConsumer` 中有 `channel.basicAck(tag, false)` 手动 ACK 代码，但在 `auto` 模式下此调用是冗余的（Spring 容器已自动处理） |
| **影响** | 开发者可能误以为是 MANUAL 模式，导致新增消费者时不处理异常情况 |
| **修复** | 统一为 `acknowledge-mode: manual` + 消费者手动 ACK，或将注释改为"自动确认模式"并移除消费者中的 `basicAck` 调用 |

### 2.3 P3 新增（3 项）

#### BUG-P3-23: DeadLetterConsumer 使用默认字符集

| 属性 | 值 |
|------|-----|
| **位置** | `mq/DeadLetterConsumer.java:54` |
| **代码** | `new String(message.getBody())` |
| **问题** | 使用 JVM 默认字符集，不同服务器可能不同 |
| **修复** | 改为 `new String(message.getBody(), StandardCharsets.UTF_8)` |

#### BUG-P3-24: ShardingDataConsistencyChecker SQL 字符串拼接

| 属性 | 值 |
|------|-----|
| **位置** | `sharding/ShardingDataConsistencyChecker.java:61` |
| **代码** | `"SELECT COUNT(*) FROM " + tableName` |
| **问题** | 虽然当前 `tableName` 来自硬编码列表，但 SQL 拼接模式本身是架构脆弱性 |
| **修复** | 使用白名单校验 + 参数化查询，或 `JdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + sanitizedTableName, ...)` |

#### BUG-P3-25: Flyway 迁移版本 V14 未纳入原报告统计

| 属性 | 值 |
|------|-----|
| **位置** | `db/migration/V14__content_media_and_like_record.sql` |
| **说明** | 原报告统计为 V1-V13，实际已有 V14（新增 `mediaUrls`、`mediaType` 字段和 `bbs_like_record` 表） |
| **影响** | 无功能影响，仅统计遗漏 |

---

## 3. P0 阻断性问题清单（3 项）

| # | Bug ID | 问题 | 位置 | 修复要点 |
|---|--------|------|------|----------|
| 1 | **BUG-P0-1** | 后端编译失败: `RsaUtils.java` `final` 变量 `privateKey` 可能已被赋值 | `feige-common/.../RsaUtils.java:55` | 去掉 `final` 修饰符或改用工厂方法模式 |
| 2 | **BUG-P0-2** | Admin 前端构建失败: `configApi`/`bbsConfigApi` 导出但未导入 | `apps/admin/src/api/index.ts:104-105` | 补充 import 语句 |
| 3 | **BUG-P0-3** | 小程序构建失败: `import type` 语法未被 Taro webpack 正确处理 | `packages/i18n/src/index.ts:2` | 调整 webpack/tsconfig 配置 |

---

## 4. P1 严重 Bug 清单（16 项）

| # | Bug ID | 问题 | 位置 | 修复要点 |
|---|--------|------|------|----------|
| 4 | **BUG-P1-1** | 评论数不同步: 发布评论后未更新帖子 `commentNum` | `CommentServiceImpl.java:72` | 末尾调用 `setSql("comment_num = comment_num + 1")` |
| 5 | **BUG-P1-2** | 子评论数不同步: 发布子评论未调用 `updateChildrenNum()` | `CommentServiceImpl.java:72` | 判断 `isMain==0` 时调用 `updateChildrenNum` |
| 6 | **BUG-P1-3** | 删除评论未递减评论数 | `CommentServiceImpl.java:128` | 末尾调用 `setSql("comment_num = GREATEST(0, comment_num - 1)")` |
| 7 | **BUG-P1-4** | 帖子搜索用 MySQL LIKE 而非 ES | `ContentServiceImpl.java:237` | 改为调用 `searchService.search()` |
| 8 | **BUG-P1-5** | AI 搜索名不副实: 内部调用 MySQL LIKE | `AIController.java` | 接入 ES 语义搜索 |
| 9 | **BUG-P1-6** | 天阙支付未实现: 直接降级到微信支付 | `PaymentServiceImpl.java:521-531` | 实现天阙支付 SDK 对接 |
| 10 | **BUG-P1-7** | WebSocket CORS 全开 | `WebSocketConfig.java` | 已修复为环境白名单 ✅ |
| 11 | **BUG-P1-8** | 网关白名单路径与实际 API 不匹配 | `feige-gateway/application.yml` | 白名单改为实际路径 |
| 12 | **BUG-P1-9** | 网关路由目标服务不存在 | `feige-gateway/application.yml` | 路由目标改为 `lb://feige-web` |
| 13 | **BUG-P1-10** | Admin Dashboard 绕过 Service 层 | `AdminDashboardController.java:170-226` | 统计逻辑下沉到 Service |
| 14 | **BUG-P1-11** | ShardingSphere 配置不完整 | `application-sharding.yml` | 默认 profile 启用 |
| 15 | **BUG-P1-12** | ChatController Mass Assignment | `ChatController.java:32` | 已修复为 DTO ✅ |
| 16 | **BUG-P1-13** | 二手交易缺少担保交易 | `PaymentServiceImpl.java` | 增加资金担保+确认收货 |
| 17 | **BUG-P1-14** | **[新]** SecondHandChatController Mass Assignment | `SecondHandChatController.java:33` | 新建 DTO |
| 18 | **BUG-P1-15** | **[新]** RewardController/ActivityController/OperationController Mass Assignment | 3 个 Controller | 新建 DTO |
| 19 | **BUG-P1-16** | **[新]** PaymentCallbackConsumer 幂等标记与重试冲突 | `PaymentCallbackConsumer.java:73-78` | 添加 Channel 参数 + catch 清除标记 |

---

## 5. P2 中等 Bug 清单（51 项）

| # | Bug ID | 问题 | 位置 |
|---|--------|------|------|
| 20 | BUG-P2-1 | 点赞/收藏仅存 Redis 无 DB 持久化 | `ContentServiceImpl.java` |
| 21 | BUG-P2-2 | 评论点赞非原子操作 | `CommentServiceImpl.java:108-123` |
| 22 | BUG-P2-3 | 帖子阅读量同步策略粗糙 | `ContentServiceImpl.java:197` |
| 23 | BUG-P2-4 | 首页拉黑过滤 N+1 查询 | `ContentServiceImpl.java:147-158` |
| 24 | BUG-P2-5 | 无帖子话题/标签系统 | - |
| 25 | BUG-P2-6 | 评论仅两级嵌套 | `Comment.java` |
| 26 | BUG-P2-7 | 跑腿订单缺少超时自动取消 | - |
| 27 | BUG-P2-8 | 组局缺少自动结束 | - |
| 28 | BUG-P2-9 | 抽奖算法内存膨胀（已修复为加权随机 ✅） | `SocialFeatureServiceImpl.java:875-897` |
| 29 | BUG-P2-10 | 盲盒匹配无算法优化 | `SocialFeatureServiceImpl.java:189-190` |
| 30 | BUG-P2-11 | 无消息推送离线补偿（已修复 ✅） | `ChatWebSocketHandler.java` |
| 31 | BUG-P2-12 | 评论频率限制不一致 | `CommentController.java` + `CommentServiceImpl.java` |
| 32 | BUG-P2-13 | 帖子详情不返回点赞/收藏状态 | `ContentServiceImpl.java:180-203` |
| 33 | BUG-P2-14 | 热帖推荐去重重置无事务 | `HotPostServiceImpl.java:71-89` |
| 34 | BUG-P2-15 | WalletServiceImpl balanceAfter 计算不准 | `WalletServiceImpl.java:61` |
| 35 | BUG-P2-16 | 签到连续天数计算有边界 Bug | `SignServiceImpl.java:50-58` |
| 36 | BUG-P2-17 | 二手交易浏览量 key 无 schoolId 隔离 | `SecondhandServiceImpl.java:174` |
| 37 | BUG-P2-18 | 评分系统 getObjectDetail 有事务但仅读+写 | `RatingServiceImpl.java:96-106` |
| 38 | BUG-P2-19 | 积分兑换未校验用户积分余额（已修复 ✅） | `ExchangeServiceImpl.java:86-90` |
| 39 | BUG-P2-20 | 私信发送直接接收实体（已修复为 DTO ✅） | `ChatController.java` |
| 40 | BUG-P2-21 | 缺少帖子图片/视频结构化字段（已修复 V14 ✅） | `Content.java` |
| 41 | BUG-P2-22 | i18n 仅后端完善 | - |
| 42 | BUG-P2-23 | 缺少 API 限流分级 | - |
| 43 | BUG-P2-24 | 跑腿订单缺少评价系统 | - |
| 44 | BUG-P2-25 | 组局缺少性别限制 | `PartyServiceImpl.java:82-160` |
| 45 | BUG-P2-26 | 倒计时组件不渲染真实倒计时 | `block-renderers.vue:364-390` |
| 46 | BUG-P2-27 | 公告栏未实现滚动效果 | `block-renderers.vue:228-236` |
| 47 | BUG-P2-28 | 标签页 tabs 无交互 | `block-renderers.vue:184-195` |
| 48 | BUG-P2-29 | 轮播图仅显示第一张 | `block-renderers.vue:70-83` |
| 49 | BUG-P2-30 | PageBuilder 预览模式与编辑模式无区分 | `editor.vue:327` |
| 50 | BUG-P2-31 | PageBuilder 20+ 业务组件未渲染 | `block-renderers.vue` + `business-components.ts` |
| 51 | BUG-P2-32 | search-bar 组件无搜索交互 | `block-renderers.vue:239-247` |
| 52 | BUG-P2-33 | float-button position 解析不安全 | `block-renderers.vue:476` |
| 53 | BUG-P2-34 | step-guide 组件命名不一致 | `block-renderers.vue:533` |
| 54 | BUG-P2-35 | EduSystemServiceImpl 密码明文传输 | `EduSystemServiceImpl.java:381-383` |
| 55 | BUG-P2-36 | EduSystemServiceImpl 会话重建不安全 | `EduSystemServiceImpl.java:426-433` |
| 56 | BUG-P2-37 | ClockInServiceImpl 奖励发放失败仅日志 | `ClockInServiceImpl.java:236-239` |
| 57 | BUG-P2-38 | RemindServiceImpl getUnreadCount 可能溢出 | `RemindServiceImpl.java:68` |
| 58 | BUG-P2-39 | PageTemplateServiceImpl 缓存无版本号 | `PageTemplateServiceImpl.java:129-143` |
| 59 | **BUG-P2-40** | **[新]** SagaOrchestrator 缺乏持久化和恢复 | `saga/SagaOrchestrator.java` |
| 60 | **BUG-P2-41** | **[新]** ShardingDataConsistencyChecker 使用不精确 table_rows | `sharding/ShardingDataConsistencyChecker.java` |
| 61 | **BUG-P2-42** | **[新]** MqIdempotentService Redis 故障降级不安全 | `mq/MqIdempotentService.java:72-76` |
| 62 | **BUG-P2-43** | **[新]** AdminMonitorController 绕过 Service 层 | `AdminMonitorController.java:80-84` |
| 63 | **BUG-P2-44** | **[新]** RagController HttpClient 无响应超时 | `RagController.java:66-68` |
| 64 | **BUG-P2-45** | **[新]** ioExecutor DiscardOldestPolicy 静默丢弃 | `config/AsyncConfig.java:53` |
| 65 | **BUG-P2-46** | **[新]** ErrandOrderSaga 绕过业务校验 | `saga/ErrandOrderSaga.java:67-83` |
| 66 | **BUG-P2-47** | **[新]** VipServiceImpl 读方法含写副作用 | `VipServiceImpl.java:44-62` |
| 67 | **BUG-P2-48** | **[新]** 抽奖使用非安全随机数 | `SocialFeatureServiceImpl.java:887` |
| 68 | **BUG-P2-49** | **[新]** 支付回调端点无 IP 白名单 | `SecurityConfig.java:86-88` |
| 69 | **BUG-P2-50** | **[新]** OssController 视频格式 Magic Number 缺失 | `OssController.java:85-88` |
| 70 | **BUG-P2-51** | **[新]** RabbitMQ 配置注释与实际模式不匹配 | `application.yml:89-90` |

---

## 6. P3 低优先级清单（25 项）

| # | Bug ID | 问题 |
|---|--------|------|
| 71 | BUG-P3-1 | Controller 中存在业务逻辑 |
| 72 | BUG-P3-2 | DTO 内嵌在 Controller 中 |
| 73 | BUG-P3-3 | 缺少 API 版本管理 |
| 74 | BUG-P3-4 | 缺少请求日志链路追踪 |
| 75 | BUG-P3-5 | Flyway baseline 为空（已修复 ✅） |
| 76 | BUG-P3-6 | 缺少数据归档策略 |
| 77 | BUG-P3-7 | 缺少灰度发布机制 |
| 78 | BUG-P3-8 | E2E 测试为空壳 |
| 79 | BUG-P3-9 | sharedRestClient 未配置超时（已修复 ✅） |
| 80 | BUG-P3-10 | wxCode2Session URL 拼接未编码参数 |
| 81 | BUG-P3-11 | 退款回调解析（已修复为 SDK ✅） |
| 82 | BUG-P3-12 | 提现回调解析（已修复为 SDK ✅） |
| 83 | BUG-P3-13 | getPublicUserInfo 清除敏感字段后返回同一对象 |
| 84 | BUG-P3-14 | cleanExpiredSessions 仅统计不清理 |
| 85 | BUG-P3-15 | Admin main.ts 类型错误 |
| 86 | BUG-P3-16 | PageBuilder list-editor.vue 可能是死代码 |
| 87 | BUG-P3-17 | PageBuilder rich-text-editor.vue 可能是死代码 |
| 88 | BUG-P3-18 | PageBuilder icon-picker/link-picker 需确认引用 |
| 89 | BUG-P3-19 | OperationManagementServiceImpl 跨上下文调用 |
| 90 | BUG-P3-20 | Admin roles.vue 后端无对应 API |
| 91 | BUG-P3-21 | 缺少 API 请求/响应日志中间件 |
| 92 | BUG-P3-22 | 缺少全局异常处理统一化 |
| 93 | **BUG-P3-23** | **[新]** DeadLetterConsumer 使用默认字符集 |
| 94 | **BUG-P3-24** | **[新]** ShardingDataConsistencyChecker SQL 字符串拼接 |
| 95 | **BUG-P3-25** | **[新]** Flyway V14 未纳入原报告统计 |

---

## 7. 安全架构终审

### 7.1 安全评分卡

| 维度 | 评分 | 说明 |
|------|------|------|
| 认证与授权 | 9/10 | JWT 双 Token + RSA + HMAC + @PublicApi 默认拒绝 |
| 网络安全 | 8.5/10 | HTTPS + HSTS + CSP + CORS + 安全响应头 |
| 输入校验 | 7/10 | XSS 过滤 ✅ / Mass Assignment ×4 未修复 |
| 文件上传 | 7.5/10 | 图片 Magic Number ✅ / 视频 Magic Number 缺失 |
| 支付安全 | 8.5/10 | 验签 + CAS + 幂等 / 回调无 IP 白名单 |
| WebSocket | 8/10 | CORS 已修复 / Token URL 降级仍存在 |
| 配置安全 | 8/10 | 密钥环境变量化 / dev 默认密钥仍存在 |
| **综合** | **8/10** | 安全基线高，但 Mass Assignment 和回调 IP 是短板 |

### 7.2 安全风险矩阵（更新后）

| # | 风险 | 严重程度 | 状态 | 说明 |
|---|------|----------|------|------|
| SEC-1 | WebSocket CORS 全开 | 🔴 高 | ✅ 已修复 | 改为环境白名单 |
| SEC-2 | ChatController Mass Assignment | 🟡 中 | ✅ 已修复 | 改用 DTO |
| SEC-3 | WebSocket Token URL 降级 | 🟡 中 | ⚠️ 未修复 | 仍支持 URL query 获取 token |
| SEC-4 | dev 默认密钥 | 🟡 中 | ⚠️ 未修复 | dev profile 有默认密钥 |
| SEC-5 | 开发环境 mock openId | 🟡 中 | ⚠️ 未修复 | 未配置时返回 mock |
| SEC-6 | 教务系统 CAS 明文密码 | 🟡 中 | ⚠️ 未修复 | 明文模式密码放入表单 |
| SEC-7 | 教务系统会话重建绕过验证码 | 🟡 中 | ⚠️ 未修复 | Redis 过期后重建无验证码 |
| **SEC-8** | **[新]** SecondHandChatController Mass Assignment | 🟡 中 | ⚠️ 未修复 | 直接 `@RequestBody SecondHandChat` |
| **SEC-9** | **[新]** RewardController/ActivityController Mass Assignment | 🟡 中 | ⚠️ 未修复 | 直接 `@RequestBody` 实体 |
| **SEC-10** | **[新]** 支付回调无 IP 白名单 | 🟡 中 | ⚠️ 未修复 | permitAll 无 IP 限制 |
| **SEC-11** | **[新]** 视频上传 Magic Number 缺失 | 🟡 中 | ⚠️ 未修复 | .avi 等格式宽松校验 |
| **SEC-12** | **[新]** 抽奖使用非安全随机数 | 🟢 低 | ⚠️ 未修复 | ThreadLocalRandom 可预测 |

---

## 8. 并发与竞态终审

### 8.1 并发安全评分

| 维度 | 评分 | 说明 |
|------|------|------|
| CAS 原子操作 | 9.5/10 | 28+ 场景全覆盖 |
| Lua 脚本原子性 | 9/10 | 点赞/收藏/离线消息 |
| 事务边界 | 8/10 | 大部分正确 / Saga 无事务协调 |
| 幂等设计 | 7.5/10 | MQ 幂等 ✅ / 支付幂等 ✅ / Redis 降级不安全 |
| **综合** | **8.5/10** | 并发控制行业领先，MQ 幂等降级和 Saga 是短板 |

### 8.2 并发风险矩阵（更新后）

| # | 场景 | 风险 | 严重程度 | 状态 |
|---|------|------|----------|------|
| CONC-1 | 评论点赞非原子 | SADD+SREM 非原子 | 🟡 中 | ⚠️ 未修复 |
| CONC-2 | 热帖推荐去重重置 | 无事务 | 🟡 中 | ⚠️ 未修复 |
| CONC-3 | WalletServiceImpl balanceAfter | CAS 前余额计算 | 🟢 低 | ⚠️ 未修复 |
| CONC-4 | 签到连续天数计算 | 无锁 | 🟢 低 | 有唯一约束兜底 |
| CONC-5 | 帖子阅读量同步 | 多请求同时同步 | 🟢 低 | 不影响正确性 |
| CONC-6 | PageTemplate 缓存更新 | 无版本号 | 🟢 低 | ⚠️ 未修复 |
| **CONC-7** | **[新]** Saga 无事务协调 | JVM 崩溃后无法恢复 | 🟡 中 | ⚠️ 未修复 |
| **CONC-8** | **[新]** MQ 幂等 Redis 降级 | 重复消费 | 🟡 中 | ⚠️ 未修复 |
| **CONC-9** | **[新]** VipServiceImpl 读方法写副作用 | 高并发写锁竞争 | 🟢 低 | ⚠️ 未修复 |

---

## 9. 性能与架构终审

### 9.1 性能问题矩阵（更新后）

| # | 问题 | 影响 | 严重程度 |
|---|------|------|----------|
| PERF-1 | 首页拉黑过滤 N+1 | 高活跃用户首页变慢 | 🟡 中 |
| PERF-2 | 帖子搜索用 MySQL LIKE | 搜索慢 | 🟡 中 |
| PERF-3 | 点赞/收藏仅 Redis | Redis 重启数据丢失 | 🟡 中 |
| PERF-4 | 抽奖开奖内存膨胀 | OOM | ✅ 已修复（加权随机） |
| PERF-5 | WebSocket SessionMap 无上限 | 内存压力 | 🟡 中 |
| PERF-6 | HikariCP max-pool=20 | 高并发可能不够 | 🟢 低 |
| PERF-7 | sharedRestClient 无超时 | 无限等待 | ✅ 已修复 |
| PERF-8 | Admin Dashboard 3 次 GROUP BY | 数据量大时慢 | 🟢 低 |
| **PERF-9** | **[新]** RagController 无响应超时 | 线程池耗尽 | 🟡 中 |
| **PERF-10** | **[新]** ioExecutor DiscardOldestPolicy | 任务静默丢失 | 🟡 中 |
| **PERF-11** | **[新]** AdminMonitorController 绕过 Service | 分层破坏 | 🟢 低 |

### 9.2 架构问题矩阵（更新后）

| # | 问题 | 影响 |
|---|------|------|
| ARCH-1 | 网关配置与单体架构不匹配 | 网关模式无法使用 |
| ARCH-2 | AdminDashboardController 绕过 Service | 分层破坏 |
| ARCH-3 | ShardingSphere 配置不完整 | 分库分表未生效 |
| ARCH-4 | DTO 内嵌 Controller | 代码组织不规范 |
| ARCH-5 | 缺少 API 版本管理 | 升级困难 |
| ARCH-6 | 无分布式链路追踪 | 排查困难 |
| ARCH-7 | ChatController 直接接收实体 | ✅ 已修复 |
| ARCH-8 | OperationManagementServiceImpl 跨上下文调用 | 边界模糊 |
| **ARCH-9** | **[新]** AdminMonitorController 绕过 Service | 分层破坏（同 ARCH-2 模式） |
| **ARCH-10** | **[新]** Saga 缺乏持久化 | 分布式事务不可靠 |
| **ARCH-11** | **[新]** ErrandOrderSaga 绕过业务校验 | 业务规则失效 |

---

## 10. MQ 与消息可靠性终审

### 10.1 MQ 架构评分

| 维度 | 评分 | 说明 |
|------|------|------|
| 队列设计 | 9/10 | 通知/ES索引/支付回调/AI审核/死信，分层清晰 |
| 死信队列 | 8/10 | 有消费者 ✅ / 消费者字符编码问题 |
| 消息幂等 | 7/10 | Redis SETNX ✅ / 降级策略不安全 |
| 消息确认 | 6/10 | auto 模式 ✅ / 注释误导 / PaymentCallbackConsumer 缺 Channel |
| 重试机制 | 7/10 | 3次+指数退避 ✅ / 幂等标记与重试冲突 |
| **综合** | **7.5/10** | 架构完善，但可靠性细节有短板 |

### 10.2 MQ 问题矩阵（更新后）

| # | 问题 | 严重程度 | 状态 |
|---|------|----------|------|
| MQ-1 | 缺少死信队列消费者 | ✅ 已修复 | `DeadLetterConsumer` 已实现 |
| MQ-2 | 缺少消息幂等表 | ✅ 已修复 | `MqIdempotentService` 已实现 |
| MQ-3 | AI 审核异常后帖子 state=2 用户可能不知情 | 🟢 低 | ⚠️ 未修复 |
| **MQ-4** | **[新]** PaymentCallbackConsumer 幂等与重试冲突 | 🟡 中 | ⚠️ 未修复 |
| **MQ-5** | **[新]** MqIdempotentService Redis 降级不安全 | 🟡 中 | ⚠️ 未修复 |
| **MQ-6** | **[新]** acknowledge-mode 注释误导 | 🟢 低 | ⚠️ 未修复 |
| **MQ-7** | **[新]** DeadLetterConsumer 默认字符集 | 🟢 低 | ⚠️ 未修复 |

---

## 11. Saga 分布式事务审查

### 11.1 Saga 架构分析

系统实现了编排式 Saga（Orchestration Saga）模式，用于跑腿订单创建和支付履约的跨服务事务协调。

**文件结构**:
```
saga/
├── SagaOrchestrator.java    Saga 编排器（85行）
├── ErrandOrderSaga.java     跑腿订单 Saga（197行）
├── SagaResult.java          Saga 执行结果
└── SagaStep.java            Saga 步骤定义
```

### 11.2 Saga 问题清单

| # | 问题 | 严重程度 | 根因分析 |
|---|------|----------|----------|
| SAGA-1 | **无持久化** | 🟡 中 | Saga 状态仅在内存 `completedSteps` List 中，JVM 崩溃后无法恢复 |
| SAGA-2 | **无事务协调** | 🟡 中 | `execute()` 方法无 `@Transactional`，各步骤独立提交 |
| SAGA-3 | **补偿失败无重试** | 🟡 中 | 补偿失败仅 log + 发 DLQ，无指数退避重试 |
| SAGA-4 | **绕过业务校验** | 🟡 中 | `ErrandOrderSaga` 直接 `new ErrandOrder()` 绕过 Service 校验 |
| SAGA-5 | **同步执行** | 🟢 低 | Saga 同步执行，未利用 MQ 异步解耦（对单体架构可接受） |
| SAGA-6 | **无超时控制** | 🟢 低 | 步骤执行无超时限制，外部调用可能无限等待 |

### 11.3 Saga 修复建议

1. **新增 `saga_transaction` 表**: 记录 sagaId、name、当前步骤、状态（进行中/已完成/已补偿/补偿失败）
2. **持久化步骤状态**: 每完成一步，更新 DB 中的 saga 状态
3. **定时恢复任务**: `@Scheduled` 扫描"进行中"超过 10 分钟的 saga，执行补偿
4. **补偿重试机制**: 补偿失败时引入指数退避（1s/2s/4s/8s/16s），最多 5 次
5. **调用 Service 方法**: Saga 步骤改为调用 Service 方法，复用业务校验

---

## 12. 统一修复执行计划

### 12.1 修复优先级路线图

```
Phase 1: 紧急修复（P0 + P1 安全）
├── P0: 3 项编译/构建阻断 → 立即修复
├── P1-14/15: Mass Assignment ×4 → 新建 DTO
├── P1-16: PaymentCallbackConsumer 幂等冲突 → 添加 Channel 参数
├── P1-7: WebSocket CORS → 已修复 ✅
├── P1-8/9: 网关配置 → 对齐路径
└── P1-1/2/3: 评论数不同步 → setSql 原子更新

Phase 2: 核心业务修复（P1 剩余 + P2 关键）
├── P1-4/5: 搜索接入 ES
├── P1-10/12: Dashboard/Chat DTO
├── P2-40: Saga 持久化
├── P2-42: MQ 幂等降级策略
├── P2-44: RagController 超时
├── P2-46: Saga 业务校验
├── P2-49: 支付回调 IP 白名单
├── P2-50: 视频 Magic Number
└── P2-31: PageBuilder 20 组件渲染

Phase 3: 性能与架构优化（P2 剩余）
├── P2-1: 点赞/收藏持久化
├── P2-4: 拉黑列表缓存
├── P2-7/8: 超时自动取消/自动结束
├── P2-26~29: 前端组件修复
├── P2-43: AdminMonitor 分层
├── P2-45: ioExecutor 策略
└── P2-47: VipServiceImpl 读写分离

Phase 4: 长期演进（P3）
├── 分布式链路追踪
├── API 版本管理
├── DTO 提取
├── 数据归档策略
└── E2E 测试完善
```

### 12.2 文件归属矩阵（6 人并行）

| 工程师 | 负责领域 | 独占文件数 | Bug 数 |
|--------|---------|-----------|--------|
| **A** | 后端编译 + 内容域 | 9 | 16 |
| **B** | 安全架构 + 网关 | 15 | 15（含新增 3 DTO + IP 白名单） |
| **C** | AI + MQ + Saga + 教务 | 20 | 12（含新增 Saga/MQ 修复） |
| **D** | 社交业务 + 支付 | 16 | 19 |
| **E** | Admin + PageBuilder | 全部 admin 前端 | 16 |
| **F** | 小程序 + 基础设施 | 12 | 17（含新增配置/分片修复） |

### 12.3 新增 Bug 的文件归属

| Bug ID | 归属工程师 | 文件 |
|--------|-----------|------|
| BUG-P1-14 | B | `SecondHandChatController.java` |
| BUG-P1-15 | B | `RewardController.java` + `ActivityController.java` + `OperationController.java` |
| BUG-P1-16 | C | `PaymentCallbackConsumer.java` |
| BUG-P2-40 | C | `saga/SagaOrchestrator.java` |
| BUG-P2-41 | F | `sharding/ShardingDataConsistencyChecker.java` |
| BUG-P2-42 | C | `mq/MqIdempotentService.java` |
| BUG-P2-43 | B | `admin/AdminMonitorController.java` |
| BUG-P2-44 | C | `RagController.java` |
| BUG-P2-45 | F | `config/AsyncConfig.java` |
| BUG-P2-46 | C | `saga/ErrandOrderSaga.java` |
| BUG-P2-47 | D | `VipServiceImpl.java` |
| BUG-P2-48 | D | `SocialFeatureServiceImpl.java` |
| BUG-P2-49 | B | `SecurityConfig.java` + `nginx.conf` |
| BUG-P2-50 | B | `OssController.java` |
| BUG-P2-51 | C | `application.yml` |
| BUG-P3-23 | C | `mq/DeadLetterConsumer.java` |
| BUG-P3-24 | F | `sharding/ShardingDataConsistencyChecker.java` |
| BUG-P3-25 | F | 统计修正 |

---

## 13. 自动化门禁设计

### 13.1 编译/构建门禁

```yaml
# CI Pipeline 必须全部通过才能合并
gate_compile:
  - name: 后端编译
    command: mvn compile -pl feige-common,feige-service,feige-web,feige-api,feige-gateway
    must_pass: true
  - name: Admin 前端构建
    command: cd apps/admin && pnpm build
    must_pass: true
  - name: 小程序构建
    command: cd apps/mini-program && pnpm build
    must_pass: true
  - name: 后端单元测试
    command: mvn test
    must_pass: true
```

### 13.2 安全门禁

```yaml
gate_security:
  - name: Mass Assignment 检测
    description: "扫描所有 @RequestBody 是否直接接收实体类（非 DTO）"
    pattern: "@RequestBody\\s+(?!.*DTO)(?!.*Request)(?!.*Req)\\w+"
    action: block_merge
    
  - name: SQL 注入检测
    description: "扫描字符串拼接 SQL"
    pattern: '"(SELECT|INSERT|UPDATE|DELETE)\\s+".*\\+\\s*'
    action: block_merge
    
  - name: WebSocket CORS 检测
    description: "扫描 setAllowedOriginPatterns 是否包含通配符"
    pattern: 'setAllowedOriginPatterns\\(.*"\\*"'
    action: block_merge
    
  - name: 硬编码密钥检测
    description: "扫描代码中的硬编码密钥/密码"
    pattern: '(password|secret|key)\\s*=\\s*"[^"]{8,}"'
    action: block_merge
    
  - name: CSRF 保护检测
    description: "状态变更路由必须配置 CSRF 保护或标记 @PublicApi"
    action: warn
```

### 13.3 架构门禁

```yaml
gate_architecture:
  - name: Controller 不直接操作 Mapper
    description: "扫描 Controller 中是否出现 getBaseMapper().selectMaps()"
    pattern: 'getBaseMapper\\(\\)\\.selectMaps'
    action: block_merge
    
  - name: 读方法不包含写操作
    description: "标注了 @Transactional(readOnly=true) 的方法不应包含 INSERT/UPDATE/DELETE"
    action: warn
    
  - name: Saga 步骤必须调用 Service 方法
    description: "Saga 步骤中不应直接 new Entity() 并 save()"
    action: warn
```

### 13.4 可靠性门禁

```yaml
gate_reliability:
  - name: MQ 消费者必须处理 Channel 参数
    description: "所有 @RabbitListener 方法必须包含 Channel + @Header 参数"
    action: warn
    
  - name: HttpClient 必须配置超时
    description: "HttpClient.newBuilder() 必须配置 connectTimeout + HttpRequest.timeout()"
    action: warn
    
  - name: 线程池拒绝策略检查
    description: "关键 IO 线程池不应使用 DiscardOldestPolicy/DiscardPolicy"
    action: warn
    
  - name: 定时任务检查
    description: "扫描 @Scheduled 方法是否正确处理异常（不向上抛出）"
    action: warn
```

---

## 14. 综合评分与终局结论

### 14.1 终极评分卡

| 维度 | 评分 | 变化 | 说明 |
|------|------|------|------|
| 功能完整性 | 8.5/10 | → | 185+ API，功能覆盖校园全场景 |
| 代码质量 | 7/10 | → | DDD 架构清晰，但有编译错误和若干 Bug |
| 安全性 | 8/10 | ↓0.5 | Mass Assignment ×4 新增 + 回调无 IP 白名单 |
| 并发控制 | 8.5/10 | ↓0.5 | Saga 无事务协调 + MQ 幂等降级不安全 |
| 性能 | 6.5/10 | ↓0.5 | RagController 无超时 + ioExecutor 丢任务 |
| 可维护性 | 7/10 | → | 架构清晰但 DTO 内嵌 + 分层破坏 ×3 |
| 部署运维 | 8.5/10 | → | Docker+K8s+监控+蓝绿部署 |
| 测试覆盖 | 6/10 | → | 有单元测试但无 E2E，后端测试无法运行 |
| 前端体验 | 7/10 | → | 技术栈最新但构建失败 |
| PageBuilder | 7.5/10 | → | 40+组件但20个未渲染 |
| MQ 可靠性 | 7.5/10 | ↓0.5 | 幂等降级 + PaymentConsumer 缺 Channel |
| Saga 可靠性 | 6/10 | 新 | 无持久化 + 无恢复 + 绕过校验 |
| **综合** | **7.5/10** | ↓0.3 | 功能丰富但可靠性细节有短板 |

### 14.2 终局结论

肥哥校园系统是一个**功能丰富（185+ API）、并发安全（28+ CAS 场景）、架构清晰（DDD 10 领域）**的校园论坛系统。

**核心优势**:
1. 并发安全工程行业领先 — 全量 CAS + Lua + DuplicateKeyException 兜底
2. 支付链路可靠性极高 — 幂等 + CAS + MQ 重试 + 退款恢复
3. 安全基线很高 — JWT + RSA + HMAC + CSP + HSTS + 验签
4. DevOps 完善 — Docker + K8s + 蓝绿 + Prometheus + Grafana + Sentry

**关键短板**:
1. **3 个 P0 编译/构建阻断** — 系统当前无法部署
2. **4 个 Mass Assignment 安全漏洞** — 仅 ChatController 已修复，其余 4 个控制器遗漏
3. **Saga 分布式事务不可靠** — 无持久化、无恢复、绕过业务校验
4. **MQ 消息可靠性有盲区** — 幂等降级不安全 + PaymentCallbackConsumer 幂等与重试冲突
5. **PageBuilder 20 个业务组件未渲染** — 拖入画布显示"未知组件"
6. **性能细节** — RagController 无响应超时 + ioExecutor 静默丢弃任务

**修复路线**:
- Phase 1（紧急）: 修复 3 个 P0 + 4 个 Mass Assignment + PaymentCallbackConsumer → 系统可部署
- Phase 2（核心）: 评论数同步 + ES 搜索接入 + Saga 持久化 + MQ 幂等修复
- Phase 3（优化）: 点赞持久化 + 前端组件修复 + 超时/取消自动任务
- Phase 4（演进）: 链路追踪 + API 版本管理 + E2E 测试

**在修复 P0 问题后，按照 Phase 1 → Phase 4 的路线逐步优化，可将系统从当前的 7.5 分提升至 9 分以上的行业顶尖水平。**

---

## 附录 A: Bug ID 索引

### P0 (3 项)
| Bug ID | 问题摘要 |
|--------|---------|
| BUG-P0-1 | RsaUtils.java final 变量赋值冲突 |
| BUG-P0-2 | Admin api/index.ts 导入缺失 |
| BUG-P0-3 | 小程序 import type 语法问题 |

### P1 (16 项)
| Bug ID | 问题摘要 |
|--------|---------|
| BUG-P1-1 | 评论数不同步 |
| BUG-P1-2 | 子评论数不同步 |
| BUG-P1-3 | 删除评论未递减 |
| BUG-P1-4 | 搜索用 MySQL LIKE |
| BUG-P1-5 | AI 搜索名不副实 |
| BUG-P1-6 | 天阙支付未实现 |
| BUG-P1-7 | WebSocket CORS ✅ |
| BUG-P1-8 | 网关白名单不匹配 |
| BUG-P1-9 | 网关路由目标不存在 |
| BUG-P1-10 | Dashboard 绕过 Service |
| BUG-P1-11 | ShardingSphere 不完整 |
| BUG-P1-12 | ChatController Mass Assignment ✅ |
| BUG-P1-13 | 二手缺担保交易 |
| **BUG-P1-14** | **[新] SecondHandChatController Mass Assignment** |
| **BUG-P1-15** | **[新] RewardController/ActivityController/OperationController Mass Assignment** |
| **BUG-P1-16** | **[新] PaymentCallbackConsumer 幂等与重试冲突** |

### P2 (51 项) — 详见第 5 节
### P3 (25 项) — 详见第 6 节

---

## 附录 B: 已修复 Bug 清单（8 项）

| Bug ID | 修复内容 | 验证状态 |
|--------|---------|----------|
| BUG-P1-7 | WebSocket CORS → 环境白名单 | ✅ 代码确认 |
| BUG-P1-12 | ChatController → DTO | ✅ 代码确认 |
| BUG-P2-9 | 抽奖内存膨胀 → 加权随机 | ✅ 代码确认 |
| BUG-P2-11 | 离线消息补偿 → Redis List + Lua | ✅ 代码确认 |
| BUG-P2-19 | 积分兑换校验余额 | ✅ 代码确认 |
| BUG-P2-20 | 私信 DTO | ✅ 代码确认 |
| BUG-P2-21 | 媒体字段 → V14 迁移 | ✅ 代码确认 |
| BUG-P3-5 | Flyway baseline-version=0 | ✅ 代码确认 |
| BUG-P3-9 | sharedRestClient 超时 | ✅ 代码确认 |
| BUG-P3-11 | 退款回调 SDK 解析 | ✅ 代码确认 |
| BUG-P3-12 | 提现回调 SDK 解析 | ✅ 代码确认 |

---

## 附录 C: 技术栈版本信息

| 层面 | 技术 | 版本 |
|------|------|------|
| Java | JDK | 21 |
| 框架 | Spring Boot | 3.5.16 |
| ORM | MyBatis-Plus | 3.5.12 |
| 安全 | Spring Security 6 | JWT + BCrypt(12) |
| 分库分表 | ShardingSphere | 5.5.0 |
| 搜索 | Elasticsearch | 8.17 |
| 消息队列 | RabbitMQ | Spring AMQP |
| 数据库迁移 | Flyway | 10.20.1 (V1~V14) |
| 前端框架 | Vue | 3.5.40 |
| UI 库 | Element Plus | 2.9.1 |
| 构建工具 | Vite | 6.0.0 |
| 小程序 | Taro | 4.2 |
| 监控 | Sentry/Prometheus/Grafana | - |
| 容器 | Docker + K8s | - |

---

> **报告结束**
> 
> 本报告基于对全部源码的逐行阅读、跨模块数据流追踪、架构模式分析和编译/构建验证。
> 
> 共发现 **95 个 Bug/问题点**（P0×3 + P1×16 + P2×51 + P3×25），其中 11 项已修复，84 项待修复。
> 
> 覆盖范围：后端 5 模块 + 前端 2 端 + Docker + K8s + Nginx + 配置全链路 + PageBuilder + Saga + MQ + Sharding + 安全架构 + 并发竞态 + 性能架构。
