# R10 — feige-web 基础设施安全审查报告

范围：`server/feige-web/src/main/java/com/feige/web` 下除 controller/vo 外全部 Java（config/ dto/ security/ service/ util/ ws/），`server/feige-web/src/main/resources` 配置文件，`server/feige-web/pom.xml`。
审查方式：逐文件完整阅读 + 跨模块交叉验证（feige-common 的 ClientIpUtils/JwtUtils/CommonConstants、feige-service 的 MQ 消费者/被缓存实体、docker/nginx.conf、docker-compose、.env.example）。

**结论：共 12 个确认 bug — P0 ×1，P1 ×5，P2 ×6。**

---

### BUG-1 [P0] 全局 RabbitMQ 手动 ACK 工厂导致 AI 审核队列约 20 条消息后永久停摆（内容审核被静默绕过）

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/config/RabbitMQConfig.java:143-156`
  - 交叉验证：`server/feige-service/src/main/java/com/feige/service/ai/AIContentModerationService.java:47-49`
  - `server/feige-web/src/main/resources/application.yml:86-99`
- 现有代码（RabbitMQConfig）：
  ```java
  @Bean
  public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(...) {
      ...
      factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);   // 全局手动 ACK
      factory.setPrefetchCount(10);
      factory.setConcurrentConsumers(2);
      factory.setDefaultRequeueRejected(false);
      return factory;
  }
  ```
  而消费 AI 审核队列的监听方法不接收 Channel、从不 basicAck：
  ```java
  @RabbitListener(queues = "feige.ai.content.moderation.queue")
  public void moderateContent(ContentModerationTask task) { ... }   // 无 Channel 参数，无 ack
  ```
- 问题（机制+触发条件+后果）：
  1. 该 bean 名为 `rabbitListenerContainerFactory`，覆盖 Boot 自动配置，成为**所有** `@RabbitListener` 的默认工厂（全仓库仅此一个 factory bean，已 grep 验证）。
  2. MANUAL 模式下容器不会自动 ACK。`PaymentCallbackConsumer`/`EsIndexConsumer`/`NotificationConsumer`/`DeadLetterConsumer` 都按模板手动 `basicAck/basicNack`（已逐一核对），唯独 `AIContentModerationService.moderateContent` **成功处理也不 ACK**。
  3. 触发条件：发帖后 `ContentServiceImpl:200-208` 投递 `feige.ai.moderation.content` 消息（绑定 `feige.ai.moderation.#` → `feige.ai.content.moderation.queue`）。
  4. 后果：未 ACK 消息堆积，达到 prefetch(10) × 并发消费者(2) = **20 条未 ACK 后 broker 停止投递，审核队列永久卡死**（消息既不进死信也无异常告警，重启后处理 20 条再次卡死）。`contentState` 默认 0=正常（V1__baseline.sql:133），审核通过分支负责保持 0，REJECTED 分支才下架——队列停摆意味着**所有新帖未经 AI 审核直接上线**（审核合规被静默绕过）+ 审核功能整体失效。
  5. 附带问题：application.yml:91-96 的 `listener.simple.retry`（max-attempts=3）因自定义 factory 接管而**全部失效**（该 factory 未配置重试拦截器），注释"消费失败重试: 最多3次"与实际不符；`defaultRequeueRejected=false` 使一次失败即进死信，无重试。
- 修复：
  - 方案 A（推荐）：为 AI 监听器单独提供自动 ACK 工厂，并在注解上指定：
    ```java
    @Bean
    public SimpleRabbitListenerContainerFactory aiListenerContainerFactory(
            ConnectionFactory cf, MessageConverter converter) {
        SimpleRabbitListenerContainerFactory f = new SimpleRabbitListenerContainerFactory();
        f.setConnectionFactory(cf);
        f.setMessageConverter(converter);
        f.setAcknowledgeMode(AcknowledgeMode.AUTO);   // 异常自动 nack→死信
        f.setDefaultRequeueRejected(false);
        f.setPrefetchCount(10);
        return f;
    }
    ```
    ```java
    @RabbitListener(queues = "feige.ai.content.moderation.queue", containerFactory = "aiListenerContainerFactory")
    ```
  - 方案 B：给 `moderateContent` 增加 `Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long tag` 参数，成功 `basicAck`、异常 `clearMark + basicNack(requeue=false)`，与 PaymentCallbackConsumer 模板一致。

---

### BUG-2 [P1] Redis 缓存序列化器缺 JavaTimeModule — plateList/schoolList/schoolSearch/pay_config 首次缓存写入即抛 SerializationException（接口 500）

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/config/CacheConfig.java:40-42`
  - 交叉验证：`feige-service/.../PlateServiceImpl.java:61-63`、`Plate.java:57,60`、`SchoolServiceImpl.java:29-34,43-49`、`School.java:37`、`PayConfig.java:71,74`
- 现有代码：
  ```java
  GenericJackson2JsonRedisSerializer jsonSerializer = new GenericJackson2JsonRedisSerializer();
  template.setValueSerializer(jsonSerializer);
  ```
- 问题：`GenericJackson2JsonRedisSerializer` 内部自建 ObjectMapper，**不注册 JavaTimeModule、也不调用 findAndRegisterModules()**（Jackson 2.12+ 对 java.time 类型缺模块时直接抛 `InvalidDefinitionException: Java 8 date/time type java.time.LocalDateTime not supported by default`）。已核实被 `@Cacheable` 缓存的返回值均含 `LocalDateTime` 字段：`getPlateList` 返回 `List<Plate>`（createTime/updateTime）、`getSchoolList`/`searchSchool` 返回 `List<School>`（createTime）、`pay_config` 缓存 `PayConfig`（createTime/updateTime）。触发条件：任一 cache key 未命中 → 方法成功后执行 cache put → 序列化抛异常向上传播（未配置 CacheErrorHandler，异常不会被吞）→ 接口 500，缓存功能整体不可用（且永不命中）。项目无任何 `RedisCacheConfiguration` 序列化定制可规避此问题。
- 修复：
  ```java
  ObjectMapper om = new ObjectMapper();
  om.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
  om.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  om.activateDefaultTyping(om.getPolymorphicTypeValidator(),
          ObjectMapper.DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY);
  GenericJackson2JsonRedisSerializer jsonSerializer = new GenericJackson2JsonRedisSerializer(om);
  ```
  （或统一用 `Jackson2JsonRedisSerializer` + Boot 主 ObjectMapper。）

---

### BUG-3 [P1] ClientIpUtils 取 X-Forwarded-For 第一个值 — 伪造请求头即可绕过 IP 限流与支付回调 IP 白名单

- 文件：
  - `server/feige-common/src/main/java/com/feige/common/utils/ClientIpUtils.java:82-89`（被范围内组件使用）
  - 使用方：`security/RateLimitAspect.java:122-131`、`security/PaymentCallbackIpFilter.java:65-72`、`security/RequestLoggingFilter.java`
  - 交叉验证：`docker/nginx/nginx.conf:120,132,145,158` 均为 `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`
- 现有代码：
  ```java
  if (isTrustedProxy(remoteAddr)) {
      String ip = request.getHeader("X-Forwarded-For");
      if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
          if (ip.contains(",")) { ip = ip.split(",")[0].trim(); }   // ← 取第一个（最左侧）
          return ip;
      }
  ```
- 问题（机制+触发条件+后果）：nginx 的 `$proxy_add_x_forwarded_for` 是**追加**模式：攻击者自带 `X-Forwarded-For: 1.2.3.4` 时，后端收到 `1.2.3.4, <真实IP>`，而代码取第一个 → 返回攻击者任意伪造的 IP。生产流量恰好全部经过可信网段的 nginx（docker-compose 架构），触发条件仅一个请求头。后果：
  1. `RateLimitAspect` 所有 `key="ip"` 的限流全部失效——`admin-login`(5/60s)、`2fa-verify`(5/60s)、`wx-login`、`phone-login` 暴力破解防护可被轮换伪造 IP 绕过；`sms-send`(5/60s) 被绕过 → 短信轰炸/短信费用攻击。
  2. `PaymentCallbackIpFilter` 白名单：伪造 XFF 为微信回调 IP 段即可通过白名单（仍有验签兜底，属纵深防御失效）。
  3. `RequestLoggingFilter` 日志 IP 可伪造（溯源失真）。
- 修复：信任链只有一跳 nginx 时应取**最右侧非可信 IP**（最后一个 XFF 条目），或直接优先使用 nginx 覆写、不可伪造的 `X-Real-IP`（`proxy_set_header X-Real-IP $remote_addr` 为覆写语义）：
  ```java
  if (isTrustedProxy(remoteAddr)) {
      String xff = request.getHeader("X-Forwarded-For");
      if (StringUtils.hasText(xff) && !"unknown".equalsIgnoreCase(xff)) {
          String[] parts = xff.split(",");
          return parts[parts.length - 1].trim();   // 最右侧 = 本可信代理追加的真实来源
      }
      String realIp = request.getHeader("X-Real-IP");
      ...
  }
  ```

---

### BUG-4 [P1] 支付回调 IP 白名单属性名不匹配（allowed-ips vs ip-whitelist）— 按项目文档配置则白名单永不生效，且生产环境无法启动

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/security/PaymentCallbackIpFilter.java:33`
  - `server/feige-web/src/main/resources/application.yml:210`
  - 交叉验证：`.env.example:108`、`docker-compose.yml`
- 现有代码：
  ```java
  @Value("${payment.callback.allowed-ips:}")     // 过滤器读取的 key
  private String allowedIpsStr;
  ```
  ```yaml
  payment:
    callback:
      ip-whitelist: ${PAYMENT_CALLBACK_IP_WHITELIST:}   # yml 实际提供的 key
  ```
- 问题（机制+触发条件+后果）：代码读取 `payment.callback.allowed-ips`，全仓库唯一写入方是 `payment.callback.ip-whitelist`（env `PAYMENT_CALLBACK_IP_WHITELIST`，正是 `.env.example` 与 yml 注释"BUG-P2-49修复"指引运维配置的变量）。两者互不相通：
  1. 按文档配置 `PAYMENT_CALLBACK_IP_WHITELIST` 后，过滤器读到的仍是空 → `getAllowedIps().isEmpty()` → **白名单在所有环境静默失效**（回调接受任意 IP）。
  2. 反过来，`init()`（116-127 行）在 prod profile 下发现空配置会 `throw IllegalStateException` 阻断启动——即运维按 .env.example 配置后生产环境**起不来**；除非有人碰巧使用未被文档记载的 `PAYMENT_CALLBACK_ALLOWED_IPS`。
- 修复：统一属性名——将 `application.yml:210` 改为 `allowed-ips: ${PAYMENT_CALLBACK_IP_WHITELIST:}`（保留 env 变量名不变，运维无感），或把 `@Value` 改为 `${payment.callback.ip-whitelist:}`。

---

### BUG-5 [P1] WebSocketSessionRegistry.register/unregister 无任何调用方 — 事件实时推送全链路失效，通知永远只能离线缓冲

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/ws/WebSocketSessionRegistry.java:90-119`（register/unregister 全仓库 main 代码 0 调用，已 grep 验证）
  - `server/feige-web/src/main/java/com/feige/web/ws/WebSocketEventListener.java:110-126`
  - `server/feige-web/src/main/java/com/feige/web/ws/WebSocketPushService.java:35-69,115-133`
  - `server/feige-web/src/main/java/com/feige/web/ws/RemindWebSocketHandler.java:86-94`
  - `server/feige-web/src/main/java/com/feige/web/ws/NotificationEventService.java:56-65`
- 现有代码（EventListener.pushToUser）：
  ```java
  WebSocketSession session = sessionRegistry.getLocalSession(userId);
  if (session != null && session.isOpen()) { session.sendMessage(...); }
  else { sessionRegistry.bufferOfflineMessage(userId, json); }   // 永远走这里
  ```
- 问题（机制+触发条件+后果）：
  1. 两个 WS Handler（Chat/Remind）各自维护私有 session Map，从不调用 `sessionRegistry.register()` → `localSessions` 永远为空。
  2. 触发条件：任何支付完成/内容发布/跑腿订单/用户注册事件（WebSocketEventListener 4 个监听器）或 `NotificationEventService.publishNotification`（点赞/评论通知）推送。
  3. 后果：`getLocalSession` 恒为 null → **用户在线也判定为离线**，所有事件推送静默转入 Redis 离线缓冲，实时性完全丧失；`isUserOnline`（基于 Redis `feige:ws:online_users`，仅 register 写入）恒 false；`RemindWebSocketHandler.afterConnectionEstablished` 调用的 `deliverOfflineMessages(userId)`（registry 版本）先 drain 再因 session 为 null 原**样重新缓冲**——提醒通道的重连补偿是空转（消息只积压在 `feige:ws:offline_messages:*`，仅当用户连接 `/ws/chat` 时才被聊天通道顺带 drain）。
  4. `NotificationEventService:65` 向 `feige:notifications` 频道 `convertAndSend`，但全仓库**无任何订阅者**（grep 无 MessageListenerContainer）→ 多实例广播同样是死代码。
- 修复：在两个 Handler 的 `afterConnectionEstablished/afterConnectionClosed` 中调用 `sessionRegistry.register(userId, session)/unregister(userId, session)`（与 handler 私有 Map 同步维护）；或废弃 registry 的 localSessions，让 `pushToUser` 委托给两个 Handler 的在线判定。同时为 `feige:notifications` 补一个 `RedisMessageListenerContainer` 订阅者，或删除该死代码发布。

---

### BUG-6 [P1] WebSocket 跨线程 sendMessage 无并发保护 — 同一 session 并发写导致 IllegalStateException，连接被误杀、消息丢失

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/ws/ChatWebSocketHandler.java:262-263,286-298,341-354,387-408`
  - `server/feige-web/src/main/java/com/feige/web/ws/WebSocketPushService.java:38-46,161-184`
  - `server/feige-web/src/main/java/com/feige/web/ws/RemindWebSocketHandler.java:202-230`
- 现有代码（心跳线程与业务线程并发写同一 session）：
  ```java
  @Scheduled(fixedRate = 30000)
  public void sendHeartbeat() { ... se.session.sendMessage(heartbeat); ... }
  // handleTextMessage 的 sender 线程：receiverEntry.session.sendMessage(new TextMessage(msgJson));
  ```
- 问题（机制+触发条件+后果）：Tomcat 原生 `WebSocketSession` 非线程安全，一次发送进行中（`TEXT_FULL_WRITING`）时另一线程再 `sendMessage` 抛 `IllegalStateException`。同一 session 存在至少 3 类并发写方：① 心跳定时线程；② 其他用户的消息发送线程（聊天给同一接收者推消息）；③ Spring 异步事件线程经 `WebSocketPushService`/`RemindWebSocketHandler.sendRemind` 推送。触发条件：任一时刻两个线程向同一用户推送（高并发聊天、支付通知与聊天消息同时到达即触发）。后果：发送失败 → 心跳路径把活跃连接误移除、sendRemind 路径把已发送判定为离线并重复缓冲（离线消息重复投递），最坏情况帧交错损坏。这正是 Spring 提供 `ConcurrentWebSocketSessionDecorator` 的标准场景。
- 修复：在 `afterConnectionEstablished` 入 map 前包装：
  ```java
  session = new ConcurrentWebSocketSessionDecorator(session, 5000, 256 * 1024);
  sessionMap.put(userId, new SessionEntry(session, System.currentTimeMillis()));
  ```
  （Remind/Push 两条路径同理。）

---

### BUG-7 [P2] "prod".equals(profile) 判断在多 profile 生产部署（prod,sharding）下失效 — 生产 CORS/WS 白名单放开 localhost

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/config/SecurityConfig.java:140,147-152`
  - `server/feige-web/src/main/java/com/feige/web/config/WebSocketConfig.java:61-65`
  - 交叉验证：`application.yml:23-25` 与 `application-sharding.yml:4` 明确文档化 `SPRING_PROFILES_ACTIVE=prod,sharding`；`ProductionSecurityValidator.java:56` 用的是正确的 `env.matchesProfiles("prod")`
- 现有代码：
  ```java
  @Value("${spring.profiles.active:dev}")
  private String activeProfile;
  boolean isProd = "prod".equals(activeProfile);   // "prod,sharding" → false
  ```
- 问题：触发条件为生产启用分库分表（项目自身注释推荐的模式 `prod,sharding`）。此时 `isProd=false` → CORS `allowedOriginPatterns` 与 WebSocket 握手 origin 白名单追加 `http://localhost:*`、`http://127.0.0.1:*`（且 `setAllowCredentials(true)`），生产环境安全基线静默降级（实际可利用性有限，故 P2；对比 PaymentCallbackIpFilter 用 `getActiveProfiles()` 数组判断是正确的）。另注意 `SPRING_PROFILES_ACTIVE` 未设置时该属性为空串，`:dev` 兜底不生效（行为等同 dev，属同一模式的边缘）。
- 修复：注入 `Environment` 并统一使用 `env.matchesProfiles("prod")`（与 ProductionSecurityValidator/PaymentCallbackIpFilter 一致），删除 `"prod".equals(...)` 字符串比较。

---

### BUG-8 [P2] 心跳/清理任务对注册表的非条件移除与用户重连竞态 — 新连接被误移出注册表

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/ws/ChatWebSocketHandler.java:392-407,414-435`
  - `server/feige-web/src/main/java/com/feige/web/ws/RemindWebSocketHandler.java:139-153,265-312`
- 现有代码：
  ```java
  // sendHeartbeat / cleanupExpiredSessions（Chat）
  toRemove.add(entry.getKey());        // 依据旧 entry 判定
  ...
  toRemove.forEach(sessionMap::remove); // 无条件按 key 移除
  // Remind afterConnectionClosed / cleanup：
  if (sessions.isEmpty()) { userSessions.remove(userId); }  // check-then-act
  ```
- 问题（机制+触发条件+后果）：迭代时捕获的是旧 entry；在"收集 toRemove"与"批量 remove"之间（以及 Remind 的 `isEmpty()` 判断与 `remove(userId)` 之间），用户可能已重连并 `put` 了新 entry。`sessionMap.remove(userId)` 会把**新连接**从注册表删掉（新 session 仍 open 但不可达：收不到推送、心跳与清理不再覆盖它，直到容器 5 分钟空闲超时关闭）；`afterConnectionClosed` 对新 session 因 map 中无 entry 也无法清理。Remind 的 `computeIfAbsent(...).add(session)` + `userSessions.remove(userId)` 竞态同理可使含新 session 的 Set 整体成为孤儿。触发条件：断线重连恰与 30s/60s 定时任务窗口重叠（弱网高频重连场景下并非罕见）。对比：`afterConnectionClosed`（Chat:373-376）已正确使用 `entry.session == session` 条件，定时任务漏掉了同样保护。
- 修复：改为条件移除：`sessionMap.remove(userId, entry.getValue())`（ConcurrentHashMap 两参 remove）；Remind 处改为 `userSessions.remove(userId, sessions)`，避免"清空即整键删除"的 check-then-act。

---

### BUG-9 [P2] WS recall 协议只推送不落库 — 撤回无持久化、离线接收者收不到、发送者无回执

- 文件：`server/feige-web/src/main/java/com/feige/web/ws/ChatWebSocketHandler.java:304-355`
- 现有代码：校验 sender/receiver 一致后仅：
  ```java
  receiverEntry.session.sendMessage(new TextMessage(recallMsg));  // 仅在线接收者
  ```
- 问题：全仓库无任何 recall 相关 DB 更新（ChatController 等也没有撤回接口，已 grep 验证）。触发条件：接收者离线时发送 `{"type":"recall"}`。后果：① 撤回不产生任何持久化状态（`bbs_chat` 中消息原样保留），接收者重新登录/拉取历史后消息"复活"；② 接收者离线时撤回通知被直接丢弃（不走 `bufferOffline`）；③ 发送者无成功/失败回执，UI 状态不一致。机制上该协议是半成品。
- 修复：撤回时落库（如 `chatService.update().set("messageState", RECALLED)` 或标记删除），持久化成功后再推送（离线时走 `webSocketPushService.bufferOffline(receiverId, recallJson)`），并给发送者回 ack。

---

### BUG-10 [P2] 多个 Redis 键无 TTL 且无限增长（已读集合 / 未读计数）

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/ws/RemindWebSocketHandler.java:128`
  - `server/feige-web/src/main/java/com/feige/web/ws/WebSocketSessionRegistry.java:74-83,151-173`
- 现有代码：
  ```java
  redisTemplate.opsForSet().add("feige:remind:read:" + userId, remindId);  // 无 TTL，永不清理
  // BUFFER_OFFLINE_LUA: redis.call('INCR', KEYS[2])  // feige:ws:unread_count:{userId} 无 EXPIRE
  ```
- 问题：① `feige:remind:read:{userId}` 为 Set，用户每标记一条已读就永久累积一个 remindId，无淘汰，长期运行内存无界增长（每用户 O(全部已读提醒数)）；② `feige:ws:unread_count:{userId}` 由 Lua `INCR` 创建、无过期，只有用户再次连接 drain 时才删除——流失用户的计数键永久驻留。触发条件：长期运行的生产实例。后果：Redis 内存慢性泄漏。
- 修复：① 已读 Set 改为记录"已读时间游标"或设置滚动 TTL（如每次 add 后 `expire(key, 30, DAYS)`）；② Lua 脚本对 unreadKey 增加 `redis.call('EXPIRE', KEYS[2], 604800)`。

---

### BUG-11 [P2] Actuator 暴露 prometheus/metrics/info/scheduledtasks 但安全链仅放行 health — 监控抓取必然 401

- 文件：
  - `server/feige-web/src/main/resources/application.yml:175-188`
  - `server/feige-web/src/main/java/com/feige/web/config/SecurityConfig.java:70-77`
- 现有配置：
  ```yaml
  management.endpoints.web.exposure.include: health, info, metrics, prometheus, scheduledtasks
  ```
  ```java
  .requestMatchers(..., "/actuator/health").permitAll()
  ```
- 问题：除 `/actuator/health` 外的 actuator 路径落入 `anyRequest().access(publicApiAuthorizationManager)`，Controller 上不可能标 `@PublicApi` → 全部要求 JWT 认证。Prometheus 抓取器无法携带业务 JWT（项目也无服务账号/机器间鉴权机制），`/actuator/prometheus`、`/actuator/metrics`、`/actuator/scheduledtasks` 抓取恒 401 —— application.yml 注释声称"新增 prometheus 端点供 Prometheus 抓取"的目标实际无法达成。触发条件：任何监控接入。后果：可观测性（含 scheduledtasks 巡检）静默缺失。
- 修复：三选一——① 内网网段放行：对 `/actuator/prometheus` 等增加仅限内网 IP 的过滤器/`requestMatchers(...).access(...)` 判断；② 为抓取配置独立 Token（自定义过滤器校验 `Authorization: Bearer <METRICS_TOKEN>`）；③ 仅放行 `/actuator/prometheus` 且用 nginx 限制外部访问（`docker/nginx` 已隔离 /actuator 时可接受，但应用层目前并未区分）。

---

### BUG-12 [P2] RabbitTemplate confirm/returns 回调是死代码 — 未启用 publisher-confirm-type/mandatory，broker 侧消息丢失无感知

- 文件：
  - `server/feige-web/src/main/java/com/feige/web/config/RabbitMQConfig.java:57-72`
  - `server/feige-web/src/main/resources/application.yml:77-84`
- 现有代码：
  ```java
  template.setConfirmCallback((correlationData, ack, cause) -> { if (!ack) log.error(...); });
  template.setReturnsCallback(returned -> log.error("RabbitMQ 消息路由失败: {}", ...));
  ```
  yml 侧 `spring.rabbitmq` 只有 host/port/credential/listener 配置，**没有** `publisher-confirm-type: correlated` 与 `publisher-returns: true`（也未 `setMandatory(true)`）。
- 问题：未开启 publisher confirms 时 `setConfirmCallback` 从不回调（Spring AMQP 启动时仅打一条 "PublisherConfirmType not set" 级别日志），未开启 mandatory/returns 时 `setReturnsCallback` 也不生效。触发条件：RabbitMQ broker 侧丢消息（内存告警逐出、路由失败等）。后果：注释声称的"消息发布确认"并不存在，支付回调/ES 同步等异步链路消息丢失完全静默，与类头"消息可靠性"设计意图不符。
- 修复：
  ```yaml
  spring:
    rabbitmq:
      publisher-confirm-type: correlated
      publisher-returns: true
      template:
        mandatory: true
  ```
  并对 nack 的 confirm 回调补充告警/补偿逻辑（当前仅 log.error，丢失后无人处理）。

---

## 已排除的疑似项（经核实不构成 bug）

- `RateLimitAspect` 默认 `name="default"` 可能导致 key 冲突 — 实际全部调用点均显式传唯一 name（已枚举核对），未触发。
- `JwtAuthenticationFilter` 同时作为 @Component Filter 与安全链过滤器双重注册 — Boot 层注册在安全链之后，`OncePerRequestFilter` 已过滤标志防重入，行为正确（fail-closed：verify 异常不设置认证，anyRequest 拒绝）。
- JWT 过期/验签：`JwtUtils.verify` 校验签名+exp+nbf+issuer+audience+subject，异常路径正确拒绝。
- `MdcRequestFilter` 回显 `X-Request-Id` 响应头 — 值已经 Tomcat 解析，无法注入 CRLF，非漏洞。
- WebSocket 握手鉴权（JwtHandshakeInterceptor + `/ws/**` authenticated()）验证完整，含黑名单校验。
- `ProductionSecurityValidator`、`PaymentCallbackIpFilter.init` 的 prod 判定使用 profiles 数组/`matchesProfiles`，正确。

## 已覆盖文件清单

**feige-web/src/main/java（除 controller/vo 外全部 50 个）：**
- config/（13）：AIMqConfig、AsyncConfig、CacheConfig、CompositeHealthIndicator、ElasticsearchConfig、MybatisPlusConfig、OpenAPIConfig、OssConfig、PageSizeLimitInterceptor、ProductionSecurityValidator、RabbitMQConfig、SecurityConfig、ShardingFlywayConfig、WebSocketConfig
- security/（12）：ApiVersion、JwtAuthenticationEntryPoint、JwtAuthenticationFilter、JwtBlacklistService、JwtHandshakeInterceptor、MdcRequestFilter、PaymentCallbackIpFilter、PublicApi、PublicApiAuthorizationManager、RateLimit、RateLimitAspect、RequestLoggingFilter
- ws/（8）：ChatWebSocketHandler、NotificationEventService、RemindWebSocketHandler、WebSocketEventListener、WebSocketHealthIndicator、WebSocketMessage、WebSocketPushService、WebSocketSessionRegistry、WsInputValidator
- service/（4）：AdminDashboardService、AdminDashboardServiceImpl、AlertService、AlertServiceImpl
- dto/（12）：ActivityCreateDTO、ChatSendDTO、CourseTableCreateDTO、ErrandPublishDTO、PartyCreateDTO、RewardCreateDTO、SecondHandChatSendDTO、SecondhandPublishDTO、TaskOrderCreateDTO、content/CommentPublishDTO、content/ContentPublishDTO
- util/（1）：RequestAttributes
- 入口（1）：com/feige/FeigeApplication.java

**resources（5）：** application.yml、application-test.yml、application-sharding.yml、logback-spring.xml、db/migration（确认 V1 contentState 默认值，迁移脚本本体不在本报告缺陷范围）

**构建（1）：** server/feige-web/pom.xml

**交叉验证涉及的外部文件：** feige-common（ClientIpUtils、JwtUtils、CommonConstants）、feige-service/mq（PaymentCallbackConsumer、EsIndexConsumer、NotificationConsumer、DeadLetterConsumer、MessageProducer）、feige-service/ai/AIContentModerationService、feige-service Plate/School/PayConfig 实体与 PlateServiceImpl/SchoolServiceImpl、docker/nginx/nginx.conf、docker-compose.yml、.env.example。
