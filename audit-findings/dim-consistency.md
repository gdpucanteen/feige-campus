# 维度审计：跨表数据一致性（dim-consistency）

- 审查对象：`server/`（feige-common / feige-service / feige-web，含 V1~V46 迁移 DDL）
- 审查方式：只读静态审计。所有 `file:line` 均为逐文件核对过的当前工作区行号。
- 边界声明（避免与既往轮次重复）：多租户/schoolId 缺列、索引缺失、性能类问题已在 dim-performance.md / v6-r1 / v8-r1 修复，本轮不报；二手收藏/浏览历史 Redis-only（V34 已迁 DB）、出价幂等（V45）、V39 抽奖核销码唯一键、V7-R1-3 自动开奖半提交卡死、V3/V4 已修的二手/组局/跑腿金额收口，均不再列入。
- 严重级口径：P1=可稳定复现的数据/资金错账路径；P2=特定触发条件（Redis 故障、并发、注销时序）下的漂移或缺口；P3=死计数/口径偏差/已声明权衡的对齐建议。

---

## A. 计数器漂移 Top 10

### A-1 [P1] 帖子点赞 upNum：Redis 丢失后 toggle 仅看 Redis，重复点赞/取消反加导致 upNum 虚高
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/ContentServiceImpl.java:872-929`（likeContent + TOGGLE_LIKE_SCRIPT :97-137）
- 机制：toggle 判定只在 Lua 脚本内 `SISMEMBER feige:like:content:{id}`，不回查 bbs_like_record（`isLiked` 有 DB 回退，但 toggle 路径不用它）。Redis 键丢失（重启/驱逐）后：
  1. 已点赞用户再点赞 → 脚本判"未点赞" → SADD + 返回 1 → `upNum = upNum + 1` 再次执行；bbs_like_record 同步侧 insert 撞 uk 被 DuplicateKeyException 吞掉，但 upNum 已多加；
  2. 更糟：已点赞用户想"取消" → 同样走新增分支 → 用户点"取消赞"反而变成"点赞"，upNum +1。
- 触发条件：Redis 数据丢失（无 AOF/快照兜底时重启即触发）+ 用户再次操作点赞按钮。
- 建议：TOGGLE_LIKE_SCRIPT 执行前先以 bbs_like_record 为准回填 Redis（或 toggle 前调 `isLiked` 同口径判定）；同步任务 `syncLikeRecordsToDb` 顺带按 `SELECT count(*) FROM bbs_like_record` 重算 upNum 对账。

### A-2 [P1] 评论点赞 upNum：feige:comment:like:* 为 Redis-only，无任何 DB 事实源
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/CommentServiceImpl.java:272-327`（likeComment），:236-242（liked 状态也只读 Redis）
- 机制：谁赞过评论只存在 `feige:comment:like:{commentId}`（30 天 TTL），DB 里仅有聚合列 `Comment.upNum`。Redis 键过期/丢失后：点赞集合清空 → 每个用户都可再赞一次 → upNum 按人头重复 +1；`liked` 展示态也永久变 false。与 A-1 不同，本条连重建的数据源都不存在。
- 触发条件：键 30 天 TTL 自然过期（必然发生）或 Redis 重启。
- 建议：评论点赞落库（复用 bbs_like_record 增加 recordType=2/目标类型，或新表），upNum 改由记录表对账；短期至少把 TTL 改为不过期并接受展示态丢失。

### A-3 [P2] bbs_topic.post_count 只增不减：删帖/下架不回减，热门话题排序永久虚高
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/TopicService.java:82-90`（incrementPostCount，仅发帖调用）；`ContentServiceImpl.java:819-838`（doDeleteContent）、`:842-869`（updateContentState）均无话题回减；消费方 `TopicService.java:161-164`（getHotTopics 按 post_count 排序）
- 机制：发布时逐标签 +1（失败不阻塞，容忍少计）；删除/下架/审核折叠不 -1。contentState 恢复路径（下架→正常）无重算，但因从未减过，计数只向上漂移。getTopicDetail（实时 count）与 getHotTopics（post_count）两口径会随时间分裂。
- 触发条件：任何删帖/下架行为（管理端日常操作）。
- 建议：doDeleteContent/updateContentState(TAKEN_DOWN) 按 topicTags 逐个 -1（GREATEST(0,…)`），恢复正常时 +1；或周期任务按 getTopicDetail 同款实时 count 重算 post_count。

### A-4 [P1] bbs_ratinglike 无唯一约束：两处 DuplicateKeyException 兜底是死代码，并发点赞双计 + 后续查询 500
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/rating/service/impl/RatingServiceImpl.java:256-268`（likeRating insert+catch）、`:280-310`（dislikeRating）；DDL `server/feige-web/src/main/resources/db/migration/V42__entity_table_baseline.sql:432-448`（仅普通 KEY idx_rating_user）
- 机制：代码注释"捕获唯一约束冲突"，但 DDL 无 UNIQUE(rating_id, user_id)，DuplicateKeyException 永不抛出。并发双击 → 插入两行 + `like_count` +2；此后 `selectOne(ratingId, userId)` 命中多行抛 TooManyResultsException，该评价的赞/踩接口永久 500。
- 触发条件：双击/并发请求（弱网重试即可）。
- 建议：`ALTER TABLE bbs_ratinglike ADD UNIQUE KEY uk_ratinglike_rating_user (rating_id, user_id);`（存量重复行先按 create_time 保留一行清理）；代码无需改动即自动生效。

### A-5 [P2] bbs_rating_object.average_score/rating_count 聚合口径含已删除/隐藏评价
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/rating/service/impl/RatingServiceImpl.java:187-192`（原生 SQL 子查询不带 `status=1 AND deleted=0`）
- 机制：评分写入后用原生 SQL 全量 AVG/COUNT 回写冗余聚合列；而列表/展示路径（getRatingList 等）按 `status=1` 且 @TableLogic 过滤。一旦有评价被删/隐藏，冗余列与事实源永久偏离（管理端删评不影响均分，均分虚高/虚低）。
- 触发条件：管理员删除/隐藏任一评价后再无新评分写入。
- 建议：子查询加 `WHERE object_id={0} AND status=1 AND deleted=0`；并补一个删除/隐藏评价时重算聚合的钩子（当前删评路径完全不重算）。

### A-6 [P2] UserLevel total_posts/total_comments/total_liked/growth_value 只增不减
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserLevelServiceImpl.java:107-132`（addGrowth 对 growthDelta<=0 && statDelta<=0 直接 return，无负向路径）；调用方 `AdmireServiceImpl.java:191`、`CommentServiceImpl.java:189`、`GrowthScoreEventListener.java:38`、`SignServiceImpl.java:124`
- 机制：删帖不回退 total_posts/growth、删评论不回退 total_comments、取消点赞不回退 total_liked。等级"CAS 只升不降"是显式设计，但 total_* 是用户成长档案统计列，与事实源单向偏离。
- 触发条件：删帖/删评/取消点赞。
- 建议：若产品语义即"累计成就"则在列注释/接口文档声明；否则在 deleteContent/deleteComment/toggleLike(cancel) 补 statDelta 负值调用（addGrowth 需放开负号白名单）。

### A-7 [P3] bbs_plate.upNum/downNum/contentNum 死计数列，且板块列表按恒 0 的 upNum 排序
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/PlateServiceImpl.java:60-66`（createPlate 初始化 0，全仓再无更新点），`:85`（getPlateList `orderByDesc(Plate::getUpNum)`）
- 机制：发帖/点赞从不回写板块计数，三列永远为 0；板块"热门排序"退化为按主键序/插入序。
- 触发条件：必然（上线即漂移）。
- 建议：要么周期任务按 bbs_content 聚合回填，要么删列并把排序改为 `count(bbs_content)` 或近期发帖时间。

### A-8 [P1] 投票 ticketNum：防重集合 Redis-only 且无投票明细表，Redis 丢失后重复投票 + 计数虚高
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/VoteServiceImpl.java:90-140`（vote：Lua 防重 + `ticketNum = ticketNum + 1`，DB 更新失败会回滚 Redis，但反向"Redis 丢失"无防护）
- 机制：`feige:vote:{voteId}` / `feige:vote:content:{contentId}` 是唯一防重事实源（VoteResult 实体无任何读写方，bbs_voteresult 未接线）。Redis 键丢失 → 用户可重复投票 → ticketNum 每次 +1，无任何对账基准。
- 触发条件：Redis 重启/键驱逐（防重键 TTL 30 天）。
- 建议：投票明细落库（bbs_voteresult 本就为此设计：voteId+userId+option 唯一），ticketNum 改 count 对账；短期至少防重键永不过期 + 持久化。

### A-9 [P3] sign_up_activity.current_count 允许"已核销后取消"扣减，核销数可大于报名计数
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SignUpServiceImpl.java:139-161`（cancelSignUp 接受 state∈{0,1}，state=1 已核销也可取消并 `current_count-1`）
- 机制：组织者核销（state=1）后参与者仍可调取消接口 → current_count 减一、名额回流；`countCheckedIn`（state=1 计数）与 current_count 出现"核销 5 人 > 报名计数 4 人"的倒挂。记录与计数本身同步（都改了），属语义不对称而非双写错账。
- 触发条件：核销后的用户主动取消。
- 建议：取消白名单收窄为 state=0；state=1 的退出走"作废"语义不回流名额。

### A-10 [P2] bbs_userplate 退出判定只用 Redis：键丢失后用户永远无法退出板块
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/PlateServiceImpl.java:146-176`（toggleJoin 以 `SREM feige:plate:join:{plateId}` 返回值判定"是否已加入"，键不存在即视为"未加入"走加入分支）
- 机制：r02 BUG-16 已把事实源迁到 bbs_userplate，但 toggle 方向判定仍依赖 Redis。键丢失（30 天 TTL :208 或重启）后，DB 中有关注关系的用户点"取消关注" → SREM 返回 0 → 走加入分支 → userPlate insert 撞 uk → DuplicateKeyException 幂等 `return true`（:187-191）→ 接口返回"已关注"，取消永远不生效（直到 isJoin 回填缓存）。加入方向无漂移（DB 幂等拦截了 userNum 重复 +1）。
- 触发条件：Redis 键丢失 + 用户取消关注。
- 建议：toggleJoin 先查 bbs_userplate 判定方向，Redis 仅作加速；或 SREM 返回 0 时回查 DB 再决定分支。

**已核对无漂移项（不再列入 Top10）**：party num_join（join/leave/kick 全 CAS + GREATEST，Bug#8/52/53/97 已修）；lottery current_participants（state=0 守卫 + 事务回滚）；sign_up 报名占位（原子 increment + 事务回滚，S7/BUG-16 已修）；exchange stock/quota（CAS + Lua 占位 + 回滚补偿）；secondhand favorite/want（V34/V43 已落 DB）；user scores（规则表定价 + 幂等 + CAS 扣减）；wallet/refundAmount（既往资金轮已覆盖）。

---

## B. 孤儿引用与注销缺口

### B-1 [P1] 删帖/下架后评论仍可正常分页读取与点赞（孤儿可见性）
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/CommentServiceImpl.java:219-232`（pageMainComments 仅按 contentId+commentState=0 查询，无帖子状态联查）、`:260-266`（getChildComments 同）；删帖入口 `ContentServiceImpl.java:819-824` 仅置 contentState=TAKEN_DOWN
- 机制：帖子删除后 loadContentBase 404，但评论 API 不知道帖子已删：知道 contentId 的任何人仍可翻全量评论、点赞评论（likeComment 仅校验评论存在）。举报/隐私诉求场景（作者删帖即希望内容消失）不成立。
- 触发条件：删帖后携带原 contentId 调评论接口。
- 建议：pageMainComments/getChildComments 前置校验帖子 contentState=NORMAL（或联表过滤）；删除帖子时顺带批量置评论 commentState=3（保留审计可查）。

### B-2 [P2] 删除主评论后子评论成幽灵：仍计数、仍可查
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/content/service/impl/CommentServiceImpl.java:331-363`（deleteComment 只置主评论 state=3，commentNum-1；子评论 state=0 原样保留，childrenNum/公共 commentNum 均不调整）
- 机制：子评论仍占 commentNum 名额（计数一致性侥幸成立：子评论确实还在），但 getChildComments 仍返回它们，UI 呈现"挂在已删除评论下的回复树"；子评论的点赞/通知链路照常工作。
- 触发条件：删除任何有回复的主评论。
- 建议：主评论删除时级联置子评论 state=3 并按子评论数追加扣减 commentNum；或 getChildComments 联查父评论 state。

### B-3 [P1] 用户注销无在途跑腿单处理：发布者注销后 ACCEPTED 单永久无确认出口
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java:641-704`（deleteAccount 仅匿名化用户行+清缓存/token）、`:713-731`（processPendingDeletions 仅 3→4）；跑腿侧唯一超时任务 `ErrandOrderServiceImpl.java:831-866`（cancelExpiredOrders 仅处理 PENDING）
- 机制：注销校验清单里没有 ErrandOrder。发布者在订单 ACCEPTED（骑手已接单履约中）时注销：confirmFinish 需发布者本人（已无法登录）、超时关单不覆盖 ACCEPTED、骑手收益结算（settleRiderIncome）只在 confirmFinish/arbitrate — 骑手送货后永远拿不到结算，唯一出口是骑手发起申诉走管理端仲裁（需骑手知道要走申诉）。资金侧：wasPaid 单无人取消也无完成，托管金额滞留。
- 触发条件：发布者在订单进行中（PAID/ACCEPTED）注销且不恢复。
- 建议：deleteAccount 时扫描进行中跑腿单（publisherId=本人 且 state∈{1,2}）→ 有骑手接单的转"平台代确认"工单/自动进入仲裁，无接单的自动 cancel（复用 doCancelWithRefund 退款链）；riderId=本人的 ACCEPTED 单同样登记移交。

### B-4 [P2] 注销用户在售二手不回收：在售商品继续可下单，卖家侧售后无人应答
- 位置：`UserServiceImpl.java:641-704`（无 Secondhand 处理）；对照：`SecondhandServiceImpl.java:656-706`（autoConfirmEscrow 7 天强制打款）
- 机制：卖家注销后其 orderState=0 商品仍可被下单支付；发货（markDelivered 仅卖家本人 :388-418）无人执行 → 买家只能等 7 天 autoConfirmEscrow 强制打款，或申请退款仲裁。"未发货即强制放款"形成资损争议面。托管中(escrow=0)订单注销同理。买家注销风险较低（autoConfirm 兜底放款卖家）。
- 触发条件：卖家注销时存在在售/托管中商品。
- 建议：deleteAccount 时对本人 orderState=0 商品批量下架（置 3）；托管中订单标记"卖家已注销"缩短 autoConfirm 窗口或提前转仲裁。

### B-5 [P2] 注销用户的组局/报名活动保持开放：报名入口不死、核销无人执行
- 位置：组局 `PartyServiceImpl.java:586-614`（autoEndExpiredParties 到期自动结束，期间 status=1 照常收人）；报名活动 `SignUpServiceImpl.java:40-50`（state 恒 0，无关闭任务/接口，deadline 前一直可报名，核销 verifyByCode 需组织者）；抽奖（自动开奖可自愈 ✓，但 `verifyPrizeByCode` 需创建者或 admin，创建者注销后中奖者只能找平台）
- 机制：组织者注销后：付费组局履约回调 joinParty 仍会占名额收款（钱进平台代收，活动可能因无人组织而烂尾）；报名活动的核销码永远无人扫；成员/报名者无法得到任何终止通知。
- 触发条件：组织者注销时存在 status=1 组局 / state=0 报名活动。
- 建议：deleteAccount 时对本人组局置 status=2、报名活动置终态（需先补 E-2 的终态），并通知已报名成员；抽奖可豁免（自动开奖自愈）。

### B-6 [P2] 注销不吊销未过期 access token：state=3 用户 token 有效期内仍是"全功能幽灵"
- 位置：`server/feige-web/src/main/java/com/feige/web/security/JwtAuthenticationFilter.java:59`（仅 JWT 验签 + JwtBlacklistService 黑名单，无 userState 回查）；`UserServiceImpl.java:688-693`（deleteAccount 只清 refresh token，不拉黑当前 access token）
- 机制：注销后 access token（默认 2h 级别有效期）内，该用户仍可调用全部业务接口——包括确认收货、发起退款、领取悬赏、发帖。refresh 链路已断（refreshToken 校验回查 userState ✓），但存量 access token 是真空期。
- 触发条件：注销前已登录的设备在 token 过期前继续操作。
- 建议：deleteAccount 将当前 access token 写入 JwtBlacklistService（需前端注销时携带 token），或 JwtAuthenticationFilter 对写操作增加低频 userState 抽查（Redis 缓存 userState，TTL 60s）。

### B-7 [P3] 注销后内容匿名化未实施（跨域需求单悬空），仅靠 nickName 兜底
- 位置：`UserServiceImpl.java:709`（javadoc 自述"关联内容的匿名展示由 content 域处理（跨域提需求单）"）；`PartyServiceImpl.java:326-346`（组局 VO 有"已注销用户"降级，且注释声称"T2.4 已在库内匿名化昵称"——用户行昵称确实改了，但内容行的 userId 原样保留）
- 机制：帖子/评论/点赞/订单记录的 userId 永久指向"昵称=已注销用户"的行。联查昵称的展示路径自然降级；任何直接使用 userId 做聚合/邀请/召回的路径（如 @提及历史、协同过滤召回）仍会把注销用户当活跃用户。
- 触发条件：注销后依赖 userId 的非昵称链路。
- 建议：至少在 content/comment 列表 VO 层对 userState∈{3,4} 输出统一的"已注销用户"标记（与 Party VO 对齐）；把"内容匿名化需求单"落到 KNOWN-ISSUES 登记簿。

---

## C. Redis 双写键重建路径盘点

已确认有重建/回源路径的键（不列问题）：`feige:like:content:*`（bbs_like_record 回源，isLiked DB 回退）、`feige:admire:like/dislike:*`（bbs_admire 回退）、`feige:collect` 的列表数据（bbs_like_record recordType=1）、`feige:follow:/feige:fans:*` 及计数（DB count 回填，BUG-10 已修）、`feige:plate:join:*`（isJoin 回填）、`feige:block:list:*`（DB 回源）、`feige:exchange:limit:*`（Lua 内 DB 下限自愈）、`content:detail:*`/`comment:count:*`/`feige:hot-topics:*`/`feige:topic:hot:*`（纯缓存 TTL 重建）。

### C-1 [P1] `feige:comment:like:*` — 无重建路径（对应 A-2）
- 位置：`CommentServiceImpl.java:284`；事实源缺失，丢失即永久丢失（upNum 虚高 + 点赞人集合清零）。建议同 A-2。

### C-2 [P1] `feige:vote:*` / `feige:vote:content:*` — 无重建路径（对应 A-8）
- 位置：`VoteServiceImpl.java:94-96`；投票明细无 DB 落库，键丢失后既丢防重也丢明细。建议同 A-8。

### C-3 [P2] `feige:collect:content:*` 的"读路径"无回源（数据有备份但没人读）
- 位置：`ContentServiceImpl.java:995-999`（isCollected 仅读 Redis）、`:552-553`（getContentById collected 同）
- 机制：收藏事实源 bbs_like_record(recordType=1) 有备份、同步任务也保护它不误删，但"是否已收藏"的状态判定只看 Redis。Redis 丢失后：详情页/列表的 collected 恒 false，getCollectList（走 DB）却有数据 — 同一数据两个读路径互相矛盾。用户重新收藏不产生双计（同步幂等），但展示态错直到重新收藏。
- 建议：isCollected/getContentById 对齐 isLiked 的三级判定（Redis → bbs_like_record → false）。

### C-4 [P3] `feige:content:views:*` / `feige:secondhand:views:*` 尾数无重建（可接受，登记）
- 位置：`ContentServiceImpl.java:615-628`、`SecondhandServiceImpl.java:443-491`（每 10 次回写 DB，<10 的尾数仅存 Redis）
- 机制：Redis 丢失最多丢 9 次浏览/商品。统计类指标，建议维持现状并保留注释（BUG-P2-3 已声明 AOF 建议）。

### C-5 [P3] `feige:party:join:{partyId}` — 只写不读的死键
- 位置：`PartyServiceImpl.java:217,275,389`（三个 afterCommit 写点；全仓无任何读点，成员判定走 bbs_party_join）
- 机制：无一致性风险，但每次加入/退出白耗两个 Redis 往返且制造"看似有状态"的误导。建议删除或注明用途。

### C-6 [P3] `feige:secondhand:userview:*` — 24h 去重键，丢失即重复计数
- 位置：`SecondhandServiceImpl.java:471-491`；与 C-4 同级（统计类），丢失后同一用户 24h 内可再次 +1。建议维持现状。

---

## D. 唯一约束缺口清单（只列建议，不实施）

> 已修对照：二手收藏 uk_secondhand_favorite_user_item（V34）、浏览历史 uk_secondhand_view_user_item（V34）、想要 uk_secondhand_want_user_item（V43）、admire 三元组（V30）、party_join（V7/V13）、signupinfo(activityId,userId)（V32）、focus（V5）、lottery_participant + 核销码（V13/V39）、errand rating uk_order_rater（V16）、seven_day 三表（V31）、clock_in（V13）、badge（V22）、topic/话题订阅（V23）。以下为剩余缺口：

| # | 表/组合 | 业务语义 | 现状证据 | 建议 |
|---|---------|----------|----------|------|
| D-1 | `bbs_ratinglike (rating_id, user_id)` | 每人对每条评价最多一条赞/踩记录（代码注释明确依赖唯一键兜底） | V42:432-448 仅普通索引；RatingServiceImpl:267 与 :180-183 两处 catch DuplicateKeyException 是死代码 | P1：加 UNIQUE，先清理存量重复行（同 V30 先例：information_schema 守卫 + PREPARE/EXECUTE 幂等迁移） |
| D-2 | `bbs_user_rating (object_id, user_id)` | 每人对每评分对象只能评一次（rate() 注释"并发评分时唯一约束兜底" Bug#48） | V42:319-341 仅 idx_object_status/idx_user；RatingServiceImpl:180 catch 同样落空 | P1：加 UNIQUE。无"删评重评"入口，无需引入 deleted 参与键；若未来开放删评重评，改 `(object_id, user_id, deleted)` |
| D-3 | `bbs_signupinfo (activityId, verify_code)` | 活动内核销码不撞码（P0-7 generateActivityUniqueCode 是查重重试，无 DB 兜底） | V37:40-56 显式声明为可接受风险，且只建普通 idx；而 V39:166 已把同构的抽奖核销码升级为 UNIQUE uk_lottery_participant_verify_code | P3：与 V39 口径对齐（MySQL 唯一索引允许多 NULL，存量无码行不受影响）；同活动 1M 空间量化风险与 V7-R1-7 同级 |
| D-4 | `bbs_second_hand_chat` 出价幂等 | 出价接受幂等（防同一 offer 被并发接受两次） | V45 增加 offerState CAS，服务层已兜底；无 DDL 约束 | P3（可暂缓）：现有 offerState 条件 UPDATE 已保证幂等；若要 DDL 化，`UNIQUE(item_id, sender_id, offer_state)` 需先归零历史 pending 行，收益有限 |

其余核对过无需约束的组合：`task_order_applicant (order_id, applicant_id)`——applyOrder 先 CAS orderState PENDING→APPLIED（TaskOrderServiceImpl.java:75-85），整单只允许一个接取人，状态机已兜底；`bbs_check_record`（一内容多次审核合法）；`bbs_exchange_record`（limitPerUser 是次数语义非唯一语义，Lua+DB count 已兜底）；VoteResult 为死实体（无读写方）不涉及。

---

## E. 状态机终态一致性

### E-1 [P3] ErrandOrderState.EXCEPTION(99) 是"声明了但全仓无写点"的死状态
- 位置：`server/feige-common/src/main/java/com/feige/common/enums/ErrandOrderState.java:38-39`（SEC-M02 注释）；grep 全仓无 `ErrandOrderState.EXCEPTION` 写入/迁出路径
- 机制：不是卡死态风险（没有任何路径能进入），但状态机文档与实现不符：99 声明的"履约补偿异常"实际由 PaymentCompensation 表承担，枚举值成了陷阱（未来开发者可能误用且无出口约定）。
- 建议：枚举注释标注"预留未接线，唯一权威载体是 payment_compensation"，或删除该值。

### E-2 [P2] SignUpActivity 无终态：state 只在创建时置 0，全系统没有任何关闭/结束路径
- 位置：`SignUpServiceImpl.java:40-50`（createActivity setState(0) 后无任何 setState 写点；getActivityList 支持 state 过滤但无产生非 0 值的入口）
- 机制：组局有 autoEndExpiredParties、抽奖有自动开奖、VIP 有过期任务，唯独报名活动"开始即永生"：deadline 只挡新报名，不挡列表曝光/报名单展示；叠加 B-5（组织者注销）后成为无主开放活动。
- 触发条件：所有报名活动（时间即触发器）。
- 建议：补 autoCloseExpiredActivities 定时任务（deadline+缓冲 → state=1 已结束，CAS 幂等），管理端补关闭接口。

### E-3 [P3] 双终态并存核查结论：无"已退款+已完成"并存；一处并列为显式设计
- 核查记录：跑腿 FINISHED(5)/CANCELLED(10) 由 canCancel 白名单 + CAS 互斥（doCancelWithRefund:366-397，finishTime 守卫防完成后再取消）；二手 escrow=1(已放款) 与 escrow=2(已退款) 互斥（adminForceRelease/Refund 均 in(0,3,4) CAS，V4-R1-3 已堵"无支付单假退款"）；二手 escrow=2(已退款) + orderState 回 0(在售) 并存（adminForceRefund:1567-1571 按 stateBeforeRefund 回退）属"退款回在售可再卖"的显式设计，不是缺陷但值得在接口文档声明（同一行会进入第二个担保周期）；抽奖 state=1 终态唯一（CAS 抢锁）；VIP 1→2 由 expireAllExpiredVips 兜底（UserScheduledTasks:33-45）。卡死态核查：ACCEPTED 无超时的"卡死"实质是 B-3 注销缺口（管理员 cancel/仲裁是既有出口）；APPEALING 唯一出口=仲裁（V3-R1-3 已保证）；escrow=3/4 出口=管理端 approve/reject/force 三件套，无 SLA 任务但有人工路径。

---

## F. 金额信任客户端残余

### F-1 [P1] SIGNUP 付费活动：履约校验只查"存在已支付记录"不验金额，且 createPayment 对 SIGNUP 信任客户端金额
- 位置：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SignUpServiceImpl.java:97-103`（deposit>0 仅要求 `hasPaidRecord(userId,"SIGNUP",activityId)`）；`PayRecordServiceImpl.java:49-58`（hasPaidRecord 无金额参数）；`PaymentServiceImpl.java:305-310`（createPayment switch 无 SIGNUP 分支 → default 直接采用 clientAmount）
- 机制：攻击路径——直接调 `POST /v1/payment/create {bizType:"SIGNUP", bizId:"<activityId>", amount:0.01}` → 生成 0.01 元 PAID PayRecord(orderType=SIGNUP, relatedId=activityId) → 回调标记 PAID（fulfillBusinessOrder SIGNUP 分支仅打日志）→ 调报名接口通过 deposit 校验。deposit=500 元的活动 0.01 元即可锁名额。同构问题：金额校验缺失也意味着"全额退款后报名资格仍保留"（hasPaidRecord 不看退款态，只看 payState=PAID——退款会把 payState 置 REFUNDED，此处尚可，但金额维度确实无守卫）。
- 触发条件：任意登录用户 + 付费报名活动。
- 建议：① createPayment 增加 `case "SIGNUP"` 按 activity.deposit 服务端取价（对齐 PARTY quotePartyPayment 模式）；② 或 hasPaidRecord 增加 minAmount 入参，SIGNUP 校验 `amount >= deposit`。

### F-2 [P2] createPayment default 分支对未知 bizType 一律信任 clientAmount 并落真实 PAID 记录
- 位置：`PaymentServiceImpl.java:188-311`（switch 白名单仅 SECONDHAND/RECHARGE/ADMIRE/ERRAND/PARTY，其余含拼写错误 bizType 全部落 default）
- 机制：未知/拼错的 bizType 会以客户端金额创建可支付订单；当前危害主要作为 F-1 的"证据制造器"（任意 orderType+relatedId 的 PAID 记录可被任何存在性校验消费），也是未来新 bizType 接入时的默认陷阱。
- 触发条件：客户端指定任意非白名单 bizType。
- 建议：default 分支改为拒绝（VALIDATION_ERROR"不支持的业务类型"），新业务类型显式加分支。

### F-3 [P3] RECHARGE/ADMIRE 信任 clientAmount——设计声明项，登记备查
- 位置：`PaymentServiceImpl.java:232-240`（仅 >0 且 ≤10000 上限，金额即用户输入）
- 机制：充值/赞赏金额本就由用户自定，履约（充值入账/赞赏结算）均按实付 record.getAmount() 执行，闭环自洽；无"套餐价"服务端锚定。若未来接入"充值套餐赠送"（充 100 送 20）类逻辑，此入口将成为绕过面。悬赏（rewardNumber）经查无资金流（adminSettleReward:188 注释明确"积分/次数语义"）+ V32 uk_reward_content 已防一帖多悬赏；VIP 激活有 PayConfig 价格 + claimIfUnused CAS + 差额退款三重守卫（VipServiceImpl:128-142）；积分兑换 CAS ge(scores,points)（ScoreRecordServiceImpl:243-249）；打卡费用服务端取 activity.getFee()（ClockInServiceImpl:226-230，且 paymentByMiniApp 无 controller 暴露）。均无残余。
- 建议：维持现状；在 PaymentService javadoc 补一句"RECHARGE/ADMIRE 是唯一允许客户端定价的类型"作为契约。

---

## 统计

| 维度 | P1 | P2 | P3 | 小计 |
|------|----|----|----|------|
| A 计数器漂移 Top10 | 3（A-1/2/4、A-8*） | 4（A-3/5/6/10） | 3（A-7/8*/9） | 10 |
| B 孤儿与注销缺口 | 2（B-1/3） | 4（B-4/5/6） | 1（B-7） | 7 |
| C 无重建路径 Redis 键 | 2（C-1/2） | 1（C-3） | 3（C-4/5/6） | 6 |
| D 唯一约束建议 | 2（D-1/2） | 0 | 2（D-3/4） | 4 |
| E 状态机 | 0 | 1（E-2） | 2（E-1/3） | 3 |
| F 金额守卫残余 | 1（F-1） | 1（F-2） | 1（F-3） | 3 |
| **合计** | **10** | **11** | **12** | **33** |

（*A-8 计票归 P1：投票防重丢失在 Redis 重启时必然复现；A-4 并发下必然复现。）

优先修复建议（按风险/成本比）：D-1 + D-2（两条幂等迁移即可根除 A-4/A-5 类放大效应）→ F-1（SIGNUP 金额守卫）→ A-2/C-1（评论点赞落库）→ A-1（点赞 toggle 回源）→ B-3（注销在途跑腿单）→ A-8/C-2（投票明细落库）→ 其余 P2/P3 按迭代排期。

- 审查人：dim-consistency（数据一致性维度，首轮）
- 日期：2026-09-16
- 方法：只读静态审查（实体/Service/DDL 三方交叉核对，全部结论附 file:line）；未运行任何写操作，未修改任何业务文件。
