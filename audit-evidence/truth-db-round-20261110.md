# 真库验证证据（2026-11-10）

本文件记录"真库解封"这一轮实际跑出来的东西：环境、命令、输出关键行。凡是没在这里出现的，
都不算验证过。

## 1. 环境

| 项 | 值 |
|---|---|
| Docker Desktop server | 29.8.0（`docker version` 的 Server 段，起始报 `npipe:////./pipe/dockerDesktopLinuxEngine` 不存在，启动 Docker Desktop 后 10 秒内就绪） |
| 现成 MySQL 容器 | `feige-v2-mysql`，镜像 `feige-v2-mysql:local`，healthy，**MySQL 8.4.11**（`SELECT VERSION()` 实测） |
| 3306 映射 | **无**。宿主机连不上，所有 SQL 只能在容器内 `docker exec` 执行 |
| 凭据来源 | `docker-v2/.env` 的 `MYSQL_ROOT_PASSWORD`；`docker exec -e MYSQL_PWD=$rp feige-v2-mysql mysql -uroot` 返回 `auth_ok 8.4.11` |
| 附带发现 | staging 整栈本来就在跑：`feige-v2-backend-2`、rabbitmq、redis、nginx、prometheus、grafana 等 |

> 先起了一个 `mysql:8.4` 自建容器（`feige-migtest-mysql`，映射 127.0.0.1:3307）想从宿主直连 JDBC，
> 但它的 initdb 走 `--initialize-insecure`，`.env` 里的 root 密码不生效、空密码也被拒；
> 该容器已删除（`docker rm -f feige-migtest-mysql`），本文件不再引用它。

## 2. 空库实跑全部迁移（补上"V169/V170 未实跑"的证据缺口）

做法：在 `feige-v2-mysql` 内 `CREATE DATABASE feige_mig_test`，把
`server-v2/feige-bootstrap/src/main/resources/db/migration` 下 **172 个 `V*.sql`**
按版本号排序拼成单文件（`all_migrations.sql`，365,936 字节），`docker cp` 进容器后 `source`。

结果：

```
EXIT=0            # 无任何报错
表数量            = 166
weight_grams      = 1   （V169 列存在）
errand_fee_minor  = 1   （V170 列存在）
user_credit       = 0   （V115 DROP TABLE 生效）
forum_setting     = 1
```

要点：**V169（二手重量）与 V170（合票运费快照）不再是"代码层判读"**，它们在空库上真跑过。

## 3. 真库 IT 立刻暴露的一个构建卫生问题（已修）

跑 `AdminReadModelIT`（Testcontainers，`V2TestSchemas.mysql()`，`locations("classpath:db/migration")`）
首跑失败：

```
Flyway Found more than one migration with version 166
```

根因：`server-v2/feige-bootstrap/target/classes/db/migration/` 里残留**源码已不存在**的旧文件
`V166__secondhand_listing_errand_bearer.sql`（源码中已改名为 V168），与现行
`V166__feedback_close_outcome.sql` 撞版本号。删掉 target 下两份陈旧副本（含 rollback 目录同名 U 文件）
后 **34/34 通过**。

结论：**任何靠 `classpath:db/migration` 起库的路径（IT、镜像构建、发版）都必须先 `mvn clean`**，
否则本地脏 target 会让 Flyway 直接起不来。这条已写进 `docs/operations/V2-RELEASE-CHECKLIST.md`。

## 4. 本机跑 IT 的两个必需参数（踩坑记录）

```
mvn -o -Pintegration -pl feige-bootstrap -am -Dtest=<IT> \
    -DfailIfNoTests=false -Dsurefire.failIfNoSpecifiedTests=false \
    -Dv2.coverage.module.skip=true      # ← 必须用这个；-Djacoco.skip=true 无效
```

`jacoco:check (coverage-check)` 会在单 IT / 单测场景把构建拦下，项目自定义的跳过开关是
`-Dv2.coverage.module.skip=true`（见 `server-v2/pom.xml`）。

## 5. 本轮跑通的用例

| 用例 | 结果 | 说明 |
|---|---|---|
| `AdminReadModelIT` | **34/34** | 含新增 `orderSubjectCarriesVipPaymentsWithMappedState`（VIP 支付单进订单列表 + 支付态映射） |
| `ContentHotScoreTruthIT`（新） | **1/1** | 同一 actor 4 条 VIEW + 另一 actor 1 条 + 被拒 1 条 → 热榜分 = 2、详情页 `scoreOf` = 2 |
| `V2ContentSocialE2EIT` | **10/10** | 回归 `W3-F-P1-001` 的连带影响（台架改用平台管理员后恢复） |
| `AdminStateVocabularyTest` | 13/13 | `ORDER_BIZ_TYPE` 三值 + `requireBizType(" VIP ")` |
| `AdminStateContractVocabularyTest` | 7/7 | 契约词表与读模型一致 |
| `node scripts/v2/check-contract-sync.mjs` | 通过 | 未登记差异 0，backend=OK shape=OK |
| `orders/index.spec.ts` + `local-filter-gating.spec.ts` | 75/75 | 前端 VIP 展示与全动作按压 |
| `vue-tsc --noEmit` | EXIT=0 | 修完 `prepare()` 的 bizType 收窄后复跑 |
| `V2AdminForumSettingsControllerTest` | 6/6 | 论坛设置读写与版本冲突（改完权限规则后复跑） |
| `V2ForumSettingsClientControllerTest` | 2/2 | 客户端只读键集 |
| `V2AdminRbacE2EIT` | 1/1 | 平台管理员 / 校级管理员权限边界 |
| `AdminPermissionCatalogTest` | 4/4 | 校级管理员不持有 `forum.settings`（回退即失败） |
| `V2AdminModerationControllerTest` | 33/33 | 审核 / 账号冻结 / 观察队列回归 |

### 5.1 跑这些用例时踩到的两个假失败（都会误导结论）

1. **`-pl` 不带 `-am` 会对着 `~/.m2` 的旧 jar 报假失败**：单独 `mvn -pl feige-web -Dtest=V2AdminModerationControllerTest`
   得到 1 失败 + 6 错误；加 `-am` 重跑同一用例 **33/33**。差别只在依赖是源码还是旧 jar。
2. **并行写入期间编译会读到写了一半的文件**：`SecondhandPayoutHoldServiceTest.java`
   在别人持续改写中被编译，报 `需要')'或','`；文件写定（行数、mtime 连续两次不变）后 `test-compile` **BUILD SUCCESS**。
   这类失败不能当缺陷记，但也不能当"通过"——只能重跑到稳定态再下结论。

## 6. 本轮没有做的

- 没跑 `mvn -Pci verify`、没跑全量回归套件；
- 没跑 staging 真实支付/退款回调（禁止真实扣款，仍未触碰）；
- `W1-12-P1-001`（`V115` 前 `mysqldump user_credit`）是**运维动作**，本机没有可备份的既有库，
  仍留在发版清单里。

## 7. T4 追加：`W2-T-P1-001` 论坛设置变更历史（真库 + 真进程）

| 命令 / 用例 | 结果 | 判据 |
|---|---|---|
| `V2AdminForumSettingsControllerTest` | 9/9 | 保存写审计（before 取改之前的真值）、409 不写审计、history 投影 before/after |
| `ForumSettingsServiceTest` | 11/11 | `applyChange` 落地后 `update()` 兼容未破（补丁语义/缓存/校验全部原样） |
| `AdminReadModelIT` | 35/35 | 新增跨管理员可见性：同租户他人 + 别校行都进历史；`listForActor` 仍只回本人；加密列读回原文 |
| `V2ContentSocialE2EIT` | 11/11 | 真进程 PUT → `GET /admin/forum/settings/history` 读回 before/after/actorRole；学生 403 |
| `node scripts/v2/check-contract-sync.mjs` | EXIT=0 | 新路由被前端消费、`AdminForumSettingChange.actorRole` 进 EMITTED 登记且走 `emitOrOmit` |
| `node scripts/v2/check-schema-catalog.mjs` | EXIT=0 | 173 迁移 / 169 表 / 孤儿表 0 |
| `node scripts/v2/i18n-check.cjs` | 通过 | 12 模块 × 4 语言叶子键与占位符一致（新增 10 枚 × 4） |
| `apps/admin` `pnpm type-check` | EXIT=0 | 设置页抽屉 + 新 API 类型 |
| `vitest run settings.spec + api/admin.spec` | 155/155 | 含"打开即拉第一页、加载更多追加"与"读取失败上屏原话" |

> 注意：本轮 `mvn` 必须用参数数组（`& mvn @args`）传 `-Dv2.coverage.module.skip=true`；
> PowerShell 直接拼接会被拆成 `-Dv2` + `.coverage...`，Maven 报 `Unknown lifecycle phase`。

### 7.1 这一条自查改掉的两个 bug

1. **before 会取到缓存里的旧值**：原实现"先 `current()` 取 before → 再 update"，`current()` 有 60s TTL，
   别人在这 60s 内改过的值会写进审计当"改之前"，等于留了一条假历史。改为 `applyChange()` 同一次 CAS
   返回 before/after/version。
2. **历史列表方向反了**：UUIDv7 按 id 升序 = 从最早开始，第一版沿用升序 `page()`，打开抽屉看到的是
   最早一条记录。改为 `ID.lt(cursor)` + `orderBy(ID desc())`，并在 `AdminReadModelIT` 加两条断言
   （第一页内新→旧、下一页严格更旧且不重复）——旧实现下这两条必失败。


---

## 8. T5：跨校读模型派生（W2-P-P1-001）真库结果

### 8.1 环境

- 容器 `feige-v2-mysql`（MySQL 8.4.11，`sql_mode` 含 `only_full_group_by`），库 `feige_campus_v2`。
- 事实表列核对：`content`/`content_comment` 有 `tenant_id`/`created_at`/`deleted_at`；
  `errand_order`/`secondhand_order` 有 `tenant_id`/`created_at` 无 `deleted_at`（故只对前两张排除软删）。
- `cross_tenant_analytics_view` 改前 `view_rows = 0`（缺陷现场）。

### 8.2 手工 SQL 冒烟（先证口径，再证代码）

临时种 3 条 `content`（同校同日 2 条其中 1 条软删、他校异日 1 条），跑与派生同款聚合：

```
metric_date  tenant_id  value
2026-11-01   999901     1
2026-11-02   999902     1
leftover = 0   （清理后）
```

软删那条被正确排除；随后 `DELETE` 清理，`leftover=0`。

### 8.3 Java 路径（Testcontainers，`-Pintegration`）

`CrossTenantRollupIT`：`3/3` 通过。三条断言对应三个"内存替身照不见"的点：

| 用例 | 断言 |
|---|---|
| `rebuildCountsPerDayPerSchoolAndIsIdempotent` | 两校两天 → 2 行；软删不计；**再跑一次仍 2 行（不翻倍）** |
| `rebuildOnlyTouchesRequestedSchools` | 只重算 A 校后 B 校行仍在；`rebuild(空名单)` = 0（不回退全量） |
| `metricDictionaryIsIndependentOfRows` | 清空视图后 `availableMetrics()` 仍返回 4 个常量指标 |

**本轮真抓到的 bug**：第一版派生 SQL 漏 `GROUP BY`，手工 SQL 冒烟（手写了 group by）掩盖了它；
IT 在 `only_full_group_by` 下直接报
`expression #1 of SELECT list contains nonaggregated column 'feige_campus_v2.content.created_at'`。
改成 `Condition` + `.groupBy(day, tenant)` 后转绿。

### 8.4 全量单测

`mvn -B -ntp clean test` → **12 模块全 SUCCESS**（`feige-campus-v2` / kernel / contracts / identity / content /
social / commerce / money / platform / infrastructure / web / bootstrap）；
按 surefire 报告汇总：**565 个测试类 / 4315 个用例 / failures=0 / errors=0 / skipped=0**（脚本 `count_tests.py` 遍历各模块
`target/surefire-reports/TEST-*.xml` 求和，可在修复后重跑复算）。

## 9. T5 续做轮的复跑（2026-11-10 晚）

### 9.1 为什么重跑

T5 续做轮改动了 5 个后端文件（`feige-social` 删死重载；`feige-commerce` 读模型拷贝 / 垫付与合票代收的非空收窄 /
`promoteOrder` 判空；`feige-platform` 三个读模型拷贝 + `NavConfig` 装箱；`feige-infrastructure` 派生写库的
`insert.values()` 接回返回值）。派生那道改动直接改的是一条**写库链**，所以 IT 必须重跑，不能只看单测。

### 9.2 结果

| 跑的是什么 | 命令 | 结果 |
|---|---|---|
| 全量单测 | `mvn -B -ntp clean test` | 12 模块全 SUCCESS，565 类 / 4315 用例 / 0 / 0 / 0 |
| 跨校派生真库 IT | `mvn -Pintegration -pl feige-bootstrap -am -Dtest=CrossTenantRollupIT test` | 3/3（Testcontainers MySQL 8；证明改完 insert 链后行仍写入、重算不翻倍、只重算一校时他校保留） |
| commerce 单模块 | `mvn -pl feige-commerce -am test` | 497 用例全过 |
| 静态分析 | `mvn -Pci verify -DskipTests` | 首跑 7 模块 18 告警 → 处理后 **BUILD SUCCESS（12/12）**（逐条处置见修复记录 §14.3） |
| 管理端前端 | `pnpm vitest run` / `pnpm type-check` | 100 文件 1442 用例全过；type-check EXIT=0（apps/admin 与仓库根两次） |
| 契约与目录门禁 | `check-contract-sync` / `check-schema-catalog` / `i18n-check` / `check-docs-index` | 全部通过（迁移 174 / 表 169 / 孤儿 0；docs 138 份全登记） |

### 9.3 这轮暴露的两个"自己给自己挖的坑"

1. **`insert.values(...)` 返回值不能丢**：当前 jOOQ 是"往同一语句追加一行"，所以丢了返回值也能跑通（IT 当时是绿的）。
   但这段代码在赌实现细节，将来若变成返回新实例，表现是"只写第一行、其余静默丢失"——spotbugs 的
   `RV_RETURN_VALUE_IGNORED` 就是冲着这个形状来的，已改成每次接回。
2. **豁免不是垃圾桶**：新增的 4 条 spotbugs 豁免（`ErrandApplicationService` / `MoneyDurableJobWorker` /
   `V2ListingController` / 两个审核通知 handler）全部是"持有 Spring 单例端口"这一类，逐类点名、写明前提为何不成立；
   资金与口径计算类告警一条都没有豁免。

