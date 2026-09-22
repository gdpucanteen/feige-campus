#!/usr/bin/env node
/**
 * 追加式台账的"没被写坏"门禁（W8）。
 *
 * 为什么现在需要它（同日两起真实事故，不是我担心的形状）：
 *   · `ec7f663a` 把 W3 已提交的一整节从共享台账里抹掉，靠人发现后按 HEAD blob 恢复（台账 §66.9 记了全过程）；
 *   · 同一轮另一处收尾脚本把 `open(p,'wb').write(insert(open(p,'rb').read()))` 写成一行 ——
 *     Python 先为写而打开、把文件截成 **0 字节**，随后读到的空串让锚点断言失败，文件就停在空的。
 *     那个脚本自己有两道守卫（锚点唯一 + 纯插入），**两道都救不了被截断的输入**。
 * 这颗文件是八个会话共用的追加式台账，一旦被提交成"清空"，丢的是别人已落地的记录。
 *
 * 规则（只判"少了什么"，不判"改了什么"）：
 *   R0 基线可读且非空：基线本身是 0 字节时判不了，直接红——否则"清空已被提交"的那棵树会永远静默通过。
 *   R1 行数：工作树 ≥ 基线的 --min-ratio（默认 0.9）。截断与半文件必撞；正常追加只会增长。
 *   R2 节：基线里每条 `## <n>. <标题>` 都要在工作树里被认领（先按号、号没了再按标题）⇒
 *          改标题不误红、整节挪号不误红、删节会红、同名标题删掉一份也会红（当集合比就看不出这一族）。
 *   R3 小节：同上，针对 `### <n>.<m> <标题>`。
 *   分母一律打印（基线 69 节 / 工作树 69 节 这种），"0 违规"没有分母就是没说任何话。
 *   基线里一个都没有的那条判据（比如某个文件根本没有 `### N.M` 小节）**显式打"本轮未生效"**：
 *   0 命中长得像干净，读者必须能看出那条规则当时根本没上膛。
 *
 * 判据面（现扫，不写死文件名）：`docs/architecture-v2/HANDOFF-*.md` + `docs/architecture-v2/EXECUTION-STATUS.md`。
 * 新开一本 HANDOFF 自动进判据面；它在基线里还不存在时打"比不了"提示（不是红，也不算通过）。
 *
 * 用法：
 *   node scripts/v2/check-ledger-intact.mjs                        # 工作树 vs HEAD（提交前自查）
 *   node scripts/v2/check-ledger-intact.mjs --against=HEAD^         # CI 里比较这一笔提交与它的父
 *   node scripts/v2/check-ledger-intact.mjs --file=<副本> --against-file=<基线文件>   # 对拍/取证用
 *   node scripts/v2/check-ledger-intact.mjs --self-test
 *
 * 覆盖面的实话：CI 里 `--against=HEAD^` 只看最近一笔，一次 push 里第 3 笔造成的截断它看不到
 * （actions/checkout 默认只取 1 个提交，要看得更多就得加深历史）。真正的主力是**提交前本地这一跑**，
 * 因为上面两起事故都发生在"写坏之后、提交之前"那一段。
 *
 * 退出码：0=没少东西；1=少了（截断/删节/删小节）或基线本身是空的；2=用法或环境错（读不到基线、文件不存在）。
 */
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync, spawnSync } from 'node:child_process';

const HERE = dirname(fileURLToPath(import.meta.url));

const argv = process.argv.slice(2);
const opt = (name, dflt = null) => {
    const hit = argv.find(a => a.startsWith(`--${name}=`));
    return hit ? hit.slice(name.length + 3) : dflt;
};
const RED = s => `\x1b[31m${s}\x1b[0m`, GRN = s => `\x1b[32m${s}\x1b[0m`, YLW = s => `\x1b[33m${s}\x1b[0m`;

{
    const KNOWN_BARE = new Set(['--self-test']);
    // 名字也要闸：`--min-ratio=0.5` 打成 `--min-ratio 0.5` 或 `--min-ratioo=0.5` 时，
    // 下限会悄悄退回默认值，输出照样全绿——判据不能靠"我记得我传了"。
    const KNOWN_VALUED = ['against', 'min-ratio', 'file', 'against-file'];
    const lev = (a, b) => {
        let prev = Array.from({ length: b.length + 1 }, (_, j) => j);
        for (let i = 1; i <= a.length; i++) {
            const cur = [i];
            for (let j = 1; j <= b.length; j++)
                cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
            prev = cur;
        }
        return prev[b.length];
    };
    const bad = [];
    for (const a of argv) {
        if (!a.startsWith('--')) { bad.push(`裸值 "${a}"（值要用 --名=值 的形式）`); continue; }
        if (!a.includes('=')) { if (!KNOWN_BARE.has(a)) bad.push(`未知开关 "${a}"`); continue; }
        const name = a.slice(2, a.indexOf('='));
        if (KNOWN_VALUED.includes(name)) continue;
        const hint = KNOWN_VALUED.filter(k => lev(k, name) <= 2).map(k => `--${k}`);
        bad.push(`未知开关 "--${name}=${a.slice(a.indexOf('=') + 1)}"${hint.length ? `（是不是想写 ${hint.join(' 或 ')}？）` : ''}`);
    }
    if (bad.length) {
        console.error(RED(`[check-ledger-intact] 参数不合法：
  ${bad.join(', ')}
本脚本只认这些：--${KNOWN_VALUED.join('=值 / --')}=值 与 --self-test。`));
        process.exit(2);
    }
}

/** 从文本里抽节/小标题：号与标题都要（号用来认"同一条"，标题用来认"挪了号的那一条"）。 */
function headings(text, level) {
    // 二级是 "## 64. 标题"（号后有句点），三级是 "### 64.3 标题"（号后没有句点）——形状不一样。
    // 用同一个正则会把三级全判成 0 命中，而那正是本仓反复警告的"0 命中长得像干净"。
    const re = level === 2 ? /^## (\d+)\.\s+(.*)$/ : /^### (\d+\.\d+)\s+(.*)$/;
    const out = [];
    // 行尾先归一成 LF：Windows 上 core.autocrlf=true 会把工作树副本检成 CRLF，标题行带着 \r 结尾，
    // 而下面的正则 `.` 不吃 \r、`$`（无 m 标志）也不认 \r 前的位置 ⇒ 一台 Windows 检出就能让
    // 整本工作树 0 命中、基线每条都"认领不上"，在内容与 HEAD 一字未改的树上全红。
    // 基线（git blob）恒为 LF，归一后两边同口径；R1 的 split('\n') 行数在两种行尾下本来就相等，不受影响。
    for (const line of text.replace(/\r\n?/g, '\n').split('\n')) {
        const m = line.match(re);
        if (m) out.push({ num: m[1], title: m[2].trim() });
    }
    return out;
}

/**
 * @param baseText 基线内容（HEAD 或指定文件）
 * @param workText 工作树内容
 * @param baseRef  基线的名字（"基线 HEAD^"），用于 R0 与"未生效"那两句要点名是谁的基线
 */
export function check(baseText, workText, { minRatio = 0.9, label = '', baseRef = '基线' } = {}) {
    const problems = [], lines = [], inert = [];
    const baseLines = baseText.split('\n').length, workLines = workText.split('\n').length;
    const ratio = baseLines ? workLines / baseLines : 0;
    // R0：基线本身是空的 ⇒ 这一格判不了，而且"清空已经被提交"就是它要抓的那件事，不能放行
    if (baseText.trim().length === 0) {
        problems.push(`R0 ${label} ${baseRef} 是 0 字节——基线本身已被写坏，R1/R2/R3 全都没有对照物`);
        lines.push(`  ${RED('✗')} ${label} R0 ${baseRef}：0 字节（判不了 = 红）`);
    }
    // R1
    const r1Bad = workText.length === 0 || ratio < minRatio;
    if (workText.length === 0) problems.push(`R1 ${label} 工作树里是 0 字节（截断）`);
    else if (ratio < minRatio) problems.push(`R1 ${label} 行数 ${workLines} / 基线 ${baseLines} = ${(ratio * 100).toFixed(1)}% < 允许的 ${(minRatio * 100).toFixed(0)}%`);
    // 每行的 ✓/✗ 只跟着自己那条判据走：用 problems.length 判的话，R0 会把下面几行全染红，
    // 而"哪条真的红了"正是读者最需要分清的。
    lines.push(`  ${r1Bad ? RED('✗') : GRN('✓')} ${label} R1 行数：基线 ${baseLines} → 工作树 ${workLines}（${(ratio * 100).toFixed(1)}%，下限 ${(minRatio * 100).toFixed(0)}%）`);
    // R2 / R3：基线里每条标题都得在工作树里"找得到主人"，按三轮认领：
    //   第 1 轮按 **(号, 标题) 原样**认领——绝大多数没动的标题在这一轮就走完，
    //     不留给后面的贪心配对（先按号认领会把"整节挪到一个已被占用的号上"误判成丢了，
    //     本轮真数据对照 L-7 就是这么红给我看的）。
    //   第 2 轮按**号**认领（同号即算同一条 ⇒ 作者改自己那节的标题不误红）。
    //   第 3 轮按**标题文字**认领（多人抢号后整节挪号不误红）。
    // 三轮都认领不上才算"少了"。为什么不用纯标题集合：
    //   · 同名小节成把出现是台账的真实形状（"读数""口径"），当集合比删掉一份完全看不出来
    //     ——本轮自证就撞在这上面；
    //   · 只按标题对账还会把"别人改自己那节的标题"判成丢内容，那种红会把真信号淹掉。
    // 已知够不着的形状（诚实写明）：同一轮里既删了 A 节、又把 B 节整节改写成 A 的号+标题，
    //   这一族看不出来；那种规模的改动由 R1 的行数比例兜住。
    for (const [lvl, tag] of [[2, 'R2 节'], [3, 'R3 小节']]) {
        const b = headings(baseText, lvl);
        const w = headings(workText, lvl);
        // 一条工作树标题只许被认领一次：按"号"认领时顺手扣总数，会让 40 份同名标题里
        // 删掉一份仍然看不出来（扣成负数 = 同一份工作树内容被两条基线标题共用）。
        const claimed = new Array(w.length).fill(false);
        const idxByPair = new Map(), idxByNum = new Map(), idxByTitle = new Map();
        w.forEach((h, i) => {
            for (const [map, key] of [[idxByPair, `${h.num}\u0000${h.title}`], [idxByNum, h.num], [idxByTitle, h.title]]) {
                if (!map.has(key)) map.set(key, []);
                map.get(key).push(i);
            }
        });
        const take = (map, key) => {
            const stack = map.get(key);
            while (stack && stack.length) {
                const i = stack.shift();
                if (!claimed[i]) { claimed[i] = true; return true; }
            }
            return false;
        };
        const rest = [];
        for (const h of b) if (!take(idxByPair, `${h.num}\u0000${h.title}`)) rest.push(h);
        const rest2 = [];
        for (const h of rest) if (!take(idxByNum, h.num)) rest2.push(h);
        const missing = rest2.filter(h => !take(idxByTitle, h.title));
        lines.push(`  ${missing.length ? RED('✗') : GRN('✓')} ${label} ${tag}：基线 ${b.length} 条（${new Set(b.map(h => h.title)).size} 种标题）/ 工作树 ${w.length} 条 → 基线有 ${missing.length} 条认领不上`);
        if (b.length === 0) inert.push({ label, rule: tag.split(' ')[0], note: `${baseRef} 里一个 "${lvl === 2 ? '## N.' : '### N.M'}" 都没有` });
        for (const h of missing.slice(0, 12)) {
            problems.push(`${tag.split(' ')[0]} ${label} 基线里的 ${h.num}「${h.title.slice(0, 70)}」在工作树里既没有同号同标题、也没有同号、也没有同标题`);
        }
        if (missing.length > 12) problems.push(`${tag.split(' ')[0]} ${label} …另有 ${missing.length - 12} 条认领不上（上面只列 12 条）`);
    }
    return { problems, lines, inert, baseLines, workLines };
}

function readGit(rev, path) {
    try {
        // stderr 必须自己接下来（'pipe'）：文件在该 rev 里不存在时 git 会打一行 "fatal: path ... exists on
        // disk, but not in 'HEAD'"，放任它漏进输出，读日志的人就会以为那是判据说的话。
        return execFileSync('git', ['show', `${rev}:${path}`],
            { maxBuffer: 1 << 28, stdio: ['ignore', 'pipe', 'pipe'] }).toString('utf8');
    } catch (e) {
        return null;
    }
}

function selfTest() {
    let failed = 0, seen = 0;
    // 两种基线形状：R3 上膛 / R3 根本没上膛。把它们混在一个夹具里，"未生效"的期望就只能恒真。
    const mkPlain = (n) => `# 台账\n` + Array.from({ length: n }, (_, i) =>
        `## ${i + 1}. 第 ${i + 1} 节\n正文若干行\n`).join('');
    const mkWithSubs = (n) => `# 台账\n` + Array.from({ length: n }, (_, i) =>
        `## ${i + 1}. 第 ${i + 1} 节\n### ${i + 1}.1 第 ${i + 1} 节小节\n### ${i + 1}.2 另一小节\n正文若干行\n`).join('');
    /**
     * want = { rule: 'R0'|'R1'|'R2'|'R3'|null, inert: ['R2','R3'] }
     * inert 是**精确集合相等**断言，不是"包含"：一条判据没上膛时必须自己说出来，
     * 否则"少了 0 个"会被读成"绿了"——而写下这条断言的人很容易顺手留个恒真的空期望。
     */
    const run = (label, want, baseText, workText, opts = {}) => {
        seen++;
        const res = check(baseText, workText, opts);
        const hitRule = want.rule === null
            ? res.problems.length === 0
            : res.problems.some(p => p.startsWith(want.rule));
        const got = res.inert.map(i => i.rule).sort().join(',');
        const exp = [...(want.inert || [])].sort().join(',');
        const ok = hitRule && got === exp;
        console.log(`${ok ? GRN('ok   ') : RED('FAIL ')} ${label}`
            + ` → 违规=${JSON.stringify(res.problems[0] ?? '（无）').slice(0, 72)}`
            + `（期望 ${want.rule ?? '无违规'}）· 未生效=[${got}]（期望 [${exp}]）`);
        if (!ok) failed++;
    };
    const big = mkWithSubs(60);
    const plain = mkPlain(60);
    run('干净追加一节（R2/R3 都上膛）', { rule: null, inert: [] }, big, big + '## 61. 新节\n正文\n');
    run('R1：截断成 0 字节（那一天的形状）', { rule: 'R1', inert: [] }, big, '');
    run('R1：砍掉一半', { rule: 'R1', inert: [] }, big, big.split('\n').slice(0, 90).join('\n'));
    run('R2：删掉一整节（标题行一起）', { rule: 'R2', inert: [] }, big, big.replace('## 30. 第 30 节\n', ''));
    run('R2：整节挪到一个已被占用的号上（抢号后重号）不得误红', { rule: null, inert: [] },
        big, big.replace(/^## 30\./m, '## 60.'));
    run('R3：整节挪到一个已被占用的小节号上不得误红', { rule: null, inert: [] },
        big, big.replace(/^### 30\.2 /m, '### 60.2 '));
    run('R2：整节挪到一个空号上不得误红', { rule: null, inert: [] },
        big, big.replace(/^## 30\./m, '## 99.'));
    run('R2：同号改标题（别人润自己的小标题）不得误红', { rule: null, inert: [] },
        big, big.replace('## 30. 第 30 节\n', '## 30. 第 30 节·改名重写\n'));
    run('R3：只删一个小节标题（节还在 ⇒ R2 不得跟着红）', { rule: 'R3', inert: [] },
        big, big.replace('### 60.2 另一小节\n', ''));
    run('R3：小节被整体重排号不得误红', { rule: null, inert: [] },
        big, big.replace(/^### 60\.2 /m, '### 12.9 '));
    run('R3：同号改小节标题不得误红', { rule: null, inert: [] },
        big, big.replace('### 60.2 另一小节\n', '### 60.2 另一小节·重写\n'));
    // 展品：这份基线根本没有三级小节 —— R3 的"少了 0 个"是真没上膛，必须自己喊出来
    run('R3 未生效：基线里一个 `### N.M` 都没有 → 不得被读成"那条也绿了"（展品）',
        { rule: null, inert: ['R3'] }, plain, plain + '## 61. 新节\n正文\n');
    // 同名标题成把出现才是台账的真实形状。上面那条 R3 场景原本"无违规"通过，
    // 就是因为它只把标题当集合比 —— 这一族必须被钉住，否则改回集合写法没人会发现。
    const dupSub = `# 台账\n` + Array.from({ length: 40 }, (_, i) =>
        `## ${i + 1}. 第 ${i + 1} 节\n### ${i + 1}.1 读数\n内容\n`).join('');
    run('R3：40 份同名小节里删掉一份（集合比较在这一族上是绿的）', { rule: 'R3', inert: [] },
        dupSub, dupSub.replace('### 21.1 读数\n内容\n', ''));
    const dupSec = `# 台账\n` + Array.from({ length: 40 }, (_, i) => `## ${i + 1}. 附录\n正文\n`).join('');
    run('R2：40 份同名节里删掉一份', { rule: 'R2', inert: ['R3'] },
        dupSec, dupSec.replace('## 7. 附录\n正文\n', ''));
    run('R0：基线本身是 0 字节 → 判不了就是红（"清空已被提交"的形状）',
        { rule: 'R0', inert: ['R2', 'R3'] }, '', big);
    run('R0：基线只剩空白 → 同样红', { rule: 'R0', inert: ['R2', 'R3'] }, '   \n\n', big);
    // ── 参数闸与环境三态：这条判据管的是"我传的下限到底生没生效"，它自己也得能红。
    const cli = (label, args, wantExit, wantText) => {
        const r = spawnSync(process.execPath, [join(HERE, 'check-ledger-intact.mjs'), ...args],
            { encoding: 'utf8', cwd: join(HERE, '..', '..') });   // 固定在被检仓库里跑：否则 --against 那两条会红在"不在 git 仓库"上
        const out = (r.stdout || '') + (r.stderr || '');
        const okExit = r.status === wantExit;
        const okText = wantText === null || out.includes(wantText);
        console.log(`${okExit && okText ? GRN('ok   ') : RED('FAIL ')} ${label} → exit=${r.status}（期望 ${wantExit}）· ${wantText ? `输出含 "${wantText}"=${okText}` : '不查文本'}`);
        seen++;
        if (!okExit || !okText) failed++;
    };
    cli('参数闸：打错字母的开关（--min-rati）必须 exit 2 并给出猜测', ['--min-rati=0.5'], 2, '是不是想写 --min-ratio');
    cli('参数闸：空格写法（--min-ratio 0.5）必须 exit 2', ['--min-ratio', '0.5'], 2, '参数不合法');
    cli('参数闸：git ref 不存在 ⇒ 判不了，exit 2（不是"没有违规"）', ['--against=HEAD99'], 2, '基线 ref "HEAD99" 不存在');
    cli('参数闸：基线文件不存在 ⇒ exit 2', ['--against-file=/no/such/file.md'], 2, '基线文件不存在');
    console.log(`自证分母：${seen} 条场景，${failed} 条不符`);
    process.exit(failed ? 1 : 0);
}

const DIR = 'docs/architecture-v2';
if (argv.includes('--self-test')) selfTest();
/** 台账面 = 该目录下所有 HANDOFF-*.md + EXECUTION-STATUS.md，**现扫**而不是写死文件名：
 *  写死的话，明年新开一本 HANDOFF-2027-xx-xx.md 就静默不在判据面里了。 */
function ledgerFiles() {
    if (!existsSync(DIR)) { console.error(RED(`  ✗ R0 目录不存在：${DIR}（要在仓库根目录跑）`)); process.exit(2); }
    const handoff = readdirSync(DIR).filter(f => /^HANDOFF-.*\.md$/.test(f)).sort();
    return [...handoff, 'EXECUTION-STATUS.md'].map(f => `${DIR}/${f}`);
}
const against = opt('against', 'HEAD');
const minRatioRaw = opt('min-ratio', '0.9');
const minRatio = Number(minRatioRaw);
if (!Number.isFinite(minRatio) || minRatio <= 0 || minRatio > 1) {
    console.error(RED(`[check-ledger-intact] --min-ratio 要在 (0,1]，实收 "${minRatioRaw}"`));
    process.exit(2);
}
const files = opt('file', null) ? [opt('file', null)] : ledgerFiles();
const againstFile = opt('against-file', null);
if (againstFile && !existsSync(againstFile)) {
    console.error(RED(`  ✗ R0 基线文件不存在：${againstFile}`));
    process.exit(2);
}
// ref 到底存不存在，决定"读不到某个文件的基线"是**环境红**还是**这文件是新增的**——两种不能都判红。
function refExists(ref) {
    try { execFileSync('git', ['rev-parse', '--verify', '--quiet', `${ref}^{commit}`], { stdio: 'pipe' }); return true; }
    catch { return false; }
}
const refOk = againstFile ? true : refExists(against);
if (!refOk) {
    console.error(RED(`  ✗ R0 基线 ref "${against}" 不存在——不在 git 仓库里？ref 写错了？`
        + '（CI 里要 --against=HEAD^ 就得把 checkout 的 fetch-depth 加深到 ≥2）'));
    process.exit(2);
}

let problems = [], inert = [], judged = 0, skipped = [];
console.log(`[check-ledger-intact] 判据：追加式台账不得被写坏（R0 基线非空 / R1 行数 / R2 节 / R3 小节，只判"少了"）· 基线 ${againstFile ? `文件 ${againstFile}` : `git ${against}`} · 下限 ${(minRatio * 100).toFixed(0)}%`);
for (const f of files) {
    if (!existsSync(f)) { console.error(RED(`  ✗ R0 待判文件不存在：${f}`)); process.exit(2); }
    const work = readFileSync(f, 'utf8');
    const base = againstFile ? readFileSync(againstFile, 'utf8') : readGit(against, f);
    if (base === null) {
        // ref 是好的，只是这个文件在基线里还没有 ⇒ 新增文件，"比不了"是提示不是红
        console.log(YLW(`  · ${f.split('/').pop()}：基线 ${against} 里还没有这个文件 ⇒ 本轮比不了，跳过（不是"它没问题"）`));
        skipped.push(f);
        continue;
    }
    judged++;
    const r = check(base, work, {
        minRatio, label: f.split('/').pop(),
        baseRef: `基线 ${againstFile ? `文件 ${againstFile}` : against}`,
    });
    problems = problems.concat(r.problems);
    inert = inert.concat(r.inert);
    console.log(r.lines.join('\n'));
}
if (judged === 0) {
    console.error(RED(`\n[check-ledger-intact] 一个文件都没判成（${skipped.length} 个都是新增）——这不是"通过"，是没有对照物。`));
    process.exit(2);
}
for (const p of problems) console.error(RED(`  ✗ ${p}`));
if (problems.length) {
    console.error(RED('\n[check-ledger-intact] 台账少了东西——先别提交，按 HEAD 的 blob 补回来（同日两起事故都是这么救的）。'));
    process.exit(1);
}
if (inert.length) {
    console.log(YLW(`  本轮未生效：${inert.map(i => `${i.label} 的 ${i.rule}（${i.note}）`).join('；')}`));
    console.log(YLW('           ——别把这句读成"那几条也绿了"；它只是说明基线里没有可对账的形状。'));
}
if (skipped.length) {
    console.log(YLW(`  比不了（基线里没有）：${skipped.map(f => f.split('/').pop()).join('、')}——新增文件，下一轮才有对照物`));
}
console.log(GRN(`  ✓ 判据成立：判了 ${judged} 个文件，上膛的 ${['R0', 'R1', 'R2', 'R3'].filter(r => !inert.some(i => i.rule === r)).join('/')} 都没说"少了"`
    + '（内容改动它不管，那是 review 的事）'));
