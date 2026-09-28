#!/usr/bin/env node
/**
 * 门禁运行时对账（L8 的第四轮复核产物，登记为 X-12 的那条红就是它要自动抓住的形状）。
 *
 * 要解决的缺陷族：**产物 A 引用产物 B 的东西，但没人核对 B 是否提供。**
 * 具体这一次：`ci-v2.yml` 的 `v2-purity` 作业只有 `checkout` + `setup-node`（不装依赖），
 * 却调用 `check-contract-sync.mjs` —— 后者要 `require('yaml')`。于是那一步在 CI 里必然非零退出，
 * 而在没装依赖的泳道树里也跑不动 ⇒ 一条"看起来存在"的门禁其实从来没执行过。
 *
 * 判据（全部要求可点名，判不了就报红，不按任何一种读法静默放行）：
 *  G1 被作业调用的 node 门禁若 import 了外部包，该作业必须先装依赖（`pnpm install` / `npm ci` / `yarn install`）。
 *  G2 `scripts/v2/` 下形如 `check-*` / `assert-*` / `verify-*` 的门禁必须被某个作业调用 —— 写了没人跑的门禁等于没有。
 *  G3 门禁（`check-*` / `assert-*` / `verify-*`）必须**解析** `--selftest`（只在文案里提到不算）；
 *     本仓历史 P0 来源是门禁自己的正则/解析腐烂，第二来源是空旗标造成的假绿。
 *     且该 `--selftest` 也要在 CI 里真的跑一次。
 *  G4 门禁 import 的内置模块一律要 `node:` 前缀：少了前缀的 `fs`/`path` 与同名 npm 包无法区分，
 *     那正是 G1 判据的盲区（本仓已有的门禁全部用 `node:`，这条只是把约定钉住）。
 *
 * 用法：node scripts/v2/check-gate-runtime.mjs [--json|--selftest]
 * 退出码：0 = 全部通过；1 = 有违规；2 = 输入读不到（区别于"读到了但没有违规"）。
 */
import { existsSync, readFileSync, readdirSync, mkdirSync, mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { join, dirname, relative, resolve, sep } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const WORKFLOW = '.github/workflows/ci-v2.yml';
const GATE_DIR = 'scripts/v2';
const INSTALL_STEPS = /\b(pnpm|npm|yarn)\s+(--\S+\s+)*(install|ci|frozen-lockfile)\b/;
const SELFTEST_FLAG = /--self(?:test|-test)\b/;
/** 只对这些前缀的文件施加"必须被调用 / 必须自证"的判据；其余（台本、一次性探针）不在此列。 */
const GATE_PATTERN = /^(check|assert|verify)-[a-z0-9-]*\.mjs$/;
// 覆盖面必须与 GATE_PATTERN 同宽：只要求 check-* 时，`assert-v2-only` 这种同样挂在 CI 里的
// 门禁没有自证也不会被点名 —— 本轮实测就是这样（它收到 --selftest 时只是把正常检查又跑一遍，
// 输出与不带参数逐字节相同），而台账 §20 恰好把它的 exit 0 记成了"自证通过"。
const SELFTEST_REQUIRED_PATTERN = /^(check|assert|verify)-[a-z0-9-]*\.mjs$/;
/**
 * CI 里刻意不跑的脚本，必须写明理由。缺了这张表，G2 会把"人工执行的台本"也判成孤儿门禁。
 * key = 相对仓库根的路径，value = 为什么它不需要作业调用。
 */
const MANUAL_ONLY_WITH_REASON = new Map([
    ['scripts/v2/verify-deploy.ps1', '部署机上的 PowerShell 台本（要 kubectl/docker 与目标集群凭据），CI runner 上没有这些环境'],
    ['scripts/v2/blue-green-deploy.ps1', '切换窗口的人工执行台本：真流量切换动作，绝不允许由 CI 自动触发'],
    ['scripts/v2/rollback-green.ps1', '回滚台本，同上'],
    ['scripts/v2/check-gate-runtime.mjs', '本文件此刻只在本机跑：它报出的 4 条红要先由 L1/L6 落地（X-12 给 v2-purity 装依赖、'
        + '三条门禁补真 --selftest（check-contract-sync / check-schema-catalog / assert-v2-only）、'
        + 'verify-import-parity 接线或删掉），接进 ci-v2.yml 的 v2-purity 后本条豁免应删除'],
]);
/** Node 内置模块名（不带 `node:` 前缀时无法与同名 npm 包区分，G4 用它点名）。 */
const BUILTIN_NAMES = new Set(['assert', 'async_hooks', 'buffer', 'child_process', 'crypto', 'constants',
    'dns', 'events', 'fs', 'http', 'http2', 'https', 'inspector', 'module', 'net', 'os', 'path',
    'perf_hooks', 'process', 'punycode', 'querystring', 'readline', 'repl', 'stream', 'string_decoder',
    'test', 'timers', 'tls', 'trace_events', 'tty', 'url', 'util', 'v8', 'vm', 'worker_threads', 'zlib']);

/**
 * 从工作流 YAML 里抽出"作业 → 步骤"。刻意不依赖 YAML 包 —— 这个门禁自己必须能在裸树跑，
 * 否则它就复现了自己要检的那个缺陷。做法是行级扫描 + 对形状不满意时点名（G1 的输入若解析不出，报红）。
 */
function parseJobs(text) {
    const lines = text.split(/\r?\n/);
    const jobs = new Map();
    let top = null;      // 当前顶层键；只有 jobs: 之下的二级键才是作业
    let job = null;
    let step = null;
    let inSteps = false;
    for (const raw of lines) {
        const line = raw.replace(/#(?![^'"]*').*$/, '');
        if (/^[a-zA-Z_][\w-]*:\s*$/.test(line)) {
            // 顶层键：jobs 之外的一切（name/on/permissions…）都不再属于作业
            top = line.trim().replace(/:$/, '');
            if (top !== 'jobs') { job = null; inSteps = false; }
            continue;
        }
        const jobMatch = /^ {2}([a-z0-9][\w-]*):\s*$/.exec(line);
        if (jobMatch && top === 'jobs') {
            job = { id: jobMatch[1], steps: [], line: lines.indexOf(raw) + 1 };
            jobs.set(job.id, job);
            inSteps = false;
            continue;
        }
        if (!job) continue;
        if (/^ {4}steps:\s*$/.test(line)) { inSteps = true; continue; }
        if (!inSteps) continue;
        if (/^ {6}-\s*$/.test(line) || /^ {6}-\s+\S/.test(line)) {
            step = { uses: null, run: null, start: lines.indexOf(raw) + 1 };
            job.steps.push(step);
            const inline = /^ {6}-\s*(.+)$/.exec(line);
            if (inline) {
                const kv = /^(\w[\w-]*):\s*(.*)$/.exec(inline[1].trim());
                if (kv) assign(step, kv[1], kv[2]);
            }
            continue;
        }
        const kv = /^ {8}(\w[\w-]*):\s*(.*)$/.exec(line);
        if (kv && step) assign(step, kv[1], kv[2]);
    }
    return jobs;
}

function assign(step, key, value) {
    if (key === 'uses') step.uses = stripQuote(value);
    else if (key === 'run') step.run = stripQuote(value);
}

const stripQuote = (value) => value.trim().replace(/^['"]|['"]$/g, '');

/** 一个 node 脚本 import 了哪些外部包（bare specifier，且不是内置模块）。 */
function externalImports(source, label) {
    const found = new Set();
    const legacyBuiltins = new Set();
    const patterns = [
        /\bimport\s+(?:[\w*{}\s,]+\s+from\s+)?['"]([^'"]+)['"]/g,
        /\bimport\(\s*['"]([^'"]+)['"]\s*\)/g,
        /\brequire\(\s*['"]([^'"]+)['"]\s*\)/g,
    ];
    for (const pattern of patterns) {
        for (const match of source.matchAll(pattern)) {
            const specifier = match[1];
            if (specifier.startsWith('.') || specifier.startsWith('/') || specifier.startsWith('file:')) continue;
            if (specifier.startsWith('node:')) continue;
            const bare = specifier.startsWith('@') ? specifier.split('/').slice(0, 2).join('/') : specifier.split('/')[0];
            if (BUILTIN_NAMES.has(bare)) {
                // 少前缀的内置名：既算 G4，也不能被当成"外部依赖"漏掉（这正是 G1 的盲区形状）
                legacyBuiltins.add(specifier);
                continue;
            }
            found.add(bare);
        }
    }
    if (/createRequire\s*\(/.test(source) && found.size === 0 && legacyBuiltins.size === 0
        && !/\bimport\s+[\w*{}\s,]*from\s+['"]node:module['"]/.test(source)) {
        console.log(`  · ${label}: 用了 createRequire 但没扫到外部包（可能由变量拼出来，此处不判）`);
    }
    return { external: [...found].sort(), legacyBuiltins: [...legacyBuiltins].sort() };
}

function analyze(repo = REPO) {
    const problems = [];
    const notes = [];
    const workflowPath = join(repo, WORKFLOW);
    if (!existsSync(workflowPath)) {
        return { problems: [`G0 输入缺失：读不到 ${WORKFLOW}（工作流被改名或删除，判据此刻在空转）`], notes, jobs: [], gates: [] };
    }
    const jobs = parseJobs(readFileSync(workflowPath, 'utf8'));
    if (jobs.size === 0) {
        return { problems: ['G0 输入解析出零个作业：解析器与工作流形状不匹配，不能当成"没有违规"'], notes, jobs: [], gates: [] };
    }

    const gateDir = join(repo, GATE_DIR);
    if (!existsSync(gateDir)) {
        return { problems: [`G0 输入缺失：目录 ${GATE_DIR} 不存在`], notes, jobs: [], gates: [] };
    }
    const gateFiles = readdirSync(gateDir).filter((name) => name.endsWith('.mjs')).sort();
    if (gateFiles.length === 0) {
        return { problems: [`G0 ${GATE_DIR} 下一个 .mjs 都没有：解析面空了，判据不成立`], notes, jobs: [], gates: [] };
    }

    // 每个作业是否装依赖、调用了哪些 node 脚本
    const invoked = new Map();
    for (const [id, job] of jobs) {
        const installs = job.steps.some((entry) => entry.run && INSTALL_STEPS.test(entry.run));
        const scripts = [];
        for (const entry of job.steps) {
            if (!entry.run) continue;
            for (const match of entry.run.matchAll(/node\s+(?:--\S+\s+)*(['"]?)([\w./-]+\.mjs)\1((?:\s+\S+)*)/g)) {
                scripts.push({ file: relative(repo, resolve(repo, match[2])).split(sep).join('/'), args: match[3] || '', step: entry.start });
            }
        }
        invoked.set(id, { installs, scripts });
        notes.push(`作业 ${id}: 装依赖=${installs} 调用 node 门禁 ${scripts.length} 次`);
    }

    // G1 / G4：被调用门禁的外部依赖，必须能在该作业里解析
    for (const [id, job] of invoked) {
        for (const call of job.scripts) {
            const abs = join(repo, call.file);
            if (!existsSync(abs)) {
                problems.push(`G1 ${id} 第 ${call.step} 步调用 ${call.file}，但仓库里没有这个文件`);
                continue;
            }
            const { external, legacyBuiltins } = externalImports(readFileSync(abs, 'utf8'), call.file);
            for (const name of legacyBuiltins) {
                problems.push(`G4 ${call.file}: import 了 '${name}'（无 node: 前缀，无法与同名 npm 包区分）`);
            }
            if (external.length > 0 && !job.installs) {
                problems.push(`G1 ${id} 作业不装依赖（没有 pnpm/npm/yarn install 步），却调用需要外部包 `
                    + `[${external.join(', ')}] 的 ${call.file}：该步在 CI 里必然非零退出`);
            }
        }
    }

    // G2：门禁不得成为孤儿；G3：check-* 必须自带 --selftest 且 CI 真的跑一次
    const allScripts = new Set([...invoked.values()].flatMap((job) => job.scripts.map((call) => call.file)));
    const selftestRuns = new Map([...invoked.values()].flatMap((job) => job.scripts
        .filter((call) => SELFTEST_FLAG.test(call.args))
        .map((call) => [call.file, true])));
    let gatesChecked = 0;
    for (const name of gateFiles) {
        const rel = `${GATE_DIR}/${name}`;
        if (!GATE_PATTERN.test(name)) continue;
        gatesChecked += 1;
        if (!allScripts.has(rel)) {
            if (MANUAL_ONLY_WITH_REASON.has(rel)) continue;
            problems.push(`G2 ${rel} 形似门禁，却没有任何 CI 作业调用它，也没写进 MANUAL_ONLY_WITH_REASON`);
        }
        const source = readFileSync(join(repo, rel), 'utf8');
        // "有没有自证"必须按**是否解析这个参数**判，不能按字符串里出现过 `--selftest` 判：
        // 本轮实测 `assert-v2-only.mjs` 全文只有一处 `--selftest`，那是它豁免清单里描述**别的脚本**
        // 夹具的文案。按旧写法会被判成"有自证但 CI 没跑"，而真跑 `--selftest` 时它只是把正常检查
        // 又跑一遍（输出逐字节相同、exit 0）—— 空旗标假绿，正是本门禁要防的形状。
        const hasSelftest = /(?:process\.argv|\bargv\b|\bargs\b|\bflags\b|\boptions\b)[\s\S]{0,160}--self(?:test|-test)\b/.test(source);
        if (SELFTEST_REQUIRED_PATTERN.test(name)) {
            if (!hasSelftest) problems.push(`G3 ${rel} 是门禁（check/assert/verify 前缀）却没有真的 --selftest：它不解析这个参数，带上等于不带（本仓历史 P0：门禁自己的解析腐烂 + 空旗标假绿）`);
            else if (!selftestRuns.has(rel)) problems.push(`G3 ${rel} 有 --selftest，但没有任何 CI 作业跑它`);
        }
    }
    // 过期豁免要能报红：MANUAL_ONLY_WITH_REASON 里的名字若其实被 CI 调用了，就该删掉
    for (const [declared] of MANUAL_ONLY_WITH_REASON) {
        if (allScripts.has(declared)) problems.push(`G2 ${declared} 已在 CI 里被调用，MANUAL_ONLY_WITH_REASON 的豁免该删掉`);
    }

    return { problems, notes, jobs: [...jobs.keys()], gatesChecked, gateFiles,
        invokedCount: [...invoked.values()].reduce((sum, job) => sum + job.scripts.length, 0) };
}

function render(report) {
    const out = [];
    for (const note of report.notes) out.push(`  · ${note}`);
    out.push(`门禁文件 ${report.gateFiles ? report.gateFiles.length : 0} 个 / 施加门禁判据 ${report.gatesChecked} 个 / CI 调用 node 脚本 ${report.invokedCount} 次`);
    for (const problem of report.problems) out.push(`  ✗ ${problem}`);
    out.push(report.problems.length === 0
        ? '[check-gate-runtime] 通过：CI 作业提供的运行时，覆盖得住它调用的每一条门禁'
        : `[check-gate-runtime] 失败：${report.problems.length} 项`);
    return out.join('\n');
}

// ==================== 自证：坏样本必须被检出 ====================

const GOOD_WORKFLOW = [
    'name: CI',
    // on: 之下的触发器与 jobs: 之下的作业在缩进上完全同形（都是两格 + 冒号）。
    // 夹具必须带上它们：早先的解析器把 push/pull_request/workflow_dispatch 当成作业，
    // 真仓分母因此从 5 变 8，而所有自证用例都照样绿 —— 夹具里没有 on: 就是这个盲区存在的原因。
    'on:',
    '  push:',
    '    branches: [ main ]',
    '  pull_request:',
    '  workflow_dispatch:',
    'jobs:',
    '  purity:',
    '    runs-on: ubuntu-latest',
    '    steps:',
    '      - uses: actions/checkout@v4',
    '      - name: gate',
    '        run: node scripts/v2/check-alpha.mjs',
    '      - name: gate selftest',
    '        run: node scripts/v2/check-alpha.mjs --selftest',
    '  frontend:',
    '    runs-on: ubuntu-latest',
    '    steps:',
    '      - run: pnpm install --frozen-lockfile',
    '      - name: needs deps',
    '        run: node scripts/v2/check-beta.mjs',
    '      - run: node scripts/v2/check-beta.mjs --selftest',
].join('\n');
const GOOD_ALPHA = "import { readFileSync } from 'node:fs';\nif (process.argv.includes('--selftest')) process.exit(0);\nconsole.log(readFileSync);\n";
const GOOD_BETA = "import { createRequire } from 'node:module';\nconst require = createRequire('/x/package.json');\nif (process.argv.includes('--selftest')) process.exit(0);\nconsole.log(require('yaml'));\n";

function build(root, workflow, alpha, beta) {
    const put = (rel, content) => {
        const path = join(root, rel);
        mkdirSync(dirname(path), { recursive: true });
        writeFileSync(path, content, { encoding: 'utf8', mode: 0o600 });
    };
    put('.github/workflows/ci-v2.yml', workflow);
    put('scripts/v2/check-alpha.mjs', alpha);
    put('scripts/v2/check-beta.mjs', beta);
}

function selftest() {
    const root = mkdtempSync(join(tmpdir(), 'gate-runtime-'));
    const readTree = () => [WORKFLOW, 'scripts/v2/check-alpha.mjs', 'scripts/v2/check-beta.mjs']
        .map((rel) => {
            const abs = join(root, rel);
            return existsSync(abs) ? readFileSync(abs, 'utf8') : '<缺席>';
        })
        .join('\u0000');
    const run = (label, expected, mutate) => {
        build(root, GOOD_WORKFLOW, GOOD_ALPHA, GOOD_BETA);
        // 变异必须发生在"铺好干净夹具之后"——早先我把 build 写在 run 之前，
        // run 里再 build 一次就把变异冲掉了，于是一条坏样本"未被检出"（自检当场报红，没蒙过去）。
        const before = readTree();
        if (mutate) mutate(root);
        // 变异没落到任何文件上 = 这条坏样本根本没测到（replace 静默不命中是本仓的老坑：
        // 夹具是 join('\n') 出来的，末行没有行尾换行，拿 '\n' 结尾的串去删它就不会命中）。
        if (mutate && before === readTree()) {
            throw new Error(`自证失败：${label} 的变异没有改变任何文件 ⇒ 这条坏样本等于没测`);
        }
        const report = analyze(root);
        if (expected === null) {
            if (report.problems.length !== 0) {
                throw new Error(`自证失败：${label} 应全通过，实际：${report.problems.join(' | ')}`);
            }
        } else {
            const hit = report.problems.find((problem) => expected.test(problem));
            if (!hit) throw new Error(`自证失败：${label} 未被检出。实际：${report.problems.join(' | ') || '（无）'}`);
        }
        console.log(`自证通过: ${label}`);
    };

    run('好样本：装依赖的作业可以调用需要外部包的门禁，不装的只能调用只 import node:* 的', null);

    // 同一条门禁、换个作业调用就换了性质 ⇒ 判据挂在"作业提供的运行时"上，不是挂在脚本上
    const needsButNoInstall = () => GOOD_WORKFLOW
        .replace('run: node scripts/v2/check-alpha.mjs --selftest', 'run: node scripts/v2/check-beta.mjs --selftest')
        .replace('run: node scripts/v2/check-alpha.mjs', 'run: node scripts/v2/check-beta.mjs');
    run('G1 不装依赖的作业调用了 require(yaml) 的门禁（X-12 的形状）', /G1 purity 作业不装依赖/,
        (root) => writeFileSync(join(root, WORKFLOW), needsButNoInstall()));

    // 负对照（挂在变异样本上，而不是另铺一份夹具）：红点必须精确到"不装依赖的那个作业"，
    // 不许把装了依赖的 frontend 一起牵连进来 —— 牵连了就是判据在按脚本而不是按作业判。
    build(root, needsButNoInstall(), GOOD_ALPHA, GOOD_BETA);
    const specificity = analyze(root);
    if (!specificity.problems.some((problem) => /G1 purity 作业不装依赖/.test(problem))) {
        throw new Error(`自证失败：变异样本里 purity 没有报红：${specificity.problems.join(' | ') || '（无）'}`);
    }
    if (specificity.problems.some((problem) => /G1 frontend 作业不装依赖/.test(problem))) {
        throw new Error(`自证失败：装了依赖的 frontend 被牵连判红 ⇒ 判据没有挂在作业上：${specificity.problems.join(' | ')}`);
    }
    console.log('自证通过: 负对照 —— 红点只落在不装依赖的作业上，装了依赖的作业不被牵连');

    run('G1 作业调用的脚本在仓库里不存在 ⇒ 必须点名到具体那一步',
        /G1 purity 第 \d+ 步调用 scripts\/v2\/check-alpha\.mjs，但仓库里没有这个文件/,
        (root) => rmSync(join(root, 'scripts/v2/check-alpha.mjs')));

    run('G4 少了 node: 前缀的内置 import 必须点名（它是 G1 的盲区形状）',
        /G4 .*check-alpha\.mjs: import 了 'fs'/,
        (root) => writeFileSync(join(root, 'scripts/v2/check-alpha.mjs'), GOOD_ALPHA.replace('node:fs', 'fs')));

    run('G3 门禁完全没有 --selftest ⇒ 必须红',
        /G3 .*check-beta\.mjs 是门禁.*却没有真的 --selftest/,
        (root) => writeFileSync(join(root, 'scripts/v2/check-beta.mjs'), GOOD_BETA.replace('--selftest', '--nope')));

    run('G3 只在文案里提到 --selftest（不解析参数）⇒ 判"没有真自证"，不能判"有但没跑"',
        /G3 .*check-beta\.mjs 是门禁.*却没有真的 --selftest/,
        // 把"解析参数"那一行换成一条**提到** --selftest 的文案：按旧的字符串读法这条夹具
        // 会被判成"有自证"，而真进程里它带上该参数什么也不会发生（assert-v2-only 实测形状）。
        (root) => writeFileSync(join(root, 'scripts/v2/check-beta.mjs'), GOOD_BETA.replace(
            "if (process.argv.includes('--selftest')) process.exit(0);",
            "const reason = 'Task 99 预演脚本的 --selftest 坏样本夹具';")));

    run('G3 有 --selftest 但 CI 不跑它 ⇒ 必须红（写了没人跑等于没有）',
        /G3 .*check-beta\.mjs 有 --selftest，但没有任何 CI 作业跑它/,
        // 夹具是 join('\n') 出来的，最后一行**没有**行尾换行 —— 拿 '\n' 结尾的串去 replace
        // 会静默不命中，变异等于没做（表现为"坏样本未被检出"）。删整行要连同它前面的换行。
        (root) => writeFileSync(join(root, WORKFLOW),
            GOOD_WORKFLOW.replace('\n      - run: node scripts/v2/check-beta.mjs --selftest', '')));

    // 注意 purity 作业对 alpha 有**两次**调用（本体 + --selftest），只删一条不构成孤儿；
    // 这里直接拿掉整个 purity 作业，让 alpha 成为真正没人调用的门禁。
    run('G2 形似门禁却没人调用、也没写豁免理由 ⇒ 必须红',
        /G2 scripts\/v2\/check-alpha\.mjs 形似门禁/,
        (root) => writeFileSync(join(root, WORKFLOW),
            ['name: CI', 'jobs:', GOOD_WORKFLOW.slice(GOOD_WORKFLOW.indexOf('  frontend:'))].join('\n')));

    const nobodyRunsGates = [
        'name: CI',
        'on:',
        '  push:',
        '    branches: [ main ]',
        'jobs:',
        '  empty:',
        '    runs-on: ubuntu-latest',
        '    steps:',
        '      - uses: actions/checkout@v4',
        '      - run: echo "这个作业一条门禁都不跑"',
        '  also_empty:',
        '    runs-on: ubuntu-latest',
        '    steps: []',
    ].join('\n');
    run('G2 所有作业都不调用任何门禁 ⇒ 必须整片点名（不能报"没有违规"）',
        /G2 scripts\/v2\/check-(alpha|beta)\.mjs 形似门禁/,
        (root) => writeFileSync(join(root, WORKFLOW), nobodyRunsGates));

    run('G0 工作流里没有 jobs: ⇒ 判"解析出零个作业"，不能当成"没有违规"',
        /G0 输入解析出零个作业/,
        (root) => writeFileSync(join(root, WORKFLOW), ['name: CI', 'on: [push]', 'permissions:', '  contents: read'].join('\n')));

    run('G0 工作流文件消失 ⇒ 判输入缺失，而不是静默通过', /G0 输入缺失/,
        (root) => rmSync(join(root, WORKFLOW)));

    // 分母自检：不是"坏样本被检出"，而是"解析出来的作业集合本身可信"。
    // 早先版本把 on: 下的 push/pull_request/workflow_dispatch 当成作业（真仓 8 vs 实际 5），
    // 所有"坏样本必须检出"的用例都照样绿 —— 那类 bug 只能靠钉住解析结果来防。
    const ids = [...parseJobs(GOOD_WORKFLOW).keys()].join(',');
    if (ids !== 'purity,frontend') {
        throw new Error(`自证失败：解析器从带 on: 的夹具里认出的作业是 [${ids}]，期望 [purity,frontend]`
            + ' ⇒ 触发器被当成作业（分母被抬高，G1/G2 的覆盖面随之失真）');
    }
    console.log(`自证通过: 解析器不把 on: 的触发器当成作业（作业 = ${ids}）`);

    const real = analyze(REPO);
    if (real.jobs.length < 3) throw new Error(`自证失败：真仓只解析出 ${real.jobs.length} 个作业 ⇒ 解析器已与现实脱钩`);
    if (real.gatesChecked < 4) throw new Error(`自证失败：真仓只对 ${real.gatesChecked} 个门禁施加判据（下限 4）⇒ 扫描面空转`);
    if (real.invokedCount < 5) throw new Error(`自证失败：真仓只解析出 ${real.invokedCount} 次 CI 调用 ⇒ 分母不成立`);
    console.log(`自证通过: 真仓解析 ${real.jobs.length} 个作业 / 施加判据的门禁 ${real.gatesChecked} 个 / CI 调用 ${real.invokedCount} 次`);

    rmSync(root, { recursive: true, force: true });
    return 0;
}

if (process.argv.includes('--selftest')) {
    try {
        process.exit(selftest());
    } catch (failure) {
        console.error(String(failure.message));
        process.exit(1);
    }
}

let report;
try {
    report = analyze();
} catch (failure) {
    console.error(`[check-gate-runtime] 异常：${failure.message}`);
    process.exit(2);
}
process.stdout.write(process.argv.includes('--json') ? `${JSON.stringify(report, null, 2)}\n` : `${render(report)}\n`);
process.exit(report.problems.length === 0 ? 0 : 1);
