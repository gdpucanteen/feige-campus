// 打印带完整类名的方法级缺失
const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const chunks = xml.split('<class ');
const rows = [];
for (const ch of chunks) {
  if (!ch.startsWith('name="')) continue;
  const tagEnd = ch.indexOf('>');
  if (tagEnd < 0) continue;
  const tag = ch.substring(0, tagEnd);
  if (tag.endsWith('/')) continue;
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
for (const r of rows) {
  console.log(String(r.missed).padStart(3) + '  ' + r.cls + '.' + r.method + ' (L' + r.line + ')');
}
