# V2 上线前全面检查方案（逐模块功能验收 + 缺陷清查 + 顶级产品评审）

> 适用分支：codex/lowcode-platform-foundation → main 发布候选。
> 本方案与《V2-RELEASE-CHECKLIST.md》配套：那份管发布机制（备份/密钥/停写/回滚），本方案管**每个功能板块本身好不好用、有没有 bug、是不是该领域的顶级产品**。两者签核齐才算 Go。
> 证据目录：`audit-evidence/prelaunch-20261004/`（每模块一个文件，模板见附录 A）。
> 铁律：单元测试/静态门禁绿灯 ≠ 可用。凡是没在真实/staging 环境实测过的项（支付回调、通知送达、对象存储、恢复演练），必须显式登记为"未验证"，不得用绿灯冒充。

---

## 0. 总则

### 0.1 缺陷分级与上线规则

| 级别 | 定义 | 处理规则 |
|---|---|---|
| P0 | 功能不可用、资损、越权/租户穿透、数据丢失、支付/资金账目不平 | 归零才能上线 |
| P1 | 主路径缺陷、明显体验损伤、性能不达标、告警不送达 | 上线前必须修，或有 PM/SRE 双签豁免 |
| P2 | 非主路径缺陷、体验瑕疵 | 限期修复（上线后 2 周内），登记追踪 |
| P3 | 文案/样式细节 | 记录不阻断 |

### 0.2 角色分工

| 代号 | 角色 | 主责范围 |
|---|---|---|
| BE-A | 后端·资金交易域 | money、trade（二手）、errand（跑腿）、membership、settlement |
| BE-B | 后端·内容社交消息域 | content、social、messaging、notification、WebSocket、profile privacy |
| BE-C | 后端·平台能力域 | ai、lowcode、media、moderation、operation、search、rating、schedule、事件骨干 |
| BE-D | 后端·身份安全与管理端域 | identity、verification、access-policy、admin API、ratelimit、审计 |
| MC | 小程序工程师 | 全部 22 页 + 低代码渲染引擎 + H5 预览 |
| AD | 管理后台工程师 | 全部 27 路由 |
| QA | 测试 | 用例评审、执行陪跑、缺陷登记与回归 |
| PM | 产品 | 顶级评审（Phase 8）、豁免签核 |
| SRE | 运维 | Phase 0 环境、Phase 9 部署观测恢复 |
| SEC | 安全（可由 BE-D 兼） | Phase 7 安全专项 |
| DS | UI/UX 设计师 | Phase 6.5 视觉走查与整改设计稿 |

### 0.3 每个模块的通用验收动作（各节不再重复）

1. **门禁**：该模块相关单测/集成测试全绿，Surefire 无空跑（`assert-surefire-ran` 通过、skipped 数与发布清单一致）。
2. **功能走查**：在 staging（docker-v2 compose）上按用例清单逐条执行，前后端联动。
3. **异常走查**：断网、超时、重复提交、并发、非法参数、未登录/越权，逐条执行。
4. **观测**：该模块关键指标在 Grafana 有面板、关键告警有 runbook、日志能定位一次完整请求链路。
5. **UI 走查**：有用户面的模块按 Phase 6.5 视觉清单逐项过，偏离项登记缺陷并整改闭环。
6. **PM 评审**：按 Phase 8 的评审归属参加对应场次（A 类打分 / B 类打分 / C 类签核），62 个模块无一免审。
7. **证据**：输出 `audit-evidence/prelaunch-20261004/<模块ID>-<名称>.md`。

---

## Phase 0 环境准备（SRE，0.5 天）

1. `pnpm install --frozen-lockfile` 干净安装。
2. `docker-v2/docker-compose.yml` 起全栈：MySQL 8.4、Redis 7.4、RabbitMQ 3.13、Nginx、backend、monitoring（Prometheus/Grafana/Alertmanager）、alertbridge。按 `docker-v2/.env.example` 配置，**拒绝式默认**：缺密钥必须显式提供，不允许兜底值。
3. Flyway 迁移到最新（V1–V52），`check-v2-migrations`、`check-baseline-table` 通过；rollback 目录 `U*` 已预核对与 V1–V52 编号一一对应（52/52）。
4. Elasticsearch 8.17 若不启用，登记"搜索降级路径已验证"或列为未验证项（对应 `product-acceptance.mjs` 的 `degradedWhenEsDown` 要件）。
5. 造数与账号矩阵：2 个学校 × {学生、骑手、平台管理员、校级管理员、审核员、财务、运营}（对齐 `product-acceptance.mjs` 的 admin permission matrix），另备第二个学生号做越权/隐私视角验证；测试商品/跑腿单/帖子素材。
6. **微信平台前置（有审核周期，D1 当天启动并行）**：`apps/mini-program/project.config.json` 当前 appid 是 `touristappid`（游客号）——上线前必须替换为正式 appid；配置服务器合法域名（request/upload/download）、用户隐私保护指引、服务类目；支付商户号与回调域名核对。提审预留 ≥2 个工作日。

## Phase 1 自动化门禁基线（全员各跑各的，0.5 天，全绿才进 Phase 2）

```bash
# 前端/契约（仓库根）
pnpm type-check && pnpm test && pnpm build
pnpm api:generate && node scripts/v2/check-contract-sync.mjs

# 后端（server-v2/）
mvn -B -ntp clean test
mvn -B -ntp -Pintegration test        # 需要 Docker daemon
mvn -B -ntp -Pci verify -DskipTests

# V2 门禁（仓库根，逐条跑）
node scripts/v2/assert-v2-only.mjs --selftest
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
node scripts/v2/check-sql-shape.mjs          # 拦"真库拒收、单测全绿"的 jOOQ 形状问题
node scripts/v2/v1-blast-radius.mjs          # V1 残留影响面清查
node scripts/v2/run-e2e-suite.mjs            # E2E 判据执行器（需 Docker）：堵死"SKIP 被读成 PASS"
```

检查 Surefire 报告实跑数与 skipped 数，输出 `phase1-baseline.md`。

---

## Phase 2 后端逐域验收（BE 分域主责，QA 陪跑，约 4 天）

> 每域动作 = 总则 0.3。用例编号规则：`B<域号>-<序号>`。以下只列各域**特有**用例与风险点。

### B1 认证与会话（BE-D）
代码：`AuthController`、`feige-identity`、`V2MfaController`；小程序 auth/school-switch/security/settings；后台 login/session/users。
- 功能：登录/登出、token 刷新（api-core 双端）、MFA 开启与校验、学校上下文切换后数据隔离生效、会话管理页可见在线会话并可踢出。
- 异常：过期 token 并发刷新不互踩（api-core 有去重设计，验证之）；MFA 错 5 次锁定；跨校 token 访问他校资源返回 403 且审计留痕。
- 安全：密码策略、登录限流（infrastructure/ratelimit）、会话固定。
- PM 评审：对标微信登录体验——静默续期无感、切换学校 ≤2 步。

### B2 实名/学校认证（BE-D）
代码：`V2VerificationController`、`V2AdminVerificationController`、V8/V9 迁移。
- 功能：提交材料→后台 verifications 审核（过/驳）→用户端状态流转；驳回后可重提。
- 异常：审核中重复提交被幂等拒绝；审核员只见本校申请（租户隔离）。
- 关联：B13 骑手入驻以此为准入，验证联动生效。

### B3 校园聚合页（BE-B）
代码：`V2CampusController`；小程序 campus 页。
- 功能：聚合数据（公告/热帖/活动入口）与学校上下文一致；空校（无数据）返回结构化空态而非报错。

### B4 内容域（BE-B）
代码：`V2ContentController`、`V2ContentFeedController`、V12 分享镜像、V22 submitted_at。
- 功能：发布（文字/配图）/编辑/删除；feed 分页（首屏、下拉刷新、翻页无重无漏）；分享计数镜像一致性（content_facts_shares_mirror）。
- 异常：删除后 feed/详情/收藏/通知四处同步消失；并发编辑以服务端时间为准；503 配图场景（评论配图契约已有声明）降级展示。
- 安全：XSS 内容过滤走 moderation 链路（联动 B18）；越权改他人帖 403。

### B5 社交互动（BE-B）
代码：`V2CommentController`、`V2ReactionController`、`V2FavoriteController`、`V2FollowController`、V42/V46/V47 迁移。
- 功能：评论（楼中楼）、B7 五档长按表态（可换可取消）、收藏/取消、关注/取关、收藏页分维度（item_target_dimension）。
- 并发：同一评论高频点赞计数不重不漏；表态幂等（重复请求结果不变）。
- 通知联动：被评论/被关注产生通知且去重（message_dimension dedupe）。

### B6 搜索（BE-C）
代码：`platform/search`、`infrastructure/search`、V6 读模型、`SearchIndexMirrorHandler`。
- 功能：帖/商品关键词命中、分页、空词防护；四要件逐条实测（`product-acceptance.mjs` REQUIREMENTS.search）：分词 tokenization、错别字纠错 typoCorrection、无结果推荐 noResultRecommendation、ES 宕机降级 degradedWhenEsDown。
- 关键决策项：ES 未启用时的降级路径（DB LIKE 或禁用入口）必须有实测证据，否则登记未验证。

### B7 私信（BE-B）
代码：`V2DirectMessageController`、`feige-web/ws` 四类、V48 会话历史、ImRetentionDestroyWorker。
- 功能：会话列表（dm-list）按最近消息排序、聊天记录分页、发送/已读。
- 异常：WebSocket 断线重连后消息不重不漏；向已注销/拉黑用户发送被拒；保留期销毁任务执行后历史按策略清理。
- 并发：两端同时发消息顺序一致。

### B8 通知（BE-B）
代码：`V2NotificationController`、`platform/notification`、`infrastructure/notify`、V46。
- 功能：站内通知列表、已读/全读、类型过滤。
- 关键：**真实通知渠道（订阅消息/推送）送达必须实测**，compose 环境模拟送达不算数，不可实测则登记未验证。alertbridge 告警送达验证联动 Phase 9。

### B9 资料与隐私（BE-B）
代码：`V2ProfilePrivacyController`、V19、V45。
- 功能：隐私开关逐项生效（如隐藏关注列表/本校可见）；他人视角验证开关确实生效（用第二个测试号看）。
- 安全：mass assignment——请求体伪造 privacy 字段不生效。

### B10 媒体（BE-C）
代码：`V2MediaController`、`infrastructure/storage`、`infrastructure/mediascan`。
- 功能：上传（图片/视频）、缩略、访问鉴权（私有图带签名）。
- 异常：超大文件/超尺寸拒绝且提示可读；非图片后缀伪造被 mediascan 拦截。
- 关键：**对象存储未接真实环境则登记未验证**；本地 minio/磁盘方案的容量与清理策略需验证。

### B11 二手交易（BE-A）
代码：`V2ListingController`、`V2SecondhandOrderController`、`V2SecondhandPolicyController`、`V2SecondhandRatingController`、V18/V41/V43/V48/V49/V50/V26。
- 功能：发布商品→搜索/浏览→下单→支付→确认→互评→费用快照对账；下架/编辑价格后订单按快照结算（V50 语义）；配额与会员积分抵扣（V41）；pending refund 工单全流程（V26）。
- 并发：同一商品两人同时下单，只有一个成功，另一个明确失败；库存/状态 CAS 生效（V16/V17 adapter CAS）。
- 资金红线：订单金额以 `Money`（`long` minor）整数计量、全链无浮点（`BigDecimal` 仅 I/O 边界）；退款金额 ≤ 实付；账目 ledger 平（联动 check-ledger-intact）。
- PM 评审：对标闲鱼/转转校园——议价、成团、曝光分发可列为差距项记录。

### B12 跑腿（BE-A）
代码：`V2ErrandOrderController`、`V2ErrandFulfillmentController`、V37–V40、V21/V25/V27、CommerceTimeoutDispatcher。
- 功能：发单→接单→履约（V4 状态机）→分区交接（zone/handoff）→完成→结算（rider income）；SLA 超时触发与申诉（V39）；fulfillment 配置后台可改（V38）。
- 异常：超时自动流转由 CommerceTimeoutDispatcher 驱动——**验证定时任务真实触发**（不是只测 service 层）；取消单 pending refund（V27）；骑手收入为 null 的历史单兼容（V25）。
- PM 评审：对标美团跑腿/uu——接单响应速度、SLA 公示、申诉体验。

### B13 骑手（BE-A）
代码：`V2RiderProfileController`、后台 `V2AdminErrandProfileController`、`V2AdminErrandZoneController`。
- 功能：入驻申请（联动 B2 认证）→审核→接单资格生效→zone 指派；被吊销资格后存量单处理路径。
- 小程序端：rider-onboarding 全流程走通。

### B14 会员（BE-A）
代码：V41、membership 页、payment 联动。
- 功能：购买会员→权益（二手配额提升/信用分展示）即时生效；到期后配额回落；重复支付幂等。

### B15 资金（BE-A，最高风险域）
代码：`V2WalletController`、`V2PaymentController`、`V2WithdrawalController`、`PaymentCallbackController`、money/domain 四子域、V2/V15/V20/V23、MoneyJobDispatcher。
- 功能：充值→回调入账→余额可查；提现申请→审核→出账；对账（reconciliation）与结算（settlement）任务真实执行。
- **必须实测**：真实支付回调（或支付沙箱 harness：`scripts/v2/payment-sandbox-harness.mjs`）——重放回调不重复入账（V23 biz_ref 幂等）；乱序回调（先成功后处理中）最终态正确；回调签名校验失败拒绝。
- 并发回归：同账户并发提现不超余额；并发入账/出账账目平。检查是否有对应并发回归测试，没有则补。
- 证据：账目流水表导出+人工核对一份完整交易闭环。

### B16 AI（BE-C）
代码：`V2AiController`、`platform/ai`、V24/V31–V35、AiRecoveryDispatcher。
- 功能：多轮会话、场景用量统计（scene/usage/conversation）、引用（citation）关联正确。
- 异常：AI 服务未配置时**显式降级或拒绝**（不许伪装成功——验证之）；用量恢复租约（recovery lease，V33）防重复补偿；消息用量唯一约束（V34）防双计。
- 成本：单用户限频/限流生效。

### B17 低代码后端（BE-C）
代码：`V2LowcodeRuntimeController`、`platform/lowcode`、V44 发布守卫、api-contract lowcode schema 模块（原 page-renderer-schema 包已随 V2 编辑器退役）。
- 功能：pageKey 拉取当前 PUBLISHED 版本；草稿不可见；发布守卫（active guard）防双活跃版本。
- 安全：数据源查询注入防护——schema 白名单外字段拒绝；未发布页面 API 404。
- 证据：一份"搭建→发布→小程序可见→再发布→小程序热更"的完整时间线。

### B18 审核与举报（BE-C）
代码：`V2ContentReportController`、`V2AdminModerationController`、后台 content-review/report-review。
- 功能：举报→队列→处置（删帖/封禁/驳回）→通知举报人；机审（moderation）拦截命中词内容进人审队列。
- 安全：审核员越权处置他校内容 403；处置动作写审计（V28 outcome）。

### B19 运营（BE-C）
代码：`V2AdminOperationController`、`V2AdminReadController`、announcements/activities/boards、V52 论坛设置、V7。
- 功能：公告/活动/课程发布与下架、客户端展示联动；论坛设置（发帖开关等）客户端即时生效；已读位（read path indexes V51）正确。

### B20 课表（BE-C）
代码：`platform/schedule`（Course/CourseSession/CourseMaterial/Teacher/TermWeek）、后台 courses。
- 功能：课程/课节/教材 CRUD、周次（TermWeek）计算正确；客户端展示联动（若有）。

### B21 评分（BE-C）
代码：`V2SecondhandRatingController`、`platform/rating`、V49。
- 功能：交易完成后互评、评分展示、刷分防护（每单一次唯一）。

### B22 论坛/版块（BE-B + BE-C）
代码：`V2ForumSettingsClientController`、`V2AdminForumSettingsController`、boards。
- 功能：版块树管理、发帖到版块、版块级设置覆盖全局。

### B23 反馈（BE-D）
代码：V36、feedback 页、后台 feedback。
- 功能：提交→后台回复→用户端可见回复；submission 幂等（V36）防重复提交。

### B24 管理端横向能力（BE-D）
代码：admin/ 下 13 个 Controller、V28/V29/V30。
- 功能：导出任务（running lease V29 + attempt isolation V30）——两个管理员同时导出不互踩、失败可重试；操作审计全量落库（含 outcome）。
- 安全：越权矩阵全测——管理员 A 校访问 B 校数据一律 403 + 审计。

### B25 WebSocket 实时通道（BE-B）
代码：`feige-web/ws`（ChatWebSocketHandler、ChatSessionGateway、握手拦截器）、`infrastructure/realtime`。
- 功能：握手鉴权（伪造 token 拒绝）、心跳保活、单机多端在线。
- 异常：RabbitMQ 断开期间消息缓存与补投；连接数打满时的拒绝策略与告警。

### B26 事件骨干（BE-C，贯穿域）
代码：`feige-bootstrap/event`（OutboxDispatcher、各 Dispatcher/Worker 12 类）、`infrastructure/rabbit`、`platform/event`（InboxConsumerTemplate）、V5。
- 功能：outbox→RabbitMQ→inbox 全链实测（有彩排证据 `audit-evidence/b4-rabbitmq43-rehearsal-20261003.txt`，**本轮需在当前代码上复测**）。
- 幂等：任意事件重放两次，业务结果不变（至少覆盖：订单事件、支付事件、索引镜像）。
- 观测：EventBacklogGauges 积压告警真实触发演练。

### B27 基础设施安全与横切（BE-D）
代码：`infrastructure/ratelimit`、`contracts/idempotency`、`infrastructure/security`、`web/error`、`web/observability`、`V2ReadinessController`。
- 功能：限流阈值触发返回 429 且可配置；幂等键重复请求返回首次结果；统一异常体不泄漏堆栈；readiness/liveness 探针语义正确（依赖不可用时 readiness 失败）。

---

## Phase 3 小程序逐页验收（MC 主责，QA 陪跑，约 4 天）

> 注册表以 `app.config.ts` 为准：主包 17 页（含 2 个 H5-only）+ 交易分包 5 页 = 22 页。每页通用项：onLoad/onShow 数据刷新正确、下拉刷新与触底加载、深链直达（带参冷启动）、登录态失效跳转、空态/加载态/错误态三态齐全、深色模式（darkmode 已开）无不可读区域。
> 真机矩阵（对齐 `product-acceptance.mjs` manualDeviceCases）：微信开发者工具 + iOS 最低支持版/最新版 + Android 最低支持版/最新版 + 一台低端 Android（内存压力场景）；每台必过：前后台恢复、连点幂等、弱网重试、WebSocket 重连、支付回调等待、通知补偿。基础库按 3.5.5 起步验证，提审前用微信最新稳定版复测。语言矩阵：简/繁/英三语过一遍下单跨天与通知展示。

### M1 Tab 框架与全局（feed / dm-list / profile）
- tabBar 三入口（广场/消息/我的）切换无闪烁；主包体积预算复核（editor-preview 已从 weapp 剔除——验证构建产物确实不含）。
- 全局：theme.json 变量在深浅色下逐项核对；crash-buffer 崩溃缓冲上报路径验证。

### M2 认证流（auth / school-switch / security / settings）
- 首装引导→登录→选校主流程；security 页改密/MFA 管理与 B1 联动；settings 各开关真实生效。

### M3 内容消费（content-detail / search / favorites / notifications）
- 详情：图片预览、评论直达、分享；搜索：结果分页与关键词高亮；收藏页分维度展示；通知点击跳转正确落地页。

### M4 内容生产（publish）
- 图文发布（选图压缩、上传进度、失败重试）、草稿、发布成功后回 feed 可见。

### M5 社交交互（user-profile + 各页互动件）
- 长按表态面板五档切换/取消（B7 的 UI 面）；关注按钮状态多端同步。

### M6 私信（dm-list / chat）
- 长连接生命周期：进页建连、退页断连、后台回前台重连；弱网（Proxy 断网 10s）恢复后消息补齐；图片消息发送。

### M7 校园聚合（campus）
- 各入口卡片数据与后台配置一致（联动 B3/B19）。

### M8 二手（listing-publish / secondhand-order）
- 发布→我的商品→卖出/买入订单列表→订单详情状态流转与 B11 完全一致；评价入口仅交易完成后出现；退款申请 UX 与工单状态同步。

### M9 跑腿（errand-order）
- 发单/接单双角色走查；SLA 倒计时展示与后端超时判定一致；申诉入口。

### M10 骑手入驻（rider-onboarding）
- 材料提交→审核状态轮询→通过后接单 Tab 出现；驳回后的重提 UX。

### M11 会员（membership）
- 权益展示与实际配额一致；拉起支付→支付结果页→配额即时刷新。

### M12 低代码运行时（lowcode 页 + lowcode/ 四件套）
- `?pageKey=` 各已发布页渲染正确；15 个渲染组件逐一在真机过（SwiperBanner 轮播、DataList 分页、ProductGallery 图集、ActivityCountdown 倒计时归零行为、ControlledEntry 权限拦截）；action-executor 各动作（跳转/请求/弹窗）与 data-source-fetcher 缓存行为验证；schema 非法时降级不白屏。

### M13 H5 预览（editor-preview-v3）
- weapp 构建确认剔除（包内无此路由）；H5 端预览与后台 v3 编辑器数据一致（旧 editor-preview 已随 V2 编辑器退役）。

### M14 反馈（feedback）
- 提交/截图上传/回复查看与 B23 联动。

---

## Phase 4 管理后台逐路由验收（AD 主责，QA 陪跑，约 3 天）

> 以 `router/index.ts` 为准：login + `/v2` 下 26 路由。每路由通用项：权限守卫（未登录跳 login、越权菜单不可见）、列表页筛选/分页/排序、表单校验与提交反馈、批量操作二次确认、深色/浅色、i18n 切换无缺词（scripts/v2/i18n-check.cjs）。

| 路由组 | 验收要点 | 联动 |
|---|---|---|
| A1 login / session | 登录失败提示、会话列表与踢出、记住我 | B1 |
| A2 dashboard | 各卡片数据与源库一致（抽样 3 项人工对数） | 全域 |
| A3 users | 搜索/封禁/解封/资料查看，操作留痕 | B1/B9 |
| A4 contents（content-review） | 机审队列+人审处置、批量操作 | B4/B18 |
| A5 reports（report-review） | 举报处置全流程、误报驳回 | B18 |
| A6 verifications | 材料查看、过/驳、重提闭环 | B2 |
| A7 orders | 二手+跑腿订单统一查询、退款工单处理 | B11/B12/B15 |
| A8 errand / errand-settings | 骑手档案、zone 划分地图/表单、SLA 配置即时生效 | B12/B13 |
| A9 secondhand-settings / -review / -user-profile | 类目与费率设置、商品审核、用户信用页 | B11 |
| A10 ratings | 评分列表、违规评价删除 | B21 |
| A11 forum-settings / boards | 设置下发即时生效、版块树编辑 | B19/B22 |
| A12 pages / editor-v3 / page-release | **重点**：v3 编辑器 15 组件拖拽/属性面板/保存草稿/预览/发布守卫；发布后小程序热更（v2 编辑器已退役，退出检查范围） | B17/M12/M13 |
| A13 ai | 用量报表、场景配置 | B16 |
| A14 announcements / activities / courses / feedback | 四类内容 CRUD 与端上联动 | B19/B20/B23 |
| A15 security / audit-logs / access-policy | 策略编辑生效、审计检索、导出租约双开不互踩 | B24/B27 |

---

## Phase 5 共享包与契约（各端主责交叉复核，1 天）

| 包 | 验收 |
|---|---|
| api-contract | 152 路径与实现零漂移（check-contract-sync + 契约测试）；生成类型新鲜（重跑 api:generate 后 git diff 为空） |
| api-core | token 刷新并发去重、缓存按租户隔离（换号后读不到前号缓存）、去重键 TTL |
| api-contract/lowcode（原 page-renderer-schema） | 校验器对非法 schema 全拒绝、预览通道数据结构一致 |
| shared-types | 前后端类型抽样对拍（重点：金额、状态机枚举） |
| i18n | 两语言键覆盖率 100%（scripts/v2/i18n-check.cjs）、缺键回退策略 |
| ui | 5 组件在 admin 全量路由扫描中无样式破损 |

---

## Phase 6 端到端业务旅程串联（QA 主导，对应域 BE/MC/AD 陪同，约 2 天）

> 每条旅程在 staging 全新账号跑通全链，记录每步实际耗时与异常截图。任何一步失败即登记缺陷并回退重跑。设备面验收以 `scripts/v2/product-acceptance.mjs` 的 manualDeviceCases 清单逐条签核收口并归档结果。

| 编号 | 旅程 | 覆盖 |
|---|---|---|
| J1 | 注册→认证→选校→逛 feed→发帖→被评论/表态/关注→收通知 | B1-B5/B8/M1-M5 |
| J2 | A 私信 B→实时收发→离线消息补齐 | B7/B25/M6 |
| J3 | 二手全闭环：发布→搜索→下单→支付回调→确认收货→互评→费用快照核对→（分支）退款工单 | B11/B15/M8/A7 |
| J4 | 跑腿全闭环：发单→骑手接单→分区交接→SLA 超时→申诉→结算→骑手收入入账 | B12/B13/M9/A8 |
| J5 | 资金全闭环：充值→对账→提现→审核→出账→账目导出核对 | B15/A7 |
| J6 | 会员购买→配额生效→二手发布配额联动→到期回落 | B14/M11 |
| J7 | 低代码全链：编辑器搭建→发布→小程序渲染→改版再发布→热更→H5 预览对照 | B17/A12/M12/M13 |
| J8 | 审核闭环：发违规内容→机审拦截→人审→处置→举报人/作者双侧通知 | B18/A4/A5 |
| J9 | 骑手入驻闭环：申请→审核→接单→跑单→评价 | B2/B13/A6/M10 |
| J10 | AI 会话：提问→引用→用量统计→（模拟故障）恢复租约补偿 | B16/A13 |
| J11 | 运营联动：发公告/活动→端上可见→论坛开关即时生效 | B19/A11/A14/M7 |
| J12 | 媒体链路：上传→扫描→帖子引用→删除内容后存储清理 | B10/B4 |

## Phase 6.5 UI/视觉设计走查（DS 主责，MC/AD 配合整改，约 1.5 天）

> 背景：功能正确 ≠ 视觉合格。本轮已知实感反馈：**跑腿（errand）UI 观感差**——开检首日即登记为已知视觉缺陷 **D-UI-001（P1）**：DS 出整改稿 → 工程师落稿 → DS 复核 → Phase 8 场4 复评，评分不达 4.0 不得上线。其余模块同步走查，不允许"能用就行"。

**走查基线（以仓库真实设计资产为准，不新造规范）**：`apps/mini-program/src/v2/shared/design-tokens.scss`（品牌靛蓝 + 语义色 + 深浅双通道）、`theme.ts`（light/dark/system 三态）、`theme.json`（原生导航/tabBar 变量）、`packages/ui` 五组件、admin `styles/`。DS 第一件事是确认基线本身达标——token 体系已相当完整，走查重点是**揪出没按 token 执行的页面**（硬编码色值、私造间距字号），而不是重写规范；若发现 token 缺口先补 token，禁止逐页硬编码特例。

**每页/每路由视觉清单（有用户面的 22 个小程序页 + 后台核心页全部过）**：
1. **布局与间距**：栅格对齐、留白节奏、安全区（iOS 底部横条）、异形屏适配。
2. **字体层级**：标题/正文/辅助文案的字号字重来自 token；无溢出/截断异常。
3. **色彩与对比度**：语义色（成功/警告/错误）统一取 token；正文对比度 ≥4.5:1；深色模式逐页切一遍（darkmode 已开启），无深色下白底残块、无不可读文字。
4. **图标与热区**：尺寸风格统一，可点图标热区 ≥44px；空态/错误态有设计过的插图或图形，不允许裸文字。
5. **三态视觉**：加载（统一骨架屏样式）、空态、错误态都有视觉稿级别的质量。
6. **动效与反馈**：点击态/过渡不突兀，长列表滚动不掉帧。
7. **跨端一致性**：同类组件跨页一致（按钮/卡片/弹窗/标签）；小程序与后台同一品牌语言。

**执行方式**：DS 逐页截图（深浅色各一套）→ 对照 7 项清单标注 符合/偏离/缺失 → 偏离项登记缺陷（视觉类默认 P2；不可读、影响品牌信任、或该模块主路径的升 P1）→ MC/AD 限期整改 → DS 复核闭环。产出 `phase65-ui-review.md`：走查矩阵（22 页 × 7 项 + 后台核心 10 页）+ 整改前后对比图。

**跑腿专项（D-UI-001）**：DS 对 errand-order（发单/接单/详情/状态流转）+ rider-onboarding 出完整视觉稿；整改后由 PM 在 Phase 8 场4 复评——这是本轮唯一预设的"先整改后评审"模块。

---

## Phase 7 稳定性 / 性能 / 安全专项（SEC + SRE + QA，约 3 天）

1. **并发与幂等回归**：资金（同账户并发充值/提现/退款）、订单（同一商品/跑腿单并发接）、互动（并发点赞计数）、事件重放（任意 MQ 消息重投两次）。缺测试的先补测试再修。
2. **性能**：P95 阈值（staging 实测并标注环境规格）——feed 首屏 <800ms、内容详情 <500ms、下单提交 <1s、支付回调处理 <2s；压测用 payment-sandbox-harness + 并发脚本。慢查询审计：对 feed / 订单列表 / 钱包流水的前 10 条高频查询跑 EXPLAIN，必须索引命中、无全表扫。小程序主包体积与启动耗时基线记录。
3. **故障演练**：杀 backend 容器自愈、MySQL 主从/备份恢复、RabbitMQ 队列积压与消费恢复、Redis 失效降级。恢复演练按《V2-RECOVERY-DRILL.md》执行并留证。
4. **安全**：`zap-scan` 工作流跑通并清 P0/P1；越权矩阵（横向：他校/他用户；纵向：普通用户→管理接口）；密钥扫描（仓库 + 镜像）；限流与幂等实测；小程序敏感信息（key/secret）不在包内。

## Phase 8 PM 顶级产品评审（PM 主责，各模块主责工程师演示，约 2–3 天）

### 8.0 覆盖总则：62 个模块无一免审

全仓 62 个功能模块（后端 B1–B27、小程序 M1–M14、后台 A1–A15、共享包 P1–P6）**无论功能大小、代码长短，全部进入 Phase 8，不允许"太小不用审"**。按用户可感程度分三类评审方式：

| 方式 | 适用 | 动作 |
|---|---|---|
| A 类·产品体验评审 | 有直接端上用户面的模块（合并为 8 个评审场） | 30–45 分钟真机演示 + 走查 + 五维评分 |
| B 类·后台效率评审 | 管理后台路由与配置面（14 个场次） | 20 分钟操作演示 + 三维评分（操作效率/易错防护/信息可读），每维 ≥4 通过 |
| C 类·签核确认 | 无直接用户面的模块（B25/B26/B27、P1–P6 共 8 项） | PM 确认缺陷台账中该模块无未处理的用户可见 P0/P1，并抽查一个用户触点（如限流提示文案、统一错误页），签字不评分 |

### 8.1 A 类评审场与模块归属（8 场，覆盖全部端上模块）

| 场次 | 评审对象 | 覆盖模块 | 建议对标 | 演示脚本 |
|---|---|---|---|---|
| 场1 | 内容社区（feed/发布/详情/搜索/互动/收藏/通知触达/媒体上传） | B3、B4、B5、B6、B8、B10、M1、M3、M4、M5、M7 | 小红书（基础体验档） | J1 |
| 场2 | 私信 IM（实时收发/断线补偿） | B7、B25、M6 | 微信基础体验 | J2 |
| 场3 | 二手交易（含互评） | B11、B21、M8 | 闲鱼/转转校园场景 | J3 |
| 场4 | 跑腿与骑手 | B12、B13、M9、M10 | 美团跑腿/众包骑手端 | J4 |
| 场5 | 会员与支付体验 | B14、B15、M11 | 主流小程序会员 + 微信支付（PM 只评支付等待/结果/失败态 UX 与资损提示文案；账务正确性归 Phase 2 技术验收，不重复评） | J5/J6 |
| 场6 | 低代码建页 | B17、M12、M13、A12 | 微搭/宜搭（校园轻量档） | J7 |
| 场7 | AI 助手 | B16 及端上会话入口 | 主流 AI 助手小程序 | J10 |
| 场8 | 账号与信任（登录/认证/隐私/设置/反馈） | B1、B2、B9、B23、M2、M14 | 微信账号体系 | M2 走查 + J9 认证段 |

### 8.2 B 类后台效率评审（14 场，逐路由打分）

A1 login/session、A2 dashboard、A3 users、A4 contents、A5 reports、A6 verifications、A7 orders、A8 errand 与 errand-settings、A9 secondhand 三路由、A10 ratings、A11 forum-settings 与 boards、A13 ai、A14 announcements/activities/courses/feedback、A15 security/audit-logs/access-policy。
关联后端域的管理面并入对应场演示：B18 审核操作效率（A4/A5）、B19 运营配置（A14）、B20 课表（A14）、B22 版块管理（A11）、B24 导出与审计效率（A15，含双管理员并发导出演示）。

### 8.3 C 类签核确认（8 项）

B25 WebSocket（连接稳定性结论并入场 2 演示、单独签核）、B26 事件骨干、B27 基础设施安全、P1 api-contract、P2 api-core、P3 api-contract/lowcode（原 page-renderer-schema）、P4 shared-types、P5 i18n、P6 ui。签核动作按 8.0 表执行。

### 8.4 逐模块评分总表（62 行，缺一行即评审未完成）

归档 `phase8-pm-review.md` 时必须包含以下 62 行总表，每行填评分与结论：

| 模块 | 名称 | 方式 | 场次 | 评分 | 结论 |
|---|---|---|---|---|---|
| B1 | 认证与会话 | A | 场8 | | |
| B2 | 实名/学校认证 | A | 场8 | | |
| B3 | 校园聚合 | A | 场1 | | |
| B4 | 内容 | A | 场1 | | |
| B5 | 社交互动 | A | 场1 | | |
| B6 | 搜索 | A | 场1 | | |
| B7 | 私信 | A | 场2 | | |
| B8 | 通知 | A | 场1 | | |
| B9 | 资料与隐私 | A | 场8 | | |
| B10 | 媒体 | A | 场1 | | |
| B11 | 二手交易 | A | 场3 | | |
| B12 | 跑腿 | A | 场4 | | |
| B13 | 骑手 | A | 场4 | | |
| B14 | 会员 | A | 场5 | | |
| B15 | 资金 | A | 场5 | | |
| B16 | AI | A | 场7 | | |
| B17 | 低代码后端 | A | 场6 | | |
| B18 | 审核与举报 | A+B | 场1 + A4/A5 | | |
| B19 | 运营 | B | A14 | | |
| B20 | 课表 | B | A14 | | |
| B21 | 评分 | A | 场3 | | |
| B22 | 论坛/版块 | B | A11 | | |
| B23 | 反馈 | A | 场8 | | |
| B24 | 管理端横向 | B | A15 | | |
| B25 | WebSocket | C | 场2 旁听 | | |
| B26 | 事件骨干 | C | — | | |
| B27 | 基础设施安全 | C | — | | |
| M1 | Tab 框架与全局 | A | 场1 | | |
| M2 | 认证流 | A | 场8 | | |
| M3 | 内容消费 | A | 场1 | | |
| M4 | 内容生产 | A | 场1 | | |
| M5 | 社交交互 | A | 场1 | | |
| M6 | 私信端 | A | 场2 | | |
| M7 | 校园聚合端 | A | 场1 | | |
| M8 | 二手端 | A | 场3 | | |
| M9 | 跑腿端 | A | 场4 | | |
| M10 | 骑手入驻端 | A | 场4 | | |
| M11 | 会员端 | A | 场5 | | |
| M12 | 低代码运行时 | A | 场6 | | |
| M13 | H5 预览 | A | 场6 | | |
| M14 | 反馈端 | A | 场8 | | |
| A1 | 登录与会话 | B | — | | |
| A2 | dashboard | B | — | | |
| A3 | 用户管理 | B | — | | |
| A4 | 内容审核 | B | — | | |
| A5 | 举报审核 | B | — | | |
| A6 | 认证审核 | B | — | | |
| A7 | 订单管理 | B | — | | |
| A8 | 跑腿管理 | B | — | | |
| A9 | 二手管理 | B | — | | |
| A10 | 评价管理 | B | — | | |
| A11 | 论坛设置与版块 | B | — | | |
| A12 | 低代码编辑器 | A | 场6 | | |
| A13 | AI 管理 | B | — | | |
| A14 | 运营四件 | B | — | | |
| A15 | 安全与合规 | B | — | | |
| P1 | api-contract | C | — | | |
| P2 | api-core | C | — | | |
| P3 | api-contract/lowcode（原 page-renderer-schema） | C | — | | |
| P4 | shared-types | C | — | | |
| P5 | i18n | C | — | | |
| P6 | ui | C | — | | |

### 8.5 评分表与判据

A 类五维（每维 1–5 分）：功能完整度 / 体验流畅度（含三态与反馈）/ 性能体感 / 稳定与安全 / 差异化亮点。B 类三维：操作效率 / 易错防护 / 信息可读。

**前置条件**：模块进入 A 类评分的前提是其 Phase 6.5 视觉走查已闭环（含 D-UI-001 跑腿整改复核）；未闭环不评分，直接列为 P1 差距。

**判据**：综合 = 各维平均，≥4.5 且无 P0/P1 差距 → "顶级，通过"；4.0–4.4 → "一线，可上线，差距清单限期改进"；<4.0 → 上线决策会专项裁决（带上线 / 阻断）。**任一维度 ≤3 分直接进专项裁决，不得用均分掩盖短板**；product-acceptance 归档结果作为评审输入材料。

### 8.6 产出

8.4 的 62 行总表（逐行评分+结论）+ 差距清单（每条差距标注：补齐成本、建议版本），归档 `phase8-pm-review.md`。**严禁**评审走过场：每项必须当场操作，不允许只看 PPT/截图；C 类签核也不允许跳过——它是"无用户面模块"的唯一 PM 关口。

## Phase 9 部署与观测验收（SRE 主责，1 天）

1. `scripts/v2/verify-deploy.ps1` + Kustomize 渲染（staging 与 production overlay 各一次 dry-run）。
2. 监控：metrics 契约逐条核对（check-metrics-contract）、Grafana 面板逐域点检、Alertmanager 告警送达实测（prove-alert-delivery.mjs）。
3. 备份：备份链路实测一次全量+恢复（对照 checklist 第 3 节，无演练证据 = RTO 只是承诺）。
4. 观察窗口与回滚判据对照 checklist 第 8 节登记。
5. 微信发布机制：提审材料（隐私指引、类目、截图）齐备并提审 → 跟审 → 过审后发布（建议先灰度/分时段开放）；回滚预案 = 小程序版本回退 + 后台能力开关双通道。

## Phase 10 Go / No-Go 汇总（全员，0.5 天）

- 聚合机读门禁：`node scripts/v2/run-closure-gates.mjs`（exit 0 = 全过；exit 2 = 外部依赖缺失，生产就绪被阻）作为 Go/No-Go 硬判据。
- Phase 1–9 全部证据归档 `audit-evidence/prelaunch-20261004/`，索引一份 `INDEX.md`；缺陷统一登记单一台账 `defects.md`（各模块证据文件只引缺陷编号，不分散记）。
- **未验证项清单公示**（每项标注：未验证原因、风险、是否带病上线的决策人与补偿措施）。
- P0 = 0、P1 = 0（或有双签豁免）、Phase 6.5 视觉走查闭环、PM 评审无 <4.0 项（或有专项裁决）、checklist 三条一票否决通过、签核表（附录 B）签字 → Go。

---

## 附录 A：模块证据文件模板

```markdown
# <模块ID> <模块名> 验收证据
- 执行人/日期/环境（compose 镜像 tag、DB 版本、分支 commit）
- 门禁结果：（相关测试与门禁命令输出摘要）
- 用例执行表：| 用例号 | 步骤 | 预期 | 实际 | 结果 |
- 缺陷登记：| 编号 | 级别 | 现象 | 复现步骤 | 负责人 | 状态 |
- 未验证项：| 项 | 原因 | 风险 | 决策 |
- PM 评分：功能_/5 体验_/5 性能_/5 稳定_/5 差异_/5 综合_ 结论_
```

## 附录 B：签核表

| 阶段 | 负责人 | 结论 | 日期 |
|---|---|---|---|
| Phase 1 门禁基线 | BE 四人 + MC + AD | | |
| Phase 2 后端逐域 | BE-A/B/C/D | | |
| Phase 3 小程序 | MC | | |
| Phase 4 后台 | AD | | |
| Phase 6 旅程 | QA | | |
| Phase 6.5 UI 走查 | DS | | |
| Phase 7 专项 | SEC + SRE | | |
| Phase 8 顶级评审 | PM | | |
| Phase 9 部署观测 | SRE | | |
| Go/No-Go | 全体 | | |

## 附录 C：建议排期（并行，约 10 个工作日，可压缩至 7）

D1 Phase 0+1（**微信提审材料当日发出**，审核周期与检查并行）→ D2–D5 Phase 2/3/4 并行（BE 分域、MC、AD 各自推进，QA 穿插陪跑）→ D6 Phase 5+6 → D7 Phase 6.5 UI 走查（DS 主责，MC/AD 并行整改）+ Phase 7 启动 → D8 Phase 7 收尾 + DS 整改复核 → D8 下午–D9 Phase 8（62 项评审，PM 可提前介入旁听旅程验收）→ D10 Phase 9+10。任何 P0 出现即冻结当阶段进入修复循环。
