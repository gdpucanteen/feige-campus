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
 *   R7  Grafana 看板里每条查询引用的 `datasource.uid`，必须在 provisioning 里被**显式写成 uid**。
 *       实测 11.3.0：文件供给的数据源不写 uid 时 Grafana 随机生成一个，看板写死"数据源名"
 *       就会让全部 9 个面板 15 条查询报 "Data source not found"（切换窗口看的就是这块屏）。
 *       只判定字面量 uid；变量引用（`${ds}`）不判定也不静默跳过，单独列出来给人看。
 *   R8  监控栈两份文件互绑：`prometheus.yml` 的抓取目标主机名/端口、`rule_files` 的 glob 目录，
 *       以及 Grafana provider 的 `options.path`、数据源 `url`，都要在 `docker-v2/docker-compose.yml`
 *       里真有对应服务 / 暴露端口 / 挂载点。立项是本轮真容器负对照：glob 指到没挂载的目录时
 *       Prometheus 装载 **0 条规则**却仍答 `/-/ready` "Server is Ready."（详见 monitoringWiring 注释）。
 *   R9  看板面板引用了空白指标 → 该面板的 `description` 必须挂 INERT 且**逐个点名**这些指标。
 *       面板长年 No data 与"这一刻刚好没数据"在 UI 上是同一个样子，而 R6 的标记只到告警列表为止。
 *   R10 发布门禁表（`lib/observe-gates.ps1` 每行的 Metric/Max）挡的那个数，必须与告警规则里
 *       同一指标用的数一致。漂移的形状很具体：门禁 0.02、告警 0.05 ⇒ 窗口放行但要烂到 5% 才有人被喊；
 *       反向则是告警一直在响而门禁说自己没问题。这一对能按指标名机械配对（k8s↔docker 那两份不能，见 §29.19）。
 *   R11 处置表（OBSERVABILITY §4）与规则文件双向点名：表里不许点不存在的告警（红）；
 *       规则有而表里没行的，逐条打印出来（k8s 的 V2Gate* 共用已有行是合理的，所以只提示不判红）。
 *   R12 反向指针：每条告警规则必须带一个**走得通**的 runbook 指针——路径存在、锚点解析得到、
 *       落点那一节点名了这条告警。实测立项：全仓仅有的那 1 条指针指向 `#41-资金类`，而文档里
 *       从来没有这个标题；promtool / Prometheus / Alertmanager 都把注解当字符串搬，没人检查落点。
 *   R13 `docker-v2/monitoring/alertmanager.yml` 的语义核对：`receiver:` 引用的接收器必须声明过、
 *       匹配器里点名的 `alertname` 必须是真存在的告警、`severity` 值必须是规则里用过的（三档红）；
 *       webhook 主机必须是 compose 中声明的服务（未知主机只打印提示，便于 fixture 覆盖外部出口）。
 *       Alertmanager 只校语法不校语义，
 *       写错一个名字那条抑制永远不会触发而日志一行都不会有。
 *   R14 切换窗口同一个数抄了五处：规则表达式、`lib/observe-gates.ps1`（R10 钉这两处）、
 *       OBSERVABILITY §5 的读数单、看板面板的阈值档、面板标题里那句比较号。这一条钉后三处：§5 点名的
 *       指标必须有面板、面板档位数字集合要与 §5 逐字相等（双向）、§5 的红档要与引用同一指标的规则常数
 *       一致（没有任何规则引用该指标时只提示——空白指标的发射面是 R4 的事）、标题里的数要在其余抄本里
 *       找得到出处。§5 的分母来自文档遍历，所以它自己也在这条的判定面里（unparsed / unshaped 两发）。
 *
 * 用法：
 *   node scripts/v2/check-metric-emission.mjs              # 扫仓，退出码非 0 即阻断
 *   node scripts/v2/check-metric-emission.mjs --dump       # 判定之外再逐名打印发射面/缺口及其出处
 *   node scripts/v2/check-metric-emission.mjs --self-test  # 用 fixtures 自证规则有判别力
 *
 * 分母（消费面点名数 / 发射面文件数 / 基线长度）总是打印："0 缺口"在分母为 0 时没有含义。
 */
import { readFileSync, readdirSync, existsSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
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
    feige_v2_ws_online_sessions: 'social/ws（告警 + 看板在用）',
    feige_v2_ws_delivery_p99_seconds: 'social/ws（告警 + 看板在用）',
    feige_v2_ws_relay_cross_instance_total: 'social/ws',
    feige_v2_ws_delivery_dropped_total: 'social/ws',
    feige_v2_ai_usage_charged_total: 'ai',
};

// External/script-owned names are explicitly tracked, but are not Java/Micrometer emissions.
Object.assign(KNOWN_UNEMITTED, {
    v2_backup_size_bytes: 'backup script capacity fact; no alert/dashboard consumer',
    v2_login_limit: 'nginx edge limit zone; observed by nginx/exporter',
    v2_sms_limit: 'nginx edge limit zone; observed by nginx/exporter',
    v2_pay_limit: 'nginx edge limit zone; observed by nginx/exporter',
    v2_cb_limit: 'nginx edge limit zone; observed by nginx/exporter',
    v2_admin_limit: 'nginx edge limit zone; observed by nginx/exporter',
    v2_api_limit: 'nginx edge limit zone; observed by nginx/exporter',
});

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
/**
 * 指标名 token：面板表达式与面板 description 必须用**同一个**识别式，否则"点不到名"是正则不一致而不是事实。
 * 每次现取新对象：带 /g 的正则被复用时 lastIndex 会残留，`.test()` 在两次调用之间能给出不同答案。
 */
const metricToken = () => /\b(?:feige_v2|v2)_[a-z0-9_]+\b/g;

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
        const sv = line.match(/^[ \t]*severity:[ \t]*(\S+)[ \t]*$/);
        if (sv && !cur.severity) cur.severity = sv[1].replace(/^['"]|['"]$/g, '');
        // runbook 指针放 labels 还是 annotations 都收（社区惯例是 annotations.runbook_url，
        // 但本仓已有一条放在 labels 里的历史形状，判据不该逼人来迁就我）
        const rb = line.match(/^[ \t]*(?:runbook|runbook_url):[ \t]*(.*)$/);
        if (rb) {
            let v = rb[1].trim().replace(/(?:^|\s)#.*$/, '').trim();
            v = v.replace(/^['"]|['"]$/g, '').trim();
            if (v) cur.runbook = v;
        }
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
        cur.expr = (cur.expr || '') + ' ' + body;
        for (const id of body.matchAll(/\b([a-z][a-z0-9_]{5,})\b/g)) {
            if (/^(feige_|v2_|rabbitmq_)/.test(norm(id[1]))) cur.exprNames.add(id[1]);
        }
    }
    // 比较式里的常数：R10 用它对账"发布门禁挡的那个数"和"告警喊人的数"是不是同一个
    for (const r of rules) {
        r.nums = [...(r.expr || '').matchAll(/([<>]=?|=~?)\s*([0-9]+(?:\.[0-9]+)?)/g)].map((m) => ({ op: m[1], val: Number(m[2]) }));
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
    // A Micrometer Timer exposes _sum/_count as derived series of its base name.
    const hasEmission = (metric) => em.has(metric)
        || (/_sum$|_count$/.test(metric) && em.has(metric.replace(/_(sum|count)$/, '')));
    const gaps = [...ref.keys()].filter((k) => !hasEmission(k) && !EXTERNAL.test(k));
    const gapSet = new Set(gaps);
    const baseline = new Set(Object.keys(KNOWN_UNEMITTED).map(norm).filter((k) => !hasEmission(k)));
    return {
        ref, em, gaps, javaCount, instrumented,
        r6: ruleInertMarks(repo, gapSet),
        r7: datasourceBinding(repo),
        r8: monitoringWiring(repo),
        r9: panelInertMarks(repo, gapSet),
        r10: gateThresholdAgreement(repo),
        r11: runbookTableBinding(repo),
        r12: runbookPointers(repo),
        r13: alertmanagerRouting(repo),
        r14: dashboardStepBinding(repo),
        newGaps: gaps.filter((k) => !baseline.has(k)),
        staleBaseline: [...baseline].filter((k) => !gapSet.has(k)),
    };
}

/**
 * R8：监控栈的两份文件必须互相指得通——`prometheus.yml` 里的每个主机名、每条 `rule_files` 路径，
 * 和 Grafana provider 的 `options.path`、数据源 `url`，都要在 `docker-v2/docker-compose.yml`
 * 里真有对应的服务 / 暴露端口 / 挂载点。
 * 立项依据是这一轮的真容器负对照：把 `rule_files` 的 glob 指到一个没挂载的目录，
 * Prometheus 返回 `{"groups":[]}`（0 条规则）却仍然 `/-/ready` = "Server is Ready."、`/-/healthy` = Healthy。
 * 也就是说"整个告警面静默为空"是健康检查看不见的，而切换窗口只看健康状态就会以为一切正常。
 * 同类形状：provider 的 path 与 compose 挂载目标不一致 ⇒ 看板文件夹直接空；抓取目标写成
 * 一个不存在的服务名 ⇒ 该 job 连 activeTarget 都不产生（本轮实测 `backend` 无 DNS 记录时
 * `feige-v2-backend` 从 /api/v1/targets 里彻底消失，只有 5 个 job 报出来）。
 */
function monitoringWiring(repo) {
    const out = {
        targets: [], badHost: [], badPort: [], ruleGlobs: [], ruleProblems: [],
        dashPaths: [], dashProblems: [], dsUrls: [], dsProblems: [], denominator: [], serviceCount: 0,
    };
    const composeFile = join(repo, 'docker-v2/docker-compose.yml');
    const promFile = join(repo, 'docker-v2/monitoring/prometheus.yml');
    if (!existsSync(composeFile) || !existsSync(promFile)) {
        out.denominator.push('docker-v2/docker-compose.yml 或 monitoring/prometheus.yml 不存在，R8 无从核对');
        return out;
    }
    const services = parseComposeServices(read(composeFile));
    out.serviceCount = services.size;
    // compose 解析不出服务时，逐条目标都会红成噪音——先只报"量具读不到东西"这一条
    if (!services.size) { out.denominator.push('docker-compose.yml 里一个服务都没解析出来，R8 判定无效'); return out; }
    const exposedPorts = (svc) => {
        const p = services.get(svc);
        return p ? new Set([...p.expose, ...p.containerPorts]) : new Set();
    };
    /** 挂载表：target（容器内路径）→ 仓内源目录（相对 docker-v2/）。 */
    const mountsOf = (svc) => {
        const p = services.get(svc);
        return p ? new Map(p.mounts.map((m) => [m.target, m.source])) : new Map();
    };
    const checkHost = (where, hostport) => {
        const [host, port] = splitTarget(hostport);
        out.targets.push(`${where} → ${hostport}`);
        if (!host || host === 'localhost' || host === '127.0.0.1') return;   // 自抓
        if (!services.has(host)) { out.badHost.push(`${where} 的目标 ${hostport}：compose 里没有服务 ${host}`); return; }
        if (port && !exposedPorts(host).has(port)) {
            out.badPort.push(`${where} 的目标 ${hostport}：服务 ${host} 没有 expose/ports 这个端口（实际是 ${[...exposedPorts(host)].join('、') || '无'}）`);
        }
    };
    // prometheus.yml：scrape_configs 的 static / dns_sd 目标 + alerting 的 alertmanager 目标
    const prom = read(promFile);
    for (const m of prom.matchAll(/^[ \t]*(?:-\s+)?(?:targets|names):[ \t]*\[([^\]]*)\]/gm)) {
        const before = prom.slice(0, m.index);
        const jobList = before.match(/job_name:[ \t]*(\S+)/g);
        const where = (jobList && jobList[jobList.length - 1].replace(/.*job_name:[ \t]*/, '')) || 'alerting';
        for (const item of m[1].split(',')) {
            const v = item.trim().replace(/^["']|["']$/g, '');
            if (v) checkHost(where, v);
        }
    }
    if (!out.targets.length) out.denominator.push('prometheus.yml 里一条 targets/names 都没读到（只认 `targets: ["h:p"]` 这种行内写法），R8 判定无效');
    // rule_files：glob 的目录必须是 prometheus 服务的某个挂载目标，且源目录里真有匹配的文件
    for (const m of prom.matchAll(/^[ \t]*-[ \t]*(\/\S+\.(?:ya?ml))\b[ \t]*$/gm)) {
        const glob = m[1], dir = glob.slice(0, glob.lastIndexOf('/')), ext = glob.slice(glob.lastIndexOf('.'));
        out.ruleGlobs.push(glob);
        const src = mountsOf('prometheus').get(dir);
        if (!src) { out.ruleProblems.push(`rule_files ${glob} 的目录 ${dir} 不是 prometheus 服务的挂载目标 ⇒ 规则一条都不会装载`); continue; }
        const abs = join(repo, 'docker-v2', src.replace(/^\.\//, ''));
        // 空文件是"装载了但一条规则都没有"，所以按非空计数，而不是按文件存在计数
        const n = existsSync(abs) ? walk(abs, (p) => p.endsWith(ext)).filter((p) => read(p).trim()).length : 0;
        if (!n) out.ruleProblems.push(`rule_files ${glob}：挂载源 ${src} 里没有非空的 ${ext} 文件（装载到的是 0 条规则）`);
    }
    if (!out.ruleGlobs.length) out.denominator.push('prometheus.yml 里没有 rule_files 条目 ⇒ 装载的规则必为 0 条');
    // Grafana：provider 的 options.path 必须真挂上，且目录里有看板 JSON；数据源 url 的主机必须是服务
    const provDir = join(repo, 'docker-v2/monitoring/grafana/provisioning');
    if (existsSync(provDir)) {
        for (const f of walk(provDir, (p) => /\.ya?ml$/.test(p))) {
            const text = read(f);
            for (const m of text.matchAll(/^[ \t]+path:[ \t]*(\/\S+)[ \t]*$/gm)) {
                out.dashPaths.push(m[1]);
                const src = mountsOf('grafana').get(m[1]);
                if (!src) { out.dashProblems.push(`provider ${f.slice(provDir.length + 1).replace(/\\/g, '/')} 的 path ${m[1]} 不是 grafana 服务的挂载目标 ⇒ 看板文件夹为空`); continue; }
                const abs = join(repo, 'docker-v2', src.replace(/^\.\//, ''));
                if (!existsSync(abs) || !walk(abs, (p) => /\.json$/.test(p)).filter((p) => read(p).trim()).length) {
                    out.dashProblems.push(`provider path ${m[1]} 挂的是 ${src}，但该目录里没有看板 JSON ⇒ 看板文件夹为空`);
                }
            }
            for (const m of text.matchAll(/^[ \t]+url:[ \t]*https?:\/\/([^/:]+)(?::([0-9]+))?/gm)) {
                out.dsUrls.push(`${m[1]}${m[2] ? ':' + m[2] : ''}`);
                if (m[1] === 'localhost' || m[1] === '127.0.0.1') continue;
                if (!services.has(m[1])) { out.dsProblems.push(`Grafana 数据源 url 的主机 ${m[1]} 不是 compose 里的服务`); continue; }
                if (m[2] && !exposedPorts(m[1]).has(m[2])) out.dsProblems.push(`Grafana 数据源 url ${m[1]}:${m[2]}：服务 ${m[1]} 没暴露该端口`);
            }
        }
    }
    return out;
}

/** `host:port` / `host` 拆开；端口保留字符串，便于与 compose 的 expose 原文比对。 */
function splitTarget(s) {
    const at = s.lastIndexOf(':');
    return at < 0 ? [s, ''] : [s.slice(0, at), s.slice(at + 1)];
}

/**
 * 只解析 R8 需要的三张表：服务名、expose/ports 的容器端口、bind 挂载的 source→target。
 * 不引 YAML 依赖（本门禁其余部分同样是行级解析），因此也只会按"compose 里这三样怎么写"来读。
 */
function parseComposeServices(text) {
    const services = new Map();
    let top = null, svc = null, key = null;
    for (const raw of text.split('\n')) {
        if (!raw.trim() || /^\s*#/.test(raw)) continue;
        const topLevel = raw.match(/^([A-Za-z0-9_.-]+):/);
        if (topLevel) { top = topLevel[1]; svc = null; key = null; continue; }
        if (top !== 'services') continue;
        const svcName = raw.match(/^  ([A-Za-z0-9_.-]+):[ \t]*$/);
        if (svcName) { svc = { expose: new Set(), containerPorts: new Set(), mounts: [] }; services.set(svcName[1], svc); key = null; continue; }
        if (!svc) continue;
        const k = raw.match(/^    ([A-Za-z0-9_.-]+):[ \t]*(.*)$/);
        if (k) { key = k[1]; continue; }
        const item = raw.match(/^      -[ \t]*(.+?)[ \t]*$/);
        if (!item || !key) continue;
        // 行内注释要剥掉：仓里真写着 `- "15692"   # prometheus 插件端点（见 enabled_plugins）`，
        // 不剥就会把端口比成 "15692\"   # prometheus…" 而报假红（第一版就是这么红的）。
        const v = item[1].replace(/(?:^|\s)#.*$/, '').trim().replace(/^["']|["']$/g, '');
        if (key === 'expose') svc.expose.add(v.split('/')[0]);
        else if (key === 'ports') {
            const parts = v.split(':');
            svc.containerPorts.add(parts[parts.length - 1].split('/')[0]);
            if (parts.length === 1) svc.expose.add(parts[0].split('/')[0]);
        } else if (key === 'volumes' && v.startsWith('./')) {
            const [src, target] = v.split(':');
            if (target) svc.mounts.push({ source: src, target });
        }
    }
    return services;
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
 * R9：看板面板引用了空白指标 → 该面板的 `description` 必须挂 INERT 且**逐个点名**这些指标。
 * 与 R6 同源但落点不同：告警列表里"这条永不触发"写在规则旁边，值班翻得到；看板上翻不到——
 * 面板只会长年 No data，而"No data"和"这一刻刚好没数据 / 查询超时"在 UI 上是同一个样子。
 * 本轮实测：9 个面板 15 条查询里有 5 个面板引用了 9 个空白指标，原先没有一个面板有 description。
 * 逐名核对而不是"面板级挂个牌子"：一个面板三条查询各引用不同空白指标时，只写一条等于漏了两条。
 */
function panelInertMarks(repo, gapSet) {
    const out = { missing: [], stale: [], panels: 0, blankPanels: 0 };
    const dashDir = join(repo, 'docker-v2/monitoring/grafana/dashboards');
    if (!existsSync(dashDir)) return out;
    for (const f of walk(dashDir, (p) => /\.json$/.test(p))) {
        let d;
        try { d = JSON.parse(read(f)); } catch { continue; }   // 语法错由 R7 的 broken 报，这里不重复报
        const rel = f.slice(dashDir.length + 1).replace(/\\/g, '/');
        const panels = (d.panels || []).flatMap((p) => (p.panels ? [p, ...p.panels] : [p]));
        for (const p of panels) {
            if (!(p.targets || []).length) continue;
            out.panels++;
            const names = [...(p.targets || []).map((t) => t.expr || '').join(' ')
                .matchAll(metricToken())].map((m) => norm(m[0]));
            const blanks = [...new Set(names.filter((k) => gapSet.has(k)))];
            const desc = p.description || '';
            const named = new Set([...desc.matchAll(metricToken())].map((m) => norm(m[0])));
            const who = `${rel} · ${p.title || p.id}`;
            if (!blanks.length) {
                if (/INERT/.test(desc) && named.size) {
                    out.stale.push(`${who}：标了 INERT 但它引用的指标都已有发射点（${[...named].join('、')}）`);
                }
                continue;
            }
            out.blankPanels++;
            const uncovered = blanks.filter((k) => !named.has(k));
            if (!/INERT/.test(desc)) out.missing.push(`${who}：引用 ${blanks.length} 个空白指标却没有 INERT 说明（${blanks.join('、')}）`);
            else if (uncovered.length) out.missing.push(`${who}：description 没点到 ${uncovered.join('、')}`);
            const ghost = [...named].filter((k) => !blanks.includes(k));
            if (ghost.length) out.stale.push(`${who}：description 点了 ${ghost.join('、')}，但它不是本面板的空白指标（补了发射点或写错名）`);
        }
    }
    return out;
}

/**
 * R10：发布门禁挡的那个数，必须就是告警喊人的那个数。
 * `scripts/v2/lib/observe-gates.ps1` 的门禁表每行都显式写着 `Metric = …` 与 `Max = …`，
 * 所以这一对是**能机械配**的（k8s ↔ docker 那两份规则名对不上，只能一次性人工核对，见台账 §29.19）。
 * 漂移的后果很具体：门禁 Max=0.02、告警 >0.05 ⇒ 切换窗口放行，但线上要烂到 5% 才有人被叫醒；
 * 反过来告警更严 ⇒ 明明一直在响，门禁却说自己没问题。
 * 只比"该指标确实出现在某条告警表达式里"的那些行；`absent()` 这类没有比较常数的规则跳过。
 */
function gateThresholdAgreement(repo) {
    const out = { rows: [], mismatch: [], uncovered: [], noGateRule: [], noRows: false };
    const gatesFile = join(repo, 'scripts/v2/lib/observe-gates.ps1');
    if (!existsSync(gatesFile)) { out.noRows = true; return out; }
    const text = read(gatesFile);
    const rows = [...text.matchAll(/Metric\s*=\s*'([^']+)'[\s\S]{0,400}?\bMax\s*=\s*([0-9.]+)/g)]
        .map((m) => ({ metric: norm(m[1]), max: Number(m[2]) }));
    if (!rows.length) { out.noRows = true; return out; }   // 形状变了就读不到，主判定按分母为 0 处理
    const alerts = [];
    for (const dir of [join(repo, 'docker-v2/monitoring'), join(repo, 'k8s-v2')]) {
        if (!existsSync(dir)) continue;
        for (const f of walk(dir, (p) => /\.ya?ml$/.test(p))) {
            for (const r of parseAlertRules(read(f))) {
                alerts.push({ ...r, where: f.slice(dir.length + 1).replace(/\\/g, '/') });
            }
        }
    }
    for (const row of rows) {
        out.rows.push(row);
        const rel = alerts.filter((r) => r.exprNames.has(row.metric) || r.exprNames.has(row.metric + '_total'));
        if (!rel.length) { out.uncovered.push(`${row.metric}（门禁 Max=${row.max}）没有任何告警规则引用它`); continue; }
        const withNum = rel.filter((r) => (r.nums || []).length);
        if (!withNum.length) { out.noGateRule.push(`${row.metric}：引用它的规则全是比较不了的形状（absent() 等），无法核对 Max=${row.max}`); continue; }
        const hit = withNum.filter((r) => r.nums.some((n) => n.val === row.max));
        if (!hit.length) {
            out.mismatch.push(`${row.metric}：门禁 Max=${row.max}，但告警侧用的数是 ${withNum.map((r) => `${r.where}·${r.alert}(${r.nums.map((n) => n.op + n.val).join('/')})`).join('、')} —— 挡发布和喊人的不是同一个口径`);
        }
    }
    return out;
}

/**
 * R14：切换窗口的**第四个数**——看板颜色档 ↔ OBSERVABILITY §5 那句读数单 ↔ 告警规则常数。
 * 为什么需要：§5 自己写着"顶部四个面板就是切换门禁的读数"，而它把阈值写成散文
 * （"（>100 黄、>500 红）"），面板里写成 `thresholds.steps`。也就是说同一个数一共抄了四处：
 * 规则、`lib/observe-gates.ps1`（R10 钉这两处）、§5、看板档位。**后面这两处此前没有任何东西在看。**
 * 漂移的后果落在窗口里盯屏的人身上：看板还是绿的，但线上已经在响；或者反过来，看板早就红了
 * 却没人被叫起来（R10 管不到这一格，它比的是发布门禁那 6 行）。
 * 现读四处一致（100/500、300、1、1），所以这条不是"补一个已经坏了的东西"，是把已成立的关系钉住。
 * 判据分六种，五种红一种提示：
 *   missingPanel —— §5 点名的指标在看板上根本没有面板（值班照着读数单找不到那一格屏）；
 *   stepDrift —— 面板档位数字集合与 §5 该条声明的数字集合不逐字相等（多一档、少一档、改一档都算）；
 *   undocumented —— 面板配了档位但 §5 没有这条指标（含 §5 整节不见了：这时任何档位都没有出处）；
 *   redNotPaged —— §5 的红档在**引用同一指标**的规则常数里找不到（既不是同一个数、也不是 `> n` 的下一档）；
 *   unshaped —— 一条读数写在"编号列表行"之外（表格行、`-` 项目符号、散文）。它照样参与上面几项比较，
 *     所以四项全绿、门禁却打印出一个自相矛盾的 `4/0`——分母数不到这条，读数的增减就再也不会让门禁变红。
 *     本仓 committed HEAD 在整节换成 `-` 列表 / 表格时**静默 exit 0**，A/B 实测见证据 §16；
 *   noRedRule（提示）—— 该指标没有任何规则引用（`feige_v2_write_frozen` 这类空白指标本就无规则，
 *     发射面由 R4 钉，这里不能判红）。
 * 只吃形状对的 §5 条目（反引号点名指标 + 括号里"数字黄/红/橙"或"数字=含义"），且要求这条读数落在
 * 编号列表行上；形状不符的由 unparsed（编号行里读不出数字）与 unshaped（读数在编号行外）两发兜住，
 * 分母（编号行数 / 读进来的条目数 / 有档位的面板数）每次打印出来，避免"读到了 0 条"长得像"全都对上了"。
 */
function dashboardStepBinding(repo) {
    const out = { items: 0, steppedPanels: 0, docMetrics: [], missingPanel: [], stepDrift: [],
        undocumented: [], redNotPaged: [], noRedRule: [], titleDrift: [], listItems: 0, unparsed: [], unshaped: [] };
    const obsPath = join(repo, 'docs/architecture-v2/OBSERVABILITY.md');
    const obs = existsSync(obsPath) ? read(obsPath) : '';
    const at = obs.indexOf('## 5.');
    let section = '';
    if (at >= 0) {
        const rest = obs.slice(at);
        const nx = rest.indexOf('\n## ', 5);
        section = nx < 0 ? rest : rest.slice(0, nx);
    }
    /** §5 一条里声明的数字，带颜色角色（红/黄/橙）与"=含义"那种无颜色的。 */
    const declaredOf = (text) => {
        const list = [];
        for (const m of text.matchAll(/([0-9]+(?:\.[0-9]+)?)[ \t]*(?:黄|红|橙)/g)) {
            list.push({ val: Number(m[1]), color: (m[0].match(/[黄红橙]/) || [])[0] });
        }
        for (const m of text.matchAll(/([0-9]+(?:\.[0-9]+)?)[ \t]*[=＝]/g)) list.push({ val: Number(m[1]), color: null });
        return list;
    };
    const items = [];
    let listSeen = 0;                     // §5 里"编号读数条目"有几行（分母来自文档，所以它自己也要被钉住）
    const unshapedSeen = [];              // 读进了、但整行不在编号列表上的读数（分母数不到它们）
    for (const line of section.split('\n')) {
        const isListItem = /^[ \t]*[0-9]+[.)][ \t]/.test(line);
        if (isListItem) listSeen++;
        const names = [...line.matchAll(metricToken())].map((m) => norm(m[0]));
        if (!names.length) continue;
        const declared = declaredOf(line);
        if (!declared.length) {
            // "顺带提到一个指标名"与"一条读数写成了读不进去的形状"是两回事：前者跳过，后者必须红。
            // 分母靠文档遍历时，最坏的失效方式不是报错，是**静默少算一条**还打印出一个看着没错的数。
            if (isListItem) {
                out.unparsed.push(`§5 有 ${listSeen} 条编号读数，这一条读不出任何档位数字：`
                    + `"${line.trim().replace(/^([0-9]+[.)][ \t]*)/, '')}"`
                    + `（要写成 \`${'>500 红'}\` 或 \`${'1=已停写'}\` 这类形状；`
                    + `写成散文等于没写，但也不能等于没这条——所以判红不判跳过）`);
            }
            continue;
        }
        items.push({ names, declared });
        // 读数写在"编号列表行"之外（表格行 / `-` 项目符号 / 散文）：上面几项比较照样过得去，
        // 但分母只数编号行，于是门禁会打印出 items/listItems = 4/0 这种自相矛盾的数还 exit 0
        // （committed HEAD 实测，见证据 §16）。分母一旦数不到读数，以后加减读数就不会再让它变红。
        if (!isListItem) {
            unshapedSeen.push(line.trim().replace(/^[^`A-Za-z0-9]+/, '').slice(0, 60));
        }
    }
    // 措辞要等循环结束才定得下来："整节换形状"与"只有这一条跑外面"是两回事，
    // 而 listSeen 在遍历到一半时还不是最终值（项目符号排在第一条编号行之前就会误判成前者）。
    out.unshaped = unshapedSeen.map((preview) => `${listSeen ? `本节口径是"编号行 = 一条读数"（现读 ${listSeen} 条编号行）` : '本节一条编号读数都没有（整节换形状了）'}，`
        + `这一条读数写在形状外、分母数不到它："${preview}"`
        + `（要么让它以 "1. " 开头，要么把 §5 的口径、本判据与 §7 的说明同步改掉——两边必须一起改）`);
    out.items = items.length;
    out.listItems = listSeen;
    out.docMetrics = [...new Set(items.flatMap((i) => i.names))];

    /** 看板里"配了非 base 档位"的面板：档位值 + 它引用的指标名。
     *  顺带收一份 `titled`：**标题里带比较号的数**（真仓现读只有一格 `最老未投递事件（秒，>300 …）`）——
     *  那是同一个阈值的第五份抄本，R14 的其余判据都覆盖不到它（它既不是 §5 的一条读数，也不是面板档位）。 */
    const panels = [];
    const titled = [];
    const dashDir = join(repo, 'docker-v2/monitoring/grafana/dashboards');
    if (existsSync(dashDir)) {
        for (const f of walk(dashDir, (p) => /\.json$/.test(p))) {
            let d;
            try { d = JSON.parse(read(f)); } catch { continue; }   // JSON 语法错由 R7 报，这里不重复
            const rel = f.slice(dashDir.length + 1).replace(/\\/g, '/');
            for (const p of (d.panels || []).flatMap((x) => (x.panels ? [x, ...x.panels] : [x]))) {
                const steps = ((p.thresholds && p.thresholds.steps)
                    || (p.fieldConfig && p.fieldConfig.defaults && p.fieldConfig.defaults.thresholds
                        && p.fieldConfig.defaults.thresholds.steps) || [])
                    .filter((s) => s && s.value != null);
                const expr = (p.targets || []).map((t) => t.expr || '').join(' ');
                const names = [...new Set([...expr.matchAll(metricToken())].map((m) => norm(m[0])))];
                const who = `${rel} · ${p.title || p.id}`;
                if (steps.length) panels.push({ who, values: steps.map((s) => Number(s.value)), names });
                // 只吃"比较号 + 数"（`> 300` / `≥ 300`）；`（5m 增量，必须为 0）` 那种没有号的不算声明阈值
                const tn = [...String(p.title || '').matchAll(/[>≥]\s*([0-9]+(?:\.[0-9]+)?)/g)].map((m) => Number(m[1]));
                if (tn.length) titled.push({ who, titleNums: tn, values: steps.map((s) => Number(s.value)), names });
            }
        }
    }
    out.steppedPanels = panels.length;
    if (!items.length && !panels.length) return out;   // 两边都没有东西可对，分母 0 会被打印出来

    const rules = alertRulesWithFace(repo);
    /** 规则常数与看板/文档数字能不能对上：允许 `> n` 的"下一档"（整数计数器上 >0 与 ≥1 同义）。 */
    const agrees = (consts, n) => consts.some((c) => c === n)
        || consts.some((c) => Number.isInteger(c) && c + 1 === n);

    for (const it of items) {
        const hit = panels.filter((p) => it.names.some((n) => p.names.includes(n)));
        if (!hit.length) {
            out.missingPanel.push(`§5 点名的 ${it.names.join('、')}（声明档位 ${it.declared.map((d) => d.val).join('/')}）在看板上没有任何带阈值档的面板引用它`);
            continue;
        }
        for (const p of hit) {
            const want = [...new Set(it.declared.map((d) => d.val))].sort((a, b) => a - b);
            const got = [...new Set(p.values)].sort((a, b) => a - b);
            if (JSON.stringify(want) !== JSON.stringify(got)) {
                out.stepDrift.push(`${p.who}：面板档位 ${got.join('/')}，§5 声明 ${want.join('/')} —— 盯屏的人看到的颜色与读数单不是一回事`);
            }
        }
        for (const d of it.declared.filter((x) => x.color === '红')) {
            const rel = rules.filter((r) => it.names.some((n) => r.exprNames.has(n) || r.exprNames.has(n + '_total')));
            if (!rel.length) {
                out.noRedRule.push(`${it.names.join('、')}：§5 的红档 ${d.val} 找不到任何引用它的告警规则（空白指标本就无规则；发射面由 R4 钉）`);
                continue;
            }
            const consts = rel.flatMap((r) => (r.nums || []).map((n) => n.val));
            if (!agrees(consts, d.val)) {
                out.redNotPaged.push(`${it.names.join('、')}：§5 说红档 ${d.val}，但引用同一指标的规则用的数是 ${consts.join('/')}（${rel.map((r) => r.alert).join('、')}）—— 看板变红与真的找人不是同一个数`);
            }
        }
    }
    for (const p of panels) {
        if (!p.names.some((n) => out.docMetrics.includes(n))) {
            out.undocumented.push(`${p.who}：配了档位 ${p.values.join('/')}，但 §5 的读数单里没有这条指标（${p.names.join('、') || '读不到指标名'}）`);
        }
    }
    /** 标题里那句"（秒，>300 …）"：第五份抄本。允许的来源与其余判据同源——面板自己的档位、
     *  §5 给同一指标的数、引用同一指标的规则常数（含 `> n` 的下一档）。都对不上就是手抄漏了一处。 */
    for (const t of titled) {
        const fromDoc = items.filter((i) => i.names.some((n) => t.names.includes(n)))
            .flatMap((i) => i.declared.map((d) => d.val));
        const fromRule = rules
            .filter((r) => t.names.some((n) => r.exprNames.has(n) || r.exprNames.has(n + '_total')))
            .flatMap((r) => (r.nums || []).map((n) => n.val));
        for (const n of t.titleNums) {
            const okHere = t.values.includes(n) || fromDoc.includes(n) || agrees(fromRule, n);
            if (!okHere) {
                out.titleDrift.push(`${t.who}：标题写着 >${n}，但这个数既不是本面板的档位（${t.values.join('/') || '无'}）、`
                    + `也不在 §5 给同一指标的读数里（${fromDoc.join('/') || '无'}`
                    + `），也不是引用该指标的告警规则常数（${[...new Set(fromRule)].join('/') || '无'}）——第五份抄本没跟上`);
            }
        }
    }
    return out;
}

/**
 * R11：处置表（OBSERVABILITY §4"告警阈值 ↔ RPO/RTO"）与两份规则文件**双向点名**。
 * 为什么需要：§4 自己写着"阈值与 v2-alerts.yml 一一对应"，但那是人抄的。本轮实测两处漂移：
 *   · 表里点 `V2JvmHeapHigh`，规则里的真名是 `V2ProcessJvmHeapHigh` ⇒ 值班照着表去找这条告警，找不到；
 *   · 6 条会响的告警（quorum unacked / partition、outbox 批不健康、DLQ 积压、durable job 卡住、堆内存）
 *     在表里一行都没有 ⇒ 半夜被叫起来的人没有"要不要关写入口"这一列可依。
 * 判据分两档，因为两种情况的修法不同：
 *   deadDoc（红）—— 文档点了规则里不存在的告警名（死引用，只能改文档或补规则）；
 *   undocumented（提示）—— 规则有、表里没。k8s 那 4 条 `V2Gate*` 是同一判据的门禁副本，
 *     共用 §4 已有的行是合理的，所以这一档不判红，但必须**打印出来**，不能悄悄绿过去。
 */
function runbookTableBinding(repo) {
    const out = { docNames: [], ruleNames: [], deadDoc: [], undocumented: [], noSection: false };
    const obs = read(join(repo, 'docs/architecture-v2/OBSERVABILITY.md'));
    const at = obs.indexOf('## 4.');
    if (at < 0) { out.noSection = true; return out; }
    const rest = obs.slice(at);
    const next = rest.indexOf('\n## ', 5);
    const section = next < 0 ? rest : rest.slice(0, next);
    for (const line of section.split('\n')) {
        if (!/^\|/.test(line)) continue;
        const cell = (line.match(/^\|([^|]*)\|/) || [])[1];
        if (!cell) continue;
        for (const m of cell.matchAll(/\bV2[A-Za-z0-9]+\b/g)) out.docNames.push(m[0]);
    }
    out.ruleNames = alertRulesWithFace(repo).map((r) => r.alert);
    const doc = new Set(out.docNames), rule = new Set(out.ruleNames);
    if (!rule.size) { out.deadDoc.push('两份规则文件里一条告警都没读到（R11 判定无效）'); return out; }
    out.deadDoc = [...doc].filter((n) => !rule.has(n));
    out.undocumented = [...rule].filter((n) => !doc.has(n));
    return out;
}

/**
 * 规则扫描面（R6 / R11 / R12 共用一份，别再各抄一遍——抄两份就是本轮在修的这类缺陷）。
 * docker-v2/monitoring 与 k8s-v2 下所有 *.yml；`tests/v2-alerts-test.yml` 里没有 `- alert:`，
 * 它用的是 promtool 的 `alertname:` 形状，所以不会污染分母（现读 28 条 = 24 docker + 4 k8s）。
 */
function alertRulesWithFace(repo) {
    const rows = [];
    for (const dir of [join(repo, 'docker-v2/monitoring'), join(repo, 'k8s-v2')]) {
        if (!existsSync(dir)) continue;
        for (const f of walk(dir, (p) => /\.ya?ml$/.test(p))) {
            const rel = f.slice(repo.length + 1).replace(/\\/g, '/');
            for (const r of parseAlertRules(read(f))) rows.push({ ...r, file: rel });
        }
    }
    return rows;
}

/**
 * Markdown 标题 → GitHub 风格 slug（小写、去掉除字母数字/汉字/-/_/空格 外的标点、空格转连字符）。
 * 两侧都再收一次连字符（`-+` → `-`、去首尾）：GitHub 不会把连续空格并成一个 `-`，
 * 而 `↔` `/` 这类被删掉的标点会留下空档 ⇒ 同一个标题能得出 `4-告警阈值--rporto-…` 与
 * `4-告警阈值-rporto-…` 两种写法。不收这一步，就会把"人按浏览器地址栏抄的锚点"判成死链（假红）。
 */
function headingSlug(headingText) {
    return headingText.toLowerCase()
        .replace(/[^\p{L}\p{N}\-_ ]/gu, '')
        .trim()
        .replace(/ +/g, '-')
        .replace(/-+/g, '-')
        .replace(/^-|-$/g, '');
}

/**
 * 取"锚点落点"那一段文本：显式 `<a id="x">` / `<a name="x">` 从该行起，标题 slug 从该标题行起，
 * 都到下一个同级或更高级标题（或下一个显式锚点）为止。找不到锚点返回 null。
 */
function anchorSection(lines, anchor) {
    const want = anchor.toLowerCase().replace(/-+/g, '-').replace(/^-|-$/g, '');
    let start = -1, level = 0;
    for (let i = 0; i < lines.length; i++) {
        const h = lines[i].match(/^(#{1,6})\s+(.*)$/);
        if (h && headingSlug(h[2]) === want) { start = i; level = h[1].length; break; }
        const a = lines[i].match(/<a\s+(?:id|name)="([^"]+)"/);
        if (a && a[1] === anchor) { start = i; break; }
    }
    if (start < 0) return null;
    const stop = lines.findIndex((l, i) => {
        if (i <= start) return false;
        const lvl = (l.match(/^(#{1,6})\s/) || [])[1];
        if (lvl) return level ? lvl.length <= level : true;   // 标题锚点：吃到下一个同级/更高级标题；显式锚点：吃到下一个标题
        return !level && /<a\s+(?:id|name)=/.test(l);          // 显式锚点之间也切开
    });
    return lines.slice(start, stop < 0 ? lines.length : stop).join('\n');
}

/**
 * 文本里是否**逐字**点名了这条告警。必须带边界：`V2DeadLetterOpen` 是 `V2DeadLetterOpenBacklog` 的前缀，
 * 用 `includes` 会让前者"共用"后者的那一行——正是 R12 要避免的那类假通过（两条规则的处置可以完全不同）。
 */
function namesAlert(text, alert) {
    const esc = alert.replace(/[.*+?^${}()|[\]\\-]/g, '\\$&');
    return new RegExp('(?:^|[^A-Za-z0-9_])' + esc + '(?:$|[^A-Za-z0-9_])').test(text);
}

/**
 * R12：每条告警规则必须带一个**能走通**的 runbook 指针（规则 → 文档），与 R11（文档 → 规则）合起来
 * 才是双向可达。立项是本轮实测：28 条规则里只有 1 条带 runbook，而它那一条指向
 * `OBSERVABILITY.md#41-资金类` —— 全文**没有**这个标题（§4 是一张表，从未有 4.1 小节），
 * 也就是说仅有的那条指针本身就是死的。这类断裂 promtool / Prometheus / Alertmanager 都不报错：
 * 它们只把注解当字符串搬过去，落点是不是真的有人读的地方，没有任何东西检查过。
 * 四档红因（每种修法不同，所以分开报）：
 *   missing      —— 规则没有 runbook/runbook_url；
 *   brokenPath   —— 指针的路径在仓里不存在；
 *   brokenAnchor —— 带 #锚点但文档里解析不到（显式 <a id> 或标题 slug 两种写法都认）；
 *   notNamed     —— 落点那一段文本里没有点名这条告警（指针"能打开"但打不到这条告警的处置）。
 * 分母恒打印：一条规则都没读到时判红，不长得像"28 条全都有指针"。
 */
function runbookPointers(repo) {
    const out = { rules: 0, ok: 0, missing: [], brokenPath: [], brokenAnchor: [], notNamed: [] };
    const rows = alertRulesWithFace(repo);
    out.rules = rows.length;
    if (!rows.length) { out.missing.push('规则扫描面里一条告警都没读到（R12 判定无效）'); return out; }
    const cache = new Map();
    for (const r of rows) {
        if (!r.runbook) { out.missing.push(`${r.file}·${r.alert}`); continue; }
        const [rawPath, ...rest] = r.runbook.split('#');
        const anchor = rest.join('#') || '';
        const file = join(repo, rawPath.replace(/^\/+/, ''));
        if (!existsSync(file)) { out.brokenPath.push(`${r.alert} → ${r.runbook}（文件不存在）`); continue; }
        if (!cache.has(file)) cache.set(file, read(file).split('\n'));
        const lines = cache.get(file);
        if (!anchor) {
            if (!namesAlert(lines.join('\n'), r.alert)) {
                out.notNamed.push(`${r.alert} → ${rawPath}（全文没有点名这条告警）`);
            } else out.ok++;
            continue;
        }
        const sec = anchorSection(lines, anchor);
        if (sec === null) {
            const slugs = lines.filter((l) => /^#{1,6}\s/.test(l)).map((l) => headingSlug(l.replace(/^#{1,6}\s+/, '')));
            out.brokenAnchor.push(`${r.alert} → #${anchor}（文档里没有这个锚点；现成可指：${slugs.slice(0, 4).join(' / ')} …）`);
            continue;
        }
        if (!namesAlert(sec, r.alert)) {
            out.notNamed.push(`${r.alert} → ${rawPath}#${anchor}（那一节没有点名这条告警）`);
            continue;
        }
        out.ok++;
    }
    return out;
}

/**
 * R13：`docker-v2/monitoring/alertmanager.yml` 里点到的名字必须真存在。
 * 为什么要管这一份：路由与抑制用的是**字符串匹配器**，Alertmanager 装载时只校语法、不校语义——
 * `alertname = "V2BackendReadinessFailing"` 写成别的名字照样起得来，只是那条抑制永远不会发生；
 * `receiver:` 指到一个没声明的接收器则是启动即失败（这条 amtool 能查，CI 另有一步）。
 * 三档红 + 一档提示：
 *   danglingReceiver   —— 路由引用了未声明的接收器（红：语义上 amtool 也拦，但门禁要在无容器的本地也能红）；
 *   deadAlertName      —— 匹配器点了一个规则里不存在的告警名（红：抑制/路由永远不命中，且没有任何日志）；
 *   unknownSeverity    —— 匹配器用了规则里从未出现过的 severity 值（红：整条子路由永远空转）；
 *   unknownHost（提示）—— webhook 指向 compose 里没有的主机名；生产配置应使用仓内
 *                          `alertbridge` 服务，真实外部凭据仍通过环境变量注入。
 * 文件缺失或一条接收器都没读到 ⇒ 红（分母为 0 不长得像"路由都合法"）。
 */
function alertmanagerRouting(repo) {
    const out = {
        receivers: [], referenced: [], danglingReceiver: [], orphanReceiver: [],
        alertNames: [], deadAlertName: [], severities: [], unknownSeverity: [],
        webhookHosts: [], unknownHost: [], missing: false,
    };
    const rel = 'docker-v2/monitoring/alertmanager.yml';
    const f = join(repo, rel);
    if (!existsSync(f)) { out.missing = true; return out; }
    const text = read(f);
    for (const m of text.matchAll(/^[ \t]*-[ \t]+name:[ \t]*['"]?([A-Za-z0-9_.-]+)/gm)) out.receivers.push(m[1]);
    for (const m of text.matchAll(/^[ \t]*receiver:[ \t]*['"]?([A-Za-z0-9_.-]+)/gm)) out.referenced.push(m[1]);
    for (const m of text.matchAll(/\balertname\s*(?:![=~]?|[=~]?=)\s*"([^"]*)"/g)) out.alertNames.push(m[1]);
    for (const m of text.matchAll(/\bseverity\s*(?:![=~]?|[=~]?=)\s*"([^"]*)"/g)) out.severities.push(m[1]);
    for (const m of text.matchAll(/\burl:\s*['"]https?:\/\/([^:/'"]+)/g)) out.webhookHosts.push(m[1]);
    const declared = new Set(out.receivers), used = new Set(out.referenced);
    if (!declared.size) { out.danglingReceiver.push(`${rel} 里一条 receivers: 都没读到（判定无效，不当成"路由都合法"）`); return out; }
    const rules = alertRulesWithFace(repo);
    const ruleNames = new Set(rules.map((r) => r.alert));
    const ruleSeverities = new Set(rules.map((r) => r.severity).filter(Boolean));
    out.danglingReceiver = [...used].filter((n) => !declared.has(n));
    out.orphanReceiver = [...declared].filter((n) => !used.has(n));
    out.deadAlertName = [...new Set(out.alertNames)].filter((n) => ruleNames.size && !ruleNames.has(n));
    out.unknownSeverity = [...new Set(out.severities)].filter((s) => ruleSeverities.size && !ruleSeverities.has(s));
    if (!ruleNames.size) out.deadAlertName.push('规则扫描面读到 0 条告警，R13 无法核对匹配器（判定无效）');
    const composeFile = join(repo, 'docker-v2/docker-compose.yml');
    const services = existsSync(composeFile) ? parseComposeServices(read(composeFile)) : new Map();
    if (services.size) out.unknownHost = [...new Set(out.webhookHosts)].filter((h) => !services.has(h));
    return out;
}

/**
 * R7：看板引用的 datasource.uid ↔ provisioning 里**显式声明**的 uid。
 * 实测（grafana/grafana:11.3.0，真容器真 API）：文件供给的数据源不写 uid 时 Grafana 随机发号
 * （当场给的是 PDC5B3943CDE588B9），而看板 15 条查询写死数据源名当 uid ⇒ 每个面板都报
 * "Data source not found"——切换窗口看的就是这块屏。失败种类分开报，因为修法不同：
 *   unnamed   —— provisioning 条目只有 name 没有 uid:，而看板正拿那个名字当 uid 用（改 provisioning）；
 *   nameAsUid —— 数据源已显式声明 uid，看板却拿 name 当 uid（改看板）；
 *   unknown   —— 看板引用的 uid 在 provisioning 里没有任何对应条目；
 *   unused    —— 显式声明了 uid 却没有任何面板用它（改了名忘了同步看板）；
 *   broken    —— 看板 JSON 解析失败（解析不了就无从判定，必须红，不能静默放过）。
 * 变量引用（uid 里带美元符号）不判定，但一律列出来——静默跳过等于给下一个人留盲区。
 */
function datasourceBinding(repo) {
    const out = { declared: [], referenced: [], unnamed: [], nameAsUid: [], unknown: [], unused: [], templated: [], broken: [], panels: 0, queries: 0 };
    const strip = (s) => s.replace(/^["']|["']$/g, '');
    const provDir = join(repo, 'docker-v2/monitoring/grafana/provisioning/datasources');
    if (existsSync(provDir)) {
        for (const f of walk(provDir, (p) => /\.ya?ml$/.test(p))) {
            let cur = null;
            for (const line of read(f).split('\n')) {
                const named = line.match(/^[ \t]*-[ \t]+name:[ \t]*(\S+)/);
                if (named) { cur = { name: strip(named[1]), uid: null, file: f }; out.declared.push(cur); continue; }
                const uided = line.match(/^[ \t]+uid:[ \t]*(\S+)/);
                if (uided && cur && !cur.uid) cur.uid = strip(uided[1]);
            }
        }
    }
    const dashDir = join(repo, 'docker-v2/monitoring/grafana/dashboards');
    const uids = new Set();
    if (existsSync(dashDir)) {
        for (const f of walk(dashDir, (p) => /\.json$/.test(p))) {
            let d;
            try { d = JSON.parse(read(f)); } catch (e) {
                out.broken.push(`${f.slice(dashDir.length + 1)}：${e.message}`);
                continue;
            }
            const panels = (d.panels || []).flatMap((p) => (p.panels ? [p, ...p.panels] : [p]));
            out.panels += panels.length;
            for (const p of panels) for (const t of (p.targets || [])) {
                out.queries++;
                const ref = t.datasource || p.datasource;
                const uid = typeof ref === 'string' ? ref : (ref && ref.uid);
                if (!uid || uid === '-- Grafana --') continue;
                if (uid.includes('$')) { out.templated.push(`${f.slice(dashDir.length + 1)} · ${p.title || '?'} → ${uid}`); continue; }
                uids.add(uid);
            }
        }
    }
    const byUid = new Map(out.declared.filter((x) => x.uid).map((x) => [x.uid, x]));
    const byName = new Map(out.declared.map((x) => [x.name, x]));
    for (const uid of [...uids].sort()) {
        out.referenced.push(uid);
        if (byUid.has(uid)) continue;
        const named = byName.get(uid);
        if (!named) { out.unknown.push(uid); continue; }
        (named.uid ? out.nameAsUid : out.unnamed).push(
            `${uid}（provisioning 里 name: ${named.name}${named.uid ? `、uid: ${named.uid}` : '、没有 uid: ⇒ Grafana 随机发号'}）`);
    }
    for (const uid of [...byUid.keys()].sort()) if (!uids.has(uid)) out.unused.push(uid);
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
    const rows = (next < 0 ? rest : rest.slice(0, next)).split('\n')
        .filter((l) => /^\|/.test(l));
    // §7 keeps resolved rows as an audit trail, with the status column changed
    // to "已注册". They still matter to C6, but must not remain in the
    // un-emitted baseline used by R5.
    const section = rows.filter((line) => {
        const cells = line.split('|').map((cell) => cell.trim());
        return !cells.some((cell) => /已注册/.test(cell));
    }).join('\n');
    // §7 also owns script/edge facts such as `v2_backup_size_bytes` and `v2_login_limit`.
    // Keep the namespace filter explicit so prose identifiers (for example a DB account
    // named feige_v2_replicator) are still excluded while both metric families are bound.
    const listed = new Set([...section.matchAll(/`((?:feige_v2_|v2_)[a-z0-9_]+)`/g)].map((m) => norm(m[1])));
    const base = new Set(baselineNames.map(norm));
    return {
        missing: [...base].filter((k) => !listed.has(k)),
        extra: [...listed].filter((k) => !base.has(k)),
        listed: [...listed],
        noSection: false,
    }
}

// ---------- --self-test ----------
// 声明在 FIXTURES 之前：数组字面量求值时就要读到它（const 不提升，写在下面会是 ReferenceError）。
/** 一条带 severity 标签的规则（R13 要比 severity 值，光有 expr 的规则给不出分母）。 */
const RULE_WITH_SEVERITY = '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n  labels:\n    severity: critical\n';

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
    // R7：数据源绑定。provisioning 文本与看板 JSON 都走 fixture，四类失败各一条独立样本。
    { id: 'R7 显式 uid + 看板引用同一个 uid → 四类全绿', obs: '', java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'), dashboard: dashOf('feige-v2-prometheus'),
      expectR7: { unnamed: 0, nameAsUid: 0, unknown: 0, unused: 0, broken: 0, templated: 0, panels: 1, queries: 1 } },
    { id: 'R7 provisioning 漏写 uid，看板拿 name 当 uid → 报"只有 name 没有 uid"（本轮真缺陷的形状）', obs: '', java: 'class T{}\n',
      provisioning: PROV(null), dashboard: dashOf('feige-v2-prometheus'),
      expectR7: { unnamed: 1, nameAsUid: 0, unknown: 0, unused: 0, broken: 0, templated: 0 } },
    { id: 'R7 数据源已声明 uid，看板却仍写 name → 单独一类（修的是看板，不是 provisioning）', obs: '', java: 'class T{}\n',
      provisioning: PROV('prom-uid-A'), dashboard: dashOf('feige-v2-prometheus'),
      expectR7: { unnamed: 0, nameAsUid: 1, unknown: 0, unused: 1, broken: 0, templated: 0 } },
    { id: 'R7 看板引用一个 provisioning 里查无此名的 uid → unknown', obs: '', java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'), dashboard: dashOf('ghost-ds'),
      expectR7: { unnamed: 0, nameAsUid: 0, unknown: 1, unused: 1, broken: 0, templated: 0 } },
    { id: 'R7 看板 JSON 语法错 → 不能静默放过，红', obs: '', java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'), dashboard: '{"panels": [',
      expectR7: { unnamed: 0, nameAsUid: 0, unknown: 0, unused: 1, broken: 1, templated: 0, panels: 0, queries: 0 } },
    { id: 'R7 变量引用（uid 带 $）不判定但要列出来，且不误报成 unknown', obs: '', java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'), dashboard: dashOf('${ds}'),
      expectR7: { unnamed: 0, nameAsUid: 0, unknown: 0, unused: 1, broken: 0, templated: 1, panels: 1, queries: 1 } },
    // R8：prometheus.yml / provisioning ↔ compose 的服务名、端口、挂载点。
    { id: 'R8 默认形状（目标都是真服务、规则与看板目录都挂上）→ 六类全绿且分母非 0', obs: '', java: 'class T{}\n',
      expectR8: E8({ targets: 4, services: 6 }) },
    { id: 'R8 抓取目标写成不存在的服务名 → badHost（该 job 连 activeTarget 都不会有）', obs: '', java: 'class T{}\n',
      prom: PROM().replace('names: ["backend"]', 'names: ["backend-typo"]'),
      expectR8: E8({ badHost: 1 }) },
    { id: 'R8 目标端口没被该服务 expose → badPort（名字对、端口错同样永久 down）', obs: '', java: 'class T{}\n',
      prom: PROM().replace('"rabbitmq:15692"', '"rabbitmq:15693"'),
      expectR8: E8({ badPort: 1 }) },
    { id: 'R8 rule_files 指向没挂载的目录 → 规则装载数为 0（真容器实测仍 Ready）', obs: '', java: 'class T{}\n',
      prom: PROM().replace('/etc/prometheus/rules/*.yml', '/etc/prometheus/nowhere/*.yml'),
      expectR8: E8({ ruleProblems: 1 }) },
    { id: 'R8 挂载目录里的规则文件是空的 → 同样装载 0 条规则', obs: '', java: 'class T{}\n', alerts: '',
      expectR8: E8({ ruleProblems: 1 }) },
    { id: 'R8 Grafana provider 的 path 不是挂载目标 → 看板文件夹为空', obs: '', java: 'class T{}\n',
      provider: PROVIDER('/var/lib/grafana/nowhere'),
      expectR8: E8({ dashProblems: 1 }) },
    { id: 'R8 数据源 url 的主机不是 compose 里的服务 → dsProblems', obs: '', java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus', 'http://prom-typo:9090'),
      expectR8: E8({ dsProblems: 1 }) },
    { id: 'R8 目标用块写法、且没有 rule_files → 读不到就是分母为 0，必须红而不是静默绿', obs: '', java: 'class T{}\n',
      prom: 'scrape_configs:\n  - job_name: block\n    static_configs:\n      - targets:\n        - "backend:8082"\n',
      expectR8: E8({ denominator: 2, targets: 0 }) },
    // R9：面板引用空白指标时 description 必须挂 INERT 并逐个点名（No data 不会自己解释自己）。
    { id: 'R9 面板引用空白指标且没有 description → 报缺（本轮真缺陷的形状）', obs: gapRow(), java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'), dashboard: dashBlank('sum(feige_v2_fixture_metric)', null),
      expectGaps: ['feige_v2_fixture_metric'], expectR9: { missing: 1, stale: 0, panels: 1, blankPanels: 1 } },
    { id: 'R9 同一条按规范写了 INERT 并点到名字 → 双向都绿', obs: gapRow(), java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'),
      dashboard: dashBlank('feige_v2_fixture_metric', 'INERT：feige_v2_fixture_metric 尚无发射点（owner：fixture）'),
      expectGaps: ['feige_v2_fixture_metric'], expectR9: { missing: 0, stale: 0, panels: 1, blankPanels: 1 } },
    { id: 'R9 逐名核对：两个空白指标只点到一个 → 另一个仍报缺',
      obs: gapRow() + gapRow('feige_v2_fixture_other'), java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'),
      dashboard: dashBlank('feige_v2_fixture_metric + feige_v2_fixture_other', 'INERT：feige_v2_fixture_metric 无发射点'),
      expectGaps: ['feige_v2_fixture_metric', 'feige_v2_fixture_other'],
      expectR9: { missing: 1, stale: 0, panels: 1, blankPanels: 1 } },
    { id: 'R9 指标其实已有发射点却还挂着 INERT 说明 → 反向红（说明会腐烂）', obs: gapRow(),
      java: 'import io.micrometer.core.instrument.Gauge;\nGauge.builder("feige.v2.fixture.metric", o, f);\n',
      provisioning: PROV('feige-v2-prometheus'),
      dashboard: dashBlank('feige_v2_fixture_metric', 'INERT：feige_v2_fixture_metric 无发射点'),
      expectGaps: [], expectR9: { missing: 0, stale: 1, panels: 1, blankPanels: 0 } },
    { id: 'R9 点了一个不属于本面板的名字 → 也算腐烂（别的屏的账不算在这块屏上）', obs: gapRow(), java: 'class T{}\n',
      provisioning: PROV('feige-v2-prometheus'),
      dashboard: dashBlank('feige_v2_fixture_metric', 'INERT：feige_v2_fixture_metric、feige_v2_elsewhere_total 无发射点'),
      expectGaps: ['feige_v2_fixture_metric'], expectR9: { missing: 0, stale: 1, panels: 1, blankPanels: 1 } },
    // R10：发布门禁的 Max 与告警表达式里的数必须是同一个（两半按指标名配对）。
    { id: 'R10 门禁 Max 与告警阈值同一个数 → 绿', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      gates: GATE_ROWS(["'feige_v2_fixture_metric_total', 0"]),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR10: { rows: 1, mismatch: 0, uncovered: 0, noGateRule: 0, noRows: 0 } },
    { id: 'R10 门禁挡 0.05 而告警按 0 响 → 报不一致（窗口放行但口径其实不同）', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      gates: GATE_ROWS(["'feige_v2_fixture_metric_total', 0.05"]),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR10: { rows: 1, mismatch: 1, uncovered: 0, noGateRule: 0, noRows: 0 } },
    { id: 'R10 门禁行引用的指标没有任何告警用到 → 只提示不判红（可能是有意的）', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2Other\n  expr: feige_v2_something_else > 0\n',
      gates: GATE_ROWS(["'feige_v2_fixture_metric_total', 0"]),
      expectGaps: ['feige_v2_something_else'],
      expectR10: { rows: 1, mismatch: 0, uncovered: 1, noGateRule: 0, noRows: 0 } },
    { id: 'R10 引用它的规则全是 absent() 这类没有比较常数的形状 → 记为无法核对，不假装通过', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2Absent\n  expr: absent_over_time(feige_v2_fixture_metric[1h])\n',
      gates: GATE_ROWS(["'feige_v2_fixture_metric_total', 0"]),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR10: { rows: 1, mismatch: 0, uncovered: 0, noGateRule: 1, noRows: 0 } },
    { id: 'R10 门禁表形状变了读不到任何行 → 分母为 0，判红而不是"没有不一致"', obs: '', java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      gates: '$gates = @()\n',
      expectGaps: ['feige_v2_fixture_metric'],
      expectR10: { rows: 0, mismatch: 0, uncovered: 0, noGateRule: 0, noRows: 1 } },
    // R11：§4 处置表 ↔ 规则文件双向点名（本轮实测到"表里点了一个不存在的告警名"）。
    { id: 'R11 表里的告警名在规则里都有 → 双向零差', obs: SECTION4('V2Fixture'), java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      expectGaps: ['feige_v2_fixture_metric'], expectR11: { deadDoc: 0, undocumented: 0, noSection: 0, doc: 1, rule: 1 } },
    { id: 'R11 表里点了规则里不存在的告警 → 红（值班照表找不到这条）', obs: SECTION4('V2Ghost'), java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      expectGaps: ['feige_v2_fixture_metric'], expectR11: { deadDoc: 1, undocumented: 1, noSection: 0, doc: 1, rule: 1 } },
    { id: 'R11 规则会响但表里没行 → 只提示不判红（k8s 门禁副本就是这种形状）', obs: SECTION4('V2Fixture'), java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n'
          + '- alert: V2UndocCopy\n  expr: feige_v2_fixture_other > 0\n',
      expectGaps: ['feige_v2_fixture_metric', 'feige_v2_fixture_other'],
      expectR11: { deadDoc: 0, undocumented: 1, noSection: 0, doc: 1, rule: 2 } },
    { id: 'R11 整节缺失 → 分母为 0，判红而不是"没有死引用"（提前返回，所以两个分母都是 0）', obs: '| V2Fixture | x |\n', java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      expectGaps: ['feige_v2_fixture_metric'], expectR11: { deadDoc: 0, undocumented: 0, noSection: 1, doc: 0, rule: 0 } },
    // R12：规则 → 文档的反向指针（与 R11 合起来才是双向可达）。四种坏形状各一条，因为修法不同。
    { id: 'R12 runbook 路径 + 显式锚点 + 落点点名 → 走得通', obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: ruleWithRunbook('V2Fixture', 'v2-alert-runbook'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR12: { rules: 1, ok: 1, missing: 0, brokenPath: 0, brokenAnchor: 0, notNamed: 0 } },
    { id: 'R12 规则没有 runbook → missing（真仓 28 条里曾经有 27 条是这种）', obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: '- alert: V2Fixture\n  expr: feige_v2_fixture_metric > 0\n',
      expectGaps: ['feige_v2_fixture_metric'],
      expectR12: { rules: 1, ok: 0, missing: 1, brokenPath: 0, brokenAnchor: 0, notNamed: 0 } },
    { id: 'R12 runbook 指向不存在的文件 → brokenPath', obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: ruleWithRunbook('V2Fixture', 'v2-alert-runbook', 'docs/architecture-v2/NOPE.md'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR12: { rules: 1, ok: 0, missing: 0, brokenPath: 1, brokenAnchor: 0, notNamed: 0 } },
    { id: 'R12 锚点在文档里解析不到 → brokenAnchor（本轮实测：#41-资金类 从未存在过）', obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: ruleWithRunbook('V2Fixture', 'no-such-anchor'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR12: { rules: 1, ok: 0, missing: 0, brokenPath: 0, brokenAnchor: 1, notNamed: 0 } },
    { id: 'R12 落点那一节没点名这条告警 → notNamed（指针能打开但到不了这条的处置）', obs: RUNBOOK_DOC('V2Other'), java: 'class T{}\n',
      alerts: ruleWithRunbook('V2Fixture', 'v2-alert-runbook'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR12: { rules: 1, ok: 0, missing: 0, brokenPath: 0, brokenAnchor: 0, notNamed: 1 } },
    { id: 'R12 人从浏览器地址栏抄的标题锚点也要认（GitHub 不并连续空格，slug 会有连续 -）',
      obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: ruleWithRunbook('V2Fixture', '4-告警阈值--rporto-对应关系'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR12: { rules: 1, ok: 1, missing: 0, brokenPath: 0, brokenAnchor: 0, notNamed: 0 } },
    { id: 'R12 前缀陷阱：节里只点了 V2DeadLetterOpenBacklog，规则 V2DeadLetterOpen 不算被点名',
      obs: RUNBOOK_DOC('V2DeadLetterOpenBacklog'), java: 'class T{}\n',
      alerts: ruleWithRunbook('V2DeadLetterOpen', 'v2-alert-runbook'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR12: { rules: 1, ok: 0, missing: 0, brokenPath: 0, brokenAnchor: 0, notNamed: 1 } },
    { id: 'R12 规则扫描面为空 → missing 里点名"判定无效"，不当成全都有指针', obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: 'groups: []\n', expectGaps: [],
      expectR12: { rules: 0, ok: 0, missing: 1, brokenPath: 0, brokenAnchor: 0, notNamed: 0 } },
    // R13：alertmanager.yml 里的匹配器名字与 severity 必须真存在（Alertmanager 只校语法、不校语义）
    { id: 'R13 接收器、alertname、severity、webhook 主机全对得上 → 零差', obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: RULE_WITH_SEVERITY, am: AM_FIXTURE('v2-fx', 'v2-fx', 'V2Fixture', 'critical', 'alertmanager'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR13: { receivers: 1, dangling: 0, orphan: 0, dead: 0, unknownSev: 0, missing: 0, unknownHost: 0 } },
    { id: 'R13 路由指到一个没声明的接收器 → danglingReceiver（顺带：被弃用的那个成 orphan）',
      obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: RULE_WITH_SEVERITY, am: AM_FIXTURE('v2-fx', 'v2-page', 'V2Fixture', 'critical', 'alertmanager'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR13: { receivers: 1, dangling: 1, orphan: 1, dead: 0, unknownSev: 0, missing: 0, unknownHost: 0 } },
    { id: 'R13 抑制规则点了不存在的告警名 → deadAlertName（这条抑制永远不会发生，且没有任何日志）',
      obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: RULE_WITH_SEVERITY, am: AM_FIXTURE('v2-fx', 'v2-fx', 'V2GhostInhibit', 'critical', 'alertmanager'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR13: { receivers: 1, dangling: 0, orphan: 0, dead: 1, unknownSev: 0, missing: 0, unknownHost: 0 } },
    { id: 'R13 匹配器用了规则里从未出现的 severity 值 → unknownSeverity（整条子路由永远空转）',
      obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: RULE_WITH_SEVERITY, am: AM_FIXTURE('v2-fx', 'v2-fx', 'V2Fixture', 'page', 'alertmanager'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR13: { receivers: 1, dangling: 0, orphan: 0, dead: 0, unknownSev: 1, missing: 0, unknownHost: 0 } },
    { id: 'R13 webhook 主机不在 compose 里 → 只提示，保留外部出口配置的可诊断性',
      obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: RULE_WITH_SEVERITY, am: AM_FIXTURE('v2-fx', 'v2-fx', 'V2Fixture', 'critical', 'missing-webhook'),
      expectGaps: ['feige_v2_fixture_metric'],
      expectR13: { receivers: 1, dangling: 0, orphan: 0, dead: 0, unknownSev: 0, missing: 0, unknownHost: 1 } },
    { id: 'R13 文件根本不存在 → missing（不是"没有坏名字"）', obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n',
      alerts: RULE_WITH_SEVERITY,
      expectGaps: ['feige_v2_fixture_metric'],
      expectR13: { receivers: 0, dangling: 0, orphan: 0, dead: 0, unknownSev: 0, missing: 1, unknownHost: 0 } },
    { id: 'R13 文件在但一条 receivers 都没读到 → 判定无效（分母为 0 不长得像"路由都合法"）',
      obs: RUNBOOK_DOC('V2Fixture'), java: 'class T{}\n', alerts: RULE_WITH_SEVERITY,
      am: 'route:\n  receiver: v2-fx\n',
      expectGaps: ['feige_v2_fixture_metric'],
      expectR13: { receivers: 0, dangling: 1, orphan: 0, dead: 0, unknownSev: 0, missing: 0, unknownHost: 0 } },
    // R14：切换窗口那四个数一共抄了四处（规则 / 发布门禁 / §5 读数单 / 看板档位），R10 只钉前两处。
    { id: 'R14 §5 的黄红两档 = 面板档位 = 规则常数 → 零差',
      obs: SECTION5('`sum(feige_v2_fixture_backlog)`（>100 黄、>500 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: dashStepped([{ expr: 'sum(feige_v2_fixture_backlog)', steps: [100, 500] }]),
      r14Mutate: true,
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 §5 多出一条把数字写进散文的编号读数 → 只有 unparsed 会红（其余四处今天全静默）',
      obs: SECTION5('`sum(feige_v2_fixture_backlog)`（>100 黄、>500 红）', 'feige_v2_fixture_escape 十分钟增量超过 3 条就必须归零'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: dashStepped([{ expr: 'sum(feige_v2_fixture_backlog)', steps: [100, 500] }]),
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 2, unparsed: 1, unshaped: 0 } },
    { id: 'R14 面板标题里那句 >320 与档位/§5/规则常数全对不上 → titleDrift（第五份抄本没跟上）',
      obs: SECTION5('`sum(feige_v2_fixture_backlog)`（>100 黄、>300 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 300\n',
      dashboard: dashStepped([{ expr: 'sum(feige_v2_fixture_backlog)', steps: [100, 300], title: '最老积压（秒，>320 破 RPO）' }]),
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 1, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 面板偷偷改了红档数字 → stepDrift（盯屏看到的颜色与读数单不是一回事）',
      obs: SECTION5('`sum(feige_v2_fixture_backlog)`（>100 黄、>500 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: dashStepped([{ expr: 'sum(feige_v2_fixture_backlog)', steps: [100, 450] }]),
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 1, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 §5 点名的指标看板上根本没有面板 → missingPanel',
      obs: SECTION5('`sum(feige_v2_fixture_backlog)`（>500 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: '{"panels":[]}',
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 0, missingPanel: 1, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 面板配了档位但 §5 没这条读数 → undocumented（读数单不再是全貌）',
      obs: SECTION5('`sum(feige_v2_fixture_backlog)`（>500 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: dashStepped([
          { expr: 'sum(feige_v2_fixture_backlog)', steps: [500] },
          { expr: 'max(feige_v2_fixture_other)', steps: [7] },
      ]),
      expectGaps: ['feige_v2_fixture_backlog', 'feige_v2_fixture_other'],
      expectR14: { items: 1, steppedPanels: 2, missingPanel: 0, stepDrift: 0, undocumented: 1, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 读数单与面板都说 900 变红，但规则是 500 才响 → redNotPaged（看板比找人更晚）',
      obs: SECTION5('`sum(feige_v2_fixture_backlog)`（>900 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: dashStepped([{ expr: 'sum(feige_v2_fixture_backlog)', steps: [900] }]),
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 1, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 红档那个指标根本没有规则引用 → 只提示不判红（空白指标由 R4 钉发射面）',
      obs: SECTION5('`max(feige_v2_fixture_norule)`（>500 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureUnrelated\n  expr: feige_v2_fixture_metric > 0\n',
      dashboard: dashStepped([{ expr: 'max(feige_v2_fixture_norule)', steps: [500] }]),
      expectGaps: ['feige_v2_fixture_metric', 'feige_v2_fixture_norule'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 1, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 "1=已停写"这种没有颜色字的档位也要吃（真文档 §5 第四条就是这个形状）',
      obs: SECTION5('`max(feige_v2_fixture_switch)`（1=已停写）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureUnrelated\n  expr: feige_v2_fixture_metric > 0\n',
      dashboard: dashStepped([{ expr: 'max(feige_v2_fixture_switch)', steps: [1] }]),
      expectGaps: ['feige_v2_fixture_metric', 'feige_v2_fixture_switch'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    { id: 'R14 §5 只有散文（"每 60s 记录一次"）→ 一条读数都不吃，分母 0 要能被判成无效而不是通过',
      obs: SECTION5('窗口内每 60s 记录一次四个读数到 transcript.txt。'), java: 'class T{}\n',
      alerts: 'groups: []\n', dashboard: '{"panels":[]}', expectGaps: [],
      expectR14: { items: 0, steppedPanels: 0, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 0 } },
    // 下面三条钉的是"分母自己换形状"这一格。committed HEAD（8c300d01）在整节从编号列表改成
    // `-` 列表 / 表格时**静默 exit 0**，还打印出 `R14 §5 的 4/0 条编号读数全部读进`——A/B 实测见证据 §16。
    { id: 'R14 §5 整体换成 \'-\' 无序列表：五项比较全过，只有 unshaped 会红（旧判据在这里静默放过）',
      obs: SECTION5_SHAPE('ul', '`sum(feige_v2_fixture_backlog)`（>100 黄、>500 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: dashStepped([{ expr: 'sum(feige_v2_fixture_backlog)', steps: [100, 500] }]),
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 0, unparsed: 0, unshaped: 1 } },
    { id: 'R14 §5 整体换成表格行：读数一字未改，但分母从此数不到它们 → unshaped',
      obs: SECTION5_SHAPE('table', '`sum(feige_v2_fixture_backlog)`（>100 黄、>500 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n',
      dashboard: dashStepped([{ expr: 'sum(feige_v2_fixture_backlog)', steps: [100, 500] }]),
      expectGaps: ['feige_v2_fixture_backlog'],
      expectR14: { items: 1, steppedPanels: 1, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 0, unparsed: 0, unshaped: 1 } },
    { id: 'R14 §5 新增一条读数写成 \'-\' 项目符号（面板与规则都跟上了，只有本节这条跑形状外）→ 分母 1/2 脱钩',
      obs: SECTION5_HALF('`sum(feige_v2_fixture_backlog)`（>100 黄、>500 红）', '`max(feige_v2_fixture_other)`（>7 红）'), java: 'class T{}\n',
      alerts: '- alert: V2FixtureBacklog\n  expr: sum(feige_v2_fixture_backlog) > 500\n'
          + '- alert: V2FixtureOther\n  expr: max(feige_v2_fixture_other) > 7\n',
      dashboard: dashStepped([
          { expr: 'sum(feige_v2_fixture_backlog)', steps: [100, 500] },
          { expr: 'max(feige_v2_fixture_other)', steps: [7] },
      ]),
      expectGaps: ['feige_v2_fixture_backlog', 'feige_v2_fixture_other'],
      expectR14: { items: 2, steppedPanels: 2, missingPanel: 0, stepDrift: 0, undocumented: 0, redNotPaged: 0, noRedRule: 0, titleDrift: 0, listItems: 1, unparsed: 0, unshaped: 1 } },
];

/** alertmanager.yml 的最小形状：声明 declaredReceiver，路由用 usedReceiver，抑制点 alertName，子路由用 severity，webhook 指向 host。 */
function AM_FIXTURE(declaredReceiver, usedReceiver, alertName, severity, host) {
    return `route:\n  receiver: ${usedReceiver}\n  routes:\n    - matchers:\n        - severity = "${severity}"\n`
        + `      receiver: ${usedReceiver}\n\ninhibit_rules:\n`
        + `  - source_matchers: [alertname = "${alertName}"]\n    target_matchers: [severity = "${severity}"]\n`
        + `    equal: []\n\nreceivers:\n  - name: ${declaredReceiver}\n    webhook_configs:\n`
        + `      - url: "http://${host}:8060/dingtalk/x"\n`;
}

/** 一条带 runbook 指针的告警规则（指针键、锚点、目标路径都可换，R12 的四种坏形状就靠这几个参数造）。 */
function ruleWithRunbook(name, anchor, path) {
    const target = (path || 'docs/architecture-v2/OBSERVABILITY.md') + (anchor ? '#' + anchor : '');
    return `- alert: ${name}\n  expr: feige_v2_fixture_metric > 0\n  annotations:\n    runbook_url: '${target}'\n`;
}

/** §4 处置表 + 表前一个显式 ASCII 锚点（真文档用的就是这个形状：锚点不靠标题 slug 猜）。 */
function RUNBOOK_DOC(alertName) {
    return `## 4. 告警阈值 ↔ RPO/RTO 对应关系\n\n<a id="v2-alert-runbook"></a>\n\n`
        + `| 告警 | 判据 | severity |\n|---|---|---|\n| ${alertName} | \`x > 0\` | critical |\n\n## 5. 下一节\n`;
}

/** OBSERVABILITY §4 那张处置表的最小形状（第一格点名告警，其余列 R11 不看）。 */
function SECTION4(name) {
    return `## 4. 告警阈值 ↔ RPO/RTO 对应关系\n\n| 告警 | 判据 | severity |\n|---|---|---|\n| ${name} | \`x > 0\` | critical |\n\n## 5. 下一节\n`;
}

/** 发布门禁表的 fixture 文本（形状照抄 lib/observe-gates.ps1：Metric + Query + Max 同一行块里）。 */
function GATE_ROWS(rows) {
    return '$V2ObservationGates = @(\n'
        + rows.map((r, i) => `    @{ Name = 'g${i}'; Metric = ${r.split(',')[0]};\n`
            + `       Query = 'up'; Max = ${r.split(',')[1].trim()} },`).join('\n')
        + ')\n';
}

/** OBSERVABILITY §7 表里的一行 = 把名字放进消费面（R1），于是它成为"缺口"，R9 才有账可对。 */
function gapRow(name) {
    return `| \`${(name || 'feige_v2_fixture_metric')}_total\` | Gauge | — | x |\n`;
}

/** 一个面板、一条查询的看板；desc 传 null 即"值班只会看到 No data"那种坏形状。 */
function dashBlank(expr, desc) {
    return JSON.stringify({
        panels: [{
            id: 1, title: 'p', ...(desc ? { description: desc } : {}),
            datasource: { type: 'prometheus', uid: 'feige-v2-prometheus' },
            targets: [{ refId: 'A', expr: String(expr) }],
        }],
    });
}

/** OBSERVABILITY §5 读数单的最小形状：一条 = 一个列表项（反引号点名指标 + 括号里的档位）。 */
function SECTION5(...items) {
    return '## 5. 切换窗口专用看板与判据\n\n'
        + items.map((s, i) => `${i + 1}. ${s}`).join('\n')
        + '\n\n## 6. 下一节\n';
}
/** §5 换形状：读数文字与 SECTION5 一字不差，只把"编号列表"换成 `-` 项目符号或表格行。
 *  这两条夹具是 A/B 的固化——真仓在 committed HEAD 上换成这两种形状后门禁 exit 0（证据 §16）。 */
function SECTION5_SHAPE(shape, ...items) {
    const body = shape === 'ul'
        ? items.map((s) => `- ${s}`)
        : ['| 读数 | 采样 |', '| --- | --- |'].concat(items.map((s) => `| ${s} | 每 60s |`));
    return '## 5. 切换窗口专用看板与判据\n\n' + body.join('\n') + '\n\n## 6. 下一节\n';
}
/** 一半在形状内、一半在外面：新增读数时忘了沿用本节口径（这是最可能真实发生的形状漂移）。 */
function SECTION5_HALF(numbered, bulleted) {
    return '## 5. 切换窗口专用看板与判据\n\n' + `1. ${numbered}` + '\n' + `- ${bulleted}` + '\n\n## 6. 下一节\n';
}
/**
 * 带阈值档的看板：每个 {expr, steps} 一个 stat 面板，steps 里的第一个是黄、最后一个是红
 * （Grafana 的 steps 形状：base 绿 + 若干 {color, value}）。R14 只看非 base 的那些值。
 */
function dashStepped(list) {
    return JSON.stringify({
        panels: list.map((x, i) => ({
            id: i + 1, type: 'stat', title: x.title || `p${i + 1}`,
            datasource: { type: 'prometheus', uid: 'feige-v2-prometheus' },
            targets: [{ refId: 'A', expr: x.expr }],
            thresholds: {
                mode: 'absolute',
                steps: [{ color: 'green', value: null },
                    ...x.steps.map((v, k) => ({ color: k === x.steps.length - 1 ? 'red' : 'yellow', value: v }))],
            },
        })),
    });
}

/** R8 期望值：六类计数默认 0，只写要检出的那一类；targets/services 是分母，单独断言。 */
function E8(over) {
    return Object.assign({ badHost: 0, badPort: 0, ruleProblems: 0, dashProblems: 0, dsProblems: 0, denominator: 0 }, over);
}

/** 一张两行数据源的 provisioning 文本；uid 传 null 即"漏写 uid"那种坏形状。 */
function PROV(uid, url) {
    return 'apiVersion: 1\ndatasources:\n'
        + '  - name: feige-v2-prometheus\n    type: prometheus\n'
        + (url ? `    url: ${url}\n` : '')
        + (uid ? `    uid: ${uid}\n` : '');
}

/** Grafana 看板 provider 的 path 行（R8 的样本）。 */
function PROVIDER(path) {
    return `apiVersion: 1\nproviders:\n  - name: feige-v2\n    type: file\n    options:\n      path: ${path}\n`;
}

/** 覆盖三种目标来源的最小 prometheus.yml：dns_sd、alertmanager、static。 */
function PROM() {
    return 'rule_files:\n  - /etc/prometheus/rules/*.yml\n'
        + 'alerting:\n  alertmanagers:\n    - static_configs:\n        - targets: ["alertmanager:9093"]\n'
        + 'scrape_configs:\n  - job_name: feige-v2-backend\n    dns_sd_configs:\n      - names: ["backend"]\n'
        + '        type: "A"\n        port: 8082\n'
        + '  - job_name: feige-v2-rabbitmq\n    static_configs:\n      - targets: ["rabbitmq:15692"]\n'
        + '  - job_name: self\n    static_configs:\n      - targets: ["localhost:9090"]\n';
}

/**
 * compose 替身：形状要照抄仓内真文件的写法（带引号的端口、带行内注释的 expose、
 * 三种挂载写法），否则 fixture 比真文件"干净"，解析器的坑就只在真仓上现形——
 * 第一版正是在 `- "15692"   # 注释` 这行上报假红的。
 */
const COMPOSE = `services:
  backend:
    expose:
      - "8082"
  rabbitmq:
    expose:
      - "5672"
      - "15692"   # prometheus 插件端点（见 enabled_plugins）
  alertmanager:
    expose:
      - "9093"
  prometheus:
    expose:
      - "9090"
    volumes:
      - ./monitoring/prometheus.yml:/etc/prometheus/prometheus.yml:ro
      - ./monitoring/rules:/etc/prometheus/rules:ro
      - v2_prometheus_data:/prometheus
  grafana:
    ports:
      - "3000:3000"
    volumes:
      - ./monitoring/grafana/provisioning:/etc/grafana/provisioning:ro
      - ./monitoring/grafana/dashboards:/var/lib/grafana/dashboards:ro
  cadvisor:
    expose:
      - "8080"
`;

function scratchRepo(fx) {
    // 写在系统临时目录，绝不落在被扫描的仓里（否则会污染自己的分母，也会被 assert-v2-only 当文件扫）
    const base = join(tmpdir(), 'metric-gate-selftest');
    // 先整棵删掉再建：这份替身仓是"共享目录"，上一轮实验留下的 empty.yml 曾把 R8 的
    // "目录里没有非空规则文件"这条判据顶掉（假绿）。断言用的树必须每次从零开始。
    rmSync(base, { recursive: true, force: true });
    mkdirSync(join(base, 'docs/architecture-v2'), { recursive: true });
    mkdirSync(join(base, 'server-v2/feige-x/src/main/java'), { recursive: true });
    mkdirSync(join(base, 'docker-v2/monitoring/rules'), { recursive: true });
    mkdirSync(join(base, 'docker-v2/monitoring/grafana/provisioning/datasources'), { recursive: true });
    mkdirSync(join(base, 'docker-v2/monitoring/grafana/provisioning/dashboards'), { recursive: true });
    mkdirSync(join(base, 'docker-v2/monitoring/grafana/dashboards'), { recursive: true });
    writeFileSync(join(base, 'docs/architecture-v2/OBSERVABILITY.md'), fx.obs);
    writeFileSync(join(base, 'server-v2/feige-x/src/main/java/Fixture.java'), fx.java);
    // 用 `=== undefined` 而不是 `||`：`alerts: ''`（空规则文件）本身就是要检的坏形状
    writeFileSync(join(base, 'docker-v2/monitoring/rules/alerts.yml'),
        fx.alerts === undefined ? 'groups: []\n' : fx.alerts);
    writeFileSync(join(base, 'docker-v2/docker-compose.yml'), fx.compose || COMPOSE);
    // R13 的靶文件：不给 `am` 就**不建这个文件**（"文件不存在"与"文件是空的"是两种故障，别混）
    if (fx.am !== undefined) writeFileSync(join(base, 'docker-v2/monitoring/alertmanager.yml'), fx.am);
    writeFileSync(join(base, 'docker-v2/monitoring/prometheus.yml'), fx.prom || PROM());
    writeFileSync(join(base, 'docker-v2/monitoring/grafana/provisioning/datasources/ds.yml'),
        fx.provisioning || 'apiVersion: 1\ndatasources: []\n');
    writeFileSync(join(base, 'docker-v2/monitoring/grafana/provisioning/dashboards/dashboards.yml'),
        fx.provider || PROVIDER('/var/lib/grafana/dashboards'));
    writeFileSync(join(base, 'docker-v2/monitoring/grafana/dashboards/d.json'),
        fx.dashboard === undefined ? '{"panels":[]}\n' : fx.dashboard);
    mkdirSync(join(base, 'scripts/v2/lib'), { recursive: true });
    writeFileSync(join(base, 'scripts/v2/lib/observe-gates.ps1'), fx.gates === undefined ? '' : fx.gates);
    return base;
}

/** 一张只有一个面板、一条查询的看板，数据源 uid 由参数决定（R7 的样本）。 */
function dashOf(uid) {
    return JSON.stringify({
        panels: [{ title: 'p', targets: [{ refId: 'A', datasource: { type: 'prometheus', uid }, expr: 'up' }] }],
    });
}

function selfTest() {
    let failed = 0;
    for (const fx of FIXTURES) {
        const r = reconcile(scratchRepo(fx));
        const gaps = r.gaps.sort();
        const ok = JSON.stringify(gaps) === JSON.stringify([...(fx.expectGaps || [])].sort());
        console.log(`${ok ? '✓' : '✗'} ${fx.id}  读到缺口 ${JSON.stringify(gaps)}（期望 ${JSON.stringify(fx.expectGaps || [])}）`);
        if (!ok) failed++;
        if (fx.expectInertMissing !== undefined) {
            const got = { missing: r.r6.missing.length, stale: r.r6.stale.length };
            const want = { missing: fx.expectInertMissing, stale: fx.expectInertStale };
            const ok6 = got.missing === want.missing && got.stale === want.stale;
            if (!ok6) failed++;
            console.log(`  ${ok6 ? '✓' : '✗'} R6 逐条判定 ${JSON.stringify(got)}（期望 ${JSON.stringify(want)}）`
                + (ok6 ? '' : ` ${JSON.stringify(r.r6)}`));
        }
        if (fx.expectR7) {
            const got = {
                unnamed: r.r7.unnamed.length, nameAsUid: r.r7.nameAsUid.length, unknown: r.r7.unknown.length,
                unused: r.r7.unused.length, broken: r.r7.broken.length, templated: r.r7.templated.length,
            };
            const want = {
                unnamed: fx.expectR7.unnamed, nameAsUid: fx.expectR7.nameAsUid, unknown: fx.expectR7.unknown,
                unused: fx.expectR7.unused, broken: fx.expectR7.broken, templated: fx.expectR7.templated,
            };
            let ok7 = JSON.stringify(got) === JSON.stringify(want);
            for (const k of ['panels', 'queries']) {
                if (fx.expectR7[k] === undefined) continue;
                if (r.r7[k] !== fx.expectR7[k]) ok7 = false;
                else got[k] = want[k] = r.r7[k];
            }
            if (!ok7) failed++;
            console.log(`  ${ok7 ? '✓' : '✗'} R7 数据源绑定 ${JSON.stringify(got)}（期望 ${JSON.stringify(want)}）`);
            const green = want.unnamed === 0 && want.nameAsUid === 0 && want.unknown === 0 && want.unused === 0;
            if (green && /\n[ \t]+uid:/m.test(fx.provisioning || '')) {
                // 判别力自证：删掉 provisioning 的 uid 行，这条绿必须翻红——否则 R7 只是空转的绿
                const stripped = reconcile(scratchRepo({ ...fx, provisioning: fx.provisioning.replace(/\n[ \t]+uid:.*(?=\n)/, '') }));
                const bites = stripped.r7.unnamed.length + stripped.r7.nameAsUid.length + stripped.r7.unknown.length;
                console.log(`  ${bites ? '✓' : '✗'} 变异（删掉 uid 行）后 R7 应报出绑定断裂：`
                    + JSON.stringify({ unnamed: stripped.r7.unnamed.length, nameAsUid: stripped.r7.nameAsUid.length, unknown: stripped.r7.unknown.length }));
                if (!bites) failed++;
            }
        }
        if (fx.expectR8) {
            const got = {
                badHost: r.r8.badHost.length, badPort: r.r8.badPort.length, ruleProblems: r.r8.ruleProblems.length,
                dashProblems: r.r8.dashProblems.length, dsProblems: r.r8.dsProblems.length, denominator: r.r8.denominator.length,
            };
            let ok8 = JSON.stringify(got) === JSON.stringify({
                badHost: fx.expectR8.badHost, badPort: fx.expectR8.badPort, ruleProblems: fx.expectR8.ruleProblems,
                dashProblems: fx.expectR8.dashProblems, dsProblems: fx.expectR8.dsProblems, denominator: fx.expectR8.denominator,
            });
            for (const [k, from] of [['targets', 'targets'], ['services', 'serviceCount']]) {
                if (fx.expectR8[k] === undefined) continue;
                const v = from === 'serviceCount' ? r.r8.serviceCount : r.r8.targets.length;
                if (v !== fx.expectR8[k]) ok8 = false;
            }
            if (!ok8) failed++;
            console.log(`  ${ok8 ? '✓' : '✗'} R8 监控接线 ${JSON.stringify(got)} 分母{targets:${r.r8.targets.length},services:${r.r8.serviceCount}}`
                + `（期望 ${JSON.stringify(fx.expectR8)}）`
                + (ok8 ? '' : ` ${JSON.stringify({ badHost: r.r8.badHost, badPort: r.r8.badPort, rule: r.r8.ruleProblems, dash: r.r8.dashProblems, ds: r.r8.dsProblems, den: r.r8.denominator })}`));
        }
        if (fx.expectR9) {
            const got = { missing: r.r9.missing.length, stale: r.r9.stale.length, panels: r.r9.panels, blankPanels: r.r9.blankPanels };
            const want = { missing: fx.expectR9.missing, stale: fx.expectR9.stale, panels: fx.expectR9.panels, blankPanels: fx.expectR9.blankPanels };
            const ok9 = JSON.stringify(got) === JSON.stringify(want);
            if (!ok9) failed++;
            console.log(`  ${ok9 ? '✓' : '✗'} R9 面板说明 ${JSON.stringify(got)}（期望 ${JSON.stringify(want)}）`
                + (ok9 ? '' : ` ${JSON.stringify({ missing: r.r9.missing, stale: r.r9.stale })}`));
            if (/INERT/.test(fx.dashboard || '')) {
                // 判别力自证：把 description 摘掉，红因必须跟着变（否则 R9 只是在数面板，不在看说明）
                const bare = reconcile(scratchRepo({ ...fx, dashboard: fx.dashboard.replace(/,"description":"[^"]*"/, '') }));
                const bites = want.stale > 0
                    ? bare.r9.stale.length === 0                     // 反向样本：摘掉说明，"腐烂"这条就不该再响
                    : bare.r9.missing.length > 0;                    // 正向样本：摘掉说明，"没说明"必须报出来
                console.log(`  ${bites ? '✓' : '✗'} 变异（摘掉 description）后 R9 红因随之改变：missing=${bare.r9.missing.length} stale=${bare.r9.stale.length}`);
                if (!bites) failed++;
            }
        }
        if (fx.expectR10) {
            const got = {
                rows: r.r10.rows.length, mismatch: r.r10.mismatch.length,
                uncovered: r.r10.uncovered.length, noGateRule: r.r10.noGateRule.length, noRows: r.r10.noRows ? 1 : 0,
            };
            const want = {
                rows: fx.expectR10.rows, mismatch: fx.expectR10.mismatch, uncovered: fx.expectR10.uncovered,
                noGateRule: fx.expectR10.noGateRule, noRows: fx.expectR10.noRows,
            };
            const ok10 = JSON.stringify(got) === JSON.stringify(want);
            if (!ok10) failed++;
            console.log(`  ${ok10 ? '✓' : '✗'} R10 阈值口径 ${JSON.stringify(got)}（期望 ${JSON.stringify(want)}）`
                + (ok10 ? '' : ` ${JSON.stringify({ mismatch: r.r10.mismatch, uncovered: r.r10.uncovered, noGateRule: r.r10.noGateRule })}`));
            if (want.mismatch === 0 && want.rows > 0 && want.uncovered === 0 && want.noGateRule === 0) {
                // 判别力自证：把 Max 改掉，这条绿必须翻红（否则 R10 只是把两边各读一遍）。
                // 只在"这一行确实配到了可比常数"的样本上做——uncovered / noGateRule 两类样本本来就比不出数，
                // 拿它们跑变异只会得到"变异不生效"的假失败。
                const moved = reconcile(scratchRepo({ ...fx, gates: fx.gates.replace(/Max = ([0-9.]+)/, 'Max = 0.037') }));
                console.log(`  ${moved.r10.mismatch.length ? '✓' : '✗'} 变异（改门禁 Max）后 R10 应报不一致：${JSON.stringify(moved.r10.mismatch)}`);
                if (!moved.r10.mismatch.length) failed++;
            }
        }
        if (fx.expectR11) {
            const got = {
                deadDoc: r.r11.deadDoc.length, undocumented: r.r11.undocumented.length,
                noSection: r.r11.noSection ? 1 : 0,
                doc: new Set(r.r11.docNames).size, rule: new Set(r.r11.ruleNames).size,
            };
            const want = {
                deadDoc: fx.expectR11.deadDoc, undocumented: fx.expectR11.undocumented, noSection: fx.expectR11.noSection,
                doc: fx.expectR11.doc, rule: fx.expectR11.rule,
            };
            const ok11 = JSON.stringify(got) === JSON.stringify(want);
            if (!ok11) failed++;
            console.log(`  ${ok11 ? '✓' : '✗'} R11 处置表对齐 ${JSON.stringify(got)}（期望 ${JSON.stringify(want)}）`
                + (ok11 ? '' : ` ${JSON.stringify({ deadDoc: r.r11.deadDoc, undocumented: r.r11.undocumented })}`));
            if (want.deadDoc === 0 && want.doc > 0 && want.rule > 0) {
                // 判别力自证：把表里唯一那个告警名改成规则里不存在的鬼名字，这条绿必须翻红。
                // 不做这一步的话，R11 完全可以靠"两边各读一遍、返回值恒空"伪装成通过。
                const moved = reconcile(scratchRepo({ ...fx, obs: fx.obs.replace(/V2Fixture/g, 'V2GhostRenamed') }));
                console.log(`  ${moved.r11.deadDoc.length ? '✓' : '✗'} 变异（改处置表告警名）后 R11 应报死引用：${JSON.stringify(moved.r11.deadDoc)}`);
                if (!moved.r11.deadDoc.length) failed++;
            }
        }
        if (fx.expectR12) {
            const got = {
                rules: r.r12.rules, ok: r.r12.ok, missing: r.r12.missing.length,
                brokenPath: r.r12.brokenPath.length, brokenAnchor: r.r12.brokenAnchor.length,
                notNamed: r.r12.notNamed.length,
            };
            const ok12 = JSON.stringify(got) === JSON.stringify(fx.expectR12);
            if (!ok12) failed++;
            console.log(`  ${ok12 ? '✓' : '✗'} R12 反向指针 ${JSON.stringify(got)}（期望 ${JSON.stringify(fx.expectR12)}）`
                + (ok12 ? '' : ` ${JSON.stringify({ missing: r.r12.missing, brokenPath: r.r12.brokenPath, brokenAnchor: r.r12.brokenAnchor, notNamed: r.r12.notNamed })}`));
            if (fx.expectR12.ok === 1 && fx.alerts.includes('#v2-alert-runbook')) {
                // 判别力自证：锚点改成文档里不存在的一个，这条绿必须翻成 brokenAnchor。
                // 少了这一步，"路径存在就算走得通"也能伪装成 ok=1。
                // 只对"用显式 id"的样本跑：另一条 ok=1 样本用的是标题 slug，换掉它不等于换掉它的锚点
                // ——无效变异会被记成"判据不敏感"，那是跑具的错不是量具的错。
                const moved = reconcile(scratchRepo({ ...fx, alerts: fx.alerts.replace('#v2-alert-runbook', '#anchor-gone') }));
                console.log(`  ${moved.r12.brokenAnchor.length ? '✓' : '✗'} 变异（改锚点）后 R12 应报锚点解析不到：${JSON.stringify(moved.r12.brokenAnchor)}`);
                if (!moved.r12.brokenAnchor.length) failed++;
            }
            if (fx.expectR12.ok === 1 && fx.alerts.includes('rporto')) {
                // 标题 slug 那条样本的变异：把 slug 里的词改掉，必须翻成 brokenAnchor
                // （只证"能认"不证"会拒"，等于给了个逢锚点必过的判据）。
                const moved = reconcile(scratchRepo({ ...fx, alerts: fx.alerts.replace('rporto', 'rpxto') }));
                console.log(`  ${moved.r12.brokenAnchor.length ? '✓' : '✗'} 变异（改掉标题 slug）后 R12 应报锚点解析不到：${JSON.stringify(moved.r12.brokenAnchor)}`);
                if (!moved.r12.brokenAnchor.length) failed++;
            }
        }
        if (fx.expectR13) {
            const got = {
                receivers: new Set(r.r13.receivers).size, dangling: r.r13.danglingReceiver.length,
                orphan: r.r13.orphanReceiver.length, dead: r.r13.deadAlertName.length,
                unknownSev: r.r13.unknownSeverity.length, missing: r.r13.missing ? 1 : 0,
                unknownHost: r.r13.unknownHost.length,
            };
            const ok13 = JSON.stringify(got) === JSON.stringify(fx.expectR13);
            if (!ok13) failed++;
            console.log(`  ${ok13 ? '✓' : '✗'} R13 告警路由 ${JSON.stringify(got)}（期望 ${JSON.stringify(fx.expectR13)}）`
                + (ok13 ? '' : ` ${JSON.stringify({ dangling: r.r13.danglingReceiver, dead: r.r13.deadAlertName, unknownSev: r.r13.unknownSeverity })}`));
            if (fx.expectR13.dead === 0 && fx.expectR13.receivers === 1) {
                // 判别力自证：把抑制里那个真存在的告警名换成鬼名字，必须翻成 deadAlertName
                const moved = reconcile(scratchRepo({ ...fx, am: fx.am.replace('V2Fixture', 'V2GhostFromAmtool') }));
                console.log(`  ${moved.r13.deadAlertName.length ? '✓' : '✗'} 变异（改 alertname 匹配器）后 R13 应报死名字：${JSON.stringify(moved.r13.deadAlertName)}`);
                if (!moved.r13.deadAlertName.length) failed++;
            }
        }
        if (fx.expectR14) {
            const got = {
                items: r.r14.items, steppedPanels: r.r14.steppedPanels,
                missingPanel: r.r14.missingPanel.length, stepDrift: r.r14.stepDrift.length,
                undocumented: r.r14.undocumented.length, redNotPaged: r.r14.redNotPaged.length,
                noRedRule: r.r14.noRedRule.length, titleDrift: r.r14.titleDrift.length, listItems: r.r14.listItems, unparsed: r.r14.unparsed.length,
                unshaped: r.r14.unshaped.length,
            };
            const ok14 = JSON.stringify(got) === JSON.stringify(fx.expectR14);
            if (!ok14) failed++;
            console.log(`  ${ok14 ? '✓' : '✗'} R14 看板档位/§5/规则常数 ${JSON.stringify(got)}（期望 ${JSON.stringify(fx.expectR14)}）`
                + (ok14 ? '' : ` ${JSON.stringify({ missing: r.r14.missingPanel, drift: r.r14.stepDrift, undoc: r.r14.undocumented, notPaged: r.r14.redNotPaged })}`));
            if (fx.r14Mutate) {
                // 判别力自证：面板与文档两侧都要有牙（只在标了 r14Mutate 的那条一致样本上跑，
                // 其余样本的形状各不相同，拿同一套替换去戳它们会造出"变异没生效"的假失败）。
                const dash = JSON.parse(fx.dashboard);
                const steps = dash.panels[0].thresholds.steps.filter((s) => s.value != null);
                const last = steps[steps.length - 1].value;
                const movedPanel = reconcile(scratchRepo({
                    ...fx,
                    dashboard: JSON.stringify(dash).replace(`"value":${last}`, `"value":${last - 1}`)
                        .replace(`"value": ${last}`, `"value": ${last - 1}`),
                }));
                const bitesPanel = movedPanel.r14.stepDrift.length > 0;
                    // 文档侧：把 §5 第一个档位数字改掉（断言真的改到了，否则这条自证是空跑）
                const docBefore = fx.obs;
                const movedObs = docBefore.replace(/([0-9]+)( 黄| 红| 橙)/, (m, n, c) => `${Number(n) + 7}${c}`);
                if (movedObs === docBefore) {
                    console.log('  ✗ R14 变异（§5 改数）没有命中任何数字——这条自证是空跑');
                    failed++;
                }
                const movedDoc = reconcile(scratchRepo({ ...fx, obs: movedObs }));
                const bitesDoc = movedDoc.r14.stepDrift.length > 0;
                console.log(`  ${bitesPanel ? '✓' : '✗'} 变异（面板把 ${last} 档改成 ${last - 1}）后 R14 应报漂移：${JSON.stringify(movedPanel.r14.stepDrift)}`);
                console.log(`  ${bitesDoc ? '✓' : '✗'} 变异（§5 改一个数）后 R14 应报漂移：${JSON.stringify(movedDoc.r14.stepDrift)}`);
                // 第三、四发：标题里冒出一个哪都没出现的数 / 多一条读不进来的编号读数
                const tD = JSON.parse(fx.dashboard); tD.panels[0].title = 'p1（>4200 破 RPO）';
                const movedTitle = reconcile(scratchRepo({ ...fx, dashboard: JSON.stringify(tD) }));
                const bitesTitle = movedTitle.r14.titleDrift.length > 0;
                const NL = String.fromCharCode(10);   // 用现取的换行符，不靠字面量转义（上一轮两次栽在嵌套转义上）
                const escaped = fx.obs.replace(NL + NL + '## 6. 下一节', NL + '5. `feige_v2_fixture_escape` 十分钟增量超过 3 条就必须归零' + NL + NL + '## 6. 下一节');
                if (escaped === fx.obs) { console.log('  ✗ R14 变异（加一条散文读数）没命中——锚点形状变了'); failed++; }
                const movedEscape = reconcile(scratchRepo({ ...fx, obs: escaped }));
                const bitesEscape = movedEscape.r14.unparsed.length > 0;
                // 第五发（本轮 A/B 的固化）：把那条编号读数原位改成 `-` 项目符号——五项比较全过，
                // 只有形状判据会红。committed HEAD 在这里 exit 0，所以这条变异必须先证明旧判据不响。
                const shaped = fx.obs.replace(NL + '1. ', NL + '- ');
                if (shaped === fx.obs) { console.log('  ✗ R14 变异（编号行改成项目符号）没命中——夹具 §5 形状变了'); failed++; }
                const movedShape = reconcile(scratchRepo({ ...fx, obs: shaped }));
                const legacyBlind = movedShape.r14.missingPanel.length + movedShape.r14.stepDrift.length
                    + movedShape.r14.undocumented.length + movedShape.r14.redNotPaged.length
                    + movedShape.r14.titleDrift.length + movedShape.r14.unparsed.length === 0;
                const bitesShape = movedShape.r14.unshaped.length > 0 && movedShape.r14.listItems === 0 && legacyBlind;
                console.log(`  ${bitesTitle ? '✓' : '✗'} 变异（标题加一个哪都没出现的 4200）后应报 titleDrift：${JSON.stringify(movedTitle.r14.titleDrift)}`);
                console.log(`  ${bitesEscape ? '✓' : '✗'} 变异（§5 多一条写进散文的编号读数）后应报 unparsed：${JSON.stringify(movedEscape.r14.unparsed)}`);
                console.log(`  ${bitesShape ? '✓' : '✗'} 变异（那条读数改成 '-'，分母掉到 ${movedShape.r14.listItems}/${movedShape.r14.items}）后应只有 unshaped 报：${JSON.stringify(movedShape.r14.unshaped)}`);
                if (!bitesPanel || !bitesDoc || !bitesTitle || !bitesEscape || !bitesShape) failed++;
            }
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
        { id: 'R5 外部 v2_* 指标也必须逐名绑定',
          doc: listed(['v2_backup_size_bytes', 'v2_login_limit']),
          base: ['v2_backup_size_bytes', 'v2_login_limit'], expectMissing: [], expectExtra: [] },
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
    console.log('--self-test 通过（R1–R14 各有承重样本，另有12类变异自证：改发射名 / 删数据源 uid 行 / 摘面板 description / 改门禁 Max / 改处置表告警名 / 改 runbook 锚点 / 改 alertname 匹配器 / 改看板档位 / 改 §5 声明的数 / 改面板标题里的比较号 / 给 §5 加一条读不进来的编号读数 / 把 §5 那条编号读数改成 \'-\' 项目符号）');
}

if (process.argv.includes('--self-test')) {
    selfTest();
} else {
    const r = reconcile(REPO);
    console.log(`消费面点名 ${r.ref.size} 个 · 发射面 ${r.em.size} 个名字（${r.javaCount} 个 src/main java 里有 ${r.instrumented} 个碰 Micrometer）`
        + ` · 基线登记 ${Object.keys(KNOWN_UNEMITTED).length} 个已知缺口 · 现读缺口 ${r.gaps.length} 个`);
    if (r.ref.size === 0) { console.error('分母为 0：消费面一个名字都没读到，判定无效'); process.exit(1); }
    if (r.r7.queries === 0) {
        // 看板被清空/改名时 R7 会"零引用全绿"，那和没检查一样，所以把分母本身当判定前提
        console.error('分母为 0：docker-v2/monitoring/grafana/dashboards 下一条面板查询都没读到，R7 判定无效');
        process.exit(1);
    }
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
    for (const k of r.r7.unnamed) console.error(`R7 看板引用的数据源只有 name 没有 uid（Grafana 随机发号 ⇒ 面板必然 "Data source not found"）：${k}`);
    for (const k of r.r7.nameAsUid) console.error(`R7 看板把数据源 name 当 uid 引用（该数据源已显式声明 uid，请改看板）：${k}`);
    for (const k of r.r7.unknown) console.error(`R7 看板引用的数据源 uid 在 provisioning 里不存在：${k}`);
    for (const k of r.r7.unused) console.error(`R7 provisioning 声明了 uid 却没有面板引用它（改名没同步看板？）：${k}`);
    for (const k of r.r7.broken) console.error(`R7 看板 JSON 解析失败，无法核对数据源绑定：${k}`);
    for (const k of r.r8.denominator) console.error(`R8 ${k}`);
    for (const k of r.r8.badHost) console.error(`R8 抓取目标的主机名在 compose 里不存在：${k}`);
    for (const k of r.r8.badPort) console.error(`R8 抓取目标的端口没有被该服务 expose/ports：${k}`);
    for (const k of r.r8.ruleProblems) console.error(`R8 规则文件装载面断裂：${k}`);
    for (const k of r.r8.dashProblems) console.error(`R8 看板供给面断裂：${k}`);
    for (const k of r.r8.dsProblems) console.error(`R8 Grafana 数据源 url 指向不通：${k}`);
    for (const k of r.r9.missing) console.error(`R9 面板引用了空白指标却没有逐名说明（值班只会看到 No data）：${k}`);
    for (const k of r.r9.stale) console.error(`R9 面板 description 里的 INERT 说明已不成立，请删掉或改名：${k}`);
    if (r.r10.noRows) console.error('R10 发布门禁表里一行 Metric/Max 都没读到（形状变了？判定无效）');
    for (const k of r.r10.mismatch) console.error(`R10 门禁与告警的阈值口径不一致：${k}`);
    for (const k of r.r10.noGateRule) console.log(`R10 提示：${k}`);
    for (const k of r.r10.uncovered) console.log(`R10 提示：${k}（挡发布用它在、但没有任何告警会因此喊人——确认这是有意的）`);
    if (r.r11.noSection) console.error('R11 OBSERVABILITY 里没有 §4 处置表这一节，告警与处置动作无从对齐');
    for (const k of r.r11.deadDoc) console.error(`R11 处置表点了规则里不存在的告警名（值班照表找不到这条告警）：${k}`);
    if (r.r11.undocumented.length) {
        console.log(`R11 提示：${r.r11.undocumented.length} 条告警在 §4 处置表的第一格里没有名字（会响但没有"要不要关写入口"这一列可依）。`
            + `补一行，或在 §4 里写明它共用哪一行（k8s 的 V2Gate* 就是这样挂在映射表里的）——只写在别处不算，`
            + `因为 R12 要求规则的 runbook 落点就在 §4：`);
        for (const k of r.r11.undocumented) console.log(`  ${k}`);
    }
    for (const k of r.r12.missing) console.error(`R12 规则没有 runbook 指针（告警推到 IM 之后无路可走）：${k}`);
    for (const k of r.r12.brokenPath) console.error(`R12 runbook 指向不存在的文件：${k}`);
    for (const k of r.r12.brokenAnchor) console.error(`R12 runbook 锚点解析不到：${k}`);
    for (const k of r.r12.notNamed) console.error(`R12 runbook 落点没有点名这条告警（指针走得通但到不了处置）：${k}`);
    if (r.r13.missing) console.error('R13 没有 docker-v2/monitoring/alertmanager.yml —— 告警装载了却没有任何路由');
    for (const k of r.r13.danglingReceiver) console.error(`R13 路由引用了未声明的接收器（Alertmanager 会拒绝启动）：${k}`);
    for (const k of r.r13.deadAlertName) console.error(`R13 匹配器点了规则里不存在的告警名（这条路由/抑制永远不命中，且没有日志）：${k}`);
    for (const k of r.r13.unknownSeverity) console.error(`R13 匹配器用了规则里从未出现的 severity 值（整条子路由空转）：${k}`);
    if (r.r13.orphanReceiver.length) console.log(`R13 提示：${r.r13.orphanReceiver.length} 个接收器没有任何路由指向它：${r.r13.orphanReceiver.join(' ')}`);
    if (r.r13.unknownHost.length) console.log(`R13 提示：webhook 指向 compose 里没有的主机 ${r.r13.unknownHost.join(' ')} —— `
        + `生产配置应使用 compose 内的 alertbridge；外部 IM 凭据必须通过环境变量注入并在 staging 实测。`);
    if (r.r7.templated.length) {
        console.log(`R7 提示：${r.r7.templated.length} 条查询用变量引用数据源，不判定 uid（逐条列出）：`);
        for (const k of r.r7.templated) console.log(`  ${k}`);
    }
    if (!r.r14.items) console.error('R14 OBSERVABILITY §5 的读数单里一条"反引号点名指标 + 档位数字"都没读到'
        + '（节被删了或形状变了）——这不当成"看板与文档一致"，判定无效');
    for (const k of r.r14.missingPanel) console.error(`R14 §5 点名的读数在看板上没有对应面板（窗口里照着单子找不到那一格屏）：${k}`);
    for (const k of r.r14.stepDrift) console.error(`R14 看板颜色档与 §5 声明的数不一致：${k}`);
    for (const k of r.r14.undocumented) console.error(`R14 面板配了阈值档但 §5 没有这条读数（盯屏的人没有出处可依）：${k}`);
    for (const k of r.r14.redNotPaged) console.error(`R14 §5 的红档与告警规则常数不是同一个数：${k}`);
    for (const k of r.r14.noRedRule) console.log(`R14 提示：${k}`);
    for (const k of r.r14.titleDrift) console.error(`R14 面板标题里的阈值数与其余抄本不一致（第五处手抄）：${k}`);
    for (const k of r.r14.unparsed) console.error(`R14 §5 有一条编号读数我读不进去（分母会静默少一，判红不判跳过）：${k}`);
    for (const k of r.r14.unshaped) console.error(`R14 §5 有一条读数落在编号列表形状外（比较照样过，但分母数不到它，加减读数从此不会让它变红）：${k}`);
    const bad = {
        R4: r.newGaps.length + r.staleBaseline.length,
        R5: r5.missing.length + r5.extra.length + (r5.noSection ? 1 : 0),
        R6: r.r6.missing.length + r.r6.stale.length,
        R7: r.r7.unnamed.length + r.r7.nameAsUid.length + r.r7.unknown.length + r.r7.unused.length + r.r7.broken.length,
        R8: r.r8.badHost.length + r.r8.badPort.length + r.r8.ruleProblems.length
            + r.r8.dashProblems.length + r.r8.dsProblems.length + r.r8.denominator.length,
        R9: r.r9.missing.length + r.r9.stale.length,
        R10: r.r10.mismatch.length + (r.r10.noRows ? 1 : 0),
        R11: r.r11.deadDoc.length + (r.r11.noSection ? 1 : 0),
        R12: r.r12.missing.length + r.r12.brokenPath.length + r.r12.brokenAnchor.length + r.r12.notNamed.length,
        R13: (r.r13.missing ? 1 : 0) + r.r13.danglingReceiver.length + r.r13.deadAlertName.length
            + r.r13.unknownSeverity.length,
        R14: (r.r14.items ? 0 : 1) + r.r14.missingPanel.length + r.r14.stepDrift.length
            + r.r14.undocumented.length + r.r14.redNotPaged.length + r.r14.titleDrift.length
            + r.r14.unparsed.length + r.r14.unshaped.length,
    };
    if (Object.values(bad).some((n) => n)) {
        console.error(`按规则计的红数：${Object.entries(bad).filter(([, n]) => n).map(([k, n]) => `${k}=${n}`).join(' ')}`);
        console.error('指标发射面对账失败。缺口侧：补发射点或在 KNOWN_UNEMITTED 登记 owner；规则侧：补/删 `# INERT`；'
            + '看板侧：把 provisioning 的 uid 与面板引用改到一致、空白指标在面板 description 里逐名点名、'
            + '阈值档与 OBSERVABILITY §5 的读数单改到同一组数（改哪一侧都行，但两边必须同时改）；'
            + '接线侧：把 prometheus.yml / provisioning 与 docker-compose.yml 的服务名、端口、挂载点对齐（每条报错都写了修法）。');
        process.exit(1);
    }
    console.log(`通过：缺口与基线逐名一致（${r.gaps.length} 个），告警/看板/发布门禁没有清单外的空白指标`
        + `；${r.r6.total} 条告警规则逐条核过，引用缺口的都已标 # INERT`
        + `；看板 ${r.r7.panels} 面板 / ${r.r7.queries} 条查询引用的数据源 uid 全部显式声明（${r.r7.referenced.join('、') || '无引用'}）`
        + `；${r.r9.blankPanels}/${r.r9.panels} 个面板引用空白指标，description 已逐个点名`
        + `；R10 发布门禁 ${r.r10.rows.length} 行的 Max 都能在告警表达式里找到同一个数`
        + `；R11 处置表点的 ${new Set(r.r11.docNames).size} 个告警名全部存在于规则文件，`
        + `${r.r11.undocumented.length ? `${r.r11.undocumented.length} 条规则未入表（见上方提示）` : `${new Set(r.r11.ruleNames).size} 条规则也都在表里（含 k8s 副本的共用映射）`}`
        + `；R12 ${r.r12.rules} 条规则各自的 runbook 指针路径、锚点、落点逐条走通`
        + `；R13 alertmanager 的 ${new Set(r.r13.referenced).size} 个接收器引用、`
        + `${new Set(r.r13.alertNames).size} 个 alertname 匹配器、${new Set(r.r13.severities).size} 个 severity 值全部落在规则面上`
        + `；R14 §5 的 ${r.r14.items}/${r.r14.listItems} 条编号读数全部读进且都落在编号行上、与看板 ${r.r14.steppedPanels} 个带档位的面板逐档相等，标题里的比较号也一并核过`
        + `（红档与规则常数同一口径，${r.r14.noRedRule.length} 条无规则指标只提示）`);
    console.log(`　R8 接线：${r.r8.serviceCount} 个 compose 服务 ↔ ${r.r8.targets.length} 条抓取/告警目标`
        + `（主机名与端口逐条对上）· ${r.r8.ruleGlobs.length} 条 rule_files glob 有挂载且有非空文件`
        + ` · ${r.r8.dashPaths.length} 个 provider path 挂上且有看板 · ${r.r8.dsUrls.length} 个数据源 url 指向真服务`);
}
