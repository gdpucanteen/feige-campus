/**
 * VC-175 收尾轮的取证工具：Markdown 表块列数对账。
 *
 * 为什么要有它：本目录多条证据把判据写进表格单元格，而单元格里出现裸竖线会把那一行撑成
 * 更多格（X-11 就因此把"数出行数"的判据变成匹配所有行）。人眼看不出来，git diff 也看不出来。
 *
 * 用法：
 *   node docs/evidence/VC-175/audit-table-cells.mjs <文件…>      # 逐文件报不自洽的表块
 *   node docs/evidence/VC-175/audit-table-cells.mjs --selftest   # 喂已知坏样本，断言能检出
 *
 * 口径：按"连续以 | 开头的行"切成表块，块内首行当表头，其余行格子数必须与表头一致。
 * 转义竖线 \| 不计为分隔符。
 */
import fs from 'node:fs';

const cellsOf = (line) => (line.match(/(?<!\\)\|/g) || []).length - 1;

/** 返回 [{file, startLine, header, offenders:[{line,cells}]}] */
export function findBadBlocks(files) {
    const bad = [];
    for (const f of files) {
        const lines = fs.readFileSync(f, 'utf8').split('\n');
        let block = [], start = 0;
        const flush = () => {
            if (block.length >= 2) {
                const counts = block.map(cellsOf);
                const off = counts
                    .map((c, i) => (c !== counts[0] ? { line: start + i, cells: c } : null))
                    .filter(Boolean);
                if (off.length) bad.push({ file: f, startLine: start, header: counts[0], offenders: off });
            }
            block = [];
        };
        lines.forEach((l, i) => {
            if (/^\s*\|/.test(l)) { if (!block.length) start = i + 1; block.push(l); }
            else flush();
        });
        flush();
    }
    return bad;
}

function selftest() {
    const good = '| a | b |\n|---|---|\n| 1 | 2 |\n| 3 | 4 |\n';
    // 已知坏样本：第三行多一格（裸竖线没转义时的真实形状）
    const bad = '| a | b |\n|---|---|\n| 1 | 2 | 3 |\n';
    // 已知坏样本：转义过的竖线不应被当成分隔符
    const escapedIsFine = '| a | b |\n|---|---|\n| x \\| y | 2 |\n';
    const cases = [
        ['干净 2 列表', good, 0],
        ['多一列的表行', bad, 1],
        ['转义竖线不误报', escapedIsFine, 0],
    ];
    let fail = 0;
    for (const [name, content, expect] of cases) {
        const tmp = `./.audit-table-cells.selftest.${process.pid}.md`;
        fs.writeFileSync(tmp, content, 'utf8');
        let got;
        try { got = findBadBlocks([tmp]).length; } finally { fs.rmSync(tmp, { force: true }); }
        const ok = got === expect;
        if (!ok) fail++;
        console.log(`${ok ? 'OK  ' : 'FAIL'} ${name}: 检出 ${got}（期望 ${expect}）`);
    }
    console.log(fail ? `自证失败 ${fail} 项` : '自证通过: 判据对"多一列"敏感、对转义竖线不误报');
    process.exit(fail ? 1 : 0);
}

const argv = process.argv.slice(2);
if (argv.includes('--selftest')) selftest();
if (!argv.length) {
    console.error('用法：node docs/evidence/VC-175/audit-table-cells.mjs <文件…> | --selftest');
    process.exit(2);
}
const bad = findBadBlocks(argv.filter((a) => !a.startsWith('--')));
for (const b of bad) {
    console.log(`${b.file}:${b.startLine} 表块列数不齐 表头=${b.header} -> ` +
        b.offenders.map((o) => `line${o.line}(=${o.cells})`).join(' '));
}
console.log(bad.length ? `BAD=${bad.length} 个表块` : `OK: ${argv.length} 个文件的表块列数全部自洽`);
process.exit(bad.length ? 1 : 0);
