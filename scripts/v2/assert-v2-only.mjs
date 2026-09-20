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
    join('apps', 'admin', 'src', 'v2'),
    join('apps', 'mini-program', 'src', 'v2'),
    join('packages', 'api-contract'),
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
        pattern: /["'`(]\/v1\/[a-z0-9_/-]+/gi,
        message: '出现 /v1 业务路由',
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
        pattern: /(^|[\s>/-])(cd\s+server\b|\.\/server\/|module>feige-(common|service|web)\b|apps\/admin\/src\/api\/modules)/gm,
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

function record(rel, ruleId, line, text) {
    if (exempt(rel, ruleId)) {
        exempted += 1;
        return;
    }
    hits.push({ rule: ruleId, file: rel, line, text });
}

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
        if (rel.startsWith('server/') || rel.startsWith('apps/admin/src/api/') || rel.startsWith('apps/mini-program/src/')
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
        const lines = content.split('\n');
        lines.forEach((line, index) => {
            if (/^\s*(\/\/|--|\*|#)\s*TODO\s*(移除|remove)/i.test(line)) {
                return;
            }
            for (const rule of RULES) {
                if (rule.appliesTo && !rule.appliesTo(rel)) {
                    continue;
                }
                rule.pattern.lastIndex = 0;
                if (rule.pattern.test(line)) {
                    record(rel, rule.id, index + 1, line.trim().slice(0, 160));
                }
            }
        });
    }
}

for (const file of ROOT_FILES) {
    const path = join(REPO, file);
    if (!existsSync(path)) {
        continue;
    }
    const content = readFileSync(path, 'utf8');
    content.split('\n').forEach((line, index) => {
        for (const rule of RULES) {
            if (rule.appliesTo && !rule.appliesTo(file)) {
                continue;
            }
            rule.pattern.lastIndex = 0;
            if (rule.pattern.test(line)) {
                record(file, rule.id, index + 1, line.trim().slice(0, 160));
            }
        }
    });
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
