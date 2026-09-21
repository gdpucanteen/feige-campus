/**
 * 门禁 G 段的变异自证（台账 §72）。
 *
 * 规矩（都是以前踩过之后写死的）：
 *  1. 只在**隔离工作树**里跑：G 段读的 Java/TS 文件是被跟踪的，就地改写会让别人在
 *     那几秒里跑 check:all 读到一次复现不了的红灯。起手就拒主树。
 *  2. 每个锚点必须**恰好命中一次**（命中 0 次 = 素材选错、命中多次 = "改的是哪一行"不确定），
 *     并且把"锚点不成立（本卡脚本要改）"与"跑了没抓到（判据有洞）"分成两个计数报出去。
 *  3. 锚点按**被变异文件自己的行尾**落地（这棵树是 CRLF 检出、开发树是 LF，跨行锚点必须换形）。
 *  4. 读数写在 finally 里落盘；中途抛错置 crashed，**拒绝报绿**。
 */
const { execFileSync } = require('child_process')
const fs = require('fs')
const crypto = require('crypto')

const WT = process.argv[2] || 'C:/Users/Admin/.qoder-cn/tmp/wt-g71'
const GATE = `${WT}/scripts/v2/check-contract-sync.mjs`
const OUT = `${WT}/w1-mut-72-readings.txt`
const JAVA = `${WT}/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminReadController.java`
const VERIF = `${WT}/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminVerificationController.java`
const REG = `${WT}/apps/admin/src/v2/views/shared/capability.ts`

const sha = (file) => crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex').slice(0, 12)
const eolOf = (text) => (text.includes('\r\n') ? '\r\n' : '\n')
const nl = (snippet, text) => snippet.split('\n').join(eolOf(text))

// ---- 起手硬闸 ---------------------------------------------------------------
const gitMarker = `${WT}/.git`
if (!fs.existsSync(gitMarker) || !fs.statSync(gitMarker).isFile()) {
  console.error('拒绝执行：目标树的 .git 不是 worktree 文件 ⇒ 这是共享主工作树。变异检验不许在主树里改写被跟踪文件。')
  process.exit(2)
}
for (const file of [JAVA, VERIF, REG, GATE]) {
  if (!fs.existsSync(file)) {
    console.error(`拒绝执行：缺少 ${file}`)
    process.exit(2)
  }
}
const FILES = [JAVA, VERIF, REG, GATE]
const clean = new Map()
for (const file of FILES) clean.set(file, Buffer.from(fs.readFileSync(file)))
const verifyRestored = () => [...clean].filter(([file, bytes]) => !bytes.equals(Buffer.from(fs.readFileSync(file))))

function runGate() {
  try {
    const out = execFileSync(process.execPath, [GATE], { encoding: 'utf8', cwd: WT, maxBuffer: 64 * 1024 * 1024 })
    return { code: 0, out }
  } catch (error) {
    return { code: error.status === undefined ? -1 : error.status, out: `${error.stdout || ''}${error.stderr || ''}` }
  }
}

// ---- 变异清单 --------------------------------------------------------------
const MUTANTS = [
  {
    id: 'G1', name: '接进筛选的那一行退回 null（bizType 收了不用）', file: JAVA,
    from: 'new AdminFilter(state, null, bizType, null), request);',
    to: 'new AdminFilter(state, null, null, null), request);',
    expectCode: 'QUERY_PARAM_UNBOUND', expectText: 'admin/orders#bizType',
  },
  {
    id: 'G2', name: '服务端把参数改名成 biz_kind，契约没跟着改', file: JAVA,
    from: '@RequestParam(required = false) String bizType,',
    to: '@RequestParam(value = "biz_kind", required = false) String bizType,',
    expectCode: 'QUERY_PARAM_NOT_DECLARED', expectText: 'admin/orders#bizType',
  },
  {
    id: 'G3', name: '把 topN 那条登记的类别从 filter 改成 field（等于撤销逃生口）', file: REG,
    from: "key: 'GET /api/v2/admin/stats/overview#topN',\n    kind: 'filter',",
    to: "key: 'GET /api/v2/admin/stats/overview#topN',\n    kind: 'field',",
    expectCode: 'QUERY_PARAM_UNBOUND', expectText: 'stats/overview#topN',
  },
  {
    id: 'G4', name: '把 topN 那条登记指向一枚服务端真在读的参数（contents#state）', file: REG,
    from: "key: 'GET /api/v2/admin/stats/overview#topN',",
    to: "key: 'GET /api/v2/admin/contents#state',",
    expectCode: 'QUERY_GAP_DEAD', expectText: 'admin/contents#state',
  },
  {
    id: 'G5', name: '登记指向契约里根本没有的参数（users#nickname）', file: REG,
    from: "key: 'GET /api/v2/admin/stats/overview#topN',",
    to: "key: 'GET /api/v2/admin/users#nickname',",
    expectCode: 'QUERY_GAP_STALE', expectText: 'admin/users#nickname',
  },
  {
    id: 'G6', name: '登记表里把 kind 挪到 key 前面（形状判据必须自证读不出来）', file: REG,
    from: "key: 'GET /api/v2/admin/stats/overview#topN',\n    kind: 'filter',",
    to: "kind: 'filter',\n    key: 'GET /api/v2/admin/stats/overview#topN',",
    expectCode: 'QUERY_REGISTRY_UNPARSEABLE', expectText: '只解析出',
  },
  {
    id: 'G7', name: '枚 @RequestParam 前面插一枚注解（声明正则漏读时必须自证）', file: JAVA,
    from: '@RequestParam(required = false) String actorId,',
    to: '@RequestParam(required = false) @NonNull String actorId,',
    expectCode: 'QUERY_PARAM_DECL_UNPARSEABLE', expectText: '枚 @RequestParam',
  },
  {
    id: 'G8', name: '路由改名，契约那侧的查询参数就此没有处理器', file: JAVA,
    from: '@GetMapping("/courses")',
    to: '@GetMapping("/course-list")',
    expectCode: 'QUERY_PARAM_NO_HANDLER', expectText: 'admin/courses#keyword',
  },
  {
    id: 'G9（合成）', name: '签名解析器整体失效：读不出来必须报红而不是"没有参数要判"', file: GATE,
    from: 'function parseHandlerSignature(source, from) {\n  let index = from',
    to: 'function parseHandlerSignature(source, from) {\n  if (source) return null\n  let index = from',
    expectCode: 'QUERY_HANDLER_UNPARSEABLE', expectText: '方法签名或方法体读不出来',
  },
  {
    id: 'G10', name: '读数鉴别：把 state 也当成结构参数排除，分母必须真的变小', file: GATE,
    from: "const QUERY_STRUCTURAL_PARAMS = new Set(['cursor', 'limit'])",
    to: "const QUERY_STRUCTURAL_PARAMS = new Set(['cursor', 'limit', 'state'])",
    expectCode: null, expectText: 'G 查询参数绑定：10/12 枚（7 条管理端 GET 路由）',
  },
  // ---- §73 加的两条：反向那半截（处理器收了契约说不出来的参数）--------------------
  {
    id: 'H1', name: '管理端处理器多声明一枚契约里没有的查询参数（未文档化的输入面）', file: JAVA,
    // 锚点必须唯一：`String keyword,` 在 users() 与 courses() 里各有一处，命中 2 次的锚点
    // 会让"变异改的是哪一行"根本不确定（keyword 那枚正是我想加参数的位置，所以换 verification 定位）。
    from: '@RequestParam(required = false) String verification,',
    to: '@RequestParam(required = false) String verification,\n'
      + '                                   @RequestParam(required = false) String includeDeleted,',
    expectCode: 'QUERY_PARAM_UNDOCUMENTED',
    expectText: ['GET /api/v2/admin/users：', '"includeDeleted"', 'cursor, limit, verification, keyword'],
  },
  {
    id: 'H2', name: '反向判据的键前缀写错 ⇒ 它扫不到任何处理器，"0 条契约外参数"必须是红', file: GATE,
    from: "if (!key.startsWith(`GET ${ADMIN_QUERY_SCOPE}`)) continue",
    to: "if (!key.startsWith(`GETx ${ADMIN_QUERY_SCOPE}`)) continue",
    expectCode: 'QUERY_REVERSE_EMPTY', expectText: '这一半判据在空转',
  },
  // ---- §73 再加的两条：路径变量与 URI 模板的对账（不读契约，只判代码自己的形状）----
  {
    id: 'P1', name: 'approve 把路径变量绑成契约/模板里都没有的名字（真打过来是 500）', file: VERIF,
    from: 'public VerificationView approve(@PathVariable String id,',
    to: 'public VerificationView approve(@PathVariable("verificationId") String id,',
    expectCode: 'PATH_VAR_NOT_IN_TEMPLATE', expectText: ['admin/verifications/{}/approve', '"verificationId"'],
  },
  {
    id: 'P2', name: 'revoke 仍绑着 {id} 却把它换成一个写死的目标（认证事实会打在错的人身上）', file: VERIF,
    from: 'new RevokeCommand(parseId(id), reason, requireVersion(body.expectedVersion()), body.otpCode()));',
    to: 'new RevokeCommand(parseId(ADMIN_DEFAULT_TARGET), reason, requireVersion(body.expectedVersion()),'
      + ' body.otpCode()));',
    expectCode: 'PATH_VAR_UNUSED',
    expectText: ['POST /api/v2/admin/verifications/{}/revoke', '绑定了 "{id}"'],
  },
]

// ---- 逐条跑 ---------------------------------------------------------------
const rows = []
let crashed = 0
let anchorBad = 0
let baseline = null

try {
  baseline = runGate()
  if (baseline.code !== 0) {
    console.error(`基线不绿（退出码 ${baseline.code}），变异检验的结论无从谈起`)
    console.error(baseline.out.split('\n').filter((line) => line.includes('✗')).slice(0, 8).join('\n'))
    crashed += 1
  }
} catch (error) {
  crashed += 1
  console.error(`基线跑不起来：${error.message}`)
}

for (const mutant of MUTANTS) {
  const record = { id: mutant.id, name: mutant.name, verdict: '', note: '' }
  rows.push(record)
  try {
    const text = fs.readFileSync(mutant.file, 'utf8')
    const anchor = nl(mutant.from, text)
    const hits = text.split(anchor).length - 1
    if (hits !== 1) {
      anchorBad += 1
      record.verdict = '锚点不成立'
      record.note = `命中 ${hits} 次（要求恰好 1）——本卡脚本要改，不算判据有洞`
      console.log(`  ! ${mutant.id} 锚点命中 ${hits} 次，跳过`)
      continue
    }
    const mutated = text.replace(anchor, nl(mutant.to, text))
    if (mutated === text) {
      anchorBad += 1
      record.verdict = '锚点不成立'
      record.note = '替换后文本与原文等长同值，变异是空操作'
      continue
    }
    try {
      fs.writeFileSync(mutant.file, mutated)
      if (clean.get(mutant.file).equals(Buffer.from(fs.readFileSync(mutant.file)))) {
        anchorBad += 1
        record.verdict = '锚点不成立'
        record.note = '落盘后字节没变（被格式化钩子改回去了？）'
        continue
      }
      const result = runGate()
      // expectText 允许是一组：一条真红要同时点名的路由、被点名的参数、以及它给出的真值域，
      // 只要求"某处出现过参数名"的判据太松——那会被一句无关的日志满足。
      const needles = Array.isArray(mutant.expectText) ? mutant.expectText : [mutant.expectText]
      const caught = (mutant.expectCode === null || result.out.includes(`✗ ${mutant.expectCode}`))
        && needles.every((needle) => result.out.includes(needle))
      record.verdict = caught ? '抓到' : '没抓到'
      record.note = caught
        ? `退出码 ${result.code}` + (mutant.expectCode ? '' : '（按读数判）')
        : `退出码 ${result.code}；期望 ${mutant.expectCode ?? mutant.expectText} 没出现：判据有洞`
      if (!caught) record.missed = true
      console.log(`  ${caught ? 'OK' : '!!'} ${mutant.id} ${record.verdict} —— ${record.note}`)
    } finally {
      // 每个变异自己收自己：下一枚从干净字节出发，不留叠加态
      fs.writeFileSync(mutant.file, clean.get(mutant.file))
    }
  } catch (error) {
    crashed += 1
    record.verdict = '探针失效'
    record.note = error.message.slice(0, 200)
    console.log(`  !! ${mutant.id} 异常：${record.note}`)
  }
}

// 还原核验：任何一处没回到干净字节就大声报（"整洁"不是证据，逐文件比字节才是）
const residue = verifyRestored().map(([file, bytes]) => `${file} 未还原（现在 ${sha(file)} / 干净 ${bytes.length} 字节那份）`)

const caughtCount = rows.filter((row) => row.verdict === '抓到').length
const missed = rows.filter((row) => row.verdict === '没抓到').map((row) => row.id)
const lines = []
lines.push(`门禁 G 段变异自证（台账 §72）· ${new Date().toISOString()}`)
lines.push(`隔离树：${WT}`)
lines.push(`基线：${baseline === null ? '未跑成' : baseline.code === 0 ? `绿（G 读数 = ${/G 查询参数绑定：(.*)/.exec(baseline.out)?.[1] ?? '?'}）` : `红（退出码 ${baseline.code}）`}`)
lines.push('')
lines.push('编号 | 变异 | 期望判据 | 结果 | 备注')
for (const [index, mutant] of MUTANTS.entries()) {
  const row = rows[index]
  lines.push(`${mutant.id} | ${mutant.name} | ${mutant.expectCode ?? '（按读数判）'} | ${row.verdict} | ${row.note}`)
}
lines.push('')
lines.push(`抓到 ${caughtCount}/${MUTANTS.length}；锚点不成立 ${anchorBad}；探针异常 ${crashed}`)
if (missed.length > 0) lines.push(`没抓到：${missed.join(', ')}`)
if (residue.length > 0) lines.push(`未还原：${residue.join('；')}`)
if (crashed > 0 || anchorBad > 0 || missed.length > 0 || residue.length > 0) {
  lines.push('结论：本轮不成立（探针异常/锚点不成立/没抓到/未还原，任一非零都不许报绿）')
} else {
  lines.push(`结论：${MUTANTS.length} 条变异各被自己那枚码抓到（其中 ${new Set(MUTANTS.map((m) => m.expectCode).filter(Boolean)).size} 枚不同判据码），`
    + '基线在隔离树里独立复现')
}
fs.writeFileSync(OUT, lines.join('\n') + '\n')
console.log(lines.join('\n'))
process.exit(crashed > 0 || anchorBad > 0 || missed.length > 0 || residue.length > 0 ? 1 : 0)
