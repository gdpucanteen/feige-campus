# 2026-10-20 R-04 续：对象存储 S3 协议上传/回读实测（rclone serve s3 端点）

任务：Team task-20 —— 在 R-04「备份镜像补齐 rclone + 本地 rclone local backend 上传已通」基础上，
补一层 **S3 协议**实测：用已构建的 `feige-v2-backup:8.4-rclone`（rclone v1.75.2 + mysqldump）起
`rclone serve s3` 作为端点，跑 `scripts/v2/backup-v2.sh` 走 `s3://` remote，验证**上传 + 回读
sha256 + manifest `upload_state=ok`**。
执行者：data-config-audit-2；执行时间 2026-10-20 08:48–08:51（+08:00）。
约束遵守：只读 dump 现网 staging MySQL（`feige_v2_backup` 账号）、未改仓库源码、未跑 mvn、未 git commit；
所有临时容器/卷/目录已清理（见 `cleanup.log`）。

> **结论先行**：S3 协议路径（SigV4 认证的 PUT + GET 回读）在备份镜像内**实测通过**：
> `backup-v2.sh` exit=0，日志"已上传 … 并读回比对通过"，manifest `upload_state=ok`；
> 独立用 `rclone hashsum sha256 --download` 从 S3 端点取回对象复算 sha256，与本地/远端 sidecar
> 校验和四方一致（`4a226ca3…6448f3`，253406 字节）。
> **但这仍是同主机 `rclone serve s3` 替身，不是真实云桶/跨故障域/WORM**（边界见 §6）。

## 1. 环境与前置（现场快照）

| 项 | 值 |
|---|---|
| 备份镜像 | `feige-v2-backup:8.4-rclone`（按 `docker-v2/backup/Dockerfile` 构建，`mysql:8.4` + rclone 静态二进制） |
| rclone | `v1.75.2`（`rclone-version.txt`；`serve s3` 该版本可用，属 Experimental） |
| DB | 运行中的 staging 容器 `feige-v2-mysql`（网络 `feige-v2-net`，`feige_campus_v2`，148 张基表） |
| DB 账号 | `feige_v2_backup`（只读导出 + `RELOAD`/`REPLICATION CLIENT`，口令经 `MYSQL_PWD` 从 `docker-v2/.env` 注入，未落日志） |
| S3 端点 | 容器 `r04-s3`：`--entrypoint rclone … serve s3 /data --addr :9000 --auth-key <access>,<secret>`，同一 `feige-v2-net` |
| 数据卷 | `r04-s3-data`（S3 端点存储）、`r04-backup-out`（`BACKUP_ROOT=/backup`）——均为匿名临时卷，用后删除 |
| 客户端配置 | `rclone.conf`（只读挂载到 `/config`）：`[s3] type=s3 provider=Minio endpoint=http://r04-s3:9000 force_path_style=true no_check_bucket=true`（凭据已 redact 存档） |

## 2. 复现命令（凭据已 redact）

```bash
# 1) S3 端点
docker run -d --name r04-s3 --network feige-v2-net -v r04-s3-data:/data \
  --entrypoint rclone feige-v2-backup:8.4-rclone \
  serve s3 /data --addr :9000 --auth-key "<ACCESS>,<SECRET>" --vfs-cache-mode off

# 2) rclone.conf（本地测试凭据，redacted 版见 rclone.conf.redacted）
#    [s3] type=s3 provider=Minio endpoint=http://r04-s3:9000 force_path_style=true no_check_bucket=true

# 3) 建桶 + 备份主流程（只读 dump；OBJECT_STORAGE_URI=s3://… 按任务口径）
docker run --rm --network feige-v2-net -v "$PWD/scripts/v2:/opt/v2:ro" -v "<tmp>:/config:ro" \
  -v r04-backup-out:/backup \
  -e MYSQL_HOST=mysql -e MYSQL_PORT=3306 -e MYSQL_DATABASE=feige_campus_v2 \
  -e MYSQL_USER=feige_v2_backup -e MYSQL_PWD="<from docker-v2/.env>" -e BACKUP_ROOT=/backup \
  -e OBJECT_STORAGE_URI=s3://feige-backup/drill/ -e OBJECT_STORAGE_TOOL=rclone \
  -e RCLONE_CONFIG=/config/rclone.conf -e KEEP_LOCAL_WHEN_REMOTE_OK=true -e PUSH_GATEWAY_URL= \
  --entrypoint sh feige-v2-backup:8.4-rclone -c 'sh /opt/v2/backup-v2.sh'
```

## 3. 第一次尝试失败（如实记录）与根因

第一次按上述命令（`rclone.conf` 未加 `no_check_bucket`）运行，**备份脚本 exit=6**，上传阶段失败：

```
ERROR : full-20261020T004851Z.sql.gz: Failed to copy: failed to prepare upload:
operation error S3: CreateBucket, https response error StatusCode: 409,
RequestID: …, BucketAlreadyExists: BucketAlreadyExists
```

- 现象：本地全量 dump 已完成并对账通过（148/148 表、253408 字节），但 `rclone copyto` 在
  "prepare upload" 阶段对**已存在的桶**发起 `CreateBucket`，`rclone serve s3` 返回 409
  `BucketAlreadyExists`，rclone 客户端视为致命错误（不重试）→ 脚本按设计 `exit 6`（不计为可用备份）。
- 根因：rclone s3 客户端默认会"检查/创建目标桶"；真实云 S3 对"桶已存在且归你所有"通常容忍，
  但 `rclone serve s3`（Experimental）对该 CreateBucket 返回 409。这是**端点替身的行为差异**，
  不是 backup-v2.sh 的缺陷，也不是桶权限问题。
- 处置：**只改客户端配置**（不改仓库源码）——rclone s3 backend 增加 `no_check_bucket = true`
  （官方选项："don't attempt to check the bucket exists or create it"）。随后同一命令通过。
- ⚠ **生产不要照抄这一项**：真实云桶上应保留默认桶检查（桶名写错/权限缺失要 fail-fast）；
  `no_check_bucket=true` 仅是为了适配本地 `rclone serve s3` 替身。生产 rclone.conf 建议：
  `type=s3 provider=<云厂商> endpoint=<官方端点> access_key_id/secret_access_key=<KMS> region=<实际> force_path_style=<按厂商>`，不加 `no_check_bucket`。
- 第 1 次尝试的完整控制台记录保留在 `backup-run-console-failed-1.log`（本地 dump 产物残留在临时卷，
  已随卷删除）。

## 4. 第二次运行结果（成功）

`backup-v2-run.log`（原始输出）：

```
[00:49:32] 备份开始：mysql:3306/feige_campus_v2 -> /backup/v2/full-20261020T004932Z.sql.gz
[00:49:33] PITR 锚点：GTID 集 d8c0302b-b552-11f1-b83e-9e7b39dcccd4:1-5080
[00:49:33] 全量对账通过：148/148 张表，产物进入压缩与校验
[00:49:33] 全量完成：253406 字节 / 148 张表 sha256=4a226ca3a7a6c06ac3df928abf13656124f2ede038e36d4c396c056f176448f3
[00:49:33] 已上传 s3://feige-backup/drill/full-20261020T004932Z.sql.gz（跨故障域）并读回比对通过
           sha256=4a226ca3a7a6c06ac3df928abf13656124f2ede038e36d4c396c056f176448f3 bytes=253406
[00:49:33] 结果：OK（本地产物 + 跨故障域副本 + manifest）
```

`BACKUP_EXIT=0`。manifest（`manifest.json`，从 `r04-backup-out` 卷原样拷出）关键字段：

```json
{
  "schema": "feige.v2.backup.manifest/1",
  "database": "feige_campus_v2",
  "created_at_utc": "20261020T004932Z",
  "dump_file": "full-20261020T004932Z.sql.gz",
  "size_bytes": 253406,
  "sha256": "4a226ca3a7a6c06ac3df928abf13656124f2ede038e36d4c396c056f176448f3",
  "binlog_position_file": "full-20261020T004932Z.binlog-pos.txt",
  "object_storage_uri": "s3://feige-backup/drill/",
  "upload_state": "ok"
}
```

说明：`backup-v2.sh` 的"已上传…并读回比对通过"分支本身就做了一次**远端 sidecar 校验和 + 远端文件大小**
回读比对（脚本内 `rclone cat remote.sha256` + `rclone ls remote.dump`）；下面 §5 再做**独立**复核。

## 5. 独立复核（不依赖脚本自证）

| 检查 | 命令 | 结果 |
|---|---|---|
| 远端对象清单 | `rclone ls s3:feige-backup/drill` | `253406 full-20261020T004932Z.sql.gz`、`95 full-20261020T004932Z.sql.gz.sha256`（`remote-ls.txt`） |
| 远端 sidecar 校验和 | `rclone cat s3:…/full-….sql.gz.sha256` | `4a226ca3a7a6c06ac3df928abf13656124f2ede038e36d4c396c056f176448f3`（`remote-sha256-file.txt`） |
| 远端对象重新下载后独立复算 | `rclone hashsum sha256 --download s3:…/full-….sql.gz` | 同 sha256（`remote-hashsum-sha256.txt`） |
| 本地 `.sha256` sidecar | 读 `r04-backup-out` 卷 | 同 sha256（`local-sha256.txt`） |
| 本地重新复算 | `sha256sum` + `wc -c` | 同 sha256 / `253406` 字节（`local-recomputed-sha256.txt`） |
| 远端总量 | `rclone size s3:feige-backup/drill` | 2 objects / 253501 字节 = 253406 + 95（`remote-size.txt`） |

即：**本地复算 = 本地 sidecar = manifest = 远端 sidecar = 远端下载复算**，四方一致；
`upload_state=ok`，`object_storage_uri=s3://feige-backup/drill/`。

附：`rclone sha256sum` 在 v1.75.2 不存在（`remote-sha256sum-command-unsupported.txt` 保留了该报错），
正确命令是 `rclone hashsum sha256 --download`——已按后者完成独立复核。

## 6. 结论与边界（不得外推）

**已证实（本次）**：
1. 备份镜像内 rclone 的 **S3 协议客户端路径可用**：SigV4 认证（`--auth-key`）、路径风格寻址、
   PUT 上传（dump + `.sha256` sidecar）、GET 回读、清单/大小校验全部跑通；
2. `backup-v2.sh` 的 rclone 上传分支在 `OBJECT_STORAGE_URI=s3://…` 口径下**真实执行并成功**
   （此前 R-04 只有"镜像含工具 + local backend 上传"证据）；
3. 脚本自证（exit=0 + 读回比对日志）与独立复核（下载后复算 sha256）一致，manifest 语义正确。

**未证实 / 不可外推（外部环境项，仍需另做）**：
1. **不是真实云桶**：`rclone serve s3` 是同主机、Experimental、本地磁盘替身；**不构成跨故障域**
   （同机同盘，主机/磁盘故障即丢），不验证云厂商 SigV4/权限策略/网络出口/配额/限速；
2. **不验证对象存储耐久性**：无版本化、无 object lock/WORM、无生命周期、无服务端加密、
   无独立只读恢复凭据——这些是 RPO-RTO §3 的独立待办（R-04 原始缺口的一部分）；
3. **不验证恢复端**：本次只做"备份上传 + 回读哈希"，没有从远端桶取回快照做 `restore-drill`
   导入；恢复演练仍是独立缺口；
4. 生产 rclone.conf 不应带 `no_check_bucket=true`（见 §3），且凭据应经 KMS 注入；
5. DB 侧为**只读 dump**（`--single-transaction`，148/148 表），脚本按设计尝试 `FLUSH BINARY LOGS`
   （备份账号具 RELOAD 权限；属服务端日志切分，不改业务数据）；未对业务库做任何写操作。

## 7. 清理

`cleanup.log`：`docker stop/rm r04-s3`、删除卷 `r04-s3-data` / `r04-backup-out`、删除临时目录
（含 rclone.conf），并确认 `docker ps -a` 无 `r04-*` 容器、`docker volume ls` 无 `r04-*` 卷。
证据目录之外**没有**残留容器/卷/临时文件。

## 8. 证据文件清单

| 文件 | 内容 |
|---|---|
| `backup-v2-run.log` | 成功轮 backup-v2.sh 完整 stdout |
| `backup-run-console-failed-1.log` | 第 1 次失败轮控制台记录（CreateBucket 409） |
| `manifest.json` | 成功轮 manifest（`upload_state=ok`） |
| `local-sha256.txt` / `local-recomputed-sha256.txt` / `local-volume-listing.txt` | 本地 sidecar / 复算 / 卷内清单 |
| `remote-ls.txt` / `remote-sha256-file.txt` / `remote-hashsum-sha256.txt` / `remote-size.txt` | 远端独立复核 |
| `remote-sha256sum-command-unsupported.txt` | `rclone sha256sum` 不存在（命令纠偏证据） |
| `rclone-version.txt` / `rclone.conf.redacted` | 工具版本 / 客户端配置（凭据已 redact） |
| `cleanup.log` | 容器/卷/临时目录清理记录 |
