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
 *   C7 比率类告警（`分子 / 分母`）的两端各自要么已注册、要么在第 7 节里**点名这条告警**
 *      （VC-176 我自己把"本指标是三条命中率类告警的分母"写进 javadoc，实测只有一条是——
 *       比率判据的两端缺任何一端，这条告警今天都恒不响；这种"分子分母各缺哪一半"不能靠散文记住）
 *   C8 第 4 节标"关写入口=是"的每条告警，必须在 k8s 形态的 PrometheusRule 里有**同一条判据**
 *      （两边刻意改过名，所以按"指标集合 + 阈值"对齐而不是按名字）；确实不带进 k8s 的，
 *      要点名写进 K8S_GATE_EXEMPTIONS 并带理由，且该豁免失效时同样报红
 *      （VC-177 扫出的 X-11：第 4 节有 6 行标"是"、其中一行点名两条告警 ⇒ 共 7 条，
 *       而 k8s 侧只有 4 条 —— 缺的恰好是会关写入口的那几条，却没人能发现）
 *   C9 分层限流：nginx 每个 zone 必须与 Java 档位有如实对照（边缘比应用更紧的那一档
 *      永远不会先触发 = "配了但看不见"；VC-179 补，此前只写在代码注释里，本行漏登记）
 *   C10 外源指标（本仓自己经 Pushgateway 注入、不走 Micrometer 的那一族）：
 *      告警引用的每个外源名必须有发射方、每个发射名必须进契约文档；
 *      `EXTERNAL_METRIC_PREFIXES` 这份名单本身由 C10a 盯（声明了却没发射方 ⇒ 判据空转 ⇒ 红）
 *      （`parseRuleNames` 只认 `feige_v2_*`，所以 `backup-v2.sh` 推的 `v2_backup_*` 原先
 *       整个门禁都看不见 —— 与 C1/C3 同族，只是这一族的"注册"发生在 shell 里）
 *   C11 判"距上次成功多久"的外源告警必须有**同名**的 `absent()` 伴生
 *      （VC-175 尾实测：`V2RestoreDrillOverdue` 没有 ⇒ 序列不存在时 `max()` 无数据、
 *       整条表达式不成立 ⇒ 恒不响，"演练从没成功跑过"与"一切正常"在看板上同形。
 *       这一条不是推理：`promtool test rules` 在 prom/prometheus:v2.54.0 上量出来的，
 *       逐字转录见 docs/evidence/VC-175/promtool-staleness-pair.txt）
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
const K8S_GATE = 'k8s-v2/base/service-monitor.yaml';
const NGINX = 'docker-v2/nginx/nginx.conf';
const POLICY = 'server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/ratelimit/RateLimitPolicy.java';
const SOURCE_ROOT = 'server-v2';
/**
 * C10 的两个输入：Pushgateway 出口所在目录 + 本仓**自己负责**的外源名字前缀。
 *
 * 为什么要另开一条：`parseRuleNames` 只抓 `feige_v2_*`（Micrometer 那族的命名规约），
 * 所以 `backup-v2.sh` 推给 Pushgateway 的 `v2_backup_*` 这一族**整个门禁都是瞎的**。
 * 有前缀名单，才能既看见它、又不把 node_exporter / mysqld-exporter 这些第三方名字
 * 误判成"本仓该负责"（那会制造一堆与契约无关的红）。
 * 名单本身由 C10a 盯着：**声明了前缀却找不到发射方 ⇒ 判据在空转 ⇒ 报红**。
 *
 * `v2_restore_drill_` 是实测补进来的：出口在 `restore-drill.ps1` 而不是 shell 里，
 * 第一版 C10 只扫 `*.sh` 时它对整个门禁不可见（见 `EMITTER_SHAPES` 注释）。
 */
const PUSH_DIR = 'scripts/v2';
const EXTERNAL_METRIC_PREFIXES = ['v2_backup_', 'v2_restore_drill_'];

/** 棘轮下限：只准上调。下调就等于把 C5 改成装饰。 */
const REGISTERED_MINIMUM = 3;
/** 自证里对真仓解析规模的断言（低于它说明解析器与文档同时漂移）。 */
const REAL_TREE_TYPED_ROWS = 20;
/** 真仓 `分子 / 分母` 形状的告警条数下限（同理：解析器读不到比率时 C7 是空转的）。 */
const REAL_TREE_RATIO_ALERTS = 3;
/** 真仓第 4 节里标了"关写入口"的告警条数下限（同理：那一列形状变了 C8 会空转）。 */
const REAL_TREE_MARKED_GATE_ALERTS = 7;
/** 真仓分层限流两侧的条数下限：读不出来时 C9 就是在空转，不能把"没有不一致"当成通过。 */
const REAL_TREE_NGINX_ZONES = 6;
const REAL_TREE_POLICY_SCOPES = 14;
/** 真仓 Pushgateway 出口发射的名字条数 / 被告警规则引用的外源名字条数（同理：读不出来时 C10 在空转）。 */
const REAL_TREE_PUSHED_METRICS = 3;
const REAL_TREE_EXTERNAL_REFERENCED = 2;
/** 真仓"判时效"的外源告警条数下限（读不出来时 C11 就是在空转：没有输入也就没有违规）。 */
const REAL_TREE_STALENESS_ALERTS = 2;
/**
 * 真仓发射方里必须出现的**脚本语言种类数**下限（实测 `.sh` 2 条 + `.ps1` 1 条）。
 *
 * 这条是专门防"多语言扫描静默退回单语言"的：只断言总条数 ≥3 时，把 `.ps1` 那一路扫坏
 * 也仍然满足（`.sh` 那两条名字还在）—— 数量判据认不出"读的是哪一类"，
 * 所以分母要按种类给，而不是只按总数。
 */
const REAL_TREE_EMITTER_KINDS = 2;

/**
 * C8 的已声明豁免：第 4 节标了"关写入口=是"、但 k8s 形态 `PrometheusRule` 里**故意**没有对应规则的那些。
 *
 * 形状与 `v2-spotbugs-excludes.xml` 一致：只准点名具体告警 + 带理由，且豁免**生效中**会被门禁打印出来；
 * 一旦某条豁免其实已经被覆盖了，那条豁免本身要删（G8 变异专门盯这条）。
 * 新增"会关写入口"的自动动作属对外语义变更，需拍板，不由本卡擅自加进 `service-monitor.yaml`。
 */
const K8S_GATE_EXEMPTIONS = [
    {
        alert: 'V2InboxPayloadConflict',
        reason: '2026-09-21 由 VC-177 扫出（X-11）：文档承诺与 k8s 实际承载不一致，是否要在 k8s 形态'
            + '也关写入口需告警 owner/L6 拍板；拍板前保持现状并由本条点名，不让它退回散文',
    },
    {
        alert: 'V2DeadLetterOpen',
        reason: '同上（X-11）：第 4 节标"资金类：是"，但该判据不区分资金类与其它类，'
            + '直接搬进 k8s 会让任意一类死信都关写入口——粒度要先定',
    },
    {
        alert: 'V2DlqNotEmpty',
        reason: '同上（X-11）：expr 基于 rabbitmq exporter（`rabbitmq_queue_messages_ready`），'
            + '没有 feige_v2 指标可用作对齐身份',
    },
];

/**
 * C9：nginx zone ↔ 应用档位的对照表。**两边本来就不是一一对应**（实测 nginx 6 个 zone、
 * Java 目录 14 个档位），所以这张表是"哪些 zone 与应用层某个档位可比"的显式声明：
 *  - `scope` 给了名字 ⇒ 比速率，边缘更紧就是"该档位永不生效"，要么改参数要么写理由；
 *  - `scope: null` ⇒ 该 zone 覆盖的路径在应用层由多个档位分担（或根本没有对应写路径），不比速率，
 *    但**必须带 reason**，否则它会被误当成"已经对齐了"。
 * 新增 zone 而表里没有 ⇒ C9 直接报红（不让对照表悄悄漏项）。
 */
const ZONE_SCOPE_JOIN = [
    { zone: 'v2_login_limit', docLabel: 'login', scope: 'login', reason: '登录：边缘与应用同为 5 次/分' },
    { zone: 'v2_sms_limit', docLabel: 'sms', scope: 'sms', reason: '验证码：边缘 1r/s、应用 3 次/分 ⇒ 应用更紧' },
    { zone: 'v2_pay_limit', docLabel: 'pay', scope: 'pay', reason: '下单：边缘 20r/m、应用 10 次/分 ⇒ 应用更紧' },
    { zone: 'v2_cb_limit', docLabel: 'callback', scope: 'callback', reason: '回调：边缘 50r/s、应用 5/s ⇒ 应用更紧' },
    { zone: 'v2_admin_limit', docLabel: 'admin', scope: 'admin-write', reason: 'admin 在应用层拆成 read/write/export 三档，这里只与写档可比' },
    { zone: 'v2_api_limit', docLabel: 'api', scope: null, reason: 'api 是全站兜底 zone，应用层由 feed/search/publish 等分担，无单一档位可比' },
];

const KIND_BY_TYPE_WORD = {
    counter: 'counter', gauge: 'gauge', histogram: 'timer', timer: 'timer', summary: 'summary',
};

/** Micrometer 注册名 → Prometheus 暴露名候选。真导出器那条规则由单测钉住（见 VC-176 证据第四节）。 */
function expositionCandidates(name, kind) {
    const base = name.replace(/[.:]/g, '_');
    if (kind === 'counter') {
        // Java may pass a normal Micrometer name ("feige.v2.foo") or an
        // already Prometheus-shaped name ("feige_v2_foo_total").  Never
        // invent _total_total for the latter form.
        return base.endsWith('_total') ? [base] : [`${base}_total`, base];
    }
    if (kind === 'timer') {
        // A Timer is exposed as the base seconds series plus count/sum/bucket
        // derivatives.  Keep the supplied suffix when code registered the
        // Prometheus-shaped name directly.
        const seconds = base.endsWith('_seconds') ? base : `${base}_seconds`;
        return [seconds, `${seconds}_count`, `${seconds}_sum`, `${seconds}_bucket`, base];
    }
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
    return { entries, typedRows, section3Found: section3 !== null, section3: section3 ?? '', section7: sliceHeading(docText, '## 7.') ?? '' };
}

function parseRuleNames(yamlText) {
    const names = new Set();
    for (const match of yamlText.matchAll(/\b(feige_v2_[a-z0-9_]+)\b/g)) names.add(match[1]);
    return names;
}

/**
 * 逐条读出 `- alert: NAME` 与它的 `expr`（支持 `expr: |` 块与 `expr: 单行`，本仓两种都有）。
 * C7（比率）与 C8（k8s 门禁子集）共用这一份解析，避免两处各写一套 YAML 读法而漂移。
 */
function parseAlertExprs(yamlText) {
    const lines = yamlText.split(/\r?\n/);
    const out = [];
    // 注释**逐行**摘：整串摘（join 之后再 replace）会让块内的一行注释把它后面的表达式一起吃掉，
    // 于是分母静默消失 —— 那正是 C7 要防的事，不能由判据自己制造。
    const strip = (text) => text.replace(/#.*$/, '');
    let currentAlert = null;
    for (let i = 0; i < lines.length; i++) {
        const alert = /^\s*-?\s*alert:\s*([A-Za-z0-9_-]+)\s*$/.exec(lines[i]);
        if (alert) {
            currentAlert = alert[1];
            continue;
        }
        const expr = /^(\s*)expr:\s*(.*)$/.exec(lines[i]);
        if (!expr || !currentAlert) continue;
        const indent = expr[1].length;
        let body = strip(expr[2]);
        if (expr[2] === '' || /^[|>]/.test(expr[2])) {
            body = '';
            while (i + 1 < lines.length && /^\s{1,}\S/.test(lines[i + 1])
                && (lines[i + 1].match(/^\s*/)[0].length > indent)) {
                i++;
                const content = strip(lines[i]).trim();
                if (content !== '') body += ` ${content}`;
            }
        }
        out.push({
            alert: currentAlert,
            body: body.trim(),
            names: [...body.matchAll(/\b(feige_v2_[a-z0-9_]+)\b/g)].map((m) => m[1]),
        });
    }
    return out;
}

/**
 * 比率类告警：形如 `rate(分子) / clamp_min(rate(分母), k) > 阈值`。
 *
 * 只认"一次除法、恰好两个 feige_v2_* 名字"这一种形状；形状不认识就记进 unparsed 而不是跳过 ——
 * 否则告警作者改写成 `A / B / C` 或加了第四个指标，这条判据会静默变成"没有比率告警"。
 */

function parseRatioAlerts(exprs) {
    const ratios = [];
    const unparsed = [];
    for (const { alert, body } of exprs) {
        if (!body.includes('/')) continue;
        const names = [...body.matchAll(/\b(feige_v2_[a-z0-9_]+)\b/g)].map((m) => m[1]);
        // 一个本仓名字都没有的除法（jvm_/node_ 那类 exporter 自身口径的比率）不归本判据管；
        // 但只要掺进了 1 个或 3 个以上的本仓名字，就必须是人能读的"一端分子、一端分母"，
        // 否则这条判据会在无人察觉时把比率告警读成 0 条。
        if (names.length === 0) continue;
        const divisions = (body.match(/\/(?!\/)/g) ?? []).length;
        if (names.length !== 2 || divisions !== 1) {
            unparsed.push(`${alert}: ${body}（识别到 ${names.length} 个指标 / ${divisions} 次除法）`);
            continue;
        }
        ratios.push({ alert, numerator: names[0], denominator: names[1] });
    }
    return { ratios, unparsed };
}

/**
 * 第 7 节里**该指标自己那一行**（首格就是它）。
 * 不能退回"任何提到它的行"：实测 `feige_v2_http_requests_total` 被 2 行提到、
 * 其中一行只是别的模块顺带写的"其分母已注册"。按"提到"判，别人的顺带一句就能替
 * 缺口的归属登记过关，而登记的意义正是"谁去打这个点"。
 */
function section7RowsFor(section7, metric) {
    return section7.split(/\r?\n/).filter((row) => firstCellRowIn(row, metric));
}

/**
 * "这一节的表格里有它自己那一行"（首格就是这个反引号名字）。
 * 同一份形状判据给第 7 节和 3.6 外源小节共用，别各写一遍正则再指望它们不漂移。
 * 传整段文本或单行都行（判据是行首锚定的）。
 */
function firstCellRowIn(textOrRow, metric) {
    const ownRow = new RegExp(`^\\|\\s*\`${metric.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\`\\s*\\|`, 'm');
    return ownRow.test(textOrRow);
}

/**
 * 第 4 节表里"是否关写入口"这一列标了"是"的行，返回这些行点名的告警名。
 * 一行可能写两个名字（`V2DeadLetterOpen / V2DlqNotEmpty`），所以按"规则文件里已知的告警名"
 * 做**定界**匹配来取，而不是拿 `/` 去切单元格（那会把 `p99 > 2s` 这类文本切坏），
 * 也不是裸 includes（那会让一次改名洗成"还是原来那条"）。
 */
function parseWriteGateAlerts(docText, knownAlerts) {
    const section4 = sliceHeading(docText, '## 4.');
    if (section4 === null) return { rows: [], missingSection: true };
    // 列**按表头文字定位**，不写死 cells[4]：那一列插一列或换顺序时，写死的下标会去读"关联目标"
    // 之类的文字，里若有"是"字就把非门禁项当成关写入口（反之静默漏判）。找不到表头 ⇒ 判不了 ⇒ 报红。
    const headerLine = section4.split(/\r?\n/).find((line) => /^\|\s*告警\s*\|/.test(line));
    if (!headerLine) {
        return { rows: [], missingSection: false, missingColumn: true, reason: '找不到第 4 节表头行' };
    }
    const columnIndex = headerLine.split('|').map((cell) => cell.trim()).findIndex((cell) => cell.includes('关写入口'));
    if (columnIndex < 0) {
        return { rows: [], missingSection: false, missingColumn: true, reason: '表头里没有"是否关写入口"这一列' };
    }
    // 名字要按"前后是非单词字符"来认，不能用裸 includes：`V2AlphaSeenTypo` 里含着
    // `V2AlphaSeen`，裸匹配会把一次改名静默洗成"还是那条告警"，而这正是本判据要抓的形状。
    const delimited = (name) => new RegExp(`(^|[^A-Za-z0-9_])${name}($|[^A-Za-z0-9_])`);
    const matchers = knownAlerts.map((name) => ({ name, re: delimited(name) }));
    const rows = [];
    for (const line of section4.split(/\r?\n/)) {
        if (!/^\|\s*V2/.test(line)) continue;
        const cells = line.split('|').map((cell) => cell.trim());
        if (cells.length <= columnIndex) continue;
        const marked = /是/.test(cells[columnIndex]);
        const alerts = matchers.filter(({ re }) => re.test(cells[1])).map(({ name }) => name);
        rows.push({ label: cells[1], alerts, marked });
    }
    return { rows, missingSection: false };
}

/** 一条告警的"身份"：指标集合 + 比较符 + 阈值。两边刻意改了名（V2TenantMismatchRate vs
 *  V2GateTenantMismatch），所以只能按表达式对齐；聚合包裹（sum/max）不算身份的一部分。 */
function gateKeyOf(expr) {
    const names = [...new Set(expr.names)].sort();
    const threshold = /([<>]=?|==)\s*(-?[0-9][0-9.]*)/.exec(expr.body);
    return `${names.join('+') || '（无 feige_v2 指标）'}${threshold ? ` ${threshold[1]} ${threshold[2]}` : ''}`;
}

/** nginx 的 zone 与速率（rate=Nr/s | Nr/m → 次/秒）。 */
function parseNginxZones(text) {
    const zones = [];
    for (const match of text.matchAll(/limit_req_zone[^;]*zone=([a-z0-9_]+):\d+m\s+rate=(\d+)r(\/s|\/m)/g)) {
        const per = Number(match[2]);
        zones.push({ zone: match[1], perSecond: match[3] === '/m' ? per / 60 : per, declared: `${match[2]}r${match[3]}` });
    }
    return zones;
}

/** 应用侧档位目录：`new RateLimitPolicy("scope", capacity, refill, cost)`，refill 写成 `5.0 / 60`。 */
function parsePolicyScopes(text) {
    const scopes = [];
    for (const match of text.matchAll(/new RateLimitPolicy\(\s*"([^"]+)"\s*,\s*([\d.]+)\s*,\s*([\d.]+)(?:\s*\/\s*([\d.]+))?\s*,/g)) {
        const refill = match[4] ? Number(match[3]) / Number(match[4]) : Number(match[3]);
        scopes.push({ scope: match[1], capacity: Number(match[2]), perSecond: refill, declared: match[3] + (match[4] ? ` / ${match[4]}` : '') });
    }
    return scopes;
}

/** 注册点：字符串字面量与 `static final String` 常量名都认（本仓两种写法都有）。 */
function parseRegistrations(repo) {
    const found = [];
    for (const file of walkJavaFiles(join(repo, SOURCE_ROOT))) {
        const text = readFileSync(file, 'utf8');
        if (!/(?:feige\.v2\.|feige_v2_)[a-z]/.test(text)) continue;
        const constants = new Map();
        for (const match of text.matchAll(/String\s+([A-Z][A-Z0-9_]*)\s*=\s*"((?:feige\.v2\.|feige_v2_)[a-z0-9_.]+)"/g)) {
            constants.set(match[1], match[2]);
        }
        const record = (kind, token) => {
            if (!token) return;
            const name = constants.get(token)
                ?? (token.startsWith('feige.v2.') || token.startsWith('feige_v2_') ? token : null);
            if (name) found.push({ name, kind, file: relative(repo, file).split(sep).join('/') });
        };
        for (const match of text.matchAll(/(?:\.|\b)(counter|timer|summary)\(\s*(?:"([^"]+)"|([A-Z][A-Z0-9_]*))/g)) {
            record(match[1], match[2] || match[3]);
        }
        // Micrometer's fluent builders are equivalent registration points. Keep
        // them in the same contract scan as registry.counter/timer/summary so
        // builder-based metrics cannot be mistaken for unregistered gaps.
        for (const match of text.matchAll(/\b(Counter|Timer|DistributionSummary)\.builder\(\s*(?:"([^"]+)"|([A-Z][A-Z0-9_]*))/g)) {
            const kind = match[1] === 'Counter' ? 'counter'
                : (match[1] === 'Timer' ? 'timer' : 'summary');
            record(kind, match[2] || match[3]);
        }
        for (const match of text.matchAll(/Gauge\.builder\(\s*(?:"([^"]+)"|([A-Z][A-Z0-9_]*))/g)) {
            record('gauge', match[1] || match[2]);
        }
        // MeterRegistry.gauge(name, stateObject) is the other common Gauge
        // registration form; it must be treated like Gauge.builder(name, ...).
        for (const match of text.matchAll(/(?:\.|\b)gauge\(\s*(?:"([^"]+)"|([A-Z][A-Z0-9_]*))/g)) {
            record('gauge', match[1] || match[2]);
        }
    }
    return found;
}

function walkEmitterFiles(root) {
    const found = [];
    const stack = [root];
    while (stack.length > 0) {
        const cursor = stack.pop();
        let dirEntries;
        try {
            dirEntries = readdirSync(cursor, { withFileTypes: true });
        } catch (unreadable) {
            continue;
        }
        for (const entry of dirEntries) {
            const full = join(cursor, entry.name);
            if (entry.isDirectory()) {
                if (entry.name !== 'target' && entry.name !== 'node_modules') stack.push(full);
            } else if (EMITTER_SHAPES.some((s) => entry.name.endsWith(s.ext))) {
                found.push(full);
            }
        }
    }
    return found;
}

/**
 * Pushgateway 出口在不同脚本语言里长得不一样，所以"什么算一个发射方"必须逐语言声明，
 * 不能只扫 `.sh` —— 实测漏报就是这条：`restore-drill.ps1:532` 推的
 * `v2_restore_drill_last_success_timestamp_seconds` 被 `v2-alerts.yml:231` 的
 * `V2RestoreDrillOverdue` 引用，而第一版 C10 只扫 `*.sh` ⇒ 门禁会说"没有发射方"，
 * 那是一句关于**我的扫描范围**的假话，不是关于本仓的。
 *
 * 每个形状都要求"这个文件确实有这条出口"（`egress` + `pushPath` 两个记号都在）再看文本行，
 * 否则单引号串太多（PowerShell 里 `'PASS'` 这类到处都是），误报比漏报更难查。
 */
const EMITTER_SHAPES = [
    {
        ext: '.sh',
        egress: 'PUSH_GATEWAY_URL',
        pushPath: '/metrics/job/',
        // Prometheus 文本行：`名字 空格 %s`，值由 printf 代入（真物见 backup-v2.sh:203）
        literal: /printf\s+'([^']*)'/g,
        perLine: true,
        metricLine: /^\s*([a-z][a-z0-9_]{3,})\s+%/,
    },
    {
        ext: '.ps1',
        egress: 'PushGatewayUrl',
        pushPath: '/metrics/job/',
        // PowerShell 用 -f 格式化：`'名字 {0}'`（真物见 restore-drill.ps1:532）
        literal: /'([^']*)'/g,
        perLine: false,
        metricLine: /^\s*([a-z][a-z0-9_]{3,})\s+\{0\}\s*$/,
    },
];

/** 打印用的"扫了哪些后缀"，红因与自检分母都要如实带上，否则读的人不知道空白是"没有"还是"没扫"。 */
const EMITTER_EXTS = EMITTER_SHAPES.map((s) => s.ext).join(' + ');

/**
 * 从 `scripts/v2/**` 的发射方脚本里抽出"推给 Pushgateway 的指标名"。
 * 只认同时满足三条的形状：① 后缀在 `EMITTER_SHAPES` 里；② 该语言声明的出口记号都在这个文件里；
 * ③ 单引号字面量里出现 `名字 空格 占位符` 这种 Prometheus 文本行。
 */
function parsePushedMetrics(repo) {
    const found = [];
    for (const file of walkEmitterFiles(join(repo, PUSH_DIR))) {
        const shape = EMITTER_SHAPES.find((s) => file.endsWith(s.ext));
        if (!shape) continue;
        const text = readFileSync(file, 'utf8');
        if (!text.includes(shape.egress) || !text.includes(shape.pushPath)) continue;
        for (const arg of text.matchAll(shape.literal)) {
            for (const line of shape.perLine ? arg[1].split('\\n') : [arg[1]]) {
                const hit = shape.metricLine.exec(line);
                if (hit) found.push({ name: hit[1], file: relative(repo, file).split(sep).join('/') });
            }
        }
    }
    return found;
}

/** 一段表达式里出现的"本仓负责的外源名字"（前缀名单见 `EXTERNAL_METRIC_PREFIXES`）。 */
function matchExternalNames(text) {
    const found = new Set();
    for (const prefix of EXTERNAL_METRIC_PREFIXES) {
        const escaped = prefix.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        for (const match of text.matchAll(new RegExp(`\\b(${escaped}[a-z0-9_]+)\\b`, 'g'))) found.add(match[1]);
    }
    return [...found];
}

/**
 * 规则文件里属于"本仓负责的外源前缀"的名字 —— `parseRuleNames` 的 feige_v2_ 抓不到它们。
 *
 * 从 `parseAlertExprs`（C7/C8 共用的那一份）里取，而不是对整篇 YAML 正则全文扫：
 * 后者会把**注释**里的名字也算成"被引用"（`v2-alerts.yml:210~211` 就是注释里提的），
 * 于是删掉一条告警、留着它的注释，C10b 照样"要求有发射方" —— 判据会盯着一件不存在的事。
 * 顺带拿到告警名，红因能点名"是哪条告警在引用"。
 */
function parseExternalRuleNames(rulesText) {
    const byName = new Map();
    for (const { alert, body } of parseAlertExprs(rulesText)) {
        for (const name of matchExternalNames(body)) {
            if (!byName.has(name)) byName.set(name, new Set());
            byName.get(name).add(alert);
        }
    }
    return [...byName.entries()]
        .sort((a, b) => a[0].localeCompare(b[0]))
        .map(([name, alerts]) => ({ name, alerts: [...alerts].sort() }));
}

/**
 * "判时效"形状：`time() - …(<外源名>) … 阈值`（真物有两条：V2BackupStale、V2RestoreDrillOverdue）。
 * 只从 expr 体里认，注释不算 —— 与 `parseExternalRuleNames` 同一口径。
 */
function parseStalenessAlerts(rulesText) {
    const out = [];
    for (const { alert, body } of parseAlertExprs(rulesText)) {
        const hit = /\btime\s*\(\s*\)\s*-\s*[a-zA-Z_]+\s*\(\s*([a-z][a-z0-9_]*)/.exec(body);
        if (!hit) continue;
        if (!matchExternalNames(body).includes(hit[1])) continue;
        out.push({ alert, metric: hit[1], absentElsewhere: false });
    }
    const absentTargets = new Set();
    for (const { body } of parseAlertExprs(rulesText)) {
        for (const m of body.matchAll(/\babsent\s*\(\s*([a-z][a-z0-9_]*)\s*\)/g)) absentTargets.add(m[1]);
    }
    for (const staleness of out) staleness.absentElsewhere = absentTargets.has(staleness.metric);
    return out;
}

function analyze(repo, exemptions = K8S_GATE_EXEMPTIONS, joins = ZONE_SCOPE_JOIN) {
    const blank = (failures) => ({
        failures, covered: [], contractCount: 0, typedRows: 0, ruleCount: 0,
        pushedNames: [], externalReferenced: [], pushedEmitters: [], staleness: [],
        registrationCount: 0, unregisteredReferenced: [], ratios: [], unparsedRatios: [],
        gateCoverage: [], markedGateCount: 0, tiering: [], zoneCount: 0, scopeCount: 0, missingInputs: failures.length,
    });
    let docText;
    let rulesText;
    let k8sText;
    try {
        docText = readFileSync(join(repo, DOC), 'utf8');
    } catch (missing) {
        return blank([`C0 输入缺失：读不到 ${DOC} —— 契约判不了，不能记成"没有违规"`]);
    }
    try {
        rulesText = readFileSync(join(repo, RULES), 'utf8');
    } catch (missing) {
        return blank([`C0 输入缺失：读不到 ${RULES} —— 契约判不了，不能记成"没有违规"`]);
    }
    try {
        k8sText = readFileSync(join(repo, K8S_GATE), 'utf8');
    } catch (missing) {
        // 第三个输入也不能"读不到就算通过"：k8s 形态的门禁子集恰恰是切换时真会执行的那一份
        return blank([`C0 输入缺失：读不到 ${K8S_GATE} —— C8 无法核对 k8s 门禁子集，不能记成"没有违规"`]);
    }
    let nginxText;
    let policyText;
    try {
        nginxText = readFileSync(join(repo, NGINX), 'utf8');
        policyText = readFileSync(join(repo, POLICY), 'utf8');
    } catch (missing) {
        return blank([`C0 输入缺失：读不到 ${NGINX} 或 ${POLICY}（${missing.message}）`
            + ' —— C9 无法核对分层限流，不能记成"没有违规"']);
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
        const hits = candidates.filter((candidate) => entries.has(candidate));
        if (hits.length === 0) {
            failures.push(`C3 ${registration.file} 注册了 ${registration.name}（暴露名 ${candidates[0]}）`
                + '，它不在 OBSERVABILITY.md 的契约里：名字写错时指标照常有数据，告警照永远不响');
            continue;
        }
        for (const hit of hits) {
            const declared = entries.get(hit).type;
            if (declared && KIND_BY_TYPE_WORD[declared] && KIND_BY_TYPE_WORD[declared] !== registration.kind) {
                failures.push(`C4 ${hit} 文档声明 ${declared}，${registration.file} 注册的是 ${registration.kind}`
                    + '：rate()/increase() 在非 Counter 仪表上语义不同，阈值会静默换含义');
            }
            if (!covered.has(hit)) covered.set(hit, registration);
        }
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

    const ruleExprs = parseAlertExprs(rulesText);
    const { ratios, unparsed } = parseRatioAlerts(ruleExprs);
    if (unparsed.length > 0) {
        failures.push(`C7 认不出的比率表达式（不能因为形状变了就当"没有比率告警"）:\n    ${unparsed.join('\n    ')}`);
    }
    const ratioStatus = [];
    for (const ratio of ratios) {
        const sides = [];
        for (const [role, metric] of [['分子', ratio.numerator], ['分母', ratio.denominator]]) {
            if (covered.has(metric)) {
                sides.push({ role, metric, ok: true, how: '已注册' });
                continue;
            }
            const rows = section7RowsFor(contract.section7, metric);
            const named = rows.some((row) => row.includes(ratio.alert));
            sides.push({
                role, metric, ok: named,
                how: named ? `第 7 节已点名 ${ratio.alert}`
                    : (rows.length === 0 ? '第 7 节无此行' : `第 7 节有此行但未点名 ${ratio.alert}`),
            });
            if (!named) {
                failures.push(`C7 ${ratio.alert} 的${role} ${metric} 既未注册、第 7 节那一行也没点名这条告警`
                    + `（${rows.length === 0 ? '整行缺失' : '写的是别的告警'}）：`
                    + '比率判据缺一端就恒不响，而"恒不响"与"一切正常"在看板上长得一样');
            }
        }
        ratioStatus.push({ ...ratio, sides });
    }

    // C8：第 4 节标"关写入口=是"的告警，必须在 k8s 形态的 PrometheusRule 里也有同一条判据
    //     （按"指标集合 + 阈值"对齐，因为两边刻意改过名），或落在带理由的已声明豁免里。
    const exprByKey = new Map();
    for (const expr of ruleExprs) {
        if (!exprByKey.has(expr.alert)) exprByKey.set(expr.alert, expr);
    }
    const gate = parseWriteGateAlerts(docText, [...exprByKey.keys()]);
    if (gate.missingSection) {
        failures.push('C8 读不到第 4 节（告警阈值 ↔ RPO/RTO）：k8s 门禁子集的覆盖面判不了，不能记成"没有违规"');
    }
    if (gate.missingColumn) {
        failures.push(`C8 第 4 节${gate.reason}：不知道哪一列是"关写入口"就没法对账，`
            + '判不了必须报红，不能因为读不出行就当成"没有需要覆盖的门禁告警"');
    }
    for (const row of gate.rows) {
        if (!row.marked || row.alerts.length > 0) continue;
        failures.push(`C8 第 4 节标了"关写入口"的那一行没对上任何规则文件里的告警名：${row.label}`
            + '（改名只发生在一边时，对齐会静默失效——这正是要拦的形状）');
    }
    const k8sExprs = parseAlertExprs(k8sText);
    const k8sKeys = new Map();
    for (const expr of k8sExprs) k8sKeys.set(gateKeyOf(expr), expr.alert);
    const exempted = new Set(exemptions.map((entry) => entry.alert));
    const gateCoverage = [];
    for (const row of gate.rows) {
        for (const alert of row.alerts) {
            if (!row.marked) continue;
            const key = gateKeyOf(exprByKey.get(alert));
            const coveredBy = k8sKeys.get(key);
            if (coveredBy) {
                gateCoverage.push({ alert, key, state: exempted.has(alert) ? '已覆盖但仍在豁免表里（应删豁免）' : `k8s 侧 = ${coveredBy}` });
                if (exempted.has(alert)) {
                    failures.push(`C8 豁免已失效：${alert}（判据 ${key}）其实在 k8s 侧由 ${coveredBy} 承载着，`
                        + '豁免条目必须删掉，否则它会替下一个人把改动洗成"早就登记过"');
                }
            } else if (!exempted.has(alert)) {
                failures.push(`C8 ${alert} 在第 4 节标了"关写入口"，但 k8s 形态的 ${K8S_GATE} 里没有判据 ${key}`
                    + '：切换时真正执行的是 k8s 那一份，缺一条就等于那道闸在该形态下不存在。'
                    + '要么补规则（需拍板，它会关写入口），要么加一条带理由的 K8S_GATE_EXEMPTIONS');
            } else {
                const declared = exemptions.find((entry) => entry.alert === alert);
                gateCoverage.push({ alert, key, state: `已声明豁免（${String(declared.reason).slice(0, 24)}…）` });
            }
        }
    }
    const markedCount = gate.rows.filter((row) => row.marked).reduce((n, row) => n + row.alerts.length, 0);
    for (const expr of k8sExprs) {
        // 反方向：k8s 里每条规则都要能在 docker 规则里找到同一条判据。**不按名字前缀筛**——
        // 把 V2Gate* 改个名就能绕开这条检查，而"改名只发生在一边"正是本判据要防的形状。
        const key = gateKeyOf(expr);
        const known = [...exprByKey.values()].some((docker) => gateKeyOf(docker) === key);
        if (!known) {
            failures.push(`C8 k8s 侧的 ${expr.alert}（${key}）在 docker 规则文件里对不上任何判据`
                + '：一条会关写入口的自动动作不能只存在于一个产物里');
        }
    }
    const markedNames = new Set(gate.rows.filter((row) => row.marked).flatMap((row) => row.alerts));
    for (const entry of exemptions) {
        if (!markedNames.has(entry.alert)) {
            failures.push(`C8 豁免表点名了 ${entry.alert}，但它已不在第 4 节"关写入口"清单里`
                + '（改名或删除只发生在两边之一）：豁免条目要跟着删，否则它变成一张没人能对账的长期饭票');
        }
        if (!entry.reason || entry.reason.length < 20) {
            failures.push(`C8 豁免 ${entry.alert} 没有理由（或太短）：无理由的豁免就是"把缺闸写成合规"`);
        }
    }
    // C9：分层限流的"边缘 ↔ 应用"对照。第 6 节原来写着"scope 与 nginx 分层的 8 类一致"，
    // 实测两边都不等于 8（nginx 6 个 zone、Java 14 个档位），而且它们本来就不是一一对应关系。
    const zones = parseNginxZones(nginxText);
    const scopes = parsePolicyScopes(policyText);
    if (zones.length === 0 || scopes.length === 0) {
        failures.push(`C9 解析不出分层限流的两侧（nginx zone ${zones.length} 个、Java 档位 ${scopes.length} 个）`
            + '：写法一改这条判据就空转，必须报红而不是"没有不一致"');
    }
    const section6 = sliceHeading(docText, '## 6.') ?? '';
    const edgeRow = section6.split(/\r?\n/).find((line) => /^\|\s*边缘/.test(line)) ?? '';
    const zoneByName = new Map(zones.map((zone) => [zone.zone, zone]));
    const scopeByName = new Map(scopes.map((scope) => [scope.scope, scope]));
    const joinByName = new Map(joins.map((entry) => [entry.zone, entry]));
    const tiering = [];
    for (const zone of zones) {
        const joined = joinByName.get(zone.zone);
        if (!joined) {
            failures.push(`C9 nginx 的 ${zone.zone}（${zone.declared}）不在 ZONE_SCOPE_JOIN 里`
                + '：新增 zone 要同时说明它与应用层哪个档位可比（或为何不可比），否则"分层"只是两句口号');
            continue;
        }
        if (!edgeRow.includes(`${joined.docLabel} ${zone.declared}`)) {
            failures.push(`C9 第 6 节边缘行没如实写 ${joined.docLabel} = ${zone.declared}（nginx.conf 实测值）`
                + '：文档里的速率与真配置脱钩后，"改哪一层才有效"就只能靠猜');
        }
        if (joined.scope === null) {
            if (!joined.reason || joined.reason.length < 12) {
                failures.push(`C9 ${zone.zone} 声明为"无可比档位"却没写理由：这会被下一个人读成"已对齐"`);
            }
            tiering.push({ zone: zone.zone, edge: zone.declared, scope: '—', app: '（无单一档位可比）', binding: '不比' });
            continue;
        }
        const scope = scopeByName.get(joined.scope);
        if (!scope) {
            failures.push(`C9 ZONE_SCOPE_JOIN 把 ${zone.zone} 对到档位 ${joined.scope}，但 Java 目录里没有这个档位`);
            continue;
        }
        const edgeTighter = zone.perSecond < scope.perSecond;
        tiering.push({
            zone: zone.zone, edge: zone.declared, scope: scope.scope, app: `${scope.declared}/s`,
            binding: edgeTighter ? '边缘更紧 ⇒ 该档位永不生效' : (zone.perSecond === scope.perSecond ? '两层同速' : '应用更紧'),
        });
        if (edgeTighter) {
            failures.push(`C9 ${zone.zone}（${zone.declared} = ${zone.perSecond.toFixed(4)}/s）比应用档位 `
                + `${scope.scope}（${scope.declared} = ${scope.perSecond.toFixed(4)}/s）更紧`
                + '：应用层这一档永远不会先触发，"配了但看不见"就是这一族的原始形状');
        }
    }
    for (const joined of joins) {
        if (!zoneByName.has(joined.zone)) {
            failures.push(`C9 ZONE_SCOPE_JOIN 里的 ${joined.zone} 在 nginx.conf 里已不存在：对照表要跟着删`);
        }
    }
    for (const match of section6.matchAll(/(\d+)\s*类/g)) {
        const claimed = Number(match[1]);
        if (claimed !== zones.length && claimed !== scopes.length) {
            failures.push(`C9 第 6 节写了"${claimed} 类"，实测 nginx ${zones.length} 个 zone、Java ${scopes.length} 个档位`
                + '：两边本来就不是一一对应，这种计数句要么如实要么删掉');
        }
    }
    // C10：本仓自己经 Pushgateway 注入的那一族（feige_v2_ 前缀的门禁看不见它们，见常量注释）。
    const pushed = parsePushedMetrics(repo);
    const pushedNames = new Set(pushed.map((p) => p.name));
    const externalReferenced = parseExternalRuleNames(rulesText);
    const stalenessAlerts = parseStalenessAlerts(rulesText);
    for (const prefix of EXTERNAL_METRIC_PREFIXES) {
        if (![...pushedNames].some((n) => n.startsWith(prefix))) {
            failures.push(`C10 EXTERNAL_METRIC_PREFIXES 声明了 ${prefix}*，但 ${PUSH_DIR}/**（扫 ${EMITTER_EXTS}）`
                + '里没有任何脚本推这个名字：要么出口已经被删（引用它的告警从此恒不响），要么这条判据在空转 —— 两种都必须红');
        }
    }
    for (const { name, alerts } of externalReferenced) {
        if (!pushedNames.has(name)) {
            failures.push(`C10 告警 ${alerts.join('、')} 引用外源指标 ${name}，但 ${PUSH_DIR}/**（扫 ${EMITTER_EXTS}）`
                + '里没有它的发射方：Prometheus 侧永远匹配不到序列，而"恒不响"与"一切正常"在看板上长得一样');
        }
    }
    for (const p of pushed) {
        // 只认"登记"而不是"文档里出现过这串字"：散文/告警表里顺带提一次，改天照样会各说各话。
        // 外源那一族进不了 `entries`（它按 feige_v2_ 反引号抓），所以第 3 节的表行是它唯一的登记面 ——
        // §3.6 就是这一族的名字↔类型↔消费方所在的那张表。
        const where = entries.has(p.name) ? '第 3 节契约表'
            : (section7RowsFor(contract.section7, p.name).length > 0 ? '第 7 节'
                : (firstCellRowIn(contract.section3, p.name) ? '第 3 节（外源小节）' : null));
        if (where === null) {
            failures.push(`C10 ${p.file} 向 Pushgateway 推 ${p.name}，但 ${DOC} 第 3 节/第 7 节里没有这个名字的一行登记：`
                + '脚本与告警各改各的，没有第三处把两者钉在一起（与 C1/C3 同族，只是这一族不走 Micrometer 注册）');
        }
    }
    // C11：判"距上次成功多久"的告警，必须另有一条判"这个序列根本不存在"的告警。
    // 只对外源那一族要求：Pushgateway 的序列**只有脚本推过一次才存在**，所以"没有序列"
    // 是一个稳定可达、且与"一切正常"在看板上同形的状态；Micrometer 的 gauge 在新进程里
    // 本就没有序列（要到第一次采样才有），对它要求 absent() 只会制造噪声 —— 这条边界写在这里，
    // 是为了下一个读到 C11 的人不去"顺手把它推广到 feige_v2_*"。
    for (const stale of stalenessAlerts) {
        if (!stale.absentElsewhere) {
            failures.push(`C11 告警 ${stale.alert} 用 time()-max(${stale.metric}) 判时效，`
                + `但规则文件里没有任何一条判 absent(${stale.metric})：序列不存在时 max() 无数据、`
                + '整条表达式不成立 ⇒ 该告警恒不响，而"发射方从没成功跑过"与"一切正常"长得一模一样'
                + '（成对写法见规则文件里 V2BackupStale ↔ V2BackupAgeMetricMissing 那一段）');
        }
    }
    return {
        failures,
        pushedNames: [...pushedNames].sort(),
        pushedEmitters: pushed,
        externalReferenced,
        staleness: stalenessAlerts,
        covered: [...covered.keys()].sort(),
        contractCount: entries.size,
        typedRows: contract.typedRows,
        ruleCount: ruleNames.size,
        registrationCount: registrations.length,
        unregisteredReferenced,
        ratios: ratioStatus,
        unparsedRatios: unparsed,
        gateCoverage,
        markedGateCount: markedCount,
        tiering,
        zoneCount: zones.length,
        scopeCount: scopes.length,
    };
}

function render(report) {
    const lines = [];
    lines.push(`契约条目(文档反引号名) ${report.contractCount} 条（其中带类型 ${report.typedRows} 条）`
        + ` / 告警引用的 Micrometer 指标名 ${report.ruleCount} 条`
        + ` / Java 注册点 ${report.registrationCount} 处`
        + ` / 外源(Pushgateway)发射 ${report.pushedNames.length} 条、被告警引用 ${report.externalReferenced.length} 条`);
    if (report.pushedNames.length > 0) {
        lines.push(`外源指标（不走 Micrometer，C10 盯这一族；发射方按 ${EMITTER_EXTS} 扫）：`);
        for (const e of report.pushedEmitters) lines.push(`  ${e.name} ← ${e.file}`);
        for (const ref of report.externalReferenced) {
            lines.push(`  ${ref.name} 被 ${ref.alerts.join('、')} 引用`);
        }
        lines.push(`判时效的外源告警 ↔ absent() 伴生（C11 盯这一对）：`);
        for (const stale of report.staleness) {
            lines.push(`  ${stale.alert} ← absent(${stale.metric}) ${stale.absentElsewhere ? '有' : '没有 ⇒ 该告警恒不响'}`);
        }
    }
    lines.push(`已注册且命中契约 ${report.covered.length} 条（下限 ${REGISTERED_MINIMUM}）：`
        + (report.covered.length > 0 ? report.covered.join(', ') : '（无）'));
    lines.push(`被告警引用但尚未注册 ${report.unregisteredReferenced.length} 条：`
        + (report.unregisteredReferenced.length > 0 ? report.unregisteredReferenced.join(', ') : '（无）'));
    lines.push(`比率类告警 ${report.ratios.length} 条（缺一端即恒不响）：`);
    for (const ratio of report.ratios) {
        lines.push(`  ${ratio.alert} ← ${ratio.sides.map((s) => `${s.role} ${s.metric}[${s.how}]`).join(' ÷ ')}`);
    }
    lines.push(`第 4 节标"关写入口"的告警 ${report.markedGateCount} 条 ↔ k8s PrometheusRule 承载 ${report.gateCoverage.length} 条对账：`);
    for (const entry of report.gateCoverage) {
        lines.push(`  ${entry.alert} :: ${entry.state}（判据 ${entry.key}）`);
    }
    lines.push(`分层限流：nginx ${report.zoneCount} 个 zone ↔ Java ${report.scopeCount} 个档位（不是一一对应）`);
    for (const row of report.tiering) {
        lines.push(`  ${row.zone} 边缘 ${row.edge} ↔ 档位 ${row.scope} ${row.app} ⇒ ${row.binding}`);
    }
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
    '## 4. 告警阈值 ↔ RPO/RTO', '',
    '| 告警 | 判据 | severity | 是否关写入口 | 关联目标 | 为什么是这个数 |',
    '|---|---|---|---|---|---|',
    '| V2AlphaSeen | `increase(feige_v2_alpha_total[5m]) > 0` | critical | **是** | 核心账务 | 样例：任何一笔都是事实异常 |',
    '| V2BetaOverAlpha | 命中率 > 2% for 5m | critical | 否 | 隐私 | 样例：非门禁项 |',
    '| V2EpsilonSeen | 被拒量 | warning | 否 | 可用性 | 样例 |', '',
    '## 4.5 其它', '', '不该被当成第 4 节的行：| V2GhostOnlyInK8s | x | critical | 是 | y | z |', '',
    '## 5. 别的', '',
    '第 6 节这种写法也要认得：| 应用 | 令牌桶 | `feige_v2_zeta_total{kind}` | 409 |', '',
    '## 6. 分层限流的可观测口径', '',
    '| 层 | 位置 | 指标 | 超限返回 |', '|---|---|---|---|',
    '| 边缘 | nginx `limit_req_zone`（login 5r/m、other 30r/s） | `feige_v2_http_requests_total{status="429",layer="edge"}` | 429 |',
    '| 应用 | 令牌桶 | `feige_v2_rate_limit_rejected_total{scope}` | 429 |', '',
    '## 7. 实现待补', '', '| 指标 | 归属 | 打点位置 | 状态 |', '|---|---|---|---|',
    '| `feige_v2_beta_total` | L8 | `Beta#handle` | 待补。消费方 V2BetaOverAlpha 的分子 |',
    '| `v2_backup_last_success_timestamp_seconds` | L8 | `scripts/v2/backup-v2.sh` → Pushgateway | 外源：不走 Micrometer |',
    '| `v2_backup_size_bytes` | L8 | 同上 | 外源：暂无告警引用 |',
    '| `v2_restore_drill_last_success_timestamp_seconds` | L8 | `scripts/v2/restore-drill.ps1` → Pushgateway | 外源：PowerShell 出口 |', '',
].join('\n');
const GOOD_RULES = [
    '- alert: V2AlphaSeen',
    '  expr: increase(feige_v2_alpha_total[5m]) > 0',
    '- alert: V2EpsilonSeen',
    '  expr: rate(feige_v2_epsilon_total[5m])',
    '- alert: V2BetaOverAlpha',
    '  expr: |',
    '    rate(feige_v2_beta_total[5m])',
    '      / clamp_min(rate(feige_v2_alpha_total[5m]), 1) > 0.02',
    '- alert: V2DeltaOpen',
    '  expr: feige_v2_delta == 1',
    '- alert: V2HostCpuHigh',
    '  expr: sum(node_cpu_seconds_total{mode="user"}) / count(node_cpu_seconds_total) > 2',
    // 外源那一族（shell 推 Pushgateway）：引用名必须与 GOOD_PUSH_SH 的发射名逐字一致。
    // 两条 *AgeMetricMissing/*MetricMissing 是 C11 要求的 absent() 伴生 —— 夹具必须自己成对，
    // 否则"好样本全绿"这条用例本身就是靠 C11 漏判才绿的。
    '- alert: V2BackupStale',
    '  expr: time() - max(v2_backup_last_success_timestamp_seconds) > 900',
    '- alert: V2BackupAgeMetricMissing',
    '  expr: absent(v2_backup_last_success_timestamp_seconds)',
    // 真仓里这条**原先没有** absent() 伴生（v2-alerts.yml 补上之前），于是"演练从没成功跑过"
    // 与"一切正常"同形。C11 就是为这一族补的那一刀。
    '- alert: V2RestoreDrillOverdue',
    '  expr: time() - max(v2_restore_drill_last_success_timestamp_seconds) > 3888000',
    '- alert: V2RestoreDrillMetricMissing',
    '  expr: absent(v2_restore_drill_last_success_timestamp_seconds)',
].join('\n');
/** k8s 形态的门禁子集：名字与 docker 侧刻意不同，只有"指标集合 + 阈值"能对齐。 */
const GOOD_K8S = [
    'spec:',
    '  groups:',
    '    - name: feige-v2-write-gate',
    '      rules:',
    '        - alert: V2GateAlpha',
    '          expr: sum(increase(feige_v2_alpha_total[5m])) > 0',
    '          for: 0m',
    '          labels:',
    '            severity: critical',
].join('\n');
/** C9 的两个输入：nginx 的 zone 与应用侧档位目录。 */
const GOOD_NGINX = [
    '    limit_req_zone $binary_remote_addr zone=v2_login_limit:10m rate=5r/m;',
    '    limit_req_zone $binary_remote_addr zone=v2_other_limit:10m rate=30r/s;',
    '    limit_req_status 429;',
].join('\n');
const GOOD_POLICY = [
    'class RateLimitPolicy {',
    '    static List<RateLimitPolicy> defaults() {',
    '        return List.of(',
    '                new RateLimitPolicy("login", 5, 5.0 / 60, 1),',
    '                new RateLimitPolicy("other", 60, 1.0, 1));',
    '    }',
    '}',
].join('\n');
const GOOD_JOINS = [
    { zone: 'v2_login_limit', docLabel: 'login', scope: 'login', reason: '登录：两层同速' },
    { zone: 'v2_other_limit', docLabel: 'other', scope: 'other', reason: '另一档：边缘 30r/s 比应用 1/s 松，应用先触发' },
];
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
/** C10 的"发射方"夹具：形状与 backup-v2.sh:203~204 一致（printf 两个名字 %s，curl 到 /metrics/job/）。 */
const GOOD_PUSH_SH = [
    '#!/bin/sh',
    'PUSH_GATEWAY_URL="${PUSH_GATEWAY_URL:-}"',
    "printf 'v2_backup_last_success_timestamp_seconds %s\\nv2_backup_size_bytes %s\\n' 17 42 \\",
    '  | curl -sf --data-binary @- "${PUSH_GATEWAY_URL}/metrics/job/v2_backup" || true',
].join('\n');
/**
 * PowerShell 那一路的夹具，形状逐字取自 `restore-drill.ps1:532~534`：
 * `-f` 格式化 + `Invoke-WebRequest` 到 `/metrics/job/<job>/instance/<env>`。
 * 没有它，C10 的"扫 `.ps1`"这一路就在自检里从未被执行过 —— 那正是要防的"覆盖假象"。
 */
const GOOD_PUSH_PS1 = [
    '$PushGatewayUrl = $env:PUSH_GATEWAY_URL',
    "$now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()",
    "$body = ('v2_restore_drill_last_success_timestamp_seconds {0}' -f $now)",
    "Invoke-WebRequest -Uri ($PushGatewayUrl.TrimEnd('/') + '/metrics/job/v2_restore_drill/instance/prod') `",
    "    -Method Post -Body $body -ContentType 'text/plain' | Out-Null",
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
    const check = (label, doc, rules, java, pattern, expectCovered, k8s, pushSh, pushPs1) => {
        put(DOC, doc);
        put(RULES, rules);
        put(javaPath, java);
        put(K8S_GATE, k8s ?? GOOD_K8S);
        put(NGINX, GOOD_NGINX);
        put(POLICY, GOOD_POLICY);
        // C10 的发射面：夹具里也要有一个"往 Pushgateway 推名字"的脚本，否则这一族永远看不见东西。
        // 两种语言各放一份 —— 只放 `.sh` 时"扫 .ps1"那一路在自检里从未被执行过。
        put(join(PUSH_DIR, 'selftest-push.sh'), pushSh ?? GOOD_PUSH_SH);
        put(join(PUSH_DIR, 'selftest-push.ps1'), pushPs1 ?? GOOD_PUSH_PS1);
        const report = analyze(root, [], GOOD_JOINS);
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
        GOOD_DOC.replace('| `feige_v2_beta_total` | L8 | `Beta#handle` | 待补。消费方 V2BetaOverAlpha 的分子 |', ''),
        GOOD_RULES, GOOD_JAVA, /C6/);
    check('C7 比率某一端未注册、且第 7 节那行没点名消费它的告警',
        GOOD_DOC.replace('待补。消费方 V2BetaOverAlpha 的分子', '待补'), GOOD_RULES, GOOD_JAVA, /C7/);
    check('C7 三名字比率（A / B / C）必须报"认不出"，不能被读成"没有比率告警"',
        GOOD_DOC,
        GOOD_RULES.replace('/ clamp_min(rate(feige_v2_alpha_total[5m]), 1) > 0.02',
            '/ clamp_min(rate(feige_v2_alpha_total[5m]), 1) / rate(feige_v2_epsilon_total[5m]) > 0.02'),
        GOOD_JAVA, /C7 认不出/);
    check('C7 只掺进一个本仓名字的除法是"认不出"，不是"这一条不管"',
        GOOD_DOC,
        GOOD_RULES.replace('expr: feige_v2_delta == 1',
            'expr: feige_v2_delta / 1024 > 1'), GOOD_JAVA, /C7 认不出/);
    check('C10 告警引用的外源名没有发射方 ⇒ 红（这一族以前整个门禁都是瞎的），且红因点名是哪条告警',
        GOOD_DOC, GOOD_RULES.replace('max(v2_backup_last_success_timestamp_seconds)',
            'max(v2_backup_last_success_timestamp_secondz)'),
        GOOD_JAVA, /C10 告警 V2BackupStale 引用外源指标 v2_backup_last_success_timestamp_secondz/);
    check('C10 脚本往 Pushgateway 推一个契约文档里没有的名字 ⇒ 红（脚本与告警各改各的）',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA, /C10 .*向 Pushgateway 推/, undefined, undefined,
        GOOD_PUSH_SH.replace('v2_backup_size_bytes', 'v2_backup_undocumented_bytes'));
    check('C10 声明了外源前缀却没有任何发射方 ⇒ 红（名单不许悄悄变成装饰）',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA, /C10 EXTERNAL_METRIC_PREFIXES/, undefined, undefined,
        '#!/bin/sh\nPUSH_GATEWAY_URL=""\necho nothing\n');
    // ↓ 这两条是"扫 .ps1"那一路的承重证明。只放 `.sh` 夹具时，把 `.ps1` 扫描整段删掉
    //   门禁也照样全绿 —— 那等于新增的多语言支持只活在注释里。
    // 红因必须**同时点名两条消费方**（Overdue 与它的 absent() 伴生都读这条序列），
    // 只点名一条就是判据把"谁在用"读丢了。
    check('C10 外源出口在 PowerShell 里：拿掉 .ps1 发射方 ⇒ 红并点名两条引用方',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA,
        /C10 告警 V2RestoreDrillMetricMissing、V2RestoreDrillOverdue 引用外源指标 v2_restore_drill_last_success_timestamp_seconds/,
        undefined, undefined, undefined, '#!/bin/sh\necho nothing\n');
    check('C10 .ps1 里的字符串不再是 Prometheus 文本行（值不再由 {0} 代入）⇒ 该名字失去发射方，红',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA, /C10 告警 V2RestoreDrillMetricMissing、V2RestoreDrillOverdue/,
        undefined, undefined, undefined, GOOD_PUSH_PS1.replace("_seconds {0}'", "_seconds'"));
    check('C10 名字只出现在 YAML 注释里 ⇒ 不算"被引用"（否则删了告警留着注释，判据就盯着一件不存在的事）',
        GOOD_DOC, `${GOOD_RULES}\n# 曾有 v2_backup_removed_after_this_rule_was_deleted，规则已删\n`, GOOD_JAVA, null, 4);
    check('C11 时效类外源告警没有 absent() 伴生 ⇒ 红（序列不存在时它恒不响，与"一切正常"同形）',
        GOOD_DOC,
        GOOD_RULES.replace(`- alert: V2RestoreDrillMetricMissing
  expr: absent(v2_restore_drill_last_success_timestamp_seconds)`, ''),
        GOOD_JAVA, /C11 告警 V2RestoreDrillOverdue/);
    // 这条不是在找"少了一条告警"，是在钉"配对必须按名字"：文件里明明有 absent()，
    // 但配对的是另一条序列 ⇒ 仍然要红。只判"文件里出现过 absent(" 的写法能过这条吗？不能。
    check('C11 absent() 配错了序列不算配对（有伴生但伴生管的是另一条名字）⇒ 红',
        GOOD_DOC,
        GOOD_RULES.replace('expr: absent(v2_restore_drill_last_success_timestamp_seconds)',
            'expr: absent(v2_backup_last_success_timestamp_seconds)'),
        GOOD_JAVA, /C11 告警 V2RestoreDrillOverdue/);
    check('C8 文档标"关写入口"而 k8s 侧那条判据被删 ⇒ 红（该形态下这道闸根本不存在）',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA, /C8/, undefined,
        GOOD_K8S.replace('> 0', '> 999'));
    // 名字不参与对齐是 C8 的设计前提（真仓两边就叫 V2TenantMismatchRate / V2GateTenantMismatch）。
    // 只改 k8s 侧的名字必须**仍然绿**——这条不是在找红，是在钉住"别拿名字当身份"。
    check('C8 只改 k8s 侧告警名不影响对齐（身份是"指标集合 + 阈值"）',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA, null, 4, GOOD_K8S.replace('V2GateAlpha', 'V2GateRenamedOnlyHere'));
    check('C8 k8s 侧阈值被改动 ⇒ 判据身份变了，红',
        GOOD_DOC, GOOD_RULES, GOOD_JAVA, /C8/, undefined, GOOD_K8S.replace('> 0', '> 0.5'));
    check('C8 第 4 节标"是"的那行对不上任何规则文件告警（只在一边改名）',
        GOOD_DOC.replace('| V2AlphaSeen |', '| V2AlphaSeenTypo |'), GOOD_RULES, GOOD_JAVA, /C8/);
    {
        put(DOC, GOOD_DOC);
        put(RULES, GOOD_RULES);
        put(javaPath, GOOD_JAVA);
        put(K8S_GATE, GOOD_K8S);
        const stale = analyze(root, [{ alert: 'V2GhostNotInDoc', reason: '这条豁免指向一个第 4 节里根本没有的告警名，长度是够的' }]);
        if (!stale.failures.some((f) => /C8 豁免表点名了 V2GhostNotInDoc/.test(f))) {
            throw new Error(`自证失败：指向不存在的豁免应报红，实际 ${JSON.stringify(stale.failures)}`);
        }
        const noReason = analyze(root, [{ alert: 'V2AlphaSeen', reason: '略' }]);
        if (!noReason.failures.some((f) => /C8 豁免 V2AlphaSeen 没有理由/.test(f))) {
            throw new Error(`自证失败：无理由豁免应报红，实际 ${JSON.stringify(noReason.failures)}`);
        }
        const conflicting = analyze(root, [{ alert: 'V2AlphaSeen', reason: '这条说没覆盖，其实 k8s 侧 V2GateAlpha 已覆盖它' }]);
        if (!conflicting.failures.some((f) => /C8 豁免已失效/.test(f))) {
            throw new Error(`自证失败：其实已覆盖却被豁免挂着应当报红，实际 ${JSON.stringify(conflicting.failures)}`);
        }
        passed++;
        console.log('自证通过: C8 豁免表三个方向都能红（指向不存在的、无理由的、其实已覆盖的）');
    }
    // C9：分层限流的两侧对照。四张坏样本各打一个方向，另加"边缘更紧"这一条实质结论。
    {
        const runWith = (patchNginx, patchPolicy, patchDoc, joins) => {
            put(NGINX, patchNginx ?? GOOD_NGINX);
            put(POLICY, patchPolicy ?? GOOD_POLICY);
            put(DOC, patchDoc ? patchDoc(GOOD_DOC) : GOOD_DOC);
            put(RULES, GOOD_RULES);
            put(javaPath, GOOD_JAVA);
            put(K8S_GATE, GOOD_K8S);
            return analyze(root, [], joins ?? GOOD_JOINS);
        };
        const clean = runWith();
        if (clean.failures.length !== 0) {
            throw new Error(`自证失败：C9 好样本应通过，实际 ${clean.failures.join(' | ')}`);
        }
        if (clean.tiering.length !== 2 || clean.zoneCount !== 2 || clean.scopeCount !== 2) {
            throw new Error(`自证失败：C9 好样本没真读到两侧（zone ${clean.zoneCount}、档位 ${clean.scopeCount}`
                + `、对照 ${clean.tiering.length} 行）—— 读不到时"0 失败"是空转出来的`);
        }
        passed++;
        console.log(`自证通过: C9 好样本确实读到 ${clean.zoneCount} 个 zone 与 ${clean.scopeCount} 个档位并逐条比对`);

        // 边缘收紧到比应用还快 ⇒ 该档位永不生效，必须红
        const edgeTighter = runWith(GOOD_NGINX.replace('zone=v2_login_limit:10m rate=5r/m',
            'zone=v2_login_limit:10m rate=1r/m'));
        if (!edgeTighter.failures.some((f) => /C9 v2_login_limit/.test(f) && /更紧/.test(f))) {
            throw new Error(`自证失败：边缘比应用更紧应报红，实际 ${JSON.stringify(edgeTighter.failures)}`);
        }
        passed++;
        console.log('自证通过: C9 边缘比应用更紧 ⇒ 红（应用那层配置永不生效）');

        const staleDoc = runWith(null, null, (doc) => doc.replace('login 5r/m、other 30r/s',
            'login 6r/m、other 30r/s'));
        if (!staleDoc.failures.some((f) => /C9 第 6 节边缘行没如实写 login = 5r\/m/.test(f))) {
            throw new Error(`自证失败：文档速率与 nginx.conf 不一致应报红，实际 ${JSON.stringify(staleDoc.failures)}`);
        }
        passed++;
        console.log('自证通过: C9 文档里的速率与 nginx.conf 脱钩 ⇒ 红');

        const countLie = runWith(null, null, (doc) => doc.replace('## 6. 分层限流的可观测口径',
            '## 6. 分层限流的可观测口径\n\nscope 与 nginx 是 8 类一致'));
        if (!countLie.failures.some((f) => /C9 第 6 节写了"8 类"/.test(f))) {
            throw new Error(`自证失败：与实测不符的"N 类"计数句应报红，实际 ${JSON.stringify(countLie.failures)}`);
        }
        passed++;
        console.log('自证通过: C9 与实测不符的"N 类"计数句 ⇒ 红（不让散文重新长回来）');

        const orphanZone = runWith(`${GOOD_NGINX}\n    limit_req_zone $binary_remote_addr zone=v2_new_limit:10m rate=9r/s;`);
        if (!orphanZone.failures.some((f) => /C9 nginx 的 v2_new_limit/.test(f))) {
            throw new Error(`自证失败：新增 zone 未进对照表应报红，实际 ${JSON.stringify(orphanZone.failures)}`);
        }
        passed++;
        console.log('自证通过: C9 新增 zone 没进对照表 ⇒ 红（不声明可比性就不算分层）');

        const noJoin = runWith(null, null, null, GOOD_JOINS.map((entry) => (entry.zone === 'v2_other_limit'
            ? { ...entry, scope: 'scope-that-got-renamed' } : entry)));
        if (!noJoin.failures.some((f) => /Java 目录里没有这个档位/.test(f))) {
            throw new Error(`自证失败：对照表指向不存在的档位应报红，实际 ${JSON.stringify(noJoin.failures)}`);
        }
        passed++;
        console.log('自证通过: C9 对照表指向已改名的档位 ⇒ 红');
    }

    // 三处"复核轮才找出来"的加固，各配一条**旧写法会漏判**的用例（不是装饰）：
    {
        put(RULES, GOOD_RULES); put(javaPath, GOOD_JAVA); put(K8S_GATE, GOOD_K8S);
        put(NGINX, GOOD_NGINX); put(POLICY, GOOD_POLICY);

        // (a) 列按表头定位：把"是否关写入口"与"关联目标"整列调换，读到的门禁行数必须不变。
        //     旧写法写死 cells[4] ⇒ 调换后读到"关联目标"列，markedGateCount 会掉成 0，C8 静默空转。
        const swapped = GOOD_DOC
            .replace('| 告警 | 判据 | severity | 是否关写入口 | 关联目标 | 为什么是这个数 |',
                '| 告警 | 判据 | severity | 关联目标 | 是否关写入口 | 为什么是这个数 |')
            .replace('| V2AlphaSeen | `increase(feige_v2_alpha_total[5m]) > 0` | critical | **是** | 核心账务 | 样例：任何一笔都是事实异常 |',
                '| V2AlphaSeen | `increase(feige_v2_alpha_total[5m]) > 0` | critical | 核心账务 | **是** | 样例：任何一笔都是事实异常 |')
            .replace('| V2BetaOverAlpha | 命中率 > 2% for 5m | critical | 否 | 隐私 | 样例：非门禁项 |',
                '| V2BetaOverAlpha | 命中率 > 2% for 5m | critical | 隐私 | 否 | 样例：非门禁项 |')
            .replace('| V2EpsilonSeen | 被拒量 | warning | 否 | 可用性 | 样例 |',
                '| V2EpsilonSeen | 被拒量 | warning | 可用性 | 否 | 样例 |');
        put(DOC, swapped);
        const reordered = analyze(root, [], GOOD_JOINS);
        if (reordered.markedGateCount !== 1 || reordered.failures.length !== 0) {
            throw new Error(`自证失败：第 4 节列序调换后读到的门禁数应仍是 1 且无违规，`
                + `实际 marked=${reordered.markedGateCount}、failures=${JSON.stringify(reordered.failures)}`);
        }
        passed++;
        console.log('自证通过: C8 列按表头定位 —— 整列调换顺序不改变读到的门禁告警数');

        // 表头被改名 ⇒ 判不了 ⇒ 必须红（不能因为"一行都没标是"而报绿）。
        put(DOC, GOOD_DOC.replace('| 是否关写入口 |', '| 关写? |'));
        const noColumn = analyze(root, [], GOOD_JOINS);
        if (!noColumn.failures.some((f) => /C8 第 4 节表头里没有"是否关写入口"这一列/.test(f))) {
            throw new Error(`自证失败：找不到该列时应报红，实际 ${JSON.stringify(noColumn.failures)}`);
        }
        passed++;
        console.log('自证通过: C8 表头缺"是否关写入口"列 ⇒ 红（判不了 ≠ 没有门禁）');

        // (b) 注释逐行摘：块内一行注释不得吃掉它后面的分母。
        put(DOC, GOOD_DOC);
        put(RULES, GOOD_RULES.replace('    rate(feige_v2_beta_total[5m])',
            '    rate(feige_v2_beta_total[5m])   # 分子：尚未注册'));
        const commented = analyze(root, [], GOOD_JOINS);
        if (commented.ratios.length !== 1 || commented.unparsedRatios.length !== 0) {
            throw new Error(`自证失败：块内注释把分母一起吃掉了（ratios=${commented.ratios.length}、`
                + `unparsed=${JSON.stringify(commented.unparsedRatios)}）—— 旧写法正是在这里假绿`);
        }
        passed++;
        console.log('自证通过: C7 表达式块内的注释不会吞掉分母（注释按行摘）');

        // (c) 缺口登记要在该指标**自己那一行**：§7 里别的行顺带提一句不算登记完成。
        //     （第一版误把借用的那句话放进第 3 节 ⇒ 旧写法也照样红，用例抓不到东西，靠反空转验证发现。）
        put(RULES, GOOD_RULES);
        put(DOC, GOOD_DOC
            .replace('| `feige_v2_beta_total` | L8 | `Beta#handle` | 待补。消费方 V2BetaOverAlpha 的分子 |',
                '| `feige_v2_beta_total` | L8 | `Beta#handle` | 待补 |')
            // 追加一行同样在第 7 节之内：它提到 beta 也点名了告警，但不该替 beta 自己那行交差。
            + '| `feige_v2_alpha_total` | feige-web | 见上 | 已注册；与 `feige_v2_beta_total` 一起构成 V2BetaOverAlpha |\n');
        const borrowed = analyze(root, [], GOOD_JOINS);
        if (!borrowed.failures.some((f) => /C7 V2BetaOverAlpha 的分子 feige_v2_beta_total/.test(f))) {
            throw new Error(`自证失败：把告警名写在别人那一行不该让本行过关，`
                + `实际 ${JSON.stringify(borrowed.failures)}`);
        }
        passed++;
        console.log('自证通过: C7 点名必须落在该指标自己那一行（别人的顺带一句不算登记）');
        put(DOC, GOOD_DOC);
    }

    check('C0 第 3 节标题被改：类型判据失效必须报红，不能静默放过',
        GOOD_DOC.replace('## 3. 指标清单', '## 3 指标清单（换了标题）'), GOOD_RULES, GOOD_JAVA, /C0/);

    // C7 的"通过"必须建立在"确实读到了比率"之上：好样本里恰好一条比率、零条认不出。
    put(DOC, GOOD_DOC);
    put(RULES, GOOD_RULES);
    put(javaPath, GOOD_JAVA);
    const fixture = analyze(root);
    if (fixture.ratios.length !== 1 || fixture.unparsedRatios.length !== 0) {
        throw new Error('自证失败：好样本应恰好解析出 1 条比率告警且无"认不出"，实际 '
            + `ratios=${fixture.ratios.length}、unparsed=${fixture.unparsedRatios.length}`
            + ' —— 一条都没解析出来时 C7 的"0 失败"是空转出来的');
    }
    if (fixture.ratios[0].sides.filter((side) => side.ok).length !== 2) {
        throw new Error(`自证失败：好样本那条比率两端都应可判定，实际 ${JSON.stringify(fixture.ratios[0].sides)}`);
    }
    passed++;
    console.log('自证通过: 好样本确实解析出 1 条比率告警（C7 不是靠"没读到比率"变绿的）');

    rmSync(join(root, RULES));
    const unreadable = analyze(root, []);
    if (!unreadable.failures.some((f) => /C0 输入缺失/.test(f))) {
        throw new Error(`自证失败：读不到规则文件时应当判失败，实际 ${JSON.stringify(unreadable.failures)}`);
    }
    // 缺输入这条路径本身也要能打印：早退返回的报告字段不全时，CI 上会是一串 TypeError 而不是原因。
    if (!render(unreadable).includes('C0 输入缺失')) {
        throw new Error('自证失败：缺输入的判定结果打印不出来（render 与早退报告的字段形状不一致）');
    }
    passed++;
    console.log('自证通过: 输入缺失判失败，而不是当成"没有违规"（且缺输入时 render 仍出得来原因）');

    const real = analyze(REPO);
    if (real.typedRows < REAL_TREE_TYPED_ROWS) {
        throw new Error(`自证失败：真仓第 3 节只解析出 ${real.typedRows} 条带类型的行 < ${REAL_TREE_TYPED_ROWS}`
            + ' —— 解析器或文档形状已经漂移，门禁此刻在空转');
    }
    if (real.covered.length < REGISTERED_MINIMUM) {
        throw new Error(`自证失败：真仓命中契约的注册只有 ${real.covered.length} 条 < ${REGISTERED_MINIMUM}`);
    }
    if (real.ratios.length < REAL_TREE_RATIO_ALERTS) {
        throw new Error(`自证失败：真仓只解析出 ${real.ratios.length} 条比率告警 < ${REAL_TREE_RATIO_ALERTS}`
            + ' 条 —— 说明 expr 的形状已经变了而解析器没跟上，C7 此刻在空转');
    }
    if (real.markedGateCount < REAL_TREE_MARKED_GATE_ALERTS) {
        throw new Error(`自证失败：真仓第 4 节只解析出 ${real.markedGateCount} 条"关写入口"告警`
            + ` < ${REAL_TREE_MARKED_GATE_ALERTS} 条 —— 那一列的形状变了而 C8 没跟上，此刻在空转`);
    }
    if (real.zoneCount < REAL_TREE_NGINX_ZONES || real.scopeCount < REAL_TREE_POLICY_SCOPES) {
        throw new Error(`自证失败：真仓只解析出 nginx ${real.zoneCount} 个 zone / Java ${real.scopeCount} 个档位，`
            + `低于实测下限 ${REAL_TREE_NGINX_ZONES}/${REAL_TREE_POLICY_SCOPES} —— C9 此刻在空转`);
    }
    if (real.gateCoverage.length < real.markedGateCount) {
        throw new Error(`自证失败：C8 对账条目 ${real.gateCoverage.length} 少于标"是"的告警 ${real.markedGateCount}`
            + ' 条 —— 有标了"是"的行没进对账，等于漏判');
    }
    if (real.pushedNames.length < REAL_TREE_PUSHED_METRICS) {
        throw new Error(`自证失败：真仓只解析出 ${real.pushedNames.length} 条 Pushgateway 外源名，`
            + `低于实测下限 ${REAL_TREE_PUSHED_METRICS} —— C10 此刻在空转（脚本形状变了还是出口被删了？）`);
    }
    if (real.externalReferenced.length < REAL_TREE_EXTERNAL_REFERENCED) {
        throw new Error(`自证失败：真仓规则里只解析出 ${real.externalReferenced.length} 条外源引用，`
            + `低于实测下限 ${REAL_TREE_EXTERNAL_REFERENCED} —— 要么告警改名了（那 C10b 就该红），`
            + '要么前缀名单/规则形状变了，C10 在空转');
    }
    const emitterKinds = new Set(real.pushedEmitters.map((e) => e.file.slice(e.file.lastIndexOf('.'))));
    if (emitterKinds.size < REAL_TREE_EMITTER_KINDS) {
        throw new Error(`自证失败：真仓外源发射方只落在 ${[...emitterKinds].join('+') || '（无）'} 一种脚本里，`
            + `低于实测的 ${REAL_TREE_EMITTER_KINDS} 种 —— 总数判据抓不到这个：`
            + `只扫 .sh 时 ${real.pushedNames.length} 条名字照样在，但 PowerShell 那条出口整个不可见`);
    }
    if (real.staleness.length < REAL_TREE_STALENESS_ALERTS) {
        throw new Error(`自证失败：真仓只解析出 ${real.staleness.length} 条"判时效"的外源告警，`
            + `低于实测下限 ${REAL_TREE_STALENESS_ALERTS} —— C11 此刻没有输入，"零违规"是空转出来的`);
    }
    passed++;
    console.log(`自证通过: 真仓解析 契约 ${real.contractCount} 条（带类型 ${real.typedRows}）`
        + ` / 规则引用 ${real.ruleCount} 条 / 命中契约的注册 ${real.covered.length} 条`
        + ` / 比率类告警 ${real.ratios.length} 条`
        + ` / 关写入口告警 ${real.markedGateCount} 条（k8s 承载 ${real.gateCoverage.filter((e) => e.state.startsWith('k8s')).length} 条、`
        + `已声明豁免 ${real.gateCoverage.filter((e) => e.state.startsWith('已声明豁免')).length} 条）`
        + ` / 外源发射 ${real.pushedNames.length} 条（${[...emitterKinds].sort().join(' + ')}）、被告警引用 ${real.externalReferenced.length} 条`
        + ` / 判时效的外源告警 ${real.staleness.length} 条（缺 absent() 伴生 ${real.staleness.filter((s) => !s.absentElsewhere).length} 条，`
        + '那一部分由 C11 判红、不由这条自证断言）');
    console.log(`  分层限流：真仓 nginx ${real.zoneCount} 个 zone ↔ Java ${real.scopeCount} 个档位，逐条比对 ${real.tiering.length} 行`);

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
