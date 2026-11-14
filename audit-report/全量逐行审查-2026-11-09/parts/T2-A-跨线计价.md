# T2-A 跨线计价 增量复审

- 时点：T2 = 2026-11-09 约 16:30
- 复审对象：`W2-CROSS-P2-001`（P2/A，二手→跑腿双轨计价）
- 范围：仅 T→T2 差异表所列 5 文件 + 3 个必查现文件，未重读全仓。

## 四个问题的答案

### Q1 报价链是否已接进商品发布页？
**未接。** 在 `apps/mini-program` 全仓 grep `getSecondhandErrandFee`，命中仅 5 处：

- `apps/mini-program/src/v2/services/api/trade.ts:601` — 函数定义（新）
- `apps/mini-program/src/v2/services/api/trade.spec.ts:69` — import
- `apps/mini-program/src/v2/services/api/trade.spec.ts:446 / 448 / 453` — 单测调用

**没有任何 `.vue` 页面调用方。** 顺带核查：

- `pages-trade/listing-publish/index.vue`（二手商品发布页）：grep `weight|Weight|secondhand-fee|fee|errand` 28 处命中，全部是原价 / tradeMode(F2F/EXPRESS/EXPRESS_PAID) 相关，**没有重量输入框、没有 secondhand-fee 调用**（:281-289 仍是三种交易方式单选）。
- `pages-trade/errand-publish/index.vue:118` 仍是 `<input v-model="feeYuanText" type="digit">` 自由输入框，:360 把 `feeYuanText` 透传进提交体，:436 `feeMinor = computed(() => parseYuanToMinor(feeYuanText.value))`。

### Q2 结算是否仍走 `command.fee()` 自填？
**是。** `ErrandLifecycleService.placeOrder`（:78-116）费用闸门仍只做三件事（:88-93）：

```java
Invariant.check(command.fee() != null && command.fee().isPositive(), ..., "跑腿费必须为正");
Invariant.check(command.fee().minor() >= minFeeMinor, ..., "跑腿费低于起送价 ...");
Invariant.check(command.fee().minor() <= maxFeeMinor, ..., "跑腿费超过上限 ...");
```

SECONDHAND_ORDER 来源分支在 `resolveSource`（:125-146），只做：来源类型配对（:129-132）、来源二手单存在（:133-134）、状态必须 PAID（:137-138）、调用方必须是买卖双方（:139-141）。**整段没有 `resolveFee` / 重量 / 档位取价调用。**

`placeOrderInTx`（:149-202）把 `command.fee()` 直接放进幂等指纹（:155）和 `ErrandOrder.open(...)`（:192）。全 server-v2 grep `resolveFee`，生产代码调用点仅 `V2SecondhandErrandFeeController.java:75`（报价端点本身），`ErrandLifecycleService` 未注入 `SecondhandErrandPricingService`，无档位校验。

### Q3 ErrandLifecycleService.java:142-143 注释是否已修正？
**未修正，且被扩写加固。** 行号仍在 142-143（未漂移）。当前原文：

```java
142:        // V164：不再有"买家入口开不开 / 自付封顶多少"这两道开关——谁付在发布商品时按商品选定，
143:        // 金额由后台重量档位价目表统一取价，买家侧没有独立入口也没有自付上限这一说。
```

T 时点的"金额由后台重量档位价目表统一取价"这句话**原封不动保留在 :143**，前面加了 V164 前缀和"买家侧没有独立入口"半句，但与实现相反的核心断言没有改。`placeOrder` 仍按 `command.fee()` 建单，并未按重量档统一取价。

### Q4 trade.ts +14 / trade.spec.ts +13 各是什么？
**trade.ts +14** 由三段组成：

- `:26` `export type SecondhandErrandFeeEstimate = Schemas['SecondhandErrandFeeEstimate']`（新类型别名，1 行）
- `:158` `secondhandErrandFee: '/api/v2/errand/secondhand-fee',`（TRADE_PATHS 新路径常量，1 行）
- `:596-606` JSDoc + 函数 `getSecondhandErrandFee(weightGrams?, options?)`（11 行；函数体仅 `apiClient.get`，`skipCache:true`）

**trade.spec.ts +13**（:446-456）一个 `it('getSecondhandErrandFee：智能估算运费带重量，缺省不带参数')`：
- mock 返回 `{ priceable:true, feeMinor:500 }`
- 调 `getSecondhandErrandFee(2500)` 断言 URL 含 `secondhandErrandFee` 且含 `weightGrams=2500`
- 再调 `getSecondhandErrandFee()` 断言裸 URL 不带 query string

纯契约层测试，不测业务行为。

## T2 新增 controller 与测试的事实
- `V2SecondhandErrandFeeController.java`（+86，:1-86）：`GET /api/v2/errand/secondhand-fee?weightGrams=`，`MAX_WEIGHT_GRAMS=1_000_000`（:32），未开启 / 超重都返回 200 + `priceable=false`（:71-84），注入 `SecondhandErrandPricingService` 调 `resolveFee`（:75）。这是 T 时点就已存在的报价端点的正式 controller 落地（T 时背景里说"报价链 GET ..."，现在 controller 本身是新提交的）。
- `V2SecondhandErrandFeeControllerTest.java`（+149）：MockMvc 覆盖 enabled/disabled/priceable/overHeaviest/defaultedWeight 投影。
- `SecondhandErrandPricingServiceTest.java`（+14）：新增 :117-161 五个用例——`resolveFeeHitsEachDefaultTier`、`resolveFeeWithoutWeightUsesEstimateAndFlagsIt`、`resolveFeeReturnsEmptyWhenOverweight`、`resolveFeeRefusesWhenDisabled`、`resolveFeeOrThrowRejectsWeightBeyondConfiguredRange`。

## 结论

**`W2-CROSS-P2-001` 仍存在。**

T2 只补齐了报价链的 HTTP 出口（新 controller + 前端 api wrapper + 两层单测），但：
1. 前端 wrapper 仍无任何页面调用（Q1）；
2. 结算链 `placeOrder` 仍信任客户端自填 `command.fee()`，SECONDHAND_ORDER 分支未调 `resolveFee`（Q2）；
3. 误导性注释不仅未删，还被扩写加固，"金额由后台重量档位价目表统一取价"原句保留在 `ErrandLifecycleService.java:143`（Q3）；
4. 新增 controller 的 Javadoc（`V2SecondhandErrandFeeController.java:25`）反而**新引入了一句同源错误承诺**："真正下单时由 `resolveFeeOrThrow` 硬拒"——但 placeOrder 路径根本没调 `resolveFeeOrThrow`，这句是写给后来者看的假话。

行号漂移：T 时 `ErrandLifecycleService.java:88-93` 现在仍是 :88-93；`:142-143` 现在仍是 :142-143。`errand-publish/index.vue:118-121` 现在仍是 :118-121。

## 新 finding
新增 1 条（见 `T2-A-findings.csv`）：`W2-CROSS-P2-002`，新文件 `V2SecondhandErrandFeeController.java:25` Javadoc 声称"下单时由 resolveFeeOrThrow 硬拒"，与 placeOrder 现实相反，属 T2 新引入的误导性注释。
