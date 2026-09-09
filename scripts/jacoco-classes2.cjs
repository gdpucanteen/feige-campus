const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
// 每个 class 块：<class name="X" ...> ... </class>
const blocks = [...xml.matchAll(/<class name="([^"]+)"[^>]*>([\s\S]*?)<\/class>/g)];
let cm = 0, cc = 0, n = 0;
const rows = [];
for (const b of blocks) {
  const body = b[2];
  // 去掉 <method>...</method> 段后剩余的 INSTRUCTION counter 即 class 级
  const stripped = body.replace(/<method[\s\S]*?<\/method>/g, '');
  const mm = stripped.match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/);
  if (!mm) continue;
  const missed = +mm[1], covered = +mm[2];
  cm += missed; cc += covered; n++;
  rows.push({ name: b[1], missed, covered });
}
console.log('classes with counters=' + n + ' sum miss=' + cm + ' cov=' + cc + ' pct=' + (100 * cc / (cm + cc)).toFixed(4));
rows.sort((a, b) => b.missed - a.missed);
for (const r of rows.slice(0, 40)) {
  console.log(String(r.missed).padStart(5) + ' ' + String(r.covered).padStart(6) + ' ' + (100 * r.covered / (r.missed + r.covered)).toFixed(2).padStart(6) + '%  ' + r.name);
}
