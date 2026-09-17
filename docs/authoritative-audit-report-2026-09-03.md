# 肥哥校园全仓库权威审查报告

第二轮补充文档：

- [全量缺陷清单](./complete-bug-inventory-2026-09-03.md)
- [PM 与行业基线审查](./pm-product-audit-2026-09-03.md)
- [行业领先改造路线图](./industry-leading-product-roadmap-2026-09-03.md)
- [迁移、本地化与百分制评分](./migration-localization-and-score-2026-09-03.md)

审查日期：2026-09-03  
审查范围：`C:\Users\Admin\Desktop\feige-campus` 当前工作树（含已有未提交变更）  
审查目标：以源码、构建结果和自动化检查为准，核对真实功能、缺陷、迁移债务、编辑器覆盖率、前后端契约与版本兼容性。

## 结论先行

当前版本不具备可发布条件。

最严重的事实是：后端 `feige-web` 编译失败 11 处；管理端 ESLint 报 116 errors/899 warnings；管理端 `vue-tsc` 报 3148 行错误；小程序 `vue-tsc` 报 8 个错误；API 扫描发现 17 条前端断链；小程序门禁发现 6 个错误。页面编辑器“组件齐全”只在静态展示层成立，19 个业务组件在管理端预览中使用写死的 mock 数据，不能证明线上链路正常。

因此本报告将问题分为：

- P0：阻断构建、发布或造成核心功能直接不可用；
- P1：高概率造成业务失败、越权、数据泄露或跨端不一致；
- P2：严重质量、性能、维护和迁移债务；
- P3：低风险但应在重构中清理的问题。

“文档声称已修复”不等于“代码已验证修复”。历史审查文档仅作为线索，不作为事实来源。

## 1. 审查方法与证据边界

已完成机器级全量清单和关键链路核对：

- 685 个 Java 源文件、218 个 Vue 文件、336 个 TS/TSX 文件；
- 67 个后端 Controller（含 admin/internal），后端约 445 个可解析 HTTP 映射；
- 管理端 59 条路由（含父级、登录和 catch-all），62 个视图文件；
- 页面编辑器 registry 56 个组件配置，运行时 rendererMap 56 个类型映射；
- 小程序主包及 7 个分包页面、API 模块、Store、动态页面渲染器；
- Flyway、Docker Compose、K8s、Maven/Pnpm 配置和 CI 脚本；
- 运行 `scripts/check-api-route-sync.mjs`、`check-api-types.mjs`、`check-mini-program-bugs.mjs`、`check-frontend-bugs.mjs`、`check-test-anti-patterns.mjs`、`audit-test-quality.mjs`；
- 在工作区临时 Maven 仓库中执行 `mvn -s <workspace-settings> -pl feige-web -am -DskipTests compile`，依赖下载完成后进入真实源码编译。

限制：当前工作树有 402 项变更（其中 101 项未跟踪），这些变更属于既有协作状态，本次未修改、未回滚。Node 为 26.4.0，`pnpm` 不在 PATH；因此前端检查使用仓库已有的本地工具或静态脚本，不能把环境缺失伪装成通过。

## 2. 实际系统功能清单

### 2.1 后端领域

源码实际形成 10 个业务域：

| 领域 | 已发现的真实能力 |
|---|---|
| 用户 | 微信/手机号/短信/管理员登录、刷新、2FA、个人资料、关注/粉丝、认证、VIP、等级、勋章、签到、未成年人模式、账号注销、统计/成就 |
| 内容 | 帖子发布/详情/首页/热门、评论与子评论、点赞/收藏、板块、话题、投票、举报、屏蔽、敏感词、搜索、内容媒体 |
| 社交 | 私聊、WebSocket、活动/报名/签到、抽奖、七日情侣、邀请码、打卡、积分、奖励、提醒、赞赏 |
| 跑腿 | 跑腿发布/列表/详情、接单、完成、取消、申诉、骑手申请/审核/封禁、余额/收益 |
| 交易 | 二手商品发布/浏览/状态/订单/聊天/报价/支付/仲裁/托管，积分兑换 |
| 课程 | 课程表 CRUD、正方教务登录、验证码、课表导入、课程评价 |
| 运营 | 公告、广告、信息卡、运营配置、提醒、页面模板/发布、操作日志、学校管理 |
| 支付 | 订单创建、微信支付回调、退款、转账、虚拟支付、钱包充值/提现/收益排行、支付配置 |
| 评分 | 评分对象、评分、点赞/点踩、分类、海报分享 |
| AI | AI token、搜索、Coze/RAG 对话流、知识库上传/清理/查询、AI 内容审核 |

### 2.2 管理后台

管理端真实路由覆盖：仪表盘；内容列表/审核/板块/举报/评论/敏感词；用户/角色/认证审核/勋章；跑腿、二手、组局、抽奖、评分、悬赏、任务单、支付、报名活动、骑手、打卡、七日情侣、AI、课程、积分、钱包、活动、邀请码抽奖、广告、题库、拉黑、VIP、信息卡；页面编辑器；小程序设置/装修/支付配置；系统配置、运营配置、学校、公告、日志；数据分析/监控；分享配置。

### 2.3 小程序

主包：首页、帖子详情、发帖、板块选择、消息、登录、我的、动态页、投票、用户主页、编辑资料、我的帖子、粉丝/关注、设置、聊天/聊天列表、搜索、通知。

分包：跑腿；二手交易及支付/聊天；组局；AI；课程表/教务导入/课程评价；抽奖、悬赏、赞赏、举报、反馈、打卡、积分兑换、活动报名、广告、规则、福利、充值、学校切换等。

## 3. P0 阻断问题

### P0-01 后端无法编译

执行结果：`feige-common`、`feige-service` 编译成功，`feige-web` 失败，11 个错误：

- `server/feige-web/src/main/java/com/feige/web/controller/AnalyticsController.java:55`：`Map<?, ?>` 无法安全转换为 `Map<String,Object>`；
- `ExchangeController.java:82-101`：调用 `ExchangeItem.setItemName/setItemDesc/setItemImg/setPointsCost`，实体不存在这些 setter；
- `AdminBadgeController.java:56,74`：调用 `Badge.setIcon`，实体不存在该 setter。

这不是测试环境噪声，而是 Java 编译器拒绝生成 `feige-web`。任何发布、Docker 打包和 CI 都应视为失败。

### P0-02 首页帖子跳转参数不一致，核心浏览链路可为空

`apps/mini-program/src/pages/index/index.vue:276` 使用 `contentId=` 跳转；`pages/content-detail/index.vue:358` 只读取 `options.id`。同一功能中 `PostCard.vue:334` 又使用 `id=`。结果是首页部分入口打开详情页时拿不到内容 ID，出现空详情或加载失败。

### P0-03 多个动态组件跳转到不存在页面

- `settings/index.vue:200-203` 跳转 `/package_misc/pages/feedback/index`，但 `app.config.ts` 未注册 feedback 页面；
- `SevenDayEntryBlock.vue:33-35` 跳转 `/package_misc/pages/seven-day/index`，源码中没有该目录，配置也未注册；
- `SecondhandListBlock.vue:51-54` 跳转 `/package_trade/pages/secondhand/detail/index`，实际注册的是 `pages/secondhand/detail`，文件是 `detail.vue`。

动态编辑器发布这些 block 后，线上点击直接死链。

### P0-04 前端质量门禁整体红灯

- 管理端 ESLint：1015 problems，其中 116 errors、899 warnings；编辑器存在 `block-renderers.vue` 使用前定义、`usePageEditor.ts` 使用前定义、Vue script setup 顺序等硬错误；
- 管理端 `vue-tsc --noEmit`：3148 行错误；首批包括 `request` 类型不接受测试传入的 `maxRetries`、Vue Test Utils/Vue 3.5 类型不兼容、`verification-review.vue:46` 向 `el-tag` 传空字符串类型；
- 小程序 `vue-tsc --noEmit`：8 个错误，集中在测试 mock 类型；
- 小程序 Vitest：esbuild 报 `Access is denied`，无法解析 `vitest.config.ts`，当前命令不可用。

## 4. P1 高风险问题

### 4.1 API 与前后端契约

1. `scripts/check-api-route-sync.mjs` 报告 17 条断链。人工核对确认的包括：
   - payment `paymentByMiniApp`、`paymentForSecondHand` 无对应后端映射；
   - RAG chat 前端路径与后端实现不一致；
   - exchange items CRUD 前端存在而后端无对应映射；
   - clock-in CRUD 前端调用 `/v1/clock-in/*`，后端实际是 `/v1/clock-in/activity/*`/`pay`/`all-records`；
   - admin VIP 前端调用的 CRUD 路径与后端不匹配。
2. `apps/mini-program/src/services/api/chat.ts:9-10` 和 `pages/chat/index.vue:333-335` 发送 `chaterId`，后端 `ChatController.java:71` 要求 `chatterId`，标记已读必然 400。
3. `chat.ts:13-17` 暴露 DELETE `/v1/chat/delete` 和 POST `/v1/chat/recall`，后端没有对应 mapping，按钮必然 404。
4. `content.ts:103-104` 请求 `/v1/content/topics/{topicId}`，后端 `ContentEnhancedController.java:100` 是 `/v1/content/topics/detail/{topicId}`，主题详情必 404。
5. 反馈页 `package_misc/pages/feedback/index.vue:124-145` 调用 `/v1/feedback/list`、`/v1/feedback/submit`，全仓没有 FeedbackController 或该路径。
6. `operation.ts:6-17,35` 的活动创建字段是 `activityName/activityDesc/maxNum/startTime/endTime/location`；后端 `ActivityCreateDTO` 要求 `title/content/image/kind/alumniOnly/link/deposit/quota/deadline`，活动创建字段契约完全漂移。
7. `package_schedule/pages/add/index.vue:163-173` 传 `teacher`，后端读取 `teacherName`，新增课程教师始终为空。
8. 小程序 API 扫描发现 21 个 `request<unknown>` 或无泛型调用，涉及 AI、内容、运营、评分、奖励、二手聊天、任务单、用户认证/VIP、钱包等，跨端字段错误会被 `unknown` 掩盖。

### 4.2 编辑器与线上同步

1. `apps/admin/src/views/page-builder/block-renderers.vue:831-1201` 中 19 个业务 block（跑腿、抽奖、打卡、评分、奖励、兑换、钱包、签到、七日情侣、VIP、邀请码、课表、板块、聊天、AI、骑手、二手、组局、活动报名）全部使用固定示例数据；未调用真实 API。编辑器预览和线上小程序渲染不是同一个数据链路。
2. `block-renderers.vue:36-40` button 是 noop；search-bar 仅 `console.warn`；actionType/actionUrl、icon-list、tag-cloud、contact-card 等没有真实路由/业务处理。预览 `isInteractive=false`，无法验证交互。
3. `decoration.vue:159-173` 传 `?from=mini&pageType=mini&pageKey=...`，`usePageEditor.ts:51-57` 只读取 `route.params.id`，新建页的 pageType/pageKey 被丢弃，保存成默认 `pageType=0`。
4. `pageBuilderApi.save` 在 `apps/admin/src/api/modules.ts:426` 声明返回 `void`，`usePageEditor.ts:241,266` 却读取 `data.id`，新建页 ID 契约错误。
5. `pageInfo.pageBgColor` 仅存在编辑器本地状态，未写入 schema/pageInfo，刷新页面背景丢失。
6. `PageBuilderController` 的 GET list/detail 未按学校隔离，`listAll` 忽略 schoolId；模板和 schema 存在跨校泄露风险。save 的 `pageType` 是任意 Integer，无枚举校验。
7. `PageBuilderServiceImpl.savePage/publish` 使用 `updateById` 且忽略返回值/版本冲突，旧编辑器可以静默覆盖新编辑器内容。
8. 编辑器 registry 与共享 schema 重复维护默认值；业务 Props 虽定义在 `types.ts:535-687`，却未从 `packages/page-renderer-schema/src/index.ts` 全量导出。`BlockData.props` 在 `types.ts:689-695` 仍为 `Record<string, any>`，单一类型源失效。

### 4.3 管理后台真实功能缺失或错接

1. `views/business/clock-in.vue:60-78` 使用 `operationApi.signupList/signupDelete(kind=98)`，不是 `clockInApi`；打卡管理页实际上在操作报名活动数据。
2. `views/business/course.vue:92` 使用面向当前用户的 `operationApi.courseList`；后端从 JWT 取学校/用户，管理端按学校管理和导入课程的 API 未接入。
3. `views/settings/announcements.vue:166-172` 调用公开公告列表，只能看到已发布内容；管理端应使用 admin list。页面把实体状态反转显示，且 create/update DTO 不接收 state，“发布”按钮实际创建草稿，没有调用 publish。
4. `views/settings/schools.vue:117,132` 调用公开 `contentApi.getSchools`，新增/编辑/删除按钮 disabled；后端已有受保护学校 CRUD，页面是展示而非管理。
5. `views/users/roles.vue:239-248` 的保存始终只提示并关闭，不调用角色 API；角色定义硬编码。统计通过逐页请求用户计算，失败被当成空页，结果可能不准确。
6. 多个 admin Controller 有审核、仲裁、撤销、删除、详情等能力，但没有对应完整页面或按钮，形成“后端有能力、前端不可用”的迁移残留。

### 4.4 安全、权限与数据隔离

1. `SecurityConfig.java:95-97` 将 `/api/internal/**` 设为 `denyAll()`；Payment/Errand/Content/Auth internal controllers 永远无法访问，即使 Controller 自身校验 `X-Internal-Token`。应删除残留 internal HTTP 层或改为明确的内部网关/服务调用，不保留半兼容状态。
2. `ErrandRiderController.java:57-76` 直接返回 `ErrandRider` 实体，包含 `realName/idCard/studentId/qualificationImg/balance`，没有 RiderVO 脱敏；普通用户和管理员列表均存在 PII 过度暴露。
3. `RagController.java:258-279` 接收请求体 schoolId，不与 JWT schoolId 比较，Coze payload 也未写入学校过滤；任意登录用户可请求任意学校，RAG 数据隔离失效。
4. `RagController.java:212-247` 的 `/v1/rag/datasets` 无 admin 校验，普通用户可读取 Coze dataset ID/name/page 元数据。
5. `/v1/rag/chat/stream` 无限流；每次请求启动异步执行并占用最多 60 秒外部 HTTP，容易耗尽线程和第三方额度。
6. `AuthController.java:232-261,306-320` 的 2FA setup/verify 只检查 userId，没有强制 ADMIN 角色；普通用户可污染管理员 TOTP 命名空间。TOTP secret/backup code 在 Redis 中无 TTL，账号禁用/删除未见清理。
7. `WeChatController.java:150-159` 的订阅 count 由客户端传入且无范围限制，服务直接 Redis increment；负数或超大值可伪造配额。`getSubscriptionQuota` 对脏值直接 `Integer.parseInt`，可 500。
8. `TopicService.java:38-53` 是 select 后 insert，与 V23 的唯一索引并发冲突；同名话题并发发布会把整次发帖打失败。`getHotTopics` 使用 `.last("LIMIT " + limit)`，Controller 不限制 1..100，超大 limit 可拖垮数据库。
9. `RagController`、Search、Lottery 等高成本接口缺少一致的 `@RateLimit` 覆盖，限流依赖不完整。

## 5. P2 质量、性能与迁移债务

1. 管理端 `api/core.ts` 声明支持 `responseType:'blob'`，实际始终 `res.json()`；导出/下载 API 会失败。共享 `@feige/api-core` 的 header/timeout/responseType 契约与 admin adapter 漂移。
2. `OperationController.getActivityList` 的 ownerId 缺省时强制当前用户，若产品要求全校活动列表，则是迁移后的功能回归。
3. `apps/mini-program/src/composables/useNetworkStatus.ts:80`、`useShareCenter.ts:66`、`useThemeTokens.ts:36`、share-poster 页面直接从 Storage 读取 token/feige-auth，绕过 auth store；存在状态不同步和注销残留。
4. `auth-di.ts:129`、`stores/auth.ts:25` 使用废弃 `.substr()`；Node 22/26 尚可运行，但不应继续保留迁移兼容写法。
5. 页面动态 `ErrandListBlock.vue:57-66` 未传后端必填 schoolId，拖入编辑器后请求 400；普通跑腿页正确传入，说明两条渲染链路已分叉。
6. AI 页面 `package_ai/pages/ai-chat/index.vue:40-56` 调用 search 而不是 chat stream，并读取 `answer/content/message`；后端 search 返回 `contents/total/searchWay`，页面最终显示兜底“收到，请稍等”。
7. 共享类型 `ContentVO` 使用 `id/text/type/state/createdAt`，后端实体使用 `contentId/contentText/contentType/contentState/createTime`；页面大量 `as unknown as`，类型无法阻止字段迁移错误。
8. `application.yml` 存在重复顶层 `spring` 文档键（约 304-331），profile 激活与 Flyway 配置可能互相覆盖，应合并并做 YAML 重复键检查。
9. POM 仍保留 `javax.xml.bind:jaxb-api`，主代码同时存在 Jakarta EE 与 javax crypto/XML/SQL 包。`javax.crypto`/`javax.sql` 本身属于 JDK，不是 Jakarta 迁移问题；但 JAXB 依赖应确认是否确有必要，避免旧系统依赖继续扩散。
10. 管理端测试大量 `vi.mock` 工厂引用顶层变量而未使用 `vi.hoisted`；许多测试未 `clearAllMocks`，测试结果存在顺序依赖。
11. `page-renderer-schema` 默认值和 admin registry 重复维护，业务组件 props 有数组/null 等值但类型收窄为简单 primitive，schema 运行时校验不足。
12. Maven 编译期间出现 unchecked/deprecation 警告；当前 CI 尚未建立“警告预算”和 API schema 生成/校验门禁。

## 6. 版本与兼容性判断

当前声明：Java 21、Spring Boot 3.5.16、MyBatis-Plus 3.5.12、Flyway 12.11、ShardingSphere 5.5.0；Node >=22、pnpm >=10；Vue 3.5.40、Taro 4.2.1、TypeScript 5.8.2、Vite 6、Element Plus 2.9.1、Pinia 4。

结论：

- Java 21 与 Maven enforcer `[21,22)` 一致，不建议为了“升级”而跳 Java 22/25；先修复编译和依赖收敛。
- Node 运行时是 26.4.0，超出项目声明的 Node 22 基线。Taro 4.2.1、Vue 编译插件和测试工具应固定在 Node 22 LTS CI 矩阵；Node 26 只能作为兼容性实验，不应作为生产构建基线。
- `pnpm` 缺失，必须在 CI/开发容器中固定 pnpm 10.x，并启用 corepack 或显式安装，不能依赖开发机 PATH。
- 不建议保留旧系统兼容分支。应选择一次性契约切换：统一 `/v1` 路由、统一 DTO/VO、统一 snake_case 数据库列、删除失效 internal controllers、删除直接 Storage 读取和旧字段别名；迁移通过 Flyway 一次性完成并配套数据回填。
- 不建议现在升级 Spring Boot、Taro 或数据库大版本。当前主要风险来自契约漂移、假实现和构建不一致，而不是版本过低。

## 7. 编辑器覆盖结论

| 检查项 | 结论 |
|---|---|
| 组件配置 | 56 个 registry 配置存在 |
| 小程序 renderer | 56 个类型映射存在 |
| 管理端预览 | 56 个分支存在，但 19 个业务 block 是静态 mock |
| 真实 API 绑定 | 非统一；业务数据源大多没有绑定配置 |
| 参数校验 | `Record<string, any>` 和大量 unknown cast，运行时校验不足 |
| 发布同步 | 保存、发布、小程序应用为串行多步，无事务/回滚；第二步失败会出现后台已发布、小程序未同步 |
| 线上可用性 | 至少存在 feedback、seven-day、secondhand detail 死链，以及 errand schoolId 缺失 |

所以不能说“编辑器功能正常”。准确说法是：编辑器有一个较完整的视觉组件目录，但尚未成为可验证的业务编排系统。

## 8. 重构路线（不保留兼容性代码）

### 阶段 0：止血与基线（必须先完成）

1. 修复 11 个 Java 编译错误，锁定 `mvn -pl feige-web -am -DskipTests compile` 为门禁。
2. 固定 Node 22 LTS + pnpm 10，修复管理端/小程序 type-check、ESLint 和 Vitest 启动问题。
3. 统一首页详情 `id` 参数，补齐/删除 feedback、seven-day、secondhand detail 死链。
4. 暂停发布入口，直到 API 断链扫描为 0。

### 阶段 1：契约重建

1. 从 Controller/DTO 生成 OpenAPI，前端 API 类型由 schema 生成，不再手写 `unknown`。
2. 统一活动、课程、聊天、主题、支付、打卡、兑换、VIP 路径和字段；删除旧别名。
3. 建立 shared-types 的唯一导出入口，禁止 `Record<string, any>` 和 `as unknown as` 穿透业务边界。

### 阶段 2：安全与一致性

1. 删除不可达 internal controllers，或迁移为单体内 Service 调用；不得保留 `denyAll` 的假接口。
2. 所有 PII 返回改为最小化 VO；JWT schoolId 是唯一学校上下文，所有请求体 schoolId 丢弃或服务端覆盖。
3. 为支付、RAG、抽奖、搜索、订阅、话题、活动建立统一限流、幂等键、CAS/唯一约束和失败可重试状态。
4. 统一 Redis key namespace、TTL、注销清理和脏值降级策略。

### 阶段 3：编辑器重建

1. 把 block 分为纯展示、数据查询、动作三类；每类定义 schema、数据源、权限、空态和错误态。
2. 管理端预览复用小程序 renderer 或共享渲染核心，禁止静态业务 mock 作为验收依据。
3. 发布采用版本化快照：draft → validating → published → synced；小程序/H5 同步失败可重试，不允许半成功无状态。
4. pageKey/pageType/schoolId/schemaVersion 做服务端枚举和唯一约束；保存使用乐观锁冲突提示。

### 阶段 4：数据与基础设施

1. 通过 Flyway 一次性统一 snake_case 列名、索引、唯一约束和历史数据；删除运行时兼容字段。
2. 合并重复 YAML profile，锁定 Docker/K8s 镜像 digest，补齐 secrets、备份恢复和迁移 dry-run。
3. 建立 CI 矩阵：Java 21、Node 22、pnpm 10、MySQL 8.4、Redis 7.4；构建、单测、集成测、API 契约、前端 E2E 全部为阻断门禁。

## 9. 验收标准

- `mvn -pl feige-web -am -DskipTests compile` 成功；
- admin `lint`、`type-check`、Vitest、Playwright 全部成功；
- mini `lint`、`type-check`、Vitest、Taro build 全部成功；
- API route sync 断链为 0，API 类型检查违规为 0；
- 所有管理端业务页面至少有一个真实后端读写验收用例；
- 编辑器每个业务 block 均能在测试环境拉取真实数据、执行真实动作，并验证权限/空态/失败重试；
- PII、学校隔离、支付回调、RAG 数据集、2FA、订阅配额通过安全测试；
- Flyway 从空库和现有迁移库各执行一次，数据校验无差异；
- CI 使用 Node 22/pnpm 10，不以 Node 26 本地结果替代生产构建。
-
## 附录：追加高危证据

### P0-05 支付业务类型大小写绕过

`PaymentController.java:61-82` 只在判断时对 `bizType` 做小写转换，却把原值传给 `PaymentServiceImpl`；服务端只匹配精确 `SECONDHAND`（`PaymentServiceImpl.java:127,204`）。传入小写 `secondhand` 会走默认支付分支，使用客户端金额并绕过二手商品状态/归属校验。必须统一为服务端枚举，未知类型直接拒绝，金额从订单计算。

### P1-06 打卡接口跨校访问

`ClockInController.java:47-58` 接受客户端 `schoolId`，详情和支付不校验活动学校；任意登录用户可读取或支付其他学校活动。创建接口还直接绑定实体，需改 DTO 白名单。

### P1-07 内部接口鉴权不一致

`SecurityConfig.java:95-97` 当前对 `/api/internal/**` 全部 deny；若未来放行，`AuthInternalController`、`ErrandInternalController`、`ContentInternalController` 又没有与 PaymentInternalController 一致的 token/signature 校验，且可能返回 PII。应删除残留 HTTP 层或统一内部鉴权中间件。

### P1-08 后端没有测试文件

扫描 `server` 三模块的 `src/test` 得到 0 个文件。POM 虽引入测试依赖，但支付、并发、Flyway 和安全逻辑没有后端回归保护。
