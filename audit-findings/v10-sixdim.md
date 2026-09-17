# V10 — "六维专项修复波"独立复审报告

- 审查对象：`git diff 463e832..c00cfbb -- server/ apps/mini-program/config` 中对应 dim-performance / dim-observability / dim-security-depth / dim-api-contract / dim-test-quality / dim-i18n 六份报告声称修复项的提交内容。六维修复本体基本落在 commit `9a4a04d`（该 commit 同时提交六份 dim 报告，commit message 与内容不符，备案）。
- 审查方式：只读静态复审。全部结论以 `git show c00cfbb:<file>` / `git diff 463e832..c00cfbb` 为准，未审工作树（存在并行在途改动）。
- 对照基线：audit-findings/dim-*.md 六份报告的"声称修复项"。
- 日期：2026-09-16

---

## 发现项

### V10-1 [P1] 首页 hot/recommend 缓存键缺 plateId/contentType 维度，公共端点可投毒默认首页

- 位置：`server/feige-web/src/main/java/com/feige/web/controller/ContentController.java`（c00cfbb 版 `getHomeContents`，约 :104-172）。
- 证据：`/v1/content/home` 为 `@PublicApi`，接受 `plateId`（默认空）与 `contentType`（默认 -1）参数，Service 层（`ContentServiceImpl.getHomeContents`）对两者做 `eq` 过滤；而缓存键 `homeCacheKey(requestType, schoolId, pageSize)` 只含 `(requestType, schoolId, pageSize)` 三个维度。任意匿名请求 `GET /v1/content/home?requestType=hot&contentType=2&pageSize=10`（或带 plateId）命中缓存条件（page=1、userId==null、requestType∈{hot,recommend}），其"仅匿名帖/仅某版块"结果会以默认首页的键 `content:home:hot:{schoolId}:10` 缓存 60s，期间全校匿名用户的默认首页被替换为过滤子集。
- 定性：对 hot 而言键缺维是既有缺陷（463e832 已如此）；本波将缓存扩展到 **recommend（小程序首页默认 tab）**，扩大了暴露面却未修维度。匿名场景 seed=42 固定（`ContentServiceImpl` P0-7 段：`int seed = ... : 42;`），缓存本身语义正确，问题仅在键维度。
- 建议：把 `plateId`/`contentType`（及任何新增过滤参数）并入 `homeCacheKey`，或在存在非默认过滤参数时跳过缓存写入/命中。

### V10-2 [P2] ValidationMessages 完成了 bundle 化，但运行时插值 locale 不随请求 Accept-Language，四语言变体实际不生效

- 位置：`server/feige-common/src/main/resources/ValidationMessages*.properties`（12 key × 4 语言，key 全对齐，`ValidationMessagesI18nCoverageTest` 守护）；注解引用在 `PaymentController:293` / `AdmireController:120` / `WalletController:135-136`（`{payment.appid.not_blank}` 等 12 处）。
- 证据：主代码中不存在任何自定义 `MessageInterpolator` / `LocaleContextHolder` 接线（`git grep "MessageInterpolator\|LocaleContextHolder"` 仅命中 `MessageUtils`——那是 Spring MessageSource 通道，与 Hibernate Validator 插值无关）。Spring Boot 默认 `LocalValidatorFactoryBean` 不会把请求 locale 传给 `ResourceBundleMessageInterpolator`，插值 locale 取 JVM 默认。`PaymentFlowValidationMessageTest` 用显式 `LocaleFixedInterpolator` 证明了 bundle 内容正确，但恰好绕开了生产缺的那一环。properties 文件头也自认"Hibernate 默认插值器按 JVM 默认 Locale 选择变体"。
- 影响：日文/英文用户提交支付/打赏/提现表单时，校验文案仍是 JVM locale 对应语言（通常中文），dim-i18n D-8 的目标"错误提示随语言"未闭环。key 外置化与防占位泄漏是真实改进，非回归。
- 建议：注册基于 `LocaleContextHolder.getLocale()` 的 MessageInterpolator Bean（或 `spring.validation.locale` + 拦截器），一个 Bean 即可闭环。

### V10-3 [P2] PartyCreateDTO.address 注解限长(255)与 bbs_party.address 列宽 VARCHAR(200) 不一致

- 证据：c00cfbb `server/feige-web/src/main/java/com/feige/web/dto/PartyCreateDTO.java` 新增 `@Size(max = 255, message = "地址不能超过255字")`；`V1__baseline.sql` `bbs_party` 段：`` `address` VARCHAR(200) ``。
- 影响：201~255 字符的地址通过 Bean Validation，落库时 MySQL 8（默认 strict）报 1406 → GlobalExceptionHandler 兜底 500，客户端收到服务端错误而非 400 参数错误。本波其余 DTO 限长与列宽核对全部一致（errand orderContact 50/50、orderPayNumber 64/64、task applicantMajor 100/100、course location 200/200、activity title 100≤200、contentUrl 512/512、rewardAllocation 200/200 等均 ≤ 列宽），唯此一处反向超出。
- 建议：`@Size(max = 200)`，或 DDL 加宽到 255。

### V10-4 [P2] 5 个资金端点限流已生效，但档位统一取宽于 dim-security-depth 建议档

- 证据（注解全部存在且真实生效，`RateLimit` 常量解析正确，切面 `RateLimitAspect` 拦截 + 指标接线 `:107`）：
  - `RewardController` create/claim/finish → `user/MODERATE(10/60)`（建议档分别为 STRICT 3/300、10/60、10/60）；
  - `ExchangeController.redeem` → `user/MODERATE(10/60)`（建议 5/60）；
  - `UserController./vip/activate` → `user/MODERATE(10/60)`（建议 3/300）。
  - `FundEndpointRateLimitCoverageTest` 反射锁定"注解存在 + 档位=MODERATE"，档位被写进断言，后续若有意收紧需同步改测试（合理）。
- 定性：10/60 相比"无限流"是实打实的纵深补齐（recharge→redeem 10/60 即每用户每分钟最多 10 次积分支出，可接受）；但 `reward-create`（托管冻结）与 `vip/activate`（真实订单号校验碰撞面）按报告口径应 3/300。作为偏差备案，非缺陷。

### V10-5 [P2] A2 修复完整，但同函数入口仍 INFO 打印一次性 js_code（A6 同类残留）

- 证据：`UserServiceImpl`（c00cfbb）`wxCode2Session` 首行 `log.info("wxCode2Session: code={}, appId={}", code, schoolAppId)` —— `code` 为微信登录授权码（一次性，但属登录凭据面）；同函数异常分支已按 A2 修复为 `keys={}, hasSessionKey={}, hasUnionid={}` / `errcode={}, errmsg={}`，`grep privateKeyContent|session_key` 全仓 main 无明文残留（仅 :701 一处"清除session_key缓存失败"为纯文案）。A1 修复改为 `fields/contentLen/前4位掩码`——该列两种语义（VIP 价格 JSON `{"1"`、PEM `----`）下前 4 位均非敏感，可接受。
- 建议：`log.info("wxCode2Session: codeLen={}, appId={}", code.length(), schoolAppId)`。

### V10-6 [P2] V38 落地正确，但同波原地改写 V3~V31 历史迁移，存量环境必须先 flyway:repair（高危运维前置，已文档化）

- 证据：diff 中 V3/V4/V5/V7/V8/V9/V10/V11/V13/V14/V16/V19/V20/V24/V29/V31 均被本波修改（V19 删除引用不存在列/表的三条无效索引、V24 等改动态幂等）；`V38__performance_indexes.sql` 头部与 `docs/operations/DATABASE-MIGRATIONS.md`（本波同步更新）明确"已有环境执行本次改动需先 flyway:repair 重算 checksum"。
- 定性：修 P0-2（索引迁移链断裂）的正确做法，文档与 rollback 齐备；但这是"任何已迁移环境拉取即 Flyway checksum 失败启动拒绝"的破坏性变更，发布窗口必须严格执行 repair 步骤——列为运维门禁提醒而非代码缺陷。

### V10-7 [P2] 跑腿脱敏三方视角逻辑正确，但漏掉 applicantQualification（骑手资质图 URL）

- 证据：`ErrandController.maskSensitiveFields`（c00cfbb，static 方法）：非发布者且非接单骑手时 `orderContact→maskContact`、`orderPayNumber→null`、`pickupPhotoUrl/deliverPhotoUrl→null`；`/v1/errand`（list）与 `/v1/errand/{id}`（detail）双入口都调用，list 逐条 `forEach(maskSensitiveFields)`。`maskContact`：>8 位保留前3后4（`138****1234`），≤8 位仅留首尾各 1 字符——11 位手机号、微信号（如 `abc_123` → `a****3`）、固话（`010****8888`，保留区号+尾4）效果均符合"可用而不可冒用"目标。dim-security F-1 的 P1 主项（orderContact+orderPayNumber）已闭环。
- 残留：原始 `ErrandOrder` 实体仍整体返回，`applicantQualification`（骑手资质凭证图 URL，VARCHAR(512)，F 表 #2 在 task-order 域点名的同类字段）未纳入脱敏/白名单，陌生人可取图。建议同函数补 `order.setApplicantQualification(null)`。

### V10-8 [P3] 低危残留备忘（合并列）

1. `maskContact` 对长度 1 的串返回 `a****a`，唯一字符泄露（`ErrandController` maskContact 分支 len≤8 通用式）。
2. 首页缓存空结果不写缓存（`result.getList() != null && !isEmpty()`），无帖新校的匿名首页每请求都跑全表表达式排序（A-P1-1 的空值穿透小尾巴）。
3. `RewardCreateDTO.contentId`/`CommentPublishDTO.contentId` 等 ID 字段 `@Size(max=64)` vs 相关列 VARCHAR(32)——软不一致：超长 ID 过不了服务端存在性校验，实际只会 404 不会落库，仅口径不齐。
4. `SecondhandPublishDTO.price` 保留 `Double`（仅加 `@Digits`），与 dim 建议"改 BigDecimal"及项目金额约定不一致；DTO 注释声明服务端落库前有 BigDecimal 转换与 scale 校验兜底（`SecondhandServiceImpl` 价格链路确有），属已声明的偏差。
5. `PaymentCallbackStalled` 告警在应用发出首个 `result="success"` 样本之前，`feige_payment_callback_total` 序列不存在 → `sum(rate(...))==0` 为空向量，规则静默不触发（安全方向，与文件头对 backlog gauge 的说明同类，建议补注释）。

---

## 正确项核验（一行带过）

【性能】
- V38 12 条索引逐条对照 B 表：表名/列序/守卫全对（B-1 `bbs_comment(replyCommentId,commentState,createTime)`、B-2 4 列版+去重 V10 三列旧索引与 V19 遗留同名索引、B-3 `chaterId` 单 t 拼写与 V1 DDL 一致、B-4、B-5 双索引、B-6 `order_pay_number`、B-7、B-8 三条、B-9 `payState/orderType/createTime` 驼峰列名对齐 `bbs_pay_record` DDL、B-10 `userId+create_time` 混合命名对齐 V32 DDL、B-11、B-12）；`bbs_remind`/`bbs_score_record` 基线快照与 `Remind.java`/`ScoreRecord.java` 的 @TableField 逐列一致，两表均在租户 IGNORE_TABLES 内无需 school 列；U38 回滚 15 索引全幂等删除并恢复 `idx_comment_content_main`，基线表保留并说明理由。
- 对账任务（`PaymentServiceImpl.reconcileErrandFulfillment` + `buildReconcileBatchWrapper`）：7 天窗下界用 `ge`（>=，含界；游标防重+CAS 幂等使重复无害）、5 分钟宽限 `lt`、游标列为主键 `id`（`gt` + `orderByAsc(id)`，不依赖 V38 索引首列；`idx_pay_state_type_time` 覆盖过滤三列，批内有界排序可接受）、终止条件唯一为空批，且注释准确记录了"maxLimit 把 500 截成 100、不得以 batch.size()<500 判满批"的坑。
- `PaginationInnerInterceptor.setMaxLimit(100)`：仓库在 463e832 之前已有 `PageSizeLimitInterceptor` + `CommonConstants.MAX_PAGE_SIZE=100` 前置夹紧，新 maxLimit 是纯增第二道防线，无调用方兼容回归；唯一内部 >100 请求（`SecondHandChatServiceImpl:135` 的 200）在波前就已被夹到 100，非本波引入。
- 搜索 total：ES 整页命中不再回退 MySQL LIKE count（Content/Search 两处同改为 `+(本页条数)+1` 的 hasMore 估计语义）；LIKE 降级 total 缓存 60s 且键含 schoolId+viewer 可见范围口径+关键词摘要，命中后 `searchCount=false`。

【可观测】
- B1 traceId 同源：`resolveTraceId()` 读 `MDC.get("traceId")`，与 `MdcRequestFilter` 的 `MDC_TRACE_ID="traceId"` 同 key；X-Trace-Id 响应头由过滤器入口统一设置，`handleBusinessException` 回写的同一 ID；兜底自造 8 位并回写 MDC 保证可检索。`handleException` 无 ResponseEntity 不再覆盖头（该处本就无头）。
- B2 `MdcTaskDecorator`：提交时 `getCopyOfContextMap()` 捕获 → 执行前 set/clear → finally 恢复 previous/clear，防线程复用串号；接入点四处全部核实（taskExecutor/ioExecutor `setTaskDecorator`、`AIController` SSE `wrap()`、`AIChatSessionServiceImpl.persistExecutor` `wrap()`）。
- logback prod：`maxHistory 180`/`totalSizeCap 30GB`（等比放大防提前触顶）、`queueSize 4096`、`neverBlock=false`、`discardingThreshold=0`，XML 结构合法；ASYNC_ERROR(90d) 独立保留，root=WARN+com.feige=INFO 未变。
- business-alerts.yml 四条规则：PromQL 语法有效；`job="feige-campus"` 与 prometheus.yml 一致、`application` 标签双路径都在（static_configs label + `management.metrics.tags.application`）；`uri="/v1/payment/paySuccess"` 与 `@PostMapping("/paySuccess")` 匹配；`feige_payment_callback_total` 已在 `PaymentServiceImpl:1588`(金额不符→failure)/`:1626`(履约完成→success) 打点；`feige_ratelimit_rejected_total` 已在 `RateLimitAspect:107` 接线；backlog gauge 未实现已被文件头声明为"上线前静默不误报"。5xx 率规则的 `status=~"5.."`/`clamp_min`/`humanizePercentage` 均正确。

【安全】
- 登出端点（E1）：未标 @PublicApi（匿名必 401）+ RL user 10/60 + `blacklistToken(token, 剩余秒数>0 才写)` + 删除 `CommonConstants.REFRESH_TOKEN_KEY + userId`（与 `UserServiceImpl:163/313` 登录写入同键）；黑名单消费端 `JwtAuthenticationFilter:59` 与 `JwtHandshakeInterceptor:56` 均走 `isTokenValid` → 全链闭合，`blacklistToken` 死代码激活。
- 管理端审计（E2 优先项）：`AdminSecondhandController.forceRelease/forceRefund` 透传 `SecurityUtils.getCurrentUserId()` 并各补 RL 10/60；`PayConfigController` 微信配置变更日志补 operator（不落密钥）。

【契约】
- `HTTP_STATUS_MAP` 三处修正到位：10001→404、40002→409、40005→400；前端（mini/admin/packages）无任何 HTTP 402 特判、无 40005 业务码引用，admin page-builder 的 409 判断针对业务 code 非 HTTP 状态 → 三处均无前端破坏。
- CompatPage 移除：活动域 5 端点（owner/list、list、admin/list、{id}/participants、my）全部改 `PageResult`；mini `activityApi` 类型即 `PageResult` 且页面读 `res.list`（activity-list/index.vue:139），admin `activity.vue:71` 读 `data?.list || data?.records` → 两端零改动兼容成立，双写 payload 减半。
- 二手 pageSize 别名：`resolvePageSize(pageSize, size)` 两者皆可传、同传时 pageSize 优先，与注释声明一致；覆盖主列表/my/purchased/favorites/history/similar/sellerItems + admin 两端点；mini 存量调用传 `size`（如 `my({page:1,size:1})`）不受影响。两处 mojibake（SecondhandController:105、ClockInController:89）恢复正确中文。

【测试】
- `PaymentScheduledTasksTest`/`UserScheduledTasksTest`：委托 verify + 异常不逃逸（assertDoesNotThrow + 桩抛出）+ 反射断言 `@Scheduled`/`@SchedulerLock` 锁名（paymentRetryCompensations/paymentErrandReconcile/paymentCloseExpired 与 expireAllExpiredVips/processPendingDeletions，逐一与主类注解核对一致）——锁名契约真实锁定。
- `PaymentReconcileBoundedScanTest`：wrapper 语义断言（>= 下界/</id 游标/ORDER BY ID ASC + 参数值）、满批游标推进、未满批不提前终止、250 条模拟 maxLimit 截批 100/100/50+空批终止的全量扫描回归、空批零交互——本波最高质量的新测试。
- 5 个加固测试均真锁行为：`AuthControllerLogoutTest`（黑名单 TTL>0 + refresh 删除 + 验签失败仍删 refresh + 无头零副作用）；`FundEndpointRateLimitCoverageTest`（注解存在+档位锁定，防删除断言）；`DtoValidationCoverageTest`（真实 Hibernate Validator 对 #1~#8 金额/枚举/边界的拒绝与放行）；`PaymentFlowValidationMessageTest`（显式 locale 双语插值，断言非 `{key}` 占位原文）；`ValidationMessagesI18nCoverageTest`（12 key × 4 bundle 对齐/非空/非占位）。

【i18n】
- 12 key（payment×5 + admire×5 + wallet×2）四语言文件齐、键集合断言精确一致；admin 三 key 漂移修复（`admin.reportHandleConfirm/reportActionApprove/reportActionReject`）已在 zh-CN/en-US/zh-TW/ja-JP 四个 `{lang}/admin.json` 模块文件全部存在（各 3/3，运行时实际加载的正是模块文件）。

---

## 统计

审查范围：11 个 commit（六维修复本体集中在 9a4a04d），对照六份 dim 报告声称修复项逐条核验，全对已提交内容。
发现：**P1 × 1**（V10-1 首页缓存键缺维度可被公共端点投毒）、**P2 × 6**（V10-2 i18n 运行时 locale 未闭环、V10-3 party.address 注解/列宽不一致、V10-4 资金限流档位偏差、V10-5 js_code 日志残留、V10-6 历史迁移原地改写运维前置、V10-7 跑腿资质图未脱敏）、**P3 × 5**（V10-8 合并：maskContact 单字符、空校缓存穿透、ID 限长软不一致、Double 价格偏差、回调告警首样本前静默）。
声称修复项核验通过率：六维 Top 修复项（A1/A2/A3-A5 PII、B1 traceId、B2 MDC、logback D1/D3、告警接线、V38 B 表 12 索引、对账有界化、maxLimit、登出 E1、资金限流 A2、DTO Top20 主体、脱敏 F1 主项、HTTP_STATUS_MAP、CompatPage、pageSize 别名、锁名测试、12 key×4 语言、admin 3 key）全部属实；1 项未达终态（V10-2 仅 bundle 化）、2 项带病扩展（V10-1/V10-7 主修正确但留缺口）、2 项建议档位偏差备案（V10-4/8.4）。
