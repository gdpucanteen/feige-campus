# S10 后端发布 / 回滚 / 运行时（revision、checksum、CAS、幂等、缓存、查询计划、并发一致性）— 切片审查报告

- 审查时间：2026-11-27（Asia/Shanghai）
- 审查人：低代码切片审查子代理 S10（只读审查；未修改业务代码/配置/测试，未执行 git 写操作，未删除或覆盖既有文件；唯一写入为本报告）
- 审查范围：
  - `server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/PagePublisher.java`（483 行，全文）
  - `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOperationController.java`（发布/回滚/下线/草稿端点，定向行段）
  - `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/lowcode/V2LowcodeRuntimeController.java`（50 行，全文）
  - `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqPageTemplateRepository.java`（三件套读写与 CAS）
  - 测试：`PagePublisherTest`、`V2LowcodeRuntimeControllerTest`、`PageLowcodeAdaptersIT`（Testcontainers，未实跑）
  - Flyway：`V7__community_operation_course_ai.sql`、`V44__page_release_active_guard.sql`、`V174__page_template_page_key.sql`、`V2__v2_money_and_audit.sql`
- 基线对照：`audit-findings/2026-11-27-lowcode-editor-review.md`（仅对照/推翻，不复述）

## 摘要块

```text
S10 范围：后端发布/回滚/下线/运行时拉取链路（状态机、append-only、checksum、CAS、事务、幂等、索引、缓存、并发、审计、权限、失败自愈）。
结论：本片无 P0；P1 4 条、P2 15 条，共 19 条发现；其中新发现 15 条、对旧结论实质修正/细化 4 条。
实跑单测：PagePublisherTest 23/23 绿（用例本体 0.687s，Maven 全量 3.47s）；V2LowcodeRuntimeControllerTest 4/4 绿（2.501s，全量 6.44s）。IT（Testcontainers MySQL）本机未实跑，列入未能验证。

对旧 P1-4 的修正：旧结论称“runtime 3 次 DB 查询、无缓存”，方向成立但证据偏浅。本片静态核实三次查询分别命中
  Q1 findAppliedByPageKey → idx_page_key_applied(tenant_id,page_key,state,updated_at)；
  Q2 publishedRelease → idx_page_release(template_id,state,published_at)；
  Q3 revision → uk_page_revision(template_id,revision)。
且每次运行时读取都在 Q3 行上做 AES-GCM 解密 + SHA-256 重算比对（JooqPageTemplateRepository:452-459）；服务端无缓存、无 ETag、无 Cache-Control，缓存责任被推给端侧按 releaseId 组织。

关键风险：
  ① P1：POST /admin/pages（PUBLISH/ROLLBACK/OFFLINE）三个写端点不读、不存幂等键；契约却声明 Idempotency-Key 必填。CAS 只能挡住版本落后者，已成功提交后的网络重试会二次落 release + 二次审计。
  ② P1：operation_audit 在 publisher 事务提交之后由控制器补写，与业务事实不同事务；审计写失败/DB 瞬断时业务已生效且无补偿，被拒动作也不落审计行（outcome 恒 ALLOWED）。
  ③ P1：PAGE_RELEASE_REQUESTED（JOB 类别）在业务处理器登记表中无任何消费者；事件落 outbox/broker 后无人消费，静态产物回收/索引观测不会发生；契约 202 文案仍称“事件驱动生效”，与 v1 同步激活实现漂移。
  ④ P1：发布/回滚/下线与草稿编辑共用同一权限键 miniapp.editor，无独立发布审批权或提交人≠审批人互斥。
正向确认：revision append-only 由 uk_page_revision + 应用层线性递增双保险；模板头乐观锁 CAS 在仓储层 SQL where version=? 落库；业务写与 outbox 行在同一 JooqUnitOfWork 事务；跨租户读取在 loadTemplate/requireSameTenant 拒绝；校验和在上线闸门与回读两条路径都比对。
跨片线索：编辑器端 CAS 重读/409 处理交 S01；schema 红线预检规则交 S09；契约同步门禁交 S09；缓存键设计与端侧降级交 S03/端侧切片。
```

## 1. 审查方法与取证环境

- 静态阅读：`PagePublisher.java` 全文、`V2LowcodeRuntimeController.java` 全文；`V2AdminOperationController.java` 经行号定位（220-266 发布面、300-375 草稿面）；`JooqPageTemplateRepository.java` 按查询方法逐段读 WHERE/ORDER/CAS；DDL 用 `Select-String`/行读定位。
- 既有测试实跑（本机 Windows 本机，未改仓库测试）：

```text
命令 1：cd server-v2; mvn -B -ntp -pl feige-platform test -Dtest=PagePublisherTest -DfailIfNoTests=false
结果：Tests run: 23, Failures: 0, Errors: 0, Skipped: 0；用例本体 0.687 s；BUILD SUCCESS，总 3.466 s。

命令 2：cd server-v2; mvn -B -ntp -pl feige-web test -Dtest=V2LowcodeRuntimeControllerTest -DfailIfNoTests=false
结果：Tests run: 4, Failures: 0, Errors: 0, Skipped: 0；用例本体 2.501 s；BUILD SUCCESS，总 6.437 s。
```

- 未实跑：`PageLowcodeAdaptersIT`（`@Testcontainers`，依赖本机 Docker daemon 与 MySQL 镜像；本片未启动，见 §14 未能验证）。
- 独立取证：本片未写临时脚本；证据均为实读代码/DDL/测试输出，行号见下文引用。

## 2. 状态机梳理（对应问题 1）

### 2.1 模板头 `page_template.state`

取值（`PageModel.Template:38-40`）：`DRAFT / PUBLISHED / ARCHIVED`。DDL 列注释同口径（`V7:52`），**数据库无 CHECK 约束**，合法性只在应用层。

| 转移 | 触发用例 | 代码位置 | 守卫 |
|---|---|---|---|
| （无）→ DRAFT | createDraft | `PagePublisher.createDraftInternal:129-146` | slug 同校唯一（uk_page_slug） |
| DRAFT/ARCHIVED → PUBLISHED | publish | `publishInternal:192-213` → `markResultInternal:332-369` → `repointPublished:407-414` | 模板头 CAS；目标修订 ≤ headRevision；上线闸门 |
| PUBLISHED → PUBLISHED（换修订） | publish / rollback | `rollbackInternal:253-288` | 当前线上 release 存在；目标修订 ≠ 当前线上修订 |
| PUBLISHED → ARCHIVED | offline | `offlineInternal:301-325` | 必须 state=PUBLISHED 且 publishedRevision 非空（`:306-309`） |
| ARCHIVED → PUBLISHED | publish / rollback | 见 P2-3 | **应用层未显式拒绝 ARCHIVED 头再发布** |

### 2.2 发布单 `page_release.state`

取值（`PageModel.Release:140-144`）：`PENDING / RENDERING / PUBLISHED / FAILED / ROLLED_BACK`。

- PUBLISH 新建 `PENDING`（`:157`）；ROLLBACK 新建 `RENDERING`（`:162`）。
- `markResultInternal:335-342`：仅 `PENDING/RENDERING` 可推进到 `PUBLISHED/FAILED`；终态再迁移抛 `CONTENT_STATE_TRANSITION_DENIED`（409，`ErrorCode:152`）。
- 被取代/被下线/被回滚的 release → `ROLLED_BACK`；历史行不覆写。
- 不变式：同一 `(tenant_id, template_id)` 同时最多一条 PENDING/RENDERING，由生成列唯一键 `uk_page_release_active` 兜底（`V44:12-15`）。

### 2.3 非法转移的拒绝证据

- 发布不存在修订 → `RESOURCE_NOT_FOUND` 404（`publishInternal:199`）。
- 发布未提交修订（revision > headRevision）→ `CONTENT_STATE_TRANSITION_DENIED` 409（`:200-201`）。
- 回滚到不存在修订 → 404（`:263`）；回滚到当前线上修订 → 409（`:267-268`）；模板无线上版本 → `CONFLICT` 409（`:259-261`、`:271-273`）。
- 下线非 PUBLISHED 模板 → 409（`:306-309`）。
- release 终态重复回填 → 409（`:335-338`）。

未覆盖的非法转移见 P2-3（ARCHIVED 头可被 publish/rollback 重新置回 PUBLISHED，且与首次发布在审计上不可区分）。

## 3. 修订 append-only 与 checksum（对应问题 2）

### 3.1 append-only 证据

- 修订号 `headRevision + 1` 线性递增（`PageModel.Template.withHeadRevision:60-66` 强校验 next == headRevision+1）。
- 唯一键 `uk_page_revision(template_id, revision)`（`V7:61`）；`appendRevision` 返回 false 时抛 `CONFLICT` 409（`PagePublisher:91-93`）。
- 仓储无任何按 revision 的 UPDATE/DELETE 路径；`mapRevision` 读出即解密 + 校验和比对。
- 回滚 = 新增一条指向旧 revision 的 release，不覆写历史（`rollbackInternal:274-281`）。

### 3.2 checksum 规范化输入与算法

- 算法：SHA-256，小写十六进制（`PagePublisher.checksum:431-439`）。
- 输入：`schema` 字符串的 **UTF-8 原文字节**（`:434`）；**没有 JSON 规范化**——不做键序排序、不去空白、不做 Unicode/NFC 归一、不做浮点规整。
- 落库时机：`submitRevisionInternal` 追加修订时计算并存 `schema_checksum`（`:89-90`）。
- 校验时机：
  1. 上线闸门 `requirePublishable`（发布与回滚共用，`:234-237`）：不一致抛 `CONFLICT` 409。
  2. 仓储回读 `mapRevision:455-459`：不一致抛 `INTERNAL_ERROR` 500。
  3. 巡检入口 `revisionIntact:372-376`。

### 3.3 checksum 不一致时的行为（不对称）

- 发布/回滚闸门：409 `CONFLICT`（`:236`）。
- 运行时/详情回读：500 `INTERNAL_ERROR`（`JooqPageTemplateRepository:457`）。
- 同一事实两种对外语义，客户端无法区分“存储被篡改”与“系统故障”（P2-2）。
- 篡改检测只覆盖“落库字节被就地改写”；语义等价但序列化不同（键序/空白/转义）的两份 JSON 会得到不同 checksum，且不存在规范化比对（P2-1）。

## 4. CAS 与并发一致性（对应问题 3、8）

### 4.1 乐观锁字段

- 模板头：`page_template.version BIGINT`（`V7:53`），应用层比对 `template.version() == expectedTemplateVersion`（`publishInternal:196`、`rollbackInternal:257`、`offlineInternal:304`、`submitRevisionInternal:86`）。
- 落库 CAS：`repointPublished:407-414` 的 UPDATE `WHERE id=? AND tenant_id=? AND version=expectedVersion`，0 行即 `OPTIMISTIC_LOCK_CONFLICT` 409（`ErrorCode:89`）；`updateTemplate` 同口径（`:94-96`）。
- release 表无 version 列：CAS 落在**期望态**上（`updateRelease:362-373`，`WHERE id=? AND tenant_id=? AND state=expectedState`）。

### 4.2 并发场景核对

| 场景 | 机制 | 残余风险 |
|---|---|---|
| 两管理员同时发布 | 头版本 CAS 串行化；败者 `repointPublished` 0 行 → 409，事务回滚 | 见 P1-1：无幂等键，响应丢失后的重试不被识别为重放 |
| 发布中回滚 | 同一头版本 CAS；败者 409 | 回滚先 `updateRelease(current, PUBLISHED→ROLLED_BACK)`（`:276`），再 appendRelease；两步同事务 |
| 回滚到已被清理的修订 | 代码路径无修订清理入口；目标修订缺失即 404（`:263`） | 现状不存在“已清理修订”，但也没有任何保留/清理策略（P2-6） |
| 草稿保存与发布并发 | 都以头版本 CAS；败者 409 | 草稿预检在事务外 `headDraft` 再读一次（controller `:356`），存在 TOCTOU 读窗；修订 append-only 使窗内不可改已存内容 |
| 同页多方案并发发布 | `archivePublishedSiblings` 收起兄弟方案（repository `:147-185`） | 兄弟模板版本被盲增 1，无 CAS（P2-4） |

### 4.3 失败返回与客户端处理

- CAS 失败统一 409 `OPTIMISTIC_LOCK_CONFLICT`；状态非法 409 `CONTENT_STATE_TRANSITION_DENIED`；唯一键冲突 409 `CONFLICT`。
- 控制器层不做自动重试；409 由端侧重读模板头后再提交（编辑器侧处理交 S01 核对）。

## 5. 幂等（对应问题 4）

### 5.1 草稿面（有幂等）

- `createPageDraft`：`requireIdempotencyKey` + scopedKey + fingerprint + `replayDraftIfPresent` + `reserveOrReject` + 事务内 `complete` / 异常 `abandon`（controller `:305-332`）。
- `appendPageDraft`：同构（`:346-374`）。
- 幂等日志保留 `feige.v2.idempotency.retention`（默认 7d，`V2InfrastructureConfiguration:221-222`）。

### 5.2 发布面（无幂等）—— P1-1

- `releasePage`（controller `:220-266`）**不调用** `requireIdempotencyKey`，不构造 scopedKey，不写幂等日志，无重放返回。
- 契约侧 `openapi.yaml:10548` 仍把 `IdempotencyKey` 列为该端点必填参数；服务端既不强制也不读取，属于契约/实现双向脱节。
- 重复提交的实际行为：
  - 同一时刻双击：两条请求读到同一头版本，败者在仓储 CAS/唯一键处被拒，事务回滚，不留孤儿 release。
  - 首条已提交、响应在网络上丢失，端侧重试并刷新/携带新版本：第二条会再次通过 CAS，**再落一条 release 与一条审计行**；`uk_page_release_active` 只防“同时进行中”，不防“同内容重复发布完成态”。
- 对照：公告创建把 `idempotency.complete` 放进业务同一事务（controller `:145-152`），发布面未沿用该模式。

## 6. 事务边界（对应问题 5、11）

### 6.1 发布事务内写了哪些表

以 PUBLISH 为例（`publishInternal` + `markResultInternal`，包裹在 `unitOfWork.inTransaction`，`:189`）：

1. 读 `page_template`（loadTemplate）。
2. 读 `page_revision`（目标修订，解密+校验和）。
3. INSERT `page_release`（PENDING）。
4. INSERT `outbox_event`（PAGE_RELEASE_REQUESTED，经 `OutboxAppenders.Appender.append:42-49`，与业务写同事务，`OutboxAppenders:21-22` 注释明确“同事务由调用方保证”）。
5. UPDATE `page_release`（PENDING→PUBLISHED，状态 CAS）。
6. 读旧线上 release；UPDATE 旧 release → ROLLED_BACK。
7. UPDATE `page_template`（指针/state/version CAS）。
8. 查并 UPDATE 兄弟方案 release/template（归档）；为每个兄弟补一条 outbox 事件。

ROLLBACK 额外先把当前线上 release → ROLLED_BACK（`:276`），再插回滚 release。OFFLINE：UPDATE 当前 release → ROLLED_BACK + UPDATE 模板 → ARCHIVED + 一条 outbox 事件（`:314-323`）。

### 6.2 孤儿修订与审计事务

- 修订/发布/指针/事件在**同一** `JooqUnitOfWork` 事务内（`JooqUnitOfWork:53-82`，jOOQ `transactionResult` 包裹，线程绑定连接）；任一步异常整体回滚，**不会留下“revision 写成功、head 更新失败”的孤儿修订**（代码证据；真实 DB 回滚行为未在本片实测，见 §14）。
- **审计不在该事务内**：`adminAudit.record` 在 publisher 用例返回之后于控制器调用（`:231-234` 下线、`:257-264` 发布/回滚）。业务已提交，审计独立写入。
  - 审计写失败/DB 瞬断：客户端收到错误，但业务事实已生效；无补偿任务、无 outbox 重放覆盖审计。
  - 被拒绝的动作（400/403/404/409）不进入 `record`，审计表没有“被拒尝试”行；`OperationAuditEntry.Outcome` 恒为 `ALLOWED`（`AdminAuditService:397`）。

## 7. 查询计划（静态）（对应问题 6）

运行时 `publishedRuntimePage`（`PagePublisher:399-412`）三次查询，对应仓储方法与索引：

| # | 仓储方法 / 行号 | WHERE / ORDER BY | 命中索引（DDL 行号） | 覆盖评估 |
|---|---|---|---|---|
| Q1 | `findAppliedByPageKey:132-143` | `tenant_id=? AND page_key=? AND state='PUBLISHED' AND published_revision IS NOT NULL`，`ORDER BY updated_at DESC, id DESC LIMIT 1` | `idx_page_key_applied(tenant_id, page_key, state, updated_at)`（`V174:13-14`） | 前导列覆盖；`published_revision IS NOT NULL` 不在索引内，行级过滤；`id DESC` 平局排序列不在索引，但候选集已被租户+pageKey+状态收窄，回表量小 |
| Q2 | `publishedRelease:377-387` | `template_id=? AND state='PUBLISHED'`，`ORDER BY published_at DESC LIMIT 1` | `idx_page_release(template_id, state, published_at)`（`V7:68`） | 完全覆盖（过滤 + 排序） |
| Q3 | `revision:265-274` | `template_id=? AND revision=? LIMIT 1` | `uk_page_revision(template_id, revision)`（`V7:61`） | 唯一键点查，覆盖 |

辅助查询：

- `revisionSummaries:287-297`：`template_id=? ORDER BY revision DESC LIMIT ?`，`uk_page_revision` 覆盖；只取元数据列，不解密 schema（IT `revisionSummariesRoundTrip` 直查密文列佐证）。
- `archivePublishedSiblings:151-160`：release 按 `tenant_id + state=PUBLISHED + template IN(子查询)`；`idx_page_release` 前导是 template_id，租户列不在索引前导，兄弟方案数量通常为个位数，风险低；方案数增长后需复核。
- 列表/历史：`releaseHistory:390-397` 走 `idx_page_release`；后台 `GET /admin/pages` 走 `AdminQueryService` 游标列表，不在本片深读范围。

表规模推算（未实测，标注为估算）：注册 pageKey 由 `PAGE_ROUTES` 白名单限定（`LowcodeSchemaPrecheck:182,367`），单租户低代码页面数为个位数到数十；`page_revision` 按每次草稿保存追加一行、`page_release` 按每次发布/回滚/下线追加一行，**无保留期与清理任务**（P2-6）。长期运行后 Q3 仍走唯一键点查；Q1/Q2 候选集小；真正随历史线性增长的是 `archivePublishedSiblings` 与 `releaseHistory` 扫描。P95 延迟未实测（§14）。

## 8. 缓存（对应问题 7）

### 8.1 无缓存 / 无 ETag 的代码证据

- 运行时控制器只注入 `PagePublisher`（`V2LowcodeRuntimeController:29-33`），无缓存端口、无 Redis 模板；方法体直接调用 `publishedRuntimePage`（`:41`）。
- 全后端 main 代码 grep `@Cacheable / CacheControl / ETag / Cache-Control`：低代码页面链路 0 命中；`StringRedisTemplate` 现有用法集中在聊天扇出、限流、WS 通知、内容缓存适配器，**均不服务低代码页面**。
- `ContentCachePort`（`RedisContentCacheAdapter`）只被内容模块 `ContentOutletService` 装配使用，未接入页面运行时。
- 响应头不携带 `ETag` / `Cache-Control` / `Vary`；契约 `LowcodeRuntimePage` 也未声明缓存头。
- 控制器 javadoc 把缓存责任推给端侧：“缓存键由端侧按 releaseId 组织”（`:20`）。

### 8.2 若加缓存的键设计与失效点（建议，非现状）

- 键：`lc:rt:{tenantId}:{pageKey}`（必须带租户 scope，不能用 pageKey 裸键跨租户复用）；值体可带 `releaseId` + `revision` + `schemaChecksum`。
- 失效点：PUBLISH / ROLLBACK / OFFLINE 事务提交后失效对应 `(tenantId, pageKey)`；兄弟方案归档会改同 pageKey 下多套方案，失效按 pageKey 整组。
- 校验：ETag 可用 `releaseId`（或 checksum）；404 不做长缓存。注意当前响应含解密后明文 schema，缓存层不得越过租户鉴权。

## 9. 大文档（对应问题 9）

- 存储列：`schema_ciphertext LONGBLOB NOT NULL`（`V7:59`）；AAD = templateId + revision（`JooqPageTemplateRepository:452` `revisionAad`）。**无压缩列、无压缩标志**。
- 上限：`LowcodeSchemaPrecheck.MAX_SCHEMA_BYTES = 262_144`（256KB，`:24`）。
- 服务端执行点：
  1. 控制器草稿入口字节校验 `requireSchemaWithinLimit`（`MAX_PAGE_SCHEMA_BYTES=256*1024`，controller `:290,306,350`）。
  2. 领域 `validateSchema`（`PagePublisher:445-449`）。
  3. v3 预检 `requireV3Safe`（`LowcodeSchemaPrecheck:344-346`）。
- 缺口：PUBLISH 路径只对**已落库**的 schema 做预检与校验和比对，不重新跑字节上限校验；历史遗留/绕过草稿入口落库的大 schema 不受新上限约束（P2-10）。
- 行大小：明文 ≤256KB，GCM 密文额外非ce+标签约 28 字节；LONGBLOB 行外存储，不占 InnoDB 行内长度。

## 10. 审计与追责（对应问题 10）

### 10.1 记录字段（`operation_audit`，`V2:168-187`）

`actor_id / actor_role / action / target_type / target_id / before_summary_ciphertext / after_summary_ciphertext / reason / approval_ref / trace_id / ip_prefix(/24) / occurred_at / outcome`；索引 `idx_audit_target(target_type,target_id,occurred_at)` 支持按页面追责查询。

### 10.2 页面三动作落了什么

| 动作 | action 码 | beforeSummary | afterSummary | 理由 | 审批引用 |
|---|---|---|---|---|---|
| PUBLISH | `PAGE_PUBLISH` | **null**（controller `:260`） | `state=.. release=.. revision=..`（`:261-263`） | 请求 reason，缺省补“页面发布修订 N”（`:268-273`） | 不要求（`requiresApproval=false`，`AdminAuditService:214`） |
| ROLLBACK | `PAGE_ROLLBACK` | null | 同上，目标 revision | 缺省补“页面回滚到修订 N” | 不要求（`:216`） |
| OFFLINE | `PAGE_OFFLINE` | `PUBLISHED`（`:232`） | `ARCHIVED release=.. revision=..`（`:232-233`） | 缺省“页面下线”（`:230`） | 不要求（`:212`） |

### 10.3 “谁把首页改坏了”能否还原

- 能定位：操作者 `actor_id/role`、IP /24、traceId、时间、目标模板、本次 releaseId 与 revision、理由。
- 不能直接从审计行还原：**改之前的线上修订号与前后 schema 内容**。PUBLISH 的 beforeSummary 为 null，审计不存 schema 快照；要对比必须按 `target_id` 查 `page_release` 历史，再到 `page_revision.created_by` 取修订作者。修订本体不可变留存，事实可追，但追责链路是人工跨表拼接（P2-8）。
- 审计行不记录被拒尝试；重复按钮动作若落了第二条 release，也会留下第二条审计（与 P1-1 联动）。

## 11. 失败模式与自愈（对应问题 11）

| 失败点 | 行为 | 证据 / 残余 |
|---|---|---|
| DB 瞬断（事务内任意步） | `JooqUnitOfWork` 回滚，模板/release/修订/outbox 行整体撤销；领域异常原样上抛不改写 500 | `JooqUnitOfWork:53-82`；真实 DB 回滚未在本片实测 |
| revision 写入成功、head 更新失败 | 同事务回滚，无孤儿修订（设计上） | 仓储层 `appendRevision` 与 `updateTemplate` 同事务；未做并发故障注入验证 |
| outbox 事件投递失败 | `OutboxPublisher` 按可重试/不可重试分流，退避重试，耗尽入 DLQ；消费侧 Inbox 吸收重复 | `OutboxPublisher:60-103`；PAGE_RELEASE_REQUESTED 无消费者（P1-3），重试/DLQ 对该事件不产生业务效果 |
| 发布单唯一键冲突（并发活动单） | `appendRelease` 捕获 duplicate-key，把同模板 PENDING/RENDERING 行强制 ROLLED_BACK 后重试插入 | `JooqPageTemplateRepository:302-334`；被挤掉的单不写审计、不发事件（P2-5） |
| 审计写入失败 | 业务已提交；审计缺失，无补偿 | 见 §6.2 |
| 校验和损坏（回读） | 500，拒绝把密文解密结果交给上层 | repository `:455-459`；运行时 404/500 语义见 P2-2 |

## 12. 权限（对应问题 12）

- 粗闸：`V2AdminRequests.administrator` 要求管理角色上下文，学生/未认证 403/401（测试 `offlinePageRefusesBadRequests` 覆盖学生 403、未认证 401）。
- 细粒度权限键（`AdminPermissionInterceptor:147-148`）：
  - `GET /api/v2/admin/pages`：`miniapp.pages` 兜底 `miniapp.editor`。
  - 写路径 `/api/v2/admin/pages/**`（含 drafts 增改、PUBLISH/ROLLBACK/OFFLINE）：一律 `miniapp.editor`。
- **发布与编辑同权**：没有独立 `miniapp.publish` 键，没有提交人≠审批人互斥，`PAGE_PUBLISH/ROLLBACK/OFFLINE` 均 `requiresApproval=false`。与基线 P1-9 一致；本片补齐拦截器规则行号证据。

## 13. 端点 × 事务 × 幂等 × 审计 × 缓存 矩阵

| 端点（方法 + 路径） | 事务边界 | 幂等键 | 审计 | 服务端缓存 / ETag | 权限键 |
|---|---|---|---|---|---|
| `POST /admin/pages/drafts`（新建草稿） | 是（`createDraft` inTransaction） | 是（require + reserve/complete/abandon + 指纹） | 否（不落 operation_audit） | 无 | miniapp.editor |
| `PUT /admin/pages/{id}/drafts`（追加草稿修订） | 是（`submitRevision` inTransaction） | 是（同上，scopedKey 含 templateId） | 否 | 无 | miniapp.editor |
| `POST /admin/pages` · PUBLISH | 是（`publish` inTransaction） | **否**（不读不存契约声明的 Idempotency-Key） | 是 `PAGE_PUBLISH`，事务外补写 | 无 | miniapp.editor |
| `POST /admin/pages` · ROLLBACK | 是（`rollback` inTransaction） | **否** | 是 `PAGE_ROLLBACK`，事务外补写 | 无 | miniapp.editor |
| `POST /admin/pages` · OFFLINE | 是（`offline` inTransaction） | **否** | 是 `PAGE_OFFLINE`，事务外补写 | 无 | miniapp.editor |
| `GET /admin/pages/{id}/drafts` | 只读，无显式事务 | N/A | 否 | 无 | miniapp.editor |
| `GET /admin/pages/{id}/revisions` | 只读，无显式事务 | N/A | 否 | 无（元数据，不解密） | miniapp.editor |
| `GET /lowcode/pages/{pageKey}/runtime` | 只读，无显式事务 | N/A | 否 | **无缓存、无 ETag、无 Cache-Control**；每次解密 + 校验和重算 | 已认证身份即可（无角色细分） |

## 14. 发现清单

### P0

无。本片未发现可直接导致资金/数据不可逆损坏、且当前代码路径必然触发的缺陷。

### P1

#### S10-P1-1 【新发现｜可执行证据】发布/回滚/下线端点未接幂等键，契约却声明必填；重复提交可二次落 release 与审计

- **现象**：`releasePage`（controller `:220-266`）全程未调用 `requireIdempotencyKey`，未构造 scopedKey/fingerprint，未写幂等日志；对照草稿端点 `:305`、`:346` 均有完整幂等闭环。契约 `openapi.yaml:10548` 仍以 `IdempotencyKey` 必填参数挂在该端点上。
- **影响**：首条提交已提交、响应丢失后的重试，在刷新版本后可再次通过 CAS，产生第二条完成态 release 与第二条审计；`uk_page_release_active` 只防并发活动单，不防同内容重复完成。
- **证据**：controller `:222-265` 无 idempotency 调用；grep `requireIdempotencyKey` 在本类仅命中草稿/公告/撤回等端点；契约 `:10548`。
- **建议**：为 PUBLISH/ROLLBACK/OFFLINE 接与草稿同构的幂等闭环（scopedKey = 操作者+校+动作+pageId+targetVersion，指纹含 expectedVersion/reason），幂等完成标记与业务写同事务；重放返回首条 release 事实。

#### S10-P1-2 【新发现｜可执行证据】审计与业务写入不同事务：业务已生效后审计可缺失，被拒尝试不留痕

- **现象**：`adminAudit.record` 在 publisher 用例返回之后调用（controller `:231-234`、`:257-264`），不在 `unitOfWork.inTransaction` 内；审计独立仓储写入。对比公告用例把 `idempotency.complete` 放进业务事务（`:145-152`）。
- **影响**：审计写入失败、DB 瞬断或序列化异常时，页面发布/回滚/下线已生效但无审计行；无补偿/重放。被拒请求不产生审计行，`Outcome` 恒 ALLOWED。
- **证据**：`AdminAuditService.record:376-399` 直接 `audit.append`；控制器两处调用点行号如上。
- **建议**：审计纳入业务事务（或在事务后写审计并落补偿 outbox/重试记录）；明确“业务成功、审计失败”的告警与对账口径。

#### S10-P1-3 【新发现｜可执行证据】PAGE_RELEASE_REQUESTED 事件无生产消费者，outbox/broker 积压且契约文案仍称事件驱动生效

- **现象**：`EventKind.PAGE_RELEASE_REQUESTED` 属 `Category.JOB`（`EventKind:81,92`）；`V2EventBusinessHandlerConfiguration` 登记表无任何 PAGE 处理器；`V2EventConsumerConfiguration:78-85` 只为已登记队列起消费容器，未登记队列事件留在 broker 可见。
- **影响**：发布/回滚/下线后承诺的“渲染 worker 回收静态产物/索引观测”在 V2 没有执行方；JOB 类别 `requiresDurableDelivery=false`（`EventKind:151-153`），积压不进入资金级重放口径。契约 `openapi.yaml:10556` 响应描述仍写“发布请求已受理（page.releaseRequested 事件驱动生效）”，与 v1 同步激活实现（`PagePublisher:29-32,216-218`）漂移。
- **证据**：全仓 grep `PageReleaseRequested / page.releaseRequested` main 代码仅命中 EventKind、PagePublisher、测试；处理器配置 0 命中。
- **建议**：二选一——(a) 登记 JOB 队列消费者或显式记录“本事件仅观测用途、无消费者”；(b) 修正契约 202 文案与事件类别，避免运维按“异步生效”排障。

#### S10-P1-4 【实质修正旧 P1-4｜可执行证据】runtime 三查询索引证据补齐；每次读取附带解密 + SHA-256 重算，服务端零缓存零校验头

- **旧结论**：基线 P1-4 “运行时 3 次 DB 查询、无缓存”。
- **本片核实与加深**：三次查询命中索引见 §7 表（Q1 `idx_page_key_applied`、Q2 `idx_page_release`、Q3 `uk_page_revision`）；索引均存在且前导列匹配。额外事实：Q3 每行都执行 AES-GCM 解密与校验和重算（`JooqPageTemplateRepository:452-459`），CPU 成本随 schema 大小增长；服务端无 `@Cacheable`、无 Redis 页面缓存、无 ETag/Cache-Control/Vary；缓存只在端侧按 releaseId 组织。
- **残余未验证**：真实库执行计划、P95 延迟、密文解密耗时均未实测（§14）。

### P2

#### S10-P2-1 【新发现】checksum 无 JSON 规范化：键序/空白/Unicode/浮点差异都会改变摘要

- **证据**：`checksum:431-439` 直接 `schema.getBytes(UTF_8)` 取 SHA-256；未解析 JSON、未排序键、未去空白、未 NFC 归一。
- **影响**：摘要只能证明“落库字节未被就地改写”，不能证明语义一致；等价序列化产生不同摘要，未来若引入规范化比对需先定 canonical 规则。

#### S10-P2-2 【新发现】同一校验和不一致事实，上线闸门抛 409、回读抛 500，错误语义不对称

- **证据**：`requirePublishable:235-237` 抛 `CONFLICT`（409）；`mapRevision:457` 抛 `INTERNAL_ERROR`（500）。
- **建议**：统一为可区分的领域错误码（如 `CONTENT_INTEGRITY_DAMAGED`），端侧/运维可识别“存储篡改”而非泛化 500。

#### S10-P2-3 【新发现】ARCHIVED 模板可被 PUBLISH/ROLLBACK 重新置回 PUBLISHED，状态守卫不完整且审计不可区分

- **证据**：`publishInternal:192-213`、`rollbackInternal:253-288` 均未检查头状态；只有 `offlineInternal:306` 要求 PUBLISHED。`PageModel.archived:78-81` 的 javadoc 称归档非终态、可再发布，但发布审计 `beforeSummary=null`，无法区分“归档后复活”与“首次发布”。DDL 无 CHECK 约束。

#### S10-P2-4 【新发现】兄弟方案归档 UPDATE 无模板版本 CAS，盲增 version

- **证据**：`archivePublishedSiblings:175-183` 对兄弟模板直接 `SET state=ARCHIVED, version=version+1`，WHERE 不含兄弟 version；并发下兄弟自身草稿保存的 CAS 可能被盲增覆盖。

#### S10-P2-5 【新发现】唯一键冲突自愈把活动发布单强制 ROLLED_BACK，但不写审计、不发事件、不改指针

- **证据**：`appendRelease:313-319` 归档孤儿活动 release，`failure_reason` 记 “archived: orphan active release (auto-heal)”；该被挤掉的动作在追责链上无痕迹。

#### S10-P2-6 【新发现】revision / release 只增不减，无保留策略与清理任务

- **证据**：仓储无删除路径；`OutboxPurgeWorker` 只清 outbox_event；`page_revision`/`page_release` 历史随草稿自动保存与每次发布/回滚/下线线性累积。长期租户的 release 历史扫描与归档查询变长；运行时点查不受影响。

#### S10-P2-7 【新发现】审计不存前后 schema 快照与上一线上修订号，追责需跨表人工还原

- **证据**：PUBLISH/ROLLBACK `beforeSummary=null`（controller `:260`）；afterSummary 仅 state/release/revision；`operation_audit` 无 schema 列。配合 P1-2，审计完整性更弱。

#### S10-P2-8 【实质修正】发布预检在事务外多读一次修订，存在 TOCTOU 读窗

- **证据**：controller `:246` 事务外 `revisionSchema`（模板归属校验 + 修订读取/解密/校验和），`publishInternal:198` 事务内再读一次修订。一次 PUBLISH 实际 DB 往返 ≥4（预检模板+修订；事务内模板+修订，另加 release 读写）。append-only 使窗内已存修订不可被改，但头状态/兄弟方案可能在窗内变化。

#### S10-P2-9 【细化基线 P1-9】发布/回滚/下线与草稿编辑同权 `miniapp.editor`，无独立发布审批键

- **证据**：`AdminPermissionInterceptor:148`；`PAGE_PUBLISH/ROLLBACK/OFFLINE` `requiresApproval=false`（`AdminAuditService:212-216`）。本片未发现“提交人≠审批人”互斥规则。

#### S10-P2-10 【新发现】PUBLISH 路径不重新校验 schema 256KB 上限

- **证据**：上限校验在草稿入口 controller `:306/:350`、`validateSchema:447`、预检 `:344`；`publishInternal` 只比对校验和与跑 v3 预检，不重跑字节数。历史遗留或绕过草稿通道落库的大 schema 可被发布。

#### S10-P2-11 【新发现】`page_key` 无数据库唯一约束；同 pageKey 双 PUBLISHED 行靠应用层归档收敛

- **证据**：`uk_page_slug(tenant_id, slug)` 唯一（`V7:54`）；`idx_page_key_applied` 非唯一（`V174:13-14`）。若归档步骤部分失败，Q1 `LIMIT 1` 按 `updated_at DESC, id DESC` 取行，无确定性唯一保证。

#### S10-P2-12 【新发现】契约 202 语义与同步激活实现漂移

- **证据**：`openapi.yaml:10556` 称“发布请求已受理（page.releaseRequested 事件驱动生效）”；实现为 `activate` 同步推进终态并移动指针（`PagePublisher:216-218`）。响应 202 Accepted 但事实上同步生效。

#### S10-P2-13 【新发现】控制器注释“领域硬上限 512KB”与实际 256KB 不符

- **证据**：controller `:289` 注释写“领域的硬上限是 512KB”；实际 `MAX_SCHEMA_BYTES=262_144`（`LowcodeSchemaPrecheck:24`）与 `validateSchema:447` 均为 256KB。属注释漂移，建议校正以免后续放开误判。

#### S10-P2-14 【新发现】JOB 类事件失败不进 durable 重放口径，无消费者时积压无闭环告警

- **证据**：`requiresDurableDelivery` 仅 MONEY/TRADE 为 true（`EventKind:151-153`）；PAGE_RELEASE_REQUESTED 为 JOB。结合 P1-3，DLQ/积压对该事件缺少资金级重放与明确告警归属。

#### S10-P2-15 【细化】运行时端点对任意已认证身份返回明文 schema，无受众可见性细分

- **证据**：`V2LowcodeRuntimeController:37` 仅 `V2Requests.tenant`；测试以 STUDENT actor 通过。页面内容可见性规则未在本片发现服务端角色/范围裁剪（页面本身为校园公开页属设计选择，记录待端侧/契约片确认）。

## 15. 未能验证

- **DB 实测执行计划**：未在本机 MySQL 8.4/Testcontainers 上 `EXPLAIN` 三条 runtime 查询；索引命中结论为静态比对 WHERE 列与索引列序，未观测真实 `type/key/rows`。
- **并发压测与竞态**：未跑双管理员同时发布、发布中回滚、草稿与发布并发的集成/压测；CAS 回滚语义由单测（内存 fake）与代码静态证据支持，真实库行锁/唯一键竞争路径未实测。
- **IT 未实跑**：`PageLowcodeAdaptersIT`（Testcontainers MySQL）依赖 Docker daemon 与镜像，本片未启动；其中 `tamperedRevisionRejected`、`revisionSummariesRoundTrip`、`approvedLibraryFilterAndCursor` 仅静态核对断言。
- **P95 延迟/解密耗时**：无生产或压测数据；解密 + SHA-256 每次请求执行的成本为代码推断，未计时。
- **outbox 投递与 DLQ 闭环**：未连真 RabbitMQ 验证 JOB 队列订阅、积压与告警；`EVENTS_TRANSPORT=rabbit` 裸跑联调状态未在本片复核。
- **审计加密与查询口径**：summary 密文解密、审计列表筛选行为未在本片深读 `JooqOperationAuditGateway`。
- **端侧缓存/降级**：releaseId 端侧缓存、404 兜底链属端侧实现，本片不验证。

## 16. 本片验收标准对照（S01/SPEC §3）

- 发现条数：19（P0 0 / P1 4 / P2 15），满足 ≥15。
- 新发现或实质修正：新发现 15 条（P1-1/2/3，P2-1/2/3/4/5/6/7/10/11/12/13/14），实质修正/细化 4 条（P1-4 修正旧 P1-4；P2-8 细化预检多读；P2-9 细化基线 P1-9；P2-15 细化运行时可见性），满足 ≥8。
- 可执行证据：E1 `PagePublisherTest` 23/23；E2 `V2LowcodeRuntimeControllerTest` 4/4；E3 DDL/索引行号（V7:50-69、V44:12-15、V174:13-14、V2:168-187）；E4 仓储 WHERE/ORDER/CAS 行号（repository `:132-143,:377-387,:265-274,:407-414`）；E5 全后端 grep 无页面缓存/ETag；E6 消费者登记表 0 命中；E7 IT 篡改拒绝断言静态核对。满足 ≥5。
- 矩阵：§13 端点 × 事务 × 幂等 × 审计 × 缓存，1 张。
- “未能验证”：§15。
- 对旧结论的修正：P1-4（旧“3 查询无缓存”→ 索引逐条对齐 + 解密/校验和 CPU 成本 + 零校验头证据）。
- 只读纪律：未改业务代码/配置/测试，未 git 写操作；本报告为唯一写入文件。
