# V2 修复 Diff 交叉复审 — feige-common / feige-web

审查范围: `git diff a770ade..HEAD -- server/feige-common server/feige-web`
审查方法: 逐 hunk 对照完整文件上下文、调用方、配置与前端契约验证修复正确性。只报告"新引入 bug"与"修复不完整/修复错误"。

---

### V2-1 [P1] 消息撤回落库只更新发送者副本，接收者副本未置 state=3 — R10-BUG-9"防复活"目标未达成

- 文件: C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\ws\ChatWebSocketHandler.java（同问题复现于 feige-service ChatServiceImpl.recallMessage，HTTP 端点 /v1/chat/recall）
- 行号: L372-374（recall 落库）；关联 L274-289（发送推送）
- 现有代码: ```java
boolean recalled = chatService.update(new LambdaUpdateWrapper<Chat>()
        .eq(Chat::getId, messageId)
        .set(Chat::getState, CHAT_STATE_RECALLED));```
- 问题: bbs_chat 为"双方各存一份"设计。`ChatServiceImpl.sendMessage` 为发送者副本（新 ID X, state=2）与接收者副本（ID Y, state=1）各自生成主键，且 `return senderCopy`——WS 推送给接收者的 `messageId` 是发送者副本 X（L285）。撤回时按 `eq(Chat::getId, messageId)` 只把一条记录置 3：
  - WS 路径：发送者撤回用的是 X（自己界面持有的 ID），接收者副本 Y 的 state 仍为 1/2；
  - REST 路径（`ChatServiceImpl.recallMessage` 同样 byId 单条）：若 ID 来接收者历史列表则为 Y，发送者副本 X 不受影响。
  而 `pageMessages` 历史查询（ChatServiceImpl L94-105）对 state 无任何过滤，接收者重进会话/翻页时已撤回消息仍按原样返回——修复注释声称的"防止接收者拉历史时消息'复活'"在接收者侧完全没有生效。且接收者收到的 recall 推送 messageId=X 与其历史记录 id=Y 不一致，前端按 id 匹配撤回标记也可能落空。
- 建议修复: 撤回时同时更新两份副本——按 (senderId, receiverId, messageContent, createTime 窗口) 匹配，或在 bbs_chat 增加 source_id/pair_id 列关联双副本后 `in(id, X, Y)` 一起置 3；短期至少在 pageMessages/getChatList 查询侧对 state=3 做标记或过滤。

### V2-2 [P1] AdminCertificationVO 返回的是 PII 密文/已脱敏数据 — 管理端审核看不到姓名明文与证件照，修复目的落空

- 文件: C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\vo\AdminCertificationVO.java（from 方法）；C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\admin\AdminCertificationController.java
- 行号: VO L57-72；Controller list/detail
- 现有代码: ```java
return new AdminCertificationVO()
        ...
        .setRealName(record.getRealName())
        .setIdCardUrl(record.getIdCardUrl())```
- 问题: `UserSchoolServiceImpl` 写入时对 realName/idCardUrl 均做 `piiEncryptionService.encrypt`（L59-60），明文只存在于解密路径。两条管理端路径全部失效：
  1. `GET /list` 复用 `pageVerifications`，其内部先 `decrypt→maskName` 且 `record.setIdCardUrl(null)`（L125-128）——VO 拿到的 idCardUrl 恒为 null，姓名只有掩码，证件照依旧看不到（与改造前 @JsonIgnore 行为相同）；
  2. `GET /{id}` 用 `getById` 直取实体（无任何解密），VO 透传的 realName/idCardUrl 是 `enc:`/Base64 密文，管理端界面渲染出来是乱码。
  修复注释宣称"管理端审核需查验证件照"，实际管理员仍无法审核，且 detail 新增了密文泄露面。
- 建议修复: VO 组装时注入 `PiiEncryptionService`：detail 路径 `decrypt(realName)`、`decrypt(idCardUrl)` 后返回；list 路径新增管理端专用查询（不解密 idCardUrl 或按需解密），不要复用脱敏版 pageVerifications。

### V2-3 [P2] /actuator/prometheus 匿名放行，Nginx 未隔离 /actuator — 运行指标公网可抓取

- 文件: C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\config\SecurityConfig.java
- 行号: L72-85
- 现有代码: ```java
"/actuator/health",
"/actuator/prometheus"
).permitAll()```
- 问题: application.yml 的 management.endpoints.web.exposure.include 确实包含 prometheus，该端点从此匿名可达。docker/nginx/nginx.conf 的 `/` location 会把 /actuator/** 原样反代到后端，无任何拦截（代码注释自己也承认"docker/nginx.conf 目前未隔离 /actuator 路径，生产建议在网络层限制"）。Prometheus 文本含 http_server_requests 的 URI/exception/status 标签、JVM/数据源指标，可被攻击者用于接口测绘与负载探测。放行本身是 R10-BUG-11 的既定目标，但配套网络限制未落地，属于修复配套缺失。
- 建议修复: 在 nginx 两个 server 块加 `location /actuator/ { deny all; }`（或仅 allow 内网网段）；或为 /actuator/prometheus 配置独立管理端口（management.server.port）不对外暴露。

### V2-4 [P2] WebSocket 会话注册的 check-then-act 竞态未闭合 — 重连窗口内可误删新连接注册并误标离线

- 文件: C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\ws\WebSocketSessionRegistry.java；C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\ws\RemindWebSocketHandler.java
- 行号: Registry L120-131（unregister）；RemindHandler L197/L230/L291、L109-110（computeIfAbsent）
- 现有代码: ```java
sessions.removeIf(s -> java.util.Objects.equals(s.getId(), session.getId()));
if (sessions.isEmpty()) {
    localSessions.remove(userId, sessions);   // 两参 remove
    redisTemplate.opsForSet().remove(ONLINE_USERS_KEY, userId);
    redisTemplate.delete(USER_INSTANCE_KEY + userId);
}```
- 问题: R10-BUG-8 用"两参条件 remove"防误删，但它只在 map 的 value 引用不同时才生效。此处 `register` 用 `computeIfAbsent(userId, k -> newKeySet())`——key 存在时**复用同一个 Set 实例**。时序：T1 unregister 执行 removeIf 后 Set 变空 → T2 新连接 register 的 computeIfAbsent 返回**同一 Set** 并 add 新 session → T1 执行 `remove(userId, sessions)`，因 map 中 value 与 sessions 引用相同而删除成功，且连带 `ONLINE_USERS_KEY` 移除、`user_instance:` 键删除。结果：用户实际在线却被标记离线，userSessions/localSessions 中的新连接 Set 从 map 脱离（后续提醒推送 sendRemind 查 map 落空），直到下次重连。RemindWebSocketHandler.afterConnectionClosed/handleTransportError/cleanupExpiredSessions 的 `userSessions.remove(userId, sessions)` 同理。窗口毫秒级但真实存在，ChatWebSocketHandler 的 sessionMap 因 put 总是新 SessionEntry 而免疫，仅 Set 复用路径受影响。
- 建议修复: register 中当 `computeIfAbsent` 返回的 Set 已被并发清空时用 `localSessions.replace`/synchronized 重建；或 unregister 在 remove 前后双重校验（如 `if (sessions.isEmpty()) { sessions.removeIf(...); if (sessions.isEmpty()) remove(...) }` 循环重试），最简单是 register 改为"拿到的 Set 若为空则 CAS 替换新 Set"。

### V2-5 [P2] POST /v1/wx/push 验签只支持明文模式 — 加密模式的 msg_signature（4 参数含 encrypt）必然校验失败，机审回调全丢

- 文件: C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\WeChatController.java
- 行号: L199-205、L241-247（verifyWxSignature）
- 现有代码: ```java
if (!verifyWxSignature(msgSignature != null ? msgSignature : signature, timestamp, nonce)) {
    log.warn("微信推送POST验签失败: ...");
    return "fail";
}```
- 问题: 注释称"兼容 msg_signature 与 signature 两种参数名"，但微信加密模式（消息加解密=安全/兼容模式）的 `msg_signature = sha1(sort(token, timestamp, nonce, encrypt))` 是 **4 参数**算法，且 body 为 AES 加密 XML；本实现把它当 3 参数 `sha1(sort(token,timestamp,nonce))` 校验，加密模式下验签永远失败、回调恒返回 "fail"（fail-closed 安全无虞，但 wxa_media_check 结果全部丢失，帖子卡在"审核中"，与该端点要修的 P0-5 图片机审目标直接冲突）。GET 验证口与明文 POST（signature 3 参数）的算法本身与微信官方一致。当前 application.yml 未配置 wechat.push.token 时同样恒 fail（已在注释中说明运维前提）。
- 建议修复: 若部署约定强制明文模式，删除 msg_signature 分支并在运维文档/启动校验中强制（防止误选加密模式后静默失效）；若需支持加密模式，body 中取 encrypt 参与四参数排序验签并做 AES-256-CBC(key=Base64Decode(EncodingAESKey)) 解密后再走现有 dispatch 逻辑。

### V2-6 [P2] AIController.rechargeToken 新增必填 targetUserId，但 admin 前端 API 封装未同步 — 管理端补单调用即 400

- 文件: C:\Users\Admin\Desktop\feige-campus\apps\admin\src\api\modules.ts；后端 C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AIController.java
- 行号: modules.ts L288-289；AIController L87-89/L105-110
- 现有代码: ```ts
rechargeToken: (amount: number, orderNum: string) =>
  request<void>({ url: '/v1/ai/token/recharge', method: 'POST', params: { amount, orderNum } }),```
- 问题: 后端修复（BUG-3 P1）把 targetUserId 设为必填 `@RequestParam`，前端封装（modules.ts）与契约测试（modules-all.spec.ts L183、modules-supplement2.spec.ts L44 仍断言两参数）均未同步，任何 UI/脚本按现有 aiApi 调用都会 400（MissingServletRequestParameter）。本轮 admin 提交（3e613af）恰好在本 diff 范围内却漏改此文件，"管理端补单能力不可达"的修复只完成后端一半。当前 views 中暂无页面调用，故降为 P2，但契约已断裂。
- 建议修复: `rechargeToken: (targetUserId: string, amount: number, orderNum: string) => ... params: { targetUserId, amount, orderNum }`，同步更新两处 spec。

### V2-7 [P2] sharding 规则从"从不命中"变为实际生效 — 存量单表数据在启用 sharding profile 后不可见，迁移前置条件缺失

- 文件: C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\resources\application-sharding.yml
- 行号: L26 起（spring.shardingsphere.rules.sharding.tables）
- 现有代码: ```yaml
bbs_content:
  actualDataNodes: ds_content.content_${0..15}
  tableStrategy:
    standard:
      shardingColumn: userId
      shardingAlgorithm:
        name: content_table_inline```
- 问题: 分片列名与实体 @TableField（bbs_content.userId / bbs_comment.contentId / bbs_chat.senderId / bbs_pay_record.userId / bbs_loginrecord.user_id）核对一致，HASH_MOD 修正正确。但修复注释自己写明"原规则逻辑表均无前缀，任何 SQL 都不会命中分片规则"——即旧 sharding 环境中所有数据都写在**物理单表** bbs_content/bbs_comment/... 中，而这些表名现在恰好是逻辑表名（actualDataNodes 只有 content_${0..15} 等分表）。规则一旦生效，`SELECT ... FROM bbs_content` 路由到 16 张空分表，存量单表数据全部"消失"（且同名物理表与规则表的元数据冲突风险取决于 ShardingSphere 版本）。V_sharding_001 只建空表，无任何存量数据迁移步骤/说明，属于修复引入的部署级数据可见性风险（当前 sharding 为可选 profile，未启用则不触发）。
- 建议修复: 在 V_sharding_001 或运维手册中补"启用前迁移"步骤（`INSERT INTO content_x SELECT ... FROM bbs_content` 按分片函数分发，或提供一次性 DataX/脚本），并在 README/交接文档标注启用 sharding profile 的强制前置条件。

---

统计: 共7个 (P0:0 P1:2 P2:5)

---

## 复查过但无问题的关键改动

| 改动 | 复查结论 |
|---|---|
| RsaUtils 双格式解密（OAEP-SHA256/MGF1-SHA256 显式参数 + PKCS1 回退） | 与实际客户端匹配：admin auth.ts 确用 JSEncrypt(PKCS1)、小程序 rsa.ts 用 WebCrypto OAEP-SHA256；显式 OAEPParameterSpec 修正 MGF1-SHA1 默认值问题正确；失败路径统一抛 SYSTEM_ERROR("解密失败")，回退仅由 BadPadding/IllegalBlockSize 触发；PKCS1 回退理论上有 Bleichenbacher oracle 面，但响应不可区分且接口有 @RateLimit，可接受 |
| ClientIpUtils（X-Real-IP 优先 + XFF 从右往左跳可信段） | nginx.conf 两个 server 的全部 HTTP location 均覆盖设置 `X-Real-IP $remote_addr`，前提成立；XFF 最右解析防伪造正确。api server 的 `/ws/` location 未设 X-Real-IP，但已核实 JwtHandshakeInterceptor 不取客户端 IP，无实际影响 |
| ErrorCode 40901 + GlobalExceptionHandler 改用 e.getErrorCode() | fromCode 线性扫描现唯一命中 CONCURRENT_UPDATE_FAILED；HTTP_STATUS_MAP 补 40901→409 保持语义；resolveI18nMessage 新逻辑对 null/未知 code/自定义 message 分支与旧行为等价；admin page-builder usePageEditor 的 `code===409` 判断失效但有 `/冲突|conflict|concurrent/i` message 正则兜底，功能不回归 |
| TotpUtils setIfAbsent 原子占位 + TTL 90s | SET NX EX 消除 check-then-act 竞态；90s = 2 step + 1 step 余量，自占位时刻覆盖 ±1 窗口整个剩余接受期，推导正确 |
| CommonApiController 配置键白名单 | 与小程序实际调用键（QRCodeConfig/textPageList/welfareList/maintenance/privacy*/minor_*）逐一核对，无遗漏合法键；敏感键（mini_app_config/aiApiKey/offline_verification_code 等）单键读取也走 403 |
| WeChatController GET echostr 验证 | sha1(sort(token,timestamp,nonce)) 与微信官方一致；Token 未配置时 fail-closed |
| SecurityConfig/WebSocketConfig matchesProfiles("prod") | 与 PaymentCallbackIpFilter/ProductionSecurityValidator 判定口径一致，修复 prod,sharding 多 profile 失效正确 |
| RabbitMQConfig（aiListenerContainerFactory + customizer 兜底 + 移除 x-message-ttl + confirm/return） | AIContentModerationService 已显式 `containerFactory="aiListenerContainerFactory"`；customizer 仅对 AI 队列改 AUTO，其余手动 ACK 消费者不受影响；publisher-confirm-type/mandatory 与 yml 对齐；payment 队列参数变更需删队列重建（注释已注明维护窗口） |
| CacheConfig（JavaTimeModule + activateDefaultTyping NON_FINAL/@class + NullValue 注册） | 与 GenericJackson2JsonRedisSerializer 默认构造行为逐项对齐；旧缓存（不含 LocalDateTime，格式同为 @class）可读回，无序列化断层 |
| PaymentCallbackIpFilter 配置键 | yml `payment.callback.allowed-ips` 与 @Value("${payment.callback.allowed-ips:}") 一致，环境变量名不变 |
| Flyway V32 / U32 | 全部 ALTER 走 information_schema 检查 + PREPARE/EXECUTE 幂等；bbs_reward 列与 Reward.java 实体逐列一致（snake_case+deleted 逻辑删）；bbs_signupinfo 列与 SignUpInfo.java camelCase 一致；bbs_announcement.imageUrl 与实体 @TableField("imageUrl") 一致；uk 重复数据退化普通索引策略自洽，软删冲突已在文末声明待决策 |
| MybatisPlusConfig IGNORE_TABLES 追加 bbs_announcement/bbs_adv | bbs_announcement 列名确为 camelCase（拦截器注入 school_id 会 SQL 报错），排除正确；bbs_adv 真实动机是支持 school_id=0 全局广告（Service 已手动过滤，getAdvList 核实）；注释中"bbs_adv 列名不存在"说法不准确（school_id 列实际存在），仅注释瑕疵 |
| AdminAdvertisementController applyDto 收口 | 与 adminCreateAdv 的 null 默认值处理配套生效；imageUrls/imageUrl/sort/state 均为实体别名 setter，已核实映射正确 |
| AdminCommentController CAS + commentNum/childrenNum 同步 | 幂等短路 + eq(prevState) CAS + GREATEST 防负数，与 CommentServiceImpl 口径一致；updateChildrenNum 方法存在 |
| InformController ContentState.TAKEN_DOWN | 枚举权威语义 TAKEN_DOWN=3（原硬编码 2 实为 PENDING_REVIEW），属纠错性修复 |
| ContentEnhancedController（forward 限流+长度兜底、topics/by-name 只读化） | 无副作用读取、超长截断与发布口一致 |
| UserController 认证 state 语义/徽章 isVerified | 与 UserSchoolServiceImpl（0 待审/1 通过/2 拒绝）及 reviewVerification 口径一致，被拒用户可重新提交；submitVerification 对 state=2 已放行 |
| AuxiliaryController 投票归属校验 | getContentDetail 为无刷量内部读取；ADMIN 角色判定与项目 hasRole('ADMIN') 一致 |
| TaskOrderController JWT schoolId 覆盖 | 登录接口，匿名时保持旧行为，登录后强制本校 |
| RagController datasets ADMIN 化 + chat/stream 扣 2 积分 + 限流 | 已核实小程序/admin 均无页面调用 datasets，无 UI 回归；consumeToken 先扣与 AIController 口径一致 |
| AuthController（adminLogin userState/userType NPE 防护、登录记录、短信限频真实 IP） | userState=1(禁言) 允许登录符合口径；recordLogin 自捕获异常不影响主流程 |
| WebSocketSessionRegistry TTL 滚动（user_instance 7d、unread/offline EXPIRE） | Lua 内 EXPIRE 原子补齐；降级分支同样覆盖 |
| ChatWebSocketHandler 并发包装/心跳两参 remove | ConcurrentWebSocketSessionDecorator 统一出入表，回退裸 session 的路径安全；心跳/清理按 entry 条件删除对重连保护正确（put 总是新 entry） |
| V_sharding_001 bbs_loginrecord | LIKE 源表修正与 LoginRecord @TableName("bbs_loginrecord") 一致 |
| i18n messages 4 语言新增键 | 与 ErrorCode 90001-90008/100001-100006 的 messageKey 逐一对应 |
