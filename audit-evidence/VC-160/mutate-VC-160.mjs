// L7 变异检验（§4 判据 2）：把 VC-160 新加的每条判据逐个改坏，
// 断言 `--selftest` 当场失效，并且**失效的必须是预期中的那几条样本**。
// 自证加载的是被变异构件：先做一次"改常量 → 真实跑的输出必须带新数字"的加载证明，
// 再逐条变异（否则改的是 A、测的是 B，就是假判定）。

// 根 eslint flat config 的 Node 全局只声明给 scripts/**，本目录不在其中 ⇒ 显式声明。
/* global process, Buffer */
/* eslint-disable no-console -- 探针/变异脚本的产出就是 console 里打印的分母与判定 */
import { createHash } from 'node:crypto'
import { readFileSync, writeFileSync, existsSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { execFileSync, spawnSync } from 'node:child_process'
import { dirname, join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const TARGET = join(REPO, 'scripts', 'v2', 'check-contract-sync.mjs')
const ORIGINAL = readFileSync(TARGET)
const ORIGINAL_SHA = createHash('sha256').update(ORIGINAL).digest('hex')

const GUARD_ONLY = process.argv.slice(2).includes('--guard-only')
const DIRTY_OK = (process.argv.slice(2).find((a) => a.startsWith('--allow-dirty-workface')) ?? '')

/**
 * 开跑前断言"这趟会就地改写的文件，在工作树里没有未提交改动"（exceptions 第 9 行欠的那一句）。
 * 为什么是硬闸而不是提醒：还原写回的是**我进来时读到的那份字节**。如果那份字节里本来躺着别人的
 * 未提交改动，跑完 sha 当然一致，但那些改动从没进过任何一次判定 ⇒ 这一趟的绿描述的是
 * "HEAD + 别人半截改动"这个只对本次成立的混合态，而它长得和普通绿一模一样。
 * 面只取 TARGET 这一个路径：别的文件脏不影响这趟读数的可信度，把整棵树判脏只会逼人去 stash 别人的活。
 * 豁免必须带理由并打印在分母行里 —— 静默放行是这一族缺陷的样子，不是它该有的出口。
 */
function assertWorkFaceClean() {
  const rel = relative(REPO, TARGET).replace(/\\/g, '/')
  let out
  try {
    out = execFileSync('git', ['status', '--porcelain', '--', rel], { cwd: REPO, encoding: 'utf8' })
  } catch (error) {
    console.error('[mutate] 拒跑：读不到 `git status` ⇒ "工作面干净"这个前提无法验证，不往下量')
    console.error(`  git: ${String(error.stderr ?? error.message).trim().slice(0, 300)}`)
    process.exit(2)
  }
  const lines = out.split('\n').filter(Boolean)
  if (lines.length === 0) {
    console.log(`[mutate] 工作面体检：${rel} 无未提交改动 ✔（"先提交再跑"从这一版起是机器判据）`)
    return
  }
  const reason = DIRTY_OK.startsWith('--allow-dirty-workface=') ? DIRTY_OK.slice('--allow-dirty-workface='.length).trim() : ''
  if (!reason) {
    console.error(`[mutate] 拒跑：本趟会就地改写 ${rel} 再还原，而它此刻有 ${lines.length} 行未提交改动 ⇒ 绿只会描述"HEAD + 这份改动"的一次性混合态`)
    for (const line of lines) console.error(`  ${line}`)
    console.error(`  二选一：先把这处改动提交（"一卡一提交"本就能满足），或 \`git checkout -- ${rel}\` 丢弃它。`)
    console.error('  确属已知例外才加 --allow-dirty-workface=<为什么>（理由会打印进分母行，别当常态用）。')
    process.exit(2)
  }
  console.log(`[mutate] ⚠ 工作面体检按豁免放行：${rel} 有 ${lines.length} 行未提交改动｜理由=${JSON.stringify(reason)}`)
  console.log('  ⇒ 本轮所有读数都建立在"HEAD + 这份未提交改动"上，别把它当合并就绪态引用。')
}
assertWorkFaceClean()

function writeWithRetry(path, buffer, attempts = 6) {
  for (let i = 0; i < attempts; i += 1) {
    try {
      writeFileSync(path, buffer)
      return
    } catch (error) {
      if (i === attempts - 1) throw error
      const until = Date.now() + 120 * (i + 1)
      while (Date.now() < until) {
        /* Windows 编辑器/杀软占用时的退避 */
      }
    }
  }
}

function restore() {
  writeWithRetry(TARGET, ORIGINAL)
  const now = createHash('sha256').update(readFileSync(TARGET)).digest('hex')
  if (now !== ORIGINAL_SHA) throw new Error(`还原失败：sha256 ${now} ≠ ${ORIGINAL_SHA}`)
}

/**
 * 锁：这一支探针在跑的过程中会把**磁盘上的真文件**换成变异体 ⇒ "进程没走完"意味着留在磁盘上的
 * 可能是一半变异。本轮就撞上了：后台那一趟被外部 kill，M1 那一刀（`status: 'LOST'` → `'SKIP'`）
 * 就留在了工作树里，而 `git status` 只报一句 "M 该文件"，看不出"少了一枚状态词"——
 * 最后是 selftest 的 S2/S3/S5 三条一起红才把它揪出来（三道独立的守卫各响了一次，这半边是好的）。
 * 所以开跑前记下"我进来时长什么样"，退出时（含异常路径）先还原再销锁；
 * 下一趟如果发现锁还在而文件又不等于那个样子 ⇒ 上一趟死在半路，当场停住让人核对，绝不接着往下量。
 */
const LOCK = join(tmpdir(), 'fg-vc160-mutate.lock')
let armed = false
const shaNow = () => createHash('sha256').update(readFileSync(TARGET)).digest('hex')
/** 只问"这个 pid 还在不在"（信号 0 不会真发出去）。EPERM = 在，只是不归我管。 */
function pidAlive(pid) {
  if (typeof pid !== 'number' || !Number.isFinite(pid)) return false
  try {
    process.kill(pid, 0)
    return true
  } catch (error) {
    return error.code === 'EPERM'
  }
}
if (existsSync(LOCK)) {
  let prev = null
  try { prev = JSON.parse(readFileSync(LOCK, 'utf8')) } catch { /* 锁本身读不出，也按"有锁"处理 */ }
  // 先问"持锁的那位还活着吗"：本轮真正的事故是**两趟探针同时在跑**（后台那趟没结束又起了前台一趟），
  // 两边各自 restore 自己读到的 ORIGINAL，磁盘上留下的就是其中一趟的半截变异。
  // 锚点体检与 sha 比对都拦不住这种交错，只有"同一时刻只许一个写者"拦得住。
  if (pidAlive(prev?.pid)) {
    console.error(`[mutate] 拒跑：另一趟探针（pid ${prev.pid}，起跑于 ${prev.startedAt ?? '?'}）正持有锁 ⇒ 本探针会就地改写磁盘上的门禁，两趟并跑必然互相踩。`)
    console.error(`  等它跑完再跑；确认它已经死了就删掉 ${LOCK}（那之后 sha 比对会接手核对现场）。`)
    process.exit(1)
  }
  if (prev?.sha !== shaNow()) {
    console.error(`[mutate] 拒跑：上一趟探针没走完（锁 ${LOCK}），而门禁现值又不等于它进来时的样子 ⇒ 磁盘上可能留着半截变异`)
    console.error(`  锁内 sha=${prev?.sha ?? '（锁文件读不出）'}｜现值 sha=${shaNow()}`)
    console.error('  先人工核对 `git diff -- scripts/v2/check-contract-sync.mjs`（确认是残留就 `git checkout --` 那一格），干净后删掉锁文件再来。')
    process.exit(1)
  }
  console.log('[mutate] 有遗留锁（持锁进程已不在），但门禁内容与它进来时一致 ⇒ 上一趟已还原、只是没销锁，继续')
  rmSync(LOCK, { force: true })
}
writeFileSync(LOCK, JSON.stringify({ sha: ORIGINAL_SHA, pid: process.pid, startedAt: new Date().toISOString() }))
armed = true
process.on('exit', () => {
  try {
    if (armed && shaNow() !== ORIGINAL_SHA) restore()
  } catch { /* 退出路径上不能再抛一次，抛了锁就销不掉了 */ }
  try { rmSync(LOCK, { force: true }) } catch { /* 同上 */ }
})

if (GUARD_ONLY) {
  // 只走到这里 = 只做了"工作面体检 + 抢锁/销锁"两件事，一个变异都不跑 ⇒ 磁盘全程没被改写。
  // 有这一档，"守卫在干净面上确实放行"这条正对照就不必拿一趟真变异去换（也不必给探针加依赖）。
  // 放在锚点体检**之前**是有意的：体检要读门禁内容，而检出树的行尾未必等于开发树，
  // 让一条 CRLF 噪音混进"守卫放行与否"的判据里，报出来的就不是它自己在回答了。
  console.log(`[mutate] 分母：1 项（开跑前体检：工作面 + 锁｜本轮**不跑任何变异、不做锚点体检**，磁盘一点没动）`)
  process.exit(0)
}

function runSelftest() {
  const res = spawnSync(process.execPath, [TARGET, '--selftest'], { cwd: REPO, encoding: 'utf8' })
  const out = `${res.stdout ?? ''}\n${res.stderr ?? ''}`.replace(/\r\n/g, '\n')
  // 除了"哪些样本失效"，还要看得见"哪些样本被跳过"：期望值派生自基线读数的样本，在被变异的那一刀下
  // 往往不是失效而是**整条退出分母**（基线量到 0 ⇒ onlyIf 不成立）。只盯 failedSamples 会把这种
  // 自我调适误判成"变异没打动判据"。
  return {
    exit: res.status ?? -1,
    out,
    failedSamples: [...out.matchAll(/✘\s+(S\d+-[a-z0-9-]+)/g)].map((m) => m[1]),
    skippedSamples: [...out.matchAll(/^－\s+(S\d+[a-z0-9-]*)：/gm)].map((m) => m[1]),
  }
}

/** 直接跑一次门禁（不跑整套自证），拿退出码与合并输出。 */
function gate(args) {
  const res = spawnSync(process.execPath, [TARGET, ...args], { cwd: REPO, encoding: 'utf8' })
  return { exit: res.status ?? -1, out: `${res.stdout ?? ''}\n${res.stderr ?? ''}`.replace(/\r\n/g, '\n') }
}

/** 一次替换都必须恰好命中 1 处：命中 0 处的"变异"是空操作，会被当成"判据有效"蒙混过去。 */
function mutate(source, from, to) {
  const hits = source.split(from).length - 1
  if (hits !== 1) throw new Error(`变异锚点命中 ${hits} 处（要求恰好 1）：${from}`)
  // 替换体走**函数**而不是字符串：门禁里那些 fail 行的文案带着 `${where}`、`$ref` 这类片段，
  // 按字符串替换时 `$&`/`$'`/`` $` `` 会被当成"插入匹配内容"的特殊记号，改出来的就不是我要的那一行。
  return source.replace(from, () => to)
}

const LOAD_PROOF = (() => {
  // 常量值与现网漂移都不是本探针的"期望"，一律当场从磁盘/输出里读。
  // 钉死成 `= 3` 的那版在 E 棘轮被别的泳道改成 0 之后立刻命中 0 处 —— 而"命中 0 处"要么是拒绝动手（我这版的行为），
  // 要么更糟：静默空操作后被当成"判据有效"。
  const src = ORIGINAL.toString('utf8')
  const decl = /^const RESPONSE_DRIFT_MAXIMUM = (\d+)$/m.exec(src)
  if (!decl) throw new Error('探针失效：磁盘上找不到 RESPONSE_DRIFT_MAXIMUM 的声明行，加载证明无从注入')
  const gate = spawnSync(process.execPath, [TARGET], { cwd: REPO, encoding: 'utf8' })
  const baseline = /漂移 (\d+)\/(\d+)/.exec(`${gate.stdout ?? ''}${gate.stderr ?? ''}`)
  if (!baseline) throw new Error(`探针失效：现网跑不出"漂移 N/M"读数（exit=${gate.status}），加载证明没有可比对的基线`)
  const injected = Number(decl[1]) === 77 ? 78 : 77
  return {
    id: 'L0-load-proof',
    why: '证明改磁盘上的这份文件，门禁运行时就读到了新值（selftest 的夹具拷的也是这份磁盘内容）',
    from: decl[0],
    to: `const RESPONSE_DRIFT_MAXIMUM = ${injected}`,
    assert(out) {
      const needle = `漂移 ${baseline[1]}/${injected}`
      return out.includes(needle) ? [] : [`输出里找不到 ${needle} ⇒ 子进程加载的不是被变异构件`]
    },
  }
})()

/**
 * 从磁盘上的门禁里现取一行做锚点。
 * 为什么现取而不是抄在探针里：把行内容钉死，别人改个措辞就变成"命中 0 处 = 空变异"，
 * 而空变异会被读成"判据有效"（LOAD_PROOF 那条注释说的就是这件事）。
 */
function lineOf(re, why) {
  const m = re.exec(ORIGINAL.toString('utf8'))
  if (!m) throw new Error(`探针失效：找不到锚点行（${why}）⇒ 这条变异会静默空操作`)
  return m[0]
}

/**
 * 把某一枚 `fail(…)` 改成 `if (false) fail(…)`：只让这一格不再报告，循环与 `continue` 原样保留。
 * 锚点从磁盘现取（措辞变了就重新匹配，命中 0 处直接停），同一枚规则 ID 在源码里出现两次时
 * 用文案里那一段只有该出口才有的话把两处分开。
 */
function mute(re, why) {
  const from = lineOf(re, why)
  return { from, to: from.replace(/\bfail\(/, 'if (false) fail(') }
}

const MUTANTS = [
  {
    id: 'M1-coverage-lost-becomes-skip',
    why: '摘掉"下限>0 却扫不到 Controller ⇒ 判失败"这条主判据（VC-160 的头条假绿通道）',
    from: "      status: 'LOST',",
    to: "      status: 'SKIP',",
    expectSamples: ['S2-backend-unwired', 'S3-unwired-with-e-slack', 'S5-shape-root-deleted'],
  },
  {
    id: 'M2-shape-scan-lost-disabled',
    why: '让 B=OK 而 C/D/E 零对账时不再判失败（交付层包漂移的兜底）',
    from: "  if (backend.status === 'OK' && shapeGaps.length > 0) {",
    to: '  if (false && shapeGaps.length > 0) {',
    expectSamples: ['S4-shape-root-moved'],
  },
  {
    id: 'M3-empty-input-ratchet-advice',
    why: '恢复"零对账也建议把棘轮改小"——这正是把人推向棘轮=0 的那句误导',
    from: 'responses.problems.length < RESPONSE_DRIFT_MAXIMUM && responses.compared > 0',
    to: 'responses.problems.length < RESPONSE_DRIFT_MAXIMUM',
    expectSamples: ['S10-greenfield-skip'],
  },
  {
    id: 'M4-zero-compare-prints-ok',
    why: '让 D/E 在一条都没比的时候自称 OK（空输入与零结果不可区分的打印面）',
    from: "${responses.compared > 0 ? 'OK' : 'SKIP'}",
    to: "'OK'",
    expectSamples: ['S10-greenfield-skip'],
  },
  {
    id: 'M5-stray-diagnosis-gone',
    why: '去掉"扫描根之外还有多少个 @*Mapping"的诊断计数 ⇒ 漂移不再可归因',
    from: '  const strays = strayMappingFiles()',
    to: '  const strays = 0',
    expectSamples: ['S4-shape-root-moved'],
  },
  {
    id: 'M6-blind-spots-stop-being-named',
    why: 'A 侧未解析只报个数、不逐条点名（本轮新判据的反面：计数回到没人能接手的形状）',
    from: '      for (const site of summary.client.unresolvedSites) console.log(`  · ${site}`)',
    to: '      void summary.client.unresolvedSites',
    expectSamples: ['S13-blind-spots-named'],
  },
  {
    id: 'M7-e-denominator-check-lost',
    why: 'E 段"该比集合"少计一条时，分母闭合判据必须响；把它改哑 ⇒ S1/S13 这两条恒真的样本会一起失去鉴别力',
    from: '      candidates += 1',
    to: '      candidates += 0',
    expectSamples: ['S1-pristine', 'S13-blind-spots-named'],
  },
  {
    id: 'M8-c-status-decoupled-from-hits',
    why: '把 C 打印行的状态词重新只绑"扫描跑没跑起来"（现网命中 0 处时看不出问题，宽根/新代码一命中就自称 OK）',
    from: "wire.hits.length === 0 ? 'OK' : '不 OK'",
    to: "'OK'",
    expectSamples: ['S15-wire-drift-bites'],
  },
  {
    id: 'M9-descriptor-star-listing-gone',
    why: 'A 描述符只留计数、★ 明细清空：有计数就等于"看得见"是本卡反复踩的同一个坑，S13 必须因此失效',
    from: '    for (const item of blindDescriptors) console.log(',
    to: '    for (const item of []) console.log(',
    expectSamples: ['S13-blind-spots-named'],
  },
  {
    // B2 是 L8 在 27704232 一侧加进我这个文件的，进来时零样本承重 —— 这两条反向对照就是我补样本的"先红"：
    // 判据被摘掉时新样本必须失效，否则 S18~S20 与装饰无异。
    id: 'M10-b2-unbacked-loop-gone',
    why: '把 B2"逐条操作查后端有没有处理器"的循环换成空数组：无处理器恒为 0，未登记那条判据当场失效；'
      + 'S18 则不是"通过"而是**整条退出分母**（它的期望值来自基线读数，基线被这一刀打到 0 ⇒ onlyIf 不成立）——'
      + '这正是要显式断言的形状：只盯 failedSamples 会把它误读成"变异没打动判据"。',
    from: '    for (const key of operations.keys()) {',
    to: '    for (const key of []) {',
    expectSamples: ['S19-b2-unregistered-bites'],
    expectSkipped: ['S18-b2-ceiling-bites'],
  },
  {
    id: 'M11-b2-stale-loop-gone',
    why: '把 B2 的"登记表里还有没有作数"循环换成空数组：过期登记不再被点，S20 必须失效',
    from: '    for (const key of BACKEND_MISSING_WITH_REASON.keys()) {',
    to: '    for (const key of []) {',
    expectSamples: ['S20-b2-stale-registration-bites'],
  },
  {
    // §九 那族"只报计数不报名字"的最后一处面（登记未调用 N 条）：摘掉点名行，S13 必须因此失效。
    id: 'M12-registration-naming-gone',
    why: 'A 侧"登记未调用"只报条数、不打印每条的理由文本：理由就是登记的唯一合法性来源，看不见等于没人核',
    from: '    for (const line of summary.registeredContractOnlySites) console.log(',
    to: '    for (const line of []) console.log(',
    expectSamples: ['S13-blind-spots-named'],
  },
  {
    // B 缺口那一行"退化成只报计数"：判红本来就有（A 侧反向对账），要钉住的是"点名是哪条路由"这半段。
    // 摘掉 keys 的拼接 ⇒ S21 的第三条期望必须落空。
    id: 'M13-b-gap-naming-gone',
    why: '`B 缺口：N 条` 不说是哪几条 ⇒ 接手的人只能自己开 --json 或重跑，等于把这行退化成告警计数',
    from: '        console.log(`[check-contract-sync] B 缺口：前端在调而后端未实现 ${coverage.missing} 条：${coverage.keys.join(\'、\')}`)',
    to: '        console.log(`[check-contract-sync] B 缺口：前端在调而后端未实现 ${coverage.missing} 条`)',
    expectSamples: ['S21-inuse-unbacked-bites'],
  },
  // ---- F 段（管理端筛选值域）：八处判据面各自一把反向对照 ----
  // F 段是 L8 在 `425d216d` 一侧并进来的，进来时 12 枚规则 ID 零样本承重（§十七 记的欠账）。
  // 下面每条只把**一个循环/一个守卫**改哑，断言预期样本恰好因此失效。
  {
    id: 'M14-f-domain-pair-loop-gone',
    why: '把"契约枚举 ⇄ 前端下拉数组"的逐条对账循环换成空数组：DRIFT / ARRAY_MISSING 全塌',
    from: '  for (const [enumName, arrayName] of ADMIN_DOMAIN_PAIRS) {',
    to: '  for (const [enumName, arrayName] of []) {',
    expectSamples: ['S22-f-domain-drift-bites', 'S23-f-array-missing-bites', 'S30-f-enum-renamed-bites'],
    // 这一刀还会顺带打塌三条"恒真/恒绿"样本：清单循环空转 ⇒ compared 掉到覆盖度地板以下
    // ⇒ STATE_DOMAIN_COVERAGE_REGRESSION 响。**这是好事**（地板不是装饰），但必须写明白：
    // 不写进白名单的话，"实报比预期多"就没人看得见；写死了又不许它变少，就是给自己埋雷。
    collateral: ['S1-pristine', 'S10-greenfield-skip', 'S13-blind-spots-named'],
  },
  {
    id: 'M15-f-source-missing-guard-gone',
    why: '摘掉"前端值域文件读不到"那条 fail：这一格退回它本卡要杀的原形——零项对账照样判通过',
    from: lineOf(/^ {4}fail\(problems, 'STATE_DOMAIN_SOURCE_MISSING'.*$/m, 'STATE_DOMAIN_SOURCE_MISSING 的 fail 行'),
    to: '    void problems',
    expectSamples: ['S24-f-source-missing-bites'],
  },
  {
    id: 'M16-f-param-pair-loop-gone',
    why: '把"查询参数 state ⇄ 行 schema state 同一枚枚举"的循环换成空数组：SIDE_DRIFT / SIDE_MISSING 全塌',
    from: '  for (const [path, recordName, enumName] of ADMIN_PARAM_PAIRS) {',
    to: '  for (const [path, recordName, enumName] of []) {',
    expectSamples: ['S28-f-side-drift-bites', 'S29-f-side-missing-bites', 'S30-f-enum-renamed-bites'],
    // S32 也算顺带塌掉：`STATE_DOMAIN_UNRESOLVABLE` 是 `resolveSchema` 在这一段循环里被调用时才打的，
    // 把循环换掉 ⇒ 那格判据连输入都没有 —— 这正是"两条样本共用一处判据"的形状，登记明白比让它悄悄多塌一条好。
    collateral: ['S1-pristine', 'S10-greenfield-skip', 'S13-blind-spots-named', 'S32-f-dangling-ref-bites'],
  },
  {
    id: 'M17-f-derived-param-loop-gone',
    why: '把"契约里派生出的带 state 路由"这条正向对账换成空数组：清单被人为缩小就再也没人发现',
    from: '  for (const path of derivedParamPaths) {',
    to: '  for (const path of []) {',
    expectSamples: ['S25-f-param-unregistered-bites'],
  },
  {
    id: 'M18-f-registered-param-loop-gone',
    why: '把反向对账（登记里还有没有作数）换成空数组：过期登记不再被点',
    from: '  for (const path of registeredPaths) {',
    to: '  for (const path of []) {',
    expectSamples: ['S27-f-param-stale-bites'],
  },
  {
    id: 'M19-f-derived-enum-loop-gone',
    why: '把"契约每枚 Admin*State 都要有归属"的派生循环换成空数组：新枚举没人对账也不响',
    from: '  for (const enumName of derivedStateEnums) {',
    to: '  for (const enumName of []) {',
    expectSamples: ['S26-f-enum-unpaired-bites', 'S30-f-enum-renamed-bites'],
  },
  {
    id: 'M20-f-paired-enum-loop-gone',
    why: '把"清单登记的枚举在契约里还是不是枚举"换成空数组：清单自己过期就看不见',
    from: '  for (const enumName of pairedEnums) {',
    to: '  for (const enumName of []) {',
    expectSamples: ['S30-f-enum-renamed-bites'],
  },
  {
    id: 'M21-f-subset-loop-gone',
    why: '把子集路由（真子集 + 点名例外）那一整段换成空数组：响应侧多出一格没人问"为什么筛不了"',
    from: '  for (const [path, recordName, enumName, extras] of ADMIN_PARAM_SUBSET_PAIRS) {',
    to: '  for (const [path, recordName, enumName, extras] of []) {',
    expectSamples: ['S31-f-subset-extra-value-bites'],
    // 地板补上第三条清单之后，这一刀在**现网代码**上就会自己响（修前不会：见 `f-floor-before-after.txt`，
    // 那一版打印的是"15/15 项对账"——分母跟着漏掉的这一段一起缩，正是本卡的"自我调适分母"族）。
    collateral: ['S1-pristine', 'S10-greenfield-skip', 'S13-blind-spots-named'],
  },
  {
    id: 'M22-f-unresolvable-ref-guard-gone',
    why: '摘掉"$ref 指向不存在的位置"那一格：引用悬空就此退回"没得比"（resolveSchema 只剩 return null）',
    from: "  if (!node) fail(problems, 'STATE_DOMAIN_UNRESOLVABLE',",
    to: "  if (!node) return null\n  if (!node && false) fail(problems, 'STATE_DOMAIN_UNRESOLVABLE',",
    expectSamples: ['S32-f-dangling-ref-bites'],
  },
  // ---- A/B 侧与"契约多余"那几格：`probe-rule-coverage.cjs` 点名的 8 枚孤儿判据，各自一把反向对照 ----
  // 统一写法是 `if (false) fail(…)` —— 只让那一格不再报告，`continue`/循环结构原样保留。
  // 为什么不用 `of []` 那种摘循环的写法：这里要证的正是"这一枚规则 ID 会响"，把整段输入抽走
  // 等于连别的判据一起断粮（M14/M16 的 collateral 就是那样的例子），证明力会糊掉。
  {
    id: 'M23-client-unbound-gone',
    why: '摘掉"前端调了一条契约里没有的路径"：断链不再报，页面 404 才算得清',
    from: "fail(problems, 'CLIENT_UNBOUND',",
    to: "if (false) fail(problems, 'CLIENT_UNBOUND',",
    expectSamples: ['S33-client-unbound-bites'],
  },
  {
    id: 'M24-client-verb-mismatch-gone',
    why: '摘掉"路径存在而动词不在契约允许集合里"：只比路径的写法就此看不见 405',
    from: "fail(problems, 'CLIENT_METHOD_MISMATCH',",
    to: "if (false) fail(problems, 'CLIENT_METHOD_MISMATCH',",
    expectSamples: ['S34-client-verb-mismatch-bites'],
  },
  {
    id: 'M25-client-literal-guard-gone',
    why: '摘掉契约外路径字面量的兜底判据：抽在常量表里、没被抽成调用的 URL 就此隐身',
    from: "fail(problems, 'CLIENT_UNBOUND_LITERAL',",
    to: "if (false) fail(problems, 'CLIENT_UNBOUND_LITERAL',",
    expectSamples: ['S35-client-offcontract-literal-bites'],
  },
  {
    id: 'M26-backend-unparseable-gone',
    why: '摘掉"注解解析不了"：截断/合并残留的文件会把路由静默漏出分母（与空输入同族）',
    from: "fail(problems, 'BACKEND_UNPARSEABLE',",
    to: "if (false) fail(problems, 'BACKEND_UNPARSEABLE',",
    expectSamples: ['S39-backend-unparseable-bites'],
  },
  {
    id: 'M27-backend-bad-prefix-gone',
    why: '摘掉"/api/v2 前缀"这一格：写成 v1 前缀的映射不再被点名',
    from: "fail(problems, 'BACKEND_BAD_PREFIX',",
    to: "if (false) fail(problems, 'BACKEND_BAD_PREFIX',",
    expectSamples: ['S36-backend-bad-prefix-bites'],
  },
  {
    id: 'M28-backend-undocumented-gone',
    why: '摘掉"后端有路由而契约没声明"：实现跑在契约前面就没人拦',
    from: "fail(problems, 'BACKEND_UNDOCUMENTED',",
    to: "if (false) fail(problems, 'BACKEND_UNDOCUMENTED',",
    expectSamples: ['S37-backend-undocumented-bites'],
  },
  {
    id: 'M29-backend-verb-mismatch-gone',
    why: '摘掉"路径在契约里而动词不在"：动词维度整条轴消失，路径对上就算过',
    from: "fail(problems, 'BACKEND_METHOD_MISMATCH',",
    to: "if (false) fail(problems, 'BACKEND_METHOD_MISMATCH',",
    expectSamples: ['S38-backend-verb-mismatch-bites'],
  },
  {
    id: 'M30-contract-unconsumed-gone',
    why: '摘掉"契约路由既无前端调用也未登记理由"：契约可以无限长而没人接',
    from: "for (const key of unregistered) fail(problems, 'CONTRACT_UNCONSUMED',",
    to: "for (const key of unregistered) if (false) fail(problems, 'CONTRACT_UNCONSUMED',",
    expectSamples: ['S40-contract-unconsumed-bites'],
  },
  // ---- F 段第二条腿（不叫 state 的枚举入参）+ G 段（查询参数三边对账）：20 枚判据各一把反向对照 ----
  // 并进来时 18 枚规则 ID 零样本承重（handoff §9 那张清单就是探针点名点出来的）。写法与 M23~M30 一致：
  // 只把那一枚 `fail(` 改成 `if (false) fail(`，抽掉输入（换掉循环、删掉登记）那种打法会把别的判据一起断粮。
  {
    id: 'M31-enum-param-pair-stale-gone',
    why: '摘掉"登记的枚举入参在契约里已经没了"：一条空转的登记就此没人点名',
    ...mute(/^[ \t]*fail\(problems, 'ENUM_PARAM_PAIR_STALE',/m, 'ENUM_PARAM_PAIR_STALE 的 fail 行'),
    expectSamples: ['S41-f-enum-param-stale-bites'],
  },
  {
    id: 'M32-enum-param-side-drift-gone',
    why: '摘掉"两侧必须是同一枚枚举"（判身份不判取值）：内联抄一份同值枚举就此看不出来',
    ...mute(/^[ \t]*fail\(problems, 'ENUM_PARAM_SIDE_DRIFT',/m, 'ENUM_PARAM_SIDE_DRIFT 的 fail 行'),
    // S46 也钉这一枚：那一刀（退回裸 string）同时打塌身份侧与派生侧，两条判据共用一处调用点。
    expectSamples: ['S42-f-enum-side-drift-bites', 'S46-f-enum-param-shape-lost-bites'],
  },
  {
    id: 'M33-enum-param-row-not-required-gone',
    why: '摘掉"筛选入参那一格必须恒下发"：页面为"服务端发没发"再猜一次的形状不再被拦',
    ...mute(/^[ \t]*fail\(problems, 'ENUM_PARAM_ROW_NOT_REQUIRED',/m, 'ENUM_PARAM_ROW_NOT_REQUIRED 的 fail 行'),
    expectSamples: ['S43-f-enum-row-not-required-bites'],
  },
  {
    id: 'M34-enum-param-domain-unpaired-gone',
    why: '摘掉"用来筛值的枚举必须有前端下拉数组"：值域链路断在第一跳也不响',
    ...mute(/^[ \t]*fail\(problems, 'ENUM_PARAM_DOMAIN_UNPAIRED',/m, 'ENUM_PARAM_DOMAIN_UNPAIRED 的 fail 行'),
    expectSamples: ['S44-f-enum-domain-unpaired-bites'],
  },
  {
    id: 'M35-enum-param-unregistered-gone',
    why: '摘掉"派生出的枚举入参必须登记"：新接一枚枚举筛选就是暗路',
    ...mute(/^[ \t]*fail\(problems, 'ENUM_PARAM_UNREGISTERED',/m, 'ENUM_PARAM_UNREGISTERED 的 fail 行'),
    expectSamples: ['S45-f-enum-param-unregistered-bites'],
  },
  {
    id: 'M36-enum-param-stale-gone',
    why: '摘掉"登记的入参在契约里已经不是枚举形状"：清单自己过期就看不见',
    ...mute(/^[ \t]*fail\(problems, 'ENUM_PARAM_STALE',/m, 'ENUM_PARAM_STALE 的 fail 行'),
    expectSamples: ['S46-f-enum-param-shape-lost-bites'],
  },
  {
    id: 'M37-query-param-unresolvable-ref-gone',
    why: '摘掉"$ref 落不到节点"那一处出口：读不出等于"契约没声明"，整条路由静默退出分母',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PARAM_UNRESOLVABLE',.*落不到节点/m, 'QUERY_PARAM_UNRESOLVABLE 的 $ref 分支'),
    expectSamples: ['S47-g-param-unresolvable-bites'],
  },
  {
    id: 'M38-query-param-unresolvable-name-gone',
    why: '摘掉同一枚判据的"没有 name"那一处出口：两次 fail 各自一条出口，一刀只摘得掉一处',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PARAM_UNRESOLVABLE',.*没有 name/m, 'QUERY_PARAM_UNRESOLVABLE 的 name 分支'),
    expectSamples: ['S60-g-param-nameless-bites'],
  },
  {
    id: 'M39-query-handler-unparseable-gone',
    why: '摘掉"签名读不出来"：截断/合并残留的处理器会被当成"参数都读了"',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_HANDLER_UNPARSEABLE',/m, 'QUERY_HANDLER_UNPARSEABLE 的 fail 行'),
    expectSamples: ['S56-g-handler-unparseable-bites'],
  },
  {
    id: 'M40-query-param-decl-unparseable-gone',
    why: '摘掉"markers 与 declared 对不上账"：形状外的那枚 @RequestParam 会被读成两种相反的假结论',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PARAM_DECL_UNPARSEABLE',/m, 'QUERY_PARAM_DECL_UNPARSEABLE 的 fail 行'),
    expectSamples: ['S58-g-param-decl-unparseable-bites'],
  },
  {
    id: 'M41-query-handler-duplicate-gone',
    why: '摘掉"同一条 GET 两个处理器"：谁读这枚参数无法裁决时，拿其中一个当"都判过了"',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_HANDLER_DUPLICATE',/m, 'QUERY_HANDLER_DUPLICATE 的 fail 行'),
    expectSamples: ['S57-g-handler-duplicate-bites'],
  },
  {
    id: 'M42-query-registry-missing-gone',
    why: '摘掉"能力登记表找不到"：G 段没有第三边时不许塌成"零条登记也算对账通过"',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_REGISTRY_MISSING',/m, 'QUERY_REGISTRY_MISSING 的 fail 行'),
    expectSamples: ['S54-g-registry-missing-bites'],
  },
  {
    id: 'M43-query-registry-unparseable-gone',
    why: '摘掉"key 与 kind 配对少一条"：改个引号写法就能让整段第三边读不出来而不响',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_REGISTRY_UNPARSEABLE',/m, 'QUERY_REGISTRY_UNPARSEABLE 的 fail 行'),
    expectSamples: ['S55-g-registry-unparseable-bites'],
  },
  {
    id: 'M44-query-param-no-handler-gone',
    why: '摘掉"有参数没处理器"：一条没实现的路由在 G 段留下无人认领的未判分',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PARAM_NO_HANDLER',/m, 'QUERY_PARAM_NO_HANDLER 的 fail 行'),
    expectSamples: ['S59-g-param-no-handler-bites'],
  },
  {
    id: 'M45-query-gap-dead-gone',
    why: '摘掉"登记说没读而处理器真读了"：§70 那条成因从此没人拦，页面永远退回本地筛',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_GAP_DEAD',/m, 'QUERY_GAP_DEAD 的 fail 行'),
    expectSamples: ['S50-g-gap-dead-bites'],
  },
  {
    id: 'M46-query-param-not-declared-gone',
    why: '摘掉"参数表里没有这枚契约参数"：Spring 直接丢掉的那一类就此隐身',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PARAM_NOT_DECLARED',/m, 'QUERY_PARAM_NOT_DECLARED 的 fail 行'),
    expectSamples: ['S48-g-param-not-declared-bites'],
  },
  {
    id: 'M47-query-param-unbound-gone',
    why: '摘掉"收了却没用"：管理员看到"筛了，没变化"的那一格又回到只有一行注释守着',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PARAM_UNBOUND',/m, 'QUERY_PARAM_UNBOUND 的 fail 行'),
    expectSamples: ['S49-g-param-unbound-bites'],
  },
  {
    id: 'M48-query-gap-key-shape-gone',
    why: '摘掉"登记键形状不合约定"：拼不上键的登记永远匹配不上，却静默算一条在册',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_GAP_KEY_SHAPE',/m, 'QUERY_GAP_KEY_SHAPE 的 fail 行'),
    expectSamples: ['S51-g-gap-key-shape-bites'],
  },
  {
    id: 'M49-query-gap-stale-param-gone',
    why: '摘掉"登记的参数在契约里已经没了"那一处出口：过期登记不删，本地谓词永远挂着',
    // 这一枚规则 ID 在源码里是两次 `fail`，而文案各在**下一行**（`fail(` 那行不含判据文本）⇒
    // 锚点必须把守卫行一起吃进来，才能唯一选中"参数那一侧"的那一处。
    ...mute(/^ {4}if \(!declared\.includes\(parsed\[2\]\)\) \{\r?\n {6}fail\(problems, 'QUERY_GAP_STALE',/m,
      'QUERY_GAP_STALE 的参数分支（守卫行 + fail 行）'),
    expectSamples: ['S52-g-gap-stale-param-bites'],
  },
  {
    id: 'M50-query-gap-stale-route-gone',
    why: '摘掉"登记的整条路由不在契约里"那一处出口：路由改名/撤掉时这一支至死没人证明过会响',
    ...mute(/^ {4}if \(!declared\) \{\r?\n {6}fail\(problems, 'QUERY_GAP_STALE',/m,
      'QUERY_GAP_STALE 的路由分支（守卫行 + fail 行）'),
    expectSamples: ['S53-g-gap-stale-route-bites'],
  },
  // ===== 本轮（第七次补样本）：G 段反向那一半 6 枚 + H 段 13 枚，全部由 L8 在 `ba57e2c7` 一侧并进来 =====
  {
    id: 'M51-path-var-unbound-gone',
    why: '摘掉"模板里有 {id} 而方法没绑"：那一段路径被静默忽略（任何 id 都拿到同一个结果），从此没人拦',
    ...mute(/^[ \t]*fail\(problems, 'PATH_VAR_UNBOUND',/m, 'PATH_VAR_UNBOUND 的 fail 行'),
    expectSamples: ['S63-g-path-var-unbound-bites'],
  },
  {
    id: 'M52-path-var-unused-gone',
    why: '摘掉"绑了却没人用"：路径里的 id 收了就丢，与查询参数不参与查询同一种缺陷、换了个藏身处',
    ...mute(/^[ \t]*fail\(problems, 'PATH_VAR_UNUSED',/m, 'PATH_VAR_UNUSED 的 fail 行'),
    expectSamples: ['S64-g-path-var-unused-bites'],
  },
  {
    id: 'M53-path-var-not-in-template-gone',
    why: '摘掉"绑了而模板里没那一段"（M51 的反方向）：真打过来是 500 MissingPathVariable',
    ...mute(/^[ \t]*fail\(problems, 'PATH_VAR_NOT_IN_TEMPLATE',/m, 'PATH_VAR_NOT_IN_TEMPLATE 的 fail 行'),
    expectSamples: ['S65-g-path-var-not-in-template-bites'],
  },
  {
    id: 'M54-query-param-undocumented-gone',
    why: '摘掉"处理器收了契约说不出来的参数"：B 段只按路径对账，这一格是一个没人审计过的输入面',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PARAM_UNDOCUMENTED',/m, 'QUERY_PARAM_UNDOCUMENTED 的 fail 行'),
    expectSamples: ['S61-g-param-undocumented-bites'],
  },
  {
    id: 'M55-query-reverse-empty-gone',
    why: '摘掉"反向空转"这条分母判据：键前缀写错时，"0 条契约外参数"就变成一条永真结论',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_REVERSE_EMPTY',/m, 'QUERY_REVERSE_EMPTY 的 fail 行'),
    expectSamples: ['S62-g-reverse-empty-bites'],
  },
  {
    id: 'M56-pathvar-decl-unparseable-gone',
    why: '摘掉"@PathVariable 解析不出声明"：形状外的路径变量会被读成"这一格没有路径变量要判"',
    ...mute(/^[ \t]*fail\(problems, 'QUERY_PATHVAR_DECL_UNPARSEABLE',/m, 'QUERY_PATHVAR_DECL_UNPARSEABLE 的 fail 行'),
    expectSamples: ['S66-g-pathvar-decl-unparseable-bites'],
  },
  {
    id: 'M57-emit-schema-unnamed-gone',
    why: '摘掉"响应行 schema 是内联对象"：那一格没有名字 ⇒ 从此不进 H 的分母，值域再也没人对账',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_SCHEMA_UNNAMED',/m, 'EMIT_SCHEMA_UNNAMED 的 fail 行'),
    expectSamples: ['S67-h-schema-unnamed-bites'],
  },
  {
    id: 'M58-emit-cells-empty-gone',
    why: '摘掉"契约侧一枚枚举格都没派生出来"：分母塌与"这条路由不需要判值域"对外同形（VC-160 的头条形状）',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_CELLS_EMPTY',/m, 'EMIT_CELLS_EMPTY 的 fail 行'),
    expectSamples: ['S68-h-cells-empty-bites'],
  },
  {
    id: 'M59-emit-registry-missing-gone',
    why: '摘掉"找不到出参登记表"：整个第二边没了却被读成零格对账通过',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_REGISTRY_MISSING',/m, 'EMIT_REGISTRY_MISSING 的 fail 行'),
    expectSamples: ['S69-h-registry-missing-bites'],
  },
  {
    id: 'M60-emit-registry-parens-gone',
    why: '摘掉 EMIT_REGISTRY_UNPARSEABLE 的**配对括号**那一处出口（两次 fail 的第一次）',
    ...mute(/^ {2}if \(close < 0\) \{\r?\n {4}fail\(problems, 'EMIT_REGISTRY_UNPARSEABLE',/m,
      'EMIT_REGISTRY_UNPARSEABLE 的括号分支（守卫行 + fail 行）'),
    expectSamples: ['S70-h-registry-unparseable-parens-bites'],
  },
  {
    id: 'M61-emit-registry-pair-gone',
    why: '摘掉 EMIT_REGISTRY_UNPARSEABLE 的**键+常量配对**那一处出口：形状外的登记静默不参与对账',
    ...mute(/^ {2}if \(entries\.length !== declared\) \{\r?\n {4}fail\(problems, 'EMIT_REGISTRY_UNPARSEABLE',/m,
      'EMIT_REGISTRY_UNPARSEABLE 的配对分支（守卫行 + fail 行）'),
    expectSamples: ['S71-h-registry-unparseable-pair-bites'],
  },
  {
    id: 'M62-emit-cell-no-callsite-gone',
    why: '摘掉"登记了值域却没有调用点"：闸门是空的，值仍原样出去，而表上看着"已登记"',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_CELL_NO_CALLSITE',/m, 'EMIT_CELL_NO_CALLSITE 的 fail 行'),
    expectSamples: ['S72-h-cell-no-callsite-bites'],
  },
  {
    id: 'M63-emit-cell-unregistered-gone',
    why: '摘掉"契约声明的格既没登记值域也没登记不发"：这一格发什么都不判',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_CELL_UNREGISTERED',/m, 'EMIT_CELL_UNREGISTERED 的 fail 行'),
    expectSamples: ['S73-h-cell-unregistered-bites'],
  },
  {
    id: 'M64-emit-cell-stale-gone',
    why: '摘掉"登记表里的格已不是契约枚举格"：闸门继续为不存在的坐标判值域（与 M65 那对是同一族）',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_CELL_STALE',/m, 'EMIT_CELL_STALE 的 fail 行'),
    expectSamples: ['S74-h-cell-stale-bites'],
  },
  {
    id: 'M65-emit-callsite-unregistered-gone',
    why: '摘掉"调用点按未登记的键过闸"：运行时必然 500 而门禁全绿。S79 也断言这一条 ⇒ 两条样本一起塌',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_CALLSITE_UNREGISTERED',/m, 'EMIT_CALLSITE_UNREGISTERED 的 fail 行'),
    expectSamples: ['S79-h-gap-callsite-conflict-bites', 'S80-h-callsite-unregistered-bites'],
  },
  {
    id: 'M66-emit-const-unresolved-gone',
    why: '摘掉"登记指向的常量读不出定义"：悬空引用在打印面上与"过闸"同形',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_CONST_UNRESOLVED',/m, 'EMIT_CONST_UNRESOLVED 的 fail 行'),
    expectSamples: ['S75-h-const-unresolved-bites'],
  },
  {
    id: 'M67-emit-domain-drift-gone',
    why: '摘掉"登记值域与契约不一致"：值域对不上时页面把域外的值渲染成空白',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_DOMAIN_DRIFT',/m, 'EMIT_DOMAIN_DRIFT 的 fail 行'),
    expectSamples: ['S76-h-domain-drift-bites'],
  },
  {
    id: 'M68-emit-mode-wrong-gone',
    why: '摘掉"必发格走了省略出口"：等于替管理员抹掉一列，而这一段只看见"过了一道闸"',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_MODE_WRONG',/m, 'EMIT_MODE_WRONG 的 fail 行'),
    expectSamples: ['S77-h-mode-wrong-bites'],
  },
  {
    id: 'M69-emit-gap-stale-gone',
    why: '摘掉"登记说不发而服务端在发"：那条死登记将来会把真问题读成"已登记的缺口"',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_GAP_STALE',/m, 'EMIT_GAP_STALE 的 fail 行'),
    expectSamples: ['S78-h-gap-stale-bites'],
  },
  {
    id: 'M70-emit-gap-callsite-conflict-gone',
    why: '摘掉"两侧各说一遍"那一处：同一条格既登记不发又有调用点，两种说法各管一半、合起来没人管',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_GAP_CALLSITE_CONFLICT',/m, 'EMIT_GAP_CALLSITE_CONFLICT 的 fail 行'),
    expectSamples: ['S79-h-gap-callsite-conflict-bites'],
  },
  // ===== 第七次补样本（`9389610e` 带进来的 H 段第二/三/四刀，15 枚判据 / 17 处 fail）=====
  {
    id: 'M71-shape-unparseable-record-gone',
    why: '摘掉 EMIT_SHAPE_UNPARSEABLE 的**分量表**那一处出口：读不出来的 record 会被当作"这一格没有分量要判"',
    ...mute(/^ {6}if \(!components\) \{\r?\n {8}fail\(problems, 'EMIT_SHAPE_UNPARSEABLE',/m,
      'EMIT_SHAPE_UNPARSEABLE 的分量表分支（守卫行 + fail 行）'),
    expectSamples: ['S81-h-shape-unparseable-record-bites'],
  },
  {
    id: 'M72-shape-unparseable-span-gone',
    why: '摘掉同一枚判据的**实参区间**那一处出口：那一处发射的槽位读不出来，却会被算成"已经过闸"',
    ...mute(/^ {6}if \(close < 0\) \{\r?\n {8}fail\(problems, 'EMIT_SHAPE_UNPARSEABLE',/m,
      'EMIT_SHAPE_UNPARSEABLE 的实参区间分支（守卫行 + fail 行）'),
    expectSamples: ['S82-h-shape-unparseable-span-bites'],
  },
  {
    id: 'M73-row-no-shape-gone',
    why: '摘掉"契约行没有载体形状"：视图换形状之后，逐构造点那一句就在这一行上永远空转',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_ROW_NO_SHAPE',/m, 'EMIT_ROW_NO_SHAPE 的 fail 行'),
    expectSamples: ['S83-h-row-no-shape-bites'],
  },
  {
    id: 'M74-shape-ambiguous-gone',
    why: '摘掉"一枚形状服务两张行"：那时"这一处发射的是哪一格的值"根本没有答案，判据却会照报通过',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_SHAPE_AMBIGUOUS',/m, 'EMIT_SHAPE_AMBIGUOUS 的 fail 行'),
    expectSamples: ['S84-h-shape-ambiguous-bites'],
  },
  {
    id: 'M75-site-no-gate-gone',
    why: '摘掉"某一处发射没过闸"（missing>0 那一侧）：§74.7 那一格"一处接闸 + 一处裸发"从此全绿',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_SITE_NO_GATE',/m, 'EMIT_SITE_NO_GATE 的 fail 行'),
    expectSamples: ['S85-h-site-no-gate-bites'],
  },
  {
    id: 'M76-gate-not-on-shape-gone',
    why: '摘掉"闸不长在发射形状上"（total===0 那一侧，与 M75 是同一处 if/else 的两半）：换了构造目标的闸调用会被读成已接线',
    ...mute(/^[ \t]*fail\(problems, 'EMIT_GATE_NOT_ON_SHAPE',/m, 'EMIT_GATE_NOT_ON_SHAPE 的 fail 行'),
    expectSamples: ['S86-h-gate-not-on-shape-bites'],
  },
  {
    id: 'M77-present-cell-not-required-gone',
    why: '摘掉"给可选格接到场闸"的反向半格：那等于替一条没发生过的事要求出值，判据不响就没人拦',
    ...mute(/^[ \t]*fail\(problems, 'PRESENT_CELL_NOT_REQUIRED',/m, 'PRESENT_CELL_NOT_REQUIRED 的 fail 行'),
    expectSamples: ['S87-h-present-not-required-bites'],
  },
  {
    id: 'M78-helper-scan-empty-gone',
    why: '摘掉"按声明体认可空这枚量具瞎了"的肯定性断言：量具坏掉时，"判不了"的面会悄悄长成"看起来没问题"',
    ...mute(/^[ \t]*fail\(problems, 'PRESENT_HELPER_SCAN_EMPTY',/m, 'PRESENT_HELPER_SCAN_EMPTY 的 fail 行'),
    expectSamples: ['S88-h-helper-scan-empty-bites'],
  },
  {
    id: 'M79-present-site-nullable-gone',
    why: '摘掉"必发格的槽位写着自承可空"：值没到场时 non_null 省掉整键、响应体自己违约（§75 那一形）',
    ...mute(/^[ \t]*fail\(problems, 'PRESENT_SITE_NULLABLE',/m, 'PRESENT_SITE_NULLABLE 的 fail 行'),
    expectSamples: ['S89-h-present-site-nullable-bites'],
  },
  {
    id: 'M80-wire-file-missing-gone',
    why: '摘掉"折算的单一出处读不到"：整个第三向没了却被读成"没有折算要判"',
    ...mute(/^[ \t]*fail\(problems, 'SCALE_WIRE_FILE_MISSING',/m, 'SCALE_WIRE_FILE_MISSING 的 fail 行'),
    expectSamples: ['S90-h-wire-file-missing-bites'],
  },
  {
    id: 'M81-wire-method-unreadable-gone',
    why: '摘掉"V2Wire 里读不出那一枚方法的体"：代码编得过而量具读不动，正是量具坏了。S90 那份夹具也会响这一条 ⇒ 两条样本一起塌',
    ...mute(/^[ \t]*fail\(problems, 'SCALE_WIRE_METHOD_UNREADABLE',/m, 'SCALE_WIRE_METHOD_UNREADABLE 的 fail 行'),
    expectSamples: ['S91-h-wire-method-unreadable-bites', 'S90-h-wire-file-missing-bites'],
  },
  {
    id: 'M82-multiplier-mismatch-gone',
    why: '摘掉"契约 ×N 与实际 movePointRight 不符"：§76 那枚 4.5 星发成 45000 的形状就此隐身',
    ...mute(/^[ \t]*fail\(problems, 'SCALE_MULTIPLIER_MISMATCH',/m, 'SCALE_MULTIPLIER_MISMATCH 的 fail 行'),
    expectSamples: ['S92-h-multiplier-mismatch-bites'],
  },
  {
    id: 'M83-inline-conversion-gone',
    why: '摘掉"视图里自己写折算算术"：两条路各乘一次时，值域闸看得见越界、看不见两处同不同',
    ...mute(/^[ \t]*fail\(problems, 'SCALE_INLINE_CONVERSION',/m, 'SCALE_INLINE_CONVERSION 的 fail 行'),
    expectSamples: ['S93-h-inline-conversion-bites'],
  },
  {
    id: 'M84-page-divisor-mismatch-gone',
    why: '摘掉"页面除数与契约不符"：后端全对而页面上那个数就是错的，这一格只有这条判据看得见',
    ...mute(/^[ \t]*fail\(problems, 'SCALE_PAGE_MISMATCH',/m, 'SCALE_PAGE_MISMATCH 的 fail 行'),
    expectSamples: ['S94-h-page-divisor-mismatch-bites'],
  },
  {
    id: 'M85-page-scan-empty-gone',
    why: '摘掉"一枚 formatBps 都没读到"：页面换了写法之后，"除数全部一致"这句就成了一条永真的空话',
    ...mute(/^[ \t]*fail\(problems, 'SCALE_PAGE_SCAN_EMPTY',/m, 'SCALE_PAGE_SCAN_EMPTY 的 fail 行'),
    expectSamples: ['S95-h-page-scan-empty-bites'],
  },
  {
    id: 'M86-scale-inert-server-gone',
    why: '摘掉"量具的量具"的服务端那一处：这一刀一枚都没比过时，"0 项红"与"扫描塌了"对外同形。S90 也会响这一条',
    ...mute(/^ {2}if \(scaleJudged === 0\) \{\r?\n {4}fail\(problems, 'SCALE_CUT_INERT',/m,
      'SCALE_CUT_INERT 的服务端分支（守卫行 + fail 行）'),
    expectSamples: ['S96-h-scale-cut-inert-server-bites', 'S90-h-wire-file-missing-bites'],
  },
  {
    id: 'M87-scale-inert-page-gone',
    why: '摘掉同一枚判据的页面那一处（两次 fail 的第二处）：一刀只摘得掉一侧，另一侧照样响 ⇒ 各留一条样本',
    ...mute(/^ {2}if \(scalePageJudged === 0\) \{\r?\n {4}fail\(problems, 'SCALE_CUT_INERT',/m,
      'SCALE_CUT_INERT 的页面分支（守卫行 + fail 行）'),
    expectSamples: ['S95-h-page-scan-empty-bites'],
  },
]

const results = []
/**
 * 分批跑：`--only=M31,M32` 按 id 前缀挑着跑（一次全量 52 项 ≈ 30 分钟，超过单次命令的时限；
 * 后台跑又被外部在 10 分钟处掐掉 —— 实测两回，第二回连 `echo` 收尾都没执行到）。
 * `--only=C1` 是反向用法：只跑 CLI 别名判据那一项（它一次要跑三趟自证）。
 * 分批不许伪装成全量：跑了多少项、跳没跳 C1，都直接打在分母行里。
 */
const ONLY = (process.argv.slice(2).find((a) => a.startsWith('--only=')) ?? '').slice(7)
const wanted = ONLY ? ONLY.split(',').map((s) => s.trim().toLowerCase()).filter(Boolean) : []
const RUN_C1 = wanted.length === 0 || wanted.includes('c1')
const wantedMutants = wanted.filter((w) => w !== 'c1').map((w) => w.replace(/-$/, ''))
const RUN = wantedMutants.length > 0
  ? MUTANTS.filter((m) => wantedMutants.some((w) => m.id.toLowerCase().startsWith(`${w}-`) || m.id.toLowerCase() === w))
  : (wanted.length > 0 ? [] : MUTANTS)
if (wantedMutants.length > 0 && RUN.length !== wantedMutants.length) {
  console.error(`[mutate] --only=${ONLY} 只匹配到 ${RUN.length} 项（要求 ${wantedMutants.length} 项）⇒ 有 id 拼错，拒跑（少跑一项的分母不是分母）`)
  process.exit(1)
}

// 锚点体检：先把"磁盘上已经找不到、或命中多处"的锚点一次性列全。
// 为什么要有这一段：并树之后锚点会挪位，而"跑到某一项才撞死"等于每修一处就要重跑一趟全量（20 分钟起）。
// 更硬的理由是判据本身：一枚对不上行的锚点是空变异，那一项从此报"判据有效"而什么都没量——
// 这正是本卡要杀的形状，探针自己也一样会烂。
// 体检一律按**全量**做（不按 RUN）：分批跑的时候，没跑到的那些项的锚点同样要当场确认还对得上行。
{
  const src = ORIGINAL.toString('utf8')
  const stale = MUTANTS.filter((mutant) => src.split(mutant.from).length - 1 !== 1)
    .map((mutant) => `${mutant.id}：锚点命中 ${src.split(mutant.from).length - 1} 处（要求恰好 1）—— ${JSON.stringify(String(mutant.from).slice(0, 78))}`)
  if (stale.length > 0) {
    console.error('[mutate] 锚点体检失败 ⇒ 先修锚点再跑（上面这些项现在是在原地空转）：')
    for (const line of stale) console.error(`  ✘ ${line}`)
    process.exit(1)
  }
  console.log(`[mutate] 锚点体检：${MUTANTS.length} 枚变异锚点在磁盘上各命中 1 处 ✔${RUN.length === MUTANTS.length ? '' : `｜本轮按 --only=${ONLY} 只跑 ${RUN.length} 项`}`)
}
try {
  {
    const mutated = mutate(ORIGINAL.toString('utf8'), LOAD_PROOF.from, LOAD_PROOF.to)
    writeWithRetry(TARGET, Buffer.from(mutated))
    const gate = spawnSync(process.execPath, [TARGET], { cwd: REPO, encoding: 'utf8' })
    const out = `${gate.stdout ?? ''}${gate.stderr ?? ''}`
    const misses = LOAD_PROOF.assert(out)
    results.push({
      id: LOAD_PROOF.id,
      ok: misses.length === 0 && gate.status === 1,
      detail: misses.join('；') || `exit=${gate.status}，输出按新值 ${LOAD_PROOF.to} 变化`,
    })
    console.log(`${results.at(-1).ok ? '✔' : '✘'} ${LOAD_PROOF.id}｜${results.at(-1).detail}`)
    restore()
  }
  if (RUN_C1) {
    // CLI 别名判据（C1）：`--self-test` 必须等价触发；拼错的 flag 必须**不**触发；
    // 而且这个等价要能失败 —— 把别名从表里摘掉 ⇒ `--self-test` 立刻不触发。
    // 为什么要这一条：门禁自证接进 CI 的那一行不归我写（`.github/**` 是 L1 写域），
    // 我能负责的只有"两种拼法都能用"这件事本身成立，且它成立的原因是那行代码在。
    // 分批跑（--only）时不重跑它：这一项自己就要跑三趟自证（≈2 分钟），且与"哪几条变异"无关。
    const triggerLine = '[selftest] 分母：'
    const aliasOn = gate(['--self-test'])
    const typo = gate(['--selftest-typo'])
    writeWithRetry(TARGET, Buffer.from(mutate(ORIGINAL.toString('utf8'),
      "const SELFTEST_FLAGS = ['--selftest', '--self-test']",
      "const SELFTEST_FLAGS = ['--selftest']")))
    const aliasOff = gate(['--self-test'])
    restore()
    const misses = []
    if (!aliasOn.out.includes(triggerLine)) misses.push(`变异前：--self-test 没触发自证（别名代码不在或坏了）`)
    if (!aliasOn.out.includes('由 --self-test 触发')) misses.push('变异前：没打印"由哪个 flag 触发" ⇒ CI 日志读不出接线是否生效')
    if (typo.out.includes(triggerLine)) misses.push('拼错的 --selftest-typo 也触发了自证 ⇒ 匹配面太松（子串匹配的典型腐坏）')
    if (aliasOff.out.includes(triggerLine)) misses.push('变异后（摘掉别名）：--self-test 仍触发自证 ⇒ C1 这条判据是装饰')
    results.push({ id: 'C1-cli-alias', ok: misses.length === 0 && aliasOn.exit === 0 && typo.exit === 0, detail: misses.join('；') || `别名触发 exit=${aliasOn.exit}／拼错不触发 exit=${typo.exit}／摘掉别名后不触发（三条都成立）` })
    console.log(`${results.at(-1).ok ? '✔' : '✘'} C1-cli-alias｜${results.at(-1).detail}`)
  }
  for (const mutant of RUN) {
    writeWithRetry(TARGET, Buffer.from(mutate(ORIGINAL.toString('utf8'), mutant.from, mutant.to)))
    const run = runSelftest()
    const expectSkipped = mutant.expectSkipped ?? []
    const collateral = mutant.collateral ?? []
    const expectedHit = mutant.expectSamples.filter((s) => run.failedSamples.includes(s))
    const skippedHit = expectSkipped.filter((s) => run.skippedSamples.includes(s))
    // 意外退出分母的样本也要算问题：一条样本"悄悄不适用"和"悄悄通过"是同一种腐坏。
    const unexpectedSkip = run.skippedSamples.filter((s) => !expectSkipped.includes(s) && s !== 'S8-response-ratchet-bites')
    // "实报比预期多"同样是问题：一条变异打到了没打算打的地方，说明它不是一枚单点反向对照，
    // 而"它让某些样本失效"这个事实也就无法用来证明**那一条判据**承重。顺带塌掉的样本要显式登记成 collateral。
    const unexpectedFail = run.failedSamples.filter((s) => !mutant.expectSamples.includes(s) && !collateral.includes(s))
    const ok = run.exit !== 0 && expectedHit.length === mutant.expectSamples.length
      && skippedHit.length === expectSkipped.length && unexpectedSkip.length === 0 && unexpectedFail.length === 0
    const collateralHit = collateral.filter((s) => run.failedSamples.includes(s))
    results.push({
      id: mutant.id,
      ok,
      selftestExit: run.exit,
      detected: run.failedSamples,
      expected: mutant.expectSamples,
      skipped: run.skippedSamples,
      unexpectedFail,
      unexpectedSkip,
    })
    console.log(
      `${ok ? '✔' : '✘'} ${mutant.id}｜selftest exit=${run.exit}｜预期失效样本 ${mutant.expectSamples.join(',') || '（无）'}`
      + `${expectSkipped.length ? `｜预期退出分母 ${expectSkipped.join(',')}` : ''}｜实报 ${run.failedSamples.join(',') || '（无）'}`
      + `${run.skippedSamples.length ? `／跳过 ${run.skippedSamples.join(',')}` : ''}`
      + `${collateralHit.length ? `｜顺带塌掉（已登记 collateral）${collateralHit.join(',')}` : ''}`
      + `${unexpectedFail.length ? `｜⚠ 未登记的失效样本 ${unexpectedFail.join(',')}` : ''}`
      + `${unexpectedSkip.length ? `｜⚠ 未登记的退出分母 ${unexpectedSkip.join(',')}` : ''}`
    )
    for (const line of run.out.split('\n').filter((l) => l.startsWith('✘'))) console.log(`      ${line}`)
    restore()
  }
} finally {
  restore()
  const after = createHash('sha256').update(readFileSync(TARGET)).digest('hex')
  console.log(`\n[mutate] 还原校验：sha256 ${after === ORIGINAL_SHA ? '一致' : '不一致（危险，手工核对）'} ${after}`)
  const clean = spawnSync(process.execPath, [TARGET, '--selftest'], { cwd: REPO, encoding: 'utf8' })
  console.log(`[mutate] 还原后 selftest exit=${clean.status}`)
}

const bad = results.filter((r) => !r.ok)
// 分母行自己也要对得上账：少跑一项（某段被中途 return/抛掉）不能悄悄报"全部达标"。
const extras = RUN_C1 ? 2 : 1
const shape = results.length === extras + RUN.length ? '' : `｜⚠ 项数与预期不符（应为 ${extras} 项固定 + ${RUN.length} 条变异）`
console.log(`\n[mutate] 分母：${results.length} 项（1 加载证明`
  + `${extras === 2 ? ' + 1 CLI 别名判据' : '，分批跑：本轮不含 CLI 别名判据'}`
  + ` + ${RUN.length} 条变异｜全量 ${MUTANTS.length} 条）${shape}｜未达期望 ${bad.length} 项`)
process.exit(bad.length === 0 && shape === '' ? 0 : 1)
