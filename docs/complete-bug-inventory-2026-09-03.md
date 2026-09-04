# 肥哥校园全量缺陷清单（源码证据版）

审查日期：2026-09-03  
范围：`C:\Users\Admin\Desktop\feige-campus` 当前工作树（包含未提交协作变更）  
方法：全量文件清单、Controller/路由/组件静态扫描、构建与类型门禁、关键业务链路源码核对。本文不把 README、交接文档或历史审查中的“已修复”当作事实；只有当前源码、构建输出和脚本结果才算证据。

## 结论

当前版本不可发布。产品功能广度达到校园综合社区 MVP～v1.0，但存在阻断构建的编译错误、必现前端死链、跨校数据访问、支付/签到/交易并发缺陷、PII 过度暴露和大量假 CRUD。若不先完成 P0 止血，继续堆叠功能会放大资金、客诉、数据隔离和运营风险。

机器证据：约 685 个 Java、218 个 Vue、336 个 TS 文件；67 个后端 Controller、约 445 个 HTTP 映射；管理端 59 条路由；编辑器 registry/小程序 renderer 各约 56 个组件；`feige-web` 编译失败 11 处；管理端 ESLint 116 errors/899 warnings；管理端 `vue-tsc` 约 3148 行错误；小程序 `vue-tsc` 8 个错误；API 路由扫描 17 条断链；小程序门禁 6 个错误；当前后端测试目录曾被扫描为空（工作树随后出现测试补充，仍需重新建立可信覆盖率基线）。

## P0：发布、资金或隔离阻断

| 编号 | 证据 | 缺陷与影响 | 修复验收 |
|---|---|---|---|
| P0-01 | `server/feige-web/.../AnalyticsController.java`、`ExchangeController.java`、`admin/AdminBadgeController.java` | Java 编译错误，生产包无法生成 | `mvn -pl feige-web -am -DskipTests compile` 通过 |
| P0-02 | `ActivityController.java` 约 127-142；`ClockInController.java:50-60`；`ExamineQuestionController.java:36-49` | 活动、打卡、认证题库直接接受客户端 `schoolId`，未与 JWT 学校校验，用户可枚举/读取其他学校数据 | 非管理员请求只能使用 JWT schoolId；跨校返回 403；审计测试覆盖所有 GET/POST |
| P0-03 | `CommonApiController.java:108,116,123,138,278`；`OperationController.java:347-390` | 配置、隐私政策、维护状态和运营配置可按任意学校读取/写入；管理员租户边界不清 | 配置查询从认证上下文取 schoolId；跨租户写入需要 SUPER_ADMIN 且有审计 |
| P0-04 | `RagController.java:153+,217+,258+,356+` | dataset 列表泄露全局 Coze 元数据；school config 可探测；cleanup 按全局时间删除，存在跨校破坏 | dataset 按租户过滤；普通用户不得读元数据；清理只作用于授权租户并有软删除/回滚 |
| P0-05 | `AuthController.java:234,271` | 2FA setup/verify 权限边界不足，普通用户可进入管理员 TOTP 命名空间；backup code 无 TTL | 管理员 2FA 使用独立权限与 pending token；backup code 哈希存储、一次性消费、TTL/轮换、审计 |
| P0-06 | `PaymentController.java`、`PaymentServiceImpl.java:127-226,496-570,791+` | `bizType=secondhand` 大小写/未知值可走默认支付分支；金额、商品状态、归属校验可能绕过；先向微信下单后保存 PayRecord，DB 失败会产生孤儿订单；第三方调用失败与 DB 事务无法原子回滚 | 业务类型服务端枚举；金额只从订单计算；支付订单幂等键唯一；外部调用采用 outbox/状态机；回调 CAS；对账差异为 0 |
| P0-06a | `PaymentServiceImpl.handlePaySuccess` 约 948-982 | 微信回调仅按 outTradeNo/CAS 标记 PAID，未校验通知金额、币种、APPID、商户号和 SUCCESS 状态；合法签名但少付金额也可履约 | 回调必须逐项校验金额（分）、币种、商户、APPID、SUCCESS；失败进入补偿且不发货/充值 |
| P0-07 | `ClockInServiceImpl.java:96-180`、签到表唯一键 | 打卡支付未校验学校/活动状态；dayIndex 依赖计数且唯一键缺少 activity_id，不同活动相互冲突；确认接口只按 payOrderNum，不校验 user/activity 归属 | 活动、记录、订单三方归属一致；`(user, activity, day)` 唯一；支付/奖励状态可重试 |
| P0-08 | `SignServiceImpl.java`、`CheckInService.java` | 以带时间的 sign_time 做“今日唯一”，并发双签可能重复发积分；Redis getBit→setBit 非原子且无 DB 持久化，Redis 丢失可重复领奖 | 业务日期唯一键 + DB/Redis 原子幂等；积分账本唯一业务流水；故障恢复测试 |
| P0-09 | `ErrandOrderServiceImpl.java:94,104,306` | 跑腿详情仅按 ID，无学校/公开范围；被封禁或未审核骑手仍可接单；定时取消未过滤逻辑删除；完成后钱包入账与 MQ 补偿非原子 | 详情按租户/可见范围过滤；骑手状态门禁；Outbox/Saga 可恢复；超时自动处理率 >99% |
| P0-10 | `ErrandRiderController.java:57-76`、实体 `ErrandRider` | 直接返回身份证、学生证图片、余额等 PII；普通接口和管理接口均无统一脱敏 | 仅返回最小 RiderVO；证件 URL 临时签名；敏感凭证默认保留 ≤30 天 |
| P0-11 | `RewardListBlock.vue:54`、`ScheduleTableBlock.vue:71`、`RiderRankingBlock.vue:53` | 动态组件调用不存在的 `/v1/reward/list`、`/v1/edu/schedule`；骑手榜调用仅管理员接口，普通用户必 403 | 每个 block 有真实 API contract test；不存在 endpoint=0；普通用户可按公开 VO 查看 |
| P0-12 | `SevenDayEntryBlock.vue:34`、`RatingCardBlock.vue:49`、`ActivitySignupListBlock.vue:55` | 动态入口页面不存在或参数名错误（`objectId`/`id`、`activityId`/`id`），点击必然空白/“活动不存在” | 路由注册与参数 schema 自动校验；关键入口 E2E 覆盖 |
| P0-13 | `apps/mini-program/src/pages/index/index.vue:276`、`content-detail/index.vue:358` | 首页一处使用 `contentId`，详情只读 `id`，核心浏览链路出现空详情 | 全端统一 `id`，旧参数一次性迁移并删除别名 |
| P0-14 | `settings/index.vue:200+`、`SecondhandListBlock.vue`、`feedback`/`seven-day` 入口 | feedback、seven-day、二手详情存在注册/路径不一致死链 | route-sync 扫描为 0，关键页面点击 E2E 通过 |
| P0-15 | `publish/index.vue:364,390`、`OssController` | 发帖媒体上传仍调用不存在的 `/v1/content/upload`；实际上传端点为 `/v1/upload/image|video`，带图/视频发帖必 404 | 按 mediaType 调用真实上传端点；上传返回、失败重试和媒体清理均有 E2E |
| P0-16 | `ContentController.addHotPost`、`ActivityController` 详情/报名、`PartyController.kindList/search` | 热帖写入、活动详情/报名、组局分类/搜索存在客户端 schoolId 信任或无 JWT 学校时放行，形成跨校读取/写入和推荐污染 | 所有公开业务以 JWT school claim 为准；无 claim 拒绝或明确公共租户；跨校仅 SUPER_ADMIN |

## P1：高概率业务错误、越权或严重体验问题

| 编号 | 证据 | 问题 |
|---|---|---|
| P1-01 | API 扫描结果 | 17 条前端 API 断链：payment、RAG、activity cancel、exchange CRUD、clock-in CRUD、admin VIP 等 |
| P1-02 | `chat.ts:9-17`、`ChatController.java:71` | `chaterId`/`chatterId` 拼写不一致；delete/recall 前端接口后端无 mapping |
| P1-03 | `content.ts:103-104`、`ContentEnhancedController.java:100` | 主题详情缺 `/detail` 路径 |
| P1-04 | `operation.ts`、`ActivityCreateDTO`、`signup.vue:326` | 活动创建字段漂移；前端传 start/end/location/maxCount，后端 DTO 不接收且 deadline 必填，创建必失败 |
| P1-05 | `package_schedule/pages/add/index.vue:163-173` | 前端传 `teacher`，后端读取 `teacherName`，教师字段丢失 |
| P1-06 | `admin/course.vue:92` | 后台课程页调用面向当前用户的 courseList；管理员无 JWT schoolId 时为空，导入写入个人课程 |
| P1-07 | `admin/announcements.vue:164-206` | 使用公共已发布列表；state 字段后端不接收；“发布”按钮不调用 publish，公告长期草稿 |
| P1-08 | `admin/clock-in.vue:60-78` | 打卡管理误用 signup API(kind=98)，展示的是活动报名而非打卡记录 |
| P1-09 | `admin/schools.vue:117,132` | 学校页调用公共读取接口，新增/编辑/删除按钮 disabled，管理能力假实现 |
| P1-10 | `admin/roles.vue:239-248` | 保存只提示并关闭，不调用角色 API；角色管理是假 CRUD |
| P1-11 | `WalletCardBlock.vue:37-43` | 把钱包记录页 `total`（记录条数）当作收入金额显示 |
| P1-12 | `apps/mini-program/src/services/api/core.ts:157` | 小程序环境可能没有全局 FormData，`instanceof FormData` 可直接抛 ReferenceError |
| P1-13 | `useNetworkStatus.ts:80`、`useShareCenter.ts:66`、`useThemeTokens.ts:36`、share poster | 直接读取 Storage 绕过 auth store，注销/切换账号后状态不同步 |
| P1-14 | `auth-di.ts:129`、`stores/auth.ts:25` | 使用废弃 `.substr()`，迁移门禁失败 |
| P1-15 | `PageBuilderController`、`PageBuilderServiceImpl` | 页面列表/详情未可靠按学校隔离；pageType 任意整数；save/publish 缺版本 CAS，旧编辑器可覆盖新版本 |
| P1-16 | `usePageEditor.ts:51-57,241,266`、`modules.ts:426` | 新建页 query 的 pageType/pageKey 被忽略；save 声明 void 却读取 `data.id`；pageBgColor 未持久化 |
| P1-16a | `PageBuilderController.java:31,39` | 页面 builder list/detail 无明确管理权限，可能公开返回草稿/未发布 schema 与运营链接；同时未按学校隔离 | 管理列表/详情仅 admin 且按租户过滤；公开端只允许 published key |
| P1-17 | `block-renderers.vue:831-1201` | 19 个业务 block 使用静态 mock，无法证明线上 API、权限、空态和错误态正常；button/search 等 action 为 noop |
| P1-18 | `SecurityConfig.java:96`、internal controllers | `/api/internal/**` denyAll 导致内部接口不可用；其余 internal controller 鉴权方式不统一，存在“假安全”状态 |
| P1-19 | `WeChatController.java:150-159` | 订阅 count 客户端可传负数/超大值篡改配额 |
| P1-20 | `TopicService.java:38-53` | select→insert 并发触发唯一键失败；热门 topic limit 字符串拼接且无 1..100 边界 |
| P1-21 | `ExamineQuestionServiceImpl.submitAnswers` | 未校验题目学校归属；answers 无数量上限；重复题可影响通过率 |
| P1-22 | `PaymentServiceImpl.refundWithOrderNum` | 外部退款成功而 DB 回滚时重试可能重复退款；退款金额/币种精度约束不足 |
| P1-23 | `AdminSecondhandController.java:134-143` | 全量加载二手记录后 Java double sum，存在大数据 OOM、N+1 和金额精度问题 |
| P1-24 | `AnalyticsController.java:64-68,95-97` | 埋点写 Redis list、TTL 7 天、Map.toString 非标准 JSON；没有查询/漏斗/留存闭环 |
| P1-25 | `AdminMonitorController.java:45` | 告警阈值存实例内存，重启丢失，多实例不一致；仅 JVM 指标，不是生产 APM |
| P1-26 | `WalletServiceImpl.withdraw` | Redis 提现额度先扣后校验骑手审核/余额；失败或 DB 回滚不补偿，攻击者可耗尽额度并造成永久偏差 | 仅在提现记录成功后计入；失败补偿幂等；额度与账本可对账 |
| P1-27 | `AIController.aiSearch/aiChatStream` | 输入无长度/空值边界；先扣 token 后调用失败不退款；CallerRunsPolicy 队列满时由 Tomcat 线程执行外部网络调用，形成阻塞 DoS | 统一输入 schema、配额/限流、预扣-结算-退款状态机、拒绝策略和熔断 |
| P1-28 | `AdminSchoolController.java:71,86` | 直接接收 School 实体，Mass Assignment 可写 state/appSecret/createTime 等敏感列；列表返回实体未来字段风险 | 使用白名单 DTO、密钥轮换流程、CAS 和不可篡改审计 |
| P1-29 | `ContentServiceImpl` 热帖查询、`TopicServiceImpl` 热门话题 | `last("ORDER BY ... NOW()")` 可能与分页重复排序并触发全表排序；topic limit 拼接 SQL 无统一边界 | 统一 Page/白名单 limit；Explain 与压测门禁 |
| P1-30 | `ActivitySignupListBlock.vue:65`、`ActivityController.java:126` | 活动卡列表不传 schoolId，后端默认 -1 且接受任意学校，动态页可展示跨校活动 | schoolId 仅取 JWT；block contract 强制租户上下文 |
| P1-31 | `admin/business/seven-day.vue:74-93` | 用邀请码抽奖接口冒充七日情侣批次/参与者；页面自身提示待后端补充，统计不可信 | 增加真实批次/参与者只读 API 或下线菜单，禁止假数据展示 |
| P1-32 | `user-home/index.vue:345`、`PlateController` | “我的板块”调用 `/v1/plate/my-plates`，后端无该路由，用户主页该功能必为空/404 | 增加真实个人板块接口并补 contract/E2E，或移除入口 |
| P1-33 | `PageSizeLimitInterceptor.java:37-53` | 只检查 RowBounds args[2]，MP IPage 实际位于 parameterObject args[1]，全局 pageSize 上限可能失效；大页请求可 OOM/慢查询 | 使用 MP InnerInterceptor 或正确检查 IPage；所有列表统一上限与压测 |
| P1-34 | `apps/mini-program/src/services/api/core.ts:145-170` | GET 缓存 key 只有 URL+schoolId，没有 userId/token；用户态接口（余额、未读、点赞/收藏、个人资料）可能在同校账号间串缓存 | 鉴权 GET 默认不缓存，或 key 纳入稳定 userId；登录/注销清空缓存并补双账号测试 |
| P1-35 | `ActivityController.java:126`、`SignUpServiceImpl.getActivityList`、`ActivitySignupListBlock.vue:65` | 活动列表默认 schoolId/state=-1，组件不传过滤，可能返回跨校、草稿和已取消活动 | 公开列表强制 JWT schoolId + published 状态；管理端使用独立接口 |
| P1-36 | `business-components.ts:58,66`、`link-picker.vue:56`、`app.config.ts` | 编辑器默认用户卡/宫格链接 `/pages/user/index` 未注册（实际为 mine/user-home），默认组件点击 404 | 统一路由注册表生成链接；构建时校验所有默认 actionUrl |

## P2/P3：质量、迁移和长期可维护性

1. 管理端 ESLint、vue-tsc、测试隔离、mock 断言仍未形成可信门禁；存在 `mockResolvedValue(undefined)` 无断言。
2. `request<unknown>` 或无泛型调用共 21 处，跨端字段错误被 unknown/cast 掩盖。
3. `BlockData.props` 仍是 `Record<string, any>`；schema、registry、renderer 重复维护默认值，业务 Props 未全量导出。
4. `ContentVO` 与后端字段命名不一致，前端大量 `as unknown as`。
5. Node 实际 26.4.0，项目基线 Node 22；pnpm 不在 PATH。生产 CI 应固定 Node 22 LTS + pnpm 10。
6. POM 仍含 JAXB 旧依赖；YAML 存在重复 spring 层；Flyway V20 动态 DDL、V4/V9 重复列、V25 全表改排序规则存在迁移风险。
7. 国际化四 locale 中 ja-JP 标记 `needs-native-review`；无障碍仅零散 alt，未见完整语义标签、键盘、读屏、对比度规范。
8. Flyway V20 的动态 DDL/`ADD COLUMN IF NOT EXISTS` 对旧 MySQL 版本不兼容，V25 全表转换可能长时间锁表；迁移缺少版本探测、在线变更和 dry-run。
9. 课程导入缺冲突检测、考试/调课提醒、ICS/系统日历同步、失败重试和敏感凭证生命周期。
10. AI/RAG 缺答案引用、置信度、配额/预算、统一限流/熔断、敏感内容申诉、训练授权和成本审计。
11. 二手/跑腿缺证据中心、自动收货/取消、争议 SLA、面交核销、保险/赔付、风控和 KYC。
12. 动态渲染器普遍 catch 后静默显示“暂无数据”，接口 404/403 与真实空列表不可区分，运营无法发现断链。
13. 小程序鉴权 GET 缓存未区分 userId，账号切换可能看到他人余额、未读数或互动状态。

## 不能算“已实现”的功能

- 小程序上传、审核、发布、二维码：`MiniAppController` 的相关接口只是把版本/审核状态写入配置并返回占位信息，不能视为真实微信发布闭环。
- Analytics：有事件写入，但没有可查询的事件仓、漏斗、留存、GMV 或运营报表闭环。
- AdminMonitor：是单 JVM 指标与内存阈值，不是可持久化、可告警、可追踪的生产监控系统。
- 页面编辑器业务组件：有 50+ schema/renderer，但 19 个业务组件使用 mock，不能视为真实业务编排能力。
- 公告、学校、角色、课程、打卡等部分管理页：页面存在，但实际调用公共接口、错接口或只提示不写入，不能视为完整 CRUD。

## 修复门禁

构建、类型、lint、测试、API route sync、PII 扫描、跨校授权测试、支付回调幂等测试、并发签到/下单测试、编辑器真实 API E2E 必须全部通过；任何一项红灯都不得发布。
