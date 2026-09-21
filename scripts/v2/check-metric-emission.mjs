#!/usr/bin/env node
/**
 * V2 指标发射面对账门禁：文档 / 告警 / 看板 / 发布门禁点名的每个指标，必须有发射点。
 *
 * 存在的理由（台账 §29.17）：现读对账 = 消费面点名 42 个、发射面 12 个（`src/main` 里 575 个
 * java 只有 3 个碰 Micrometer，另有 Pushgateway 脚本的两个时效指标），缺口 27 个。
 * 缺口不是"还没接上"那么无害——其中 10 个写在 `docker-v2/monitoring/rules/v2-alerts.yml` 的
 * 告警表达式里、6 个写在 `scripts/v2/lib/observe-gates.ps1` 的观察窗口门禁 Query 里。
 * PromQL 查一个不存在的指标返回空向量，而发布脚本当时把"空向量"当成通过
 * （`$value` 保持 NaN ⇒ 永不越界）⇒ 6 条门禁里 4 条（账本不平 / TENANT_MISMATCH 命中率 /
 * 回调验签失败率 / 游标解码速率）永远不会拦，而 README 写着"任一越界立即关写入口"。
 *
 * 规则（只做能被证伪的字符串级对账，不猜语义）：
 *   R1  消费面 = OBSERVABILITY 全文里被反引号点名的 `feige_v2_*` / `v2_*`（该文就是指标契约），
 *       加上告警/看板里的 PromQL 标识符与发布门禁的 Query。告警侧三种写法都要吃：
 *       JSON 的 `"expr": "…"`、块标量 `expr: |`、单行 `expr: …`（少一种就有隐身的空白告警）。
 *       只认落在 feige_/v2_/rabbitmq_ 命名空间里的名字，且只从结构化位置取
 *       （散文/目录树里的 DB 账号名如 feige_v2_replicator 不算指标）。
 *   R2  发射面 = src/main 下**碰 Micrometer 的那些 .java** 里的全名字面量（点号↔下划线互算，
 *       `_total` 两侧都剥），加上 Pushgateway 侧脚本（backup-v2.sh / restore-drill.ps1 的 payload 名）。
 *   R3  外部导出器（rabbitmq_* 等）不算缺口。
 *   R4  棘轮是**双向**的：清单外的新缺口即红；基线里已经补上发射点的名字若还留着，也红
 *       （单向棘轮会把基线腐化成一张"永远绿"的清单）。
 *   R5  基线这张清单与 OBSERVABILITY §7 的表**逐名互相绑定**：基线里有而文档没列 → 红
 *       （补了缺口却没告诉运维"该谁补"）；文档列了而基线没有 → 红（文档在写不存在的缺口）。
 *       两边都是名字全集的机械比较，不做语义推断。
 *   R6  告警规则引用了缺口指标 → 该条规则内必须有 `# INERT` 注释（钉在值班真会看的地方）；
 *       引用不到缺口却留着 `# INERT` → 红。逐条判定，不是"文件里提一嘴"。
 *
 * 用法：
 *   node scripts/v2/check-metric-emission.mjs              # 扫仓，退出码非 0 即阻断
 *   node scripts/v2/check-metric-emission.mjs --dump       # 判定之外再逐名打印发射面/缺口及其出处
 *   node scripts/v2/check-metric-emission.mjs --self-test  # 用 fixtures 自证规则有判别力
 *
 * 分母（消费面点名数 / 发射面文件数 / 基线长度）总是打印："0 缺口"在分母为 0 时没有含义。
 */
import { readFileSync, readdirSync, existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');

/** 已知未发射的指标：值 = 该由谁补。补上之后请删掉那一行（R4 会盯着）。 */
const KNOWN_UNEMITTED = {
    feige_v2_ledger_imbalance_total: 'money：账本校验计数器（V2LedgerImbalance 告警 + 发布门禁在用）',
    feige_v2_ledger_entry_total: 'money',
    feige_v2_ledger_balance_negative_total: 'money',
    feige_v2_reconciliation_difference_total: 'money',
    feige_v2_compensation_case_open: 'money',
    feige_v2_payment_callback_received_total: 'money/回调（告警 + 看板在用）',
    feige_v2_payment_callback_signature_failure_total: 'money/回调（告警 + 看板在用）',
    feige_v2_payment_callback_unresolved_count: 'money/回调',
    feige_v2_tenant_mismatch_total: 'identity/租户闸门（告警 + 发布门禁在用）',
    feige_v2_http_requests_total: 'web 层请求计数（发布门禁拿它当分母）',
    feige_v2_rate_limit_rejected_total: 'web 层',
    feige_v2_quota_exceeded_total: 'platform',
    feige_v2_content_reads_total: 'content（告警在用）',
    feige_v2_content_visibility_denied_total: 'content（告警 + 看板在用）',
    feige_v2_access_policy_cache_hit_total: 'content/权限缓存',
    feige_v2_cursor_decode_failure_total: '共享游标层（告警 + 发布门禁在用）',
    feige_v2_idempotent_replay_total: 'commerce/content 幂等层',
    feige_v2_durable_job_duration_seconds: 'platform/jobs（与 job_run_history 对齐）',
    feige_v2_outbox_attempts: 'platform/event（Summary 分位数）',
    feige_v2_external_call_duration_seconds: 'infrastructure 出口',
    feige_v2_external_call_circuit_open: 'infrastructure 出口',
    feige_v2_write_frozen: 'bootstrap 写闸门（看板 panel 4 在用）',
    feige_v2_ws_online_sessions: 'social/ws（告警 + 看板在用）',
    feige_v2_ws_delivery_p99_seconds: 'social/ws（告警 + 看板在用）',
    feige_v2_ws_relay_cross_instance_total: 'social/ws',
    feige_v2_ws_delivery_dropped_total: 'social/ws',
    feige_v2_ai_usage_charged_total: 'ai',
};

/** 由中间件 / 外部 exporter 提供，不该由本仓 Java 发射的名字。 */
const EXTERNAL = /^(rabbitmq_|up$|prometheus_|process_|jvm_|http_server_|hikaricp_)/;

const walk = (dir, pred, acc = []) => {
    for (const e of readdirSync(join(dir), { withFileTypes: true })) {
        if (['target', 'node_modules', '.git', 'dist'].includes(e.name)) continue;
        const p = join(dir, e.name);
        if (e.isDirectory()) walk(p, pred, acc);
        else if (pred(p)) acc.push(p);
    }
    return acc;
};
// 读入即归一行尾：JS 里 `\r` 本身算行终止符，`^`/`$`/`.` 在 CRLF 文本上的行为与 LF 不一致。
// 仓里 index 存的是 LF，但 Windows 工作树在 core.autocrlf=true 下检出为 CRLF —— 本机（前几轮
// 所有读数都取自这里）实测 v2-alerts.yml 整份 CRLF，块标量 `expr: |` 那条正则在它上面**一处都不匹配**，
// 7 条多行告警表达式从头就没进过消费面。CI 上是 LF 才会绿，所以这类缺陷只在开发机上现形。
const read = (f) => readFileSync(f, 'utf8').replace(/\r\n?/g, '\n');
/** 两侧同一个归一口径：点号→下划线、剥掉 registry 会补的 _total。 */
const norm = (s) => s.replace(/\./g, '_').replace(/_total$/, '');

// ---------- R1 消费面 ----------
/**
 * 从一段文本里抽出"表达式位置"上的标识符。告警/看板里表达式有三种写法，少认一种
 * 就等于给那种写法开了后门：JSON 的 `"expr": "…"`、YAML 块标量 `expr: |`、YAML 单行 `expr: …`。
 * （实测本仓 v2-alerts.yml 25 条告警里 18 条用单行 `expr:`、7 条用块标量，前几版只认
 *   JSON 引号写法与块标量，且块标量那条在 CRLF 上一条都不匹配 —— 见下面 read() 的注释。）
 */
function exprIdentifiers(text) {
    const out = new Set();
    const forms = [
        /"(?:expr|query)"?\s*:\s*"([^"]{4,})"/g,
        /^[ \t]*(?:expr|query):[ \t]*\|[ \t]*\n((?:[ \t]+[^\n]*\n)+)/gm,
        /^[ \t]*(?:-\s+)?(?:expr|query):[ \t]+([^|\n>][^\n]*)$/gm,
    ];
    for (const re of forms) {
        for (const m of text.matchAll(re)) {
            for (const id of m[1].matchAll(/\b([a-z][a-z0-9_]{5,})\b/g)) out.add(id[1]);
        }
    }
    return out;
}

/**
 * 按行解析告警规则，得到**逐条**的表达式指标名（R6 用）。
 * 不按 `- alert:` 切块就没法判"这条规则引用了空白指标"，整文件求并集只能回答"有没有"。
 * 块标量按缩进收：`- alert:` 自身也是缩进行，用正则贪婪吃后续行会串到下一条规则去。
 */
function parseAlertRules(text) {
    const lines = text.split('\n');
    const rules = [];
    let cur = null;
    for (let i = 0; i < lines.length; i++) {
        const line = lines[i];
        const started = line.match(/^[ \t]*-[ \t]+alert:[ \t]+([A-Za-z0-9_.-]+)/);
        if (started) { cur = { alert: started[1], exprNames: new Set(), inert: false, from: i }; rules.push(cur); continue; }
        if (!cur) continue;
        if (/#\s*INERT\b/.test(line)) cur.inert = true;
        const key = line.match(/^([ \t]*)expr:[ \t]*(.*)$/);
        if (!key) continue;
        const indent = key[1].length;
        let body = key[2];
        if (/^[|>][-+]?[ \t]*$/.test(body)) {
            const block = [];
            while (i + 1 < lines.length && lines[i + 1].trim() !== ''
                && (lines[i + 1].match(/^[ \t]*/)[0].length > indent)) block.push(lines[++i]);
            body = block.join('\n');
        }
        for (const id of body.matchAll(/\b([a-z][a-z0-9_]{5,})\b/g)) {
            if (/^(feige_|v2_|rabbitmq_)/.test(norm(id[1]))) cur.exprNames.add(id[1]);
        }
    }
    return rules;
}

function referencedNames(repo) {
    const found = new Map();
    const add = (raw, where) => {
        const key = norm(raw);
        if (!/^(feige_|v2_|rabbitmq_)/.test(key)) return;
        if (!found.has(key)) found.set(key, new Set());
        found.get(key).add(where);
    };
    // OBSERVABILITY.md 就是指标契约本身：该文里任何反引号包住的 feige_v2_*/v2_* 名字都算被点名。
    // 只取"表格第一列"会漏——限流/配额那张表的指标名在第 3 列；散文里的账号名（feige_v2_ro 之类）
    // 不在这篇文档里，所以放宽到全文不会把容器名/DB 账号供成指标。
    const obs = join(repo, 'docs/architecture-v2/OBSERVABILITY.md');
    if (existsSync(obs)) {
        // 反引号里常连着写标签（`feige_v2_rate_limit_rejected_total{scope}`），标签部分也要一起吃掉，
        // 否则整行被当成"没点名"，缺口会漏报（实测：漏掉限流/配额两条）。
        for (const m of read(obs).matchAll(/`((?:feige_v2_|v2_)[a-z0-9_]+)(?:\{[^`]*\})?`/g)) add(m[1], 'OBSERVABILITY');
    }
    for (const [dir, label] of [[join(repo, 'docker-v2/monitoring'), '监控'], [join(repo, 'k8s-v2'), 'k8s 清单']]) {
        if (!existsSync(dir)) continue;
        // k8s-v2 也要扫：`base/service-monitor.yaml` 里的 PrometheusRule 是**切换门禁本身**
        // （V2Gate* 四条），只扫 docker-v2 等于给"k8s 形态新点一个空白指标"开了后门。
        for (const f of walk(dir, (p) => /\.(ya?ml|json)$/.test(p))) {
            const where = `${label} ${f.slice(dir.length + 1)}`;
            for (const id of exprIdentifiers(read(f))) add(id, where);
        }
    }
    const gates = join(repo, 'scripts/v2/lib/observe-gates.ps1');
    if (existsSync(gates)) {
        for (const m of read(gates).matchAll(/Query\s*=\s*'([^']+)'/g)) {
            for (const id of m[1].matchAll(/\b([a-z][a-z0-9_]{5,})\b/g)) add(id[1], '发布门禁 Query');
        }
    }
    return found;
}

// ---------- R2 发射面 ----------
// 只认"碰 Micrometer 的文件"（含 io.micrometer 引入）里的全名字面量：inline 的
// Gauge.builder("name", …) 与 static final String X = "name" 两种写法都收。
// 不放宽到"全仓任何字符串字面量"——`@ConfigurationProperties(prefix = "feige.v2.ratelimit")`
// 以及它异常消息里的 feige.v2.ratelimit.rules[].scope 会冒充指标名，把真缺口洗成"已发射"
// （这一条是被 R4 反向棘轮当场抓出来的，见台账 §29.17）。
function emittedNames(repo) {
    const names = new Set();
    const java = existsSync(join(repo, 'server-v2'))
        ? walk(join(repo, 'server-v2'), (p) => /[\\/]src[\\/]main[\\/].*\.java$/.test(p)) : [];
    let instrumented = 0;
    for (const f of java) {
        const text = read(f);
        if (!text.includes('io.micrometer')) continue;
        instrumented++;
        for (const m of text.matchAll(/"((?:feige|v2)[._](?:v2[._])?[A-Za-z0-9._]+)"/g)) {
            const key = norm(m[1]);
            if (/^(feige_v2_|v2_)/.test(key)) names.add(key);
        }
    }
    for (const f of [join(repo, 'scripts/v2/backup-v2.sh'), join(repo, 'scripts/v2/restore-drill.ps1')]) {
        if (!existsSync(f)) continue;
        // Pushgateway payload：形如 `printf 'v2_backup_last_… %s\n'` 或 `$body = ('v2_restore_… {0}')`
        for (const m of read(f).matchAll(/['"](v2_[a-z0-9_]+)(?:_total)?[\s{']/g)) names.add(norm(m[1]));
    }
    return { names, javaCount: java.length, instrumented };
}

function reconcile(repo) {
    const ref = referencedNames(repo);
    const { names: em, javaCount, instrumented } = emittedNames(repo);
    const gaps = [...ref.keys()].filter((k) => !em.has(k) && !EXTERNAL.test(k));
    const gapSet = new Set(gaps);
    const baseline = new Set(Object.keys(KNOWN_UNEMITTED).map(norm));
    return {
        ref, em, gaps, javaCount, instrumented,
        r6: ruleInertMarks(repo, gapSet),
        newGaps: gaps.filter((k) => !baseline.has(k)),
        staleBaseline: [...baseline].filter((k) => !gapSet.has(k)),
    };
}

/**
 * R6：告警规则引用了"没有发射点"的指标，就必须在那条规则里挂 `# INERT` 标记，
 * 让值班的人一眼看见"这条永远不会响"；反过来，标了 INERT 而指标其实已有发射点也红（标记会腐烂）。
 * 存在的理由：27 个缺口里 10 个被告警表达式点名，这些规则不是"暂时不响"，是**结构上不可能响**——
 * PromQL 查空白指标返回空向量，`for:` 也就永远不满。光在文档里写一张总表不够，得钉在规则旁边。
 */
function ruleInertMarks(repo, gapSet) {
    const out = { missing: [], stale: [], total: 0 };
    for (const dir of [join(repo, 'docker-v2/monitoring'), join(repo, 'k8s-v2')]) {
        if (!existsSync(dir)) continue;
        for (const f of walk(dir, (p) => /\.ya?ml$/.test(p))) {
            for (const r of parseAlertRules(read(f))) {
                out.total++;
                const blanks = [...r.exprNames].map(norm).filter((k) => gapSet.has(k));
                const who = `${f.slice(dir.length + 1)} · ${r.alert}`;
                if (blanks.length && !r.inert) out.missing.push(`${who} → ${blanks.join('、')}`);
                else if (!blanks.length && r.inert) out.stale.push(who);
            }
        }
    }
    return out;
}

/**
 * R5：基线清单与 OBSERVABILITY §7 的**逐名表**互相绑定（两边都是名字全集的机械比较）。
 * 只吃表格行：§7 的散文里也会反引号点到已发射的名字（"哪几个已有发射点、缺的只是阈值"），
 * 那不是在申报新缺口；按整节全文算会把正常叙述判成"文档写了不存在的缺口"（本轮实测踩过）。
 */
function docCoverage(obsText, baselineNames) {
    const at = obsText.indexOf('## 7.');
    // 整节缺失时"基线全都没列"，但多列出来的名字仍是 0——两个方向都要有键，否则调用方读 undefined.length
    if (at < 0) return { missing: [...new Set(baselineNames.map(norm))], extra: [], listed: [], noSection: true };
    const rest = obsText.slice(at);
    const next = rest.indexOf('\n## ', 5);
    const section = (next < 0 ? rest : rest.slice(0, next)).split('\n').filter((l) => /^\|/.test(l)).join('\n');
    const listed = new Set([...section.matchAll(/`(feige_v2_[a-z0-9_]+)`/g)].map((m) => norm(m[1])));
    const base = new Set(baselineNames.map(norm));
    return {
        missing: [...base].filter((k) => !listed.has(k)),
        extra: [...listed].filter((k) => !base.has(k)),
        listed: [...listed],
        noSection: false,
    }
}

// ---------- --self-test ----------
const FIXTURES = [
    { id: 'R1 指标契约文档里被反引号点名的名字进消费面', obs: '| `feige_v2_fixture_metric_total` | Gauge | — | 假指标 |\n',
      java: 'class T{}\n', expectGaps: ['feige_v2_fixture_metric'] },
    { id: 'R1 连着标签写的名字也要认（反引号里带 {scope}）', obs: '| 应用 | 令牌桶 | `feige_v2_fixture_metric_total{scope}` | 429 |\n',
      java: 'class T{}\n', expectGaps: ['feige_v2_fixture_metric'] },
    { id: 'R2 点号写法与 _total 归一后不算缺口', obs: '| `feige_v2_fixture_metric_total` | Gauge | — | x |\n',
      java: 'import io.micrometer.core.instrument.Counter;\nvar c = Counter.builder("feige.v2.fixture.metric");\n', expectGaps: [] },
    { id: 'R2 名字写在没碰 Micrometer 的文件里不算发射（防配置前缀冒充）',
      obs: '| `feige_v2_fixture_metric_total` | Gauge | — | x |\n',
      java: '@ConfigurationProperties(prefix = "feige.v2.fixture.metric")\n', expectGaps: ['feige_v2_fixture_metric'] },
    { id: 'R3 外部 exporter 不算缺口', obs: '| `rabbitmq_queue_messages_ready` | Gauge | — | x |\n',
      java: 'class T{}\n', expectGaps: [] },
    { id: 'R1 散文里的账号名不进消费面', obs: '容器里的复制账号叫 feige_v2_replicator，不是指标。\n',
      java: 'class T{}\n', expectGaps: [] },
    { id: 'R1 告警规则的**单行** expr 点名也要进消费面（否则新空白告警隐身）', obs: '',
      java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: increase(feige_v2_fixture_metric_total[5m]) > 0\n',
      expectGaps: ['feige_v2_fixture_metric'] },
    { id: 'R1 告警规则的块标量 expr 点名也要进消费面', obs: '',
      java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: |\n    sum(feige_v2_fixture_metric)\n    > 3\n',
      expectGaps: ['feige_v2_fixture_metric'] },
    { id: 'R1 同上但文件是 CRLF（Windows 工作树真实形态，行尾归一不生效就读不到）', obs: '',
      java: 'class T{}\n',
      alerts: '- alert: V2Fixture\r\n  expr: |\r\n    sum(feige_v2_fixture_metric)\r\n    > 3\r\n',
      expectGaps: ['feige_v2_fixture_metric'] },
    { id: 'R1 单行 expr + CRLF', obs: '',
      java: 'class T{}\n',
      alerts: '- alert: V2Fixture\r\n  expr: rate(feige_v2_fixture_metric_total[5m]) > 1\r\n',
      expectGaps: ['feige_v2_fixture_metric'] },
    { id: 'R1 告警点名的名字确有发射点 → 不算缺口（防放宽后误报）', obs: '',
      java: 'import io.micrometer.core.instrument.Gauge;\nGauge.builder("feige.v2.fixture.metric", o, f);\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      expectGaps: [] },
    { id: 'R6 空白指标被告警点名却没标 # INERT → 报缺', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2Blank\n  expr: feige_v2_fixture_metric > 0\n',
      expectGaps: ['feige_v2_fixture_metric'], expectInertMissing: 1, expectInertStale: 0 },
    { id: 'R6 同一条按规范标了 # INERT（块标量写法）→ 双向都绿', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2Blank\n  # INERT：feige_v2_fixture_metric 无发射点\n  expr: |\n    feige_v2_fixture_metric\n    > 0\n',
      expectGaps: ['feige_v2_fixture_metric'], expectInertMissing: 0, expectInertStale: 0 },
    { id: 'R6 标了 # INERT 但指标其实已有发射点 → 反向红（标记会腐烂）', obs: '',
      java: 'import io.micrometer.core.instrument.Gauge;\nGauge.builder("feige.v2.fixture.metric", o, f);\n',
      alerts: '- alert: V2Live\n  # INERT：这条早就不该留着\n  expr: feige_v2_fixture_metric > 0\n',
      expectGaps: [], expectInertMissing: 0, expectInertStale: 1 },
    { id: 'R6 逐条判定：一条规则的标记串不到下一条的账', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2BlankA\n  # INERT：只有 A 标了\n  expr: feige_v2_fixture_metric > 0\n'
          + '- alert: V2BlankB\n  expr: rate(feige_v2_fixture_other_total[5m]) > 1\n',
      expectGaps: ['feige_v2_fixture_metric', 'feige_v2_fixture_other'], expectInertMissing: 1, expectInertStale: 0 },
];

function scratchRepo(fx) {
    // 写在系统临时目录，绝不落在被扫描的仓里（否则会污染自己的分母，也会被 assert-v2-only 当文件扫）
    const base = join(tmpdir(), 'metric-gate-selftest');
    mkdirSync(join(base, 'docs/architecture-v2'), { recursive: true });
    mkdirSync(join(base, 'server-v2/feige-x/src/main/java'), { recursive: true });
    mkdirSync(join(base, 'docker-v2/monitoring/rules'), { recursive: true });
    writeFileSync(join(base, 'docs/architecture-v2/OBSERVABILITY.md'), fx.obs);
    writeFileSync(join(base, 'server-v2/feige-x/src/main/java/Fixture.java'), fx.java);
    writeFileSync(join(base, 'docker-v2/monitoring/rules/alerts.yml'), fx.alerts || 'groups: []\n');
    return base;
}

function selfTest() {
    let failed = 0;
    for (const fx of FIXTURES) {
        const r = reconcile(scratchRepo(fx));
        const gaps = r.gaps.sort();
        const ok = JSON.stringify(gaps) === JSON.stringify([...fx.expectGaps].sort());
        console.log(`${ok ? '✓' : '✗'} ${fx.id}  读到缺口 ${JSON.stringify(gaps)}（期望 ${JSON.stringify(fx.expectGaps)}）`);
        if (!ok) failed++;
        if (fx.expectInertMissing !== undefined) {
            const got = { missing: r.r6.missing.length, stale: r.r6.stale.length };
            const want = { missing: fx.expectInertMissing, stale: fx.expectInertStale };
            const ok6 = got.missing === want.missing && got.stale === want.stale;
            if (!ok6) failed++;
            console.log(`  ${ok6 ? '✓' : '✗'} R6 逐条判定 ${JSON.stringify(got)}（期望 ${JSON.stringify(want)}）`
                + (ok6 ? '' : ` ${JSON.stringify(r.r6)}`));
        }
        if (fx.java.includes('feige.v2.fixture.metric')) {
            // 判别力自证：把发射名改掉，缺口必须出现，否则这条规则是空转的绿
            const broken = scratchRepo({ ...fx, java: fx.java.replaceAll('fixture.metric', 'renamed.metric') });
            const again = reconcile(broken).gaps;
            const bites = again.length > 0;
            console.log(`  ${bites ? '✓' : '✗'} 变异（改发射名）后缺口应出现：${JSON.stringify(again)}`);
            if (!bites) failed++;
        }
    }
    if (failed) {
        console.error(`--self-test 失败 ${failed} 项：门禁自己不可信，拒绝用于判定`);
        process.exit(1);
    }
    // R5 的四个形状：全列 → 绿；漏一条 → missing；多一条 → extra；整节缺失 → 全量报缺且无 extra
    const five = ['feige_v2_a_total', 'feige_v2_b_total', 'feige_v2_c_total', 'feige_v2_d_total', 'feige_v2_e_total'];
    const listed = (names) => `## 7. 实现待补\n\n| x | ${names.map((n) => '`' + n + '`').join('、')} | y | z |\n\n## 8. 下一节\n`;
    const cases = [
        { id: 'R5 文档逐名列全 → 无缺漏', doc: listed(five), base: five, expectMissing: [], expectExtra: [] },
        { id: 'R5 文档少列一条（基线里有）', doc: listed(five.slice(1)), base: five, expectMissing: ['feige_v2_a'], expectExtra: [] },
        { id: 'R5 文档多列一条（基线里没有）', doc: listed(five.concat('feige_v2_ghost_total')), base: five, expectMissing: [], expectExtra: ['feige_v2_ghost'] },
        { id: 'R5 整节缺失 → 全量报缺', doc: '## 6. 别的\n', base: five, expectMissing: five.map(norm).sort(), expectExtra: [] },
        { id: 'R5 §7 散文里反引号点到的名字不算申报缺口（只吃表格行）',
          doc: `## 7. x\n\n| a | ${'`feige_v2_a_total`'} | b |\n\n散文提到 \`feige_v2_ghost_total\` 只是叙述。\n\n## 8. y\n`,
          base: ['feige_v2_a_total'], expectMissing: [], expectExtra: [] },
    ];
    for (const c of cases) {
        const r5 = docCoverage(c.doc, c.base);
        const got = { missing: [...r5.missing].sort(), extra: [...r5.extra].sort() };
        const want = { missing: [...c.expectMissing].sort(), extra: [...c.expectExtra].sort() };
        const ok = JSON.stringify(got) === JSON.stringify(want);
        if (!ok) failed++;
        console.log(`${ok ? '✓' : '✗'} ${c.id}  ${JSON.stringify(got)}（期望 ${JSON.stringify(want)}）`);
    }
    if (failed) {
        console.error(`--self-test 失败 ${failed} 项：门禁自己不可信，拒绝用于判定`);
        process.exit(1);
    }
    console.log('--self-test 通过（R1–R6 各有承重样本）');
}

if (process.argv.includes('--self-test')) {
    selfTest();
} else {
    const r = reconcile(REPO);
    console.log(`消费面点名 ${r.ref.size} 个 · 发射面 ${r.em.size} 个名字（${r.javaCount} 个 src/main java 里有 ${r.instrumented} 个碰 Micrometer）`
        + ` · 基线登记 ${Object.keys(KNOWN_UNEMITTED).length} 个已知缺口 · 现读缺口 ${r.gaps.length} 个`);
    if (r.ref.size === 0) { console.error('分母为 0：消费面一个名字都没读到，判定无效'); process.exit(1); }
    if (process.argv.includes('--dump')) {
        // 逐名打印三个集合，谁接手补发射点时不必先读脚本源码
        console.log(`— 已发射（${[...r.em].filter((k) => r.ref.has(k)).length} 个被消费面点名）：`);
        for (const k of [...r.em].sort()) console.log(`  ${k}${r.ref.has(k) ? '' : '  （发射了但没人查）'}`);
        console.log(`— 缺口（${r.gaps.length} 个，← 点名处）：`);
        for (const k of [...r.gaps].sort()) console.log(`  ${k}  ← ${[...r.ref.get(k)].join('; ')}`);
    }
    for (const k of r.newGaps) console.error(`R4 清单外的新缺口：${k}  ← ${[...r.ref.get(k)].join(', ')}`);
    for (const k of r.staleBaseline) console.error(`R4 基线已过期（该名字现在没有"缺口"这个事实支撑，请核对是否补了发射点或名字写错）：${k}`);
    const r5 = docCoverage(read(join(REPO, 'docs/architecture-v2/OBSERVABILITY.md')), Object.keys(KNOWN_UNEMITTED));
    if (r5.noSection) console.error('R5 OBSERVABILITY.md 里没有 §7 这一节，缺口清单无处可查');
    for (const k of r5.missing) console.error(`R5 基线里有、文档 §7 没列：${k}`);
    for (const k of r5.extra) console.error(`R5 文档 §7 列了、基线里没有：${k}`);
    for (const k of r.r6.missing) console.error(`R6 规则引用了无发射点的指标却没有 # INERT 标记：${k}`);
    for (const k of r.r6.stale) console.error(`R6 标了 # INERT 但它引用的指标都已有发射点，请把标记删掉：${k}`);
    if (r.newGaps.length || r.staleBaseline.length || r5.missing.length || r5.extra.length || r5.noSection
        || r.r6.missing.length || r.r6.stale.length) {
        console.error('指标发射面对账失败。要么补发射点，要么在 KNOWN_UNEMITTED 里登记 owner（新缺口）。');
        process.exit(1);
    }
    console.log(`通过：缺口与基线逐名一致（${r.gaps.length} 个），告警/看板/发布门禁没有清单外的空白指标`
        + `；${r.r6.total} 条告警规则逐条核过，引用缺口的都已标 # INERT`);
}
