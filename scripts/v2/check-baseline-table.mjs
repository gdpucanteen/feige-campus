// 逐格核对 docs/architecture-v2/PERFORMANCE-BASELINE.md 的 §2 基线表
//                     vs audit-evidence/w8/v2-load-report.json
// 用法：node scripts/v2/check-baseline-table.mjs [doc路径] [json路径]
// 为什么要有这个脚本：基线表是从 JSON 手抄进文档的，本项目已经因此错过一次
//   （一轮 7+7 次运行混进同一份 JSON，表格与文件逐格对不上，而所有"总量"判据都是绿的）。
//   手抄就要有人对着抄，所以把"对"这件事固化成一条命令。
// 判据是**逐格相等**，不是"数量级差不多"：P50 抄错一位也是抄错。
// 已知边界：只判 §2 那七行（§4 的 100 并发读数来自 surefire stdout，不在这份 JSON 里）。
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const REPO = new URL('../../', import.meta.url).pathname.replace(/^\/(\w:)/, '$1');
const SELFTEST = process.argv.includes('--selftest') || process.argv.includes('--self-test');
const [docArg, jsonArg] = process.argv.slice(2).filter((arg) => !['--selftest', '--self-test'].includes(arg));

function runSelftest() {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'v2-baseline-selftest-'));
    const docFixture = path.join(root, 'baseline.md');
    const jsonFixture = path.join(root, 'report.json');
    const sourceDoc = fs.readFileSync(REPO + 'docs/architecture-v2/PERFORMANCE-BASELINE.md', 'utf8');
    const sourceJson = fs.readFileSync(REPO + 'audit-evidence/w8/v2-load-report.json', 'utf8');
    fs.writeFileSync(docFixture, sourceDoc);
    fs.writeFileSync(jsonFixture, sourceJson);
    const run = () => spawnSync(process.execPath, [fileURLToPath(import.meta.url), docFixture, jsonFixture], { encoding: 'utf8' });
    const clean = run();
    let failed = clean.status !== 0 ? 1 : 0;
    const tampered = sourceDoc.replace('recordedAt = ', 'recordedAt = 1999-01-01T00:00:00Z # ');
    fs.writeFileSync(docFixture, tampered);
    const broken = run();
    if (broken.status === 0) failed += 1;
    fs.rmSync(root, { recursive: true, force: true });
    if (failed) {
        console.error(`[check-baseline-table] --selftest failed: clean=${clean.status} tampered=${broken.status}`);
        process.exit(1);
    }
    console.log('[check-baseline-table] --selftest passed: clean input accepted and tampered input rejected');
    process.exit(0);
}

if (SELFTEST) runSelftest();
const docPath = docArg ?? REPO + 'docs/architecture-v2/PERFORMANCE-BASELINE.md';
const jsonPath = jsonArg ?? REPO + 'audit-evidence/w8/v2-load-report.json';
const doc = fs.readFileSync(docPath, 'utf8').replace(/\r\n/g, '\n');
const report = JSON.parse(fs.readFileSync(jsonPath, 'utf8'));
const by = new Map(report.runs.map(r => [r['scenario'], r]));

// 表格里用的是中文可读名，JSON 里是场景标签；这张配对表就是"判据本身"，
// 任何一边改名都要在这里显式撞一次，而不是靠模糊匹配蒙对。
const PAIRS = [
    ['GET /actuator/health/readiness', 'GET /actuator/health/readiness'],
    ['GET /contents/{id}`（缓存命中）', 'GET /contents/{id} (cache hit)'],
    ['GET /contents?limit=20`（信息流）', 'GET /contents?limit=20'],
    ['POST /auth/login`（BCrypt）', 'POST /auth/login (bcrypt)'],
    ['POST /contents`（发布）', 'POST /contents'],
    ['POST /wallet/top-up`（充值下单）', 'POST /wallet/top-up'],
    ['GET /contents?limit=20` @16 并发', 'GET /contents?limit=20 @concurrency=16'],
];

const start = doc.indexOf('## 2. 基线表');
const end = doc.indexOf('## 3.', start);
if (start < 0 || end < 0) {
    console.error('找不到 §2 的边界（标题被改名了？判据要跟着改）');
    process.exit(2);
}
const section = doc.slice(start, end);
const problems = [];
const stamp = (section.match(/recordedAt = ([0-9TZ:.\-]+)/) || [])[1];
const jsonStamp = report.recordedAt.split('.')[0] + 'Z';
if (stamp !== jsonStamp) problems.push(`表头 recordedAt=${stamp} 与 JSON ${jsonStamp} 不符`);
if (section.includes('946a3437') || section.includes('23:38:27')) {
    problems.push('§2 里还留着上一轮的 HEAD/时间戳字样');
}

const rows = section.split('\n').filter(l => /^\|\s*`/.test(l));
if (rows.length !== PAIRS.length || rows.length !== report.runs.length) {
    problems.push(`表格 ${rows.length} 行 / 期望 ${PAIRS.length} 行 / JSON ${report.runs.length} 条 run`);
}
rows.forEach((line, i) => {
    const [docLabel, jsonKey] = PAIRS[i] || [];
    if (!line.includes('`' + docLabel.replace(/`.*$/, '')) && !line.includes(docLabel)) {
        problems.push(`第 ${i + 1} 行的场景名不是 "${docLabel}"（顺序或名字变了）：${line.split('|')[1].trim()}`);
        return;
    }
    const r = by.get(jsonKey);
    if (!r) { problems.push(`JSON 里没有 "${jsonKey}"`); return; }
    const want = [String(r.concurrency), String(r.total), String(r.ok), r.p50Ms, r.p95Ms,
        r.p99Ms, r.maxMs, r.requestsPerSecond];
    const got = line.split('|').slice(2, 10).map(s => s.trim().replace(/\*\*/g, ''));
    want.forEach((w, col) => {
        const numeric = col >= 3;
        const same = numeric ? Math.abs(parseFloat(got[col]) - Number(w)) < 1e-9 : got[col] === w;
        if (!same) problems.push(`${jsonKey}: 第 ${col + 1} 列 文档=${got[col]} JSON=${w}`);
    });
    const outcomes = line.match(/\{[^}]*\}(?![^{]*\{)/);
    const norm = s => String(s).replace(/['" ]/g, '');
    const wantDist = '{' + Object.entries(r.outcomes).map(([k, v]) => `${k}:${v}`).join(',') + '}';
    if (!outcomes || norm(outcomes[0]) !== wantDist) {
        problems.push(`${jsonKey}: 分布列 文档=${outcomes && outcomes[0]} JSON=${wantDist}`);
    }
});

if (problems.length) {
    console.log('✗ 表格与证据不一致：');
    problems.forEach(p => console.log('  · ' + p));
    process.exit(1);
}
console.log(`✓ §2 表格 ${rows.length} 行 × 9 列与 ${jsonStamp} 那份 JSON 逐格一致`);
