const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const sub = process.argv[3];
// 兼容自闭合 <class .../> 与完整 <class ...>...</class>
const blocks = [...xml.matchAll(/<class name="([^"]+)"([^>]*?)(?:\/>|>([\s\S]*?)<\/class>)/g)];
for (const b of blocks) {
  if (sub && !b[1].includes(sub)) continue;
  console.log('== ' + b[1]);
  const body = b[3] || '';
  const ms = [...body.matchAll(/<method name="([^"]+)" desc="([^"]+)" line="(\d+)">([\s\S]*?)<\/method>/g)];
  for (const m of ms) {
    const cnt = m[4].match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/);
    if (!cnt) continue;
    const missed = +cnt[1];
    console.log('   ' + (missed ? 'MISS ' + String(missed).padStart(3) : '     ') + '  ' + m[1] + ' (L' + m[3] + ') cov=' + cnt[2]);
  }
}
