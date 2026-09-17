const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const cls = process.argv[3].replace(/\./g, '/');
const i = xml.indexOf('name="' + cls + '"');
console.log('idx', i);
if (i < 0) process.exit(0);
const seg = xml.substring(i, i + 600);
console.log(seg.substring(0, 600));
