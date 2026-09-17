# V5-R1 后端专项复审报告 — 功能实现波次 P1 批次（commit 08313ff, server/）

审查人角色：资深支付/交易审查（第五轮交叉复审）。范围：`git show 08313ff -- server/` 全量 21 个文件，逐文件 diff + 完整方法上下文（PaymentServiceImpl / PartyServiceImpl / SignUpServiceImpl / SecondhandServiceImpl / ActivityController / SecondhandController / V36/V37+U36/U37 / MybatisPlusConfig / PayRecordServiceImpl）。只读审查，未修改任何源码。

---

## 发现项

### V5-R1-1 [P1] PARTY 支付单可经用户通道自助退款，且退款不联动撤销组局席位（付费组局可白嫖）

- 文件: `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:1047-1140`（validateBusinessStateForRefund）、`:1324-1341`（linkRefundToBusiness）、`:1188-1191`（recoverCreditedFundsForRefund default）；`server/feige-web/src/main/java/com/feige/web/controller/PaymentController.java:88-108`
- 代码:
  ```java
  // validateBusinessStateForRefund: 仅有 SECONDHAND 与 ERRAND/ORDER 两个分支，PARTY 落空即放行
  if ("SECONDHAND".equals(orderType)) { ... } else if ("ERRAND".equals(orderType) || "ORDER".equals(orderType)) { ... }
  // linkRefundToBusiness: 仅有 SECONDHAND 分支，PARTY 退款后 PartyJoin 原样保留
  ```
- 问题: 本批次使 PARTY 支付产生真实权益（回调占名额）。但用户自助退款入口 `POST /v1/payment/refund` 仅校验"调用人==payerId"（validateOrderOwnership:2161-2170 对 PARTY 无限制），随后 `validateBusinessStateForRefund` 无 PARTY 分支直接放行、`linkRefundToBusiness` 无 PARTY 分支不撤销席位。攻击/薅羊毛路径：付费组局支付 → 回调 joinParty 占名额 → 全额原路退款 → 席位保留、`hasPaidRecord` 虽变 false 但已加入不再校验 → 组织者一分钱收不到而名额被占。compare：ERRAND 已有"履约中拒退"、SECONDHAND 已有 escrow 联动，PARTY 是唯一"支付即得权益却退款零校验零联动"的类型（SIGNUP 履约是 no-op 故此前无实际权益）。
- 建议: ① 在 `validateBusinessStateForRefund` 增加 PARTY 分支：已占名额（PartyJoin state≠0 存在）一律拒绝用户通道退款，退款仅走管理端/人工 SOP；或 ② 退款联动 `leaveParty`（CAS 退名额并回退 num_join）+ 退款后拒绝再入。二者取一，且需与 V5-R1-3 的人工退款 SOP 口径区分（通道不同）。

### V5-R1-2 [P1] V37 防自签目标未达成：/check-in 仍允许用户凭"自己的码"自助签到（无活动时间窗校验）

- 文件: `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SignUpServiceImpl.java:165-191`；`server/feige-web/src/main/java/com/feige/web/controller/ActivityController.java:202-210`（/check-in）、`:213-218`（/my-signup 回传 verifyCode）
- 代码:
  ```java
  boolean verifyRequired = StringUtils.hasText(info.getVerifyCode());
  if (verifyRequired) {
      if (!StringUtils.hasText(verifyCode)) { throw ... }
      if (!info.getVerifyCode().equals(verifyCode.trim())) { throw ... } // 比对的就是用户自己的码
  }
  ```
- 问题: 核销码对本人完全可见（GET /{activityId}/my-signup 返回实体含 verifyCode，小程序大字卡片即来源）。因此带码校验的 /check-in 端点仍是用户自助可调：报名后立刻 `check-in + 自己的码` 即可提前签到，V37 迁移头注释声明的目标"防用户提前自签"未实现——唯一新增摩擦是"要填一次码"。真正防自签的只有 /verify（组织者凭码核销）一条路，但旧自助通道未关。
- 建议: 三选一：① 已签发核销码的记录直接禁止走 /check-in（提示"请向组织者出示签到码"），签到仅经 /verify；② /check-in 增加活动时间窗校验（meetingTime/start 之后才可签）；③ 产品确认"自助带码签到"可接受，则修正 V37/提交信息中"防自签"表述避免误导后续审计。

### V5-R1-3 [P2] 支付成功但组局满员/已关闭 → 仅 log.warn 不退款、不落补偿记录，资金处置完全依赖人工且无台账

- 文件: `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:1657-1678`（fulfillment PARTY case 的 `catch (BusinessException e)`）
- 代码:
  ```java
  } catch (BusinessException e) {
      log.warn("组局支付履约被业务拒绝(不重试, 需人工核对是否退款): ...", e.getMessage());
  }
  ```
- 问题: 当前实现选择"告警+人工退款 SOP"，可接受性评估：方向正确（吞 BusinessException 保 PAID 终态、避免 MQ 无效重投），但存在三个可触达面：① quotePartyPayment 满员预检与微信支付完成之间有分钟级窗口（预检只挡下单时点）；② 组织者可随时 `PUT /{id}/status` 关组局，遗留 PENDING 单仍可付（stale prepay 有效期 2h）；③ 用户经 stale prepay 以旧金额支付时被 `notifiedAmount` 比对拒收（金额不匹配抛异常→CAS 已 PAID 会回滚→钱已扣无履约）。三者结局都只有一行 warn，无补偿表记录，运营无台账可查，漏退即客诉。
- 建议: 在该 catch 中对"满员/已关闭/金额拒收"这类永久拒绝调用 `refundWithOrderNum(全额, orderNum)` 自动原路退（或至少 `paymentCompensationService.recordCompensation(..., "PARTY_REFUND_MANUAL", ...)` 落台账）；注意与 V5-R1-1 的通道口径区分（此处是系统主动退，不受"已占名额拒退"约束）。

### V5-R1-4 [P2] PARTY createPayment 无并发幂等约束：并发双击产生两笔可支付 PENDING 单 → 二次支付成"已付款无席位"且无自动退款

- 文件: `server/feige-service/src/main/java/com/feige/service/domain/payment/service/impl/PaymentServiceImpl.java:283-290`（微信主路径）、`:433-437`（天阙主路径）、`:1570-1616`（quotePartyPayment 查询式幂等）
- 代码:
  ```java
  case "PARTY" -> {
      PartyPaymentQuote quote = quotePartyPayment(bizId, userId);
      if (StringUtils.hasText(quote.reusableOrderNum())) { orderNum = quote.reusableOrderNum(); }
      serverAmount = quote.perPersonAmount();
  }  // 无 CAS 认领列、无 Redis 互斥键
  ```
- 问题: SECONDHAND/ERRAND 同期均以业务行 `isNull(orderPayNumber)` CAS 认领防并发重复下单，PARTY 因"Party 表无 orderPayNumber 列"（V36 注释明示）退化为纯查询式幂等——两个并发请求都查不到 PENDING 时各生成不同 orderNum、各建 PENDING PayRecord（pay_record 无 (userId,orderType,relatedId) 唯一约束），两笔都可拿到 prepay。用户付第一笔→正常入局；第二笔 prepay 2h 内仍可支付→回调 PENDING→PAID CAS 命中→joinParty 抛"已加入"→被 V5-R1-3 的 catch 吞掉→重复收款仅 warn。触发条件为下单瞬时并发（双击/重试），概率低但资金后果实打实。
- 建议: ① 短期：PARTY 下单加 Redis `setIfAbsent("pay:lock:PARTY:bizId:userId")` 互斥（与 createPaymentByTianQue 降级路径 BUG-14 同款）；② 中期：回调履约"已加入"分支中将同用户同组局其余 PENDING 单置为关闭态，杜绝 stale 可支付单。

### V5-R1-5 [P2] bbs_signupinfo 不在 MybatisPlusConfig.IGNORE_TABLES 且无 school_id 列 — 租户拦截器对该表全部 SQL（含 V37 新增 3 条）注入不存在列，静态推断运行期必然 SQL 报错（存量隐患，非本批次引入，但 V37 全部功能压在该表上）

- 文件: `server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java:39-70`（IGNORE_TABLES 仅含 `bbs_sign`，无 `bbs_signupinfo`，@Bean 无条件注册 TenantLineInnerInterceptor）；`server/feige-web/src/main/resources/db/migration/V32__r02_r03_r06_r07_ddl_followups.sql:65-76`（bbs_signupinfo 建表列为 `activityId`/`userId` 等 camelCase，无 school_id）；`server/feige-service/src/main/java/com/feige/service/domain/social/entity/SignUpInfo.java`（无 schoolId 字段）
- 问题: 项目自身先例（r07-BUG-2 bbs_announcement、v2-d2 bbs_loginrecord）已证明：不在 IGNORE_TABLES 且无 `school_id` 列的表，TenantLineInnerInterceptor 会给 SELECT/UPDATE/INSERT 追加 `school_id` 导致真实 MySQL 下 `Unknown column 'school_id'`。bbs_signupinfo 完全命中该特征——受影响的不止本批次新增的 `atomicVerifyById`/`backfillVerifyCode`（ SignUpInfoMapper.java:27-40）与 `getMySignUp`/`verifyByCode` 的 wrapper 查询，还包括存量 `atomicCheckIn`/`signUp insert`。单测全绿是因为 mock 了 mapper。本批次未改变该暴露面（新语句与旧语句同因），故定 P2 存量项而非本批 P0/P1；但不实测核实，V37 的防自签与核销功能在生产等于不可用。
- 建议: ① 将 `bbs_signupinfo` 加入 IGNORE_TABLES（活动归属校验已由 SignUpActivity.schoolId + ensureActivitySchool 承担，该表本就无租户语义）；② 在有真实 MySQL 的环境跑一遍 sign-up → my-signup → verify 全链路复核；若实测一直正常请回头修正本条结论（说明存在未识别的豁免机制）。

### V5-R1-6 [P2] 存量 price>0 组局被静默升级为"必须在线支付才能加入"，V36 注释"存量组局 price 默认 0/NULL"的兼容前提对 price>0 旧数据不成立

- 文件: `server/feige-web/src/main/resources/db/migration/V36__party_paid_join_and_secondhand_delivery.sql:44-48`（兼容性说明）；`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/PartyServiceImpl.java:150-158`（price>0 ⇒ 强制 hasPaidRecord）；`server/feige-web/src/main/java/com/feige/web/controller/PartyController.java:50-52`（T3.4 注释：price 原语义为可空展示性"每人费用"）
- 问题: price 列在 V36 之前即存在且创建时可填任意值（PartyCreateDTO.price 无 @DecimalMin 约束），旧生态里它只是详情页展示的 AA/费用说明；V36 上线后任何存量 price>0 组局的新加入者都会被 joinParty 以"请先完成支付"拒绝，且该费用走平台代收（组织者无任何结算链路）。属于对存量数据的隐性行为变更，无数据盘点、无灰度开关。
- 建议: ① 上线前按 `SELECT count(*) FROM bbs_party WHERE price>0` 盘点存量影响面；② 中期引入显式 `charge_mode`(免费/线下AA/在线收费) 列替代 `price>0` 隐式语义，旧数据迁移时默认线下；③ PartyCreateDTO 补 `price >= 0` 约束。

### V5-R1-7 [P3] deliveryNo 无字符白名单；自动确认收货倒计时（finishTime=支付时刻）与 delivered_time 完全不联动

- 文件: `server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondhandServiceImpl.java:358-390`（markDelivered）；`:660-699`（autoConfirmEscrow 按 finishTime 扫描）；`server/feige-web/src/main/java/com/feige/web/controller/SecondhandController.java:145-168`
- 问题: ① 运单号仅 trim + 长度≤64，控制字符/换行/emoji 均可入库（前端 Vue 默认转义，风险低但脏数据会进物流复制场景）；② 二手担保的 7 天自动确认倒计时在支付回调时以 `finishTime=now` 启动，markDelivered 不写也不顺延 finishTime——卖家第 6 天才发货，买家确认窗仍只剩 1 天，容易引发"刚发货就被自动放款"纠纷。状态机本身（orderState=2 + escrowState=0 CAS、同单号幂等、3/4/1/2 态锁定）正确。
- 建议: ① 增加 `[\x21-\x7e\u4e00-\u9fa5A-Za-z0-9-]` 类白名单或至少剔除控制字符；② 产品层面决策 deliveredTime 是否重置 autoConfirm 截止（若做，需同步写 finishTime 并说明与 7 天兜底的取舍）。

### V5-R1-8 [P3] 6 位核销码同活动撞码时按"最早创建 state=0"核销，可能核销到错误的人；uk 退化场景 selectOne 有多行风险

- 文件: `server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SignUpServiceImpl.java:219-241`（verifyByCode 取最早 state=0）、`:263-272`（generateActivityUniqueCode 5 次重试后容忍撞码）；`server/feige-web/src/main/resources/db/migration/V32__r02_r03_r06_r07_ddl_followups.sql:78-88`（存量重复时 uk_signupinfo_activity_user 退化为普通索引）
- 问题: 1M 码空间、活动内去重仅 5 次重试且"检查+写入"非原子，n 人活动生日碰撞概率约 n²/2M（200 人 ≈ 2%）。撞码后果：组织者核销 A 出示的码时命中更早创建的 B（B 被签到、A 核销失败），作者已在注释中声明可接受——维持 P3 仅提示：报名人数大的活动建议升 8 位或加姓名后两位二次确认。另：若存量重复数据使 uk 退化为普通索引，`checkIn`/`getMySignUp`/`cancelSignUp` 的 `selectOne` 可能 TooManyResultsException（存量边界，一并登记）。
- 建议: 大容量活动扩码长；核销返回命中人姓名让组织者口头确认后再提交（二次确认模式）；清理存量重复行后恢复唯一索引。

---

## 正确项（逐条带过）

1. **金额服务端取值与时机**：组局无编辑端点（仅 create/status/leave/join），price 发布后不可变，无"改价后旧支付单"窗口；微信/天阙两主路径金额均取 `quotePartyPayment`（服务端 price）；price≤0 免费组局拒建支付单、发起人本人拒付——正确。
2. **PENDING 复用与金额防篡改**：复用原 orderNum 时 `executeWeChatPayment/executeTianQuePayment` 会同步刷新 PayRecord.amount/orderType/relatedId；回调 `notifiedAmount` 与本地 amount 严格比对，stale prepay 金额不符拒绝履约——正确。
3. **重复 createPayment（单线程）**：PAID 历史→抛 ORDER_ALREADY_PAID 引导直接 join；PENDING→复用订单号不重复建单——正确（并发面见 V5-R1-4）。
4. **joinParty PAID 口径一致性**：写入侧 orderType='PARTY'/relatedId=partyId/payState=PAID 与 `hasPaidRecord(userId,'PARTY',partyId)` 完全一致；回调同事务内 CAS 写 PAID 后 joinParty 同连接可见；payRecordService 未注入时 fail-closed——正确。
5. **支付未 join 的补偿路径**：已 PAID 用户直接调 `POST /v1/party/{id}/join` 即可入局（joinParty 放行），quotePartyPayment 的拒绝文案与该路径闭环——正确。
6. **joinParty 与回调并发双占**：`uk_party_user`（V7）唯一键 + DuplicateKeyException→业务异常 + 名额 CAS `lt(num_join,maxNum)` + 事务回滚自动还名额；被踢（state=0）用户可付费重入、CAS state 0→1——正确。
7. **履约异常分流**：PARTY 分支通用异常上抛走 afterCommit FULFILL_RETRY 重试管线，relatedId 缺失单独 error 告警，回调/MQ 重投经 hasJoined 幂等命中——正确（BusinessException 吞标的永久拒绝面见 V5-R1-3）。
8. **V37 核销 CAS 与语义**：atomicVerifyById 按主键 `state=0` CAS、atomicCheckIn 同步回写 `checked_in_time=NOW()`，与核销路径语义一致；存量 state=1 无时间不影响 countCheckedIn（按 state 统计）——正确。
9. **懒生成并发安全**：`backfillVerifyCode` 以 `verify_code IS NULL` CAS 回写，失败方重读最新值，两请求并发 backfill 无覆盖——正确。
10. **V36/V37 迁移质量**：补列/补索引均 information_schema 检查 + PREPARE/EXECUTE 幂等；默认值 NULL 合理；idx_signupinfo_activity_code(activityId,verify_code) 与核销查询匹配；U36/U37 回滚幂等且内容完整；`check-migration-consistency` 通过（37 migrations, latest V37）——正确。
11. **权限与限流档位**：/verify 鉴权（ownerId 比对 + SecurityUtils.isAdmin 绕过）与 participants 端点同口径；verify 30/60s、check-in 10/60s、delivery MODERATE(10/60s)，档位合理——正确。
12. **V36 发货状态机**：卖家本人 + orderState=2 + escrowState=0 CAS 写入；escrow 1(已放款)/2(已退款)/3(退款申请中)/4(仲裁中) 全部锁死单号更正，与担保状态机一致；实体补列经实体自动透出——正确（仅 V5-R1-7 两点提示）。
13. **回归项**：存量无码活动 checkIn 行为不变（verifyRequired=false 直签）；免费组局容量/性别限制逻辑不受影响；bbs_second_hand_order/bbs_party_join 均有 school_id 列，租户拦截器注入有效不报错（bbs_signupinfo 见 V5-R1-5）；pay_record 高频查询可走 idx_userId 前缀——正确。

---

## 统计

**共 8 项：P0=0，P1=2（V5-R1-1 组局退款零校验零联动 / V5-R1-2 防自签目标未达成），P2=4（V5-R1-3 满员告警无退款台账、V5-R1-4 PARTY 下单无并发幂等、V5-R1-5 bbs_signupinfo 租户拦截器隐患、V5-R1-6 存量 price>0 语义变更），P3=2（V5-R1-7 deliveryNo/自动确认联动、V5-R1-8 撞码）。正确项 13 条带过。**
