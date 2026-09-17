# V6-R1 迁移专项交叉复审报告（第六轮 · Flyway 原地改写 + V38）

- 复审对象：`git diff 08313ff..HEAD -- server/feige-web/src/main/resources/db/migration/`（commit 9a4a04d）
- 实际改动范围：15 个原地改写文件 = V3/V4/V5/V7/V8/V9/V10/V11/V13/V14/V16/V19/V24/V29/V31（任务书写的 "V7~V14" 中 **V12 未被改写也不需改写**——其只含 `CREATE TABLE IF NOT EXISTS`，本就 MySQL 兼容）；另有 V20 仅 6 行注释修正；新增 V38/U38。
- 真实 DDL 基线：V1__baseline.sql（全量阅读）+ V13/V14/V20/V22/V23/V32 的 CREATE TABLE + docker/mysql/init/01~07。
- 方法：逐行读 diff → 每条 ALTER/索引对照"该表最终形态"核对列存在性 → 模拟空库 V1→V38 顺序执行 → 遗留库 checksum 路径 → V38/U38 逐条 → 门禁脚本反例推演 → docker init 双路径对比。

---

## 发现

### V6-R1-1 [P0] 全新空库 Flyway 链在 V6 必失败——上轮"全新安装必失败已修复"的声明不成立

V6__course_rating_and_popup_indexes.sql（**不在上轮改写范围**）是全链仅存的两条裸 DDL，引用的表在 V1~V38 与 docker/mysql/init 全部路径中均无 CREATE TABLE（已 grep 证实 0 命中）：

```sql
-- V6 第 7 行：bbs_ratinglike 无任何建表迁移（RatingLike.java @TableName("bbs_ratinglike")）
ALTER TABLE bbs_ratinglike ADD COLUMN is_dislike TINYINT DEFAULT 0 ...;
-- V6 第 10 行：bbs_popupnoremind 同样无任何建表迁移
CREATE INDEX idx_popupnoremind_user_type_school ON bbs_popupnoremind(user_id, popup_type, school_id);
```

矛盾点：上轮把 V4 对 `bbs_popupnoremind` 的 ALTER 做了"表不存在则跳过"守卫（注释自述 C-8 遗留表），却把硬引用该表的 V6 留在链上——空库执行到 V6 直接报 `Table ... doesn't exist`，Flyway 中止。失败点只是从 V3 后移到了 V6，"修复全新安装"的目标未达成。docs/operations/DATABASE-MIGRATIONS.md 变更记录声称"原 MariaDB 专属语法在 MySQL 8.4 全新安装必失败——已全部原地改写"，与事实不符。

修复建议（三选一）：① V6 前置补两表基线 CREATE TABLE（对齐 RatingLike.java / PopupNoRemind.java，V38 同款快照模式，最彻底，顺带消 C-8 盲区）；② 或 V6 两条语句改 information_schema 表守卫跳过；③ 或将 V6 语义并入带守卫的更高版本并废弃 V6（需 Flyway 环境清理，成本最高）。同时修正 DATABASE-MIGRATIONS.md 的"已修复"表述。

### V6-R1-2 [P1] 16 个存量 U 回滚脚本仍是 MariaDB `IF EXISTS` 语法，MySQL 8.4 上回滚演练必失败

`rollback/U2~U13、U28~U32`（16 个文件）大量使用 `ALTER TABLE ... DROP COLUMN IF EXISTS` / `DROP INDEX IF EXISTS ... ON ...`（如 U5 第 4~5 行、U3 第 5~20 行、U31 第 9~15 行），这些是 MariaDB 专有语法，MySQL 8.4 不支持。上轮把 V 文件全部改写为守卫模式并新增了守卫风格的 U38，却未同步治理配套 U 脚本；docs/operations/RELEASE-AND-ROLLBACK.md 第 5 节明确要求"最新 U 脚本在测试库演练一次"，演练将直接报语法错误。`check-migration-consistency.mjs` 只检查 U 文件存在性，不查语法，门禁无法发现。建议按 U38 守卫模式批量改写，或在 RELEASE 文档标注"U1~U13/U28~U32 需人工改写后方可执行"。

### V6-R1-3 [P2] V4 注释谎称"由 V38 兜底补建"lottery 唯一索引，V38 并无该语句

V4 第 11 行注释与第 64 行 skip 消息称 `bbs_lottery_participant` 缺表时"由 V38 兜底补建"，但 V38 无任何 lottery 语句（grep 0 命中）。功能上无实际缺口——空库路径由 V13 第 118 行内联 `UNIQUE KEY uk_lottery_participant` 覆盖，存量库"表存在无索引"分支由 V4 自身 ADD UNIQUE 覆盖——但注释失实会误导后续运维（有人会等 V38 兜底）。改注释即可。

### V6-R1-4 [P2] V38 基线表排序规则与 V25 统一化结果漂移（沿袭既有先例，风险为 JOIN 混排规则）

V25 已把既有表统一为 `utf8mb4_0900_ai_ci`，而 V38 新建 `bbs_remind`/`bbs_score_record` 用 `utf8mb4_unicode_ci`（第 46/60 行）。V31/V34/V35 新表同样如此，属沿袭既有模式而非本轮首创；但 `bbs_remind.userId` 与 `bbs_user.userId`（0900_ai_ci）跨规则 JOIN 有索引失效/`Illegal mix of collations` 风险。建议新表统一 0900_ai_ci，并把 V31~V38 六张后置表纳入 V25 类治理。

### V6-R1-5 [P2] V13 的 idx_user_phone_hash 与 V1 的 idx_phoneHash 同列重复

V1 第 43 行已有 `KEY idx_phoneHash (phoneHash)`，V13 第 52~59 行按索引名守卫后仍会新建 `idx_user_phone_hash (phoneHash)`——同列双索引，纯写放大。原文件即如此（按名幂等、非按列幂等），改写如实保留语义；建议删其一。

### V6-R1-6 [P2] bbs_comment.school_id 为死列（实体无映射），附带冗余索引

V3 补的 `school_id`（snake）+ `idx_comment_school_id` 在 Comment.java 中无任何 @TableField 映射（该实体只有 contentId 等），后续版本也未补 camelCase 列——列与索引当前无消费者。V3 标题语义如此、改写如实保留，不阻塞迁移，但属写放大与 schema 噪音，建议确认产品意图后删或改名。

### V6-R1-7 [P2] V38 两条基线表对"已存在但列名不符的遗留表"只做索引名守卫、无列守卫

V38 第 124~141 行 B-5 两条 ALTER 只探 `INDEX_NAME`，若某遗留库手工建的 `bbs_remind` 列名不同（该表 V1~V37 无 DDL，无法排除），ALTER 报 `Unknown column` 中断迁移链。V38 文件头"说明 2"已自认此残留归 C-8 治理，属已登记的接受风险；若要闭环可给 ALTER 外再包一层列存在性守卫。

### V6-R1-8 [P2] repair 指引存在但未写明"repair 只重算 checksum、不重跑已应用迁移"

docs/operations/DATABASE-MIGRATIONS.md §3.1 与变更记录均已写"已有环境应用该改动需先 `flyway:repair` 重算 checksum"，RELEASE-AND-ROLLBACK.md 故障表也有 repair 条目——指引本身合格。但未向操作者说明 repair 的语义边界（对已 success 的行只重算 checksum/description/位置、不会重新执行 SQL；对 failed 行清除失败标记）——本轮恰好依赖"改写后语义等价、repair 后不会二次执行"这一前提，建议补一句，并把"repair 后空库 dry-run 一次"写入上线清单。

---

## 核验通过项（逐条对照真实 DDL，正确项一行带过）

- **【语法】15 个改写文件 0 条可执行 MariaDB 语法残留**（全目录 grep 仅命中注释）；PREPARE/EXECUTE 拼接串引号转义全部正确（含 V11 `= ''''` 空串字面量）；PREPARE:DEALLOCATE 逐文件 1:1 配对（V3=28、V4=19、V5/V7=3、V8=2、V9=6、V10=8、V11=10、V13=13、V14/V20=2、V16=1、V19=7、V24=6、V29=3、V31=11、V38=17、U38=16）。
- **【列引用】全部通过**：V3 五张无守卫表均由 V1 建表、`contentId/schoolId` 驼峰列名修正正确（原 `content_id/ct.school_id` 在任何环境都不存在，确为真 bug 修复）；V5 `uk_focus_uid_tid`；V7 `orderType(V1 已有→跳过)/idx_secondhand_publisher_state/uk_party_user(带去重退化)`；V8；V9；V10 八条索引列全部在 V1；V11 锚点 `create_time` 与四条 legacy 列守卫；V13 `appSecret AFTER appId`、`schoolName` 锚点、**bbs_plate 锚点动态选择（plateName→name）修复了原文件空库必挂的真 bug**、`bbs_exchange_item.name`（V4 第 92 行证实）；V14 `AFTER contentUrl`（V1 有）；V16 `escrow_state`（V1 有）；V19 保留 8 条索引列均在 V1，删除的 4 条经证实全部无效（`bbs_chat.isRead` 不存在、`bbs_remind` 实际列 userId/state 见 Remind.java、`bbs_collect` 全库 0 引用、`bbs_like_record` 实为 snake_case 且 uk 前缀覆盖）；V24 `isSolved(V23)/reaction_type(V23)/bbs_badge(V22)/bbs_topic(V23)` 均先于本迁移。
- **【顺序模拟 V1→V38】除 V6-R1-1 外全部通过**：V20 先于 V29 建 `bbs_page_template`（V29 的 INSERT/UPDATE 因此安全）；V13 先于 V31（couple 表/锚点/uk_seven_day_user 存在，V31 拆分后 MODIFY→DROP(守卫)→ADD 顺序正确且幂等）；V32 先于 V38（`bbs_signupinfo.userId + create_time` 与 B-10 列序一致）；V37 先于 V38 且索引名无冲突；V4→V13 的 lottery uk 覆盖闭环（见 V6-R1-3 注释失实但功能无缺口）。
- **【存量库 checksum 路径】** 改写必然导致旧库 validate 失败，docs 已给出 `flyway:repair` 指引（语义细节欠缺见 V6-R1-8）；对曾被旧语法阻断的库，repair 同时清 failed 标记，路径成立。
- **【V38 十五条物理索引】**（B-1~B-12 共 12 个查询场景、15 条索引，B-5×2/B-8×3）表名/列名/列序全部与最终形态一致；守卫变量拼写统一；B-2 的两条去重 DROP 以 4 列索引建成为前提，守卫正确。
- **【U38】** 15 条 DROP + 1 条恢复 V10 `idx_comment_content_main` 全覆盖、逐条幂等；不删两张基线表（防数据丢失）正确；不恢复遗留 `idx_comment_contentId_isMain` 可接受（同列功能已由恢复的 3 列索引覆盖）。
- **【V38 基线表 vs 实体】** `bbs_remind` 9 列与 Remind.java、`bbs_score_record` 8 列与 ScoreRecord.java 逐列逐类型一致（含 @TableId ASSIGN_UUID/AUTO）。
- **【门禁脚本】** check-migration-consistency.mjs 新断言 `ADD COLUMN \`<col>\`` 匹配 V31 动态串（batch_num/boy_user_id/girl_user_id 全命中）；反例推演：回退为 `ADD COLUMN IF NOT EXISTS` 时不匹配→仍会 fail，"最新版无回滚""版本断号/重复版本"两类检查逻辑未动、依然有效；实测 `node scripts/check-migration-consistency.mjs` = passed（38 migrations, latest V38）。
- **【docker init 双路径】本轮零新增漂移**：init/03 与 V20 的 page_template 等价（uk 差异由 V27 双路径收敛）；init/02 的 phoneHash VARCHAR(64) vs Flyway 128 为既有且 Compose 路径下 init 先于建表、实为死代码；V38 两表/15 索引仅走 Flyway 权威路径，符合 docs 约定。
- **【V19 语义收窄】** 删除 4 条无效语句属超出"纯语法改写"的语义变更，但逐条证实被删语句引用的列/表不存在，删除正确且有内联说明。

---

## 统计

| 级别 | 数量 | 编号 |
|---|---|---|
| P0 | 1 | V6-R1-1 |
| P1 | 1 | V6-R1-2 |
| P2 | 6 | V6-R1-3 ~ V6-R1-8 |
| 通过项 | 11 组 | 见上节 |

结论：15 个文件的语法改写与 V38/U38 本体质量过硬（语法/列引用/顺序/幂等/实体对齐/双路径均核验通过，且顺带修复了 V3 回填列名、V13 板块锚点两个真 bug）；但"全新安装可跑通"的总目标被 **V6 两条裸 DDL（P0）** 击穿，配套 U 脚本的 MariaDB 语法（P1）使回滚路径在目标平台不可用——两处均需在上轮"已修复"声明范围内补齐。
