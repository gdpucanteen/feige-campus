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

const summary = {
    migrations: versions.length,
    tables: tables.size,
    catalogRows: byTable.size,
    tenantOwned: [...byTable.values()].filter((e) => e.classification === 'TENANT_OWNED').length,
    global: [...byTable.values()].filter((e) => e.classification === 'GLOBAL').length,
    userOwned: [...byTable.values()].filter((e) => e.classification === 'USER_OWNED').length,
    readModel: [...byTable.values()].filter((e) => e.classification === 'CROSS_TENANT_READ_MODEL').length,
    appendOnly: [...byTable.values()].filter((e) => String(e.append_only) === '1').length,
    problems: problems.length,
};

console.log('[check-schema-catalog] ' + JSON.stringify(summary));
if (problems.length > 0) {
    for (const problem of problems) {
        console.error(`  ✗ ${problem.rule} ${problem.table}: ${problem.message}`);
    }
    console.error(`[check-schema-catalog] 失败：${problems.length} 项违规`);
    process.exit(1);
}
console.log('[check-schema-catalog] 通过：全部表分类登记且租户约束成立');
