/**
 * H 段第二刀（逐发射点覆盖）的变异自证：每条变异只改一个真形状，跑门禁，看它是否**恰好**报出该报的那一枚码。
 *
 * 与 §74 那批（J 系列）的分工：J 系列钉"这一格有没有人判"，K 系列钉"每一处发它的地方都判了吗"。
 * K1/K2 因此带 forbid：同一枚变异在第一刀下必须**依然是绿的**，否则第二刀就没有存在的理由，
 * 而"我以为新判据抓到了"其实是旧判据顺手抓的——那种自证证明不了新的东西。
 *
 * 只在隔离树里跑（argv[2]），跑完逐文件按 sha1 校验还原。
 * 用法：node w1-mut-75.cjs C:/path/to/worktree
 */
const { execFileSync } = require('node:child_process');
const { createHash } = require('node:crypto');
const { readFileSync, writeFileSync } = require('node:fs');
const { join } = require('node:path');

const TREE = process.argv[2];
if (!TREE) throw new Error('缺少隔离树路径（argv[2]）');

const ADMIN = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin';
const READ = `${ADMIN}/V2AdminReadController.java`;
const MOD = `${ADMIN}/V2AdminModerationController.java`;
const VOCAB = `${ADMIN}/AdminStateVocabulary.java`;
const GATE = 'scripts/v2/check-contract-sync.mjs';

const SCOPE_GATE_CALL = 'AdminStateVocabulary.requireEmitted("AdminStatsOverview.scope", "CURRENT_TENANT"),';
const NESTED_TENANT_STAT = 'List.of(new TenantStat(V2Wire.tenant(actor.tenantId()), null, totals)), false);';

const MUTANTS = [
  {
    id: 'K0',
    desc: '（对照）未变异：隔离树本身必须全绿，否则后面每条"抓到了"都不作数',
    edits: [],
    baseline: true,
    expect: ['裸发 0 项'],
  },
  {
    // §74.7 登记的那一格：同一枚格在两处发射里只接一处。
    // 第一刀读的是"这一格有没有调用点"——另一处还在，所以它必须**看不见**。
    id: 'K1',
    desc: '两处 ActionReceipt 构造里摘掉一处闸（内容审核那处的 state 裸发）',
    edits: [{
      file: MOD,
      anchor: 'AdminStateVocabulary.requireEmitted("AdminActionReceipt.state", "APPLIED", result.contentId()),',
      replacement: '"APPLIED",',
    }],
    // 分母 3 = ActionReceipt@Moderation 的两处 + ActionReceipt@Order 的一处（同一枚格、三个发射点）
    expect: ['EMIT_SITE_NO_GATE', 'AdminActionReceipt.state', '1/3'],
    forbid: ['EMIT_CELL_NO_CALLSITE'],
  },
  {
    // 同一枚格、跨文件的两处形状（AnnouncementView 在两个控制器里各一份）。
    id: 'K2',
    desc: '跨文件的第二处发射摘闸（读侧公告列表的 state 裸发）',
    edits: [{
      file: READ,
      anchor: 'AdminStateVocabulary.requireEmitted("Announcement.state", row.state(), row.recordId()),',
      replacement: 'row.state(),',
    }],
    expect: ['EMIT_SITE_NO_GATE', 'Announcement.state', 'V2AdminReadController.java#AnnouncementView'],
    forbid: ['EMIT_CELL_NO_CALLSITE'],
  },
  {
    // 行内一层 $ref 进分母的证据：删掉登记 ⇒ 必须像任何一枚普通格一样红。
    id: 'K3',
    desc: '删掉 AuthorSnapshotPublic.verification 的登记（证明嵌套那一格真在分母里）',
    edits: [{
      file: VOCAB,
      anchor: '            Map.entry("AuthorSnapshotPublic.verification", VERIFICATION),\n',
      replacement: '',
    }],
    expect: ['EMIT_CELL_UNREGISTERED', 'AuthorSnapshotPublic.verification'],
  },
  {
    id: 'K4',
    desc: '作者快照退回裸 .name()（登记还在、闸空转）',
    edits: [{
      file: READ,
      anchor: 'AdminStateVocabulary.requireEmitted("AuthorSnapshotPublic.verification",\n'
        + '                                snapshot.verification().name(), authorId)))',
      replacement: 'snapshot.verification().name()))',
    }],
    expect: ['EMIT_CELL_NO_CALLSITE', 'AuthorSnapshotPublic.verification'],
  },
  {
    // 载体的定义是"分量集 ⊆ 行属性集"：改一个分量名就应当定位不到发射点，而不是悄悄不判。
    id: 'K5',
    desc: 'AdminContentView 的 kind 分量改名（该行再无载体形状）',
    edits: [{
      file: READ,
      anchor: 'public record AdminContentView(String contentId, String tenantId, String kind, String state,',
      replacement: 'public record AdminContentView(String contentId, String tenantId, String kindRaw, String state,',
    }],
    expect: ['EMIT_ROW_NO_SHAPE', 'AdminContentRecord'],
    forbid: ['EMIT_CELL_UNREGISTERED'],
  },
  {
    // 只按名字猜映射会在这里出错：一枚形状同时是两张行的载体 ⇒ 归属无解，必须红而不是挑一个。
    id: 'K6',
    desc: 'BoardView 收成 (id, state)（同一形状撞多张行）',
    edits: [{
      file: READ,
      anchor: 'public record BoardView(String id, String tenantId, String name, String state, Integer sortIndex) {',
      replacement: 'public record BoardView(String id, String state) {',
    }],
    expect: ['EMIT_SHAPE_AMBIGUOUS', 'BoardView'],
  },
  {
    // 嵌套构造表达式那半格：外层 span 天然含内层，不扣就是"内层替外层答了卷"。
    id: 'K7a',
    desc: '把 scope 的闸调用挪进内层 new TenantStat( 里（外层发射变裸发）',
    edits: [
      { file: READ, anchor: SCOPE_GATE_CALL + '\n                rangeDays, totals,', replacement: '"CURRENT_TENANT",\n                rangeDays, totals,' },
      { file: READ, anchor: NESTED_TENANT_STAT, replacement: NESTED_TENANT_STAT.replace('totals))', 'AdminStateVocabulary.requireEmitted("AdminStatsOverview.scope", "CURRENT_TENANT")))') },
    ],
    expect: ['EMIT_SITE_NO_GATE', 'AdminStatsOverview.scope'],
  },
  {
    // 与 K7a 成对：同一处挪动，但把"扣掉内层区间"那一行删掉 ⇒ 必须重新变全绿。
    // 这一条才是 K7a 的红因说明：红不是因为"值换了位置"，而是因为扣除这一刀在守。
    id: 'K7b',
    desc: '（合成）K7a + 让 span 扣除失效 ⇒ 假绿复现，证明扣除那一行是承重的',
    expectGreen: true,
    expect: ['假绿复现'],
    edits: [
      { file: READ, anchor: SCOPE_GATE_CALL + '\n                rangeDays, totals,', replacement: '"CURRENT_TENANT",\n                rangeDays, totals,' },
      { file: READ, anchor: NESTED_TENANT_STAT, replacement: NESTED_TENANT_STAT.replace('totals))', 'AdminStateVocabulary.requireEmitted("AdminStatsOverview.scope", "CURRENT_TENANT")))') },
      { file: GATE, anchor: '        if (nested.some((other) => at >= other.open && at < other.close)) continue\n', replacement: '' },
    ],
  },
  {
    id: 'K8',
    desc: 'CourseView 的 record 头缺一个右括号（形状读不出来 ⇒ 判红而不是跳过）',
    edits: [{
      file: READ,
      anchor: 'public record CourseView(String id, String tenantId, String code, String name, Integer creditBps) {',
      replacement: 'public record CourseView(String id, String tenantId, String code, String name, Integer creditBps {',
    }],
    expect: ['EMIT_SHAPE_UNPARSEABLE'],
  },
  {
    // 文本级变异（改完不编译）：要证的只是"载体形状零构造点"这一支可达且点名，不是修一个真实缺陷。
    id: 'K9',
    desc: '（合成·不编译）只改 record 声明名而调用点留旧名 ⇒ 载体形状零构造',
    edits: [{
      file: READ,
      anchor: 'public record PageTemplateView(String id, String tenantId, String key, String name, Integer version,',
      replacement: 'public record PageTemplateViewV2(String id, String tenantId, String key, String name, Integer version,',
    }],
    expect: ['EMIT_GATE_NOT_ON_SHAPE', 'PageTemplate.state'],
  },
];

const hash = (text) => createHash('sha1').update(Buffer.from(text)).digest('hex');
const run = () => {
  try {
    const out = execFileSync(process.execPath, [join(TREE, GATE), '--require-backend'], {
      encoding: 'utf8', cwd: TREE, maxBuffer: 1 << 26, stdio: ['ignore', 'pipe', 'pipe'],
    });
    return { code: 0, text: out };
  } catch (error) {
    return { code: error.status ?? 1, text: `${error.stdout ?? ''}${error.stderr ?? ''}` };
  }
};

let caught = 0;
let anchorMisses = 0;
let crashed = 0;
const rows = [];
for (const mutant of MUTANTS) {
  // 先验锚点：全部命中唯一才动手，否则一条改坏就整轮不作数（也绝不留下半改的树）
  const originals = new Map();
  const mutated = new Map();
  let anchorError = '';
  for (const edit of mutant.edits) {
    const path = join(TREE, edit.file);
    if (!originals.has(edit.file)) {
      originals.set(edit.file, readFileSync(path, 'utf8'));
      mutated.set(edit.file, originals.get(edit.file));
    }
    // 逐条**累计**改：早先那一版每写一次都从原文重起，同一文件上的第二条变异会把第一条盖掉
    // （K7a/K7b 因此各得过一次假读数——挪进内层那一步实际没生效，红/绿都不是要测的形状）
    const hits = mutated.get(edit.file).split(edit.anchor).length - 1;
    if (hits !== 1) anchorError = `${edit.file.split('/').pop()} 的锚点出现 ${hits} 次（要求恰好 1 次）`;
    else mutated.set(edit.file, mutated.get(edit.file).replace(edit.anchor, edit.replacement));
  }
  if (anchorError) {
    rows.push([mutant.id, mutant.desc, mutant.expect.join(' + '), '锚点不成立', anchorError]);
    anchorMisses += 1;
    continue;
  }
  for (const [file, text] of mutated) writeFileSync(join(TREE, file), text);
  let outcome;
  let detail;
  try {
    const result = run();
    if (mutant.expectGreen) {
      const stillRed = result.text.includes('EMIT_SITE_NO_GATE') || result.code !== 0;
      outcome = stillRed ? '未复现假绿' : '抓到';
      detail = stillRed ? `退出码 ${result.code}` : '扣除失效后同一变异不再红（⇒ K7a 的红因就是扣除这一行）';
      if (!stillRed) caught += 1;
    } else {
      const missing = mutant.expect.filter((token) => !result.text.includes(token));
      const leaked = (mutant.forbid ?? []).filter((token) => result.text.includes(token));
      const exitOk = mutant.baseline ? result.code === 0 : result.code !== 0;
      outcome = missing.length === 0 && leaked.length === 0 && exitOk ? '抓到'
        : !exitOk ? `未抓到（退出码 ${result.code}）` : '判错形状';
      detail = missing.length ? `缺：${missing.join(' / ')}`
        : leaked.length ? `旧判据顺手抓的（不该出现 ${leaked.join(' / ')}）` : `退出码 ${result.code}`;
      if (outcome === '抓到') caught += 1;
    }
  } catch (error) {
    outcome = '探针异常';
    detail = String(error).slice(0, 160);
    crashed += 1;
  }
  for (const [file, text] of originals) writeFileSync(join(TREE, file), text);
  const unrestored = [...originals.entries()]
    .filter(([file, text]) => hash(readFileSync(join(TREE, file), 'utf8')) !== hash(text))
    .map(([file]) => file.split('/').pop());
  rows.push([mutant.id, mutant.desc, mutant.expect.join(' + ')
    + (mutant.forbid ? ` ✕${mutant.forbid.join(',')}` : ''), outcome, `${detail}${unrestored.length ? ` 【未还原：${unrestored.join(',')}】` : ''}`])
  if (unrestored.length) console.error(`!! ${mutant.id} 未还原：${unrestored.join(', ')}`);
}

const width = [4, 52, 46, 14, 40];
const line = (cells) => cells.map((cell, i) => String(cell).padEnd(width[i])).join(' | ');
console.log(line(['编号', '变异', '期望点名（✕=不许出现）', '结果', '备注']));
for (const row of rows) console.log(line(row));
console.log(`\n抓到 ${caught}/${MUTANTS.length}；锚点不成立 ${anchorMisses}；探针异常 ${crashed}`);
process.exit(caught === MUTANTS.length && anchorMisses === 0 && crashed === 0 ? 0 : 1);
