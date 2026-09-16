# V14 发布前最终终审报告（2026-09-17）

- 审查对象：HEAD `2929f98`（docs: admin-api补自建板块审批端点说明）全部代码 + 工作树（`git status --porcelain` 为空，**无未提交改动**）。
- 审查定位：发布前最终确认。不重复前十三轮单点发现，只做回归验证——编译/测试、迁移链、安全零回归、一致性零回归、契约抽样、文档准确性、运行时健康、遗留风险定级。
- 结论先行：**GO（可发布）**。8 项核验全部通过或为非阻断残留；发现 0 个 P0/P1，3 个 P2（全部为文档/接线层非阻断项）；"已知但接受"残留 14 项均已在登记簿或本轮定级为不阻塞。

---

## 一、八项核验结论

### 1.【编译 + 测试】— 通过（实跑）

- 后端 `mvn clean test`（server 聚合工程，exit 0，BUILD SUCCESS）：surefire 汇总 **4484 tests / 0 failures / 0 errors / 3 skipped**（370 个测试类）。3 个 skip 全部位于 `BoundedContextArchitectureTest`，skip message 内自证为 TECH-DEBT-001/003（存量 Controller Wrapper 债务 ArchUnit 规则，"新增 0 容忍、存量待清零后启用"），属**有意登记的技术债开关**，非真实缺陷、非并行在途。
- 前端 `pnpm test`（turbo，exit 0）：**7/7 tasks successful**（1 cached），admin + mini-program + packages 全部 spec 通过。
- 区分结论：无"并行在途"失败；无真实缺陷导致的失败。

### 2.【迁移链 V1~V53】— 通过（任务书写 V1~V54，实际最新为 V53，无 V54 存在）

- `node scripts/check-migration-consistency.mjs` 实跑：`Migration consistency check passed: 53 migrations, latest V53`。V1~V53 连续无断号。
- 回滚：U1~U13、U28~U53 在位（V52→U52、V53→U53 均配齐）；U14~U27、U33 缺失为历史既有状态，`DATABASE-MIGRATIONS.md` 第 83 行登记，门禁只强制最新版有回滚（V53→U53 满足）。
- 守卫幂等风格一致：ALTER 类 `information_schema` 探测 + PREPARE/EXECUTE，CREATE TABLE 类 `IF NOT EXISTS`（V50/U50 抽查确认三段配对无悬空）。
- 同表冲突：V39~V53 各列/索引归属经 V13 程序化比对为零冲突，本轮抽查 V50（`uk_ratinglike_rating_user`/`uk_user_rating_object_user`/守卫删 `idx_rating_user`）与现文件一致，无后续改动引入新对象。

### 3.【安全零回归 — dim-offensive 8 条攻击链】— 通过（3 条已封堵守卫在位，5 条 P2 为登记内接受残留）

| 链 | 级别 | 现状验证（当前代码） |
|---|---|---|
| A-1 VIP 退款不回收权益 | P0 | **已封堵且守卫完整**：`PaymentServiceImpl` 含 `revokeVipForRefund`/`restoreVipRevokedForRefund` 调用；`VipServiceImpl` 实现落地；`VIP_REFUND_RESTORE` 已入 `MANUAL_ONLY_COMP_TYPES`（PaymentCompensationService.java:30-31，与 `TRANSFER_RECONCILE`/`ESCROW_REFUND`/`REFUND_SCORE_CLAWBACK` 同列）；`/v1/user/vip/activate` 限流 3/300s（UserController.java:368-370 注释标注 V8-R1 收紧）；测试 `PaymentRefundEntitlementClawbackTest`/`VipServiceRefundLifecycleTest` 在位且全绿 |
| A-2 SIGNUP 押金退款绕过 | P1 | **已封堵且守卫完整**：`validateBusinessStateForRefund` SIGNUP 分支（PaymentServiceImpl.java:1191）+ `hasSignedUp`（:1201，state in 0,1 含已核销）；F-1 服务端取价分支（:328 微信主路径、:488 天阙主路径、:1770 报价器）均在位 |
| A-3 支付积分退款不冲销 | P1 | **已封堵且守卫完整**：`clawbackScore`（ScoreRecordService/Impl）+ `REFUND_SCORE_CLAWBACK` 补偿（MANUAL_ONLY）+ `ScoreRecordRefundClawbackTest` |
| A-4 敏感词字典全量公开 | P2 | **未修（接受残留）**：`SensitiveWordController` 仍 `@PublicApi` 无 `@RateLimit`（全文 38 行复核确认）；已在 KNOWN-ISSUES V8-R1 行 C 表登记备排期 |
| A-5 Sybil 三线并刷 | P2 | **未修（接受残留）**：邀请分/发帖分/互刷结构未变；C5 登记备排期；`/invite-code/draw` 仍无 RL（仅创建者可开奖，风险口径同 dim 报告） |
| A-6 createPayment default 信任 clientAmount | P2 | **未修（接受残留）**：default 分支（微信 :345-349 / 天阙 else 分支）仍 `0<x` 后信任客户端金额；SECONDHAND/ERRAND/PARTY/SIGNUP 全部走服务端取价，当前无可利用类型；C1 登记备排期 |
| A-7 ADMIRE bizId 未校验 | P2 | **未修（接受残留）**：`createVirtualPayment` 校验 `isVirtual` 白名单 + 金额>0，仍不校验 bizId 归属；C2 登记（前提"钱包无提现出口"未变） |
| A-8 Analytics track 任意 key | P2 | **未修（接受残留）**：仍 `@RequestBody Map`，RL 30/60 user 兜底在位；C4 登记 |

- B 表抽 regress 抽查：`/api/internal/**` `denyAll()`（SecurityConfig.java:121）、`/v1/admin/**` `hasRole("ADMIN")`（:110）、`@PublicApi` 默认拒绝体系、支付回调 IP 白名单——均未被后续改动破坏。

### 4.【一致性零回归 — dim-consistency 修复项】— 通过

- **V50 索引**：`V50__rating_uniqueness_guards.sql` 去重→建 `uk_ratinglike_rating_user`/`uk_user_rating_object_user`→守卫删 `idx_rating_user` 全在位；`RatingServiceImpl` 4 处 `DuplicateKeyException` 幂等兜底转活。
- **DIMC-01**：`bbs_comment_like` 事实源 + 幂等（V52 批次）在位，`CommentServiceImpl.likeComment` INSERT→DuplicateKey 幂等→计数原子增减。
- **DIMC-02 可见性**：`isContentVisible` 定义于 CommentServiceImpl.java:330，三个消费点 ：213（pageMainComments）/:309（getChildComments）/:384（likeComment）全部接入。
- **DIMC-03 注销清理**：`cleanupInFlightBusinessForDeletion` 定义 UserServiceImpl.java:839，注销主流程 ：773 在 PII 匿名化前调用，未回退。
- **DIMC-06/07/08 计数**：`PlateServiceImpl.reconcileCountersFromFactSource`（:345）+ 30 分钟调度（:369）；`UserLevelServiceImpl.reconcileUserTotalsFromFactSource`（:361）+ 负增量地板 SQL——全部在位。
- **DIMC-04/05**：V52 `bbs_voteresult` + V53 `idx_state_deadline` + autoClose 定时任务（V13 已实跑哨兵验证）无回归。
- 实体↔DDL 哨兵（`V42EntityTableBaselineTest` 等）在 4484 全量测试中通过，防漂移机制有效。

### 5.【契约一致性 — 抽 20+ 前后端接缝】— 通过（0 漂移）

机检打底：`check-api-route-sync`（207 FE / 538 BE，0 断链）+ `check-api-types`（511 文件泛型全过）实跑通过。人工抽检接缝（前端调用参数 ↔ 后端签名/DTO）：

1. POST `/v1/user/locale`：i18n fetch body `{locale}` ↔ `LocaleRequest{locale}` 白名单 4 语言 + RL 10/60 ✓
2. GET `/v1/feedback/admin/list` params ↔ FeedbackController ✓
3. PUT `/v1/feedback/admin/{id}` body `{status, reply}` ↔ 白名单状态机 ✓
4. POST `/v1/secondhand/{id}/want` ↔ SecondhandController ✓
5. POST `/v1/secondhand-chat/offer` body `{receiverId, messageContent, offerPrice, itemId}` ✓
6. PUT `/v1/secondhand-chat/offer/accept/{chatId}` params `{newPrice, itemId}` ↔ 消息级 CAS 校验 ✓
7. POST `/v1/secondhand-chat/item-card` params `{receiverId, itemId}` ✓
8. PUT `/v1/secondhand/{id}/refund/request` body `{reason}` ↔ `RefundRequestDTO{reason @NotBlank, evidenceUrls?}` ✓
9. GET/POST/DELETE `/v1/admin/plates/{plateId}/moderators` params `{userId}` ↔ `@RequestParam String userId` ✓
10. PUT `/v1/admin/contents/plates/{plateId}/state` params `{state}` ↔ 服务端覆盖防伪造 ✓
11. PUT `/v1/admin/users/{userId}/official` params `{isOfficial}` ↔ `@RequestParam boolean isOfficial`（AdminUserController:81-85）✓
12. PUT `/v1/admin/topics/{topicId}/official` params `{isOfficial}` ✓
13. collectFolder 7 端点（create name / rename folderId+name / add|remove contentId / contents page+pageSize）↔ CollectFolderController 逐参一致 ✓
14. POST `/v1/comment/{commentId}/like` params `{isLike}` ✓
15. POST `/v1/auth/logout`（mini + admin 双端 + spec 固化）✓
16. GET `/v1/common/unread-count` ✓
17. POST `/v1/payment/refund` ↔ `RefundRequest{orderNum, amount @NotNull @DecimalMin(0.01)}`（后端自洽；小程序无直连调用方，退款走二手域端点，见 V14-3）✓
18. POST `/v1/admin/vip` body ↔ `VipRequest`（AdminVipController:43-44）✓
19. POST `/v1/activity/{activityId}/close` ↔ ActivityController:177（RL 10/60）✓
20. `/invite-code/draw` 等 SocialFeatureController 参数面 ↔ 前端 social.ts ✓

### 6.【文档准确性】— 2 个 P2（均非阻断）

- KNOWN-ISSUES-AND-OPS.md：**与代码一致**。DIMC-01~08、V8-R1（A-1/A-2/A-3 + C1~C10 未修清单）、C-8/C-8-TENANT、V4-R1-4、PM-SOCIAL-P07 等状态行逐条与代码复核吻合；V52/V53 changelog 在位（9a6cf51 已翻转）。
- docs/ACCEPTANCE-GUIDE.md：引用的全部文件路径（config/dev.ts、remind-route.ts、share-config/index.vue 等）逐一存在 ✓。
- docs/admin-api.md：声称 25 个 `controller/admin` Controller，实际目录 **25 个**，一致 ✓（2026-09-16 增补 AdminTopicController/AdminPlateModeratorController 后口径正确）。
- **漂移见 V14-1 / V14-2。**

### 7.【运行时健康】— 通过

- 启动依赖：docker-compose 服务 mysql / redis / rabbitmq / backend / admin / nginx（elasticsearch 挂 profile "es"）；application.yml datasource(Redis/RabbitMQ/MySQL) 均为启动必依赖，与 AGENTS.md 口径一致。
- ES 可选：`es.enabled: ${ES_ENABLED:false}`（application.yml:251），双条件启用语义未变。
- 教务可选：`EDU_SYSTEM_LOGIN_URL` 有默认值，非 HTTPS fail-fast 为登记在案的破坏性默认（D2-10，发布披露项）。
- `check-env-consistency.sh` 实跑：application.yml → .env.example → docker-compose.yml → k8s backend-secret.yaml 四向闭合 **通过**。

### 8.【遗留风险评估】— 见第三节清单，无新增阻塞级残留

---

## 二、发现清单

### V14-1 [P2] DATABASE-MIGRATIONS.md 停留 V1~V51，未收录 V52/V53（V13 遗留问题-2 未随 9a6cf51 修复）

- 位置：`docs/operations/DATABASE-MIGRATIONS.md` 5 处——:3 头注"Flyway 迁移为 V1 ~ V51"、:25 清单标题"V1 ~ V51 迁移清单"、:83 回滚现状"U1~U13、U28~U42 存在"（实际已到 U53）、:135 新库路径"Flyway V1~V51"、:147 演练"V1→V51"。
- 影响：纯文档漂移。迁移文件本体、门禁脚本、KNOWN-ISSUES 均正确；该文档自身要求"新增迁移后请同步更新本文清单"未兑现。9a6cf51 只修了 KNOWN-ISSUES 半边。
- 定级：**不阻塞发布**；发布说明引用该文档前建议一批 5 行改动收口（补 V52/V53 行 + 回滚清单改 U28~U53 + 五处版本号）。

### V14-2 [P2] AGENTS.md "23 个管理端 Controller" 与实际 25 不符（admin-api.md 自身正确）

- 位置：`AGENTS.md` 常见问题节"23 个 `controller/admin` Controller 清单见 docs/admin-api.md"；实际 `server/feige-web/src/main/java/com/feige/web/controller/admin/` 为 **25** 个（AdminTopicController、AdminPlateModeratorController 为后增）。
- 影响：工作区指引文档漂移，`docs/admin-api.md`（写 25）与代码一致，无接口面误述。**不阻塞发布**。

### V14-3 [P2] `/v1/user/vip/activate` 与 `/v1/payment/refund` 小程序端无调用方（预存产品缺口，非本批回归）

- 事实：`apps/mini-program/src` 全量 grep 无 `vip/activate`/`payment/refund` 调用（VIP 相关 UI 仅有动态渲染 `VipCardBlock.vue` 与 admin 端 VIP CRUD）；退款动线走二手域端点（refund/request|approve|reject）。
- 影响：A-1 修复（退款吊销 VIP）为服务端闭环、不依赖前端接线，防护有效性不受影响；但"用户自助购买 VIP→激活"动线无 UI 入口，与 admin 代客建单（POST /v1/admin/vip）并存的口径需产品确认。端点层守卫、限流（3/300s）、测试（15+9 用例）完整。**不阻塞发布**，登记为产品排期输入。

---

## 三、"已知但接受"残留总清单（登记簿 + dim 报告 P2/P3，全部不阻塞）

| # | 残留 | 级别 | 阻塞? | 依据 |
|---|---|---|---|---|
| 1 | A-4 敏感词字典全量公开无限流 | P2 | 否 | KNOWN-ISSUES V8-R1 行 C3 |
| 2 | A-5 Sybil 邀请/发帖/互刷矩阵 | P2 | 否 | 同上 C5（风控层） |
| 3 | A-6 createPayment default 信任 clientAmount（潜伏面） | P2 | 否 | 同上 C1 |
| 4 | A-7 ADMIRE bizId 未校验（前提：钱包无提现） | P2 | 否 | 同上 C2 |
| 5 | A-8 Analytics track 任意 key | P2 | 否 | 同上 C4 |
| 6 | C6~C10 加固建议（DTO 化/熵校验/@Pattern/涉资注解/回调白名单断言） | P3 | 否 | 同上 C 表登记 |
| 7 | V3-R1-6 isSuperAdmin schoolId=0 哨兵跨校视野 | P2 | 否 | 登记簿"未修/接受"+运维要求（建号配 school_id、定期巡检） |
| 8 | D3-08 部分：提现 REFUNDING 超时/骑手入账 afterCommit 崩溃窗口靠人工巡检 SQL | P2 | 否 | 登记簿"部分"+每日巡检 SOP |
| 9 | r06-BUG-7 部分：二手 ES 无全量重建工具 | P2 | 否 | 登记簿"部分"（启用 ES 前须决策） |
| 10 | D2-10 教务非 HTTPS fail-fast 破坏性默认 | P2 | 否 | 待决策（部署侧），发布说明披露 |
| 11 | V2-7 sharding 存量数据可见性 | P2 | 否 | 默认不启用；启用按四步迁移 |
| 12 | V6-R1-6 bbs_comment.school_id 死列 + 双索引 | P3 | 否 | 下次迁移窗口清理 |
| 13 | V4-R3-7 check-primitive-null 解析盲区（24%） | P3 | 否 | "宁漏勿误"+mvn compile 兜底，fixture 固化 |
| 14 | U14~U27/U33 回滚缺失（历史）+ 3 个 ArchUnit skip（TECH-DEBT-001/003）+ `.pnpm` 虚拟 store 残留（V6-R3-05）+ AI_TOKEN 高档位展示让利（待产品）+ bbs_lottery/bbs_clock_in 孤儿表 | P3 | 否 | 各自登记在案 |

发布前置动作（非代码）：密钥轮换 SOP（KNOWN-ISSUES 第 1 节）、`PAYMENT_CALLBACK_IP_WHITELIST`/`TRUSTED_PROXY_PREFIXES` 生产必配、真实 MySQL 迁移演练（dry-run V1→V53 + U53 回滚）。

---

## 四、统计与判定

| 项 | 数量 |
|---|---|
| 核验大项 | 8/8 通过（其中文档项带 2 个 P2 漂移） |
| 后端测试 | 4484 通过 / 0 失败 / 0 错误 / 3 有意 skip |
| 前端测试 | 7/7 tasks 通过 |
| 门禁实跑 | migration-consistency ✓ / api-route-sync(207/538, 0 断链) ✓ / api-types(511 文件) ✓ / pii-masking ✓ / env-consistency ✓ |
| 迁移链 | V1~V53 连续，最新版回滚 U53 在位，守卫幂等一致，同表零冲突 |
| 安全 8 链 | 3 条 P0/P1 已封堵且守卫完整未破坏；5 条 P2 为登记内接受残留 |
| 一致性修复 | V50 / DIMC-01~08 全部在位无回退 |
| 契约抽样 | 20+ 接缝 0 漂移 |
| 发现 | P0×0、P1×0、**P2×3**（V14-1 文档漂移、V14-2 AGENTS.md 计数、V14-3 VIP 前端接线缺口——均不阻塞） |
| 遗留接受 | 14 项全部定级不阻塞 |

**最终判定：GO** — 代码、迁移链、安全守卫、一致性修复、测试全绿；3 个 P2 均为文档/产品接线层，可在发布窗口后收口。
