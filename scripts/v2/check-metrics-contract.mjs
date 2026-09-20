#!/usr/bin/env node
/**
 * V2 指标契约门禁（附录B Task 13；台账 B-2）。
 *
 * 要拦的是这一类事故：告警规则里写 `feige_v2_tenant_mismatch_total`，Java 侧注册成
 * `feige.v2.tenant.mismatch`（少了一个 _total 的来源），或者把 Counter 建成 Gauge。
 * 两种情况下 Prometheus 都"有指标"、规则也"存在"，但 `increase(...)` 永远匹配不到序列 ——
 * 这条 critical 告警就此静默失效。本轮已抓到两枚同形状的（VC-171 的 B、VC-175 的 B-1：
 * 判据被引用却没人服务），指标是第三个引用面，所以做成机器门禁而不是靠表格。
 *
 * 判据（任一条不成立即退出码 1）：
 *   C0 分母自证：第 3 节必须解析得出（标题被改或表形变了就判失败，不能"解析不到 = 没有违规"）
 *   C1 被告警规则引用的名字必须在契约里（否则规则永远匹配不到）
 *   C2 文档自身口径：第 3 节里 Counter 行的名字必须以 _total 结尾，_total 结尾的必须标 Counter
 *   C3 Java 侧注册的每个名字，归一化后必须命中契约某条（拦 typo / 拦自造名）
 *   C4 注册用的仪表种类必须与文档声明的类型一致（Counter≠Gauge，Histogram≠Timer）
 *   C5 命中契约的注册条目数不得低于下限（棘轮：只准上调，防止接好的线被默默拆掉）
 *   C6 被告警引用但尚未注册的名字必须逐个写进第 7 节
 *      （缺口要带归属；只报一个数字，第二天就没人知道少的是哪几条）
 *
 * 用法：
 *   node scripts/v2/check-metrics-contract.mjs            # 真仓判定
 *   node scripts/v2/check-metrics-contract.mjs --json     # 机器可读
 *   node scripts/v2/check-metrics-contract.mjs --selftest # 喂已知坏样本，断言每条判据都能红
 *
 * 退出码：0 = 通过；1 = 有判据失败或自证失败。
 */
import { mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const DOC = 'docs/architecture-v2/OBSERVABILITY.md';
const RULES = 'docker-v2/monitoring/rules/v2-alerts.yml';
const SOURCE_ROOT = 'server-v2';

/** 棘轮下限：只准上调。下调就等于把 C5 改成装饰。 */
const REGISTERED_MINIMUM = 3;
/** 自证里对真仓解析规模的断言（低于它说明解析器与文档同时漂移）。 */
const REAL_TREE_TYPED_ROWS = 20;

const KIND_BY_TYPE_WORD = {
    counter: 'counter', gauge: 'gauge', histogram: 'timer', timer: 'timer', summary: 'summary',
};

/** Micrometer 注册名 → Prometheus 暴露名候选。真导出器那条规则由单测钉住（见 VC-176 证据第四节）。 */
function expositionCandidates(name, kind) {
    const base = name.replace(/[.:]/g, '_');
    if (kind === 'counter') return [`${base}_total`, base];
    if (kind === 'timer') return [`${base}_seconds`, `${base}_count`, `${base}_sum`, `${base}_bucket`, base];
    if (kind === 'summary') return [base, `${base}_count`, `${base}_sum`];
    return [base];
}

function walkJavaFiles(root) {
    const found = [];
    const stack = [root];
    while (stack.length > 0) {
        const cursor = stack.pop();
        let entries;
        try {
            entries = readdirSync(cursor, { withFileTypes: true });
        } catch (unreadable) {
            continue;
        }
        for (const entry of entries) {
            const full = join(cursor, entry.name);
            if (entry.isDirectory()) {
                if (entry.name !== 'target' && entry.name !== 'node_modules') stack.push(full);
            } else if (entry.name.endsWith('.java') && `${full}${sep}`.includes(`${sep}src${sep}main${sep}java${sep}`)) {
                found.push(full);
            }
        }
    }
    return found.sort();
}

function sliceHeading(text, marker) {
    const start = text.indexOf(marker);
    if (start < 0) return null;
    const next = text.indexOf('\n## ', start + marker.length);
    return next < 0 ? text.slice(start) : text.slice(start, next);
}

/** 契约 = 文档里所有反引号包住的 feige_v2_* 名字（第 6 节会写成 `name{label=...}`，也要认得）；
 *  类型只在第 3 节的表行里取。 */
function parseContract(docText) {
    const entries = new Map();
    for (const match of docText.matchAll(/`(feige_v2_[a-z0-9_]+)(?:\{[^`]*)?`/g)) {
        if (!entries.has(match[1])) entries.set(match[1], { type: null, section: null });
    }
    let typedRows = 0;
    const section3 = sliceHeading(docText, '## 3.');
    if (section3) {
        for (const row of section3.matchAll(/^\|\s*`(feige_v2_[a-z0-9_]+)`\s*\|\s*([A-Za-z]+)\s*\|/gm)) {
            const entry = entries.get(row[1]);
            if (!entry) continue;
            entry.type = row[2].toLowerCase();
            entry.section = '3';
            typedRows++;
        }
    }
    return { entries, typedRows, section3Found: section3 !== null, section7: sliceHeading(docText, '## 7.') ?? '' };
}

function parseRuleNames(yamlText) {
    const names = new Set();
    for (const match of yamlText.matchAll(/\b(feige_v2_[a-z0-9_]+)\b/g)) names.add(match[1]);
    return names;
}

/** 注册点：字符串字面量与 `static final String` 常量名都认（本仓两种写法都有）。 */
function parseRegistrations(repo) {
    const found = [];
    for (const file of walkJavaFiles(join(repo, SOURCE_ROOT))) {
        const text = readFileSync(file, 'utf8');
        if (!/feige\.v2\.[a-z]/.test(text)) continue;
        const constants = new Map();
        for (const match of text.matchAll(/String\s+([A-Z][A-Z0-9_]*)\s*=\s*"(feige\.v2\.[a-z0-9_.]+)"/g)) {
            constants.set(match[1], match[2]);
        }
        const record = (kind, token) => {
            if (!token) return;
            const name = constants.get(token) ?? (token.startsWith('feige.v2.') ? token : null);
            if (name) found.push({ name, kind, file: relative(repo, file).split(sep).join('/') });
        };
        for (const match of text.matchAll(/(?:\.|\b)(counter|timer|summary)\(\s*(?:"([^"]+)"|([A-Z][A-Z0-9_]*))/g)) {
            record(match[1], match[2] || match[3]);
        }
        for (const match of text.matchAll(/Gauge\.builder\(\s*(?:"([^"]+)"|([A-Z][A-Z0-9_]*))/g)) {
            record('gauge', match[1] || match[2]);
        }
    }
    return found;
}

function analyze(repo) {
    let docText;
    let rulesText;
    try {
        docText = readFileSync(join(repo, DOC), 'utf8');
    } catch (missing) {
        return { failures: [`C0 输入缺失：读不到 ${DOC} —— 契约判不了，不能记成"没有违规"`], covered: [] };
    }
    try {
        rulesText = readFileSync(join(repo, RULES), 'utf8');
    } catch (missing) {
        return { failures: [`C0 输入缺失：读不到 ${RULES} —— 契约判不了，不能记成"没有违规"`], covered: [] };
    }

    const contract = parseContract(docText);
    const entries = contract.entries;
    const failures = [];
    if (!contract.section3Found || contract.typedRows === 0) {
        failures.push(`C0 第 3 节解析不出任何"名字 + 类型"表行（section3=${contract.section3Found}，`
            + `typedRows=${contract.typedRows}）：C2/C4 这两条从此不看任何东西，判据失效必须报红`);
    }

    const ruleNames = parseRuleNames(rulesText);
    const registrations = parseRegistrations(repo);

    const outsideContract = [...ruleNames].filter((name) => !entries.has(name)).sort();
    if (outsideContract.length > 0) {
        failures.push(`C1 告警规则引用了契约外的指标名（Prometheus 侧永远匹配不到）: ${outsideContract.join(', ')}`);
    }
    for (const [name, entry] of entries) {
        if (entry.section !== '3') continue;
        if (entry.type === 'counter' && !name.endsWith('_total')) {
            failures.push(`C2 ${name} 在第 3 节标为 Counter 却不以 _total 结尾（导出器不会替它加这个后缀）`);
        }
        if (name.endsWith('_total') && entry.type !== 'counter') {
            failures.push(`C2 ${name} 以 _total 结尾却标为 ${entry.type}（命名规则与类型列打架，`
                + '按哪一条实现都会踩另一条）');
        }
    }
    const covered = new Map();
    for (const registration of registrations) {
        const candidates = expositionCandidates(registration.name, registration.kind);
        const hit = candidates.find((candidate) => entries.has(candidate));
        if (!hit) {
            failures.push(`C3 ${registration.file} 注册了 ${registration.name}（暴露名 ${candidates[0]}）`
                + '，它不在 OBSERVABILITY.md 的契约里：名字写错时指标照常有数据，告警照永远不响');
            continue;
        }
        const declared = entries.get(hit).type;
        if (declared && KIND_BY_TYPE_WORD[declared] && KIND_BY_TYPE_WORD[declared] !== registration.kind) {
            failures.push(`C4 ${hit} 文档声明 ${declared}，${registration.file} 注册的是 ${registration.kind}`
                + '：rate()/increase() 在非 Counter 仪表上语义不同，阈值会静默换含义');
        }
        if (!covered.has(hit)) covered.set(hit, registration);
    }
    if (covered.size < REGISTERED_MINIMUM) {
        failures.push(`C5 命中契约的注册 ${covered.size} 条 < 下限 ${REGISTERED_MINIMUM} 条`
            + '（下限只准上调；出现这条说明有接线被拆掉了）');
    }
    const unregisteredReferenced = [...ruleNames]
        .filter((name) => entries.has(name) && !covered.has(name))
        .sort();
    const undocumented = unregisteredReferenced.filter((name) => !contract.section7.includes(name));
    if (undocumented.length > 0) {
        failures.push(`C6 被告警引用但尚未注册、且没写进第 7 节的指标: ${undocumented.join(', ')}`
            + '（缺口要逐名带归属登记，否则"还差 N 条"这个数第二天就没人知道差的是哪几条）');
    }
    return {
        failures,
        covered: [...covered.keys()].sort(),
        contractCount: entries.size,
        typedRows: contract.typedRows,
        ruleCount: ruleNames.size,
        registrationCount: registrations.length,
        unregisteredReferenced,
    };
}

function render(report) {
    const lines = [];
    lines.push(`契约条目(文档反引号名) ${report.contractCount} 条（其中带类型 ${report.typedRows} 条）`
        + ` / 告警引用的指标名 ${report.ruleCount} 条 / Java 注册点 ${report.registrationCount} 处`);
    lines.push(`已注册且命中契约 ${report.covered.length} 条（下限 ${REGISTERED_MINIMUM}）：`
        + (report.covered.length > 0 ? report.covered.join(', ') : '（无）'));
    lines.push(`被告警引用但尚未注册 ${report.unregisteredReferenced.length} 条：`
        + (report.unregisteredReferenced.length > 0 ? report.unregisteredReferenced.join(', ') : '（无）'));
    for (const failure of report.failures) lines.push(`FAIL ${failure}`);
    lines.push(report.failures.length === 0 ? '结论：PASS —— 指标契约、注册与告警引用三者一致'
        : `结论：FAIL —— ${report.failures.length} 项不一致`);
    return lines.join('\n');
}

// ------------------------------------------------------------------ 自证

const GOOD_DOC = [
    '# obs', '', '## 3. 指标清单', '',
    '| 指标 | 类型 | labels | 含义 |', '|---|---|---|---|',
    '| `feige_v2_alpha_total` | Counter | `route` | 分母 |',
    '| `feige_v2_delta` | Gauge | — | 状态位 |',
    '| `feige_v2_epsilon_total` | Counter | `scope` | 被拒计数 |',
    '| `feige_v2_beta_total` | Counter | `scope` | 尚未注册，见第 7 节 |', '',
    '## 4. 其它', '',
    '第 6 节这种写法也要认得：| 应用 | 令牌桶 | `feige_v2_zeta_total{kind}` | 409 |', '',
    '## 7. 实现待补', '', '| 指标 | 归属 | 打点位置 |', '|---|---|---|',
    '| `feige_v2_beta_total` | L8 | `Beta#handle` |', '',
].join('\n');
const GOOD_RULES = [
    'expr: rate(feige_v2_alpha_total[5m])',
    'expr: rate(feige_v2_epsilon_total[5m])',
    'expr: feige_v2_beta_total > 0',
    'expr: feige_v2_delta == 1',
].join('\n');
const GOOD_JAVA = [
    'package p;',
    'class A {',
    '    static final String ALPHA = "feige.v2.alpha";',
    '    static final String EPSILON = "feige.v2.epsilon";',
    '    static final String DELTA = "feige.v2.delta";',
    '    static final String ZETA = "feige.v2.zeta";',
    '    void m(io.micrometer.core.instrument.MeterRegistry r) {',
    '        r.counter(ALPHA, "route", "x");',
    '        r.counter(EPSILON, "scope", "login");',
    '        r.counter(ZETA, "kind", "ai");',
    '        io.micrometer.core.instrument.Gauge.builder(DELTA, r, x -> 1d);',
    '    }',
    '}',
].join('\n');

function selftest() {
    const root = mkdtempSync(join(tmpdir(), 'metrics-contract-'));
    const javaPath = join(SOURCE_ROOT, 'm', 'src', 'main', 'java', 'p', 'A.java');
    const put = (rel, content) => {
        const path = join(root, rel);
        // 夹具是带目录的相对路径（真仓就是这个形状），父目录不会凭空存在
        mkdirSync(dirname(path), { recursive: true });
        writeFileSync(path, content, { encoding: 'utf8', mode: 0o600 });
    };
    let passed = 0;
    const check = (label, doc, rules, java, pattern, expectCovered) => {
        put(DOC, doc);
        put(RULES, rules);
        put(javaPath, java);
        const report = analyze(root);
        if (pattern === null) {
            if (report.failures.length !== 0) {
                throw new Error(`自证失败：${label} 应全通过，实际：${report.failures.join(' | ')}`);
            }
            if (report.covered.length !== expectCovered) {
                throw new Error(`自证失败：${label} 命中契约应为 ${expectCovered} 条，实际 ${report.covered.join(',')}`);
            }
        } else {
            const hit = report.failures.find((f) => pattern.test(f));
            if (!hit) {
                throw new Error(`自证失败：${label} 未被检出。实际失败项：${report.failures.join(' | ') || '（无）'}`);
            }
            if (expectCovered !== undefined && report.covered.length !== expectCovered) {
                throw new Error(`自证失败：${label} 里已接好的线应仍命中 ${expectCovered} 条，`
                    + `实际 ${report.covered.join(',') || '（无）'} —— 这条坏样本牵连了不该牵连的判定`);
            }
        }
        passed++;
        console.log(`自证通过: ${label}`);
    };

    check('好样本：0 失败且恰好命中 4 条契约（含第 6 节带 label 的写法）', GOOD_DOC, GOOD_RULES, GOOD_JAVA, null, 4);
    check('C1 规则引用了契约外的名字', GOOD_DOC, `${GOOD_RULES}\nexpr: rate(feige_v2_ghost_total[5m])`, GOOD_JAVA, /C1/);
    check('C2 名字以 _total 结尾却标为 Gauge',
        GOOD_DOC.replace('`feige_v2_delta` | Gauge', '`feige_v2_delta_total` | Gauge'),
        GOOD_RULES.replace('feige_v2_delta ', 'feige_v2_delta_total '), GOOD_JAVA, /C2/);
    check('C2 标为 Counter 却不以 _total 结尾',
        GOOD_DOC.replace('`feige_v2_alpha_total` | Counter', '`feige_v2_alpha` | Counter'),
        GOOD_RULES.replace('feige_v2_alpha_total', 'feige_v2_alpha'), GOOD_JAVA, /C2/);
    check('C3 注册名不在契约里（typo），且不牵连已接好的四条',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA.replace('class A {', 'class A {\n    static final String GHOST = "feige.v2.gho";')
            .replace('r.counter(ALPHA', 'r.counter(GHOST, "x", "y");\n        r.counter(ALPHA'), /C3/, 4);
    check('C4 文档说 Gauge、代码建成 Counter',
        GOOD_DOC, GOOD_RULES,
        GOOD_JAVA.replace('io.micrometer.core.instrument.Gauge.builder(DELTA, r, x -> 1d);', 'r.counter(DELTA);'), /C4/);
    check('C5 接线被拆掉，命中数掉到下限以下',
        GOOD_DOC, GOOD_RULES,
        GOOD_JAVA.replace('r.counter(EPSILON, "scope", "login");', '/* 拆线 */')
            .replace('r.counter(ZETA, "kind", "ai");', '/* 拆线 */'), /C5/);
    check('C6 缺口没写进第 7 节',
        GOOD_DOC.replace('| `feige_v2_beta_total` | L8 | `Beta#handle` |', ''), GOOD_RULES, GOOD_JAVA, /C6/);
    check('C0 第 3 节标题被改：类型判据失效必须报红，不能静默放过',
        GOOD_DOC.replace('## 3. 指标清单', '## 3 指标清单（换了标题）'), GOOD_RULES, GOOD_JAVA, /C0/);

    rmSync(join(root, RULES));
    const unreadable = analyze(root);
    if (!unreadable.failures.some((f) => /C0 输入缺失/.test(f))) {
        throw new Error(`自证失败：读不到规则文件时应当判失败，实际 ${JSON.stringify(unreadable.failures)}`);
    }
    passed++;
    console.log('自证通过: 输入缺失判失败，而不是当成"没有违规"');

    const real = analyze(REPO);
    if (real.typedRows < REAL_TREE_TYPED_ROWS) {
        throw new Error(`自证失败：真仓第 3 节只解析出 ${real.typedRows} 条带类型的行 < ${REAL_TREE_TYPED_ROWS}`
            + ' —— 解析器或文档形状已经漂移，门禁此刻在空转');
    }
    if (real.covered.length < REGISTERED_MINIMUM) {
        throw new Error(`自证失败：真仓命中契约的注册只有 ${real.covered.length} 条 < ${REGISTERED_MINIMUM}`);
    }
    passed++;
    console.log(`自证通过: 真仓解析 契约 ${real.contractCount} 条（带类型 ${real.typedRows}）`
        + ` / 规则引用 ${real.ruleCount} 条 / 命中契约的注册 ${real.covered.length} 条`);

    rmSync(root, { recursive: true, force: true });
    console.log(`\n自检 ${passed} 项全部通过`);
    return 0;
}

if (process.argv.includes('--selftest')) {
    try {
        process.exit(selftest());
    } catch (failure) {
        console.error(String(failure.message));
        process.exit(1);
    }
}

const report = analyze(REPO);
process.stdout.write(process.argv.includes('--json') ? `${JSON.stringify(report, null, 2)}\n` : `${render(report)}\n`);
process.exit(report.failures.length === 0 ? 0 : 1);
