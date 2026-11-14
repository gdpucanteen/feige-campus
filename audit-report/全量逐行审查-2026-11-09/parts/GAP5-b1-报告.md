# GAP5-b1 跨线计价与合规主干 逐行审查报告（L1）
> 审查范围：二手↔跑腿跨线计价 + page-skin 链路 + 支付/账单/实名认证/板块页 + 共享页头 + 契约/构建残差，43 文件 / 13,267 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 35 文件 + 用户点名 8 文件 = 43 文件，完整读 43，未读 0，缺口 0
- 发现：P0 0 / P1 0 / P2 4 / P3 5；A 8 / B 1 / C 0
- 一句话判断：跨线计价领域模型本身（Money 全程、重量档、不兜底）写得干净，但**只按重量不按距离/商品价值计价是产品空白**，需 PM 拍板；page-skin 链路整体可用但有文档与可观测性小缺口；支付/认证/板块页前端无阻断问题。

## 2. 最致命的 3 条（带 file:line）
1. **[GAP5-P2-004]** `SecondhandErrandPricing.java:29-141` — 跨线跑腿计价**只按重量档位**取价，不考虑取送距离、不考虑商品保价。轻但贵重的物品（如耳机）与重物同价；远距离代取与近距离同价。这不是 bug 而是 V164 明确的产品决策，但需 PM 确认是否接受。
2. **[GAP5-P2-003]** `JooqSecondhandErrandPricingRepository.java:120-137` — upsert 采用"先 update，0 行再 insert"模式，两个并发管理员同时保存会都走 insert 分支撞唯一键。管理端低频操作但会 500。
3. **[GAP5-P2-002]** `PageSkinService.java:123-125` — 读库失败时 catch RuntimeException 后静默回落空配置，无 log.warn 无 metric。DB 故障时皮肤静默丢失，运维无感知。

## 3. 逻辑正确性判读

### 跨线计价专项（用户点名）
- **是否同时考虑商品价值/重量/距离**：只考虑重量（`resolveFee(int weightGrams)` → 按 `maxWeightGrams` 档位匹配）。商品价值和距离均不参与本价目表。距离计价在跑腿主单（errand-publish）里，不在二手跨线价目表里。
- **会员折扣是否作用于跨线订单**：`SecondhandErrandPricing` 及 `FeeBearer`（SELLER/BUYER）里**没有任何会员折扣逻辑**。跑腿零会员权益这一已知事实在本模型中成立——跨线跑腿费就是价目表上的整笔价，骑手所得 = fee × (1 − commissionBps)（注释指明 `CommercePolicy#riderEarning` 是唯一口径）。
- **金额是否走 Money**：是。`WeightPriceTier.fee` 是 `Money`，`resolveFee` 返回 `Optional<Money>`，仓储 `fee_minor` 列映射为 `Long` 再 `Money.ofCnyMinor()`。唯一的 double 在 `feePerKiloMinor()`（line 118），仅用于后台"每公斤单价"展示提示，不参与入账。
- **三向舍入是否打架**：本价目表按档位取整（fee 本身就是整数分），不做 per-calculation 舍入。骑手所得的 floor/CEILING 在 `CommercePolicy` 里（本批未覆盖），跨线场景不引入额外舍入冲突。
- **超重处理**：超过最重档返回 `Optional.empty()`，由调用方提示"人工报价"，**不塞最贵档兜底**——这是正确的产品安全选择。
- **重量为 0（卖家没填）**：`resolveFee` 返回 empty，但 `SecondhandErrandPricingService.resolveFee`（测试 line 112-119）会按 3kg 档预估并打 `defaultedWeight=true` 旗标让 UI 提示。合理。

### 状态机/事务/并发
- `SecondhandErrandPricingRepository.upsert`：整份覆盖（delete all tiers then insert），依赖调用方事务边界。update-then-insert 并发不安全（P2-003）。
- `PageSkinStore.casUpdate`：version 谓词乐观锁正确（`WHERE id=1 AND version=expectedVersion`），0 行回查区分"未初始化"与"并发冲突"。这是正确的 CAS 实现。
- `PageSkinService.update`：先校验 reason 再 casUpdate，成功后即时刷缓存。多实例部署时其他实例最长 10s 后看到新皮肤（TTL 非 60s）。

### 租户越权
- 跨线计价仓储 `find(long tenantId)` / `upsert(long tenantId, ...)` 都按 tenantId 过滤，且 tenantId<=0 直接拒绝。page-skin 是 GLOBAL 单行（SINGLETON_ID=1），无租户概念，合理。
- 前端支付/认证/板块页都调服务端 API，tenant scope 由服务端身份上下文提供，前端不传租户 ID。

### 失败态与降级
- `PageSkinService.current()`：DB 异常回落空配置，页面走 design-tokens 缺省——方向正确（不拖垮页面），但缺日志/告警（P2-002）。
- `verification/index.vue`：404（从未提交）当作合法业务状态而非错误，其他网络失败如实报错——正确。
- `payments-detail/index.vue`：退款按钮仅对 `bizType=WALLET_TOP_UP` 且 `status=SUCCEEDED/PARTIAL_REFUNDED` 显示，二手/跑腿资金在担保户不给出必败按钮——正确。

### 契约一致性
- openapi.yaml 末尾（19936-20310）的 error catalog 与 admin schema 是 YAML 声明，逐字段对齐。金额字段统一 `amountMinor`（int64）+ `currency`（3 字母）。

### 测试质量
- `SecondhandErrandPricingServiceTest`：8 个测试覆盖默认回落、renumber、重复重量拒绝、各档取价、缺重预估、超重 empty、关闭拒绝。断言真实。但 `InMemoryPricingRepository.find()` 忽略 tenantId（P3-005）。
- `PageSkinServiceTest`：8 个测试覆盖空目录、校验拒绝、reason 必填、缓存失效、CAS 冲突、存储失败回落。FakeStore 正确实现版本检查。

## 4. 功能完备性缺口
1. **跨线跑腿不按距离/商品价值计价**（GAP5-P2-004）：需 PM 拍板。工作量：若加距离因子需改 `WeightPriceTier` 或新增距离档表，约 2-3 人日。上线前必须确认当前重量-only 是否可接受。
2. **page-skin 缓存 TTL 文档不符**（P2-001）：10 分钟改 1 行注释即可。
3. **page-skin 读失败无告警**（P2-002）：加一行 log + counter，0.5 人日。

## 5. findings 明细
见 `GAP5-b1-findings.csv`（9 条）。关键条目：
- P2-001: PageSkinService javadoc 60s vs 代码 10s
- P2-002: PageSkinService catch 静默无日志
- P2-003: JooqSecondhandErrandPricingRepository update-then-insert 并发
- P2-004: 跨线计价只按重量（B 类，需 PM）
- P3-001 ~ P3-005: double 展示、死常量、Long/Integer 类型不匹配、字符串匹配冲突、测试忽略 tenantId

## 6. 覆盖账本摘要
- 43 文件全部完整读，read_to_line = 磁盘真实末行（`[IO.File]::ReadAllLines` 实测）。
- 16 个 coverage/ 生成产物（HTML/CSS/JS/lcov.info）为 lcov 自动生成，非业务源码，标记"无问题（生成产物）"。
- ledger 见 `GAP5-b1-ledger.csv`。

## 7. 旧结论复核
本批为残差补读，无旧结论需复核。

## 8. 死代码与半成品清单
- `PageSkinService.MAX_TOKEN_VALUE_LENGTH = 64`（line 34）声明后从未引用，建议删除或启用。
- 其余文件无"写了但无调用路径"的半成品。

## 9. 本次审不出结论的问题
- 骑手所得 floor 舍入（`CommercePolicy#riderEarning`）不在本批文件中，三向舍入是否在跨线场景打架需在 L2 跨文件追踪中验证。
- 真支付回调、真推送、真对象存储未在本批覆盖。

## 10. 自检
- 抽 3 条 finding 回读：
  1. GAP5-P2-001 → PageSkinService.java line 20 javadoc "60s" vs line 32 `CACHE_TTL_MILLIS = 10_000L` ✅
  2. GAP5-P3-003 → JooqPageSkinRepository.java line 83 `fetchOne(0, Integer.class)` vs line 33 `Field<Long> VERSION` ✅
  3. GAP5-P2-004 → SecondhandErrandPricing.java line 139 `resolveFee(int weightGrams)` 无距离/价值参数 ✅
- ledger 文件数 43 = 清单 35 + 点名 8 ✅
- 无"读目录当读文件"。
