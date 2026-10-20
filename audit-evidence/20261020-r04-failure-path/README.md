# 2026-10-20 R-04 备份失败路径实测（不可达对象存储端点）

任务：Team task-24 —— 用已构建 `feige-v2-backup:8.4-rclone`，把 `OBJECT_STORAGE_URI` 指向不可达端点跑
`scripts/v2/backup-v2.sh`，验证失败路径的退出码、manifest 语义、以及 Pushgateway
`v2_backup_last_success_timestamp_seconds` 不被刷新（不推）。补 R-04 成功链路
（`20261020-r04-backup-image` / `20261020-r04-object-storage`）之外的失败分支证据。
执行者：data-config-audit-2；执行时间 2026-10-20 09:11–09:23（+08:00）。
约束遵守：只读 dump 业务库（`feige_v2_backup`）、未改源码/脚本、未跑 mvn、未 git commit；
临时容器/卷/目录已清理（`cleanup.log`，无 `r04-*` 残留）。

## 结论速览（有一处与任务预期不同，如实记录）

| 判据 | 任务预期 | **实测** |
|---|---|---|
| 退出码 | 3 | **5**（rclone 临时错误经 `set -e` 原样上抛；不是 exit 3） |
| 日志"不计为可用备份" | 有 | **无**（该行在 manifest/退出段之后，未执行到） |
| manifest `upload_state != ok` | 有（非 ok） | **manifest 根本没有生成**（上传失败在写 manifest 之前中止） |
| Pushgateway last_success 不刷新/不推 | 是 | **是**（隔离 PG 与真实 staging PG 前后均无 `v2_backup_*` 指标；PG 日志无 push 请求） |
| 本地产物 | — | 本地 dump+sha256+binlog-pos 已生成（本次失败点在上传，非 dump） |

**根因（代码事实）**：脚本 `set -eu`（`backup-v2.sh:18`）下，上传分支 `rclone copyto`（`:171-172`）
**没有 `||` 兜底**；不可达端点让 rclone 以"临时错误"退出 **5**，`set -e` 立即终止脚本，
于是 `:213-225`（写 manifest）、`:234-237`（非 ok → 打印"不计为可用备份" + `exit 3`）都不会执行。
文档/头部注释里的 `exit 3` 语义（`backup-v2.sh:15-16`、`backup-loop.sh:5-6`）只覆盖
"未上传/读回不符"（`UPLOAD_STATE=skipped|mismatch`），**不覆盖上传过程本身的连接失败**。

## 1. 环境与前置（现场快照）

| 项 | 值 |
|---|---|
| 备份镜像 | `feige-v2-backup:8.4-rclone`（rclone v1.75.2 + mysqldump；实测版本见 r04 成功链路证据） |
| DB | 运行中 staging 容器 `feige-v2-mysql`（`feige-v2-net`，`feige_campus_v2`，148 张基表） |
| DB 账号 | `feige_v2_backup`（只读导出；口令经 `MYSQL_PWD` 从 `docker-v2/.env` 注入，未落日志） |
| 不可达端点（Run A） | `OBJECT_STORAGE_URI=s3://no-such-bucket/drill/` + rclone remote `endpoint=http://127.0.0.1:1`（容器内无监听 → connection refused；不依赖外部网络，结果可复现） |
| 隔离 Pushgateway | 临时容器 `r04-fail-pg`（`prom/pushgateway:v1.11.0`，同网络，未发布宿主端口），用于干净的前后对比 |
| 真实 Pushgateway | staging `feige-v2-pushgateway`（经 nginx 容器 `wget :9091/metrics` 读取） |
| 备份脚本 | 工作区当前 `scripts/v2/backup-v2.sh`（只读挂载进容器，未修改）；运行中 `feige-v2-backup` 容器也挂载同一文件 |

## 2. Run A：不可达端点（主场景，实测）

命令（凭据 redact；`PUSH_GATEWAY_URL` 指向隔离 PG，用于证明"不推"）：

```bash
docker run --rm --name r04-fail-backup --network feige-v2-net \
  -v "$PWD/scripts/v2:/opt/v2:ro" -v "<tmp>:/config:ro" -v r04-fail-backup:/backup \
  -e MYSQL_HOST=mysql -e MYSQL_DATABASE=feige_campus_v2 -e MYSQL_USER=feige_v2_backup \
  -e MYSQL_PWD="<docker-v2/.env FEIGE_APP_PASSWORD>" -e BACKUP_ROOT=/backup \
  -e OBJECT_STORAGE_URI=s3://no-such-bucket/drill/ -e OBJECT_STORAGE_TOOL=rclone \
  -e RCLONE_CONFIG=/config/rclone.conf -e PUSH_GATEWAY_URL=http://r04-fail-pg:9091 \
  --entrypoint sh feige-v2-backup:8.4-rclone -c 'sh /opt/v2/backup-v2.sh'
```

原始输出（完整见 `run-a-unreachable.log`）：

```
[01:11:19] 备份开始：mysql:3306/feige_campus_v2 -> /backup/v2/full-20261020T011119Z.sql.gz
[01:11:20] 全量对账通过：148/148 张表，产物进入压缩与校验
[01:11:20] 全量完成：253407 字节 / 148 张表 sha256=86c86d6b…
2026/10/20 01:15:18 ERROR : Attempt 1/3 failed with 1 errors and: … Head "http://127.0.0.1:1/no-such-bucket/drill/…": dial tcp 127.0.0.1:1: connect: connection refused
2026/10/20 01:18:51 ERROR : Attempt 2/3 failed …（同上）
2026/10/20 01:22:38 ERROR : Attempt 3/3 failed …（同上）
2026/10/20 01:22:38 NOTICE: Failed to copyto: … connection refused
```

- **退出码：5**（rclone 的 "temporary error"；容器 `--rm`，脚本 exit code 由 `set -e` 继承）。
- **失败耗时 ≈ 11 分 18 秒**：dump 完成（01:11:20）→ rclone 3 次尝试 × 每次 10 次底层重试耗尽 →
  01:22:38 终止。期间脚本无其他输出（没有 manifest/计数/结果行）。
- **本地产物**（`local-volume-run-a.txt`）：`full-*.sql.gz`、`.sql.gz.sha256`、`.binlog-pos.txt`、
  `.dump.err` 存在；**无 `manifest-*.json`**（`ls: cannot access ... No such file or directory`）。
- 日志中 `不计为可用备份=False`、`已上传=False`、`结果：OK=False`（用 PowerShell 断言，见下方"判据断言"）。

### 2.1 判据断言（对原始日志的机器检查）

| 断言 | 结果 |
|---|---|
| 日志包含"不计为可用备份" | **False** |
| 日志包含"已上传" | **False** |
| 日志包含"结果：OK" | **False** |
| 本地卷存在 `manifest-*.json` | **False** |
| 进程退出码 | **5**（非 0、非 3） |

## 3. Pushgateway 前后对比（不刷新 / 不推）

**可达性先证**（否则"指标没变"可能只是网络不通）：
`docker run --rm --network feige-v2-net --entrypoint curl feige-v2-backup:8.4-rclone -sf -o NUL -w 'pushgateway-http=%{http_code}' http://r04-fail-pg:9091/metrics`
→ `pushgateway-http=200`（REST 可访问）。

| 指标源 | 时点 | `v2_backup_*` 序列数 | `push_time_seconds` | 说明 |
|---|---|---|---|---|
| 隔离 PG（`r04-fail-pg`） | Run A 前 | 0 | 0 | 新起容器，干净基线（`metrics-fail-pg-before.txt`） |
| 隔离 PG | Run A 后 | 0 | 0 | **未被推送**（`metrics-fail-pg-after-run-a.txt`） |
| 隔离 PG | Run B 后（最终） | 0 | 0 | 两次失败轮均未推（`metrics-fail-pg-final.txt`） |
| staging PG（`feige-v2-pushgateway`） | Run A 前 | 0 | 仅 `v2_restore_drill` 的 push_time | 基线本身无 `v2_backup_*`（`metrics-staging-before.txt`） |
| staging PG | 全部跑完 | 0 | 仅 `v2_restore_drill`（值不变） | `metrics-staging-final.txt`；restore 序列前后逐字节一致 |

隔离 PG 日志（`fail-pg-logs-final.txt`）只有启动 4 行，**没有任何 push 请求记录**。

旁证（为什么 staging 基线本来就没有 `v2_backup_*`）：运行中的 `feige-v2-backup` 容器当前
`OBJECT_STORAGE_URI` 为空（`docker inspect` 实测），每 15 分钟一轮都走"未上传"分支并打印
"不推 last_success 指标"（容器日志 00:54:54 / 01:09:54 两轮原文可查）；这是
`backup-v2.sh:231-237` 在 2026-10-20 R-04 整改后**已把指标推送收敛为 `UPLOAD_STATE=ok` 才推**
的效果。因此本轮"前后均无指标"既证明我们这两次失败轮不推，也与该修复一致。

`V2BackupAgeMetricMissing` 的判据是 `absent(v2_backup_last_success_timestamp_seconds) for 30m`
（`docker-v2/monitoring/rules/v2-alerts.yml:241-248`）：在当前"从未成功上传"的状态下，30 分钟后
该告警会 critical（不会被假绿掩盖）。

## 4. Run B：预期 exit 3 / manifest 非 ok 语义的替代判据

任务允许"若 sha 不匹配分支无法单次注入，如实记录并给替代判据"。**不可达端点走不到 exit 3**
（Run A 已证），因此用**同一脚本的 skipped 分支**证明文档承诺的 exit 3 / manifest 语义确实存在：

```bash
# 与 Run A 同命令，但省略 OBJECT_STORAGE_URI（= 未配置对象存储）
```

原始输出（`run-b-skipped-empty-uri.log`，`local-volume-run-b.txt`）：

```
[01:23:06] 全量完成：253412 字节 / 148 张表 sha256=9b093deb…
[01:23:06] 结果：本地产物完成，但未上传跨故障域 —— 按定义不计为可用备份（不推 last_success 指标）
RUN_B_EXIT=3
```

manifest（`upload_state` 实际值）：

```json
{ "schema": "feige.v2.backup.manifest/1", "database": "feige_campus_v2",
  "dump_file": "full-20261020T012305Z.sql.gz", "size_bytes": 253412,
  "sha256": "9b093deb…", "object_storage_uri": "", "upload_state": "skipped" }
```

断言：exit=**3**、manifest `upload_state`=**skipped（≠ok）**、日志含"不计为可用备份"、隔离 PG
仍无 `v2_backup_*`（未推）。**该分支与"不可达端点"不是同一个条件**，只能证明 exit-3 语义本身成立，
不能替代 Run A 的"上传过程失败"语义。

**readback-mismatch 分支为何没有单次注入**：`mismatch` 需要"上传成功 + 远端 sha/字节数与本地不符"，
而脚本在同一进程内连续执行 `rclone copyto`（dump、sha）→ `rclone cat`/`rclone ls` 读回
（`backup-v2.sh:171-201`），中间没有可插入篡改的窗口；要单次注入只能替换端点为一个"写后返回错误内容"
的代理或改脚本（本任务禁止）。**替代判据**：`mismatch` 分支的代码路径（`:206-208` + `:234-237`）已在
静态上确认；如需实测，建议后续单独做一个小型 S3 故障注入代理（PUT 正常、GET `.sha256` 返回错误内容），
该事项登记为未验证。

## 5. 与预期差异的影响评估（fail-loud 性质未被破坏）

1. **不是静默成功**：退出码 5（非 0）→ `backup-loop.sh:20-25` 的 `case` 落到 `*)` 分支，
   打印"本轮备份：失败 rc=5，30s 后重试"，不会把失败当成功/当 skipped；也不写 manifest，不会留下
   "upload_state=ok" 的假事实。
2. **不推 last_success**：Run A/B 均无推送；配合 `V2BackupAgeMetricMissing absent` 告警，
   "上传从未成功"在 30 分钟后会 critical。
3. **运维语义差异需要知道**：文档只写了 exit 3 = "本地产物完成但未上传，不计为可用备份"；
   而"对象存储不可达"实际表现为 **exit 5 + 无 manifest + 无结果行**。按文档 grep exit 3 的
   runbook 会把这类失败归到"未知失败"（虽然更严重，但日志里没有"不计为可用备份"字样）。
   **建议（不改代码，仅记录）**：在 `README`/runbook 补一句"上传连接失败 → rclone 非零（通常 5/1）
   且不写 manifest"，或给 `rclone copyto` 加 `||` 兜底映射为统一 exit 3（需另开代码变更）。
4. **失败检测延迟**：不可达端点要耗尽 rclone 3×10 次重试才退出（本次 ≈11.3 分钟），
   `backup-loop` 再隔 30s 重试 → 每轮约 12 分钟。若要求更快暴露，可考虑加
   `--retries 1 --low-level-retries 3` 或 `timeout` 包裹 rclone（需代码变更，未做）。

## 6. 边界（未验证，不得外推）

1. 端点使用容器内 `127.0.0.1:1` 的 **connection refused**，不是真实云桶/网络分区/DNS 失败/TLS 失败/
   权限 403/凭据错误/限流；不同错误类型可能走不同 rclone 退出码与重试预算（本次只覆盖 refused）。
2. 未做 `readback mismatch` 注入（§4 已说明原因）。
3. 未验证从远端恢复（`restore-drill`）；失败轮不产 manifest，故无法进入恢复链路（符合预期）。
4. DB 侧为只读 dump（`--single-transaction`，148/148 表），脚本按设计尝试 `FLUSH BINARY LOGS`
   （备份账号 RELOAD 权限，属服务端日志切分，不改业务数据）。
5. 未改任何源码/脚本；未 git commit；临时容器/卷/目录已清理（`cleanup.log`）。

## 7. 证据文件

| 文件 | 内容 |
|---|---|
| `run-a-unreachable.log` | Run A 完整 stdout+stderr（dump 成功 → rclone 3 次重试 → exit 5） |
| `local-volume-run-a.txt` | Run A 本地卷：有 dump/sha/binlog-pos，**无 manifest** |
| `run-b-skipped-empty-uri.log` | Run B（空 URI）：exit 3 + "不计为可用备份" |
| `local-volume-run-b.txt` | Run B 本地卷 + manifest（`upload_state=skipped`） |
| `metrics-fail-pg-before/after-run-a/final.txt`、`metrics-staging-before/after-run-a/final.txt` | 隔离 PG 与 staging PG 的前后指标快照（`v2_backup_*` 均 0） |
| `fail-pg-logs-after-run-a.txt` / `fail-pg-logs-final.txt` | 隔离 PG 日志（无 push 请求） |
| `script-mechanism-lines.txt` | 关键行号：`set -eu`:18、`rclone copyto`:171-172、manifest:213-225、指标门:234-242 |
| `assertions.txt` | 对原始日志/卷/指标的机器断言（上述判据的可复跑记录） |
| `staging-backup-container-env-filtered.txt` | 运行中 backup 容器 env（过滤后；`OBJECT_STORAGE_URI=空` 解释 staging 基线为何无 `v2_backup_*`） |
| `staging-backup-loop-logs-sample.txt` | 运行中备份循环日志（15 分钟一轮、每轮"不推 last_success"） |
| `timestamps.txt` | 各阶段时间戳 |
| `cleanup.log` | 清理记录（无 `r04-*` 残留） |

## Lead 追记（2026-10-20 09:25）：建议①已落地并复测

本目录 Run A 发现的"上传连接失败 exit=5 且无 manifest"已修复：
`scripts/v2/backup-v2.sh` 给上传命令加兜底，失败统一置 `UPLOAD_STATE=failed`，继续写 manifest 并走 exit 3。
复测三路径：成功 exit 0/`ok`、失败 **exit 3/`failed`**、未配置 exit 3/`skipped`，均在
`fix-verification/`（含 `sh -n` exit 0）。建议②（调低 rclone 重试让失败更快暴露）未改生产默认，
可用 `RCLONE_RETRIES`/`RCLONE_LOW_LEVEL_RETRIES`/`RCLONE_TIMEOUT` 环境变量按环境设置。
