/**
 * §70 变异清单：每条都是"把某一环的值域链路剪断"，看被指派的那条判据是否**按名判红**。
 * 规矩（上一轮踩过的坑）：mutant 必须知道自己跑在哪个目录、跑哪条命令；跑之前先备份、
 * 跑之后按字节还原；红必须点名到被指派的那个用例/那条 code，"随便红了一下"不算杀死。
 */
const fs = require('fs')
const path = require('path')
const { execSync } = require('child_process')

const REPO = 'C:/Users/Admin/Desktop/feige-campus'
const GW = 'server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java'
const CT = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminReadController.java'
const VO = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/AdminStateVocabulary.java'
const OC = 'packages/api-contract/openapi.yaml'
const GATE = 'scripts/v2/check-contract-sync.mjs'
const CAP = 'apps/admin/src/v2/views/shared/capability.ts'
const PAGE = 'apps/admin/src/v2/views/users/index.vue'

const MVN_WEB = ['mvn', '-o', '-pl', 'feige-web', '-am', 'test']
const MVN_INFRA = ['mvn', '-o', '-pl', 'feige-infrastructure', '-am', 'test']
const MVN_BOOT = ['mvn', '-o', '-pl', 'feige-bootstrap', '-am', 'test', '-Pintegration']
const COMMON = ['-Dsurefire.failIfNoSpecifiedTests=false', '-Dspotbugs.skip=true', '-DfailIfNoTests=false']

const MUTANTS = [
  {
    name: 'G1 推导表达式丢掉本校限定（跨校认证记录让本校看起来已认证）',
    file: GW, from: '                    + " and sv.tenant_id = account.home_school_id"\n', to: '',
    dir: 'server-v2', cmd: [...MVN_INFRA, '-Dtest=JooqAdminReadGatewayTest', ...COMMON],
    expect: 'verificationFiltersThroughTheDerivedExpression',
  },
  {
    name: 'G2 user 不再登记那一格（收下 verification 却不筛）',
    file: GW, from: '                    ACCOUNT_VERIFICATION));', to: '                    null));',
    dir: 'server-v2', cmd: [...MVN_INFRA, '-Dtest=JooqAdminReadGatewayTest', ...COMMON],
    expect: 'verificationFiltersThroughTheDerivedExpression',
  },
  {
    name: 'G3 coalesce 的兜底值改成 PENDING（把缺事实读成待审核）',
    file: GW, from: "limit 1), 'UNVERIFIED')\", String.class);", to: "limit 1), 'PENDING')\", String.class);",
    dir: 'server-v2', cmd: [...MVN_BOOT, '-Dtest=AdminReadModelIT', ...COMMON],
    expect: 'verificationColumnFollowsThisSchoolsLatestRecord',
  },
  {
    name: 'G4 平手裁决被摘掉（同秒两条记录，SELECT 与 WHERE 各挑一行）',
    file: GW, from: 'order by sv.applied_at desc, sv.id desc limit 1), \'UNVERIFIED\')',
    to: 'order by sv.applied_at desc limit 1), \'UNVERIFIED\')',
    dir: 'server-v2', cmd: [...MVN_BOOT, '-Dtest=AdminReadModelIT', ...COMMON],
    expect: 'sameSecondTieIsBrokenByIdOrderNotInsertionOrder',
  },
  {
    name: 'W1 控制器收下 verification 却不穿进查询（退回 AdminFilter.none()）',
    file: CT, from: 'new AdminFilter(null, null, null, null, AdminStateVocabulary.requireVerification(verification))',
    to: 'AdminReadGateway.AdminFilter.none()',
    dir: 'server-v2', cmd: [...MVN_WEB, '-Dtest=V2AdminReadControllerTest', ...COMMON],
    expect: 'usersVerificationReachesQueryAndRefusesForeignValues',
  },
  {
    name: 'W2 行视图不再下发那一格（契约却把它列为必发）',
    file: CT, from: 'AdminStateVocabulary.requireEmittedVerification(field(row, "verification"), row.recordId())',
    to: '"VERIFIED"',
    dir: 'server-v2', cmd: [...MVN_WEB, '-Dtest=V2AdminReadControllerTest', ...COMMON],
    expect: 'userRowCarriesTheDerivedVerification',
  },
  {
    name: 'W3 值域闸门放开（域外值也收下）',
    file: VO, from: '        if (!VERIFICATION.contains(value)) {', to: '        if (false) {',
    dir: 'server-v2', cmd: [...MVN_WEB, '-Dtest=AdminStateVocabularyTest', ...COMMON],
    expect: 'verificationDomainIsTheSharedEnum',
  },
  {
    name: 'C1 契约把 verification 退回可选',
    file: OC, from: '      required: [userId, tenantId, role, verification, status, registeredAt]',
    to: '      required: [userId, tenantId, role, status, registeredAt]',
    dir: 'server-v2', cmd: [...MVN_WEB, '-Dtest=AdminStateContractVocabularyTest', ...COMMON],
    expect: 'verificationVocabularyIsTheSharedEnumAndRequiredOnTheRow',
  },
  {
    name: 'C2 门禁 F 段漏登这条枚举入参',
    file: GATE, from: "  ['/api/v2/admin/users', 'AdminUserRecord', 'verification', 'VerificationStatus'],\n", to: '',
    dir: '.', cmd: ['node', 'scripts/v2/check-contract-sync.mjs'],
    expect: 'ENUM_PARAM_UNREGISTERED',
  },
  {
    name: 'F1 前端把 users#verification 重新登记成缺口（登记表回退）',
    file: CAP, from: "  {\n    // verification 一条已注销（§70）",
    to: "  {\n    key: 'GET /api/v2/admin/users#verification',\n    kind: 'filter',\n"
      + "    notice: '变异注入：重新宣称这一格没有事实源',\n    evidence: 'mutant',\n  },\n  {\n"
      + "    // verification 一条已注销（§70）",
    dir: 'apps/admin', cmd: ['npx', 'vitest', 'run', 'src/v2/views/shared/local-filter-gating.spec.ts'],
    expect: 'filter 类登记必须逐条被某张页面认领',
  },
  {
    name: 'F2 页面在浏览器里再按 verification 筛一遍（把服务端筛错藏起来）',
    file: PAGE, from: "        return needle === ''",
    to: "        if (filter.verification && row.verification !== filter.verification) {\n"
      + "          return false\n        }\n        return needle === ''",
    dir: 'apps/admin', cmd: ['npx', 'vitest', 'run', 'src/v2/views/shared/local-filter-gating.spec.ts'],
    expect: '换认证状态会重新打服务端',
  },
  {
    name: 'F3 换认证状态不发请求（下拉变摆设，台账 §45 的老坑）',
    file: PAGE, from: 'watch(verificationFilter, () => void list.reload())', to: '/* mutant: 摘掉 watch */',
    dir: 'apps/admin', cmd: ['npx', 'vitest', 'run', 'src/v2/views/shared/local-filter-gating.spec.ts'],
    expect: '没重新打服务端 = 那枚控件是摆设',
  },
  {
    name: 'E1 交付层不再核对要下发的那一格（陌生值原样发给页面）',
    file: CT, from: 'AdminStateVocabulary.requireEmittedVerification(field(row, "verification"), row.recordId())',
    to: 'field(row, "verification")',
    dir: 'server-v2', cmd: [...MVN_WEB, '-Dtest=V2AdminReadControllerTest', ...COMMON],
    expect: 'emittedVerificationOutsideTheContractFailsLoudly',
  },
  {
    name: 'E2 越界的存储值被静默折成 UNVERIFIED（替一次真实提交出具"从未提交"）',
    file: VO, from: '        if (raw == null || !VERIFICATION.contains(raw)) {',
    to: '        if (raw == null || !VERIFICATION.contains(raw)) {\n            return "UNVERIFIED";\n'
      + '        }\n        if (false) {',
    dir: 'server-v2', cmd: [...MVN_WEB, '-Dtest=AdminStateVocabularyTest', ...COMMON],
    expect: 'emittedValuesAreHeldToTheSameDomain',
  },
  {
    name: 'G5 认不出来的状态被当成"没有记录"（陌生值折成 UNVERIFIED）',
    file: GW, from: '                    + " order by sv.applied_at desc, sv.id desc limit 1), \'UNVERIFIED\')", String.class);',
    to: '                    + " and sv.status in (\'PENDING\',\'VERIFIED\',\'REJECTED\',\'EXPIRED\',\'REVOKED\')"'
      + ' + " order by sv.applied_at desc, sv.id desc limit 1), \'UNVERIFIED\')", String.class);',
    dir: 'server-v2', cmd: [...MVN_BOOT, '-Dtest=AdminReadModelIT', ...COMMON],
    expect: 'corruptStatusIsHandedUpUnchangedRatherThanFolded',
  },
]

function run(cmd, dir) {
  const started = Date.now()
  const line = cmd.join(' ')
  try {
    const out = execSync(line, { cwd: path.join(REPO, dir), encoding: 'utf8', maxBuffer: 64e6,
      env: { ...process.env, MAVEN_OPTS: '-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Dfile.encoding=UTF-8' } })
    return { code: 0, out, ms: Date.now() - started }
  } catch (error) {
    return { code: error.status ?? 1, out: `${error.stdout || ''}\n${error.stderr || ''}`, ms: Date.now() - started }
  }
}

const only = process.argv.slice(2)
const rows = []
for (const mutant of MUTANTS) {
  if (only.length && !only.includes(mutant.name.split(' ')[0])) continue
  const file = path.join(REPO, mutant.file)
  const original = fs.readFileSync(file, 'utf8')
  const hits = original.split(mutant.from).length - 1
  if (hits !== 1) {
    rows.push({ name: mutant.name, killed: false, why: `锚点命中 ${hits} 次，先修变异脚本本身` })
    console.log(`SKIP  ${mutant.name}  锚点命中 ${hits} 次`)
    continue
  }
  fs.writeFileSync(file, original.replace(mutant.from, mutant.to))
  const result = run(mutant.cmd, mutant.dir)
  fs.writeFileSync(file, original)
  const restored = fs.readFileSync(file, 'utf8') === original
  const killed = result.code !== 0 && result.out.includes(mutant.expect)
  const otherRed = result.code !== 0 && !killed
  if (otherRed) {
    console.log('  ── 红了但没点到名字，实际失败的是：')
    for (const line of result.out.split('\n')) {
      if (/FAILURE!|<<< ERROR|\[ERROR\]   |Tests run:.*Failures: [1-9]|BUILD FAILURE|COMPILATION ERROR/.test(line)) {
        console.log('  │ ' + line.trim().slice(0, 200))
      }
    }
  }
  rows.push({ name: mutant.name, killed, restored, ms: result.ms,
    why: killed ? `按名判红：${mutant.expect}` : (result.code === 0 ? '变异后仍全绿 = 那条判据是空的'
      : `红了但没点到 ${mutant.expect}（判据可能错位）`) })
  console.log(`${killed ? 'KILL ' : otherRed ? 'WRONG' : 'LIVE '} ${mutant.name}  (${(result.ms / 1000).toFixed(1)}s)`)
}
console.log('\n| 变异 | 结果 | 还原 | 耗时 | 依据 |')
console.log('| --- | --- | --- | --- | --- |')
for (const row of rows) {
  console.log(`| ${row.name} | ${row.killed ? '杀死' : '存活'} | ${row.restored === false ? '未还原!' : 'OK'} | `
    + `${row.ms ? (row.ms / 1000).toFixed(1) + 's' : '—'} | ${row.why} |`)
}
