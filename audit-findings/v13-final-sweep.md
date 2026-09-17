# V13 终审报告 — V39~V53 全部新增迁移与功能最终清查（2026-09-16）

- 审查范围：`git log c00cfbb..HEAD`（15 commits，工作树干净、无未提交改动）；`db/migration/V39~V53`（15 迁移 + U39~U53 回滚）及对应功能代码。
- 审查方式：只读复核 + 实跑哨兵测试与仓库门禁脚本。
- 结论先行：**14/15 项通过，1 项问题（登记簿/文档漂移，非代码缺陷）；无任何阻断发布的功能性或迁移链缺陷。**

---

## 1.【迁移链完整性】— 通过

- V1~V53 版本号连续无断号。`node scripts/check-migration-consistency.mjs` 实跑输出：`Migration consistency check passed: 53 migrations, latest V53`。
- V39~V53 共 15 个迁移全部有对应 U39~U53 回滚。U14~U27、U33 缺失为**历史既有状态**，已在 `docs/operations/DATABASE-MIGRATIONS.md` 第 83 行明确登记（门禁只强制最新版有回滚，V53→U53 满足）。
- 守卫风格一致：ALTER 类（V39/V40/V45/V46/V48/V49/V50/V53）全部 `information_schema` 探测 + PREPARE/EXECUTE；CREATE TABLE 类（V41/V42/V43/V44/V47/V51/V52）全部 `IF NOT EXISTS`。PREPARE/EXECUTE/DEALLOCATE 三段逐文件配对核验：V39=13/13/13、V40=2、V45=1、V46=1、V48=1、V49=1、V50=3、V53=1，**零悬空**。
- nit-1（风格）：U45/U46 用 `@col_exists = 1` 判等，U39/U40/U48~U53 用 `> 0`——语义等价（单列 COUNT 只可能 0/1），风格不统一，无功能影响。
- nit-2（记录）：V39 头注声明自身"ADD 一律不带 AFTER"，V40 使用了 AFTER 子句（`finish_time`/`pickup_photo_url`）——属 V40 自身口径选择，已核实 `bbs_errand_order` 基线含 `finish_time`、`pickup_photo_url` 由同脚本①先行创建，顺序执行安全。

## 2.【实体↔DDL 全量对齐哨兵】— 通过（实跑）

实跑 `mvn test -Dtest='V42EntityTableBaselineTest,V39LotteryVerifyCodeMigrationTest,V41PageBuilderTemplateMigrationTest'`：

| 测试 | 结果 |
|---|---|
| V42EntityTableBaselineTest | Tests run: 7, Failures: 0, Errors: 0 |
| V39LotteryVerifyCodeMigrationTest | Tests run: 6, Failures: 0, Errors: 0 |
| V41PageBuilderTemplateMigrationTest | Tests run: 3, Failures: 0, Errors: 0 |

哨兵逻辑（`server/feige-web/src/test/java/com/feige/web/migration/V42EntityTableBaselineTest.java`）做四层防漂移：① 全库 @TableName × 全部 DDL 路径（Flyway V* + sharding + docker init）差集 ⊆ 35 项死代码白名单；② V42 恰 26 表、全 IF NOT EXISTS、全含 PK；③ 逐实体 @TableId/@TableField 列核对（`offerState` 由 V45 专测覆盖）；④ U42 无可执行 DDL。新增实体（Feedback/SecondhandWant/PageBuilderTemplate/CommentLike/VoteResult/CollectFolder/PlateModerator）全部有 DDL 出处且不在白名单——哨兵通过即证明 V42/V52 覆盖其全部声明列。

## 3.【V39 抽奖核销码】— 通过

- 11 列守卫补齐完整：实体声明缺失 9 列（content_id/school_id/is_winner/prize_id/prize_level/prize_claimed/participate_time/win_time/deleted）+ verify_code CHAR(6) + claimed_time DATETIME，逐列 information_schema 守卫，与 `LotteryParticipant.java` 14 个映射列全量对齐（V13 建 4 列 + V39 补 10 列）。
- 旧版非唯一 `idx_lottery_participant_verify_code` 守卫删除后才建 `uk_lottery_participant_verify_code(lottery_id, verify_code)`；MySQL 唯一索引多 NULL 语义在头注正确说明（存量/未中奖行不受影响）。
- 代码侧闭环：SecureRandom 6 位码（`LotteryServiceImpl.java:52`）、`writeVerifyCodeWithRetry`（:303/:545，撞码换码重试）、存量无码记录查询懒生成回填（:545）、核销 CAS prize_claimed 0→1。
- U39：双索引守卫 DROP + 11 列守卫 DROP，幂等，且注明须与代码配套回滚。

## 4.【V40 跑腿凭证】— 通过

- `pickup_photo_url`/`deliver_photo_url` 均 VARCHAR(512)，与 `ErrandOrder.java:118/:122` @TableField 完全一致；守卫式 ADD，U40 守卫式 DROP。
- 服务层约束（仅骑手本人、https、≤512、订单终结态 CAS 防改写）按头注落地；详情对非双方脱敏复用既有 F1 机制。

## 5.【V41 云端模板】— 通过

- `schema_json` MEDIUMTEXT NOT NULL，规避 MySQL 保留字 `SCHEMA`（V7-R1-2）；实体 `PageBuilderTemplate.schema` 经 `@TableField("schema_json")` 映射，Java 属性名保持 API 契约不变。11 列与实体逐一对齐（id AUTO/name/description/schema_json/thumb_url/creator_id/school_id/is_official/create_time/update_time/deleted）。
- 独立成表不污染 `bbs_page_template` 页面本体；schema 入库前经 canonicalSchema 校验（≤500KB/≤100 块/URL 安全）。U41 整表 DROP（模板可再生资产，合理）。

## 6.【V42 基线】— 通过

- 26 张表 CREATE TABLE IF NOT EXISTS 全部含 PK；抽 5 张细核逐列一致：
  - `bbs_inform`：camelCase 14 列（informId PK + 13）↔ `Inform.java` 全量一致；
  - `bbs_vote`：9 列 ↔ `Vote.java` 一致；
  - `task_order`：22 列 ↔ `TaskOrder.java` 22 个注解一致；
  - `bbs_second_hand_chat`：11 列 ↔ `SecondHandChat.java`（第 12 列 offerState 由 V45 补、哨兵 skip 断言 + V45 专测覆盖）；
  - `sign_up_activity`：17 列 ↔ `SignUpActivity.java` 一致（current_count 由原生 SQL 计数，头注注明）。
- `uk_invite_participant_lottery_user`（Bug#77 并发兜底前提）等关键索引在位；与 V38/V39/V13 协同边界在头注与哨兵清单双向锁定。
- nit-3：V42 头注"已知残留"描述的 IGNORE_TABLES 漂移已被后续 C-8-TENANT 批次修复（`MybatisPlusConfig.java` 现含 camelCase 租户列解析子类 + `bbs_second_hand_chat`/`bbs_subscription_count`/`bbs_vote`/`bbs_secondhand_want`/`bbs_feedback` 入 IGNORE_TABLES，`bbs_secondhand_chat` 错误表名已清除）——头注为历史快照未回填，易误导，建议下批顺手更新（KNOWN-ISSUES C-8-TENANT 行已是"已修"，与代码一致）。

## 7.【V43 二手想要】— 通过

- 表结构 4 列 + `uk_secondhand_want_user_item(user_id,item_id)` + item 查询索引，与 `SecondhandWant.java`（ASSIGN_ID）一致；U43 DROP。
- 调用链：`SecondhandController:355` POST `/{id}/want` → `SecondhandServiceImpl.wantItem:1248`：登录校验 → 商品存在 → 非本人 → 在售(orderState=0) → selectOne 查重 → INSERT，`DuplicateKeyException` 并发幂等收敛 → selectCount 返回。
- 语义区分清晰：与收藏（`bbs_secondhand_favorite`，V34）、浏览历史（V34）分表，实体头注显式声明"购买意向与收藏是两种独立行为"。

## 8.【V44 反馈】— 通过

- 表结构与 `Feedback.java` 10 列一致（type/content/contact/status/reply 单词列名走默认映射，无歧义）；无 deleted 列且实体无 @TableLogic，自洽。
- 状态机：`FeedbackServiceImpl` `STATUSES = {pending,processing,resolved,closed}` 白名单校验，`TYPES` 白名单 fallback "other"；content≤500、contact 截 50；**listMine 的 select 显式排除 contact/reply 之外还排除 contact——contact 仅 admin 列表可见**（隐私口径正确）。
- Controller：submit 限流 5/300s；admin 端点 `@PreAuthorize("hasRole('ADMIN')")` + 校级 scope（isSuperAdmin 跨校）+ 回复写 OperationRecord 审计 + 事务提交后通知（notifyAfterCommit）。

## 9.【V45 出价幂等】— 通过

- 幂等键粒度：**单条出价消息级**（chatId）而非会话级，正确——`offerState TINYINT NOT NULL DEFAULT 0`，与 readState/state 语义隔离（头注显式声明）。
- 协同：`acceptOfferAndUpdatePrice`（`SecondhandChatServiceImpl:195`）先做金额三重校验 + 卖家身份 + messageType=2 + 消息内 itemId/price 与请求一致（防伪造），再 `offerState 0→1` CAS claim；claim=0 且已 accepted → 幂等返回；其他并发 → CONCURRENT_UPDATE_FAILED。改价走 updatePrice 的 orderState=0 CAS，与购买/下架互斥。买家副本行镜像同一状态（双副本会话视图一致）。
- U45 守卫 DROP；实体 `SecondHandChat.java:48` 对齐。

## 10.【V46 语言偏好】— 通过

- `bbs_user.locale VARCHAR(10) DEFAULT 'zh-CN'`；AFTER `homepageView` 已核实 V1 基线 :24 存在该列，全新库不炸。
- 写路径：POST `/v1/user/locale`（UserController:83）白名单 `{zh-CN,zh-TW,en-US,ja-JP}` + 限流 10/60s + updateById。
- 读路径：`UserServiceImpl:438` getPublicUserInfo 透出 locale（非敏感，跨设备恢复）。
- 小程序衔接：`packages/i18n/src/index.ts:215` 语言切换时 POST `/v1/user/locale`（自带 token/baseUrl 组装、5s 超时、静默降级），两端共享包设计不反向依赖应用层。

## 11.【V47~V49】— 通过

- V47 收藏夹：50 文件夹/500 条防滥用上限、同名查重、`requireOwned` 归属校验（防越权）、删除级联清 item；`uk_collect_folder_item(folder_id,content_id)` 去重；user_id 冗余列加速归属校验（头注注明）。
- V48 信用分：DEFAULT 80/MAX 120 clamp；调整源接线完整——举报成立 -10（`InformController:141` report_confirmed）、AI 驳回 -15（`AIContentModerationService:107` ai_rejected）、`postPolicy` 接线发帖路径（`ContentServiceImpl:193`：<50 先审后发、<20 禁发）；调整全部落 INFO/ERROR 日志带 reason。
- V49 官方身份：`PUT /v1/admin/user/{userId}/official` 仅 ADMIN + 限流 20/60s + 操作审计日志；公开资料透出（`UserServiceImpl:437`）与 admin 用户列表列（:539）。AFTER `creditScore` 依赖 V48 先行，Flyway 顺序保证。
- V47/V49 变更与 `check-api-route-sync`（207 FE / 538 BE，0 断链）和 `check-api-types`（511 文件泛型全过）门禁交叉验证通过。

## 12.【V50 唯一索引】— 通过

- 顺序正确：先自联去重（update_time/id 保留最新，V30 同款）→ 再建唯一索引 → 守卫删除被 `uk_ratinglike_rating_user(rating_id,user_id)` 最左前缀完全覆盖的旧 `idx_rating_user` → like_count 按事实源一次性对账（仅更新不一致行）。全部 DDL 守卫 + PREPARE/EXECUTE。
- 代码侧兜底转活：`RatingServiceImpl:194/:293/:354` 三处 `catch(DuplicateKeyException)` 幂等成功返回，Redis SETNX 保留第一道防线；"删评重评需改 (object_id,user_id,deleted)"的前瞻风险在头注 + KNOWN-ISSUES DIMC-06 双登记。
- U50 仅回滚索引结构并守卫恢复 `idx_rating_user`；去重/对账不可逆项显式声明。

## 13.【V51~V53】— 通过

- V51 版主：`uk_plate_moderator(plate_id,user_id)`；`PlateModeratorService.isModerator` = 创建者 OR 任命命中，任命表依赖 `@Autowired(required=false)` 无表降级（try-catch 仅创建者判定）；appoint 五重校验（板块存在/用户存在/未封禁/非创建者/未重复）；removeModerator affected=0 → NOT_FOUND；`AdminPlateModeratorController` 类级 `@PreAuthorize("hasRole('ADMIN')")` + 双端点限流。同批 bf14e35 自建板块审核流（plateState=2 服务端覆盖防伪造）无 DDL 变更，不引入冲突。
- V52 DIMC 修复：`bbs_comment_like`/`bbs_voteresult` 与实体 @TableName（`CommentLike.java:18`/`VoteResult.java:23`）精确一致；uk(comment_id,user_id)、uk(vote_id,user_id) 幂等；代码侧 CommentServiceImpl.likeComment INSERT→DuplicateKey 幂等→聚合列 +1（先插行后计数，防虚增）、VoteServiceImpl.vote INSERT + 单选跨选项 DB 守卫（content_id 冗余列）；Redis 降级为加速层，miss 批量回源重建（:251/:78）。**对账 SQL 置于注释块并加"必须先完成 Redis 存量回填"运维警示——防止把存活计数清零，处理正确。**
- V53 DIMC-05：`idx_state_deadline(state,deadline)` 等值列在前+范围列在后，列序正确；`autoCloseExpiredActivities`（`SignUpServiceImpl:346`）CAS 批量 UPDATE + LIMIT 100 有界 + deadline NULL 不参与（语义边界声明）；`SignUpScheduledTasks:35` @Scheduled 5 分钟 + `@SchedulerLock(lockAtMostFor="PT6M")` 多实例互斥；手动关闭 closeActivity CAS + CONFLICT。索引缺失不阻断功能（可先/后于代码发布），U53 守卫 DROP。

## 14.【跨迁移冲突】— 通过

对 V39~V53 全部 ALTER ADD COLUMN / ADD INDEX / CREATE TABLE 做程序化提取比对：

- **同表同列零重复**：`bbs_user` 三列分属 V46(locale)/V48(creditScore)/V49(isOfficial)；`bbs_second_hand_chat` 为 V42 建表 + V45 补列的协同对（哨兵 skip 机制锁定）；`bbs_errand_order`、`bbs_lottery_participant` 各列在 V39~V53 内仅出现一次。
- **索引名零冲突**：`uk_lottery_participant_verify_code`(V39)、`uk_secondhand_want_user_item`(V43)、`uk_collect_folder_item`(V47)、`uk_ratinglike_rating_user`/`uk_user_rating_object_user`(V50)、`uk_plate_moderator`(V51)、`uk_comment_like_comment_user`/`uk_voteresult_vote_user`(V52)、`idx_state_deadline`(V53) 各归其表；V42 建 `idx_rating_user` → V50 删 + 建 uk → U50 可完整还原，闭环。
- V42/V43/V44/V47/V51/V52 新表名与既有表无重名；V52 两表未与 V42 白名单死代码表冲突。

## 15.【注册表状态】— 问题（登记簿漂移，非代码缺陷）

`docs/operations/KNOWN-ISSUES-AND-OPS.md` 逐行与代码比对：

- 一致项：C-8 已根治（V42）、C-8-TENANT 已修（与 MybatisPlusConfig 现状吻合）、V4-R1-4 已修（V45 offerState）、V7-R1-7 已修（V39 唯一索引）、DIMC-06/07/08 已修（V50 批次，:240~:242 与 :263 changelog 呼应）、DIMC-03 未修（需产品定义；代码核实 `deleteAccount` 无在途单/在售商品清算逻辑，确未落地）、:267（V45 议价幂等）与 :271（V46 locale）快照行均与代码一致。
- **问题-1（登记簿漂移）**：DIMC-01/02/04/05 四行（:235/:236/:238/:239）仍标 **未修**，但 commit 33d5f3f 已全修复并有代码实证——DIMC-01（CommentServiceImpl bbs_comment_like 事实源 + 幂等）、DIMC-02（:211/:307/:325/:383 帖子可见性前置校验）、DIMC-04（VoteServiceImpl bbs_voteresult 明细落库）、DIMC-05（autoCloseExpiredActivities + 手动关闭端点）；且全文 **0 处提及 V52/V53**，无对应 changelog 行。修复是真实的，登记簿没跟上。
- **问题-2（文档漂移，同根因）**：`docs/operations/DATABASE-MIGRATIONS.md` 头注/清单/回滚清单/演练步骤四处均停在 **V1~V51 / U28~U42**（:3/:25/:83/:135/:147），未收录 V52/V53 与 U43~U53；该文档自身要求"新增迁移后请同步更新本文清单"。

---

## nit 清单（不阻断）

| # | 位置 | 内容 |
|---|---|---|
| nit-1 | U45/U46 | `= 1` vs 其余 U 脚本 `> 0` 判等风格不统一（语义等价） |
| nit-2 | V40 | 使用 AFTER 子句，与 V39"不带 AFTER"口径不同（已核实依赖列必然先行存在，安全） |
| nit-3 | V42 头注 | "已知残留 IGNORE_TABLES 漂移"已被 C-8-TENANT 批次修复，头注未回填 |
| nit-4 | LotteryParticipant.java:51/:56 注释、LotteryServiceImpl.java:51/:222/:222 | 核销码标注 "V41"，实际迁移为 V39（注释版本号笔误） |

## 统计

- 核验清单 15 项：**通过 14 项 / 问题 1 项**（第 15 项注册表状态：DIMC-01/02/04/05 状态标注 + 两份文档未收录 V52~V53，均为文档漂移，代码与迁移本身正确）。
- 迁移 15 个（V39~V53）+ 回滚 15 个（U39~U53）全部复核；实体↔DDL 抽样 5+7 张全一致；哨兵测试实跑 16/16 通过；门禁 4 项（migration-consistency / api-route-sync / api-types / pii-masking）实跑全过。
- 发现问题 2（登记簿/文档漂移）、nit 4；**P0/P1 代码缺陷 0**。
- 建议收尾（一批文档改动即可）：① KNOWN-ISSUES DIMC-01/02/04/05 改"已修"并补 V52/V53 changelog 行；② DATABASE-MIGRATIONS.md 增补 V52/V53 行 + 回滚清单改为 U28~U53；③ 顺手清 nit-3/nit-4 注释。
