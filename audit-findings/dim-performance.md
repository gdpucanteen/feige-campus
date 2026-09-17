# dim-performance — 后端性能审计（数据库/缓存/热点路径）

- 审计日期：2026-09-10（静态审计，只读）
- 规模假设：单校 ~2 万用户，高峰 QPS 数百；重点考察"随数据量增长会变慢/打挂"的问题
- 方法：通读高频业务路径（内容列表/详情/评论/私信/通知/二手/跑腿/支付对账）的 Service/Mapper 实现，对照 `server/feige-web/src/main/resources/db/migration/`（V1~V37）与 `docker/mysql/init/` 真实 DDL 逐条核对索引；Redis 键逐一核对 TTL；前端抽查 mini 分包产物与页面请求编排
- 局限：静态分析无法确认生产库实际索引（存在迁移未生效的可能），B 表给出验证 SQL，实施前必须先跑验证

---

## 结论速览

| 等级 | 数量 | 一句话 |
|---|---|---|
| P0（会打挂） | 3 | 子评论查询无索引全表扫；性能索引迁移链断裂（语法+列名错误）；支付对账任务无界扫描×无索引单查 |
| P1（明显变慢） | 10 | 首页表达式排序全表扫、pageSize 无上限、LIKE 降级搜索、私信双查询缺复合索引、报名表反查无索引等 |
| P2（优化项） | 12 | 热帖 N+1、同步任务循环单写、Redis 循环往返、前端商品卡串行请求等 |
| 索引建议 | 12 条 | 见 B 表（建议 V38 动态风格迁移） |
| 架构级备忘 | 9 条 | 见 C 表 |

---

## 0. 前置事实：索引交付链不可信（P0-2 的证据，影响全篇矩阵口径）

1. **MySQL 8.4 不支持 `CREATE INDEX IF NOT EXISTS` / `ADD INDEX IF NOT EXISTS`**（MariaDB 语法）。而本项目 Docker/K8s 均为 `mysql:8.4`（`docker-compose.yml:20`），但 V7/V10/V19/V24 及 V13/V4/V14 等大量迁移使用该语法（如 `V10:5`、`V19:21-35`、`V24:6-24`）。`docs/operations/DATABASE-MIGRATIONS.md:77` 自己也承认"仅部分版本/分支支持，存在兼容边界"，近期迁移（V32/V35）已改为 information_schema 探测 + PREPARE/EXECUTE。
2. **V19 引用了不存在的列/表，即使在支持该语法的分支上也会失败**：
   - `V19:23` `idx_chat_receiver_isRead (receiverId, isRead)` —— `bbs_chat` 无 `isRead` 列（实际为 `state`，V1:246）
   - `V19:29` `idx_remind_receiver_type_read (receiverId, type, isRead)` —— `bbs_remind` 实际列是 `userId/state`（`Remind.java:22-28`），无 `receiverId/isRead`
   - `V19:35` `bbs_collect` 表全库无建表迁移、代码也未使用（收藏实际存 `bbs_like_record(recordType=1)`）
3. **`bbs_remind`（通知）与 `bbs_score_record`（积分流水）在全部 V1~V37 中没有任何 CREATE TABLE**——它们是遗留库表，新环境 Flyway 建不出来；其上的索引完全不受版本控制。

**后果**：V19/V24 宣称覆盖的高频索引（含 `idx_user_nickName`、chat 复合索引、remind 复合索引、collect 索引）实际存在性未知；通知/积分两张表连存在性都依赖手工。**实施 B 表前必须先在生产/预发执行第 5 节验证 SQL。**

---

## A 表：必修性能问题

### P0（会打挂）

| # | 位置 | 问题（代码/SQL） | 影响量化 | 建议修法 |
|---|---|---|---|---|
| A-P0-1 | `server/feige-service/.../content/service/impl/CommentServiceImpl.java:244-250`（getChildComments）；API `/v1/comment/child/{id}`（mini `services/api/comment.ts:9`） | 子评论查询 `WHERE replyCommentId=? AND commentState=0 ORDER BY createTime`。**`bbs_comment.replyCommentId` 在 V1~V37 无任何索引**（V1:154 仅定义列；V10/V19 只建了 contentId/userId 侧索引） | 评论表到 50 万行时，每条子评论展开 = 一次全表扫描（数百 ms～秒级）；详情页 20 条主评论逐条展开 → 一次浏览可触发多次全表扫，高峰期直接拖垮连接池（hikari 池仅 20，`application.yml:34`） | `CREATE INDEX idx_comment_reply ON bbs_comment(replyCommentId, commentState, createTime);`（B-1） |
| A-P0-2 | `db/migration/V7:14`、`V10:5-16`、`V19:21-35`、`V24:6-24`；`bbs_remind`/`bbs_score_record` 无 DDL | 索引迁移链断裂（详见第 0 节）：语法不兼容 MySQL 8.4 + V19 列名/表名错误 + 遗留表不受控 | 不是单点慢，而是**一批高频索引可能根本不存在**：通知列表/未读 count、私信分页、@提及昵称查询等在数据量增长后全部退化为全表扫描；新环境 Flyway 直接启动失败 | ① 用第 5 节 SQL 盘点实际索引；② 按 B 表出 V38（照抄 V32/V35 的 information_schema 探测 + PREPARE/EXECUTE 动态风格）；③ 为 `bbs_remind`/`bbs_score_record` 补 baseline 快照 DDL |
| A-P0-3 | `server/feige-service/.../payment/service/impl/PaymentServiceImpl.java:2131-2171`（reconcileErrandFulfillment，每 10 分钟，`PaymentScheduledTasks.java:57-59`） | 对账查询 `WHERE payState=PAID AND orderType IN('ERRAND','ORDER') AND createTime<now-5min` **无时间上限、无 LIMIT**——所有历史已支付单永远重扫；循环内 `errandOrderService.getOne(orderPayNumber=...)`，而 **`bbs_errand_order.order_pay_number` 无索引**（V1:294-296、V10 只有 school/publisher/applicant 组合） | 累计 10 万笔已支付订单时：每 10 分钟扫 10 万行 + 循环 10 万次 `order_pay_number` 全表扫描（= 10 万 × 全表）；任务越跑越重直到拖垮主库 | ① 查询加收敛条件（如 `updateTime > now-1h` 或排除已履约状态）+ `LIMIT 200`；② `CREATE INDEX idx_errand_pay_number ON bbs_errand_order(order_pay_number);`（B-6） |

### P1（明显变慢）

| # | 位置 | 问题 | 影响量化 | 建议修法 |
|---|---|---|---|---|
| A-P1-1 | `ContentServiceImpl.java:337-360`（getHomeContents）；缓存仅覆盖匿名 hot 第一页（`ContentController.java:148`） | hot/recommend 用 `wrapper.last("ORDER BY (LOG10(...)-TIMESTAMPDIFF(...)) DESC")` 对**全校全部帖子逐行计算表达式 + filesort**，无法走任何索引；recommend 还叠加 `RAND(seed)`；首页默认 tab 就是 recommend（mini `pages/index/index.vue:248`），**recommend 无任何缓存** | 帖子 10 万行时单次请求 CPU 数百 ms；高峰数百 QPS 的首页 → DB CPU 饱和、连接池排队（可感知的全站变慢） | 预计算 `hot_score` 冗余列（发帖/点赞/评论时增量更新，定时衰减刷新）+ `(schoolId, contentState, hot_score)` 索引；或 recommend 流结果按 school 分桶缓存 30~60s |
| A-P1-2 | `MybatisPlusConfig.java:121`（PaginationInnerInterceptor 无 maxLimit）；仅 5/45 个控制器夹紧 pageSize（Remind/Operation/Search 等） | 公共端点 `pageSize` 直通 DB。例：`ContentController.java:99`（首页，@PublicApi）、SecondhandController、ChatController 等 | `pageSize=100000` 一次拉全表 + 大 JSON 序列化，单请求即可打满带宽/内存；脚本党 60 次/分钟限流内可反复触发 | 全局兜底：`PaginationInnerInterceptor#setMaxLimit(100L)`；公共端点再逐个夹紧 |
| A-P1-3 | `ContentServiceImpl.java:721-730`、`SearchServiceImpl.java:84-101,113-120`、`SecondhandServiceImpl.java:108` | 搜索降级 `LIKE '%kw%'` 命中 `title` + **`contentText`（TEXT 大列）**，前缀通配必全表扫；且 **ES 可用时 total 仍回 MySQL 跑同一 LIKE count**（SearchServiceImpl:100、ContentServiceImpl:687-695）。ES 启用是双条件开关（AGENTS.md），默认很可能是 MySQL 降级 | 帖子 10 万行、contentText 平均 1KB 时，每次搜索扫描数百 MB；搜索高峰期 buffer pool 被冲穿，殃及所有查询 | ① ES 关闭期改为 FULLTEXT(ngram) 索引查询；② ES total 直接取 ES 返回（去掉 MySQL count 回退）；③ 二手搜索 `order_title` 同样加 FULLTEXT 或前缀约定 |
| A-P1-4 | `ChatMapper.java:20-27`（selectChatListPage）；`ChatServiceImpl.java:100-111`（pageMessages） | 会话列表每请求对**该用户全部消息**做 `ROW_NUMBER() OVER (PARTITION BY chaterId ORDER BY createTime DESC)` + 外层再排序；`bbs_chat` 只有 `idx_userId` 单列（V1:253），V19 的 `(senderId,receiverId,createTime)` 与本查询谓词（userId+chatterId）不匹配 | 单用户 5 万条消息时，打开会话列表 = 每次物化+排序 5 万行（数百 ms）；高频聊天场景高峰期 DB 直接排队 | `CREATE INDEX idx_chat_user_chatter_time ON bbs_chat(userId, chatterId, createTime);`（B-3）覆盖 pageMessages/markAsRead/deleteConversation；窗口查询再用 `(userId, createTime)`（B-4）；长期：会话维度 last_message 冗余表（见 C-7） |
| A-P1-5 | `SignUpServiceImpl.java:286-296`（getMyActivities） | `WHERE userId=? ORDER BY createTime` 但 `bbs_signupinfo` 只有 `idx_signupinfo_activity(activityId)` 与 `uk(activityId,userId)`（V32:65-80）——**userId 为前导的索引不存在** | 报名表 50 万行时"我的活动"每次全表扫 | `CREATE INDEX idx_signupinfo_user_time ON bbs_signupinfo(userId, createTime);`（B-10） |
| A-P1-6 | `SecondhandServiceImpl.java:99-134`（pageSecondhandWithPrice） | 市场列表 `WHERE order_state=0 AND school_id=? ORDER BY update_time DESC`；仅有单列 `idx_school_id`（V1:379）+ `(publisher_id,order_state)`（V7，服务于"我的发布"）→ 每页都 filesort | 商品 10 万行时首页列表每次排序数万行；二手是高频首屏 | `CREATE INDEX idx_secondhand_school_state_time ON bbs_second_hand_order(school_id, order_state, update_time);`（B-7） |
| A-P1-7 | `ScoreRecordServiceImpl.java:186-212`（pageAllRecords，管理端积分流水） | 每次分页先 `SELECT userId FROM bbs_user WHERE schoolId=?` 全量拉 2 万个 ID，再 `IN (2万个)` 查流水 | IN 2 万值：优化器退化、内存膨胀、每页都重复执行 | `bbs_score_record` 补 `school_id` 冗余列+索引，或 SQL JOIN；至少把 userIds 查询缓存 5 分钟 |
| A-P1-8 | `RemindServiceImpl.java:38-46,67-75`（pageReminds/getUnreadCount）；`pages/message/index.vue:199`（30 秒轮询 unread） | 通知列表 `WHERE userId=? ORDER BY createTime`、未读 `WHERE userId=? AND state=0`；`bbs_remind` 索引不受版本控制（V19 指错列，见第 0 节），大概率缺复合索引；且前端每 30 秒/用户 count 一次 | 通知表 100 万行时：每次轮询 = count 全表扫；2 万活跃用户 × 2 次/分钟 = 数百 QPS 全表扫描 | `CREATE INDEX idx_remind_user_state ON bbs_remind(userId, state);` + `idx_remind_user_time(userId, createTime);`（B-5）；中期改 Redis 计数器（C-5） |
| A-P1-9 | `TopicService.java:221-236`（evictHotTopicCache，发帖/订阅路径调用） | 每次带话题发帖都 `SCAN feige:topic:hot:*` 遍历**整个 Redis keyspace** | Redis 100 万键时每次发布 SCAN 全库一遍；高峰发帖 50/s → Redis CPU 空转明显，拖慢所有缓存读写 | 话题缓存键按 schoolId 可枚举（`feige:topic:hot:{schoolId}`），直接 DEL 已知键；或放弃主动失效改 60s 短 TTL |
| A-P1-10 | mini `pages/content-detail/index.vue:484-499`（enrichCommentAuthors）+ 后端 `UserServiceImpl.java:402-446`（getPublicUserInfo） | 评论列表不返回作者昵称/头像，前端对一页 20 条评论**逐个调 getPublicUserInfo**（并发限 4，仍是 20 次 HTTP 往返） | 评论一页加载 = 详情 + 评论 + 20 次资料请求；后端虽有 5 分钟 Redis 缓存，网络往返 RTT × 20 直接拉长详情页可交互时间 1~3s | 后端评论接口批量返回作者字段（一次 JOIN），或提供 `POST /v1/user/public/batch` 批量接口（前端已有去重+缓存逻辑，改动小） |

### P2（优化项）

| # | 位置 | 问题 | 建议 |
|---|---|---|---|
| A-P2-1 | `HotPostServiceImpl.java:59-73`（getHotPost） | 循环内逐条 `contentService.getById(h.getContentId())` 校验热帖库状态——经典 N+1；热帖接口每次请求都跑 | 一次 `listByIds` + 内存过滤（同文件 179 行已有正确示范） |
| A-P2-2 | `ContentServiceImpl.java:1084-1103`（syncSingleContentLikeRecords） | 点赞/收藏定时对账循环单条 `insert`/`deleteById`（每 5 分钟，脏帖子×成员数） | 改批量 insert（`saveBatch`/多值 INSERT）+ 单条 `DELETE ... IN (...)`（降级路径 1185-1189 已是批量写法，统一即可） |
| A-P2-3 | `UserLevelServiceImpl.java:249-283`（autoAwardByCondition，每次发帖/评论/被赞触发） | 每次互动对每个候选勋章跑一次 `selectCount(user_badge)`（勋章 8+ 枚 × 每次互动） | 勋章定义表全量缓存（静态数据）；用户已获勋章一次查入内存再判断 |
| A-P2-4 | `AnalyticsController.java:60-80` | 埋点批量上报循环内逐条 `rightPush` + 每条重复 `expire`（N 次 Redis 往返/批） | pipeline 或单次 `rpshAll` + 一次 expire |
| A-P2-5 | `CommentServiceImpl.java:375-400`、`ContentServiceImpl.java:432-454`（parseMentionsAndNotify） | 每个 @昵称单独 `getOne(nickName=?)`；nickName 索引存在性未证实（V19 可能未生效） | 随 B-11 建 `idx_user_nickName`；提及数通常 ≤3，建索引后可接受 |
| A-P2-6 | `ContentServiceImpl.java:1230-1258`（getHotTopicTags 缓存未命中时） | 全量拉取该校全部帖子的 topicTags 到 JVM 内存聚合（每校每小时一次） | 用 `bbs_topic.post_count`（已有冗余计数）直接 ORDER BY 取 TopN，删除内存聚合 |
| A-P2-7 | `ContentServiceImpl.java:1204-1210`（searchByTopicTag） | `CONCAT(',',REPLACE(topicTags...),',') LIKE '%,tag,%'` 列上函数 → 全表扫 | 话题-帖子关系写入 `bbs_topic` 关联表，或冗余 topicId 列+索引 |
| A-P2-8 | `ErrandOrderServiceImpl.java:708-719`（pageMyErrand） | 不带 order_state 过滤，V10 的 `(publisher_id,order_state)`/`(applicant_id,order_state)` 复合索引用不上（缺前导列），回退单列索引+filesort | `(publisher_id, create_time)`、`(applicant_id, create_time)`（B-8 附注）或查询补 deleted/state 条件 |
| A-P2-9 | `UserLevelServiceImpl.java:103-110`（addGrowth，每次评论/点赞热路径） | getOrCreate 每次 1~2 条 SELECT + 1 条 UPDATE | user_level 行随注册预创建；或 60s 本地缓存"存在性" |
| A-P2-10 | mini `pages/chat/index.vue:287-303`（ensureItemDetails） | 聊天页商品卡片 `for...of await secondhandApi.detail(id)` 串行最多 10 个请求 | `Promise.all`（前端已有 itemCache 去重，只差并行化）；长期靠后端批量接口 |
| A-P2-11 | `AuthController.java:346-352` | TOTP enabled/secret/备用码键无 TTL（备用码"一次性"但未用即永存）；`WebSocketSessionRegistry` ONLINE_USERS 集合依赖正常关闭事件清理 | 备用码加 90 天 TTL；管理端数量有限，风险低，登记即可 |
| A-P2-12 | `BusinessGaugeUpdater.java:50-90`（每 5 分钟） | `selectCount(null)`（bbs_user 全表 count）+ 近期登录 count | 2 万用户无碍；用户规模上 50 万前改为 Redis 计数或信息缓存 |

---

## B 表：建议索引清单（实施前先跑第 5 节验证 SQL；建议合并为 V38，动态 information_schema 风格）

| # | 表 | 列 | 类型 | 理由（对应问题） | 服务的查询 |
|---|---|---|---|---|---|
| B-1 | bbs_comment | (replyCommentId, commentState, createTime) | 复合 | **必缺**：子评论查询全表扫（A-P0-1） | `/v1/comment/child/{id}` |
| B-2 | bbs_comment | (contentId, isMain, commentState, createTime) | 复合 | V10/V19 目标是 `(contentId,isMain,commentState)`，缺 createTime 尾列，最新排序仍 filesort；V10 与 V19 重复建了两次同列索引，V38 应去重 | 评论主列表（默认/热评排序） |
| B-3 | bbs_chat | (userId, chatterId, createTime) | 复合 | **必缺**：私信分页/标记已读/删会话均按 userId+chatterId（A-P1-4） | `pageMessages`/`markAsRead`/`deleteConversation` |
| B-4 | bbs_chat | (userId, createTime) | 复合 | 会话列表窗口函数至少按 userId+createTime 有序扫描（A-P1-4） | `selectChatListPage` |
| B-5 | bbs_remind | (userId, state) 和 (userId, createTime) | 复合×2 | 通知列表+未读 count（A-P1-8）；表 DDL 也不受控，需连 DDL 快照一起补 | `pageReminds`/`getUnreadCount`/`markAllAsRead` |
| B-6 | bbs_errand_order | (order_pay_number) | 单列 | **必缺**：支付回调/对账按订单号反查（A-P0-3） | `reconcileErrandFulfillment`、回调履约 |
| B-7 | bbs_second_hand_order | (school_id, order_state, update_time) | 复合 | 市场列表消除 filesort（A-P1-6） | 二手首页/搜索列表 |
| B-8 | bbs_errand_order | (school_id, order_state, is_public, create_time)；另 (publisher_id, create_time)/(applicant_id, create_time) | 复合 | 接单大厅消除 filesort；"我的跑腿"补齐排序索引（A-P2-8） | 大厅列表、我的发布/接单 |
| B-9 | bbs_pay_record | (payState, orderType, createTime) | 复合 | 对账任务扫描列（配合 A-P0-3 的收敛条件） | 支付补偿/对账三任务 |
| B-10 | bbs_signupinfo | (userId, createTime) | 复合 | **必缺**：我的活动全表扫（A-P1-5） | `getMyActivities` |
| B-11 | bbs_user | (nickName) | 单列 | @提及精确查询；V19 意图未证实生效（A-P2-5）；管理端 like 搜索仍走全表但 2 万行可接受 | `parseMentionsAndNotify` |
| B-12 | bbs_like_record | (content_id, record_type) | 复合 | 点赞同步对账按 contentId+recordType 整组读取；现 idx_content_id 需回表过滤 | `syncSingleContentLikeRecords`/`getLikeList` 反查 |

> 建议迁移版本：**V38__performance_indexes_verify.sql**（动态风格，模板照抄 `V34`/`V35`：information_schema 探测索引存在性→PREPARE/EXECUTE），同时在 `docs/operations/DATABASE-MIGRATIONS.md` 登记 V19/V24 中指错列的三条索引为"无效条目"。

---

## C 表：暂不动但需知晓（架构级）

| # | 事项 | 说明与时机 |
|---|---|---|
| C-1 | 私信双副本设计 | `sendMessage` 每条消息落 2 行（发送者/接收者副本，`ChatServiceImpl.java:72-92`），存储与索引体积×2 且无归档；量级过亿前设计会话摘要表 + 冷数据归档 |
| C-2 | 点赞/收藏以 Redis 为事实源 | Redis Set + 5 分钟定时对账（`syncLikeRecordsToDb`），墓碑键兜底；Redis 故障窗口内有丢失/幽灵数据风险。写路径已有 `bbs_like_record` 唯一键，长期应改为"DB 事实源 + Redis 只做缓存" |
| C-3 | 排序计算在 DB 内 | hot/recommend 表达式排序（A-P1-1）本质是缺物化层；数据量过 50 万帖必须预计算或迁 ES/召回服务 |
| C-4 | ES 双条件开关 | `--profile es` + `ES_ENABLED=true` 才启用，否则全站搜索静默降级为 LIKE 全表扫；建议 prod 强制启用或明确降级监控告警（当前降级只有 debug 日志） |
| C-5 | 未读数轮询 | 消息页 30s 轮询 `getUnreadCount`（COUNT 聚合）；应改 Redis 计数器（发通知 INCR、已读置 0），DB count 仅兜底 |
| C-6 | MyBatis-Plus OFFSET 深分页 | 所有 `Page` 均为 LIMIT offset,size 且 searchCount=true（每页双 SQL）；聊天气泡"上拉加载"在千页后会 O(offset) 退化。高频长列表（chat/comment）改游标分页（`WHERE id/pk < lastId`），前端已具备 hasMore 模式，改造面小 |
| C-7 | 会话列表窗口函数 | `ROW_NUMBER OVER (PARTITION BY chaterId)` 每请求全量物化；索引只能缓解不能消除，最终要 last_message 冗余表 |
| C-8 | 遗留表无 DDL（bbs_remind/bbs_score_record 等） | 新环境不可重建，属于灾备恢复盲区；随 P0-2 一并补 baseline 快照 |
| C-9 | 前端评论作者富化协议 | 根因是评论 API 不返回作者字段（C 表备案 A-P1-10 的架构解）；mini 首包体积健康（dist 主包 <1.5MB，package_trade 335K/package_misc 506K 均低于 2M 限额；仅 `pages/dynamic/index.js` 120K 偏大，关注增量） |

---

## 5. 实施前验证 SQL（只读，生产/预发各跑一次）

```sql
-- ① B 表目标索引是否已存在
SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) COLS
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('bbs_comment','bbs_chat','bbs_remind','bbs_errand_order',
                     'bbs_second_hand_order','bbs_pay_record','bbs_signupinfo',
                     'bbs_user','bbs_like_record')
GROUP BY TABLE_NAME, INDEX_NAME ORDER BY TABLE_NAME;

-- ② V19/V24 宣称的索引（应为空或证实存在）
SELECT * FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND INDEX_NAME IN ('idx_chat_receiver_isRead','idx_remind_receiver_type_read',
                     'idx_collect_userId_contentId','idx_user_nickName',
                     'idx_chat_sender_receiver_time','idx_content_school_state_time');

-- ③ 无主键/无索引风险遗留表
SELECT TABLE_NAME, TABLE_ROWS FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('bbs_remind','bbs_score_record');

-- ④ 数据量摸底（决定优先级）
SELECT TABLE_NAME, TABLE_ROWS, ROUND(DATA_LENGTH/1024/1024) MB
FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()
ORDER BY TABLE_ROWS DESC LIMIT 15;
```

---

## 附：本次审计覆盖的关键文件

- 内容/评论：`server/feige-service/.../content/service/impl/{ContentServiceImpl,CommentServiceImpl,AdmireServiceImpl,HotPostServiceImpl,SearchServiceImpl,TopicService}.java`
- 私信/通知：`.../social/service/impl/ChatServiceImpl.java`、`.../social/mapper/ChatMapper.java`、`.../operation/service/impl/RemindServiceImpl.java`、`feige-web/.../ws/{ChatWebSocketHandler,WebSocketSessionRegistry}.java`
- 交易/跑腿/支付：`.../trade/service/impl/SecondhandServiceImpl.java`、`.../errand/service/impl/ErrandOrderServiceImpl.java`、`.../payment/service/impl/{PaymentServiceImpl,PaymentScheduledTasks}.java`（task/）、`.../mq/{PaymentCallbackConsumer,NotificationConsumer}.java`
- 用户/成长：`.../user/service/impl/{UserServiceImpl,UserLevelServiceImpl,FocusServiceImpl}.java`、`.../social/service/impl/{SignUpServiceImpl,ScoreRecordServiceImpl}.java`
- DDL：`server/feige-web/src/main/resources/db/migration/V1,4,6,7,10,13,14,19,22,23,24,32,34,35,36,37`
- 前端：`apps/mini-program/src/pages/{index,content-detail,message,mine,chat}/index.vue`、`apps/mini-program/dist/`（构建产物 2.8MB，分包健康）

统计：P0=3，P1=10，P2=12，建议索引=12 条，架构级备忘=9 条；必修项 A 表合计 25 条。
