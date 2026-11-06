#!/usr/bin/env node
/**
 * 提交树 import 自足性门禁（PMX 第二轮复核产物，钉的是台账 §102.9 / §103 / §104.6 / §105.3
 * 连着四轮撞到的同一个缺陷族）。
 *
 * 缺陷形状：**调用侧与测试已 `git add`，被引用的定义与实现还躺在工作树里没 add。**
 * 于是本地全绿（构建、单测、产物回看都在工作树坐标上跑），而干净检出 / CI 从零构建 /
 * 单独 cherry-pick 那笔提交，在**解析期**就崩。2026-11-04 一天之内实测到五簇：
 * 媒体退休、invite 排行榜、审批提醒端口、社交通知装配 arity、资金受理态——
 * 其中资金那簇是 `WalletApplicationService` 20 处"找不到符号"加装配侧构造器 arity。
 *
 * 判据（判不了就报 2，绝不允许把"什么都没抓到"读成"干净"）：
 *  S1 存在性的唯一真源是 `git ls-tree -r --name-only <ref>`。工作树 `existsSync` 与索引
 *     `git ls-files` 在这一案上都是瞎的——它们恰恰会"看见"那个没被 add 的文件。
 *  S2 引用面用**一条** `git grep -I -n -E` 取回全部候选行；逐文件 `git show` 会 spawn 上千次。
 *     候选行 = `import com.feige.*` **以及**就地写全限定名的代码行。只 grep import 行时，装配层
 *     `new com.feige.v2.bootstrap.event.ApprovalReviewNotifier(...)` 这类引用（那只类至今没 add，
 *     台账 §108 实测）整批溜过去。注释行与 `package` 行不参与判据，末段无大写的是包名不是类型。
 *  S3 说明符末段可能是静态成员（`CommerceValues.utc`）或嵌套类（`ReviewRecord.Decision`）：
 *     逐层剥后缀，剥到任何一档是链上的类型文件就算"成员导入"（有锚点），全剥完仍无锚点才判缺。
 *     只认末段大写字母的那版实现把 85 条成员导入读成了断链（实测假红，量具自己先红）。
 *  S4 空转闸：跟踪面 0、`.java` 面 0、说明符 0、本地解析成功 0 —— 任一命中都是"不可用"，
 *     退出码 2，不允许与"缺失 0 处"共用一个读数。
 *  S5 前端面（本轮新增）：`apps/**` 里的 `import … from '…'`、`import '…'`、`require('…')`、
 *     scss 的 `@import '…'` 用同一把尺子量。缺陷形状与 Java 侧一字不差，而 Java 尺子根本看不见它——
 *     台账 §112.5 的第一发实测就是 `app.ts` 与四只页面引用的隐私弹层组件从未入链。
 *  S6 别名从**被审那棵树自己的**配置现读，且**每张表只管辖自己目录下的文件**：两个前端工程都定义
 *     `'@'`，合成一张表时后读的把先读的顶掉，实测把管理端 52 处 `@/test/mount-helper` 判成断链
 *     （链上那只文件一直在）。反向排序更糟：mini 的真断链会被解析进 admin 树而静默放绿。
 *  S7 前端空转闸：扫描面 0 / 说明符 0 / 解析成功 0 / 给了 `--web-config` 却读出 0 个键 ⇒ 退出码 2。
 *     注释行整行退出判据，行尾注释先切再抽说明符（散文里的反引号会伪造出一条名叫 `/` 的"引用"）。
 *  S8 成员档（本轮新增）：宿主 C 在链上（S2/S3 只锚到 C 就收工了），但 `a.b.C.m` 里那个 m
 *     声明在哪儿它不知道。实测正是这一档漏的：`JooqContentReportRepository:4-5` 静态导入
 *     `PlatformValues.conflictKey` / `.conflictsOn` 已入链，而这两枚方法在工作树里躺着、链上那份
 *     `PlatformValues.java` 连名字都没出现——S2/S3 一路绿灯，只有编译才抓得到（台账 §115）。
 *     就地写全的 `DuplicateKeys.conflictsOn(…)` 同一个洞：链上 5 只文件 10 处调用、定义不在链上。
 *     判红条件刻意取**最保守**的那一档：成员名在宿主字节里**压根不出现**。名字在场就当它落链了，
 *     不管声明形状对不对——量具宁可少报，也不能把 CI 冻在一个假红上（§102.9 那版"只认末段大写"
 *     把 85 条成员导入读成断链，就是假红反噬判据的前例）。宿主顶层声明带 extends/implements 时
 *     非继承不可排除，只记"存疑"不记红：本轮实测 20 只静态导入宿主 0 只带父类型，这一档今天不豁免任何东西。
 *
 * 用法：
 *   node scripts/v2/check-committed-tree-imports.mjs --selftest
 *   node scripts/v2/check-committed-tree-imports.mjs [--ref <rev> [--scope <dir>] [--prefix <pkg>]] [--json]
 *                                                    [--no-web] [--no-static-members]
 *                                                    [--web-scope <dir>] [--web-config <树上路径>] [--web-ext <a,b,c>]
 * 退出码：0 = 无缺失；1 = 有缺失；2 = 不可用（参数/仓库/git 崩或解析器空转）。
 *
 * 注意 1 退出码的读法：本门禁默认审 `HEAD`。审历史 ref 时"工作树未跟踪同名候选"那一行只是提示
 * （它反映**当前**工作树），不作为判据。
 * 注意 2 本门禁判的是"引用了一个链上不存在的本地类型/静态成员"（S2/S3 + S8）。它仍看不见
 * 另外两类形状：构造器 arity（调用侧入链、签名还在工作树）与接口新增方法（实现类/测试替身没覆盖）——
 * 台账 §115 实测到各一发。那两半只有编译能判，因此复核口径仍是"detached worktree 里
 * `mvn -DskipTests test-compile`"，本门禁只是把其中"解析期"那部分提前到不编译也能抓到。
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const DEF_SCOPES = ['server-v2'];
const DEF_PREFIX = 'com.feige.';

/**
 * S5 前端引用面（同一把尺子打到 apps/ 上）：`.vue/.ts/.tsx/.js/.jsx/.mjs/.scss/.css` 里的
 * `import … from '…'`、`import '…'`、`require('…')`、scss 的 `@import '…'`。
 * 缺陷形状与 Java 侧一字不差：页面已 add、它 import 的共享组件还躺在工作树里没 add。
 * 台账 §112.5 实测的第一发就是这一族——`app.ts:9` 与四只页面引用的隐私弹层组件从未入链，
 * 而 Java 尺子量不到它（`.java` 面里根本没有这条引用）。
 */
const DEF_WEB_SCOPES = ['apps/mini-program/src', 'apps/mini-program/custom-tab-bar', 'apps/admin/src'];
const DEF_WEB_CONFIGS = ['apps/admin/vite.config.ts', 'apps/mini-program/config/index.ts'];
/** 省略扩展名的补全表：`.d.ts` 必须在表里（生成的类型声明也是链上文件，漏这档会整批假缺失）。 */
const DEF_WEB_EXT = ['', '.ts', '.d.ts', '.tsx', '.vue', '.js', '.mjs', '.cjs', '.json', '.scss', '.css'];
const WEB_TYPES = /\.(vue|ts|tsx|js|jsx|mjs|scss|css)$/;
/**
 * POSIX ERE（不是 JS 正则）：`git grep -E` 吃 `(?:…)` 会直接 status 128。
 * 三类都得抓：`from '…'` / `require('…')`、副作用式 `import '…'`、scss 的 `@import '…'`。
 */
const WEB_GREP_ERE = "(from|require)[[:space:]]*\\(?[[:space:]]*[\"'`]"
    + "|^import[[:space:]]+[\"'`]"
    + "|@import[[:space:]]*(\\([^)]*\\)[[:space:]]*)?[\"'`]";

/**
 * 引用面 = import 行 + 就地写全限定名的代码行（`new com.feige.v2.x.Y(...)`、
 * `com.feige.v2.x.Y.class`、方法参数声明里的 FQN）。只 grep import 行时，装配层用全限定名
 * 引用一个未 add 的类型会整批溜过去——台账 §108 实测到一例（V2PlatformConfiguration 里
 * `new com.feige.v2.bootstrap.event.ApprovalReviewNotifier(...)` 已入链，那只类至今没 add）。
 */
function refEre(prefix) {
    const esc = prefix.replace(/[.]/g, '\\.');
    return `^import (static )?${esc}|${esc}[A-Za-z0-9_.]*[A-Z]`;
}

function parseArgs(argv) {
    const o = { ref: 'HEAD', scopes: [], prefix: DEF_PREFIX, json: false,
        web: true, members: true, webScopes: [], webConfigs: [], webExt: [...DEF_WEB_EXT] };
    for (let i = 0; i < argv.length; i++) {
        const a = argv[i];
        const val = () => {
            const v = argv[++i];
            if (v === undefined) throw new Error(`${a} 缺少参数`);
            return v;
        };
        if (a === '--ref') o.ref = val();
        else if (a === '--scope') o.scopes.push(val());
        else if (a === '--prefix') o.prefix = val();
        else if (a === '--json') o.json = true;
        else if (a === '--no-web') o.web = false;
        else if (a === '--no-static-members') o.members = false;
        else if (a === '--web-scope') o.webScopes.push(val());
        else if (a === '--web-config') o.webConfigs.push(val());
        else if (a === '--web-ext') o.webExt = val().split(',');
        else if (a.startsWith('--')) throw new Error(`未知选项 ${a}`);
    }
    if (o.scopes.length === 0) o.scopes = [...DEF_SCOPES];
    if (o.web && o.webScopes.length === 0) o.webScopes = [...DEF_WEB_SCOPES];
    if (o.web && o.webConfigs.length === 0) o.webConfigs = [...DEF_WEB_CONFIGS];
    if (a_isPrefixLike(o.prefix)) o.prefix = o.prefix.endsWith('.') ? o.prefix : `${o.prefix}.`;
    return o;
}
function a_isPrefixLike(p) {
    return typeof p === 'string' && p.length > 0;
}

function gitFactory(cwd) {
    return function git(args) {
        return execFileSync('git', args,
            { cwd, encoding: 'utf8', maxBuffer: 256 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] });
    };
}

/** `server-v2/feige-x/src/main/java/com/feige/v2/a/B.java` → `com.feige.v2.a.B`；非该形状返回 null。 */
function fqnOf(path) {
    const m = path.match(/src\/(?:main|test)\/java\/(.+)\.java$/);
    return m ? m[1].replace(/\//g, '.') : null;
}
/**
 * 一行 import 的说明符。`.*` 要跟着抽回来：通配静态导入的**宿主类型**同样必须在链上，
 * 而 `[\w.]+` 撞不到 `*`，旧版让 6 条通配导入整批不进分母（`resolveSpec` 里那支 `.*` 分支
 * 一直是死代码）。成员逐个校验只在非通配那档做，见 S8。
 */
function importOf(line) {
    const m = line.match(/^\s*import\s+(?:static\s+)?([\w.]+(?:\.\*)?)\s*;/);
    return m ? m[1] : null;
}
/**
 * 一行里的本地类型引用说明符。import 行沿用 `importOf`；其余代码行抽"就地写全"的 FQN。
 * 两类噪声明确排除：注释/文档行（javadoc 提到一个已改名的类不该红），以及
 * `package com.feige.v2.x;` / `"com.feige.v2.config"` 这种末段全小写的——那是包名不是类型。
 */
function refsOf(line, prefix) {
    const t = line.trim();
    if (/^import[\s(]/.test(t)) {
        const f = importOf(t);
        return f && f.startsWith(prefix) ? [f] : [];
    }
    if (/^(\/\/|\/\*|\*)/.test(t) || /^package\s/.test(t)) return [];
    const re = new RegExp(`\\b${prefix.replace(/[.]/g, '\\.')}[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*`, 'g');
    const out = [];
    for (const m of line.matchAll(re)) {
        const tail = m[0].slice(prefix.length).split('.');
        if (tail.some((s) => /^[A-Z]/.test(s))) out.push(m[0]);
    }
    return out;
}
/**
 * S3：逐层剥后缀。`com.feige.v2.db.CommerceValues.utc` 锚到 `CommerceValues`，
 * `...SecondhandListingReviewRepository.ReviewRecord.Decision` 锚到那个文件；
 * 一路剥到底都碰不到链上类型才算真断链（剥到 `com` 这种包名不会命中，因为 Set 里只有类型 FQN）。
 */
function resolveSpec(fqn, typeSet) {
    if (fqn.endsWith('.*')) return fqn.slice(0, -2);
    let cur = fqn;
    for (;;) {
        if (typeSet.has(cur)) return cur;
        const i = cur.lastIndexOf('.');
        if (i <= 0) return null;
        cur = cur.slice(0, i);
    }
}

function audit(o, git) {
    const tracked = git(['ls-tree', '-r', '--name-only', o.ref]).split('\n').filter(Boolean);
    const javaFiles = tracked.filter((p) => p.endsWith('.java') && o.scopes.some((s) => p.startsWith(`${s}/`)));
    const typeSet = new Set(javaFiles.map(fqnOf).filter(Boolean));
    // FQN → 路径：多模块里同一 FQN 可能同时存在于 main 与另一模块的 test 夹具，取列表，
    // 成员只要出现在其中任一份字节里就算落链（宁可少报，见 S8）。
    const typePath = new Map();
    for (const p of javaFiles) {
        const f = fqnOf(p);
        if (!f) continue;
        const cur = typePath.get(f);
        if (cur) cur.push(p);
        else typePath.set(f, [p]);
    }
    // S2：一条 git grep 拿回全部候选引用行。零命中时 git 的退出码是 1（正常空面），
    // 其它非零码是崩溃 —— 只接 1，其余抛出，否则会把崩溃读成"审计通过"。
    let grep = '';
    try {
        grep = git(['grep', '-I', '-n', '-E', refEre(o.prefix), o.ref, '--', ...o.scopes.map((s) => `${s}/**/*.java`)]);
    } catch (err) {
        if (err.status !== 1) {
            throw new Error(`git grep 失败（status ${err.status}）：${String(err.stderr || err.message).trim().slice(0, 240)}`);
        }
        grep = typeof err.stdout === 'string' ? err.stdout : '';
    }
    const seen = new Set();
    const misses = [];
    const memberRefs = [];
    let counted = 0;
    let resolved = 0;
    for (const line of grep.split('\n')) {
        if (!line) continue;
        const m = line.match(/^(.+?):(\d+):([\s\S]*)$/);
        if (!m) continue;
        const file = m[1].startsWith(`${o.ref}:`) ? m[1].slice(o.ref.length + 1) : m[1];
        const isImportLine = /^import[\s(]/.test(m[3].trim());
        const st = line2static(m[3], o.prefix);
        for (const fqn of refsOf(m[3], o.prefix)) {
            const key = `${file}|${fqn}`;
            if (seen.has(key)) continue;
            seen.add(key);
            counted++;
            if (resolveSpec(fqn, typeSet) === null) misses.push({ file, line: Number(m[2]), fqn });
            else resolved++;
            // S8 的输入：宿主之后的成员段。静态导入那一档逐段判（Java 语法保证都在那只文件里），
            // 就地全限定名那一档只判第一段（往后走跨类型）。通配静态导入两边都不进。
            if (isImportLine) { if (st !== null) memberRefs.push({ file, line: Number(m[2]), fqn: st, origin: 'static' }); }
            else memberRefs.push({ file, line: Number(m[2]), fqn, origin: 'inplace' });
        }
    }
    return { tracked: tracked.length, javaFiles: javaFiles.length, types: typeSet.size,
        specs: seen.size, counted, resolved, misses, memberRefs, typePath };
}

/** S8 的入口形状：只认 `import static <prefix>xxx;` 且非通配；通配交给宿主类型那一档（S2/S3）。 */
function line2static(rawLine, prefix) {
    const m = rawLine.match(/^\s*import\s+static\s+([\w.]+)(\.\*)?\s*;/);
    if (!m || m[2]) return null;
    return m[1].startsWith(prefix) ? m[1] : null;
}

/** 宿主顶层声明那一段（类名 → 第一个 `{`/`;`，允许换行）；不是声明行返回 null。 */
function hostHeader(src, hostName) {
    const d = src.match(new RegExp(`^[ \\t]*(?:(?:public|private|protected|final|abstract|sealed|static|strictfp)[ \\t]+)*`
        + `(?:class|interface|enum|record|@interface)[ \\t]+${hostName}[ \\t]*[\\s\\S]{0,300}?[{};]`, 'm'));
    return d === null ? null : d[0];
}

/**
 * 宿主顶层声明（不是文件里任意一处 extends）带父类型 ⇒ 成员可能是继承来的，不许判红。
 * 头部取「类名 → 第一个 `{`/`;`」这一段，允许换行：跨行写的 `extends` 不能被漏掉；
 * 这一段在合法 Java 里除了 implements 列表装不下别的，所以也不会把注释里的 extends 读进来。
 * 只吃类名后一个空格的写法实测让 `extends Base` 整段留在判据之外（selftest 两条就是这么先红的）。
 */
function hostHasSupertype(src, hostName) {
    const h = hostHeader(src, hostName);
    return h !== null && /\b(extends|implements)\b/.test(h);
}

/**
 * JDK 保证存在、但源码里一次都不会写出来的成员 ⇒ 名字缺席不构成定罪，直接跳过。
 * `enum` 的 `values()` / `valueOf(String)` 是编译器合成的（枚举隐式继承 java.lang.Enum，
 * 源文件里没有 extends 字样，所以走不到上面那条继承豁免），实测 HEAD 上 15 发假红全是这两个名字。
 * Object 那一组对 class/interface 同理——记录里它们也只可能来自 JDK。
 * 注意 `name`/`ordinal` 是 Enum 的实例方法、`clone`/`finalize` 是 JDK 保留名，一并豁免。
 */
const JDK_MEMBERS = new Set(['toString', 'hashCode', 'equals', 'getClass', 'notify', 'notifyAll',
    'wait', 'clone', 'finalize', 'compareTo']);
const ENUM_MEMBERS = new Set(['values', 'valueOf', 'name', 'ordinal']);
function memberIsJdkSynthetic(name, src, hostName) {
    if (JDK_MEMBERS.has(name)) return true;
    const h = hostHeader(src, hostName);
    return h !== null && /\benum[ \t]+/.test(h) && ENUM_MEMBERS.has(name);
}

/**
 * S8：把「宿主之后的成员段」拿去链上那份宿主文件字节里验一次。判红只用"名字压根不出现"这一档——
 * 这是"定义侧那次改动没落链"的独有签名，且不会因继承/声明写法差异而假红。
 * 宿主自己不在链上的情况直接跳过：S2/S3 已经在那条上报过了。
 *
 * 两档输入口径不同，必须分开：
 *  · `origin: 'static'`（`import static a.b.C.m` / `C.Inner.m`）——Java 语法保证 host 之后每一段
 *    都声明在那只文件里（中间段是嵌套类型），所以逐段都判。
 *  · `origin: 'inplace'`（就地写全 `C.m(...)`、`C.f.g(...)`）——链只能保证第一段是宿主的成员，
 *    往后走就跨到别的类型上了，所以只判第一段；`C.class` 类字面量整条豁免（`class` 不是成员，
 *    interface 那份文件里可以一次都不出现）。
 *    就地这一档不是可选项：§115 实测 `DuplicateKeys.conflictsOn` 链上 5 只文件 10 处调用、
 *    定义却不在链上，全部写成就地全限定名——只查 import static 对这 10 处完全看不见。
 */
function auditMembers(o, git, memberRefs, typePath) {
    const cache = new Map();
    const unread = [];
    const bytesOf = (path) => {
        if (!cache.has(path)) {
            let src = null;
            try { src = git(['show', `${o.ref}:${path}`]); } catch { src = null; }
            if (src === null) { unread.push(path); src = ''; }
            cache.set(path, src);
        }
        return cache.get(path);
    }
    const seen = new Set();
    const misses = [];
    const doubtful = [];
    let combos = 0;
    for (const r of memberRefs) {
        const segs = r.fqn.split('.');
        let host = null;
        for (let take = segs.length; take >= 1; take--) {
            const cand = segs.slice(0, take).join('.');
            if (typePath.has(cand)) { host = cand; break }
        }
        if (host === null) continue;
        let members = segs.slice(host.split('.').length);
        if (r.origin === 'inplace') {
            if (members[0] === 'class') continue;
            members = members.slice(0, 1);
        }
        if (members.length === 0) continue;
        const paths = typePath.get(host);
        const srcs = paths.map(bytesOf);
        const hostName = host.split('.').pop();
        for (const name of members) {
            if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) continue;
            const key = `${host}|${name}`;
            if (seen.has(key)) continue;
            seen.add(key);
            if (srcs.some((s) => memberIsJdkSynthetic(name, s, hostName))) continue;
            combos++;
            if (srcs.some((s) => new RegExp(`\\b${name}\\b`).test(s))) continue;
            const inherited = srcs.some((s) => hostHasSupertype(s, hostName));
            (inherited ? doubtful : misses).push({ file: r.file, line: r.line, fqn: r.fqn, host, member: name, origin: r.origin });
        }
    }
    return { combos, refs: memberRefs.length, hostsRead: cache.size, unread, misses, doubtful };
}

/** S8 的空转闸：这一档没吃到东西时，"成员缺失 0 处"不能读成"成员都自足"。 */
function unusableMemberReason(m) {
    if (m.refs === 0) return '一条"类型 + 成员"形状的本地引用都没吃到 ⇒ 成员档没有分母';
    if (m.combos === 0) return '宿主都在链上却没有一个成员被校验 ⇒ 剥后缀没锚到宿主';
    if (m.hostsRead === 0) return '宿主字节读了 0 只 ⇒ `git show` 没被执行，成员判据是空跑';
    if (m.unread.length > 0) return `宿主字节读不出来（链上有路径却 show 不到）：${m.unread.slice(0, 3).join(',')}`;
    return null;
}

/**
 * "本地为什么全绿"的坐标：S8 报的成员缺失，宿主文件本身在链上，所以差异只能来自
 * **工作树里那份改了没提交**（或整只新文件还没 add）。这一行只反映当前工作树，审历史 ref 时是提示。
 */
function dirtyHosts(git, typePath, hosts) {
    const paths = hosts.flatMap((h) => typePath.get(h) ?? []);
    if (paths.length === 0) return [];
    try {
        return git(['status', '--porcelain', '--', ...paths]).split('\n').map((l) => l.trimEnd()).filter(Boolean);
    } catch {
        return null;
    }
}

/** S4 空转闸：任一形状命中都是"不可用"，绝不允许与"缺失 0 处"共用一个读数。 */
function unusableReason(r) {
    if (r.tracked === 0 || r.javaFiles === 0) return '跟踪面或 .java 面为 0';
    if (r.counted === 0) return '一条本地类型引用（import 或就地全限定名）都没抓到 ⇒ 判据口径或仓库形状变了';
    if (r.resolved === 0 && r.misses.length === 0) return '解析成功 0 条 ⇒ 解析器没认路';
    return null;
}

/** 定罪之后要说清"本地为什么全绿"：目标以未跟踪状态躺在工作树里。这一行只反映当前工作树。 */
function untrackedCandidates(git, misses) {
    let others;
    try {
        others = git(['ls-files', '--others', '--exclude-standard']).split('\n').filter(Boolean);
    } catch {
        return null;
    }
    const names = new Set(misses.map((x) => x.fqn.replace(/\.\*$/, '').split('.').pop()));
    return others.filter((p) => names.has(p.split('/').pop().replace(/\.java$/, '')));
}

// ==================== S5/S6/S7：前端引用面（同一把尺子，坐标仍是 git ls-tree） ====================

/** `a/b/../c/index.ts` → `a/c/index.ts`（不碰文件系统：这只是说明符拼接，存在性由 tracked Set 判）。 */
function pathJoin(...parts) {
    const out = [];
    for (const part of parts) {
        if (!part) continue;
        for (const seg of String(part).split('/')) {
            if (seg === '' || seg === '.') continue;
            if (seg === '..') { out.pop(); continue; }
            out.push(seg);
        }
    }
    return out.join('/');
}
function parentDir(p) {
    const i = p.lastIndexOf('/');
    return i < 0 ? '' : p.slice(0, i);
}

/**
 * S6 别名从**被审那棵树自己的**配置现读，绝不读工作树那份：主树可能已经改过别名而链上那笔没有。
 * 两种形状都认：Taro 的 `path.resolve(__dirname, …)` 与 Vite 的 `resolve(__dirname, …)`
 * （管理端 vite.config.ts:29-31 就是后者——只认前者的那版实现读出 0 个键，`@/x` 会被误归
 * "外部包"而永不判缺，正是静默假绿的形状）。
 *
 * **每张表绑在自己的配置目录上**，不能合成一张：两个前端工程都定义了 `'@'`
 * （admin → apps/admin/src、mini → apps/mini-program/src），合成一张时后读的把先读的顶掉，
 * 于是 admin 的 52 处 `@/test/mount-helper` 被判成断链（实测假红，链上那只文件一直在）。
 * 反向排序同样致命——若顶掉的是 admin 那份，mini 的真断链就会被解析到 admin 树里而静默放绿。
 * @returns Array<{dir: string, map: Record<string,string>}> 按目录深度降序，就近取第一张表
 */
function readWebAlias(git, ref, configs) {
    const tables = [];
    for (const config of configs) {
        let src;
        try {
            src = git(['show', `${ref}:${config}`]);
        } catch {
            continue;
        }
        const block = src.match(/alias:\s*\{([\s\S]*?)\n\s{2,}\}/);
        if (!block) continue;
        const configDir = parentDir(config);
        const map = {};
        for (const m of block[1].matchAll(/['"]([^'"]+)['"]\s*:\s*(?:path\.)?resolve\(([^)]*)\)/g)) {
            const segs = m[2].split(',').map((s) => s.trim());
            if (segs[0] !== '__dirname') continue;
            map[m[1]] = pathJoin(configDir, ...segs.slice(1).map((s) => s.replace(/^['"]|['"]$/g, '')));
        }
        if (Object.keys(map).length) tables.push({ dir: configDir, map });
    }
    return tables.sort((a, b) => b.dir.length - a.dir.length);
}

/** 取"管辖这只文件"的那张别名表：表目录是文件路径前缀里最深的那张（tables 已按深度降序）。 */
function aliasTableFor(file, tables) {
    return tables.find((t) => t.dir === '' || file.startsWith(`${t.dir}/`)) ?? null;
}

/** 一行里的前端本地说明符：from/require/import 与 scss 的 @import；相对与别名都算本地候选。 */
function webSpecifiers(rawLine) {
    // 行尾注释先切掉（只在 `//` 前有空白时切，`'https://a'` 这种串里的双斜杠不受影响）：
    // 注释里的反引号散文会伪造说明符，实测把 `from`/`to` 那样的写法读成一条名叫 `/` 的引用。
    const cut = rawLine.search(/\s\/\//);
    const line = cut >= 0 ? rawLine.slice(0, cut) : rawLine;
    const found = [];
    for (const m of line.matchAll(/\b(?:from|require|import)\s*\(?\s*['"`]([^'"`]+)['"`]/g)) found.push(m[1]);
    for (const m of line.matchAll(/@import\s+(?:\([^)]*\)\s*)?['"`]([^'"`]+)['"`]/g)) found.push(m[1]);
    return [...new Set(found)];
}

/**
 * 注释/文档行不参与判据。散文里的反引号会伪造出说明符：
 * `* 时间窗：显式 \`from\`/\`to\` 优先` 这一行被 `from` + 反引号 + `/` + 反引号 抽成了一条
 * 名为 `/` 的"引用"（实测假红一只，源文件是管理端 dashboard 的注释）。
 * 代价是"注释掉的 import"也不算引用——那本来就不是引用。
 */
function isWebProseLine(line) {
    const t = line.trim();
    return /^(\/\/|\/\*|\*|-->|<!--|\*\/)/.test(t);
}

/**
 * 省略扩展名补全 + 目录 index.*。`''` 那一档是"说明符写全了扩展名"，必须留在表首，
 * 否则所有带扩展名的引用都会假报缺失（实测过同族翻车）。
 */
function resolveWebFile(base, tracked, exts) {
    for (const e of exts) if (tracked.has(base + e)) return base + e;
    for (const e of exts) if (e !== '' && tracked.has(`${base}/index${e}`)) return `${base}/index${e}`;
    return null;
}

/** 返回链上路径 / 'external'（裸包名，不算缺失）/ null（判缺）。aliasTables 为空时按"无别名"处理。 */
function resolveWebSpec(spec, fromFile, aliasTables, tracked, exts) {
    if (spec.startsWith('.')) return resolveWebFile(pathJoin(parentDir(fromFile), spec), tracked, exts);
    const table = aliasTableFor(fromFile, aliasTables);
    if (table) {
        const key = Object.keys(table.map).filter((k) => spec === k || spec.startsWith(`${k}/`))
            .sort((a, b) => b.length - a.length)[0];
        if (key !== undefined) return resolveWebFile(pathJoin(table.map[key], spec.slice(key.length)), tracked, exts);
    }
    // 绝对/`~` 开头的说明符既不是裸包名也没有本地锚点：判缺（webpack 的 ~ 前缀同理）
    if (spec.startsWith('/') || spec.startsWith('~')) return null;
    return 'external';
}

function auditWeb(o, git) {
    const tracked = new Set(git(['ls-tree', '-r', '--name-only', o.ref]).split('\n').filter(Boolean));
    const inScope = (f) => o.webScopes.some((s) => f.startsWith(`${s.replace(/\/$/, '')}/`));
    const files = [...tracked].filter((f) => inScope(f) && WEB_TYPES.test(f));
    const aliasTables = readWebAlias(git, o.ref, o.webConfigs);
    let grep = '';
    try {
        grep = git(['grep', '-I', '-n', '-E', WEB_GREP_ERE, o.ref, '--', ...o.webScopes]);
    } catch (err) {
        // 零命中的退出码是 1（正常空面），其它非零是崩溃 ⇒ 只接 1
        if (err.status !== 1) {
            throw new Error(`git grep（前端面）失败（status ${err.status}）：${String(err.stderr || err.message).trim().slice(0, 240)}`);
        }
        grep = typeof err.stdout === 'string' ? err.stdout : '';
    }
    const seen = new Set();
    const misses = [];
    let resolved = 0;
    let external = 0;
    for (const line of grep.split('\n')) {
        if (!line) continue;
        const m = line.match(/^(.+?):(\d+):([\s\S]*)$/);
        if (!m) continue;
        const file = m[1].startsWith(`${o.ref}:`) ? m[1].slice(o.ref.length + 1) : m[1];
        if (!inScope(file) || !WEB_TYPES.test(file)) continue;
        if (isWebProseLine(m[3])) continue;
        for (const spec of webSpecifiers(m[3])) {
            const key = `${file}|${spec}`;
            if (seen.has(key)) continue;
            seen.add(key);
            const r = resolveWebSpec(spec, file, aliasTables, tracked, o.webExt);
            if (r === 'external') external++;
            else if (r === null) misses.push({ file, line: Number(m[2]), spec });
            else resolved++;
        }
    }
    const aliasKeys = [...new Set(aliasTables.flatMap((t) => Object.keys(t.map)))];
    return { tracked: tracked.size, webFiles: files.length, specs: seen.size, resolved, external,
        misses, aliasKeys, aliasTables: aliasTables.map((t) => `${t.dir}: ${Object.keys(t.map).join('|')}`) };
}

/** S7 前端空转闸：任一形状命中都是"不可用"，绝不允许与"缺失 0 处"共用一个读数。 */
function unusableWebReason(r, configsGiven) {
    if (r.webFiles === 0) return '前端扫描面为 0 ⇒ 目录搬过或 ref 不存在';
    if (r.specs === 0) return '一条前端本地说明符都没抓到 ⇒ 判据口径或仓库形状变了';
    if (r.resolved === 0 && r.misses.length === 0) return '本地/别名解析成功 0 条 ⇒ 解析器没认路';
    if (configsGiven.length && r.aliasKeys.length === 0) {
        return `给了 --web-config（${configsGiven.join(',')}）却读出 0 个 alias ⇒ 配置形状变了，`
            + "'@/x' 会被误归\"外部包\"而永不判缺";
    }
    return null;
}

/** 前端目标的未跟踪同名候选：按文件名（含扩展名与省略扩展名两种写法）匹配。 */
function untrackedWebCandidates(git, misses) {
    let others;
    try {
        others = git(['ls-files', '--others', '--exclude-standard']).split('\n').filter(Boolean);
    } catch {
        return null;
    }
    const names = new Set();
    for (const x of misses) {
        const tail = x.spec.split('/').pop();
        names.add(tail);
        for (const e of DEF_WEB_EXT) if (e) names.add(tail + e);
    }
    return others.filter((p) => names.has(p.split('/').pop()));
}

function selftest() {
    const typeSet = new Set([
        'com.feige.v2.db.CommerceValues',
        'com.feige.v2.a.B',
        'com.feige.v2.repo.ReviewRepository',
    ]);
    const cases = [
        ['类型导入直接命中', resolveSpec('com.feige.v2.db.CommerceValues', typeSet), 'com.feige.v2.db.CommerceValues'],
        ['静态成员导入锚到宿主类', resolveSpec('com.feige.v2.db.CommerceValues.utc', typeSet), 'com.feige.v2.db.CommerceValues'],
        ['多级嵌套类锚到文件', resolveSpec('com.feige.v2.a.B.ReviewRecord.Decision', typeSet), 'com.feige.v2.a.B'],
        ['通配导入取包前缀', resolveSpec('com.feige.v2.db.*', typeSet), 'com.feige.v2.db'],
        ['宿主类不在链上必须仍判缺', resolveSpec('com.feige.v2.gone.Member.x', new Set(['com.feige.v2.a.B'])), null],
        ['包名不算类型（剥到底也不许命中）', resolveSpec('com.feige.v2.nowhere.Type', new Set(['com.feige.v2.db.CommerceValues'])), null],
        ['import 行抽取', importOf('import static com.feige.v2.a.B.C;'), 'com.feige.v2.a.B.C'],
        // 通配静态导入的宿主类型同样必须在链上；`[\w.]+` 撞不到 `*`，旧版让这 6 条整批不进分母。
        ['通配静态导入抽出宿主（交给 S3 锚宿主，不逐个判成员）',
            importOf('import static com.feige.v2.a.B.*;'), 'com.feige.v2.a.B.*'],
        ['静态档只吃本地前缀的 import static 非通配',
            line2static('import static com.feige.v2.a.B.utc;', DEF_PREFIX), 'com.feige.v2.a.B.utc'],
        ['静态档放过通配（逐个成员判不了）', line2static('import static com.feige.v2.a.B.*;', DEF_PREFIX), null],
        ['静态档放过非本地前缀', line2static('import static java.util.List.of;', DEF_PREFIX), null],
        ['静态档放过普通类型导入', line2static('import com.feige.v2.a.B;', DEF_PREFIX), null],
        ['宿主顶层声明带 extends/implements 才算继承面（文件别处的 extends 不算）',
            hostHasSupertype('class Helper extends Base {}\nfinal class B { static int utc = 1; }\n', 'B'), false],
        ['宿主顶层 implements ⇒ 成员缺席只能记存疑',
            hostHasSupertype('public class B implements Runnable { static int utc = 1; }', 'B'), true],
        ['宿主声明跨行写 extends 也要认（只扫单行就把豁免形同虚设）',
            hostHasSupertype('public class Child\n        extends Base\n{ static int utc = 1; }\n', 'Child'), true],
        // 枚举的 values()/valueOf(String) 是编译器合成的，源文件里一次都不会出现；
        // 枚举又隐式继承 java.lang.Enum（源码里没有 extends），所以走不到上面那条继承豁免。
        // 实测 HEAD 上 17 发成员红里 15 发是这两个名字——不豁免就是把假红写进 CI。
        ['枚举的 values 是合成成员，缺席不定罪',
            memberIsJdkSynthetic('values', 'public enum State { ON, OFF; }', 'State'), true],
        ['枚举的 valueOf/name/ordinal 同理',
            ['valueOf', 'name', 'ordinal'].every((n) => memberIsJdkSynthetic(n, 'public enum State { ON }', 'State')), true],
        ['豁免只对枚举开：同一个名字挂在 class 宿主上仍照常进分母',
            memberIsJdkSynthetic('values', 'public class State { static int[] values() { return null; } }', 'State'), false],
        ['枚举里真没落链的成员不许被豁免顺手放过',
            memberIsJdkSynthetic('ghost', 'public enum State { ON, OFF; }', 'State'), false],
        ['非本地前缀不算', importOf('import java.util.List;').startsWith(DEF_PREFIX), false],
        ['src/test 也算类型面', fqnOf('server-v2/feige-x/src/test/java/com/feige/v2/a/IT.java'), 'com.feige.v2.a.IT'],
        ['非 java 文件不算', fqnOf('server-v2/feige-x/pom.xml'), null],
        ['就地全限定名被抽出来', refsOf('    return new com.feige.v2.b.Shared(s);', DEF_PREFIX), ['com.feige.v2.b.Shared']],
        ['静态成员式全限定名保留整串（交给 S3 剥后缀）',
            refsOf('    x = com.feige.v2.db.CommerceValues.utc(t);', DEF_PREFIX), ['com.feige.v2.db.CommerceValues.utc']],
        ['package 声明行不算引用', refsOf('package com.feige.v2.a;', DEF_PREFIX), []],
        ['注释行不算引用（改名后的类不该把门禁红住）', refsOf(' * 见 com.feige.v2.a.Gone', DEF_PREFIX), []],
        ['纯包名（末段无大写）不算类型', refsOf('  log.warn("com.feige.v2.config 缺省");', DEF_PREFIX), []],
        ['非本地前缀的全限定名不算', refsOf('  new org.springframework.util.Assert();', DEF_PREFIX), []],
        // ---------- S5/S6 前端解析器 ----------
        ['前端：相对路径带扩展名命中',
            resolveWebSpec('../shared/Widget.vue', 'apps/ui/src/pages/x/index.vue', [],
                new Set(['apps/ui/src/pages/shared/Widget.vue']), DEF_WEB_EXT), 'apps/ui/src/pages/shared/Widget.vue'],
        ['前端：省略扩展名要能命中 .vue',
            resolveWebSpec('../shared/Widget', 'apps/ui/src/pages/x/index.vue', [],
                new Set(['apps/ui/src/pages/shared/Widget.vue']), DEF_WEB_EXT), 'apps/ui/src/pages/shared/Widget.vue'],
        ['前端：省略扩展名要能命中 .d.ts（生成的类型声明也是链上文件，漏这档会整批假缺失）',
            resolveWebSpec('./schema', 'apps/ui/src/pages/x/index.vue', [],
                new Set(['apps/ui/src/pages/x/schema.d.ts']), DEF_WEB_EXT), 'apps/ui/src/pages/x/schema.d.ts'],
        ['前端：目录 index.* 命中',
            resolveWebSpec('../list', 'apps/ui/src/pages/x/index.vue', [],
                new Set(['apps/ui/src/pages/list/index.ts']), DEF_WEB_EXT), 'apps/ui/src/pages/list/index.ts'],
        ['前端：别名命中（键在配置里是 resolve(__dirname, …) 形状）',
            resolveWebSpec('@/services/api/content', 'apps/ui/src/pages/x/index.vue',
                [{ dir: 'apps/ui', map: { '@': 'apps/ui/src' } }], new Set(['apps/ui/src/services/api/content.ts']), DEF_WEB_EXT),
            'apps/ui/src/services/api/content.ts'],
        ['前端：同一张表里长别名优先（@acme/core 不能被 @ 抢走）',
            resolveWebSpec('@acme/core', 'apps/ui/src/pages/x/index.vue',
                [{ dir: 'apps/ui', map: { '@': 'apps/ui/src', '@acme/core': 'packages/core/src/index.ts' } }],
                new Set(['packages/core/src/index.ts', 'apps/ui/src/core.ts']), DEF_WEB_EXT), 'packages/core/src/index.ts'],
        ['前端：目标不在链上必须判缺（null 才算有牙）',
            resolveWebSpec('../shared/Gone', 'apps/ui/src/pages/x/index.vue', [],
                new Set(['apps/ui/src/pages/shared/Widget.vue']), DEF_WEB_EXT), null],
        ['前端：别名指向不存在的子路径必须判缺',
            resolveWebSpec('@/services/api/nope', 'apps/ui/src/pages/x/index.vue', [{ dir: 'apps/ui', map: { '@': 'apps/ui/src' } }],
                new Set(['apps/ui/src/services/api/content.ts']), DEF_WEB_EXT), null],
        ['前端：裸包名归外部、不算缺失',
            resolveWebSpec('@tarojs/taro', 'apps/ui/src/pages/x/index.vue', [], new Set(), DEF_WEB_EXT), 'external'],
        ['前端：两张 @ 别名表各管各的工程（合成一张时后读的顶掉先读的，admin 的 @/x 会被解析进 mini 树）',
            resolveWebSpec('@/test/mount-helper', 'apps/admin/src/v2/views/x.spec.ts',
                [{ dir: 'apps/mini-program', map: { '@': 'apps/mini-program/src' } },
                    { dir: 'apps/admin', map: { '@': 'apps/admin/src' } }],
                new Set(['apps/admin/src/test/mount-helper.ts', 'apps/mini-program/src/v2/x.ts']), DEF_WEB_EXT),
            'apps/admin/src/test/mount-helper.ts'],
        ['前端：反向也要成立——mini 的文件不能被 admin 的表接走',
            resolveWebSpec('@/test/mount-helper', 'apps/mini-program/src/v2/pages/x/index.vue',
                [{ dir: 'apps/mini-program', map: { '@': 'apps/mini-program/src' } },
                    { dir: 'apps/admin', map: { '@': 'apps/admin/src' } }],
                new Set(['apps/admin/src/test/mount-helper.ts']), DEF_WEB_EXT), null],
        ['前端：说明符抽取认 scss @import', webSpecifiers(`@import '../../shared/icons.scss';`).length > 0, true],
        ['前端：说明符抽取认副作用 import', webSpecifiers(`import './shared/icons.scss'`).length > 0, true],
        ['前端：说明符抽取认动态 import()', webSpecifiers(`const m = await import('./lazy/Panel.vue')`).length > 0, true],
        // 注释行必须整行退出判据：散文里的反引号会伪造出说明符（实测在管理端 dashboard 的注释里
        // 抽出一条名叫 `/` 的"引用"——`from` 后紧跟反引号、再一个 `/`、再一个反引号）。
        ['前端：javadoc 式注释行不算引用（反引号散文伪造成 `/`）',
            isWebProseLine(' * 时间窗：显式 `from`/`to` 优先'), true],
        ['前端：行注释不算引用', isWebProseLine('// 见 ../shared/Gone.vue 的历史讨论'), true],
        ['前端：HTML 注释不算引用', isWebProseLine('<!-- 模板见 ../shared/Gone.vue -->'), true],
        ['前端：真 import 行不许被注释规则误杀',
            isWebProseLine("import Widget from '../shared/Widget.vue'"), false],
        ['前端：行尾注释里的引用照样算（前一半才是判据）',
            webSpecifiers("import Gone from '../shared/Gone' // 见 `from`/`to`").join(','), '../shared/Gone'],
        ['前端：切注释不许伤 URL（串里的 // 前面没有空白，不切）',
            webSpecifiers("const u = 'https://a/b' // 见 `from`/`to`").join(','), ''],
    ];
    let red = 0;
    for (const [name, got, want] of cases) {
        const ok = JSON.stringify(got) === JSON.stringify(want);
        if (!ok) red++;
        process.stdout.write(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : `（得到 ${JSON.stringify(got)}，期望 ${JSON.stringify(want)}）`}\n`);
    }
    const mustMiss = cases.filter((c) => c[2] === null).length;
    process.stdout.write(`\n解析器自证 ${cases.length} 条，红 ${red} 条（其中 ${mustMiss} 条是"必须判缺"的有牙用例）\n`);

    // 端到端双对照：造一个真 git 仓，只 add 调用侧 ⇒ 必须判缺；补 add 定义 ⇒ 必须 0 缺失。
    const fx = mkdtempSync(join(tmpdir(), 'gate-committed-tree-'));
    try {
        const g = gitFactory(fx);
        const dir = 'server-v2/feige-x/src/main/java/com/feige/v2/a';
        const deep = 'server-v2/feige-x/src/main/java/com/feige/v2/b';
        g(['init', '-q', '.']);
        mkdirSync(join(fx, dir), { recursive: true });
        mkdirSync(join(fx, deep), { recursive: true });
        writeFileSync(join(fx, dir, 'Consumer.java'),
            'package com.feige.v2.a;\nimport com.feige.v2.b.Shared;\npublic class Consumer { Shared s; }\n');
        // 同包/装配层常见的"就地写全限定名"：不写 import，所以旧口径对它完全看不见。
        writeFileSync(join(fx, dir, 'FqnUser.java'),
            'package com.feige.v2.a;\npublic class FqnUser { Object o = new com.feige.v2.b.Shared(); }\n');
        writeFileSync(join(fx, deep, 'Shared.java'), 'package com.feige.v2.b;\npublic class Shared {}\n');
        g(['add', `${dir}/Consumer.java`, `${dir}/FqnUser.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'red: 只 add 调用侧']);
        const r1 = audit({ ref: 'HEAD', scopes: DEF_SCOPES, prefix: DEF_PREFIX }, g);
        const byFile = r1.misses.map((x) => x.file.split('/').pop()).sort().join(',');
        const redOk = r1.misses.length === 2 && r1.misses.every((x) => x.fqn === 'com.feige.v2.b.Shared')
            && byFile === 'Consumer.java,FqnUser.java';
        process.stdout.write(`${redOk ? 'PASS' : 'FAIL'} 端到端红对照：只 add 调用侧的那笔必须判缺 2 处`
            + `（import 与就地全限定名各一处，实得 ${r1.misses.length}／${byFile}）\n`);
        g(['add', `${deep}/Shared.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'green: 补上定义']);
        const r2 = audit({ ref: 'HEAD', scopes: DEF_SCOPES, prefix: DEF_PREFIX }, g);
        const greenOk = r2.misses.length === 0 && r2.resolved === 2;
        process.stdout.write(`${greenOk ? 'PASS' : 'FAIL'} 端到端绿对照：补 add 后必须 0 缺失且解析成功 2（实得 ${r2.misses.length}/${r2.resolved}）\n`);
        // S4 的牙要真的被自证触到：拿一个扫描面为空的 ref 去跑闸函数本身。
        // （`git grep <ref> -- 不存在的路径` 在这里是退出码 1 的正常空面，不是崩溃。）
        const rEmpty = audit({ ref: 'HEAD', scopes: ['no-such-dir'], prefix: DEF_PREFIX }, g);
        const emptyReason = unusableReason(rEmpty);
        const emptyOk = emptyReason !== null;
        process.stdout.write(`${emptyOk ? 'PASS' : 'FAIL'} 空转闸：扫描面为空时必须判"不可用"（实得 ${JSON.stringify(emptyReason)}）\n`);
        const healthyOk = unusableReason(r2) === null;
        process.stdout.write(`${healthyOk ? 'PASS' : 'FAIL'} 空转闸不但能吃：补 add 后的健康树必须不被误判为不可用\n`);

        // ---------- S5/S6/S7 端到端双对照：前端面用同一把尺子 ----------
        const ui = 'apps/ui/src';
        const uiCfg = 'apps/ui/vite.config.ts';
        mkdirSync(join(fx, `${ui}/pages/x`), { recursive: true });
        mkdirSync(join(fx, `${ui}/pages/shared`), { recursive: true });
        mkdirSync(join(fx, `${ui}/services/api`), { recursive: true });
        writeFileSync(join(fx, `${ui}/pages/x/index.vue`),
            `<script setup lang="ts">\n// 时间窗：显式 \`from\`/\`to\` 优先（这一行不许被读成一条名叫 / 的引用）\n`
            + `import Widget from '../shared/Widget.vue'\n`
            + `import { listNotifications } from '@/services/api/content'\nimport Taro from '@tarojs/taro'\n</script>\n`);
        writeFileSync(join(fx, `${ui}/pages/shared/Widget.vue`), '<template><view /></template>\n');
        writeFileSync(join(fx, `${ui}/services/api/content.ts`), 'export const listNotifications = () => null\n');
        // 别名键写成 Vite 的 resolve(__dirname, …) 形状：只认 path.resolve 的那版实现在这里读出 0 键，
        // 于是 '@/services/api/content' 被误归外部包 —— 永不判缺的静默假绿。
        writeFileSync(join(fx, uiCfg),
            "import { defineConfig } from 'vite'\nimport { resolve } from 'path'\n"
            + "export default defineConfig({\n  resolve: {\n    alias: {\n      '@': resolve(__dirname, 'src'),\n    },\n  },\n})\n");
        const webOpts = { ref: 'HEAD', webScopes: [ui], webConfigs: [uiCfg], webExt: DEF_WEB_EXT };
        g(['add', `${ui}/pages/x/index.vue`, `${ui}/services/api/content.ts`, uiCfg]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'red: 页面入链、组件没入链']);
        const w1 = auditWeb(webOpts, g);
        const w1Misses = w1.misses.map((x) => x.spec).sort().join(',');
        // 缺失必须恰好是那只没 add 的组件（别名那条要能解析成功，否则说明 alias 根本没读到）
        const wRedOk = w1.misses.length === 1 && w1Misses === '../shared/Widget.vue'
            && w1.aliasKeys.join(',') === '@' && w1.resolved === 1;
        process.stdout.write(`${wRedOk ? 'PASS' : 'FAIL'} 前端红对照：只 add 页面时判缺 1 处且别名读出 '@'、解析成功 1`
            + `（实得缺 ${w1.misses.length}/${w1Misses}｜alias [${w1.aliasKeys.join(',')}]｜解析 ${w1.resolved}）\n`);
        g(['add', `${ui}/pages/shared/Widget.vue`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'green: 补上组件']);
        const w2 = auditWeb(webOpts, g);
        const wGreenOk = w2.misses.length === 0 && w2.resolved === 2;
        process.stdout.write(`${wGreenOk ? 'PASS' : 'FAIL'} 前端绿对照：补 add 后 0 缺失且解析成功 2（实得 ${w2.misses.length}/${w2.resolved}）\n`);
        // S7 的牙：配置路径给错（形状变了/文件不在那棵树上）时必须判"不可用"，
        // 因为那时 @/ 说明符会整批溜成"外部包"，缺失数恒 0。
        const wBadCfg = auditWeb({ ...webOpts, webConfigs: ['apps/ui/alias.config.nope.ts'] }, g);
        const wGuardReason = unusableWebReason(wBadCfg, ['apps/ui/alias.config.nope.ts']);
        const wGuardOk = wGuardReason !== null && wBadCfg.misses.length === 0;
        process.stdout.write(`${wGuardOk ? 'PASS' : 'FAIL'} 前端空转闸：给了 --web-config 却读出 0 个 alias 时必须判不可用`
            + `（而不是"缺失 0 处"，实得 ${JSON.stringify(wGuardReason)}）\n`);
        const wEmpty = auditWeb({ ...webOpts, webScopes: ['apps/nowhere/src'] }, g);
        const wEmptyOk = unusableWebReason(wEmpty, []) !== null;
        process.stdout.write(`${wEmptyOk ? 'PASS' : 'FAIL'} 前端空转闸：扫描面为空时必须判不可用\n`);

        // ---------- S8 端到端双对照：宿主在链上、成员没落链 ----------
        // 这一档的存在理由就是下面那条 blindByS3 对照：同一种断裂，S2/S3 看不见（宿主解析得到），
        // 只有把成员名拿去宿主那份链上字节里查一次才露出来——台账 §115 实测到的 PlatformValues 正是这一形。
        const preStaticRef = g(['rev-parse', 'HEAD']).trim();
        const memOpts = { ref: 'HEAD', scopes: DEF_SCOPES, prefix: DEF_PREFIX };
        const memAt = (git2) => { const r = audit(memOpts, git2); return { r, m: auditMembers(memOpts, git2, r.memberRefs, r.typePath) }; };
        writeFileSync(join(fx, dir, 'Consumer.java'),
            'package com.feige.v2.a;\nimport com.feige.v2.b.Shared;\n'
            + 'import static com.feige.v2.b.Shared.utc;\npublic class Consumer { Shared s; int v = utc(); }\n');
        writeFileSync(join(fx, deep, 'Shared.java'),
            'package com.feige.v2.b;\npublic class Shared { static int utc() { return 1; } }\n');
        g(['add', `${dir}/Consumer.java`, `${deep}/Shared.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'green: 宿主与成员一起落链']);
        const g1 = memAt(g);
        const mGreenOk = g1.m.misses.length === 0 && g1.m.combos === 1 && g1.m.hostsRead === 1
            && unusableMemberReason(g1.m) === null;
        process.stdout.write(`${mGreenOk ? 'PASS' : 'FAIL'} S8 绿对照：成员确实声明在宿主里时 0 缺失`
            + `（实得缺 ${g1.m.misses.length}｜组合 ${g1.m.combos}｜吃到引用 ${g1.m.refs}｜宿主 ${g1.m.hostsRead}`
            + `｜闸 ${JSON.stringify(unusableMemberReason(g1.m))}）\n`);

        // 缺陷复现 A：调用侧新增一行静态导入并提交，定义侧那一次改动没提交。
        writeFileSync(join(fx, dir, 'Consumer.java'),
            'package com.feige.v2.a;\nimport com.feige.v2.b.Shared;\n'
            + 'import static com.feige.v2.b.Shared.utc;\nimport static com.feige.v2.b.Shared.maybeLater;\n'
            + 'public class Consumer { Shared s; int v = utc() + maybeLater(); }\n');
        g(['add', `${dir}/Consumer.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'red: 只 add 引用侧']);
        const a4 = memAt(g);
        const r4 = a4.r;
        const mRed = a4.m;
        const mRedFqn = mRed.misses.map((x) => `${x.host}#${x.member}@${x.origin}`).join(',');
        const mRedOk = mRed.misses.length === 1 && mRedFqn === 'com.feige.v2.b.Shared#maybeLater@static'
            && mRed.combos === 2 && mRed.doubtful.length === 0;
        process.stdout.write(`${mRedOk ? 'PASS' : 'FAIL'} S8 红对照（import static 侧）：成员没落链那笔必须判缺 1 处`
            + `（实得 ${mRed.misses.length}／${mRedFqn}｜组合 ${mRed.combos}｜存疑 ${mRed.doubtful.length}）\n`);
        const blindByS3 = r4.misses.length === 0 && r4.resolved === r4.counted;
        process.stdout.write(`${blindByS3 ? 'PASS' : 'FAIL'} S8 不是 S2/S3 的重复：同一棵树上旧档必须 0 缺失`
            + `（宿主解析得到就是"通过"，实得缺 ${r4.misses.length}／计入 ${r4.counted}／解析 ${r4.resolved}）\n`);

        // 缺陷复现 B：同一种断裂写成就地全限定名（本仓 10 处 DuplicateKeys.conflictsOn 就是这个写法）。
        // `Shared.class` 是类字面量、`new Shared()` 没有成员段，两条都不许进分母。
        writeFileSync(join(fx, dir, 'FqnUser.java'),
            'package com.feige.v2.a;\npublic class FqnUser { Object o = new com.feige.v2.b.Shared();\n'
            + '  Class<?> k = com.feige.v2.b.Shared.class;\n'
            + '  int w = com.feige.v2.b.Shared.utc() + com.feige.v2.b.Shared.laterStillMissing(); }\n');
        g(['add', `${dir}/FqnUser.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'red: 就地全限定名的成员也没落链']);
        const mInplace = memAt(g).m;
        const mInplaceAdds = mInplace.misses.filter((x) => x.member === 'laterStillMissing')
            .map((x) => x.origin).join(',');
        const mInplaceOk = mInplace.misses.length === 2 && mInplaceAdds === 'inplace'
            && mInplace.combos === 3 && mInplace.doubtful.length === 0;
        process.stdout.write(`${mInplaceOk ? 'PASS' : 'FAIL'} S8 就地档：C.m(...) 的成员缺席判缺、C.class 与 new C() 不算成员`
            + `（实得缺 ${mInplace.misses.length}｜新增档 ${mInplaceAdds}｜组合 ${mInplace.combos}｜存疑 ${mInplace.doubtful.length}）\n`);

        // 补链：两侧成员一起声明进宿主，必须整档转绿。
        writeFileSync(join(fx, deep, 'Shared.java'),
            'package com.feige.v2.b;\npublic class Shared { static int utc() { return 1; }'
            + ' static int maybeLater() { return 2; } static int laterStillMissing() { return 3; } }\n');
        g(['add', `${deep}/Shared.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', 'green: 补上两侧成员']);
        const mFixed = memAt(g).m;
        const mFixedOk = mFixed.misses.length === 0 && mFixed.combos === 3;
        process.stdout.write(`${mFixedOk ? 'PASS' : 'FAIL'} S8 补链后必须转绿（实得缺 ${mFixed.misses.length}／组合 ${mFixed.combos}）\n`);

        // 继承豁免：宿主有父类型时成员缺席不能定罪，只能记存疑（假红会把 CI 冻死在一条合法代码上）。
        const ui2 = 'server-v2/feige-y/src/main/java/com/feige/v2/c';
        mkdirSync(join(fx, ui2), { recursive: true });
        writeFileSync(join(fx, ui2, 'Base.java'),
            'package com.feige.v2.c;\npublic class Base { public static final int SHARED_CONST = 7; }\n');
        writeFileSync(join(fx, ui2, 'Child.java'),
            'package com.feige.v2.c;\npublic final class Child extends Base { public static int own() { return 1; } }\n');
        writeFileSync(join(fx, ui2, 'UsesChild.java'),
            'package com.feige.v2.c;\nimport static com.feige.v2.c.Child.SHARED_CONST;\n'
            + 'public class UsesChild { int v = SHARED_CONST; }\n');
        g(['add', ui2]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', '对照: 继承来的静态成员']);
        const a6 = memAt(g);
        const mInh = a6.m;
        const mInhOk = mInh.misses.length === 0 && mInh.doubtful.length === 1
            && mInh.doubtful[0].member === 'SHARED_CONST' && mInh.doubtful[0].host.endsWith('.Child');
        process.stdout.write(`${mInhOk ? 'PASS' : 'FAIL'} S8 继承豁免：常量声明在父类时记存疑不记红`
            + `（实得缺 ${mInh.misses.length}｜存疑 ${mInh.doubtful.length}）\n`);

        // 枚举合成成员豁免必须只对 `values` 生效：同一个文件里再引用一个真没落链的成员，仍要红。
        // （没有这一条对照，"豁免"和"整档放过"长得一模一样。）
        writeFileSync(join(fx, ui2, 'State.java'), 'package com.feige.v2.c;\npublic enum State { ON, OFF; }\n');
        writeFileSync(join(fx, ui2, 'UsesState.java'),
            'package com.feige.v2.c;\npublic class UsesState {\n'
            + '  int n = com.feige.v2.c.State.values().length;\n'
            + '  int g = com.feige.v2.c.State.ghost();\n}\n');
        g(['add', `${ui2}/State.java`, `${ui2}/UsesState.java`]);
        g(['-c', 'user.email=gate@local', '-c', 'user.name=gate', 'commit', '-qm', '对照: 枚举合成成员豁免']);
        const mEnum = memAt(g).m;
        const enumMissNames = mEnum.misses.map((x) => x.member).sort().join(',');
        const mEnumOk = mEnum.misses.length === 1 && enumMissNames === 'ghost'
            && mEnum.doubtful.length === 1 && mEnum.combos === mFixed.combos + 2;
        process.stdout.write(`${mEnumOk ? 'PASS' : 'FAIL'} S8 枚举豁免只对合成成员开：values 不进分母、同文件里 ghost 照样判缺`
            + `（实得缺 ${mEnum.misses.length}／${enumMissNames}｜组合 ${mEnum.combos}，基线 ${mFixed.combos}+2）\n`);

        // S8 的空转闸：没有"类型+成员"面（就地 new 与无成员导入不算分母）的那笔提交上，
        // "成员缺失 0 处"不能读成"成员都自足"。
        const preOpts = { ...memOpts, ref: preStaticRef };
        const rPre = audit(preOpts, g);
        const mEmpty = auditMembers(preOpts, g, rPre.memberRefs, rPre.typePath);
        const mEmptyReason = unusableMemberReason(mEmpty);
        const mEmptyOk = mEmpty.misses.length === 0 && mEmptyReason !== null;
        process.stdout.write(`${mEmptyOk ? 'PASS' : 'FAIL'} S8 空转闸：没有成员面时必须判不可用`
            + `（而不是"成员缺失 0 处"，实得 ${JSON.stringify(mEmptyReason)}）\n`);

        const total = cases.length + 15;
        const fails = red + (redOk ? 0 : 1) + (greenOk ? 0 : 1) + (emptyOk ? 0 : 1) + (healthyOk ? 0 : 1)
            + (wRedOk ? 0 : 1) + (wGreenOk ? 0 : 1) + (wGuardOk ? 0 : 1) + (wEmptyOk ? 0 : 1)
            + (mGreenOk ? 0 : 1) + (mRedOk ? 0 : 1) + (blindByS3 ? 0 : 1) + (mInplaceOk ? 0 : 1)
            + (mFixedOk ? 0 : 1) + (mInhOk ? 0 : 1) + (mEnumOk ? 0 : 1) + (mEmptyOk ? 0 : 1);
        process.stdout.write(`\n自证分母 ${total} 条，红 ${fails} 条\n`);
        return fails === 0;
    } finally {
        rmSync(fx, { recursive: true, force: true });
    }
}

const argv = process.argv.slice(2);
if (argv.includes('--selftest') || argv.includes('--self-test')) process.exit(selftest() ? 0 : 1);

let opts;
try {
    opts = parseArgs(argv);
} catch (err) {
    process.stdout.write(`不可用：${err.message}\n`);
    process.exit(2);
}

const git = gitFactory(REPO);
let r;
let w = null;
let mem = null;
try {
    r = audit(opts, git);
    if (opts.web) w = auditWeb(opts, git);
    if (opts.members) mem = auditMembers(opts, git, r.memberRefs, r.typePath);
} catch (err) {
    process.stdout.write(`不可用：${err.message}\n`);
    process.exit(2);
}
const head = `被审树 ${opts.ref}｜跟踪文件 ${r.tracked}｜扫描面 .java ${r.javaFiles}｜链上类型 ${r.types}｜`
    + `本地类型引用说明符 ${r.counted}（去重 ${r.specs}）｜解析成功 ${r.resolved}｜缺失 ${r.misses.length} 处\n`;
process.stdout.write(head);
if (w) {
    process.stdout.write(`前端面 ${opts.webScopes.join(',')}｜扫描文件 ${w.webFiles}｜说明符 ${w.specs}（去重）｜`
        + `本地/别名解析成功 ${w.resolved}｜外部包 ${w.external}｜缺失 ${w.misses.length} 处｜`
        + `alias 现读键 [${w.aliasKeys.join(', ')}]\n`);
}
if (mem) {
    process.stdout.write(`成员面（S8）｜「类型+成员」引用 ${mem.refs} 条（import static 与就地全限定名两档）｜`
        + `宿主字节读了 ${mem.hostsRead} 只｜去重后 宿主|成员 ${mem.combos} 组｜成员不在宿主文件里 ${mem.misses.length} 处｜`
        + `存疑（宿主带父类型，继承不可排除，不判红）${mem.doubtful.length} 组\n`);
}
const unusable = unusableReason(r) ?? (w ? unusableWebReason(w, opts.webConfigs) : null)
    ?? (mem ? unusableMemberReason(mem) : null);
if (unusable !== null) {
    process.stdout.write(`不可用：${unusable} —— 本次结论作废\n`);
    process.exit(2);
}
const groups = new Map();
for (const m of r.misses) groups.set(m.fqn, (groups.get(m.fqn) ?? 0) + 1);
const webGroups = new Map();
for (const m of (w ? w.misses : [])) webGroups.set(m.spec, (webGroups.get(m.spec) ?? 0) + 1);
const memberMisses = mem ? mem.misses : [];
if (opts.json) {
    const { memberRefs, typePath, ...javaFace } = r;
    process.stdout.write(JSON.stringify({
        ref: opts.ref, ...javaFace, distinct: [...groups.keys()].sort(),
        members: mem && { refs: mem.refs, hostsRead: mem.hostsRead, combos: mem.combos,
            unread: mem.unread, misses: mem.misses, doubtful: mem.doubtful },
        web: w && { scopes: w.webScopes ?? opts.webScopes, webFiles: w.webFiles, specs: w.specs,
            resolved: w.resolved, external: w.external, aliasKeys: w.aliasKeys,
            misses: w.misses, distinct: [...webGroups.keys()].sort() },
    }, null, 2) + '\n');
} else {
    for (const m of r.misses) process.stdout.write(`MISS ${m.file}:${m.line} → '${m.fqn}'（该类型不在这棵树上）\n`);
    for (const m of (w ? w.misses : [])) process.stdout.write(`MISS ${m.file}:${m.line} → '${m.spec}'（该目标不在这棵树上）\n`);
    for (const m of memberMisses) {
        process.stdout.write(`MISS ${m.file}:${m.line} → '${m.fqn}'`
            + `（宿主 ${m.host} 在链上，但成员 '${m.member}' 在那份宿主文件里不出现）\n`);
    }
    for (const m of (mem ? mem.doubtful : [])) {
        process.stdout.write(`存疑 ${m.file}:${m.line} → '${m.fqn}'：宿主 ${m.host} 有父类型，`
            + `成员可能继承而来 ⇒ 本档不判红（只有编译能定）\n`);
    }
}
const totalMisses = r.misses.length + (w ? w.misses.length : 0) + memberMisses.length;
if (totalMisses > 0) {
    process.stdout.write('--- 按类型去重（真正缺的定义）---\n');
    for (const [fqn, n] of [...groups].sort((a, b) => b[1] - a[1])) {
        process.stdout.write(`${String(n).padStart(6)} ${fqn}\n`);
    }
    if (webGroups.size) {
        process.stdout.write('--- 按说明符去重（前端真正缺的目标）---\n');
        for (const [spec, n] of [...webGroups].sort((a, b) => b[1] - a[1])) {
            process.stdout.write(`${String(n).padStart(6)} ${spec}\n`);
        }
    }
    if (memberMisses.length) {
        process.stdout.write('--- 成员缺失（宿主入链、成员没入链）---\n');
        const byHost = new Map();
        for (const m of memberMisses) {
            const k = `${m.host}\t${m.member}`;
            byHost.set(k, (byHost.get(k) ?? 0) + 1);
        }
        for (const [k, n] of [...byHost].sort()) process.stdout.write(`${String(n).padStart(6)} ${k.replace('\t', '  ← 成员 ')}\n`);
        const hosts = [...new Set(memberMisses.map((m) => m.host))];
        const dirty = dirtyHosts(git, r.typePath, hosts);
        if (dirty === null) process.stdout.write('提示：读不到工作树状态，"本地为何全绿"要人工确认\n');
        else if (dirty.length) {
            process.stdout.write(`这些宿主文件在工作树里是"改了/新增了没提交"（链上那份是旧的 ⇒ 本地绿、干净检出红）：\n  ${dirty.join('\n  ')}\n`);
        } else process.stdout.write('宿主文件在工作树里也不脏 ⇒ 成员是真不存在（改名/删没/拼错），不是"忘了 add"\n');
    }
    if (r.misses.length) {
        const un = untrackedCandidates(git, r.misses);
        if (un === null) process.stdout.write('提示：读不到工作树未跟踪面，"本地为何全绿"要人工确认\n');
        else if (un.length) process.stdout.write(`工作树未跟踪同名候选 ${un.length} 个（未跟踪 ≠ 链上存在，这通常就是本地全绿的原因）：\n  ${un.slice(0, 20).join('\n  ')}\n`);
        else process.stdout.write('工作树未跟踪面里没有同名文件 ⇒ 不是"忘了 add"，是目标真不存在（改名/删没/需先生成）\n');
    }
    if (w && w.misses.length) {
        const unWeb = untrackedWebCandidates(git, w.misses);
        if (unWeb && unWeb.length) {
            process.stdout.write(`前端未跟踪同名候选 ${unWeb.length} 个（引用侧已入链、定义侧还在工作树）：\n  ${unWeb.slice(0, 20).join('\n  ')}\n`);
        } else if (unWeb) {
            process.stdout.write('前端未跟踪面里没有同名文件 ⇒ 目标真不存在（改名/删没/需要先生成）\n');
        }
    }
    process.stdout.write(`\n缺失 ${totalMisses} 处（Java 类型 ${r.misses.length}／前端 ${w ? w.misses.length : 0}`
        + `／成员 ${memberMisses.length}${mem ? '' : '，S8 已关'}）：`
        + '干净检出、CI 从零构建、单独 cherry-pick 都会在解析期崩\n');
    process.exit(1);
}
process.stdout.write(`通过：链上每个本地引用（Java 类型${w ? ' 与前端' : ''}${mem ? ' 与成员' : ''}）都能在同一棵树上解析到定义\n`);
process.exit(0);
