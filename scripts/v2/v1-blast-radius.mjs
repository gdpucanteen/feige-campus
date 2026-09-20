#!/usr/bin/env node
/**
 * V1 兼容面命中计数（附录B Task 17 预演，只读、不改任何东西）。
 *
 * Task 17 的正身是"把 server/ 从默认分支删掉、server-v2 目录收敛为 server"。
 * 那一步不可逆 —— 前置的 Task 14~16 未签字之前删 V1 = 摧毁在用系统的唯一来源，
 * 所以本轮**不执行删除**，只把"删下去会连带什么"量成可复跑的数字。
 * 没有分母的删除计划，评审时只能靠感觉判断"差不多了"。
 *
 * 五类命中，每类都给"命中数 + 分母 + 清单"：
 *   V1_CODE            server/ 下的 Java 文件数（删除体量）
 *   V1_ROUTE           server/ 里出现的 /v1 业务路由（去重）
 *   V1_CLIENT_CALL     V1/V2 交付面之外含 /v1 字面量的文件（切换后这些调用方拿 426，必须先强更）。
 *                      命中清单含门禁脚本自身（assert-v2-only 之类以 /v1 为搜索词），
 *                      刻意不做文件名豁免：豁免表会成为下一个"看起来干净"的假绿，交人工分诊。
 *   V1_BUILD_REF       仍指向 server/ 的构建与部署描述符（删目录会连带构建失败的位置）
 *   V1_TABLE_NOT_IN_V2 V1 清点表里在 V2 schema 中没有同名表的表。
 *                      注意读法：同名缺失 != 未映射 —— V1 全线 bbs_* 前缀、V2 用语义名，
 *                      映射决策在 MIGRATION-MATRIX.md。这个数说的是"逐表导入没有一张能靠改名糊过去"。
 *
 * 用法：
 *   node scripts/v2/v1-blast-radius.mjs              人读
 *   node scripts/v2/v1-blast-radius.mjs --json       机器读
 *   node scripts/v2/v1-blast-radius.mjs --gate       V1_CLIENT_CALL / V1_BUILD_REF 未清零则退出码 1
 *   node scripts/v2/v1-blast-radius.mjs --selftest   坏样本自检：每条计数与分母都必须能失败
 */
import { mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const SKIP_DIRS = new Set(['node_modules', '.git', 'target', 'dist', 'build', 'coverage', '.m2', '.next', 'out']);
const SOURCE_EXT = new Set(['.java', '.ts', '.tsx', '.js', '.mjs', '.cjs', '.vue', '.yml', '.yaml',
    '.json', '.sh', '.ps1', '.conf', '.xml', '.properties']);

const ROUTE_IN_V1 = /["'`](\/v1\/[A-Za-z0-9/_{}.-]*)/g;
const CLIENT_CALL = /["'`(\/]\/v1\/[A-Za-z0-9_/-]+/;
// 前置字符集必须含 `/`：compose/Dockerfile 里最常见的写法就是 `../server/feige-web`，
// 少一个 `/` 会把整类构建引用漏掉（本仓的第一版就漏了，靠 --selftest 抓回来的）。
const BUILD_REF = /(^|[\s"'>=(/])server\/(feige-|pom\.xml|Dockerfile|src\/)/;
const MIGRATION_FILE = /\/db\/migration\/V\d+__[^/]+\.sql$/;

function* walk(directory) {
    let entries;
    try {
        entries = readdirSync(directory, { withFileTypes: true });
    } catch {
        return;
    }
    for (const entry of entries) {
        if (SKIP_DIRS.has(entry.name)) continue;
        const path = join(directory, entry.name);
        if (entry.isDirectory()) yield* walk(path);
        else if (entry.isFile()) yield path;
    }
}

function text(path) {
    try {
        return readFileSync(path, 'utf8');
    } catch {
        return '';
    }
}

/** 路径归一：Windows 反斜杠会让下面的 startsWith 判断静默失配，本仓已有先例。 */
function repoPath(root, path) {
    return relative(root, path).split(sep).join('/');
}

function isDir(path) {
    try {
        return statSync(path).isDirectory();
    } catch {
        return false;
    }
}

export function measure(root) {
    const javaFiles = isDir(join(root, 'server'))
        ? [...walk(join(root, 'server'))].filter((path) => path.endsWith('.java'))
        : [];
    const v1Java = javaFiles.length;

    const routes = new Set();
    for (const file of javaFiles) {
        for (const match of text(file).matchAll(ROUTE_IN_V1)) {
            routes.add(match[1].replace(/\/+$/, '') || '/v1');
        }
    }

    const outside = [...walk(root)].filter((path) => {
        const rel = repoPath(root, path);
        if (rel.startsWith('server/')) return false;
        if (rel.startsWith('server-v2/')) return false;
        // 决策文档与审计台账里出现 /v1 与 server/ 是"禁止性文字"和事实描述，不是调用方。
        if (rel.startsWith('docs/')) return false;
        if (rel.startsWith('audit-evidence/')) return false;
        if (rel.startsWith('audit-findings/')) return false;
        const dot = rel.lastIndexOf('.');
        return dot >= 0 && SOURCE_EXT.has(rel.slice(dot));
    }).filter((path) => repoPath(root, path) !== 'scripts/v2/v1-blast-radius.mjs');

    const clientCallers = [];
    const buildRefs = [];
    for (const path of outside) {
        const rel = repoPath(root, path);
        const content = text(path);
        if (CLIENT_CALL.test(content)) clientCallers.push(rel);
        if (BUILD_REF.test(content)) buildRefs.push(rel);
    }

    const migrationFiles = isDir(join(root, 'server-v2'))
        ? [...walk(join(root, 'server-v2'))].filter((path) => MIGRATION_FILE.test(repoPath(root, path)))
        : [];
    const v2Tables = new Set();
    for (const file of migrationFiles) {
        const sql = text(file);
        for (const match of sql.matchAll(/CREATE TABLE(?: IF NOT EXISTS)?\s+`?([A-Za-z0-9_]+)`?/gi)) {
            v2Tables.add(match[1].toLowerCase());
        }
        // 迁移里对已有表做过 ALTER，也算"该表在 V2 侧有落点"，否则 ETL 范围会被高估。
        for (const match of sql.matchAll(/ALTER TABLE\s+`?([A-Za-z0-9_]+)`?/gi)) {
            v2Tables.add(match[1].toLowerCase());
        }
    }

    const unmapped = [];
    let inventoryRows = 0;
    for (const line of text(join(root, 'docs/architecture-v2/inventory/tables.tsv')).split(/\r?\n/).slice(1)) {
        const table = line.split('\t')[0];
        if (!table || !/^[A-Za-z0-9_]+$/.test(table)) continue;
        inventoryRows++;
        if (!v2Tables.has(table.toLowerCase())) unmapped.push(table);
    }

    return {
        V1_CODE: { count: v1Java, denominator: v1Java, hits: [] },
        V1_ROUTE: { count: routes.size, denominator: v1Java, hits: [...routes].sort() },
        V1_CLIENT_CALL: { count: clientCallers.length, denominator: outside.length, hits: clientCallers.sort() },
        V1_BUILD_REF: { count: buildRefs.length, denominator: outside.length, hits: buildRefs.sort() },
        V1_TABLE_NOT_IN_V2: { count: unmapped.length, denominator: inventoryRows, hits: unmapped.sort() },
    };
}

function put(root, rel, content) {
    const path = join(root, rel);
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, content, 'utf8');
}

/**
 * 坏样本自检。
 *
 * 这里产出的每个数字都会被拿去做删除决策，所以它自己必须能失败。
 * 除了断言命中数，还同时断言分母：漏掉分母的话，"命中 0 / 分母 0"也能假装绿灯。
 * 末尾还有一条反向用例：把 V1 树整个抹掉之后 V1_ROUTE 必须归零，
 * 否则说明扫描面根本没有绑在 server/ 上，命中数是从别处数出来的。
 */
function selfTest() {
    const root = mkdtempSync(join(tmpdir(), 'v1-blast-'));
    try {
        put(root, 'server/src/main/java/com/feige/api/ContentController.java',
            '@GetMapping("/v1/content/list")\n@PostMapping("/v1/content/publish")\n');
        put(root, 'server/src/main/java/com/feige/api/AiController.java',
            '@RequestMapping("/v1/ai")\n');
        put(root, 'apps/mini-program/src/api/content.ts', "request('/v1/content/list')\n");
        put(root, 'apps/admin/src/api/legacy.ts', "http.get('/v1/admin/users')\n");
        put(root, 'docker-v2/docker-compose.yml', 'build: ../server/feige-web\n');
        put(root, '.github/workflows/ci.yml', 'working-directory: server/feige-service\n');
        put(root, 'docs/architecture-v2/inventory/tables.tsv',
            'table\tentity_class\tmapper_file\thas_school_id\thas_deleted\tcreated_by_migration\n'
            + 'bbs_content\tX\tY\tyes\tno\tV1__baseline.sql\n'
            + 'bbs_orphan\tX\tY\tyes\tno\tV1__baseline.sql\n');
        put(root, 'server-v2/feige-bootstrap/src/main/resources/db/migration/V1__base.sql',
            'CREATE TABLE bbs_content (id BIGINT);\nALTER TABLE bbs_orphan ADD COLUMN x INT;\n');
        put(root, 'server-v2/feige-bootstrap/src/main/resources/db/migration/rollback/U1__base.sql',
            'DROP TABLE bbs_content;\n');   // 回滚脚本不得参与表名统计

        const measured = measure(root);
        const problems = [];
        const expect = (id, count, denominator) => {
            const actual = measured[id];
            if (!actual) { problems.push(`${id} 未产出计数`); return; }
            if (actual.count !== count) problems.push(`${id} 命中 ${actual.count}，期望 ${count}`);
            if (actual.denominator !== denominator) {
                problems.push(`${id} 分母 ${actual.denominator}，期望 ${denominator}（分母变了说明扫描面变了，命中数不可信）`);
            }
        };
        expect('V1_CODE', 2, 2);            // server/ 下两个 java 文件
        expect('V1_ROUTE', 3, 2);          // /v1/content/list, /v1/content/publish, /v1/ai
        expect('V1_CLIENT_CALL', 2, 4);    // 两个前端文件；compose 与 ci.yml 不含 /v1，不得被顺带数进来
        expect('V1_BUILD_REF', 2, 4);      // compose 与 ci.yml；前端文件不含 server/ 路径
        expect('V1_TABLE_NOT_IN_V2', 0, 2); // 两张表分别被 CREATE / ALTER 覆盖 => ETL 范围不得虚高

        // 反向用例：扫描面必须绑在 server/ 与 inventory 上
        rmSync(join(root, 'server'), { recursive: true, force: true });
        const stripped = measure(root);
        if (stripped.V1_ROUTE.count !== 0) {
            problems.push(`删掉 server/ 之后 V1_ROUTE 仍数到 ${stripped.V1_ROUTE.count}：命中数不是从 V1 树数出来的`);
        }
        rmSync(join(root, 'docs'), { recursive: true, force: true });
        if (measure(root).V1_TABLE_NOT_IN_V2.denominator !== 0) {
            problems.push('删掉 inventory 之后 V1_TABLE_NOT_IN_V2 分母仍非 0：逐表面没有绑在清点表上');
        }
        return { problems, measured };
    } finally {
        rmSync(root, { recursive: true, force: true });
    }
}

const args = process.argv.slice(2);
if (args.includes('--selftest')) {
    const { problems, measured } = selfTest();
    for (const [id, value] of Object.entries(measured)) {
        console.log(`  ${id.padEnd(20)} 命中 ${value.count} / 分母 ${value.denominator}`);
    }
    if (problems.length) {
        console.log(`[v1-blast-radius] --selftest 失败 ${problems.length} 项：\n  ` + problems.join('\n  '));
        process.exit(1);
    }
    console.log('[v1-blast-radius] --selftest 通过：5 类计数与分母均可失败，2 条反向用例已验扫描面绑定');
    process.exit(0);
}

const report = measure(REPO);
if (args.includes('--json')) {
    console.log(JSON.stringify(report, null, 2));
} else {
    console.log('[v1-blast-radius] Task 17 预演：删除 server/ 的连带面（本轮不执行删除）');
    for (const [id, value] of Object.entries(report)) {
        console.log(`\n${id}: 命中 ${value.count} / 分母 ${value.denominator}`);
        for (const hit of value.hits.slice(0, 40)) console.log(`    ${hit}`);
        if (value.hits.length > 40) console.log(`    … 其余 ${value.hits.length - 40} 条见 --json`);
    }
}
if (args.includes('--gate') && (report.V1_CLIENT_CALL.count > 0 || report.V1_BUILD_REF.count > 0)) {
    console.log('\n[v1-blast-radius] 仍存在客户端调用与构建引用，Task 17 不得开工。');
    process.exit(1);
}
