# GAP5-b2 后端测试与实现残差逐行审查报告（L1）

> 审查范围：`_inventory/GAP5-b2.txt` 清单 45 文件 / 16,316 磁盘总行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**
> 备注：清单文件在审查期间被重新生成（05:55:21），实际 45 文件而非编排方预估的 18 文件；以磁盘清单为准。

45 文件共 16,316 行，实读 1,734 残差行（start+1 至末行），缺口 0。

## 1. 结论摘要

- 覆盖：清单 45 文件，完整读 45（每文件均读到磁盘末行），部分读 0，未读 0
- 发现：P0 0 / P1 1 / P2 2 / P3 2；A 5 / B 0 / C 0
- 一句话判断：本批残差多为测试桩尾部、DTO record、CSS 收尾和基础设施配置，无核心逻辑缺陷；唯一需立即处理的是 staging 私钥入库。

## 2. 最致命的 3 条（带 file:line）

1. **[GAP5-P1-001]** `docker-v2/nginx/ssl/privkey.pem:1-28` — RSA 2048 私钥明文提交仓库
2. **[GAP5-P2-001]** `server-v2/feige-bootstrap/.../AccountBanExpiryWorker.java:51-54` — 解封任务失败仅 log 无 metric/告警
3. **[GAP5-P2-002]** `V164__errand_secondhand_weight_pricing.sql:23-32` — 档位重量递增仅靠应用层，DB 无约束

## 3. 逻辑正确性判读

### 状态机
- `Account.effectiveStatus()`（Account.java:236-242）正确处理限时封禁到期自动转 ACTIVE；`bannedNow()`（:245-248）永久封禁恒 true、限时按时刻判定。状态迁移前置校验在 `copyStatus()`（:271-279）用 `status != expected` 抛异常。
- `FeedbackTicket.close()`（FeedbackTicket.java:102-115）仅允许 HANDLING→CLOSED，outcome 限 RESOLVED/REJECTED，状态机闭合。
- 跑腿管理端状态迁移：本批仅含 V2AdminErrandConfigController 的 DTO record 尾部（:339-377），订单状态迁移逻辑在前批已覆盖，本批无新增状态迁移用例残差。

### 并发/幂等/事务
- `PaymentApplicationService.decide()`（:742-747）有 `alreadyDecided()` 守卫，幂等设计正确。
- `admin.ts` 所有写操作带 `idempotencyKey: generateIdempotencyKey()`（:1923,1929,1953,1958,1963）。

### 金额账务
- V164 价目表 `fee_minor BIGINT`（分单位），与 `Money` 值对象一致；`@Min(1) @Max(20_000)` 边界合理（0.01~200 元）。
- `AdminDateOnly.endOfDay()`（:23-33）唯一换算点，UTC 日末，时区一致性正确。

### 租户越权
- `Account.belongsTo()`（:262-264）按 tenantId 校验；`V2PageSkinClientController`（:27-31）只读 C 端目录，不带管理面元数据。

### 失败态降级
- `AccountBanExpiryWorker.runOnce()`（:44-55）catch RuntimeException 返回 0，文档说明"下一 tick 再取"，但无指标。
- `PaymentApplicationService` 未知回调走 `reject()` + audit，不静默。

### 测试质量
- `TradeFundsPolicyTest`（59 行全量）：4 个 @Test 均有真实 assertThat 断言，覆盖 null/blank/非法值回落、四类代收拦截、自营放行、代收模式全放行。无 assertNotNull 凑数、无 @Disabled、无注释断言。
- `AccountBanExpiryWorkerTest`（45 行全量）：mock 验证 liftExpiredBans 被调用、异常返回 0，断言真实。
- `LowcodeSchemaPrecheckTest` 残差（:495-540）：assertThatCode().doesNotThrowAnyException() + actorIds 拒绝断言，真实。
- `admin.spec.ts` 残差（:480-522）：SSE 解析、幂等 key、路径常量断言，真实。
- `security/index.spec.ts` 残差（:394-428）：权限行渲染、MFA enroll 断言，真实。
- 结论：本批测试断言质量良好，未发现凑数或被跳过的断言。

## 4. 功能完备性缺口

1. 跑腿按重量档位计价（V164）已建表 + 管理端 DTO + 测试仓储，但本批未覆盖服务层取价逻辑（SecondhandErrandPricingService 在前批）。超重不给价的产品文案"联系客服人工报价"需前端配合（上线前必须，2 人日）。
2. 规则文档 V165 播种 6 份 DRAFT 占位，正文全部"待运营填写"——上线前必须由法务审定正文并发布（C 类，需外部资质）。

## 5. findings 明细

见 `GAP5-b2-findings.csv`。

## 6. 覆盖账本摘要

见 `GAP5-b2-ledger.csv`。45 文件全部完整读至磁盘末行，无异常项。

## 7. 旧结论复核

本批为残差补读，无旧结论直接对应。

## 8. 死代码与半成品清单

- `docker-v2/nginx/ssl/privkey.pem`：staging 自签私钥，不应入库（见 P1-001）。
- `scripts/v2/fixtures/sql-shape/*.java`（NoSelfRef/BadSelfRef/QualifiedSelfRef/BadKeyClassify/GoodKeyClassify）：门禁夹具，非死代码，由 sql-shape 门禁脚本消费。

## 9. 本次审不出结论的问题

- privkey.pem 是否被复用到生产 TLS：需检查 k8s-v2 生产清单的 secret 引用（C 类）。
- V164 取价在超重时的前端提示文案：需真机验证。

## 10. 自检

- 抽 3 条回读：① privkey.pem:1 = `-----BEGIN PRIVATE KEY-----` ✓；② AccountBanExpiryWorker.java:51-54 catch 块 ✓；③ design-tokens.scss:623 = `color: #ef4444;` ✓。
- ledger 覆盖清单 45 文件，PowerShell 比对无遗漏。
- 无"读目录当读文件"。
