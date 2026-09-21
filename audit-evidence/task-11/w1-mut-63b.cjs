/*
 * W1 §63 变异跑具：每条新守卫都要证明"能失败，而且是它该负责的那一格失败"。
 *
 * 三道判据，缺一个就不算证据：
 *  ① 基线（未变异）同一条命令必须绿 —— 否则那条"红"可能只是命令本身跑不起来。
 *     本机真踩过这个坑：mvn 在仓库根找不到 reactor 模块，1.5 秒退出非零，
 *     被误记成"6 条变异全部被杀死"。
 *  ② 变异后必须红。
 *  ③ 红因必须点名到承重用例（expect 正则）——只看到退出码非零不算杀死。
 * 文件按 sha256 还原；还原不匹配立即硬停，绝不留给下一个会话一份被改坏的树。
 *
 * 用法：node w1-mut-63b.cjs [<id> ...]（不带参数跑全部）
 */
const fs = require('fs')
const crypto = require('crypto')
const { execSync } = require('child_process')

const ROOT = 'C:/Users/Admin/Desktop/feige-campus'
const SERVER = ROOT + '/server-v2'
const BASH = 'C:/Program Files/Git/bin/bash.exe'
const LOGS = 'C:/Users/Admin/.qoder-cn/tmp'

const INFRA = 'server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java'
const VOCAB = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/AdminStateVocabulary.java'
const OPENAPI = 'packages/api-contract/openapi.yaml'
const GATEFILE = 'scripts/v2/check-contract-sync.mjs'
const FORMAT = 'apps/admin/src/v2/views/shared/format.ts'
const CAPABILITY = 'apps/admin/src/v2/views/shared/capability.ts'
const REVIEW = 'apps/admin/src/v2/views/content-review/index.vue'

const MVN_INFRA = 'mvn -o -pl feige-infrastructure -am test -Dtest=JooqAdminReadGatewayTest -Dsurefire.failIfNoSpecifiedTests=false -DfailIfNoTests=false'
const MVN_WEB = 'mvn -o -pl feige-web -am test "-Dtest=V2AdminReadControllerTest,AdminStateVocabularyTest,AdminStateContractVocabularyTest" -Dsurefire.failIfNoSpecifiedTests=false -DfailIfNoTests=false'
const GATE = 'node scripts/v2/check-contract-sync.mjs --require-backend'
const VITEST = 'npx vitest run src/v2/views/shared/local-filter-gating.spec.ts src/v2/views/content-review/index.spec.ts src/v2/views/shared/capability.spec.ts src/v2/views/audit-logs/index.spec.ts'
const VITEST_DIR = ROOT + '/apps/admin'

const MUTANTS = [
  {
    id: 'like-escape-off',
    what: '把 LIKE 元字符转义改成恒假 ⇒「100%」退化成「任意后续」',
    file: INFRA, dir: SERVER, cmd: MVN_INFRA, expect: 'likeMetaCharactersAreEscaped',
    from: String.raw`            if (ch == '\\' || ch == '%' || ch == '_') {`,
    to: `            if (raw.length() < 0) {`,
  },
  {
    id: 'review-only-ignored',
    what: 'reviewOnly 收下但不进 WHERE（回到"参数是摆设"）',
    file: INFRA, dir: SERVER, cmd: MVN_INFRA, expect: 'reviewOnlyIsTheQueueStatePredicate',
    from: `            condition = condition.and(capable.stateColumn().eq(capable.reviewQueueState()));`,
    to: `            condition = condition.and(DSL.trueCondition());`,
  },
  {
    id: 'biz-type-ignored',
    what: 'bizType 收下但不进 WHERE',
    file: INFRA, dir: SERVER, cmd: MVN_INFRA, expect: 'unionDerivedColumnsAreFilterable',
    from: `            condition = condition.and(capable.bizTypeColumn().eq(filter.bizType().trim()));`,
    to: `            condition = condition.and(DSL.trueCondition());`,
  },
  {
    id: 'keyword-ignored',
    what: 'keyword 收下但 LIKE 组恒真（返回全量）',
    file: INFRA, dir: SERVER, cmd: MVN_INFRA, expect: 'keywordBecomesOneOrGroupOfLikes',
    from: `                like = like.or(column.like(pattern));`,
    to: `                like = like.or(DSL.trueCondition());`,
  },
  {
    id: 'vocab-permissive',
    what: 'Web 边界不再判域外值（域外值 → 空页而不是 400）',
    file: VOCAB, dir: SERVER, cmd: MVN_WEB, expect: 'sliceOneRoutesRefuseValuesTheirColumnCannotHold',
    from: `        if (domain == null || !domain.contains(value)) {`,
    to: `        if (false && domain == null) {`,
  },
  {
    id: 'vocab-drops-a-state',
    what: '服务端值域少一格（DRAFT）⇒ 领域常量 ⇄ 登记表 ⇄ 契约三处对账都要红',
    file: VOCAB, dir: SERVER, cmd: MVN_WEB, expect: 'contentMatchesDomainEnum|vocabularyMatchesContractEnums',
    from: `    public static final List<String> CONTENT = names(ContentStatus.values());`,
    to: `    public static final List<String> CONTENT = List.of("UNDER_REVIEW", "PUBLISHED", "HIDDEN", "DELETED", "ARCHIVED");`,
  },
  {
    id: 'vocab-registers-a-lie',
    what: '给没有 state 列的 user 登记一枚值域（登记表与网关脱钩）',
    file: VOCAB, dir: SERVER, cmd: MVN_WEB, expect: 'registeredSubjectsMatchContractStateRoutes',
    from: `            "order", ORDER_STATE);`,
    to: `            "order", ORDER_STATE,\n            "user", CONTENT);`,
  },
  {
    id: 'contract-enum-shorter',
    what: '契约 AdminContentState 少一格（服务端有、契约没有 ⇒ 前端下拉必然少一项）',
    file: OPENAPI, dir: ROOT, cmd: GATE, expect: 'STATE_DOMAIN_DRIFT',
    from: `      enum: [DRAFT, UNDER_REVIEW, PUBLISHED, HIDDEN, DELETED, ARCHIVED]`,
    to: `      enum: [DRAFT, UNDER_REVIEW, PUBLISHED, HIDDEN, DELETED]`,
  },
  {
    id: 'contract-param-detyped',
    what: 'pages#state 查询参数退回裸 string（丢掉那一列的值域）',
    file: OPENAPI, dir: ROOT, cmd: GATE, expect: 'STATE_DOMAIN_SIDE_MISSING',
    from: `          schema: { $ref: '#/components/schemas/AdminPageState' }`,
    to: `          schema: { type: string }`,
  },
  {
    id: 'audit-filter-enum-drift',
    what: '契约审计筛选枚举与端口枚举 StateFilter 脱钩（少一格）',
    file: OPENAPI, dir: SERVER, cmd: MVN_WEB, expect: 'auditFilterStateMatchesThePortEnum',
    from: `      enum: [APPLIED, DENIED, UNKNOWN]`,
    to: `      enum: [APPLIED, DENIED]`,
  },
  {
    id: 'gate-param-pair-deleted',
    what: '把 contents 从 F 段参数清单里删掉（缩小分母 = 让这一段对那条路由永久空转）',
    file: GATEFILE, dir: ROOT, cmd: GATE, expect: 'STATE_PARAM_UNREGISTERED',
    from: `  ['/api/v2/admin/contents', 'AdminContentRecord', 'AdminContentState'],\n`,
    to: ``,
  },
  {
    id: 'gate-domain-pair-deleted',
    what: '把 content 的下拉对账项删掉（同一格值域就此没人核对）',
    file: GATEFILE, dir: ROOT, cmd: GATE, expect: 'STATE_ENUM_UNPAIRED',
    from: `  ['AdminContentState', 'CONTENT_STATE_DOMAIN'],\n`,
    to: ``,
  },
  {
    id: 'frontend-domain-missing-option',
    what: '前端下拉数组少一格 ⇒ 渲染出的 <option> 与契约值域不再逐字逐序相等',
    file: FORMAT, dir: VITEST_DIR, cmd: VITEST, expect: 'local-filter-gating\\.spec',
    from: `  'DRAFT', 'UNDER_REVIEW', 'PUBLISHED', 'HIDDEN', 'DELETED', 'ARCHIVED',\n]`,
    to: `  'DRAFT', 'UNDER_REVIEW', 'PUBLISHED', 'DELETED', 'ARCHIVED',\n]`,
  },
  {
    id: 'capability-gap-reopened',
    what: '把已接进 SQL 的 contents#state 登记条目加回来 ⇒ 页面会退回本地筛',
    file: CAPABILITY, dir: VITEST_DIR, cmd: VITEST, expect: 'local-filter-gating\\.spec',
    from: `  {\n    key: 'GET /api/v2/admin/users#keyword',`,
    to: `  {\n    key: 'GET /api/v2/admin/contents#state',\n    kind: 'filter',\n    notice: '变异体：条目被加回来',\n    evidence: 'mutant',\n  },\n  {\n    key: 'GET /api/v2/admin/users#keyword',`,
  },
  {
    id: 'action-table-allows-draft',
    what: '审核动作表放开草稿 DELETE（该状态根本没有这一格处置）',
    file: REVIEW, dir: VITEST_DIR, cmd: VITEST, expect: 'content-review.index\\.spec\\.ts',
    from: `  DRAFT: [],`,
    to: `  DRAFT: ['DELETE'],`,
  },
  {
    id: 'audit-domain-drops-a-value',
    what: '审计结论下拉数组少一格 ⇒ 页面渲染出的选项与契约不再整排相等',
    file: FORMAT, dir: VITEST_DIR, cmd: VITEST, expect: 'audit-logs.index\\.spec\\.ts',
    from: `export const AUDIT_FILTER_STATE_DOMAIN: readonly AdminSchemas['AdminAuditFilterState'][] = [\n  'APPLIED', 'DENIED', 'UNKNOWN',\n]`,
    to: `export const AUDIT_FILTER_STATE_DOMAIN: readonly AdminSchemas['AdminAuditFilterState'][] = [\n  'APPLIED', 'DENIED',\n]`,
  },
]

function sha256 (buffer) {
  return crypto.createHash('sha256').update(buffer).digest('hex')
}

function occurrences (text, needle) {
  return text.split(needle).length - 1
}

function apply (text, edit) {
  const hits = occurrences(text, edit.from)
  if (hits !== 1) throw new Error(`锚点命中 ${hits} 次（要求恰好 1 次）：${edit.from.slice(0, 60)}`)
  return text.split(edit.from).join(edit.to)
}

function exec (cmd, dir) {
  try {
    return { code: 0, out: execSync(cmd, { shell: BASH, cwd: dir, maxBuffer: 64 * 1024 * 1024, timeout: 540000 }).toString() }
  } catch (failure) {
    return { code: 1, out: ((failure.stdout || '') + '\n' + (failure.stderr || '')).toString() }
  }
}

function signal (out, pattern) {
  const named = new RegExp(pattern, 'u')
  const lines = out.split(/\r?\n/)
  const hitLines = lines.filter((line) => named.test(line)).slice(0, 5)
  const annotated = lines.filter((line) => /Tests run:|\[ERROR\]\s+\S*(Test|IT)\.|AssertionError|FAIL |✕|error TS|STATE_|漂移|没有取值域|没登记/u.test(line))
    .slice(0, 10).map((line) => '红因│ ' + line.trim())
  const tail = lines.filter((line) => line.trim() !== '').slice(-3).map((line) => '尾部│ ' + line.trim())
  return { hitCount: hitLines.length, hitLines: hitLines.map((line) => '点名│ ' + line.trim()), annotated, tail }
}

const baselineCache = new Map()
function baseline (cmd, dir) {
  const key = cmd + '@' + dir
  if (!baselineCache.has(key)) {
    const result = exec(cmd, dir)
    baselineCache.set(key, result)
    console.log(`[基线] ${dir === SERVER ? 'server-v2' : dir.replace(ROOT + '/', '')}｜${cmd.slice(0, 46)}… → ${result.code === 0 ? '绿' : '红'}`)
  }
  return baselineCache.get(key)
}

const wanted = process.argv.slice(2)
const picked = wanted.length === 0 ? MUTANTS : MUTANTS.filter((m) => wanted.includes(m.id))
if (picked.length === 0) {
  console.error('没有匹配的变异 id，可用：' + MUTANTS.map((m) => m.id).join(', '))
  process.exit(2)
}

const results = []
for (const mutant of picked) {
  const path = ROOT + '/' + mutant.file
  const original = fs.readFileSync(path)
  const before = sha256(original)
  let mutated
  try {
    mutated = apply(original.toString('utf8'), mutant)
  } catch (anchorFailure) {
    console.log(`!! ${mutant.id}: ${anchorFailure.message} —— 跳过，不改动文件`)
    results.push({ id: mutant.id, verdict: 'ANCHOR' })
    continue
  }
  const base = baseline(mutant.cmd, mutant.dir)
  if (base.code !== 0) {
    fs.writeFileSync(`${LOGS}/w1-mut-${mutant.id}-baseline.log`, base.out, 'utf8')
    console.log(`!! ${mutant.id}: 基线就是红的，先修基线再谈变异（详见 w1-mut-${mutant.id}-baseline.log）`)
    results.push({ id: mutant.id, verdict: 'BASELINE-RED' })
    continue
  }

  fs.writeFileSync(path, mutated, 'utf8')
  const started = Date.now()
  const execution = exec(mutant.cmd, mutant.dir)
  const seconds = ((Date.now() - started) / 1000).toFixed(1)
  fs.writeFileSync(`${LOGS}/w1-mut-${mutant.id}.log`, execution.out, 'utf8')
  const report = signal(execution.out, mutant.expect)
  fs.writeFileSync(path, original)
  if (sha256(fs.readFileSync(path)) !== before) {
    console.log(`!! ${mutant.id}: 还原后哈希不一致！请人工核对 ${mutant.file}`)
    process.exit(3)
  }
  const verdict = execution.code === 0 ? 'SURVIVED' : report.hitCount === 0 ? 'KILLED-WRONG-REASON' : 'KILLED'
  console.log(`\n== ${mutant.id} → ${verdict}（${seconds}s｜${mutant.what}）`)
  for (const line of report.hitLines) console.log('   ' + line)
  if (verdict !== 'KILLED') {
    for (const line of report.annotated.concat(report.tail)) console.log('   ' + line)
  }
  results.push({ id: mutant.id, verdict })
}

console.log('\n---- 变异汇总 ----')
for (const r of results) console.log(`${r.verdict === 'KILLED' ? 'killed    ' : r.verdict + ' '} ${r.id}`)
const bad = results.filter((r) => r.verdict !== 'KILLED')
console.log(bad.length === 0 ? `${results.length} 条变异全部被点名杀死` : `有 ${bad.length} 条不合格：${bad.map((b) => b.id).join(', ')}`)
process.exit(bad.length === 0 ? 0 : 1)
