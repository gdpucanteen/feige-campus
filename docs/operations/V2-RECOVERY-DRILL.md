# V2 恢复演练（W8-5）—— 三条链路真跑，不写纸面步骤

> 可执行版本：`node scripts/v2/recovery-drill.mjs`（HEAD=`c65fe29c` 第四次全量复跑：**45 条断言全绿，退出码 0**）。
> 原始输出：[`audit-evidence/w8/recovery-drill.txt`](../../audit-evidence/w8/recovery-drill.txt)。
> 为什么又要跑一次：上一版证据的成立前提是"四类输入都没变"，而 V28 迁移落地又把它打破了
> （本轮断言里"迁移文件应用成功数"= 28，上一版 27；基表数仍是 110，V28 同样是加列不是加表）。
> 这条"全绿"在上一轮是第二次才拿到的：第一次同 HEAD 复跑是 **44 ✓ / 1 ✗**，红的那条是脚本自己的
> 一条判据用固定 `sleep` 去读 quorum 统计（§5 第 2 行早就写下"要等收敛"，却没在那行落实）。
> 改成 `waitFor` 后连跑两次（`--only=D4` + 全量）都是 45 ✓，第三次、第四次同样各 45 ✓。
> 第四次里 RabbitMQ 仍两次首启崩退（本机 `.erlang.cookie` eacces），由脚本自愈重试接住并打成 `!` 行——
> 那两行是**记账**不是被忽略的告警，判据仍要求队列逐条落地才算过。
> **演练也会被自己的仪器骗**，所以复跑记录与首跑失败都留在证据文件头部，不只留那张全绿的。
> 本文写的是**演练证明了什么、推翻了什么**，以及真出事故时的人工步骤。
>
> 与既有文档的关系：`RPO-RTO.md` 定目标，`scripts/v2/backup-v2.sh` 与 `restore-drill.ps1` 是执行体，
> 本文件是"这两者接得上吗"的答案。**没跑过的恢复步骤不算恢复能力。**

> **最新实测（2026-11-07，迁移头 V152）**：`node scripts/v2/recovery-drill.mjs` 在 Docker 29.8.0 上全量复跑
> **45 ✓ / exit 0 / manifest classification=VERIFIED**，原始输出归档
> [`audit-evidence/recovery/20261107T113533Z/`](../../audit-evidence/recovery/20261107T113533Z/)。
> 当轮读数：迁移 **152**、库内基表 **162**、全量产物 **62284 字节**、RabbitMQ 队列 **21**、Redis 52 键；
> 恢复演练覆盖 D1 MySQL 全量+变异检验、D2 GTID PITR、D3 Redis AOF、D4 RabbitMQ 拓扑与持久化。
> 下文 §1 表格中的 28/110/33369/16 为 2026-09 历史读数，仅用于对照，**不再代表当前基线**。

> **本机最新实测（2026-12-15T22:08:29Z 起，迁移头 V290，Docker 29.8.0）**：全量复跑
> **45 条断言全绿 / exit 0 / manifest classification=VERIFIED / 无失败项**，用时 301.1 秒（RTO 读数 301088 ms），
> 原始输出、命令流水与 manifest 归档
> [`audit-evidence/recovery/20261215T220829Z/`](../../audit-evidence/recovery/20261215T220829Z/)。
> 当轮读数：迁移 **290** 条全部应用、库内基表 **246**（与 dump 内 `CREATE TABLE` 246 条相等）、
> 全量产物 **92,478 字节**（sha256 与产物一致）、Redis **52** 键（AOF 重放存活、`dump.rdb` 不存在）、
> RabbitMQ **21** 条队列（definitions 重建、quorum 消息跨重启存活、SAC 队列拒绝 `basic.get`）。
> 变异检验：`mysqldump` 失败轮次退出码 4 且不留半成品；PITR 反证追平会把事故重放。
> 边界（未因此项通过而消解）：本机演练**没有上传异地跨故障域**，`backup-v2.sh` 按自身定义退 3、不刷新
> `last_success` 指标；生产异地加密目录、恢复身份、演练窗口与告警送达仍按 §16/§18 另验。
> 另记两条环境事实（非产品缺陷）：MySQL 镜像内 `mysqlbinlog` MISSING，PITR 走 GTID 复制；
> RabbitMQ 本机首启两次 `.erlang.cookie eacces` 崩退，脚本自愈重试后被记为 `!` 行。

## 0. 怎么跑

```bash
node scripts/v2/recovery-drill.mjs                 # 全跑（约 6 分钟），结束后自动清理容器
node scripts/v2/recovery-drill.mjs --keep         # 保留容器与产物目录，便于人工接手排查
node scripts/v2/recovery-drill.mjs --only=D1,D2   # 只跑 MySQL 全量 + PITR
node scripts/v2/recovery-drill.mjs --only=D4      # 只跑 RabbitMQ 拓扑重建
```
前置：docker 守护进程可用 + 本地有 `mysql:8.4` / `redis:7.4-alpine` / `rabbitmq:4.4-management-alpine`
（镜像随 B4 升级从 3.13 改钉 4.3，与 `docker-v2/docker-compose.yml` 一致；
缺则脚本自己 `docker pull`，拉不动就以退出码 2 结束——**不允许降级成"照着步骤念一遍"**）。

脚本设计的三条纪律：
1. **每条判据都落在效果上**（行数、深度、键是否存在、payload 能否读回），不落在退出码上；
2. **守卫要做变异检验**：D1 会故意用一个不存在的库名再跑一次备份，要求它硬失败（退 4）且不留半成品产物；
3. **环境抖动记成抖动**：RabbitMQ 首启在本机偶发崩退，脚本自愈重试一次并打印事实，
   不把它写成"拓扑有问题"，也不偷偷吞掉。

## 1. 本轮演练结果一览

| 段 | 断言 | 结论 |
|---|---|---|
| D1 MySQL 全量 | 28 个迁移全部应用、库内 110 张基表、产物 33369 字节、dump 内 `CREATE TABLE` 110 条 = 库内数、sha256 与产物一致、未上传时退 3 | **备份可用**（且能自证可用） |
| D1 变异检验 | 诱导 mysqldump 失败 → 退 4、`.sql.gz` 产出 0 个 | **守卫真的会咬** |
| D2 MySQL PITR | 全量恢复到 5 行 → GTID 复制到事故前一刻 → 8 行；再放开 `UNTIL` 追平 → 退回 0 行 | **能恢复到正确时刻**，且证明了"追到最新"会重放事故 |
| D3 Redis | 52 键 → `docker restart` → 52 键仍在、值可读回；`/data/dump.rdb` 不存在；`FLUSHALL` 报 unknown command | **恢复依据是 AOF，不是快照**（配置就是照这个写的） |
| D4 RabbitMQ | 16 队列 + 2 交换机 + 16 条声明绑定逐条落地；节点上**没有**应用账号；建号授权后 3 条投递成功；money 队列消息 2 条跨重启存活；notify 队列能读回 payload；换全新卷重建后拓扑逐项一致、账号再次消失 | **拓扑可重建，但"重建完就能用"是假的**——凭据必须人工补 |

## 2. D1/D2 · MySQL：全量 + 到点恢复

### 2.1 演练现场

```
▶ D1 跑 backup-v2.sh 产出全量 + PITR 锚点
  ✓ 未上传跨故障域时的退出码 = 3
  ✓ 全量产物字节数 = 33126
  ✓ dump 内 CREATE TABLE 条数 = 110
  ✓ dump 内 school 基线 INSERT = 1
  ✓ PITR 锚点（dump 自带的 GTID 集） = 31d97cfa-…:1-181
      gtid=31d97cfa-…:1-181
      pre_dump_binlog_file=mysql-bin.000003 pre_dump_binlog_pos=157197
      pitr_gtid_purged=31d97cfa-…:1-181
```

### 2.2 本轮挖出并修掉的 P0：备份会产出"完整的空备份"

`scripts/v2/backup-v2.sh` 修复前的真实产物是 **20 字节**（= 空输入的 gzip），
但它照样算 sha256、照样写 manifest、照样只因"没上传跨故障域"退 3。
两个根因（都已写进脚本注释，防回退）：

1. `--defaults-extra-file` 必须是命令行**第一个**选项。写在 `-h/-P/-u` 之后，
   MySQL 客户端不把它当选项文件而当未知变量：`mysqldump: [ERROR] unknown variable 'defaults-extra-file=/dev/null'`，
   mysqldump 立刻退出。
2. `mysqldump … | gzip` 的管道退出码取的是 **gzip** 的 → 导出失败被读成"备份成功"。

修法不是"加个 if"，而是让导出内容自己作证：
`CREATE TABLE` 条数必须等于 `information_schema` 里的基表数、必须有 `-- Dump completed` 收尾标记、
`gzip -t` 必须过；任一不成立 **退 4 且不落任何 `.sql.gz`**。
变异检验（D1 第二段）证明这三条不是摆设。

**运维判据**：只配了本地 `BACKUP_ROOT`、没配 `OBJECT_STORAGE_URI` 时脚本退 3，
按脚本自己的定义"**不计为可用备份**"。`V2BackupStale`（>900s）与 `V2BackupAgeMetricMissing`
都要按这个语义配：退出码 3 的轮次不得刷新 `v2_backup_last_success_timestamp_seconds`。

### 2.3 PITR 锚点：只能用 dump 自己声明的 GTID 集

实测两件事，都推翻了原来的写法：

- **MySQL 8.4 的 mysqldump 在 `--source-data=2` 下不再输出 `CHANGE MASTER` 行**
  （带不带 `--single-transaction` 都一样，两条路都实测过）。
  所以"从 dump 头部解析 binlog 位点"这条路是空的，脚本现在解析 `SET @@GLOBAL.GTID_PURGED`
  （需要 `--set-gtid-purged=AUTO`），落成 `pitr_gtid_purged=<uuid>:<区间>`。
- **拿"导出前记录的位点"去重放是错的**：那个位点早于一致性快照，重放会把全量已含的事务再算一遍。
  本轮没有直接演示这个冲突（见 2.4 的镜像限制），但锚点选择就是照这条改的。

### 2.4 一个把整份手册推翻的实测：官方 `mysql:8.4` 镜像里没有 `mysqlbinlog`

```
· 恢复实例里的 mysqlbinlog：MISSING（缺失即为本轮改走 GTID 复制的原因）
```

所以"恢复全量 → `mysqlbinlog binlog.xxx | mysql` 追增量"这种教科书步骤**在容器里执行不了**。
真要在宿主机上做，需要额外装带 `mysqlbinlog` 的客户端工具包，别假设镜像里有。

演练因此改用生产上本来就更稳的一条路：**GTID 复制**。

```sql
-- 恢复实例（全新实例、server-id 与源不同）导入全量之后：
CHANGE REPLICATION SOURCE TO
    SOURCE_HOST='<源实例地址>', SOURCE_PORT=3306,
    SOURCE_USER='repl', SOURCE_PASSWORD='…',
    SOURCE_AUTO_POSITION=1, GET_SOURCE_PUBLIC_KEY=1;
START REPLICA UNTIL SQL_AFTER_GTIDS = '<事故前一刻的 gtid_executed>';
-- 追到事故前一刻自动停；核对后 STOP REPLICA，按需要 RESET REPLICA ALL
```
实测：`恢复后 5 行 → UNTIL 追平后 7301..7308 共 8 行 → 再去掉 UNTIL 追到最新 → 0 行`。
最后一步是故意做的反证：**GTID 复制对"已应用的事务"天然幂等，但对"事故本身"毫不设防**。

三个 PITR 现场坑（全部本轮实测）：

| 坑 | 现象 | 为什么值得写下来 |
|---|---|---|
| 恢复实例的 `server-id` 与源相同 | IO 线程停在 `Last_IO_Error: … source and replica have equal MySQL server ids`，而 `Replica_SQL_Running` 显示 Yes | 只看 SQL 线程会以为"在追、只是慢"；必须读 `Last_IO_Error` |
| 恢复实例导入后 `gtid_executed` 是**两个 uuid 的并集** | `31d97cfa…:1-181, 3d3e6680…:1-5` | 判据只能问 `GTID_SUBSET(锚点, @@gtid_executed)=1`；问"是否等于锚点"会把正常读成故障（演练第一版就这么写错过一次） |
| 三条 `INSERT` 一行的语句 ≠ 三笔事务 | 一次多值 INSERT 只产生一个 GTID（`1-181 → 1-182`） | 按"写了几条"估恢复点会估错；要按 `gtid_executed` 实测值取 |

### 2.5 事故时的人工步骤（与脚本同源，可直接照抄）

1. **先关写入口**，不要在脏实例上动手：`feige.v2.release.write-frozen=true` 或边缘闸门
   （compose 形态删 `docker-v2/nginx/gate/write-enabled`；k8s 形态 patch `feige-v2-write-gate` configmap）。
2. 从 `manifest-*.json` 取本轮全量（**按 manifest 定位，不按文件名猜**），校验 `sha256`。
3. 在**全新实例**上导入全量。不要在脏实例上导：它的 `gtid_executed` 已是超集，
   `SET @@GLOBAL.GTID_PURGED` 会被拒。
4. 用 `GTID_SUBSET` 确认锚点已被覆盖，再按 2.4 的复制语句 `UNTIL` 到事故前一刻。
5. 对账：`restore-drill.ps1`（15 条只读对账 SQL，写语句被 `Assert-ReadOnlySql` 挡；
   `powershell -File scripts/v2/restore-drill.ps1 -SelfTest` 是两类护栏的反向自检）。
   目标库必须 `feige_campus_v2_drill*` 前缀；隔离导入另有三道机械闸门（OPS-01）：入口校验
   `manifest.database` 非空且与 dump 头部 `CREATE DATABASE` 点名字面一致、改写后 USE 库名
   白名单断言（全集必须等于隔离库）、改写命中数/残留读数落对账表 —— 任何一道红掉都不会
   执行导入。production 还要 `-AllowProduction` + 隔离主机名。
6. **差异不自动抹平**：报告只列事实与后续人工动作（反向分录、`event_replay_request` 授权重放）。
   资金类差异一律走人工 SOP，不要写脚本"顺手补一下"。
7. 复核后开写入口，进观察窗口（判据见 [V2-RELEASE-CHECKLIST.md](./V2-RELEASE-CHECKLIST.md) §8）。

## 3. D3 · Redis：恢复依据是 AOF，且"清缓存"不是一条命令

```
✓ 写入后的 dbsize = 52
✓ 重启后 dbsize（AOF 重放） = 52
✓ 重启后取回的值 = val42
✓ 数据目录里的 dump.rdb = ls: /data/dump.rdb: No such file or directory
✓ 手工 FLUSHALL = ERR unknown command 'FLUSHALL', with args beginning with:
```

`docker-v2/redis/redis.conf` 的事实：`appendonly yes` + `appendfsync everysec` + **`save ""`**
+ `rename-command FLUSHALL ""`（`FLUSHDB`/`DEBUG` 同）。含义与处置：

- **不会产 RDB**，所以任何"恢复 dump.rdb"的通用手册指令对 V2 无效；要恢复进程内状态靠 AOF 重放。
- **运维手工清不掉缓存**（`FLUSHALL` 未知命令）。这不是缺陷，是刻意把"清缓存"变成一次
  有计划的动作：冷启动的正确做法是**换新卷起实例**，而不是在现网实例上 flush。
- 设计语义（配置头部就写着）：Redis 只承载缓存 / 限流热桶 / WS 路由，**所有 key 必须可重建**，
  AOF 只是"重启少打一次 DB"的优化，不是恢复依据（`RPO-RTO.md` §3）。
  所以 Redis 全丢时不要去抢救数据，要确认的是**冷启动降级路径成立**：
  缓存未命中 → 回源 MySQL；限流 Redis 不可用 → 落 `rate_limit_bucket` 持久桶而不是放开。
- 真正的坑是**缓存失效**，不是缓存丢失：详情 key 形如
  `v2:content:{tenant}:{policyVersion}:{viewerClass}:detail:{id}`，
  策略一改 `policy_version` 就进新 key，旧 key 靠 `ContentCacheKeyFactory` 的反查清理。
  "权限改了但有人还看到旧内容"先查这个，不要先怀疑鉴权代码。
  （E2E 侧的对应事实已随 `2a8a5610` 变化：**被拒的读现在也会按 viewerClass 写占位投影**，
  键里带的就是那位读者的类别——见 `V2VerifiedAuthorE2EIT` 逐桶核 `allowed` 标志的那段判据。
  运维含义：清缓存不能只清"放行"的那批 key，占位投影同样要随策略版本失效。）

## 4. D4 · RabbitMQ：拓扑能重建，凭据不能

```
✓ definitions.json 重建出的队列数 = 16
✓ definitions.json 声明的绑定逐条落地（三元组集合相等） = true
✓ 节点上是否自带应用账号 = false
✓ 建号后 vhost 权限 = true
✓ 三条投递全部被 broker 接受 = 3
✓ 重启前 money 队列深度 = 2      ✓ 重启后 money 队列深度 = 2
✓ 重启后仍能取回消息体（notify 队列） = true
✓ SAC 队列拒绝 basic.get = 405 RESOURCE_LOCKED - … not supported by quorum queues with single active consumer
✓ 新节点队列集合与原节点一致 = true   ✓ 新节点没有应用账号 = false
✓ 补号之后新节点可以按绑定路由 = true  ✓ 重建后 search 队列真的收到了这条消息 = 1
```

### 4.1 最重要的那条：凭据的生命周期不在拓扑事实源里

`docker-v2/rabbitmq/definitions.json` 只有 `vhosts / exchanges / queues / bindings` 四段，
**没有 `users`、没有 `permissions`**。所以从事实源重建出来的节点上应用账号不存在：
16 条队列看着全绿，应用侧一律 `ACCESS_REFUSED`。
恢复流程必须显式补两步（`docker-v2/docker-compose.yml` 的 `RABBITMQ_DEFAULT_USER/PASS`
只在**首次建库**时生效，对"从 definitions 重建"这条路径不起作用）：

```bash
rabbitmqctl add_user   "$RABBIT_USER" "$RABBITMQ_PASSWORD"
rabbitmqctl set_user_tags "$RABBIT_USER" administrator
rabbitmqctl set_permissions -p / "$RABBIT_USER" ".*" ".*" ".*"
```
> 归因边界：本轮只证到"重建节点上账号不存在、必须显式建"。**没有**证到"import_definitions 会删用户"，
> 别在事故复盘里把它写成后者。（账号本身随节点数据目录存活：`docker restart` 后还在——
> 真正会丢凭据的场景是**换卷/重建节点**。）

### 4.2 消息在不在，看三件事

- **队列必须 durable + 消息 persistent**：`money/trade/notify/…` 八条工作队列与八条 DLQ 都是
  quorum + durable（见 definitions.json），演练里 `docker restart` 后 money 队列 2 条消息仍在、
  notify 队列能读回原 payload。
- **改参数不是改配置**：`x-queue-type` / `x-single-active-consumer` / `x-delivery-limit` / DLX
  任一变更都要维护窗口**删队列重建**（RabbitMQ 不允许原地变更），否则 `PRECONDITION_FAILED - inequivalent arg`。
  这正是 `definitions.json` 作为唯一事实源的意义：现场手改出来的参数没人记得住。
- **三条 SAC 队列不能被 `basic.get`**：`money / trade / job` 带 `x-single-active-consumer`，
  实测管理口直接 `405 RESOURCE_LOCKED`。
  所以"手工捞一条看看"这类动作对它们不成立——要么用不带 SAC 的 `notify/search/cache/stats/ai`，
  要么起真消费者。**排障时看到这三条队列深度在涨而"取不出来"，是这条约束，不是 broker 坏了。**

### 4.3 事故时的队列侧步骤

1. 换全新卷起节点 → 挂 `rabbitmq.conf` + `definitions.json` + `enabled_plugins`（三份都要，
   缺 `enabled_plugins` 就没有 management/prometheus 端口）。
2. 补账号与 vhost 权限（4.1）。
3. 校验：`list_queues` / `list_exchanges` / `list_bindings` 与 definitions.json 逐条比
   （**按三元组集合比**，不要按行数：每条队列还有一条指向默认交换机的隐式绑定，
   `list_bindings` 把它打成以 TAB 开头的行，实测按行数会数出 32 = 16+16）。
4. 应用侧不需要重连配置：拓扑**只由 `definitions.json` 声明**——主代码里零处队列/交换机声明
   （现扫 `server-v2/*/src/main/java` 没有 `RabbitAdmin` 用法，`V2EventConsumerConfiguration:73`
   的注释就是在说这件事；只有测试自建）。所以"手工加过一条参数不同的同名队列"**不会**被应用
   暴露成 `PRECONDITION_FAILED`，只能靠第 3 步逐条比出来——别看错对象。
   同一件事的硬版本：**交换机类型也不可原地变更**。把新 `definitions.json` 换到已有节点上重启，
   导入对已存在的交换机是跳过、对绑定是追加，全程 0 条 error，节点形态却没变（台账 §66.5 实测：
   仍是 `fanout`，一条死信照旧复制进 8 条 DLQ）。要改类型得先
   `rabbitmqadmin delete exchange name=feige.v2.dlx`（`rabbitmqctl` 在 3.13 没有 `delete_exchange`），
   且**不要删 `feige.v2.*.dlq`**——里面的原件是死信重放唯一的事实源。完整窗口见 `docker-v2/README.md` §6。
5. 死信复核：`feige.v2.*.dlq` 与库里 `dead_letter_event` 两处都要看，只查一处会漏。
   在 §66 修复之前的老节点上还要多看了一眼：那时一条死信会被复制进**全部** 8 条 DLQ，
   按队列名判断"是哪条契约路径在死信"会读错。

## 5. 已知抖动（写下来，免得下轮误判成故障）

| 现象 | 实测结论 | 脚本怎么处置 |
|---|---|---|
| RabbitMQ 容器带仓库配置首启偶发崩退 | `Error when reading /var/lib/rabbitmq/.erlang.cookie: eacces`，同一份挂载参数第二次就正常（本轮 2/2 次首启都碰上） | 首启等不到就绪就重启一次，并打印"这是环境抖动"，第二次仍失败才算真失败 |
| quorum 队列深度是最终一致 | 投完立刻读会看到 0（实测把成功判成失败）。**本轮自己踩了第二次**：D4 最后一条判据写成固定 `sleep(1500)`，同 HEAD 复跑出过 44 ✓/1 ✗ | 三处深度判据一律 `waitFor` 到收敛才判死（超时才红；超时那条会在消息里点明"没收敛=真路由缺陷"，不与统计滞后混为一谈） |
| `rabbitmqctl` / `rabbitmqadmin` 的输出走 stderr | 用 `2>/dev/null` 取它们会拿到空，像"没有队列" | 一律 `2>&1` 合并后读 |
| mysql 客户端把密码告警写在 stderr | `SELECT 1` 的读值被污染成 `1\nmysql: [Warning]…`，就绪探针永远等不到（实测白等 90 轮） | stdout / stderr 分道：取值用 stdout，判可用性用合并流 |
| `mysqladmin ping` 在初始化阶段的临时 server 上就返回 0 | 不能当 MySQL 就绪信号 | 就绪判据 = 带 root 口令真能 `SELECT 1` |
| Windows 工作树的 `.sh` 是 CRLF | 灌进 Linux 容器后 `set -eu\r` → invalid option，脚本根本没跑 | 演练脚本是 `.mjs`；送 `backup-v2.sh` 进容器时先 `tr -d '\r'` |

## 6. 演练频率与证据

- 每次生产切换前必跑；季度例行一次。
  `docker-v2/monitoring/rules/v2-alerts.yml` 里的 `V2RestoreDrillOverdue`（距上次演练 > 45 天）就是这条的告警化。
- 证据归档：脚本原始输出 → `audit-evidence/w8/recovery-drill.txt`（含主机、镜像、HEAD 三要素）。
  **只贴结论不贴输出的归档不算证据。**
- 修改判据时必须同时改脚本与本文件；本文件里每一段引用输出都能在归档里对上号。
# Evidence classification

Each invocation writes a timestamped `manifest.json` and `commands.log` under
`audit-evidence/recovery/<UTC timestamp>/` (override with
`--evidence-dir=...` or `V2_RECOVERY_EVIDENCE_DIR`). `classification=VERIFIED`
is emitted only after the real Docker-backed assertions complete. Missing Docker,
images, or other required external services are recorded as
`BLOCKED_EXTERNAL_DEPENDENCY`; assertion failures are `FAILED`. A manifest with
`verified=false` must never be used as production recovery evidence.

## 7. Closure gate integration

The release aggregator invokes the real-container drill as one of its required
gates:

```text
node scripts/v2/run-closure-gates.mjs --json
```

Run the drill directly when investigating one segment:

```text
node scripts/v2/recovery-drill.mjs --only=D1,D2,D3,D4 --evidence-dir audit-evidence/recovery/<run-id>
```

Exit `0` is emitted only for `classification=VERIFIED`. Exit `1` means an
assertion failed. Exit `2` and `classification=BLOCKED_EXTERNAL_DEPENDENCY` mean
the Docker daemon or required images are unavailable; the final line explicitly
says that the drill was not completed. The manifest and `commands.log` are still
written so the missing dependency and rerun command are auditable.
