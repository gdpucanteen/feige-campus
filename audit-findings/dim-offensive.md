# 攻击者视角最终渗透审计（dim-offensive）

- 审计日期：2026-09-16（只读静态审计，红队攻击链模拟）
- 审计方法：模拟真实攻击者以最小成本最大破坏的组合利用路径——对每条资金链/数据链/提权链/DoS 链逐段 Grep Controller→Service→Security 层源码，沿请求流程推演状态机，验证既往修复（P1-T1.x / D3-0x / V3-R1-x / V5-R1-x / F-1 / BUG-1 等）在攻击链各环节是否真正拦截。
- 定位：不重复 dim-security-depth / v3-r1-money / v4-r1-money 等已登记的单点发现，只报告**组合链可行判定**与**尚未覆盖的攻击面**。

---

## A 表：可利用攻击链

### A-1 【P0 资金损失】VIP 退款不回收会员权益 —— "付费激活→原路退款→永久保留 VIP" 无限循环

**判定：可行**（这是全系统唯一剩下的"支付即资损"通道）

**攻击步骤：**
1. `POST /v1/payment/create`，`bizType=vip` → 走微信虚拟支付通道，真实支付月卡价格（金额≥PayConfig 价格即可）。
2. 微信回调 `handleVirtualPaySuccess` → PayRecord PENDING→PAID（CAS）→ `fulfillBusinessOrder` 的 VIP 分支**仅打日志不入账**（`PaymentServiceImpl.java:1904`）。
3. `POST /v1/user/vip/activate`（vipType=1, orderNum）→ `VipServiceImpl.activateVip`：校验 PAID + 金额≥定价 + `claimIfUnused` CAS 抢占 relatedId → 插入 Vip(state=1, expireTime=+1月)。
4. `POST /v1/payment/refund`（全额）→ `refundWithOrderNum` 用户通道：
   - `validateBusinessStateForRefund`（PaymentServiceImpl.java:1118-1176）**只有 SECONDHAND / ERRAND|ORDER / PARTY 三个分支，orderType=VIP 直接放行**；
   - `recoverCreditedFundsForRefund`（PaymentServiceImpl.java:1206-1252）VIP 落 default："款项未进入钱包，无需回收"——**注释只考虑了钱包资金，未考虑权益本身**；
   - refundAmount CAS 通过 → 微信原路退款受理 → PayRecord REFUNDING→REFUNDED。
5. `handleRefundSuccess`（PaymentServiceImpl.java:2467-2534）只做 PayRecord 状态 CAS；`linkRefundToBusiness` 只联动 SECONDHAND；**全仓不存在任何"退款→吊销 VIP"逻辑**（唯一生命周期管理是 `UserScheduledTasks.expireAllExpiredVips` 按时间过期；`AdminVipController.revoke` 为纯手工）。
6. 结果：钱退回，`Vip.state=1` 存活至到期。到期前重复步骤 1-4 即可无限续免。**单人月度损失 = 月卡价 × 月，可横向批量。**

**危害评估：** P0 直接资金损失，攻击成本一次真实资金过账（瞬时回退），可脚本化循环、多账号横向。附带 A-3 的积分同步白拿（见下）。

**修复建议：** 在 `refundWithOrderNum`/`handleRefundSuccess` 对 `orderType=VIP` 且 `relatedId` 为已激活 vipId 的记录，事务内 CAS `Vip.state 1→2`（退款回收权益）；或用户通道直接拒绝 VIP 订单退款（要求走客服），二选一。

---

### A-2 【P1 资金/业务绕过】SIGNUP 押金退款不取消报名 —— 付费活动押金机制被整体绕过

**判定：可行**（与 A-1 同根因：`validateBusinessStateForRefund` 无 SIGNUP 分支）

**攻击步骤：**
1. 对付费活动 `createPayment(bizType=SIGNUP, bizId=活动id)` → 服务端取价 `quoteSignUpPayment`（F-1 修复有效，无法低价绕过）→ 真实支付押金。
2. `POST /v1/activity/{id}/sign-up` → `SignUpServiceImpl.signUp`（SignUpServiceImpl.java:77-138）：此刻 `hasPaidRecordWithAmount` 通过 → 占名额（atomicIncrementCount）+ 签发核销码。**此后 SignUpInfo 与 PayRecord 再无任何联动校验。**
3. `POST /v1/payment/refund`（押金全额）→ `validateBusinessStateForRefund` 无 SIGNUP 分支放行 → `recoverCreditedFundsForRefund` default 无回收 → 微信退款成功 → `linkRefundToBusiness` 只处理 SECONDHAND。
4. 结果：押金退回，`SignUpInfo.state=0` 保留、名额计数不减、核销码有效。凭码入场，押金约束（出席率保证）完全失效。

**对照组（为什么判定 PART Y 封了而 SIGNUP 没封）：** PARTY 在同一方法里有 `hasJoined → 拒绝用户通道退款` 守卫（PaymentServiceImpl.java:1159-1175，V5-R1-1 修复）；SIGNUP 没有等价分支——属 F-1/D3-01 修复批次的漏网类型。

**危害评估：** P1。直接资损有限（钱退给了付款人自己），但付费活动的押金商业模式被零成本击穿；组织者按"押金=出席承诺"管理名额，攻击者可免费占位/入场。若兑换/入场对应真实权益则升级。

**修复建议：** `validateBusinessStateForRefund` 增加 SIGNUP 分支：若 `signUpService.hasSignedUp(relatedId, record.getUserId())` 则拒绝用户通道退款（对齐 PARTY hasJoined 口径）；或退款事务内联动 CAS 取消 SignUpInfo + atomicDecrementCount。

---

### A-3 【P1 积分通胀】支付返积分在退款时不扣回 —— "充值→拿积分→退款→积分保留"零成本农场

**判定：可行**

**攻击步骤：**
1. `POST /v1/payment/create`，`bizType=RECHARGE`，amount=10000（上限内）→ 支付 → 回调 `fulfillBusinessOrder` 入账钱包 10000；MQ `PaymentCallbackConsumer`（PaymentCallbackConsumer.java:199-207）按 `积分 = 金额×10` 发放 **100000 积分**（actionType=8，relatedId=orderNum）。
2. `POST /v1/payment/refund` 全额 → RECHARGE 守卫（BUG-1 修复）从钱包 **CAS 扣回余额成功**（余额足额）→ 微信退款。
3. `PaymentCallbackConsumer.handleRefundSuccess`（PaymentCallbackConsumer.java:211-223）**只发通知，不回扣积分**；`ScoreRecordServiceImpl` 无任何退款冲销入口。
4. 结果：资金全额回退，100000 积分永久保留。循环刷分，积分注入兑换中心（`/v1/exchange/{itemId}/redeem`）套取兑换商品。

**危害评估：** P1（若兑换中心含实物/高价值权益则 P0）。与 A-1 叠加：VIP 退款同样保留积分。

**修复建议：** `handleRefundSuccess` 对 orderType in (RECHARGE, VIP) 按 `refundAmount×10` 通过 `redeemScore` 同源 CAS 冲销积分（余额不足则记负账户/风控台账）。

---

### A-4 【P2 滥用】敏感词过滤字典全量公开、无限流 —— 审核边界可被离线破解

**判定：可行**（dim-security-depth A1 已登记"中"，本轮攻击者视角复核：**仍然开放、仍未修**）

`GET /v1/sensitive-words/list`（SensitiveWordController.java:38-41，@PublicApi，无 @RateLimit）一次性返回全部启用敏感词。攻击者离线拿全量字典后：① 精确构造同音/形近/拆字变体绕过客户端预过滤；② 用字典对内容做差分探测服务端审核规则边界。**修复建议：** ip 10/60 限流 + 前端改用命中校验模式（提交返回命中布尔而非下发全表）。

---

### A-5 【P2 滥用】Sybil 矩阵：积分/信誉/邀请三线并刷

**判定：可行**（低价值高确定性，适合批量小号）

- **邀请分**：`actionType=9` 邀请新用户 +20/人（UserServiceImpl.java:499，relatedId=新用户id，幂等仅"同目标一次"= 每个新账号天然不同目标）。注册登录（wx-login 10/60/ip、phone-login 10/60/ip）可批量产号。
- **发帖分**：发帖 +10/帖（GrowthScoreEventListener，per contentId）。批量发水文刷分（敏感词过滤可被 A-4 字典绕过）。
- **跑腿互刷**：小号 A 发单（真实支付）→ 小号 B 接单（禁止发布者自接单，ErrandOrderServiceImpl.java:152-158，但**不禁止关联小号**）→ confirmFinish → `rateErrand` 双向评价（仅交易双方 + uk_order_rater + SETNX，均拦不住"两个都是我"）→ 骑手 5.0 评分 + 真实金额自买自卖过账（提现需 rider 审核，成本略高，主要收益是信誉分）。
- **消耗端**：积分进 `/v1/social/invite-code/draw` 抽奖（无 RL，dim-security-depth A2#10）抽干奖池。

**危害评估：** P2。无直接平台资损（跑腿自买自卖资金闭环），但积分通胀、排行榜/信誉体系失真、抽奖奖池被零成本薅取。

**修复建议：** 邀请奖励绑定"被邀用户完成真实行为（首单支付/实名）"；抽奖/兑换加 user 3/60 限流；骑手评分对"同一设备指纹/同一支付账户"矩阵做风控标记。

---

### A-6 【P2 潜伏面】createPayment default 分支仍信任 clientAmount —— 一颗"未来的 0.01 元攻击"种子

**判定：当前不可直接利用 / 未来新 bizType 接入即立刻可行**

`PaymentServiceImpl.createPayment` 的 switch 中 SECONDHAND/ERRAND/PARTY/SIGNUP 均服务端取价、RECHARGE/ADMIRE 有 0<x≤10000 约束，但 **default 分支（PaymentServiceImpl.java:324-329）对任意未知 bizType（如 `CLOCK_IN` 大写变体、拼写错误、未来新增类型）直接 `serverAmount = clientAmount`**。天阙路径同款（:481-486）。

当前验证过的拦截效果：bizType=ORDER + 0.01 元单无法驱动跑腿结算（`verifyOrderPaid` 要求 PayRecord.amount == orderCost，ErrandOrderServiceImpl.java:275-301）；CLOCK_IN 退款被禁。**当前无直接资损**——但这依赖"每个新类型都记得进 switch"的纪律。**修复建议：** default 分支改为抛 `VALIDATION_ERROR`（白名单化），从结构上消灭该类攻击面。

---

### A-7 【P2 观察项】ADMIRE bizId 未校验 —— 赞赏资金流向可任意指定

**判定：当前无平台资损 / 属洗钱与未来套现观察点**

`createVirtualPayment` 对 bizType=admire 不校验 bizId（收款作者）存在性、内容归属、是否等于付款人本人。攻击者可对自己 userId 资金闭环（支付→自己钱包入账→等额退款扣回，零损益）；也可向任意他人钱包定向打款（资金来源合法化面）。当前 user_wallet 余额**无提现出口**（`/v1/wallet/withdraw` 走 errand_rider 表），故无法套现。**若未来钱包开通提现/转账，本点立即升级为 P0 套现通道。修复建议：** 校验 bizId 对应内容存在且赞赏目标=内容作者。

---

### A-8 【P2 垃圾数据】Analytics track 任意 key 注入（登记复核）

`POST /v1/analytics/track` @RequestBody Map 无字段白名单（RL 30/60 user 兜底），可批量注入任意 key 垃圾埋点污染分析库。dim-security-depth C-18 已登记，仍未修。P2。

---

## B 表：已封堵的攻击路径（防护通过记录）

| # | 攻击路径 | 判定 | 防护证据 |
|---|---|---|---|
| 1 | SIGNUP 0.01 元低价单锁名额 | 已封 | `quoteSignUpPayment` 服务端取价 + 免费活动拒建单 + signUp 等额校验（F-1/：1699-1743） |
| 2 | PARTY 支付占位后白嫖退款 | 已封 | `hasJoined → 拒绝用户通道退款`（PaymentServiceImpl:1159-1175）+ joinParty CAS + uk_party_user |
| 3 | PARTY 并发双击双单 | 已封 | Redis SETNX `pay:create:*` 30s + 事务后释放（acquireCreateLock:1756-1784） |
| 4 | 二手仲裁双得（买家仲裁期自助退款+管理员放款） | 已封 | 用户通道 escrow=4 拒退（allowArbitrationEscrow=false）；仲裁唯一出口管理端二选一 |
| 5 | 二手"卖家已提现后强制退款给买家" | 已封 | adminForceRefund 仅放行 escrow∈{0,3,4}；escrow=1（放款/提现前提）后所有通道拒退；渠道退款 CAS `refundAmount+Δ≤amount` 防双退 |
| 6 | 二手假退款态（无支付单号强退） | 已封 | 无 orderPayNumber 抛异常拒绝落"已退款"（V4-R1-3） |
| 7 | 跑腿"骑手已入账后取消/仲裁退款"双流 | 已封 | canCancel 白名单排除 FINISHED；cancel 前 APPEALING 拦截；arbitrateErrand 退款分支 `finishTime!=null → 拒绝自动退款`（:627-633）；对账任务跳过 finishTime 非空 |
| 8 | 跑腿 confirmFinish 与 cancel 并发竞态 | 已封 | 双方对 orderState 的 CAS 互斥（ACCEPTED 为唯一中间态，单方胜出） |
| 9 | 0.01 元 ORDER 单驱动跑腿结算 | 已封 | verifyOrderPaid 要求 PayRecord PAID 且金额==orderCost |
| 10 | 充值→原路退款→钱包余额保留套现 | 已封 | BUG-1：RECHARGE 退款前 CAS 扣回钱包，余额不足拒退；事务内联动回滚 |
| 11 | 赞赏→退款→作者入账保留 | 已封 | ADMIRE 从作者钱包 CAS 扣回 |
| 12 | AI 资源点→退款→点数保留 | 已封 | D3-04：refundDeductTokens 余额不足拒退 + 失败回补幂等（refund:fail:restore:* 流水粒度） |
| 13 | CLOCK_IN 退款套利 | 已封 | 直接禁止退款（:1232-1233） |
| 14 | 支付回调伪造/重放/重投重复履约 | 已封 | SDK NotificationParser 真验签 + mchid/appid/CNY 校验 + 通知金额比对 + eq(PENDING)→PAID 唯一跃迁 CAS（BUG-5） |
| 15 | paySearchStatus 与回调竞态双履约 | 已封 | BUG-4：同款 @Transactional + CAS，CAS 未命中跳过履约 |
| 16 | 提现双花（本地回滚+渠道成功并存） | 已封 | 两阶段冻结（余额 CAS ge 扣减）+ afterCommit 转账 + 回调 eq(REFUNDING) CAS + TRANSFER_RECONCILE 人工台账（P2-09） |
| 17 | 提现限额并发绕过 | 已封 | Redis Lua 原子检查+累加 + 回滚补偿（WalletServiceImpl:146-163） |
| 18 | VIP 支付单复用激活多次 | 已封（仅复用面） | claimIfUnused CAS relatedId IS NULL 抢占；**退款面未封→A-1** |
| 19 | JWT 伪造（弱 secret / none 算法） | 已封 | HMAC256（auth0 jwt）无 none 面 + `validateSecretLength` + prod 下 ProductionSecurityValidator 阻断默认值 |
| 20 | 被盗 token 永续使用 | 已封 | /v1/auth/logout 黑名单 + refresh 删除（E1 缺口已修）；refresh 单设备轮换覆盖 |
| 21 | SQL 注入 | 已封 | 全部 mapper XML 0 处 `${}`；注解 SQL 0 处拼接；MyBatis-Plus 参数化 |
| 22 | /api/internal/** 外部访问 | 已封 | SecurityConfig `.denyAll()`（4 个 internal Controller 全在该路径下） |
| 23 | OSS 对象枚举/遍历 | 已封 | UUID 重命名（不可预测）+ folder 路径遍历校验 + magic number + 白名单 |
| 24 | 上传无配额打爆存储 | 已封 | r19 D-4：Redis INCR 按用户/日配额（图片/视频分账）+ RL |
| 25 | WebSocket 连接耗尽/刷屏 | 已封 | 握手 JWT 认证 + 10000 全局上限 + 单用户单连接 + Lua 3msg/s + 4KB 消息 + 5min 空闲断开 + 并发写包装 |
| 26 | 管理端接口被普通用户调用 | 已封 | /v1/admin/** hasRole ADMIN 兜底 + PayConfig/MiniApp/Operation/PageBuilder/Wallet.adjust 抽查均有 @PreAuthorize；requireAdmin 双保险（Inform） |
| 27 | 普通用户 Mass Assignment 提权 | 已封 | UpdateProfileRequest/InformSubmitDTO 等白名单 DTO；注册/登录链路无 role/scores 绑定面 |
| 28 | 未登录读敏感数据 | 已封 | @PublicApi 仅 14 组（登录/公开内容/回调/敏感词），PublicApiAuthorizationManager 默认拒绝；errand 联系方式 F1 脱敏已上线（列表+详情 138****1234，orderPayNumber 双方外恒空） |
| 29 | ES 查询注入 | 已封 | multi_match DSL 值传递（无 script/query_string 拼接），schoolId 取 JWT |
| 30 | 二手评价刷分/改写 | 已封 | role↔身份绑定（buyer=applicantId, seller=publisherId）+ 一次性 CAS（IS NULL）+ escrow=1 才可评 |
| 31 | 跑腿评价刷分 | 已封 | 仅订单双方 + FINISHED 才可评 + uk_order_rater + SETNX |
| 32 | 签到刷分（并发/回拨） | 已封 | SETBIT 原子判重 + 服务端 Asia/Shanghai 时间（客户端时间不参与） |
| 33 | 积分幂等绕过并发双计 | 已封 | SCORE_RULES 服务端规则表 + 日/目标幂等 + 分布式锁（事务后释放）+ 兑换 CAS 扣减（SVC-010） |
| 34 | 页面编辑器未授权改库/存储型 XSS | 已封 | 全端点 @PreAuthorize ADMIN + Jsoup 递归清洗 + 500KB 上限 |
| 35 | wxacode 刷微信接口 | 已封 | RL 10/60 + scene≤32 + page 白名单 + Redis 缓存 |
| 36 | 跑腿发布者自接单自结算 | 已封 | 发布者接单拒绝（:152-158）；自结算仍需真实支付（关联小号绕过→A-5 风控层建议） |
| 37 |未成年人绕过支付限制 | 已封 | validateMinorPayment 接线全部下单入口（含虚拟/天阙/内部通道） |

---

## C 表：建议但非紧急的安全加固

| # | 建议 | 说明 |
|---|---|---|
| C1 | `createPayment`/`createPaymentByTianQue` default 分支白名单化 | 见 A-6，结构上消灭"新类型忘接服务端取价"的攻击面 |
| C2 | ADMIRE bizId 校验（内容存在 + 作者归属） | 见 A-7，防未来钱包提现化后的套现通道 |
| C3 | 敏感词接口改命中校验模式 + 限流 | 见 A-4 |
| C4 | Analytics track 字段白名单 | 见 A-8 |
| C5 | 邀请/评分 Sybil 风控（设备指纹/支付要素聚类） | 见 A-5 |
| C6 | AdminSchoolController 实体绑定改 DTO | dim-security-depth C-20 残留（ADMIN 门槛降级） |
| C7 | JWT secret 增加熵校验（现仅长度） | 防弱 passphrase |
| C8 | ContentPublishDTO url/mediaUrls @Pattern 限定 http(s) | 防客户端渲染 javascript: 协议 |
| C9 | 二手议价 offerPrice / 活动 deposit / 任务 orderCost 补 @DecimalMin/@Digits | dim-security-depth C 表涉资三项（服务端均有等价校验，属纵深） |
| C10 | 虚拟支付回调增加"回调金额==PayRecord.amount"已比对 ✓，补 orderType 白名单断言 | 防未来渠道新增类型误路由 default 履约 |

---

## 统计

| 类别 | 数量 |
|---|---|
| A 可利用攻击链 | **8 条**：P0 × 1（A-1 VIP 退款不回收）、P1 × 2（A-2 SIGNUP 押金绕过、A-3 支付积分退款不扣回）、P2 × 5（敏感词字典 / Sybil / default 潜伏面 / ADMIRE 资金流向 / 埋点注入） |
| B 已封堵攻击路径 | 37 条验证通过（覆盖既往全部资金修复在组合链中的有效性） |
| C 加固建议 | 10 条 |

**最高危 Top3（修复优先级）：**
1. **A-1 VIP 退款不回收权益（P0）** —— 唯一剩余"支付即资损"循环，`validateBusinessStateForRefund`/`recoverCreditedFundsForRefund` 双双漏掉 VIP。
2. **A-3 支付返积分退款不冲销（P1）** —— 与 A-1 叠加零成本刷 10 万级积分，直通兑换中心。
3. **A-2 SIGNUP 押金退款不取消报名（P1）** —— 押金商业模式整体失效，PARTY 同款守卫缺失。

**一句话结论：** 攻击面的重心已从"支付/托管状态机的单点漏洞"（12 轮审计已基本清零，B 表 37 条通过）转移到"**权益履约与退款的对偶缺失**"——钱退得回、权益/积分收不回，三条链共享同一个根因：退款管线只回收钱包资金（BUG-1 体系），从未回收履约产物。
