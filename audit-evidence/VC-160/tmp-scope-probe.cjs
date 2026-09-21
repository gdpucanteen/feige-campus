/* global process, require */
/* eslint-disable no-console */
/**
 * 一次性诊断（读数落在 `resolve-schema-shadowing.txt`，本轮现跑）：
 * 门禁文件里有两个 `function resolveSchema`（713 的 F 版与 1651 的 E 版，签名完全不同、两处都顶格写），
 * 而 ESM 对**同作用域**重名是 SyntaxError（合成件两种顺序都实测报错，见产物 §1）⇒ 它们必然分处两个作用域。
 * 这一支把 `Function.prototype.length` 当身份指纹注到五处，直接看每一处绑到哪一个定义：
 *   F 版 (doc, refOrSchema, problems, where) ⇒ length 4；E 版 (doc, schema, depth = 0) ⇒ length 2
 * 现跑读数：模块顶层 4｜F 段函数体内 4｜F 段消费点 4｜E 版定义所在作用域 2｜E 段消费点 2
 * ⇒ F 版占模块顶层，E 版被包在某个外层构造里并**遮蔽**顶层那个，两侧各自都对；
 *   但"看起来像 shadowing 事故"是这条暗礁的全部危险（数括号的文本量具会误判成两处顶层，产物 §3 记了这次失败）。
 *   登记在 exceptions.md 第 8 行。
 *
 * ⚠ 这一支会在 `scripts/v2/` 里落一个临时文件（门禁按自身位置解析仓库根，放别处就跑不出读数）。
 *   上一版收尾写的是 `fs.rmSync(dir)`——`dir` 后来被改成仓库里的 scripts/v2，于是**整目录被删**
 *   （22 个跟踪文件，靠 `git checkout -- scripts/v2` 复原）。这一版只删自己写的那一个文件，且先断言名字。
 */
const fs = require('fs')
const path = require('path')
const { spawnSync } = require('child_process')

const REPO = 'C:/Users/Admin/AppData/Local/fg-L7-campus'
const SRC = path.join(REPO, 'scripts/v2/check-contract-sync.mjs')
const PROBE = path.join(REPO, 'scripts/v2', 'zz-scope-probe-tmp.mjs')
// 只删自己写的那一个文件：这条断言放在**动手之前**（原来放在 finally 里 —— finally 里抛错会把 try 里真正的
// 失败原因换掉，eslint 的 no-unsafe-finally 就是为这件事报警；而且它当时已经站在删除路径上了）。
// 上一版就是因为 rmSync(dir) 的 dir 被改成 scripts/v2 而删掉整目录。
if (!path.basename(PROBE).startsWith('zz-scope-probe-tmp.')) throw new Error('探针文件名不匹配，拒绝删除')
if (fs.existsSync(PROBE)) throw new Error(`拒跑：${PROBE} 已存在，别覆盖别人的文件`)
const lines = fs.readFileSync(SRC, 'utf8').replace(/\r\n/g, '\n').split('\n')
const once = (key, text) => `if (!globalThis.__p.${key}) { globalThis.__p.${key} = 1; console.error(${text}) }`
// 锚点按**内容**取，不按行号 —— 这一支上一版把 1758/1652/724/714 写死，门禁每长一段就要重对一次，
// 而对错了不会报错，只会给出一个"落在别人作用域里"的假读数。
const anchor = (re, label, from = 0, first = false) => {
  const hits = lines.map((l, i) => ({ l, i })).filter((x) => x.i >= from && re.test(x.l))
  if (first) {
    if (hits.length === 0) throw new Error(`锚点 ${label} 一处都没命中 ⇒ 拒跑`)
    return hits[0].i
  }
  if (hits.length !== 1) throw new Error(`锚点 ${label} 命中 ${hits.length} 处（要求恰 1）⇒ 拒跑，别给一个错位读数`)
  return hits[0].i
}
const fDef = anchor(/^function resolveSchema\(doc, refOrSchema/, 'F 版定义')
const eDef = anchor(/^function resolveSchema\(doc, schema, depth/, 'E 版定义')
// F 段消费点用"定义后第一处调用"：同样的语句在 F 段里出现两次（758 与 811），要唯一命中就得再描上下文，
// 而"函数体内第一处 resolveSchema 调用"这个口径本来就够回答"它绑到哪个定义"。
const fCall = anchor(/^ {4}const paramSchema = resolveSchema\(doc, state\?\.schema/, 'F 段消费点', fDef, true)
if (fCall > eDef) throw new Error('F 段消费点落到了 E 版定义之后 ⇒ 作用域判断不成立')
const eCall = anchor(/^ {6}const schema = resolveSchema\(doc, jsonSchema\)/, 'E 段消费点', eDef)
const injects = [
  [fDef + 1, once('fbody', '`[绑定探针] F 段函数体内（紧随 F 版定义之后）resolveSchema.length = ${resolveSchema.length}`')],
  [fCall, once('fcallsite', '`[绑定探针] F 段真正消费点 resolveSchema.length = ${resolveSchema.length}`')],
  [eDef + 1, once('edef', '`[绑定探针] E 版定义所在作用域内 resolveSchema.length = ${resolveSchema.length}`')],
  [eCall, once('ecallsite', '`[绑定探针] E 段消费点 resolveSchema.length = ${resolveSchema.length}`')],
]
// 从后往前插，免得行号被前面的插入推掉
for (const [at, text] of injects.sort((a, b) => b[0] - a[0])) lines.splice(at, 0, text)
// 注入行必须落在 shebang **之后**：把 `#!` 挤到第 2 行就不是 shebang 了，node 直接 SyntaxError
// （上一版 `inject(1, …)` 就是这件事，只是它当时靠"跑不起来"没被当成读数用）。
if (!lines[0].startsWith('#!')) throw new Error(`第一行不是 shebang（${lines[0].slice(0, 40)}）⇒ 插入位置要重新推`)
// 顶层探针放在**紧跟 shebang** 处：函数声明会提升，此处读到的就是"模块顶层作用域绑到哪一个定义"；
// 放文件末尾反而可能被 main() 里的 process.exit 跳过，那会把"没打印"误读成"没有绑定"。
lines.splice(1, 0,
  'globalThis.__p = {}',
  "try { console.error(`[绑定探针] 模块顶层（shebang 之后第一句）resolveSchema.length = ${resolveSchema.length}`) } catch (e) { console.error('[绑定探针] 模块顶层看不到 resolveSchema：' + e.message) }")
fs.writeFileSync(PROBE, lines.join('\n'))
try {
  const res = spawnSync(process.execPath, ['scripts/v2/zz-scope-probe-tmp.mjs'], { cwd: REPO, encoding: 'utf8' })
  const out = `${res.stdout ?? ''}${res.stderr ?? ''}`
  for (const line of out.split('\n')) {
    if (/绑定探针|SyntaxError|E 响应体字段|F 管理端筛选值域/.test(line)) console.log(line)
  }
  console.log(`exit=${res.status}`)
} finally {
  // KEEP=1 只用于排查"注入后跑不起来"：保留一份副本让我能 node --check 定位是哪一行注坏了
  if (!process.env.KEEP) fs.rmSync(PROBE)
  else console.log(`保留副本：${PROBE}`)
}
