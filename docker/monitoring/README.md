# 肥哥校园监控栈使用说明 (Day 13~14)

## 快速启动

```bash
cd docker/monitoring
docker compose up -d
```

## 访问地址

| 服务 | 地址 | 账号 |
|------|------|------|
| Prometheus | http://localhost:9090 | 无需登录 |
| Grafana | http://localhost:3000 | admin / admin（或环境变量 `GRAFANA_ADMIN_PASSWORD`） |

## 前置条件

1. **后端服务已启动**且监听 `localhost:8082`
2. 后端 `/actuator/prometheus` 端点可访问（已在 `application.yml` 中暴露）
3. Docker 已安装

## 自动配置说明（无需手动 UI 操作）

以下配置通过 Grafana Provisioning 自动加载：

| 配置项 | 文件 | 说明 |
|--------|------|------|
| 数据源 | `grafana/provisioning/datasources/datasource.yml` | 自动添加 Prometheus 数据源 |
| 仪表盘 | `grafana/provisioning/dashboards/dashboards.yml` + `grafana/dashboards/*.json` | 自动加载监控面板 |
| 告警规则 | `grafana/provisioning/alerting/alerts.yml` | 自动加载 3 条告警规则 |
| 通知渠道 | `grafana/provisioning/alerting/contactpoints.yml` | 飞书/钉钉 webhook |
| 通知路由 | `grafana/provisioning/alerting/notification-policies.yml` | 告警路由策略 |

## 配置飞书告警通知

1. 在飞书群中添加「自定义机器人」，获取 webhook URL
2. 启动监控栈时注入环境变量：

```bash
# 方式一：命令行注入
FEISHU_WEBHOOK_URL=https://open.feishu.cn/open-apis/bot/v2/hook/你的token \
  docker compose up -d

# 方式二：使用 .env 文件
echo 'FEISHU_WEBHOOK_URL=https://open.feishu.cn/open-apis/bot/v2/hook/你的token' > .env
docker compose up -d
```

## 告警规则一览

| 告警名称 | 触发条件 | 持续时间 | 级别 |
|---------|---------|---------|------|
| HTTP 5xx 错误率高 | 5xx 错误率 > 5% | 2min | critical |
| HTTP P99 响应时间高 | P99 > 2s | 5min | warning |
| JVM 堆内存使用率高 | 堆内存使用率 > 85% | 5min | warning |

## 测试告警

```bash
# 模拟 5xx 错误（触发 5xx 错误率告警）
curl http://localhost:8082/v1/api/non-existent-endpoint
# 多次请求使错误率超过 5% 阈值，2 分钟后飞书应收到告警
```

## 监控面板内容

仪表盘「肥哥校园 — 应用监控总览」包含：
- JVM 堆内存 / 非堆内存使用
- HTTP 请求 QPS（含 5xx）
- HTTP P99 / P95 响应时间
- HTTP 5xx 错误率
- JVM 线程数（按状态）
- HikariCP 数据库连接池
- JVM GC 次数

## 停止监控栈

```bash
cd docker/monitoring
docker compose down          # 停止（保留数据）
docker compose down -v       # 停止并清除数据
```
