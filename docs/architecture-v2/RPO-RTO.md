# RPO-RTO —— V2 灾备目标与当前证据边界

目标口径来自主执行文档「阶段 6：生产高可用与灾备」：

| 资产类别 | RPO | RTO |
|---|---|---|
| 核心账务（`money_ledger_entry`、`ledger_account`、`payment_order`、`refund_order`、`settlement_record`、`wallet_account`、`operation_audit`、`security_event`、`payment_callback_inbox`） | **≤ 5 分钟** | **≤ 60 分钟** |
| 普通内容（`content*`、`favorite_*`、`follow_fact`、`notification`、课程/运营/搜索读模型等可重建或不涉资事实） | **≤ 30 分钟** | **≤ 120 分钟** |

主执行文档同时要求：**若基础设施达不到，必须在发布说明中明确降级目标。** 本文第 5 节就是那份降级声明。

## 1. 恢复目标的唯一形态

* 只允许恢复到「**经账本校验的 V2 快照**」：即 `manifest-*.json` 中 `upload_state=ok`、
  sha256 与本地文件一致、且 `scripts/v2/restore-drill.ps1` 的对账项全绿的快照。
* **禁止删除或覆盖资金与审计事实**：`money_ledger_entry` / `operation_audit` / `security_event` /
  `payment_callback_inbox` / `job_run_history` / `import_variance` 都是 append-only 事实，
  恢复动作只能是"回到某时刻的事实集合 + 之后用反向分录纠正"，不允许 `DELETE`/`UPDATE` 余额。
* 不存在"切回旧运行环境"这条恢复路径。旧环境的库、镜像与流量入口在切换后不再受支持。

## 2. 各资产的备份机制

| 资产 | 机制 | 载体 | 状态 |
|---|---|---|---|
| MySQL | 全量逻辑备份（`--single-transaction`，不锁 InnoDB）+ GTID/binlog 位点 + sha256 | `scripts/v2/backup-v2.sh`，每 `BACKUP_INTERVAL_SECONDS`（默认 900s） | 已声明，未运行时验证 |
| MySQL binlog | 主库 `log_bin=ON`、`binlog_format=ROW`、`GTID ON`、`sync_binlog=1`、`expire_logs_days=7` | `docker-v2/mysql/conf.d/my.cnf` | 配置已就绪；**binlog 异地归档未实现** |
| Redis | 仅缓存/热桶/WS 路由，AOF `everysec` 只作重启加速；恢复=重建 | `docker-v2/redis/redis.conf` | 语义明确：不作为恢复依据 |
| RabbitMQ | 队列/交换机/绑定定义（`definitions.json`）+ 未消费消息重放（`event_replay_request`） | quorum queue 本地磁盘 | 定义已固化；**无跨节点副本（RF=1）** |
| Elasticsearch | 不做数据备份，按 `search_index_build_run` 全量重建 | — | 重建路径属 Task 10/13 Java 侧，尚未实现 |
| 对象存储 | 跨故障域副本 + sha256 清单 | `OBJECT_STORAGE_URI` | **未配置生命周期/加密/不可变保留（object lock）** |

## 3. 目标 → 机制 → 当前真实达成情况

「当前」一列描述的是**已交付清单在 staging 的可达上限**，不是期望值。

| # | 目标 | 达成它需要什么 | 当前 | 差距 | 生产必须 |
|---|---|---|---|---|---|
| 1 | 核心账务 RPO ≤ 5min | 5 分钟以内的增量：binlog 实时归档到跨故障域，或托管 PITR | **达不到**。全量间隔 900s 且无 binlog 归档 → 实际 RPO ≈ 15min，且备份容器镜像无 `rclone`/`aws cli`，未上传时脚本以退出码 3 结束（按定义等于没有备份） | 缺增量归档 + 缺跨域副本 | 托管 MySQL PITR（或 binlog 每 ≤1min 同步到跨区桶）+ 对象存储版本化 |
| 2 | 核心账务 RTO ≤ 60min | 快照可在 60min 内取回→导入→对账→开写；有实测数字 | **未验证**。`restore-drill.ps1` 从未跑过真实快照（本机无 Docker daemon、无隔离 MySQL 实例），导入耗时未知 | 缺一次成功演练与耗时基线 | 每月一次 staging 恢复演练并留报告；实测导入耗时 ≤ 目标的一半 |
| 3 | 普通内容 RPO ≤ 30min | 全量备份 ≤30min 一次且成功跨域留存 | **有条件达成**：900s 间隔满足频率要求，但只要 `OBJECT_STORAGE_URI` 为空就不计为可用备份 | 缺对象存储凭据与生命周期策略 | 配置桶 + 版本化 + 生命周期（≥35 天）+ 服务端加密 |
| 4 | 普通内容 RTO ≤ 120min | 同 2，且读模型（搜索/统计）可重建 | 未达到可证明状态；ES 重建路径尚未落地（Task 10） | 缺 `search_index_build_run` 实现 | 索引重建脚本化 + 演练一次全量重建 |
| 5 | 备份不可篡改/不可误删 | 对象存储 WORM/版本化 + 桶策略最小权限 | **达不到**（清单未涉及桶策略） | 完全未配置 | object lock compliance 模式或至少版本化 + 删除保护 + 独立只读凭据 |
| 6 | 中间件层 HA（RTO 的前提） | MySQL 主从/组复制、Redis Sentinel/Cluster、RabbitMQ RF≥3、ES 多节点 | **达不到**。`docker-v2` 全部单副本；`mysql-ha` profile 只是同主机双容器（共享故障域），k8s-v2 不含数据层 | 数据层拓扑未落地 | 托管实例或跨 AZ 多副本，并出具拓扑证据 |
| 7 | 应用层多副本 | 无状态后端 ≥2 副本 + PDB + HPA + 跨 AZ | **达成（清单层）**：k8s staging 2 / production 4，PDB 1/3，HPA 2~4 / 4~12，跨 AZ `DoNotSchedule` | 未在真实集群验证 | 在集群里验证 PSS 放行、ServiceMonitor 生效、NetworkPolicy 不误伤 |
| 8 | 停写能力（故障处置的第一步） | 边缘/应用闸门，且能在窗口内生效 | **部分达成**：compose 形态 nginx 闸门可用（未运行时验证）；k8s 形态依赖 Java 侧读闸门文件 | 缺应用侧闸门实现 | 完成 Java 侧 `WRITE_FROZEN(10007)` 闸门 + `/api/v2/health/ready` 暴露 `writeFrozen` |
| 9 | 资金事实异常的可追溯 | trace/outbox/分录/审计闭环 + 重放授权 | 清单与字段已定义（OBSERVABILITY.md 第 1~3 节） | 指标未实现 | 指标注册与 outbox 租约可观测 |
| 10 | 演练节奏（月度 staging / 季度生产级） | 脚本化 + 证据留存 + 告警跟踪逾期 | **未开始**；`V2RestoreDrillOverdue` 告警已就位（>45 天） | 缺第一次演练 | 首次演练报告进 `audit-evidence/restore-drill/`，季度做一次"生产级"（跨区取回 + 故障注入） |

### 3.1 数据层生产 HA：现状与待决事项（R-03，P0 —— 只能登记，不可伪造证据）

> 对应 2026-10-20 全维度审计 R-03（"数据层（MySQL/Redis/RabbitMQ/ES）生产 HA 零清单零证据"）。
> 本小节是**缺口登记与验收判据**，不是达成声明；任何一项在 `audit-evidence/` 里没有带时间戳的
> 原始命令输出之前，都按"未达成"计。

**现状（2026-10-20，仓库事实）**

* `k8s-v2/` **不包含数据层对象**：没有 StatefulSet/Operator/托管实例清单，只有 `backend-configmap.yaml`
  里写死的三个中间件 DNS 契约名（`mysql-primary.*` / `redis-master.*` / `rabbitmq.*`，见 k8s-v2/README §5）。
* `docker-v2/` 的 MySQL/Redis/RabbitMQ 全部单副本；`mysql-ha` profile 只是**同主机双容器**（共享故障域，
  不算 HA）；RabbitMQ 单节点 quorum 的"多数派=1"没有容错意义；ES 是 `es` profile 单节点。
* 因此第 0 节的核心账务 RPO ≤5min / RTO ≤60min **在中间件层不成立**：数据层单点故障 = 全量停机，
  备份/恢复链路（§2、§3）也尚未在真实环境验证。当前对外只能承诺 §5 的降级目标。
* 2026-10-20 状态：**没有**任何集群/托管实例的拓扑证据、故障切换证据或多副本证据；
  `k8s-v2/README.md` 第 7 节明确记录"未做 apply --dry-run=server、未验证 CRD、未验证 PSS"。

**待决事项（每项都必须有 owner + 前置依赖 + 验收输出，未完成前生产不可用）**

| # | 组件 | 生产目标 | 前置依赖 | 验收命令（原始输出进 audit-evidence） | owner |
|---|---|---|---|---|---|
| HA-1 | MySQL | 托管主从/Group Replication，跨 AZ，半同步或等效 PITR；RPO ≤5min | 托管实例采购或 Operator；跨 AZ 网络；凭据进 KMS；binlog 异地归档/托管 PITR | `SELECT @@gtid_mode, @@sync_binlog, @@innodb_flush_log_at_trx_commit;`；`SHOW REPLICA STATUS\G`（`Replica_IO_Running=Yes`/`Replica_SQL_Running=Yes`/`Seconds_Behind_Source<=300`）；半同步：`SHOW STATUS LIKE 'Rpl_semi_sync%';`；`SHOW BINARY LOG STATUS;`；**故障切换演练**：停止主库→从库提升→写探针恢复，记录切换耗时 | DBA/SRE |
| HA-2 | Redis | Sentinel 或 Cluster（≥3 节点）；V2 语义下所有 key 可重建 | 中间件命名空间 + `feige.v2/tier: middleware` 标签；`SPRING_DATA_REDIS_*` 指向新拓扑 | `redis-cli -p 26379 SENTINEL master <master>`（`num-slaves>=1`、`flags` 无 `s_down`）；或 `redis-cli CLUSTER INFO`（`cluster_state:ok`）+ `INFO replication`；**主节点故障演练**：kill master → 客户端重连成功、P95 抖动记录 | SRE |
| HA-3 | RabbitMQ | ≥3 节点 quorum 集群（RF=3），跨 AZ；队列定义同 `docker-v2/rabbitmq/definitions.json` | 3 节点集群/Operator；Erlang cookie 与 TLS；磁盘 ≥ 队列水位 | `rabbitmqctl cluster_status`（3 节点 running）；`rabbitmqctl list_queues name type quorum`；对每条 `feige.v2.*.queue` 执行 `rabbitmq-queues quorum_status <queue>`（members=3）；**节点停机演练**：停 1 节点后发布/消费不中断、`x-delivery-limit`/DLQ 行为不变 | SRE |
| HA-4 | Elasticsearch | 多节点 + 副本分片（≥1 replica）；索引可全量重建 | ES 集群/托管；`ES_URIS` 指向集群；`search_index_build_run` 重建脚本（当前未实现） | `GET _cluster/health?pretty`（`status: green`、`number_of_nodes>=2`）；`GET _cat/nodes?v`；`GET _cat/shards?v`（主分片均有 replica）；**重建演练**：删索引→全量重建→条数/抽样比对 | 后端负责人 |
| HA-5 | 应用侧接线验证 | 后端在数据层故障切换后自动恢复（readiness 如实 DOWN/UP、无写丢失） | HA-1~HA-4 全部完成；`/api/v2/health/ready`（已实现） | 滚动/切换期间 `GET /api/v2/health/ready` 读数 + `after` 写探针；`docker-v2/monitoring/rules/v2-alerts.yml` 的 `V2Gate*` 门禁逐条核对 | 后端负责人 |

**为什么只登记不修**：数据层拓扑不在本仓库清单能力内（`k8s-v2` 明确不含中间件，`docker-v2` 是单副本
staging 基线）；托管实例、Operator、跨 AZ 网络与凭据都需要仓库外的环境决策与采购。
本仓库能做的只有：登记缺口、给出可复跑的验收命令、在证据缺失时拒绝把 HA 写进发布说明。

**本小节与 §3 第 6 行、§5 第 4 条的关系**：§3 第 6 行是差距总表，§5 第 4 条是解除降级的前置条件；
本小节是把该前置条件展开成"谁、依赖什么、跑什么命令、输出放哪"。三者同时存在不矛盾，改一处要同步另两处。

## 4. RTO 时间预算（核心账务，目标 60 分钟）

| 阶段 | 预算 | 依据/状态 |
|---|---|---|
| 判定 + 停写（关 V2 写入口） | 5min | 告警 → 值班执行闸门；k8s 形态需 ConfigMap 同步 ≤1min |
| 取回快照（跨故障域） | 10min | **未实测**；取决于桶地域与网络 |
| 校验 sha256 + 导入隔离库并跑对账 | 20min | **未实测**；与数据规模线性相关，大库必须提前压测 |
| 切主（把校验过的快照提升为业务库） | 10min | **未演练**；需要 DBA 授权 + binlog 追平 |
| 只读健康检查 + 开写 | 5min | `/api/v2/health/ready`（端点待实现） |
| 余量 | 10min | — |

只要其中任一项"未实测/未演练"，第 2、4、10 行的目标就不能写进对外发布说明当作已达成。

## 5. 降级声明（当前状态下的真实目标）

在中间件仍是单副本、增量归档与首次恢复演练都未完成之前，V2 可承诺的**只是**：

* 核心账务：**RPO ≈ 15 分钟**（全量间隔，且仅当 `upload_state=ok`），**RTO 未知**（未演练）。
* 普通内容：**RPO ≈ 15 分钟**，**RTO 未知**。
* 若对象存储未配置：等同于**无可用备份**（脚本会以退出码 3 明确表达这一点）。

解除降级的前置条件（全部满足才可恢复第 0 节的目标数字）：

1. binlog/PITR 归档到跨故障域，或改托管并打开 PITR；
2. 对象存储加密 + 版本化 + 生命周期 + 独立只读恢复凭据；
3. `restore-drill.ps1` 在 staging 成功跑通一次并留报告（含各阶段实测耗时）；
4. 中间件多副本拓扑证据（MySQL/Redis/RabbitMQ/ES 各自）；
5. 应用侧写闸门与 `/api/v2/health/ready` 上线，停写路径端到端可用。

## 6. 演练节奏与证据要求

| 频率 | 内容 | 证据 |
|---|---|---|
| 每月 | staging 快照恢复 + 账本/租户/内容对账 | `audit-evidence/restore-drill/<UTC 时间戳>/{steps.log, reconcile.tsv, report.md, manifest-used.json}` |
| 每季度 | 生产级：跨区取回 + 故障注入（副本全灭 / MQ 分区 / 回调重放风暴）+ 停写→快照恢复 | 同上 + `audit-evidence/cutover/<时间戳>/transcript.txt` |
| 每次切换前 | `verify-deploy.ps1` + `restore-drill.ps1 -DryRun`（证明对账 SQL 仍是只读） | 门禁输出进发布说明 |
| 每次备份策略变更后 | 至少一次取回校验 | 报告 |

`backup-v2.sh` 与 `restore-drill.ps1` 成功后都会向 Pushgateway 推时效指标
（`v2_backup_last_success_timestamp_seconds`、`v2_restore_drill_last_success_timestamp_seconds`），
因此"演练逾期"和"备份停摆"是**可被告警发现的**，不依赖有人记得。
