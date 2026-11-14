# 跑腿费收取规则（v2 简化版，2026-11-09 定稿口径）

> 本文件**取代** v1 的"三种出资模式 / 十二个旋钮 / 分摊比例"写法。`INITIATOR_PAYS` / `COUNTERPARTY_PAYS` / `SPLIT`、买家自付上限、买家入口开关、按比例分摊**全部作废**。
> `ERRAND-V4-FEE-SHARING-PAY-REVIEW.md`（P1/P2 支付与退款评审稿）**已删除**，其"一单收两笔钱"的前提不成立。

## 1. 规则（四句）

1. **谁付**：**发布商品时**卖家自己选"运费卖家承担 / 买家承担"，默认卖家承担。这是**按商品**的字段，不是全校统一开关。
2. **多少钱**：后台按**重量档位**预设价目表（≤1kg、1–3kg、3–5kg，超 5kg 不给价走人工）；发单按商品重量取价，卖家点一下就用，不现算、不议价。
3. **钱从哪出**：**看这张二手单结算了没有**——没结算，从卖家这单的结算款里直接扣；已经结算完，卖家自己付这一笔（拉起支付）。
4. **佣金**：含在预设价里，沿用既有 `platformCommissionBps`（默认 300bps）；骑手所得 = 价 × (1 − bps) 向下取整，零头留平台。不新增"佣金旋钮"。

## 2. 价目表（后台「跑腿设置 → 计费规则」里填）

| 档位 | 重量区间 | 跑腿费（元） | 说明 |
|---|---|---|---|
| 1 | ≤ 1 kg | 3.00 | 一本书、一件衣服 |
| 2 | 1–3 kg | 5.00 | 默认档（商品没填重量时用这档，并在下单页提示"按默认重量计费"） |
| 3 | 3–5 kg | 8.00 | 小家电 |
| 4 | > 5 kg | — | **不给价**：提示"超重请联系客服"，不允许自助呼叫 |

- 校验：价格 0.01–500 元；档位连续、不重叠；至少一档。改价只影响新单，在途单按下单快照。
- 每个价里已含平台抽成，**不单列"跑腿佣金"**。

## 3. 主流程（卖家承担，最常见的路径）

```
① 发布商品：卖家选「运费：卖家承担」，填重量 2kg        → 商品详情对买家显示"包跑腿配送"
② 买家下单付款（商品价 100 元）                          → 二手订单 PAID
③ 卖家点「发货」→ 选「跑腿送达」                        → 弹窗：预估跑腿费 ¥5.00（档位 2）
                                                          + 一句"这笔从本单结算款扣，现在不扣钱"
                                                          + 按钮「同意并呼叫骑手」
④ 点同意                                                → 建跑腿单，fee=5.00（= 冻结运费，不等即拒）、
                                                          payment_state=PAID（V171 合票代收，钱已在担保户），
                                                          source=该二手单（三列联动 + covered_by_source_order=1）
⑤ 骑手抢单 → 取货 → 送达 → 完成（骑手能看到这单的前提就是 ④ 落了 PAID）
⑥ 二手订单确认收货 → 结算：payout = 冻结卖家净额 × (担保余额 / 买家实付)
                                        佣金腿 = platformFeeOn(held)（不含跑腿费，V170 修正）
                                        跑腿费那 5.00 留在担保护当负债，转给骑手时再从担保持有出账
```

**为什么第 ③ 步不扣钱**：卖家还没拿到货款，先扣等于让他垫资。用 `AUTHORIZED`（"担保预授权成功、资金尚未实际捕获"）表达"这笔钱已由本单结算款担保"，既不假装到账，也不用平台垫付。

**接单门槛必须放宽**：现在骑手接单硬要求 `paymentState == PAID`（`ErrandOrder.java:615`）；卖家承担的单在结算前永远是 `AUTHORIZED`，不放宽就**永远没人能接**。改成"已担保或已捕获"（`PAID` 或 `AUTHORIZED`）。

**取消不扣钱**：没捕获就没有钱要退——这是这版最大的简化。

## 4. 第二次呼叫（**owner 2026-11-09 拍板：不做**）

> **整节作废**："交易完成后再二次叫跑腿这个功能要不就不做了"。商品只保证一次送达；
> 卖家补发、少货再送走线下沟通，系统不提供第二趟建单入口。下面保留的是历史方案，仅供追溯，**不实现**。
（交易完成之后）

```
交易完成、货款已结算给卖家
  → 卖家发现少发了货，需要再送一趟
  → 点「再叫一次跑腿」→ 弹窗：预估 ¥5.00 + "本单已结算，这笔由你自己支付"
  → 卖家确认 → 拉起支付（payer = 卖家）→ 支付成功 → 建跑腿单（payment_state=PAID）
```

**判定规则（服务端裁决，客户端不能选）**：

| 来源单状态 | 资金方式 | 页面文案 |
|---|---|---|
| 未完成 / 未结算 | 结算款扣（`AUTHORIZED`） | "从本单结算款扣除，现在不扣钱" |
| 已完成 / 已结算 | 卖家即时支付（`PAID`） | "本单已结算，这笔由你支付" |

**多趟**：一单可以挂多张跑腿单，各自独立计价与结算；跑腿单详情里显示"第 N 趟"并可点回二手单。已有的同源去重闸只在"货还没到买家手里"时占位，第一次完成后即可再叫——这正好对上 owner 第 4 组口径（货到手就算完成）。

## 5. 买家承担（另一模式）

- 发布时选「运费：买家承担」→ 商品详情显示"需另付跑腿配送费"。
- 买家下单时**合并支付**（商品价 + 档位跑腿费，一笔拉起），避免"卖家叫了骑手、买家却不肯付"这种僵局。
  **已拍板（2026-11-09）：就是合并支付，不拆成"发货前单独付一次"。**
- 未发货取消 → 整笔（商品 + 运费）按现有退款路径退回买家。
- 计费规则与卖家承担**完全一致**，只是钱从谁账上出不同。**没有分摊比例。**


## 5.1 合票：买家承担时怎么收钱（owner 2026-11-09 口述定稿）

- 下单页展示三行：**商品 ¥50.00 / 预估跑腿费 ¥5.00 / 合计 ¥55.00**；跑腿费用的是发布时卖家填的商品重量 + 后台档位，
  所以它是"有依据的预估价"，不是让买家自己填的数。
- 买家**一次付款付掉合计**（不是"先付商品、等叫跑腿再付一次"）。这笔钱进担保户，跑腿费那一段同样在担保内。
- 卖家准备好货 → 点"叫跑腿送达" → 弹窗写明"预估 ¥5.00（2kg 落在 1–3kg 档）、费用已含在买家付款里、是否同意发货" →
  同意才建跑腿单。**建单不再向买家要钱**，也不向卖家扣钱（首趟已含在合票里）。
- 卖家承担（包邮）时买家只付商品款；首趟跑腿费在结算时从卖家结算款里直接扣（与合票同一套账，口径见 §3）。
- 结算快照要能拆出"商品款 / 跑腿费"两段：退款只退商品款对应部分，跑腿费已实际发生则不退（退货返程另按 §10 A 口径）。

**已落地（V170，2026-11-09 实跑）**：`secondhand_fee_snapshot.errand_fee_minor` 单独记列；
`SecondhandFeeBreakdown.withErrandFee()` 把跑腿费并进买家实付；`PlaceSecondhandOrder.errandFee()` 让下单命令带上它；
费用明细视图下发 `errandFeeMinor`；买家订单页显示「跑腿费（与商品款一起付）」。实测 100 元商品 + 5 元服务费 + 3 元跑腿费
= 一次付 108 元，卖家净额仍 90 元、平台收入仍 15 元（跑腿费既不进卖家净额也不进平台佣金收入）。

**已修（2026-11-09 第六批）**：担保放款点不再用 `heldBalance − payout` 当佣金腿，改用 `SecondhandFeeSnapshot#platformFeeOn(held)`
（= 冻结的平台收入 × 未退比例），并新增 `errandFeeOn(held)`。恒等式：`卖家净额(held) + 平台佣金(held) + 代收跑腿费(held) = 担保余额`。
跑腿费那一段**留在担保户当负债**，等骑手结算时才转出——此前它会被一起记进平台佣金收入（日报表虚高）。

**已闭环（V171，2026-11-09 实跑）**：跨单代收到账。做法不是再发起第二笔收款，而是把"这笔运费已经随商品款收进担保户"
登记成跑腿单自己的资金事实：

- 新列 `errand_order.covered_by_source_order`（`TINYINT(1)`，1 = 代收）；
- 下单时读来源单冻结的 `errand_fee_minor`：=0（卖家包邮）→ 不代收，本单照旧自己收款、停 `UNPAID`；
  >0 且来源单已 `capture` → 登记 `PAID`，`payer/holding` 直接取**来源单**的买家账户与担保持有账户（钱确实在那）；
  本次呼叫金额与冻结金额不等 → 拒绝（`PAYMENT_CALLBACK_AMOUNT_MISMATCH` 同族），冻结那张票才是实收事实；
- 于是骑手终于能抢到这一单（`accept()` 要求 `PAID`），发货侧「跑腿送达」的 409 闸门也不再误伤合票场景；
- **退款归属**：代收单**不派生**自己的退款（`abortsIntoRefund()` 为假、中止时付款态保持 `PAID`），
  `refundCommand` / 退款审核 / 售后裁决一律拒绝并回「这笔跑腿费随商品款一起收的，退款请走商品订单退款」。
  理由很直白：同一张票、同一个担保持有账户，两边各退一次就是同一个 5 元退给买家两次，还会动到担保池里别的订单的钱；
- 取消代收单是 `CANCELLED + PAID + covered`：不变量原先要求"已付款的中止单必须进退款流程"，
  这里单独放行并注释说明它**不是悬空**——钱在来源单那张票上，由商品单的退款/结算管着。

**另一方（卖家承担/包邮）**：买家实付不含跑腿费（`errandFeeFor()` 直接给 0），首趟在结算时从卖家结算款扣——**尚未实现**（§3 步骤⑥）。

## 6. UI 清单（四处，都要真做）

| # | 界面 | 内容 | 关键点 |
|---|---|---|---|
| U1 | 发布商品（小程序 `publish` 页） | 新增「运费承担」单选（卖家承担 / 买家承担，默认卖家）+「商品重量 kg」（可空，空=按默认档）；实时预览"买家将看到：包跑腿配送 / 需另付 ¥5.00" | 承担方与重量都进发布请求，并**快照进订单** |
| U2 | 我的卖出·订单详情（买家已付款后） | 「发货」按钮 → 选「跑腿送达」→ **确认弹窗**：预估费用、档位依据（2kg 落在 1–3kg）、承担说明、取消/同意 | 档位已落地（`deliveryMode=ERRAND`）；**弹窗本身未做**。服务端闸门：本单没有"已收款"的跑腿单时 409，不许空手标已发 |
| U3 | 跑腿单与二手单的联动展示 | 二手订单详情列出「本单跑腿记录」：第几趟 / 费用 / 状态 / 骑手；跑腿单详情显示来源商品与二手单号，可互相跳转 | 复用已落地的 `source` 三列，不新建关联表 |
| ~~U4~~ | ~~交易完成后的再呼叫~~ | **owner 2026-11-09 拍板不做**：整行作废，订单详情不提供「再叫一次跑腿」入口 | — |

**文案红线**（写进 i18n，不许含糊）：费用必须写"这一趟多少钱、从哪出"，不允许出现"运费按比例分摊""你一半我一半"这类说法。

## 7. 后台要填的（就 3 项）

| 项 | 位置 | 默认 | 填错会怎样 |
|---|---|---|---|
| 重量档位价目表 | 跑腿设置 → **「二手闲置跑腿计价」卡片**（V164 已落地） | 见 §2 | **填反自动按重量升序重排**（不报 400）；只有"两档上限相同"才 400；空表 / 单档 >¥200 / 超 8 档 → 400；超过最重档不给价（提示人工报价，系统不兜最贵档） |
| 平台抽成 `platformCommissionBps` | 已有（跑腿履约配置） | 300bps | >1000bps 被拒；只影响新单 |
| 承担方默认值 | 同一张卡片（「默认承担方」单选） | 卖家承担 | 只影响新发布商品的默认选项，卖家仍可逐件改 |

**已落地事实（V164，2026-11-09）**：

- 表：`errand_secondhand_pricing_settings`（一租户一行：`enabled` / `default_fee_bearer` / `revision`）+ `errand_secondhand_weight_tier`（一租户多行：`tier_no` / `max_weight_grams` / `fee_minor`），迁移 `V164__errand_secondhand_weight_pricing.sql` / `U164__…`。
- 端点：`GET|POST /api/v2/admin/errand/secondhand-pricing`（整份覆盖、`revision` +1、写 `CONFIG_PUBLISH` 审计）。
- 取价唯一口径：`SecondhandErrandPricingService#resolveFee(tenantId, weightGrams)`；没填重量按第 2 档（3kg）估价并带"按默认重量计费"标记；要"一定拿到价"的调用点用 `resolveFeeOrThrow`——超重直接 400 并提示"请联系客服人工报价"。
- **没有"超重转人工"开关**（owner 2026-11-09 定：计费规则他自己在后台配，系统只负责按配置取价）。运营想让更重的物品也能叫，就把最重档往上配；不想服务就停在现有最重档。
- 后台表单：档位一行一档（重量按**克**填、金额按**元**填），保存前本地只做"至少一档""重量递增"两句人话提示，取值域交给服务端。
- 序号与顺序：`tierNo` 是可选字段（不填按位置补 1..N），服务端保存时统一压成 1..N，删了中间一档也不会留空洞；
  **档位填反了系统自动按重量升序排好、不报 400**（owner 2026-11-09 拍板：他自己填，别让他为顺序再改一遍）；
  只有"两档重量上限相同"才 400——那不是顺序问题，是同一段重量被定了两个价。
- 证据（2026-11-09 实跑）：`SecondhandErrandPricingTest` 8 例 + `SecondhandErrandPricingServiceTest` 9 例 +
  `V2AdminErrandControllerTest` 49 例（含 V164 的 4 例读写/校验）+ `V2SecondhandErrandFeeControllerTest` 6 例全绿；
  `feige-commerce` 合计 50 绿（含来源联动 18、状态机 16）。

## 7.1 二手闲置「智能估算运费」（V164 配套，已交付后端）

- 端点：`GET /api/v2/errand/secondhand-fee?weightGrams=`（契约 `SecondhandErrandFeeEstimate`）。
- 卖家在发布页填重量 → 页面显示「智能估算运费 ¥X」；他只选**包邮（我承担）/ 买家承担**，价格不手填。
- 超重、未开启都返回 **200 + `priceable=false`**（页面正常显示"超出可服务重量、请联系客服人工报价"），
  不靠 400 让页面 catch；真正下单时由 `resolveFeeOrThrow` 硬拒。
- 没填重量（0）= 按默认 3kg 档估，`defaultedWeight=true`，页面必须提示"按 3kg 估的"。
- 响应同时下发 `defaultFeeBearer`（发布页默认选中）与 `heaviestGrams`（"最重支持 X kg"文案）。
- **已接入（2026-11-09 第三批）**：发布页重量输入 → 250ms 防抖调本端点 → 显示「智能估算运费 ¥X（2.5kg）」；
  超重/未开启时同一块位置显示"超出本校可服务重量（最重 5kg），请联系客服人工报价"/"本校暂未开启二手跑腿"。
- `feeBearer` 已随发布写进侧表 `secondhand_listing_errand_bearer`（**V168**，原 V166 撞了并行会话已整对改名），
  非法值 400 不静默兜底；`weightGrams` **仍不落库**（理由见 §9 第 2 条）。

## 8. 已作废 / 要清理

| 旧东西 | 处理 |
|---|---|
| 三模式枚举、`buyerShareBps`、`FeeShareCalculator` 分摊语义与 7 例测试 | 删除 |
| `/api/v2/admin/errand/fee-sharing-preview`（分摊试算） | **删除（本轮已完成）** |
| `/api/v2/errand/fee-sharing`（买家入口开关下发） | **删除（本轮已完成：路由 + `ErrandFeeSharingStatus` schema + 小程序类型/函数）** |
| 后台"费用共担开关"卡片（入口开关 + 自付上限） | **已替换（V164 价目表卡片）**；旧的 `getErrandFeeSharingConfig` / `saveErrandFeeSharingConfig` / `previewErrandFeeShare` 与旧卡片用例同轮移除 |
| 小程序买家侧「叫跑腿送」与 3 例测试 | **删除（本轮已完成）**；卖家侧入口保留 |
| V171 `errand_order.covered_by_source_order` | **已落地（2026-11-09）**：合票代收事实列；U171 回滚（须在没有进行中的合票跑腿单时执行） |
| V159 两列 `buyer_entry_enabled` / `buyer_fee_cap_minor` | **已就地收回建表（本轮完成）**：`V159__…sql` 只剩注释说明"已收回建表"（保留版本号避免 V160..V165 重排），`rollback/U159__…sql` 保持 `DROP TABLE IF EXISTS`（空库无副作用）；**V171** 已用于合票代收、**V172** 已用于卖家包邮垫付列；下一条可用号 **V173**（V169 已用于商品重量列；V166/V167 被并行会话占用，本任务的风险承担方侧表落在 V168） |

## 9. 需要新做的（按依赖顺序）

1. ~~价目表：新表 + 后台表单 + 取价逻辑~~ → **已完成（V164）**；合票金额已进下单快照（`errand_fee_minor`，**V170**）；
   跑腿单自身的 `weight_tier`/`fee_minor` 快照在"卖家点叫跑腿"那一步写入，**仍待接**（随发货侧跑腿档一起做）。
2. 发布侧 ~~`feeBearer`~~ → **已完成（V168 侧表 + 契约字段 + 发布页两选一）**；~~发布页接估算端点~~ → **已完成**；
   ~~`weightGrams`~~ → **已完成（V169 `secondhand_listing.weight_grams`，发布/编辑/详情三处闭环）**。
   重量口径已拍板并落地：**重量是商品事实**（V169），发布页填了就存、买家详情读得到、估算端点按它取价；
   0 = 卖家没填（历史行同值），此时买家侧不展示"预估运费"，如实说"这件商品没标重量"。
3. 资金：`AUTHORIZED` 路径、接单门槛放宽、结算扣款与骑手/平台分账（扣款点唯一：`SecondhandFeeSnapshot#sellerNetOn(held)` 之后减项）。
4. ~~二次呼叫：按来源单是否已结算决定"扣款还是现付"~~ → **owner 拍板不做**（整项作废，见 §4 头注）。
5. UI 三处（U1 已落地、U2 发货弹窗待做、U3 联动已复用 V155 读模型；U4 作废）+ i18n 四语（`feeErrandFee` 已落地）
   + 两端用例（后台卡片已随 V164 落地）。

## 10. 退货 / 取消：**不做退货物流，但未收货前可以反悔**（owner 2026-11-10 拍板）

原"退货返程跑腿"方案（买家退货上门取件、运费从退款额里扣）**整节作废并删除**。产品定性：

> 这个平台是**二手撮合**，不是电商。一买一卖，跳蚤市场——**收到货之后就不退不换**，
> 想再出手只能自己重新挂出来卖。平台不提供退货物流，也不设返程跑腿。

但"没收到货"这一段买家仍然可以反悔、可以取消：

| 时点 | 买家能否退出 | 钱怎么走 |
| --- | --- | --- |
| 卖家**还没叫跑腿**（货没出去） | **能**：申请退款，卖家同意即取消；卖家拒绝仍可继续履约 | 全额原路退回（走既有退款链路） |
| 卖家**已叫跑腿、骑手已接单但还没取货** | **能**（同上）；此刻取消＝跑腿单作废，**骑手拿不到钱**（白跑不补，只有话术兜底） | 全额原路退回 |
| 骑手**已取货**（货在骑手手上） | **不能**：二手订单锁住，必须先等那趟跑腿单结案（被取消/完成），二手订单才能取消 | — |
| 买家**已确认收货** | **不能退**：只能走仲裁（货不对板/损坏的申诉通道） | 仲裁裁决决定 |

**代码现状（2026-11-11 已全部落地）**：上表四行现在都是真代码：

- 退款闸门从"未发货"改成"**未发货或货还没被骑手取走**"：
  `SecondhandOrder#requestRefund/#approveRefund` 的 5 参重载收 `goodsNotYetHandedOver`，
  `SecondhandOrderService` 用 `SecondhandErrandPickupPort`（适配器读该来源单**最近一张**跑腿单，
  判据 `ErrandOrderState#pickedUpOrLater()`）算出这个 flag。**快递发货永远为 false**，
  所以快递口径仍是"已发货只能仲裁"，一个口子只为跑腿开。
- 跑腿单作废联动：`ErrandSettlementService#invalidateSource` 的 `neverStarted` 纳入 `ACCEPTED`——
  已接单但还没取货，关单成 `SOURCE_INVALIDATED` 并沿同一咽喉退款，**骑手这一趟不结算一分钱**；
  已取货（`PICKED_UP` 及之后）仍不关单、只广播提醒。领域层 `ErrandOrder` 的来源失效闸同步从
  `!accepted()` 改成 `!pickedUpOrLater()`。
- 用例：`ErrandSourceLinkTest#refundedTradeClosesAcceptedButUnpickedErrand`、
  `#refundedTradeLeavesPickedUpErrandAlone`、`SecondhandRefundNegotiationTest#refundAllowedWhileErrandNotYetPickedUp`、
  `#refundDeniedOnceRiderPickedUp`（26/26、7/7 绿）。

## 11. 卖家承担（包邮）首趟：平台先垫、结算扣回（**owner 2026-11-10 已确认，已落地 V172**）

owner 2026-11-09 已拍"首次发货从卖家结算款直接扣"，但**从哪一层扣**有三种做法，
差别在于"谁先垫这笔钱给骑手"，也决定了对账能不能平。下面把三条路摆出来，推荐第 2 条。

### 11.1 先看清现状（V170/V171 之后的钱账）

- 买家承担的路径已经闭合：买家实付 = 货款 + 买家服务费 + 跑腿费 → 整笔进二手担保户；
  结算时 `platformFeeOn(held)` 只把"买家服务费 + 卖家佣金"转平台收入，**跑腿费留在担保护当负债**，
  骑手结算时再从担保持有转出（`SettlementLegPlanner` 里 `RIDER_EARNING` 的 contra 就是 `platform.requireEscrow()`）。
- 卖家承担的路径**目前完全空着**：`errandFeeFor()` 对卖家承担直接回 0，买家实付里没有跑腿费，
  担保户里也就没有这 5 元。若此时允许卖家叫跑腿，骑手那 5 元只能凭空从担保池里出——**这笔钱没有来源**。

### 11.2 三条扣法

| 方案 | 做法 | 结果 |
|---|---|---|
| A 卖家先付 | 卖家叫跑腿时自己走渠道付 5 元，跑腿单独立收款 | 与 owner 口径相反（"从结算款扣"变成了"先掏钱"），且卖家会为"我包邮"再掏一次现金 |
| **B 平台先垫、结算扣（推荐）** | 卖家承担时跑腿单以"平台垫付"登记为已付（钱从校级担保池出给骑手），二手 `release` 时 `payout = sellerNetOn(held) − 该来源单已发生的跑腿费`，`platformFee` 仍用 `platformFeeOn(held)` | 卖家净额少 5 元，担保池里正好留下这 5 元抵掉平台垫付的那笔；两个结算命令的金额之和仍等于 `held`，对账能平 |
| C 改快照 `sellerNet` | 结算前把快照里的 `sellerNet` 减 5，后续按比例切 | 快照是"费率冻结事实"，改它就是改历史；退款按比例切片时还会把已垫的 5 元按比例吐回去，越算越乱 |

**推荐 B**，并且要补两个兜底口径（这两个必须 owner 点头，否则代码写出来就是事故）：

1. **卖家净额小于跑腿费**（极端小额单，比如 3 元的书 + 5 元运费）：扣到 0 为止，不许出现负放款；
   差额记平台售后成本，后台列表可见。
2. **跑腿已发生、商品单随后取消/全额退款**：这 5 元平台已经付给骑手了，退款额度里要不要扣回来？
   与 §10 的返程费是同一类问题——建议"已经真实发生的那趟，从退款里扣；没叫骑手就全额退"。

### 11.3 还需要一个读侧能力（代码上唯一的新口子）

结算时要问"这张来源单上已经发生了几趟跑腿、各多少钱"。现在的
`ErrandApplicationService#sourceLink(...)` 只回 `{orderNo, state, createdAt, paid}`，
**不带金额**，也不带"这一趟是不是卖家承担"。

建议加一个只读方法（不动构造器）：`Optional<ErrandSourceCost> sourceCost(tenantId, sourceOrderId)`，
返回 `{fee, paid, feeBearer}`；结算侧只认 `paid == true` 的那一趟，且**二次呼叫已作废**，
所以最多一笔（这条前提正是"不做二次叫跑腿"换来的简化收益）。

### 11.4 已落地（V172，2026-11-10 实跑）

按 11.2 的 **B** 方案落地，两条兜底口径按 owner 确认执行（卖家净额不够扣就扣到 0、差额记平台售后成本）。

**事实列**：`errand_order.seller_payout_advance TINYINT(1) NOT NULL DEFAULT 0`（V172 / U172）。
它和 V171 的 `covered_by_source_order` **互斥**，领域层有硬断言——同一笔钱不可能既已收进担保户、又还没收过。
垫付单刻意**不写** `payer/holding`（没有任何人以本单名义付过款），为此 `checkInvariants` 里
"已捕获资金态必须携带双方账户"那条对垫付单单独开了一条特赦，并反过来要求垫付单的两个账户必须为空。

**取价**：`SecondhandSellerAdvancePolicy` 只认三件事——承担方（V168 侧表，缺行按后台默认）、
商品重量（V169，克）、后台档位（V164）。没重量、没开计价、超最重档一律**不垫**（不编价格），
算出来的价必须与本次呼叫金额一致，不等即拒（`PAYMENT_CALLBACK_AMOUNT_MISMATCH` 同族）。

**结算**：`release` 的放款额改为 `SecondhandFeeSnapshot#payoutOn(held, advance)`
（冻结净额 × 未退比例 − 垫付，扣到 0 为止）；佣金腿仍是 `platformFeeOn(held)`，
所以担保余额里正好留下这笔垫付，抵掉平台在骑手结算时从担保池付出的钱——两个结算命令之和仍等于 `held`。

**装配**：`SecondhandSellerAdvancePolicy` 在 `V2CommerceConfiguration` 用现有三个 Bean 拼出后注入；
结算侧的 `ErrandAdvancePort` 由 compose 内部闭环注入（`trades.setErrandAdvances(errands)`）。
两处不注入都会让垫付**永远收不回来**，因此都写了注释说明"必须显式给"。

**证据**：`feige-commerce` **484/484**（新增 `SecondhandSellerAdvancePolicyTest` 5 例、
`ErrandSourceLinkTest` 垫付 2 例、`SecondhandFeeSnapshotPayoutTest` 扣回 1 例）、
`V2SecondhandOrderControllerTest` **70/70**、迁移 V1..**V172** 连续、孤儿表 0/0。

**卖家「备好货→叫跑腿」确认弹窗（§6 U2）已落地（2026-11-10）**

小程序发单页在"从二手订单进来"时整段换掉自定价：

- 价格栏从输入框换成只读的 **「智能估算运费」**（`GET /errand/secondhand-fee?weightGrams=` 的结果），
  下面一行说明档位（"按最重 X kg 档计价"），再一行说明 **"卖家包邮：这趟运费由平台先垫，成交结算时从你的货款里扣"**；
  卖家在这一页**没有输入框**，定价权完全在后台档位表。
- 取不到价就停在原地并说明原因，**不退化成手填价**：没填重量（"请先在商品里补上重量再叫跑腿"）、
  本校未开启按重量计价、超最重档（"请联系客服人工报价"，并直接把最重档公斤数报出来）。
  手填价与服务端档位价一旦不等，呼叫必然被拒，所以这里不给这个口子。
- 点"发布"先弹 **确认框**："确认已经备好货？…预估运费 ¥X 我先垫着，结算时从你的货款里扣。"
  用户取消就什么都不发生——这一下按下去骑手是真的会上门。
- 订单页把 `listingId` 一起带过去，发单页据此读商品的"记死重量"。
- 提交体的金额就是估算价，并带 `source: { kind: SECONDHAND_ORDER, id: 来源单 }`。

证据：`errand-publish/index.spec.ts` **24/24**（新增 3 例：按重量取档位价并带来源、超重拦下、没重量拦下）、
`secondhand-order/index.spec.ts` **106/106**、`vue-tsc --noEmit` 通过。

**退货物流已由 owner 2026-11-10 拍板"不做"**：这是二手撮合不是电商，收到货就退不了，想再卖只能自己重新挂。
但**未收货之前买家仍可反悔取消**（§10 第 1–2 行），原"返程跑腿"方案整节删除、不留扣款点。

## 12. 确认收货之后要退：钱在哪、从哪出（仲裁退款的资金来源）

先把 owner 2026-11-10 的口径钉住：

| 时点 | 谁拿了钱 | 能不能退 |
| --- | --- | --- |
| 骑手已取货、那趟跑腿单被取消，且卖家同意 | 骑手没拿到钱（白跑不补） | **能退**：全额原路退回 |
| 骑手已送达 | 跑腿费已从买家付进担保的钱里扣给骑手；余额给卖家 | **不能**走退款，只能仲裁 |
| 卖家主动取消（已发货/已送达） | 卖家只拿「货款 − 跑腿费」 | 同左，V172 的结算扣回就是这条 |
| 买家已确认收货 | 卖家已可提现（可能已经提走了） | **只能仲裁**；裁决归谁、物品谁归还，仍要双方自行履行 |

### 12.1 难点一句话

确认收货那一刻我们就放款，卖家随时可以提现。**钱一旦离开平台，任何"平台替卖家退款"的裁决都没有资金来源**——
要么平台自己垫（变成平台兜底），要么裁决对买家是张空头支票。这两个都不能接受。

### 12.2 建议方案：先"冻结窗口"，再"欠款台账"，平台不垫

**第一层（主路径）：确认收货后进入售后冻结，钱可以看见但不能提；冻结天数由运营在后台自己配。**

- `release` 之后卖家余额分成两段：`available`（可提现）与 `afterSaleHold`（售后冻结）。
  确认收货起、**后台配置的冻结天数**内，这笔钱进 `afterSaleHold`，余额页明示"售后保障中，X 天后可提现"。
- **天数不写死在代码里**（owner 2026-11-10：这个我自己设）。它和佣金/买家服务费一样挂在二手后台设置里，
  运营随时可改，改完即刻对新确认收货的单生效，已冻结的单按入冻结时的快照天数解冻（不留"改配置导致提前放款"的口子）。
- 口径是"**订单彻底完结前不放款**"：确认收货只是"买家认了"，若此时还有未结的仲裁/售后工单，
  冻结期顺延到工单结案为止；实操上这类单绝大多数在一天内就走完，所以默认值给 **1 天**即可，
  争议单靠"顺延到结案"兜住，而不是靠把天数调大。
- 窗口内的仲裁一旦裁决退款，直接从 `afterSaleHold` 原路退——钱还在平台手里，**不需要任何追偿**。
- 这也顺带解决买家心理：他确认收货后 7 天内看到"钱还没给到卖家"，争议时更有底气。
- 代价：卖家回款晚 7 天。二手撮合客单价低、周转慢，这个代价可接受；比"平台垫钱"便宜得多。

**第二层（兜底）：窗口已过、卖家已提现，裁决退款时从卖家余额扣。**

- 先扣可用余额，不足扣售后冻结中的其他订单，仍不足则形成**卖家欠款**（`sellerDebt`）。
- 欠款不还没惩罚吗？有：欠款未清前（a）不能提现、（b）不能发布新商品、（c）其他订单放款优先抵扣。
  这是电商平台的常规做法，也是唯一"平台不掏钱又能给买家交代"的结构。
- 买家侧如实呈现："平台已冻结卖家账户并按其后续货款优先抵扣，退款将分笔到账"，而不是假装秒退。

**第三层（极端）：欠款确实收不回（卖家注销/长期不上线）。**

- 平台风险准备金按**单笔上限**兜底（建议 ≤ ¥200，覆盖二手客单价的大多数），超出部分按比例分担并披露规则。
- 这条必须写进用户协议，且后台可配（默认关闭也可）。**不能默认隐藏地让平台无限兜底**。

### 12.3 为什么不用"卖家缴纳保证金"

二手是 C2C 撮合，让每个卖家先交 ¥10–20 保证金，发布门槛陡增，和"跳蚤市场"的定位相冲；
而 12.2 第一层的冻结窗口已经解决了绝大多数争议窗口，保证金只在"卖家跑路"时才有额外价值——
那一段用欠款台账 + 有限兜底覆盖即可。**等真实数据出现高频跑路，再引入保证金不迟。**

### 12.4 代码现状与要动的地方（如实）

- **已落地（V173）**：`release` 放款成功后记一条独立核销记录（`secondhand_payout_hold`），
  可提现金额 = 账面可用 − 该账户未解冻合计；到期由每分钟的 `@Scheduled` 打 `released_at`。
  天数**不写死**：后台 `GET/PUT /api/v2/admin/secondhand/payout-hold` 由运营自配（0..30，默认 1 天）。
- **刻意不占用余额侧 `LedgerBalanceSlot.FROZEN`**：那个槽位是"提现在途"，售后窗口是"等售后期满"，
  两件事混一个槽位会让"冻结中"这个数字对不上账，所以用独立台账 + 提现闸门做减法。
- 12.2 第二层需要：`sellerDebt` 台账（余额不足时的负数记录）+ 提现/发布/放款前置拦截。
- 这两层都不碰"跑腿费"本身：跑腿费在送达那一刻就已经按 V172 口径结给骑手并从卖家净额里扣掉了，
  仲裁退款退的是**货款**，与跑腿费是两条钱，不能混着退。

### 12.5 实现进度（V173，2026-11-10）

**已落地（有单测、有门禁）**

| 件 | 位置 | 说明 |
| --- | --- | --- |
| 冻结天数配置对象 | `SecondhandPayoutHoldSettings`（commerce/domain/policy） | `0..30` 天，默认 1 天；越界 400；`holdUntil()` 一次性算死解冻时刻 |
| 冻结核销台账 + 设置表 | 迁移 `V173__secondhand_payout_hold.sql` / `U173` | `secondhand_payout_hold_settings`（租户一行）+ `secondhand_payout_hold`（一次放款一条，`(tenant, order)` 唯一）；两张表已登记 `schema_catalog` |
| 冻结服务 | `SecondhandPayoutHoldService` | 读配置 → 入冻结 → 汇总冻结额 → 到期解冻；**冻结合计只认台账、不看当前配置**（否则改配置=提前放款） |
| 放款即冻结 | `SecondhandOrderService#release` | 资金上下文**接受**放款之后记一条冻结；被拒的指令不占额度 |
| 提现闸门 | `WalletApplicationService#requestWithdrawal` | 可提现 = 账面可用 − 售后冻结；不足时话术点明"其中 X 为售后冻结" |
| 仓储 | `JooqSecondhandPayoutHoldRepository` / `…SettingsRepository` | 覆盖写、按 **`released_at IS NULL`** 汇总、按订单幂等解冻 |
| 测试 | `SecondhandPayoutHoldServiceTest`（8） | 默认 1 天 / 越界拒 / 入冻定死 / 改配置不回改 / 0 天关闭 / 到期递减解冻 / 重投不翻倍 / 未结仲裁顺延到结案 |

`feige-commerce` 主体 **491/491 绿**（整模块复跑被并行会话的 `ErrandRiderInviteService` 编译错误挡住，本批用旁路 `javac` + JUnit launcher 单跑，见下方"未验证"）；迁移门禁 V1..V175 连续；`check-schema-catalog` 孤儿表 0/0。
测试期间抓到并修掉两个真缺陷：
①冻结合计曾按当前配置短路，把天数改成 0 会让已冻的钱立刻可提；
②冻结合计曾按"是否还在天数窗口内"统计，**到了天数但被未结仲裁继续冻着**的货款不再计入 → 闸门放行、调度拒绝解冻，卖家能把平台替买家扣着的钱先提走。现在判据统一为"还没解冻"（`released_at IS NULL`）。

**本轮补齐（2026-11-11，顺延到结案 + 余额页文案）**

| 件 | 位置 | 说明 |
| --- | --- | --- |
| 未结案判据 | `SecondhandOrderOpenCasePort` + `SecondhandOrderOpenCaseAdapter` | 读二手订单聚合的 `arbitrations()`，任一 `state().open()`（= `FILED`）即"还有未结仲裁"。仲裁案在库里是加密 JSON，**SQL 判不了结没结**，必须走聚合 |
| 逐笔解冻 | `SecondhandPayoutHoldService#releaseDue` + `SecondhandPayoutHoldRepository#dueOrders/#releaseOne` | 整表 UPDATE 改成"先取到期清单，再逐笔判有没有未结案"，有案就跳过、继续冻；结案后的下一轮调度立刻解冻，不用再等满天数 |
| 余额页展示 | `WalletApplicationService#afterSaleHold` + `V2WalletController#getWallet` + 契约 `WalletAccount.afterSaleHoldMinor` | 卖家能看见"这部分钱为什么提不走"；与提现闸门**同一条 lambda**，不另起口径；为 0 时整体省略 |
| 四语文案 | `mini.json` ×4 + 钱包页 `pages-trade/wallet` | `afterSaleHold` / `afterSaleHoldNote`：确认收货后货款先冻结，订单彻底结案（含未结仲裁）后自动解冻 |

**本轮补齐（2026-11-11，之前"还没接完"的 1~3 项已全部落地）**

| 件 | 位置 | 说明 |
| --- | --- | --- |
| 组合器接线 | `CommerceConfiguration`（`PortBundle` / `compose` / `CommerceServices`） | 两个新端口进 `PortBundle`，`compose` 里 `new SecondhandPayoutHoldService(...)` 并 `trades.setPayoutHolds`；`SecondhandOrderService#release` 在资金上下文接受之后入冻 |
| 提现闸门接线 | `V2MoneyConfiguration.PayoutHoldLookup` | 钱模块 Bean 早于交易组合器构造，直接注入成环 → 用可变持有者，交易侧 compose 后 `bind` 一次；未绑定时恒零 |
| 到期解冻 | `V2CommerceConfiguration.SecondhandPayoutHoldReleaseWorker` | 独立 Bean 承载 `@Scheduled(fixedDelayString="${feige.v2.commerce.payout-hold.poll-interval:60s}")`，单测可直接调 `sweep()` |
| 后台接口 | `V2AdminSecondhandSettingsController` `GET/PUT /api/v2/admin/secondhand/payout-hold` | GET 返回 `{holdDays, configured}`（`configured=false` = 当前是代码默认 1 天）；PUT 落 `SECONDHAND_SETTINGS_UPDATE` 审计，before/after 记 `holdDays`；`@Min(0) @Max(30)` |
| 权限 | `AdminPermissionInterceptor` | `/api/v2/admin/secondhand/payout-hold` → `secondhand.settings`（与全局设置共用一枚权限） |
| 契约 | `openapi.yaml` + `pnpm api:generate` | 新 path + 两个 schema；`check-contract-sync` 由"2 项未登记差异"转 **通过（未登记差异 0）** |
| 管理端表单 | `apps/admin/src/v2/views/secondhand/settings.vue` | 新增「售后冻结天数（确认收货后）」卡片：0~30 输入 + 理由必填 + 保存；未配置时打"当前为系统默认"标签；9/9 单测绿（含"改 0 也发得出去"） |
| 四语文案（管理端） | `packages/i18n/src/locales/{zh-CN,zh-TW,en-US,ja-JP}/admin.json` | 卡片标题/说明/校验/成功失败提示 11 键；已 `aggregate-locales` + `pnpm -C packages/i18n build` |

**本轮补齐（2026-11-11，未取货取消窗口）**

| 件 | 位置 | 说明 |
| --- | --- | --- |
| 取货判据 | `SecondhandErrandPickupPort` + `SecondhandErrandPickupAdapter` | 反查该来源单**最近一张**跑腿单（`findLatestBySource`，兼容"取消后再重叫"）；没叫过跑腿/快递发货一律 false |
| 状态谓词 | `ErrandOrderState#pickedUpOrLater()` | `PICKED_UP` / 待确认 / 三种 completed / `DISPUTED` / `POST_COMPLETION_DISPUTE` |
| 退款闸门 | `SecondhandOrder#requestRefund/#approveRefund` 5 参重载 | 4 参重载保留并委托传 `false`（测试装配不必改）；判据 `NOT_SHIPPED || goodsNotYetHandedOver` 与 `!shippedOrLater() || goodsNotYetHandedOver` |
| 应用装配 | `SecondhandOrderService#errandPickup` + `TradeApplicationService#setErrandPickup` + `CommerceConfiguration` | 后置注入；缺省 null = 严格旧口径，所以"快递发货后已发货不得退款"的既有断言仍成立 |
| 跑腿单作废 | `ErrandSettlementService#invalidateSource` + 领域 `ErrandOrder` | `ACCEPTED` 纳入 `neverStarted`；领域闸 `!accepted()` → `!pickedUpOrLater()`，已取货仍需人工处置 |

**测试实跑（2026-11-11，旁路 `javac` + JUnit launcher）**：`ErrandSourceLinkTest` **26/26**、
`SecondhandRefundNegotiationTest` **7/7**、`SecondhandStateMachineTest` **28/28**、
`SecondhandPayoutHoldServiceTest` **8/8**、`ErrandSettlementIdempotencyTest` **17/17**、
`ErrandV4FulfillmentFlowTest` **30/30**。


### 12.6 收货之后的仲裁退款真的能执行了（2026-11-11；实现批次内部记作 V176，落盘迁移号是 V177）

**先说卡在哪。** 设计上「确认收货后只能走仲裁」（owner 第 15 条口径），但代码里这条路**根本走不通**，
三道门各自独立地把它锁死：

| 门 | 原状 | 后果 |
| --- | --- | --- |
| 立案 | `SecondhandOrder#openArbitration` 只接受 `inFulfilment / SHIPPED / CANCELLED` | `COMPLETED` 单立不了案，售后争议无入口 |
| 资金源 | `escrowRefundCommand` 永远从订单的担保持有户退 | 放款后担保户对这一单已清零，退款命令必然余额不足 |
| 裁决 | `approveRuledRefund` 的 D-FA-011 闸"已放款一律拒绝" + `REFUND_FULL` 要求 `RETURNED` | 已放款单永远退不出去；且 `COMPLETED` 只允许 `RECEIVED`，连退货登记都做不了 |

**本轮做法：钱从卖家自己的钱包回冲，别碰担保池。** 平台担保池是按笔拆分的还是共享的，决定了
"已放款再退"只有两种安全写法：要么平台垫（第三层准备金），要么让卖家自己还（第二层欠款）。
V176 选了第三条更干净的路——**把退款命令的付款方直接指向卖家的收款钱包**：钱从他自己的余额里划走，
不占担保池、不需要平台垫付、也不需要额外的人工审批，D-FA-011 当初防的"同一笔担保资金两头出账"
从根本上不成立（那一单的担保户根本没再出钱）。

| 件 | 位置 | 说明 |
| --- | --- | --- |
| 立案放开完成态 | `SecondhandOrder#openArbitration` | 闸加 `COMPLETED`；受理时限交给应用层（聚合只认"仍有售后争议事实"） |
| 售后窗口 | `SecondhandOrderService#afterSaleOpen` + `SecondhandPayoutHoldService#afterSaleOpen` | 窗口 = 这单货款冻结期的剩余部分（`holdUntil > now`）；`0` 天 = 不冻结 = 没有售后窗口 |
| 立案窗口闸 | `SecondhandArbitrationService#fileArbitrationInTx` | `COMPLETED` 且窗口已关 → `TRADE_STATE_TRANSITION_DENIED`「订单已完成且售后窗口已结束…」 |
| 出款账户判定 | `SecondhandOrderService#refundFundingAccount` | 判据是 **`settlementState == SETTLED` 且台账记着这单的钱包**：只看台账会把"放款命令在途/失败"的单当成已出账（钱还在担保户），只看结算态又拼不���钱包账户 |
| 退款命令唯一口子 | `SecondhandOrderService#refundCommand` + `SecondhandOrder#refundCommandFrom` | 已有 `escrowRefundCommand` 保留签名但加闸：`SETTLED` 一律拒绝（"必须指定卖家钱包"）；**换付款账户不换幂等键**（仍 `orderId:ESCROW_REFUND:ticketId`），回执重放照样对得上 |
| 裁决出款口径 | `SecondhandOrder#executeArbitration` 6 参重载 | 第 6 参 `refundFundedBySellerWallet` 由 `SecondhandArbitrationService` 按上一行判定后传入；4 参旧签名保留并委托 `false` |
| D-FA-011 改写 | `SecondhandOrder#approveRuledRefund` | "已放款"从**一律拒绝**改为**必须卖家钱包出款**；反向闸：钱包出款只适用 `SETTLED` |
| 退货登记 | `SecondhandOrder#markReturned` + 状态不变量 | `COMPLETED + SETTLED` 允许把物流轴从 `RECEIVED` 推到 `RETURNED`（这是裁决全额退款的前置事实）：完成事实、担保态、结算态三轴不动 |
| 回执落地 | `SecondhandOrder#applyRefund` / `#confirmRefund` | `SETTLED` 的单全额退款**不**把担保态改成 `REFUNDED`（钱早已出账），主流程保持 `COMPLETED` 而不是 `CANCELLED` |

**端到端测试（真实 `mvn` 跑，非旁路）**
`SecondhandStateMachineTest#postCompletionArbitrationRefundsFromSellerWallet`：
付款 → 发货 → 确认收货 → 放款成功 → **窗口内**立案 → 举证 → 裁决全额退款 → 卖家登记退货 → 执行裁决，
断言 `payerAccountId == 卖家钱包`、`payeeAccountId == 买家原付款账户`、幂等键不变；回执后断言
`paymentState=REFUNDED_FULL` 而 `escrowState=RELEASED`、`settlementState=SETTLED`、
`orderState=COMPLETED`。反向两例：`refundBeforePayoutStillLeavesEscrow`（没放款仍从担保户出）、
`terminalOrderRejectsEveryFurtherTransition` 里"窗口结束后不再受理新争议"。
**实跑：`SecondhandStateMachineTest` 30/30、`SecondhandRefundNegotiationTest` 7/7、
`SecondhandPayoutHoldServiceTest` 8/8（45/45）；`feige-commerce` 全模块 503/503；BUILD SUCCESS 2026-11-11T02:27。**

**这一段原本留下的缺口，已在 §12.7 关闭**

1. ~~`sellerDebt` 欠款台账未做~~ → **已落地**（§12.7 第一层，迁移 `V177`）。
2. ~~第三层平台风险准备金兜底未做~~ → **已落地**（§12.7 第二层，同一迁移）。
3. **仍未验证**（不是没做，是没有证据）：staging 未部署；真 HTTP 端到端、真实支付/退款回执、
   `ESCROW_REFUND` 从卖家钱包出款的真实台账记账（money 侧 `SettlementLegPlanner` 对双边命令的余额校验）
   均未在实际中间件上跑过；V177 三个 Jooq 仓储只在内存替身上跑过，没有真库用例。

**这一层现在的状态（一句话版）**

- 已落地：冻结窗口（V173）、收货后能立案且只能从卖家钱包回冲（V176/V177）、未取货反悔窗口、
  卖家售后欠款台账 + 三处闸门（V177）、平台风险准备金兜底（V177）。
- 已关闭的两条旧限制：~~骑手未取货不能反悔~~（2026-11-11 已放开）、
  ~~整模块 `test-compile` 被并行会话挡住~~（同日恢复：`feige-commerce` **503/503**）。
- 未验证：staging；真 HTTP 打 `/payout-hold` 与 `/risk-reserve`、真实支付/退款回执、从卖家钱包出款的真实记账。

### 12.7 欠款台账 + 风险准备金落地（V177，2026-11-11）

§12.6 把"钱从卖家钱包回冲"打通之后，真正的失败态浮了出来：**卖家已经把货款提现**，
`ESCROW_REFUND` 从他钱包出款会撞 `LEDGER_INSUFFICIENT_BALANCE`，命令被判 `REJECTED`。
买家拿不到钱、订单停在 `REFUND_REQUESTED`，队列按"失败复位重排"反复重试同一笔。
这一节把 §12.2 的第二层（卖家欠款台账）与第三层（平台风险准备金）落成代码。

**第一层：`sellerDebt` 欠款台账**

| 件 | 位置 | 说明 |
| --- | --- | --- |
| 表 | `V177__secondhand_seller_debt.sql` | `secondhand_seller_debt`：`(tenant_id, order_id)` 主键、`amount_minor`/`recovered_minor`/`currency`/`reserve_case_id`、按钱包与按卖家的两索引；`U177` 一对一回滚；同迁移登记 `schema_catalog` |
| 设置表 | 同一迁移 | `secondhand_risk_reserve_settings`：租户一行、`enabled` 默认 0、`per_case_limit_minor` 默认 20000、`revision` 乐观锁 |
| 台账模型 | `commerce/domain/policy/SecondhandRiskReserveSettings.java`、`port/SecondhandSellerDebtRepository.java` | `DebtRecord` 带 `maxOf / withRecovered / withReserveCase / outstanding / cleared`：同单重投只抬金额、已冲销额保留 |
| 记账服务 | `commerce/application/SecondhandSellerDebtService.java` | `recordShortfall` 幂等记账 + 准备金判定、`outstandingOfWallet/OfSeller`、`settleOnRefundSuccess`（退款成交即冲销）、`saveReserveSettings`/`setReserveCases` |
| 回执入口 | `bootstrap/event/CommerceSettlementWorker.java` → `TradeApplicationService#refundRejected` → `SecondhandOrderService#refundRejectedInTx` | 只在 `SECONDHAND_AGGREGATE` 且 `!fundsMoved` 时走；**仅当出款账户等于这单的卖家钱包**才记欠款（担保户被拒说明钱还在平台手上，记卖家个人债会把平台的账错算给他）；随后发 `secondhand.refund.debt` 通知 |
| 提现闸门 | `money/application/WalletApplicationService#requestWithdrawalInTx` | `locked = 售后冻结 + 售后欠款`，`withdrawable = 可用 − locked`；`describeLocks` 把"冻结"和"欠款"分开说清，卖家不会以为钱被永久扣走 |
| 发布闸门 | `commerce/application/SecondhandListingApplicationService#publish` | `Invariant.requireNonNull(idempotencyKey)` 之后、`actor.requireSameTenant` 之前：有未清偿欠款 → `CONFLICT` + 具体金额话术；被拒的这次连幂等键都没占，结清后同键可直接重试成功 |
| 工单号（V178） | `V178__secondhand_seller_debt_ticket.sql` + `DebtRecord#refundTicketId` | 台账行补 `refund_ticket_id`（可空：V177 首批老行回填不了）。`RefundRejection` 带 `ticketId`，worker 从幂等键尾段解析（坏键记 null 不炸回执循环）。有了它，欠款才能按原键重投或人工补付——**这是"放款先抵扣"唯一缺的那根钉子** |
| 放款闸门（未写） | `SecondhandOrderService#release` | 其他订单放款前先抵扣欠款：**口径未拍板**（自动抵扣 vs 人工确认）。V178 已把工单号钉进台账、`SettlementCommandPort` 也确认支持 `REJECTED → PENDING` 复位重投，剩下的只是"谁触发、按什么节奏、欠款大于本次放款怎么切"这三条资金处置口径——不替 owner 定 |

**第二层：平台风险准备金兜底**

| 件 | 位置 | 说明 |
| --- | --- | --- |
| 硬顶 | `SecondhandRiskReserveSettings` | `MAX_PER_CASE_MINOR = 20_000`（¥200），`DEFAULTS = (false, 20000)`；`of(enabled, limit)` 在构造期拒 0 与超硬顶 |
| 判定 | `SecondhandSellerDebtService#recordShortfall` | 只有 `enabled && covers(amount)` 才开补偿工单；`covers` 超限**整笔不兜**（不按比例切，避免一笔退款出现两个付款方） |
| 工单出口 | `commerce/port/SecondhandRefundReserveCasePort.java` + `infrastructure/.../SecondhandRefundReserveCaseAdapter.java` | 接 `CompensationCaseRepository#openIfAbsent`，`CompensationKind.REFUND_FUNDING_SHORTFALL`、`subjectType=SECONDHAND_ORDER`；同单只开一张（`dedupeKey` 由 kind + subjectId 决定） |
| 后台端点 | `web/rest/admin/V2AdminSecondhandSettingsController` | `GET/PUT /api/v2/admin/secondhand/risk-reserve`（`RiskReserveView` 含 `hardLimitMinor` 让页面跟着服务端硬顶走；`PUT` 的 `perCaseLimitMinor` `@Min(1) @Max(20000)`、`reason` 4~200 字必填、落 `SECONDHAND_SETTINGS_UPDATE` 审计） |
| 契约 | `packages/api-contract/openapi.yaml` | 两个端点 + `SecondhandRiskReserveSettings` / `SecondhandRiskReserveSettingsUpdateRequest`；`pnpm api:generate` 已重生成 |
| 管理端 | `apps/admin/src/v2/views/secondhand/settings.vue` + `api/admin.ts` | 「平台风险准备金」卡片：开关 + 单笔上限（元，前端换算成分）+ 理由；硬顶来自响应不在页面写死；超硬顶本地先拦（服务端也会 400 整单拒） |
| 四语 i18n | `packages/i18n/src/locales/{zh-CN,zh-TW,en-US,ja-JP}/admin.json` | 15 个键 ×4 语；`aggregate-locales` + `pnpm -C packages/i18n build` 通过 |

**测试与证据（全部实跑）**

| 用例 | 覆盖 |
| --- | --- |
| `SecondhandSellerDebtServiceTest` 8/8 | 同单重投不翻倍、退款成交即冲销、默认关不兜、限内只开一张工单、¥200.01 整笔不兜、硬顶构造期拒、无行冲销空操作、**工单号入账（V178）** |
| `check-v2-migrations`（V178 后复跑） | **178/178**、`problems 0`、链上 HEAD `V1..V152` 连续；`check-schema-catalog` 建表 172、孤儿 0/0、`problems 0` |
| `SecondhandStateMachineTest#rejectedSellerWalletRefundIsRecordedAsDebt` | 卖家钱包出款被拒 → 记 `¥100` 欠款 + 发 `secondhand.refund.debt`；同单再回执一次仍是 `¥100`；退款成交后欠款归零；担保户出款被拒**不记** |
| `SecondhandListingLifecycleTest#outstandingSellerDebtBlocksPublishing` | 欠款拒发 409；结清后同一幂等键重试成功 |
| `SecondhandStateMachineTest#postCompletionArbitrationRefundsFromSellerWallet` / `#refundBeforePayoutStillLeavesEscrow` | §12.6 的四道门不回退 |
| `WithdrawalSellerDebtGateTest`（money）2/2 | 可用 ¥50 − 欠款 ¥30 = 可提 ¥20；提 ¥30 被拒且话术含"售后欠款"；欠款超余额时一分都提不出、余额不动 |
| `V2AdminSecondhandEndpointsTest` 21/21 | 默认 `false/20000/configured=false`；`PUT 12000` 读回生效；`30000` 与过短理由 400 |
| 管理端 `settings.spec.ts` 11/11 | 同屏读入默认口径；元→分上送 ¥120 = 12000；超硬顶本地拦下且不发请求、理由不清空 |
| 契约自检（`pnpm -C packages/api-contract test`） | 本段引入的两个缺陷已修：`/payout-hold` 与 `/risk-reserve` 的 `PUT` 补 `Idempotency-Key` 参数、后端同步校验（缺键 400，`V2AdminSecondhandEndpointsTest` 里各加一条断言）；`SecondhandRiskReserveSettings` / `…UpdateRequest` 的 `perCaseLimitMinor` 登记进 `CURRENCY_SIBLING_EXEMPT` 的"整表单币种"类（settings 表本就没有 currency 列）。剩 9 条红全属并行会话的在途批次（rider-invites 路由/信封/错误码/角色/事件），本批一件不碰 |
| 全仓 `mvn -B -ntp -o test-compile`（12 模块） | **BUILD SUCCESS**（本段末尾修掉 `CommerceSettlementWorker` 里不可见的 `receipt` 后复跑） |
| `CommerceSettlementWorkerTest` 10/10 | 含新增两条：二手退款 `REJECTED` → 交易域收到 `RefundRejection`（付款方原样带到记账侧、理由 `settlement-REJECTED`）；跑腿退款 `REJECTED` 只标队列、不碰二手欠款 |

### 12.8 行业对齐：把"欠款"换成"到账期"（V179，2026-11-11）

#### 12.8.1 为什么改

2026-11-11 的 PM 复核（审查报告 §10.24）把闲鱼、转转的公开规则逐条比对后，结论是：
**欠款台账不是行业标配，它是"确认收货后仍承诺强制退款"这个宽承诺的副产品。** 行业口径只有两句：

- 钱只停在"确认收货之前"（担保交易），确认收货才结算；
- 确认收货后的"不可用余额/资金保护/账期"（闲鱼 3/15 天、动态账期 15 天）把缓冲放在**结算之后、可提现之前**，
  而不是事后从卖家口袋追款；窗口一过，平台退出（转转调处规范第二十五条（七）不予受理、第三十条余额不足自行协商）。

我们原来的 V173 + V177 组合正好把这两件事做反了一半：冻结有，但窗口过后还允许从卖家钱包强制退款，
于是必须发明 `sellerDebt` 去追债。V179 就是把口径掰回行业：

| 时点 | 钱在哪 | 平台能做什么 |
| --- | --- | --- |
| 确认收货前 | 担保户 | 退款、取消、放款裁决都行 |
| 确认收货后、到账期内（默认 1 天，可配 0~30） | 卖家钱包，但**冻结不可提现** | 仲裁裁决退款从这笔冻着的钱原路退（一定付得出） |
| 到账期届满后 | 卖家钱包，可自由提现 | **只调解**：出结论、留证据、披露卖家信息、协助协商/报案/起诉；不扣款、不退款 |

#### 12.8.2 代码上改了什么

| 件 | 位置 | 口径 |
| --- | --- | --- |
| 到账期闸（裁决） | `SecondhandArbitrationService#ruleArbitrationInTx` → `requireRefundWithinArrivalWindow` | 已放款且冻结期已结束的单，不得作出 `REFUND_FULL/REFUND_PARTIAL` 裁决；报 `TRADE_STATE_TRANSITION_DENIED` 并提示走调解 |
| 到账期闸（执行） | `SecondhandArbitrationService#executeArbitrationInTx` | 同一判据再拦一次：裁决与执行是两次独立的管理端动作，任一处漏了就白做 |
| 期后仍可立案（调解入口） | `SecondhandArbitrationService#fileArbitrationInTx` | 取消原来"窗口外不受理"的硬拒：到账期内是售后投诉、到账期外是调解申请，两种都收；期外案件只能出驳回/继续履行这类调解结论 |
| 停止记欠款 | `SecondhandOrderService#refundRejectedInTx` | 不再 `recordShortfall`，只发 `secondhand.refund.failed` 通知；台账与提现/发布闸门保留，历史行仍生效、不再产生新行 |
| 文案 | 四语 `admin.json` | "售后冻结天数" → "货款到账期"；说明补上"期内可退、期满只调解" |
| 到账期对外可见 | `SecondhandPayoutHoldRepository#holdUntilOf`（jOOQ 一条 IN 查询）→ `SecondhandPayoutHoldService` → `SecondhandOrderService#payoutHoldUntilOf` → `TradeApplicationService` → `V2SecondhandOrderController` 的 `payoutHoldUntil`；契约 `SecondhandOrder.payoutHoldUntil`；小程序低代码卡 `payoutText` + 原生订单页 `payoutHoldText`（共用 `shared/secondhand-order.ts#payoutHoldTextOf`） | 买卖双方都看得见"货款到账期至某时（期满可提现）"／"已到账期，待解冻后可提现"；字段缺席 = 尚未放款/已解冻/未启用，界面不猜时间 |
| 管理端仲裁队列带资金态 | `V2AdminSecondhandDisputeController` 的 `DisputeItemView.payoutHoldUntil` + `escrowReleased`（一页一次 `trade.payoutHoldUntilOf` 批量取）；契约 `DisputeQueueList.items` 补两格 | 运营在列表/弹窗就能看出"这单钱还冻着（至某时）"还是"钱已经到卖家钱包、窗口也关了"，不必点了裁决才吃一个 `TRADE_STATE_TRANSITION_DENIED` |
| 管理端仲裁弹窗界面闸 | `apps/admin/src/v2/views/secondhand/disputes.vue#refundRulingBlocked` | 判据与后端同源：`escrowReleased && (无到账期 or 已过期)` → "判买家（退款）"置灰、默认落到"判平台（调解结案）"，弹窗提示直接写"到账期已结束，只能调解结案并披露卖家信息"；未放款（钱还在担保户）不置灰，随时可退。前端只是提前告知，真正拦人的仍是后端 |
| 规则正文 | `V179__secondhand_trade_and_dispute_rules_text.sql`（+U179） | 《二手交易规则》《纠纷处理规则》从骨架占位换成正式条款：担保交易、到账期、期内售后、期后只调解、余额不足不先行赔付、救济路径 |
| 规则发布 | `V180__publish_secondhand_rules.sql`（+U180） | 两份规则的 `status` 从 `DRAFT` 切 `PUBLISHED`（正文与 `version='v0.2'` 不动）：正文口径与代码同批上线，避免"规则说能退、系统退不了"。C 端公开读接口只回 `PUBLISHED`，跑完这条小程序规则页即见新正文；U180 退回 `DRAFT` |

#### 12.8.3 还留着什么、为什么

- `secondhand_seller_debt` 表与 `SecondhandSellerDebtService`：**保留但不再写入**。存量行仍会被提现/发布两道闸门拦住、仍随退款成交自动冲销；保留是为了不丢历史账，也让"万一哪天真要追债"有地方落。
- 风险准备金（`secondhand_risk_reserve_settings`）：**V181 已整体拆除**（owner 2026-11-12："风险准备金、历史欠款兜底，根本就不需要这东西"）。
  V179 之后它一个新触发路径都没有了（退款只从冻着的钱出，一定付得出），只剩"兜改造前历史小额欠款"这一条与主口径不符的残渣，
  代码、库表、后台接口、管理端卡片、契约与四语文案同批删除，详见 §12.8.5。
- 卖家发布闸门的话术同步改成"**历史**售后欠款未结清"，避免让卖家以为新单还会产生欠款。
- 「其他订单放款先抵扣历史欠款」**刻意不做**：V179 之后不再产生新欠款，历史行只保留"拦提现/拦发布"与"随退款成交冲销"两条作用。
  自动抵扣等于让一笔新成交的钱去偿旧账——那是平台的追债动作，与 owner 拍板的"不搞欠款台账、对齐行业"方向相反；真出现历史行按后台人工处置。
- `SecondhandPayoutHoldService` 的 `afterSaleOpen` 从"受理仲裁的条件"升级成"**能否强制退款的唯一判据**"——现在是资金口径的核心函数。

#### 12.8.4 拆掉风险准备金：V181（2026-11-12）

owner 在两条口径上直接拍板：

1. **到账期不是固定常量**：后台「二手闲置 → 设置」页可调 0~30 天（`GET/PUT /api/v2/admin/secondhand/payout-hold`），
   未配置时按系统默认 1 天执行、界面标「默认配置」；保存落审计、只影响之后确认收货的单。
2. **风险准备金 + 历史欠款兜底整套不要**：既然确认收货 → 钱进卖家账户但冻结 → 到账期满才能提现，期内可原路退款、
   期后平台只调解不强制扣款，**根本不会产生卖家欠款**，"平台先垫、再向卖家追偿"没有存在前提。

拆除范围（同一批落盘）：

| 层 | 删掉的东西 |
| --- | --- |
| 领域/端口 | `SecondhandRiskReserveSettings`、`SecondhandRiskReserveSettingsRepository`、`SecondhandRefundReserveCasePort` 三个类物理删除 |
| 适配器 | `JooqSecondhandRiskReserveSettingsRepository`、`SecondhandRefundReserveCaseAdapter` |
| 服务 | `SecondhandSellerDebtService` 构造器收成 `(SecondhandSellerDebtRepository)`，删 `setReserveCases/reserveSettings/reserveConfigured/saveReserveSettings`；`recordShortfall` 只记账 |
| 台账仓储 | `DebtRecord` 去掉 `reserveCaseId`，`JooqSecondhandSellerDebtRepository` 的 select 从 9 列收到 8 列，删 `attachReserveCase` |
| 管理端接口 | `V2AdminSecondhandSettingsController` 删 `GET/PUT /risk-reserve` 与两个 record；`AdminPermissionInterceptor` 删对应权限规则 |
| 装配 | `CommerceConfiguration` / `V2CommerceConfiguration` 的 `riskReserveSettings` 端口、两个 bean、`PortBundle` 参数全部退场 |
| 管理端页面 | `settings.vue` 删「平台风险准备金」卡片与读取/保存；`admin.ts` 删路径常量、两个 type、两个函数 |
| 契约 | `openapi.yaml` 删 `/risk-reserve` 路径与 `SecondhandRiskReserveSettings` + `…UpdateRequest`；`schema.d.ts` 重生成 |
| 文案 | 四语 `admin.json` 的 `riskReserve*`（`accessPolicy` 与 `secondhandSettings` 两处同名键都删），聚合产物与 `dist/**` 重建 |
| 库 | `V181__drop_secondhand_risk_reserve.sql`（+U181）：`DELETE schema_catalog` 登记行 → `DROP TABLE secondhand_risk_reserve_settings` → `ALTER TABLE secondhand_seller_debt DROP COLUMN reserve_case_id` |

保留：`secondhand_seller_debt` 表本身（改造前可能已有历史行，删表等于删数据），历史行的冲销与提现/发布两道闸门继续生效，
但 V179 起不再写入新行；「其他订单放款先抵扣历史欠款」仍刻意不做。

#### 12.8.5 证据

| 证据 | 结果 |
| --- | --- |
| `SecondhandStateMachineTest` | **32/32**（新增"到账期结束后裁决退款被拒"；原"退款被拒记欠款"改为"不再记欠款、只通知"） |
| `SecondhandPayoutHoldServiceTest` | **9/9**（新增"到账期只回还没解冻的单，解冻后与空入参都回空表"） |
| 小程序 `LowcodeSecondhandOrder.spec.ts` | **5/5**（新增"未来显示至某时 / 已过点显示待解冻 / 字段缺席不显示到账期"） |
| 小程序原生订单页 `index.spec.ts` | **107/107**（新增三档用例：期内"至某时"、过点"待解冻"、缺席空文案）+ `vue-tsc --noEmit` TSC=0 |
| `feige-commerce` 整模块（V181 后复跑） | **519/519**（原 523：4 条风险准备金用例随功能删除，其余全绿） |
| `V2SecondhandOrderControllerTest` + `V2AdminSecondhandEndpointsTest` | **72/72**（新增"有到账期下发 / 没有则整格缺席"两条）+ **21/21** |
| `check-contract-sync` | 通过（`payoutHoldUntil` 已进契约并重生成 `schema.d.ts`，未登记差异 0） |
| `SecondhandSellerDebtServiceTest` | **4/4**（V181 后只剩幂等、工单号、冲销、空操作；4 条准备金用例随功能删除） |
| `SecondhandListingLifecycleTest` | 14/14（欠款发布闸门对历史行仍生效） |
| 管理端 `settings.spec.ts` / `vue-tsc` | **9/9** 通过（2 条准备金用例随功能删除）、`vue-tsc --noEmit` 无类型错误 |
| 管理端 `disputes.spec.ts` / `vue-tsc` | **6/6**（新增"期外默认调解结案、判买家在本地被拦下不发请求""期内默认判买家、提示带到账期时刻"）；`vue-tsc --noEmit` 无输出 |
| `V2AdminSecondhandEndpointsTest` + `V2SecondhandOrderControllerTest` + `V2AdminSecondhandDisputesQueueTest` | **19/19** + **72/72** + **2/2**，合计 **93/93**，`BUILD SUCCESS`（2 条 risk-reserve 用例随接口删除；队列两格用例仍在）（新增的 2 条钉住队列两格：已放款+有到账期 ⇒ 送达；到账期已解冻 ⇒ `payoutHoldUntil` 整格缺席，只发 `escrowReleased=true`） |
| `check-v2-migrations` | **181/181**、`problems 0`、工作树 `V1..V181` 连续、回滚一对一 |
| `check-schema-catalog` | 建表 172、head 存活 170、已拆除 2（`user_credit`、`secondhand_risk_reserve_settings`）、孤儿 0/0、`problems 0` |
| `packages/api-contract` 契约自检 | **35/35**（操作数 493→491、请求体 183→182、表写 260→259、管理端 220→218 已按删减回改） |
| 全仓 `mvn -B -ntp -o test-compile` | **BUILD SUCCESS**（12 模块） |

**没验证的部分照实说**：到账期闸与到账期展示都只在单元测试与内存替身上跑过，没有真库（Docker daemon 不可用）、没有真 HTTP 端到端；
管理端改文案、仲裁弹窗置灰都只跑了 spec 与类型检查，没在浏览器里点过；小程序两处（低代码卡、原生订单页）都只在 vitest + jsdom 里渲染过，没装到真机预览。
规则正文已由 V180 切成 `PUBLISHED`，但这两条 `UPDATE`（含 `UTC_TIMESTAMP(6)`）只在静态门禁里验过，**没有在真实 MySQL 上执行过**（本机无 MySQL、Docker daemon 不可用）；发布后 C 端页面未在真机预览。

#### 12.8.6 议价时限也交给后台：V182（2026-11-12）

owner 追加要求："看一下二手闲置里面还有什么地方，你认为可以给我自定义设置的地方，帮我加上。"

盘完二手闲置的硬编码点，只有一处是**运营真会想按季节/客单价去调**、且当前完全写死在代码里的：议价的两个窗口。
其余要么已经可配，要么不该做成设置：

| 已盘点项 | 现状 | 结论 |
| --- | --- | --- |
| 免费额度 / 会员产品 / 毕业季 / IM 保留 / 审核开关 / 超额处理 / 通知模板 / 费率 bps | `secondhand_global_setting.settings_json` 八组配置，管理端「二手闲置 → 设置」 | 已有，不动 |
| 交易超时窗口（发货、自动确认、举证、骑手取送等八类） | `OrderTimeoutPolicy` 全部来自 `CommercePolicy`，管理端交易设置可改 | 已有，不动 |
| 商品留言冷却 / 每日上限 | `forum_setting` 的 `commerce.secondhandComment*` 热读 | 已有，不动 |
| 商品图片 9 张 / 类目 32 字 / 重量 1 吨 / 分页 100 | 领域与契约同口径的**结构上限**，不是运营口径 | 不做成设置（放开只会让脏数据进库） |
| 信用分规则版本 / 凭证尝试次数 | 风控常量，改动等于换算法 | 不做成设置 |
| **还价有效期 24h、接受后下单 2h** | `SecondhandOffer.TTL` / `ACCEPTED_TTL` 领域常量 | **本轮改成后台可配（V182）** |

V182 落地：

| 层 | 改了什么 |
| --- | --- |
| 领域 | 新增 `SecondhandTradeTiming(offerTtlHours 1~72, acceptedTtlHours 1~24)`，`DEFAULTS = 24/2`；`SecondhandOffer.request(...)` 与 `accept(...)` 各加一个带 `Duration` 的重载，原签名保留并委托到默认常量 |
| 端口/仓储 | `SecondhandTradeTimingRepository`（find/save）+ `JooqSecondhandTradeTimingRepository`（表 `secondhand_trade_timing`，一租户一行，读失败抛错不吞默认） |
| 服务 | `SecondhandTradeTimingService`（`configured/settings/saveSettings`）；`SecondhandOfferApplicationService` 增可选依赖，建报价/接受时按租户读当前值算死 `expiresAt` |
| 管理端接口 | `GET/PUT /api/v2/admin/secondhand/trade-timing`（`TradeTimingView` / `TradeTimingUpdateRequest`，写操作强制 `Idempotency-Key`，落 `secondhand_trade_timing` 审计） |
| 权限/装配 | `AdminPermissionInterceptor` 加规则（复用 `secondhand.settings`）；`V2CommerceConfiguration` 两个 bean 并把 timings 传进议价用例 |
| 管理端页面 | `settings.vue` 新增「议价时限」卡片（两个 `el-input-number` + 变更理由），`admin.ts` 路径常量、两个 type、两个函数 |
| 契约 | `openapi.yaml` 加路径与 `SecondhandTradeTiming` / `…UpdateRequest`；`schema.d.ts` 重生成；`contract.spec.ts` 条目与四项计数（请求体 183、表写 260、管理端 220、操作 493） |
| 库 | `V182__secondhand_trade_timing.sql`（+U182）：建表 + `schema_catalog` 登记（`TENANT_OWNED`/`commerce`） |

口径与售后冻结一致：**入单即定死**。改配置只影响之后发出的报价，已发出/已接受的按各自的 `expires_at` 走完；
所以卖家不会看到"倒计时突然缩短"，也不会出现"配置改小把已接的单作废"。

**V182 证据（实跑）**：`SecondhandOfferApplicationServiceTest` **8/8**（新增"配置 48h/6h 时两张报价的 expiresAt 精确等于 T0+48h / T0+6h，未配置仍是 24"）；
`V2AdminSecondhandEndpointsTest` **21/21**（新增"未配置 → 24/2 且 configured=false"、"PUT 48/6 生效并回读、73/25 越界 400"）；
`feige-commerce` 整模块 **520/520**；管理端 `settings.spec.ts` **12/12**、`vue-tsc --noEmit` 无错误；
契约自检 **35/35**；`check-v2-migrations` **182/182**（V1..V182 连续、回滚一对一）；
`check-schema-catalog` 建表 173、head 存活 171、孤儿 0/0、`problems 0`；四语 `admin.json` 聚合与 `pnpm -C packages/i18n build` 通过。

**没验证的部分照实说**：`secondhand_trade_timing` 的建表与读写未在真实 MySQL 上执行（本机无 MySQL、Docker daemon 不可用），
Jooq 仓储只有编译期与门禁校验；管理端新卡片只在 jsdom + 类型检查里验过，没在浏览器点过；
`check-contract-sync` 本轮因并行会话在改 `apps/mini-program/src/v2/shared/nav-config.ts`（描述符 61→62）报 1 项未登记差异，
与 V182 无关（本轮的路径常量与调用都走 `apiClient`）；同日复跑已回到 **SYNC=0**（并行会话补登记了该差异）。

**V182 收尾打磨（同一批，2026-11-12）**

| 改了什么 | 为什么 | 证据 |
| --- | --- | --- |
| 到账期 / 议价时限两张卡片：读失败时不再挂「当前为系统默认 / 默认配置」标签，改为卡内 warning 告警（`v2-sh-settings__load-warning`） | 原来两个 `load*` 的 catch 把错误写进 `errorText`，而模板只在 `phase==='error'` 时渲染它——结果读失败时页面照常显示代码默认值并挂「系统默认」标签，运营会把一个没读到的值当线上生效值 | 管理端 `settings.spec.ts` **14/14**（新增两条：冻结读失败、议价时限读失败各一条，断言 `holdLoadFailed/timingLoadFailed` 为 true 且卡内告警出现） |
| `JooqSecondhandTradeTimingRepository` / `JooqSecondhandPayoutHoldSettingsRepository` 的保存改成单条 `insert … onDuplicateKeyUpdate` | 原来 update-then-insert：某个租户**首次**保存时两个管理员同时按下，两边都 update 到 0 行，后插入的一方撞主键 → 500；与仓内其它设置表（如 `JooqSecurityPolicyRepository`）的写法也不一致 | 全仓 `test-compile` BUILD SUCCESS；两个仓储无真库用例，**这一点没在真实 MySQL 上验过** |
| 补 `SecondhandTradeTimingTest`（3 条）+ `SecondhandTradeTimingServiceTest`（4 条） | 议价时限是新增的钱/时限口径，原来只有应用层用例，域边界（0/73、0/25）与「读失败必须抛」没有单独钉住 | 两文件 **3/3 + 4/4**；`feige-commerce` 整模块随之 **527/527** |
| `V2AdminSecondhandSettingsController` 的 `SecondhandTradeTimingService` 由全限定名改为 import | 同文件其它依赖都是 import，全限定名是上一轮为躲编译冲突留下的痕迹 | `V2AdminSecondhandEndpointsTest` **21/21**、`vue-tsc --noEmit` 无输出 |

口径没变：仍是「入单即定死」，改配置只影响之后发出的报价；读失败仍是 fail-closed，只是现在失败**看得见**。

#### 12.8.7 剩下的两处硬编码节点时限也交给后台：V183（2026-11-12）

owner 再次确认原话："是的，我说了，这些要到账多少天我可以自己设置啊。然后节点什么都可以自己设置啊。你帮我补就好了，然后给我自己设置就可以了。"

V182 盘完"能配的都已可配"，只剩两处仍写死在代码里，且都是运营真会想按结算稳定性/纠纷量去调的：

| 仍硬编码的节点 | 原来写死在哪 | V183 处理 |
| --- | --- | --- |
| **确认收货后 AUTO_RELEASE 兜底等待 = 7 天** | `SecondhandListingReadService` 与 `SecondhandOrderService` 各一处 `receivedAt + Duration.ofDays(7)` | 改成租户级可配（1~30 天，默认 7），读写两侧都按订单 `tenantId` 取当前值 |
| **仲裁立案后举证窗 = 2 天** | `CommerceConfiguration` 静态默认 → `OrderTimeoutPolicy.evidenceWindow` | 改成租户级可配（1~168 小时，默认 48），只在**立案那一刻**算死并随案件落库 |

为什么不走平台开关页（`switches.vue` / `ForumSettingRegistry`）：这两项是**单个学校运营自己**的结算与纠纷节奏，
和 V173 到账期、V182 议价时限同性质，落在「二手闲置 → 设置」页比塞进全局开关页更贴合；另外全局开关页当轮有并行会话在改，
沿 V182 的租户设置做法也能避免同文件冲突。

| 层 | 改了什么 |
| --- | --- |
| 领域 | 新增 `SecondhandTradeNodeSettings(autoReleaseGraceDays 1~30, evidenceHours 1~168)`，`DEFAULTS = 7/48`，两个字段都走 `Invariant.check(VALIDATION_FAILED)`；`MAX_AUTO_RELEASE_GRACE_DAYS = 30` 同时作为扫描宽口径常量 |
| 端口/仓储 | `SecondhandTradeNodeSettingsRepository`（find/save，读失败不吞默认）+ `JooqSecondhandTradeNodeSettingsRepository`（表 `secondhand_trade_node_setting`，一租户一行，单条 `insert … onDuplicateKeyUpdate`） |
| 服务 | `SecondhandTradeNodeSettingsService`（`configured/settings/saveSettings`，未配置回落 `DEFAULTS`） |
| 超时策略 | `OrderTimeoutPolicy.withEvidenceWindow(Duration)`：只替换第 6 位举证窗，其余 8 字段与 `withShipmentWindow` / `evidenceDeadline` 不变 |
| 写侧判定 | `SecondhandOrderService`：AUTO_RELEASE 分支从固定 7 天改为 `receivedAt.plus(releaseGrace(order.tenantId()))`；`nodeSettings` 为 `volatile` + 可选 setter，`null` 时回落 `DEFAULTS`（既有装配与几十条单测的构造器都不用动） |
| 读侧候选窗 | `SecondhandListingReadService`：跨租户扫描是一条 SQL、拿不到租户配置 → 候选窗取**最小**等待 1 天这个超集（所有"可能已到期"的单先进来），再按订单租户算 `receivedAt + releaseGrace(tenantId)`，把还没到点的从本页剔掉，避免调度器每 30 秒重复入队 |
| 仲裁立案 | `SecondhandArbitrationService.fileArbitrationInTx`：`policy.timeouts().withEvidenceWindow(evidenceWindow(order.tenantId()))` 后传给 `openArbitration` |
| 装配 | `TradeApplicationService.setTradeNodeSettings` 一次转发写侧/仲裁/读服务三处；`V2CommerceConfiguration` 加两个 bean，并在构造 `tradeApplicationService` 后立刻接线 |
| 管理端接口 | `GET/PUT /api/v2/admin/secondhand/trade-nodes`（`TradeNodeView` / `TradeNodeUpdateRequest`，PUT 强制 `Idempotency-Key`，审计表 `secondhand_trade_node_setting`，before/after 文本记录两个值）；`AdminPermissionInterceptor` 复用 `secondhand.settings` |
| 管理端页面 | `settings.vue` 新增第四张「交易节点」卡片（两个 `el-input-number` 1~30 天 / 1~168 小时 + 变更理由 + 读失败卡内告警），`admin.ts` 路径常量、两个 type、两个函数 |
| 契约 | `openapi.yaml` 加路径与 `SecondhandTradeNodeSettings` / `…UpdateRequest`；`schema.d.ts` 重生成；`contract.spec.ts` 条目与四项计数（操作 495、请求体 184、表写 261、管理端 222） |
| 库 | `V183__secondhand_trade_node_setting.sql`（+U183）：建表 + `schema_catalog` 登记（`TENANT_OWNED`/`commerce`） |
| 四语 | `admin.json` 四语 × `accessPolicy` / `secondhandSettings` 两块各 13 个 `tradeNodes*` 键，聚合与 `dist` 重建 |

两个口径要写清楚，否则运营会以为"改数字能把在办的事改快"：

- **兜底等待不是到账期**。到账期（`secondhand_payout_hold_settings.hold_days`）决定"钱进卖家账户后多久能提现"；
  AUTO_RELEASE 兜底只是"买家已确认收货、钱可放，但结算没成功时，平台等多久再放一次"，是结算故障的安全网。
- **举证窗只在立案那一刻生效**。后台改数字不回改已开案件——否则把 48 小时改成 1 小时，当天在办案件的举证截止会突然变成"已过期"，
  等于替平台制造逾期。要缩短也只能对之后新立的案件生效。

**V183 证据（实跑 2026-11-12）**：`SecondhandTradeNodeSettingsTest` **3/3**（默认 7/48、边界 1/1 与 30/168、越界 0/31/0/169 拒绝）；
`SecondhandTradeNodeSettingsServiceTest` **4/4**（未配置回落、保存 15/72 且租户隔离、越界不落库、读失败抛 `IllegalStateException`）；
`V2AdminSecondhandEndpointsTest` **23/23**（新增"未配置 → 7/48 且 configured=false"、"PUT 15/72 生效、31/169 越界 400、缺 `Idempotency-Key` 400"）；
`feige-commerce` 整模块 **534/534**；管理端 `settings.spec.ts` **17/17**（新增默认值、保存 15/72、31 天拦截、读失败告警四条）、
`vue-tsc --noEmit` 无输出；契约自检 **35/35**；`check-v2-migrations` **183/183**（V1..V183 连续、回滚一对一）；
`check-schema-catalog` 建表 174、head 存活 172、孤儿 0/0、`problems 0`、`mainJavaFiles 1159`；
`check-contract-sync` **SYNC=0**；`check-docs-index` **139/139**；四语聚合与 `pnpm -C packages/i18n build` 通过。

**没验证的部分照实说**：`secondhand_trade_node_setting` 的建表与 Jooq 读写仍未在真实 MySQL 上执行（本机无 MySQL、Docker daemon 不可用），
仓储只有编译期与门禁校验；管理端第四张卡片只在 jsdom + 类型检查里验过，没在浏览器点过；
AUTO_RELEASE 的"超集候选 + 按租户精判"没有真实定时任务/真库实跑证据，由单测与代码路径保证（见下面的返工记录）。

**V183 返工（同一批，2026-11-12）：候选窗一开始取反了**

第一版把跨租户扫描的候选窗写成"**最大**等待 30 天"（`receivedAt <= now - 30 天`），理由是"怕设了 30 天的租户漏掉"。
这个方向是反的：`receivedBefore` 是"签收时刻早于这条线"，取 30 天等于**只收 30 天以前签收的单**，
于是运营把兜底等待设成 1 天，第一笔放款仍要等到第 30 天才发生——配置改了等于没改，而且没有任何报错。
正确做法是取**最小**等待 1 天做超集（所有可能到期的单都进来），进来后按租户算 deadline，再把本页里"还没到点"的剔掉：
不剔的话调度器每轮（默认 30 秒）都会把同一批未到期单重新入队一次。

| 改了什么 | 为什么 | 证据 |
| --- | --- | --- |
| `SecondhandListingReadService` AUTO_RELEASE 候选线由 `MAX_AUTO_RELEASE_GRACE_DAYS` 改为 `MIN_AUTO_RELEASE_GRACE_DAYS`（新增常量，=1），并在本页按 `task.deadline() <= now` 过滤 | 取最大等待会把"设 1 天"压成"第 30 天才放"，配置形同虚设；不过滤则每轮重复入队 | `SecondhandListingReadServiceTest` 新增 3 条（设 1 天第 2 天就进扫描、设 30 天的第 2 天不出现、未接线回落 7 天第 8 天才出现），该文件 **10/10** |
| 写侧第二道闸补用例 | `applyTimeoutInTx` 里按订单 `tenantId` 再判一次——读侧被改坏时也不误放款；此前这条闸没有任何用例 | `SecondhandStateMachineTest` 新增 2 条（设 10 天：第 2 天 `applyTimeout` 返回空、第 11 天返回放款；未接线：第 2 天拒绝、第 8 天放），该文件 **34/34**；`feige-commerce` 整模块 **539/539** |

### 12.8.8 举证截止对当事人可见（V183 配套，2026-11-12）

"举证窗可配"只在管理端看得见是不完整的：规则正文写的是"举证与处理时限以纠纷页面展示为准"，
而当事人页面此前既不显示截止时刻、也没有任何"还剩多久"的提示——被配置的那个数字，被配置的人自己看不到。

做法是**只搬事实、不搬倒计时**：订单视图新增 `evidenceDeadline`，由服务端按"最近一件仲裁案仍在举证中
（`state=FILED` → 视图 `arbitrationState=OPEN`）"决定是否下发。已结案一律缺席——不然当事人会看到一个
早已过去、也早已不再约束任何人的时刻，反而误导。举证期本身仍在立案那一刻算死（见 `withEvidenceWindow`），
后台改数字不回改已开案件，所以客户端只播报服务端给的那一刻，不自己算。

| 改了哪层 | 具体 |
| --- | --- |
| 后端视图 | `SecondhandOrderView` 末位新增 `evidenceDeadline`；`evidenceDeadlineOf(order)` 取 `arbitrations` 末项、仅 `FILED` 时返回 |
| 契约 | `SecondhandOrder.evidenceDeadline`（`DateTimeRfc3339`，可缺席，描述写清"只在 OPEN 时出现、不要当倒计时用"）；`pnpm api:generate` 已重生成 |
| 小程序原生订单页 | 举证表单顶部播报"举证截止 …"；数据缺席就不显示（`evidenceDeadlineTextOf` 共享函数，坏时间返回空串） |
| 低代码订单卡 | 新增 `evidenceText` 一格 + `showArbitration` 同闸；`ds-secondhand-orders` 字段白名单补 `evidenceDeadline`，否则页面声明了也过不了 precheck |
| i18n | 四语新增 `mini.secondhandOrder.evidenceDeadline`（zh-CN / zh-TW / en-US / ja-JP），聚合与 `pnpm -C packages/i18n build` 已通过 |

**顺手补的一个洞**：`ds-secondhand-orders` 有两份字段白名单——TS 侧 `data-source-registry.ts` 的
`SECONDHAND_ORDER_FIELDS`（建页面时校验绑定字段）、Java 侧 `LowcodeSchemaPrecheck`（服务端发布前再校验一遍）。
`payoutHoldUntil`（V179 到账期）**两份都没有**：卡片组件里读了它，但任何低代码页面声明这个字段都会被判非法，
等于"到账期在低代码页上永远显示不出来"，而且不报错、只是不显示。这次连同 `evidenceDeadline` 一起把两份白名单都补齐，
并在 `data-source-registry.spec.ts` 加一条钉住（`arbitrationState/evidenceDeadline/payoutHoldUntil/autoConfirmDeadlineAt` 四格必须在）。

**证据（实跑）**：`V2SecondhandOrderControllerTest` 断言 OPEN 时 `evidenceDeadline=2026-03-03T00:00:00Z`、
已驳回时该键不存在——二手 REST 三个类合计 **95/95**；`feige-platform` **477/477**（白名单改动）；
小程序 `index.spec.ts` **108/108**（新增"只有开着的那一单播报截止"）、`LowcodeSecondhandOrder.spec.ts` **6/6**；
`apps/mini-program` `vue-tsc --noEmit` 无输出；`packages/api-contract` 全量 **240/240**（含新增 `data-source-registry.spec.ts` 11/11）；
四门禁 SYNC/SCHEMA/MIG/DOCS 全 0。

**仍没验的**：只在 jsdom 与类型检查里验过，没在真机/开发者工具里看过这张卡的排版；
`evidenceDeadline` 只在内存替身上验过下发条件，没跑真库查询。

### 12.8.9 支付超时后台可配（V184，2026-11-12）

V183 之后重查一遍"二手流程里还有哪个节点时限是写死的"，只剩一处：**买家下单后 30 分钟不付款就关单**。
它写死在 `CommerceConfiguration.productionDefaults` 的 `paymentWindow` 位置参数里，运营没有任何入口改；
"30 分钟"这个数字既不适合手慢的学生，也不适合想清掉滞留单的运营。

补法与 V183 同一套路，不加表、不动契约（走通用 `forum_setting` KV + 注册表校验）：

| 层 | 改动 |
| --- | --- |
| 键与口径 | `commerce.trade.paymentWindowMinutes`（默认 30，**下界 5**、上限 1440）；`TradeDeadlinePolicy.paymentWindow()` 返回 `Optional`，0/负数按"不自动关单"返回空 |
| 热值端口 | `TradeDeadlineSource` 新增 `paymentWindow()`（空 = 不自动），`None` 一并实现 |
| 扫描 | `SecondhandListingReadService#dueTimeouts` 的 `PAYMENT_TIMEOUT` 分支改成读热值：空 → 空页，非空 → `withPaymentWindow(...)` 后再取候选与截止时刻 |
| 领域 | `OrderTimeoutPolicy.withPaymentWindow(Duration)`（只换第 2 位，其余七位原样） |
| 后台页 | 平台开关页 commerce 组新增"待支付订单关闭（分钟）"输入框（5~1440，步进 5） |

**为什么下界是 5 而不是 0**：支付超时设 0 的语义是"永不关单"，未付款单会一直占着商品的在售位与库存预占，
等于运营用一个输入框把商品锁死。真要彻底不关，只能停用扫描任务——这条路仍然留着，但不做成一个容易被误设的数字。

**为什么要写"其余键不放进后台页"的判断**：`commerce.trade.confirmMode`、`sellerAutoConfirmHours`、`disputeWindowDays`、
`money.payoutCycleDays`、`errand.trade.confirmMode` 这几个键在 `TradeDeadlinePolicy` 里都有换算、注册表也登记了默认值，
但**状态机与扫描没有任何一处消费它们**（全仓只有测试引用）。把它们放到后台页就是让运营设一个永远不生效的数字，
所以本页继续只放真正接线的三枚（支付超时 / 发货 / 买家自动确认），并在 `switches.spec.ts` 里用"这 6 个键不得出现"
钉住这条边界。

**证据（实跑）**：`TradeDeadlinePolicyTest` 新增默认 30 分钟与 0/负数/超上限/字符串四个断言（该文件 7→**8** 条）；
`SecondhandListingReadServiceTest` 新增 2 条（设 2h 时第 31 分钟不关单、第 2 小时进扫描且 deadline=T0+2h；设 0 时 30 天后仍空页），
该文件 10→**12/12**；`feige-commerce` 整模块 **541/541**；`feige-platform` **478/478**；
`apps/admin` `switches.spec.ts` **2/2**（commerce 组三枚时限 + 默认 30 + 未接线 6 键不出现）、`vue-tsc --noEmit` 无输出；
二手 REST 四类定向 **95/95**；`mvn test-compile` 全 12 模块 BUILD SUCCESS；i18n 四语聚合 + build 通过。

**仍没验的**：`forum_setting` 里这个键只经注册表校验，没在真库上跑过写入；后台输入框只在 jsdom 验过。

### 12.8.10 付款截止 / 发货截止对当事人可见（2026-11-12）

§12.8.9 把"下单 30 分钟不付款关单"和"付款后 72 小时不发货关单"都变成了后台可配，但紧接着暴露一个不对称：
**被这个时限约束的人自己看不见它**。买家只看到一个"去支付"按钮，不知道再过几分钟订单就没了；卖家只看到
"发货"按钮，不知道必须在什么时候前发货——逾期两边的结果都是关单退款，但事前没有任何提示。行业侧（闲鱼/淘宝）
付款与发货都带剩余时间，这里补上同一格信息。

做法沿用"**只搬事实、不搬倒计时**"（同 §12.8.8 举证截止）：截止时刻由服务端按**当前热值**算好下发，客户端只播报，
不自己加减分钟数——否则前端写死 30 分钟，运营改成 2 小时后就播报错了。

| 层 | 改动 |
| --- | --- |
| 读服务 | `SecondhandListingReadService#paymentDeadline`（仅 `orderState=RESERVED` 且 `createdAt` 非空）、`#shipmentDeadline`（仅 `paidAt` 非空且 `shippedAt` 为空）；窗口取 `TradeDeadlineSource` 热值，未接线回落 `CommercePolicy` 静态值，热值为空（=后台设成不自动关单）返回 `empty` |
| 应用服务 | `TradeApplicationService#paymentDeadline` / `#shipmentDeadline` 转发（与 `autoConfirmDeadline` 并列） |
| 视图 / 契约 | `SecondhandOrderView` 末两位 `paymentDeadlineAt`、`shipmentDeadlineAt`；`SecondhandOrder` schema 同名两格，描述写明"缺席 = 后台设成不自动关单"；`pnpm api:generate` 已重生成 |
| 小程序 | 共享函数 `paymentDeadlineTextOf` / `shipmentDeadlineTextOf`（空值/坏时间→空串）；原生页买家"待付款"动作区、卖家"已付款待发货"动作区各一行 hint，详情状态头两行 hint；四语新增 `mini.secondhandOrder.paymentDeadline` / `.shipmentDeadline` |

**为什么坚持"缺席就不显示"**：后台把支付超时想设成"永不关单"（下界拦在 5 分钟，但把发货设 0 是允许的），
服务端这时就不下发截止。客户端如果自己兜一个默认值，就会播报一个"到点也不会发生任何事"的倒计时——比不播报更糟。

**低代码订单卡同批补齐（不留"声明了也不显示"的洞）**：`LowcodeSecondhandOrder.vue` 新增 `paymentText` / `shipmentText` 两格
（复用同一份共享函数，不吃 `showTimes` 之外的开关），`ds-secondhand-orders` 的**两份**字段白名单（TS `data-source-registry.ts`
与 Java `LowcodeSchemaPrecheck`）同时登记 `paymentDeadlineAt` / `shipmentDeadlineAt`——只补一份的话，页面能声明、发布却过不了
precheck（§12.8.8 那次 `payoutHoldUntil` 的同一个坑）。

**证据（实跑）**：`SecondhandListingReadServiceTest` 新增 1 条（待付款给 `T0+30min`、已付款给 `T0+72h`、设置 0 两格全空），
该文件 12→**13/13**；`feige-commerce` 整模块 **542/542**；`V2SecondhandOrderControllerTest` 新增 1 条（应用服务给值则两格在场、
给空则两格缺席），该类 72→**73/73**；`feige-platform` **478/478**（白名单改动）；小程序 `index.spec.ts` 新增 1 条（买家播付款截止 /
卖家播发货截止 / 不自动时一句也不造），该文件 108→**109/109**；`LowcodeSecondhandOrder.spec.ts` 新增 1 条（给值播报、缺席不显示、
坏时间不出 `Invalid Date`），该文件 6→**7/7**；`apps/mini-program` `vue-tsc --noEmit` 无输出；`packages/api-contract`
`data-source-registry.spec.ts` **11/11**（新增两格断言）；四门禁 SYNC/SCHEMA/MIG/DOCS 全 0。

**仍没验的**：只在小程序 jsdom 与类型检查里验过，没在真机/开发者工具里看列表与详情状态头的排版；
`paymentDeadlineAt` 的服务端取值只在内存替身上验过（jOOQ 与真库仍未碰）。

### 12.8.11 议价两段窗口对当事人可见（2026-11-12）

同一个毛病在议价这条线上还有一处：V182 把「还价有效期（默认 24h）」与「卖家接受后买家下单窗口（默认 2h）」做成后台可配，
但「我的还价」页从头到尾不显示任何时间。双方都只看到"待处理/已接受"，不知道这张报价什么时候作废、接受后还剩多久下单——
逾期两边结果都是报价失效、商品回到可买。

这处**不需要动后端**：契约 `SecondhandOffer.expiresAt` 早就下发，而且语义随状态翻转——`PENDING` 时是还价有效期
（创建时刻 + `offerTtlHours`），`ACCEPTED` 时是下单截止（接受时刻 + `acceptedTtlHours`），两者都在入单那一刻算死落库，
事后改配置不回改已开报价（V182 已如此实现）。缺的只是页面把它播出来。

| 改动 | 具体 |
| --- | --- |
| 页面 | `pages-trade/offers/index.vue` 卡片新增一行时限：`PENDING` → "还价有效期至 {time}"（买卖双方都显示）、`ACCEPTED` → "须在 {time} 前下单（逾期报价失效）" |
| 边界 | `REJECTED/CANCELLED/EXPIRED/CONSUMED` 一律不播；时间已过但列表还没刷新时也不播（不给一个早已过去的倒计时，服务端刷新后会把状态翻成 `EXPIRED`）；坏时间返回空串 |
| i18n | 四语新增 `mini.offers.offerValidUntil` / `mini.offers.orderBefore` |
| 顺手修 | 页脚注释写"仅展示最近 50 条"，但 P1 那次已把 limit 提到 100——文案在四个语种里都改成 100，不然用户会以为只看到一半 |

**证据（实跑）**：`pages-trade/offers/index.spec.ts` 新增 1 条（待处理只播还价有效期、已接受只播下单截止、终态/已过点/坏时间都不播），
该文件 9→**10/10**；`apps/mini-program` `vue-tsc --noEmit` 无输出；四语 i18n 聚合 + `pnpm -C packages/i18n build` 通过；四门禁全 0。

**仍没验的**：只在 jsdom 里验过文案分支，没在真机看这一行在窄屏上的换行；服务端 `expiresAt` 的两种语义这次是靠领域代码与
`SecondhandOffer.accept(actorId, now, acceptedTtl)` 的 `with(ACCEPTED, now, now.plus(acceptedTtl), …)` 核对的，没跑真库。

**补正（2026-11-13）：两个页签是两种人称，一句话不能通用**

上表那句 `ACCEPTED` → "须在 {time} 前下单（逾期报价失效）" 只对"我的还价"（买家视角）成立。
这一页有 `MINE`（我发出的）与 `RECEIVED`（我收到的）两个页签，卖家在"收到的还价"里看到同一句，
会以为**要自己去下单**——而实际是买家要去下单、卖家什么都不用做。这是本轮审出来的一个真文案错位（不是样式问题）。

| 改动 | 具体 |
| --- | --- |
| 文案分人称 | `deadlineTextOf(offer)` 增加页签判断：`MINE`+`ACCEPTED` 用 `mini.offers.orderBefore`（"须在 {time} 前下单（逾期报价失效）"）；`RECEIVED`+`ACCEPTED` 用新键 `mini.offers.orderBeforeBuyer`（"买家须在 {time} 前下单，逾期报价自动失效"） |
| 不变的部分 | `PENDING` 两侧都播"还价有效期至 {time}"（对卖家同样成立：这是买家的报价到期）；终态、已过点、坏时间仍不播 |
| i18n | 四语新增 `mini.offers.orderBeforeBuyer`（zh-CN / zh-TW / en-US / ja-JP） |

**证据（实跑）**：`pages-trade/offers/index.spec.ts` 新增 1 条（`RECEIVED` 页签 ACCEPTED 必须出现"买家须在"、且不得出现买家视角那句的结尾
"（逾期报价失效）"），该文件 10→**11/11**；mini `vue-tsc --noEmit` 无输出；四语聚合 + build 通过。

**仍没验的**：卖家侧这次只按页签切文案，没有"卖家看到自己的报价被接受后应该做什么"的操作引导（现在卖家侧 ACCEPTED 行没有按钮）——
是否需要给卖家一个"催买家下单"或"取消接受"的入口，属产品决定，未擅自加。

### 12.8.12 兜底放款等待对卖家可见（2026-11-12）

V183 的「兜底放款等待」（默认 7 天）此前是纯内部闸：确认收货后钱还压在担保里、结算没提交成功时，系统在等待期到点后自动放款。
卖家这边只看到"待放款 + 一个放款按钮"，不知道**不点会怎样、最晚什么时候能拿到钱**——在这条线上它是最后一个"有时限但当事人看不见"的节点。

口径先定清楚，避免和到账期混为一谈：

| 概念 | 含义 | 起点 | 现值来源 |
| --- | --- | --- | --- |
| 兜底放款截止 `autoReleaseDeadlineAt` | 系统**自动放款**的最晚时刻 | `receivedAt`（确认收货时刻） | 二手设置页「节点时限」1~30 天，默认 7 |
| 到账期 `payoutHoldUntil` | 放款后**不可提现**的那段 | 实际放款时刻 | 二手设置页「到账期」0~30 天，默认 1 |

前者是"钱什么时候进卖家账户"，后者是"进账户后什么时候能提现"。两者串联，缺一个卖家都算不明白自己什么时候真拿到钱。

实现（与扫描判定**同一条条件**，少判一条就会播一个到点也不放款的时刻）：

- 读服务 `SecondhandListingReadService#autoReleaseDeadline(order)`：`COMPLETED && escrow=RELEASE_READY && settlement=NOT_SETTLED && receivedAt!=null && !refundInFlight`
  → `receivedAt + 租户配置天数`；未接线节点配置回落默认 7 天（与旧行为一致）。
- **展示口径可降级**：配置表读失败时返回空、不显示这个预计时刻，不让整个订单列表/详情 500；扫描判定仍是 fail-closed（
  `SecondhandOrderService#applyTimeout` 读失败照旧跳过本单）。这两条路刻意不同，写在这里免得以后被人"统一"掉。
- 应用服务转发 → 视图 `SecondhandOrderView.autoReleaseDeadlineAt`（末位）→ 契约 `SecondhandOrder.autoReleaseDeadlineAt` → 小程序共享函数
  `autoReleaseTextOf`：卖家「待放款」块（hint + 原放款按钮同一容器）与详情状态头各一行「最迟 {time} 系统自动放款」。
- 低代码 `LowcodeSecondhandOrder` 同批：`RawItem/ViewItem`、`visibleItems` 计算、模板行（吃 `showEscrow` 闸，和托管/到账期同一组）、
  `ds-secondhand-orders` **两份**白名单（`data-source-registry.ts` + `LowcodeSchemaPrecheck`）同时登记。

**文案上的克制**：写「最迟 …系统自动放款」而不是「将于…放款」——卖家手动点"放款"可以更早拿到钱，这句话不能读成"别点，等着就行"。

**证据（实跑）**

| 面 | 命令/文件 | 结果 |
| --- | --- | --- |
| 读服务 | `SecondhandListingReadServiceTest`（新增默认 7 天 / 租户 3 天 / 未确认不下发 / 配置读失败降级为空） | 13→**15/15** |
| 控制器 | `V2SecondhandOrderControllerTest`（在场上/缺席两断） | 73→**74/74** |
| 契约+白名单 | `packages/api-contract`（`data-source-registry.spec.ts` 七格断言） | 240→**241/241** |
| 小程序页面 | `pages-trade/secondhand-order/index.spec.ts` | 109→**110/110** |
| 低代码卡 | `LowcodeSecondhandOrder.spec.ts`（给值/缺席/坏时间/关掉资金区四断） | 7→**8/8** |
| 后端全量 | `feige-commerce` / `feige-platform` | **544/544** / **478/478** |
| 生成与类型 | `pnpm api:generate` 374.1ms、`mvn -o test-compile` BUILD SUCCESS、mini `vue-tsc` 无输出 | 通过 |
| i18n | 四语加 `mini.secondhandOrder.autoReleaseBefore`（顺手修上一轮插入留下的行尾逗号）→ 聚合 + `pnpm -C packages/i18n build` | 通过 |

**仍没验的**：只在内存替身与 jsdom 里验过；`receivedAt` 落库后的真实取值、以及"到点自动放款"这条调度在真库上的行为没实测（本机无 MySQL、Docker 不可用）。
另外这张卡片的时间行都挂在 `showTimes`/`showEscrow` 开关下，运营把资金区关掉时这些时限也不显示——这是既定设计，不是遗漏。

### 12.8.13 跑腿四个节点时限对当事人可见（2026-11-12）

这条线的最后一个"整块缺口"不在二手，而在跑腿本体：`ErrandOrder` 上有四个截止时刻，全都在超时扫描里**真的会执行**，
但**没有一处在任何视图里下发过**——骑手看不到自己几点前必须取货，逾期就是违约扣款。

| 截止 | 起点 | 到点会发生什么 | 谁最需要看到 |
| --- | --- | --- | --- |
| `acceptanceDeadlineAt` | 付款 | `ACCEPTANCE_TIMEOUT` → 单自动过期 + 全额退款 | 发布者（"再没人接就几点自动退"） |
| `pickupDeadlineAt` | 接单 | `PICKUP_TIMEOUT` → 判骑手违约（自动退款 + 违约回退） | **骑手**（唯一会被扣的时钟） |
| `deliveryDeadlineAt` | 取货 | `DELIVERY_TIMEOUT` → 进"送达超时救援队列"（不自动退款，货可能真在路上） | 骑手与发布者 |
| `postSaleDeadlineAt` | 完成 | 售后期外不再受理售后与异议 | 买卖双方 |

三个"缺席即未发生"的语义必须保住（与 `ErrandOrder` 的 accessor 注释同源）：

- 未付款 → 没有接单窗口，`acceptanceDeadlineAt` 缺席；
- 未接单 → 没有取货义务，`pickupDeadlineAt` 缺席（把 null 当到期会让全量待接单在下一轮被判违约）；
- 未取货 → 没有送达义务，`deliveryDeadlineAt` 缺席；
- 该单快照售后期为 0 / 尚未完成 → `postSaleDeadlineAt` 缺席，此时**不对外承诺任何售后时限**。

实现：`V2ErrandOrderController.ErrandOrderView` 末四位下发 → 契约 `ErrandOrder` 同四个字段 → 小程序 `pages-trade/errand-order/index.vue`
`nodeDeadlineText(item)` 按状态各播一行（`PAID` 且无骑手播接单截止、`ACCEPTED` 播取货、`PICKED_UP` 播送达、售后态播售后期）；
终态与缺席不播（`autoCompletionBlockReason` / 已过期态不播）；坏时间返回空串。

**顺手澄清一处旧结论**：平台操作策略里那枚 `errand.trade.autoCompleteHours` 确实没接线，但它**不是**跑腿自动完结的真配置——
真正生效的是 `ErrandFulfillmentPolicy.autoCompleteHours`（1–720 小时，默认 48，后台「履约参数」页可改，`ErrandOrder#autoCompleteDeadlineAt`
据此计算、小程序已有服务端时间基准倒计时）。两枚同名不同物，前者是死键，删它不会动到跑腿任何行为。

**证据（实跑）**

| 面 | 命令/文件 | 结果 |
| --- | --- | --- |
| 控制器 | `V2ErrandOrderControllerTest` 新增 1 条（四格在场 / 未付款四格缺席） | **35/35** |
| 小程序页 | `pages-trade/errand-order/index.spec.ts` 新增 2 条（四状态各播一次 / 坏时间不播） | **69/69** |
| 契约 | `packages/api-contract` 全量（schema 加四字段，`api:generate` 365.5ms） | **241/241** |
| 类型 | mini / admin `vue-tsc --noEmit` | 均无输出 |
| i18n | 四语加 `mini.errandOrder.{acceptanceDeadline,pickupDeadline,deliveryDeadline,afterSaleDeadline}` → 聚合 + build | 通过 |

**仍没验的**：只在内存替身（Mockito facts 按 accessor 名喂值）与 jsdom 里验过映射与文案；真实 `paidAt/acceptedAt/pickedUpAt`
落库后算出的具体时刻、以及四条超时扫描在真库上的行为都没实测——同前，本机无 MySQL、Docker 不可用。

### 12.8.14 同一枚"支付超时"键，两个扫描只接了一个（V186 修）

收尾可见性时顺着 `paymentWindow` 往上查，发现一处**配置不一致**，比"看不见"更糟——是"看得见也改了，但只对一半业务生效"：

| 业务 | 扫描处 | 窗口来源（V184 之前） | 后台改数字后的行为 |
| --- | --- | --- | --- |
| 二手 | `SecondhandListingReadService#dueTimeouts(PAYMENT_TIMEOUT)` | `TradeDeadlineSource`（热值） | 立即生效 |
| 跑腿 | `ErrandCompletionService#dueTimeouts(PAYMENT_TIMEOUT)` | 启动期 `CommercePolicy` 快照 | **不生效**（仍是进程启动那一刻的 30 分钟） |

两处读的是**同一个后台键** `commerce.trade.paymentWindowMinutes`，所以运营在管理端把 30 分钟改成 10 分钟后：
二手单 10 分钟被关，跑腿 UNPAID 单还是 30 分钟；反过来把窗口设成 0（不自动关单），二手不再关单、跑腿照旧 30 分钟关。
而且两边都不报错，谁也不会发现——典型的"配置被读了两遍、只热了一半"。

修法（不新增键、不新增表）：

1. `ErrandServiceSupport` 增可空后置注入 `volatile TradeDeadlineSource tradeDeadlines`，`ErrandApplicationService#setTradeDeadlines` 转发；
2. `ErrandCompletionService` 新增 `paymentWindow()`：**未接线（`null`）才回落** `CommercePolicy` 静态值；接线后一律读热值，
   `Optional.empty()` = 后台设成"不自动关单"→ 该轮扫描直接空页（**不兜底成默认值**）；
3. `applyTimeout(PAYMENT_TIMEOUT)` 的第二道闸也改成同一个 `paymentWindow()`，避免"扫描没给任务、直连 apply 却按静态值关单"；
4. `V2CommerceConfiguration` 把原来内联在 `trades` 里的匿名 `TradeDeadlineSource` 抽成 `tradeDeadlines(forumSettings)` 私有方法，
   **二手与跑腿各拿一个实例**（同一口径、各自热读），跑腿 Bean 里显式 `setTradeDeadlines(...)`。

口径与二手完全对齐：**0 = 不自动关单，不给客户端播一个到点也不会发生任何事的截止**。

**顺手把对面那处不对称也补了**（同一枚窗口，二手有 `paymentDeadlineAt`、跑腿此前一格都没有）：

- `ErrandApplicationService#paymentDeadline(order)`：只在 `UNPAID` 且 `createdAt` 非空时给值，**读侧与扫描同源**
  （未接线走静态、热值为空返回空）；
- `ErrandOrderView.paymentDeadlineAt` 下发 → 契约 `ErrandOrder.paymentDeadlineAt` → 小程序 `nodeDeadlineText` 增加一条 `UNPAID` 分支：
  「请于 {time} 前完成支付（逾期订单自动关闭）」，四语 i18n；
- 于是跑腿五个节点（付款/接单/取货/送达/售后期）与二手三节点（付款/发货/兜底放款）**全部对当事人可见**。

**证据（实跑）**

| 面 | 用例 | 结果 |
| --- | --- | --- |
| 热值生效 | `ErrandSettlementIdempotencyTest#paymentTimeoutFollowsHotWindow`：热值 10 分钟、第 15 分钟应到期，deadline = `createdAt + 10m`，读侧 `paymentDeadline` 同值，apply 后 `CANCELLED/EXPIRED_NO_PAYMENT` | 通过 |
| 关窗不兜底 | `#paymentTimeoutClosedMeansNoAutoClose`：热值 empty、推进 3 小时后扫描仍空、读侧也返回空、单子留在 `UNPAID` | 通过 |
| 控制器 | `V2ErrandOrderControllerTest#errandPaymentDeadlineProjection`：给了就下发 / 关窗不下发 | **36/36**（35→36） |
| 页面 | `pages-trade/errand-order/index.spec.ts` 新增「待付款播付款截止、无截止不播」 | **70/70**（69→70） |
| 回归 | `feige-commerce` 全量（静态回落下原有超时用例行为不变） | **546/546** |
| 契约 | `packages/api-contract` 全量 + `api:generate` 365.4ms | **241/241** |
| 类型 | mini `vue-tsc --noEmit` | 无输出 |

**仍没验的**：生产装配的真实效果（`forumSettings.current()` 热读与 `TradeDeadlinePolicy` 换算）只有静态调用链与单测替身，
没有在真实管理端改键后观察跑腿单被关的时刻；本机无 MySQL / Docker，扫描类 SQL 谓词同样未碰真库；页面只在 jsdom 里验过文案计数。

### 12.8.15 修 V186 时漏掉的那一半：二手侧 apply 仍按静态 30 分钟判（2026-11-13）

V186 修完跑腿侧后，顺着"扫描热、apply 冷"这条线把二手侧 `applyTimeoutInTx` 也逐分支看了一遍，发现**同一个毛病在二手这边仍有一处**：

| 分支 | 扫描给的 `task.deadline` | apply 用的窗口 | 后台改成 10 分钟后的实际关单时刻 |
| --- | --- | --- | --- |
| `PAYMENT_TIMEOUT` | `createdAt + 热值` | **`policy.timeouts()` 静态 30 分钟**（完全不看 `task.deadline`） | 表面 10 分钟被挑出，**实际 30 分钟才关** |
| `SHIPMENT_OVERDUE` | `paidAt + 热值` | `task.deadline` 优先、静态回落 | 10 分钟（正确） |
| `AUTO_CONFIRM` | `shippedAt + 热值` | 同上 | 正确 |

也就是说：二手**页面播 10 分钟、真正关单 30 分钟**，而跑腿侧 V186 之后是 10 分钟——两边又对不上了，只是方向相反。
这条最阴的地方是**扫描确实把单挑出来了**，调度器每轮都拿到任务，只是 apply 静默返回 `Optional.empty()`，
日志里既没有异常也没有"跳过原因"，看起来一切正常。

修法（与同文件另两个分支对齐，不新增字段、不新增接线）：

```java
case PAYMENT_TIMEOUT -> order.orderState().awaitingPayment()
        && (task.deadline() == null
        ? timeouts.paymentExpired(order.createdAt(), time)   // 只给历史任务/无热值上下文兜底
        : !time.now().isBefore(task.deadline()))
        ? Optional.of(closeTimeout(order, system, traceId)) : Optional.empty();
```

**证据（实跑）**

| 面 | 用例 | 结果 |
| --- | --- | --- |
| 热值即关 | `SecondhandStateMachineTest#paymentTimeoutHonoursScanDeadline`：下单后推进 12 分钟（过热值 10、未到静态 30），任务 `deadline = createdAt + 10m`，apply 必须关单到 `CLOSED` | 通过（旧代码此处 `empty`，用例会先红） |
| 静态回落仍保留 | 同一用例第二段：任务 `deadline = null` 时仍走静态 30 分钟，此刻未到不得关单 | 通过 |
| 回归 | `SecondhandStateMachineTest` **35/35**（34→35）；`feige-commerce` 全量 **548/548**（547→548） | BUILD SUCCESS |
| 控制器 | `V2SecondhandOrderControllerTest` + `V2ErrandOrderControllerTest` 定向 **110/110**（74 + 36） | BUILD SUCCESS |

**教训（写进本轮结论）**：V186 的结论是"同一枚键被两个扫描读了两遍、只热了一半"，其实更准确的描述是
**"同一枚键在四个地方各读一次：两个扫描 + 两个 apply"**，修的时候只对齐了跑腿那两处。
以后凡是"配置键 → 扫描 → apply"的三段结构，改一处必须把三段一起对齐，否则就是"页面一个数、库里另一个数"。

**仍没验的**：真实调度周期下改键的生效时延（依赖 `dueTimeouts` 的 SQL 谓词与调度间隔），本机无 MySQL 无法验证。

**端到端补证（同日追加）**：只测"扫描"和"apply"两端各自的分支还不够——中间那根线断掉时两边都能绿。所以补了一条把三段连起来的用例：

`SecondhandStateMachineTest#paymentTimeoutHotWindowEndToEnd`：`service.setTradeDeadlines(...)` 只接 `paymentWindow = 10 分钟`（发货/自动确认故意不接，证明各自独立热读而非一个总开关）→
第 9 分钟扫描**不得**出任务 → 第 11 分钟扫描出 1 条，且任务 `deadline` **必须是 `createdAt + 10m`**（不是静态 30 分钟）→ 拿这条任务 `applyTimeout` **必须真关单到 `CLOSED`**。

这一条同时钉住三件事：热值真进了扫描谓词、任务截止真按热值算、"扫描→apply"之间的口径没有再次分叉。
`SecondhandStateMachineTest` 35→**36/36**，`feige-commerce` 548→**549/549**。

### 12.9 二手节点时限配置地图（谁在哪、默认多少、范围多少）

owner 的口径是"节点什么都可以自己设置"。下面是**已经可配**的全表（截至 2026-11-14：含 V184 支付超时、V187 退款审核、V188 评价窗口）；写"固定"的都在代码里，且都给了为什么不能配。

| 节点 | 起算 | 默认 | 配置入口 | 范围 | 备注 |
| --- | --- | --- | --- | --- | --- |
| 待支付关单 | 下单 | 30 分钟 | 平台开关页（V184） | 5~1440 分钟 | 0 语义是"永不关单"，下界拦在 5；截止时刻已对买家可见（§12.8.10） |
| 库存预占 | 下单 | 15 分钟 | **固定**（`CommercePolicy.reservationWindow`） | — | 抢占在售位的技术保护窗，不是业务节点；放开会让超卖窗口变长 |
| 还价有效期 | 出价 | 24 小时 | 二手设置页（V182） | 1~72 小时 | 只影响之后新出的价；截止时刻已对双方可见（§12.8.11） |
| 接受后下单 | 卖家接受 | 2 小时 | 二手设置页（V182） | 1~24 小时 | 同上，不回改已接受的；截止时刻已对买家可见（§12.8.11） |
| 卖家发货 | 付款 | 72 小时 | 平台开关页 | 0~720 小时 | 0=不自动关单；截止时刻已对卖家可见（§12.8.10） |
| 买家自动确认收货 | 发货 | 240 小时（10 天，2026-11-14 由 168h 上调） | 平台开关页 | 0~8760 小时 | 0=不自动；截止时刻已对当事人可见 |
| 兜底放款等待 | 签收 | 7 天 | 二手设置页（V183） | 1~30 天 | 结算卡住时的人工兜底闸，不是到账期；兜底放款截止已对卖家可见（§12.8.12） |
| 到账期 / 售后冻结 | 确认收货 | 1 天 | 二手设置页（V173） | 0~30 天 | 0=确认收货即放款可提现 |
| 仲裁举证 | 立案 | 48 小时 | 二手设置页（V183） | 1~168 小时 | 立案那一刻算死，改数字不回改已开案件 |
| 退款自动审核 | 买家申请退款 | 120 分钟（2026-11-14 由 10 分钟上调） | 平台开关页（V187） | 0~2880 分钟 | 0=不自动通过，只作用于未发货单；与结算重投间隔已解耦 |
| 二手评价窗口 | 订单完结（`completed_at`） | 15 天 | 平台开关页（V188） | 0~90 天 | **唯一一枚 0=不设限**的时限键；截止时刻已对当事人可见 |
| 二手留言冷却 / 日限 | 发言 | 30 秒 / 50 条 | 平台开关页 | 0~3600 秒 / 0~2000 条 | 0=不限制 |
| 二手 IM 保留 | 会话 | 30 天 | 二手全局设置 | 1~365 天 | — |

**刻意不做成"节点"的**：
- **完结后评价窗口**：二手评价目前没有窗口，完结后随时可评。这不是"写死"，是根本没有这个节点；要不要加（例如 15/30 天）
  属于产品规则变更，等 owner 拍板，不擅自加一个会让人"过期打不了分"的限制。
- **卖家确认收款 / 卖家单方确认档 / 完结异议窗口 / 提现周期**：键与换算都在，但状态机里没有对应节点（纯撮合模式下买家确认收货
  即成交、钱进卖家账户冻结，不存在"卖家点头"这一环），所以不暴露到后台页。
- **退货物流**：owner 明确不做（只撮合、不做电商级退货）。

### 12.10 行业口径对照：确认期 / 发货期 / 到账期（2026-11-13 复核）

前几轮一直把"到账期默认 1 天 vs 行业 3/15 天"当成待拍板项，但**行业那 3/15 天其实不是默认冻结期**。这轮取原文核对，把结论改正，
顺便把另外两格（发货期、确认期）与行业对齐，一起给 owner 拍板。

**取数口径**：只用平台官方/帮助页原文，不引用二手转述；逐字摘一句，不改写。

| 环节 | 我们现在 | 行业原文 | 出处 |
| --- | --- | --- | --- |
| 买家确认收货 | 发货后 **168 小时（7 天）**自动确认（0~8760 可配） | 「卖家发货后长时间未收到商品，且即将自动确认收货…**卖家点击发货后十天**买家仍不确认收货，系统会自动确认收货」 | 转转常见问题 `http://m.zhuanzhuan.com/platform/zzapppages/zzothers/question.html?bangbangMAppVersion=1.6.5&isReplaced=1` |
| 同上（担保交易侧） | — | 「付款后，有 **3-30 天**时间来根据收到的货是否有问题，来确认要不要付钱」「担保交易：付款后，您有 **10 天左右**的时间来确认付款」 | 支付宝担保交易说明 `https://110.alipay.com/sc/study/transactionSecurity01.htm` |
| 卖家发货 | 付款后 **72 小时**（0~720 可配，0=不自动关单） | 「如果卖家**未发货**，**48 小时内**将会给你自动退款」 | 同上（转转常见问题） |
| 到账期 / 资金冻结 | 确认收货后 **1 天**无条件冻结，期内可退、期后只调解（0~30 可配） | 「如订单存在物流信息异常、提前确认收货等交易风险…闲鱼平台会对此类订单采取交易资金**临时冻结 3 天或 15 天**，资金将在卖家支付宝中变为**不可用余额**，到期后自动解除」 | 闲鱼交易资金冻结申诉 `https://cschannel.alipay.com/mobile/helpDetail.htm?help_id=201602707723` |
| 待支付关单 | 下单后 **30 分钟**（5~1440 可配） | 无官方原文可引（各平台普遍 15~30 分钟，属行业惯例，**不作为证据**） | — |

**修正结论（重要）**：闲鱼的 3 天 / 15 天是**风险单定向冻结**（触发条件是"物流异常、提前确认收货"），普通单并不冻。
所以我们"确认收货即无条件冻 1 天"并不激进，反而比闲鱼默认更保守（闲鱼非风险单冻 0 天）。
**不建议把默认从 1 天抬到 3 天**——那会让每一笔正常交易的卖家都晚两天拿到钱，而我们并没有按风险分级的冻结能力来对冲这个代价。

**真正与行业有差的两格**（这才是要拍板的）：

| # | 现状 | 行业 | 差异对谁不利 | 建议 |
| --- | --- | --- | --- | --- |
| 1 | 买家自动确认 7 天 | 转转/闲鱼 10 天 | **对买家**：买家只有 7 天验货期，钱就动了；期后只能调解，不能强制退 | 默认提到 **240 小时（10 天）**，与主流一致；嫌周转慢的租户可自己调回 7 天 |
| 2 | 卖家发货 72 小时 | 转转 48 小时未发货自动退款 | **对买家**：多等一天才知道卖家不发 | 默认提到 **48 小时**，与"未发货 48 小时自动退款"的行业承诺对齐；当面交易多的校园可保留 72 小时 |

**改动成本**：两格都是平台开关页的运行时键（`commerce.trade.buyerAutoConfirmHours` / `commerce.trade.shipDeadlineHours`），
改默认值只影响**没有显式配置过的租户**，且只影响**改动之后**新发货 / 新付款的单；不需要迁移、不需要回填、不碰历史单。

**这轮怎么定的**：owner 2026-11-14 拍板"你时间你就可以设好，但是后面我可以自己修改自定义就好了"——于是把**买家自动确认**从 168h 上调到 **240h（10 天，对齐行业）**，两个都是后台键，可随时改回。**发货时限仍保持 72h、到账期仍保持 1 天**：前者与"48h 未发货自动退款"的行业承诺只差一天，改它会立刻改变卖家体验；后者 owner 已明确"1 天"。

**影响面**：改默认值只影响**没有显式配置过的租户/键**，且只影响**改动之后**新发货/新申请的单；已在途单按原起算点用新窗口重算（§12.18.2 的组级警示就是讲这件事），不需要迁移、不回填、不碰历史单。

到账期那格另有钉住用例（`SecondhandPayoutHoldServiceTest#defaultsArePinnedUntilProductSignOff`：`DEFAULT_DAYS=1`、`MAX_DAYS=30`），避免以后"顺手改个数字"。


**证据（实跑）**

| 面 | 用例 | 结果 |
| --- | --- | --- |
| 默认值钉住 | `SecondhandPayoutHoldServiceTest#defaultsArePinnedUntilProductSignOff`：`DEFAULT_DAYS=1`、`MAX_DAYS=30`，注释写"改动必须走产品拍板" | 通过 |
| 回归 | `feige-commerce` 全量 | **547/547**（546→547） |

### 12.11 跑腿运营参数配置地图（19 项，逐项确认有消费方）

二手侧上轮抓到 6 个"注册表有、状态机没人读"的死键（`confirmMode` / `sellerAutoConfirmHours` / `disputeWindowDays` /
`payoutCycleDays` / `errand.trade.confirmMode` / `errand.trade.autoCompleteHours`）。这轮把跑腿侧同样的怀疑逐个查了一遍，
结论相反：**跑腿这 19 项全部有真实消费方，一个死键都没有**。

| 参数 | 默认 | 范围 | 谁真的读它 | 生效时点 |
| --- | --- | --- | --- | --- |
| `acceptWindowMinutes` | 120 | 30~2880 | `ErrandCompletionService#dueTimeouts(ACCEPTANCE_TIMEOUT)` 按订单快照谓词 | 下单冻结 |
| `pickupWindowMinutes` | 120 | 15~2880 | 同上（`PICKUP_TIMEOUT`，逾期判骑手违约） | 下单冻结 |
| `deliveryWindowMinutes` | 240 | 30~5760 | 同上（`DELIVERY_TIMEOUT`，进救援队列） | 下单冻结 |
| `platformCommissionBps` | 300 | 0~1000 | 结算拆分（平台抽成比例） | 下单冻结 |
| `riderDefaultBps` + `riderDefaultEnabled` | 100 / true | 0~1000 | 违约扣款；`effectiveRiderDefaultBps()` 把"关闭"冻成 0 | 下单冻结 |
| `riderDailyQuota` | 20 | 1~100 | `JooqRiderEligibility` 接单资格（当日单量） | 实时 |
| `riderMaxDistanceMeters` | 5000 | 100~50000 | `JooqRiderEligibility` 接单资格（距离） | 实时 |
| `receiptCodeLockMinutes` | 30 | 5~240 | `ErrandReceiptCodeService` 错码锁定 | 实时 |
| `receiptRegenerateCooldownSeconds` | 120 | 30~3600 | `ErrandReceiptCodeService` 重生成冷却 | 实时 |
| `locationStaleMinutes` | 3 | 1~30 | `ErrandLocationService` 定位失联判定 | 实时 |
| `locationJumpMeters` | 150 | 50~1000 | `ErrandLocationService` 跳点判定 | 实时 |
| `urgeMaxPerOrder` | 0（不限） | 0~20 | `ErrandUrgeService` 每单催单上限 | 实时 |
| `itemValueCeilingMinor` | 500000（¥5000） | 0~¥10000 | 下单时价值声明校验 | 实时 |
| `phoneVisibleMinutes` | 30 | 0~1440 | 完成后手机号窗口落库 | 下单冻结 |
| `autoCompleteHours` | 48 | 1~720 | 自动完结扫描（`CONFIRMATION_TIMEOUT` 读订单 `autoCompleteDeadlineAt`） | 下单冻结 |
| `receiptCodeMaxAttempts` | 5 | 3~10 | 收货码错误次数上限 | 下单冻结 |
| `evidenceRetentionDays` | 180 | ≥ 售后/仲裁窗口 | 证据保留 | 下单冻结 |
| `postSaleWindowDays` | 7 | 0~30 | 售后期截止（`postSaleDeadlineAt`）与售后受理 | 下单冻结 |
| 支付超时窗口 | 30 分钟 | 5~1440 | **不在跑腿快照里**，与二手共用平台键热值（V186，§12.8.14） | 实时 |

**"下单冻结"这一列值得单独说**：以上 11 项进订单快照后，后台改数字**只影响新单**，存量单读回自己的旧值——
这是 V147 定的语义，不是 bug。管理端「履约参数」页现在只显示一行生效值摘要，没有这句话，
管理员很容易以为改完所有在途单立刻变（上轮就想补提示，但 `views/errand/settings.vue` 正被另一路改着，没动）。

**"默认"这一列要说清口径**：跑腿**没有运行时兜底默认**——`POST /errand/orders` 取的是「本校已发布策略」，
没有发布行直接 `503 CAPABILITY_NOT_CONFIGURED`（"本校尚未发布跑腿履约策略，暂不能发单"）。
所以上表的默认值有且只有两个来源：① 管理端新配置表单的初始值；② 存量订单/存量配置行按 `ErrandOperationSettings.DEFAULTS` 回填。
看到"默认 120 分钟"不等于"没配也会按 120 分钟跑"，没配是发不出单的——这一点与二手侧（没配就按平台键默认值跑）是两套语义，
排障时最容易搞混。

### 12.12 staging 验收清单：时限可配 + 可见性（**本轮未执行**）

这套改动全部只在单测、jsdom、类型检查和内存替身上验过；扫描类 SQL 谓词、`secondhand_trade_node_setting` 建表与读写、
冻结/解冻任务的真库行为都**没碰真库**（本机无 MySQL、Docker daemon 不可用）。部署到 staging 后按下列十条逐条过，
每条都给"怎么造、看什么、什么算通过"：

| # | 造法 | 看什么 | 通过标准 |
| --- | --- | --- | --- |
| A | 平台开关页把支付超时 30 分钟改 **10 分钟**；二手下单不付款；另发一笔跑腿单也不付款 | 订单接口的 `paymentDeadlineAt`；10 分钟后的表/状态 | 两边都 = `createdAt + 10m`；到点都 `CANCELLED / EXPIRED_NO_PAYMENT`（跑腿这条正是 V186 修的不一致） |
| B | 同上，但把支付超时设 **0** | 订单接口；40 分钟后状态 | `paymentDeadlineAt` 字段**不出现**；单子仍是待付款/UNPAID；小程序不播倒计时 |
| C | 发货期限改 **48h**，二手付款后不发货 | `shipmentDeadlineAt`；到点后 | = `paidAt + 48h`；到点关单（或按 0=不自动的口径确认不关） |
| D | 买家自动确认改 **240h**，发货 | `autoConfirmDeadlineAt`；小程序倒计时 | = `shippedAt + 240h`，两端一致，时区不飘 |
| E | 到账期改 **3 天**，走完确认收货 | `payoutHoldUntil`；提现可用额 | = `confirmedAt + 3d`；期内提现被拦，到期解冻任务放行 |
| F | 节点时限页把兜底放款改 **3 天**、举证改 **24h**；先用旧值开一单 | 新单与旧单分别的截止 | 新单按新值，旧单**不回改**（这是"只影响新单"的关键验证） |
| G | 跑腿跑完一条链：发布→付款→接单→取货→送达 | 小程序订单页五行时限 | 付款/接单/取货/送达/售后期各在对应状态播一次，跨状态不串播 |
| H | 上面任一单，把某格改成 `not-a-date`（或直接改库） | 页面 | 不出现 `Invalid Date`，整行不显示，**不兜默认倒计时** |
| I | 跑腿 UNPAID 单把支付超时改 10 分钟 | 小程序待付款卡 | 「请于 … 前完成支付（逾期订单自动关闭）」，到点后单消失/变过期 |
| J | 同时开两个租户，A 租户改数字 | B 租户的单 | B 完全不受影响（租户隔离） |

**执行前提**：`EVENTS_TRANSPORT=rabbit`（缺省 memory 会让通知静默丢失）、管理端有 `SECONDHAND_SETTINGS_UPDATE` 权限、
PUT `/api/v2/admin/secondhand/trade-nodes` 必须带 `Idempotency-Key`。

**本地已经能覆盖的部分（已有用例，不必等到 staging）**

| 清单项 | 本地证据 |
| --- | --- |
| A 的"改短就按短窗口关" | 二手 `paymentTimeoutHotWindowEndToEnd`（键→扫描→apply 三段相连）；跑腿 `paymentTimeoutFollowsHotWindow`（扫描→deadline→读侧→apply 四段相连，且含"9 分钟不得提前关"） |
| B 的"关窗不兜底" | 跑腿 `paymentTimeoutClosedMeansNoAutoClose`（推进 3 小时扫描仍空、读侧也空）；二手 `SecondhandListingReadServiceTest` 对应分支 |
| C/D 的截止算法 | `TradeDeadlinePolicyTest#defaults`、`SecondhandListingReadServiceTest` 的发货/自动确认分支 |
| F 的"旧单不回改" | 议价/节点时限均在创建或立案那一刻算死（`SecondhandOffer.accept`、`ArbitrationCase.file`） |
| H 的"坏时间不播" | `pages-trade/*` 三个页面的 spec 都有 `not-a-date` 用例 |

**只能到 staging 才能验的**：真实调度间隔带来的生效时延、真库 SQL 谓词（`findAwaitingPaymentBefore` 等）、
真实管理端改键后 `ForumSettingsService` 的热读、小程序真机排版、跨租户隔离。

**若某条失败，先查这三处**：① 扫描是否真在跑（`dueTimeouts` 有任务但 `applyTimeout` 空 → 第二道闸口径不一致）；
② `TradeDeadlineSource` 是否只接了一半（V186 的成因）；③ 页面字段是否在白名单（`LowcodeSchemaPrecheck` + `data-source-registry.ts` 两份都要有）。

### 12.13 收尾核对：四个"当事人是否看见"的边角（2026-11-13，逐条查过）

主线（后台可配 + 当事人可见）收在这里，下面四条是本轮把"还有人没看见吗"又走了一遍的结果，
**四条全部已满足，无需改动**，记下来是为了下次不重复怀疑：

| 边角 | 谁被约束 | 查法 | 结论 |
| --- | --- | --- | --- |
| 仲裁举证截止 | 买卖双方 + 仲裁员 | 管理端 `views/secondhand/disputes.vue` 表头 `colEvidenceDeadline` 取值 `evidenceDeadline`；小程序契约同字段 | **都可见**，无需改 |
| 举证窗口按谁的值算 | 卖方/买方（立案那一刻） | `SecondhandArbitrationService#fileArbitrationInTx`：`policy.timeouts().withEvidenceWindow(evidenceWindow(order.tenantId()))` → `ArbitrationCase.file(...)` 算死落库 | **立案按本租户热值算死**，后台改数字不回改已开案件（与 §12.8.11 议价同一语义） |
| 骑手侧的接单/取货/送达截止 | 骑手（超时要扣违约） | 骑手与下单人**共用一个页面** `pages-trade/errand-order/index.vue`（`roleFor()` 区分角色），时限行在列表项内、与角色无关 | **骑手同样看见**，且数据同源同一份快照 |
| apply 侧 `deadline == null` 的静态回落 | 运维排障 | 全仓 `new TimeoutTask(...)` 只出现在测试里；生产唯一构造点是 `ErrandCompletionService` / `SecondhandListingReadService` 的 `toTasks`，且 `deadline` 为空的条目被直接丢弃 | **静态回落分支生产不可达**，只服务历史任务与单测；留着是防御，不是活路径 |

**这条重要**：第 4 行说明 §12.8.15 的修法方向是对的（"有 deadline 就认它"），但也说明—
**真正的风险从来不是"回落分支被走到"，而是"主路径根本没读热值"**（V186 与 §12.8.15 都是后者）。

**因此扫描/apply 的四段对齐检查现在可以宣告完成**：二手 `PAYMENT_TIMEOUT`/`SHIPMENT_OVERDUE`/`AUTO_CONFIRM` 均"deadline 优先"，
跑腿 `PAYMENT_TIMEOUT` 走 `paymentWindow()` 热值，兜底放款按订单租户 `releaseGrace(tenantId)` 精判，举证按立案租户算死。

### 12.14 六个"有键没人读"的配置：不删，改成说真话（2026-11-13）

收尾时把这批"注册表有、状态机不读、页面不暴露"的键逐个取证，结论是**保留但不装作能用**。

> **本章结论已于 2026-11-14 作废**：六个键全部删除，见 §12.21。下表保留为当时的取证记录，不再代表现状。

| 键 | 默认 | 谁在读 | 交易域读不读 | 管理端暴露 | 处置 |
| --- | --- | --- | --- | --- | --- |
| `commerce.trade.confirmMode` | 0 | 只有 `TradeDeadlinePolicy`（platform）+ 测试 | 不读：纯撮合下买家确认收货即成交，没有"卖家确认收款"节点 | 不暴露（`switches.vue` 有注释、`switches.spec.ts` 断言不在列表里） | 保留 + 代码注明未接线 |
| `commerce.trade.sellerAutoConfirmHours` | 72 | 同上 | 同上 | 不暴露 | 同上 |
| `commerce.trade.disputeWindowDays` | 7 | 同上 | 不读：V179 后到账期内按售后投诉、期外按调解申请，立案不被窗口拦 | 不暴露 | 同上（要不要加闸是规则变更，等拍板） |
| `errand.trade.autoCompleteHours` | 24 | 同上 | 不读：跑腿自动完结真配置是 `ErrandFulfillmentPolicy.autoCompleteHours`（1~720，默认 48） | 不暴露（后台"履约参数"页暴露的是后者） | 同上 |
| `errand.trade.confirmMode` | 0 | 同上 | 不读：跑腿完结只有用户确认/自动完结，没有"骑手确认" | 不暴露 | 同上 |
| `money.payoutCycleDays` | 0 | 同上 | 不读：交易款可提现时点由"到账期"决定，退款/赔付即时入账 | 不暴露 | 同上 |

**为什么不删**：删一个键要同时改注册表常量、`TradeDeadlinePolicy` 访问器与其 8 条测试、管理端 `switches.spec.ts` 的"必须在场清单"，
而生产库可能已存有这些键的历史值（删键不会删值，但会让"导出旧设置再导入"报未知键）。收益是"少几个常量"，风险是跨模块改动 + 历史设置兼容，
**不划算**。真正要防的是"文档说它能用、实际没人读"——这轮改的就是这件事：给六个常量补上"当前未接线 + 为什么 + 真要启用需先补哪个节点"。

**这六个键之外的对照**：跑腿 19 项运营参数**没有一个是这种状态**（§12.11 逐项核过）。所以"二手侧有 6 个、跑腿侧 0 个"本身就是个有用的信号——
不是跑腿配得更干净，而是二手这条线是"先建了全套键、再逐步收窄到纯撮合"，收窄时没回头清键。

**证据**：改的是 Javadoc（纯注释），`feige-platform` 全量 **478/478**、BUILD SUCCESS；管理端 `switches.spec.ts` 的"这些键不得出现"断言本来就在，无需新增。

**同轮加的门禁**：`scripts/v2/check-setting-consumers.mjs` 把这件事变成机器可查——扫 `ForumSettingRegistry` 的 54 个键，
逐个反查生产代码（排除测试、排除只做换算的 `TradeDeadlinePolicy`）里有没有引用；没有的必须在 `ALLOWED_UNWIRED` 里写原因。

- 当前实跑：**54 个键 / 48 个有生产消费方 / 6 个白名单**（就是上表那六个），退出码 0；
- `--selftest` 会塞一个合成死键，必须被拦下（实跑拦下，退出码 0）；
- 为什么不用"适配器读过就算接线"：那等于让适配器给任何死键背书。只有适配器的取值方法**真被业务侧调用**才算，
  所以脚本里另有一张 `ADAPTER_BRIDGES`（`buyerAutoConfirmWindow` / `shipmentWindow` / `paymentWindow`），
  这也是本轮发现的一处误报来源：`commerce.trade.buyerAutoConfirmHours` 一开始被误判成死键。
- 已登记到 `AGENTS.md` 的 V2 门禁清单。

### 12.15 时限两段对齐门禁（`check-deadline-honouring.mjs`，2026-11-13）

上一条门禁只回答"键有没有人读"，答不了"读了但扫得和判得不是同一个数"——V186 与 §12.8.15 恰好都是后者：
扫描读热值、apply 读启动期静态常量，两边单测都绿，中间那根线断了没人测。所以再加一条查**代码结构**的门禁。

**检查 A：apply 侧每个超时分支的时间来源必须与扫描同源。**
定位 `switch (task.kind())`，逐分支判定时间来源，只接受三种：

| 来源 | 形态 | 谁在用 |
| --- | --- | --- |
| `task.deadline()` | 扫描算好的截止时刻 | 二手 `PAYMENT_TIMEOUT` / `SHIPMENT_OVERDUE` / `AUTO_CONFIRM` |
| 订单落库时限 | `order.acceptanceDeadline()` / `pickupDeadline()` / `deliveryDeadline()` / `autoCompleteDeadlineAt()` | 跑腿接单/取货/送达/确认超时 |
| 热配置重算 | `paymentWindow()` / `releaseGrace(...)` / facility policy | 跑腿 `PAYMENT_TIMEOUT`、二手 `AUTO_RELEASE` |

只有"自己按启动期静态常量重算一遍"算违规。两个状态驱动分支登记为例外（`REFUND_AUTO_APPROVAL`：判 `refundApprovable()` 与是否已发货；
`SETTLEMENT_SUBMIT`：判结算态与退款在途，幂等键驱动），理由写在脚本里，不是默默跳过。

**检查 B：三个窗口在业务侧真的有人读。** `TradeDeadlineSource` 的 `paymentWindow` / `shipmentWindow` / `buyerAutoConfirmWindow`
在 `feige-commerce` 生产代码里各有调用点（实跑：3 / 1 / 1 处），否则"热配置"这条链是断的。

**这轮把门禁自己的三个坑踩明白了，都是"虚假通过"方向：**

1. **按 `case TimeoutKind.X:` 切分支 → 0 个分支**。Java 表达式式 switch 写的是裸常量名（`case PAYMENT_TIMEOUT ->`），
   第一版报告"apply 分支全部认 deadline"其实是**一个分支都没检查**。改成从 `enum TimeoutKind` 动态收集常量名才对齐。
   教训：门禁输出的"通过"必须能对上它实际检查了多少个对象——所以现在打印逐个分支的来源。
2. **只认 `task.deadline()` 会误报一大片**。跑腿不认 `task.deadline()`，它认**落库到订单上的时限字段**——
   这是更好的设计（改配置不回溯已下单的截止时刻）。判据因此改成"必须来自共享源"而不是"必须长成某个样子"。
3. **委派型分支要往下跟一层**。`case CONFIRMATION_TIMEOUT -> attemptAutoCompletion(task, traceId)` 分支体只有一句调用，
   真正的时间比较在被调用方法里；不跟这一层，`CONFIRMATION_TIMEOUT` 就被误报成违规。

**实跑**：apply 侧 12 个分支，8 个经共享源判定、4 个（2 类×2 处）登记例外，0 违规；三个窗口都有调用点；退出码 0。
`--selftest` 塞一个"只读静态常量"的分支，必须被拦下（实跑拦下，退出码 0）。

### 12.16 兜底放款"两段一致"行为用例（2026-11-13）

门禁查的是代码结构，查不出**两套算法各自正确、合起来错位**。兜底放款正是两套算法：

- 扫描侧（`SecondhandListingReadService` 的 `AUTO_RELEASE` 分支）：跨租户一条 SQL 拿不到租户配置，所以候选窗取 `MIN_AUTO_RELEASE_GRACE_DAYS = 1` 天的**超集**，
  进来后按订单租户的 `releaseGrace(tenantId)` 算 deadline，把未到期的丢回候选池；
- apply 侧（`SecondhandOrderService` 的 `AUTO_RELEASE` 分支）：`!now.isBefore(receivedAt.plus(releaseGrace(tenantId)))` 第二道闸。

两处都有各自用例（扫描侧测过 1 天/30 天租户/未接线 7 天，apply 侧测过 10 天/未接线 7 天），
但**没有任何一条用例把它们绑在同一个断言上**——若某天把候选窗从 MIN 改成 MAX，或只有一侧改了口径，两侧测试都还是绿的。

新增 `SecondhandStateMachineTest#autoReleaseScanAndApplyAgreeOnEveryTenantWindow`：租户配 **1 / 7 / 30 天** 各跑一遍，每遍四个断言：

1. 「到点前 1 小时」扫描**不得**把该单挑进队列（超集窗也不能提前入选）；
2. 「到点前 1 小时」即便喂给 apply 一条 deadline 还在未来的陈旧任务，apply **必须空返回**（第二道闸独立成立）；
3. 「到点那一刻」扫描必须挑出该单，且 `task.deadline() == receivedAt + 配置天数`——不是平台默认 7 天、不是候选窗 1 天；
4. 扫描挑出的这条任务交给 apply，**必须真的放行**，订单落到 `SETTLEMENT_REQUESTED`。

第 3、4 条是这条用例的全部价值：它要求"扫描算的数"与"apply 判的数"是同一个数。三个天数覆盖了最小值、默认值、最大值——
候选窗取 MAX 会在 1 天那组立刻红，候选窗不取超集会在 30 天那组红，apply 回落平台默认会在 7 天组之外的两组红。

**实跑**：`SecondhandStateMachineTest` 36→**37/37**；`feige-commerce` 549→**550/550**，BUILD SUCCESS。

### 12.17 最后一块固定窗口：退款自动审核 10 分钟（2026-11-13 核实，待拍板）

按"还有哪个节点时限是硬常量"复核一圈，只剩这一格：**买家申请退款后，卖家 10 分钟内不处理，系统自动通过并退款**。
（本节是 2026-11-13 的现状记录；2026-11-14 已在 §12.18 拆键、默认上调到 120 分钟，不要拿本节当现行口径。）

- 来源：`CommerceConfiguration.productionDefaults(...)` 的 `settlementRetryDelay = Duration.ofMinutes(10)`，
  扫描 `REFUND_AUTO_APPROVAL` 取 `now - settlementRetryDelay`；测试里也一直是 10 分钟（`SecondhandRefundNegotiationTest` 5 分钟不触发、+11 分钟触发）。
- **它是一枚常量管两件事**：既是退款自动审核窗口，又是**结算命令重投间隔**（`SETTLEMENT_SUBMIT`）。改它等于同时改两个节点。
  这也是它至今没被做成键的原因之一——要可配必须先拆成两个字段。
- 影响面比听起来小：已发货的单走不通直接退款（`shippedOrderCannotBeRefundedDirectly`），所以这条只作用于**未发货**订单。
  而 owner 已拍板「未收到货前买家可反悔可取消」——10 分钟自动通过正是这条口径的极端实现，不是 bug。

**真正的问题是可配性**：这是全链路唯一还剩的、owner 改不了的节点时限。要落地需四步：拆字段（退款窗口 vs 重投间隔）→ 加平台键
→ `TradeDeadlineSource` 加第四个窗口 → 管理端开关页加输入框。最后一步卡在这两页正被并行会话改写（`switches.vue` / `secondhand/settings.vue`
状态 `MM`、mtime 距本轮不到 20 分钟），本轮不动它们，避免与在途改动冲突。

**本轮只做两件安全的事**：

1. 新增 `CommerceTimeoutDefaultsTest`（2 条）：把生产回落值钉住——`settlementRetryDelay` 10 分钟 / `settlementRetryWindow` 6 小时；
   同时钉住三个已可配窗口的回落档（支付 30 分钟、发货 3 天、买家自动确认 10 天、举证 2 天），并注明
   **买家自动确认回落 10 天 ≠ 键默认 168h**，生效值以键为准，免得有人拿回落值解释线上行为。
   （2026-11-14 起键默认已上调到 240h＝10 天，与回落档同值；本段保留当时的差异记录，详见 §12.19。）
   价值：这枚常量以前"改了没有任何测试会红"，现在改的人会先撞上一条写明"它同时管两件事"的断言。
2. 把这条写进文档与审查报告，等 owner 决定"给卖家留多久"。

**实跑**：`feige-commerce` 550→**552/552**，BUILD SUCCESS。

### 12.18 V187：退款自动审核窗口拆键（最后一个固定节点时限交给运营）

§12.17 把这条窗口登记为"唯一还固定、且一枚常量管两件事"的节点。V187 把它拆开，**默认值不变（10 分钟）**，行为不漂移，只是从这一刻起归运营。（2026-11-14 owner 拍板"你设好、我后面能改"，默认上调为 **120 分钟**，见 §12.19。）

**拆的是什么**

| | 拆分前 | 拆分后 |
| --- | --- | --- |
| 退款自动通过窗口 | `CommercePolicy.settlementRetryDelay`（10 分钟，运营改不了） | 平台键 `commerce.trade.refundApproveWindowMinutes`（拆键时默认 10，2026-11-14 定稿 **120**，0~2880） |
| 结算命令重投间隔 | 同一枚常量 | 仍是启动期常量 10 分钟（技术节拍，本就不该由运营调） |

**改动清单（全链路）**

1. `ForumSettingRegistry` 加键（Javadoc 写清 0=不自动通过、只作用于未发货单、与重投已解耦）；`TradeDeadlinePolicy` 加 `KEY/DEFAULT(10)/MAX(2880)/refundApproveWindow()`。
2. `TradeDeadlineSource` 加第四个窗口 `refundApproveWindow()`（空=关闭）；实现点：`None`、bootstrap 匿名类（`V2CommerceConfiguration#tradeDeadlines`，二手与跑腿共用）、三个测试替身。
3. 扫描 `SecondhandListingReadService#dueTimeouts(REFUND_AUTO_APPROVAL)`：读热值、空 → `emptyPage`、任务 `deadline = cancelledAt + window`。
4. **apply 侧也认 deadline**（`SecondhandOrderService` 的 `case REFUND_AUTO_APPROVAL`）：`!now.isBefore(task.deadline())`。这一步是重点——原来这条 apply 是纯状态驱动、不看时钟，运营把窗口拉长后"扫描等 2 小时、一条旧任务进来立刻通过"，就是 V186/§12.8.15 同一类两段不同源。
5. 展示：`TradeApplicationService#refundDecisionDeadline` → `SecondhandListingReadService#refundDecisionDeadline` → 控制器改用后者（原来直接 `cancelledAt + commercePolicy.settlementRetryDelay`，热值改了页面还播旧截止）；键设 0 时字段缺席，客户端不播倒计时。契约描述同步改写并 `api:generate`。
6. 管理端开关页加一行输入框（0~2880，默认 10），四语 i18n 同步、`aggregate-locales` + 包 rebuild。
7. 门禁：`check-deadline-honouring` 的 `EXEMPT_KINDS` 删掉 `REFUND_AUTO_APPROVAL`（它现在是"认 task.deadline"）；`check-setting-consumers` 加桥接登记（`refundApproveWindow` 被业务侧调用才算接线）。

**口径**

- 0 = 不自动通过：卖家的单不会被系统替他退款（这时买家只能走仲裁）。
- 默认 10 分钟保持不变，行业给卖家数天——**要不要拉长是产品决定，不是这次拆键的副产品**。
- 与"未收到货前买家可反悔可取消"不冲突：这条只作用于未发货单，已发货走不通直接退款。

**实跑**：`SecondhandStateMachineTest` 37→**39/39**（新增热值端到端 2 小时窗口 + 0=关闭两条）；`feige-commerce` 552→**554/554**；`feige-platform` 478→**479/479**；`V2SecondhandOrderControllerTest` 74/74、`V2ErrandOrderControllerTest` 36/36、`V2AdminSecondhandEndpointsTest` 23/23、`SecondhandListingReadServiceTest` 15/15（合计 133）；管理端 `switches.spec.ts` 2/2、`vue-tsc --noEmit` 0；契约 241/241；门禁：DEADLINE=0（12 分支，`REFUND_AUTO_APPROVAL` 已改判"认 task.deadline"）、CONSUMERS=0（**55 键/49 活/6 白名单**）、两处 selftest=0、DOCS=0。

**未验证**：`findPendingRefundBefore` 的真 SQL 谓词、键在真库的读写与缓存刷新、小程序倒计时排版——本机无 MySQL / Docker 不可用，只能留 staging。

### 12.18.1 人称：同一枚截止时刻，详情头播报、卖家操作区催办

退款窗口约束的是**卖家**，但详情状态头用的是第三人称播报（"还剩 N 分钟，卖家未处理将…"）——买家要看懂"为什么卖家还没处理"，这句没问题。
问题在卖家自己的操作区：卖家点开单子准备同意/拒绝退款时，看到的也是第三人称，等于"事件播报"而不是"催办"。

改法：新增 `sellerRefundDeadlineHintOf`（同一枚 `refundDecisionDeadlineAt`、同一套 gating），文案"请在 {minutes} 分钟内处理（同意或拒绝），超过后系统将按买家主张金额自动退款"，只挂在卖家操作区；详情头保持第三人称。四语同步。
不新增服务端字段、不改口径——两端读的都是同一枚服务端截止时刻。

**实跑**：`secondhand-order/index.spec.ts` 110/110（新增卖家人称 4 条断言），`vue-tsc --noEmit` 0，i18n aggregate + build 0。

### 12.18.2 管理端明示"热读=在途单也立即生效"（运营最容易踩的误解）

四枚交易时限都是热读，且都以**每单自己的起算点**加窗口：

| 键 | 起算点 | 改动后对在途单的影响 |
| --- | --- | --- |
| `paymentWindowMinutes` | 下单时刻 | 未付款单按新窗口重算，改小可能下一轮扫描就关单 |
| `shipDeadlineHours` | 付款时刻 | 待发货单同 |
| `buyerAutoConfirmHours` | 发货时刻 | 已发货未确认单同 |
| `refundApproveWindowMinutes` | 申请退款时刻 | 退款在途单同 |

也就是说"改了只影响新单"是**错的**。运营若按前者理解去把窗口调小，会在没有任何预告的情况下把一批在途单打到"已超时"。

处理：`switches.vue` 的 commerce 组加一条组级提示（带框的浅黄警示条），文案写明"对已在途订单同样生效、按每单原起算点重算、改小可能让在途单下一轮就到期"；四语同步。
不做成"锁存快照"（改配置只影响新单）——那会让同一时刻两套口径并存，比误解更危险；这里用**如实告知**换取口径唯一。

**实跑**：`switches.spec.ts` 2/2（新增断言组级提示含"已在途订单""并非只影响之后的新单"），`vue-tsc` 0，i18n 重建 0。

### 12.18.3 门禁加第三条：接口层不得自算时限（检查 C）

V187 修掉的控制器 bug（`cancelledAt + commercePolicy.settlementRetryDelay()`）不是笔误，是**结构性问题**：`feige-web` 手里没有 `TradeDeadlineSource`，所以只要它在算窗口，就必然是拿启动期静态值算——与调度器口径必然分叉。

`check-deadline-honouring.mjs` 新增检查 C，扫 `feige-web/src/main` 全部 Java：

- 禁 `commercePolicy.<paymentWindow|shipmentWindow|buyerAutoConfirmWindow|refundApproveWindow|settlementRetryDelay>(`
- 禁 `policy.timeouts().<...>Window(`
- 命中即违规，理由写明"倒计时必须调 trade 服务的 deadline 方法，与调度器同源"

selftest 也加了对应自检：把那条真 bug 的原写法喂进去，必须被拦下（原来 selftest 只验检查 A）。

当前实跑：检查 A 12 分支、B 三窗口 3/1/1 调用点、**C 0 违规**，exit 0；`--selftest` exit 0（A 与 C 都被拦下）。

**注**：控制器里 `commercePolicy` 注入参数现在已无人读取（计算点全删）。没有顺手摘掉，是因为它在 5 个构造器重载里被 74 条用例按位置传参，摘它要同批改测试签名；留作"只注入、不计算"的无害形态，由检查 C 盯着它不被重新用来算时间。

### 12.19 owner 口径"我设的能生效"：两个真问题与一条新门禁

owner 2026-11-14：「退款窗口给我设置吧……买家自动确认这东西都给我自己设置就好了，我自己设置，然后你确保我设置的时间跟天数能够生效」。按"能不能设、设了会不会真生效"两条逐一验，查出两处并修。

**问题 1（致命，已修）：退款窗口键没登记进 ENTRIES，等于设不进去。**

V187 把 `commerce.trade.refundApproveWindowMinutes` 的常量、策略方法、扫描/apply 热读、控制器委派、页面输入框全接了，唯独漏了 `ForumSettingRegistry.ENTRIES` 里的 `new Entry(...)`。后果不是"值不生效"，而是更前面一步：admin 保存走注册表校验，键未登记 → 400「未知设置键」，运营看着输入框点保存永远存不进去；GET 侧也不会带出这个键。

修法：在 payments 键旁补 `new Entry(COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, "int", 120, 0, 2880, true, ...)`，描述里写清"只作用未发货单、0=不自动通过、上限 2880＝48 小时"。用例 `ForumSettingsServiceTest#refundApproveWindowIsRegisteredAndSaveable` 断言：ENTRIES 里能找到（默认 120 / min 0 / max 2880）、默认值出现在 `current().values()`、0 与 2880 保存后可见、-1 与 2881 报 400。


**问题 2（已补证明）：买家自动确认"拉长"没有端到端用例。**

原有 `autoConfirmUsesDynamicWindow` 只证明"改成 1h 会提前触发"，方向是**缩短**。而 owner 真正担心的是反方向：设成 10 天/30 天，系统会不会仍按静态 7/10 天提前替买家确认收货。`SecondhandStateMachineTest#buyerAutoConfirmWindowEndToEnd`：热值设 30 天 → 第 11 天（静态口径早该确认）扫描仍空页 → 第 30 天+1 分钟出任务且 `deadline == shippedAt + 30 天` → `applyTimeout` 真把订单推到 `RECEIVED/COMPLETED`。三点连起来才算"拉长也生效"。

**顺带确认：保存即生效，不依赖重启。** `V2CommerceConfiguration#tradeDeadlines(forumSettings)` 的匿名实现每个方法都现调 `forumSettings.current()`（而不是启动时抓快照），`ForumSettingsService` 在 update 成功后立刻失效缓存——所以"保存 → 下一轮扫描读到新值"这条链是通的，只有 `settlementRetryDelay`（技术节拍）还是启动期常量。

**新门禁：未登记 ENTRIES 的键直接失败。** 这类漏登记属于"加了常量就以为完成了"，`check-setting-consumers.mjs` 原本只查"键有没有生产消费方"，查不到这一层。现在新增两条：

- 每个 `public static final String KEY = "x.y"` 常量必须出现在 `ENTRIES` 的 `new Entry(常量名, ...)` 里，否则报"admin 保存会以未知设置键 400 拒绝"；
- 反向：`ENTRIES` 引用的常量必须已声明（改名时漏改一侧会被拦下）。

`--selftest` 同时验"合成死键"与"合成未登记键"，两者都必须被拦下。当前实跑：登记键 55、有消费方 49、白名单 6、未登记 0，exit 0。

**两枚键的现场（owner 要设的两处）**

| 键 | 页面 | 默认 | 范围 | 0 的含义 |
|---|---|---|---|---|
| `commerce.trade.refundApproveWindowMinutes` | 管理端 功能开关总览 → 商城交易 | 120 分钟（2 小时） | 0~2880 | 不自动通过，等卖家手动处理 |
| `commerce.trade.buyerAutoConfirmHours` | 同上 | 240h（10 天） | 0~8760（0~365 天） | 不自动确认，必须买家自己点 |

两枚都是热读：保存后**对已在途订单也按原起算点（申请退款时刻 / 卖家发货时刻）用新窗口重算**，不是只影响新单；改小可能让在途单在下一轮扫描就到期（管理端 commerce 组级警示已写，§12.18.2）。

**2026-11-14 默认值定稿**（owner「按照你意思来，后面我可以自己改」）：退款窗口 10 → **120 分钟**、买家自动确认 168 → **240 小时**，两者仍可在开关页任意修改（0 分别表示"不自动通过"/"不自动确认"）。同步改动四处，缺一处就会出现"页面显示一个值、后端算另一个值"：

1. `TradeDeadlinePolicy` 的 `DEFAULT_*` 常量（120 / 240）；
2. `ForumSettingRegistry.ENTRIES` 的默认值与描述（校验边界 min/max 不变）；
3. 管理端 `switches.vue` 的 `def`（120 / 240）与四语 hint 里的"默认 X"；
4. 钉住用例：`TradeDeadlinePolicyTest#defaults`、`CommerceTimeoutDefaultsTest`（自动确认回落 10 天与键默认 240h 现在**同档**，原"≠168h"说明已改）。

另外 `settlementRetryDelay` 仍是 10 分钟启动期常量（结算重投节拍）；退款窗口未接线时回落借它，生产装配恒接线，生效值以键为准。

**加了一条"两套数字必须逐格一致"的用例**：`TradeDeadlinePolicyTest#registryAndPolicyAgreeOnDefaultsAndBounds`。默认值与上下限在注册表和策略层各存一份——注册表的 min/max 是 admin 保存时的校验闸（越界 400），策略的 MIN/MAX 是读到脏值时的钳制。两份不一致就会出现"页面允许填 2880、扫描夹到 720"或反过来的两套口径，而这正是"我设的值没生效"的另一种形态。用例逐格比对 6 枚已接线键（支付/退款/发货/买家自动确认/卖家自动确认/异议窗口）的默认值与上下限，任一侧改动而另一侧没跟上就直接红。

### 12.20 owner 2026-11-14 五件事：到账期入口、评价窗口、六个死键、staging、content-review

owner 原话：「第一个可以维持，但是需要给我设置的入口我能设置，能真实改动。二手评价窗口，嗯，这个增加吧。第三个，你认为呢？你觉得删还是留好，哪个会干净利落？第四个先不做吧，第五个等他收尾再说。」

**① 到账期（维持 1 天，但要能真实改）：入口早就在，本轮只做复核，不再新增。**

| 环节 | 位置 | 现状 |
|---|---|---|
| 页面 | 管理端 → 二手闲置 → 二手设置 → "到账期"卡片 | `el-input-number` 0~30 天，默认 1，保存需填变更理由 |
| 接口 | `GET/PUT /api/v2/admin/secondhand/payout-hold`（字段 `holdDays` + `configured`） | PUT 需 `Idempotency-Key`，审计 `SensitiveAction.SECONDHAND_SETTINGS_UPDATE` |
| 落库 | `secondhand_payout_hold_settings`（V173） | 一个租户一行，没配过 = 默认 1 天 |
| 生效 | 放款那一刻按当前配置算 `holdUntil` 并写核销台账 | 改配置**不回改已冻结**的单（账本只认各自的 `holdUntil`） |

"能真实改动"的证据不是页面能点，而是八条已存在的用例：`SecondhandPayoutHoldServiceTest#defaultsToOneDayAndSavedValueWins`（保存后立刻生效）、`holdFreezesPayoutUntilConfiguredDays`（解冻时刻 = 确认收货 + 配置天数）、`changingSettingsDoesNotShortenExistingHold`（改小不回改已冻）、`zeroDaysDisablesHold`（0 天 = 关闭冻结）、`dueHoldsReleaseAndStopCounting`、`openArbitrationExtendsHoldPastConfiguredDays`、`redeliveredReleaseDoesNotDoubleHold`、`holdUntilOfOnlyReturnsStillHeld`（对外只报还没解冻的）。本轮未改任何代码。

**② 二手评价窗口（本轮新增）：完结后 N 天内可评，0 = 不设限。**

为什么加：评价端点此前只校验 `COMPLETED` 与"是买卖双方"，完结三年的单也能评。加窗口的目的不是限制表达，而是给"这段关系已经结束"一个明确边界，同时让"忘了评"有一个可见的截止提示。

设计取舍三条：

1. **配置放平台键 `commerce.trade.ratingWindowDays`（默认 15 天，0~90 天），不放二手节点设置表。** 理由：节点设置表是租户级、已带审计与迁移；为多一个数加列要动 V183 表结构、jOOQ 映射与回滚脚本，而评价窗口与其余四枚交易时限同属"平台兜底节拍"，放同一页运营只需记一个入口。
2. **0 表示"不设限"，是唯一一个与"0=关闭"反义的时限键。** 其余窗口的 0 都在关掉一个**系统自动动作**（不自动关单/不自动确认/不自动退款）；评价是买家自己的动作，0 若解释成"不能评"，等于用配置把评价功能关了，语义错位。要禁评应当停用评价端点，不该借这枚键。
3. **只拦提交端，不回溯过滤历史评价。** 改成 15 天不会让已存在的评价消失，也不影响好评率聚合。

全链路（缺一环就是"能设但不生效"）：

| 层 | 落点 | 说明 |
|---|---|---|
| 注册表 | `ForumSettingRegistry.COMMERCE_TRADE_RATING_WINDOW_DAYS` + `new Entry(..., 15, 0, 90, true, ...)` | 不登记 ENTRIES → admin 保存 400（§12.19 的教训） |
| 策略 | `TradeDeadlinePolicy#ratingWindow()` / `#ratingDeadline(Instant)` | 钳制 0~90；空 = 不设限 |
| 热供值 | `TradeDeadlineSource#ratingWindow()` + `None` / bootstrap 匿名类 / 7 个测试替身 | 每单判定现读 `forumSettings.current()`，保存即生效 |
| 提交端 | `SecondhandTransactionRatingApplicationService#rate` | 完结时刻 + 窗口；`now >= deadline` 直接 `CONFLICT("Rating window has closed at ...")` |
| 起算数据 | `SecondhandTransactionRatingRepository.OrderFacts` 增 `completedAt` | jOOQ 实现补选 `completed_at`（可空列，未完结单为 null） |
| 对外可见 | 订单视图 `ratingDeadlineAt` → OpenAPI → 小程序 | 列表评价区与详情头各一行提示；缺席 = 未完结或 0（不设限） |
| 管理端 | 功能开关总览 → 商城交易 → 第五行"二手评价窗口" | `def: 15, min: 0, max: 90`，四语 hint 写明 0 的含义 |
| 用例 | `SecondhandTransactionRatingApplicationServiceTest` 三条 + `TradeDeadlinePolicyTest#ratingWindowRange` + `ForumSettingsServiceTest#ratingWindowIsRegisteredAndSaveable` + `V2SecondhandOrderControllerTest#detailCarriesRatingDeadlineOnlyWhenWindowOpen` + `switches.spec.ts` | 覆盖：20 天拒绝 / 14 天通过 / 恰好到点拒绝 / 0 不设限 / 改小立刻按新值判 / 两套数字一致 / 视图有值即下发、空则缺席 |

风险与未验证：`JooqSecondhandTransactionRatingRepository#findOrder` 的 `completed_at` 读取只有编译期保证（本机无 MySQL / Docker，jOOQ 仓储无用例）——**2026-11-14 已补静态取证（列/写入/读取同源 UTC，见 §12.22），真库仍未跑**。若列名或时区转换有误，表现为"所有评价都被判过期"或"都永不超期"，上线前需在真库跑一条 `COMPLETED` 单的评价。已记入 `audit-findings/跑腿功能-PM多维审查与二手来源联动-2026-11-07.md` 的未验证项（与 staging 未部署同批）。

**③ 六个死键：建议删，但不在本轮删。**

判断：**删更干净利落。** 六个键（`commerce.trade.confirmMode` / `sellerAutoConfirmHours` / `disputeWindowDays`、`errand.trade.autoCompleteHours` / `errand.trade.confirmMode`、`money.payoutCycleDays`）今天的状态是"有默认值、有 Javadoc、有测试钉住、有门禁白名单解释它为什么不接线"，唯独没有消费方——本质是**用文档和门禁在维护一段不存在的功能**，每加一枚新时限键都要重新回答"为什么这六个不在此列"。

保留的唯一理由是迁移成本：删键要同时动 `ForumSettingRegistry` 常量与 ENTRIES、`TradeDeadlinePolicy` 的访问器、8 处测试、管理端"在场清单"注释、`check-setting-consumers.mjs` 的 `ALLOWED_UNWIRED` 六行；而历史设置快照（`forum_setting` 已存的行）里仍会带这些键，读路径必须继续忽略未知键（当前行为已如此，删除不会让历史导出报错，但需要一条用例钉住"未知键读取被忽略"）。成本是**一次性的、可枚举的**，而不是持续的。

结论：**建议删，等 owner 一句"删"就单开一批处理**（本轮按"不要扩大改动面"的原则不动它们，避免和评价窗口混在一批 review 里）。若希望保留，则至少把六条 Javadoc 改成"已废弃、无消费方、仅为历史快照兼容"，不要继续描述成"将来会接"。

> **已被 §12.21 取代（2026-11-14 同日）**：owner 说"继续"之后已执行删除。此处保留原文作为决策留痕，删除结果与读库兼容见下一节。另外，上文那句"读路径必须继续忽略未知键（当前行为已如此）"当时是错的——`ForumSettingRegistry#validated` 对未知键一律抛错，直接删键会让历史行把整张设置表读成默认，§12.21 已单独修掉。

**④ staging：本轮不做**（owner 已说"先不做"）。评价窗口的验收因此停在单测 + 契约 + 门禁，jOOQ 真库读取与小程序真机提示均为未验证项。

**⑤ 管理端 `content-review/index.vue` 类型错误：不动**，等原作者收尾（`machineDecision` 已收窄为 `'RISKY'|'ERROR'`，718/719 行仍在比较旧值）。

**实跑（2026-11-14）**：`feige-commerce` 558/558、`feige-platform` 483/483、`feige-web` 1161/1161；小程序评价页 110/110 + `vue-tsc` 0；管理端 `switches.spec.ts` 2/2；契约 241/241；门禁 CONSUMERS 0（56/50/6、未登记 0）、DEADLINE 0（A 12 / B 3 / C 0）、CONTRACT 0、DOCS 0、SCHEMA 0。

### 12.21 六个死键已删除 + 读库兼容（2026-11-14）

owner 说过"继续"，按 §12.20③ 给出的判断执行：**删掉六个没有消费方的键**，而不是继续用文档和门禁解释它们为什么不在列。

**删掉的六个键**：`commerce.trade.confirmMode`、`commerce.trade.sellerAutoConfirmHours`、`commerce.trade.disputeWindowDays`、`errand.trade.autoCompleteHours`、`errand.trade.confirmMode`、`money.payoutCycleDays`。

| 层 | 改动 |
|---|---|
| 注册表 | `ForumSettingRegistry` 删掉 6 个常量与 6 条 `ENTRIES`；登记键 56 → 50 |
| 策略层 | `TradeDeadlinePolicy` 删掉 6 个 `KEY_*`、对应 `DEFAULT_*`/`MAX_*`、`confirmMode()`/`buyerMustConfirm()`/`sellerMustConfirm()`/`sellerAutoConfirmAt()`/`disputeWindowEnd()`/`errandAutoCompleteAt()`/`errandConfirmMode()`/`payoutCycleDays()`，以及随之空转的私有 `dueAfter()` |
| 测试 | `TradeDeadlinePolicyTest` 删掉三档确认用例、默认值/0 值/越界/错字里六个键的断言；改为在在用键上继续钉默认与边界（10 条） |
| 门禁 | `check-setting-consumers.mjs` 的 `ALLOWED_UNWIRED` 清空并留注释；现在 50 登记 / 50 有消费方 / 0 白名单 / 0 未登记 |
| 管理端 | `switches.spec.ts` 里那六条"不出现"断言保留，改成墓碑断言（防止以后有人在页面复活它们） |

**实施中发现的一个真问题（原判断里的错误）**：§12.20 当时写"读路径本来就会忽略未知键"，实际不是。`ForumSettingRegistry#validated` 对任何没登记的键都抛 `VALIDATION_FAILED`，而 `ForumSettingsService#current()` 正是拿它合并存储行——也就是说，**直接删键会让还留着旧键的历史行读取失败，进而整张设置表回落默认**（所有键一起丢配置，且只有一次读失败，不报错）。

修法：读写两面分开。
- 写面 `validated(...)` 保持严格：未知键 400（拼错的键不能"保存成功但不生效"）；
- 读面新增 `storedTolerant(...)`：先把存储行里没登记的键过滤掉，再走同一套类型/范围校验，已下线键静默忽略、其余键照常生效。
- `ForumSettingsService#current()` 改用 `storedTolerant`。
- 副作用是好的：下一次任何键的保存都以 `current().values()` 为底稿，旧键从此自然从存储行里消失，不需要单独写迁移。
- 新用例 `ForumSettingsServiceTest#staleRemovedKeyInStoredRowIsIgnored`：存储行里塞 `money.payoutCycleDays=7`、`commerce.trade.sellerAutoConfirmHours=999` 与一个活键 15，断言不抛错、版本号照旧来自存储行、两个死键不进入生效值、活键仍按 15 生效。

**留下的孤儿列（不删，记录在案）**：V167 当初为"卖家确认收款"这条从未落地的路径给 `secondhand_order` 加了 `seller_confirmed_at` 与 `auto_seller_confirm_at` 两列。键删掉后这两列没有任何 Java 读写了（全仓 grep 0 命中），成了纯装饰列。**本轮不动它们**：删列是破坏性迁移（历史上从未写入，理论上全 NULL，但本机无 MySQL 无法验证），需要单独的迁移 + rollback + 真库取证，等 owner 决定是否值得为此开一批。

**语义留白（不恢复）**：`disputeWindowDays` 删了，不等于"完结后 N 天不能立案"这件事被否掉——那是规则变更，若以后要做，应当**新建一个键并接线状态机/立案入口**，不要复用这个已删的旧名，否则语义会漂（旧名从未生效过，复用等于让"从没工作过的配置"突然开始拦人）。

**实跑（2026-11-14）**：`feige-platform` 483/483、`feige-commerce` 558/558、`feige-web` 1161/1161；门禁 CONSUMERS 0（50/50/0/0）、DEADLINE 0、CONTRACT 0、DOCS 0、SCHEMA 0，两处 `--selftest` 通过。

### 12.22 评价窗口的"只有编译期保证"降级：完成静态取证 + 门禁扩到五窗口（2026-11-14）

上一轮把 jOOQ 读 `completed_at` 记为未验证。本轮把能静态查的都查了，**结论是列与读写口径都对，但真库仍未跑**——两件事分开记。

**静态取证（可复核）**：
| 项 | 证据 |
|---|---|
| 列存在 | `V14__commerce_state_machine_persistence.sql` A1 段给 `secondhand_order` 加了 `completed_at DATETIME(6) NULL`（在 `paid_at` 之后），回滚 `U14` 一对一 |
| 写入口径 | `JooqSecondhandOrderRepository` 对 `COMPLETED_AT` 一律 `.set(COMPLETED_AT, utc(order.completedAt()))`——落库是 UTC 的 `LocalDateTime` |
| 读取口径 | 同一仓储读回用 `CommerceValues.instant(LocalDateTime)`，内部 `toInstant(ZoneOffset.UTC)` |
| 本仓实现 | `JooqSecondhandTransactionRatingRepository#findOrder` 原先自己写了一遍 `toInstant(UTC)`，本轮改成 `CommerceValues.instant(...)`，与主仓储共用同一对 `utc()/instant()`。另造一套换算就等于给"窗口错 8 小时"留了口子 |

**仍然未验证**：没有真库，所以"列名/类型在真实 MySQL 上能读出来、DATETIME(6) 的微秒截断不会让截止判定偏一秒"这类事只能等一次真库执行。上线前用一张 `COMPLETED` 单提交评价即可覆盖（15 天窗口下应通过、把窗口临时改成 0 天则应被拒）。

**门禁扩面**：`check-deadline-honouring.mjs` 原来只守三枚窗口，退款窗口与评价窗口是新接的，等于护栏没跟上。
- B 段：窗口清单 `paymentWindow / shipmentWindow / buyerAutoConfirmWindow / refundApproveWindow / ratingWindow`，各自必须至少有 1 个业务调用点；现状 3 / 1 / 1 / 1 / 2。
- C 段（接口层不得自算）：新增禁用 `TradeDeadlinePolicy.` 直读——控制器手里没有 `forumSettings`，一旦直读策略层就必然是静态默认值。
- A 段允许源同步收入 `refundApproveWindow()` / `ratingWindow()` / `ratingDeadline()`，委派型分支不再被误报。
- selftest 增加一条合成违规：`completedAt.plus(Duration.ofDays(TradeDeadlinePolicy.DEFAULT_RATING_WINDOW_DAYS))` 必须被拦下。

**实跑**：门禁 DEADLINE 0（A 12 分支 / B 5 窗口 / C 0 违规），`--selftest` 通过；`mvn -pl feige-web -am test-compile` 通过。

### 12.23 剩余四件事的收口决定（2026-11-14，owner 授权"你觉得怎么做就怎么做"）

**① V167 两条孤儿列（`secondhand_order.seller_confirmed_at` / `auto_seller_confirm_at`）：保留，不做破坏性迁移。**
- 事实：全仓 Java 0 读写；列可空，历史行全 NULL，不占索引；为从未落地的"卖家确认收款"路径而生。
- 为什么不删：删列要新 `V*` + `U*`，而本机无 MySQL、无 Docker，无法在真库上验证"迁移可执行、回滚可恢复、旧行不报错"；为了清掉两列零占用的注释性结构，去承担一次不可逆迁移，风险收益倒挂。
- 什么时候再删（三个条件同时满足才动）：真库确认两列全 NULL（`SELECT COUNT(*) … WHERE col IS NOT NULL` = 0）；有一份跑过的 `U` 回滚演练；`check-schema-catalog.mjs` 的列登记同步改。届时应单开一批，不夹在业务改动里。

**② `commerce.trade.disputeWindowDays`：不新建同义键，保持"确认收货后仲裁无时效"。**
- 为什么不做：二手是撮合不是电商，确认收货后钱在卖家账户冻结、期内可退、期后只能仲裁；给立案加时限，受损失的是本可以晚几天才发现问题的一方，而平台并没有"超时也能强制退款"的能力来兜。
- 如果将来确实要"完结 N 天后不能立案"，必须新键（建议 `commerce.trade.disputeFilingWindowDays`）+ 接立案入口 + 写清起算点（订单完结 vs 到账期结束，两者差 1 天以上），不要复活旧名——旧名语义是"卖家多久不处理自动确认"，和立案时效不是一回事。

**③ `content-review/index.vue` 类型错误：不动别人的 WIP，给出精确补丁。**
- 该文件 git 状态 `MM`（暂存区 + 工作区都有未提交改动），是并行作者在写的东西；我改它等于把两条改动线缠在一起，冲突成本高于收益。
- 错误形状（`vue-tsc --noEmit` 718/719 行）：`machineTag(value)` 参数类型来自 `asRow(row).machineDecision`，契约里已收窄为 `'PASS' | 'RISKY' | 'ERROR'`，而函数里还在比 `'REVIEW'` / `'BLOCK'`（那是另一个人审队列枚举 `ModerationMachineDecision` 的值）。
- 给原作者的最小补丁：718/719 两行改成 `if (value === 'RISKY') return 'warning'`、`if (value === 'ERROR') return 'danger'`，同时把 710 行注释里的 `REVIEW/BLOCK` 改成 `RISKY/ERROR`。不要改契约去迁就页面——`RISKY/ERROR` 是内容侧机审结论的真实值域。
- 我不改，但也不假装它不存在：当时 `apps/admin` 的 `vue-tsc --noEmit` 非 0，只此一处。**2026-11-14 晚复核：该文件已被原作者收尾，`apps/admin` 的 `vue-tsc --noEmit` 现在 0 错误**——本条从此只作历史记录。

**④ staging：按 owner"先不做"维持不动，但把上线前必须补的验证列清楚（免得"没做"被误读成"没问题"）。**
- 硬阻塞：本机 Docker daemon 不可用，`mvn -Pintegration` 与 compose 拓扑起不来，任何"staging 已验"的说法都无证据。
- 上线前至少要补的四条：真库跑一遍 V183/V187/V188 相关读取（评价窗口 15 天通过、改 0 被拒）；`EVENTS_TRANSPORT=rabbit` 下跑一次退款自动通过与到账期解冻（确认事件真的送达）；管理端五枚时限键保存后不重启即生效的页面实测；小程序在真机上看 `ratingDeadlineAt` / `payoutHoldUntil` / 举证截止三个时刻是否与后台所设一致。

**本轮实跑**：`check-deadline-honouring` 0（A 12 / B 5 / C 0）+ selftest；`check-setting-consumers` 50/50/0；`assert-v2-only` / `check-schema-catalog` / `check-contract-sync` / `check-v2-migrations` / `check-baseline-table` / `check-ledger-intact` / `check-docs-index`（139）/ `check-metric-emission` / `check-metrics-contract` / `check-gate-runtime` 全部通过；`apps/admin` 的 `switches.spec.ts` **2/2**（标题改写后复跑）；`mvn -pl feige-web -am test` 平台 483 / web 1161 全绿。

### 12.24 调解结案从"驳回"里拆出来：`Ruling.MEDIATED`（2026-11-14）

**病灶**：到账期一过平台就不能强判退款，只能调解。可裁决词表里没有"谈成了"这一格，运营只能二选一——塞 `DISMISS_CLAIM`（词面意思是"买家诉求不成立"，还按买家败诉落 −10 信用分），或者硬判 `REFUND_PARTIAL`（期后执行不了）。结果是**和解被记成败诉**，当事人看到的结论和实际发生的事相反。

**改法**：新增第六格 `MEDIATED`（`ArbitrationCase.Ruling`），语义与资金彻底解耦：
- 裁决时 `refundAmount` 必须为空（`compatibleWith` 复用现有不变量）；
- 执行只封存案件，**不进退款、不进放款**，`executeArbitration` 对零金额本就返回 `Optional.empty()`，订单状态/担保轴/结算轴一律不动；
- **不扣任何一方信用分**：`recordArbitrationLoss` 对 `MEDIATED` 提前返回（"双方谈成了"不是"谁输了"）。

**全链路**：契约 `judgement` 枚举加 `MEDIATED`（两处 `ArbitrationRuling` 词表同步，说明里写明"驳回只有 DISMISS_CLAIM 一格"）→ `pnpm api:generate`；管理端仲裁弹窗四选一（判买家退款 / 判卖家放款 / **调解结案（双方已和解，不动资金、不扣信用分）** / 驳回买家申请），期外默认从 `PLATFORM` 改成 `MEDIATED`，选它时输入框占位提示"写明双方约定与履行情况，例如：卖家自愿退 30 元，线下已转账"；订单页通用裁决下拉同步补第六值。i18n 四语新增 `judgementMediated` / `mediationReasonPlaceholder` / `rulingMediated`，并把原 `judgementPlatform` 文案从"平台调解结案（驳回退款申请）"改成"驳回买家申请"——**旧文案把两件事黏在一起，是这次混乱的源头**。

**"是否已履行"落在 reason 里，不新增字段**：仲裁案以密文 JSON 存在订单行（`ArbitrationDocCodec`），加一个布尔要动聚合 record 六个构造点、并给所有历史案补默认值；v1 先用必填 reason 承载（UI 已给模板），结构性字段等真出现"承诺未履行"纠纷再加。

**用例**：`SecondhandStateMachineTest#mediatedRulingClosesCaseWithoutMovingMoney`（裁决金额为空、执行返回空、订单状态/退款额/结算态不变、两条通知都在）；`SecondhandArbitrationCreditTest#mediatedRulingChargesNobody`（双方分数仍是 100，无 `ARBITRATION_LOSS` 事件）；管理端 `disputes.spec.ts`（期外默认 MEDIATED、MEDIATED 提交体不带金额）与 `orders/index.spec.ts`（非退款类四值都不得带 `amountMinor`）。

### 12.25 合票运费的三句话：抽成不含运费 / 运费挂票可查 / 退款按取货线切（2026-11-14）

owner 2026-11-14 批准的原文是：「抽成只算商品金额不含运费；运费单独记一笔挂主单、每件商品单可查分摊；退款按骑手取货切——没取货全退、已取货不退」。落地前先核对现状，结论是**前两句代码里已经成立**，第三句有一个真缺口：

- **抽成不含运费**：`SecondhandFeeBreakdown` 构造时硬校验 `sellerNet + sellerCommission == itemAmount`、`buyerTotal == itemAmount + buyerServiceFee + errandFee`、`platformRevenue == buyerServiceFee + sellerCommission`。也就是说佣金只能按商品金额算，运费既进不了佣金基数、也进不了平台收入——不是"某处写了 if"，是构造不出来。`SecondhandFeeCalculator` 的三个入参都只拿 `itemAmount`。
- **运费单独挂票、商品单可查**：`SecondhandFeeSnapshot#errandFee` 冻结这张票的运费，随订单详情 `feeBreakdown.errandFeeMinor` 返回，小程序订单页已经单列一行"跑腿运费"。合票的语义是"商品 + 服务费 + 运费一次付清"，一个商品单就是一张票，不存在多单摊一张票的除法——`ErrandLifecycleService` 发起跑腿时还会硬校验"本次呼叫金额 == 冻结运费"，拿错价位直接 409。
- **第三句的缺口**：取货事实原来只在退款申请/审核两处判，而且要求 `shippingState` 已发货——
  1. 卖家忘了点发货、骑手却已经把货取走时，`shippingState = NOT_SHIPPED`，**取消订单照样放行并全额退**（含运费），骑手这一趟的成本变成平台损失；
  2. 仲裁裁决/执行没有取货线闸，`REFUND_FULL` 能把运费一起退空，之后骑手结算对着空担保户。

**改法**：
- `SecondhandErrandPickupPort` 加第二个事实 `handedOverToRider`（默认 false，只服务未接线装配/旧单测；生产 `SecondhandErrandPickupAdapter` 用 `pickedUpOrLater` 给真值）。`notYetHandedOver` 表示"不适用或还没取"，`handedOverToRider` 表示"已交骑手"——只有后者能区分"没叫过跑腿"。
- 取消、买家退款申请、卖家审核三处统一加闸：**一旦 `handedOverToRider` 成立，无论卖家有没有点发货都不许走取消/退款通道**，只能等跑腿单结案或走仲裁。错误码沿用 `TRADE_ALREADY_SHIPPED`，文案写明"运费不参与退款"。
- 仲裁裁决与执行两处各判一次取货线：已取货时退款上限 = 可退余额 − 冻结运费（扣到 0 为止，不制造负退款），超出即 `VALIDATION_FAILED` 并给出可退金额。裁决处判是为了让运营当场改金额（案件还在 FILED），执行处判是为了防"裁决后、执行前骑手才取货"的时间差。
- **不做**：管理端 `FORCE_REFUND` 是人工兜底通道，仍是显式全额（运营明知故犯要留审计，不在代码里替它做减法）；部分退款先退掉的钱不回头重算运费分摊（运费永远排在被退队列最后，v1 不为此引入新账）。

**用例**（`SecondhandFreightPickupLineTest`，5 条）：抽成/净额/平台收入都不含运费；已取货但没点发货时取消被拒、退款申请被拒；未取货整票取消仍全额退（含运费）；已取货后裁全额退款被拒、按"实付 − 运费"裁决通过并只投这一笔。

### 12.26 代收/垫付单已取货后终止：给骑手补偿（2026-11-14）

owner 原文：「已取货后终止才补；按该单骑手应得收入 50%、最低 2 元、上限不超过该单全款；买家取消买家出、卖家/平台原因平台出（从垫付池，不找卖家追）；终止那刻生成『补偿入账』，与正常结算同一账本、不给现金、不手工转账；未取货不补。」

**为什么只补"代收/垫付"单**：普通自付跑腿单的运费是用户直接付给这一单的，取消就原路退回、钱货两清；补偿没有资金来源。合票代收（`coveredBySource`，运费随商品款进了来源单担保户）与卖家包邮平台垫付（`sellerAdvance`）这两类，钱本来就在平台/担保手里，终止不会出现"同一笔钱退两次"——这两类才是"骑手跑了一半、单没了"的真正受损方。

**金额口径**：`CommercePolicy#riderCompensation(fee, earning)` = `min(max(50% × 应得收入, 2 元), 本单全款)`。应得收入按本单冻结的抽成比例算（与正常结算同一个 `riderEarning`，不按事后改的配置追溯）；下限 2 元兜住小额单；上限压在全单，避免补偿高于这一趟收入。运费不足 2 元时补到全单为止，永不倒挂。

**何时补**：终止那刻，两条终止入口各调一次同一个 `compensateRiderIfPickedUp`：
- 管理员/系统取消（`ErrandSettlementService#cancelInTx`）：先关单、按既有咽喉退该退的钱，再补骑手；
- 来源单退款联动（`invalidateSourceInTx`）：**改变**了 2026-11-10 的"已取货只提醒不关单"——代收/垫付单已取货现在自动终止并补偿；普通自付单仍是"不关单、只广播等人工处置"（`ErrandOrder#cancel` 的 `SOURCE_INVALIDATED` 闸按 `fundedElsewhere()` 放行）。
未取货（`UNPAID`/`PAID 无骑手`/`ACCEPTED`）一律不补；骑手违约回退（`declareRiderDefault`）是骑手自己的错，不补。

**谁出钱**：补偿命令是 `RIDER_EARNING`（payer 由资金侧补成担保/垫付账户、payee 是骑手结算账户），幂等键 `"<orderId>:RIDER_COMPENSATION"`。所以：
- 买家侧取消（二手仲裁退款走到已取货）→ 规则 ② 已把运费排除在退款上限之外，那笔运费留在担保户里，正好出这笔补偿，**买家承担**；
- 卖家/平台原因（来源单退款、平台判责）→ 同一担保/垫付账户出账，**平台承担，不找卖家追**；
- 两种情况都不发现金、不手工转账，走同一账本、同一科目，只是子事件不同。

**不做**：没有新增 `SettlementKind`（科目语义就是"骑手收入"，补偿只是来源不同；新增科目会让对账多一套口径）；没有在订单上新增"补偿金额"字段——金额是终止那刻按冻结比例算出来的派生值，落成结算命令即事实；骑手违约、未取货不补。

**用例**：`CommercePolicyRiderCompensationTest`（50%/2 元下限/不超全款 3 条）；`ErrandSourceLinkTest#coveredPickedUpErrandTerminatesWithRiderCompensation`（1500 分运费、抽成 300 bps、补 727 分、唯一资金命令且不从本单退款）。

### 12.27 规则正文对齐取货线与补偿（V184，2026-11-14）

代码改了、规则正文还写着旧口径，就是"说的和做的不一样"。V184 只改两份 DRAFT 正文、不动发布流程（是否发布仍由运营/法务审定）：

- 《二手交易规则》七、售后与争议处理补一句：与商品款同票收取的跑腿费，骑手取货前取消的运费随商品款一并退；已取货后终止的，运费不退买家（商品款与买家服务费仍按可退金额退），该笔运费用于向骑手补偿。
- 《纠纷处理规则》四、资金处置补同口径，并写明补偿计算：按该单骑手应得收入的 50%、不低于 2 元、不超过该单全款，补偿入账而非现金。
- 版本从 `v0.2` 提到 `v0.3`；`rollback/U184` 把两段正文与版本号还原到 V179 的 `v0.2`，迁移门禁 V1..V184 连续、回滚一对一通过。
- **没写进规则**的：平台垫付单的补偿资金来自垫付池、不向卖家追（这是内部资金路径，不在用户规则里展开）；`FORCE_REFUND` 人工兜底也不写。

另补一条用例：`ErrandSourceLinkTest#sellerAdvancePickedUpTerminationCompensatesRider` —— 平台垫付单已取货后被管理员终止，同样只投一笔 `RIDER_COMPENSATION`（727 分），不派生退款；`ErrandSourceLinkTest` 现 28/28。

**编号撞车提醒**：这里的 `V184` 是 Flyway 迁移编号（前一条迁移是 V183）；§12.8.9 里按批次叫的"V184 支付超时"只改了设置键、没有建迁移，两者不是同一个东西，引用时别混。

**订单页提示（同日补）**：二手订单详情页在"跑腿费"那行下面加了一句 `mini.tpl.feeErrandRefundNote`——"运费不参与商品款退款：骑手取货前随商品款一起退，已取货后不再退"，四语齐（zh-CN / zh-TW / en-US / ja-JP，`mini.json` 与合并后的主 locale 都补）；只在 `errandFeeMinor > 0` 时渲染，没有跑腿费的订单不打扰。用例 `secondhand-order/index.spec.ts` 加 1 条；mini `vitest` 该文件通过、`vue-tsc --noEmit` 0 错误、`i18n-check` 12 模块 × 4 语言一致。

**管理端可退上限（同日补）**：仲裁队列每项多带 `paidAmountMinor` 与 `refundableCeilingMinor`（上限由 `SecondhandOrderService#refundCeiling` 这条与退款/取消同源的口子算，控制器不重算）。弹窗里若"判买家全额退"会超上限（典型：已取货运费不退），判买家选项直接置灰、默认落调解结案，提示写出"本单最多可退多少、全额退会被拒"。用例：后端 `V2AdminSecondhandDisputesQueueTest` 3/3（含一条实付 12800 / 上限 12300）；管理端 `disputes.spec.ts` 9 条（新增 2 条：超上限被拦、未取货照常可判）；`vue-tsc --noEmit` 0 错误；契约同步门禁通过。留给真库的仍然只有一条：补偿真实落账未验。

**全量回归（2026-11-14 收尾）**：`feige-web` 1162 全绿、`feige-commerce` 570 全绿、管理端 `vitest` 111 文件 / 1514 条全绿、`vue-tsc` 0 错误；九道共享门禁（assert-v2-only、contract-sync、deadline-honouring、setting-consumers、ledger-intact、baseline-table、schema-catalog、v2-migrations、docs-index）全通过。仍未验证：补偿真实落账（无 Docker/MySQL，需上线前真库实测）。
