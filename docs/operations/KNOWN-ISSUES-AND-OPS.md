# 已知问题与运维事项（历史归档）

> **退役声明（V2-only）**：本文的缺口、补偿流程和配置键来自旧应用，不能用来判断 V2 是否可上线。当前 V2 的缺口与操作步骤只以 [`V2-OPERATIONS.md`](./V2-OPERATIONS.md)、[`V2-RELEASE-CHECKLIST.md`](./V2-RELEASE-CHECKLIST.md) 和 [`V2-RECOVERY-DRILL.md`](./V2-RECOVERY-DRILL.md) 为准。

> 适用版本：以当前工作树为准（2026-09-09 编写）。本文把两轮全库审计（`audit-findings/r01~r19`、`v2-d1~d5`）中"需要运维动作 / 人工介入 / 产品决策"的事项收编为一份可执行手册。每条都在编写时用 grep/读码复核了**当前代码状态**，与审计报告原文的行号不一定一致，以本文引用的类名/方法名为准。
>
> 相关文档：[发布与回滚手册](./RELEASE-AND-ROLLBACK.md) · [数据库迁移说明](./DATABASE-MIGRATIONS.md) · [管理端接口清单](../admin-api.md) · [审计报告索引](../README.md)

---

## 1. 密钥轮换规程

### 1.1 背景：CommonApi 配置接口曾无白名单整体返回

`GET /v1/common/config` 与 `GET /v1/common/config/{key}` 在 r09-BUG-1（P0）修复前会把 schoolId=0 的全部全局配置 + 本校全部配置整体返回给任意登录用户，而 `BbsConfigServiceImpl.saveOrUpdateConfig` 对 `aiApiKey/apiSecret/secretKey/privateKey` 等字段**明文落库**。因此以下密钥应视为**历史上可能已泄露**：

| 密钥 | 存放位置 | 当前防护 |
|---|---|---|
| 微信小程序 AppSecret（`mini_app_config.appSecret` / `WECHAT_APP_SECRET`） | `bbs_config` / `.env` | `CommonApiController.CLIENT_ALLOWED_CONFIG_KEYS` 白名单已落地（非白名单键 403） |
| AI/第三方 API Key（`aiApiKey`、Coze Token） | `bbs_config` / `.env` | 同上 |
| `offline_verification_code`（线下校友认证码） | `bbs_config` | 同上；仍建议改独立表仅服务端读 |

### 1.2 轮换 SOP（上线前必做一次，之后按季度或泄露事件触发）

| 步骤 | 动作 | 备注 |
|---|---|---|
| 1 | 微信公众平台重置 AppSecret；更新 `.env` `WECHAT_APP_SECRET` 与 `bbs_config` 中 `mini_app_config` | 重置后旧 Secret 立即失效，需与发布同窗口 |
| 2 | Coze 平台重新生成 Token；更新 `COZE_TOKEN` 与 `bbs_config.aiApiKey` | |
| 3 | 重新生成 `JWT_ACCESS_SECRET` / `JWT_REFRESH_SECRET`（`openssl rand -base64 48`） | 会使全部在线用户下线，安排在低峰 |
| 4 | 重新生成 `PHONE_HMAC_SECRET`？**不要轮换** | 该密钥用于手机号哈希索引（`bbs_user.phoneHash`），轮换会使全部存量哈希失配；仅在确认泄露且能全量重算时才动 |
| 5 | `SCHOOL_ENCRYPT_AES_KEY`（School 表 appSecret 加密）：轮换需先用旧 key 解密存量再用新 key 加密 | 无自动重加密工具，需写一次性脚本 |
| 6 | 更换 `offline_verification_code` 各校配置值 | 直接在管理端配置修改 |
| 7 | 数据库 / Redis / RabbitMQ / ES 密码按 [.env.example](../../.env.example) 逐项更新 | 需同步 `docker/monitoring/.env` 中 `REDIS_PASSWORD`、`MYSQL_MONITOR_PASSWORD` |
| 8 | 轮换后核对：登录、支付回调验签、AI 对话、搜索四条链路 | |

---

## 2. 资金类人工介入 SOP

### 2.1 "仅人工"补偿记录的来源与流转

资金补偿表 `bbs_payment_compensation`（V15 创建；列：`order_num`、`user_id`、`amount`、`comp_type`、`related_id`、`status`、`fail_reason`、`retry_count`）。`comp_type` 分两类：

| 类别 | comp_type | 自动重放 | 写入点 |
|---|---|---|---|
| 自动补偿 | `RECHARGE`、`ESCROW_RELEASE`、`ADMIRE_SETTLE`、`AI_TOKEN`、`TRANSFER_REFUND`、`ERRAND_FULFILL`、`REFUND_FAIL_RESTORE`、`AI_TOKEN_REFUND_RESTORE`（`PaymentServiceImpl.retryCompensations` switch 分支） | `PaymentScheduledTasks.retryCompensations()` 每 5 分钟重放 50 条，失败 10 次后 `status=2` | 各业务履约/打款/退款回补失败分支 |
| **仅人工** | `PAYMENT_DLX`、`TRANSFER_RECONCILE`（`PaymentCompensationService.MANUAL_ONLY_COMP_TYPES`） | **不会自动执行资金操作**。`findPending` 已排除它们（D3-07 修复），每轮只对 10 条递增 `retry_count`，达 10 次后封存 `status=2` 供人工核对 | `DeadLetterConsumer.persistPaymentDeadLetter`（死信重投 3 次仍失败）；`PaymentServiceImpl.handleTransferSuccess` 迟到成功回调命中已回补记录（疑似重复支出） |

`status` 语义：`0` 待处理，`1` 已补偿，`2` 已放弃/封存。**仅人工类型无论 0 还是 2 都必须有人闭环**，封存只是为了不阻塞自动补偿批次。

### 2.2 巡检 SQL（建议每日）

```sql
-- 待人工处理的死信与对账记录（含已封存）
SELECT id, comp_type, order_num, user_id, amount, status, retry_count, fail_reason, create_time
FROM bbs_payment_compensation
WHERE comp_type IN ('PAYMENT_DLX', 'TRANSFER_RECONCILE')
  AND status IN (0, 2)
ORDER BY create_time;

-- 自动补偿已放弃（10 次失败）的记录，同样需人工
SELECT id, comp_type, order_num, amount, fail_reason
FROM bbs_payment_compensation
WHERE status = 2 AND comp_type NOT IN ('PAYMENT_DLX', 'TRANSFER_RECONCILE');
```

### 2.3 处理流程

| comp_type | 含义 | 人工动作 |
|---|---|---|
| `PAYMENT_DLX` | 支付回调类消息（FULFILL_RETRY / RIDER_INCOME_COMPENSATE 等）进入死信并重投 3 次仍失败 | ① 用 `order_num` 查 `bbs_pay_record` 当前 `payState`；② 到微信商户平台核对该单真实支付状态；③ 若已支付但业务未履约：按 `orderType` 在管理端手工推进（跑腿单改状态 / 二手放款 / 钱包入账走管理员补单接口）；④ 处理完 `UPDATE ... SET status=1, fail_reason=CONCAT(fail_reason,' | 人工闭环 by <who>')` |
| `TRANSFER_RECONCILE` | 提现转账：本地已按失败回补余额，但微信随后回调成功 → **用户可能既拿到转账又被回补余额（双倍支出）** | ① 用 `order_num`（outDetailNo）在微信商户平台「商家转账」查明细真实状态；② 若确实转账成功：从用户钱包扣回等额余额（管理员钱包调整），或联系用户追回；③ 记录处理结论到 `fail_reason`，`status=1` |
| 其他 `status=2` | 自动补偿 10 次失败 | 看 `fail_reason` 定位根因（多为钱包记录不存在 / 订单状态异常），修复后可 `UPDATE status=0, retry_count=0` 让定时任务重放，或手工入账后置 1 |

**禁止**：直接删除补偿记录；在未核对微信侧真实状态前手工打款。

### 2.4 对账覆盖现状（D3-08）

| 场景 | 是否有自动兜底 | 依据 |
|---|---|---|
| 支付成功但跑腿单仍 PENDING | 有：`PaymentScheduledTasks.reconcileErrandFulfillment()` 每 10 分钟扫创建超 5 分钟的 PAID 支付单重放履约 | `PaymentServiceImpl.reconcileErrandFulfillment` |
| PENDING 支付单长期锁定二手商品 | 有：`closeExpiredPendingPayments()` 每 10 分钟对创建超 30 分钟的 PENDING 单先微信 closeOrder 再本地关单释放 | 同上 |
| 各类履约失败落补偿表 | 有：`retryCompensations()` | 同上 |
| **提现转账 afterCommit 崩溃**：提现单停留 REFUNDING、骑手余额冻结、无微信回调 | 有（V54 批次，纯告警）：`reconcileStuckWithdrawals()` 每 15 分钟扫提现超 30 分钟仍 REFUNDING 的提现单（orderType=WITHDRAW），逐条 log.error 标记需人工核对，**不自动操作资金**（不回补/不改状态/不落补偿表） | `PaymentServiceImpl.reconcileStuckRefundingWithdrawals` |
| **担保打款管线失效**：二手已成交(orderState=2) escrow=0(托管中) 超 7 天未被 autoConfirmEscrow 推进 | 有（V54 批次，纯告警）：`reconcileEscrowUnsettled()` 每 15 分钟扫描，逐条 log.error 需人工介入；escrow=1 CAS 推进后的打款失败另由 ESCROW_RELEASE 补偿链路重放 | `PaymentServiceImpl.reconcileEscrowUnsettledOrders` |
| **骑手入账 afterCommit 崩溃**：跑腿单 FINISHED 但骑手收入未入账 | **无专项比对任务**（依赖 RIDER_INCOME 补偿/死信链路重放兜底） | `PaymentScheduledTasks` 类注释 |

提现与担保两类缺口自 **V54 批次**起已有定时对账任务（纯告警），下述人工巡检 SQL 保留用于人工复核/ drill-down 与告警核实；骑手入账仍需人工巡检：

```sql
-- 提现单超 30 分钟仍 REFUNDING（payState=3 且 orderType=WITHDRAW）— V54 起由 reconcileStuckWithdrawals 每 15 分钟自动告警
SELECT orderNum, userId, amount, createTime FROM bbs_pay_record
WHERE orderType = 'WITHDRAW' AND payState = 3 AND createTime < NOW() - INTERVAL 30 MINUTE;

-- 跑腿单已完成但无骑手收入流水（按 order id 关联钱包流水表，字段名以实体为准）
-- 二手 escrow=1（已放款）但卖家钱包无对应入账
```

发现后按 2.3 的 `TRANSFER_RECONCILE` / `PAYMENT_DLX` 同样流程处理，并手工写入一条补偿记录留痕。

---

## 3. 定时任务清单（ShedLock 保护）

| 类 | 方法 | 周期 | 作用 |
|---|---|---|---|
| `PaymentScheduledTasks` | `retryCompensations` | 5 分钟 | 自动补偿重放 + 仅人工类型老化 |
| | `reconcileErrandFulfillment` | 10 分钟 | 跑腿履约对账 |
| | `closeExpiredPendingPayments` | 10 分钟 | 超时支付单关单释放商品 |
| | `reconcileStuckWithdrawals` | 15 分钟 | 提现 REFUNDING 超 30 分钟对账（纯告警，不自动操作资金） |
| | `reconcileEscrowUnsettled` | 15 分钟 | 二手已成交 escrow=0 超 7 天未推进对账（纯告警，不自动操作资金） |
| `UserScheduledTasks` | — | 见类内注释 | 账号注销冷静期等 |
| `ManualReviewQueueWorker` | — | 见类内注释 | 人审队列消费 |
| `PageTemplateReleaseOutboxWorker` | — | 见类内注释 | 页面模板发布 outbox |
| `ShardingDataConsistencyChecker` | — | 每小时（`SHARDING_CONSISTENCY_CHECK_ENABLED=true` 时） | 分表/单表行数一致性 |
| `BusinessGaugeUpdater` | — | 见类内注释 | 业务指标 Gauge 刷新 |
| `ContentServiceImpl` / `ClockInServiceImpl` / `EduSystemServiceImpl` | 各自 `@Scheduled` | 见类内注释 | 阅读量回写、打卡、教务会话清理等 |

多实例部署依赖 `ShedLockConfig`（Redis LockProvider）；Redis 不可用时任务会**全部跳过**而不是重复执行，属于 fail-safe，但需要监控 Redis 可用性。

---

## 4. 消息队列运维

| 事项 | 现状 | 运维动作 |
|---|---|---|
| AI 审核队列 ACK 模式 | `feige.ai.content.moderation.queue` 等 AI 队列使用 `aiListenerContainerFactory`（AUTO ACK，异常自动 nack → DLX）；其余队列手动 ACK | 升级自 r10-BUG-1 修复前版本时，先清理历史积压的未 ACK 消息（重启消费者即可释放） |
| payment 队列参数变更 | `feige.payment.callback.queue` 已移除 `x-message-ttl` | 从旧环境升级**必须在维护窗口删队列重建**，见 [RELEASE-AND-ROLLBACK.md 第 6.1 节](./RELEASE-AND-ROLLBACK.md#61-rabbitmq-队列参数变更必须删队列重建) |
| DLX 处理 | `DeadLetterConsumer` 对 payment.callback 类死信按自定义计数重投 3 次回 `feige.topic.exchange`，超限落 `PAYMENT_DLX` 补偿记录；其他类型死信记日志 ACK | 监控 `feige.dlx.queue` 深度；出现 `PAYMENT_DLX` 记录按第 2 节处理 |
| Publisher confirm | `application.yml` 已配 `publisher-confirm-type: correlated` + `publisher-returns`；未到达 Exchange / 路由失败会通过 `AlertService` 钉钉告警 | 配置 `ALERT_DINGTALK_*` 才能收到告警 |
| 私有帖 ES 索引死信噪音（V2-D2-11） | **已修**：`EsIndexConsumer` 对 `CONTENT_NOT_FOUND`（私有或已删除帖子）正常 ACK 并跳过索引 | 仍需监控 DLQ；真实 ES/数据库异常继续 NACK 进入死信，不得按噪音清理 |

---

## 5. Elasticsearch 运维

| 事项 | 现状 | 运维动作 |
|---|---|---|
| 启用条件 | 双条件：`docker compose --profile es up -d` **且** `ES_ENABLED=true`；否则搜索走 MySQL LIKE 降级 | 发布说明写明；只起容器不等于启用 |
| TLS | ES 容器自签 HTTPS。`HTTP_SSL_INSECURE=true` 可跳过校验（仅开发/自签场景） | **生产禁止长期 `HTTP_SSL_INSECURE=true`**，改为导入 ES CA 到 trustStore |
| 应用账号 | `docker/elasticsearch/create_es_user.sh` 用 `ES_APP_PASSWORD` 创建 `feige_app`（r19-BUG-22 修复：不再是 JSON 字面量） | 首次启用 ES 后执行一次 |
| 索引 | `feige_content`（帖子）、`feige_secondhand`（二手）均由 `EsSearchServiceImpl` 在首次写入时自动建索引（含 mapping） | — |
| 二手索引写入 | r06-BUG-7 修复后 `SecondhandServiceImpl.indexSecondhandQuietly / deleteSecondhandQuietly` 在发布、擦亮、状态变更、删除时同步索引 | — |
| **二手索引全量重建** | **无内置全量重建任务/接口**（`EsSearchService.batchIndex` 仅面向 Content） | 启用 ES 时若已有存量二手商品：① 写一次性脚本遍历 `bbs_second_hand_order`（`order_state` 在售）逐条调用 `esSearchService.indexSecondhand`；或 ② 临时在管理端加受保护接口；③ 或接受"仅新商品可搜"直至存量自然翻新。**上线前必须决策** |
| 帖子索引全量重建 | `EsSearchService.batchIndex(List<Content>)` 存在但无调度/接口 | 同上，需脚本或临时接口触发 |
| 降级压测 | `ES_ENABLED=false` 时 LIKE 查询在大表上无索引 | 不启用 ES 则需确认压测可接受 |

---

## 6. Sharding 运维

默认**不启用**。启用前置四步、`WORKER_ID`、`SHARDING_CONSISTENCY_CHECK_ENABLED` 观察期与回滚见 [DATABASE-MIGRATIONS.md 第 6 节](./DATABASE-MIGRATIONS.md#6-sharding-迁移专节)。

补充（A-06 已修，2026-09-09）：`.env.example` 幽灵变量清单已移除 `WORKER_ID`，并在"分片一致性校验"节补充注释——`application-sharding.yml`（feige-web:260 / feige-service:244）读取 `${WORKER_ID:1}`，**sharding + 多实例时必须显式配置**（各实例取不同值），否则雪花 ID 冲突。

---

## 7. 教务系统 HTTPS 强制默认（破坏性变更）

| 项 | 说明 |
|---|---|
| 变更点 | `EduSystemServiceImpl` 对非 `https://` 的 `EDU_SYSTEM_LOGIN_URL` fail-fast 抛 `SERVICE_UNAVAILABLE`；`EduSystemProperties.allowInsecure` 默认 `false` |
| 影响 | 以 HTTP 教务地址运行且未配置 `passwordEncryptMode=rsa-zhengfang` 的存量部署，升级后**课表导入/教务绑定全部失败** |
| 自动兜底 | 仅覆盖正方原生表单（检测 `mm` 字段自动切 rsa），不覆盖纯 HTTP CAS 站点 |
| 处置选项 | ① 教务地址切 HTTPS（推荐）；② 配置 rsa 加密模式；③ 显式 `edu-system.allow-insecure=true`（明文提交学生账号密码，不推荐） |
| 发布义务 | 发布说明中醒目标注；`.env.example` 当前示例地址即为 `http://jwsys.gdpu.edu.cn/...`，按默认部署会触发该阻断 |

---

## 8. AI 资源点（AI_TOKEN）充值换算

| 项 | 现状 |
|---|---|
| 服务端换算 | `PaymentServiceImpl.yuanToTokens`：**1 元 = 100 资源点**（`HALF_UP` 取整） |
| 依据 | 小程序充值页 `package_misc/pages/recharge` 基准档 100 点=1 元 / 500 点=5 元；10 元/25 元档的"额外赠送"被视为**前端展示层营销让利**，服务端按基准价入账 |
| 履约与退款 | 支付回调 `case "AI_TOKEN"` 入账（幂等键 orderNum）；退款经 `aiTokenService.refundRestoreTokens` 反算扣回（V2-D3-04 已修） |
| 管理员补单 | `POST /v1/ai/token/recharge?targetUserId=&amount=&orderNum=`（`AIController`，ADMIN） |
| **待产品确认** | 若产品希望 10 元/25 元档真实多发资源点（而非仅展示），需把套餐→点数映射下沉到服务端（按 orderNum 关联套餐 id），并同步修改 `yuanToTokens` 与前端文案；当前实现下用户按高档位付款只会得到基准点数，存在客诉风险 |

---

## 9. 监控与告警事项

| 事项 | 现状 | 备注 |
|---|---|---|
| MySQL 监控账号弱口令 | **已移除**：原 `07_mysql_monitor_user.sql` 硬编码 `monitor_pass` 已删除，改为 `07_mysql_monitor_user.sh` 从 `MYSQL_MONITOR_PASSWORD` 注入（r19-BUG-17） | 需与 `docker/monitoring/.env` 及 `mysqld-exporter.my.cnf` 三处一致 |
| Grafana 弱口令模板 | **已移除**：`docker/monitoring/.env` 所有密码留空，compose 用 `${VAR:?}` 强制填写（r19-BUG-25） | 首次启动监控栈必填 |
| `/actuator/prometheus` 匿名放行 | 应用侧匿名放行，`docker/nginx/nginx.conf` 两个 server 已 `location ^~ /actuator` 拒绝公网（V2-3 修复）；Prometheus 走容器网络直连 `backend:8082` | K8s 路径需在 Ingress 同样拒绝 `/actuator` |
| 慢查询日志目录 | `install -d -o 999 -g 999 logs/mysql`，蓝绿脚本会尝试 | 无 root 时手动 |
| 监控栈采集目标 | 需与主栈同网络（`feige-net`）按服务名抓取，不能用 `host.docker.internal`（r19-BUG-16） | 以 `docker/monitoring/prometheus.yml` 现状为准 |
| 限流真实性 | `TRUSTED_PROXY_PREFIXES` 必须按 nginx/ingress 网段配置，否则 `ClientIpUtils` 不信任 XFF，限流按代理 IP 计 | 生产必配 |
| 支付回调 IP 白名单 | `PAYMENT_CALLBACK_IP_WHITELIST` 生产必填，空值在 prod profile 下**阻断启动** | 生产必配；覆盖 `paySuccess`/`refundSuccess`/`transferSuccess`/`virtual/callback` 四个回调端点（V4-R3 起 virtual/callback 由"仅 SDK 验签"纳入 IP 白名单 + 验签双防护），白名单须按微信支付回调网段配置 |
| 微信消息推送回调 | `POST /v1/wx/push` 支持明文与加密两种模式验签（V2-5 已修），Token 未配置时 fail-closed | 需在微信后台配置回调 URL/Token/EncodingAESKey，并在应用配置对应 `wechat.push.*` |

---

## 10. 已知未修问题登记簿

状态说明：**已修** = 当前代码已核实修复；**部分** = 主体修复、有明确残留；**未修/接受风险** = 需排期或明确接受；**待决策** = 需产品/运维决策。

| 编号 | 来源 | 问题 | 状态 | 依据 / 备注 |
|---|---|---|---|---|
| V61-03 | 密保改造复审 | 设置密保问题只需登录态，不需二次确认 | **已修（2026-09-19 批次）** | 原 `PUT /v1/user/security-questions` 只校验"已登录 + 两题两答非空"，即可覆盖已有密保。这与 `/admin/forgot-password` 组合成一条升级链：一个被盗的 access token 可以先设密保，再用密保走忘记密码重置管理员密码，**这次接管跨改密存活**（比会话劫持更糟）。修法：DTO 加必填 `encryptedCurrentPassword`（RSA，与登录/重置同口径），解密后 `passwordEncoder.matches` 对**当前密码哈希**校验，不通过就拒绝且不写任何列；`rsaUtils` 作为新依赖注入 `UserController`（`@RequiredArgsConstructor` 参数序变化，`UserControllerCoverage2Test` 构造调用已同步）。admin `settings/config.vue` 表单加"当前密码（确认身份）"并复用 `authStore.publicKey`+`loadPublicKey`；换密保成功额外记一条 `log.info`（是否覆盖了原密保）。测试：两条新用例（密码错→`VALIDATION_ERROR` 且 `verify(never()).updateById`；解密异常→同样拒绝；密码对→答案哈希后落库） |
| V61-01 | 密保改造复审 | `/v1/auth/admin/forgot-password/verify` 是未登录可达的账号枚举判据 | **未修（需产品口径，未选边）** | 该端点在 `SecurityConfig.permitAll` 列表里，只有"账号存在 + 是合格管理员 + 已设两道密保"三者同时成立才返回真问题，其余一律返回 `("","")` —— 这就是一个可判别 oracle。而被它替换掉的 V58 版本（`/forgot-password/send-code`）当初刻意**所有分支恒返回成功**，正是为了不留这个判据。两条出路需要有人拍板：①恢复"永不区分"，代价是未设密保的管理员在第一步得不到"请联系超级管理员"的引导；②第一步只验图形验证码并返回固定文案，"是否已设密保"推迟到提交答案后再判。上线前建议至少把该端点的成功/空返回做同形（长度、字段名一致）并加独立限流 |
| V61-02 | 密保改造复审 | 忘记密码重置成功后不吊销该账号已有会话 | **未修** | `resetForgotPassword` 成功后只 `delete(ADMIN_LOGIN_PENDING_KEY + userId)` 清 TOTP 中间态，既不进 `JwtBlacklistService` 也不删 refresh token；被盗密码者此前签发的 access（默认有效期见 `application.yml`）与 refresh 在改密后**继续可用**，"改密即踢线"这条预期不成立。V61 把找回凭据从短信换成密保后，触发条件从"劫持到管理员手机"变成"猜中/知道密保答案（本人或内部人）"，风险面反而变大。修法：重置成功后复用 `POST /v1/auth/logout` 的收口路径（access 入黑名单 + 删除该用户全部 refresh），并考虑把口令版本号纳入 `JwtAuthenticationFilter` 的令牌校验，使改密对旧令牌即时生效 |
| D3-08 | v2-d3 | 提现转账 / 骑手入账 / 担保打款的 afterCommit 崩溃窗口无对账任务 | **已修（V54 批次；骑手入账专项比对除外）** | 跑腿履约对账（重放型）已补；V54 新增两个纯告警型对账任务（`PaymentScheduledTasks`，均每 15 分钟 + `@SchedulerLock`）: ① `reconcileStuckWithdrawals` — 提现单超 30 分钟仍 REFUNDING（微信终态回调丢失/afterCommit 崩溃）逐条 log.error 需人工核对；② `reconcileEscrowUnsettled` — 二手已成交(2) escrow=0(托管中) 超 7 天未被 autoConfirmEscrow 推进逐条 log.error 需人工介入。两任务均不回补余额、不改单据状态、不落补偿表（防 retryCompensations 自动重放=自动动资金），单轮上限 50 条防洪泛；人工闭环走第 2.3 节 SOP。escrow=1 CAS 推进后的打款失败本已落 ESCROW_RELEASE 补偿链路；骑手入账仍依赖 RIDER_INCOME 补偿/死信重放，无专项比对任务（见第 2.4 节） |
| D3-01 | v2-d3 | escrowState=3 退款自锁 | 已修 | `validateBusinessStateForRefund` 放行 0/3 |
| D3-04 | v2-d3 | AI_TOKEN 退款不回收积分 | 已修 | `refundRestoreTokens` |
| D3-05 | v2-d3 | 跑腿完成后可原路退款 | 已修 | ERRAND/ORDER 分支按 `orderState` 拒退 |
| D3-06 | v2-d3 | 跑腿支付闭环未打通 | 已修 | d012df4 接线 + `reconcileErrandFulfillment` |
| D3-07 | v2-d3 | PAYMENT_DLX 饿死自动补偿 | 已修 | `findPending` 排除 + `findManualPending` 老化 |
| D3-09 | v2-d3 | 重复支出仅日志 | 已修 | 落 `TRANSFER_RECONCILE` 记录（仍需人工闭环，见第 2 节） |
| D3-11 | v2-d3 | adminForceRelease 不打款 | 已修 | `executeEscrowPayment(..., "ADMIN_FORCE_RELEASE")` + ESCROW_RELEASE 补偿 |
| D3-12 | v2-d3 | PENDING 支付单永久锁商品 | 已修 | `closeExpiredPendingPayments` 30 分钟 |
| D2-10 | v2-d2 | 教务系统 HTTPS 破坏性默认 | **待决策（部署侧）** | 见第 7 节，属有意为之，需发布披露 |
| D2-11 | v2-d2 | 私有帖 ES 索引消息进死信 | **已修（2026-09-14）** | `EsIndexConsumer` 捕获 `CONTENT_NOT_FOUND` 后跳过并 ACK；真实基础设施异常仍按原重试/DLX 处理 |
| V2-1 | v2-d1 | 消息撤回只更新发送者副本 | 已修 | `ChatServiceImpl.recallMessage` 同步对方副本 |
| V2-2 | v2-d1 | 管理端认证 VO 返回密文 | 已修 | `AdminCertificationController` 解密返回 |
| V2-3 | v2-d1 | `/actuator/prometheus` 公网可达 | 已修 | nginx 拒绝 `/actuator` |
| V2-5 | v2-d1 | 微信推送加密模式验签失败 | 已修 | `WeChatController.onPush` 4 参验签 + 解密 |
| V2-6 | v2-d1 | admin 前端 `rechargeToken` 契约断裂 | 已修（移除） | admin 侧已无 `/v1/ai/token/recharge` 调用 |
| V2-7 | v2-d1 | sharding 启用后存量数据不可见 | **待决策（运维）** | 默认不启用；启用须按四步迁移 |
| r06-BUG-7 | r06 | 二手 ES 零写入 | 部分 | 增量写入已修；**全量重建无工具**，见第 5 节 |
| r09-BUG-1 | r09 | 配置接口泄露密钥 | 已修 + **需轮换** | 见第 1 节 |
| A-06 | docs-audit | `.env.example` 把 `WORKER_ID` 列为幽灵变量 | 已修 | `.env.example` 幽灵清单已移除 `WORKER_ID`，并在"分片一致性校验"节补充注释（sharding 多实例必配，读 `${WORKER_ID:1}`） |
| — | r19 | K8s 中间件 StatefulSet 若干配置项（MySQL 建用户、Redis 命令展开、NetworkPolicy ingress 选择器、canary 标签） | 需逐项核对 | K8s 轨道上线前按 `r19-infra.md` BUG-3/4/5/11 逐条对照 `k8s/` 现状验证 |
| — | pm-secondhand / pm-editor / pm-social-errand / pm-ai-schedule-misc | 产品级 P0/P1/P2 差距清单 | 按报告内状态 | V34 已落地二手 P0-6/P0-8/P0-9；20ce366 已落地跨校广场/AI 会话/评分制式三项（见下）；其余以各报告为排期输入，不在本文重复 |
| PM-CROSS-01 | pm-social-errand | 跨校广场切校后内容不可见（广场恒回 JWT 本校） | 已修 | `ContentController` `requestType=cross` 分支按目标学校查询 + `getCrossContents`（commit 20ce366） |
| PM-AI-P0 | pm-ai-schedule-misc | AI 聊天无会话持久化、无多轮上下文（退出页面即丢） | 已修 | V35 迁移（`bbs_ai_chat_session`/`bbs_ai_chat_message`）+ `AIChatSessionService`；Coze 请求组装最近 10 条历史（commit 20ce366） |
| PM-RATING-05 | pm-rating | 评分双制式（5 星 vs 10 分）系统性拉低均值 | 已修 | `package_rating/pages/object-detail` 统一 1-10 分 picker，后端 `rate()` 校验 0-10、均值 AVG(score)（commit 20ce366） |
| V3-R1-6 | v3-r1-trade-money | `isSuperAdmin` 以 `schoolId=0` 哨兵推断平台超管 | **已修（长期方案落地）** | `users` 表新增 `is_platform_admin TINYINT DEFAULT 0` 显式列 + `AuthController.adminLogin` JWT role 由 `resolveRole` 决定（含 `isPlatformAdmin` 优先级高于 `schoolId` 哨兵），`SecurityUtils.isSuperAdmin` 先查显式标记再查哨兵兜底；V55 迁移幂等补列 + 存量 `userType>=3 AND school_id=0` 白名单账号自动回填 `is_platform_admin=1`；`schoolId=0` 哨兵保留为兜底但不再是唯一判定 |
| V4-R1-4 | v4-r1-money | 出价接受后无持久化"已处理"标记 | **已修（2026-09-14）** | V45 增加 `offerState` 并以消息级 CAS 保证单次改价/通知，重复请求幂等返回 |
| V4-R3-6 | v4-r3-gates-docs | 页面模板库跨标签页 last-writer-wins 丢模板窗口 | **已修（2026-09-14）** | `usePageTemplates` 监听 `storage` 事件，保存/删除前重读并合并最新快照，已有测试覆盖 |
| V4-R3-7 | v4-r3-gates-docs | `scripts/check-primitive-null.mjs` 约 24% 解析盲区（432 处 getter-null 比较跳过 104 处：同文件嵌套 DTO 约 60、`var` 声明 12、继承字段等） | **未修/接受风险（低危残留）** | 宁漏勿误设计：真·基本类型与 null 比较是编译错误，security-gate 规则 10 mvn compile 兜底必拦，二者组合为完整防线；盲区统计已诚实写入脚本头注释，真/假阳性 fixture 固化于 `scripts/__tests__/check-primitive-null.spec.mjs`（仅开发期手动运行） |
| PM-SOCIAL-P07 | package_misc 核销码批次 | 活动签到核销码防自签为**部分防护**：`POST /{activityId}/check-in` 对已签发核销码的记录仍接受"本人持本人码"自签（UI 已封死该路径，权威核销走组织者 `POST /{activityId}/verify`） | **已修（V5-R1-2）** | `SignUpServiceImpl.checkIn` 对 `verify_code` 非空的记录直接拒绝自签（提示"本活动需组织者核验签到，请向组织者出示您的签到码"），原"本人持本人码"比对分支已移除；权威核销仅组织者 `POST /{activityId}/verify`（权限校验 + 30 次/60s 限流不变）；存量无码记录（未触发懒生成）保持原直接签到行为 |
| V6-R2-5 | v6-r2-behavior | 首页 hot/recommend 空结果会持续穿透主库 | **已修（2026-09-13）** | `ContentController` 对空 `PageResult` 写入 15 秒负缓存，非空结果仍为 60 秒；旧缓存标记兼容读取；`ContentControllerTest` 覆盖空结果 JSON 与 TTL 行为 |
| V6-R3-04 | v6-r3-fe-docs | `/v1/ai/chat/sessions` 曾返回裸 MyBatis-Plus `Page`，导致小程序读取不存在的标准 `list` 字段 | **已修（2026-09-14）** | `AIController` 已转换为统一 `PageResult`；小程序标准读取 `list` 并兼容旧 `records`，控制器契约测试覆盖 `PageResult` |
| V6-R1-6 | v6-r1-migration | `bbs_comment.school_id` 为死列：V3 补的 `school_id` 列 + `idx_comment_school_id` 索引在 `Comment.java` 实体中无任何映射，列与索引当前无消费者（纯写放大 + schema 噪音）；同列还有 V1 `idx_phoneHash` 与 V13 `idx_user_phone_hash` 双索引 | **已修（V54 批次）** | `V54__drop_comment_school_id_dead_column.sql`（information_schema 守卫 + PREPARE/EXECUTE，U54 守卫式回滚随附）: ① 先删索引再删列 — 守卫 DROP `idx_comment_school_id` + DROP `school_id`（删列前复核 `Comment.java` 无映射、实体/Mapper/XML/原生 SQL 全仓无消费者）；② 守卫 DROP V13 冗余索引 `idx_user_phone_hash`（与 V1 `idx_phoneHash` 同列同序完全等价，保留先到者，V38 删 V10 重复旧索引同先例）。回滚 U54 重新加列（V3 原定义）加索引并重跑 V3 关联回填语句；注意删除的历史列值本身不可自动恢复 |
| V7-R1-7 | v7-r1-backend | 抽奖核销码撞码仅靠应用层"查重-有界重试 5 次"去重（`generateLotteryUniqueCode`），无 DB 约束；单抽奖 n 名中奖者生日碰撞 ≈ n²/2×10⁶（n=200 约 2%）。非死循环，核销按 recordId+码双重比对，危害低 | **已修（V7 批次唯一索引加固）** | V39 将按码查询索引升级为唯一索引 `uk_lottery_participant_verify_code(lottery_id, verify_code)`（MySQL 唯一索引允许多 NULL，存量/未中奖行不受影响；曾执行旧版非唯一 `idx_lottery_participant_verify_code` 的环境由迁移守卫先删旧索引再建唯一索引），撞码由应用层重试兜底升级为 DB 级拒绝，应用层重试保留作为唯一索引冲突的恢复路径 |
| C-8 | audit C-8 / v7-r1 V7-R1-1 同族 | "实体有 @TableName 但任何 DDL 路径（Flyway V1~V41 / sharding / docker init）都无 CREATE TABLE"——全新空库 Flyway 安装后相关表必然缺失，Mapper 一经调用即 Table doesn't exist。V38（bbs_remind/bbs_score_record 基线）、V39（bbs_lottery_participant 补列）为点状修复，同病尚有大量实体 | **已根治（V42 基线）** | `V42__entity_table_baseline.sql` 对全库 120 个 @TableName 与全部 DDL 路径做差集后，一次性守卫建齐 26 张"活跃实体"（有 Mapper/Service 引用链）缺失表：`bbs_activityowner`/`bbs_adv`/`bbs_check_record`/`bbs_clock_in_activity`/`bbs_clock_in_record`/`bbs_info_card`/`bbs_inform`/`bbs_invite_lottery`/`bbs_invite_participant`/`bbs_lottery_activity`/`bbs_lottery_prize`/`bbs_operation_record`/`bbs_party_kind`/`bbs_popupnoremind`/`bbs_rating_category`/`bbs_rating_object`/`bbs_ratinglike`/`bbs_second_hand_chat`/`bbs_subscription_count`/`bbs_user_rating`/`bbs_userschool`/`bbs_vote`/`sign_up_activity`/`task_order`/`task_order_applicant`/`template`（列逐字段对齐实体 @TableId/@TableField；`uk_invite_participant_lottery_user` 唯一索引为 Bug#77 并发兜底前提）。哨兵测试 `V42EntityTableBaselineTest` 断言"全库实体表 × DDL 差集 ⊆ 死代码白名单"防再漂移。配套残留：① 35 个零 Mapper/Service 引用实体（`bbs_token`/`bbs_cate`/`secondhand_item` 等）列为死代码候选白名单，不建表，清单维护于该测试；② V13 的 `bbs_lottery`/`bbs_clock_in` 为无实体孤儿表（真实实体表为 `bbs_lottery_activity`、`bbs_clock_in_activity`+`bbs_clock_in_record`），不删待清理窗口；③ 多租户 IGNORE_TABLES 漂移另见 C-8-TENANT 行 |
| C-8-TENANT | v7 实体缺表根治核查 | 多租户 `TenantLineInnerInterceptor` 的 `MybatisPlusConfig.IGNORE_TABLES` 静态清单漂移：`bbs_inform`/`bbs_activityowner`/`bbs_userschool` 的 school 列为 camelCase(`schoolId`)、`bbs_second_hand_chat`/`bbs_subscription_count` 无 school 列，均不在清单（且清单中 `bbs_secondhand_chat` 为错误表名，实际表为 `bbs_second_hand_chat`，从未命中）——对这些表的任何真实查询会被拦截器注入不存在的 `school_id` 列报 Unknown column | **已修（V7 批次）** | ① 自定义 `SchoolTenantLineInterceptor` 覆写 `getAliasColumn(Table)`/`processInsert`：camelCase 三表按表返回 `schoolId`（保留 SQL 级租户隔离，含 INSERT/别名路径），其余表维持 `school_id`；② `bbs_second_hand_chat`/`bbs_subscription_count` 加入忽略清单（行级安全由 service 层 userId 归属保证，与 AI 会话表同型；后者当前零调用方）；③ 错误表名 `bbs_secondhand_chat` 清除。`MybatisPlusConfigCoverageTest` 补列名映射与 SQL 改写端到端断言。安全评估：`bbs_userschool` 认证数据隔离等价（INSERT 恒显式含 schoolId、查询按同校注入） |
| FEEDBACK-AUDIT-01 | 2026-09-13 用户反馈闭环 | 管理员处理反馈的操作审计 | **已修（2026-09-14）** | `FeedbackServiceImpl` 写入 `bbs_operation_record`（targetKind=90），记录 operator、schoolId、feedbackId、状态前后值、回复变化和 MDC requestId；审计失败只告警，不回滚反馈事实；服务测试覆盖写入内容 |
| DIMC-01 | dim-consistency A-2 / C-1 | 评论点赞 Redis-only | **已修（V52 批次）** | V52 建 `bbs_comment_like(comment_id,user_id)` DB 事实源（uk 幂等），点赞/取消改 INSERT/DELETE 事实行 + upNum 原子增减（GREATEST 防负）；Redis 键降级为可丢失加速层（miss 回源 DB 回填缓存）；事务回滚 Redis 补偿（对齐 BUG#153 模式） |
| DIMC-02 | dim-consistency B-1 | 删帖/下架后评论仍可正常分页读取与点赞（孤儿可见性） | **已修（V52 批次）** | `CommentServiceImpl` 新增 `isContentVisible(contentId)` 前置校验（`listByIds` 一次 IN 查询 + `contentState==NORMAL` 判定），`pageMainComments`/`getChildComments`/`likeComment` 三方法全部接入：不可见返回空页/空列表/FORBIDDEN；`CommentContentStateVisibilityTest` 10 用例覆盖 |
| DIMC-03 | dim-consistency B-3 / B-4 / B-5 | 注销用户在途单缺口 | **已修（33d5f3f+后续批次）** | `UserServiceImpl.deleteAccount` 在 PII 匿名化前调用 `cleanupInFlightBusinessForDeletion(userId)` 四域清理：① 跑腿 PENDING/PAID 复用 `doCancelWithRefund`（CAS+通知+afterCommit 原路退款）；ACCEPTED 转 APPEALING(7) 平台代管仲裁（V11-N3 评审确认 EXCEPTION(99) 无出口不采用）；骑手侧 CAS→CANCELLED+通知发布者；② 二手在售 CAS→3 下架+逐个删 ES 索引（RESERVED 不碰，由 autoConfirmEscrow 兜底）；③ 组局 CAS→2 已结束；④ 报名活动保持（不影响他人）。四域各自 try-catch 不阻塞注销主流程。`AccountDeletionInFlightCleanupTest` 16 用例覆盖 |
| DIMC-04 | dim-consistency A-8 / C-2 | 投票防重 Redis-only 且无明细落库 | **已修（V52 批次）** | V52 建 `bbs_voteresult(vote_id,user_id,content_id)` 表 + `uk_voteresult_vote_user` 唯一索引；`VoteServiceImpl.vote` 改为 Lua 加速判定→DB 守卫（user_id+content_id 查明细）→INSERT（DuplicateKey 幂等）→ticketNum+1→Redis 镜像+回滚补偿；`getVotedVoteIds` 补 miss 回源+回填；Redis 不可用降级走 DB（原 BUG-12 抛 SYSTEM_ERROR 被 DIMC-04 取代） |
| DIMC-05 | dim-consistency E-2 | SignUpActivity 无终态/关闭路径 | **已修（V53 批次）** | ① `autoCloseExpiredActivities` 定时任务（每 5 分钟 + `@SchedulerLock`，扫描 state=0 AND deadline≤now，CAS 批量置 state=1）；② 管理端 `POST /v1/activity/{id}/close`（组织者本人或 ADMIN + @RateLimit）；③ V53 索引 `idx_state_deadline(state,deadline)` 支撑定时扫描 |
| DIMC-06 | dim-consistency D-1 / D-2 | 唯一索引缺口（DDL 需迁移窗口实施）：① `bbs_ratinglike` 无 UNIQUE(rating_id,user_id)，`RatingServiceImpl` 两处 `DuplicateKeyException` 兜底是死代码，并发点赞双计 + 多行使后续 `selectOne` 抛 TooManyResultsException（该评价赞/踩接口永久 500）；② `bbs_user_rating` 无 UNIQUE(object_id,user_id)，`rate()` 的唯一约束兜底（Bug#48）同样落空 | **已修（V50 批次）** | **V50__rating_uniqueness_guards.sql**（幂等守卫迁移，U50 随附）：① 两表先自联去重（按 update_time/id 保留最新一行，V30 同款）再加守卫式唯一索引 `uk_ratinglike_rating_user(rating_id,user_id)`、`uk_user_rating_object_user(object_id,user_id)`；② 守卫删除被唯一前缀覆盖的旧普通索引 `idx_rating_user`；③ like_count 按事实源（bbs_ratinglike 中 is_dislike=0 行数）一次性对账回写（仅更新不一致行，修复 A-4 历史双计）。代码侧 `RatingServiceImpl` 两处 catch(DuplicateKeyException) 由"死代码兜底"改为幂等成功返回（不重复自增），Redis SETNX 守卫保留为第一道防线；rate() 的 Bug#48 兜底自此真实生效（仍拒绝重复评分为预期语义）。哨兵测试 `V50RatingUniquenessMigrationTest`（去重先行/守卫/回滚幂等）；`bbs_user_rating` 若未来开放删评重评需把唯一键改为 (object_id,user_id,deleted) |
| DIMC-07 | dim-consistency A-7 | plate 三列死计数与恒 0 排序：`bbs_plate.upNum/downNum/contentNum` 创建后全仓无更新点恒为 0，板块"热门排序"`orderByDesc(upNum)` 退化为插入序 | **已修（V50 批次）** | `PlateServiceImpl.reconcileCountersFromFactSource`：单条原子 UPDATE 按事实源对账回填 contentNum/upNum/downNum/userNum 四列（bbs_content 中未下架 contentState<>3 且 deleted=0 的帖子计数与点赞/点踩合计 + bbs_userplate 关注行数），幂等可重入；周期任务 `reconcilePlateCountersScheduled` 每 30 分钟 ShedLock 互斥执行，变更后清空 plateList 缓存（TTL 1h 兜底）；`getPlateList` 排序追加 contentNum/createTime 降序 tiebreaker。帖子发布/删除路径的实时增量（发帖 +1/删帖 -1，CAS + GREATEST(0,...) 口径）属 content 域 `ContentServiceImpl`，本批按文件隔离未接线，由对账任务保证收敛。测试：`PlateServiceUnitTest` 对账 5 用例 |
| DIMC-08 | dim-consistency A-6 | UserLevel total_posts/total_comments/total_liked/growth_value 只增不减：`addGrowth` 无负向路径，删帖/删评/取消点赞不回退，成长档案统计列与事实源单向偏离（等级"CAS 只升不降"是显式设计，total_* 语义未声明） | **已修（V50 批次）** | 双通道修复：① 实时负向通道——`addGrowth` 放开负号白名单（原 `growthDelta<=0 && statDelta<=0` 直接 return），负增量生成 `GREATEST(0, 列 + delta)` 地板 SQL（不为负），删帖/删评/取消被赞传负值即对称递减，等级 CAS 只升不降保持不变（content 域删帖/删评/取消点赞路径建议各补一行 `addGrowth(userId, -5, "post", -1)` 等负值调用以获得即时对称，本批按文件隔离未接线）；② 周期对账兜底——`reconcileUserTotalsFromFactSource` 单条原子 UPDATE 按 bbs_content/bbs_comment（idx_userId 支撑）回填 total_posts/total_comments/total_liked（下架/删评态与逻辑删除行不计入），每 1 小时 ShedLock 互斥执行；growth_value/total_signin_days/level 为累计台账语义不对账。测试：`UserLevelServiceUnitTest` 负向/对称/对账 7 用例 |
| V8-R1 | dim-offensive 渗透审计（A-1/A-2/A-3 Top3 攻击链） | 退款管线只回收钱包资金、从不回收履约产物的三条组合链：**A-1 [P0]** VIP 退款不回收会员权益——"付费激活→原路退款→永久保留 VIP"无限循环（全系统最后一个"支付即资损"通道）；**A-2 [P1]** SIGNUP 押金退款不取消报名——付押金锁名额→退款名额/核销码保留，押金商业模式被零成本击穿（PARTY 有 `hasJoined` 守卫而 SIGNUP 漏网）；**A-3 [P1]** 支付返积分（RECHARGE/VIP 按 金额×10 发 actionType=8）退款不冲销——"充值→拿积分→退款→积分保留"零成本刷分直通兑换中心 | **已修（2026-09-16）** | ① A-1：`recoverCreditedFundsForRefund` 新增 VIP 分支——全额退款（含累计部分退款退满）先经 `VipService.revokeVipForRefund` CAS 吊销当前有效会员（state 1→3 已退款，`bbs_vip.state` 新增取值 3，不参与过期扫描）；无有效会员直接拒绝退款（防"过期消费完再退款"反向套利）；部分退款（SVC-039 激活后多付差额）放行不吊销；退款异步失败回调经 `restoreVipRevokedForRefund` CAS 恢复（state 3→1，期间已重新激活则落 2 防双活），恢复失败落 `VIP_REFUND_RESTORE` 人工补偿。② A-2：`validateBusinessStateForRefund` 新增 SIGNUP 分支——`signUpService.hasSignedUp`（state in 0,1，含已核销）拒绝用户通道退款（"已报名该活动，请先取消报名后再申请退款"）；取消报名不自动退款，取消后经本通道退押金是预期动线。③ A-3：`handleRefundSuccess` 退款成功回调对 RECHARGE/VIP 按「该笔退款金额×10」经 `ScoreRecordService.clawbackScore` 原子冲销（CAS `scores>=points`，余额不足不清零不记负、返回 false 落 `REFUND_SCORE_CLAWBACK` 人工补偿；流水粒度幂等 actionType=10+relatedId=退款流水号；不依赖状态 CAS——多笔在途部分退款后到账的成功回调仍冲销）。两补偿类型均已加入 MANUAL_ONLY_COMP_TYPES（仅人工、不自动重放）。④ P2 限流收紧：`/v1/user/vip/activate` 10/60→**3/300s**（防激活/退款高频循环）、`/v1/payment/refund` 3/60→**3/300s**（防滥用退款通道）。⑤ P2-4 AI_TOKEN 核实：发起侧 `refundDeductTokens` CAS 余额不足拒退（D3-04）、渠道调用前同事务扣回故"渠道成功本地扣回失败"不可达、异步失败经流水幂等键回补/`AI_TOKEN_REFUND_RESTORE` 补偿重放、天阙降级 `rollbackWalletRecovery` 回补——路径闭环无缺口。测试：`PaymentRefundEntitlementClawbackTest`（15）、`VipServiceRefundLifecycleTest`（9）、`ScoreRecordRefundClawbackTest`（4）及 Payment/Score 既有 214 用例回归全绿。**C 表未修建议清单（登记备排期）**：C1 createPayment default 分支白名单化、C2 ADMIRE bizId 归属校验、C3 敏感词命中校验+限流、C4 Analytics track 白名单、C5 Sybil 风控聚类、C6 AdminSchoolController DTO、C7 JWT 熵校验、C8 ContentPublishDTO @Pattern、C9 涉资三项 @DecimalMin/@Digits、C10 虚拟回调 orderType 白名单断言（原文见 `audit-findings/dim-offensive.md`） |

---

## 11. 变更记录

| 日期 | 内容 |
|---|---|
| 2026-09-09 | 首版：密钥轮换、资金人工 SOP、对账缺口、队列/ES/Sharding 运维、教务 HTTPS、AI_TOKEN 换算、监控事项、未修登记簿 |
| 2026-09-09 | 20ce366 批次补记：跨校广场切校（PM-CROSS-01）、AI 会话持久化+多轮上下文（PM-AI-P0，V35 迁移）、评分制式统一 1-10 分（PM-RATING-05）三项由产品报告差距转为已修；`.env.example` 补 `FEIGE_ADMIN_USER_IDS`/`EDU_SYSTEM_ALLOW_INSECURE` 并纠正 `WORKER_ID` 幽灵标注（A-06 勾销） |
| 2026-09-09 | v3-r1 交易/资金专项修复：仲裁单(escrow=4)管理侧强退打通（支付层按通道放行）、议价接受改价加金额/在售 CAS/出价消息三重校验、申诉中(APPEALING)禁止用户取消、retryCancelledRefunds 补 ShedLock 且窗口 7→30 天、退款未受理落 ESCROW_REFUND 人工补偿；登记 V3-R1-6 isSuperAdmin 哨兵推断残留 |
| 2026-09-10 | v4-r3 批次：`FEIGE_ADMIN_USER_IDS`/`EDU_SYSTEM_ALLOW_INSECURE` 透传 docker-compose(.blue/.green) 与 k8s ConfigMap/Secret（修复"仅裸跑 JVM 生效"的配置幻觉）；`/v1/payment/virtual/callback` 纳入支付回调 IP 白名单（原仅 SDK 验签，见第 9 节）；check-primitive-null 修增强 for 前瞻 + fixture 回归测试固化（`scripts/__tests__/`，门禁外手动运行）；登记簿补三条低危残留（V4-R1-4 / V4-R3-6 / V4-R3-7） |
| 2026-09-10 | P1 功能批次（commit `08313ff`+`463e832`，含三轮/四轮复审收敛 `9167c56`/`218d62f`）：**V36** 组局付费真代收（`bizType=PARTY` 先支付后占名额，`bbs_pay_record` 为支付事实源，无 DDL）+ 二手发货单号两列（`delivery_no`/`delivered_time`）；**V37** 活动核销码（`verify_code` CHAR(6)+`checked_in_time`+按码核销索引；组织者 `POST /{id}/verify` 权限+限流，存量报名懒生成回写；"本人持本人码"自签残留登记为 PM-SOCIAL-P07）；用户端新接口：二手改价/发货/退款凭证/仲裁、组局 `GET /{id}/joined`、跑腿双向评价与 `sort` 白名单排序、AI 会话 CRUD 四端点（V35 会话表的接口面收口，文档见 [admin-api.md 第 4 节](../admin-api.md)）；组局报名名单联表防 N+1、AI 聊天停止生成/安全 Markdown、课表高亮与冲突检测随批落地；五轮复审（v5-r1/r2）新发现的组局退款白嫖席位等项以 `audit-findings/v5-*.md` 为排期输入；跨校广场/评分统一两项已于上行 20ce366 记录，不再重复 |
| 2026-09-10 | `9a4a04d` 修复批次（含 `ebfd276` 五轮前端波 / `a6a8da1` 文档同步）：**V38** 性能索引补齐（`bbs_remind`/`bbs_score_record` 基线快照建表 + B 表 12 条索引落地 + 删除 V10 重复旧索引 + `reconcileErrandFulfillment` 配套改造；历史 V3~V31 迁移文件原地补幂等守卫，**已有环境执行前需 `flyway:repair` 重算 checksum**；rollback/U38 随附）；履约对账**有界化**（7 天时间窗 + 每批 500 条 id 游标分批，消灭全历史 PAID 单全表扫描）；新增 `POST /v1/auth/logout`（E1：access 入 JWT 黑名单 + 删 refresh 阻断续期，需认证 + 限流 10/60s，admin 主动登出 revoke=true/被动 401 传 false 防循环、mini mine 页接线，见 admin-api.md 第 4 节）；日志脱敏（A1 支付私钥仅输出字段数/长度+前 4 位掩码、A2 code2session 异常响应只打 keys 与 session_key/unionid 存在性布尔，原文不再落日志）；`GlobalExceptionHandler` traceId 单一化（B1：复用 MDC traceId，消除 X-Trace-Id 响应头与日志双轨）+ HTTP 状态码语义校正（DIM-C2：10001 用户不存在→404、40002 重复支付→409、40005 余额不足 402→400）；`AsyncConfig` 补 `MdcTaskDecorator`（B2：@Async/ioExecutor 透传 traceId/userId/schoolId）；二手分页 `pageSize` 兼容别名（DIM-A1：pageSize 优先于 size，优先/回退双路径测试覆盖）；活动域 5 个分页端点收敛 `PageResult`、移除 CompatPage 双写（DIM-A2，`records` 消费残留见登记簿 V6-R3-04）；DTO 参数校验注解补齐（发布/创建类 DTO `@NotNull`/`@Size` 等 + `DtoValidationCoverageTest`）；Prometheus 业务告警规则最小集（`docker/monitoring/rules/business-alerts.yml`：服务 down/5xx 率/补偿表积压/支付回调停滞；其中补偿积压 Gauge 指标尚未接入、规则静默不误报）；admin `core.spec` 夹具假 token 改运行时拼装过密钥扫描；pnpm overrides 将 webpack/joi 收敛为 lockfile 单版本（`pnpm audit` 复验 0 漏洞）。`ebfd276` 前端波：跨校广场发布/详情增强、mine 页重构、三态组件（Empty/Error/Skeleton）与暗色 token。`node_modules/.pnpm` 历史多代虚拟 store 残留**不处理**（V6-R3-05：不可达垃圾目录，仅影响"按 node_modules 口径"的漏洞扫描误报，择机删 node_modules 重装或 `pnpm prune`）。登记簿补三条低危残留（V6-R2-5 / V6-R3-04 / V6-R1-6，见第 10 节）；traceId 双轨与私钥/code2session 日志两项在第 10 节原无条目（仅存档于 `dim-observability.md` A1/A2/B1），本批已修并在本行留"已修"记载，登记簿无错误"未修"标注 |
| 2026-09-10 | **V7 终审批次**（v7-r1-backend / v7-r2-fe 专项，报告见 `audit-findings/v7-r1-backend.md`、`v7-r2-fe.md`）。**后端五项**（V7-R1-1 [P0] V39 迁移前置列补齐：`win_time/is_winner/prize_id/prize_level/prize_claimed` 守卫式 ADD，修"全新空库 Unknown column 中断迁移链"，已有环境执行前需 `flyway:repair` 重算 checksum；V7-R1-2 [P1] 模板库 `schema` MySQL 保留字改列名 `schema_json`（实体同步 `@TableField`），修 MyBatis-Plus 裸列名 1064 语法错误致模板库运行期全不可用；V7-R1-3 [P1] 自动开奖 `autoDrawDueLotteries` 逐项吞系统性异常改整批回滚待下轮重试，修"半开奖 CAS 锁被提交活动永久卡死"；V7-R1-7 [P3] 核销码撞码唯一索引加固（见第 10 节登记行）；V7-R1-8 [P3] `updateCourse` 并发语义：校验 updateById 返回值，修"并发删除后编辑仍返回成功"）。**前端四项**：v7-r2 M-1 双向评价提交返回后 UI 陈旧——errand-detail 补 `useDidShow` 重拉详情+评价（loading 守卫去重首次 show）、my-orders 补 `useDidShow` 重拉当前 tab 第一页（既有 loading 守卫天然去重）；v7-r2 L-1 lottery 页 `prizes()` 补 catch 独立降级（空列表+提示），不再拖垮 `Promise.all` 致页面全空；v7-r2 L-2 参与禁用链路补 deadline 截止窗口（`isExpired`，指针"已截止"+提示条+点击 toast"活动已截止"），已开奖/已取消状态优先级不变；v7-r2 L-3 admin `TemplateLibraryDialog` 云端保存表单改异步成功才清空（`cloudSaving` false 边沿 + 列表新增行判定，失败保留输入，错误提示由 `useCloudTemplates` 既有 ElMessage 透出）。新增页面级回归 spec：lottery（4）、errand-detail（2）、my-orders（3）、TemplateLibraryDialog（4）。遗留不阻断项（v7-r2 I-1~I-4 展示/体验项、P-1~P-2 课表页预登记）以报告原文为排期输入，不登记为未修 |
| 2026-09-10 | **C-8 实体缺表根治批次（V42）**：全库 120 个 `@TableName` 实体与 Flyway V1~V41/sharding/docker init 全部 DDL 路径对照，26 个活跃实体（有 Mapper/Service 引用链）缺表——`V42__entity_table_baseline.sql` 一次性 `CREATE TABLE IF NOT EXISTS` 基线补齐（含 `bbs_lottery_activity`/`bbs_lottery_prize` 抽奖两表、`bbs_inform`/`bbs_vote`、`bbs_adv`、`sign_up_activity`、`task_order`/`task_order_applicant`、评分三表、打卡两表、邀请码抽奖两表、`bbs_second_hand_chat`、`bbs_userschool` 等；列逐字段对齐实体注解；`uk_invite_participant_lottery_user` 唯一索引支撑 Bug#77 并发兜底），U42 纯注释回滚（基线表不自动 DROP，对齐 U38）；35 个零引用实体列入死代码候选白名单（`V42EntityTableBaselineTest` 维护），哨兵测试断言全库差集 ⊆ 白名单 + V42 逐实体列覆盖，防 C-8 再漂移；登记簿新增 C-8（已根治）与 C-8-TENANT（IGNORE_TABLES 漂移残留）两行；DATABASE-MIGRATIONS.md 补 V39~V42 行 |
| 2026-09-14 | 反馈与契约修复：反馈处理写入 `bbs_operation_record` 审计（失败告警不回滚），AI 会话列表统一返回 `PageResult` 并兼容旧 `records`；首页空结果负缓存登记更新为已修 |
| 2026-09-14 | 私有帖 ES 消费 404 正常 ACK；个人主页“加入的圈子”补齐后端接口并新增 `PlateVO` 强类型契约；对应测试和类型检查通过 |
| 2026-09-16 | **dim-consistency 不依赖 DDL 的 P1 修复批**：① F-1 资金口子——`createPayment`/`createPaymentByTianQue` 新增 `SIGNUP` 分支，金额一律服务端取 `SignUpActivity.deposit`（客户端金额忽略，对齐 PARTY `quotePartyPayment` 模式 + `pay:create:{bizType}:*` SETNX 互斥），免费活动（deposit≤0）直接拒绝建单；报名侧 `SignUpServiceImpl` 改用 `PayRecordService.hasPaidRecordWithAmount`，仅认可 amount==deposit 的 PAID 记录（堵"0.01 元低价 PAID 单锁名额"，含历史低价单不认可、等额 PAID 单拒重复支付、PENDING 单复用原订单号）。② A-4 代码级缓解——`RatingServiceImpl` 点赞/点踩插入路径加 Redis SETNX 守卫（`rating:like:{ratingId}:{userId}`，TTL 30 天，事务回滚释放、Redis 异常降级放行），并发双击不再双行插入 + like_count 双计；根治唯一索引 DDL 登记 DIMC-06。③ 登记 8 项未修（DIMC-01~08，含评论点赞 Redis-only、删帖后评论可读、注销在途单缺口、投票防重 Redis-only、SignUpActivity 无终态、ratinglike/user_rating 唯一索引 DDL、plate 死计数、UserLevel total_* 只增不减）。测试：`SignUpPaymentServerAmountTest`（12）、`SignUpServiceUnitTest`（41）、`RatingServiceUnitTest`（39）、`RatingServiceImplCoverage2Test`（13）及全部 Payment/Party 既有用例通过 |
| 2026-09-16 | **dim-offensive 渗透审计 Top3 攻击链修复（V8-R1）**（报告见 `audit-findings/dim-offensive.md`，登记行见第 10 节）：A-1 [P0] VIP 退款回收权益（`recoverCreditedFundsForRefund` VIP 分支 + `revokeVipForRefund`/`restoreVipRevokedForRefund` CAS，`bbs_vip.state` 新增 3=已退款终态，退款失败回调恢复，`VIP_REFUND_RESTORE` 人工补偿）；A-2 [P1] SIGNUP 押金退款守卫（`validateBusinessStateForRefund` SIGNUP 分支，`hasSignedUp` 拒退、取消后放行）；A-3 [P1] 支付返积分退款冲销（`handleRefundSuccess` → `clawbackScore`，actionType=10 流水幂等，余额不足不清零落 `REFUND_SCORE_CLAWBACK` 人工补偿）。C 表加固落地两项限流：`/v1/user/vip/activate` 3/300s、`/v1/payment/refund` 3/300s；AI_TOKEN（P2-4）核实路径闭环无缺口；C1~C10 未修建议清单已登记。测试：三个新专项 spec（15+9+4）与 Payment/Score 既有 214 用例回归全绿 |
| 2026-09-16 | **DIMC-06/07/08 修复批（V50）**：**V50__rating_uniqueness_guards.sql**（information_schema 守卫 + PREPARE/EXECUTE，rollback/U50 随附）——① `bbs_ratinglike`/`bbs_user_rating` 先自联去重（update_time/id 保留最新，V30 同款）再加唯一索引 `uk_ratinglike_rating_user(rating_id,user_id)`/`uk_user_rating_object_user(object_id,user_id)`，守卫删除被覆盖的旧 `idx_rating_user`，like_count 按事实源一次性对账（DIMC-06 根治，`RatingServiceImpl` 两处 DuplicateKey 兜底转幂等成功、SETNX 守卫保留为第一道防线）；② `PlateServiceImpl.reconcileCountersFromFactSource` + 30 分钟 ShedLock 任务按 bbs_content/bbs_userplate 对账回填 contentNum/upNum/downNum/userNum 死计数（DIMC-07），getPlateList 排序补确定性 tiebreaker；③ `UserLevelServiceImpl.addGrowth` 放开负号白名单（GREATEST(0,...) 地板，等级只升不降不变）+ `reconcileUserTotalsFromFactSource` 每小时对账 total_posts/total_comments/total_liked（DIMC-08；content 域删帖/删评/取消点赞的实时负向接线未在本批做，见登记行说明）。测试：`V50RatingUniquenessMigrationTest`、`PlateServiceUnitTest`、`UserLevelServiceUnitTest`、`RatingServiceUnitTest`、`RatingServiceImplCoverage2Test` 定向回归 |
| 2026-09-17 | **V6-R1-6 死列清理 + D3-08 对账补齐批（V54）**：**V54__drop_comment_school_id_dead_column.sql**（information_schema 守卫 + PREPARE/EXECUTE，U54 守卫式回滚随附）——① 守卫 DROP `bbs_comment.idx_comment_school_id` + `school_id` 死列（`Comment.java` 无映射、全仓无消费者，V6-R1-6 关闭）；② 守卫 DROP V13 冗余双索引 `idx_user_phone_hash`（与 V1 `idx_phoneHash` 同列同序，保留先到者）。**D3-08 两类缺失对账补齐**（`PaymentScheduledTasks` 新增 `reconcileStuckWithdrawals`/`reconcileEscrowUnsettled`，均每 15 分钟 + `@SchedulerLock`，锁名 `paymentWithdrawRefundingReconcile`/`paymentEscrowUnsettledReconcile`）: ① 提现单超 30 分钟仍 REFUNDING（微信终态回调丢失/afterCommit 崩溃，骑手余额冻结）→ 逐条 log.error 标记需人工核对；② 二手订单已成交(2) 且 escrow=0(托管中) 超 7 天未被 autoConfirmEscrow 推进 → 逐条 log.error 需人工介入。两任务均为**纯告警型对账**: 不回补余额、不改单据状态、不落补偿表（防补偿重放=自动动资金），单轮上限 50 条防洪泛（id 升序最旧优先，超出部分下轮继续），人工闭环走第 2.3 节 SOP；骑手入账仍无专项比对（登记行/第 2.4 节已注明）。**DIMC-03 关闭留痕**: `UserServiceImpl.deleteAccount` 在途单四域清理（33d5f3f 落地，`AccountDeletionInFlightCleanupTest` 16 用例）经代码复核属实，登记行"已修（33d5f3f+后续批次）"无误。测试：`PaymentReconcileAlertScanTest`（9: 双查询语义/有匹配告警且零资金动作/无匹配/异常传播契约/有界扫描）+ `PaymentScheduledTasksTest` 扩至 13（两新任务委托/异常不逃逸/锁名契约）；`check-migration-consistency.mjs` 通过（54 migrations, latest V54）；DATABASE-MIGRATIONS.md 的 V54 行由后续文档批次补记 |
| 2026-09-19 | **V61 密保改造复审批（管理员忘记密码由短信验证码改密保问题）**：V61 落地后复审出三条，逐条处置见登记簿 V61-01/02/03。**已修 V61-03**——`PUT /v1/user/security-questions` 原先只认登录态即可覆盖密保，与 `/admin/forgot-password/reset` 组成"被盗 access token → 自设密保 → 重置管理员密码"的升级链且跨改密存活；现要求 RSA 传输的 `encryptedCurrentPassword` 并经 `passwordEncoder.matches` 校验当前口令哈希，不通过则不写任何列，admin `settings/config.vue` 表单同步加"当前密码（确认身份）"。**未修两项按要求记入登记簿**：V61-01 `/verify` 在未登录可达面上以"是否返回真问题"区分账号存在性（被替换的 V58 版本当初恒返回成功正是为此），需产品先定口径；V61-02 重置成功只清 TOTP 中间态，不吊销既有 access/refresh，"改密即踢线"不成立。测试：`UserControllerCoverage2Test` +2 用例（拒绝路径断言 `verify(never()).updateById`），`-pl feige-web -am` 定向 109 例通过；`vue-tsc`/`tsc` 与两端全量前端测试（1319 + 1194）通过 |

## 12. 2026-09-14 修复补充

二手议价接受幂等已落地：V45 增加 `offerState` 持久化状态，服务端 CAS 只允许一个请求执行改价和通知；重复请求在已接受状态下直接幂等成功，并返回并发冲突错误给其他状态竞争。小程序优先读取该字段，历史消息仍兼容系统通知推断。原登记项 V4-R1-4 已修复，生产发布前仍需在真实 MySQL 上执行迁移并验证回滚窗口。

板块详情、搜索热词和身份证明上传的补充修复：`PlateController.getPlateInfo` 对不存在/已删除板块统一返回 `NOT_FOUND`，`SearchController.hotKeywords` 增加 IP 限流（30 次/分钟），认证页上传增加代次与单次锁并始终以最新图片替换旧值，删除图片时同步清空提交字段。对应 `PlateControllerTest` 与 `verify-upload.utils.spec.ts` 已覆盖；真机弱网、CDN 缓存和跨学校联调仍属于发布验收项。

用户状态与国际化补充修复：个人主页资料、帖子和本人圈子请求增加代次保护，旧响应不会覆盖新用户或新分页；移除没有后端契约的“管理帖子”伪页面；提醒 WebSocket 已读先落 `bbs_remind` 再写 Redis；`/v1/common/unread-count` 聚合提醒、私信、二手聊天并暴露离线待投递数，`total` 避免重复计算；V46 增加 `bbs_user.locale` 与 `/v1/user/locale` 白名单接口；i18n 非中文模块加载失败自动回退同名 `zh-CN` 模块。目标测试、迁移和路由门禁通过；生产前需完成真实数据库升级、Redis 多实例、CDN chunk 404、弱网和多端并发验收。
