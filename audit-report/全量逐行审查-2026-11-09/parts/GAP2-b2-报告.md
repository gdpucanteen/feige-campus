# GAP2-b2 基础设施/装配/小控制器 逐行审查报告（L1）
> 审查范围：server-v2 装配配置 + 安全过滤器 + 小 REST 控制器 + admin/mini-program 服务层 API，45 文件 / 6,416 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0（6 个偏移段按 start+1 读到末行），未读 0
- 发现：P0 0 / P1 0 / P2 2 / P3 4；A 4 / B 2 / C 0
- 一句话判断：本切片是 V2 的"地基管配件"——密钥/事件传输/IP 白名单/写闸门/生产能力守卫全部 fail-closed、装配纪律严谨，无资损或越权缺陷；但有两个半成品能力（广告位投放、公告扇出）和三处可直接修的整洁度问题。

## 2. 最致命的 3 条（带 file:line）
1. **[GAP2-b2-P2-001] apps/admin/src/v2/views/operation/ad-slots.vue:155-158** — 管理端广告位 CRUD 完整，但小程序无投放读取端点，建了也投不出去（页面自带 warning）。
2. **[GAP2-b2-P2-002] V2EventBusinessHandlerConfiguration.java:45-46** — announcement.published 事件无消费者，平台公告发布后不向用户落通知事实。
3. **[GAP2-b2-P3-002] V2AccountAppealController.java:75** — 公开申诉端点每次全量加载学校公开目录做 anyMatch，随学校数增长延迟线性上升。

## 3. 逻辑正确性判读（按 3.1 逐项）
- **状态机**：本切片不含核心订单状态机；涉及的 DRAFT→ACTIVE→PAUSED（广告位）、导出任务 QUEUED/RUNNING/SUCCEEDED/FAILED/EXPIRED（V2AdminOperationController:951-963）均闭合，域外值 500 而非静默透传。
- **并发/幂等/事务**：IdempotentCommandRepository Claim 带 requestFingerprint，同键不同体 409；MFA secretRef 按 actorId 重组防 IDOR；媒体审核并发由领域乐观锁裁决（409），幂等键仅作契约形状。OutboxDispatcher fixedDelay 不自我堆积。
- **金额账务**：money.ts 全链路 minor 整数；ChannelPaymentSupport 不做金额计算；V2ErrandQuoteController 建议价由领域服务返回 minor。无裸 BigDecimal/double 出入本切片。
- **租户与越权**：所有控制器 actor 均取 V2Requests.tenant()/V2AdminRequests.administrator()，不从请求体/query 读 tenantId；MFA enroll/verify 的 secretRef 由服务端按 actorId 重组；admin 端点走 V2AdminRequests。
- **失败态与降级**：外部能力 enabled=true 必填参数缺一启动失败；未装配适配器在运行时 fail-closed 503（PaymentCallbackController 天阙、ChannelPaymentSupport openid、V2ErrandQuoteController 报价）；events.transport=memory 缺省但 prod/staging 由 V2ProductionCapabilityGuard 强制 rabbit；WriteGate 文件缺失/异常值一律停写。
- **契约一致性**：AdminStateVocabulary 对必发格 requireEmitted/requirePresent，可选格 emitOrOmit；V2AdminMediaModerationController 机审枚举域外 400；REST record 形状与注释中的契约对齐。
- **可观测性**：V2MetricsFilter 请求分母计数（route 模板/错误码标签）；EventBacklogGauges 积压；OutboxDispatcher 批次结果按健康度分级日志。

## 4. 功能完备性缺口
| 缺口 | 上线前必须？ | 工作量 | 处置 |
|------|------------|--------|------|
| 广告位投放：小程序读取端点 + 曝光计数 | 否（若首批不投广告） | 3-5 人日 | B（PM 决策：补齐或下线菜单） |
| 公告扇出：announcement.published 消费者 | 是（若首批需要平台公告主动触达） | 2 人日 | B（PM 决策扇出语义） |
| cache/ai/job 三队列消费者未注册 | 随 W3/W4 任务 | 任务域内 | 已在注释点名，非本切片 |

## 5. findings 明细
- **GAP2-b2-P2-001** ad-slots.vue:155-158 — 广告位管理端空转，小程序无消费端。影响：运营建的广告位触达不了学生。建议：PM 决策补齐投放端点或下线菜单。B。
- **GAP2-b2-P2-002** V2EventBusinessHandlerConfiguration.java:45-46 — announcement.published 无消费者。影响：公告发布后用户无主动通知。建议：PM 决策扇出粒度后补消费者。B。
- **GAP2-b2-P3-001** media-review/index.vue:201-256 — busy 全局标志在签名 URL 期间禁用整表通过/拒绝按钮。建议：行级 loading 隔离。A。
- **GAP2-b2-P3-002** V2AccountAppealController.java:75 — 公开端点全量加载学校目录 anyMatch。建议：改单点查询。A。
- **GAP2-b2-P3-003** V2RealtimeJson.java:47-57 — chat.message 类型与通知帧共用 type。建议：通知帧用独立 type。A。
- **GAP2-b2-P3-004** V2EventConsumerConfiguration.java:162-167 — decode 未归类 IllegalArgumentException 不 ack 不 nack，确定性坏报文占槽重投。建议：与 MalformedEventException 同口径转 DLX。A。

## 6. 覆盖账本摘要
全部 45 文件在 ledger CSV 中逐行登记。6 个偏移段（errand-order/index.vue 2093-2273、AdminStateVocabulary.java 721-823、client.ts 1010-1097、V2AdminOperationController.java 896-983、errand-publish/index.vue 609-675、rider-onboarding/index.vue 820-877）均按 start+1 读到末行；其中三个 .vue 偏移段为纯 SCSS，无逻辑可审。

## 7. 旧结论复核
本切片无对应旧审计条目需复核。

## 8. 死代码与半成品清单
- **ad-slots.vue 整条**：管理端页面+API+状态机完整，但小程序无投放端点、impressionsCap 无计数消费方——半成品（已在 P2-001 登记）。
- **V2EventBusinessHandlerConfiguration 注释点名的未登记队列**：chat.messageRouted（刻意不消费）、reminder.due（无生产者）、announcement.published（PM 决策）、errand.delivered/errand.settlementDue（归资金 worker）、cache/ai/job（W3/W4 任务域）。非死代码，是显式未接。

## 9. 本次审不出结论的问题
- events.transport=rabbit 在 staging 的真实投递可靠性（confirm 超时/未确认退避）需 L3 运行时验证。
- Redis WS 通知通道（WS_NOTIFY_ENABLED 部署缺省 false）打开后的端到端延迟与丢帧率，需真机验证。
- 微信支付回调验签器（WechatPayV3CallbackVerifier）真实商户证书/APIv3 key 下的验签通过率需真商户号验证。

## 10. 自检
- 抽 3 条回读：
  1. GAP2-b2-P2-001 → ad-slots.vue 155-158 原文 `<!-- 口径诚实：小程序侧没有投放位读取端点，建了也投不出去；impressionsCap 也没有计数消费方。 -->`，成立。
  2. GAP2-b2-P3-002 → V2AccountAppealController.java:75 `boolean active = campuses.publicDirectory().stream().anyMatch(row -> row.schoolId() == schoolId);`，成立。
  3. GAP2-b2-P3-003 → V2RealtimeJson.java:49 `frame.put("type", "chat.message");`，成立。
- ledger 45 行 = 清单 45 行，逐文件比对一致。
- 无"读目录当读文件"：每个文件均打开 Read 过实际内容。
