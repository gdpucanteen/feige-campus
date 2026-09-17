// 全量方法级缺失（修正版）：跳过自闭合 class 标签
const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const chunks = xml.split('<class ');
const rows = [];
for (const ch of chunks) {
  if (!ch.startsWith('name="')) continue;
  const tagEnd = ch.indexOf('>');
  if (tagEnd < 0) continue;
  const tag = ch.substring(0, tagEnd);
  if (tag.endsWith('/')) continue; // 自闭合，无方法
  const nameM = tag.match(/^name="([^"]+)"/);
  if (!nameM) continue;
  const cls = nameM[1];
  const body = ch.substring(tagEnd + 1);
  const methods = [...body.matchAll(/<method name="([^"]+)" desc="([^"]+)" line="(\d+)">([\s\S]*?)<\/method>/g)];
  for (const mm of methods) {
    const cnt = mm[4].match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/);
    if (!cnt) continue;
    const missed = +cnt[1];
    if (missed <= 0) continue;
    rows.push({ cls, method: mm[1], line: mm[3], missed, covered: +cnt[2] });
  }
}
rows.sort((a, b) => b.missed - a.missed);
let sum = 0;
for (const r of rows) sum += r.missed;
console.log('methods with misses=' + rows.length + ' total miss=' + sum);
const limit = process.argv[3] ? Number(process.argv[3]) : 200;
for (const r of rows.slice(0, limit)) {
  console.log(String(r.missed).padStart(3) + '  ' + r.cls.split('/').pop() + '.' + r.method + ' (L' + r.line + ')');
}
