# V2 孤儿表清零——DBA 决策记录与环境处置（Agent E，2026-09-22）

> 结论先行：V2 schema 从 110 张表降到 **90 张**（catalog 109→89）。20 张自建成起零读写方的表
> 已从迁移/回滚/`schema_catalog` 中移除，孤儿表上限钉死为 0。
> 本文件是这次 schema 变更的 DBA 决策记录与既有环境处置手册，对应交付审查 P1-3 与
> Task 3 / Task 14 的整改项。静态判据由 `scripts/v2/check-schema-catalog.mjs` 永久执行。

## 1. 为什么是"移除"而不是"保留待接线"

交付审查 P1-3 整改步骤 2 的原文口径：**未实现表在功能未交付前不得进入生产 schema**。
V2 当前 NO-GO、从未上线，不存在"生产库里的既成事实"——这正是把 schema 修正到
"只含已交付能力"的窗口期。留一张没有读写方的表在库里，等于让 schema 谎报交付面。

## 2. 逐表决策（20 张）

| 表 | 分类 | 决策 | 依据 / 替代落点（均已核实真实存在） |
|---|---|---|---|
| errand_settlement_fact | 冗余 | 移除（V1） | 结算事实落 `settlement_record`（V2）+ `commerce_settlement_command`（V14） |
| secondhand_settlement_fact | 冗余 | 移除（V1） | 同上 |
| session_family_revocation | 冗余 | 移除（V8） | 整族撤销事实落 `token_revocation.reason=FAMILY_REPLAY` |
| event_replay_request | 冗余 | 移除（V5） | 重放授权/留痕落 `outbox_event.replay_of / replayed_at / replayed_by`（V5 内列） |
| historical_id_map | ETL 作废 | 移除（V4 整支改为决策记录，更名 `V4__etl_bookkeeping_withheld.sql`） | Task 14 作废：V1 为纯演示数据，无历史事实可迁移（GAP-DISPATCH §A） |
| import_batch | ETL 作废 | 同上 | |
| import_table_checkpoint | ETL 作废 | 同上 | |
| import_variance | ETL 作废 | 同上 | |
| activity_signup | 未实现 | 移除（V7） | 活动报名零实现（GAP-DISPATCH B-3）；`activity` 主表保留（主代码有引用） |
| lottery_draw | 未实现 | 移除（V7） | 抽奖零实现 |
| party_group / party_member | 未实现 | 移除（V7） | 组局零实现 |
| clock_in_record | 未实现 | 移除（V7） | 签到打卡零实现 |
| score_entry | 未实现 | 移除（V7） | 积分流水零驱动；SCORE 科目在账本侧，落地时随功能成对交付 |
| board_moderator | 未实现 | 移除（V7） | 版主管理零实现（POST /api/v2/admin/boards 503）；`board` 主表保留 |
| vip_subscription / entitlement_grant | 未实现 | 移除（V2） | VIP 购买零调用方——"买了不发权益"的表不能先占 schema |
| feed_rank_bucket | 未实现 | 移除（V6） | feed 实际游标直查，排序桶无写入方 |
| job_run_history | 未接线 | 移除（V5） | durable job 实现只留当前 run（`durable_job` 保留且被引用） |
| sms_verification_code | 未接线 | 移除（V8） | V2 无短信通道；管理员二次因子走 TOTP（AdminMfaService） |

## 3. 对既有环境的处置（重要：重建，不是 repair）

本次变更**就地修改了 V1/V2/V5~V8 的迁移内容**并更名 V4/U4。V2 未上线，这是允许的；
代价是**任何应用过旧迁移的环境与新版迁移必然 checksum 失配**。

处置规则（按环境类型）：

1. **开发/演练容器（feige-v2-dev-mysql 等）**：整库重建。`DROP DATABASE` 后让应用/flyway
   重新空库安装，或直接 `docker compose down -v && up -d` 重建卷。
2. **任何已经 migrate 过旧版迁移的库**：禁止 `flyway repair`。repair 只会改写 history 的
   checksum 让 validate 通过，但那 20 张表会**继续留在库里**——schema 漂移被静默固化，
   比失配本身更糟。
3. **生产**：不存在。V2 NO-GO、无生产 schema，本变更没有生产影响面。
4. **staging（未来搭建时）**：直接用本版迁移空库安装；不存在升级路径，也不需要。

### 3.1 手工回滚演练的一个实测陷阱

U1..U28 逆序真跑后，业务表全部消失，但 `flyway_schema_history` 不会删自己——此时
`flyway migrate` 会**"成功执行 0 条"**：history 声称全部已应用，实际是空库。
整库重建必须先 `DROP TABLE flyway_schema_history`（或用 `flyway clean`）再 migrate。
该行为已固化在 `V2MigrationRehearsalIT.fullRollbackDrillTearsDownAndReinstalls` 里防回归。

重建后的核验命令（全部必须 exit 0）：

```bash
node scripts/v2/check-schema-catalog.mjs --list-orphans   # 孤儿表 0/0
node scripts/v2/check-v2-migrations.mjs                   # V1..V28 连续、回滚一对一
cd server-v2 && mvn -B -ntp -Pintegration -pl feige-bootstrap -am test \
  -Dtest='V2SchemaInstallIT,V2MigrationRehearsalIT,V2CutoverRehearsalIT,FlywayBaselineTest'
```

## 4. 被移除的表怎么回来（migration-request 流程）

这些表对应的**功能**仍是主文档 §5 的交付项（活动族 / VIP / 版主 / durable job 历史 / 短信）。
功能落地时的唯一合规路径：

1. 功能归属执行单元在 `audit-evidence/parallel/migration-requests/` 提交迁移申请
   （表清单、读写路径、回滚方案、影响面）。
2. 由数据库侧（Agent E 职责）以**新增迁移**（V29+，配对 rollback + schema_catalog 登记）
   成对补回；不得复活 V1~V8 的既有内容，不得让"先建表后接线"重演。

## 5. 判据变化的连锁点（本轮已同步）

- `scripts/v2/check-schema-catalog.mjs`：豁免登记机制删除；`ORPHAN_MAXIMUM = 0`，
  任何孤儿表（含登记过的）直接 `ORPHAN_TABLE` + `ORPHAN_REGRESSION` 判红。
  变异验证：向 V28 追加一张无引用表 → 门禁 exit 1 双规则命中；还原后 exit 0。
- `scripts/v2/recovery-drill.mjs` D1"库内基表数"下限 `>100` → `>=90`
  （2026-09-22 清零后的下限；保持宽松下限语义，逐表对账归 schema 门禁）。
- `V2SchemaInstallIT` 的 `tables == registered + 2` 与 `>= 90` 断言在 91/89 下仍然成立，
  未做改动（91 张 = 90 基表 + flyway_schema_history；89 = catalog 行数）。
