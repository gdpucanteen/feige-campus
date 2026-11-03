#!/usr/bin/env node
/**
 * 提交树 import 自足性门禁（PMX 第二轮复核产物，钉的是台账 §102.9 / §103 / §104.6 / §105.3
 * 连着四轮撞到的同一个缺陷族）。
 *
 * 缺陷形状：**调用侧与测试已 `git add`，被引用的定义与实现还躺在工作树里没 add。**
 * 于是本地全绿（构建、单测、产物回看都在工作树坐标上跑），而干净检出 / CI 从零构建 /
 * 单独 cherry-pick 那笔提交，在**解析期**就崩。2026-11-04 一天之内实测到五簇：
 * 媒体退休、invite 排行榜、审批提醒端口、社交通知装配 arity、资金受理态——
 * 其中资金那簇是 `WalletApplicationService` 20 处"找不到符号"加装配侧构造器 arity。
 *
 * 判据（判不了就报 2，绝不允许把"什么都没抓到"读成"干净"）：
 *  S1 存在性的唯一真源是 `git ls-tree -r --name-only <ref>`。工作树 `existsSync` 与索引
 *     `git ls-files` 在这一案上都是瞎的——它们恰恰会"看见"那个没被 add 的文件。
 *  S2 引用面用**一条** `git grep -I -n -E` 取回全部候选行；逐文件 `git show` 会 spawn 上千次。
 *  S3 说明符末段可能是静态成员（`CommerceValues.utc`）或嵌套类（`ReviewRecord.Decision`）：
 *     逐层剥后缀，剥到任何一档是链上的类型文件就算"成员导入"（有锚点），全剥完仍无锚点才判缺。
 *     只认末段大写字母的那版实现把 85 条成员导入读成了断链（实测假红，量具自己先红）。
 *  S4 空转闸：跟踪面 0、`.java` 面 0、说明符 0、本地解析成功 0 —— 任一命中都是"不可用"，
 *     退出码 2，不允许与"缺失 0 处"共用一个读数。
 *
 * 用法：
 *   node scripts/v2/check-committed-tree-imports.mjs --selftest
 *   node scripts/v2/check-committed-tree-imports.mjs [--ref <rev> [--scope <dir>] [--prefix <pkg>]] [--json]
 * 退出码：0 = 无缺失；1 = 有缺失；2 = 不可用（参数/仓库/git 崩或解析器空转）。
 *
 * 注意 1 退出码的读法：本门禁默认审 `HEAD`。审历史 ref 时"工作树未跟踪同名候选"那一行只是提示
 * （它反映**当前**工作树），不作为判据。
 * 注意 2 本门禁只看"引用了一个链上不存在的本地类型"。它看不见 arity/覆盖类断裂
 * （调用侧与测试已入链、构造器签名或接口新增方法还在工作树里）——那一半只有编译能判，
 * 台账 §103 的复核口径因此是"detached worktree 里 `mvn -DskipTests test-compile`"。
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const DEF_SCOPES = ['server-v2'];
const DEF_PREFIX = 'com.feige.';
const IMPORT_ERE = '^import (static )?' + DEF_PREFIX.replace(/[.]/g, '\\.');

function parseArgs(argv) {
    const o = { ref: 'HEAD', scopes: [], prefix: DEF_PREFIX, json: false };
    for (let i = 0; i < argv.length; i++) {
        const a = argv[i];
        const val = () => {
            const v = argv[++i];
            if (v === undefined) throw new Error(`${a} 缺少参数`);
            return v;
        };
        if (a === '--ref') o.ref = val();
        else if (a === '--scope') o.scopes.push(val());
        else if (a === '--prefix') o.prefix = val();
        else if (a === '--json') o.json = true;
        else if (a.startsWith('--')) throw new Error(`未知选项 ${a}`);
    }
    if (o.scopes.length === 0) o.scopes = [...DEF_SCOPES];
    if (a_isPrefixLike(o.prefix)) o.prefix = o.prefix.endsWith('.') ? o.prefix : `${o.prefix}.`;
    return o;
}
function a_isPrefixLike(p) {
    return typeof p === 'string' && p.length > 0;
}

function gitFactory(cwd) {
    return function git(args) {
        return execFileSync('git', args,
            { cwd, encoding: 'utf8', maxBuffer: 256 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] });
    };
}

/** `server-v2/feige-x/src/main/java/com/feige/v2/a/B.java` → `com.feige.v2.a.B`；非该形状返回 null。 */
function fqnOf(path) {
    const m = path.match(/src\/(?:main|test)\/java\/(.+)\.java$/);
    return m ? m[1].replace(/\//g, '.') : null;
}
function importOf(line) {
    const m = line.match(/^\s*import\s+(?:static\s+)?([\w.]+)\s*;/);
    return m ? m[1] : null;
}
/**
 * S3：逐层剥后缀。`com.feige.v2.db.CommerceValues.utc` 锚到 `CommerceValues`，
 * `...SecondhandListingReviewRepository.ReviewRecord.Decision` 锚到那个文件；
 * 一路剥到底都碰不到链上类型才算真断链（剥到 `com` 这种包名不会命中，因为 Set 里只有类型 FQN）。
 */
function resolveSpec(fqn, typeSet) {
    if (fqn.endsWith('.*')) return fqn.slice(0, -2);
    let cur = fqn;
    for (;;) {
        if (typeSet.has(cur)) return cur;
        const i = cur.lastIndexOf('.');
        if (i <= 0) return null;
        cur = cur.slice(0, i);
    }
}

function audit(o, git) {
    const tracked = git(['ls-tree', '-r', '--name-only', o.ref]).split('\n').filter(Boolean);
    const javaFiles = tracked.filter((p) => p.endsWith('.java') && o.scopes.some((s) => p.startsWith(`${s}/`)));
    const typeSet = new Set(javaFiles.map(fqnOf).filter(Boolean));
    // S2：一条 git grep 拿回全部候选引用行。零命中时 git 的退出码是 1（正常空面），
    // 其它非零码是崩溃 —— 只接 1，其余抛出，否则会把崩溃读成"审计通过"。
    let grep = '';
    try {
        grep = git(['grep', '-I', '-n', '-E', IMPORT_ERE, o.ref, '--', ...o.scopes.map((s) => `${s}/**/*.java`)]);
    } catch (err) {
        if (err.status !== 1) {
            throw new Error(`git grep 失败（status ${err.status}）：${String(err.stderr || err.message).trim().slice(0, 240)}`);
        }
        grep = typeof err.stdout === 'string' ? err.stdout : '';
    }
    const seen = new Set();
    const misses = [];
    let counted = 0;
    let resolved = 0;
    for (const line of grep.split('\n')) {
        if (!line) continue;
        const m = line.match(/^(.+?):(\d+):([\s\S]*)$/);
        if (!m) continue;
        const file = m[1].startsWith(`${o.ref}:`) ? m[1].slice(o.ref.length + 1) : m[1];
        const fqn = importOf(m[3]);
        if (!fqn || !fqn.startsWith(o.prefix)) continue;
        const key = `${file}|${fqn}`;
        if (seen.has(key)) continue;
        seen.add(key);
        counted++;
        if (resolveSpec(fqn, typeSet) === null) misses.push({ file, line: Number(m[2]), fqn });
        else resolved++;
    }
    return { tracked: tracked.length, javaFiles: javaFiles.length, types: typeSet.size,
        specs: seen.size, counted, resolved, misses };
}

/** S4 空转闸：任一形状命中都是"不可用"，绝不允许与"缺失 0 处"共用一个读数。 */
function unusableReason(r) {
    if (r.tracked === 0 || r.javaFiles === 0) return '跟踪面或 .java 面为 0';
    if (r.counted === 0) return '一条本地 import 都没抓到 ⇒ 判据口径或仓库形状变了';
    if (r.resolved === 0 && r.misses.length === 0) return '解析成功 0 条 ⇒ 解析器没认路';
    return null;
}

/** 定罪之后要说清"本地为什么全绿"：目标以未跟踪状态躺在工作树里。这一行只反映当前工作树。 */
function untrackedCandidates(git, misses) {
    let others;
    try {
        others = git(['ls-files', '--others', '--exclude-standard']).split('\n').filter(Boolean);
    } catch {
        return null;
    }
    const names = new Set(misses.map((x) => x.fqn.replace(/\.\*$/, '').split('.').pop()));
    return others.filter((p) => names.has(p.split('/').pop().replace(/\.java$/, '')));
}

function selftest() {
    const typeSet = new Set([
        'com.feige.v2.db.CommerceValues',
        'com.feige.v2.a.B',
        'com.feige.v2.repo.ReviewRepository',
    ]);
    const cases = [
        ['类型导入直接命中', resolveSpec('com.feige.v2.db.CommerceValues', typeSet), 'com.feige.v2.db.CommerceValues'],
        ['静态成员导入锚到宿主类', resolveSpec('com.feige.v2.db.CommerceValues.utc', typeSet), 'com.feige.v2.db.CommerceValues'],
        ['多级嵌套类锚到文件', resolveSpec('com.feige.v2.a.B.ReviewRecord.Decision', typeSet), 'com.feige.v2.a.B'],
        ['通配导入取包前缀', resolveSpec('com.feige.v2.db.*', typeSet), 'com.feige.v2.db'],
        ['宿主类不在链上必须仍判缺', resolveSpec('com.feige.v2.gone.Member.x', new Set(['com.feige.v2.a.B'])), null],
        ['包名不算类型（剥到底也不许命中）', resolveSpec('com.feige.v2.nowhere.Type', new Set(['com.feige.v2.db.CommerceValues'])), null],
        ['import 行抽取', importOf('import static com.feige.v2.a.B.C;'), 'com.feige.v2.a.B.C'],
        ['非本地前缀不算', importOf('import java.util.List;').startsWith(DEF_PREFIX), false],
        ['src/test 也算类型面', fqnOf('server-v2/feige-x/src/test/java/com/feige/v2/a/IT.java'), 'com.feige.v2.a.IT'],
        ['非 java 文件不算', fqnOf('server-v2/feige-x/pom.xml'), null],
    ];
    let red = 0;
    for (const [name, got, want] of cases) {
        const ok = JSON.stringify(got) === JSON.stringify(want);
        if (!ok) red++;
        process.stdout.write(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : `（得到 ${JSON.stringify(got)}，期望 ${JSON.stringify(want)}）`}\n`);
    }
    const mustMiss = cases.filter((c) => c[2] === null).length;
    process.stdout.write(`\n解析器自证 ${cases.length} 条，红 ${red} 条（其中 ${mustMiss} 条是"必须判缺"的有牙用例）\n`);

    // 端到端双对照：造一个真 git 仓，只 add 调用侧 ⇒ 必须判缺；补 add 定义 ⇒ 必须 0 缺失。
    const fx = mkdtempSync(join(tmpdir(), 'gate-committed-tree-'));
    try {
        const g = gitFactory(fx);
        const dir = 'server-v2/feige-x/src/main/java/com/feige/v2/a';
        const deep = 'server-v2/feige-x/src/main/java/com/feige/v2/b';
        g(['init', '-q', '.']);
        mkdirSync(join(fx, dir), { recursive: true });
        mkdirSync(join(fx, deep), { recursive: true });
        writeFileSync(join(fx, dir, 'Consumer.java'),
            'package com.feige.v2.a;\nimport com.feige.v2.b.Shared;\npublic class Consumer { Shared s; }\n');
        writeFileSync(join(fx, deep, 'Shared.java'), 'package com.feige.v2.b;\npublic class Shared {}\n');
        g(['add', `${dir}/Consumer.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'red: 只 add 调用侧']);
        const r1 = audit({ ref: 'HEAD', scopes: DEF_SCOPES, prefix: DEF_PREFIX }, g);
        const redOk = r1.misses.length === 1 && r1.misses[0].fqn === 'com.feige.v2.b.Shared';
        process.stdout.write(`${redOk ? 'PASS' : 'FAIL'} 端到端红对照：只 add 调用侧的那笔必须判缺 1 处（实得 ${r1.misses.length}）\n`);
        g(['add', `${deep}/Shared.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'green: 补上定义']);
        const r2 = audit({ ref: 'HEAD', scopes: DEF_SCOPES, prefix: DEF_PREFIX }, g);
        const greenOk = r2.misses.length === 0 && r2.resolved === 1;
        process.stdout.write(`${greenOk ? 'PASS' : 'FAIL'} 端到端绿对照：补 add 后必须 0 缺失且解析成功 1（实得 ${r2.misses.length}/${r2.resolved}）\n`);
        // S4 的牙要真的被自证触到：拿一个扫描面为空的 ref 去跑闸函数本身。
        // （`git grep <ref> -- 不存在的路径` 在这里是退出码 1 的正常空面，不是崩溃。）
        const rEmpty = audit({ ref: 'HEAD', scopes: ['no-such-dir'], prefix: DEF_PREFIX }, g);
        const emptyReason = unusableReason(rEmpty);
        const emptyOk = emptyReason !== null;
        process.stdout.write(`${emptyOk ? 'PASS' : 'FAIL'} 空转闸：扫描面为空时必须判"不可用"（实得 ${JSON.stringify(emptyReason)}）\n`);
        const healthyOk = unusableReason(r2) === null;
        process.stdout.write(`${healthyOk ? 'PASS' : 'FAIL'} 空转闸不但能吃：补 add 后的健康树必须不被误判为不可用\n`);
        const total = cases.length + 4;
        const fails = red + (redOk ? 0 : 1) + (greenOk ? 0 : 1) + (emptyOk ? 0 : 1) + (healthyOk ? 0 : 1);
        process.stdout.write(`\n自证分母 ${total} 条，红 ${fails} 条\n`);
        return fails === 0;
    } finally {
        rmSync(fx, { recursive: true, force: true });
    }
}

const argv = process.argv.slice(2);
if (argv.includes('--selftest') || argv.includes('--self-test')) process.exit(selftest() ? 0 : 1);

let opts;
try {
    opts = parseArgs(argv);
} catch (err) {
    process.stdout.write(`不可用：${err.message}\n`);
    process.exit(2);
}

const git = gitFactory(REPO);
let r;
try {
    r = audit(opts, git);
} catch (err) {
    process.stdout.write(`不可用：${err.message}\n`);
    process.exit(2);
}
const head = `被审树 ${opts.ref}｜跟踪文件 ${r.tracked}｜扫描面 .java ${r.javaFiles}｜链上类型 ${r.types}｜`
    + `本地 import 说明符 ${r.counted}（去重 ${r.specs}）｜解析成功 ${r.resolved}｜缺失 ${r.misses.length} 处\n`;
process.stdout.write(head);
const unusable = unusableReason(r);
if (unusable !== null) {
    process.stdout.write(`不可用：${unusable} —— 本次结论作废\n`);
    process.exit(2);
}
const groups = new Map();
for (const m of r.misses) groups.set(m.fqn, (groups.get(m.fqn) ?? 0) + 1);
if (opts.json) {
    process.stdout.write(JSON.stringify({ ref: opts.ref, ...r, distinct: [...groups.keys()].sort() }, null, 2) + '\n');
} else {
    for (const m of r.misses) process.stdout.write(`MISS ${m.file}:${m.line} → '${m.fqn}'（该类型不在这棵树上）\n`);
}
if (r.misses.length > 0) {
    process.stdout.write('--- 按类型去重（真正缺的定义）---\n');
    for (const [fqn, n] of [...groups].sort((a, b) => b[1] - a[1])) {
        process.stdout.write(`${String(n).padStart(6)} ${fqn}\n`);
    }
    const un = untrackedCandidates(git, r.misses);
    if (un === null) process.stdout.write('提示：读不到工作树未跟踪面，"本地为何全绿"要人工确认\n');
    else if (un.length) process.stdout.write(`工作树未跟踪同名候选 ${un.length} 个（未跟踪 ≠ 链上存在，这通常就是本地全绿的原因）：\n  ${un.slice(0, 20).join('\n  ')}\n`);
    else process.stdout.write('工作树未跟踪面里没有同名文件 ⇒ 不是"忘了 add"，是目标真不存在（改名/删没/需先生成）\n');
    process.stdout.write(`\n缺失 ${r.misses.length} 处：干净检出、CI 从零构建、单独 cherry-pick 都会在解析期崩\n`);
    process.exit(1);
}
process.stdout.write('通过：链上每个本地 import 都能在同一棵树上解析到定义\n');
process.exit(0);
