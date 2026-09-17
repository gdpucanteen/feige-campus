const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const sub = process.argv[3];
const m = [...xml.matchAll(/<sourcefile name="([^"]+)">([\s\S]*?)<\/sourcefile>/g)];
let count = 0;
for (const f of m) {
  if (sub && !f[1].includes(sub)) continue;
  const lines = [...f[2].matchAll(/<line nr="(\d+)" mi="(\d+)" ci="(\d+)"/g)];
  const miss = lines.filter(l => +l[2] > 0);
  if (miss.length === 0 && sub) { console.log('== ' + f[1] + ' : no missed lines'); continue; }
  console.log('== ' + f[1]);
  console.log('  missed: ' + miss.map(l => 'L' + l[1] + '(mi=' + l[2] + ')').join(', '));
  count++;
  if (count > 30) break;
}
