const fs = require('fs');
const p = process.argv[2];
const s = fs.readFileSync(p, 'utf8');
const ms = [...s.matchAll(/<counter type="INSTRUCTION" missed="(\d+)" covered="(\d+)"/g)];
const m = ms[ms.length - 1];
const miss = +m[1], cov = +m[2];
console.log('missed=' + miss + ' covered=' + cov + ' total=' + (miss + cov) + ' pct=' + (100 * cov / (miss + cov)).toFixed(4));
