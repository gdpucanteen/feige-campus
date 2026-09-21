#!/usr/bin/env node
/**
 * V2 Schema Catalog 门禁（主执行文档 附录A §5.1 第 6 条 / 附录B Task 3）。
 *
 * 静态解析 server-v2 的全部 Flyway 迁移，不连数据库即可拦截：
 *   1) 迁移版本断裂 / 命名不合规 / 缺 rollback；
 *   2) 建表未在 schema_catalog 登记，或重复登记；
 *   3) TENANT_OWNED 缺 tenant_id 或 tenant_id 可空（跨校越权的根因）；
 *   4) GLOBAL / USER_OWNED 出现 NOT NULL tenant_id（租户拦截器误收窄）；
 *   5) 可空 tenant_id 未写 tenant_nullable_reason；
 *   6) append_only 表带 deleted_at / updated_at（事实可被改写）；
 *   7) 账务与审计事实表未登记为 append_only；
 *   8) pii_columns 与实际 *_ciphertext 列不一致（漏登记即 PII 脱敏门禁失效），或登记了不存在的列；
 *   9) created_by_migration 指向的文件里其实没有该 CREATE TABLE。
 *
 * 退出码非 0 即阻断合并。
 */
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const MIGRATION_DIR = join(REPO, 'server-v2', 'feige-bootstrap', 'src', 'main', 'resources', 'db', 'migration');
const ROLLBACK_DIR = join(MIGRATION_DIR, 'rollback');
const CATALOG_TABLE = 'schema_catalog';
const CLASSIFICATIONS = new Set(['TENANT_OWNED', 'USER_OWNED', 'GLOBAL', 'CROSS_TENANT_READ_MODEL']);
const MONEY_TABLES_MUST_BE_APPEND_ONLY = ['money_ledger_entry', 'payment_callback_inbox'];
const CIPHERTEXT_SUFFIX = '_ciphertext';

/**
 * 孤儿表门禁：迁移里 CREATE TABLE 出来的表，server-v2 的主代码里连表名字面量都不出现。
 *
 * 为什么要单独判：本门禁其余 9 条问的都是"建出来的表登记得对不对"，分母是 schema 自身。
 * 于是 `110 表 / problems=0` 会被读成"这些表所代表的能力已交付"，而实际有 20 张表没有任何
 * 读写方——其中 activity_signup/lottery_draw/party_group/clock_in_record/score_entry/
 * board_moderator/vip_subscription/entitlement_grant 对应的正是主文档 §5 要求、V2 还没实现的功能。
 * 表建了 = 迁移完成，不等于功能存在。
 *
 * 判据：表名字面量（snake_case）或它的 PascalCase/camelCase 形态出现在任一非 test 的 .java 里即算有引用。
 * 2026-09-21 实测时按三种形态逐一复核过，并对四条"看着像换了落点"的单独确认了替身表真实存在
 * （settlement_record / commerce_settlement_command / token_revocation / outbox_event.replay_of 列）。
 */
const MAIN_CODE_ROOT = join(REPO, 'server-v2');

/** 登记表：每条写明"为什么没人引用"。只许降不许涨，目标见 ORPHAN_MAXIMUM 注释。 */
const ORPHAN_EXEMPT_WITH_REASON = new Map([
    // —— 实现换了落点，本表冗余：需 DBA 判定"删表"还是"补写入"，不得留在库里当既成事实 ——
    ['errand_settlement_fact', '冗余：骑手结算事实落在 settlement_record + commerce_settlement_command（两表真实存在且被引用），本表零引用 → 待 DBA 定删表'],
    ['secondhand_settlement_fact', '冗余：同上，二手结算走 settlement_record → 待 DBA 定删表'],
    ['session_family_revocation', '冗余：Refresh Token 重放吊销落在 token_revocation（真实存在且被引用），本表零引用 → 待 DBA 定删表'],
    ['event_replay_request', '冗余：事件重放落点是 outbox_event 的 replay_of/replayed_at/replayed_by 三列（V5:70），本表零引用 → 待 DBA 定删表'],
    // —— 随主文档 Task 14 作废（V1 为纯演示数据，无历史 ETL；口径见 GAP-DISPATCH §A）——
    ['historical_id_map', 'ETL作废：Task 3 要求的映射审计表；Task 14 已作废（V1 纯演示数据）⇒ 随 A-17 一并归档或删除'],
    ['import_batch', 'ETL作废：批次表，Task 14 作废后无写入方 ⇒ 随 A-17 一并归档或删除'],
    ['import_table_checkpoint', 'ETL作废：逐表断点表，同上'],
    ['import_variance', 'ETL作废：差异登记表，同上'],
    // —— 主文档 §5 要求、V2 未实现（缺的是功能不是表）：GAP-DISPATCH B-3 ——
    ['activity_signup', '未实现：活动报名无领域类无路由，POST /api/v2/admin/activities 是 503（GAP-DISPATCH B-3）'],
    ['board_moderator', '未实现：版主管理无 BoardApplicationService，POST /api/v2/admin/boards 是 503'],
    ['clock_in_record', '未实现：签到/打卡在 V2 零实现（§5 活动族）'],
    ['entitlement_grant', '未实现：权益发放无任何写入口，与 vip_subscription 同族'],
    ['feed_rank_bucket', '未实现：feed 走游标直查 MySQL，热门/推荐排序桶无写入方（§5 板块/热门/推荐）'],
    ['lottery_draw', '未实现：抽奖在 V2 零实现（§5 活动族）'],
    ['party_group', '未实现：组局在 V2 零实现（§5 活动族）'],
    ['party_member', '未实现：组局成员，同上'],
    ['score_entry', '未实现：积分流水。SCORE 科目与 SCORE_REDEEM 结算类型都在，但除枚举/规划器外无用例驱动'],
    ['vip_subscription', '未实现：VIP 权益。表在、VIP_PURCHASE 结算类型在，零调用方 ⇒ 买了不发权益'],
    // —— 能力面缺口（不是表的问题，是上游没接）——
    ['job_run_history', '未接线：Task 6 要求 durable job 历史，实现只留当前 run，本表零写入'],
    ['sms_verification_code', '未接线：V2 无短信通道，管理员二次因子走 TOTP（AdminMfaService）；本表是短信登录的预留位'],
]);

/**
 * 棘轮上限：只许降。2026-09-21 新增本检查时实测 20 条（10 未实现 / 4 冗余 / 4 随 Task 14 作废 / 2 未接线）。
 * 目标不是"降到 0"而是各归各位：冗余与作废的删表、未实现的补功能，两条路径都会让本数字下降。
 */
const ORPHAN_MAXIMUM = 20;


const problems = [];
const fail = (rule, table, message) => problems.push({ rule, table, message });

function stripSqlComments(sql) {
    return sql.replace(/^\s*--.*$/gm, '');
}

function splitTopLevel(definitionBlock) {
    const parts = [];
    let depth = 0;
    let current = '';
    let quote = null;
    for (const ch of definitionBlock) {
        if (quote) {
            current += ch;
            if (ch === quote) {
                quote = null;
            }
            continue;
        }
        if (ch === "'" || ch === '"') {
            quote = ch;
            current += ch;
        } else if (ch === '(') {
            depth++;
            current += ch;
        } else if (ch === ')') {
            depth--;
            current += ch;
        } else if (ch === ',' && depth === 0) {
            parts.push(current);
            current = '';
        } else {
            current += ch;
        }
    }
    parts.push(current);
    return parts;
}

function parseCreateTables(sql, file) {
    const body = stripSqlComments(sql);
    const tables = new Map();
    const pattern = /CREATE TABLE\s+`?([a-z0-9_]+)`?\s*\(([\s\S]*?)\n\)\s*ENGINE/gi;
    for (const match of body.matchAll(pattern)) {
        const name = match[1];
        const definitions = splitTopLevel(match[2])
            .map((line) => line.replace(/\s+/g, ' ').trim())
            .filter((line) => line.length > 0 && !/^(PRIMARY KEY|UNIQUE KEY|KEY|CONSTRAINT|INDEX|FOREIGN KEY)\b/i.test(line));
        const columns = definitions.map((line) => {
            const [, column, rest] = /^`?([a-z0-9_]+)`?\s+(.*)$/i.exec(line) ?? [];
            return { name: column, type: (rest ?? '').toUpperCase(), notNull: (rest ?? '').includes('NOT NULL') };
        }).filter((column) => column.name);
        if (tables.has(name)) {
            fail('DUP_TABLE', name, `${file} 中重复建表`);
        }
        tables.set(name, { file, columns });
    }
    return tables;
}

function splitValues(row) {
    const cells = [];
    let current = '';
    let quote = null;
    for (let i = 0; i < row.length; i++) {
        const ch = row[i];
        if (quote) {
            if (ch === quote && row[i - 1] !== '\\') {
                quote = null;
            }
            current += ch;
        } else if (ch === "'" || ch === '"') {
            quote = ch;
            current += ch;
        } else if (ch === ',') {
            cells.push(current.trim());
            current = '';
        } else {
            current += ch;
        }
    }
    cells.push(current.trim());
    return cells;
}

function unquote(cell) {
    if (/^'.*'$/.test(cell)) {
        return cell.slice(1, -1).replace(/\\'/g, "'");
    }
    return cell === 'NULL' ? null : cell;
}

function parseCatalog(sql, file) {
    const body = stripSqlComments(sql);
    const entries = [];
    const pattern = new RegExp(`INSERT INTO ${CATALOG_TABLE}\\s*\\(([^)]*)\\)\\s*VALUES([\\s\\S]*?);`, 'gi');
    for (const statement of body.matchAll(pattern)) {
        const columns = statement[1].split(',').map((column) => column.trim());
        const tuples = statement[2].match(/\(([^()]|\([^()]*\))*\)/g) ?? [];
        for (const tuple of tuples) {
            const cells = splitValues(tuple.slice(1, -1));
            if (cells.length !== columns.length) {
                fail('CATALOG_ARITY', file, `登记行列数 ${cells.length} 与列清单 ${columns.length} 不一致：${tuple.slice(0, 60)}`);
                continue;
            }
            const row = Object.fromEntries(columns.map((column, index) => [column, unquote(cells[index])]));
            entries.push({ ...row, file });
        }
    }
    return entries;
}

function migrationFiles(dir) {
    if (!existsSync(dir)) {
        throw new Error(`迁移目录不存在: ${dir}`);
    }
    return readdirSync(dir)
        .filter((name) => /^V\d+__[^/]+\.sql$/.test(name))
        .sort((a, b) => Number(/^V(\d+)__/.exec(a)[1]) - Number(/^V(\d+)__/.exec(b)[1]));
}

function checkVersionContinuity(files) {
    const versions = files.map((name) => Number(/^V(\d+)__/.exec(name)[1]));
    versions.forEach((version, index) => {
        if (version !== index + 1) {
            fail('FLYWAY_SEQUENCE', files[index], `版本断裂：期望 V${index + 1}，实际 V${version}`);
        }
    });
    return versions;
}

function checkRollback(files, tables) {
    if (!existsSync(ROLLBACK_DIR)) {
        fail('ROLLBACK_MISSING', 'rollback/', 'V2 每个迁移必须提供 rollback/U*.sql');
        return;
    }
    const existing = new Set(readdirSync(ROLLBACK_DIR).filter((name) => /^U\d+__[^/]+\.sql$/.test(name)));
    for (const name of files) {
        const version = Number(/^V(\d+)__/.exec(name)[1]);
        const rollbackName = `U${version}__${name.replace(/^V\d+__/, '')}`;
        if (!existing.has(rollbackName)) {
            fail('ROLLBACK_MISSING', name, `缺少 rollback/${rollbackName}`);
            continue;
        }
        const rollback = stripSqlComments(readFileSync(join(ROLLBACK_DIR, rollbackName), 'utf8'));
        const dropped = new Set([...rollback.matchAll(/DROP TABLE(?: IF EXISTS)?\s+`?([a-z0-9_]+)`?/gi)].map((m) => m[1]));
        const createdHere = [...tables.entries()].filter(([, meta]) => meta.file === name).map(([t]) => t);
        for (const table of createdHere) {
            if (!dropped.has(table)) {
                fail('ROLLBACK_INCOMPLETE', table, `${name} 建的表未在 ${rollbackName ? `U${version}` : ''} 中 DROP`);
            }
        }
    }
}

const files = migrationFiles(MIGRATION_DIR);
const versions = checkVersionContinuity(files);
const tables = new Map();
const catalog = [];
for (const name of files) {
    const sql = readFileSync(join(MIGRATION_DIR, name), 'utf8');
    for (const [table, meta] of parseCreateTables(sql, name)) {
        tables.set(table, meta);
    }
    catalog.push(...parseCatalog(sql, name));
}

if (tables.size === 0) {
    fail('PARSE', '*', '未解析到任何 CREATE TABLE，检查解析器是否失效');
}
if (!tables.has(CATALOG_TABLE)) {
    fail('PARSE', CATALOG_TABLE, 'schema_catalog 自身未建立');
}

const byTable = new Map();
for (const entry of catalog) {
    if (!entry.table_name) {
        fail('CATALOG_SHAPE', entry.file, '登记行缺少 table_name');
        continue;
    }
    if (byTable.has(entry.table_name)) {
        fail('CATALOG_DUP', entry.table_name, '同一张表登记了多次');
        continue;
    }
    byTable.set(entry.table_name, entry);
}

for (const table of tables.keys()) {
    if (table === CATALOG_TABLE) {
        continue;
    }
    if (!byTable.has(table)) {
        fail('CATALOG_MISSING', table, '未声明租户分类（TENANT_OWNED/USER_OWNED/GLOBAL/CROSS_TENANT_READ_MODEL）');
    }
}
for (const [table, entry] of byTable) {
    if (!tables.has(table)) {
        fail('CATALOG_ORPHAN', table, '登记了不存在的表');
        continue;
    }
    if (!CLASSIFICATIONS.has(entry.classification)) {
        fail('CATALOG_CLASS', table, `非法分类 ${entry.classification}`);
        continue;
    }
    const columns = tables.get(table).columns;
    const tenant = columns.find((column) => column.name === (entry.tenant_column ?? 'tenant_id'));
    const tenantAny = columns.find((column) => column.name === 'tenant_id');
    if (entry.classification === 'TENANT_OWNED') {
        if (!tenantAny || !tenantNotNull(tenantAny)) {
            fail('TENANT_STRICT', table, 'TENANT_OWNED 必须有 tenant_id NOT NULL');
        }
        if (!entry.tenant_column) {
            fail('TENANT_COLUMN', table, 'TENANT_OWNED 必须显式写明 tenant_column');
        }
        if (!/tenant/i.test(columns.map((c) => c.name).join(','))) {
            fail('TENANT_COLUMN', table, '登记了 tenant_column 但表中无租户列');
        }
    } else if (entry.classification === 'USER_OWNED' || entry.classification === 'GLOBAL') {
        if (tenantAny && tenantNotNull(tenantAny)) {
            fail('TENANT_OVERNARROW', table,
                `${entry.classification} 表的 tenant_id 必须可空或不存在，否则查询会被误收窄/跨校语义错`);
        }
        if (tenantAny && !entry.tenant_nullable_reason) {
            fail('TENANT_REASON', table, '出现可空 tenant_id 必须写明用途（审计归属 vs 安全收窄）');
        }
        if (entry.classification === 'USER_OWNED' && !entry.owner_column) {
            fail('OWNER_COLUMN', table, 'USER_OWNED 必须写明归属列');
        }
    } else if (entry.classification === 'CROSS_TENANT_READ_MODEL') {
        if (!entry.tenant_column) {
            fail('READ_MODEL', table, '跨校读模型必须显式声明租户列以便审计');
        }
        if (!entry.retention_days) {
            fail('READ_MODEL', table, '读模型必须声明保留期（可重建，不得无限膨胀）');
        }
    }

    const appendOnly = entry.append_only === '1' || entry.append_only === 1;
    if (appendOnly) {
        for (const forbidden of ['deleted_at', 'updated_at']) {
            if (columns.some((column) => column.name === forbidden)) {
                fail('APPEND_ONLY', table, `append_only 表不得有 ${forbidden} 列`);
            }
        }
    }
    if (MONEY_TABLES_MUST_BE_APPEND_ONLY.includes(table) && !appendOnly) {
        fail('MONEY_IMMUTABLE', table, '资金事实表必须登记为 append_only');
    }

    const actualPii = columns.filter((column) => column.name.endsWith(CIPHERTEXT_SUFFIX)).map((column) => column.name);
    const declared = (entry.pii_columns ?? '').split(',').map((token) => token.trim()).filter(Boolean);
    for (const column of actualPii) {
        if (!declared.includes(column)) {
            fail('PII_UNDECLARED', table, `密文列 ${column} 未登记进 pii_columns，脱敏门禁会漏检`);
        }
    }
    for (const column of declared) {
        if (!columns.some((existing) => existing.name === column)) {
            fail('PII_PHANTOM', table, `pii_columns 登记的 ${column} 在表中不存在`);
        }
    }
    const source = tables.get(table).file;
    if (entry.created_by_migration !== source) {
        fail('CATALOG_SOURCE', table, `created_by_migration=${entry.created_by_migration} 但实际建表于 ${source}`);
    }
    if (!entry.owner_team || !/^[a-z]+$/.test(entry.owner_team ?? '')) {
        fail('OWNER_TEAM', table, '必须登记 owner_team');
    }
}

function tenantNotNull(column) {
    return column.notNull;
}

checkRollback(files, tables);

/** 读 server-v2 的全部非 test Java 源码，拼成一个大文本给孤儿表判据用。 */
function collectMainJavaSource(root) {
    const chunks = [];
    for (const entry of readdirSync(root, { withFileTypes: true })) {
        const path = join(root, entry.name);
        if (entry.isDirectory()) {
            if (entry.name === 'target' || entry.name === 'node_modules' || entry.name === '.git') continue;
            if (/[\\/]src[\\/]test[\\/]/.test(path)) continue;
            chunks.push(...collectMainJavaSource(path));
        } else if (entry.name.endsWith('.java')) {
            chunks.push(readFileSync(path, 'utf8'));
        }
    }
    return chunks;
}

function toPascalCase(name) {
    return name.split('_').map((part) => part.charAt(0).toUpperCase() + part.slice(1)).join('');
}

function findOrphanTables(tableNames, source) {
    const orphans = [];
    for (const name of tableNames) {
        if (name === CATALOG_TABLE) continue;
        const pascal = toPascalCase(name);
        const camel = pascal.charAt(0).toLowerCase() + pascal.slice(1);
        // 表名字面量（SQL 串里）或 jOOQ/实体侧的 Pascal/camel 形态，任一出现即算有人在用。
        if (!new RegExp(`\\b(?:${name}|${pascal}|${camel})\\b`).test(source)) orphans.push(name);
    }
    return orphans;
}

const mainJavaChunks = collectMainJavaSource(MAIN_CODE_ROOT);
const mainJavaSource = mainJavaChunks.join('\n');
const orphanTables = findOrphanTables([...tables.keys()], mainJavaSource);
for (const name of orphanTables) {
    if (!ORPHAN_EXEMPT_WITH_REASON.has(name)) {
        fail('ORPHAN_TABLE', name, '迁移建了表但主代码零引用、且未登记原因：补实现、删表，或登记进 ORPHAN_EXEMPT_WITH_REASON 写明是哪一种');
    }
}
for (const name of ORPHAN_EXEMPT_WITH_REASON.keys()) {
    if (!tables.has(name)) {
        fail('ORPHAN_STALE', name, '孤儿表登记里的表在迁移中已不存在，请删除该登记');
    } else if (!orphanTables.includes(name)) {
        fail('ORPHAN_STALE', name, '主代码已引用该表，请从 ORPHAN_EXEMPT_WITH_REASON 删除并把 ORPHAN_MAXIMUM 同步改小');
    }
}
if (orphanTables.length > ORPHAN_MAXIMUM) {
    fail('ORPHAN_REGRESSION', '*', `孤儿表从上限 ${ORPHAN_MAXIMUM} 涨到 ${orphanTables.length}：${orphanTables.join(', ')}`);
}

const summary = {
    migrations: versions.length,
    tables: tables.size,
    catalogRows: byTable.size,
    orphanTables: orphanTables.length,
    orphanCeiling: ORPHAN_MAXIMUM,
    mainJavaFiles: mainJavaChunks.length,
    scanRoot: 'server-v2',
    orphanKinds: Object.fromEntries((() => {
        const byKind = new Map();
        for (const name of orphanTables) {
            const kind = (ORPHAN_EXEMPT_WITH_REASON.get(name) ?? '未登记').split('：')[0];
            byKind.set(kind, (byKind.get(kind) ?? 0) + 1);
        }
        return byKind;
    })()),

    tenantOwned: [...byTable.values()].filter((e) => e.classification === 'TENANT_OWNED').length,
    global: [...byTable.values()].filter((e) => e.classification === 'GLOBAL').length,
    userOwned: [...byTable.values()].filter((e) => e.classification === 'USER_OWNED').length,
    readModel: [...byTable.values()].filter((e) => e.classification === 'CROSS_TENANT_READ_MODEL').length,
    appendOnly: [...byTable.values()].filter((e) => String(e.append_only) === '1').length,
    problems: problems.length,
};

console.log('[check-schema-catalog] ' + JSON.stringify(summary));
const kinds = Object.entries(summary.orphanKinds).map(([kind, count]) => `${kind} ${count}`).join(' / ');
console.log(`[check-schema-catalog] 孤儿表 ${summary.orphanTables}/${summary.orphanCeiling}`
    + `（分母：迁移建表 ${summary.tables} 张 × 主代码 ${summary.mainJavaFiles} 个 .java，扫描根 ${summary.scanRoot}，已排除 target 与 src/test）`
    + (summary.orphanTables ? `：${kinds}` : ''));
if (process.argv.includes('--list-orphans')) {
    for (const name of orphanTables) {
        console.log(`  · ${name} —— ${ORPHAN_EXEMPT_WITH_REASON.get(name) ?? '未登记（本条会判红）'}`);
    }
}
if (problems.length > 0) {
    for (const problem of problems) {
        console.error(`  ✗ ${problem.rule} ${problem.table}: ${problem.message}`);
    }
    console.error(`[check-schema-catalog] 失败：${problems.length} 项违规`);
    process.exit(1);
}
console.log('[check-schema-catalog] 通过：全部表分类登记且租户约束成立');
