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
 *
 * `--selftest`（2026-09-21 补，此前该旗标不被解析、带等于不带 = 空旗标，登记于 X-15②）：
 * 把**真实迁移集**复制到 Temp，逐条做定向破坏，端到端跑本门禁并断言"退码非 0 且点名该规则"。
 * 16 个用例 = 1 个对照（真实集必须 0 违规，否则所有破坏都无从归因）+ 15 类破坏。
 * 门禁共有 **23 条规则，本自证覆盖 14 条**：APPEND_ONLY / CATALOG_CLASS / CATALOG_DUP /
 * CATALOG_MISSING / CATALOG_ORPHAN / CATALOG_SOURCE / FLYWAY_SEQUENCE / MONEY_IMMUTABLE /
 * OWNER_TEAM / PII_PHANTOM / PII_UNDECLARED / ROLLBACK_MISSING / TENANT_COLUMN / TENANT_OVERNARROW。
 * **未覆盖的 9 条**（不假装全绿）：CATALOG_ARITY、CATALOG_SHAPE、DUP_TABLE、OWNER_COLUMN、
 * PARSE、READ_MODEL、ROLLBACK_INCOMPLETE、TENANT_REASON、TENANT_STRICT。它们仍在门禁里生效，
 * 只是本轮没给坏样本 —— 要补就照 runSelftest 里 add() 的形状加一条。（这两个数是脚本对账
 * 出来的，不是手数：`grep -oE "fail\('[A-Z_]+'" | sort -u` 与 add() 的期望规则集合求差。）
 * 夹具不落仓库树（Temp + 跑完 rmSync），因为往 server-v2 里塞 zzz_ 表会被别的门禁看见。
 */
import { readFileSync, readdirSync, existsSync, cpSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';
import { execFileSync } from 'node:child_process';

const HERE = dirname(fileURLToPath(import.meta.url));
const SELF = fileURLToPath(import.meta.url);
const REPO = join(HERE, '..', '..');
const DEFAULT_MIGRATION_DIR = join(REPO, 'server-v2', 'feige-bootstrap', 'src', 'main', 'resources', 'db', 'migration');
/**
 * 迁移目录可注入，只为了 `--selftest` 能把**真实迁移集**复制到 Temp 上做定向破坏：
 * 判据端到端跑（含退出码），而不是去单测内部函数 —— 那样测不到"main 到底有没有调用这条判据"。
 * 平时不设这个变量，行为与原来完全一致。
 */
const MIGRATION_DIR = process.env.V2_MIGRATION_DIR ? resolve(process.env.V2_MIGRATION_DIR) : DEFAULT_MIGRATION_DIR;
const ROLLBACK_DIR = join(MIGRATION_DIR, 'rollback');
const CATALOG_TABLE = 'schema_catalog';
const CLASSIFICATIONS = new Set(['TENANT_OWNED', 'USER_OWNED', 'GLOBAL', 'CROSS_TENANT_READ_MODEL']);
const MONEY_TABLES_MUST_BE_APPEND_ONLY = ['money_ledger_entry', 'payment_callback_inbox'];
const CIPHERTEXT_SUFFIX = '_ciphertext';

/**
 * 孤儿表门禁：迁移里 CREATE TABLE 出来的表，server-v2 的主代码里连表名字面量都不出现。
 *
 * 为什么要单独判：本门禁其余 9 条问的都是"建出来的表登记得对不对"，分母是 schema 自身。
 * 于是 `110 表 / problems=0` 会被读成"这些表所代表的能力已交付"，而实际曾有 20 张表没有任何
 * 读写方——其中 activity_signup/lottery_draw/party_group/clock_in_record/score_entry/
 * board_moderator/vip_subscription/entitlement_grant 对应的正是主文档 §5 要求、V2 还没实现的功能。
 * 表建了 = 运迁完成，不等于功能存在。
 *
 * 判据：表名字面量（snake_case）或它的 PascalCase/camelCase 形态出现在任一非 test 的 .java 里即算有引用。
 *
 * 2026-09-22（Agent E 孤儿表清零）：原 20 张豁免表已全部处置——4 张冗余（settlement 事实在
 * settlement_record + commerce_settlement_command；重放留痕在 outbox_event.replay_of 三列；
 * 整族吊销在 token_revocation.reason=FAMILY_REPLAY）、4 张随 Task 14 作废的 ETL 簿记、
 * 10 张未实现/未接线（activity 族 6 + board_moderator + feed_rank_bucket + vip/entitlement +
 * job_run_history + sms_verification_code）的 CREATE TABLE 已从对应迁移中移除（未上线，
 * 允许就地改迁移；已应用过旧迁移的环境按 runbook 整库重建）。豁免登记机制随之删除：
 * 不再存在"登记原因即可豁免"的旁路——孤儿表没有中间态，出路只有两条：补实现（迁移+代码一起），
 * 或删迁移。上限因此钉死为 0，任何孤儿表直接判红。
 */
const MAIN_CODE_ROOT = join(REPO, 'server-v2');

/** 棘轮终点：0。任何孤儿表（无论是否曾登记过原因）都是阻断。 */
const ORPHAN_MAXIMUM = 0;

const SELFTEST = process.argv.includes('--selftest');

function runSelftest() {
    const CASES = [];
    const add = (name, expectRule, mutate) => CASES.push({ name, expectRule, mutate });

    // 正例：真实迁移集原样复制必须 0 违规（否则下面所有"破坏→报红"都无从归因）
    add('对照：真实迁移集原样', null, () => {});
    // 建了表没登记 → CATALOG_MISSING
    add('建表未登记', 'CATALOG_MISSING', (f) => {
        f(`CREATE TABLE zzz_unreg (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL
) ENGINE = InnoDB;\n`);
    });
    // 登记了不存在的表 → CATALOG_ORPHAN
    add('登记不存在的表', 'CATALOG_ORPHAN', (f) => {
        f(`INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_ghost_table', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    // TENANT_OWNED 但没有 tenant_id 列 → TENANT_COLUMN
    add('TENANT_OWNED 缺 tenant_id', 'TENANT_COLUMN', (f) => {
        f(`CREATE TABLE zzz_toc (
    id BIGINT PRIMARY KEY
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_toc', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    // GLOBAL 表却带 NOT NULL tenant_id → TENANT_OVERNARROW
    add('GLOBAL 带非空 tenant_id', 'TENANT_OVERNARROW', (f) => {
        f(`CREATE TABLE zzz_ov (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_ov', 'GLOBAL', NULL, NULL, 0, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    // 有 *_ciphertext 列但没登记进 pii_columns → PII_UNDECLARED（脱敏门禁漏检的根因）
    add('密文列未登记', 'PII_UNDECLARED', (f) => {
        f(`CREATE TABLE zzz_pii (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    phone_ciphertext VARBINARY(256)
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_pii', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    add('既有表新增密文列未登记', 'PII_UNDECLARED', (f) => {
        f('ALTER TABLE secondhand_listing ADD COLUMN selftest_ciphertext MEDIUMBLOB NULL;\n');
    });
    // 登记了表里没有的 pii 列 → PII_PHANTOM
    add('登记不存在的密文列', 'PII_PHANTOM', (f) => {
        f(`CREATE TABLE zzz_ph (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_ph', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'no_such_ciphertext', NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    // append_only 表带 deleted_at → APPEND_ONLY（事实可被改写）
    add('append_only 带 deleted_at', 'APPEND_ONLY', (f) => {
        f(`CREATE TABLE zzz_ao (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    deleted_at DATETIME NULL
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_ao', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    // 分类值不在四类里 → CATALOG_CLASS
    add('分类值非法', 'CATALOG_CLASS', (f) => {
        f(`CREATE TABLE zzz_cl (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_cl', 'SOMETHING_ELSE', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    // owner_team 不合 ^[a-z]+$ → OWNER_TEAM
    add('owner_team 非法', 'OWNER_TEAM', (f) => {
        f(`CREATE TABLE zzz_ot (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_ot', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'Platform-Team', 'V99__selftest_case.sql');\n`);
    });
    // created_by_migration 指错文件 → CATALOG_SOURCE
    add('建表来源指错', 'CATALOG_SOURCE', (f) => {
        f(`CREATE TABLE zzz_src (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_src', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V77__not_the_real_file.sql');\n`);
    });
    // 同一张表登记两行 → CATALOG_DUP / DUP_TABLE 之一
    add('重复登记同一张表', 'CATALOG_DUP', (f) => {
        f(`CREATE TABLE zzz_dup (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL
) ENGINE = InnoDB;
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_dup', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');
INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES ('zzz_dup', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V99__selftest_case.sql');\n`);
    });
    // 破坏真实不变量：把资金表登记行的 append_only 从 1 改成 0 → MONEY_IMMUTABLE
    add('资金表不再 append_only', 'MONEY_IMMUTABLE', (append, rw, dir) => { rw.touched = rw.mutateMoneyRow(dir); });
    // 删掉一个 rollback 文件 → ROLLBACK_MISSING
    add('缺 rollback 文件', 'ROLLBACK_MISSING', (append, rw, dir) => { rw.touched = rw.deleteOneRollback(dir); });
    // 抽掉中间一个版本 → FLYWAY_SEQUENCE（版本断裂）
    add('版本断裂', 'FLYWAY_SEQUENCE', (append, rw, dir) => { rw.touched = rw.deleteMiddleMigration(dir); });

    let fail = 0;
    let root;
    const say = (ok, msg) => { if (!ok) fail += 1; console.log(`${ok ? 'OK  ' : 'FAIL'} ${msg}`); };
    try {
        root = mkdtempSync(join(tmpdir(), 'v2-schema-catalog-selftest-'));
    } catch (e) {
        console.error(`无法建 Temp 目录：${e.message}`);
        process.exit(1);
    }
    for (const testCase of CASES) {
        const dir = join(root, 'case');
        rmSync(dir, { recursive: true, force: true });
        cpSync(DEFAULT_MIGRATION_DIR, dir, { recursive: true });
        // 夹具文件按"复制出来的下一个版本号"命名，而不是写死 V99 —— 写死会让每个用例都额外
        // 背一条 FLYWAY_SEQUENCE（版本从 V23 跳到 V99）的噪音，看起来像判据在报别的东西。
        const usedVersions = readdirSync(dir).filter((n) => /^V\d+__.*\.sql$/.test(n))
            .map((n) => Number(/^V(\d+)__/.exec(n)[1]));
        const tag = `V${Math.max(...usedVersions) + 1}`;
        const fixtureFile = join(dir, `${tag}__selftest_case.sql`);
        const append = (sql) => { writeFileSync(fixtureFile, sql.replaceAll('V99', tag), { flag: 'a' }); };
        const rw = {
            touched: '',
            // 把真实登记行里的 append_only 由 1 改 0：行形状取自 V3__schema_catalog.sql 的 10 列顺序
            mutateMoneyRow: (d) => {
                const names = readdirSync(d).filter((n) => /^V\d+__.*\.sql$/.test(n));
                for (const n of names) {
                    const p = join(d, n);
                    const src = readFileSync(p, 'utf8');
                    const out = src.replace(
                        /('money_ledger_entry',\s*'[^']*',\s*(?:'[^']*'|NULL),\s*(?:'[^']*'|NULL),\s*)1\s*,/,
                        '$10,');
                    if (out !== src) {
                        if (out.includes(`'money_ledger_entry'`)) writeFileSync(p, out);
                        return n;
                    }
                }
                throw new Error('没改到 money_ledger_entry 的 append_only ⇒ 用例正则与真实行不匹配（必须响，不许静默跳过）');
            },
            deleteOneRollback: (d) => {
                const rb = join(d, 'rollback');
                const names = readdirSync(rb).filter((n) => /^U\d+__.*\.sql$/.test(n)).sort();
                if (!names.length) throw new Error('rollback 目录里没有 U*.sql，用例失效');
                rmSync(join(rb, names[0]));
                return names[0];
            },
            deleteMiddleMigration: (d) => {
                const names = readdirSync(d).filter((n) => /^V\d+__.*\.sql$/.test(n))
                    .map((n) => ({ n, v: Number(n.match(/^V(\d+)__/)[1]) }))
                    .sort((a, b) => a.v - b.v);
                const mid = names[Math.floor(names.length / 2)];
                rmSync(join(d, mid.n));
                return mid.n;
            },
        };
        let note = '';
        try {
            testCase.mutate(append, rw, dir);
        } catch (e) {
            say(false, `${testCase.name}: 构造夹具失败 ${e.message}`);
            continue;
        }
        let code = 0;
        let out = '';
        try {
            out = execFileSync(process.execPath, [SELF], {
                encoding: 'utf8',
                env: { ...process.env, V2_MIGRATION_DIR: dir },
            });
        } catch (e) {
            code = e.status ?? 1;
            out = `${e.stdout || ''}${e.stderr || ''}`;
        }
        if (testCase.expectRule === null) {
            const ok = code === 0 && /"problems":0/.test(out);
            say(ok, `对照：真实迁移集 0 违规（exit=${code}）`);
            if (!ok) console.log(out.split('\n').slice(0, 4).map((l) => `       ${l}`).join('\n'));
            continue;
        }
        const named = out.includes(testCase.expectRule);
        const ok = code !== 0 && named;
        if (rw.touched) note = ` [动了 ${rw.touched}]`;
        say(ok, `破坏→报红 ${testCase.name}: 期望 ${testCase.expectRule} → exit=${code} 点名=${named}${note}`);
        if (!ok) console.log(out.split('\n').filter((l) => l.includes('✗')).slice(0, 3).map((l) => `       ${l.trim()}`).join('\n') || '       （没有任何 ✗ 行 ⇒ 该破坏根本没被检出）');
    }
    rmSync(root, { recursive: true, force: true });
    console.log(fail ? `[check-schema-catalog] --selftest 失败 ${fail} 项`
        : `[check-schema-catalog] --selftest 通过：${CASES.length} 类破坏全部按期望检出（对照 1 类 + 定向破坏 ${CASES.length - 1} 类）`);
    process.exit(fail ? 1 : 0);
}

if (SELFTEST) runSelftest();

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

function applyColumnChanges(sql, columnsByTable) {
    const alters = stripSqlComments(sql).matchAll(/ALTER TABLE\s+`?([a-z0-9_]+)`?\s+([^;]+);/gi);
    for (const [, table, operations] of alters) {
        const columns = columnsByTable.get(table.toLowerCase());
        if (!columns) continue;
        for (const operation of splitTopLevel(operations)) {
            const add = /^ADD\s+COLUMN\s+`?([a-z0-9_]+)`?/i.exec(operation.trim());
            const drop = /^DROP\s+COLUMN\s+`?([a-z0-9_]+)`?/i.exec(operation.trim());
            const rename = /^(?:RENAME|CHANGE)\s+COLUMN\s+`?([a-z0-9_]+)`?\s+(?:TO\s+)?`?([a-z0-9_]+)`?/i.exec(operation.trim());
            if (add) columns.add(add[1].toLowerCase());
            if (drop) columns.delete(drop[1].toLowerCase());
            if (rename) {
                columns.delete(rename[1].toLowerCase());
                columns.add(rename[2].toLowerCase());
            }
        }
    }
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
    // 登记订正建模（2026-10-06）：V58 起允许用 UPDATE 订正已应用迁移的登记行（数据订正不动
    // 物理结构、不破 Flyway 校验和）。UPDATE 只改白名单列，静态解析按"覆盖同名行字段"计。
    const updatePattern = new RegExp(
        `UPDATE\\s+${CATALOG_TABLE}\\s+SET([^;]+?)\\s+WHERE\\s+table_name\\s*(?:IN\\s*\\(([^)]*)\\)|=\\s*('[^']+'))\\s*;`, 'gi');
    for (const statement of body.matchAll(updatePattern)) {
        const assignments = {};
        for (const pair of splitValues(statement[1]).filter(Boolean)) {
            const match = /^(\w+)\s*=\s*(.+)$/.exec(pair);
            if (!match) {
                fail('PARSE', file, `schema_catalog UPDATE 赋值无法解析：${pair.slice(0, 60)}`);
                continue;
            }
            assignments[match[1]] = unquote(match[2].trim());
        }
        for (const target of (statement[2] ?? statement[3]).match(/'[^']+'/g) ?? []) {
            entries.push({ table_name: target.slice(1, -1), ...assignments, isUpdate: true, file });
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
/**
 * 拆除表（2026-11-12）：V181 明确拆掉 V177 建的风险准备金设置表，head 上这张表不存在，
 * 按"孤儿表"判红是假红；但也不能一律放行——只有"后一个 V 迁移里 DROP TABLE"才算拆除，
 * 回滚脚本 U* 不算（那是回退路径，不代表 head 没有这张表）。
 *
 * <p>本判据只影响孤儿表分母，不放宽分类/回滚判据：被拆的表仍然要能对上它自己的 U* 回滚，
 * 且拆除迁移必须同步 DELETE 掉 schema_catalog 的登记行（见下方 RETIRED_CATALOG_STALE）。
 */
function findRetiredTables(files, tables) {
    const versionOf = (name) => Number((/^V(\d+)/.exec(name) ?? [])[1] ?? -1);
    const retired = new Map();
    for (const name of files) {
        const sql = readFileSync(join(MIGRATION_DIR, name), 'utf8');
        for (const match of sql.matchAll(/DROP TABLE(?: IF EXISTS)?\s+`?([a-z0-9_]+)`?/gi)) {
            const table = match[1].toLowerCase();
            const created = tables.get(table);
            if (!created) continue;
            if (versionOf(name) > versionOf(created.file)) {
                retired.set(table, { createdBy: created.file, droppedBy: name });
            }
        }
    }
    return retired;
}

const tables = new Map();
const currentColumnsByTable = new Map();
const catalog = [];
for (const name of files) {
    const sql = readFileSync(join(MIGRATION_DIR, name), 'utf8');
    for (const [table, meta] of parseCreateTables(sql, name)) {
        tables.set(table, meta);
        currentColumnsByTable.set(table, new Set(meta.columns.map((column) => column.name)));
    }
    applyColumnChanges(sql, currentColumnsByTable);
    catalog.push(...parseCatalog(sql, name));
}

if (tables.size === 0) {
    fail('PARSE', '*', '未解析到任何 CREATE TABLE，检查解析器是否失效');
}
if (!tables.has(CATALOG_TABLE)) {
    fail('PARSE', CATALOG_TABLE, 'schema_catalog 自身未建立');
}

const retired = findRetiredTables(files, tables);
const byTable = new Map();
for (const entry of catalog) {
    if (!entry.table_name) {
        fail('CATALOG_SHAPE', entry.file, '登记行缺少 table_name');
        continue;
    }
    // UPDATE 订正行：覆盖既有登记的对应字段（不判重、不新增表——新表必须走 INSERT）
    if (entry.isUpdate) {
        if (!byTable.has(entry.table_name)) {
            fail('CATALOG_MISSING', entry.table_name, 'UPDATE 订正了未登记的表');
            continue;
        }
        const { isUpdate, ...fields } = entry;
        byTable.set(entry.table_name, { ...byTable.get(entry.table_name), ...fields });
        continue;
    }
    if (byTable.has(entry.table_name)) {
        fail('CATALOG_DUP', entry.table_name, '同一张表登记了多次');
        continue;
    }
    byTable.set(entry.table_name, entry);
}

for (const table of tables.keys()) {
    if (table === CATALOG_TABLE || retired.has(table)) {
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
    if (retired.has(table)) {
        const dropSql = readFileSync(join(MIGRATION_DIR, retired.get(table).droppedBy), 'utf8');
        if (!dropSql.includes(`table_name = '${table}'`)) {
            fail('RETIRED_CATALOG_STALE', table,
                `${retired.get(table).droppedBy} 拆了这张表却没 DELETE schema_catalog 的登记行，head 会留一条指向不存在的表`);
        }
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

    const currentColumns = currentColumnsByTable.get(table);
    const actualPii = [...currentColumns].filter((column) => column.endsWith(CIPHERTEXT_SUFFIX));
    const declared = (entry.pii_columns ?? '').split(',').map((token) => token.trim()).filter(Boolean);
    for (const column of actualPii) {
        if (!declared.includes(column)) {
            fail('PII_UNDECLARED', table, `密文列 ${column} 未登记进 pii_columns，脱敏门禁会漏检`);
        }
    }
    for (const column of declared) {
        if (!currentColumns.has(column)) {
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
const liveTables = [...tables.keys()].filter((name) => !retired.has(name));
const orphanTables = findOrphanTables(liveTables, mainJavaSource);
for (const name of orphanTables) {
    fail('ORPHAN_TABLE', name, '迁移建了表但主代码零引用：补实现（迁移+读写路径一起交付），或从迁移中删除该表——不存在登记豁免（上限已钉死为 0）');
}
if (orphanTables.length > ORPHAN_MAXIMUM) {
    fail('ORPHAN_REGRESSION', '*', `孤儿表 ${orphanTables.length} > 上限 ${ORPHAN_MAXIMUM}：${orphanTables.join(', ')}`);
}

const summary = {
    migrations: versions.length,
    tables: tables.size,
    liveTables: liveTables.length,
    retiredTables: [...retired.keys()],
    catalogRows: byTable.size,
    orphanTables: orphanTables.length,
    orphanCeiling: ORPHAN_MAXIMUM,
    mainJavaFiles: mainJavaChunks.length,
    scanRoot: 'server-v2',

    tenantOwned: [...byTable.values()].filter((e) => e.classification === 'TENANT_OWNED').length,
    global: [...byTable.values()].filter((e) => e.classification === 'GLOBAL').length,
    userOwned: [...byTable.values()].filter((e) => e.classification === 'USER_OWNED').length,
    readModel: [...byTable.values()].filter((e) => e.classification === 'CROSS_TENANT_READ_MODEL').length,
    appendOnly: [...byTable.values()].filter((e) => String(e.append_only) === '1').length,
    problems: problems.length,
};

console.log('[check-schema-catalog] ' + JSON.stringify(summary));
console.log(`[check-schema-catalog] 孤儿表 ${summary.orphanTables}/${summary.orphanCeiling}`
    + `（分母：head 存活表 ${summary.liveTables} 张〔迁移建表 ${summary.tables} 张，已拆除 ${retired.size} 张`
    + `${retired.size ? '：' + [...retired.entries()].map(([t, m]) => `${t}（${m.createdBy}→${m.droppedBy}）`).join('、') : ''}〕`
    + ` × 主代码 ${summary.mainJavaFiles} 个 .java，扫描根 ${summary.scanRoot}，已排除 target 与 src/test）`
    + (summary.orphanTables ? `：${orphanTables.join(', ')}` : ''));
if (process.argv.includes('--list-orphans')) {
    for (const name of orphanTables) {
        console.log(`  · ${name} —— 零读写方（上限 0，本条判红）`);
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
