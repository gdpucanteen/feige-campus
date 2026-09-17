const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const chunks = xml.split('<class ');
for (const ch of chunks) {
  if (!ch.startsWith('name="')) continue;
  const tagEnd = ch.indexOf('>');
  if (tagEnd < 0) continue;
  const tag = ch.substring(0, tagEnd);
  if (tag.endsWith('/')) continue;
  const nameM = tag.match(/^name="([^"]+)"/);
  if (!nameM) continue;
  const cls = nameM[1];
  if (!cls.includes('Lottery') && !cls.includes('SagaStep')) continue;
  const body = ch.substring(tagEnd + 1);
  const ms = [...body.matchAll(/<method name="([^"]+)" line="(\d+)">([\s\S]*?)<\/method>/g)];
  const bad = ms.filter(m => {
    const cnt = m[3].match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/);
    return cnt && +cnt[1] > 0;
  });
  if (bad.length) {
    console.log('== ' + cls);
    for (const m of bad) {
      const cnt = m[3].match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/);
      console.log('   miss ' + cnt[1] + ' ' + m[1] + ' (L' + m[2] + ')');
    }
  }
}
