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
 * 两种模式（用例条数不写死在文档里，末行自己报）：
 *   --check     从**工作副本**抽出该段跑全部用例，全绿才退 0（改这个脚本时必须重跑）。
 *   --selftest  从**已钉住的坏样本 commit** `f6ed76e9` 抽同一段跑同一批用例，
 *               断言"空结果集"与"回退"两条**必须判红** —— 证明这批用例真的有鉴别力，
 *               而不只是描述当前实现（判据自己不失败过一次，就等于没测过）。
 *
 * 用例集里有一条专门钉**真库实测形状**（8.4 的 log_bin_basename 默认是 `binlog`）。它不是第
 * 二条"正常"用例的重复：把文件名正则收紧成 `mysql-bin\.` 后，其余用例全绿、只有这条判红
 * —— 即"放宽到 `\S+`"这个决定本身只有它在守着，删掉它就等于把假红风险重新埋回真服务端。
 *
 * 被测段由锚点从源文件里**逐字节抽出**，不在此复制实现（复制一份就等于测了个手抄本）。
 * 桩用 shell 函数而不是临时可执行文件：Windows 上 chmod +x 不落盘，用文件桩时
 * "命令找不到"会被读成"查询失败"，全部用例会一起走进取不到值的分支（假绿）。
 * 每条用例在 `sh` 与 `dash` 下**各跑一次**，且先探明各自身份再计入分母：dash 那一半是
 * "把脚本约束在 POSIX 内"的可移植性护栏。**它不是线上形状** —— 备份镜像 mysql:8.4 实测是
 * Oracle Linux 9.8、`/bin/sh` 就是 bash 5.1.8、镜像里没有 dash；线上那三种查询形状是在
 * 真容器里跑出来的，见 backup-position-silent-loss.txt §5。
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
        // 这条形状**不是假设**：2026-09-21 在真 MySQL 8.0.21（私有容器）上实测——
        //   `SHOW BINARY LOG STATUS` ⇒ rc=1、ERROR 1064 …near 'LOG STATUS'（这台不认）
        //   `SHOW MASTER STATUS`     ⇒ rc=0、`binlog.000002` / `156`（这台认）
        //   `SELECT @@global.gtid_executed` ⇒ rc=0、**一行空值**（gtid_mode=OFF）
        // 三个值都照真库读数落进桩里。对照 §5 R1：8.4.11 上恰好相反（认新的、不认旧的），
        // 所以"第一条失败 + 第二条成功"只在**足够旧**的库上出现；分水岭具体在哪个小版本
        // 我没查官方变更记录，能主张的只有"8.0.21 这样、8.4.11 那样"两个实测点。
        stub: 'mysql() { case "$*" in\n'
            + "  *CONCAT*) printf 'gtid=\\n'; return 0;;\n"
            + "  *gtid_executed*) printf '\\n'; return 0;;\n"
            + "  *\"SHOW BINARY LOG STATUS;\"*) printf 'ERROR 1064\\n' >&2; return 1;;\n"
            + "  *\"SHOW MASTER STATUS;\"*) printf 'binlog.000002\\t156\\t\\t\\t\\n'; return 0;;\n"
            + '  *) return 0;;\n'
            + 'esac; }',
        expectGtid: 'none', expectBinlog: 'row',
    },
    {
        // 真库形状（2026-09-21 在 staging feige-v2-mysql 8.4.11 / log_bin=1 / gtid_mode=ON 上实测）：
        // 文件名基是 `binlog` 而不是 `mysql-bin`，且两种 SHOW 里新语法可用。
        // 没有这一条，上面那个放宽后的正则就没人钉着 —— 用例集合会只认识我自己发明的名字。
        name: '真库形状（8.4 实测：binlog.000008 这种基名 + GTID 有值）',
        stub: 'mysql() { case "$*" in\n'
            + "  *CONCAT*) printf 'gtid=d8c0302b-b552-11f1-b83e-9e7b39dcccd4:1-2486\\n'; return 0;;\n"
            + "  *gtid_executed*) printf 'd8c0302b-b552-11f1-b83e-9e7b39dcccd4:1-2486\\n'; return 0;;\n"
            + "  *\"SHOW BINARY LOG STATUS;\"*) printf 'binlog.000008\\t198\\t\\t\\t\\n'; return 0;;\n"
            + '  *) return 1;;\n'
            + 'esac; }',
        expectGtid: 'value', expectBinlog: 'row',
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
        // awk 的 `print a, b` 用的是 OFS（空格）连接，不是制表符。
        // 文件名只断言"非空"：8.4 的 log_bin_basename 默认就是 `binlog`（真库实测
        // `binlog.000008`），把它写成 mysql-bin 会让这条判据在真服务端假红。
        const binlogOk = c.expectBinlog === 'unavailable' ? binlogLine === 'binlog_file=unavailable'
            : /^binlog_file=\S+ +binlog_pos=\d+$/.test(binlogLine);
        return { ok: code === 0 && gtidOk && binlogOk, code, gtidLine, binlogLine };
    } finally {
        rmSync(dir, { recursive: true, force: true });
    }
}

/**
 * 每个解释器都跑一遍，并且**先自报身份再当分母用**。
 *
 * 为什么要身份而不是标签：这一段原先写的是"容器里 /bin/sh 是 dash（mysql:8.4 = Debian）"，
 * 现读备份镜像本身（`docker run --rm mysql:8.4 …`）得到的是 **Oracle Linux 9.8 +
 * `/bin/sh -> /usr/bin/bash` 5.1.8 + 镜像里没有 dash + GNU Awk 5.1.0** —— 也就是说那句
 * 理由是猜的，"跑两种方言"在这个案子里其实没有对应线上形状。现在这里只声明"本机这两个
 * 解释器各是什么"，容器侧的形状改由 §5 的**容器内实跑**（R0/R1/R2）承担。
 * dash 若是 bash 壳（本机 msys2 那个是真 dash），POSIX 那半分母等于不存在 ⇒ 显式说明，
 * 不把"跑了两遍"悄悄当成"覆盖了两种方言"。
 */
function shellIdentity(bin) {
    try {
        return execFileSync(bin, ['-c', 'printf "%s|%s" "$0" "${BASH_VERSION:-nobash}"'],
            { encoding: 'utf8' }).trim();
    } catch {
        return null;
    }
}

function availableShells() {
    const sh = shellIdentity('sh');
    if (sh === null) throw new Error('本机连 `sh` 都没有：本判据无法执行（这不是被测代码的问题）');
    const shells = [{ bin: 'sh', id: sh, isBash: !sh.endsWith('|nobash') }];
    const dash = shellIdentity('dash');
    if (dash === null) {
        console.log('     （本机没有 dash：POSIX 严格这一半分母未覆盖，容器侧形状见证据文件 §5）');
    } else {
        shells.push({ bin: 'dash', id: dash, isBash: !dash.endsWith('|nobash') });
        if (shells[1].isBash) {
            console.log('     （`dash` 实测是 bash 壳 ⇒ POSIX 严格那一半并没有被覆盖，只是把用例跑了两遍）');
        }
    }
    for (const s of shells) {
        console.log(`     解释器身份 [${s.bin}] = ${s.id} ⇒ ${s.isBash ? 'bash' : '非 bash（POSIX sh）'}`);
    }
    return shells;
}

const block = extractBlock(sourceText());
const shells = availableShells();
let unexpected = 0;
const results = [];
for (const c of CASES) {
    const perShell = shells.map((s) => {
        const r = runCase(block, c, s.bin);
        console.log(`${r.ok ? 'OK  ' : 'FAIL'} [${s.bin}] ${c.name}`);
        console.log(`     退出码=${r.code}  gtid=${JSON.stringify(r.gtidLine)}  binlog=${JSON.stringify(r.binlogLine)}`);
        return r.ok;
    });
    results.push(perShell.every(Boolean));
}

const runs = shells.length * CASES.length;
const shellTag = shells.map((s) => `${s.bin}=${s.isBash ? 'bash' : '非bash'}`).join(' + ');
if (MODE === 'check') {
    const bad = results.filter((ok) => !ok).length;
    unexpected = bad;
    console.log(bad
        ? `[verify-backup-position] --check 失败：${bad}/${CASES.length} 条用例不符期望（位点静默缺失又回来了）`
        : `[verify-backup-position] --check 通过：${CASES.length} 条用例 × ${shells.length} 个解释器`
        + `（${shellTag}）= ${runs} 次全部按期望落盘`);
} else {
    // 坏样本必须把 ① 空结果集 与 ③ 回退 两条判红，否则这些用例只是在描述现实现、没有鉴别力
    const mustFail = [0, 2];
    const missed = mustFail.filter((i) => results[i]);
    const stillOk = results.filter((ok) => ok).length;
    unexpected = missed.length ? 1 : 0;
    console.log(missed.length
        ? `[verify-backup-position] --selftest 失败：坏样本 ${BAD_SAMPLE_SHA} 上用例「${missed.map((i) => CASES[i].name).join('」「')}」竟然判绿 ⇒ 用例没有鉴别力`
        : `[verify-backup-position] --selftest 通过：坏样本 ${BAD_SAMPLE_SHA} 上 ①③ 两条判红`
        + `（现形状 ${stillOk}/${CASES.length} 绿，共 ${runs} 次判定，解释器 ${shellTag}），用例确实在抓那次静默缺失`);
}
process.exit(unexpected ? 1 : 0);
