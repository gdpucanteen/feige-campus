/* §77 落台账：现扫三个面取号，正文一次性追加；写完立刻回读核对行数与标题。 */
const { execFileSync } = require('node:child_process')
const { appendFileSync, readFileSync } = require('node:fs')

const LEDGER = 'docs/architecture-v2/HANDOFF-2026-09-19.md'
const text = readFileSync(LEDGER, 'utf8')

// 取号前先现扫：文件里、HEAD 里、工作树 diff 里都不得已有 §77（同日两起整节被抹的事故都栽在没做这一步）
const claims = [
  ['工作区', /^###\s+§?77\b/m.test(text)],
  ['HEAD 里的台账', /^###\s+§?77\b/m.test(
    execFileSync('git', ['show', `HEAD:${LEDGER}`], { encoding: 'utf8' }))],
  ['小节体例 77.x', /^####\s+77\./m.test(text)],
]
for (const [where, taken] of claims) {
  if (taken) throw new Error(`§77 已被占用（${where}）——停笔，改取更大的号`)
}
console.log(`[取号] §77 三面皆空（工作区 ${text.split('\n').length} 行、HEAD ${
  execFileSync('git', ['show', `HEAD:${LEDGER}`], { encoding: 'utf8' }).split('\n').length} 行）`)

const BODY = `
### §77——必发格到场这件事，第一次在真库 + 真进程 + 真 HTTP 上整链跑完

§76 的三刀全是**静态**判据：读源码形状，回答"这一格接没接闸、接在哪一处"。它们答不了另一件事——
从 HTTP 进来、穿过投影、经读模型取值、再序列化出去之后，那一格**还带着值吗**。§76 给 15 处
\`requirePresent\` 配的验证是 \`V2AdminReadControllerTest\` 的 JSON 夹具，而夹具里"投影交出这一列"
恰恰就是待验的那件事本身（同一族缺陷在 §75 已经栽过一次：台架替身与真库行为不同）。
本轮补的是这条链，不是又一个静态面。

#### 77.1 交付：\`V2AdminRequiredCellPresenceE2EIT\`（feige-bootstrap，\`@Tag("integration")\`）

三条用例，全部走 \`V2EndToEndFixture\` 的真进程 + 真 MySQL 容器：

1. **十一条管理端列表路由逐页判**（\`/users\` \`/contents\` \`/orders\` \`/boards\` \`/announcements\`
   \`/pages\` \`/courses\` \`/activities\` \`/ratings\` \`/feedback\` \`/audit-logs\`）。每一页先证"这一页有行"
   ——0 行直接红，因为下面的逐格断言在空数组上是全绿空话；再证契约 \`required\` 列出的每一格
   \`has()\` 且不是 \`null\`。**分母从 \`openapi.yaml\` 现读**，不在测试里抄一份清单：抄来的清单会与契约
   一起漂移，那正是本轮要防的事。覆盖面读数（\`w1-probe-77-denominator.mjs\` + 其 \`.txt\` 输出）：
   这十一张行在契约里合计 **52** 枚必发格（每张行一枚的话是 52，IT 按"格 × 行"计，一页有 N 行就乘 N），
   断言门槛 \`.hasSizeGreaterThan(60)\` 与"52 + 有不止一行的那几页"同量级——不是一枚随手写的常数。
2. **两枚"算出来的"必发格判的是值**：\`AdminUserRecord.verification\` 无认证记录 ⇒ \`UNVERIFIED\`，
   \`AuditLog.state\` 无结论 ⇒ \`UNKNOWN\`。到场判据只看键在不在，看不见折得对不对；而"没提交过认证"
   折成空白与折成 UNVERIFIED 在页面上是两句话。
3. **分母不随换行符变**（见 77.3 的第二格）。

这是本仓第一次有 E2E 用例通过 HTTP 打到 \`/contents\` 以外的管理端列表路由上。

#### 77.2 种数据的方式（以及为什么分两所学校）

内容与审计行走**真实流程**：\`registerAndLoginAdmin\` / \`publishApprovedText\` 让服务端自己写状态机、
成员关系与审计落库——手工 INSERT 造一行"看着像"的内容，恰好把要判的那条链跳过去。其余九张表
（板块/公告/页面/课程/活动/评价/反馈/二手单/跑腿单）今天没有 V2 写入口，只能 JDBC 直插，并且
**把被契约列为必发的那几枚事实列全部填满**：本 IT 判"链取不取回值"，不判"缺列时会怎样"——后者该 500，
已由 §76 的逐格参数化单测钉住。二手与跑腿各插一支，因为订单列表是双表 UNION，只种一支就等于
\`bizType\` 的另一枚值从没在真链上跑过（这条不是猜的，P4 就是照它设计的）。两条用例各占一所学校
（7331 / 7332），同校复用会让第二条读到第一条种下的行，计数断言就被顶掉了。

#### 77.3 首跑撞出来的两格——都在量具自己身上

- **\`/boards\` 那类的隐藏前提：切行**。IT 自己读契约 YAML 时按 \`"\\n"\` 切，在 \`git worktree\` 的隔离树
  （\`core.autocrlf=true\` ⇒ CRLF 检出）上给每行留一个尾 \`\\r\`，而 \`matches()\` 要求整行匹配 ⇒
  **一条 required 都读不到**，十一张行的分母整体塌成 0。塌成 0 在断言面上长得像"这些行本来没有必发格"。
  主树是 LF，所以同一份代码在主树全绿——换一棵树判据就没了。修：\`split("\\r?\\n")\`，并补第三条用例钉住
  "同一份契约的 LF 版与 CRLF 版必须逐格相同"。
- **那条补出来的用例自己也是错的**：它写的是 \`yaml.replace("\\n", "\\r\\n")\`，而源文件已经是 CRLF 时
  这产出 \`\\r\\r\\n\`——不是任何真实文件的形状，于是它在 CRLF 树上**假红**。修法是先把底本归一成 LF
  再合成两版。这一格由负控的 P0 抓出来：第一跑 P0（未变异）不绿，而 P1/P4 照样报"抓到"——
  三条红全来自同一根因。据此给跑具加了两条硬规矩：**基线不成立就停跑后面所有变异**；期望点名必须
  在绿树背景里**不存在**（\`surefire\` XML 连测试方法名都自带，拿常驻串当证据等于没判）。

#### 77.4 负控：六条，全抓到

\`audit-evidence/task-11/w1-mut-77.cjs\` / \`w1-mut-77-readings.txt\`（只在隔离树上跑，逐文件 sha1 校验还原）：

| 编号 | 变异 | 该报的那一格 |
| --- | --- | --- |
| P0 | 未变异（绿树基线） | \`Tests run: 3, Failures: 0, Errors: 0\` |
| P1 | 读模型把 \`sortIndex\` 的投影别名改错 | \`/api/v2/admin/boards\` + \`sortIndex\` |
| P2 | 不种行级事实（第一张空页是 \`/orders\`） | \`/orders 返回 0 行\` |
| P3 | 契约里 \`Board\` 的 required 那一行改名 | 契约里没有 Board 的 required 清单 |
| P4 | 跑腿那一支种到隔壁学校 | \`ERRAND\` + 订单列表必须同时读得出两个来源 |
| P5 | 契约读取器换回按 \`"\\n"\` 切行 | 契约里没有 AdminUserRecord 的 required 清单 |

P1 是这一轮最值钱的一条：**静态面永远看不见它**。别名改错之后读模型交不出那一列，
\`requirePresent\` 当场把请求打死，而源码形状与 §76 过闸时一模一样。
顺带把 §76 声称的一句可诊断性钉实：500 的响应体里带着 \`Board.sortIndex\` 与行号，
不只在日志里——P1 的期望点名就是按实测响应体定的（第一版按推断写成 \`/boards 必须 200\`，
与实测形状不符，已按实测纠正）。

#### 77.5 同树并发回退：本节正文是重写的第二遍（写给同树的七个人）

本轮实测到 \`codex/v2-foundation\` 被并发回退，不是我的推断：02:2x 我把 §77 那一笔（4 文件 +380）提交进
本分支并看到 commit 打印了 SHA；02:4x 现查——HEAD 回到 \`2555976a\`（§76），\`git cat-file -t\` 对那笔的 SHA
报 *not a valid object*，分支 reflog 最新条目停在 02:07:19 的 §76，台账 \`7804 → 7772\` 行、
\`scripts/v2/README.md\` \`214 → 212\` 行（两处正文一起消失）。同一次回退还带走了工作区里
\`AudienceType.CHANNEL_TEST\` 的相关内容：\`check-contract-sync\` 的 F 段由"四枚管理端通知标签表缺
CHANNEL_TEST"复绿，\`grep -c CHANNEL_TEST packages/api-contract/openapi.yaml\` 现为 0。

两条纪律因此重申（不是我新发明的，是这两周第 N 次撞上）：

1. **交付判据 = "HEAD 里有没有这一笔"**，不是"我执行过 commit"。提交后立即 \`git log --oneline -1\` 对一次，
   收工前再对一次；本节正文因此重写并**先落证据文件再落文档**。
2. **台账 / README 这类共享追加文件，写完就 \`git diff --numstat\` 对行数**——本轮第一次就是这样发现正文没了的。

本节只重写了 W1 自己的两件事（\`§77\` 正文与 README 的 H 段证据指针）；\`openapi.yaml\`、通知标签表、
迁移 \`V25\` 之类不属于 W1 的范围，一个字没动。

#### 77.6 未做 / 不做（不当作已交付）

- **"格 × 行"的确切计数只在红时看得见**：\`.hasSizeGreaterThan(60)\` 是门槛不是读数，绿树上读者拿不到
  实际判了多少格。要给成读数就得让 IT 打印并去 \`<system-out>\` 里取——本轮没做，不当作已交付。
- 本 IT 判**到场与两枚折算值**，不判枚举格的值域（那是 H 段的活），也不判写回执（POST/PATCH 的
  \`CommonResult\` 面）。
- \`/announcements\` 的 \`publishedAt\`、\`/contents\` 的 \`submittedAt\` 仍是可选格（§76 从契约 required 里
  拿掉的那两格），所以逐页判不会因它们缺席而红——这是口径而不是漏判。
- 本轮不 push；Task 14–17 全部未动（红线同前：历史 ETL / staging 演练 / 生产一次性切换 /
  支付回调 URL 变更 / 销毁 V1 / 目录收敛）。
`

appendFileSync(LEDGER, BODY)
const after = readFileSync(LEDGER, 'utf8').split('\n')
const at = after.findIndex((line) => line.startsWith('### §77'))
console.log(`[落笔] §77 起于第 ${at + 1} 行，台账 ${after.length} 行（+${after.length - text.split('\n').length}）`)
console.log(`[回读] 标题：${after[at].slice(0, 46)}`)
console.log(`[回读] 小节：${after.filter((l) => /^#### 77\./.test(l)).length} 个`)
