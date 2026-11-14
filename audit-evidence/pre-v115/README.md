# V115 之前的 `user_credit` 备份：脚本与本机演练证据（W1-12-P1-001）

这条 P1 的动作本体是**发布窗口内的运维动作**（`V115` 里 `DROP TABLE user_credit` 不可逆），
不能在本机"提前做完"。本轮能做的是把窗口动作变成**一条命令 + 可自证的四条判据**，
并在本机真跑一遍（含"表已不存在"与"表还在"两条路径）。

## 1. 产物

| 文件 | 是什么 |
|---|---|
| `scripts/v2/dump-user-credit.ps1` | 窗口内执行：只读、只走 `docker exec`、不连宿主端口 |
| `audit-evidence/pre-v115/user_credit-20261110-063300.skip.txt` | 本机实际库（`feige_campus_v2`）的 SKIP 证据：V115 已执行，表不存在 |
| `audit-evidence/pre-v115/drill/user_credit-20261110-063327.sql.gz` | 演练库（3 行假数据）的真实 dump |
| `audit-evidence/pre-v115/drill/user_credit-20261110-063327.sql.gz.txt` | sidecar：字节数、行数锚点、`CREATE TABLE` 计数、sha256 |

## 2. 脚本的四条判据（缺一条即非零退出）

1. 表不存在 → **显式 SKIP** 并落 `.skip.txt`（不是"备份成功"）；
2. 表存在 → dump 内 `CREATE TABLE` 恰好 1 条（0 条 = 空 dump，`backup-v2.sh` 那次 20 字节事故就是这个形状）；
3. 导出文件 ≥ 512 字节，并落 sha256 与 dump 前 `COUNT(*)` 锚点；
4. 退出码：0 成功/SKIP、2 环境不满足、3 校验不符、4 dump 失败。

## 3. 本机演练（2026-11-10，容器 `feige-v2-mysql`）

| 路径 | 做法 | 结果 |
|---|---|---|
| 真实库（表已不在） | 直接跑默认参数 | `SKIP`，退出 0，落 `.skip.txt` |
| 造表路径 | 临时库 `feige_credit_script_drill` + 3 行（88/92/75） | `OK`，742 字节，`CREATE TABLE` = 1，锚点 rows=3 |
| 可恢复性 | 把 dump 灌进新库 `feige_credit_restore_drill` 再查 | `COUNT(*)=3、SUM(score)=255`（与 88+92+75 一致） |

演练用的两个临时库与容器内 `/tmp` 临时文件已删除（`SHOW DATABASES` 复核：只剩 `feige_campus_v2`、
`feige_campus_v2_drill`、`feige_mig_test` 等既有库）。

## 4. 演练抓到的真问题（不真跑就发现不了）

第一版脚本没带 `--set-gtid-purged=OFF`，把 dump 灌回**同一个实例**时直接失败：

```
ERROR 3546 (HY000) at line 24: @@GLOBAL.GTID_PURGED cannot be changed:
the added gtid set must not overlap with @@GLOBAL.GTID_EXECUTED
```

含义：mysqldump 默认把 `SET @@GLOBAL.GTID_PURGED` 写进 dump，这只对"恢复到一个全新实例"成立；
本场景是**在线上同一实例里救一张表**，带 GTID 头反而让恢复路径走不通。加 `--set-gtid-purged=OFF` 后
（dump 742 字节 vs 原 887 字节）恢复一次通过。

## 5. 发布窗口的动作（照做即可）

```powershell
pwsh scripts/v2/dump-user-credit.ps1            # 默认容器 feige-v2-mysql / 库 feige_campus_v2
```

判据：退出码 0，且 `.skip.txt`（表已不在）或 `.sql.gz` + sidecar（表还在，`CREATE TABLE`=1、sha256 已落）。
把这两个文件连同输出一起进发布记录；窗口内**先备份、再跑 V115**，顺序反了就等于没备份。
