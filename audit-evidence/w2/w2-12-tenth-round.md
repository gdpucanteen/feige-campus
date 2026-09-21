# W2 第十轮（2026-09-21）：提现冻结在真库里从来就没落成过——检查点 CAS 按槽位发，而一行只有一列 version
> 同一条查询链上又挖出两处：三处资金 IT 的事务边界是空的（§7）；对账侧把分录倒着走 ⇒ 健康账户一律报断链（§8）。

基线：主树 HEAD 现取（本轮开工时 `7b3e8faa`），全部读数跑在临时工作树 `.w2r10`（HEAD + 我名下文件）里。
台账记 **§68**（先记的 §66 被 W3 的死信拓扑轮抢走、§67 又被另一路抢走——写前重扫过一遍才落号）。

---

## 1. 缺陷：`LedgerAccountCas#advanceCheckpoints` 逐槽位各发一条带版本谓词的 UPDATE

### 1.1 事实链

| 环节 | 事实 | 出处 |
|---|---|---|
| 库的形状 | `ledger_account` 一行同时放 `balance_minor` 与 `frozen_minor`，却只有**一列** `version` | `V2__v2_money_and_audit.sql`：`balance_minor`/`frozen_minor`/`version BIGINT NOT NULL DEFAULT 1` 三列同表，`version` 只有一列 |
| 读侧 | 同一账户的 AVAILABLE 与 FROZEN 两个槽位，检查点版本读的是**同一个** `version` | `JooqLedgerRepository:260-266` |
| 写侧（缺陷） | `advanceCheckpoints` 遍历 `posting.endingBalances()`（键是 `AccountSlot`），**每个槽位各发一条** `UPDATE … SET <col>=? , version=?+1 WHERE id=? AND version=?` | 修复前 `LedgerAccountCas:61-83` |
| 于是 | 同账户双槽位的一笔转移：第一条把版本推到 v+1，第二条的 `version = v` 谓词恒 0 行 ⇒ `OPTIMISTIC_LOCK_CONFLICT` | 真库实测，见 §3 |
| 更坏的还在后面 | `JooqLedgerRepository#append` 是"先插分录、后推检查点"，冲突后 `LedgerApplicationService#post` 在**同一批业务事实**上重试 ⇒ 重试撞上自己刚插入的 `uk_ledger_business_event` ⇒ 走 `replayOrDuplicate` ⇒ 返回 `replayed=true` | `JooqLedgerRepository:363-379`、`LedgerApplicationService:79-96,106` |
| 调用方视角 | `WalletApplicationService#requestWithdrawalInTx` 见 `frozen.replayed()` 就抛 `LEDGER_ENTRY_DUPLICATE` ⇒ **`POST /api/v2/withdrawals` 每一次都失败**，而且失败原因是"你自己刚插的分录" | `WalletApplicationService:179-183` |

这就是 `project-cross-stack-defect-traps` 第 2 条留下的账本版陷阱：内存替身给 AVAILABLE/FROZEN **各自的**版本号，
所以 1600+ 例单测年年绿；真库里那条路径从来没通过。本轮把它跑成红→绿。

### 1.2 改法：按账户合并成一条 UPDATE

`advanceCheckpoints` 先按 `accountId` 把本批终值分组，一条 `UPDATE` 里同时 `SET balance_minor=?, frozen_minor=?`，
`WHERE id=? AND version=?` 只判一次、只推一次。两点保留原设计的口径：

- 调用方没带某槽位的检查点版本 ⇒ 该槽位跳过（沿用"显式让步，绝不猜版本号"）；
- 同账户各槽位带回来的版本号**彼此不一致** ⇒ 抛 `OPTIMISTIC_LOCK_CONFLICT` 并说明"读的是同一行，
  只能是基线已撕裂"——这是新增的判据，因为合并成一条之后，不一致再也没法靠"发两条"糊过去。

## 2. 顺带把替身改成按行版本建模

`InMemoryPorts.Ledger` 的检查点版本改挂 `Map<PublicId accountId, Long>`，`Checkpoint` 自己的 `version` 字段删掉
（真库里没这列，留着就是第二个真相）。**仍然与真库不同的一处，写在类注释里没藏**：真库"风控冻结标志"的 CAS
与"检查点推进"共用同一列版本，本替身仍分开计数。
说明白它买到什么：替身不再提供真库不存在的语义，因此任何依赖"每槽位独立版本"的写法会在单测里就暴露；
但**它不能替真库证明"同账户多槽位只推一次版本"**——那条只能靠 §3 的真库用例。

## 3. 用例与变异

新增真库用例 `MoneyLedgerVerticalSliceIT.sameAccountTwoSlotTransferLandsOnOneRowUpdate`
（Testcontainers MySQL 8.4 + 真 `JooqLedgerRepository`/`JooqUnitOfWork`）：注资 3000 后冻 1200，
判 `appliedNow()==true`、AVAILABLE=1800、FROZEN=1200、两槽位检查点版本相等、
`ledger_account.version==2`（开户 0 → 注资 1 → 冻结 1，同一批只推一次）、该业务事件恰好 2 条分录。

| 变异 | 结果 | 现场 |
|---|---|---|
| 修复前（逐槽位发两条）真库 | 红：`appliedNow()` 期望 true 实为 false | `Expecting value to be true but was false` @ `MoneyLedgerVerticalSliceIT:231` —— 即"被自己上一轮的分录判成重放" |
| **M3** 行版本推进量 `+1` 改 `+2` | 红：`expected: 2L but was: 4L` | 钉住"一条 UPDATE 只推一次版本"的计数，不是装饰性断言 |
| 修复后 | `Tests run: 5, Failures: 0, Errors: 0` | 同文件其余 4 条不受影响（本轮终态 6/6，见 §8.3） |

## 4. 那条"并发下丢资金事实"的读数：本轮查清了，它是量具造出来的

三线程各自独立连接（`connection_id` 实测互不相同：31/32/33），同一账户各冻 100，在**当时的装配**下跑完：

```
outcomes = [33:replayed, 32:applied, 31:replayed]
ledger_account = {balance_minor=900, frozen_minor=100, version=2}      ← 只推进了一笔
money_ledger_entry（从另一条连接读，即已提交）= it:cfreeze:0 → 2 行, :1 → 2 行, :2 → 2 行
```

登记时我给过两个候选因（边界没兜住重试 / `append` 的重放判据太宽），并把"单线程可判定版"写成下一步。
本轮真去做了那个单线程判据（§7），结论是**两者都不是**：因 1 成立、而它成立的原因是**IT 装配根本没有事务边界**——
每线程第一次尝试的分录被自动提交，重试于是撞上自己上一轮插入的 `uk_ledger_business_event`，
才显出"被报成重放"。生产形状（`ThreadLocalTransactionProvider`）下第一次尝试真回滚，重试重读基线，
三笔各自都是新事实。也就是说：**这条"资金事实被吞"的读数从来不是产品行为，而是量具假象**；
而它把我引到的那两处真缺陷（§7 的空边界、§8 的推导方向）比它本身值钱。

同一判据在装配修好后落成常驻用例 `concurrentFreezesOnOneAccountAllLand`（§8.3 有它的读数）：
三笔并发冻结 `appliedNow()` 全 true、FROZEN=300、AVAILABLE=2700、`version=4`、每笔恰好两条分录、
独立重算与检查点一致。

我一度以为是第三种（共享 `DSLContext` 让线程挤在同一条连接上，跨线程看得见未提交行），
**这个假设被自己的实验否证**：把探针里"事务之外先读一次 `connection_id()`"去掉、每线程一套独立装配之后，
结果一模一样（`[replayed, replayed, applied]`）。教训照旧：假设要拿测量杀，不能靠讲道理——
这一条本轮又演示了一次：杀掉它的不是我更仔细地推理，而是那条单线程判据。

## 5. 一处自伤（记下来）

摘 §4 那条并发用例时，切片锚点跨过了 HEAD 里既有的"退款单幂等"用例，把它一起删了 14 行。
发现后按 `git show HEAD:<file>` 重建，只重放我自己的新增（diff 现为 `43 + / 0 -`），并复跑该类 5/5。
⇒ 用"从 A 删到 B"的方式摘代码，必须事后用 `git diff --numstat` 证明删除行数为 0。
（终态这个文件的 numstat 是 `107 + / 2 -`，那 2 行删除是本轮**有意**换掉的
`import org.jooq.impl.DSL;` 与 `var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);`（§7 的装配修正），
不是又一次切片误删——规则的判据是"删除行必须逐行说得清是谁的"。）

## 6. 门禁读数（`.w2r10` = HEAD + 我名下 8 个文件；终态一次跑完，两边逐字节 `md5sum` 核过）

| 命令 | 读数 |
|---|---|
| `mvn -o test`（全 reactor） | **BUILD SUCCESS / `UNITS_EXIT=0`**（60 s），11 个模块合计 **1680 例 0 红 0 错**：kernel 21、contracts 7、identity 66、content 98、social 26、commerce 57、**money 67**（+1 条本轮新增）、platform 151、**infrastructure 660**、web 410、bootstrap 117 |
| `mvn -o -Pintegration test`（全 reactor，真库 IT） | **BUILD SUCCESS / `IT_EXIT=0`**。feige-bootstrap **193 例、0 红 0 错、2 skip**（上一轮同一命令是 192，多的那条就是 `concurrentFreezesOnOneAccountAllLand`），其余 10 个模块各 0 例——不是漏跑：**全仓 37 个 `*IT.java` 全在 feige-bootstrap**（`find` 实测），其余模块本就没有带 `@Tag("integration")` 的用例 |
| 其中资金族真库 IT（终态逐类读 surefire XML） | `MoneyLedgerVerticalSliceIT` **6**、`MoneyJobLeaseAndTopUpIT` 8、`MoneyTransactionAtomicityIT` 3、`MoneyReadPathsIT` 3、`MoneyTopUpBizChainIT` 4、`V2MoneyE2EIT` 6、`MoneyContextWiringTest` 4 —— 全部 `failures="0" errors="0"`，即**三处装配改成生产同构 + 分录方向归一之后，资金族每条真库路径都没有回归，也没有一条原先是靠"不回滚"蒙过去的** |
| `mvn -o -Pintegration test -pl feige-bootstrap -am -Dtest=MoneyLedgerVerticalSliceIT` | **6/6 全绿**（本轮的红→绿就在这条上判；改装配前它红在 `chainBroken`） |
| `mvn -o test -pl feige-money,feige-infrastructure -am` | BUILD SUCCESS：money **67**、infrastructure **660**（此前一处把 infrastructure 抄成 666，已按日志读数改回） |
| `mvn -o -Pci spotbugs:check -pl feige-money,feige-infrastructure -am -Dspotbugs.failOnError=false` | **feige-money 0、feige-infrastructure 0**（18:19 的报告，读 `target/spotbugsXml.xml` 的 `<BugInstance>` 计数，不看退出码——带 `failOnError=false` 时退出码不作为）；`feige-kernel/contracts/identity` 各 0。同图里 **feige-platform 2 条 `EI_EXPOSE_REP`/`EI_EXPOSE_REP2`（`AiApplicationService:528`）是 HEAD 上既有的红**，归属不在本轮，未动 |
| `node scripts/v2/check-v2-migrations.mjs` | `{"migrations":28,"rollbacks":28,"latest":"V28","problems":0}`（本轮无迁移，§8.4 那条要迁移的登记为后续） |
| `node scripts/v2/assert-v2-only.mjs` | `mode=v2-tree files_scanned=1040 hits=0 exempted=7` 通过 |
| `node scripts/v2/check-sql-shape.mjs` | 6 文件 7 处 `ON DUPLICATE KEY UPDATE`，1 处更新式引用列本身 ⇒ **0 违规**（本轮没写新 SQL 形状，`LedgerAccountCas` 那条合并 UPDATE 走的是普通 `SET … WHERE version=?`） |
| `node scripts/v2/check-schema-catalog.mjs` | `{"tables":110,"catalogRows":109,"orphanTables":20,"orphanCeiling":20,"problems":0}` 通过 |
| `node scripts/v2/check-contract-sync.mjs` | **在 `.w2r10` 里跑不了**（`异常：无法解析 YAML：请先在仓库根执行 pnpm install`——pnpm 工作区的 `yaml` 软链只存在于主树），改到主树跑通：`契约 116 个操作 / 88 条路径`、`B 后端：OK —— 29 个 Controller 文件，112 个 @*Mapping 已比对`、`通过：A 侧无断链，未登记差异 0；backend=OK、B2 无处理器 4 条（上限 4）`。本轮零 OpenAPI/前端改动，这条只是确认没旁证被打破 |

一次误判也记下来：读门禁日志时我把一段 GBK 乱码看成"commerce 有 2 条 error"，差点写成"最终 IT 面不干净"。
用 `grep -a "Errors: 2" *.log` 与逐日志 `<<< (FAILURE|ERROR)!` 计数（三份终测日志均为 **0**）复核后确认是我看错了。
⇒ 乱码日志里的数字要按字节重取，不能靠眼看排版。

## 7. 顺带查出的第二条：三处资金 IT 的"事务边界"是空的

判据（单线程、可判定，就是 §4 里登记的那条下一步）：`JooqUnitOfWork#inTransaction` 里
`INSERT` 一行 → 抛 `OPTIMISTIC_LOCK_CONFLICT` → **换一条连接**数这一行（0=真回滚，1=边界是空的）。
真容器（Testcontainers MySQL 8.4）实测四种装配：

| DSLContext 装配 | 剩下的行 | 判读 |
|---|---|---|
| 非池化 `DriverManagerDataSource` + `DSL.using(ds, dialect)`（`MoneyLedgerVerticalSliceIT` 原本用的） | **1** | 不回滚 |
| 池化 Hikari(READ COMMITTED) + `DSL.using(ds, dialect)`（`MoneyTopUpBizChainIT` 原本用的） | **1** | **池化不买账**，照样不回滚 |
| 非池化 + `ThreadLocalTransactionProvider` | 0 | 回滚 |
| 池化 + `ThreadLocalTransactionProvider`（= 生产 `V2JooqTransactionConfiguration#jooqTransactionProvider` 逐字同构） | 0 | 回滚 |

事实与口径：
- `JooqUnitOfWork#inTransaction` 是 `dsl.transactionResult(ctx -> action.get())`——action 用的是**外层** DSLContext，
  所以只有事务连接按线程绑定（`ThreadLocalTransactionProvider`）时，那条 `INSERT` 才真的在事务里。
- `V2TestSchemas.pooledDataSource` 的注释早就写着"事务回滚类 IT 一律用本方法 **+ ThreadLocalTransactionProvider** 组装"，
  钱的那几处只做了前半句；`MoneyJobLeaseAndTopUpIT` 的注释更是直接写着"真库用例一律用真事务边界"。
  ⇒ 又一次"注释把没配的东西说成配好了"（与 §66.8 同族）。
- 收口方式：`V2TestSchemas.transactionalDsl(DataSource)`（唯一出口，javadoc 带上表四种读数），
  资金三处 IT（`MoneyLedgerVerticalSliceIT` / `MoneyTopUpBizChainIT` / `MoneyJobLeaseAndTopUpIT`）改用它。
  改完三条 IT 全绿（读数见 §8.3 与 L 段），说明**它们原有的断言没有一条是靠"不回滚"蒙过去的**——
  这条判据本身比修复更值得记：如果改完出现红，那就是一条被空边界掩盖的缺陷，得单独查。

**同族未收口的（登记，不代改）**：按"注释/用例名声称回滚或原子性"筛 IT，`IdentityVerticalSliceIT`
同样是 `DSL.using(dataSource, dialect)` 且没有 TransactionProvider（`provider=0 weakdsl=1`），
归属不在本轮名下，留给它的owner；已经配了 `ThreadLocalTransactionProvider` 的
（`RegisterAtomicityVerticalSliceIT` / `CommercePlaceOrderAtomicityIT` / `ErrandRefundTicketIT` /
`SecondhandArbitrationSettlementIT` / `SocialCommentRollbackIT` / `NotificationOutboxIdentityIT` /
`MoneyTransactionAtomicityIT`）本轮实测确认过是有效的。

## 8. 顺带查出的第三条：对账侧把分录**倒着**走，健康账户一律报"余额链断裂"

### 8.1 事实链

| 环节 | 事实 | 出处 |
|---|---|---|
| 契约 | `deriveBalance(List<LedgerEntry> chronologicalEntries)` 只能按追加方向推；`deriveBalances` 的 javadoc 原话"逐槽位取回**追加顺序**的分录" | `LedgerAccount:103`、`LedgerApplicationService:191` |
| 实际 | 取数走的是分页读模型 `findEntriesByAccount`，语句 `ORDER BY occurred_at DESC, entry_id DESC`（**最新在前**，游标也是按这个方向做的） | `JooqLedgerRepository:313-323` |
| 替身 | `InMemoryPorts.Ledger.findEntriesByAccount` 返回的是**追加顺序**（最旧在前） | 修复前 `InMemoryPorts:227-233` |
| 于是 | 真库上任何"同账户同槽位 ≥ 2 条分录"的账户，重算都从最后一笔倒着走 ⇒ 第一笔 debit 被当成从 0 起扣 ⇒ `chainBroken=true` | 实测见 §8.2 |
| 消费者 | `ReconciliationApplicationService:276` 的 `deriveBalances` 就是四方对账的差异信号来源（另一处 `:307` 只数条数，与顺序无关） | 实测 |
| 为什么 1600+ 例单测全绿 | 替身给的方向"恰好"是对的；两边各说一套，只有真库会露馅 | 与 §2、`project-cross-stack-defect-traps` 第 2 条同族 |
| 今天能不能在线上撞到 | **装配链是通的，只差真渠道网关**：`statement-import` 默认开（`V2MoneyConfiguration:354` 的 `${feige.v2.events.jobs.statement-import:true}`）⇒ 日切排 `IMPORT_CHANNEL_STATEMENT`（`MoneyJobDispatcher:132-135`），worker 两个 handler 都在（`MoneyDurableJobWorker:87-88`），导入后逐单排 `RECONCILE_PAYMENT_ORDER`（`StatementApplicationService:145`）⇒ `deriveBalances`。今天不发作的**唯一**原因是排产三条件里的 `gateway.canImportStatements()`：端口默认 `false`（`PaymentGatewayPort:69-71`），而真渠道 `WechatPayGateway:326` 是 `true` ⇒ **接上微信账单能力的第一天起，每个同槽位两笔以上分录的钱包都会被报成断链** | 上述五处行号，本轮逐个 grep 过 |

误报的方向值得单记一句：它不是"漏掉差异"，而是**把健康账户报成断链**。真渠道一接上，第一批差异工单
全是假的，真差异反而混在里面没人信——这比漏报更快摧毁这套机制的用途。
（顺带纠正我写这一段时的第一版口径：我本来按第九轮那张"25 个零调用入口"表把它归成"没有入口"，
现查 `MoneyJobDispatcher` 才看清排产是**开着**的、只是被能力位挡住——零调用表数的是应用服务方法的外部调用点，
而这条链的入口是 worker 的 handler 表。见 [[feedback-claims-must-be-tested-at-callsite]]。）

### 8.2 怎么发现的（不是设计出来的）

`concurrentFreezesOnOneAccountAllLand` 的 `chainBroken` 断言当场红：
"差异原文=分录 … 使余额为负，重算出的可用=CNY 30.00、冻结=CNY 1.00、分录条数=7"。
**DB 里的行本身一直是正确的**——把 7 条按 `occurred_at` 打出来：

```
AVAILABLE  seq=1  CREDIT 3000  balance_after=3000  09:59:21.097825   (it:seed)
AVAILABLE  seq=0  DEBIT   100  balance_after=2900  09:59:21.135354   (it:cfreeze:0)
AVAILABLE  seq=0  DEBIT   100  balance_after=2800  09:59:21.171129   (it:cfreeze:1)
AVAILABLE  seq=0  DEBIT   100  balance_after=2700  09:59:21.208414   (it:cfreeze:2)
FROZEN     seq=1  CREDIT   100 balance_after=100 / 200 / 300  同一时刻序
```

即"检查点、分录、余额链三者本来就一致"，红的是推导侧的读法。顺带纠正我自己在 §4 里写过的一句预判：
"按分录 ID 排序不可靠"（`deriveBalances` javadoc）这句没错，但**真正错的是把分页方向当推导方向**。

### 8.3 修法与常驻判据

- 方向在应用层归一（一处，不让每个调用方各记一遍）：`LedgerApplicationService#allEntries` 收集完分页后
  `Collections.reverse` ⇒ 契约回到"追加顺序（最旧在前）"，javadoc 写明真库那条语句的方向与为什么必须倒。
- 替身向真库对齐（不是反过来）：`InMemoryPorts` 的分页也改成最新在前。
  ⇒ "把分页倒回追加顺序"这件事从此在单测里也有牙；两边谁漂了都会红。
- 常驻用例三条：
  1. 顺序（不依赖并发）：`sameAccountTwoSlotTransferLandsOnOneRowUpdate` 追加了 `deriveBalances` 判定
     （同账户同槽位两条分录 ⇒ `chainBroken=false`、重算 AVAILABLE=1800、FROZEN=1200）；
  2. 并发：`concurrentFreezesOnOneAccountAllLand`（§4 末的读数）；
  3. 单测：`LedgerInvariantTest.entryHistoryIsReturnedInAppendOrder`——三笔注资后 `allEntries` 的
     `balanceAfter` 必须是 `[1000, 2000, 3000]`，且重算不断链。
- 变异（各只删一行，两个方向都钉住）：

| 变异 | 结果 |
|---|---|
| M5：删掉 `LedgerApplicationService#allEntries` 的 `Collections.reverse` | `账本不变量` 10 跑 **3 红**，含 `element at index 0: expected "1000" but was "3000"` |
| M4：删掉 `InMemoryPorts` 分页的 `reverse`（替身退回追加顺序） | 同样 **3 红**，读数形状一致 ⇒ 两处必须同时改，缺一条就露 |
| 修复后（`.w2r10`） | `MoneyLedgerVerticalSliceIT` **6/6 全绿**；`feige-money` 67 例全绿（账本不变量 9→10） |

### 8.4 还留着的窗口（登记，未测）

同一账户同一槽位、`occurred_at` 落在**同一微秒**的两笔不同业务事实，现在的推导序是 `(occurred_at, entry_id)`，
而写入序是 CAS 提交序——这两者在同微秒并发时可以不一致（`MoneyLedgerVerticalSliceIT` 那三笔差 30ms 以上，
所以本轮**没有**测出这个窗口，也不把它当成已证事实）。要彻底关掉，就得让分录带上"应用它时账户的行版本"
（新列 + V29 + 回滚件），推导序改成 `(account_version, sequence_no)`。本轮没做的理由：
需要一次迁移，而迁移属接线窗口；先把窗口与关法写清，不留"看起来已解决"的口径。

## 9. 本轮没做的（四条卡片；已于 `d74458d1` 誊进台账 §68.6，两处按"同一事实的两份表示"同步改）

1. **提现受理这条用例本身仍然没有真库 IT**。本轮补的是它的**分录形状**（同账户 AVAILABLE→FROZEN）
   在真库里能不能落，不是 `WalletApplicationService#requestWithdrawal` 走通一遍：
   全仓 `new WalletApplicationService(` 只有一处命中，在内存夹具 `MoneyWorld:105`，
   真库 IT 从没构造过这个服务 ⇒ "点一次提现，订单/冻结/结算单/幂等占有要么全成要么全无"这一格今天仍是空的。
   ⇒ 台账 §68.1 那句"`POST /api/v2/withdrawals` 每次都失败"是**形状同构推出来的**（提现的腿
   正是 §3 那条真库用例的形状，且 `V2WithdrawalController:117` 确实把这条用例接在 HTTP 后面），
   不是用例级实测；把它当实测读就会高估本轮的覆盖面。
   补法不神秘：11 个构造参数要的真身都在 money IT 里被实例化过（本轮 `grep -c` 实测：
   `JooqWalletRepository` 5 处、`JooqLedgerRepository`/`JooqUnitOfWork`/`JooqMoneyDurableJobRepository` 各 4、
   `JooqSettlementRepository`/`JooqIdempotentCommandRepository`/`JooqMoneyAuditTrail` 各 3），
   缺的只是照 `MoneyTopUpBizChainIT#wireProductionComposition` 把它们拼起来。
2. §8.4 那个同微秒推导窗口要一次迁移（分录带上"应用它时账户的行版本"）；迁移属接线窗口，本轮没动。
3. `IdentityVerticalSliceIT` 仍是 §7 表里那个弱装配（`provider=0`），归属不在本轮，登记未代改。
4. 内存替身与真库还差一处没对齐：风控冻结标志的 CAS 在真库共用 `ledger_account.version` 同一列，
   替身仍分开计数——写在 `InMemoryPorts` 类注释里，没藏，但也没修。

登记方式说明一句：上面这四条本应同时进台账 §68 的"还留着"小节。落笔时台账工作树里正躺着另一路
136 行未提交的正文（`git diff --numstat HEAD -- 该文件` = `136/0`，单个 hunk 自 6537 行起，
`git diff HEAD -- 该文件 | grep '^+## '` 只出 W1 的 §69 系列标题；不是我的行），
而 `git commit --only -- <热文件>` 读的是**工作树** ⇒ 那一次提交会把别人的 §69 挂到我的号下
（这正是 `feedback-shared-worktree-git-index` 记过的同型事故，本轮第四次撞上）。
所以本轮的台账正文保持在 `d013509c` 里不动，卡片只写在这里。

所以本轮的台账正文一度只留到 §68.5；W1 把 §69 提交走之后（`15a4e567`）出现干净窗口，
四条卡片已按上面的判据誊进台账 §68.6 = `d74458d1`（15 增 / 0 删，提交后 `git show HEAD:台账 | grep -c '^### 68\.6 '` = 1）。

提交归属勘误（对着自己上一条提交说明现查）：`d719c4ee` 的正文写着"§68.6 追加此刻躺在工作树里"——现查不成立：`git show HEAD:台账 | grep -c '^### 68\.'` = **5**（只有 68.1–68.5），
而我那两处台账编辑一处撤掉了、一处从未落笔。内容没丢、也没误提交别人的东西，
但那条提交说明里有一句是错的，按本仓先例在这里点名，不改写已提交的历史。



## 10. 收尾校验时现查到：当前 HEAD 编译不过，原因不在本轮

`mvn -o -Pintegration test -pl feige-bootstrap -am` 在 `feige-web` 编译期停住：
`V2AdminRequests.java:[42,26] 找不到符号 方法 schoolAdministrator()`。三条判据把归属钉死（都是本轮亲跑）：

| 命令 | 读数 | 含义 |
|---|---|---|
| `git show HEAD:server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminRequests.java \| sed -n '42p'` | `if (!actor.role().schoolAdministrator()) {` | 调用方**在** HEAD 里（随 `15a4e567` 入库） |
| `git show HEAD:server-v2/feige-contracts/src/main/java/com/feige/v2/contracts/tenant/ActorRole.java \| grep -c schoolAdministrator` | **0** | 被调方法**不在** HEAD 里 |
| `grep -c schoolAdministrator server-v2/feige-contracts/src/main/java/com/feige/v2/contracts/tenant/ActorRole.java` | **2** | 方法躺在未提交的工作树里 |

⇒ 这正是台账 §64 与 `feedback-shared-worktree-git-index` 记过的"只带走一半"：一次提交带了调用方，
另一半还在别人手上，于是从 HEAD 单独 checkout 出来全 reactor 编译不过。
本轮**不代改**（`ActorRole` 与那条调用都在 W1 名下，改它等于踩别人在途的工作），也不 reset 别人的提交；
只把判据写清，等那一半落库后全 reactor 自然恢复。

对我这一轮的影响要说准：同一棵 pristine 树上 `mvn -o test -pl feige-money,feige-infrastructure -am`
仍 **BUILD SUCCESS（infrastructure 666 例 0 红）**，所以上面 §6 的资金族读数不受影响；
受影响的是"全 reactor 与 `-am` 拖到 feige-web 之后的那些命令"。
因此 §6 里 1680 例与 193 例两条的基线是 `d0ea18a9 + 我名下 8 文件`（那是本轮所有门禁跑的树），
而当前 HEAD 的这条编译断点单独记在这里，两件事不混在一起讲。
