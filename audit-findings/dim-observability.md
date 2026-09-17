# 可观测性维度审计报告（日志 / 指标 / 告警 / 日志 PII 合规）

- 审计日期：2026-09-10
- 审计范围：`server/`（feige-common / feige-service / feige-web 全部主源码）、`server/feige-web/src/main/resources/logback-spring.xml`、`docker/monitoring/`（prometheus.yml、rules/alerts.yml、grafana/provisioning/alerting/*）
- 审计方法：全量 Grep `log.info/warn/error/debug` 语句 + 关键文件精读（GlobalExceptionHandler、MdcRequestFilter、AsyncConfig、BusinessMetrics、logback、Prometheus 告警规则、支付/钱包/管理端关键路径）
- 结论速览：日志 PII 脱敏整体做得较好（手机号/openId/管理员用户名均已脱敏），但存在 **2 处高危红线**（私钥内容、微信 code2session 全量响应体）与 **1 处 traceId 双轨冲突**（X-Trace-Id 响应头与日志 MDC traceId 不一致）；指标侧支付/AI/限流三大域零覆盖；MQ/队列积压完全不可观测。

---

## A 表：日志 PII 合规红线（必修）

| # | 位置 | 日志内容 | PII/敏感字段 | 风险 | 建议脱敏写法 |
|---|------|----------|--------------|------|--------------|
| A1 | `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PayConfigServiceImpl.java:77` | `log.debug("从PayConfig表读取VIP价格: {}", config.getPrivateKeyContent())` | `private_key_content` 字段全文。该列同时被 `DynamicPayConfigManager`（:82,128,206-209）当作**微信支付私钥/证书材料**解析（Base64 解码写临时文件），此处把整列打进日志 | **高（红线）**：dev profile 下 `com.feige=DEBUG`（logback-spring.xml:53）必然输出密钥材料到日志文件 | 删除该日志，或仅输出 `node.size()` / 解析是否成功；任何情况下禁止打印 `privateKeyContent` |
| A2 | `server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java:523` | `log.error("微信code2Session返回空openid: {}", body)` | 微信 code2session 全量响应 Map，异常响应仍可能含 `session_key`（会话密钥，等于把用户登录态钥匙写日志）、`unionid` | **高（红线）**：session_key 落日志 = 可解密用户手机号 | 只打字段存在性与 errmsg：`log.error("code2Session异常响应: keys={}, hasSessionKey={}", body.keySet(), body.containsKey("session_key"))` |
| A3 | `server/feige-service/src/main/java/com/feige/service/domain/content/service/WeChatContentModerationService.java:96` | `log.error("获取微信access_token失败: {}", body)` | 微信 getAccessToken 全量响应体；若返回结构异常（有 access_token 但走了失败分支），access_token 会落日志 | 中：access_token 是 2 小时有效的接口调用凭证 | 只打 `json.path("errcode").asInt()` / `errmsg`；参考同文件 ：93 成功分支已不打印 token |
| A4 | `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/WeChatSubscribeServiceImpl.java:283` | `log.error("获取微信access_token失败: {}", response)` | 同 A3，全量响应 | 中 | 同 A3：仅输出 errcode/errmsg |
| A5 | `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/WeChatWorkServiceImpl.java:63` | `log.error("获取企微access_token失败: {}", response)` | 同 A3（企微 corp access_token） | 中 | 同 A3 |
| A6 | `server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java:550` | `log.warn("开发环境降级为mock模式，返回 mock_open_id_" + code)` | `code` 是微信 `js_code`（登录授权码，一次性）；且用字符串拼接而非占位符（绕过参数化，日志采集脱敏规则难命中） | 低（仅非 prod 生效，:547 有 profile 判断） | `log.warn("开发环境降级为mock模式, codeLen={}", code.length())`；占位符传参 |
| A7 | `server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java:449,452`、`CommentServiceImpl.java:395,398` | `log.info("...@提及通知已发送: from={}, to={}, nickName={}")` | 用户昵称（UGC 自填个人信息公开字段） | 低：昵称本就是公开展示字段，但批量进日志建议评估最小化 | 可保留 userId、去除 nickName，或统一接 `PiiEncryptionService.maskName()` |

**脱敏工具统一化建议**：`PiiEncryptionService`（feige-service，:147 maskName / :164 maskIdNumber / :180 maskPhone）已是权威实现，但各处仍在内联手写脱敏（`UserServiceImpl:215-217` maskedPhone、`UserServiceImpl:599-602` maskOpenId、`AliyunSmsServiceImpl` 本地 maskPhone）。且 feige-common 层（RsaUtils/JwtUtils 等）无法引用 feige-service 的 Bean——建议把纯函数脱敏方法下沉为 feige-common 的静态 `LogMaskingUtils`，全仓统一调用。

**正面达标项**（验证通过，无需整改）：手机号日志全部经 maskedPhone/maskPhone（`UserServiceImpl:227/229/233`、`AliyunSmsServiceImpl:85/89/103/108/113`）；openId 经 maskOpenId（`UserServiceImpl:121/123/536`）；管理员登录 username 经 maskedUsername（`AuthController:148-223`）；日志中未发现身份证、邮箱明文；`ProductionSecurityValidator`、`AliyunSmsServiceImpl:54/58` 等密钥校验日志只提示"未配置"不打印值。

---

## B 表：排障能力缺口

### B1. traceId 双轨冲突（高优先）

`MdcRequestFilter`（feige-web/security）已在请求入口生成 traceId（优先取上游 `X-Trace-Id` 头）写入 MDC 并返回 `X-Trace-Id` 响应头，logback pattern（logback-spring.xml:11/25/42）也已含 `[%X{traceId:-}]`。**但** `GlobalExceptionHandler`（feige-common/exception，:51、:326）在 `handleBusinessException` / `handleException` 中另起炉灶 `UUID.randomUUID().substring(0,8)` 自造 8 位 traceId 并**覆盖** `X-Trace-Id` 响应头。后果：前端/调用方拿到响应头的 traceId 在日志里**查不到**（日志里只有 MDC 的那个），AM2 修复的"按 traceId 排查"形同虚设。修复：handler 改读 `MDC.get("traceId")`，删除自造逻辑；顺带补齐其余 12 个 handler（校验/认证/404 等）未返回 X-Trace-Id 的不一致。

### B2. 异步线程 MDC 丢失（高优先）

| # | 位置 | 问题 |
|---|------|------|
| B2-1 | `feige-web/config/AsyncConfig.java:25-64` | `taskExecutor` / `ioExecutor` 两个 ThreadPoolTaskExecutor 均**未设置 TaskDecorator** → 所有 `@Async` 方法（`DomainEventMetricsListener:29/42`、`GrowthScoreEventListener:30` 等）的日志 traceId/userId/schoolId 全空 |
| B2-2 | `feige-service/.../domain/ai/service/impl/AIChatSessionServiceImpl.java:49-58` | 自建 `ai-chat-persist` 守护线程池，会话落库日志无任何 MDC |
| B2-3 | `feige-web/controller/AIController.java:57-60` | SSE 转发线程池为裸 `new ThreadPoolExecutor`（CallerRunsPolicy），`CozeServiceImpl` 流式全程日志（:216 "Coze对话完成" 等）无 traceId |
| B2-4 | MQ 消费者（PaymentCallbackConsumer/EsIndexConsumer/NotificationConsumer/DeadLetterConsumer）与 ShedLock 定时任务 | 消费/调度线程天然无请求 MDC（可接受），但建议生产者在消息 header 携带 traceId、消费者入口恢复到 MDC，实现"一笔支付从回调到入账"全链路一个 ID 串起来 |

修复建议：写一个 `MdcTaskDecorator`（复制 `MDC.getCopyOfContextMap()`，任务内 set/finally remove），`AsyncConfig` 两个 executor `setTaskDecorator(...)`；AIController 与 persistExecutor 包装 Runnable。

### B3. catch 吞异常 / 静默失败（抽样 10 个最关键）

| # | 位置 | 现象 |
|---|------|------|
| 1 | `CozeServiceImpl.java:207-209` | SSE 流式循环里 `catch (Exception e) { // 忽略解析错误的行 }` **完全无日志无计数** → AI 回复内容/usage token 可能静默丢失且无任何现场 |
| 2 | `SensitiveWordServiceImpl.java:99-101` | 敏感词加载 `catch (Exception e) { // 重复词跳过 }` 静默；若因脏数据大面积跳过无感知 |
| 3 | `TopicService.java:240-242` | Redis 删缓存失败静默（有 TTL 兜底注释，建议至少 debug 日志） |
| 4 | `FocusServiceImpl.java:376-378` | 关注计数缓存失效 best-effort 静默 |
| 5 | `NotificationConsumer.java:87` | `log.error("NACK失败: {}", nackEx.getMessage())` — NACK 失败 = 消息可能**彻底丢失**，仅 getMessage 无堆栈无消息体 |
| 6 | `EsIndexConsumer.java:67` | 同上，ES 索引消息 NACK 失败静默丢失 |
| 7 | `DeadLetterConsumer.java:129` | 死信 ACK 失败仅 getMessage —— 死信处理链路的最后一道兜底自身失败无现场 |
| 8 | `PayCallbackHelper.java:69,105` | 微信支付回调**验签/解析失败**只打 `e.getMessage()`，无堆栈无请求体摘要 —— 支付安全事件排查第一现场缺失 |
| 9 | `ContentRecommendationService.java:129,172,190` | 三路召回失败仅 WARN + getMessage，降级为空列表无堆栈，推荐效果劣化不可见 |
| 10 | `UserServiceImpl.java:689,698` | 清除 RefreshToken / session_key 缓存失败仅 WARN + getMessage（登出/封禁后 token 仍有效的安全相关场景无堆栈） |

### B4. log.error 不带堆栈（全仓 19 处，抽 10 个最关键）

`grep -E 'log\.error\("[^"]*\{\}", e\.getMessage\(\)\);'` 全仓主源码命中 19 处。最关键 10：

1. `feige-web/controller/PayCallbackHelper.java:69`、`:105`（支付回调验签）
2. `feige-service/.../user/service/PiiEncryptionService.java:98`、`:135`（PII 加解密失败——直接导致落库失败或读取为 null，必须看堆栈定位密钥问题）
3. `feige-service/.../content/service/WeChatContentModerationService.java:101`、`:174`、`:226`（内容审核失败，Fail-Closed 拒绝用户内容）
4. `feige-service/.../social/service/impl/WeChatSubscribeServiceImpl.java:286`
5. `feige-service/ai/ManualReviewQueueWorker.java:59`（人工审核队列消费失败）
6. `feige-web/controller/AdminController.java:100,138,172`（平台统计/批量审核/用户状态变更失败——管理端敏感操作）
7. `feige-common/security/RsaUtils.java:144`（RSA 解密失败，登录链路）
8. `feige-web/controller/WeChatController.java:282`、`:339`
9. `feige-service/.../domain/ai/service/impl/EsSearchServiceImpl.java:89`（ES 降级判定）
10. `feige-web/ws/WebSocketHealthIndicator.java:32`（健康检查失败会被 actuator health 聚合，无堆栈难定位）

修复约定：`log.error("...: key={}", key, e)` —— 最后一个参数直接传异常对象。

### B5. 关键业务事件可追溯性（业务单号 + 操作者）

**已达标（正面）**：支付回调主链路（PaymentServiceImpl:1583/2342/2416 等均带 orderNum/refundNum/outDetailNo）；钱包每一笔变更带 userId/amount/balance（WalletServiceImpl:108/460/486、UserWalletServiceImpl:110/240）；管理员调整余额带 operator（WalletServiceImpl:460）；管理员 AI 积分充值带 operator+orderNum（AIController:117）；跑腿管理员取消带 operator（ErrandOrderServiceImpl:423）；跑腿申诉仲裁带 operator（AdminErrandController:140）；死信告警落补偿表带 orderNum/userId（DeadLetterConsumer:269）。

**缺失点**：

| # | 位置 | 缺失 |
|---|------|------|
| 1 | `SecondhandServiceImpl.java:约1465`（adminForceRelease） | `log.info("管理员强制放款(含打款): id={}, admin=system", id)` —— **硬编码 admin=system**；`AdminSecondhandController.java:234/241` 调用 `adminForceRelease(id)` / `adminForceRefund(id)` 时未传 adminId（同文件 :116 adminDeleteItem 却传了 SecurityUtils.getCurrentUserId()）→ **资金类强制退款/放款无法追责到人** |
| 2 | `AdminUserController.java:70` | 封禁用户只打 userId（被封者），无操作管理员 ID |
| 3 | `AdminErrandController.java:172` | 删除跑腿订单无 operator |
| 4 | `AdminSchoolController.java:113` | 删除学校（高危操作）无操作者 |
| 5 | `AdminLotteryController.java:88,105` | 强制开奖 / 删除抽奖活动无操作者 |
| 6 | `AdminRewardController.java:140` | 删除悬赏无操作者 |
| 7 | `AdminBlockController.java:56` | 解除拉黑无操作者 |
| 8 | `PaymentServiceImpl.java:1583` | 支付成功回调完成只打 orderNum，无 userId/amount（金额入账审计需回表） |
| 9 | `PaymentServiceImpl.java:2342` / `:2416` | 退款/提现回调完成只打单号，无 userId/amount |
| 10 | 登录失败路径 | `UserServiceImpl:244` 手机号登录 RSA 解密失败无 userId/手机号摘要；微信登录失败分支（:519 抛出前）无 warn 日志 |

---

## C 表：指标与告警建议清单

### C1. BusinessMetrics 现有指标清单（feige-service/config/BusinessMetrics.java，17 系列）

`feige_content_published_total{school,type}`、`feige_content_deleted_total`、`feige_content_liked_total`、`feige_content_viewed_total`、`feige_content_search_total{source}`、`feige_content_publish_duration{type}`、`feige_user_login_total{method,result}`、`feige_user_active_count`、`feige_user_total_count`、`feige_trade_published_total`、`feige_trade_order_created_total{result}`、`feige_trade_order_completed_total`、`feige_trade_total_amount_cents`、`feige_comment_published_total`、`feige_comment_liked_total`、`feige_errand_order_created_total`、`feige_activity_signup_total`、`feige_event_published_total{eventType}`、`feige_event_failed_total{eventType}`

**现状缺陷（已有指标未生效）**：
- `incrementUserLogin` 仅在成功路径被调用（`UserServiceImpl:175,325` 均 `success=true`）→ **登录失败率永远为 0**，method=failure 序列不存在；
- `incrementErrandOrderCreated` / `incrementEventFailed` **无任何生产调用方**（仅测试引用）→ 指标恒 0。

### C2. 指标缺口清单

| # | 缺口 | 建议 |
|---|------|------|
| 1 | 支付成功率 / 回调处理时延：**支付域零指标** | `feige_payment_callback_total{result}`、`feige_payment_callback_duration`（Timer）、`feige_refund_total{result}`、`feige_withdraw_total{result}` |
| 2 | 补偿表积压深度（payment 补偿重放 / 提现退回 / 退款回补三张补偿表） | Gauge `feige_payment_compensation_backlog{type}`，挂到 PaymentScheduledTasks 每轮扫描时更新 |
| 3 | AI 调用数与 token：**AI 域零指标**（domain/ai 无任何 Counter/Timer） | `feige_ai_chat_total{result}`、`feige_ai_tokens_total`（CozeServiceImpl 已有 usageTokens[0] 现成数据，:216 处顺手埋点） |
| 4 | 登录失败上报 | 所有登录失败分支补 `incrementUserLogin(method,false)`（现仅成功计数） |
| 5 | 限流触发次数：`RateLimitAspect.java:92` 仅打 WARN 日志 | `feige_ratelimit_rejected_total{name}` Counter |
| 6 | 管理员敏感操作计数 | `feige_admin_action_total{action,operatorSchool}`（封禁/强制退款/仲裁/删除） |
| 7 | MQ 死信/积压不可见：prometheus.yml **无 rabbitmq-exporter job** | docker/monitoring 增加 rabbitmq exporter（rabbitmq_prometheus 插件即可），补队列深度/DLQ 指标 |
| 8 | 修复僵尸指标 | 给 incrementErrandOrderCreated / incrementEventFailed 接上调用方，或删除避免误导看板 |

### C3. 告警缺口清单

现状：`docker/monitoring/prometheus.yml` **已定义** `rule_files: /etc/prometheus/rules/alerts.yml`（服务 down / JVM 堆·线程·GC / MySQL 连接·慢查询·复制 / Redis 内存·连接 / 主机 CPU·磁盘·容器重启 / Blackbox 七类）；Grafana Unified Alerting 另有 21 条（HTTP 5xx 率、P99、ERROR 日志突增、WARN 堆积、堆栈检测、OOM 风险等，通知走飞书/钉钉 webhook）。注意：Prometheus 本体未配置 `alerting:` 段（无 Alertmanager），告警出口完全依赖 Grafana UA——单点，建议在 README 标注或补 Alertmanager。

**缺失的业务告警（建议新增 rules 文件 `docker/monitoring/rules/business-alerts.yml`，本次不实施）**：

| # | 告警 | 建议 expr |
|---|------|-----------|
| 1 | 支付回调停滞 | `rate(feige_payment_callback_total[10m]) == 0 and increase(http_server_requests_seconds_count{uri="/api/payment/notify"}[10m]) > 0`（或补偿表 backlog Gauge 连续 >0 持续 15m） |
| 2 | 补偿表积压 | `feige_payment_compensation_backlog > 0 for 15m` |
| 3 | 支付/退款/提现失败率 | `rate(feige_payment_callback_total{result="failure"}[5m]) / rate(feige_payment_callback_total[5m]) > 0.05` |
| 4 | 死信队列积压 | `rabbitmq_queue_messages{queue="feige.dlx.queue"} > 0 for 5m`（需先补 exporter） |
| 5 | 登录失败率突增（撞库/爆破） | `rate(feige_user_login_total{result="failure"}[5m]) > 阈值` |
| 6 | 限流高频触发 | `rate(feige_ratelimit_rejected_total[5m]) > 阈值` |

另：`grafana/provisioning/alerting/alerts.yml:4` 注释宣称覆盖"支付失败率/限流"，但实际 21 条 title 中**不存在**这两条 —— 注释与实现不符，需修正或补齐。

---

## D 表：日志配置问题（logback-spring.xml）

| # | 位置 | 问题 | 建议 |
|---|------|------|------|
| 1 | logback-spring.xml:83-88 | prod `ASYNC_FILE`：`neverBlock=true` + `queueSize=512` + `discardingThreshold=0` → 队列满时**静默丢弃**日志；ERROR 也走该 appender（root 同时挂 ASYNC_FILE/ASYNC_ERROR），事故高峰期主 JSON 文件反而丢关键日志（ASYNC_ERROR 未配 neverBlock 会阻塞兜底 error.log，但主文件与 error 文件内容可能不一致） | queueSize 提升至 4096+；或 neverBlock 仅对 INFO/WARN，ERROR 走阻塞路径；增加 appender 丢弃计数指标 |
| 2 | logback-spring.xml:96-100 | prod root=WARN、com.feige=INFO —— 本身合理；但文件头 `springProperty LOG_LEVEL`（:6）在 prod 分支未被引用（硬编码），调整级别必须改 XML 重打包 | prod 分支 root/	logger 级别引用 `${LOG_LEVEL}` |
| 3 | logback-spring.xml:18-23,62-67 | 滚动策略：主文件 100MB/30 天/5GB cap、错误文件 50MB/90 天/2GB cap —— 容量合理；但**保留期**：支付类系统敏感操作日志通常要求 ≥180 天（等保/审计），30 天偏短；且若 A 表 PII 问题不修，30 天内日志都在泄露窗口 | 区分 audit 日志（登录/支付/管理操作）单独 appender 保留 ≥180 天，或确认归档到对象存储 |
| 4 | logback-spring.xml:53-54 | dev profile 打开 `org.springframework.security=DEBUG` + `com.feige=DEBUG` —— dev 限定可接受，但叠加 A1（debug 打印私钥）使 dev 日志成为密钥泄露面 | 修复 A1 后保留 |
| 5 | GlobalExceptionHandler（见 B1） | X-Trace-Id 响应头被异常处理器覆盖为自造 8 位 UUID，与日志 MDC traceId 不一致 | handler 读 MDC |
| 6 | logback-spring.xml:75-78 | prod JSON encoder `includeMdcKeyName` 白名单含 requestId/traceId/userId/schoolId —— 正确；但 dev 纯文本 pattern（:11）未含 `requestId`，两环境关联字段不一致 | dev pattern 补 `[r:%X{requestId:-}]` |

---

## 统计

| 表 | 项数 | 高危 | 中 | 低 |
|----|------|------|----|----|
| A 日志 PII 合规红线 | 7 | 2（A1 私钥内容、A2 session_key 响应体） | 3（A3/A4/A5 access_token 响应体） | 2（A6/A7） |
| B 排障能力缺口 | 5 类 | 2（B1 traceId 双轨、B2 异步 MDC 丢失） | 3（吞异常 10 例、error 无堆栈 19 处抽 10、可追溯缺失 10 处） | — |
| C 指标与告警 | 8 指标缺口 + 6 告警缺口 + 4 现有指标失效项 | 2（支付域零指标、MQ/队列不可观测） | — | 其余为建议项 |
| D 日志配置 | 6 | 1（D1 neverBlock 静默丢日志） | 2（D3 保留期、D5 traceId 覆盖） | 3 |

**总计 46 项发现：高危 7、中危 8、其余为改进建议。必修 Top5：A1、A2、B1、B2-1（TaskDecorator）、C2-1/2（支付指标+补偿积压告警）。**
