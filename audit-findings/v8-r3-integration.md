# V8-R3 全局接缝终审报告（集成审查）

> 审查日期：2026-09-16 · 只读审查（唯一写入本文件）· 基线：当前工作树（含未提交改动）
>
> 方法：`node scripts/check-api-route-sync.mjs` 门禁（199 前端端点 / 断链 = 0）打底，人工逐链路核对参数名、请求体、响应字段消费；KNOWN-ISSUES 登记簿逐行对照当前代码；分享覆盖全页面 grep；构建产物实测。

---

## A. 接缝漂移清单

### A.1 发现的漂移（按严重度排序）

| # | 严重度 | 前端位置 | 后端位置 | 差异描述 |
|---|---|---|---|---|
| A-1 | 低（类型层） | `apps/mini-program/src/package_trade/pages/party-detail/index.vue:226` | `server/feige-service/.../payment/service/impl/PaymentServiceImpl.java:291`（`case "PARTY"`） | 前端 `PaymentBizType` 联合类型（`services/api/payment.ts:48`）**不含 `'PARTY'`**，调用处以 `bizType: 'PARTY' as PaymentBizType` 断言绕过。后端已支持 PARTY 分支（金额服务端取组局 price，支付回调 `fulfillBusinessOrder(PARTY)` 代占名额），运行时链路正确；但类型契约漂移会误导后续开发（如 TS 收窄/枚举遍历场景漏掉 PARTY）。建议把 `'PARTY'` 加入 `PaymentBizType` 并删除断言。 |
| A-2 | 低（类型层） | `apps/mini-program/src/package_trade/pages/party-detail/index.vue:269` | `PaymentOrderVO`（@feige/shared-types） | 轮询结果以 `paymentApi.queryStatus(payResult.payNumber) as { payState?: number }` 二次断言，未复用 `PaymentOrderVO` 类型的 `payState` 字段；与 A-1 同源（断言文化掩盖类型缺口），无运行时风险。 |
| A-3 | 信息 | `apps/mini-program/src/services/api/lottery.ts:99`（`data: { code }`） | `LotteryController.java:136-150`（`@RequestBody PrizeVerifyRequest`） | 初判疑似 "POST body vs @RequestParam" 断缝，复核后为**对齐**：后端走 `@RequestBody`，前端 JSON body 正确。记录在此防止后续复查误报。同类已复核对齐：`secondhand-chat/offer/accept/{chatId}`（前端 params ↔ 后端 `@RequestParam newPrice/itemId`）、`reward/{rewardId}/claim`（params `answerId` ↔ `@RequestParam`）、`activity/{id}/status`（params `status`）。 |

### A.2 重点接缝逐链路核对结果（近 3 天新增/修改，全部对齐）

| 链路 | 前端（文件:行） | 后端（文件:行） | 参数/响应消费 |
|---|---|---|---|
| 组局支付 | `package_trade/pages/party-detail/index.vue:224-231`（create bizType=PARTY，含 virtual 通道防御分支） | `PaymentServiceImpl.java:291` / 回调 `:1778` | 金额服务端取；`payNumber` 轮询 `paySearchStatus`（skipCache 防 TTL 快照）对齐 |
| 二手降价 | `services/api/secondhand.ts:335`（PUT `/{id}/price` body `{orderCost}`） | `SecondhandController.java:135-152`（`UpdatePriceRequest(BigDecimal orderCost)` + >0/scale≤2/在售 CAS） | 对齐 |
| 发货单号 | `secondhand.ts:342`（PUT `/{id}/delivery` body `{deliveryNo}`）；表单 `package_trade/pages/secondhand/my-center.vue:404-431`（≤64 字符前端预校验 + 乐观更新 deliveryNo/deliveredTime 本地时间戳） | `SecondhandController.java:158-180`（`DeliveryRequest(String deliveryNo)`，卖家本人 + escrowState=0 校验） | 对齐；`SecondhandOrderResult.deliveryNo/deliveredTime`（secondhand.ts:57-59）与 V36 两列透出口径一致 |
| 出价/接受出价 | `secondhand.ts:295-299`（offer body `{receiverId,messageContent,offerPrice,itemId}`；accept params `{newPrice,itemId}`） | `SecondHandChatController.java:79-133`（DTO 四字段对齐；服务端构造出价 JSON；接受侧 V45 `offerState` CAS） | 对齐；前端 `SecondhandChatMessage.offerState`（secondhand.ts:106）已接线 V45 |
| 退款凭证 | `secondhand.ts:320`（refund/request body `{reason, evidenceUrls}`）；`my-orders.vue:319` | `SecondhandController.java:281`（RefundRequestDTO evidenceUrls ≤6 张） | 对齐 |
| 活动核销 | `services/api/activity.ts:139`（POST `/{activityId}/verify`） | `ActivityController.java:224-233`（权限 + 30 次/60s 限流 + `VerifyResultVO`） | 对齐；签到侧 V5-R1-2 拒自签（`SignUpServiceImpl.java:174-181`）已核 |
| 抽奖核销 | `lottery.ts:90,99`（byContent 查询 + prize verify） | `LotteryController.java:83,136` | 对齐（含 `@NotBlank code`） |
| 凭证上传 | `verify-upload.utils.ts`（单图权威替换）+ `oss.ts:7-29`（POST `/v1/upload/image?folder=`） | `OssController.java:220-296`（folder 路径遍历校验、magic number、每日配额） | 对齐；身份认证页 "代次+单次锁+最新图替换" 与文档第 12 节描述一致 |
| 评价 | `secondhand.ts:183-190`（review/reviews/reviewed）+ `errand.ts:60`（POST `/v1/errand/{id}/rate`） | `SecondhandController.java:656-680`；`ErrandController.java:212-214` | 对齐 |
| 登出 | `auth.ts:13`（POST `/v1/auth/logout`） | `AuthController.java:148-150`（限流 10/60s） | 对齐；admin 端 revoke=true / 被动 401 revoke=false 防循环逻辑完好 |
| AI 会话 | `ai.ts:43-68`（sessions CRUD 4 端点 + 带 sessionId 流式 URL） | `AIController.java:247-295` | 对齐；`deleteSession` 期待 `{deleted:boolean}` ↔ 后端 `Map.of("deleted",true)`；列表 `PageResult.from(...)` ↔ 前端 `list` 主读 + `records` 兼容（V6-R3-04 修复生效） |
| 模板库 | `apps/admin/src/api/modules.ts:373-380`（templates CRUD）+ 小程序 `pageBuilder.ts`（published） | `PageTemplateLibraryController.java:30-74` + `PageBuilderController` | 对齐 |
| 反馈闭环（新） | admin `modules.ts:540-547`（admin/list + admin/{id} PUT）；小程序 `package_misc/pages/feedback/index.vue:144` | `FeedbackController.java:18-51`（/v1/feedback/list、/submit、/admin/list、/admin/{id}） | 对齐；V44 迁移 + `bbs_operation_record` 审计（FeedbackServiceImpl:126）已核 |
| 其余抽查（存在性 + 签名） | errand/exchange/wallet/remind/clockIn/reward/score/user/taskOrder/social 各取前 3 端点 | 类级 `@RequestMapping` 前缀 + 方法级路径组合模式确认 | 全部命中；36 个 API 文件 URL 提取覆盖、每文件 ≥2 抽查达标 |

**A 小结**：门禁断链 = 0；真实漂移仅 2 处类型层（A-1/A-2），无运行时断缝。

---

## B. 登出缓存覆盖核对

### B.1 缓存键生成与登出清理（结论：全覆盖，双保险）

| 端 | 缓存键构造 | 登出清理路径 | 覆盖判定 |
|---|---|---|---|
| 小程序 | `apps/mini-program/src/services/api/core.ts:175`：`` `${fullUrl}:s${schoolIdKey}:a${authScopeKey}` `` —— key 同时含 **schoolId**（跨校防串读）与 **accessToken FNV-1a 哈希**（token 变即换命名空间，且 token 明文不落键） | `stores/auth.ts:98-108` logout() → `auth-di.notifyCacheClear()` → `core.ts:110-113` 回调 `requestCache.clear()` + `pendingRequests.clear()`（**全量清空，非按键枚举**）；登录/刷新 token 场景 `core.ts:326` 同样全清 | ✅ 所有 GET 缓存端点（含新增 AI 会话列表、模板库、收藏、浏览历史、浏览历史/收藏的 `skipCache:true` 反而更保守）无需逐键登记即被全量覆盖 |
| Admin | `apps/admin/src/api/core.ts:229`：`` `${method}:${url}:s${getCurrentSchoolId()}` ``（键不含用户身份——BUG-5 注释明确） | `stores/auth.ts:136`（登录前防御性清空）+ `:159`（logout 清空）→ `clearRequestCache()`（core.ts:49 全量 clear）；写后失效 `invalidateCacheAfterWrite` 另有 POST/PUT/DELETE 全清 | ✅ 键不含身份 + 登出/登录双清 + TTL 仅 5s，换账号读旧快照窗口闭合 |
| 共享层 | `packages/api-core/src/index.ts`：LruCache/编解码/401 重试策略纯逻辑，不含状态 | — | 与本项无冲突 |

### B.2 本地 Storage 自建缓存（requestCache 之外）的用户维度核对

| 键 | 位置 | 用户维度 | 登出残留评估 |
|---|---|---|---|
| `feige_signup_paid_${uid}_${activityId}` | `package_misc/pages/sign-up/index.vue:201-204` | ✅ userId+activityId（`user?.id \|\| 'anonymous'`） | 残留不越权（键含 uid）；仅本地少量 orderNum 文本，可接受 |
| 课表设置 `${STORAGE_PREFIX}:${auth.user?.id \|\| auth.schoolId \|\| 'anon'}` | `package_schedule/pages/settings/index.vue:233` | ✅ userId 优先 | 同上 |
| 搜索历史 / 草稿 / 兴趣 / 主题 / onboarding | `pages/search/index.vue:323`、`pages/publish/index.vue:155`、`composables/useRecommend.ts:46` 等 | ❌ 无用户维度 | 登出不清理；内容为设备级偏好/草稿，无跨用户读取路径，属产品惯例，不构成接缝风险 |

**B 小结**：登出清缓存覆盖完整；无"新增缓存端点被登出遗漏"项。

### B.3 auth store `user.id` 空值防护（发货/核销/凭证上传入口）

| 入口 | 位置 | 防护 |
|---|---|---|
| 二手详情（发货/卖家操作入口的判定） | `package_trade/pages/secondhand/detail.vue:321,356,435` | ✅ `!!auth.user?.id && ...` 显式空值短路 |
| 发货/降价执行页（my-center） | `package_trade/pages/secondhand/my-center.vue` | 前端无显式 isAuthenticated 检查，依赖后端 401（`markDelivered`/`updatePrice` 均要求 JWT userId，SecondhandController:163-166/144-147 显式 UNAUTHORIZED）+ core.ts 401 统一刷新/登出。可接受（写操作后端权威），非缺口 |
| 核销页（verify） | `package_misc/pages/verify/index.vue` | 仅用 `auth.schoolId`；提交依赖后端 401。同上可接受 |
| AI 聊天 | `package_ai/pages/ai-chat/index.vue:117,124,165,397` | ✅ `auth.isAuthenticated` 四处显式防护 |
| 反馈提交 | `package_misc/pages/feedback/index.vue:144` | `userId: auth.user?.id` 允许空（后端 FeedbackController 提交端点可匿名/由 JWT 补齐），无崩溃路径 |

---

## C. 分享卡片覆盖缺口清单

现状（5 页已配置 `onShareAppMessage`/`useShareAppMessage`）：
- `pages/content-detail/index.vue`（帖子详情）
- `package_cross/pages/detail/index.vue`（跨校广场帖子详情）
- `package_errand/pages/errand-detail/index.vue`（跑腿详情）
- `package_errand/pages/errand-list/index.vue`（跑腿列表）
- `package_trade/pages/secondhand/detail.vue`（二手详情）

未覆盖清单（按传播价值排序，仅列清单不实施）：

| 优先级 | 页面 | 理由 |
|---|---|---|
| P0 | `package_trade/pages/party-detail/index.vue`（组局详情） | 组局本质是拉人凑局，分享是核心转化路径；详情页已支持支付占座，缺分享直接损失组局成局率 |
| P0 | `package_misc/pages/lottery/index.vue`（抽奖详情） | 抽奖是裂变属性最强的内容形态（参与/开奖双节点均可分享） |
| P1 | `pages/user-home/index.vue`（用户主页） | 个人名片传播；用户主页已含"加入的圈子"等社交聚合信息 |
| P1 | `package_misc/pages/reward/index.vue`（悬赏） | 悬赏需答题人流量，天然依赖分享扩散 |
| P1 | `package_misc/pages/hot-posts/index.vue`（热帖榜） | 榜单类是低成本高频分享素材 |
| P2 | `package_misc/pages/plate-detail/index.vue`（板块详情） | 板块引流 |
| P2 | `package_misc/pages/activity-list/index.vue` / `pages/sign-up/index.vue`（活动列表/报名） | 活动报名依赖转发 |
| P2 | `package_schedule/pages/review-detail/index.vue`（课表评价详情） | 低频但与既有课表分享语境一致 |
| P3 | `package_ai/pages/ai-chat/index.vue`（AI 会话） | 可选：分享会话卡片需注意隐私（会话内容不应随卡片泄露，仅分享落地页入口） |

---

## D. 文档终审表

### D.1 KNOWN-ISSUES-AND-OPS.md 第 10 节登记簿逐行核验（33 行）

**未修/部分/待决策 8 行 —— 全部属实（无"已修却标未修"反向错误）：**

| 编号 | 文档状态 | 代码证据（本次复核） | 判定 |
|---|---|---|---|
| D3-08 | 部分 | `PaymentScheduledTasks.java:24` Javadoc 仍明示"不覆盖(已知缺口): 提现转账/骑手入账/担保打款"；类内仅 retryCompensations/reconcileErrandFulfillment/closeExpiredPendingPayments 三个 @Scheduled | ✅ 属实 |
| D2-10 | 待决策（部署侧） | `EduSystemServiceImpl.java:416-421` HTTPS fail-fast 在；`.env.example:148` 示例仍为 `http://jwsys.gdpu.edu.cn/...` | ✅ 属实 |
| V2-7 | 待决策（运维） | sharding 默认未启用，`application-sharding.yml` 独立 profile | ✅ 属实 |
| r06-BUG-7 | 部分 | `EsSearchService.java:20` `batchIndex(List<Content>)` 仍仅 Content，无二手全量重建工具 | ✅ 属实 |
| V3-R1-6 | 未修/接受风险 | `SecurityUtils.java:91-96` `ROLE_ADMIN && schoolId==0` 跨校分支仍在 | ✅ 属实 |
| V4-R3-7 | 未修/接受风险 | `scripts/check-primitive-null.mjs:14` 盲区与适用边界声明在 | ✅ 属实 |
| V6-R1-6 | 未修/接受风险 | `Comment.java` 当前**无任何 schoolId/school_id 映射**（死列仍死）；V43~V46 均未触碰该列 | ✅ 属实 |
| r19 K8s | 需逐项核对 | 属上线前人工核对项，无代码态可判 | ✅ 保留 |

**已修行抽查 10 行 —— 全部有代码实证（无虚标）：**

| 编号 | 证据 |
|---|---|
| D2-11 | `EsIndexConsumer.java:85` 捕获 `CONTENT_NOT_FOUND` 跳过 ACK |
| V4-R1-4 | `SecondHandChatServiceImpl.java:195+` offerState CAS（`eq(getOfferState, PENDING).set(ACCEPTED)`）+ 已接受幂等返回 + 并发冲突分支；V45 迁移 + `SecondHandChat.offerState` 实体 + 前端 `offerState` 字段三端闭环 |
| V4-R3-6 | `usePageTemplates.ts:111-113` `window.addEventListener('storage', onStorage)` + 卸载清理 |
| PM-SOCIAL-P07 | `SignUpServiceImpl.java:174-181` verify_code 非空拒绝自签，提示组织者核销 |
| V6-R2-5 | `ContentController.java:160` 空结果短 TTL 负缓存注释与实现 |
| V6-R3-04 | `AIController.java:254` `PageResult.from(...)`；前端 `ai.ts:46` `records?` 兼容读 |
| V7-R1-7 | `V39__lottery_prize_verify_code.sql:164-167` 守卫式 `ADD UNIQUE KEY uk_lottery_participant_verify_code` |
| C-8 | `V42__entity_table_baseline.sql` 在链；哨兵测试 `V42EntityTableBaselineTest`（近期仍有维护，git status 可见） |
| C-8-TENANT | `MybatisPlusConfig.java`（feige-web，近期修改中）+ `MybatisPlusConfigCoverageTest` 在 |
| FEEDBACK-AUDIT-01 | `FeedbackServiceImpl.java:126` `operationRecordMapper.insert(new OperationRecord(...))` |

### D.2 admin-api.md 计数对账

| 口径 | 数值 | 判定 |
|---|---|---|
| `controller/admin/` Controller 文件数 | 23 | 与文档第 13-14 行"23 个 Controller"一致 |
| 实际方法级端点（@GetMapping 等，不含类级 @RequestMapping） | 85 | — |
| admin-api.md §2 表格端点行合计 | 85 | ✅ **零差**（逐 Controller 对比亦零差：Monitor 5/School 5/Score 1 等易漏项均在文档 2.2/2.4/2.6 节） |
| 文档全表行数 130 | = 85（§2 admin）+ §4 用户端新增（AI 会话 4、logout、组局 joined、二手改价/发货/凭证/仲裁等）+ §5 page-builder | 结构合理 |
| 备注 | route-sync 门禁口径"后端 513 端点"与本次全仓 grep 526 的差 = 统计口径（门禁排除 internal/回调/部分非前端消费端点），非文档错误 | — |

### D.3 DATABASE-MIGRATIONS.md 完整性

| 项 | 判定 |
|---|---|
| 迁移文件链 | V1~V46 **连续无缺号**（实际 46 个文件与文档 §2 清单逐一对应，V43~V46 四个新增迁移均已列入清单并附 §8/§9 补充说明） |
| rollback | U1~U13、U28~U42、**U43~U46 齐备**；缺失 U14~U27、U33 与文档第 78 行声明**完全一致**（多为加列/加索引类，文档给出手工 DROP 通用约定与门禁豁免原因） |
| 最新迁移回滚强制 | U46 存在，`check-migration-consistency.mjs` 要求满足 |
| 文档版本口径 | 头部"V1 ~ V46 + V_sharding_001"（2026-09-14 同步）与实物一致 |

---

## E. 构建产物健康

### E.1 dist 入库状态

`git ls-files` 确认 `apps/mini-program/dist` 与 `apps/admin/dist` **均未入库**（0 个跟踪文件）→ 按任务要求转为构建配置健康检查；以下体积为本地实测（供基线参考）。

### E.2 小程序分包体积（本地 dist 实测，微信限制：主包 ≤2MB、单分包 ≤2MB）

| 目录 | 体积(KB) | 判定 |
|---|---|---|
| pages/（主包页面） | 607 | ✅ |
| vendors.js | 514 | ✅（主包公共 vendor） |
| package_misc | 514 | ✅ 最大分包 |
| package_trade | 335 | ✅ |
| package_schedule | 217 | ✅ |
| package_errand | 150 | ✅ |
| taro.js | 124 | ✅ |
| package_cross | 90 | ✅ |
| package_rating | 72 | ✅ |
| package_ai | 30 | ✅ |
| **dist 总计** | **2825** | 主包运行时合计约 1.3MB（pages+vendors+taro+common），距 2MB 红线有余量但**为最紧约束**，新增主包依赖需关注 |
| 配置 | `app.config.ts:160` `lazyCodeLoading: 'requiredComponents'` + preloadRule 三档预加载 | ✅ 已优化 |

### E.3 Admin 构建配置

| 项 | 值 | 判定 |
|---|---|---|
| chunkSizeWarningLimit | 550KB（`apps/admin/vite.config.ts:44`） | 实测最大 chunk `echarts-*.js` 508KB < 550KB，**当前无静默超限**；`editor-*.js` 324KB、`index-*.css` 372KB 均在限内 |
| manualChunks | function 形式，zrender/echarts 独立拆包（A22 修复，注释在） | ✅ |
| onwarn | 过滤 @vueuse/core INVALID_ANNOTATION 噪音 | ✅ |
| dist 总计 | 3572KB（本地实测，未入库） | 健康 |

---

## 统计

- **门禁**：`check-api-route-sync` 通过（前端 199 端点，断链 = 0）；本次另对 36 个 API 文件做 URL 全提取、每文件 ≥2 抽查，重点链路（组局支付/核销/凭证/评价/降价/发货/登出/AI 会话/模板库/反馈 10 链路 + 抽查 10 文件）逐参数深核约 **50 端点**。
- **接缝漂移**：真实漂移 **2 处**（均类型层低危：A-1 PaymentBizType 缺 'PARTY'、A-2 queryStatus 二次断言），运行时断缝 **0**；初判疑点 1 处复核后为对齐（A-3）。
- **登出缓存**：两端登出均为全量清空 + 键含身份/校域维度，覆盖缺口 **0**；本地 storage 用户维度键 2 处合规、设备级键 5 处无风险。
- **分享覆盖**：已覆盖 5 页；缺口清单 **9 页**（P0×2 / P1×3 / P2×3 / P3×1）。
- **文档终审**：KNOWN-ISSUES 登记簿核验 **18 行**（未修 8 行全属实、已修抽查 10 行全有实证，反向错误 0）；admin-api.md 端点计数差 **0**（85 vs 85）；DATABASE-MIGRATIONS V1~V46 连续、rollback 缺口声明与实物一致。
- **构建健康**：两端 dist 未入库；小程序 7 分包 + 主包全部在限（最紧为主包 ~1.3MB/2MB）；admin chunk 最大 508KB < 550KB 阈值。
- **结论**：全局接缝状态良好，无阻断发布项；建议随下批改动顺手收口 A-1/A-2 两处类型断言，并按 C 表排期分享卡片补齐。
