/**
 * §78 那枚"折算口径三向对账"的负控自证：八发，每发只改一个真形状，跑门禁，看它是否**恰好**点名该点的那一格。
 *
 * <p>为什么这一刀特别需要变异：它判的是"三处数字相等"，而三处里任何一处读不到都会安静地变成
 * "没东西可比 ⇒ 0 项红"。所以每条否定性判据都配了肯定性读数（通过行里"认出几处 / 比上几处"两个数），
 * 而 S7 就是拿量具自己开刀：把页面正则收窄回早期写法，门禁**不许**变红，但读数必须从 3/3 掉到 1/1——
 * 那才是"扫描塌了"的真实信号（本轮实测过一次，inert 哨兵放过了它）。
 *
 * 只在隔离树里跑（argv[2]），逐文件按 sha1 校验还原。用法：
 *   node w1-mut-78.cjs C:/path/to/worktree [只跑某几条的编号，逗号分隔]
 */
const { execFileSync } = require('node:child_process')
const { createHash } = require('node:crypto')
const { existsSync, readFileSync, writeFileSync } = require('node:fs')
const { join } = require('node:path')

const TREE = process.argv[2]
const ONLY = (process.argv[3] ?? '').split(',').filter(Boolean)
if (!TREE) throw new Error('缺少隔离树路径（argv[2]）')

const GATE = 'scripts/v2/check-contract-sync.mjs'
const WIRE = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/V2Wire.java'
const VIEW = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminReadController.java'
const CONTRACT = 'packages/api-contract/openapi.yaml'
const PAGE = 'apps/admin/src/v2/views/ratings/index.vue'

const MUTANTS = [
  {
    id: 'S0',
    desc: '（对照）未变异：绿树 + 四个读数逐项对死，否则后面每条"抓到了"都不作数',
    edits: [],
    baseline: true,
    expect: ['折算口径：服务端比对成功 2 处', '认出 3 处其中比上契约 3 处', '内联折算 0 处'],
  },
  {
    id: 'S1',
    desc: 'V2Wire.creditBps 把 ×100 写成 ×10000（§76 那个真缺陷的形状）',
    edits: [{ file: WIRE, anchor: 'credit.movePointRight(2)', replacement: 'credit.movePointRight(4)' }],
    expect: ['SCALE_MULTIPLIER_MISMATCH', 'Course.creditBps', '×100'],
  },
  {
    id: 'S2',
    desc: '契约 description 把 评分×1000 改成 ×100（漂移发生在契约那一侧）',
    edits: [{ file: CONTRACT, anchor: '评分×1000 的整数表示', replacement: '评分×100 的整数表示' }],
    // 一处契约漂移应当同时点亮服务端与页面两侧——只红一侧说明另一侧压根没比
    expect: ['Rating.scoreBps', 'SCALE_MULTIPLIER_MISMATCH', 'SCALE_PAGE_MISMATCH'],
  },
  {
    id: 'S3',
    desc: '视图里不走 V2Wire，自己写 movePointRight（折算第二次被各写一遍的现场形状）',
    edits: [{
      file: VIEW,
      anchor: 'V2Wire.creditBps(new java.math.BigDecimal(credit))',
      replacement: 'new java.math.BigDecimal(credit).movePointRight(2).intValueExact()',
    }],
    expect: ['SCALE_INLINE_CONVERSION', 'Course.creditBps'],
  },
  {
    id: 'S4',
    desc: '页面把 scoreBps 按 100 除（后端与契约都对，页面上仍是错数）',
    edits: [{ file: PAGE, anchor: 'formatBps(asRow(row).scoreBps, 1000)', replacement: 'formatBps(asRow(row).scoreBps, 100)' }],
    expect: ['SCALE_PAGE_MISMATCH', 'Rating.scoreBps', '100'],
  },
  {
    // 锚点带上前面的 `null : `：同一份文件里 javadoc 也提了一次 V2Wire.creditBps，
    // 光按方法名数会得到 2 次（而 replace 只换第一处——正好换到注释上，等于什么都没改）。
    id: 'S5',
    desc: '调用点改成一个 V2Wire 里不存在的方法名（代码编得过而量具读不动 ⇒ 量具坏）',
    edits: [{ file: VIEW, anchor: 'null : V2Wire.creditBps(new java', replacement: 'null : V2Wire.creditBpsRenamed(new java' }],
    expect: ['SCALE_WIRE_METHOD_UNREADABLE'],
  },
  {
    id: 'S6',
    desc: '两枚 ×N 从契约 description 里拿掉（分母塌成 0 ⇒ 必须红，不许"没东西可比"当通过）',
    edits: [
      { file: CONTRACT, anchor: '学分×100 的整数表示', replacement: '学分的整数表示' },
      { file: CONTRACT, anchor: '评分×1000 的整数表示', replacement: '评分的整数表示' },
    ],
    expect: ['SCALE_CUT_INERT'],
  },
  {
    id: 'S7',
    desc: '是量具的量具：页面正则收窄回早期写法（[^,()]）——不许判红，但读数必须掉',
    anyExit: true,
    edits: [{
      file: GATE,
      anchor: 'const PAGE_DIVIDE = /formatBps\\(\\s*[^,]*?\\.',
      replacement: 'const PAGE_DIVIDE = /formatBps\\(\\s*[^,()]*?\\.',
    }],
    expect: ['认出 1 处其中比上契约 1 处'],
    forbid: ['认出 3 处'],
  },
]

const hash = (text) => createHash('sha1').update(Buffer.from(text)).digest('hex')
const count = (text, anchor) => text.split(anchor).length - 1

const run = () => {
  try {
    const text = execFileSync(process.execPath, [join(TREE, GATE), '--list-emit'], {
      encoding: 'utf8', cwd: TREE, maxBuffer: 1 << 26, stdio: ['ignore', 'pipe', 'pipe'],
    })
    return { code: 0, text }
  } catch (error) {
    return { code: error.status ?? 1, text: `${error.stdout ?? ''}${error.stderr ?? ''}` }
  }
}

// 开跑前现数锚点：跑得快不等于不用验锚点——锚点不成立的"没抓到"会被读成"判据不敏感"
const seen = new Map()
for (const mutant of MUTANTS) {
  for (const edit of mutant.edits) {
    const path = join(TREE, edit.file)
    if (!seen.has(edit.file)) seen.set(edit.file, existsSync(path) ? readFileSync(path, 'utf8') : null)
    const text = seen.get(edit.file)
    console.error(`锚点 ${text === null ? '文件缺失' : `${count(text, edit.anchor)} 次`} · ${mutant.id} · ${edit.file.split('/').pop()}`)
  }
}
{
  const broken = MUTANTS.filter((m) => m.edits.some((e) => count(seen.get(e.file) ?? '', e.anchor) !== 1))
  if (broken.length) {
    console.error(`!! 开跑前锚点即不成立：${broken.map((m) => m.id).join(',')} —— 先同步隔离树（w1-sync-worktree-76.mjs），别在脏树上跑`)
    process.exit(2)
  }
}

let caught = 0
let crashed = 0
let nonDiscriminating = 0
let baselineText = ''
const rows = []
for (const mutant of MUTANTS) {
  if (ONLY.length && !ONLY.includes(mutant.id)) continue
  const originals = new Map()
  const mutated = new Map()
  for (const edit of mutant.edits) {
    if (!originals.has(edit.file)) {
      originals.set(edit.file, readFileSync(join(TREE, edit.file), 'utf8'))
      mutated.set(edit.file, originals.get(edit.file))
    }
    mutated.set(edit.file, mutated.get(edit.file).replace(edit.anchor, edit.replacement))
  }
  for (const [file, text] of mutated) writeFileSync(join(TREE, file), text)
  let outcome
  let detail
  try {
    const result = run()
    const missing = mutant.expect.filter((token) => !result.text.includes(token))
    const blind = mutant.baseline ? []
      : mutant.expect.filter((token) => baselineText && baselineText.includes(token))
    const leaked = (mutant.forbid ?? []).filter((token) => result.text.includes(token))
    const discriminating = mutant.expect.filter((token) => !blind.includes(token))
    const satisfied = discriminating.length > 0 && discriminating.every((token) => result.text.includes(token))
    const exitOk = mutant.baseline ? result.code === 0 : mutant.anyExit ? true : result.code !== 0
    outcome = missing.length === 0 && leaked.length === 0 && exitOk && satisfied ? '抓到'
      : !exitOk ? `未抓到（退出码 ${result.code}）`
        : leaked.length ? '不许出现的也出现了'
          : missing.length ? `缺：${missing.join(' / ')}` : '点名无效（绿树上就有）'
    if (blind.length) nonDiscriminating += 1
    detail = `退出码 ${result.code}${blind.length ? `；常驻串 ${blind.join(' / ')}` : ''}`
    if (outcome === '抓到') caught += 1
    if (mutant.baseline) baselineText = result.text
  } catch (error) {
    outcome = '探针异常'
    detail = String(error).slice(0, 200)
    crashed += 1
  }
  for (const [file, text] of originals) writeFileSync(join(TREE, file), text)
  const unrestored = [...originals.entries()]
    .filter(([file, text]) => hash(readFileSync(join(TREE, file), 'utf8')) !== hash(text))
    .map(([file]) => file.split('/').pop())
  rows.push([mutant.id, mutant.desc, mutant.expect.join(' + ')
    + (mutant.forbid ? ` ✕${mutant.forbid.join(',')}` : ''), outcome,
  `${detail}${unrestored.length ? ` 【未还原：${unrestored.join(',')}】` : ''}`])
  if (unrestored.length) console.error(`!! ${mutant.id} 未还原：${unrestored.join(', ')}`)
  if (mutant.baseline && outcome !== '抓到') {
    console.error('!! S0 基线不成立 ⇒ 后续变异全部停跑：绿树不绿时，每条"抓到"都可能是同一根红因的替身')
    break
  }
}

const width = [4, 58, 52, 14, 34]
const line = (cells) => cells.map((cell, i) => String(cell).padEnd(width[i])).join(' | ')
console.log(line(['编号', '变异', '期望点名（✕=不许出现）', '结果', '备注']))
for (const row of rows) console.log(line(row))
const ran = rows.length
const baselineRan = rows.some((row) => row[0] === 'S0')
console.log(`\n抓到 ${caught}/${ran}（本轮跑了 ${ran} 条，清单共 ${MUTANTS.length} 条）；探针异常 ${crashed}；含常驻点名的 ${nonDiscriminating} 条`)
console.log(`[对照] S0 ${baselineRan ? '已跑，点名按"绿树里没有、变异后才有"校准' : '未跑 ⇒ 本轮点名未经背景校准'}`)
process.exit(caught === ran && crashed === 0 && (ONLY.length > 0 || baselineRan) ? 0 : 1)
