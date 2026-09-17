# V2-D2 修复diff交叉复审报告 — content/social/user/operation/rating/course 域 + resources (a)

审查对象：`git diff a770ade..HEAD -- server/feige-service/src/main/java/com/feige/service/domain/{content,social,user,operation,rating,course} server/feige-service/src/main/resources`（修复提交 f1f3611 等，54 文件 +2456/-501）。
本报告只评价"修复本身是否正确、是否引入新问题"，不重复首轮已确认的原有 bug（除非没修对）。

所有结论均经调用方与存储交叉验证：SecurityUtils（未登录返回 null 不抛）、ContentController（详情端点取 JWT attribute）、JwtAuthenticationFilter、ChatWebSocketHandler、WeChatController（/v1/wx/push 验签+trace 映射）、EsIndexConsumer、MybatisPlusConfig.IGNORE_TABLES、db/migration V1/V11/V23/V32/V_sharding_001、docker/mysql/init/05_announcement_migration.sql、LoginRecordMapper、VipService/UserService（processPendingDeletions 已存在）、AliyunSms/EduSystemProperties、AdminAdvertisementController（null 兜底已同步去除）、SignUp/Lottery V32 唯一键。

---

### V2-D2-01 [P1] BUG-4 修复（登录记录写入）必然失败：IGNORE_TABLES 表名错位（bbs_login_record ≠ bbs_loginrecord），多租户拦截器对 bbs_loginrecord 注入不存在的 school_id 列

- 文件：`server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java` 行 64（存量错位，本轮 diff 未修）；与本轮新代码 `server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java` 行 583-596（recordLoginRecord）、`server/feige-service/src/main/java/com/feige/service/domain/user/mapper/LoginRecordMapper.java`（无 @InterceptorIgnore）直接相关
- 现有代码：
  ```java
  // MybatisPlusConfig.java:64（IGNORE_TABLES）
  "bbs_login_record",       // 登录记录（通过 userId 关联，无 school_id 列）
  // LoginRecord.java
  @TableName("bbs_loginrecord")   // 实际表名，DDL 见 V1__baseline.sql / V11，无 school_id 列
  ```
- 问题：IGNORE_TABLES 写的是 `bbs_login_record`，而实体/DDL 的真实表名是 `bbs_loginrecord`（中间少一个下划线差异：`login_record` vs `loginrecord`），`ignoreTable()` 精确匹配不命中 → TenantLineInnerInterceptor 对该表所有 SQL 注入 `school_id` 列/条件。该表无此列（V1 baseline 行 60-71、V11 均无 school_id），因此：① 本轮 BUG-4 修复新增的 `loginRecordService.recordLogin(...)` INSERT 必然抛 Unknown column，且被 `recordLoginRecord`/`recordLogin` 双层 try-catch 吞成 warn 日志 —— **登录记录仍然一行都写不进去，BUG-4 修复 dead-on-arrival**，`isFirstLoginToday`/`getConsecutiveLoginDays`（连续登录奖励）依旧永久失效；② `UserController.getLoginStreak`（行 320-321，依赖本轮修复才可能有数据）的 SELECT 同样被注入 → SQL 异常 500（查询路径为存量问题，但本轮修复声称解决而实际未解决）。
- 建议：
  1. 将 IGNORE_TABLES 条目改为 `"bbs_loginrecord"`（保留旧条目亦可，防止其它环境存在别名义表）；或给 `LoginRecordMapper` 加 `@InterceptorIgnore(tenantLine = "true")`（更内聚，不依赖静态清单）。
  2. 补一条启动期断言或 CI 检查：扫描全部 `@TableName`，校验非 IGNORE_TABLES 实体均有 school_id 列（该清单注释里已自述过此风险）。
  3. 验证方式：登录一次后 `SELECT COUNT(*) FROM bbs_loginrecord`，修复前恒为 0 且日志持续出现登录记录写入失败 warn。

### V2-D2-02 [P1] BUG-10 "键不存在保护"误伤合法清空：最后一个点赞/收藏被取消后 Redis Set 自动删键，同步永远跳过 DB 删除 → bbs_like_record 幽灵数据回流"我的点赞/我的收藏"

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java` 行 979-990（syncSingleContentLikeRecords 的 hasKey 守卫）、行 1120 附近（全量扫描路径同款守卫）；关联读侧 `AdmireServiceImpl.isLiked` 行 279-311（DB 兜底）、`ContentServiceImpl.getLikeList/getCollectList`（改读 bbs_like_record）
- 现有代码：
  ```java
  if (!Boolean.TRUE.equals(redisTemplate.hasKey(key))) {
      log.warn("Redis点赞/收藏键不存在，跳过DB删除以保护备份数据(需人工核查): key={}", key);
      redisUserIds = null;          // → 跳过全部 DB 删除
  }
  ...
  return true;                      // 仍返回成功 → 脏标记被 SREM，永不重试
  ```
- 问题：Redis Set 移除最后一个成员时键自动删除。`likeContent` 的取消分支**不直接删 bbs_like_record**（已核对 unlike 分支只递减 upNum），完全依赖脏标记同步清理 DB。于是"任一帖子仅剩的点赞者/收藏者取消"这一**常见操作**必然产生：键消失 → hasKey=false 被当作"Redis 数据丢失"保护性跳过 → 该用户的 DB 记录永久残留 → `getLikeList/getCollectList`（本轮 BUG-6/BUG-7 刚改为以 bbs_like_record 为事实源）持续把已取消的帖子列进"我的点赞/我的收藏"，`/v1/admire/check` 的 DB 兜底同样误报已赞。旧实现虽对 Redis 整体丢失不安全，但该场景能正确删除；修复把"罕见灾难保护"建立在了"常见路径误判"上，属修复引入的新缺陷。脏标记已被 SREM，该差异无法自愈，只能越积越多。
- 建议：区分"自然清空"与"数据丢失"，任选其一：
  1. 取消路径（TOGGLE_LIKE_SCRIPT 返回"取消"且 SREM 后 `scard==0`）写入带 TTL 的墓碑键 `feige:like:empty:{contentId}`；同步时 `hasKey=false && 墓碑存在` 按空集正常删除 DB 行，`hasKey=false && 无墓碑` 才走人工告警保护。
  2. 或改为成员级事件：取消时像 Admire 路径（syncToUnifiedStore(false)）那样直接删 `bbs_like_record` 对应行，脏标记只负责"新增"方向。

### V2-D2-03 [P2] BUG-7 双存储收敛不彻底：toggleLike/toggleDislike 的状态判定仍只读 bbs_admire 自有存储，跨路径调用会重复发放奖励/通知并误清统一存储

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/AdmireServiceImpl.java` 行 124-133、234（toggle 判定）、行 312（isLiked 的 /check 兜底也只用 hasDbReaction）
- 现有代码：
  ```java
  Boolean isMember = redisTemplate.opsForSet().isMember(likeKey, userId);      // feige:admire:like:*
  if (!Boolean.TRUE.equals(isMember) && hasDbReaction(targetId, userId, isContent, 1)) { // 只查 bbs_admire
      isMember = true;
  }
  ```
- 问题：`isLiked` 修好了（优先读统一存储），但 **toggle 的状态判定没有同步收敛**。用户经 `/v1/content/{id}/like`（写入 feige:like:content:* + bbs_like_record，不写 bbs_admire）点赞后，再调 `/v1/admire/like`：isMember=false 且 hasDbReaction=false → 走"点赞"分支 → `newlyLiked=true` → 对作者**重复发放通知/成长值/积分**（行 184）；之后同端点再 toggle 一次又走"取消"分支，把统一存储里的赞连 record 一起删掉——用户经内容路径点的赞被 admire 路径静默清除。两路径互操作时奖励可刷、状态可丢。
- 建议：toggle 判定复用 isLiked 的同一判定顺序（统一存储 Redis → bbs_like_record → bbs_admire），并把 `newlyLiked` 的口径与之对齐；或将 `/v1/admire/like` 对 isContent∈{1,2} 直接代理到 contentService.likeContent/toggleCollect，彻底删除第二条写路径。

### V2-D2-04 [P2] Announcement.imageUrl 修复自相矛盾：实体已按 V32 恢复真实列映射，updateAnnouncement 却以"DDL 无该列/非表字段"为由删除了更新分支，公告配图创建后永不可改

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/operation/entity/Announcement.java` 行 57-59；`server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/AnnouncementServiceImpl.java` 行 126-128
- 现有代码：
  ```java
  // Announcement.java（本轮恢复真实映射）
  @TableField("imageUrl")   // 注释: V32__r02_r03_r06_r07_ddl_followups.sql 已增加 imageUrl 列…恢复为真实映射
  private String imageUrl;
  // AnnouncementServiceImpl.updateAnnouncement（本轮删除更新分支）
  // R07-BUG-1补充: imageUrl 为非表字段（DDL 无该列，@TableField(exist=false)），
  // LambdaUpdateWrapper 对非表字段生成列名会抛异常…故移除该分支。
  ```
- 问题：同一轮修复中实体注释与 service 注释对 DDL 事实的认定相反。已核实 V32 确实幂等添加了 `bbs_announcement.imageUrl` 列（V32 行 18-29），实体映射是对的，service 里的删除理由已不成立：更新分支被删后 imageUrl 只能随 insert 落库，管理端"编辑公告"永远无法修改/清除配图（静默丢字段），且错误注释会误导后续维护者。属修复不完整 + 文档性错误。
- 建议：恢复 `if (announcement.getImageUrl() != null) wrapper.set(Announcement::getImageUrl, ...)`（列已存在，LambdaUpdateWrapper 可正常生成）；若需支持"清空图片"，用 `setImage(condition, column, null)` 条件式置空；同时订正该注释。

### V2-D2-05 [P2] R07-BUG-7 租户防护未覆盖 createAnnouncement：学校管理员（同属 ROLE_ADMIN）仍可创建 schoolId=0 的全局公告草稿

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/AnnouncementServiceImpl.java` 行 69-89（createAnnouncement 无任何归属校验）；`server/feige-web/src/main/java/com/feige/web/controller/AnnouncementController.java` 行 84（仅 hasRole('ADMIN')，平台/学校管理员共用角色）
- 现有代码：createAnnouncement 直接 `save(announcement)`，schoolId 取自请求体；assertSchoolAccess 只挂在 update/publish/unpublish/delete 上。
- 问题：本轮给"改/发/删"补了"全局公告仅平台管理员可操作"的闸门，但"建"漏了。学校管理员可把 DTO 的 schoolId 填 0 创建全局公告草稿（内容注入到全校范围），只待平台管理员误发布即全平台可见；也可在本校之外伪造"另一学校的学校级公告"草稿（该学校管理员无权拦截，平台管理员不核对即发布）。修复目标（防跨租户）未闭环。
- 建议：createAnnouncement 增加 `Integer operatorSchoolId` 参数：非平台级操作者强制 `announcement.setSchoolId(operatorSchoolId)`（忽略请求体值），或对 schoolId=0 的创建请求抛 FORBIDDEN。

### V2-D2-06 [P2] 消息撤回（HTTP recallMessage）只更新单条副本：bbs_chat 双副本异 id，接收方副本 state 不变，"防止接收者拉历史复活"对接收侧不成立

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ChatServiceImpl.java` 行 143-166（recallMessage）、行 62-72（sendMessage 为 senderCopy 与接收副本分别 `setId(generateOrderedId())`）；同病：`server/feige-web/src/main/java/com/feige/web/ws/ChatWebSocketHandler.java` 行 372
- 现有代码：
  ```java
  senderCopy.setId(IdUtils.generateOrderedId());   // 副本A（userId=发送者）
  ...
  save(chat);                                       // 副本B（userId=接收者，另一 id）
  // recallMessage:
  boolean recalled = update(new LambdaUpdateWrapper<Chat>()
          .eq(Chat::getId, messageId)               // 仅命中其中一条副本
          .set(Chat::getState, 3));
  ```
- 问题：撤回按主键只置一行。发送者可触达的 id 是自己的副本（会话列表 userId=me），更新的是副本A；接收者副本B 仍是 state=1/2，接收者拉 pageMessages 历史照常看到"已撤回"的消息。WS 路径还向接收者推送 `recall.messageId = 副本A的id`，接收端在自身消息列表中根本找不到该 id，UI 无法定位折叠。新端点 Javadoc 声称"防止接收者拉历史时消息复活"，与实际行为不符（且无撤回时限）。首轮 R10-BUG-9 修复时即存在该缺陷，本轮新增的 HTTP 端点原样继承，故计入。
- 建议：撤回改为按消息对更新双方副本。发送/落库时写入一个共同的 `messageGroupKey`（或以 `senderId+createTime` 复合匹配），recall 时 `update ... set state=3 where senderId=? and groupKey=?`；推送 recall 时携带接收者侧 id。

### V2-D2-07 [P2] 点赞脏标记同步的 SREM 仍存在丢失窗口（BUG-10 修复不完全）：读取快照与 SREM 之间新产生的点赞/取消会被 SREM 一并抹掉

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java` 行 941-957（syncLikeRecordsToDb 循环）、行 974-1050（syncSingleContentLikeRecords）
- 现有代码：
  ```java
  boolean likeOk = syncSingleContentLikeRecords(contentId, 0);   // 内部 members() 读快照 + 增删 DB
  boolean collectOk = syncSingleContentLikeRecords(contentId, 1);
  if (likeOk && collectOk) {
      redisTemplate.opsForSet().remove("feige:like:dirty", contentId);  // 无条件 SREM
  }
  ```
- 问题：整键 DELETE 改为逐成员 SREM 修复了"同步期间新脏标记被整体清空"的大窗口，但残留一个小窗口：`syncSingleContentLikeRecords` 读取 `members(key)` 之后、SREM 之前，用户恰好点赞/取消 → 脏标记重新 SADD 又随 SREM 被删。Redis 侧状态正确（展示不受影响），但该次变更不再进入下一轮 DB 对账，bbs_like_record 备份与 Redis 永久漂移（恰与 V2-D2-02 叠加放大）。每帖窗口为毫秒~数十毫秒，发生频率低但持续存在。
- 建议：SREM 前用 Lua 校验"`feige:like:dirty` 的成员内容与同步时是否发生变化"成本高，更简单的等价方案：把 SREM 移到 `members()` 读取**之前**（先摘标记、按快照对账，处理失败再 SADD 回去），摘除后到达的任何变更必然重新 SADD 且不会被误删。

### V2-D2-08 [P2] BUG-19 本地敏感词用裸 contains 子串匹配，误杀面不可控（英文短词/无词边界），命中即拒绝发布

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentSecurityServiceImpl.java` 行 58-86（containsSensitiveWord）、93（checkText 前置闸门）
- 现有代码：
  ```java
  for (String word : cachedSensitiveWords) {
      if (word != null && !word.isBlank() && content.contains(word)) {
          log.info("命中本地敏感词: word={}", word);
          return true;   // 直接拒绝发布
      }
  }
  ```
- 问题：`contains` 对英文/数字类词条无词界概念——管理员录入 `AV` 会拒掉所有含 `JAVA`/`have`（大小写不敏感场景更多）的帖子；`mg`/`cn` 之类两字母词几乎必然大面积误杀。且该过滤位于微信机审**之前**且命中即最终拒绝（无复核/申诉路径），词库质量直接决定误杀率，而管理端配置入口对词条无任何形态校验。中文场景子串匹配虽是行业常见做法，但至少应对纯 ASCII 词条加边界或最小长度限制。
- 建议：① 对纯 ASCII 词条按 `\b` 词边界匹配，中文词条维持子串/DFA；② 词条最小长度≥2 且落库时校验；③ 命中时把 word 记入审核日志便于运营核实误杀。可选：换 DFA/AC 自动机（词库大时的性能收益）。

### V2-D2-09 [P2] 图片机审回调把 suggest=review 判为通过，且只读 detail[0]：与文本链路"review 不放行"标准不一致，P0-5 审核闭环存在放水口

- 文件：`server/feige-web/src/main/java/com/feige/web/controller/WeChatController.java` 行 246-253（dispatchImageAuditResult）；对照 `WeChatContentModerationService`（文本链路 review 即不放行，本轮 BUG-1 刚修复）
- 现有代码：
  ```java
  if (detail.isArray() && detail.size() > 0) {
      suggest = detail.get(0).path("suggest").asText("");   // 只看第一个分项
      ...
  }
  boolean passed = !"risky".equals(suggest);                // review → 放行
  ```
- 问题：微信 mediaCheckAsync v2 的 `result.suggest`/`detail[].suggest` 同为 `pass/review/risky` 字符串。文本链路本轮刚把 review 也拦下，图片链路却把 review（疑似违规，需人审）直接当通过处理，同一审核体系双标；且多分项结果只取 detail[0]，后续分项的 risky 会被遗漏。审核不通过的兜底（举报+人审队列）对 review 类灰度内容并不生效。
- 建议：与文本链路对齐——`passed = "pass".equals(顶层result.suggest 命中 pass 且 detail 无 risky/review)`；review 至少进入 P4 人审队列而非静默放行；遍历 detail 全部分项。

### V2-D2-10 [P2] R07-BUG-10 非 HTTPS fail-fast 对存量部署是破坏性变更：原告警放行的 HTTP 教务地址升级后课表导入全量失败

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/course/service/impl/EduSystemServiceImpl.java` 行 414-426；`server/feige-service/src/main/java/com/feige/service/config/EduSystemProperties.java` 行 55（allowInsecure 默认 false）
- 现有代码：
  ```java
  if (!loginUrl.toLowerCase().startsWith("https://")) {
      if (!props.isAllowInsecure()) {
          throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                  "教务系统登录地址非HTTPS，为保护账号密码已阻止明文登录…");
      }
      ...
  }
  ```
- 问题：安全方向正确（明文提交教务账号密码确应阻断），但这是行为破坏点：任何以 HTTP 教务地址运行、且未配置 `passwordEncryptMode=rsa-zhengfang` 的存量部署，升级后所有课表导入/教务绑定请求直接 SERVICE_UNAVAILABLE，需人工显式配置 `edu-system.allow-insecure=true` 才能恢复。自动切 rsa 的兜底（R07-BUG-10 前半段，检测 mm 字段）只覆盖正方原生表单，覆盖不了纯 HTTP CAS 站点。属"有意为之的破坏性默认"，需按部署风险对待而非代码缺陷。
- 建议：发布说明中醒目标注该变更与三个处置选项；或在配置加载期（非请求期）对 prod + 非 HTTPS + allow-insecure=false 的组合提前打印 ERROR 级运维预告，避免升级后被动故障。

### V2-D2-11 [P2] 私有帖发布产生的 ES 索引消息必然进死信队列：EsIndexConsumer 复用的 getContentDetail 对 visibleRange!=0 抛 404，污染 DLQ 与错误监控

- 文件：`server/feige-service/src/main/java/com/feige/service/mq/EsIndexConsumer.java` 行 79（doIndex 调 getContentDetail）；行为来源：`ContentServiceImpl.getContentDetail`（本轮新增 `visibleRange != 0 → throw CONTENT_NOT_FOUND`）
- 现有代码：
  ```java
  // EsIndexConsumer.doIndex
  Content content = contentService.getContentDetail(contentId);  // 私有帖 → BusinessException
  ```
- 问题：本轮把"仅自己可见"帖从 getContentDetail 内部读取路径中一并封死（404），但 ES 消费者拿不到"这是私有帖"与"帖子不存在"的区别：用户每发布一条私有帖 → 索引消息 nack 入死信队列 + ERROR 日志。功能上私有帖不入索引恰好是期望结果，但代价是每帖一条死信（DLQ 告警噪音、需人工清理），错误监控被持续污染。版主删除端点 moderateDelete 经 getContentDetail 预读私有帖时同样 404（版主无法下架私有帖，影响小）。
- 建议：为内部消费路径提供"按可见性过滤的读取"：EsIndexConsumer 改调 `loadContentBase` 口径（或捕获 CONTENT_NOT_FOUND 且 contentState 正常时 debug 日志 + ack 跳过）；或 getContentDetail 增加 `boolean applyVisibility` 参数，消费方传 false。

---

## 已验证无问题的重点修复项（抽样记录，防复审漂移）

- **resolveViewerId**：SecurityUtils.getCurrentUserId 无请求上下文/未登录均返回 null 不抛异常；详情端点 ContentController:153-158 取的是 JwtAuthenticationFilter 写入的 request attribute 而非请求参数，BUG-2 修复口径正确；无上下文回退入参保持内部调用兼容。
- **filterVisible**：listByIds 批量回查（单条 IN 查询），无 N+1；@TableLogic 自动剔除已删行；保持 ES 结果顺序；searchContents/searchContent 的 total 同口径过滤（BUG-3/BUG-4/BUG-9 分组修正均核实 SQL 生成正确）。
- **HotPost getById 改造**：推荐/入库/详情全部去副作用，阅读量只保留在真正的详情端点；pushHotPostToUser 依赖 V32 uk_hot_post_user_content 幂等（DDL 已就绪）。
- **VoteService Lua 脚本**：单选判定+SADD 合并原子，返回值三分支处理正确，Redis 异常 fail-closed，DB 失败回滚 + 事务同步兜底保留完整。
- **ClockIn**：分布式锁 + 唯一键 + 插入后当日记录数兜底三重防并发自洽；dayIndex 跳过 -1 占位（getMaxDayIndex 含全状态）且完成度改按 activeDays 判断，跨年/取消占位场景正确；奖励 afterCommit 化 + 重试任务"先 CAS 1→2 再入账、独立事务"消除了凭空补发与整批回滚丢款。
- **ChatMapper ROW_NUMBER**：bbs_chat 列为 camelCase（V1 baseline 行 238-253 核实），`userId/chaterId/schoolId/createTime` 原样引用正确；MySQL 8.4 支持窗口函数，分页外层 LIMIT 语义正确。
- **sendMessage 拉黑校验**：isBlocked(receiverId, senderId) 与实现（user_id=owner, target_id=被拉黑人）语义吻合。
- **注销 PII set-null wrapper**：LambdaUpdateWrapper 显式 set null 修复 updateById NOT_NULL 策略假注销，正确；openId 置空时序 bug（BUG-7）修复正确；refreshToken 状态校验（state 2/3/4 拒绝并吊销）与注销后登录创建新账号的产品语义一致（无"撤销注销"API，冷静期不可登录属预期收紧）。
- **VIP CAS**：activateVip 前置过期 CAS + UserScheduledTasks 每 10 分钟全量扫描（@SchedulerLock 就绪、processPendingDeletions 实现已存在），互相卡死闭环解除。
- **签到 SET NX 回滚清理**：SignServiceImpl afterCompletion(ROLLED_BACK) 删标记正确；CheckInService SETBIT 原子判重正确；两套签到统一 Asia/Shanghai。
- **Focus/UserLevel/ScoreRecord**：缓存回填、等级 CAS 只升不降、计分锁释放挪到事务完成后（afterCompletion）均正确。
- **Announcement/Advertisement @TableField**：与 05_announcement_migration.sql 的 camelCase 列（schoolId/sortWeight/createBy/createTime/updateTime/deleted）逐一吻合；bbs_adv/bbs_announcement 加入 IGNORE_TABLES 正确（全局 0 + 手动过滤）；adminUpdateAdv 的 null-不覆盖语义与 AdminAdvertisementController 的去兜底改动已配套落地。
- **application-sharding.yml**：逻辑表名 bbs_* 与实体对齐、分片列 camelCase/snake 与 V_sharding_001（LIKE bbs_* 复制列结构）核实一致、字符串分片键 INLINE→HASH_MOD 改法正确（errand_order school_id INT 保留 INLINE 合理）。
- **parseSection 两位一组**：含 `-/节` 文本走原分支不受影响；"0102"→[1,2]、"01020304"→[1,4]、"03"→[3,3]、"12"→[12,12] 均正确；CourseImportServiceImpl.parseSectionRange 对 "5,6节"（旧实现拼成 56）修复正确，不规则离散周次显式 skipped 合理。

---

**总计：11 项 —— P0 × 0、P1 × 2、P2 × 9。**
