# B3-social-content 审查报告

- 切片：`server-v2/feige-social` + `server-v2/feige-content`
- 文件数：204（主源 ~120、测试 ~84）
- 行数：~28k
- 审查级别：L1 逐行静态
- 审查日期：2026-11-09

---

## 一、域 → 包 → 大约定

| 业务域 | 包 | 大约定 |
|---|---|---|
| 论坛帖 / Feed | `feige-content.application.ContentApplicationService` + `ContentOutletService` + `domain.Content` | 状态机 DRAFT→UNDER_REVIEW→PUBLISHED/HIDDEN/ARCHIVED/DELETED；八出口读策略唯一入口 `ContentAccessPolicy`；机器审 fail-safe（本地敏感词→微信 msg_sec_check→人工队列） |
| 评论 / 楼中楼 | `feige-social.application.CommentApplicationService` + `domain.Comment` | 两层嵌套硬约束；匿名 persona 同空同非空；举报阈值自动折叠；作者/管理员可删 |
| 点赞 / 收藏 / 表态 | `feige-social.application.ReactionApplicationService` | `insertIfNew` 唯一键幂等；目标存在性经 `ContentAccessQueryPort` 现问 |
| 关注 / 粉丝 | `feige-social.application.FollowApplicationService` | `insertIfNew` 幂等；取关写历史事实不删行；列表隐私过滤 |
| 收藏夹 | `feige-social.application.FavoriteApplicationService` | owner 校验；PUBLIC 分享路由未实现故列表只给本人；条目实时 COUNT |
| 举报 | `feige-social.application.ReportApplicationService` | `insertIfNew` 幂等登记；阈值自动折叠；裁决终态守卫；释放折叠前查其他待处理举报 |
| IM 私信 | `feige-social.application.DirectMessageApplicationService` + `domain.{Conversation,DirectMessage}` | 双方同校；请求态 3 条上限；撤回窗口；引用内容对收件人重过访问判定 |
| 通知 | `feige-social.application.NotificationApplicationService` | (recipient,dedupeKey) 唯一键幂等；正文不存、渲染时按收件人权限重解析；退订检查 |
| 敏感词 | `feige-content.application.SensitiveWordService` + `port.SensitiveWordRepository` | 词 2~64 字、批量上限 200、租户谓词必带；启停乐观锁 |
| 组局 / 投票 | `feige-content.application.ContentApplicationService.{joinParty,quitParty,closeParty,votePoll}` | 报名幂等（唯一约束）；投票唯一约束；关闭后不可再报 |
| 话题 | `feige-content.application.TopicQueryService`（读侧） | 列表读、可见性随内容策略 |

**跑腿/派单/骑手/履约：本切片内不存在。** 该域不在 feige-social 也不在 feige-content，需在交易切片审查。

---

## 二、状态机闭合性

### 内容状态机（ContentStatus.java）
- `DRAFT → UNDER_REVIEW`（提交审核）
- `UNDER_REVIEW → PUBLISHED / REJECTED / DRAFT`（裁决/打回）
- `PUBLISHED → HIDDEN / ARCHIVED`（隐藏/归档）
- `HIDDEN → PUBLISHED / UNDER_REVIEW / ARCHIVED / DELETED`（回审/恢复）
- `ARCHIVED → DRAFT / DELETED`
- `* → DELETED`（软删终态，不可逆）
- `SCHEDULED_*` 定时发布持有模型：审核通过后不立即发布，到点由调度器转 PUBLISHED。

**结论：状态迁移全部经 `requireCanTransitionTo` 守卫，DELETED 终态无出边，闭合。**

### 评论状态机（CommentStatus）
- `VISIBLE → FOLDED / DELETED`（折叠/删除）
- `FOLDED → VISIBLE`（解封）
- DELETED 为终态。

### 私信会话请求态
- 新会话 `pendingRequest=true` → 接收方回复/显式 accept → `pendingRequest=false`
- 发起方不能自接受（`requireReceiver`）。
- 请求态下发起方最多 3 条（应用层硬闸）。

---

## 三、重点项审查结论

### 3.1 权限 / IDOR
- **发帖/编辑/删除/举报/点赞/关注/收藏/发私信/撤回消息**：全部经 `ContentAccessPolicy` 或会话参与者校验或 owner 校验，租户谓词必带。**未发现按 id 直查绕过 scope 的路径。**
- **管理端读方法**（`adminThread`、`adminReportsByReporter`、`adminCommentsByAuthor`）：应用层不校验 `administrative()`，完全依赖 Web 层。**这是本切片最大的系统性防御面缺口**——见 findings B3-P2-002、B3-P3-003。
- **敏感词 CRUD**：方法签名直接收 `tenantId`，无身份上下文。见 B3-P2-003。

### 3.2 并发 / 幂等
- 点赞/收藏/关注：`insertIfNew` 唯一键 → 重复提交静默重放，不丢更新、不双计数。
- 举报登记：`insertIfNew` 同口径。
- 评论/发帖：`idempotency.start` + `requireProceed` + DB 唯一键双保险。
- 抢单：**本切片无抢单逻辑**（不在 social/content 域）。
- 计数器：组局报名数、投票数均由 DB COUNT/唯一约束维护，无内存计数器丢更新风险。

### 3.3 失败态
- 微信机审端口不可用 → 内容进人工队列（fail-safe，不放行）。✅
- 通知推送（RealtimeDeliveryPort）失败 → 不阻断业务返回（站内信已落库）。✅
- 拉黑过滤端口故障 → **fail-open**（B3-P3-002），产品已注释"拉黑是偏好不是安全边界"。
- MQ/事件发布失败：`DomainEventPublisher` 由调用方决定是否阻断。通知 `issue()` 在 insert 成功后 publish，publish 异常不回滚通知行。

---

## 四、跨线交叉点判定

### 4.1 论坛内容带货二手
- **结构化商品卡片：不存在。** Content 聚合无 `attachedListingId` 字段，帖子/评论不能挂商品卡片，带货只能靠纯文本贴链接。
- **举报商品后商品是否连带下架：否。** ReportApplicationService.decideInTx 对 LISTING 目标只折叠社交侧收藏/点赞，不通知二手模块下架（B3-P2-005）。
- **内容下架后商品是否连带：否。** 无结构化关联，无级联。
- **结算归属：本切片不涉及。** 社交/内容域无金额、无订单、无结算代码。

### 4.2 跑腿单与 IM
- **跑腿沟通是否走站内 IM：本切片无跑腿代码。** ConversationListingLinkPort 只绑二手商品（listingId），不绑跑腿单。
- **消息里是否泄露手机号等 PII：** DM 正文是自由文本，SensitiveWordScanPort 只做词表 contains 匹配，**不检测手机号/微信号正则模式**（B3-P2-006）。
- **DirectMessage 域无 phoneNumber/contact 字段**，PII 只可能出现在自由文本 body 里。

---

## 五、Findings 汇总

| ID | 级别 | 处置 | 位置 | 一句话 |
|---|---|---|---|---|
| B3-P2-001 | P2 | A | CommentApplicationService.java:719-746 | foldByReport/unfold 缺 admin 自校验 |
| B3-P2-002 | P2 | A | ReportApplicationService.java:204-213 | adminReportsByReporter 无上下文与 admin 校验 |
| B3-P2-003 | P2 | A | SensitiveWordService.java:66-139 | 敏感词 CRUD 全部以 tenantId 入参无身份校验 |
| B3-P2-004 | P2 | B | DirectMessageApplicationService.java:463 | sendInTx 嵌套调 open() 事务边界待确认 |
| B3-P2-005 | P2 | A | ReportApplicationService.java:270-310 | 举报二手商品后社交层折叠但不通知二手模块下架 |
| B3-P2-006 | P2 | B | DirectMessageApplicationService.java:495-499 | DM 正文无 PII 模式检测（手机号/微信号） |
| B3-P3-001 | P3 | A | ContentApplicationService.java:246-289 | joinParty 幂等重放模式与 publish/edit 不一致 |
| B3-P3-002 | P3 | B | ContentOutletService.java:488-491 | 拉黑过滤端口故障 fail-open |
| B3-P3-003 | P3 | A | CommentApplicationService.java:546-562 | adminThread/adminCommentsByAuthor 无 admin 自校验 |
| B3-P3-004 | P3 | C | ContentApplicationService.java:577-580 | 微信机审端口缺席时静默放行进人工队列 |
| B3-P3-005 | P3 | C | Content.java 全文件 | 帖子/评论无结构化商品卡片字段 |
| B3-P3-006 | P3 | C | ConversationListingLinkPort.java:18-43 | 会话绑定端口仅支持二手商品不支持跑腿单 |

**P0：0 条。P1：0 条。P2：6 条。P3：6 条。**

---

## 五、死代码与未接线

- `SensitiveWordService` 中 `WordRow` 的 `revision` 字段：启停用乐观锁，但列表/详情不暴露 revision 给客户端——客户端拿不到 expectedRevision 就无法调用 setEnabled。**这是已知的客户端契约缺口**，不是死代码，但需确认前端是否通过其他途径获取 revision。
- `FavoriteApplicationService` 注释提到 "PUBLIC 收藏夹分享页" 路由未实现（行 200-201），当前所有收藏夹只给本人读。`readableBy` 方法已删除。

---

## 六、本次审不出结论

1. **UnitOfWork 传播级别**：B3-P2-004 的实际风险取决于 UnitOfWork.inTransaction 的 Spring 传播配置（REQUIRED vs REQUIRES_NEW），需读 `kernel.tx` 实现确认。
2. **Web 层是否真的对管理端读方法做了 admin 校验**：应用层没做，若 Web 层也漏了就是实际越权。需审查 web 控制器切片验证。
3. **微信 msg_sec_check 凭据在 staging/prod 是否已配置**：若未配置，所有待审内容都堆人工队列，运营承载力需确认。
4. **测试文件（~84 个、~12k 行）未逐行读完**：抽样审查了主源对应的测试存在性，断言质量未逐行验证。
