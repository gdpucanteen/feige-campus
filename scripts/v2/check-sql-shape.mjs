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
 *       带表名限定的 `field(name("table", "col"), …)` 视为合规（它就是"当前行"）。
 *   R3  拿"给人看的冲突文案"当唯一键分类判据：`duplicateKeyDetail(ex).contains(uk)` 或
 *       先 `String detail = duplicateKeyDetail(ex)` 再 `detail.contains(uk)`。
 *       `DuplicateKeys.detail` 截到 300 字符，而 jOOQ 把整段 SQL 放在消息开头、MySQL 的
 *       `for key 'tbl.uk_x'` 点名在尾部——列多的那张表上窗口被 SQL 吃光，`contains` 恒为假，
 *       本该幂等命中的重复写就被翻成 CONFLICT（真库 IT 现读 + 夹具改同形后 9 条单测现红，§97）。
 *       合规写法是 `DuplicateKeys.conflictsOn(ex, "uk_x")`（只认数据库点名的裸键名）。
 *   R4  `conflictsOn(ex, KEY)` 里的 KEY 必须是某个 Flyway 迁移里真的创建过的唯一索引名。
 *       名字打错时这条判据恒为假，分支永不走——静态看"代码写得挺对"，运行时全按 CONFLICT 处理。
 *       `PRIMARY` 豁免（主键不是命名索引）。常量在本文件解析不到字面量时报 `R4?`，不当通过。
 *
 * 用法：
 *   node scripts/v2/check-sql-shape.mjs                # 扫全仓 server-v2 主代码
 *   node scripts/v2/check-sql-shape.mjs --self-test    # 跑 fixtures 的判别力自证
 *
 * 退出码非 0 即阻断合并。分母（扫到的 ODKU 站点数 / 自引用式数 / 分类调用点数 / 迁移里的唯一索引数）
 * 总是打印，因为"0 违规"在分母为 0 时没有任何含义。
 */
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, dirname, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const MIGRATION_DIR = join(REPO, 'server-v2', 'feige-bootstrap', 'src', 'main', 'resources', 'db', 'migration');
/** R4 的下限：现读 98 个唯一索引名；低于此值就当解析器瞎了，而不是"库里真没几个唯一键"。 */
const INDEX_FLOOR = 50;
const SELF_REF_OPERATORS = ['add', 'subtract', 'minus', 'plus', 'mul', 'multiply', 'times', 'divide'];

/** 数据库消息里 `for key 'tbl.uk_x'` 的捕获组：整条 cause 链都不点名时才会走到文案兜底。 */
const TEXT_CLASSIFY = /(?:duplicateKeyDetail|DuplicateKeys\s*\.\s*detail)\s*\([^)]*\)\s*\.\s*(contains|equals|startsWith|matches|indexOf)\s*\(/g;
const TEXT_ASSIGN = /String\s+(\w+)\s*\s*=\s*(?:\w+\s*\.\s*)?duplicateKeyDetail\s*\(/g;
const CLASSIFY_CALL = /conflictsOn\s*\(([^;]*?),\s*(?:"([^"]+)"|([A-Za-z_]\w*))\s*\)/g;
const STRING_CONSTANT = /String\s+(\w+)\s*=\s*"([^"]*)"/g;

function lineOf(source, index) {
    return source.slice(0, index).split('\n').length;
}

/** 迁移里创建过的唯一索引名（`UNIQUE KEY`/`ADD UNIQUE KEY`/`UNIQUE INDEX`/`CREATE UNIQUE INDEX`）。 */
function uniqueIndexNames() {
    const names = new Set();
    for (const file of readdirSync(MIGRATION_DIR)) {
        if (!file.endsWith('.sql')) continue;
        const sql = readFileSync(join(MIGRATION_DIR, file), 'utf8');
        for (const m of sql.matchAll(/UNIQUE\s+(?:KEY|INDEX)\s+`?([A-Za-z0-9_]+)`?/gi)) {
            names.add(m[1]);
        }
    }
    return names;
}

/** 一个 .java 文件：列常量表 + ODKU 窗口里的自引用式。 */
function analyse(name, source, indexes = new Set()) {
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
    // ---- R3：被截断的冲突文案不许当分类判据（直接形状）
    for (const m of source.matchAll(TEXT_CLASSIFY)) {
        problems.push({
            rule: 'R3', file: name, line: lineOf(source, m.index),
            message: '唯一键冲突的分类不能读 duplicateKeyDetail()/DuplicateKeys.detail() 的返回值：'
                + '那是截到 300 字符的排障文案，宽表 INSERT 的 SQL 前缀会把尾部 `for key \'tbl.uk_x\'` 挤出窗口，'
                + '`' + m[1] + '`' + ' 于是恒为假——本该幂等命中的重复写被翻成 CONFLICT。'
                + '改法：DuplicateKeys.conflictsOn(ex, "uk_x")（文案仍可用于报错信息本身）。',
        });
    }
    // ---- R3：两步形状（先赋值给局部变量，再拿它分类）
    const textVars = new Set();
    for (const m of source.matchAll(TEXT_ASSIGN)) textVars.add(m[1]);
    for (const variable of textVars) {
        const use = new RegExp(`\\b${variable}\\s*\\.\\s*(contains|equals|startsWith|matches|indexOf)\\s*\\(`, 'g');
        for (const m of source.matchAll(use)) {
            problems.push({
                rule: 'R3', file: name, line: lineOf(source, m.index),
                message: `局部变量 ${variable} 来自被截断的冲突文案，却被 ${variable}.${m[1]}(...) 当成分类判据。`
                    + '改法：DuplicateKeys.conflictsOn(ex, "uk_x")。',
            });
        }
    }

    // ---- R4：conflictsOn 比对的键名必须是迁移里真创建过的唯一索引
    const literals = new Map();
    for (const m of source.matchAll(STRING_CONSTANT)) {
        if (literals.has(m[1]) && literals.get(m[1]) !== m[2]) literals.set(m[1], undefined);
        else if (!literals.has(m[1])) literals.set(m[1], m[2]);
    }
    // 形参位上的 String 名字：`conflictsOn(Throwable ex, String indexName)` 这种是端口层转发，
    // 键名由调用方给，本文件里没有可比对的常量——转发不算判定点（但算分母，得让读数看得出少了谁）。
    const params = new Set();
    for (const m of source.matchAll(/String\s+(\w+)\s*(?:,|\))/g)) params.add(m[1]);
    const classifySites = [];
    const passthrough = [];
    for (const m of source.matchAll(CLASSIFY_CALL)) {
        const line = lineOf(source, m.index);
        const key = m[2] !== undefined ? m[2] : literals.get(m[3]);
        classifySites.push({ line, key: key === undefined ? null : key, raw: m[2] ?? m[3] });
        if (key === undefined) {
            if (params.has(m[3])) {
                passthrough.push({ line, raw: m[3] });
                continue;
            }
            problems.push({
                rule: 'R4?', file: name, line,
                message: `conflictsOn(..., ${m[3]}) 的第三个参数在本文件里既不是字符串字面量也不是常量声明`
                    + '（同名两次赋值不同值也算），无法核对它是不是真实索引名——按未通过处理。',
            });
            continue;
        }
        if (key === 'PRIMARY') continue;   // 主键不是命名索引，DDL 里查不到
        if (!indexes.has(key)) {
            problems.push({
                rule: 'R4', file: name, line,
                message: `conflictsOn 比对的 "${key}" 不是任何 Flyway 迁移里创建过的唯一索引名：`
                    + '这条判据恒为假，本该命中幂等/业务冲突的分支永远走不到，重复写一律被翻成 CONFLICT。',
            });
        }
    }

    return { name, sites, selfRefs, classifySites, passthrough, problems };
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

function scan(paths, indexes) {
    const results = [];
    for (const p of paths) results.push(analyse(relative(REPO, p).replace(/\\/g, '/'), readFileSync(p, 'utf8'), indexes));
    return results;
}

function report(results) {
    const sites = results.reduce((n, r) => n + r.sites.length, 0);
    const refs = results.reduce((n, r) => n + r.selfRefs.length, 0);
    const classify = results.reduce((n, r) => n + r.classifySites.length, 0);
    const passthrough = results.reduce((n, r) => n + r.passthrough.length, 0);
    const problems = results.flatMap(r => r.problems);
    return { sites, refs, classify, passthrough, problems };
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
    const indexes = new Set(['uk_widget', 'uk_gadget']);
    const bad = analyse('bad', readFileSync(join(dir, 'BadSelfRef.java'), 'utf8'));
    const good = analyse('good', readFileSync(join(dir, 'QualifiedSelfRef.java'), 'utf8'));
    const plain = analyse('plain', readFileSync(join(dir, 'NoSelfRef.java'), 'utf8'));
    const badKey = analyse('badKey', readFileSync(join(dir, 'BadKeyClassify.java'), 'utf8'), indexes);
    const goodKey = analyse('goodKey', readFileSync(join(dir, 'GoodKeyClassify.java'), 'utf8'), indexes);
    const r3 = badKey.problems.filter(p => p.rule === 'R3').length;
    const r4 = badKey.problems.filter(p => p.rule === 'R4').length;
    const checks = [
        ['坏夹具解析到 ODKU 站点', bad.sites.length === 1],
        ['坏夹具解析到 1 条自引用式', bad.selfRefs.length === 1],
        ['坏夹具被点名', bad.problems.length === 1 && bad.problems[0].rule === 'R1'],
        ['限定形态好夹具不误报', good.problems.length === 0 && good.selfRefs.length === 1
            && good.sites.length === 1],
        ['无自引用的 ODKU 不误报且计入分母', plain.problems.length === 0 && plain.selfRefs.length === 0
            && plain.sites.length === 1],
        ['R3 抓到两条文案分类（直接 + 两步形状）', r3 === 2],
        ['R4 抓到迁移里不存在的索引名', r4 === 1],
        ['坏夹具的合规调用点仍计入分母（不被违规计数掩盖）', badKey.classifySites.length === 2],
        ['好夹具 0 违规且三个调用点都被读到', goodKey.problems.length === 0 && goodKey.classifySites.length === 3],
        ['PRIMARY 豁免：主键不参与 DDL 比对也不误报', goodKey.classifySites.some(s => s.key === 'PRIMARY')],
        ['端口层转发（形参位）不算判定点也不报 R4?', goodKey.passthrough.length === 1
            && goodKey.passthrough[0].raw === 'indexName'],
        ['转发被认出来的同时，真判定点没被一起放过（键名字面量仍被比对）',
            badKey.passthrough.length === 0 && r4 === 1],
    ];
    for (const [label, ok] of checks) console.log(`${ok ? 'ok  ' : 'FAIL'}  ${label}`);
    console.log(`自证分母：坏 ${bad.sites.length} 站点/${bad.selfRefs.length} 自引用/${bad.problems.length} 违规；`
        + `好 ${good.sites.length}/${good.selfRefs.length}/${good.problems.length}；`
        + `无自引用 ${plain.sites.length}/${plain.selfRefs.length}/${plain.problems.length}；`
        + `键分类 坏 ${badKey.classifySites.length} 点/${r3} R3/${r4} R4，`
        + `好 ${goodKey.classifySites.length} 点（含 ${goodKey.passthrough.length} 转发）`);
    process.exit(checks.every(([, ok]) => ok) ? 0 : 1);
}

if (process.argv.includes('--self-test')) selfTest();

const indexes = uniqueIndexNames();
const results = scan(repoMainSources(), indexes);
const { sites, refs, classify, passthrough, problems } = report(results);
for (const p of problems) {
    console.log(`[${p.rule}] ${p.file}:${p.line} ${p.message}`);
}
console.log(`扫描 server-v2 主代码：${results.filter(r => r.sites.length).length} 个文件含 `
    + `ON DUPLICATE KEY UPDATE，共 ${sites} 处站点，其中 ${refs} 处更新式引用了列本身。`);
console.log(`唯一键冲突分类：${classify} 处 conflictsOn（${passthrough} 处是端口层转发，不比 DDL）；`
    + `DDL 侧解析出 ${indexes.size} 个唯一索引名可比对。`);
if (sites === 0) {
    console.error('分母为 0：要么真的一处 upsert 都没有，要么解析器没读到——按未通过处理。');
    process.exit(1);
}
if (classify - passthrough === 0) {
    console.error('判定点为 0：一处"拿常量分类"的 conflictsOn 调用点都没扫到，说明扫描器或写法变了，'
        + '而不是"仓库没有判重分支"——按未通过处理。');
    process.exit(1);
}
if (indexes.size < INDEX_FLOOR) {
    console.error(`迁移目录只解析出 ${indexes.size} 个唯一索引名（下限 ${INDEX_FLOOR}）：`
        + '要么 DDL 真这么少，要么 UNIQUE KEY/UNIQUE INDEX 的正则没读到，R4 此时是瞎的——按未通过处理。');
    process.exit(1);
}
if (problems.length) {
    console.error(`SQL 形状违规 ${problems.length} 条`);
    process.exit(1);
}
console.log('SQL 形状门禁通过（0 违规）');
