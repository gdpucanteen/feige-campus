# 发布与回滚手册（历史归档）

> **退役声明（V2-only）**：本文描述的是旧应用的 Compose 蓝绿 / Kubernetes 双轨道发布链路，已不再适用于当前代码。不要执行本文中的旧脚本、旧 Compose 文件、旧 Kubernetes 清单或旧后端命令，也不要把本文的“当前生产默认”理解为 V2 状态。V2 的唯一上线依据是 [`V2-RELEASE-CHECKLIST.md`](./V2-RELEASE-CHECKLIST.md)、[`V2-OPERATIONS.md`](./V2-OPERATIONS.md)、[`V2-RECOVERY-DRILL.md`](./V2-RECOVERY-DRILL.md)、`docker-v2/`、`k8s-v2/` 和 `scripts/v2/`。

> 适用版本：以当前工作树为准（2026-09-09 编写）。本手册所有参数均直接取自 `scripts/blue-green-deploy.sh`、`scripts/blue-green-rollback.sh`、`k8s/verify-deploy.sh`、`.github/workflows/cd.yml`、`.github/workflows/cd-k8s.yml`，修改脚本时请同步更新本文。
>
> 相关文档：[数据库迁移说明](./DATABASE-MIGRATIONS.md) · [已知问题与运维事项](./KNOWN-ISSUES-AND-OPS.md) · [管理端接口清单](../admin-api.md) · [审计报告索引](../README.md)

---

## 1. 发布轨道总览

项目提供两套互斥的发布轨道，**同一环境只能选择其一**：

| 轨道 | 适用场景 | 入口 | 核心文件 | 回滚方式 |
|---|---|---|---|---|
| **Compose 蓝绿** | 单机/少量宿主机的 Docker Compose 部署（当前生产默认） | `scripts/blue-green-deploy.sh` | `docker-compose.yml`、`docker-compose.blue-green-base.yml`、`docker-compose.blue.yml`、`docker-compose.green.yml`、`docker/nginx/nginx-blue-green.conf` | `scripts/blue-green-rollback.sh`（10 分钟窗口内旧环境仍在线，切 Nginx upstream 即回滚） |
| **K8s 双轨道** | 集群部署（staging → production，可选 canary 灰度） | `k8s/verify-deploy.sh [staging\|production]` / `kubectl apply -k k8s/overlays/<env>` | `k8s/base/*`、`k8s/overlays/staging`、`k8s/overlays/production`（含 `canary-deployment.yaml`）、`k8s/middleware/*` | `kubectl rollout undo`；canary 直接删灰度 Deployment/Ingress |

CI/CD 对应关系：

| 工作流 | 触发 | 动作 |
|---|---|---|
| `.github/workflows/cd.yml` | CI 通过后（`workflow_run`）/ 手动选择环境 | 构建 backend/admin 镜像推 GHCR → staging 走 `docker compose up -d --wait backend admin` + `docker exec feige-backend curl /actuator/health` → production 通过 SSH 在 `/opt/feige-campus` 执行 `./scripts/blue-green-deploy.sh` |
| `.github/workflows/cd-k8s.yml` | 同上 | 构建镜像 → `kubectl apply -k k8s/overlays/staging`（命名空间 `feige-staging`）→ `kubectl rollout status deployment/backend` → production 同流程（命名空间 `feige-prod`） |

选型建议：单节点或双节点直接用 Compose 蓝绿；需要 HPA 自动扩缩/多副本时再迁 K8s，两者不要混跑。

---

## 2. 发布前置检查

以下项在任何一条轨道发布前都必须完成（可作为发布单的勾选项）：

| # | 检查项 | 命令 / 依据 |
|---|---|---|
| 1 | 门禁脚本全绿 | `node scripts/check-api-route-sync.mjs`、`node scripts/check-api-types.mjs`、`node scripts/check-migration-consistency.mjs`、`node scripts/check-pii-masking.mjs`、`./scripts/security-gate.sh` |
| 2 | 后端与前端测试通过 | `cd server && mvn test`；`pnpm test`（admin/mini Vitest）；`pnpm --filter @feige/admin e2e`（Playwright） |
| 3 | 数据库迁移已评审 | 新增的 `V*.sql` 有对应 `rollback/U*.sql`（`check-migration-consistency.mjs` 强制最新版本必须有回滚）；高风险迁移（动态 DDL / 全表转换）已评估锁表窗口，见 [DATABASE-MIGRATIONS.md](./DATABASE-MIGRATIONS.md) |
| 4 | `.env` 生产值核对 | 所有 `your_*_here` 样例值已替换；`PAYMENT_CALLBACK_IP_WHITELIST`、`TRUSTED_PROXY_PREFIXES`、`SPRINGDOC_ENABLED=false` 已按生产拓扑配置；`./scripts/check-env-consistency.sh` 通过 |
| 5 | RabbitMQ 队列参数变更确认 | 若本次发布修改了 `RabbitMQConfig.java` 中任何 `QueueBuilder...withArgument(...)`，需按第 6 节安排"删队列重建"维护窗口 |
| 6 | 破坏性默认值披露 | 本次是否包含需要在发布说明中醒目标注的行为变更（例如教务系统 HTTPS 强制、ES 启用双条件），见 [KNOWN-ISSUES-AND-OPS.md](./KNOWN-ISSUES-AND-OPS.md) |
| 7 | 回滚方案已写入发布单 | 明确回滚命令、负责人、回滚决策时限（Compose 轨道旧环境仅保留 10 分钟） |
| 8 | 备份 | 发布前执行一次 `docker/backup.sh`（Compose）或确认 `k8s/base/backup-cronjob.yaml` 最近一次成功 |

---

### CI 外部质量门禁

`.github/workflows/ci.yml` 中 SonarQube 默认不执行，只有仓库变量 `SONAR_ENABLED=true` 时才启用。启用前必须配置 `SONAR_TOKEN`、`SONAR_HOST_URL`（以及项目需要的 `SONAR_ORGANIZATION`）；工作流会先校验凭证，扫描或质量门禁失败会阻断 CI。未启用时 job 显式跳过，不得把跳过状态解释为 Sonar 已通过。Trivy、OWASP Dependency-Check 和 kube-linter 已是强阻断项，发布前应保存其 Linux CI 工件。

## 3. Compose 蓝绿发布流程

### 3.1 拓扑与固定参数

| 参数 | 值 | 出处 |
|---|---|---|
| 项目根目录 | 优先 `/opt/feige-campus`，不存在则取脚本所在仓库根 | `blue-green-deploy.sh` `PROJECT_ROOT` |
| Blue 后端端口 | `8083`（容器 `feige-backend-blue`） | `BACKEND_BLUE_PORT` |
| Green 后端端口 | `8085`（容器 `feige-backend-green`） | `BACKEND_GREEN_PORT` |
| Admin 容器 | `admin-blue:80` / `admin-green:80` | `nginx-blue-green.conf` upstream |
| 健康检查路径 | `GET /actuator/health`，要求响应含 `"status":"UP"` | `HEALTH_CHECK_PATH` |
| 健康检查等待 | 最多 `30 次 × 5 秒 = 150 秒` | `MAX_RETRIES`/`RETRY_INTERVAL` |
| Nginx 切流方式 | 修改 `nginx-blue-green.conf` 中 `upstream backend_active { }` / `upstream admin_active { }` 块内的 server 行，`nginx -t` 通过后 `nginx -s reload` | 脚本 Step 6 |
| 旧环境保留 | 切流成功后 `nohup sleep 600` 再 `docker compose stop backend-<old> admin-<old>`，日志在 `/tmp/feige-cleanup-<old>.log` | 脚本 Step 8 |

Blue 与 Green 是 `docker-compose.blue-green-base.yml` 中的**独立 service**（`backend-blue`/`backend-green`/`admin-blue`/`admin-green`），可以同时在线；中间件（mysql/redis/rabbitmq/nginx）由 `docker-compose.yml` 提供且只有一套。

### 3.2 执行步骤（脚本实际为 8 步）

```bash
cd /opt/feige-campus
./scripts/blue-green-deploy.sh            # 自动检测活跃环境并部署到另一侧
./scripts/blue-green-deploy.sh green      # 或显式指定目标
```

| 步骤 | 脚本动作 | 失败时行为 |
|---|---|---|
| 1/8 拉代码 | `git stash` → `git pull origin main` → `git stash pop`（非 git 目录跳过） | pull 失败仅告警继续 |
| 2/8 拉镜像 | `docker compose pull`；同时 `install -d -o 999 -g 999 logs/mysql`（慢查询日志目录，需 root） | 目录创建失败仅提示手动执行 |
| 3/8 Nginx 配置 | 若 `feige-nginx` 未运行则 `up -d mysql redis rabbitmq nginx`；若 nginx 未加载蓝绿配置则 `up -d --no-deps nginx` 并校验 `backend_active` 存在 | 校验失败 `exit 1` |
| 4/8 启动目标环境 | `up -d --build --no-deps backend-<target> admin-<target>` | — |
| 5/8 健康检查 | 轮询 `http://localhost:<port>/actuator/health` 直到 `"status":"UP"` | 超时 → 打印容器最后 20 行日志 → `stop` 目标环境 → `exit 1`（**活跃环境未被触碰**） |
| 6/8 切换 upstream | 备份配置到 `.bak` → awk 精确替换 `backend_active`/`admin_active` 块 → 验证 → `nginx -t` → `nginx -s reload` | 任一步失败恢复 `.bak`、停止目标环境、`exit 1` |
| 7/8 切换后验证 | 直连目标端口健康检查 + 经 Nginx `GET :80/v1/content/list` 期望 200/401（443 同样探测但不阻断） | 任一失败 → 恢复 `.bak` 并 reload → 停止目标环境 → `exit 1`（自动回滚） |
| 8/8 保留旧环境 | 后台 10 分钟后自动 `stop` 旧环境 | — |

### 3.3 发布后观察清单（10 分钟窗口内完成）

- `docker logs -f feige-backend-<target>` 无 ERROR 风暴，Flyway 输出 `Successfully applied N migrations` 或 `Schema is up to date`
- RabbitMQ 管理台（15672）：`feige.payment.callback.queue`、`feige.ai.content.moderation.queue` 消费者数 > 0，无 PRECONDITION_FAILED 错误
- 支付回调、登录、发帖三条链路手工冒烟
- Grafana `overview` 面板 5xx 比例无突增

---

## 4. Compose 蓝绿回滚流程

### 4.1 10 分钟窗口内（旧环境仍运行）

```bash
./scripts/blue-green-rollback.sh          # 自动把 upstream 切回另一侧
./scripts/blue-green-rollback.sh blue     # 或显式指定回滚目标
```

| 步骤 | 脚本动作 |
|---|---|
| 1/5 | 检查回滚目标容器是否在运行；未运行则 `up -d --no-deps backend-<target> admin-<target>` 并等待健康（同样 150 秒上限） |
| 2/5 | 备份 Nginx 配置 → awk 切换 `backend_active`/`admin_active` → `nginx -t` → `nginx -s reload` |
| 3/5 | `stop` 当前（失败）环境 |
| 4/5 | 直连目标端口健康检查，失败仅打印容器日志（不再自动回退） |
| 5/5 | 输出当前活跃环境、端口、配置备份路径 |

### 4.2 10 分钟窗口外（旧环境已被自动 stop）

旧容器只是 `stop` 而非 `rm`，镜像仍在本地，回滚脚本 Step 1 会自动 `up -d` 拉起。但如果本次发布**同时执行了不可逆的数据库迁移**，仅回滚应用是不够的，须按 [DATABASE-MIGRATIONS.md 第 5 节](./DATABASE-MIGRATIONS.md#5-回滚约定应用层操作流程) 执行对应 `rollback/U*.sql`，并注意数据回滚窗口内产生的新写入。

### 4.3 回滚决策原则

| 现象 | 处置 |
|---|---|
| 健康检查失败 / 切流后验证失败 | 脚本已自动回滚，无需手动操作；查 `docker logs --tail 200 feige-backend-<target>` 定位 |
| 应用可用但业务错误率上升 | 立即执行 `blue-green-rollback.sh`，再排查 |
| 应用可用但支付回调堆积 | 先看 RabbitMQ 队列参数是否冲突（第 6 节），队列问题不一定需要回滚应用 |
| Flyway 迁移失败导致启动失败 | 健康检查必然失败并自动回滚；修复迁移脚本后重新发布，不要手工改 `flyway_schema_history` |

---

## 5. K8s 发布

### 5.1 环境与命名空间

| Overlay | 命名空间 | 说明 |
|---|---|---|
| `k8s/overlays/staging` | `feige-staging` | 副本数由 `replica-patch.yaml` 缩减；自带 `namespace.yaml` |
| `k8s/overlays/production` | `feige-prod` | 含 `canary-deployment.yaml`（`track: canary` 标签，主 Service 只选 `track: stable`） |

中间件（MySQL/Redis/RabbitMQ/ES）由 `k8s/middleware/*-statefulset.yaml` 提供，NetworkPolicy 见 `k8s/base/network-policy.yaml`。

### 5.2 verify-deploy.sh 8 步校验

```bash
./k8s/verify-deploy.sh staging       # 默认 staging
./k8s/verify-deploy.sh production
```

| 步骤 | 动作 | 阻断条件 |
|---|---|---|
| 1/8 | `kubectl cluster-info` | 连不上集群 `exit 1` |
| 2/8 | `kubectl apply -f k8s/base/namespace.yaml` | — |
| 3/8 | apply `backend-configmap.yaml`；**不 apply `backend-secret.yaml`**，只校验 `backend-secret` 存在且不含 `CHANGE_ME_IN_PRODUCTION` 占位值 | Secret 缺失或含占位值 `exit 1` |
| 4/8 | `kubectl apply -k k8s/overlays/<env>` | — |
| 5/8 | `kubectl wait --for=condition=ready pod -l app=backend --timeout=300s` | 超时仅告警并打印 Pod 列表 |
| 6/8 | 校验 HPA 存在 | 仅告警 |
| 7/8 | 校验 Ingress 存在 | 仅告警 |
| 8/8 | 取 backend Service ClusterIP 做健康检查 | 仅告警 |

Secret 必须先由运维用 `kubectl create secret generic backend-secret --from-literal=... -n <ns>` 创建，仓库里的 `backend-secret.yaml` 只是模板。

### 5.3 灰度（canary）

1. `kubectl apply -f k8s/overlays/production/canary-deployment.yaml -n feige-prod`（包含 `backend-canary` Deployment + canary Ingress，初始 `nginx.ingress.kubernetes.io/canary-weight: 10`）
2. 观察指标后按 `10 → 25 → 50 → 100` 调整 `canary-weight`
3. 验证通过：把主 Deployment 镜像升级到同版本，删除 canary Deployment 与 canary Ingress
4. 验证失败：直接删除 canary Deployment/Ingress，主流量不受影响

### 5.4 回滚

```bash
kubectl rollout undo deployment/backend -n feige-prod
kubectl rollout undo deployment/admin   -n feige-prod
kubectl rollout status deployment/backend -n feige-prod --timeout=300s
```

如需回到指定版本：`kubectl rollout history deployment/backend -n feige-prod` 查看 revision 后 `--to-revision=<n>`。数据库回滚同样参照 [DATABASE-MIGRATIONS.md](./DATABASE-MIGRATIONS.md)。

---

## 6. 发布窗口注意事项

### 6.1 RabbitMQ 队列参数变更必须删队列重建

`server/feige-web/src/main/java/com/feige/web/config/RabbitMQConfig.java` 用 `QueueBuilder.durable(...).withArgument(...)` 声明队列。RabbitMQ 对**已存在**的队列不允许原地变更参数（`x-message-ttl`、`x-dead-letter-exchange` 等），新旧声明不一致时应用启动会收到 `PRECONDITION_FAILED - inequivalent arg`，对应消费者无法启动。

当前队列声明（以代码为准）：

| 队列 | 参数 | 备注 |
|---|---|---|
| `feige.payment.callback.queue` | `x-dead-letter-exchange=feige.dlx.exchange`，**无 TTL** | R05-BUG-12 修复移除了原 `x-message-ttl=7200000`。从旧环境升级时必须删除并重建该队列 |
| `feige.notification.queue` | DLX + `x-message-ttl=86400000`（24h） | |
| `feige.es.index.queue` | DLX + `x-message-ttl=3600000`（1h） | |
| `feige.dlx.queue` | 无参数（fanout 绑定 `feige.dlx.exchange`） | |
| `feige.ai.content.moderation.queue` 等 AI 队列 | 见 `AIMqConfig.java`；消费容器使用 `aiListenerContainerFactory`（AUTO ACK） | |

维护窗口操作（以 payment 队列为例）：

```bash
# 1. 停止全部消费者（蓝绿两侧都停）或确认队列已被消费空
docker exec feige-rabbitmq rabbitmqctl list_queues name messages consumers
# 2. 删除旧队列（消息将丢失，务必先确认 messages=0）
docker exec feige-rabbitmq rabbitmqctl delete_queue feige.payment.callback.queue
# 3. 启动新版本应用，RabbitAdmin 会按新参数重新声明
```

如果队列中仍有未消费消息，应先让旧版本消费完毕，或用 `rabbitmqadmin export` 备份后再删除。

### 6.2 Flyway 在应用启动时自动执行

`application.yml` 中 `spring.flyway.enabled=${FLYWAY_ENABLED:true}`、`baseline-version: 0`、`locations: classpath:db/migration`。蓝绿部署的目标环境启动即会对**共享的同一个数据库**执行迁移，因此：

- 迁移必须向后兼容旧版本应用（旧环境在 10 分钟窗口内仍在读写同一库）；
- 破坏性 DDL（删列/改类型）需拆成"先加后删"两次发布；
- `sharding` profile 下 `ShardingFlywayConfig` 会额外执行 `db/migration/sharding/V_sharding_001__create_shard_tables.sql`。

详见 [DATABASE-MIGRATIONS.md](./DATABASE-MIGRATIONS.md)。

### 6.3 需要在发布说明中强制披露的行为变更

| 变更 | 影响 | 处置选项 |
|---|---|---|
| 教务系统登录地址非 HTTPS 时 fail-fast（`EduSystemServiceImpl` + `EduSystemProperties.allowInsecure` 默认 false） | 以 HTTP 教务地址运行且未配置 `passwordEncryptMode=rsa-zhengfang` 的存量部署，升级后课表导入返回 `SERVICE_UNAVAILABLE` | ① 教务地址改 HTTPS；② 配置 rsa 加密模式；③ 显式 `edu-system.allow-insecure=true`（不推荐） |
| ES 启用双条件 | 仅 `docker compose --profile es up -d` 启动容器不等于启用搜索，还需 `ES_ENABLED=true`；自签证书场景需 `HTTP_SSL_INSECURE=true` 或配置 trustStore | 发布说明写明两条件；生产改 trustStore |
| `payment.callback.allowed-ips` 生产必填 | `PaymentCallbackIpFilter` 在 prod profile 下空配置会阻断启动 | 发布前配置 `PAYMENT_CALLBACK_IP_WHITELIST` |

### 6.4 其他窗口内注意事项

- 慢查询日志目录：`sudo install -d -o 999 -g 999 /opt/feige-campus/logs/mysql`（脚本会尝试，无 root 时需手动）。
- 定时任务带 ShedLock（`PaymentScheduledTasks`：补偿重放 5 分钟、跑腿履约对账 10 分钟、过期支付单关单 10 分钟；`UserScheduledTasks`、`ManualReviewQueueWorker`、`PageTemplateReleaseOutboxWorker` 等），蓝绿双实例并存期间不会重复执行，但会在切换瞬间出现最多一个锁周期的延迟。
- 蓝绿脚本会 `git stash` 生产目录的本地改动再 `pop`；生产目录不应有未提交改动，`.env` 不在 git 跟踪范围内不受影响。

---

## 7. 失败场景与应急预案

| 场景 | 现象 | 预案 |
|---|---|---|
| 目标环境健康检查超时 | 脚本 Step 5 `exit 1`，自动 stop 目标环境 | 查 `docker logs --tail 200 feige-backend-<target>`；常见原因：`.env` 缺变量导致 `ProductionSecurityValidator` 拒绝启动、Flyway 校验失败、RabbitMQ 队列参数冲突 |
| Nginx 配置修改失败 / `nginx -t` 失败 | 脚本自动恢复 `.bak` 并 stop 目标环境 | 检查 `nginx-blue-green.conf` 是否被手工改动导致 awk 匹配失败；恢复到 git 版本后重跑 |
| 切流后 `/v1/content/list` 非 200/401 | 脚本自动回滚 | 多为目标环境与 Nginx 不在同一 docker 网络，检查 `docker network inspect feige-net` |
| 切流成功但业务异常 | 用户报错 / 监控告警 | 10 分钟内 `blue-green-rollback.sh`；超时后同样可回滚（旧容器只是 stop） |
| 两侧环境都不健康 | 回滚脚本 Step 1 也失败 | 直接 `docker compose -f docker-compose.yml -f docker-compose.blue-green-base.yml -f docker-compose.blue.yml up -d backend-blue admin-blue` 拉上一个已知可用镜像 tag（`docker images | grep feige`），Nginx 手工改 upstream |
| K8s 滚动更新卡在 Pending | `kubectl rollout status` 超时 | `kubectl describe pod` 看 Secret/ConfigMap 缺失或资源配额（`resource-quota.yaml`）；`kubectl rollout undo` |
| K8s NetworkPolicy 误伤 | Ingress 502 | 确认 `network-policy.yaml` 中 backend/admin 的 ingress 规则包含 `ingress-nginx` 命名空间选择器 |
| 迁移执行一半失败 | Flyway 记录 `success=0` 行，后续启动报 "Detected failed migration" | 修复脚本 → `mvn flyway:repair`（或删除该失败行）→ 重新启动；禁止跳过版本 |

---

## 8. 变更记录

| 日期 | 内容 |
|---|---|
| 2026-09-09 | 首版：整合蓝绿脚本、K8s 双轨道、队列重建窗口、破坏性默认值披露清单 |
