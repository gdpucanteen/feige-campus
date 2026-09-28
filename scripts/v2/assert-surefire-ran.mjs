#!/usr/bin/env node
/**
 * surefire 报告反假绿门禁：一次 Maven 构建"BUILD SUCCESS"不等于"用例跑过了"。
 *
 * 存在的理由（本机实测两类事故形状）：
 *   · `mvn -o -Pintegration test` 走的是 `<groups>integration</groups>`，11 个模块里
 *     **10 个报 `Tests run: 0`**，BUILD SUCCESS 照样打出来（`server-v2/pom.xml` 里为此专门写了注释）。
 *     CI 的集成作业如果只看 Maven 退出码，等于把"IT 一条没跑"当成"IT 全绿"。
 *   · surefire 的失败在 `-fn`/聚合构建里可能被吞；而**报告里的 failures/errors 是自己写的数**，
 *     比 Maven 的终端摘要可靠。
 *
 * 规则（只判报告里确定的事，不猜构建语义）：
 *   R1 每个被要求的模块必须有 ≥1 份 `target/surefire-reports/TEST-*.xml`——
 *      "被要求" = `--only` 点名的模块，或未给 `--only` 时**所有含 `src/test/java` 的模块**。
 *   R2 汇总 tests ≥ `--min-tests`（给了才判）。分母为 0 时"0 违规"没有含义，所以总数一律打印。
 *   R3 所有报告的 failures + errors 之和必须为 0。
 *   R4 报告必须晚于 `--since=<ISO8601>`（给了才判）：读到上一轮残留的报告是这一族里最安静的假绿。
 *   R5 类名以 `--require-suffix=<后缀>` 结尾的报告至少 `--min-suffix=<N>` 份（给了才判）。
 *      为什么单独立一条：本轮在真数据上撞到的形状——集成作业点名 `--only=feige-bootstrap --min-tests=150`
 *      却**在一棵只跑过单测的树上过关**（那 169 例单测把 R1/R2 都喂饱了）。计数认不出"跑的是哪一类用例"，
 *      而 surefire 的报告文件名带类名 ⇒ 判"IT 真跑了"就去看类名后缀，不要去看例数。
 *   R6 跳过数之和 ≤ `--max-skipped=<N>`（给了才判）。R2 的例数里**含 skipped**：
 *      一套全挂 `@Disabled` 的套件在 R1..R5 下会一路绿到底，而"skip 不算通过"是检查清单 §0.1 的一票否决。
 *      这条是棘轮：新挂一张卡片就会撞线，逼人来把"多一条跳过"这件事写进文档与判据里。
 *   R7 `--require-each=<后缀>`：被要求模块的 `src/test/java` 里**每一个** `*<后缀>.java` 都要有一份报告。
 *      为什么还要一条：R5 只数份数，所以"有人新加一个 IT 却从没被跑到"在 R5 下是隐形的
 *      （那份新报告要么不存在、要么被别的报告顶数）。R7 把分母换成"树里有几个源文件"，
 *      判据就不需要人维护数字——加一个 IT 自动多要一份报告，删一个自动少要一份。
 *      与 R5 并存：R5 守"跑的是不是 IT"，R7 守"是不是每个 IT 都跑了"。
 *
 * 用法（一律 `--名=值`，下面这三行就是可直接粘贴的形状）：
 *   node scripts/v2/assert-surefire-ran.mjs --self-test
 *   node scripts/v2/assert-surefire-ran.mjs --min-tests=1500 --max-skipped=2
 *   node scripts/v2/assert-surefire-ran.mjs --only=feige-bootstrap --require-suffix=IT --min-suffix=30 \
 *       --min-tests=150 --max-skipped=2 --since="$(cat "$RUNNER_TEMP/since.txt")"
 *   node scripts/v2/assert-surefire-ran.mjs --root=../w8-cards/server-v2 --only=feige-bootstrap
 *
 * 参数一律 `--名=值`：写成 `--min-tests 150`（空格分隔）时值会被当成位置参数而被忽略，
 * 于是"我设了例数下限"这句悄悄消失、0 例也能过关——所以未知参数与裸值一律 exit 2，不静默。
 *
 * 退出码：0=判据成立；1=违规；2=用法/环境错（目录不存在等，绝不静默当"没有违规"）。
 */
import { existsSync, readdirSync, readFileSync, statSync, mkdtempSync, writeFileSync, mkdirSync, rmSync } from 'node:fs';
import { join, resolve, dirname } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = resolve(HERE, '..', '..');
const argv = process.argv.slice(2);
const SELFTEST = argv.includes('--self-test') || argv.includes('--selftest');
const opt = (name, dflt = null) => {
    const hit = argv.find(a => a.startsWith(`--${name}=`));
    return hit ? hit.slice(name.length + 3) : dflt;
};
const flag = name => argv.includes(`--${name}`);

// 参数闸：形状（只认 --名=值 与已知裸开关）**和名字**（不认识的开关一律 exit 2）都要判。
// 本轮实测过误用的代价——`--only X --min-tests 150` 这种空格写法会让判据静默退化（判据从"一个模块 +
// 例数下限"变成"全目录 + 无下限"），`--min-test=1500` 这种打错字母的写法同样静默退化，而输出照样一片绿字。
// 宁可可笑地严格，也不 quietly 宽松。


const RED = s => `\x1b[31m${s}\x1b[0m`, GRN = s => `\x1b[32m${s}\x1b[0m`, YLW = s => `\x1b[33m${s}\x1b[0m`;

{
    const KNOWN_BARE = new Set(['--self-test', '--selftest']);
    // 开关**名字**也要闸：本轮实测 `--min-test=1`（少个 s）在旧守卫下静默放行、退出码 0，
    // 而那条判据根本没上膛——检查清单里写的 1500 例下限，打错一个字母就没了。
    const KNOWN_VALUED = ['root', 'only', 'min-tests', 'max-skipped', 'require-suffix', 'require-each', 'min-suffix', 'since'];
    const lev = (a, b) => {
        let prev = Array.from({ length: b.length + 1 }, (_, j) => j);
        for (let i = 1; i <= a.length; i++) {
            const cur = [i];
            for (let j = 1; j <= b.length; j++)
                cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
            prev = cur;
        }
        return prev[b.length];
    };
    const bad = [];
    for (const a of argv) {
        if (!a.startsWith('--')) { bad.push(`裸值 "${a}"（本脚本不接受位置参数；值要用 --名=值 的形式）`); continue; }
        if (!a.includes('=')) { if (!KNOWN_BARE.has(a)) bad.push(`未知开关 "${a}"`); continue; }
        const name = a.slice(2, a.indexOf('='));
        if (KNOWN_VALUED.includes(name)) continue;
        const hint = KNOWN_VALUED.filter(k => lev(k, name) <= 2).map(k => `--${k}`);
        bad.push(`未知开关 "--${name}=${a.slice(a.indexOf('=') + 1)}"${hint.length ? `（是不是想写 ${hint.join(' 或 ')}？）` : ''}`);
    }
    if (bad.length) {
        console.error(RED(`[assert-surefire-ran] 参数不合法：
  ${bad.join(', ')}
判据不能靠"我记得我传了"——本脚本只认这些：--${KNOWN_VALUED.join('=值 / --')}=值 与 --self-test。`));
        process.exit(2);
    }
}
/** 从一份 TEST-*.xml 的 `<testsuite>` 头上取计数（不引 XML 解析器：头部属性就是 surefire 的口径）。 */
function readReport(path) {
    const xml = readFileSync(path, 'utf8');
    const head = xml.match(/<testsuite\b[^>]*>/)?.[0] || '';
    const num = attr => Number((head.match(new RegExp(`${attr}="(\\d+)"`)) || [0, '0'])[1]);
    return {
        file: path,
        name: (head.match(/\bname="([^"]+)"/) || [0, path])[1],
        tests: num('tests'), failures: num('failures'), errors: num('errors'), skipped: num('skipped'),
        mtimeMs: statSync(path).mtimeMs,
    };
}

function modulesWithTests(root) {
    return readdirSync(root, { withFileTypes: true })
        .filter(e => e.isDirectory() && existsSync(join(root, e.name, 'src', 'test', 'java')))
        .map(e => e.name).sort();
}

/** 某模块 src/test/java 下所有以 <suffix> 结尾的测试类 FQN（文件名 → 全限定名，靠目录即包名）。 */
function sourceClassesWithSuffix(root, mod, suffix) {
    const base = join(root, mod, 'src', 'test', 'java');
    const out = [];
    if (!existsSync(base)) return out;
    const walk = (dir, pkg) => {
        for (const ent of readdirSync(dir, { withFileTypes: true })) {
            const p = join(dir, ent.name);
            if (ent.isDirectory()) { walk(p, pkg ? `${pkg}.${ent.name}` : ent.name); continue; }
            if (!ent.name.endsWith('.java')) continue;
            const cls = ent.name.slice(0, -'.java'.length);
            if (cls.endsWith(suffix)) out.push(pkg ? `${pkg}.${cls}` : cls);
        }
    };
    walk(base, '');
    return out.sort();
}

/**
 * 判据主体。返回 {problems, lines}——不直接 exit，好让 --self-test 能在同进程里跑四种形状。
 */
export function check(root, { only = null, minTests = null, since = null, suffix = null, minSuffix = null, maxSkipped = null, eachSuffix = null } = {}) {
    const problems = [];
    const lines = [];
    let suffixHits = 0;
    let eachTotal = 0, eachMissing = 0;
    if (!existsSync(root)) return { problems: [`R0 目录不存在: ${root}`], lines, totals: null };

    const required = only ?? modulesWithTests(root);
    if (!required.length) {
        return { problems: ['R1 一个被要求的模块都没有（--only 给了空值，还是这个根目录下没有 src/test/java？）'], lines, totals: null };
    }
    let totals = { tests: 0, failures: 0, errors: 0, skipped: 0, reports: 0 };
    for (const mod of required) {
        const dir = join(root, mod, 'target', 'surefire-reports');
        if (!existsSync(dir)) {
            problems.push(`R1 模块 ${mod} 没有 surefire-reports 目录：这个模块一条用例都没执行`);
            continue;
        }
        const files = readdirSync(dir).filter(f => f.startsWith('TEST-') && f.endsWith('.xml'));
        if (!files.length) {
            problems.push(`R1 模块 ${mod} 的 surefire-reports 里没有 TEST-*.xml：跑了构建但没有用例`);
            continue;
        }
        let m = { tests: 0, failures: 0, errors: 0, skipped: 0, suffix: 0 };
        const names = new Set();
        for (const f of files) {
            const r = readReport(join(dir, f));
            m.tests += r.tests; m.failures += r.failures; m.errors += r.errors; m.skipped += r.skipped;
            totals.reports++;
            names.add(r.name);
            if (suffix !== null && r.name.endsWith(suffix)) { suffixHits++; m.suffix++; }
            if (since !== null && r.mtimeMs < since) {
                problems.push(`R4 ${mod}/${f} 的报告早于本轮开始时间（读到的是上一轮残留）`);
            }
        }
        if (eachSuffix !== null) {
            // R7：源文件与报告**一一对应**。R5 只数份数，"有人新增一个 *IT.java 却从没跑过"
            // 在 R5 下是隐形的（它只会让份数变多或不变）；R7 把分母换成"树里有几个源文件"，
            // 于是这条判据不需要人去维护数字——加一个 IT 就自动多要一份报告。
            const srcs = sourceClassesWithSuffix(root, mod, eachSuffix);
            const miss = srcs.filter(fqn => ![...names].some(n => n === fqn || n.endsWith('.' + fqn)));
            eachTotal += srcs.length; eachMissing += miss.length;
            for (const fqn of miss) {
                problems.push(`R7 模块 ${mod} 的源文件 ${fqn} 没有对应报告（新加的类没被跑到？被改名？被 exclude 掉了？）`);
            }
            if (srcs.length) {
                lines.push(`  ${miss.length ? RED('✗') : GRN('✓')} ${mod} R7：现扫 *${eachSuffix}.java ${srcs.length} 个`
                    + ` → 有报告 ${srcs.length - miss.length} 个${miss.length ? `，缺 ${miss.length} 个` : ''}`);
            }
        }
        lines.push(`  ${m.failures + m.errors > 0 ? RED('✗') : m.tests === 0 ? YLW('·') : GRN('✓')} ${mod}`
            + `  tests=${m.tests} failures=${m.failures} errors=${m.errors} skipped=${m.skipped} (${files.length} 份报告)`);
        totals.tests += m.tests; totals.failures += m.failures; totals.errors += m.errors; totals.skipped += m.skipped;
    }
    if (minTests !== null && totals.tests < minTests) {
        problems.push(`R2 汇总 tests=${totals.tests} < 要求的 ${minTests}（BUILD SUCCESS 不等于跑到了例数）`);
    }
    if (minSuffix !== null && suffixHits < minSuffix) {
        problems.push(`R5 类名以 "${suffix}" 结尾的报告只有 ${suffixHits} 份 < 要求的 ${minSuffix}——`
            + `点名了模块、跑够了例数，但跑的可能压根不是那一类用例`);
    }
    if (maxSkipped !== null && totals.skipped > maxSkipped) {
        problems.push(`R6 skipped=${totals.skipped} > 允许的 ${maxSkipped}——这些例既没跑也没失败，`
            + `而 R2 的 tests 里照样把它们算进去了（skip 计入分母但不计入通过，检查清单 §0.1）`);
    }
    if (totals.failures + totals.errors > 0) {
        problems.push(`R3 failures+errors=${totals.failures + totals.errors}，必须为 0`);
    }
    totals.suffixHits = suffixHits;
    totals.eachTotal = eachTotal; totals.eachMissing = eachMissing;
    return { problems, lines, totals, required };
}

function selfTest() {
    const base = mkdtempSync(join(tmpdir(), 'surefire-ran-'));
    let failed = 0, seen = 0;
    const scenario = (label, wantRule, build, extraOpts = {}, notRule = null) => {
        const root = join(base, label.replace(/[^\w.-]/g, '_'));
        build(root);
        const itOpts = label.startsWith('R5')
            ? { suffix: 'IT', minSuffix: label.includes('必须红') ? 1 : 2, minTests: 1 }
            : (wantRule === null ? {} : { minTests: 1 });
        const res = check(root, { ...itOpts, ...extraOpts });
        const hit = wantRule === null ? res.problems.length === 0 : res.problems.some(p => p.startsWith(wantRule));
        const clean = notRule === null || !res.problems.some(p => p.startsWith(notRule));
        console.log(`${hit && clean ? GRN('ok   ') : RED('FAIL ')} ${label} → 命中 ${JSON.stringify(res.problems[0] ?? '（无）').slice(0, 96)}（期望 ${wantRule ?? '无违规'}${notRule ? `，且不得含 ${notRule}` : ''}）`);
        seen++;
        if (!hit || !clean) failed++;
        rmSync(root, { recursive: true, force: true });
    };
    const writeModule = (root, mod, reports) => {
        mkdirSync(join(root, mod, 'src', 'test', 'java'), { recursive: true });
        const dir = join(root, mod, 'target', 'surefire-reports');
        mkdirSync(dir, { recursive: true });
        reports.forEach((r, i) => writeFileSync(join(dir, `TEST-${r.name || 'C' + i}.xml`),
            `<testsuite name="${r.name || 'C' + i}" tests="${r.tests}" failures="${r.failures}" `
            + `errors="${r.errors}" skipped="${r.skipped}"></testsuite>`));
    };
    /** 只写源文件（文件名 = 类名，目录 = 包名），给 R7 当分母。 */
    const writeSources = (root, mod, fqns) => {
        for (const fqn of fqns) {
            const p = join(root, mod, 'src', 'test', 'java', ...fqn.split('.').slice(0, -1));
            mkdirSync(p, { recursive: true });
            writeFileSync(join(p, fqn.split('.').pop() + '.java'), 'class X {}\n');
        }
    };
    scenario('干净：两个模块各有绿报告', null, root => {
        writeModule(root, 'feige-kernel', [{ tests: 21, failures: 0, errors: 0, skipped: 0 }]);
        writeModule(root, 'feige-web', [{ tests: 407, failures: 0, errors: 0, skipped: 0 }]);
    });
    scenario('R1：一个模块有 src/test/java 却没有报告目录', 'R1', root => {
        writeModule(root, 'feige-kernel', [{ tests: 21, failures: 0, errors: 0, skipped: 0 }]);
        mkdirSync(join(root, 'feige-web', 'src', 'test', 'java'), { recursive: true });
    });
    scenario('R1：报告目录存在但是空的', 'R1', root => {
        writeModule(root, 'feige-kernel', [{ tests: 21, failures: 0, errors: 0, skipped: 0 }]);
        mkdirSync(join(root, 'feige-social', 'src', 'test', 'java'), { recursive: true });
        mkdirSync(join(root, 'feige-social', 'target', 'surefire-reports'), { recursive: true });
    });
    scenario('R2：全部报告 tests=0（-Pintegration 下 10/11 模块的形状）', 'R2', root => {
        writeModule(root, 'feige-kernel', [{ tests: 0, failures: 0, errors: 0, skipped: 0 }]);
    });
    scenario('R3：failures 计在报告里而不是 Maven 退出码', 'R3', root => {
        writeModule(root, 'feige-kernel', [{ tests: 5, failures: 2, errors: 0, skipped: 0 }]);
    });
    // R5 的这两种形状就是本轮在真数据上撞到的那一对：同一棵树、同一批报告，
    // 有没有点名"跑的是哪一类用例"决定它是绿还是红。
    scenario('R5：只跑过单测的树，要求 IT 后缀必须红', 'R5', root => {
        writeModule(root, 'feige-bootstrap', [{ name: 'com.feige.v2.bootstrap.SomeServiceTest', tests: 169,
            failures: 0, errors: 0, skipped: 0 }]);
    });
    scenario('R5：真跑了 IT 的树，要求 IT 后缀必须绿', null, root => {
        writeModule(root, 'feige-bootstrap', [
            { name: 'com.feige.v2.bootstrap.SomeServiceTest', tests: 105, failures: 0, errors: 0, skipped: 0 },
            { name: 'com.feige.v2.bootstrap.e2e.V2MoneyE2EIT', tests: 6, failures: 0, errors: 0, skipped: 0 },
            { name: 'com.feige.v2.bootstrap.e2e.V2IdentityE2EIT', tests: 7, failures: 0, errors: 0, skipped: 0 }]);
    });
    // R6 的两条要成对读：第一条不是"应该绿"的期望，而是**没有 R6 时长什么样**的展品——
    // 12 份 IT 报告、每份 1 例且全部 skipped，R1/R2/R3/R5 一路过关。
    const allDisabled = root => writeModule(root, 'feige-bootstrap',
        Array.from({ length: 12 }, (_, i) => ({
            name: 'com.feige.v2.bootstrap.card.DisabledCard' + i + 'IT', tests: 1, failures: 0, errors: 0, skipped: 1 })));
    scenario('R6：全挂 @Disabled 的 IT 套件，R1..R5 看不见这个洞（展品：期望无违规）', null, allDisabled,
        { suffix: 'IT', minSuffix: 1, minTests: 5 });
    scenario('R6：同一棵树加 --max-skipped=2 就红', 'R6', allDisabled,
        { suffix: 'IT', minSuffix: 1, minTests: 5, maxSkipped: 2 });
    // R7 的三条要连着读：R5 只数份数，"新加一个 IT 却没跑"这一族它看不见，R7 看得见。
    const itTree = (withExtra) => root => {
        writeModule(root, 'feige-bootstrap', [
            { name: 'com.feige.v2.a.FirstIT', tests: 4, failures: 0, errors: 0, skipped: 0 },
            { name: 'com.feige.v2.a.SecondIT', tests: 3, failures: 0, errors: 0, skipped: 0 }]);
        const src = ['com.feige.v2.a.FirstIT', 'com.feige.v2.a.SecondIT'];
        if (withExtra) src.push('com.feige.v2.a.ThirdFreshIT');   // 有人刚提交的 IT 源文件，从没被跑到
        writeSources(root, 'feige-bootstrap', src);
    };
    scenario('R7：源文件与报告一一对应时放行', null, itTree(false), { eachSuffix: 'IT', minTests: 1 });
    scenario('R7：新加的 IT 源文件没有报告 → 红', 'R7', itTree(true), { eachSuffix: 'IT', minTests: 1 });
    scenario('R7：同一棵树在只数份数的 R5 下是绿的（展品：要 R7 红且不得含 R5）', 'R7', itTree(true),
        { eachSuffix: 'IT', suffix: 'IT', minSuffix: 2, minTests: 1 }, 'R5');
    // ── 参数闸本身的判别力：它是"判据会不会静默失效"的最后一道，得能证明它会红。
    const cli = (label, args, wantExit, wantText) => {
        const r = spawnSync(process.execPath, [join(HERE, 'assert-surefire-ran.mjs'), ...args], { encoding: 'utf8' });
        const out = (r.stdout || '') + (r.stderr || '');
        const okExit = r.status === wantExit;
        const okText = wantText === null || out.includes(wantText);
        console.log(`${okExit && okText ? GRN('ok   ') : RED('FAIL ')} ${label} → exit=${r.status}（期望 ${wantExit}）· ${wantText ? `输出含 "${wantText}"=${okText}` : '不查文本'}`);
        seen++;
        if (!okExit || !okText) failed++;
    };
    cli('参数闸：打错字母的开关（--min-test 少个 s）必须 exit 2 并给出猜测',
        ['--min-test=1500'], 2, '是不是想写 --min-tests');
    cli('参数闸：空格写法（--min-tests 1500）必须 exit 2',
        ['--min-tests', '1500'], 2, '参数不合法');
    cli('参数闸：合法开关不得被闸误伤（--min-tests=1 --root=不存在）',
        ['--min-tests=1', '--root=/no/such/dir'], 2, '目录不存在');
    rmSync(base, { recursive: true, force: true });
    console.log(`自证分母：${seen} 条场景，${failed} 条不符`);
    process.exit(failed === 0 ? 0 : 1);
}

if (SELFTEST) selfTest();

const root = opt('root') ? resolve(REPO, opt('root')) : join(REPO, 'server-v2');
const onlyRaw = opt('only');
if (onlyRaw !== null && !onlyRaw.trim()) {
    console.error(RED('[assert-surefire-ran] --only= 给了空值：那会让"被要求的模块"退化成全目录，'
        + '把"我只判一个模块"悄悄换成"判全部"。要么给模块名，要么别带 --only。'));
    process.exit(2);
}
const minTestsRaw = opt('min-tests');
if (minTestsRaw !== null && !/^\d+$/.test(minTestsRaw)) {
    console.error(RED(`[assert-surefire-ran] --min-tests 要是一个非负整数，实收 "${minTestsRaw}"`));
    process.exit(2);
}
const maxSkippedRaw = opt('max-skipped');
if (maxSkippedRaw !== null && !/^\d+$/.test(maxSkippedRaw)) {
    console.error(RED(`[assert-surefire-ran] --max-skipped 要是一个非负整数，实收 "${maxSkippedRaw}"`));
    process.exit(2);
}
const suffix = opt('require-suffix');
const eachSuffix = opt('require-each');
if (eachSuffix !== null && !eachSuffix.trim()) {
    console.error(RED('[assert-surefire-ran] --require-each= 给了空值：它会去扫 *""*.java，'
        + '扫不到任何源文件 ⇒ R7 变成一条永不生效的判据。要么给后缀（如 IT），要么别带。'));
    process.exit(2);
}
const minSuffixRaw = opt('min-suffix');
if (minSuffixRaw !== null && suffix === null) {
    console.error(RED('[assert-surefire-ran] --min-suffix 要配 --require-suffix 一起给，'
        + '否则"至少 N 份"没有判据对象。'));
    process.exit(2);
}
if (minSuffixRaw !== null && !/^\d+$/.test(minSuffixRaw)) {
    console.error(RED(`[assert-surefire-ran] --min-suffix 要是一个非负整数，实收 "${minSuffixRaw}"`));
    process.exit(2);
}
let since = null;
if (opt('since') !== null) {
    const t = Date.parse(opt('since'));
    if (Number.isNaN(t)) {
        console.error(RED(`[assert-surefire-ran] --since 要是一个 ISO8601 时间，实收 "${opt('since')}"`));
        process.exit(2);
    }
    since = t;
}

const res = check(root, {
    only: onlyRaw ? onlyRaw.split(',').map(s => s.trim()).filter(Boolean) : null,
    minTests: minTestsRaw === null ? null : Number(minTestsRaw),
    since,
    suffix,
    minSuffix: minSuffixRaw === null ? null : Number(minSuffixRaw),
    maxSkipped: maxSkippedRaw === null ? null : Number(maxSkippedRaw),
    eachSuffix,
});
console.log(`[assert-surefire-ran] 根 ${root}`);
console.log(res.lines.join('\n'));
if (res.totals) {
    console.log(`  合计：模块 ${res.required.length} 个 / 报告 ${res.totals.reports} 份 / tests=${res.totals.tests}`
        + ` failures=${res.totals.failures} errors=${res.totals.errors} skipped=${res.totals.skipped}`
        + (suffix === null ? '' : ` / 类名后缀 "${suffix}" 命中 ${res.totals.suffixHits} 份`)
        + (eachSuffix === null ? '' : ` / R7 现扫 *${eachSuffix}.java ${res.totals.eachTotal} 个、缺报告 ${res.totals.eachMissing} 个`));
}
for (const p of res.problems) console.error(RED(`  ✗ ${p}`));
if (res.problems.some(p => p.startsWith('R0 '))) {
    // R0 是"判据根本没有对照物"（目录不存在等），与"判出来少了东西"是两种红，分开退出码，
    // 免得排查时把"参数写错了"读成"用例没跑"。
    console.error(RED('\n[assert-surefire-ran] 环境/用法错：判据没跑成，不算通过也不算违规。'));
    process.exit(2);
}
if (res.problems.length) {
    console.error(RED('\n[assert-surefire-ran] 判据不成立——BUILD SUCCESS 不代表用例跑过了。'));
    process.exit(1);
}
// 过关时也把"哪些判据根本没生效"打在输出里：一句"全绿"如果掩盖了"例数下限和时间闸这次没传"，
// 读日志的人就会以为那两条在护着——它们没有。
const armed = [`R1 模块=${res.required.join(',')}`, 'R3 failures+errors=0'];
if (minTestsRaw !== null) armed.push(`R2 tests≥${minTestsRaw}`);
if (since !== null) armed.push('R4 报告晚于本轮起点');
if (minSuffixRaw !== null) armed.push(`R5 "${suffix}" 后缀≥${minSuffixRaw}`);
if (maxSkippedRaw !== null) armed.push(`R6 skipped≤${maxSkippedRaw}`);
if (eachSuffix !== null) armed.push(`R7 每个 *${eachSuffix}.java 都要有报告`);
const asleep = [];
if (minTestsRaw === null) asleep.push('R2(例数下限)');
if (since === null) asleep.push('R4(本轮起点)');
if (minSuffixRaw === null) asleep.push('R5(类名后缀)');
if (maxSkippedRaw === null) asleep.push('R6(跳过上限)');
if (eachSuffix === null) asleep.push('R7(源文件↔报告一一对应)');
console.log(`  生效判据：${armed.join(' | ')}`);
if (asleep.length) console.log(YLW(`  本轮未生效：${asleep.join('、')}——别把这句读成"那几条也绿了"`));
console.log(GRN('  ✓ 判据成立：每个被要求的模块都有本轮报告，且 failures/errors 为 0'));
