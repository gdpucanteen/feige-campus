# 肥哥校园监控栈使用说明 (Day 13~14 + P3 增强)

## 快速启动

```bash
cd docker/monitoring

# 设置必要环境变量
export GRAFANA_ADMIN_PASSWORD=your_secure_password
export FEISHU_WEBHOOK_URL=https://open.feishu.cn/open-apis/bot/v2/hook/你的token  # 可选
export REDIS_PASSWORD=your_redis_password  # 如果 Redis 设置了密码

# 启动监控栈
docker compose up -d
```

## 监控栈架构 (9 个容器)

| 组件 | 版本 | 用途 |
|------|------|------|
| Prometheus | v2.54.0 | 指标采集 & 告警评估 |
| Grafana | 11.3.0 | 可视化仪表盘 & 告警通知 |
| cAdvisor | v0.49.1 | 容器 CPU/内存/IO 指标 |
| Node Exporter | v1.8.2 | 主机 CPU/内存/磁盘/网络 指标 |
| Redis Exporter | v1.67.0 | Redis 内存/连接/命令统计 |
| **MySQL Exporter** | v0.16.0 | **MySQL 连接/慢查询/复制状态 (P3新增)** |
| Loki | 3.2.1 | 日志聚合 |
| Promtail | 3.2.1 | Docker 容器日志采集 |

## 访问地址

| 服务 | 地址 | 账号 |
|------|------|------|
| Prometheus | http://prometheus:9090 (内网) | 无需登录 |
| Grafana | http://grafana:3000 (内网) | admin / `$GRAFANA_ADMIN_PASSWORD` |

> **安全说明**: 所有端口仅内网暴露 (`expose`)，不映射到宿主机，需通过 Nginx 反代访问。

## 自动配置说明（无需手动 UI 操作）

| 配置项 | 文件 | 说明 |
|--------|------|------|
| 数据源 | `grafana/provisioning/datasources/datasource.yml` | Prometheus + Loki 数据源 |
| 仪表盘 | `grafana/provisioning/dashboards/dashboards.yml` + `grafana/dashboards/*.json` | 3 块仪表盘自动加载 |
| Grafana 告警 | `grafana/provisioning/alerting/alerts.yml` | 14 条告警规则 |
| 通知渠道 | `grafana/provisioning/alerting/contactpoints.yml` | 飞书/钉钉 webhook |
| 通知路由 | `grafana/provisioning/alerting/notification-policies.yml` | 按 severity + team 路由 |
| Prometheus 告警 | `rules/alerts.yml` | 原生 Alerting 规则 (补充 MySQL 层面) |

## Grafana 仪表盘 (3 块)

### 1. 肥哥校园 — 应用监控总览 (`feige-overview`)
- JVM 堆内存 / 非堆内存使用
- HTTP 请求 QPS（含 5xx）
- HTTP P99 / P95 响应时间
- HTTP 5xx 错误率
- JVM 线程数（按状态）
- HikariCP 数据库连接池
- JVM GC 次数

### 2. 肥哥校园 — MySQL & Redis 监控 (`feige-db`) (P3新增)
- MySQL 连接数 (活跃/空闲/最大)
- MySQL 连接使用率 (Gauge)
- MySQL 慢查询速率
- MySQL QPS / TPS
- MySQL 查询缓存命中率
- MySQL InnoDB 缓冲池使用
- Redis 内存使用
- Redis 内存使用率 (Gauge)
- Redis 连接客户端数
- Redis 命中率 / 过期 / 驱逐

### 3. 肥哥校园 — 基础设施监控 (`feige-infra`) (P3新增)
- 容器 CPU 使用率 Top 10
- 容器内存使用 Top 10
- 主机 CPU 使用率 (Gauge)
- 主机内存使用率 (Gauge)
- 主机磁盘使用率 (各挂载点)
- 主机网络流量 (接收/发送)
- 容器重启次数 (近1小时)
- 容器运行状态总览
- 主机负载 (Load Average 1/5/15)

## 告警规则一览 (14 条)

### Grafana Alerting (11 条 + 3 条 P3新增)

| # | 告警名称 | 触发条件 | 持续时间 | 级别 | 团队 |
|---|---------|---------|---------|------|------|
| 1 | HTTP 5xx 错误率高 | 5xx 错误率 > 5% | 2m | critical | backend |
| 2 | HTTP P99 响应时间高 | P99 > 2s | 5m | warning | backend |
| 3 | JVM 堆内存使用率高 | 堆内存 > 85% | 5m | warning | backend |
| 4 | 容器频繁重启 | 10m 内重启 > 3 次 | 0s | critical | ops |
| 5 | 数据库连接池使用率高 | HikariCP > 80% | 3m | warning | backend |
| 6 | 主机 CPU 使用率高 | CPU > 80% | 5m | warning | ops |
| 7 | 主机磁盘空间不足 | 磁盘 > 85% | 5m | warning | ops |
| 8 | 后端服务不可用 | Prometheus 抓取失败 | 1m | critical | ops |
| 9 | JVM 线程数过高 | runnable > 200 | 5m | warning | backend |
| 10 | Redis 连接异常 | redis_up == 0 | 1m | critical | backend |
| **11** | **MySQL 连接数使用率高** | **连接 > 80%** | **3m** | **warning** | **backend** |
| **12** | **MySQL 慢查询率过高** | **慢查询 > 1/s** | **5m** | **warning** | **backend** |
| **13** | **Redis 内存使用率高** | **内存 > 80%** | **5m** | **warning** | **backend** |
| **14** | **JVM GC 停顿时间过长** | **GC > 0.5s/s** | **5m** | **warning** | **backend** |

### Prometheus Native Alerting (`rules/alerts.yml`)
- 服务可用性: FeigeServiceDown / RedisDown / MySQLDown
- JVM: JvmHeapUsageHigh / JvmThreadsHigh / JvmGcPauseLong
- MySQL: MySQLTooManyConnections / MySQLSlowQueries / MySQLReplicationBroken
- Redis: RedisMemoryUsageHigh / RedisConnectedClientsHigh
- 基础设施: ContainerRestartFrequent / HostCpuHigh / HostDiskSpaceLow

## 配置飞书告警通知

1. 在飞书群中添加「自定义机器人」，获取 webhook URL
2. 启动监控栈时注入环境变量：

```bash
# 方式一：命令行注入
export FEISHU_WEBHOOK_URL=https://open.feishu.cn/open-apis/bot/v2/hook/你的token
export GRAFANA_ADMIN_PASSWORD=your_secure_password
docker compose up -d

# 方式二：使用 .env 文件
cat > .env << EOF
GRAFANA_ADMIN_PASSWORD=your_secure_password
FEISHU_WEBHOOK_URL=https://open.feishu.cn/open-apis/bot/v2/hook/你的token
REDIS_PASSWORD=your_redis_password
EOF
docker compose up -d
```

## MySQL 监控用户初始化 (P3新增)

MySQL Exporter 需要一个只读监控账户，初始化脚本位于：
`docker/mysql/init/07_mysql_monitor_user.sql`

MySQL 容器启动时自动执行，创建 `feige_monitor` 用户，授予 `PROCESS, REPLICATION CLIENT, SELECT` 权限。

## 测试告警

```bash
# 模拟 5xx 错误（触发 5xx 错误率告警）
for i in $(seq 1 50); do curl -s http://localhost:8082/v1/api/non-existent-endpoint > /dev/null; done
# 多次请求使错误率超过 5% 阈值，2 分钟后飞书应收到告警

# 测试 Prometheus 告警规则加载
curl http://prometheus:9090/api/v1/rules | jq '.data.groups[].rules[].name'

# 热重载 Prometheus 配置（无需重启）
curl -X POST http://prometheus:9090/-/reload
```

## 停止监控栈

```bash
cd docker/monitoring
docker compose down          # 停止（保留数据）
docker compose down -v      # 停止并清除数据
```
