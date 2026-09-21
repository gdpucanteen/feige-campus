# W2 第七轮复查（2026-09-21）：先补齐自己欠的那次全量，再给 V2 迁移补一条门禁

前六轮每轮都在自己模块里改代码。这一轮先做一件**欠着的事**：第五轮的改动只在
`feige-commerce` / `feige-money` 跑过快套件，`feige-web`（409 例）与 `feige-bootstrap`（109 例）
的**单元测试**从来没在我的改动之后跑过——那 15 分钟只跑了 `-Pintegration`，而它把 includes 收成 `*IT`，
不跑单测。然后才去做增量。

---

## 1. 全 reactor 在 HEAD 上重跑（pristine 树，非共享工作树）

现场：`feige-campus-w2r7` @ `e7bab05e`（我的第六轮台账提交），`mvn -o test`。

| 模块 | 例数 | 红 |
|---|---|---|
| kernel / contracts / identity / content / social | 21 / 7 / 66 / 98 / 26 | 0 |
| **commerce / money**（我名下） | 57 / 65 | 0 |
| platform | 151 | 0 |
| **infrastructure**（含我第六轮补的 3 条） | 659 | 0 |
| **web** | 409 | 0 |
| **bootstrap** | 109 | 0 |
| 合计 | **1668** | **0 失败 0 错 0 跳，BUILD SUCCESS** |

这一步的意义不是"又绿了一次"：它把第五轮那次币种把门的**下游影响面**跑全了。
如果某个 MockMvc 用例此前把"外币退款 = 500"钉成契约（这个坑本仓踩过），红的一定是 `feige-web`
——它没红。配合第五轮那 181 例真库 IT，本轮之后可以说：**改动之后整个 V2 后端单体全绿**。

## 2. V2 的 Flyway 迁移此前一条门禁都没有（而且有一条"看着在跑"的假门禁）

翻门禁清单时发现：`scripts/check-migration-consistency.mjs` 把目录**写死在 V1** 的
`server/feige-web/src/main/resources/db/migration`。它在主树上跑出来的读数是
`61 migrations, latest V61` —— 与 `server-v2`（V1..V28）毫无关系。
也就是说 V2 的"版本连续 / 每条迁移要有回滚"一直靠人肉，而 AGENTS.md 把它列为发布前必跑项。

新增 `scripts/v2/check-v2-migrations.mjs`（只读检查，不动任何迁移）：

| 规则 | 判据 | 为什么值得守 |
|---|---|---|
| R1 | `V<n>__*.sql` 的版本号必须是 1..max 连续且无重复 | 版本缺口要人肉 `flyway repair`，越晚发现越贵 |
| R2 | 每个 V 有且只有一个 `rollback/U<n>__*.sql`；反向出现孤儿 U 也算违规 | 演练回滚时才发现"没有回滚脚本"= 现场补 |
| R3 | 整行去空白后**第一个字符**是 CJK/破折号/箭头 ⇒ 这行既不是 SQL 也不是注释 | 本仓真出现过：V27 头注释里有一行以 `——⇒` 开头、丢了 `-- ` 前缀，会被 Flyway 原样送去解析、在迁移时语法错——而它要等十几分钟的集成测试才露头 |

现状读数（真目录）：`{"migrations":28,"rollbacks":28,"latest":"V28","ignoredMigrations":0,
"ignoredRollbacks":0,"problems":0}` ⇒ **今天全绿**，规则不是为迁就历史而放宽的。
`--self-test` 9 条 fixture 全 ok（干净样本 + 每条规则各一到两种破坏 + "注释里的中文不算违规"的防误报边界）。

### 端到端注入：不只在 fixture 里红

在自己名下的 scratch 树里对着**真目录**动了三次现场（每次都还原、最后 `git status` 为空）：

| 注入 | 门禁的读数 |
|---|---|
| V27 头注释里插一行 `——⇒ …`（丢掉 `-- `） | `problems:1`，点名 `R3 V27 … 第 28 行` ⇒ exit=1 |
| 把 `rollback/U27__*.sql` 挪走 | `rollbacks:27`、`problems:1`、exit=1 |
| 把 `V21__errand_order_paid_at.sql` 挪走 | `problems:2`（R1 版本缺口 + R2 孤儿回滚 U21），exit=1 |
| 全部还原 | `problems:0`、通过、exit=0 |

### 这条门禁自己踩的两个坑（都属"门禁看着在跑、其实在撒谎"）

1. **字符类忘了锚定行首**：`[<CJK 区间>—→⇒≠]` 不带 `^`，命中的是"行里任何位置出现中文"——
   真目录上报 **339 条**，全是 `COMMENT '中文列说明'` 这种完全合规的列注释。加了 `^` 之后归零。
2. **字面汉字写进正则被改码**：判据最初用字面 `㐀-鿿` 写，经 Windows 工具链落到文件里就不再是那个码点，
   node 侧表现为"匹配了 `id`"。改成 `\u3400` 形式的转义后行为才与源码一致。
   仓里那条 `scripts/check-migration-consistency.mjs` 的教训是同族：**一条指向错目录的门禁会给出
   看起来正常的读数**——所以新门禁每次都把分母打出来（`migrations` / `rollbacks` / `latest`）。

第一版还多一条"行首不是 SQL 关键字就报"的分支，在真目录上把 `CREATE TABLE` 的列定义行整片误报，
已删。判据宁可窄到漏报，不可宽到误报。

## 3. 未接线的一条（诚实记账）

`scripts/v2/check-v2-migrations.mjs` 目前只有本文件的 self-test 与本轮的手工端到端注入，
**还没进 CI**：`.github/workflows/ci-v2.yml` 归 W8，与 §43 里 `check-sql-shape.mjs` 同一格待办，
不代改别人的文件。

## 4. 门禁

- `mvn -o test`（全 reactor @ `e7bab05e`）：1668 例 0 红，见上表。
- `node scripts/v2/check-v2-migrations.mjs`：problems 0（分母 28/28/V28）；`--self-test`：9/9 ok。
- 本轮 Java 侧零改动（只加了一个 `scripts/v2/*.mjs`），故未重跑真库 IT——第五轮那 181 例
  对当前主代码仍然成立，且本轮的全量单测覆盖了我此前没跑过的 `feige-web` / `feige-bootstrap`。
