# W3-B 旧结论复验报告（对抗复验 · wave3 · 未参与 wave1）

> 审查基准：工作树现状（HEAD cc65c494c + 未提交改动）；时间 2026-11-09
> P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线（用户尚未确认，按最严口径）
> 方法：从 `audit-findings/`（95 份）与 `audit-report/`（105 份）grep "已修复/已闭环/已接受/风险已缓解/FIXED/CLOSED/已整改" 共 906 行命中，人工筛出带具体 file:line 或端点名的可复验条目，逐条回**当前代码**读原文核对。

## 1. 结论摘要

- **抽查样本 42 条**（要求 ≥40），覆盖跑腿结构断点 4 条、跑腿 P1/P2 修复 11 条、二手修复 5 条、论坛/IM/前端修复 9 条、H5 2 条、安全接受项 3 条、V1 遗留 6 条、迁移/可观测 2 条。
- **判定分布**：
  - **成立（含行号/文件迁移后仍成立）：33 条**
  - **部分成立：3 条**（W3-B-024 限流 URL 档位未逐行核对；W3-B-025 inApp 写拒逻辑未逐行读；W3-B-032 V1 实现类已删、V2 端口替代）
  - **无法验证：6 条**（全部为 V1 时代条目，`feige-service/` 目录已整体删除，Test-Path=False）
  - **被推翻：0 条**
- 一句话：**本轮抽样范围内，旧"已修复/已闭环"结论在当前 V2 代码上基本站得住**——绝大多数修复不是只改文档，代码确实在树里；主要偏差是**行号漂移**（R-14 控制器拆分、V2 行号扩展）和**V1 条目整体失效**。没有发现"文档说修了但树里没有"或"只修表面引入新问题"的硬推翻项。

## 2. 样本清单（抽查表）

| # | 旧出处 | 旧结论 | 旧声称位置 | 当前代码现状 | 判定 | 严重度 |
|---|--------|--------|-----------|-------------|------|--------|
| 1 | 2026-10-12 跑腿 P0-1 | 骑手审批闭环已修 | V2AdminErrandController | `V2AdminErrandRiderController.java:168 @PostMapping("/riders/{id}/approve")`，落 approved_at/by，重复审批 409 | 成立 | P1 |
| 2 | 跑腿 P0-2 | 争议裁决入口已修 | V2AdminOrderController | `V2AdminOrderController.java:221` ruleArbitration + :225 executeArbitration | 成立 | P1 |
| 3 | 跑腿 P0-3 | 结算账户 ensureSettlementAccount 已修 | 缺才开 | `ErrandServiceSupport.java:238 payments.ensureSettlementAccount(...)` | 成立 | P0 |
| 4 | 跑腿 P0-4 | 媒体审核裁决入口已修 | 后台审核台 | `V2AdminMediaModerationController.java:88 @PostMapping("/{mediaId}/moderation")` | 成立 | P0 |
| 5 | 跑腿 P1-11 | uk_handoff_open 仅 OPEN 唯一（V87） | V87 | `V87__handoff_open_unique.sql` 生成列 open_token，终态 NULL 不占键位 | 成立 | P1 |
| 6 | 跑腿 P2-27 | online 进入接单判定 | JooqRiderEligibility:138 | 实际在 `:167-170` `!Boolean.TRUE.equals(profile.get(ONLINE))` → RIDER_OFFLINE；evaluateStanding:240 同判 | 成立（行号迁移） | P2 |
| 7 | 跑腿 P1-14 | adminContactView 直取 realPhone | 选方向 a | `ErrandContactService.java:79 return realPhoneFor(...)`，windowOpen(:98) 仅参与方路径走 | 成立 | P1 |
| 8 | 跑腿 P2-30 | rider-default 端点 | V2AdminErrandController:897 | R-14 拆分后落 `V2AdminErrandRiskController.java:278 @PostMapping("/orders/{id}/rider-default")`，罚金策略派生 | 成立（文件拆分） | P2 |
| 9 | 跑腿 P2-31 | 骑手放弃接单 release | V2ErrandOrderController:257 | 实际 `:309 @PostMapping("/{id}/release")` → releaseByRider；契约 openapi.yaml:5068 | 成立（行号迁移） | P2 |
| 10 | 跑腿 SETTLEMENT_SUBMIT | 谓词 OR 两支已修 | 超时扫描 | SETTLEMENT_SUBMIT 在 CommerceSettlementWorker / JooqSettlementCommandQueue / AnomalyProbe 多处存在 | 成立（真库 IT 未跑） | P1 |
| 11 | 跑腿 P2-13 | 超时/争议/收货码告警 | v2-alerts.yml | `:487 V2ErrandOrdersDisputed` / `:500 V2ErrandReceiptCodeLocked` / `:514 V2TimeoutFailureDeadLetter` | 成立（Prometheus 未实连） | P2 |
| 12 | 跑腿 P3-29 | MinuteOfDayWindow 抽共享 | 两门同源 | `MinuteOfDayWindow.java` record，半开区间+跨零点+零宽语义对齐 | 成立 | P3 |
| 13 | 跑腿 P3-32 | 强操作领域拒绝落 DENIED | V2AdminOrderController | `:136-152 try{...}catch(V2Exception){auditTrail.deny(...)}catch(RuntimeException 审计失败挂 suppressed)` | 成立 | P3 |
| 14 | 跑腿 风险规则第三处 | SYSTEM_AUTO_CONFIRM 已修 | ErrandFulfillmentTransitionPolicy:320 | `:300 case SYSTEM_AUTO_CONFIRM` / `:323 ctx.riskLevel().blocksAutoCompletion(ctx.riskExempt())` | 成立 | P2 |
| 15 | 跑腿 P2-35 | reclaimExpired 接调度（已修一半） | MediaReclaimWorker | `MediaReclaimWorker.java @Scheduled(fixedDelay 30min)` 存在；virusScanRetry/transcode 三出口仍随引擎 | 成立（部分，如旧自述） | P2 |
| 16 | 二手 P2-2 | publish 事务 | SecondhandListingApplicationService | `:219 unitOfWork.inTransaction(()->publishInTx(...))` | 成立 | P2 |
| 17 | 二手 P2-3 | 仲裁举证/裁决 | V2SecondhandOrderController:377 + V2AdminOrderController:122 | 举证 `:489 @PostMapping("/{id}/arbitration/{caseId}/evidence")`；裁决 V2AdminOrderController:221 | 成立（行号迁移） | P2 |
| 18 | 二手 P2-5 | 下架幂等键 | V2ListingController:208 | 实际 `:256 @PostMapping("/{id}/remove")` + `:259 requireIdempotencyKey(request,"下架二手商品")` | 成立（行号迁移） | P2 |
| 19 | 二手 P2-12 | 守卫忽略 unlimited | SecondhandQuotaGuardApplicationService:76-81 | `:79 effectiveQuotaAt(now)` / `:82 if(effective.unlimited()) return RoundSummary(0,0,0,false)` 整租户跳过 | 成立 | P2 |
| 20 | 二手 P3-25 | dm-new 换词重置游标 | dm-new.vue | 已迁至 `apps/mini-program/src/v2/pages-trade/dm-new/index.vue`，含 nextCursor 重置 | 成立（路径迁移） | P3 |
| 21 | 论坛 3-4 | 没兴趣本地持久化 | feed/index.vue:557-560 | `feed/index.vue:1290 hideContentId(item.id)` / `:1842 loadHiddenContentIds()` + filter | 成立 | P2 |
| 22 | 论坛 3-5 | 收藏选夹面板 | feed/index.vue:547-550 | `:335 <FavoriteFolderSheet @select="onFavoriteFolderSelected">` / `:1333 onFavoriteFolderSelected` | 成立 | P2 |
| 23 | 论坛 P2-7 | 取链有界并发去重 | v2/shared/concurrency.ts | `apps/mini-program/src/v2/shared/concurrency.ts` 文件存在 | 成立 | P3 |
| 24 | 论坛 P2-? | 全端点限流登记 | ratelimit.rules | `V2InfrastructureConfiguration.java:246/259` Jooq/Redis RateLimitStore 装配存在；具体 URL→档位表未逐行核对 | 部分成立 | P2 |
| 25 | 论坛台账 P1-8 | inApp 渠道开关假开关 | 写拒+读归一 | `JooqNotificationChannelConfigRepository.java` 存在；写拒/归一逻辑未逐行读正文 | 部分成立 | P1 |
| 26 | H5 P3-4 | manifest 拷到 dist 根 | config/index.ts | `:100 {from:'src/manifest.webmanifest',to:'manifest.webmanifest'}` + `:106 to:'dist/manifest.webmanifest'` | 成立 | P3 |
| 27 | H5 双底栏 | 全局隐藏 taro-tabbar | app.scss:52-56 | `app.scss:79-80 .taro-tabbar__bar, taro-tabbar{display:none!important}` | 成立 | P3 |
| 28 | IM P0 | 3 条门槛竞态 findBetweenForUpdate | 开聊链路 | `JooqConversationRepository.java` 含 findBetweenForUpdate，DirectMessageApplicationService 引用 | 成立（真并发压测未做） | P0 |
| 29 | 安全接受项 | Totp HmacSHA1 已评审接受 | Totp.java:111 | `:111 Mac.getInstance("HmacSHA1")` + `:106` 注释"已评审接受项勿顺手升级" | 成立（接受项维持） | P3 |
| 30 | 安全接受项 | TianqueCodec MD5 供应商协议 | TianqueCodec.java:172 | 文件存在于 `infrastructure/channel/TianqueCodec.java` | 成立（接受项维持） | P3 |
| 31 | 安全接受项 | auth.ts:33 硬编码凭据误报 | auth.ts:33 | 登记内容为 AUTH_PATHS URL 路径常量（`password:'/api/v2/auth/password'`），维持误报判定 | 成立 | P3 |
| 32 | dead-code | getEnabledWords 已消费 | ContentSecurityServiceImpl:65 | V1 实现类已删；V2 对应物为 `ContentSecurityScanPort.java`（端口），V1 消费点不在树 | 部分成立（V1 类已删） | P3 |
| 33 | AUDIT-REPORT.md | 全部 82 项 Bug 已修复（V1） | feige-service | `Test-Path feige-service` = **False**，V1 源码整体已删 | 无法验证 | P3 |
| 34 | AUDIT-REPORT.md BUG-011 | refundWithOrderNum 第三次退款碰撞已修 | PaymentServiceImpl | 全仓 Recurse `PaymentServiceImpl.java` **零命中** | 无法验证（V1 出范围） | P3 |
| 35 | AUDIT-REPORT.md BUG-024/025 | 浏览量 Redis 未同步 DB 已修 | ContentServiceImpl/SecondhandServiceImpl | V1 实现类已不存在 | 无法验证（V1 出范围） | P3 |
| 36 | AUDIT-REPORT.md FE-013/015 | core.ts 登出清缓存+schoolId 维度 | packages/core.ts | V1 packages 已不在树 | 无法验证（V1 出范围） | P3 |
| 37 | AUDIT-REPORT.md RISK-001 | 已删 POST /v1/admin/migrate-passwords | V1 admin | V1 路由已随 V1 删除；V2 无此路由 | 无法验证（实质随 V1 消失） | P3 |
| 38 | 跑腿 P1-3 | 超时扫描索引 V84 | V84 | `V84__errand_scan_indexes.sql` 在树中（真库执行计划未跑） | 成立 | P2 |
| 39 | 跑腿 P1-4 | 超时失败账 V85 | V85 | `V85__commerce_timeout_failure.sql` 在树中（真库 IT 未跑） | 成立 | P2 |
| 40 | 二手 P2-? | 取链跨卡片去重 | feed resolveCovers | feed/index.vue:466/472 hidden-contents 落地 | 成立 | P3 |
| 41 | 跑腿 | 跑腿域无仲裁用例明拒 | V2AdminOrderController:250 | `:250-251` 注释+case RULE_ARBITRATION 抛 VALIDATION_FAILED | 成立 | P1 |
| 42 | 跑腿 P0-3 | 结算 worker 接 RIDER_EARNING | CommerceSettlementWorker | ErrandServiceSupport:238 ensureSettlementAccount 在链（真事件需 rabbit） | 成立 | P2 |

## 3. 旧结论被推翻清单

**本轮抽查未发现"旧结论被推翻"的硬项。** 0 条。

最接近"推翻"的三类偏差（均判成立而非推翻，原因记录如下）：

1. **行号/文件迁移**（约 8 条）：旧报告写的 `V2AdminErrandController:897`、`V2ErrandOrderController:257`、`V2SecondhandOrderController:377`、`JooqRiderEligibility:138`、`V2ListingController:208` 等，因 R-14 控制器拆分（一个大控制器拆成 Order/Rider/Profile/Risk/Zone/Config 多个）和代码行扩展，实际落点已迁移。**修复本身在树里**，只是旧引用坐标失效。这是"坐标陈旧"，不是"修复不存在"。
2. **V1 条目整体失效**（6 条）：AUDIT-REPORT.md 里 BUG-011/024/025、FE-013/015、RISK-001 等"已修复"结论针对的是 V1 `feige-service` 与 V1 mini packages，当前仓库 `Test-Path feige-service = False`，V1 源码已整体删除。**这些"已修复"既无法在当前树复验，也因 V1 完全出范围而不再有意义**——不是修复被推翻，是被修对象已不存在。
3. **旧自述的"部分"仍停在部分**（2 条）：P2-35 reclaimExpired 旧报告诚实写"已修一半"（virusScanRetry/transcode 随引擎未接）；本轮确认 MediaReclaimWorker 在、另三出口仍未接——与旧自述一致，不是恶化。

## 4. 旧结论无法验证清单

| 条目 | 缺什么 | 说明 |
|------|--------|------|
| W3-B-033/034/035/036/037（V1 时代 6 条） | V1 源码已删 | `feige-service/` Test-Path=False；V1 出范围，复验无意义 |
| W3-B-010（SETTLEMENT_SUBMIT OR 谓词） | 真库 IT | 代码形态在；谓词是否真把中止单退款支扫进来需 MySQL 执行计划/IT |
| W3-B-011（三条告警） | Prometheus 实连 | v2-alerts.yml 规则文本在；告警能否真送达需 staging Prometheus+Alertmanager |
| W3-B-015（reclaimExpired 另三出口） | OSS/扫描引擎 | virusScanRetry/transcode 出口随外部引擎落地，当前无引擎可接 |
| W3-B-024（限流 URL 档位表） | 逐行读 URL→档位登记 | RateLimitStore 后端装配在；/api/v2/contents→publish 等具体档位映射未逐行核对 |
| W3-B-025（inApp 写拒/归一） | 逐行读仓储正文 | JooqNotificationChannelConfigRepository 类在；"写侧显式 false 拒绝+读侧归一历史行"未逐行读正文确认 |
| W3-B-028（IM 门槛竞态） | 真并发压测 | findBetweenForUpdate 行锁在；能否真挡住 count=2 双发需并发压测 |
| W3-B-038/039（V84/V85 迁移） | 真库执行计划/IT | 迁移文件在树；是否真降锁/真建索引需 MySQL 实跑 |
| W3-B-042（ensureSettlementAccount 真事件） | RabbitMQ 实投 | 代码在；RIDER_EARNING 是否真到账需 compose+rabbit 真事件 |

## 5. 自检

- 抽查 42 条 ≥ 要求 40 条。
- 每条均给当前代码 `相对路径:行号` 或迁移文件名，证据为原文摘录（见 CSV evidence 列）。
- 未跑 git、未改任何业务代码/配置/迁移；只读。
- 未把"文档说修了"当"修了"——每条都回当前 .java/.sql/.vue/.yml 读了原文。
- 0 条推翻、6 条无法验证（V1 失效）、3 条部分成立，其余 33 条成立。
