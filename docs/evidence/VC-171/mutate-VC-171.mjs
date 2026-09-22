#!/usr/bin/env node
/**
 * VC-171 变异检验（本轮质量判据 §4-2）。
 *
 * 每条变异都必须"真能破坏性质"：改完跑对应用例，用例必须转红；
 * 任何一条变异后仍然绿 => 该判据是装饰，脚本自己判失败并还原。
 *
 * 用法：node docs/evidence/VC-171/mutate-VC-171.mjs [--only=<id>]
 * 退出码：0 = 全部变异都被检出；1 = 有变异漏检或有文件没还原干净。
 */
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const SERVER = join(REPO, 'server-v2');
const only = (process.argv.find((a) => a.startsWith('--only=')) || '').slice(7);

/** Windows 上编辑器/杀软会偶发占用导致写失败，写与还原都退避重试。 */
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
        id: 'M1-闸门读不到时放行',
        file: join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/security/WriteGate.java'),
        from: '            return true;',
        to: '            return false; //MUT',
        expectTest: 'WriteGateTest',
        why: 'fail-closed 改成 fail-open：ConfigMap 卷没挂上时会在 ETL 未完成的情况下放开写入',
    },
    {
        id: 'M2-任何文件内容都算允许写入',
        file: join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/security/WriteGate.java'),
        from: '        return !WRITES_ALLOWED.equalsIgnoreCase(value);',
        to: '        return false; //MUT',
        expectTest: 'WriteGateTest',
        why: '把"false 即停写"抹掉：patch 成停写后闸门仍然全开',
    },
    {
        id: 'M3-启动下限被文件压回',
        file: join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/security/WriteGate.java'),
        from: '        return frozenAtStartup || fileRequestsFreeze();',
        to: '        return gateFile == null || fileRequestsFreeze(); //MUT',
        expectTest: 'WriteGateTest',
        why: 'V2_WRITE_FROZEN=true 可被文件内容放开：停写下限失效',
    },
    {
        id: 'M4-过滤器不看闸门只看构造期布尔',
        file: join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/security/V2GatewayGateFilter.java'),
        from: '        if (writeGate.frozen() && isWrite(request.getMethod())) {',
        to: '        if (false && isWrite(request.getMethod())) { //MUT',
        expectTest: 'WriteGateTest',
        why: '退回"每次请求不重读闸门"的形态：热停写失效',
    },
    {
        id: 'M5-DOWN 也回 200',
        file: join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/rest/V2ReadinessController.java'),
        from: '        boolean up = "UP".equals(probe.getStatus().getCode());',
        to: '        boolean up = true; //MUT',
        expectTest: 'V2ReadinessControllerTest',
        why: '开写判据变成恒绿：坏库上也会开写',
    },
    {
        id: 'M6-分组缺失当 UP',
        file: join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/rest/V2ReadinessController.java'),
        from: '        if (probe == null) {',
        to: '        if (probe != null) { //MUT',
        expectTest: 'V2ReadinessControllerTest',
        why: '把"分组不存在"分支反过来，判据不再 fail-closed',
    },
    {
        id: 'M7-明细从健康端点漏出去',
        file: join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/rest/V2ReadinessController.java'),
        from: '                .body(new ReadinessView(probe.getStatus().getCode(), writeGate.frozen()));',
        to: '                .body(new ReadinessView(probe.getStatus().getCode() + " mysql:3306", writeGate.frozen())); //MUT',
        expectTest: 'V2ReadinessControllerTest',
        why: '免鉴权端点带出依赖地址：证明"不外泄明细"这条断言有鉴别力',
    },
    {
        id: 'M8-application.yml 删掉闸门绑定那一行',
        file: join(SERVER, 'feige-bootstrap/src/main/resources/application.yml'),
        from: '      write-gate-file: ${FEIGE_V2_WRITE_GATE_FILE:}',
        to: '      # (mutated away)',
        expectTest: 'V2ReleasePropertiesBindingTest',
        why: '本轮缺陷的正身：缺这一行时 kubectl patch ConfigMap 全程静默无效',
    },
    {
        id: 'M9-属性名写错成别的变量',
        file: join(SERVER, 'feige-bootstrap/src/main/resources/application.yml'),
        from: '      write-gate-file: ${FEIGE_V2_WRITE_GATE_FILE:}',
        to: '      write-gate-file: ${FEIGE_V2_WRITE_GATE_PATH:}',
        expectTest: 'V2ReleasePropertiesBindingTest',
        why: '变量名与清单分叉（typo 类）也必须被抓住，否则又是一次静默失效',
    },
];

function runTests(testClass) {
    const result = spawnSync('mvn', ['-B', '-ntp', '-o', 'test', '-pl', 'feige-web',
        `-Dtest=${testClass}`, '-Dsurefire.failIfNoSpecifiedTests=false'],
    { cwd: SERVER, encoding: 'utf8', shell: true });
    return { green: result.status === 0, output: `${result.stdout || ''}${result.stderr || ''}` };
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
            console.log(`探针失效: ${mutation.id} 的锚点在 ${file} 里找不到 —— 变异没有落到生产代码上`);
            failed++;
            continue;
        }
        if (original.split(mutation.from).length > 2) {
            console.log(`探针失效: ${mutation.id} 的锚点在同一个文件里出现多次，无法确认改的是哪一处`);
            failed++;
            continue;
        }
        writeWithRetry(file, Buffer.from(original.replace(mutation.from, mutation.to), 'utf8'));
        const { green, output } = runTests(mutation.expectTest);
        if (green) {
            console.log(`漏检: ${mutation.id} —— 变异后 ${mutation.expectTest} 仍然全绿。性质：${mutation.why}`);
            failed++;
        } else {
            const line = (output.match(/Tests run: \d+, Failures: \d+, Errors: \d+[^\n]*/) || ['(编译期即失败)'])[0];
            console.log(`检出: ${mutation.id} -> ${mutation.expectTest} 转红 [${line}]`);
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
console.log(`\n变异 ${detected}/${selected.length} 条被检出，探针失效/未还原 ${failed} 项`);
process.exit(failed === 0 && detected === selected.length ? 0 : 1);
