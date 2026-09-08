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

## 监控栈架构 (10 个容器)

| 组件 | 版本 | 用途 |
|------|------|------|
| Prometheus | v2.54.0 | 指标采集 & 告警评估 |
| Grafana | 11.3.0 | 可视化仪表盘 & 告警通知 |
| cAdvisor | v0.49.1 | 容器 CPU/内存/IO 指标 |
| Node Exporter | v1.8.2 | 主机 CPU/内存/磁盘/网络 指标 |
| Redis Exporter | v1.67.0 | Redis 内存/连接/命令统计 |
| MySQL Exporter | v0.16.0 | MySQL 连接/慢查询/复制状态 (P3) |
| **Blackbox Exporter** | v0.26.0 | **HTTP/TCP/ICMP 探针 + SSL 证书监控 (P3新增)** |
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
| 仪表盘 | `grafana/provisioning/dashboards/dashboards.yml` + `grafana/dashboards/*.json` | 5 块仪表盘自动加载 |
| Grafana 告警 | `grafana/provisioning/alerting/alerts.yml` | 16 条告警规则 |
| 通知渠道 | `grafana/provisioning/alerting/contactpoints.yml` | 飞书/钉钉 webhook |
| 通知路由 | `grafana/provisioning/alerting/notification-policies.yml` | 按 severity + team 路由 |
| Prometheus 告警 | `rules/alerts.yml` | 原生 Alerting 规则 (含 MySQL + Blackbox) |
| Blackbox 配置 | `blackbox.yml` | HTTP/TCP/ICMP 探针模块配置 |

## Grafana 仪表盘 (6 块)

### 1. 肥哥校园 — 应用监控总览 (`feige-overview`)
- JVM 堆内存 / 非堆内存使用
- HTTP 请求 QPS（含 5xx）
- HTTP P99 / P95 响应时间
- HTTP 5xx 错误率
- JVM 线程数（按状态）
- HikariCP 数据库连接池
- JVM GC 次数

### 2. 肥哥校园 — MySQL & Redis 监控 (`feige-db`) (P3)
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

### 3. 肥哥校园 — 基础设施监控 (`feige-infra`) (P3)
- 容器 CPU 使用率 Top 10
- 容器内存使用 Top 10
- 主机 CPU 使用率 (Gauge)
- 主机内存使用率 (Gauge)
- 主机磁盘使用率 (各挂载点)
- 主机网络流量 (接收/发送)
- 容器重启次数 (近1小时)
- 容器运行状态总览
- 主机负载 (Load Average 1/5/15)

### 4. 肥哥校园 — 业务指标监控 (`feige-business`) (P3)
- 发帖量 (按类型)
- 评论发布量
- 用户登录次数 (按方式)
- 活跃用户 / 注册总数
- 二手交易 — 发布量 / 订单量
- 二手交易金额 (累计, 元)
- 帖子搜索量 (ES vs MySQL)
- 互动总量 (点赞/查看/搜索)
- 领域事件发布量 (按类型)
- 领域事件处理失败
- 发帖耗时 (P50/P95/P99)

### 5. 肥哥校园 — 黑盒探针 & SSL 证书监控 (`feige-blackbox`) (P3新增)
- 端点可用性总览 (UP/DOWN)
- 探针响应时间
- HTTP 状态码
- SSL 证书剩余天数
- TCP 端口连通性
- DNS 解析耗时
- SSL 握手耗时
- 探针失败率 (近1小时)
- HTTP 内容长度

### 6. 肥哥校园 — 日志告警监控 (`feige-loki-alerts`) (P3新增)
- ERROR 日志计数 (近5分钟)
- WARN 日志计数 (近10分钟)
- 异常 StackTrace 计数 (近5分钟)
- OOM 风险计数 (近5分钟)
- 日志级别分布趋势
- ERROR 日志详情 (实时)
- 数据库连接异常日志 (HikariPool)
- 按 Logger 分类的错误日志计数 (Top 10)

## 告警规则一览 (21 条)

### Grafana Alerting (21 条)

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
| 11 | MySQL 连接数使用率高 | 连接 > 80% | 3m | warning | backend |
| 12 | MySQL 慢查询率过高 | 慢查询 > 1/s | 5m | warning | backend |
| 13 | Redis 内存使用率高 | 内存 > 80% | 5m | warning | backend |
| 14 | JVM GC 停顿时间过长 | GC > 0.5s/s | 5m | warning | backend |
| **15** | **端点不可达** | **probe_success == 0** | **2m** | **critical** | **ops** |
| **16** | **SSL 证书即将过期** | **剩余 < 14天** | **1h** | **warning** | **ops** |
| **17** | **ERROR 日志突增 (Loki)** | **ERROR > 10条/5min** | **2m** | **critical** | **backend** |
| **18** | **WARN 日志大量堆积 (Loki)** | **WARN > 100条/10min** | **5m** | **warning** | **backend** |
| **19** | **检测到异常 StackTrace (Loki)** | **NPE/OOM/SOF等 > 0** | **1m** | **critical** | **backend** |
| **20** | **数据库连接异常 (Loki)** | **HikariPool错误 > 3条/5min** | **2m** | **warning** | **backend** |
| **21** | **OOM 内存溢出风险 (Loki)** | **OOM关键字 > 0** | **0s** | **critical** | **backend** |

### Prometheus Native Alerting (`rules/alerts.yml`)
- 服务可用性: FeigeServiceDown / RedisDown / MySQLDown
- JVM: JvmHeapUsageHigh / JvmThreadsHigh / JvmGcPauseLong
- MySQL: MySQLTooManyConnections / MySQLSlowQueries / MySQLReplicationBroken
- Redis: RedisMemoryUsageHigh / RedisConnectedClientsHigh
- 基础设施: ContainerRestartFrequent / HostCpuHigh / HostDiskSpaceLow
- **黑盒探针**: BlackboxProbeFailed / BlackboxProbeSlow / SslCertExpiringSoon / SslCertExpired / TcpPortUnreachable / DnsLookupFailed / HttpStatusCodeAbnormal
- **日志告警 (Loki)**: ERROR日志突增 / WARN日志堆积 / StackTrace检测 / HikariPool连接异常 / OOM内存溢出

## Blackbox 探针监控目标 (P3新增)

### HTTP 探针 (每15s)
| 目标 | 用途 |
|------|------|
| `http://backend:8082/actuator/health` | 后端健康检查（经 feige-net 直连，BUG-16修复） |
| `http://backend:8082/` | 后端 API 入口 |
| `http://api.feige-campus.com/health` | Nginx 反代 API |
| `http://admin.feige-campus.com/` | Nginx 反代 Admin |

### HTTPS 探针 (每60s)
| 目标 | 用途 |
|------|------|
| `https://api.feige-campus.com/health` | HTTPS API + SSL 证书 |
| `https://admin.feige-campus.com/` | HTTPS Admin + SSL 证书 |
| `https://api.weixin.qq.com/` | 微信 API 外部依赖可达性 |
| `https://oss-cn.aliyuncs.com/` | 阿里云 OSS 外部依赖可达性 |

### TCP 端口探针 (每15s)
| 端口 | 服务 |
|------|------|
| `mysql:3306` | MySQL |
| `redis:6379` | Redis |
| `rabbitmq:5672` | RabbitMQ AMQP |
| `elasticsearch:9200` | Elasticsearch |
| `backend:8082` | 后端服务 |

> BUG-16修复: 采集/探针目标已从 host.docker.internal 改为容器服务名（监控栈加入主栈
> feige-net 外部网络）。需先启动主栈（`docker compose up -d`）再启动监控栈。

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

## MySQL 监控用户初始化 (P3)

MySQL Exporter 需要一个只读监控账户，初始化脚本位于：
`docker/mysql/init/07_mysql_monitor_user.sh`

MySQL 容器首次初始化时自动执行，创建 `feige_monitor` 用户（来源限 172.16.0.0/12 网段，
权限为 `PROCESS, REPLICATION CLIENT` + `SELECT ON performance_schema.*`）。
密码来自环境变量 `MYSQL_MONITOR_PASSWORD`（主栈 `.env` 强制配置），
需与 `mysqld-exporter.my.cnf`（由 `mysqld-exporter.my.cnf.example` 复制）中的密码一致。

> BUG-17修复: 原硬编码弱口令 `monitor_pass` 的 07_mysql_monitor_user.sql 已删除。
> BUG-7修复: mysqld-exporter v0.16.0 不再支持 DATA_SOURCE_NAME，必须使用 my.cnf 配置文件。

## 测试告警

```bash
# 模拟 5xx 错误（触发 5xx 错误率告警）
for i in $(seq 1 50); do curl -s http://localhost:8082/v1/api/non-existent-endpoint > /dev/null; done

# 测试 Blackbox 探针 (手动调用)
curl 'http://localhost:9115/probe?module=http_2xx&target=http://localhost:8082/actuator/health'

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
