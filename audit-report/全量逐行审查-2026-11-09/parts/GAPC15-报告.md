# GAPC15 web-rest 尾部补缺 逐行审查报告（L1）

> 审查范围：`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/**`，45 文件 / 清单登记 4,616 行（实际缺口因 7 个文件 start=EOF 为空，实际新读约 4,400 行）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要

- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0。其中 7 个文件（V2AdminSecurityController / V2AdminSensitiveWordController / V2AdminTopicController / V2AdminUserGrowthController / V2AdminWithdrawalController / V2AiController / V2UserRatingController）清单登记 start=文件末行，缺口为空（inventory 生成 off-by-one），已回读尾部确认无新代码。
- 发现：P0 0 / P1 0 / P2 1 / P3 2；A 3 / B 0 / C 0
- 一句话判断：本切片为 web-rest 层尾部（DTO/映射/私有助手/收尾路由），薄控制器全部委托应用服务，金额走 Money.minor、租户身份取自令牌、写操作强制 Idempotency-Key，未发现阻断上线问题；3 条 P2/P3 均为错误处理一致性与异常路径健壮性，可在上线前顺手修。

## 2. 最致命的 3 条（带 file:line）

本切片无 P0/P1。最严重 3 条：
1. [GAPC15-P2-001] `V2ContentFeedController.java:138-147` — 聚合搜索 `/api/v2/search` 未判空 q，与单域搜索 `/search/contents` 行为不一致，漏传 q 时 500。
2. [GAPC15-P3-002] `AuthController.java:369-374` — DELETE /sessions/{sessionId} 畸形 ID 未 catch，冒泡 500；同控制器 GET 路径已 catch 并返 404。
3. [GAPC15-P3-003] `V2ContentFeedController.java:123-127` — 单域搜索 recordSearch 未做 best-effort，热搜落库失败会把已成功的搜索拖成 500。

## 3. 逻辑正确性判读（按 3.1 逐项）

- **状态机**：本切片为控制器层，状态迁移全部委托应用服务/领域聚合；控制器内未自行实现状态判断，仅做路由分发与 DTO 映射。二手订单五轴状态→契约单值映射 `stateOf`（V2SecondhandOrderController:822-840）优先级按"钱在哪"排，正确。
- **并发/幂等/事务**：所有写端点（地址簿/跑腿/二手/私信/通知/收藏/会员购买）均强制 `Idempotency-Key` 头，缺失即 400。私信以 `clientMessageId` 作为跨传输（WS↔REST）幂等键（V2DirectMessageController:320），设计正确。活动报名+支付意图、取消报名+退款均在同一 `unitOfWork.inTransaction` 内（V2CampusController:230-240, 265-274），避免半程状态。二手退款服务端现造 `PublicId.random()` 作 ticketId（V2SecondhandOrderController:424），防客户端重放。
- **金额账务**：所有金额字段（`price.minor()`、`wallet.available().minor()`、`entry.amount().minor()`、`order.fee().minor()`）均走 `Money` 值对象，未发现裸 `BigDecimal`/`double` 参与金额计算。lat/long 用 BigDecimal 属合理（非金额）。客户端提交价与服务端价 `requireClientPriceMatches` 完全相等（V2SecondhandOrderController:936-944）。
- **租户与越权**：所有控制器通过 `V2Requests.tenant(request)` 取租户/actor，未发现从请求体读 tenantId。`publicCampuses` 是唯一匿名端点（已文档化，仅返回校区名/坐标公开事实）。二手订单/跑腿/私信均在服务层 `findForActor` 做租户+当事人校验，跨校 404、非当事人 403。
- **失败态与降级**：支付渠道未装配时二手订单 pay 与会员购买均 503 fail-closed（在写之前），不留假单。ORDER/IMAGE/AUDIO 私信卡片、COURSE 收藏等未装配能力显式 `CAPABILITY_NOT_CONFIGURED` 拒绝。通知 enrichActors 关注态查询失败按"全未关注"降级（V2NotificationController:310-312），不拖垮列表。
- **契约一致性**：DTO 与 OpenAPI 词表对齐；未声明字段由 fail-on-unknown-properties 拒。词表映射穷尽（switch），新枚举值编译期覆盖。
- **可观测性**：TraceIdFilter 贯穿写命令；操作审计由领域层承担。控制器层未发现吞异常（catch 后 debug 静默）模式。

## 4. 功能完备性缺口

本切片为控制器尾部，未发现"能不能上线做生意"的功能缺口。需 PM/外部环境验证项：
- 二手订单 pay 端点依赖微信支付/天阙收单配置，未配置时 503（属 C 类，需真商户号验证）。
- 同源证据代写（V2VerificationController:142）依赖对象存储，未配置时 503。
- 跑腿 IMAGE/AUDIO 消息、ORDER 卡片、COURSE 收藏均显式 503，属"未装配"而非 bug，产品决策是否本期上线。

## 5. findings 明细

见 `GAPC15-findings.csv`。3 条均为 A 类（技术缺陷可直接修），工作量合计 < 0.5 人日，非上线阻断项。

## 6. 覆盖账本摘要

- 45 文件全部完整读至 EOF。
- 7 个文件清单 start=EOF（缺口为空），已在 ledger 标注。
- 无"部分读"、无"未读"。

## 7. 旧结论复核

本切片为补缺批次，未直接复核旧结论。代码注释中引用的历史修复（P2-38 争议提前拦截、ER-10 广场隐去收件地址、V-20 微信同意门槛、P1-29 私信跨传输幂等等）在本次读到的代码中均有对应实现，注释与代码一致。

## 8. 死代码与半成品清单

- 本切片未发现无调用路径的死代码。V2PaymentController 中 `requireNoOperatorNote`/`requireNoDestinationHint`/V2WalletController 中 `requireNoDestinationHint` 为未装配字段的显式拒绝守卫，属主动 fail-closed，非死代码。
- V2DirectMessageController 的 ORDER/IMAGE/AUDIO 卡片分支显式抛 CAPABILITY_NOT_CONFIGURED，是"预留但未开放"，有契约注释说明，非半成品 bug。

## 9. 本次审不出结论的问题

- `AggregateSearchService.normalize(null)` 的确切行为（是否 NPE）需读该类确认；本切片仅读到控制器调用点。
- `revokeDeviceSession` 服务层是否真的校验会话归属（控制器未显式校验，依赖服务层）未在本切片覆盖。
- 真支付/真对象存储/真集群行为未验证（C 类）。

## 10. 自检（抽 3 条回读核对行号）

1. **GAPC15-P2-001** 回读 V2ContentFeedController.java:138-147：确认 `searchAggregate` 入口无 `q == null || q.isBlank()` 判断，而 `searchContents` (line 117-119) 有。成立。
2. **GAPC15-P3-002** 回读 AuthController.java:369-374：确认 `revokeSession` 直接 `PublicId.parse(sessionId)` 无 try/catch；对比 line 384-389 GET 路径有 try/catch。成立。
3. **GAPC15-P3-003** 回读 V2ContentFeedController.java:123-127：确认先 `outlets.search(...)` 再 `aggregateSearch.recordSearch(...)`，recordSearch 未 try/catch。成立。

ledger 45 行 vs 清单 45 文件，逐行比对一致。
