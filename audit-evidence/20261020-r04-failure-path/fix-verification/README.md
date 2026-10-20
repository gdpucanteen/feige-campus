# R-04 上传失败语义修复 + 复测（2026-10-20，Lead）

## 为什么改

上一轮失败路径实测（`../README.md`）发现：`OBJECT_STORAGE_URI` 指向不可达端点时
`backup-v2.sh` **exit=5 且不写 manifest**——rclone 临时错误在 `set -eu` 下直接终止脚本，
`:213-225`（写 manifest）与 `:234-237`（非 ok → 打印"不计为可用备份" + exit 3）都执行不到，
与 runbook/脚本头注释承诺的"exit 3 = 不计为可用备份"不一致。

## 改动（`scripts/v2/backup-v2.sh`）

1. 上传分支命令放进 `if ! { case ... esac; }; then` 兜底：失败时置 `UPLOAD_STATE=failed`
   并打印 `FATAL: 上传到对象存储失败（TOOL=… uri=…）——本地产物保留，本轮不计为可用备份`；
   读回比对只在 `UPLOAD_STATE != failed` 时执行；
2. 脚本头注释更新：**exit 3 覆盖 skipped / mismatch / failed 三种"未成功上传"**，不再只写 skipped/mismatch；
3. 不改变成功路径行为、不改变 rclone 重试默认值（生产仍保留重试；失败耗时可用
   `RCLONE_RETRIES`/`RCLONE_LOW_LEVEL_RETRIES`/`RCLONE_TIMEOUT` 环境变量调节）。

## 复测（本目录原始日志）

`docker run --rm --network feige-v2-net … feige-v2-backup:8.4-rclone sh /opt/v2/backup-v2.sh`

| 场景 | 修复前 | 修复后（本轮实测） | 证据 |
|---|---|---|---|
| 成功（rclone local backend，读回比对 ok） | exit 0 / `upload_state=ok` | **exit 0 / upload_state=ok**（无回归） | `run-success-after-fix.log` |
| 上传失败（`s3://no-such-bucket/drill/` + endpoint 127.0.0.1:1，rclone 1 次重试） | exit 5、无 manifest | **exit 3、manifest `upload_state=failed`、日志 FATAL + "不计为可用备份"、未推 last_success** | `run-failure-after-fix.log` |
| 未配置（OBJECT_STORAGE_URI 空） | exit 3 / `skipped` | **exit 3 / upload_state=skipped**（不变） | `run-skipped-after-fix.log` |

- `sh -n` 语法检查：**exit 0**（`sh-n-syntax.log` 为空即无输出）。
- `run-meta.txt`：HEAD、三个退出码。
- 失败轮在调低重试后约 3 秒结束（修复前同类场景约 11 分钟）；生产默认重试策略未改。

## 边界

- 仍是本机 Docker + 只读 staging MySQL dump + `127.0.0.1:1` 不可达端点（无外部网络依赖，可复现）；
- 未覆盖真实云桶的 DNS/TLS/403/凭据错误、网络分区、远端恢复；
- `upload_state=mismatch` 分支仍无法单次注入（脚本同进程 upload→readback 无篡改窗口），保持静态代码路径证据；
- 该修复是脚本行为变更，已在三路径（成功/失败/未配置）复测；未在 staging 备份循环整栈重建验证。
