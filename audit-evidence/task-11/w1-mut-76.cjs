/**
 * H 段第三刀（必发格的"值到场"）的变异自证：每条变异只改一个真形状，跑门禁，看它是否**恰好**报出该报的那一枚码。
 *
 * 与 K 系列（§75，第二刀）的分工：第二刀问"每一处发枚举行的地方都过值域闸了吗"，
 * 第三刀问"契约说必发的那一格，值到底到没到场"。所以 L 系列的承重面全在**非枚举格**上——
 * 把枚举格摘闸（K1/K2 那种）在这里没有新信息。
 *
 * 三条认"自承可空"的支撑各配一条独立变异，免得一条变异同时证明三件事：
 *   L1 支①（按形状认：field/instant/? null :）
 *   L2 支②（按声明体认：改了名的可空 helper，支①名单里没有它）
 *   L3 支③→支②（提成一行的局部变量，且右侧又是那枚改了名的 helper——两跳都得走通才红）
 *   L4 支③→支①（局部变量右侧是原 helper：证明支③自己也在承重，不是支①的顺手）
 * L5/L6 是一对：给可选格接闸必须红、契约把可选格改回必发也必须红——§76 那两格从 required 里拿掉
 *      之后，这两条判据一起保证没人能朝任一方向把它悄悄改回去。
 * L7/L8 是量具的量具：摘掉"原生类型不可能发 null"的豁免 ⇒ 那两格必须红（证明豁免承重、
 *      而不是判据空转）；让按声明体认那一支一枚都不认 ⇒ 必须红在 PRESENT_HELPER_SCAN_EMPTY
 *      （证明"提示少了几条"这种退化有人看得见）。
 * L9/L10 管键与出口：拼错的键不得借"到场闸不进登记表"这一格躲过去；把可选格出口 emitOrOmit
 *      用在必发格上不得被第一刀的 EMIT_MODE_WRONG 顺手抓到（那一刀只看枚举格）。
 *
 * 只在隔离树里跑（argv[2]），跑完逐文件按 sha1 校验还原。
 * 用法：node w1-mut-76.cjs C:/path/to/worktree
 */
const { execFileSync } = require('node:child_process');
const { createHash } = require('node:crypto');
const { readFileSync, writeFileSync } = require('node:fs');
const { join } = require('node:path');

const TREE = process.argv[2];
if (!TREE) throw new Error('缺少隔离树路径（argv[2]）');

const ADMIN = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin';
const READ = `${ADMIN}/V2AdminReadController.java`;
const GATE = 'scripts/v2/check-contract-sync.mjs';
const CONTRACT = 'packages/api-contract/openapi.yaml';

const BOARD_SLOT = 'AdminStateVocabulary.requirePresent("Board.name", field(row, "name"), row.recordId()),'
const INTEGER_HELPER = '    private static Integer integer(AdminRow row, String name) {'
const BOARD_VIEW_HEAD = '    private BoardView boardView(AdminRow row) {\n        return new BoardView('
const PUBLISHED_SLOT = 'instant(row, "publishedAt"), instant(row, "offlineAt"));'
const ANNOUNCEMENT_REQUIRED = '      required: [id, title, state]\n'
const PRIMITIVE_EXEMPT = '          if (primitive) { presentTyped += 1; continue } // 原生类型按定义不可能发 null'
const HELPER_SCAN_LINE = '    if (/\\breturn\\b[^;]*\\bnull\\b/.test(body) || /\\?\\s*null\\s*:/.test(body)) names.add(match[1])'

/** 一枚"改了名的可空读法"：形状上躲得过按名认的那一支，声明体躲不过。 */
const RENAMED_NULLABLE_HELPER = '    /** 变异用：改了名的可空读法，NULLABLE_READ 的名单里没有它。 */\n'
  + '    private static String pickName(AdminRow row) {\n'
  + '        String value = field(row, "name");\n'
  + '        return value == null ? null : value.trim();\n'
  + '    }\n\n'
  + INTEGER_HELPER

const MUTANTS = [
  {
    id: 'L0',
    desc: '（对照）未变异：隔离树本身必须全绿，否则后面每条"抓到了"都不作数',
    edits: [],
    baseline: true,
    expect: ['自承可空而必发 0 处', '按声明体认可空的 helper 16 枚'],
  },
  {
    id: 'L1',
    desc: '支①：摘掉 Board.name 的到场闸，槽位退回 field(row, "name")',
    edits: [{ file: READ, anchor: BOARD_SLOT, replacement: 'field(row, "name"),' }],
    expect: ['PRESENT_SITE_NULLABLE', 'Board.name'],
    forbid: ['EMIT_SITE_NO_GATE'],
  },
  {
    id: 'L2',
    desc: '支②：槽位换成改了名的可空 helper（pickName），按名那一支认不出',
    edits: [
      { file: READ, anchor: INTEGER_HELPER, replacement: RENAMED_NULLABLE_HELPER },
      { file: READ, anchor: BOARD_SLOT, replacement: 'pickName(row),' },
    ],
    expect: ['PRESENT_SITE_NULLABLE', 'Board.name', 'pickName 声明体自己写着可能返回 null'],
  },
  {
    id: 'L3',
    desc: '支③→支②两跳：可空读法先提成一行局部变量，右侧又是改了名的 helper',
    edits: [
      { file: READ, anchor: INTEGER_HELPER, replacement: RENAMED_NULLABLE_HELPER },
      {
        file: READ,
        anchor: BOARD_VIEW_HEAD,
        replacement: '    private BoardView boardView(AdminRow row) {\n'
          + '        String hoisted = pickName(row);\n        return new BoardView(',
      },
      { file: READ, anchor: BOARD_SLOT, replacement: 'hoisted,' },
    ],
    expect: ['PRESENT_SITE_NULLABLE', 'Board.name', '它的赋值右侧', 'pickName 声明体'],
  },
  {
    id: 'L4',
    desc: '支③→支①：局部变量右侧是原 helper（证明裸标识符回看不只是给改名那一支做嫁衣）',
    edits: [
      {
        file: READ,
        anchor: BOARD_VIEW_HEAD,
        replacement: '    private BoardView boardView(AdminRow row) {\n'
          + '        String hoisted = field(row, "name");\n        return new BoardView(',
      },
      { file: READ, anchor: BOARD_SLOT, replacement: 'hoisted,' },
    ],
    expect: ['PRESENT_SITE_NULLABLE', 'Board.name', '它的赋值右侧'],
  },
  {
    id: 'L5',
    desc: '给契约里可选的那格接到场闸（Announcement.publishedAt——§76 刚从 required 拿掉）',
    edits: [{
      file: READ,
      anchor: PUBLISHED_SLOT,
      replacement: 'AdminStateVocabulary.requirePresent("Announcement.publishedAt", instant(row, "publishedAt")),\n'
        + '                instant(row, "offlineAt"));',
    }],
    expect: ['PRESENT_CELL_NOT_REQUIRED', 'Announcement.publishedAt'],
    forbid: ['PRESENT_SITE_NULLABLE'],
  },
  {
    id: 'L6',
    desc: '反向：契约把 publishedAt 改回 required（发射点没动）⇒ 必须红在到场判据',
    edits: [{
      file: CONTRACT,
      anchor: ANNOUNCEMENT_REQUIRED,
      replacement: '      required: [id, title, state, publishedAt]\n',
    }],
    expect: ['PRESENT_SITE_NULLABLE', 'Announcement.publishedAt'],
    forbid: ['PRESENT_CELL_NOT_REQUIRED'],
  },
  {
    id: 'L7',
    desc: '摘掉"原生类型不可能发 null"的豁免（反证那 5 处判定就是它给的，不是判据空转）',
    edits: [{ file: GATE, anchor: PRIMITIVE_EXEMPT, replacement: '          // 变异：故意摘掉豁免' }],
    expect: ['PRESENT_SITE_NULLABLE', 'AdminContentRecord.pinned', 'AdminContentRecord.collapsed'],
  },
  {
    id: 'L8',
    desc: '让按声明体认可空那一支一枚都不认（量具断线必须红，不能退化成"少几条提示"）',
    edits: [{ file: GATE, anchor: HELPER_SCAN_LINE, replacement: '    // 变异：故意让它什么都不认' }],
    expect: ['PRESENT_HELPER_SCAN_EMPTY'],
  },
  {
    id: 'L9',
    desc: '到场闸的键拼错（Board.name → Board.nmae）：不得靠"这一类键不进登记表"躲过去',
    edits: [{ file: READ, anchor: BOARD_SLOT, replacement: BOARD_SLOT.replace('"Board.name"', '"Board.nmae"') }],
    expect: ['PRESENT_CELL_NOT_REQUIRED', 'Board.nmae', 'PRESENT_SITE_NULLABLE', 'Board.name'],
    forbid: ['EMIT_CALLSITE_UNREGISTERED'],
  },
  {
    id: 'L10',
    desc: '把可选格出口用在必发格上（Board.sortIndex 走 emitOrOmit）',
    edits: [{
      file: READ,
      anchor: 'AdminStateVocabulary.requirePresent("Board.sortIndex", integer(row, "sortIndex"), row.recordId())',
      replacement: 'AdminStateVocabulary.emitOrOmit("Board.sortIndex", integer(row, "sortIndex"), row.recordId())',
    }],
    expect: ['PRESENT_SITE_NULLABLE', 'Board.sortIndex'],
    forbid: ['EMIT_MODE_WRONG'],
  },
  {
    // 这一条不产红：它只证明"定位不到"那一格读数不是恒 0 的装饰。
    // 判据本身仍是提示而不是红（形状归属要靠猜就等于假绿），所以这里认的是**打印出来的枚数**。
    id: 'L11',
    desc: '让第三刀一枚载体形状都配不上（证明"定位不到构造点 N 枚"会随事实动，不是写死的 0）',
    edits: [{
      file: GATE,
      anchor: '      const carriers = faces.shapes.filter((shape) => [...shape.names].every((c) => row.props.has(c))\n'
        + '        && shape.names.has(prop))',
      replacement: '      const carriers = faces.shapes.filter((shape) => [...shape.names].every((c) => row.props.has(c))\n'
        + '        && shape.names.has(prop)).filter(() => false)',
    }],
    expect: ['定位不到构造点 60 枚'],
    readingOnly: true,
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
    // 逐条**累计**改：同一文件上的多条变异如果每次都从原文起，后一条会把前一条盖掉（§75 的 K7 就这么假过）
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
    const missing = mutant.expect.filter((token) => !result.text.includes(token));
    const leaked = (mutant.forbid ?? []).filter((token) => result.text.includes(token));
    const exitOk = (mutant.baseline || mutant.readingOnly) ? result.code === 0 : result.code !== 0;
    outcome = missing.length === 0 && leaked.length === 0 && exitOk ? '抓到'
      : !exitOk ? `未抓到（退出码 ${result.code}）` : '判错形状';
    detail = missing.length ? `缺：${missing.join(' / ')}`
      : leaked.length ? `不该出现的也出现了：${leaked.join(' / ')}`
      : mutant.readingOnly ? `退出码 ${result.code}（这一条认的是读数会动，不是产红）` : `退出码 ${result.code}`;
    if (outcome === '抓到') caught += 1;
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

const width = [4, 52, 52, 12, 40];
const line = (cells) => cells.map((cell, i) => String(cell).padEnd(width[i])).join(' | ');
console.log(line(['编号', '变异', '期望点名（✕=不许出现）', '结果', '备注']));
for (const row of rows) console.log(line(row));
console.log(`\n抓到 ${caught}/${MUTANTS.length}；锚点不成立 ${anchorMisses}；探针异常 ${crashed}`);
process.exit(caught === MUTANTS.length && anchorMisses === 0 && crashed === 0 ? 0 : 1);
