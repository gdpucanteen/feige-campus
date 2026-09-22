// P-5 并发写路径探针（L6 半区：server-v2）——清扫轮用，可独立复跑
// 判据（approval 执行文档 2026-09-20 §8.1 P-5）：
//   ① 仓储层每条 UPDATE 要么携带乐观锁版本守卫（VERSION 进 .set/.where），
//      要么属于"事实追加/单写方状态机"类并在命中清单里逐条定性——不许存在无守卫的读改写。
//   ② 盘点 FOR UPDATE / SKIP LOCKED 的全部落点，与"判重后写入"路径对账。
// 分母：feige-infrastructure/src/main 下全部 *Repository.java 的 dsl.update( 调用点。
// 输出：命中清单（0 也是清单）。命中≠缺陷，逐条定性后才是结论。
import fs from 'node:fs';
import path from 'node:path';

const repo = process.argv[2] ?? '.';
const root = path.join(repo, 'server-v2', 'feige-infrastructure', 'src', 'main');
const files = [];
(function walk(d) {
  for (const e of fs.readdirSync(d, { withFileTypes: true })) {
    const p = path.join(d, e.name);
    if (e.isDirectory()) walk(p);
    else if (e.name.endsWith('Repository.java')) files.push(p);
  }
})(root);

let updateSites = 0, guarded = 0, hits = [];
let forUpdateSites = [];
for (const f of files) {
  const rel = path.relative(repo, f).split(path.sep).join('/');
  const lines = fs.readFileSync(f, 'utf8').split(/\r?\n/);
  lines.forEach((line, i) => {
    if (/FOR UPDATE|SKIP LOCKED/.test(line)) {
      forUpdateSites.push(`${rel}:${i + 1}`);
    }
  });
  const text = lines.join('\n');
  const re = /dsl\s*\.update\s*\(/g;
  let m;
  while ((m = re.exec(text)) !== null) {
    updateSites++;
    // 取 update( 起到下一个 .execute() 的窗口（最多 60 行）
    const startLine = text.slice(0, m.index).split('\n').length;
    const window = text.slice(m.index, m.index + 4000).split('\n').slice(0, 60).join('\n');
    const endIdx = window.search(/\.execute\s*\(/);
    const block = endIdx >= 0 ? window.slice(0, endIdx) : window;
    const hasVersionGuard = /VERSION|version\(\)|expectVersion|balanceAfter|attempts\s*\+\s*1|state\s*=/.test(block);
    if (hasVersionGuard) { guarded++; continue; }
    const whereIdx = block.search(/\.where\s*\(/);
    const wherePart = whereIdx >= 0 ? block.slice(whereIdx).split('\n').filter((l) => l.trim()).join(' ') : '(无 where)';
    hits.push({ site: `${rel}:${startLine}`, setPart: block.split('\n').slice(0, 3).join(' ⏎ '), wherePart: wherePart.slice(0, 400) });
  }
}

console.log(`[P-5] 运行时间戳: ${new Date().toISOString()}`);
console.log(`[P-5] 分母: *Repository.java ${files.length} 个 / dsl.update( 调用点 ${updateSites} 处`);
console.log(`[P-5] 带守卫（版本/状态/余额链/attempts 锚）: ${guarded} 处`);
console.log(`[P-5] FOR UPDATE / SKIP LOCKED 落点 ${forUpdateSites.length} 处:`);
forUpdateSites.forEach((s) => console.log(`   - ${s}`));
console.log(`[P-5] 无显式守卫的 UPDATE 命中 ${hits.length} 处（逐条定性，命中≠缺陷）:`);
hits.forEach((h) => console.log(`   - ${h.site}\n     SET: ${h.setPart}\n     WHERE: ${h.wherePart}`));
