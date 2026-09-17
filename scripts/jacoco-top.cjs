const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const blocks = xml.split('<class ');
const rows = [];
for (const b of blocks) {
  const m = b.match(/name="([^"]+)"/);
  if (!m) continue;
  const cm = b.match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/g);
  if (!cm) continue;
  const last = cm[cm.length - 1];
  const mm = last.match(/missed="(\d+)" covered="(\d+)"/);
  const miss = +mm[1], cov = +mm[2];
  if (miss > 40) rows.push({ miss, cov, total: miss + cov, name: m[1] });
}
rows.sort((a, b) => b.miss - a.miss);
for (const r of rows.slice(0, 50)) {
  console.log(String(r.miss).padStart(6) + ' ' + String(r.total).padStart(7) + ' ' + (r.cov * 100 / r.total).toFixed(1).padStart(6) + '% ' + r.name);
}
