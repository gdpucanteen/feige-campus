const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const needle = 'name="com/feige/service/domain/user/service/SchoolService"';
const i = xml.indexOf(needle);
console.log('idx=' + i);
console.log(xml.substring(i, i + 220));
