# GAPC7 基础设施安全与存储适配器 + 仓储测试逐行审查报告（L1）

> 审查范围：`server-v2/feige-infrastructure/` 下 11 个 security/storage 主源码文件（补缺行）+ 34 个 db/channel/ai/cache/content 测试文件（全量），共 45 文件 / 6,199 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要

- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0
- 一句话判断：本切片为基础设施层安全原语（HMAC/JWT/TOTP/MFA/S3）与 jOOQ 仓储 SQL 形状测试，整体设计严谨、fail-closed 边界清晰；唯一缺陷是一个测试文件的中文注解编码乱码，不影响运行。

## 2. 最致命的 3 条

本切片无 P0/P1 级别问题。

## 3. 逻辑正确性判读

### 3.1 安全原语（11 个主源码文件）

- **状态机**：MfaTicketStore.State（PENDING→CONFIRMED→INVALIDATED/EXPIRED）闭合，`canTransitionTo` 显式列出合法迁移，终态不可出（MfaTicketStore.java:90-96）。
- **并发/幂等/事务**：MFA code 消费走 CAS（`consumeCode(secretRef, expectedPrevious, newCodeHash)`），防同一时间步重放（TotpOtpAdapter.java:111）；JWT 撤销清单按 jti 索引，access 令牌 TTL ≤15 分钟强制校验（JwtTokenAdapter.java:63-65）。
- **金额账务**：本切片无金额计算逻辑（存储/安全原语层）。
- **租户与越权**：JooqMediaAccessAdapter 所有查询带 `tenant_id` 谓词，`requireAttachableRow` 校验 `actorId.equals(row.ownerId())`（JooqMediaAccessAdapter.java:191-193）；`findRecentByParty` 的 OR 两侧都包在租户谓词下（JooqErrandOrderRepositoryTest.java:319-338 测试锁定此形状）。
- **失败态与降级**：UnconfiguredMediaAccessAdapter / UnconfiguredVerificationEvidenceAdapter 均为 fail-closed（抛 CAPABILITY_NOT_CONFIGURED），仅 release/retire/schedulePurge 留痕跳过——注释明确解释"不谎报已回收"。
- **契约一致性**：本切片为基础设施端口实现，DTO 一致性由上层切片覆盖。
- **可观测性**：Unconfigured* 类静态块打 WARN 日志；JooqMediaAccessAdapter 的退休未执行走 log.warn。

### 3.2 测试质量（34 个测试文件）

- **真断言**：所有测试断言 SQL 形状（where 子句内容、绑定值数量与逐值比对、SET/WHERE 分段），不是"跑通了就算过"。
- **被 mock 掉的逻辑**：RecordingDatabase 是 jOOQ DSLContext 的内存录制替身，只记录 SQL 不执行——这是仓储单测的标准做法，实际 SQL 正确性由集成测试（`-Pintegration`）覆盖。
- **测试覆盖关键路径**：CAS 谓词（状态+版本）、唯一键冲突翻译、租户谓词、并发竞争（0 行受影响）、边界值（空值/超宽/坏载荷）都有对应断言。

## 4. 功能完备性缺口

本切片为基础设施层，不直接面向用户功能。无上线阻断缺口。

- S3VerificationEvidenceAdapter：依赖真实 OSS 凭证，当前为 C 类验证项（真对象存储连通性不在单测射程）。
- Unconfigured* 适配器：明确标注"待接真媒体上下文 + OSS 后替换"。

## 5. findings 明细

| ID | 位置 | 问题 | 影响 | 证据原文 | 建议 | 处置 |
|----|------|------|------|----------|------|------|
| GAPC7-P3-001 | JooqSecondhandTransactionRatingRepositoryTest.java:39,60,118 | @DisplayName 中文注解乱码（UTF-8 被按 GBK 解码后的 mojibake） | 测试报告可读性差，开发者无法从注解理解测试意图 | `@DisplayName("璁㈠崟鏂硅鍙栧湪 SQL 涓悓鏃堕檺瀹氱鎴峰拰璁㈠崟 ID")` | 以正确 UTF-8 重写这三条 @DisplayName | A |

## 6. 覆盖账本摘要

45 文件全部完整读入，无部分读、无未读。详见 `GAPC7-ledger.csv`。

## 7. 旧结论复核

本切片为补缺批次，未涉及旧结论复核。

## 8. 死代码与半成品清单

本切片范围内未发现死代码。Unconfigured* 两个适配器是明确的"未配置时的 fail-closed 实现"，有装配位置引用（注释中说明），不算死代码。

## 9. 本次审不出结论的问题

- 真 MySQL 上 RecordingDatabase 录制的 SQL 是否实际执行成功（列名/类型/约束是否匹配）——需集成测试环境验证（C 类）。
- 真 OSS/S3 连通性与预签名 URL 正确性——需真对象存储环境（C 类）。
- 真微信/天阙渠道报文互通性——需真商户号与沙箱环境（C 类）。

## 10. 自检

- 抽 3 条回读核对：
  1. GAPC7-P3-001 → 回读 JooqSecondhandTransactionRatingRepositoryTest.java:39 → 确实是乱码，成立。
  2. JwtTokenAdapter.java:63-65 access TTL ≤15min 断言 → 回读 → 确实在构造器校验，成立。
  3. MfaTicketStore.java:90-96 状态机迁移表 → 回读 → PENDING→{CONFIRMED,EXPIRED,INVALIDATED}、CONFIRMED→{INVALIDATED}、终态不可出，成立。
- ledger 覆盖清单 45 文件（与 GAPC7.txt 行数一致）。
- 确认无"读目录当读文件"——每个文件都通过 Read 工具打开并读到 [End of file.]。
