const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const i = xml.indexOf('name="participate"');
if (i < 0) { console.log('not found'); process.exit(0); }
// 往回找最近的 <class name=
let j = xml.lastIndexOf('<class name=', i);
console.log('class start: ' + xml.substring(j, j + 200));
const tagEnd = xml.indexOf('>', j);
console.log('--- tail after method ---');
const k = xml.indexOf('</method>', i);
console.log(xml.substring(i - 30, k + 60));
