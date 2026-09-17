// line-check.cjs <xml> <sourcefileName> <line1,line2,...>
const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const name = process.argv[3];
const lines = process.argv[4].split(',').map(Number);
const start = xml.indexOf('sourcefile name="' + name + '"');
if (start < 0) { console.log('sourcefile not found: ' + name); process.exit(0); }
const seg = xml.substring(start);
const end = seg.indexOf('</sourcefile>');
const body = seg.substring(0, end);
const re = /line nr="(\d+)" mi="(\d+)" ci="(\d+)" mb="(\d+)" cb="(\d+)"/g;
let m; const map = new Map();
while ((m = re.exec(body)) !== null) map.set(Number(m[1]), m);
for (const w of lines) {
  const f = map.get(w);
  console.log(w + ': ' + (f ? ('mi=' + f[2] + ' ci=' + f[3] + ' mb=' + f[4] + ' cb=' + f[5]) : 'N/A'));
}
