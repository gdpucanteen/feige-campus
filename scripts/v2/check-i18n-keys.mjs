#!/usr/bin/env node
/**
 * i18n 字面量 key 门禁：小程序源码里写死的 `t('mini.xxx')` / `t('admin.xxx')` 必须能在
 * 四种语言的对应命名空间里解析到，否则界面会把 key 原样印出来（2026-11-22 实测）。
 *
 * 为什么要有这个脚本：`NotificationsPanel` 的「管理待办」入口写的是 `mini.tpl.pending-work`，
 * 而词条实际在 `mini.common.pending-work`（`tpl` 里没有这两条）。该视图只在持有
 * `trade.orders` / `errand.orders` / `secondhand.review` 的人可见，前十一轮走查都没命中，
 * 结果两行文案直接显示成 `mini.tpl.pending-workmini.tpl.pending-work-hint`。
 * 这类错字面量（尤其整段命名空间写错）用肉眼审代码基本发现不了，只能靠"key → 词典"求交。
 *
 * 覆盖口径：
 *  - 扫 `apps/mini-program/src/v2/**` 的 `.vue` / `.ts`（排除 `*.spec.ts`，测试自己的假 t 不算）
 *  - 只认字面量（`t('xxx')` / `t("xxx")`）；动态拼接 key 不在此门禁职责内
 *  - 命名空间取 key 的第一段（mini / admin / trade / social …），对应
 *    `packages/i18n/src/locales/<lang>/<ns>.json`（各语言文件里再套一层同名根键）
 *  - 四种语言缺任一即红：缺词条的语言会静默回退成 key，和中文界面一样不可读
 *
 * 用法：node scripts/v2/check-i18n-keys.mjs [--selftest|--self-test]
 * 退出码：0 = 全部能解析；1 = 有解析不到的 key；2 = 输入读不到。
 */
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve, relative } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const SRC_DIR = join(REPO, 'apps', 'mini-program', 'src', 'v2');
const LOCALES_DIR = join(REPO, 'packages', 'i18n', 'src', 'locales');
const LANGS = ['zh-CN', 'en-US', 'zh-TW', 'ja-JP'];
const SELFTEST = process.argv.includes('--selftest') || process.argv.includes('--self-test');

const KEY_PATTERN = /\bt\(\s*['"]((?:mini|admin|trade|social|content|user|errand|payment|course|ai|common|validation)\.(?:[A-Za-z0-9_-]+\.)*[A-Za-z0-9_-]+)['"]/g;

function sourceFiles(root) {
    const out = [];
    const walk = (dir) => {
        for (const entry of readdirSync(dir, { withFileTypes: true })) {
            const full = join(dir, entry.name);
            if (entry.isDirectory()) {
                if (entry.name === 'node_modules') continue;
                walk(full);
            } else if (/\.(vue|ts)$/.test(entry.name) && !/\.spec\.ts$/.test(entry.name)) {
                out.push(full);
            }
        }
    };
    walk(root);
    return out;
}

function resolveKey(dict, dotted) {
    let cursor = dict;
    for (const segment of dotted.split('.')) {
        if (!cursor || typeof cursor !== 'object' || !Object.prototype.hasOwnProperty.call(cursor, segment)) return undefined;
        cursor = cursor[segment];
    }
    return cursor;
}

function loadLocale(localesDir, lang, namespace) {
    const file = join(localesDir, lang, `${namespace}.json`);
    if (!existsSync(file)) return { error: `缺少语言文件 ${relative(REPO, file)}` };
    try {
        return { dict: JSON.parse(readFileSync(file, 'utf8')) };
    } catch (cause) {
        return { error: `解析失败 ${relative(REPO, file)}: ${cause.message}` };
    }
}

function collectLiterals(sources, baseDir) {
    const found = new Map();
    for (const file of sources) {
        const text = readFileSync(file, 'utf8');
        KEY_PATTERN.lastIndex = 0;
        let match;
        while ((match = KEY_PATTERN.exec(text))) {
            const key = match[1];
            if (!found.has(key)) found.set(key, []);
            const where = relative(baseDir, file).replace(/\\/g, '/');
            if (!found.get(key).includes(where)) found.get(key).push(where);
        }
    }
    return found;
}

function collectMissing({ srcDir, localesDir, langs }) {
    if (!existsSync(srcDir)) return { error: `找不到源码目录 ${srcDir}` };
    const literals = collectLiterals(sourceFiles(srcDir), srcDir);
    const dictionaries = new Map();
    for (const lang of langs) {
        const namespaces = new Map();
        for (const [key] of literals) {
            const namespace = key.split('.')[0];
            if (!namespaces.has(namespace)) namespaces.set(namespace, loadLocale(localesDir, lang, namespace));
        }
        for (const [namespace, entry] of namespaces) {
            if (entry.error) return { error: entry.error };
        }
        dictionaries.set(lang, namespaces);
    }
    const missing = [];
    for (const [key, where] of literals) {
        const namespace = key.split('.')[0];
        const missingLangs = langs.filter((lang) => {
            const dict = dictionaries.get(lang).get(namespace).dict;
            return resolveKey(dict, key) === undefined;
        });
        if (missingLangs.length) missing.push({ key, where, missingLangs });
    }
    return { total: literals.size, missing };
}

function runCli() {
    const result = collectMissing({ srcDir: SRC_DIR, localesDir: LOCALES_DIR, langs: LANGS });
    if (result.error) {
        console.error(`[check-i18n-keys] ${result.error}`);
        process.exit(2);
    }
    if (result.missing.length) {
        console.error(`[check-i18n-keys] 未通过：${result.total} 个字面量 key 中有 ${result.missing.length} 个在词典里解析不到：`);
        for (const item of result.missing) {
            console.error(`  - ${item.key}（缺 ${item.missingLangs.join('/')}）← ${item.where.join(', ')}`);
        }
        console.error('[check-i18n-keys] 说明：这种 key 会原样印到界面上。请补词条，或把 t() 改成词典里真实存在的路径。');
        process.exit(1);
    }
    console.log(`[check-i18n-keys] 通过：${result.total} 个字面量 key 在 ${LANGS.join('/')} 四种语言里全部可解析`);
    process.exit(0);
}

function runSelftest() {
    const root = mkdtempSync(join(tmpdir(), 'v2-i18n-keys-selftest-'));
    let failed = 0;
    try {
        const srcDir = join(root, 'src');
        const localesDir = join(root, 'locales');
        mkdirSync(join(srcDir, 'pages'), { recursive: true });
        for (const lang of LANGS) {
            mkdirSync(join(localesDir, lang), { recursive: true });
            writeFileSync(join(localesDir, lang, 'mini.json'), JSON.stringify({ mini: { common: { 'pending-work': 'Pending' } } }));
        }
        // 正样本：真实存在的路径；反样本：命名空间写错（mini.tpl.*）
        writeFileSync(join(srcDir, 'pages', 'ok.vue'), `<text>{{ t('mini.common.pending-work') }}</text>`);
        writeFileSync(join(srcDir, 'pages', 'bad.vue'), `<text>{{ t('mini.tpl.pending-work') }}</text>`);
        const before = collectMissing({ srcDir, localesDir, langs: LANGS });
        if (before.total !== 2) failed += 1;
        if (before.missing.length !== 1 || before.missing[0].key !== 'mini.tpl.pending-work') failed += 1;
        if (before.missing[0] && before.missing[0].where.join() !== 'pages/bad.vue') failed += 1;

        // 变异：把错 key 修成正确路径后必须转绿（防"永远红"的假门禁）
        writeFileSync(join(srcDir, 'pages', 'bad.vue'), `<text>{{ t('mini.common.pending-work') }}</text>`);
        const after = collectMissing({ srcDir, localesDir, langs: LANGS });
        if (after.missing.length !== 0) failed += 1;

        // 变异：某种语言缺词条也必须被抓（不能只看中文词典）
        writeFileSync(join(localesDir, 'ja-JP', 'mini.json'), JSON.stringify({ mini: { common: {} } }));
        const langGap = collectMissing({ srcDir, localesDir, langs: LANGS });
        if (!langGap.missing.length || !langGap.missing[0].missingLangs.includes('ja-JP')) failed += 1;
    } finally {
        rmSync(root, { recursive: true, force: true });
    }
    if (failed) {
        console.error(`[check-i18n-keys] --selftest failed: ${failed} 项断言未过`);
        process.exit(1);
    }
    console.log('[check-i18n-keys] --selftest passed: 正确路径放行、错命名空间被抓、修好后转绿、单语言缺词条被抓');
    process.exit(0);
}

if (SELFTEST) runSelftest();
runCli();
