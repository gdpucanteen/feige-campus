const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const sub = process.argv[3];
const maxLines = process.argv[4] ? +process.argv[4] : 40;
const blocks = [...xml.matchAll(/<class name="([^"]+)"([^>]*?)(?:\/>|>([\s\S]*?)<\/class>)/g)];
for (const b of blocks) {
  if (sub && !b[1].includes(sub)) continue;
  console.log('== ' + b[1]);
  const body = b[3] || '';
  const methods = [...body.matchAll(/<method name="([^"]+)" desc="([^"]+)" line="(\d+)">([\s\S]*?)<\/method>/g)];
  let shown = 0;
  for (const m of methods) {
    const cnt = m[4].match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/);
    if (!cnt || +cnt[1] === 0) continue;
    console.log('  MISS ' + cnt[1] + '  ' + m[1] + ' (L' + m[3] + ') cov=' + cnt[2]);
    const lines = [...m[4].matchAll(/<line nr="(\d+)" mi="(\d+)" ci="(\d+)"/g)];
    for (const ln of lines) {
      if (+ln[2] > 0) console.log('      L' + ln[1] + ' mi=' + ln[2] + ' ci=' + ln[3]);
    }
    shown++;
    if (maxLines && shown >= maxLines) break;
  }
}
