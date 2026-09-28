# 管理端接口清单

> **历史归档（V2-only）**：本文描述旧应用的 `/v1/admin/**` 接口，不代表当前管理端 API。V2 唯一契约以 [`../packages/api-contract/openapi.yaml`](../packages/api-contract/openapi.yaml) 为准；禁止将本文中的旧路由用于新代码、测试或发布检查。

> 适用版本：以当前工作树为准（2026-09-14 编写，2026-09-16 增补：话题运营 AdminTopicController、版主任免 AdminPlateModeratorController、用户官方标识与信用分相关说明；历史基线为 `9a4a04d`）。清单由 grep `server/feige-web/src/main/java/com/feige/web/controller/admin/` 下全部 25 个 Controller 的 `@RequestMapping` / `@GetMapping` 等注解生成，参数摘要取自方法签名。新增/修改管理端接口时请同步本文，或按第 6 节用 `scripts/export-openapi.sh` 导出 OpenAPI 后比对。
>
> 相关文档：[发布与回滚手册](./operations/RELEASE-AND-ROLLBACK.md) · [已知问题与运维事项](./operations/KNOWN-ISSUES-AND-OPS.md) · [审计报告索引](./README.md)

---

## 1. 权限模型

| 项 | 现状 | 依据 |
|---|---|---|
| 统一前缀 | `/v1/admin/**`（`AdminMonitorController` 直接挂在 `/v1/admin` 下） | 各 Controller `@RequestMapping` |
| 类级权限 | 25 个 Controller 均为 `@PreAuthorize("hasRole('ADMIN')")`；仅 `AdminSchoolController` 为 `hasAnyRole('ADMIN','SUPER_ADMIN')` | 类注解 |
| ROLE_ADMIN 来源 | 管理员登录 `POST /v1/auth/admin/login`（含 2FA）成功后 `jwtUtils.generateAccessToken(userId, "admin", schoolId)`；`JwtAuthenticationFilter` 把 JWT `role` claim 映射为 `ROLE_ADMIN`。登录准入条件：`userType == 9`，或 `userType >= 3` 且 userId 在 `@Value("${feige.admin.user-ids:}")` 白名单内（该键未在 `application.yml` 透传，经 `.env.example` 声明的 `FEIGE_ADMIN_USER_IDS` 由 Spring 宽松绑定注入，默认为空即仅 `userType=9` 可登录） | `AuthController.adminLogin` / `generateAndReturnTokens` |
| SUPER_ADMIN 现状 | `SecurityUtils.isSuperAdmin()` 有**两条可达路径**：① JWT role=`SUPER_ADMIN`（预留——当前登录链路只签发 `role="admin"`，grep 全仓无任何代码签发 `super_admin`）；② `ROLE_ADMIN` 且 JWT `schoolId=0`/空——`AuthController.generateAndReturnTokens` 对 `schoolId` 为空的管理员兜底为 `0`，而 `school_id=0` 在本系统约定为"平台全局"，因此**平台级管理员（schoolId 为空或 0 的 admin 账号）登录后即命中跨校分支**，四个租户敏感接口（积分记录/七日情侣/邀请码参与者/AI 用量）的跨校查询对其真实可达；各校管理员（`schoolId≠0`）不受影响，仍按本校过滤 | `SecurityUtils.isSuperAdmin`（两条路径注释）；`AuthController.generateAndReturnTokens`；grep 全仓无 `"super_admin"` 签发 |
| 租户范围 | 带 `schoolId` 参数的列表接口：超管（`ROLE_SUPER_ADMIN` 或 `ADMIN`+`schoolId=0`）按参数、`null` 为全量；普通管理员（`schoolId≠0`）强制 JWT `schoolId` | `AdminScoreController.resolveSchoolScope` 等 |
| 限流 | 状态变更类接口多带 `@RateLimit(key="user", limit=10, window=60)`（帖子/评论/用户/跑腿/任务单/组局/阈值等） | 方法注解 |
| 返回格式 | `CommonResult<T>`；分页统一 `PageResult<T>`（`page`/`pageSize`，个别为 `size`） | — |
| 状态码约定 | 帖子状态 `ContentState`：NORMAL / FOLDED / PENDING_REVIEW(2) / TAKEN_DOWN(3)；用户状态仅允许 `0`（正常）/`2`（封禁）；二手 `orderState` 0~3 | 各 Controller 白名单校验 |

---

## 2. 接口总览（按模块）

### 2.1 内容治理

**AdminContentController** — `/v1/admin/contents`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/contents` | ADMIN | `page=1, pageSize=10, keyword?, state?` | 帖子分页 |
| PUT | `/v1/admin/contents/{contentId}/state` | ADMIN + 限流 | `state`（仅 NORMAL/FOLDED/PENDING_REVIEW/TAKEN_DOWN） | 更新帖子状态 |
| POST | `/v1/admin/contents/{contentId}/fold` | ADMIN + 限流 | `reason?` | 折叠帖子（记录操作人） |
| PUT | `/v1/admin/contents/{contentId}/top` | ADMIN + 限流 | `isTop` | 置顶/取消 |
| PUT | `/v1/admin/contents/{contentId}/special` | ADMIN + 限流 | `isSpecial` | 加精/取消 |
| DELETE | `/v1/admin/contents/{contentId}` | ADMIN + 限流 | — | 删除帖子（P2 新增，软删=TAKEN_DOWN + 清缓存/ES） |
| PUT | `/v1/admin/contents/plates/{plateId}/state` | ADMIN + 限流 | `state`（0=通过上线/3=驳回） | 自建板块审批（P2 新增；用户端创建的板块 plateState=2 待审核） |

**AdminPlateModeratorController** — `/v1/admin/plates/{plateId}/moderators`（P2-16b 新增：版主任免）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/plates/{plateId}/moderators` | ADMIN | — | 版主列表（含创建者标记与公开资料） |
| POST | `/v1/admin/plates/{plateId}/moderators` | ADMIN + 限流 | `userId` | 任命版主（校验存在/未封禁/非创建者/去重） |
| DELETE | `/v1/admin/plates/{plateId}/moderators` | ADMIN + 限流 | `userId` | 移除任命版主 |
| GET | `/v1/admin/contents/top` | ADMIN | `schoolId=0, plateId?` | 置顶帖列表 |

**AdminCommentController** — `/v1/admin/comments`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/comments` | ADMIN | `page, pageSize, contentId?, userId?, state?, keyword?` | 评论分页 |
| PUT | `/v1/admin/comments/{commentId}/state` | ADMIN | `state` | 更新评论状态（CAS + 同步 commentNum/childrenNum） |
| DELETE | `/v1/admin/comments/{commentId}` | ADMIN | — | 删除评论 |

**AdminSensitiveWordController** — `/v1/admin/sensitive-words`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/sensitive-words` | ADMIN | `page, pageSize=20, category?, state?, keyword?` | 敏感词分页 |
| POST | `/v1/admin/sensitive-words` | ADMIN | body `SensitiveWordDTO` | 新增 |
| PUT | `/v1/admin/sensitive-words/{id}` | ADMIN | body `SensitiveWordDTO` | 修改 |
| DELETE | `/v1/admin/sensitive-words/{id}` | ADMIN | — | 删除 |
| POST | `/v1/admin/sensitive-words/batch` | ADMIN | body `BatchImportRequest` | 批量导入，返回导入条数 |

### 2.2 用户与认证

**AdminUserController** — `/v1/admin/users`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/users` | ADMIN | `page, pageSize, keyword?, state?` | 用户分页 |
| PUT | `/v1/admin/users/{userId}/state` | ADMIN + 限流 | `state`（仅 0/2） | 封禁/解封；用户不存在返回 NOT_FOUND |
| PUT | `/v1/admin/users/{userId}/official` | ADMIN + 限流 | `isOfficial` | 设置/取消官方账号（教务/社团/院系发帖打标，P2 新增） |

**AdminTopicController** — `/v1/admin/topics`（P2 新增：话题运营）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/topics` | ADMIN | `page, pageSize, keyword?` | 话题分页（含停用，按帖数倒序） |
| PUT | `/v1/admin/topics/{topicId}/official` | ADMIN + 限流 | `isOfficial` | 设置/取消官方话题（清官方/热门缓存） |
| PUT | `/v1/admin/topics/{topicId}/state` | ADMIN + 限流 | `state`（0 启用/1 停用） | 启停话题（停用后前端不露出，清缓存） |

**AdminCertificationController** — `/v1/admin/certification`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/certification/list` | ADMIN | `page, pageSize, schoolId?, state?` | 校友认证申请分页 |
| GET | `/v1/admin/certification/{id}` | ADMIN | — | 详情（`AdminCertificationVO`，realName/idCardUrl 解密为明文供审核） |
| POST | `/v1/admin/certification/{id}/approve` | ADMIN | — | 审核通过 |
| POST | `/v1/admin/certification/{id}/reject` | ADMIN | `reason?` | 审核拒绝 |

**AdminBlockController** — `/v1/admin/block`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/block/list` | ADMIN | `page, pageSize, userId?, targetId?` | 拉黑记录分页 |
| DELETE | `/v1/admin/block/{recordId}` | ADMIN | — | 删除拉黑记录 |

**AdminBadgeController** — `/v1/admin/badges`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/badges` | ADMIN | `page, pageSize=20, category?, state?` | 勋章分页 |
| POST | `/v1/admin/badges` | ADMIN | body `BadgeDTO` | 新增勋章 |
| PUT | `/v1/admin/badges/{badgeId}` | ADMIN | body `BadgeDTO` | 修改 |
| DELETE | `/v1/admin/badges/{badgeId}` | ADMIN | — | 删除 |
| PUT | `/v1/admin/badges/{badgeId}/state` | ADMIN | `state` | 启用/禁用 |
| POST | `/v1/admin/badges/award` | ADMIN | `userId, badgeId, awardedBy=admin` | 颁发勋章 |
| DELETE | `/v1/admin/badges/revoke` | ADMIN | `userId, badgeId` | 撤销勋章 |

**AdminVipController** — `/v1/admin/vip`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/vip/list` | ADMIN | `page, pageSize=20, state?, vipType?, userId?` | VIP 记录分页 |
| POST | `/v1/admin/vip` | ADMIN | body `VipRequest` | 新增 |
| PUT | `/v1/admin/vip/{id}` | ADMIN | body `VipRequest` | 修改 |
| DELETE | `/v1/admin/vip/{id}` | ADMIN | — | 删除 |

### 2.3 交易与资金

**AdminPaymentController** — `/v1/admin/payments`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/payments` | ADMIN | `page, pageSize, keyword?, state?` | 支付记录分页 |
| GET | `/v1/admin/payments/stats` | ADMIN | — | 今日收入/退款、本月收入、待退款（SQL 聚合） |

**AdminSecondhandController** — `/v1/admin/secondhand`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/secondhand` | ADMIN | `page, size=10, status=-1, keyword?, orderKind?, schoolId?` | 二手商品分页 |
| PUT | `/v1/admin/secondhand/{id}/status` | ADMIN | `status`（0~3） | CAS 更新 orderState |
| GET | `/v1/admin/secondhand/{id}` | ADMIN | — | 商品详情 |
| DELETE | `/v1/admin/secondhand/{id}` | ADMIN | — | 软删并清 ES 索引；在途担保（托管中/退款中/纠纷中）拒绝删除 |
| GET | `/v1/admin/secondhand/escrow-fund` | ADMIN | — | 在途担保资金监控 |
| GET | `/v1/admin/secondhand/dashboard` | ADMIN | `schoolId?` | 运营看板数据概览 |
| GET | `/v1/admin/secondhand/arbitration` | ADMIN | `page, size, schoolId?` | 仲裁单列表（escrowState=4） |
| PUT | `/v1/admin/secondhand/arbitration/{id}/release` | ADMIN | — | 强制放款给卖家（**含真实打款**，失败落 ESCROW_RELEASE 补偿） |
| PUT | `/v1/admin/secondhand/arbitration/{id}/refund` | ADMIN | — | 强制退款给买家（escrowState 0/3/4 可退） |

**AdminErrandController** — `/v1/admin/errands`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/errands` | ADMIN | `page, pageSize, keyword?, state?` | 跑腿订单分页 |
| PUT | `/v1/admin/errands/{id}/state` | ADMIN + 限流 | `state`（`VALID_STATES` 白名单） | CAS 更新订单状态 |
| PUT | `/v1/admin/errands/{id}/assign` | ADMIN | `riderId` | 指派骑手 |
| PUT | `/v1/admin/errands/{id}/arbitrate` | ADMIN | `result, remark?` | 申诉仲裁 |
| PUT | `/v1/admin/errands/{id}/cancel` | ADMIN | — | 取消订单 |
| DELETE | `/v1/admin/errands/{id}` | ADMIN | — | 删除订单 |

**AdminRewardController** — `/v1/admin/reward`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/reward/list` | ADMIN | `page, pageSize, schoolId?` | 悬赏分页 |
| PUT | `/v1/admin/reward/{id}/audit` | ADMIN | `approved` | 审核 |
| PUT | `/v1/admin/reward/{id}/cancel` | ADMIN | — | 取消 |
| PUT | `/v1/admin/reward/{id}/settle` | ADMIN | — | 结算（e59da45 新增） |
| DELETE | `/v1/admin/reward/{id}` | ADMIN | — | 删除 |

**AdminTaskOrderController** — `/v1/admin/task-order`（e59da45 新增）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| PUT | `/v1/admin/task-order/{id}/state` | ADMIN + 限流 | `state` | 管理员更新任务单状态 |

**AdminScoreController** — `/v1/admin/score`（e59da45 新增）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/score/records` | ADMIN（租户范围） | `page, pageSize, userId?, actionType?, schoolId?` | 积分流水分页；普通管理员强制本校 |

### 2.4 社交与活动

**AdminPartyController** — `/v1/admin/party`（e59da45 新增）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| PUT | `/v1/admin/party/{id}/close` | ADMIN + 限流 | — | 关闭组局 |

**AdminSevenDayController** — `/v1/admin/seven-day`（e59da45 新增）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/seven-day/couples` | ADMIN（租户范围） | `page, pageSize, batchNum?, schoolId?` | 七日情侣配对分页 |

**AdminLotteryController** — `/v1/admin/lottery`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/lottery/list` | ADMIN | `page, pageSize, schoolId?` | 抽奖活动分页 |
| PUT | `/v1/admin/lottery/{id}/cancel` | ADMIN | — | 取消抽奖（CAS） |
| POST | `/v1/admin/lottery/{id}/draw` | ADMIN | — | 强制开奖 |
| DELETE | `/v1/admin/lottery/{id}` | ADMIN | — | 删除 |

**AdminInviteCodeController** — `/v1/admin/invite-code`（e59da45 新增）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/invite-code/{lotteryId}/participants` | ADMIN（租户范围） | `page, pageSize` | 邀请码抽奖参与者分页 |

### 2.5 运营配置

**AdminAdvertisementController** — `/v1/admin/adv`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/adv/list` | ADMIN | `page, pageSize, schoolId?, state?` | 广告分页 |
| POST | `/v1/admin/adv` | ADMIN | body `AdvDTO` | 新增（DTO 收口防 Mass Assignment） |
| PUT | `/v1/admin/adv/{advId}` | ADMIN | body `AdvDTO` | 修改 |
| DELETE | `/v1/admin/adv/{advId}` | ADMIN | — | 删除 |

**AdminSchoolController** — `/v1/admin/schools`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/schools` | ADMIN / SUPER_ADMIN | `page, pageSize=20, keyword?` | 学校分页 |
| GET | `/v1/admin/schools/all` | ADMIN / SUPER_ADMIN | — | 全部学校 |
| POST | `/v1/admin/schools` | ADMIN / SUPER_ADMIN | body `School`（实体直接绑定） | 创建学校 |
| PUT | `/v1/admin/schools/{schoolId}` | ADMIN / SUPER_ADMIN | body `School` | 修改 |
| DELETE | `/v1/admin/schools/{schoolId}` | ADMIN / SUPER_ADMIN | — | 删除 |

> 观察：`AdminSchoolController` 的 POST/PUT 仍以 `School` 实体接收请求体，与项目"DTO 收口"约定不一致（`appSecret` 等敏感字段由服务端 AES 加密存储，但可绑定范围未收口），建议后续改 DTO。

**AdminExamineController** — `/v1/admin/examine`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/examine/list` | ADMIN | `page, pageSize, schoolId?` | 考试题分页 |
| POST | `/v1/admin/examine` | ADMIN | body `ExamineQuestionDTO` | 新增题目 |
| PUT | `/v1/admin/examine/{id}` | ADMIN | body `ExamineQuestionDTO` | 修改 |
| DELETE | `/v1/admin/examine/{id}` | ADMIN | — | 删除 |

### 2.6 看板与监控

**AdminDashboardController** — `/v1/admin/dashboard`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/dashboard/stats` | ADMIN | — | 概览统计 |
| GET | `/v1/admin/dashboard/trend` | ADMIN | `days=7` | 趋势 |
| GET | `/v1/admin/dashboard/plate-distribution` | ADMIN | — | 板块分布 |

**AdminMonitorController** — `/v1/admin`

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/admin/monitor` | ADMIN | — | CPU/内存/磁盘等系统指标 |
| GET | `/v1/admin/monitor/thresholds` | ADMIN | — | 告警阈值 |
| PUT | `/v1/admin/monitor/thresholds` | ADMIN + 限流 | body `Map<String,Double>`（`cpuWarn`/`cpuCritical`…，仅接受 0~100） | 更新阈值（内存态） |
| GET | `/v1/admin/ai-token/stats` | ADMIN | — | AI 资源点全局统计 |
| GET | `/v1/admin/ai-token/usage` | ADMIN（租户范围） | `page, pageSize, keyword?, schoolId?` | 按用户 AI 用量分页（e59da45 新增） |

---

## 3. 2026-09 第二批新增接口（commit `e59da45`）

commit 信息："二轮交叉复审修复 + 8 个管理端接口"。实际改动：

| 类型 | Controller | 接口 | 用途 |
|---|---|---|---|
| 新增 Controller | `AdminInviteCodeController` | `GET /v1/admin/invite-code/{lotteryId}/participants` | 邀请码抽奖参与者可运营 |
| 新增 Controller | `AdminPartyController` | `PUT /v1/admin/party/{id}/close` | 管理员关闭组局 |
| 新增 Controller | `AdminScoreController` | `GET /v1/admin/score/records` | 积分流水审计 |
| 新增 Controller | `AdminSevenDayController` | `GET /v1/admin/seven-day/couples` | 七日情侣配对可运营 |
| 新增 Controller | `AdminTaskOrderController` | `PUT /v1/admin/task-order/{id}/state` | 任务单状态管理 |
| 扩展 | `AdminMonitorController` | `GET /v1/admin/ai-token/usage` | 按用户 AI 用量 |
| 扩展 | `AdminRewardController` | `PUT /v1/admin/reward/{id}/settle` | 悬赏结算 |
| 扩展 | `AdminSecondhandController` | `DELETE /v1/admin/secondhand/{id}` | 商品软删 + 清索引 |

同 commit 还调整了 `AdminCertificationController`（detail 解密返回）。管理端前端接线在 commit `a091c12`（`apps/admin/src/api/modules.ts`）。

---

## 4. 2026-09-10 P1 功能批次新增用户端接口（commit `08313ff` / `463e832`）

本批新接口均为**用户端（小程序）接口**，位于 `controller/` 根包，JWT 登录态鉴权（`userId`/`schoolId` 取自 JWT）；`controller/admin/` 管理端 Controller 本批**无新增**。以下清单逐条对照 Controller 注解与 Service 层权限/状态校验生成。

**SecondhandController** — `/v1/secondhand`（担保交易补链：改价/发货/退款凭证/仲裁）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| PUT | `/v1/secondhand/{id}/price` | 登录用户 + 限流 | body `{orderCost}` | 卖家降价（仅本人、在售商品；金额服务端校验 >0、scale≤2，orderState=0 CAS） |
| PUT | `/v1/secondhand/{id}/delivery` | 登录用户 + 限流 | body `{deliveryNo}` | 卖家填写发货/运单号（仅卖家本人、escrowState=0 已付款待发货；写 `delivery_no` 并置 `delivered_time`——V36 补列，详情/订单接口透出供买家查看物流） |
| PUT | `/v1/secondhand/{id}/refund/request` | 登录用户 + 限流 | body `RefundRequestDTO`（`reason` + `evidenceUrls` ≤6 张，服务端校验） | 买家申请退款，凭证图片随申请落库（pm-secondhand P0-8） |
| PUT | `/v1/secondhand/{id}/refund/arbitrate` | 登录用户 + 限流 | body `{reason}` | 交易双方申请客服介入仲裁（退款申请中 escrowState=3→4 CAS，仲裁期暂停 3 天自动退款；定责走管理端 `arbitration/{id}/release|refund`，pm-secondhand P0-9） |

**PartyController** — `/v1/party`（组局付费真代收）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/party/{id}/joined` | 登录用户 | — | 当前用户是否已加入该组局（详情页按钮态） |

> 付费组局本身**无新端点**：前端走既有 `POST /v1/payment/create`（`bizType=PARTY`、`bizId=partyId`），金额服务端取 `bbs_party.price`；支付回调 `fulfillBusinessOrder` 的 PARTY 分支调用 `joinParty` 真正占名额（先支付后占位，对齐 SIGNUP 模式），`joinParty` 以 `hasPaidRecord(userId,'PARTY',partyId)` 校验支付事实（`bbs_pay_record` 为事实源，V36 迁移注释，无 DDL）。

**ActivityController** — `/v1/activity`（签到核销码，V37 补列）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| POST | `/v1/activity/{activityId}/check-in` | 登录用户 + 限流(10/60s) | body `{verifyCode?}`（已签发核销码的报名必填，存量无码传空保持原行为） | 活动签到（服务层 CAS 防重复；报名记录已有核销码时须持正确码，防活动开始前提前自签） |
| GET | `/v1/activity/{activityId}/my-signup` | 登录用户 | — | 我的报名记录（含 6 位核销码，仅本人可见；存量无码记录服务层懒生成回写；未报名返回 null） |
| POST | `/v1/activity/{activityId}/verify` | 活动主办方本人或 ADMIN + 限流(30/60s) | body `{code}` | 组织者按核销码核销签到，返回核销人 userId/姓名/签到时间/活动已签到人数 |

**ErrandController** — `/v1/errand`（双向评价暴露 + 大厅排序）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| POST | `/v1/errand/{id}/rate` | 登录用户 + 限流(10/60s) | body `ErrandRateDTO`（`score` 1-5、`tags?`、`content?`） | 发布者评价已完成（FINISHED）订单的骑手；Redis SETNX + DB 查重幂等，重复评价报"已评价过此订单" |
| GET | `/v1/errand/{id}/ratings` | 登录用户 | — | 订单评价列表（按评价时间倒序） |
| GET | `/v1/errand/list`（参数扩展） | 登录用户（`schoolId` 须与 JWT 一致） | 新增 `sort?`（`latest`/`price_desc`/`price_asc` 白名单，非法值回退最新）、`minCost?`/`maxCost?` | 跑腿大厅按排序白名单 + 金额区间过滤（参数化查询防注入） |

**AIController** — `/v1/ai`（AI 会话 CRUD，V35 两表的接口面）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/ai/chat/sessions` | 登录用户 + 限流 | `page=1, pageSize=20` | 会话列表（统一 `PageResult`：`list/total/page/pageSize/hasMore`；按最近活跃倒序，仅本人） |
| POST | `/v1/ai/chat/sessions` | 登录用户 + 限流 | body `{title?}`（默认"新对话"；`schoolId` 取 JWT，不接受客户端传入） | 新建会话 |
| GET | `/v1/ai/chat/sessions/{id}/messages` | 登录用户 + 限流 | — | 会话消息列表（时间正序，仅本人；每会话 200 条上限由服务层截断最旧） |
| DELETE | `/v1/ai/chat/sessions/{id}` | 登录用户 + 限流 | — | 删除会话（软删，仅本人） |
| GET | `/v1/ai/chat/stream`（参数扩展） | 登录用户 + 限流(10/60s) | 新增可选 `sessionId` | AI 聊天 SSE；传 `sessionId` 启用多轮上下文（Coze 请求组装最近 10 条历史）与会话持久化；会话归属校验先于扣积分（403/404 不扣费） |

**AuthController** — `/v1/auth`（登出，commit `9a4a04d` 新增 `POST /logout`，admin 与 mini 双端已接线）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| POST | `/v1/auth/logout` | **需认证**（未标注 `@PublicApi`，匿名调用被 `PublicApiAuthorizationManager` 拦 401）+ 限流(10/60s) | — | 登出：① 当前 access token 验签后写入 JWT 黑名单（TTL = 剩余有效期），`JwtAuthenticationFilter` 消费黑名单使原 token 立即失效；② 删除 Redis refresh token（`REFRESH_TOKEN_KEY + userId`）阻断续期通道。黑名单写入失败不阻塞登出响应（refresh 已删，access 最多存活至自然过期，记 error 供人工排查）；token 验签失败（已过期/伪造）跳过黑名单不阻断。admin 端语义：主动登出传 revoke、被动 401 刷新失败登出不触发循环（`stores/auth.ts`）；mini 端 mine 页 `handleLogout` 接线（`services/api/auth.ts`） |

**FeedbackController** — `/v1/feedback`（用户反馈闭环，V44；管理端接口位于用户反馈前缀下，权限仍由 `ROLE_ADMIN` 控制）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/feedback/list` | 登录用户 | `page=1, pageSize=20`（服务端限制 1~100） | 查询当前用户自己的反馈，按提交时间倒序；返回内容、状态、管理员回复和时间，不返回其他用户记录 |
| POST | `/v1/feedback/submit` | 登录用户 + 限流(5/300s) | body `{type, content, contact?}`；`type`：`bug`/`suggestion`/`complaint`/`other`；`content` ≤500 字；联系方式最多 50 字 | 提交反馈，用户和学校归属从 JWT/请求上下文取得；未知类型归一为 `other`，成功后初始状态为 `pending` |
| GET | `/v1/feedback/admin/list` | **ROLE_ADMIN** | `page=1, pageSize=20`（服务端限制 1~100），`status?`：`pending`/`processing`/`resolved`/`closed` | 管理员分页处理队列；按管理员 JWT 的 `schoolId` 隔离数据，平台管理员（`schoolId=0`/空）可跨校查询；非法状态不作为过滤条件 |
| PUT | `/v1/feedback/admin/{id}` | **ROLE_ADMIN** | body `{status, reply?}`；状态为上述四值，回复最多 500 字 | 更新处理状态和回复；按管理员学校范围校验归属，不存在或跨校资源返回 `NOT_FOUND`；重复更新幂等；状态或回复实际变化时，在事务提交后通过 `SYSTEM` 通知用户 |

---

**UserController / CommonApiController** — 用户端个人偏好与消息汇总

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| POST | `/v1/user/locale` | 登录用户 + 限流(10/60s) | body `{locale}`；白名单 `zh-CN`、`zh-TW`、`en-US`、`ja-JP` | 仅更新当前 JWT 用户的语言偏好；空值或非法语言返回 `VALIDATION_ERROR`；数据库未更新返回 `USER_NOT_FOUND`；数据列由 V46 提供，默认 `zh-CN` |
| GET | `/v1/common/unread-count` | 登录用户 + 限流(30/60s) | 无 | 返回 `{remind, chat, secondhand, offlinePending, total}`；分别统计提醒、私信、二手会话未读和 WebSocket 离线待投递数；`offlinePending` 与提醒同源，不重复计入 `total`；所有查询按当前用户和学校隔离 |

---

## 5. 前端接线对照

`apps/admin/src/api/modules.ts` 中出现的 `/v1/admin/*` 前缀（按引用次数）：`mini-app`(20)、`pay-config`(13)、`badges`(11)、`sensitive-words`(8)、`secondhand`(8)、`schools`(8)、`vip`(6)、`examine`(6)、`dashboard`(6)、`contents`(6)、`adv`(6)、`payments`(4)、`monitor`(4)、`comments`(4)、`certification`(4)、`ai-token`(4)、`users`(3)、`score`(3)、`reward`(3)、`block`(3)、`task-order`(2)、`seven-day`(2)、`lottery`(2)、`errands`(2)、`party`(1)、`invite-code`(1)。用户反馈管理接口使用 `/v1/feedback/admin/*` 前缀，见第 4 节 `FeedbackController`。

契约门禁：`node scripts/check-api-route-sync.mjs`（前后端路由断链）与 `apps/admin/src/api/modules-admin-wiring.spec.ts`（管理端接线用例）。

### 同前缀但不在 `controller/admin/` 包内的三个 Controller

以下同样是 `/v1/admin/**` + `hasRole('ADMIN')`，位于 `controller/` 根包，前端引用频次最高，一并列出以免遗漏：

**MiniAppController** — `/v1/admin/mini-app`（小程序发布管理）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET / POST | `/config` | 读取 / 保存小程序配置 |
| GET | `/account-info` | 账户信息（从已保存配置读取） |
| GET | `/versions` | 版本列表 |
| POST | `/upload` | 上传代码生成体验版 |
| POST | `/submit-audit` | 提交审核 |
| POST | `/release` | 发布上线 |
| POST | `/revert` | 版本回退 |
| GET | `/trial-qrcode` / `/release-qrcode` | 体验版 / 线上版二维码 |
| GET / POST | `/domain` | 服务器域名配置 |
| POST | `/publish-page/{pageId}` | 发布 DIY 页面到小程序 |

**PayConfigController** — `/v1/admin/pay-config`（支付渠道配置）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET / POST | `/wechat` | 微信支付配置读取 / 保存 |
| POST | `/wechat/private-key` | 上传商户私钥文件 |
| GET / POST | `/tianque` | 随行付（天阙）配置 |
| POST | `/test` | 测试支付配置是否生效 |

**AdminController** — `/v1/admin`（早期聚合接口，与 Dashboard/Content/User 控制器功能部分重叠）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/dashboard` | 平台概览统计 |
| PUT | `/content/review` | 批量审核内容 |
| PUT | `/user/state` | 用户封禁/解禁 |
| GET | `/content/pending` | 待审核内容列表 |

### 页面装修编辑器（`controller/` 根包，`/v1/page-builder` 前缀 + `hasRole('ADMIN')`）

**PageBuilderController** — `/v1/page-builder`（DIY 页面本体，表 `bbs_page_template`）：`GET /list`、`GET /{id}`、`POST /save`、`POST /draft`、`DELETE /{id}`、`POST /{id}/publish`、`POST /{id}/publish-version`、`GET /{id}/versions`、`GET /{id}/versions/{revisionId}`、`POST /{id}/rollback`、`GET /published/{pageKey}`（公开，供小程序），写操作带 `@RateLimit`。

**PageTemplateLibraryController** — `/v1/page-builder/templates`（云端模板库，2026-09-10 新增，表 `bbs_page_builder_template`，V42）

| 方法 | 路径 | 权限 | 参数摘要 | 说明 |
|---|---|---|---|---|
| GET | `/v1/page-builder/templates` | ADMIN + 限流 30/60s | `page=1, pageSize=20, keyword?` | 模板分页（官方 + 本校 + 我的；平台级管理员 schoolId=0/空为全量） |
| POST | `/v1/page-builder/templates` | ADMIN + 限流 10/60s | body `{name≤60, description?≤255, schema≤500KB, thumbUrl?≤500}` | 保存为云端模板；schema 先过 `PageTemplateService.validateSchema`（`canonicalSchema`，与前端 `parsePageSchema` 等价：legacy 归一 / schemaVersion=1 / ≤100 块 / 块类型白名单 / URL 安全）后入库 |
| GET | `/v1/page-builder/templates/{id}` | ADMIN + 限流 30/60s | — | 模板详情（跨校模板 404，不泄露存在性） |
| DELETE | `/v1/page-builder/templates/{id}` | ADMIN + 限流 10/60s | — | 删除模板（仅创建者或平台级管理员 `schoolId=0/空`，其余 403） |

**真机预览端点（pm-editor P1-7）**：`GET /v1/page-builder/{id}/preview-schema`（ADMIN + 限流 30/60s）——返回 `PagePreviewSchema { pageId, pageName, pageKey, source: draft|published|legacy, revisionId?, schema }`。取值顺序：当前草稿修订（`draft_version_id`）→ 已发布修订（`published_version_id`）→ 页面 schema 列兜底；跨校页面 403，不存在 404。小程序动态页消费方式（mini 侧实施另行排期）：以 debug 参数打开 `pages/dynamic/index?key=<pageKey>&preview=1` 并改拉本端点，发布链路零改动。

---

## 6. OpenAPI 导出与维护

```bash
# 前提：后端以 dev profile 运行在 localhost:8082，且 SPRINGDOC_ENABLED 未关闭
SPRING_PROFILES_ACTIVE=dev mvn -f server/pom.xml spring-boot:run -pl feige-web -am
./scripts/export-openapi.sh          # 输出 docs/api/openapi.json
```

- 生产环境必须 `SPRINGDOC_ENABLED=false`（`.env.example` 已说明），因此导出只能在 dev 环境进行。
- 导出产物可用于与本文比对：`jq '.paths | keys[] | select(startswith("/v1/admin"))' docs/api/openapi.json`。
- 本文第 1~3、5~6 节只覆盖管理端；用户端接口以 OpenAPI 与 `apps/mini-program/src/services/api/` 为准，第 4 节为本批新增用户端接口的快照。

---

## 7. 变更记录

| 日期 | 内容 |
|---|---|
| 2026-09-09 | 首版：25 个 admin 包 Controller 全量清单 + 3 个同前缀根包 Controller + e59da45 批次说明 + 权限模型现状（SUPER_ADMIN 未签发） |
| 2026-09-14 | AI 会话列表响应统一为 `PageResult`，字段为 `list/total/page/pageSize/hasMore`；小程序保留旧 `records` 兼容读取 |
| 2026-09-10 | 第 4 节补录 `POST /v1/auth/logout`（commit `9a4a04d`，需认证 + 限流 10/60s；access 黑名单 + refresh 清除语义）；文档头 HEAD 基线 `463e832` → `9a4a04d` |
| 2026-09-10 | 第 5 节新增「页面装修编辑器」小节：云端模板库四端点（`/v1/page-builder/templates`，表 `bbs_page_builder_template`，V42，pm-editor P1-6）与真机预览端点（`GET /v1/page-builder/{id}/preview-schema`，pm-editor P1-7，mini 侧消费另行实施） |
| 2026-09-13 | 第 4 节新增 `FeedbackController`：用户反馈提交/历史查询与管理员按学校、状态分页处理/回复（V44）；状态白名单、分页上限、限流和跨校隔离与当前代码同步 |
| 2026-09-14 | 补录用户端 `POST /v1/user/locale`（V46）与 `GET /v1/common/unread-count` 契约；同步未登录、非法语言、更新失败、学校隔离和 `offlinePending` 不重复计入 `total` 规则 |
