#!/usr/bin/env node
/**
 * V2 Flyway 迁移门禁：版本连续、每条迁移有回滚、迁移脚本里没有"漏了 `--` 的散文行"。
 *
 * 存在的理由：V2 的迁移（`server-v2/feige-bootstrap/src/main/resources/db/migration`）此前
 * **没有任何脚本守**。仓里那条 `scripts/check-migration-consistency.mjs` 把目录写死在 V1 的
 * `server/feige-web/...`，它对 V2 的读数（"61 migrations, latest V61"）与 V2 无关——
 * 一条看起来通过的门禁其实什么都没看。
 *
 * 三条规则都只判语法上确定的事，不做任何数据流推断：
 *   R1 版本连续且无重复：V<n>__*.sql 的 n 必须正好是 1..max（Flyway 报
 *      "Detected failed migration / sequence mismatch" 时人要手工 repair，代价随时间涨）。
 *   R2 一对一回滚：每个 V<n> 必须有且只有一个 rollback/U<n>__*.sql；反过来出现没有 V 的 U
 *      也算违规（回滚脚本指向一个不存在的版本 = 演练时才发现是空的）。
 *   R3 注释纪律：判据收窄到"绝不会误判"的一种形状——整行去空白后**第一个字符**是中日韩字、
 *      破折号或箭头。MySQL 语句不可能以这些字符开头（标识符要么裸 ASCII 要么反引号，字符串单引号），
 *      而它恰好是本仓真出现过的那一行形状：V27 头注释里有一行以 `——⇒` 开头、丢了 `-- ` 前缀，
 *      那样一行会被 Flyway 原样送去解析、在迁移时直接语法错，而它要等一次十几分钟的集成测试才露头。
 *   R4 BOM 字节头：文件以 UTF-8 BOM（EF BB BF）开头即违规。MIG-001 的原始输入形状——
 *      U50 带 BOM，Flyway 会剥但回滚演练（Spring ScriptUtils）不剥，MySQL 收到 `?DELETE FROM …`
 *      直接语法错、演练中断，而静态门禁当时全绿。V 与 U 都查：R3 只读 V 文件内容，
 *      U 文件此前在门禁眼里只有文件名。
 *   R5 链坐标的连续性与配对：R1/R2 判的是**工作树**那份清单，而本仓一整天撞的同一缺陷族是
 *      "调用侧落链、定义留在工作树"——迁移也一样：`V14x__*.sql` 躺在工作树里，本地/staging 已经
 *      跑到 V143，链上却是 V1..V140 + V143 的洞形。Flyway 默认 `outOfOrder=false`，本仓
 *      `application.yml` 也没开（只有 `validate-on-migrate: true`），所以那只低号迁移后来入链时，
 *      任何已经越过它的库会在下一次启动被判"resolved migration not applied"而拒——这是发布判据，
 *      不是编译判据，只有打在 `git ls-tree <ref>` 上才看得见。工作树有而链上没有的**更高号**迁移
 *      不算违规（那是正常的在途工作，只有低于链最大号的洞才会把已经跑过去的库挡住）。
 *
 * 两条本轮踩在自己身上的教训（都属于"门禁看着在跑、其实在撒谎"）：
 *   · 第一版除了行首判据，还带一条"行首不是 SQL 关键字就报"的分支，在真目录上把
 *     `CREATE TABLE` 的列定义行整片报成违规——列定义行本来就不以关键字开头。已删。
 *   · 字符类**没锚定行首**：不带 `^` 的 `[<CJK 码点区间>—→⇒≠]` 命中的是"行里任何位置有中文"，
 *     真目录上报 339 条，全是 `COMMENT '中文列说明'` 这种完全合规的行。已加 `^`。
 * 判据宁可窄到漏报，不可宽到误报：一条天天误报的门禁下一轮就被人绕过去了。
 * 另：判据里的 CJK 码点一律写 `\u` 转义而不是字面汉字——Windows 的工具链会把字面汉字改码。
 *
 * 用法：
 *   node scripts/v2/check-v2-migrations.mjs              # 工作树 + 链（HEAD）两个坐标
 *   node scripts/v2/check-v2-migrations.mjs --ref=<rev>  # 换链坐标（默认 HEAD）
 *   node scripts/v2/check-v2-migrations.mjs --self-test  # 跑 fixtures 自证判别力
 *
 * 退出码非 0 即阻断。分母（迁移数 / 回滚数 / 最新号，两个坐标各一份）总是打印：
 * "0 违规"在分母为 0 时没有任何含义。git 不可用或链上一只迁移都读不到 ⇒ 退出码 2（不可用），
 * 不与"链上没有洞"共用读数。
 */
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const MIGRATION_DIR = join(REPO, 'server-v2', 'feige-bootstrap', 'src', 'main', 'resources', 'db', 'migration');
const ROLLBACK_DIR = join(MIGRATION_DIR, 'rollback');
/** 同一个目录的**链坐标**写法（`git ls-tree` 要仓库相对的 posix 路径，不是绝对路径）。 */
const CHAIN_DIR = 'server-v2/feige-bootstrap/src/main/resources/db/migration';

/** R3 唯一的判据：CJK 表意文字、破折号 `—`、箭头 `→ ⇒ ≠` 开头的行不可能是 SQL。 */
const PROSE_FIRST_CHAR = /^[㐀-鿿豈-﫿—→⇒≠]/;

/** R4 唯一的判据：文件头三个字节是 UTF-8 BOM（EF BB BF）。 */
export function hasUtf8Bom(buffer) {
    return buffer.length >= 3 && buffer[0] === 0xEF && buffer[1] === 0xBB && buffer[2] === 0xBF;
}

/**
 * 找出"看起来就不是 SQL"的行。`--` 行注释与块注释里的内容一律跳过——块注释里没有语句，
 * 判它没有意义（V2 那 28 条迁移目前一条块注释都没有，这条分支只为将来留着）。
 */
export function findProseLines(source) {
    const hits = [];
    let inBlockComment = false;
    const lines = source.split(/\r?\n/);
    for (let index = 0; index < lines.length; index += 1) {
        const trimmed = lines[index].trim();
        if (inBlockComment) {
            if (trimmed.includes('*/')) inBlockComment = false;
            continue;
        }
        if (trimmed.startsWith('/*')) {
            inBlockComment = !trimmed.includes('*/');
            continue;
        }
        if (trimmed === '' || trimmed.startsWith('--')) continue;
        if (PROSE_FIRST_CHAR.test(trimmed)) hits.push({ line: index + 1, text: trimmed.slice(0, 60) });
    }
    return hits;
}

/** 纯函数：给定迁移名与回滚名清单，给出四规则的违规清单与分母。 */
export function checkMigrationSets(migrationNames, rollbackNames, proseOf, bomOf) {
    const problems = [];
    const versionOf = (name) => Number(name.match(/^[VU](\d+)__/)?.[1] ?? NaN);
    const byVersion = new Map();
    for (const name of migrationNames.filter((n) => /^V\d+__.*\.sql$/i.test(n))) {
        const v = versionOf(name);
        if (byVersion.has(v)) problems.push({ rule: 'R1', detail: `版本重复：${byVersion.get(v)} 与 ${name}` });
        byVersion.set(v, name);
    }
    const ignoredMigrations = migrationNames.filter((n) => !/^V\d+__.*\.sql$/i.test(n));
    const versions = [...byVersion.keys()].sort((a, b) => a - b);
    if (versions.length === 0) problems.push({ rule: 'R1', detail: '一个迁移脚本都没扫到：门禁失去意义' });
    if (versions.length && versions[0] !== 1) problems.push({ rule: 'R1', detail: `版本不是从 V1 起：最小是 V${versions[0]}` });
    for (let v = 1; v <= versions[versions.length - 1]; v += 1) {
        if (!byVersion.has(v)) problems.push({ rule: 'R1', detail: `版本缺口：没有 V${v}__*.sql` });
    }

    const rollbackVersions = new Map();
    for (const name of rollbackNames.filter((n) => /^U\d+__.*\.sql$/i.test(n))) {
        const v = versionOf(name);
        if (rollbackVersions.has(v)) {
            problems.push({ rule: 'R2', detail: `回滚重复：U${v} 有两条（${rollbackVersions.get(v)} / ${name}）` });
        }
        rollbackVersions.set(v, name);
    }
    const ignoredRollbacks = rollbackNames.filter((n) => !/^U\d+__.*\.sql$/i.test(n));
    for (const v of versions) {
        if (!rollbackVersions.has(v)) {
            problems.push({ rule: 'R2', detail: `V${v}（${byVersion.get(v)}）没有配对的 rollback/U${v}__*.sql` });
        }
    }
    for (const [v, name] of rollbackVersions) {
        if (!byVersion.has(v)) problems.push({ rule: 'R2', detail: `孤儿回滚：${name} 指向不存在的 V${v}` });
    }

    for (const v of versions) {
        for (const hit of proseOf(byVersion.get(v), v)) {
            problems.push({ rule: 'R3', detail: `V${v}（${byVersion.get(v)}）第 ${hit.line} 行不是 SQL 也不是注释：${hit.text}` });
        }
    }

    // R4：V 与 U 都查字节头。U 文件此前在门禁眼里只有文件名（R3 不读回滚内容），
    // MIG-001 那种"单测/门禁全绿、真库演练才炸"的输入形状由本条堵住。
    for (const [v, name] of byVersion) {
        if (bomOf(name)) {
            problems.push({ rule: 'R4', detail: `V${v}（${name}）以 UTF-8 BOM 开头（EF BB BF）` });
        }
    }
    for (const name of rollbackVersions.values()) {
        if (bomOf(name)) {
            problems.push({ rule: 'R4', detail: `回滚 ${name} 以 UTF-8 BOM 开头（EF BB BF）：回滚演练用 Spring ScriptUtils 执行、不剥 BOM，首条语句会收到 \\uFEFF 前缀而语法错` });
        }
    }
    return {
        problems,
        counts: {
            migrations: versions.length,
            rollbacks: rollbackVersions.size,
            latest: versions[versions.length - 1] ?? 0,
            ignoredMigrations: ignoredMigrations.length,
            ignoredRollbacks: ignoredRollbacks.length,
        },
    };
}

/**
 * R5：把"版本连续 + V↔U 配对"打在**链上**那份清单（`git ls-tree <ref>` 的 basename）。
 * 与 R1/R2 分开发规则号，是为了让读数能指明坐标：同一句"没有 V141__*.sql"，
 * 在工作树里是"目录被删了"，在链上是"这笔迁移从没被 add"——两件不同的事，修法也不同。
 */
export function checkChainSets(migrationNames, rollbackNames) {
    const problems = [];
    const versionOf = (name) => Number(name.match(/^[VU](\d+)__/)?.[1] ?? NaN);
    const byVersion = new Map();
    for (const name of migrationNames.filter((n) => /^V\d+__.*\.sql$/i.test(n))) {
        const v = versionOf(name);
        if (byVersion.has(v)) problems.push({ rule: 'R5', detail: `链上版本重复：${byVersion.get(v)} 与 ${name}` });
        byVersion.set(v, name);
    }
    const versions = [...byVersion.keys()].sort((a, b) => a - b);
    if (versions.length && versions[0] !== 1) {
        problems.push({ rule: 'R5', detail: `链上版本不是从 V1 起：最小是 V${versions[0]}` });
    }
    for (let v = 1; v <= versions[versions.length - 1]; v += 1) {
        if (!byVersion.has(v)) {
            problems.push({ rule: 'R5', detail: `链上版本缺口：没有 V${v}__*.sql`
                + `（工作树里若已有它 ⇒ 从没被 add；已经跑到 V${versions[versions.length - 1]} 的库`
                + `下一次启动会被 Flyway 判 "resolved migration not applied" 而拒）` });
        }
    }
    const rollbackVersions = new Map();
    for (const name of rollbackNames.filter((n) => /^U\d+__.*\.sql$/i.test(n))) {
        rollbackVersions.set(versionOf(name), name);
    }
    for (const v of versions) {
        if (!rollbackVersions.has(v)) {
            problems.push({ rule: 'R5', detail: `链上 V${v}（${byVersion.get(v)}）没有配对的链上 rollback/U${v}__*.sql` });
        }
    }
    for (const [v, name] of rollbackVersions) {
        if (!byVersion.has(v)) problems.push({ rule: 'R5', detail: `链上孤儿回滚：${name} 指向不存在的 V${v}` });
    }
    return {
        problems,
        counts: {
            chainMigrations: versions.length,
            chainRollbacks: rollbackVersions.size,
            chainLatest: versions[versions.length - 1] ?? 0,
        },
    };
}

/** R5 的空转闸：读不到链上迁移＝判不了，不是"链上干净"。 */
export function chainUnusableReason(counts) {
    if (counts.chainMigrations === 0) {
        return '链上一只迁移都没读到 ⇒ 目录搬过、ref 不存在或 git 不可用，本次链坐标结论作废';
    }
    return null;
}

/** 链坐标的文件清单：`git ls-tree -r --name-only <ref>`，取 basename 后按 V/U 分组。 */
function readChainNames(ref) {
    const out = execFileSync('git', ['ls-tree', '-r', '--name-only', ref, '--', CHAIN_DIR],
        { cwd: REPO, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] });
    const migrations = [];
    const rollbacks = [];
    for (const path of out.split('\n').filter(Boolean)) {
        if (!path.endsWith('.sql')) continue;
        const name = path.slice(path.lastIndexOf('/') + 1);
        if (path.startsWith(`${CHAIN_DIR}/rollback/`)) rollbacks.push(name);
        else migrations.push(name);
    }
    return { migrations, rollbacks };
}

/**
 * fixtures 自证：每条规则都要"红，而且红在该红的那一条上"，干净样本必须全绿。
 *
 * 只断言"退出码非 0"不够：别的规则先炸了，"要求红"的判据照样通过。
 * 所以这里断言**命中规则集合与期望完全相等**，且三条"期望为空"的用例必须真的全绿。
 */
function selfTest() {
    const cleanV1 = '-- 基线注释\nALTER TABLE t ADD COLUMN c INT NULL;\n';
    const cleanV2 = '-- x\nCREATE INDEX i ON t (c);\n';
    const cases = [];
    const run = (label, migrations, rollbacks, expectRules, rollbackContents = {}) => {
        const { problems } = checkMigrationSets(Object.keys(migrations), rollbacks,
            (name) => findProseLines(migrations[name]),
            (name) => (migrations[name] ?? rollbackContents[name] ?? '').codePointAt(0) === 0xFEFF);
        const fired = new Set(problems.map((p) => p.rule));
        const ok = [...expectRules].every((r) => fired.has(r))
            && (expectRules.size > 0 ? fired.size === expectRules.size : fired.size === 0);
        cases.push({ label, ok, got: [...fired].sort().join(',') || '（无）', want: [...expectRules].sort().join(',') || '（无）' });
    };

    run('干净样本（V1+V2 各有回滚、无散文行）',
        { 'V1__a.sql': cleanV1, 'V2__b.sql': cleanV2 }, ['U1__a.sql', 'U2__b.sql'], new Set());
    run('R1：中间缺一个版本',
        { 'V1__a.sql': cleanV1, 'V3__c.sql': cleanV2 }, ['U1__a.sql', 'U3__c.sql'], new Set(['R1']));
    run('R1：版本重复',
        { 'V1__a.sql': cleanV1, 'V1__dup.sql': cleanV2 }, ['U1__a.sql'], new Set(['R1']));
    run('R1：不从 V1 起',
        { 'V2__b.sql': cleanV2 }, ['U2__b.sql'], new Set(['R1']));
    run('R2：最新一条没有回滚',
        { 'V1__a.sql': cleanV1, 'V2__b.sql': cleanV2 }, ['U1__a.sql'], new Set(['R2']));
    run('R2：孤儿回滚 U9',
        { 'V1__a.sql': cleanV1, 'V2__b.sql': cleanV2 }, ['U1__a.sql', 'U2__b.sql', 'U9__ghost.sql'], new Set(['R2']));
    run('R3：散文行丢了 -- 前缀（V27 那次的真形状）',
        { 'V1__a.sql': '-- 头注释\n——⇒ 这一行没有注释前缀，会被原样送去解析\n' + cleanV1, 'V2__b.sql': cleanV2 },
        ['U1__a.sql', 'U2__b.sql'], new Set(['R3']));
    run('R3：中文开头的游离行',
        { 'V1__a.sql': '-- 头注释\n所以这一行不是 SQL\n' + cleanV2, 'V2__b.sql': cleanV2 },
        ['U1__a.sql', 'U2__b.sql'], new Set(['R3']));
    run('R3：注释里的中文不算违规（防误报的边界）',
        { 'V1__a.sql': '-- 所以这一行是注释，合规\n' + cleanV2, 'V2__b.sql': cleanV2 },
        ['U1__a.sql', 'U2__b.sql'], new Set());
    run('R4：V 文件带 UTF-8 BOM',
        { 'V1__a.sql': '\uFEFF' + cleanV1, 'V2__b.sql': cleanV2 }, ['U1__a.sql', 'U2__b.sql'], new Set(['R4']));
    run('R4：回滚文件带 UTF-8 BOM（MIG-001 的真形状：U 文件此前连内容都不被门禁读）',
        { 'V1__a.sql': cleanV1, 'V2__b.sql': cleanV2 }, ['U1__a.sql', 'U2__b.sql'], new Set(['R4']),
        { 'U2__b.sql': '\uFEFFDELETE FROM t;\n' });

    const runChain = (label, migrations, rollbacks, expectRules) => {
        const { problems } = checkChainSets(migrations, rollbacks);
        const fired = new Set(problems.map((p) => p.rule));
        const ok = [...expectRules].every((r) => fired.has(r))
            && (expectRules.size > 0 ? fired.size === expectRules.size : fired.size === 0);
        cases.push({ label, ok, got: [...fired].sort().join(',') || '（无）', want: [...expectRules].sort().join(',') || '（无）' });
    };
    const allV = (n) => Array.from({ length: n }, (_, i) => `V${i + 1}__x.sql`);
    const allU = (n) => Array.from({ length: n }, (_, i) => `U${i + 1}__x.sql`);
    runChain('R5：链上干净（V1..V5 连续且各有回滚）', allV(5), allU(5), new Set());
    runChain('R5：链上中间缺一只（真形状：工作树有 V141、链上没有）',
        ['V1__a.sql', 'V2__a.sql', 'V3__a.sql', 'V5__a.sql'], ['U1__a.sql', 'U2__a.sql', 'U3__a.sql', 'U5__a.sql'],
        new Set(['R5']));
    runChain('R5：链上 V 落链而 U 没落（回滚演练在干净检出上会找不到脚本）',
        ['V1__a.sql', 'V2__a.sql'], ['U1__a.sql'], new Set(['R5']));
    runChain('R5：链上孤儿回滚', ['V1__a.sql'], ['U1__a.sql', 'U9__ghost.sql'], new Set(['R5']));
    // 反误报对照：链最大号低于工作树是**正常的在途工作**，只有低于链最大号的洞才挡得住已跑过去的库。
    runChain('R5 不得误报：链上 V1..V3 齐、工作树另有 V4 未落链（在途工作不算洞）', allV(3), allU(3), new Set());
    cases.push({
        label: 'R5 空转闸：链上一只迁移都读不到时必须判"不可用"，不许读成"链上没有洞"',
        ok: chainUnusableReason({ chainMigrations: 0 }) !== null && chainUnusableReason({ chainMigrations: 5 }) === null,
        got: chainUnusableReason({ chainMigrations: 0 }) === null ? '（判成可用）' : '（判成不可用）',
        want: '（判成不可用）',
    });

    let failed = 0;
    for (const c of cases) {
        if (!c.ok) failed += 1;
        console.log(`[check-v2-migrations:self-test] ${c.ok ? 'ok  ' : 'FAIL'} ${c.label} → 命中 ${c.got}（期望 ${c.want}）`);
    }
    console.log(`[check-v2-migrations:self-test] ${cases.length - failed}/${cases.length} 条符合预期`);
    process.exit(failed === 0 ? 0 : 1);
}

function main() {
    if (process.argv.includes('--self-test')) selfTest();
    const refArg = process.argv.find((a) => a.startsWith('--ref='));
    const ref = refArg ? refArg.slice('--ref='.length) : 'HEAD';
    if (!existsSync(MIGRATION_DIR)) {
        console.error(`[check-v2-migrations] 迁移目录不存在：${MIGRATION_DIR}`);
        process.exit(2);
    }
    const migrations = readdirSync(MIGRATION_DIR).filter((n) => n.endsWith('.sql'));
    const rollbacks = existsSync(ROLLBACK_DIR) ? readdirSync(ROLLBACK_DIR).filter((n) => n.endsWith('.sql')) : [];
    const bomOf = (name) => hasUtf8Bom(readFileSync(join(/^U\d+__/.test(name) ? ROLLBACK_DIR : MIGRATION_DIR, name)));
    const { problems, counts } = checkMigrationSets(migrations, rollbacks,
        (name) => findProseLines(readFileSync(join(MIGRATION_DIR, name), 'utf8')), bomOf);
    for (const p of problems) console.log(`[check-v2-migrations] ${p.rule} ${p.detail}`);
    console.log(`[check-v2-migrations] {"migrations":${counts.migrations},"rollbacks":${counts.rollbacks},`
        + `"latest":"V${counts.latest}","ignoredMigrations":${counts.ignoredMigrations},`
        + `"ignoredRollbacks":${counts.ignoredRollbacks},"problems":${problems.length}}`);

    let chainProblems = [];
    let chainCounts = null;
    let unusable = null;
    try {
        const chain = readChainNames(ref);
        const r = checkChainSets(chain.migrations, chain.rollbacks);
        chainProblems = r.problems;
        chainCounts = r.counts;
        unusable = chainUnusableReason(r.counts);
        for (const p of chainProblems) console.log(`[check-v2-migrations] ${p.rule} ${p.detail}`);
        console.log(`[check-v2-migrations] {"ref":"${ref}","chainMigrations":${r.counts.chainMigrations},`
            + `"chainRollbacks":${r.counts.chainRollbacks},"chainLatest":"V${r.counts.chainLatest}",`
            + `"chainProblems":${chainProblems.length}}`);
    } catch (err) {
        unusable = `读不到链坐标 ${ref}：${String(err.stderr ?? err.message).trim().slice(0, 200)}`;
        console.log(`[check-v2-migrations] {"ref":"${ref}","chainMigrations":0,"chainProblems":"不可读"}`);
    }
    // 判不了就 exit 2，绝不与"链上没有洞"共用一个读数（同一个 workflow 里 R1..R4 全绿也救不了它）。
    if (unusable) {
        console.error(`[check-v2-migrations] 不可用：${unusable}`);
        process.exit(2);
    }
    const total = problems.length + chainProblems.length;
    if (total) {
        console.error(`[check-v2-migrations] 阻断：工作树 ${problems.length} 条 + 链上（${ref}）${chainProblems.length} 条`
            + `违规（规则见文件头 R1..R5）`);
        process.exit(1);
    }
    console.log(`[check-v2-migrations] 通过：工作树 V1..V${counts.latest} 连续、回滚一对一、无游离散文行、V/U 均无 UTF-8 BOM；`
        + `链上 ${ref} 的 V1..V${chainCounts.chainLatest}（${chainCounts.chainMigrations} 只）连续且各有回滚`);
}

main();
