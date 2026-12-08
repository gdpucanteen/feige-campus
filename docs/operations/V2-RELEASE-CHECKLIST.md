# V2 上线检查清单（W8-6）

> 适用范围：`server-v2` 这套 V2 应用**从"能跑"到"可以切换"**的全部前置判据。
> 不覆盖 Task 14–17（历史数据 ETL / staging 切换演练 / 生产切换 / `server-v2`→`server` 目录收敛）——
> 这四件按 `docs/architecture-v2/HANDOFF-2026-09-19.md` §24.1 是红线，需要单独批准，
> 本清单里没有任何一条是在替它们放行。
>
> 每条判据都必须留**命令 + 输出 + 时间戳**到 `audit-evidence/`，不接受"看过了""应该没问题"。
> 表格里标注"本轮实测"的是 2026-09-21 由 W8 在同一棵工作树上真跑出来的数，其余为待执行时填。
>
> **外部阻断项**：R-01 部署/审批、R-02 签核、R-03 数据层 HA、R-04 真实对象存储、R-05 真实支付/通知/OSS/k8s、
> R-09 staging 凭据轮换、R-13 k8s ingress 白名单注解的执行步骤（现状/前置/精确命令/验收判据/证据/回填台账）
> 统一见 [`V2-EXTERNAL-BLOCKERS.md`](./V2-EXTERNAL-BLOCKERS.md)。本清单里"待执行/待填"的格子先按该手册补齐证据再签核。

## 0. 三条一票否决

| # | 判据 | 为什么是一票否决 |
|---|---|---|
| 0.1 | 任何"SKIP / @Disabled / 未跑"都不得计入通过 | 本轮 W8 套件是 49 例里 2 例 `@Disabled`（P0-3 同键并发错误分类 + 本轮新登记的 P0-8 无 ES 每次发布都死信；此前四张卡随修复转为常驻绿）。`mvn` 会照样打 BUILD SUCCESS——绿灯的语义已经被稀释过一次，不能再让它稀释第二次 |
| 0.2 | 备份链路必须产出**非空且可自证**的全量，且当天有一次成功恢复 | `scripts/v2/backup-v2.sh` 在本轮之前会产出 20 字节的空 gzip 并走完 sha256 + manifest（详见 §3.1）。没有可用备份的切换等于把资金事实交给运气 |
| 0.3 | 契约/门禁脚本本身要能被证伪（有变异检验） | 本项目出现过"守卫恒真"和"仪器说谎"多次；只报绿色的门禁等于没有门禁 |

## 1. 代码门禁（每人提交前 + 切换前各跑一次）

> 0.1 从今天起有**机器判据**，不再只靠人记：`assert-surefire-ran.mjs` 的 R6（`--max-skipped=0`，2026-10-18 收紧；全仓已无 `@Disabled`，原两张 W8 卡随修复转绿）
> 在 v2-backend-unit 与 v2-backend-integration 各判一次——细则与依据见 §2.1 第 4 条。

> **快照时效（2026-10-20 复核）**：本节与 §2.1 中标"本轮实测/实测"的数字均为 **2026-09-21 快照**（HEAD=`7d9155b3`），
> **已过期**，不代表当前 HEAD；判据条文以命令现跑读数为准（迁移头 2026-10-20 现读 **95 V / 95 U**）。

```bash
cd server-v2
mvn -o clean test                        # 全 reactor 单测
mvn -o -Pintegration clean test          # 真库/真 broker 的 IT（Testcontainers，需要 docker）
mvn -o spotbugs:check -Pci               # 静态分析 0 条
```

| 判据 | 本轮实测（2026-09-21 03:19Z，HEAD=`7d9155b3`，隔离 worktree） |
|---|---|
| `mvn -o clean test` BUILD SUCCESS | **绿**：全 reactor 11 个模块 **1653 例 / 0 失败 / 0 错误 / 0 跳过**（kernel 21、contracts 7、identity 66、content 98、social 26、commerce 55、money 63、platform 151、infrastructure 654、web 407、bootstrap 105） |
| `-Pintegration` 全绿且 skipped=0 | **仍不成立**：1 例 `@Disabled` 是已登记 P0 卡片（不是失败）。全仓 IT 本轮读数：**35 个 IT 类 / 174 例 / 0 失败 / 0 错误 / 1 条跳过**（HEAD=`7d9155b3`，`mvn -o -Pintegration test` 全 reactor，BUILD SUCCESS）——那唯一一条跳过就是 W8-E2E-P0-3（`V2ConcurrencyGuardIT`），W8 之外没有别的卡片。**这格之后 W8 又加了一条卡片用例**（P0-8：`V2EventBackedE2EIT#indexUpsertDegradesInsteadOfDeadLettering`，带 `@Disabled`），当时写下"重跑该读的数是 175 例 / 2 条跳过"——**那句是推断，现在被实测替掉了**：HEAD=`c37bb208` 的 pristine worktree（`../w8-ci`）跑 `mvn -o -Pintegration test` 全 reactor，真读数是 **37 个 IT 类 / 188 例 / 0 失败 / 0 错误 / 2 条跳过**（BUILD SUCCESS，12:10 min；两条跳过 = P0-3 + P0-8 两张卡片；188 比 174 高出的 14 例来自这中间 W1/W2/W3 并进主干的用例，不是口径漂移），原始逐模块汇总行在 `audit-evidence/w8/ci-gate-wiring-2026-09-21.txt` §F。**逐类读数不在本表里**——它由 `node scripts/v2/run-e2e-suite.mjs` 每轮现打（下一行就是它的一份读数） |
| `-Pintegration` 到底跑了什么（别把它当"全量"） | 它是 `<groups>integration</groups>`：**只跑打了 `@Tag("integration")` 的用例**，所以每轮都是 11 个模块里 10 个报 `Tests run: 0`、IT 全落在 `feige-bootstrap`（`7d9155b3` 那轮 174 例；`c37bb208` 复跑 188 例——逐模块 `0,0,0,…,188` 的原文在证据 §F）。**BUILD SUCCESS + 0 例是可能同时出现的**（`server-v2/pom.xml:220-223` 就是为这个坑写的注释；CI 里那两条命令被这个坑吃过，见 §2.1 末）。⇒ 上面两条命令是**互补**关系，谁都不能替代谁：单测看 1653（`7d9155b3`）/1730（`cb7989b5`），IT 看 174/188。 |
| spotbugs 0 条 | `mvn -o spotbugs:check -Pci` **全 reactor 跑不通**：停在 `feige-platform`（2 条 `EI_EXPOSE_REP` / `EI_EXPOSE_REP2`，都在 `AiApplicationService$AiUsagePage` 的 `List` 出入口上，W4 在飞代码，台账 §27 / §30 / §31 三处早已登记），后段模块因此拿不到读数。**W8 的读数是单模块判的**：`-pl feige-bootstrap` → `BugInstance size is 0 / Error size is 0`（本轮 HEAD=`7d9155b3` 实测）。切换前这 2 条必须归零，**不要用豁免清单把它抹掉**。**HEAD=`c37bb208` 复跑仍是这 2 条**（HEAD=`c37bb208` 的干净 worktree `../w8-sb`，`mvn -o -Pci verify -DskipTests -pl feige-platform -am` → `BugInstance size is 2 / Error size is 0`，两行原文与上面那 2 条逐字同款）⇒ CI 的 v2-backend-unit 在 W4 归零之前会红在这一步；读数判据因此排在它**前面**，见 §2.1 |
| W8 全套（**判据面** = 脚本里 `W8_OWNED` 那 9 个类） | **49 例 / 0 失败 / 0 错误 / 2 条已申报跳过 / 退出码 0**（HEAD=`21884e6b`，隔离 worktree `../w8-cards`；台账 §56.3），判据由 `node scripts/v2/run-e2e-suite.mjs --expected-skips=2 --skip-reason="W8-E2E-P0-3（同键并发错误分类，归 W2） + W8-E2E-P0-8（无 ES 默认形态每次发布产一条死信，归 W3/W5）"` 出；基线 JSON 读数时间戳 `2026-09-21T03:19:36Z`，与 `PERFORMANCE-BASELINE.md` §2 逐格对齐（`node scripts/v2/check-baseline-table.mjs` 在主工作树上跑过 = 绿）；跳过的 2 例仍计入分母。上一轮同一集合是 48 例 / 1 条跳过，多的那 1 例就是本轮 P0-8 的复现用例本身（挂着卡片也进分母）。**同一轮的执行面是 11 类 55 例**：多的 2 类 6 例是 W1 提进 `e2e/` 的 IT，脚本跑了、按类打印了，但按归属不进 W8 的合计（归属混一次的代价见台账 §56.3）。
**同一判据面在 HEAD=`a772a234` 复跑 = 50 例 / 0 失败 / 2 条已申报跳过 / 退出码 0**（执行面 11 类 56 例）——
多的那 1 例是 W3 加进 `V2EventBackedE2EIT` 的 broker 侧 prefetch/并发哨兵（台账 §58），不是 W8 的用例 |
| 同一判据面在 HEAD=`c37bb208` | **9 类 / 50 例 / 0 失败 / 0 错误 / 2 条已申报跳过**。**取数方式和上一格不同，要分清**：不是又跑一轮套件，而是从那轮全量 `-Pintegration`（pristine worktree `../w8-ci`，见 §1 第一格与证据 §F）产出的**真 surefire 报告**里重算，命令是 `node scripts/v2/run-e2e-suite.mjs --recount-only --reports=<那棵树的 feige-bootstrap/target/surefire-reports> --expected-skips=2 --skip-reason=<台账出处>`（它不跑 docker、不跑 mvn，还会打印"最新一份报告写于 …"，读数因此自带是哪一轮）。逐类明细与两种实现算出同一个 50 例的经过在 `audit-evidence/w8/ci-gate-wiring-2026-09-21.txt` §F-4。这格证明的是"判据面在当前 HEAD 上没有回退"，**不替代** `--expected-skips=2` 那条完整判据（真跑一轮才有作用域自证与基线时间戳核对） |
| 新卡片挂 `@Disabled` 之前，必须先证明它在今天的主代码上**红过一次** | 本轮 P0-8 的三次读数都在证据里：①首跑红在"查不到行"（我的 SQL 口径错，`inbox_event` 三列恒为 `-`，见台账 §56.1）；②改成经 `outbox_event` 认领后红在缺陷上（`expected "PROCESSED" but was "FAILED"`，现场 `result_summary=SearchUnavailableException attempts=4`）；③才挂卡片。**只有 ② 那种红才配当卡片证据**，①那种红留着写"为什么这条 SQL 必须这么写"。文件：`audit-evidence/w8/index-upsert-dead-letter-2026-09-21.txt` |
| 修复回归是否**真的有牙**（不是被"改绿"糊过去） | 抽一条做变异检验：把评论正文读取方的 AAD 换成另一套字面量后，`V2ContentSocialE2EIT#detailWithCommentsReadsBackThroughOneAadOutlet` 在详情读上拿到 `500 INTERNAL_ERROR`，同轮其余 8 例仍绿；改回即恢复全绿。**只有"改回前会红"的回归才算收口** |

上面这条**不要改用 `mvn -Dtest='V2*E2EIT'` 代替**：判据面现在是脚本里那份字面清单（`W8_OWNED`），
扫目录扫到多少都不会把它撑大；执行面默认 = 判据面 ∪ 我三个目录现扫到的每个 `*IT`，所以别人提进来的类**照样跑、
照样按类打印**，只是红归他们。通配写法仍然禁用：本工程每个 IT 的包名都含 `.v2.`，一放宽就分不清是谁的判据面。
而 `-Dtest` 被 cmd 吞掉时 mvn 会跑整片 IT 却照样"每个期望类都有报告"。
反过来那一半也补上了（本轮）：**执行面里扫到、却没产生报告的类**会单独点名打印
（`不记我账、也不替他们遮`）——原来只有"判据面缺失"会说话，别人提进我目录的 IT 被改名、
被 `-Dtest` 漏掉、被整类注释掉时没有任何一行会提。它**不判 fail**（归属不在我），取证见证据 §K。
所以"我跑的是 W8 子集"必须是执行器算出来的自证（期望数、缺失数、多余数三个都印），
不能是命令行上的一句愿望。

### 1.1 已知阻断项（全 reactor 编译不过，切换前必须归零）

| 位置 | 现象 | 归属 | 根因 |
|---|---|---|---|
| `feige-web/src/test/.../ai/V2AiControllerTest.java:74` | ~~`new V2AiController()` 无参构造已不存在 → testCompile 失败~~ **已收口**：HEAD=`9090d4f2` 上该测试第 91 行已是 `new V2AiController(ai)`，与被测类唯一的 `V2AiController(AiApplicationService)` 一致（W8 本轮直接读源码复核） | W4（AI 交付面） | `9bff1c74` 把构造器改成要求 `AiApplicationService`，没跟着改测试 |
| `feige-bootstrap/src/test/.../search/SearchDegradedReadIT.java:154` | ~~`permissiveFilter()` 静态引用~~ **已收口**：HEAD=`5f4df8ed` 上 `:88` 已是 `private static PolicyFilter permissiveFilter()`，`-am` 不再被它挡住（本轮复核） | W3/W4 在制品 | 同一批签名变更，后续提交已把 helper 改成静态 |

机制要留着记：**只要有一处上游模块的测试源码编译不过，`-am` 就会挡住所有人的下游门禁**。
归零之前，W8 的取证据做法是在隔离 worktree 里先 `install -Dmaven.test.skip=true` 钉上游主构件、
再单模块编译自己的测试源码（`scripts/v2/run-e2e-suite.mjs` 把这套做法固化了下来），
但这是**取证据的办法，不是放行理由**。

### 1.2 并行会话的环境坑（会伪装成代码问题）

- `~/.m2` 被全体会话共用：别人 `install` 一次，单模块构建就可能报
  `NoClassDefFoundError: com/feige/v2/platform/port/RateLimitDecision`。
  判据：先 `mvn -o install -Dmaven.test.skip=true -pl <模块> -am` 再重跑，若消失即为构件混用而非代码缺陷。
- 本机 shell 是 GBK：Maven 输出要 `iconv -f GBK -t UTF-8` 才看得懂中文断言消息。
  测试源码里的字符串字面量**必须 ASCII**（本项目已因此踩过两次）。

## 2. 契约与交付面门禁

```bash
node scripts/v2/assert-v2-only.mjs        # V1 残留扫描
node scripts/v2/check-schema-catalog.mjs  # 表分类登记 + 租户约束
node scripts/v2/check-contract-sync.mjs   # 契约 ↔ 前端调用点 ↔ Controller ↔ 请求/响应字段
```

| 判据 | 本轮实测（2026-09-21，同一工作树） |
|---|---|
| `assert-v2-only` hits=0 | `mode=v2-tree files_scanned=1007 hits=0 exempted=7` → 通过 |
| `check-schema-catalog` problems=0 | `{"migrations":25,"tables":110,"catalogRows":109,"problems":0}` → 通过 |
| `check-contract-sync` 后端 OK、未登记差异=0 | 契约 116 操作 / 88 路径；前端绑定 110 条、登记未调用 6 条；B 段 29 个 Controller / 112 个 `@*Mapping`；D 段请求体 52/57；E 段响应体 101 条 → 通过 |

注意 `tables=110 / catalogRows=109`：这一格差由 `flyway_schema_history` 不入分类账造成，
`problems=0` 说明守卫认得它。**别把 109 当成"漏登记一张表"去改脚本**，也别反过来把断言放宽。

### 2.1 CI 接线表（哪道门禁真在跑、它的下限是从哪一次实测来的）

`.github/workflows/ci-v2.yml` 里现在有 14 道 V2 门禁（`check-gate-runtime` 现读 `invokedCount=33`，含自检调用；
观测面那批 promtool / 指标对账 / 告警投递的门禁另计，
见 `docs/architecture-v2/OBSERVABILITY.md` 与 R1–R14 那组对账）。**"接进 CI"和"在 CI 里真的会判"不是一回事**——
本轮就是按这个标准重画的：每条下限都要指得回一次带原始输出的读数。

| 门禁 | 跑在哪个 job | 判别力自证 | 判据与下限的依据 |
|---|---|---|---|
| `assert-v2-only` | v2-purity、v2-frontend | — | `hits=0`（exempted=7 是显式豁免清单） |
| `check-schema-catalog` | v2-purity | — | `problems=0` |
| `check-contract-sync` | v2-purity | — | A 侧无断链；E 段"未判分"那 3 条不是绿灯也不是红灯；后端覆盖下限 289（2026-10-22 由 110 上调，只许涨不许跌） |
| `check-sql-shape` | v2-purity | **同 job 另立一步跑 `--self-test`** | 0 违规（现读 15 处 ODKU 站点、3 处自引用列；R3/R4 侧 12 处唯一键分类点、98 个 DDL 唯一索引名） |
| `check-v2-migrations` | v2-purity | 同上（9/9 条符合预期） | V1..V96 连续、回滚一对一、`ignored*=0`（2026-10-22 现读 96 V / 96 U） |
| `check-baseline-table` | v2-purity | — | 表 7 行 × 9 列与 `03:19:36Z` 那份 JSON 逐格一致 |
| `assert-surefire-ran` | v2-backend-unit **和** v2-backend-integration | 同上（**15 条**场景全过；其中三条是"展品"——期望**无违规**，用来展示没有对应那条判据时长什么样；另三条是**参数闸自己**的判别力：打错字母 / 空格写法 / 环境错各一） | 单元：11 个模块都要有本轮报告 + `tests≥1500`（pristine 树实测 1730 例 / 213 份报告，留了 230 例余量）+ `skipped=0`；集成：只点名 `feige-bootstrap` + **类名以 `IT` 结尾的报告 ≥30 份**（现扫 37 个 `*IT.java`）+ `tests≥150` + `skipped=0`（2026-10-18 收紧：原 W8-E2E-P0-3 / P0-8 两张卡已无 @Disabled，全仓 skipped=0） |
| `check-ledger-intact` | v2-purity | 同上（**20 条**场景全过：R0/R1/R2/R3 各配红路径 + 三种"不得误红"的反向对照 + 四条参数/环境三态） | 共享台账（现扫 `docs/architecture-v2/HANDOFF-*.md` + `EXECUTION-STATUS.md`）与基线（CI 用 `HEAD^`）比：**R0** 基线非空、**R1** 行数比例 ≥90%、**R2/R3** 基线里每条 `## N.` / `### N.M` 都要在工作树被认领（先按号+标题、再按号、再按标题，一份工作树标题只许认领一次）。分母随并行会话漂移，**以现读为准**（`2026-09-21 12:5xZ` 读到 71 节 / 330 小节 / 7238 行）。**改标题、整节挪号都不红**（那是 review 的事），**删节、删小节、截断红**。同一 job 的 checkout 因此带 `fetch-depth: 2`——只取 1 个提交时 `HEAD^` 不存在，这条会红在"读不到基线"上（环境的红，不是内容的红） |

七条机制，缺一条就会读错这张表：

1. **门禁的自证与门禁本身是两个步骤**。一次 push 同时复核"被测面没红"和"判据还有牙"；
   只留前者，恒真的守卫能骗过所有人（§0.3 的原始成因就是"接线欠着"）。
2. **`--since` 时间闸（R4）**：容器 runner 的 `target/` 跨轮残留，"有没有报告"和"报告是不是本轮的"
   是两个判据。作业开头先 `date -u | tee "$RUNNER_TEMP/since.txt"`，判据读它。
3. **R5（类名后缀）是本轮仿真逼出来的**：一棵只跑过单测的树，`feige-bootstrap` 有 169 例、模块名也对，
   旧参数组合（只点名模块 + 例数）在它上面**过关**。计数认不出"跑的是哪一类用例"，
   而 surefire 报告文件名带类名 ⇒ 判"IT 真跑了"就去看后缀。原委与三棵树的读数在
   `audit-evidence/w8/ci-gate-wiring-2026-09-21.txt` §B/§C。

4. **R6（跳过上限）把 §0.1 那句一票否决变成机器判据**：R2 的 `tests` 里**含 skipped**，
   一套全挂 `@Disabled` 的套件在 R1..R5 下会一路绿到底（自证里那条"展品"场景就是这个形状：
   12 份 IT 报告、每份 1 例且全跳过，R1/R2/R3/R5 全部过关）。两个后端作业因此都带 `--max-skipped=0`
   （2026-10-18 收紧：原两张 W8 卡已无 `@Disabled`，全仓 skipped=0，上限回到 0）。
   **它是棘轮**：任何新 skip 都会撞线，撞线时要么把卡片转成真用例，要么在 §2.1 登记上限与理由——
   不接受"顺手加个 skip 而判据没人动"。
5. **R7（源文件 ↔ 报告一一对应）替掉了一个手工数字**：集成作业原来靠 `--min-suffix=30` 守"IT 真跑了"，但那份数是**手抄的**——有人新加一个
   `*IT.java` 却从来没被跑到时，份数判据既不会红也不会提醒（R5 只数有多少份报告，不数树里有几个源文件）。R7（`--require-each=IT`）把分母换成"现扫
   `src/test/java` 下有几个 `*IT.java`"，于是这条判据**自动跟着代码走**：加一个 IT 就多要一份报告，删一个就少要一份。实测（证据 §J）：真 IT 树
   37 个源文件 ↔ 37 份报告 = 绿；往那棵树里放一个从没跑过的 `FreshNeverRunIT.java` 立刻红并点名它，而**同一棵树在同一批参数下的 R5
   仍然是绿的**——这条判据的自证里那条展品场景钉的就是这个差。R5 没有删：它管"跑的是不是那一类"（单测树会中），R7 管"那一类的每一个是不是都跑了"，缺一条就漏一族。
6. **开关的名字也要有闸（本轮补的）**：`assert-surefire-ran` 原来只判参数**形状**（`--名=值`），
   于是 `--min-test=1500`（少一个 s）被静默忽略、例数下限那条判据根本没上膛，而退出码照样 0。
   现在两道门禁（`assert-surefire-ran`、`check-ledger-intact`）都按已知开关名单判，不认识的
   一律 exit 2 并给出"是不是想写 --xxx"的猜测；`--self-test` 里各配了三条 spawn 子进程的场景钉住它。
   机制是通用的：**判据不能靠"我记得我传了"**——传错的开关等于没传，而"没传"必须是红不是绿。
7. **共享追加式台账要有"少了什么"的门禁**：`HANDOFF-2026-09-19.md` 是 8 个会话共用的追加式文件，
   同日两起事故把它写坏过（一次整节被抹 `ec7f663a`、一次被收尾脚本截成 **0 字节**，而那个脚本自己
   有两道守卫——两道都救不了被截断的输入）。`check-ledger-intact` 补在这一格，
   但**覆盖面要说实话**：CI 里 `--against=HEAD^` 只看最近一笔，一次 push 里第 3 笔造成的截断它看不到
   （checkout 已把 `fetch-depth` 加深到 2，再深就要付更慢的 checkout 换更宽的窗口）。
   **真正的主力是提交前本地那一跑**（`node scripts/v2/check-ledger-intact.mjs`，工作树 vs HEAD），
   因为两起事故都发生在"写坏之后、提交之前"那一段。

上面七条的原始读数（三棵树对照 + 四条红路径 + planted 源文件 + 台账门禁的真内容红绿对照）都在
`audit-evidence/w8/ci-gate-wiring-2026-09-21.txt`（§A–§L）。

> 同时更正一条：v2-backend-integration 原来那两条
> `mvn test -Dgroups=integration -Dsurefire.excludedGroups=` 是**结构空转**——pom 的
> `<excludedGroups>` 读的是 `${v2.default.excludedGroups}`（`server-v2/pom.xml:223`；属性定义在 38 行），CLI 那个属性名
> 进不了这条配置，实测 `-X` dump 出 `groups=integration` 与 `excludedGroups=integration` 同时成立，
> 排除组胜出 ⇒ 0 条用例选中仍打 BUILD SUCCESS。现在换成 `mvn -B -ntp -Pintegration test`
> （profile 一次清空 excludedGroups、设 groups、把 `**/*IT.java` 加进 includes），与本节 §1 的命令口径一致。

## 3. 数据库与备份前置

### 3.1 备份链路（本轮 P0 修复点）

`scripts/v2/backup-v2.sh` 的四条硬判据，逐条都要有证据：

| 判据 | 本轮实测 |
|---|---|
| 产物字节数 ≫ 空 gzip | 修复前 **20 字节**（mysqldump 已失败仍产出）；修复后 **32959 字节 / 110 张表** |
| dump 内 `CREATE TABLE` 条数 = 库内基表数 | 110 = 110（这一条就是防"空备份"的自证） |
| `binlog-pos.txt` 里有 `pitr_gtid_purged=<uuid>:<区间>` | 有；`--source-data=2` 在 MySQL 8.4 已不再输出 `CHANGE MASTER` 行，GTID 集是唯一锚点 |
| 未上传跨故障域时退 3、导出失败时退 4 | 退 3 与退 4 都由 `recovery-drill.mjs` 的变异检验实测命中（用不存在的库名诱导失败） |

mysqldump 失败的根因也记在这里，避免回退：`--defaults-extra-file` **必须是命令行第一个选项**，
写在 `-h/-P/-u` 之后会被 MySQL 客户端当未知变量直接报错；而 `mysqldump … | gzip` 的管道退出码取的是 gzip 的，
导出失败会被读成"备份成功"。两条都修在 `scripts/v2/backup-v2.sh` 的注释里。

### 3.2 Flyway / 迁移

- `spring.flyway.baseline-on-migrate=false`：V2 是全新库，禁止对未知 schema 做 baseline。
- `spring.flyway.clean-disabled=true`，`validate-on-migrate=true`。
- 判据：`V*` 与 `rollback/U*` 一一对应、版本连续（以 `node scripts/v2/check-v2-migrations.mjs` 现读为准；**2026-10-22 现读 96 V / 96 U**）。`V1..V25（25/25）` 是 2026-09-21 快照，**已过期**，不要把 25 当现行配对要求。
- Hikari 钉死 `TRANSACTION_READ_COMMITTED`：`REPEATABLE READ` 的快照会把幂等重放分支读成 404
  （`MoneyTransactionAtomicityIT` 同键并发用例实测过），切换前不要为了"看起来更严"改掉它。
- 迁移在切换窗口内**只向前**；回滚是"关写入口 + 按快照恢复"，不是 `flyway:undo`。
- **已知不可逆迁移（审计 R-20 登记，2026-10-20）**：`V59__account_phone_aggregate.sql` 删除
  `wechat_binding.phone` 明文冗余列（事实源已迁 `account.phone_ciphertext` / `phone_hmac_index`）；
  `U59` 只能恢复列结构，**被删的历史明文不可恢复**。回滚决策必须同时评估应用层版本（V56 形态的
  语义已变，单回滚 DDL 会让绑定表电话恒为 NULL）。今后破坏性 DDL 一律"先加新列/双写 → 迁移读路径 →
  下一次发布删旧列"，并在本节登记不可逆项与恢复边界。
- **V217 不可逆迁移：删除私信正文明文搜索副本。** `V217__remove_dm_plaintext_search_copy.sql`
  删除 `direct_message.body_search` 当前列值；`U217` 只恢复空兼容列，不能恢复已删除的明文。此次迁移不允许旧应用与新应用副本混跑：写入口冻结后，须先停止并确认所有仍含旧 `body_search` SQL 的 V2 实例已退出，再执行迁移并启动只读写密文的新版本；只有迁移版本、只读健康检查、数据库列清单及消息搜索/销毁冒烟均通过，才可按脚本开写。若任一验证失败，保持停写并按经账本校验的 V2 快照恢复，不得切回仍引用 `body_search` 的旧应用。生产上线前在生产同构快照上记录停写时间、迁移耗时/锁等待、恢复演练结果；备份、离线导出和快照中的旧明文必须按保留策略到期销毁并单独提供外部证据。
- **字符集/排序规则属于环境就绪检查（审计 R-25）**：V2 迁移不逐表写 `DEFAULT CHARSET/COLLATE`，
  依赖库级默认；生产库必须显式钉 `utf8mb4` 且 collation 与 staging 一致（建议 `utf8mb4_0900_ai_ci`）。
  切换前留证：`SELECT @@character_set_server, @@collation_server;` 与
  `SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA='feige_campus_v2';`
  环境间不一致会让唯一键判等/排序行为漂移。
- **发版前必须实跑、且目前尚未实跑的迁移（2026-11-09 登记，属证据缺口不是已知缺陷）**：
  `V169__secondhand_listing_weight.sql`（`secondhand_listing.weight_grams INT NOT NULL DEFAULT 0`）与
  `V170__secondhand_errand_fee_merged_payment.sql`（`secondhand_fee_snapshot.errand_fee_minor`）
  只做过代码层判读，**没有在空库跑过**。切换前在空库与生产快照库各跑一次 `flyway migrate` 并留证：
  `SELECT COUNT(*) FROM secondhand_listing WHERE weight_grams IS NULL;`（应为 0）、
  `SHOW COLUMNS FROM secondhand_fee_snapshot LIKE 'errand_fee_minor';`（应有一行），
  再确认 `U169`/`U170` 在快照库可回滚（回滚演练不碰生产库）。
- **二手支付金额历史审计**：在脱敏生产快照及目标环境执行
  `scripts/v2/audit-secondhand-payment-amounts.sql` 和
  `scripts/v2/audit-secondhand-payment-intents.sql`。分别记录订单与费用快照的缺失/差额，以及仍可收款或已有资金事实的支付单与订单、快照的金额/币种差异。按学校和状态留存原始查询结果；异常支付单逐笔核对渠道实扣、账本、退款和结算。所有待付异常必须处置并复跑至零；已支付异常由财务签署处置结论，不得仅修改订单价、支付单或快照掩盖差异。无目标环境查询与财务签核时保持 no-go。
  另：`V115` 之前必须按 §3.1 先做 `mysqldump user_credit`（`V115:28` 的 `DROP TABLE user_credit` 不可逆）。
  窗口内执行 `pwsh scripts/v2/dump-user-credit.ps1`（2026-11-10 新增）：表已不存在则显式 SKIP 并落证，
  存在则校验 dump 内 `CREATE TABLE` 恰好 1 条 + 落 sha256 与行数锚点；脚本自带
  `--set-gtid-purged=OFF`（不带这一条，把 dump 灌回同一实例会报 GTID overlap，已实测）。
  演练证据与两条路径的实跑记录见 `audit-evidence/pre-v115/README.md`。

### 3.3 恢复能力（没有演练证据 = RTO 只是承诺）

```bash
node scripts/v2/recovery-drill.mjs              # MySQL 全量+PITR、Redis AOF、RabbitMQ 拓扑重建
node scripts/v2/restore-drill.ps1 -SelfTest     # 恢复脚本的只读护栏自检
```
判据与实测输出见 `docs/operations/V2-RECOVERY-DRILL.md` 与 `audit-evidence/w8/`。
`docker-v2/monitoring/rules/v2-alerts.yml` 里的 `V2RestoreDrillOverdue`（>45 天）就是为这件事设的。

## 4. 中间件拓扑与凭据

| 判据 | 说明 / 本轮实测 |
|---|---|
| RabbitMQ 拓扑只认 `docker-v2/rabbitmq/definitions.json` | 演练重建出 16 条队列 + `feige.v2.exchange` + `feige.v2.dlx` + 16 条绑定，与原节点集合逐项一致。其中 8 条 DLX 绑定**必须各自带路由键且键等于目标 DLQ 名**（`feige.v2.dlx` 是 direct）：读成 `fanout` 或读到空键，就是"一条死信复制进全部 8 条 DLQ"的那个缺陷本身（台账 §66，隔离节点实测 1→8） |
| **应用账号必须显式创建** | 实测：`definitions.json` 只有 `vhosts/exchanges/queues/bindings` 四段，**没有 `users`/`permissions`**。从事实源重建出来的节点上账号不存在，应用首连即 `ACCESS_REFUSED`。恢复手册第 4 步就是 `add_user` + `set_user_tags` + `set_permissions` |
| 队列参数不可原地变更 | quorum / `x-single-active-consumer` / `x-delivery-limit` / DLX 任一改动都要走维护窗口删队列重建，否则 `PRECONDITION_FAILED - inequivalent arg` |
| **交换机类型也不可原地变更，而"导入没报错"不是判据** | 实测三段：把新 definitions 直接换到旧节点上重启，日志 **0 条 error**，但 `feige.v2.dlx` 仍是 `fanout`（导入会跳过已存在的交换机，绑定只追加不替换，节点上会同时挂着 8 条空键旧绑定 + 8 条具名新绑定），一条死信仍然复制成 8 份。删交换机要走 `rabbitmqadmin delete exchange name=feige.v2.dlx`——**`rabbitmqctl` 在 3.13 没有 `delete_exchange` 子命令**。DLQ 不在删除清单里：里面的原件是重放唯一的事实源。完整窗口与核对口径见 `docker-v2/README.md` §6/§6.1 |
| `money/trade/job` 三条队列带 SAC | 实测：对它们做 `basic.get` 返回 `405 RESOURCE_LOCKED`。消费侧只能注册真 consumer，任何"手工捞一下看看"的运维动作都不适用于这三条队列 |
| `EVENTS_TRANSPORT` 默认 `memory` | memory 仅供本地单机（投递即成功、重启即丢）。多副本/生产必须显式 `rabbit`，否则 outbox 事件在副本重启后静默消失 |

## 5. 密钥与配置（拒绝式默认，不给兜底值）

- **部署前必设的三项（漏一项就是"能启动、但跑在错的形态上"，且多数不报错）**：
  - `SPRING_PROFILE`：必须显式 `staging` 或 `prod`。缺省是 `dev`（`application.yml:11`），而 dev 段烘焙了一套
    dev-only 密钥（`application.yml:468-474`，含 JWT/AES 与 trust-all）——漏配的表现不是启动失败，而是
    **拿公开可查的 dev 密钥签名**。验收：启动日志的 active profile 不是 `dev`；用另一套密钥调任一受签接口应当验签失败。
  - `EVENTS_TRANSPORT`：多副本与生产必须 `rabbit`。缺省 `memory` = 投递即成功、没有下家、重启即丢（同一形状见 §4 与 §6）。
  - `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED`（`feige.v2.admin.require-configured`）：生产必须 `true`，且**先播种白名单行再打开**，否则启动即拒（见 §5.1 ①）。
- 所有密钥只来自环境变量，`application.yml` 里除 dev profile 外不写明文默认值。
- dev profile 自带一套 dev-only 密钥（且必须能通过 `V2Secrets` 自身校验：AES 解码 32 字节、HMAC ≥32 字节）。
  **测试与 dev 的密钥要和 dev 默认值不同**，否则"配错密钥也能跑绿"。W8 的 E2E 台架就是这么做的。
- prod 只校验密钥形状，**不校验"该启用的是不是真配了"**——所以下面 §6 那一组开关必须逐条人工确认。
- 回调侧自 2026-10-20 起有**应用层** IP 白名单（R-13：`CallbackIpAllowlistFilter` 读
  `feige.v2.payment.callback-ips`，fail-closed：未配置 = 回调全部 403）；平台证书/渠道签名验签仍是
  报文真实性判据，两者互不替代。部署接线与切换前置见 §5.1「R-13 部署前置」。
- 管理后台 IP 白名单表（`admin_ip_whitelist`）自 2026-10-20 起支持"空表拒绝启动"
  （`feige.v2.admin.require-configured`，prod profile 默认 true）：**生产必须先播种白名单行**，
  否则启动期直接拒绝启动；staging 部署清单显式 false 维持旧行为。见 §5.1。
- XFF 信任由 `server.forward-headers-strategy=native` 的 RemoteIpValve 承担：生产代理必须落在
  其默认内网网段正则内（否则限流按代理 IP 归集，等于全局限流）；跨网段部署时用
  `server.tomcat.remoteip.internal-proxies` 覆写。2026-10-18 从 `framework` 改回 `native`
  （framework = Spring ForwardedHeaderFilter，不校验可信代理、取 XFF 最左值，客户端可伪造来源 IP；
  nginx 侧已同步把 X-Forwarded-For 覆写为 `$remote_addr`）。不存在 `TRUSTED_PROXY_PREFIXES` 这个开关
  （2026-10-13 清理：全仓无消费方，连同 compose 强制要求一并删除）。

### 5.1 R-13 部署前置（2026-10-20 安全整改，切换前必须逐条打勾）

> 应用层代码由安全整改完成并测试；**没有部署侧接线就是发布阻断**：重建 staging 会因 admin 白名单
> 空表拒绝启动，回调会全 403 且没有任何部署面开关。两个键的完整落点：compose（
> `docker-v2/docker-compose.yml` backend env）、`docker-v2/.env.example`、k8s 两个 overlay 的
> `backend-config-patch.yaml`；静态对账由 `scripts/v2/verify-deploy.ps1` 的
> 「R-13 部署接线（白名单/回调）」判据守住。本轮验证输出归档在
> `audit-evidence/20261020-r13-deployment-wiring/`（compose config + verify-deploy 两环境）。

- [ ] **① 管理后台白名单播种 + 强校验打开**：生产/切换演练必须：① 用 DBA 授权的库直连播种
  至少一条学校/运营出口网段，**再**置 `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=true`（k8s production
  overlay 已显式 true；compose 侧用 `.env` 覆盖，模板默认 false 是 staging 基线）。顺序反了会启动即拒
  （`AdminIpWhitelistStartupCheck`）。
  播种示例（`id` 为 BINARY(16) 的 **UUIDv7**，32 位十六进制；MySQL 8.4 的 `UUID()` 是 v1 会被
  `PublicId` 校验拒绝，须用支持 UUIDv7 的应用/工具生成后替换下面占位值）：
  `INSERT INTO admin_ip_whitelist (id, cidr, note) VALUES (X'0192a1b2c3d4e5f60718293a4b5c6d7e', '203.0.113.0/24', 'prod admin egress');`
  验收：`SELECT COUNT(*) FROM admin_ip_whitelist;` ≥ 1；启动日志无空表拒绝；管理端
  `GET /api/v2/admin/security/ip-whitelist` 能列出该行（**先确认访问来源 IP 已在该网段内**，
  否则管理端会被 V88 过滤器 403 锁在外面——首次部署需要 DBA 直连，这是刻意保留的闸）。
  staging 若做同样演练：先播种、再显式改 true；默认保持 false 以免重建 staging 起不来。

- [ ] **② 回调源 IP 双白名单同源注入**：把微信支付/天阙官方公告的真实回调 CIDR 注入
  `PAYMENT_CALLBACK_IPS`（应用层 `CallbackIpAllowlistFilter`；compose `.env` 或 k8s 部署时 patch
  ConfigMap），**同时**把同一组 CIDR 写进 `docker-v2/nginx/includes/callback-ip.inc` 的 `allow` 行
  （边缘第一层；该文件手写、不读 env，当前只有 `deny all` 占位）。**空 = 回调全部 403**（fail-closed
  设计，不是故障）；k8s 侧已新增独立 Ingress `feige-v2-callbacks`
  （`k8s-v2/overlays/production/callbacks-ingress.yaml`），把同一组 CIDR 注入其
  `nginx.ingress.kubernetes.io/whitelist-source-range` 占位；未替换时 `verify-deploy.ps1 -Environment production`
  的 **R-13b** 判据会 FAIL（清单接线、三层同源与验收命令见
  [`V2-EXTERNAL-BLOCKERS.md`](./V2-EXTERNAL-BLOCKERS.md) §7）。
  验收：用渠道 sandbox/官方回放向 `/api/v2/callbacks/wechat/pay` 发一请求 ⇒ 白名单内 2xx/验签失败
  4xx 且非 403；非白名单源 ⇒ 403；**三处** CIDR（应用层/compose nginx/k8s ingress）逐条一致
  （记录来源公告 URL + 日期进发布说明）。

## 6. 能力开关：切换前必须逐条有决策记录

| 键 | 缺省 | 留空的真实后果 |
|---|---|---|
| `feige.v2.cache.enabled` | `false` | 走拒绝式实现：详情/投影一律 503，**不是**"零缓存全量穿透 MySQL"。要么开，要么接受 503 |
| `feige.v2.events.transport` | `memory` | 见 §4：多副本必须 `rabbit` |
| `spring.rabbitmq.listener.simple.prefetch` / `concurrency` / `max-concurrency`（**这三行是开关**） | `16` / `${RABBIT_CONCURRENCY:2}` / `${RABBIT_MAX_CONCURRENCY:8}` | 自台账 §58 起有消费方：V2 的事件消费容器由 Boot 自动装配的 `rabbitListenerContainerFactory` 造（`V2EventConsumerConfiguration#eventConsumerContainers`），改了 yml 就真的改运行时。发布后复核用 broker 侧读数而不是 Java 侧（Spring AMQP 这两项没有 public getter）：`docker exec feige-v2-rabbitmq rabbitmqctl list_consumers -p / queue_name prefetch_count --no-table-headers` —— 每条已登记队列应出现 `concurrency` 行、每行 prefetch 等于 yml 值；读到 250/1 说明容器又被手搓回去了。常驻哨兵 `V2EventBackedE2EIT#listenerConsumersCarryConfiguredPrefetchAndConcurrency` |
| `spring.rabbitmq.listener.simple.acknowledge-mode`（**这不是开关**） | — | 唯一被代码钉住的一项：`V2EventConsumerConfiguration:125` 的 `setAcknowledgeMode(MANUAL)`（`cf4700c9`）覆盖 yml，因为监听器自己按 `RabbitAckProtocol` ack/nack——AUTO 下每条消息都会被容器再 ack 一次，broker 以 406 `unknown delivery tag` 关通道。写这行 yml 只为让读配置的人看到"这里期望 manual"，改它不会改变行为（`V2EventConsumerConfigurationTest` 用"AUTO 工厂也必须改回 MANUAL"钉住这一点） |
| `feige.v2.search.enabled` | `false` | 搜索是双条件（容器 + 此键）。只起容器不开此键 → 搜索 503 |
| `feige.v2.ratelimit.rules` | `[]` | `enabled=true` 但规则为空 = 不过滤任何路径（只保留机制）。上线要显式配档位；配错 scope 会在首个请求上显式报错 |
| **（V71 必须配的限流规则）** | — | 以下端点**必须**在 `rules` 里配限流，否则验证码 BCrypt DoS（每请求 ~100ms CPU）和密保挑战刷表是真攻击面：`/api/v2/auth/captcha`→`login` 档位；`/api/v2/auth/password-reset/challenge`→`login`；`/api/v2/auth/password-reset/confirm`→`login`；`/api/v2/auth/security-questions`→`admin-write`。参考：`/api/v2/auth/login`→`login`（`V2RateLimitE2EIT` 有实测）。**没有这些规则 = 验证码/找回在现网裸奔给暴力穷举** |
| `feige.v2.payment.wechat.enabled` | `false` | 置 true 时五项缺一即启动失败；`merchant-tenants` 与 `tenant-merchants` 两向不一致时装配期失败（`MerchantRouting`） |
| `feige.v2.payment.wechat.*` 键名 | — | 必须与 `V2MoneyConfiguration.V2WechatPayProperties` 逐字对应：`@ConfigurationProperties` 默认忽略未知键，写错不报错、只静默拿 null |
| `feige.v2.release.minimum-client-version` | `2.0.0` | 低于此版本的客户端拿 426 `CLIENT_UPGRADE_REQUIRED` |
| `feige.v2.release.write-frozen` | `false` | 切换窗口冻结写入的总开关（k8s 形态的停写依赖 Java 侧闸门实现，见 `k8s-v2/README.md` 第 6 节） |
| `feige.v2.identity.captcha-required`（V71） | `true` | 登录图形验证码闸。**生产/staging 保持缺省 true**；置 false 的唯一合法场景是集成测试台架（`V2EndToEndFixture`，台架读不出图里的码）。误关的后果：登录接口对自动脚本裸奔（仍有限流兜底，但少了人机判定） |
| **（V71 密保找回）** | — | 不是开关而是流程：V71 三张表（`auth_captcha`/`account_security_question`/`auth_reset_challenge`）上线后，用户先在「账号安全 → 密保问题」登记 2-3 题，之后才能自助重置。**未登记密保的账号走找回会得到 409**（显式引导找管理员，不是故障）。管理员代重置仍走 `POST /admin/users#RESET_CREDENTIAL` |
| **（V72 细粒度 RBAC）** | — | 上线即生效：内置角色权限集固定（`SCHOOL_ADMIN`/`PLATFORM_ADMIN` 全量、`MODERATOR` 论坛 4 键、`FINANCE_OPERATOR` 3 键）；自定义角色由各校管理员在「角色与权限」页自建。切换前决策：是否为既有管理账号指派自定义角色（不指派 = 维持内置全量，无行为变化）。权限变更服务端 ≤30s 生效（缓存），前端菜单刷新页面后更新；越权尝试看 `operation_audit` 的 `identity.permission.denied` DENY 行 |
| **（没有这个开关）** 学生认证材料存储 | — | 自助认证不是"开关没开"：`VerificationEvidencePort` 装配里唯一的实现是拒绝式类（`V2IdentityConfiguration#verificationEvidencePort`），两条自助方式都要求上传材料 → `POST /api/v2/verifications` 恒 503、审核队列恒空、**现网没有任何账号能成为 `VERIFIED`**，`VERIFIED_ONLY`/`VERIFIED_SAME_SCHOOL` 等价关闭。要开放它缺的是真实适配器（`@Primary`）+ 桶与 ACL，不是配置项（实测见运维手册 §1.7） |
| 管理员二次因子 | 无密钥可配 | 高风险动作未绑定 TOTP 即 403 `AUTH_MFA_REQUIRED`。切换前逐个确认待用的管理账号已完成 `mfa/enroll → mfa/verify`，否则上线第一天所有审核/封禁/策略动作全红 |

## 7. 网关与客户端

- 交付面前端必须带 `X-Client-Version`，否则被网关闸门挡在 426（**不是 401**）。
  本轮真进程冒烟里出现过"把 426 当鉴权失败排查半天"的情形，排查顺序：先看状态码是不是 426、再查 `X-Feige-Trace-Id`。
- 公开路径来自 `PUBLIC_OPERATIONS` + `DEFAULT_PUBLIC_PATHS`，新增匿名接口必须同时改契约与这两处，否则 401。
- 错误信封是 `ApiErrorEnvelope`：404/405/415 都有映射，`traceId` 必备。

## 8. 观察窗口与回滚判据

窗口长度、采样与看板见 `docs/architecture-v2/OBSERVABILITY.md` §5；
`scripts/v2/blue-green-deploy.ps1`（W4 归属）按 `v2-alerts.yml` 的 6 条 PromQL 轮询。

**任一命中即关写入口**（不是"继续观察"）：

| 告警 | 判据 |
|---|---|
| V2LedgerImbalance | `increase(feige_v2_ledger_imbalance_total[5m]) > 0` |
| V2PaymentCallbackSignatureFailure | 验签失败率 > 1% for 3m |
| V2TenantMismatchRate | 命中率 > 2% for 5m |
| V2InboxPayloadConflict | > 0（同 eventId 不同 payload = 重放被篡改） |
| V2DeadLetterOpen（资金类） | 新增死信 or DLQ 非空 |
| V2DlqNotEmpty（**所有** V2 死信队列，不只资金） | `rabbitmq_queue_messages_ready{queue=~"feige\\.v2\\..*\\.dlq"} > 0`，`for: 1m`，critical。**注意它可能是唯一会响的那条**：quorum 队列 `x-delivery-limit` 到数后由 broker 收走原件，`dead_letter_event` 与读它的 `V2DeadLetterOpen`/`V2DeadLetterOpenBacklog` 全程静默，且这类原件**重放不回来**（台账 §56.7 / 卡片 P0-8） |
| V2OutboxOldestAgeExceedsRPO | `feige_v2_outbox_oldest_pending_seconds > 300` |
| 消费期日志哨兵（**没有指标**，窗口内人工查一次） | 应用日志里 `unknown delivery tag` 必须为 **0** 条。ack 模式没有任何断言能看见（台账 §50.3 已论证），这是目前唯一可复核的替代。W8 侧的两个读数：HEAD=`c65fe29c` 的 W8 全量 = 6 条；`cf4700c9`（MANUAL ack）进 HEAD 后的 `7d9155b3` 同一套全量 = **0 条** |

> **自我更正（本轮先写错过一条）**：我原本在 §8 写"非资金类死信没有告警、`V2DeadLetterOpen` 只盯资金队列"——那是**只按名字 grep `DeadLetter`** 就下否定性结论。按能力再查（队列名正则）才发现 `docker-v2/monitoring/rules/v2-alerts.yml:173` 的 `V2DlqNotEmpty` 覆盖 `feige.v2.*.dlq` 全部死信队列，指标由 rabbitmq prometheus 插件供（`prometheus.yml:28` 的 `feige-v2-rabbitmq` job，`rabbitmq:15692`）。真缺的不是告警，是**成因**：`inbox_event.result_summary` 只存异常类名（台账 §50.5-3），而本轮在事件 E2E 里量到 `feige.v2.search.dlq` 混着**真实事件**的原件（用例按 event-id 认领自己那条，其余计数打出；`foreign=1`，`event_id` 前 8 位 `01a0c1f8`）——这条会被叫醒，但要人去看才知道为什么。归 W5（事件总线）查成因。

回滚的唯一处置是「保持/恢复关闭 V2 写入口」+「按经账本校验的 V2 快照恢复」：
**不实现蓝绿、不实现影子流量、不回切旧运行环境**。差异不自动抹平，只出报告与人工后续动作（反向分录、`event_replay_request` 授权重放）。

## 9. 证据归档

| 内容 | 位置 |
|---|---|
| 恢复演练原始输出 | `audit-evidence/w8/recovery-drill.txt` |
| 性能基线原始 JSON + 复现口径 | `audit-evidence/w8/v2-load-report.json`、`docs/architecture-v2/PERFORMANCE-BASELINE.md` |
| 契约/门禁快照 | `audit-evidence/w2/gates-2026-09-21.txt`（契约/门禁）、`audit-evidence/20261018-gates-and-audit/`（2026-10-18 门禁电池；`w8/` 只有 4 个文件，**没有** `gates.txt`） |
| E2E/IT surefire 报告 | `server-v2/feige-bootstrap/target/surefire-reports/`（切换前把对应轮次归档进 `audit-evidence/`） |
| 台账登记 | `docs/architecture-v2/HANDOFF-2026-09-19.md` 最新一节 + `EXECUTION-STATUS.md` |

## 10. 签核

| 角色 | 项 | 结论（通过/阻断/带条件通过） | 签名/时间 |
|---|---|---|---|
| 后端 | §1 代码门禁 + §3 迁移 | | |
| 资金 | §3.1 备份自证 + §3.3 恢复演练 + §8 前四条 | | |
| 运维 | §4 拓扑与凭据 + §5 密钥 + §6 开关 | | |
| 前端 | §2 契约同步 + §7 客户端网关 | | |
| 测试 | §0.1 skipped=0 + §2 全门禁 + 性能基线不劣化 | | |

> 带条件通过必须把条件写进 `HANDOFF` 台账的未收口表，不能只写在签核格子里。
> 五角色签核的前置证据包、签核记录模板与留痕方式见 [`V2-EXTERNAL-BLOCKERS.md`](./V2-EXTERNAL-BLOCKERS.md) §2。
>
> **部署/审批流水线（R-01，2026-10-20 补）**：仓库侧骨架
> [`.github/workflows/cd-v2.yml`](../../.github/workflows/cd-v2.yml) 已存在——仅 `workflow_dispatch`、
> deploy job 级 `if: vars.V2_DEPLOY_ENABLED == 'true'` **默认关闭**、输入 `environment`/`image_digest`
> （必填）/`dry_run`（默认 true）、使用 GitHub Environment 承接 required reviewers。
> 启用前置（`V2_DEPLOY_ENABLED`、`KUBECONFIG_BASE64`、Environments reviewers）与**未执行事实**
> 见 [`V2-EXTERNAL-BLOCKERS.md`](./V2-EXTERNAL-BLOCKERS.md) §1.1/§1.3。**签核前不得把"流水线文件存在"
> 当成"部署已验证"**：R-01 的闭环证据仍以该手册 §1.6 的实测材料（含 cd-v2 成功 run URL）为准。

## 11. Current closure gate (2026-09-26)

The repository has a single command for the remaining high-risk closure work:

```text
node scripts/v2/run-closure-gates.mjs --json
```

The result is intentionally three-valued:

| Status | Meaning | Release decision |
|---|---|---|
| `PASS` / exit `0` | All configured checks completed successfully | May proceed only with the other checklist approvals |
| `FAIL` / exit `1` | A repository or runtime assertion failed | Block release and remediate |
| `BLOCKED_EXTERNAL` / exit `2` | A real dependency, credential, staging endpoint, or Docker-backed environment is unavailable | Block release; do not convert to pass |

The gate writes a timestamped `closure-summary.json` under
`audit-evidence/closure/`. The current local run is expected to remain blocked:
production credentials and callback CIDRs are not injected, Docker is unavailable,
and no authenticated staging base URL is configured. This is evidence of the
release blocker, not evidence of production readiness.

The payment harness (`scripts/v2/payment-sandbox-harness.mjs`) and product
acceptance harness (`scripts/v2/product-acceptance.mjs`) deliberately separate
fixture-only checks from external acceptance. A fixture result cannot satisfy the
WeChat callback, refund, withdrawal, reconciliation, notification, or real-device
acceptance rows in this checklist. The Docker-backed recovery and alert harnesses
likewise report `BLOCKED_EXTERNAL` until their real environment is available;
their timestamped manifests are retained under `audit-evidence/recovery/` and
`audit-evidence/alerts/`.
