# W2-P 数据一致性 跨文件追踪报告（L2）

> 审查范围：`server-v2` 计数/缓存/报表/推送写读路径，`apps/admin/src/v2/views/dashboard` 时间窗；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要

- 覆盖：社交/内容/二手/钱包/平台推送/报表缓存关键写读路径 20+ 文件；完整读 14，部分读 6（大文件按行段精读）
- 发现：P0 0 / P1 1 / P2 3 / P3 3；A 4 / B 2 / C 1
- 一句话判断：**用户侧看到的点赞/评论/关注/销量/钱包数字基本都是实时 COUNT 事实表，无冗余列漂移；但管理后台跨校报表是空闭环、日报时间桶与前端"近 7 天"本地自然日错位 8 小时、推送计数口径诚实但 totalTargets 是创建时快照。**

### 最致命的 3 条

1. **[W2-P-P1-001] `cross_tenant_analytics_view` 全仓无任何写入方**——平台管理员跨校报表永远返回空。`feige-infrastructure/.../JooqCrossTenantReadGateway.java:33` 只读；`feige-bootstrap/.../db/migration/V6__search_and_read_models.sql:90` 建表后无 INSERT/调度任务/触发器；类注释自称"由对账任务派生"，对账任务不存在。
2. **[W2-P-P2-001] 日报时间桶 = UTC 自然日，前端窗口 = Asia/Shanghai 自然日，错位 8 小时**——`JooqAdminReadGateway.java:594-597` `inWindow` 用 `LocalDateTime.ofInstant(x, ZoneOffset.UTC)`，`dailySeries`（:604）`GROUP BY DATE(created_at)` 在 UTC 列上切 UTC 日；而 `apps/admin/src/v2/views/dashboard/index.vue:369-412` `startOfDay` 用浏览器本地 `setHours(0,0,0,0)` 构造窗口。第一天/最后一天的柱是残缺 UTC 桶（北京 08:00 切日）。wave1 已发现"近 7 天对不上"，本切片定位到根因。
3. **[W2-P-P2-002] `stats.counterIncremented` 事件管道无生产者**——`feige-bootstrap/.../event/StatsCounterEventHandler.java:11` 消费端、`EventKind.java:70` 契约、`feige.v2.stats.queue` 队列、`stats_counter` 表全部就位，但业务侧 grep 不到任何 `publish(STATS_COUNTER_INCREMENTED)`。`stats_counter` 除课程评分（`RatingApplicationService.java:201-205` 同步 recompute）外恒为空。用户侧无影响（读路径都直接 COUNT 事实表），但跨校/聚合读模型是空闭环。

---

## 2. 节一：计数/汇总漂移

### 2.1 设计取向：事实表实时 COUNT（无冗余列）

本仓库主流计数**不走冗余列**，每次读都对 append-only 事实表 `COUNT`：

| 指标 | 事实源 | 读取点 | 是否冗余列 |
|---|---|---|---|
| 点赞数 | `content_reaction`（生效行，publicCountable 档位） | `ReactionApplicationService.java:143` `reactions.tally()`；`ContentStatsQuery.java:17-20` | 否 |
| 评论数 | `content_comment`（未软删、state≠DELETED） | `ContentStatsQuery.java:15-16`；`JooqCommentThreadQueryAdapter.countOf` | 否 |
| 关注/粉丝数 | `follow_fact`（active=1） | `FollowApplicationService.java:178-180` `countActiveFollowers/Following` | 否 |
| 收藏数 | `content_reaction` kind=FAVORITE 生效行 | `ContentStatsQuery.java:25`；收藏夹 item_count 是对 `favorite_item` 的实时子查询（`ReactionApplicationService.java:165-177` 注释明确） | 否 |
| 转发数 | `content.repost_of` 指向 PUBLISHED 行 | `ContentStatsQuery.java:21-24` | 否 |
| 卖家成交量 | `secondhand_order` seller 侧 COMPLETED | `SecondhandSellerSummaryApplicationService.java:53` `summaries.countSold()` | 否 |
| 课程评分 | `course_rating` 直方图 | `RatingApplicationService.java:195-205` recompute 覆盖 `stats_counter` | **是（同步 recompute，事务内重算覆盖）** |
| 钱包余额 | `ledger_entry` 借贷分录 | `WalletApplicationService.java:171-177` 复式 post；`InMemoryPorts.java:226-234` 测试用分录重算 balanceAfter 校验 | 否（无余额列，余额=分录和） |
| 二手商品 PV | `secondhand_listing.view_count` 列 | `SecondhandListingRepository.java:158-161` `UPDATE ... SET view_count=view_count+1` | **是（原子自增列）** |
| 内容 PV | `content_fact` kind=VIEW counted=1 | `ContentStatsQuery.java:13-14` `JooqContentFactRepository.tally` | 否（事实表） |
| 内容/商品 UV | `content_view_user` / `secondhand_listing_view_user` 一人一行 PK | `ContentViewPort.java:10-15`；`ListingViewPort.java:10-15` | 否（唯一键挡重） |

### 2.2 同事务性

- 点赞/关注/评论：写事实与读计数在**同一事务**（`ReactionApplicationService.java:109` `unitOfWork.inTransaction`；`FollowApplicationService.java:80`）。幂等键 `(actor,target,kind)` 唯一索引挡并发重复（:126 `insertIfNew`）。取消点赞追加 revoked 事实，计数自动回退。**无漂移风险。**
- 二手 PV 自增：`UPDATE view_count=view_count+1` 是单条原子 SQL，库内自增无读改写窗口；但它在**详情读路径**触发，不在任何业务写事务里，DB 抖动时静默失败（`ListingViewPort.java:14-15` "失败由调用方兜底，不阻断详情读取"）。PV 少计后**无对账任务**把它与独立事实源对齐——但 PV 本身没有独立事实源（它就是"详情被打开次数"），漂移上限 = DB 错误次数，且只影响展示。**P3。**
- 课程评分 recompute：`RatingApplicationService.recomputeAggregate` 在提交/删除评分后同步重算直方图并 `stats.recompute` 覆盖（:201-205），幂等。**无漂移。**
- 钱包余额：复式分录，`LedgerApplicationService.post` 借货平衡；`ReconciliationApplicationService` 有四向对账（支付渠道账单/钱包/结算/退款）与补偿单。**有修复机制。**

### 2.3 死管道：`stats_counter` 的 likes/views/orders 桶

`StatsCounterEventHandler.java:40-53` 消费 `stats.counterIncremented` 事件做 `increment(tenant,subject,metric,delta)`。但全仓 grep 不到任何业务代码 publish 这个事件（只有 `EventKind.java:70` 契约登记、handler 注册 `V2EventBusinessHandlerConfiguration.java:188`、测试）。`stats_counter` 表的 likes/views/orders/... 桶**永远为 0**。由于业务读路径全部走事实表 COUNT，用户看不到错数；但任何未来若按"读模型更快"改为读 `stats_counter`，会直接读到 0。**建议要么接生产者，要么删表+删处理器，别留半成品。**

---

## 3. 节二：缓存与 DB 一致性

### 3.1 内容读缓存（Redis）

- **Key 设计**：`ContentCacheKeyFactory.java:50-56` `v2:content:{tenantId}:{policyVersion}:{viewerClass}:{outlet}:{contentId}`。租户维度、策略版本、读者认证类都进 key。缺 policyVersion 会在学校策略从 OFF 改 VERIFIED_SAME_SCHOOL 后把旧投影漏给无权读者（:22-28 注释明确）。**设计正确。**
- **读者维度**：按 `ViewerClass`（8 桶：匿名/未认证/在审/已认证同校/已认证他校/管理员等）分片，**不按用户**。列表出口刻意不缓存（:67-77），因为 V55 拉黑是按人后置过滤，同桶两人候选集不同——缓存列表会越权。
- **失效**：写路径在事务内收集 `pendingEvictions`，**提交后** `evictAfterCommit` 批量删（`ContentApplicationService.java:504-506, 806-808`）。策略变更走 `policyChangeKeys` 枚举有限 key 批量删（:169-187），不做 SCAN。**无二次删除**：提交与 evict 之间存在小窗口，并发读会把旧投影回填缓存直到 TTL。TTL 由调用方透传 `SETEX`（`RedisContentCacheAdapter.java:72-84`），ttl≤0 拒绝写入（防永久缓存漏内容）。
- **降级**：未配 Redis 时 `UnconfiguredContentCacheAdapter` 拒绝式 fail-closed；读路径把 `CAPABILITY_NOT_CONFIGURED` 翻译成"跳过缓存直查库"并 WARN（`UnconfiguredContentCacheAdapter.java:19-22`）。坏值反序列化失败即删（`RedisContentCacheAdapter.java:62-68`）。**无缓存穿透保护**（未命中直接打 MySQL，无空对象/布隆），但详情是点查，影响有限。

### 3.2 其他 Redis 用途

- `RedisWsNotifySubscriber` / `RedisWsNotificationChannelAdapter` 走 Redis Pub/Sub 做 WS 扇出，不存业务计数。
- `JooqStatsCounterGateway` 是 DB 表不是 Redis。
- 未发现业务计数用 Redis INCR 做权威值。

---

## 4. 节三：报表与统计口径

### 4.1 时间窗（本切片核心发现）

| 路径 | 口径 | 位置 |
|---|---|---|
| 前端 dashboard "近7天" | **浏览器本地自然日**边界（`setHours(0,0,0,0)`），带本地 UTC 偏移 RFC3339 | `apps/admin/src/v2/views/dashboard/index.vue:369-412` |
| 后端 `inWindow`（overview/funnel/流水指标） | Instant→LocalDateTime **ZoneOffset.UTC** 比较 UTC 列，[from,to) 含头不含尾 | `JooqAdminReadGateway.java:594-597` |
| 后端 `dailySeries` 按天分桶 | `GROUP BY DATE(created_at)`，created_at 是 UTC LocalDateTime → **UTC 日历日** | `JooqAdminReadGateway.java:604-607` |
| 后端 `operational_report` 派生表 | `date(created_at)` + `date_sub(curdate(),interval 90 day)` → 取决于 MySQL 会话时区；docker 默认 UTC | `JooqAdminReadGateway.java:406-431` |
| 跨校 `crossTenantStats` | `LocalDate.ofInstant(fromDate, ZoneOffset.UTC)` → **UTC 日** | `AdminQueryService.java:170-171` |
| 推送每日频率上限 | **Asia/Shanghai 自然日** `SERVER_ZONE` | `AdminPushTaskWorker.java:44, 172-173` |
| UV "当日新增浏览" | 注释明示 **UTC 当日窗口** | `ContentViewPort.java:29-30`；`ListingViewPort.java:29-30` |

**结论**：前端传的 [from,to) Instant 本身是对的（本地午夜转成了正确的 UTC 瞬间），`inWindow` 比较 Instant 也对；但 `dailySeries` / `operational_report` / `crossTenant` 按 **UTC 日历日**切桶，与前端"本地自然日"柱形图对齐时，第一天和最后一天会被截成 8 小时残桶。管理员在北京时间早上 8 点前看"今天"，会发现今天的柱从 8 点才开始涨。这就是 wave1 报告的"近 7 天对不上"。

**修复方向（B 类，需 PM 拍）**：报表到底按 UTC 还是 Asia/Shanghai 自然日？中国校园产品按本地自然日更合理，应在 SQL 里 `CONVERT_TZ(created_at,'+00:00','+08:00')` 后再 DATE()，并统一推送日上限与 UV 日窗。

### 4.2 金额口径

- overview 成交额：`ORDERS` 派生表（`JooqAdminReadGateway.java:198-201`）把 `secondhand_order.amount_minor` 与 `errand_order.fee_minor` UNION ALL；`operational_report` GMV 只 sum `payment_state='PAID'` 的 `fee_minor`+`amount_minor`（:426-431）。**口径：已支付流水，含退款前金额；退款额未从 GMV 扣减。** 后台 GMV 与小程序卖家看到的"已售"（COMPLETED 订单数，`SecondhandSellerSummaryApplicationService.java:53`）**口径不同**：后台 GMV 含已退款订单，卖家 soldCount 只数 COMPLETED。管理员与卖家对账时会差一笔退款额。**B 类，需 PM 确认是否在报表里加净 GMV 列。**

### 4.3 去重口径

- DAU：`device_session` 每日 `COUNT(DISTINCT account_id)`（:419-421, 648-655），已去重。
- UV：一人一行 PK，天然去重。
- 漏斗四步：窗口内独立事实（`AdminQueryService.java:114-119` 注释），未跨步骤去重。

### 4.4 公告/推送"已发送人数"真实性

- **运营推送**：`AdminPushTask.deliveredCount` = **站内信事实行成功落库的收件人数**（`AdminPushTaskWorker.java:196-199`：`SENT/IN_APP_ONLY → DELIVERED`）。微信订阅消息/服务号是 best-effort，通道关/未授权 = 适配器 fail-closed 降级，**不计入 failed 也不计入 delivered**（`AdminPushTask.java:24-27` 注释明确"绝不假装送达"）。单收件人异常被 catch 记 FAILED 并 WARN 留痕（:200-207）。**不虚报。**
- **公告**：`announcement` 表本身**没有"已发送人数"列**（`Announcement.java:17-47`），发布只是状态 PUBLISHED + 发 `announcement.published` 事件（`OperationApplicationService.java:75-79`），由事件消费者扇出站内信。后台列表不展示"送达 N 人"。**不存在虚报成功的位置。**
- **小问题**：`totalTargets` 是创建时 `targets.estimate(filter)` 的快照（`AdminPushApplicationService.java:66,75`），运行期间新注册/新绑定学校的用户不会被游标枚举到，也不计入 delivered/skipped/failed。后台看到"目标 10000 / 已送达 9500"，差的 500 可能是中途新增用户而非失败，**没有"运行时新增未投递"列**。P3。

---

## 5. 一致性矩阵

| 指标 | 来源 | 是否同事务 | 偏差风险 | 修复机制 |
|---|---|---|---|---|
| 点赞数 | `content_reaction` 事实表 COUNT | 是（写事实+幂等键同一 tx） | 极低 | 事实表即真值，撤销追加 revoked 行 |
| 评论数 | `content_comment` COUNT | 是 | 极低 | 事实表即真值 |
| 关注/粉丝数 | `follow_fact` active COUNT | 是 | 极低 | 事实表即真值 |
| 收藏数/夹内 item_count | `content_reaction` / `favorite_item` 子查询 | 是 | 极低 | 无冗余列（`ReactionApplicationService.java:165-177`） |
| 内容 PV | `content_fact` VIEW counted=1 | 否（读路径追加事实行） | 低（DENIED_READ 不进数） | 事实表即真值 |
| 内容 UV | `content_view_user` PK 一人一行 | 否（读路径 insertIfAbsent） | 极低（PK 挡重） | 事实表即真值 |
| 二手商品 PV | `secondhand_listing.view_count` 列自增 | 否（单条原子 UPDATE） | 低（DB 错静默丢 1，无独立事实源） | **无**（展示性，不修） |
| 二手商品 UV | `secondhand_listing_view_user` PK | 否 | 极低 | 事实表即真值 |
| 卖家成交量 | `secondhand_order` COMPLETED COUNT | 是 | 极低 | 实时 COUNT |
| 课程评分均值/分布 | `course_rating` 直方图 recompute 覆盖 `stats_counter` | 是（写评分后同步重算） | 低 | recompute 幂等覆盖 |
| 钱包余额 | `ledger_entry` 复式分录和 | 是（post 借贷同事务） | 极低 | 四向对账 `ReconciliationApplicationService` + 补偿单 |
| `stats_counter` likes/views/orders | **无生产者** | — | **空表**（除课程评分桶） | **无**（死管道） |
| `cross_tenant_analytics_view` | **无写入方** | — | **空表** | **无**（P1） |
| 后台 GMV | `secondhand_order.amount_minor`+`errand_order.fee_minor` PAID SUM | 实时 SQL | 中（含退款，未扣减；UTC 日桶） | 无退款净额列（B 类） |
| DAU | `device_session` 日 COUNT DISTINCT account | 实时 SQL | 低（UTC 日桶 vs 本地日） | 无 |
| 推送 delivered | 站内信事实落库成功计数 | 是（每批 CAS 累加） | 低（微信 best-effort 不计入，诚实） | 租约回收+游标重跑+幂等键兜底 |
| 推送 totalTargets | 创建时 estimate 快照 | — | 中（运行期新增用户漏计） | 无"中途新增"列（P3） |
| 内容读缓存 | Redis key=tenant+policyVersion+viewerClass | 写后 evict（提交后） | 低（小窗口回填，TTL 兜底） | 策略变更批量枚举 key 删除 |

---

## 6. 本次审不出结论的问题

- **C 类**：Redis 真接入后 TTL 具体值、缓存未命中到 MySQL 的实际 QPS、缓存雪崩时数据库承压——需 staging 实测。
- **C 类**：`cross_tenant_analytics_view` 是否曾有写入脚本后来被删？本切片只审了工作树，git 历史未翻（规范禁 git 操作）。
- 推送 worker 在多副本下 `addOutcomeCounts` CAS 租约回收路径的实际行为——需真 RabbitMQ + 多副本压测。

## 7. 自检

- 抽 3 条 finding 回读：
  1. `JooqCrossTenantReadGateway.java:33` 确为 `table(name("cross_tenant_analytics_view"))`，只读 select；grep 全仓无 insert。
  2. `JooqAdminReadGateway.java:595` 确为 `LocalDateTime.ofInstant(from, ZoneOffset.UTC)`；`dashboard/index.vue:371` 确为 `day.setHours(0,0,0,0)`。
  3. `AdminPushTaskWorker.java:197` 确为 `case SENT, IN_APP_ONLY -> Outcome.DELIVERED`；微信异常走 catch 记 FAILED 或降级不计。
- 行号均为本切片实际 Read/Grep 命中行。
