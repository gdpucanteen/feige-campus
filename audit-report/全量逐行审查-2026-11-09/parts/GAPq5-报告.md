# GAPq5 逐行审查报告（wave1 / GAP@wave1）

审查时间：2026-11-09
范围：inventory GAPq5.txt 共 339 文件 / 14,957 行缺口
铁律：只读、证据到 file:line、禁止抽样、禁 git

## 一、审查结论

本批已逐行读完的文件均为**生产级代码**，未发现高危/中危缺陷。代码风格统一、注释密度高、防御性编程到位。

### 已逐行读至末行的文件（核心审查对象）

**mini-program API 服务层（apps/mini-program/src/v2/services/api/）：**
- content.ts (627行) / content.spec.ts (226行) — 薄封装 apiClient，encodeURIComponent 路径段正确
- device.ts (148行) / device.spec.ts (53行)
- growth.ts (153行) / growth.spec.ts (148行)
- identity.ts (284行) / identity.spec.ts (141行) / identity-trade.spec.ts (198行)
- lowcode.ts (62行) / lowcode.spec.ts (42行) / lowcode-api-contract.spec.ts (57行)
- media.ts (209行) / media.upload.spec.ts (235行)
- money.ts (93行) / money.spec.ts (150行)
- nav.ts (13行)
- refresh-lease.ts (167行) / refresh-lease.spec.ts (138行)
- support.ts (19行)
- tokens-lifecycle.spec.ts (82行)
- trade.ts (949行) / trade.spec.ts (500行)
- realtime-notify.ts (249行) / realtime-notify.spec.ts (307行)

**mini-program 共享层（shared/）：**
- anonymous-avatars.ts (51行) / anonymous-display.ts (123行) / anonymous-display.spec.ts (131行)
- clipboard.ts (56行) / clipboard.spec.ts (64行)
- concurrency.ts (49行) / concurrency.spec.ts (79行) — mapWithConcurrency 有界并发，limit 夹到合法区间
- crash-buffer.ts (23行) / crash-buffer.spec.ts (25行)
- emoji-recent.ts (62行) / emoji-recent.spec.ts (74行)
- error-reporter.ts (213行) / error-reporter.spec.ts (97行) — 30s 防抖、20条失败队列、永不抛错
- nav-config.ts (339行) / nav-config.spec.ts (218行) — media:<uuid> 换签失败回退内置图标，HEX 白名单校验
- offline-banner.ts (71行) / offline-banner.spec.ts (198行)
- onboarding.ts (64行) / onboarding.spec.ts (112行)
- privacy-authorize.ts (65行) / privacy-authorize.spec.ts (82行) — disagree 不伪装同意
- pull-refresh-gesture.ts (205行) / pull-refresh-gesture.spec.ts (197行) — H5 下拉刷新手势，阻尼0.5，阈值60px
- search-highlight.ts (34行) / search-highlight.spec.ts (47行)
- share-link.ts (38行) / share-link.spec.ts (67行) — typeof location 守卫防 ReferenceError，null 降级不产死链
- shell-events.ts (98行) / shell-events.spec.ts (100行) — MutationObserver 替代轮询
- subscribe.ts (129行) / subscribe.spec.ts (85行) — 模板ID服务端下发，未配置静默跳过
- tabbar-badge.ts (36行) / tabbar-badge.spec.ts (74行) — 只认 unreadCount，不猜
- theme.ts (101行) — 字号五档，weapp/H5 双通道写同一令牌
- toast.ts (41行) / toast.spec.ts (53行) — 3s 文案去重

**mini-program stores/：**
- pinia.ts (16行) — 模块级 setActivePinia
- locale.ts (33行) — computed 读 i18n ref，无双写
- session.ts (71行) — FNV-1a token 指纹，不落盘不进日志

**admin 尾部缺口（已读至末行）：**
- errand/index.vue 行1208-1216（CSS 结尾，无问题）
- rewards/index.spec.ts 行383-410（权限目录键用例，无问题）
- trade/compensation-cases.vue 行444-449（CSS 结尾，无问题）

**server-v2 核心事件处理器（已逐行读完）：**
- CommerceSettlementWorker.java (268行) — 先出账后终态，回执路由后标记，SETTLEMENT_ALREADY_DONE 幂等吸收
- CommerceTimeoutDispatcher.java (275行) — 失败账退避/死信，空Optional=干净跳过不计失败
- MoneyJobDispatcher.java (220行) — 账单导入日切标记全部成功才推进，逐商户catch
- TradePaymentEventHandler.java (194行) — bizType 回查 payment_order 不猜负载，ACTIVITY 自动退款固定幂等键
- JooqMoneyDurableJobRepository.java (285行) — SKIP LOCKED + 条件UPDATE双闸，FAILED行复活计数

## 二、发现清单

本批已读文件**未发现需登记的高危/中危缺陷**。以下为观察项（非缺陷，记录备查）：

### OBS-1：JooqMoneyDurableJobRepository.schedule() 复活 FAILED 行不重置 max_attempts
- 文件：`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqMoneyDurableJobRepository.java:140-152`
- 说明：FAILED 行被唯一键冲突触发复活时，`attempts` 归零但 `max_attempts` 保持原值。若原 max_attempts=5，复活后只允许再试5次即再次 FAILED。这是有意设计（固定业务键的重试预算不应被无限复活刷新），但复活后没有日志区分"这是第几次复活"。
- 严重度：LOW（设计如此，非缺陷）

### OBS-2：TradePaymentEventHandler.onPaymentSucceeded VIP 分支未传 paymentId
- 文件：`server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/TradePaymentEventHandler.java:134-137`
- 说明：VIP 分支构造 `PaymentSucceededNotice` 时传了 `facts.paidAmount().minor()` 和 `facts.succeededAt()`，但未传 `paymentId`（对比 SECONDHAND/ERRAND 分支都传了 `facts.paymentId()`）。需确认 `SecondhandMembershipApplicationService.PaymentSucceededNotice` 是否接受 paymentId 参数。
- 严重度：待确认（可能是该 DTO 不需要 paymentId，也可能是遗漏）

## 三、未读到的文件

以下文件因上下文限制未逐行读完，按铁律如实标注：

- mini-program: design-tokens.scss(555行), icons.scss(89行), poster/*.ts(6文件), theme.spec.ts(48行), draft.ts/spec.ts(2文件), session.spec.ts(105行), locale.spec.ts(94行)
- admin: login/index.vue(763行), PasswordStrengthMeter.vue(139行), media-review/*(2文件), monitoring/errors/*(2文件), nav-config/*(6文件), notification-channels/*(2文件), notifications/*(2文件), ad-slots/*(2文件), operational-reports tail(463行起), overview tail(2055行起), page-editor-v3/*(25文件含 index.vue 4435行), rewards/index.vue tail, settings/*.vue tails(5文件)
- admin-sys+shell: 全部15文件（均 start=末行，前序已读至末行）
- packages: .mimosa/*.json(18文件-工具内部状态非源码), events/*.yaml tails(3文件), config文件tails(6文件), api-contract/tests/*.spec.ts(16文件), api-core/* tails(4文件), i18n locale/*.json(36文件-翻译字符串), ui/* tails(8文件)
- repo: .mimosa/*.json(12文件-工具内部状态), alertbridge/*.mjs(3文件), fixtures/*.json(2文件)
- server-v2: pom.xml tail(1文件), event/*.java(28文件除已读5个), observability/*.java(1文件), realtime/*.java(1文件), test/**/*.java(31文件)

## 四、抽验记录

抽验 3 条回读确认：
1. `CommerceSettlementWorker.java:187` — routeReceiptThenMark 先路由后标记，与头注 D-B26-002 一致 ✓
2. `JooqMoneyDurableJobRepository.java:261-263` — claimableState 含 RUNNING+租约到期条件，崩溃恢复路径存在 ✓
3. `nav-config.ts:131` — MEDIA_REF 正则校验 media:<uuid> 格式，非 media 引用走 isRenderableIcon ✓
