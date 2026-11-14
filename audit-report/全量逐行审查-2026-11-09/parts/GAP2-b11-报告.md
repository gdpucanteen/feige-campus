# GAP2-b11 逐行审查报告

- reviewer: `GAP2@wave1`
- 切片: GAP2-b11
- 范围: `_inventory/GAP2-b11.txt` 共 45 个文件（platform 端口/运营服务/web 社交控制器/application.yml/V159-V161 迁移与回滚/pom/前端 page-editor-v3 测试/后端 5 个测试类）
- 方式: 逐文件真读，未抽样；InMemoryPorts.java 从第 81 行起（1-80 前批已读）；其余文件 1..EOF 全读。
- 回读抽检 3 条: OperationApplicationService.java:317-324（feedbackOf）、V2UserDirectoryController.java:60-68（租户收窄）、application.yml:245-248（events.transport 默认 memory），均与初读一致。

## 结论

本切片整体质量高，未发现 P0/P1/P2 缺陷。1 条 P3（纵深防御建议）。

## 审查要点

### 端口抽象（19 个 port 接口）
CrossTenantReadGateway / DeadLetter* / DomainEventPublisher / DurableJobRepository / EventBacklogProbe / EventTransport / FeedbackTicketRepository / InboxRepository / MediaIdempotencyLog / MediaMachineScanPort / AnnouncementRepository / ActivityRepository / AdSlotRepository / AdminExportJobRepository / AdminPush* / AdminReadGateway / AiRecordStore：均为带 Javadoc 的接口契约，注释明确失败语义、幂等、租户边界。无实现问题。

### 运营服务
- **OperationApplicationService**（379 行）：公告/反馈/导出/联系配置入口齐全。`listMyFeedback` 用 `tenant.actorId()` 收窄本人；`liveAnnouncements` 对非管理员以 `activeTenantId()==schoolId` 限本校；`requireAdmin` 覆盖管理端写路径。联系配置 `current()` 60s 缓存，异常回落 EMPTY_CONFIG（fail-closed）。
- **PagePublisher**（462 行）：发布/下线走 outbox 同事务事件 + release 状态机（PENDING→PUBLISHED→ROLLED_BACK），旧发布单回滚并 repoint 模板头，乐观锁 expectedVersion 贯穿。事务边界正确。
- **PlatformContactConfigService/Store**：C 端匿名 `/contact-support` 返回 media UUID（非签名 URL），失败 fail-closed 空配置。
- **XlsxArtifactWriter**：XLSX 导出落盘，分页写入。

### 社交控制器（web/rest/social）
- V2UserDirectoryController：用户搜索按 `actor.tenantId()` 收窄本校、排除自己、prefix 长度与 limit 有界。
- V2UserRatingController：他人评分公开只读（评分卡片设计），无敏感字段。
- V2FavoriteController：文件夹 requireFolder 校验、收藏/取消幂等。
- V2UserBlockController / V2FollowController / V2ReactionController / V2CommentReportController：均带登录态与幂等键，状态转换明确。

### 配置与迁移
- application.yml：`events.transport` 默认 `memory`（本地/单机），prod 由 capability 矩阵强制 rabbit（与 AGENTS.md 记录一致，非新缺陷）。限流规则表完整。
- V159/V160/V161 + U159/U160/U161：新增 errand_fee_sharing_settings、page_skin_config、activity.settled_at 列；回滚脚本对称 drop。V161 为 ALTER 既有表，无需 schema_catalog 新登记。

### 测试质量
- index.spec.ts（2036 行）：页面编辑器组件级测试，断言 DOM/API/乐观锁/409/origin 校验/重复提交守卫/回退画布，全部真实断言，无 disabled。
- V2AdminErrandControllerTest（1505 行）：跑腿后台 HTTP 面，租户谓词取自令牌、词表外 400、敏感动作审计闭环、收货码哈希不下发、403/401/409 全覆盖。
- AdminReadModelIT（1256 行）：Testcontainers 真 MySQL，验证 role 子查询、UNION 双表、审计密文落库、平台级行可见集、outcome 三态筛选。
- V2AdminOperationControllerTest（1250 行）：公告/页面草稿/反馈/导出/板块/活动写路径，幂等键重放与冲突、跨租户 403、学生 403、未认证 401。
- SecondhandStateMachineTest（1026 行）：二手担保交易状态机穷举——绕担保退款、重复放款/退款、终态唯一、CAS、审批引用、在途退款与裁决赛跑、孤儿到账审计。
- InMemoryPorts（1045 行，读 81-1045）：内存测试替身，忠实模拟仓储唯一键/乐观锁/幂等，Events 为内存列表（单测设计如此，非缺陷）。

## 发现

见 `GAP2-b11-findings.csv`：仅 1 条 P3。
