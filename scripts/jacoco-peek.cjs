const fs = require('fs');
const xml = fs.readFileSync(process.argv[2], 'utf8');
const i = xml.indexOf('<class name="com/feige/service/domain/user/service/SchoolService"');
const pre = xml.substring(0, i);
const pkg = pre.lastIndexOf('<package name=');
console.log(xml.substring(pkg, i + 60));
