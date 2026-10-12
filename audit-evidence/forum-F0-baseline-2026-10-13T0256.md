# F0 基线与契约冻结 — 证据文档

> 配套执行文档：[`docs/论坛工程执行文档-2026-10-13.md`](../../docs/论坛工程执行文档-2026-10-13.md)
> 基线日期：2026-10-13T02:56（GMT+8）
> 交付边界：V2-only；后端仅 `server-v2`，客户端仅 `src/v2/`，业务 API 仅 `/api/v2/**`
> 本文件为 F0 全部产出（接口快照 + 写操作清单 + 契约/实现差异 + 测试基线 + 未验证项 + DoD 核对）。

---

## 0. 本轮范围与边界声明

- 本轮只做 **F0 基线与契约冻结**，不实现 F1–F6 业务改动。
- 工作树存在并行会话（分支 `codex/lowcode-platform-foundation`）在修改 `packages/api-contract/tests/contract.spec.ts`、`apps/mini-program/src/v2/pages/feed|content-detail|publish/*`、`content.ts` 等文件。
- 依据项目纪律「只改干净文件 / 不覆盖无关改动」，**F0 不编辑任何已被并行会话占用的文件**；对其中发现的红测只做记录与归因，不擅自修复。
- 所有「计数/规模」结论均来自本轮实跑（见 §5），非引用旧报告。

---

## 1. 门禁实跑结果（F0 DoD 第 2 条：生成类型与 OpenAPI 一致）

| 门禁 | 命令 | 结果 | 说明 |
|---|---|---|---|
| 契约同步 | `node scripts/v2/check-contract-sync.mjs` | **EXIT 0** | 契约 265 操作 / 214 路径；A 侧无断链、未登记差异 0；B 后端 254/254 已实现；E 响应字段漂移 0/0。A 段有 11 条登记未调用（多为回调/健康检查/低代码数据源，属已知排期，非缺陷） |
| V2-only | `node scripts/v2/assert-v2-only.mjs` | **EXIT 0** | 扫描 1972 文件，命中 0，豁免 23 |

> 结论：生成类型与 OpenAPI **当前一致**；门禁层面没有把历史「已建议」误写成「已实现」。

---

## 2. 当前接口快照（feed / 详情 / 发布 / 评论 / 话题 / 通知 / 收藏 / 表态 / 举报 / 管理端）

契约来源：`packages/api-contract/openapi.yaml`（11487 行）。下列为论坛域全部已落地端点（operationId → 路径 → 方法）。

### 2.1 信息流与内容
| operationId | 路径 | 方法 | 角色 | 备注 |
|---|---|---|---|---|
| listFeed | `/api/v2/feed` | GET | — | 关注/推荐流；`tab=RECOMMEND|FOLLOWING|SCHOOL`（默认 RECOMMEND） |
| listContents | `/api/v2/contents` | GET | — | 内容列表（统一过 ContentAccessPolicy）；`boardId/authorId/kind` 过滤 |
| getContent | `/api/v2/contents/{id}` | GET | — | 详情；拒绝读返回 403（不泄露正文） |
| createContent | `/api/v2/contents` | POST | STUDENT | 发布；强制 `Idempotency-Key` |
| updateContent | `/api/v2/contents/{id}` | PATCH | STUDENT | 局部改；`expectedVersion` 乐观锁 |
| deleteContent | `/api/v2/contents/{id}` | DELETE | STUDENT,MODERATOR | 软删 |
| repostContent | `/api/v2/contents/{id}/repost` | POST | STUDENT | 转发 |
| listContentThread | `/api/v2/contents/{id}/thread` | GET | — | 串文追加帖（同作者已发布 POST） |
| votePoll | `/api/v2/contents/{id}/poll/vote` | POST | STUDENT | 投票/改票（一人一票） |
| reportContent | `/api/v2/contents/{id}/reports` | POST | — | 举报内容 |

### 2.2 评论与楼中楼
| operationId | 路径 | 方法 | 角色 | 备注 |
|---|---|---|---|---|
| listComments | `/api/v2/contents/{id}/comments` | GET | — | 一级评论；`sort=HOTTEST|NEWEST`（默认 NEWEST） |
| createComment | `/api/v2/contents/{id}/comments` | POST | STUDENT | 发评论；强制 `Idempotency-Key` |
| deleteComment | `/api/v2/comments/{id}` | DELETE | STUDENT | 作者软删自己评论 |
| reportComment | `/api/v2/comments/{id}/reports` | POST | STUDENT | 举报评论 |
| listCommentReplies | `/api/v2/comments/{id}/replies` | GET | — | 楼中楼（父须顶层评论） |
| createCommentReply | `/api/v2/comments/{id}/replies` | POST | STUDENT | 子评论 |

### 2.3 表态 / 关注 / 收藏 / 拉黑限制 / 通知 / 话题 / 搜索
| operationId | 路径 | 方法 | 角色 | 备注 |
|---|---|---|---|---|
| createReaction | `/api/v2/reactions` | POST | STUDENT | 表态；事实表 + 幂等键 |
| deleteReaction | `/api/v2/reactions/{id}` | DELETE | STUDENT | 撤回 |
| listReactionActors | `/api/v2/reactions/{targetType}/{targetId}/actors` | GET | STUDENT,MODERATOR,ADMIN | 互动明细（仅作者可读） |
| listFollows / setFollow | `/api/v2/follows` | GET / POST | STUDENT | 关注/取关 |
| listFavoriteFolders / createFavoriteFolder | `/api/v2/favorites/folders` | GET / POST | STUDENT | 收藏夹 |
| updateFavoriteFolder / deleteFavoriteFolder | `/api/v2/favorites/folders/{id}` | PATCH / DELETE | STUDENT | 改名/可见性/删夹 |
| listFavoriteItems / addFavoriteItem | `/api/v2/favorites/folders/{id}/items` | GET / POST | STUDENT | 收藏条目（移动语义、跨夹唯一） |
| blockUser / restrictUser | `/api/v2/users/blocks`、`/users/restricts` | POST | STUDENT | 拉黑/限制 |
| reportUser | `/api/v2/users/{id}/reports` | POST | — | 举报用户 |
| listNotifications / readNotification / readAllNotifications | `/api/v2/notifications`、`/notifications/{id}/read`、`/notifications/read-all` | GET/POST | STUDENT | 通知 + 已读 |
| listTopics / listTopicContents | `/api/v2/topics`、`/topics/{id}/contents` | GET | — | 话题广场 / 话题内容流 |
| adminCreateTopic / adminListTopics | `/api/v2/admin/topics` | POST/GET | SCHOOL_ADMIN,PLATFORM_ADMIN | 话题创建（幂等：同名 ACTIVE 重放） |
| searchContents | `/api/v2/search/contents` | GET | — | 内容搜索（维度：关键词/时间/学校/话题/作者） |

> **话题闭环缺口**：契约与代码中**不存在**话题关注（follow）、停用（disable）、合并（merge）的写操作（`TopicQueryPort` 仅有 `listActive/findActiveByName/createIfActiveAbsent/findActive/topicFeed`，已确认无 follow/disable/merge）。F4 需要新增。

---

## 3. 写操作清单（F0 DoD：幂等键 / 权限 / 状态前置 / 错误码 / 可重试 / 事件 / 指标）

> 代号：✅ = 走 `idempotency_record` 专用表；⚠️ = 强制 `Idempotency-Key` 头但应用服务**未消费**（靠领域事实唯一键去重）；❌ = 无幂等/无去重。
> 身份/租户：全部来自服务端签发 `ActiveTenant`（`V2Requests.tenant`）+ 学生认证快照，**不信任请求体/查询参数中的租户 ID**。
> 事件：经事务型 Outbox（`outbox_event`，与业务同事务；`OutboxDispatcher` 带 workerId 租约 500ms 轮询投递，消费侧 Inbox 吸收重复）。

### 3.1 内容域（V2ContentController + ContentApplicationService）
| 写操作 | 路径 | 幂等 | 状态前置 | 关键错误码 | 可重试 | 事件 | 指标 |
|---|---|---|---|---|---|---|---|
| 发布 | POST /contents | ✅ action=content.publish | 类型非 adminOnly；VERIFIED_ONLY 须认证；话题须 ACTIVE；串根须己方已发布 | VALIDATION_FAILED/ACCESS_DENIED/CONFLICT/TENANT_MISMATCH/CAPABILITY_NOT_CONFIGURED | 超时重放同结果 | CONTENT_STATE_CHANGED、CONTENT_PUBLISHED（首转公开）、SEARCH_INDEX_UPSERT | **无（noop）** |
| 投票 | POST /contents/{id}/poll/vote | ⚠️ 唯一键去重 | 须 POLL 且 PUBLISHED；选项须属该帖 | VALIDATION_FAILED/CAPABILITY_NOT_CONFIGURED | 是 | **无** | 无 |
| 编辑 | PATCH /contents/{id} | ✅ action=content.edit:{id} | `expectedVersion` CAS 不符 → OPTIMISTIC_LOCK_CONFLICT；话题须 ACTIVE | OPTIMISTIC_LOCK_CONFLICT/ACCESS_DENIED | 是 | CONTENT_STATE_CHANGED、SEARCH_INDEX_UPSERT/DELETE | 无 |
| 删除 | DELETE /contents/{id} | ✅ action=content.delete:{id} | 软删；释放媒体配额 | ACCESS_DENIED/CONFLICT | 是 | CONTENT_STATE_CHANGED、SEARCH_INDEX_DELETE | 无 |
| 转发 | POST /contents/{id}/repost | ✅ action=content.repost | 源内容须本租户且 canInteract(REPOST) | TENANT_MISMATCH/ACCESS_DENIED/CONFLICT | 是 | CONTENT_STATE_CHANGED、索引同步 | 无 |

### 3.2 评论域（V2CommentController + CommentApplicationService）
| 写操作 | 路径 | 幂等 | 状态前置 | 关键错误码 | 可重试 | 事件 | 指标 |
|---|---|---|---|---|---|---|---|
| 发评论 | POST /contents/{id}/comments | ✅ action=comment.post:{cid} | 内容存在可读、未删、作者活跃、decideInteract(COMMENT) 通过 | RESOURCE_NOT_FOUND/TENANT_MISMATCH/ACCESS_DENIED/CONTENT_DELETED/CONFLICT | 是 | NOTIFICATION_ISSUED（被评作者） | 无 |
| 楼中楼 | POST /comments/{id}/replies | ✅ action=comment.reply:...:{parent} | 父须属该内容且 VISIBLE | 同上 + CONFLICT | 是 | NOTIFICATION_ISSUED（被回复者） | 无 |
| 删评论 | DELETE /comments/{id} | ⚠️ `status==DELETED` 短路（无 idempotency_record） | 作者或审核/版主（同校） | ACCESS_DENIED | 天然幂等 | **无** | 无 |

### 3.3 表态 / 关注 / 收藏 / 拉黑限制 / 举报
| 写操作 | 路径 | 幂等 | 状态前置 | 关键错误码 | 事件 | 指标 |
|---|---|---|---|---|---|---|
| 表态 | POST /reactions | ⚠️ 事实行 scope+唯一键（react:{kind}:{tid}） | 目标须存在、可读（LISTING 须同租户+在售） | RESOURCE_NOT_FOUND/ACCESS_DENIED/CONTENT_VISIBILITY_DENIED/CONFLICT | NOTIFICATION_ISSUED（部分） | 无 |
| 撤回表态 | DELETE /reactions/{id} | ⚠️ 已无生效事实返回 204 | 须是自己的生效事实 | RESOURCE_NOT_FOUND | **无** | 无 |
| 关注/取关 | POST /follows | ⚠️ 领域唯一键（replay=true 不重复通知）；client key 未用 | 不能关注自己、隐私校验 | VALIDATION_FAILED/ACCESS_DENIED | NOTIFICATION_ISSUED（仅新关注） | 无 |
| 建收藏夹 | POST /favorites/folders | ❌ **完全无幂等/去重**（直接 insert） | 配额 maxFoldersPerUser | QUOTA_EXCEEDED | **无** | 无 |
| 改/删收藏夹 | PATCH/DELETE /favorites/folders/{id} | ❌ 无（仅 requireOwner） | — | — | 无 | 无 |
| 收藏条目 | POST /favorites/folders/{id}/items | ✅ 经反应事实 scope+唯一键（跨夹迁移唯一） | 夹所有者 + 目标可读 | RESOURCE_NOT_FOUND/ACCESS_DENIED/CAPABILITY_NOT_CONFIGURED/CONFLICT | **无** | 无 |
| 拉黑/解黑 | POST /users/blocks | ⚠️ 方向唯一键；client key 未用 | 不能拉黑自己、目标真实 | VALIDATION_FAILED/RESOURCE_NOT_FOUND | **无** | 无 |
| 限制/解限 | POST /users/restricts | ⚠️ 方向唯一键；client key 未用 | 同上加限制语义 | 同拉黑 | **无** | 无 |
| 举报内容/评论/用户 | POST /.../reports | ⚠️ (reporter,target,type) 唯一键；client key 未用 | 须能看见目标（防枚举） | RESOURCE_NOT_FOUND/ACCESS_DENIED/CONTENT_VISIBILITY_DENIED/TENANT_MISMATCH | **无 content_reported** | 无 |
| 举报裁决 | POST /admin/reports/{id}/decision | ⚠️ 无 idempotency_record，靠终态守卫（UPHELD/REJECTED 再裁决 → CONFLICT 409） | 管理员 + 同校 | ACCESS_DENIED/CONFLICT/RESOURCE_NOT_FOUND/TENANT_MISMATCH | **无 report_decided** | 无 |

### 3.4 通知
- `NotificationApplicationService.issue`：`insertIfNew` 经 `(recipient_id, dedupe_key)` 联合唯一键去重（命中重放）；落库后发 `NOTIFICATION_ISSUED`（Outbox）。dedupe 键形如 `comment.id`、`comment.id:reply`、`follow:a:b`、`react:...`、`dm:<msgId>`。**指标：无**。

---

## 4. 契约—实现差异与 F0 须登记的缺口（严重等级）

> 下列为「执行文档声称要做什么」与「当前代码实际有什么」之间的真实落差。F1–F6 进入前必须先消项或在文档中显式登记为「已知未实现」。

### P0（F2 状态机必需，当前契约缺失）
1. **`publicationState` 不存在**：执行文档 §4.2 要求 `DRAFT/UNDER_REVIEW/SCHEDULED/PUBLISHED/REJECTED/DELETED`，但公开读路径 `ContentState` 枚举仅为 `[PENDING_REVIEW, PUBLISHED, FOLDED, REMOVED, DELETED]`（`openapi.yaml:6951`）。域枚举 `AdminContentState=[DRAFT,UNDER_REVIEW,PUBLISHED,HIDDEN,DELETED,ARCHIVED]`（`:6960`）。→ 需核定是否新增 `publicationState` 或扩展 `state`。
2. **`replyPolicy` 不存在**：`任何人/仅关注者/仅被提及/锁定回复` 无契约字段，当前评论接口未承接回复策略。
3. **`editState` 不存在**：是否编辑过、编辑时间无对外字段。
4. **`moderationReason` 不存在**：对作者可见的安全原因无返回字段。
5. **`scheduledAt` 只进不出**：`ContentCreateRequest.scheduledAt` 存在（`:7677`），但响应 `Content`（`openapi.yaml:7562`）不回带 → F2「返回标准时区时间」未满足。

### P1（事件与可观测缺口）
6. **事件词汇大面积缺失**：执行文档 §8.2 期望的 `content_created/submitted/deleted`、`comment_created`、`reaction_changed`、`favorite_changed`、`follow_changed`、`content_reported`、`report_decided`、`user_restricted`、`appeal_created` 在 `EventKind` 均未定义也未发出。现有仅 `CONTENT_PUBLISHED/CONTENT_STATE_CHANGED/SEARCH_INDEX_UPSERT|DELETE/NOTIFICATION_ISSUED/CHAT_MESSAGE_ROUTED`。→ F4/F5 依赖细粒度事件的下游（推荐负反馈、治理看板）当前收不到信号。
7. **业务指标完全缺失**：内容域装配接 `V2Metrics.noop()`（`ContentConfiguration.java:58`、`ContentOutletService.java:80`）；社交域无 `V2Metrics` 引用。→ Feed/详情/评论/发布/媒体/举报 成功率与 p50/p95 **当前不发射**；执行文档 §8.3 指标清单无法落地，需先接通 `check-metric-emission.mjs` / `check-metrics-contract.mjs` 契约。
8. **定时发布为单进程 `@Scheduled`**：`ContentScheduledPublishDispatcher`（`@Scheduled(fixedDelay=30s)`）非分布式作业/租约调度，靠「持久化到期态 + 条件 CAS」保证可恢复，无 leader 选举。多副本去重靠 CAS 而非租约（弱于 OutboxDispatcher 的 workerId 租约）。可接受但非强一致，F2 需登记为已知约束。
9. **内容管理写缺 `idempotency_record`**：`moderate/review/decide` 靠状态机 + 终态守卫兜底；`submitForReview` 是孤儿（领域定义但无 REST 暴露）。

### P2（幂等键「要求但未消费」）
10. `reactions`、`follows`、`user blocks`、`user restricts`、`reports(file)`、`favorites 文件夹 create/rename/delete`、`comment delete`、`votePoll`、`admin moderate/review`、`report.decide` 均强制 `Idempotency-Key` 头，但应用服务未把它落入去重（仅依赖领域事实唯一键）。换 key 重试不会被 key 拦截。
11. ~~**收藏夹创建无任何唯一键 → 重试会建两个夹**~~ → **已修（2026-10-13T05:0x，F1 前消项）**：`FavoriteApplicationService.create()` 增加同名重放——先按「本人 + 租户 + trim 后逐字相等」判重（与聚合 `requireName` 口径一致），命中即返回既有夹；判重置于配额判定之前（夹已满时的幂等重试不退化成 `QUOTA_EXCEEDED`）。语义与话题侧 `createIfActiveAbsent`「同名 ACTIVE 重放」同口径；响应形状不变（契约 `FavoriteFolder` 无 `created` 位，**刻意不加**——那是契约变更，超出本次消项边界）。回归：`FavoriteApplicationServiceTest` 8 → 12 例，feige-social 全模块 100 → **104/104 绿**；变异测试（把判重条件改回恒假）下 3 条缺陷探测用例全红，还原后复绿。

    **残余边界（显式登记，不谎称闭环）**：
    - **并发双开仍未闭合**：两个同名创建请求同时穿过判重窗口时，`favorite_folder` 无唯一键可依（DDL 仅 `PRIMARY KEY (id)` + `idx_folder_account`），仍会建出两个夹。彻底闭合需要 DB 唯一键，而软删（`deleted_at`）+ MySQL「唯一索引中 NULL 互不相等」语义意味着不能直接 `UNIQUE (account_id, name)`（会挡住「删同名夹后重建」），可行方案是生成列 `active_name = IF(deleted_at IS NULL, account_id, NULL)` + `UNIQUE (active_name, name)`。该迁移**无 Docker 不可验证**（`JooqFavoriteFolderRepositoryTest` 是 SQL 文本形状断言，`RecordingDatabase` 不执行谓词），按本项目「改不可验证的存储层」纪律留待 F6 真库 IT 同批落地。
    - **rename 到同名仍可造重名**：`rename()` 无判重，用户把 A 夹改名为已存在的 B 名字会出现两个同名夹。属产品口径决策（409 拒绝 vs 重放语义），不在本次消项范围。
    - `Idempotency-Key` 头依旧未落入 `idempotency_record`（P2-10 全局项未动）；同名重放已覆盖「重试/双击」的实际复现路径，但「换 key 重试」仍不被 key 拦截。

---

## 5. 测试基线（F0 DoD 第 3 条：结果 + skipped 数 + 时间戳）

执行于 2026-10-13T02:56–02:58（GMT+8）。

### 5.1 契约包 `packages/api-contract`
```
Test Files  1 failed | 9 passed (10)
Tests       4 failed | 153 passed (157)
Skipped     0
```
**4 个失败全部是规模计数漂移**，且处于并行会话占用的 `packages/api-contract/tests/contract.spec.ts`（git 状态 ` M `）：
| 断言 | 期望(常量) | 实际(当前契约) | 漂移来源 |
|---|---|---|---|
| 路径与方法与路由表一致 | 205 路径 | 213 路径 | 并行会话新增 errand 纠纷/骑手/媒体下载、二手退货等路由，未同步 `ROUTE_TABLE` |
| 带请求体操作规模 | 107 | 114 | 同上 + 仲裁举证等 |
| 写操作规模 | `TABLE_WRITE_COUNT`=137 | 145 | 同上 + 新写操作 |
| 管理端操作数 | `TABLE_ADMIN_COUNT`=88 | 94 | 同上 |

> 归因结论：红测**不是 F0 引入**，是并行会话新增端点尚未回填契约测试计数器所致。按「只改干净文件」纪律，F0 不修复，登记给并行会话收口。F0 基线以「153 通过 / 4 失败（并行会话负责）」如实记录。

### 5.2 小程序内容 API 层（干净文件，F0 实跑）
```
src/v2/services/api/content.spec.ts          39 passed
src/v2/services/api/content.media.spec.ts      1 passed
src/v2/services/api/client.spec.ts            34 passed
合计 74 passed / 0 failed / 0 skipped
```

### 5.3 小程序页面规格（feed / 详情 / 发布）
```
src/v2/pages/feed/index.spec.ts               23 passed
src/v2/pages/content-detail/index.spec.ts    48 passed
src/v2/pages/publish/index.spec.ts            28 passed
合计 99 passed / 0 failed / 0 skipped
```
> 非致命告警：`HTMLCanvasElement.getContext` 在 jsdom 未实现（`drawSharePoster` 分享海报）；属 jsdom 限制，不计入失败，但说明**海报 canvas 渲染只能由真机/H5 验证**（见 §6）。

### 5.4 后端（Java）
未在本轮运行（`mvn` 集成测试需 Docker daemon）。按执行文档 §9.3，后端单测/集成测试须在 F1 进入前由后端批次补跑并登记 skipped 数。**本轮标记：未运行（未验证）**。

---

## 6. 未验证项（F0 DoD 第 4 条：明确标记未验证）

| 验证维度 | 状态 | 说明 |
|---|---|---|
| Docker-backed MySQL/Redis/RabbitMQ 集成 | **未验证** | 未启动 Docker；后端 IT 未跑 |
| 微信开发者工具 / 真机（导航/媒体/分享/canvas 海报/通知 badge） | **未验证** | 仅 jsdom 单测；canvas 海报无 jsdom 支持 |
| H5 Playwright（深色/字体放大/返回位置/发布详情链路） | **未验证** | 未跑 |
| staging（真实网关/TLS/限流/告警/对象存储/搜索/消息） | **未验证** | 无 staging 环境证据 |
| 业务指标发射（p50/p95/成功率/游标重复/幂等冲突） | **未验证（且当前不发射）** | 见 §4-P1-7 |
| 细粒度领域事件（推荐负反馈/治理看板依赖） | **未验证（且当前不发）** | 见 §4-P1-6 |
| 定时发布多副本调度一致性 | **未验证** | 单进程 `@Scheduled`，见 §4-P1-8 |
| 后端 Java 单测/集成测试 | **未运行** | 需 Docker，本轮未执行 |

---

## 7. F0 DoD 核对

| DoD 条目 | 状态 | 证据 |
|---|---|---|
| 每个待改接口有契约、权限、失败态和测试负责人 | ✅ 已登记 | §2 快照 + §3 写操作清单；测试负责人见 §5（契约测试 contract.spec.ts / 内容 content.spec.ts / 页面 feed·content-detail·publish spec）；**具体人员负责人待分配** |
| 生成类型与 OpenAPI 一致 | ✅ | §1 `check-contract-sync` EXIT 0 |
| 当前全量相关测试结果和 skipped 数被记录到 audit-evidence/（带时间戳） | ✅ | 本文件 §5；契约 153/4、内容 74/0、页面 99/0、skipped 全 0 |
| 未完成 Docker/真机/staging 验证的项目明确标记为未验证 | ✅ | §6 逐条标记 |

---

## 8. 待改接口清单（F1–F6 进入前须指派负责人）

| 批次 | 待改/新增接口或契约字段 | 关联缺口 | 负责人 |
|---|---|---|---|
| F1 | `/feed` tab 查询语义（RECOMMEND/FOLLOWING/SCHOOL 排序键与来源标识）、游标编码绑定租户+流类型+排序版本 | 服务端查询语义待核定 | 待分配 || F2 | 新增 `publicationState`/`replyPolicy`/`editState`/`moderationReason`；`scheduledAt` 回带；`submitForReview` 暴露或删除 | §4-P0 1–5、P1-9 | 待分配 |
| F2 | 收藏夹创建去重（修 ❌ 弱点，防双夹） | §4-P2-11 | **已消项（2026-10-13T05:0x）**：同名重放 + 12 例回归；残余「并发双开/rename 同名/Idempotency-Key 未消费」已显式登记于 §4-P2-11 |
| F3 | 评论热门/最新复合排序键与游标一致性；作者置顶/锁定回复/折叠/删除占位 | §3.2 删评论缺 idempotency_record | 待分配 |
| F4 | 话题 follow/disable/merge 写操作；搜索三维度扩展；推荐解释与负反馈事件 | §2.3 话题缺口、§4-P1-6 | 待分配 |
| F5 | 举报向导/限制/静音/拉黑/账户状态；管理端审核·版主·创作者面板；负反馈/订阅事件 | §3.3 事件缺失 | 待分配 |
| 全批 | 业务指标接通 `V2Metrics`（替换 noop）、接入 `check-metric-emission`/`check-metrics-contract` | §4-P1-7 | 待分配 |
| 全批 | 细粒度领域事件定义与发出（content_reported/report_decided/follow_changed 等） | §4-P1-6 | 待分配 |

### 8.1 F1 入口事实（2026-10-13T05:1x 实跑核实，供 F1 直接从事实起步）

- **游标是裸 Base64(UUIDv7)，未绑定任何维度**：`ContentValues.encodeCursor/decodeCursor`（`JooqContentRepository` 的内容列表游标）只做 `Base64(PublicId)` 编解码——无 HMAC 签名（javadoc 自称「自签自验」与实现不符：`CursorCodec` 带签名但内容列表路径没用它）、无租户、无流类型/排序键、无排序版本。跨流回传一枚游标会得到「语法合法、语义任意」的窗口（不构成越权：每页仍重过访问策略，但违反 F1 §3.2「拒绝跨流复用」）。
- **RECOMMEND 与 SCHOOL 当前是同一个作用域**：`V2ContentFeedController.listFeed` 的 javadoc 已如实登记（`Scope.FEED` = 本校信息流，候选生成无个性化端口，两标签翻的是同一份时间倒序内容）；`FOLLOWING` 走 `contents.followingFeed` 另一候选源但**同一游标格式**。F1 的「排序键与来源标识」需先落定，再改游标绑定（顺序不能反：先定语义再绑编码）。
- **客户端当前无跨 tab 游标携带**：`feed/index.vue` 的 `switchTab` 调 `load()` 重建 `feedPager({ tab })`，每个 tab 从第一页起；因此跨流复用目前只是理论面（手工构造/竞态请求），不是现网事故。但 **tab 切换不保留滚动位置**（F1 任务 3 缺口，`load()` 重建列表即回顶）。
- 游标格式一旦调整，旧游标将解码失败——按短生命周期（会话内分页）评估影响可接受，但须与客户端同批发布。

---

## 9. 执行文档措辞校准（防止「已建议」误写「已实现」）

- 执行文档 §4.2 将 `publicationState` 等列为「需要核定并补齐的字段」——措辞正确，**当前确未实现**（§4-P0），勿在 F0 收口时宣称已落地。
- 执行文档 §8.2 事件最小集合当前**大部分未发出**（§4-P1-6），F4/F5 不得假设这些事件已可用。
- 执行文档 §8.3 指标清单当前**无发射源**（§4-P1-7），不得写入「已接入观测」。
- 历史报告「已建议/已规划」的：话题关注、推荐解释、创作者面板、通知订阅——均以 F4/F5 待办存在，**非当前能力**。

---

## 10. F1 推进进度（2026-10-13T05:5x 起，按「全部拍板全部继续执行」授权自主推进）

> 本批在 F0 证据 §8.1 的入口事实基础上落地；所有改动均带回归用例 + 变异测试（缺陷注入→用例转红→还原复绿）。
> 计数来自本批末尾实跑：小程序 **853/853**（75 文件）、`vue-tsc --noEmit` **EXIT 0**；
> 服务端 feige-social 106/106、feige-content 142/142、feige-infrastructure 829/829、feige-web 850/850（F1-a/b/c 批次）。

### 10.1 服务端（F1-a / F1-b / F1-c）

| 任务 | 改动 | 验证 |
|---|---|---|
| F1-a 收藏夹 rename 同名 409 | `FavoriteApplicationService.rename()` 先判重（trim 逐字相等、排除自身），命中抛 `CONFLICT`；`create()` 上半场已做同名重放 | 2 例（含「改名成自己原名允许」）；变异（判重恒 false）转红，feige-social 106/106 |
| F1-b 游标绑定流键 | `ContentValues` 新增 `encodeStreamed/decodeStreamed`，流键 = `tenantId + ":" + scope` / 评论 `COMMENT_TOP:<id>` / 巡检 `tenantId:STALE_POLICY_SWEEP`；解码不符即 `VALIDATION_FAILED`（「请从第一页重新加载」），**一条 SQL 都不发** | 1 例（跨流/跨租户/作者主页复用全拒、db 调用为空）；变异转红，infra 829/829、content 142/142、web 850/850 |
| F1-c FOLLOWING 来源核查 + 修 fake 漂移 | `JooqContentRepository` 核实生产 SQL：关注流仅 `EXISTS(follow_fact WHERE 同租户 AND follower=读者 AND followee=作者 AND revoked_at IS NULL)`；`ContentFixtures.InMemoryContentRepository.list` 原把 `authorId` 当作者过滤（与生产相反）→ 改为 `AUTHOR_HOME` 走作者、`FOLLOWING` 走 `followedBy()` | 1 例（未关注不进/取关即出/本校流不受影响）；变异转红，content 142/142 |

### 10.2 客户端（F1 任务 1–7）

| 任务 | 改动 | 验证 |
|---|---|---|
| F1-1 五槽导航统一 | `app.ts` DEFAULT_NAV 与 `custom-tab-bar/index.js` DEFAULT_ITEMS 第 2 槽由「校园跑腿」改回「消息」（`/v2/pages/dm-list/index`，icon=dm）；`dm-list/index.vue` 激活态写 `active:'dm'`（原写空串）；跑腿/切校入口改挂「我的」页（F1-e） | `app.spec.ts` 两端同序同路径交叉校验 + `dm-list` 激活态写 `dm` 用例；变异（两端 slot2 改回跑腿 / 激活态改空串）均转红 |
| F1-2 Feed 顶部减法 | 删除四宫格（跑腿/二手/切校/话题广场），保留轻量话题入口；切校移至「我的」 | feed spec 断言网格不存在 + 话题入口可跳 |
| F1-3 tab 切换保留滚动 + 局部 loading | `tabSnapshots`/`tabScrollTops` 存档；回切命中即时恢复（不重拉、`pageScrollTo` 还原）；未访问 tab 保留旧列表 + 顶部刷新条 | feed 2 例；变异（快照恒不命中）转红 |
| F1-4 代数守卫 | `loadGeneration` 每次 `load` 自增，所有响应按代次判弃；`loadMore` 捕获代次后判弃 | feed 2 例（慢响应/旧分页不得覆盖）；已绿 |
| F1-5 操作区统一 | `content-detail` 补第 4 键「分享」（复用统一复制链接出口）；四键可见性与顺序两端一致 | content-detail 2 例；变异转红 |
| F1-6 详情返回恢复滚动位置 | `feed/index.vue` 新增 `useDidShow`：重放 `tabScrollTops[activeTab]`（平台已保留则同值无跳动） | feed 1 例（首次 onShow 不拖、滚动后返回重放）；变异（钩子恒 return）转红 |
| F1-7 推荐流「为什么看到」 | 菜单加「为什么看到这条」；`whyReasonOf` 给规则化原因（本人/关注/@x / 本校话题 #x / 兜底时间序），**不编造「因为你感兴趣」**（RECOMMEND 与 SCHOOL 同作用域、无个性化端口） | feed 2 例（三条规则 + 不含"感兴趣"话术 / 入口可达弹面板）；变异（FOLLOWING 分支恒 false）转红 |

### 10.3 已登记缺口（不假装解决）
- **F1-6 跨实例滚动**：位置记在 feed 组件实例内；H5 深链接返回走落地页重挂载时实例被销毁，旧值拿不到 → 回到顶部。已登记为已知边界，不在本批解决。
- **F2/F3/…F6**：按执行文档顺序推进（F2 发布状态机、F3 详情评论互动、F4 搜索话题推荐、F5 治理、F6 联调）。

---

*证据文件由 F0 基线批次生成，供后续 F1–F6 作为对照基线。所有计数来自 2026-10-13T02:56 实跑，非历史报告引用。F1 进度计数见 §10，来自 2026-10-13T05:5x 实跑。*
