#!/usr/bin/env node
/**
 * VC-175 变异检验（台账 B-1 收尾；本轮质量判据 §4-2）。
 *
 * 判据是"开写门禁"，所以变异必须落在能让门禁放行坏状态的行上。
 * 每条变异改完跑对应用例，用例必须转红；仍然绿 => 该判据是装饰，脚本自身判失败。
 *
 * 自证加载的是被变异构件：
 *  1) 锚点必须存在且在该文件内唯一，否则记为"探针失效"（不算检出）；
 *  2) 每次运行打印 surefire 的 Tests run 分母，防止"0 条测试也 BUILD SUCCESS"这类假绿
 *     （本目录 mvn-run3.txt 就是它的一次真实发生：`-Dtest` 用 + 分隔时一个用例都没跑）。
 *
 * 用法：node docs/evidence/VC-175/mutate-VC-175.mjs [--only=<id>]
 * 退出码：0 = 全部变异都被检出；1 = 有变异漏检 / 探针失效 / 文件没还原干净。
 */
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const SERVER = join(REPO, 'server-v2');
const ADAPTER = join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/config/FlywayEndpointMigrationStatusSource.java');
const CONTROLLER = join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/rest/V2ReadinessController.java');
const CONFIG = join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/config/V2WebConfiguration.java');
const PROPERTIES = join(SERVER, 'feige-web/src/main/java/com/feige/v2/web/config/V2GatewayProperties.java');
const ADAPTER_TEST = 'FlywayEndpointMigrationStatusSourceTest';
const WIRING_TEST = 'V2WebConfigurationWiringTest';
const REACH_TEST = 'V2HealthProbeReachabilityTest';
const CONTROLLER_TEST = 'V2ReadinessControllerTest';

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

/**
 * 锚点里带 \n 时，全新检出的树（core.autocrlf=true ⇒ CRLF）会"锚点没命中"，
 * 于是 A1 在开发树绿、在干净树报探针失效。按被变异文件自己的换行符落地，
 * 而不是把整个文件归一成 LF —— 后者会让"只改了那一行"这句话变成假的。
 */
function matchEol(source, snippet) {
    const eol = source.includes('\r\n') ? '\r\n' : '\n';
    return snippet.replace(/\n/g, eol);
}

const sha = (path) => createHash('sha256').update(readFileSync(path)).digest('hex').slice(0, 16);

const MUTATIONS = [
    {
        id: 'A1-失败行既计数又占head',
        file: ADAPTER,
        from: '                failed = true;\n                continue;',
        to: '                failed = true;',
        expectTest: ADAPTER_TEST,
        why: 'Flyway 的 FAILED 行 applied 也是 true：不剔掉它，head 会停在没跑成的版本上',
    },
    {
        id: 'A2-head取最小rank',
        file: ADAPTER,
        from: '            if (rank != null && (currentRank == null || rank > currentRank)) {',
        to: '            if (rank != null && currentRank == null) { //MUT',
        expectTest: ADAPTER_TEST,
        why: '取到最早那支迁移：目标版本比对会永远不通过（还好是 fail-closed 方向），但判据本身已经失真',
    },
    {
        id: 'A3-head改用版本字符串字典序',
        file: ADAPTER,
        from: '            if (rank != null && (currentRank == null || rank > currentRank)) {',
        to: '            if (migration.getVersion() != null && (currentVersion == null'
            + ' || migration.getVersion().compareTo(currentVersion) > 0)) { //MUT',
        expectTest: ADAPTER_TEST,
        why: '正是代码注释里点名的历史坑：超过 9 支迁移后 head 停在 "9"，脚本却认为已到 10',
    },
    {
        id: 'A4-PENDING也算已应用',
        file: ADAPTER,
        from: '            if (!state.isApplied()) {',
        to: '            if (false) { //MUT',
        expectTest: ADAPTER_TEST,
        why: '漏跑迁移的部署会被读成"已到 head"，切换窗口直接在旧 schema 上开写',
    },
    {
        id: 'A5-读不到历史表时放行',
        file: ADAPTER,
        from: '            return MigrationStatus.unavailable("MIGRATION_INFO_FAILED");',
        to: '            return MigrationStatus.available(null, 0, false); //MUT',
        expectTest: ADAPTER_TEST,
        why: '库连不上时判据回 200：门禁最有价值的那一刻恰好看不见',
    },
    {
        id: 'A6-多数据源时猜第一个库',
        file: ADAPTER,
        from: '        if (beans.size() > 1) {',
        to: '        if (false) { //MUT',
        expectTest: ADAPTER_TEST,
        why: '两个库只有一个到 head 时，"挑一个"就是假绿',
    },
    {
        id: 'A7-构造时不校验端点非空',
        file: ADAPTER,
        from: '        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");',
        to: '        this.endpoint = endpoint; //MUT',
        expectTest: ADAPTER_TEST,
        why: '端点由装配现场构造，"没有端点"只剩接线写错这一种可能：不校验就会变成首个请求上的 NPE/500，'
            + '而不是启动期就炸（原先这里是 NO_FLYWAY_ENDPOINT 一条运行时判据，见 A10/A12）',
    },
    {
        id: 'A8-控制器不看available',
        file: CONTROLLER,
        from: '        if (!snapshot.available()) {',
        to: '        if (false) { //MUT',
        expectTest: CONTROLLER_TEST,
        why: '"事实不可得"会带着 null 版本落到下一个分支，被只判 HTTP 的脚本读成通过',
    },
    {
        id: 'A9-控制器不看failed',
        file: CONTROLLER,
        from: '        HttpStatus status = snapshot.failed()',
        to: '        HttpStatus status = false && snapshot.failed() //MUT',
        expectTest: CONTROLLER_TEST,
        why: '有失败记录还回 200：跳版本继续，账目只能靠回滚修',
    },
    {
        id: 'A10-装配拿到上下文却传空上下文',
        file: CONFIG,
        from: '        return new FlywayEndpointMigrationStatusSource(new FlywayEndpoint(context));',
        to: '        return new FlywayEndpointMigrationStatusSource(new FlywayEndpoint( //MUT'
            + '\n                new org.springframework.context.annotation.AnnotationConfigApplicationContext()));',
        expectTest: WIRING_TEST,
        why: '装配只声明依赖不真的接线：本轮缺陷 A 的形状。换一个空上下文，参数照传、'
            + '判据却永远看不到容器里的 Flyway bean（NO_FLYWAY_BEAN 而不是 NO_APPLIED_MIGRATION）',
    },
    {
        id: 'A12-用扩大 actuator 暴露面来"修"判据',
        file: join(SERVER, 'feige-bootstrap/src/main/resources/application.yml'),
        from: '        include: health,info,prometheus,metrics',
        to: '        include: health,info,prometheus,metrics,flyway #MUT',
        expectTest: ADAPTER_TEST,
        why: '/actuator/ 在 V2GatewayProperties 的免鉴权公开集里：把 flyway 挂上 web 等于把整张迁移历史'
            + '公开。判据不吃 exposure 这件事必须由 judgeSurvivesShippedExposureList 钉住，'
            + '否则下一个人会沿着"加暴露"这条省事的路上公开面',
    },
    {
        id: 'A11-闸门bean丢掉闸门文件路径',
        file: CONFIG,
        from: '        return WriteGate.fileBacked(gateway.writeFrozen(), gateway.writeGateFile());',
        to: '        return WriteGate.fileBacked(gateway.writeFrozen(), null); //MUT',
        expectTest: WIRING_TEST,
        why: 'k8s 形态停写整条链断在这里：配置绑上了但没人读它',
    },
    {
        id: 'A12-公开集里删掉/api/v2/health/',
        file: PROPERTIES,
        from: '            "/api/v2/callbacks/", "/api/v2/health/", "/actuator/");',
        to: '            "/api/v2/callbacks/", "/actuator/"); //MUT',
        expectTest: REACH_TEST,
        why: '判据实现好了但发布机的匿名 GET 拿到 401 —— 这正是原设计路径失败的方式',
    },
    {
        id: 'A13-豁免名单里删掉/api/v2/health/',
        file: PROPERTIES,
        from: '                ? List.of("/api/v2/callbacks/", "/api/v2/health/", "/actuator/")',
        to: '                ? List.of("/api/v2/callbacks/", "/actuator/")',
        expectTest: REACH_TEST,
        why: '删掉豁免后，发布机的匿名 GET 先被版本闸门按 426 挡下：判据实现好了也读不到（k8s 探针走 /actuator，不受这条影响）',
    },
];

function runTests(testClasses) {
    const result = spawnSync('mvn', ['-B', '-ntp', '-o', 'test', '-pl', 'feige-web', '-am',
        `-Dtest=${testClasses}`, '-Dsurefire.failIfNoSpecifiedTests=false'],
    { cwd: SERVER, encoding: 'utf8', shell: true, maxBuffer: 64 * 1024 * 1024 });
    const output = `${result.stdout || ''}${result.stderr || ''}`;
    // 取最后一条 Tests run（surefire 在 Results: 下打印的总数），它才是本次实际跑到的分母。
    const last = [...output.matchAll(/Tests run: (\d+), Failures: \d+, Errors: \d+, Skipped: \d+/g)].pop();
    return {
        green: result.status === 0,
        ran: last ? Number(last[1]) : 0,
        detail: last ? last[0] : '(没有 Tests run 汇总行)',
        compiled: !/COMPILATION ERROR/.test(output),
    };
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
        const from = matchEol(original, mutation.from);
        const to = matchEol(original, mutation.to);
        if (!original.includes(from)) {
            console.log(`探针失效: ${mutation.id} 的锚点在 ${file} 里找不到 —— 变异没有落到生产代码上`);
            failed++;
            continue;
        }
        if (original.split(from).length > 2) {
            console.log(`探针失效: ${mutation.id} 的锚点在同一个文件里出现多次，无法确认改的是哪一处`);
            failed++;
            continue;
        }
        writeWithRetry(file, Buffer.from(original.replace(from, to), 'utf8'));
        const run = runTests(mutation.expectTest);
        if (!run.compiled) {
            // 编不过只证明"编译器在看"，不证明"用例有鉴别力"——VC-171 的 M1 就是这样蒙过去的。
            // 这类变异一律退回探针失效，逼实现者把它改到能落到行为上。
            console.log(`探针失效: ${mutation.id} —— 变异导致编译失败，未被任何用例在行为上检出`);
            failed++;
        } else if (run.ran === 0) {
            console.log(`探针失效: ${mutation.id} —— ${mutation.expectTest} 一条用例都没跑到，"变红"没有意义`);
            failed++;
        } else if (run.green) {
            console.log(`漏检: ${mutation.id} —— 变异后仍然全绿(${run.ran} 条)。性质：${mutation.why}`);
            failed++;
        } else {
            console.log(`检出: ${mutation.id} -> ${mutation.expectTest} 转红 [${run.detail}]`);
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
