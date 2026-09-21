#!/usr/bin/env node
/**
 * 契约豁免清单的鉴别力检验（一次性，跑完自动还原）。
 *
 * 背景：为了把我自己引入的两条 /api/v2/health/* 路由补进契约，我给 packages/api-contract/tests/contract.spec.ts
 * 加了两条**封闭豁免清单**（不要求 X-Client-Version、5xx 不套 Error 信封、免 bearer）。
 * 一个从没失败过的守卫等于没有，所以正反两个方向都要打：
 *   P1 正向：豁免被绕过（改 operationId 让操作落到清单之外）⇒ 必须红
 *   P2 反向：豁免过期（其实声明了版本头 / 其实回了信封）⇒ 必须红
 *   P3 反向：public 登记被删 ⇒ bearer 那条必须红
 * 每条都要求"红了且报的是期望的那句判据"——只红不对题记为失败（放宽判定不算检出）。
 * 退出码：0 = 四条全部按期望检出。
 */
const { spawnSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');

const REPO = path.resolve(__dirname, '..', '..', '..');
const SPEC = path.join(REPO, 'packages/api-contract/tests/contract.spec.ts');
const YAML = path.join(REPO, 'packages/api-contract/openapi.yaml');
// 干净检出的树是 CRLF（core.autocrlf=true）⇒ 锚点按被改文件自己的行尾落地
const eolOf = (text) => (text.includes('\r\n') ? '\r\n' : '\n');
const fit = (text, snippet) => snippet.replace(/\n/g, eolOf(text));

const MUTATIONS = [
    {
        id: 'P1 改 operationId 把操作挪出封闭清单 ⇒ 正向判据必须红',
        file: YAML,
        from: '      operationId: healthReady',
        to: '      operationId: healthReadyRenamed',
        expect: /也不在切换判据豁免清单里/,
    },
    {
        id: 'P2a 判据其实声明了 X-Client-Version ⇒ 过期豁免必须红',
        file: YAML,
        from: '  /api/v2/health/ready:\n    get:',
        to: '  /api/v2/health/ready:\n    parameters:\n      - $ref: \'#/components/parameters/ClientVersion\'\n    get:',
        expect: /其实声明了 X-Client-Version/,
    },
    {
        id: 'P2b 判据的 503 改回统一信封 ⇒ 过期豁免必须红',
        file: YAML,
        from: "        '503':\n          description: 未就绪或分组缺失。响应体形状与 200 相同 —— 这是探测端点，状态即载荷，不套 Error 信封\n          content:\n            application/json:\n              schema: { $ref: '#/components/schemas/ReadinessView' }",
        to: "        '503': { $ref: '#/components/responses/ServiceUnavailable' }",
        expect: /已不再返回非信封的 4xx\/5xx/,
    },
    {
        id: 'P3 把 public 登记删掉 ⇒ bearer 那条必须红',
        file: SPEC,
        from: "const PUBLIC_OPERATIONS = ['authRegister', 'authLogin', 'authRefresh', 'wechatPayCallback', 'tianquePayCallback',\n    ...CUTOVER_PROBE_OPERATIONS]",
        to: "const PUBLIC_OPERATIONS = ['authRegister', 'authLogin', 'authRefresh', 'wechatPayCallback', 'tianquePayCallback']",
        expect: /必须声明鉴权/,
    },
];

function run() {
    return spawnSync('pnpm', ['-C', 'packages/api-contract', 'test'],
        { cwd: REPO, encoding: 'utf8', shell: true, maxBuffer: 64 * 1024 * 1024 });
}

const originals = new Map();
const snapshotOf = (file) => {
    if (!originals.has(file)) originals.set(file, fs.readFileSync(file));
    return originals.get(file);
};
let detected = 0;
let broken = 0;
let crashed = false;

try {
    for (const mutation of MUTATIONS) {
        snapshotOf(mutation.file);
        const source = fs.readFileSync(mutation.file, 'utf8');
        const from = fit(source, mutation.from);
        if (!source.includes(from)) {
            console.log(`探针失效: ${mutation.id} —— 锚点在 ${path.basename(mutation.file)} 里找不到`);
            broken++;
            continue;
        }
        if (source.split(from).length > 2) {
            console.log(`探针失效: ${mutation.id} —— 锚点命中多处，无法确认改的是哪一处`);
            broken++;
            continue;
        }
        fs.writeFileSync(mutation.file, source.replace(from, fit(source, mutation.to)));
        const result = run();
        const output = `${result.stdout || ''}${result.stderr || ''}`;
        if (result.error || result.status === null) {
            console.log(`探针失效: ${mutation.id} —— vitest 没跑起来（${result.error ? result.error.message : 'signal'}）`);
            broken++;
            crashed = true;
        } else if (result.status === 0) {
            console.log(`漏检: ${mutation.id} —— 变异后测试仍然全绿，说明这条豁免判据是装饰`);
            broken++;
        } else if (!mutation.expect.test(output)) {
            console.log(`红了但不对题: ${mutation.id} —— 没看到期望的判据原文，可能撞到了别的断言`);
            broken++;
        } else {
            console.log(`检出: ${mutation.id}`);
            detected++;
        }
        fs.writeFileSync(mutation.file, originals.get(mutation.file));
    }
} catch (failure) {
    crashed = true;
    console.log(`驱动中断: ${failure.message}`);
} finally {
    for (const [file, bytes] of originals) {
        fs.writeFileSync(file, bytes);
        const same = Buffer.compare(fs.readFileSync(file), bytes) === 0;
        console.log(`${same ? '已还原' : '还原失败'}: ${path.relative(REPO, file).replace(/\\/g, '/')}`);
        if (!same) broken++;
    }
}

console.log(`\n豁免清单鉴别力 ${detected}/${MUTATIONS.length} 条按期望检出，探针失效/未还原 ${broken} 项`);
if (crashed) console.log('（驱动本轮有中断项：本次结论不成立）');
process.exit(broken === 0 && !crashed ? 0 : 1);
