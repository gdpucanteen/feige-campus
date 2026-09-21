#!/usr/bin/env node
/**
 * backup-v2.sh「位点段」的可执行回归判据（VC-175 尾 / X-21）。
 *
 * 抓的是什么：备份脚本记录 PITR 起点（GTID + binlog file/pos）那两条判据，原先**挂在 mysql
 * 客户端的退出码上**。查询"成功但返回 0 行"时客户端 exit 0 ⇒ `||` 兜底整条不触发 ⇒
 * 位点文件存在但**一行都没有**，而 manifest 照样记着它的文件名 —— 脚本 exit 0、下游看不出区别。
 * 同一形状还会连带吃掉一次本来能拿到位点的回退查询（旧服务端不认 `SHOW BINARY LOG STATUS`
 * 时，第一条空结果就把链断了，第二条根本不再试）。
 *
 * 两种模式：
 *   --check     从**工作副本**抽出该段跑三条用例，全绿才退 0（改这个脚本时必须重跑）。
 *   --selftest  从**已钉住的坏样本 commit** `f6ed76e9` 抽同一段跑同样三条，
 *               断言"空结果集"与"回退"两条**必须判红** —— 证明这三条用例真的有鉴别力，
 *               而不只是描述当前实现（判据自己不失败过一次，就等于没测过）。
 *
 * 被测段由锚点从源文件里**逐字节抽出**，不在此复制实现（复制一份就等于测了个手抄本）。
 * 桩用 shell 函数而不是临时可执行文件：Windows 上 chmod +x 不落盘，用文件桩时
 * "命令找不到"会被读成"查询失败"，三条用例会全部走进取不到值的分支（假绿）。
 * 每条用例在 sh 与 dash 下**各跑一次**：容器里 /bin/sh 是 dash（mysql:8.4 = Debian），
 * 而开发机 git-bash 的 sh 是 bash —— 只用后者测，POSIX 之外的写法会当场绿、上线炸。
 */
import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync, mkdtempSync, rmSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const SRC = 'scripts/v2/backup-v2.sh';
const BAD_SAMPLE_SHA = 'f6ed76e9';
const MODE = process.argv.includes('--selftest') ? 'selftest' : 'check';

function sourceText() {
    if (MODE === 'check') {
        return readFileSync(join(REPO, SRC), 'utf8');
    }
    return execFileSync('git', ['show', `${BAD_SAMPLE_SHA}:${SRC}`], { cwd: REPO, encoding: 'utf8' });
}

function extractBlock(text) {
    const start = text.indexOf('# 1) 记录导出前位点');
    const end = text.indexOf('# FLUSH BINARY LOGS');
    if (start < 0 || end < 0 || end < start) {
        throw new Error(`锚点不成立（start=${start} end=${end}）：backup-v2.sh 的位点段形状变了，本判据要跟着改`);
    }
    const block = text.slice(start, end);
    if (!block.includes('POS_FILE')) {
        throw new Error('抽出的段里没有 POS_FILE，抽取失败');
    }
    return block;
}

// 每条用例声明"应当落下什么"。none/unavailable = 显式标记（不许留空），row = 真位点。
const CASES = [
    {
        name: '空结果集（binlog 未开 / 被代理吞掉，mysql 仍 exit 0）',
        stub: 'mysql() { return 0; }',
        expectGtid: 'none', expectBinlog: 'unavailable',
    },
    {
        name: '正常（8.4 新语法给一行，GTID 有值）',
        // 桩同时兼容两种 SQL 形状：坏样本用 SELECT CONCAT('gtid=',…)（服务端拼前缀），
        // 现版取裸值由脚本自己拼 —— 不然两边比的是不同字符，红得无法归因。
        stub: 'mysql() { case "$*" in\n'
            + "  *CONCAT*) printf 'gtid=1111aaaa-2222:7\\n'; return 0;;\n"
            + "  *gtid_executed*) printf '1111aaaa-2222:7\\n'; return 0;;\n"
            + "  *\"SHOW BINARY LOG STATUS;\"*) printf 'mysql-bin.000041\\t89123\\t\\t\\t\\n'; return 0;;\n"
            + '  *) return 1;;\n'
            + 'esac; }',
        expectGtid: 'value', expectBinlog: 'row',
    },
    {
        name: '回退（旧服务端不认新语法，第二种写法能给行；GTID 为空）',
        stub: 'mysql() { case "$*" in\n'
            + "  *CONCAT*) printf 'gtid=\\n'; return 0;;\n"
            + "  *gtid_executed*) printf '\\n'; return 0;;\n"
            + "  *\"SHOW BINARY LOG STATUS;\"*) printf 'ERROR 1064\\n' >&2; return 1;;\n"
            + "  *\"SHOW MASTER STATUS;\"*) printf 'mysql-bin.000007\\t154\\t\\t\\t\\n'; return 0;;\n"
            + '  *) return 0;;\n'
            + 'esac; }',
        expectGtid: 'none', expectBinlog: 'row',
    },
];

function runCase(block, c, shellBin) {
    const dir = mkdtempSync(join(tmpdir(), 'v2pos-'));
    try {
        const script = ['set -eu', c.stub, 'log() { printf "[log] %s\\n" "$*"; }',
            `OUT_DIR=${JSON.stringify(dir)}`, 'BASE_NAME=test', 'MYSQL_HOST=h MYSQL_PORT=3306 MYSQL_USER=u',
            block, 'echo "---POS---"', 'cat "${POS_FILE}"'].join('\n');
        writeFileSync(join(dir, 'case.sh'), script);
        let out = '';
        let code = 0;
        try {
            out = execFileSync(shellBin, [join(dir, 'case.sh')], { encoding: 'utf8', cwd: dir, shell: false });
        } catch (err) {
            out = `${err.stdout ?? ''}\n[stderr] ${err.stderr ?? ''}`;
            code = typeof err.status === 'number' ? err.status : -1;
        }
        const pos = out.includes('---POS---') ? out.slice(out.indexOf('---POS---') + 9) : '';
        const gtidLine = (pos.match(/^gtid=.*/m) ?? ['(没有 gtid 行)'])[0].replace(/\r$/, '');
        const binlogLine = (pos.match(/^binlog_file=.*/m) ?? ['(没有 binlog 行)'])[0].replace(/\r$/, '');
        const gtidOk = c.expectGtid === 'none' ? gtidLine === 'gtid=none'
            : c.expectGtid === 'value' ? /^gtid=\S+$/.test(gtidLine) : false;
        // awk 的 `print a, b` 用的是 OFS（空格）连接，不是制表符
        const binlogOk = c.expectBinlog === 'unavailable' ? binlogLine === 'binlog_file=unavailable'
            : /^binlog_file=mysql-bin\.\d+ +binlog_pos=\d+$/.test(binlogLine);
        return { ok: code === 0 && gtidOk && binlogOk, code, gtidLine, binlogLine };
    } finally {
        rmSync(dir, { recursive: true, force: true });
    }
}

/**
 * 每个解释器都跑一遍。容器里 `/bin/sh` 是 dash（mysql:8.4 = Debian），
 * 而开发机 git-bash 的 `sh` 是 bash —— 只用后者测，POSIX 之外的写法（数组、`[[ ]]`、
 * `local`、`$'…'`）会当场绿、上线炸。dash 不在时**显式计数并说明**，不静默少一半分母。
 */
function availableShells() {
    const shells = ['sh'];
    try {
        execFileSync('dash', ['-c', 'true'], { stdio: 'ignore' });
        shells.push('dash');
    } catch {
        console.log('     （本机没有 dash：POSIX 兼容这一半分母未覆盖，容器侧仍需人工复跑一次）');
    }
    return shells;
}

const block = extractBlock(sourceText());
const shells = availableShells();
let unexpected = 0;
const results = [];
for (const c of CASES) {
    const perShell = shells.map((bin) => {
        const r = runCase(block, c, bin);
        console.log(`${r.ok ? 'OK  ' : 'FAIL'} [${bin}] ${c.name}`);
        console.log(`     退出码=${r.code}  gtid=${JSON.stringify(r.gtidLine)}  binlog=${JSON.stringify(r.binlogLine)}`);
        return r.ok;
    });
    results.push(perShell.every(Boolean));
}

const runs = shells.length * CASES.length;
if (MODE === 'check') {
    const bad = results.filter((ok) => !ok).length;
    unexpected = bad;
    console.log(bad
        ? `[verify-backup-position] --check 失败：${bad}/${CASES.length} 条用例不符期望（位点静默缺失又回来了）`
        : `[verify-backup-position] --check 通过：${CASES.length} 条用例 × ${shells.length} 个解释器 = ${runs} 次全部按期望落盘`);
} else {
    // 坏样本必须把 ① 空结果集 与 ③ 回退 两条判红，否则这些用例只是在描述现实现、没有鉴别力
    const mustFail = [0, 2];
    const missed = mustFail.filter((i) => results[i]);
    const stillOk = results.filter((ok) => ok).length;
    unexpected = missed.length ? 1 : 0;
    console.log(missed.length
        ? `[verify-backup-position] --selftest 失败：坏样本 ${BAD_SAMPLE_SHA} 上用例「${missed.map((i) => CASES[i].name).join('」「')}」竟然判绿 ⇒ 用例没有鉴别力`
        : `[verify-backup-position] --selftest 通过：坏样本 ${BAD_SAMPLE_SHA} 上 ①③ 两条判红（现形状 ${stillOk}/${CASES.length} 绿，共 ${runs} 次判定），用例确实在抓那次静默缺失`);
}
process.exit(unexpected ? 1 : 0);
