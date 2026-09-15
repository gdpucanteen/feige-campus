# V8-R1 — 第七轮终审修复复审报告（租户拦截器 / V42 基线 / V39 前置列 / 开奖回滚 / updateCourse）

- 复审对象: `git diff 7d6d10a..HEAD -- server/`（HEAD = 7e6108a，V39 前置列补齐 / schema_json 改名 / 开奖事务回滚 / 核销码唯一索引 / updateCourse 语义 / SchoolTenantLineInterceptor / V42 基线 26 表）
- 复审方法（源码级）:
  - MP 真实源码取自本地 `.m2`：`com/baomidou/mybatis-plus-jsqlparser/3.5.12`（`TenantLineInnerInterceptor` / `BaseMultiTableInnerInterceptor` / `TenantLineHandler`）与 `mybatis-plus-core-3.5.12`，`javap -c -p` 逐方法反汇编比对（3.5.12 无 sources jar；TenantLineInnerInterceptor 自 3.5.4+ 位于 jsqlparser 分包，本地 `.m2` 证实）。
  - 迁移 DDL 与实体逐列人工核对；真实业务 SQL 按拦截器路径逐条推演。
- 基线声明: 复审以 **HEAD(7e6108a)** 为准。工作树存在大量未提交在途改动（未跟踪 V43~V46 迁移、`MybatisPlusConfig`/`SecondHandChat`/`V42EntityTableBaselineTest` 等修改），已逐文件确认不影响 HEAD 结论（见 V8-R1-8）。

---

## 发现项

### V8-R1-1 [P1] bbs_page_builder_template 的"全局(school_id=0)+本校"合并可见性与租户注入冲突——学校管理员永远看不到平台全局/官方模板

- 位置: `server/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java`（IGNORE_TABLES，HEAD 版无 `bbs_page_builder_template`）；`server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/PageTemplateLibraryServiceImpl.java:111-120`；`V41__page_builder_template_library.sql`（school_id INT NOT NULL DEFAULT 0，0=平台全局）。
- 机理: `addVisibilityScope` 手工构造 `(school_id = ? OR school_id = 0 OR is_official = 1 [OR creator_id = ?])`，注释明言"学校管理员可见 官方 + 全局 + 本校 + 本人创建"。该表**不在 IGNORE_TABLES** 且物理列恰为 `school_id`，`SchoolTenantLineInterceptor` 对其全部 SELECT 追加 `AND school_id = <本校>`（`andExpression` → `(OR 表达式) AND school_id = ?`）→ `school_id = 0` 与 `is_official=1`（官方模板 school_id=0）分支恒不命中；`getTemplate`/`deleteTemplate` 走 `selectById` 同样被注入 → 学校管理员视角全局/官方模板 404。
- 定性: 与 R07-BUG-2 将 `bbs_announcement`/`bbs_adv` 加入忽略清单是**完全同型**的问题（"Service 层手动实现本校+全局合并过滤，TenantLine 注入使 OR school_id=0 分支失效"），V41 新表引入时遗漏同类判定；C-8-TENANT 修复批次（bbs_inform 三表 / bbs_second_hand_chat）也未覆盖它。fail-closed（过收窄，非越权泄漏），但"官方模板跨校可见"（V41 迁移头注与 DATABASE-MIGRATIONS.md V41 行均如此宣称）对学校管理员为假。
- 建议: 将 `bbs_page_builder_template` 加入 IGNORE_TABLES（可见性已由 service 层 `addVisibilityScope`/`isVisible` 完整承担），并在 `MybatisPlusConfigCoverageTest` 补断言；或改用 `school_id IN (0, ?)` 语义的租户 Handler 白名单。同步修正 V42 头注"已知残留"清单（见 V8-R1-4）。

### V8-R1-2 [P2] LotteryParticipant 主键类型实体↔DDL 失配: String + ASSIGN_UUID vs V13 `BIGINT AUTO_INCREMENT`——靠调用约定侥幸可用，属 C-8"实体↔DDL 对账"残留

- 位置: `server/feige-service/src/main/java/com/feige/service/domain/social/entity/LotteryParticipant.java:17`（`@TableId(value="id", type=IdType.ASSIGN_UUID) private String id`）vs `V13__*.sql:113`（`` `id` BIGINT PRIMARY KEY AUTO_INCREMENT ``）；V39/V42 均明确"bbs_lottery_participant 不在本迁移范围"（V42 头注第 11 行）。
- 现状可用的原因: 唯一插入方 `participate()`（LotteryServiceImpl:171）显式 `setId(IdUtils.generateOrderedId())`（纯数字雪花串，MySQL 严格模式可安全cast入 BIGINT）；查询/UPDATE 以数字串与 BIGINT 比较为常量转换，索引可用。当前无运行期故障。
- 风险: 任何未来插入未显式 setId 即触发 ASSIGN_UUID 自动填充 32 位十六进制串 → BIGINT 严格模式插入必失败（`Incorrect integer value`）；MyBatis-Plus 的 ASSIGN_UUID 语义与物理列类型矛盾，`V39LotteryVerifyCodeMigrationTest` 只守卫列名清单不校验类型，哨兵测试（V42EntityTableBaselineTest）也因该表不在 V42 范围而失明。
- 建议: 守卫式迁移将 `id` 改 VARCHAR(32)（存量数字串兼容）或实体改 `IdType.ASSIGN_ID`；至少在实体注释登记该契约。

### V8-R1-3 [P2] 旧版 V39/V41 已执行环境的升级路径不充分: `flyway:repair` 只重算 checksum，不会补跑新增的 9 列/`schema_json` 改名

- 位置: `V39__lottery_prize_verify_code.sql` 头注"已执行过旧版 V39 的环境……需 flyway:repair"；`docs/operations/DATABASE-MIGRATIONS.md` 行 248 同口径。
- 机理: 7d6d10a 版 V39 仅建 verify_code/claimed_time/普通索引；HEAD 版 V39 新增 9 个实体列。对**已执行旧版 V39** 的环境：repair 后 V39 不会重跑（repair 对 success 行只改元数据），9 列仍缺失 → 新代码开奖 CAS(`is_winner`)、核销 CAS(`prize_claimed`)、全列 SELECT 全部 Unknown column。V41 同理（旧环境已有 `schema` 列，实体读 `schema_json`，repair 不产生 RENAME）。
- 评估: 7d6d10a→HEAD 为内部迭代窗口，若有环境部署过 7d6d10a 则该窗口环境必坏。建议在 DATABASE-MIGRATIONS.md 补"7d6d10a 已部署环境需手工补列/改列名（或追加一次性补丁迁移）"的显式警示，消除"repair 即可"的误导。

### V8-R1-4 [P2] V42 头注"已知残留"段与同提交(7e6108a)的 MybatisPlusConfig 修复自相矛盾——注释级漂移误导后来者

- 位置: `V42__entity_table_baseline.sql:41-48` 与 `:446-448` 仍写"bbs_inform/bbs_activityowner/bbs_userschool camelCase 不在 IGNORE_TABLES……注入 school_id 会 Unknown column"、"IGNORE_TABLES 中 bbs_secondhand_chat 为错误表名未命中本表（已知残留）"；而**同一提交**的 `MybatisPlusConfig.java` 已新增 CAMEL_CASE_TENANT_TABLES 按表解析 + 修正为 `bbs_second_hand_chat`，`docs/operations/KNOWN-ISSUES-AND-OPS.md` C-8-TENANT 行亦已登记"已修"。
- 影响: 无运行期影响；但迁移头注是"当前运维事实"的载体（本项目文档纪律），三处表述（迁移头注=未修 / 登记簿=已修 / 代码=已修）两两矛盾。顺带: V42 头注列残留时也漏了真实的同类残留 `bbs_page_builder_template`（V8-R1-1）。
- 建议: 随 V8 批次一并修正 V42 头注（原地改写需 flyway:repair，与既有先例同口径）或以 V43 注释迁移勘误。

### V8-R1-5 [P2] 自动开奖"整批回滚"与 MQ 通知先行发送的边界: 批内后续单系统性失败会撤销已开奖活动，但中奖通知（含核销码）已发出——幻觉中奖

- 位置: `LotteryServiceImpl.autoDrawDueLotteries`（整批一个 @Transactional）→ `doDrawLottery` 尾部 `notifyWinners`（MQ send 非事务性，先行发出）。
- 时序: 活动A 开奖成功+通知已发 → 批内活动B 抛非 BusinessException → 整批回滚 → A 的 state=1/中奖标记/核销码全部撤销 → 下轮重扫 state=0 → 重摇（`Collections.shuffle(VERIFY_CODE_RANDOM)`）→ **中奖者集合可能不同** → 用户收到"中奖+核销码"通知后记录消失或换人。
- 缓解: 触发需批内后续单系统性异常（死锁/连接中断），概率低且系统性异常期本就异常；CAS 幂等保证不产生脏数据。属修复"半开奖状态被提交"（V7-R1-3）的已知代价，建议登记 KNOWN-ISSUES 观察项；可选优化为通知改事务提交后发送（TransactionSynchronization afterCommit）或 MQ 事务消息。

### V8-R1-6 [P2] 自动开奖扫描条件不排除"确定性失败单"——无当前实证死循环源，但缺隔离护栏（队头阻塞上限 = LIMIT 100）

- 位置: `LotteryServiceImpl:335-360`（`state=0 AND deadline<=now ORDER BY deadline LIMIT 100`）；catch 仅 `BusinessException`。
- 复审结论: **当前 doDrawLottery 全路径不存在可确定的非业务异常源**——人数不足/CAS 未抢锁均为 BusinessException（跳过且 state 已回退/未占用，下轮条件性重扫属既有语义）；`writeVerifyCodeWithRetry` 耗尽抛 `IllegalStateException` 需单抽奖内 5×5 连续撞码（10^6 码空间，概率天文级）；`notifyWinners` 逐条 try/catch 不上抛。故"每分钟空转回滚死循环"在现网代码上不成立。
- 残余风险: 若未来引入某单确定性 RuntimeException（脏数据 NPE 等），该单每分钟整批回滚一次，且因 `ORDER BY deadline ASC LIMIT 100` 固定窗口，≥100 个此类单将**永久饿死**窗口外活动（业务异常单也有同型队头占用，但既有语义已接受）。建议: 批内对单活动失败计次（Redis/表字段），超限移出扫描集并入人工处理，防患未然。

### V8-R1-7 [P2] updateCourse 的 CONFLICT 分支在当前事务语义下实际不可达；"不存在"错误码口径前后不一（既有）

- 位置: `CourseTableServiceImpl.updateCourse:79-120`。
- 推演: 方法无 `@Transactional` → getById / updateById / 重查 getById 各自独立语句级快照。updateById 0 行的两类原因: (a) 并发逻辑删除已提交 → 重查（deleted=0 过滤）必为 null → NOT_FOUND ✓；(b) 并发删除未提交 → updateById 阻塞至对方提交后 0 行，autocommit 重查读最新已提交 → null → NOT_FOUND ✓。故 `getById(courseId) != null → CONFLICT` 分支不可达（若未来方法被纳入外层事务，REPEATABLE READ 快照下该分支才会命中且语义正确）——作为防御性代码无害，建议注释标注其触发前提。另: 首次校验抛 `VALIDATION_ERROR("课程不存在")` 而并发分支抛 `NOT_FOUND`，同义不同码（首查分支为既有代码）。
- 核心语义正确: 修复目标（0 行不得假成功）达成，归属校验/白名单字段不变。

### V8-R1-8 [P2] 工作区在途漂移与复审基线分离（流程性登记，非 HEAD 缺陷）

- 事实: 工作树存在未跟踪 `V43__secondhand_want_relation/V44__feedback_workflow/V45__secondhand_offer_idempotency/V46__user_locale_preference`（+U43~U46）及 `MybatisPlusConfig`(+bbs_secondhand_want/+bbs_feedback)、`SecondHandChat`(+offerState)、`V42EntityTableBaselineTest` 等未提交修改；`docs/operations/DATABASE-MIGRATIONS.md:3` 头注已写"V1~V46"超前于 HEAD 的 V42。
- 核实: HEAD 的 `SecondHandChat` 无 offerState 字段 ↔ V42 基线 DDL 无该列，HEAD 自洽；V42EntityTableBaselineTest 工作树版对 offerState 的特判属在途配套。
- 建议: V43~V46 提交时保持"实体字段 + DDL + IGNORE_TABLES/租户列映射 + 哨兵测试 + 文档版本号"原子化，避免再造 C-8/C-8-TENANT 型漂移；文档版本口径以实际提交为准回填。

---

## 正确项（一行带过）

- **专项1 SchoolTenantLineInterceptor vs MP 3.5.12 真实字节码**: `getAliasColumn` 覆写与父类结构逐指令一致（别名前缀 + `tenantColumnFor` 替代无参 getTenantIdColumn），SELECT/UPDATE/DELETE 的 WHERE 注入统一经 `buildTableExpression`→多态分派至覆写（单表/JOIN 多表/子查询/带别名均正确带别名，忽略表返回 null 短路完整）；`processInsert` 非 camel 表整委托 `super.processInsert`（与父类忽略短路/ignoreInsert 语义一致），camel 表复刻逐指令等价——普通列追加、多行 VALUES（ParenthesedExpressionList/扁平列表两分支）、ON DUPLICATE KEY UPDATE（追加 `UpdateSet(new Column("schoolId"), tenant)`，MP 不用 VALUES() 函数、INSERT 无别名上下文故无兼容性问题）、INSERT...SELECT（PlainSelect 直查/子查询递归/ParenthesedSelect，appendSelectItem 追加目标表列名，SELECT 侧经覆写 getAliasColumn 按源表解析）全部对齐；`ignoreInsert` 默认实现 `equalsIgnoreCase` 与 "schoolId" 配合正确（实体恒显式含 schoolId 时跳过、NULL 时追加）；逻辑删除 `deleted=0` 为 mapper 语句自带条件，注入走 `appendExpression`（默认 LAST → `原条件 AND 租户条件`，OR 含 where 先括号包裹）共存正确。
- **专项2 camelCase 列 SQL 合法性**: `schoolId` 仅含字母，属 MySQL 无引号合法标识符（[0-9a-zA-Z$_]），`i.schoolId` 合法；INSERT 追加 `schoolId` 列合法；真实 SQL 推演三条——① Inform 分页 `SELECT informId,... FROM bbs_inform WHERE deleted=0 AND ... AND schoolId=?` ② UserSchool `SELECT id,userId,... FROM bbs_userschool WHERE (userId=?) AND schoolId=?` ③ SecondHandChat 插入（忽略表，零注入）——均合法且物理列存在于 V42 基线；全库无反引号/前缀引用表名的手写 SQL，`Set.contains` 精确匹配无脱靶。
- **专项3 V42 基线 8 表抽核**（bbs_lottery_prize / bbs_inform / bbs_userschool / bbs_second_hand_chat / task_order / sign_up_activity / bbs_vote / bbs_clock_in_record）: 逐列对照实体全部匹配（含 @TableId 类型口径: ASSIGN_UUID→VARCHAR(32)、ASSIGN_ID 雪花 String→VARCHAR(32)、AUTO→BIGINT 自增；camelCase 表逐列核对；`int` 原始类型列 NOT NULL DEFAULT 0、包装类型列可空或带默认；@TableLogic deleted 统一 TINYINT NOT NULL DEFAULT 0；ClockInRecord 实体无逻辑删除 ↔ DDL 无 deleted 列一致）。
- **专项4 V39 前置列**: 11 列（content_id/school_id/is_winner/prize_id/prize_level/prize_claimed/participate_time/win_time + verify_code/claimed_time + deleted）与 LotteryParticipant 14 字段中 V13 缺口一一对应、类型映射全部正确（VARCHAR(32)/INT/TINYINT/DATETIME/CHAR(6)）；`uk_lottery_participant_verify_code(lottery_id, verify_code)` 唯一索引与 `generateLotteryUniqueCode` 查重（同事务可见自写行）、`writeVerifyCodeWithRetry` DuplicateKey 换码重试、`onlyWhenAbsent` 的 `isNull(verify_code)` CAS（0 行→重读防脏 null）协同闭环；U39 回滚守卫式 DROP 恰好覆盖 11 列 + uk + 旧 idx 双索引，幂等完备且注明代码配套回滚前提。
- **专项5 开奖事务回滚边界**: BusinessException 清单完备（CAS 未抢锁 / 人数不足且显式回退 state=0——"应跳过"的均不触发整批回滚）；整批回滚后扫描条件 `state=0 AND deadline<=now` 天然纳入重试、无"排除该单"需求，亦无死循环确定性源（见 V8-R1-6 残余护栏建议）；调度入口经 `lotteryService` 代理（`@Scheduled`+`@SchedulerLock`），@Transactional 生效，任务级 catch 保证调度不中断。
- **专项6 updateCourse**: 归属校验先行（IDOR 口径同 deleteCourse）+ 白名单字段 + `updateById` 返回值校验防假成功，重查区分 NOT_FOUND 正确（CONFLICT 分支不可达性见 V8-R1-7）。
- **schema_json 改名（V7-R1-2 验证通过）**: 实体 `@TableField("schema_json")` ↔ V41 DDL 同名，SCHEMA 保留字规避正确，Java 属性名与 API 契约不变；U41 整表 DROP 不受影响。

---

## 统计

| 级别 | 数量 | 编号 |
|---|---|---|
| P0 | 0 | — |
| P1 | 1 | V8-R1-1 |
| P2 | 7 | V8-R1-2 ~ V8-R1-8 |
| 合计 | 8 | 正确项 7 组（专项 1~6 + schema_json）全部通过 |

**结论**: 第七轮终审六项修复本体（SchoolTenantLineInterceptor 覆写、V42 基线、V39 前置列+唯一索引、开奖整批回滚、updateCourse 语义、schema_json 改名）经 MP 3.5.12 字节码级比对与逐列核对全部成立，无 P0；1 项 P1（bbs_page_builder_template 租户注入吞掉全局/官方模板可见性，V41 新表遗漏 R07-BUG-2 同型判定）建议本轮随修。
