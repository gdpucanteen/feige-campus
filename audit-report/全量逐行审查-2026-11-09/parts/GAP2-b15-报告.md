# GAP2-b15 补读批次 逐行审查报告（L1）

> 审查范围：补读清单 `_inventory/GAP2-b15.txt`，45 文件 / 约 6,800 行（含区间补读 3 段）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要

- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 2；A 2 / B 0 / C 0
- 一句话判断：本切片 44 个文件是测试（Java 单测/IT/E2E + Vitest spec），1 个文件是小程序源码 `stores/draft.ts`。测试质量整体高：真库 IT 钉死 SQL 列语义、E2E 覆盖真链路、fail-closed 断言充分。无阻断上线问题。

## 2. 最致命的 3 条

本切片无 P0/P1。P3 两条：

1. `GAP2-b15-P3-001` `V2RecoveryCaptchaE2EIT.java:111` — 种子未消费的验证码残留真库死行
2. `GAP2-b15-P3-002` `draft.ts:109` — readMediaDraft 冗余 typeof 检查（无害）
3. 无第三条

## 3. 逻辑正确性判读

- **状态机**：测试覆盖了匿名化批处理轮数上限、评价窗口 7 天边界、定时帖编辑后三列清空、支付同键并发收敛 100 路、信用分 0/100 收敛。状态机断言充分。
- **并发/幂等/事务**：`TradeApplicationServiceTransactionBoundaryTest` 对 14 个写用例逐一断言进入显式事务恰好一次；`SameKeyCreatePaymentConcurrencyTest` 用 100 路并发 + BlockingIdempotency 模拟行锁等待，验证同键收敛为 1 单、不同请求体 `IDEMPOTENT_KEY_REUSED` 拒绝；`media-review/index.spec.ts` 验证 409 冲突不刷新掩盖。
- **金额账务**：`SecondhandFeeSnapshotApplicationTest` 验证下单冻结买家服务费 500/卖家佣金 1000/平台营收 1500/会员折扣 20% 后 400/800/1200，Math 正确；`money.spec.ts` 验证 `*Minor` 整数原样上送、refund skipRetry 不换键重发。
- **租户越权**：`V2AdminErrandZoneControllerTest` 验证 202 校区域不出现在 101 校列表；`AuthSessionEndpointTest` 验证他人会话 404 不泄漏存在性；`V2IdentityE2EIT` 验证切校按 tenant_membership 事实而非请求体。
- **失败态降级**：`MoneyContextWiringTest` 验证未配置微信支付时 `RegistryBackedPaymentGateway` 拒绝式桩抛 `CAPABILITY_NOT_CONFIGURED`；`S3BlobStorageIT` 验证认证材料未 seal 拒绝 signForRead；`ad-slots.spec.ts` 验证 503 渠道未配置如实提示不伪装成功。
- **契约**：`growth.spec.ts` 钉死字面路径（不拿 GROWTH_PATHS 自证）；`V2AdminExportE2EIT` 验证契约词↔内部主体名翻译、PII 列漏登记 400。
- **可观测性**：各管理端测试验证审计行落 operation_audit、查看即审计（DM_CONVERSATIONS_VIEW/DM_CHAT_VIEW）。

## 4. 功能完备性缺口

本切片为测试切片，无业务功能缺口。测试本身覆盖度高：

- 真库 IT 用例（ContentTitleIT/ContentScheduledPublishIT/ErrandRiderIncomeNullContractIT/RabbitPublisherConfirmIT/S3BlobStorageIT）直接在 InnoDB/真 MinIO/真 RabbitMQ 上验证，而非内存替身。
- E2E 用例（V2WechatClaimE2EIT/V2IdentityE2EIT/V2RecoveryCaptchaE2EIT/V2RateLimitE2EIT/V2AdminExportE2EIT）起真 Spring Boot 上下文。

## 5. findings 明细

### GAP2-b15-P3-001（A）
- 位置：`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2RecoveryCaptchaE2EIT.java:111`
- 问题：`String burnedForChallenge = seedCaptcha();` 向真库 `auth_captcha` 插入一行已知答案验证码，但该行从未被任何请求消费（后续挑战用例在行 119 重新 seed）。注释自称"占位引用避免未用告警"。
- 影响：测试数据库残留一行已过期未消费验证码；E2E 用独立容器，无跨用例污染。
- 证据：`String burnedForChallenge = seedCaptcha();` 行 111；`// burnedForChallenge 未使用仅表示挑战侧验证码独立性；占位引用避免未用告警。` 行 148
- 建议：删除该行或改为实际消费。
- 处置：A（技术整洁，直接删）

### GAP2-b15-P3-002（A）
- 位置：`apps/mini-program/src/v2/stores/draft.ts:109`
- 问题：行 108 已 `typeof candidate.mediaId !== 'string'` 跳过，行 109 又 `if (!candidate.mediaId) continue` 重复判空。
- 影响：无功能影响；空串 mediaId 在 109 行被拦，与 108 行非字符串路径互补。
- 证据：`if (typeof candidate.key !== 'string' || typeof candidate.mediaId !== 'string') continue` 行 108；`if (!candidate.mediaId) continue` 行 109
- 建议：合并为一行。
- 处置：A

## 6. 覆盖账本摘要

45 文件全部完整读，详见 `GAP2-b15-ledger.csv`。3 个区间补读文件：
- `errand-order/index.spec.ts`：读 1451-1606（156 行）
- `LowcodeNode.spec.ts`：读 1279-1424（147 行）
- `SameKeyCreatePaymentConcurrencyTest.java`：读 81-222（143 行）

## 7. 旧结论复核

本切片为补读批次，不涉及旧报告结论复核。

## 8. 死代码与半成品清单

无。`MediaReclaimWorkerTest` 行 109 注释承认"回收 0 无法与没有候选区分"，但这是测试中已知的 worker 语义（剩余候选留给下一轮），不是死代码。

## 9. 本次审不出结论的问题

- 真库 IT/E2E 均需 Docker daemon 拉起 MySQL/MinIO/RabbitMQ 容器；本切片未实际运行测试，仅静态审读测试代码本身。测试是否真的绿、是否有 skipped，需 L3 运行时验证。
- `draft.ts` 作为唯一源码文件，其页面调用方（发布页）如何处理 `writeFormDraft` 返回 false 未在本切片范围内。

## 10. 自检

抽 2 条 finding 回读核对行号（清单仅 2 条 finding）：
1. `V2RecoveryCaptchaE2EIT.java:111` — 回读确认行 111 正是 `String burnedForChallenge = seedCaptcha();`，成立。
2. `draft.ts:109` — 回读确认行 109 正是 `if (!candidate.mediaId) continue`，行 108 是 typeof 检查，成立。

ledger 与清单文件数比对：清单 45 行，ledger 45 行，一一对应。无"读目录当读文件"。
