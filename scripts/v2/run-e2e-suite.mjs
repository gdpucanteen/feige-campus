#!/usr/bin/env node
/**
 * V2 集成/E2E 门禁执行器（W8）。存在的唯一理由：**把"SKIP 被读成 PASS"这条路堵死**。
 *
 * 背景（本轮实测）：
 *   - 台架用 `@Testcontainers(disabledWithoutDocker = true)`，docker 守护进程没起时
 *     整套 E2E 会**全部跳过**，而 `mvn` 照样打 BUILD SUCCESS；
 *   - `-Dtest=<模式>` 打错字或类名改了名，surefire 默认"没匹配到也算通过"；
 *   - `@Disabled` 的 P0 卡片也计入 skipped，混在噪声里没人数。
 * 所以本执行器不解析 Maven 的中文日志（本机 GBK 会把断言消息烧成乱码），
 * 而是解析 surefire 的 XML 报告，并且要求报告是**本轮新写的**。
 *
 * 用法：
 *   node scripts/v2/run-e2e-suite.mjs                                  # 判据=W8 拥有清单，执行面另含目录里别人的类
 *   node scripts/v2/run-e2e-suite.mjs --class=V2MoneyE2EIT              # 只跑一个类（判据面=执行面=这一个）
 *   node scripts/v2/run-e2e-suite.mjs --load-report=audit-evidence/w8/v2-load-report.json
 *   node scripts/v2/run-e2e-suite.mjs --expected-skips=1 --skip-reason="台账里那张卡片的编号"
 *   node scripts/v2/run-e2e-suite.mjs --recount-only --reports=<某个 worktree>/server-v2/feige-bootstrap/target/surefire-reports \
 *       --expected-skips=2      # 不跑 docker、不跑 mvn：只对**已有报告**重算判据面（文档里的读数要能被别人复算时用这条）
 *
 * 退出码：0=按判据通过；1=有用例失败/数量不符/skipped 未被显式申报；2=环境不满足。
 */
import { spawnSync } from 'node:child_process';
import { existsSync, readFileSync, readdirSync, rmSync, statSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const MODULE = join(REPO, 'server-v2');
const TEST_ROOT = join(MODULE, 'feige-bootstrap', 'src', 'test', 'java');
const REPORTS = join(MODULE, 'feige-bootstrap', 'target', 'surefire-reports');
/** W8 的三个用例目录：默认**执行面**从这里现扫（新类不会消失），**判据面**见下面 W8_OWNED。 */
const W8_DIRS = ['com/feige/v2/bootstrap/e2e', 'com/feige/v2/bootstrap/load', 'com/feige/v2/bootstrap/security'];

/**
 * W8 **拥有**的判据类（台账 §37 / §39 / §48 / §51 逐条点名的就是这些）。
 * 为什么判据面是这份字面清单，而不是"扫目录扫到什么算什么"：别人正往同一批目录里加自己的 IT
 * （2026-09-21 实测：W1 把 V2AdminAccountActionsE2EIT、V2AdminExportE2EIT 提进了 e2e/）。
 * 扫目录当判据面会同时造成两件错事——① 他们的红变成我的门禁红，归因落到我头上；
 * ② 文档里那句"N 类 / M 例"和命令输出再也对不上（分母被别人悄悄加了）。
 * 执行面**仍然扫全目录**：新类出现在我目录里不会从我眼皮底下消失，只是它单独点名、不进我的合计。
 */
const W8_OWNED = [
    'com.feige.v2.bootstrap.e2e.V2ContentSocialE2EIT',
    'com.feige.v2.bootstrap.e2e.V2EventBackedE2EIT',
    'com.feige.v2.bootstrap.e2e.V2IdentityE2EIT',
    'com.feige.v2.bootstrap.e2e.V2MoneyE2EIT',
    'com.feige.v2.bootstrap.e2e.V2VerifiedAuthorE2EIT',
    'com.feige.v2.bootstrap.load.V2ConcurrencyGuardIT',
    'com.feige.v2.bootstrap.load.V2PerformanceBaselineIT',
    'com.feige.v2.bootstrap.security.V2RateLimitE2EIT',
    'com.feige.v2.bootstrap.security.V2SecurityE2EIT',
];

const argv = process.argv.slice(2);
const opt = (name, dflt) => {
    const hit = argv.find(a => a.startsWith(`--${name}=`));
    return hit ? hit.slice(name.length + 3) : dflt;
};

const RED = s => `\x1b[31m${s}\x1b[0m`, GRN = s => `\x1b[32m${s}\x1b[0m`, YLW = s => `\x1b[33m${s}\x1b[0m`;
// 必须在下面任何调用之前定义：这里曾是 `const fail = …` 声明在使用之后，
// 于是"作用域为空"这条本该报 2 的守卫自己抛 ReferenceError（TDZ）—— 实测确认过。
function fail(code, msg) { console.error(RED(`\n[run-e2e-suite] ${msg}`)); process.exit(code); }

/**
 * 作用域分成两层，别把它们混回一坨：
 *   判据面 JUDGED —— W8_OWNED（或 --class 给的那些）：进合计、进 skipped 申报核对、缺报告即 fail。
 *   执行面 RUN_SCOPE —— 判据面 ∪ 三个目录现扫到的每个 *IT：只保证"跑了并被点名打印"，
 *                       别人提进我目录的类红了我照样看得见，但不记到我账上。
 * 为什么不用通配符：本工程每个 IT 的包名都含 `.v2.`，`-Dtest=V2*IT` 这类写法可能宽松命中
 * 别人的类，判据面会被悄悄放大、报出来的红也分不清是谁的。
 * 两层数字因此天然不是同一个量：判据合计只统计 W8_OWNED，执行面 ≥ 判据面
 * （2026-09-21 一次读数：判据 9 类 49 例、执行面 11 类 55 例，差的 2 类 6 例是别人提进我目录的 IT；
 * 这类"带日期的读数"会过期，过期了也只是注释不新鲜，不影响判据）。
 * 出处更正（本轮现扫对过）：那条"要 8 个类跑了 117 个"是**台账 §37（W8 自己）** 的读数，
 *   不是 §38（W1）——§38 通篇没有这个数（§39 第 6 行那句"从 W1 接过来"记反了，见 §56.3）。
 *   117 与上面那次为什么不同**没查清**，但拆成两层后判据面是字面清单、扫目录撑不大它，
 *   所以这条分歧不再影响门禁归属，只留一个"自己欠自己一个复现"的尾巴。
 * 因此"限得住"不能靠相信命令行：下面既查"每个判据类都要有报告"，也把非我拥有的/多出来的报告点名。
 */
function scanClasses(dir) {
    const out = [];
    const walk = (abs, pkg) => {
        if (!existsSync(abs)) return;
        for (const ent of readdirSync(abs, { withFileTypes: true })) {
            const p = join(abs, ent.name);
            if (ent.isDirectory()) walk(p, pkg ? `${pkg}.${ent.name}` : ent.name);
            else if (/IT\.java$/.test(ent.name)) out.push(`${pkg}.${ent.name.replace(/\.java$/, '')}`);
        }
    };
    walk(join(TEST_ROOT, dir), dir.split('/').join('.'));
    return out;
}
const CLASS_OPT = opt('class', null);
if (CLASS_OPT !== null && !CLASS_OPT.trim()) {
    fail(2, '--class= 给了空值。这时若退回默认作用域，等于把"我只判 1 个类"悄悄换成"判 W8 全目录"——'
        + '要么给出类名，要么别带 --class。');
}
const SCANNED = W8_DIRS.flatMap(scanClasses);
const CLASS_LIST = CLASS_OPT ? CLASS_OPT.split(',').map(s => s.trim()).filter(Boolean) : null;
// 判据面（进合计、查缺失）：--class 指定的就是它；默认用上面那份 W8 拥有清单，而不是"扫到什么算什么"。
const JUDGED = (CLASS_LIST ?? W8_OWNED).slice().sort();
// 执行面：--class 时只跑那些；默认把"我拥有的"和"目录里现扫到的"并起来——
// 别人新加进我目录的类**照样跑、照样打印**，只是红归他们，不混进我的合计。
const RUN_SCOPE = (CLASS_LIST ?? [...new Set([...W8_OWNED, ...SCANNED])]).sort();
if (!JUDGED.length) fail(2, '作用域为空：--class 给了空值，或 W8 拥有清单为空');
if (!RUN_SCOPE.length) fail(2, '执行面为空：W8 目录下没有 *IT.java，且拥有清单里一个类都没扫到');
const SUITE = RUN_SCOPE.join(',');
const EXPECTED_SKIPS = Number(opt('expected-skips', '0'));
if (!Number.isInteger(EXPECTED_SKIPS) || EXPECTED_SKIPS < 0) {
    fail(2, `--expected-skips 要是一个非负整数，实收 "${opt('expected-skips', '')}"`);
}
const SKIP_REASON = opt('skip-reason', '');
const LOAD_REPORT = opt('load-report', '');
// --recount-only：只读已有报告重算判据面。它存在的理由不是省事，是**让文档里的读数能被别人复算**——
// 文档抄一个只有某个人在某个临时脚本里算过的数，等于没抄。
const RECOUNT = argv.includes('--recount-only');
const REPORTS_DIR = opt('reports', null) ? resolve(REPO, opt('reports', null)) : REPORTS;
if (RECOUNT && !opt('reports', null)) {
    fail(2, '--recount-only 必须配 --reports=<目录>：不给目录就会退回主工作树的 target/，'
        + '那里可能是三天前的残留，而输出看起来和刚跑完一模一样。');
}
if (!RECOUNT && opt('reports', null)) {
    fail(2, '--reports= 只与 --recount-only 同时有效：真跑一轮时报告目录是 '
        + 'feige-bootstrap/target/surefire-reports，本脚本会**先删掉它**再让 mvn 重写。'
        + '指着一个别的目录跑真套件，等于授权删别人的读数。');
}

/**
 * Windows 上 mvn 是 `mvn.cmd`，而 Node ≥18.20 不允许不经 shell 直接 spawn .cmd
 * （CVE-2024-27980 之后是 EINVAL），实测报 `spawnSync mvn ENOENT`。
 * 走 `cmd.exe /d /s /c mvn …` 而不是 `shell:true`：argv 逐项交给 cmd，
 * `-Dtest=V2*IT` 里的 `*` 不会被展开（cmd 不做 glob），而 shell:true 会把整串拼起来重新解析。
 */
/** 调用方一律不写 `-o`：离线模式在这里集中加上（本机无外网，非离线会卡在拉仓库索引上）。 */
function mvnExec(args_) {
    const full = ['-o', ...args_];
    if (process.platform === 'win32') {
        return spawnSync(process.env.ComSpec || 'cmd.exe', ['/d', '/s', '/c', 'mvn', ...full],
            { cwd: MODULE, encoding: 'utf8', maxBuffer: 128 * 1024 * 1024 });
    }
    return spawnSync('mvn', full, { cwd: MODULE, encoding: 'utf8', maxBuffer: 128 * 1024 * 1024 });
}

function mvn(args_, { stream = true } = {}) {
    const r = mvnExec(args_);
    if (r.error) fail(2, `起不了 mvn：${r.error.message}（PATH 里没有 maven？或本机要求先装 JDK 21）`);
    if (stream && r.stdout) process.stdout.write(r.stdout);
    if (r.status !== 0 && r.stderr) process.stdout.write(r.stderr);
    return { code: r.status, out: (r.stdout || '') + (r.stderr || '') };
}

let startedAt = 0;
let run = { code: 0, out: '' };
if (!RECOUNT) {
// ── 1. 环境前置：docker 不可用就直接判 2，绝不给"全部跳过然后绿"的机会
console.log('[run-e2e-suite] 判据：docker 可用 · 报告是本轮新写的 · failures=0 · errors=0 · skipped 已显式申报');
const dk = spawnSync('docker', ['version', '--format', '{{.Server.Version}}'], { encoding: 'utf8' });
if (dk.error) fail(2, `docker CLI 不可用：${dk.error.message}`);
if (dk.status !== 0) fail(2, `docker 守护进程没起（Testcontainers 会把整套 E2E 全跳过，而 mvn 仍打 BUILD SUCCESS）。原始错误：${(dk.stderr || '').trim().slice(0, 200)}`);
console.log(`  ✓ docker ${dk.stdout.trim()} 可用`);

// ── 2. 清掉上一轮的报告，否则"本轮 0 例"会被旧文件读成通过
if (existsSync(REPORTS_DIR)) rmSync(REPORTS_DIR, { recursive: true, force: true });
// 负载报告同理：V2LoadHarness#appendToReport 是**追加**语义（同一次 JVM 里逐场景累加），
// 而 --load-report 指向的是仓库里被跟踪的证据文件。不清就会把两轮 7+7 行混进同一个 JSON，
// recordedAt 只反映最后一轮，文档表格与文件逐格对不上——一种很安静的假证据。
if (LOAD_REPORT) {
    const target = resolve(REPO, LOAD_REPORT);
    if (existsSync(target)) {
        rmSync(target);
        console.log(`[run-e2e-suite] 已清空上一轮的负载报告（追加语义会让两轮数字混在一起）：${LOAD_REPORT}`);
    }
}
startedAt = Date.now() - 1000;   // 留 1s 余量，避免文件系统时间粒度导致的自证失败

// ── 3. 上游构件必须先钉住：~/.m2 被全体并行会话共用，别人 install 一次就可能报
//        NoClassDefFoundError（实测 com/feige/v2/platform/port/RateLimitDecision）。
//        跳过上游测试编译是因为 HEAD 的在制品测试可能红（别人的文件，不在本门禁的判据范围内）。
console.log('\n[1/3] install 上游主构件（-Dmaven.test.skip=true：不编译上游测试源码）');
const install = mvn(['install', '-Dmaven.test.skip=true', '-pl', 'feige-bootstrap', '-am', '-q']);
if (install.code !== 0) fail(1, '上游构件构建失败——先看上面 Maven 的报错，别去改判据');

// ── 4. 跑用例
console.log(`\n[2/3] mvn -o -Pintegration test -pl feige-bootstrap -Dtest=${SUITE}`);
const itArgs = ['-Pintegration', 'test', '-pl', 'feige-bootstrap',
    `-Dtest=${SUITE}`, '-Dsurefire.failIfNoSpecifiedTests=false', '-DfailIfNoTests=false'];
if (LOAD_REPORT) itArgs.push(`-Dv2.load.report=${resolve(REPO, LOAD_REPORT)}`);
run = mvn(itArgs, { stream: false });
// Maven 的中文输出在本机是 GBK，这里只取 ASCII 骨架，不拿它做判据
const tail = run.out.split('\n').filter(l => /\b(Tests run|BUILD|ERROR)\b/.test(l)).slice(-12).join('\n');
console.log(tail);
}   // !RECOUNT —— 上面四步是真的跑；--recount-only 时整段跳过

// ── 5. 判据全看 XML 报告
console.log(RECOUNT ? '\n[3/3] 解析 surefire XML 报告（重算模式没有 [1/3] 与 [2/3]：什么都没构建）'
    : '\n[3/3] 解析 surefire XML 报告');
if (!existsSync(REPORTS_DIR)) fail(1, RECOUNT
    ? `--reports 指的目录不存在：${REPORTS_DIR}`
    : `没有生成 ${REPORTS_DIR}：用例压根没跑（-Dtest=${SUITE} 打错了，还是构建阶段就失败了？）`);
const files = readdirSync(REPORTS_DIR).filter(f => f.startsWith('TEST-') && f.endsWith('.xml'));
if (!files.length) fail(1, `surefire-reports 里没有 TEST-*.xml：本轮一条用例都没执行。BUILD 是否 SUCCESS 见上方 Maven 输出：\n${run.out.slice(-800)}`);

if (RECOUNT) {
    const newest = Math.max(...files.map(f => statSync(join(REPORTS_DIR, f)).mtimeMs));
    console.log(YLW(`[run-e2e-suite] 本轮没有跑任何东西：以下读数来自\n  ${REPORTS_DIR}`
        + `\n  最新一份报告写于 ${new Date(newest).toISOString()}——重算出来的数必须带这个时间才讲得清是哪一轮`));
} else {
    const stale = files.filter(f => statSync(join(REPORTS_DIR, f)).mtimeMs < startedAt);
    if (stale.length) fail(1, `报告里有 ${stale.length} 份早于本轮开始时间（说明读到的是上一轮残留）：${stale.join(', ')}`);
}

const classes = files.map(f => {
    const xml = readFileSync(join(REPORTS_DIR, f), 'utf8');
    const head = xml.match(/<testsuite\b[^>]*>/)?.[0] || '';
    const num = attr => Number((head.match(new RegExp(`${attr}="(\\d+)"`)) || [0, '0'])[1]);
    const name = (head.match(/\bname="([^"]+)"/) || [0, f])[1];
    return {
        name, file: f,
        tests: num('tests'), failures: num('failures'), errors: num('errors'),
        skipped: num('skipped'), time: (head.match(/time="([\d.]+)"/) || [0, '0'])[1],
        disabled: (xml.match(/<skipped\b/g) || []).length,
    };
});

const matches = (list, c) => list.some(e => c.name === e || c.name.endsWith('.' + e));
const mine = classes.filter(c => matches(JUDGED, c));
// 别人提进我目录的 IT：跑、打印、单独归因，就是**不进我的合计**（判据与归因都不替他们背）。
const others = classes.filter(c => !matches(JUDGED, c) && matches(RUN_SCOPE, c))
    .sort((a, b) => a.name.localeCompare(b.name));
const extras = classes.filter(c => !matches(JUDGED, c) && !matches(RUN_SCOPE, c))
    .sort((a, b) => a.name.localeCompare(b.name));
const sum = k => mine.reduce((a, c) => a + c[k], 0);
for (const c of mine.sort((a, b) => b.tests - a.tests)) {
    const mark = c.failures + c.errors > 0 ? RED('✗') : c.skipped > 0 ? YLW('▶') : GRN('✓');
    console.log(`  ${mark} ${c.name}  tests=${c.tests} failures=${c.failures} errors=${c.errors} skipped=${c.skipped} (${c.time}s)`);
}
const totals = { tests: sum('tests'), failures: sum('failures'), errors: sum('errors'), skipped: sum('skipped') };
console.log(`\n  W8 判据合计：tests=${totals.tests} failures=${totals.failures} errors=${totals.errors} skipped=${totals.skipped}`);

// skipped 有两个来源：testsuite 头上的 `skipped="N"` 属性（判据读的就是它）与逐条 `<skipped/>` 子元素。
// 只信属性、不比对子元素，等于把"跳了几条"这个数外包给 surefire 某个版本的写法——
// 一旦某版本不写这个属性（或写成 `-1`/省略），头属性会读成 0，而申报值 0 照样放行：
// 那是"整类 @Disabled 却没人发现"的静默通道。两个来源对不上就红，别让它替我们涂绿。
const drift = mine.filter(c => c.skipped !== c.disabled);
if (drift.length) {
    fail(1, `skipped 的两个来源对不上（头属性 vs 逐条 <skipped/> 子元素）——判据不再可信：\n  `
        + drift.map(c => `${c.name}: skipped=${c.skipped} 子元素=${c.disabled}`).join('\n  ')
        + `\n  要么这份报告的格式变了（去对 surefire 版本），要么这条判据的读法要改；两者都不该由绿灯盖住。`);
}
const otherDrift = [...others, ...extras].filter(c => c.skipped !== c.disabled);
if (otherDrift.length) {
    console.log(YLW(`  · 非我判据面的报告里也有 ${otherDrift.length} 份两个来源不一致（不记我账，但同一批 surefire 产物，值得他们看一眼）：`
        + otherDrift.map(c => `\n      ${c.name}: skipped=${c.skipped} 子元素=${c.disabled}`).join('')));
}
console.log(`  ✓ skipped 自证：判据面 ${mine.length} 份报告的头属性与逐条 <skipped/> 子元素逐份相等（合计 ${totals.skipped}）`);

// 作用域自证：判据名单里每一个类都要有报告。少一个类不是"少跑一个"，而是这个类的判据
// 从此不再被执行——类被改名、被误删、被 @Disabled 到整类，都会从这里露出来。
const absent = JUDGED.filter(e => !classes.some(c => c.name === e || c.name.endsWith('.' + e)));
if (absent.length) fail(1, `判据面里有 ${absent.length} 个类没有产生报告（改名/删类/编译被跳过？）：\n  ${absent.join('\n  ')}`);
console.log(`  ✓ 作用域自证：判据 ${JUDGED.length} 个类（本轮执行面 ${RUN_SCOPE.length} 个）全部有报告`);
// 执行面里"扫到了却没报告"的类：不归本门禁判（归属在他们那边），但也不许静默消失——
// 别人提进我目录的类被改名、被 exclude、被整类注释掉时，只有这一行会说出来。
const ranNoReport = RUN_SCOPE.filter(e => !classes.some(c => c.name === e || c.name.endsWith('.' + e)));
if (ranNoReport.length) {
    console.log(YLW(`  · 执行面里有 ${ranNoReport.length} 个类没产生报告（不记我账、也不替他们遮）：\n      `
        + ranNoReport.join('\n      ')));
}
if (others.length) {
    const bad = others.filter(c => c.failures + c.errors > 0).length;
    console.log(YLW(`  · 我目录里另有 ${others.length} 个**非 W8 拥有**的 IT（跑了、按归属排除在合计外）`
        + (bad ? `，其中 ${bad} 个是红的——归因见台账，不由本门禁替他们判绿` : '') + '：'));
    for (const c of others) {
        console.log(YLW(`      ${c.name}  tests=${c.tests} failures=${c.failures} errors=${c.errors} skipped=${c.skipped}`));
    }
}
// 反向也要说出口。显式 FQCN 列表**是**能限定执行面的（本轮实测：期望 8 个类 → 报告恰好 8 份），
// 但这条保证会被两件小事悄悄拆掉：cmd.exe 把 `-Dtest=…` 吞了、或有人改了 surefire 的 includes。
// 那时 mvn 会跑整片 IT 而期望名单照样"全都有报告"——于是多跑的部分必须被点名打印出来，
// 别人的红会被标成"非 W8 判据"：既不混进我的合计，也不替他们遮掉。
if (extras.length) {
    console.log(YLW(`  · 实际执行面比申报作用域多 ${extras.length} 个类（-Dtest 没生效或被 includes 放宽，下列不计入 W8 判据）：`));
    for (const c of extras) {
        const bad = c.failures + c.errors;
        console.log(YLW(`      ${c.name}  tests=${c.tests} failures=${c.failures} errors=${c.errors}${bad ? '   ← 非 W8 判据，红了要单独归因' : ''}`));
    }
}

// 跳过面：skipped 必须被显式申报且数量吻合，否则等于把红灯涂绿
if (totals.failures || totals.errors) {
    const detail = classes.filter(c => c.failures + c.errors > 0).map(c => c.name).join(', ');
    fail(1, `有失败用例（failures=${totals.failures} errors=${totals.errors}），涉及：${detail}。明细见 ${REPORTS_DIR}`);
}
if (totals.skipped !== EXPECTED_SKIPS) {
    fail(1, totals.skipped > EXPECTED_SKIPS
        ? `出现未申报的跳过：skipped=${totals.skipped}，申报值=${EXPECTED_SKIPS}。`
            + `\n  每一条 @Disabled 都要在台账里有编号卡片；新增跳过要么带上 --expected-skips=<新值> --skip-reason=<台账出处>，要么把用例改绿。`
        : `申报了 ${EXPECTED_SKIPS} 条跳过，实测只有 ${totals.skipped} 条——有卡片被悄悄摘掉了，台账与门禁的差值要同步。`);
}
if (totals.skipped > 0 && !SKIP_REASON) fail(1, `有 ${totals.skipped} 条跳过却没给 --skip-reason，拒绝出绿灯`);
if (totals.tests === 0) fail(1, '一条用例都没有：模式或类名不对');

console.log(GRN(`\n[run-e2e-suite] 通过：${totals.tests} 例全绿` +
    (totals.skipped ? `，${totals.skipped} 条已申报跳过（${SKIP_REASON}）` : '，无跳过')));
if (LOAD_REPORT) {
    const p = resolve(REPO, LOAD_REPORT);
    console.log(existsSync(p) ? `  · 负载报告已写出：${LOAD_REPORT}` : YLW(`  · 声明了 --load-report 但文件不存在：${p}`));
}
