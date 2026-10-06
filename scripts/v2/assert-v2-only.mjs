#!/usr/bin/env node
/**
 * V2-only 静态门禁（主执行文档 附录B Task 17 / §0A.1 工程硬门禁）。
 *
 * 两种模式：
 *   node scripts/v2/assert-v2-only.mjs
 *       → 只扫 V2 交付面（server-v2、两个前端的 src/v2、packages/api-contract、scripts/v2、docker-v2、
 *         k8s-v2、CI workflow、根清单文件）。这些位置必须 0 命中，今天就要成立。
 *   node scripts/v2/assert-v2-only.mjs --strict
 *       → 扫整仓（含 V1 树），这是 Task 16 完成后的交付态要求；在此之前必然报红，属预期。
 *
 * 检查项：/v1 业务路由、V1 兼容控制器/服务/DTO、旧库线上连接、旧队列消费者、dual-read/dual-write/
 * 影子流量开关、"回切旧应用"脚本、旧构建任务。
 * 白名单只有：决策文档与审计清单里的"禁止性文字"（md/tsv 文件），以及外部协议适配（支付回调映射）。
 */
import { readFileSync, readdirSync, statSync, existsSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const STRICT = process.argv.includes('--strict');


const V2_SCOPE = [
    'server-v2',
    join('apps', 'admin', 'src'),
    join('apps', 'admin', 'docker'),
    join('apps', 'mini-program', 'src'),
    join('packages', 'api-contract'),
    join('packages', 'i18n', 'src'),
    join('packages', 'ui', 'src'),
    join('scripts', 'v2'),
    'docker-v2',
    'k8s-v2',
    '.github',
];

const ROOT_FILES = ['package.json', 'pnpm-workspace.yaml', 'turbo.json'];

const SKIP_DIRS = new Set(['node_modules', '.git', 'target', 'dist', 'build', '.next', 'coverage', '.m2', '.mimosa']);
const CODE_EXT = new Set(['.java', '.ts', '.tsx', '.js', '.mjs', '.cjs', '.vue', '.yml', '.yaml', '.xml', '.sql',
    '.sh', '.ps1', '.json', '.properties', '.toml', '.dockerfile', '.conf']);

const RULES = [
    {
        id: 'V1_ROUTE',
        // 引号后允许 /api 前缀：V1 的自然复活形态是 @GetMapping("/api/v1/...")，
        // 只匹配 "/v1/..." 会把这一族整批放过（fullaudit-20261006 D-FA-060）。
        // 排除 Prometheus 查询 API 的标准端点词表（/api/v1/query|labels|series|...）——
        // 那是外部观测协议命名空间，不是本仓旧业务 V1；业务路由继续全拦。
        pattern: /["'`](?:\/api)?\/v1\/(?!query(?:_range)?\b|labels?(?:\/|\b)|series\b|alerts\b|rules\b|targets\b|status\b|metadata\b|notifications\b)[a-z0-9_/-]+/gi,
        message: '出现 /v1 业务路由',
    },
    {
        id: 'V1_COMPOSED_REQUEST',
        pattern: /\b(?:fetch|axios|request)\s*\(\s*`[^`]*\/v1\//gi,
        message: '运行时通过模板字符串拼接 V1 请求',
    },
    {
        id: 'V1_CLASS',
        pattern: /\b(V1CompatibilityController|V1[A-Z]\w*(Controller|Service|Dto|DTO|Repository)|Legacy(V1)?(Adapter|Controller|Service))\b/g,
        message: '出现 V1 兼容类名',
    },
    {
        id: 'LEGACY_DB_ONLINE',
        pattern: /jdbc:mysql:\/\/[^"'`\s]*\/(feige_campus|feige_campus_v1)\b(?!_v2)/gi,
        message: 'V2 侧存在旧库线上连接',
    },
    {
        id: 'LEGACY_QUEUE',
        pattern: /\bfeige\.(payment\.callback|es\.index|notification|dlx|ai\.[a-z.]+)\.queue\b/g,
        message: '引用旧队列消费者',
    },
    {
        id: 'LEGACY_PACKAGE_REF',
        pattern: /\bcom\.feige\.(common|service|web|api)\b/g,
        message: '依赖旧应用包',
    },
    {
        id: 'DUAL_MODE',
        pattern: /\b(dual[_-]?read|dual[_-]?write|shadow[_-]?(traffic|publish|read)|gray[_-]?fallback|fallback[_-]?to[_-]?(v1|legacy))\b/gi,
        message: '存在双跑/影子流量/回退开关',
    },
    {
        id: 'ROLLBACK_TO_V1',
        pattern: /\b(rollback[_-]?to[_-]?v1|revert[_-]?to[_-]?legacy|回切旧应用|切回\s*V1)\b/gi,
        message: '存在回切旧应用的脚本或文案',
    },
    {
        id: 'LEGACY_BUILD_TASK',
        // 用 (?![\w-]) 而不是 \b：\b 在 "server" 后遇到 "-" 也算边界 ⇒ `cd server-v2`（V2 自己的
        // 构建目录）会被判成"CI 仍指向旧后端任务"。同类：`module>feige-web-v2` 也会被放过界。
        // 由 --selftest 的干净对照抓到（2026-09-21），改前该正例是误报。
        pattern: /(^|[\s>/-])(cd\s+server(?![\w-])|\.\/server\/|module>feige-(common|service|web)(?![\w-])|apps\/admin\/src\/api\/modules)/gm,
        message: 'CI/构建仍指向旧后端任务',
        appliesTo: (file) => file.startsWith('.github') || file === 'package.json' || file === 'pnpm-workspace.yaml'
            || file === 'turbo.json' || file.endsWith('.sh') || file.endsWith('.yml') || file.endsWith('.yaml'),
    },
    {
        id: 'MISSING_REMOVE_MARKER',
        pattern: /\bcompat(ibility)?\b(?!.*REMOVE_AFTER_CUTOVER)/gi,
        message: '出现"兼容"字样但未标注 REMOVE_AFTER_CUTOVER（0A.1 要求）',
        appliesTo: (file) => file.startsWith('scripts/') && file.includes('migration'),
    },
];

function* walk(dir) {
    let entries;
    try {
        entries = readdirSync(dir);
    } catch {
        return;
    }
    for (const entry of entries) {
        const full = join(dir, entry);
        if (SKIP_DIRS.has(entry)) {
            continue;
        }
        let stats;
        try {
            stats = statSync(full);
        } catch {
            continue;
        }
        if (stats.isDirectory()) {
            yield* walk(full);
        } else if (stats.isFile()) {
            const ext = entry.slice(entry.lastIndexOf('.')).toLowerCase();
            if (CODE_EXT.has(ext) || entry === 'Dockerfile') {
                yield full;
            }
        }
    }
}

function scopeDirs() {
    if (STRICT) {
        return [REPO];
    }
    const dirs = V2_SCOPE.map((entry) => join(REPO, entry)).filter((path) => existsSync(path));
    return dirs;
}

/**
 * 显式豁免：门禁自身的定义、以及架构测试里"用来禁止 V1"的字面量。
 * 豁免必须是白名单式的（文件 + 规则 + 理由），并且会打印数量，避免"默默放过"。
 */
const EXEMPTIONS = [
    { file: 'scripts/v2/assert-v2-only.mjs', rule: '*', reason: '门禁自身的规则定义' },
    { file: /^server-v2\/feige-bootstrap\/src\/test\/java\/com\/feige\/v2\/architecture\//, rule: '*', reason: '架构门禁里作为禁止目标的字面量' },
    { file: /^packages\/api-contract\/tests\//, rule: 'V1_ROUTE', reason: '契约测试断言"不得出现 /v1"' },
    { file: /^apps\/(admin|mini-program)\/src\/v2\/.*\.spec\.ts$/, rule: 'V1_ROUTE', reason: '客户端回归测试断言旧路由被拒绝' },
    { file: /^scripts\/v2\/check-/, rule: '*', reason: '门禁脚本自身的匹配模式' },
    {
        file: 'scripts/v2/v1-blast-radius.mjs',
        rule: 'V1_ROUTE',
        reason: 'Task 17 预演脚本的 --selftest 坏样本夹具：它必须能认出 V1 痕迹，'
            + '样本本身就是被禁字符串（含反向用例：删掉 server/ 后命中必须归零）。'
            + '这里豁免的是"检测器带样本"，不是"V2 交付面允许 /v1"',
    },
];

function exempt(rel, rule) {
    return EXEMPTIONS.some((entry) => {
        const fileMatch = typeof entry.file === 'string' ? entry.file === rel : entry.file.test(rel);
        return fileMatch && (entry.rule === '*' || entry.rule === rule);
    });
}

const hits = [];
const scanned = [];
let exempted = 0;

/** 规则引擎（纯函数）：对"相对路径 + 文件内容"施加全部 RULES，返回未过滤的命中。 */
function analyzeText(rel, content) {
    const found = [];
    content.split('\n').forEach((line, index) => {
        if (/^\s*(\/\/|--|\*|#)\s*TODO\s*(移除|remove)/i.test(line)) {
            return;
        }
        for (const rule of RULES) {
            if (rule.appliesTo && !rule.appliesTo(rel)) {
                continue;
            }
            rule.pattern.lastIndex = 0;
            if (rule.pattern.test(line)) {
                found.push({ rule: rule.id, file: rel, line: index + 1, text: line.trim().slice(0, 160) });
            }
        }
    });
    return found;
}

/** 命中按豁免名单分流：kept 才计入红，dropped 只计数（不静默放过）。 */
function scan(rel, content) {
    const raw = analyzeText(rel, content);
    const kept = [];
    const dropped = [];
    for (const h of raw) {
        (exempt(h.file, h.rule) ? dropped : kept).push(h);
    }
    return { kept, dropped };
}

/**
 * --selftest：给规则引擎喂已知坏样本，断言**每条规则都能被抓到**，并配干净对照防误报。
 *
 * 为什么必须有：本门禁原先把 `--selftest` 当不认识的旗标（带不带输出逐字节相同、都 exit 0），
 * 于是"有自证"这件事是假的 —— 台账 §20 就被骗过一次。规则是 9 条正则，正则腐烂
 * （改一个字符、加一个转义）在本仓是历史 P0 来源，而这正是唯一能机器发现它的地方。
 * 夹具是内联字符串，不落磁盘、不碰仓库树。
 */
const SELFTEST = process.argv.includes('--selftest');

const BAD_FIXTURES = [
    ['server-v2/demo/src/Demo.java', '@GetMapping("/v1/users/list")\n', 'V1_ROUTE'],
    ['server-v2/demo/src/DemoApi.java', '@GetMapping("/api/v1/users/list")\n', 'V1_ROUTE'],
    ['packages/i18n/src/index.ts', 'await fetch(`${baseUrl}/v1/user/locale`)\n', 'V1_COMPOSED_REQUEST'],
    ['server-v2/demo/src/Legacy.java', 'public class V1OrderService {\n', 'V1_CLASS'],
    ['server-v2/demo/src/Db.java', 'url: jdbc:mysql://10.0.0.1:3306/feige_campus?useSSL=false\n', 'LEGACY_DB_ONLINE'],
    ['server-v2/demo/src/Mq.java', 'String q = "feige.payment.callback.queue";\n', 'LEGACY_QUEUE'],
    ['server-v2/demo/src/Imp.java', 'import com.feige.web.OrderService;\n', 'LEGACY_PACKAGE_REF'],
    ['server-v2/demo/src/Switch.java', 'feige.dual-read.enabled=true\n', 'DUAL_MODE'],
    ['server-v2/demo/src/Op.java', 'void rollback_to_v1() { }\n', 'ROLLBACK_TO_V1'],
    ['scripts/v2/build-demo.sh', 'cd server && ./mvnw package\n', 'LEGACY_BUILD_TASK'],
    ['scripts/v2/build-modules.sh', 'module>feige-web\n', 'LEGACY_BUILD_TASK'],
    ['scripts/v2/migration-x.mjs', '// V1 compatibility shim for old clients\n', 'MISSING_REMOVE_MARKER'],
];

const CLEAN_FIXTURES = [
    ['server-v2/demo/src/Ok.java', '@GetMapping("/v2/users/list")\n', 'V1_ROUTE'],
    ['packages/i18n/src/index.ts', 'await fetch(`${baseUrl}/api/v2/users/me`)\n', 'V1_COMPOSED_REQUEST'],
    ['server-v2/demo/src/V2Svc.java', 'public class V2OrderService {\n', 'V1_CLASS'],
    ['server-v2/demo/src/OkDb.java', 'url: jdbc:mysql://10.0.0.1:3306/feige_campus_v2\n', 'LEGACY_DB_ONLINE'],
    ['server-v2/demo/src/OkMq.java', 'String q = "feige.v2.payment.callback.queue";\n', 'LEGACY_QUEUE'],
    ['server-v2/demo/src/OkPkg.java', 'import com.feige.v2.web.OrderService;\n', 'LEGACY_PACKAGE_REF'],
    ['server-v2/demo/src/OkSw.java', 'feige.v2.read.enabled=true\n', 'DUAL_MODE'],
    ['scripts/v2/build-ok.sh', 'cd server-v2 && ./mvnw package\n', 'LEGACY_BUILD_TASK'],
    ['scripts/v2/build-modules-ok.sh', 'module>feige-web-v2\n', 'LEGACY_BUILD_TASK'],
    ['scripts/v2/migration-ok.mjs', '// compat 兼容层，REMOVE_AFTER_CUTOVER=2026-12-31 到期删除\n', 'MISSING_REMOVE_MARKER'],
    // 显式"TODO 移除"标注行按设计整行跳过（0A.1 的豁免形状）
    ['server-v2/demo/src/Todo.java', '// TODO 移除 v1 依赖后删除本行\n', null],
];

function runSelftest() {
    let fail = 0;
    let total = 0;
    const say = (ok, msg) => { total += 1; if (!ok) fail += 1; console.log(`${ok ? 'OK  ' : 'FAIL'} ${msg}`); };

    // 覆盖面对账：规则表里每一条都必须有坏样本，否则加一条规则就悄悄没人验过
    const covered = new Set(BAD_FIXTURES.map(([, , rule]) => rule));
    const ruleIds = RULES.map((r) => r.id);
    say(['apps/admin/src', 'apps/admin/docker', 'apps/mini-program/src', 'packages/i18n/src', 'packages/ui/src']
        .every((path) => V2_SCOPE.some((entry) => entry.replace(/\\/g, '/') === path)),
        '运行时源码、容器代理和共享客户端均属于 V2 扫描范围');
    const missing = ruleIds.filter((id) => !covered.has(id));
    say(missing.length === 0,
        `每条规则都有坏样本（规则 ${ruleIds.length} 条 / 覆盖 ${covered.size} 条`
        + (missing.length ? `，缺：${missing.join(', ')}` : '）'));

    for (const [rel, content, rule] of BAD_FIXTURES) {
        const { kept } = scan(rel, content);
        const hit = kept.filter((h) => h.rule === rule);
        say(hit.length > 0, `坏样本被抓到 ${rule}: ${rel}`);
        if (hit.length === 0) console.log(`     实际 kept=[${kept.map((h) => h.rule).join(', ') || '空'}]`);
    }
    for (const [rel, content, rule] of CLEAN_FIXTURES) {
        const { kept } = scan(rel, content);
        if (rule === null) {
            say(kept.length === 0, `干净对照不产生任何命中: ${rel}`);
            continue;
        }
        const hit = kept.filter((h) => h.rule === rule);
        say(hit.length === 0, `干净对照不误报 ${rule}: ${rel}`);
        if (hit.length) console.log(`     误报于 line ${hit[0].line}: ${hit[0].text}`);
    }
    // 豁免必须是"点名放过"而不是"整条规则失效"：同一段坏文本，换了豁免路径就该从 kept 进 dropped
    const exRel = 'scripts/v2/assert-v2-only.mjs';
    const { kept, dropped } = scan(exRel, '@GetMapping("/v1/users/list")\n');
    say(kept.length === 0 && dropped.length > 0,
        `豁免按文件+规则生效（kept=${kept.length} dropped=${dropped.length}）: ${exRel}`);

    // 条数由 say() 现算，不写进 prose —— 加/减用例时这里跟着变，文档里的数字才不会腐烂成假账
    console.log(fail
        ? `[assert-v2-only] --selftest 失败 ${fail}/${total} 项`
        : `[assert-v2-only] --selftest 通过：${total} 项断言（坏样本 ${BAD_FIXTURES.length} + 干净对照 ${CLEAN_FIXTURES.length}`
        + ` + 规则覆盖面对账 1 + 豁免生效面 1）`);
    process.exit(fail ? 1 : 0);
}

if (SELFTEST) runSelftest();

for (const dir of scopeDirs()) {
    for (const file of walk(dir)) {
        const rel = relative(REPO, file).replace(/\\/g, '/');
        if (!STRICT && rel.startsWith('docs/')) {
            continue;
        }
        if (STRICT && (rel.startsWith('docs/') || rel.startsWith('audit-findings/') || rel.startsWith('audit-evidence/'))) {
            // 决策文档与审计清单里的"禁止性文字"允许存在
            continue;
        }
        if (rel.startsWith('server/') || rel.startsWith('apps/admin/src/api/')
            || rel.startsWith('scripts/') && !rel.startsWith('scripts/v2/') || rel.startsWith('k8s/') || rel.startsWith('docker/')) {
            if (!STRICT) {
                continue;
            }
        }
        scanned.push(rel);
        let content;
        try {
            content = readFileSync(file, 'utf8');
        } catch {
            continue;
        }
        const { kept, dropped } = scan(rel, content);
        exempted += dropped.length;
        hits.push(...kept);
    }
}

for (const file of ROOT_FILES) {
    const path = join(REPO, file);
    if (!existsSync(path)) {
        continue;
    }
    const content = readFileSync(path, 'utf8');
    const { kept, dropped } = scan(file, content);
    exempted += dropped.length;
    hits.push(...kept);
}

const byRule = new Map();
for (const hit of hits) {
    byRule.set(hit.rule, (byRule.get(hit.rule) ?? 0) + 1);
}

console.log(`[assert-v2-only] mode=${STRICT ? 'strict(full-repo)' : 'v2-tree'} files_scanned=${new Set(scanned).size} hits=${hits.length} exempted=${exempted}`);
for (const [rule, count] of [...byRule.entries()].sort((a, b) => b[1] - a[1])) {
    console.log(`  ${rule}: ${count}`);
}
for (const hit of hits.slice(0, STRICT ? 40 : 60)) {
    console.error(`  ✗ ${hit.rule} ${hit.file}:${hit.line}  ${hit.text}`);
}
if (hits.length > 0) {
    console.error(STRICT
        ? '[assert-v2-only] 失败：全仓仍有 V1 可运行实现，Task 16 完成前该模式预期为红'
        : '[assert-v2-only] 失败：V2 交付面被污染，禁止合并');
    process.exit(1);
}
console.log('[assert-v2-only] 通过');
