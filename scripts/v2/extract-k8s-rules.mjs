#!/usr/bin/env node
/**
 * 把 Kubernetes `PrometheusRule` CRD 里的 `spec.groups` 抽成 promtool 能直接吃的规则文件。
 *
 * 为什么需要：`k8s-v2/base/service-monitor.yaml` 里那 4 条 `V2Gate*` **就是切换门禁本身**
 * （开写 / 关写的判据），但 promtool 直接吃这份 CRD 会报
 * `field apiVersion not found in type rulefmt.RuleGroups` —— CRD 外层不是规则文件格式。
 * 于是"CI 有 promtool 三面"这句话对那 4 条并不成立：现查全仓只有 `check-metric-emission.mjs`
 * 读它做名字 / INERT / 指针三面配对，**表达式文本从来没被任何工具解析过**
 * （括号不配对、`by ()` 写错、单位漏掉都不会有人知道）。本脚本把那一段抬出来（整体少缩进两格），
 * 交给 CI 里同一条 `promtool check rules` 判据（`SUCCESS: [1-9][0-9]* rules found`，0 条不许长得像通过）。
 *
 * 抬完还要**回读比对告警名**：抽取前后的 `- alert:` 名字集合必须一模一样。
 * 只数条数的判据会把"抬到一半就截断"当成成功 —— 那是 promtool 报 0 条之外的另一种静默。
 *
 * 用法：
 *   node scripts/v2/extract-k8s-rules.mjs --out <路径> [--from <CRD 路径>]
 *   node scripts/v2/extract-k8s-rules.mjs --self-test     # 三种形状自证有判别力
 */
import { readFileSync, writeFileSync, mkdirSync, rmSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const DEFAULT_FROM = join(REPO, 'k8s-v2', 'base', 'service-monitor.yaml');

/** 文本里真实存在的告警名（不引 YAML 解析器；形状判据与门禁那侧的 parseAlertRules 一致）。 */
function alertNames(text) {
    return [...text.matchAll(/^[ \t]*-[ \t]+alert:[ \t]+([A-Za-z0-9_.-]+)/gm)].map((m) => m[1]);
}

/**
 * 抬出 `groups:` 那一段：从该行往下吃，遇到"非空且缩进不超过 groups: 本身"就停
 * （那就是 spec 的其它键或 CRD 外层），每行少剥 groups 的缩进 ⇒ `groups:` 落到第 0 列。
 */
export function extract(text) {
    const lines = text.replace(/\r\n/g, '\n').split('\n');
    const at = lines.findIndex((l) => /^[ \t]*groups:[ \t]*$/.test(l));
    if (at < 0) return null;
    const ind = (lines[at].match(/^[ \t]*/) || [''])[0].length;
    const out = ['groups:'];
    for (let i = at + 1; i < lines.length; i++) {
        const l = lines[i];
        if (!l.trim()) { out.push(''); continue; }
        if ((l.match(/^[ \t]*/) || [''])[0].length <= ind) break;
        out.push(l.slice(ind));
    }
    return out.join('\n');
}

function run(from, to) {
    const src = readFileSync(from, 'utf8');
    const want = alertNames(src);
    const got = extract(src);
    if (got === null) { console.error(`✗ ${from} 里没有 groups: 这一段（CRD 形状变了？判定无效，不出文件）`); process.exit(1); }
    const have = alertNames(got);
    if (!have.length) { console.error(`✗ 抬出来 0 条告警（源文件有 ${want.length} 条）⇒ 抬升逻辑对不上这份形状，不出文件`); process.exit(1); }
    const missing = want.filter((n) => !have.includes(n));
    const extra = have.filter((n) => !want.includes(n));
    if (missing.length || extra.length) {
        console.error(`✗ 抬升前后告警名不一致：少 ${missing.join(',') || '—'}｜多 ${extra.join(',') || '—'}`);
        process.exit(1);
    }
    mkdirSync(dirname(to), { recursive: true });
    writeFileSync(to, got + '\n');
    console.log(`✓ ${have.length} 条告警抬进 ${to}（源 ${from}）：${have.join(' ')}`);
}

/** 三种形状各自自证：正常抬升、没有 groups、抬完 0 条。后两种必须让进程失败并且**不产出文件**。 */
function selfTest() {
    const base = join(tmpdir(), 'extract-k8s-rules-selftest');
    rmSync(base, { recursive: true, force: true });
    const CRD = 'apiVersion: monitoring.coreos.com/v1\nkind: PrometheusRule\nmetadata:\n  name: v2\nspec:\n  groups:\n'
        + '    - name: g1\n      rules:\n        - alert: V2GateFixture\n          expr: up > 0\n          for: 1m\n'
        + '        - alert: V2GateOther\n          expr: sum(x) > 1\n';
    const cases = [
        { id: '正常 CRD → 抬出 2 条且名字一模一样', src: CRD, expectFail: false, expectOut: 2 },
        { id: '没有 spec.groups → 判红且不产出文件（不能让 promtool 去 check 一个空壳）',
          src: 'apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: x\ndata:\n  a: b\n', expectFail: true, expectOut: 0 },
        { id: 'groups 在、里面一条告警都没有 → 判红',
          src: 'apiVersion: v1\nkind: PrometheusRule\nspec:\n  groups:\n    - name: g1\n      rules: []\n',
          expectFail: true, expectOut: 0 },
        { id: '判别力：groups 后面还有 spec 的兄弟键时，不许把兄弟键也抬进规则文件',
          src: CRD + '  securityContext:\n    runAsUser: 10001\n', expectFail: false, expectOut: 2,
          noLeak: 'securityContext' },
    ];
    let failed = 0;
    for (const c of cases) {
        const from = join(base, 'in.yml'), to = join(base, 'out.yml');
        mkdirSync(base, { recursive: true });
        rmSync(to, { force: true });
        writeFileSync(from, c.src);
        const r = spawnSync(process.execPath, [fileURLToPath(import.meta.url), '--from', from, '--out', to],
            { encoding: 'utf8' });
        const out = r.stdout + r.stderr;
        const produced = existsSync(to);
        const producedText = produced ? readFileSync(to, 'utf8') : '';
        const counted = (producedText.match(/^[ \t]*-[ \t]+alert:/gm) || []).length;
        let ok = c.expectFail ? (r.status !== 0 && !produced) : (r.status === 0 && counted === c.expectOut);
        if (ok && c.noLeak) ok = !producedText.includes(c.noLeak);
        if (!ok) failed++;
        console.log(`${ok ? '✓' : '✗'} ${c.id}（exit ${r.status}，产出 ${counted} 条${c.noLeak ? `，且未混入 ${c.noLeak}` : ''}）`);
        if (!ok) console.log(`    ${(out.trim().split('\n')[0] || '(无输出)')}`);
    }
    rmSync(base, { recursive: true, force: true });
    if (failed) { console.error(`--self-test 失败 ${failed} 项：抽取器自己不可信，拒绝用于门禁`); process.exit(1); }
    console.log('--self-test 通过（四种形状：正常抬升 / 没有 groups / 抬完 0 条 / spec 兄弟键不许混进来）');
}

const arg = (name, dflt) => {
    const i = process.argv.indexOf(name);
    return i > 0 ? process.argv[i + 1] : dflt;
};
if (process.argv.includes('--self-test')) selfTest();
else {
    const to = arg('--out');
    if (!to) { console.error('用法：node scripts/v2/extract-k8s-rules.mjs --out <路径> [--from <CRD>]；或 --self-test'); process.exit(2); }
    run(arg('--from', DEFAULT_FROM), to);
}
