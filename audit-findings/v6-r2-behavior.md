# V6-R2 行为类改动交叉复审报告（第六轮 · "六维修复" server/ 非 migration 部分）

- 复审对象：`git diff 463e832..HEAD -- server/` 中除 `db/migration` 外的全部行为类改动（commit 9a4a04d，83 个非测试主代码文件 +2459/−441；migration 侧由 V6-R1 报告覆盖）。
- 覆盖主题：对账有界扫描、PaginationInnerInterceptor maxLimit、首页缓存、ES total 估计、PII 掩码、登出接线、限流新增 5+3 处、MdcTaskDecorator、DTO 校验 Top20、HTTP 状态映射、CompatPage 移除、pageSize 别名、i18n ValidationMessages、operatorId 定责、指标/告警、日志卫生。
- 方法：逐 hunk 读完整方法；MyBatis-Plus 3.5.12 `PaginationInnerInterceptor` 以本地 jar 字节码核实 `handlerLimit` 语义（非凭记忆）；关键行为断言均落到前端/后端双侧具体文件行号。

---

## 发现

### V6-R2-1 [P0] ContentPublishDTO.contentUrl 新增 @Pattern/@Size 与该字段真实语义冲突——小程序发帖（图文/纯文字）被全量拒绝

新增校验（`server/feige-web/src/main/java/com/feige/web/dto/content/ContentPublishDTO.java`）：

```java
@Size(max = 500, message = "内容链接不能超过500字")
@Pattern(regexp = "^(https?://|/).*", message = "链接必须以 http(s):// 或 / 开头")
private String contentUrl;
```

而 `contentUrl` 的真实语义从来不是"单条链接"（DTO 注释"内容链接"是对字段的误读）：
- 小程序发布页 `apps/mini-program/src/pages/publish/index.vue:438`：`contentUrl: imageUrls.length > 0 ? JSON.stringify(imageUrls) : (videoUrl.value || '')`——**带图帖发的是 JSON 数组字符串**（`["https://oss/..."]`），首字符是 `[`；**纯文字帖发的是空串**。
- 渲染侧 `apps/mini-program/src/components/PostCard.vue:297-309` 按 JSON/逗号分隔解析 contentUrl 为图片列表，证实该字段是媒体列表载体。

后果（POST /v1/content/publish，`ContentController.publish` 带 `@Valid`）：
1. 带图帖：`["https://..."]` 不匹配 `^(https?://|/).*` → 400"链接必须以 http(s):// 或 / 开头"；
2. 纯文字帖：`""` 非 null，Bean Validation 对空串执行整串 matches → 同样 400；
3. 仅视频帖（contentUrl=视频 https URL）是唯一幸存路径；
4. 即使修好 Pattern，`@Size(max=500)` 也会把 3~5 张 OSS 长链 JSON 数组（每条 60~100 字符）卡掉。

两个测试都没兜住：`ContentControllerIntegrationTest` 构造的 DTO 从不设置 contentUrl（null 放行）；`DtoValidationCoverageTest.contentPublish_urlValidation` 只测了 `javascript:`/`data:`/`https://`/`/static` 四个正例反例，没有 `""` 与 JSON 数组用例。XSS 拦截意图本身正确，但应把校验移到 `mediaUrls`/解析后的每个 URL 元素上，或对 contentUrl 先按 JSON/逗号拆分逐项校验，并允许空串。**修复前小程序核心发帖链路（图文帖是主用例）处于必然 400 状态。**

### V6-R2-2 [P1] 对账有界扫描与全局 maxLimit=100 互相拆台：RECONCILE_BATCH_SIZE=500 被静默截为 100，循环"满批"条件永远不满足，超出前 100 条的未履约单永不被补偿

`MybatisPlusConfig`（性能审计 A-P1-2）设置了 `pagination.setMaxLimit(100L)`。已用 MP 3.5.12 字节码核实 `PaginationInnerInterceptor.handlerLimit`：`size > maxLimit → page.setSize(maxLimit)`，**对 searchCount=false 的内部 Page 同样生效**。而 `PaymentServiceImpl.reconcileErrandFulfillment`：

```java
List<PayRecord> batch = page(new Page<>(1, RECONCILE_BATCH_SIZE /*=500*/, false),
        buildReconcileBatchWrapper(windowStart, graceTime, lastId)).getRecords();
...
if (batch.size() < RECONCILE_BATCH_SIZE) { break; }   // 100 < 500 → 第一批后必 break
```

实际每批 LIMIT=100（不是 500），返回 100 条即视为"未满批"退出——每 10 分钟一轮只扫窗口内 **id 升序最前 100 条** PAID 单。生产规模下 7 天窗口内 PAID(ERRAND/ORDER) 超过 100 条是常态：新近支付却未履约的单排在 id 尾部，永远轮不到扫描，7 天后随窗口滑出——**补偿任务对"新单"的覆盖率退化为零**，且无任何报错。`PaymentReconcileBoundedScanTest` 把 `payRecordMapper.selectPage` 整个 mock 掉、`MybatisPlusConfigCoverageTest.paginationInterceptor_globalMaxLimit` 只断言 maxLimit=100，两者各自通过、交叉处无人看管。

其余专项子项均核实无误：
- **游标列索引**：V38 B-9 `idx_pay_state_type_time(payState, orderType, createTime)` 覆盖过滤条件；`id > lastId` 走二级索引隐含 PK 后缀做 range 过滤；`ORDER BY id` 在 7 天窗口内有界 filesort，可接受。游标不漏不重：id 为 ASSIGN_ID 雪花（唯一、按时间单调）；批间新插入 id>cursor 会被本轮后续批捞起；异常中断后下一轮 cursor 归零全窗重扫，`tryAdvanceErrandToPaid` 仅 PENDING→PAID，幂等安全。
- **时间窗口径**： createTime 下界（7 天）+ 5 分钟宽限。已核实超时关单任务 30 分钟即 closeOrder PENDING 单（PaymentScheduledTasks P2-12），可支付单的 createTime 必然落在窗口内，不存在"8 天前创建、今天才支付"的可支付单。
- **修法**：RECONCILE_BATCH_SIZE 降到 ≤100（最简）、或绕开 Page 用 `wrapper.last("LIMIT 500")` 的 selectList、并在单测里走真实拦截器（H2/嵌入库）。

### V6-R2-3 [P2] maxLimit=100 静默截断管理端"加载全部"调用：勋章管理 pageSize=1000 只返回前 100

`apps/admin/src/views/user/badges.vue:187` `getBadges({ page:1, pageSize:1000, state:0 })`（颁发勋章对话框的全量勋章下拉）→ `AdminBadgeController.list` 直接 `new Page<>(page, pageSize)` 透传 → 被全局 maxLimit 截为 100，HTTP 200 无任何告警。当前勋章目录大概率 <100 故尚未显形，但这是"加载全部"语义的静默回归。已排查其余合法 >100 场景：管理端无导出/批量核销端点（grep 0 命中）；`activity.vue/signup.vue` 的 participants 与 `course.vue` 恰好传 100（不>100，不受影响）——**badges 是唯一被误伤点**。overflow 属性未配置（默认 false），翻页越界行为与改动前一致，无回归。建议该端点改分页拉取循环或明确豁免。

### V6-R2-4 [P3] maskContact 对 9~10 位微信号/QQ 号掩码强度不足（仅隐藏 2~3 字符）

`ErrandController.maskContact`：>8 位一律保留前 3 后 4。11 位手机号是标准掩码；但 6~10 位微信号/QQ 号走该分支时泄露 7/9、7/10 字符（如 9 位微信号 `feige1234` → `fei****1234`），剩余 2 字符可枚举。建议改为"固定掩 4 位+最多保留首尾各 min(len,2)"或对 ≤11 位非手机号全掩中段。其余子项核实：
- **骑手判定依据可靠**：`applicantId` 仅在接单 CAS（PAID→ACCEPTED）与后台指派处写入，全生命周期无任何 `set null` 清除（grep 证实）——完成后/取消后历史骑手仍可看联系方式，与"双方可见"意图一致；换骑手后可见性随字段转移，无 state 字段竞态。
- **列表逐条掩码性能**：纯内存字符串操作，无额外查询，无性能问题。
- 大厅列表+详情同策略脱敏、orderPayNumber 陌生人恒 null，与二手 H-1 对齐，正确。

### V6-R2-5 [P3] 首页 hot/recommend 缓存无负缓存：空结果不落缓存，空校/空版块每次请求都打全表表达式排序

`ContentController.getHomeContents`：缓存键 `content:home:{requestType}:{schoolId}:{pageSize}`，仅匿名+第一页+非空结果写入（60s）。
- **登录态维度核实**：userId 取自 JWT attribute，登录用户读写均跳过缓存——"登录用户不缓存（保留按用户打散）"的声明属实；
- **穿透缺口**：hot/recommend 是"DB 内表达式排序+filesort、无法走索引"的最贵查询（修复注释自述），而空结果不缓存 → 新校/无人校/冷版块的每个匿名请求都全额打 DB，恰好是穿透要防的对象。建议空 PageResult 也缓存（短 TTL 10~30s）；
- **失效时机**：无发帖/删帖主动驱逐，首页最多滞后 60s——对社区流可接受，登记为已知产品影响即可。

---

## 核验通过项（正确项一行带过）

- **登出接线（E1）**：不标 @PublicApi（匿名 401，无他人吊销面）；重复/并发登出幂等（SET 黑名单 + DEL refresh，过期 token 走 catch 仍删 refresh 后幂等返回）；TTL=expiresAt−本机时钟，与过滤器验签同钟源，skew 两侧同向无窗口；黑名单由 `JwtAuthenticationFilter.isTokenValid` 真实消费；小程序 mine 页先发后端登出（fire-and-forget）再本地清 token，被动 401 路径（api-core/core.ts 三处）纯本地清理不回环。注：settings/edit-profile 退出仍是纯本地（P3 一致性欠账）；logout 与 refresh 并发时已轮转的 refresh 残留属既有语义。
- **限流新增 5+3 处**：MODERATE=10/60s（reward create/claim/finish、exchange-redeem、vip-activate）对"单次动作"端点不会误伤正常用户；admin force-release/refund 10/60s、mini release/revert 10/60s、errand-detail RELAXED 30/60s、logout 10/60s 档位均匹配；`RateLimitAspect` 打点 tag=name 为有限集合无基数风险，`required=false` 注入判空跳过。
- **MdcTaskDecorator**：捕获→执行前注入→finally 恢复或 clear，双向判空，杜绝线程池复用串号；finally 不吞异常，SSE 转发池与 persistExecutor 包装后异常传播路径与改造前一致；JwtAuthenticationFilter/MdcRequestFilter 各自清理自己写入的键，无泄漏。
- **ES total 估计语义**：`/v1/search/content` 的消费方（`pages/search/index.vue:412`）用 `list.length >= PAGE_SIZE` 判 hasMore、完全不读 total，估计值 `(page-1)*size+size+1` 不会造成页码跳跃/错乱；`/v1/content/search`（同样改估计值）无任何页面消费方。LIKE 降级 total 60s 缓存键含 viewerId+schoolId+duration+kwDigest，"仅自己可见"口径按登录态正确分桶。
- **DTO 校验抽查 10 条**：offerPrice `≥0.01+Digits(8,2)` 且 controller 上限 `MAX_OFFER_PRICE(10000)` 与 accept 侧 `validateOfferPrice(≤10000)` 对齐（V4-R1-5a 闭环）；party price 0 元放行 + `isOnlinePaid()`（price>0 且 payType 含"在线收费"/ONLINE）同时管住下单报价与 join 校验，AA/免费语义保留、存量 price>0 旧数据不再被误收款；errand orderCost 0.01 下限与客户端既有 >0 校验一致；taskOrder orderCost >0 与结算口径一致；activity quota 0..100000（0=不限）+@Future 对 null 放行；courseTable weekDay 1..7/节次 1..30 白名单；content contentType 0..3（客户端仅发 0/2）；visibleRange 0..2 越权语义拒绝；二手评价 role `buyer|seller`+rating 1..5；comment isReply/isMain 0..1。
- **HTTP 状态映射（DIM-C2）**：10001→404、40002→409、40005 402→400；前端无对这些 code 的 HTTP status 特判（唯一特判 `party-join.utils.ts:76` 读响应体 code=40002，不受影响；api-core 401 刷新队列不涉 402/409）。
- **ValidationMessages 四语言**：12 key × zh/en_US/ja_JP/zh_TW key 集合一致且有守护测试；全部为静态文案、无 `{0}/{min}` 占位 → 无插值参数错配面；未命中 locale 回退默认 bundle（zh），不会裸抛 `{key}`；局限：随 JVM locale 而非请求 Accept-Language（固有设计，登记即可）。
- **CompatPage 移除（DIM-A2）**：activity 五端点改 PageResult{list,total,page,pageSize,hasMore}；mini 侧类型即 PageResult 读 .list；admin 两处 participants 读 `res?.list || res?.records` 均兼容，payload 减半成立。
- **pageSize 别名（DIM-A1）**：Secondhand/AdminSecondhand `resolvePageSize` pageSize 优先、缺省回落 size 默认值，旧客户端不受扰；超 100 由 maxLimit 兜底（badges 例外见 V6-R2-3）。
- **operatorId 定责（E2-1/2/4/5）**：adminForceRelease/Refund 签名加 operatorId 并落"目标+金额+操作者"日志（缺省 unknown 兜底）；badge 颁发/撤销、VIP 增删改、学校增删改、用户封禁（含前后状态）、支付配置/私钥上传、小程序配置/发布/回退全部补 operator 日志，操作者取 JWT 而非客户端参数，口径正确。
- **指标（C2-1/C2-5）**：`feige_payment_callback_total{result}` 成功/失败（金额拒赔分支计 failure）、`feige_ratelimit_rejected_total{name}` 打点位置正确，均判空跳过不扰业务。
- **日志卫生（A2/A4/A5/B3/B4）**：code2Session 只落 keySet 与敏感字段存在性；微信/企微 token 失败只落 errcode/errmsg；PiiEncryption 只落明文/密文长度+堆栈；PayCallbackHelper 验签失败带 serial/timestamp/bodyLen（不落 signature）。
- **OssController（D-1/D-2/D-4）**：WebP/AVI 的 RIFF+offset8 子标识区分正确；Content-Type 白名单映射+非图片 attachment 防 XSS；日配额 INCR+按天 TTL 25h、Redis 异常 fail-open（限流注解兜底）。微瑕：INCR 成功后 expire 失败会留无 TTL 垃圾键（按天分键，无用户影响）；被拒上传也消耗配额（偏保守方向）。
- **图片处理（D-3）**：ImageReader 预读宽高、64M 像素上限、双流避免 flushedPos，实现正确（当前为死代码，注释已自认）。
- **SIGNUP 自签封堵（V5-R1-2）**：有码记录一律拒 /check-in 自签（含持本人码路径），权威核销仅 /verify，存量无码记录不受影响——预期内的行为收紧。
- **PARTY 支付（V5-R1-3/4/6）**：下单 SETNX（30s TTL + afterCompletion 释放 + Redis 故障降级放行）；履约永久拒绝自动原路退款、未受理/异常落 PARTY_REFUND_MANUAL 台账、"已加入"幂等甄别保住不退不重投；isOnlinePaid 双端（quote/join）一致。
- **杂项**：logback prod 180 天/30GB、async 队列 4096/neverBlock=false/discardingThreshold=0 为"宁阻塞不丢审计"的已声明权衡；埋点单事件 key≤32；AdminSchool 白名单拷贝堵 Mass Assignment；GBK mojibake 文案修复（ClockIn/Party/Secondhand）状态码不变仅恢复可读中文；RsaUtils 临时密钥 2048→3072（仅开发路径）；SecondhandOrder 死实体删除无残余引用（编译为证）。

---

## 统计

| 项 | 数 |
|---|---|
| 发现合计 | 5（P0×1、P1×1、P2×1、P3×2） |
| P0 | 1（V6-R2-1 发帖校验与字段语义冲突，小程序图文/文字帖全量 400） |
| P1 | 1（V6-R2-2 对账分批被 maxLimit 截断致补偿覆盖退化） |
| P2 | 1（V6-R2-3 badges pageSize=1000 静默截断） |
| P3 | 2（短标识掩码强度、首页缓存负缓存缺失） |
| 核验通过 | 17 组（登出/限流/MDC/ES total/DTO 10 条抽查/HTTP 映射/i18n/CompatPage/pageSize 别名/operatorId/指标/日志卫生/OSS/图片/自签封堵/PARTY 支付/杂项） |
| 专项覆盖 | 任务书 11 项全部覆盖；11 项中 9 项通过、2 项发现缺陷（DTO 校验→P0，对账有界扫描→P1） |
