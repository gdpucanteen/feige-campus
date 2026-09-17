const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const blocks = xml.split('<class ');
let cmiss = 0, ccov = 0;
for (const b of blocks) {
  const cm = b.match(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"\/>/g);
  if (!cm) continue;
  const last = cm[cm.length - 1];
  const mm = last.match(/missed="(\d+)" covered="(\d+)"/);
  cmiss += +mm[1]; ccov += +mm[2];
}
console.log('INSTRUCTION total=' + (cmiss + ccov) + ' covered=' + ccov + ' missed=' + cmiss + ' pct=' + (ccov * 100 / (cmiss + ccov)).toFixed(2) + '%');
