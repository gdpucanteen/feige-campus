# 论坛表态数修正与评论置顶实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to execute this plan task-by-task with review checkpoints. Steps use checkbox (`- [ ]`) syntax for tracking. Do not spawn subagents unless the user asks for delegation.

**Goal:** 在不伪造真实互动事实的前提下，让校管理员可调整帖子/评论的展示表态数、管理评论置顶，并让帖子作者置顶自己发布的评论。

**Architecture:** 真实公开表态继续从 `content_reaction` 汇总；按租户与目标存储独立的有符号展示修正，读端同时返回真实数和展示数。评论置顶通过作者/管理员两个来源槽位保存，管理员槽优先显示；复用现有帖子置顶，不增加首页大板块。V2 OpenAPI、后端服务、PC 治理页和小程序评论区端到端接通。

**Tech Stack:** Java 21、Spring Boot 4.1、Maven 多模块、jOOQ、Flyway、Spring Security；OpenAPI 3.1 与 `openapi-typescript`；Taro 4.3、Vue 3、TypeScript；管理端 Vue 3、Element Plus、Vite 8。

## Global Constraints

- 仓库按 V2-only 交付：唯一后端是 `server-v2`，新增业务 API 只能使用 `/api/v2/**`，客户端新功能只能落在各自 `src/v2/`。
- 所有租户敏感读写都从可信身份上下文取得 tenant/school scope，不能信任请求体或查询参数中的租户 ID。
- API 改动必须同步 OpenAPI、生成类型、前后端实现和契约测试。
- 数据库改动必须增加配对 Flyway `V*` 与回滚 `U*`，并运行迁移门禁与迁移集成测试。
- 点赞真实事实不因运营修正而新增、撤销或改写；修正值不参与热帖排序、通知、积分或真实表态者名单。
- 管理员数字修正和管理置顶必须校验权限、学校和状态；带操作理由、审计记录、幂等键及并发冲突保护。
- 新能力必须闭环覆盖契约、授权、存储、前端、失败态、可观测性与测试；未实测的 Docker、通知和目标环境能力必须标为未验证。
- 不提交密钥、个人隐私、生产数据或本地构建产物；只提交本任务文件，不带入共享工作树其他改动。

---

## 文件与责任边界

| 边界 | 文件 | 责任 |
|---|---|---|
| 契约 | `packages/api-contract/openapi.yaml`、`packages/api-contract/generated/typescript/schema.d.ts` | 真实/展示表态计数、置顶摘要、作者和管理员动作、管理员调整读写模型 |
| 计数领域 | `server-v2/feige-social/src/main/java/com/feige/v2/social/domain/ReactionDisplayAdjustment.java`、`server-v2/feige-social/src/main/java/com/feige/v2/social/port/ReactionDisplayAdjustmentRepository.java`、`server-v2/feige-social/src/main/java/com/feige/v2/social/application/ReactionDisplayAdjustmentApplicationService.java` | 有符号修正、版本冲突、计数上下限、目标与租户校验 |
| 置顶领域 | `server-v2/feige-social/src/main/java/com/feige/v2/social/domain/CommentPin.java`、`server-v2/feige-social/src/main/java/com/feige/v2/social/port/CommentPinRepository.java`、`server-v2/feige-social/src/main/java/com/feige/v2/social/application/CommentPinApplicationService.java` | 作者/管理员置顶槽位、有效置顶选择、状态转移与事件历史 |
| 持久层 | `server-v2/feige-bootstrap/src/main/resources/db/migration/V219__forum_engagement_controls.sql`、`server-v2/feige-bootstrap/src/main/resources/db/migration/rollback/U219__forum_engagement_controls.sql`、`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/social/JooqReactionDisplayAdjustmentRepository.java`、`JooqCommentPinRepository.java` | 租户隔离、唯一约束、CAS、批量读取、不可变置顶事件 |
| 计数读模型 | `ContentStatsQuery.java`、新增 `ContentEngagementStatsQuery.java`、`ContentOutletService.java`、`ContentListItem.java`、jOOQ 批量查询与 `V2ContentController.java` | 帖子详情及每页信息流都返回真实表态数和修正展示数；列表只按一页 ID 批量查表态，不查询高增长浏览事实 |
| 社交 API | `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/social/V2CommentController.java`、`V2ReactionController.java`，新增 `V2CommentPinController.java` | 评论计数、置顶评论摘要、作者置顶和表态写回执 |
| 管理 API | 新增 `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminCommentEngagementController.java`，修改 `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminAuditService.java` | 管理端调整数、评论置顶/取消置顶、原因与审计 |
| PC | `apps/admin/src/v2/api/admin.ts`、`apps/admin/src/v2/views/comments/index.vue`、`apps/admin/src/v2/views/comments/index.spec.ts`、`apps/admin/src/v2/views/content-review/index.vue`、`apps/admin/src/v2/views/content-review/index.spec.ts` | 在现有行操作中提供轻量控制，不增加独立大页面 |
| 小程序 | `apps/mini-program/src/v2/pages/content-detail/index.vue`、`apps/mini-program/src/v2/pages/content-detail/index.spec.ts`、`apps/mini-program/src/v2/pages/feed/index.vue` | 顶部展示置顶评论、作者本人评论操作、实际/展示计数一致更新 |
| 观测与本地化 | `V2Metrics.java`、`MicrometerV2Metrics.java`、`docs/architecture-v2/OBSERVABILITY.md`、`packages/i18n/src/locales/{zh-CN,zh-TW,en-US,ja-JP}.json` | 低基数修正/置顶成功与冲突指标、四语文案 |
| 使用手册与索引 | `docs/用户使用手册.md`、`docs/管理员使用手册.md`、`docs/README.md` | 两端操作说明和文档索引 |

初版计划按 V215 预留 V216/U216；实施时 V216–V218 已被共享工作树中的其他迁移占用，因此本功能落在 V219/U219。后续不得复用已登记编号。

## Task 1：建立修正值与置顶的持久化基础

**Files:**

- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/domain/ReactionDisplayAdjustment.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/ReactionDisplayAdjustmentRepository.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/domain/CommentPin.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/CommentPinRepository.java`
- Create: `server-v2/feige-social/src/test/java/com/feige/v2/social/domain/ReactionDisplayAdjustmentTest.java`
- Create: `server-v2/feige-social/src/test/java/com/feige/v2/social/domain/CommentPinTest.java`
- Create: `server-v2/feige-bootstrap/src/main/resources/db/migration/V219__forum_engagement_controls.sql`
- Create: `server-v2/feige-bootstrap/src/main/resources/db/migration/rollback/U219__forum_engagement_controls.sql`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/social/JooqReactionDisplayAdjustmentRepository.java`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/social/JooqCommentPinRepository.java`
- Create: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/social/JooqReactionDisplayAdjustmentRepositoryTest.java`
- Create: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/social/JooqCommentPinRepositoryTest.java`
- Modify: `server-v2/feige-bootstrap/src/test/java/com/feige/v2/db/V2SchemaInstallIT.java`
- Modify: `server-v2/feige-bootstrap/src/main/resources/db/migration/V219__forum_engagement_controls.sql` 中的 `schema_catalog` 登记

**Interfaces:**

- `ReactionDisplayAdjustment` 保存 `tenantId`、`ReactionTargetType`、`targetId`、有符号 `adjustment`、`revision`、`changedBy`、`updatedAt`；`displayCount(actualCount)` 返回 `max(0, actualCount + adjustment)`，并在 long 溢出时拒绝。
- `CommentPin` 保存 `tenantId`、`contentId`、`commentId`、`Source`（`AUTHOR`/`ADMIN`）、`actorId`、`pinnedAt` 和 `revision`。
- 置顶生命周期还需要 `deactivateForComment(tenantId, contentId, commentId, cause, actorId)`：作者自删、管理员删除/隐藏、举报折叠时清除作者与管理员两个槽并追加失效事件；恢复可见不自动恢复任一槽。
- 在 `ContentAccessQueryPort` 增加专供服务端授权比较的 `Optional<PublicId> authorOf(PublicId contentId)`；不要把只用于通知路由的 `ownerForNotification` 拿来做置顶授权。
- `V2Metrics` 新增 `reactionDisplayAdjustment(String targetType, String outcome)` 和 `commentPin(String source, String action, String outcome)`；标签值限定为枚举小集合，不带账号/帖子/评论 ID、昵称或自由文本理由。
- 修正状态按 `(tenant_id, target_type, target_id)` 唯一；置顶当前态按 `(tenant_id, content_id, source)` 唯一；置顶历史是 append-only，记录 actor、source、action、commentId 和发生时间。
- 两个仓储提供租户限定的读取与 CAS 更新；置顶仓储另提供当前有效评论校验所需的帖子/评论关联查询，不提供跨租户全表读取。

```java
public record ReactionDisplayAdjustment(long tenantId, ReactionTargetType targetType,
        PublicId targetId, long adjustment, long revision, PublicId changedBy, Instant updatedAt) {
    public long displayCount(long actualCount) {
        if (actualCount < 0) throw new IllegalArgumentException("actualCount must be non-negative");
        return Math.max(0L, Math.addExact(actualCount, adjustment));
    }
}

public record CommentPin(long tenantId, PublicId contentId, PublicId commentId,
        Source source, PublicId actorId, long revision, Instant pinnedAt) {
    public enum Source { AUTHOR, ADMIN }
}
```

V219 使用以下存储形状（索引名可按代码约定调整，租户键、唯一键和 append-only 性质不可改）：

```sql
CREATE TABLE reaction_display_adjustment (
    tenant_id BIGINT NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    target_id BINARY(16) NOT NULL,
    adjustment BIGINT NOT NULL DEFAULT 0,
    revision BIGINT NOT NULL DEFAULT 0,
    changed_by BINARY(16) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, target_type, target_id)
) ENGINE=InnoDB;

CREATE TABLE comment_pin_state (
    tenant_id BIGINT NOT NULL,
    content_id BINARY(16) NOT NULL,
    source VARCHAR(16) NOT NULL,
    comment_id BINARY(16) NOT NULL,
    actor_id BINARY(16) NOT NULL,
    revision BIGINT NOT NULL,
    pinned_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, content_id, source),
    UNIQUE KEY uk_comment_pin_target_source (tenant_id, comment_id, source)
) ENGINE=InnoDB;

CREATE TABLE comment_pin_event (
    event_id BINARY(16) NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    content_id BINARY(16) NOT NULL,
    comment_id BINARY(16) NOT NULL,
    source VARCHAR(16) NOT NULL,
    action VARCHAR(32) NOT NULL,
    actor_id BINARY(16) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    KEY idx_comment_pin_event_target (tenant_id, content_id, occurred_at, event_id)
) ENGINE=InnoDB;
```

在 `schema_catalog` 把三表登记为 `TENANT_OWNED`；`comment_pin_event.append_only=1`，当前态和修正快照为 0。没有修正行时按 `adjustment=0, revision=0` 返回；首次成功写入创建 revision 1。计数沿用现有 `ReactionKind.publicCountable()` 聚合口径（公开点赞/表态档位），排除私有收藏、转发和举报。

- [ ] **Step 1: 先写领域边界测试**，覆盖负值截零、正值叠加、溢出拒绝和两个置顶来源独立存储。

```java
@Test
void displayCountAddsAdjustmentAndNeverGoesBelowZero() {
    var targetId = PublicId.random();
    var changedBy = PublicId.random();
    var down = new ReactionDisplayAdjustment(7L, ReactionTargetType.CONTENT, targetId,
            -5L, 1L, changedBy, Instant.EPOCH);
    var up = new ReactionDisplayAdjustment(7L, ReactionTargetType.COMMENT, PublicId.random(),
            4L, 1L, changedBy, Instant.EPOCH);

    assertThat(down.displayCount(3L)).isZero();
    assertThat(down.displayCount(8L)).isEqualTo(3L);
    assertThat(up.displayCount(3L)).isEqualTo(7L);
}
```

- [ ] **Step 2: 运行定向测试并确认旧实现失败。**

Run: `cd server-v2; mvn -B -ntp -pl feige-social -am -Dtest=ReactionDisplayAdjustmentTest,CommentPinTest -Dsurefire.failIfNoSpecifiedTests=false test`
Expected: FAIL，因为领域类型尚不存在。

- [ ] **Step 3: 写 V219/U219 与领域类型。** 增加修正状态表、评论置顶状态表、append-only 置顶历史表及 `schema_catalog` 分类；三个表均用 BINARY(16) ID 和非空 tenant scope。`comment_pin_event` 登记为 append-only，不添加 `updated_at`/`deleted_at`。U219 按历史、置顶当前态、修正状态的顺序回滚。更新 `V2SchemaInstallIT`，确认空库安装后表、索引和分类均存在。

- **回滚边界：** U219 只适用于尚未产生生产写入的环境；产生数据后用向前修复或恢复演练处理，不把删表描述为安全回切。

- [ ] **Step 4: 实现 jOOQ CAS 仓储并先写仓储失败测试。** 测试同帖同来源只能一条、同帖作者槽与管理员槽可并存、跨租户读取为空、旧 revision 写入返回 `OPTIMISTIC_LOCK_CONFLICT`、每次状态切换追加一条历史事件。

- [ ] **Step 5: 运行持久层与迁移门禁。**

Run: `cd server-v2; mvn -B -ntp -pl feige-infrastructure -am -Dtest=JooqReactionDisplayAdjustmentRepositoryTest,JooqCommentPinRepositoryTest -Dsurefire.failIfNoSpecifiedTests=false test`
Run: `node scripts/v2/check-v2-migrations.mjs`、`node scripts/v2/check-schema-catalog.mjs`、`node scripts/v2/check-baseline-table.mjs`
Expected: 定向测试通过；迁移/V-U 配对/表分类全部通过。Docker-backed `V2SchemaInstallIT` 在有 Docker 的环境另跑，不以静态门禁替代。

- [ ] **Step 6: 按当前任务文件提交。** `git add` 只加 Task 1 列出的文件，提交信息：`feat(social): add engagement adjustment and pin storage`。

## Task 2：实现修正与置顶应用服务

**Files:**

- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/ReactionDisplayAdjustmentApplicationService.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/CommentPinApplicationService.java`
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/config/SocialConfiguration.java`
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/CommentApplicationService.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/CommentPinLifecyclePort.java`
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/ReactionRepository.java`
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/ReactionApplicationService.java`
- Modify: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/social/JooqReactionRepository.java`
- Modify: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/social/JooqReactionRepositoryTest.java`
- Modify: `server-v2/feige-social/src/test/java/com/feige/v2/social/application/ReactionApplicationServiceTest.java`
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/ContentAccessQueryPort.java` 与 `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/social/JooqSocialContentAccessQuery.java`
- Modify: `server-v2/feige-social/src/test/java/com/feige/v2/social/SocialFixtures.java`
- Create: `server-v2/feige-social/src/test/java/com/feige/v2/social/application/ReactionDisplayAdjustmentApplicationServiceTest.java`
- Create: `server-v2/feige-social/src/test/java/com/feige/v2/social/application/CommentPinApplicationServiceTest.java`
- Modify: `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2SocialConfiguration.java`
- Modify: `server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/observability/V2Metrics.java`
- Modify: `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/observability/MicrometerV2Metrics.java`
- Modify: `docs/architecture-v2/OBSERVABILITY.md`
- Modify: `scripts/v2/check-metric-emission.mjs`
- Modify: `scripts/v2/check-metrics-contract.mjs`

**Interfaces:**

- `ReactionDisplayAdjustmentApplicationService.adjust(SocialCommandContext ctx, ReactionTargetType targetType, PublicId targetId, long adjustment, long expectedRevision)` 返回 `AdjustmentView(actualReactionCount, adjustment, reactionCount, revision)`。
- 实际数按 `ReactionKind.publicCountable()` 汇总；`FAVORITE`、`REPOST`、`REPORT` 不参与。批量读取使用一条分组 SQL，不按每个表态档位/目标分别触发查询。服务不写 reaction、notification、growth 端口。
- `ReactionRepository.publicCount(tenantId, targetId, targetType)` 增加单查询聚合入口，jOOQ 以可信 tenant、target/type、`revoked_at IS NULL` 和公开 kind 集合一次 COUNT；`ReactionApplicationService.totalCountOf(tenantId, targetId, targetType)` 改为调用它，保持单档 `tally`、actor 名单和写事实语义不变。
- `CommentPinApplicationService` 提供 `pinByAuthor(ctx, contentId, commentId)`、`unpinByAuthor(ctx, contentId, commentId)`、`pinByAdmin(ctx, commentId)`、`unpinByAdmin(ctx, commentId)`、`effectivePin(tenantId, contentId)`。有效展示选择管理员槽，否则选择作者槽；查询前过滤非 `VISIBLE` 评论。
- pin/unpin 写命令复用 `SocialCommandContext.idempotencyKey` 与 `IdempotentCommandRepository`；相同键重放不重复写 pin 事件，不同键对已经成立的同一状态也按幂等空操作返回。
- `CommentPinApplicationService.statesByCommentIds(tenantId, contentId, ids)` 批量返回 `authorPinned/adminPinned` 两个布尔位，供管理员内容评论页判断是否显示“置顶/取消置顶”；不对每一行单独查询。
- `CommentApplicationService` 经 `CommentPinLifecyclePort` 在自删、管理员隐藏/删除、举报折叠并发起 `CommentPinApplicationService.deactivateForComment(...)`；恢复路径只恢复评论状态，不复原 pin。

```java
public record AdjustmentView(long actualReactionCount, long adjustment,
                             long reactionCount, long revision) { }

public record PinView(PublicId contentId, PublicId commentId, CommentPin.Source source,
                      long revision) { }
```

- [ ] **Step 1: 写失败测试，先覆盖权限与并发规则。** 使用 `SocialFixtures` 建帖子作者、评论作者和异校用户。断言非帖主不能作者置顶、帖主不能置顶他人评论、评论必须属于路径帖子、隐藏/删除评论不能置顶、管理置顶覆盖作者槽且管理取消后恢复作者槽、重复提交不重复写事件；评论自删/管理隐藏/举报折叠会清除两类 pin，恢复可见不复置。
- [ ] **Step 1a: 先写聚合计数回归。** `ReactionApplicationServiceTest` 断言 `totalCountOf` 只调用一次 `publicCount`，且 mock 验证收藏、转发、举报不计入公开总数；`JooqReactionRepositoryTest` 验证 tenant/target/type/revoked/kind 谓词。

- [ ] **Step 2: 运行两个新用例并确认失败。**

Run: `cd server-v2; mvn -B -ntp -pl feige-social -am -Dtest=ReactionDisplayAdjustmentApplicationServiceTest,CommentPinApplicationServiceTest -Dsurefire.failIfNoSpecifiedTests=false test`
Expected: FAIL，因为服务和存储接线尚未实现。

- [ ] **Step 3: 实现应用服务及事务边界。** 修正服务比较预期 revision；评论 pin 服务从可信 `SocialCommandContext` 取 actor/tenant，调用新增的 `ContentAccessQueryPort.authorOf(contentId)` 只在服务端比较帖子作者，绝不把真实作者 ID 写入公开响应。作者槽只允许评论真实作者与帖主为同一人；管理员槽只允许管理员角色和同租户目标。应用服务在新增、替换、取消、冲突分支发射相应低基数指标。

- [ ] **Step 4: 将服务接入 `V2SocialConfiguration.java`，并把 pin lifecycle 端口注入 `CommentApplicationService`。** 向 `SocialFixtures` 增加 in-memory 仓储；替身需模拟 tenant、唯一键、CAS、状态清除与 append-only 事件，不可用全局 map 省略 tenant 维度。

- [ ] **Step 5: 重跑应用层测试和社交模块全量测试。**

Run: `cd server-v2; mvn -B -ntp -pl feige-social -am test`
Expected: `BUILD SUCCESS`；报告 0 failures、0 errors、0 skipped。

- [ ] **Step 6: 更新观测实现与目录。** 在 `MicrometerV2Metrics` 注册 `feige_v2_reaction_display_adjustment_total{target_type,outcome}` 与 `feige_v2_comment_pin_total{source,action,outcome}`；`outcome` 限定 `success/conflict/failure`。不得将账号、帖子、评论 ID、学校 ID 或自由文本理由作为 label。将系列登记进 `docs/architecture-v2/OBSERVABILITY.md` 并更新指标门禁夹具。

- [ ] **Step 7: 运行观测门禁并提交 Task 2 文件。**

Run: `node scripts/v2/check-metric-emission.mjs`、`node scripts/v2/check-metrics-contract.mjs`
Expected: 新增指标有调用点、实现、契约和目录登记，两个门禁均通过。提交信息：`feat(social): enforce engagement adjustment and comment pin rules`。

## Task 3：接通真实/展示计数与评论置顶读模型

**Files:**

- Modify: `server-v2/feige-content/src/main/java/com/feige/v2/content/port/ContentStatsQuery.java`
- Create: `server-v2/feige-content/src/main/java/com/feige/v2/content/port/ContentEngagementStatsQuery.java`
- Modify: `server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentOutletService.java`
- Modify: `server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentListItem.java`
- Modify: `server-v2/feige-content/src/test/java/com/feige/v2/content/ContentDetailStatsTest.java`
- Modify: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/content/JooqContentStatsQuery.java`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/content/JooqContentEngagementStatsQuery.java`
- Modify: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/content/JooqContentStatsQueryTest.java`
- Create: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/content/JooqContentEngagementStatsQueryTest.java`
- Create: `server-v2/feige-social/src/main/java/com/feige/v2/social/port/CommentReactionStatsQueryPort.java`
- Create: `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/social/JooqCommentReactionStatsQuery.java`
- Create: `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/social/JooqCommentReactionStatsQueryTest.java`
- Modify: `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2ContentConfiguration.java`
- Modify: `server-v2/feige-social/src/main/java/com/feige/v2/social/application/CommentApplicationService.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/content/V2ContentController.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminModerationController.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/social/V2CommentController.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/social/V2ReactionController.java`
- Modify: `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2SocialConfiguration.java`
- Modify: `server-v2/feige-web/src/test/java/com/feige/v2/web/rest/content/V2ContentControllerTest.java`、`V2AdminModerationControllerTest.java`、`V2CommentControllerTest.java`、`V2ReactionControllerTest.java`

**Interfaces:**

- `ContentStatsQuery.statsOf(tenantId, contentId)` 与 `ContentStatsQuery.Stats` 显式保留租户作用域；Stats 保留 `reactionCount` 作为修正后的展示数，新增 `actualReactionCount`，保持旧测试构造器的兼容重载，旧夹具默认 actual=display。
- `ContentEngagementStatsQuery` 定义 `Map<PublicId, EngagementStats> byContentIds(long tenantId, Collection<PublicId> contentIds)`，只按当前可见页 ID 查询公开表态真实数和展示修正；不读 `content_fact`，不为每帖查一次，也不用于热度排序。
- `EngagementStats` 与 `CommentReactionStats` 的三格都为 `long`：`actualReactionCount` 是真实公开表态数，`adjustment` 是有符号运营值，`reactionCount` 是截零后的显示值。`ContentListItem` 增加可选列表互动投影，并保留原记录便捷构造器兼容旧调用方。
- `V2ContentController.StatsView` 把非本次统计的列表格定义为可空 `Long` 并省略；详情仍填充所有既有格和 actual/reaction 两数，避免为信息流读取浏览和评论事实表。
- `ContentOutletService.toItems` 在访问策略与拉黑过滤后收集当前页 ID，一次批量查询并回填 `ContentListItem`；feed/hot/topic/board/following 等列表沿用这一页聚合。列表 `ContentView.stats` 只输出 reactionCount/actualReactionCount，其余未查计数格缺席。
- `CommentReactionStatsQueryPort` 定义 `Map<PublicId, CommentReactionStats> byCommentIds(long tenantId, Collection<PublicId> commentIds)`；结果含 `actualReactionCount`、`adjustment`、`reactionCount`。Jooq 实现使用一次分组查询，不能为每条评论发一条 SQL。
- `CommentApplicationService` 通过装配 setter 注入 `CommentReactionStatsQueryPort`；`thread` 一次查询顶层项与已加载回复预览 ID，`replies/context` 一次查询本页 ID，创建回执按单条 ID 查询。展示性统计查询故障时记录日志并省略计数，不影响正文读取。
- `pinnedComment` 回执为完整 `Comment` DTO 和 `pinSource: AUTHOR|ADMIN`；没有有效置顶时二者缺席。若置顶目标为回复，客户端用其 `rootCommentId` 走现有 context 接口定位原楼层。
- 社交 `Comment` wire DTO 返回 `actualReactionCount` 与 `reactionCount`。评论列表响应仅在帖子顶层评论列表返回可选 `pinnedComment` 和 `pinSource`；普通 `items`、`nextCursor`、`hasMore` 的排序及游标不变。
- `AdminCommentRow` 增加可选 `actualReactionCount`、`adjustment`、`reactionCount`、`authorPinned`、`adminPinned`；管理端按帖子查询评论时一次批量回填。按作者时间线模式仅保留检索/隐藏，不显示互动调整与 pin 操作。
- `Reaction` 写回执保留原 `totalCounter`（单档位计数），新增 `actualReactionCount` 与修正后 `reactionCount`，避免现有页面把单档位 tally 当成总表态数。

```java
public record EngagementStats(long actualReactionCount, long adjustment, long reactionCount) { }
public record CommentReactionStats(long actualReactionCount, long adjustment, long reactionCount) { }

public record AdminReactionAdjustmentRequest(long adjustment, long expectedRevision,
        @NotBlank @Size(min = 2, max = 500) String reason) { }
public record AdminReactionAdjustmentView(String targetId, long actualReactionCount,
        long adjustment, long reactionCount, long revision, String auditLogId) { }

public record PinnedCommentView(CommentView comment, String pinSource) { }
```

- [ ] **Step 1: 扩展测试，使现状失败。** 更新 `JooqContentStatsQueryTest` 断言 SQL 同时读取实际数和修正值；新增 `JooqContentEngagementStatsQueryTest` 验证单条 tenant+ID-IN 分组查询；新增评论统计测试验证 `target_type='COMMENT'`、公开 reaction kinds、`revoked_at is null`、tenant 谓词和按 comment ID 分组。内容列表用例断言每页只调用一次批量查询且不读 `content_fact`；`V2AdminModerationControllerTest` 断言帖子评论行的一页回复只批量装配一次 count 和 pin 状态。

- [ ] **Step 2: 运行定向测试确认失败。**

Run: `cd server-v2; mvn -B -ntp -pl feige-infrastructure -am -Dtest=JooqContentStatsQueryTest,JooqContentEngagementStatsQueryTest,JooqCommentReactionStatsQueryTest -Dsurefire.failIfNoSpecifiedTests=false test`
Expected: FAIL，缺少新字段/查询适配器。

- [ ] **Step 3: 实现真实与展示数读取。** 内容详情查询把真实计数与 adjustment 一次取回；帖子列表与评论读模型针对当前页所有 ID 各批量查询一次。修正未配置时默认为 0。用 `Math.addExact` 防止 long 溢出，展示值使用 `max(0, actual + adjustment)`。列表热度 SQL仍只使用真实 reaction 事实。

- [ ] **Step 4: 修改 Controller DTO 映射。** 评论线程、回复、上下文和评论创建回执不得省略已声明的 `reactionCount`；`CommentApplicationService` 对响应中的评论与楼中楼预览回复先收集 ID 再批量补数。其 `adminThread` 一次批量回填 count/修正/pin 状态，`V2AdminModerationController` 将其映射进 `AdminCommentRow`。顶层线程响应读取有效置顶评论并映射为 `pinnedComment`；匿名正文/作者沿用原有可见性与 persona 投影。

- [ ] **Step 5: 修正表态写回执。** 在 `V2ReactionController` 映射真实总数和展示总数，同时保留 `totalCounter` 原有单档位语义。用户点赞创建/取消的通知和积分流程完全不变。

- [ ] **Step 6: 运行相关测试。**

Run: `cd server-v2; mvn -B -ntp -pl feige-content,feige-social,feige-infrastructure,feige-web -am test`
Expected: `BUILD SUCCESS`；相关 Surefire 报告 0 failures、0 errors、0 skipped。

- [ ] **Step 7: 提交 Task 3 文件。** 提交信息：`feat(api): expose actual and adjusted forum reaction counts`。

## Task 4：发布管理端调整与置顶 API

**Files:**

- Modify: `packages/api-contract/openapi.yaml`
- Modify: `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminAuditService.java`
- Create: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminCommentEngagementController.java`
- Create: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/social/V2CommentPinController.java`
- Modify: `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/social/V2CommentController.java`
- Create: `server-v2/feige-web/src/test/java/com/feige/v2/web/rest/admin/V2AdminCommentEngagementControllerTest.java`
- Create: `server-v2/feige-web/src/test/java/com/feige/v2/web/rest/social/V2CommentPinControllerTest.java`
- Modify: `server-v2/feige-platform/src/test/java/com/feige/v2/platform/operation/AdminTenantScopeTest.java`
- Modify: `server-v2/feige-web/src/test/java/com/feige/v2/web/security/AdminPermissionEnforcementTest.java`

**Interfaces:**

- `GET/PUT /api/v2/admin/contents/{contentId}/reaction-adjustment` 与 `GET/PUT /api/v2/admin/comments/{commentId}/reaction-adjustment` 读写单个目标快照。
- `PUT` 请求字段为 `adjustment: int64`、`expectedRevision: int64`、`reason: string(2..500)`，并要求 `Idempotency-Key`。GET 返回 `targetId`、`actualReactionCount`、`adjustment`、`reactionCount`、`revision`；PUT 回执再带 `auditLogId`。
- 管理评论置顶与取消置顶：`POST /api/v2/admin/comments/{commentId}/pin` 和 `/unpin`，body 为必填 `reason`。
- 帖子作者自助置顶/取消：`POST /api/v2/contents/{contentId}/comments/{commentId}/pin` 和 `/unpin`；必须带 `Idempotency-Key`，请求不得带 tenant ID。
- `AdminAuditService.SensitiveAction` 新增 `REACTION_DISPLAY_ADJUST`、`COMMENT_PIN`、`COMMENT_UNPIN`；操作状态与 operation_audit 通过 `UnitOfWork.inTransaction` 同一事务提交。

- [ ] **Step 1: 先更新 OpenAPI 并添加契约断言。** `ContentStats`、`Comment`、`CommentListResponse`、`Reaction`、`AdminCommentRow` 与 `AdminContentCommentsResponse` 加入真实/展示数、修正值、作者/管理员置顶状态字段；登记上述 8 个新操作、角色、请求/响应 schema、`400/401/403/404/409` 错误。管理端操作标明权限键与幂等头；评论作者时间线行不伪造缺失统计字段。

- [ ] **Step 2: 更新生成类型并运行契约测试。**

Run: `pnpm api:generate`、`pnpm test:contract`、`node scripts/v2/check-contract-sync.mjs`
Expected: 生成完成；契约测试通过；所有 API operation 都有 V2 Controller 消费方。

- [ ] **Step 3: 给管理路由先写失败测试。** 覆盖无 `forum.contents` 权限 403（现有 `/admin/contents**` 与 `/admin/comments/**` 规则必须生效）、跨校目标不可区分地拒绝、理由短于 2 字符 400、旧 revision 409、审计写失败时 adjustment/pin 状态回滚、同键重放不重复写审计。

- [ ] **Step 4: 实现 `V2AdminCommentEngagementController`。** 用 `V2AdminRequests.administrator` 与可信 `ActiveTenant` 构造上下文；输入 DTO 不接 tenant ID；更新和 `AdminAuditService.record` 位于 `UnitOfWork.inTransaction`；审计摘要记录旧值/新值/目标/理由，不记录评论正文。

- [ ] **Step 5: 实现作者置顶控制器和上下文。** 从 `V2Requests.tenant`、服务端身份快照与 `Idempotency-Key` 生成 `SocialCommandContext`，委托 `CommentPinApplicationService`；路径 contentId 与评论所属 contentId 不一致时拒绝。

- [ ] **Step 6: 运行 Web 权限与契约测试。**

Run: `cd server-v2; mvn -B -ntp -pl feige-web -am -Dtest=V2AdminCommentEngagementControllerTest,V2CommentPinControllerTest,V2CommentControllerTest,V2ReactionControllerTest -Dsurefire.failIfNoSpecifiedTests=false test`
Run: `node scripts/v2/check-contract-sync.mjs`
Expected: 权限/状态/审计测试通过，契约差异 0。

- [ ] **Step 7: 提交 Task 4 文件。** 提交信息：`feat(admin): add audited forum count and comment pin actions`。

## Task 5：在 PC 现有治理页加入控制

**Files:**

- Modify: `apps/admin/src/v2/api/admin.ts`
- Modify: `apps/admin/src/v2/views/comments/index.vue`
- Create: `apps/admin/src/v2/views/comments/index.spec.ts`
- Modify: `apps/admin/src/v2/views/content-review/index.vue`
- Modify: `apps/admin/src/v2/views/content-review/index.spec.ts`
- Modify: `apps/admin/src/v2/views/audit-logs/index.vue`
- Modify: `apps/admin/src/v2/views/audit-logs/index.spec.ts`
- Modify: `packages/i18n/src/locales/zh-CN.json`、`zh-TW.json`、`en-US.json`、`ja-JP.json`

**Interfaces:**

- `admin.ts` 增加 `getAdminReactionAdjustment(targetType, targetId)`、`setAdminReactionAdjustment(targetType, targetId, request)`、`adminPinComment(commentId, reason)`、`adminUnpinComment(commentId, reason)`；所有写 API 默认生成幂等键并关闭自动重试。
- 审计日志页为 `REACTION_DISPLAY_ADJUST`、`COMMENT_PIN`、`COMMENT_UNPIN` 增加可读筛选标签，测试这些 action code 能筛到目标记录并呈现 before/after 摘要和操作理由。
- 帖子审核页沿用现有「更多操作」承载“调整展示数”；评论页沿用每行紧凑的“更多操作”入口承载“调整展示数/管理置顶/取消管理置顶”。不增加新路由和常驻大面板。
- 评论页只有按帖子检索时提供数字修正与置顶入口，因为该响应含批量 count/pin 状态；按作者时间线检索保留查看与隐藏，不对没有完整治理快照的行显示写操作。`AdminCommentRow` 真实数、展示数同屏，只有 VISIBLE 行可写；`adminPinned` 决定显示管理员“置顶/取消置顶”，不会清理作者 pin 槽。
- 调整弹窗明确显示“真实表态数、当前修正、调整后展示数”，理由必填；加载/保存失败保留输入，不提前更新已确认数字。

- [ ] **Step 1: 建立评论治理页组件测试。** Mock API 并断言：搜索帖子后每条可见评论提供管理菜单；点“调整展示数”先加载真实/修正/展示快照；无理由或保存中不能提交；保存成功更新页面状态；失败保留编辑值并显示可读错误；DELETED/HIDDEN 评论没有置顶操作。

- [ ] **Step 2: 建立帖子审核页与审计日志组件测试。** 断言现有置顶菜单保持不变，新增的调整入口提交当前 content ID、signed adjustment、revision 和理由；不扩大固定操作栏宽度。审计日志测试验证 3 个新增 action code 的筛选文案与回执字段可读。

- [ ] **Step 3: 运行新增组件测试确认失败。**

Run: `pnpm -C apps/admin exec vitest run src/v2/views/comments/index.spec.ts src/v2/views/content-review/index.spec.ts`
Expected: FAIL，缺少管理 API 与入口。

- [ ] **Step 4: 实现 API wrapper 与两处精简操作入口。** 把共用快照/校验/错误处理放在 `apps/admin/src/v2/api/admin.ts`，不要在两个 Vue 页面复制 URL、幂等键或 DTO 组装逻辑。

- [ ] **Step 5: 增加四语键并验证。** 只添加 `admin.v2.comments.*` 与 `admin.v2.contentReview.*` 所需文案；不在模板写中文字面量。

Run: `pnpm -C apps/admin exec vitest run src/v2/views/comments/index.spec.ts src/v2/views/content-review/index.spec.ts`
Run: `node scripts/v2/check-i18n-keys.mjs`、`pnpm -C apps/admin type-check`
Expected: 新增用例通过，四语缺失键 0，管理端类型检查通过。

- [ ] **Step 6: 提交 Task 5 文件。** 提交信息：`feat(admin-ui): manage forum reaction counts and pinned comments`。

## Task 6：在小程序详情页呈现置顶并提供作者操作

**Files:**

- Modify: `apps/mini-program/src/v2/pages/content-detail/index.vue`
- Modify: `apps/mini-program/src/v2/pages/content-detail/index.spec.ts`
- Modify: `apps/mini-program/src/v2/pages/feed/index.vue`
- Modify: `packages/i18n/src/locales/zh-CN.json`、`zh-TW.json`、`en-US.json`、`ja-JP.json`

**Interfaces:**

- 顶层评论响应的 `pinnedComment` 显示在评论区第一条内容位，标一个轻量“置顶”标记；正文和回复链接仍跳回原 comment/context，不改变普通分页排序。
- 长按菜单仅当 `content.ownedByViewer === true && target.ownedByViewer === true` 时显示作者“置顶/取消置顶”；隐藏/删除评论不显示该操作。是否已有管理员置顶以服务端回执为准，作者不能覆盖管理员槽。
- feed/detail 互动乐观更新同时维护 `reactionCount`（实际展示数）和 `actualReactionCount`；成功回执使用服务端返回值，失败回滚两者到同一快照。表态者面板的数字使用 actual，卡片使用 display。

- [ ] **Step 1: 写小程序页面失败测试。** 覆盖置顶评论位于评论区上方但普通列表游标不变、点击置顶回复定位到原上下文、仅帖子作者自己的可见评论出现 pin 菜单、非帖主/非评论作者/隐藏评论没有菜单、作者不能覆盖管理员置顶、点击成功回读服务器回执。

- [ ] **Step 2: 写计数一致性回归测试。** 给 `reactionCount=14`、`actualReactionCount=5` 的帖子点赞后，乐观态变成 15/6；接口回执 16/7 后页面落到 16/7；接口失败则回滚成 14/5。取消操作反向覆盖。

- [ ] **Step 3: 运行页面用例确认失败。**

Run: `pnpm -C apps/mini-program exec vitest run src/v2/pages/content-detail/index.spec.ts src/v2/pages/feed/index.spec.ts`
Expected: FAIL，当前没有置顶评论响应处理与本人置顶操作。

- [ ] **Step 4: 实现轻量置顶卡片和作者菜单。** 复用现有 `FeigeActionSheet`、评论 context 路由与 anchor 定位；不增加首页横幅或全新弹窗流程。

- [ ] **Step 5: 统一互动写回执的乐观更新。** `totalCounter` 继续表示档位计数，不再用它覆盖聚合展示数；采用响应新增的 `reactionCount` / `actualReactionCount`。

- [ ] **Step 6: 加入四语用户文案并运行页面测试。**

Run: `pnpm -C apps/mini-program exec vitest run src/v2/pages/content-detail/index.spec.ts src/v2/pages/feed/index.spec.ts`
Run: `node scripts/v2/check-i18n-keys.mjs`、`pnpm -C apps/mini-program type-check`
Expected: 页面测试通过；四语缺失键 0；小程序类型检查通过。

- [ ] **Step 7: 提交 Task 6 文件。** 提交信息：`feat(mini): show pinned comments and adjusted engagement counts`。

## Task 7：手册、全量门禁与端到端验收

**Files:**

- Modify: `docs/用户使用手册.md`
- Modify: `docs/管理员使用手册.md`
- Modify: `docs/superpowers/plans/2026-11-30-forum-reaction-adjustment-comment-pinning.md`，逐项勾选已验证工序并登记测试证据
- Modify: `docs/README.md`，记录本计划入口及文档变更

- [ ] **Step 1: 更新用户手册。** 说明帖子作者如何置顶/取消自己发在该帖下的评论、置顶评论如何回到原楼层；不描述内部修正值和管理审计字段。

- [ ] **Step 2: 更新管理员手册。** 记录帖子和评论的调整入口、真实数/修正值/展示数释义、理由必填、跨校/越权失败、评论作者置顶和管理员优先回退规则、审计日志检索方法。

- [ ] **Step 3: 运行全量前端与契约门禁。**

Run: `pnpm api:generate`、`pnpm type-check`、`pnpm test`、`pnpm test:contract`、`node scripts/v2/check-contract-sync.mjs`、`node scripts/v2/check-i18n-keys.mjs`、`node scripts/v2/check-metric-emission.mjs`、`node scripts/v2/check-metrics-contract.mjs`、`node scripts/v2/check-v2-migrations.mjs`、`node scripts/v2/check-schema-catalog.mjs`、`node scripts/v2/check-baseline-table.mjs`、`node scripts/v2/check-docs-index.mjs`、`node scripts/v2/assert-v2-only.mjs`
Expected: 命令退出码全部为 0；所有 API operation 已登记，V/U 配对、表分类和 i18n 键无缺口。

- [ ] **Step 4: 运行后端全量测试。**

Run: `cd server-v2; mvn -B -ntp clean test`
Expected: `BUILD SUCCESS`，Surefire 0 failures、0 errors、0 skipped。

- [ ] **Step 5: 运行 Docker-backed 集成与迁移恢复验证。**

Run: `cd server-v2; mvn -B -ntp -Pintegration test`
Expected: Docker 可用时迁移安装和回滚配对测试通过；无 Docker 时明确登记为未验证，不标成通过。

- [ ] **Step 6: 做两校学生/管理员端到端验收。** 校 A 帖子真实公开表态 3、管理员修正 +5 后展示 8；真实表态者名单仍为 3，新增一次真实 LIKE 后展示 9、实际 4，且只产生原有的一份通知/积分事实；修正操作本身不创建反应、通知或积分。重新回源/过掉现有 5 秒前端列表缓存后，信息流和详情显示同值。管理员置顶评论后它在 A 校线程首位，B 校同 ID 不可读；管理员取消后作者置顶评论恢复。非帖主不能 pin，管理员跨校操作被拒绝且无审计副作用。

- [ ] **Step 7: 更新本计划验证状态并提交 Task 7 文件。** 提交信息：`docs(forum): record engagement controls verification`。

## 当前执行与验证记录（2026-12-03）

- **已实现：** V219/U219 存储与社交服务、真实/展示数读写、管理与作者 API、OpenAPI/生成类型、PC 控制、评论区置顶与计数回执、四语文案、指标、用户及管理员手册均已落地。
- **已验证：** `pnpm api:generate`、`pnpm test`（Turbo 7/7 包通过）、`pnpm type-check`（Turbo 9/9 任务通过，含管理端生产构建与小程序构建）；管理端互动相关定向测试 224 项、小程序详情/信息流测试 240 项；契约同步/i18n/指标发射与指标契约/迁移/Schema Catalog/基线表/文档索引/设置消费/时限/V2-only 门禁均通过。后端 `mvn -B -ntp clean test` 的 12 个 reactor 模块全部 SUCCESS，Bootstrap 315 项测试 0 failures、0 errors、0 skipped；另有社交领域与服务 11 项、jOOQ 仓储 8 项、论坛 Web 定向测试 138 项、Micrometer exposition 4 项通过。
- **Docker 集成证据：** 本机 Docker Server 29.8.0 可用；当前主工作区 `mvn -B -ntp -Pintegration test` 已完成 141 suites / 688 tests，0 failures、0 errors、0 skipped，Maven `BUILD SUCCESS`，JaCoCo coverage-check 通过。此前并行构建造成的 classpath 事故和初次失败仅保留在总验收报告中作为历史复核背景，不再作为当前失败判据。
- **额外收尾修复：** 清理过期二手档案端口装配与指标测试替身；Web 管理互动命令的幂等回执/事务逻辑迁到 application adapter executor，控制器恢复为请求适配层；统一 U218/U219/U221 的 rollback `DROP TABLE IF EXISTS` 书写；补齐四语订单沟通范围文案、繁体字形、置顶回执文案和路由白名单；修正图片搜索 E2E 的商品状态/匿名夹具；清理共享工作树中 `git diff --check` 报告的空白错误。
- **仍未实测：** 两校真实用户流程、目标 staging/生产部署、真实通知/支付回调与外部对象存储服务。Docker 集成成功只证明本地容器验证，不代表 staging/生产可用。
- **交付状态：** 本轮没有提交 Git commit，也没有部署；共享工作树的其他改动保持原样。实现、契约、迁移、前后端消费、失败态、指标和本地验证均已完成；原计划中的 RED 阶段输出和独立 commit 未在共享工作树中留存，因此不虚构为已执行。两校真实账号、staging/production、真实 provider、对象存储和恢复演练仍未验证。

## 执行签收矩阵（2026-12-03）

| 任务 | 本地交付 | 本地验证 | 外部边界 |
|---|---|---|---|
| Task 1–2：存储、CAS、领域服务、生命周期与指标 | 已完成 | 社交领域/服务、jOOQ、迁移、Schema Catalog、指标门禁通过 | 生产数据库迁移与恢复未验证 |
| Task 3–4：真实/展示数、评论置顶、OpenAPI、管理/作者 API | 已完成 | 契约同步、论坛 Web 定向测试、双租户/权限/幂等断言通过 | 真实学校账号端到端未验证 |
| Task 5：PC 治理入口、审计展示、四语 | 已完成 | 管理端组件测试、全量前端测试、i18n 门禁、生产构建通过 | 真实浏览器/目标发布环境未验证 |
| Task 6：小程序置顶评论与计数回执 | 已完成 | 详情/信息流定向测试、全量 type-check、mini 构建与包体门禁通过 | 真机/微信平台上传与性能未验证；主包告警待实测 |
| Task 7：手册、门禁、集成验收 | 本地范围已完成 | 本地门禁与 141/688 Integration Test 全通过，证据 manifest 13/13 匹配 | staging/production、真实支付/通知/对象存储、HA/恢复未验证 |

## 计划自检

- **规格覆盖：** 表态展示数、真实数分离、帖子/评论 PC 修正、审计与并发、管理员评论 pin、帖主本人评论 pin、单帖有效显示、管理员覆盖/恢复、匿名保护、分页与回复定位、四语、双校隔离、失败态、迁移和门禁均有任务承接。
- **接口一致性：** 全计划以 `reactionCount` 表示展示数、`actualReactionCount` 表示真实数、`adjustment` 表示持久的有符号修正；`totalCounter` 始终保留原单档位语义。
- **范围边界：** 复用既有帖子置顶；不引入热帖新板块，不改真实点赞事实，不让修正影响热榜，不创建 V1 路由或数据双写。
- **无占位项：** 当前实际迁移版本为 V219/U219；路径、路由、服务接口、测试入口和门禁命令均已给出。
