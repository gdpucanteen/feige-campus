#!/usr/bin/env node
/**
 * 逐表导入校验器（附录B Task 14 预备）。
 *
 * 边界先说清楚，别把这份东西当成"ETL 已经做过"：
 * 本脚本**不连库、不导入、不修数据**。它接收"源表行集 + 目标表行集"两份 JSON，
 * 跑七类一致性判定。源库到位之后，把 mysql 导出成同样的形状即可复用同一套判据 ——
 * 判据先于数据定下来，才不会出现"先看数据长什么样、再倒推什么算对"的那种对账。
 *
 * 七类判定（对应用户故事里的"逐表校验器"）：
 *   ROW_COUNT      源/目标行数差必须由 skippedSourceIds 逐项解释，且每个被声明的源行真实存在
 *   PK_MAP         每个源主键在 historical_id_map 里出现且仅出现一次，且指向存在的目标行
 *   AMOUNT_SUM     按币种分组的小额求和必须逐项相等（浮点不参与，全程整数分）
 *   LEDGER_BALANCE 分录借贷两侧合计相等，且同一账户 balance_after 构成连续链
 *   STATUS_DIST    状态分布经映射表后逐项相等（映射表缺项单独判红，不静默丢弃）
 *   PII_LEAK       目标行里不得出现明文手机号 / 18 位身份证 / 未加盐哈希前的原文
 *   ORPHAN_FK      目标行的每个外键都能在声明的父表里找到
 *
 * 用法：
 *   node scripts/v2/verify-import-parity.mjs <manifest.json>   真实/夹具对账
 *   node scripts/v2/verify-import-parity.mjs --selftest        坏样本自检：每类判定都必须能失败
 */
import { readFileSync } from 'node:fs';

const PHONE = /(^|[^0-9])1[3-9]\d{9}([^0-9]|$)/;
const ID_CARD = /(^|[^0-9Xx])\d{17}[0-9Xx]([^0-9Xx]|$)/;

function summarize(table, side) {
    const rows = table[side] ?? [];
    const counts = { rows: rows.length };
    if (Array.isArray(table.amountColumn)) {
        const byCurrency = new Map();
        for (const row of rows) {
            const currency = String(row.currency ?? 'UNKNOWN');
            let minor = 0n;
            for (const column of table.amountColumn) {
                if (row[column] === undefined || row[column] === null) continue;
                if (!Number.isInteger(row[column])) {
                    throw new Error(`${side}.${column} 金额必须是整数分，收到 ${row[column]}`);
                }
                minor += BigInt(row[column]);
            }
            byCurrency.set(currency, (byCurrency.get(currency) ?? 0n) + minor);
        }
        counts.amountByCurrency = Object.fromEntries([...byCurrency].map(([k, v]) => [k, v.toString()]));
    }
    if (Array.isArray(table.statusColumn)) {
        const distribution = new Map();
        for (const row of rows) {
            for (const column of table.statusColumn) {
                if (row[column] === undefined) continue;
                const key = `${column}=${row[column]}`;
                distribution.set(key, (distribution.get(key) ?? 0) + 1);
            }
        }
        counts.statusDistribution = Object.fromEntries(distribution);
    }
    return counts;
}

/**
 * @param manifest {tables:[{name, skippedSourceIds?, primaryKeyColumn, idMap?, amountColumn?,
 *                          statusColumn?, statusMap?, ledger?, foreignKeys?:[{column, parentTable}],
 *                          source:[row], target:[row], parentRows?:{table:[row]}}]}
 */
export function verify(manifest) {
    const problems = [];
    // "没有表可校验"和"校验了 0 项差异"必须能区分：形状不对直接抛，
    // 绝不返回空数组 —— 返回空数组会让一个坏掉的调用方看起来像"对账通过"。
    if (!manifest || !Array.isArray(manifest.tables)) {
        throw new Error('清单缺少 tables 数组，收到的是 '
            + (manifest ? Object.keys(manifest).join(',') : String(manifest)));
    }
    const tables = manifest.tables;
    if (tables.length === 0) throw new Error('清单 tables 为空数组：零张表不构成一次对账');

    for (const table of tables) {
        const label = table.name ?? '(未命名表)';
        const source = table.source ?? [];
        const target = table.target ?? [];
        const pk = table.primaryKeyColumn;
        const add = (rule, detail) => problems.push({ rule, table: label, detail });

        // 1) 行集差额：差额必须由 skippedSourceIds 逐项解释（软删/测试数据不导是常态，
        //    但"声明过滤"必须指向真实存在的源行，否则它就是一个可以把丢行藏起来的旋钮）。
        const skipped = new Set((table.skippedSourceIds ?? []).map(String));
        const sourceKeys = new Set(source.map((row) => String(row[pk ?? 'id'])));
        for (const id of skipped) {
            if (!sourceKeys.has(id)) add('ROW_COUNT', `声明过滤的源行 ${id} 不在源表里：过滤口径本身是假的`);
        }
        const delta = source.length - target.length;
        if (delta !== skipped.size) {
            add('ROW_COUNT', `源 ${source.length} / 目标 ${target.length}，差额 ${delta} 与声明的 skippedSourceIds ${skipped.size} 行不符`);
        }

        // 2) PK_MAP：源主键 -> 目标主键，一对一且目标行存在（被声明过滤的源行不参与）
        if (pk) {
            const targetKeys = new Set(target.map((row) => String(row[pk])));
            const mapped = new Map();
            for (const [from, to] of Object.entries(table.idMap ?? {})) {
                // 一个源主键写成数组 = 一对多映射：不报错而是照单收下，交给下面的 length>1 判红。
                const list = mapped.get(String(from)) ?? [];
                for (const destination of Array.isArray(to) ? to : [to]) list.push(String(destination));
                mapped.set(String(from), list);
            }
            for (const row of source) {
                const from = String(row[pk]);
                if (skipped.has(from)) continue;
                const destinations = mapped.get(from) ?? [];
                if (destinations.length === 0) { add('PK_MAP', `源主键 ${from} 无映射`); continue; }
                if (destinations.length > 1) { add('PK_MAP', `源主键 ${from} 映射到 ${destinations.length} 个目标键（一对多=复制重复）`); continue; }
                if (!targetKeys.has(destinations[0])) {
                    add('PK_MAP', `源主键 ${from} 指向的目标键 ${destinations[0]} 在目标表里不存在`);
                }
            }
            const mappedTargets = new Set([...mapped.values()].flat());
            for (const key of targetKeys) {
                if (!mappedTargets.has(key)) add('PK_MAP', `目标主键 ${key} 没有来源行（凭空多出来的记录）`);
            }
        }

        // 声明过滤的源行不参与任何源侧投影：否则每加一条"软删不导"，
        // 金额/状态/借贷三侧都会凭空多出一笔差异，对账就会被调成"差不多就行"。
        const keptSource = pk ? source.filter((row) => !skipped.has(String(row[pk]))) : source;

        // 3) AMOUNT_SUM：按币种逐项相等
        if (Array.isArray(table.amountColumn)) {
            const from = summarize({ ...table, source: keptSource }, 'source').amountByCurrency ?? {};
            const to = summarize({ ...table, target }, 'target').amountByCurrency ?? {};
            for (const currency of new Set([...Object.keys(from), ...Object.keys(to)])) {
                if ((from[currency] ?? '0') !== (to[currency] ?? '0')) {
                    add('AMOUNT_SUM', `${currency}: 源 ${from[currency] ?? '0'} != 目标 ${to[currency] ?? '0'}（单位：分）`);
                }
            }
        }

        // 4) LEDGER_BALANCE：借贷相等 + balance_after 连续
        if (table.ledger) {
            const debit = keptSource.filter((row) => row.direction === 'DEBIT')
                .reduce((total, row) => total + BigInt(row.amountMinor ?? 0), 0n);
            const credit = keptSource.filter((row) => row.direction === 'CREDIT')
                .reduce((total, row) => total + BigInt(row.amountMinor ?? 0), 0n);
            if (debit !== credit) add('LEDGER_BALANCE', `借 ${debit} != 贷 ${credit}（分）—— 复式记账不平`);
            const byAccount = new Map();
            for (const row of target) {
                const list = byAccount.get(row.accountId) ?? [];
                list.push(row);
                byAccount.set(row.accountId, list);
            }
            for (const [account, rows] of byAccount) {
                const ordered = [...rows].sort((a, b) => String(a.occurredAt).localeCompare(String(b.occurredAt)));
                for (let index = 1; index < ordered.length; index++) {
                    const expected = BigInt(ordered[index - 1].balanceAfter)
                        + (ordered[index].direction === 'CREDIT' ? 1n : -1n) * BigInt(ordered[index].amountMinor);
                    if (expected !== BigInt(ordered[index].balanceAfter)) {
                        add('LEDGER_BALANCE', `账户 ${account} 第 ${index} 条 balance_after 与上一条不连续（${ordered[index].balanceAfter}，应为 ${expected}）`);
                    }
                }
            }
        }

        // 5) STATUS_DIST：经映射后逐项相等，映射缺项单独判红
        if (Array.isArray(table.statusColumn)) {
            const statusMap = table.statusMap ?? {};
            const project = (rows) => {
                const out = new Map();
                for (const row of rows) {
                    for (const column of table.statusColumn) {
                        if (row[column] === undefined) continue;
                        const raw = `${column}=${row[column]}`;
                        const mapped = statusMap[raw];
                        if (mapped === undefined) {
                            out.set(raw, (out.get(raw) ?? 0) + 1);
                        } else {
                            out.set(mapped, (out.get(mapped) ?? 0) + 1);
                        }
                    }
                }
                return out;
            };
            const from = project(keptSource);
            const to = project(target);
            for (const key of from.keys()) {
                if (!(key in statusMap) && key.includes('=')) {
                    add('STATUS_MAP', `源状态 ${key} 没有映射项，未参与对账`);
                }
            }
            for (const key of new Set([...from.keys(), ...to.keys()])) {
                if ((from.get(key) ?? 0) !== (to.get(key) ?? 0)) {
                    add('STATUS_DIST', `${key}: 源 ${from.get(key) ?? 0} != 目标 ${to.get(key) ?? 0}`);
                }
            }
        }

        // 6) PII_LEAK：目标侧不得出现明文身份字段
        for (const row of target) {
            for (const [column, value] of Object.entries(row)) {
                if (typeof value !== 'string') continue;
                if (PHONE.test(value)) add('PII_LEAK', `目标列 ${column} 含疑似明文手机号`);
                if (ID_CARD.test(value)) add('PII_LEAK', `目标列 ${column} 含疑似身份证号`);
            }
        }

        // 7) ORPHAN_FK：目标外键必须能在声明的父表行集里找到
        for (const fk of table.foreignKeys ?? []) {
            const parents = new Set((table.parentRows?.[fk.parentTable] ?? []).map((row) => String(row[pk ?? 'id'])));
            if (parents.size === 0) {
                add('ORPHAN_FK', `父表 ${fk.parentTable} 未提供行集，无法判定 ${fk.column} 的孤儿（判红而非跳过）`);
                continue;
            }
            for (const row of target) {
                if (row[fk.column] === undefined || row[fk.column] === null) continue;
                if (!parents.has(String(row[fk.column]))) {
                    add('ORPHAN_FK', `${fk.column}=${row[fk.column]} 在父表 ${fk.parentTable} 中不存在`);
                }
            }
        }
    }
    return problems;
}

function selfTest() {
    const problems = [];
    // 注意形状：verify() 收的是 {tables:[...]}，这里传进来的是单张表的形状。
    // 早先漏了包装，verify 拿到 0 张表 => 每条坏样本都"全绿"，自检自己假绿了一次。
    const expect = (name, table, rule) => {
        const found = verify({ tables: [table] });
        if (rule === 'NONE') {
            if (found.length > 0) problems.push(`${name}: 干净样本被判红 ${JSON.stringify(found)}`);
            return;
        }
        if (!found.some((problem) => problem.rule === rule)) {
            problems.push(`${name}: 期望判出 ${rule}，实际 ${found.map((p) => p.rule).join(',') || '全绿'}`);
        }
    };
    const clean = {
        name: 't',
        primaryKeyColumn: 'id',
        source: [{ id: 's1' }, { id: 's2' }],
        target: [{ id: 't1' }, { id: 't2' }],
        idMap: { s1: 't1', s2: 't2' },
    };

    expect('夹具-干净样本不得判红', clean, 'NONE');
    expect('夹具-声明过的过滤行合法', {
        ...clean,
        source: [{ id: 's1' }, { id: 's2' }, { id: 's3' }],
        skippedSourceIds: ['s3'],
    }, 'NONE');

    expect('行数缺行', { ...clean, target: [{ id: 't1' }] }, 'ROW_COUNT');
    expect('过滤口径本身是假的', {
        ...clean,
        source: [{ id: 's1' }, { id: 's2' }],
        target: [{ id: 't1' }],
        skippedSourceIds: ['never-existed'],
    }, 'ROW_COUNT');
    expect('主键无映射', { ...clean, idMap: { s1: 't1' } }, 'PK_MAP');
    expect('主键一对多', { ...clean, idMap: { s1: ['t1', 't2'], s2: 't2' } }, 'PK_MAP');
    expect('映射指向不存在的目标', { ...clean, idMap: { s1: 't1', s2: 'ghost' } }, 'PK_MAP');
    expect('凭空多出的目标行', {
        ...clean,
        source: [{ id: 's1' }, { id: 's2' }, { id: 's3' }],
        target: [{ id: 't1' }, { id: 't2' }, { id: 't3' }],
        idMap: { s1: 't1', s2: 't2' },
    }, 'PK_MAP');
    expect('金额汇总不等', {
        ...clean,
        amountColumn: ['amountMinor'],
        source: [{ id: 's1', amountMinor: 100, currency: 'CNY' }, { id: 's2', amountMinor: 200, currency: 'CNY' }],
        target: [{ id: 't1', amountMinor: 100, currency: 'CNY' }, { id: 't2', amountMinor: 250, currency: 'CNY' }],
    }, 'AMOUNT_SUM');
    expect('币种漏一侧', {
        ...clean,
        amountColumn: ['amountMinor'],
        source: [{ id: 's1', amountMinor: 100, currency: 'CNY' }, { id: 's2', amountMinor: 50, currency: 'PTS' }],
        target: [{ id: 't1', amountMinor: 100, currency: 'CNY' }, { id: 't2', amountMinor: 0, currency: 'CNY' }],
    }, 'AMOUNT_SUM');
    expect('借贷不平', {
        ...clean,
        ledger: true,
        source: [{ id: 's1', direction: 'CREDIT', amountMinor: 100 }, { id: 's2', direction: 'DEBIT', amountMinor: 90 }],
        target: [{ id: 't1', accountId: 'a', direction: 'CREDIT', amountMinor: 100, balanceAfter: 100, occurredAt: '1' },
            { id: 't2', accountId: 'a', direction: 'DEBIT', amountMinor: 90, balanceAfter: 10, occurredAt: '2' }],
    }, 'LEDGER_BALANCE');
    expect('余额链断裂', {
        ...clean,
        ledger: true,
        source: [{ id: 's1', direction: 'CREDIT', amountMinor: 100 }, { id: 's2', direction: 'CREDIT', amountMinor: 50 }],
        target: [{ id: 't1', accountId: 'a', direction: 'CREDIT', amountMinor: 100, balanceAfter: 100, occurredAt: '1' },
            { id: 't2', accountId: 'a', direction: 'CREDIT', amountMinor: 50, balanceAfter: 999, occurredAt: '2' }],
    }, 'LEDGER_BALANCE');
    expect('状态分布漂移', {
        ...clean,
        statusColumn: ['state'],
        statusMap: { 'state=PUBLISHED': 'state=PUBLISHED', 'state=DRAFT': 'state=DRAFT' },
        source: [{ id: 's1', state: 'PUBLISHED' }, { id: 's2', state: 'PUBLISHED' }],
        target: [{ id: 't1', state: 'PUBLISHED' }, { id: 't2', state: 'DRAFT' }],
    }, 'STATUS_DIST');
    expect('状态映射缺项', {
        ...clean,
        statusColumn: ['state'],
        statusMap: { 'state=PUBLISHED': 'state=PUBLISHED' },
        source: [{ id: 's1', state: 'PUBLISHED' }, { id: 's2', state: 'ARCHIVED' }],
        target: [{ id: 't1', state: 'PUBLISHED' }, { id: 't2', state: 'PUBLISHED' }],
    }, 'STATUS_MAP');
    expect('明文手机号', { ...clean, target: [{ id: 't1' }, { id: 't2', phone: 'contact:13800001111' }] }, 'PII_LEAK');
    expect('明文身份证', { ...clean, target: [{ id: 't1' }, { id: 't2', idno: '110101199003074571' }] }, 'PII_LEAK');
    expect('孤儿外键', {
        ...clean,
        foreignKeys: [{ column: 'authorId', parentTable: 'account' }],
        parentRows: { account: [{ id: 'a1' }] },
        target: [{ id: 't1', authorId: 'a1' }, { id: 't2', authorId: 'ghost' }],
    }, 'ORPHAN_FK');
    expect('父表未提供行集', {
        ...clean,
        foreignKeys: [{ column: 'authorId', parentTable: 'account' }],
        target: [{ id: 't1', authorId: 'a1' }, { id: 't2' }],
    }, 'ORPHAN_FK');

    return problems;
}

const args = process.argv.slice(2);
if (args.includes('--selftest')) {
    const problems = selfTest();
    if (problems.length) {
        console.log(`[verify-import-parity] --selftest 失败 ${problems.length} 项：\n  ` + problems.join('\n  '));
        process.exit(1);
    }
    console.log('[verify-import-parity] --selftest 通过：16 条坏样本全部判红、2 条干净样本全绿（7 类判定各有可失败的用例）');
    process.exit(0);
}

const manifestPath = args.find((arg) => !arg.startsWith('--'));
if (!manifestPath) {
    console.log('用法：node scripts/v2/verify-import-parity.mjs <manifest.json> | --selftest');
    process.exit(2);
}
let manifest;
try {
    manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
} catch (error) {
    console.log(`[verify-import-parity] 清单读取失败：${error.message}`);
    process.exit(2);
}
let findings;
try {
    findings = verify(manifest);
} catch (error) {
    console.log(`[verify-import-parity] 校验中止：${error.message}`);
    process.exit(2);
}
for (const table of manifest.tables ?? []) {
    console.log(`${table.name}: 源 ${(table.source ?? []).length} 行 / 目标 ${(table.target ?? []).length} 行`);
}
if (findings.length === 0) {
    console.log('[verify-import-parity] 七类判定全部通过（注意：这只说明所给行集一致，不代表已连库对账）');
    process.exit(0);
}
console.log(`[verify-import-parity] ${findings.length} 项差异：`);
for (const finding of findings) console.log(`  ✗ ${finding.rule} [${finding.table}] ${finding.detail}`);
process.exit(1);
