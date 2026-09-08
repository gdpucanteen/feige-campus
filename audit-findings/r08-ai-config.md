# R08 审查报告 — AI 领域 / AI 服务 / 模板 / 配置 / DTO

- 审查日期: 2026-09-08
- 范围: `server/feige-service/src/main/java/com/feige/service` 下 `domain/ai`(20), `ai`(9), `templates`(6), `config`(10), `dto`(1)，共 46 个 Java 文件；以及 `server/feige-service/src/main/resources`（3 个模板文件 + application.yml + Flyway schema 交叉验证）。
- 方法: 逐文件完整 Read，逐行分析；对每条候选 bug 均通过调用方、DB schema（V1/V4 migration）、依赖 jar（micrometer-registry-prometheus 1.15.12、wechatpay-java 0.2.15 反编译验证）、Coze 官方文档做了二次确认。

---

### BUG-1 [P0] AITokenMapper 的 SQL 表名/列名与真实 schema 完全不符 — AI 积分扣减/充值/统计全部 SQL 报错

- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/domain/ai/mapper/AITokenMapper.java:14-28`
  - `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/AITokenServiceImpl.java:146-168`（getStats）
  - schema 对照: `server/feige-web/src/main/resources/db/migration/V1__baseline.sql:430-440`
- 现有代码:
  ```java
  @Update("UPDATE ai_token SET token_num = token_num - #{amount}, " +
          "total_consume = total_consume + #{amount}, " +
          "update_time = NOW() " +
          "WHERE user_id = #{userId} AND token_num >= #{amount}")
  int consumeToken(@Param("userId") String userId, @Param("amount") int amount);
  ```
  实体: `@TableName("bbs_ai_token")`、`@TableField("userId")`、`@TableField("tokenNum")`、`@TableField("totalRecharge")`；getStats: `select("IFNULL(SUM(total_recharge),0) as total_recharge")` 等。
- 问题: V1__baseline.sql 中真实表为 `bbs_ai_token`，列名为驼峰 `userId`/`tokenNum`/`totalRecharge`/`totalConsume`（实体注解与之一致）。全部迁移脚本（V1~V31、docker 初始化、V20 同步脚本）中均不存在 `ai_token` 表，也无任何 snake_case 列。因此：
  - `consumeToken`/`rechargeToken` 每次执行都抛 `BadSqlGrammarException`（Table 'ai_token' doesn't exist）。
  - 触发条件: 调用 `AIController.aiSearch`（:123 扣 1 分）、`AIController.aiChatStream`（:198 扣 2 分）、管理员充值 `AIController.rechargeToken`（:103）——AI 搜索与 AI 聊天两个接口 100% 抛 500，充值失败。
  - `getStats` 的 `SUM(total_recharge)` 等对真实列 `totalRecharge` 是 Unknown column，异常被 catch 后永远返回 `{"error":"统计数据获取失败"}`（Admin 监控统计功能失效）。
- 修复: 将 mapper SQL 与 getStats 改为与 schema 一致（表 `bbs_ai_token`、驼峰列名）:
  ```java
  @Update("UPDATE bbs_ai_token SET tokenNum = tokenNum - #{amount}, " +
          "totalConsume = totalConsume + #{amount}, " +
          "updateTime = NOW() " +
          "WHERE userId = #{userId} AND tokenNum >= #{amount}")
  int consumeToken(...);
  ```
  （建议同步给该表增加自动化测试覆盖；本 bug 与 BUG-2/BUG-4 叠加导致 AI 模块当前完全不可用。）

### BUG-2 [P0] CozeServiceImpl.chatStream 从 data JSON 中读取 event 字段 — Coze v3 事件名在 SSE `event:` 行，增量内容永远不会被转发

- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/CozeServiceImpl.java:123-142`
- 现有代码:
  ```java
  while ((line = reader.readLine()) != null) {
      if (line.startsWith("data:")) {
          ...
          JsonNode node = objectMapper.readTree(data);
          String event = node.path("event").asText();   // ← 永远为 ""
          if ("conversation.message.delta".equals(event)) {
              String delta = node.path("data").path("content").asText("");
  ```
- 问题: Coze v3 `POST /v3/chat`（stream=true）的 SSE 格式为两行一组：`event: conversation.message.delta` 换行 `data: {"id":"...","role":"assistant","type":"answer","content":"...","content_type":"text",...}`（官方文档与多个实测样例证实）。事件名在 SSE `event:` 行中，data JSON 内没有 `event` 字段；且增量文本在 data JSON 顶层 `content`，而不是 `data.content`。
  - 机制: 只解析 `data:` 行并读取不存在的 `event` 字段 → 条件永假 → 从不调用 `emitter.send` 转发增量。
  - 触发条件: Coze 已配置（`COZE_TOKEN`/`COZE_BOT_ID` 存在）且用户使用 `/v1/ai/chat/stream`。
  - 后果: 用户被扣 2 积分后，SSE 流只收到 ai-label 事件，AI 回复内容完全为空；同时 `conversation.message.completed` 的完整回复也未做兜底。
- 修复: 维护当前事件名，从 `event:` 行读取，并修正 content 路径:
  ```java
  String currentEvent = "";
  while ((line = reader.readLine()) != null) {
      if (line.startsWith("event:")) { currentEvent = line.substring(6).trim(); continue; }
      if (line.startsWith("data:")) {
          String data = line.substring(5).trim();
          if ("[DONE]".equals(data)) break;
          JsonNode node = objectMapper.readTree(data);
          if ("conversation.message.delta".equals(currentEvent)
                  && "answer".equals(node.path("type").asText("answer"))) {
              String delta = node.path("content").asText("");
              if (!delta.isEmpty()) emitter.send(SseEmitter.event().data(delta));
          }
      }
  }
  ```

### BUG-3 [P0] BusinessMetrics 同名指标以不同 tag keys 注册 — PrometheusMeterRegistry 抛 IllegalArgumentException，发帖/登录/搜索/二手下单在指标调用处崩溃回滚

- 文件/行号: `server/feige-service/src/main/java/com/feige/service/config/BusinessMetrics.java`
  - init() 注册 vs 便捷方法注册（tag keys 不一致的组）:
    - :111-114 `feige_content_published_total` tags`{school}` vs :198-205 tags`{school,type}`
    - :124-126 `feige_content_search_total` 无 tags vs :219-226 tag`{source}`
    - :132-135 `feige_content_publish_duration` 无 tags vs :238-244 tag`{type}`
    - :138-140 `feige_user_login_total` 无 tags vs :249-256 tags`{method,result}`
    - :155-157 `feige_trade_order_created_total` 无 tags vs :274-281 tag`{result}`
    - :185-187 `feige_event_published_total` 无 tags vs :323-330 tag`{eventType}`
- 现有代码（以发帖为例）:
  ```java
  // init(): Counter.builder("feige_content_published_total").tags("school","all").register(meterRegistry);
  // incrementContentPublished():
  Counter.builder("feige_content_published_total")
          .tags("school","all","type", contentType)   // tag keys [school,type] != [school]
          .register(meterRegistry).increment();
  ```
- 问题: 项目依赖 `micrometer-registry-prometheus:1.15.12`（feige-web/pom.xml:63-64）且暴露 prometheus 端点（application.yml:181）。已反编译确认 `PrometheusMeterRegistry.applyToCollector` 在指标注册时强制"同名指标 tag keys 必须一致"，不一致直接抛 `IllegalArgumentException: Prometheus requires that all meters with the same name have the same set of tag keys...`。init() 先以一组 tag keys 注册，运行期便捷方法再以另一组注册时必然抛异常。
  - 未做 try/catch 的调用方（已逐一核实）:
    - `ContentServiceImpl.java:238-239`（@Transactional `publishContent` 内）→ 异常导致事务回滚，发帖接口 500，帖子无法发布；
    - `UserServiceImpl.java:163、313` → 微信登录/手机登录在返回 LoginResult 前抛异常，登录 500；
    - `ContentServiceImpl.java:608`（MySQL LIKE 搜索路径）→ 搜索 500（:592 的 ES 路径在 try 内，退化为 MySQL 后仍 500）；
    - `SecondhandServiceImpl.java:410`（下单 CAS 成功后）→ 异常回滚，二手下单 500。
    - `DomainEventMetricsListener.java:33` 在 try/catch 内吞掉 → 事件指标永远为 0（静默失效）。
- 修复: init() 预注册与便捷方法使用完全一致的 tag keys；例如:
  ```java
  // init() 中不再预注册带固定 tags 的版本，或改为:
  contentPublishedCounter 不预注册，统一由 incrementContentPublished 按 (school,type) 维度注册；
  userLoginCounter/eventPublishedCounter/contentSearchCounter/contentPublishTimer/tradeOrderCreatedCounter 同理，
  直接删除 init() 中的无 tags 预注册（Counter.builder().register() 本身幂等缓存，无需预注册）。
  ```

### BUG-4 [P1] AI 聊天先扣费、后限流/降级 — 30 秒内第二次请求被拒绝仍扣 2 积分；未配置 Coze 时也扣费

- 文件/行号:
  - `server/feige-web/src/main/java/com/feige/web/controller/AIController.java:198`（先 `aiTokenService.consumeToken(userId, 2)`）
  - `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/CozeServiceImpl.java:73-84`（后限流: `setIfAbsent("ai:coze:rate:"+userId, 30s)`，未配置 Coze 时走 fallback）
- 现有代码: controller 在创建 SseEmitter 之前无条件扣 2 积分；service 中限流判断在 `cozeToken/botId` 配置检查之前执行。
- 问题: 机制 = 扣费点位于所有"不提供服务即返回"分支（限流拒绝、AI 未配置降级）之前。
  - 触发条件 1: 用户 30 秒内发送第二条消息 → 第二条被限流返回"请求过于频繁"，但积分已扣（积分为可充值资产，totalRecharge 有账）。
  - 触发条件 2: Coze 未配置时每次对话均扣 2 积分却只返回"AI功能正在配置中"的兜底文案。
  - 后果: 用户资损（积分），必然产生投诉/退款工单。
- 修复: 将扣费移至流式响应真正开始后（如 chatStream 成功拿到 Coze 2xx 响应之后扣费），或在 service 限流拒绝/降级分支内退还积分（`rechargeToken(userId, 2, "refund:"+requestId)`）。最简改法是 controller 先做一次与 service 相同 key 的 `setIfAbsent` 预检，通过后才扣费。

### BUG-5 [P1] EsSearchServiceImpl.search: schoolId<=0 时日志声称"跳过学校过滤"，但 filter 仍无条件添加 — 该类请求永远返回空且已扣积分

- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/EsSearchServiceImpl.java:252-255, 271-272`
- 现有代码:
  ```java
  if (schoolId <= 0) {
      log.warn("ES搜索 schoolId 无效: schoolId={}, 跳过学校过滤", schoolId);   // 日志称跳过
  }
  ...
  filter.add(Map.of("term", Map.of("schoolId", schoolId)));                    // 实际仍添加
  ```
- 问题: SVC-AI-07 的修复意图是 schoolId 非法时跳过学校过滤，但代码只打了日志没有改变查询逻辑。触发条件: 用户 JWT 无 schoolId（`RequestAttributes.schoolIdOrZero` 返回 0，如未选学校的新用户）调用 `/v1/ai/search` 或站内搜索走 ES。后果: `term schoolId=0` 无任何匹配 → 永远空结果，但 `AIController.aiSearch:123` 已先扣 1 积分；行为与日志/注释相矛盾，排障误导。
- 修复:
  ```java
  List<Map<String, Object>> filter = new ArrayList<>();
  if (schoolId > 0) {
      filter.add(Map.of("term", Map.of("schoolId", schoolId)));
  }
  ```
  （若产品语义是"无学校用户不能搜索"，则应在扣积分前于 controller 校验并拒绝。）

### BUG-6 [P1] AIModerationClient 使用的共享 RestTemplate 无任何超时 — 外部 AI 审核接口挂起会阻塞 MQ 消费线程，审核链路整体停摆

- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/ai/AIModerationClient.java:36-48`（注入共享 RestTemplate）
  - Bean 定义: `server/feige-web/src/main/java/com/feige/web/config/RabbitMQConfig.java:226-227` — `return new RestTemplate();` 未设置 connect/read 超时（SimpleClientHttpRequestFactory 默认 0=无限等待）
  - 消费方: `server/feige-service/src/main/java/com/feige/service/ai/AIContentModerationService.java:48`（@RabbitListener，监听容器 `concurrentConsumers=2`，RabbitMQConfig:151）
- 问题: 机制 = `moderate()` 通过该 RestTemplate 同步调用外部 AI API；连接/读取无超时，对端挂起（半开连接、服务端不响应）时 HTTP 调用永久阻塞。触发条件: 外部审核 API 网络异常。后果: 每次"审核中"消息占用 1 个消费者线程且永不释放，2 次即耗尽全部并发消费者，`feige.ai.content.moderation.queue` 堆积，所有新帖停留在初始状态、无法进入发布/人审流程；且阻塞的是 RabbitMQ 容器线程，无超时兜底。
- 修复: 为 sharedRestTemplate 配置超时（或为审核单独建 RestTemplate）:
  ```java
  SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
  f.setConnectTimeout(5_000);
  f.setReadTimeout(10_000);
  RestTemplate rt = new RestTemplate(f);
  ```

### BUG-7 [P1] 答题认证无次数/频率限制 + wrongIds 逐题反馈，构成答案穷举预言机 — 认证可被 100% 绕过

- 文件/行号:
  - `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/ExamineQuestionServiceImpl.java:52-107`（判分逻辑无状态、无尝试记录）
  - `server/feige-web/src/main/java/com/feige/web/controller/ExamineQuestionController.java:46-61`（`/v1/examine/submit` 无 @RateLimit、无用户维度的尝试次数控制）
- 现有代码: 判分完全基于本次提交: `q.getCorrectAnswer().equalsIgnoreCase(userAnswer.trim())`，未答对的题 id 返回 `wrongIds`。
- 问题: 机制 = 判分是无状态接口，攻击者可对单题提交单选项（`answers=[{questionId, "A"}]`），依据 `wrongIds` 是否包含该题判断"A"是否正确；每题最多 4 次请求即可推出正确答案，再整卷提交 100% 通过。配合 BUG-8（题库固定）答案可直接离线共享。触发条件: 任意登录用户循环调用。后果: "答题认证"门槛完全失效（若认证结果与解锁校园/发帖权限挂钩则为越权获得权限）。
- 修复（组合）:
  1. 服务端出题时生成一次性 token/批次（Redis 存 userId→题目ID集合+TTL），`submitAnswers` 校验提交的题目必须来自本人当前批次，且一个批次只允许判分 1 次；
  2. `/submit` 加 `@RateLimit`（如 10 次/小时）并记录失败次数上限；
  3. `wrongIds` 只返回数量或对未通过者不返回明细。

### BUG-8 [P2] getQuestions 出题非随机 — 永远取题库前 N 条，仅打乱顺序

- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/ExamineQuestionServiceImpl.java:36-46`
- 现有代码:
  ```java
  Page<ExamineQuestion> questionPage = examineQuestionMapper.selectPage(new Page<>(1, count), ...);
  List<ExamineQuestion> all = questionPage.getRecords();   // 固定为库内前 count 条
  Collections.shuffle(all, ThreadLocalRandom.current());   // 只打乱这 count 条的顺序
  ```
- 问题: 注释称"Bug#85 修复：避免全表加载"，但修复把"随机出题"退化成了"固定取前 N 条"。所有用户每次看到的都是同一批题目（仅顺序不同），可提前背题/共享答案，与认证目的矛盾。触发条件: 每次调用。后果: 题目集合可预测。
- 修复: 使用随机取样查询（题库规模有限时 `ORDER BY RAND() LIMIT n` 可接受），或先 `COUNT` 后随机偏移分页取样。

### BUG-9 [P2] expandSearchKeywords 手工转义 + Jackson 序列化二次转义 — Coze 收到带字面反斜杠的关键词，污染 prompt

- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/CozeServiceImpl.java:193-213`
- 现有代码:
  ```java
  String sanitizedKeyword = trimmedKeyword.replace("\\","\\\\").replace("\"","\\\"")
          .replace("\n","\\n").replace("\r","\\r").replace("\t","\\t");
  messageObj.put("content", "...\"" + sanitizedKeyword + "\"...");
  String json = objectMapper.writeValueAsString(requestBody);   // Jackson 再次整体转义
  ```
- 问题: `objectMapper.writeValueAsString` 已对字符串字段做完整 JSON 转义，手工转义是多余的，造成双重转义。例: 用户输入 `a"b` → 手工转义为 `a\"b` → Jackson 输出 `a\\\"b` → Coze 收到字面量 `a\"b`（带可见反斜杠）。触发条件: 关键词含引号/反斜杠/换行。后果: AI 收到被污染的关键词，扩展出的关键词可能带转义残留（尽管有长度过滤，仍会进入 ES 查询串），语义扩展质量下降。
- 修复: 删除手工转义，直接拼接原始 `trimmedKeyword`，交给 Jackson 转义即可。

### BUG-10 [P2] batchIndex 构建的 bulk 文档缺少 contentState/upNum 字段 — 一旦启用批量索引，文档永远无法被 search 命中

- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/EsSearchServiceImpl.java:196-209`（bulk doc 无 `contentState`）对照 `:273`（search 过滤 `term contentState=0`）；另外 `indexContentInternal`（:146-161）含 contentState 但不做 Jsoup 清洗，batchIndex（:199-200）做清洗 — 两条索引路径字段/内容不一致。
- 问题: ES 中 term 查询对缺失字段不匹配，批量索引的帖子在搜索时被 `contentState=0` 过滤器全部排除（等效不可搜）。已核实生产路径为 `EsIndexConsumer.java:87 → indexContent`（含 contentState），`batchIndex` 目前无生产调用方，故为潜在缺陷（P2）；但它是 public 接口方法，任何后续接入（如管理后台批量重建索引）都会踩中。
- 修复: bulk doc 补 `doc.put("contentState", content.getContentState()); doc.put("upNum", content.getUpNum());`，并统一清洗策略（indexContent 也做 Jsoup.clean）。

### BUG-11 [P2] searchSecondhand 未对 size 做上限截断 — 与 search() 的 MAX_SEARCH_SIZE 保护不一致

- 文件/行号: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/EsSearchServiceImpl.java:440-463`
- 现有代码: `query.put("size", size);`（无 `Math.min(size, MAX_SEARCH_SIZE)`，而 :287 的 `search()` 有）。
- 问题: 触发条件: 上层传入大 size（`SecondhandServiceImpl.java:1082` 传 `page*size` 作为 from，size 来自请求分页参数）。后果: 单次请求可要求 ES 返回超大结果集（且 `from+size>10000` 时 ES 直接报错，被 catch 成空列表，表现为深翻页"突然搜不到"）。资源风险 + 深翻页功能异常。
- 修复: `query.put("size", Math.min(Math.max(size,1), MAX_SEARCH_SIZE));` 并对 `from+size` 增加 ≤10000 校验。

### BUG-12 [P2] rechargeToken 的 orderNum 参数完全未使用 — 管理员充值无幂等，重复提交重复加积分

- 文件/行号:
  - 接口声明: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/AITokenService.java:34`
  - 实现: `server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/AITokenServiceImpl.java:111-131`（orderNum 从未被引用）
  - 调用方: `server/feige-web/src/main/java/com/feige/web/controller/AIController.java:103`
- 问题: `rechargeToken(userId, amount, orderNum)` 的语义（同订单号防重复入账）未实现：同一 orderNum 重复调用会重复执行 `tokenNum + amount`、`totalRecharge + amount`。触发条件: 管理员重复提交同一充值请求（网络重试/双击）。后果: 积分虚增、账目（totalRecharge）失真。注: 全库检索确认支付回调未调用此方法（支付侧记账在别处），故当前仅管理员入口受影响，评 P2。
- 修复: 以 orderNum 为幂等键，参照 `consumeTokenIdempotent` 的模式:
  ```java
  String idemKey = "ai:token:recharge:" + orderNum;
  if (Boolean.FALSE.equals(redisTemplate.opsForValue().setIfAbsent(idemKey, "1", Duration.ofHours(24)))) {
      return getAITokenByUserId(userId);  // 重复请求直接返回当前余额
  }
  ```

---

## 已核实、不构成 bug 的项（简列，防止后续重复排查）

- `WeChatPayConfig.jsapiService()/jsapiServiceExtension()` @Bean 可能返回 null: 已核实无任何 `@Autowired JsapiService` 注入点（PaymentServiceImpl 均通过 `weChatPayConfig.getJsapiService()` 空安全调用），Spring 将 null @Bean 视为 NullBean，不会导致启动失败。
- `DynamicPayConfigManager.refresh()` 重复创建 RSAAutoCertificateConfig: 已反编译 wechatpay-java 0.2.15，`AutoCertificateService` 使用静态共享 `ScheduledThreadPoolExecutor` 且按 mchId+serial 键替换下载任务，常规刷新不泄漏线程。
- `DynamicPayConfigManager` 私钥临时文件: 在 `Config.build()` 同步读取后才删除，且 SVC-PAYCFG-03 已处理异常清理，无泄漏窗口。
- `SchoolEncryptConfig` CBC+随机 IV、ECB 历史数据回退: 逻辑自洽；`padKey` 短密钥补零为设计取舍（弱密钥属配置问题，非代码 bug）。
- `MemoryCookieJar`、`ShedLockConfig`、`EduSystemProperties`、`WeChatProperties`（与 application.yml 前缀 `wechat` 匹配）: 绑定正确，无问题。
- `ExamineQuestion` 实体无 @TableField 列注解: 已核实 V4 迁移为 snake_case 列 + `map-underscore-to-camel-case: true`，映射正确。
- `ManualReviewQueueWorker` `String.valueOf(item)`: RedisTemplate<String,Object> 使用 GenericJackson2JsonRedisSerializer（CacheConfig:40-41），字符串往返无引号残留。
- `AIController` 线程池: 有界（4-16/queue500/CallerRuns）+ @PreDestroy 优雅关闭；`AsyncConfig` taskExecutor/ioExecutor 配置正确。
- `ErrandSmartDispatchService`、`ContentRecommendationService`: 评分/召回公式与文档一致，Redis 返回值均有 null 防护，未发现功能缺陷。
- `templates` 包（java 与 resources 下共 9 个文件）: 均为文档/复制模板，java 目录下 ControllerTemplate/ServiceTemplate 无 @RestController/@Service 注解不会注册为 Bean；TemplateMapper 虽注册但无调用方，无运行时影响。
- 共享 OkHttpClient（RabbitMQConfig:178-186）: connect 10s/read 60s/write 10s，SSE 流式读取每行阻塞不超过 readTimeout，满足 Coze 流式场景。

## 已覆盖文件清单

**domain/ai (20)**
1. entity/AIAgentRecord.java
2. entity/AISearchRecord.java
3. entity/AIToken.java
4. entity/AITokenChangeRecord.java
5. entity/CozeDataset.java
6. entity/CozeDocument.java
7. entity/ExamineQuestion.java
8. entity/RagSchoolConfig.java
9. entity/RagUploadLog.java
10. mapper/AITokenMapper.java
11. mapper/ExamineQuestionMapper.java
12. package-info.java
13. service/AITokenService.java
14. service/CozeService.java
15. service/EsSearchService.java
16. service/ExamineQuestionService.java
17. service/impl/AITokenServiceImpl.java
18. service/impl/CozeServiceImpl.java
19. service/impl/EsSearchServiceImpl.java
20. service/impl/ExamineQuestionServiceImpl.java

**ai (9)**
21. AIContentModerationService.java
22. AIModerationClient.java
23. ContentModerationTask.java
24. ContentRecommendationService.java
25. ErrandSmartDispatchService.java
26. ManualReviewQueueWorker.java
27. ModerationResult.java
28. ScoredContent.java
29. SmartCustomerService.java

**templates (6)**
30. CasTemplate.java
31. ControllerTemplate.java
32. ServiceTemplate.java
33. Template.java
34. TemplateMapper.java
35. TemplateService.java

**config (10)**
36. BusinessGaugeUpdater.java
37. BusinessMetrics.java
38. DomainEventMetricsListener.java
39. DynamicPayConfigManager.java
40. EduSystemProperties.java
41. MemoryCookieJar.java
42. SchoolEncryptConfig.java
43. ShedLockConfig.java
44. WeChatPayConfig.java
45. WeChatProperties.java

**dto (1)**
46. ExamineAnswerItem.java

**resources (4)**
47. templates/CasTemplate.java
48. templates/ControllerTemplate.java
49. templates/ServiceTemplate.java
50. （application.yml 及 db/migration V1/V4/V20 schema 交叉验证）

**交叉验证涉及的调用方/配置文件**（只读）: AIController.java、ExamineQuestionController.java、RabbitMQConfig.java（sharedOkHttpClient/sharedRestTemplate/监听并发）、AsyncConfig.java、CacheConfig.java、ContentServiceImpl.java、UserServiceImpl.java、SecondhandServiceImpl.java、EsIndexConsumer.java、ContentState.java、RequestAttributes.java、application.yml、pom.xml（wechatpay-java 0.2.15 / micrometer-registry-prometheus 1.15.12 / okhttp 4.12.0 版本核实）。
