// P-2 环境身份依赖探针（L6 半区：server-v2 全部 main+test）——清扫轮用，可独立复跑
// 判据（approval 执行文档 2026-09-20 §8.1 P-2）：断言/逻辑不得隐式依赖
//   检出目录名 / 用户名 / 机器名 / 平台默认字符集 / 换行符形态 / 本机绝对路径 / 本地 Locale。
// 命中≠缺陷：逐条定性（如"仅测试断言消息"），定性结论进 hit list。
import fs from 'node:fs';
import path from 'node:path';

const repo = process.argv[2] ?? '.';
const root = path.join(repo, 'server-v2');
const files = [];
(function walk(d) {
  for (const e of fs.readdirSync(d, { withFileTypes: true })) {
    if (e.name === 'target' || e.name === 'node_modules') continue;
    const p = path.join(d, e.name);
    if (e.isDirectory()) walk(p);
    else if (e.name.endsWith('.java')) files.push(p);
  }
})(root);

const patterns = [
  ['user.name/user.dir/user.home', /System\.getProperty\(\s*"(user\.(name|dir|home))"/],
  ['机器名/本机地址', /InetAddress\.getLocalHost|getHostName\(\)|ComputerName|HOSTNAME/],
  ['平台默认字符集 I/O', /new FileReader\(|new FileWriter\(|new PrintStream\((?!.*UTF)/],
  ['换行符形态依赖', /System\.lineSeparator\(\)|\\r\\n/],
  ['本地 Locale 依赖', /Locale\.getDefault|String\.toLocaleUpperCase|toLocaleLowerCase/],
  ['本机绝对路径', /[A-Z]:[\\/](Users|temp|Temp|workspace)/, ],
  ['用户目录引用', /~\/|\/home\/|\/Users\//],
];

let hits = [];
let checked = 0;
for (const f of files) {
  const rel = path.relative(repo, f).split(path.sep).join('/');
  const lines = fs.readFileSync(f, 'utf8').split(/\r?\n/);
  lines.forEach((line, i) => {
    checked++;
    for (const [name, re] of patterns) {
      if (re.test(line)) hits.push({ rule: name, site: `${rel}:${i + 1}`, line: line.trim().slice(0, 160) });
    }
  });
}

console.log(`[P-2] 运行时间戳: ${new Date().toISOString()}`);
console.log(`[P-2] 分母: server-v2 下 .java 文件 ${files.length} 个 / ${checked} 行`);
console.log(`[P-2] 命中 ${hits.length} 处（逐条定性，命中≠缺陷）:`);
hits.forEach((h) => console.log(`   - [${h.rule}] ${h.site}\n     ${h.line}`));
