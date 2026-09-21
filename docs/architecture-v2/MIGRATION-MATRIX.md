# V2 功能迁移矩阵

> 附录 B Task 0 交付物。每一行必须能回答：历史数据从哪来、V2 从哪进、谁有权限、发什么事件、
> 用什么测试证明、怎么一次性迁移或归档。处置取值：`REWRITE`（V2 原生重写）/ `PORT`（语义等价搬迁）/
> `REMOVE`（下线，含产品决策依据）/ `DEFER`（本期不交付，必须有期限）。
> 清单来源：`docs/architecture-v2/inventory/{apis,tables,events,risks}.tsv`（静态扫描 V1 得到，可复跑）。

## 1. 基线事实（V1，2026-09-18 扫描）

| 指标 | 数量 | 说明 |
|---|---|---|
| `@RestController` | 82 | 含 `controller/admin` 26、`controller/internal` 4 |
| 端点 | 562（唯一路径 515） | GET 275 / POST 172 / PUT 75 / DELETE 40 / PATCH 0 |
| 权限判定来源 | @PreAuthorize 172（类级 103 + 方法级 69）、`@PublicApi` permitAll 19、internal denyAll 13、其余 358 由 `SecurityConfig:128 anyRequest()` 默认拒绝 | 64/97 处 `@PreAuthorize` 写在 `@GetMapping` 之后，逐行匹配会漏判 |
| `@TableName` 实体 | 127 | 带 `school_id` 仅 50；带软删 29 |
| 无迁移来源的实体 | 34 | `CREATE TABLE` 在全部 V1~V61 迁移中查不到 |
| 零引用死实体 | 34 | 与 `V42EntityTableBaselineTest` 白名单吻合 |
| MQ | 7 队列 + 2 Exchange + 1 Redis pub/sub 频道 | `feige.ai.recommendation.queue`、`feige.ai.customer.service.queue` 无生产者且无消费者 |
| `@Disabled` 架构测试 | 3 | `BoundedContextArchitectureTest` 的 Controller 禁用 Wrapper(:229)、RedisTemplate(:249)、ObjectMapper(:268) |
| `@Lazy` 跨领域注入 | 5 | Payment↔Secondhand 双向环、ErrandOrder→Payment、User→ErrandOrder、Admire→Content |
| 未关闭风险 | 24（P0 2 / P1 19 / P2 3） | 逐条见 `risks.tsv`，全部经 grep 复核当前仍成立 |

两条仍成立的 P0 直接决定 V2 设计：支付回调三类事件有消费无生产（不对称账务）→ ADR-003；
匿名内容在用户主页与搜索出口不掩码（真实 userId 外泄）→ ADR-004 的八出口统一策略。

## 2. 功能域矩阵

| 功能域 | V1 来源（端点/表） | V2 入口 | 权限 | 事件 | 测试 | 历史数据处置 | 处置 |
|---|---|---|---|---|---|---|---|
| 登录/刷新/撤销、设备会话、管理员 MFA、注销 | `auth` 12、`user` 31 部分；`account`、`device_session` | `/api/v2/auth/*` | 匿名 + `ActiveTenant` | `STUDENT_VERIFICATION_CHANGED` | `TokenRotationTest`、`TenantIsolationTest` | 账号一次性导入并强制全端重登（V1 refresh token 一律失效） | REWRITE |
| 学校创建/启停、切校、跨校只读、平台/校级管理员 | `admin` 部分、`plate` 9 | `/api/v2/auth/schools/switch`、`/api/v2/admin/schools/{id}/access-policy` | `SCHOOL_ADMIN` 限本校；`PLATFORM_ADMIN` 需 viewScope | `ACCESS_POLICY_CHANGED` | `TenantIsolationTest`、`AdminTenantScopeTest` | `tenant_membership` 由 V1 用户-学校关系重建 | REWRITE |
| 学生认证申请/审核/驳回/过期/撤销 + 学校开关 + 认证内容访问 | `user` 认证相关、`admin` 审核 | `/api/v2/verifications*`、`/api/v2/admin/verifications/{id}/*` | 本人申请；`canReviewVerification()` | `STUDENT_VERIFICATION_CHANGED` | `StudentVerificationLifecycleTest`、`StudentContentVisibilityTest` | V1 认证状态映射到 5 态机，缺审核人者进 `import_variance` 不自动放行 | REWRITE |
| 发帖、匿名、失物招领、媒体、草稿、编辑、删除、审核、评论、楼中楼、点赞、收藏、转发、举报 | `content` 42、`comment` 5、`admire` 4、`reaction` 2、`collect-folder` 7 | `/api/v2/contents*`、`/api/v2/comments*`、`/api/v2/reactions*`、`/api/v2/favorites*` | 作者 + 版主 + 策略 | `CONTENT_PUBLISHED`、`CONTENT_STATE_CHANGED` | `StudentContentVisibilityTest`、`AnonymousContentMaskingTest`、`CommentAccessTest` | 正文一次性重加密；`alumniOnly` 转认证策略后**不保留字段** | REWRITE |
| 板块、版主、话题、热门、推荐、阅读事实、搜索、热词、私密过滤 | `plate` 9、`admin` 板块、`search` | `/api/v2/feed`、`/api/v2/search/contents`、`/api/v2/admin/boards*` | 版主限本校本板块 | `SEARCH_INDEX_UPSERT`、`STATS_COUNTER_INCREMENTED` | `SearchVisibilityTest` | 热度/阅读事实重算，不迁 V1 计数表 | REWRITE |
| 私信、撤回、已读、离线消息、WebSocket、提醒、通知中心、跨实例路由 | `chat` 6、`secondhand-chat` 7、`remind` 7、`inform` 4、Redis pub/sub 频道 | `/api/v2/dm/*`、`/api/v2/notifications*`、`/api/v2/ws/chat`、`/api/v2/sse/remind` | 会话双方 + 租户匹配 | `CHAT_MESSAGE_ROUTED`、`NOTIFICATION_ISSUED`、`REMINDER_DUE` | `NotificationIdempotencyTest`、`CommentAccessTest` | 私信历史一次性导入并保留撤回标记事实 | REWRITE |
| 活动、报名、候补、签到、抽奖、组局、悬赏、积分奖励 | `activity` 16、`party` 15、`lottery` 10、`clock-in` 9、`score` 2 | **仅 `/api/v2/admin/activities`（只读列表）**；`POST` 是 503，用户侧 `/api/v2/activities/*` **不存在**（2026-09-21 对账：本行此前写的入口是空的） | 校级运营 | `SETTLEMENT_*`、`NOTIFICATION_ISSUED` | 无——`activity_signup`/`lottery_draw`/`party_*`/`clock_in_record`/`score_entry` 五张表在 V2 建了但主代码零引用，已被 `check-schema-catalog.mjs` 判为"未实现"孤儿表 | 演示数据不迁（§0A.3） | **DEFER→待补**（见 GAP-DISPATCH B-3） |
| 跑腿下单、接单、骑手资质、配送、取消、提现、收入结算、对账 | `errand` 11、`payment` 7 部分 | `/api/v2/errand/*`、`/api/v2/withdrawals*` | 骑手资质 + 本人 | `ERRAND_*`、`SETTLEMENT_REQUESTED` | `ErrandSettlementIdempotencyTest`、`ConcurrentRefundTest` | V1 骑手余额逐笔核验后转 V2 期初分录，差异进补偿工单 | REWRITE |
| 二手发布、担保支付、发货、收货、退款、仲裁、物流、评价、争议 | `secondhand` 43 | `/api/v2/secondhand/*` | 买卖双方 + 仲裁人 | `SECONDHAND_*` | `SecondhandStateMachineTest` | 在途订单五状态拆分映射；无法映射者阻断切换 | REWRITE |
| 钱包、充值、支付订单、微信/天阙/虚拟渠道、VIP、积分、AI Token、赞赏、账本、对账 | `payment` 7、`exchange` 9、`reward` 4、`sign` 3、`wx` 4 | `/api/v2/wallet/*`、`/api/v2/payments*`、`/api/v2/callbacks/{wechat,tianque}/pay` | 本人 + `canOperateMoney()` | `PAYMENT_*`、`REFUND_*`、`AI_USAGE_*` | `LedgerInvariantTest`、`CallbackReplayTest`、`ConcurrentRefundTest` | 旧 `PayRecord` 转期初分录；V1 回调 URL 切到 V2 适配器 | REWRITE |
| 课程、单双周课表、教务导入、课程资料、教师实体、评价、题库 | `course` 3、`edu-system` 2、`rating` 12 | `/api/v2/admin/courses*`、`/api/v2/admin/ratings*` | 校级 | `CONTENT_STATE_CHANGED` | `AdminAuditTest` | 教务原始行密文归档，只保留映射结果 | REWRITE |
| 动态页面、公告、广告、反馈、页面编辑器、草稿/发布/恢复 | `page-builder` 16、`operation` 21、`announcement` 7、`feedback` 4 | `/api/v2/admin/pages*`、`/api/v2/admin/announcements*` | 校级运营 + 平台 | `PAGE_RELEASE_REQUESTED`、`ANNOUNCEMENT_PUBLISHED` | `OutboxCrashRecoveryTest`（发布链路） | revision 全量导入，发布指针指向 V2 revision | REWRITE |
| AI 对话、RAG、SSE、审核、扣费、失败退款、引用、学校上下文 | `ai` 11 | `/api/v2/ai/*` | 本人 + 内容策略 | `AI_USAGE_CHARGED`、`AI_USAGE_REFUNDED` | `SearchVisibilityTest`（RAG 只读已授权内容） | 会话历史导入并保留引用快照；两个空转 AI 队列不迁 | REWRITE |
| OSS 媒体上传、转码、审核、CDN、删除、回收 | `upload` 2、`auxiliary` 7 | `/api/v2/media*` | 本人 + 审核 | `CONTENT_STATE_CHANGED` | 媒体魔数/配额用例（`MediaApplicationServiceTest`） | object key 不变，只重建元数据与保留期 | REWRITE |
| 管理后台 RBAC、学校隔离、批量操作、审计、导出、告警、配置、数据修复 | `admin` 115、`internal` 13 | `/api/v2/admin/*` | `ActiveTenant.role` + MFA | `LEDGER_COMPENSATION_REQUIRED` | `AdminTenantScopeTest`、`AdminAuditTest` | V1 后台审计只读归档；`internal` 4 个内部端点不迁 | REWRITE |
| 历史数据 ETL、校验、staging 演练、生产一次性切换、V1 退役、默认分支只留 V2 | 全库（演示数据） | `scripts/v2/*`（Task 15~17；**Task 14 于 2026-09-21 作废，见主文档 §0A.3**） | DBA + SRE 双签 | `import_variance` 报告（随 Task 14 作废） | Task 15 演练记录 + 恢复演练 `scripts/v2/recovery-drill.mjs` | 无历史数据可迁；V1 代码冻结进 `legacy-v1/`，不进 CI/构建/部署 | **ETL 部分 REMOVE，切换与收口部分仍 REWRITE** |

## 3. 明确下线（REMOVE）与不建设

| 项目 | V1 证据 | 处置 | 依据 |
|---|---|---|---|
| 未成年人模式 / 年龄分层 / 未成年人支付额度与时段限制 | `user` 年龄字段 | REMOVE（不建设） | 产品决策：大学生校园社区；历史字段只在 ETL 读取并归档（0A 节、§1） |
| `/v1` 业务路由、`V1CompatibilityController`、旧客户端兼容窗口 | `common` 16、`domain` 1 | REMOVE | 0A.1 硬门禁；旧客户端统一 `CLIENT_UPGRADE_REQUIRED`(426) |
| `feige.ai.recommendation.queue`、`feige.ai.customer.service.queue` | events.tsv 无生产者无消费者 | REMOVE | 死队列；推荐与客服在 V2 走 `platform.ai` 同步端口 + Outbox |
| 34 个零引用死实体、34 个无迁移来源实体 | tables.tsv | REMOVE | 不进入 V2 schema；若有数据只在 ETL 归档包里保留 |
| 页面模板旧 `afterCommit` 发布路径 | operation 发布链路 | REWRITE | 改走 `PAGE_RELEASE_REQUESTED` Outbox（ADR-003） |

## 4. DEFER（本期不交付，必须带期限）

| 项目 | 原因 | 到期 |
|---|---|---|
| 微服务化拆分评估 | ADR-001 阶段 7 前置条件未满足 | V2 稳定运行一个季度后 |
| 生产中间件多副本/托管 HA 落地 | 当前清单为 staging 单副本 | 生产切换窗口前，见 `OBSERVABILITY.md` / `RPO-RTO.md` |
| ES 全量自动重建的在线灰度验证 | 需要真实索引与数据量 | staging 演练（Task 15） |

## 5. 缺口与例外登记

任何一行若无法填写"测试"或"历史数据处置"，必须在 `docs/architecture-v2/EXECUTION-STATUS.md` 的
证据缺口表里出现，并写明负责人与截止时间；不得以"已迁移"字样掩盖。

## 6. 2026-09-21 逐行对账：本矩阵此前有 6 处把"契约声明"当成了"已交付"

对账方法：矩阵"V2 入口"列的每个路径，逐个在 `packages/api-contract/openapi.yaml` 与
`server-v2/feige-web` 的 `@*Mapping` 里找；两侧都有的才算入口，只有契约有的算"声明未实现"。
下表是**本轮实测不成立**的格子，其余行未复核、不得当作已验证。

| 行 | 矩阵原写法 | 实测 | 影响 |
|---|---|---|---|
| 活动族 | 入口含 `/api/v2/activities/*` | 契约与控制器均 0 命中；`POST /api/v2/admin/activities` 抛 `CAPABILITY_NOT_CONFIGURED` | 已改（§2 该行） |
| 私信实时 | 入口含 `/api/v2/ws/chat`、`/api/v2/sse/remind` | 两条只在契约里，`server-v2` 全仓无 `WebSocketHandler`/`SseEmitter`；`reminder.due` 除枚举声明外零发布者 | 附录 C P0-4 未做；`check-contract-sync` 新增 B2 后每次运行点名 |
| 钱包/渠道 | 入口含 `/api/v2/callbacks/{wechat,tianque}/pay` | `PaymentCallbackController` 只映射 `/wechat/pay`；天阙 **404**（`/wallet/top-up` 传 TIANQUE 才是 503） | 供应商回调切过去会静默丢失 |
| 管理后台 | 覆盖"批量操作、数据修复" | 契约无 batch/bulk；数据修复零实现；"导出"只建任务行不出文件，9 个取值 4 个 503 | §5 功能清单要求但无入口 |
| OSS 媒体 | 入口 `/api/v2/media*` + "object key 不变，只重建元数据" | `POST /media` 有路由但落 `UnconfiguredBlobStorageAdapter`（503）；转码/病毒扫描/CDN 回收全无实现 | "测试"列写的 `MediaApplicationServiceTest` **这个类不存在**（真实类名是 `platform/media/MediaApplicationTest`，测的是策略与配额，不覆盖任何对象存储落库） |
| 全部行 | "历史数据处置"列的一次性导入/期初分录/快照导入 | V1 为演示数据，Task 14 作废（主文档 §0A.3） | 全列语义改为"不迁"；ETL 四表登记为 `ETL作废` 孤儿表 |

> 教训（与本仓既有台账同族）：**"表建了、契约写了、桩回了 503"三件事都不等于交付**。
> 因此本轮同时给两道门禁换了分母——契约侧改看"后端有没有处理器"，schema 侧改看"主代码有没有引用这张表"。
> 明细与判据见 `GAP-DISPATCH-2026-09-21.md`。

