# 肥哥校园 (Feige Campus)

> 校园社区系统 — 全栈重构版
> Java 21 / Spring Boot 3.5 / Taro 4.2 Vue3 / Vue3 + Element Plus 2.9

## 快速开始

### 环境要求
- Java 21+
- Node.js 22+
- pnpm 10+
- MySQL 8.4+
- Redis 7.4+
- Elasticsearch 8.17+ (可选)

### 后端启动
```bash
cd server
mvn spring-boot:run
# 默认端口 8082，开发环境无需配置.env
```

### 前端启动
```bash
pnpm install
pnpm dev:admin    # 管理后台 → http://localhost:3100
pnpm dev:mini     # 小程序 → 微信开发者工具
```

### Docker部署
```bash
cp .env.example .env  # 填入密码和密钥
docker compose up -d
```

### 启用 Sharding 分库分表的前置条件（重要）
`sharding` profile（`SPRING_PROFILES_ACTIVE=prod,sharding`）会把 `bbs_content/bbs_comment/bbs_chat/
bbs_loginrecord/bbs_errand_order/bbs_pay_record` 的读写路由到分表（`content_0..15` 等）。
**启用前必须先把存量单表数据迁移到分表，否则历史数据将"全部不可见"（查询只落在空分表上）**：

1. 先执行迁移 DDL `V_sharding_001__create_shard_tables.sql` 创建空分表（按 `LIKE bbs_*` 复制结构）。
2. 把各单表存量数据按分片算法分发到分表，示例（以 `bbs_loginrecord` 按 `user_id` HASH_MOD 分 8 表为例；
   HASH_MOD 的哈希实现须与 ShardingSphere 一致，建议用 ShardingSphere 提供的工具类或
   `SHA(provider=OPENSSL)`/应用侧脚本生成，避免自写取模造成路由错位）：
   ```sql
   -- 概念示例；实际执行前请用小表验证路由一致后再全量执行
   INSERT INTO feige_user.login_record_0 SELECT * FROM feige_user.bbs_loginrecord WHERE <hash(user_id) % 8 = 0>;
   -- ... 其余 7 张分表同理
   ```
   单表与分片的对应关系见 `server/feige-web/src/main/resources/application-sharding.yml` 的
   `rules.sharding.tables`（分片列：bbs_content→userId、bbs_comment→contentId、bbs_chat→senderId、
   bbs_loginrecord→user_id、bbs_errand_order→school_id、bbs_pay_record→userId）。
3. 迁移期间建议停写或开启双写；迁移完成后校验各分表行数之和等于原单表行数，再切换 profile。
4. 回滚方案：去掉 `sharding` profile 即回到单表模式（切换窗口内的新写入需人工合并）。

## 项目结构
```
feige-campus/
├── server/              ← 后端 (Spring Boot 3.5 + Java 21)
│   ├── feige-common/    ← 通用模块 (安全/异常/配置)
│   ├── feige-service/   ← 业务模块 (Entity/Mapper/Service)
│   └── feige-web/       ← Web模块 (Controller/Security/Config)
├── apps/
│   ├── mini-program/    ← 小程序 (Taro 4.2 + Vue3)
│   └── admin/           ← 管理后台 (Vue3 + Element Plus 2.9)
├── docker-compose.yml   ← Docker部署
├── .env.example         ← 环境变量模板
└── 交接文档.md           ← 详细交接文档
```

## 技术栈
| 层 | 技术 |
|----|------|
| 后端 | Java 21, Spring Boot 3.5, MyBatis-Plus 3.5, Spring Security 6 |
| 前端-小程序 | Taro 4.2, Vue3, TypeScript |
| 前端-管理后台 | Vue3, Element Plus 2.9, Vite 6, UnoCSS, ECharts |
| 数据库 | MySQL 8.4, Redis 7.4, Elasticsearch 8.17 |
| 部署 | Docker Compose, Nginx (HTTPS) |

## 文档
- **[交接文档.md](交接文档.md)** — 完整项目交接文档(安全审计/Bug清单/性能优化/部署指南)
- **[.env.example](.env.example)** — 环境变量配置模板

## 深度审计与修复记录

### 第一轮：功能迁移 + P1安全加固
- 9大缺失功能模块迁移（七日情侣/邀请码抽奖/打卡支付等云函数本地化）
- SocialFeatureController 3个桩接口升级为完整业务实现
- 打卡支付云函数本地化（`payClockIn` → `ClockInService` + `PaymentService`）
- P1安全修复（ES认证/Redis加固/JWT黑名单/支付验签/文件上传Magic Number/限流/异常处理/HTTPS/CORS）
- OperationController 直注Mapper重构为 Service 层
- AuthController 密码MD5→BCrypt渐进迁移 + HMAC-SHA256手机号哈希
- 跑腿订单 CAS原子更新防并发双确认/双取消

### 第二轮：深度Bug扫描（30个Bug修复）
| # | 文件 | Bug描述 | 修复方案 |
|---|------|---------|----------|
| 1 | PaymentServiceImpl | 退款回调成功后设置状态为REFUNDING而非REFUNDED | 改为PayState.REFUNDED |
| 2 | PaymentServiceImpl | 提现回调成功后复用REFUNDING状态，语义错误 | 新增TRANSFERRED状态 |
| 3 | PaymentServiceImpl | refundCount计算始终为0或1，outRefundNo重复 | 改用 refundAmount 计数 |
| 4 | ChatServiceImpl | sendMessage未校验messageContent空值/XSS | 增加校验+XSS过滤 |
| 5 | ChatServiceImpl | sendMessage返回接收者副本而非发送者副本 | 返回senderCopy |
| 6 | ChatServiceImpl | markAsRead逐条更新效率低 | 改为单条UPDATE SQL |
| 7 | SocialFeatureServiceImpl | blindBoxUnpack的open_count可能变为负数 | 盲盒功能已整体下线（P8移除），代码删除 |
| 8 | SocialFeatureServiceImpl | sevenDayLikePerson取消心动未减squareLikeNum | 增加原子减操作 |
| 9 | SocialFeatureServiceImpl | sevenDayLikePerson返回的squareLikeNum是过期值 | 重新查询DB |
| 10 | SignController | dailySign并发请求可重复签到 | CAS原子插入+唯一约束 |
| 11 | ErrandOrderServiceImpl | confirmFinish骑手打款失败被静默吞掉 | 记录失败状态供重试 |
| 12 | ContentServiceImpl | publishContent Redis返回null时限流被绕过 | null视为限流失败 |
| 13 | ContentServiceImpl | likeContent Redis返回null时限流被绕过 | null视为限流失败 |
| 14 | ContentServiceImpl | toggleCollect非原子SADD+SREM竞态 | 改用Lua脚本 |
| 15 | JwtAuthenticationFilter | MDC未在请求结束后清理，线程池泄漏 | finally块清理MDC |
| 16 | AuthController | adminUserIds分割后未trim空白字符 | 加trim处理 |
| 17 | ClockInServiceImpl | payClockIn并发请求dayIndex重复 | CAS原子插入 |
| 18 | ClockInServiceImpl | confirmClockIn奖励发放失败不可重试 | 独立reward状态字段 |
| 19 | ExchangeController | redeem积分扣除在库存CAS之前 | 调整顺序：先CAS后扣分 |
| 20 | SignController | 直接注入Mapper绕过Service层 | 提取SignService |
| 21 | InformController | submit直接绑定实体导致Mass Assignment | 改用DTO+服务端赋值 |
| 22 | VoteServiceImpl | vote方法无@Transactional，Redis+DB不原子 | 加@Transactional |
| 23 | PaymentServiceImpl | handlePaySuccess无CAS，并发回调双履约 | CAS更新payState |
| 24 | SocialFeatureServiceImpl | invitationCode取ID前8位有碰撞风险 | 改用8位随机码+去重检查 |
| 25 | ContentServiceImpl | getContentById阅读量仅存Redis未同步DB | 增加DB更新 |
| 26 | ErrandRiderServiceImpl | toggleBan仍用read-modify-write模式 | 改为CAS原子切换 |
| 27 | UserController | getPublicProfile未递增主页浏览量 | 增加原子自增 |
| 28 | auth.ts | _persist重试块缺少user字段 | 补充user字段 |
| 29 | core.ts | 新用户login后未清除上一个用户的请求缓存 | login时触发缓存清除 |
| 30 | PartyController | detail返回null而非404 | 增加null检查抛NOT_FOUND |

### 第三轮：深度Bug扫描（35个Bug修复）
| # | 文件 | Bug描述 | 修复方案 |
|---|------|---------|----------|
| 31 | ContentController | getContentById返回null而非抛404 | 增加null检查抛NOT_FOUND |
| 32 | ContentController | getHotPost并发请求重复插入HotPostUser | 添加去重检查 |
| 33 | ContentController | getHomeContents未校验schoolId与JWT一致性 | 添加JWT schoolId校验 |
| 34 | WalletController | withdraw未在Controller层校验金额 | 添加金额>0校验 |
| 35 | WalletController | withdraw无最大金额限制 | 添加单次≤10000元限制 |
| 36 | AdminUserController | updateUserState用户不存在时静默返回ok | 改为抛NOT_FOUND |
| 37 | AdminUserController | updateUserState未校验state合法值 | 添加0/2白名单校验 |
| 38 | AIController | aiChatStream未校验消息长度 | 添加空值+2000字符限制 |
| 39 | AIController | aiChatStream未限流 | 添加@RateLimit |
| 40 | WeChatController | getWxacode未限流，可滥用微信API配额 | 添加@RateLimit |
| 41 | SecondhandServiceImpl | incrementViewCount仅存Redis未同步DB | 每10次浏览同步DB |
| 42 | SecondhandServiceImpl | updateStatus使用read-modify-write | 改为CAS原子UPDATE |
| 43 | AdmireServiceImpl | toggleLike/toggleDislike Redis Set无TTL | 添加30天TTL |
| 44 | CommentServiceImpl | likeComment缺少@Transactional | 添加事务注解 |
| 45 | AdminContentController | updateContentState未校验state合法值 | 添加0-3白名单校验 |
| 46 | CommentServiceImpl | likeComment Redis Set无TTL | 添加30天TTL |
| 47 | RatingServiceImpl | getObjectDetail使用read-modify-write更新浏览量 | 改为原子SQL |
| 48 | RatingServiceImpl | rate无并发插入保护 | 添加DuplicateKeyException捕获 |
| 49 | RatingServiceImpl | dislikeRating错误减少like_count | 移除like_count修改 |
| 50 | VipServiceImpl | getMyVip使用read-modify-write更新过期状态 | 改为CAS原子UPDATE |
| 51 | RemindServiceImpl | markAsRead使用read-modify-write | 改为CAS原子UPDATE |
| 52 | PartyServiceImpl | leaveParty使用read-modify-write更新numJoin | 改为原子SQL GREATEST |
| 53 | PartyServiceImpl | updateJoinState踢人时read-modify-write | 改为原子SQL GREATEST |
| 54 | PartyServiceImpl | updatePartyStatus使用read-modify-write | 改为CAS原子UPDATE |
| 55 | RewardServiceImpl | claimReward/finishReward使用read-modify-write | 改为CAS原子UPDATE |
| 56 | content-detail.vue | handleCollect仅切换本地状态未调API | 调用contentApi.collect |
| 57 | content-detail.vue | liked/collected未从服务端初始化 | 页面加载时获取状态 |
| 58 | core.ts | BASE_URL默认端口8080与后端8082不匹配 | 改为8082 |
| 59 | publish/index.vue | 未校验内容为空 | 添加空值+5000字限制 |
| 60 | login/index.vue | 使用any类型丢失类型安全 | 使用WxLoginResult接口 |
| 61 | TaskOrderServiceImpl | applyOrder未禁止发布者接自己任务 | 添加publisherId检查 |
| 62 | AdminDashboardController | getDashboardStats全表拉取PayRecord求和 | 改为SQL SUM聚合 |
| 63 | FocusServiceImpl | getFollowingList结果顺序与关注记录不一致 | 按关注记录顺序重排 |
| 64 | FocusServiceImpl | getFollowerList结果顺序不一致 | 按关注记录顺序重排 |
| 65 | RewardServiceImpl | createReward更新haveReward用read-modify-write | 改为原子UPDATE |
| -- | SearchController | 搜索接口未限流，可被恶意刷ES | 添加@RateLimit |
| -- | ContentController | 缺少收藏端点 | 添加POST /{contentId}/collect |
| -- | content.ts | 缺少collect/checkLike/checkCollect API方法 | 补充API方法 |

### 第四轮：深度审计 + 代码规范 + 编码修复（16个Bug修复）
| # | 文件 | Bug描述 | 修复方案 |
|---|------|---------|----------|
| 66 | VoteServiceImpl | vote方法Redis SADD成功后DB更新失败，Redis未回滚导致用户永久无法投票 | 添加try-catch回滚Redis |
| 67 | BlockRecordServiceImpl | toggleBlock并发请求竞态，check-then-insert无唯一约束兜底 | 添加@Transactional + DuplicateKeyException捕获 |
| 68 | AITokenServiceImpl | getAITokenByUserId并发创建Token记录竞态 | 添加DuplicateKeyException捕获 + 重新查询 |
| 69 | RatingServiceImpl | likeRating并发请求竞态，check-then-insert无原子保护 | 添加DuplicateKeyException捕获 |
| 70 | RatingServiceImpl | dislikeRating并发请求竞态，check-then-insert无原子保护 | 添加DuplicateKeyException捕获 |
| 71 | PageTemplateServiceImpl | savePage和publish方法缺失@Transactional | 添加事务注解 + @Slf4j |
| 72 | ScoreRecordServiceImpl | 英文错误消息与中文代码风格不一致 | 改为中文消息 |
| 73 | WalletServiceImpl | getProfitRanking使用内联FQN替代import | 改为使用已导入的类名 |
| 74 | ActivityController | getParticipants无主办方权限校验，泄露报名者手机号 | 添加ownerId/Admin校验 |
| 75 | InformServiceImpl | handleInform无state范围校验，可传入非法值 | 添加0-2白名单校验 + CAS防重复处理 |
| 76 | RagController | ragChatStream未校验消息长度，可发送超长消息 | 添加空值+2000字符限制 |
| 77 | RagController | uploadDocument缺失管理员权限校验 | 添加requireAdmin校验 |
| 78 | RagController | datasets方法name参数直接拼接URL，存在URL注入 | 改用URI模板变量 |
| 79 | VipServiceImpl | activateVip并发激活竞态，同一订单可重复使用 | CAS原子抢占支付订单 |
| 80 | DynamicPayConfigManager | classpath私钥临时文件未清理，导致文件泄漏 | 统一清理所有临时文件 |
| 81 | ExamineQuestionController | submitAnswers N+1查询，逐条selectById | 改为批量selectBatchIds |
| 82 | EsSearchServiceImpl | batchIndex每次循环调用isAvailable发起HTTP健康检查 | 提取indexContentInternal，只检查一次 |
| -- | 13个Java文件 | UTF-8 BOM编码标记导致潜在编译/工具问题 | 批量去除BOM |

### 第五轮：编译错误 + 安全漏洞 + 并发竞态 + 前端Bug（17个Bug修复）
| # | 文件 | Bug描述 | 修复方案 |
|---|------|---------|----------|
| 83 | LotteryServiceImpl | drawLottery重复声明变量`activity`导致**编译错误** | 移除冗余的重复声明和死代码 |
| 84 | ErrandRiderController | auditRider和toggleBan**缺少管理员权限检查**，任意用户可审核/封禁骑手 | 添加requireAdmin校验 |
| 85 | ErrandRiderController | pageRiders管理端接口缺少管理员权限，泄露骑手个人信息 | 添加requireAdmin校验 |
| 86 | PlateController | pagePlates管理后台接口缺少管理员权限 | 添加requireAdmin校验 |
| 87 | CourseImportController | importExcel无文件类型校验，可上传任意文件导致解析异常 | 添加.xlsx/.xls扩展名校验 |
| 88 | CourseImportController | importJson无JSON体大小限制，可发送超大请求导致OOM | 添加500KB大小限制 |
| 89 | AIController | executor线程池未注册@PreDestroy，应用关闭时**线程泄漏** | 添加@PreDestroy优雅关闭 |
| 90 | ErrandRiderServiceImpl | auditRider无auditState合法性校验，可传入任意整数值 | 添加1=通过/2=拒绝白名单 |
| 91 | SocialFeatureController | blindBoxUnpack的selectLimit参数无上限，可传超大值加载海量数据 | 盲盒功能已整体下线（P8移除），代码删除 |
| 92 | ErrandOrderServiceImpl | publishErrand无条件setIsPublic(1)覆盖Controller从DTO设置的值 | 改为仅null时设默认值 |
| 93 | CommentServiceImpl | likeComment中opsForSet().add()返回Long被当作Boolean比较，**NPE风险** | 改为Long类型正确比较 |
| 94 | LotteryController | create/draw/cancel接口无限流，可被恶意刷接口 | 添加@RateLimit |
| 95 | PaymentServiceImpl | refundWithOrderNum的refundSeq仅判断alreadyRefunded>0返回0或1，**第三次部分退款幂等键冲突** | 从refundNum字段提取实际退款序号 |
| 96 | PaymentServiceImpl | handleRefundSuccess使用updateById全量更新，**无CAS防并发回调** | 改为LambdaUpdateWrapper + WHERE state=REFUNDING |
| 97 | PaymentServiceImpl | handleTransferSuccess使用updateById全量更新，**无CAS防并发回调** | 改为LambdaUpdateWrapper + WHERE state=REFUNDING |
| 98 | content-detail/index.vue | 点赞数显示`upNum + (liked?1:0)`在用户已点赞时**重复计数** | 改用likeDelta追踪变化量 |
| 99 | PlateController | createPlate接受Plate实体直接绑定，**Mass Assignment漏洞** | schoolId从JWT强制注入 |
| 100 | LotteryServiceImpl | createLottery直接强转Map值为Integer/String，**ClassCastException风险** | 添加安全的类型转换辅助方法 |
