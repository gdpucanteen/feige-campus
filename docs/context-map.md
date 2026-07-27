# 肥哥校园 — 限界上下文映射图 (Context Map)

> P2-11: 后端领域重构 (Bounded Context)

## 1. 限界上下文总览

```
┌─────────────────────────────────────────────────────────────────────┐
│                      肥哥校园系统 (Feige Campus)                      │
├──────────┬──────────┬──────────┬──────────┬──────────┬──────────────┤
│  User    │ Content  │ Errand   │  Trade   │ Social   │  Payment     │
│  用户     │ 内容     │ 跑腿     │ 二手交易  │ 社交     │  支付        │
├──────────┼──────────┼──────────┼──────────┼──────────┼──────────────┤
│  AI      │ Course   │ Rating   │Operation │ Shared   │              │
│  AI服务   │ 课表     │ 评价     │ 运营     │ Kernel   │              │
└──────────┴──────────┴──────────┴──────────┴──────────┴──────────────┘
```

## 2. 各限界上下文详情

### 2.1 User (用户上下文)
- **包路径**: `com.feige.service.domain.user`
- **核心实体**: User, UserSchool, Vip, Token, School, LoginRecord, Sign, Focus
- **核心服务**: UserService, UserSchoolService, VipService, FocusService, SignService, SchoolService, LoginRecordService
- **职责**: 用户注册/登录/认证、学校管理、会员管理、关注关系、签到

### 2.2 Content (内容上下文)
- **包路径**: `com.feige.service.domain.content`
- **核心实体**: Content, Comment, Plate, BbsConfig, Admire, HotPostLibrary, BlockRecord, Vote, Inform
- **核心服务**: ContentService, CommentService, BbsConfigService, AdmireService, HotPostService, BlockRecordService, VoteService, PlateService, SearchService
- **职责**: 帖子发布/浏览/搜索、评论管理、板块管理、点赞、热帖、投票、举报

### 2.3 Errand (跑腿上下文)
- **包路径**: `com.feige.service.domain.errand`
- **核心实体**: ErrandOrder, ErrandRider, RiderBalanceRecord, TaskOrder, TaskOrderApplicant, TaskChat
- **核心服务**: ErrandOrderService, ErrandRiderService, TaskOrderService
- **职责**: 跑腿订单管理、骑手管理、骑手余额、任务订单

### 2.4 Trade (二手交易上下文)
- **包路径**: `com.feige.service.domain.trade`
- **核心实体**: Secondhand, SecondHandChat, SecondHandRider, ExchangeItem, ExchangeRecord
- **核心服务**: SecondhandService, SecondHandChatService, ExchangeService
- **职责**: 二手商品发布/交易、二手聊天、积分兑换

### 2.5 Social (社交上下文)
- **包路径**: `com.feige.service.domain.social`
- **核心实体**: Party, PartyJoin, SevenDayCouple, SignUpActivity, BlindBoxRecord, LotteryActivity, ClockInActivity, Chat, ScoreRecord, Reward
- **核心服务**: PartyService, SignUpService, SocialFeatureService, LotteryService, ClockInService, ChatService, ScoreRecordService, RewardService
- **职责**: 局部社交活动、七日情侣、盲盒、抽奖、打卡、聊天、积分、奖励

### 2.6 Payment (支付上下文)
- **包路径**: `com.feige.service.domain.payment`
- **核心实体**: PayConfig, PayRecord
- **核心服务**: PaymentService, PayConfigService, WalletService
- **职责**: 微信支付、支付配置、钱包余额

### 2.7 AI (AI上下文)
- **包路径**: `com.feige.service.domain.ai`
- **核心实体**: AIToken, AIAgentRecord, AISearchRecord, CozeDataset, ExamineQuestion
- **核心服务**: AITokenService, CozeService, EsSearchService, ExamineQuestionService
- **职责**: AI对话、AI搜索、Token管理、RAG知识库、答题系统

### 2.8 Course (课表上下文)
- **包路径**: `com.feige.service.domain.course`
- **核心实体**: CourseTable, CourseSchedule, UserCourseConfig, UserCourseRemind
- **核心服务**: CourseTableService, CourseImportService, EduSystemService
- **职责**: 课程表管理、教务系统对接(CAS登录)、课程提醒

### 2.9 Rating (评价上下文)
- **包路径**: `com.feige.service.domain.rating`
- **核心实体**: RatingCategory, RatingObject, RatingLike, RatingStatistics
- **核心服务**: RatingService
- **职责**: 评价对象管理、评价分类、点赞、统计

### 2.10 Operation (运营上下文)
- **包路径**: `com.feige.service.domain.operation`
- **核心实体**: OperationRecord, PageTemplate, Advertisement, PopupNoRemind, Remind
- **核心服务**: OperationManagementService, PageTemplateService, RemindService
- **职责**: 运营记录、页面模板、广告管理、弹窗管理、提醒消息

### 2.11 Shared Kernel (共享内核)
- **包路径**: `com.feige.common`
- **核心组件**: DomainEvent, DomainEventPublisher, CommonResult, ErrorCode, SecurityUtils, JwtUtils, 各种枚举
- **职责**: 跨上下文共享的领域事件、通用结果封装、安全工具、通用枚举

## 3. 上下文关系映射

### 3.1 领域事件流 (Domain Event Flow)

```
User Context ──── UserRegisteredEvent ──────> Social Context (初始化社交数据)
                ─────────────────────────────> Operation Context (统计注册量)

Content Context ── ContentPublishedEvent ───> AI Context (ES索引同步)
                ────────────────────────────> Social Context (通知关注者)

Payment Context ── PaymentCompletedEvent ───> Errand Context (履约跑腿订单)
                ────────────────────────────> Social Context (打卡活动激活)
                ────────────────────────────> User Context (VIP激活)

Errand Context ─── ErrandOrderCreatedEvent ─> Social Context (通知附近骑手)
                ────────────────────────────> Payment Context (创建支付订单)
```

### 3.2 服务依赖关系 (允许的跨域调用)

| 调用方 | 被调用方 | 交互方式 | 说明 |
|--------|----------|----------|------|
| Payment Service | User Service | 接口调用 | 获取用户openId用于支付 |
| Payment Service | Errand Service | 接口调用 | 支付成功后履约跑腿订单 |
| Content Service | BlockRecord Service | 接口调用 | 过滤被拉黑作者的内容 |
| Admin Controllers | All Services | 接口调用 | 管理后台需跨域查询 |

### 3.3 禁止的跨域访问

- ❌ Controller 直接注入 Mapper（必须通过 Service 层）
- ❌ 跨域直接注入其他域的 Mapper（必须通过 Service 接口）
- ❌ 跨域直接操作其他域的 Entity（必须通过 Service 接口返回数据）

## 4. 架构约束 (ArchUnit 强制执行)

以下约束通过 `BoundedContextArchitectureTest` 在 CI 中强制执行:

1. **Mapper 隔离**: 每个域的 Mapper 只能被同域的 Service 访问
2. **Service Impl 位置**: Service 实现类必须在 `service.impl` 子包中
3. **Entity 位置**: 标注 `@TableName` 的实体必须在 `entity` 子包中
4. **Controller 隔离**: Controller 不能直接依赖 Mapper
5. **领域事件**: 所有 Event 类必须继承 `DomainEvent`

## 5. 重构历史

| 日期 | 变更 | 说明 |
|------|------|------|
| 2026-07-22 | 初始重构 | 从扁平包结构迁移到领域包结构，257+文件迁移 |
