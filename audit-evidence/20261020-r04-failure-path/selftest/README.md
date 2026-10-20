# 2026-10-20 R-04 备份脚本失败语义回归（backup-v2-selftest）

任务：Team task-28 —— 为 `scripts/v2/backup-v2.sh` 的**失败分支**补自动化回归测试（不依赖 Docker /
真 MySQL / 对象存储），并接入 `ci-v2.yml` 的 `v2-purity` job。
执行者：data-config-audit-2；执行时间 2026-10-20 15:02–15:2x（+08:00）。
约束遵守：未修改 `backup-v2.sh` 的成功/失败语义、未跑 mvn、未 git commit。

## 1. 交付物

| 文件 | 内容 |
|---|---|
| `scripts/v2/backup-v2-selftest.sh`（新增） | POSIX sh 自测：临时 PATH 命令桩 + 真实执行 `backup-v2.sh` 的四场景，断言 manifest 与退出码；`set -eu`、`trap` 清理临时目录；失败退出码 1 |
| `.github/workflows/ci-v2.yml`（v2-purity 新增 1 步） | `- name: 备份脚本失败路径回归（success / upload-fail / mismatch / skipped）` / `run: bash scripts/v2/backup-v2-selftest.sh`；注释写明只依赖 POSIX sh + coreutils、不需要 Docker |
| 本目录 | README、`selftest-raw-output.log`（CI 等价命令的原始输出）、`scenarios/`（四场景 console.log + manifest + 本地产物快照） |

CI 步骤位置：`.github/workflows/ci-v2.yml` 的 `v2-purity` job，紧随 `check-metrics-contract` 自检之后
（该 job 共 37 steps；本步是第 37 步）。

## 2. 四个场景与判据

`backup-v2.sh` 当前语义（2026-10-20 R-04 整改后）：上传成功且回读一致 → `ok`；上传过程失败 →
`failed`；上传成功但回读 sha/bytes 不符 → `mismatch`；`OBJECT_STORAGE_URI` 空 → `skipped`；
后三者都写 manifest、`exit 3`、不推 `last_success`。

| # | 场景 | 桩行为 | 期望退出码 | 期望 manifest `upload_state` | 额外断言 |
|---|---|---|---|---|---|
| 1 | success | `rclone copyto` 成功、`cat`/`ls` 与本地一致 | 0 | `ok` | 日志含"已上传"/"结果：OK"；有 dump/manifest；curl 未被调用 |
| 2 | upload-fail | `rclone copyto` **exit 5**（模拟真实 rclone temporary error） | **3（不得继承 5）** | `failed` | 日志含"上传到对象存储失败"/"不计为可用备份"/"不推 last_success 指标"；不得含"结果：OK"；本地产物保留；manifest 仍写；curl 未调用 |
| 3 | mismatch | copyto 成功、`cat` 返回错误 sha、`ls` 返回错误 bytes | 3 | `mismatch` | 日志含"读回比对不符"/"不计为可用备份"；本地产物保留；curl 未调用 |
| 4 | skipped | `OBJECT_STORAGE_URI=""` | 3 | `skipped` | 日志含"未上传跨故障域"/"不计为可用备份"；curl 未调用 |

共 **30 条断言**（`selftest-raw-output.log` 逐条 PASS）。

## 3. 命令桩设计（为什么是“真实脚本 + 临时 PATH 桩”）

自测不改 `backup-v2.sh`，而是把临时目录 `$WORK/bin` 前置到 `PATH`，替掉它调用的外部命令：

| 桩 | 行为 |
|---|---|
| `mysql` | 按 SQL 关键词返回桩事实：`SELECT @@global.gtid_executed`→`stub-uuid:1-3`；`SHOW BINARY LOG STATUS`→`mysql-bin.000001 123`；`information_schema.tables`→`3`；`FLUSH BINARY LOGS`→成功 |
| `mysqldump` | 输出 3 条 `CREATE TABLE`（与 mysql 桩的基表数一致）+ `-- Dump completed` + `GTID_PURGED='stub-uuid:1-3'`；stderr 为空 |
| `gzip` | `-t` 成功；`-c <file>` 原样输出（sha256 用真实 `sha256sum` 计算，不依赖压缩实现） |
| `rclone` | 由 `RCLONE_STUB_MODE=ok|fail|mismatch` 控制：`copyto` 存内容/失败（exit 5）、`cat` 返回正确或错误 sha、`ls` 返回正确或错误 bytes |
| `curl` | 正常路径不应被调用；被调用即写 marker，断言失败（证明失败轮不会推 last_success） |

其余命令（`awk/sed/grep/wc/tr/head/tail/find/sha256sum/date/mktemp/basename`）用系统真实实现。
因此**被测的是真实 `backup-v2.sh` 的状态机**（GTID/位点、dump 自证、gzip、sha256、上传、读回、manifest、
指标门），只有基础设施边界被替身化。

维护点：若 `backup-v2.sh` 以后调用新的外部命令，需要在自测里补对应 PATH 桩（否则会以"命令不存在"红掉，
这是刻意 fail-loud，不允许静默跳过）。

## 4. 验证记录（2026-10-20）

```bash
# CI 等价命令（ubuntu 即 bash + coreutils；本机用 Linux 容器模拟，repo 只读挂载）
docker run --rm -v "<repo>:/repo:ro" --entrypoint bash feige-v2-backup:8.4-rclone \
  -c 'cd /repo && bash scripts/v2/backup-v2-selftest.sh'
# -> [backup-v2-selftest] 断言：PASS=30 FAIL=0（场景 4 个）
# -> [backup-v2-selftest] 通过：success=ok / upload-fail=failed+exit3 / mismatch=exit3 / skipped=exit3
# -> exit 0
```

| 检查 | 结果 |
|---|---|
| `bash scripts/v2/backup-v2-selftest.sh`（CI 等价，Linux 容器） | **exit 0**，PASS=30/FAIL=0（原始输出 `selftest-raw-output.log`） |
| `sh -n` / `bash -n` 语法预检 | 均 rc=0 |
| 文件编码 | LF-only（CR=0）、无 BOM（CI linux 直接 `bash` 可执行） |
| `.github/workflows/ci-v2.yml` YAML 解析 | 通过；`v2-purity` 37 steps，新步骤命中 1 次（`bash scripts/v2/backup-v2-selftest.sh`） |
| `node scripts/v2/check-gate-runtime.mjs --json` | **exit 0**（invokedCount=33） |
| `node scripts/v2/assert-v2-only.mjs` | hits=0 通过 |

`scenarios/` 保留了四场景的现场：`case-success/console.log + manifest`、`case-upload-fail/...`、
`case-mismatch/...`、`case-skipped/...`（由 `SELFTEST_KEEP_WORK=1` 保留后拷出；CI 默认仍清理临时目录）。

## 5. 真实不可达端点复测（证明“桩里 exit5→3”映射与真实现场一致）

R-04 失败路径实测（task-24，2026-10-20 09:11）曾记录**修复前**脚本在真实不可达端点下
`exit 5 + 无 manifest`。本轮在脚本修复后用同一不可达端点（容器内 `127.0.0.1:1` connection refused）
重跑一次真实 `backup-v2.sh`（只读 dump staging MySQL，临时卷；15:04–15:27 +08:00）：

- **退出码 3**（修复前实测为 5）——脚本已把工具失败收敛为文档语义；
- **manifest 已生成**，`upload_state="failed"`（`real-unreachable-rerun-manifest.txt`）；
- 日志含"上传到对象存储失败……本轮不计为可用备份（不推 last_success 指标）"与最终
  "结果：本地产物完成，但未上传跨故障域 —— 按定义不计为可用备份"；
- 本地 `full-*.sql.gz` / `.sha256` / `.binlog-pos.txt` 保留；
- **耗时 ≈ 22 分 38 秒**：`rclone copyto` 两个对象（dump、`.sha256`）各自跑满 3×10 次底层重试。
  原因：`if ! { … }` 条件块会抑制 `set -e`，第一条 copyto 失败后第二条仍会执行并再等一轮重试。
  **语义正确但失败检测慢**（旧版 `set -e` 单条失败 ≈11 分钟，新版 ≈22 分钟）；本任务不改脚本，
  仅记录，建议后续另开变更：第一条 copyto 失败即短路，或给 rclone 加 `--retries/--low-level-retries`
  上限（与 task-24 的建议一致）。
- 原始输出：`real-unreachable-rerun.log`。

## 6. 边界（不得外推）

1. 自测用**命令桩**覆盖 MySQL/rclone/gzip 边界，验证的是 `backup-v2.sh` 的状态机与退出码映射；
   它**不**验证真实 rclone/S3/MySQL 的行为（真实成功链路见 `20261020-r04-object-storage`，真实失败
   复测见 §5）。
2. 自测不覆盖：真实网络分区/DNS/TLS/403/限流等其它失败类型（真实复测只覆盖 connection refused）；
   `readback mismatch` 在真实端点下仍难单次注入（见 task-24 证据的说明），本自测用桩覆盖该分支。
3. 自测不包含 restore 链路；不证明备份可恢复。
4. CI 步骤只依赖 POSIX sh/coreutils；未在 GitHub runner 实跑过（本地用同命令 + Linux 容器验证），
   首次 CI 运行时若 runner 环境差异需按日志修正。
5. 不改 `backup-v2.sh` 语义：本任务只新增测试与 CI 接线。

## 7. 证据文件

| 文件 | 内容 |
|---|---|
| `selftest-raw-output.log` | `bash scripts/v2/backup-v2-selftest.sh` 完整输出（30 条 PASS + 汇总） |
| `scenarios/case-*/console.log` | 四场景各自真实 `backup-v2.sh` 输出（含失败现场原文） |
| `scenarios/case-*/backup/v2/manifest-*.json` | 四场景 manifest（`ok`/`failed`/`mismatch`/`skipped`） |
| `scenarios/case-*/backup/v2/full-*.sql.gz*`、`*.binlog-pos.txt` | 本地产物（失败轮保留） |
| `real-unreachable-rerun.log` / `real-unreachable-rerun-manifest.txt` | 真实不可达端点复测输出与 manifest（§5） |
| `scenarios/bin/` | 本次自测使用的 PATH 命令桩（mysql/mysqldump/gzip/rclone/curl，留档备查；CI 每次重新生成临时桩） |
| `cleanup.log` | 真实复测临时卷/临时目录清理记录（无 `r04-*` 残留） |

## 8. Lead 追记（2026-10-20 15:28）：失败检测提速（短路 + 重试上限）

本目录的真实不可达端点复测显示"语义正确但耗时 22m38s"——根因是 `if ! { … }` 抑制 `set -e`，
第一条 copyto（dump）失败后第二条（.sha256）仍再跑满 `3 attempts × 10 low-level retries`。
已改 `scripts/v2/backup-v2.sh`：

1. 两条上传命令用 `&&` 串联（首条失败即短路，不再执行第二条）；
2. rclone 上传显式加 `--retries ${BACKUP_RCLONE_RETRIES:-2} --low-level-retries ${BACKUP_RCLONE_LOW_LEVEL_RETRIES:-3}`
   （整轮备份由 backup-loop.sh 周期重跑，单次上传不无限等；可用环境变量覆盖）。

复测（`retry-tuning/`）：

| 场景 | 改前 | 改后 |
|---|---|---|
| 成功（本地 rclone backend） | 1~2s | **1.3s，exit 0，`upload_state=ok`**（无回归） |
| 不可达端点 | **22m38s**（exit 3） | **13.6s，exit 3，`upload_state=failed`**，日志 FATAL + 不计为可用备份 |

`backup-v2-selftest.sh` 在改动后复跑仍 **PASS=30 / FAIL=0**（桩不依赖重试参数）。
边界：重试默认值可用 `BACKUP_RCLONE_RETRIES`/`BACKUP_RCLONE_LOW_LEVEL_RETRIES` 覆盖；
aws/gsutil 两条命令现在同样短路，但其重试策略仍由各自 CLI 决定。
