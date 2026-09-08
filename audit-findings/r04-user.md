# R04 — user 域安全审查报告

- 审查范围：`server/feige-service/src/main/java/com/feige/service/domain/user` 下全部 61 个 .java 文件（entity 21 / mapper 11 / service 接口与组件 14 / service.impl 12 / event 1 / util 1 / package-info 1）
- Mapper XML：`feige-service/src/main/resources` 下不存在任何 mapper XML（仅 application-sharding.yml 与 templates/）。SQL 全部来自 MyBatis-Plus BaseMapper 与注解（user 域仅 `VipMapper.insertIfNoActiveVip` 一处 @Insert），已逐一核对，未发现 `${}` 拼接注入。
- 交叉验证：已核实 MyBatis-Plus 全局配置（application.yml 122-132，无 update-strategy 覆盖，默认 NOT_NULL）、JwtAuthenticationFilter（不查库不校验用户状态）、JwtUtils TTL（access 1800s / refresh 604800s）、bbs_sign/bbs_user 唯一索引（V1/V13 迁移）、AdminController 封禁路径、全仓调用方 grep。

---

### BUG-1 [P0] 注销匿名化完全失效：updateById 空值跳过，PII 全部残留数据库

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java` 行 575-594
- 现有代码：
  ```java
  user.setHeadimgUrl(null);
  user.setPhone(null);
  user.setPhoneHash(null);
  user.setPassword(null);
  ...
  user.setInviter(null);
  user.setUserState(3);
  user.setUpdateTime(LocalDateTime.now());
  updateById(user);
  ```
- 问题：MyBatis-Plus `updateById` 默认字段更新策略为 NOT_NULL（application.yml 未配置 `update-strategy`，User 实体字段也没有 `@TableField(updateStrategy = FieldStrategy.ALWAYS)`，全仓仅 rating 域 RatingLike 用过 ALWAYS），SET 子句只包含非 null 字段。上述所有 `setXxx(null)` 对数据库**一个都不生效**，实际只写入了 `nickName="已注销用户"`、`userState=3`、`updateTime`。
  - 触发条件：任何用户调用 `DELETE /v1/user/account`（UserController.deleteAccount）。
  - 后果：号称"真实注销、立即匿名化"的流程实际是假注销——phoneHash（可用于登录定位）、password 哈希、openId/unionId、stuNum 学号、email、idCardUrl、inviter 全部永久保留在 bbs_user 中；由于 BUG-3（processPendingDeletions 无定时任务），15 天后也没有任何清理兜底，PII 无限期滞留，且用户被永久锁在"该账号已注销"状态。属个人信息保护严重违规 + 数据安全缺陷。状态位能正常更新恰好掩盖了匿名化失败，极难被发现。
- 修复：用 LambdaUpdateWrapper 显式 set null（`set(column, null)` 会生成 `col = ?` 不受字段策略影响），或给 User 实体相关字段加 `@TableField(updateStrategy = FieldStrategy.ALWAYS)`：
  ```java
  update(new LambdaUpdateWrapper<User>()
      .eq(User::getUserId, userId)
      .set(User::getNickName, "已注销用户")
      .set(User::getHeadimgUrl, null)
      .set(User::getPhone, null)
      .set(User::getPhoneHash, null)
      .set(User::getPassword, null)
      .set(User::getEmail, null)
      .set(User::getIdCardUrl, null)
      .set(User::getStuNum, null)
      .set(User::getOpenId, null)
      .set(User::getUnionId, null)
      .set(User::getCity, null)
      .set(User::getIntroduction, null)
      .set(User::getLastIp, null)
      .set(User::getInviter, null)
      .set(User::getUserState, 3)
      .set(User::getUpdateTime, LocalDateTime.now()));
  ```

### BUG-2 [P0] VIP 过期后永久无法再次激活：CAS 防重与过期状态机互相卡死

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/VipServiceImpl.java` 行 148-157；`mapper/VipMapper.java` 行 17-20
- 现有代码：
  ```java
  int inserted = baseMapper.insertIfNoActiveVip(vip);   // WHERE NOT EXISTS (SELECT 1 FROM bbs_vip WHERE userId=# AND state = 1)
  if (inserted == 0) { ... throw new BusinessException(VALIDATION_ERROR, "当前会员尚未过期"); }
  ```
- 问题：防重复激活的 CAS 依据是存在 `state=1` 行。而过期置 2 依赖 `expireVipIfNeeded()`，注释明确"由定时任务调用"，但全仓 grep 证实该方法**没有任何生产调用方（仅测试引用）**，项目里没有任何调度器触发它。于是过期 VIP 行的 state 永远停留在 1：
  - `getMyVip`/`isVip` 在内存里把过期记录标记为 2，对用户表现为"非会员"；
  - 用户重新付费后调用 `activateVip`，`insertIfNoActiveVip` 因旧行 state=1 而 NOT EXISTS 失败 → 返回 0 → 抛"当前会员尚未过期"。支付已完成（PayRecord PAID），VIP 却永远激活不了，且无退款逻辑兜底。
  - 触发条件：任何用户第一张会员卡过期后续费。
  - 后果：付费用户永久无法续费/激活会员，资金相关功能损坏。
- 修复：activateVip 抢占订单成功后、插入之前，先把该用户过期记录 CAS 置 2：
  ```java
  baseMapper.update(null, new LambdaUpdateWrapper<Vip>()
          .eq(Vip::getUserId, userId)
          .eq(Vip::getState, 1)
          .lt(Vip::getExpireTime, LocalDateTime.now())
          .set(Vip::getState, 2));
  ```
  并同时补一个定时任务（参考项目内 ShedLock 用法）调用 `expireVipIfNeeded` 作为兜底；或把 SQL 改为 `WHERE NOT EXISTS (SELECT 1 FROM bbs_vip WHERE userId=#{userId} AND state=1 AND expireTime > NOW())`。

### BUG-3 [P1] 注销冷静期流程永不完成：processPendingDeletions 无任何调用方

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java` 行 626-646
- 现有代码：`processPendingDeletions()` 将 `userState=3` 且 `updateTime` 早于 15 天前的用户置为 4，注释"由定时任务调用"。
- 问题：全仓 grep（含 feige-web、@Scheduled 任务清单）证实该方法只有测试调用，没有任何 @Scheduled 任务触发。叠加 BUG-1 后后果为：注销用户永远停在 state=3 冷静期——不能登录（"该账号已注销"）、没有任何取消注销的接口、内容匿名化"（由 content 域处理）"也永远不会发生，账号与数据陷入永久 limbo。
- 修复：新增定时任务（如每小时/每日）调用 `userService.processPendingDeletions()`，并加 @SchedulerLock 防多实例并发（项目已有 ShedLockConfig）。

### BUG-4 [P1] 登录记录全链路无写入方：连续登录奖励功能永久返回 0

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/LoginRecordServiceImpl.java`（整个读取链路）；写入端缺失于 `UserServiceImpl.loginByWechat/loginByPhone`
- 问题：对 `LoginRecord` 的全部引用仅 5 个文件（entity/mapper/service/impl + UserController 读取端点），全仓不存在任何 `insert`/`save` 调用（V11 迁移也无触发器），登录流程只更新 `lastLoginTime`。因此 `bbs_loginrecord` 永远为空：
  - `getConsecutiveLoginDays()` 恒为 0，`isFirstLoginToday()` 恒为 false；
  - `GET /v1/user/login-streak` 的"连续 3/7/15/30 天奖励弹窗"功能永久失效。
- 附带缺陷（同一实现）：`isFirstLoginToday` 用 `getRecentLogins(userId, 1)` 取的是"当前时刻往前 24 小时"窗口而非自然日（`since = now.minusDays(1)`），昨晚双人登录的用户今日首次登录会被误判为 false；应改为 `ge(createTime, LocalDate.now().atStartOfDay())`。
- 修复：在 loginByWechat/loginByPhone/adminLogin 成功后插入 LoginRecord（userId、loginIp、loginType、deviceInfo）；并修正 isFirstLoginToday 的自然日边界。

### BUG-5 [P1] 未成年人支付限额/时段控制未接入任何支付链路，纯死代码

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/MinorProtectionService.java` 行 82-150（validatePayment / validateTimeRestriction）
- 问题：全仓 grep 证实 `validatePayment`、`validateTimeRestriction` 仅被测试调用；payment 域（PaymentController/回调链路）与各订单创建路径均未引用。生产上只有 `isMinor/getContentFilterLevel/getMinorModeConfig` 被 UserController 的两个状态查询端点使用。即青少年模式的单笔/单日限额（含 SEC-M03"日累计校验"修复）与 22:00-06:00 禁用从未在实际支付中执行，T2.7 合规控制形同虚设。
- 修复：在虚拟支付下单与回调入口（VIP/AI 积分/赞赏等 `VirtualPaymentComplianceService.isVirtual` 为 true 的链路）调用：
  ```java
  minorProtectionService.validateTimeRestriction(userId);
  minorProtectionService.validatePayment(userId, amountCent);
  ```

### BUG-6 [P1] 签到并发防重实际失效：唯一约束不是"按天"，分布式锁在事务提交前释放

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/SignServiceImpl.java` 行 44-84、87
- 现有代码：`save(sign)` 捕获 `DuplicateKeyException` 注释"唯一约束拦截"；`sign.setSignTime(LocalDateTime.now())`；`scoreRecordService.addScore(userId, 6, null, rewardScore)`
- 问题：
  1. V1__baseline.sql 中 bbs_sign 唯一键是 `UNIQUE KEY uk_user_id_sign_time (user_id, sign_time)`——包含时分秒微秒的完整时间戳，而不是按天。两个并发的当日签到请求时间戳必然不同，`DuplicateKeyException` 兜底永远不触发，"修复 Bug#10"的并发防护是假的。
  2. 积分防重依赖 ScoreRecordServiceImpl 的 Redis 锁，但该锁在 `addScore` 的 finally 中释放，而外层 `dailySign` 事务尚未提交；并发请求 B 在 A"释放锁之后、提交之前"进入时，幂等查询看不到 A 未提交的流水，可再次加分 → 重复领取签到积分。
  3. 一旦竞态成功落了两行当日记录，后续 `getOne(当日范围)`（dailySign 行 44、getSignStatus 行 112）抛 TooManyResultsException，该用户当日 `/v1/sign/daily`、`/v1/sign/status` 持续 500。
- 修复：为 bbs_sign 增加 `sign_date DATE` 列（或生成列）并建 `UNIQUE(user_id, sign_date)`，插入时写 `DATE(sign_time)`；积分锁改用 `TransactionSynchronizationManager.registerSynchronization(afterCommit 释放锁)`，或幂等判断改走数据库唯一约束。

### BUG-7 [P2] 注销时 openId 先置 null 再判空，wechat:session 缓存永不清理

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java` 行 584、611-618
- 现有代码：
  ```java
  user.setOpenId(null);            // 行 584，匿名化
  ...
  if (user.getOpenId() != null) {  // 行 612，永远为 false
      redisTemplate.delete("wechat:session:" + user.getOpenId());
  }
  ```
- 问题：条件自相矛盾，`wechat:session:{openId}`（微信 session_key，TTL 3 天）在注销后不会删除，标注意为"Bug #168 补充"的清理逻辑是死代码。session_key 可用于解密该用户微信敏感数据，注销后仍滞留 Redis。
- 修复：在置空前先保存 `String openId = user.getOpenId();`，用局部变量清理缓存。（若按 BUG-1 改为 wrapper 方式，同样需在读取实体后、置空前提取 openId。）

### BUG-8 [P1] 短信 IP 限频基于 RemoteAddr：反代部署下全局限频桶，10 次/小时后全网短信不可用；且读-判-写存在竞态

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java` 行 180-208；调用方 `AuthController.java` 行 104-105
- 现有代码：
  ```java
  String ipCountStr = redisTemplate.opsForValue().get(ipKey);
  if (ipCount >= 10) { throw ... }
  ...
  redisTemplate.opsForValue().increment(ipKey);
  redisTemplate.expire(ipKey, Duration.ofHours(1));
  ```
  调用方传入 `httpRequest.getRemoteAddr()`。
- 问题：
  1. docker-compose 部署含 nginx 反代（docker-compose.yml 行 292），`getRemoteAddr()` 返回 nginx 容器 IP，所有用户共享同一个"IP"。服务层"同一 IP 每小时最多 10 次"变成**全局配额**：全网第 11 条短信/小时起手机号登录整体不可用（DoS，一张表就打挂）。项目已有代理感知的 `ClientIpUtils`（RateLimitAspect 在用），此处未使用。
  2. `get → 判断 → increment` 非原子，并发请求可同时读到 9 而全部通过；且每次请求都重置 1 小时 TTL。同手机号 60 秒限频（TTL>240 判断）同样是读-判-写，并发可重复发送。
- 修复：AuthController 改用 `ClientIpUtils.getClientIp(request)`；服务层限频改用 `increment` 返回值判断（先 increment 后比较，超限回减或直接用 `SET ... EX 60 NX` 式原子限频），避免读-判-写。

### BUG-9 [P2] 封禁/注销后存量 accessToken 最长 30 分钟内仍有效；refreshToken 服务层不校验用户状态

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserServiceImpl.java` 行 317-347（refreshToken）；佐证 `feige-web/.../security/JwtAuthenticationFilter.java` 行 50-75
- 问题：`refreshToken()` 验签 + Redis 比对后直接签发新 token，不查 `userState`；JwtAuthenticationFilter 只验签 + 查 JWT 黑名单，每个请求都不核对用户状态。当前封禁/注销的失效依赖 AdminController/deleteAccount 删除 Redis refresh key，已签发的 access token（TTL 1800 秒）在过期前始终可用，也没有加入 JwtBlacklistService。若后续任何代码路径只改 userState 而不删 Redis key（如直接 DB 运维），被封禁用户可继续刷新 token 长达 7 天。
- 修复：refreshToken 中 `getById(userId)` 后校验 `userState`（2/3/4 拒绝）；封禁/注销时对用户当前 access token 调用 JwtBlacklistService 吊销（或过滤器按 userId 维度校验状态缓存）。

### BUG-10 [P2] 关注 Redis 缓存被当作权威数据：部分集合/从 1 重建的计数导致关注关系与计数错误

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/FocusServiceImpl.java` 行 143-160（isFollowing）、79-88（follow 缓存重建）、228-253（计数）、260-275（getMutualFollowIds）
- 问题：
  1. `isFollowing` 在 `FOLLOW_KEY+uid` 存在时直接以 SISMEMBER 结果为准。该 Set TTL 1 小时，过期后仅由下一次 follow() 重建（只含新关注的人），此时所有历史关注关系都被误报为"未关注"（`GET /v1/user/follow/check/{tid}` 返回错误结果），不会回退 DB。
  2. `getFollowingCount/getFollowerCount`：计数 key 过期后，下一次 follow 的 `increment` 从 0 创建，值恒为 1，关注/粉丝数错报 1 长达 1 小时。
  3. `getMutualFollowIds` 声称"降级 DB 查询"但实现直接返回空集合（任一 key 过期即失配）；当前无生产调用方，暂无实际影响，但接口语义是错的。
- 修复：isFollowing 未命中时回源 DB 并回填整个 Set；计数 key 不存在时以 DB count 初始化再 increment；getMutualFollowIds 降级分支实现真实的 DB 互关查询或删掉该方法。

### BUG-11 [P2] CheckInService（Redis 签到）检查与置位非原子：并发重复加分；且使用默认时区与 DB 签到不一致

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/CheckInService.java` 行 38-71、39-42
- 现有代码：
  ```java
  Boolean alreadyChecked = redisTemplate.opsForValue().getBit(monthKey, bitIndex);
  if (Boolean.TRUE.equals(alreadyChecked)) return 0;
  redisTemplate.opsForValue().setBit(monthKey, bitIndex, true);  // 返回值被忽略
  ...
  redisTemplate.opsForZSet().incrementScore("leaderboard:scores", userId, points);
  ```
- 问题：getBit → setBit 两步非原子，并发双击两次都通过检查、都加分（setBit 本身返回旧值，本可直接用于原子判重）。`leaderboard:scores` 只增不减、被重复加分后排行榜永久偏高。另外 `LocalDate.now()` 用 JVM 默认时区，而 SignServiceImpl 显式用 Asia/Shanghai，容器为 UTC 时两套签到系统的"当天"边界不一致。缓解因素：该排行榜仅写不读（getScoreLeaderboard 无生产调用方），积分未同步到 user.scores，故降为 P2。
- 修复：直接使用 `Boolean first = setBit(monthKey, bitIndex, true); if (Boolean.TRUE.equals(first)) return 0;`（SETBIT 天然返回旧位，原子判重）；统一时区为 ZoneId.of("Asia/Shanghai")。

### BUG-12 [P2] 阿里云短信未配置/初始化失败时生产环境也返回 true，验证码静默不发送

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/AliyunSmsServiceImpl.java` 行 48-54、69-75
- 现有代码：
  ```java
  if (client == null) {
      log.info("【短信服务降级】验证码已生成: phone={}", maskedPhone);
      return true;   // 未区分环境
  }
  ```
- 问题：prod 下若 `sms.aliyun.*` 配置缺失或 Client 初始化失败，`sendVerifyCode` 仍返回 true，UserServiceImpl（行 215-222）认为发送成功，用户永远收不到验证码且无任何告警——手机号登录静默瘫痪，只能靠用户投诉发现。降级语义应仅限 dev。
- 修复：`if (client == null) { return !"prod".equals(activeProfile); }` 并在 prod 下于启动期（init）直接 fail-fast 抛出配置缺失。

### BUG-13 [P2] addGrowth 等级计算基于过期读取值且两步非原子写入，并发下等级可回退/滞留

- 文件：`server/feige-service/src/main/java/com/feige/service/domain/user/service/impl/UserLevelServiceImpl.java` 行 107-162
- 现有代码：
  ```java
  UserLevel level = getOrCreate(userId);          // 读取快照
  ...setSql("growth_value = growth_value + " + growthDelta)  // 原子加分（int 拼接，无注入）
  int newGrowth = level.getGrowthValue() + Math.max(growthDelta, 0);  // 基于快照
  int newLevel = calculateLevel(newGrowth);
  if (newLevel > oldLevel) { update(... set(level, newLevel)); }      // 非CAS覆盖
  ```
- 问题：成长值用 SQL 原子累加，但等级用"旧快照+增量"计算后无条件覆盖。并发场景下，读旧值的慢事务可以把别的线程刚写入的更高等级覆盖回低等级（等级字段回退），或停留在旧值，直到下一次成长值事件才自愈。等级仅影响展示与勋章检查，降为 P2。
- 修复：等级改为 `level = 计算自 (SELECT growth_value 之后)` 的单条 SQL：`UPDATE bbs_user_level SET level = <按新growth值CASE计算> WHERE user_id=? AND level < <新等级>`（只升不降），或先 `SELECT ... FOR UPDATE`。

---

## 范围外相关发现（调用方文件，供修复参考，不计入上表）

1. `feige-web/.../UserController.java` 行 244-250：`submitVerification` 的状态分支与语义颠倒——`state==1`（已通过）提示"审核中"，`state==2`（已拒绝）提示"已通过认证"并拦截。后果：**被拒绝的用户永远无法重新提交校友认证**，与 UserSchoolServiceImpl 允许 rejected 后重提的设计直接冲突。
2. `feige-web/.../UserController.java` 行 504：成就徽章"已认证"判定用 `user.getUserState() == 2`——userState 2 是**封禁**（0正常/1禁言/2封禁/3注销/4已注销），认证徽章只对被封禁用户点亮，正常认证用户永远拿不到。应改查 `userSchoolService.isVerified(userId)`。
3. `feige-web/.../AuthController.java` 行 202：`user.getUserType() != 9 && (user.getUserType() < 3 || ...)` 在 userType 为 null 时自动拆箱 NPE；且 adminLogin 全程未校验 userState，被封禁(state=2)管理员账号仍可正常登录拿全权 token。

---

## 已覆盖文件清单（61/61）

**entity (21)**：Badge, Focus, FocusBan, FocusSearchRecord, InfoCard, LoginRecord, LoginStatistics, School, SchoolCampus, SchoolInfo, Sign, Token, User, UserBadge, UserInfoCard, UserLevel, UserPhone, UserRecord, UserSchool, UserTag, Vip
**mapper (11)**：BadgeMapper, FocusMapper, InfoCardMapper, LoginRecordMapper, SchoolMapper, SignMapper, UserBadgeMapper, UserLevelMapper, UserMapper, UserSchoolMapper, VipMapper（唯一注解 SQL insertIfNoActiveVip 已审，无 ${} 注入）
**service 接口/组件 (14)**：BadgeService, FocusService, InfoCardService, LoginRecordService, MinorProtectionService, PiiEncryptionService, SchoolService, SignService, SmsService, UserLevelService, UserSchoolService, UserService, VipService, VirtualPaymentComplianceService
**service.impl (12)**：AliyunSmsServiceImpl, BadgeServiceImpl, CheckInService, FocusServiceImpl, InfoCardServiceImpl, LoginRecordServiceImpl, SchoolServiceImpl, SignServiceImpl, UserLevelServiceImpl, UserSchoolServiceImpl, UserServiceImpl, VipServiceImpl
**event (1)**：GrowthScoreEventListener
**util (1)**：UserLevelUtil
**其他 (1)**：package-info.java

交叉验证中读取的佐证文件（只读）：JwtAuthenticationFilter、SecurityConfig、AuthController、UserController、SignController、ContentController（school 端点）、AdminController（封禁路径）、PayRecordServiceImpl、ScoreRecordServiceImpl、PayConfigServiceImpl、SchoolEncryptConfig、application.yml、application-sharding.yml、V1/V11/V13 迁移 SQL、JwtUtils、CommonConstants。

（注：`server/feige-service/src/main/resources` 下不存在 mapper XML 文件，SQL 已通过 Mapper 注解 + MyBatis-Plus Wrapper 全量审查。）
