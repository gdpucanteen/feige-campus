#!/usr/bin/env node
/**
 * VC-176 尾 / 判据 C10+C11 的变异自证（M1~M5）。
 *
 * 为什么常驻而不是留在 Temp：这五刀是"C10/C11 真的有牙"的唯一物证。留在临时目录里
 * 就等于把量具的可复跑性押在"没人清过目录"上（本仓已有先例：一次性 harness 收尾统一被清）。
 *
 * 形状（每条变异都是同一套动作，缺一不可）：
 *   基线必须先绿 —— 否则"翻红"没有归因；
 *   备份字节 → 全局替换（**断言命中处数**，"没改成功"不许被当成"变异逃过"）→ 跑判据 →
 *   断言翻红 + 红因点名 + 没有附带红 → finally 还原 → 逐字节核对 → 末尾核对 git numstat 没变。
 *
 * 归因口径：`--selftest` 是首个不匹配就 throw，所以 M1~M3 的红因**必然**落在第一个被牵连的
 * 用例上，而不是"我以为挨的那条"。mustInclude 因此按"实际首个红因里必须出现的字串"写。
 * "没有附带红"只能看 `^FAIL` 行：render 的明细行里本来就写着 C10/C11 字样。
 *
 * 用法：node docs/evidence/VC-175/mutate-c10-c11.mjs     （只动本工作树，跑完状态与跑前一致）
 */
import { execFileSync } from 'node:child_process';
import { copyFileSync, existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const GATE = 'scripts/v2/check-metrics-contract.mjs';
const RULES = 'docker-v2/monitoring/rules/v2-alerts.yml';
const BACKUP_SH = 'scripts/v2/backup-v2.sh';
const backup = mkdtempSync(join(tmpdir(), 'c10-c11-mutation-'));
const targets = [GATE, RULES, BACKUP_SH];
const numstat = () => execFileSync('git', ['diff', '--numstat', '--', ...targets], { cwd: REPO, encoding: 'utf8' });
const baselineNumstat = numstat();

function run(args) {
    try {
        const out = execFileSync(process.execPath, args, { cwd: REPO, encoding: 'utf8', stdio: 'pipe' });
        return { code: 0, text: out };
    } catch (e) {
        return { code: e.status === undefined ? -1 : e.status, text: `${e.stdout ?? ''}${e.stderr ?? ''}` };
    }
}

const hits = [];
function mutate(rel, find, repl) {
    const abs = join(REPO, rel);
    copyFileSync(abs, join(backup, rel.replaceAll('/', '__')));
    const before = readFileSync(abs, 'utf8');
    if (!before.includes(find)) throw new Error(`变异没命中：${rel} 里找不到被检文本`);
    const after = before.split(find).join(repl);            // 全部命中，不是首个
    if (after === before) throw new Error(`变异改了个寂寞：${rel}`);
    hits.push(`${before.split(find).length - 1} 处`);
    writeFileSync(abs, after, 'utf8');
    return () => writeFileSync(abs, before, 'utf8');
}

const results = [];
function check(label, rel, find, repl, args, mustInclude, failPrefix) {
    let restore = null;
    hits.length = 0;
    try {
        restore = mutate(rel, find, repl);
        const r = run(args);
        const failLines = r.text.split(/\r?\n/).filter((l) => l.startsWith('FAIL'));
        results.push({
            label,
            red: r.code !== 0,
            named: mustInclude.every((s) => r.text.includes(s)),
            clean: failPrefix === undefined ? true : (failLines.length > 0 && failLines.every((l) => l.startsWith(failPrefix))),
            code: r.code, hits: hits.join('/'),
            sample: failLines.slice(0, 2).concat(r.text.split(/\r?\n/).filter((l) => /自证失败/.test(l)).slice(0, 1)),
        });
    } catch (err) {
        results.push({ label, red: false, named: false, clean: false, code: 'HARNESS_ERROR', hits: '—', sample: [err.message] });
    } finally {
        if (restore) restore();
        const orig = join(backup, rel.replaceAll('/', '__'));
        if (existsSync(orig)) {
            results[results.length - 1].restored = readFileSync(join(REPO, rel), 'utf8') === readFileSync(orig, 'utf8');
        }
    }
}

const baseSelftest = run([GATE, '--selftest']);
const baseGate = run([GATE]);
console.log(`基线：--selftest exit=${baseSelftest.code} / 真仓门禁 exit=${baseGate.code}`);
if (baseSelftest.code !== 0 || baseGate.code !== 0) {
    console.error('❌ 基线不绿 —— 变异"翻红"就没有归因了。先把真仓判据修绿再跑本件。');
    process.exit(1);
}

check('M1 发射方扫描退回"只认 shell"（把 .ps1 后缀换成不存在的）⇒ 自检翻红并点名 PowerShell 那条序列',
    GATE, "ext: '.ps1'", "ext: '.nope-ps1-never-matches'", [GATE, '--selftest'],
    ['v2_restore_drill_last_success_timestamp_seconds']);
check('M2 外源引用改回"整篇 YAML 全文扫"（注释也算引用）⇒ 自检翻红，红因暴露出假告警名 FILE',
    GATE, 'for (const { alert, body } of parseAlertExprs(rulesText)) {',
    "for (const { alert, body } of [{ alert: 'FILE', body: rulesText }]) {", [GATE, '--selftest'],
    ['C10 告警 FILE']);
check('M3 C11 只判"文件里出现过 absent("（不按名字配对）⇒ 自检翻红：该红的用例得到"（无）"',
    GATE, 'staleness.absentElsewhere = absentTargets.has(staleness.metric);',
    'staleness.absentElsewhere = absentTargets.size > 0;', [GATE, '--selftest'],
    ['C11 时效类外源告警没有 absent() 伴生', '实际失败项：（无）']);
check('M4 真树里把新加的 absent() 伴生改指另一条序列（YAML 仍合法，只是配错对象）⇒ 只红 C11',
    RULES, '        expr: absent(v2_restore_drill_last_success_timestamp_seconds)',
    '        expr: absent(v2_backup_last_success_timestamp_seconds)', [GATE],
    ['C11 告警 V2RestoreDrillOverdue'], 'FAIL C11 ');
check('M5 真树里把 shell 出口的发射名改一个字母 ⇒ 只红 C10，且点名两条引用方',
    BACKUP_SH, "printf 'v2_backup_last_success_timestamp_seconds %s",
    "printf 'v2_backup_last_success_timestamp_secondz %s", [GATE],
    ['C10 告警 V2BackupAgeMetricMissing、V2BackupStale 引用外源指标 v2_backup_last_success_timestamp_seconds'],
    'FAIL C10 ');

let bad = 0;
for (const r of results) {
    const ok = r.red && r.named && r.clean && r.restored === true;
    if (!ok) bad++;
    console.log(`${ok ? '✅' : '❌'} ${r.label}`);
    console.log(`   翻红=${r.red} 点名=${r.named} 无附带红=${r.clean} 逐字节还原=${r.restored} exit=${r.code} 命中=${r.hits}`);
    for (const line of r.sample) console.log(`   | ${line}`);
}
const drift = numstat() !== baselineNumstat;
if (drift) { bad++; console.log('❌ 跑完之后 git diff --numstat 与跑前不一致 —— 有改动没被还原干净'); }
rmSync(backup, { recursive: true, force: true });
console.log(bad === 0
    ? `\n变异自证：${results.length} 项全部按预期翻红、逐字节还原，且工作树状态与跑前一致`
    : `\n变异自证：${bad}/${results.length} 项不合格`);
process.exit(bad === 0 ? 0 : 1);
