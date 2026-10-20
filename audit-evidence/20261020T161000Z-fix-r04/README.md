# FIX-04（R-04）本地 MinIO 备份演练闭环——执行证据

时点：2026-10-20 16:01–16:12 CST；范围：仅本地 docker-v2 compose staging + 一次性演练 MySQL（127.0.0.1:3308，已销毁）。

## 结论：闭环通过

备份（mysqldump 全量）→ 上传本地 MinIO → 远端 sha256/bytes 双比对 → 拉回 → 隔离实例恢复 → 15 条对账 SQL 全跑通，端到端成立。

## 1. backup 镜像构建

`docker build -f docker-v2\backup\Dockerfile -t feige-v2-backup:8.4-rclone docker-v2\backup`：成功（mysql:8.4 基座 + microdnf curl/unzip + rclone 官方静态二进制）。构建日志：backup-image-build.log。rclone 版本在镜像内实测可用（上传/读回命令全部真实执行）。

## 2. 备份执行（一次性容器，不碰 loop 服务）

- 凭据：compose 网络内 MySQL `feige_v2_backup` / 应用口令（经 MYSQL_PWD env 注入，不落命令行）。
- MinIO：本地端点 http://minio:9000，桶 `feige-v2-backup-drill`，凭据经 rclone.conf 挂载（不进镜像层）。
- 产物：full-20261020T080230Z.sql.gz（253285 字节，148/148 张表对账通过），sha256=6c8822c51c261876aaef4fd5820431c4f4e72ceeeccc46ff87fd32bb68b3cfb4。
- 上传：UPLOAD_STATE=ok，远端读回 sha256+bytes 双比对一致（脚本内建逻辑 backup-v2.sh:212-233）。
- manifest：manifest-20261020T080230Z.json（upload_state=ok）。

## 3. 拉回与恢复验证

- 从 MinIO rclone copyto 拉回 dump+.sha256，本地 sha256 复核一致、gzip -t 通过。
- 恢复：restore-drill.ps1 跑在一次性 MySQL（127.0.0.1:3308，root/drill_root_pwd，演练后已销毁）；dump 内 `feige_campus_v2` 反引号引用自动改写为 `feige_campus_v2_drill`，导入退出码 0，148 表全部落入隔离库。
- 15 条只读对账 SQL：14 项直接 PASS；1 项（业务事件重复入账）首轮因本机临时文件锁瞬时 ERR，重跑=0 PASS；死信 OPEN=4 与源库实测一致（备份忠实恢复，非恢复损坏）。
- 证据：restore-report/20261020T160619Z/{report.md,reconcile.tsv,manifest.json}。

## 4. R-49 三键占位说明（生产侧待用户注入）

生产跨故障域对象存储凭据待用户提供，**本地演练未填任何生产值**。三键位置：`docker-v2/.env`（compose backup 服务 environment 映射）：

| 键 | 用途 | 本轮本地值（仅演练） |
|---|---|---|
| OBJECT_STORAGE_URI | rclone S3 远端路径（例：s3://bucket/prefix/） | minio:feige-v2-backup-drill（本地桶，已 purged） |
| OBJECT_STORAGE_ACCESS_KEY | S3 access key id | 本地 MinIO root user（rclone.conf 挂载，不进镜像） |
| OBJECT_STORAGE_SECRET_KEY | S3 secret key | 本地 MinIO root password（同上） |

注意：backup-v2.sh 的 rclone 分支只消费 OBJECT_STORAGE_URI（凭据走 rclone.conf）；ACCESS_KEY/SECRET_KEY 仅 aws/gsutil 分支使用。生产注入时按部署机 rclone remote 配置为准。

## 5. 已知坑记录（本轮实测）

- root 口令漂移：容器 env MYSQL_ROOT_PASSWORD=smoke_root_... 但实际 auth 1045——隔离库创建只能在自带 root 的一次性演练实例上做，staging MySQL 上无任何账号有 CREATE DATABASE 权限。
- rclone 内联 backend 参数在 PowerShell 传参会把 endpoint 拆坏（"Custom endpoint `http`"）——用 rclone.conf 挂载而非 `:s3,...:` 内联语法。
- PowerShell -v 挂载必须绝对路径。

## 6. 清理确认

- 测试桶 feige-v2-backup-drill：rclone purge（仅剩 feige-v2-media 业务桶）。
- 演练 MySQL feige-v2-drill-mysql：已 docker rm -f。
- 源库 feige_campus_v2：未写（只读 mysqldump + 对账 SELECT）。

## 文件清单

- backup-image-build.log：镜像构建
- bucket-setup.txt：MinIO 建桶
- backup-run.txt：备份+上传+比对全流程输出
- manifest-content.txt / manifest-files.txt：manifest 实证
- pullback-verify.txt：拉回 sha256 复核
- restore-drill-run.txt：restore-drill.ps1 全程
- restore-reconcile-followup.txt：对账重跑+源库对照
- cleanup.txt：清理确认
- local-backup-out/v2/：本地产物（dump/sha256/manifest）
- restore-report/20261020T160619Z/：恢复演练报告
- rclone-conf/rclone.conf：本地 rclone 配置（含本地凭据，随证据归档）
