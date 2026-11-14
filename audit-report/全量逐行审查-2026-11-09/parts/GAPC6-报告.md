# GAPC6 Infrastructure 适配层逐行审查报告（L1）
> 审查范围：server-v2/feige-infrastructure/ 下 db/platform、db/social、event、http、identity、mediascan、notify、observability、rabbit、ratelimit、realtime、search、security 共 45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45（其中 38 个本批从头读完，7 个此前已读至末行本批无新增行），部分读 0，未读 0
- 发现：P0 0 / P1 1 / P2 4 / P3 0；A 4 / B 0 / C 1
- 一句话判断：infrastructure 适配层整体质量较高——租户收窄、fail-closed、幂等、CAS、加密 AAD、熔断器等关键纪律在绝大多数适配器中落实到位；但 RabbitAckProtocol 的 RETRY 路径存在与自身设计文档矛盾的立即重映射，瞬时故障可能烧穿 delivery-limit 直进 DLQ，上线前必须修。

## 2. 最致命的 3 条（带 file:line）
1. **[GAPC6-P1-001]** `RabbitAckProtocol.java:39` — `apply()` 把 RETRY 映射为 `basicNack(deliveryTag, false, true)`（立即 requeue），但类头注释明确说 RETRY 应走 `retryViaWaitQueue()`（5s TTL 延迟重投），且旧的立即 requeue 语义被标注为"秒级烧穿 delivery-limit 直进 DLQ"的已知问题。若消费方调用 `apply()` 处理 RETRY 结果，设计好的延迟重试机制形同虚设。
2. **[GAPC6-P2-003]** `JooqSocialActorQuery.java:125` — displayName 搜索对单引号做 `''` 双倍转义，但 jOOQ `.like()` 使用预编译语句参数绑定，导致含撇号的昵称（如 O'Brien）搜不到。
3. **[GAPC6-P2-004]** `WxOfficialWechatGateway.java:129` — access_token 不缓存，每次手机号/模板/订阅消息调用都重新请求微信 token 接口，业务量上来后可能耗尽微信每日 token 配额。

## 3. 逻辑正确性判读（按 3.1 逐项）

### 状态机
- 内容治理（JooqContentModerationAdapter）：折叠/隐藏/扩展均为 CAS `WHERE state = expected`，0 行即不生效，幂等语义正确。
- 收藏夹（JooqFavoriteFolderRepository）：乐观锁 version CAS + 软删，删除先清条目再软删夹，两步之间夹可见但为空，无数据不一致窗口。
- 举报（JooqReportRepository）：insertIfNew 靠唯一键 `uk_report_reporter` 幂等，update 走 SELECT version + WHERE version=current 的 CAS 两步法，并发正确性由 WHERE 子句保证。
- 关注（JooqFollowRepository）：主键 (follower, followee) 唯一，重复关注/取关再关注靠 CAS 复活 revoked_at=null，重试 2 次兜底。

### 并发/幂等/事务
- JooqConversationListingLinkPort.bind()：会话存在性校验 + 商品存在性校验 + link 表插入 + 会话主列 listing_id 补写，全部在 `dsl.transactionResult` 内，事务边界正确。
- JooqImRetentionPort.destroyBatch()：清空正文/搜索副本/媒体指针 + 逐条审计插入在同一事务内，`onConflictDoNothing` 保证重试不写双份审计。
- JooqSocialIdempotentCommandRepository.start()：裸 INSERT 后 1062 重读 `FOR UPDATE`，三态分类（PROCEED/IN_FLIGHT/REPLAY）+ 同键不同体检测（IDEMPOTENT_KEY_REUSED），设计严谨。
- RedisRateLimitStore：Lua 脚本单线程原子执行令牌桶，Redis 故障回落 DB 桶（fail-closed 不放行）。

### 金额账务
- 本切片无金额计算路径（infrastructure 适配层不涉及 Money）。

### 租户与越权
- 所有 DB 查询的 WHERE 子句均带 tenantId 谓词，无内存过滤后再返回的情况。
- JooqDirectMessageAdminReadPort.pageOf()：join conversation 表且 WHERE direct_message.tenant_id = ?，租户收窄在 SQL 层。
- JooqUserProfilePrivacyAdapter.accessOf()：跨校硬校验——account.home_school_id ≠ viewer.activeTenantId 时 fail-closed 全隐藏（TENANT_MISMATCH）。
- JooqContentSummaryQuery.summaryFor()：行不存在与被拒同答（MASKED_EXCERPT），不向无权读者披露内容存在性。

### 失败态与降级
- WxOfficialWechatGateway：appid/secret 未配置时每次调用抛 CAPABILITY_NOT_CONFIGURED（fail-closed），不伪装登录成功。
- ClamAvVirusScanAdapter：连接失败/超时/熔断打开一律抛 ScannerUnavailableException，不翻译成 CLEAN。
- HttpNotificationChannelAdapter：4xx 不可重试直接抛 ChannelException(retryable=false) 降级站内信；429/5xx 由 ResilientHttp 短重试后进 durable job。
- RedisRateLimitStore：Redis 故障回落 DB 桶并打 WARN，绝不 fail-open。
- WechatSubscribeMessageChannelAdapter / WechatOfficialTemplateChannelAdapter：模板 ID 未配置或渠道开关关闭时抛非重试异常，降级站内信。

### 契约一致性
- 本切片为 infrastructure 适配器，DTO 契约一致性由各 application 层负责，此处不评。

### 可观测性
- AdapterMetrics 接口在 ResilientHttp、ClamAv、Wechat 模板/订阅渠道中均有埋点（onCall: ok/retry/fail/circuit_open）。
- TraceContext 实现 W3C traceparent 解析 + MDC 组装 + 日志注入 sanitize。
- RedisWsNotifySubscriber 对坏报文打 ERROR 日志。
- RedisRateLimitStore 对 fallback 打 WARN。

## 4. 功能完备性缺口
| # | 缺口 | 工作量 | 上线前必须 |
|---|------|--------|-----------|
| 1 | RabbitAckProtocol.apply() RETRY 路径与设计文档矛盾，可能导致瞬时故障消息直接进 DLQ | 0.5 人日 | 是 |
| 2 | WeChat access_token 无缓存，高峰期可能耗尽微信 API 配额 | 1 人日 | 视通知量，初期可接受 |
| 3 | 7 个 realtime/search/security 文件此前已读至末行，本批未重复审（见 ledger） | — | 否（已被前批覆盖） |

## 5. findings 明细
### GAPC6-P1-001（A）
- **位置**：`RabbitAckProtocol.java:39`
- **问题**：`apply()` 的 switch 对 RETRY 执行 `basicNack(deliveryTag, false, true)`（立即 requeue），但类头注释（line19-24）明确说 RETRY 应走 `retryViaWaitQueue()`（5s TTL 等待队列延迟重投），且旧的立即 requeue 语义被标注为"秒级烧穿 delivery-limit 直进 DLQ"的已知问题。
- **影响**：若消费方调用 `apply()` 而非 `retryViaWaitQueue()`，瞬时故障（DB 短暂不可用、Redis 抖动）导致消息毫秒级重投，超过 delivery-limit 后直接进 DLQ，本应可恢复的消息变成人工重驱。
- **证据**：`case RETRY -> channel.basicNack(deliveryTag, false, true);`
- **建议**：apply() 对 RETRY case 抛 UnsupportedOperationException 强制调用方使用 retryViaWaitQueue()，或内部直接委托。
- **处置**：A（技术缺陷可直接修）

### GAPC6-P2-001（A）
- **位置**：`JooqConversationListingLinkPort.java:77`
- **问题**：bind() 内 created_at 用 `Clock.systemUTC()` 而非注入 TimeProvider。
- **影响**：测试无法固定时间；与其他适配器时间源不一致。
- **建议**：注入 TimeProvider 并替换。
- **处置**：A

### GAPC6-P2-002（A）
- **位置**：`JooqConversationParticipantPrefRepository.java:72,90`
- **问题**：setPinnedAt/setMutedUntil 用 `Instant.now()` 而非注入 Clock。
- **影响**：同上。
- **建议**：注入 TimeProvider。
- **处置**：A

### GAPC6-P2-003（A）
- **位置**：`JooqSocialActorQuery.java:125`
- **问题**：displayName 搜索对单引号做 `''` 双倍转义，但 jOOQ `.like()` 使用预编译语句参数绑定，数据库收到的是绑定值本身。O'Brien 被当作字面值 O''Brien 搜索，匹配不到。
- **影响**：含撇号昵称无法被搜索到。
- **建议**：移除 `.replace("'", "''")`，仅保留 % 和 _ 的 LIKE 转义。
- **处置**：A

### GAPC6-P2-004（C）
- **位置**：`WxOfficialWechatGateway.java:129`
- **问题**：getAccessToken() 不缓存，每次调用都重新请求微信 token 接口。
- **影响**：微信 access_token 接口有每日调用次数限制（通常 2000 次/天），高峰期可能耗尽配额。
- **建议**：加内存缓存（有效期 7200s，提前 5 分钟刷新）。
- **处置**：C（需真微信环境验证配额上限）

## 6. 覆盖账本摘要
- 45 文件全部完整读，无部分读/未读。
- 异常项：文件 39-45（7 个）的 start 值恰好等于文件总行数，说明此前批次已完整读完，本批无新增行需审。ledger 中标注为"只能静态判断"。
- 详细覆盖见 `GAPC6-ledger.csv`。

## 7. 旧结论复核
本切片无旧报告引用，不涉及。

## 8. 死代码与半成品清单
- `JooqUserProfilePrivacyAdapter.recordVisit()`（line124-130）：执行可见性判定后直接 return，不写任何表。类注释明确说"足迹事实表尚未建模，显式不落库"。这是有意的半成品占位，不是死代码——接口必须实现但功能待迁移。
- `WechatOfficialTemplateChannelAdapter` 的 url 跳转双通道：H5 链接跳转未实现（注释说"二期接入"），当前 route 一律视为小程序 pagepath。

## 9. 本次审不出结论的问题
- 7 个续读文件（realtime/search/security）此前已读至末行，本批未重新审查，其内部逻辑正确性依赖前批结论。
- 微信 API 的真实 errcode 映射、access_token 配额上限、ClamAV 协议兼容性均需真环境验证。

## 10. 自检
- 抽 3 条 finding 回读源码核对行号：
  1. GAPC6-P1-001 RabbitAckProtocol.java:39 → 回读确认 `case RETRY -> channel.basicNack(deliveryTag, false, true);` ✓
  2. GAPC6-P2-001 JooqConversationListingLinkPort.java:77 → 回读确认 `java.time.LocalDateTime.now(java.time.Clock.systemUTC())` ✓
  3. GAPC6-P2-003 JooqSocialActorQuery.java:125 → 回读确认 `trimmed.replace("'", "''").replace("%", "\\%").replace("_", "\\_")` ✓
- ledger 覆盖清单 45 文件（PowerShell 比对行数：45 行 vs 清单 45 行）✓
- 无"读目录当读文件"情况 ✓
