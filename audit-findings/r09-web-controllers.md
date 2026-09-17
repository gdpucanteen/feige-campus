# R09 — feige-web Controller 层安全审查报告

- 审查范围：`server/feige-web/src/main/java/com/feige/web/controller/**`（含 admin/、internal/ 子目录，共 69 个 .java）及 `server/feige-web/src/main/java/com/feige/web/vo/**`（该目录为空，无 .java 文件）。
- 审查方式：只读。全部文件逐一完整阅读；对可疑点交叉核对了 `SecurityConfig`、`PublicApiAuthorizationManager`、`JwtAuthenticationFilter`、`PageSizeLimitInterceptor`、`RateLimitAspect`、`SecurityUtils` 及 feige-service 中相关 ServiceImpl（getPublicUserInfo / pageSecondhandWithPrice / refundWithOrderNum / validateOrderOwnership / drawLottery / acceptOfferAndUpdatePrice / createVote / createPlate / rechargeToken / getContentDetail / getActivityDetail / getAllConfigsForClient / decodeEncryptedFields 等）。
- 鉴权模型（核对结论）：默认拒绝（未标 `@PublicApi` 的接口要求 JWT 认证）；`/v1/admin/**` 由 SecurityConfig 强制 `hasRole("ADMIN")`，admin/ 子目录 18 个控制器均另有类级 `@PreAuthorize` 兜底；`/api/internal/**` 被 `denyAll()`（单体模式下内部调用走进程内接口，4 个 InternalXxxController 不可被外部 HTTP 触达，不构成暴露面）。分页参数由 `PageSizeLimitInterceptor` 全局封顶 100。排序字段（secondhand `sort`）在 Service 层做了白名单，未发现 `${}` 拼接型 SQL 注入。

发现合计：**8 个（P0×1，P1×2，P2×5）**。

---

### BUG-1 [P0] 任意登录用户可读取全部系统配置（BbsConfig），泄露小程序 AppSecret / AI 密钥 / 校友面对面认证码，并可组合绕过校友认证

- 文件/行号：
  - `server/feige-web/src/main/java/com/feige/web/controller/CommonApiController.java:108-123`（`GET /v1/common/config`、`GET /v1/common/config/{configKey}`）
  - 泄漏放大点：`CommonApiController.java:164-185`（`recordConsent` 把 `privacy_consent:{userId}` 也写进同一张表）
  - 受害读取方：`UserController.java:279-306`（`offlineVerification` 校验码来自 `bbsConfigService.getConfigValue("offline_verification_code", schoolId)`）；`MiniAppController.java:60-88`（`mini_app_config` JSON 内含 `appSecret`）
- 现有代码片段：
  ```java
  @Operation(summary = "获取前端配置(全部)")
  @GetMapping("/config")   // 无 @PublicApi、无 @PreAuthorize，仅要求登录
  public CommonResult<Map<String, Object>> getConfigs(@RequestParam(required = false) Long schoolId, ...) {
      schoolId = resolveSchoolId(schoolId, request);
      return CommonResult.ok(bbsConfigService.getAllConfigsForClient(schoolId));
  }

  @GetMapping("/config/{configKey}")   // 同样仅要求登录
  public CommonResult<Object> getConfig(@PathVariable String configKey, ...) {
      return CommonResult.ok(bbsConfigService.getConfigValue(configKey, schoolId));
  }
  ```
- 问题：机制 — `BbsConfigServiceImpl.getAllConfigsForClient()`（163-183 行）把 schoolId=0 的全部全局配置 + 用户所属学校全部配置**不加任何键白名单地整体返回**，`getConfigValue()` 亦支持任意 key 且在-school 未命中时回退 schoolId=0。已核实 `saveOrUpdateConfig → decodeEncryptedFields` 明确"确保数据库存储的是明文"（敏感字段 `aiApiKey/apiSecret/secretKey/privateKey` 保存时即解码为明文；`mini_app_config.appSecret`、`offline_verification_code` 亦为明文存储）。触发条件 — 任意普通用户登录后调用 `GET /v1/common/config` 或 `GET /v1/common/config/offline_verification_code`。后果 — ①小程序 AppSecret、AI/第三方 API Key 全量泄露（攻击者可冒充小程序调用微信服务端 API）；②读到自己学校的 `offline_verification_code` 后调用 `POST /v1/user/verification/offline` 即完成校友认证，绕过校园身份审核（alumniOnly 内容/功能的权限前提被击穿）；③`privacy_consent:{userId}` 等内部记录随全量接口外泄。
- 修复：
  1. 为客户端配置接口增加键白名单（BbsConfigService 新增 `CLIENT_ALLOWED_KEYS`，或在 getAllConfigsForClient 内过滤）：
  ```java
  private static final Set<String> CLIENT_ALLOWED_KEYS = Set.of(
      "maintenance", "multi_adv_config", "privacy_policy_version",
      "privacy_policy_text", "privacy_require_consent", "minor_mode_enabled" /* ...前端确需的键 */);

  // getAllConfigsForClient 内：
  if (!CLIENT_ALLOWED_KEYS.contains(c.getConfigKey())) continue;
  ```
  2. `GET /config/{configKey}` 改为复用同一白名单，非白名单键返回 403。
  3. `offline_verification_code` 移出 BbsConfig 客户端可见范围（白名单天然隔离即可，无需改存储）；如需彻底，可改为独立表并仅服务端读取。
  4. 排查并轮换已可能泄露的密钥（AppSecret、AI Key）。

---

### BUG-2 [P1] 微信消息推送回调 `POST /v1/wx/push` 公开且未验签，可伪造图片机审结果（恶意下架他人帖子 / 放行违规图片）

- 文件/行号：`server/feige-web/src/main/java/com/feige/web/controller/WeChatController.java:191-218`（`onPush`）；对比 174-185 行 `verifyPush`（GET 有 `verifyWxSignature`），255-277 行 `verifyWxSignature` 在 POST 路径完全未被调用。
- 现有代码片段：
  ```java
  @com.feige.web.security.PublicApi   // 匿名可达
  @PostMapping("/push")
  public String onPush(@RequestBody(required = false) String body) {
      // 直接 readTree 解析并分发，没有任何签名/解密校验
      ...
      if ("wxa_media_check".equals(event)) { ... dispatchImageAuditResult(traceId, suggest, label); }
      return "success";
  }
  ```
- 问题：机制 — 该端点被 `@PublicApi` 放行（匿名可调），处理 `wxa_media_check` 时仅凭 body 中的 `trace_id` 反查 Redis `feige:audit:trace:{traceId}`（`ContentSecurityServiceImpl.checkImageAsync` 写入，TTL 7 天）即落审核结论：`suggest=risky` 会将他人帖子置为 TAKEN_DOWN（`handleImageCallback → updateContentState`），非 risky 则置为审核通过。微信消息推送协议本身要求对 POST 推送做 `msg_signature`（token+timestamp+nonce+encrypt 的 SHA1）校验或加密模式，本端点 GET 验签、POST 不验签，防护不一致。触发条件 — 攻击者获知任一有效 `trace_id`（7 天有效窗口内；trace_id 会在送审日志等环节流转）后伪造 POST body。后果 — 内容审核完整性被破坏：可定向下架任意他人帖子（恶意打击），或把自己的违规图片"审核通过"（违规内容上架），并污染审核状态键。
- 修复：在 `onPush` 入口强制验签（推荐直接启用微信加密模式，用 `WxCryptUtil` 校验 `msg_signature` 并解密）：
  ```java
  @PostMapping("/push")
  public String onPush(HttpServletRequest request,
                       @RequestParam(required = false) String msgSignature,
                       @RequestParam(required = false) String timestamp,
                       @RequestParam(required = false) String nonce,
                       @RequestBody(required = false) String body) {
      if (!verifyWxSignature(msgSignature, timestamp, nonce)) {   // 复用/扩展现有验签逻辑
          log.warn("微信推送POST验签失败");
          return "fail";
      }
      ...
  }
  ```
  且 `dispatchImageAuditResult` 对 `suggest=risky` 的下架动作建议叠加"与送审媒体指纹一致"的二次确认，防止碰撞式伪造。

---

### BUG-3 [P1] 管理员 AI 积分充值接口缺少目标用户参数，永远给管理员自己充值；金额未校验可为负

- 文件/行号：`server/feige-web/src/main/java/com/feige/web/controller/AIController.java:87-104`
- 现有代码片段：
  ```java
  @Operation(summary = "AI积分充值")
  @PostMapping("/token/recharge")
  public CommonResult<?> rechargeToken(
          @RequestParam int amount,          // 无 @Min、无上限
          @RequestParam String orderNum,
          HttpServletRequest request) {
      ...
      // (非管理员直接 403 "AI积分充值请通过支付流程完成")
      return CommonResult.ok(aiTokenService.rechargeToken(userId, amount, orderNum));
      //                                                ^^^^^^ 这里是调用者(管理员)自己的 userId
  }
  ```
- 问题：机制 — 该端点定位为"管理员手动充值"兜底入口（注释：充值仅在支付回调内记账，此接口限管理员手动充值），但签名中没有 `targetUserId` 参数，实现只能给管理员自己的 `ai_token` 记录加积分，无法为普通用户补单，接口对外承诺的管理能力不可达（已核对 `AITokenServiceImpl.rechargeToken` 就是按入参 userId 原子加 `amount`，无其他语义）。同时 `amount` 为裸 `int`，负数会直接扣减积分。触发条件 — 管理员调用该接口即为必然复现。后果 — 明确功能错误（管理端无法给用户充值/补单）；负数金额可造成记账混乱（仅管理员可触达，非提权）。
- 修复：
  ```java
  public CommonResult<?> rechargeToken(
          @RequestParam String targetUserId,
          @RequestParam @jakarta.validation.constraints.Min(1) int amount,
          @RequestParam String orderNum, HttpServletRequest request) {
      ... // 管理员校验保持不变
      return CommonResult.ok(aiTokenService.rechargeToken(targetUserId, amount, orderNum));
  }
  ```
  并在日志中记录 operator 与 targetUserId；前端管理页同步加"目标用户"输入。

---

### BUG-4 [P2] 创建投票不校验 contentId 归属与存在性，任意用户可对他人帖子挂载任意多个投票

- 文件/行号：`server/feige-web/src/main/java/com/feige/web/controller/AuxiliaryController.java:118-132`；`VoteServiceImpl.createVote`（130-159 行，已核对：仅校验参数格式，不查 content 归属，也不限制同一 contentId 已有投票数）。
- 现有代码片段：
  ```java
  @PostMapping("/vote/create")
  public CommonResult<?> createVote(@RequestParam String contentId, ...) {
      String userId = (String) request.getAttribute("userId");
      ...
      return CommonResult.ok(voteService.createVote(contentId, isMultiple, optionText, deadlineDays));
      // userId 取出来后根本没有使用，service 也不接收
  }
  ```
- 问题：机制 — `createVote` 只把 `contentId` 存进投票行，既不验证该 content 存在/状态正常，也不验证调用者是否帖子作者，也不限制同一帖子的投票数量。触发条件 — 任意登录用户对任意 contentId 反复调用（限流 5 次/300 秒/用户，可多账号叠加）。后果 — 内容完整性破坏：他人帖子页面被挂上任意投票（钓鱼选项/垃圾内容），或对不存在 contentId 产生悬挂数据；`userId` 取而未用也说明归属校验被遗漏。
- 修复：Service 层补归属校验与唯一性约束：
  ```java
  Content content = contentService.getContentDetail(contentId);   // 不存在会抛 NOT_FOUND
  if (!content.getUserId().equals(userId)) {
      throw new BusinessException(ErrorCode.FORBIDDEN, "仅帖子作者可创建投票");
  }
  // 另建议: bbs_vote 表对 content_id 建唯一索引（一帖一投票）
  ```
  Controller 将 `userId` 传入 service（当前签名需同步调整）。

---

### BUG-5 [P2] RAG 聊天接口（付费 LLM 代理）无 @RateLimit 且不消耗 AI 积分，可被无限刷 Coze API

- 文件/行号：`server/feige-web/src/main/java/com/feige/web/controller/RagController.java:264-269`
- 现有代码片段：
  ```java
  @Operation(summary = "RAG聊天流(SSE)")
  @PostMapping("/chat/stream")      // 注意：没有任何 @RateLimit 注解
  public SseEmitter ragChatStream(@Valid @RequestBody RagChatRequest req, HttpServletRequest request) {
      String userId = (String) request.getAttribute("userId");
      ...
      // 直接转发到 Coze /v1/chat（服务器 Token 计费），不调用 aiTokenService.consumeToken
  ```
- 问题：机制 — 项目内所有同类 LLM/敏感端点均有限流且 AI 搜索/聊天先扣积分（`AIController.aiSearch` 消耗 1 积分、`/ai/chat/stream` 消耗 2 积分且 `@RateLimit(10/60s)`），唯独本端点既不限流也不扣积分，认证后即可无限次触发服务器侧 Coze 计费调用（单条 ≤2000 字、90s SSE，成本按 token 计）。触发条件 — 任意登录用户脚本循环调用。后果 — 第三方 API 账单失控、SSE 线程池（2-8 线程 + 队列 50）被占满造成该功能拒绝服务。
- 修复：与 AIController 对齐：
  ```java
  @PostMapping("/chat/stream")
  @com.feige.web.security.RateLimit(key = "user", limit = 10, window = 60, name = "rag-chat")
  public SseEmitter ragChatStream(...) {
      ...
      aiTokenService.consumeToken(userId, 2);   // 与 AI 聊天同标准
  ```

---

### BUG-6 [P2] `GET /v1/rag/datasets` 管理性质接口缺少管理员校验，任意用户可用服务器 Coze Token 列出知识库

- 文件/行号：`server/feige-web/src/main/java/com/feige/web/controller/RagController.java:219-260`
- 现有代码片段：
  ```java
  @Operation(summary = "查询dataset列表")
  @GetMapping("/datasets")          // 无 @PreAuthorize，也无 requireAdmin() 调用
  public CommonResult<?> datasets(@RequestParam(required = false) String name, ...) {
      ...
      // 用服务器持有的 cozeToken 调用 cozeBaseUrl + "/v1/datasets" 并原样返回 resp.getBody()
  ```
- 问题：机制 — 同一控制器中 `uploadKnowledge/cleanupDataset/uploadDocument` 均有 `@PreAuthorize("hasRole('ADMIN')") + requireAdmin(request)` 双重校验（注释明确该类接口属管理操作），`datasets` 却对全部登录用户开放，且把 Coze 响应体（dataset id、名称、描述、字节数等知识库元信息）原样透出。触发条件 — 任意普通用户 GET 调用。后果 — 内部知识库清单信息泄露（配合 `POST /document/upload` 虽不可达，但为后续越权操作提供了 dataset_id 侦察面），属于同类接口防护等级不一致导致的越权读取。
- 修复：补齐与其他端点一致的校验：
  ```java
  @GetMapping("/datasets")
  @PreAuthorize("hasRole('ADMIN')")
  public CommonResult<?> datasets(...) {
      requireAdmin(request);   // 与 uploadKnowledge 等保持双保险
      ...
  ```

---

### BUG-7 [P2] 任务订单列表接口接受客户端 schoolId 且不做 JWT 一致性校验，可跨校浏览任务订单

- 文件/行号：`server/feige-web/src/main/java/com/feige/web/controller/TaskOrderController.java:61-72`；对照 `ErrandController.java:60-78`（同类列表做了 JWT 一致性校验并 403）。
- 现有代码片段：
  ```java
  @GetMapping("/list")
  public CommonResult<PageResult<TaskOrder>> getOrderList(
          ...
          @RequestParam(required = false) Integer schoolId,   // 客户端可控，无校验
          ...) {
      Page<TaskOrder> p = taskOrderService.getOrderList(page, pageSize, schoolId, orderKind, orderState, publisherId);
  ```
- 问题：机制 — `TaskOrderServiceImpl.getOrderList`（55-64 行，已核对）在 `schoolId>0` 时按其过滤、为空则全量返回，控制器层完全没有"schoolId 必须等于 JWT schoolId"的校验；而同项目的跑腿大厅（`/v1/errand/list`）、二手、组局等列表均强制以 JWT 为准并拒绝不一致请求（统一注释"Bug修复: schoolId从JWT校验，防止跨校数据访问"）。触发条件 — 登录用户携带其他学校 schoolId 调用即可。后果 — 绕过项目统一的校区数据隔离策略，跨校拉取他人任务订单（含发布者、地点、内容），属于多租户隔离的一致性缺口。
- 修复：与 ErrandController 对齐：
  ```java
  Object jwtSchoolId = request.getAttribute("schoolId");
  Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
  if (currentSchoolId != null) {
      if (schoolId != null && !schoolId.equals(currentSchoolId)) {
          throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
      }
      schoolId = currentSchoolId;
  }
  ```

---

### BUG-8 [P2] 转发接口会创建新帖但既无限流也无评论长度上限，可绕过发帖限流刷帖

- 文件/行号：`server/feige-web/src/main/java/com/feige/web/controller/ContentEnhancedController.java:47-96`
- 现有代码片段：
  ```java
  @PostMapping("/{contentId}/forward-with-comment")   // 无 @RateLimit（对照 publish 为 3次/300s）
  public CommonResult<...> forwardContentWithComment(
          @PathVariable String contentId,
          @RequestParam(required = false) String comment,   // 无长度校验
          HttpServletRequest request) {
      ...
      String contentText = (comment != null && !comment.isEmpty() ? comment + "\n\n" : "") + ...
      var result = contentService.publishContent(forwardContent);   // 实际就是发帖
  ```
- 问题：机制 — 该端点本质是"创建一条 contentType=3 的新帖子"（走 `publishContent`），但正常发帖口 `POST /v1/publish` 有 `@RateLimit(key="user", limit=3, window=300)` 且 DTO `@Size(max=10000)`；转发口两者皆无，`comment` 参数长度不受限。触发条件 — 登录用户循环调用该端点。后果 — ①绕过发帖频控批量灌帖（垃圾内容/首页刷屏，每次还顺带 `incrementForward` 污染原帖转发数）；②单帖可塞入任意大文本，绕过 1 万字限制造成数据库膨胀。
- 修复：
  ```java
  @PostMapping("/{contentId}/forward-with-comment")
  @com.feige.web.security.RateLimit(key = "user", limit = 3, window = 300, name = "forward-with-comment")
  public CommonResult<...> forwardContentWithComment(...,
          @RequestParam(required = false) @jakarta.validation.constraints.Size(max = 1000) String comment, ...) {
  ```
  并在拼接后对 `contentText` 做与发布一致的长度上限截断/校验。

---

## 审查中排查后确认不构成 bug 的可疑点（避免误报记录）

1. `internal/*Controller`（`/api/internal/**`）：SecurityConfig `denyAll()`，外部不可达；PaymentInternalController 的 X-Internal-Token 校验在 HTTP 层为死代码但无害。
2. `SecondhandController.detail`：`getSecondhandDetail` 对 null 抛 NOT_FOUND，无 NPE；联系方式对非交易方置 null。
3. 二手列表 `sort` 参数：Service 层仅接受 `price_asc/price_desc`，无 SQL 注入。
4. `refund` 链路：控制器属主校验 + Service `validateBusinessStateForRefund` + 累计已退金额三重校验，无超额退款。
5. `getContentDetail` 对匿名帖(contentType=2)已把 userId 置为 "anonymous"，转发接口不泄露匿名作者真实 ID。
6. `ActivityController.getParticipants`：`getActivityDetail` 对 null 抛异常，无 NPE；报名者手机号经 VO 脱敏。
7. `PlateController.createPlate` / 各 publish 类接口：Service 均服务端覆写 id/计数/状态字段，无 Mass Assignment。
8. `UserController.getMyProfile`：`getPublicUserInfo` 为白名单字段复制，不含敏感字段。
9. 分页：`PageSizeLimitInterceptor` 全局封顶（size≤100, page≥1）；`getQuestions` count 封顶 50。
10. `AdminMonitorController/AdminUserController` 控制器上的 `@Transactional`：Spring 代理下对 @RestController 亦生效，仅属风格问题，不计入。
11. `AuthController` 管理员登录/2FA：统一错误文案防枚举、pendingToken 一次性、备用码单次删除、限流到位。
12. `MiniAppController/PayConfigController/AdminSchoolController`：密钥均脱敏返回（`****`），明文仅写入。

---

## 已覆盖文件清单

controller 根目录（48 个）：
AIController.java、ActivityController.java、AdminController.java、AdmireController.java、AnalyticsController.java、AnnouncementController.java、AuthController.java、AuxiliaryController.java、ChatController.java、ClockInController.java、CommentController.java、CommonApiController.java、ContentController.java、ContentEnhancedController.java、CourseImportController.java、EduSystemController.java、ErrandController.java、ErrandRiderController.java、ExamineQuestionController.java、ExchangeController.java、InformController.java、LotteryController.java、MiniAppController.java、OperationController.java、OssController.java、PageBuilderController.java、PartyController.java、PayCallbackHelper.java、PayConfigController.java、PaymentController.java、PlateController.java、RagController.java、RatingController.java、RemindController.java、RewardController.java、ScoreRecordController.java、SearchController.java、SecondHandChatController.java、SecondhandController.java、SensitiveWordController.java、SignController.java、SocialFeatureController.java、TaskOrderController.java、UserController.java、UserLevelController.java、WalletController.java、WeChatController.java

controller/admin（18 个）：
AdminAdvertisementController.java、AdminBadgeController.java、AdminBlockController.java、AdminCertificationController.java、AdminCommentController.java、AdminContentController.java、AdminDashboardController.java、AdminErrandController.java、AdminExamineController.java、AdminLotteryController.java、AdminMonitorController.java、AdminPaymentController.java、AdminRewardController.java、AdminSchoolController.java、AdminSecondhandController.java、AdminSensitiveWordController.java、AdminUserController.java、AdminVipController.java

controller/internal（4 个）：
AuthInternalController.java、ContentInternalController.java、ErrandInternalController.java、PaymentInternalController.java

vo 目录：`server/feige-web/src/main/java/com/feige/web/vo` 为空目录，无 .java 文件（已用 find 确认）。
