// VC-178 一次性补丁：改掉 OBSERVABILITY.md 第 4 节引言里那句"PrometheusRule 只承载=是的项"的承诺。
// 按行前缀定位（全文匹配会被引号字形坑到），改完回看结果行。
const fs = require('fs');
const p = 'docs/architecture-v2/OBSERVABILITY.md';
const lines = fs.readFileSync(p, 'utf8').split('\n');
const i = lines.findIndex((line) => line.startsWith('`k8s-v2/base/service-monitor.yaml` 的 `PrometheusRule` 目前只承载'));
if (i < 0) { console.error('未找到引言首行'); process.exit(1); }
if (!lines[i + 1].startsWith('新增门禁规则必须两处同步')) { console.error('第二行不是预期的那句：' + lines[i + 1]); process.exit(1); }
const replacement = [
    '`k8s-v2/base/service-monitor.yaml` 的 `PrometheusRule` 承载的是**切换门禁子集**，但**它今天不等于本表标「是」的那些**：',
    '本表有 6 行标「是」（其中一行点名两条告警 ⇒ **7 条**），k8s 侧只有 **4 条** `V2Gate*`；缺的 3 条是',
    '`V2InboxPayloadConflict`、`V2DeadLetterOpen`、`V2DlqNotEmpty`，逐条理由与「要不要补」的待定见',
    '`docs/evidence/L8-exceptions-2026-09-21.md` X-11（补一条就是给生产加一个会关写入口的自动动作，需拍板，不由门禁擅自加）。',
    '两边**刻意不同名**（`V2TenantMismatchRate` ↔ `V2GateTenantMismatch`），所以对齐只能按「指标集合 + 阈值」做；',
    '新增门禁规则必须两处同步，否则 k8s 形态的门禁会静默缺判据 —— 这条对账由 `scripts/v2/check-metrics-contract.mjs` 的',
    '**C8** 机器核对：新增「是」行而 k8s 没有同一条判据会报红；豁免条目失效（其实已覆盖 / 指向已改名或删除的告警 / 无理由）同样报红。',
];
lines.splice(i, 2, ...replacement);
fs.writeFileSync(p, lines.join('\n'), { mode: 0o600 });
console.log('已替换第', i + 1, '行的两句为', replacement.length, '行');
console.log('--- 回看 ---');
console.log(fs.readFileSync(p, 'utf8').split('\n').slice(i - 1, i + replacement.length + 1).join('\n'));
