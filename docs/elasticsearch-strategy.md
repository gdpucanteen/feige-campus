# Elasticsearch 启用策略

> **G-5 修复: ES 启用策略文档化**
> **报告编号**: 架构-8
> **创建日期**: 2026-08-14

## 1. 总览

Elasticsearch (ES) 在肥哥校园中用于全文搜索功能。系统设计了 **ES 优先 / MySQL 降级** 的搜索策略，ES 默认禁用，确保在未配置 ES 的环境下系统仍可正常运行。

## 2. ES 配置

### 2.1 应用层配置 (`application.yml`)

```yaml
elasticsearch:
  enabled: ${ES_ENABLED:false}        # 默认禁用
  scheme: ${ES_SCHEME:https}          # HTTPS
  host: ${ES_HOST:localhost}
  port: ${ES_PORT:9200}
  username: ${ES_USERNAME:elastic}
  password: ${ES_PASSWORD:}
```

### 2.2 Docker Compose 配置

ES 在 `docker-compose.yml` 中已配置，但 **默认不启用应用层连接**：
- ES 容器始终启动（为将来启用搜索做准备）
- 应用层 `ES_ENABLED=false`（默认），搜索请求降级到 MySQL LIKE 查询
- ES 容器配置了 X-Pack 安全认证 + HTTP/传输层 SSL

### 2.3 K8s 配置

ES 在 `k8s/middleware/elasticsearch-statefulset.yaml` 中以 StatefulSet 部署，与 Docker Compose 配置一致。

## 3. 启用/禁用策略

### 3.1 默认策略（ES 禁用）

| 配置项 | 值 | 说明 |
|--------|-----|------|
| `ES_ENABLED` | `false` | 应用层不连接 ES |
| 搜索请求 | MySQL LIKE 降级 | `SearchServiceImpl` 检查 `isAvailable()`，返回 MySQL 结果 |
| ES 容器 | 仍启动 | 为将来启用做准备，但不消耗应用层连接 |

### 3.2 启用 ES 步骤

1. **确认 ES 容器健康**:
   ```bash
   docker compose ps elasticsearch
   docker exec feige-es curl -sk -u "elastic:$ES_PASSWORD" https://localhost:9200/_cluster/health
   ```

2. **设置环境变量**:
   ```bash
   # 在 .env 文件中添加
   ES_ENABLED=true
   ES_PASSWORD=your_strong_es_password_here
   ```

3. **重启后端**:
   ```bash
   docker compose restart backend
   ```

4. **验证 ES 连接**:
   ```bash
   # 检查后端健康状态（含 ES 组件）
   curl http://localhost:8082/actuator/health
   ```

5. **执行全量索引**:
   ```bash
   # 通过管理接口触发全量索引
   curl -X POST http://localhost:8082/v1/admin/es/reindex -H "Authorization: Bearer $ADMIN_TOKEN"
   ```

### 3.3 禁用 ES 步骤

1. 在 `.env` 中设置 `ES_ENABLED=false`
2. 重启后端: `docker compose restart backend`
3. 搜索请求自动降级到 MySQL LIKE 查询

## 4. 降级机制

### 4.1 搜索降级流程

```
用户发起搜索请求
       ↓
SearchServiceImpl.searchContent()
       ↓
  esSearchService.isAvailable()
       ↓
    ├── true → ES 搜索
    │         ↓
    │     ES 返回结果?
    │       ├── 是 → 返回 ES 结果
    │       └── 否 → 降级到 MySQL
    │
    └── false → MySQL LIKE 搜索
```

### 4.2 索引降级流程

```
内容发布/更新
       ↓
EsIndexConsumer (异步 MQ 消费)
       ↓
  esSearchService.isAvailable()
       ↓
    ├── true → ES 索引写入
    └── false → 跳过（不影响主流程）
```

### 4.3 isAvailable() 检查

```java
public boolean isAvailable() {
    if (!enabled) return false;  // ES_ENABLED=false 直接返回 false
    // 检查 ES 连接状态（缓存 60s）
    // ...
}
```

## 5. ES 容器配置 (Docker Compose)

| 配置项 | 值 | 说明 |
|--------|-----|------|
| 镜像 | `elasticsearch:8.17.0` | 最新稳定版 |
| 单节点模式 | `discovery.type=single-node` | 适合中小规模 |
| X-Pack 安全 | `enabled=true` | 启用认证 |
| HTTP SSL | `enabled=true` | HTTPS 访问 |
| 传输层 SSL | `enabled=true` | 节点间加密 |
| JVM 堆内存 | `-Xms512m -Xmx512m` | 适合开发/中等负载 |
| 健康检查 | `curl -sk .../_cluster/health` | 检查集群状态 |
| 数据卷 | `es_data` | 持久化存储 |

## 6. 性能考虑

| 场景 | ES 启用 | ES 禁用 |
|------|---------|---------|
| 全文搜索 | 快速（倒排索引） | 慢（LIKE 全表扫描） |
| 搜索结果排序 | 相关性评分排序 | 按时间排序 |
| 大数据量 (>10万帖子) | 推荐 | 性能下降 |
| 小数据量 (<1万帖子) | 可选 | MySQL 足够 |
| 部署复杂度 | 高 | 低 |
| 内存占用 | +512MB (JVM) | 0 |

## 7. 监控

### ES 集群健康

```bash
# 集群状态
curl -sk -u "elastic:$ES_PASSWORD" https://localhost:9200/_cluster/health

# 节点信息
curl -sk -u "elastic:$ES_PASSWORD" https://localhost:9200/_nodes

# 索引列表
curl -sk -u "elastic:$ES_PASSWORD" https://localhost:9200/_cat/indices?v
```

### 应用层 ES 状态

```bash
# 后端健康检查（含 ES 组件）
curl http://localhost:8082/actuator/health
```

## 8. 开发环境 ES

开发环境可通过 `docker-compose.dev.yml` 暴露 ES 端口:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d elasticsearch
# ES 管理界面: https://localhost:9200
```

## 9. 常见问题

| 问题 | 原因 | 解决方案 |
|------|------|----------|
| 搜索结果为空 | ES_ENABLED=true 但 ES 未索引 | 执行全量索引 |
| 后端启动报 ES 连接错误 | ES 容器未启动或密码错误 | 检查 ES 容器状态和密码 |
| 搜索速度慢 | ES 禁用，降级到 MySQL | 启用 ES 或优化 MySQL 索引 |
| ES 健康检查失败 | SSL 证书或密码问题 | 检查 `ES_PASSWORD` 环境变量 |
