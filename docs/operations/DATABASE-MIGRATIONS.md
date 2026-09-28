# 数据库迁移说明（历史归档）

> **退役声明（V2-only）**：本文记录的是旧应用的迁移目录和配置，已不再适用于当前 V2 数据库。V2 迁移唯一事实源是 `server-v2/feige-bootstrap/src/main/resources/db/migration/`，版本连续性和 rollback 配对由 `node scripts/v2/check-v2-migrations.mjs` 校验。本文仅供历史审计，不得作为上线或回滚指令。

> 适用版本：以当前工作树为准（2026-09-09 编写，2026-09-16 同步，Flyway 迁移为 **V1 ~ V51** + `V_sharding_001`）。本文所有表述均取自 `server/feige-web/src/main/resources/db/migration/` 下迁移脚本本体与 `application.yml` / `application-sharding.yml` / `ShardingFlywayConfig.java`，新增迁移后请同步更新本文清单。
>
> 相关文档：[发布与回滚手册](./RELEASE-AND-ROLLBACK.md) · [已知问题与运维事项](./KNOWN-ISSUES-AND-OPS.md)

---

## 1. 迁移机制总览

| 项 | 值 | 出处 |
|---|---|---|
| 迁移工具 | Flyway（Spring Boot 自动配置） | `application.yml` `spring.flyway.*` |
| 开关 | `FLYWAY_ENABLED`（默认 `true`，勿随意关闭） | `application.yml:61` |
| 扫描位置 | `classpath:db/migration`（仅 feige-web 模块） | `application.yml:67` |
| 基线 | `baseline-on-migrate: true`，`baseline-version: 0`（保证 V1 建表 DDL 在新库/旧库都会执行，V1 全部为 `CREATE TABLE IF NOT EXISTS` 幂等语句） | `application.yml:62-66` |
| 历史表 | `flyway_schema_history` | `application.yml:68` |
| sharding profile | `ShardingFlywayConfig`（`@ConditionalOnExpression` 含 `sharding`）在常规迁移后额外执行 `db/migration/sharding/V_sharding_001__create_shard_tables.sql` | `ShardingFlywayConfig.java` |
| 一致性门禁 | `node scripts/check-migration-consistency.mjs`：校验 V 版本连续、**最新迁移必须有对应回滚脚本** | `scripts/check-migration-consistency.mjs` |

**约定**：任何 `V*.sql` 提交时必须在 `db/migration/rollback/` 提供同版本 `U*.sql`，否则门禁脚本失败（当前 CI 使用该脚本作为 `config-check` 一部分）。

---

## 2. V1 ~ V51 迁移清单

"幂等模式"列含义：**静态** = 普通 DDL（依赖 `CREATE ... IF NOT EXISTS` / `ADD COLUMN IF NOT EXISTS`）；**动态** = 通过 `information_schema` 探测后用 `PREPARE/EXECUTE` 执行（可重复执行，详见第 3 节）。

| 版本 | 文件主题 | 内容一句话 | 幂等模式 | 回滚脚本 |
|---|---|---|---|---|
| V1 | baseline | 全部核心表建表 DDL（`bbs_user`/`bbs_content`/`bbs_pay_record` 等，列名 camelCase） | 静态（IF NOT EXISTS） | U1 |
| V2 | 支付配置与余额表 | 新增支付配置、骑手余额流水、二手骑手余额流水表 | 静态 | U2 |
| V3 | 逻辑删除 + 评论学校列 | 业务表补 `deleted` 列、`bbs_comment` 补 `school_id` | 静态 | U3 |
| V4 | 安全修复 + 新业务表 | 骑手余额/评分列、订阅/积分兑换/考试题等新表、phoneHash 相关 | 静态 | U4 |
| V5 | 竞态修复 | 关注唯一约束、报名名额原子计数相关 DDL | 静态 | U5 |
| V6 | 课程评价 | `bbs_ratinglike` 补 `is_dislike`、`bbs_popupnoremind` 联合索引；两表均为遗留表（全链无建表 DDL，audit C-8），表不存在则输出 info 跳过，全新空库为 no-op | **动态**（表/列/索引守卫 + PREPARE/EXECUTE） | U6 |
| V7 | 支付记录 orderType | `bbs_pay_record` 补 `orderType` 列与索引（支付回调路由依赖） | 静态 | U7 |
| V8 | 二手表名修复 | 修正 V3 误加列的表名（实际实体为 `bbs_second_hand_order`）并补缺失列 | 静态 | U8 |
| V9 | 骑手余额 + 报名软删 | 补 `bbs_errand_rider` 余额字段（V2 遗漏）、报名活动 `deleted` 列 | 静态 | U9 |
| V10 | 核心表索引 | 核心表数据库索引优化（P5-P7） | 静态 | U10 |
| V11 | 登录记录表修复 | `bbs_loginrecord` 表结构与列名对齐 snake_case | 静态 | U11 |
| V12 | i18n 翻译表 | 动态内容翻译表（板块名/公告/活动） | 静态 | U12 |
| V13 | 安全索引 + 新表 + i18n 字段 | `phoneHash` 列与索引、打卡/抽奖/敏感词等新表、i18n 字段（DB-001~003 等） | 静态 | U13 |
| V14 | 帖子媒体 + 点赞记录 | 帖子媒体字段、点赞记录表（BUG-P2-21/P2-1） | 静态 | （无 U14） |
| V15 | 用户钱包 + 资金补偿 | `bbs_user_wallet` 通用钱包（替代骑手余额寄生写法）、`bbs_payment_compensation` 补偿表 | 静态 | （无 U15） |
| V16 | 跑腿评价 + 二手担保 | 跑腿评价表、二手担保交易字段；同时解决早期双模块 V2 版本号冲突 | 静态 | （无 U16） |
| V17 | 课程表补建 + school_id 回填 | `bbs_course_table` 补建表（V1 遗漏）+ school_id 回填 | 静态 | （无 U17） |
| V18 | 盲盒下线 | `DROP` 盲盒相关表（功能整体下线） | 动态（幂等化 UPDATE） | （无 U18） |
| V19 | 性能索引 | 高频查询复合索引（内容推荐排序等）。**2026-09-10 原地修复**：原使用 MySQL 8.4 不支持的 `ADD INDEX IF NOT EXISTS`，且引用不存在的 `bbs_chat.isRead`、`bbs_remind.receiverId/isRead`（实际列 userId/state）、`bbs_collect`（全库无此表）与 `bbs_like_record` 驼峰列名（实际 snake_case）——无效语句已删除，其余改写为动态幂等 | **动态**（2026-09-10 改写） | （无 U19） |
| V20 | init 脚本对齐 | 补全 `docker/mysql/init` 中的表/列定义，使老库与 init 路径产物一致（G-7） | **动态** | （无 U20） |
| V21 | 敏感词表 | 运营化管理敏感词库（分类/状态） | 静态 | （无 U21） |
| V22 | 用户等级 + 勋章 | `bbs_user_level`/`bbs_badge`/`bbs_user_badge` | 静态 | （无 U22） |
| V23 | 表情回应 + 已解决 + 话题 | `bbs_admire.reaction_type`、`bbs_content.isSolved`、`bbs_topic` 两表 | 静态 | （无 U23） |
| V24 | P2/P3 性能索引 | 转发帖/排序等补充索引。**2026-09-10 原地修复**：`ADD INDEX IF NOT EXISTS` → 动态幂等（语义不变） | **动态**（2026-09-10 改写） | （无 U24） |
| V25 | 统一排序规则 | 存储过程游标把全部 `utf8mb4_unicode_ci` 表转 `utf8mb4_0900_ai_ci`（ROBUST-09） | **动态（存储过程+PREPARE）** | （无 U25） |
| V26 | 公告字段加宽 | `bbs_announcement.content` TEXT → MEDIUMTEXT | 静态 | （无 U26） |
| V27 | 页面模板租户域 | `bbs_page_template` 补 `school_id` + 唯一键（存量记录保持全局 school_id=0） | **动态** | （无 U27） |
| V28 | 转账批次关联 | `bbs_pay_record` 补 `transferBatchNum` + 联合索引，历史提现行按批次号回填 | **动态** | U28 |
| V29 | 页面模板修订版 | `bbs_page_template_revision`、`bbs_page_template_release_outbox` 新表 + 模板补列 | 静态（IF NOT EXISTS） | U29 |
| V30 | 表情回应唯一性 | 先 DELETE 折叠存量重复（保留最新一条）再加 `(userId,targetId,isContent)` 唯一键 | 静态 | U30 |
| V31 | 七日匹配 schema | 从云函数迁移补齐 `bbs_seven_day_person`/`bbs_seven_day_square` 及情侣表扩展列 | 静态（IF NOT EXISTS） | U31 |
| V32 | 审计 DDL 收尾（r02/r03/r06/r07） | 公告 imageUrl 列、`bbs_reward`/`bbs_signupinfo` 兜底建表、三个唯一索引（重复数据退化为普通索引）、`bbs_userplate` 板块关注表 | **动态** | U32 |
| V33 | 退款单号列加宽（D3-03） | `bbs_pay_record.refundNum` VARCHAR(64) → 512（多笔部分退款 JSON 防超宽回滚套现） | **动态（探测列宽）** | （无 U33） |
| V34 | 二手 P0 能力补齐 | `bbs_secondhand_favorite`/`bbs_secondhand_view_history` 新表、商品补 `origin_price`/`negotiable`/`refund_evidence` 列、相似推荐索引 | **动态** | U34 |
| V35 | AI 会话持久化（pm-ai P0-1/P0-2） | `bbs_ai_chat_session`/`bbs_ai_chat_message` 新表（会话事实源 + 多轮上下文支撑，每会话消息上限 200 条由应用层截断最旧） | **动态**（CREATE TABLE IF NOT EXISTS + PREPARE/EXECUTE 索引兜底） | U35 |
| V36 | 组局付费代收 + 二手发货单号（PM 报告 P1） | `bbs_second_hand_order` 幂等补 `delivery_no` VARCHAR(64)/`delivered_time` DATETIME 两列（卖家运单号与发货时间，随详情/订单接口透出）；**组局付费真代收无 DDL**——金额沿用 `bbs_party.price`，支付状态以 `bbs_pay_record(orderType='PARTY')` 为事实源（先支付后占名额，对齐 SIGNUP 模式，不引入占位报名行） | **动态**（探测列存在 + PREPARE/EXECUTE） | U36 |
| V37 | 活动签到核销码（pm-social-errand P0-7，防提前自签） | `bbs_signupinfo` 幂等补 `verify_code` CHAR(6)（报名成功 SecureRandom 生成 6 位数字）与 `checked_in_time` DATETIME 两列 + `idx_signupinfo_activity_code(activityId, verify_code)` 核销查询索引；存量报名不批量回填，由服务层在"查询我的报名"时懒生成回写，未回写前保持原签到行为 | **动态**（探测列/索引存在 + PREPARE/EXECUTE） | U37 |
| V38 | 性能审计索引补齐（dim-performance.md P0/B 表全量） | `bbs_remind`/`bbs_score_record` 基线快照建表（两表此前无任何迁移 DDL，C-8 灾备盲区）+ 12 条索引：子评论 `idx_comment_reply_state_time`、评论主列表 4 列 `idx_comment_content_main_time`（建后去重删除 V10 的 3 列旧索引）、私信 `idx_chat_user_chater_time`/`idx_chat_user_time`、通知 `idx_remind_user_state`/`idx_remind_user_time`、支付反查 `idx_errand_pay_number`、二手市场 `idx_secondhand_school_state_time`、跑腿大厅/发布/接单 3 条、对账扫描 `idx_pay_state_type_time`、报名 `idx_signupinfo_user_time`、`idx_user_nickName`、点赞对账 `idx_like_content_type`；配套 `PaymentServiceImpl.reconcileErrandFulfillment` 时间窗+分批改造 | **动态**（探测索引存在 + PREPARE/EXECUTE） | U38 |
| V39 | 抽奖中奖核销码（pm-social-errand P1-10） | `bbs_lottery_participant` 幂等补 9 个实体声明缺失列（`content_id`/`school_id`/`is_winner`/`prize_id`/`prize_level`/`prize_claimed`/`participate_time`/`win_time`/`deleted`——V13 建表仅 4 列，V3 的 deleted 补列带表存在性守卫在全新库被跳过，V7-R1-1 列缺口）+ `verify_code` CHAR(6) 领奖核销码 / `claimed_time` 核销时间 + `uk_lottery_participant_verify_code(lottery_id, verify_code)` 唯一索引（撞码 DB 级兜底，先守卫删除旧版非唯一索引）；存量中奖记录由服务层懒生成回填 | **动态**（探测列/索引存在 + PREPARE/EXECUTE） | U39 |
| V40 | 跑腿取送凭证照片（pm-social-errand P2-1） | `bbs_errand_order` 幂等补 `pickup_photo_url`/`deliver_photo_url` VARCHAR(512) 两列（骑手取件/送达凭证，服务端只存 https URL；双向评价复用 V16 的 `bbs_errand_rating` 无需 DDL） | **动态**（探测列存在 + PREPARE/EXECUTE） | U40 |
| V41 | 页面装修编辑器云端模板库（pm-editor P1-6） | 新表 `bbs_page_builder_template`（可复用模板独立成表，`schema_json` MEDIUMTEXT——避开 MySQL 保留字 SCHEMA，V7-R1-2；官方模板跨校可见，服务边界 canonicalSchema 校验 ≤500KB/≤100 块/URL 安全） | **静态**（IF NOT EXISTS） | U41 |
| V42 | 实体表基线补齐（C-8 类问题根治） | 26 张"活跃实体"（有 Mapper/Service 引用链）缺失表一次性 `CREATE TABLE IF NOT EXISTS` 基线：`bbs_info_card`/`bbs_userschool`/`bbs_inform`/`bbs_vote`/`bbs_activityowner`/`bbs_check_record`/`bbs_clock_in_activity`/`bbs_clock_in_record`/`bbs_invite_lottery`/`bbs_invite_participant`/`bbs_lottery_activity`/`bbs_lottery_prize`/`bbs_party_kind`/`bbs_subscription_count`/`bbs_user_rating`/`bbs_adv`/`bbs_operation_record`/`bbs_popupnoremind`/`bbs_rating_category`/`bbs_rating_object`/`bbs_ratinglike`/`bbs_second_hand_chat`/`task_order`/`task_order_applicant`/`sign_up_activity`/`template`；列定义逐字段对齐实体 `@TableId`/`@TableField`（含 camelCase 列名实体），仅建业务必需索引（含 `uk_invite_participant_lottery_user`——Bug#77 DuplicateKeyException 兜底依赖）；另 35 个零引用实体列入"死代码候选"白名单（`V42EntityTableBaselineTest` 维护，不建表）；全库 @TableName×DDL 差集由该哨兵测试防再漂移 | **静态**（IF NOT EXISTS；基线风格对齐 V38/V41） | U42（基线表保留不自动 DROP） |
| V43 | 二手“我想要”关系事实源 | 新建 `bbs_secondhand_want`，以 `(user_id,item_id)` 唯一键实现重复点击/重试幂等，并以 `idx_secondhand_want_item` 支持商品意向人数统计；无 `school_id`，行归属由用户与商品服务层校验 | **静态**（CREATE TABLE IF NOT EXISTS） | U43 |
| V44 | 用户反馈闭环 | 新建 `bbs_feedback`，支持用户提交反馈、本人历史查询、管理员按学校/状态分页处理及回复；`idx_feedback_user_created` 与 `idx_feedback_school_status` 支持用户历史和后台队列查询 | **静态**（CREATE TABLE IF NOT EXISTS） | U44 |
| V45 | 二手议价接受幂等 | 为 `bbs_secondhand_chat` 增加 `offer_state`，使同一议价消息的接受操作具备 CAS 幂等语义，避免重复改价和重复通知 | **静态**（ALTER TABLE 幂等） | U45 |
| V46 | 用户语言偏好 | 为 `bbs_user` 增加 `locale`，持久化用户界面语言选择，支持换设备和重新登录后恢复 | **静态**（ALTER TABLE 幂等） | U46 |
| V47 | 收藏夹（多文件夹收藏） | 新表 `bbs_collect_folder`（文件夹，逻辑删除）+ `bbs_collect_folder_item`（夹内内容，`(folder_id,content_id)` 唯一键防重复），支持收藏夹 CRUD 与夹内帖子列表 | **静态**（CREATE TABLE IF NOT EXISTS） | U47 |
| V48 | 用户信用分（治理信任等级） | 为 `bbs_user` 增加 `creditScore` INT NOT NULL DEFAULT 80（区间 0-120）：举报成立 -10、AI 审核驳回 -15；<50 发帖先审后发（`UserCreditService.postPolicy`）、<20 禁止发帖 | **动态**（探测列存在 + PREPARE/EXECUTE） | U48（守卫式 DROP） |
| V49 | 官方账号标识 | 为 `bbs_user` 增加 `isOfficial` TINYINT DEFAULT 0（教务/社团/院系官方号），admin 可切换，公开资料透出并在主页/帖子详情打"官方"标 | **动态**（探测列存在 + PREPARE/EXECUTE） | U49（守卫式 DROP） |
| V50 | 评价唯一性与计数收敛 | 清理 `bbs_ratinglike`/`bbs_user_rating` 存量重复行，补齐评价与用户的唯一索引，并按点赞事实源回写 `like_count`，使并发点赞/评分的数据库兜底真正生效 | **动态**（去重 + `information_schema` 守卫 + PREPARE/EXECUTE） | U50（索引结构回滚） |
| V51 | 版主任免（多版主支持） | 新建 `bbs_plate_moderator`，支持板块创建者之外的指定版主、重复任命防护和按板块查询 | 静态（CREATE TABLE IF NOT EXISTS） | U51 |
| V52 | 评论点赞与投票 DB 事实源 | 新建 `bbs_comment_like(comment_id,user_id)` + `bbs_voteresult(vote_id,user_id,content_id)`，评论点赞/投票防重从 Redis-only 迁移为 DB 事实源；upNum/ticketNum 改 COUNT 对账 | 动态（CREATE TABLE IF NOT EXISTS + uk 幂等） | U52（守卫式 DROP，数据不可恢复已声明） |
| V53 | 活动自动关闭索引 | `sign_up_activity` 补 `idx_state_deadline(state,deadline)` 支撑定时扫描 | **动态**（information_schema 守卫 + PREPARE/EXECUTE） | U53（守卫式 DROP 索引） |
| V54 | bbs_comment 死列清理 + 提现/担保对账任务 | 守卫式 DROP `bbs_comment.school_id` + `idx_comment_school_id`（V3 遗留死列）；守卫 DROP `bbs_user.idx_user_phone_hash`（V13 与 V1 重复）；`bbs_second_hand_order` 补 `delivery_no VARCHAR(64)`/`delivered_time DATETIME`（二手发货单号） | **动态**（information_schema 守卫 + PREPARE/EXECUTE） | U54（守卫式恢复列/索引，历史数据不可恢复已声明） |
| V55 | 平台超管显式标记 | 为 `bbs_user` 增加 `isPlatformAdmin` TINYINT DEFAULT 0，替代 `schoolId=0` 哨兵推断平台超管（V3-R1-6 长期方案） | **动态**（information_schema 守卫 + PREPARE/EXECUTE） | U55（守卫式 DROP） |
| V56 | 收货地址簿 | 新建 `bbs_user_address`（校园简化模型：联系人+电话+宿舍地址，默认地址互斥），支撑二手快递/闪送配送 | 静态（CREATE TABLE IF NOT EXISTS） | U56 |
| V57 | 用户隐私开关落库 | 为 `bbs_user` 增加 `noHomepageView`（主页隐藏）/`banFollow`（禁止被关注，关注创建时服务端强制校验），补齐小程序长期调用不存在端点的落库 | **动态**（information_schema 守卫 + PREPARE/EXECUTE） | U57（守卫式 DROP） |
| V58 | 二手评价交易标签 | 为 `bbs_second_hand_order` 增加 `order_buyer_review_tags`/`order_seller_review_tags`（闲鱼式点选标签，逗号分隔），支撑卖家名片聚合展示 | **动态**（information_schema 守卫 + PREPARE/EXECUTE） | U58（守卫式 DROP） |
| V59 | 骑手收入结算幂等 | 清理 `bbs_rider_balance_record` 存量重复行后加 order 维度唯一索引，兜住"确认完成→申诉→继续履行"等路径重复入账的并发竞态（审计 P0-2 配套） | **动态**（去重 + 守卫 + PREPARE/EXECUTE） | U59（守卫式 DROP 索引） |
| V60 | 打卡活动软删 | 为 `bbs_clock_in_activity` 增加 `deleted` INT NOT NULL DEFAULT 0，实体加 `@TableLogic`，物理删除改软删——付费打卡记录与支付记录保持可关联、可恢复、可对账（审计 P1 配套） | **动态**（information_schema 守卫 + PREPARE/EXECUTE） | U60（守卫式 DROP） |

> 回滚脚本现状（`db/migration/rollback/`）：U1~U13、U28~U42、U44~U60 存在；**U14~U27、U43 缺失**（多为加列/加索引类，可按第 5 节的通用约定手工构造 DROP）。当前最新迁移 V60 已配套 U60；`check-migration-consistency.mjs` 只强制"最新版本"必须有回滚，因此当前能通过门禁；新增迁移时必须随附新 U 脚本。U3~U9/U13/U28/U29/U31/U32 曾使用 MariaDB 专属的 `DROP COLUMN/INDEX IF EXISTS` 语法（MySQL 8.4 执行必报错），已于 2026-09-10 改写为 information_schema 守卫 + PREPARE/EXECUTE 幂等风格（对齐 U38）；U2/U10/U11/U12/U30 本就是 MySQL 兼容写法，未改动。U39/U40/U41/U42 对齐守卫风格；U42 为纯注释说明（基线建表类回滚不自动 DROP，对齐 U38 先例）。U50 仅回滚索引结构，V50 的存量去重和计数回写不可逆，已在脚本注释中声明；U51 删除版主任免表。U 脚本不经 Flyway 执行，改写无需 repair。

---

## 3. 动态 DDL 幂等模式（V18/V20/V25/V27/V28/V32~V40；V3~V16/V19/V24/V29/V31 已于 2026-09-10 原地改写为该模式）

### 3.1 模式说明

MySQL 的 `ALTER TABLE ADD COLUMN` 没有可移植的 `IF NOT EXISTS`（`ADD COLUMN/INDEX IF NOT EXISTS` 为 MariaDB 语法，本项目部署的 MySQL 8.4 不支持；V3~V16/V19/V24/V29/V31 等早期迁移曾使用该语法，导致全新安装 Flyway 必失败——**2026-09-10 已全部原地改写为动态幂等，已有环境应用该改动需先 `flyway:repair` 重算 checksum**）。注意 `flyway:repair` 的语义边界：对已 success 的迁移行**只重算 checksum/description 等元数据，不会重跑已应用的迁移 SQL**（仅 failed 行会被清除失败标记）——改写均保持语义等价，因此 repair 后不会二次执行；建议 repair 后先在空库演练一遍 V1→最新再上生产。因此迁移统一使用 **information_schema 探测 + PREPARE/EXECUTE**：

```sql
-- V32/V33/V34/V36/V37 标准写法
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_announcement' AND COLUMN_NAME = 'imageUrl');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_announcement` ADD COLUMN `imageUrl` VARCHAR(512) ...',
    'SELECT ''already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
```

要点：

1. **可重复执行**：`flyway_schema_history` 中该版本已成功则不会重跑；该模式主要防御"迁移外的手工 DDL 已提前打过补丁"的场景（老库与新库结构收敛）。
2. **唯一索引防重复数据**：V32 先 `GROUP BY ... HAVING COUNT(*) > 1` 检测存量重复，有重复时**退化为普通索引**并在文件尾说明；V30/V29 则先 DELETE/覆盖折叠重复行再加唯一键。两者都保证迁移不因脏数据失败（唯一性由代码层 CAS 兜底）。
3. **V25 全表 collation 转换**：通过存储过程 + 游标逐表 `ALTER TABLE ... CONVERT TO CHARACTER SET`。`CONVERT TO` 会**锁表重建**，大表耗时与磁盘占用显著；官方建议大表用 `pt-online-schema-change`/`gh-ost`。执行前必须评估窗口（发布轨道见 [RELEASE-AND-ROLLBACK.md 第 2 节](./RELEASE-AND-ROLLBACK.md#2-发布前置检查)）。
4. **V33 列宽探测**：读 `CHARACTER_MAXIMUM_LENGTH`，小于 512 才执行 MODIFY，天然幂等。

### 3.2 回滚约定（rollback/U*）

- 回滚脚本命名 `U<版本>__rollback_<主题>.sql`，与 `V<版本>` 一一对应，放在 `db/migration/rollback/`。
- 回滚脚本**不由 Flyway 自动执行**（`locations` 只含 `db/migration`），属于人工运维产物：回滚时由 DBA/运维手工执行并核对。
- 动态 DDL 的回滚同样应写成幂等形式（先探测列/索引存在再 DROP）。
- 数据回填类迁移（V17/V28/V30）的回滚无法恢复原始值时，必须在 U 脚本头注释中声明数据影响范围。

---

## 4. docker/mysql/init 与 Flyway 的双路径关系

Compose 部署时，MySQL 容器首次初始化（数据卷为空）会执行 `docker/mysql/init/` 下的脚本；此后应用启动再执行 Flyway。两条路径的职责边界：

| 脚本 | 职责 | 与 Flyway 的关系 |
|---|---|---|
| `01_create_app_user.sh` | 创建最小权限应用账号 `feige_app`（密码来自 env，I2 修复） | Flyway 不做用户管理，此脚本是其前置 |
| `02_security_migration.sql` | 安全相关结构/数据迁移（G-7 幂等化，空库时表尚不存在也不报错） | 与 V4/V13 部分重叠；**全部 IF EXISTS/IF NOT EXISTS 幂等**，Flyway 是权威，init 只为让"首启即有安全结构" |
| `03_page_builder_migration.sql` | DIY 页面模板表 + 默认模板数据 | 与 V27/V29 页面模板相关迁移互补（init 提供基表与种子数据） |
| `04_sharding_init.sql` | 创建 8 个分库（`feige_user`/`feige_content`/`feige_social`/`feige_trade`/`feige_errand`/`feige_payment`/`feige_operation`/`feige_course`） | 分表本体由 `V_sharding_001` 创建；此脚本只建库 |
| `05_announcement_migration.sql` | 独立公告表 `bbs_announcement` | 与公告相关迁移互补 |
| `06_topic_tags_migration.sql` | `bbs_content.topicTags` 列（幂等） | 与实体字段对齐 |
| `07_mysql_monitor_user.sh` | 创建监控账号 `feige_monitor`（密码来自 `MYSQL_MONITOR_PASSWORD` env 注入；原硬编码弱口令 SQL 已删除） | 与 Flyway 无关，监控栈前置 |

**新库走哪条路**：Compose 部署 = init（建用户/分库/种子）→ Flyway V1~V60（权威 schema，`bbs_feige` 主库）；已有库升级 = 仅 Flyway 增量。**判断依据**：`flyway_schema_history` 是否存在及版本号。init 脚本只在 MySQL 数据卷首建时执行一次，重复 `docker compose up` 不会重跑。

**注意**：init 与 Flyway 曾长期漂移（V20 即为对齐两者而生）。新增表/列时以 Flyway 迁移为唯一权威，仅在"首启即需要"（用户、分库、种子数据）时才动 init 脚本，且必须幂等。

---

## 5. 回滚约定（应用层操作流程）

1. **先回应用，再回数据库**：应用回滚按 [RELEASE-AND-ROLLBACK.md 第 4 节](./RELEASE-AND-ROLLBACK.md#4-compose-蓝绿回滚流程) 执行。
2. 只有当旧版本应用**无法兼容**新结构时才执行 U 脚本；加列/加索引类迁移通常无需回滚数据库。
3. 执行 U 脚本前：备份相关表（`docker/backup.sh` 或 `mysqldump`）、停止写入（蓝绿两侧都停或进入维护页）。
4. 执行后核对：`flyway_schema_history` 不需要手工改动（Flyway 不会因结构回退而报错，但下次启动若 V 脚本非幂等会失败——因此 V 脚本必须保持幂等，这也是"数据库历史不可变、只新增迁移"约定的原因）。
5. 回滚演练纳入上线检查：空库 `V1→V51` 全量 dry-run + 最新 U 脚本在测试库演练一次。

---

## 6. Sharding 迁移专节

`sharding` profile（`SPRING_PROFILES_ACTIVE=prod,sharding`）启用后，六张高频表按分片键路由到分表：

| 逻辑表 | 分表 | 分片键 | 算法 |
|---|---|---|---|
| `bbs_content` | `content_0..15`（ds_content） | `userId` | HASH_MOD |
| `bbs_comment` | `comment_0..31`（ds_content） | `contentId` | HASH_MOD |
| `bbs_chat` | `chat_0..63`（ds_social） | `senderId` | HASH_MOD |
| `bbs_loginrecord` | `login_record_0..7`（ds_user） | `user_id` | HASH_MOD |
| `bbs_errand_order` | `errand_order_0..7`（ds_errand） | `school_id` | HASH_MOD |
| `bbs_pay_record` | `pay_record_0..7`（ds_payment） | `userId` | HASH_MOD |

出处：`server/feige-web/src/main/resources/application-sharding.yml`（feige-service 同名文件需保持一致）与 `db/migration/sharding/V_sharding_001__create_shard_tables.sql`。

### 启用前必须完成的四步（README「启用 Sharding 分库分表的前置条件」小节为权威原文）

1. **建分表**：执行 `V_sharding_001__create_shard_tables.sql` 创建空分表（`LIKE bbs_*` 复制结构）。sharding profile 下 `ShardingFlywayConfig` 会自动执行，无需手工。
2. **迁存量**：把各单表存量数据按分片算法分发到分表（HASH_MOD 哈希实现须与 ShardingSphere 一致，建议用其工具类或 `SHA(provider=OPENSSL)`，避免自写取模错位）。**未迁移数据在启用后将"全部不可见"**（查询只落在空分表上）。
3. **停写/双写 + 校验**：迁移期间停写或双写；完成后校验各分表行数之和等于原单表行数。
4. **切 profile + 观察期**：切换 `SPRING_PROFILES_ACTIVE=prod,sharding`，并设 `SHARDING_CONSISTENCY_CHECK_ENABLED=true` 开启一致性校验观察期；**多实例部署必须配置 `WORKER_ID`**（雪花 workerId，`application-sharding.yml` 读取，缺省 1，多实例重复会导致主键冲突）。

### 回滚

去掉 `sharding` profile 即回到单表模式；切换窗口内写入分表的新数据需人工合并回单表（这也是切换窗口要尽量短的原因）。

### 分库说明

8 个分库由 `docker/mysql/init/04_sharding_init.sql` 在 Compose 首建时创建；K8s 路径无该 init，需要参照其内容手工建库。

---

## 7. 变更记录

| 日期 | 内容 |
|---|---|
| 2026-09-09 | 首版：V1~V34 清单、动态 DDL 模式、init/Flyway 双路径、sharding 四步收编 |
| 2026-09-09 | 补 V35：AI 会话持久化两表 `bbs_ai_chat_session`/`bbs_ai_chat_message`（commit 20ce366，pm-ai P0-1/P0-2），U35 回滚随附；§3 动态模式清单同步 |
| 2026-09-10 | 补 V36（commit 08313ff，PM 报告 P1）：二手发货单号两列 + 组局付费真代收（无 DDL，`bbs_pay_record` 为支付事实源）；补 V37：活动核销码两列 + 按码核销索引（pm-social-errand P0-7）；U36/U37 回滚随附；回滚脚本现状与 §3 动态模式清单同步 |
| 2026-09-10 | **性能审计修复（dim-performance.md P0）**：① V3/V4/V5/V7/V8/V9/V10/V11/V13/V14/V16/V19/V24/V29/V31 原地改写为 information_schema+PREPARE 动态幂等（原 MariaDB 专属 `ADD COLUMN/INDEX IF NOT EXISTS` 语法在 MySQL 8.4 全新安装必失败）；V19 删除引用不存在列/表的 4 条语句（`bbs_chat.isRead`/`bbs_remind`/`bbs_collect`/`bbs_like_record` 驼峰列），并与 V10 同列索引去重；V3 回填 UPDATE 修正为真实驼峰列名。**已有环境应用需先 `flyway:repair` 重算 checksum**。② 新增 V38：`bbs_remind`/`bbs_score_record` 基线快照建表（C-8 盲区）+ B 表 12 条索引（子评论/评论列表/私信/通知未读/支付反查/二手与跑腿排序/对账扫描/报名反查/昵称/点赞对账），U38 回滚随附；`check-migration-consistency.mjs` 的 V31 断言同步适配动态写法 |
| 2026-09-10 | **v6-r1 迁移复审修复（audit-findings/v6-r1-migration.md）**：① [P0] V6 两条裸 DDL 引用的 `bbs_ratinglike`/`bbs_popupnoremind` 在 V1~V38 与 docker/mysql/init 全部路径均无 CREATE TABLE（audit C-8），全新空库 Flyway 执行到 V6 必失败——原地改写为表/列/索引守卫 + PREPARE/EXECUTE（全新空库输出 info 跳过，手工建过表的遗留库语义不变）；② [P1] 回滚脚本 U3~U9/U13/U28/U29/U31/U32 的 MariaDB `DROP COLUMN/INDEX IF EXISTS` 语法改写为守卫风格（U2/U10/U11/U12/U30 本就是 MySQL 兼容写法，未动）；③ [P2] V4 修正"由 V38 兜底补建 lottery 唯一索引"失实注释（实由 V13 建表语句内联 `uk_lottery_participant` 覆盖，V38 无 lottery 语句）。已有环境应用 ①（②为人工脚本不经 Flyway）需先 `flyway:repair` 重算 checksum |
| 2026-09-10 | **C-8 实体缺表根治（V42）**：全库 120 个 `@TableName` 实体与 V1~V41/sharding/docker init 全部 DDL 路径对照，26 个活跃实体（有 Mapper/Service 引用链）缺表——`V42__entity_table_baseline.sql` 一次性 `CREATE TABLE IF NOT EXISTS` 基线补齐（`bbs_lottery_activity`/`bbs_lottery_prize`/`bbs_inform`/`bbs_vote`/`bbs_adv`/`sign_up_activity`/`task_order`/`task_order_applicant`/评分三表/打卡两表/邀请码抽奖两表等，列逐字段对齐实体注解，含 camelCase 列名实体）；35 个零引用实体列入"死代码候选"白名单只报告不建表；哨兵测试 `V42EntityTableBaselineTest` 断言全库差集 ⊆ 白名单 + V42 逐实体列覆盖，防再漂移；U42 纯注释回滚（基线表不自动 DROP，对齐 U38）。§2 清单补 V39~V42 行，版本口径更新为 V1~V42 |
## 8. V45 迁移补充

`V45__secondhand_offer_idempotency.sql` 为 `bbs_second_hand_chat` 增加 `offerState`（0=待处理，1=已接受），使用 `information_schema` + `PREPARE/EXECUTE` 守卫，支持已存在数据库安全重复执行；`rollback/U45__rollback_secondhand_offer_idempotency.sql` 提供同口径回滚。该列与 `state/readState` 的已读语义分离，服务层通过消息 ID、卖家、消息类型和待处理状态做 CAS。

## 9. V46 迁移补充

`V46__user_locale_preference.sql` 为 `bbs_user` 增加 `locale`（默认 `zh-CN`），由 `/v1/user/locale` 鉴权接口白名单校验后幂等更新；`rollback/U46__rollback_user_locale_preference.sql` 提供同口径回滚。上线前需在升级库验证既有用户默认值、切换语言、重新登录和跨设备恢复。
