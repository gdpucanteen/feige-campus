// 反空转验证：把三处加固逐一改回旧写法，确认对应的新自证用例**会红**。
// 一处改回旧写法仍然全绿 ⇒ 那条用例是装饰。（第一版就是这样：(b) 放错了节、(c) 只改回了一半。）
// 用法：node docs/evidence/VC-179/verify-anti-vacuity.cjs
const fs = require('fs');
const { spawnSync } = require('child_process');
const path = require('path');

const SRC = 'scripts/v2/check-metrics-contract.mjs';
// 锚点里带 \n，而**全新检出的树是 CRLF**（core.autocrlf=true）⇒ 不归一就会"锚点没命中"，
// 验证器在开发树绿、在干净树红。这个坑是我自己的工具踩的，不是被检物的。
const original = fs.readFileSync(SRC, 'utf8').replace(/\r\n/g, '\n');

const variants = [
    {
        name: '(a) 列下标写死（旧）',
        patches: [{
            from: "    const columnIndex = headerLine.split('|').map((cell) => cell.trim()).findIndex((cell) => cell.includes('关写入口'));",
            to: '    const columnIndex = 4; // 旧写法：不看表头，写死第 5 列',
        }],
    },
    {
        name: '(b) §7 按"提到"取行（旧）',
        patches: [{
            from: '    const ownRow = new RegExp(`^\\\\|\\\\s*\\`${metric}\\`\\\\s*\\\\|`);\n    return section7.split(/\\r?\\n/).filter((row) => ownRow.test(row));',
            to: '    return section7.split(/\\r?\\n/).filter((row) => row.includes(`\\`${metric}\\``)); // 旧写法：任何提到就算',
        }],
    },
    {
        name: '(c) 采集保留注释 + 推送时整串摘（旧）',
        patches: [
            {
                from: '                const content = strip(lines[i]).trim();\n                if (content !== \'\') body += ` ${content}`;',
                to: '                body += ` ${lines[i].trim()}`; // 旧写法：采集时不摘注释',
            },
            {
                from: '            body: body.trim(),\n            names: [...body.matchAll(/\\b(feige_v2_[a-z0-9_]+)\\b/g)].map((m) => m[1]),',
                to: '            body: body.replace(/#.*/g, \'\').trim(), // 旧写法：join 之后再摘，会吃掉后半段\n'
                    + '            names: [...body.replace(/#.*/g, \'\').matchAll(/\\b(feige_v2_[a-z0-9_]+)\\b/g)].map((m) => m[1]),',
            },
        ],
    },
];

let failures = 0;
for (const variant of variants) {
    let patched = original;
    let anchored = true;
    for (const patch of variant.patches) {
        if (!patched.includes(patch.from)) {
            console.log(`✗ ${variant.name}：锚点没命中 ⇒ 验证本身无效，先修这个脚本`);
            anchored = false;
            break;
        }
        patched = patched.replace(patch.from, patch.to);
    }
    if (!anchored) { failures++; continue; }
    const probe = path.join('scripts', 'v2', 'anti-vacuity-probe.mjs');
    fs.writeFileSync(probe, patched, { mode: 0o600 });
    const run = spawnSync('node', [probe, '--selftest'], { encoding: 'utf8', shell: true });
    fs.unlinkSync(probe);
    const output = `${run.stdout || ''}${run.stderr || ''}`;
    const reason = output.split(/\r?\n/).find((line) => /自证失败|SyntaxError|Error:/.test(line)) || '(无红字)';
    if (run.status === 0) {
        console.log(`✗ ${variant.name}：旧写法仍然报绿 ⇒ 对应自证用例是空的`);
        failures++;
    } else {
        console.log(`✓ ${variant.name}：旧写法被抓住 ⇒ ${reason.trim().slice(0, 108)}`);
    }
}
console.log(failures === 0 ? '\n三处加固都不是装饰：逐一改回旧写法，对应自证立刻红' : `\n${failures} 处验证不成立`);
process.exit(failures === 0 ? 0 : 1);
