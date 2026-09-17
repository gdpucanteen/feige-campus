# V7-R1 后端终审报告 — commit 7d6d10a（P1批次二：课表编辑 / 抽奖自动开奖+核销码 V39 / 跑腿凭证照片+双向评价 V40 / 云端模板库+preview V41）

- 审查范围：`git show 7d6d10a -- server/` 全部 25 个后端文件，逐 hunk 读完整方法；配套抽查 mini 端 API 契约与迁移/回滚/门禁脚本。
- 审查方式：只读核查 + 官方文档取证（MySQL 8.0/8.4 关键字表、MyBatis-Plus 3.5.12 源码/字节码）+ 门禁脚本实跑（check-api-route-sync、check-migration-consistency 均通过）。
- 结论速览：新功能主线设计整体扎实（CAS/白名单/租户隔离/幂等回滚到位），但发现 1 个 P0（V39 迁移在全新空库上必失败，属 v6-r1 同类问题复发）、2 个 P1（自动开奖批事务吞异常致卡死、模板库 `schema` 保留字运行期风险）。

---

### V7-R1-1 [P0] V39 迁移在全新 Flyway 空库上必失败：`AFTER win_time` 引用仓库内从未创建的列，迁移链中断

- 位置：`server/feige-web/src/main/resources/db/migration/V39__lottery_prize_verify_code.sql:25`（第一条 ALTER 的 `ADD COLUMN verify_code ... AFTER \`win_time\``）。
- 机制：`bbs_lottery_participant` 由 V13 建表，**仅 4 列**（`id/lottery_id/user_id/create_time`，见 V13:113-120）。全仓库（V1~V41 全部迁移 + rollback + docker/mysql/init 脚本）不存在任何创建 `win_time / is_winner / prize_id / prize_level / prize_claimed / deleted` 的 DDL（grep 已穷尽）。全新空库执行到 V39 时：verify_code 守卫判定"列不存在"→ 执行 `ALTER ... AFTER win_time` → MySQL 报 `Unknown column 'win_time'` → **V39 失败、整条 Flyway 链中断**。与 v6-r1 已修复的 V6 引用 `bbs_ratinglike`/`bbs_popupnoremind` P0（docs/operations/DATABASE-MIGRATIONS.md:178）完全同类，属于该类问题的复发。
- 加重项：V39 头注两处失实——①"表由 V13 建表，Flyway 路径下表必然存在，故不做表存在性守卫"只对了一半（表在、列不在）；②"prize_claimed 列为存量结构（非本迁移引入）"在仓库内无任何出处（实体 `LotteryParticipant.prizeClaimed` 有映射 ≠ DB 有列）。
- 连带后果：干净环境下新核销链路 `verifyPrizeByCode`（CAS 引用 `prize_claimed`）与 `getMyResult`（实体全列 SELECT）运行期同样报 Unknown column；`is_winner` 等同理说明开奖功能在纯迁移环境本就不可用（既有债），但 V39 首次把该缺口升级为**部署期失败**。
- 修复建议：V39 原地改写为列存在性守卫 + 补齐 `win_time/is_winner/prize_id/prize_level/prize_claimed` 守卫式 ADD（或新增迁移），并修正头注；已有环境需 `flyway:repair` 重算 checksum（对齐 v6-r1 处置先例）。

### V7-R1-2 [P1] `bbs_page_builder_template.schema` 为 MySQL 保留字且实体未反引号转义 — MP 生成的 SELECT/INSERT/UPDATE 在 MySQL 8.4 上将报 1064，模板库运行期全不可用

- 位置：`server/feige-service/src/main/java/com/feige/service/domain/operation/entity/PageBuilderTemplate.java:32`（裸字段 `private String schema;`，无 `@TableField("\`schema\`")`）。
- 取证链：① MySQL 8.0/8.4 官方关键字表 `SCHEMA (R)`（保留字，仅"限定名跟在点号后"豁免，SELECT 列表/INSERT 列清单/UPDATE SET 均不豁免）；② MyBatis-Plus 3.5.12 全部 jar 反汇编无任何反引号/关键字转义逻辑（`TableFieldInfo` 仅支持外部 `column-format`），而 `application.yml` 的 mybatis-plus 段未配置 column-format；③ V41 DDL 的反引号只保护建表语句。
- 触发面：`listTemplates`（分页 SELECT 全列含 `schema`）、`saveTemplate`（INSERT 列清单）、`getTemplate`/`deleteTemplate`（getById）→ `SELECT ...,schema,... FROM bbs_page_builder_template` / `INSERT (...,schema,...)` → 语法错误 → 四个端点全部 500。
- 重要注记：同模式先于本批次存在（`PageTemplate`/`PageTemplateRevision` 同为裸 `schema` 字段，且 `PageTemplateServiceImpl:154/226` 用字符串 `.set("schema",…)`），说明页面装修链路可能从未在真实 MySQL 上冒烟（所有 PageTemplate* 测试均为 Mockito 级；集成测试走 H2 且未覆盖该表）。审查环境无 MySQL 无法实测——**若现网"页面保存/发布"确经真实 MySQL 验证可用，则本条证伪**；否则一并修复。建议：实体统一 `@TableField("\`schema\`")`（PageBuilderTemplate/PageTemplate/PageTemplateRevision 三处）+ 字符串 wrapper 改 ``.set("`schema`",…)``，并补一条真实库探针/集成用例。

### V7-R1-3 [P1] 自动开奖整批共享事务内逐项吞系统性异常 — 半开奖抽奖的 CAS 锁被提交，活动永久卡死"已开奖"；且与自身注释矛盾

- 位置：`server/feige-service/src/main/java/com/feige/service/domain/social/service/impl/LotteryServiceImpl.java:334-365`（`autoDrawDueLotteries`）。
- 机制：方法整体 `@Transactional`，循环内 `catch (Exception e)`（:357）后继续下一项。`doDrawLottery`（:227）先 CAS `state=0→1`+drawTime（:231-238），随后才摇号、批量标记中奖、签发核销码、回写 totalWinnerCount、发通知。若 CAS 之后任一步抛系统性异常（死锁/连接中断等），异常被吞、批事务最终 **commit** → 该抽奖以 state=1（已开奖）落库但无中奖记录/核销码/中奖数/通知；此后手动开奖被 CAS 拒绝（"抽奖活动不存在或已开奖"）、自动扫描因 `state=0` 过滤不再命中 → **永久卡死，只能人工修数**。自调用不经过代理，Spring 不会置 rollback-only，吞异常后照常提交，危害成立。
- 注释矛盾：方法注释声称"系统性异常整批回滚待下轮重试"，实现是逐项吞掉继续——文档化行为未实现。
- 边界确认：`BusinessException`（人数不足）路径在 doDrawLottery 内先显式回退 state=0 再抛（:253-259），吞掉安全，语义等价手动路径（正确）。
- 修复建议：每项改 `REQUIRES_NEW`（TransactionTemplate）或 catch 后补偿回写 `state=0/drawTime=null`；同步修正注释。测试 `LotteryAutoDrawVerifyTest.autoDraw_singleFailure_doesNotAbortBatch` 只验证"不中断批次"（mock 环境），未覆盖半提交危害。

### V7-R1-4 [P2] 迁移头注版本号全面过时（V42→V41 改名残留），运维口径易误读

- `V39__lottery_prize_verify_code.sql` 头注写 "V41:" 且指向 `rollback/U41__rollback_lottery_prize_verify_code.sql`（实际文件为 U39）；`V41__page_builder_template_library.sql:1` 写 "V42:"；`U41__rollback_page_builder_template_library.sql:1` 写 "U42:"。commit message 与 docs/DATABASE-MIGRATIONS.md 已是 V39/V40/V41，仅迁移内注释残留旧编号。功能无影响，P2 文档缺陷。

### V7-R1-5 [P2] 送达/取件凭证在 FINISHED 终态后仍可无条件覆盖重传 — 凭证抗抵赖性弱化（设计已声明，建议产品复核）

- 位置：`ErrandOrderServiceImpl.uploadEvidence`（:991-1040）状态白名单含 FINISHED，UPDATE 直接 set 覆盖旧 URL（迁移注释明示"最后一次上传为准""confirmFinish 前后均可补传"）。后果：发布者确认完成、打款之后，骑手仍可替换凭证；若后续进入申诉（FINISHED→APPEALING→FINISHED），仲裁所见凭证可被事后替换。APPEALING 期间上传被正确禁止。属有意设计而非实现错误，建议产品确认改为"终态只读/仅追加版本"。

### V7-R1-6 [P2] 双向评价"写对称、读不对称"：骑手评发布者的评分只落库，无任何聚合展示口径（符合现有产品模型，登记为设计事实）

- 写侧正确：方向按 rater 身份推断（publisherId→评骑手 / applicantId→评发布者 / 其余拒绝）；DB 查重按 `(orderId, raterId)`，`uk_order_rater`（V16:27 确认存在）兜底，两方向互不阻塞；`byRider` 方向不误联动骑手均分，发布者→骑手方向保留既有联动。自评不可能：`acceptErrand` 禁止接自己发布的单（publisherId≠applicantId 恒成立）。
- 读侧缺口：发布者被评分数仅存 `bbs_errand_rating`（ratee=发布者），唯一读路径是订单维度 `GET /{id}/ratings`；`ErrandRider.riderScore` 只聚合发布者→骑手方向，无"用户作为发布者"的评分聚合/展示。与"仅骑手档案有评分"的现有产品模型自洽；若产品期望骑手侧可见发布者信用，则缺整条展示链路。

### V7-R1-7 [P3] 核销码抽奖内去重为"查重-重试"而非约束；大规模中奖场景撞码概率可量化（非死循环，专项确认安全）

- `generateLotteryUniqueCode`（:667-680）有界重试 5 次后采用最后候选，**无死循环风险**；无 DB 唯一约束在 V39 头注中已如实声明。量化：单抽奖 n 名中奖者时生日碰撞 ≈ n²/2×10⁶（n=200 约 2%）。实际影响小：核销按 recordId+码双重比对，创建者在 UI 按记录核销。可零成本加固：将 `idx_lottery_participant_verify_code` 升级为 `UNIQUE(lottery_id, verify_code)`（MySQL 唯一索引允许多 NULL，存量/未中奖行不受影响）。

### V7-R1-8 [P3] updateCourse 无状态守卫：并发删除后编辑返回成功

- `CourseTableServiceImpl.updateCourse`（:88-113）getById→归属校验→updateById，未检查 updateById 返回值；若期间课程被（逻辑）删除，仍 200 并返回旧实体。低危一致性问题。其余专项确认：DTO 13 个业务字段与白名单拷贝逐一对齐（不漏不多），`userId/schoolId/createTime/deleted` 均不可控（schoolId 由服务端按 JWT 回填）；PUT 与 add 复用同一 `CourseTableCreateDTO` + `@Valid` + 限流，校验一致；时间冲突检测为前端软提示且编辑时 `excludeCourseId` 只排除自身、仍与第三门课比对（`conflict.ts:67`），后端不强制与既有 add 语义一致。

---

## 正确项（一行带过）

- 手动/自动开奖共用 `doDrawLottery`，语义等价：CAS 抢锁、人数不足回退 state=0、SecureRandom 摇号、批量标记、核销码签发、totalWinnerCount 回退写、通知携码（WINNER_NOTIFY_CAP=200 防洪峰）全部一致。
- 自动开奖扫描条件正确（state=0 + deadline 非空 + ≤now + LIMIT 100 + orderByAsc(deadline)），ShedLock 复用既有 `ShedLockConfig`（feige-service config，Redis LockProvider），lockAtMostFor PT2M 合理；未设 deadline 的抽奖仅手动开奖符合 P1-10"开关兜底"意图。
- `verifyPrizeByCode`：权限=创建者或 `SecurityUtils.isAdmin()`，6 位数字格式校验、存量无码拒绝（引导中奖者先查看触发懒生成）、码精确比对、`prize_claimed 0/NULL→1` CAS 防重复核销（兼容存量 NULL 语义）。
- `getMyResult` 仅本人可见核销码；存量懒生成带 `isNull` 守卫 + affected=0 并发重读，无脏写；`getWinners` 创建者/管理员可见但不回传核销码（防名单泄露码）。
- `uploadEvidence` 校验链完整：type 白名单（DTO 双重 @Pattern）→ https + ≤512 → 仅本单骑手（发布者/陌生人拒绝）→ 状态白名单 ACCEPTED/FINISHED（PAID/PENDING/APPEALING/CANCELLED 拒绝）→ 带状态条件 CAS 防校验后竞态；confirmFinish 不强制送达凭证与 pm-social-errand.md P2-1"可选 evidenceImg"设计意图一致（未强加，正确）。
- 凭证照片可见性：`ErrandController.maskSensitiveFields` 在 `/list` 与 `/{id}` 对非双方置空 `pickupPhotoUrl/deliverPhotoUrl`（与 orderContact/orderPayNumber 同策略）；`/my` 本身即本人订单；测试覆盖双方/非双方两向。
- 模板库租户可见性 SQL 正确：平台管理员（schoolId null/≤0）不过滤，学校管理员 `(school_id=本校 OR school_id=0 OR is_official=1 OR creator=本人)` or-链加括号；`getTemplate` 不可见即 NOT_FOUND 不泄露存在性；删除仅创建者/平台管理员，越权跨校先行 NOT_FOUND；`actorId` 与既有 PageBuilderController 同约定（principal→userId→"admin"）。
- `validateSchema` 与页面保存确为同源：`PageTemplateService.validateSchema` → `canonicalSchema`（saveDraft 同一入口），500KB 双重校验/≤100 块/类型白名单/id 唯一/深度≤8/URL 协议白名单（javascript:/vbscript:/data:/file:/`//` 拒绝，actionUrl 走域白名单）。
- `preview-schema` 三级回退正确：draft（校验 draft.templateId 归属防越权）→ published → legacy（页面列，revisionId=null）；`getPageById` 跨校 403 / 不存在 404 语义分明；`@PreAuthorize("hasRole('ADMIN')")` 与限流齐备。
- V40/U40：information_schema 列守卫 + PREPARE/EXECUTE 幂等正确（bbs_errand_order 含 finish_time 自 V1:289，AFTER 锚点安全）；U40 仅删本迁移两列；实体/DTO 长度与列宽 512 对齐。
- 版本链 V1~V41 连续无断号，U39/U40/U41 回滚齐备且幂等（U41 全表 DROP 幂等、注释披露数据丢失）；`check-migration-consistency`（41 migrations, latest V41）与 `check-api-route-sync`（197 前端端点/506 后端端点，0 断链）实跑通过。
- 测试覆盖扎实：LotteryAutoDrawVerifyTest（17 用例：CAS/幂等/权限/格式/并发核销冲突）、ErrandEvidenceAndBidirectionalRateTest + ErrandEvidenceControllerTest（权限/白名单/CAS/双向并存）、PageTemplateLibraryServiceImplTest + PageTemplatePreviewSchemaTest、OperationControllerTest（编辑/未登录）；mini 端 lottery/operation/errand/evidence 契约与后端路由一致。

## 统计

| P0 | P1 | P2 | P3 | 合计 |
|----|----|----|----|------|
| 1（V7-R1-1） | 2（V7-R1-2、3） | 3（V7-R1-4、5、6） | 2（V7-R1-7、8） | 8 |

- 必须修复后方可发布：V7-R1-1（V39 迁移干净库必失败，阻塞部署）、V7-R1-3（自动开奖卡死）；V7-R1-2 需一次真实 MySQL 探针定谳后修复（若证伪请在本文件回注）。
- 审查人：V7 终审（R1-backend）；日期：2026-09-10；方法：逐 hunk 静态审查 + 官方文档/依赖源码取证 + 门禁脚本实跑（只读，未修改任何业务文件）。
