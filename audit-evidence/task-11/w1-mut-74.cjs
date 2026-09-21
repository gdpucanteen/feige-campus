/**
 * H 段（出参值域闸）的变异自证：每条变异只改一个真形状，跑门禁，看它是否**恰好**报出该报的那一枚码。
 *
 * 只在隔离树里跑（argv[2]），跑完逐文件按 sha1 校验还原。
 * 用法：node w1-mut-74.cjs C:/path/to/worktree
 */
const { execFileSync } = require('node:child_process');
const { createHash } = require('node:crypto');
const { readFileSync, writeFileSync } = require('node:fs');
const { join } = require('node:path');

const TREE = process.argv[2];
if (!TREE) throw new Error('缺少隔离树路径（argv[2]）');

const READ = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminReadController.java';
const VOCAB = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/AdminStateVocabulary.java';
const GATE = 'scripts/v2/check-contract-sync.mjs';
const CAPABILITY = 'apps/admin/src/v2/views/shared/format.ts';
const CAPS = 'apps/admin/src/v2/views/shared/capability.ts';
const YAML = 'packages/api-contract/openapi.yaml';

const MUTANTS = [
  {
    id: 'J1',
    desc: '摘掉 role 那一格的调用点（登记还在、闸却空转）',
    file: READ,
    anchor: 'AdminStateVocabulary.requireEmitted("AdminUserRecord.role", field(row, "role"), row.recordId()),',
    replacement: 'field(row, "role"),',
    expect: ['EMIT_CELL_NO_CALLSITE'],
  },
  {
    id: 'J2',
    desc: '可选格用了必发出口（一行自由文本就能打死反馈队列）',
    file: READ,
    anchor: 'AdminStateVocabulary.emitOrOmit("Feedback.category", field(row, "category")),',
    replacement: 'AdminStateVocabulary.requireEmitted("Feedback.category", field(row, "category"), row.recordId()),',
    expect: ['EMIT_MODE_WRONG', 'Feedback.category'],
  },
  {
    id: 'J3',
    desc: '必发格用了可选出口（域外的 kind 会被静默省略，页面少一列而没人知道）',
    file: READ,
    anchor: 'AdminStateVocabulary.requireEmitted("AdminContentRecord.kind", field(row, "kind"), row.recordId()),',
    replacement: 'AdminStateVocabulary.emitOrOmit("AdminContentRecord.kind", field(row, "kind")),',
    expect: ['EMIT_MODE_WRONG', 'AdminContentRecord.kind'],
  },
  {
    id: 'J4',
    desc: '登记的域值抄漏一格（导出任务的 EXPIRED 从闸门里消失）',
    file: VOCAB,
    anchor: '"QUEUED", "RUNNING", "SUCCEEDED", "FAILED", "EXPIRED");',
    replacement: '"QUEUED", "RUNNING", "SUCCEEDED", "FAILED");',
    expect: ['EMIT_DOMAIN_DRIFT', 'ExportJob.state'],
  },
  {
    id: 'J5',
    desc: '登记键改名（status 那格的登记飘到一个契约里不存在的坐标上）',
    file: VOCAB,
    anchor: 'Map.entry("AdminUserRecord.status", ACCOUNT_STATUS)',
    replacement: 'Map.entry("AdminUserRecord.nickname", ACCOUNT_STATUS)',
    expect: ['EMIT_CELL_STALE', 'EMIT_CELL_UNREGISTERED'],
  },
  {
    id: 'J6',
    desc: '登记形状不是"键 + 常量"（内联 List.of，解析器读不出第二边）',
    file: VOCAB,
    anchor: 'Map.entry("Board.state", BOARD_STATE)',
    replacement: 'Map.entry("Board.state", List.of("ACTIVE"))',
    expect: ['EMIT_REGISTRY_UNPARSEABLE', 'H 段不判分'],
  },
  {
    id: 'J7',
    desc: '登记指向一个本文件里不存在的常量（悬空引用）',
    file: VOCAB,
    anchor: 'Map.entry("Board.state", BOARD_STATE)',
    replacement: 'Map.entry("Board.state", BOARD_STATE_NOT_THERE)',
    expect: ['EMIT_CONST_UNRESOLVED'],
  },
  {
    id: 'J8',
    desc: '已接线的格又被登记成"不发"（两侧各说一遍）',
    file: CAPS,
    anchor: "    key: 'GET /api/v2/admin/ratings#appealState',",
    replacement: "    key: 'GET /api/v2/admin/verifications#verificationType',",
    expect: ['EMIT_GAP_STALE'],
  },
  {
    id: 'J9',
    desc: '撤掉一条"不发"登记（契约仍声明那一格，服务端却不发也没人认领）',
    file: CAPS,
    anchor: "    key: 'GET /api/v2/admin/ratings#appealState',",
    replacement: "    key: 'GET /api/v2/admin/ratings#appealStateX',",
    expect: ['EMIT_CELL_UNREGISTERED', 'Rating.appealState'],
  },
  {
    id: 'J10',
    desc: '调用点键拼错而登记里没有（运行时必然 500，门禁却会全绿）',
    file: READ,
    anchor: 'AdminStateVocabulary.requireEmitted("AdminUserRecord.role", field(row, "role"), row.recordId()),',
    replacement: 'AdminStateVocabulary.requireEmitted("AdminUserRecord.rol", field(row, "role"), row.recordId()),',
    expect: ['EMIT_CALLSITE_UNREGISTERED', 'EMIT_CELL_NO_CALLSITE'],
  },
  {
    id: 'J11',
    desc: '响应行 schema 改成内联对象（坐标没名字，H 的分母会漏掉它）',
    file: YAML,
    anchor: "              schema: { $ref: '#/components/schemas/BoardListResponse' }",
    replacement: '              schema:\n'
      + '                type: object\n'
      + '                properties:\n'
      + '                  items:\n'
      + '                    type: array\n'
      + '                    items:\n'
      + '                      type: object\n'
      + '                      required: [state]\n'
      + '                      properties:\n'
      + '                        state: { type: string, enum: [ACTIVE, INACTIVE] }',
    expect: ['EMIT_SCHEMA_UNNAMED'],
  },
  {
    // 合成变异：把"枚举行"这条过滤器换成"一律跳过"，等价于让 H 的契约分母读成 0。
    // 为什么必须试这一条：反过来那版（把 !Array.isArray 改成 Array.isArray）实测**不是**塌分母，
    // 而是把每一枚非枚举属性都登记成格 ⇒ 173 项差异 + 25 条 EMIT_CELL_STALE——分母涨而不是零。
    // 只有"读成 0"这一种形状会让这一段变成"零条违例 = 通过"，所以它得单独造。
    id: 'J12',
    desc: '（合成）H 段的契约分母读成 0 ⇒ 必须红，而不是"零条违例"',
    file: GATE,
    scopeFunction: 'collectContractEmissionCells',
    anchor: 'if (!target || !Array.isArray(target.enum)) continue',
    replacement: 'if (true) continue',
    expect: ['EMIT_CELLS_EMPTY', '不得视为通过'],
  },
  {
    id: 'J13',
    desc: '前端 kind 抄本少一格（F 段新登记的那对判据要能抓到）',
    file: CAPABILITY,
    anchor: "'POST', 'LOST_AND_FOUND', 'REPOST', 'POLL', 'ANNOUNCEMENT', 'DRAFT',",
    replacement: "'POST', 'LOST_AND_FOUND', 'REPOST', 'POLL', 'ANNOUNCEMENT',",
    expect: ['STATE_DOMAIN_DRIFT', 'ADMIN_CONTENT_KIND_DOMAIN'],
  },
]

const hash = (text) => createHash('sha1').update(Buffer.from(text)).digest('hex')
const run = () => {
  try {
    const out = execFileSync(process.execPath, [join(TREE, GATE)], {
      encoding: 'utf8', cwd: TREE, maxBuffer: 1 << 26, stdio: ['ignore', 'pipe', 'pipe'],
    })
    return { code: 0, text: out }
  } catch (error) {
    return { code: error.status ?? 1, text: `${error.stdout ?? ''}${error.stderr ?? ''}` }
  }
}

/** 在指定函数体内做唯一替换；函数外的同名文本不算（避免一次 replaceAll 改到别人的判据上）。 */
function scopedReplace(source, fnName, anchor, replacement) {
  const start = source.indexOf(`function ${fnName}(`)
  if (start < 0) return { error: `找不到函数 ${fnName}` }
  const open = source.indexOf('{', start)
  let depth = 0
  let end = -1
  for (let index = open; index < source.length; index += 1) {
    if (source[index] === '{') depth += 1
    else if (source[index] === '}' && (depth -= 1) === 0) { end = index; break }
  }
  if (end < 0) return { error: `${fnName} 的花括号不配对` }
  const body = source.slice(open, end)
  const hits = body.split(anchor).length - 1
  if (hits !== 1) return { error: `函数体内锚点出现 ${hits} 次（要求恰好 1 次）` }
  return { text: source.slice(0, open) + body.replace(anchor, replacement) + source.slice(end) }
}

let caught = 0
let anchorMisses = 0
let crashed = 0
const rows = []
for (const mutant of MUTANTS) {
  const path = join(TREE, mutant.file)
  const original = readFileSync(path, 'utf8')
  const before = hash(original)
  let mutated
  if (mutant.scopeFunction) {
    const result = scopedReplace(original, mutant.scopeFunction, mutant.anchor, mutant.replacement)
    if (result.error) {
      rows.push([mutant.id, mutant.desc, mutant.expect.join(' + '), `锚点不成立：${result.error}`, '锚点不成立'])
      anchorMisses += 1
      continue
    }
    mutated = result.text
  } else {
    const hits = original.split(mutant.anchor).length - 1
    if (hits !== 1) {
      rows.push([mutant.id, mutant.desc, mutant.expect.join(' + '), `锚点出现 ${hits} 次（要求恰好 1 次）`, '锚点不成立'])
      anchorMisses += 1
      continue
    }
    mutated = original.replace(mutant.anchor, mutant.replacement)
  }
  writeFileSync(path, mutated)
  let outcome
  let detail
  try {
    const result = run()
    const missing = mutant.expect.filter((token) => !result.text.includes(token))
    outcome = missing.length === 0 && result.code !== 0 ? '抓到' : `未抓到（退出码 ${result.code}）`
    detail = missing.length === 0 ? `退出码 ${result.code}` : `缺：${missing.join(' / ')}`
    if (outcome === '抓到') caught += 1
  } catch (error) {
    outcome = '探针异常'
    detail = String(error).slice(0, 160)
    crashed += 1
  }
  writeFileSync(path, original)
  const restored = hash(readFileSync(path, 'utf8')) === before
  rows.push([mutant.id, mutant.desc, mutant.expect.join(' + '), outcome, `${detail}${restored ? '' : ' 【未还原！】'}`])
  if (!restored) console.error(`!! ${mutant.id} 未还原：${mutant.file}`)
}

const width = [4, 46, 40, 22, 34]
const line = (cells) => cells.map((cell, i) => String(cell).padEnd(width[i])).join(' | ')
console.log(line(['编号', '变异', '期望点名', '结果', '备注']))
for (const row of rows) console.log(line(row))
console.log(`\n抓到 ${caught}/${MUTANTS.length}；锚点不成立 ${anchorMisses}；探针异常 ${crashed}`)
process.exit(caught === MUTANTS.length && anchorMisses === 0 && crashed === 0 ? 0 : 1)
