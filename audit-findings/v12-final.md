# V12 — 最终终审报告（第十二轮）

- 审查对象：`git diff c00cfbb..HEAD`（9 个 commit，246 文件 / +11492−402：一致性 P1 修复 + P2 失物招领 + P2 邀请裂变 + 六维修复波 + v10 复审修复 + 并行 V43~V49 + 渗透审计修复）。
- 审查方式：只读静态复审，全部结论以 HEAD（985b7ed）工作树取证；同时对照 `audit-findings/v11-r1-backend.md` / `v11-r2-mini.md` 验证其发现在 HEAD 的收口状态。
- 日期：2026-09-16

---

## 发现项

### V12-1 [P1] V47 收藏夹两表未加入租户拦截器 IGNORE_TABLES —— 收藏夹功能全链路运行期 SQL 必错（500，DOA）

- 位置：`server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java`（IGNORE_TABLES）、`V47__collect_folders.sql`、`CollectFolderMapper/CollectFolderItemMapper`、`CollectFolderController`。
- 证据链：
  1. `V47__collect_folders.sql`：`bbs_collect_folder`（id/user_id/name/create_time/update_time/deleted）与 `bbs_collect_folder_item`（id/folder_id/user_id/content_id/create_time）**均无 school_id 列**；
  2. `MybatisPlusConfig.IGNORE_TABLES` 不含两表名（`grep bbs_collect_folder` 零命中）；`SchoolTenantLineInterceptor` 对不在清单内的表在 SELECT/UPDATE/DELETE 注入 `school_id = ?`、经 `processInsert` 追加租户列——表上无该列 → MySQL Unknown column 必然 SQL 异常；
  3. 两个 Mapper 均为裸 `BaseMapper`，全仓无 `@InterceptorIgnore` 兜底；`CollectFolderService` 全部走 MyBatis-Plus 标准链路；
  4. 本批 mini 侧已把链路全部接好：`services/api/collectFolder.ts` → `/v1/collect-folder/*` 8 端点（`CollectFolderController`），`package_misc/pages/collect-folders` 页面在用 —— 用户一进收藏夹页即 500。
- 跨接缝定性（核查 8 实锤）：同一时间窗内六维修复波（8d67fbe）**给 V43/V44 的 `bbs_secondhand_want`/`bbs_feedback` 补了忽略清单**（v11-r1 已核正确），而并行会话的 V47 新表（d374f13 提交线）漏配同一清单——两波各自正确、合流后留缝。单测（mock Mapper）无法暴露运行期 SQL 拼装。
- 建议：两表加入 IGNORE_TABLES（归属由 user_id/folder_id 行级过滤保证，与 bbs_secondhand_favorite 同型）；顺手补"@TableName 实体 × DDL school 列 × IGNORE_TABLES 三方一致性"哨兵测试（现有 `MybatisPlusConfigCoverageTest` 只测单表行为，无全量差集断言）。

### V12-2 [P1] `ContentPublishDTO.contentType` 上限仍为 @Max(3) —— 失物招领"捡到"(contentType=4) 发布被 400 全量拒绝

- 位置：`server/feige-web/src/main/java/com/feige/web/dto/content/ContentPublishDTO.java:45-48`。
- 证据：DTO 为 `@Min(0) @Max(3)`，注释"0=普通/2=匿名(树洞)/**3=转发**"；失物招领提交（b71447c）`apps/mini-program/src/pages/publish/index.vue`：`submitForm = { ..., contentType: lfType.value }`（3=丢失/4=捡到），`ContentController.publish` 为 `@Valid @RequestBody`。提交"捡到"→ Bean Validation 400"内容类型不合法"，功能半边 DOA；板块详情页"捡到"Tab（contentType=4 过滤）因永远无数据恒为空。该 commit 自称"零 schema 变更"却漏了 DTO 边界这一处"非 schema 但同样硬拒"的约束。
- 附带语义撞车：contentType=3（丢失）可入库，但 DTO 注释仍声明 3=转发（后端无任何 3=转发 逻辑，纯文档语义冲突；PostCard 已按 3=丢失渲染）。
- 建议：`@Max(4)` + 注释更新为"0=普通/1=投票/2=匿名/3=丢失/4=捡到"；`ContentControllerHomeCacheTest` 同类守卫思路补一条 DTO 边界用例防再收窄。

### V12-3 [P2] AdminTopicController 两个运营端点零定责日志 + 停用话题的热点缓存清理不完整

- 位置：`server/feige-web/src/main/java/com/feige/web/controller/admin/AdminTopicController.java`、`TopicService.setOfficial/setState`。
- 证据：
  1. `PUT /v1/admin/topics/{id}/official` 与 `/{id}/state` 全链路（Controller+Service）无任何 `log.info`、不落 `OperationRecord`——对比同批新增的 `AdminUserController.setOfficial`（至少有 operator 的 log.info）与 `FeedbackServiceImpl.writeAudit`（落 OperationRecord，含 operator/前后值/requestId），本批管理端审计标准在这两个新端点上失守（E2"8 类敏感操作缺审计"的同类缺口在新增面上复发）；
  2. `setOfficial/setState` 只删 `feige:topic:official` + `feige:topic:hot:10`，未复用同类既有 `evictHotTopicCache()`（SCAN `feige:topic:hot:*` 前缀删，BUG-17 修复专门为此引入）——**停用话题**后 `feige:topic:hot:20/30/50` 等键最长 10 分钟仍展示已停用话题（TTL 兜底，自愈；官方缓存已清不受影响）。
- 建议：两端点补 operator 日志（log.info 即可对齐 #4/#5 口径）+ 复用 `evictHotTopicCache()`；一行改动。

### V12-4 [P3] UserCreditService.adjust 读-改-写非原子，并发调整可丢更新

- 位置：`server/feige-service/src/main/java/com/feige/service/domain/user/service/UserCreditService.java:51-73`。
- 证据：`getById` 取 current → JVM 内 clamp → `updateById(set creditScore=updated)`，无版本/CAS/SQL 原子自更新。举报成立 -10（InformController.handle）与 AI 驳回 -15（AIContentModerationService:107）并发落同一用户时后写覆盖先写。与 AGENTS.md"并发安全使用 CAS"约定不符；影响面仅信用分（下次调整自愈），故 P3。
- 建议：单句 `SET creditScore = GREATEST(0, LEAST(120, creditScore + {0}))` 原子化（与 clawbackScore 的 CAS 同款风格）。

### V12-5 [P3] 失物招领模板下匿名开关仍可用，静默覆盖 contentType 3/4→2

- 位置：`apps/mini-program/src/pages/publish/index.vue`（匿名 switch 未受 lostFoundMode 约束）+ `ContentController.publish`（`isAnonymous=true` 强制覆盖 contentType=2，P2-14 既有语义）。
- 影响：失物招领帖若用户开了匿名，类型徽章/分类筛选失效（结构化正文与自动话题标签保留），用户无感知。跨功能接缝的 UX 级问题。
- 建议：lostFoundMode 下隐藏匿名开关，或提交时忽略 isAnonymous。

### V12-6 [P3] V11 残留 4 项在 HEAD 未收口

1. **测试文件乱码 5 处**（V11-N4 残余；用户可见乱码已由 985b7ed 清零）：`PlateServiceUnitTest.java:399/409/410`、`PlateControllerTest.java:136/150` 的 @DisplayName 与夹具名仍为 GBK 乱码；
2. `RatingServiceImpl.registerGuardReleaseOnRollback` 仅 `STATUS_ROLLED_BACK` 删键，`STATUS_UNKNOWN`（进程崩溃）不释放 → 事务实际回滚时该用户该评价最长 30 天误拒（V11-N9 原样；TTL 兜底 + Redis 异常本就降级放行，故维持 P3）；
3. `PlateController:82` `"plate not found"` 英文文案（V11-N11 原样，同文件"请先登录"已修）；
4. `FeedbackServiceImpl.reply` 状态机仍无 closed 终态守卫（V9-5 原样；null status NPE 已修，见正确项）。

### V12-7 [P3] 登录 DTO 的 inviteCode 无 @Size 限长

- 位置：`AuthController.WxLoginRequest/PhoneLoginRequest.inviteCode`（无约束）。mini 输入框 maxlength=40，但 API 层任意长字符串直达 `bindInviter → getById(inviteCode)`。登录端点有 IP 限流兜底，实际风险低；建议补 `@Size(max=64)` 对齐 userId 列宽（VARCHAR(32)）。

---

## 正确项核验（一行带过）

【核查 1：SIGNUP 押金服务端取价】✅ `quoteSignUpPayment` 六重校验（存在/state=0/截止预检/免费活动拒单/hasSignedUp 拒单/PAID 等额拒单）+ 服务端取 `activity.deposit` 忽略客户端金额；PENDING 复用安全——`executeWeChatPayment` 对已存在 PENDING 单按新价 `updateById` 更新金额（改价后复用不串价）；并发改价/活动关闭/截止竞态由 signUp 侧 `hasPaidRecordWithAmount(userId,"SIGNUP",activityId,deposit)` 等额终检闭环（付旧价→报名被拒→经用户退款通道取回，SIGNUP 退款守卫 state∈(0,1) 拒/state=2 放行口径正确）；`acquireCreateLock` SETNX + @Transactional afterCompletion 释放 + Redis 异常降级放行，与 PARTY 同款。✅

【核查 2：ratinglike SETNX 守卫】✅ 键 `rating:like:{ratingId}:{userId}`、TTL 30 天对齐项目防重键口径；SETNX 失败判并发重复直接拒绝（不误删他人键）；获取成功后注册 afterCompletion **仅 STATUS_ROLLED_BACK** 释放、提交后留键由 DB 行 existing 查询接管长期防重；Redis 异常降级放行保持原行为；守卫只在"插入新行"路径，赞/踩互斥切换走 existing CAS 更新不经过守卫（无误伤）。唯一残留 STATUS_UNKNOWN 见 V12-6。✅

【核查 3：邀请裂变】✅ `bindInviter` 仅在 wx-login/phone-login 触发（失败不影响登录主流程）；`isNull(User::getInviter)` 原子条件写防并发双绑，已有邀请人幂等跳过（老用户传码不重复刷）、`newUserId.equals(inviteCode)` 拒自绑、邀请人 state≠0 拒绝；奖励 `addScore(inviter, 9, relatedId=被邀请人, 20)`——actionType=9 在 SCORE_RULES 服务端定价 20（调用方传值被忽略）、TARGET_IDEMPOTENT_TYPES 按目标幂等 + Redis 分布式锁 + afterCompletion 释放；A/B 互绑循环有界（每用户终身上只能被绑定一次，两向各得一次 20 分，无放大）。邀请排行榜 `/v1/invite/rank` limit 夹紧 [1,50]、GROUP BY 聚合、仅公开字段。✅

【核查 4：失物招领链路】✅ 查询：服务端 `contentType >= 0 → eq` 天然支持 3/4，plate-detail Tab（-1/3/4）直查 DB 不经首页缓存（与 V10-1 defaultHomeShape 守卫自洽，无投毒面）；展示：PostCard 3=🔍丢失/4=🎉捡到徽章正确；自动话题标签 `['失物招领', 类型, ...]` ≤5 个/120 字符合 @Size(max=120)。"捡到"侧因 V12-2 无数据可写。✅（发布入口例外见 V12-2/V12-5）

【核查 5：六维修复波】✅ **V38**：抽样 B-1 `bbs_comment(replyCommentId,commentState,createTime)`、B-6 `bbs_errand_order(order_pay_number)`、B-9 `bbs_pay_record(payState,orderType,createTime)` 列序与实体 @TableField/V1/V42 DDL 逐列对齐，information_schema 守卫 + PREPARE/EXECUTE 幂等，旧索引去重以新索引创建成功为前提，U38 齐全。✅ **对账任务**：7 天窗（`ge` windowStart / `lt` 5min 宽限）+ 主键 id 游标（`gt lastId` + `orderByAsc(id)`）+ **空批才终止** + `searchCount=false` + 每批打点；注释明确记录"maxLimit 把 500 截为 100、不得按 batch.size()<500 判满批"——窗口/游标/终止三要素齐备。✅ **maxLimit=100**：全库 grep 无硬编码 >100 的合法 Page 调用方（对账 500 为显式豁免且有注释），且此前已有 `PageSizeLimitInterceptor`+MAX_PAGE_SIZE=100 第一道夹紧，无误伤回归。✅ **首页缓存**：`defaultHomeShape = plateId 空 && contentType==-1` 判定与 @RequestParam defaultValue 对齐，缓存键仅 (requestType,schoolId,pageSize)，带维度请求直查 DB 杜绝投毒；`CACHE_MAPPER` 静态单例 `findAndRegisterModules()`（jsr310）+ 禁 WRITE_DATES_AS_TIMESTAMPS 修复 LocalDateTime 序列化（原读写各自 new JsonMapper 必抛且被吞、缓存从未生效）；空结果 30s 负缓存防穿透；`ContentControllerHomeCacheTest` 四分支（命中/未写/带 contentType 绕过/带 plateId 绕过/负缓存）锁行为。✅ **ValidationConfig**：`LocaleContextHolderMessageInterpolator` 包装 ResourceBundleMessageInterpolator，无参重载取请求 locale（null 回退 JVM 默认）、显式 locale 重载透传，Bean 名 defaultValidator 让位 Boot 自动配置；`ValidationConfigI18nTest` 真实验证 en_US/zh_CN/无 context 三分支 + 同实例跨 locale 不串 + 无 `{key}` 占位泄漏。✅

【核查 6：安全修复】✅ **跑腿三方脱敏**：`maskContact` ≤3 位全掩 "**"（V10-8 单字符泄露修复）/4~8 位首尾各 1/>8 位前3后4，手机号/固话/微信号均"可用不可冒用"；`maskSensitiveFields` 在 list + detail 双入口接入，非双方置空 orderPayNumber/pickupPhotoUrl/deliverPhotoUrl/**applicantQualification**（V10-7 补齐）。✅ **JWT 登出**：未标 @PublicApi（匿名 401 防他人吊销）→ `jwtUtils.verify` 取剩余秒数（≤0 不写）→ `blacklistToken`（TTL=剩余有效期）→ 删 `CommonConstants.REFRESH_TOKEN_KEY + userId`（与 UserServiceImpl 登录/刷新写入同键）→ 消费端 `JwtAuthenticationFilter:59` `isTokenValid`（含用户级封禁双检查）；验签失败不阻断登出仍删 refresh。✅ **管理操作定责**：E2 表 #1（资金仲裁 operatorId 透传+RL）/ #2（支付配置变更 operator）在 c00cfbb 前已修（v10 复审已核）；#3 AdminRewardController 4 处 operator 日志、#4 AdminUserController.updateUserState prevState/newState/operator 日志在位；本波新增 feedback reply `writeAudit` 落 bbs_operation_record（operator/前后值/requestId）——缺口仅剩 V12-3 的话题运营两端点。✅

【核查 7：V47~V49 并行会话】✅ **V48 信用分**：information_schema 守卫式加列 `creditScore INT NOT NULL DEFAULT 80`（camelCase 与实体 @TableField("creditScore") 对齐），U48 守卫式回滚；阈值 <20 禁发/<50 先审后发 与 `postPolicy` 及 `ContentServiceImpl.publishContent` 接线一致（PENDING_REVIEW(2) 帖被信息流 `contentState=NORMAL` 过滤，先审后发语义成立）；减分路径两处接线（举报成立 -10 带 requireAdmin、AI 驳回 -15），admin 用户列表信用分列就位——加法路径为"管理员手动调整（预留）"，与文档声明一致（非原子见 V12-4）。✅ **V49 官方身份**：守卫式加列 isOfficial + U49；仅 admin 可切（`@PreAuthorize("hasRole('ADMIN')")`）；`getPublicUserInfo` 白名单透出（敏感字段不复制口径未被破坏）；user-home/content-detail/邀请排行榜三处徽章透出。✅ **话题运营后台**：admin `topics.vue` + 路由注册 + `adminApi.getTopics/setTopicOfficial/setTopicState` 与 `/v1/admin/topics` 三端点路由对齐、后端 @PreAuthorize 强制（前端路由缺 `roles:['admin']` meta 仅为菜单粒度不一致，后端已兜底）；pageForAdmin 分页夹紧走全局 maxLimit——运维面缺口见 V12-3。✅

【核查 8：跨接缝】✅ 两波共改 28 个文件（User.java/AuthController/ContentController/CommentServiceImpl 等），HEAD 语义均自洽：信用分 PENDING_REVIEW × 首页 contentState 过滤 ✓；失物招领 contentType 过滤 × 首页缓存 defaultHomeShape 直查 DB ✓；邀请码 × locale 读取（LoginResponse.locale）同端点共存 ✓；V11 拆分提交导致的 3 处不可编译点已由后续提交收口（ChatService.getUnreadCount 接口声明、Comment.liked 字段、RatingServiceImpl 4 参构造与测试对齐）。**唯一实缝即 V12-1**（六波补 V43/V44 忽略清单、V47 新表漏配）；另失物招领 × 匿名覆盖为 UX 级缝（V12-5）。✅

【V11 发现在 HEAD 的收口核对】V11-N1 ✅（V43~V46+U43~U46 已随 8d67fbe 入库，check-migration-consistency 口径下版本连续）、N2 ✅（原子性恢复）、N3 ✅（`doReturn(...).when(service).getById("rc1")` stub 已补）、N5 ✅（买家副本四等匹配对称 UPDATE 已补）、N6 ✅（`!StringUtils.hasText(status)` 守卫）、N7 ✅（LoginResponse 携带 `r.user().getLocale()`，mini 登录后 changeLocale）、N8 ✅（DATABASE-MIGRATIONS.md 更新为 V1~V49）、V9-8 ✅（admin.menu.feedback 四语言 key 齐）；未收口 4 项归入 V12-6。

---

## 统计

- 审查范围：c00cfbb..HEAD（9 commit / 246 文件），八项专项核查全部覆盖，V11 两报告的 11+9 项发现逐一对照 HEAD。
- 发现：**P0 × 0；P1 × 2**（V12-1 收藏夹租户忽略清单漏配致功能 DOA【跨接缝】、V12-2 失物招领 contentType=4 被 DTO 上限全量拒绝）；**P2 × 1**（V12-3 话题运营端点零定责日志 + 热点缓存清理不完整）；**P3 × 4**（V12-4 信用分非原子、V12-5 匿名覆盖失物招领类型、V12-6 V11 残留 4 小项合并、V12-7 inviteCode 不限长）。
- 正确项：八组专项全部核验通过（SIGNUP 取价闭环、ratinglike 守卫主体、邀请裂变防刷、失物招领查询展示、V38 抽样/对账有界/maxLimit 无误伤/首页缓存守卫/ValidationConfig 三分支、脱敏/JWT 登出/定责日志主体、V47~V49 三功能、跨接缝除 V12-1 外自洽）。
- 终审结论：无 P0；两处 P1 均为"新功能 DOA"型（一行配置/一处注解可修，无资金与数据安全风险），主干修复波（支付 SIGNUP/VIP/积分冲销、对账有界化、缓存投毒、登出闭环、脱敏、V38）质量扎实且配套测试真实；建议合并前收口 V12-1/V12-2/V12-3 三项后即可发布。
