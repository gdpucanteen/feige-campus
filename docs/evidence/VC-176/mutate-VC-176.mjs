#!/usr/bin/env node
/**
 * VC-176 变异检验（台账 B-2）。
 *
 * 两半：
 *   B 系列 = 三条注册的鉴别力（真 H2/真 Prometheus 导出器在跑，改坏了必须让用例红）
 *   G 系列 = 门禁自身的鉴别力。做法是**变异门禁脚本本身**再跑它的 --selftest：
 *            一条被削弱的判据必须让自己的自证变红，否则它就是个装饰。
 *            这条链此前只在文档里被要求过，本仓没有先例把它自动化 —— 这里补上。
 *
 * 用法：node docs/evidence/VC-176/mutate-VC-176.mjs [--only=<id>]
 * 退出码：0 = 全部变异都被检出；1 = 漏检 / 探针失效 / 未还原。
 */
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const SERVER = join(REPO, 'server-v2');
const GATE = join(REPO, 'scripts/v2/check-metrics-contract.mjs');
const FILTER = join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/observability/V2MetricsFilter.java');
const WIRING = join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/config/V2WebConfiguration.java');
const RATE = join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/security/V2RateLimitFilter.java');
const EXPOSITION_TEST = 'V2MetricExpositionTest';
const WIRING_TEST = 'V2WebConfigurationWiringTest';
const RATE_TEST = 'RateLimitFilterTest';

const only = (process.argv.find((a) => a.startsWith('--only=')) || '').slice(7);

function writeWithRetry(path, bytes) {
    let last;
    for (let attempt = 0; attempt < 6; attempt++) {
        try {
            writeFileSync(path, bytes);
            return;
        } catch (error) {
            last = error;
            Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 400 * (attempt + 1));
        }
    }
    throw last;
}

const sha = (path) => createHash('sha256').update(readFileSync(path)).digest('hex').slice(0, 16);

const MUTATIONS = [
    {
        id: 'B1-route 改用真实 URI',
        file: FILTER,
        from: '        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);',
        to: '        Object pattern = request.getRequestURI(); //MUT',
        expectTest: EXPOSITION_TEST,
        why: '基数失控：每个订单号一条时间序列，且分母再也无法跨路由相加',
    },
    {
        id: 'B2-errorCode 不写请求属性',
        file: FILTER,
        from: '            request.setAttribute(ERROR_CODE_ATTRIBUTE, code.code());',
        to: '            // 拆掉：属性不再写',
        expectTest: EXPOSITION_TEST,
        why: 'errorCode 恒为 NONE => 命中率告警有分母没分子，永远不响',
    },
    {
        id: 'B3-未映射路径不进分母',
        file: FILTER,
        from: '        return pattern == null ? UNMAPPED_ROUTE : pattern.toString();',
        to: '        return pattern == null ? null : pattern.toString(); //MUT',
        expectTest: EXPOSITION_TEST,
        why: '判据不存在(404)时最该看见，却恰好从分母里消失——本轮两个缺陷都只表现为 404',
    },
    {
        id: 'B4-写闸门指标名打错',
        file: WIRING,
        from: '        return Gauge.builder("feige.v2.write.frozen", writeGate, gate -> gate.frozen() ? 1d : 0d)',
        to: '        return Gauge.builder("feige.v2.write.freeze", writeGate, gate -> gate.frozen() ? 1d : 0d)',
        expectTest: WIRING_TEST,
        why: '看板与告警找 feige_v2_write_frozen，注册的是另一个名字：有数据但没人看得到',
    },
    {
        id: 'B5-限流计数只记不分 scope',
        file: RATE,
        from: '        registry.counter(REJECTED, "scope", rule.scope()).increment();',
        to: '        registry.counter(REJECTED).increment(); //MUT',
        expectTest: RATE_TEST,
        why: '分不出是哪个档位在校：契约要求 scope label，缺了它这条 429 只能证明"限流过"',
    },
    {
        id: 'B6-被拒时根本不计数',
        file: RATE,
        from: '        registry.counter(REJECTED, "scope", rule.scope()).increment();',
        to: '        // 拆掉分子：429 照发',
        expectTest: RATE_TEST,
        why: '分子被搬走 => 429 照发、告警恒绿：这条限流规则是否在校从此不可见',
    },
    {
        id: 'G1-门禁 C1 判据失效',
        file: GATE,
        from: '    const outsideContract = [...ruleNames].filter((name) => !entries.has(name)).sort();',
        to: '    const outsideContract = [].sort(); //MUT',
        expect: 'selftest',
        why: '规则引用契约外的名字不再报红',
    },
    {
        id: 'G2-门禁 C5 下限被抬成地板',
        file: GATE,
        from: 'const REGISTERED_MINIMUM = 3;',
        to: 'const REGISTERED_MINIMUM = 0; //MUT',
        expect: 'selftest',
        why: '棘轮归零：接线被拆光也不会红，正是这条判据要防的事',
    },
    {
        id: 'G3-门禁 C6 只看数量不逐名',
        file: GATE,
        from: '    const undocumented = unregisteredReferenced.filter((name) => !contract.section7.includes(name));',
        to: '    const undocumented = []; //MUT',
        expect: 'selftest',
        why: '缺口不必登记 => "还差 N 条"重新变回一个没人能对账的数字',
    },
    {
        id: 'G4-门禁 C3 只数命中不数落空',
        file: GATE,
        from: '        const hit = candidates.find((candidate) => entries.has(candidate));',
        to: '        const hit = candidates[0]; //MUT',
        expect: 'selftest',
        why: 'typo 出来的自造名被当成已注册：指标有数据、告警永不响，而门禁全绿',
    },
    {
        id: 'G5-门禁 C0 分母自证被删',
        file: GATE,
        from: '    if (!contract.section3Found || contract.typedRows === 0) {',
        to: '    if (false) { //MUT',
        expect: 'selftest',
        why: '文档标题一改，类型判据静默空转还报 PASS —— 这是最坏的一种假绿',
    },
    {
        id: 'G6-门禁 C7 比率判据整体停用',
        file: GATE,
        from: '    for (const ratio of ratios) {',
        to: '    for (const ratio of []) { //MUT',
        expect: 'selftest',
        why: '比率两端缺一半这件事不再有人核对：告警恒不响与一切正常在看板上同形，'
            + '而注册数下限照旧绿（VC-176 的过度声明就是这么漏出去的）',
    },
    {
        id: 'G7-门禁 C7 认不出的形状被硬读成比率',
        file: GATE,
        from: '        if (names.length !== 2 || divisions !== 1) {',
        to: '        if (false) { //MUT',
        expect: 'selftest',
        why: 'A / B / C 这类改写会被前两个名字"读成功"，判据看起来在跑实则漏看了第三个名字',
    },
    {
        id: 'G8-门禁 C8 的"关写入口"列被读成永远不标是',
        file: GATE,
        from: '        const marked = /是/.test(cells[columnIndex]);',
        to: '        const marked = false; //MUT',
        expect: 'selftest',
        why: '"是否关写入口"这一列不再参与判定 ⇒ 7 条门禁告警全部消失，'
            + '于是"文档承诺 7 条、k8s 只承载 4 条"这种缺口重新无人可发现（列序本身已由表头定位兜住）',
    },
    {
        id: 'G9-门禁 C8 把豁免当万能遮羞布（失效不报）',
        file: GATE,
        from: '                if (exempted.has(alert)) {',
        to: '                if (false) { //MUT',
        expect: 'selftest',
        why: '已覆盖却还挂在豁免表里不被发现 ⇒ 豁免表只会变长不会变短，'
            + '下一个人补了规则也拿不到"该删豁免了"的信号',
    },
    {
        id: 'G10-门禁 C9 不再比较谁更紧',
        file: GATE,
        from: '        const edgeTighter = zone.perSecond < scope.perSecond;',
        to: '        const edgeTighter = false; //MUT',
        expect: 'selftest',
        why: '边缘比应用更紧 ⇒ 应用那档永不生效，这件事不再报红；'
            + '"配了两层其实只有一层"重新变成没人看的形状',
    },
    {
        id: 'G11-门禁 C9 的"N 类"计数句不再核对',
        file: GATE,
        from: '    for (const match of section6.matchAll(/(\\d+)\\s*类/g)) {',
        to: "    for (const match of ''.matchAll(/(\\d+)\\s*类/g)) { //MUT",
        expect: 'selftest',
        why: '散文里的"N 类一致"不被对账 ⇒ 第 6 节可以重新长回一句与两侧都不符的话（本卡删掉的就是这句）',
    },
];

function runMvn(testClasses) {
    const result = spawnSync('mvn', ['-B', '-ntp', '-o', 'test', '-pl', 'feige-web', '-am',
        `-Dtest=${testClasses}`, '-Dsurefire.failIfNoSpecifiedTests=false'],
    { cwd: SERVER, encoding: 'utf8', shell: true, maxBuffer: 64 * 1024 * 1024 });
    const output = `${result.stdout || ''}${result.stderr || ''}`;
    const last = [...output.matchAll(/Tests run: (\d+), Failures: \d+, Errors: \d+, Skipped: \d+/g)].pop();
    return {
        green: result.status === 0,
        ran: last ? Number(last[1]) : 0,
        detail: last ? last[0] : '(没有 Tests run 汇总行)',
        compiled: !/COMPILATION ERROR/.test(output),
    };
}

function runSelftest() {
    const result = spawnSync(process.execPath, [GATE, '--selftest'], { encoding: 'utf8', shell: false });
    const output = `${result.stdout || ''}${result.stderr || ''}`;
    const passed = (output.match(/自证通过/g) || []).length;
    return { green: result.status === 0, ran: passed, detail: `自证通过 ${passed} 项` };
}

const touched = new Map();
let detected = 0;
let failed = 0;

try {
    for (const mutation of MUTATIONS) {
        if (only && !mutation.id.startsWith(only)) continue;
        const file = mutation.file;
        if (!touched.has(file)) touched.set(file, { bytes: readFileSync(file), sha: sha(file) });
        const original = readFileSync(file, 'utf8');
        if (!original.includes(mutation.from)) {
            console.log(`探针失效: ${mutation.id} 的锚点在 ${relative(REPO, file)} 里找不到`);
            failed++;
            continue;
        }
        if (original.split(mutation.from).length > 2) {
            console.log(`探针失效: ${mutation.id} 的锚点在同一个文件里出现多次，无法确认改的是哪一处`);
            failed++;
            continue;
        }
        writeWithRetry(file, Buffer.from(original.replace(mutation.from, mutation.to), 'utf8'));
        const run = mutation.expect === 'selftest' ? runSelftest() : runMvn(mutation.expectTest);
        if (mutation.expect !== 'selftest' && !run.compiled) {
            console.log(`探针失效: ${mutation.id} —— 变异导致编译失败，未被任何用例在行为上检出`);
            failed++;
        } else if (run.ran === 0) {
            console.log(`探针失效: ${mutation.id} —— 一条断言都没跑到，"变红"没有意义`);
            failed++;
        } else if (run.green) {
            console.log(`漏检: ${mutation.id} —— 变异后仍然全绿(${run.detail})。性质：${mutation.why}`);
            failed++;
        } else {
            console.log(`检出: ${mutation.id} [${run.detail}]`);
            detected++;
        }
        writeWithRetry(file, Buffer.from(original, 'utf8'));
    }
} finally {
    for (const [file, snapshot] of touched) {
        writeWithRetry(file, snapshot.bytes);
        const now = sha(file);
        console.log(`${now === snapshot.sha ? '已还原' : '还原失败'}: ${file} sha256=${now}`);
        if (now !== snapshot.sha) failed++;
    }
}

const selected = only ? MUTATIONS.filter((m) => m.id.startsWith(only)) : MUTATIONS;
console.log(`\n变异 ${detected}/${selected.length} 条被检出（B 系列=注册鉴别力，G 系列=门禁自证），探针失效/未还原 ${failed} 项`);
process.exit(failed === 0 && detected === selected.length ? 0 : 1);
