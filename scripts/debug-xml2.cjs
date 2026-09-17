const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const blocks = [...xml.matchAll(/<class name="([^"]+)"[^>]*>([\s\S]*?)<\/class>/g)];
const names = blocks.map(b => b[1]);
console.log(names.filter(n => n.includes('config')).join('\n'));
