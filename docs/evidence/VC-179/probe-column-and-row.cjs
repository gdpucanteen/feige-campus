// 一次性复核探针：不写进交付，只用来确认 C7/C8 两处判据在真仓上的实际取数是否正确。
const fs = require('fs');
const doc = fs.readFileSync('docs/architecture-v2/OBSERVABILITY.md', 'utf8');

const slice = (marker) => {
    const start = doc.indexOf(marker);
    const next = doc.indexOf('\n## ', start + marker.length);
    return next < 0 ? doc.slice(start) : doc.slice(start, next);
};

console.log('=== C8：§4 的列取数');
const s4 = slice('## 4.');
const headerLine = s4.split(/\r?\n/).find((l) => /^\|\s*告警/.test(l));
const header = headerLine.split('|').map((c) => c.trim());
console.log('表头:', JSON.stringify(header));
console.log('按表头找到"是否关写入口"的下标 =', header.indexOf('是否关写入口'));
const rows = s4.split(/\r?\n/).filter((l) => /^\|\s*V2/.test(l));
const byIndex = rows.filter((l) => /是/.test((l.split('|')[4] || '').trim())).length;
console.log('数据行数 =', rows.length, '| 用 cells[4] 判"是"的行数 =', byIndex);

console.log('\n=== C7：§7 里"提到某指标"的行 vs 该指标自己的行');
const s7 = slice('## 7.');
for (const m of ['feige_v2_http_requests_total', 'feige_v2_content_reads_total', 'feige_v2_tenant_mismatch_total']) {
    const own = new RegExp('^\\|\\s*' + '`' + m + '`' + '\\s*\\|');
    const mentioning = s7.split(/\r?\n/).filter((r) => r.includes('`' + m + '`'));
    const ownRows = mentioning.filter((r) => own.test(r));
    console.log(m);
    console.log('   提到它的行数 =', mentioning.length, '| 其中它自己在首格 =', ownRows.length);
    mentioning.filter((r) => !own.test(r)).forEach((r) => console.log('   非本行：', r.slice(0, 96) + '…'));
}
