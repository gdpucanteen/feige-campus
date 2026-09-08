# R02 内容域 (domain/content) 深度审查报告

审查范围：`server/feige-service/src/main/java/com/feige/service/domain/content` 下全部 70 个 .java 文件（24 entity + 14 mapper + 15 service 接口/类 + 15 impl + util 3 + package-info），以及资源目录。
资源目录说明：`server/feige-service/src/main/resources` 下仅有 `application-sharding.yml` 与 `templates/`（代码模板），**不存在任何 MyBatis mapper XML** —— 本域 14 个 Mapper 全部为 `BaseMapper<T>` 空接口（无自定义 SQL、无 `${}` 注入面），故 XML 审查项为空。

所有结论均经过调用方（ContentController / SearchController / AdmireController / AuxiliaryController / CommentController / AdminContentController / AdminCommentController / ContentEnhancedController / WeChatController / EsIndexConsumer）、前端实际调用（apps/mini-program/src/services/api/content.ts、admire.ts、pages/content-detail/index.vue）与 DB 迁移脚本（V1__baseline.sql、V14、V19、V23、V24、V30）交叉验证。

---

### BUG-1 [P0] 微信文本机审结果字段解析错误，内容审核被完全绕过

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/WeChatContentModerationService.java` 行 139-155
- 现有代码：
  ```java
  JsonNode firstResult = detail.get(0);
  String strategy = firstResult.path("strategy").asText();
  int suggest = firstResult.path("suggest").asInt(); // 0=pass, 1=review, 2=block
  if (suggest == 2) { ... return new ModerationResult(false, "内容包含违规信息", label); }
  ```
- 问题：微信 msgSecCheck **version=2** 的响应中 `detail[].suggest` 是**字符串**（`"pass"/"review"/"risky"`），不是整数。Jackson 对非数值 TextNode 调用 `asInt()` 一律返回 0，因此 `suggest == 2` 永远不成立 —— 任何违规文本都会走到 `return new ModerationResult(true, "pass", null)`。同仓库 `WeChatController.java` 行 220 处理同一 API 体系的异步回调时用的是字符串比较（`"risky".equals(suggest)`），证实字段语义为字符串。触发条件：任何帖子/评论发布（publishContent、publishComment 均调用 `contentSecurityService.checkText`）。后果：号称 "P0-2 Fail-Closed 机审" 的文本审核对违规内容 100% 放行（仅 API 报错/网络异常时才拒绝），涉政、色情等违规文本可自由发布，属内容安全底线失效。
- 修复：
  ```java
  String suggest = firstResult.path("suggest").asText("");
  if ("risky".equals(suggest) || "review".equals(suggest)) {
      // risky 直接拒绝；review 可按业务进人审队列
      ...
  }
  // 同时建议校验顶层 result.suggest（整体结论），而非只看 detail[0]
  ```

### BUG-2 [P0] 首页/搜索/时光机接口以客户端可控的 userId 参数做可见范围过滤，构成 IDOR 可窥探他人"仅自己可见"帖子

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java` 行 391-398（applyVisibilityFilter）、行 248-349（getHomeContents）、行 556-625（searchContents）、行 525-548（getHistoryContents）；`server/feige-web/src/main/java/com/feige/web/controller/ContentController.java` 行 103-114、190、173-179
- 现有代码（Controller）：
  ```java
  @RequestParam(required = false) String userId, ...
  String jwtUserId = (String) request.getAttribute("userId");
  if (jwtUserId != null && (userId == null || userId.isEmpty())) { userId = jwtUserId; }
  ```
  现有代码（Service，把该参数当"查看者"）：
  ```java
  wrapper.and(w -> w.eq(Content::getVisibleRange, 0)
          .or().eq(Content::getUserId, viewerUserId));
  ```
- 问题：`/v1/content/home`（@PublicApi，匿名可访问）、`/v1/content/search`、`/v1/content/history` 均接受客户端传入的 `userId` 查询参数；只有当参数为空时才回填 JWT 身份，**参数非空时原样透传**给可见性过滤，即攻击者可指定任意受害者 ID 充当"查看者"。触发条件：`GET /v1/content/home?userId=<victim>`（无需登录）或登录后传他人 ID。后果：受害者所有 `visibleRange!=0`（仅自己可见）的帖子直接进入信息流/搜索结果；同一参数还控制关注流（`requestType=follow` 可看受害者的关注时间线）和拉黑过滤，属未授权隐私泄露。
- 修复：Service 层可见性/关注流/拉黑一律以 JWT 解出的身份为准，删除 `userId` 请求参数或忽略之：
  ```java
  // ContentController: 移除 @RequestParam userId，强制
  String userId = (String) request.getAttribute("userId"); // 匿名则 null
  ```

### BUG-3 [P0] ES 搜索结果可见性过滤是无效操作（visibleRange 未入 ES 索引，反序列化恒为 0），私有帖经 /v1/content/search 泄露

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java` 行 561-594；`server/feige-service/src/main/java/com/feige/service/domain/ai/service/impl/EsSearchServiceImpl.java` 行 144-163（索引 doc 字段）与行 306-308（`objectMapper.convertValue(sourceObj, Content.class)`）
- 现有代码：
  ```java
  // P0-4: 可见范围过滤 — ES 索引不含可见性字段，结果集中剔除非本人仅自己可见帖
  List<Content> filtered = new java.util.ArrayList<>(esResults);
  filtered.removeIf(c -> c.getVisibleRange() != 0
          && (viewerId == null || !viewerId.equals(c.getUserId())));
  ```
- 问题：注释自己承认 "ES 索引不含可见性字段"，`indexContentInternal` 写入的 doc 仅含 contentId/title/contentText/userId/plateId/schoolId/contentState/upNum/createTime/titleSuggest —— 没有 `visibleRange`。搜索时 `_source` 反序列化回 Content，`int visibleRange` 默认 0，因此 `c.getVisibleRange() != 0` 恒为 false，**removeIf 一条都剔不掉**。而 publishContent 对所有帖子（含仅自己可见）都投递 INDEX 消息入 ES。触发条件：ES 开启时任意用户走 `/v1/content/search`。后果：他人"仅自己可见"帖子出现在搜索结果中（P0-4 防线形同虚设）。
- 修复（任选其一，推荐 1+2 双保险）：
  1. 索引时写入 `visibleRange`，ES 查询 filter 增加 `term: {visibleRange: 0}`（再用 should{userId: viewer} 放行本人）；
  2. 检索后按 contentId 批量回查 DB（`listByIds`）以 DB 的 visibleRange/userId 做权威过滤，替换现在对空字段的判断。

### BUG-4 [P0] SearchService.searchContent 完全没有可见范围过滤，ES 与 MySQL 两条路径均泄露"仅自己可见"帖子

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/SearchServiceImpl.java` 行 57-87（ES 路径直接 `result.put("list", esResults)`）、行 256-273（mysqlSearch 无 applyVisibilityFilter）；入口 `server/feige-web/src/main/java/com/feige/web/controller/SearchController.java` 行 40-55
- 问题：系统存在两个并行的帖子搜索入口 —— `/v1/content/search`（ContentServiceImpl.searchContents，有可见性过滤意图）与 `/v1/search/content`（SearchServiceImpl.searchContent，被 SearchController 使用）。后者对 ES 结果**原样返回**，MySQL 降级查询也只过滤 schoolId+contentState，从未过滤 `visibleRange`（也未使用入参 userId，形同虚设）。触发条件：任意登录用户 `GET /v1/search/content?keyword=x`。后果：同校内所有用户的私密帖（contentText 全文在 ES `_source` 中）被任意用户检索到。
- 修复：在 searchContent 的 ES 结果与 mysqlSearch 中复用 `applyVisibilityFilter` 同等逻辑（MySQL 加 `wrapper.and(w -> w.eq(visibleRange,0).or().eq(userId,viewer))`；ES 路径按 BUG-3 修复后按 viewer 过滤），userId 从 JWT 取，不用客户端参数。

### BUG-5 [P1] 用户主页帖子接口不过滤"仅自己可见"帖子，任何人可翻看他人私密帖

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java` 行 628-639；入口 `ContentController.java` 行 204-222（`/v1/content/user/{targetUserId}`，targetUserId 任意）、`SearchController.java` 行 58-71（`/v1/search/user-content`）
- 现有代码：
  ```java
  wrapper.eq(Content::getUserId, userId)
         .ne(Content::getContentState, ContentState.TAKEN_DOWN.getCode());
  if (schoolId > 0) { wrapper.eq(Content::getSchoolId, schoolId); }
  ```
- 问题：只排除已下架，未过滤 `visibleRange!=0`（也未排除 FOLDED/PENDING_REVIEW）。targetUserId 为路径参数、无本人校验。触发条件：`GET /v1/content/user/<任意用户>`。后果：他人"仅自己可见/折叠"帖在主页完整展示（标题+正文），与 P0-4 声明的隐私语义冲突。
- 修复：增加查看者参数（JWT）并加 `and(w -> w.eq(visibleRange,0).or().eq(userId,viewer))`；同时 `ne(contentState, TAKEN_DOWN)` 建议改为 `eq(contentState, NORMAL)` 或补 FOLDED 过滤。

### BUG-6 [P1] 收藏列表数据源与收藏写入路径不一致，"我的收藏"永远为空

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java` 行 804-813（toggleCollect 只写 Redis `feige:collect:content:*`，经定时同步落 `bbs_like_record`）与 行 1091-1121（getCollectList 查 `bbs_admire` 且 `isContent=2, isLike=1`）；入口 `ContentController.java` 行 260-267（收藏按钮）与 行 450-459（`/my-collects`）
- 证据链：前端收藏按钮 `pages/content-detail/index.vue:529` 调 `contentApi.collect` → `POST /v1/content/{id}/collect` → toggleCollect（仅 Redis Set + LikeRecord 同步表）；**全代码库无任何路径向 `bbs_admire` 写入 isContent=2 的记录**（AdmireServiceImpl.toggleLike 支持 isContent=2，但前端无调用，仅测试引用）。触发条件：用户收藏任意帖子后打开"我的收藏"。后果：列表恒为空，收藏功能端到端失效；`bbs_like_record` 里的收藏数据成了无人读取的孤岛。
- 修复：getCollectList 改为查询 `bbs_like_record`（`recordType=1`，表已有 `uk_user_content_type` 唯一键与 `idx_like_user_content` 索引），按 createTime 倒序分页后回查 Content；或让 toggleCollect 同步写 bbs_admire(isContent=2)。两套状态只能保留一套。

### BUG-7 [P1] 点赞状态双存储脑裂：详情页点赞状态查询走另一套 key/表，永远返回 false，"我的点赞"同样为空

- 文件：`ContentServiceImpl.java` 行 703-760（likeContent 写 `feige:like:content:*` + upNum + bbs_like_record，从不写 bbs_admire）、行 1128-1157（getLikeList 查 bbs_admire isContent=1）；`AdmireServiceImpl.java` 行 65-132（写 `feige:admire:like:content:*` + bbs_admire）；前端 `content.ts` 行 35（点赞用 `/v1/content/{id}/like`）与 行 41（状态检查用 `/v1/admire/check`）、`pages/content-detail/index.vue` 行 467（`liked.value = await contentApi.checkLike(...)`）与 行 524（点赞调 contentApi.like）
- 问题：同一个"点赞帖子"动作存在两套互不相通的状态（Redis key、DB 表都不同）。小程序点赞走 contentService 路径，而刷新页面时状态检查走 admireService 路径 —— 两者 key 不同（`feige:like:content:` vs `feige:admire:like:content:`）、表不同（`bbs_like_record` vs `bbs_admire`）。触发条件：用户点赞任意帖子后重新进入详情页。后果：点赞状态显示回未点赞（与本地 `liked` 乐观更新冲突）；`/v1/content/my-likes` 恒为空；`upNum`（contentService 路径递增）与 bbs_admire 行数也互不对账。
- 修复：收敛为单一事实源 —— 推荐 admire/check 废弃或改为读 `feige:like:content:*` + `bbs_like_record(recordType=0)`；getLikeList 同步改读 bbs_like_record；`/v1/admire/like` 若保留必须与 likeContent 写同一存储。

### BUG-8 [P1] 版主删除帖子端点永远 403：deleteContent 内部作者校验与版主权限自相矛盾

- 文件：`server/feige-web/src/main/java/com/feige/web/controller/ContentController.java` 行 474-490；`ContentServiceImpl.java` 行 643-656
- 现有代码（Controller）：
  ```java
  if (!plateModeratorService.canManageContent(userId, content)) throw ...无版主权限;
  contentService.deleteContent(contentId, userId);
  ```
  现有代码（Service）：
  ```java
  if (!java.util.Objects.equals(content.getUserId(), userId)) {
      throw new BusinessException(ErrorCode.CONTENT_NO_PERMISSION, "无权删除他人帖子");
  }
  ```
- 问题：moderate-delete 先校验"调用者是板块版主"，随后 deleteContent 又要求"调用者是帖主"。版主 ≠ 帖主（是帖主就不需要版主端点），因此该端点对真正的版主必然抛"无权删除他人帖子"。触发条件：版主对他人帖子调用 `DELETE /v1/content/{id}/moderate-delete`。后果：版主删除功能 100% 失效（同组 moderate-top/special/fold 因底层方法无作者校验而正常，唯独删除坏了）。
- 修复：为 deleteContent 增加受信任的内部重载（跳过作者校验，仅由已鉴权的版主/管理员路径调用），或在 Controller 中改用 `updateContentState(contentId, TAKEN_DOWN)` 类管理逻辑并记录操作人。

### BUG-9 [P2] 搜索 total 统计 SQL 的 OR/AND 优先级错误：标题命中的其他学校/已下架帖子被计入总数

- 文件：`SearchServiceImpl.java` 行 70-77
- 现有代码：
  ```java
  new LambdaQueryWrapper<Content>()
      .like(Content::getTitle, keyword)
      .or().like(Content::getContentText, keyword)
      .eq(Content::getSchoolId, schoolId)
      .eq(Content::getContentState, 0)
  ```
- 问题：生成的 SQL 为 `WHERE title LIKE ? OR content_text LIKE ? AND school_id=? AND content_state=0`，AND 优先级高于 OR，等价于 `(title命中) OR (正文命中 AND 本校 AND 正常)`。标题命中的**其他学校**、**已折叠/已下架**帖子全部计入 total。对照同文件 globalSearch 行 223（正确地用 `.and(w -> w.like.or().like())`）可见是遗漏。触发条件：ES 返回整页结果时用该查询补 total。后果：分页总数虚高、翻页出现空页；跨校标题数泄露（仅计数，无内容）。
- 修复：
  ```java
  .and(w -> w.like(Content::getTitle, keyword).or().like(Content::getContentText, keyword))
  .eq(Content::getSchoolId, schoolId)
  .eq(Content::getContentState, 0)
  ```

### BUG-10 [P2] 点赞/收藏 Redis→DB 同步以 Redis 为唯一事实源：脏标记竞态丢更新，Redis 数据丢失时反向清空 DB 备份

- 文件：`ContentServiceImpl.java` 行 848-877（syncLikeRecordsToDb）、行 886-931（syncSingleContentLikeRecords 删除分支 行 920-925）、行 722-729（likeKey 无 TTL）
- 问题：a) 任务先 `members("feige:like:dirty")`、同步完后 `delete("feige:like:dirty")` —— 期间发生的点赞/取消会重新 SADD 同一 contentId，随整键删除一起被清掉，该次变更永久丢失（直到该帖下一次点赞）。b) 同步逻辑"DB 中有但 Redis 中没有的记录删除"：`feige:like:content:*` 无 TTL 却也无持久化保障，一旦 Redis 故障切换/误清空，members 返回空集，下次同步会把该帖**全部** bbs_like_record 行删光 —— 与该表"防止 Redis 重启后点赞数据丢失"（BUG-P2-1 注释）的设计目的正好相反；且 bbs_content.upNum 不参与对账，点赞数与记录数永久背离，用户可重复点赞继续推高 upNum。
- 修复：脏标记改用 `SREM`(逐个处理成功后移除单个成员) 而非整键 DELETE；同步删除 DB 前校验该 like 键在 Redis 中确实存在（`hasKey`），键不存在（可能 Redis 丢数据）时跳过删除并告警，以 DB 为准重建 Redis。

### BUG-11 [P2] 删除评论无状态前置校验：重复/并发删除重复扣减 commentNum；管理员删除/恢复完全不维护计数

- 文件：`CommentServiceImpl.java` 行 312-338（deleteComment）；`AdminCommentController.java` 行 59-96（下架/删除/恢复）
- 问题：deleteComment 只校验存在与作者，不校验 `commentState==3`（已删）。二次删除（双击重发、并发两请求都读到 state=0）会把 commentNum 再减 1（有 GREATEST(0,...) 保底但不减为对应关系），childrenNum 同理；已删评论反复删会把正常计数扣穿。管理端 AdminCommentController.updateCommentState(0↔3) 与 deleteComment 则完全不增减 content.commentNum/主评论 childrenNum —— 用户删扣、管理员删不扣，计数随时间漂移。触发条件：对同一评论删除两次，或管理员下架/恢复评论。后果：帖子 commentNum、主评论 childrenNum 与真实可见评论数永久不符。
- 修复：deleteComment 增加 `if (comment.getCommentState() == 3) throw ...` 或 CAS update 带 `eq(commentState,0)` 条件、affected==0 即幂等返回；AdminCommentController 状态变更时同步 `commentNum = GREATEST(0, commentNum ± 1)`（0→3 减、3→0 加）。

### BUG-12 [P2] 投票接口在 Redis 不可用时静默成功，投票丢失

- 文件：`VoteServiceImpl.java` 行 72-73、行 128
- 现有代码：
  ```java
  Long added = redisTemplate.opsForSet().add(voteKey, userId);
  if (added != null && added > 0) { ... } // added==null 时什么都不做，方法正常返回
  ```
- 问题：`opsForSet().add` 在 Redis 连接异常时返回 null，代码将其与"已投过票(返回0)"同等对待 —— 直接跳过防重标记与 ticketNum+1，接口返回 200。对比同工程 likeContent（同场景抛 SYSTEM_ERROR）处理不一致。触发条件：投票瞬间 Redis 抖动。后果：用户以为投上了，实际票数与投票记录都未产生且无法重试（因为前端收到成功）。
- 修复：`if (added == null) throw new BusinessException(ErrorCode.SYSTEM_ERROR, "投票服务暂不可用");`

### BUG-13 [P2] 单选投票防重为 check-then-act 非原子，并发可双投

- 文件：`VoteServiceImpl.java` 行 61-68、76-80
- 问题：单选校验 `isMember(feige:vote:content:{contentId})` 与后续 SADD 不在同一原子操作中，也未有 Lua/DB 唯一约束兜底。触发条件：同一用户对同一单选帖的两个选项并发提交。后果：两个请求都通过校验、都 SADD 成功（不同 voteKey），单选被投两票且 ticketNum+2。
- 修复：把"检查 contentVoteKey + SADD voteKey"合并为一个 Lua 脚本（先 SISMEMBER contentKey，命中返回拒绝；否则同时 SADD 两 key），或 DB 落一张 (content_id,user_id) 唯一约束的投票流水表。

### BUG-14 [P2] createVote 不校验帖子存在性与归属，任何用户可向任意帖子挂任意数量投票

- 文件：`VoteServiceImpl.java` 行 129-159；入口 `AuxiliaryController.java` 行 118-132
- 问题：仅校验参数格式，不查询 contentId 是否存在、是否本人帖子、帖子状态。触发条件：登录用户 `POST /v1/auxiliary/vote/create?contentId=<他人帖子>` 循环调用（限流 5 次/5 分钟）。后果：可向他人帖子无限挂载投票项（getVotesByContentId 全量返回），污染他人帖子展示、刷 `bbs_vote` 表。
- 修复：createVote 内 `Content post = contentService.getById(contentId)`，为 null 或 `contentState!=NORMAL` 抛 NOT_FOUND；非帖主（或非管理员）抛 FORBIDDEN。

### BUG-15 [P2] 热帖推荐把"库内全部帖子"各刷一次阅读量；读数副作用被非浏览场景复用

- 文件：`HotPostServiceImpl.java` 行 52-71（循环 `contentService.getContentById(h.getContentId())`）、行 83-104（去重 check-then-act + 插入推送记录非原子）；根因 `ContentServiceImpl.getContentById` 行 505-520（每次调用无条件 `INCR feige:content:views:`，每 10 次回写 DB）；另一调用方 `EsIndexConsumer.doIndex`（feige-service/.../mq/EsIndexConsumer.java 行 79）同样触发
- 问题：getContentById 把"读数+1"副作用内嵌在查询里。热帖推荐为过滤失效帖会对热帖库**每一**条目调一次 getContentById —— 每次用户请求 /hot-post，全校所有热帖阅读量各 +1；ES 索引同步每条 INDEX 消息也 +1。另：推送去重为"查 pushed→过滤→随机→insert"非原子，并发请求可重复推送同一帖。触发条件：正常使用热帖推荐/发帖。后果：readNum/realReadNum 被系统性污染（推荐权重公式、热度排序均消费该指标），统计失真。
- 修复：拆分无副作用读取（如 `getById` + 仅校验状态）供热帖过滤/ES 索引使用；读数递增只保留在真正的详情浏览入口（或以 userId+contentId 幂等去重）。推送记录对 (userId,contentId) 加唯一约束 + DuplicateKeyException 幂等。

### BUG-16 [P2] 板块关注状态仅存 Redis 且整键 30 天 TTL，到期全员关注状态丢失、userNum 永久虚高

- 文件：`PlateServiceImpl.java` 行 87-131（toggleJoin）、行 144-148（isJoin 仅查 Redis）
- 问题：关注关系只写 `feige:plate:join:{plateId}` 这个**整键共享**的 Set，TTL 30 天且只在有人加入时续期。板块 30 天无人新加入 → 整键过期 → 所有成员 isJoin 变 false；之后任一用户"加入"又使 userNum+1，而 DB 的 userNum 从不与 Redis 对账（bbs_userplate 实体为空壳，无 DB 落地）。触发条件：低活跃板块（30 天无新关注）。后果：老用户关注状态集体消失、再次关注导致 userNum 持续虚高、首页/板块数据不一致。
- 修复：关注关系落 DB（启用 bbs_userplate 或新表，唯一键 (plateId,userId)），Redis 仅作 isJoin 缓存；提供 userNum 与 DB count 的定期对账。

### BUG-17 [P2] 话题体系：GET 接口自动建话题、订阅不校验话题存在、热门话题缓存失效 key 写死 limit=10

- 文件：`TopicService.java` 行 38-55（getOrCreateByName 查不到即 save）、行 74-103（toggleSubscribe 不校验 topicId 存在；update 影响 0 行被忽略）、行 68/87/99（固定 `redisTemplate.delete("feige:topic:hot:10")`）与 行 121（`cacheKey = "feige:topic:hot:" + limit`）；入口 `ContentEnhancedController.java` 行 111-116（`GET /v1/content/topics/by-name` 直接触发自动建）、行 137-140（limit 任意）
- 问题：a) 任何登录用户用任意新名词 GET by-name 即可无限创建 bbs_topic 行（无频控、无敏感词），刷表/污染话题墙；并发同名还会重复建（无唯一约束兜底）。b) 订阅不存在的 topicId：insert 订阅关系成功而 `subscribe_count+1` 的 update 匹配 0 行，产生孤儿订阅与错误计数。c) 帖数/订阅变化只清 `feige:topic:hot:10`，客户端传 `limit=20` 时拿到最长 10 分钟的陈旧缓存。
- 修复：by-name 仅查询、创建合并到发帖路径并加频控+敏感词；topic.name 加唯一索引 + DuplicateKey 幂等回查；toggleSubscribe 先 selectById 校验；失效改为按前缀 `feige:topic:hot:*` SCAN/维护 key 列表删除。

### BUG-18 [P2] 话题检索用 LIKE 子串匹配逗号分隔标签，跨标签误命中、话题计数虚高

- 文件：`ContentServiceImpl.java` 行 1013-1023（searchByTopicTag）、行 1273-1293（getTopicDetail）
- 现有代码：`.like(Content::getTopicTags, tag.trim())`
- 问题：LIKE '%tag%' 无词边界。标签 `考` 命中 `考研,实习`；标签 `实习` 也会命中 `毕业实习季,考研`。且 %/_ 未转义（参数化虽无注入，但语义错误）。触发条件：话题页/话题详情。后果：话题帖数统计偏大、A 话题混入 B 话题帖子。
- 修复：改用 `FIND_IN_SET(tag, REPLACE(topicTags,' ',''))` 或 `CONCAT(',', topicTags, ',') LIKE CONCAT('%,', tag, ',%')`；入库时保证标签无逗号空格。

### BUG-19 [P2] 敏感词库（P1-9）与反垃圾工具均为孤岛：getEnabledWords 无任何业务消费，内容发布链路不含本地敏感词过滤

- 文件：`SensitiveWordServiceImpl.java` 行 25-34；`util/SpamDetectionUtil.java`、`util/XssProtectionUtil.java`（全仓库 grep 无生产调用，仅测试）
- 问题：管理端可增删敏感词，但 publishContent/publishComment 只调微信机审（而其因 BUG-1 失效）与 jsoup XSS 清洗；`getEnabledWords` 在全仓库无生产调用方。触发条件：管理员录入敏感词后期望生效。后果：敏感词配置纯摆设；WeChat 未配置 AppID/AppSecret 时（getAccessToken 返回 null → checkText Fail-Closed）则**所有**发帖/评论被拒，敏感词库本应是降级过滤手段却不存在。
- 修复：发布链路接入本地敏感词 DFA/简单 contains 校验（读取 getEnabledWords 并加本地缓存），作为机审前置或降级方案；SpamDetectionUtil 在 publishComment/publishContent 中启用或删除死代码。

### BUG-20 [P2] AdmireService 点赞切换非原子：check-then-act 竞态 + 并发 DuplicateKey 未捕获返回 500 + Redis 不随事务回滚

- 文件：`AdmireServiceImpl.java` 行 71-76（先 SISMEMBER/DB count 再决定分支）、行 99-107（save 无 DuplicateKeyException 捕获）、行 88（SADD 在事务内先行，DB 失败回滚后 Redis 残留）
- 问题：与同类 ContentServiceImpl.likeContent 已改用 Lua 原子脚本不同，此处仍是"查→改"两步。并发双击：两请求同时判定"未赞"，第一个 save 成功、第二个撞 `uk_admire_user_target_content`（V30 迁移）抛 DuplicateKeyException → 全局 500（事务回滚但 Redis SADD 已生效，30 天 TTL 内 isLiked 虚假为 true）。触发条件：快速双击点赞/点赞+点踩并发。后果：偶发 500、Redis 与 DB 短期不一致。
- 修复：切换判定改为 Lua 原子脚本并以脚本结果为准；save 捕获 DuplicateKeyException 视为幂等成功；或 catch 后补偿 `redisTemplate.opsForSet().remove(likeKey, userId)`。

---

## 已覆盖文件清单

实体（24）：
- entity/Admire.java
- entity/BbsConfig.java
- entity/BlockRecord.java
- entity/Cate.java（空壳，仅 id/时间字段，无业务引用）
- entity/Comment.java
- entity/CommentKeyWord.java（空壳）
- entity/Content.java
- entity/ContentKeyWord.java（空壳）
- entity/CrossSchoolContent.java（空壳）
- entity/HotPostLibrary.java
- entity/HotPostUser.java
- entity/Inform.java
- entity/LikeRecord.java
- entity/Mark.java（空壳）
- entity/Plate.java
- entity/SearchRecord.java（空壳）
- entity/SensitiveWord.java
- entity/ShortUrl.java（空壳）
- entity/Topic.java
- entity/TopicSubscribe.java
- entity/UserContent.java（空壳）
- entity/UserPlate.java（空壳）
- entity/Vote.java
- entity/VoteResult.java（空壳）

Mapper（14，均为空 BaseMapper 接口，无自定义 SQL/XML）：
- mapper/AdmireMapper.java、BbsConfigMapper.java、BlockRecordMapper.java、CommentMapper.java、ContentMapper.java、HotPostLibraryMapper.java、HotPostUserMapper.java、InformMapper.java、LikeRecordMapper.java、PlateMapper.java、SensitiveWordMapper.java、TopicMapper.java、TopicSubscribeMapper.java、VoteMapper.java

Service 接口/独立服务（12）：
- service/AdmireService.java、BbsConfigService.java、BlockRecordService.java、CommentService.java、ContentSecurityService.java、ContentService.java、HotPostService.java、InformService.java、PlateModeratorService.java、PlateService.java、SearchService.java、SensitiveWordService.java
- service/TopicService.java（类即服务，已逐行审查：BUG-17）
- service/WeChatContentModerationService.java（已逐行审查：BUG-1）

Service 实现（12）：
- service/impl/AdmireServiceImpl.java（BUG-7、BUG-20）
- service/impl/BbsConfigServiceImpl.java（已逐行审查，内存缓存/明文 Base64 "加密"为既有设计，未列为 bug）
- service/impl/BlockRecordServiceImpl.java（已逐行审查，未发现需报告缺陷）
- service/impl/CommentServiceImpl.java（BUG-11）
- service/impl/ContentSecurityServiceImpl.java（已逐行审查；checkImageAsync "先发后审" 为注释明示的设计取舍，未列为 bug）
- service/impl/ContentServiceImpl.java（BUG-2/3/5/6/7/8/10/15/18）
- service/impl/HotPostServiceImpl.java（BUG-15）
- service/impl/InformServiceImpl.java（已逐行审查，CAS 状态机正确，未发现缺陷）
- service/impl/PlateServiceImpl.java（BUG-16）
- service/impl/SearchServiceImpl.java（BUG-4、BUG-9）
- service/impl/SensitiveWordServiceImpl.java（BUG-19）
- service/impl/VoteServiceImpl.java（BUG-12/13/14）

工具（3）：
- util/ImageProcessingUtil.java（已逐行审查；小图水印 x 可能为负属显示瑕疵，未列为 bug）
- util/SpamDetectionUtil.java（BUG-19，死代码）
- util/XssProtectionUtil.java（BUG-19，死代码）

其他：
- package-info.java

资源与关联验证文件（只读参考）：
- server/feige-service/src/main/resources（仅 application-sharding.yml 与 templates/*.java，**无 mapper XML**）
- 交叉验证：ContentController.java、SearchController.java、AdmireController.java、AuxiliaryController.java、CommentController.java、AdminCommentController.java、AdminContentController.java、ContentEnhancedController.java、WeChatController.java、EsIndexConsumer.java、EsSearchServiceImpl.java、JwtAuthenticationFilter.java、RequestAttributes.java、ImageUrlSerializer.java、ContentState.java、CommonConstants.java、db/migration V1/V14/V19/V23/V24/V30、apps/mini-program content.ts / admire.ts / content-detail/index.vue

**总计：20 项 —— P0 × 4、P1 × 4、P2 × 12。**
