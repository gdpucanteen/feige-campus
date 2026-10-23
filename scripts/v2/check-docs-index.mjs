#!/usr/bin/env node
/**
 * docs 索引收编门禁：docs/ 下每份 .md 必须被 docs/README.md 登记（2026-10-24 收编后固化）。
 *
 * 为什么要有这个脚本：docs/ 索引曾只覆盖 128 份中的 52 份，现行治理文档（ADR、
 * CONFIGURATION、EXECUTION-STATUS 等）与带日期的历史报告混排且"查无此人"，
 * 读者无法分辨当前事实与历史快照——索引漂移本身就会制造"版本混乱"。
 * 本门禁把"每份文档都有声明身份"固化成一条命令，新增文档忘登记即红。
 *
 * 覆盖判定（命中任一即算已登记；docs/README.md 自身豁免）：
 *   1) README 含相对 docs/ 的完整路径（如 architecture-v2/ADR-001-modular-monolith.md）
 *   2) README 含文件基名（如 ADR-001-modular-monolith.md）
 *   3) README 含任一祖先目录的相对路径（如 evidence/VC-170）——目录整体登记即覆盖其下全部文档
 *
 * 用法：node scripts/v2/check-docs-index.mjs [--selftest|--self-test]
 * 退出码：0 = 全部登记；1 = 有未登记文档；2 = 输入读不到（区别于"读到了但没有违规"）。
 */
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const DOCS_DIR = join(REPO, 'docs');
const SELFTEST = process.argv.includes('--selftest') || process.argv.includes('--self-test');

function listMarkdownFiles(docsRoot) {
    const files = [];
    const walk = (dir, rel) => {
        for (const entry of readdirSync(dir, { withFileTypes: true })) {
            const relPath = rel ? `${rel}/${entry.name}` : entry.name;
            if (entry.isDirectory()) walk(join(dir, entry.name), relPath);
            else if (entry.name.endsWith('.md')) files.push(relPath);
        }
    };
    walk(docsRoot, '');
    return files.filter((rel) => rel !== 'README.md');
}

function collectUncovered(docsRoot) {
    const readmePath = join(docsRoot, 'README.md');
    if (!existsSync(readmePath)) return { error: `找不到 ${readmePath}` };
    const readme = readFileSync(readmePath, 'utf8').replace(/\r\n/g, '\n');
    const files = listMarkdownFiles(docsRoot);
    const uncovered = [];
    for (const rel of files) {
        if (readme.includes(rel)) continue;
        const base = rel.slice(rel.lastIndexOf('/') + 1);
        if (readme.includes(base)) continue;
        const ancestors = rel.split('/').slice(0, -1);
        const coveredByDir = ancestors.some((_, i) => readme.includes(ancestors.slice(0, i + 1).join('/')));
        if (coveredByDir) continue;
        uncovered.push(rel);
    }
    return { total: files.length, uncovered };
}

function runCli() {
    const result = collectUncovered(DOCS_DIR);
    if (result.error) {
        console.error(`[check-docs-index] ${result.error}`);
        process.exit(2);
    }
    if (result.uncovered.length) {
        console.error(`[check-docs-index] 未通过：docs/ 下 ${result.total} 份 .md 中有 ${result.uncovered.length} 份未被 docs/README.md 登记：`);
        for (const rel of result.uncovered) console.error(`  - docs/${rel}`);
        console.error('[check-docs-index] 请在 docs/README.md 对应分区补一行索引（现行事实/规范/历史快照择一），再重跑本门禁。');
        process.exit(1);
    }
    console.log(`[check-docs-index] 通过：docs/ 下 ${result.total} 份 .md 全部被 docs/README.md 登记`);
    process.exit(0);
}

function runSelftest() {
    // 夹具四文件各验一条判定路径：indexed.md 靠基名命中；nested/covered.md 靠完整路径命中；
    // dircovered/inner.md 靠祖先目录命中；uncovered.md 三条都不中，必须被抓。
    const root = mkdtempSync(join(tmpdir(), 'v2-docs-index-selftest-'));
    let failed = 0;
    try {
        mkdirSync(join(root, 'nested'));
        mkdirSync(join(root, 'dircovered'));
        writeFileSync(join(root, 'README.md'), '# index\n\n- indexed.md\n- nested/covered.md\n- dircovered 目录整体登记\n');
        writeFileSync(join(root, 'indexed.md'), 'x');
        writeFileSync(join(root, 'nested', 'covered.md'), 'x');
        writeFileSync(join(root, 'dircovered', 'inner.md'), 'x');
        writeFileSync(join(root, 'uncovered.md'), 'x');

        const before = collectUncovered(root);
        if (before.total !== 4) failed += 1;
        if (before.uncovered.length !== 1 || before.uncovered[0] !== 'uncovered.md') failed += 1;

        // 变异：README 补上未登记文件后必须转绿（防"永远红"的假门禁）。
        writeFileSync(join(root, 'README.md'), '# index\n\n- indexed.md\n- nested/covered.md\n- dircovered 目录整体登记\n- uncovered.md\n');
        const after = collectUncovered(root);
        if (after.uncovered.length !== 0) failed += 1;

        // 变异：README 缺失必须报错（exit 2 语义），不得静默通过。
        rmSync(join(root, 'README.md'));
        const missing = collectUncovered(root);
        if (!missing.error) failed += 1;
    } finally {
        rmSync(root, { recursive: true, force: true });
    }
    if (failed) {
        console.error(`[check-docs-index] --selftest failed: ${failed} 项断言未过`);
        process.exit(1);
    }
    console.log('[check-docs-index] --selftest passed: 基名/完整路径/祖先目录三条覆盖判定、未登记抓取与 README 缺失报错均成立');
    process.exit(0);
}

if (SELFTEST) runSelftest();
runCli();
