const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const needle = process.argv[3];
let i = 0, n = 0;
while ((i = xml.indexOf(needle, i)) !== -1) { n++; i += needle.length; }
console.log('occurrences of ' + needle + ': ' + n);
