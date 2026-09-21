# docker-v2 —— 肥哥校园 V2 运行环境清单

对应 `docs/FEIGE-CAMPUS-V2-MASTER-EXECUTION-PLAN.md` 附录 B **Task 13（观测、限流、配置和发布平台）**
中与 Java 源码无关的部署资产。本目录 **不引用、不挂载、不代理任何旧运行环境的服务名、路由或库名**。

## 1. 这套清单是什么 / 不是什么

| | 说明 |
|---|---|
| 是 | V2 一次性切换后的**唯一**运行环境：`server-v2` 构建的单一后端镜像 + nginx 边缘 + 中间件 + 监控 + 备份 |
| 是 | 停写/开写的**边缘闸门**实现（写方法在 nginx 层被拒，读路径始终可用） |
| 不是 | 蓝绿/灰度/影子流量设施。本目录没有任何按比例分流配置，也没有指向其他运行环境的 upstream |
| 不是 | 生产高可用证明。中间件在本清单里是**单副本**，见第 3 节 |
| 不是 | 旧数据的迁移入口。历史数据只经离线 ETL 进入 `feige_campus_v2`（Task 14） |

## 2. 文件与职责

```
docker-v2/
├── docker-compose.yml          编排：backend/nginx/mysql/redis/rabbitmq/监控/备份（+ es、mysql-ha profile）
├── .env.example                变量模板（只有占位符；真实值走 Secret/KMS）
├── backend/Dockerfile          多阶段构建，只 COPY server-v2/**，产物 feige-campus-v2.jar
├── mysql/conf.d/my.cnf         主库：ROW binlog + GTID + 双一（账本持久性前提）
├── mysql/primary/init/         feige_v2_app / feige_v2_ro / feige_v2_backup / replicator 授权脚本
├── mysql/replica/              profile mysql-ha：副本配置 + CHANGE REPLICATION SOURCE 脚本
├── redis/redis.conf            仅缓存语义：AOF 是优化不是恢复依据
├── rabbitmq/definitions.json   V2 队列唯一事实来源（quorum + 每类 DLQ）
├── rabbitmq/rabbitmq.conf      水位 + 加载定义 + prometheus 插件端点
├── nginx/nginx.conf            V2 唯一入口：分层限流 + 写闸门 + WS + 回调 IP 白名单
├── nginx/includes/             proxy.inc（变量化 proxy_pass）、callback-ip.inc（fail-closed）
├── nginx/gate/                 write-enabled（存在=开写）/ nginx-health（只读探针文件）
├── monitoring/                 prometheus.yml + rules/v2-alerts.yml + alertmanager.yml + grafana 供给
└── backup/backup-loop.sh       周期调用 scripts/v2/backup-v2.sh
```

## 3. HA 目标声明（必须读，别跳）

| 组件 | 本清单实际形态 | 生产目标（必须替换成什么） |
|---|---|---|
| MySQL | 单副本；`mysql-ha` profile 可拉起一台**同主机**副本 | 托管主从或 Group Replication，跨 AZ；副本 `super_read_only`；备份走跨故障域对象存储。**同主机双容器共享故障域，不算 HA** |
| Redis | 单实例 + AOF | Redis Sentinel/Cluster 或托管版；V2 语义上所有 key 可重建，因此优先保证**可用性**而非数据完整性 |
| RabbitMQ | 单节点 quorum queue（多数派=1） | ≥3 节点 quorum 集群（RF=3），跨 AZ；本清单的队列参数与集群数量无关，可直接沿用 |
| Elasticsearch | `es` profile 单节点 | 多节点 + 副本分片；索引可由 `search_index_build_run` 全量重建，故备份优先级最低 |
| 后端 | `deploy.replicas: 2` + `--scale backend=2`；nginx 用 resolver 逐请求解析 | k8s-v2 多副本 + HPA + PDB（见 `k8s-v2/README.md`） |

> 任何"已达生产 HA"的表述都是不成立的：本目录连一次 `docker compose up` 都还没跑过（见第 8 节验证记录）。

## 4. 快速开始（staging）

```bash
cp docker-v2/.env.example docker-v2/.env      # 填占位符，值来自 KMS，不进 Git
mkdir -p docker-v2/logs/mysql docker-v2/nginx/ssl   # ssl 放 fullchain.pem / privkey.pem
install -d -o 999 -g 999 docker-v2/logs/mysql       # 否则慢日志被静默禁用

docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env config -q
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env up -d --scale backend=2
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env --profile es up -d   # 需要搜索时
```

首次启动时 Flyway 在 `feige_campus_v2` 上从空库建 full schema（`server-v2/feige-bootstrap` 的 V1~V7），
**不会**连接任何旧库。切换窗口的执行编排在 `scripts/v2/blue-green-deploy.ps1`。

## 5. 写入口闸门（停写 / 开写）

闸门状态 = `docker-v2/nginx/gate/write-enabled` 是否存在（`nginx.conf` 里用 `if (!-f ...)` 判定）。

```bash
# 停写（读请求不受影响，写方法返回 503 + {"code":10007,"errorCode":"WRITE_FROZEN"}）
docker compose -f docker-v2/docker-compose.yml exec nginx \
  sh -c 'rm -f /etc/nginx/gate/write-enabled && nginx -s reload'

# 确认闸门已生效：写探测应返回 503，GET /api/v2/health/ready 应返回 200
curl -sS -o /dev/null -w '%{http_code}\n' -X POST https://<host>/api/v2/health/ready
curl -sS https://<host>/api/v2/health/ready | head -c 200

# 开写（仅在迁移校验 + readiness 全绿之后）
docker compose -f docker-v2/docker-compose.yml exec nginx \
  sh -c 'printf open > /etc/nginx/gate/write-enabled && nginx -s reload'
```

`GET` 响应头 `X-V2-Write-Gate: open|frozen` 可直接判定当前状态，不需要猜测。

## 6. RabbitMQ quorum 队列与参数变更维护窗口

队列名唯一来源：`server-v2/feige-contracts/src/main/java/com/feige/v2/contracts/event/EventKind.java` 的
`queueName()` → `feige.v2.{money,trade,notify,search,cache,stats,ai,job}.queue`，
外加每类一个 `feige.v2.<category>.dlq`。全部 `x-queue-type=quorum`；
`money/trade/job` 三个队列额外开 `x-single-active-consumer=true`（保证同一事件不被多副本并发消费）。
V2 队列**不设 TTL**：过期即静默丢消息，与"资金与交易事件不得丢失"的口径冲突；
重试由 `x-delivery-limit` 触发 dead-letter，落到 DLQ 并同时写 `dead_letter_event` 表。

**队列参数不可原地变更**（`x-queue-type`、`x-delivery-limit`、`x-dead-letter-exchange`、绑定都在此列）。
**交换机类型同样不可原地变更**，而 `rabbitmqctl` 在 3.13 里**根本没有 `delete_exchange`** 这一子命令
（实测：`Command 'delete_exchange' not found. Did you mean 'delete_queue'?`）——删交换机要走
`rabbitmqadmin`。变更必须走维护窗口：

1. `scripts/v2/blue-green-deploy.ps1` 停写，等 `sum(feige_v2_outbox_pending_count) == 0`
   （序列按事件类型一条，必须求和判断——只看一条等于没看：money/CRITICAL 一组就挂着 7 个类型）；
2. `docker compose -f docker-v2/docker-compose.yml exec rabbitmq rabbitmqctl list_queues name messages` 确认目标队列 `messages=0`（非 0 先按 `event_replay_request` 走人工授权重放，不得直接清空）；
3. 改 `rabbitmq/definitions.json`（**同时**同步 EventKind 侧的 category，否则 PRECONDITION_FAILED）；
4. `rabbitmqctl delete_queue feige.v2.money.queue`（逐工作队列）；只动拓扑里的**交换机**时才补一步
   `rabbitmqadmin -u <admin> -p <pass> delete exchange name=feige.v2.dlx`。
   **`feige.v2.*.dlq` 不在删除清单里**：DLQ 里的原件是重放唯一的事实源（`dead_letter_event` 只有载荷哈希），
   而它们的参数本次并未变更，删掉就等于销毁不可再生的证据。本轮实测：删交换机 + 删 8 条工作队列后
   重启导入，8 条 DLQ 里的 25 份原件一支未少。
5. `docker compose restart rabbitmq` 让定义重新加载，随后逐项核对（**"导入成功"不等于"改到位"**，见下）：
   `rabbitmqctl list_exchanges name type` / `list_queues name arguments` / `list_bindings`。
6. 恢复定义后观察 `V2DlqNotEmpty` / `V2QuorumQueueUnacked` 两个告警 30 分钟。

### 6.1 为什么第 5 步必须逐字核对：重载 definitions 会"零报错地什么都没改"

台账 §66 在隔离节点上把这条上线路径完整彩排了一遍（三段都用真 broker 读数）：

| 做法 | 导入日志 | `feige.v2.dlx` 实际类型 | 一条死信的去向 |
| --- | --- | --- | --- |
| 旧拓扑（fanout + 8 条空键绑定） | 正常 | fanout | **8 条 DLQ 各 1 份副本** |
| 只在旧节点上换成新 definitions 并重启 | **0 条 error** | 仍是 fanout | 仍然 8 份 |
| 按上面 1–5 步删交换机 + 删工作队列再导入 | 正常 | direct | 只进它自己那 1 条 |

第二行就是"运维最省事的那条路"：交换机已存在时导入会跳过它，绑定则是**追加**而非替换
（实测节点上同时挂着 8 条空键旧绑定 + 8 条具名新绑定），整个过程不报一行错。
所以判据不能是"导入没报错"，必须是"读出来的类型/键对"，并且按第 6 步的口径真死信一条、
确认它只出现在自己那条 DLQ 里。结构与行为两侧已各有常驻用例守着：
`V2DeadLetterTopologyTest`（读 definitions.json 的结构门禁，含三条反面自证：改回 fanout、
漏一个死信路由键、把某条 DLQ 退成 classic）与
`V2EventBackedE2EIT#eachDeadLetterLandsInExactlyItsOwnQueue`（真容器 1:1 读数）。

## 7. 备份与恢复

* 备份：`backup` 服务每 `BACKUP_INTERVAL_SECONDS`（默认 900s）跑一次 `scripts/v2/backup-v2.sh`，
  产出全量 gzip + sha256 + binlog/GTID 位点 + `manifest-*.json`，落到 `v2_backup` 卷并上传对象存储。
* **未上传即不算有备份**：`OBJECT_STORAGE_URI` 为空时脚本以退出码 3 结束，Prometheus 侧 `V2BackupStale` 会亮。
* 已知限制：`mysql:8.4` 镜像不含 `rclone`/`aws cli`，容器内上传会降级为"本地完成、远端未传"。
  staging 请改为在宿主机计划任务里跑同一脚本（宿主机装 rclone），生产则用托管备份 + 跨区复制。
* 恢复演练：`scripts/v2/restore-drill.ps1 -Environment staging`，报告落 `audit-evidence/restore-drill/<时间戳>/`。
  演练只读源快照、只写隔离库，绝不改余额（账本事实 append-only，纠错只能靠反向分录）。

## 8. 验证记录（真实执行，2026-09-18）

```
$ docker compose -f docker-v2/docker-compose.yml config -q
EXIT=0            # 通过（用占位 .env 变量；见第 4 节变量清单）

$ docker compose -f docker-v2/docker-compose.yml --profile es --profile mysql-ha config -q
EXIT=0            # 通过
```

本机 Docker **守护进程未运行**，因此以下项属于"清单已声明但未经运行时验证"，不得当作已交付事实：
`up -d`、MySQL 主从复制实际建立、quorum 队列参数被 broker 接受、nginx 闸门行为、
备份脚本产物、Prometheus 抓取与告警触发。这些必须在 staging 首次演练（Task 15）中逐条补证。

## 9. 与监控文档的对应关系

`monitoring/rules/v2-alerts.yml` 里 `feige_v2_*` 前缀的指标**尚未由应用侧产出**
（`server-v2/feige-infrastructure` 目前无源码，属 Task 13 的 Java 部分）。
指标名、标签、阈值的契约定义在 `docs/architecture-v2/OBSERVABILITY.md`，
Java 侧必须按该文档的命名发布，否则规则会静默无数据（`absent()` 规则会报缺序列）。
