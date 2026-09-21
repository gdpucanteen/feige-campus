#!/usr/bin/env node
/**
 * 告警投递面的一次性实证：`OBSERVABILITY.md` §8 要求切换窗口之前"留一次真实投递证据"，
 * 这个脚本就是那份证据的**可重跑版本**（而不是某人某次手工点出来的截图）。
 *
 * 它证明的是四件以前只是"写在文件里"的事：
 *   ① 仓里那份 `docker-v2/monitoring/alertmanager.yml` 真的能被 alertmanager v0.27.0 装载并对外答 `/api/v2/receivers`；
 *   ② 按 severity 分流**确实落到不同 webhook 路径**（critical → `/dingtalk/critical`，warning → `/dingtalk/default`），
 *      且 payload 里 `receiver` 与 `groupKey` 就是那两条子路由算出来的；
 *   ③ R12 钉的那条 `annotations.runbook_url` **真的会跟着告警走到出口**（在 payload 的 alerts[0].annotations 里）；
 *   ④ §8 里那句"`inhibit_rules` 的 `equal: []` 会抑制掉**所有** warning"不是推断：
 *      推一条 `V2BackendReadinessFailing` 之后，一条与后端可达性无关的 warning 的
 *      `/api/v2/alerts` 状态从 `active` 变成 `suppressed` 且 `inhibitedBy` 非空。
 *
 * 它**不**证明的事（别拿这个脚本当已接通）：
 *   · 真链路里 Prometheus 送的 `external_labels`（本脚本直接 POST 给 Alertmanager，不经 Prometheus）；
 *   · 真实的 IM 机器人收没收到（`alertbridge` 在这里是一个只记账的替身 sink，容器别名而已）；
 *   · webhook 的重试/限流行为。
 *
 * 用法：node scripts/v2/prove-alert-delivery.mjs        （需要 docker；跑完自己清场）
 * 只碰自己起的 `w7-am-*` 容器与网络，不碰共享的 `feige-v2-*` 栈。
 */
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';

const AM_FILE = process.env.W7_AM_FILE
    || new URL('../../docker-v2/monitoring/alertmanager.yml', import.meta.url).pathname.replace(/^\/(\w:)/, '$1');
const NET = 'w7-am-net', SINK = 'w7-alertbridge', AM = 'w7-alertmanager', PORT = 19093;
const BASE = `http://127.0.0.1:${PORT}`;
const sh = (...a) => execFileSync('docker', a, { encoding: 'utf8' });
// 清场时的失败是**预期内的**（容器/网络本来就不在），但 execFileSync 失败会把子进程 stderr 打到我们的 stderr 上
// —— 那样一次全绿的跑法开头会挂着两行 "Error response from daemon"，看起来像出事。这里显式吞掉。
const shQuiet = (...a) => execFileSync('docker', a, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function cleanup() {
    for (const c of [AM, SINK]) { try { shQuiet('rm', '-f', c); } catch (e) { /* 本来就没有 */ } }
    try { shQuiet('network', 'rm', NET); } catch (e) { }
}
cleanup();
sh('network', 'create', NET);

// sink：只记账的替身桥接。容器别名就叫 alertbridge —— 这正是 alertmanager.yml 里那个主机名。
const SINK_SRC = `
const http = require('http'), fs = require('fs');
const hits = [];
http.createServer((req, res) => {
  let b = ''; req.on('data', (c) => b += c);
  req.on('end', () => {
    try { hits.push({ path: req.url, at: new Date().toISOString(), body: JSON.parse(b || '{}') }); }
    catch (e) { hits.push({ path: req.url, at: new Date().toISOString(), parseError: String(e) }); }
    fs.writeFileSync('/tmp/hits.json', JSON.stringify(hits, null, 1));
    res.writeHead(200, { 'content-type': 'application/json' }); res.end('{}');
  });
}).listen(8060);
`;
sh('run', '-d', '--name', SINK, '--network', NET, '--network-alias', 'alertbridge',
    'node:24-alpine', 'node', '-e', SINK_SRC);
// 挂载路径与 compose 里 alertmanager 服务写的那条逐字一致（顺手把"清单说的挂载存在吗"也过一遍）
sh('run', '-d', '--name', AM, '--network', NET,
    '-v', `${AM_FILE}:/etc/alertmanager/alertmanager.yml:ro`,
    '-p', `127.0.0.1:${PORT}:9093`, '--entrypoint', '/bin/alertmanager',
    'prom/alertmanager:v0.27.0', '--config.file=/etc/alertmanager/alertmanager.yml', '--log.level=info');

let ok = true;
const say = (pass, msg) => { console.log(`${pass ? '✓' : '✗'} ${msg}`); if (!pass) ok = false };
const json = async (path) => (await fetch(BASE + path)).json();
const postAlert = async (a) => {
    const r = await fetch(`${BASE}/api/v2/alerts`, {
        method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify([a]),
    });
    if (!r.ok) throw new Error(`POST /api/v2/alerts → ${r.status}`);
};
const alertOf = (name) => ({
    startsAt: new Date().toISOString(), endsAt: new Date(Date.now() + 10 * 60000).toISOString(), ...name,
});

try {
    let ready = false;
    for (let i = 0; i < 60; i++) {
        try { if ((await fetch(`${BASE}/-/ready`)).ok) { ready = true; break; } } catch (e) { }
        await sleep(500);
    }
    say(ready, `Alertmanager v0.27.0（compose 里同一个镜像 tag）装载仓里那份配置后 /-/ready 通过`);

    // ① "在跑的就是仓里那份"——不能靠比原文：/api/v2/status 的 config.original 是**补全默认值并脱敏**后的
    //    再序列化结果（实测 `url: <secret>`，且从 1045 字节变成 1397 字节）。改成比语义：接收器集合 + 抑制规则在位。
    const declared = [...readFileSync(AM_FILE, 'utf8').matchAll(/^[ \t]*-[ \t]+name:[ \t]*['"]?([A-Za-z0-9_.-]+)/gm)]
        .map((m) => m[1]).sort();
    const live = (await json('/api/v2/receivers')).map((r) => r.name).sort();
    say(JSON.stringify(live) === JSON.stringify(declared) && live.length === 2,
        `/api/v2/receivers = ${JSON.stringify(live)}｜仓里声明的 = ${JSON.stringify(declared)}`);
    const st = await json('/api/v2/status');
    say(String(st.config.original).includes('V2BackendReadinessFailing'),
        `在跑的配置里确实带着那条抑制规则（config.original 已补全默认值，比原文没有意义：实测 webhook url 被显示成 <secret>）`);

    // ② / ③ 两条真规则的标签：critical 走 10s 子路由，warning 走默认 30s
    await postAlert(alertOf({
        labels: { alertname: 'V2LedgerImbalance', severity: 'critical', service: 'feige-v2' },
        annotations: {
            summary: '账本出现不平分录（5 分钟内 5 次）',
            runbook_url: 'docs/architecture-v2/OBSERVABILITY.md#v2-alert-runbook',
        },
    }));
    await postAlert(alertOf({
        labels: { alertname: 'V2RestoreDrillOverdue', severity: 'warning', service: 'feige-v2' },
        annotations: { summary: '距上次恢复演练 > 45 天' },
    }));
    const deadline = Date.now() + 90000;
    console.log('  … 轮询等投递（critical 子路由 group_wait 10s / 默认路由 30s；不写死 sleep，'
        + '否则一次 CI 慢就把这条判据晃成假红）');
    let hits = [], waited = 0;
    const t0 = Date.now();
    while (Date.now() < deadline) {
        await sleep(2000);
        try { hits = JSON.parse(sh('exec', SINK, 'cat', '/tmp/hits.json')); }
        catch (e) { hits = []; }
        if (hits.length >= 2) break;
    }
    waited = Math.round((Date.now() - t0) / 1000);
    if (!hits.length) console.log('  sink 里没有 /tmp/hits.json（一次都没收到）');
    say(hits.length >= 2, `替身桥接收到 ${hits.length} 次 webhook（耗时 ${waited}s；收到 0 次就是"投递面断了"，这条判据必须能红）`);
    const crit = hits.filter((h) => h.path === '/dingtalk/critical');
    const warn = hits.filter((h) => h.path === '/dingtalk/default');
    say(crit.length >= 1 && warn.length >= 1,
        `critical → /dingtalk/critical ${crit.length} 次｜warning → /dingtalk/default ${warn.length} 次`);
    const c0 = crit[0] && crit[0].body;
    say(!!(c0 && c0.receiver === 'v2-critical'), `payload.receiver = ${c0 ? c0.receiver : '(无)'}`);
    const ann = c0 && c0.alerts && c0.alerts[0] && c0.alerts[0].annotations;
    say(!!(ann && ann.runbook_url === 'docs/architecture-v2/OBSERVABILITY.md#v2-alert-runbook'),
        `R12 那条 runbook_url 跟着告警走到了出口：${ann && ann.runbook_url ? ann.runbook_url : '(没带到)'}`);
    console.log('  注：payload 里没有 external_labels（stack 那一格）——本脚本直接 POST 给 Alertmanager，'
        + '不经 Prometheus，而 external_labels 是 Prometheus 侧附上的。那一档仍未证。');

    // ④ 抑制的面
    const b = await json('/api/v2/alerts');
    const w0 = b.filter((a) => a.labels.alertname === 'V2RestoreDrillOverdue')[0];
    say(!!w0 && w0.status.state === 'active', `抑制之前那条 warning 的 state = ${w0 ? w0.status.state : '(查不到)'}`);
    await postAlert(alertOf({
        labels: { alertname: 'V2BackendReadinessFailing', severity: 'critical', service: 'feige-v2' },
        annotations: { summary: '后端 readiness 探针失败' },
    }));
    await sleep(3000);
    const a2 = await json('/api/v2/alerts');
    const w1 = a2.filter((a) => a.labels.alertname === 'V2RestoreDrillOverdue')[0];
    say(!!w1 && w1.status.state === 'suppressed' && (w1.status.inhibitedBy || []).length > 0,
        `readiness 告警活跃后，一条与后端可达性无关的 warning 变成 state=${w1 ? w1.status.state : '(查不到)'}`
        + `（inhibitedBy ${(w1 && w1.status.inhibitedBy || []).length} 条）⇒ §8 那句"equal: [] 抑制所有 warning"是实测，不是推断`);
    const critKept = a2.filter((x) => x.labels.alertname === 'V2LedgerImbalance')[0];
    say(!!critKept && critKept.status.state === 'active',
        `同一条 critical 没被抑制（state=${critKept ? critKept.status.state : '(查不到)'}）——target_matchers 只圈 warning`);
} finally {
    cleanup();
    const left = sh('ps', '-a', '--format', '{{.Names}}').trim().split('\n').filter((n) => n.startsWith('w7-'));
    const nets = sh('network', 'ls', '--format', '{{.Name}}').trim().split('\n').filter((n) => n === NET);
    say(!left.length && !nets.length, `清场：残留容器 ${left.length || 0} 个、网络 ${nets.length || 0} 个`);
}
process.exit(ok ? 0 : 1);
