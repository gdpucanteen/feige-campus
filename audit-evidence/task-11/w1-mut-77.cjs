/**
 * §77 那枚"必发格到场"真库 IT 的负控自证：每条变异只改一个真形状，跑 IT，看它是否**恰好**报出该报的那一格。
 *
 * <p>为什么这一轮值得为一条 IT 跑变异（而不是只跑门禁的变异）：这条 IT 的**全部价值**在于
 * "0 行不算判过、分母塌了不算判过、投影漏列要红"。这三条都是**否定性**判据，而否定性判据最容易
 * 长得像干净——按本仓的规矩，每条否定性结论都要配一条能把它跑红的肯定性证据。
 *
 * <p>P5 是本轮实测撞出来的那一格：IT 自己读契约 YAML 时按 "\n" 切行，在 CRLF 检出的树上
 * 一条 required 都读不到（主树 LF ⇒ 全绿；隔离树 CRLF ⇒ 整条判据塌）。修法之后必须有变异
 * 能把它跑红，否则"换行符已经处理了"只是我的一句话。
 *
 * 只在隔离树里跑（argv[2]），逐文件按 sha1 校验还原。maven 很慢：每条一次真库容器（≈60s）。
 *
 * <p>两处防自欺：① 开跑前先数一遍每条锚点在<b>当前树</b>里的真实次数，不为 1 就直接退出（否则六条
 * "锚点不成立"要跑完九分钟才看得见）；② P0 那份绿树输出当背景，期望点名若在绿树里就已出现，判它是
 * 拿着常驻串（surefire XML 连测试方法名都自带）冒充证据，不算抓到。
 *
 * 用法：node w1-mut-77.cjs C:/path/to/worktree [只跑某几条的编号，逗号分隔]
 */
const { execFileSync } = require('node:child_process');
const { createHash } = require('node:crypto');
const { existsSync, readFileSync, writeFileSync } = require('node:fs');
const { join } = require('node:path');

const TREE = process.argv[2];
const ONLY = (process.argv[3] ?? '').split(',').filter(Boolean);
if (!TREE) throw new Error('缺少隔离树路径（argv[2]）');

const IT = 'server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/V2AdminRequiredCellPresenceE2EIT.java';
const GATEWAY = 'server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java';
const CONTRACT = 'packages/api-contract/openapi.yaml';
const REPORT = 'server-v2/feige-bootstrap/target/surefire-reports/'
  + 'TEST-com.feige.v2.bootstrap.e2e.V2AdminRequiredCellPresenceE2EIT.xml';

const MUTANTS = [
  {
    id: 'P0',
    desc: '（对照）未变异：隔离树本身三例全绿，否则后面每条"抓到了"都不作数',
    edits: [],
    baseline: true,
    expect: ['Tests run: 3, Failures: 0, Errors: 0'],
  },
  {
    // 静态面看不见的那一类：投影改了别名，读模型交不出这一列，requirePresent 当场 500。
    // 点名是实测来的：500 的响应体里确实带着 "Board.sortIndex"（第二跑实测），所以这一条既钉住
    // "boards 这一页非 200"，也钉住"到场闸把格名与行号说了出来"——后者正是 §76 声称的可诊断性。
    id: 'P1',
    desc: '读模型把 sortIndex 这一列的别名改错（投影漏列 ⇒ 真链上取不回值）',
    edits: [{
      file: GATEWAY,
      anchor: 'new FieldProjection(F_SORT_ORDER, "sortIndex", false)',
      replacement: 'new FieldProjection(F_SORT_ORDER, "sortIndexRenamed", false)',
    }],
    expect: ['/api/v2/admin/boards', 'sortIndex'],
  },
  {
    // 空列表会让逐格断言全部空转：这一条证明"0 行不算判过"真的会红。
    // 第一张空页是 /orders（/users 与 /contents 由真实流程种出）——消息形状由实测取，不靠推断。
    id: 'P2',
    desc: '不种行级事实（列表页返回 0 行 ⇒ 判据必须拒绝，而不是"没东西可判"当通过）',
    edits: [{ file: IT, anchor: '        seedRowFacts();', replacement: '        // P2 负控：故意不种行级事实' }],
    expect: ['/orders 返回 0 行'],
  },
  {
    id: 'P3',
    desc: '契约里把 Board 的 required 那一行改名（分母塌了必须红，不许当成"这一行没有必发格"）',
    edits: [{
      file: CONTRACT,
      anchor: '      required: [id, name, state, sortIndex]',
      replacement: '      requiredRenamed: [id, name, state, sortIndex]',
    }],
    expect: ['契约里没有 Board 的 required 清单'],
  },
  {
    // 到场判据只看键在不在，看不见值：UNION 的另一支没种货时，键照样齐。
    id: 'P4',
    desc: '跑腿那一支种到隔壁学校（订单列表少一个来源 ⇒ 值层面的肯定性断言必须红）',
    edits: [{
      file: IT,
      anchor: 'bytes(errandId), SCHOOL_PRESENCE, "ER-"',
      replacement: 'bytes(errandId), SCHOOL_PRESENCE + 1, "ER-"',
    }],
    expect: ['ERRAND', '同时读得出两个来源'],
  },
  {
    id: 'P5',
    desc: '把契约读取器换回按 "\\n" 切行（CRLF 检出的树上分母会整体塌掉）',
    edits: [{ file: IT, anchor: 'yaml.split("\\r?\\n")', replacement: 'yaml.split("\\n")' }],
    expect: ['契约里没有 AdminUserRecord 的 required 清单', '读法被换行符'],
  },
];

const hash = (text) => createHash('sha1').update(Buffer.from(text)).digest('hex');

const count = (text, anchor) => text.split(anchor).length - 1;

// 开跑前先做一次锚点体检：maven 每条≈90s，锚点若早已不成立，宁可立刻退出也不要跑出 6 条"锚点不成立"。
// 这一跑同时是**肯定性**断言——它打印每条锚点的真实次数，读到 1 才说明锚点与树里的形状对得上。
const seen = new Map();
for (const mutant of MUTANTS) {
  for (const edit of mutant.edits) {
    const path = join(TREE, edit.file);
    const text = existsSync(path) ? readFileSync(path, 'utf8') : null;
    seen.set(edit.file, text);
    if (text === null) console.error(`× ${edit.file} 在 ${TREE} 里不存在`);
    else console.error(`锚点 ${count(text, edit.anchor)} 次 · ${mutant.id} · ${edit.file.split('/').pop()}`);
  }
}
{
  const missing = [...seen.entries()].filter(([, text]) => text === null);
  const drifted = MUTANTS.filter((m) => m.edits.some((e) => count(seen.get(e.file) ?? '', e.anchor) !== 1));
  if (missing.length || drifted.length) {
    console.error(`!! 开跑前锚点即不成立（缺文件 ${missing.length}、锚点漂移 ${drifted.map((m) => m.id).join(',') || 0}）——`
      + '隔离树没同步或被上一轮留脏，先修树再跑');
    process.exit(2);
  }
}

const run = () => {
  let stdout = ''
  try {
    stdout = execFileSync('mvn', ['-o', 'test', '-Pintegration', '-pl', 'feige-bootstrap', '-am',
      '-Dtest=V2AdminRequiredCellPresenceE2EIT', '-Dsurefire.failIfNoSpecifiedTests=false'], {
      encoding: 'utf8', cwd: join(TREE, 'server-v2'), maxBuffer: 1 << 27, stdio: ['ignore', 'pipe', 'pipe'],
      shell: process.platform === 'win32',
    })
    return { code: 0, text: stdout }
  } catch (error) {
    return { code: error.status ?? 1, text: `${stdout}${error.stdout ?? ''}${error.stderr ?? ''}` }
  }
}

let caught = 0
let anchorMisses = 0
let crashed = 0
let nonDiscriminating = 0
// P0 的输出留着当"干净树上的背景噪声"：期望点名若在这份文本里就已出现，它就分辨不了红与绿，
// 拿着这种 token 判"抓到"等于没判（本轮实测：surefire XML 里连测试方法名都自带）。
let baselineText = ''
const rows = []
for (const mutant of MUTANTS) {
  if (ONLY.length && !ONLY.includes(mutant.id)) continue
  const originals = new Map()
  const mutated = new Map()
  let anchorError = ''
  for (const edit of mutant.edits) {
    const path = join(TREE, edit.file)
    if (!originals.has(edit.file)) {
      originals.set(edit.file, readFileSync(path, 'utf8'))
      mutated.set(edit.file, originals.get(edit.file))
    }
    const hits = mutated.get(edit.file).split(edit.anchor).length - 1
    if (hits !== 1) anchorError = `${edit.file.split('/').pop()} 的锚点出现 ${hits} 次（要求恰好 1 次）`
    else mutated.set(edit.file, mutated.get(edit.file).replace(edit.anchor, edit.replacement))
  }
  if (anchorError) {
    rows.push([mutant.id, mutant.desc, mutant.expect.join(' + '), '锚点不成立', anchorError])
    anchorMisses += 1
    continue
  }
  for (const [file, text] of mutated) writeFileSync(join(TREE, file), text)
  let outcome
  let detail
  try {
    const result = run()
    // 控制台可能被 GBK 吃掉中文，报告 XML 是 UTF-8：两个面一起读，判据不依赖终端编码
    const xml = existsSync(join(TREE, REPORT)) ? readFileSync(join(TREE, REPORT), 'utf8') : ''
    const haystack = `${result.text}\n${xml}`
    if (mutant.baseline) baselineText = haystack
    const missing = mutant.expect.filter((token) => !haystack.includes(token))
    // 只有"背景里没有、变异后才有"的点名才算证据；其余是方法名之类的常驻串，去掉不计入通过
    const blind = mutant.baseline ? []
      : mutant.expect.filter((token) => baselineText && baselineText.includes(token))
    const discriminating = mutant.expect.filter((token) => !blind.includes(token))
    const leaked = (mutant.forbid ?? []).filter((token) => haystack.includes(token))
    const exitOk = mutant.baseline ? result.code === 0 : result.code !== 0
    const satisfied = discriminating.length > 0 && discriminating.every((token) => haystack.includes(token))
    outcome = missing.length === 0 && leaked.length === 0 && exitOk && satisfied ? '抓到'
      : !exitOk ? `未抓到（退出码 ${result.code}）`
        : leaked.length ? '判错形状' : '点名无效（期望的串在绿树上就有）'
    if (blind.length) nonDiscriminating += 1
    detail = missing.length ? `缺：${missing.join(' / ')}`
      : leaked.length ? `不该出现的也出现了：${leaked.join(' / ')}`
        : !satisfied ? `常驻串：${blind.join(' / ')}（P0 ${baselineText ? '已采' : '未跑，判据未校准'}）`
          : `退出码 ${result.code}`
    if (outcome === '抓到') caught += 1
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
    // 绿树不绿，后面每条"抓到"都可能只是同一条红因在顶包（本轮实测：P0 因为自证用例造出 \r\r\n 而红，
    // 于是 P1/P4 的点名全部来自同一条失败信息）。基线不成立就没有必要再烧五轮 maven。
    console.error('!! P0 基线不成立 ⇒ 后续变异全部停跑：先修基线，否则"抓到"是同一根红因的替身')
    break
  }
}

const width = [4, 56, 46, 12, 40]
const line = (cells) => cells.map((cell, i) => String(cell).padEnd(width[i])).join(' | ')
console.log(line(['编号', '变异', '期望点名（✕=不许出现）', '结果', '备注']))
for (const row of rows) console.log(line(row))
const ran = rows.length
const baselineRan = rows.some((row) => row[0] === 'P0')
console.log(`\n抓到 ${caught}/${ran}（本轮跑了 ${ran} 条，清单共 ${MUTANTS.length} 条）；锚点不成立 ${anchorMisses}；探针异常 ${crashed}；含常驻点名的 ${nonDiscriminating} 条`)
console.log(`[对照] P0 ${baselineRan ? '已跑，期望点名按"绿树里没有、变异后才有"校准' : '未跑（ONLY 跳过）——本轮点名未经背景校准'}`)
if (!baselineRan && ONLY.length === 0) {
  console.error('!! 清单里没有 P0：这一轮没有任何一条"绿树基线"，后面所有"抓到"都不作数')
  process.exit(1)
}
process.exit(caught === ran && anchorMisses === 0 && crashed === 0 && (ONLY.length > 0 || baselineRan) ? 0 : 1)
