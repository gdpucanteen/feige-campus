#!/usr/bin/env node
/**
 * V2 SQL 形状门禁：拦下"真库拒收、单测全绿"的那一类 jOOQ 语句。
 *
 * 存在的理由（台账 §40.4）：jOOQ 对 MySQL 8.0.19+ 把插入值渲染成行别名 `AS excluded`，
 * 于是 `ON DUPLICATE KEY UPDATE` 更新式里**不限定的自引用列**变成歧义列，
 * MySQL 在语句准备期就报 `ERROR 1052 Column 'x' in field list is ambiguous`——
 * 与是否真的撞主键无关，空表上的第一条 insert 也过不去。
 * 而这类语句在 `RecordingDatabase`/MockConnection 的形状断言里长得"完全正确"，
 * 1,632 例单测一条都拦不住（两条形状断言当时甚至把这颗 bug 钉成了契约）。
 *
 * 规则（只判语法上确定的事，不做数据流推断）：
 *   R1  ODKU 窗口内 `.set(A, A.<算术>())` 且 A 在本文件里声明为**不带表名限定**的
 *       `field(name("col"), …)` → 违规（MySQL 歧义列）。
 *   R2  ODKU 窗口内 `.set(A, B.<算术>())` 且 B 与 A 同名（同一裸列）→ 同 R1。
 *   带表名限定的 `field(name("table", "col"), …)` 视为合规（它就是"当前行"）。
 *
 * 用法：
 *   node scripts/v2/check-sql-shape.mjs                # 扫全仓 server-v2 主代码
 *   node scripts/v2/check-sql-shape.mjs --self-test    # 跑 fixtures 的判别力自证
 *
 * 退出码非 0 即阻断合并。分母（扫到的 ODKU 站点数 / 自引用式数）总是打印，
 * 因为"0 违规"在分母为 0 时没有任何含义。
 */
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, dirname, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const SELF_REF_OPERATORS = ['add', 'subtract', 'minus', 'plus', 'mul', 'multiply', 'times', 'divide'];

/** 一个 .java 文件：列常量表 + ODKU 窗口里的自引用式。 */
function analyse(name, source) {
    // field(name("col"), T) / field(name("tbl", "col"), T) —— 第二个参数存在即"带表名限定"
    const qualified = new Map();
    const decl = /(?:static\s+final\s+)?Field<[^>]*>\s+(\w+)\s*=\s*(?:DSL\.)?field\(\s*name\(\s*"([^"]+)"\s*(,\s*"([^"]+)"\s*)?\)/g;
    for (const m of source.matchAll(decl)) {
        qualified.set(m[1], m[3] !== undefined);
    }
    // 同一标识符可能被声明两次（少见但会误导判定）：出现冲突就整文件保守放行该标识符
    const ambiguousNames = new Set();
    for (const m of source.matchAll(new RegExp(decl.source, 'g'))) {
        const seen = qualified.get(m[1]);
        const now = m[3] !== undefined;
        if (qualified.has(m[1]) && seen !== now) ambiguousNames.add(m[1]);
    }

    const sites = [];
    const selfRefs = [];
    const problems = [];
    for (const m of source.matchAll(/onDuplicateKeyUpdate\(\)/g)) {
        sites.push(source.slice(0, m.index).split('\n').length);
        // 窗口：从 ODKU 到下一次 .execute(（没有就取 1,200 字符），只在这里面找更新式
        const rest = source.slice(m.index);
        const endAt = rest.search(/\.execute\s*\(/);
        const window = endAt < 0 ? rest.slice(0, 1200) : rest.slice(0, endAt);
        const line0 = source.slice(0, m.index).split('\n').length;
        for (const set of window.matchAll(new RegExp(
            `\\.set\\(\\s*(\\w+)\\s*,\\s*(\\w+)\\s*\\.\\s*(${SELF_REF_OPERATORS.join('|')})\\s*\\(`, 'g'))) {
            const line = line0 + window.slice(0, set.index).split('\n').length - 1;
            selfRefs.push({ target: set[1], source: set[2], op: set[3], line });
            if (set[1] !== set[2]) continue; // 跨列运算（如 version = version + 1 的另一形态）本轮不判
            if (ambiguousNames.has(set[1])) continue;
            if (qualified.get(set[1]) === true) continue; // 带表名限定 = 合规
            problems.push({
                rule: qualified.has(set[1]) ? 'R1' : 'R1?',
                file: name, line,
                message: qualified.has(set[1])
                    ? `ON DUPLICATE KEY UPDATE 里的自引用 ${set[1]}.${set[3]}(...) 没有表名限定，`
                        + 'MySQL 8.0.19+ 会因 jOOQ 的 `AS excluded` 行别名报 ERROR 1052 歧义列。'
                        + '改法：另立一个 field(name("<表名>", "<列名>"), …) 常量用在更新式里。'
                    : `ON DUPLICATE KEY UPDATE 里的自引用 ${set[1]}.${set[3]}(...)：本文件里没有该标识符的`
                        + ' field(name(...)) 声明，无法判定是否限定。要么改成已声明的限定常量，'
                        + '要么在这里说清它渲染成什么。',
            });
        }
    }
    return { name, sites, selfRefs, problems };
}

function javaFilesUnder(dir) {
    const out = [];
    for (const entry of readdirSync(dir)) {
        const full = join(dir, entry);
        const st = statSync(full);
        if (st.isDirectory()) out.push(...javaFilesUnder(full));
        else if (entry.endsWith('.java')) out.push(full);
    }
    return out;
}

function scan(paths) {
    const results = [];
    for (const p of paths) results.push(analyse(relative(REPO, p).replace(/\\/g, '/'), readFileSync(p, 'utf8')));
    return results;
}

function report(results) {
    const sites = results.reduce((n, r) => n + r.sites.length, 0);
    const refs = results.reduce((n, r) => n + r.selfRefs.length, 0);
    const problems = results.flatMap(r => r.problems);
    return { sites, refs, problems };
}

function repoMainSources() {
    const modules = readdirSync(join(REPO, 'server-v2'))
        .map(m => join(REPO, 'server-v2', m, 'src', 'main', 'java'))
        .filter(d => existsDir(d));
    return modules.flatMap(m => javaFilesUnder(m));
}

function existsDir(p) {
    try {
        return statSync(p).isDirectory();
    } catch {
        return false;
    }
}

/** 判别力自证：坏夹具必须被抓到、好夹具必须放过，且分母非零——否则"0 违规"是解析器自己坏了。 */
function selfTest() {
    const dir = join(HERE, 'fixtures', 'sql-shape');
    const bad = analyse('bad', readFileSync(join(dir, 'BadSelfRef.java'), 'utf8'));
    const good = analyse('good', readFileSync(join(dir, 'QualifiedSelfRef.java'), 'utf8'));
    const plain = analyse('plain', readFileSync(join(dir, 'NoSelfRef.java'), 'utf8'));
    const checks = [
        ['坏夹具解析到 ODKU 站点', bad.sites.length === 1],
        ['坏夹具解析到 1 条自引用式', bad.selfRefs.length === 1],
        ['坏夹具被点名', bad.problems.length === 1 && bad.problems[0].rule === 'R1'],
        ['限定形态好夹具不误报', good.problems.length === 0 && good.selfRefs.length === 1
            && good.sites.length === 1],
        ['无自引用的 ODKU 不误报且计入分母', plain.problems.length === 0 && plain.selfRefs.length === 0
            && plain.sites.length === 1],
    ];
    for (const [label, ok] of checks) console.log(`${ok ? 'ok  ' : 'FAIL'}  ${label}`);
    console.log(`自证分母：坏 ${bad.sites.length} 站点/${bad.selfRefs.length} 自引用/${bad.problems.length} 违规；`
        + `好 ${good.sites.length}/${good.selfRefs.length}/${good.problems.length}；`
        + `无自引用 ${plain.sites.length}/${plain.selfRefs.length}/${plain.problems.length}`);
    process.exit(checks.every(([, ok]) => ok) ? 0 : 1);
}

if (process.argv.includes('--self-test')) selfTest();

const results = scan(repoMainSources());
const { sites, refs, problems } = report(results);
for (const p of problems) {
    console.log(`[${p.rule}] ${p.file}:${p.line} ${p.message}`);
}
console.log(`扫描 server-v2 主代码：${results.filter(r => r.sites.length).length} 个文件含 `
    + `ON DUPLICATE KEY UPDATE，共 ${sites} 处站点，其中 ${refs} 处更新式引用了列本身。`);
if (sites === 0) {
    console.error('分母为 0：要么真的一处 upsert 都没有，要么解析器没读到——按未通过处理。');
    process.exit(1);
}
if (problems.length) {
    console.error(`SQL 形状违规 ${problems.length} 条`);
    process.exit(1);
}
console.log('SQL 形状门禁通过（0 违规）');
