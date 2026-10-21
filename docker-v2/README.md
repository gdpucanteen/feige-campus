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
| 后端 | **单副本**（`deploy.replicas: 1` + 宿主 `127.0.0.1:8082` 调试口）；多副本需先删宿主端口映射（见 §4.1） | k8s-v2 多副本 + HPA + PDB（见 `k8s-v2/README.md`） |

> 任何"已达生产 HA"的表述都是不成立的：本目录连一次 `docker compose up` 都还没跑过（见第 8 节验证记录）。

## 4. 快速开始（staging）

```bash
cp docker-v2/.env.example docker-v2/.env      # 填占位符，值来自 KMS，不进 Git
mkdir -p docker-v2/logs/mysql docker-v2/nginx/ssl   # ssl 放 fullchain.pem / privkey.pem
install -d -o 999 -g 999 docker-v2/logs/mysql       # 否则慢日志被静默禁用

docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env config -q
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env up -d
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env --profile es up -d   # 需要搜索时
```

首次启动时 Flyway 在 `feige_campus_v2` 上从空库建 full schema（`server-v2/feige-bootstrap` 的 V1~V7），
**不会**连接任何旧库。切换窗口的执行编排在 `scripts/v2/blue-green-deploy.ps1`。

### 4.1 多副本（本目录默认不启用）

`docker-v2` 按 AGENTS.md 是**单副本 staging 基线**，不构成生产 HA 证明。默认
`backend.deploy.replicas: 1`，并保留 `127.0.0.1:8082:8082` 调试口；**这两个东西不能同时与
`--scale backend=2` 使用**：compose 的 `ports` 是宿主级固定绑定，第二个副本会以
"Bind for 127.0.0.1:8082 failed: port is already allocated" 起不来（2026-10-18 审计发现——
此前 README 与 `.env.example` 都直接写 `--scale backend=2`，按原样执行根本起不来）。

需要多副本时（仅调试用途，生产 HA 走 k8s-v2 或托管实例）：

```bash
# 1) 在本地 override 里去掉宿主端口映射（Compose v2.24+ 支持 !reset；更旧版本请直接复制并删掉 ports 两行）
cat > docker-v2/compose.scale.local.yml <<'YAML'
services:
  backend:
    ports: !reset []
YAML
# 2) 用 override 起来；nginx 的 resolver 已按请求解析 backend 服务名，副本增减无需 reload
docker compose -f docker-v2/docker-compose.yml -f docker-v2/compose.scale.local.yml \
  --env-file docker-v2/.env up -d --scale backend=2
```

去掉 8082 后，宿主机调试改走 `https://<host>/api/v2/...`（或 `docker compose exec`），不要再把它
当作"端口冲突"问题去改 nginx。单副本定时任务/outbox/inbox 的多副本安全性由租约列（worker-id +
claim lease）承担，见 `application.yml` 与 V2-OPERATIONS.md；本目录不承诺多副本 HA。

## 5. 写入口闸门（停写 / 开写）

闸门状态 = `docker-v2/nginx/gate/write-enabled` 是否存在（判据唯一实现在
`nginx/includes/write-gate.inc`，用 `if (!-f ...)` 判定）。**所有反代到后端的写入口都
include 了这份判据**：通用 `/api/v2/`、媒体字节上传、`/api/v2/admin/`（审核/禁言/退款裁决/
安全配置）、auth/sms/pay 写入口、SSE/AI 流式（POST 建流）；**唯一显式豁免是
`/api/v2/callbacks/`**——支付/退款渠道回调必须能在停写窗口到达，否则会丢渠道已发生的
资金事实、制造对账差异与重复退款，豁免理由写在该 location 注释里，并由
`scripts/v2/verify-deploy.ps1` 的「nginx 写入口停写判据覆盖」静态对账守住。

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

通用 `/api/v2/` 等 api-gate 路径的响应头 `X-V2-Write-Gate: open|frozen` 可直接判定当前状态；
admin/auth 等专用 location 为保住 server 级安全头继承而**不**加这个头（`write-gate.inc`
刻意不含 `add_header`），判定用上面的 POST 探测或日志里的 `gate=` 字段。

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

**账号（用户与权限）与拓扑是两份定义**：`load_definitions` 指向的是目录
`/etc/rabbitmq/definitions.d`（见 `rabbitmq/rabbitmq.conf` 的理由说明）——

* `10-topology.json` ＝ 仓库里的 `rabbitmq/definitions.json`（只读绑定，拓扑唯一事实来源）；
* `20-users.json` ＝ `mq-definitions` 服务用 `RABBITMQ_USER`/`RABBITMQ_PASSWORD` 在 broker 启动前渲染，
  落在共享卷 `v2_rabbitmq_defs`，**不进 Git、不进镜像**。

口令轮换（改 `.env` 之后必须两步都做，缺第二步等于没换）：

```bash
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env up -d --force-recreate mq-definitions
docker compose -f docker-v2/docker-compose.yml restart rabbitmq backend
# 回读（三项都要看到才算换成功）：
docker compose -f docker-v2/docker-compose.yml exec rabbitmq rabbitmqctl list_users
docker compose -f docker-v2/docker-compose.yml exec rabbitmq rabbitmqctl list_permissions -p /
```

## 7. 备份与恢复

* 备份：`backup` 服务每 `BACKUP_INTERVAL_SECONDS`（默认 900s）跑一次 `scripts/v2/backup-v2.sh`，
  产出全量 gzip + sha256 + binlog/GTID 位点 + `manifest-*.json`，落到 `v2_backup` 卷并上传对象存储。
* **未上传即不算有备份**：`OBJECT_STORAGE_URI` 为空时脚本以退出码 3 结束，Prometheus 侧 `V2BackupStale` 会亮。
* 备份镜像自 2026-10-20 R-04 收口起为 `feige-v2-backup:8.4-rclone`（已装 rclone），上传分支可用；
  `BACKUP_INTERVAL_SECONDS` 已传入容器（2026-10-22 修复此前"死旋钮"）。
  `OBJECT_STORAGE_URI` 留空时只落本地副本，不算可用备份（`V2BackupStale` 会亮）。
* 恢复演练：`scripts/v2/restore-drill.ps1 -Environment staging`，报告落 `audit-evidence/restore-drill/<时间戳>/`。
  演练只读源快照、只写隔离库，绝不改余额（账本事实 append-only，纠错只能靠反向分录）。

## 8. 验证记录

2026-09-18（清单级，本机无守护进程）：

```
$ docker compose -f docker-v2/docker-compose.yml config -q
EXIT=0            # 通过（用占位 .env 变量；见第 4 节变量清单）

$ docker compose -f docker-v2/docker-compose.yml --profile es --profile mysql-ha config -q
EXIT=0            # 通过
```

2026-09-21（守护进程可用后，监控面第一次真跑）：

```
$ docker run --rm -v "$PWD/docker-v2/monitoring/rules:/rules:ro" --entrypoint promtool \
    prom/prometheus:v2.54.0 check rules /rules/v2-alerts.yml
Checking /rules/v2-alerts.yml
  SUCCESS: 24 rules found                                     # 退出码 0

$ docker run --rm -v "$PWD/docker-v2/monitoring:/m:ro" --entrypoint promtool \
    prom/prometheus:v2.54.0 test rules /m/tests/v2-alerts-test.yml
Unit Testing:  /m/tests/v2-alerts-test.yml
  SUCCESS                                                     # 退出码 0

$ docker run -d --name w7-prom-fixed -v .../prom-fixed:/cfg:ro \
    prom/prometheus:v2.54.0 --config.file=/cfg/prom.yml        # 装载本份规则的真进程
$ wget -qO- http://127.0.0.1:9090/api/v1/rules                # 容器内自读
组 7 · 规则 24 · health≠ok 0 条 · 撞身份的告警：无
```

两条读数是这次才看见的：

* **`promtool check rules` 遇到 duplicate rule 会打印 `FAILED` 但退出码仍是 0** —— 把它接进 CI 时
  必须断言输出里有 `SUCCESS`，只看退出码等于接了一条不会红的门禁。
* 规则的 `for` 语义按"pending 满 N 分钟"算，`for: 1m` 的告警在第 3 分钟（样本第 2 分钟越界）就已经活跃，
  初版测试按"第 3 分钟还在 pending"写期望，被 promtool 逐条驳回。

2026-09-21（同一日第二轮：把监控栈的四份文件真装进真进程）：

```
$ docker run --rm -v .../monitoring/prometheus.yml:/etc/prometheus/prometheus.yml:ro \
    -v .../monitoring/rules:/etc/prometheus/rules:ro \
    --entrypoint promtool prom/prometheus:v2.54.0 check config /etc/prometheus/prometheus.yml
Checking /etc/prometheus/prometheus.yml
  SUCCESS: 1 rule files found          ← 只有按 compose 的挂载布局摆文件才会有这一行
  SUCCESS: ... is valid prometheus config file syntax
Checking /etc/prometheus/rules/v2-alerts.yml
  SUCCESS: 24 rules found

$ # 同一份 prometheus.yml，把 rules 挂到 glob 之外的目录：
  SUCCESS: ... is valid prometheus config file syntax        # 没有 rule files 那一行，退出码仍是 0
$ curl -s http://127.0.0.1:39098/api/v1/rules   →  {"status":"success","data":{"groups":[]}}
$ curl -s http://127.0.0.1:39098/-/ready        →  Prometheus Server is Ready.
$ curl -s http://127.0.0.1:39099/api/v1/rules   →  组 7 · 规则 24 · 告警 24 · health≠ok 0 条（挂载正确的那个容器）
```

**`rule_files` 的 glob 落空时，promtool 与 Prometheus 都不报错**——装载 0 条规则的进程照样 Ready/Healthy。
这是本轮新写门禁 R8 的直接理由：`node scripts/v2/check-metric-emission.mjs` 现在会把 glob 的目录
与 `docker-v2/docker-compose.yml` 里 prometheus 服务的挂载点逐条对齐，并且要求挂载源里有**非空**的 `.yml`。

抓取目标侧同时在孤立网络里真跑了一次（没有 feige-v2 栈，只有 prometheus 一个容器）：

```
activeTargets: 5 — feige-v2-cadvisor / feige-v2-node / feige-v2-pushgateway / feige-v2-rabbitmq / prometheus
  前四个：dial tcp: lookup <名字> on 127.0.0.11:53: no such host（预期：网络里没有这些服务）
  feige-v2-backend：**一个 target 都没有**——`dns_sd_configs: names: ["backend"]` 解析不出来时，
    该 job 连 activeTarget 都不产生，只在日志里留一行 "could not resolve \"backend\""。
```

也就是说后端这个 job（整个业务指标面）如果服务名写错，`/api/v1/targets` 上**看不到任何异常目标**，
只有日志里一行 error。R8 因此也核对 `names:` 里的每个主机名必须是 compose 里的服务名。

Grafana 侧（`grafana/grafana:11.3.0`，两份 provisioning + 看板 JSON 按 compose 的挂载布局喂进去）：

```
GET /api/datasources/uid/feige-v2-prometheus   → 200（uid 就是文件里钉住的那个）
GET /api/datasources/uid/PDC5B3943CDE588B9     → 404 {"message":"Data source not found"}   ← 负对照
GET /api/dashboards/uid/feige-v2-cutover       → 200（provisioning/dashboards 真的把看板装进来了）
POST /api/ds/query ×15 条面板查询            → 15/15 路由到数据源并正常解析
```

这里当场抓到一个真缺陷并修掉了：**文件供给的数据源不写 `uid:` 时 Grafana 随机发号**
（第一次起来给的就是上面那个 `PDC5B3943CDE588B9`），而看板 9 个面板 / 15 条查询全写死
`datasource.uid: feige-v2-prometheus` ⇒ 每个面板都是 "Data source not found"。
修法是把 `uid:` 显式钉在 `provisioning/datasources/datasource.yml` 里，
并由门禁 R7 双向核对（看板引用了没声明的 uid → 红；声明了 uid 却没人引用 → 也红）。

**2026-09-21 追加一次实测（R12 给 28 条规则统一加 `annotations.runbook_url` 之后）**：

```
$ docker run --rm -v "$PWD/docker-v2/monitoring:/m:ro" --entrypoint promtool prom/prometheus:v2.54.0 \
    check rules /m/rules/v2-alerts.yml                → SUCCESS: 24 rules found
$ ... test rules /m/tests/v2-alerts-test.yml          → SUCCESS（7 个期望块全部补了同一条指针之后）
$ ... check config /etc/prometheus/prometheus.yml     → SUCCESS: 1 rule files found / 24 rules found
```

第一条跑出 `SUCCESS` 之前先红过一轮：只改规则、没同步测试，promtool 就把 7 个 `alert_rule_test` 的
Annotations 全报成不一致——**它对 labels / annotations 做全等比较，不是子集**。这条写进 §9 的 R12 条目里，
因为下次加任何一个注解都会撞上同一件事。`k8s-v2/base/service-monitor.yaml` 是 `PrometheusRule` CRD，
promtool 直接吃会报 `field apiVersion not found in type rulefmt.RuleGroups`（现读，不是遗漏：CI 那三步 promtool
只挂本目录）。也就是说在**本轮之前**，那 4 条门禁规则没有任何 promtool/表达式级校验——现查全仓：
只有 `scripts/v2/check-metric-emission.mjs` 会读它做对账（名字 / INERT / 指针三面），
`k8s-v2/base/kustomization.yaml` 只负责把它交给集群装载，两者都不解析表达式文本。
要让它们也被校验，得先把 `spec.groups` 抽出来喂 promtool。**本轮第二笔就把它接上了**：
`node scripts/v2/extract-k8s-rules.mjs --out <临时文件>` 抬出那一段（抬完回读比对告警名集合，
不一致就红且不出文件；`--self-test` 四种形状自证：正常抬升 / 没有 groups / 抬完 0 条 / spec 兄弟键混进来），
CI 步骤 `k8s 门禁那 4 条规则也要过 promtool` 再喂 `promtool check rules` 并 grep
`SUCCESS: [1-9][0-9]* rules found`。本轮实测两面：正路 **SUCCESS: 4 rules found**；
把 `V2GateLedgerImbalance` 的括号拆掉一处 ⇒ promtool `FAILED … unclosed left parenthesis`、
grep 判据非零（也就是这条真会拦，不是摆设）。

**2026-09-21 再追加：告警投递面真跑一遍（`scripts/v2/prove-alert-delivery.mjs`）**

上面那句"amtool 只校结构"留了个洞：**配置装载得起来 ≠ 告警真的会路由到出口**。本轮起真容器把它跑通：
一个只记账的 node 替身，容器别名就叫 `alertbridge`（即 `alertmanager.yml` 里那个主机名），
+ 一个用 `--config.file` 吃本目录那份原件的 `prom/alertmanager:v0.27.0`，POST 两条真标签告警后轮询收条。

```
$ node scripts/v2/prove-alert-delivery.mjs      → 11 条断言全绿、exit 0（等到第 31s 收满 2 次 webhook）
```

证明的四件事：仓里那份配置真被装载（`/api/v2/receivers` = `["v2-critical","v2-default"]`，与文件里声明的集合逐字相等）；
severity 分流**确实落到不同路径**（critical → `/dingtalk/critical`、warning → `/dingtalk/default`，payload 的
`receiver` 由子路由算出）；R12 钉的 `runbook_url` 跟着告警走到了出口；以及 `OBSERVABILITY.md` §8 那句
`equal: []` 会抑制**所有** warning 是实测而非推断（推入 `V2BackendReadinessFailing` 后一条无关 warning 变
`state=suppressed`、`inhibitedBy` 1 条，同一条 critical 保持 `active`）。

**"在跑的就是仓里那份"不能用字节比**：实测 `/api/v2/status.config.original` 是**补全默认值并脱敏**后的再序列化
结果（1045 字节原文 → 1397 字节，且 `url:` 显示成 `<secret>`），所以那里改成比语义（接收器集合 + 抑制规则在位）。

判别力三发实测（都跑副本，原件逐字节未动）：critical 的出口主机改成网络上不存在的名字 ⇒ 4 处红 + exit 1；
发出的告警不带 `runbook_url` ⇒ 只有那一处红；`equal: []` 收窄成 `equal: [alertname]` ⇒ 只有抑制那一处红
（顺带证明"收窄"这个写法真的能让无关 warning 保住）。CI `v2-purity` 已把这一步接成常驻判据。

仍未真跑过的（不得当作已交付事实）：`up -d` 起全栈、MySQL 主从复制实际建立、quorum 队列参数被 broker
接受、nginx 闸门行为、备份脚本产物、**看板上有真实序列的图**（本轮只证明看板能装载、
数据源能解析、查询能路由；网络里没有后端进程，面板上是空图）。**告警投递到接收端这一半本轮已经真跑过**
（就在上面 §8 末"告警投递面真跑一遍"那一段）：仍**未**证的只剩"真 IM 机器人那一跳"（替身 sink 只记账，不带 token）。这些必须在 staging 首次演练（Task 15）中逐条补证。

## 9. 与监控文档的对应关系

指标名/标签/阈值的契约定义在 `docs/architecture-v2/OBSERVABILITY.md`，规则文件必须按它命名。
**两边对不上不会有任何东西报错**，所以有一条常驻门禁做机械对账：

```
node scripts/v2/check-metric-emission.mjs            # 退出码非 0 即阻断
node scripts/v2/check-metric-emission.mjs --dump     # 逐名打印发射面/缺口及其出处
```

现读事实（2026-09-21）：消费面点名 42 个指标名（OBSERVABILITY 正文 + 本目录告警/看板 +
`k8s-v2/base/service-monitor.yaml` 的 PrometheusRule + 发布门禁表），真有发射点的 12 个，
**其余 27 个是空白指标**——其中 10 个名字写在本目录 `rules/v2-alerts.yml` 的表达式里（7 条规则）、
5 个写在 `k8s-v2/base/service-monitor.yaml` 的 4 条 `V2Gate*` 门禁里（4 条中 3 条踩空白）。空白指标查出来是空向量，`for:` 永远不满 ⇒ 那几条规则不是"暂时没响"，
是**结构上不可能响**。因此规则旁统一挂 `# INERT` 注释（门禁 R6 双向钉：引用缺口的规则必须有标记、
有标记却不缺口的必须删掉），缺口清单与 owner 见 OBSERVABILITY §7。

同一份门禁还管**接线与文档里的名字**（名字对得上不代表跑得起来，也不代表文档点的名还存在；
R7 钉的是本轮真抓到的缺陷，R8 钉的是本轮用负对照证明存在的断裂形状——本目录当前接线是对的，R8 现读为绿）：

* **R7 数据源绑定**：本目录 `grafana/dashboards/*.json` 里每条查询引用的 `datasource.uid`，
  必须在 `grafana/provisioning/datasources/*.yml` 里被**显式写成 `uid:`**。文件供给的数据源不写 uid 时
  Grafana 随机发号 ⇒ 看板全灭（第 8 节有实测读数）。反向也钉：声明了 uid 却没有面板引用 → 红。
* **R8 监控接线**：`monitoring/prometheus.yml` 的每个抓取目标主机名与端口、`rule_files` 的 glob 目录，
  以及 Grafana provider 的 `options.path`、数据源 `url`，都要与本文件的 `docker-v2/docker-compose.yml`
  对得上（服务存在、端口被 expose/ports 声明、挂载目标一致、目录里有非空文件）。
  理由见第 8 节：这些断裂在 promtool、Prometheus 自己的健康检查里**全都表现为正常**。
* **R9 面板逐名说明**：面板表达式引用了空白指标时，该面板的 `description` 必须挂 `INERT` 并**逐个点名**这些指标
  （反过来，指标补了发射点却还留着说明也红）。看板上的 `No data` 与"这一刻刚好没数据"在 UI 上同一个样子，
  R6 那种写在规则旁边的标记到这里就够不着了。现读：9 个面板 15 条查询里 **5 个面板引用了 9 个空白指标**，
  已全部补上 description（Grafana 60 秒后热加载，`/api/dashboards/uid/feige-v2-cutover` 回读到 5/9 带说明）。
* **R10 阈值口径**：`scripts/v2/lib/observe-gates.ps1` 每行的 `Metric`/`Max`，必须与引用同一指标的告警规则
  用的常数一致（docker 与 k8s 两份规则都会去找）。漂移的形状是"门禁放行但要更烂才有人被喊"或反之。
  现读 6 行全部一致（`0/300/0.02/0.01/0/1`）。配不上的两类不判红、只提示：某行没有任何告警用到它
  （可能是有意的），或引用它的规则是 `absent()` 这类没有比较常数的形状（比不出数，不能假装通过）。
* **R11 处置表与规则双向点名**：`OBSERVABILITY.md` §4 那张"告警 → 是否关写入口 → 关联目标"表里的每个告警名，
  必须真的存在于本目录 `rules/*.yml` 或 `k8s-v2` 的 PrometheusRule 里。**本轮实测抓到一条死引用**：
  表里写 `V2JvmHeapHigh`，规则里的真名是 `V2ProcessJvmHeapHigh`——值班照着表去找这条告警是找不到的。
  反向（规则会响、表里第一格没名字）只打印不判红：`k8s-v2` 的 4 条 `V2Gate*` 是同一判据的门禁副本，
  共用哪一行写在 §4 末尾那张映射表里（本轮补的）；其余每轮都会逐条列出，逼着要么补行要么写下共用哪一行。本轮按此补了 5 行（quorum unacked、
  quorum broker 采不到、outbox 批不健康、DLQ 积压、durable job 卡住），另把那条死名字改回真名，但**只填了能机械核对的三列**，
  "是否关写入口"等三列标 **未定** 留给 owner——门禁钉的是名字对得上，不是替谁下处置结论。
* **R12 规则 → 处置表的反向指针**：本目录 `rules/*.yml` 与 `k8s-v2/base/service-monitor.yaml` 里每条告警规则
  必须带 `annotations.runbook_url`（放 `labels` 里也认），而且①路径在仓里存在、②锚点解析得到
  （显式 `<a id="…">` 或标题 slug）、③**落点那一节逐字点名这条规则**。立项是本轮实测：全仓 28 条规则只有 1 条带
  `runbook`，而它指向 `OBSERVABILITY.md#41-资金类`——文档里从来没有这个小节，唯一的一条指针本身就是死的；
  promtool 只把注解当字符串搬，`/-/ready` 更不看它。锚点用 `#v2-alert-runbook`（显式 id，不靠 CJK 标题的 slug 猜）。
  **改 `labels`/`annotations` 必须同步 `tests/v2-alerts-test.yml`**：promtool 的 `alert_rule_test`
  对 labels 与 annotations 都做**全等**比较（本轮实测：只给规则加 `runbook_url` 而不同步测试，
  7 个期望块全部报 "got/exp Annotations 不一致"，CI 那步 `test rules` 直接红）。
* **R13 Alertmanager 路由的语义核对**：本文件第 2 节那份 `monitoring/alertmanager.yml` 里
  ①`route`/子路由 `receiver:` 引用的接收器必须在 `receivers:` 里声明过，②匹配器点名的 `alertname`
  必须是 `rules/*.yml` 或 `k8s-v2` 里真存在的告警，③`severity` 值必须是规则里用过的值（现读 20 critical / 8 warning）。
  三档都是**红**：Alertmanager 装载时只校语法，`alertname = "V2BackendReadinessFailing"` 少写一个字母照样起得来，
  那条抑制从此永远不触发，日志一行都没有。④webhook 主机必须在 compose 里：当前由仓内
  `alertbridge` 服务承接 `/dingtalk/default` 与 `/dingtalk/critical`，bridge 缺少真实配置时 readiness=503，
  Alertmanager 不启动；真实钉钉机器人收件仍必须在 staging 用真实凭据验收——详见 `OBSERVABILITY.md` §8。
  结构层面 CI 另有一步 `amtool check-config`（镜像 `prom/alertmanager:v0.27.0`，与 compose 对齐）；
  实测真配置 SUCCESS/exit 0，把 `repeat_interval: 4h` 写成 `4hours` ⇒ FAILED/exit 1。
  结构之外还有一步**行为**判据：`prove-alert-delivery.mjs` 真起 alertmanager + 替身出口，
  断言这两条路由真的把告警送到了各自路径（读数与三发变异见 §8 末那一段）。
* **R14 看板阈值档 ↔ §5 ↔ 规则常数**：同一个数在本仓抄了四处——`rules/v2-alerts.yml` 的表达式、
  `scripts/v2/lib/observe-gates.ps1` 的 `Max`（R10 钉这两处）、`OBSERVABILITY.md` §5 的读数单、
  以及本文件目录里 `grafana/dashboards/*.json` 面板的 `thresholds.steps`。R14 钉后两处：§5 点名的指标
  必须在看板上真有带档位的面板（红）、面板档位数字集合与 §5 声明的集合逐字相等（红，双向）、
  §5 标"红"的那个数必须能在引用同一指标的规则常数里找到（同一整数 `> n` 允许看板用下一档 n+1）；
  该指标没有任何规则引用时只提示（`feige_v2_write_frozen` 就是这种空白指标形状）。
  本轮实测四处今天一致（100/500、300、1、1），三发真文件变异各自判红：看板 500→450 ⇒ 1 处；
  §5 的 300→360 ⇒ 同时报"与面板不一致"和"红档≠规则常数"两处（并顺带点名到 k8s 那份 `V2GateOutboxRpo`）；
  §5 的指标名换成鬼名字 ⇒ 同时报"看板没这格屏"和"面板档位没有出处"两处。另两发专打**第五份抄本**：把面板标题那句比较号从 300 改成 320 ⇒ 标题判据红；改成 500（另一格面板的真实档位）⇒ 仍红，因为配对是按面板各自算的，不是这数在仓里某处出现过就算数。靶文件按字节还原并比过 sha。
  最后两档钉的是**这条判据自己的分母**（分母来自 §5 的文档遍历，所以它会以两种方式失效）：
  `unparsed` 管"编号行里读不出档位数字"——给 §5 加一条写成散文的编号读数，已提交的判据读出"4 条读数全部相等"并 `exit 0`（分母静默少一），加了判据之后报"有 5 条编号读数、这条读不出档位数字"并 `exit 1`；
  `unshaped` 管"读数不在编号行上"——把 §5 四条**一字不改**只把 `1.` 换成 `- `（或整节换成表格行），已提交的判据读出
  `R14 §5 的 4/0 条编号读数全部读进` 还 `exit 0`（五种比较全过，但分母数不到任何一条，以后加减读数都不会再让它变红），
  本轮判据报 4 条红并 `exit 1`；只把第 4 条换成 `- ` 时精确报 1 条红、消息里写"现读 3 条编号行"。A/B 逐发读数见
  `audit-evidence/w7/monitoring-stack-live-2026-09-21.md` §16。

> 本节此前写的是"`feige_v2_*` 尚未由应用侧产出（`server-v2/feige-infrastructure` 目前无源码）"
> 和"`absent()` 规则会报缺序列"，两句都已不成立：infrastructure 有源码且 3 个类在发射 Micrometer，
> 而本目录 24 条规则里**只有 1 条** `absent()`（备份时效），空白指标并没有任何规则会替它报警。

`monitoring/tests/v2-alerts-test.yml` 是规则表达式自己的单元测试（喂假序列，不依赖 Java 发射点），
跑法见第 8 节；它把"规则写错了"和"应用没发射"分成两类能被分别证伪的事实。
