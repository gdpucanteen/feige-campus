#!/usr/bin/env node
/**
 * V1 依赖清单 + 隔离 DryRun（交付审查 Agent E / Task 17；主执行文档 §6.2 Agent E 步骤 4）。
 *
 * 背景口径（写死在这里，防止被读错）：
 *   1) 在 Task 16（生产一次性切换）完成之前，**禁止删除 V1**（V2-DELIVERY-AUDIT §6.2 Agent E）。
 *   2) V1 隔离（摘流量/摘入口）只有在"首个结算日对账 + 24 小时观察"结束后才可执行；
 *      删除/归档是另一件事，必须有可追溯执行记录。
 *   3) 本工具只有两个能力：盘点（默认）与 DryRun（打印隔离计划，不碰任何系统）。
 *      它**没有**执行隔离的能力——这不是缺失，是刻意的：隔离的执行体必须走发布窗口。
 *
 * 用法：
 *   node scripts/v2/v1-dependency-inventory.mjs             # 只盘点，输出 JSON
 *   node scripts/v2/v1-dependency-inventory.mjs --dry-run   # 盘点 + 打印隔离计划（不执行）
 *   （同时接受 -DryRun / -dryrun 形态，与 PowerShell 编排脚本的开关命名对齐）
 *
 * 退出码：0 正常；2 扫描目标缺失（目录结构变了，判据要跟着改）。
 */
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { join, dirname, basename } from 'node:path';
import { execSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const dryRun = process.argv.slice(2).some((a) => ['--dry-run', '-dryrun'].includes(a.toLowerCase()));

const countMatches = (text, re) => [...text.matchAll(re)].length;
const readIfExists = (p) => (existsSync(p) ? readFileSync(p, 'utf8') : null);

function listJava(dir, acc = []) {
    if (!existsSync(dir)) return acc;
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
        const full = join(dir, entry.name);
        if (entry.isDirectory()) listJava(full, acc);
        else if (entry.name.endsWith('.java')) acc.push(full);
    }
    return acc;
}

function listTs(dir, acc = []) {
    if (!existsSync(dir)) return acc;
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
        const full = join(dir, entry.name);
        if (entry.isDirectory()) listTs(full, acc);
        else if (entry.name.endsWith('.ts') && !entry.name.endsWith('.spec.ts') && !entry.name.endsWith('.d.ts')) acc.push(full);
    }
    return acc;
}

/** 盘点一个 Spring 控制器目录：文件数 + 端点映射数。 */
function inventoryControllers(dir) {
    const files = listJava(dir);
    let endpoints = 0;
    for (const f of files) {
        endpoints += countMatches(readFileSync(f, 'utf8'), /@(Get|Post|Put|Delete|Patch|Request)Mapping\b/g);
    }
    return { controllers: files.length, endpoints };
}

/** 盘点 @Scheduled 定时任务与 RabbitMQ 消费者（V1 的后台事实来源）。 */
function inventoryBackground(serverRoot) {
    let scheduled = 0;
    let listeners = 0;
    for (const f of listJava(serverRoot)) {
        const text = readFileSync(f, 'utf8');
        scheduled += countMatches(text, /@Scheduled\b/g);
        listeners += countMatches(text, /@RabbitListener\b/g);
    }
    return { scheduled, rabbitListeners: listeners };
}

/** V1 前端 API 模块（非测试、非索引），即"还有多少调用面绑在 V1 上"。 */
function inventoryClientModules(dir) {
    return listTs(dir).map((p) => basename(p)).sort();
}

/** V1 与 V2 声明的 MQ 队列名清单；共享队列名是隔离时最容易被漏掉的一条腿。
 *  两侧都只数 main 代码：测试里复述的生产队列名不构成第二条声明。 */
function inventoryQueueNames(v1ConfigDirs, v2MainDirs) {
    const queueRe = /"([a-z0-9.]+\.queue)"/g;
    const v1 = new Set();
    for (const dir of v1ConfigDirs) {
        for (const f of listJava(dir)) {
            for (const m of readFileSync(f, 'utf8').matchAll(queueRe)) v1.add(m[1]);
        }
    }
    const v2 = new Set();
    for (const dir of v2MainDirs) {
        for (const f of listJava(dir)) {
            for (const m of readFileSync(f, 'utf8').matchAll(queueRe)) v2.add(m[1]);
        }
    }
    return {
        v1: [...v1].sort(),
        v2: [...v2].sort(),
        shared: [...v1].filter((q) => v2.has(q)).sort(),
    };
}

/** V2 的事件队列不走字面量：EventKind.Category 单点构造 "feige.v2.<category>.queue"。
 *  因此 V2 的队列声明数 = Category 枚举常量数（另有同名 .dlq 成对）。数不到枚举 = 声明结构变了。 */
function inventoryEventKindCategories(contractsEventDir) {
    const source = readIfExists(join(contractsEventDir, 'EventKind.java'));
    if (source === null) return null;
    const body = /enum\s+Category\s*\{([^}]*)\}/.exec(source);
    if (body === null) return null;
    return body[1].split(',').map((t) => t.trim()).filter(Boolean).length;
}

const v1Web = join(REPO, 'server', 'feige-web', 'src', 'main', 'java', 'com', 'feige', 'web');
const v1Service = join(REPO, 'server', 'feige-service', 'src', 'main', 'java');
const v1MigrationDir = join(REPO, 'server', 'feige-web', 'src', 'main', 'resources', 'db', 'migration');
const v2Root = join(REPO, 'server-v2');
const miniV1Api = join(REPO, 'apps', 'mini-program', 'src', 'services', 'api');
const adminV1Api = join(REPO, 'apps', 'admin', 'src', 'api');

const missing = [v1Web, v1MigrationDir, v2Root, miniV1Api, adminV1Api].filter((p) => !existsSync(p));
if (missing.length > 0) {
    console.error(`[v1-inventory] 扫描目标缺失，判据需要更新：\n  ${missing.join('\n  ')}`);
    process.exit(2);
}

const v1Backend = inventoryControllers(join(v1Web, 'controller'));
const v1Background = inventoryBackground(v1Service);
const v1Migrations = readdirSync(v1MigrationDir).filter((n) => /^V\d+__[^/]+\.sql$/.test(n)).length;
const miniModules = inventoryClientModules(miniV1Api);
const adminModules = inventoryClientModules(adminV1Api);

// V2 客户端文件里还 import V1 API 模块的条数：为 0 才意味着两端调用面已经分仓。
// 必须连 .vue 一起扫：页面层（.vue）才是 import API 的主力，只扫 .ts 会把 coupling 低估一个量级。
// 运行时（.vue/.ts）与测试（.spec.ts）分开计数：隔离决策看运行时，测试耦合也要清但性质不同。
let v2ClientFilesReferencingV1 = 0;
let v2ClientTestFilesReferencingV1 = 0;
for (const dir of [join(REPO, 'apps', 'mini-program', 'src', 'v2'), join(REPO, 'apps', 'admin', 'src', 'v2')]) {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
        const full = join(dir, entry.name);
        if (entry.isDirectory()) {
            const counted = countFilesReferencingV1(full);
            v2ClientFilesReferencingV1 += counted.runtime;
            v2ClientTestFilesReferencingV1 += counted.spec;
        } else if (/\.(vue|ts)$/.test(entry.name)) {
            const hits = /from\s+['"].*(services\/api|src\/api)/.test(readFileSync(full, 'utf8'));
            if (hits) {
                if (entry.name.endsWith('.spec.ts')) v2ClientTestFilesReferencingV1 += 1;
                else v2ClientFilesReferencingV1 += 1;
            }
        }
    }
}

function countFilesReferencingV1(dir) {
    let runtime = 0;
    let spec = 0;
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
        const full = join(dir, entry.name);
        if (entry.isDirectory()) {
            const counted = countFilesReferencingV1(full);
            runtime += counted.runtime;
            spec += counted.spec;
        } else if (/\.(vue|ts)$/.test(entry.name)) {
            if (/from\s+['"].*(services\/api|src\/api)/.test(readFileSync(full, 'utf8'))) {
                if (entry.name.endsWith('.spec.ts')) spec += 1;
                else runtime += 1;
            }
        }
    }
    return { runtime, spec };
}

// V2 侧只数各模块 src/main/java：测试复述的生产队列名不构成第二条声明。
const v2MainDirs = readdirSync(v2Root, { withFileTypes: true })
    .filter((e) => e.isDirectory())
    .map((e) => join(v2Root, e.name, 'src', 'main', 'java'))
    .filter((p) => existsSync(p));
const queues = inventoryQueueNames([join(v1Web, 'config')], v2MainDirs);
const eventKindCategories = inventoryEventKindCategories(
    join(REPO, 'server-v2', 'feige-contracts', 'src', 'main', 'java', 'com', 'feige', 'v2', 'contracts', 'event'));
if (eventKindCategories === null) {
    console.error('[v1-inventory] EventKind.Category 读不到：V2 队列声明结构变了，判据需要更新');
    process.exit(2);
}

let head = 'unknown';
try {
    head = execSync('git rev-parse HEAD', { cwd: REPO, encoding: 'utf8' }).trim();
} catch {
    // 不在 git 环境里跑（比如打包后的证据复核）也允许，只是少一个锚。
}

const inventory = {
    generatedAt: new Date().toISOString().replace(/\.\d{3}Z$/, 'Z'),
    head,
    v1: {
        backend: v1Backend,
        migrations: v1Migrations,
        background: v1Background,
        clients: { miniApiModules: miniModules.length, adminApiModules: adminModules.length },
    },
    coupling: {
        v2ClientFilesReferencingV1,
        v2ClientTestFilesReferencingV1,
        sharedQueueNames: queues.shared,
        queueCounts: { v1: queues.v1.length, v2Literal: queues.v2.length, v2EventKindCategories: eventKindCategories },
    },
    policy: {
        v1RemovalAllowed: false,
        reason: 'Task 16（生产一次性切换）未完成；首个结算日对账与 24 小时观察未通过前，禁止删除 V1',
    },
};

console.log('[v1-inventory] ' + JSON.stringify(inventory));
console.log(`[v1-inventory] V1 面：${v1Backend.controllers} 个 Controller / ${v1Backend.endpoints} 个端点 / `
    + `${v1Migrations} 支迁移 / ${v1Background.scheduled} 个定时任务 / ${v1Background.rabbitListeners} 个 MQ 消费者`);
console.log(`[v1-inventory] 客户端依赖：小程序 V1 API 模块 ${miniModules.length} 个，管理端 V1 API 模块 ${adminModules.length} 个；`
    + `V2 目录里仍 import V1 API 的文件：运行时 ${v2ClientFilesReferencingV1} 个 + 测试 ${v2ClientTestFilesReferencingV1} 个`);
console.log(`[v1-inventory] MQ 队列：V1 字面量声明 ${queues.v1.length}；V2 字面量 ${queues.v2.length} + `
    + `EventKind.Category 派生 ${eventKindCategories} 条工作队列（另成对 .dlq）；同名共享 ${queues.shared.length} ${queues.shared.length ? '：' + queues.shared.join(', ') : '（无）'}`);

if (dryRun) {
    console.log('[v1-inventory] ───── V1 隔离计划（DryRun：仅打印，不执行任何动作）─────');
    const plan = [
        '前置 A：Task 16 生产一次性切换完成，且镜像/配置版本已归档（本工具不改判定，只复述前置）',
        '前置 B：首个结算日资金对账通过——对账 SQL 由 restore-drill.ps1 的只读对账段执行，差额必须为 0',
        '前置 C：切换后 24 小时观察窗口内 Prometheus 无 P0/P1 告警，回滚按钮全程未被触发',
        '步骤 1：停 V1 写入口（边缘层摘除 V1 路由），保留只读 7 天',
        '步骤 2：确认 V1 定时任务（本轮盘点 ' + v1Background.scheduled + ' 个）逐个迁出/停用，ShedLock 表冻结',
        '步骤 3：确认 V1 MQ 消费者（' + v1Background.rabbitListeners + ' 个）队列排空后停消费；'
            + '共享队列 ' + queues.shared.length + ' 个需逐个写明归属',
        '步骤 4：小程序/管理端旧版本能力降级提示与最低版本闸门（X-Client-Version 426）核对',
        '步骤 5：7 天只读期结束 → V1 schema 归档快照（backup-v2.sh 同构流程）→ 摘除 V1 部署单元',
        '步骤 6：归档与本次隔离的执行记录（提交号、镜像、操作者、时间线）写入交付包；删除动作仍需维护者单独批准',
    ];
    for (const line of plan) console.log('[v1-inventory][DryRun] ' + line);
    console.log('[v1-inventory][DryRun] 本轮没有任何系统被改动。隔离不是本工具的执行体，是发布窗口的动作。');
}

process.exitCode = 0;
