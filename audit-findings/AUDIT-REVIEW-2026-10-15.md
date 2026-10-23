> 历史归档：原位于 `server-v2/`，2026-10-24 按 2026-10-20 根目录报告治理的同一惯例迁入 `audit-findings/`。内容为审查时点快照（当时迁移 head 为 V89），不代表当前状态。

# Feige Campus V2 后端基础设施安全审查报告

审查日期：2026-10-15
审查范围：`server-v2/`（1344 个 Java 文件，68 个 Controller，Flyway V1–V89 + U1–U89 回滚）
审查维度：API 安全 / 数据库迁移 / 缓存 / 消息队列 / 文件上传 / 支付 / 日志

---

## 总体结论

**未发现需要立即修复的 🔴 严重问题。** 该后端已经过多轮高强度安全审计（代码注释中可见
VC-171、VC-175、论坛审查 2026-10-12、台账 §50.5 等历史整改痕迹），安全边界、资金链路、
消息可靠性均为生产级设计。下列为各维度的核验结果与少量 🟡/🟢 改进建议。

---

## 1. API 整体安全 —— 通过 ✅

- **鉴权模型**：Spring Security 全量 `permitAll`，授权下沉到 application service 可信身份上下文；
  `V2AuthenticationFilter` 是唯一认证入口，无令牌访问受保护路径一律 401。
- **公开路径封闭**：`V2GatewayProperties.DEFAULT_PUBLIC_PATHS` 逐条列明（register/login/refresh/
  wechat-session/captcha/password-reset/campuses/callbacks/health/actuator/ws-chat），
  刻意不使用 `/api/v2/auth/` 前缀式 fail-open。带坏令牌访问公开路径仍被拒。
- **未授权接口**：`/api/v2/admin/**` 由 `AdminPermissionInterceptor` 细粒度 RBAC（V72）+
  `AdminIpWhitelistFilter`（V88，5s 短缓存）双重保护；管理端方法均在拦截器注册范围内。
- **参数校验**：125 处 `@RequestBody` 中 123 处带 `@Valid`。两处例外均为有意设计：
  - `V2AiController.streamMessage`（SSE）：`@Valid` 失败走 advice 无法过 event-stream 协商，
    校验在 try 块内手动完成（clientMessageId/content 长度/maxOutputUnits 范围均有判）。
  - `V2NotificationPreferenceController.update`：手动判 `body==null || mutedKinds()==null`，
    未知值由 service 判 400。
- **SQL 注入**：主代码全部使用 jOOQ 类型安全 DSL（`dsl.update(TABLE)`/字段引用）；
  字符串拼接仅出现在测试桩（`V2TestSchemas` 内部表名）、错误消息与微信网关 Auth 头
  （outTradeNo 为系统生成单号，非用户输入）。未发现动态 order-by 列名拼接。
- **租户隔离**：tenant/scope 一律来自 `V2Requests.tenant()` 服务端身份，不信任请求体租户 ID；
  跨租户访问由 `ActiveTenant.requireSameTenant` 拒绝。

## 2. 数据库迁移脚本 —— 通过 ✅

- Flyway 迁移 V1–V89 齐全，每个 V* 均有对应回滚 U*（`db/migration/rollback/`）。
- `clean-disabled: true`，`baseline-on-migrate: false`，`validate-on-migrate: true`。
- 正向迁移中的破坏性操作核验：
  - `V59 DROP COLUMN wechat_binding.phone`：删除的是零读方明文手机号冗余列，同事实的密文
    形态保留在 `account.phone_ciphertext/phone_hmac_index`，属安全改进（消除明文冗余）。
  - 所有 `MODIFY COLUMN` 均为放宽（VARCHAR 扩容、改 NULL、状态词表扩位），无窄化丢数据。
  - `V84 DROP INDEX`、`V87 DROP INDEX`：索引删除不损数据。
- 迁移门禁脚本齐全（`scripts/v2/check-migrations`、`check-baseline-table`、`check-ledger-intact` 等）。

## 3. 缓存策略 —— 通过（1 条 🟢）

- `RedisContentCacheAdapter` 默认拒绝式实现（`feige.v2.cache.enabled=false` → 详情/投影 503，
  而非静默穿透 MySQL）；值体为**已脱敏投影**，读取方用 `policyVersion`/`verificationClass`
  复核权限，策略降级后旧缓存不会继续漏内容。
- TTL 非正直接不写（防"永久缓存活化石"）；坏值按未命中并删除（滚动发布新旧节点共存安全）；
  读失败上抛而非降级穿透。
- **🟢 建议**：缓存未命中时无互斥锁（mutex）/无提前刷新与 TTL 抖动。热点 key 过期瞬间可能
  有并发回源（缓存击穿）。因 TTL 短、读穿即 DB、且仅缓存脱敏投影，影响有限；若热点读放大
  明显，可加 single-flight 或随机 TTL。

## 4. 消息队列 —— 通过 ✅

- Broker 定义（`docker-v2/rabbitmq/definitions.json`）：全部 quorum 队列、`x-delivery-limit=5`、
  每个主队列配 `x-dead-letter-exchange=feige.v2.dlx` + 独立 `.dlq` 队列与绑定；
  money/trade/job 队列 `x-single-active-consumer=true`（资金串行）。
- 延迟重试：`*.wait` 队列 TTL 5s 后 DLX 回主队列，实现退避重试。
- 应用级幂等：outbox/inbox 模式，`inbox_event` + `payment_callback_inbox` 判重，
  重复投递返回 `EVENT_ALREADY_CONSUMED`/`DUPLICATE`，不产生新资金事实。
- `publisher-confirm-type: correlated` + `mandatory: true`，已发布 = quorum 多数副本持久化。
- 消费手动 ACK（`acknowledge-mode: manual` 代码钉死），资金链路配合 Inbox 事实。

## 5. 文件上传 —— 通过（1 条 🟡）

- **类型白名单 + 魔数校验**：`MediaType` 白名单（JPEG/PNG/GIF/WebP/BMP/MP3/WAV/MP4/PDF），
  `MediaTypeSniffer` 按字节判型，声明 MIME/扩展名仅交叉验证；**白名单不含 SVG**（正确，防脚本注入/XSS）。
- **体积限制**：单类型上限（图 8–10MB、视频 200MB）+ 全局 `maxObjectBytes` 兜底；
  流式 `Resource` 读取并按 Content-Length/字节流提前封顶，不整读入堆。
- **像素炸弹防护**：`MediaImageInspector` 手写头部解析宽高，超 `maxPixels`/单边上限即拒。
- **病毒扫描**：ClamAV（`virus-scan.enabled`，未配置 fail-closed 503）。
- **签名 URL**：下载走 `issueDownloadUrl` 带 `expiresAt`，租户 `requireSameTenant` 校验。
- **🟡 建议（隐私）**：上传的原图直接落对象存储，**未剥离 EXIF 元数据**（`MediaImageInspector`
  只读宽高不解码像素，不重编码）。学生上传的 JPEG 可能携带 GPS 定位/设备型号/拍摄时间。
  建议对 CONTENT_IMAGE/AVATAR 类在入库前重编码剥离 EXIF（VERIFICATION_PROOF 类需留存原件审计，
  可例外）。

## 6. 支付流程 —— 通过 ✅

- **微信回调验签**（`WechatPayV3CallbackVerifier`）：判定顺序为 渠道归属 → 头部齐备 →
  平台证书序列号钉扎 → **300s 时间戳窗口防重放** → RSA-SHA256 验签 → AES-GCM 解密（带 AAD）。
  验签先于解密，伪造报文拿不到明文；解密异常不外泄消息。
- **金额对账**：回调翻译出 `paidAmount` + currency，`handleCallback` 做商户号/金额/订单一致性
  （`PAYMENT_CALLBACK_AMOUNT_MISMATCH` / `UNKNOWN_ORDER`），不一致不入账。
- **重复支付/回调防护**：`notificationId` + payload sha256 摘要进 `payment_callback_inbox` 判重，
  重放返回 DUPLICATE。
- **商户归属**：`merchantId → tenant` 钉扎映射（部署配置），未登记商户号明确拒收，不猜默认租户。
- **天阙历史渠道**：MD5 排序签名 + 常量时间比对；防重放靠收件箱判重（协议无时间戳窗口）。
  默认 `tianque.enabled=false`，为历史聚合渠道，建议中长期迁移至更强签名协议。
- **退款**：`refund_inflight` 唯一约束（V53）+ 退款重试预算（V85 commerce timeout）。

## 7. 日志系统 —— 通过 ✅

- 日志 pattern 强制四维：traceId/tenantId/actorId/eventId。
- **敏感信息**：未发现 phone/idCard/password/token/secret 进日志；认证过滤器只记错误码+路径，
  不记令牌明文；回调验签失败只报类别，原始报文/明文不进日志。
- **错误出口**（`RestErrorHandler`）：未预期异常固定返回 INTERNAL_ERROR 文案，**异常栈只进日志**
  （5xx `log.error(..., ex)` 记完整堆栈），不外泄 SQL 片段/表名/主键；参数校验失败只回字段名+规则名，
  不回显字段值（防手机号/口令泄露）。
- **审计日志**：`operation_audit`（V28）、`login_audit`（V86）、AdminPermissionInterceptor
  携带 AuditTrailPort，关键管理动作留痕。
- 生产代码无 `printStackTrace`/`System.out`（仅测试与压测桩使用）；无硬编码密钥（全部环境变量注入，
  dev profile 占位密钥带 `change-me` 且通过 V2Secrets 自身长度校验）。

---

## 改进建议清单（无需紧急修复）

| 级别 | 项 | 位置 | 建议 |
|---|---|---|---|
| 🟡 | EXIF 元数据未剥离 | `feige-platform/media` | CONTENT_IMAGE/AVATAR 入库前重编码剥 EXIF；VERIFICATION_PROOF 例外 |
| 🟡 | 天阙 MD5 历史协议 | `TianqueCallbackVerifier` | 常量时间比对已做；中长期迁移至 SHA256/HMAC 签名 |
| 🟢 | 缓存击穿无互斥 | `RedisContentCacheAdapter` | 热点 key 加 single-flight / TTL 随机抖动 |
| 🟢 | 两处 @RequestBody 无 @Valid | AiController / NotificationPreferenceController | 当前手动校验已覆盖；可补 bean validation 做纵深防御 |

## 本次审查未改动任何业务代码

理由：未发现 🔴 严重缺陷（未授权接口/SQL 注入/资金验签绕过/敏感信息泄露）。对一个已硬化、
且由门禁脚本（`assert-v2-only`、`check-contract-sync`、`assert-surefire-ran` 等）持续守护的
代码库做无依据改动，风险大于收益。上述 🟡/🟢 项为演进建议，可按排期处理。
