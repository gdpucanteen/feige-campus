#!/usr/bin/env node
/**
 * V2 恢复演练（W8-5）——不是操作手册的复述，而是把三条恢复链路真的跑一遍并断言结果：
 *
 *   D1  MySQL 全量备份 → 空实例恢复            （证明"有备份可用"）
 *   D2  MySQL PITR 到误删前一刻 + 反证          （证明锚点取法，且重放已应用事务会致命）
 *   D3  Redis AOF 跨重启存活 + RDB 不存在       （证明缓存层的恢复依据是 AOF 而不是 dump.rdb）
 *   D4  RabbitMQ 从仓库 definitions.json 重建拓扑 + quorum 队列消息跨重启存活
 *
 * 每一步都是"实测出来的"，任何一条断言不成立脚本就以非 0 退出并打印差值，
 * 不允许出现"跑完了但没检查"。
 *
 * 用法：
 *   node scripts/v2/recovery-drill.mjs                # 全跑，跑完清理容器
 *   node scripts/v2/recovery-drill.mjs --keep         # 保留容器与产物目录，便于人工接手排查
 *   node scripts/v2/recovery-drill.mjs --only=D3,D4     # 只跑指定段
 *
 * 注意 D1/D2 共用同一个 MySQL 段（全量与 PITR 建在同一对实例上才有可比性）：
 * --only=D1 会把 D2 的"反证：追平到事故后"一起跑掉，这不是漏跑而是刻意合并。
 *
 * 退出码：0=全部通过；1=有断言失败；2=环境不满足（docker 不可用等）。
 */
import { spawnSync } from 'node:child_process';
import { readFileSync, readdirSync, mkdtempSync, rmSync, existsSync, mkdirSync, writeFileSync, appendFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { validateRecoveryEvidence } from './recovery-evidence.mjs';

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const MIGRATIONS = join(REPO, 'server-v2', 'feige-bootstrap', 'src', 'main', 'resources', 'db', 'migration');
const RABBIT_DIR = join(REPO, 'docker-v2', 'rabbitmq');
const REDIS_CONF = join(REPO, 'docker-v2', 'redis', 'redis.conf');

const args = process.argv.slice(2);
const KEEP = args.includes('--keep');
const ONLY = (args.find(a => a.startsWith('--only=')) || '').replace('--only=', '').split(',').filter(Boolean);
const RUN = s => !ONLY.length || ONLY.includes(s);
const evidenceArgIndex = args.findIndex(a => a === '--evidence-dir');
const requestedEvidenceDir = (args.find(a => a.startsWith('--evidence-dir=')) || '').replace('--evidence-dir=', '')
    || (evidenceArgIndex >= 0 ? args[evidenceArgIndex + 1] || '' : '');

const MYSQL_IMAGE = 'mysql:8.4';
const REDIS_IMAGE = 'redis:7.4-alpine';
const RABBIT_IMAGE = 'rabbitmq:4.3-management-alpine';
const ROOT_PW = 'Drill-Root-Pw-9';
const REDIS_PW = 'Drill-Redis-Pw-9';
const APP_DB = 'feige_campus_v2';
const DB_USER = 'root';

const stamp = new Date().toISOString().replace(/[-:]/g, '').replace(/\..+/, 'Z').slice(0, 15) + 'Z';
const P = n => `w8dr-${n}-${stamp}`;
const WORK = mkdtempSync(join(tmpdir(), 'w8-drill-'));

const startedAt = new Date().toISOString();
const evidenceDir = resolve(requestedEvidenceDir || process.env.V2_RECOVERY_EVIDENCE_DIR || join(REPO, 'audit-evidence', 'recovery', stamp));
mkdirSync(evidenceDir, { recursive: true });
const commandLog = join(evidenceDir, 'commands.log');
const manifestFile = join(evidenceDir, 'manifest.json');
writeFileSync(commandLog, `started_at=${startedAt}\n`, 'utf8');
const evidence = {
    schema_version: 1,
    kind: 'recovery-drill',
    run_id: stamp,
    started_at: startedAt,
    ended_at: null,
    classification: 'RUNNING',
    verified: false,
    dry_run: false,
    requested_segments: ONLY.length ? ONLY : ['D1', 'D2', 'D3', 'D4'],
    external_dependencies: ['docker daemon', MYSQL_IMAGE, REDIS_IMAGE, RABBIT_IMAGE],
    failures: [],
    remediation: [],
};
writeFileSync(manifestFile, JSON.stringify(evidence, null, 2) + '\n', 'utf8');

let failures = 0;
let assertionCount = 0;
const log = (m) => { console.log(m); appendFileSync(commandLog, String(m).replace(/\x1b\[[0-9;]*m/g, '') + '\n', 'utf8'); };
const step = (m) => console.log(`\n\x1b[36m▶ ${m}\x1b[0m`);
function check(label, actual, predicate, expected) {
    assertionCount++;
    const ok = predicate(actual);
    if (ok) { log(`  ✓ ${label} = ${fmt(actual)}`); }
    else { failures++; log(`  \x1b[31m✗ ${label}\n     实测: ${fmt(actual)}\n     期望: ${expected}\x1b[0m`); }
    if (!ok) evidence.failures.push({ label, actual: fmt(actual), expected });
    return ok;
}
const fmt = v => typeof v === 'string' && v.length > 220 ? v.slice(0, 220) + '…' : String(v);

/**
 * 跑 docker 命令。out / all 必须分开：
 * mysql/mysqldump 把 "Using a password on the command line" 这类**警告写在 stderr**，
 * 若把 stderr 并进取值通道，`SELECT 1` 的读值就变成 "1\nmysql: [Warning]…"，
 * 于是就绪探针永远等不到就绪（实测白等 90 轮后判超时）。
 * rabbitmqctl 反过来——它的正常输出就走 stderr，所以那些地方显式用 all。
 */
function docker(args_, { input, allowFail = false, quiet = false } = {}) {
    const r = spawnSync('docker', args_, { input, encoding: 'utf8', maxBuffer: 256 * 1024 * 1024 });
    const stdout = r.stdout || '', stderr = r.stderr || '';
    if (!allowFail && r.status !== 0 && !quiet) {
        log(`  \x1b[33m! docker ${args_[0]} 退出码 ${r.status}: ${(stdout + stderr).slice(-400)}\x1b[0m`);
    }
    return { code: r.status ?? -1, out: stdout, all: stdout + stderr };
}
/** 容器内跑 shell。宿主机侧的 CRLF 必须先剥掉——见 runBackup 里的说明。 */
function dex(container, script, { input, env = {}, allowFail = false } = {}) {
    const flags = ['exec', '-i'];
    for (const [k, v] of Object.entries(env)) flags.push('-e', `${k}=${v}`);
    flags.push(container, 'sh', '-c', script);
    return docker(flags, { input, allowFail });
}
const sqlq = (container, database, statement) =>
    dex(container, `mysql -u${DB_USER} -p${ROOT_PW} -N -B ${database ? `--database=${database}` : ''} -e ${JSON.stringify(statement)}`,
        { allowFail: true }).out.trim();

/** docker -v 的宿主机路径在 Windows 下必须用正斜杠（C:/x/...）：反斜杠会被当成转义符吃掉。 */
const bind = (host, target) => `${host.replace(/\\/g, '/')}:${target}`;

/** 只等不判：给"首启偶发崩溃后自愈"这类场景用，避免把环境抖动记成产品缺陷。 */
function quietWait(fn, tries, everyMs = 2000) {
    for (let i = 0; i < tries; i++) {
        if (fn()) return true;
        sleep(everyMs);
    }
    return false;
}

function waitFor(checkFn, label, tries = 90) {
    for (let i = 0; i < tries; i++) {
        if (checkFn()) return true;
        sleep(2000);
    }
    check(`${label} 等待超时`, `>${tries * 2}s`, () => false, '在时限内就绪');
    return false;
}

/** 同步阻塞等待：不用 spawn sleep —— 本机 PATH 里未必找得到它，而演练必须是纯 Node 单入口。 */
function sleep(ms) {
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

// ───────────────────────────────────────────────────────────── MySQL 侧

function startMysql(name, serverId = 1) {
    track(name);
    // GTID + ROW binlog 是 PITR 的前提，参数与 docker-v2/mysql/conf.d/my.cnf 对齐。
    // server-id 必须逐实例互异：两个实例都是 1 时增量段会静默不追，
    // 只在 Last_IO_Error 里写 "source and replica have equal MySQL server ids"（本轮实测踩过）。
    docker(['run', '-d', '--name', name,
        '-e', `MYSQL_ROOT_PASSWORD=${ROOT_PW}`,
        MYSQL_IMAGE,
        `--server-id=${serverId}`, '--log-bin=mysql-bin', '--binlog-format=ROW', '--binlog-row-image=FULL',
        '--gtid-mode=ON', '--enforce-gtid-consistency=ON', '--binlog-expire-logs-seconds=3600']);
    // 注意：mysqladmin ping 在初始化阶段的临时 server 上就会返回 0，不能当就绪信号；
    // 只有带着 root 口令真的 SELECT 1 成功才算就绪。
    waitFor(() => sqlq(name, '', 'SELECT 1') === '1', `MySQL ${name} 就绪`);
}

function applyMigrations(container) {
    dex(container, `mysql -u${DB_USER} -p${ROOT_PW} -e "CREATE DATABASE IF NOT EXISTS ${APP_DB}"`);
    const files = readdirSync(MIGRATIONS).filter(f => /^V\d+__.*\.sql$/.test(f))
        .sort((a, b) => Number(a.match(/^V(\d+)/)[1]) - Number(b.match(/^V(\d+)/)[1]));
    let ok = 0, failed = [];
    for (const f of files) {
        // 仓库以 LF 存储，但 core.autocrlf=true 的工作树是 CRLF；SQL 里 \r 会进到字符串字面量
        const body = readFileSync(join(MIGRATIONS, f), 'utf8').replace(/\r/g, '');
        const r = dex(container, `mysql -u${DB_USER} -p${ROOT_PW} --database=${APP_DB}`, { input: body, allowFail: true });
        if (r.code === 0) ok++; else failed.push(`${f}: ${r.out.slice(-160)}`);
    }
    check('迁移文件应用成功数', ok, v => v === files.length && files.length > 0, `= 目录里的 ${files.length} 个 V*.sql`);
    if (failed.length) log(`  \x1b[31m失败明细:\n${failed.map(x => '    ' + x).join('\n')}\x1b[0m`);
    const tables = Number(sqlq(container, '', `SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${APP_DB}' AND table_type='BASE TABLE'`));
    // 下限 90：2026-09-22 Agent E 孤儿表清零后 schema 从 110 降到 90（见 check-schema-catalog）。
    // 保持"宽松下限"而不是 ===：它的职责是"schema 真的建成了"，不是逐表对账（那在 schema 门禁里）。
    check('库内基表数', tables, v => v >= 90, '>=90（2026-09-22 孤儿表清零后的下限；schema 真的建成了）');
    return tables;
}

/** 把仓库里的 backup-v2.sh 灌进容器执行。 */
function runBackup(container, env) {
    const script = readFileSync(join(REPO, 'scripts', 'v2', 'backup-v2.sh'), 'utf8').replace(/\r/g, '');
    // 为什么在这里剥 \r：Windows 工作树（core.autocrlf=true）checkout 出来的 .sh 是 CRLF，
    // Linux 里 `sh /tmp/x.sh` 第一行 `set -eu\r` 就报 invalid option —— 脚本压根没跑起来。
    const put = dex(container, 'cat > /tmp/backup-v2.sh', { input: script });
    if (put.code !== 0) { check('backup-v2.sh 送入容器', put.code, () => false, '0'); return null; }
    const flags = ['exec', '-i'];
    for (const [k, v] of Object.entries(env)) flags.push('-e', `${k}=${v}`);
    flags.push(container, 'sh', '/tmp/backup-v2.sh');
    const r = docker(flags);
    return { code: r.code, out: r.out };
}

function mysqlDrills() {
    const SRC = P('mysql');
    const RST = P('restore');

    step(`D1 建演练库并打满迁移（容器 ${SRC}）`);
    startMysql(SRC);
    check('binlog/GTID 前置条件', sqlq(SRC, '', 'SELECT CONCAT(@@log_bin,"/",@@gtid_mode,"/",@@binlog_format)'),
        v => v === '1/ON/ROW', '1/ON/ROW —— 否则 PITR 无从谈起');
    const tableCount = applyMigrations(SRC);

    // 基线数据：5 所学校，落进全量备份里
    dex(SRC, `mysql -u${DB_USER} -p${ROOT_PW} ${APP_DB}`, {
        input: `INSERT INTO school (id, aggregate_id, code, name, created_at, updated_at) VALUES
          (7301,UUID_TO_BIN(UUID()),'DRILL-A','基线甲',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
          (7302,UUID_TO_BIN(UUID()),'DRILL-B','基线乙',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
          (7303,UUID_TO_BIN(UUID()),'DRILL-C','基线丙',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
          (7304,UUID_TO_BIN(UUID()),'DRILL-D','基线丁',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
          (7305,UUID_TO_BIN(UUID()),'DRILL-E','基线戊',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6));` });
    check('基线行数', sqlq(SRC, APP_DB, 'SELECT COUNT(*) FROM school'), v => v === '5', '5');

    step('D1 跑 backup-v2.sh 产出全量 + PITR 锚点');
    const bak = runBackup(SRC, {
        MYSQL_HOST: '127.0.0.1', MYSQL_PORT: '3306', MYSQL_USER: DB_USER, MYSQL_PWD: ROOT_PW,
        MYSQL_DATABASE: APP_DB, BACKUP_ROOT: '/tmp/backup', OBJECT_STORAGE_URI: '', PUSH_GATEWAY_URL: '',
    });
    // 未配对象存储 → 按脚本自己的定义"不计为可用备份"，退 3。这条退出码必须被演练确认。
    check('未上传跨故障域时的退出码', bak?.code, v => v === 3, '3（脚本定义：只落本故障域不算可用备份）');
    const gz = dex(SRC, 'ls /tmp/backup/v2/full-*.sql.gz | tail -1').out.trim();
    const dumpBytes = Number(dex(SRC, `wc -c < ${gz}`).out.trim());
    // 这一条就是本轮挖出来的 P0：导出失败时产物只有 20 字节（gzip 空输入），
    // 却照样走完 sha256 + manifest，看上去"备份成功"。
    check('全量产物字节数', dumpBytes, v => v > 20000, '>20000（20 字节=空 gzip）');
    const dumpTables = Number(dex(SRC, `gunzip -c ${gz} | grep -c '^CREATE TABLE'`).out.trim());
    check('dump 内 CREATE TABLE 条数', dumpTables, v => v === tableCount, `= 库内基表数 ${tableCount}`);
    check('dump 内 school 基线 INSERT', Number(dex(SRC, `gunzip -c ${gz} | grep -c "'DRILL-A'"`).out.trim()),
        v => v === 1, '1 —— 数据真的在备份里，不只是建表语句');
    const shaLine = dex(SRC, `cat ${gz}.sha256`).out.trim().split(' ')[0];
    const shaReal = dex(SRC, `sha256sum ${gz}`).out.trim().split(' ')[0];
    check('sha256 与产物一致', shaLine === shaReal, v => v === true, 'manifest 里的校验和必须能对上文件');
    const posFile = dex(SRC, 'ls /tmp/backup/v2/*.binlog-pos.txt | tail -1').out.trim();
    const posText = dex(SRC, `cat ${posFile}`).out;
    const anchor = (posText.match(/^pitr_gtid_purged=(.+)$/m) || [])[1] || '';
    check('PITR 锚点（dump 自带的 GTID 集）', anchor, v => /^[0-9a-f-]+:\d+(-\d+)?(,\S+:[\d-]+)*$/.test(v || ''),
        'binlog-pos.txt 里必须有 pitr_gtid_purged=<uuid>:<区间>');
    log(`  · 位点文件全文:\n${posText.trim().split('\n').map(l => '      ' + l).join('\n')}`);

    step('D1 变异检验：让 mysqldump 失败，确认脚本不再产出"看起来完整"的备份');
    const mutation = runBackup(SRC, {
        MYSQL_HOST: '127.0.0.1', MYSQL_PORT: '3306', MYSQL_USER: DB_USER, MYSQL_PWD: ROOT_PW,
        MYSQL_DATABASE: 'no_such_db_w8', BACKUP_ROOT: '/tmp/backup-mut', OBJECT_STORAGE_URI: '',
    });
    check('导出失败时的退出码', mutation?.code, v => v === 4, '4 —— 内容自证失败必须硬失败，不能退 3 冒充"只是没上传"');
    check('失败轮次不留半成品产物', dex(SRC, 'ls /tmp/backup-mut/v2/*.sql.gz 2>/dev/null | wc -l').out.trim(),
        v => v === '0', '0 个 .sql.gz');

    step('D2 备份之后继续写，然后人为删库（模拟误操作/误删）');
    dex(SRC, `mysql -u${DB_USER} -p${ROOT_PW} ${APP_DB}`, {
        input: `INSERT INTO school (id, aggregate_id, code, name, created_at, updated_at) VALUES
          (7306,UUID_TO_BIN(UUID()),'DRILL-F','增量己',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
          (7307,UUID_TO_BIN(UUID()),'DRILL-G','增量庚',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
          (7308,UUID_TO_BIN(UUID()),'DRILL-H','增量辛',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6));` });
    const goodSet = sqlq(SRC, '', 'SELECT @@global.gtid_executed');
    check('误删前的 GTID 集', goodSet, v => v.includes(':'), '非空 GTID 集');
    // 事故：整表删掉。这一步的 GTID 绝不能进重放集合。
    dex(SRC, `mysql -u${DB_USER} -p${ROOT_PW} ${APP_DB}`, { input: 'DELETE FROM school;' });
    const badSet = sqlq(SRC, '', 'SELECT @@global.gtid_executed');
    check('事故行数', sqlq(SRC, APP_DB, 'SELECT COUNT(*) FROM school'), v => v === '0', '0（删干净了，才有演练意义）');

    // 要重放的 = 增量事务（锚点之后、事故之前）
    const replay = subtractGtid(goodSet, anchor);
    check('重放集合（含增量、排除锚点与事故）', replay,
        v => /^[0-9a-f-]+:\d+(-\d+)?$/i.test(v || ''), '形如 <uuid>:182-184 的单段区间');
    log(`  · 锚点=${anchor}\n  · 事故前一刻=${goodSet}\n  · 事故后=${badSet}\n  · 将要重放=${replay}`);

    step('D1+D2 在全新实例上恢复：全量导入 → GTID 复制追到事故前一刻');
    docker(['cp', `${SRC}:${gz}`, join(WORK, 'full.sql.gz')]);
    startMysql(RST, 2);
    docker(['cp', join(WORK, 'full.sql.gz'), `${RST}:/tmp/full.sql.gz`]);
    // PITR 必须在全新实例上做：源实例的 gtid_executed 已经是超集，导入带
    // SET @@GLOBAL.GTID_PURGED 的 dump 会被直接拒绝（"只能向前设置"）。
    const importOut = dex(RST, 'gunzip -c /tmp/full.sql.gz | mysql -u' + DB_USER + ' -p' + ROOT_PW, { allowFail: true });
    check('全量导入退出码', importOut.code, v => v === 0, `0 —— 实际输出尾部: ${importOut.out.slice(-260)}`);
    check('恢复后行数（只到全量时刻）', sqlq(RST, APP_DB, 'SELECT COUNT(*) FROM school'), v => v === '5',
        '5 —— 全量基线回来，增量还没回来');
    // 恢复实例自己也有一个 server uuid（容器初始化那几笔），所以导入后 gtid_executed 是
    // **两个 uuid 的并集**：`<源>:1-181, <本机>:1-5`。判据只能问"锚点是否被覆盖"，
    // 不能问"是否等于锚点"——那样会把一件正常的事读成故障（本轮第一版就是这么写的）。
    check('dump 自带锚点已被恢复实例接受',
        sqlq(RST, '', `SELECT GTID_SUBSET(${JSON.stringify(anchor)}, @@global.gtid_executed)`),
        v => v === '1', `gtid_executed 要覆盖 ${anchor}`);
    log(`  · 恢复实例 gtid_executed = ${sqlq(RST, '', 'SELECT @@global.gtid_executed').replace(/\\n/g, ' ')}`);

    // 实测事实：官方 mysql:8.4 镜像里**没有 mysqlbinlog**（`command not found`），
    // 所以"mysqlbinlog 文件流 | mysql"这种教科书式 PITR 在容器里执行不了。
    // 这里显式探测一次并登记，而不是假装那条路走得通；增量段改用 GTID 复制：
    // 恢复实例以 AUTO_POSITION 挂回源实例，START REPLICA UNTIL SQL_AFTER_GTIDS 停在事故之前。
    const binlogTool = dex(RST, 'command -v mysqlbinlog 2>&1 || echo MISSING', { allowFail: true }).out.trim();
    log(`  · 恢复实例里的 mysqlbinlog：${binlogTool || 'MISSING'}（缺失即为本轮改走 GTID 复制的原因）`);
    check('镜像内 mysqlbinlog 可用性被如实登记', /MISSING|\/usr\/bin|not found/.test(binlogTool), v => v === true,
        '只登记事实，不当断言方向');

    dex(SRC, `mysql -u${DB_USER} -p${ROOT_PW} -e "CREATE USER IF NOT EXISTS 'repl'@'%' IDENTIFIED BY 'Drill-Repl-9'; GRANT REPLICATION SLAVE ON *.* TO 'repl'@'%'; FLUSH PRIVILEGES;"`);
    const srcIp = docker(['inspect', SRC, '--format', '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}'],
        { allowFail: true }).out.trim();
    check('源实例容器 IP（恢复实例要连的地址）', srcIp, v => /^\d+\.\d+\.\d+\.\d+$/.test(v), '形如 172.x.x.x');

    const applied = set => sqlq(RST, '', `SELECT GTID_SUBSET(${JSON.stringify(set)}, @@global.gtid_executed)`) === '1';
    // 复制状态的关键字段要在失败时能直接看见：本轮就是靠 Last_IO_Error 才定位到 server-id 撞号。
    const replicaDiag = () => dex(RST,
        `mysql -u${DB_USER} -p${ROOT_PW} -e "SHOW REPLICA STATUS\\G" 2>/dev/null`
        + ' | grep -E "Replica_IO_Running:|Replica_SQL_Running:|Last_IO_Error:|Last_SQL_Error:|Until_Condition:|Executed_Gtid_Set:"',
        { allowFail: true }).all.trim() || '(SHOW REPLICA STATUS 无输出：副本根本没配上)';
    // 注意 JS 侧先把整段 SQL 拼完再交给一层双引号：把 `-e "…"; "` + `NEXT…` 那种
    // "引号跨字符串片段"的写法拼出来，后半段会掉在引号外面，mysql 只执行第一句。
    const replSql = [
        'STOP REPLICA;', 'RESET REPLICA ALL;',
        `CHANGE REPLICATION SOURCE TO SOURCE_HOST='${srcIp}', SOURCE_PORT=3306,`
        + ` SOURCE_USER='repl', SOURCE_PASSWORD='Drill-Repl-9', SOURCE_AUTO_POSITION=1,`
        + ` GET_SOURCE_PUBLIC_KEY=1, SOURCE_CONNECT_RETRY=1;`,
        `START REPLICA UNTIL SQL_AFTER_GTIDS = '${goodSet}';`,
    ].join(' ');
    const cfg = dex(RST, `mysql -u${DB_USER} -p${ROOT_PW} -e "${replSql}"`, { allowFail: true });
    if (/ERROR/.test(cfg.all)) log(`  \x1b[33m! 副本配置语句报错: ${cfg.all.split('\n').filter(l => /ERROR/.test(l))[0]}\x1b[0m`);
    const reached = quietWait(() => applied(goodSet), 40);
    check('停在事故之前的读取状态', reached, v => v === true, `在时限内应用到事故前一刻 ${goodSet}`);
    if (!reached) log(`  · 副本现场：\n${replicaDiag().split('\n').map(l => '      ' + l.trim()).join('\n')}`);
    const after = sqlq(RST, APP_DB, 'SELECT GROUP_CONCAT(id ORDER BY id) FROM school');
    check('PITR 后的 school 主键集合', after, v => v === '7301,7302,7303,7304,7305,7306,7307,7308',
        '7301..7308 —— 5 条基线 + 3 条增量都回来，且事故 DELETE 没被应用');
    dex(RST, `mysql -u${DB_USER} -p${ROOT_PW} -e "STOP REPLICA;"`, { allowFail: true });

    step('D2 反证：不加 UNTIL 继续追平，事故会被原样重放一遍');
    // GTID 复制对"已经应用过的事务"天然幂等（这正是它比 file/pos 好的地方），
    // 但它对**事故本身**毫不设防：追到最新就等于把那条 DELETE 再执行一次。
    dex(RST, `mysql -u${DB_USER} -p${ROOT_PW} -e "START REPLICA;"`, { allowFail: true });
    const caught = quietWait(() => applied(badSet), 40);
    const caughtRows = caught ? sqlq(RST, APP_DB, 'SELECT COUNT(*) FROM school') : `n/a (${replicaDiag().replace(/\n/g, ' | ')})`;
    // 源实例上那条 DELETE 删的是全部 8 行，所以"追平到最新"在恢复实例上的后果同样是 0 行。
    check('追平到事故后的行数（8 → 0，事故被重放）', caughtRows,
        v => v === '0', '0 —— 增量段回来了、DELETE 也回来了："恢复到最新"不等于"恢复到正确时刻"');
    dex(RST, `mysql -u${DB_USER} -p${ROOT_PW} -e "STOP REPLICA;"`, { allowFail: true });

    return { SRC, RST, gz, anchor, goodSet, badSet };
}

/**
 * GTID 集合相减：goodSet − anchor = "锚点之后、事故之前"的那几笔。
 * MySQL 写法是 uuid:1-181:200-210（同一 uuid 的多段用冒号），不同 uuid 之间用逗号。
 * 演练只用单源实例，但这里按多源写，避免将来接主从时又变成一个只能算对的假工具函数。
 */
function subtractGtid(goodSet, anchor) {
    const parse = s => String(s || '').split(',').map(p => p.trim()).filter(Boolean).map(part => {
        const [uuid, ...ivs] = part.split(':');
        return [uuid, ivs.map(x => x.includes('-') ? x.split('-').map(Number) : [Number(x), Number(x)])];
    });
    const purged = new Map(parse(anchor));
    const out = [];
    for (const [uuid, ivals] of parse(goodSet)) {
        const cut = (purged.get(uuid) || []).reduce((m, [, e]) => Math.max(m, e), 0);
        const kept = [];
        for (const [s, e] of ivals) {
            const from = Math.max(s, cut + 1);
            if (from <= e) kept.push(from === e ? `${from}` : `${from}-${e}`);
        }
        if (kept.length) out.push(`${uuid}:${kept.join(':')}`);
    }
    return out.join(',');
}

// ───────────────────────────────────────────────────────────── Redis 侧

function redisDrill() {
    const C = track(P('redis'));
    step(`D3 Redis：AOF 跨重启存活、RDB 按设计不存在（容器 ${C}）`);
    docker(['run', '-d', '--name', C, '-v', bind(REDIS_CONF, '/usr/local/etc/redis/redis.conf:ro'),
        REDIS_IMAGE, 'sh', '-c', `exec redis-server /usr/local/etc/redis/redis.conf --requirepass ${REDIS_PW}`]);
    waitFor(() => dex(C, `redis-cli --no-auth-warning -a ${REDIS_PW} ping`).out.trim() === 'PONG', 'Redis 就绪', 30);

    const cli = cmd => dex(C, `redis-cli --no-auth-warning -a ${REDIS_PW} ${cmd}`, { allowFail: true });
    // 50 次 SET 走容器内循环，不要 50 次 docker exec：那样一次演练要多几十秒且噪声全在计时上
    dex(C, `for i in $(seq 0 49); do redis-cli --no-auth-warning -a ${REDIS_PW} SET v2:drill:key$i val$i; done`);
    cli('HSET v2:drill:hash f1 v1');
    // 只给 volatile-lru 用的带 TTL 键，顺带确认 maxmemory-policy 真的是易失键淘汰
    cli('SETEX v2:drill:ttl 600 x');
    check('写入后的 dbsize', cli('DBSIZE').out.trim(), v => v === '52', '52（50 个 string + 1 个 hash + 1 个 ttl）');

    // appendfsync everysec：等一秒让 AOF 落盘，再重启
    sleep(2500);
    check('appendonly 开关（恢复依据）', cli('CONFIG GET appendonly').out.replace(/\s+/g, ' '), v => v.includes('yes'), 'appendonly yes');
    docker(['restart', C], { allowFail: true });
    waitFor(() => dex(C, `redis-cli --no-auth-warning -a ${REDIS_PW} ping`).out.trim() === 'PONG', 'Redis 重启后就绪', 30);
    check('重启后 dbsize（AOF 重放）', cli('DBSIZE').out.trim(), v => v === '52', '52 —— 52 个键都在，AOF 真的能当恢复依据');
    check('重启后取回的值', cli('GET v2:drill:key42').out.trim(), v => v === 'val42', 'val42');

    // 这两条是本段真正的结论：配置里 save "" 关掉了 RDB，所以"恢复 dump.rdb"这类
    // 通用手册指令对 V2 无效；而 FLUSHALL/FLUSHDB 被 rename-command 禁掉，
    // 运维无法手工清空缓存，冷启动只能靠丢卷重建。
    check('数据目录里的 dump.rdb', dex(C, 'ls /data/dump.rdb 2>&1', { allowFail: true }).all,
        v => /No such file/.test(v),
        '不存在（redis.conf 里 save "" → 永不产 RDB）');
    check('手工 FLUSHALL', dex(C, `redis-cli --no-auth-warning -a ${REDIS_PW} FLUSHALL 2>&1`, { allowFail: true }).all.trim(),
        v => /unknown command/i.test(v),
        '被 rename-command 禁用 —— 报 unknown command');
    return C;
}

// ───────────────────────────────────────────────────────── RabbitMQ 侧

function rabbitDrill() {
    const C1 = P('rabbit-a');
    const USER = 'feige', PASS = 'Drill-Rabbit-Pw-9';
    step(`D4 RabbitMQ：仓库 definitions.json 能否单独撑起拓扑（容器 ${C1}）`);
    startRabbit(C1);

    // rabbitmqctl / rabbitmqadmin 的输出走 stderr，必须用 all 读，否则"成功但空输出"会被读成 0 条。
    // 另外 rabbitmqctl 会在结果前打 "Timeout: …" 与 "Listing … for vhost …" 两行横幅，
    // 所以行数一律按 feige. 前缀过滤后再数 —— 实测不过滤会把 16 条队列数成 18 条。
    const rbq = (c, args) => dex(c, `rabbitmqctl ${args} 2>&1`, { allowFail: true }).all;
    // rabbitmqadmin 4.3 起是 v2（Rust 重写，实测 v2.35.0）：顶层不再接受 -u/-p 直传凭据，
    // 认证条目要先 config_file add_node 写进容器内 ~/.rabbitmqadmin.conf，之后统一 -N 引用；
    // 3.13 的 key=value 位置参数（publish exchange=… payload=…）也全部改为「message/messages 子命令 + 长选项」。
    const adm = (c, args) => dex(c, `rabbitmqadmin -N local ${args} 2>&1`, { allowFail: true }).all;
    const admSetup = c => dex(c,
        `touch ~/.rabbitmqadmin.conf && rabbitmqadmin config_file add_node -N local -u ${USER} -p ${PASS} -H localhost -P 15672 2>&1`,
        { allowFail: true });
    admSetup(C1);
    const defs = JSON.parse(readFileSync(join(RABBIT_DIR, 'definitions.json'), 'utf8'));
    const queueNames = c => rbq(c, 'list_queues -p / name --no-table-headers')
        .split('\n').map(x => x.trim()).filter(x => x.startsWith('feige.'));
    const depthOf = c => {
        const out = {};
        for (const line of rbq(c, 'list_queues -p / name messages --no-table-headers').split('\n')) {
            const cells = line.trim().split('\t');
            if (cells.length === 2 && cells[0].startsWith('feige.')) out[cells[0]] = Number(cells[1]);
        }
        return out;
    };

    const queues = queueNames(C1);
    check('definitions.json 重建出的队列数', queues.length, v => v === defs.queues.length,
        `= definitions.json 声明的 ${defs.queues.length} 条`);
    check('money 队列存在（资金不被通知阻塞的前提）', queues.includes('feige.v2.money.queue'), v => v === true, '在列');
    const exchanges = rbq(C1, 'list_exchanges -p / name --no-table-headers');
    check('业务交换机与 DLX 都在', exchanges.includes('feige.v2.exchange') && exchanges.includes('feige.v2.dlx'),
        v => v === true, 'feige.v2.exchange + feige.v2.dlx');
    // 绑定要用"三元组集合相等"来判，不能只数行数：
    // 每条队列都还有一条指向默认交换机（名字是空串）的隐式绑定，rabbitmqctl 把它打印成
    // 以 TAB 开头的行。实测按"行数"数会得到 32 = 声明的 16 + 隐式 16，看着像坏了其实没坏。
    const triple = (s, d, r) => `${s}|${d}|${r}`;
    const liveBindings = c => new Set(rbq(c, 'list_bindings -p / source_name destination_name routing_key --no-table-headers')
        .split('\n').map(l => l.replace(/\r$/, '').split('\t'))
        .filter(f => f.length >= 3 && f[0].startsWith('feige.'))
        .map(f => triple(f[0], f[1], f[2])));
    const declared = new Set(defs.bindings.map(b => triple(b.source, b.destination, b.routing_key)));
    const live = liveBindings(C1);
    const missing = [...declared].filter(x => !live.has(x));
    check('definitions.json 声明的绑定逐条落地（三元组集合相等）',
        missing.length === 0 && live.size === declared.size, v => v === true,
        `declared=${declared.size} live=${live.size} 缺: ${missing.slice(0, 4).join(' , ') || '无'}`);

    // 本轮实测的 P1：definitions.json 只有 vhosts/exchanges/queues/bindings 四段，
    // 没有 users/permissions —— 从事实源重建出来的节点上，应用账号不存在，首连必然 ACCESS_REFUSED。
    check('节点上是否自带应用账号', rbq(C1, 'list_users').includes(USER), v => v === false,
        '不在 —— 凭据生命周期不在拓扑事实源里，恢复后必须显式建号并授权');
    rbq(C1, `add_user ${USER} ${PASS}`);
    rbq(C1, `set_user_tags ${USER} administrator`);
    rbq(C1, `set_permissions -p / ${USER} ".*" ".*" ".*"`);
    check('建号后 vhost 权限', rbq(C1, 'list_permissions -p /').includes(USER), v => v === true,
        `list_permissions 里能看到 ${USER}`);

    step('D4 持久化与消费面：quorum 队列的消息能否跨重启存活');
    // money/trade/job 带 x-single-active-consumer：这类队列**禁止 basic.get**
    // （实测 `405 RESOURCE_LOCKED - basic.get operations are not supported by quorum queues with single active consumer`），
    // 所以"取回内容"这一步用不带 SAC 的 notify 队列做，money 只做"数量存活"的断言。
    // 等待管理口真的能应答：刚起/刚重启的节点上 rabbitmqadmin 会连不上，
    // 而"投了三条消息"这件事必须自己作证（实测不验证时，静默失败会伪装成"深度 0"）。
    // v2 的 list vhosts 不再接受列名位置参数；探活断言改认输出里的默认 vhost 名 `/`。
    waitFor(() => adm(C1, 'list vhosts').includes('/'), 'management HTTP 可用', 30);
    const published = [
        adm(C1, 'publish message --exchange=amq.default --routing-key=feige.v2.money.queue --payload=money-durable-1'),
        adm(C1, 'publish message --exchange=amq.default --routing-key=feige.v2.money.queue --payload=money-durable-2'),
        adm(C1, 'publish message --exchange=amq.default --routing-key=feige.v2.notify.queue --payload=notify-durable-1'),
    ].join('\n');
    // v2 的成功字样是 "Message published and routed successfully"（unroutable 为 "… but NOT routed"），
    // 两种都以 "Message published" 开头，计数正则沿用。
    check('三条投递全部被 broker 接受', (published.match(/Message published/g) || []).length, v => v === 3,
        `3 次 "Message published" —— 实际: ${published.split('\n').filter(x => x).slice(-3).join(' / ')}`);
    waitFor(() => depthOf(C1)['feige.v2.money.queue'] === 2, 'quorum 统计收敛（money=2）', 20);
    check('重启前 money 队列深度', depthOf(C1)['feige.v2.money.queue'], v => v === 2, '2');

    docker(['restart', C1], { allowFail: true });
    waitFor(() => rbq(C1, 'status').includes('Status of node'), 'RabbitMQ 重启后就绪', 60);
    waitFor(() => depthOf(C1)['feige.v2.money.queue'] === 2, '重启后统计收敛', 20);
    check('重启后 money 队列深度', depthOf(C1)['feige.v2.money.queue'], v => v === 2,
        '2 —— 持久化 quorum 队列的消息不随进程重启消失');
    waitFor(() => adm(C1, 'list vhosts').includes('/'), '重启后 management HTTP 可用', 30);
    const got = adm(C1, 'get messages --queue=feige.v2.notify.queue --count=5 --ack-mode=ack_requeue_false');
    check('重启后仍能取回消息体（notify 队列）', got.includes('notify-durable-1'), v => v === true,
        '能读到 payload');
    check('SAC 队列拒绝 basic.get（这条约束要在手册里）',
        adm(C1, 'get messages --queue=feige.v2.money.queue --count=1 --ack-mode=ack_requeue_false'),
        v => /RESOURCE_LOCKED|single active consumer/i.test(v), '405 RESOURCE_LOCKED');
    check('重启后应用账号仍在（随节点数据目录存活）', rbq(C1, 'list_users').includes(USER), v => v === true,
        '在 —— 所以"删卷重建节点"才是凭据真正会丢的场景');

    step('D4 换全新卷重建节点：拓扑回来了、账号没了（恢复手册要写的就是这两步）');
    const C2 = P('rabbit-b');
    startRabbit(C2);
    admSetup(C2);
    const queues2 = queueNames(C2);
    check('新节点队列集合与原节点一致',
        JSON.stringify(queues2.slice().sort()) === JSON.stringify(queues.slice().sort()),
        v => v === true, '完全一致 —— 拓扑事实源足以重建结构');
    check('新节点没有应用账号（必须人工补）', rbq(C2, 'list_users').includes(USER), v => v === false, '没有');
    rbq(C2, `add_user ${USER} ${PASS} && rabbitmqctl set_user_tags ${USER} administrator && rabbitmqctl set_permissions -p / ${USER} ".*" ".*" ".*"`);
    waitFor(() => adm(C2, 'list vhosts').includes('/'), '新节点 management HTTP 可用', 30);
    check('补号之后新节点可以按绑定路由（重建闭环）',
        adm(C2, 'publish message --exchange=feige.v2.exchange --routing-key=feige.v2.search.queue --payload=routed-after-rebuild').includes('Message published'),
        v => v === true, '按 feige.v2.search.# 绑定投得进去');
    // quorum 队列的 messages 统计是最终一致的，冷启动节点上 1.5s 内常常还是 0——
    // 本文件另外两处深度判据（money 重启前后）都用了 waitFor，这里先前只 sleep 固定时长，
    // 于是同一条演练会随机出红（实测复现：44 ✓ / 1 ✗，期望 1 实得 0）。改成等收敛再判死。
    const converged = waitFor(() => depthOf(C2)['feige.v2.search.queue'] === 1,
        '重建后 search 队列统计收敛', 20);
    check('重建后 search 队列真的收到了这条消息',
        converged ? depthOf(C2)['feige.v2.search.queue'] : `0（等 40s 仍未收敛）`,
        v => v === 1,
        '1 —— 若超时仍为 0，说明消息根本没按绑定路由，那才是拓扑缺陷而不是统计滞后');
    return [C1, C2];
}

/**
 * 用仓库里的三份事实源起一个干净节点。
 * 实测本机 Docker Desktop 上首启偶发 `Error when reading /var/lib/rabbitmq/.erlang.cookie: eacces`
 * 直接崩退（同一份挂载参数第二次就正常），所以这里允许一次 docker start 重试，
 * 而不是把它当成"拓扑有问题"的结论 —— 但重试这件事本身要打印出来。
 */
function startRabbit(name) {
    track(name);
    const run = () => docker(['run', '-d', '--name', name,
        '-v', bind(join(RABBIT_DIR, 'rabbitmq.conf'), '/etc/rabbitmq/rabbitmq.conf:ro'),
        // 挂进 definitions.d 目录（rabbitmq.conf 的 load_definitions 指向这里）——
        // 挂到旧路径 /etc/rabbitmq/definitions.json 时目录不存在，prelaunch 以
        // failed_to_prepare_configuration 崩退（本机两次复现；与 compose 的健康形态对齐）
        '-v', bind(join(RABBIT_DIR, 'definitions.json'), '/etc/rabbitmq/definitions.d/10-topology.json:ro'),
        '-v', bind(join(RABBIT_DIR, 'enabled_plugins'), '/etc/rabbitmq/enabled_plugins:ro'),
        RABBIT_IMAGE]);
    const up = () => dex(name, 'rabbitmqctl status 2>&1', { allowFail: true }).all.includes('Status of node');
    run();
    if (quietWait(up, 45)) return;
    log('  \x1b[33m! 首启未就绪（本机 Docker Desktop 上偶发 .erlang.cookie eacces 崩溃），按事实重启一次再判\x1b[0m');
    if (docker(['inspect', name, '--format', '{{.State.ExitCode}}'], { allowFail: true }).out.trim() !== '0') {
        docker(['start', name], { allowFail: true });
    } else {
        docker(['restart', name], { allowFail: true });
    }
    waitFor(up, `RabbitMQ ${name} 二次启动`, 45);
}

// ───────────────────────────────────────────────────────────── 主体

class ExternalDependencyError extends Error {
    constructor(message) { super(message); this.name = 'ExternalDependencyError'; this.externalDependency = true; }
}

function preflight() {
    const v = docker(['version', '--format', '{{.Server.Version}}']);
    if (v.code !== 0) {
        log(`\x1b[31m环境不满足：docker 守护进程不可用（${v.out.trim().slice(0, 200)}）。演练必须起真容器，不能用替身。\x1b[0m`);
        throw new ExternalDependencyError('docker daemon unavailable');
    }
    log(`docker ${v.out.trim()} 可用；产物目录 ${WORK}`);
    for (const p of [[MIGRATIONS, '迁移目录'], [join(RABBIT_DIR, 'definitions.json'), 'rabbitmq 拓扑事实源'],
    [REDIS_CONF, 'redis.conf'], [join(REPO, 'scripts/v2/backup-v2.sh'), 'backup-v2.sh']]) {
        if (!existsSync(p[0])) { log(`\x1b[31m缺少 ${p[1]}: ${p[0]}\x1b[0m`); throw new ExternalDependencyError(`missing ${p[1]}`); }
    }
    for (const img of [MYSQL_IMAGE, REDIS_IMAGE, RABBIT_IMAGE]) {
        if (docker(['image', 'inspect', img], { allowFail: true }).code !== 0) {
            log(`  拉取镜像 ${img}…`);
            if (docker(['pull', img], { allowFail: true }).code !== 0) {
                log(`\x1b[31m镜像 ${img} 既不在本地也拉不下来 —— 演练拒绝降级为"纸面步骤"。\x1b[0m`);
                throw new ExternalDependencyError(`image unavailable: ${img}`);
            }
        }
    }
}

/** 只清理本脚本这次起来的容器：不用 `--filter name=w8dr` 去扫，免得碰到并行会话的容器。 */
const started = [];
function track(name) { started.push(name); return name; }
function cleanup() {
    if (KEEP) {
        log(`\n--keep：容器 ${started.join(' ')} 与 ${WORK} 都留着。`);
        return;
    }
    for (const n of started) docker(['rm', '-f', n], { allowFail: true, quiet: true });
    rmSync(WORK, { recursive: true, force: true });
}

let exitCode = 1;
try {
    preflight();
    if (RUN('D1') || RUN('D2')) mysqlDrills();
    if (RUN('D3')) redisDrill();
    if (RUN('D4')) rabbitDrill();
    evidence.classification = failures === 0 ? 'VERIFIED' : 'FAILED';
    evidence.verified = evidence.classification === 'VERIFIED';
    exitCode = evidence.verified ? 0 : 1;
} catch (error) {
    evidence.classification = error?.externalDependency ? 'BLOCKED_EXTERNAL_DEPENDENCY' : 'FAILED';
    evidence.verified = false;
    evidence.failures.push({ label: evidence.classification, actual: String(error?.message || error), expected: 'all drill dependencies available' });
    evidence.remediation.push(error?.externalDependency ? 'Provide the required Docker daemon/images and rerun the drill.' : 'Inspect commands.log and remediate the failed assertion before rerunning.');
    log(`\x1b[31m${evidence.classification}: ${error?.message || error}\x1b[0m`);
    exitCode = error?.externalDependency ? 2 : 1;
} finally {
    cleanup();
    evidence.ended_at = new Date().toISOString();
    evidence.assertion_count = assertionCount;
    evidence.failure_count = failures;
    evidence.duration_ms = Date.parse(evidence.ended_at) - Date.parse(evidence.started_at);
    evidence.rto_ms = evidence.duration_ms;
    evidence.rpo_seconds = null;
    const validation = validateRecoveryEvidence(evidence);
    evidence.validation = validation;
    if (!validation.valid && evidence.classification === 'VERIFIED') {
        evidence.classification = 'FAILED';
        evidence.verified = false;
        evidence.failures.push({ label: 'evidence-manifest', actual: validation.errors.join('; '), expected: 'complete recovery evidence schema' });
        exitCode = 1;
    }
    writeFileSync(manifestFile, JSON.stringify(evidence, null, 2) + '\n', 'utf8');
}

const finalLabel = evidence.classification === 'VERIFIED'
    ? '\x1b[32m全部断言通过\x1b[0m'
    : evidence.classification === 'BLOCKED_EXTERNAL_DEPENDENCY'
        ? '\x1b[33m外部依赖阻断，未完成演练\x1b[0m'
        : `\x1b[31m${failures} 条断言失败\x1b[0m`;
log(`\n${finalLabel} —— 演练退出码 ${exitCode}`);
process.exit(exitCode);
