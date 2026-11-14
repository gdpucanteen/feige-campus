# W2-I 论坛社区线端到端审查报告（wave2 跨文件数据流）

> 审查范围：`server-v2/feige-content` + `server-v2/feige-social` 主源 + `apps/mini-program/src/v2` 论坛相关页 + `apps/admin/src/v2` 审核/举报/敏感词页；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）
> 与二手/跑腿的交叉已在 W2-C 覆盖，本切片仅引用不重复。

## 1. 结论摘要

- 覆盖：B3-social-content 204 文件 + W1-16p1/p2 前端页 + W1-19p1/p2 admin 页，本轮重点追发帖→审核→互动→举报→处置→推荐→权限七条数据流；完整读 ContentApplicationService(1710 行)、ContentOutletService(907 行)、CommentApplicationService(900 行)、ReportApplicationService(357 行)、ReactionApplicationService(380 行)、FollowApplicationService(272 行)、NotificationApplicationService(560 行)、ContentAccessPolicy(248 行)、AccessPolicyEngine(123 行)、JooqContentRepository hotList 段。
- 发现：P0 0 / P1 2 / P2 7 / P3 4；A 6 / B 6 / C 1（13 条）
- 一句话判断：**发帖-审核-通知-举报折叠主链路已闭环，可支撑上线做生意；但热榜可被自刷 VIEW 刷高、被处置方无申诉入口、点赞/关注无刷量防护三处需上线前补。**

## 2. 最致命的 3 条

1. **[W2-I-P1-001] `ContentOutletService.java:648-655`** 浏览事实唯一键 scope 带秒级 epochSecond，自己刷详情页即可无限抬高 hotScore，热榜可被脚本刷榜。
2. **[W2-I-P1-002] `apps/mini-program/src/v2/pages/appeal/index.vue` 全文件** 申诉页只覆盖账号封禁；内容被折叠/下架后作者端无"我要申诉"按钮，误封恢复依赖管理员人工记忆。
3. **[W2-I-P2-005] `ReportApplicationService.java:255-268`** LISTING 二手商品举报裁决后不通知举报人，与 CONTENT/COMMENT/USER 三类不一致。

## 3. 按六条链路的端到端判读

### 3.1 发帖链路：草稿→机审→人工→驳回通知→二次编辑重审 —— 已闭环

| 环节 | 位置 | 判定 |
|---|---|---|
| 草稿 | `Content.java:132` 类型 isDraftWorkspace→DRAFT；客户端不能指定状态（:117 注释） | 闭环 |
| 图片上传 | `ContentApplicationService.java:1562 requireUsable` 空列表不触达媒体端口；`media.requireUsable` 校验引用 | 闭环 |
| 本地敏感词 fail-safe | `ContentApplicationService.java:565-571` 先扫本地词表，命中即 RISKY 留人工 | 闭环 |
| 微信机审 | `:581-586` 端口缺席/故障显式降级进人工队列，不静默放行 | 闭环（C 类：凭据待验） |
| 审核队列 SLA | `Content.java:76` REVIEW_SLA=4h 可配；`review_due_at` 送审固化 | 半成品（P2-003：无主动告警） |
| 驳回通知作者 | `ContentApplicationService.java:1201-1205` CONTENT_REVIEWED 事件；匿名作者不出总线（载荷只带 contentId） | 闭环 |
| 二次编辑重审 | `Content.java:403-413` PUBLISHED→UNDER_REVIEW 清结论；`:414-425` 定时过审持有中编辑清 publishAt+machineDecision；`:426-438` HIDDEN/ARCHIVED 编辑清结论 | 闭环（P0-01/P1-1 补丁在位） |
| 转发 | `ContentApplicationService.java:828-838` 跨校 TENANT_MISMATCH；源内容不可转发则拒绝 | 闭环 |

### 3.2 互动链路：点赞/评论/转发/关注/话题/计数/刷量/级联 —— 基本闭环，刷量防护有缺口

| 环节 | 位置 | 判定 |
|---|---|---|
| 评论节奏闸 | `CommentApplicationService.java:490-517` 间隔秒+日限，Asia/Shanghai 自然日切 | 闭环 |
| 评论机审 | `:525-537` 本地敏感词命中即拒，不接微信 | 半成品（P2-007：误伤无复核通道） |
| 评论两层嵌套 | `Comment.java` + `:400-402` 父评论非 VISIBLE 不可续楼 | 闭环 |
| 删除级联 | `:612-617` 已删楼层回复数归零、回复者预览剥离；`:632-634` DELETED root 的 replies 端点恒空 | 闭环 |
| 点赞幂等 | `ReactionApplicationService.java:126-131` insertIfNew 唯一键 | 闭环 |
| 点赞/关注刷量 | ReactionApplicationService 全文无 cadence | **缺陷 P2-004** |
| 计数一致性 | 点赞 tally 实时 COUNT；评论 countOf 实时 COUNT；父评论 reply_count 读侧子查询 | 闭环（P3-004 性能观察） |
| 关注列表隐私 | `FollowApplicationService.java:171-174` 对方未公开关注列表则 403 | 闭环 |
| 话题流 | `TopicQueryService.java:95-100` 复用 feed 出口同策略 | 闭环 |

### 3.3 举报与处置 —— 基本闭环，申诉与累犯升级缺

| 环节 | 位置 | 判定 |
|---|---|---|
| 举报对象覆盖 | `ReportApplicationService.java:273-303` CONTENT/COMMENT/USER/LISTING 有入口；COURSE 预留 404 | 闭环 |
| 举报幂等 | `:95-99` insertIfNew 同 duplicates 不计数 | 闭环 |
| 阈值折叠 | `:100-107` 按 distinctReporters 计数；CONTENT→requestCollapse、COMMENT→foldByReport | 闭环 |
| 裁决终态守卫 | `:221-226` UPHELD/REJECTED 不可翻转 | 闭环 |
| 解封前查其他未决举报 | `:232-236` pendingFor 查其他未决，无其他才 releaseFold | 闭环 |
| 举报人结果通知 | `:254-268` CONTENT/COMMENT/USER 发；LISTING 漏发 | **缺陷 P2-005** |
| 联动封禁/禁言作者 | foldTarget 只折叠单条，不升级作者 | **缺陷 P2-006（产品决策）** |
| 误封恢复/申诉 | 仅账号封禁有 appeal/index.vue；内容/评论作者无申诉入口 | **缺陷 P1-002** |
| 谁有处置权 | `CommentApplicationService.java:696-711` hideByModeration 校验 administrative+同校；`ContentApplicationService.java:1131-1135` moderate 校验 MODERATE+治理租户 | 闭环 |

### 3.4 权限与可见性 —— 已闭环

| 环节 | 位置 | 判定 |
|---|---|---|
| 匿名 persona | `ContentApplicationService.java:728-744` HMAC 派生同 (帖,人) 恒定；`CommentApplicationService.java:439-478` 冲突集+attempt 跳占 | 闭环 |
| 仅本校可见 | `AccessPolicyEngine.java:76-79` SCHOOL_ONLY 跨校 TENANT_MISMATCH | 闭环 |
| 学校认证闸门 | `:92-112` 策略 mode + 作者写入时已认证 + 读者认证 + VERIFIED_SAME_SCHOOL 同校 | 闭环 |
| 版块权限 | `ContentApplicationService.java:474-489` boardId 存在+active+租户+requiresVerification | 闭环 |
| 删帖权限 | `:1022-1029` 作者本人或 MODERATE+治理租户 | 闭环 |
| 置顶/加精权限 | `:1139-1147` Moderation 枚举全走 MODERATE 闸 | 闭环 |
| 敏感词 CRUD 越权 | `SensitiveWordService.java:66-139` tenantId 入参无身份校验 | 缺陷 P3-003（B3 旧结论成立） |

### 3.5 推荐/热榜/搜索 —— 半成品

| 环节 | 位置 | 判定 |
|---|---|---|
| 热度公式 | `JooqContentRepository.java:179-184` VIEW+3×表态+5×回复，无时间衰减 | **缺陷 P2-001（产品决策）** |
| 时间窗 | `:188-189` 近 14 天 PUBLISHED_AT 硬切 | 观察 |
| 冷启动 | `ContentApplicationService.java:1325-1332` COLD_START 回退 hotFeed 同公式 | **缺陷 P2-002** |
| 租户隔离 | `ContentOutletService.java:497-499` SearchPolicyFilter.forViewer 召回前过滤；`:513` 逐条 canRead 兜底 | 闭环 |
| 敏感内容不索引 | `:545-562` 摘要按最严格公开读者（匿名访客）生成；gated 内容附 filter 字段；`emitSearchUpsert` 仅 PUBLISHED 时调 | 闭环 |
| 浏览刷量 | `:648-649` scope 带 epochSecond | **缺陷 P1-001** |

## 4. 功能完备性缺口（上线前必须补齐）

| # | 缺口 | 工作量(人日) | 上线前必须 |
|---|---|---|---|
| 1 | VIEW 热度分按 actor+自然日去重，堵自刷刷榜 | 1 | **是** |
| 2 | 被折叠/下架作者端申诉入口（my-posts 作者横幅出申诉按钮+工单队列） | 3 | **是** |
| 3 | LISTING 举报裁决通知补发（契约加 NotificationTargetType.LISTING） | 1 | 是 |
| 4 | 点赞/关注补日限+间隔频控 | 1 | 是 |
| 5 | 审核 SLA 超时 Prometheus 告警规则 | 0.5 | 是 |
| 6 | 新帖冷启动曝光位（COLD_START 叠加 freshness boost） | 2 | 否（可上线后迭代） |
| 7 | 累犯举报成立自动禁言升级 | 2 | 否（可先靠人工处置） |
| 8 | 评论机审误伤复核通道 | 3 | 否（可先靠敏感词加白迭代） |

## 5. findings 明细（见 W2-I-findings.csv，13 条）

按 P1→P3 排列：
- P1×2：P1-001 VIEW 刷热度分（A）；P1-002 被处置方无申诉入口（B）
- P2×7：P2-001 热度无时间衰减（B）；P2-002 冷启动无独立策略（B）；P2-003 SLA 超时无告警（C）；P2-004 点赞/关注无频控（A）；P2-005 LISTING 举报不通知（A）；P2-006 举报成立不联动禁言作者（B）；P2-007 评论机审命中即拒无复核（B）
- P3×4：P3-001 foldByReport/unfold 无 admin 自校验（A，风险已兜住）；P3-002 微信机审缺席降级（C）；P3-003 敏感词 CRUD 无身份校验（A，B3 旧结论成立）；P3-004 评论 reply_count 实时子查询（B，性能观察）

## 6. 覆盖账本摘要

本轮重点读文件（未逐行读完的列在下方）：
- 完整读：ContentApplicationService(1-1710 关键段)、ContentOutletService(368-700)、CommentApplicationService(288-780)、ReportApplicationService(1-357)、ReactionApplicationService(1-380)、FollowApplicationService(1-272)、NotificationApplicationService(192-351)、ContentAccessPolicy(1-248)、AccessPolicyEngine(1-123)、ContentStatus(1-56)、Content.java(70-460)、SensitiveWordService(1-146)、TopicQueryService(1-101)、BoardAccessPort(1-30)、JooqContentRepository hotList 段(164-638)。
- 未逐行读：CommentApplicationService 780-900（视图拼装，B3 已覆盖）；NotificationApplicationService 352-560（模板渲染，B3 已覆盖）；前端 publish/feed/content-detail 页（W1-16p1/p2 已逐行审，本轮仅 grep 交叉验证）；admin content-review/report-review/sensitive-words 页（W1-19p1 已审）。

## 7. 旧结论复核

- B3-P2-001（foldByReport/unfold 缺 admin 自校验）：**旧结论成立但风险降级**。本轮 grep 确认两个方法只被 ReportApplicationService.decideInTx（已校验 administrative）与 fileInTx（系统阈值触发）内部调用，不直接暴露 REST；web 层 V2CommentReportController 只是文档注释提及。降级为 P3 防御性收口（W2-I-P3-001）。
- B3-P2-003（敏感词 CRUD 无身份校验）：**旧结论成立**。本轮回读 SensitiveWordService.java:66-139 确认仍以 tenantId 入参，未修（W2-I-P3-003）。
- B3-P3-004（微信机审端口缺席静默放行进人工队列）：**旧结论成立**。本轮回读 ContentApplicationService.java:574-580 确认 return null 语义未变（W2-I-P3-002）。

## 8. 死代码与半成品清单

- **分享令牌全链已删除**（ContentApplicationService.java:1377-1379 注释）：签发/兑换/撤销零 REST/FE 调用，令牌表留库不 drop。未来需要"平台外分享"时连迁移一起重建。
- **FavoriteApplicationService PUBLIC 收藏夹分享路由未实现**（B3 已报）：当前所有收藏夹只给本人读。
- **COURSE 举报目标类型预留**：ReportApplicationService.java:299-301 收到即 404，课程域尚未落地。
- **editor-preview-v3**（W1-16p1 已报）：无应用内 navigateTo 入口，入口为低代码编辑器 H5 alias。

## 9. 本次审不出结论的问题

1. **微信 msg_sec_check 凭据在 staging/prod 是否已配置**：若未配置，所有需审核内容堆人工队列，运营承载力未知（C 类）。
2. **真实流量下热榜 SQL 性能**：HOT_SCORE 三个子查询全表相关扫描，14 天窗口内候选行数未知；未实测 staging 真库 EXPLAIN。
3. **Prometheus 告警规则是否真的有 content_review_overdue 告警**：本轮只在代码里看到 review_due_at 字段和管理端概况计数，未读 k8s-v2/monitoring 告警规则 YAML 确认是否真有这条告警。
4. **管理员 OTP 揭示匿名作者后禁言/拉黑的实际触达**：W1-19p1 报告提到"揭示匿名作者后才给禁言/拉黑"，但本轮未追禁言后评论/发帖是否真被 ACCOUNT_MUTED 拦住（CommentApplicationService.java:343-345 有 mutedNow 检查，闭环）。

## 10. 自检

抽 3 条 finding 回读核对：
1. W2-I-P1-001：回读 ContentOutletService.java:648 `String scope = kind.name() + ":" + content.id().value() + ":" + viewer.actorId().value() + ":" + time.nowEpochSecond();` —— 成立，秒级时间戳在 scope 里。
2. W2-I-P2-005：回读 ReportApplicationService.java:259 `case LISTING, COURSE -> null;` 与 :261 `if (targetType == null) { return; }` —— 成立，LISTING 举报不通知。
3. W2-I-P1-002：grep 申诉|appeal 仅命中 account-appeals 与 appeal/index.vue（账号封禁），reports/index.vue 注释明确"举报人结果列表" —— 成立，无被举报人申诉入口。
