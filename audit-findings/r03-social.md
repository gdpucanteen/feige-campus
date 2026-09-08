# R03 — social 限界上下文深度审查报告

- 审查范围：`server/feige-service/src/main/java/com/feige/service/domain/social` 全部 78 个 .java（28 entity + 23 mapper + 1 package-info + 13 service 接口 + 13 impl）
- Mapper XML：`server/feige-service/src/main/resources` 下不存在任何 MyBatis mapper XML（SQL 全部为 MyBatis-Plus Wrapper + 注解 SQL，已逐一核对注解 SQL）
- 查证依据：`server/feige-web/src/main/resources/db/migration/V1/V3/V4/V7/V9/V13/V31`（表结构与唯一键）、调用方 Controller（ChatController / ClockInController / PartyController / LotteryController / RewardController / ActivityController / SocialFeatureController）、`WalletServiceImpl.addBalanceInternal`、`BlockRecordServiceImpl.isBlocked`、`ChatWebSocketHandler`、`IdUtils.generateOrderedId`
- 严重级：P0=安全/资金/数据损坏/崩溃；P1=明确功能错误；P2=边缘场景

---

### BUG-1 [P0] 私信 REST 发送路径缺失拉黑校验，拉黑可被绕过
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ChatServiceImpl.java:32-75`
- 现有代码：
```java
public Chat sendMessage(Chat chat) {
    if (chat.getMessageContent() == null || chat.getMessageContent().trim().isEmpty()) { ... }
    if (chat.getMessageContent().length() > 5000) { ... }
    // XSS过滤 ...
    // 双方各保存一份 ...（全程无任何拉黑/block 校验）
```
- 问题：WebSocket 路径已实现 INFRA-047 拉黑拦截（`ChatWebSocketHandler.java:225`：`blockRecordService.isBlocked(receiverId, userId)`，语义为"接收方已拉黑发送方"），但 HTTP 路径 `POST /v1/chat/send → ChatController.send → ChatServiceImpl.sendMessage` 完全没有该校验。攻击者被对方拉黑后，改走 REST 接口即可继续向对方投递私信（写入双方收件箱、产生未读数），拉黑这一安全控制被完全绕过，可被用于持续骚扰。
- 修复：在 `sendMessage` 保存前补充（需注入 `BlockRecordService`）：
```java
if (blockRecordService.isBlocked(chat.getReceiverId(), chat.getSenderId())) {
    throw new BusinessException(ErrorCode.FORBIDDEN, "对方已将你拉黑，消息无法发送");
}
```

### BUG-2 [P1] confirmClockIn 吞掉参与型事务异常导致整体回滚：已付款打卡丢失、Redis 队列残留导致未确认记录被补发奖励
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:253-285`；佐证 `WalletServiceImpl.java:435-437`（`addBalanceInternal` 带 `@Transactional(rollbackFor = Exception.class)`，REQUIRED 传播）
- 现有代码：
```java
int rewardAffected = clockInRecordMapper.update(null, ... eq(rewardStatus,0) set(rewardStatus,1));
if (rewardAffected > 0) {
    walletService.addBalanceInternal(userId, activity.getRewardAmount(), ...); // 经代理的参与型事务
} ...
} catch (Exception e) {
    // BUG-P2-37修复: 奖励发放失败不再仅记录日志，将失败记录写入Redis队列定时重试
    redisTemplate.opsForList().leftPush("clock_in_reward_fail", failRecord);   // 非事务资源
}
```
- 问题：`addBalanceInternal` 经 Spring 代理调用且参与当前事务，其抛出异常时内部事务边界会把共享事务标记为 rollback-only；外层 catch 吞掉异常后方法"正常"返回，提交时抛 `UnexpectedRollbackException`，本事务内已执行的 `state 0→1` CAS 与 `rewardStatus 0→1` CAS 全部回滚。触发条件：钱包入账抛任意异常。后果：(a) 用户支付成功（微信已扣款、PaymentService 已履约）但打卡确认整体回滚丢失；(b) Redis 失败队列已 push（非事务），重试任务读取该记录时 `rewardStatus` 已回滚为 0，幂等检查 `rewardStatus >= 2` 不成立 → 给一条 `state=0`、从未确认打卡的记录直接发放奖励（免费打卡活动下等于凭空发钱）。
- 修复：奖励发放不得与主事务共用事务边界——将 `addBalanceInternal` 调用放入独立事务（`REQUIRES_NEW`）或移到事务提交后（`TransactionSynchronization.afterCommit`）执行；重试任务补发前必须校验 `clockRecord.getState() == 1`。

### BUG-3 [P1] retryFailedRewardRecords 单事务批量消费队列 + "先发钱后标记"顺序颠倒：可重复入账 / 批次回滚丢款
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:395-447`
- 现有代码：
```java
@Scheduled(fixedDelay = 600000)
@Transactional(rollbackFor = Exception.class)
public void retryFailedRewardRecords() {
    while ((failRecord = redisTemplate.opsForList().rightPop("clock_in_reward_fail")) != null) {
        try {
            walletService.addBalanceInternal(userId, amount, ...);          // ① 先发钱（参与型事务）
            clockInRecordMapper.update(null, ... eq(rewardStatus,1) set(rewardStatus,2)); // ② 后标记
        } catch (Exception e) {
            redisTemplate.opsForList().leftPush("clock_in_reward_fail", failRecord); // ③ 推回队列，继续处理下一条
        }
    }
}
```
- 问题：①②③都在同一个方法级事务内。当某条记录 ① 成功而 ② 抛异常时：catch 吞掉异常（事务已被标记 rollback-only）→ 记录被推回队列 → 循环继续 → 最终提交抛 `UnexpectedRollbackException`，本批次所有 DB 变更回滚，但 Redis 的 `rightPop` 不可回滚——本批"已成功补发"的记录钱未入账且已从队列消失（永久丢款）；而失败记录回到队列后 `rewardStatus` 仍为 1，下一轮再次满足条件 → 再次 `addBalanceInternal`，若后续某轮标记成功则同一奖励重复入账。触发条件：批次中任意一条抛异常或标记 CAS 未命中。
- 修复：去掉方法级 `@Transactional`，改为每条记录独立事务（事务模板/REQUIRES_NEW）；调整顺序为先 CAS `rewardStatus 1→2` 抢占发放权，CAS 成功后再发钱，发钱失败再把状态回退或将记录推回队列。

### BUG-4 [P1] 超时取消任务与迟到支付回调竞态：用户付款成功但打卡被永久取消且无退款
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:344-367` 与 `207-237`
- 现有代码：
```java
// 取消任务
.eq(ClockInRecord::getState, 0).set(ClockInRecord::getState, -1)
// confirmClockIn
int affected = clockInRecordMapper.update(null, ... .eq(ClockInRecord::getState, 0) ...);
if (affected == 0) { log.warn("打卡确认CAS失败(可能已被处理): payOrderNum={}", payOrderNum); return; }
```
- 问题：待支付记录 30 分钟后被定时任务置为 `state=-1`，但微信 prepay 订单 2 小时内有效，用户完全可能在创建 30 分钟后才完成支付。支付回调 → `handlePaymentCompleted` → `confirmClockIn` 的 CAS 仅匹配 `state=0`，命中 -1 时 `affected==0` 仅打 warn 日志后返回；PaymentService 侧已按成功履约处理（钱已收），用户既没有打卡记录、也无法参与奖励，且无任何补偿/退款路径。
- 修复：`confirmClockIn` 对 `state=-1` 且支付流水已成功的记录允许复活（CAS `eq(state,-1)→1`，并重算 dayIndex）；或 `cancelExpiredPendingRecords` 取消前校验关联支付单仍为未支付。

### BUG-5 [P1] 取消的待支付记录永久占用 dayIndex，用户被"今日已打卡"错误提示永久卡死
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:126-131、153-176`
- 现有代码：
```java
long clockedDays = clockInRecordMapper.selectCount(... .eq(ClockInRecord::getState, 1)); // 初始计数：仅已确认
...
catch (DuplicateKeyException e) {
    clockedDays = clockInRecordMapper.selectCount(... .in(ClockInRecord::getState, 0, 1)); // 重试计数：0/1，仍不含 -1
    dayIndex = (int) clockedDays + 1;   // 重算结果与冲突值相同
    ...
    if (attempt == maxRetry - 1) { throw new BusinessException(VALIDATION_ERROR, "今日已打卡"); }
}
```
- 问题：SVC-014 注释自证 `bbs_clock_in_record` 上存在含 `day_index` 的唯一键（并发相同 dayIndex 会触发 DuplicateKeyException；MySQL 唯一键无部分索引，`state=-1` 的行同样占用键值）。触发条件：用户创建待支付记录（dayIndex=N）→ 30 分钟后被取消（-1，行仍在）→ 用户重新打卡：初始计数与重试计数都忽略 -1，算出的 dayIndex 仍为 N → insert 撞唯一键 → 3 次重试全部相同 → 抛"今日已打卡"（即使发生在次日，提示也错误）。用户该天永远无法打卡，活动无法完成。同一天内被取消后重新打卡同样触发。
- 修复：dayIndex 改为取该用户该活动"全部状态"的最大天数：`SELECT MAX(day_index) ... WHERE user_id=? AND activity_id=?`（包含 -1）再 +1；或取消任务改为物理删除/将唯一键改为 `(user_id, activity_id, clock_date)`。

### BUG-6 [P1] 七日情侣配对未校验自身心动与自身已配对：一人可多重配对，随后 getUserInfo 查询崩溃
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SocialFeatureServiceImpl.java:242-359`（相关：`134-238` likePerson 不检查 `squarePairState`；`102-131` getUserInfo）
- 现有代码：
```java
SevenDaySquare targetSquare = sevenDaySquareMapper.selectOne(... userId=target, targetUserId=me, likeState=1);
if (targetSquare != null) {
    // 只检查了“对方”是否已与他人配对：
    SevenDayCouple targetExistingCouple = ... boy=target or girl=target ...
    // 未检查：(1) 我 → target 的心动记录是否存在且 likeState=1
    //         (2) 我自己是否已在 bbs_seven_day_couple 中与其他人配对
    if (existingCouple == null) { sevenDayCoupleMapper.insert(couple); ... }
}
```
- 问题：唯一键 `uk_seven_day_couple_pair(school_id, batch_num, boy_user_id, girl_user_id)`（V31）只能防"同一对"重复插入，防不住同一人出现在多对中。触发条件 A：用户已与 B 配对后再次心动 C 并调用 `POST /v1/social/seven-day/judge-like`（`sevenDayLikePerson` 不检查 `squarePairState`，配对流程也不检查当前用户已有的 couple）→ 与 C 再建一对；触发条件 B：任何被心动者无需自己心动对方、直接调用 judge-like 即可凭对方的单方面心动完成配对。后果：`sevenDayGetUserInfo` 对该用户 `selectOne` 命中多行 → `TooManyResultsException`，用户信息接口持续 500；配对数据被破坏。
- 修复：配对前增加两个检查：`(userId→targetUserId)` 且 `likeState=1` 的心动记录必须存在；当前用户（boy/girl 任一）在本批次已有 couple 则直接返回，不再新建。

### BUG-7 [P2] 邀请码输入无 CAS 守卫，并发可重复获得抽奖码
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SocialFeatureServiceImpl.java:498-532`
- 现有代码：
```java
if (participant.getHaveInvited() != null && participant.getHaveInvited() == 1) { ... return; } // check
...
inviteCodeParticipantMapper.update(null, ... .eq(id, participant.getId())
        .set(haveInvited, 1).set(inviterUserId, ...) .setSql("token_count = token_count + 1")); // 无 eq(haveInvited,0)
inviteCodeParticipantMapper.update(null, ... .eq(id, inviter.getId()) .setSql("token_count = token_count + 1"));
```
- 问题：check-then-act 非原子。并发携带两个不同有效邀请码同时请求，两个请求都通过 `haveInvited==1` 检查，两次无条件 UPDATE 都成功 → 自己 +2、两个邀请人各 +1，破坏"每人限输一次"规则，刷抽奖码提高中奖概率（开奖按 token_count 加权）。
- 修复：更新加守卫并检查影响行数：`.eq(InviteCodeParticipant::getHaveInvited, 0)`，`affected==0` 时返回"已输入过邀请码"；仅 affected==1 时再给邀请人 +1。

### BUG-8 [P2] 组局重复退出/重复踢出导致 num_join 多次扣减，人数失真
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/PartyServiceImpl.java:196-231`（leaveParty）、`264-303`（updateJoinState）
- 现有代码：
```java
PartyJoin existing = partyJoinMapper.selectOne(queryWrapper);
int deleted = existing != null ? 1 : 0;      // 不检查 existing.getState()
if (existing != null) { partyJoinMapper.update(null, ... .set(PartyJoin::getState, 0)); } // 无 eq(state,1) 守卫
if (deleted > 0) { baseMapper.update(null, ... .setSql("num_join = GREATEST(0, num_join - 1)")); }
// updateJoinState 踢出分支同样无当前状态检查：
baseMapper.update(null, ... .setSql("num_join = GREATEST(0, num_join - 1)"));
```
- 问题：用户被创建者踢出（state 已为 0，num_join 已扣）后再调用退出接口，或对已退出用户重复踢出/重复退出，都会再次扣减 `num_join`（GREATEST 只防减到负数，防不了把有效人数扣走）。触发条件：任意重复操作。后果：`num_join` 低于真实人数，`joinParty` 的容量 CAS `num_join < maxNum` 判断失真，活动可超额加入；展示人数错误。
- 修复：扣减前 CAS 确认从有效状态迁移：`update ... eq(state,1) set(state,0)`，仅 `affected>0` 时才 `num_join-1`；leaveParty/updateJoinState 同样处理。

### BUG-9 [P2] 积分分布式锁在事务提交前释放，幂等存在并发重复计分窗口
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ScoreRecordServiceImpl.java:74-121`
- 现有代码：
```java
Boolean locked = redisTemplate.opsForValue().setIfAbsent(lockKey, "1", Duration.ofSeconds(30));
...
} finally {
    redisTemplate.delete(lockKey);   // 在 @Transactional 提交之前执行
}
```
- 问题：`addScore` 是 `@Transactional`，流水 `save(record)` 在方法返回后才提交，而锁在 finally 中先被删除。窗口内另一相同事件线程可成功获取锁并通过 `isDuplicateScore` 检查（此时首个事务尚未提交，查不到流水）→ 同一动作（如同一条帖子被两个用户同时点赞，actionType=3）重复加分。触发条件：毫秒级并发，锁 TTL 30 秒内第二请求落在首请求 commit 之前。
- 修复：锁的释放移到事务提交之后（`TransactionSynchronization.afterCompletion`），或将防重下沉为 DB 唯一约束 `(user_id, action_type, related_id)` + DuplicateKeyException 兜底。

### BUG-10 [P2] 积分幂等"同日"判定使用系统默认时区，与签到/打卡的 Asia/Shanghai 不一致
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ScoreRecordServiceImpl.java:134-139`
- 现有代码：
```java
LocalDate today = LocalDate.now();   // 系统默认时区
```
- 问题：同类"每日一次"语义在 `ClockInServiceImpl.hasClockedToday`（line 317-318）已明确修复为 `ZoneId.of("Asia/Shanghai")`，此处仍是 `LocalDate.now()`。当服务器时区为 UTC 等非东八区时，每日活跃(type=4)/签到(type=6) 的"同日"边界与业务日错位 8 小时：边界时段内的两次操作被判定为"不同日"而重复计分（或反之漏计）。
- 修复：统一 `LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))`。

### BUG-11 [P2] kind=7 评论订阅消息"三模板降级链"退化为同一模板重试 3 次
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/WeChatSubscribeServiceImpl.java:112-122`
- 现有代码：
```java
case 7 -> new String[]{templateIdComment, templateIdComment, templateIdComment}; // 三模板降级链
```
- 问题：类注释与接口注释声明降级链为 `templateId → templateId9 → templateId10`（三个不同模板），实现却把同一个 `templateIdComment` 放了 3 遍；且配置中根本不存在 templateId9/templateId10 字段。触发条件：主模板被微信下线/用户未订阅该模板（errcode≠0）。后果：降级链完全失效——对同一失败模板重复尝试 3 次后放弃，评论通知必然丢失。
- 修复：补充两个降级模板配置字段（如 `wechat.subscribe.template.comment-2/-3`）并填入数组；若确实只有一个模板，则删除循环重试并修正注释。

### BUG-12 [P2] 悬赏/抽奖创建不校验帖子归属且不查重：可给他人帖子挂悬赏抽奖，且重复创建后查询接口 500
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/RewardServiceImpl.java:40-90`、`LotteryServiceImpl.java:39-104、262-284`
- 现有代码：
```java
// RewardServiceImpl.createReward：只校验帖子存在/未删除，未校验 content.userId == userId，也未检查该帖已有悬赏
// RewardServiceImpl.getRewardByContentId：
return getOne(new LambdaQueryWrapper<Reward>().eq(Reward::getContentId, contentId)); // 多行时抛异常
// LotteryServiceImpl.createLottery / getLotteryByContentId：同样不查重、getOne 无 limit
```
- 问题：`RewardController.createReward`、`LotteryController.createLottery` 均接受任意 `contentId` 且 Service 层不校验帖子归属——任何用户可以对他人帖子创建悬赏/抽奖（内容注入/误导）。同时同一 contentId 创建第二条记录后，`getOne(wrapper)`（默认 throwEx=true）命中多行抛 `TooManyResultsException`，`GET /v1/reward/content/{id}` 与 `GET /v1/lottery/detail/byContent` 对该帖永久 500。
- 修复：创建时校验 `content.getUserId().equals(userId)`；并以唯一约束（content_id 唯一）或创建前查重 + DuplicateKeyException 兜底保证一帖一悬赏/一抽奖；查询处改 `getOne(wrapper, false).last("LIMIT 1")` 兜底。

### BUG-13 [P2] 退出心动广场批量取消心动记录但不回减 square_like_num，计数虚高
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SocialFeatureServiceImpl.java:377-383`
- 现有代码：
```java
person.setSquareState(0);
sevenDayPersonMapper.updateById(person);
// 取消所有心动记录
sevenDaySquareMapper.update(null, ... .eq(SevenDaySquare::getUserId, userId)
        .eq(SevenDaySquare::getBatchNum, batchNum).set(SevenDaySquare::getLikeState, 0)); // 无对应计数递减
```
- 问题：`sevenDayLikePerson` 心动/取消心动时都同步维护 `square_like_num`（+1/-1），但退出广场时一次性把全部心动记录置 0 却不递减计数。触发条件：有 N 条有效心动后退出广场。后果：`square_like_num` 永久虚高 N（展示"已使用心动次数"错误）；若该数值参与心动次数上限控制则会被放大。
- 修复：退出时同步执行 `square_like_num = GREATEST(0, square_like_num - N)`（N 为本次置 0 的 likeState=1 记录数），或在读取时以有效心动记录数为准。

### BUG-14 [P2] 会话列表 MAX(id) 依赖字符串字典序，存量 UUID 消息恒大于雪花 ID，"最新消息"错乱
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/mapper/ChatMapper.java:17-23`
- 现有代码：
```java
@Select("SELECT c.* FROM bbs_chat c " +
        "INNER JOIN (SELECT MAX(id) AS max_id FROM bbs_chat WHERE userId = #{userId} ... GROUP BY chaterId) m " +
        "ON c.id = m.max_id ORDER BY c.createTime DESC")
```
- 问题：`bbs_chat.id` 为 VARCHAR(32)。新消息 ID 由 `IdUtils.generateOrderedId()`（纯数字雪花字符串）生成，而旧系统迁移数据/实体默认 `ASSIGN_UUID` 生成的行是 32 位十六进制 UUID——字典序中 `a-f` 开头的 UUID 恒大于任何纯数字雪花 ID。触发条件：某会话含至少一条存量 UUID 消息。后果：该会话在会话列表里永远显示那条旧消息作为"最新消息"（预览与排序错误）。
- 修复：子查询改为 `MAX(createTime)` 后按 `(chaterId, createTime)` 关联取行（或 ROW_NUMBER 窗口函数）；迁移脚本将存量 UUID 主键重写为有序 ID。

### BUG-15 [P2] 免费打卡 check-then-act 竞态：并发请求可在同一天推进多天进度、提前领取完成奖励
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ClockInServiceImpl.java:121-131、153-186`
- 现有代码：
```java
if (hasClockedToday(userId, activityId)) { throw ...; }   // 检查
long clockedDays = ... .eq(state, 1); int dayIndex = (int) clockedDays + 1;
// insert 撞 day_index 唯一键后：重试计数 in(0,1) → dayIndex+1 重新插入（允许同日推进到下一天）
```
- 问题：`hasClockedToday` 是先查后插；并发请求可全部通过检查。唯一键仅含 `day_index` 不含日期，重试逻辑会把冲突请求顺延到下一天插入——即同一天内产生多个已确认打卡日。触发条件：对 `POST /v1/clock-in/pay`（限流 3 次/分）并发发起 N 个请求。后果：fee=0 且 rewardAmount>0 的活动可在数分钟内凑满 totalDays 领取奖励，"每日打卡"约束被绕过（打卡奖励为钱包余额，涉及资金）。
- 修复：为待确认/已确认记录增加 `(user_id, activity_id, DATE(clock_date))` 唯一约束，或以分布式锁串行化单用户打卡，插入后校验当日记录数。

### BUG-16 [P2] signUp 并发重复报名无 DuplicateKeyException 兜底，与全库防重模式不一致
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/SignUpServiceImpl.java:80-106`
- 现有代码：
```java
if (hasSignedUp(activityId, userId)) { throw ...; }        // 先查
int affected = signUpInfoMapper.atomicIncrementCount(activityId); // 占名额
signUpInfoMapper.insert(info);                              // 后插，未捕获 DuplicateKeyException
```
- 问题：`hasSignedUp` check-then-act。若 `bbs_signupinfo` 存在 `(activityId,userId)` 唯一键（该表 DDL 不在仓库迁移脚本中，无法确认），并发重复报名会以未翻译的 `DuplicateKeyException`(500) 暴露，且此前同名场景（Lottery A16、Party、ClockIn SVC-014）均已用"唯一键 + 友好提示"兜底；若无唯一键则产生重复报名行并双扣活动名额。两种情况都属缺陷。
- 修复：为 `bbs_signupinfo(activityId, userId)` 建唯一索引（迁移脚本补齐该表 DDL），insert 捕获 `DuplicateKeyException` 抛"已报名该活动"（事务回滚自动归还名额），与 LotteryServiceImpl.participate 同模式。

### BUG-17 [P2] SVC-029 私信学校隔离实际失效：schoolId 在任何发送路径都从未被赋值
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/ChatServiceImpl.java:62-70`
- 现有代码：
```java
senderCopy.setSchoolId(chat.getSchoolId()); // SVC-029: 传播schoolId —— 但 chat.schoolId 恒为 null
...
chat.setUserId(chat.getReceiverId());
save(chat);                                  // 接收者副本同样未设置 schoolId
```
- 问题：`ChatController.send` 只设置 senderId/receiverId/messageContent；`ChatWebSocketHandler` 的 send 分支同样不设置 schoolId；`sendMessage` 仅"传播"`chat.getSchoolId()`（恒为 null）。所有 `bbs_chat` 新行的 schoolId 均为 NULL，`pageMessages`/`markAsRead`/`selectChatListPage` 中的 `schoolId > 0` 过滤永远不生效。后果：SVC-029 声称的学校隔离是死代码，跨校用户可互相私信（内容对双方可见）。
- 修复：在 `sendMessage` 内主动获取 `SecurityUtils.getCurrentSchoolId()`（或由 Controller/WS 传入）并对两个副本赋值；必要时对存量 NULL 行回填。

---

## 已覆盖文件清单（78/78，全部完整读取）

**entity (28)**：ActivityOwner, AdvSignUp, Chat, CheckRecord, ClockInActivity, ClockInRecord, GroupMember, InviteCodeLottery, InviteCodeParticipant, LotteryActivity, LotteryParticipant, LotteryPrize, Party, PartyChatLog, PartyJoin, PartyKind, Reward, ScoreRecord, SevenDayCouple, SevenDayPerson, SevenDaySquare, SignUpActivity, SignUpInfo, SubscriptionCount, SubscriptionLog, UserAdv, UserOrder, UserRating

**mapper (23)**：ActivityOwnerMapper, ChatMapper, CheckRecordMapper, ClockInActivityMapper, ClockInRecordMapper, InviteCodeLotteryMapper, InviteCodeParticipantMapper, LotteryActivityMapper, LotteryParticipantMapper, LotteryPrizeMapper, PartyJoinMapper, PartyKindMapper, PartyMapper, RewardMapper, ScoreRecordMapper, SevenDayCoupleMapper, SevenDayPersonMapper, SevenDaySquareMapper, SignUpActivityMapper, SignUpInfoMapper, SubscriptionCountMapper, SubscriptionLogMapper, UserRatingMapper

**service 接口 (13)**：ActivityOwnerService, ChatService, CheckRecordService, ClockInService, LotteryService, PartyService, RewardService, ScoreRecordService, SignUpService, SocialFeatureService, UserRatingService, WeChatSubscribeService, WeChatWorkService

**service impl (13)**：ActivityOwnerServiceImpl, ChatServiceImpl, CheckRecordServiceImpl, ClockInServiceImpl, LotteryServiceImpl, PartyServiceImpl, RewardServiceImpl, ScoreRecordServiceImpl, SignUpServiceImpl, SocialFeatureServiceImpl, UserRatingServiceImpl, WeChatSubscribeServiceImpl, WeChatWorkServiceImpl

**其他 (1)**：package-info.java

**Mapper XML**：`server/feige-service/src/main/resources`（及整个 server 目录）不存在任何 mapper XML，仅 `logback-spring.xml` 与代码模板；SQL 全部经 MyBatis-Plus Lambda Wrapper 与注解 SQL（`ChatMapper.selectChatListPage`、`SignUpInfoMapper` 三条 @Update），已逐一审查，未发现 `${}` 拼接注入。

**查证用关联文件（只读）**：V1/V3/V4/V7/V9/V13/V31 迁移脚本、ChatController、ClockInController、PartyController、LotteryController、RewardController、ActivityController、SocialFeatureController、ChatWebSocketHandler、WalletServiceImpl、BlockRecordServiceImpl、User 实体、IdUtils。
