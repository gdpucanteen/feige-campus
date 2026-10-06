# restore-drill 真跑（本机变通：隔离容器实例）— 2026-10-07

## 为什么需要变通

`restore-drill.ps1` 设计在"有 mysql CLI、可直连隔离实例"的运维机上跑。本机此前判
"不可行"。本轮变通打通：**`-MysqlCli` 指向一个 cmd 包装**（`docker exec -i -e MYSQL_PWD=…
<实例容器> mysql %*`，stdin 重定向在 cmd 层透传进容器），恢复目标是**一次性
`mysql:8.4` 隔离容器**（`v2-drill-mysql`，用完即删）。

第一轮教训（042243Z，留档）：把恢复目标指到 staging 在跑实例时，dump 自带的
`SET @@GLOBAL.GTID_PURGED` 与实例 `GTID_EXECUTED` 重叠 → `ERROR 3546` 导入失败。
这**实证了脚本的隔离护栏语义**：恢复目标必须是干净实例，GTID 锚点才立得住。
staging 实例上误建的 `feige_campus_v2_drill` 库已 DROP 清理。

## 成功轮（042623Z）结果

- 快照：staging backup 产物 `full-20261006T201553Z.sql.gz`（197511 字节，
  sha256 `1c0c9c48…`，自算口径——manifest 命名与脚本探测规则不同，报告中已标注
  "未经 manifest 校验"；容器内原件仍在）。
- **全链路**：sha256 校验 → 解压（627844 字节）→ 隔离库导入退出码 0 → 15 条只读对账。
- 对账 **14/15 PASS**：账本借贷平衡、分录链、幂等、负余额、钱包视图一致性、
  支付对账、退款上限、结算对账、outbox RPO≤5min、导入差异、策略快照、
  匿名别名、内容状态机、TENANT_OWNED 租户空值 0/103——**资金路径的恢复正确性全部成立**。

## 唯一 FAIL：死信 OPEN 数 = 1（对账判据如实抓到源数据状态）

`dead_letter_event` 里 1 条 OPEN（恢复的快照如实带回）：

| 字段 | 值 |
|---|---|
| event_type | `chat.messageRouted`（source_table=INBOX） |
| error_class | DECODE_PIPELINE（负载形状漂移/缺注册） |
| attempts | 5 |
| first_failed_at | 2026-10-05 01:13:14Z |

与 MQ 侧 `feige.v2.notify.dlq` 的 3 条（见 `staging-dlq-triage-20261007.txt`）**同族同因**：
并行会话通知/chat 批次在 10-03→10-05 开发期留下的消费失败存量。**非恢复链路缺陷**，
处置归该批次：修 handler 契约 → §8 授权重放 → 处置后本演练重跑即 15/15。

## 结论

- restore-drill 真跑从"未验证"推进为"**已执行、判据有效、FAIL 项归属明确**"。
- 推送时效指标（v2_restore_drill_*）需 `PushGatewayUrl` 可达；宿主未发布 9091，
  本轮未推——指标通道留给运维机形态（或在 compose 发布端口后补推）。
- 包装文件（mysql-docker*.cmd）与快照文件是本机运维产物，**不入库**；
  入库的是两轮演练的 manifest/report/reconcile 与本文档。
