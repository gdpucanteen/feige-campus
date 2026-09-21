/**
 * VC-175 收尾轮的取证工具：文档编码完整性对账（UTF-8 round-trip / BOM / U+FFFD / 行尾）。
 *
 * 为什么要它：本机是 Windows，仓库 `core.autocrlf=true`，而本轮多处修复是"整段重写 UTF-8 文本"
 * （restore-drill 的库名替换就是靠这条抓出来的：PowerShell 5.1 `Get-Content` 默认按 ANSI/GBK 读，
 * 写回去会把整篇变成 mojibake，肉眼在终端里看不出来）。批量改文档之后跑一遍，绿了再提交。
 *
 * 用法：
 *   node docs/evidence/VC-175/audit-doc-encoding.cjs <文件…>
 *   node docs/evidence/VC-175/audit-doc-encoding.cjs --selftest
 *
 * 判据：
 *   utf8    字节按 UTF-8 解码再编码，必须与原字节完全相同（截断/GBK 混入都会 MISMATCH）
 *   U+FFFD  解码后不许出现替换字符（mojibake 的落点）
 *   BOM     文本文件不该带 BOM（会让 shebang / markdown 首行失效）
 *   CRLF    按后缀分类（本轮补，此前代码与这句文档不一致）：**只有**被 .gitattributes 钉成 LF 的
 *           那批（*.sh/*.bash/Dockerfile*，见 X-13/X-17）判红；其余文本在 core.autocrlf=true 的
 *           工作树里本就是 CRLF（索引仍 LF）⇒ 只计数打印，不判红（X-20）
 *   末换行  必须以 \n 结尾
 */
const fs = require('fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

function audit(f) {
    const buf = fs.readFileSync(f);
    const txt = buf.toString('utf8');
    const reEnc = Buffer.from(txt, 'utf8');
    return {
        file: f,
        utf8: reEnc.equals(buf),
        rej: (txt.match(/\uFFFD/g) || []).length,
        crlf: (txt.match(/\r\n/g) || []).length,
        loneCR: (txt.match(/\r(?!\n)/g) || []).length,
        bom: buf.length >= 3 && buf[0] === 0xef && buf[1] === 0xbb && buf[2] === 0xbf,
        endsNl: buf.length > 0 && buf[buf.length - 1] === 0x0a,
        lines: txt.split('\n').length,
        sha: crypto.createHash('sha256').update(buf).digest('hex').slice(0, 12),
    };
}

/**
 * 只有与 `.gitattributes` 同源的那一批（`*.sh` / `*.bash` / `Dockerfile*`）才把 CRLF 记成 BAD ——
 * 它们是"少一个 `\r` 就坏事"的形状（shebang 找不到解释器、`\` 续行变形）。
 *
 * 其余文本（`*.md` / `*.mjs` / `*.yml`…）在本机 `core.autocrlf=true` 且未钉 eol 的前提下，
 * **工作树必然是 CRLF、索引仍是 LF**（`git ls-files --eol` → `i/lf w/crlf`，台账 X-20 记的就是这个）。
 * 把它们判红等于往"常态红"里再塞一条谁都不会去修的噪声 —— 而常态红会把真信号一起淹掉。
 * 所以这一类只**计数并打印**，不判红。
 */
function isStrictLf(f) {
    const base = path.basename(f);
    return /\.(sh|bash)$/.test(base) || /^Dockerfile(\.[^/]*)?$/.test(base);
}

/** 判红项（顺序稳定，便于自证逐名点名）。 */
function problemsFor(r) {
    const problems = [];
    if (!r.utf8) problems.push('utf8-MISMATCH');
    if (r.rej) problems.push(`U+FFFD=${r.rej}`);
    if (r.bom) problems.push('BOM');
    if (r.crlf && isStrictLf(r.file)) problems.push(`CRLF=${r.crlf}（.gitattributes 钉成 LF 的那批）`);
    if (r.loneCR) problems.push(`孤立CR=${r.loneCR}`);
    if (!r.endsNl) problems.push('缺末换行');
    return problems;
}

/** 只报数的项：写清楚"为什么不算红"，别让读的人以为漏了。 */
function notesFor(r) {
    const notes = [];
    if (r.crlf && !isStrictLf(r.file)) {
        notes.push(`CRLF=${r.crlf} 只计数（该后缀未被 .gitattributes 钉成 LF；autocrlf 下工作树本就该这样）`);
    }
    return notes;
}

function selftest() {
    const cases = [];
    const tmpPaths = [];
    // 样本一律写到系统 Temp，绝不在仓库树里落临时文件（并行泳道会看到、也可能被门禁扫到）
    const tmp = (name, content) => {
        const p = path.join(os.tmpdir(), `.audit-enc.selftest.${process.pid}.${name}`);
        fs.writeFileSync(p, content);
        tmpPaths.push(p);
        return p;
    };
    const good = tmp('good.md', '# 标题\n正常中文一行\n');
    const badUtf8 = tmp('bad.bin', Buffer.from([0xe4, 0xbd, 0xa0, 0xff, 0xfe]));      // 截断/非法序列
    const withBom = tmp('bom.md', Buffer.concat([Buffer.from([0xef, 0xbb, 0xbf]), Buffer.from('# 头\n')]));
    const withCrlf = tmp('crlf.md', Buffer.from('a\r\nb\r\n', 'utf8'));
    const withCrlfSh = tmp('crlf.sh', Buffer.from('#!/bin/sh\r\necho hi\r\n', 'utf8'));
    const noFinalNl = tmp('nonl.md', '没有末换行');
    cases.push(['干净 UTF-8 文件', good, (r) => r.utf8 && !r.bom && r.crlf === 0 && r.endsNl && r.rej === 0]);
    cases.push(['非法 UTF-8 字节要报 MISMATCH', badUtf8, (r) => !r.utf8]);
    cases.push(['BOM 要被认出', withBom, (r) => r.bom === true]);
    cases.push(['CRLF 要计数', withCrlf, (r) => r.crlf === 2]);
    cases.push(['缺末换行要被认出', noFinalNl, (r) => r.endsNl === false]);
    // ↓ 分类判据本身也要能失败：把 isStrictLf 的后缀名单改坏（比如去掉 .sh）时这条必须翻红，
    //   否则"钉成 LF 的那批"就只剩文档在说，而文档说的和代码做的已经不一样了。
    cases.push(['CRLF 分类：*.sh 判红、*.md 只计数（与 .gitattributes 同源）', withCrlfSh,
        (r) => problemsFor(r).some((p) => p.startsWith('CRLF='))
            && problemsFor(audit(withCrlf)).length === 0
            && notesFor(audit(withCrlf)).some((n) => n.startsWith('CRLF=2 只计数'))]);
    let fail = 0;
    // 样本**统一在末尾删**，不在每条用例后删：CRLF 分类那条要在自己的判据里回看另一份样本，
    // 逐条删会让它读到已被删掉的文件（ENOENT 会被算成"用例失败"，把真信号伪装成量具坏了）。
    for (const [name, p, expect] of cases) {
        let r, ok;
        try { r = audit(p); ok = expect(r); }
        catch (e) { ok = false; r = { utf8: `崩：${e.code || e.message}`, bom: '-', crlf: '-', endsNl: '-', rej: '-' }; }
        if (!ok) fail++;
        console.log(`${ok ? 'OK  ' : 'FAIL'} ${name} -> utf8=${r.utf8} bom=${r.bom} CRLF=${r.crlf} 末换行=${r.endsNl} U+FFFD=${r.rej}`);
    }
    for (const p of tmpPaths) fs.rmSync(p, { force: true });
    console.log(fail ? `自证失败 ${fail} 项` : '自证通过: 六类坏样本（非法字节/BOM/CRLF 计数/CRLF 分类/缺末换行/干净对照）全部按期望判定');
    process.exit(fail ? 1 : 0);
}

const argv = process.argv.slice(2);
if (argv.includes('--selftest')) selftest();
const files = argv.filter((a) => !a.startsWith('--'));
if (!files.length) {
    console.error('用法：node docs/evidence/VC-175/audit-doc-encoding.cjs <文件…> | --selftest');
    process.exit(2);
}
let bad = 0;
for (const f of files) {
    const r = audit(f);
    const problems = problemsFor(r);
    const notes = notesFor(r);
    if (problems.length) bad++;
    console.log(`${problems.length ? 'BAD ' : 'OK  '}${r.file}` +
        (problems.length ? ` -> ${problems.join(' / ')}` :
            ` (utf8 round-trip 一致、无 BOM、末换行在；${r.lines} 行 sha=${r.sha})`) +
        (notes.length ? `   ℹ️ ${notes.join(' / ')}` : ''));
}
console.log(bad ? `BAD=${bad}/${files.length}` : `OK: ${files.length} 个文件编码与行尾全部合格（CRLF 按后缀分类，见文件头）`);
process.exit(bad ? 1 : 0);
