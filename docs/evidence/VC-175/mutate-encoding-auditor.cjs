#!/usr/bin/env node
/**
 * VC-175 尾 / `audit-doc-encoding.cjs` 里"CRLF 按后缀分类"这条判据的变异自证（M6~M8）。
 *
 * 为什么需要它：这条判据的**方向是放宽**（从"任何 CRLF 都判红"改成"只有 .gitattributes
 * 钉过的那批判红"）。放宽类改动最容易被读成"把检查关掉了"，所以三刀都必须能翻红：
 *   M6 分类函数恒 false（=取消 .sh 的判红）
 *   M7 CRLF 计数写死 0（=计数与判红一起瞎，"0 命中"长得像干净）
 *   M8 说明文字丢掉"只计数"（=不判红被做成静默放过）
 * 另外 M7 之外还留了一条正向事实：`backup-v2.sh` 是真 LF，所以严格类仍在射程内 —— 见证据 §4.1。
 *
 * 用法：node docs/evidence/VC-175/mutate-encoding-auditor.cjs
 */
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');

const REPO = path.resolve(__dirname, '..', '..', '..');
const REL = 'docs/evidence/VC-175/audit-doc-encoding.cjs';
const ABS = path.join(REPO, REL);
const orig = fs.readFileSync(ABS, 'utf8');
const baselineNumstat = execFileSync('git', ['diff', '--numstat', '--', REL], { cwd: REPO, encoding: 'utf8' });

function run(args) {
    try {
        return { code: 0, text: execFileSync(process.execPath, [ABS, ...args], { encoding: 'utf8', stdio: 'pipe' }) };
    } catch (e) {
        return { code: e.status === undefined ? -1 : e.status, text: (e.stdout || '') + (e.stderr || '') };
    }
}

const cases = [
    {
        label: 'M6 isStrictLf 恒返回 false（取消 .sh 的 CRLF 判红）⇒ 分类那条用例必须 FAIL',
        find: String.raw`    return /\.(sh|bash)$/.test(base) || /^Dockerfile(\.[^/]*)?$/.test(base);`,
        repl: '    return false;',
        expect: ['CRLF 分类'],
    },
    {
        label: 'M7 CRLF 计数写死成 0（计数与判红一起瞎）⇒ "CRLF 要计数"那条必须 FAIL',
        find: String.raw`        crlf: (txt.match(/\r\n/g) || []).length,`,
        repl: '        crlf: 0,',
        expect: ['CRLF 要计数'],
    },
    {
        label: 'M8 notesFor 丢掉"只计数"字样（不判红做成静默放过）⇒ 分类那条用例必须 FAIL',
        find: '        notes.push(`CRLF=${r.crlf} 只计数（该后缀未被 .gitattributes 钉成 LF；autocrlf 下工作树本就该这样）`);',
        repl: '        notes.push(`CRLF=${r.crlf}`);',
        expect: ['CRLF 分类'],
    },
];

let bad = 0;
for (const c of cases) {
    if (!orig.includes(c.find)) {
        console.log(`❌ 变异没命中（是本驱动件的文本过期了，不是判据逃过了）：${c.label}`);
        bad++;
        continue;
    }
    fs.writeFileSync(ABS, orig.split(c.find).join(c.repl), 'utf8');
    let r;
    try {
        r = run(['--selftest']);
    } finally {
        fs.writeFileSync(ABS, orig, 'utf8');
    }
    const restored = fs.readFileSync(ABS, 'utf8') === orig;
    const named = c.expect.every((s) => r.text.includes(s)) && /^FAIL/m.test(r.text);
    const ok = r.code !== 0 && named && restored;
    if (!ok) bad++;
    console.log(`${ok ? '✅' : '❌'} ${c.label}`);
    console.log(`   exit=${r.code} 点名=${named} 逐字节还原=${restored}`);
    for (const line of r.text.split(/\r?\n/).filter((l) => /^FAIL|自证失败/.test(l)).slice(0, 2)) console.log(`   | ${line}`);
}
if (execFileSync('git', ['diff', '--numstat', '--', REL], { cwd: REPO, encoding: 'utf8' }) !== baselineNumstat) {
    console.log('❌ 跑完之后 git diff --numstat 与跑前不一致 —— 有改动没被还原干净');
    bad++;
}
console.log(bad ? `\n❌ ${bad}/${cases.length} 项不合格` : `\n变异自证：${cases.length} 项全部按预期翻红并逐字节还原`);
process.exit(bad ? 1 : 0);
