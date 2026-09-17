const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const all = [...xml.matchAll(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/g)];
let m = 0, c = 0;
for (const a of all) { m += +a[1]; c += +a[2]; }
console.log('ALL counters sum: miss=' + m + ' cov=' + c);
// class 级 counter：`<class ...>...</class>` 中最后一个（非方法级）
const cls = [...xml.matchAll(/<class name="[^"]+"[^>]*>[\s\S]*?<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/><\/class>/g)];
let cm = 0, cc = 0;
for (const a of cls) { cm += +a[1]; cc += +a[2]; }
console.log('class-level sum: miss=' + cm + ' cov=' + cc + ' pct=' + (100 * cc / (cm + cc)).toFixed(4));
console.log('report: miss=1637 cov=55152 pct=' + (100 * 55152 / (55152 + 1637)).toFixed(4));
