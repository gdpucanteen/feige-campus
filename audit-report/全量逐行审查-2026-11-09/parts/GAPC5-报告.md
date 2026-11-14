# GAPC5 feige-infrastructure db.money + db.platform 仓储逐行审查报告（L1）
> 审查范围：server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/{money,platform} 下 45 文件 / 10,057 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 3；A 3 / B 0 / C 0
- 一句话判断：本批 jOOQ 仓储整体质量高——租户谓词、乐观锁 CAS、显式 1062 区分幂等键/主键、AAD 密文列、append-only 不变量、可见性白名单下推均落实到位；3 条 P3 均为类型不一致/死代码/低频并发边角，无上线阻断。

## 2. 最致命的 3 条（带 file:line）
1. [GAPC5-P3-001] `JooqAdminReadGateway.java:104` — `F_FEE` 声明为 `Field<BigDecimal>` 后全文件未引用，死字段（实际 fee_minor 在 :249 内联用 Long 投影）
2. [GAPC5-P3-002] `JooqNavConfigRepository.java:84` / `JooqPlatformContactConfigRepository.java:89` — version 列是 BIGINT 却用 `fetchOne(0, Integer.class)` 回查冲突，类型不一致
3. [GAPC5-P3-003] `JooqNotificationChannelConfigRepository.java:92-114` — upsert 为 UPDATE-then-INSERT read-modify-write，并发首插同 kind 会双插撞唯一键

## 3. 逻辑正确性判读
- **状态机**：ApprovalRepository PENDING/APPROVED/EXPIRED 闭合，expireStale 同时收 APPROVED 是"待执行也有过期"设计；DurableJob/ModerationQueue/FeedbackTicket/AdminExportJob 状态 CAS 正确。
- **并发/幂等/事务**：MoneyLockContentionGuard 重试 + ThreadLocal depth 防重入；JooqNotificationFactGateway 显式 1062 区分 uk_notification_dedupe（返回 false 幂等）与主键（抛 CONFLICT），markDelivered 用 NOT FIND_IN_SET 谓词 CAS 追加；PageTemplateRepository revision append-only + SHA-256 校验和就地改写即抛；ScheduleRepository batchKey 幂等重放零写入、旧批次转历史不删。
- **金额账务**：本批无金额写入路径（JooqSettlementGateway 是桥接适配器，委托 money 上下文）；fee_minor/credit 投影在 AdminReadGateway 全走 Long minor，BigDecimal 仅用于评分/学分展示。
- **租户越权**：所有 update 路径 WHERE 均带 TENANT_ID.eq（updateCourse/updateTemplate/repointPublished/release 等）；QuestionAccessGateway 题目租户≠读者活动租户直接拒；ContentAccessGateway 可见性白名单下推；SearchMirrorStore 白名单（PUBLIC/SCHOOL_ONLY/VERIFIED_ONLY）而非黑名单，杜绝 existence 探针泄漏。
- **失败态降级**：NotificationChannelConfig 解析失败降级 allInApp；NotificationPreference 缺失行=全开启；OperationAudit append-only 不吞错；SearchBuildRun 显式声明 ES BLOCKED 不空转变绿。
- **可观测性**：无静默吞异常点。

## 4. 功能完备性缺口
无上线阻断缺口。3 条 P3 均为边角清理，不阻断上线。

## 5. findings 明细
见 `GAPC5-findings.csv`（3 条）。

## 6. 覆盖账本摘要
45/45 文件完整读，无异常。详见 `GAPC5-ledger.csv`。

## 7. 旧结论复核
本切片未涉及旧 audit-findings 结论的直接复核对象。

## 8. 死代码与半成品清单
- `JooqAdminReadGateway.F_FEE`(:104)：死字段（GAPC5-P3-001）。
- 其余 private static 字段均被引用；包级静态方法（enforceInAppAlwaysOn/renderRouteTemplate/toJsonMap/updatedAt/mutedByUserSwitch/sha256Hex）均注释明确供测试或跨包调用。

## 9. 本次审不出结论的问题
- JooqScheduleRepository.replaceTerm 是否在调用方事务内执行（本类无 @Transactional 注解，依赖组合层）；
- JooqSearchBuildRun 的 ES 执行器尚未落地，全量重建入口的显式失败点在组合层，不在本切片。

## 10. 自检（抽 3 条 finding 回读核对行号）
1. GAPC5-P3-001 回读 JooqAdminReadGateway.java:104：grep 确认 F_FEE 仅声明行一处，buildSubjects :249 内联 `field(name("fee_minor"), Long.class)`。✓
2. GAPC5-P3-002 回读 JooqNavConfigRepository.java:84：确认 `.fetchOne(0, Integer.class)`，VERSION 字段声明于 :33 为 `Field<Long>`；JooqPlatformContactConfigRepository.java:89 同模式。✓
3. GAPC5-P3-003 回读 JooqNotificationChannelConfigRepository.java:92-114：确认先 UPDATE（:92）后按 0 行 INSERT（:102），无 onDuplicateKeyUpdate。✓
- ledger 行数 = 45，与 inventory 文件数一致。✓
