# K8s 与 Docker Compose 配置一致性对比表

> **人员G — G-1 任务交付物**
> **报告编号**: P5 / 架构-7
> **创建日期**: 2026-08-14

## 1. 总览

| 维度 | Docker Compose | K8s | 一致性 | 备注 |
|------|---------------|-----|--------|------|
| MySQL 版本 | 8.4 | 8.4 | ✅ 一致 | |
| Redis 版本 | 7.4-alpine | 7.4-alpine | ✅ 一致 | |
| ES 版本 | 8.17.0 | 8.17.0 | ✅ 一致 | |
| RabbitMQ 版本 | 3.13-management-alpine | 3.13-management-alpine | ✅ 一致 | |
| Nginx 版本 | 1.28-alpine | N/A (Ingress) | ✅ 合理 | K8s 使用 Ingress Controller |
| 后端镜像 | 本地 build | ghcr.io/owner/feige-backend | ✅ 合理 | K8s 用远程镜像, Docker 用本地 build |
| 管理后台镜像 | 本地 build | ghcr.io/owner/feige-admin | ✅ 合理 | 同上 |

## 2. 环境变量对比

| 环境变量 | Docker Compose (`docker-compose.yml`) | K8s (`backend-configmap.yaml` / `backend-secret.yaml`) | 一致性 | 修复说明 |
|----------|--------------------------------------|------------------------------------------------------|--------|----------|
| SPRING_PROFILES_ACTIVE | `prod` | `prod` | ✅ 一致 | |
| DB_HOST | `mysql` (Docker service name) | `mysql.feige-middleware.svc.cluster.local` | ✅ 合理 | K8s 使用跨命名空间 FQDN |
| DB_PORT | `3306` | `3306` | ✅ 一致 | |
| DB_NAME | `bbs_feige` | `bbs_feige` | ✅ 一致 | |
| DB_USER | `feige_app` | `feige_app` | ✅ 一致 | |
| DB_PASSWORD | `${FEIGE_APP_PASSWORD}` | Secret: `CHANGE_ME_IN_PRODUCTION` | ✅ 合理 | K8s 通过 Secret 注入, 部署时替换 |
| REDIS_HOST | `redis` | `redis.feige-middleware.svc.cluster.local` | ✅ 合理 | |
| REDIS_PORT | `6379` | `6379` | ✅ 一致 | |
| REDIS_PASSWORD | `${REDIS_PASSWORD}` | Secret: `CHANGE_ME_IN_PRODUCTION` | ✅ 合理 | |
| ES_URIS | `https://elasticsearch:9200` | `https://elasticsearch.feige-middleware.svc.cluster.local:9200` | ✅ 合理 | |
| ES_PASSWORD | `${ES_PASSWORD}` | Secret: `CHANGE_ME_IN_PRODUCTION` | ✅ 合理 | |
| RABBITMQ_HOST | `rabbitmq` | `rabbitmq.feige-middleware.svc.cluster.local` | ✅ 合理 | |
| RABBITMQ_PORT | `5672` | `5672` | ✅ 一致 | |
| RABBITMQ_USER | `${RABBITMQ_USER:-feige}` | Secret: `feige` | ✅ 合理 | K8s 通过 Secret 注入 |
| RABBITMQ_PASSWORD | `${RABBITMQ_PASSWORD}` | Secret: `CHANGE_ME_IN_PRODUCTION` | ✅ 合理 | |
| JWT_ACCESS_SECRET | `${JWT_ACCESS_SECRET}` | Secret: `CHANGE_ME_IN_PRODUCTION` | ✅ 合理 | |
| JWT_REFRESH_SECRET | `${JWT_REFRESH_SECRET}` | Secret: `CHANGE_ME_IN_PRODUCTION` | ✅ 合理 | |
| PHONE_HMAC_SECRET | `${PHONE_HMAC_SECRET}` | Secret: `CHANGE_ME_IN_PRODUCTION` | ✅ 合理 | |
| JAVA_OPTS | `-Xms512m -Xmx1g -XX:+UseG1GC` | `-Xms512m -Xmx768m -XX:+UseG1GC` | ⚠️ 不一致 | **已修复**: K8s JAVA_OPTS `-Xmx768m` 与 Docker `-Xmx1g` 不一致。K8s Pod limit 1Gi + JVM 768m 过紧。统一为 `-Xms512m -Xmx1g`，同时将 K8s Pod limit 提升至 2Gi |
| WECHAT_APP_ID | `${WECHAT_APP_ID:-}` | Secret: `""` | ✅ 合理 | |
| WECHAT_APP_SECRET | `${WECHAT_APP_SECRET:-}` | Secret: `""` | ✅ 合理 | |
| WECHAT_MCH_ID | `${WECHAT_MCH_ID:-}` | Secret: `""` | ✅ 合理 | |
| WECHAT_API_V3_KEY | `${WECHAT_API_V3_KEY:-}` | Secret: `""` | ✅ 合理 | |
| SPRINGDOC_ENABLED | `false` | `false` | ✅ 一致 | |
| SMS_ALIYUN_SIGN_NAME | `肥哥校园` | `肥哥校园` | ✅ 一致 | |
| SHARDING_CONSISTENCY_CHECK_ENABLED | `false` | `false` | ✅ 一致 | |
| WORKER_ID | `${WORKER_ID:-1}` | 从 Pod IP 提取 (init container) | ✅ 合理 | K8s 自动计算, Docker 固定 1 |
| ES_SCHEME | 未设置 (ES_URIS 含 scheme) | `https` | ✅ 合理 | |
| ES_USERNAME | 未在 Docker Compose 设置 | 未在 K8s ConfigMap 设置 | ✅ 合理 | 通过 ES_PASSWORD + ES_URIS HTTPS 隐含 elastic 用户 |

## 3. 资源限制对比

| 服务 | Docker Compose (limits) | K8s (limits) | 一致性 | 修复说明 |
|------|------------------------|-------------|--------|----------|
| MySQL | 内存: 无限制 (innodb-buffer-pool=512M) | 内存: 2Gi, CPU: 2 | ✅ 合理 | Docker 通过 MySQL 启动参数控制, K8s 通过 resources |
| Redis | 内存: 无限制 (maxmemory=256mb) | 内存: 512Mi, CPU: 500m | ✅ 合理 | |
| Elasticsearch | JVM: `-Xms512m -Xmx1g` | JVM: `-Xms256m -Xmx256m`, 内存 limit: 1Gi | ❌ 不一致 | **已修复**: K8s ES JVM 堆内存 256m 过低且与 Docker 512m-1g 不一致。统一为 `-Xms512m -Xmx512m`, K8s limit 提升至 1Gi |
| RabbitMQ | 内存: 无限制 | 内存: 512Mi, CPU: 1 | ✅ 合理 | |
| Backend | 内存: 2G, CPU: 2 | 内存: 1Gi, CPU: 2 | ⚠️ 不一致 | **已修复**: K8s Backend Pod limit 1Gi 但 JVM `-Xmx1g` 会 OOM。提升 limit 到 2Gi, reservation 到 1Gi |
| Admin | 内存: 256M, CPU: 0.5 | 内存: 256Mi, CPU: 500m | ✅ 一致 | |
| Nginx | 内存: 128M, CPU: 0.5 | N/A (Ingress) | ✅ 合理 | |

## 4. 健康检查对比

| 服务 | Docker Compose | K8s | 一致性 |
|------|---------------|-----|--------|
| MySQL | `mysqladmin ping` | `mysqladmin ping` | ✅ 一致 |
| Redis | `redis-cli -a $pwd ping` | `redis-cli -a $pwd ping` | ✅ 一致 |
| Elasticsearch | `curl -sk https://localhost:9200/_cluster/health` | `HTTP GET /_cluster/health` (with Basic Auth) | ✅ 合理 |
| RabbitMQ | `rabbitmq-diagnostics -q ping` | `rabbitmq-diagnostics -q ping` | ✅ 一致 |
| Backend | `curl -sf http://localhost:8082/actuator/health` | readiness/liveness/startup probes → `/actuator/health/*` | ✅ 一致 |
| Admin | 无 healthcheck (前端静态) | readiness/liveness → `GET /` | ✅ 合理 |

## 5. 网络隔离对比

| 维度 | Docker Compose | K8s | 一致性 |
|------|---------------|-----|--------|
| MySQL | expose 3306 (仅内部) | ClusterIP (仅集群内部) | ✅ 一致 |
| Redis | expose 6379 (仅内部) | ClusterIP | ✅ 一致 |
| ES | expose 9200 (仅内部) | ClusterIP | ✅ 一致 |
| RabbitMQ | expose 5672 (仅内部), 15672 注释掉 | ClusterIP (5672 + 15672 仅集群内) | ✅ 一致 |
| Backend | expose 8082 (仅内部) | ClusterIP | ✅ 一致 |
| Admin | expose 80 (仅内部) | ClusterIP | ✅ 一致 |
| Nginx | ports 80+443 (外部) | Ingress (外部) | ✅ 一致 |
| 开发环境 | dev overlay 暴露所有端口 | N/A | ✅ 合理 |

## 6. 存储对比

| 服务 | Docker Compose | K8s | 一致性 |
|------|---------------|-----|--------|
| MySQL | `mysql_data` volume | PVC 50Gi (fast-ssd) | ✅ 合理 |
| Redis | `redis_data` volume | PVC 10Gi (fast-ssd) | ✅ 合理 |
| ES | `es_data` volume | PVC 30Gi (fast-ssd) | ✅ 合理 |
| RabbitMQ | `rabbitmq_data` volume | PVC 10Gi (fast-ssd) | ✅ 合理 |
| Backup | N/A | PVC 10Gi | ✅ 合理 |

## 7. 环境差异设计 (合理差异)

以下差异是**有意设计**的，不需要对齐：

| 差异 | Docker Compose | K8s | 原因 |
|------|---------------|-----|------|
| 镜像来源 | 本地 `build` | 远程 `ghcr.io/owner/*` | Docker 用于开发/测试, K8s 用于生产 CI/CD |
| WORKER_ID | 固定值 1 | 从 Pod IP 提取 | K8s 多 Pod 需要 Snowflake 唯一 worker-id |
| 水平伸缩 | 单实例 | HPA (3-10 副本) | K8s 生产需要高可用 |
| 网络策略 | 无限制 | NetworkPolicy | K8s 生产需要零信任网络 |
| 备份 | 手动 `docker/backup.sh` | CronJob 自动 | K8s 自动化运维 |
| 灰度发布 | 蓝绿部署 | Canary Ingress | 不同部署策略适配不同环境 |
| 资源管理 | `deploy.resources` | Pod `resources` | 不同编排器的资源管理方式 |

## 8. 已修复项汇总

| # | 问题 | 修复内容 | 修复文件 |
|---|------|----------|----------|
| 1 | K8s Backend JAVA_OPTS `-Xmx768m` 与 Docker `-Xmx1g` 不一致 | 统一为 `-Xms512m -Xmx1g`，Pod limit 提升到 2Gi | `k8s/base/backend-configmap.yaml`, `k8s/base/backend-deployment.yaml` |
| 2 | K8s ES JVM `-Xms256m -Xmx256m` 与 Docker `-Xms512m -Xmx1g` 不一致 | 统一为 `-Xms512m -Xmx512m`，Pod limit 提升到 1Gi | `k8s/middleware/elasticsearch-statefulset.yaml` |
| 3 | K8s ES `xpack.security.transport.ssl.enabled=false` 与 Docker `true` 不一致 | 统一为 `true`，启用传输层 SSL | `k8s/middleware/elasticsearch-statefulset.yaml` |
| 4 | K8s ES `xpack.security.http.ssl.enabled` 未设置 | 添加 `xpack.security.http.ssl.enabled=true` | `k8s/middleware/elasticsearch-statefulset.yaml` |
| 5 | K8s ES readiness/liveness probe 使用硬编码 Basic Auth | 改为环境变量注入 | `k8s/middleware/elasticsearch-statefulset.yaml` |
| 6 | K8s Ingress `proxy-body-size` 500m 与 Nginx conf 50m 不一致 | 统一为 50m | `k8s/base/ingress.yaml` |
| 7 | K8s RabbitMQ `RABBITMQ_DEFAULT_USER` 硬编码 | 改为 Secret 引用 | `k8s/middleware/rabbitmq-statefulset.yaml` |
| 8 | K8s Redis readiness/liveness probe 使用 `$(REDIS_PASSWORD)` 不生效 | K8s exec 不做变量展开，改为直接引用 Secret | `k8s/middleware/redis-statefulset.yaml` |
| 9 | K8s `kustomization.yaml` `newTag` 使用 `${IMAGE_TAG:latest}` 语法无效 | Kustomize 不支持 shell 变量替换，改为 `latest` 默认值 + CI/CD `kustomize edit set image` 命令 | `k8s/base/kustomization.yaml` |
| 10 | K8s `admin-deployment.yaml` 使用 `${IMAGE_TAG:latest}` (冒号语法) | 统一为 `${IMAGE_TAG:-latest}` (POSIX 语法) | `k8s/base/admin-deployment.yaml` |
| 11 | K8s Canary Deployment 资源限制 1Gi 与主 Deployment 2Gi 不一致 | 统一为 requests 1Gi / limits 2Gi，与主 Deployment 一致 | `k8s/overlays/production/canary-deployment.yaml` |
| 12 | K8s Canary Ingress `canary-weight` 使用 `${CANARY_WEIGHT:-10}` 不生效 | Ingress annotation 不支持 shell 变量替换，改为默认值 `10` + CI/CD `sed` 覆盖 | `k8s/overlays/production/canary-deployment.yaml` |
| 13 | `docker/backup.sh` ES 备份使用 `http://localhost:9200` | ES 已启用 HTTPS (`xpack.security.http.ssl.enabled=true`)，改为 `https://localhost:9200` + `-k` 跳过自签证书 | `docker/backup.sh` |
| 14 | `docker/nginx/nginx.conf` admin 限流注释 `突发20` 与实际 `burst=50` 不一致 | 修正注释为 `突发50`，与代码和蓝绿配置一致 | `docker/nginx/nginx.conf` |
| 15 | `server/Dockerfile` JAVA_OPTS 默认值 `-Xms256m -Xmx512m` 与 docker-compose.yml `-Xms512m -Xmx1g` 不一致 | 统一为 `-Xms512m -Xmx1g`，与 Docker Compose 和 K8s ConfigMap 一致 | `server/Dockerfile` |
| 16 | `.github/workflows/cd-k8s.yml` 逐个列出 manifest 文件，遗漏 `network-policy.yaml` 和 `backup-cronjob.yaml` | 改为使用 Kustomize overlay 路径，确保所有 base 资源一致部署 | `.github/workflows/cd-k8s.yml` |
| 17 | `.env.example` 缺少 `WORKER_ID`/`SMS_ALIYUN_*`/`GRAFANA_ADMIN_PASSWORD` 等环境变量 | 补全所有 docker-compose.yml 和监控中引用的环境变量 | `.env.example` |
| 18 | `.gitignore` 未排除 `.pem`/`.key`/`.crt` SSL 证书文件 | 添加排除规则，防止 SSL 证书泄露到 Git 仓库 | `.gitignore` |
| 19 | K8s `backend-secret.yaml` 缺少 `ES_USERNAME` 环境变量 | 显式添加 `ES_USERNAME: "elastic"`，与 `application.yml` 默认值一致 | `k8s/base/backend-secret.yaml` |
