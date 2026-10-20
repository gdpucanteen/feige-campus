# R-04 备份镜像实测证据（2026-10-20）

依据：`audit-report/report-source.md` R-04 / P0-4「跨故障域备份按设计不成立：备份容器镜像内无
rclone/aws/gsutil，OBJECT_STORAGE_URI 留空时 backup-v2.sh 恒 exit 3」。

**证据边界**：本目录证明"镜像能构建 + rclone 工具链存在 + backup-v2.sh 的上传/回读分支真的执行
并以 exit 0 收尾 + 产物 sha256 三方一致"。**没有**连真实 S3/OSS/GCS 端点（本机无桶/凭据），
上传目标是 rclone 的 local backend（容器内 `/remote` 卷）——它验证的是"缺工具导致上传分支永不生效"
这一缺陷已消除，不替代真实对象存储的跨故障域验收。

## 1. 构建过程中发现并修复的两个真 bug（关键）

并行会话在 HEAD `bf3f92fc` 里提交的 `docker-v2/backup/Dockerfile` **实际构建不通过**，本会话实测：
1. **`unzip` 目录名写死**：zip 内目录是 `rclone-v1.75.2-linux-amd64/`（带版本号），不是
   `rclone-current-linux-amd64/`，`unzip -j ".../rclone"` 报 `filename not matched` → exit 11。
   修法：通配 `unzip -j <zip> "*/rclone"`（构建参数升级不再断）。
2. **构建参数名 `RCLONE_VERSION` 与 rclone 的环境变量映射冲突**：Docker ARG 会作为 env 传入 RUN，
   rclone 把任何 `RCLONE_*` 映射成 flag（`RCLONE_VERSION` → `--version`），于是
   `rclone version` 直接 `CRITICAL: invalid argument "current" for "--version"`。
   修法：改名为 `RCLONE_ZIP_VERSION` 并在调用前 `unset`。

修后 `docker build` 成功；日志见 `docker-build-success-20261020.log`，两个失败现场见
`docker-build-fail1-versioned-unzip.log`、`docker-build-fail2-rclone-env-collision.log`。

## 2. 镜像工具链 smoke

```text
rclone v1.75.2
- os/version: oracle 9.8 (64 bit)
- go/version: go1.26.9
- os/arch: amd64
mysqldump  Ver 8.4.11 for Linux on x86_64 (MySQL Community Server - GPL)
```

注意：mysql:8.4 基座**不含 `mysqlbinlog`**（只有 mysql/mysqldump/mysqladmin/mysqlsh）。备份脚本
不依赖 mysqlbinlog（PITR 重放在恢复侧按 `V2-RECOVERY-DRILL.md` 口径执行）；不要把"基座保留
mysqlbinlog"写进发布材料。

## 3. 真跑 backup-v2.sh（上传+回读分支）

命令（口令经 env 注入，不落命令行/镜像层；/remote 为 rclone local backend 卷）：

```bash
docker run --rm --network feige-v2-net \
  -e MYSQL_HOST=mysql -e MYSQL_PORT=3306 -e MYSQL_DATABASE=feige_campus_v2 \
  -e MYSQL_USER=feige_v2_backup -e MYSQL_PWD=*** \
  -e BACKUP_ROOT=/backup -e OBJECT_STORAGE_URI=/remote/backup -e OBJECT_STORAGE_TOOL=rclone \
  -v <repo>/tmp/r04-backup:/backup -v <repo>/tmp/r04-remote:/remote \
  -v <repo>/scripts/v2:/opt/v2:ro \
  feige-v2-backup:8.4-rclone sh /opt/v2/backup-v2.sh
```

实测输出（完整见 `backup-run-20261020.log`）：

```text
[23:29:09] 备份开始：mysql:3306/feige_campus_v2 -> /backup/v2/full-20261019T232909Z.sql.gz
[23:29:10] PITR 锚点：GTID 集 d8c0302b-...:1-5078
[23:29:10] 全量对账通过：148/148 张表，产物进入压缩与校验
[23:29:10] 全量完成：254260 字节 / 148 张表 sha256=089dc27b...
[23:29:10] 已上传 /remote/backup/full-20261019T232909Z.sql.gz（跨故障域）并读回比对通过
           sha256=089dc27b... bytes=254260
[23:29:10] 结果：OK（本地产物 + 跨故障域副本 + manifest）
BACKUP_EXIT=0
```

三方 sha256 一致性断言（`hash-and-manifest-20261020.txt`）：

| 来源 | sha256 |
|---|---|
| 本地产物 `full-*.sql.gz` | `089dc27b2fc7f15e7918ba5e40f98980ff9f5f29baadd94aad2bd3dca831649f` |
| rclone 远端 `/remote/backup/full-*.sql.gz` | 同上 |
| 本地 `.sha256` 文件 | 同上 |

manifest：`upload_state=ok`、`size_bytes=254260`、`object_storage_uri=/remote/backup`
（rclone 无 config 时的 NOTICE 已在日志中，local backend 不需要配置，不构成缺陷）。
远端回读由镜像内 rclone 再次 `ls/cat` 验证：`remote-readback-20261020.log`。

## 4. 未闭环/边界

1. 真实对象存储（S3/OSS/GCS）端点、凭据、跨区域桶未接 → RPO 的"跨故障域"实体证据仍待 staging 注入。
2. `docker compose up backup` 的守护循环（backup-loop.sh + Pushgateway 指标）未在本轮整栈重建验证；
   只验证了单次脚本调用。镜像与 compose 的 build 配置已对齐（`docker compose config` 断言由
   verify-deploy 覆盖）。
3. 备份保留期/本地卷清理、恢复演练对新产物的取用（restore-drill 按 manifest 定位）未在本轮重跑；
   closure 的 recovery-drill 用的是它自己的隔离实例（见 `audit-evidence/closure/20261020-r08-rerun/`）。
