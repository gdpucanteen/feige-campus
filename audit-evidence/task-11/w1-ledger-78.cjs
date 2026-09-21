/* §78 落台账：底本一律取 HEAD 版（工作树可能落后于别人刚提交的一行），断言删除数为 0。 */
const { execFileSync } = require('node:child_process')
const { readFileSync, writeFileSync } = require('node:fs')

const LEDGER = 'docs/architecture-v2/HANDOFF-2026-09-19.md'
const HEAD = execFileSync('git', ['show', `HEAD:${LEDGER}`], { encoding: 'utf8', maxBuffer: 1 << 26 })
const WORK = readFileSync(LEDGER, 'utf8')

for (const [where, text] of [['HEAD', HEAD], ['工作树', WORK]]) {
  if (/^###\s+§?78\b/m.test(text)) throw new Error(`§78 已被占用（${where}）——停笔改号`)
}
if (!/^###\s+§?77\b/m.test(HEAD)) throw new Error('HEAD 的台账里没有 §77：本分支又被回退了，先查清再落笔')
if (HEAD.slice(-1) !== '\n') throw new Error('HEAD 版台账结尾不是换行')

const BODY = `### §78——折算口径第一次三方对账：契约说的 ×N、服务端乘的、页面除的，必须是同一个数

#### 78.1 为什么还要第四刀

§76.8 登记的第一条欠账就是这一格。那两枚 ×10000（\`Rating.scoreBps\` 与 \`Course.creditBps\`）是**手抓**的：
值域闸判得出"这一格越界没有"，判不出"两处同不同"——列表乘一万、详情乘一千时，两端的数都在契约允许的
范围里，只有把它们并排看的人才看得见错。更要紧的是它俩都落在**可选格**上，而第三刀按契约 \`required\`
走分母，压根不访问可选格；于是"到场"与"值域"两把尺子对同一枚格都全盲。

#### 78.2 三面事实源，五枚判据码

\`scripts/v2/check-contract-sync.mjs\` 的 H 段加第四刀，要求三面给出同一个数：

1. **契约**：属性 \`description\` 里显式写的 \`×N\`（\`评分×1000 的整数表示\`）；
2. **服务端**：发射槽位（含 \`nearestAssignment\` 回看到的局部变量赋值右侧）解析到的
   \`V2Wire.<m>()\`，再看那一枚方法的**体**里的 \`movePointRight(k)\` ⇒ 实际倍率 \`10^k\`。
   取体不取注释：\`stripComments\` 先过一遍，否则 \`V2Wire\` javadoc 里那句"倍数写岔过一次（×10000 那条…）"
   会被读成"现在就是 ×10000"——历史写在注释里，判据要问的是当下；
3. **页面**：\`formatBps(<格>, 除数)\` 的那个除数字面量。

判据：\`SCALE_MULTIPLIER_MISMATCH\`（服务端 ⇄ 契约）、\`SCALE_PAGE_MISMATCH\`（页面 ⇄ 契约）、
\`SCALE_INLINE_CONVERSION\`（视图里自己写 \`movePoint*\` ⇒ 必须收进 \`V2Wire\` 的单一出处）、
\`SCALE_WIRE_METHOD_UNREADABLE\`（代码编得过而方法体读不出 = 量具坏了，不是这一格没问题）、
\`SCALE_CUT_INERT\`（一枚都没比上 ⇒ 这句"0 项红"不作数）。今天的读数：
**服务端比对成功 2 处、页面认出 3 处且 3 处全部比上、内联折算 0 处、名字带倍率后缀而契约未声明 ×N 5 枚**。

#### 78.3 量具自己那一格：判红不够，得让读数会掉

写这刀时页面正则先写成 \`formatBps\\(\\s*[^,()]*?\\.(\\w+)\\s*,\\s*(\\d+)\\)\`，跑出来"页面比对成功 1 处"——
而页面上实际有三处。原因在第一行写法 \`formatBps(asRow(row).creditBps, 100)\` 的实参里**带括号**，
\`[^,()]\` 直接认不出；探针见 \`w1-probe-page-divide.mjs\` / \`.txt\`（旧写法 1 处、新写法 3 处，逐条对死期望）。

这格值得单独记：**\`SCALE_CUT_INERT\` 放过了它**。哨兵问的是"至少比上一枚"，1 枚就过。
所以这一刀的退化不靠判红发现，靠**通过行同时打印"认出几处 / 比上几处"两个数**发现——
只报后者，"量具认不出"就会被读成"没有这种东西"。变异表里 S7 就是照这个形状做的：
把正则收窄回早期写法，**期望门禁不红**（\`anyExit\`），但读数必须从 \`3/3\` 掉成 \`1/1\`，
并且 forbid 掉 \`认出 3 处\`。一条"必须不红但读数必须变"的变异，是这轮里唯一能钉住"打印面本身"的判据。

#### 78.4 负控：八条，全抓到

\`audit-evidence/task-11/w1-mut-78.cjs\` / \`w1-mut-78-readings.txt\`（只在隔离树上跑，逐文件 sha1 校验还原）：

| 编号 | 变异 | 该报的那一格 |
| --- | --- | --- |
| S0 | 未变异（绿树基线，四个读数逐项对死） | exit 0 + 三项读数 |
| S1 | \`V2Wire.creditBps\` 把 ×100 写成 ×10000 | \`SCALE_MULTIPLIER_MISMATCH\` + \`Course.creditBps\` |
| S2 | 契约把 \`评分×1000\` 改成 \`×100\`（漂移在契约那一侧） | 同时点亮 \`SCALE_MULTIPLIER_MISMATCH\` 与 \`SCALE_PAGE_MISMATCH\` |
| S3 | 视图里绕开 V2Wire 自己写 \`movePointRight\` | \`SCALE_INLINE_CONVERSION\` |
| S4 | 页面把 \`scoreBps\` 按 100 除 | \`SCALE_PAGE_MISMATCH\` |
| S5 | 调用点改成 V2Wire 里不存在的方法名 | \`SCALE_WIRE_METHOD_UNREADABLE\` |
| S6 | 两枚 \`×N\` 从契约里拿掉（分母塌成 0） | \`SCALE_CUT_INERT\` |
| S7 | 页面正则收窄回早期写法（是量具的量具） | **不红**，但读数必须 \`3/3 → 1/1\` |

S2 是这一刀最值钱的一条：**一处契约漂移必须同时点亮两侧**。只红一侧就说明另一侧根本没比。
S5 另钉一件本仓反复撞过的事——锚点得带上前面的 \`null : \`，因为同一份文件的 javadoc 里也提了一次
\`V2Wire.creditBps\`，光按方法名数是 2 次，而 \`replace\` 只换第一处：正好换到注释上，等于什么都没改，
跑具还会报"没抓到 ⇒ 判据不敏感"。开跑前的锚点体检（每条必须恰好 1 次）就是拦这个的。

#### 78.5 未做 / 不做（不当作已交付）

- **5 枚 \`*Minor\` 契约没声明 ×N**：只打印不判红。补齐要动共享契约 \`openapi.yaml\` + 重新生成类型 +
  逐格确认"库列存的是分还是元"——那是契约侧的一整刀，不在这里顺手做（顺手做的代价是别人在飞的通知切片
  与我方一次契约重写撞在同一份文件上）。
- 页面那一族只收了 \`formatBps\`。\`formatMoney\` / \`toFixed\` 那一族的除数面**没有**进判据——
  先扩正则再谈覆盖，否则会把"钱"按"评分"的口径判。
- \`positiveRateBps\` 仍不在分母里：它是非管理端行（骑手画像）且刻意不发（无事实源），
  第四刀只看管理端响应面，与第三刀同格。
- 第一个实参里带逗号的 \`formatBps\` 写法认不出（\`[^,]*?\` 的边界）。认不出 ⇒ 不计数，
  而"认出 N 处"这个数会当场掉下来，所以这是"可见的判不了"，不是静默漏判。
- **本刀未动 Java**，因此没有重跑 reactor：验证面是八发变异 + \`--json\` 可解析（\`stdout\` 纯 JSON，
  结论行走 \`stderr\`）+ 现跑的十一支门禁各 exit 0（\`scripts/v2/\` 八支 + \`check-api-route-sync\` /
  \`check-api-types\` / \`check-migration-consistency\` 三支）。谁把这刀的判据改到需要编译产物，
  再把这条改成"跑过 reactor"。
- 本轮不 push；Task 14–17 全部未动（红线同前：历史 ETL / staging 演练 / 生产一次性切换 /
  支付回调 URL 变更 / 销毁 V1 / 目录收敛）。
`

const rebuilt = HEAD + BODY
writeFileSync(LEDGER, rebuilt)
const lines = rebuilt.split('\n')
const at = lines.findIndex((l) => l.startsWith('### §78'))
console.log(`[落笔] 底本=HEAD ${HEAD.split('\n').length} 行 ⇒ 现在 ${lines.length} 行；§78 起于第 ${at + 1} 行`)
const numstat = execFileSync('git', ['diff', '--numstat', '--', LEDGER], { encoding: 'utf8' }).trim()
const del = Number(numstat.split('\t')[1] ?? '-1')
console.log(`[对账] git diff --numstat：${numstat}`)
if (del !== 0) throw new Error(`删除数 ${del} 不为 0：这次动到了别人的行，停`)
console.log(`[回读] 小节 ${lines.filter((l) => /^#### 78\./.test(l)).length} 个；§77 仍在：${/^### §77/m.test(rebuilt)}`)
